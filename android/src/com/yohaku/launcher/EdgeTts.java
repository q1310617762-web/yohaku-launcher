package com.yohaku.launcher;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.os.Handler;
import android.os.SystemClock;
import android.util.Log;

import org.java_websocket.client.WebSocketClient;
import org.java_websocket.drafts.Draft_6455;
import org.java_websocket.handshake.ServerHandshake;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;

/**
 * 在线自然音：Microsoft Edge Read Aloud 的 zh-CN-XiaoyiNeural（大肥鱼）
 * 和 zh-CN-XiaoxiaoNeural（艾莲）。
 *
 * 本地 Matcha 的 Baker 是成熟女声，语速/音高怎么调都去不掉“播报感”；
 * Xiaoyi 是年轻女声，韵律由神经模型直接生成，不需要再靠 pitch/rate 伪装。
 * 只在联网时尝试；失败由 AiVoice 回退内置 Matcha，断网仍能说话。
 *
 * 这里不缓存整段音频：按 AiVoice 的短句逐句合成、逐句播放，
 * 首句 1~2 秒出声，避免整段合成完才开口。
 */
final class EdgeTts {
    private static final String TAG = "YohakuEdgeTts";
    private static final String VOICE = "zh-CN-XiaoyiNeural";
    private static final String TRUSTED_TOKEN = "6A5AA1D4EAFF4E9FB37E23D68491D6F4";
    private static final String WSS = "wss://speech.platform.bing.com/consumer/speech/synthesize/readaloud/edge/v1"
            + "?TrustedClientToken=" + TRUSTED_TOKEN;
    private static final String GEC_VERSION = "2-143.0.3650.75";
    private static final String ORIGIN = "chrome-extension://jdiccldimpdaibmpdkjnbmckianbfold";
    private static final String UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36"
            + " (KHTML, like Gecko) Chrome/143.0.0.0 Safari/537.36 Edg/143.0.0.0";

    interface Listener {
        void onStart();
        /** 当前播放音频的响度（0~1），从解码后的 PCM 播放头附近计算。 */
        void onLevel(float level);
        void onEnd();
        void onError(String reason);
    }

    private final Context app;
    private final Handler main;
    private final ExecutorService exec;
    private final Object trackLock = new Object();
    private volatile int session;
    private volatile AudioTrack track;
    private volatile WebSocketClient socket;
    private volatile long clockSkewTicks;
    private volatile boolean clockSynced;
    private volatile String voiceName = VOICE;
    private volatile int pitchHz = 0;

    /** 切换角色声线：edgeVoice 走 Edge 神经音色，pitchHz 只影响在线音。 */
    void setProfile(String edgeVoice, int pitch) {
        if (edgeVoice != null && !edgeVoice.trim().isEmpty()) {
            voiceName = edgeVoice.trim();
        }
        pitchHz = Math.max(-12, Math.min(12, pitch));
    }

    EdgeTts(Context context, Handler main) {
        this.app = context.getApplicationContext();
        this.main = main;
        this.exec = Executors.newSingleThreadExecutor(new ThreadFactory() {
            @Override public Thread newThread(Runnable r) {
                Thread t = new Thread(r, "yohaku-edge-tts");
                t.setDaemon(true);
                t.setPriority(Thread.NORM_PRIORITY - 1);
                return t;
            }
        });
    }

    /** 打开面板时只校准服务器时钟，不发合成请求。 */
    void prewarm() {
        try {
            exec.execute(this::syncClock);
        } catch (Throwable ignored) { Logs.once("EdgeTts.java:110", ignored); }
    }

    void speak(final ArrayList<AiVoice.Chunk> chunks, final Listener listener) {
        if (chunks == null || chunks.isEmpty()) return;
        final int my = ++session;
        try {
            exec.execute(() -> runSpeak(my, chunks, listener));
        } catch (Throwable t) {
            main.post(() -> listener.onError("在线语音线程启动失败"));
        }
    }

    private void runSpeak(int my, ArrayList<AiVoice.Chunk> chunks, Listener listener) {
        File dir = new File(app.getCacheDir(), "edge_tts");
        if (!dir.exists() && !dir.mkdirs()) {
            notifyError(listener, "缓存目录不可用");
            return;
        }
        cleanup(dir, my);
        try {
            for (int i = 0; i < chunks.size(); i++) {
                if (my != session) return;
                AiVoice.Chunk c = chunks.get(i);
                File f = new File(dir, "e" + my + "_" + i + ".mp3");
                synthesize(c.text, c.rate, f, my);
                if (my != session) {
                    f.delete();
                    return;
                }
                play(f, my, listener, i == 0);
                f.delete();
                if (i < chunks.size() - 1 && c.pauseMs > 0) {
                    Thread.sleep(c.pauseMs);
                }
            }
            if (my == session) {
                main.post(() -> {
                    if (my != session) return;
                    try { listener.onEnd(); } catch (Throwable ignored) { Logs.once("EdgeTts.java:149", ignored); }
                });
            }
        } catch (Throwable t) {
            Log.w(TAG, "edge tts failed", t);
            // 用户主动打断（stop 已把 session 递增）不算失败，不要再回退本地配音。
            if (my == session) {
                notifyError(listener, t.getClass().getSimpleName() + ": " + t.getMessage());
            }
        }
    }

    private void notifyError(Listener listener, String reason) {
        main.post(() -> {
            try { listener.onError(reason); } catch (Throwable ignored) { Logs.once("EdgeTts.java:163", ignored); }
        });
    }

    private void postLevel(Listener listener, float level) {
        main.post(() -> {
            try { listener.onLevel(level); } catch (Throwable ignored) { Logs.once("EdgeTts.java:169", ignored); }
        });
    }

    private static void cleanup(File dir, int keepSession) {
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File f : files) {
            String n = f.getName();
            if (n.startsWith("e" + keepSession + "_")) continue;
            if (n.startsWith("e")) {
                // 上一轮/上次进程留下的临时 mp3，不参与本次会话就删掉。
                f.delete();
            }
        }
    }

    private void play(final File file, final int my, final Listener listener,
                      final boolean notifyStart) throws Exception {
        if (my != session) return;
        Pcm pcm = decodeMp3(file, my);
        if (pcm == null) return;
        playPcm(pcm, my, listener, notifyStart);
    }

    /**
     * 把 Edge 的 mp3 解码成 PCM 再用 AudioTrack 播。
     * 不再依赖 Visualizer 抓输出：部分 ROM 上 Visualizer 能启用但波形恒为 0，
     * 那会比“假口型”更糟——声音在响、嘴完全不动。
     */
    private Pcm decodeMp3(File file, int my) throws IOException {
        MediaExtractor ex = new MediaExtractor();
        MediaCodec codec = null;
        try {
            ex.setDataSource(file.getAbsolutePath());
            int trackIndex = -1;
            MediaFormat fmt = null;
            for (int i = 0; i < ex.getTrackCount(); i++) {
                MediaFormat f = ex.getTrackFormat(i);
                String mime = f.getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("audio/")) {
                    trackIndex = i;
                    fmt = f;
                    break;
                }
            }
            if (trackIndex < 0 || fmt == null) throw new IOException("mp3 has no audio track");
            ex.selectTrack(trackIndex);
            String mime = fmt.getString(MediaFormat.KEY_MIME);
            codec = MediaCodec.createDecoderByType(mime);
            codec.configure(fmt, null, null, 0);
            codec.start();

            ByteArrayOutputStream out = new ByteArrayOutputStream(1 << 20);
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            int sampleRate = fmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)
                    ? fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE) : 24000;
            int channels = fmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)
                    ? fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT) : 1;
            boolean inputDone = false;
            boolean outputDone = false;
            while (!outputDone) {
                if (my != session) return null;
                if (!inputDone) {
                    int inIndex = codec.dequeueInputBuffer(10000);
                    if (inIndex >= 0) {
                        ByteBuffer ib = codec.getInputBuffer(inIndex);
                        int size = ex.readSampleData(ib, 0);
                        if (size < 0) {
                            codec.queueInputBuffer(inIndex, 0, 0, 0,
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            inputDone = true;
                        } else {
                            codec.queueInputBuffer(inIndex, 0, size, ex.getSampleTime(), 0);
                            ex.advance();
                        }
                    }
                }
                int outIndex = codec.dequeueOutputBuffer(info, 10000);
                if (outIndex >= 0) {
                    ByteBuffer ob = codec.getOutputBuffer(outIndex);
                    if (ob != null && info.size > 0) {
                        byte[] chunk = new byte[info.size];
                        ob.position(info.offset);
                        ob.limit(info.offset + info.size);
                        ob.get(chunk);
                        out.write(chunk);
                    }
                    codec.releaseOutputBuffer(outIndex, false);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        outputDone = true;
                    }
                } else if (outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    MediaFormat of = codec.getOutputFormat();
                    if (of.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                        sampleRate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                    }
                    if (of.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                        channels = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                    }
                }
            }

            byte[] raw = out.toByteArray();
            short[] all = new short[raw.length / 2];
            ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(all);
            if (channels > 1) all = downmix(all, channels);
            Log.d(TAG, "decoded pcm " + all.length + " samples @" + sampleRate
                    + "Hz ch=" + channels);
            return new Pcm(all, sampleRate);
        } catch (Throwable t) {
            throw new IOException("mp3 decode failed: " + t.getMessage(), t);
        } finally {
            if (codec != null) {
                try { codec.stop(); } catch (Throwable ignored) { Logs.once("EdgeTts.java:283", ignored); }
                try { codec.release(); } catch (Throwable ignored) { Logs.once("EdgeTts.java:284", ignored); }
            }
            try { ex.release(); } catch (Throwable ignored) { Logs.once("EdgeTts.java:286", ignored); }
        }
    }

    private void playPcm(Pcm pcm, int my, Listener listener, boolean notifyStart)
            throws Exception {
        short[] samples = pcm.samples;
        int len = samples.length;
        if (len == 0) return;
        int min = AudioTrack.getMinBufferSize(pcm.sampleRate,
                AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
        int buf = Math.max(Math.max(min, len * 2), 4096);
        AudioTrack t = new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build())
                .setAudioFormat(new AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(pcm.sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build())
                .setBufferSizeInBytes(buf)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build();
        synchronized (trackLock) {
            track = t;
        }
        try {
            int written = 0;
            while (written < samples.length) {
                int n = t.write(samples, written, samples.length - written);
                if (n <= 0) throw new IOException("AudioTrack.write=" + n
                        + " at " + written + "/" + samples.length);
                written += n;
            }
            t.play();
            if (notifyStart) postStart(listener, my);
            long deadline = SystemClock.elapsedRealtime()
                    + (long) samples.length * 1000L / pcm.sampleRate + 3000L;
            int target = Math.max(1, samples.length
                    - Math.max(1, pcm.sampleRate / 33));
            long nextLevelAt = 0L;
            while (my == session) {
                int played;
                try { played = t.getPlaybackHeadPosition(); }
                catch (Throwable stopRace) { break; }
                long now = SystemClock.elapsedRealtime();
                if (now >= nextLevelAt) {
                    postLevel(listener, rmsLevel(samples, played, pcm.sampleRate));
                    nextLevelAt = now + 40L;
                }
                if (played >= target) break;
                if (now > deadline) break;
                try { Thread.sleep(20L); }
                catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
            if (my == session) postLevel(listener, 0f);
        } finally {
            synchronized (trackLock) {
                if (track == t) track = null;
            }
            try { t.stop(); } catch (Throwable ignored) { Logs.once("EdgeTts.java:351", ignored); }
            try { t.release(); } catch (Throwable ignored) { Logs.once("EdgeTts.java:352", ignored); }
        }
    }

    private void postStart(Listener listener, int my) {
        main.post(() -> {
            if (my != session) return;
            try { listener.onStart(); } catch (Throwable ignored) { Logs.once("EdgeTts.java:359", ignored); }
        });
    }

    private static short[] downmix(short[] interleaved, int channels) {
        int frames = interleaved.length / channels;
        short[] mono = new short[frames];
        for (int i = 0; i < frames; i++) {
            int sum = 0;
            for (int c = 0; c < channels; c++) {
                sum += interleaved[i * channels + c];
            }
            mono[i] = (short) (sum / channels);
        }
        return mono;
    }

    private static float rmsLevel(short[] pcm, int played, int sampleRate) {
        if (pcm == null || pcm.length == 0) return 0f;
        int win = Math.max(1, sampleRate / 30);
        int end = Math.min(pcm.length, Math.max(0, played));
        int start = Math.max(0, end - win);
        if (end <= start) return 0f;
        double sum = 0.0;
        for (int i = start; i < end; i++) {
            double v = pcm[i] / 32768.0;
            sum += v * v;
        }
        double rms = Math.sqrt(sum / (end - start));
        if (rms < 0.004) return 0f;
        return (float) Math.min(1.0, Math.sqrt(rms) * 2.35);
    }

    private static final class Pcm {
        final short[] samples;
        final int sampleRate;

        Pcm(short[] samples, int sampleRate) {
            this.samples = samples;
            this.sampleRate = sampleRate;
        }
    }

    private void synthesize(String text, float rateValue, File out, int my) throws Exception {
        syncClock();
        if (my != session) throw new IOException("cancelled");
        long ticks = (System.currentTimeMillis() + 11644473600000L) * 10000L + clockSkewTicks;
        String token = EdgeGec.generateToken(ticks);
        String connectionId = UUID.randomUUID().toString().replace("-", "");
        String uri = WSS + "&ConnectionId=" + connectionId
                + "&Sec-MS-GEC=" + token + "&Sec-MS-GEC-Version=" + GEC_VERSION;
        String date = new SimpleDateFormat("EEE MMM dd yyyy HH:mm:ss 'GMT'Z (zzzz)", Locale.US)
                .format(new Date());
        final String vn = voiceName;
        final int ph = pitchHz;
        String pitch = (ph >= 0 ? "+" : "") + ph + "Hz";
        String ssml = "<speak version='1.0' xmlns='http://www.w3.org/2001/10/synthesis' xml:lang='zh-CN'>"
                + "<voice name='" + vn + "'>"
                + "<prosody pitch='" + pitch + "' rate='" + rate(rateValue) + "' volume='+0%'>"
                + escape(text)
                + "</prosody></voice></speak>";
        final String config = "X-Timestamp:" + date + "\r\n"
                + "Content-Type:application/json; charset=utf-8\r\n"
                + "Path:speech.config\r\n\r\n"
                + "{\"context\":{\"synthesis\":{\"audio\":{\"metadataoptions\":{"
                + "\"sentenceBoundaryEnabled\":\"false\",\"wordBoundaryEnabled\":\"false\"},"
                + "\"outputFormat\":\"audio-24khz-48kbitrate-mono-mp3\"}}}}\r\n";
        final String ssmlMessage = "X-RequestId:" + connectionId + "\r\n"
                + "Content-Type:application/ssml+xml\r\n"
                + "X-Timestamp:" + date + "Z\r\n"
                + "Path:ssml\r\n\r\n" + ssml;

        final ByteArrayOutputStream audio = new ByteArrayOutputStream();
        final CountDownLatch done = new CountDownLatch(1);
        final String[] error = new String[1];
        final boolean[] sawEnd = new boolean[1];

        Map<String, String> headers = new HashMap<>();
        headers.put("Origin", ORIGIN);
        headers.put("Pragma", "no-cache");
        headers.put("Cache-Control", "no-cache");
        headers.put("User-Agent", UA);
        headers.put("Accept-Encoding", "gzip, deflate, br, zstd");
        headers.put("Accept-Language", "en-US,en;q=0.9");

        WebSocketClient client = new WebSocketClient(new URI(uri), new Draft_6455(), headers, 15000) {
            @Override public void onOpen(ServerHandshake h) {
                try {
                    send(config);
                    send(ssmlMessage);
                } catch (Throwable t) {
                    error[0] = "send: " + t;
                    done.countDown();
                }
            }

            @Override public void onMessage(String msg) {
                String path = pathOf(msg);
                if ("turn.end".equals(path)) {
                    sawEnd[0] = true;
                    done.countDown();
                } else if ("turn.start".equals(path) || "response".equals(path)
                        || "audio.metadata".equals(path)) {
                    // 不需要字幕时间戳；audio 走二进制帧。
                } else if (path != null && !path.isEmpty()) {
                    Log.d(TAG, "edge text path=" + path);
                }
            }

            @Override public void onMessage(ByteBuffer buf) {
                try {
                    byte[] b = new byte[buf.remaining()];
                    buf.get(b);
                    if (b.length < 2) return;
                    int headerLength = ((b[0] & 0xFF) << 8) | (b[1] & 0xFF);
                    int start = headerLength + 2;
                    if (start < 0 || start > b.length) return;
                    String head = new String(b, 2, Math.max(0, headerLength - 2),
                            StandardCharsets.UTF_8);
                    if (head.contains("Path:audio") && start < b.length) {
                        audio.write(b, start, b.length - start);
                    }
                } catch (Throwable t) {
                    error[0] = "audio: " + t;
                    done.countDown();
                }
            }

            @Override public void onClose(int code, String reason, boolean remote) {
                done.countDown();
            }

            @Override public void onError(Exception ex) {
                error[0] = ex == null ? "websocket error" : ex.toString();
                done.countDown();
            }
        };
        socket = client;
        try {
            client.connectBlocking();
            if (!done.await(25, TimeUnit.SECONDS)) {
                throw new IOException("edge timeout");
            }
            if (error[0] != null) throw new IOException(error[0]);
            byte[] mp3 = audio.toByteArray();
            if (mp3.length == 0) throw new IOException("edge no audio");
            if (!sawEnd[0]) Log.w(TAG, "edge turn.end missing, bytes=" + mp3.length);
            try (FileOutputStream fos = new FileOutputStream(out)) {
                fos.write(mp3);
            }
        } finally {
            if (socket == client) socket = null;
            try { client.close(); } catch (Throwable ignored) { Logs.once("EdgeTts.java:511", ignored); }
        }
    }

    private static String pathOf(String msg) {
        if (msg == null) return null;
        int i = msg.indexOf("\r\n\r\n");
        String head = i >= 0 ? msg.substring(0, i) : msg;
        for (String line : head.split("\r\n")) {
            if (line.startsWith("Path:")) return line.substring(5).trim();
        }
        return null;
    }

    private static String rate(float value) {
        int pct = Math.round((value - 1f) * 100f);
        if (pct > 20) pct = 20;
        if (pct < -25) pct = -25;
        return (pct >= 0 ? "+" : "") + pct + "%";
    }

    private static String escape(String s) {
        if (s == null) return "";
        StringBuilder b = new StringBuilder(s.length() + 16);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '&': b.append("&amp;"); break;
                case '<': b.append("&lt;"); break;
                case '>': b.append("&gt;"); break;
                case '"': b.append("&quot;"); break;
                case '\'': b.append("&apos;"); break;
                default: b.append(c);
            }
        }
        return b.toString();
    }

    private void syncClock() {
        if (clockSynced) return;
        clockSynced = true;
        try {
            URL url = new URL("https://speech.platform.bing.com/consumer/speech/synthesize/readaloud"
                    + "/voices/list?trustedclienttoken=" + TRUSTED_TOKEN);
            HttpURLConnection conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(2500);
            conn.setReadTimeout(2500);
            String date = conn.getHeaderField("Date");
            if (date != null) {
                long server = DateTimeFormatter.RFC_1123_DATE_TIME.parse(date, Instant::from).toEpochMilli();
                clockSkewTicks = (server - System.currentTimeMillis()) * 10000L;
            }
            conn.disconnect();
        } catch (Throwable t) {
            Log.w(TAG, "clock sync failed (use local time)", t);
        }
    }

    void stop() {
        session++;
        AudioTrack t = track;
        track = null;
        if (t != null) {
            try { t.stop(); } catch (Throwable ignored) { Logs.once("EdgeTts.java:575", ignored); }
            try { t.release(); } catch (Throwable ignored) { Logs.once("EdgeTts.java:576", ignored); }
        }
        WebSocketClient c = socket;
        socket = null;
        if (c != null) {
            try { c.close(); } catch (Throwable ignored) { Logs.once("EdgeTts.java:581", ignored); }
        }
    }

    void shutdown() {
        stop();
        try { exec.shutdownNow(); } catch (Throwable ignored) { Logs.once("EdgeTts.java:587", ignored); }
    }
}
