package com.yohaku.launcher;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.view.View;

/** 吸顶字母条（自绘）。所有更新只走 invalidate——
 *  滚动期间绝不能产生 requestLayout，否则会打断 ListView 的
 *  fling（子项被重新对接，画面回跳抖动）。 */
public class StickyLetterView extends View {

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private String letter = "";
    private boolean show;
    private boolean lightSkin;
    private boolean ronovaSkin;

    public StickyLetterView(Context c) {
        super(c);
        float d = c.getResources().getDisplayMetrics().density;
        paint.setColor(MainActivity.ACCENT);
        paint.setTextSize(11 * d);
        paint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
    }

    public void setLight(boolean light) {
        lightSkin = light;
        invalidate();
    }

    public void setRonova(boolean rn) {
        ronovaSkin = rn;
        paint.setTextSize((rn ? 11f : 11f) * getResources().getDisplayMetrics().density);
        paint.setTypeface(Typeface.create(rn ? "serif" : "sans-serif-medium", Typeface.NORMAL));
        if (rn) paint.setShadowLayer(2.6f * getResources().getDisplayMetrics().density,
                0, 1f * getResources().getDisplayMetrics().density, 0xCC060407);
        else paint.clearShadowLayer();
        invalidate();
    }

    /** 字母或可见性变了才重绘 */
    public void update(String l, boolean visible) {
        boolean changed = show != visible
                || (l == null ? letter != null : !l.equals(letter));
        if (!changed) return;
        letter = l == null ? "" : l;
        show = visible;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        if (!show || letter.isEmpty()) return;
        float d = getResources().getDisplayMetrics().density;
        float baseline = (getHeight() + paint.getTextSize()) / 2f - 3 * d;
        paint.setColor(ronovaSkin ? 0xFFFF5C7A : (lightSkin ? 0xFF2457F5 : MainActivity.ACCENT));
        c.drawText(letter, 16 * d, baseline, paint);
        // 右侧 1px 分隔线，和字母带视觉对齐
        paint.setStrokeWidth(1);
        paint.setColor(ronovaSkin ? 0x55C8102E : (lightSkin ? 0xFFE2E8F0 : 0x24FFFFFF));
        float y = getHeight() - 1;
        c.drawLine(16 * d, y, getWidth() - 16 * d, y, paint);
        paint.setColor(ronovaSkin ? 0xFFC8102E : (lightSkin ? 0xFF2457F5 : MainActivity.ACCENT));
    }
}
