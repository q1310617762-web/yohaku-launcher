package com.yohaku.launcher;

import android.graphics.Bitmap;
import android.os.Handler;
import android.os.Looper;
import android.view.View;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.HashSet;
import java.util.function.Supplier;

/**
 * 闲置特效调度：15 秒一次，洗牌轮转（一轮内每种各放一次、顺序随机、不重复），
 * 随机选一块 2×2/4×2 app 磁贴。与滚动无关（Handler 定时），滑动不打断。
 */
public class IdleEffectManager {
    private static final long INTERVAL = 15000L;
    private final IdleFxLayer fx;
    private final Supplier<List<TileView>> candidates;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Random rnd = new Random();
    private final int[] deck = {IdleFxLayer.FX_FIREWORKS, IdleFxLayer.FX_BLOCK_WAVE};
    private final Set<Integer> used = new HashSet<>();
    private boolean running, active;
    private String lastId = "";
    /** 本次特效作用的主磁贴；播放态变化时用它判断要不要打断 */
    private TileView fxTile;

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!running) return;
            // 特效播到一半时该磁贴开始播放了：立刻收掉，别让播放界面在特效里被拆散/藏起来
            if (fxTile != null && fxTile.isPlayerActive()) {
                fx.cancel();   // cancel → finish → 复位被隐藏的磁贴
                fxTile = null;
            }
            if (active && !fx.isBusy()) fire();
            ui.postDelayed(this, INTERVAL);
        }
    };

    public IdleEffectManager(IdleFxLayer fx, Supplier<List<TileView>> candidates) {
        this.fx = fx;
        this.candidates = candidates;
        shuffle();
    }

    public void start() {
        if (running) return;
        running = true;
        ui.postDelayed(tick, INTERVAL);
    }

    public void stop() {
        running = false;
        ui.removeCallbacks(tick);
        fx.cancel();
    }

    /** 桌面态且非编辑/非拖动/非应用列表时 true；false 时不触发并取消当前特效 */
    public void setActive(boolean on) {
        active = on;
        if (!on) fx.cancel();
    }

    private void shuffle() {
        for (int i = deck.length - 1; i > 0; i--) {
            int j = rnd.nextInt(i + 1);
            int t = deck[i]; deck[i] = deck[j]; deck[j] = t;
        }
        used.clear();
    }

    private void fire() {
        if (used.size() == deck.length) shuffle();
        int effect = -1;
        for (int e : deck) if (!used.contains(e)) { effect = e; break; }
        if (effect < 0) return;

        List<TileView> pool = candidates.get();
        if (pool == null || pool.isEmpty()) return;
        List<TileView> pickable = new ArrayList<>();
        for (TileView tv : pool) {
            String id = (String) tv.getTag();
            if (id != null && id.equals(lastId) && pool.size() > 1) continue;
            pickable.add(tv);
        }
        if (pickable.isEmpty()) pickable = pool;
        TileView tile = pickable.get(rnd.nextInt(pickable.size()));

        // fx 与 startPane 同尺寸同位置，用其屏幕位置把磁贴中心换算成覆盖层局部坐标
        int[] loc = new int[2];
        tile.getLocationOnScreen(loc);
        int[] fxLoc = new int[2];
        fx.getLocationOnScreen(fxLoc);
        float cx = loc[0] + tile.getWidth() / 2f - fxLoc[0];
        float cy = loc[1] + tile.getHeight() / 2f - fxLoc[1];

        Bitmap snap = tile.snapshot();
        if (snap == null) return;

        // 漩涡特效：额外抓相邻磁贴快照（波及联动）
        if (effect == IdleFxLayer.FX_VORTEX) {
            List<Bitmap> snaps = new ArrayList<>();
            float[] centers = new float[pool.size() * 2];
            int k = 0;
            for (TileView nb : pool) {
                if (nb == tile) continue;
                Bitmap b = nb.snapshot();
                if (b == null) continue;
                int[] nl = new int[2];
                nb.getLocationOnScreen(nl);
                snaps.add(b);
                centers[k * 2] = nl[0] + nb.getWidth() / 2f - fxLoc[0];
                centers[k * 2 + 1] = nl[1] + nb.getHeight() / 2f - fxLoc[1];
                k++;
            }
            fx.setNeighbors(snaps, centers);
        }

        used.add(effect);
        String tid = (String) tile.getTag();
        lastId = tid == null ? "" : tid;
        // 爆散时把磁贴本体隐藏，只留覆盖层里的碎片，桌面壁纸从磁贴区域透出来
        final TileView acting = tile;
        this.fxTile = acting;
        final int oldVisibility = acting.getVisibility();
        final boolean hideTile = effect == IdleFxLayer.FX_FIREWORKS;
        if (hideTile) acting.setVisibility(View.INVISIBLE);
        // isBusy() 门闩在演示期间自然阻止叠加；fxBusy 无需手动管理
        fx.play(effect, snap, cx, cy, tile.getWidth(), tile.getHeight(),
                () -> {
                    if (hideTile) acting.setVisibility(oldVisibility);
                    if (this.fxTile == acting) this.fxTile = null;
                });
    }
}
