package com.yohaku.launcher;

import android.content.Context;
import android.graphics.Rect;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

/**
 * 6 列方格容器。磁贴按显式 (row, col) 摆放 —— 拖动时只有真正冲突的磁贴会动，
 * 不像索引打包那样一动牵一片。
 * unit = (宽 - 2*12dp - 5*3dp) / 6
 */
public class TileBoard extends ViewGroup {

    /** 继承 FrameLayout.LayoutParams：磁贴是 FrameLayout（内部可能挂视频 TextureView），
     *  用这层参数父容器布局信息不会在 addView 时被类型转换丢掉 */
    public static class LP extends FrameLayout.LayoutParams {
        public int span;
        public int rowSpan;
        public int row;
        public int col;

        public LP(int span, int rowSpan, int row, int col) {
            super(MATCH_PARENT, MATCH_PARENT);
            this.span = span;
            this.rowSpan = rowSpan;
            this.row = row;
            this.col = col;
        }
    }

    private int pad;
    private int gap;
    private int gapY;
    private int unit;
    private int cols = 6;

    public void setCols(int c) {
        cols = c < 2 ? 2 : c;
    }

    public int cols() { return cols; }

    public TileBoard(Context c) {
        super(c);
        float d = c.getResources().getDisplayMetrics().density;
        pad = 0;
        gap = Math.round(3 * d);
        gapY = gap;
    }

    /** 糖果皮肤用更大的卡片间距和外边距，圆角才不会贴着屏幕/彼此咬住 */
    public void setGap(int g) {
        gap = Math.max(0, g);
        gapY = gap;
        requestLayout();
    }

    public void setPad(int p) {
        pad = Math.max(0, p);
        requestLayout();
    }

    public void setVerticalGap(int g) { gapY = g; }
    public int unitSize() { return unit; }
    public int gapSize() { return gap; }
    public int gapYSize() { return gapY; }

    /** 把 (row,col,span,rowSpan) 换算成像素矩形，拖动落点和测量都用它 */
    public Rect rectOf(int row, int col, int span, int rowSpan) {
        int x = pad + col * (unit + gap);
        int y = pad + row * (unit + gapY);
        int w = span * unit + (span - 1) * gap;
        int h = rowSpan * unit + (rowSpan - 1) * gapY;
        return new Rect(x, y, x + w, y + h);
    }

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int width = MeasureSpec.getSize(widthSpec);
        if (width <= 0) width = getResources().getDisplayMetrics().widthPixels;
        unit = (width - pad * 2 - gap * (cols - 1)) / cols;
        if (unit < 1) unit = 1;

        int maxRow = 0;
        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            LayoutParams p = child.getLayoutParams();
            if (!(p instanceof LP)) continue;
            LP lp = (LP) p;
            Rect r = rectOf(lp.row, lp.col, lp.span, lp.rowSpan);
            child.measure(MeasureSpec.makeMeasureSpec(r.width(), MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(r.height(), MeasureSpec.EXACTLY));
            maxRow = Math.max(maxRow, lp.row + lp.rowSpan);
        }
        int h = maxRow > 0 ? maxRow * (unit + gapY) - gapY + pad * 2 : 0;
        setMeasuredDimension(width, Math.max(h, 1));
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            LayoutParams p = child.getLayoutParams();
            if (!(p instanceof LP)) continue;
            LP lp = (LP) p;
            Rect rc = rectOf(lp.row, lp.col, lp.span, lp.rowSpan);
            child.layout(rc.left, rc.top, rc.right, rc.bottom);
        }
    }
}
