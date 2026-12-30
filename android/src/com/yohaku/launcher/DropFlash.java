package com.yohaku.launcher;

import android.app.Activity;
import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.content.ComponentCallbacks;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.Configuration;
import android.database.ContentObserver;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.Ringtone;
import android.media.RingtoneManager;
import android.media.SoundPool;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.Uri;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.view.DragEvent;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.WindowManager;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.view.animation.AccelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.HttpURLConnection;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * 余白投送 · 桌面内置浮窗接收（0.3.189 并入余白桌面，0.3.190 无边框图片小窗，0.3.191 贴边微浮 + 长按拖进聊天框）。
 *
 * 思路：余白本身就是默认桌面（HOME），系统会一直把它留在进程里，所以不需要额外的常驻通知 / 前台服务。
 * 桌面进程里跑一条轻量轮询线程：电脑端（机场流量管家·手机互通）把照片/文件 POST 到 /api/flash →
 * 本线程发现新事件 → 下载原文件 → **默认自动保存**（图片和其它文件统一进下载目录
 * Download/余白投送；不写相册、不改任何皮肤壁纸）→ 图片再用「显示在其他应用上层」（SYSTEM_ALERT_WINDOW）弹出一个小巧、
 * 没有任何边框/标题/按钮的图片小窗，并播放到达提示音：
 *   · 贴在屏幕左边缘（避开右侧系统侧边栏手柄），图片 3 秒一个来回、4dp 幅度微微浮动；
 *   · 左右滑动（跟手，轻度旋转 + 渐透）：过了距离/速度阈值就沿方向甩出关闭，没到就弹回停靠位；
 *   · 点击：打开系统自带的图片编辑器（ACTION_EDIT，已保存到相册的那张原图）；
 *   · 长按约 0.28 秒拿起 → 走系统跨应用拖拽（ClipData = 相册 content:// + image MIME），拖到
 *     微信 / QQ 等聊天软件的输入框松手，对方输入框直接收到这张图（不用先分享、翻相册）；
 *     没被接收就弹回屏幕边缘并提示；被接收就收掉浮窗、自动弹队列下一张；
 *   · 连续投多张：当前小窗关闭后自动弹下一张；
 *   · 没有悬浮窗权限：图片也已经自动保存好，只弹 Toast 提醒；非图片文件不弹窗，只轻提示 + 提示音。
 *
 * 与电脑端共用的协议：
 *   GET  http://<电脑>:<端口>/api/flash?since=<id>&boot=<启动号>   → {ok,boot,max,events:[{id,name,kind,size}]}
 *   GET  http://<电脑>:<端口>/dl?name=<文件名>                      → 原文件
 *   UDP  38922 发 "YOHAKU_DROP_DISCOVER"                           → 电脑回 {service:"yohaku-drop",http_port,name}
 */
public final class DropFlash {
    private static final String TAG = "DropFlash";
    public static final String PREFS = "yohaku_drop";
    public static final String K_IP = "srv_ip";
    public static final String K_PORT = "srv_port";
    public static final String K_NAME = "srv_name";
    private static final String K_ASKED = "asked_overlay";
    // 隔空投送 · 桌面显示：最近一张收到的图片（拷一份到 files/drop/photo.<ext>，重启后桌面还能显示）
    private static final String K_LAST_NAME = "last_img_name";
    private static final String K_LAST_FILE = "last_img_file";
    private static final String K_LAST_AT = "last_img_at";
    private static final String K_LAST_SIZE = "last_img_size";
    /** 投送浮窗最后一次彻底关掉的时间（毫秒）：桌面皮肤据此判断「这张照片的弹窗还在不在」 */
    private static final String K_LAST_CLOSE = "last_overlay_close";
    // 记忆浮窗上次停靠/关闭的位置（按可移动区域归一化为 0..1，横竖屏/不同尺寸设备都适用）
    private static final String K_POS_SET = "overlay_pos_set";
    private static final String K_POS_FX = "overlay_pos_fx";
    private static final String K_POS_FY = "overlay_pos_fy";
    private static final String DESKTOP_DIR = "drop";

    private static final int UDP_PORT = 38922;
    private static final String MAGIC = "YOHAKU_DROP_DISCOVER";
    /** 自动保存的子目录：图片和其它文件统一进 Download/余白投送（下载目录） */
    private static final String ALBUM_DIR = "余白投送";

    // 小窗动效参数（遵循 ui-motion：进场 ease-out 轻微回弹 ≤8%，退场 ease-in，交互动效全部 < 700ms）
    private static final int ENTER_MS = 280;
    private static final int EXIT_MS = 220;
    private static final int SPRING_MS = 220;
    private static final int PRESS_MS = 90;
    private static final int LONG_PRESS_MS = 280;   // 长按拿起（260–300ms，比系统长按稍快，带一次触感反馈）
    private static final int FLOAT_MS = 3000;       // 常驻微微浮动：3 秒一个来回（用户明确要求，幅度很小不抢戏）
    private static final int FLOAT_LIFT_DP = 4;     // 微浮幅度 4dp（只动 translationY）
    /** 停靠边缘：默认贴左边缘（右侧有 ZUI 侧边栏手柄，避免重叠；通用设备同样按边界布局） */
    private static final float DOCK_Y_FRAC = 0.22f;
    /** 无操作自动收起：5 分钟没人碰浮窗（没点、没滑、没拖）就自动关闭当前这张（用户要求） */
    private static final long AUTO_CLOSE_MS = 5 * 60 * 1000L;
    /** 同一次多选投送的文件到达时间略有先后：收齐 0.4 秒内到达的图片，够 2 张以上就合成宫格一起弹 */
    private static final long GRID_COLLECT_MS = 400L;
    /** 疑似一批投送还没传完时，轮询间隔缩短到 0.14 秒把后面几张一并收齐 */
    private static final long FOLLOW_POLL_MS = 140L;
    private static final int GRID_MAX = 9;
    /** 非图片文件不弹浮窗：桌面收图牌/新文件特效亮 3.5 秒后自动收掉（若此时有图片浮窗开着，则跟随浮窗关闭再停） */
    private static final long FILE_FX_MS = 3500L;

    private static DropFlash sInst;

    /**
     * 隔空投送收图回调（主线程）：图片已经自动存进相册、并留好桌面显示用的副本之后调用。
     * 目前由绝区零皮肤的 CH.01 桌面（照片底图 + 天气条渐变特效）消费；
     * 其它皮肤以后加特效时在 MainActivity 同一个回调里接各自的皮肤，数据统一用
     * {@link #lastDesktopPhoto(Context)} 取，不用再改接收端。
     */
    public interface PhotoListener { void onDropPhoto(JSONObject info); }
    private static volatile PhotoListener sPhotoListener;

    public static void setPhotoListener(PhotoListener l) { sPhotoListener = l; }

    /**
     * 投送浮窗彻底关掉（左右滑关闭 / 点开编辑器 / 拖进输入框；队列里也没有下一张了）时回调（主线程）。
     * 桌面皮肤据此停掉「收到新文件」特效（天气条渐变 + 新文件牌）：弹窗不在了特效就不再显示。
     */
    public interface OverlayListener { void onOverlayClosed(); }
    private static volatile OverlayListener sOverlayListener;

    public static void setOverlayListener(OverlayListener l) { sOverlayListener = l; }

    private final Context app;
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile boolean running = true;
    private final Thread worker;
    private final WindowManager wm;

    private View overlayView;
    private ImageView overlayImage;
    private FlashGesture overlayGesture;
    private ObjectAnimator floatAnim;
    private volatile boolean systemDragging;   // 兼容旧字段名：现在表示「小窗被拿起/拖动中」
    private FlashItem current;
    private List<FlashItem> overlayItems;      // 当前小窗里的全部图片（单图=1 张，宫格=多张）
    private final ArrayDeque<FlashItem> queue = new ArrayDeque<>();
    private final List<FlashItem> pendingShow = new ArrayList<>();
    private Runnable pendingShowTask;
    private Runnable fileFxStopTask;
    private volatile int lastPollNew = 0;
    private VelocityTracker vt;
    private Runnable autoCloseTask;

    private String lastBoot = "";
    private int lastId = 0;
    // 多设备共享文件夹：本机文件被系统「文件管理」删掉后靠 MediaStore 监听发现并同步删除其它设备
    private ContentObserver mediaObserver;
    private final Object pollWake = new Object();

    // 到达提示音：自带的短促上行钟音（res/raw/drop_chime.wav），加载完成前 / 失败时退回系统默认通知音
    private SoundPool soundPool;
    private int soundId;
    private volatile boolean soundReady = false;
    private Ringtone fallbackTone;

    private static class FlashItem {
        int id;
        String name;
        String kind;
        long size;
        String fid = "";  // 多设备共享文件夹的全局文件 id（删除墓碑靠它对账）
        String savedName = ""; // 实际存进 Download/余白投送 的显示名（可能因重名带 (1)）
        File file;        // 下载缓存（解码用，关闭小窗后删除）
        Uri savedUri;     // 自动保存进 MediaStore 后的 content://（点击进编辑器用）
        boolean saved;
    }

    private DropFlash(Context c) {
        app = c.getApplicationContext();
        wm = (WindowManager) app.getSystemService(Context.WINDOW_SERVICE);
        initSound();
        // 通用设备适配：横竖屏切换时重新贴边定位（小窗开着时旋转也不会飘到屏幕外）
        try {
            app.registerComponentCallbacks(new ComponentCallbacks() {
                @Override public void onConfigurationChanged(Configuration newConfig) { redockSoon(); }
                @SuppressWarnings("deprecation")
                @Override public void onLowMemory() { }
            });
        } catch (Throwable t) {
            Logs.once("DropFlash.java:regconfig", t);
        }
        // 多设备共享文件夹：监听 Download/余白投送 的 MediaStore 变化；
        // 用户在系统「文件管理」里删掉投送文件也算本机发起删除 → 提示本机并把删除同步给其它设备
        try {
            mediaObserver = new ContentObserver(main) {
                @Override public void onChange(boolean selfChange) { onChange(selfChange, null); }
                @Override public void onChange(boolean selfChange, Uri uri) {
                    try { DropLibrary.checkExternalDeletions(app); } catch (Throwable t) { Logs.once("DropFlash.java:mediaobs", t); }
                }
            };
            app.getContentResolver().registerContentObserver(
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI, true, mediaObserver);
            // 进程被杀期间在「文件管理」里删的文件：启动时对一次账
            DropLibrary.checkExternalDeletions(app);
        } catch (Throwable t) {
            Logs.once("DropFlash.java:obsreg", t);
        }
        worker = new Thread(new Runnable() {
            @Override public void run() { loop(); }
        }, "yohaku-drop-flash");
        worker.setDaemon(true);
        worker.start();
    }

    /** 桌面 onCreate 时调一次：进程活着就一直轮询；进程被系统回收后回到桌面会自动再起。 */
    public static synchronized void start(Context c) {
        if (c == null) return;
        if (sInst == null) {
            sInst = new DropFlash(c);
            // 拖进聊天输入框粘贴需要无障碍服务读取目标输入框：余白已拿到 WRITE_SECURE_SETTINGS 时静默自动开启，没有则等用到时再引导
            try { VoiceImeBridge.ensureServiceEnabled(c); } catch (Throwable t) { Logs.once("DropFlash.java:ensurea11y", t); }
        }
    }

    public static boolean enabled(Context c) {
        return Settings.getBool(c, Settings.K_DROP_FLASH, true);
    }

    /** 开关：写设置 + 立刻生效（关掉时收掉当前浮窗、清掉排队缓存）。 */
    public static void setEnabled(Context c, boolean on) {
        Settings.setBool(c, Settings.K_DROP_FLASH, on);
        final DropFlash f = sInst;
        if (f != null && !on) {
            f.main.post(new Runnable() {
                @Override public void run() { f.clearAll(); }
            });
        }
        // 后台在线守护跟着投送开关走：开着→常驻前台服务保活；关掉→立即停服务、不留常驻通知
        DropGuardService.sync(c);
    }

    public static boolean canOverlay(Context c) {
        return android.provider.Settings.canDrawOverlays(c);
    }

    public static boolean ready(Context c) {
        return enabled(c) && canOverlay(c);
    }

    /** 去系统页给余白开「显示在其他应用上层」。 */
    public static void openOverlaySettings(Context c) {
        if (c == null) return;
        boolean fromActivity = (c instanceof Activity);
        try {
            Intent i = new Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + c.getPackageName()));
            if (!fromActivity) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(i);
            return;
        } catch (Exception e) {
            Logs.w(TAG, "open overlay settings (pkg): " + e);
        }
        try {
            Intent i = new Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION);
            if (!fromActivity) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(i);
        } catch (Exception e2) {
            Logs.w(TAG, "open overlay settings (list): " + e2);
            Toast.makeText(c, "请到 系统设置 → 应用 → 余白 → 显示在其他应用上层 里开启", Toast.LENGTH_LONG).show();
        }
    }

    /**
     * 升级后第一次回桌面时自动跳一次授权页（只跳一次）；之后想开去 设置 → 系统与权限 → 显示在其他应用上层。
     * 用户已授权 / 功能关闭 / 已经问过一次都直接返回。
     */
    public static void maybeAskOverlay(Activity a) {
        if (a == null || !enabled(a) || canOverlay(a)) return;
        SharedPreferences sp = a.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (sp.getBoolean(K_ASKED, false)) return;
        sp.edit().putBoolean(K_ASKED, true).apply();
        openOverlaySettings(a);
    }

    private SharedPreferences prefs() {
        return app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    // ------------------------------------------------------------------ 提示音
    private void initSound() {
        try {
            AudioAttributes attrs = new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build();
            soundPool = new SoundPool.Builder().setMaxStreams(3).setAudioAttributes(attrs).build();
            soundPool.setOnLoadCompleteListener(new SoundPool.OnLoadCompleteListener() {
                @Override public void onLoadComplete(SoundPool sp, int sampleId, int status) {
                    if (status == 0) {
                        soundReady = true;
                        Logs.d(TAG, "chime ready");
                    } else {
                        Logs.w(TAG, "chime load failed status=" + status);
                    }
                }
            });
            // 工程没有生成 R 类，按资源名取 id；res/raw/drop_chime.wav 随 APK 打包
            int resId = app.getResources().getIdentifier("drop_chime", "raw", app.getPackageName());
            if (resId != 0) {
                soundId = soundPool.load(app, resId, 1);
            } else {
                Logs.w(TAG, "drop_chime raw resource missing");
            }
        } catch (Throwable t) {
            Logs.w(TAG, "sound init: " + t);
            soundPool = null;
            soundId = 0;
        }
    }

    /** 到达提示音：静音/振动模式不打扰；SoundPool 就绪后播自带的钟音，否则系统默认通知音兜底。 */
    private void playChime() {
        try {
            AudioManager am = (AudioManager) app.getSystemService(Context.AUDIO_SERVICE);
            if (am != null && am.getRingerMode() != AudioManager.RINGER_MODE_NORMAL) {
                Logs.d(TAG, "chime skipped: ringer=" + (am == null ? "?" : am.getRingerMode()));
                return;
            }
            if (soundPool != null && soundId != 0 && soundReady) {
                soundPool.play(soundId, 0.95f, 0.95f, 1, 0, 1f);
                Logs.d(TAG, "chime played (soundpool)");
                return;
            }
            Uri uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION);
            Ringtone r = RingtoneManager.getRingtone(app, uri);
            if (r != null) {
                if (fallbackTone != null) {
                    try { fallbackTone.stop(); } catch (Exception e) { Logs.once("DropFlash.java:tonestop", e); }
                }
                fallbackTone = r;
                r.play();
                Logs.d(TAG, "chime played (system default)");
            }
        } catch (Throwable t) {
            Logs.once("DropFlash.java:chime", t);
        }
    }

    // ------------------------------------------------------------------ 轮询主循环
    private void loop() {
        int failures = 0;
        while (running) {
            try {
                if (!enabled(app)) { idle(1500); continue; }
                SharedPreferences sp = prefs();
                String ip = sp.getString(K_IP, "");
                int port = sp.getInt(K_PORT, 38921);
                if (ip == null || ip.isEmpty()) {
                    discoverAndSave();
                    sp = prefs();
                    ip = sp.getString(K_IP, "");
                    port = sp.getInt(K_PORT, 38921);
                    if (ip == null || ip.isEmpty()) { idle(500); continue; }
                }
                if (pollOnce(ip, port)) {
                    failures = 0;
                    // 刚收到投送就很快再拉一次：多选投送时后几张还在上传，也能并入同一张宫格
                    idle(lastPollNew > 0 ? FOLLOW_POLL_MS : 600);
                } else {
                    failures++;
                    if (failures >= 2) {
                        failures = 0;
                        discoverAndSave();   // 电脑 IP 可能变了，重新广播找一次
                        idle(300);
                    } else {
                        idle(600);
                    }
                }
            } catch (Throwable t) {
                Logs.w(TAG, "loop: " + t);
                idle(1500);
            }
        }
    }

    /** 可被本机主动删除 / 系统文件管理删除立刻叫醒的等待（比 sleep 响应快，平时照样省电）。 */
    private void idle(long ms) {
        synchronized (pollWake) {
            try { pollWake.wait(ms); } catch (InterruptedException e) { Logs.once("DropFlash.java:idle", e); }
        }
    }

    private void wakePoll() {
        synchronized (pollWake) { pollWake.notifyAll(); }
    }

    /** 共享文件夹在 App 内删除 / 系统文件管理删除后，让轮询线程马上把删除补报给电脑。 */
    static void wakePollFromLibrary() {
        DropFlash f = sInst;
        if (f != null) f.wakePoll();
    }

    private static void sleepQuiet(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException e) { Logs.once("DropFlash.java:sleep", e); }
    }

    /** 返回 true=连上并拿到合法响应 */
    private boolean pollOnce(String ip, int port) {
        HttpURLConnection c = null;
        lastPollNew = 0;
        final List<FlashItem> batch = new ArrayList<>();
        try {
            String url = "http://" + ip + ":" + port + "/api/flash?since=" + lastId
                    + "&boot=" + URLEncoder.encode(lastBoot, "UTF-8")
                    + "&lsince=" + DropLibrary.lastDelRev(app)
                    + "&dname=" + URLEncoder.encode(DropLibrary.deviceName(app), "UTF-8");
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(800);
            c.setReadTimeout(1500);
            if (c.getResponseCode() != 200) return false;
            BufferedReader br = new BufferedReader(new InputStreamReader(c.getInputStream(), "UTF-8"));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) sb.append(line);
            br.close();
            JSONObject o = new JSONObject(sb.toString());
            if (!o.optBoolean("ok")) return false;
            // 多设备共享文件夹：电脑端（或其它设备经电脑）删掉的文件 → 静默删本机副本，不响铃不弹窗；
            // 再把本机之前删过（含系统文件管理里删的）的待同步删除补报给电脑。
            try { DropLibrary.applySyncResult(app, o); } catch (Throwable t) { Logs.once("DropFlash.java:libsync", t); }
            try { DropLibrary.flushPending(app, ip, port); } catch (Throwable t) { Logs.once("DropFlash.java:libflush", t); }
            int max = o.optInt("max", 0);
            String boot = o.optString("boot", "");
            if (!boot.equals(lastBoot)) {
                // 服务刚重启 / 第一次连：只对齐游标，不把历史记录当新推送弹一遍
                lastBoot = boot;
                lastId = max;
                return true;
            }
            JSONArray arr = o.optJSONArray("events");
            final List<String[]> clips = new ArrayList<>();
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject e = arr.optJSONObject(i);
                    if (e == null) continue;
                    final int id = e.optInt("id");
                    if (id <= lastId) continue;
                    lastId = id;
                    // 电脑划词/复制后从余白投送同步过来的文本剪贴板：不下载文件、不进共享文件夹，
                    // 直接写进本机剪贴板（主线程执行，失败只提示不崩溃）。
                    if ("clip".equals(e.optString("kind", ""))) {
                        String text = e.optString("text", "");
                        if (!text.isEmpty()) {
                            clips.add(new String[]{text, e.optString("from", "电脑")});
                        }
                        continue;
                    }
                    final FlashItem it = download(ip, port, e);
                    if (it != null) {
                        // 默认自动保存（后台线程里做，保存完再通知主线程弹窗，保证点开编辑器时文件已在相册）
                        saveToMedia(it);
                        // 隔空投送 · 桌面显示：图片留一份副本；非图片文件也推给桌面皮肤更新「收图牌 + 新文件特效」，
                        // 这样前面发的图片还没消失时，最新发的文件/图片也会显示出来，不会被静默吞掉
                        keepDesktopDrop(it, "image".equals(it.kind));
                        batch.add(it);
                        lastPollNew++;
                    }
                }
            }
            if (!batch.isEmpty()) {
                main.post(new Runnable() {
                    @Override public void run() { enqueueBatch(batch); }
                });
            }
            for (final String[] cl : clips) {
                main.post(new Runnable() {
                    @Override public void run() { applyClipboardSync(cl[0], cl[1]); }
                });
            }
            return true;
        } catch (Exception e) {
            return false;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    /** 把电脑投送过来的文字写进本机剪贴板（只供给取用，不自动粘贴、不弹窗打断）。 */
    private void applyClipboardSync(String text, String from) {
        if (text == null || text.isEmpty()) return;
        try {
            ClipboardManager cm = (ClipboardManager) app.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null) throw new IllegalStateException("clipboard service unavailable");
            String label = "余白投送 · " + ((from == null || from.isEmpty()) ? "电脑" : from);
            cm.setPrimaryClip(ClipData.newPlainText(label, text));
            String flat = text.replace('\n', ' ').replace('\r', ' ').trim();
            while (flat.contains("  ")) flat = flat.replace("  ", " ");
            if (flat.length() > 24) flat = flat.substring(0, 24) + "…";
            Toast.makeText(app, "已同步电脑剪贴板" + (flat.isEmpty() ? "" : "：" + flat),
                    Toast.LENGTH_SHORT).show();
            Logs.d(TAG, "clipboard sync ok chars=" + text.length());
        } catch (Throwable t) {
            Logs.w(TAG, "clipboard sync fail: " + t);
            try {
                Toast.makeText(app, "剪贴板同步失败", Toast.LENGTH_SHORT).show();
            } catch (Throwable t2) {
                Logs.once("DropFlash.java:cliptoast", t2);
            }
        }
    }

    private FlashItem download(String ip, int port, JSONObject e) {
        int id = e.optInt("id");
        String name = e.optString("name", "文件");
        String safe = safeName(name);
        long size = e.optLong("size", 0);
        String kind = e.optString("kind", "file");
        File dir = new File(app.getCacheDir(), "drop_flash");
        if (!dir.exists() && !dir.mkdirs()) Logs.w(TAG, "mkdir cache failed: " + dir);
        File dest = new File(dir, id + "_" + safe);
        HttpURLConnection c = null;
        InputStream in = null;
        FileOutputStream out = null;
        try {
            URL u = new URL("http://" + ip + ":" + port + "/dl?name=" + URLEncoder.encode(name, "UTF-8"));
            c = (HttpURLConnection) u.openConnection();
            c.setConnectTimeout(4000);
            c.setReadTimeout(20000);
            if (c.getResponseCode() != 200) return null;
            in = c.getInputStream();
            out = new FileOutputStream(dest);
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            out.flush();
            FlashItem it = new FlashItem();
            it.id = id;
            it.name = name;
            it.kind = kind;
            it.size = size > 0 ? size : dest.length();
            it.fid = e.optString("fid", "");
            it.file = dest;
            return it;
        } catch (Exception ex) {
            Logs.w(TAG, "download fail: " + ex);
            deleteQuietly(dest);
            return null;
        } finally {
            if (out != null) try { out.close(); } catch (Exception ex) { Logs.once("DropFlash.java:outclose", ex); }
            if (in != null) try { in.close(); } catch (Exception ex) { Logs.once("DropFlash.java:inclose", ex); }
            if (c != null) c.disconnect();
        }
    }

    private void discoverAndSave() {
        DatagramSocket sock = null;
        try {
            sock = new DatagramSocket();
            sock.setBroadcast(true);
            sock.setSoTimeout(700);
            byte[] msg = MAGIC.getBytes("UTF-8");
            try {
                sock.send(new DatagramPacket(msg, msg.length, InetAddress.getByName("255.255.255.255"), UDP_PORT));
            } catch (Exception e) {
                Logs.once("DropFlash.java:globalbcast", e);
            }
            // 有些路由器会丢 255.255.255.255 的全局广播，再按当前 Wi-Fi 的 IPv4 算一次 /24 定向广播
            try {
                ConnectivityManager cm = (ConnectivityManager) app.getSystemService(Context.CONNECTIVITY_SERVICE);
                Network net = cm == null ? null : cm.getActiveNetwork();
                LinkProperties lp = net == null ? null : cm.getLinkProperties(net);
                if (lp != null) {
                    for (LinkAddress la : lp.getLinkAddresses()) {
                        InetAddress a = la.getAddress();
                        if (!(a instanceof Inet4Address) || a.isLoopbackAddress()) continue;
                        byte[] ab = a.getAddress();
                        if (ab[0] == 127) continue;
                        byte[] bc = new byte[]{ab[0], ab[1], ab[2], (byte) 0xFF};
                        sock.send(new DatagramPacket(msg, msg.length, InetAddress.getByAddress(bc), UDP_PORT));
                    }
                }
            } catch (Exception e) {
                Logs.once("DropFlash.java:subnetbcast", e);
            }
            long deadline = SystemClock.uptimeMillis() + 700;
            byte[] buf = new byte[2048];
            while (SystemClock.uptimeMillis() < deadline) {
                DatagramPacket p = new DatagramPacket(buf, buf.length);
                sock.receive(p);
                String s = new String(p.getData(), p.getOffset(), p.getLength(), "UTF-8").trim();
                if (!s.startsWith("{")) continue;
                JSONObject o = new JSONObject(s);
                if (!"yohaku-drop".equals(o.optString("service"))) continue;
                String ip = p.getAddress().getHostAddress();
                int port = o.optInt("http_port", 38921);
                String name = o.optString("name", ip);
                prefs().edit().putString(K_IP, ip).putInt(K_PORT, port).putString(K_NAME, name).apply();
                Logs.d(TAG, "discover ok " + ip + ":" + port + " " + name);
                return;
            }
        } catch (Exception e) {
            Logs.once("DropFlash.java:discover", e);
        } finally {
            if (sock != null) try { sock.close(); } catch (Exception e) { Logs.once("DropFlash.java:sockclose", e); }
        }
    }

    // ------------------------------------------------------------------ 默认自动保存
    /** 同目录重名就追加 (1)、(2)…（和相册命名习惯一致）。统一在 Download 集合里查重。 */
    private String uniqueName(String relPath, String name) {
        String dot = "";
        String base = name;
        int d = name.lastIndexOf('.');
        if (d > 0) {
            base = name.substring(0, d);
            dot = name.substring(d);
        }
        ContentResolver cr = app.getContentResolver();
        Uri coll = MediaStore.Downloads.EXTERNAL_CONTENT_URI;
        for (int i = 1; i <= 100; i++) {
            String test = i == 1 ? name : base + " (" + i + ")" + dot;
            Cursor cur = null;
            try {
                cur = cr.query(coll, new String[]{MediaStore.MediaColumns._ID},
                        MediaStore.MediaColumns.RELATIVE_PATH + "=? AND " + MediaStore.MediaColumns.DISPLAY_NAME + "=?",
                        new String[]{relPath, test}, null);
                if (cur == null || !cur.moveToFirst()) return test;
            } catch (Exception e) {
                Logs.once("DropFlash.java:uniq", e);
                return test;
            } finally {
                if (cur != null) try { cur.close(); } catch (Exception e) { Logs.once("DropFlash.java:curclose", e); }
            }
        }
        return base + "_" + System.currentTimeMillis() + dot;
    }

    /**
     * 收到就默认保存：图片和其它文件统一进下载目录 Download/余白投送（不写相册、不改任何皮肤壁纸）。
     * 成功把 MediaStore 的 content:// 记在 it.savedUri 上，点击小窗打开系统编辑器就用它。
     */
    private boolean saveToMedia(FlashItem it) {
        boolean image = "image".equals(it.kind);
        ContentResolver cr = app.getContentResolver();
        String rel = Environment.DIRECTORY_DOWNLOADS + "/" + ALBUM_DIR + "/";
        Uri coll = MediaStore.Downloads.EXTERNAL_CONTENT_URI;
        Uri uri = null;
        InputStream in = null;
        OutputStream out = null;
        String display = "";
        try {
            String mime = mimeOf(it.name);
            if (image && "application/octet-stream".equals(mime)) mime = "image/*";
            display = uniqueName(rel, it.name);
            ContentValues v = new ContentValues();
            v.put(MediaStore.MediaColumns.DISPLAY_NAME, display);
            v.put(MediaStore.MediaColumns.MIME_TYPE, mime);
            v.put(MediaStore.MediaColumns.RELATIVE_PATH, rel);
            v.put(MediaStore.MediaColumns.IS_PENDING, 1);
            uri = cr.insert(coll, v);
            if (uri == null) throw new IOException("无法创建媒体记录");
            in = new FileInputStream(it.file);
            out = cr.openOutputStream(uri);
            if (out == null) throw new IOException("无法写入媒体文件");
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            out.flush();
            out.close();
            out = null;
            in.close();
            in = null;
            ContentValues done = new ContentValues();
            done.put(MediaStore.MediaColumns.IS_PENDING, 0);
            cr.update(uri, done, null, null);
            it.savedUri = uri;
            it.savedName = display;
            it.saved = true;
            // 多设备共享文件夹：登记 fid → 本机 Download/余白投送 的 MediaStore 记录；
            // 电脑或其它设备删除这个 fid 时，本机据此静默删掉这份副本
            DropLibrary.recordLocal(app, it.fid, uri, display);
            Logs.d(TAG, "auto saved " + it.name + " -> " + rel + " fid=" + it.fid);
            return true;
        } catch (Exception e) {
            Logs.w(TAG, "auto save fail " + it.name + ": " + e);
            if (uri != null) {
                try { cr.delete(uri, null, null); } catch (Exception de) { Logs.once("DropFlash.java:savedel", de); }
            }
            return false;
        } finally {
            if (out != null) try { out.close(); } catch (Exception e) { Logs.once("DropFlash.java:msaveout", e); }
            if (in != null) try { in.close(); } catch (Exception e) { Logs.once("DropFlash.java:msavein", e); }
        }
    }

    // ------------------------------------------------------------------ 隔空投送 · 桌面显示（最近一张投送文件/图片）
    /**
     * 把刚收到的投送推给桌面皮肤（收图牌 + 天气条/底栏渐变特效）：
     *   · 图片：拷一份原图到 files/drop/photo.<ext> 供皮肤取用；
     *   · 非图片文件：原文件已自动存进下载目录，这里只在 files/drop 写一个很小的是否存在标记文件（不重复拷大视频/压缩包），
     *     同样更新 K_LAST_NAME/K_LAST_AT 并回调 PhotoListener → 桌面收图牌显示最新文件名 + 新文件特效，
     *     不会再出现「只响提示音、画面还停在上一张图片」的吞文件情况。
     * 相册/下载目录里的那份原件不受影响。
     */
    private void keepDesktopDrop(FlashItem it, boolean image) {
        try {
            File dir = new File(app.getFilesDir(), DESKTOP_DIR);
            if (!dir.exists() && !dir.mkdirs()) Logs.w(TAG, "mkdir drop failed: " + dir);
            File[] old = dir.listFiles();
            if (old != null) for (File f : old) deleteQuietly(f);
            final File dst;
            if (image) {
                String ext = ".jpg";
                int dot = it.name == null ? -1 : it.name.lastIndexOf('.');
                if (dot > 0 && dot < it.name.length() - 1) {
                    String e = it.name.substring(dot + 1).toLowerCase(Locale.US);
                    if (e.matches("[a-z0-9]{1,5}")) ext = "." + e;
                }
                dst = new File(dir, "photo" + ext);
                FileInputStream in = new FileInputStream(it.file);
                FileOutputStream out = null;
                try {
                    out = new FileOutputStream(dst);
                    byte[] buf = new byte[64 * 1024];
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                    out.flush();
                } finally {
                    if (out != null) try { out.close(); } catch (Exception e) { Logs.once("DropFlash.java:dpout", e); }
                    try { in.close(); } catch (Exception e) { Logs.once("DropFlash.java:dpin", e); }
                }
            } else {
                dst = new File(dir, "card.txt");
                FileOutputStream out = null;
                try {
                    out = new FileOutputStream(dst);
                    out.write((it.name == null ? "file" : it.name).getBytes("UTF-8"));
                    out.flush();
                } finally {
                    if (out != null) try { out.close(); } catch (Exception e) { Logs.once("DropFlash.java:filecardout", e); }
                }
            }
            long at = System.currentTimeMillis();
            prefs().edit().putString(K_LAST_NAME, it.name).putString(K_LAST_FILE, dst.getName())
                    .putLong(K_LAST_AT, at).putLong(K_LAST_SIZE, it.size).apply();
            JSONObject info = new JSONObject();
            info.put("id", it.id);
            info.put("name", it.name == null || it.name.isEmpty() ? (image ? "投送照片" : "投送文件") : it.name);
            info.put("file", dst.getName());
            info.put("at", at);
            info.put("size", it.size);
            info.put("saved", it.saved);
            info.put("kind", it.kind == null ? (image ? "image" : "file") : it.kind);
            final PhotoListener l = sPhotoListener;
            if (l != null) main.post(new Runnable() { @Override public void run() { l.onDropPhoto(info); } });
            Logs.d(TAG, "desktop drop " + dst.getName() + " " + dst.length() + "B kind=" + it.kind + " name=" + it.name + " saved=" + it.saved);
        } catch (Throwable t) {
            Logs.w(TAG, "keep desktop drop fail: " + t);
        }
    }

    /** 投送浮窗彻底关掉：记时间 + 通知宿主（桌面皮肤停特效）；同一次收图只会触发一次 */
    private void notifyOverlayClosed() {
        if (fileFxStopTask != null) {
            main.removeCallbacks(fileFxStopTask);
            fileFxStopTask = null;
        }
        long now = System.currentTimeMillis();
        try { prefs().edit().putLong(K_LAST_CLOSE, now).apply(); } catch (Throwable t) { Logs.once("DropFlash.java:closeat", t); }
        final OverlayListener l = sOverlayListener;
        if (l != null) main.post(new Runnable() { @Override public void run() { l.onOverlayClosed(); } });
        Logs.d(TAG, "overlay closed at " + now);
    }

    /** 最近一次投送浮窗关掉的时间（毫秒，没有过为 0）；给桌面皮肤判断「这之后弹窗已经关了」→ 不再播特效 */
    public static long lastOverlayClosedAt(Context c) {
        if (c == null) return 0;
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong(K_LAST_CLOSE, 0);
    }

    /** 最近一张收到的投送照片（给桌面皮肤显示）：{name,file,at,size}；没有就返回 null。file = files/drop 下的文件名 */
    public static JSONObject lastDesktopPhoto(Context c) {
        if (c == null) return null;
        Context a = c.getApplicationContext();
        SharedPreferences sp = a.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String file = sp.getString(K_LAST_FILE, "");
        if (file == null || file.isEmpty()) return null;
        File f = new File(new File(a.getFilesDir(), DESKTOP_DIR), file);
        if (!f.isFile() || f.length() <= 0) return null;
        try {
            JSONObject o = new JSONObject();
            o.put("name", sp.getString(K_LAST_NAME, "投送照片"));
            o.put("file", file);
            o.put("at", sp.getLong(K_LAST_AT, 0));
            o.put("size", sp.getLong(K_LAST_SIZE, f.length()));
            return o;
        } catch (Throwable t) {
            Logs.once("DropFlash.java:lastphoto", t);
            return null;
        }
    }

    /** 桌面点了「移除照片」：清掉桌面显示用的副本（相册里自动保存的原图不动） */
    public static void clearDesktopPhoto(Context c) {
        if (c == null) return;
        Context a = c.getApplicationContext();
        File dir = new File(a.getFilesDir(), DESKTOP_DIR);
        File[] old = dir.listFiles();
        if (old != null) for (File f : old) deleteQuietly(f);
        a.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .remove(K_LAST_NAME).remove(K_LAST_FILE).remove(K_LAST_AT).remove(K_LAST_SIZE).apply();
    }

    // ------------------------------------------------------------------ 小窗显示（无边框，只显示图片 / 多图宫格）
    private void enqueueShow(final FlashItem it) {
        enqueueBatch(Collections.singletonList(it));
    }

    /**
     * 一批到达（同一次轮询 / 多选拖入的连续投送）：非图片照旧静默保存 + 提示音；
     * 图片先放进入场收集缓冲 0.4 秒，把同一批略晚到的几张凑齐 → 2 张以上直接合成一张宫格小窗一起显示。
     */
    private void enqueueBatch(final List<FlashItem> items) {
        if (items == null || items.isEmpty()) return;
        ArrayList<FlashItem> imgs = new ArrayList<>();
        FlashItem apkItem = null;
        for (FlashItem it : items) {
            if (it == null) continue;
            if (!"image".equals(it.kind)) {
                // 非图片：已自动保存；不弹浮窗、不弹底部文字提示（用户要求只靠桌面皮肤特效 / 提示音）。
                // keepDesktopDrop 已把最新文件名/时间推给桌面收图牌并点亮特效；此时只响提示音 + 3.5 秒后收特效。
                String msg = it.saved
                        ? "saved to Download/余白投送: " + it.name
                        : "non-image saved fail: " + it.name;
                Logs.d(TAG, "non-image drop " + msg);
                playChime();
                if (it.saved && it.savedUri != null && ApkInstall.isApk(it.name)) apkItem = it;
                deleteQuietly(it.file);
                scheduleFileFxStop();
                continue;
            }
            imgs.add(it);
        }
        if (apkItem != null) {
            String apkName = apkItem.savedName == null || apkItem.savedName.isEmpty()
                    ? apkItem.name : apkItem.savedName;
            ApkInstall.onApkReceived(app, apkItem.savedUri, apkName);
        }
        if (imgs.isEmpty()) return;
        if (overlayView != null || current != null) {
            boolean busy = systemDragging || (overlayGesture != null && (overlayGesture.awaitingPaste || overlayGesture.pressed));
            if (busy) { queue.addAll(imgs); return; }
            // 桌面/浮窗还在显示上一张时又来新图：不吞掉、不傻等关旧窗——安静收掉旧窗（不通知皮肤停特效），立刻弹最新这张/这组宫格
            replaceOverlayWithNewest(imgs);
            return;
        }
        pendingShow.addAll(imgs);
        if (pendingShowTask == null) {
            pendingShowTask = new Runnable() {
                @Override public void run() { flushPendingShow(); }
            };
            main.postDelayed(pendingShowTask, GRID_COLLECT_MS);
        }
    }

    /** 非图片文件到达后桌面皮肤特效的收尾计时：若期间没有图片浮窗开着，3.5 秒后通知皮肤停掉渐变特效（收图牌保留最新文件名）。 */
    private void scheduleFileFxStop() {
        if (fileFxStopTask != null) main.removeCallbacks(fileFxStopTask);
        fileFxStopTask = new Runnable() {
            @Override public void run() {
                fileFxStopTask = null;
                if (overlayView == null && current == null) {
                    Logs.d(TAG, "file drop fx timeout -> notify closed");
                    notifyOverlayClosed();
                }
            }
        };
        main.postDelayed(fileFxStopTask, FILE_FX_MS);
    }

    /** 安静收掉当前浮窗并立刻显示最新一批图片；不触发 OverlayClosed，桌面皮肤特效会跟着最新这张继续亮。 */
    private void replaceOverlayWithNewest(List<FlashItem> imgs) {
        View oldV = overlayView;
        FlashItem oldIt = current;
        Logs.d(TAG, "replace overlay with newest batch n=" + imgs.size());
        if (oldV != null) cleanupOverlayView(oldV, oldIt);
        ArrayList<FlashItem> batch = new ArrayList<>(imgs);
        if (batch.size() > GRID_MAX) {
            for (int i = GRID_MAX; i < batch.size(); i++) queue.add(batch.get(i));
            batch = new ArrayList<>(batch.subList(0, GRID_MAX));
        }
        showItems(batch);
    }

    /** 拖动/长按粘贴期间来了新图先排队；手势结束回到空闲后，把排队的最新图片替换到当前旧窗上显示。 */
    private void advanceToQueuedIfIdle() {
        if (overlayView == null || current == null || systemDragging) return;
        if (overlayGesture != null && (overlayGesture.awaitingPaste || overlayGesture.pressed)) return;
        if (queue.isEmpty()) return;
        Logs.d(TAG, "advance to queued count=" + queue.size());
        View oldV = overlayView;
        FlashItem oldIt = current;
        cleanupOverlayView(oldV, oldIt);
        showNext();
    }

    private void flushPendingShow() {
        pendingShowTask = null;
        if (pendingShow.isEmpty()) return;
        if (overlayView != null || current != null) {
            queue.addAll(pendingShow);
            pendingShow.clear();
            return;
        }
        ArrayList<FlashItem> batch = new ArrayList<>(pendingShow);
        pendingShow.clear();
        if (batch.size() > GRID_MAX) {
            for (int i = GRID_MAX; i < batch.size(); i++) queue.add(batch.get(i));
            batch = new ArrayList<>(batch.subList(0, GRID_MAX));
        }
        showItems(batch);
    }

    private static boolean animatorsEnabled() {
        try { return ValueAnimator.areAnimatorsEnabled(); } catch (Throwable t) { return true; }
    }

    private void deleteItems(List<FlashItem> items) {
        if (items == null) return;
        for (FlashItem it : items) if (it != null) deleteQuietly(it.file);
    }

    private void showItems(final List<FlashItem> items) {
        if (items == null || items.isEmpty()) return;
        if (overlayView != null) { queue.addAll(items); return; }
        final FlashItem it = items.get(0);
        final int n = items.size();
        if (!canOverlay(app)) {
            String saved = it.saved ? "已自动保存到下载目录「余白投送」" : "图片已收到（自动保存失败）";
            Toast.makeText(app, saved + " · 到 余白设置 → 系统与权限 开启「显示在其他应用上层」就能在任意界面弹小窗",
                    Toast.LENGTH_LONG).show();
            playChime();
            deleteItems(items);
            notifyOverlayClosed();   // 没弹出浮窗 → 桌面特效也随之停掉
            return;
        }
        Rect bounds = wm.getCurrentWindowMetrics().getBounds();
        final int sw = bounds.width();
        final int sh = bounds.height();
        final int shadowPad = dp(8);
        final int radius = dp(14);
        final Bitmap bmp;
        final int dw, dh;

        if (n <= 1) {
            // 单图小窗：宽约屏幕 38%（上限 260dp、下限 120dp），高不超过屏高 32%，绝不铺满整屏
            final int maxW = Math.min(Math.max(dp(120), Math.round(sw * 0.38f)), dp(260));
            final int maxH = Math.min(Math.round(sh * 0.32f), Math.max(dp(160), sh - dp(110)));
            Bitmap single = decodeSampled(it.file, maxW, maxH);
            if (single == null) {
                String msg = it.saved
                        ? "已自动保存到下载目录「余白投送」：" + it.name + "（这种格式无法预览）"
                        : "收到图片「" + it.name + "」，但无法预览";
                Toast.makeText(app, msg, Toast.LENGTH_SHORT).show();
                playChime();
                deleteItems(items);
                notifyOverlayClosed();   // 浮窗没出来 → 桌面特效也随之停掉
                return;
            }
            // 按比例缩到小窗上限内；特别小的图放大到好认的尺寸
            float fit = Math.min(1f, Math.min((float) maxW / single.getWidth(), (float) maxH / single.getHeight()));
            if (single.getWidth() * fit < dp(96) && single.getHeight() * fit < dp(96)) {
                fit = Math.min((float) maxW / single.getWidth(), (float) maxH / single.getHeight());
            }
            dw = Math.max(1, Math.round(single.getWidth() * fit));
            dh = Math.max(1, Math.round(single.getHeight() * fit));
            bmp = single;
        } else {
            // 多图宫格：2 张 2×1；3 张 3×1；4 张 2×2；5–9 张最多 3 列；每格正方形居中裁切
            int cols, rows;
            if (n == 2) { cols = 2; rows = 1; }
            else if (n == 3) { cols = 3; rows = 1; }
            else if (n == 4) { cols = 2; rows = 2; }
            else { cols = 3; rows = (n + 2) / 3; }
            int gridMaxW = Math.min(Math.max(dp(150), Math.round(sw * 0.56f)), dp(320));
            int gridMaxH = Math.min(Math.min(Math.round(sh * 0.38f), dp(320)), Math.max(dp(150), sh - dp(110)));
            int gap = dp(4);
            int cell = Math.min((gridMaxW - (cols - 1) * gap) / cols,
                    (gridMaxH - (rows - 1) * gap) / rows);
            cell = Math.max(1, cell);
            int gw = cols * cell + (cols - 1) * gap;
            int gh = rows * cell + (rows - 1) * gap;
            Bitmap grid = buildGridBitmap(items, cols, rows, cell, gap, gw, gh);
            if (grid == null) {
                Toast.makeText(app, "收到 " + n + " 张图片，但都无法预览", Toast.LENGTH_SHORT).show();
                playChime();
                deleteItems(items);
                notifyOverlayClosed();
                return;
            }
            bmp = grid;
            dw = gw;
            dh = gh;
        }

        // 外层只留阴影空间，透明、无底板、无描边；里面就是一张纯图片（宫格时是一张合成好的拼图）
        FrameLayout holder = new FrameLayout(app);
        holder.setClipChildren(false);
        holder.setClipToPadding(false);
        holder.setPadding(shadowPad, shadowPad, shadowPad, shadowPad);

        ImageView iv = new ImageView(app);
        iv.setImageBitmap(bmp);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        iv.setClipToOutline(true);
        iv.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View view, android.graphics.Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radius);
            }
        });
        iv.setElevation(dp(10));
        holder.addView(iv, new FrameLayout.LayoutParams(dw, dh));

        final int winW = dw + shadowPad * 2;
        final int winH = dh + shadowPad * 2;
        int[] pos = resolveOverlayPos(sw, sh, winW, winH);
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                winW,
                winH,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.x = pos[0];
        lp.y = pos[1];
        saveOverlayPos(pos[0], pos[1], sw, sh, winW, winH);

        try {
            wm.addView(holder, lp);
        } catch (Exception e) {
            Logs.w(TAG, "add overlay failed: " + e);
            overlayGesture = null;
            current = null;
            overlayItems = null;
            deleteItems(items);
            notifyOverlayClosed();   // 浮窗没加上 → 桌面特效也随之停掉
            return;
        }
        overlayView = holder;
        overlayImage = iv;
        current = it;
        overlayItems = new ArrayList<>(items);
        attachGestures(holder, iv, it, sw);
        if (animatorsEnabled()) {
            // 进场：从停靠侧/最近的一边轻轻滑进来 + 小幅回弹放大（280ms，超调 < 8%）
            int enterDir = (winW < sw && lp.x > (sw - winW) / 2) ? 1 : -1;
            holder.setAlpha(0f);
            holder.setTranslationX(enterDir * dp(26));
            holder.setScaleX(0.88f);
            holder.setScaleY(0.88f);
            holder.animate().alpha(1f).translationX(0f).scaleX(1f).scaleY(1f)
                    .setDuration(ENTER_MS).setInterpolator(new OvershootInterpolator(0.8f)).start();
        }
        // 微微浮动：进场结束后开始，只动内部图片的 translationY，触摸/拖拽/甩出时暂停，松手再续
        startFloat(iv);
        // 不再弹「点一下编辑 · 左右滑关闭…」底部文字提示（用户要求收图静默，只保留桌面皮肤特效 + 到达提示音）
        armAutoClose(AUTO_CLOSE_MS);
        playChime();
        Logs.d(TAG, "overlay show n=" + n + " size=" + winW + "x" + winH + " at=" + lp.x + "," + lp.y);
    }

    /** 把多张图片合成一张宫格位图：每格正方形居中裁切，格间透明细缝，外层由 ImageView 统一圆角裁切。 */
    private Bitmap buildGridBitmap(List<FlashItem> items, int cols, int rows, int cell, int gap, int gw, int gh) {
        try {
            Bitmap out = Bitmap.createBitmap(gw, gh, Bitmap.Config.ARGB_8888);
            Canvas cv = new Canvas(out);
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
            int drawn = 0;
            int count = Math.min(items.size(), cols * rows);
            for (int i = 0; i < count; i++) {
                FlashItem fi = items.get(i);
                if (fi == null || fi.file == null) continue;
                Bitmap src = decodeSampled(fi.file, cell, cell);
                if (src == null) continue;
                int sw = src.getWidth();
                int sh = src.getHeight();
                int side = Math.min(sw, sh);
                int sx = (sw - side) / 2;
                int sy = (sh - side) / 2;
                int col = i % cols;
                int row = i / cols;
                int left = col * (cell + gap);
                int top = row * (cell + gap);
                cv.drawBitmap(src, new Rect(sx, sy, sx + side, sy + side),
                        new Rect(left, top, left + cell, top + cell), p);
                src.recycle();
                drawn++;
            }
            if (drawn == 0) {
                out.recycle();
                return null;
            }
            return out;
        } catch (Throwable t) {
            Logs.w(TAG, "grid build fail: " + t);
            return null;
        }
    }

    /**
     * 5 分钟无操作自动关闭（用户要求）：每次按下/滑动/拿起/松手都会重新计时；
     * 若队列里还有下一张，关闭后由 showNext() 自动接上并重新计时；队列空了会通知桌面皮肤停特效。
     */
    private void armAutoClose(long delayMs) {
        cancelAutoClose();
        autoCloseTask = new Runnable() {
            @Override public void run() {
                autoCloseTask = null;
                if (overlayView == null || systemDragging) return;
                Logs.d(TAG, "auto-close: idle " + AUTO_CLOSE_MS + "ms");
                dismissCurrent(true);
            }
        };
        main.postDelayed(autoCloseTask, delayMs);
    }

    private void cancelAutoClose() {
        if (autoCloseTask != null) {
            main.removeCallbacks(autoCloseTask);
            autoCloseTask = null;
        }
    }

    // ------------------------------------------------------------------ 停靠位置记忆 / 微微浮动
    private int dockYFor(int screenH) {
        int y = Math.round(screenH * DOCK_Y_FRAC);
        int minY = dp(44);
        int maxY = Math.max(minY, screenH - dp(120));
        return Math.max(minY, Math.min(y, maxY));
    }

    private static float clamp01(float v) {
        return Math.max(0f, Math.min(1f, v));
    }

    /** 取出上次关闭/停靠的位置，按当前屏幕与窗口尺寸还原；从没拖过就默认贴左边缘、约 22% 高度。 */
    private int[] resolveOverlayPos(int sw, int sh, int winW, int winH) {
        int maxX = Math.max(0, sw - winW);
        int maxY = Math.max(0, sh - winH);
        SharedPreferences sp = prefs();
        if (sp.getBoolean(K_POS_SET, false)) {
            float fx = clamp01(sp.getFloat(K_POS_FX, 0f));
            float fy = clamp01(sp.getFloat(K_POS_FY, DOCK_Y_FRAC));
            return new int[]{Math.round(fx * maxX), Math.round(fy * maxY)};
        }
        int y = Math.max(0, Math.min(dockYFor(sh), maxY));
        return new int[]{0, y};
    }

    /** 归一化保存浮窗位置（不是死坐标）：同品牌/跨设备、横竖屏切换都能按比例还原并 clamp 在屏幕内。 */
    private void saveOverlayPos(int x, int y, int sw, int sh, int winW, int winH) {
        int maxX = Math.max(0, sw - winW);
        int maxY = Math.max(0, sh - winH);
        float fx = maxX > 0 ? clamp01(x / (float) maxX) : 0f;
        float fy = maxY > 0 ? clamp01(y / (float) maxY) : 0f;
        prefs().edit().putBoolean(K_POS_SET, true)
                .putFloat(K_POS_FX, fx).putFloat(K_POS_FY, fy).apply();
    }

    private void redockSoon() {
        main.post(new Runnable() {
            @Override public void run() { redockForConfiguration(); }
        });
    }

    /** 横竖屏/屏幕尺寸变化：按上次停靠位置的比例重新落到新屏幕内（不再强行甩回左边缘）。 */
    private void redockForConfiguration() {
        final View v = overlayView;
        if (v == null || systemDragging) return;
        try {
            Rect b = wm.getCurrentWindowMetrics().getBounds();
            int sw = b.width();
            int sh = b.height();
            int w = Math.max(1, v.getWidth());
            int h = Math.max(1, v.getHeight());
            WindowManager.LayoutParams lp = (WindowManager.LayoutParams) v.getLayoutParams();
            if (lp != null) {
                int[] pos = resolveOverlayPos(sw, sh, w, h);
                lp.gravity = Gravity.TOP | Gravity.START;
                lp.x = pos[0];
                lp.y = pos[1];
                wm.updateViewLayout(v, lp);
                v.setTranslationX(0f);
                v.setTranslationY(0f);
                saveOverlayPos(pos[0], pos[1], sw, sh, w, h);
                Logs.d(TAG, "redock pos=" + pos[0] + "," + pos[1] + " screen=" + sw + "x" + sh);
            }
        } catch (Exception e) {
            Logs.once("DropFlash.java:redock", e);
        }
    }

    /** 微微浮动：3s 一个来回、4dp 幅度（ui-motion：只动 transform，不无限抢戏；用户明确要求保留）。 */
    private void startFloat(View img) {
        if (img == null) return;
        stopFloatAnim();
        img.animate().cancel();
        img.setTranslationY(0f);
        if (!animatorsEnabled()) return;
        try {
            floatAnim = ObjectAnimator.ofFloat(img, View.TRANSLATION_Y, 0f, -dp(FLOAT_LIFT_DP), 0f);
            floatAnim.setDuration(FLOAT_MS);
            floatAnim.setInterpolator(new AccelerateDecelerateInterpolator());
            floatAnim.setStartDelay(ENTER_MS);
            floatAnim.setRepeatCount(ObjectAnimator.INFINITE);
            floatAnim.start();
        } catch (Throwable t) {
            Logs.once("DropFlash.java:floatstart", t);
            floatAnim = null;
            img.setTranslationY(0f);
        }
    }

    /** 手指按下 / 开始拖拽时先停掉悬浮动画，并平滑归位（≤90ms），避免和手势打架。 */
    private void pauseFloat(View img) {
        stopFloatAnim();
        if (img == null) return;
        float cur = img.getTranslationY();
        img.animate().cancel();
        if (Math.abs(cur) < 0.5f || !animatorsEnabled()) {
            img.setTranslationY(0f);
            return;
        }
        img.animate().translationY(0f).setDuration(90)
                .setInterpolator(new AccelerateDecelerateInterpolator()).start();
    }

    private void stopFloatAnim() {
        if (floatAnim != null) {
            try { floatAnim.cancel(); } catch (Exception e) { Logs.once("DropFlash.java:floatcancel", e); }
            floatAnim = null;
        }
    }

    // ------------------------------------------------------------------ 手势：点击编辑 / 左右滑关闭 / 长按拿起拖进聊天输入框贴进对话框
    private void attachGestures(final View v, final ImageView img, final FlashItem it, final int screenW) {
        final FlashGesture g = new FlashGesture(v, img, it, screenW);
        overlayGesture = g;
        v.setOnTouchListener(g);
        // 0.3.203：恢复 0.3.191 的系统原生拖放（startDragAndDrop）作为拖进聊天输入框的主路径，
        // 不再切输入法、不弹键盘；OnDragListener 用来收 ACTION_DRAG_ENDED 判断微信/QQ 是否接收。
        v.setOnDragListener(g);
    }

    /** 没拿到 WRITE_SECURE_SETTINGS 时，引导用户去系统无障碍设置打开「余白 · 键盘语音」。 */
    private void openAccessibilitySettings() {
        try {
            Intent i = new Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            app.startActivity(i);
        } catch (Throwable t) {
            Logs.once("DropFlash.java:a11ysettings", t);
        }
    }

    /**
     * 把待投送图片放进系统剪贴板（只放一个 content:// 图片项，不带文字，避免聊天软件当成文字粘贴）。
     * 之后由粘贴中转输入法通过 InputConnection.performContextMenuAction(android.R.id.paste) 触发聊天软件自己的「粘贴」菜单动作；
     * 不再走系统 startDragAndDrop —— 微信自带拖放组件要拿原始文件路径，Android 13+ 无相册权限时会被拒，
     * 给了相册权限又会不经确认直接发出去，所以改成「剪贴板 + 输入框粘贴」这条路。
     *
     * 0.3.202：剪贴板里的 URI 不再直接用本应用保存在 MediaStore.Downloads 的 media URI ——
     * 微信没有照片/存储权限时读不了别的应用插入 Downloads 的行，即使收到粘贴指令也加载不出图片。
     * 这里改为把当前这张图片复制到 cacheDir/paste_share/clip.<ext>，用本应用只读 ContentProvider
     * 暴露 content://com.yohaku.launcher.dropfiles/clip.<ext>，并 grantUriPermission(READ) 给当前前台 App
     * 和常见聊天软件；对方无需任何存储权限即可读图。复制失败才退回原 MediaStore URI。
     */
    private boolean putImageOnClipboard(final FlashItem it) {
        Uri uri = it.savedUri;
        if (uri == null) return false;
        try {
            String mime = mimeOf(it.name);
            if (!mime.startsWith("image/") || mime.endsWith("/*")) mime = "image/png";
            Uri shareUri = stagePasteUri(it, mime);
            if (shareUri != null) uri = shareUri;
            ClipboardManager cm = (ClipboardManager) app.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null) return false;
            // 不再加 EXTRA_IS_SENSITIVE：Android 15/16 的 SystemUI 不会因此隐藏剪贴板浮窗，反而可能让个别聊天软件
            // 跳过敏感剪贴板的图片粘贴；浮窗改由无障碍点掉（见 VoiceImeAccessibilityService.dismissClipboardOverlayOnce）。
            ClipData clip = new ClipData(new ClipDescription("余白投送图片", new String[]{mime}),
                    new ClipData.Item(uri));
            cm.setPrimaryClip(clip);
            Logs.d(TAG, "clipboard set uri=" + uri + " mime=" + mime + " staged=" + (shareUri != null));
            return true;
        } catch (Throwable t) {
            Logs.w(TAG, "clipboard set fail: " + t);
            return false;
        }
    }

    /** 复制当前图片到 cacheDir/paste_share/clip.<ext>，构建 DropFileProvider URI 并临时授权给当前前台 App 与常见聊天软件。 */
    private Uri stagePasteUri(final FlashItem it, final String mime) {
        InputStream in = null;
        OutputStream out = null;
        try {
            if (it.file == null || !it.file.isFile()) return null;
            File dir = new File(app.getCacheDir(), DropFileProvider.DIR_NAME);
            if (!dir.exists() && !dir.mkdirs()) return null;
            File[] olds = dir.listFiles();
            if (olds != null) for (File f : olds) if (f != null && f.isFile()) deleteQuietly(f);
            String m = mime == null ? "" : mime.toLowerCase(Locale.ROOT);
            String ext = ".png";
            if (m.contains("jpeg") || m.contains("jpg")) ext = ".jpg";
            else if (m.contains("webp")) ext = ".webp";
            else if (m.contains("gif")) ext = ".gif";
            else if (m.contains("bmp")) ext = ".bmp";
            else if (m.contains("heic") || m.contains("heif")) ext = ".heic";
            else if (m.contains("avif")) ext = ".avif";
            File dst = new File(dir, "clip_" + System.currentTimeMillis() + ext);
            in = new FileInputStream(it.file);
            out = new FileOutputStream(dst);
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            out.flush();
            try { out.close(); } catch (Exception e) { Logs.once("DropFlash.java:stageout", e); }
            out = null;
            try { in.close(); } catch (Exception e) { Logs.once("DropFlash.java:stagein", e); }
            in = null;
            Uri uri = new Uri.Builder().scheme("content").authority(DropFileProvider.AUTHORITY)
                    .appendPath(dst.getName()).build();
            int granted = grantChatRead(uri);
            Logs.d(TAG, "paste uri staged=" + uri + " mime=" + mime + " size=" + dst.length()
                    + " granted=" + granted);
            return uri;
        } catch (Throwable t) {
            Logs.w(TAG, "stage paste uri fail: " + t);
            return null;
        } finally {
            if (out != null) try { out.close(); } catch (Exception e) { Logs.once("DropFlash.java:stageout2", e); }
            if (in != null) try { in.close(); } catch (Exception e) { Logs.once("DropFlash.java:stagein2", e); }
        }
    }

    /** 对当前前台 App 与常见聊天软件逐个 grantUriPermission(READ)，返回授权成功的包数。 */
    private int grantChatRead(Uri uri) {
        if (uri == null) return 0;
        java.util.LinkedHashSet<String> targets = new java.util.LinkedHashSet<>();
        String fg = VoiceImeAccessibilityService.foregroundPackage();
        if (fg != null && !fg.isEmpty()) targets.add(fg);
        targets.add("com.tencent.mm");          // 微信
        targets.add("com.tencent.mobileqq");    // QQ
        targets.add("com.tencent.qqlite");      // QQ 轻聊版
        targets.add("com.tencent.tim");         // TIM
        targets.add("com.tencent.wework");      // 企业微信
        targets.add("org.telegram.messenger");
        targets.add("org.telegram.plus");
        targets.add("com.whatsapp");
        targets.add("com.whatsapp.w4b");
        int granted = 0;
        for (String pkg : targets) {
            if (pkg == null || pkg.isEmpty() || app.getPackageName().equals(pkg)) continue;
            try {
                app.grantUriPermission(pkg, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                granted++;
            } catch (Throwable t) { Logs.once("DropFlash.java:granturi", t); }
        }
        return granted;
    }

    private final class FlashGesture implements View.OnTouchListener, View.OnDragListener {
        final View v;
        final ImageView img;
        final FlashItem it;
        final int screenW;
        final int touchSlop;
        final float velocityThreshold;
        float downX, downY;
        int widthAtDown;
        int grabDx, grabDy;
        int curScreenW, curScreenH;
        boolean pressed, dragging, longPressed, awaitingPaste;
        boolean moved, dragDecided, freeMoving, pasteCarry;
        boolean nativeDragActive;       // 已交给系统 startDragAndDrop，等待 ACTION_DRAG_ENDED
        boolean nativeDragHidSource;    // 本次系统拖放是否把源小窗隐身+NOT_TOUCHABLE（长按拿起不隐身，复刻 0.3.191；拖动中切拖放才隐身防挡落点）
        boolean permBlockedGesture;     // 0.3.207：微信缺「照片和视频」权限时本轮手势只提示不启动系统拖放，松手回弹（不走粘贴输入法）
        boolean lastMoveInInput;        // 0.3.211：上一次移动时手指是否已在聊天输入框内（只有「从外面移进来」才切原生拖放，避免抓起停靠在输入框上的小窗直接发送）
        int swipeCloseDir;              // -1=靠左只能往左滑关闭；+1=靠右只能往右滑关闭；0=在中间自由拖动
        int carryHomeX, carryHomeY;     // 长按粘贴拿起前的位置（粘贴失败/取消原路回弹）
        final Runnable longPressTask = new Runnable() {
            @Override public void run() { FlashGesture.this.onLongPress(); }
        };
        final Runnable nativeDragTimeoutTask = new Runnable() {
            @Override public void run() {
                if (!nativeDragActive) return;
                Logs.w(TAG, "native drag ended timeout, restore overlay");
                restoreAfterNativeDrag(false);
            }
        };

        FlashGesture(View v, ImageView img, FlashItem it, int screenW) {
            this.v = v;
            this.img = img;
            this.it = it;
            this.screenW = screenW;
            this.touchSlop = ViewConfiguration.get(app).getScaledTouchSlop();
            this.velocityThreshold = dp(600);
        }

        void cancel() {
            main.removeCallbacks(longPressTask);
            main.removeCallbacks(nativeDragTimeoutTask);
            nativeDragActive = false;
            nativeDragHidSource = false;
            permBlockedGesture = false;
            lastMoveInInput = false;
            pressed = false;
            dragging = false;
            longPressed = false;
            moved = false;
            dragDecided = false;
            freeMoving = false;
            pasteCarry = false;
            swipeCloseDir = 0;
            releaseVelocity();
        }

        /**
         * 长按约 0.28 秒：和普通拖动一样，把整扇小窗拿起来 1:1 跟手移动（可停在任意位置）。
         * 0.3.211：不再一长按就直接 startDragAndDrop —— 那会让小窗在微信聊天页任意位置松手都被
         * 微信整页的拖放监听当成图片收下并直接发送。现在只有手指真正「移进」聊天输入框那一小块时，
         * 才由 maybeStartNativeDragOnEnter() 切到系统原生拖放；在聊天记录/空白处拖动只是移动小窗。
         */
        private void onLongPress() {
            if (!pressed || dragging || longPressed || systemDragging || dragDecided || overlayView != v) return;
            longPressed = true;
            try { v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); }
            catch (Throwable t) { Logs.once("DropFlash.java:haptic", t); }
            enterWindowMove(false, downX, downY);
            Logs.d(TAG, "long-press -> window move (native drag only on entering input box)");
        }

        /** 粘贴拿起的准备：无障碍服务在、图片已存好；不满足就提示并取消本次拿起。 */
        private boolean prepareCarry() {
            if (!VoiceImeAccessibilityService.isConnected()) {
                boolean wrote = VoiceImeBridge.ensureServiceEnabled(app);
                if (!wrote) {
                    Toast.makeText(app, "拖进输入框粘贴：请先在 设置 → 无障碍 打开「余白 · 键盘语音」", Toast.LENGTH_LONG).show();
                    openAccessibilitySettings();
                    return false;
                }
                // 已把无障碍开关写进系统设置，服务通常几百毫秒内连上；继续拿起，松手时会再检查一次
            }
            if (it.savedUri == null) {
                Toast.makeText(app, "图片还没保存好，稍后再拖", Toast.LENGTH_SHORT).show();
                return false;
            }
            return true;
        }

        /**
         * 进入整窗跟手模式（改悬浮窗 x/y，1:1 跟手，clamp 在屏幕内）：
         *   paste=true ：长按挑起的「拖去聊天输入框粘贴」；
         *   paste=false：普通拖动窗口，松手就停在当前位置（可随意停靠到屏幕任意位置）。
         */
        private void enterWindowMove(boolean paste, float rawX, float rawY) {
            pasteCarry = paste;
            freeMoving = !paste;
            systemDragging = true;
            cancelAutoClose();
            if (paste) {
                try { v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); }
                catch (Throwable t) { Logs.once("DropFlash.java:haptic", t); }
            }
            releaseVelocity();
            pauseFloat(img);
            v.animate().cancel();
            v.setTranslationX(0f);
            v.setTranslationY(0f);
            v.setRotation(0f);
            v.setAlpha(1f);
            try {
                Rect b = wm.getCurrentWindowMetrics().getBounds();
                curScreenW = b.width();
                curScreenH = b.height();
            } catch (Throwable t) {
                curScreenW = screenW;
                curScreenH = Math.max(screenW, 1920);
            }
            WindowManager.LayoutParams lp = (WindowManager.LayoutParams) v.getLayoutParams();
            if (lp != null) {
                grabDx = Math.round(rawX) - lp.x;
                grabDy = Math.round(rawY) - lp.y;
                carryHomeX = lp.x;
                carryHomeY = lp.y;
            }
            if (animatorsEnabled()) {
                v.animate().scaleX(1.05f).scaleY(1.05f).setDuration(110).start();
            } else {
                v.setScaleX(1.05f);
                v.setScaleY(1.05f);
            }
            Logs.d(TAG, (paste ? "long-press pickup -> paste carry" : "drag move -> free dock")
                    + " lp=" + (lp == null ? "null" : (lp.x + "," + lp.y))
                    + " at=" + rawX + "," + rawY + " grab=" + grabDx + "," + grabDy);
            if (!paste) moveCarry(rawX, rawY);
        }

        /** 拿起后小窗整扇跟手：直接改悬浮窗屏幕坐标，clamp 在屏幕内。 */
        private void moveCarry(float rawX, float rawY) {
            try {
                WindowManager.LayoutParams lp = (WindowManager.LayoutParams) v.getLayoutParams();
                if (lp == null) return;
                int w = Math.max(1, v.getWidth());
                int h = Math.max(1, v.getHeight());
                int nx = Math.round(rawX) - grabDx;
                int ny = Math.round(rawY) - grabDy;
                nx = Math.max(0, Math.min(nx, Math.max(0, curScreenW - w)));
                ny = Math.max(0, Math.min(ny, Math.max(0, curScreenH - h)));
                if (nx != lp.x || ny != lp.y) {
                    lp.x = nx;
                    lp.y = ny;
                    wm.updateViewLayout(v, lp);
                }
            } catch (Exception e) {
                Logs.once("DropFlash.java:movewin", e);
            }
        }

        /** 手指位置是否真的落在聊天输入框那一小块（微信/QQ 用精确的底部/键盘上方输入条区域，其它 App 走 EditText 节点）。 */
        private boolean isInputDropPoint(final float rawX, final float rawY) {
            int hNow = curScreenH > 0 ? curScreenH : screenHNow();
            if (rawY < hNow * 0.40f) return false;
            try {
                return VoiceImeAccessibilityService.isPasteDropTarget(Math.round(rawX), Math.round(rawY), hNow);
            } catch (Throwable t) {
                Logs.w(TAG, "native drag target check fail: " + t);
                return false;
            }
        }

        /**
         * 0.3.211：只有手指「从输入框外移进输入框内」的那一下才切系统原生拖放。
         * 如果小窗本身停靠在输入框位置、用户只是抓起它挪位置（按下时就在输入框内），不会触发发送；
         * 移出去再移进来才会触发。松手即停靠/发送由系统拖放结果决定，随便拖动不会再直接发图。
         */
        private boolean maybeStartNativeDragOnEnter(final float rawX, final float rawY) {
            if (nativeDragActive || permBlockedGesture) return false;
            boolean inZone = isInputDropPoint(rawX, rawY);
            boolean entered = inZone && !lastMoveInInput;
            lastMoveInInput = inZone;
            if (!entered) return false;
            return maybeStartNativeDrag(rawX, rawY);
        }

        /**
         * 0.3.203：拖到聊天输入区时，把当前图片交给 Android 系统原生拖放（startDragAndDrop），
         * 由微信 / QQ 自己的 OnDragListener 接收并弹出它自己的发送预览/发送处理。
         * 全程不写剪贴板、不切输入法、不弹键盘，也不会有系统剪贴板浮窗。
         * 拖影由 DragShadowBuilder 画当前小窗同款图片；源小窗立即透明且 NOT_TOUCHABLE，避免挡住聊天软件收 drop。
         */
        private boolean maybeStartNativeDrag(final float rawX, final float rawY) {
            if (nativeDragActive || it == null) return false;
            final int fx = Math.round(rawX);
            final int fy = Math.round(rawY);
            int hNow = curScreenH > 0 ? curScreenH : screenHNow();
            if (rawY < hNow * 0.40f) return false;
            boolean hit;
            try { hit = VoiceImeAccessibilityService.isPasteDropTarget(fx, fy, hNow); }
            catch (Throwable t) { Logs.w(TAG, "native drag target check fail: " + t); return false; }
            if (!hit) return false;
            if (isWeChatMediaPermMissing()) {
                if (!permBlockedGesture) {
                    permBlockedGesture = true;
                    DropDiag.log(app, TAG, "drag-in blocked: wechat missing READ_MEDIA_IMAGES at " + fx + "," + fy);
                    showWeChatPermissionGuide();
                }
                return false;
            }
            return startNativeShareDrag(fx, fy);
        }

        /** 0.3.207：微信在 Android 13+ 的原生拖放需要 READ_MEDIA_IMAGES（实际按原始文件路径解码）；缺权限时提前拦下。 */
        private boolean isWeChatMediaPermMissing() {
            try {
                String pkg = VoiceImeAccessibilityService.foregroundPackage();
                if (!"com.tencent.mm".equals(pkg)) return false;
                PackageManager pm = app.getPackageManager();
                if (android.os.Build.VERSION.SDK_INT >= 33) {
                    if (pm.checkPermission("android.permission.READ_MEDIA_IMAGES", pkg) == PackageManager.PERMISSION_GRANTED) return false;
                }
                if (pm.checkPermission("android.permission.READ_EXTERNAL_STORAGE", pkg) == PackageManager.PERMISSION_GRANTED) return false;
                return true;
            } catch (Throwable t) {
                return false;
            }
        }

        private void showWeChatPermissionGuide() {
            Toast.makeText(app,
                    "微信需开启「照片和视频」权限才能接收拖入的图片，正在打开微信权限设置",
                    Toast.LENGTH_LONG).show();
            try {
                Intent i = new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:com.tencent.mm"));
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                app.startActivity(i);
            } catch (Throwable t) {
                Logs.once("DropFlash.java:wxpermset", t);
            }
        }

        /** 开始系统拖放（不判断落点，长按拿起时直接调用；也可由 maybeStartNativeDrag 在拖入输入区时调用）。 */
        private boolean startNativeShareDrag(final int fx, final int fy) {
            if (nativeDragActive) return true;
            if (it == null || it.file == null || !it.file.isFile()) {
                Logs.w(TAG, "native drag skip: no local file");
                DropDiag.log(app, TAG, "native drag skip: no local file");
                return false;
            }
            String mime = mimeOf(it.name);
            if (!mime.startsWith("image/") || mime.endsWith("/*")) mime = "image/png";
            // 0.3.206：回到 0.3.191 实测能把图片真正送进微信群的做法——系统拖放直接带 MediaStore Downloads 的 savedUri，
            // 而不是自建 FileProvider 的 content URI（微信自带拖放组件只认自己的 MediaStore 读图链路；换成 FileProvider
            // 时它会吞掉 drop 返回已接收，但预览不出现、小窗直接消失）。MediaStore URI 的读权限由系统按
            // DRAG_FLAG_GLOBAL_URI_READ 临时授给接收方；这里再显式 grant 一次做双保险。只有 savedUri 缺失才退回缓存中转 URI。
            Uri uri = it.savedUri;
            boolean staged = false;
            if (uri == null) {
                uri = stagePasteUri(it, mime);
                staged = true;
            }
            if (uri == null) {
                Logs.w(TAG, "native drag skip: no uri");
                DropDiag.log(app, TAG, "native drag skip: no uri");
                return false;
            }
            int granted = grantChatRead(uri);
            boolean hideSource = systemDragging;   // 长按拿起时小窗留在停靠位不隐身（复刻 0.3.191）；拖动中切拖放才隐身让出落点
            nativeDragActive = true;
            boolean ok = false;
            try {
                ClipData clip = new ClipData(new ClipDescription("余白投送图片", new String[]{mime}),
                        new ClipData.Item(uri));
                View.DragShadowBuilder shadow = new View.DragShadowBuilder(v);
                // DRAG_FLAG_GLOBAL：可跨应用窗口；DRAG_FLAG_GLOBAL_URI_READ：把 content URI 读权限随拖放临时授给接收方
                ok = v.startDragAndDrop(clip, shadow, null,
                        View.DRAG_FLAG_GLOBAL | View.DRAG_FLAG_GLOBAL_URI_READ);
            } catch (Throwable t) {
                Logs.w(TAG, "native drag start fail: " + t);
                DropDiag.log(app, TAG, "native drag start EX " + t);
            }
            String startMsg = "native share drag start ok=" + ok + " at=" + fx + "," + fy
                    + " pkg=" + VoiceImeAccessibilityService.foregroundPackage()
                    + " uri=" + uri + " source=" + (staged ? "staged" : "media") + " mime=" + mime
                    + " granted=" + granted + " hide=" + hideSource;
            Logs.d(TAG, startMsg);
            DropDiag.log(app, TAG, startMsg);
            if (!ok) {
                nativeDragActive = false;
                return false;
            }
            pasteCarry = false;
            freeMoving = false;
            longPressed = false;
            dragging = false;
            pressed = false;
            moved = false;
            dragDecided = false;
            awaitingPaste = true;   // 拖放期间视作忙：不自动关闭、不替换成新图
            cancelAutoClose();
            main.removeCallbacks(longPressTask);
            releaseVelocity();
            if (hideSource) {
                // 源小窗透明并临时不可触摸：视觉上只剩系统拖影在手指下跟手；触摸命中让给下面微信/QQ 的聊天窗口
                setOverlayTouchable(v, false);
                v.setAlpha(0f);
                nativeDragHidSource = true;
            } else {
                nativeDragHidSource = false;
            }
            // 兜底：极少数 ROM 不回调 ACTION_DRAG_ENDED 时，超时恢复小窗，避免永久隐身卡住
            main.removeCallbacks(nativeDragTimeoutTask);
            main.postDelayed(nativeDragTimeoutTask, 9000L);
            return true;
        }

        /** 系统拖放结束（成功/取消/超时）：成功则收窗；未接收则恢复小窗并原路回到拖动前位置。 */
        private void restoreAfterNativeDrag(boolean accepted) {
            main.removeCallbacks(nativeDragTimeoutTask);
            boolean was = nativeDragActive;
            boolean hid = nativeDragHidSource;
            nativeDragActive = false;
            nativeDragHidSource = false;
            permBlockedGesture = false;
            lastMoveInInput = false;
            awaitingPaste = false;
            systemDragging = false;
            pressed = false;
            dragging = false;
            longPressed = false;
            moved = false;
            dragDecided = false;
            freeMoving = false;
            pasteCarry = false;
            releaseVelocity();
            if (overlayView != v) return;
            if (accepted) {
                Logs.d(TAG, "native drag accepted -> dismiss overlay");
                DropDiag.log(app, TAG, "native drag accepted -> dismiss overlay");
                removeOverlayView(v, it);
                return;
            }
            String msg = "native drag not accepted (was=" + was + " hid=" + hid + ") -> snap back";
            Logs.d(TAG, msg);
            DropDiag.log(app, TAG, msg);
            if (hid) setOverlayTouchable(v, true);
            v.animate().cancel();
            v.setAlpha(1f);
            v.setScaleX(1f);
            v.setScaleY(1f);
            v.setTranslationX(0f);
            v.setTranslationY(0f);
            v.setRotation(0f);
            snapBackToDock();
        }

        @Override public boolean onDrag(View view, DragEvent event) {
            int action = event == null ? -1 : event.getAction();
            if (action == DragEvent.ACTION_DRAG_STARTED) {
                if (nativeDragActive) {
                    Logs.d(TAG, "native drag started event");
                    return true;   // 只有返回 true 才能收到后面的 ACTION_DRAG_ENDED
                }
                return false;      // 别的应用拖东西经过小窗：不拦截
            }
            if (action == DragEvent.ACTION_DRAG_ENDED) {
                if (!nativeDragActive) return false;
                boolean result = false;
                try { result = event.getResult(); } catch (Throwable t) { Logs.once("DropFlash.java:dragres", t); }
                Logs.d(TAG, "native drag ended result=" + result
                        + " pkg=" + VoiceImeAccessibilityService.foregroundPackage());
                DropDiag.log(app, TAG, "native drag ended result=" + result
                        + " pkg=" + VoiceImeAccessibilityService.foregroundPackage());
                restoreAfterNativeDrag(result);
                return true;
            }
            // ACTION_DRAG_LOCATION / ACTION_DROP：不接自己的拖放；源窗已 NOT_TOUCHABLE，正常不会走到这里
            return false;
        }

        private void finishCarry(final float rawX, final float rawY) {
            pasteCarry = false;
            freeMoving = false;
            Logs.d(TAG, "paste carry released at " + rawX + "," + rawY
                    + " a11y=" + VoiceImeAccessibilityService.isConnected());
            systemDragging = false;
            longPressed = false;
            dragging = false;
            pressed = false;
            moved = false;
            dragDecided = false;
            awaitingPaste = true;
            cancelAutoClose();
            final int fx = Math.round(rawX);
            final int fy = Math.round(rawY);
            int hNow = curScreenH > 0 ? curScreenH : screenHNow();
            // 只对屏幕下方聊天输入区（底部约 45%）尝试粘贴；拖到上半屏/空白处松手 → 原路弹回，不误点屏幕内容
            if (rawY < hNow * 0.55f) {
                awaitingPaste = false;
                snapBackToDock();
                Toast.makeText(app, "拖到下方微信 / QQ 输入框上再松手", Toast.LENGTH_SHORT).show();
                return;
            }
            boolean a11y = VoiceImeAccessibilityService.isConnected() || VoiceImeBridge.ensureServiceEnabled(app);
            if (!a11y || !VoiceImeAccessibilityService.isConnected() || it.savedUri == null) {
                awaitingPaste = false;
                snapBackToDock();
                if (!VoiceImeAccessibilityService.isConnected()) {
                    if (!a11y) {
                        Toast.makeText(app, "拖进输入框粘贴：请先在 设置 → 无障碍 打开「余白 · 键盘语音」", Toast.LENGTH_LONG).show();
                        openAccessibilitySettings();
                    } else {
                        Toast.makeText(app, "无障碍服务正在启动，请再拖一次", Toast.LENGTH_SHORT).show();
                    }
                } else {
                    Toast.makeText(app, "图片还没保存好，稍后再拖", Toast.LENGTH_SHORT).show();
                }
                return;
            }
            // 注意：0.3.201 起剪贴板不在松手瞬间写，而是在小窗变 not-touchable 且轻点完输入框之后才由 PasteImeService 回调写入，
            // 避免系统剪贴板预览浮窗先弹出来挡住点击/抢焦点。
            // 松手后小窗先变半透明「递出中」（约 0.8s），并临时设成不拦截触摸：
            // 接下来的无障碍轻点（把输入框切到编辑态）必须落到下面的聊天软件上，不能点回小窗自己！
            startPasteDelivery(fx, fy, "carry");
        }

        /**
         * 0.3.199 恢复「直接拖进微信/QQ 输入框松手就粘贴」：
         * 0.3.197 起普通拖动只做自由停靠，松手从不尝试粘贴，导致不先长按 280ms 的正常拖拽失效。
         * 现在松手时先判断落点是不是输入框（聊天软件输入区 / 通用 App 的 EditText 节点），
         * 是 → 走粘贴递送；不是 → 照旧自由停靠 + 记忆位置。靠边朝外侧滑动关闭不受影响。
         */
        private boolean tryQuickDropPaste(float rawX, float rawY) {
            final int fx = Math.round(rawX);
            final int fy = Math.round(rawY);
            int hNow = curScreenH > 0 ? curScreenH : screenHNow();
            if (rawY < hNow * 0.40f) return false;   // 聊天输入区不会在屏幕上方 40% 内，快速排除
            boolean hit;
            try { hit = VoiceImeAccessibilityService.isPasteDropTarget(fx, fy, hNow); }
            catch (Throwable t) { Logs.w(TAG, "quick drop target check fail: " + t); return false; }
            if (!hit) return false;
            Logs.d(TAG, "quick drag dropped on input at " + fx + "," + fy
                    + " pkg=" + VoiceImeAccessibilityService.foregroundPackage()
                    + " a11y=" + VoiceImeAccessibilityService.isConnected());
            pasteCarry = false;
            freeMoving = false;
            longPressed = false;
            dragging = false;
            pressed = false;
            moved = false;
            dragDecided = false;
            systemDragging = false;
            awaitingPaste = true;
            cancelAutoClose();
            if (it.savedUri == null) {
                awaitingPaste = false;
                snapBackToDock();
                Toast.makeText(app, "图片还没保存好，稍后再拖", Toast.LENGTH_SHORT).show();
                return true;
            }
            startPasteDelivery(fx, fy, "quick");
            return true;
        }

        /** 粘贴递送（长按拿起松手 / 直接拖到输入框松手 共用）：半透明递出 + 临时不拦截触摸 → 轻点聚焦 → 粘贴 → 收窗。 */
        private void startPasteDelivery(final int fx, final int fy, final String from) {
            v.animate().cancel();
            if (animatorsEnabled()) {
                v.animate().alpha(0.35f).setDuration(120).start();
            } else {
                v.setAlpha(0.35f);
            }
            setOverlayTouchable(v, false);
            Logs.d(TAG, from + " -> paste flow at " + fx + "," + fy);
            PasteImeService.pasteAt(app, fx, fy, new PasteImeService.PrePaste() {
                @Override public boolean prepare() { return putImageOnClipboard(it); }
            }, new PasteImeService.Callback() {
                @Override public void onDone(final boolean ok) {
                    awaitingPaste = false;
                    Logs.d(TAG, from + " paste ime ok=" + ok);
                    if (overlayView != v) return;   // 等待期间被滑掉 / 清空
                    if (ok) {
                        Toast.makeText(app, "已粘贴进输入框，点发送就行", Toast.LENGTH_SHORT).show();
                        removeOverlayView(v, it);
                        return;
                    }
                    // IME 中转没走通（没授 WRITE_SECURE_SETTINGS / 系统限制等）：退回无障碍节点 ACTION_PASTE（通用 App 可用）
                    boolean fb = false;
                    try { fb = VoiceImeAccessibilityService.pasteClipboardAt(fx, fy); }
                    catch (Throwable t) { Logs.w(TAG, from + " paste fallback fail: " + t); }
                    Logs.d(TAG, from + " paste fallback ok=" + fb);
                    if (fb) {
                        Toast.makeText(app, "已粘贴进输入框，点发送就行", Toast.LENGTH_SHORT).show();
                        removeOverlayView(v, it);
                        return;
                    }
                    setOverlayTouchable(v, true);
                    v.animate().cancel();
                    v.setAlpha(1f);
                    snapBackToDock();
                    Toast.makeText(app, "没拖到输入框：对准微信 / QQ 的输入框再松手", Toast.LENGTH_SHORT).show();
                }
            });
        }

        /** 普通拖动窗口松手：停在松手位置（靠近左右边缘 24dp 内顺手吸齐边缘），并记忆为下次显示的位置。 */
        private void finishFreeMove() {
            freeMoving = false;
            pasteCarry = false;
            longPressed = false;
            dragging = false;
            pressed = false;
            moved = false;
            dragDecided = false;
            systemDragging = false;
            v.animate().cancel();
            WindowManager.LayoutParams lp = (WindowManager.LayoutParams) v.getLayoutParams();
            if (lp == null) {
                v.setTranslationX(0f);
                v.setTranslationY(0f);
                v.setRotation(0f);
                v.setAlpha(1f);
                v.setScaleX(1f);
                v.setScaleY(1f);
                if (overlayView == v) {
                    startFloat(img);
                    armAutoClose(AUTO_CLOSE_MS);
                }
                return;
            }
            int sw = curScreenW > 0 ? curScreenW : screenW;
            int sh = curScreenH > 0 ? curScreenH : screenHNow();
            int w = Math.max(1, v.getWidth());
            int h = Math.max(1, v.getHeight());
            int maxX = Math.max(0, sw - w);
            int maxY = Math.max(0, sh - h);
            int oldX = lp.x;
            int oldY = lp.y;
            int nx = Math.max(0, Math.min(oldX, maxX));
            int ny = Math.max(0, Math.min(oldY, maxY));
            int edgeSnap = dp(24);
            if (nx <= edgeSnap) nx = 0;
            else if (nx >= maxX - edgeSnap) nx = maxX;
            if (nx != lp.x || ny != lp.y) {
                lp.gravity = Gravity.TOP | Gravity.START;
                lp.x = nx;
                lp.y = ny;
                try { wm.updateViewLayout(v, lp); }
                catch (Exception e) { Logs.once("DropFlash.java:freemove", e); }
            }
            saveOverlayPos(nx, ny, sw, sh, w, h);
            v.setTranslationX(oldX - nx);
            v.setTranslationY(oldY - ny);
            v.setRotation(0f);
            v.setAlpha(1f);
            if (animatorsEnabled() && (oldX != nx || oldY != ny)) {
                // 靠边吸附时 220ms 轻回弹（只动 transform），其余位置直接定格
                v.animate().translationX(0f).translationY(0f).scaleX(1f).scaleY(1f)
                        .setDuration(SPRING_MS).setInterpolator(new OvershootInterpolator(0.25f))
                        .withEndAction(new Runnable() {
                            @Override public void run() {
                                if (overlayView == v && !pressed && !systemDragging) startFloat(img);
                            }
                        }).start();
            } else {
                v.setTranslationX(0f);
                v.setTranslationY(0f);
                if (animatorsEnabled()) {
                    v.animate().scaleX(1f).scaleY(1f).setDuration(120).start();
                } else {
                    v.setScaleX(1f);
                    v.setScaleY(1f);
                }
                if (overlayView == v && !systemDragging) startFloat(img);
            }
            Logs.d(TAG, "free move settled at " + nx + "," + ny + " screen=" + sw + "x" + sh);
            if (overlayView == v) {
                armAutoClose(AUTO_CLOSE_MS);
                advanceToQueuedIfIdle();   // 拖动期间新到的图不丢：松手空闲后立刻替换显示最新这张
            }
        }

        /** 递出粘贴期间把悬浮窗临时变成「不拦截触摸」，让无障碍轻点落到下面的聊天软件输入框上。 */
        private void setOverlayTouchable(View view, boolean touchable) {
            try {
                WindowManager.LayoutParams lp = (WindowManager.LayoutParams) view.getLayoutParams();
                if (lp == null) return;
                if (touchable) lp.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
                else lp.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
                wm.updateViewLayout(view, lp);
            } catch (Exception e) {
                Logs.once("DropFlash.java:touchable", e);
            }
        }

        /** 粘贴没命中输入框 / 中途取消：把整扇悬浮窗从当前位置弹回拿起前的停靠位，再恢复微微浮动。 */
        void snapBackToDock() {
            v.animate().cancel();
            WindowManager.LayoutParams lp = (WindowManager.LayoutParams) v.getLayoutParams();
            int oldX = lp == null ? 0 : lp.x;
            int oldY = lp == null ? 0 : lp.y;
            int sw = curScreenW > 0 ? curScreenW : screenW;
            int sh = curScreenH > 0 ? curScreenH : screenHNow();
            int w = Math.max(1, v.getWidth());
            int h = Math.max(1, v.getHeight());
            int maxX = Math.max(0, sw - w);
            int maxY = Math.max(0, sh - h);
            int targetX = Math.max(0, Math.min(carryHomeX, maxX));
            int targetY = Math.max(0, Math.min(carryHomeY, maxY));
            if (lp != null) {
                lp.gravity = Gravity.TOP | Gravity.START;
                lp.x = targetX;
                lp.y = targetY;
                try { wm.updateViewLayout(v, lp); }
                catch (Exception e) { Logs.once("DropFlash.java:snapdock", e); }
            }
            v.setTranslationX(oldX - targetX);
            v.setTranslationY(oldY - targetY);
            v.setRotation(0f);
            v.setAlpha(1f);
            v.setScaleX(1f);
            v.setScaleY(1f);
            if (animatorsEnabled() && (oldX != targetX || oldY != targetY)) {
                v.animate().translationX(0f).translationY(0f).setDuration(SPRING_MS)
                        .setInterpolator(new OvershootInterpolator(0.3f))
                        .withEndAction(new Runnable() {
                            @Override public void run() {
                                if (overlayView == v && !pressed && !systemDragging) startFloat(img);
                            }
                        }).start();
            } else {
                v.setTranslationX(0f);
                v.setTranslationY(0f);
                if (overlayView == v && !systemDragging) startFloat(img);
            }
            // 弹回停靠位后重新按「5 分钟无操作」计时
            if (overlayView == v) {
                armAutoClose(AUTO_CLOSE_MS);
                advanceToQueuedIfIdle();   // 长按粘贴期间新到的图不丢：粘贴结束回到停靠后立刻显示最新这批
            }
        }

        int screenHNow() {
            try {
                Rect b = wm.getCurrentWindowMetrics().getBounds();
                return b.height();
            } catch (Throwable t) {
                return 1920;
            }
        }

        @Override public boolean onTouch(View view, MotionEvent ev) {
            int a = ev.getActionMasked();
            switch (a) {
                case MotionEvent.ACTION_DOWN:
                    if (nativeDragActive || awaitingPaste) return true;   // 系统拖放/递出粘贴中，等结果
                    cancelAutoClose();                // 有操作就重新按 5 分钟计时
                    pressed = true;
                    dragging = false;
                    longPressed = false;
                    moved = false;
                    dragDecided = false;
                    freeMoving = false;
                    pasteCarry = false;
                    permBlockedGesture = false;
                    downX = ev.getRawX();
                    downY = ev.getRawY();
                    widthAtDown = Math.max(1, v.getWidth());
                    try {
                        Rect rb = wm.getCurrentWindowMetrics().getBounds();
                        curScreenW = rb.width();
                        curScreenH = rb.height();
                    } catch (Throwable t) {
                        curScreenW = screenW;
                        curScreenH = Math.max(screenW, 1920);
                    }
                    // 记录按下时手指在不在输入框内：在里面抓起小窗只允许移动，必须先移出再移进才会切原生拖放
                    lastMoveInInput = isInputDropPoint(downX, downY);
                    WindowManager.LayoutParams dlp = (WindowManager.LayoutParams) v.getLayoutParams();
                    if (dlp != null) {
                        carryHomeX = dlp.x;
                        carryHomeY = dlp.y;
                        int maxX = Math.max(0, curScreenW - widthAtDown);
                        int edge = dp(28);
                        // 只有真的停在/贴在屏幕边缘时，才只允许「朝靠边的那一侧」滑动关闭；
                        // 反方向 = 普通拖动窗口；停在屏幕中间时两边都是普通拖动。
                        if (dlp.x <= edge) swipeCloseDir = -1;
                        else if (dlp.x >= maxX - edge) swipeCloseDir = 1;
                        else swipeCloseDir = 0;
                    } else {
                        swipeCloseDir = 0;
                    }
                    if (vt == null) vt = VelocityTracker.obtain();
                    else vt.clear();
                    vt.addMovement(ev);
                    main.removeCallbacks(longPressTask);
                    main.postDelayed(longPressTask, LONG_PRESS_MS);
                    pauseFloat(img);
                    // 按下反馈：缩到 0.97；若上一次回弹/进场还在半路，先归位
                    v.animate().cancel();
                    v.setTranslationX(0f);
                    v.setTranslationY(0f);
                    v.setRotation(0f);
                    v.setAlpha(1f);
                    if (animatorsEnabled()) {
                        v.animate().scaleX(0.97f).scaleY(0.97f).setDuration(PRESS_MS).start();
                    } else {
                        v.setScaleX(0.97f);
                        v.setScaleY(0.97f);
                    }
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    if (nativeDragActive) return true;
                    if (!pressed) return true;
                    if (systemDragging) {
                        moveCarry(ev.getRawX(), ev.getRawY());
                        // 只有从输入框外移进输入框内才切系统原生拖放；在聊天记录/空白处拖动只移动小窗，绝不发送
                        if (maybeStartNativeDragOnEnter(ev.getRawX(), ev.getRawY())) return true;
                        return true;
                    }
                    if (vt != null) vt.addMovement(ev);
                    if (longPressed) return true;
                    float dx = ev.getRawX() - downX;
                    float dy = ev.getRawY() - downY;
                    float adx = Math.abs(dx);
                    float ady = Math.abs(dy);
                    float dist = (float) Math.hypot(dx, dy);
                    if (!moved && dist > touchSlop) moved = true;
                    if (!moved) return true;              // 还在点击抖动范围内
                    if (!dragDecided) {
                        dragDecided = true;
                        main.removeCallbacks(longPressTask);
                        boolean horizontal = adx >= ady * 0.75f;
                        int dir = dx > 0 ? 1 : -1;
                        if (horizontal && swipeCloseDir != 0 && dir == swipeCloseDir) {
                            // 靠左时往左滑 / 靠右时往右滑：朝靠边一侧滑动 = 关闭
                            dragging = true;
                            v.animate().cancel();
                            v.setScaleX(1f);
                            v.setScaleY(1f);
                        } else {
                            // 另一方向 / 屏幕中间 / 竖向斜下：普通拖动窗口，1:1 跟手并可停在任意位置
                            enterWindowMove(false, ev.getRawX(), ev.getRawY());
                            maybeStartNativeDragOnEnter(ev.getRawX(), ev.getRawY());
                            return true;
                        }
                    }
                    if (dragging) {
                        // 跟手 1:1：横向位移 + 轻微旋转/下压，越拖越透明
                        v.setTranslationX(dx);
                        v.setTranslationY(dy * 0.16f);
                        v.setRotation(dx / widthAtDown * 5f);
                        float fade = Math.min(0.45f, Math.abs(dx) / (screenW * 0.85f));
                        v.setAlpha(1f - fade);
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP: {
                    main.removeCallbacks(longPressTask);
                    if (nativeDragActive) return true;   // 已交给系统拖放，等 ACTION_DRAG_ENDED，不再按普通松手处理
                    pressed = false;
                    if (awaitingPaste) return true;
                    if (permBlockedGesture) {
                        permBlockedGesture = false;
                        if (systemDragging) {
                            systemDragging = false;
                            freeMoving = false;
                            pasteCarry = false;
                            longPressed = false;
                            dragging = false;
                            moved = false;
                            dragDecided = false;
                            snapBackToDock();
                        } else {
                            v.animate().cancel();
                            v.setScaleX(1f);
                            v.setScaleY(1f);
                            startFloat(img);
                            armAutoClose(AUTO_CLOSE_MS);
                        }
                        return true;
                    }
                    if (systemDragging) {
                        if (pasteCarry) finishCarry(ev.getRawX(), ev.getRawY());
                        else finishFreeMove();   // 0.3.211：普通拖动松手只停靠，不再走旧剪贴板/输入法粘贴兜底
                        return true;
                    }
                    if (longPressed) {
                        longPressed = false;
                        snapBackToDock();
                        return true;
                    }
                    float vx = 0f;
                    if (vt != null) {
                        vt.addMovement(ev);
                        vt.computeCurrentVelocity(1000);
                        vx = vt.getXVelocity();
                        releaseVelocity();
                    }
                    float dx = ev.getRawX() - downX;
                    float dy = ev.getRawY() - downY;
                    float adx = Math.abs(dx);
                    float dist = (float) Math.hypot(dx, dy);
                    boolean wasDrag = dragging;
                    boolean wasMoved = moved || dragDecided || dist > touchSlop;
                    dragging = false;
                    moved = false;
                    dragDecided = false;
                    if (wasDrag) {
                        int distThreshold = Math.max(dp(44), Math.round(widthAtDown * 0.28f));
                        if (adx > distThreshold || Math.abs(vx) > velocityThreshold) {
                            stopFloatAnim();
                            int closeDir = swipeCloseDir != 0 ? swipeCloseDir : (dx >= 0 ? 1 : -1);
                            flingOut(v, it, closeDir, screenW);
                        } else {
                            springBack(v);
                            startFloat(img);
                            armAutoClose(AUTO_CLOSE_MS);
                        }
                    } else if (wasMoved) {
                        // 拖过但没进横向关闭/拿起（例如无障碍没开）：只回弹，绝不识别成点击进编辑器
                        if (animatorsEnabled()) {
                            v.animate().scaleX(1f).scaleY(1f).setDuration(120).start();
                        } else {
                            v.setScaleX(1f);
                            v.setScaleY(1f);
                        }
                        startFloat(img);
                        armAutoClose(AUTO_CLOSE_MS);
                    } else {
                        if (animatorsEnabled()) {
                            v.animate().scaleX(1f).scaleY(1f).setDuration(120).start();
                        } else {
                            v.setScaleX(1f);
                            v.setScaleY(1f);
                        }
                        // 只有真正没怎么移动的点按才进入系统自带的图片编辑界面
                        openEditor(it);
                    }
                    return true;
                }
                case MotionEvent.ACTION_CANCEL: {
                    main.removeCallbacks(longPressTask);
                    if (nativeDragActive) return true;   // 系统拖放会发 CANCEL，但真正的结束看 ACTION_DRAG_ENDED
                    pressed = false;
                    releaseVelocity();
                    if (permBlockedGesture) {
                        boolean wasSys = systemDragging;
                        permBlockedGesture = false;
                        systemDragging = false;
                        freeMoving = false;
                        pasteCarry = false;
                        longPressed = false;
                        dragging = false;
                        moved = false;
                        dragDecided = false;
                        if (wasSys) snapBackToDock();
                        else {
                            v.animate().cancel();
                            v.setScaleX(1f);
                            v.setScaleY(1f);
                            if (overlayView == v) { startFloat(img); armAutoClose(AUTO_CLOSE_MS); }
                        }
                        return true;
                    }
                    if (systemDragging) {
                        boolean wasPaste = pasteCarry;
                        systemDragging = false;
                        longPressed = false;
                        dragging = false;
                        moved = false;
                        dragDecided = false;
                        pasteCarry = false;
                        freeMoving = false;
                        if (wasPaste) snapBackToDock();
                        else finishFreeMove();
                        return true;
                    }
                    if (longPressed) {
                        longPressed = false;
                        snapBackToDock();
                        return true;
                    }
                    boolean wasDrag = dragging;
                    dragging = false;
                    moved = false;
                    dragDecided = false;
                    freeMoving = false;
                    pasteCarry = false;
                    if (wasDrag) {
                        springBack(v);
                        startFloat(img);
                        armAutoClose(AUTO_CLOSE_MS);
                    } else {
                        v.animate().cancel();
                        v.setScaleX(1f);
                        v.setScaleY(1f);
                        if (overlayView == v) {
                            startFloat(img);
                            armAutoClose(AUTO_CLOSE_MS);
                        }
                    }
                    return true;
                }
                default:
                    return true;
            }
        }
    }

    private void releaseVelocity() {
        if (vt != null) {
            try { vt.recycle(); } catch (Exception e) { Logs.once("DropFlash.java:vtrec", e); }
            vt = null;
        }
    }

    /** 没过阈值：沿拖动路径弹回原位（轻微回弹 220ms）。 */
    private void springBack(final View v) {
        if (!animatorsEnabled()) {
            v.setTranslationX(0f);
            v.setTranslationY(0f);
            v.setRotation(0f);
            v.setAlpha(1f);
            return;
        }
        v.animate().translationX(0f).translationY(0f).rotation(0f).alpha(1f)
                .setDuration(SPRING_MS).setInterpolator(new OvershootInterpolator(0.45f)).start();
    }

    /** 过阈值：顺着拖动方向甩出屏幕并淡出（220ms ease-in），然后收掉小窗。 */
    private void flingOut(final View v, final FlashItem it, final int dir, int screenW) {
        Runnable remove = new Runnable() {
            @Override public void run() { removeOverlayView(v, it); }
        };
        if (!animatorsEnabled()) {
            remove.run();
            return;
        }
        float targetX = dir * (screenW * 0.62f + v.getWidth());
        v.animate().translationX(targetX)
                .rotation(dir * 8f)
                .alpha(0f)
                .setDuration(EXIT_MS)
                .setInterpolator(new AccelerateInterpolator(1.4f))
                .withEndAction(remove).start();
    }

    /**
     * 优先挑系统自带图库/相册的编辑或看图界面，避免弹出「UC / 文件管理器 / WPS」这种第三方编辑方式选择框；
     * 不写死包名（通用设备适配）：按系统应用 + 包名里带 gallery/photo/album 打分选。
     */
    private void preferSystemGallery(Intent intent) {
        try {
            PackageManager pm = app.getPackageManager();
            List<ResolveInfo> list = pm.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY);
            ResolveInfo best = null;
            int bestScore = -1;
            for (ResolveInfo ri : list) {
                if (ri == null || ri.activityInfo == null || ri.activityInfo.applicationInfo == null) continue;
                String pkg = ri.activityInfo.packageName;
                if (pkg == null || pkg.equals(app.getPackageName())) continue;
                boolean system = (ri.activityInfo.applicationInfo.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
                String lp = pkg.toLowerCase(Locale.US);
                String la = String.valueOf(ri.activityInfo.name).toLowerCase(Locale.US);
                // 不硬性要求 FLAG_SYSTEM：部分厂商把自家图库放在 /data 或作为可卸载预装，
                // 系统标志可能是 0。改为按「图库/相册」关键词打分，系统应用只加分。
                int score = 0;
                if (lp.contains("gallery") || lp.contains("photo") || lp.contains("album")) score += 3;
                if (la.contains("filtershow") || la.contains("photoedit") || la.contains("imageedit")) score += 2;
                if (system) score += 2;
                if (score >= 3 && score > bestScore) {
                    bestScore = score;
                    best = ri;
                }
            }
            StringBuilder cand = new StringBuilder();
            for (ResolveInfo ri : list) {
                if (ri != null && ri.activityInfo != null) {
                    int fl = ri.activityInfo.applicationInfo == null ? 0 : ri.activityInfo.applicationInfo.flags;
                    cand.append(ri.activityInfo.packageName).append('/').append(ri.activityInfo.name)
                            .append((fl & ApplicationInfo.FLAG_SYSTEM) != 0 ? "[sys]" : "").append(' ');
                }
            }
            if (best != null) {
                intent.setClassName(best.activityInfo.packageName, best.activityInfo.name);
            }
            Logs.d(TAG, "gallery candidates=" + list.size() + " [" + cand + "] picked="
                    + (best == null ? "none" : best.activityInfo.packageName + "/" + best.activityInfo.name));
        } catch (Exception e) {
            Logs.once("DropFlash.java:pickedit", e);
        }
    }

    private void openEditor(final FlashItem it) {
        Uri uri = it.savedUri;
        if (uri == null) {
            Toast.makeText(app, it.saved ? "没有可编辑的图片" : "自动保存失败，暂时打不开编辑器", Toast.LENGTH_SHORT).show();
            return;
        }
        String mime = mimeOf(it.name);
        Intent edit = new Intent(Intent.ACTION_EDIT);
        edit.setDataAndType(uri, mime);
        edit.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                | Intent.FLAG_ACTIVITY_NEW_TASK);
        // 注意：不要给这个 Intent 塞 ClipData —— ClipData 的 MIME 会把解析类型带偏成 */*，
        // 系统就会弹「用哪个应用编辑」选择框；只靠 data 的 URI 授权就够了
        preferSystemGallery(edit);
        dismissCurrent(false);
        try {
            app.startActivity(edit);
        } catch (ActivityNotFoundException e) {
            // 个别设备没有处理 ACTION_EDIT 的相册：退回系统看图界面
            try {
                Intent view = new Intent(Intent.ACTION_VIEW);
                view.setDataAndType(uri, mime);
                view.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
                preferSystemGallery(view);
                app.startActivity(view);
            } catch (Exception e2) {
                Logs.w(TAG, "open editor/view fail: " + e2);
                Toast.makeText(app, "没有找到系统图片编辑器", Toast.LENGTH_SHORT).show();
            }
        } catch (Exception e3) {
            Logs.w(TAG, "open editor fail: " + e3);
            Toast.makeText(app, "打开编辑器失败：" + e3.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private void dismissCurrent(boolean animate) {
        cancelAutoClose();
        final View v = overlayView;
        final FlashItem it = current;
        if (v == null) {
            current = null;
            showNext();
            return;
        }
        Runnable remove = new Runnable() {
            @Override public void run() { removeOverlayView(v, it); }
        };
        if (animate && animatorsEnabled()) {
            // 退场：沿原路缩回淡出 150ms
            v.animate().alpha(0f).scaleX(0.92f).scaleY(0.92f).setDuration(150).withEndAction(remove).start();
        } else {
            remove.run();
        }
    }

    /** 只负责把某一扇浮窗从 WindowManager 收掉并清理状态/缓存文件；不自动弹下一张、不通知桌面皮肤。 */
    private void cleanupOverlayView(View v, FlashItem it) {
        if (v == null) return;
        boolean owned = (overlayView == v);
        if (!owned) {
            // 旧窗已被新一批替换：它自己的资源/文件在第一次 owned 清理时已处理好，不碰新窗的字段
            v.animate().cancel();
            try { wm.removeView(v); } catch (Exception e) { Logs.once("DropFlash.java:removeview-old", e); }
            return;
        }
        cancelAutoClose();
        v.animate().cancel();
        try { wm.removeView(v); } catch (Exception e) { Logs.once("DropFlash.java:removeview", e); }
        overlayView = null;
        if (current == it) current = null;
        FlashGesture g = overlayGesture;
        if (g != null && g.v == v) {
            g.cancel();
            overlayGesture = null;
        }
        stopFloatAnim();
        if (overlayImage != null) {
            overlayImage.animate().cancel();
            overlayImage = null;
        }
        systemDragging = false;
        releaseVelocity();
        List<FlashItem> group = overlayItems;
        overlayItems = null;
        if (group != null && !group.isEmpty()) deleteItems(group);
        else if (it != null) deleteQuietly(it.file);
    }

    private void removeOverlayView(View v, FlashItem it) {
        cleanupOverlayView(v, it);
        showNext();
        // 队列也空了 → 浮窗彻底关掉：通知桌面皮肤停掉「新文件」特效
        if (overlayView == null) notifyOverlayClosed();
    }

    private void showNext() {
        if (overlayView != null || current != null) return;
        if (queue.isEmpty()) return;
        ArrayList<FlashItem> batch = new ArrayList<>();
        while (!queue.isEmpty() && batch.size() < GRID_MAX) batch.add(queue.poll());
        showItems(batch);
    }

    /** 关掉「余白投送浮窗」开关时：收掉当前小窗、清空排队/待显示缓存。 */
    private void clearAll() {
        if (pendingShowTask != null) {
            main.removeCallbacks(pendingShowTask);
            pendingShowTask = null;
        }
        deleteItems(new ArrayList<>(pendingShow));
        pendingShow.clear();
        FlashItem it;
        while ((it = queue.poll()) != null) deleteQuietly(it.file);
        dismissCurrent(false);
    }

    // ------------------------------------------------------------------ 小工具
    /**
     * 解码到刚好不小于小窗上限的采样率（而不是粗暴减半到比小窗还小），画面更清晰；
     * 真正显示尺寸由 showItem 按比例缩到 maxW × maxH 内。
     */
    private Bitmap decodeSampled(File f, int reqW, int reqH) {
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(f.getAbsolutePath(), o);
            if (o.outWidth <= 0 || o.outHeight <= 0) return null;
            int sample = 1;
            while ((o.outWidth / (sample * 2)) >= reqW && (o.outHeight / (sample * 2)) >= reqH) {
                sample *= 2;
            }
            BitmapFactory.Options o2 = new BitmapFactory.Options();
            o2.inSampleSize = sample;
            o2.inPreferredConfig = Bitmap.Config.ARGB_8888;
            return BitmapFactory.decodeFile(f.getAbsolutePath(), o2);
        } catch (Throwable t) {
            Logs.w(TAG, "decode failed: " + t);
            return null;
        }
    }

    private static String safeName(String name) {
        if (name == null || name.isEmpty()) return "file";
        String s = name.replace('\\', '_').replace('/', '_').replace(':', '_');
        return s.length() > 80 ? s.substring(s.length() - 80) : s;
    }

    private static String mimeOf(String name) {
        String n = name == null ? "" : name.toLowerCase(Locale.US);
        if (n.endsWith(".jpg") || n.endsWith(".jpeg") || n.endsWith(".jfif")) return "image/jpeg";
        if (n.endsWith(".png")) return "image/png";
        if (n.endsWith(".webp")) return "image/webp";
        if (n.endsWith(".gif")) return "image/gif";
        if (n.endsWith(".bmp")) return "image/bmp";
        if (n.endsWith(".heic") || n.endsWith(".heif")) return "image/heic";
        if (n.endsWith(".avif")) return "image/avif";
        if (n.endsWith(".tif") || n.endsWith(".tiff")) return "image/tiff";
        if (n.endsWith(".svg")) return "image/svg+xml";
        if (n.endsWith(".ico")) return "image/x-icon";
        if (n.endsWith(".mp4")) return "video/mp4";
        if (n.endsWith(".pdf")) return "application/pdf";
        if (n.endsWith(".txt") || n.endsWith(".md")) return "text/plain";
        if (n.endsWith(".apk")) return "application/vnd.android.package-archive";
        return "application/octet-stream";
    }

    private static void deleteQuietly(File f) {
        try { if (f != null && f.exists() && !f.delete()) Logs.w(TAG, "delete failed: " + f); } catch (Exception e) { Logs.once("DropFlash.java:del", e); }
    }

    private int dp(int v) {
        return Math.round(v * app.getResources().getDisplayMetrics().density);
    }
}