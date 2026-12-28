package com.yohaku.launcher;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

/** 新手教程的聚光遮罩：压暗全屏、在目标控件上挖一个高亮洞，并画一圈呼吸描边 */
public class TutorialSpotlight extends View {

    private final Paint dim = new Paint();
    private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint hintPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF hole = new RectF();
    /** 描边用的临时矩形：每次绘制都 set 一次，不再 new RectF（呼吸动画 60fps 一直在跑）。 */
    private final RectF ringRect = new RectF();
    private final float density;
    private float pulse = 0f;
    private int hint = 0;   // 0 无；1 左滑箭头；2 双指捏合
    private ValueAnimator anim;

    public TutorialSpotlight(Context c) {
        super(c);
        density = c.getResources().getDisplayMetrics().density;
        dim.setColor(0xE60A0A0E);
        ring.setStyle(Paint.Style.STROKE);
        ring.setStrokeWidth(2f * density);
        glow.setStyle(Paint.Style.STROKE);
        glow.setStrokeWidth(8f * density);
    }

    public void setAccent(int color) {
        ring.setColor(color);
        glow.setColor((color & 0x00FFFFFF) | 0x33000000);
        invalidate();
    }

    public void setHole(RectF r) {
        if (r == null) hole.setEmpty();
        else hole.set(r);
        invalidate();
    }

    /** 1 = 左滑箭头；2 = 双指捏合示意；0 = 不画 */
    public void setHint(int h) {
        hint = h;
        invalidate();
    }

    public RectF hole() { return hole; }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (anim == null) {
            anim = ValueAnimator.ofFloat(0f, 1f);
            anim.setDuration(1100);
            anim.setRepeatCount(ValueAnimator.INFINITE);
            anim.setRepeatMode(ValueAnimator.REVERSE);
            anim.addUpdateListener(a -> {
                pulse = (float) a.getAnimatedValue();
                invalidate();
            });
            anim.start();
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        if (anim != null) {
            anim.cancel();
            anim = null;
        }
        super.onDetachedFromWindow();
    }

    @Override
    protected void onDraw(Canvas c) {
        if (hole.isEmpty()) {
            c.drawColor(0xE60A0A0E);
            return;
        }
        // 四块压暗区域围出中间的洞口，避免用 CLEAR 破坏窗口合成
        c.drawRect(0, 0, getWidth(), hole.top, dim);
        c.drawRect(0, hole.bottom, getWidth(), getHeight(), dim);
        c.drawRect(0, hole.top, hole.left, hole.bottom, dim);
        c.drawRect(hole.right, hole.top, getWidth(), hole.bottom, dim);

        float inset = 2f * density;
        RectF r = ringRect;
        r.set(hole.left - inset, hole.top - inset, hole.right + inset, hole.bottom + inset);
        float rad = 10f * density;
        glow.setAlpha((int) (34 + 36 * pulse));
        c.drawRoundRect(r, rad, rad, glow);
        ring.setAlpha((int) (190 + 60 * pulse));
        c.drawRoundRect(r, rad, rad, ring);

        if (hint == 1) drawLeftHint(c);
        else if (hint == 2) drawPinchHint(c);
    }

    private void drawLeftHint(Canvas c) {
        hintPaint.setStyle(Paint.Style.STROKE);
        hintPaint.setStrokeWidth(3f * density);
        hintPaint.setColor(0xFFFFD166);
        float cx = hole.centerX();
        float cy = hole.centerY();
        float s = Math.min(hole.height() * 0.42f, 13f * density);
        c.drawLine(cx + s * 1.6f, cy, cx - s * 1.6f, cy, hintPaint);
        c.drawLine(cx - s * 1.6f, cy, cx - s * 0.55f, cy - s * 0.62f, hintPaint);
        c.drawLine(cx - s * 1.6f, cy, cx - s * 0.55f, cy + s * 0.62f, hintPaint);
    }

    private void drawPinchHint(Canvas c) {
        hintPaint.setStyle(Paint.Style.FILL);
        hintPaint.setColor(0xFFFFD166);
        float cx = hole.centerX();
        float cy = hole.centerY();
        float r = Math.min(hole.height() * 0.24f, 8f * density);
        c.drawCircle(cx - r * 2.2f, cy, r, hintPaint);
        c.drawCircle(cx + r * 2.2f, cy, r, hintPaint);
        hintPaint.setStrokeWidth(2.5f * density);
        c.drawLine(cx - r * 5.0f, cy, cx - r * 3.2f, cy, hintPaint);
        c.drawLine(cx + r * 3.2f, cy, cx + r * 5.0f, cy, hintPaint);
    }
}
