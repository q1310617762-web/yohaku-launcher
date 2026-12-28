package com.yohaku.launcher;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.view.View;
import android.view.animation.LinearInterpolator;

import java.util.Random;

/**
 * 若娜瓦（RONOVA）皮肤专属切页过渡：「星垣启幕」。
 *
 * 磁贴页 → 全部应用页（DIR_TO_APPS）：
 *   暗红幕布压下 → 屏幕中心点起七芒星核 → 七条元素色星轨从中心螺旋射出
 *   → 命之座金环带着七枚菱形元素节点向外展开 → 星尘余烬四散上浮 → 全部应用页落定。
 * 全部应用页 → 磁贴页（DIR_TO_START）：
 *   星尘与元素星轨由外向中心收束，金环回缩，星核一闪而灭，磁贴页从暗处浮回。
 *
 * 只挂在 root 顶层（settingsPane 之下），不拦截触摸（INVISIBLE 时完全不参与命中）。
 * onDraw 内零对象分配，全部只 invalidate()，绝不 requestLayout。
 */
public class RonovaPageFxView extends View {

    public static final int DIR_TO_APPS = 0;
    public static final int DIR_TO_START = 1;

    /** 七元素色（按分类印摆放顺序）：火 / 水 / 风 / 雷 / 草 / 冰 / 岩 */
    private static final int[] ELEMENT_COLORS = {
            0xFFFF6640, 0xFF00C0FF, 0xFF32D7A0, 0xFFCC80FF,
            0xFF90CC00, 0xFF80FFFF, 0xFFFFAC00
    };

    private static final int GOLD_LINE = 0xFFE8B44A;
    private static final int GOLD_LIGHT = 0xFFFFE7A6;
    private static final int GOLD_CORE = 0xFFFFF3C8;
    private static final int CRIMSON = 0xFFF24A6B;

    private static final long DUR_TO_APPS = 680L;
    private static final long DUR_TO_START = 540L;

    private static final int N_ELEMENTS = 7;
    private static final int TRAIL_SEG = 12;
    private static final float TRAIL_STEP = 0.042f;
    private static final int N_DUST = 46;

    private final float density;
    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dashPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint veilPaint = new Paint();

    private final Path starPath = new Path();
    private final Path diamondPath = new Path();

    private final float[] dustAng = new float[N_DUST];
    private final float[] dustDist = new float[N_DUST];
    private final float[] dustSize = new float[N_DUST];
    private final float[] dustDelay = new float[N_DUST];
    private final int[] dustColor = new int[N_DUST];

    private ValueAnimator anim;
    private float progress;
    private int direction = DIR_TO_APPS;

    private int w, h;
    private float cx, cy, unit, maxR;
    private Shader coreGlow;

    public RonovaPageFxView(Context c) {
        super(c);
        density = getResources().getDisplayMetrics().density;

        linePaint.setStyle(Paint.Style.STROKE);
        linePaint.setStrokeCap(Paint.Cap.ROUND);
        linePaint.setStrokeJoin(Paint.Join.ROUND);
        fillPaint.setStyle(Paint.Style.FILL);
        ringPaint.setStyle(Paint.Style.STROKE);
        ringPaint.setStrokeWidth(dp(1.35f));
        dashPaint.setStyle(Paint.Style.STROKE);
        dashPaint.setStrokeWidth(dp(1f));
        dashPaint.setPathEffect(new DashPathEffect(new float[]{dp(6f), dp(9f)}, 0f));

        // 四芒星（单位半径 1，尖角在上下左右）
        starPath.moveTo(0f, -1f);
        starPath.quadTo(0.13f, -0.13f, 1f, 0f);
        starPath.quadTo(0.13f, 0.13f, 0f, 1f);
        starPath.quadTo(-0.13f, 0.13f, -1f, 0f);
        starPath.quadTo(-0.13f, -0.13f, 0f, -1f);
        starPath.close();

        // 菱形（单位半径 1）
        diamondPath.moveTo(0f, -1f);
        diamondPath.lineTo(0.62f, 0f);
        diamondPath.lineTo(0f, 1f);
        diamondPath.lineTo(-0.62f, 0f);
        diamondPath.close();

        // 星尘：固定种子，每次切页分布一致；金色为主，夹少量暗红与元素色
        Random rnd = new Random(20261217L);
        for (int i = 0; i < N_DUST; i++) {
            dustAng[i] = rnd.nextFloat() * (float) (Math.PI * 2);
            dustDist[i] = 0.34f + rnd.nextFloat() * 0.72f;
            dustSize[i] = dp(1.1f + rnd.nextFloat() * 3.0f);
            dustDelay[i] = rnd.nextFloat() * 0.26f;
            float k = rnd.nextFloat();
            if (k < 0.44f) dustColor[i] = GOLD_LIGHT;
            else if (k < 0.78f) dustColor[i] = GOLD_LINE;
            else if (k < 0.90f) dustColor[i] = CRIMSON;
            else dustColor[i] = ELEMENT_COLORS[rnd.nextInt(N_ELEMENTS)];
        }

        setVisibility(INVISIBLE);
    }

    private float dp(float v) { return v * density; }

    @Override
    protected void onSizeChanged(int nw, int nh, int ow, int oh) {
        super.onSizeChanged(nw, nh, ow, oh);
        w = nw;
        h = nh;
        cx = nw * 0.5f;
        cy = nh * 0.5f;
        unit = Math.min(nw, nh);
        maxR = (float) Math.hypot(nw, nh) * 0.5f;
        coreGlow = new RadialGradient(cx, cy, Math.max(1f, maxR * 0.82f),
                new int[]{0x66F24A6B, 0x33C8102E, 0x00060407},
                new float[]{0f, 0.46f, 1f}, Shader.TileMode.CLAMP);
    }

    /** 播放一次过渡。dir = DIR_TO_APPS / DIR_TO_START；打断上一次播放时从头开始 */
    public void play(int dir) {
        direction = dir;
        if (anim != null) {
            ValueAnimator old = anim;
            anim = null;
            old.cancel();
        }
        if (w == 0 || h == 0) {
            // 还没布局完成：直接不播，避免抛异常
            return;
        }
        setVisibility(VISIBLE);
        progress = 0f;
        final ValueAnimator a = ValueAnimator.ofFloat(0f, 1f);
        a.setDuration(dir == DIR_TO_APPS ? DUR_TO_APPS : DUR_TO_START);
        a.setInterpolator(new LinearInterpolator());
        a.addUpdateListener(va -> {
            if (anim != va) return;
            progress = (float) va.getAnimatedValue();
            invalidate();
        });
        a.addListener(new AnimatorListenerAdapter() {
            private boolean cancelled;
            @Override public void onAnimationCancel(Animator an) { cancelled = true; }
            @Override public void onAnimationEnd(Animator an) {
                if (anim == an) anim = null;
                if (!cancelled) {
                    progress = 0f;
                    setVisibility(INVISIBLE);
                    invalidate();
                }
            }
        });
        anim = a;
        a.start();
    }

    public void cancel() {
        if (anim != null) {
            ValueAnimator old = anim;
            anim = null;
            old.cancel();
        }
        progress = 0f;
        setVisibility(INVISIBLE);
        invalidate();
    }

    private static float clamp01(float v) {
        return v < 0f ? 0f : (v > 1f ? 1f : v);
    }

    private static float easeOut(float t) {
        float u = 1f - t;
        return 1f - u * u;
    }

    private static float smooth(float e0, float e1, float x) {
        if (e1 <= e0) return x >= e1 ? 1f : 0f;
        float t = clamp01((x - e0) / (e1 - e0));
        return t * t * (3f - 2f * t);
    }

    private static int withAlpha(int color, float a) {
        int al = Math.round(clamp01(a) * 255f);
        return (color & 0x00FFFFFF) | (al << 24);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (w == 0 || h == 0 || progress <= 0f) return;

        final float p = clamp01(progress);
        final boolean toApps = direction == DIR_TO_APPS;

        drawVeil(canvas, p, toApps);
        drawConstellationRing(canvas, p, toApps);
        drawElementArcs(canvas, p, toApps);
        drawCoreFlare(canvas, p, toApps);
        drawDust(canvas, p, toApps);
    }

    /** 1. 暗红幕布 + 中心余晖：把两页的硬切缝盖住，中段最浓、两头归零 */
    private void drawVeil(Canvas canvas, float p, boolean toApps) {
        float peak = toApps ? 0.60f : 0.48f;
        float inEnd = toApps ? 0.26f : 0.22f;
        float a;
        if (p < inEnd) {
            a = peak * (p / inEnd);
        } else {
            a = peak * (float) Math.pow(Math.max(0f, 1f - (p - inEnd) / (1f - inEnd)), 1.35f);
        }
        // 实底：深黑偏暗红
        veilPaint.setShader(null);
        veilPaint.setColor(0xFF070306);
        veilPaint.setAlpha(Math.round(clamp01(a) * 255f));
        canvas.drawRect(0f, 0f, w, h, veilPaint);
        // 中心暗红余晖
        if (coreGlow != null) {
            float ga = (float) Math.sin(Math.PI * clamp01(p / 0.88f)) * (toApps ? 0.95f : 0.78f);
            veilPaint.setShader(coreGlow);
            veilPaint.setAlpha(Math.round(clamp01(ga) * 255f));
            canvas.drawRect(0f, 0f, w, h, veilPaint);
            veilPaint.setShader(null);
        }
    }

    /** 2. 命之座金环：细金环 + 内圈虚线环 + 七枚菱形元素节点，带旋转展开/回缩 */
    private void drawConstellationRing(Canvas canvas, float p, boolean toApps) {
        float rp = clamp01(p / 0.80f);
        if (rp <= 0f || rp >= 1f) return;
        float a = (float) Math.pow(Math.sin(Math.PI * rp), 0.8f);
        if (a < 0.012f) return;
        float e = easeOut(rp);
        float factor = toApps ? e : (1f - e);
        float radius = maxR * (0.10f + 0.96f * factor);
        float rot = (toApps ? 1f : -1f) * (14f + 34f * rp);

        canvas.save();
        canvas.rotate(rot, cx, cy);

        ringPaint.setColor(withAlpha(GOLD_LINE, a * 0.62f));
        canvas.drawCircle(cx, cy, radius, ringPaint);

        dashPaint.setColor(withAlpha(GOLD_LINE, a * 0.34f));
        canvas.drawCircle(cx, cy, radius * 0.84f, dashPaint);

        // 七枚菱形节点（与七元素同角度排布）
        for (int i = 0; i < N_ELEMENTS; i++) {
            double ang = -Math.PI / 2 + i * (Math.PI * 2 / N_ELEMENTS);
            float nx = cx + (float) Math.cos(ang) * radius;
            float ny = cy + (float) Math.sin(ang) * radius;
            int ec = ELEMENT_COLORS[i];

            fillPaint.setColor(withAlpha(ec, a * 0.26f));
            canvas.drawCircle(nx, ny, dp(7.5f) * (0.7f + 0.3f * a), fillPaint);

            float ds = dp(5.2f) * (0.75f + 0.35f * a);
            canvas.save();
            canvas.translate(nx, ny);
            canvas.scale(ds, ds);
            fillPaint.setColor(withAlpha(ec, a));
            canvas.drawPath(diamondPath, fillPaint);
            canvas.restore();
        }
        canvas.restore();
    }

    /** 3. 七条元素色星轨：从中心螺旋射出（回程时向中心收束），前端一颗四芒星 */
    private void drawElementArcs(Canvas canvas, float p, boolean toApps) {
        final float sign = toApps ? -1f : 1f;
        final float span = 0.70f;
        final float curl = 0.62f;

        for (int i = 0; i < N_ELEMENTS; i++) {
            float delay = i * 0.032f;
            float t = clamp01((p - delay) / span);
            if (t <= 0f) continue;

            float e = easeOut(t);
            float headS = toApps ? e : (1f - e);
            float fade = 1f - smooth(0.72f, 1f, t);
            int ec = ELEMENT_COLORS[i];
            float a0 = (float) (-Math.PI / 2 + i * (Math.PI * 2 / N_ELEMENTS));

            float prevX = 0f, prevY = 0f;
            boolean hasPrev = false;

            for (int k = 0; k <= TRAIL_SEG; k++) {
                float s = headS + sign * k * TRAIL_STEP;
                if (s < 0f) s = 0f;
                if (s > 1f) s = 1f;
                float radius = maxR * 0.90f * s;
                float ang = a0 + curl * s;
                float x = cx + (float) Math.cos(ang) * radius;
                float y = cy + (float) Math.sin(ang) * radius;

                if (hasPrev) {
                    float tailFrac = 1f - (k - 0.5f) / TRAIL_SEG;   // 1 = 靠近星头，0 = 尾端
                    if (tailFrac > 0f) {
                        float segA = fade * (float) Math.pow(tailFrac, 1.55f) * 0.86f;
                        linePaint.setColor(withAlpha(ec, segA));
                        linePaint.setStrokeWidth(dp(3.0f) * (0.30f + 0.70f * tailFrac));
                        canvas.drawLine(prevX, prevY, x, y, linePaint);
                    }
                }
                prevX = x; prevY = y; hasPrev = true;
                if (k == 0) {
                    // 星头
                    float headA = fade * smooth(0f, 0.08f, t);
                    if (headA > 0.02f) {
                        fillPaint.setColor(withAlpha(ec, headA * 0.30f));
                        canvas.drawCircle(x, y, dp(11f), fillPaint);
                        fillPaint.setColor(withAlpha(ec, headA * 0.72f));
                        canvas.drawCircle(x, y, dp(4.4f), fillPaint);
                        float ss = dp(10.5f) * (0.65f + 0.35f * headA);
                        canvas.save();
                        canvas.translate(x, y);
                        canvas.scale(ss, ss);
                        fillPaint.setColor(withAlpha(GOLD_CORE, headA));
                        canvas.drawPath(starPath, fillPaint);
                        canvas.restore();
                    }
                }
            }
        }
    }

    /** 4. 中心七芒星核：进页时快速绽放后收灭，回页时一闪而逝 */
    private void drawCoreFlare(Canvas canvas, float p, boolean toApps) {
        float size, alpha;
        if (toApps) {
            float bloom = smooth(0f, 0.17f, p);
            alpha = bloom * (1f - smooth(0.24f, 0.66f, p));
            size = unit * 0.21f * (0.25f + 0.75f * bloom);
        } else {
            float q = clamp01(p / 0.85f);
            float flash = (float) Math.sin(Math.PI * q);
            alpha = (float) Math.pow(Math.max(0f, flash), 1.2f);
            size = unit * 0.15f * (0.35f + 0.65f * flash);
        }
        if (alpha <= 0.02f) return;

        // 双层柔光
        fillPaint.setColor(withAlpha(0xFFFFC68A, alpha * 0.20f));
        canvas.drawCircle(cx, cy, size * 0.95f, fillPaint);
        fillPaint.setColor(withAlpha(0xFFFFD9A0, alpha * 0.34f));
        canvas.drawCircle(cx, cy, size * 0.42f, fillPaint);

        // 十字长芒
        linePaint.setColor(withAlpha(GOLD_LIGHT, alpha * 0.62f));
        linePaint.setStrokeWidth(dp(1.3f));
        canvas.drawLine(cx - size * 2.0f, cy, cx + size * 2.0f, cy, linePaint);
        linePaint.setColor(withAlpha(GOLD_LIGHT, alpha * 0.46f));
        canvas.drawLine(cx, cy - size * 1.55f, cx, cy + size * 1.55f, linePaint);
        // 斜向短芒
        linePaint.setColor(withAlpha(GOLD_LIGHT, alpha * 0.26f));
        float d = size * 0.72f;
        canvas.drawLine(cx - d, cy - d, cx + d, cy + d, linePaint);
        canvas.drawLine(cx - d, cy + d, cx + d, cy - d, linePaint);

        // 金白四芒星体
        canvas.save();
        canvas.translate(cx, cy);
        canvas.rotate(toApps ? 18f * p : -18f * p);
        canvas.scale(size, size);
        fillPaint.setColor(withAlpha(GOLD_CORE, alpha));
        canvas.drawPath(starPath, fillPaint);
        canvas.scale(0.52f, 0.52f);
        fillPaint.setColor(withAlpha(0xFFFFFFFF, alpha * 0.92f));
        canvas.drawPath(starPath, fillPaint);
        canvas.restore();
    }

    /** 5. 星尘余烬：进页由中心四散上浮，回页由外向内收束 */
    private void drawDust(Canvas canvas, float p, boolean toApps) {
        for (int i = 0; i < N_DUST; i++) {
            float u = clamp01((p - dustDelay[i]) / (1f - dustDelay[i]));
            if (u <= 0f || u >= 1f) continue;
            float e = easeOut(u);
            float radial = toApps ? e : (1f - e);
            float r = maxR * 0.94f * dustDist[i] * radial + unit * 0.03f;
            float ang = dustAng[i] + (toApps ? 0.20f : -0.20f) * e;
            float x = cx + (float) Math.cos(ang) * r;
            float y = cy + (float) Math.sin(ang) * r
                    + (toApps ? -unit * 0.035f * e : 0f);
            if (x < -dp(12f) || x > w + dp(12f) || y < -dp(12f) || y > h + dp(12f)) continue;
            float a = (float) Math.pow(Math.sin(Math.PI * u), 0.85f);
            int col = dustColor[i];
            float sz = dustSize[i];
            fillPaint.setColor(withAlpha(col, a * 0.22f));
            canvas.drawCircle(x, y, sz * 1.7f, fillPaint);
            if (sz >= dp(2.3f)) {
                canvas.save();
                canvas.translate(x, y);
                float ss = sz * 2.1f;
                canvas.scale(ss, ss);
                fillPaint.setColor(withAlpha(col, a * 0.92f));
                canvas.drawPath(starPath, fillPaint);
                canvas.restore();
            } else {
                fillPaint.setColor(withAlpha(col, a * 0.90f));
                canvas.drawCircle(x, y, sz * 0.52f, fillPaint);
            }
        }
    }
}