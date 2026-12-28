package com.yohaku.launcher;

import android.content.Context;
import android.content.res.AssetManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.Drawable;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.util.HashMap;
import java.util.Locale;
import android.util.LruCache;

/**
 * app 磁贴的定制素材：assets/tiles/<key>/ 下的 1x1 / 2x2 / 4x2 静止图，
 * 以及 2x2_anim.webp / 4x2_anim.webp（animated WebP，原生帧序列，不触发 requestLayout）。
 *
 * 匹配：包名硬表优先；其次读 assets/tiles/NAMES.txt（key|中文名，106 个 app）按 label 匹配。
 */
public class TileAssets {

    /** key -> 候选包名（命中即用，比 label 更准） */
    private static final HashMap<String, String[]> PKGS = new HashMap<>();
    static {
        PKGS.put("bilibili", new String[]{"tv.danmaku.bili"});
        PKGS.put("bilibilihd", new String[]{"tv.danmaku.bilibilihd"});
        PKGS.put("wechat", new String[]{"com.tencent.mm"});
        PKGS.put("wework", new String[]{"com.tencent.wework"});
        PKGS.put("alipay", new String[]{"com.eg.android.AlipayGphone"});
        PKGS.put("taobao", new String[]{"com.taobao.taobao"});
        PKGS.put("douyin", new String[]{"com.ss.android.ugc.aweme"});
        PKGS.put("xiaohongshu", new String[]{"com.xingin.xhs"});
        PKGS.put("meituan", new String[]{"com.sankuai.meituan"});
        PKGS.put("jd", new String[]{"com.jingdong.app.mall"});
        PKGS.put("qq", new String[]{"com.tencent.mobileqq"});
        PKGS.put("amap", new String[]{"com.autonavi.minimap"});
        PKGS.put("baidumap", new String[]{"com.baidu.BaiduMap"});
        PKGS.put("netease", new String[]{"com.netease.cloudmusic"});
        PKGS.put("tencentvideo", new String[]{"com.tencent.qqlive"});
        PKGS.put("starrail", new String[]{"com.miHoYo.hkrpg"});
        PKGS.put("genshin", new String[]{"com.miHoYo.Yuanshen"});
        PKGS.put("arknights", new String[]{"com.hypergryph.arknights"});
        PKGS.put("endfield", new String[]{"com.hypergryph.endfield", "com.gryphline.endfield"});
        PKGS.put("zzz", new String[]{"com.miHoYo.Nap"});
        PKGS.put("kazumi", new String[]{"com.predidit.kazumi"});
        PKGS.put("mtmanager", new String[]{"bin.mt.plus"});
        PKGS.put("es", new String[]{"com.estrongs.android.pop"});
        PKGS.put("qqmusic", new String[]{"com.tencent.qqmusic"});
        PKGS.put("sgame", new String[]{"com.tencent.tmgp.sgame"});
        PKGS.put("pubgm", new String[]{"com.tencent.tmgp.pubgmhd"});
        PKGS.put("majsoul", new String[]{"com.soulgamechst.majsoul"});
        PKGS.put("sts", new String[]{"com.megacrit.sts2re"});
        PKGS.put("wuwa", new String[]{"com.kurogame.wutheringwaves.global"});
        PKGS.put("quark", new String[]{"com.quark.browser"});
        PKGS.put("uc", new String[]{"com.UCMobile"});
        PKGS.put("wps", new String[]{"cn.wps.moffice_eng"});
        PKGS.put("aida64", new String[]{"com.finalwire.aida64"});
        PKGS.put("apkupdater", new String[]{"com.apkupdater.ci"});
        PKGS.put("agefans", new String[]{"com.agefans.sp3"});
        PKGS.put("akira_tyranoemu", new String[]{"com.akira.tyranoemu"});
        PKGS.put("axi_gamepad_an", new String[]{"cn.axi.gamepad.an"});
        PKGS.put("gentle_ppcat", new String[]{"com.gentle.ppcat"});
        PKGS.put("hyperion", new String[]{"com.mihoyo.hyperion"});
        PKGS.put("iflytek", new String[]{"com.iflytek.inputmethod"});
        PKGS.put("mg_tool_p3", new String[]{"com.mg.tool.p3"});
        PKGS.put("moefun_www", new String[]{"net.moefun.www"});
        PKGS.put("motorola_mobiledesktop", new String[]{"com.motorola.mobiledesktop"});
        PKGS.put("newskyer_draw", new String[]{"com.newskyer.draw"});
        PKGS.put("phoenix_read", new String[]{"com.phoenix.read"});
        PKGS.put("picacomic", new String[]{"com.picacomic.fregata"});
        PKGS.put("tide", new String[]{"io.moreless.tide"});
        PKGS.put("v2rayng", new String[]{"com.v2ray.ang"});
        PKGS.put("via", new String[]{"mark.via"});
        PKGS.put("wallpaperengine", new String[]{"io.wallpaperengine.weclient"});
        PKGS.put("xiaoheihe", new String[]{"com.max.xiaoheihe"});
        PKGS.put("xiaok1_ddfxk7", new String[]{"com.xiaok1.ddfxk7"});
        PKGS.put("xunlei", new String[]{"com.xunlei.browser"});
        PKGS.put("twitter", new String[]{"com.twitter.android"});
        PKGS.put("lenovo_club_app", new String[]{"com.lenovo.club.app"});
        PKGS.put("steamlink", new String[]{"com.valvesoftware.steamlink"});
        PKGS.put("steam", new String[]{"com.valvesoftware.android.steam.community"});
        PKGS.put("moonlight", new String[]{"com.limelight.unofficialA"});
        PKGS.put("ruijie_wifim", new String[]{"com.ruijie.wifim"});
        PKGS.put("uu", new String[]{"com.netease.uu"});
        PKGS.put("cz_gj2x", new String[]{"com.cz.GJ2X"});
        PKGS.put("cffyzp", new String[]{"com.cffyzp.szt"});
        PKGS.put("cfm", new String[]{"com.tencent.tmgp.cf"});
        PKGS.put("dfm", new String[]{"com.tencent.tmgp.dfm"});
        PKGS.put("egggame", new String[]{"com.xiaoji.egggame"});
        PKGS.put("nte", new String[]{"com.netease.nte"});
        PKGS.put("silverpalace", new String[]{"com.happyelements.silverpalace"});
        // 兜底整块图（系统图标放大 + 边缘色渐变），补齐未适配 app
        PKGS.put("eternum", new String[]{"com.caribdis.eternum"});
        PKGS.put("lanerc", new String[]{"com.clggjv.xcjfmd.ffo"});
        PKGS.put("hxgamestore", new String[]{"com.hx.gamestore3"});
        PKGS.put("powerdumper", new String[]{"com.jamcz.powerdumper"});
        PKGS.put("haicun", new String[]{"com.jialuo.game"});
        PKGS.put("adskip", new String[]{"com.local.adskip"});
        PKGS.put("neardrop", new String[]{"com.local.neardrop"});
        PKGS.put("hengfeng", new String[]{"com.miku.tool.p3"});
        PKGS.put("nvyou3", new String[]{"com.nvyou3.chs"});
        PKGS.put("droidmodloader", new String[]{"com.shonkware.droidmodloader"});
        PKGS.put("tplink", new String[]{"com.tplink.ipc"});
        PKGS.put("twilighttools", new String[]{"com.twilight.toolsapp"});
        PKGS.put("yukihub", new String[]{"com.yuki.yukihub"});
        PKGS.put("hamikuri", new String[]{"uk.anon_tokyo.hamikuri"});
        PKGS.put("kuaichevpn", new String[]{"vpn.wjkc.com"});
        PKGS.put("baidunetdisk", new String[]{"com.baidu.netdisk"});
    }

    /** 静止图缓存：key = <appKey>/<size档> */
    private static final int CACHE_KB = 32 * 1024;   // 素材图缓存 32MB 上限
    private static final LruCache<String, Bitmap> bitmapCache = new LruCache<String, Bitmap>(CACHE_KB) {
        @Override protected int sizeOf(String key, Bitmap b) {
            return b == null ? 0 : b.getByteCount() / 1024;
        }
    };
    /** 释放全部缓存素材位图（绝区零皮肤隐藏原生板时调用；下次用到会重新从 assets 解码，不 recycle 共享位图） */
    public static void trimAll() {
        try { bitmapCache.evictAll(); } catch (Throwable ignored) { Logs.once("TileAssets.java:trimAll", ignored); }
    }
    /** 从 NAMES.txt 读到的 key->名称（懒加载，只加载一次） */
    private static HashMap<String, String> names;

    /** 读取 assets/tiles/NAMES.txt（格式 key|中文名） */
    private static HashMap<String, String> loadNames(Context c) {
        if (names != null) return names;
        HashMap<String, String> m = new HashMap<>();
        try {
            // try-with-resources：原来 br.close() 在 try 末尾，一旦 readLine 抛异常流就漏了
            try (InputStream is = c.getAssets().open("tiles/NAMES.txt");
                 BufferedReader br = new BufferedReader(new InputStreamReader(is, "UTF-8"))) {
                String line;
                while ((line = br.readLine()) != null) {
                    int p = line.indexOf('|');
                    if (p > 0) m.put(line.substring(0, p).trim(), line.substring(p + 1).trim());
                }
            }
        } catch (Exception ignored) { Logs.once("TileAssets.java:137", ignored); }
        names = m;
        return m;
    }

    /** 按包名/label 找到素材 key，找不到返回 null */
    public static String keyOf(Context c, String pkg, String label) {
        // 1) 包名硬表
        for (String key : PKGS.keySet()) {
            String[] cands = PKGS.get(key);
            if (cands != null) {
                for (String p : cands) if (p.equalsIgnoreCase(pkg)) return key;
            }
        }
        // 2) 英文 key 直接等于包名末段
        int dot = pkg.lastIndexOf('.');
        if (dot >= 0) {
            String last = pkg.substring(dot + 1).toLowerCase(Locale.ROOT);
            if (assetExists(c, last)) return last;
        }
        // 3) NAMES.txt 按 label 匹配
        if (label != null && !label.isEmpty()) {
            HashMap<String, String> nm = loadNames(c);
            // 先精确
            for (java.util.Map.Entry<String, String> e : nm.entrySet()) {
                if (label.equals(e.getValue())) return e.getKey();
            }
            // 归一化精确：去掉「免费/极速版/HD/Pro」等修饰词后再比
            // 例：NAMES 写「番茄小说」，设备 label 是「番茄免费小说」→ 归一后都是「番茄小说」
            String nl = norm(label);
            if (!nl.isEmpty()) {
                for (java.util.Map.Entry<String, String> e : nm.entrySet()) {
                    if (nl.equals(norm(e.getValue()))) return e.getKey();
                }
            }
            // 再包含（处理 "哔哩哔哩HD" 之类带后缀）
            for (java.util.Map.Entry<String, String> e : nm.entrySet()) {
                String n = e.getValue();
                if (n.length() >= 2 && (label.contains(n) || n.contains(label))) return e.getKey();
            }
            // 归一化包含：长度 >= 3 才比，避免「小说」「地图」这类短词误撞
            if (nl.length() >= 3) {
                for (java.util.Map.Entry<String, String> e : nm.entrySet()) {
                    String ne = norm(e.getValue());
                    if (ne.length() >= 3 && (nl.contains(ne) || ne.contains(nl))) return e.getKey();
                }
            }
            // 英文 key 直接匹配 label
            String low = label.toLowerCase(Locale.ROOT);
            if (assetExists(c, low)) return low;
        }
        return null;
    }

    /** 名称归一化：去掉版本/渠道修饰词与标点，用于宽松匹配 */
    private static String norm(String s) {
        if (s == null) return "";
        String r = s.toLowerCase(Locale.ROOT);
        for (String w : new String[]{"免费", "极速版", "精简版", "国际版", "标准版", "正式版", "青春版", "hd", "pro", "lite", "版"}) {
            r = r.replace(w, "");
        }
        r = r.replaceAll("[\\s·\\-_—（）()【】\\[\\]《》\"'`]", "");
        return r.trim().length() > 0 ? r.trim() : s.toLowerCase(Locale.ROOT).trim();
    }

    private static boolean assetExists(Context c, String key) {
        try {
            String[] list = c.getAssets().list("tiles/" + key);
            return list != null && list.length > 0;
        } catch (Exception e) {
            Logs.w("TileAssets", "catch@TileAssets.java:205", e);
            return false;
        }
    }

    /** 该 app 是否有定制素材 */
    public static boolean hasTiles(Context c, String pkg, String label) {
        return keyOf(c, pkg, label) != null;
    }

    private static String sizeName(int sizeClass) {
        if (sizeClass == TileView.SZ_SMALL) return "1x1_259.png";
        if (sizeClass == TileView.SZ_WIDE) return "4x2_1063x527.png";
        return "2x2_527.png";
    }

    /** 加载静止图（缓存）。sizeClass: 1小 2中 3宽 */
    public static Bitmap still(Context c, String appKey, int sizeClass) {
        String cacheKey = appKey + "/" + sizeClass;
        Bitmap b = bitmapCache.get(cacheKey);
        if (b != null && !b.isRecycled()) return b;
        String path = "tiles/" + appKey + "/" + sizeName(sizeClass);
        try {
            AssetManager am = c.getAssets();
            // try-with-resources：解码抛异常时也要把 asset 流关掉，否则句柄会累积
            try (InputStream is = am.open(path)) {
                b = BitmapFactory.decodeStream(is);
            }
            if (b != null) bitmapCache.put(cacheKey, b);
        } catch (Exception e) {
            Logs.w("TileAssets", "catch@TileAssets.java:234", e);
            // 该档位没有素材，回退到 2x2；再没有就回 1x1
            if (sizeClass == TileView.SZ_WIDE) return still(c, appKey, TileView.SZ_MEDIUM);
            if (sizeClass == TileView.SZ_MEDIUM) return still(c, appKey, TileView.SZ_SMALL);
        }
        return b;
    }

    /**
     * 该档位要不要用动画。
     *
     * 4×2 的优先级：4x2_anim.webp > 2x2_anim.webp（有动画就先用动画，别退回静态图）。
     * 没做 4×2 版动画的 app（cfm / dfm / wuwa 等 8 个）靠这条回退链吃到动画，
     * 由 drawAnimCover 按 center-crop 铺满，不会变形。
     * 只有 1×1 不挂动画——那一档太小，动起来只会闪。
     */
    public static boolean hasAnim(Context c, String appKey, int sizeClass) {
        return animFile(c, appKey, sizeClass) != null;
    }

    /** 按优先级挑一个实际存在的动画文件名；没有则 null */
    private static String animFile(Context c, String appKey, int sizeClass) {
        if (sizeClass == TileView.SZ_SMALL) return null;
        String[] list;
        try {
            list = c.getAssets().list("tiles/" + appKey);
        } catch (Exception e) {
            Logs.w("TileAssets", "catch@TileAssets.java:260", e);
            return null;
        }
        if (list == null) return null;
        boolean has2x2 = false, has4x2 = false;
        for (String f : list) {
            if ("4x2_anim.webp".equals(f)) has4x2 = true;
            if ("2x2_anim.webp".equals(f)) has2x2 = true;
        }
        // 4×2 档：原生 4×2 动画最优先；没有就借 2×2 的（正方形被 center-crop 成横条，
        //        但「有动画就动起来」比退回静止图更符合预期）
        if (sizeClass == TileView.SZ_WIDE) {
            if (has4x2) return "4x2_anim.webp";
            return has2x2 ? "2x2_anim.webp" : null;
        }
        // 2×2 档：只认 2x2_anim.webp（4×2 的横图塞进正方形会裁掉两侧，不用）
        return has2x2 ? "2x2_anim.webp" : null;
    }

    /** 加载 animated WebP 的 Drawable（Android 9+，minSdk 31 满足） */
    public static Drawable anim(Context c, String appKey, int sizeClass) {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.P) return null;
        String file = animFile(c, appKey, sizeClass);
        if (file == null) return null;
        try {
            return android.graphics.ImageDecoder.decodeDrawable(
                    android.graphics.ImageDecoder.createSource(c.getAssets(),
                            "tiles/" + appKey + "/" + file));
        } catch (Exception e) {
            Logs.w("TileAssets", "catch@TileAssets.java:288", e);
            return null;
        }
    }
}
