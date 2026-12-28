package com.yohaku.launcher;

import android.content.Context;
import android.content.res.AssetManager;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.os.Handler;
import android.os.SystemClock;
import android.util.Log;

import com.k2fsa.sherpa.onnx.GeneratedAudio;
import com.k2fsa.sherpa.onnx.OfflineTts;
import com.k2fsa.sherpa.onnx.OfflineTtsConfig;
import com.k2fsa.sherpa.onnx.OfflineTtsMatchaModelConfig;
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;

/**
 * 内置离线配音：sherpa-onnx + Matcha-TTS 中文单女声（Baker）。
 *
 * 选它而不是 MeloTTS/ZipVoice 的原因：聊天要的是首句快、CPU 占用低。
 * Matcha 在 PC 2 线程实测 RTF 0.08~0.15，Raspberry Pi 4 也只有 0.54；
 * MeloTTS 同条件 RTF 0.6~0.7（Pi 4 是 3.9），模拟器上首句要等 4.6 秒。
 * Matcha 模型/声码器合计 131.1MB，比 MeloTTS 的 191.2MB 少 60.1MB，且不联网。
 *
 * 生成和播放各一条线程：生成第 N+1 句的同时播放第 N 句，句间只留脚本停顿。
 * 模型只在第一次使用时从 assets 复制到 externalFilesDir，之后直接读文件。
 */
final class SherpaTts {
    private static final String TAG = "YohakuLocalTts";
    private static final String ASSET_DIR = "tts/matcha_icefall_zh_baker";
    private static final long MODEL_BYTES = 75624188L;
    private static final long VOCODER_BYTES = 53884024L;
    private static final String MODEL_TAG = "matcha-icefall-zh-baker-v1";
    private static final int COPY_BUF = 128 * 1024;

    interface Listener {
        void onStart();
        /** 当前播放位置的响度（0~1），每 40ms 左右回调一次。 */
        void onLevel(float level);
        void onEnd();
        void onError(String reason);
    }

    private static final class AudioData {
        final float[] samples;
        final int sampleRate;
        final int pauseMs;
        final boolean end;
        final Throwable error;

        AudioData(float[] samples, int sampleRate, int pauseMs) {
            this.samples = samples;
            this.sampleRate = sampleRate;
            this.pauseMs = pauseMs;
            this.end = false;
            this.error = null;
        }

        private AudioData(boolean end, Throwable error) {
            this.samples = null;
            this.sampleRate = 0;
            this.pauseMs = 0;
            this.end = end;
            this.error = error;
        }

        static final AudioData END = new AudioData(true, null);

        static AudioData error(Throwable t) {
            return new AudioData(false, t);
        }
    }

    private static final class Pending {
        final ArrayList<AiVoice.Chunk> chunks;
        final Listener listener;
        final int id;

        Pending(ArrayList<AiVoice.Chunk> chunks, Listener listener, int id) {
            this.chunks = chunks;
            this.listener = listener;
            this.id = id;
        }
    }

    private final Context app;
    private final Handler main;
    private final Object lock = new Object();
    private final Object trackLock = new Object();

    private final ExecutorService loadExec;
    private final ExecutorService genExec;
    private final ExecutorService playExec;

    private volatile OfflineTts tts;
    private volatile boolean ready;
    private volatile boolean loading;
    private volatile boolean failed;
    private volatile boolean released;
    private volatile String failReason = "";
    private volatile int runId;
    private AudioTrack track;
    private Pending pending;

    SherpaTts(Context context, Handler main) {
        this.app = context.getApplicationContext();
        this.main = main;
        this.loadExec = Executors.newSingleThreadExecutor(daemon("yohaku-tts-load"));
        this.genExec = Executors.newSingleThreadExecutor(daemon("yohaku-tts-gen"));
        this.playExec = Executors.newSingleThreadExecutor(daemon("yohaku-tts-play"));
    }

    private static ThreadFactory daemon(final String name) {
        return r -> {
            Thread t = new Thread(r, name);
            t.setDaemon(true);
            t.setPriority(Thread.NORM_PRIORITY - 1);
            return t;
        };
    }

    static boolean isBundled(Context c) {
        try {
            String[] list = c.getAssets().list(ASSET_DIR);
            return list != null && list.length > 0;
        } catch (Throwable t) {
            Log.w(TAG, "assets list failed", t);
            return false;
        }
    }

    void prewarm() {
        loadAsync();
    }

    /**
     * 把已经切好的句子交给离线引擎。回调都在主线程。
     * 重复调用会作废旧的一轮（AiVoice 在 speak 前已经 stop 过）。
     */
    void speak(ArrayList<AiVoice.Chunk> chunks, Listener listener) {
        if (chunks == null || chunks.isEmpty() || listener == null) return;
        if (released) {
            postError(listener, "内置语音已释放");
            return;
        }
        int id = ++runId;
        Pending p = new Pending(chunks, listener, id);
        if (failed) {
            postError(listener, failReason.isEmpty() ? "内置语音加载失败" : failReason);
            return;
        }
        if (ready && tts != null) {
            start(p);
            return;
        }
        synchronized (lock) {
            pending = p;
        }
        loadAsync();
    }

    void stop() {
        runId++;
        synchronized (lock) {
            pending = null;
        }
        stopTrack();
    }

    void shutdown() {
        released = true;
        stop();
        synchronized (lock) {
            pending = null;
        }
        loadExec.shutdownNow();
        genExec.shutdownNow();
        playExec.shutdownNow();
        final OfflineTts old = tts;
        tts = null;
        ready = false;
        if (old != null) {
            Thread t = new Thread(() -> {
                try { old.release(); } catch (Throwable ignored) { Logs.once("SherpaTts.java:198", ignored); }
            }, "yohaku-tts-release");
            t.setDaemon(true);
            t.start();
        }
    }

    private void loadAsync() {
        if (ready || loading || failed || released) return;
        loading = true;
        loadExec.execute(() -> {
            try {
                File dir = ensureModel();
                OfflineTtsConfig config = buildConfig(dir);
                Log.d(TAG, "loading model from " + dir);
                // 关键：模型已经复制到 externalFilesDir，必须传 null AssetManager，
                // 否则 JNI 会把绝对路径当 assets 路径去 open，直接 SIGABRT。
                OfflineTts engine = new OfflineTts(null, config);
                tts = engine;
                ready = true;
                loading = false;
                Log.d(TAG, "model ready sampleRate=" + engine.sampleRate()
                        + " speakers=" + engine.numSpeakers());
                Pending p;
                synchronized (lock) {
                    p = pending;
                    pending = null;
                }
                if (p != null && p.id == runId) start(p);
            } catch (Throwable t) {
                loading = false;
                failed = true;
                failReason = describe(t);
                Log.e(TAG, "load failed: " + failReason, t);
                Pending p;
                synchronized (lock) {
                    p = pending;
                    pending = null;
                }
                if (p != null) postError(p.listener, failReason);
            }
        });
    }

    private void start(final Pending p) {
        final ArrayBlockingQueue<AudioData> queue = new ArrayBlockingQueue<>(3);
        final OfflineTts engine = tts;
        if (engine == null) {
            postError(p.listener, "内置语音还没准备好");
            return;
        }
        genExec.execute(() -> {
            try {
                // 先把整段话全部生成完，再一次性播放。
                // 以前边生成边播，下一句还没合成好播放线程就空等，
                // 听感就是“说半句、停一下、再说半句”。
                ArrayList<AudioData> generated = new ArrayList<>();
                int sampleRate = 0;
                for (AiVoice.Chunk c : p.chunks) {
                    if (p.id != runId) return;
                    long t0 = SystemClock.elapsedRealtime();
                    GeneratedAudio audio = engine.generate(c.text, 0, c.rate);
                    if (p.id != runId) return;
                    if (audio == null || audio.getSamples() == null
                            || audio.getSamples().length == 0) {
                        continue;
                    }
                    long dt = SystemClock.elapsedRealtime() - t0;
                    float dur = audio.getSamples().length * 1000f / audio.getSampleRate();
                    Log.d(TAG, "gen \"" + c.text + "\" " + dt + "ms audio="
                            + (int) dur + "ms rtf=" + String.format(java.util.Locale.US, "%.2f", dt / dur));
                    if (sampleRate == 0) sampleRate = audio.getSampleRate();
                    generated.add(new AudioData(audio.getSamples(),
                            audio.getSampleRate(), c.pauseMs));
                }
                if (generated.isEmpty()) {
                    put(queue, AudioData.END, p.id);
                    return;
                }
                int total = 0;
                for (AudioData d : generated) {
                    total += d.samples.length;
                    if (d.pauseMs > 0) {
                        total += Math.max(0, sampleRate * d.pauseMs / 1000);
                    }
                }
                float[] merged = new float[total];
                int at = 0;
                for (AudioData d : generated) {
                    System.arraycopy(d.samples, 0, merged, at, d.samples.length);
                    at += d.samples.length;
                    if (d.pauseMs > 0) {
                        at += Math.max(0, sampleRate * d.pauseMs / 1000);
                    }
                }
                put(queue, new AudioData(merged, sampleRate, 0), p.id);
                put(queue, AudioData.END, p.id);
            } catch (Throwable t) {
                Log.e(TAG, "generate failed", t);
                try { queue.offer(AudioData.error(t), 200, TimeUnit.MILLISECONDS); }
                catch (Throwable ignored) { Logs.once("SherpaTts.java:298", ignored); }
            }
        });

        playExec.execute(() -> {
            boolean started = false;
            try {
                while (true) {
                    AudioData d = queue.take();
                    if (p.id != runId) return;
                    if (d.error != null) throw d.error;
                    if (d.end) break;
                    if (!started) {
                        started = true;
                        playAudio(d, p.id, p.listener, true);
                    } else {
                        playAudio(d, p.id, p.listener, false);
                    }
                }
                if (p.id == runId) postEnd(p.listener);
            } catch (Throwable t) {
                if (p.id == runId) {
                    runId++;
                    Log.e(TAG, "play failed", t);
                    postError(p.listener, describe(t));
                }
            } finally {
                stopTrack();
            }
        });
    }

    private boolean put(ArrayBlockingQueue<AudioData> queue, AudioData data, int id) {
        while (id == runId) {
            try {
                if (queue.offer(data, 100, TimeUnit.MILLISECONDS)) return true;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return false;
    }

    private void playAudio(AudioData d, int id, Listener listener, boolean notifyStart)
            throws IOException {
        int len = d.samples.length;
        short[] pcm = new short[len];
        for (int i = 0; i < len; i++) {
            float v = d.samples[i];
            if (v > 1f) v = 1f;
            else if (v < -1f) v = -1f;
            pcm[i] = (short) (v * 32767f);
        }
        int min = AudioTrack.getMinBufferSize(d.sampleRate,
                AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
        int buf = Math.max(min, len * 2);
        AudioTrack t = new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build())
                .setAudioFormat(new AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(d.sampleRate)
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
            while (written < pcm.length) {
                int n = t.write(pcm, written, pcm.length - written);
                if (n <= 0) throw new IOException("AudioTrack.write=" + n
                        + " at " + written + "/" + pcm.length);
                written += n;
            }
            t.play();
            // 真正出声之后才通知界面显示文字/开始口型，避免提前张嘴。
            if (notifyStart) postStart(listener);
            // 不能只按理论时长 sleep：AudioTrack 起播有缓冲延迟，
            // 到点就停会把每句尾巴切掉，听起来就是“说半句断半句”。
            long deadline = SystemClock.elapsedRealtime()
                    + (long) pcm.length * 1000L / d.sampleRate + 3000L;
            int target = Math.max(1, pcm.length - Math.max(1, d.sampleRate / 33));
            long nextLevelAt = 0L;
            while (id == runId) {
                int played = t.getPlaybackHeadPosition();
                long now = SystemClock.elapsedRealtime();
                if (now >= nextLevelAt) {
                    postLevel(listener, rmsLevel(pcm, played, d.sampleRate));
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
            if (id == runId) postLevel(listener, 0f);
        } finally {
            synchronized (trackLock) {
                if (track == t) track = null;
            }
            try { t.stop(); } catch (Throwable ignored) { Logs.once("SherpaTts.java:408", ignored); }
            try { t.release(); } catch (Throwable ignored) { Logs.once("SherpaTts.java:409", ignored); }
        }
        if (d.pauseMs > 0 && id == runId) {
            try { Thread.sleep(d.pauseMs); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        }
    }

    /**
     * 取播放头附近 33ms 的 PCM 算 RMS，映射成 0~1 的张口量。
     * 开方是为了把轻声/气声也带起来，不然只有重音才明显张嘴。
     */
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
        return (float) Math.min(1.0, Math.sqrt(rms) * 2.05);
    }

    private void stopTrack() {
        AudioTrack t;
        synchronized (trackLock) {
            t = track;
            track = null;
        }
        if (t != null) {
            try { t.pause(); } catch (Throwable ignored) { Logs.once("SherpaTts.java:444", ignored); }
            try { t.flush(); } catch (Throwable ignored) { Logs.once("SherpaTts.java:445", ignored); }
            try { t.stop(); } catch (Throwable ignored) { Logs.once("SherpaTts.java:446", ignored); }
            try { t.release(); } catch (Throwable ignored) { Logs.once("SherpaTts.java:447", ignored); }
        }
    }

    private void postStart(Listener l) {
        main.post(() -> {
            try { l.onStart(); } catch (Throwable ignored) { Logs.once("SherpaTts.java:453", ignored); }
        });
    }

    private void postLevel(Listener l, float level) {
        main.post(() -> {
            try { l.onLevel(level); } catch (Throwable ignored) { Logs.once("SherpaTts.java:459", ignored); }
        });
    }

    private void postEnd(Listener l) {
        main.post(() -> {
            try { l.onEnd(); } catch (Throwable ignored) { Logs.once("SherpaTts.java:465", ignored); }
        });
    }

    private void postError(Listener l, String reason) {
        if (l == null) return;
        main.post(() -> {
            try { l.onError(reason); } catch (Throwable ignored) { Logs.once("SherpaTts.java:472", ignored); }
        });
    }

    private File ensureModel() throws IOException {
        File external = app.getExternalFilesDir(null);
        File ttsRoot = new File(external != null ? external : app.getFilesDir(), "tts");
        // 0.3.63 装过 MeloTTS 的设备会留下 191MB 缓存；新引擎不再读它，首次加载时清掉。
        File legacy = new File(ttsRoot, "melo_tts_zh_en");
        if (legacy.isDirectory()) {
            Log.d(TAG, "remove legacy melotts " + legacy);
            deleteRecursive(legacy);
        }
        File base = new File(ttsRoot, "matcha_icefall_zh_baker");
        File marker = new File(base, ".ready");
        File model = new File(base, "model-steps-3.onnx");
        File vocoder = new File(base, "vocos-22khz-univ.onnx");
        if (marker.isFile()
                && model.isFile() && model.length() == MODEL_BYTES
                && vocoder.isFile() && vocoder.length() == VOCODER_BYTES
                && new File(base, "lexicon.txt").isFile()
                && new File(base, "tokens.txt").isFile()) {
            Log.d(TAG, "model already copied " + base);
            return base;
        }
        Log.d(TAG, "copy model assets -> " + base);
        deleteRecursive(base);
        if (!base.mkdirs() && !base.isDirectory()) {
            throw new IOException("mkdir failed: " + base);
        }
        copyAssetDir(ASSET_DIR, base);
        if (!model.isFile() || model.length() != MODEL_BYTES) {
            throw new IOException("model size mismatch: "
                    + (model.isFile() ? model.length() : -1));
        }
        if (!vocoder.isFile() || vocoder.length() != VOCODER_BYTES) {
            throw new IOException("vocoder size mismatch: "
                    + (vocoder.isFile() ? vocoder.length() : -1));
        }
        try (FileOutputStream out = new FileOutputStream(marker)) {
            out.write((MODEL_TAG + "\n" + MODEL_BYTES + "\n" + VOCODER_BYTES + "\n")
                    .getBytes("UTF-8"));
        }
        Log.d(TAG, "model copy done");
        return base;
    }

    private void copyAssetDir(String assetPath, File dst) throws IOException {
        AssetManager am = app.getAssets();
        String[] children = am.list(assetPath);
        if (children != null && children.length > 0) {
            if (!dst.mkdirs() && !dst.isDirectory()) {
                throw new IOException("mkdir failed: " + dst);
            }
            for (String child : children) {
                copyAssetDir(assetPath + "/" + child, new File(dst, child));
            }
            return;
        }
        File parent = dst.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
            throw new IOException("mkdir failed: " + parent);
        }
        try (InputStream in = new BufferedInputStream(am.open(assetPath), COPY_BUF);
             BufferedOutputStream out = new BufferedOutputStream(
                     new FileOutputStream(dst), COPY_BUF)) {
            byte[] buf = new byte[COPY_BUF];
            int n;
            long total = 0;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                total += n;
            }
            if (total <= 0) throw new IOException("empty asset: " + assetPath);
        }
    }

    private static void deleteRecursive(File f) {
        if (f == null || !f.exists()) return;
        if (f.isDirectory()) {
            File[] children = f.listFiles();
            if (children != null) {
                for (File c : children) deleteRecursive(c);
            }
        }
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }

    private static OfflineTtsConfig buildConfig(File dir) {
        OfflineTtsMatchaModelConfig matcha = new OfflineTtsMatchaModelConfig();
        matcha.setAcousticModel(new File(dir, "model-steps-3.onnx").getAbsolutePath());
        matcha.setVocoder(new File(dir, "vocos-22khz-univ.onnx").getAbsolutePath());
        matcha.setLexicon(new File(dir, "lexicon.txt").getAbsolutePath());
        matcha.setTokens(new File(dir, "tokens.txt").getAbsolutePath());
        matcha.setNoiseScale(0.667f);
        matcha.setLengthScale(1.0f);

        OfflineTtsModelConfig model = new OfflineTtsModelConfig();
        model.setMatcha(matcha);
        // 2 线程就够：Matcha 在 PC 上 RTF 0.1，平板上也不会成为瓶颈。
        // 4 线程发热明显，收益很小。
        model.setNumThreads(2);
        model.setDebug(false);
        model.setProvider("cpu");

        OfflineTtsConfig config = new OfflineTtsConfig();
        config.setModel(model);
        config.setRuleFsts(new File(dir, "date.fst").getAbsolutePath()
                + "," + new File(dir, "number.fst").getAbsolutePath()
                + "," + new File(dir, "phone.fst").getAbsolutePath());
        config.setMaxNumSentences(1);
        config.setSilenceScale(1.0f);
        return config;
    }

    private static String describe(Throwable t) {
        if (t == null) return "未知错误";
        String m = t.getMessage();
        return t.getClass().getSimpleName() + (m == null || m.isEmpty() ? "" : ": " + m);
    }
}
