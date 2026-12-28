package com.yohaku.launcher;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.LinearInterpolator;
import android.animation.ValueAnimator;
import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;

import java.util.List;
import java.util.Random;

/**
 * 闲置特效覆盖层：作为 startPane 的子 View 盖在桌面上，可跨磁贴绘制。
 * 只 invalidate，不 requestLayout（铁律）。同一时刻只演示一种特效、一块主磁贴。
 */
public class IdleFxLayer extends View {
    public static final int FX_FIREWORKS = 0;  // 方块爆散：大量小方块炸开、绕磁贴旋转两圈后聚合
    public static final int FX_SAKURA = 1;     // 樱花下落：主磁贴静止，只有花瓣动
    public static final int FX_VORTEX = 2;     // 漩涡吸入：主磁贴 + 相邻图标一起被吸入
    public static final int FX_BLOCK_WAVE = 3; // 碎块波浪：磁贴切成小方块后起伏涌动再拼回

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private ValueAnimator anim;
    private int effect = -1;
    private float progress = 0f;
    private Bitmap snap;
    private float cx, cy;
    private int tileW, tileH;
    private List<Bitmap> neighborSnaps;
    private float[] neighborCenters;
    private Runnable onDone;

    private float[][] burstDX, burstDY, burstSpin, burstScale;        // 方块爆散：随机散开向量
    private float[] petalX, petalY, petalSpeed, petalPhase;         // 樱花 14 瓣
    private int blockCols, blockRows;                               // 小方块网格
    private float[][] blockJitter;
    private final Random rnd = new Random();
    private final Rect srcR = new Rect();
    private final RectF dstR = new RectF();

    public IdleFxLayer(Context c) {
        super(c);
        paint.setFilterBitmap(true);
    }

    public boolean isBusy() { return anim != null && anim.isRunning(); }

    public void setNeighbors(List<Bitmap> snaps, float[] centers) {
        neighborSnaps = snaps;
        neighborCenters = centers;
    }

    public void play(int fx, Bitmap s, float x, float y, int w, int h, Runnable done) {
        cancel();
        effect = fx; snap = s; cx = x; cy = y; tileW = w; tileH = h; onDone = done;
        prepare();
        anim = ValueAnimator.ofFloat(0f, 1f);
        anim.setDuration(fx == FX_SAKURA ? 1500 : (fx == FX_BLOCK_WAVE ? 1900 : 2300));
        anim.setInterpolator(fx == FX_BLOCK_WAVE || fx == FX_FIREWORKS
                ? new LinearInterpolator() : new DecelerateInterpolator(1.2f));
        anim.addUpdateListener(a -> { progress = (float) a.getAnimatedValue(); invalidate(); });
        anim.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator a) { finish(); }
            @Override public void onAnimationCancel(Animator a) { finish(); }
        });
        anim.start();
    }

    public void cancel() {
        if (anim != null) { anim.cancel(); anim = null; }
    }

    private void finish() {
        Bitmap old = snap;
        List<Bitmap> oldNeighbors = neighborSnaps;
        anim = null; effect = -1; snap = null; neighborSnaps = null; neighborCenters = null;
        progress = 0f;
        // snapshot 是特效专用的临时位图，播完就回收，别把每 15 秒一张的垃圾留给 GC
        recycleQuietly(old);
        if (oldNeighbors != null) {
            for (Bitmap b : oldNeighbors) if (b != old) recycleQuietly(b);
        }
        invalidate();
        if (onDone != null) { Runnable r = onDone; onDone = null; r.run(); }
    }

    private static void recycleQuietly(Bitmap b) {
        if (b == null || b.isRecycled()) return;
        try { b.recycle(); } catch (Exception ignored) { Logs.once("IdleFxLayer.java:96", ignored); }
    }

    private void prepare() {
        petalX = new float[14]; petalY = new float[14];
        petalSpeed = new float[14]; petalPhase = new float[14];
        for (int i = 0; i < 14; i++) {
            petalX[i] = rnd.nextFloat();
            petalY[i] = rnd.nextFloat() * 0.3f;
            petalSpeed[i] = 0.5f + rnd.nextFloat() * 0.8f;
            petalPhase[i] = rnd.nextFloat() * (float) (Math.PI * 2);
        }
        // 碎块波浪：按磁贴宽高比切成接近正方形的小块，2×2 约 144 块，4×2 约 72 块
        blockCols = 12;
        blockRows = Math.max(4, Math.round(blockCols * tileH / (float) tileW));
        blockJitter = new float[blockRows][blockCols];
        for (int r = 0; r < blockRows; r++) {
            for (int col = 0; col < blockCols; col++) {
                blockJitter[r][col] = rnd.nextFloat() * 2f - 1f;
            }
        }
        // 方块爆散：每块沿随机方向炸到磁贴外，远近、角度、旋转都不同，避免排成整齐圆环
        burstDX = new float[blockRows][blockCols];
        burstDY = new float[blockRows][blockCols];
        burstSpin = new float[blockRows][blockCols];
        burstScale = new float[blockRows][blockCols];
        float maxR = (float) Math.hypot(tileW, tileH) / 2f;
        for (int r = 0; r < blockRows; r++) {
            for (int col = 0; col < blockCols; col++) {
                float ox = (col + 0.5f) / blockCols - 0.5f;
                float oy = (r + 0.5f) / blockRows - 0.5f;
                float baseAngle = (float) Math.atan2(oy * tileH, ox * tileW);
                float angle = baseAngle + (rnd.nextFloat() - 0.5f) * 0.9f;
                float dist = maxR * (0.55f + rnd.nextFloat() * 0.58f);
                burstDX[r][col] = (float) Math.cos(angle) * dist;
                burstDY[r][col] = (float) Math.sin(angle) * dist;
                burstSpin[r][col] = (rnd.nextFloat() - 0.5f) * 720f;
                burstScale[r][col] = 0.82f + rnd.nextFloat() * 0.20f;
            }
        }
    }

    @Override protected void onDraw(Canvas c) {
        super.onDraw(c);
        if (effect < 0 || snap == null) return;
        switch (effect) {
            case FX_FIREWORKS: drawFireworks(c); break;
            case FX_SAKURA: drawSakura(c); break;
            case FX_VORTEX: drawVortex(c); break;
            case FX_BLOCK_WAVE: drawBlockWave(c); break;
        }
    }

    /** E1: 方块爆散 —— 磁贴本体隐藏、露出桌面，碎片沿随机方向散开后再拼回 */
    private void drawFireworks(Canvas c) {
        float left = cx - tileW / 2f, top = cy - tileH / 2f;
        float bw = tileW / (float) blockCols;
        float bh = tileH / (float) blockRows;

        float burstT = clamp01(progress / 0.42f);
        float holdT = clamp01((progress - 0.42f) / 0.26f);
        float settleT = clamp01((progress - 0.68f) / 0.32f);
        float burstEase = easeOut(burstT);
        float settleEase = easeInOut(settleT);

        for (int r = 0; r < blockRows; r++) {
            for (int col = 0; col < blockCols; col++) {
                float bx = left + (col + 0.5f) * bw;
                float by = top + (r + 0.5f) * bh;
                float targetX = cx + burstDX[r][col] * (1f + 0.10f * holdT);
                float targetY = cy + burstDY[r][col] * (1f + 0.10f * holdT);

                float x, y;
                if (progress < 0.42f) {
                    x = bx + (targetX - bx) * burstEase;
                    y = by + (targetY - by) * burstEase;
                } else if (progress < 0.68f) {
                    x = targetX;
                    y = targetY;
                } else {
                    x = targetX + (bx - targetX) * settleEase;
                    y = targetY + (by - targetY) * settleEase;
                }

                float rot = progress < 0.68f
                        ? burstSpin[r][col] * burstEase
                        : burstSpin[r][col] * (1f - settleEase);
                float scale = 1f + (burstScale[r][col] - 1f) * (1f - settleEase);

                srcR.set(col * snap.getWidth() / blockCols,
                        r * snap.getHeight() / blockRows,
                        (col + 1) * snap.getWidth() / blockCols,
                        (r + 1) * snap.getHeight() / blockRows);
                c.save();
                c.translate(x, y);
                c.rotate(rot);
                c.scale(scale, scale);
                dstR.set(-bw / 2f, -bh / 2f, bw / 2f, bh / 2f);
                c.drawBitmap(snap, srcR, dstR, paint);
                c.restore();
            }
        }
    }

    /** E4: 磁贴切成小方块，先散开，再像波浪一样起伏涌动，最后拼回原样 */
    private void drawBlockWave(Canvas c) {
        float left = cx - tileW / 2f, top = cy - tileH / 2f;
        // 0→0.22 散开；0.22→0.70 保持方块；0.70→1 收拢拼回
        float open = progress < 0.22f ? easeOut(progress / 0.22f)
                : progress < 0.70f ? 1f
                : 1f - easeOut((progress - 0.70f) / 0.30f);
        // 波浪幅度在两端收住，避免一开始/结束还在抖
        float env = progress < 0.20f ? progress / 0.20f
                : progress > 0.80f ? (1f - progress) / 0.20f : 1f;
        float amp = Math.min(tileW, tileH) * 0.12f * open * env;
        float bw = tileW / (float) blockCols;
        float bh = tileH / (float) blockRows;

        for (int r = 0; r < blockRows; r++) {
            for (int col = 0; col < blockCols; col++) {
                float bx = left + (col + 0.5f) * bw;
                float by = top + (r + 0.5f) * bh;
                float ox = (col - (blockCols - 1) / 2f)
                        / Math.max(1f, (blockCols - 1) / 2f);
                float oy = (r - (blockRows - 1) / 2f)
                        / Math.max(1f, (blockRows - 1) / 2f);
                float spread = Math.min(bw, bh) * 0.18f * open;
                float dx = ox * spread;
                float dy = oy * spread;

                float phase = col * 0.62f + r * 0.34f;
                float wave = (float) Math.sin(progress * Math.PI * 2f * 2.15f - phase);
                float ripple = (float) Math.sin(progress * Math.PI * 2f * 3.1f - phase * 1.4f);
                dx += wave * amp * 0.22f + ripple * amp * 0.08f;
                dy += wave * amp;

                float rot = (blockJitter[r][col] * 8f + wave * 3.5f) * open;
                float scale = 1f - 0.16f * open;

                srcR.set(col * snap.getWidth() / blockCols,
                        r * snap.getHeight() / blockRows,
                        (col + 1) * snap.getWidth() / blockCols,
                        (r + 1) * snap.getHeight() / blockRows);
                c.save();
                c.translate(bx + dx, by + dy);
                c.rotate(rot);
                c.scale(scale, scale);
                dstR.set(-bw / 2f, -bh / 2f, bw / 2f, bh / 2f);
                c.drawBitmap(snap, srcR, dstR, paint);
                c.restore();
            }
        }
    }

    private float easeOut(float t) { return 1f - (1f - t) * (1f - t); }
    private float easeIn(float t) { return t * t; }
    private float easeInOut(float t) {
        t = clamp01(t);
        return t < 0.5f ? 2f * t * t : 1f - 2f * (1f - t) * (1f - t);
    }
    private float smoothStep(float t) {
        t = clamp01(t);
        return t * t * (3f - 2f * t);
    }
    private float clamp01(float t) { return Math.max(0f, Math.min(1f, t)); }

    /** E2: 樱花从磁贴顶部下落，主磁贴完全静止 */
    private void drawSakura(Canvas c) {
        float left = cx - tileW / 2f, top = cy - tileH / 2f;
        paint.setColor(0xFFFFB7C5);
        for (int i = 0; i < 14; i++) {
            float py = petalY[i] + progress * petalSpeed[i];
            if (py > 1.3f) continue;
            float px = left + petalX[i] * tileW
                    + (float) Math.sin(progress * 6f + petalPhase[i]) * dp(14);
            float y = top + py * tileH * 1.2f;
            c.save();
            c.translate(px, y);
            c.rotate(progress * 720f + petalPhase[i] * 57.3f);
            c.drawOval(-dp(5), -dp(3), dp(5), dp(3), paint);
            c.restore();
        }
    }

    /** E3: 极坐标漩涡吸入 —— 主磁贴 + 相邻磁贴图标都被吸入主磁贴中心 */
    private void drawVortex(Canvas c) {
        float in = progress < 0.5f
                ? easeIn(progress * 2f)
                : 1f - easeOut((progress - 0.5f) * 2f);
        drawSwirl(c, snap, cx, cy, tileW, tileH, in, 1f, cx, cy);
        if (neighborSnaps != null && neighborCenters != null) {
            int count = Math.min(neighborSnaps.size(), neighborCenters.length / 2);
            for (int k = 0; k < count; k++) {
                Bitmap b = neighborSnaps.get(k);
                if (b == null) continue;
                float nx = neighborCenters[k * 2], ny = neighborCenters[k * 2 + 1];
                float dist = (float) Math.hypot(nx - cx, ny - cy);
                float strength = dist < tileW * 1.2f ? 0.5f : 0.25f;
                drawSwirl(c, b, nx, ny, b.getWidth(), b.getHeight(),
                        in * strength, strength, cx, cy);
            }
        }
    }

    /** 把一块 bitmap 按极坐标（旋转 + 缩放）吸向 (tx,ty) */
    private void drawSwirl(Canvas c, Bitmap b, float bx, float by, int w, int h,
                           float amount, float strength, float tx, float ty) {
        float s = Math.max(0.02f, 1f - amount * 0.95f);
        float angle = amount * 720f;
        c.save();
        c.translate(tx, ty);
        c.rotate(angle);
        c.scale(s, s);
        c.translate(-(bx - tx) * strength, -(by - ty) * strength);
        c.drawBitmap(b, bx - w / 2f, by - h / 2f, paint);
        c.restore();
    }

    private float dp(float v) { return v * getResources().getDisplayMetrics().density; }
}
