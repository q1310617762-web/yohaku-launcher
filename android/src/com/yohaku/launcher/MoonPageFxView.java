package com.yohaku.launcher;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;
import android.view.animation.LinearInterpolator;

import java.io.InputStream;
import java.util.Random;

/**
 * 空月之歌（MOON）皮肤专属切页过渡：「星落成拱 · 穿云版」（方案 B+ v3 · 官网节奏 3.2s）。
 *
 * 磁贴桌面（月落）→ 全部应用页（星轨过境）：
 *   0.0–1.6s  穿云：三层云自屏底涌过屏幕、速度线、云内泛白；云最厚（1.02–1.52s）时
 *             在雾白里完成新旧页底图交接（桌面压暗 35% → 全部应用页淡入）；
 *   1.6–2.6s  穿出云顶 · 星落成拱：六颗星光拖尾坠向正拱落位点（首星 1.60s，间隔 50ms，各 320ms），
 *             落位爆双冲击环 + 8 星屑，星轨弧线 1.78–2.56s 自拱顶描出，图标 1.95s 起依次回弹落位；
 *   2.1–3.2s  界面收束：标签 / 顶栏 / 底栏 / 字母轨 / 标题 / 页码依次淡入。
 * 返回 = 同一时间轴原路倒放。
 *
 * 分工：本层在页面之上只画「云层 + 速度线 + 泛白 + 压暗 + 六星/冲击环」（仅用屏幕比例定位）；
 * 全部应用页自身的底图、星轨、图标、文字由 MoonTrackView 的 intro 时间轴按同一个 t（秒）自绘，
 * 由回调 Sync.onIntroTime(t) 逐帧同步。只挂在 root 顶层（settingsPane 之下），空闲时 INVISIBLE 不拦截触摸。
 */
public class MoonPageFxView extends View {

    public static final int DIR_TO_APPS = 0;
    public static final int DIR_TO_START = 1;
    /** 前进时间轴总长（秒），与设计稿一致 */
    public static final float DUR = 3.2f;

    private static final float RING_LIFE = 0.45f;
    private static final float STAR_DUR = 0.32f;
    private static final float STAR_T0 = 1.60f;
    private static final float STAR_STEP = 0.050f;
    private static final int N_STREAKS = 8;
    private static final long REDUCED_DUR = 140L;

    /** 与页面同步：t 为前进时间轴上的秒数（0 → 3.2）；返回时由 3.2 倒回 0 */
    public interface Sync {
        void onIntroTime(float t);
        /** 当前页在屏上的拱形落位点（已含页面缩放），px；返回节点数 */
        int introNodes(float[] outXY);
        /** 星落图层的尺寸倍率（竖屏 1，横屏随节点半径缩小） */
        float introScale();
        void onIntroEnd();
    }

    private final Paint bmpPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF dst = new RectF();
    private final float[] nodeXY = new float[12];

    private Bitmap bmFar, bmMid, bmNear, bmStreak;
    private boolean assetsTried;

    // 速度线参数（按 1200×1920 预览基准归一化到屏幕比例）
    private final float[] stU = new float[N_STREAKS], stW = new float[N_STREAKS];
    private final float[] stL = new float[N_STREAKS], stT = new float[N_STREAKS], stK = new float[N_STREAKS];

    private ValueAnimator anim;
    private Sync sync;
    private int direction = DIR_TO_APPS;
    private float t = 0f;
    private int w, h;

    public MoonPageFxView(Context c) {
        super(c);
        linePaint.setStyle(Paint.Style.STROKE);
        linePaint.setStrokeCap(Paint.Cap.ROUND);
        fillPaint.setStyle(Paint.Style.FILL);
        Random rnd = new Random(424242L);
        for (int i = 0; i < N_STREAKS; i++) {
            float x = 70f + rnd.nextFloat() * 1060f;
            float ww = 26f + rnd.nextFloat() * 38f;
            float ll = 260f + rnd.nextFloat() * 300f;
            stU[i] = x / 1200f;
            stW[i] = ww / 1200f;
            stL[i] = ll / 1920f;
            stT[i] = rnd.nextFloat() * 0.09f;
            stK[i] = 0.6f + rnd.nextFloat() * 0.4f;
        }
        setVisibility(INVISIBLE);
    }

    private void ensureAssets() {
        if (assetsTried) return;
        assetsTried = true;
        bmFar = load("moon/cloud_far.webp");
        bmMid = load("moon/cloud_mid.webp");
        bmNear = load("moon/cloud_near.webp");
        bmStreak = load("moon/cloud_streak.webp");
    }

    private Bitmap load(String path) {
        try (InputStream is = getContext().getAssets().open(path)) {
            return BitmapFactory.decodeStream(is);
        } catch (Throwable ignored) {
            return null;
        }
    }

    @Override
    protected void onSizeChanged(int nw, int nh, int ow, int oh) {
        super.onSizeChanged(nw, nh, ow, oh);
        w = nw;
        h = nh;
    }

    /** 播放一次过渡（dir = DIR_TO_APPS / DIR_TO_START），打断上一次播放时从头开始 */
    public void play(int dir, Sync s) {
        this.sync = s;
        this.direction = dir;
        if (anim != null) {
            ValueAnimator old = anim;
            anim = null;
            old.cancel();
        }
        final float tStart = dir == DIR_TO_APPS ? 0f : DUR;
        final float tEnd = dir == DIR_TO_APPS ? DUR : 0f;
        if (w == 0 || h == 0) {
            t = tEnd;
            if (s != null) { s.onIntroTime(tEnd); s.onIntroEnd(); }
            sync = null;
            return;
        }
        ensureAssets();
        // 系统关闭动画 / 省电：降级为 140ms 交叉淡入（直接到位，只让遮罩做一个极短淡出）
        boolean reduced = false;
        try {
            if (!ValueAnimator.areAnimatorsEnabled()) reduced = true;
        } catch (Throwable ignored) { Logs.once("MoonPageFxView.java:141", ignored); }
        if (reduced) {
            t = tEnd;
            setVisibility(INVISIBLE);
            invalidate();
            if (s != null) { s.onIntroTime(tEnd); s.onIntroEnd(); }
            sync = null;
            return;
        }
        setVisibility(VISIBLE);
        t = tStart;
        pushTime(tStart);
        final ValueAnimator a = ValueAnimator.ofFloat(0f, 1f);
        a.setDuration((long) (DUR * 1000f));
        a.setInterpolator(new LinearInterpolator());
        a.addUpdateListener(va -> {
            if (anim != va) return;
            float p = (float) va.getAnimatedValue();
            t = tStart + (tEnd - tStart) * p;
            pushTime(t);
        });
        a.addListener(new AnimatorListenerAdapter() {
            private boolean cancelled;
            @Override public void onAnimationCancel(Animator an) { cancelled = true; }
            @Override public void onAnimationEnd(Animator an) {
                if (anim == an) anim = null;
                if (cancelled) return;
                t = tEnd;
                pushTime(tEnd);
                setVisibility(INVISIBLE);
                invalidate();
                Sync s2 = sync;
                sync = null;
                if (s2 != null) s2.onIntroEnd();
            }
        });
        anim = a;
        try { a.start(); } catch (Throwable ignored) { Logs.once("MoonPageFxView.java:178", ignored); }
    }

    private void pushTime(float tt) {
        Sync s = sync;
        if (s != null) s.onIntroTime(tt);
        invalidate();
    }

    public void cancel() {
        if (anim != null) {
            ValueAnimator old = anim;
            anim = null;
            old.cancel();
        }
        sync = null;
        t = 0f;
        setVisibility(INVISIBLE);
        invalidate();
    }

    // ===================== 数值工具 =====================
    private static float clamp01(float v) { return v < 0f ? 0f : (v > 1f ? 1f : v); }

    private static float eoc(float x) {
        x = clamp01(x);
        float u = 1f - x;
        return 1f - u * u * u;
    }

    /** 云层不透明度包络：0→(r) 拉满 →(f0) 持稳 →(f1) 散尽 */
    private static float cloudEnv(float t, float r, float f0, float f1, float peak) {
        if (t <= 0f || t >= f1) return 0f;
        if (t < r) return peak * eoc(t / r);
        if (t <= f0) return peak;
        return peak * (1f - eoc((t - f0) / (f1 - f0)));
    }

    /** 带起点的包络：t0→r 平滑拉满，f0 前持稳，f0→f1 散尽 */
    private static float smoothEnv(float t, float t0, float r, float f0, float f1, float peak) {
        if (t <= t0 || t >= f1) return 0f;
        if (t < r) {
            float u = (t - t0) / (r - t0);
            return peak * (u * u * (3f - 2f * u));
        }
        if (t <= f0) return peak;
        return peak * (1f - eoc((t - f0) / (f1 - f0)));
    }

    private static int withAlpha(int color, int alpha) {
        alpha = Math.max(0, Math.min(255, alpha));
        return (color & 0x00FFFFFF) | (alpha << 24);
    }

    // ===================== 绘制 =====================
    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (w <= 0 || h <= 0 || sync == null) return;
        final float t = this.t;
        if (t <= 0f || t >= DUR) return;

        final float W = w, H = h;

        // 0) 旧页压暗 35%（0–1.0s 缓入；新页底图淡入后撤掉）
        float wv = eoc(clamp01((t - 1.02f) / 0.50f));
        float dimA = 0.35f * eoc(clamp01(t / 1.00f)) * (1f - wv);
        if (dimA > 0.003f) {
            fillPaint.setColor(withAlpha(0xFF04081A, Math.round(255f * dimA)));
            canvas.drawRect(0f, 0f, W, H, fillPaint);
        }

        // 1) 远层雾云（垫底，慢）
        float qFar = clamp01(t / 2.60f);
        float aFar = cloudEnv(t, 0.70f, 1.45f, 2.50f, 0.55f);
        if (bmFar != null && aFar > 0.004f) {
            float dw = W * (1.00f + 0.35f * qFar);
            float cx = W * 0.5f + 30f * (W / 1200f) * (float) Math.sin(qFar * 3.1f);
            float cy = 1.50f * H - 2.30f * H * (float) Math.pow(qFar, 1.25f);
            drawSprite(canvas, bmFar, cx, cy, dw, dw * 1000f / 1200f, aFar);
        }
        // 2) 中层云
        float qMid = clamp01((t + 0.05f) / 2.20f);
        float aMid = cloudEnv(t, 0.60f, 1.25f, 2.25f, 0.88f);
        if (bmMid != null && aMid > 0.004f) {
            float dw = W * (1300f / 1200f) * (0.88f + 0.95f * (float) Math.pow(qMid, 1.15f));
            float cx = W * 0.5f - 40f * (W / 1200f) * (qMid - 0.5f);
            float cy = 1.42f * H - 1.84f * H * (float) Math.pow(qMid, 1.30f);
            drawSprite(canvas, bmMid, cx, cy, dw, dw * 950f / 1300f, aMid);
        }
        // 3) 近层云（最大、最快，纵向拉伸保留速度感）
        float qNear = clamp01((t + 0.10f) / 1.95f);
        float aNear = cloudEnv(t, 0.55f, 1.15f, 2.00f, 0.92f);
        if (bmNear != null && aNear > 0.004f) {
            float dw = W * (1500f / 1200f) * (0.95f + 1.70f * (float) Math.pow(qNear, 1.30f));
            float dh = dw * (1100f / 1500f) * (1.0f + 0.50f * (float) Math.pow(qNear, 1.8f));
            float cx = W * 0.5f + 50f * (W / 1200f) * (qNear - 0.4f);
            float cy = 1.52f * H - 2.14f * H * (float) Math.pow(qNear, 1.35f);
            drawSprite(canvas, bmNear, cx, cy, dw, dh, aNear);
        }
        // 4) 云层速度线（纵向拖影）
        float aSt = cloudEnv(t, 0.50f, 1.10f, 1.95f, 0.42f);
        if (bmStreak != null && aSt > 0.004f) {
            for (int i = 0; i < N_STREAKS; i++) {
                float pq = (t - 0.20f - stT[i]) / 1.15f;
                if (pq <= 0f || pq >= 1f) continue;
                float sy = H * (1.1875f - 1.552f * (float) Math.pow(pq, 1.10f));
                float sw = stW[i] * W, sl = stL[i] * H;
                float sx = stU[i] * W;
                float al = aSt * stK[i] * (0.30f + 0.70f * (float) Math.sin(Math.PI * pq));
                if (al <= 0.004f) continue;
                drawSprite(canvas, bmStreak, sx, sy, sw, sl, al);
            }
        }
        // 5) 云内泛白（云最厚处一层雾白）
        float aWhite = smoothEnv(t, 0.50f, 1.05f, 1.35f, 2.15f, 0.42f);
        if (aWhite > 0.004f) {
            fillPaint.setColor(withAlpha(0xFFE0ECFF, Math.round(255f * aWhite)));
            canvas.drawRect(0f, 0f, W, H, fillPaint);
        }
        // 6) 六星坠落（穿出云顶后：首星 1.60s，间隔 50ms，各 320ms；落位爆双冲击环 + 8 星屑）
        drawStars(canvas, t, W, H);
    }

    private void drawSprite(Canvas canvas, Bitmap bm, float cx, float cy, float dw, float dh, float alpha) {
        dst.set(cx - dw * 0.5f, cy - dh * 0.5f, cx + dw * 0.5f, cy + dh * 0.5f);
        bmpPaint.setAlpha(Math.round(255f * clamp01(alpha)));
        canvas.drawBitmap(bm, null, dst, bmpPaint);
        bmpPaint.setAlpha(255);
    }

    private void drawStars(Canvas canvas, float t, float W, float H) {
        Sync s = sync;
        if (s == null) return;
        int n = s.introNodes(nodeXY);
        if (n <= 0) return;
        float kk = W / (H > W ? 2560f : 1600f);     // 每设计单位对应 px（平板横竖屏均为 1）
        float sc = Math.max(0.25f, s.introScale()) * kk;
        float dxS = 0.0433f * W, dy0 = -0.0365f * H;
        float dxC = 0.0283f * W, dyC = -0.1302f * H;

        for (int i = 0; i < n; i++) {
            float tx = nodeXY[i * 2], ty = nodeXY[i * 2 + 1];
            float ts = STAR_T0 + STAR_STEP * i;
            float p = (t - ts) / STAR_DUR;
            if (p > 0f && p < 1f) {
                // 拖尾：二次贝塞尔（起点在目标上方偏右屏外，接近垂直下落），p^1.9 加速
                float pe = (float) Math.pow(p, 1.9f);
                float gIn = 0.35f + 0.65f * Math.min(1f, p * 3.5f);
                float sx0 = tx + dxS, sy0 = dy0;
                float cx0 = tx + dxC, cy0 = ty + dyC;
                final int segs = 16;
                for (int j = 0; j < segs; j++) {
                    float pa = pe - 0.016f * j, pb = pe - 0.016f * (j + 1);
                    if (pa <= 0f) break;
                    if (pb < 0f) pb = 0f;
                    float ua = 1f - pa, ub = 1f - pb;
                    float ax = ua * ua * sx0 + 2f * ua * pa * cx0 + pa * pa * tx;
                    float ay = ua * ua * sy0 + 2f * ua * pa * cy0 + pa * pa * ty;
                    float bx = ub * ub * sx0 + 2f * ub * pb * cx0 + pb * pb * tx;
                    float by = ub * ub * sy0 + 2f * ub * pb * cy0 + pb * pb * ty;
                    float kf = j / (float) segs;
                    float al = (float) Math.pow(1f - kf, 1.6f) * gIn;
                    float wdt = Math.max(1f, 12f * (1f - kf * 0.82f) * sc);
                    linePaint.setStrokeWidth(wdt + 5.3f * sc);
                    linePaint.setColor(withAlpha(0xFFA8CEFF, Math.round(150f * al)));
                    canvas.drawLine(ax, ay, bx, by, linePaint);
                    linePaint.setStrokeWidth(wdt);
                    linePaint.setColor(withAlpha(0xFFE0EEFF, Math.round(238f * al)));
                    canvas.drawLine(ax, ay, bx, by, linePaint);
                }
                // 星头三层光斑
                float ub = 1f - pe;
                float hx = ub * ub * sx0 + 2f * ub * pe * cx0 + pe * pe * tx;
                float hy = ub * ub * sy0 + 2f * ub * pe * cy0 + pe * pe * ty;
                fillPaint.setColor(withAlpha(0xFFA0CCFF, 70));
                canvas.drawCircle(hx, hy, 20f * sc, fillPaint);
                fillPaint.setColor(withAlpha(0xFFBEDEFF, 130));
                canvas.drawCircle(hx, hy, 11f * sc, fillPaint);
                fillPaint.setColor(0xFFFCFDFF);
                canvas.drawCircle(hx, hy, 5.5f * sc, fillPaint);
            } else if (p >= 1f) {
                float age = t - ts - STAR_DUR;
                if (age >= 0f && age < RING_LIFE) {
                    float e = age / RING_LIFE;
                    float al = (float) Math.pow(1f - e, 1.6f);
                    float rr = (40f + 109.3f * e) * sc;
                    linePaint.setStrokeWidth(Math.max(1f, 4.53f * (1f - e * 0.55f) * sc));
                    linePaint.setColor(withAlpha(0xFFD6EAFF, Math.round(235f * al)));
                    canvas.drawCircle(tx, ty, rr, linePaint);
                    float rr2 = (24f + 58.7f * e) * sc;
                    linePaint.setStrokeWidth(Math.max(1f, 2.67f * (1f - e * 0.5f) * sc));
                    linePaint.setColor(withAlpha(0xFFECF6FF, Math.round(150f * al)));
                    canvas.drawCircle(tx, ty, rr2, linePaint);
                    // 8 颗星屑飞散
                    fillPaint.setColor(withAlpha(0xFFE6F3FF, Math.round(235f * al)));
                    float rad = (37.3f + 82.7f * e) * sc;
                    float ss = Math.max(1f, 3.87f * (1f - e * 0.55f) * sc);
                    for (int q = 0; q < 8; q++) {
                        double ang = q * Math.PI / 4.0 + 0.3;
                        float px = tx + (float) Math.cos(ang) * rad;
                        float py = ty + (float) Math.sin(ang) * rad;
                        canvas.drawCircle(px, py, ss, fillPaint);
                    }
                }
            }
        }
    }
}