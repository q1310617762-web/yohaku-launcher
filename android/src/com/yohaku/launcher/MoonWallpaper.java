package com.yohaku.launcher;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import java.io.InputStream;
import java.util.Random;

/**
 * 「空月之歌」皮肤壁纸：深靛夜空、冰蓝满月、银白星轨与潮汐弧线。
 * 参照 ys.mihoyo.com/moon 的主视觉：月轮、椭圆星轨、四芒星与细线天体仪。
 */
@SuppressWarnings("deprecation")
public class MoonWallpaper extends android.graphics.drawable.Drawable implements Runnable {

    private static final long FRAME_MS = 40;

    public static final int C_BG_TOP = 0xFF040817;
    public static final int C_BG_MID = 0xFF0A1233;
    public static final int C_BG_BOT = 0xFF060B22;
    public static final int C_ICE = 0xFFDCEBFF;
    public static final int C_MIST = 0xFF9DC0EE;
    public static final int C_ACCENT = 0xFF7FB8F0;

    private final Context ctx;
    private final Paint bmpPaint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final RectF dst = new RectF();
    private final RectF arcRect = new RectF();
    private final Path path = new Path();

    private Bitmap moonBmp;
    private Bitmap emblemBmp;

    private boolean visible;
    private long startMs;

    private int cw = -1, ch = -1;
    private Bitmap staticBmp;
    private Canvas staticCanvas;

    private float moonCx, moonCy, moonR;
    private float emblemCx, emblemCy, emblemR;
    private Shader haloPulse;

    // 闪烁星点：归一化坐标
    private static final int TWINKLE_N = 64;
    private final float[] sX = new float[TWINKLE_N];
    private final float[] sY = new float[TWINKLE_N];
    private final float[] sR = new float[TWINKLE_N];
    private final float[] sPh = new float[TWINKLE_N];
    private final float[] sSp = new float[TWINKLE_N];
    private final boolean[] sBig = new boolean[TWINKLE_N];

    // 缓慢漂浮的星尘
    private static final int DUST_N = 20;
    private final float[] dX = new float[DUST_N];
    private final float[] dY = new float[DUST_N];
    private final float[] dR = new float[DUST_N];
    private final float[] dPh = new float[DUST_N];

    public MoonWallpaper(Context c) {
        ctx = c.getApplicationContext();
        moonBmp = load("moon/moon_sphere_3x.png");
        if (moonBmp == null) moonBmp = load("moon/moon_sphere.png");
        emblemBmp = load("moon/moon_emblem.png");
        bmpPaint.setDither(true);

        Random r = new Random(0x4D4F4F4EL);
        for (int i = 0; i < TWINKLE_N; i++) {
            sX[i] = r.nextFloat();
            sY[i] = r.nextFloat();
            sBig[i] = i < 16;
            sR[i] = (sBig[i] ? 1.4f + r.nextFloat() * 1.6f : 0.6f + r.nextFloat() * 1.1f);
            sPh[i] = r.nextFloat() * 6.283f;
            sSp[i] = 0.35f + r.nextFloat() * 1.1f;
        }
        for (int i = 0; i < DUST_N; i++) {
            dX[i] = r.nextFloat();
            dY[i] = r.nextFloat();
            dR[i] = 0.5f + r.nextFloat() * 1.4f;
            dPh[i] = r.nextFloat() * 6.283f;
        }
    }

    private Bitmap load(String name) {
        try (InputStream in = ctx.getAssets().open(name)) {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inScaled = false;
            o.inPreferredConfig = Bitmap.Config.ARGB_8888;
            return BitmapFactory.decodeStream(in, null, o);
        } catch (Throwable t) {
            return null;
        }
    }

    @Override
    public void run() {
        if (!visible) return;
        invalidateSelf();
        handler.postDelayed(this, FRAME_MS);
    }

    @Override
    public boolean setVisible(boolean v, boolean restart) {
        boolean changed = super.setVisible(v, restart);
        visible = v;
        handler.removeCallbacks(this);
        if (v) {
            if (startMs == 0) startMs = SystemClock.uptimeMillis();
            handler.postDelayed(this, FRAME_MS);
        }
        return changed;
    }

    @Override
    protected void onBoundsChange(android.graphics.Rect bounds) {
        cw = -1;
    }

    private float dp(float v) {
        return v * ctx.getResources().getDisplayMetrics().density;
    }

    private void ensureCache(int w, int h) {
        if (w == cw && h == ch && staticBmp != null) return;
        cw = w;
        ch = h;
        float d = ctx.getResources().getDisplayMetrics().density;
        boolean portrait = h >= w;

        // 月轮位置：竖屏主场磁贴占满上半屏，满月落在底部留白偏左，桌面首屏能直接看到；横屏在右上
        moonR = portrait ? w * 0.165f : Math.min(h * 0.245f, w * 0.16f);
        moonCx = portrait ? w * 0.30f : w * 0.815f;
        moonCy = portrait ? h * 0.865f : h * 0.265f;
        emblemR = portrait ? w * 0.155f : h * 0.175f;
        emblemCx = portrait ? w * 0.105f : w * 0.085f;
        emblemCy = portrait ? h * 0.085f : h * 0.115f;
        haloPulse = new RadialGradient(moonCx, moonCy, moonR * 2.15f,
                new int[]{0x4A9BC8FF, 0x224D7CD6, 0x00000000},
                new float[]{0f, 0.46f, 1f}, Shader.TileMode.CLAMP);

        if (staticBmp != null && !staticBmp.isRecycled()) staticBmp.recycle();
        staticBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        staticCanvas = new Canvas(staticBmp);
        bakeStatic(w, h, d, portrait);
    }

    private void bakeStatic(int w, int h, float d, boolean portrait) {
        // 1) 夜空底
        fill.setStyle(Paint.Style.FILL);
        fill.setShader(new LinearGradient(0, 0, 0, h,
                new int[]{C_BG_TOP, C_BG_MID, 0xFF070D27, C_BG_BOT},
                new float[]{0f, 0.38f, 0.72f, 1f}, Shader.TileMode.CLAMP));
        staticCanvas.drawRect(0, 0, w, h, fill);

        // 2) 星云：右上冰蓝 / 左下靛紫
        fill.setShader(new RadialGradient(w * 0.78f, h * 0.18f, Math.max(w, h) * 0.62f,
                new int[]{0x553B63C8, 0x283A4FA8, 0x00000000},
                new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
        staticCanvas.drawRect(0, 0, w, h, fill);
        fill.setShader(new RadialGradient(w * 0.10f, h * 0.76f, Math.max(w, h) * 0.55f,
                new int[]{0x3A5140A6, 0x1E2A2C78, 0x00000000},
                new float[]{0f, 0.54f, 1f}, Shader.TileMode.CLAMP));
        staticCanvas.drawRect(0, 0, w, h, fill);
        // 底部潮汐辉光
        fill.setShader(new RadialGradient(w * 0.5f, h * 1.04f, Math.max(w, h) * 0.48f,
                new int[]{0x3C3C6AC4, 0x183153A8, 0x00000000},
                new float[]{0f, 0.46f, 1f}, Shader.TileMode.CLAMP));
        staticCanvas.drawRect(0, 0, w, h, fill);
        fill.setShader(null);

        // 3) 背景星野（固定种子，纵横屏一致）
        Random r = new Random(0x57454C4B494EL);
        fill.setStyle(Paint.Style.FILL);
        int stars = 210;
        for (int i = 0; i < stars; i++) {
            float x = r.nextFloat() * w;
            float y = r.nextFloat() * h;
            float rad = (0.35f + r.nextFloat() * 1.25f) * d;
            int a = 0x22 + r.nextInt(0x6C);
            int rgb = (i % 5 == 0) ? 0x9CC7FF : ((i % 7 == 0) ? 0xC2B7FF : 0xE7F1FF);
            fill.setColor((a << 24) | rgb);
            staticCanvas.drawCircle(x, y, rad, fill);
        }
        // 静态小星芒
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeCap(Paint.Cap.ROUND);
        for (int i = 0; i < 18; i++) {
            float x = r.nextFloat() * w;
            float y = r.nextFloat() * h;
            float rr = (3.2f + r.nextFloat() * 4.6f) * d;
            int a = 0x4A + r.nextInt(0x52);
            drawSparkle(staticCanvas, x, y, rr, (a << 24) | 0xE8F2FF, Math.max(0.8f, d * 0.75f));
        }

        // 4) 新月纹章水印（页面标识，左上角）
        if (emblemBmp != null && !emblemBmp.isRecycled()) {
            bmpPaint.setAlpha(44);
            dst.set(emblemCx - emblemR, emblemCy - emblemR, emblemCx + emblemR, emblemCy + emblemR);
            staticCanvas.drawBitmap(emblemBmp, null, dst, bmpPaint);
            bmpPaint.setAlpha(255);
        }

        // 5) 月轮外晕 + 细环
        fill.setShader(new RadialGradient(moonCx, moonCy, moonR * 2.25f,
                new int[]{0x609CC8FF, 0x3075A8F0, 0x145086DA, 0x00000000},
                new float[]{0f, 0.42f, 0.72f, 1f}, Shader.TileMode.CLAMP));
        staticCanvas.drawCircle(moonCx, moonCy, moonR * 2.25f, fill);
        fill.setShader(null);

        // 星轨外圈（两圈，带缺口）
        line.setStyle(Paint.Style.STROKE);
        float ringW = Math.max(1f, d * 0.85f);
        arcRect.set(moonCx - moonR * 1.30f, moonCy - moonR * 1.30f,
                moonCx + moonR * 1.30f, moonCy + moonR * 1.30f);
        line.setColor(0x5593C1F5);
        line.setStrokeWidth(ringW);
        staticCanvas.drawArc(arcRect, 188f, 112f, false, line);
        staticCanvas.drawArc(arcRect, 18f, 58f, false, line);
        staticCanvas.drawArc(arcRect, 300f, 38f, false, line);

        arcRect.set(moonCx - moonR * 1.62f, moonCy - moonR * 1.62f,
                moonCx + moonR * 1.62f, moonCy + moonR * 1.62f);
        line.setColor(0x3A7FAEE8);
        line.setStrokeWidth(ringW);
        staticCanvas.drawArc(arcRect, 208f, 82f, false, line);
        staticCanvas.drawArc(arcRect, 36f, 42f, false, line);

        // 倾斜椭圆星轨，像网页里的行星轨道线
        int save = staticCanvas.save();
        staticCanvas.rotate(-21f, moonCx, moonCy);
        arcRect.set(moonCx - moonR * 1.98f, moonCy - moonR * 0.78f,
                moonCx + moonR * 1.98f, moonCy + moonR * 0.78f);
        line.setColor(0x307EB2F2);
        line.setStrokeWidth(Math.max(1f, d * 0.7f));
        staticCanvas.drawArc(arcRect, 152f, 74f, false, line);
        staticCanvas.drawArc(arcRect, 336f, 62f, false, line);
        staticCanvas.restoreToCount(save);

        // 沿轨道的菱形刻度星
        for (int i = 0; i < 4; i++) {
            double a = Math.toRadians(-38 + i * 92);
            float px = moonCx + (float) Math.cos(a) * moonR * 1.30f;
            float py = moonCy + (float) Math.sin(a) * moonR * 1.30f;
            drawDiamond(staticCanvas, px, py, (4.6f + (i % 2) * 1.6f) * d, 0xFFBFDCFF);
        }

        // 6) 月轮本体
        if (moonBmp != null && !moonBmp.isRecycled()) {
            dst.set(moonCx - moonR, moonCy - moonR, moonCx + moonR, moonCy + moonR);
            bmpPaint.setAlpha(255);
            staticCanvas.drawBitmap(moonBmp, null, dst, bmpPaint);
            // 顶部冷光叠加，让月面像网页里一样泛冰蓝
            fill.setShader(new RadialGradient(moonCx - moonR * 0.30f, moonCy - moonR * 0.34f, moonR * 1.15f,
                    new int[]{0x66E8F4FF, 0x2E9EC8FF, 0x00000000},
                    new float[]{0f, 0.48f, 1f}, Shader.TileMode.CLAMP));
            staticCanvas.drawCircle(moonCx, moonCy, moonR * 0.985f, fill);
            fill.setShader(null);
        } else {
            fill.setShader(new RadialGradient(moonCx - moonR * 0.28f, moonCy - moonR * 0.32f, moonR * 1.4f,
                    new int[]{0xFFEAF3FF, 0xFFB9CCEE, 0xFF738CB9, 0xFF3C527C},
                    new float[]{0f, 0.34f, 0.72f, 1f}, Shader.TileMode.CLAMP));
            staticCanvas.drawCircle(moonCx, moonCy, moonR, fill);
            fill.setShader(null);
        }
        // 月缘细光线
        line.setStyle(Paint.Style.STROKE);
        line.setColor(0x99C6E0FF);
        line.setStrokeWidth(Math.max(1f, d * 0.85f));
        staticCanvas.drawCircle(moonCx, moonCy, moonR * 0.995f, line);
        line.setColor(0x397FB0F0);
        staticCanvas.drawCircle(moonCx, moonCy, moonR * 1.06f, line);

        // 7) 全屏大弧线：横跨画面的潮汐线（左下向右上）
        mainArc(staticCanvas, w, h, d);
    }

    private void mainArc(Canvas c, int w, int h, float d) {
        // 从画面左下掠过月轮下方的一条极细弧线
        path.reset();
        path.moveTo(-w * 0.05f, h * 0.84f);
        path.cubicTo(w * 0.24f, h * 0.72f, w * 0.54f, h * 0.58f, w * 1.05f, h * 0.40f);
        line.setStyle(Paint.Style.STROKE);
        line.setColor(0x2E8DBBF5);
        line.setStrokeWidth(Math.max(1f, d * 0.8f));
        c.drawPath(path, line);
        // 弧线上的小菱形
        drawDiamond(c, w * 0.23f, h * 0.738f, 5.2f * d, 0x999FC8FF);
        drawDiamond(c, w * 0.56f, h * 0.575f, 3.8f * d, 0x669FC8FF);
    }

    private void drawSparkle(Canvas c, float x, float y, float r, int color, float sw) {
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeCap(Paint.Cap.ROUND);
        line.setStrokeWidth(sw);
        line.setColor(color);
        c.drawLine(x - r, y, x + r, y, line);
        c.drawLine(x, y - r, x, y + r, line);
        fill.setStyle(Paint.Style.FILL);
        fill.setColor(color);
        c.drawCircle(x, y, Math.max(0.9f * ctx.getResources().getDisplayMetrics().density, r * 0.17f), fill);
    }

    private void drawDiamond(Canvas c, float x, float y, float r, int color) {
        path.reset();
        path.moveTo(x, y - r);
        path.lineTo(x + r * 0.72f, y);
        path.lineTo(x, y + r);
        path.lineTo(x - r * 0.72f, y);
        path.close();
        fill.setStyle(Paint.Style.FILL);
        fill.setColor(color);
        c.drawPath(path, fill);
    }

    @Override
    public void draw(Canvas c) {
        int w = getBounds().width(), h = getBounds().height();
        if (w <= 0 || h <= 0) return;
        ensureCache(w, h);
        if (startMs == 0) startMs = SystemClock.uptimeMillis();
        long t = SystemClock.uptimeMillis() - startMs;
        float d = ctx.getResources().getDisplayMetrics().density;

        // 静态底图
        if (staticBmp != null && !staticBmp.isRecycled()) {
            bmpPaint.setAlpha(255);
            c.drawBitmap(staticBmp, 0, 0, bmpPaint);
        }

        // 月晕呼吸
        int pulse = (int) (20 + 16 * (0.5f + 0.5f * (float) Math.sin(t / 2100.0)));
        fill.setShader(haloPulse);
        fill.setStyle(Paint.Style.FILL);
        fill.setAlpha(pulse);
        c.drawCircle(moonCx, moonCy, moonR * 2.15f, fill);
        fill.setAlpha(255);
        fill.setShader(null);

        // 星点闪烁
        for (int i = 0; i < TWINKLE_N; i++) {
            float tw = 0.5f + 0.5f * (float) Math.sin(t / 1000.0 * sSp[i] + sPh[i]);
            if (sBig[i]) {
                float rr = sR[i] * d * (2.2f + 1.8f * tw);
                int a = (int) (70 + 140 * tw);
                drawSparkle(c, sX[i] * w, sY[i] * h, rr, (a << 24) | 0xE9F3FF, Math.max(0.8f, d * 0.8f));
            } else {
                int a = (int) (26 + 150 * tw * tw);
                fill.setStyle(Paint.Style.FILL);
                fill.setColor((a << 24) | ((i % 4 == 0) ? 0x9CC7FF : 0xE8F2FF));
                c.drawCircle(sX[i] * w, sY[i] * h, sR[i] * d, fill);
            }
        }

        // 缓慢漂浮的星尘
        for (int i = 0; i < DUST_N; i++) {
            float x = dX[i] * w + (float) Math.sin(t / 5200.0 + dPh[i]) * 14f * d;
            float y = (dY[i] * h - (t * 0.0045f * d * (0.6f + (i % 5) * 0.22f))) % h;
            if (y < 0) y += h;
            int a = (int) (42 + 40 * (0.5f + 0.5f * (float) Math.sin(t / 1700.0 + dPh[i])));
            fill.setColor((a << 24) | ((i % 3 == 0) ? 0xB5CBFF : 0xDCEBFF));
            c.drawCircle(x, y, dR[i] * d, fill);
        }

        // 沿星轨缓慢移动的「月星」与细弧
        float ang1 = (t % 24000L) / 24000f * 360f + 168f;
        double a1 = Math.toRadians(ang1);
        float px = moonCx + (float) Math.cos(a1) * moonR * 1.30f;
        float py = moonCy + (float) Math.sin(a1) * moonR * 1.30f;
        fill.setStyle(Paint.Style.FILL);
        fill.setShader(new RadialGradient(px, py, 12f * d,
                new int[]{0xCCFFFFFF, 0x668FD0FF, 0x00000000},
                new float[]{0f, 0.4f, 1f}, Shader.TileMode.CLAMP));
        c.drawCircle(px, py, 12f * d, fill);
        fill.setShader(null);
        drawSparkle(c, px, py, 6.2f * d, 0xFFECF6FF, Math.max(1f, d * 0.95f));

        float ang2 = -(t % 17000L) / 17000f * 360f + 40f;
        double a2 = Math.toRadians(ang2);
        float qx = moonCx + (float) Math.cos(a2) * moonR * 1.62f * 1.9f;
        float qy = moonCy + (float) Math.sin(a2) * moonR * 1.62f * 0.64f;
        fill.setColor(0xB8C9E6FF);
        c.drawCircle(qx, qy, 2.4f * d, fill);

        // 缓慢旋转的细弧段
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeWidth(Math.max(1f, d * 0.95f));
        line.setColor(0x559BCAFF);
        arcRect.set(moonCx - moonR * 1.46f, moonCy - moonR * 1.46f,
                moonCx + moonR * 1.46f, moonCy + moonR * 1.46f);
        c.drawArc(arcRect, (t / 260.0f) % 360f, 24f, false, line);
        line.setColor(0x3A80B2F0);
        arcRect.set(moonCx - moonR * 1.76f, moonCy - moonR * 1.76f,
                moonCx + moonR * 1.76f, moonCy + moonR * 1.76f);
        c.drawArc(arcRect, -(t / 310.0f) % 360f, 16f, false, line);
    }

    @Override public void setAlpha(int alpha) { }
    @Override public void setColorFilter(ColorFilter cf) { }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}