package com.yohaku.launcher;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.view.MotionEvent;
import android.view.View;

import java.util.ArrayList;

/** 右侧字母索引条：点或滑都能跳分组 */
public class LetterRail extends View {

    public interface OnPick {
        void onPick(String letter);
    }

    private final ArrayList<String> letters = new ArrayList<>();
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float d;
    private int active = -1;
    private boolean lightSkin;
    private boolean candySkin;
    private boolean ronovaSkin;
    private OnPick onPick;

    public LetterRail(Context c) {
        super(c);
        d = c.getResources().getDisplayMetrics().density;
        paint.setTextSize(9 * d);
        paint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        paint.setTextAlign(Paint.Align.CENTER);
        bg.setColor(0xE6000000);
    }

    public void setCandy(boolean candy) {
        candySkin = candy;
        invalidate();
    }

    public void setLight(boolean light) {
        lightSkin = light;
        invalidate();
    }

    public void setRonova(boolean rn) {
        ronovaSkin = rn;
        paint.setTextSize((rn ? 10.5f : 9f) * d);
        paint.setTypeface(Typeface.create(rn ? "serif" : "sans-serif-medium", Typeface.NORMAL));
        if (rn) paint.setShadowLayer(2.4f * d, 0, 1f * d, 0xCC060407);
        else paint.clearShadowLayer();
        invalidate();
    }

    public void setOnPick(OnPick l) {
        onPick = l;
    }

    public void setLetters(ArrayList<String> list) {
        letters.clear();
        letters.addAll(list);
        active = -1;
        setVisibility(list.isEmpty() ? GONE : VISIBLE);
        invalidate();
    }

    public void setActive(String letter) {
        int i = letters.indexOf(letter);
        if (i != active) {
            active = i;
            invalidate();
        }
    }

    @Override
    protected void onDraw(Canvas c) {
        int n = letters.size();
        if (n == 0) return;
        float h = getHeight();
        float slot = h / n;
        float cx = getWidth() / 2f;
        for (int i = 0; i < n; i++) {
            if (i == active) {
                bg.setColor(ronovaSkin ? 0xFFC8102E : (candySkin ? 0xFF2457F5 : (lightSkin ? 0xFF2457F5 : 0xE6000000)));
                float r = Math.min(slot * 0.62f, getWidth() * 0.44f);
                c.drawCircle(cx, (i + 0.5f) * slot, r, bg);
                paint.setColor(0xFFFFFFFF);
            } else {
                paint.setColor(ronovaSkin ? 0xFFE6DAD6 : (candySkin ? 0xFF55657D : (lightSkin ? 0xFF55657D : 0x8AFFFFFF)));
            }
            c.drawText(letters.get(i), cx, (i + 0.5f) * slot + paint.getTextSize() * 0.36f, paint);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_MOVE: {
                int n = letters.size();
                if (n == 0) return false;
                int idx = (int) (e.getY() * n / getHeight());
                idx = Math.max(0, Math.min(n - 1, idx));
                if (idx != active) {
                    active = idx;
                    invalidate();
                    if (onPick != null) onPick.onPick(letters.get(idx));
                }
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                // 保留高亮，由列表滚动回调接管
                return true;
        }
        return super.onTouchEvent(e);
    }
}
