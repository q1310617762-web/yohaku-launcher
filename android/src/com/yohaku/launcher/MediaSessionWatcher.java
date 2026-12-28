package com.yohaku.launcher;

import android.app.Notification;
import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;

/**
 * 读取系统「正在播放」的媒体信息（音乐/视频/短视频）。
 *
 * 依赖用户的「通知使用权」：只有已启用的 NotificationListener 才能拿到活跃 MediaSession，
 * 否则 getActiveSessions 会抛 SecurityException（由调用方 try/catch 兜住，退回普通背面）。
 *
 * 不常驻轮询：由 MainActivity 在每次翻面前调 refresh(ctx)，结果缓存在静态字段里。
 */
@SuppressWarnings("deprecation")
public class MediaSessionWatcher extends NotificationListenerService {

    /** 正在播放的包名；没有播放时为 null */
    public static volatile String pkg;
    public static volatile String title;
    public static volatile String artist;
    public static volatile Bitmap art;
    /** 从播放通知里捡到的封面（MediaSession 不给 art 时用它兜底），和 art 同包才有效 */
    private static volatile Bitmap artFromNotification;
    private static volatile String artFromNotificationPkg;
    public static volatile boolean playing;
    /** 播放进度（毫秒）、总时长（毫秒），驱动进度条 */
    public static volatile long position;
    public static volatile long duration;
    /** 天气通知解析结果（供天气磁贴使用） */
    public static volatile String weatherTemp = "";
    public static volatile String weatherCond = "";
    /** 微信未读：活跃消息通知数 + 最新一条消息；由通知监听服务维护 */
    public static final String WECHAT_PKG = "com.tencent.mm";
    public static volatile int wechatUnread = 0;
    public static volatile String wechatSender = "";
    public static volatile String wechatText = "";
    public static volatile long wechatPostTime = 0;
    /** 内容变化计数：MainActivity 用它判断是否需要把磁贴翻到消息面 */
    public static volatile int wechatSerial = 0;
    private static volatile String wechatSig = "";
    private static volatile MediaController controller;
    /** 服务实例；静态 refresh() 需要它去读活跃通知（getActiveNotifications 是实例方法） */
    private static volatile MediaSessionWatcher self;

    // ===== 购物物流 =====
    /** 常见购物 / 商城包名；不在表里的应用再用应用名关键词兜底 */
    private static final String[] SHOPPING_PKGS = {
            "com.taobao.taobao",        // 淘宝
            "com.tmall.wireless",       // 天猫
            "com.taobao.litetao",       // 淘宝特价版
            "com.jingdong.app.mall",    // 京东
            "com.jingdong.pdj",         // 京东到家
            "com.xunmeng.pinduoduo",    // 拼多多
            "com.achievo.vipshop",      // 唯品会
            "com.suning.mobile.ebuy",   // 苏宁易购
            "com.gome.mobile",          // 国美
            "com.shizhuang.duapp",      // 得物
            "com.taobao.idlefish",      // 闲鱼
            "com.cainiao.wireless",     // 菜鸟
            "com.alibaba.wireless",     // 1688
            "com.vmall.client",         // 华为商城
            "com.xiaomi.shop",          // 小米商城
            "com.xingin.xhs",           // 小红书
            "com.ss.android.ugc.aweme", // 抖音（含抖音商城）
            "com.ss.android.ugc.aweme.lite", // 抖音极速版
            "com.smile.gifmaker",       // 快手
            "com.kuaishou.nebula",      // 快手极速版
            "com.dangdang.buy2",        // 当当
            "com.mogujie",              // 蘑菇街
            "com.netease.yanxuan",      // 网易严选
            "com.kaola",                // 考拉海购
            "com.jumei.activity",       // 聚美优品
            "com.freshippo",            // 盒马
            "com.yjf.ddpurchase",       // 叮咚买菜
            "com.pupu.purchase",        // 朴朴超市
            "com.meituan.retail.v.android", // 美团优选
            "com.amazon.mShop.android.shopping", // 亚马逊
            "com.ebay.mobile",          // eBay
            "com.alibaba.aliexpresshd", // AliExpress
            "com.zhiliaoapp.musically"  // TikTok Shop
    };
    /** 应用名兜底：覆盖未列出的购物 / 商城类 App */
    private static final String[] SHOPPING_LABEL_WORDS = {
            "购物", "商城", "商厦", "百货", "超市", "优选", "严选", "好物",
            "特卖", "折扣", "免税", "海淘", "跨境", "淘宝", "天猫", "京东",
            "拼多多", "唯品", "苏宁", "国美", "得物", "闲鱼", "小红书",
            "当当", "蘑菇街", "考拉", "聚美", "盒马", "叮咚", "朴朴",
            "美团优选", "多多买菜", "山姆", "沃尔玛", "大润发", "永辉",
            "名创优品", "无印良品", "优衣库", "宜家", "亚马逊"
    };
    private static final String[] SHOPPING_LABEL_EN = {
            "shop", "shopping", "mall", "store", "mart", "buy", "amazon",
            "ebay", "shopee", "lazada", "temu", "shein", "aliexpress",
            "wish", "etsy", "costco", "walmart", "ikea", "uniqlo", "muji"
    };
    /** 物流关键词：至少命中一个才认作物流通知，避免把促销推成物流 */
    private static final String[] SHIP_WORDS = {
            "物流", "快递", "包裹", "运单", "派送", "派件", "签收",
            "发货", "运输", "配送", "驿站", "取件", "快递员", "投递",
            "揽收", "到达", "顺丰", "中通", "圆通", "韵达", "申通",
            "极兔", "邮政", "EMS", "菜鸟", "京东物流"
    };
    /** 物流状态短语，按信息量从高到低匹配 */
    private static final String[] SHIP_PHASES = {
            "预计今天送达", "预计明天送达", "正在派送", "正在配送", "派送中",
            "派件中", "已签收", "已代收", "已投递", "已到达", "已放入",
            "已存放", "待取件", "待揽收", "已揽收", "运输中", "已发货"
    };
    private static final String[] COURIERS = {
            "顺丰", "京东物流", "中通", "圆通", "韵达", "申通", "极兔",
            "邮政", "EMS", "菜鸟", "德邦", "百世", "丰网"
    };
    private static final HashMap<String, ShipInfo> shipMap = new HashMap<>();
    /** 应用名判定缓存：避免每条通知都查一次 PackageManager */
    private static final HashMap<String, Boolean> shoppingCache = new HashMap<>();
    /** 物流缓存变化计数；MainActivity 可据此刷新正在显示的背面 */
    public static volatile int shippingSerial = 0;
    private static final String SHIP_PREF = "yohaku_shipping";

    /** 一条物流通知的压缩结果：只保留状态、承运商/运单和发布时间 */
    public static class ShipInfo {
        public final String pkg;
        public final String status;
        public final String detail;
        public final long time;

        ShipInfo(String pkg, String status, String detail, long time) {
            this.pkg = pkg;
            this.status = status == null ? "" : status;
            this.detail = detail == null ? "" : detail;
            this.time = time;
        }
    }

    public static boolean isShoppingPkg(String pkg) {
        if (pkg == null) return false;
        for (String p : SHOPPING_PKGS) if (p.equals(pkg)) return true;
        return false;
    }

    /** 包名不在清单里时，按应用名判断；名称命中「商城 / 购物 / 优选…」也纳入 */
    public static boolean isShoppingPkg(Context c, String pkg) {
        if (isShoppingPkg(pkg)) return true;
        if (c == null || pkg == null) return false;
        synchronized (shoppingCache) {
            Boolean cached = shoppingCache.get(pkg);
            if (cached != null) return cached;
        }
        boolean hit = false;
        try {
            PackageManager pm = c.getPackageManager();
            ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
            String label = pm.getApplicationLabel(ai).toString();
            hit = isShoppingLabel(label);
        } catch (Exception ignored) { Logs.once("MediaSessionWatcher.java:169", ignored); }
        synchronized (shoppingCache) {
            shoppingCache.put(pkg, hit);
        }
        return hit;
    }

    private static boolean isShoppingLabel(String label) {
        if (label == null || label.trim().isEmpty()) return false;
        String s = label.trim();
        for (String w : SHOPPING_LABEL_WORDS) if (s.contains(w)) return true;
        String low = s.toLowerCase(Locale.US);
        for (String w : SHOPPING_LABEL_EN) if (low.contains(w)) return true;
        return false;
    }

    /** 返回该购物 App 最新一条物流信息；没有则 null */
    public static ShipInfo shipping(String pkg) {
        if (pkg == null) return null;
        synchronized (shipMap) {
            return shipMap.get(pkg);
        }
    }

    /** 从本地恢复上次保存的物流信息，避免重启后背面立刻变回版本号 */
    public static void load(Context c) {
        if (c == null) return;
        SharedPreferences sp = c.getSharedPreferences(SHIP_PREF, Context.MODE_PRIVATE);
        synchronized (shipMap) {
            shipMap.clear();
            for (String pkg : SHOPPING_PKGS) {
                long t = sp.getLong(pkg + ".time", 0L);
                if (t <= 0) continue;
                String status = sp.getString(pkg + ".status", "");
                String detail = sp.getString(pkg + ".detail", "");
                if (status == null || status.isEmpty()) continue;
                shipMap.put(pkg, new ShipInfo(pkg, status, detail, t));
            }
        }
        shippingSerial++;
    }

    private static void save(Context c, ShipInfo info) {
        if (c == null || info == null) return;
        c.getSharedPreferences(SHIP_PREF, Context.MODE_PRIVATE).edit()
                .putString(info.pkg + ".status", info.status)
                .putString(info.pkg + ".detail", info.detail)
                .putLong(info.pkg + ".time", info.time)
                .apply();
    }

    /** 已授权（能读到会话）时返回 true */
    public static boolean authorized(Context c) {
        try {
            String enabled = android.provider.Settings.Secure.getString(
                    c.getContentResolver(), "enabled_notification_listeners");
            return enabled != null && enabled.contains(c.getPackageName());
        } catch (Exception e) {
            return false;
        }
    }

    /** 刷新当前播放信息；未授权或没有会话时清空缓存 */
    public static void refresh(Context c) {
        if (!authorized(c)) {
            if (pkg != null) dbg("player cleared: notification access lost");
            clear();
            return;
        }
        refreshLegacy(c);
    }

    /** 只在状态真的变化时打一行日志，平时安静；tag=YohakuMedia，过滤用 */
    private static String lastDbg = "";
    static void dbg(String s) {
        if (s == null || s.equals(lastDbg)) return;
        lastDbg = s;
        android.util.Log.i("YohakuMedia", s);
    }

    /**
     * 扫描微信的活跃通知。只统计可清除的消息通知，跳过群组摘要、常驻服务通知，
     * 避免把「微信正在运行」或「3 条新消息」摘要当成聊天内容。
     */
    private void scanWechat() {
        int count = 0;
        String sender = "";
        String text = "";
        long newest = 0;
        try {
            StatusBarNotification[] active = getActiveNotifications();
            if (active != null) {
                for (StatusBarNotification sbn : active) {
                    if (sbn == null || !WECHAT_PKG.equals(sbn.getPackageName())) continue;
                    Notification n = sbn.getNotification();
                    if (n == null) continue;
                    if ((n.flags & Notification.FLAG_GROUP_SUMMARY) != 0) continue;
                    if ((n.flags & Notification.FLAG_ONGOING_EVENT) != 0) continue;
                    String cat = n.category;
                    if (Notification.CATEGORY_SERVICE.equals(cat)
                            || Notification.CATEGORY_SYSTEM.equals(cat)) continue;
                    android.os.Bundle ex = n.extras;
                    if (ex == null) continue;
                    CharSequence titleCs = ex.getCharSequence(Notification.EXTRA_TITLE);
                    CharSequence textCs = ex.getCharSequence(Notification.EXTRA_TEXT);
                    String titleStr = titleCs == null ? "" : titleCs.toString().trim();
                    String textStr = textCs == null ? "" : textCs.toString().trim();
                    if (titleStr.isEmpty() && textStr.isEmpty()) continue;
                    // 微信自己的汇总通知：标题为「微信」，正文为「N 条新消息」
                    if (titleStr.equals("微信") && textStr.contains("条新消息")) continue;

                    // notification.number 通常是该会话的未读数；没有则按一条计
                    int add = n.number;
                    count += add > 0 ? add : 1;
                    if (sbn.getPostTime() >= newest) {
                        newest = sbn.getPostTime();
                        sender = titleStr;
                        text = textStr;
                    }
                }
            }
        } catch (Exception ignored) { Logs.once("MediaSessionWatcher.java:291", ignored); }

        wechatUnread = Math.max(0, count);
        wechatPostTime = newest;
        if (count <= 0) {
            wechatSender = "";
            wechatText = "";
        } else {
            wechatSender = sender;
            wechatText = text;
        }
        String sig = count + "|" + wechatSender + "|" + wechatText + "|" + newest;
        if (!sig.equals(wechatSig)) {
            wechatSig = sig;
            wechatSerial++;
        }
    }

    // ===== 购物物流通知解析 =====

    /** 扫描当前活跃通知；只处理购物 App，并只保留最新一条 */
    private void scanShipping() {
        try {
            StatusBarNotification[] active = getActiveNotifications();
            if (active == null) return;
            for (StatusBarNotification sbn : active) captureShipping(sbn);
        } catch (Exception ignored) { Logs.once("MediaSessionWatcher.java:318", ignored); }
    }

    /** 解析单条通知。通知栏里的物流通知通常标题+正文就包含完整状态。 */
    private void captureShipping(StatusBarNotification sbn) {
        if (sbn == null) return;
        String pkg = sbn.getPackageName();
        if (!isShoppingPkg(this, pkg)) return;
        Notification n = sbn.getNotification();
        if (n == null) return;
        if ((n.flags & Notification.FLAG_GROUP_SUMMARY) != 0) return;
        android.os.Bundle ex = n.extras;
        if (ex == null) return;

        String title = clean(ex.getCharSequence(Notification.EXTRA_TITLE));
        String text = clean(ex.getCharSequence(Notification.EXTRA_TEXT));
        String big = clean(ex.getCharSequence(Notification.EXTRA_BIG_TEXT));
        String sub = clean(ex.getCharSequence(Notification.EXTRA_SUB_TEXT));
        CharSequence[] lines = ex.getCharSequenceArray(Notification.EXTRA_TEXT_LINES);
        StringBuilder lineBuf = new StringBuilder();
        if (lines != null) {
            for (CharSequence line : lines) {
                String s = clean(line);
                if (!s.isEmpty()) {
                    if (lineBuf.length() > 0) lineBuf.append(' ');
                    lineBuf.append(s);
                }
            }
        }
        String all = clean(title + " " + text + " " + big + " " + sub + " " + lineBuf);
        if (!hasShipWord(all)) return;

        String status = phaseOf(all);
        if (status.isEmpty()) status = "物流更新";
        String courier = courierOf(all);
        String track = trackOf(all);
        String body = !big.isEmpty() && big.length() >= text.length() ? big : text;
        if (body.isEmpty()) body = sub;

        String detail;
        if (!track.isEmpty()) {
            detail = (courier.isEmpty() ? "" : courier + " ") + track;
        } else if (!courier.isEmpty()) {
            detail = courier + (body.isEmpty() ? "" : " · " + shorten(body, 14));
        } else {
            detail = shorten(body.isEmpty() ? title : body, 18);
        }
        if (detail.isEmpty()) detail = "来自 " + pkg;

        ShipInfo info = new ShipInfo(pkg, status, detail, sbn.getPostTime());
        synchronized (shipMap) {
            ShipInfo old = shipMap.get(pkg);
            if (old != null && old.time >= info.time) return;
            shipMap.put(pkg, info);
            shippingSerial++;
        }
        save(this, info);
    }

    private static boolean hasShipWord(String s) {
        if (s == null || s.isEmpty()) return false;
        for (String w : SHIP_WORDS) if (s.contains(w)) return true;
        return false;
    }

    private static String phaseOf(String s) {
        for (String p : SHIP_PHASES) if (s.contains(p)) return p;
        return "";
    }

    private static String courierOf(String s) {
        for (String c : COURIERS) if (s.contains(c)) return c;
        return "";
    }

    private static String trackOf(String s) {
        try {
            java.util.regex.Matcher m = java.util.regex.Pattern.compile(
                    "(?:SF|YT|ZTO|STO|JD|JY|EMS|DPK)[A-Za-z0-9]{8,}|\\b\\d{12,}\\b")
                    .matcher(s);
            if (m.find()) return m.group();
        } catch (Exception ignored) { Logs.once("MediaSessionWatcher.java:400", ignored); }
        return "";
    }

    private static String clean(CharSequence cs) {
        if (cs == null) return "";
        String s = cs.toString().replace('\n', ' ').replace('\r', ' ').trim();
        return s.replaceAll("\\s+", " ");
    }

    private static String shorten(String s, int max) {
        if (s == null) return "";
        String t = s.trim();
        if (t.length() <= max) return t;
        return t.substring(0, Math.max(1, max - 1)).trim() + "…";
    }

    private static void refreshLegacy(Context c) {
        // 未授权时会抛 SecurityException，60s 内不再重试，避免每次翻面都走异常
        long now = android.os.SystemClock.elapsedRealtime();
        if (now - lastFailAt < 60000) return;
        // 成功也节流：8s 内不重复查询系统媒体会话（高频查询会被系统当成媒体应用）
        if (now - lastOkAt < 8000) return;
        try {
            MediaSessionManager m = (MediaSessionManager) c.getSystemService(Context.MEDIA_SESSION_SERVICE);
            if (m == null) { clear(); return; }
            List<MediaController> sessions =
                    m.getActiveSessions(new ComponentName(c, MediaSessionWatcher.class));
            if (sessions == null || sessions.isEmpty()) { dbg("legacy: no sessions"); clear(); return; }

            MediaController best = null;
            boolean bestPlaying = false;
            for (MediaController ctl : sessions) {
                MediaMetadata md = ctl.getMetadata();
                if (md == null) continue;
                PlaybackState ps = ctl.getPlaybackState();
                boolean isPlaying = ps != null
                        && (ps.getState() == PlaybackState.STATE_PLAYING
                        || ps.getState() == PlaybackState.STATE_BUFFERING);
                // 优先取正在播放的；都没有就取第一个有元数据的（显示"已暂停"）
                if (best == null || (isPlaying && !bestPlaying)) {
                    best = ctl;
                    bestPlaying = isPlaying;
                }
                if (isPlaying) break;
            }
            if (best == null) { dbg("legacy: " + sessions.size() + " sessions but none with metadata"); clear(); return; }

            MediaMetadata md = best.getMetadata();
            String t = str(md, MediaMetadata.METADATA_KEY_TITLE);
            if (t.isEmpty()) t = str(md, MediaMetadata.METADATA_KEY_DISPLAY_TITLE);
            String a = str(md, MediaMetadata.METADATA_KEY_ARTIST);
            if (a.isEmpty()) a = str(md, MediaMetadata.METADATA_KEY_ALBUM_ARTIST);
            if (a.isEmpty()) a = str(md, MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE);
            if (a.isEmpty()) a = str(md, MediaMetadata.METADATA_KEY_ALBUM);

            Bitmap b = md.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
            if (b == null) b = md.getBitmap(MediaMetadata.METADATA_KEY_ART);
            if (b == null) b = md.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON);
            // MediaSession 经常什么图都不给（哔哩哔哩就是），这时退到从播放通知里捡到的封面。
            // 必须同包，否则换应用后会把上一个应用的图挂到新磁贴上。
            String bp = best.getPackageName();
            if (b == null && artFromNotification != null && !artFromNotification.isRecycled()
                    && bp != null && bp.equals(artFromNotificationPkg)) {
                b = artFromNotification;
            }
            if (b != null && (b.getWidth() > 640 || b.getHeight() > 640)) {
                float s = Math.min(640f / b.getWidth(), 640f / b.getHeight());
                b = Bitmap.createScaledBitmap(b,
                        Math.max(1, Math.round(b.getWidth() * s)),
                        Math.max(1, Math.round(b.getHeight() * s)), true);
            }

            PlaybackState ps = best.getPlaybackState();
            pkg = best.getPackageName();
            title = t;
            artist = a;
            art = b;
            playing = bestPlaying;
            position = ps != null ? ps.getPosition() : 0;
            duration = 0;
            try {
                Object dur = md.getLong(MediaMetadata.METADATA_KEY_DURATION);
                if (dur != null) duration = (Long) dur;
            } catch (Exception ignored) { Logs.once("MediaSessionWatcher.java:485", ignored); }
            controller = best;
            lastFailAt = 0;
            lastOkAt = now;
            // MediaSession 没给封面时，去它的播放通知里捡一张（哔哩哔哩只有这条路）
            if (art == null) {
                try { scanMediaArt(); } catch (Exception ignored) { Logs.once("MediaSessionWatcher.java:492", ignored); }
                if (artFromNotification != null && pkg.equals(artFromNotificationPkg)) {
                    art = artFromNotification;
                }
            }
            dbg("legacy OK pkg=" + pkg + " playing=" + playing
                    + " state=" + (ps == null ? "null" : String.valueOf(ps.getState()))
                    + " title='" + shorten(title, 24) + "'"
                    + " art=" + (art != null ? fingerprint(art) : "none")
                    + " dur=" + duration + " sessions=" + sessions.size());
        } catch (Exception e) {
            lastFailAt = android.os.SystemClock.elapsedRealtime();
            dbg("legacy EXCEPTION " + e.getClass().getSimpleName() + ": " + e.getMessage());
            clear();
        }
    }

    private static volatile long lastFailAt = 0;
    private static volatile long lastOkAt = 0;

    private static String str(MediaMetadata md, String key) {
        try {
            CharSequence cs = md.getText(key);
            return cs == null ? "" : cs.toString().trim();
        } catch (Exception e) {
            return "";
        }
    }

    private static void clear() {
        pkg = null;
        title = null;
        artist = null;
        art = null;
        playing = false;
        position = 0;
        duration = 0;
        controller = null;
        // 通知封面是「某个包的」缓存，会话结束时一起清掉，避免挂到下一个应用身上
        artFromNotification = null;
        artFromNotificationPkg = null;
    }

    // ============ 播放控制（供磁贴按钮调用）============

    /** 播放/暂停切换 */
    public static void togglePlay() {
        MediaController c = controller;
        if (c == null || c.getTransportControls() == null) return;
        try {
            if (playing) c.getTransportControls().pause();
            else c.getTransportControls().play();
        } catch (Exception ignored) { Logs.once("MediaSessionWatcher.java:544", ignored); }
    }

    public static void skipNext() {
        MediaController c = controller;
        if (c == null || c.getTransportControls() == null) return;
        try { c.getTransportControls().skipToNext(); } catch (Exception ignored) { Logs.once("MediaSessionWatcher.java:551", ignored); }
    }

    public static void skipPrev() {
        MediaController c = controller;
        if (c == null || c.getTransportControls() == null) return;
        try { c.getTransportControls().skipToPrevious(); } catch (Exception ignored) { Logs.once("MediaSessionWatcher.java:557", ignored); }
    }

    /** 跳到指定进度（毫秒） */
    public static void seekTo(long ms) {
        MediaController c = controller;
        if (c == null || c.getTransportControls() == null) return;
        try { c.getTransportControls().seekTo(ms); } catch (Exception ignored) { Logs.once("MediaSessionWatcher.java:564", ignored); }
    }

    // 服务本身只作为「通知使用权」的授权载体；数据由 refresh() 主动拉取
    @Override public void onCreate() {
        super.onCreate();
        self = this;
        load(this);
    }

    @Override public void onListenerConnected() {
        super.onListenerConnected();
        self = this;   // 静态 refresh(ctx) 里需要实例去读活跃通知，这里留住
        try { refresh(this); } catch (Exception ignored) { Logs.once("MediaSessionWatcher.java:577", ignored); }
        try { scanWechat(); } catch (Exception ignored) { Logs.once("MediaSessionWatcher.java:578", ignored); }
        try { scanShipping(); } catch (Exception ignored) { Logs.once("MediaSessionWatcher.java:579", ignored); }
        try { scanMediaArt(); } catch (Exception ignored) { Logs.once("MediaSessionWatcher.java:580", ignored); }
    }

    @Override public void onDestroy() {
        if (self == this) self = null;
        super.onDestroy();
    }

    @Override public void onNotificationPosted(android.service.notification.StatusBarNotification sbn) {
        self = this;
        // 媒体通知更新往往伴随曲目切换，顺手刷新一次
        try { refresh(this); } catch (Exception ignored) { Logs.once("MediaSessionWatcher.java:591", ignored); }
        // 天气通知：解析温度/状况供天气磁贴使用
        try {
            String pkg = sbn.getPackageName();
            if (pkg != null && pkg.toLowerCase(Locale.ROOT).contains("weather")) {
                android.os.Bundle ex = sbn.getNotification().extras;
                if (ex != null) {
                    String text = String.valueOf(ex.getCharSequence(android.app.Notification.EXTRA_TEXT, ""));
                    String title = String.valueOf(ex.getCharSequence(android.app.Notification.EXTRA_TITLE, ""));
                    String all = title + " " + text;
                    java.util.regex.Matcher m = java.util.regex.Pattern.compile("(-?\\d{1,3})\\s*[°℃]")
                            .matcher(all);
                    if (m.find()) weatherTemp = m.group(1) + "°";
                    String[] conds = {"晴","多云","阴","小雨","中雨","大雨","雪","雾","雷"};
                    for (String c : conds) if (all.contains(c)) { weatherCond = c; break; }
                }
            }
        } catch (Exception ignored) { Logs.once("MediaSessionWatcher.java:608", ignored); }
        try { scanWechat(); } catch (Exception ignored) { Logs.once("MediaSessionWatcher.java:609", ignored); }
        try { captureShipping(sbn); } catch (Exception ignored) { Logs.once("MediaSessionWatcher.java:610", ignored); }
        // 媒体通知里常带封面大图（哔哩哔哩就是这样）：MediaSession 不给 art，
        // 但它的播放通知 EXTRA_LARGE_ICON / EXTRA_PICTURE 有真封面，这里顺手捡起来
        try { captureMediaArt(sbn); } catch (Exception ignored) { Logs.once("MediaSessionWatcher.java:613", ignored); }
    }

    /**
     * 主动扫描当前所有活跃通知，找一个和当前播放包一致的媒体通知并提取封面。
     * 为什么需要这个：服务重启 / 应用重装后，系统不会重放已有通知，
     * onNotificationPosted 不会触发；而哔哩哔哩的播放通知是常驻的，
     * 不主动扫就永远拿不到那张 154×92 的封面。
     */
    private static void scanMediaArt() {
        MediaSessionWatcher me = self;
        if (me == null || pkg == null) return;
        // 已经拿到同包的图就不用再扫
        if (artFromNotification != null && !artFromNotification.isRecycled()
                && pkg.equals(artFromNotificationPkg)) return;
        try {
            StatusBarNotification[] active = me.getActiveNotifications();
            if (active == null) return;
            for (StatusBarNotification sbn : active) {
                if (sbn == null) continue;
                if (!pkg.equals(sbn.getPackageName())) continue;
                Notification n = sbn.getNotification();
                if (n == null || n.extras == null) continue;
                // 只认媒体类通知：category=transport，或带 mediaSession token
                boolean media = Notification.CATEGORY_TRANSPORT.equals(n.category)
                        || n.extras.containsKey("android.mediaSession");
                if (!media) continue;
                me.captureMediaArt(sbn);
                if (artFromNotification != null) return;
            }
            dbg("art: scan found none for " + pkg);
        } catch (Exception ignored) { Logs.once("MediaSessionWatcher.java:644", ignored); }
    }

    /**
     * 从媒体类通知里提取封面并缓存。
     * 优先级：EXTRA_PICTURE（大图，通常是封面）> EXTRA_LARGE_ICON_BIG > EXTRA_LARGE_ICON
     * 只在「该包正是当前播放包」时采纳，避免拿错应用的图。
     */
    private void captureMediaArt(StatusBarNotification sbn) {
        if (sbn == null) return;
        String p = sbn.getPackageName();
        if (p == null || !p.equals(pkg)) return;
        Notification n = sbn.getNotification();
        if (n == null || n.extras == null) return;
        android.os.Bundle ex = n.extras;

        Bitmap b = bitmapOf(ex.get(Notification.EXTRA_PICTURE));
        if (b == null) b = bitmapOf(ex.get(Notification.EXTRA_LARGE_ICON_BIG));
        if (b == null) b = bitmapOf(ex.get(Notification.EXTRA_LARGE_ICON));
        // 上面都拿不到时走 Notification 的公开 API：很多 ROM 只在这里给图
        if (b == null && n.getLargeIcon() != null) b = bitmapOf(n.getLargeIcon());
        if (b == null) b = messagingImageOf(ex);
        if (b == null) {
            Object raw = ex.get(Notification.EXTRA_LARGE_ICON);
            dbg("art: no image. largeIconObj=" + (raw == null ? "null" : raw.getClass().getName())
                    + " reduced=" + ex.get("android.reduced.images")
                    + " pkg=" + p);
            return;
        }

        // 通知里的小图标就是应用图标，不能当封面（哔哩哔哩封面是 154×92，别用尺寸一刀切，
        // 只要不是 1:1 的小图标就行 —— 视频封面通常是宽图）
        int bw = b.getWidth(), bh = b.getHeight();
        if (bw < 48 || bh < 48) { dbg("art: too small " + bw + "x" + bh); return; }
        if (bw == bh && bw <= 128) { dbg("art: looks like app icon " + bw + "x" + bh); return; }

        if (b.getWidth() > 640 || b.getHeight() > 640) {
            float s = Math.min(640f / b.getWidth(), 640f / b.getHeight());
            b = Bitmap.createScaledBitmap(b,
                    Math.max(1, Math.round(b.getWidth() * s)),
                    Math.max(1, Math.round(b.getHeight() * s)), true);
        }
        artFromNotification = b;
        artFromNotificationPkg = p;
        dbg("art: captured from notification " + b.getWidth() + "x" + b.getHeight()
                + " pkg=" + p + " fingerprint=" + fingerprint(b));
    }

    /**
     * 封面指纹：缩到 8×8 取灰度均值拼成字符串。
     * 用途是判断「换了视频封面有没有跟着换」——同一张图指纹恒定，不同图必然不同，
     * 比靠截图裁图对齐可靠得多（磁贴会漂移，固定坐标裁图经常裁错）。
     */
    static String fingerprint(Bitmap b) {
        if (b == null || b.isRecycled()) return "none";
        try {
            Bitmap s = Bitmap.createScaledBitmap(b, 8, 8, true);
            StringBuilder sb = new StringBuilder();
            for (int y = 0; y < 8; y++) {
                for (int x = 0; x < 8; x++) {
                    int px = s.getPixel(x, y);
                    int lum = (int) (0.299f * ((px >> 16) & 0xFF)
                            + 0.587f * ((px >> 8) & 0xFF) + 0.114f * (px & 0xFF));
                    sb.append(Integer.toHexString(lum >> 4));
                }
            }
            if (s != b) s.recycle();
            return sb.toString();
        } catch (Throwable t) {
            return "err";
        }
    }

    /** extras 里的图片可能是 Bitmap、Icon 或资源 id，统一转 Bitmap */
    private static Bitmap bitmapOf(Object o) {
        if (o instanceof Bitmap) return (Bitmap) o;
        try {
            if (o != null && o.getClass().getName().equals("android.graphics.drawable.Icon")) {
                return iconToBitmap((android.graphics.drawable.Icon) o);
            }
            if (o instanceof android.graphics.drawable.Drawable) {
                return drawableToBitmap((android.graphics.drawable.Drawable) o);
            }
        } catch (Exception ignored) { Logs.once("MediaSessionWatcher.java:728", ignored); }
        return null;
    }

    /**
     * Icon → Bitmap。必须传真实 Context：
     * 通知里的 largeIcon 经常是 Icon 而不是 Bitmap，且被系统标记 reduced.images，
     * 用 null Context 调 loadDrawable 会拿不到资源。
     */
    private static Bitmap iconToBitmap(android.graphics.drawable.Icon ic) {
        if (ic == null) return null;
        try {
            Context ctx = self != null ? self : null;
            if (ctx == null) return null;
            android.graphics.drawable.Drawable d = ic.loadDrawable(ctx);
            if (d == null) return null;
            return drawableToBitmap(d);
        } catch (Throwable t) {
            dbg("art: Icon.loadDrawable failed " + t.getClass().getSimpleName());
            return null;
        }
    }

    private static Bitmap drawableToBitmap(android.graphics.drawable.Drawable d) {
        if (d == null) return null;
        int w = Math.max(1, d.getIntrinsicWidth());
        int h = Math.max(1, d.getIntrinsicHeight());
        if (d instanceof android.graphics.drawable.BitmapDrawable) {
            Bitmap bm = ((android.graphics.drawable.BitmapDrawable) d).getBitmap();
            if (bm != null) return bm;
        }
        Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        android.graphics.Canvas c = new android.graphics.Canvas(out);
        d.setBounds(0, 0, w, h);
        d.draw(c);
        return out;
    }

    /** MessagingStyle（很多播放器走这个）把图放在 EXTRA_MESSAGES 的每条消息里 */
    private static Bitmap messagingImageOf(android.os.Bundle ex) {
        try {
            Object raw = ex.get("android.messages");
            if (!(raw instanceof android.os.Parcelable[])) return null;
            android.os.Parcelable[] arr = (android.os.Parcelable[]) raw;
            for (android.os.Parcelable pm : arr) {
                if (!(pm instanceof android.os.Bundle)) continue;
                android.os.Bundle mb = (android.os.Bundle) pm;
                Object img = mb.get("android.messages.image");
                if (img == null) img = mb.get("image");
                Bitmap b = bitmapOf(img);
                if (b != null) return b;
            }
        } catch (Exception ignored) { Logs.once("MediaSessionWatcher.java:781", ignored); }
        return null;
    }

    @Override public void onNotificationRemoved(StatusBarNotification sbn) {
        try { scanWechat(); } catch (Exception ignored) { Logs.once("MediaSessionWatcher.java:787", ignored); }
    }
}
