package com.yohaku.launcher;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;

/**
 * 等比铺满（center-crop）位图 Drawable。
 * 全部应用页背景直接用 BitmapDrawable 时默认 gravity=FILL，会把非屏比图片横向/纵向拉伸；
 * 这里始终按 max(宽比, 高比) 统一缩放并居中裁切，保证壁纸不变形。
 */
class CenterCropDrawable extends Drawable {
    private final Bitmap bitmap;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Matrix matrix = new Matrix();

    CenterCropDrawable(Bitmap bitmap) {
        this.bitmap = bitmap;
    }

    @Override
    public void draw(Canvas canvas) {
        if (bitmap == null || bitmap.isRecycled()) return;
        Rect b = getBounds();
        if (b.isEmpty()) return;
        float bw = bitmap.getWidth();
        float bh = bitmap.getHeight();
        if (bw <= 0f || bh <= 0f) return;
        float scale = Math.max(b.width() / bw, b.height() / bh);
        float dx = b.left + (b.width() - bw * scale) * 0.5f;
        float dy = b.top + (b.height() - bh * scale) * 0.5f;
        matrix.reset();
        matrix.setScale(scale, scale);
        matrix.postTranslate(dx, dy);
        canvas.drawBitmap(bitmap, matrix, paint);
    }

    @Override
    public void setAlpha(int alpha) {
        paint.setAlpha(alpha);
    }

    @Override
    public void setColorFilter(ColorFilter colorFilter) {
        paint.setColorFilter(colorFilter);
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}