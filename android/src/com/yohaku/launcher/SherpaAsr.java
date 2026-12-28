package com.yohaku.launcher;

import android.content.Context;
import android.content.res.AssetManager;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import com.k2fsa.sherpa.onnx.FeatureConfig;
import com.k2fsa.sherpa.onnx.OnlineModelConfig;
import com.k2fsa.sherpa.onnx.OnlineRecognizer;
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig;
import com.k2fsa.sherpa.onnx.OnlineStream;
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig;

/**
 * 本地离线语音识别：16k 单声道录音直接喂给 sherpa-onnx 的流式 Zipformer。
 *
 * 不走系统 SpeechRecognizer，也不依赖联想/讯飞等服务；识别模型随 APK 一起打包，
 * 飞机模式、VPN、外网抖动都不影响。首次加载模型约一两秒，之后复用同一个实例。
 */
public final class SherpaAsr {
    private static final String TAG = "YohakuAsr";
    private static final int SAMPLE_RATE = 16000;
    private static final Object LOCK = new Object();
    /** 低于这个 RMS 认为是环境底噪，不让模型在静音里“幻听”出一个字就自动发送。 */
    private static final double VOICE_RMS = 0.004;
    private static final long MIN_VOICED_MS = 400;

    private static OnlineRecognizer shared;
    private static boolean sharedFailed;
    private static String sharedError = "";
    private static volatile boolean prewarming;
    /** 正在识别（run 进行中）的会话数：>0 时 releaseIdle 不动模型 */
    private static volatile int active;
    /** 上次用到模型（加载/复用）的开机毫秒数：闲置回收按它判「多久没用」 */
    private static volatile long lastUsedAt;

    public interface Listener {
        void onPartial(String text);
        void onFinal(String text);
        void onError(String msg);
    }

    private final AssetManager assets;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());

    private volatile boolean running;
    private volatile boolean cancelled;
    private volatile boolean delivered;
    private volatile AudioRecord record;
    private Thread worker;

    public SherpaAsr(Context context, Listener listener) {
        this.assets = context.getApplicationContext().getAssets();
        this.listener = listener;
    }

    /** 模型文件是否随包带上了；缺失时调用方应回退到系统识别。 */
    public static boolean isModelPresent(Context context) {
        try {
            String[] files = context.getAssets().list("asr");
            if (files == null) return false;
            for (String f : files) {
                if (f.endsWith(".onnx")) return true;
            }
        } catch (Throwable ignored) { Logs.once("SherpaAsr.java:68", ignored); }
        return false;
    }

    /** 打开面板时先悄悄把模型加载好，第一次点麦克风不用再等一两秒。 */
    public static void prewarm(final Context context) {
        if (shared != null || sharedFailed || prewarming) return;
        prewarming = true;
        final AssetManager am = context.getApplicationContext().getAssets();
        new Thread(() -> {
            try { ensure(am); } catch (Throwable ignored) { Logs.once("SherpaAsr.java:78", ignored); }
            prewarming = false;
        }, "yohaku-asr-warm").start();
    }

    private static OnlineRecognizer ensure(AssetManager assets) {
        synchronized (LOCK) {
            if (shared != null) {
                lastUsedAt = SystemClock.elapsedRealtime();
                return shared;
            }
            if (sharedFailed) throw new IllegalStateException(sharedError);
            try {
                FeatureConfig feat = new FeatureConfig(SAMPLE_RATE, 80, 0f);
                OnlineTransducerModelConfig transducer = new OnlineTransducerModelConfig(
                        "asr/encoder-epoch-99-avg-1.int8.onnx",
                        "asr/decoder-epoch-99-avg-1.int8.onnx",
                        "asr/joiner-epoch-99-avg-1.int8.onnx");
                OnlineModelConfig model = new OnlineModelConfig();
                model.setTransducer(transducer);
                model.setTokens("asr/tokens.txt");
                model.setNumThreads(2);
                model.setDebug(false);

                OnlineRecognizerConfig config = new OnlineRecognizerConfig();
                config.setFeatConfig(feat);
                config.setModelConfig(model);
                config.setDecodingMethod("greedy_search");
                config.setEnableEndpoint(true);

                shared = new OnlineRecognizer(assets, config);
                lastUsedAt = SystemClock.elapsedRealtime();
                Log.d(TAG, "local asr ready");
                return shared;
            } catch (Throwable t) {
                sharedFailed = true;
                sharedError = String.valueOf(t.getMessage());
                Log.e(TAG, "local asr init failed: " + sharedError, t);
                throw new IllegalStateException(sharedError, t);
            }
        }
    }

    public void start() {
        if (running) return;
        running = true;
        cancelled = false;
        delivered = false;
        active++;
        worker = new Thread(this::run, "yohaku-asr");
        worker.start();
    }

    /**
     * 闲置回收：把常驻的离线识别模型从 native 内存里放掉（实测加载后常驻约 43MB）。
     * 只在没有识别在进行、没有在预热、且距上次使用超过 maxIdleMs 时才放；
     * 下次打开 AI 输入面板 AiLive2DView.showVoicePanel → prewarm 会重新加载（一两秒）。
     */
    public static void releaseIdle(long maxIdleMs) {
        synchronized (LOCK) {
            if (shared == null || prewarming || active > 0) return;
            if (SystemClock.elapsedRealtime() - lastUsedAt < maxIdleMs) return;
            OnlineRecognizer old = shared;
            shared = null;
            try {
                old.release();
                Log.d(TAG, "local asr released idle");
            } catch (Throwable t) {
                Logs.once("SherpaAsr.java:releaseIdle", t);
            }
        }
    }

    /** 用户点“发送”：只举停止旗，录音和 AudioRecord 都由识别线程自己收尾。 */
    public void stop() {
        running = false;
    }

    /** 关面板/出错时取消，不再回调结果。 */
    public void cancel() {
        cancelled = true;
        running = false;
    }

    private void run() {
        try {
            runSession();
        } finally {
            active = Math.max(0, active - 1);
            lastUsedAt = SystemClock.elapsedRealtime();
        }
    }

    private void runSession() {
        OnlineRecognizer recognizer;
        try {
            recognizer = ensure(assets);
        } catch (Throwable t) {
            fail("本地识别引擎没加载起来");
            return;
        }

        int min = AudioRecord.getMinBufferSize(SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        int bufSize = Math.max(min, SAMPLE_RATE * 2);
        AudioRecord ar = null;
        OnlineStream stream = null;
        String finalText = "";
        String failMessage = null;
        long voicedSamples = 0;
        try {
            ar = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, bufSize);
            if (ar.getState() != AudioRecord.STATE_INITIALIZED) {
                failMessage = "麦克风启动失败";
                throw new IllegalStateException(failMessage);
            }
            record = ar;
            stream = recognizer.createStream("");
            short[] pcm = new short[1600];      // 100ms
            float[] samples = new float[pcm.length];
            String last = "";
            long totalSamples = 0;
            long lastLevelLog = 0;

            ar.startRecording();
            while (running && !cancelled) {
                int n = ar.read(pcm, 0, pcm.length);
                if (n <= 0) {
                    if (n == AudioRecord.ERROR_INVALID_OPERATION
                            || n == AudioRecord.ERROR_BAD_VALUE) break;
                    continue;
                }
                totalSamples += n;
                long energy = 0;
                for (int i = 0; i < n; i++) {
                    samples[i] = pcm[i] / 32768f;
                    energy += (long) pcm[i] * pcm[i];
                }
                double rms = Math.sqrt(energy / (double) n) / 32768.0;
                if (rms >= VOICE_RMS) voicedSamples += n;

                long now = SystemClock.elapsedRealtime();
                if (now - lastLevelLog >= 1000) {
                    lastLevelLog = now;
                    Log.d(TAG, "level rms=" + Math.round(rms * 10000) / 10000.0
                            + " voicedMs=" + voicedSamples * 1000 / SAMPLE_RATE
                            + " totalMs=" + totalSamples * 1000 / SAMPLE_RATE);
                }

                stream.acceptWaveform(samples, n);
                while (recognizer.isReady(stream)) recognizer.decode(stream);

                String text = recognizer.getResult(stream).getText();
                if (text != null && !text.equals(last)) {
                    last = text;
                    boolean enoughVoice = voicedSamples >= SAMPLE_RATE * MIN_VOICED_MS / 1000;
                    // 静音时模型偶尔会吐一个“不/我/红”；人声不够时先不显示单字，避免吓人。
                    if (enoughVoice || (text.trim().length() >= 2)) {
                        postPartial(text);
                    }
                }
                // 不再根据模型端点自动收尾：这个 14M 小模型在安静环境里会幻听出一个字，
                // 原来只要看到非空字就自动发送，用户还没说完就被当成一句话。
                // 现在统一按“点第二次麦克风发送”，面板上也一直提示这句话。
                boolean enoughVoice = voicedSamples >= SAMPLE_RATE * MIN_VOICED_MS / 1000;
                // 一直没说话，或只有底噪/幻听：5 秒收尾，交给上层提示“没听清”。
                if (totalSamples > SAMPLE_RATE * 5L
                        && (last == null || last.trim().isEmpty() || !enoughVoice)) break;
            }

            if (!cancelled) {
                stream.inputFinished();
                while (recognizer.isReady(stream)) recognizer.decode(stream);
                String text = recognizer.getResult(stream).getText();
                if (text == null || text.trim().isEmpty()) text = last;
                finalText = text == null ? "" : text.trim();
                // 整段几乎没有人声能量时，单字结果多半是静音幻听；两个字以上仍保留，
                // 避免把说话小声但确实识别出内容的情况一起丢掉。
                if (voicedSamples < SAMPLE_RATE * MIN_VOICED_MS / 1000
                        && finalText.length() <= 1) {
                    Log.d(TAG, "discard low-energy result: " + finalText);
                    finalText = "";
                }
            }
        } catch (Throwable t) {
            Log.e(TAG, "local asr run failed", t);
            if (failMessage == null) failMessage = "识别出错了";
        } finally {
            if (ar != null) {
                try { ar.stop(); } catch (Throwable ignored) { Logs.once("SherpaAsr.java:235", ignored); }
                try { ar.release(); } catch (Throwable ignored) { Logs.once("SherpaAsr.java:236", ignored); }
            }
            record = null;
            if (stream != null) {
                try { stream.release(); } catch (Throwable ignored) { Logs.once("SherpaAsr.java:240", ignored); }
            }
            running = false;
        }

        // 资源全部释放后再回调，避免主线程立刻开始下一次识别时和旧流撞车。
        if (cancelled) return;
        if (failMessage != null) fail(failMessage);
        else postFinal(finalText);
    }

    private void postPartial(final String text) {
        if (cancelled || text == null || text.trim().isEmpty()) return;
        main.post(() -> {
            if (!cancelled) listener.onPartial(text.trim());
        });
    }

    private void postFinal(final String text) {
        if (cancelled || delivered) return;
        delivered = true;
        main.post(() -> {
            if (!cancelled) listener.onFinal(text);
        });
    }

    private void fail(final String message) {
        if (cancelled || delivered) return;
        delivered = true;
        main.post(() -> {
            if (!cancelled) listener.onError(message);
        });
    }
}
