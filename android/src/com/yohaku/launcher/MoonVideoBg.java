package com.yohaku.launcher;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Matrix;
import android.graphics.SurfaceTexture;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.os.SystemClock;
import android.view.Surface;
import android.view.TextureView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;

/**
 * 空月之歌（MOON）· 全部应用页动态壁纸层。
 *
 * 来源：用户录屏「月灵晶塔」夜景（星轨/极光流动）经离线处理后的循环视频
 *   assets/moon/moon_apps_loop.mp4 —— 已去掉录屏里的游戏 UI（右上 ✕ / 右下「左Ctrl+H 显示UI」/ UID 水印）
 *   和路过的小鹿，裁掉录屏顶边白线，首尾 1.5s 交叉淡化做无缝循环，1920×1200@30fps，无音轨。
 *
 * 形态：TextureView 挂在 MoonTrackView 下层（同一 paneView 的第一个子节点），
 *   MoonTrackView 在视频层接管时不再自绘静态底图（见 setVideoBackdrop），只叠压暗层 / 星点 / 星轨 / 图标；
 *   切页过渡（intro）期间视频层透明度跟 MoonTrackView 的底图淡入曲线 wv 同步（1.02–1.52s）。
 *
 * 解码：照搬 TileView 视频磁贴的做法 —— MediaExtractor + MediaCodec 只解视频轨、按 PTS 做帧节拍、
 *   EOS 后 seek 回 0 循环。不用 MediaPlayer，避免在 AudioService 注册播放器（ZUI 杜比弹窗）与任何声音。
 *   只在全部应用页可见时播放（MainActivity.updateMoonAppsVideo 统一开关），离开页面 / 进设置 / 省电 / 暂停即释放解码器。
 */
@SuppressWarnings("deprecation")
public class MoonVideoBg extends TextureView implements TextureView.SurfaceTextureListener {

    public interface Listener {
        /** rendering=true：解码已启动、开始向 TextureView 送帧；false：已释放或失败（回落静态底图） */
        void onRenderState(boolean rendering);
    }

    private static final String ASSET = "moon/moon_apps_loop.mp4";
    /** 录屏解码启动保护窗口（同 TileView：应用启动一瞬避开 ZUI 杜比全景声探测） */
    private static final long START_GUARD_MS = 2600L;
    private static long appStartMs = SystemClock.elapsedRealtime();

    private Listener listener;
    private boolean wantPlay;
    private boolean surfaceReady;
    private boolean rendering;
    private int texW, texH;

    private Surface surface;
    private MediaExtractor extractor;
    private MediaCodec codec;
    private android.content.res.AssetFileDescriptor assetFd;
    private Thread thread;
    private volatile boolean quit;
    private int gen;

    private final Runnable startRun = new Runnable() {
        @Override public void run() { openVideo(); }
    };

    public MoonVideoBg(Context c) {
        super(c);
        setSurfaceTextureListener(this);
        setFocusable(false);
        setClickable(false);
        setVisibility(INVISIBLE);
        setAlpha(0f);
    }

    public void setListener(Listener l) { listener = l; }

    public boolean isRendering() { return rendering; }

    /** 开 / 关：关 = 立即释放解码器与 Surface，并通知回落静态底图 */
    public void setActive(boolean on) {
        if (wantPlay == on) {
            if (on && surfaceReady && (thread == null || !thread.isAlive())) scheduleStart();
            return;
        }
        wantPlay = on;
        if (on) {
            // 先置 VISIBLE（透明度 0，由 MoonTrackView 按过渡曲线推上来）：TextureView 只有可见时才会创建 SurfaceTexture
            setVisibility(VISIBLE);
            setAlpha(0f);
            scheduleStart();
        } else {
            removeCallbacks(startRun);
            releaseVideo();
            setVisibility(INVISIBLE);
            notifyState(false);
        }
    }

    private void scheduleStart() {
        removeCallbacks(startRun);
        long remain = START_GUARD_MS - (SystemClock.elapsedRealtime() - appStartMs);
        if (remain <= 0) {
            openVideo();
        } else {
            postDelayed(startRun, remain + 20);
        }
    }

    private void openVideo() {
        if (!wantPlay || !surfaceReady) return;
        if (thread != null && thread.isAlive()) {
            // 上一轮解码线程还没退干净，稍后再起
            postDelayed(startRun, 150);
            return;
        }
        if (surface == null) {
            SurfaceTexture st = getSurfaceTexture();
            if (st == null) return;
            surface = new Surface(st);
        }
        quit = false;
        final int g = ++gen;
        final Surface surf = surface;
        thread = new Thread(() -> decodeLoop(g, surf), "yohaku-moon-video");
        thread.start();
    }

    /** 打开素材：assets 里的 STORED+4 字节对齐 mp4 可直接 openFd 零拷贝；个别情况退回拷进 cache 走路径 */
    private MediaExtractor openExtractor() throws Exception {
        MediaExtractor ex = new MediaExtractor();
        try {
            android.content.res.AssetFileDescriptor afd = getContext().getAssets().openFd(ASSET);
            assetFd = afd;   // 解码线程 finally 里再关，保证 setDataSource 期间 fd 有效
            ex.setDataSource(afd.getFileDescriptor(), afd.getStartOffset(), afd.getLength());
            return ex;
        } catch (Throwable ignored) {
            Logs.once("MoonVideoBg.java:openFd", ignored);
        }
        // 回退：asset 被压成 DEFLATE 时 openFd 会抛，改为流式拷到 cache 再按路径读
        ex.release();
        String path = ensureCacheCopy();
        MediaExtractor ex2 = new MediaExtractor();
        ex2.setDataSource(path);
        return ex2;
    }

    private String ensureCacheCopy() throws Exception {
        Context c = getContext();
        File out = new File(c.getCacheDir(), "moon_apps_loop.mp4");
        SharedPreferences sp = c.getSharedPreferences("moon_video_bg", Context.MODE_PRIVATE);
        String tag = "moon_apps_loop_v1";
        if (out.exists() && out.length() > 1000000L && tag.equals(sp.getString("tag", ""))) return out.getAbsolutePath();
        File tmp = new File(c.getCacheDir(), "moon_apps_loop.tmp");
        try (InputStream is = c.getAssets().open(ASSET); FileOutputStream os = new FileOutputStream(tmp)) {
            byte[] buf = new byte[1 << 16];
            int n;
            while ((n = is.read(buf)) > 0) os.write(buf, 0, n);
        }
        if (out.exists()) out.delete();
        tmp.renameTo(out);
        sp.edit().putString("tag", tag).apply();
        return out.getAbsolutePath();
    }

    private void decodeLoop(int g, Surface surf) {
        MediaExtractor ex = null;
        MediaCodec c = null;
        try {
            ex = openExtractor();
            int track = -1;
            String mime = null;
            for (int i = 0; i < ex.getTrackCount(); i++) {
                MediaFormat f = ex.getTrackFormat(i);
                String m = f.getString(MediaFormat.KEY_MIME);
                if (m != null && m.startsWith("video/")) { track = i; mime = m; break; }
            }
            if (track < 0 || mime == null) return;
            ex.selectTrack(track);
            MediaFormat fmt = ex.getTrackFormat(track);
            try {
                texW = fmt.getInteger(MediaFormat.KEY_WIDTH);
                texH = fmt.getInteger(MediaFormat.KEY_HEIGHT);
                post(this::applyTransform);
            } catch (Exception ignored) { Logs.once("MoonVideoBg.java:fmt", ignored); }

            c = MediaCodec.createDecoderByType(mime);
            if (quit || g != gen || surf == null) return;
            c.configure(fmt, surf, null, 0);
            c.start();
            extractor = ex;
            codec = c;
            post(() -> { if (g == gen && wantPlay) notifyState(true); });

            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            boolean inputDone = false;
            long frameClockNs = 0;
            long ptsBaseUs = 0;
            while (!quit && g == gen) {
                if (!inputDone) {
                    int inIdx = c.dequeueInputBuffer(8000);
                    if (inIdx >= 0) {
                        java.nio.ByteBuffer in = c.getInputBuffer(inIdx);
                        int size = in == null ? -1 : ex.readSampleData(in, 0);
                        if (size < 0) {
                            c.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            inputDone = true;
                        } else {
                            c.queueInputBuffer(inIdx, 0, size, ex.getSampleTime(), 0);
                            ex.advance();
                        }
                    }
                }
                int outIdx = c.dequeueOutputBuffer(info, 8000);
                if (g != gen) break;   // 已释放/替换：不要再向旧 Surface 提交帧
                if (outIdx >= 0) {
                    boolean eos = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                    if (!eos && info.size != 0) {
                        if (frameClockNs == 0) {
                            ptsBaseUs = info.presentationTimeUs;
                            frameClockNs = System.nanoTime();
                        }
                        long targetNs = frameClockNs + (info.presentationTimeUs - ptsBaseUs) * 1000L;
                        while (!quit && targetNs > System.nanoTime()) {
                            long leftMs = (targetNs - System.nanoTime()) / 1000000L;
                            try { Thread.sleep(leftMs > 20 ? 20 : (leftMs > 0 ? leftMs : 1)); }
                            catch (Exception ignored) { Logs.once("MoonVideoBg.java:sleep", ignored); }
                        }
                    }
                    c.releaseOutputBuffer(outIdx, info.size != 0);
                    if (eos) {
                        // 循环：回到第一帧重新喂，节拍钟重新起算（视频首尾已做交叉淡化，循环点无跳变）
                        try { ex.seekTo(0, MediaExtractor.SEEK_TO_CLOSEST_SYNC); } catch (Exception ignored) { Logs.once("MoonVideoBg.java:seek", ignored); }
                        try { c.flush(); } catch (Exception ignored) { Logs.once("MoonVideoBg.java:flush", ignored); }
                        inputDone = false;
                        frameClockNs = 0;
                        ptsBaseUs = 0;
                    }
                } else if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    try {
                        MediaFormat of = c.getOutputFormat();
                        texW = of.getInteger(MediaFormat.KEY_WIDTH);
                        texH = of.getInteger(MediaFormat.KEY_HEIGHT);
                        post(this::applyTransform);
                    } catch (Exception ignored) { Logs.once("MoonVideoBg.java:ofmt", ignored); }
                }
            }
        } catch (Throwable ignored) {
            Logs.once("MoonVideoBg.java:decode", ignored);
            post(() -> { if (g == gen && wantPlay) notifyState(false); });
        } finally {
            if (c != null) {
                try { c.stop(); } catch (Exception ignored) { Logs.once("MoonVideoBg.java:stop", ignored); }
                try { c.release(); } catch (Exception ignored) { Logs.once("MoonVideoBg.java:rel", ignored); }
            }
            if (ex != null) {
                try { ex.release(); } catch (Exception ignored) { Logs.once("MoonVideoBg.java:exrel", ignored); }
            }
            android.content.res.AssetFileDescriptor afd = assetFd;
            assetFd = null;
            if (afd != null) {
                try { afd.close(); } catch (Exception ignored) { Logs.once("MoonVideoBg.java:afdclose", ignored); }
            }
            if (codec == c) codec = null;
            if (extractor == ex) extractor = null;
            // Surface 由本线程释放：主线程只在没有解码线程时才直接释放，避免抢同一块内存
            try { surf.release(); } catch (Exception ignored) { Logs.once("MoonVideoBg.java:srel", ignored); }
            if (g == gen) { surface = null; thread = null; }
        }
    }

    private void releaseVideo() {
        quit = true;
        gen++;                                  // 作废在跑的解码线程
        Thread t = thread;
        Surface s = surface;
        surface = null;
        extractor = null;
        codec = null;
        if (t == null || !t.isAlive()) {
            if (s != null) { try { s.release(); } catch (Exception ignored) { Logs.once("MoonVideoBg.java:rs", ignored); } }
        }
        // 线程还活着：Surface 交给它的 finally 释放，这里不碰
    }

    private void notifyState(boolean r) {
        if (rendering == r) return;
        rendering = r;
        if (listener != null) listener.onRenderState(r);
    }

    /** centerCrop：16:10 视频铺满任意屏比、不拉伸变形（竖屏居中裁成竖幅，正是静态底图的取景） */
    private void applyTransform() {
        if (texW <= 0 || texH <= 0) return;
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        float vr = texW / (float) texH;
        float tr = w / (float) h;
        Matrix m = new Matrix();
        if (vr > tr) {
            float s = vr / tr;
            m.setScale(s, 1f);
            m.postTranslate(-(w * (s - 1f)) / 2f, 0f);
        } else {
            float s = tr / vr;
            m.setScale(1f, s);
            m.postTranslate(0f, -(h * (s - 1f)) / 2f);
        }
        setTransform(m);
    }

    // ===================== TextureView 回调 =====================
    @Override public void onSurfaceTextureAvailable(SurfaceTexture st, int w, int h) {
        surfaceReady = true;
        applyTransform();
        if (wantPlay && (thread == null || !thread.isAlive())) scheduleStart();
    }

    @Override public void onSurfaceTextureSizeChanged(SurfaceTexture st, int w, int h) {
        applyTransform();
    }

    @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture st) {
        surfaceReady = false;
        releaseVideo();
        notifyState(false);
        return true;
    }

    @Override public void onSurfaceTextureUpdated(SurfaceTexture st) { }

    @Override protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        removeCallbacks(startRun);
        releaseVideo();
    }
}