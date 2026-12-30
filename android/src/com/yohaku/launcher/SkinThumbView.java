package com.yohaku.launcher;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.View;

/** 首启欢迎页的四套皮肤缩略图（程序化绘制，不依赖大图资源，任意屏幕密度清晰）。 */
class SkinThumbView extends View {
    private final String skin;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Path clip = new Path();
    private final RectF r = new RectF();

    SkinThumbView(Context c, String skin) {
        super(c);
        this.skin = skin;
        setWillNotDraw(false);
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }

    private void rr(float l, float t, float rt, float b, float rad, int fill, int stroke, float sw) {
        r.set(l, t, rt, b);
        p.setStyle(Paint.Style.FILL);
        p.setShader(null);
        p.setColor(fill);
        p.setStrokeWidth(0);
        getCanvas().drawRoundRect(r, rad, rad, p);
        if (sw > 0f) {
            p.setStyle(Paint.Style.STROKE);
            p.setColor(stroke);
            p.setStrokeWidth(sw);
            getCanvas().drawRoundRect(r, rad, rad, p);
            p.setStyle(Paint.Style.FILL);
        }
    }

    private Canvas getCanvas() {
        return mCanvas;
    }

    private Canvas mCanvas;

    @Override
    protected void onDraw(Canvas canvas) {
        mCanvas = canvas;
        float w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        float rad = Settings.SKIN_ZZZ.equals(skin) ? dp(8) : dp(18);
        clip.reset();
        r.set(0, 0, w, h);
        clip.addRoundRect(r, rad, rad, Path.Direction.CW);
        canvas.save();
        canvas.clipPath(clip);
        if (Settings.SKIN_RONOVA.equals(skin)) drawRonova(canvas, w, h);
        else if (Settings.SKIN_MOON.equals(skin)) drawMoon(canvas, w, h);
        else if (Settings.SKIN_ZZZ.equals(skin)) drawZzz(canvas, w, h);
        else drawCandy(canvas, w, h);
        canvas.restore();
        // 细描边收住卡片边缘
        p.setStyle(Paint.Style.STROKE);
        p.setShader(null);
        p.setColor(Settings.SKIN_ZZZ.equals(skin) ? 0x33FFFFFF : 0x22FFFFFF);
        p.setStrokeWidth(dp(1));
        r.set(dp(0.5f), dp(0.5f), w - dp(0.5f), h - dp(0.5f));
        canvas.drawRoundRect(r, rad, rad, p);
        p.setStyle(Paint.Style.FILL);
    }

    private void drawCandy(Canvas c, float w, float h) {
        p.setShader(new LinearGradient(0, 0, w, h,
                new int[]{0xFFE7F0FF, 0xFFF7FAFF, 0xFFEDF3FF}, null, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, p);
        p.setShader(null);
        // 冷灰蓝点阵
        p.setColor(0x182457F5);
        float step = dp(18);
        for (float x = step * 0.6f; x < w; x += step) {
            for (float y = step * 0.6f; y < h; y += step) {
                c.drawCircle(x, y, dp(0.8f), p);
            }
        }
        float pad = w * 0.09f;
        float cardR = dp(12);
        // 时钟大卡
        rr(pad, h * 0.11f, w - pad, h * 0.40f, cardR, 0xFFFFFFFF, 0xFFD6E2F6, dp(1));
        p.setColor(0xFF2457F5);
        p.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        p.setTextAlign(Paint.Align.LEFT);
        p.setTextSize(h * 0.165f);
        c.drawText("10:30", pad + w * 0.06f, h * 0.29f, p);
        p.setColor(0xFF64748B);
        p.setTextSize(h * 0.05f);
        c.drawText("周三", w - pad - w * 0.16f, h * 0.27f, p);
        // 天气卡
        rr(pad, h * 0.47f, w * 0.47f, h * 0.87f, cardR, 0xFFFFFFFF, 0xFFD6E2F6, dp(1));
        p.setColor(0xFF2457F5);
        c.drawCircle(w * 0.28f, h * 0.59f, h * 0.055f, p);
        p.setColor(0xFF0F172A);
        p.setTextSize(h * 0.10f);
        c.drawText("7°", w * 0.27f, h * 0.78f, p);
        // 深色应用卡
        rr(w * 0.53f, h * 0.47f, w - pad, h * 0.87f, cardR, 0xFF0F172A, 0, 0);
        p.setColor(0xFFFFFFFF);
        p.setTextSize(h * 0.08f);
        p.setTextAlign(Paint.Align.CENTER);
        c.drawText("应用", w * 0.735f, h * 0.74f, p);
    }

    private void drawRonova(Canvas c, float w, float h) {
        p.setShader(new LinearGradient(0, 0, w, h,
                new int[]{0xFF060407, 0xFF1D0C11, 0xFF090508}, null, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, p);
        p.setShader(null);
        // 赤月与月晕
        float mx = w * 0.73f, my = h * 0.27f, mr = h * 0.17f;
        p.setColor(0x33B31224);
        c.drawCircle(mx, my, mr * 1.55f, p);
        p.setColor(0x66C8102E);
        c.drawCircle(mx, my, mr * 1.18f, p);
        p.setColor(0xFFB31224);
        c.drawCircle(mx, my, mr, p);
        p.setStyle(Paint.Style.STROKE);
        p.setColor(0x99E2B56B);
        p.setStrokeWidth(dp(1.2f));
        c.drawCircle(mx, my, mr * 1.36f, p);
        p.setStyle(Paint.Style.FILL);
        // 黑羽弧线
        p.setStyle(Paint.Style.STROKE);
        p.setColor(0xAA050305);
        p.setStrokeWidth(dp(2));
        for (int i = 0; i < 3; i++) {
            r.set(w * (0.04f + i * 0.05f), h * (0.34f + i * 0.09f),
                    w * (0.46f + i * 0.06f), h * (0.52f + i * 0.1f));
            c.drawArc(r, 200, 115, false, p);
        }
        p.setStyle(Paint.Style.FILL);
        // 星点
        p.setColor(0x88FFD9D2);
        float[][] pts = {{.16f, .14f}, {.36f, .10f}, {.57f, .16f}, {.90f, .52f}, {.08f, .60f}};
        for (float[] pt : pts) c.drawCircle(w * pt[0], h * pt[1], dp(1.3f), p);
        // 磁贴预览
        rr(w * 0.09f, h * 0.50f, w * 0.56f, h * 0.87f, dp(8), 0xE61A0C10, 0x88C9A05A, dp(1));
        p.setColor(0xFFE7C078);
        p.setTextAlign(Paint.Align.LEFT);
        p.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        p.setTextSize(h * 0.085f);
        c.drawText("若娜瓦", w * 0.16f, h * 0.73f, p);
        rr(w * 0.60f, h * 0.50f, w * 0.91f, h * 0.87f, dp(8), 0xCC12080B, 0x66C8102E, dp(1));
        p.setColor(0xFFC8102E);
        Path star = new Path();
        float cx = w * 0.755f, cy = h * 0.685f, sr = h * 0.075f;
        for (int i = 0; i < 8; i++) {
            double a = Math.PI / 4 * i;
            float rx = (i % 2 == 0 ? sr : sr * 0.36f);
            float x = cx + (float) Math.cos(a) * rx, y = cy + (float) Math.sin(a) * rx;
            if (i == 0) star.moveTo(x, y); else star.lineTo(x, y);
        }
        star.close();
        c.drawPath(star, p);
    }

    private void drawMoon(Canvas c, float w, float h) {
        p.setShader(new LinearGradient(0, 0, w, h,
                new int[]{0xFF040818, 0xFF122750, 0xFF07112B}, null, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, p);
        p.setShader(null);
        p.setColor(0x99DCEBFF);
        float[][] stars = {{.12f, .15f}, {.28f, .09f}, {.45f, .20f}, {.62f, .12f}, {.87f, .42f},
                {.18f, .38f}, {.33f, .32f}, {.70f, .44f}, {.92f, .20f}, {.07f, .52f}};
        for (float[] s : stars) c.drawCircle(w * s[0], h * s[1], dp(1.1f), p);
        // 冰蓝满月
        float mx = w * 0.72f, my = h * 0.26f, mr = h * 0.14f;
        p.setColor(0x337FB8F0);
        c.drawCircle(mx, my, mr * 1.65f, p);
        p.setColor(0xFFDCEBFF);
        c.drawCircle(mx, my, mr, p);
        // 星轨弧线 + 星点
        p.setStyle(Paint.Style.STROKE);
        p.setColor(0x887FB8F0);
        p.setStrokeWidth(dp(1.4f));
        Path arc = new Path();
        arc.moveTo(w * 0.08f, h * 0.74f);
        arc.quadTo(w * 0.50f, h * 0.30f, w * 0.92f, h * 0.74f);
        c.drawPath(arc, p);
        p.setStyle(Paint.Style.FILL);
        for (int i = 0; i < 5; i++) {
            float t = 0.16f + i * 0.17f;
            float x = (float) ((1 - t) * (1 - t) * 0.08f + 2 * (1 - t) * t * 0.50f + t * t * 0.92f) * w;
            float y = (float) ((1 - t) * (1 - t) * 0.74f + 2 * (1 - t) * t * 0.30f + t * t * 0.74f) * h;
            p.setColor(i == 2 ? 0xFFDCEBFF : 0xFF8FC3FF);
            c.drawCircle(x, y, i == 2 ? dp(3.2f) : dp(2.2f), p);
        }
        // 月面地平线
        Path land = new Path();
        land.moveTo(0, h * 0.88f);
        land.quadTo(w * 0.30f, h * 0.78f, w * 0.60f, h * 0.88f);
        land.quadTo(w * 0.82f, h * 0.94f, w, h * 0.84f);
        land.lineTo(w, h); land.lineTo(0, h); land.close();
        p.setColor(0xFF0B1730);
        c.drawPath(land, p);
        p.setColor(0xCCBFD7FF);
        p.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        p.setTextAlign(Paint.Align.LEFT);
        p.setTextSize(h * 0.08f);
        c.drawText("MOON", w * 0.09f, h * 0.62f, p);
    }

    private void drawZzz(Canvas c, float w, float h) {
        c.drawColor(0xFF0A0A0C);
        // 橙红海报块
        Path block = new Path();
        block.moveTo(0, h * 0.10f);
        block.lineTo(w * 0.60f, h * 0.06f);
        block.lineTo(w * 0.54f, h * 0.58f);
        block.lineTo(0, h * 0.64f);
        block.close();
        p.setColor(0xFFE8401C);
        c.drawPath(block, p);
        p.setColor(0x22000000);
        for (int i = 0; i < 6; i++) {
            c.drawRect(0, h * (0.12f + i * 0.09f), w * 0.60f, h * (0.135f + i * 0.09f), p);
        }
        p.setColor(0xFF0A0A0C);
        p.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        p.setTextAlign(Paint.Align.LEFT);
        p.setTextSize(h * 0.13f);
        c.drawText("余白", w * 0.09f, h * 0.34f, p);
        p.setTextSize(h * 0.028f);
        c.drawText("NEW ERIDU TERMINAL", w * 0.09f, h * 0.46f, p);
        // 荧光黄绿频道条
        rr(w * 0.09f, h * 0.68f, w * 0.64f, h * 0.82f, dp(3), 0xFFD8FA00, 0, 0);
        p.setColor(0xFF0A0A0C);
        p.setTextSize(h * 0.060f);
        p.setTextAlign(Paint.Align.CENTER);
        c.drawText("CH.05 · 全部应用", w * 0.365f, h * 0.785f, p);
        // 纸白档案卡
        rr(w * 0.64f, h * 0.14f, w * 0.92f, h * 0.50f, dp(4), 0xFFF2F0E8, 0, 0);
        p.setColor(0xFF0A0A0C);
        p.setTextAlign(Paint.Align.CENTER);
        p.setTextSize(h * 0.075f);
        c.drawText("档案", w * 0.78f, h * 0.35f, p);
        // 底部细线与小贴纸
        p.setColor(0x66FFFFFF);
        c.drawRect(w * 0.09f, h * 0.88f, w * 0.64f, h * 0.895f, p);
        p.setColor(0xFFE8401C);
        c.drawCircle(w * 0.82f, h * 0.72f, h * 0.085f, p);
        p.setColor(0xFFD8FA00);
        c.drawCircle(w * 0.82f, h * 0.72f, h * 0.032f, p);
    }
}