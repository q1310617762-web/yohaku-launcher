package com.yohaku.launcher;

import android.content.Context;
import android.content.SharedPreferences;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Bundle;
import android.os.Handler;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.Voice;
import android.text.TextUtils;
import android.util.Log;

import java.util.ArrayList;
import java.util.Locale;
import java.util.Set;

/**
 * 大肥鱼配音：系统 TTS + 口语化断句。
 *
 * 不直接整段念稿：按句号/问号/感叹号切开，句间留一点停顿，
 * 每句音高、语速做很小的偏移，避免“导航播报”那种一条直线的 AI 味。
 * 朗读开关存在 yohaku_ai 里，默认打开；关闭后完全不走 TTS。
 */
@SuppressWarnings("deprecation")
final class AiVoice {
    private static final String TAG = "YohakuVoice";
    private static final String PREF = "yohaku_ai";
    private static final String K_VOICE = "voice_enabled";
    private static final int MAX_CHARS = 320;

    /** 每个角色的声线不是换一个“音效”，而是换在线音色 + 本地降调/降速。 */
    private static final class Profile {
        final String edgeVoice;
        final int edgePitchHz;
        final float pitch;
        final float rate;
        final String sample;

        Profile(String edgeVoice, int edgePitchHz, float pitch, float rate, String sample) {
            this.edgeVoice = edgeVoice;
            this.edgePitchHz = edgePitchHz;
            this.pitch = pitch;
            this.rate = rate;
            this.sample = sample;
        }
    }

    private static final Profile DAFEIYU =
            new Profile("zh-CN-XiaoyiNeural", 0, 0.985f, 0.95f,
                    "嗯，这样说话，会不会自然一点呀？");
    // 艾莲：Edge Read Aloud 可用的晓晓，降 3Hz + 放慢；只求语气接近，不冒充原声。
    private static final Profile ELLEN =
            new Profile("zh-CN-XiaoxiaoNeural", -3, 0.93f, 0.88f,
                    "老板，麻烦死了……就这一次。");

    interface Listener {
        void onSpeechStart();
        /** 当前播放音频的响度（0~1），用来驱动 Live2D 口型。 */
        void onSpeechLevel(float level);
        void onSpeechEnd();
        void onUnavailable(String reason);
    }

    static final class Chunk {
        final String text;
        final int pauseMs;
        float pitch;
        float rate;

        Chunk(String text, int pauseMs, float pitch, float rate) {
            this.text = text;
            this.pauseMs = pauseMs;
            this.pitch = pitch;
            this.rate = rate;
        }
    }

    private final Context app;
    private final Handler main;
    private final Listener listener;

    private TextToSpeech tts;
    private boolean ttsReady;
    private boolean unavailable;
    private boolean speaking;
    private boolean focusHeld;
    private boolean unavailableNotified;
    private boolean selectedNetworkVoice;
    private boolean fallbackTried;
    private String pending;
    private String currentText;
    private int session;
    private String lastUtterance;
    private Voice selectedVoice;
    private AudioManager audioManager;
    private AudioFocusRequest focusRequest;
    private final SherpaTts localTts;
    private final EdgeTts edgeTts;
    private final boolean localPreferred;
    private boolean localFailed;
    private boolean edgeFailed;
    private Profile profile = DAFEIYU;

    AiVoice(Context context, Handler main, Listener listener) {
        this.app = context.getApplicationContext();
        this.main = main;
        this.listener = listener;
        this.localTts = new SherpaTts(this.app, main);
        this.edgeTts = new EdgeTts(this.app, main);
        this.localPreferred = SherpaTts.isBundled(this.app);
        this.edgeTts.setProfile(profile.edgeVoice, profile.edgePitchHz);
    }

    /** 切换角色时同步声线；正在播的话由调用方先 stop()。 */
    void setCharacter(String name) {
        profile = "ellen".equals(name) ? ELLEN : DAFEIYU;
        try { edgeTts.setProfile(profile.edgeVoice, profile.edgePitchHz); } catch (Throwable ignored) { Logs.once("AiVoice.java:122", ignored); }
        applyTtsProfile();
    }

    private void applyTtsProfile() {
        if (tts == null) return;
        try {
            tts.setSpeechRate(profile.rate);
            tts.setPitch(profile.pitch);
        } catch (Throwable ignored) { Logs.once("AiVoice.java:131", ignored); }
    }

    static boolean isEnabled(Context c) {
        return c.getSharedPreferences(PREF, Context.MODE_PRIVATE)
                .getBoolean(K_VOICE, true);
    }

    static void setEnabled(Context c, boolean enabled) {
        c.getSharedPreferences(PREF, Context.MODE_PRIVATE)
                .edit().putBoolean(K_VOICE, enabled).apply();
    }

    boolean isSpeaking() {
        return speaking;
    }

    /** 用户打开输入框时先把 TTS 引擎绑上，避免回复到了才开始初始化。 */
    void prewarm() {
        if (!isEnabled(app)) return;
        if (useEdge()) {
            edgeTts.prewarm();
            return;
        }
        if (localPreferred && !localFailed) {
            localTts.prewarm();
            return;
        }
        if (!unavailable) ensureTts();
    }

    /** 用户主动发起的回复才朗读；主动搭话默认不突然出声。 */
    void speak(String text) {
        if (!isEnabled(app)) return;
        String clean = clean(text);
        if (clean.isEmpty()) return;
        stopInternal();
        pending = clean;
        fallbackTried = false;
        if (useEdge()) {
            pending = null;
            speakEdge(clean);
            return;
        }
        if (localPreferred && !localFailed) {
            pending = null;
            speakLocal(clean);
            return;
        }
        if (unavailable) {
            notifyUnavailable("本机没有可用的中文语音");
            return;
        }
        if (ttsReady) {
            pending = null;
            speakNow(clean);
        } else if (!unavailable) {
            ensureTts();
        }
    }

    /** 试听：不依赖 AI 接口，用来确认本机有没有可用的中文音色。 */
    void speakSample() {
        speak(profile.sample);
    }

    /**
     * 在线自然音路径：整段合成、一次播放。
     * 以前逐句合成会等上一句播完再下载下一句，网络一抖就“说半句断半句”；
     * 现在一次请求拿完整段，句内停顿交给 SSML 和标点处理。
     */
    private void speakEdge(String text) {
        edgeTts.setProfile(profile.edgeVoice, profile.edgePitchHz);
        ArrayList<Chunk> chunks = new ArrayList<>();
        chunks.add(new Chunk(text, 0, profile.pitch, profile.rate));
        if (chunks.isEmpty()) return;
        requestFocus();
        currentText = text;
        final int my = ++session;
        speaking = true;
        Log.d(TAG, "edge speak session=" + my + " chunks=" + chunks.size() + " text=" + text);
        edgeTts.speak(chunks, new EdgeTts.Listener() {
            @Override public void onStart() {
                main.post(() -> {
                    if (my != session) return;
                    try { listener.onSpeechStart(); } catch (Throwable ignored) { Logs.once("AiVoice.java:216", ignored); }
                });
            }

            @Override public void onLevel(float level) {
                if (my != session) return;
                try { listener.onSpeechLevel(level); } catch (Throwable ignored) { Logs.once("AiVoice.java:222", ignored); }
            }

            @Override public void onEnd() {
                main.post(() -> {
                    if (my != session) return;
                    speaking = false;
                    lastUtterance = null;
                    currentText = null;
                    abandonFocus();
                    try { listener.onSpeechEnd(); } catch (Throwable ignored) { Logs.once("AiVoice.java:232", ignored); }
                    Log.d(TAG, "edge speak done");
                });
            }

            @Override public void onError(String reason) {
                main.post(() -> {
                    if (my != session) return;
                    Log.w(TAG, "edge tts failed, fallback local: " + reason);
                    edgeFailed = true;
                    speaking = false;
                    abandonFocus();
                    pending = text;
                    if (localPreferred && !localFailed) {
                        pending = null;
                        speakLocal(text);
                    } else {
                        ensureTts();
                        if (ttsReady) {
                            String p = pending;
                            pending = null;
                            if (p != null) speakNow(p);
                        } else {
                            notifyUnavailable("在线语音失败，本机也没有可用中文语音");
                        }
                    }
                });
            }
        });
    }

    private boolean useEdge() {
        return !edgeFailed && hasNetwork(app);
    }

    private static boolean hasNetwork(Context c) {
        try {
            ConnectivityManager cm = (ConnectivityManager) c.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return false;
            Network n = cm.getActiveNetwork();
            if (n == null) return false;
            NetworkCapabilities caps = cm.getNetworkCapabilities(n);
            return caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * 内置 Matcha 路径。生成在后台线程，播放也在后台线程；
     * 只有真正开始出声时才回调 onSpeechStart，避免角色提前张嘴。
     */
    private void speakLocal(String text) {
        ArrayList<Chunk> chunks = buildChunks(text, profile);
        if (chunks.isEmpty()) return;
        requestFocus();
        currentText = text;
        int my = ++session;
        speaking = true;
        Log.d(TAG, "local speak session=" + my + " chunks=" + chunks.size()
                + " text=" + text);
        localTts.speak(chunks, new SherpaTts.Listener() {
            @Override public void onStart() {
                main.post(() -> {
                    if (my != session) return;
                    try { listener.onSpeechStart(); } catch (Throwable ignored) { Logs.once("AiVoice.java:297", ignored); }
                });
            }

            @Override public void onLevel(float level) {
                if (my != session) return;
                try { listener.onSpeechLevel(level); } catch (Throwable ignored) { Logs.once("AiVoice.java:303", ignored); }
            }

            @Override public void onEnd() {
                main.post(() -> {
                    if (my != session) return;
                    speaking = false;
                    lastUtterance = null;
                    currentText = null;
                    abandonFocus();
                    try { listener.onSpeechEnd(); } catch (Throwable ignored) { Logs.once("AiVoice.java:313", ignored); }
                    Log.d(TAG, "local speak done");
                });
            }

            @Override public void onError(String reason) {
                main.post(() -> {
                    if (my != session) return;
                    Log.w(TAG, "local tts failed: " + reason);
                    localFailed = true;
                    speaking = false;
                    abandonFocus();
                    pending = text;
                    ensureTts();
                    if (ttsReady) {
                        String p = pending;
                        pending = null;
                        speakNow(p);
                    } else {
                        notifyUnavailable("内置语音加载失败");
                    }
                });
            }
        });
    }

    void stop() {
        stopInternal();
        main.post(() -> {
            try { listener.onSpeechEnd(); } catch (Throwable ignored) { Logs.once("AiVoice.java:342", ignored); }
        });
    }

    private void stopInternal() {
        session++;
        pending = null;
        localTts.stop();
        edgeTts.stop();
        if (tts != null) {
            try { tts.stop(); } catch (Throwable ignored) { Logs.once("AiVoice.java:352", ignored); }
        }
        speaking = false;
        lastUtterance = null;
        currentText = null;
        abandonFocus();
    }

    void shutdown() {
        stopInternal();
        localTts.shutdown();
        edgeTts.shutdown();
        if (tts != null) {
            try {
                tts.setOnUtteranceProgressListener(null);
                tts.shutdown();
            } catch (Throwable ignored) { Logs.once("AiVoice.java:368", ignored); }
            tts = null;
        }
        ttsReady = false;
    }

    private void ensureTts() {
        if (tts != null || unavailable) return;
        tts = new TextToSpeech(app, status -> main.post(() -> {
            if (status != TextToSpeech.SUCCESS) {
                unavailable = true;
                notifyUnavailable("系统语音初始化失败");
                return;
            }
            if (tts == null) return;
            ttsReady = true;
            configure();
            if (pending != null) {
                String text = pending;
                pending = null;
                speakNow(text);
            }
        }));
    }

    private void configure() {
        if (tts == null) return;
        int result;
        try {
            result = tts.setLanguage(Locale.SIMPLIFIED_CHINESE);
        } catch (Throwable t) {
            result = TextToSpeech.LANG_NOT_SUPPORTED;
        }
        if (result == TextToSpeech.LANG_MISSING_DATA
                || result == TextToSpeech.LANG_NOT_SUPPORTED) {
            unavailable = true;
            notifyUnavailable("本机没有中文语音数据");
            return;
        }

        try {
            Voice voice = pickVoice(true);
            if (voice != null) {
                int r = tts.setVoice(voice);
                selectedVoice = voice;
                selectedNetworkVoice = voice.isNetworkConnectionRequired();
                Log.d(TAG, "voice selected=" + voice.getName()
                        + " locale=" + voice.getLocale()
                        + " quality=" + voice.getQuality()
                        + " network=" + voice.isNetworkConnectionRequired()
                        + " set=" + r);
                if (r == TextToSpeech.ERROR) {
                    switchToLocalVoice();
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "setVoice failed", t);
            switchToLocalVoice();
        }

        try {
            // 基础语速/音高走角色 profile；每句再叠加很小的偏移。
            tts.setSpeechRate(profile.rate);
            tts.setPitch(profile.pitch);
            tts.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build());
        } catch (Throwable t) {
            Log.w(TAG, "tts params failed", t);
        }

        tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
            @Override public void onStart(String utteranceId) {
                if (utteranceId == null || !utteranceId.startsWith("chunk_")) return;
                main.post(() -> {
                    if (!isCurrent(utteranceId)) return;
                    try { listener.onSpeechStart(); } catch (Throwable ignored) { Logs.once("AiVoice.java:445", ignored); }
                });
            }

            @Override public void onDone(String utteranceId) {
                if (utteranceId == null || !utteranceId.startsWith("chunk_")) return;
                main.post(() -> {
                    if (!isCurrent(utteranceId)) return;
                    // 系统 TTS 是按句排队播的：中间句 onDone 不代表整段说完。
                    // 以前每句都回调 onSpeechEnd，第一句结束口型就停了，后面继续出声但不张嘴。
                    if (utteranceId.equals(lastUtterance)) {
                        try { listener.onSpeechEnd(); } catch (Throwable ignored) { Logs.once("AiVoice.java:456", ignored); }
                        finishSpeech();
                    }
                });
            }

            @Override public void onError(String utteranceId) {
                main.post(() -> {
                    if (utteranceId == null || !isCurrent(utteranceId)) return;
                    Log.w(TAG, "utterance error " + utteranceId);
                    if (selectedNetworkVoice && !fallbackTried && currentText != null) {
                        fallbackTried = true;
                        switchToLocalVoice();
                        if (!selectedNetworkVoice) {
                            speakNow(currentText);
                            return;
                        }
                    }
                    try { listener.onSpeechEnd(); } catch (Throwable ignored) { Logs.once("AiVoice.java:474", ignored); }
                    finishSpeech();
                });
            }

            @Override public void onStop(String utteranceId, boolean interrupted) {
                main.post(() -> {
                    if (utteranceId != null && isCurrent(utteranceId)) {
                        try { listener.onSpeechEnd(); } catch (Throwable ignored) { Logs.once("AiVoice.java:482", ignored); }
                    }
                });
            }
        });
    }

    private boolean isCurrent(String id) {
        return id != null && id.startsWith("chunk_" + session + "_");
    }

    private void switchToLocalVoice() {
        if (tts == null) return;
        Voice local = pickVoice(false);
        if (local == null) {
            selectedNetworkVoice = false;
            return;
        }
        try {
            int r = tts.setVoice(local);
            if (r != TextToSpeech.ERROR) {
                selectedVoice = local;
                selectedNetworkVoice = false;
                Log.d(TAG, "switched to local voice=" + local.getName());
            }
        } catch (Throwable t) {
            Log.w(TAG, "switchToLocalVoice failed", t);
        }
    }

    private Voice pickVoice(boolean allowNetwork) {
        Set<Voice> voices;
        try {
            voices = tts.getVoices();
        } catch (Throwable t) {
            Log.w(TAG, "getVoices failed", t);
            return null;
        }
        if (voices == null || voices.isEmpty()) return null;

        Voice best = null;
        int bestScore = Integer.MIN_VALUE;
        for (Voice v : voices) {
            if (v == null || v.getLocale() == null) continue;
            Locale l = v.getLocale();
            if (!"zh".equals(l.getLanguage())) continue;
            boolean network = v.isNetworkConnectionRequired();
            if (network && !allowNetwork) continue;
            String name = v.getName() == null ? "" : v.getName().toLowerCase(Locale.ROOT);
            int score = 0;

            if ("CN".equals(l.getCountry())
                    || l.toString().toLowerCase(Locale.ROOT).startsWith("zh_cn")) score += 40;
            int q = v.getQuality();
            if (q >= Voice.QUALITY_VERY_HIGH) score += 80;
            else if (q >= Voice.QUALITY_HIGH) score += 55;
            else if (q >= Voice.QUALITY_NORMAL) score += 20;
            else score -= 15;

            // 在线音色通常比离线拼接音更自然；断网时 onError 会自动回退本地。
            if (network) score += 52;
            else score += 20;

            if (name.contains("female") || name.contains("woman")
                    || name.contains("xiaoxiao") || name.contains("xiaoyi")
                    || name.contains("ccc")) score += 48;
            if (name.contains("male") || name.contains("man")
                    || name.contains("ccd")) score -= 35;
            if (name.contains("espeak") || name.contains("pico")) score -= 120;

            try {
                Set<String> features = v.getFeatures();
                if (features != null && features.contains("notInstalled")) score -= 100;
            } catch (Throwable ignored) { Logs.once("AiVoice.java:555", ignored); }

            Log.d(TAG, "voice " + v.getName() + " " + l + " q=" + q
                    + " net=" + network + " score=" + score);
            if (score > bestScore) {
                bestScore = score;
                best = v;
            }
        }
        return best;
    }

    private void speakNow(String text) {
        if (tts == null || !ttsReady || unavailable) return;
        applyTtsProfile();
        ArrayList<Chunk> chunks = buildChunks(text, profile);
        if (chunks.isEmpty()) return;

        requestFocus();
        currentText = text;
        int my = ++session;
        speaking = true;
        Log.d(TAG, "speak session=" + my + " chunks=" + chunks.size() + " text=" + text);

        for (int i = 0; i < chunks.size(); i++) {
            Chunk c = chunks.get(i);
            String id = "chunk_" + my + "_" + i;
            Bundle params = new Bundle();
            params.putFloat("pitch", c.pitch);
            params.putFloat("rate", c.rate);
            params.putFloat("volume", 1f);
            int queue = i == 0 ? TextToSpeech.QUEUE_FLUSH : TextToSpeech.QUEUE_ADD;
            int r;
            try {
                r = tts.speak(c.text, queue, params, id);
            } catch (Throwable t) {
                Log.w(TAG, "speak failed", t);
                r = TextToSpeech.ERROR;
            }
            if (r == TextToSpeech.ERROR) {
                speaking = false;
                abandonFocus();
                try { listener.onSpeechEnd(); } catch (Throwable ignored) { Logs.once("AiVoice.java:597", ignored); }
                return;
            }
            if (c.pauseMs > 0 && i < chunks.size() - 1) {
                try {
                    tts.playSilentUtterance(c.pauseMs, TextToSpeech.QUEUE_ADD,
                            "pause_" + my + "_" + i);
                } catch (Throwable ignored) { Logs.once("AiVoice.java:604", ignored); }
            }
            if (i == chunks.size() - 1) lastUtterance = id;
        }
    }

    private void finishSpeech() {
        speaking = false;
        lastUtterance = null;
        abandonFocus();
        Log.d(TAG, "speak done");
    }

    private void notifyUnavailable(String reason) {
        Log.w(TAG, "voice unavailable: " + reason);
        if (pending == null && currentText == null) return;
        if (unavailableNotified) return;
        unavailableNotified = true;
        main.post(() -> {
            try { listener.onUnavailable(reason); } catch (Throwable ignored) { Logs.once("AiVoice.java:623", ignored); }
        });
    }

    private void requestFocus() {
        if (focusHeld) return;
        try {
            audioManager = (AudioManager) app.getSystemService(Context.AUDIO_SERVICE);
            if (audioManager == null) return;
            AudioAttributes attrs = new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build();
            focusRequest = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                    .setAudioAttributes(attrs)
                    .setWillPauseWhenDucked(false)
                    .build();
            int r = audioManager.requestAudioFocus(focusRequest);
            focusHeld = r == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
        } catch (Throwable t) {
            Log.w(TAG, "request focus failed", t);
        }
    }

    private void abandonFocus() {
        if (!focusHeld || audioManager == null || focusRequest == null) return;
        try { audioManager.abandonAudioFocusRequest(focusRequest); } catch (Throwable ignored) { Logs.once("AiVoice.java:649", ignored); }
        focusHeld = false;
        focusRequest = null;
    }

    private static String clean(String raw) {
        if (raw == null) return "";
        String s = raw;
        try {
            s = removeBetween(s, "```", "```");
            s = removeBetween(s, "`", "`");
            s = s.replaceAll("\\[([^\\]]*)\\]\\([^)]*\\)", "$1");
            s = s.replaceAll("https?://\\S+", " ");
            s = s.replaceAll("(?m)^\\s{0,3}#{1,6}\\s*", "");
            s = s.replace("**", "").replace("__", "").replace("~~", "");
            s = removeParenthetical(s);
            s = removeEmoji(s);
            s = s.replace('\r', '。').replace('\n', '。');
            s = s.replaceAll("[ \\t\\x0B\\f]+", " ");
            s = s.replace("...", "…").replace("......", "…");
            s = s.trim();
            int start = 0;
            while (start < s.length() && "，、；;：:。！？!?… ".indexOf(s.charAt(start)) >= 0) start++;
            if (start > 0) s = s.substring(start);
            s = s.replaceAll("[，、；;：:]{2,}", "，");
            s = s.trim();
        } catch (Throwable ignored) { Logs.once("AiVoice.java:675", ignored); }
        if (s.length() > MAX_CHARS) {
            int cut = Math.max(
                    Math.max(s.lastIndexOf('。'), s.lastIndexOf('！')),
                    Math.max(s.lastIndexOf('？'), s.lastIndexOf('；')));
            // 有句末标点就在标点处断（听起来自然）；否则硬截，但要避开代理对，
            // 否则 emoji 被切成半个会念出乱码。
            if (cut > 80) s = s.substring(0, cut + 1);
            else s = TextUtil.clamp(s, MAX_CHARS);
        }
        Log.d(TAG, "clean len=" + s.length());
        return s;
    }

    private static String removeBetween(String s, String open, String close) {
        int from = 0;
        StringBuilder out = new StringBuilder(s.length());
        while (true) {
            int a = s.indexOf(open, from);
            if (a < 0) break;
            int b = s.indexOf(close, a + open.length());
            if (b < 0) break;
            out.append(s, from, a).append(' ');
            from = b + close.length();
        }
        out.append(s, from, s.length());
        return out.toString();
    }

    private static String removeParenthetical(String s) {
        StringBuilder out = new StringBuilder(s.length());
        int i = 0;
        while (i < s.length()) {
            char c = s.charAt(i);
            if (c == '（' || c == '(') {
                char close = c == '（' ? '）' : ')';
                int end = s.indexOf(close, i + 1);
                if (end > i && end - i <= 26) {
                    i = end + 1;
                    continue;
                }
            }
            out.append(c);
            i++;
        }
        return out.toString();
    }

    private static String removeEmoji(String s) {
        StringBuilder out = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isHighSurrogate(c) && i + 1 < s.length()
                    && Character.isLowSurrogate(s.charAt(i + 1))) {
                int cp = Character.toCodePoint(c, s.charAt(i + 1));
                if (cp >= 0x1F000 && cp <= 0x1FAFF) {
                    i++;
                    continue;
                }
            }
            if (c == '\uFE0F' || c == '\u200D') continue;
            out.append(c);
        }
        return out.toString();
    }

    private static ArrayList<Chunk> buildChunks(String text, Profile p) {
        ArrayList<Chunk> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            cur.append(c);
            boolean end = c == '。' || c == '！' || c == '？' || c == '；' || c == '…';
            if (end) {
                addChunk(out, cur.toString(), pauseFor(c), c, p);
                cur.setLength(0);
            } else if (cur.length() >= 34) {
                int cut = lastSoftBreak(cur);
                if (cut >= 8) {
                    String head = cur.substring(0, cut + 1);
                    String tail = cur.substring(cut + 1);
                    addChunk(out, head, 120, '，', p);
                    cur.setLength(0);
                    cur.append(tail);
                } else {
                    addChunk(out, cur.toString(), 0, ' ', p);
                    cur.setLength(0);
                }
            }
            if (out.size() >= 14) break;
        }
        if (cur.length() > 0 && out.size() < 14) {
            addChunk(out, cur.toString(), 0, ' ', p);
        }
        // 去掉空片，并给每句加一点点不规律，听起来不像一条直线。
        for (Chunk c : out) {
            int h = Math.abs(c.text.hashCode());
            float jitter = ((h % 7) - 3) * 0.0045f;
            c.pitch += jitter;
            c.rate += jitter * 0.6f;
        }
        return out;
    }

    private static int lastSoftBreak(StringBuilder sb) {
        for (int i = sb.length() - 1; i >= 0; i--) {
            char c = sb.charAt(i);
            if (c == '，' || c == '、' || c == '：' || c == ',') return i;
        }
        return -1;
    }

    private static void addChunk(ArrayList<Chunk> out, String raw, int pause, char endChar, Profile p) {
        if (raw == null) return;
        String s = raw.trim();
        if (s.isEmpty()) return;
        if (TextUtils.getTrimmedLength(s) == 0) return;
        float pitch = p.pitch;
        float rate = p.rate;
        if (endChar == '？') {
            pitch += 0.045f;
            rate += 0.010f;
        } else if (endChar == '！') {
            pitch += 0.020f;
            rate += 0.012f;
        } else if (endChar == '…') {
            pitch -= 0.020f;
            rate -= 0.035f;
        } else if (endChar == '；') {
            rate -= 0.010f;
        }
        out.add(new Chunk(s, pause, clamp(pitch), clamp(rate)));
    }

    private static int pauseFor(char c) {
        switch (c) {
            case '。': return 180;
            case '！': return 220;
            case '？': return 200;
            case '；': return 140;
            case '…': return 300;
            default: return 100;
        }
    }

    private static float clamp(float v) {
        return Math.max(0.85f, Math.min(1.08f, v));
    }
}
