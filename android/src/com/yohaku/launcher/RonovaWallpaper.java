package com.yohaku.launcher;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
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
 * Ronova 桌面壁纸：工坊场景里的人物纹理 + 翼眼脉冲 + 余烬 + 扫光。
 *
 * 构图规则（与设计稿一致）：
 *  · 竖屏：按宽度放大到 1.22 倍，底边与屏幕底边齐平，不做任何羽化；
 *  · 横屏：整张不裁切，contain 居中，底边贴齐。
 *
 * 每帧只画一层角色位图 + 若干光点贴图；底色/暗角等随尺寸变化的渐变全部缓存。
 */
@SuppressWarnings("deprecation")
public class RonovaWallpaper extends android.graphics.drawable.Drawable implements Runnable {

    private static final long LOOP = 14000L;
    private static final int FRAME_MS = 33;

    /** 供磁贴取用的「毛玻璃底」：壁纸静态层的半分辨率模糊版，坐标为屏幕像素空间 */
    private static volatile Bitmap sBlur;
    private static volatile int sScreenW, sScreenH;

    public static Bitmap blurLayer() { return sBlur; }
    public static int screenW() { return sScreenW; }
    public static int screenH() { return sScreenH; }

    private final Context ctx;
    private final Paint bmpPaint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final RectF dst = new RectF();

    private Bitmap charBmp;
    private Bitmap glowWarm, glowEmber, glowWhite, glowDeep;

    private boolean visible;
    private long startMs = 0;

    private int cacheW = -1, cacheH = -1;
    private Shader bgLinear, bgRadial, topShade, vignette;
    /** 静态层：底色 + 雾团 + 角色 + 暗角，尺寸变化时烘一次，每帧只做一次位图拷贝 */
    private Bitmap staticBmp;
    private Canvas staticCanvas;

    // 角色矩形（像素）
    private float cx0, cy0, cw0, ch0;

    // 余烬：归一化参数，尺寸变化后仍然成立
    private static final int EMBER_COUNT = 64;
    private final float[] eX = new float[EMBER_COUNT];
    private final float[] eY = new float[EMBER_COUNT];
    private final float[] eR = new float[EMBER_COUNT];
    private final float[] eSpd = new float[EMBER_COUNT];
    private final float[] eSw = new float[EMBER_COUNT];
    private final float[] ePh = new float[EMBER_COUNT];
    private final float[] eA = new float[EMBER_COUNT];
    private final boolean[] eRed = new boolean[EMBER_COUNT];

    // 翼眼（相对角色矩形的归一化坐标）
    private static final float[] EYE_X = {.168f, .668f, .100f, .812f};
    private static final float[] EYE_Y = {.300f, .290f, .420f, .405f};
    private static final float[] EYE_R = {.190f, .190f, .130f, .130f};
    private static final float[] EYE_PH = {0f, 1.9f, 3.1f, 4.4f};

    public RonovaWallpaper(Context c) {
        ctx = c.getApplicationContext();
        try (InputStream in = ctx.getAssets().open("ronova/wallpaper-char.png")) {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inScaled = false;
            o.inPreferredConfig = Bitmap.Config.ARGB_8888;
            charBmp = BitmapFactory.decodeStream(in, null, o);
        } catch (Throwable ignored) { Logs.once("RonovaWallpaper.java:88", ignored); }
        glowWarm = glowSprite(128, 255, 78, 40);
        glowEmber = glowSprite(96, 255, 110, 62);
        glowWhite = glowSprite(96, 255, 218, 196);
        glowDeep = glowSprite(192, 126, 14, 22);

        Random r = new Random(0x524F4E4F5641L);
        for (int i = 0; i < EMBER_COUNT; i++) {
            eX[i] = r.nextFloat();
            eY[i] = r.nextFloat();
            eR[i] = 0.7f + r.nextFloat() * 2.2f;
            eSpd[i] = 0.006f + r.nextFloat() * 0.014f;   // 每秒占屏高比例
            eSw[i] = 4f + r.nextFloat() * 15f;
            ePh[i] = r.nextFloat() * 6.283f;
            eA[i] = 0.22f + r.nextFloat() * 0.60f;
            eRed[i] = r.nextFloat() > 0.45f;
        }
    }

    private static Bitmap glowSprite(int size, int r, int g, int b) {
        Bitmap bm = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bm);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setShader(new RadialGradient(size / 2f, size / 2f, size / 2f,
                new int[]{android.graphics.Color.argb(255, r, g, b),
                        android.graphics.Color.argb(107, r, g, b),
                        android.graphics.Color.argb(0, r, g, b)},
                new float[]{0f, 0.42f, 1f}, Shader.TileMode.CLAMP));
        c.drawCircle(size / 2f, size / 2f, size / 2f, p);
        return bm;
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
        cacheW = -1;
    }

    private void ensureCache(int w, int h) {
        if (w == cacheW && h == cacheH && bgLinear != null) return;
        android.util.Log.i("YohakuWall", "cache " + w + "x" + h + " char=" + (charBmp == null ? "null" : charBmp.getWidth() + "x" + charBmp.getHeight()));
        cacheW = w;
        cacheH = h;
        bgLinear = new LinearGradient(0, 0, 0, h,
                new int[]{0xFF060407, 0xFF1B0409, 0xFF060407},
                new float[]{0f, 0.34f, 1f}, Shader.TileMode.CLAMP);
        bgRadial = new RadialGradient(w * 0.5f, h * 0.22f, Math.max(w, h) * 0.72f,
                new int[]{0xF26A0A10, 0xB338060B, 0x2E120306, 0x00040204},
                new float[]{0f, 0.30f, 0.66f, 1f}, Shader.TileMode.CLAMP);
        topShade = new LinearGradient(0, 0, 0, h * 0.13f,
                new int[]{0xC7030203, 0x00030203}, null, Shader.TileMode.CLAMP);
        vignette = new RadialGradient(w * 0.5f, h * 0.34f, Math.max(w, h) * 0.78f,
                new int[]{0x00000000, 0x8C000000}, new float[]{0f, 1f}, Shader.TileMode.CLAMP);

        // 角色布局
        float bw = charBmp == null ? 2500f : charBmp.getWidth();
        float bh = charBmp == null ? 3000f : charBmp.getHeight();
        float dw, dh;
        if (w / (float) h >= 1f) {
            float s = Math.min(w * 0.92f / bw, h * 0.97f / bh);
            dw = bw * s;
            dh = bh * s;
        } else {
            dw = w * 1.22f;
            dh = dw * bh / bw;
        }
        cw0 = dw;
        ch0 = dh;
        cx0 = (w - dw) / 2f;
        cy0 = h - dh;

        bakeStatic(w, h);
    }

    /** 把不参与动画的层烘成一张位图：底色、雾团、角色、顶部压暗、暗角 */
    private void bakeStatic(int w, int h) {
        if (staticBmp != null && !staticBmp.isRecycled()
                && staticBmp.getWidth() == w && staticBmp.getHeight() == h) {
            staticCanvas = new Canvas(staticBmp);
            return;
        }
        if (staticBmp != null && !staticBmp.isRecycled()) staticBmp.recycle();
        staticBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        staticCanvas = new Canvas(staticBmp);

        float cx = cx0 + cw0 * 0.5f;
        fillPaint.setShader(bgLinear);
        staticCanvas.drawRect(0, 0, w, h, fillPaint);
        fillPaint.setShader(bgRadial);
        staticCanvas.drawRect(0, 0, w, h, fillPaint);
        fillPaint.setShader(null);

        // 身后雾团取呼吸中值，避免每帧重画三个大光斑
        p_sp(staticCanvas, cx, cy0 + ch0 * 0.30f, cw0 * 0.52f, glowDeep, 38);
        p_sp(staticCanvas, cx0 + cw0 * 0.20f, cy0 + ch0 * 0.34f, cw0 * 0.34f, glowDeep, 26);
        p_sp(staticCanvas, cx0 + cw0 * 0.80f, cy0 + ch0 * 0.32f, cw0 * 0.34f, glowDeep, 26);

        if (charBmp != null && !charBmp.isRecycled()) {
            dst.set(cx0, cy0, cx0 + cw0, cy0 + ch0);
            bmpPaint.setAlpha(247);
            staticCanvas.drawBitmap(charBmp, null, dst, bmpPaint);
            bmpPaint.setAlpha(255);
        }

        fillPaint.setShader(topShade);
        staticCanvas.drawRect(0, 0, w, h * 0.13f, fillPaint);
        fillPaint.setShader(vignette);
        staticCanvas.drawRect(0, 0, w, h, fillPaint);
        fillPaint.setShader(null);

        sScreenW = w;
        sScreenH = h;
        sBlur = halfBlur(staticBmp);
    }

    /** 半分辨率 + 两次双线性缩放，得到便宜的毛玻璃底（不使用 RenderScript / RenderEffect） */
    private static Bitmap halfBlur(Bitmap src) {
        try {
            int hw = Math.max(1, src.getWidth() / 2), hh = Math.max(1, src.getHeight() / 2);
            int bw = Math.max(1, hw / 12), bh = Math.max(1, hh / 12);
            Bitmap tiny = Bitmap.createScaledBitmap(src, bw, bh, true);
            Bitmap mid = Bitmap.createScaledBitmap(tiny, Math.max(1, hw / 4), Math.max(1, hh / 4), true);
            Bitmap out = Bitmap.createScaledBitmap(mid, hw, hh, true);
            if (tiny != out) tiny.recycle();
            if (mid != out) mid.recycle();
            return out;
        } catch (Throwable t) {
            return null;
        }
    }

    @Override
    public void draw(Canvas c) {
        int w = getBounds().width(), h = getBounds().height();
        if (w <= 0 || h <= 0) return;
        ensureCache(w, h);
        if (startMs == 0) startMs = SystemClock.uptimeMillis();

        long t = (SystemClock.uptimeMillis() - startMs) % LOOP;
        float p01 = t / (float) LOOP;
        float a = p01 * 6.2831853f;

        // 1) 静态层：底色 + 雾团 + 角色 + 暗角
        float cx = cx0 + cw0 * 0.5f;
        if (staticBmp != null && !staticBmp.isRecycled()) {
            bmpPaint.setAlpha(255);
            c.drawBitmap(staticBmp, 0, 0, bmpPaint);
        }

        // 4) 翼眼脉冲
        for (int i = 0; i < EYE_X.length; i++) {
            float k = 0.5f + 0.5f * (float) Math.sin(a * 2f + EYE_PH[i]);
            p_sp(c, cx0 + EYE_X[i] * cw0, cy0 + EYE_Y[i] * ch0,
                    EYE_R[i] * cw0 * (0.92f + 0.10f * k), glowEmber, (int) (34 + 46 * k));
        }

        // 5) 扫光：每半周期掠过一次
        float sp = (p01 * 2f) % 1f;
        if (sp < 0.34f) {
            float k = sp / 0.34f;
            int alpha = (int) (26 * (1f - Math.abs(k - 0.5f) * 2f));
            if (alpha > 0) {
                c.save();
                c.translate(w * (-0.55f + k * 1.9f), -h * 0.02f);
                c.rotate(-17f);
                fillPaint.setShader(new LinearGradient(0, 0, w * 0.34f, 0,
                        new int[]{0x00FFD6BE, alpha << 24 | 0xFFCEB2, 0x00FFD6BE},
                        new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
                c.drawRect(0, 0, w * 0.34f, h * 0.78f, fillPaint);
                fillPaint.setShader(null);
                c.restore();
            }
        }

        // 6) 余烬
        float span = h + 80f;
        for (int i = 0; i < EMBER_COUNT; i++) {
            float y = eY[i] * span - (t * eSpd[i] * h / 1000f) % span;
            y = ((y % span) + span) % span - 40f;
            float x = eX[i] * w + (float) Math.sin(t / 2600f + ePh[i]) * eSw[i];
            float tw = 0.65f + 0.35f * (float) Math.sin(t / 700f + ePh[i] * 2f);
            int alpha = (int) (255 * eA[i] * tw * 0.55f);
            if (alpha <= 0) continue;
            p_sp(c, x, y, eR[i] * 9f, eRed[i] ? glowEmber : glowWhite, alpha);
        }
    }

    /** 以中心点 + 半径画一张光晕贴图（半径按贴图直径缩放） */
    private void p_sp(Canvas c, float x, float y, float r, Bitmap sprite, int alpha) {
        if (sprite == null || sprite.isRecycled() || r <= 0.5f || alpha <= 0) return;
        dst.set(x - r, y - r, x + r, y + r);
        bmpPaint.setAlpha(Math.min(255, alpha));
        c.drawBitmap(sprite, null, dst, bmpPaint);
        bmpPaint.setAlpha(255);
    }

    @Override public void setAlpha(int alpha) { }
    @Override public void setColorFilter(ColorFilter cf) { }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}