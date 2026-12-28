package com.yohaku.launcher;

import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;

/**
 * 默认皮肤「钴蓝秩序」桌面底：冷灰蓝渐变 + 细点阵 + 很淡的蓝/青雾。
 * 只画一次作为 root background，不参与每帧动画；点阵用 BitmapShader 平铺，避免逐点绘制。
 * 类名保持 CandyBackdrop，兼容旧引用与已保存的 candy 皮肤键。
 */
@SuppressWarnings("deprecation")
public class CandyBackdrop extends Drawable {

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float density;

    // 渐变按尺寸缓存：每次 draw 都 new Shader 会不断生成新对象，而这块底色在尺寸不变时完全确定。
    private Shader baseShader;
    private final Shader[] washShaders = new Shader[2];
    private Shader gridShader;
    private int cachedW = -1, cachedH = -1;

    public CandyBackdrop() {
        this(android.content.res.Resources.getSystem().getDisplayMetrics().density);
    }

    public CandyBackdrop(float density) {
        this.density = Math.max(1f, density);
    }

    private void ensureShaders(int w, int h) {
        if (w == cachedW && h == cachedH && baseShader != null) return;
        cachedW = w;
        cachedH = h;
        baseShader = new LinearGradient(0, 0, w, h,
                new int[]{0xFFF8FAFD, 0xFFF5F7FB, 0xFFF2F5FA},
                new float[]{0f, 0.58f, 1f}, Shader.TileMode.CLAMP);
        // 右上淡蓝 / 左下淡青：只提供一点点空间层次，不做糖果色雾。
        washShaders[0] = washShader(w * 0.84f, -h * 0.08f, Math.max(w, h) * 0.76f, 0x122457F5);
        washShaders[1] = washShader(w * 0.04f, h * 0.96f, Math.max(w, h) * 0.56f, 0x0C0F8F8E);

        // 24dp 细点阵：透明小圆点平铺，密度与平台一致，兼容圆角/转屏。
        int s = Math.max(4, Math.round(24f * density));
        Bitmap tile = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888);
        Canvas tc = new Canvas(tile);
        Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
        dot.setColor(0x0C0F172A);
        tc.drawCircle(s / 2f, s / 2f, Math.max(1f, 0.85f * density), dot);
        gridShader = new BitmapShader(tile, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT);
    }

    @Override
    public void draw(Canvas canvas) {
        Rect b = getBounds();
        int w = b.width(), h = b.height();
        if (w <= 0 || h <= 0) return;

        ensureShaders(w, h);

        paint.setShader(baseShader);
        canvas.drawRect(b, paint);

        drawWash(canvas, washShaders[0], w * 0.84f, -h * 0.08f, Math.max(w, h) * 0.76f);
        drawWash(canvas, washShaders[1], w * 0.04f, h * 0.96f, Math.max(w, h) * 0.56f);

        paint.setShader(gridShader);
        canvas.drawRect(b, paint);
        paint.setShader(null);
    }

    private static Shader washShader(float cx, float cy, float r, int color) {
        int transparent = color & 0x00FFFFFF;
        return new RadialGradient(cx, cy, Math.max(1f, r),
                new int[]{color, transparent}, null, Shader.TileMode.CLAMP);
    }

    private void drawWash(Canvas c, Shader sh, float cx, float cy, float r) {
        paint.setShader(sh);
        c.drawCircle(cx, cy, Math.max(1f, r), paint);
    }

    @Override public void setAlpha(int alpha) { }
    @Override public void setColorFilter(ColorFilter colorFilter) { }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
