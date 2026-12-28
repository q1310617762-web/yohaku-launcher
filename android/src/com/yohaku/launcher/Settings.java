package com.yohaku.launcher;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * 桌面设置项统一存放。所有「设置」页里的开关都落在这里，
 * 重启后生效；读写都走同一个 prefs 文件，不散落在 Activity 里。
 */
public class Settings {

    public static final String PREF = "yohaku_settings";

    // 自动翻面
    public static final String K_AUTO_FLIP = "auto_flip";
    public static final String K_FLIP_MS = "flip_ms";
    // 微信未读翻面：有新消息时单独翻到消息面，不受随机翻面影响
    public static final String K_WECHAT_UNREAD_FLIP = "wechat_unread_flip";
    // 购物物流翻面：淘宝/京东/拼多多等购物磁贴背面显示最新物流通知
    public static final String K_SHOPPING_SHIPPING = "shopping_shipping";
    // 磁贴动画（webp / gif）
    public static final String K_ANIM = "anim_enabled";
    // 闲置特效（方块爆散 / 碎块波浪）
    public static final String K_IDLE_FX = "idle_fx";
    // 振动反馈
    public static final String K_HAPTIC = "haptic";
    // 双指捏合进入编辑
    public static final String K_PINCH_EDIT = "pinch_edit";
    // 底边上滑打开余白：给华为等不允许第三方桌面设为默认的 ROM 一个手势入口
    public static final String K_EDGE_SWIPE_HOME = "edge_swipe_home";
    // 强调色
    public static final String K_ACCENT = "accent";
    // 页面切换过渡：0 缩放淡入 / 1 转门 / 2 横向滑入
    public static final String K_PAGE_FX = "page_fx";
    // 视频磁贴自动播放（默认关：一开机就占硬解会让 ZUI 判定为"游戏"并弹「全景声响」）
    public static final String K_VIDEO_AUTOPLAY = "video_autoplay";
    // 跟随系统省电：系统进入省电模式时，桌面自动暂停翻面、动画、视频与高频轮询
    public static final String K_FOLLOW_SYSTEM_POWER_SAVE = "follow_system_power_save";
    // 60Hz 省电刷新：只影响余白窗口，不改系统全局刷新率
    public static final String K_REFRESH_60 = "refresh_60";
    // 开启 60Hz 前的实际 display mode id，关闭时精确还原（可能是 90/120/144Hz）
    public static final String K_REFRESH_60_PREV_MODE = "refresh_60_prev_mode";
    // 余白投送：电脑端（机场流量管家·手机互通）把照片/文件拖到屏幕边缘松手，
    // 余白桌面直接用「显示在其他应用上层」悬浮窗弹预览；没给权限时退化为 Toast 提醒
    public static final String K_DROP_FLASH = "drop_flash";
    // 皮肤：ink = 经典·墨（纯黑直角品红）；light = 专业·冷灰蓝（浅底白卡圆角）
    public static final String K_SKIN = "skin";
    public static final String SKIN_INK = "ink";
    public static final String SKIN_LIGHT = "light";
    public static final String SKIN_PIXEL = "pixel";
    public static final String SKIN_CANDY = "candy";
    /** 死之执政 · RONOVA：赤月、黑羽、白发、金瞳，深色赤红面板 */
    public static final String SKIN_RONOVA = "ronova";
    /** 空月之歌 · MOON：深靛夜空、冰蓝满月、银白星轨与潮汐弧线 */
    public static final String SKIN_MOON = "moon";
    /** 绝区零 · 新艾利都终端：黑底橙红海报 + 纸白档案双极世界，WebView 承载的整套皮肤 */
    public static final String SKIN_ZZZ = "zzz";

    // 全部应用页背景：true = 跟随系统壁纸；false = 用当前皮肤自带背景
    // 0.3.156 起改为独立整数墙纸槽；这两个旧 key 仅用于迁移旧数据。
    public static final String K_APPS_SYS_WALL = "apps_sys_wall";
    public static final String K_APPS_WALL = "apps_wall";

    public static final int ACCENT_DEFAULT = 0xFFD80073;   // 品红
    public static final long FLIP_DEFAULT = 4200L;
    public static final int PAGE_FX_DEFAULT = 0;

    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    public static boolean getBool(Context c, String k, boolean def) {
        return sp(c).getBoolean(k, def);
    }

    public static void setBool(Context c, String k, boolean v) {
        sp(c).edit().putBoolean(k, v).apply();
    }

    public static boolean autoFlip(Context c) {
        return getBool(c, K_AUTO_FLIP, true);
    }

    public static long flipMs(Context c) {
        return sp(c).getLong(K_FLIP_MS, FLIP_DEFAULT);
    }

    public static boolean wechatUnreadFlip(Context c) {
        return getBool(c, K_WECHAT_UNREAD_FLIP, true);
    }

    public static boolean shoppingShipping(Context c) {
        return getBool(c, K_SHOPPING_SHIPPING, true);
    }

    public static void setFlipMs(Context c, long ms) {
        sp(c).edit().putLong(K_FLIP_MS, ms).apply();
    }

    public static boolean anim(Context c) {
        return getBool(c, K_ANIM, true);
    }

    public static boolean idleFx(Context c) {
        return getBool(c, K_IDLE_FX, true);
    }

    public static boolean haptic(Context c) {
        return getBool(c, K_HAPTIC, true);
    }

    public static boolean pinchEdit(Context c) {
        return getBool(c, K_PINCH_EDIT, true);
    }

    public static int accent(Context c) {
        return sp(c).getInt(K_ACCENT, ACCENT_DEFAULT);
    }

    /** 读过就返回用户存的强调色，没存过返回 fallback（糖果皮肤用它的默认玫瑰，而不是 WP 品红） */
    public static int accentOr(Context c, int fallback) {
        return sp(c).getInt(K_ACCENT, fallback);
    }

    public static void setAccent(Context c, int color) {
        sp(c).edit().putInt(K_ACCENT, color).apply();
    }

    public static int pageFx(Context c) {
        return sp(c).getInt(K_PAGE_FX, PAGE_FX_DEFAULT);
    }

    public static void setPageFx(Context c, int v) {
        sp(c).edit().putInt(K_PAGE_FX, v).apply();
    }

    public static boolean videoAutoplay(Context c) {
        return getBool(c, K_VIDEO_AUTOPLAY, true);
    }

    public static boolean followSystemPowerSave(Context c) {
        return getBool(c, K_FOLLOW_SYSTEM_POWER_SAVE, true);
    }

    public static boolean refresh60(Context c) {
        return getBool(c, K_REFRESH_60, false);
    }

    public static void setRefresh60(Context c, boolean v) {
        sp(c).edit().putBoolean(K_REFRESH_60, v).apply();
    }

    public static int refresh60PrevMode(Context c) {
        return sp(c).getInt(K_REFRESH_60_PREV_MODE, 0);
    }

    public static void setRefresh60PrevMode(Context c, int v) {
        sp(c).edit().putInt(K_REFRESH_60_PREV_MODE, v).commit();
    }

    public static boolean appsSysWall(Context c) {
        return getBool(c, K_APPS_SYS_WALL, false);
    }

    public static void setAppsSysWall(Context c, boolean v) {
        setBool(c, K_APPS_SYS_WALL, v);
    }

    /**
     * 全部应用页独立壁纸：0 墨 / 1 纸 / 2 色 / 3 相册图片 / 4 系统壁纸 / 5 皮肤默认。
     * 旧版本只有 apps_sys_wall 布尔值，首次读取时迁移成 4 或 5；写入新值后不再看旧 key。
     */
    public static int appsWall(Context c) {
        SharedPreferences p = sp(c);
        if (p.contains(K_APPS_WALL)) {
            int v = p.getInt(K_APPS_WALL, 5);
            return (v < 0 || v > 5) ? 5 : v;
        }
        return p.getBoolean(K_APPS_SYS_WALL, false) ? 4 : 5;
    }

    public static void setAppsWall(Context c, int v) {
        int safe = (v < 0 || v > 5) ? 5 : v;
        sp(c).edit().putInt(K_APPS_WALL, safe).apply();
    }

    public static String skin(Context c) {
        String s = sp(c).getString(K_SKIN, SKIN_CANDY);
        // 已下架皮肤（专业·冷灰蓝 / 经典·墨 / 像素星球）：旧存档统一回退到默认皮肤
        if (!SKIN_RONOVA.equals(s) && !SKIN_CANDY.equals(s) && !SKIN_MOON.equals(s) && !SKIN_ZZZ.equals(s)) {
            sp(c).edit().putString(K_SKIN, SKIN_CANDY).apply();
            return SKIN_CANDY;
        }
        return s;
    }

    public static void setSkin(Context c, String skin) {
        sp(c).edit().putString(K_SKIN, skin).apply();
    }

    // ===== 若娜瓦皮肤「全部应用 · 命之座」 =====
    // 上次停留的元素：0 风 / 1 水 / 2 岩 / 3 火 / 4 雷 / 5 冰 / 6 草
    public static final String K_RONOVA_LAST_ELEM = "ronova_last_elem";
    // 拖星改属覆盖表：每行 "pkg=元素索引"
    public static final String K_RONOVA_ELEM_MAP = "ronova_elem_map";

    public static int ronovaLastElem(Context c) {
        int v = sp(c).getInt(K_RONOVA_LAST_ELEM, 4);
        return (v < 0 || v > 6) ? 4 : v;
    }

    public static void setRonovaLastElem(Context c, int elem) {
        int safe = (elem < 0 || elem > 6) ? 4 : elem;
        sp(c).edit().putInt(K_RONOVA_LAST_ELEM, safe).apply();
    }

    public static java.util.Map<String, Integer> ronovaElemMap(Context c) {
        java.util.Map<String, Integer> out = new java.util.HashMap<>();
        String raw = sp(c).getString(K_RONOVA_ELEM_MAP, "");
        if (raw == null || raw.isEmpty()) return out;
        String[] lines = raw.split("\n");
        for (String line : lines) {
            int eq = line.lastIndexOf('=');
            if (eq <= 0 || eq >= line.length() - 1) continue;
            try {
                int v = Integer.parseInt(line.substring(eq + 1).trim());
                if (v >= 0 && v <= 6) out.put(line.substring(0, eq).trim(), v);
            } catch (Exception e) {
                Logs.w("Settings", "ronova elem map bad line: " + line, e);
            }
        }
        return out;
    }

    public static void setRonovaElemMap(Context c, java.util.Map<String, Integer> map) {
        StringBuilder sb = new StringBuilder();
        if (map != null) {
            for (java.util.Map.Entry<String, Integer> e : map.entrySet()) {
                if (e.getKey() == null || e.getValue() == null) continue;
                int v = e.getValue();
                if (v < 0 || v > 6) continue;
                if (sb.length() > 0) sb.append('\n');
                sb.append(e.getKey()).append('=').append(v);
            }
        }
        sp(c).edit().putString(K_RONOVA_ELEM_MAP, sb.toString()).apply();
    }
}
