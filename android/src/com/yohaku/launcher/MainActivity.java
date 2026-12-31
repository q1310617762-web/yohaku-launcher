package com.yohaku.launcher;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.role.RoleManager;
import android.appwidget.AppWidgetHost;
import android.appwidget.AppWidgetHostView;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProviderInfo;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.res.Configuration;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.net.VpnService;
import android.content.pm.LauncherActivityInfo;
import android.content.pm.LauncherApps;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.SweepGradient;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.icu.text.Transliterator;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.speech.RecognizerIntent;
import android.os.Process;
import android.os.SystemClock;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.util.LruCache;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.PopupWindow;

import java.text.Collator;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;

/**
 * 余白 YOHAKU —— Windows Phone 式磁贴桌面
 * E1：布局持久化 + 编辑态（选中 / 改尺寸 / 移出 / 固定）
 */
@SuppressWarnings("deprecation")
public class MainActivity extends Activity {

    private static final int REQ_HOME = 1001;
    /** 强调色（设置页可改，改为非 final：改完重建界面即可全局生效） */
    static int ACCENT = 0xFFD80073;

    private static final int PANE_START = 0;
    private static final int PANE_APPS = 1;

    private static final long LONG_PRESS_MS = 500;
    private static final int TOOLBAR_H = 56;
    /** 浮动编辑栏占用的高度：顶部留白 + 双行胶囊，内容区按这个值下移 */
    private static final int EDIT_BAR_H = 104;
    private static final int SETTINGS_BAR_H = 58;

    private FrameLayout root;
    private View ronovaBase;
    /** 像素皮肤：顶部 HUD 时间条 / 底部版本条 */
    private TextView hudTop, hudBottom;
    // ===== 首启欢迎页 / 皮肤专属新手引导 =====
    private FrameLayout guideOverlay;
    private int guidePage = 0;
    private TextView guideStep, guideTitle, guideBody, guideSkip, guideNext;
    private LinearLayout guideDots, guideBullets;
    private String guideSkin = "";
    private String[][] guidePagesData;
    private int gAccent, gOnAccent, gTitleColor, gBodyColor, gBulletColor, gMutedColor, gCardBg, gCardLine, gDotColor, gSkipColor;
    private int gCorner;
    // ===== 主界面新手教程 =====
    private FrameLayout tutOverlay;
    private TutorialSpotlight tutSpot;
    private LinearLayout tutBubble;
    private TextView tutStepLabel, tutTitle, tutBody, tutNext, tutGlyph;
    private int tutIdx = 0;
    // ===== 初始桌面预览 =====
    private ArrayList<TileSpec> previewBackup;
    private FrameLayout previewOverlay;
    private FrameLayout startPane;
    private FrameLayout appPane;
    private ScrollView startScroll;
    private LinearLayout headerBox;
    private LinearLayout toolbar;
    private LinearLayout sizeGroup;
    private TileBoard board;
    private ListView appList;
    private AppAdapter appAdapter;
    private StickyLetterView stickyLetter;
    private LetterRail letterRail;
    private long railJumpUntil;   // 索引条跳转期间冻结吸顶条更新
    private final ArrayList<AppItem> appItems = new ArrayList<>();
    private EditText searchBox;
    private TextView rolePill;
    private TextView editTitle, editSubtitle, editHint;
    private TextView btnDone, btnMore;
    private LinearLayout editGlobalRow, editSelectionRow;
    private PopupWindow editMoreMenu;
    private TextView segSmall, segMed, segWide, btnRemove, btnReset, listTitle;
    private TextView btnClear, btnWall, btnIcon, btnWidget;
    private ScrollView settingsScroll;
    private LinearLayout settingsAppBar;
    // 强调色（§7-34）：这几个是 buildRoot 时一次性建好、按当时的 ACCENT 上色的常驻界面，
    // 换色后要由 applyAccentChrome() 重新上色，不能只靠 buildBoard()/refreshSettings()
    private GradientDrawable toolbarCardBg, toolbarDoneBg;
    private GradientDrawable multiAddBg;

    // ===== 壁面（磁贴后面的背景）：0墨 1纸 2色 3相册图片 4系统壁纸 5皮肤默认 =====
    private int wall = 0;
    /** 皮肤：false = 经典·墨（纯黑直角），true = 专业·冷灰蓝（浅底白卡圆角） */
    private boolean lightSkin;
    private boolean pixelSkin;
    private boolean candySkin;
    /** 死之执政 · RONOVA：赤月黑羽、深赤面板、金强调 */
    private boolean ronovaSkin;
    /** 空月之歌 · MOON：深靛夜空、冰蓝满月、银白星轨 */
    private boolean moonSkin;
    /** 绝区零 · 新艾利都终端（0.3.188）：整屏由 ZzzSkinView（WebView + assets/zzz）承载 */
    private boolean zzzSkin;
    private ZzzSkinView zzzView;
    /** 最近一次成功推给页面的 bootstrap / dynamic JSON：内容没变就不再重复推（省电，避免每次回桌面整页重绘） */
    private String zzzPushedBoot, zzzPushedDyn;
    /** 隔空投送 · 最近一次推给页面的收图 JSON（去重：没变就不重推，页面也不会重播天气条特效） */
    private String zzzPushedDrop = "";
    /** ZZZ 皮肤数据快照：主线程写、JS 桥（JavaBridge 线程）读，volatile 保证可见性 */
    private volatile String zzzBootJson = "";
    private volatile String zzzDynJson = "";
    private volatile String zzzInfoJson = "";
    private final HashMap<String, String> zzzIconCache = new HashMap<>();
    private final HashMap<String, Boolean> zzzGameCache = new HashMap<>();
    // 图标 dataURL / 游戏归类的落盘缓存（files/zzz_icon_cache.json）：进程被系统回收后冷启动直接读回，
    // 不用再把 ~80 个应用逐个 ApplicationIcon → 112px PNG → base64（主线程约 0.5~0.9 秒）
    private boolean zzzDiskLoaded = false;
    private boolean zzzIconsDirty = false;
    /** 供 static 自绘内部类读取的皮肤标记 */
    static boolean SKIN_LIGHT;
    static boolean SKIN_CANDY;
    static boolean SKIN_RONOVA;
    static boolean SKIN_MOON;
    private LinearLayout ronovaHeader;
    private LinearLayout moonHeader;
    private View moonBase;
    private MoonDeskView moonDesk;   // 空月之歌 · 无磁贴「月落」桌面（周星座，整页自绘）
    private String moonDropKey = "";   // 空月之歌 · 已起过投送星轨特效的投送（at|name 去重，避免同一条重复曝光）
    /** RONOVA 皮肤专属竖版图片磁贴（2×4）：内置短片循环播放 */
    static final String RONOVA_PIC_ID = "pic_ronova_hutao";
    private static final String RONOVA_PIC_ASSET = "ronova/hutao_loop.mp4";
    private static final String RONOVA_PIC_FILE = "ronova_hutao_loop.mp4";
    private static Bitmap sRonovaEyes;
    private static Bitmap sRonovaSleep;
    private static Bitmap sRonovaMenuBg;
    private static final String[] WALL_NAMES = {"墨", "纸", "色", "相册图片", "系统壁纸", "皮肤默认"};
    // 壁纸选择只保留：相册图片 / 系统壁纸 / 皮肤默认。旧的 0/1/2 纯色仅用于兼容已保存值。
    private static final int[] WALL_PICK_VALUES = {3, 4, 5};
    private ImageView bgImage;      // 背景图层，压在 startPane 之下
    private Bitmap bgBitmap;
    private Bitmap appsBgBitmap;    // 全部应用页独立背景图
    private int appsWall = 5;       // 全部应用页独立壁纸，语义同 wall
    private int bgPickTarget = 0;   // 0=桌面 1=全部应用页，用于同一套选图回调
    private View appsTopScrim;      // 浅色/图片应用页壁纸时压住表头，保证白字可读
    private boolean appsPaletteLight; // 应用页是否需要用深色文字（纸/浅色皮肤/浅色系统壁纸）
    private boolean appsBackdropSettled; // 应用页过渡结束：root 的桌面渐变底已被纯色替代（appPane 不透明时省一次全屏重绘）
    private static final int REQ_BG = 1002;
    // ===== 图片 / 视频磁贴 =====
    private static final int REQ_PIC_ADD = 1003;      // 新增图片磁贴：只能选图片
    private static final int REQ_PIC_EDIT = 1004;     // 更换磁贴图片：只能选图片
    private static final int REQ_VIDEO_ADD = 1006;    // 新增视频磁贴：只能选一个视频
    private static final int REQ_VIDEO_EDIT = 1007;   // 更换磁贴视频：只能选一个视频
    private static final int REQ_UNINSTALL = 1005;    // 系统卸载确认页：多选卸载逐个确认
    private static final long PIC_INTERVAL = 5000L;   // 5 秒轮播
    private final HashMap<String, Integer> picIndex = new HashMap<>();  // 每个图片磁贴当前显示下标
    private String picTargetId;                        // 正在替换图片的磁贴 id（null=新建）
    private int picNewSpan = 2, picNewRowSpan = 4;     // 新增图片磁贴的尺寸：默认竖版 2×4

    private TileView clockTile;
    private TileView batteryTile;
    // 第三方 AppWidget（米游社战绩等）：稳定的 hostId，布局里只存 widgetId/provider
    private static final int WIDGET_HOST_ID = 0x594B;
    private static final String HYPERION_PKG = "com.mihoyo.hyperion";
    private static final String W_GENSHIN =
            HYPERION_PKG + "/com.mihoyo.hyperion.widget.GenshinWidgetProvider";
    private static final String W_STARRAIL =
            HYPERION_PKG + "/com.mihoyo.hyperion.biz.miniwidget.starrail.StarRailWidgetProvider";
    private static final String W_NAPRO =
            HYPERION_PKG + "/com.mihoyo.hyperion.biz.miniwidget.nap.NapWidgetProvider";
    private static final int GAME_NONE = 0, GAME_GENSHIN = 1, GAME_STARRAIL = 2, GAME_NAPRO = 3;
    private AppWidgetHost widgetHost;
    private AppWidgetManager widgetManager;
    private AppWidgetProviderInfo pendingWidgetInfo;
    private int pendingWidgetId = -1;
    /** 绑定请求来自某个游戏磁贴背面；null 表示独立的第三方小组件 */
    private String pendingBackTileId;
    private static final int REQ_WIDGET_BIND = 1010;
    private static final int REQ_WIDGET_CONFIGURE = 1011;
    private static final int REQ_WIDGET_BIND_BACK = 1012;
    private static final int REQ_VPN_PREPARE = 1013;
    private final ArrayList<TileView> liveTiles = new ArrayList<>();
    /** VPN 快捷磁贴：只更新连接状态，永不进入随机翻面池 */
    private final ArrayList<TileView> vpnTiles = new ArrayList<>();
    /** 首次点 VPN 磁贴时，系统授权页回来后继续连接 */
    private boolean vpnPendingStart = false;
    private String lastVpnErrorShown = null;
    private final HashMap<String, TileView> animTiles = new HashMap<>();  // 4×2 动画磁贴
    private TileView flippedTile;
    /** 随机翻面遇到游戏背面组件时多停留几秒，让米游社有加载/可读时间 */
    private long flipHoldUntil = 0L;
    /** 手动翻到游戏磁贴背面看米游社组件时，暂停随机翻面，给它足够的操作时间 */
    private boolean gameBackShowing = false;
    private TileView gameBackTile;
    private Runnable gameBackEnd;
    /** 时钟磁贴正在背面（日历+天气）：与随机翻面互不干扰 */
    private boolean clockBackShowing = false;
    /** 微信未读消息面：最新一条内容的缓存，变化时自动翻到消息面 */
    private int lastWechatUnread = 0;
    private int lastWechatSerial = 0;
    private boolean wechatBackShowing = false;
    private long wechatFlipCooldownUntil = 0;
    private Runnable wechatBackEnd;
    private int liveIdx = 0;
    private final java.util.Random flipRnd = new java.util.Random();
    private boolean settingsOpen = false;        // 设置页是否打开
    private FrameLayout settingsPane;
    // GitHub 更新提示（桌面自动检查 / 设置页手动检查共用）
    private AlertDialog githubUpdateDialog;
    private GithubUpdate.Release pendingGithubUpdate;
    private boolean githubUpdateUiActive;
    // ===== 设置项缓存（onCreate 读一次，改设置时同步更新）=====
    private boolean autoFlipOn = true;          // 磁贴自动翻面
    private long flipMs = 4200L;                // 翻面间隔
    private boolean wechatFlipOn = true;        // 微信未读消息触发翻面
    private boolean shippingFlipOn = true;      // 购物磁贴背面显示物流通知
    private boolean animOn = true;              // webp/gif 磁贴动画
    private boolean videoAutoplayOn = true;   // 视频磁贴自动播放
    private boolean idleFxOn = true;            // 闲置特效
    private boolean hapticOn = true;            // 振动反馈
    private boolean pinchEditOn = true;         // 双指捏合进编辑
    /** 跟随系统省电；powerSaveActive 是当前实际生效状态 */
    private boolean followSystemPowerSave = true;
    private boolean powerSaveActive = false;
    /** 60Hz 省电刷新：只向余白窗口请求 60Hz，不直接写系统设置；离开桌面时释放请求 */
    private boolean refresh60On = false;
    private int pageFx = Settings.PAGE_FX_DEFAULT;   // 页面切换过渡样式
    private IdleFxLayer fxLayer;                  // 闲置特效覆盖层
    private IdleEffectManager fxManager;         // 闲置特效调度
    private RonovaPageFxView ronovaPageFx;       // 若娜瓦专属切页过渡层（仅 RONOVA 皮肤创建）
    private MoonPageFxView moonPageFx;           // 空月之歌专属切页过渡层（仅 MOON 皮肤创建）
    /** 空月切页过渡「星落成拱 · 穿云版」与全部应用页（MoonTrackView intro 时间轴）的同步桥 */
    private final MoonPageFxView.Sync moonIntroSync = new MoonPageFxView.Sync() {
        @Override public void onIntroTime(float t) {
            if (moonApps != null) moonApps.setIntroTime(t);
            // 底图交接完成（t ≥ 1.56s）后撤掉下层桌面：省一层整屏绘制（返回方向 pane 已是 START，不撤）
            if (t >= 1.56f && pane == PANE_APPS && startPane != null
                    && startPane.getVisibility() == View.VISIBLE) {
                startPane.setVisibility(View.INVISIBLE);
            }
        }
        @Override public int introNodes(float[] outXY) {
            return moonApps != null ? moonApps.introNodes(outXY) : 0;
        }
        @Override public float introScale() {
            return moonApps != null ? moonApps.introScale() : 1f;
        }
        @Override public void onIntroEnd() {
            if (moonApps != null) moonApps.endIntro();
            if (pane == PANE_APPS) {
                if (startPane != null) startPane.setVisibility(View.INVISIBLE);
            } else {
                if (appPane != null) appPane.setVisibility(View.INVISIBLE);
            }
            updateMoonAppsVideo();   // 返回桌面过渡结束：释放动态壁纸解码器（进应用页方向则保持播放）
        }
    };
    /** 空月皮肤：进应用页的包扫描延后到过渡结束再跑，避免切页首帧卡顿 */
    private final Runnable moonAppsRefreshTask = new Runnable() {
        @Override public void run() {
            if (moonApps == null || pane != PANE_APPS) return;
            // 一律走后台重扫：哪怕 appsDirty 也绝不在主线程同步扫包（一卡就是 600ms+）
            // 刚扫过且没有包变更广播时直接跳过，省电也省 CPU
            if (appsDirty || SystemClock.uptimeMillis() - lastAppScanAt > 60_000L) {
                refreshAppsFromCache();
            }
        }
    };
    private RonovaConstellationView ronovaApps;   // 若娜瓦皮肤「全部应用 · 命之座」整页自绘视图
    private MoonTrackView moonApps;              // 空月之歌皮肤「全部应用 · 星轨过境」整页自绘视图
    private MoonVideoBg moonVideo;               // 空月之歌皮肤「全部应用」动态壁纸层（录屏处理后的循环视频，垫在 moonApps 之下）
    private final HashMap<String, Integer> ronovaElemOverride = new HashMap<>(); // 拖星改属覆盖表 pkg→元素
    private android.animation.ValueAnimator editShakeAnim;   // 进入编辑态的抖动动画（1 秒后自动停）

    private final ArrayList<AppInfo> allApps = new ArrayList<>();
    private ArrayList<TileSpec> specs = new ArrayList<>();
    /** 图标缓存：按字节上限（1/12 可用堆）淘汰，避免 6/8 列 + 大图标时无限增长。 */
    private final LruCache<String, Bitmap> iconCache = new LruCache<String, Bitmap>(
            Math.max(8 * 1024, (int) (Runtime.getRuntime().maxMemory() / 1024 / 12))) {
        @Override protected int sizeOf(String key, Bitmap b) {
            return b == null ? 0 : b.getByteCount() / 1024;
        }
    };
    /**
     * 全部应用列表专用的小图标（40dp）缓存 + 异步解码：
     * 列表每行只有 40dp 图标，若直接复用 80dp 磁贴图标缓存，尺寸大 4 倍且很快淘汰，
     * 滚动时会在主线程反复 getApplicationIcon → 掉帧。这里把列表图标降到 40dp 并放到
     * 后台线程解码，主线程只取缓存/占位图。
     */
    private static final int APP_LIST_ICON_DP = 40;
    private LruCache<String, Bitmap> appListIconCache;
    private Bitmap appListIconPlaceholder;
    private volatile int appListIconGen = 0;
    private final HashSet<String> appListIconPending = new HashSet<>();
    private java.util.concurrent.ExecutorService appListIconExec;
    private final HashMap<String, Integer> tintCache = new HashMap<>();
    private final HashMap<String, Rect> boundsCache = new HashMap<>();
    private final HashMap<String, Integer> styleCache = new HashMap<>();
    private static final String PREF_ICON = "yohaku_icon";
    private static final String[] STYLE_NAME = {"铺满", "留边", "符号", "彩虹"};

    // 主流 VPN / 机场客户端包名与名称关键词；未命中的客户端可从「全部应用」里手动选
    private static final String[] VPN_PKGS = {
            "com.github.kr328.clash",
            "com.github.kr328.clash.meta",
            "com.v2ray.ang",
            "com.v2ray.ang.hidden",
            "com.wrongchao.v2vpn",
            "net.openvpn.openvpn",
            "com.wireguard.android",
            "com.getsurfboard",
            "com.github.shadowsocks",
            "com.github.shadowsocks.tv",
            "io.nekohasekai.sfa",
            "moe.nekohasekai.nb4a",
            "com.tailscale.ipn",
            "com.free.vpn.super.hotspot.open",
            "com.netease.uu"
    };
    private static final String[] VPN_WORD_EN = {
            "vpn", "clash", "v2ray", "wireguard", "openvpn", "surfboard",
            "shadowsocks", "trojan", "sing-box", "singbox", "nekobox", "proxy"
    };
    private static final String[] VPN_WORD_CN = {"代理", "机场", "加速器"};

    private final Collator collator = Collator.getInstance(Locale.CHINA);
    private final Handler ui = new Handler(Looper.getMainLooper());

    // ===== 后台循环：onResume 启动、onPause 停止（后台不再唤醒/翻面/重绘）=====
    private boolean loopsRunning = false;
    private boolean activityResumed;
    /** 华为 / 荣耀不支持第三方桌面时置位：界面从未搭建，所有生命周期回调直接返回 */
    private boolean deviceBlocked;
    private boolean screenOffPaused;
    private final Runnable powerLoop = this::powerTick;
    private final Runnable uiSyncLoop = this::uiSyncTick;
    private final Runnable mediaLoop = this::mediaTick;
    private final Runnable flipLoop = this::flipTick;
    private final Runnable clockLoop = this::clockTick;
    private final Runnable clockBackEnd = this::clockBackEndTick;

    // ===== 设计磁贴真实数据：ContentProvider 查询/缩略图解码放后台单线程 =====
    private java.util.concurrent.ExecutorService dataExec;
    private int designDataGen = 0;

    private PackageManager pm;
    private int pane = PANE_START;
    private int insetTop, insetBottom, insetIme, realTop;
    private int availH;
    // 当前系统导航方式：0/1 = 导航键，2 = 全面屏手势；-1 = 还没检测到
    private int navModeOverride = -1;
    private int gestureLeft, gestureRight, gestureBottom;
    private boolean downFromGestureEdge;
    private float downX, downY;
    private boolean tracking;
    private boolean boardFilled;
    private int COLS = 6;   // 手机 4 列、平板 6 列、折叠屏展开 8 列
    private String contactTileTitle = "联系人";
    private String contactTileSub = "";

    /** 通用列数：按当前窗口的短边/长边比例判断设备形态，不看品牌、不看绝对分辨率。 */
    private int calcCols(int widthPx) {
        if (widthPx <= 0) return 4;
        int heightPx = currentWindowHeightPx();
        int shortSide = Math.min(widthPx, heightPx);
        int longSide = Math.max(widthPx, heightPx);
        float ratio = shortSide / (float) longSide;
        float density = getResources().getDisplayMetrics().density;
        float shortDp = shortSide / density;
        // 大尺寸 16:9 平板：短边够大时仍按 6 列，不被比例误判成手机
        if (shortDp >= 600 && ratio < 0.60f) return 6;
        // 普通手机 / 折叠屏合上：竖屏 4 列；横屏改用 8 列（横屏够宽，4 列会让 2×2 磁贴高达两倍屏高被截断）
        if (ratio < 0.60f) return widthPx > heightPx ? 8 : 4;
        if (ratio < 0.80f) return 6;   // 平板
        return 8;                      // 折叠屏展开 / 近方形大屏
    }

    private int currentWindowHeightPx() {
        try {
            int h = getWindowManager().getCurrentWindowMetrics().getBounds().height();
            if (h > 0) return h;
        } catch (Throwable ignored) { Logs.once("MainActivity.java:422", ignored); }
        return getResources().getDisplayMetrics().heightPixels;
    }

    /** 当前窗口宽度（不是物理屏宽）。部分华为折叠屏上这些 API 会返回物理宽度，最终以 root 实际宽度为准。 */
    private int currentWindowWidthPx() {
        try {
            int wm = getWindowManager().getCurrentWindowMetrics().getBounds().width();
            if (wm > 0) return wm;
        } catch (Throwable ignored) { Logs.once("MainActivity.java:432", ignored); }
        Configuration cfg = getResources().getConfiguration();
        int w = Math.round(cfg.screenWidthDp * getResources().getDisplayMetrics().density);
        if (w > 0) return w;
        return getResources().getDisplayMetrics().widthPixels;
    }

    private boolean editing;
    private TileView selectedTile;
    private View longPressTile;
    private View pressTile;              // 本次按下的磁贴：抬手前一直追踪位移，防大磁贴误触
    private static final long PICK_MS = 180;
    private View dragCandidate;
    private TileView dragTile;
    private String dragId;
    private ArrayList<TileSpec> baseSpecs;
    private int dragRow, dragCol, dragSpan, dragRowSpan;
    private boolean dragging;
    private float dragStartRawX, dragStartRawY, lastRawX, lastRawY;
    /** 拖动悬停在可移动悬浮球上 = 删除意向 */
    private boolean dropToDelete = false;
    private TextView editBall;
    private TextView btnCollapse;
    private boolean editBarExpanded = false;
    private float ballXRatio = 1f, ballYRatio = 1f;   // 悬浮球位置：相对可用区域的比例，可拖动
    private float ballDownRawX, ballDownRawY;
    private int ballDownLeft, ballDownTop;
    private boolean ballMoved;
    private View fastScrollBar;              // 编辑态右侧快速滚动条
    private boolean fastScrollDragging = false;
    private float dragOriginCx, dragOriginCy;
    private int dragStartScrollY;
    private int lastRow = -9999, lastCol = -9999;
    private float pressX, pressY;
    private float touchMoveDist;         // 按下后手指最大位移：超过阈值就不是点击了，防滚动误触
    private boolean suppressClick;
    private float lastDownX, lastDownY;
    private boolean dragArmed;
    private View aiDragOverlay;
    private boolean aiDragSave;
    private boolean lockTapPending;
    private ScrollView listScroll;
    private Intent lastBatteryIntent;
    private String lastQuery = "";

    // ===== 多选添加磁贴（长按应用进入） =====
    private boolean multiSelect;                       // 是否处于多选模式
    private final HashSet<String> pickedPkgs = new HashSet<>();  // 已勾选的包名
    private LinearLayout multiBar;                     // 多选工具条
    private TextView multiCount, btnMultiAdd, btnMultiAll, btnMultiCancel, btnMultiUninstall;
    private final ArrayList<String> uninstallQueue = new ArrayList<>();
    private boolean uninstallInFlight;
    private String uninstallCurrentPkg;

    private final SimpleDateFormat hm = new SimpleDateFormat("HH:mm", Locale.getDefault());
    private final SimpleDateFormat md = new SimpleDateFormat("M月d日 EEEE", Locale.CHINA);

    static class AppInfo {
        String label, pkg, cls, initial;
        Drawable icon;
    }

    /** 调试用 intent extra 只在 debuggable 包里生效：正式包不接受外部应用操纵 */
    private boolean debugIntentAllowed() {
        try {
            return (getApplicationInfo().flags
                    & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0;
        } catch (Throwable t) {
            return false;
        }
    }

    private boolean dbgBool(String key, boolean def) {
        return debugIntentAllowed() && getIntent().getBooleanExtra(key, def);
    }

    private int dbgInt(String key, int def) {
        return debugIntentAllowed() ? getIntent().getIntExtra(key, def) : def;
    }

    private boolean dbgHas(String key) {
        return debugIntentAllowed() && getIntent().hasExtra(key);
    }

    // ================= 生命周期 =================

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        // 默认皮肤是浅色专业方向：系统选择器/弹窗也用浅色主题 + 钴蓝强调色。
        // 其它皮肤继续走 manifest 里的 YohakuTheme（由系统浅/深模式决定）。
        if (Settings.SKIN_CANDY.equals(Settings.skin(this))) {
            // 本工程不走 Gradle，没有生成 R 类；用资源名取 style id（aapt2 已把它打进 APK）。
            int themeId = getResources().getIdentifier("YohakuLightTheme", "style", getPackageName());
            if (themeId != 0) setTheme(themeId);
        }
        super.onCreate(savedInstanceState);
        // 华为 / 荣耀不允许第三方桌面接管 Home：启动时说清楚，读秒后自动退出
        DeviceSupport.retireEdgeSwipe(this);
        if (DeviceSupport.unsupported(this)) {
            deviceBlocked = true;
            DeviceSupport.showUnsupportedNotice(this);
            return;
        }
        long perfStart = SystemClock.uptimeMillis();
        android.util.Log.i("YohakuPerf", "onCreate begin");
        pm = getPackageManager();
        widgetManager = AppWidgetManager.getInstance(this);
        try {
            widgetHost = new AppWidgetHost(this, WIDGET_HOST_ID);
            widgetHost.startListening();
        } catch (Exception e) {
            android.util.Log.w("YohakuWidget", "widget host init failed", e);
            widgetHost = null;
        }
        Weather.load(this);      // 天气先读缓存，联网刷新在 paintClock 里按 TTL 触发
        navModeOverride = dbgInt("yohaku_nav_mode", -1);
        if (navModeOverride < 0 || navModeOverride > 2) navModeOverride = -1;

        Window w = getWindow();
        w.setStatusBarColor(Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            w.setDecorFitsSystemWindows(false);
        }
        // 通用全屏：允许内容画进刘海/挖孔区，避免顶部留出通知栏高度的空带
        WindowManager.LayoutParams wlp = w.getAttributes();
        if (Build.VERSION.SDK_INT >= 30) {
            wlp.layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        } else if (Build.VERSION.SDK_INT >= 28) {
            wlp.layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        }
        w.setAttributes(wlp);

        String skinPref = Settings.skin(this);
        lightSkin = Settings.SKIN_LIGHT.equals(skinPref);
        pixelSkin = Settings.SKIN_PIXEL.equals(skinPref);
        candySkin = Settings.SKIN_CANDY.equals(skinPref);
        ronovaSkin = Settings.SKIN_RONOVA.equals(skinPref);
        moonSkin = Settings.SKIN_MOON.equals(skinPref);
        zzzSkin = Settings.SKIN_ZZZ.equals(skinPref);
        SKIN_LIGHT = lightSkin;
        SKIN_CANDY = candySkin;
        SKIN_RONOVA = ronovaSkin;
        SKIN_MOON = moonSkin;
        if (ronovaSkin) {
            // 某些第三方壁纸/桌面会把系统壁纸叠到窗口后面；窗口级再兜一层固定背景，
            // 保证黑羽/赤月不会被壁纸引擎透出来。
            w.setBackgroundDrawable(new RonovaBackdrop(this));
        } else if (moonSkin) {
            // 月落桌面由 MoonDeskView 整页自绘不透明夜景，窗口底只垫一层深靛实色
            w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0xFF05091C));
        } else if (zzzSkin) {
            // 新艾利都终端整屏由 WebView 自绘，窗口/根布局只垫纯黑，绝不透系统壁纸
            w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0xFF000000));
        }
        // 强调色必须在 buildRoot() 之前定：编辑栏「完成」按钮、编辑悬浮球、多选条在 buildRoot 里就按 ACCENT 上色了
        //（§7-34：以前放在 buildRoot 之后，冷启动首帧它们还是 WP 品红）。糖果皮肤默认玫瑰 #E84A7A，
        // 设置里改过就用改过的；若娜瓦 / 空月之歌皮肤固定。
        ACCENT = Settings.accent(this);
        if (pixelSkin) ACCENT = 0xFFFF2E88;
        else if (candySkin) ACCENT = Settings.accentOr(this, 0xFF2457F5);
        else if (ronovaSkin) ACCENT = 0xFFC8102E;
        else if (moonSkin) ACCENT = 0xFF7FB8F0;
        else if (zzzSkin) ACCENT = 0xFFD8FA00;   // 新艾利都终端 · 荧光黄绿
        buildRoot();
        // 离线识别模型（sherpa-onnx）不再在桌面启动后后台预热：实测加载后常驻 native ~43MB
        // （冷启动 6s 后 Native Heap 36.8→79.7MB、PSS +55MB），而平时根本用不到它。
        // 改为「用进废退」：打开 AI 输入面板时 AiLive2DView.showVoicePanel → SherpaAsr.prewarm 现热（一两秒），
        // 桌面进后台由 onTrimMemory → SherpaAsr.releaseIdle 闲置回收。
        // 余白投送：余白是默认桌面常驻进程，把电脑端（机场流量管家·手机互通）传过来的
        // 照片/文件直接在本进程里用悬浮窗弹出预览，不靠额外常驻 App
        DropFlash.start(this);
        // 余白 · 后台在线守护：投送开着就常驻前台服务（静默通知），切到游戏/内存吃紧时系统不先回收桌面；
        // 万一还是被杀，START_STICKY 把进程拉起来并续跑投送轮询。Android 12+ 若偶发拦截前台服务启动，
        // onResume（可见状态）会再 sync 一次兜底。
        DropGuardService.sync(this);
        // 隔空投送 · 桌面显示：收到投送图片（已自动存下载目录 Download/余白投送）→ 只推给绝区零 CH.01 显示收图牌 + 天气条渐变特效（不改皮肤壁纸）。
        // 以后其它皮肤要加「收到投送」特效，也在这个回调里按当前皮肤分发（数据统一用 DropFlash.lastDesktopPhoto()）。
        DropFlash.setPhotoListener(new DropFlash.PhotoListener() {
            @Override public void onDropPhoto(org.json.JSONObject info) {
                zzzPushDropPhoto();
                moonPushDropPhoto(info);   // 空月之歌：主页面远月上空的「延时星轨」+ 右侧「新文件」牌
            }
        });
        // 隔空投送 · 特效时长：投送弹窗彻底关掉（左右滑关闭 / 点开编辑器 / 拖进输入框）→ 绝区零桌面停掉
        // 天气条渐变特效 + 「新文件」牌（弹窗还在就一直播）；以后其它皮肤加特效也在这个回调里分发。
        DropFlash.setOverlayListener(new DropFlash.OverlayListener() {
            @Override public void onOverlayClosed() {
                zzzPushDropFxStop();
                if (moonDesk != null) moonDesk.hideDropFx();
            }
        });
        android.util.Log.i("YohakuPerf", "root " + (SystemClock.uptimeMillis() - perfStart) + "ms");
        long perfT0 = SystemClock.uptimeMillis();
        applyBars();
        long perfT1 = SystemClock.uptimeMillis();
        final boolean appsFromCache = loadCachedApps();
        long perfT2 = SystemClock.uptimeMillis();
        if (!appsFromCache) loadApps();
        if (moonDesk != null) moonDesk.onAppsChanged(true);   // 月落桌面：应用列表就位后算定周星座 / Dock
        if (zzzSkin) zzzStart();   // 绝区零：生成本次快照 + 开始加载 assets/zzz 页面
        android.util.Log.i("YohakuPerf", "apps " + (SystemClock.uptimeMillis() - perfStart)
                + "ms cache=" + appsFromCache + " bars=" + (perfT1 - perfT0)
                + " load=" + (perfT2 - perfT1));
        // 恢复上次缓存的最新物流通知；通知使用权未开时 map 为空，不影响普通背面
        try { MediaSessionWatcher.load(this); } catch (Exception ignored) { Logs.once("MainActivity.java:607", ignored); }
        registerAppChangeListeners();

        // 读设置（翻面 / 动画 / 特效 / 振动 / 捏合；强调色已在 buildRoot 之前读完）
        autoFlipOn = Settings.autoFlip(this);
        flipMs = Settings.flipMs(this);
        wechatFlipOn = Settings.wechatUnreadFlip(this);
        shippingFlipOn = Settings.shoppingShipping(this);
        animOn = Settings.anim(this);
        videoAutoplayOn = Settings.videoAutoplay(this);
        followSystemPowerSave = Settings.followSystemPowerSave(this);
        powerSaveActive = followSystemPowerSave && isSystemPowerSaveMode();
        refresh60On = Settings.refresh60(this);
        if (refresh60On) applyWindowRefresh60(true, false);
        idleFxOn = Settings.idleFx(this);
        hapticOn = Settings.haptic(this);
        pinchEditOn = Settings.pinchEdit(this);
        pageFx = Settings.pageFx(this);

        // 手机竖屏 4 列、平板 6 列、Mate Xs 2 展开 8 列
        int widthPx = currentWindowWidthPx();
        COLS = calcCols(widthPx);
        PinnedStore.setActiveCols(COLS);
        if (board != null) board.setCols(COLS);
        if (dbgBool("yohaku_reset_all_layouts", false)) {
            PinnedStore.clearAllCols(this);
        }
        android.util.Log.i("YohakuLayout", "cols=" + COLS + " width=" + widthPx);

        ArrayList<TileSpec> perCols = PinnedStore.loadForCols(this, COLS);
        boolean sparse = COLS >= 6 && layoutRightEdge(perCols) <= 4 && !containsWidget(perCols);
        if ((perCols.isEmpty() || sparse) && COLS >= 6) {
            // 展开/平板没有对应布局时，用该形态的默认桌面，不把 4 列布局塞进 8 列左半边
            ArrayList<TileSpec> def = curatedDefaultSpecs();
            specs = def.size() >= 6 ? def : PinnedStore.load(this);
        } else {
            specs = perCols.isEmpty() ? PinnedStore.load(this) : perCols;
        }
        // 全新安装（或旧版本只自动补过 AI 磁贴）时，PinnedStore 里没有任何布局；
        // 必须在 ensureAiTileSeeded() 往空桌面塞 AI 磁贴之前先铺默认布局，否则会被误判成「已有磁贴」。
        SharedPreferences layoutState = getSharedPreferences("yohaku_layout_state", MODE_PRIVATE);
        boolean userCleared = layoutState.getBoolean("cleared", false);
        if (specs.isEmpty() && !userCleared) {
            specs = generateDefaultSpecs(getResources().getDisplayMetrics().heightPixels);
        }
        fitSpecsToCols(specs);
        PinnedStore.save(this, specs);
        sanitizeSpecs();
        normalizeAiTile();
        // 第一次升级/新装：把三个游戏磁贴的 4×2 米游社战绩组件自动补到背面
        int paired = ensureGameWidgetBacks(false);
        android.util.Log.i("YohakuWidget", "game back widgets paired=" + paired);
        cleanupOrphanWidgets();
        if (dbgBool("yohaku_dump_layouts", false)) dumpLayouts();
        // 自愈：只剩时钟/电量/AI 的空桌面（非用户主动清空）恢复默认布局，避免异常状态下白板
        if (!userCleared && !hasAppTiles(specs)) {
            boolean hadAi = hasSpec(TileSpec.AI_ID);
            specs = generateDefaultSpecs(getResources().getDisplayMetrics().heightPixels);
            if (hadAi && !hasSpec(TileSpec.AI_ID)) {
                int[] slot = findFreeSlot(specs, 2, 4, COLS);
                specs.add(new TileSpec(TileSpec.AI_ID, 2, 4, slot[0], slot[1]));
            }
            ensureGameWidgetBacks(false);
            PinnedStore.save(this, specs);
        }
        if (dbgBool("yohaku_dump_layout", false)) {
            android.util.Log.i("YohakuLayout", PinnedStore.encode(specs));
        }
        if (dbgBool("yohaku_set_default_layout", false)) {
            PinnedStore.saveDefault(this, specs);
        }
        if (dbgBool("yohaku_set_default_curated", false)) {
            specs = curatedDefaultSpecs();
            PinnedStore.save(this, specs);
            PinnedStore.saveDefault(this, specs);
        }
        if (dbgBool("yohaku_edit_mode", false)) {
            ui.postDelayed(() -> setEditing(true), 600);
        }
        // 一次性清理：早期验证用的临时视频磁贴
        if (specs.removeIf(t -> "pic_devtest".equals(t.id))) PinnedStore.save(this, specs);
        // RONOVA 皮肤专属：竖版图片磁贴（内置短片），只在第一次进入该皮肤时补一次
        seedRonovaVideoTile();
        SharedPreferences wallPrefs = getSharedPreferences("yohaku_wall", MODE_PRIVATE);
        // 旧版本皮肤会覆盖 wall=0/1/2，默认实际显示皮肤底；升级后把「没有存过」视为皮肤默认，
        // 避免 Ronova/糖果/像素用户一升级变成纯黑。显式选过墨/纸/色的用户仍保留原值。
        wall = wallPrefs.contains("wall") ? wallPrefs.getInt("wall", 0) : 5;
        appsWall = Settings.appsWall(this);
        if (wall == 3) loadBg();
        if (appsWall == 3) loadAppsBg();
        applyWall();
        applyAppsPaneBackground();
        buildBoard();
        android.util.Log.i("YohakuPerf", "board " + (SystemClock.uptimeMillis() - perfStart) + "ms");
        root.post(() -> {
            android.util.Log.i("YohakuPerf",
                    "frame " + (SystemClock.uptimeMillis() - perfStart) + "ms");
            if (appsFromCache) ui.postDelayed(this::refreshAppsFromCache, 900);
            // 首帧已经出来了，再提前把 AI 页面预热好，避免用户一滚到第 9 行只看到透明空壳。
            // 这一步放在首帧之后，不参与冷启动首帧竞争。
            ui.postDelayed(this::preloadAiAfterFirstFrame, 300);
            // 说明：这里原来还有「首帧后 6 秒预热离线语音模型（SherpaAsr.prewarm）」，已删——
            // 实测那 43MB native 内存桌面阶段永远用不上；用户真正点开 AI 输入面板时 showVoicePanel 会现热。
        });
        ensureAiTileSeeded();
        handleWidgetIntent(getIntent());
        // 首帧前用 root 的真实宽度校正列数：华为折叠屏的 DisplayMetrics / screenWidthDp 会返回物理展开宽度
        root.getViewTreeObserver().addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener() {
            @Override public boolean onPreDraw() {
                root.getViewTreeObserver().removeOnPreDrawListener(this);
                int w = root.getWidth();
                int old = COLS;
                applyColsForWidth(w);
                if (old == COLS) writeDebugWidth(w, old, COLS);
                return true;
            }
        });
        // 调试：模拟一次桌面重建，验证所有磁贴数据重载（不改系统分辨率）
        if (dbgBool("yohaku_rebuild_board", false)) {
            ui.postDelayed(this::buildBoard, 1200);
        }
        fxManager = new IdleEffectManager(fxLayer, this::idleCandidates);
        // 调试：直接预览某一种闲置特效（0 方块爆散 / 3 碎块波浪）
        if (dbgHas("yohaku_demo_fx")) {
            int demoFx = dbgInt("yohaku_demo_fx", IdleFxLayer.FX_BLOCK_WAVE);
            ui.postDelayed(() -> demoIdleFx(demoFx), 1500);
        }
        // 应用列表延后到第一次打开再建：81 个图标解码放在启动路径上，冷启动会白屏两秒
        updateClock();
        updateBattery(null);

        // 后台循环统一由 startLoops() 启动、onPause 的 stopLoops() 停止
        startLoops();

        registerReceiver(batteryRx, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        android.content.IntentFilter screenFilter = new android.content.IntentFilter();
        screenFilter.addAction(Intent.ACTION_SCREEN_ON);
        screenFilter.addAction(Intent.ACTION_SCREEN_OFF);
        screenFilter.addAction(Intent.ACTION_USER_PRESENT);
        if (android.os.Build.VERSION.SDK_INT >= 23) {
            screenFilter.addAction(android.os.PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED);
        }
        registerReceiver(screenRx, screenFilter);
        registerPowerSaveReceiver();

        // 13 磁贴真实数据：权限申请（被拒自动降级模拟值）
        java.util.List<String> need = new java.util.ArrayList<>();
        if (checkSelfPermission(
                android.Manifest.permission.READ_SMS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            need.add(android.Manifest.permission.READ_SMS);
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
                checkSelfPermission(
                        android.Manifest.permission.READ_MEDIA_IMAGES) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            need.add(android.Manifest.permission.READ_MEDIA_IMAGES);
        if (checkSelfPermission(
                android.Manifest.permission.READ_CONTACTS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            need.add(android.Manifest.permission.READ_CONTACTS);
        if (checkSelfPermission(
                android.Manifest.permission.READ_CALL_LOG) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            need.add(android.Manifest.permission.READ_CALL_LOG);
        if (checkSelfPermission(
                android.Manifest.permission.READ_CALENDAR) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            need.add(android.Manifest.permission.READ_CALENDAR);
        if (checkSelfPermission(
                android.Manifest.permission.ACCESS_COARSE_LOCATION) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            need.add(android.Manifest.permission.ACCESS_COARSE_LOCATION);
        if (!need.isEmpty()) {
            requestPermissions(
                    need.toArray(new String[0]), 9001);
        }
        // 数据注入（权限可能异步授予，这里先加载一次；授权后再经 onRequestPermissionsResult 重载）
        loadDesignData();
    }

    /** 给设计磁贴注入真实数据（短信/天气/相册），失败降级模拟。
     *  查询与缩略图解码放到单线程执行，回主线程只做 setXxx，避免 buildBoard 卡 UI。 */
    private void loadDesignData() {
        final int gen = ++designDataGen;
        if (dataExec == null) {
            dataExec = java.util.concurrent.Executors.newSingleThreadExecutor(
                    r -> new Thread(r, "yohaku-design-data"));
        }
        try {
            dataExec.execute(() -> {
                SmsData sms;
                Bitmap[] pics;
                String[] contacts;
                boolean contactsGranted;
                String[] events;
                boolean calendarGranted;
                try {
                    sms = readSms();
                    pics = loadGalleryPics();
                    contacts = readContacts();
                    contactsGranted = contacts != null;
                    if (contacts == null) contacts = new String[0];
                    events = readCalendarEvents();
                    calendarGranted = checkSelfPermission(android.Manifest.permission.READ_CALENDAR)
                            == android.content.pm.PackageManager.PERMISSION_GRANTED;
                } catch (Throwable t) {
                    android.util.Log.w("YohakuData", "loadDesignData failed", t);
                    return;
                }
                final SmsData fSms = sms;
                final Bitmap[] fPics = pics;
                final String[] fContacts = contacts;
                final boolean fContactsGranted = contactsGranted;
                final String[] fEvents = events;
                final boolean fCalendarGranted = calendarGranted;
                ui.post(() -> {
                    if (gen != designDataGen || isFinishing() || isDestroyed()) return;
                    applyDesignData(fSms, fPics, fContacts, fContactsGranted, fEvents, fCalendarGranted);
                });
            });
        } catch (Throwable t) {
            android.util.Log.w("YohakuData", "design data executor rejected", t);
        }
    }

    /** 主线程：把已查询好的真实数据注入设计磁贴 */
    private void applyDesignData(SmsData sms, Bitmap[] pics, String[] contacts,
            boolean contactsGranted, String[] events, boolean calendarGranted) {
        // 天气只认 Weather（气象站实况 + Open-Meteo）的数据
        String wt = Weather.temp();
        if (wt == null || wt.isEmpty()) wt = "—";
        String wc = Weather.cond();
        if (wc == null || wc.isEmpty()) wc = "暂无";
        String wa = Weather.air();
        if (wa == null || wa.isEmpty()) wa = "—";
        android.util.Log.d("YohakuData", "contacts=" + contacts.length + " events=" + events.length
                + " weather=" + wt + "/" + wc + " air=" + wa + " icon=" + Weather.icon());
        for (int i = 0; i < board.getChildCount(); i++) {
            View v = board.getChildAt(i);
            if (!(v instanceof TileView)) continue;
            TileView tv = (TileView) v;
            switch (tv.getDesign()) {
                case TileView.DESIGN_SMS:
                    tv.setDesignInfo("短信", sms.unread + " 条");
                    tv.setSmsData(sms.from, sms.text);
                    tv.setBadge(sms.unread);
                    break;
                case TileView.DESIGN_WEATHER:
                    applyWeatherTile(tv, wt, wc, wa, Weather.icon());
                    break;
                case TileView.DESIGN_GALLERY:
                    tv.setGalleryPics(pics);
                    break;
                case TileView.DESIGN_CONTACTS:
                    tv.setDesignInfo(contactTileTitle, contactTileSub);
                    tv.setContactsGranted(contactsGranted);
                    tv.setContactsData(contacts);
                    break;
                case TileView.DESIGN_CALENDAR:
                    tv.setCalendarGranted(calendarGranted);
                    tv.setCalendarEvents(events);
                    break;
            }
        }
    }

    /** 天气磁贴：数据改由 Weather（气象站实况 + Open-Meteo 兜底）提供，有值才刷新 */
    private String lastWeatherSig = "";
    private void refreshWeatherTile() {
        String t = Weather.temp();
        if (t == null || t.isEmpty()) return;
        String c = Weather.cond().isEmpty() ? "暂无" : Weather.cond();
        String wa = Weather.air().isEmpty() ? "—" : Weather.air();
        int ic = Weather.icon();
        String sig = t + "\u0000" + c + "\u0000" + ic + "\u0000" + wa + "\u0000"
                + Weather.city() + "\u0000" + Weather.todayHigh() + "\u0000" + Weather.todayLow()
                + "\u0000" + Weather.tomorrowHigh() + "\u0000" + Weather.tomorrowLow()
                + "\u0000" + Weather.updated();
        if (sig.equals(lastWeatherSig)) return;
        lastWeatherSig = sig;
        for (int i = 0; i < board.getChildCount(); i++) {
            View v = board.getChildAt(i);
            if (v instanceof TileView && ((TileView) v).getDesign() == TileView.DESIGN_WEATHER) {
                applyWeatherTile((TileView) v, t, c, wa, ic);
            }
        }
    }

    /** 天气磁贴正面 + 背面一起注入，翻面时不会只有温度没有地点/预报。 */
    private void applyWeatherTile(TileView tv, String t, String c, String wa, int ic) {
        tv.setDesignInfo("天气", "");   // 温度只在磁贴主绘制里出现一次，避免右下角重复
        tv.setWeatherData(t, c, wa, ic);
        tv.setWeatherForecast(Weather.city(), Weather.todayHigh(), Weather.todayLow(),
                Weather.tomorrowHigh(), Weather.tomorrowLow(), Weather.updated());
    }

    /** 短信数据：读未读 + 最近发件人，拒权限/空库降级模拟 */
    private SmsData readSms() {
        SmsData d = new SmsData();
        d.unread = 0; d.from = ""; d.text = "";
        try {
            if (checkSelfPermission(
                    android.Manifest.permission.READ_SMS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
                return d;
            android.database.Cursor c = getContentResolver().query(
                    android.net.Uri.parse("content://sms/inbox"),
                    new String[]{"address", "body", "read"}, "read=0", null, "date DESC");
            if (c != null) {
                int n = c.getCount();
                if (n > 0 && c.moveToFirst()) {
                    d.unread = n;
                    String addr = c.getString(0);
                    d.from = resolveContactName(addr);
                    d.text = c.getString(1);
                }
                c.close();
            }
        } catch (Exception ignored) { Logs.once("MainActivity.java:906", ignored); }
        return d;
    }
    private String resolveContactName(String addr) {
        if (addr == null) return "未知";
        // 标准 PhoneLookup：能兼容 +86、空格、横线等不同号码写法
        try {
            android.net.Uri lookup = android.net.Uri.withAppendedPath(
                    android.provider.ContactsContract.PhoneLookup.CONTENT_FILTER_URI,
                    android.net.Uri.encode(addr));
            android.database.Cursor lc = getContentResolver().query(
                    lookup,
                    new String[]{android.provider.ContactsContract.PhoneLookup.DISPLAY_NAME},
                    null, null, null);
            if (lc != null && lc.moveToFirst()) {
                String n = lc.getString(0);
                lc.close();
                if (n != null && !n.trim().isEmpty()) return n.trim();
            }
            if (lc != null) lc.close();
        } catch (Throwable ignored) { Logs.once("MainActivity.java:926", ignored); }
        try {
            android.database.Cursor c = getContentResolver().query(
                    android.provider.ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                    new String[]{"display_name"}, "data1=?", new String[]{addr}, null);
            if (c != null && c.moveToFirst()) { String n = c.getString(0); c.close(); return n; }
            if (c != null) c.close();
        } catch (Throwable ignored) { Logs.once("MainActivity.java:934", ignored); }
        return addr;
    }

    /** 通话记录：跨品牌标准 CallLog，未接优先，没未接再看已接通的最近通话 */
    private String[] readCallLogRows(String selection) {
        java.util.ArrayList<String> out = new java.util.ArrayList<>();
        java.util.HashSet<String> seen = new java.util.HashSet<>();
        android.database.Cursor c = null;
        try {
            c = getContentResolver().query(
                    android.provider.CallLog.Calls.CONTENT_URI,
                    new String[]{android.provider.CallLog.Calls.NUMBER,
                            android.provider.CallLog.Calls.CACHED_NAME},
                    selection, null,
                    android.provider.CallLog.Calls.DATE + " DESC");
            if (c != null) {
                int numIdx = c.getColumnIndex(android.provider.CallLog.Calls.NUMBER);
                int nameIdx = c.getColumnIndex(android.provider.CallLog.Calls.CACHED_NAME);
                while (numIdx >= 0 && c.moveToNext() && out.size() < 3) {
                    String number = c.getString(numIdx);
                    if (number == null || number.trim().isEmpty()) continue;
                    String digits = number.replaceAll("[^0-9+]", "");
                    if (digits.isEmpty() || !seen.add(digits)) continue;
                    String name = nameIdx >= 0 ? c.getString(nameIdx) : null;
                    if (name == null || name.trim().isEmpty() || name.trim().equals(number)) {
                        String resolved = resolveContactName(number);
                        name = resolved == null || resolved.equals(number) ? "陌生号码" : resolved;
                    }
                    out.add(name.trim() + "|" + maskPhone(number));
                }
            }
        } catch (Throwable ignored) { Logs.once("MainActivity.java:966", ignored); } finally {
            if (c != null) c.close();
        }
        return out.toArray(new String[0]);
    }

    /** 通讯录磁贴：优先未接来电，其次最近接通的通话，最后才退回通讯录 */
    private String[] readContacts() {
        contactTileTitle = "联系人";
        contactTileSub = "";
        if (checkSelfPermission(android.Manifest.permission.READ_CALL_LOG)
                == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            String[] missed = readCallLogRows(
                    android.provider.CallLog.Calls.TYPE + "="
                            + android.provider.CallLog.Calls.MISSED_TYPE);
            if (missed.length > 0) {
                contactTileTitle = "未接来电";
                contactTileSub = "";
                writeContactDebug("calllog=missed rows=" + missed.length);
                return missed;
            }
            String[] recent = readCallLogRows(
                    "(" + android.provider.CallLog.Calls.TYPE + "="
                            + android.provider.CallLog.Calls.INCOMING_TYPE + " OR "
                            + android.provider.CallLog.Calls.TYPE + "="
                            + android.provider.CallLog.Calls.OUTGOING_TYPE + ") AND "
                            + android.provider.CallLog.Calls.DURATION + ">0");
            if (recent.length > 0) {
                contactTileTitle = "最近通话";
                contactTileSub = "";
                writeContactDebug("calllog=recent rows=" + recent.length);
                return recent;
            }
            writeContactDebug("calllog=empty");
        }
        return readAddressBookContacts();
    }

    /** 通讯录磁贴：读取真实联系人（最多 3 个），格式 name|138****2211 */
    private String[] readAddressBookContacts() {
        java.util.ArrayList<String> out = new java.util.ArrayList<>();
        if (checkSelfPermission(android.Manifest.permission.READ_CONTACTS)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            writeContactDebug("granted=false");
            return null;   // 未授权：磁贴显示“去授权通讯录”
        }
        Throwable err = null;
        android.database.Cursor c = null;
        int rawRows = 0;
        try {
            // 不指定 projection / sortOrder：部分厂商的 Phone Provider 对 data1/display_name 排序会返回空
            c = getContentResolver().query(
                    android.provider.ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                    null, null, null, null);
            if (c != null) {
                rawRows = c.getCount();
                int nameIdx = c.getColumnIndex(
                        android.provider.ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME);
                int numIdx = c.getColumnIndex(
                        android.provider.ContactsContract.CommonDataKinds.Phone.NUMBER);
                while (nameIdx >= 0 && numIdx >= 0 && c.moveToNext() && out.size() < 3) {
                    String name = c.getString(nameIdx);
                    String number = c.getString(numIdx);
                    if (name == null || name.trim().isEmpty()) continue;
                    name = name.trim();
                    boolean dup = false;
                    for (String row : out) if (row.startsWith(name + "|")) { dup = true; break; }
                    if (dup) continue;
                    out.add(name + "|" + maskPhone(number));
                }
            }
        } catch (Throwable t) {
            err = t;
        } finally {
            if (c != null) c.close();
        }

        // 兜底：Phone 表为空时，从联系人表取有号码的人，再查号码
        if (out.isEmpty()) {
            android.database.Cursor cc = null;
            try {
                cc = getContentResolver().query(
                        android.provider.ContactsContract.Contacts.CONTENT_URI,
                        new String[]{android.provider.ContactsContract.Contacts._ID,
                                android.provider.ContactsContract.Contacts.DISPLAY_NAME},
                        android.provider.ContactsContract.Contacts.HAS_PHONE_NUMBER + "=1",
                        null, null);
                while (cc != null && cc.moveToNext() && out.size() < 3) {
                    long id = cc.getLong(0);
                    String name = cc.getString(1);
                    if (name == null || name.trim().isEmpty()) continue;
                    String trimmed = name.trim();
                    boolean dup = false;
                    for (String row : out) if (row.startsWith(trimmed + "|")) { dup = true; break; }
                    if (dup) continue;
                    android.database.Cursor pc = null;
                    try {
                        pc = getContentResolver().query(
                                android.provider.ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                                new String[]{android.provider.ContactsContract.CommonDataKinds.Phone.NUMBER},
                                android.provider.ContactsContract.CommonDataKinds.Phone.CONTACT_ID + "=?",
                                new String[]{String.valueOf(id)}, null);
                        if (pc != null && pc.moveToFirst()) {
                            String number = pc.getString(0);
                            if (number != null && !number.trim().isEmpty()) {
                                out.add(trimmed + "|" + maskPhone(number));
                            }
                        }
                    } catch (Throwable ignored) { Logs.once("MainActivity.java:1075", ignored); } finally {
                        if (pc != null) pc.close();
                    }
                }
            } catch (Throwable t) {
                if (err == null) err = t;
            } finally {
                if (cc != null) cc.close();
            }
        }
        writeContactDebug("granted=true raw=" + rawRows + " rows=" + out.size()
                + (err == null ? "" : " error=" + err.getClass().getSimpleName()));
        return out.toArray(new String[0]);
    }

    private void writeContactDebug(String text) {
        try {
            java.io.File dir = getExternalFilesDir(null);
            if (dir == null) return;
            java.io.FileWriter w = new java.io.FileWriter(new java.io.File(dir, "debug_contacts.txt"), false);
            w.write(text + "\n");
            w.close();
        } catch (Throwable ignored) { Logs.once("MainActivity.java:1098", ignored); }
    }

    /** 日历磁贴：接下来两条日程，格式 「11-19 14:00  会议」 */
    private String[] readCalendarEvents() {
        java.util.ArrayList<String> out = new java.util.ArrayList<>();
        if (checkSelfPermission(android.Manifest.permission.READ_CALENDAR)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            return new String[0];
        }
        try {
            android.database.Cursor c = getContentResolver().query(
                    android.provider.CalendarContract.Events.CONTENT_URI,
                    new String[]{"title", "dtstart", "allDay"},
                    "dtstart>=? AND deleted=0",
                    new String[]{String.valueOf(System.currentTimeMillis())},
                    "dtstart ASC");
            if (c != null) {
                while (c.moveToNext() && out.size() < 2) {
                    String title = c.getString(0);
                    long start = c.getLong(1);
                    boolean allDay = c.getInt(2) != 0;
                    if (title == null || title.trim().isEmpty()) title = "（无标题）";
                    String time = allDay ? "全天"
                            : new java.text.SimpleDateFormat("MM-dd HH:mm",
                                    java.util.Locale.getDefault()).format(new java.util.Date(start));
                    out.add(time + "  " + title.trim());
                }
                c.close();
            }
        } catch (Exception ignored) { Logs.once("MainActivity.java:1129", ignored); }
        return out.toArray(new String[0]);
    }

    private String maskPhone(String raw) {
        if (raw == null) return "";
        String digits = raw.replaceAll("[^0-9]", "");
        if (digits.length() >= 7) {
            return digits.substring(0, 3) + "****" + digits.substring(digits.length() - 4);
        }
        return raw;
    }
    private static class SmsData { int unread; String from, text; }

    /** 相册图片：读媒体库最近 4 张缩略图，拒权限/空库返回 null（降级纯色块） */
    private Bitmap[] loadGalleryPics() {
        java.util.List<Bitmap> list = new java.util.ArrayList<>();
        try {
            boolean ok = android.os.Build.VERSION.SDK_INT >= 33
                    ? checkSelfPermission(android.Manifest.permission.READ_MEDIA_IMAGES)
                        == android.content.pm.PackageManager.PERMISSION_GRANTED
                    : checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE)
                        == android.content.pm.PackageManager.PERMISSION_GRANTED;
            // 没授权也要继续走下面的 assets 兜底，至少让图库磁贴有内容，而不是空白
            if (ok) {
            android.database.Cursor c = getContentResolver().query(
                    android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                    new String[]{android.provider.MediaStore.Images.Media._ID},
                    null, null, android.provider.MediaStore.Images.Media.DATE_ADDED + " DESC");
            if (c != null) {
                int count = Math.min(4, c.getCount());
                for (int i = 0; i < count && c.moveToNext(); i++) {
                    long id = c.getLong(0);
                    Bitmap b = android.provider.MediaStore.Images.Thumbnails.getThumbnail(
                            getContentResolver(), id,
                            android.provider.MediaStore.Images.Thumbnails.MINI_KIND, null);
                    if (b != null) list.add(b);
                }
                c.close();
            }
            }   // ok
        } catch (Exception ignored) { Logs.once("MainActivity.java:1170", ignored); }
        if (list.isEmpty()) {
            // 降级：从 assets/tiles/gallery/ 读 4 张内嵌缩略图
            for (int i = 1; i <= 4; i++) {
                try {
                    android.content.res.AssetManager am = getAssets();
                    java.io.InputStream is = am.open("tiles/gallery/" + i + ".jpg");
                    Bitmap b = android.graphics.BitmapFactory.decodeStream(is);
                    is.close();
                    if (b != null) list.add(b);
                } catch (Exception ignored) { Logs.once("MainActivity.java:1180", ignored); }
            }
        }
        return list.isEmpty() ? null : list.toArray(new Bitmap[0]);
    }

    @Override
    public void onConfigurationChanged(android.content.res.Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        // 绝区零：竖横屏由 WebView 页面自己按宽高比切换（竖屏以人物为中心、横屏显示应用列表），
        // 原生磁贴列数不用重算
        if (zzzSkin) return;
        // 配置回调时窗口还没重新布局，等一帧再按 root 的实际宽度切换列数；再补一次防首帧宽度未更新
        if (root != null) {
            root.post(() -> applyColsForWidth(root.getWidth()));
            root.post(() -> root.requestApplyInsets());   // 导航方式切换后重算底部留白
            root.postDelayed(() -> applyColsForWidth(root.getWidth()), 120);
        }
    }

    /** 按真实窗口宽度切换列数，并保存/恢复该列数对应的布局。 */
    private void applyColsForWidth(int widthPx) {
        if (widthPx <= 0 || board == null) return;
        int newCols = calcCols(widthPx);
        if (newCols == COLS) {
            if (board.cols() != newCols) {
                board.setCols(newCols);
                buildBoard();
            }
            return;
        }
        PinnedStore.saveForCols(this, specs, COLS);
        int oldCols = COLS;
        COLS = newCols;
        PinnedStore.setActiveCols(newCols);
        board.setCols(newCols);
        ArrayList<TileSpec> saved = PinnedStore.loadForCols(this, newCols);
        boolean sparse = newCols >= 6 && layoutRightEdge(saved) <= 4 && !containsWidget(saved);
        if (!saved.isEmpty() && !sparse) {
            specs = saved;
            fitSpecsToCols(specs);
        } else {
            // 没有该形态的存档（或存档其实是 4 列布局）时，用新形态的默认桌面
            ArrayList<TileSpec> def = curatedDefaultSpecs();
            if (def.size() >= 6) {
                specs = def;
            } else {
                specs = copyAll(specs);
                repackInOrder(specs);
            }
        }
        ensureGameWidgetBacks(false);
        PinnedStore.save(this, specs);
        buildBoard();
        if (startScroll != null) startScroll.scrollTo(0, 0);
        android.util.Log.i("YohakuLayout", "cols " + oldCols + " -> " + newCols + " @ " + widthPx);
        writeDebugWidth(widthPx, oldCols, newCols);
    }

    private void writeDebugWidth(int rootW, int oldCols, int newCols) {
        try {
            java.io.File dir = getExternalFilesDir(null);
            if (dir == null) return;
            java.io.File f = new java.io.File(dir, "debug_width.txt");
            java.io.FileWriter w = new java.io.FileWriter(f, false);
            w.write("rootWidth=" + rootW
                    + "\noldCols=" + oldCols
                    + "\nnewCols=" + newCols
                    + "\ndisplayWidthPixels=" + getResources().getDisplayMetrics().widthPixels
                    + "\nscreenWidthDp=" + getResources().getConfiguration().screenWidthDp
                    + "\ndensity=" + getResources().getDisplayMetrics().density
                    + "\nwindowMetrics=" + getWindowManager().getCurrentWindowMetrics().getBounds().width()
                    + "\nstartPane=" + (startPane == null ? -1 : startPane.getWidth())
                    + "\nstartScroll=" + (startScroll == null ? -1 : startScroll.getWidth())
                    + "\nboard=" + (board == null ? -1 : board.getWidth())
                    + "\nboardCols=" + (board == null ? -1 : board.cols())
                    + "\n");
            w.close();
        } catch (Throwable ignored) { Logs.once("MainActivity.java:1258", ignored); }
    }

    /** 不改系统分辨率，只按 4/6/8 列各算一遍默认布局，检查填格与重叠 */
    private void dumpLayouts() {
        int oldCols = COLS;
        StringBuilder sb = new StringBuilder();
        try {
            for (int c : new int[]{4, 6, 8}) {
                COLS = c;
                ArrayList<TileSpec> def = curatedDefaultSpecs();
                int cells = 0;
                for (TileSpec t : def) cells += t.span * t.rowSpan;
                int rows = maxRowOf(def);
                boolean overlap = layoutHasOverlap(def);
                sb.append("cols=").append(c)
                        .append(" tiles=").append(def.size())
                        .append(" rows=").append(rows)
                        .append(" cells=").append(cells)
                        .append(" expected=").append(c * rows)
                        .append(" blanks=").append(Math.max(0, c * rows - cells))
                        .append(" overlap=").append(overlap)
                        .append('\n');
            }
            java.io.File dir = getExternalFilesDir(null);
            if (dir != null) {
                java.io.FileWriter w = new java.io.FileWriter(new java.io.File(dir, "debug_layouts.txt"), false);
                w.write(sb.toString());
                w.close();
            }
        } catch (Throwable ignored) { Logs.once("MainActivity.java:1289", ignored); } finally {
            COLS = oldCols;
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == 9001) {
            loadDesignData();   // 授权后重载真实数据
            if (checkSelfPermission(android.Manifest.permission.ACCESS_COARSE_LOCATION)
                    == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                Weather.invalidate();
                Weather.refresh(this, () -> runOnUiThread(() -> {
                    paintClock();
                    refreshWeatherTile();
                }));
            }
        } else if (requestCode == REQ_ZZZ_CAL) {
            zzzPushCalendar();   // CH.04 日程：授权结果回来 → 重新读今日日程推给页面（拒绝则页面显示空态 + 授权按钮）
        } else if (requestCode == AiLive2DView.REQ_AUDIO) {
            boolean granted = grantResults != null && grantResults.length > 0
                    && grantResults[0] == PackageManager.PERMISSION_GRANTED;
            if (granted) {
                AiLive2DView ai = findAiView();
                if (ai != null) ai.onVoicePermissionGranted();
            } else {
                AiLive2DView ai = findAiView();
                if (ai != null) ai.onVoicePermissionDenied();
                toast("没有麦克风权限，语音对话用不了");
            }
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (deviceBlocked) return;
        githubUpdateUiActive = true;
        handleVpnIntent(getIntent());
        // 回到桌面（可见状态）兜底一次后台在线守护：首次冷启动若被 Android 12+ 拦截了前台服务启动，这里补上
        DropGuardService.sync(this);
        boolean powerChanged = refreshPowerSaveState();
        if (powerChanged && settingsOpen) refreshSettings();
        // 窗口每次回到前台都重新声明一次，避免系统把显示模式切回 120Hz。
        if (refresh60On) applyWindowRefresh60(true, false);
        updateClock();
        if (zzzSkin) zzzPushCalendar();   // CH.04 日程：从系统日历新建页返回 / 回桌面时刷新今日日程
        refreshVpnTiles();
        autoRefreshSubscriptionIfDue();
        checkRole();
        if (!powerSaveActive) {
            try { MediaSessionWatcher.refresh(this); } catch (Exception ignored) { Logs.once("MainActivity.java:1336", ignored); }
        }
        if (root != null) {
            // 从外部应用/壁纸预览/锁屏返回时，窗口背景可能被系统重置。
            // 桌面和全部应用页各自重新声明一次，避免皮肤底被系统壁纸顶掉。
            applyWall();
            applyAppsPaneBackground();
        }
        if (!zzzSkin) setBoardPaused(false);   // 绝区零皮肤：原生磁贴全程 GONE，保持暂停，别把设计动效/播放动效重新拉起来空转
        if (aiView != null) aiView.setScreenOff(false);
        startLoops();
        updateAnimPlayback();
        if (root != null) root.requestApplyInsets();   // 回到桌面时重新读取导航栏/手势区
        updateStatusBar();
        // 从安装器/设置页返回时，即使包广播被 ROM 吞掉，也在回到桌面后补扫一次。
        // 这里不能只在 appsDirty 时扫：广播丢失时 appsDirty 会一直是 false。
        //
        // 但「每次都强制重扫」有个代价：reloadApps 里 sanitizeSpecs/adoptStandaloneMihoyoWidgets
        // 若返回 true 就会 buildBoard() → removeAllViews()，把整桌磁贴连同 AI 的 WebView 一起重建。
        // 正常按 Home 回桌面时应用集合并没变，所以这里只做一次**廉价**的包数比对：
        // 数量一致就不打断桌面，交给各处的包广播与长按刷新兜底。
        appsDirty = true;
        if (!appSetMaybeChanged()) {
            appsDirty = false;
            if (!appReloadPosted) scheduleAppReload(1500);   // 仍然轻扫一次，但不抢首帧
        } else if (!appReloadPosted) {
            scheduleAppReload(100);
        }
        if (fxManager != null) {
            if (idleFxOn && !powerSaveActive && !zzzSkin) {
                fxManager.start();
                fxManager.setActive(pane == PANE_START && !editing && !settingsOpen);
            } else {
                fxManager.stop();
                fxManager.setActive(false);
            }
        }
        // 绝区零：WebView 恢复 + 刷新一帧数据（最近启动 / 电量 / 天气 / 已装应用）
        if (zzzView != null) {
            zzzPushSnapshots();
            zzzView.onHostResume();
            zzzNewsTick();   // 回到桌面：过期的快讯立刻补一次（TTL 10 分钟，未过期不发请求）
        }
        // 余白投送：没给「显示在其他应用上层」时首次回桌面自动跳一次授权页；
        // 从系统授权页返回后，设置页里的投送开关/权限状态要跟着刷新
        DropFlash.maybeAskOverlay(this);
        if (settingsOpen) refreshSettings();
        // GitHub：回到桌面后稍等首帧，再检查新版本（30 分钟节流）。检查结果回来时若已切走，存成 pending。
        if (root != null) {
            if (pendingGithubUpdate != null) {
                final GithubUpdate.Release pending = pendingGithubUpdate;
                pendingGithubUpdate = null;
                root.post(() -> showGithubUpdate(pending));
            }
            root.postDelayed(this::autoCheckGithubUpdate, 1500);
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (deviceBlocked) return;
        // 部分厂商在弹窗/权限框结束后会把状态栏还回来，重新隐藏一次
        if (hasFocus) updateStatusBar();
    }

    @Override
    protected void onPause() {
        super.onPause();
        githubUpdateUiActive = false;
        if (deviceBlocked) return;
        activityResumed = false;
        // 进后台：停掉所有定时器、翻面、设计动效与视频解码，别在别人应用上面继续画
        stopLoops();
        setBoardPaused(true);
        if (fxManager != null) fxManager.stop();
        // WebView 不在 TileView.setPaused 的管辖范围里；切到别的应用时显式停掉，
        // 否则 Live2D 的 rAF/WebGL 可能在后台继续画。
        if (aiView != null) aiView.setScreenOff(true);
        // 绝区零：进后台停掉立绘视频解码与页面轮询
        if (zzzView != null) zzzView.onHostPause();
        // 空月之歌：离开桌面（拉起别的应用等）停掉投送星轨特效（同绝区零 setHostActive(false)）
        if (moonDesk != null) moonDesk.hideDropFx();
        if (moonVideo != null) moonVideo.setActive(false);   // 进后台停掉全部应用页动态壁纸解码（并回落静态底图）
        // 离开桌面就把 60Hz 窗口请求释放，让系统/下一个应用按自己的策略走。
        if (refresh60On) applyWindowRefresh60(false, false);
    }

    @Override
    protected void onNewIntent(android.content.Intent intent) {
        super.onNewIntent(intent);
        if (deviceBlocked) return;
        setIntent(intent);
        handleWidgetIntent(intent);
        handleVpnIntent(intent);
    }

    /**
     * 系统内存回调：桌面不可见（UI_HIDDEN）或进程内存吃紧（RUNNING_LOW/CRITICAL）时，
     * 把「可再生」的内存全部丢掉——回桌面或用到时都会自动重建，不改变任何功能与显示。
     */
    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (deviceBlocked) return;
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN
                || level == android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW
                || level == android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL) {
            trimCaches(level);
        }
    }

    /** 释放可再生内存：图标位图 LRU / 取色·边界·样式缓存 / ZZZ 图标 dataURL 内存副本 / WebView 渲染缓存 / 闲置语音模型 */
    private void trimCaches(int level) {
        try {
            iconCache.evictAll();
            clearAppListIcons();
            tintCache.clear();
            boundsCache.clear();
            styleCache.clear();
            verCache.clear();
            // ZZZ 图标 dataURL 内存副本（~1.6MB）：落盘缓存还在，下次 zzzAppsArray 自动从 files/zzz_icon_cache.json 读回（实测 13~17ms）
            if (!zzzIconsDirty) {
                zzzIconCache.clear();
                zzzGameCache.clear();
                zzzDiskLoaded = false;
            }
            if (zzzView != null) zzzView.trimMemory();
            // 语音模型（常驻 native ~43MB）：桌面不可见且 5 分钟没用过才回收，系统内存告急直接收；正在识别/预热时 releaseIdle 自己会跳过
            boolean urgent = level == android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW
                    || level == android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL;
            SherpaAsr.releaseIdle(urgent ? 0L : 5 * 60 * 1000L);
        } catch (Throwable t) {
            Logs.once("MainActivity.java:trimCaches", t);
        }
    }

    /**
     * 绝区零皮肤专用：原生磁贴板整屏 GONE（被 ZzzSkinView 盖住），把磁贴持有的位图引用和共享图标/素材缓存放掉，
     * 实测可释放 Bitmap ~14.5MB。切回其它皮肤走 recreate() 整板重建，不会再用到这些旧引用；
     * 磁贴只丢位图、不 recycle（iconCache 里可能有同一张位图被别处引用）。
     */
    private void releaseHiddenTiles() {
        try {
            if (board != null) {
                for (int i = 0; i < board.getChildCount(); i++) {
                    View v = board.getChildAt(i);
                    if (v instanceof TileView) ((TileView) v).dropHiddenBitmaps();
                }
            }
            iconCache.evictAll();
            clearAppListIcons();
            TileAssets.trimAll();
        } catch (Throwable t) {
            Logs.once("MainActivity.java:releaseHiddenTiles", t);
        }
    }

    /** 从浏览器 / 分享面板直接打开 vless:// 等链接时导入节点 */
    private void handleVpnIntent(Intent intent) {
        if (intent == null || !Intent.ACTION_VIEW.equals(intent.getAction())) return;
        Uri data = intent.getData();
        if (data == null) return;
        String scheme = data.getScheme();
        if (scheme == null) return;
        String low = scheme.toLowerCase(Locale.ROOT);
        if (!low.equals("vless") && !low.equals("vmess")
                && !low.equals("trojan") && !low.equals("ss")) return;
        String raw = data.toString();
        intent.setData(null);
        final VpnManager.Profile p;
        try {
            p = VpnManager.parse(raw);
        } catch (Exception e) {
            String m = e.getMessage();
            toast("节点无效：" + (m == null ? "格式不正确" : m));
            return;
        }
        StringBuilder msg = new StringBuilder();
        msg.append("来自外部链接的 VPN 节点：\n");
        msg.append("名称：").append(p.name == null || p.name.trim().isEmpty() ? "未命名节点" : p.name.trim()).append('\n');
        msg.append("协议：").append(p.protocol).append(" · ").append(p.host).append(':').append(p.port).append('\n');
        if (VpnManager.configured(this)) {
            msg.append("\n导入后会替换当前保存的节点/订阅配置。");
        }
        new AlertDialog.Builder(this)
                .setTitle("导入 VPN 节点")
                .setMessage(msg.toString())
                .setPositiveButton("导入并连接", (d, w) -> importVpnNode(raw, true))
                .setNeutralButton("仅导入", (d, w) -> importVpnNode(raw, false))
                .setNegativeButton("取消", null)
                .show();
    }

    private void importVpnNode(String raw, boolean connectAfter) {
        try {
            VpnManager.Profile p = VpnManager.save(this, raw);
            toast("已导入 VPN 节点：" + p.name);
            refreshVpnTiles();
            if (connectAfter) connectVpn();
        } catch (Exception e) {
            String m = e.getMessage();
            toast("节点无效：" + (m == null ? "格式不正确" : m));
        }
    }

    private void handleWidgetIntent(android.content.Intent intent) {
        if (intent == null) return;
        if (intent.getBooleanExtra("yohaku_widget_settings", false)) {
            ui.postDelayed(this::openWidgetSettings, 900);
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (deviceBlocked) return;
        stopLoops();
        designDataGen++;
        clearAppListIcons();
        if (dataExec != null) {
            try { dataExec.shutdownNow(); } catch (Exception ignored) { Logs.once("MainActivity.java:1477", ignored); }
            dataExec = null;
        }
        if (widgetHost != null) {
            try { widgetHost.stopListening(); } catch (Exception ignored) { Logs.once("MainActivity.java:1481", ignored); }
        }
        // AI 的 WebView 是跨 buildBoard 复用的，TileView 分离时不会销毁它，必须在这里收尾
        if (aiView != null) { aiView.destroy(); aiView = null; }
        if (zzzView != null) { zzzView.destroy(); zzzView = null; }
        try { unregisterReceiver(batteryRx); } catch (Exception ignored) { Logs.once("MainActivity.java:1486", ignored); }
        try { unregisterReceiver(powerSaveRx); } catch (Exception ignored) { Logs.once("MainActivity.java:1487", ignored); }
        unregisterAppChangeListeners();
        try { unregisterReceiver(screenRx); } catch (Exception ignored) { Logs.once("MainActivity.java:1489", ignored); }
        ui.removeCallbacksAndMessages(null);
    }

    // ================= 后台循环（onResume 启动 / onPause 停止） =================

    private void startLoops() {
        if (loopsRunning) return;
        loopsRunning = true;
        stopLoopCallbacks();
        ui.postDelayed(powerLoop, 60000);
        ui.postDelayed(uiSyncLoop, 3000);
        ui.postDelayed(mediaLoop, 15000);
        ui.postDelayed(flipLoop, 3200);
        ui.postDelayed(clockLoop, powerSaveActive ? 180 * 1000 : 90 * 1000);
    }

    private void stopLoops() {
        loopsRunning = false;
        stopLoopCallbacks();
    }

    private void stopLoopCallbacks() {
        ui.removeCallbacks(powerLoop);
        ui.removeCallbacks(uiSyncLoop);
        ui.removeCallbacks(mediaLoop);
        ui.removeCallbacks(flipLoop);
        ui.removeCallbacks(clockLoop);
        ui.removeCallbacks(clockBackEnd);
    }

    /** 统一暂停/恢复桌面上所有磁贴的循环动画（视频、设计动效、播放器脉冲） */
    private void setBoardPaused(boolean paused) {
        if (board == null) return;
        for (int i = 0; i < board.getChildCount(); i++) {
            View v = board.getChildAt(i);
            if (v instanceof TileView) ((TileView) v).setPaused(paused);
        }
    }

    /** 灭屏 / Doze / 省电：桌面不可见时把循环、动画、视频、AI 一起停掉，亮屏再恢复。 */
    private final android.content.BroadcastReceiver screenRx = new android.content.BroadcastReceiver() {
        @Override public void onReceive(android.content.Context c, android.content.Intent i) {
            String a = i == null ? null : i.getAction();
            if (android.content.Intent.ACTION_USER_PRESENT.equals(a)) {
                // 解锁后部分 ROM 会把窗口背景重置成系统壁纸；按当前页面重新压一遍皮肤/图片底。
                setScreenPaused(false);
                applyWall();
                applyAppsPaneBackground();
                updateStatusBar();
                updateClock();   // 解锁即查一次天气：过期就走 Weather.refresh → 回调把新值推给绝区零页面
                return;
            }
            boolean off = android.content.Intent.ACTION_SCREEN_OFF.equals(a);
            if (android.content.Intent.ACTION_SCREEN_ON.equals(a)) off = false;
            else if (android.os.Build.VERSION.SDK_INT >= 23
                    && android.os.PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED.equals(a)) {
                android.os.PowerManager pm = (android.os.PowerManager) getSystemService(POWER_SERVICE);
                off = pm != null && pm.isDeviceIdleMode();
            } else if (!android.content.Intent.ACTION_SCREEN_ON.equals(a)
                    && !android.content.Intent.ACTION_SCREEN_OFF.equals(a)
                    && !(android.os.Build.VERSION.SDK_INT >= 23
                            && android.os.PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED.equals(a))) {
                return;
            }
            setScreenPaused(off);
        }
    };

    private void setScreenPaused(boolean off) {
        if (off == screenOffPaused) return;
        screenOffPaused = off;
        Logs.d("Power", off ? "screen off/doze: loops+board+AI paused" : "screen on: resumed");
        if (off) {
            stopLoops();
            setBoardPaused(true);
            if (fxManager != null) fxManager.stop();
            if (aiView != null) aiView.setScreenOff(true);
        } else if (activityResumed) {
            startLoops();
            if (!zzzSkin) setBoardPaused(false);   // 绝区零皮肤下磁贴保持暂停（不可见，别空转）
            if (aiView != null) aiView.setScreenOff(false);
        }
    }

    private void powerTick() {
        if (!loopsRunning) return;
        boolean powerChanged = refreshPowerSaveState();   // 广播漏掉时的兜底，顺带覆盖部分厂商的省电开关
        if (powerChanged && settingsOpen) refreshSettings();
        updateClock();
        ui.postDelayed(powerLoop, powerSaveActive ? 120000 : 60000);
    }

    // UI 侧 1.2s 刷新：只读本地缓存字段，不查询系统媒体会话
    private void uiSyncTick() {
        if (!loopsRunning) return;
        // 省电（绝区零皮肤）：整屏是 WebView，原生磁贴/播放条/微信角标全不可见，全部跳过，只留 2 分钟一次慢心跳
        if (zzzSkin) { ui.postDelayed(uiSyncLoop, 120000); return; }
        syncNowPlaying();
        syncWechatUnread();
        refreshWeatherTile();
        // 桌面一直开着时 onResume 不再触发，靠这里兜底（subscriptionDue 自带 6h 节流，
        // 每 1.2s 调用一次只是一次 SP 读取，不会产生网络请求）
        autoRefreshSubscriptionIfDue();
        // 省电时把界面数据同步降到 8 秒一次，不做逐帧级刷新
        ui.postDelayed(uiSyncLoop, powerSaveActive ? 15000 : 3000);
    }

    // 系统媒体会话查询：每 8 秒兜底查一次（内部还有 8s 节流）
    private void mediaTick() {
        if (!loopsRunning) return;
        if (zzzSkin) { ui.postDelayed(mediaLoop, 120000); return; }   // 省电：绝区零皮肤不查系统媒体会话
        if (!powerSaveActive) {
            try { MediaSessionWatcher.refresh(MainActivity.this); } catch (Exception ignored) { Logs.once("MainActivity.java:1601", ignored); }
        }
        ui.postDelayed(mediaLoop, powerSaveActive ? 45000 : 15000);
    }

    private void flipTick() {
        if (!loopsRunning) return;
        if (zzzSkin) { ui.postDelayed(flipLoop, 60000); return; }   // 省电：绝区零皮肤下原生磁贴翻面/刷新全停
        refreshVpnTiles();
        // 播放中的磁贴若还翻在背面（时序错位/手动翻过），这里复位回正面，别让它卡在背面
        if (flippedTile != null && flippedTile.isPlayerActive() && flippedTile.isBackShown()) {
            flippedTile.setFlipped(false);
            flippedTile = null;
        }
        long now = SystemClock.elapsedRealtime();
        // 游戏背面组件比普通背面多停一会儿，避免刚翻过来就被翻走
        if (flipHoldUntil > now) {
            ui.postDelayed(flipLoop, Math.max(1200L, flipHoldUntil - now));
            return;
        }
        if (flipHoldUntil > 0) flipHoldUntil = 0L;
        // 手动翻到游戏背面看米游社战绩时，给它 14 秒操作时间，别被随机翻面抢走
        if (gameBackShowing) {
            ui.postDelayed(flipLoop, Math.max(1200L, flipMs));
            return;
        }
        // 微信未读消息面有独立的 9 秒停留时间，期间不抢它的翻面
        if (wechatBackShowing) {
            ui.postDelayed(flipLoop, Math.max(1200L, flipMs));
            return;
        }
        // 正在背面的购物磁贴：物流通知更新后下一拍直接换内容，不额外翻一次
        if (flippedTile != null && flippedTile.isBackShown() && shippingFlipOn
                && flippedTile.getTag() instanceof String
                && MediaSessionWatcher.shipping((String) flippedTile.getTag()) != null) {
            try { applyBackFace(flippedTile); } catch (Exception ignored) { Logs.once("MainActivity.java:1636", ignored); }
        }
        if (autoFlipOn && !powerSaveActive && !liveTiles.isEmpty() && !editing
                && pane == PANE_START && !settingsOpen && !dragging
                && tutOverlay == null && guideOverlay == null) {
            if (flippedTile != null) flippedTile.setFlipped(false);
            // 随机挑一块翻（跳过上一块，避免同一块连着翻）
            java.util.ArrayList<TileView> pool = new java.util.ArrayList<>();
            for (TileView t : liveTiles) {
                if (t == flippedTile) continue;
                // 正在显示播放界面的磁贴不参与翻面：用户要盯着封面/进度看，翻走就断了
                if (t.isPlayerActive()) continue;
                // 微信磁贴只有「未读翻面」这一种背面
                if (MediaSessionWatcher.WECHAT_PKG.equals(t.getTag())
                        && (!wechatFlipOn || MediaSessionWatcher.wechatUnread <= 0)) {
                    continue;
                }
                pool.add(t);
            }
            if (!pool.isEmpty()) {
                TileView next = pool.get(flipRnd.nextInt(pool.size()));
                applyBackFace(next);
                flippedTile = next;
                next.setFlipped(true);
                TileSpec ns = specById((String) next.getTag());
                if (ns != null && ns.hasBackWidget()) {
                    flipHoldUntil = SystemClock.elapsedRealtime() + 6500L;
                }
            }
        }
        long wait = flipMs;
        if (flipHoldUntil > 0) {
            wait = Math.max(1200L, flipHoldUntil - SystemClock.elapsedRealtime());
        }
        ui.postDelayed(flipLoop, wait);
    }

    // 时钟磁贴：自己翻背面看「日历 + 天气」，停 18 秒翻回；不占用随机翻面池
    private void clockTick() {
        if (!loopsRunning) return;
        if (zzzSkin) { ui.postDelayed(clockLoop, 60000); return; }   // 省电：绝区零皮肤不需要原生时钟磁贴翻背面（天气刷新由 powerTick 的 updateClock 兜着）
        boolean ok = pane == PANE_START && !editing && !settingsOpen && clockTile != null
                && !clockBackShowing && guideOverlay == null && !powerSaveActive;
        if (ok) {
            try {
                paintClock();
            } catch (Throwable t) {
                android.util.Log.i("YOHK_FLIP", "paintClock threw: " + t);
            }
            clockBackShowing = true;
            clockTile.setFlipped(true);
            ui.removeCallbacks(clockBackEnd);
            ui.postDelayed(clockBackEnd, 18000);
        }
        ui.postDelayed(clockLoop, 45 * 1000);
    }

    /** 时钟背面 18 秒到点：期间磁贴可能已被删除/重建，必须判空 */
    private void clockBackEndTick() {
        clockBackShowing = false;
        if (clockTile != null) clockTile.setFlipped(false);
    }

    // ================= 结构 =================

    private LinearLayout buildRonovaHeader() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(22), dp(14), dp(22), dp(10));
        box.setClickable(false);
        box.setFocusable(false);

        LinearLayout line = new LinearLayout(this);
        line.setOrientation(LinearLayout.HORIZONTAL);
        line.setGravity(Gravity.CENTER_VERTICAL);

        TextView brand = new TextView(this);
        brand.setText("余白");
        brand.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
        brand.setTextColor(0xFFEADFD8);
        brand.setTypeface(Typeface.create("serif", Typeface.NORMAL));
        brand.setLetterSpacing(0.18f);
        brand.setShadowLayer(dp(8), 0, 0, 0x66C8102E);
        line.addView(brand);

        TextView slash = new TextView(this);
        slash.setText(" / ");
        slash.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
        slash.setTextColor(0x66F24A6B);
        slash.setPadding(dp(2), 0, dp(2), 0);
        line.addView(slash);

        TextView latin = new TextView(this);
        latin.setText("YOHAKU");
        latin.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 10);
        latin.setTextColor(0xFFB9A9A5);
        latin.setLetterSpacing(0.42f);
        latin.setPadding(0, dp(2), 0, 0);
        line.addView(latin);
        box.addView(line);

        LinearLayout subLine = new LinearLayout(this);
        subLine.setOrientation(LinearLayout.HORIZONTAL);
        subLine.setGravity(Gravity.CENTER_VERTICAL);
        subLine.setPadding(0, dp(3), 0, 0);

        View rule = new View(this);
        GradientDrawable rg = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{0xCCC8102E, 0x00C8102E});
        rule.setBackground(rg);
        subLine.addView(rule, new LinearLayout.LayoutParams(dp(26), dp(1)));

        TextView sub = new TextView(this);
        sub.setText("死之执政 · RONOVA");
        sub.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 8.5f);
        sub.setTextColor(0xFFF24A6B);
        sub.setLetterSpacing(0.20f);
        sub.setPadding(dp(8), 0, 0, 0);
        subLine.addView(sub);
        box.addView(subLine);
        return box;
    }

    private LinearLayout buildMoonHeader() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(22), dp(14), dp(22), dp(10));
        box.setClickable(false);
        box.setFocusable(false);

        LinearLayout line = new LinearLayout(this);
        line.setOrientation(LinearLayout.HORIZONTAL);
        line.setGravity(Gravity.CENTER_VERTICAL);

        TextView mark = new TextView(this);
        mark.setText("☾");
        mark.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 19);
        mark.setTextColor(0xFFB9DBFF);
        mark.setShadowLayer(dp(10), 0, 0, 0xAA6FAEFF);
        mark.setPadding(0, 0, dp(7), dp(2));
        line.addView(mark);

        TextView brand = new TextView(this);
        brand.setText("余白");
        brand.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
        brand.setTextColor(0xFFEAF3FF);
        brand.setTypeface(Typeface.create("serif", Typeface.NORMAL));
        brand.setLetterSpacing(0.18f);
        brand.setShadowLayer(dp(8), 0, 0, 0x885A8FE0);
        line.addView(brand);

        TextView slash = new TextView(this);
        slash.setText(" / ");
        slash.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
        slash.setTextColor(0x997FB8F0);
        slash.setPadding(dp(2), 0, dp(2), 0);
        line.addView(slash);

        TextView latin = new TextView(this);
        latin.setText("YOHAKU");
        latin.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 10);
        latin.setTextColor(0xFF9FC2EA);
        latin.setLetterSpacing(0.42f);
        latin.setPadding(0, dp(2), 0, 0);
        line.addView(latin);
        box.addView(line);

        LinearLayout subLine = new LinearLayout(this);
        subLine.setOrientation(LinearLayout.HORIZONTAL);
        subLine.setGravity(Gravity.CENTER_VERTICAL);
        subLine.setPadding(0, dp(3), 0, 0);

        View rule = new View(this);
        GradientDrawable rg = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{0xCC7FB8F0, 0x007FB8F0});
        rule.setBackground(rg);
        subLine.addView(rule, new LinearLayout.LayoutParams(dp(26), dp(1)));

        TextView sub = new TextView(this);
        sub.setText("空月之歌 · SONG OF THE WELKIN MOON");
        sub.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 8.5f);
        sub.setTextColor(0xFF8FC0F5);
        sub.setLetterSpacing(0.16f);
        sub.setPadding(dp(8), 0, 0, 0);
        subLine.addView(sub);
        box.addView(subLine);
        return box;
    }

    private void buildRoot() {
        root = new FrameLayout(this);
        if (ronovaSkin) {
            root.setBackground(new RonovaBackdrop(this));
            // 独立的底图 View：部分 ROM 在窗口透明后不会重绘 root 背景，
            // 导致壁纸引擎的静态画面从磁贴缝隙透出来；用子 View 保证桌面始终有底。
            ronovaBase = new View(this);
            ronovaBase.setBackground(new RonovaWallpaper(this));
            root.addView(ronovaBase, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT));
        } else if (moonSkin) {
            // 空月之歌桌面改由 MoonDeskView 整页自绘「月落 · 周星座」（无磁贴），
            // 不再铺 25fps 动态月壁纸 + 双份底图，省电也省一次全屏烘焙。
            root.setBackgroundColor(0xFF05091C);
        } else if (candySkin) {
            root.setBackground(new CandyBackdrop());
        } else {
            root.setBackgroundColor(lightSkin ? 0xFFF5F7FB : (pixelSkin ? 0xFF0B0B16 : Color.BLACK));
        }

        startPane = new FrameLayout(this);
        startScroll = new ScrollView(this);
        startScroll.setVerticalScrollBarEnabled(false);
        startScroll.setClipToPadding(true);
        startScroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        startScroll.setOnScrollChangeListener((v, x, y, oldX, oldY) -> {
            if (fastScrollBar != null && fastScrollBar.getVisibility() == View.VISIBLE
                    && fastScrollBar instanceof FastScrollBar) {
                ((FastScrollBar) fastScrollBar).updateThumb();
            }
            updateAnimPlayback();   // 离屏动画停掉，进屏再播
            ensureAiVisible();       // AI 磁贴进屏后才创建 WebView
        });
        board = new TileBoard(this);
        board.setCols(COLS);
        // 编辑态点空白处：取消当前选中（磁贴自己消费点击，空白落到父容器）
        board.setOnClickListener(v -> {
            if (editing && selectedTile != null) clearSelection();
        });
        // 桌面空白处长按：直接打开设置（磁贴自己消费长按，不会冲突）
        board.setOnLongClickListener(v -> {
            if (!editing) {
                showSettings();
                return true;
            }
            return false;
        });
        startPane.setOnClickListener(v -> {
            if (editing && selectedTile != null) clearSelection();
        });
        startPane.setOnLongClickListener(v -> {
            if (!editing) {
                showSettings();
                return true;
            }
            return false;
        });
        startScroll.addView(board, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        startPane.addView(startScroll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // 闲置特效覆盖层：盖在桌面上，可跨磁贴绘制（ScrollView 单 child 限制，故挂 startPane）
        fxLayer = new IdleFxLayer(this);
        startPane.addView(fxLayer, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // 编辑态右侧快速滚动条：磁贴多时拖它直接翻到底部
        fastScrollBar = new FastScrollBar(this);
        FrameLayout.LayoutParams fslp = new FrameLayout.LayoutParams(
                dp(28), ViewGroup.LayoutParams.MATCH_PARENT);
        fslp.gravity = Gravity.TOP | Gravity.END;
        fastScrollBar.setVisibility(View.GONE);
        startPane.addView(fastScrollBar, fslp);

        // ---- 空月之歌 · 无磁贴「月落」桌面（周星座）----
        // 该皮肤不用磁贴：磁贴板保留在布局里但不显示，桌面整页交给 MoonDeskView 自绘。
        if (moonSkin) {
            moonDesk = new MoonDeskView(this, new MoonDeskView.Host() {
                @Override public List<AppInfo> allApps() { return allApps; }
                @Override public Bitmap iconOf(AppInfo a) { return MainActivity.this.iconOf(a); }
                @Override public List<AppInfo> topApps(int n) {
                    return moonApps != null ? moonApps.topDeskApps(n) : new ArrayList<AppInfo>();
                }
                @Override public void onLaunch(AppInfo a) {
                    if (a == null) return;
                    if (moonApps != null) moonApps.noteLaunch(a.pkg);
                    launch(a);
                }
                @Override public void onOpenApps() { showApps(); }
                @Override public void onOpenSettings() { showSettings(); }
                @Override public boolean hapticEnabled() { return Settings.haptic(MainActivity.this); }
            });
            startPane.addView(moonDesk, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            startScroll.setVisibility(View.GONE);
            fxLayer.setVisibility(View.GONE);
            fastScrollBar.setVisibility(View.GONE);
        }

        // 背景图层：相册图片背景铺在最底层（startPane 本身透明），压不到磁贴
        bgImage = new ImageView(this);
        bgImage.setScaleType(ImageView.ScaleType.CENTER_CROP);
        bgImage.setVisibility(View.GONE);
        root.addView(bgImage, 0, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        appPane = buildAppPane();
        appPane.setVisibility(View.GONE);

        toolbar = (LinearLayout) buildToolbar();
        toolbar.setVisibility(View.GONE);

        editBall = buildEditBall();
        FrameLayout.LayoutParams ballLp = new FrameLayout.LayoutParams(dp(52), dp(52));
        ballLp.gravity = Gravity.TOP | Gravity.START;
        ballLp.leftMargin = dp(18);
        ballLp.topMargin = dp(22);
        editBall.setVisibility(View.GONE);

        rolePill = new TextView(this);
        rolePill.setText("设为默认桌面");
        rolePill.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
        rolePill.setTextColor(0xFF111114);
        rolePill.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        rolePill.setPadding(dp(18), dp(10), dp(18), dp(10));
        GradientDrawable pill = new GradientDrawable();
        pill.setColor(0xFFFFFFFF);
        pill.setCornerRadius(dp(22));
        rolePill.setBackground(pill);
        rolePill.setOnClickListener(v -> requestHome());
        rolePill.setVisibility(View.GONE);

        FrameLayout.LayoutParams plp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        plp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        plp.bottomMargin = dp(26);

        root.addView(startPane, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        if (ronovaSkin) {
            ronovaHeader = buildRonovaHeader();
            FrameLayout.LayoutParams rhLp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rhLp.gravity = Gravity.TOP;
            root.addView(ronovaHeader, rhLp);
        }
        // 空月之歌：页眉已并入 MoonDeskView 自绘 HUD（余白 YOHAKU · 空月之歌 · MOONFALL / 月落），不再叠 View 页眉
        root.addView(appPane, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        root.addView(toolbar, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(editBall, ballLp);
        root.addView(rolePill, plp);

        // 若娜瓦专属切页过渡层：盖在磁贴页 / 顶栏 / 全部应用页之上，settingsPane 之下
        if (ronovaSkin) {
            ronovaPageFx = new RonovaPageFxView(this);
            root.addView(ronovaPageFx, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
        // 空月之歌专属切页过渡层：同样盖在页面之上、settingsPane 之下
        if (moonSkin) {
            moonPageFx = new MoonPageFxView(this);
            root.addView(moonPageFx, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
        // 绝区零 · 新艾利都终端：整屏 WebView 层，盖在原生桌面之上、settingsPane 之下。
        // 原生桌面/应用页保留在布局里只为不让各处字段引用 NPE，全部 GONE 停跑。
        if (zzzSkin) {
            zzzView = new ZzzSkinView(this, zzzHost);
            root.addView(zzzView, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            startPane.setVisibility(View.GONE);
            appPane.setVisibility(View.GONE);
            toolbar.setVisibility(View.GONE);
            editBall.setVisibility(View.GONE);
            rolePill.setVisibility(View.GONE);
        }

        settingsPane = new FrameLayout(this);
        settingsPane.setBackgroundColor(moonSkin ? 0xFF05091C : 0xFF0A0A0C);
        settingsPane.setVisibility(View.GONE);
        settingsPane.setClickable(true);        // 空白不穿透到桌面磁贴
        settingsPane.setFocusable(true);
        root.addView(settingsPane);   // z 最上层，覆盖桌面

        root.setOnApplyWindowInsetsListener((v, insets) -> {
            Insets b = insets.getInsets(WindowInsets.Type.systemBars());
            Insets g = insets.getInsets(WindowInsets.Type.systemGestures());
            Insets mg = insets.getInsets(WindowInsets.Type.mandatorySystemGestures());
            Insets ime = insets.getInsets(WindowInsets.Type.ime());
            realTop = b.top;
            insetBottom = b.bottom;
            // 手势返回区/底部 Home 区：用于区分“系统手势”和“应用内横滑”
            gestureLeft = Math.max(g.left, mg.left);
            gestureRight = Math.max(g.right, mg.right);
            gestureBottom = Math.max(g.bottom, mg.bottom);
            // 桌面常态隐藏状态栏：顶部 padding 归零，磁贴顶到屏幕上沿
            insetTop = (pane == PANE_START && !editing && !settingsOpen) ? 0 : realTop;
            insetIme = ime.bottom;
            // 三键导航栏 / 全面屏手势条：都把可点内容抬到它上方，壁纸仍铺底
            availH = getResources().getDisplayMetrics().heightPixels - insetTop - desktopBottomInset();
            applyInsets();
            if (!boardFilled) {
                boardFilled = true;
                if (specs.isEmpty()) {
                    specs = generateDefaultSpecs(availH);
                    PinnedStore.save(this, specs);
                    buildBoard();
                }
            }
            return insets;
        });

        if (pixelSkin) {
            hudTop = new TextView(this);
            hudTop.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 9);
            hudTop.setTypeface(android.graphics.Typeface.MONOSPACE);
            hudTop.setTextColor(0xFF22E1FF);
            hudTop.setBackgroundColor(0xCC0B0B16);
            hudTop.setPadding(dp(10), dp(5), dp(10), dp(5));
            hudTop.setText("YOHAKU // DESKTOP");
            FrameLayout.LayoutParams htp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            htp.gravity = Gravity.TOP;
            root.addView(hudTop, htp);

            hudBottom = new TextView(this);
            hudBottom.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 9);
            hudBottom.setTypeface(android.graphics.Typeface.MONOSPACE);
            hudBottom.setTextColor(0xFFA09CC8);
            hudBottom.setBackgroundColor(0xCC0B0B16);
            hudBottom.setPadding(dp(10), dp(4), dp(10), dp(4));
            hudBottom.setText("SKIN: PIXEL PLANET // 01   ·   YOHAKU OS v" + versionName());
            FrameLayout.LayoutParams hbp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            hbp.gravity = Gravity.BOTTOM;
            root.addView(hudBottom, hbp);
        }
        setContentView(root);
        applyInsets();
        // 首启欢迎页（四套皮肤选择）与各皮肤专属新手引导统一由 maybeShowGuide 调度
        root.post(this::maybeShowGuide);
    }

    // ================= 新手引导 =================

    private static final String PREF_GUIDE = "yohaku_guide";

private void maybeShowGuide() {
        if (dbgBool("yohaku_preview_default", false)) {
            root.post(this::showDefaultPreview);
            return;
        }
        if (dbgBool("yohaku_show_guide", false)) {
            showWelcome();
            return;
        }
        SharedPreferences p = getSharedPreferences(PREF_GUIDE, MODE_PRIVATE);
        if (p.getBoolean("pending_skin_guide", false)) {
            p.edit().putBoolean("pending_skin_guide", false).commit();
            showSkinGuide(Settings.skin(this));
            return;
        }
        if (!p.getBoolean("done", false)) {
            if (p.getBoolean("welcome_done", false)) showSkinGuide(Settings.skin(this));
            else showWelcome();
            return;
        }
        // 空月之歌 / 新艾利都终端没有磁贴，不再套用磁贴聚光灯教程
        if (!zzzSkin && !moonSkin) maybeShowTutorial();
    }

    private void attachGuideOverlay(FrameLayout overlay) {
        overlay.setOnApplyWindowInsetsListener((v, insets) -> {
            Insets bars = insets.getInsets(WindowInsets.Type.systemBars());
            v.setPadding(0, bars.top + dp(6), 0, tutorialSafeBottom(bars.bottom) + dp(4));
            return insets;
        });
        guideOverlay = overlay;
        root.addView(overlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        WindowInsets wi = root.getRootWindowInsets();
        if (wi != null) {
            Insets bars = wi.getInsets(WindowInsets.Type.systemBars());
            overlay.setPadding(0, bars.top + dp(6), 0, tutorialSafeBottom(bars.bottom) + dp(4));
        }
        root.requestApplyInsets();
    }

    /**
     * 平板 / 桌面模式下系统任务栏会占住屏幕底部一条很宽的触控区域。
     * 引导底部按钮统一留出安全区：手机按系统栏 inset 收起，平板至少留 160dp。
     */
    private int tutorialSafeBottom(int systemBottom) {
        int bottom = systemBottom;
        android.content.res.Configuration c = getResources().getConfiguration();
        // 仅平板 / 桌面模式留 160dp（任务栏在底部）；折叠屏展开 2200×2480（704×794dp）不是桌面，
        // 不能误加 160dp 把欢迎页/引导按钮顶到屏幕中段。
        boolean tabletLike = c.smallestScreenWidthDp >= 480
                && (c.screenWidthDp >= 1000 || c.screenHeightDp >= 1000);
        if (tabletLike) {
            bottom = Math.max(bottom, dp(160));
        }
        return bottom;
    }

    /** 首启欢迎页：四套皮肤缩略图 + 名称，点选即切换皮肤并进入该皮肤的专属引导。 */
    private void showWelcome() {
        if (guideOverlay != null) return;
        stopIdleFx();
        guideSkin = "";
        guidePagesData = null;
        guideDots = null;
        guideBullets = null;

        FrameLayout overlay = new FrameLayout(this);
        overlay.setBackground(new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0xFF070B14, 0xFF101B33, 0xFF080D18}));
        overlay.setClickable(true);
        overlay.setFocusable(true);

        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        sv.setVerticalScrollBarEnabled(false);
        sv.setClipToPadding(false);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(22), dp(28), dp(22), dp(22));

        TextView brand = new TextView(this);
        brand.setText("余白 YOHAKU  ·  欢迎");
        brand.setTextColor(0xFF8FB4FF);
        brand.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11);
        brand.setLetterSpacing(0.2f);
        brand.setTypeface(Typeface.DEFAULT_BOLD);
        content.addView(brand);

        TextView title = new TextView(this);
        title.setText("选一套你喜欢的皮肤");
        title.setTextColor(0xFFFFFFFF);
        title.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 27);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setLineSpacing(dp(2), 1.1f);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.topMargin = dp(10);
        content.addView(title, tlp);

        TextView sub = new TextView(this);
        sub.setText("四套皮肤共用同一份桌面布局与素材。点一张卡片，就直接切换到那套皮肤，并开始它专属的详细新手引导；之后可在「设置 → 皮肤」随时更换。");
        sub.setTextColor(0xFFB7C2D8);
        sub.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13.5f);
        sub.setLineSpacing(dp(4), 1.18f);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = dp(10);
        content.addView(sub, slp);

        int screenW = root != null && root.getWidth() > 0
                ? root.getWidth() : getResources().getDisplayMetrics().widthPixels;
        int maxGrid = Math.min(screenW - dp(40), dp(560));
        int gap = dp(12);
        int cellW = (maxGrid - gap) / 2;
        int previewH = Math.min(dp(188), Math.round(cellW * 1.16f));
        if (previewH < dp(120)) previewH = dp(120);

        String[][] skins = {
                {Settings.SKIN_CANDY, "钴蓝秩序", "默认 · 磁贴桌面"},
                {Settings.SKIN_RONOVA, "若娜瓦", "赤月 · 命之座星图"},
                {Settings.SKIN_MOON, "空月之歌", "月落 · 无磁贴桌面"},
                {Settings.SKIN_ZZZ, "新艾利都终端", "绝区零 · 频道终端"}
        };
        LinearLayout grid = new LinearLayout(this);
        grid.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(
                maxGrid, ViewGroup.LayoutParams.WRAP_CONTENT);
        glp.gravity = Gravity.CENTER_HORIZONTAL;
        glp.topMargin = dp(22);
        content.addView(grid, glp);

        for (int row = 0; row < 2; row++) {
            LinearLayout rowView = new LinearLayout(this);
            rowView.setOrientation(LinearLayout.HORIZONTAL);
            rowView.setGravity(Gravity.CENTER_HORIZONTAL);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (row > 0) rlp.topMargin = gap;
            grid.addView(rowView, rlp);
            for (int col = 0; col < 2; col++) {
                final int idx = row * 2 + col;
                final String skinKey = skins[idx][0];
                LinearLayout cell = new LinearLayout(this);
                cell.setOrientation(LinearLayout.VERTICAL);
                cell.setGravity(Gravity.CENTER_HORIZONTAL);
                cell.setClickable(true);
                cell.setFocusable(true);
                cell.setContentDescription("选择皮肤：" + skins[idx][1]);

                SkinThumbView thumb = new SkinThumbView(this, skinKey);
                cell.addView(thumb, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, previewH));
                TextView name = new TextView(this);
                name.setText(skins[idx][1]);
                name.setTextColor(0xFFFFFFFF);
                name.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
                name.setTypeface(Typeface.DEFAULT_BOLD);
                name.setGravity(Gravity.CENTER);
                LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                nlp.topMargin = dp(9);
                cell.addView(name, nlp);
                TextView desc = new TextView(this);
                desc.setText(skins[idx][2]);
                desc.setTextColor(0xFF8B96AD);
                desc.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11);
                desc.setGravity(Gravity.CENTER);
                LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                dlp.topMargin = dp(2);
                cell.addView(desc, dlp);

                cell.setOnClickListener(v -> selectSkinFromWelcome(skinKey));
                cell.setOnTouchListener((v, ev) -> {
                    int a = ev.getActionMasked();
                    if (a == MotionEvent.ACTION_DOWN) {
                        v.animate().scaleX(0.97f).scaleY(0.97f)
                                .setDuration(animOn ? 90 : 1).start();
                    } else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
                        v.animate().scaleX(1f).scaleY(1f)
                                .setDuration(animOn ? 150 : 1).start();
                    }
                    return false;
                });
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                if (col == 1) clp.leftMargin = gap;
                rowView.addView(cell, clp);
                if (animOn) {
                    cell.setAlpha(0f);
                    cell.setTranslationY(dp(14));
                    cell.animate().alpha(1f).translationY(0f)
                            .setStartDelay(50 + idx * 45)
                            .setDuration(300)
                            .setInterpolator(new android.view.animation.DecelerateInterpolator())
                            .start();
                }
            }
        }

        TextView foot = new TextView(this);
        foot.setText("进入桌面后：设置 → 新手引导 可随时重看这套引导");
        foot.setTextColor(0xFF74809A);
        foot.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11);
        foot.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        flp.topMargin = dp(20);
        content.addView(foot, flp);

        sv.addView(content, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        overlay.addView(sv, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        overlay.setAlpha(0f);
        attachGuideOverlay(overlay);
        overlay.animate().alpha(1f).setDuration(animOn ? 260 : 1).start();
    }

    private void selectSkinFromWelcome(String skin) {
        SharedPreferences p = getSharedPreferences(PREF_GUIDE, MODE_PRIVATE);
        p.edit().putBoolean("welcome_done", true).commit();
        if (skin.equals(Settings.skin(this))) {
            if (guideOverlay != null) {
                root.removeView(guideOverlay);
                guideOverlay = null;
            }
            showSkinGuide(skin);
        } else {
            p.edit().putBoolean("pending_skin_guide", true).commit();
            Settings.setSkin(this, skin);
            recreate();
        }
    }

    private String skinLabel(String skin) {
        if (Settings.SKIN_RONOVA.equals(skin)) return "若娜瓦";
        if (Settings.SKIN_MOON.equals(skin)) return "空月之歌";
        if (Settings.SKIN_ZZZ.equals(skin)) return "新艾利都终端";
        return "钴蓝秩序";
    }

    /** 每套皮肤按自己的桌面与操作逻辑分别写详细引导；每条 = {标题, 导语, 要点1..N}。 */
    private String[][] skinGuidePages(String skin) {
        if (Settings.SKIN_RONOVA.equals(skin)) {
            return new String[][]{
                    {"赤月之下的若娜瓦桌面",
                            "若娜瓦是深黑与赤红交织的皮肤。桌面仍是可自由编排的磁贴网格，与钴蓝秩序共用同一份布局，切换皮肤不会丢磁贴。",
                            "首次进入若娜瓦会自动补一个 2×4 竖版短片磁贴（内置短片循环播放），可拖动换位。",
                            "点按磁贴打开应用；时钟、天气、日历等大磁贴闲置时会自动翻面显示背面信息。",
                            "应用、图片、视频与小组件都能钉成任意大小；长按磁贴改尺寸 / 翻面 / 锁定 / 移除。",
                            "长按桌面空白处或进星图点右上角「设置」，可切换皮肤、壁纸、权限与省电。"},
                    {"桌面手势与编辑",
                            "若娜瓦桌面的手势与磁贴桌面一致；区别在全部应用页换成「命之座 · 七元素星图」，横滑用于切换元素星图。",
                            "在桌面左滑进入命之座星图，右滑回到磁贴桌面。",
                            "双指捏合进入编辑：拖动换位、拖动边角改尺寸；顶部编辑栏点磁贴展开，拖动时自动收起、松手展开。",
                            "编辑栏可点「收起」或拖动右下悬浮球；长按磁贴出菜单，长按空白打开设置。",
                            "进入星图后，左右横滑是切换七元素星图，返回桌面请点左上返回箭头或系统返回键。"},
                    {"命之座 · 七元素星图",
                            "全部应用页是一张按火、水、风、雷、草、冰、岩七元素排布的星图：每个星点代表一个应用，底部是七枚元素印。",
                            "点星点直接启动应用；点底部元素印或左右横滑切换七元素星图。",
                            "顶部「唤名」搜索框支持按应用名、拼音或元素名称查找；右上角「设置」进入余白设置。",
                            "拖星到元素印可把应用改归到其它元素，归属会记住；适合按自己的习惯重新分星域。",
                            "长按星点进入「缔约」：可多选星点、聚合拖动到元素印，再点「加为磁贴」「卸除」或「取消」。"},
                    {"壁纸、投送与皮肤",
                            "若娜瓦的桌面壁纸与全部应用页壁纸各自独立设置，命之座星图会在壁纸上罩一层半透明暗纱，保证星点清晰。",
                            "背景设置里分别选择「桌面壁纸」或「全部应用页壁纸」：相册图片 / 系统壁纸 / 皮肤默认。",
                            "相册图片按原比例居中裁切铺满，不会拉伸变形；命之座页同样使用等比铺满的壁纸。",
                            "余白投送收到图片或文件会自动存到「下载/余白投送」，小浮窗预览；多图以宫格显示，点浮窗进图片编辑，贴边可滑走关闭，5 分钟无操作自动消失。",
                            "设置里可随时切换四套皮肤；壁纸与布局互不覆盖，换肤不丢当前桌面。"},
                    {"设置、权限与省电",
                            "长按桌面空白处，或在命之座星图右上角点「设置」，都能打开余白设置。",
                            "通知使用权让磁贴显示正在播放的音乐、视频与购物物流；短信 / 相册权限用于读取真实内容。",
                            "设为默认桌面后按 Home 键返回；华为 / 荣耀等限制第三方桌面的系统，可保留图标从应用列表打开。",
                            "「跟随系统省电」开启后，系统省电时会自动暂停动画、翻面与轮询，退出省电自动恢复。",
                            "设置底部「联系我」可复制 QQ、发邮件或打开 GitHub；「新手引导」可随时重看这套引导。"}
            };
        }
        if (Settings.SKIN_MOON.equals(skin)) {
            return new String[][]{
                    {"月落桌面 · 无磁贴的星夜",
                            "空月之歌没有磁贴。整页是自绘的「月落 · 周星座」：大钟、日期、天气、远月电量与小月历都融进夜空。",
                            "桌面轮播 12 页，每页 = 一个星座 × 角色（哥伦比娅）；默认停在当前 ISO 周对应星座，每周一 00:00 自动换下一座。",
                            "左右滑跟手翻页、松手吸附；页头显示本周星座与角色名，周刻度标出十二座进度。",
                            "点右上远月有彩蛋：月晕涟漪、月屑星火、流星雨与轮换台词；空白处长按打开设置。",
                            "系统「移除动画」或省电模式下，角色退回静态、动效全停、翻页瞬切。"},
                    {"桌面手势与常用应用",
                            "月落桌面不摆磁贴，常用应用以星弧与底部泊位呈现；进出全部应用页改为上下滑。",
                            "星弧 6 个应用 = 近 7 天使用频率 Top 6（竖屏在角色下方星弧，横屏绕角色成椭圆星轨），每周首次算定后锁定整周。",
                            "点星弧图标直接启动应用；点底部 Dock 泊位启动常驻应用。",
                            "点底注「上滑 · 全部应用」或向上滑进入全部应用页；在全部应用页下滑空白处（或点返回键）回月落桌面。",
                            "全部应用页返回键顺序：先收搜索 → 再退分类 → 最后回月落桌面。"},
                    {"全部应用 · 星轨过境",
                            "全部应用页是「星轨过境」：月落主视觉夜空之下，一道正拱星轨托住常用应用星点，底部是分类与当前主应用标题。",
                            "底部中央大标题显示当前最常用应用名与「01 / 06」；星轨最多坐 6 个高频应用，点星点直接启动。",
                            "长按星点弹出菜单，可选择「添加到桌面」或「卸载」。",
                            "点底部分类 tab 切换分类；右侧 24 字母轨可点按或拖动快速跳字母。",
                            "左右滑或点标题两侧 ‹ › 翻页；顶栏放大镜展开搜索，月牙返回，齿轮打开设置。"},
                    {"壁纸、投送与皮肤",
                            "空月之歌全部应用页使用「月落」主视觉底图，按 cover 等比铺满并以月核为锚点，手机、平板、横竖屏都会自动重排而不变形。",
                            "桌面壁纸与全部应用页壁纸分开设置：相册图片 / 系统壁纸 / 皮肤默认；相册图片同样等比居中裁切，不拉伸。",
                            "投送照片到达时：远月上空播放「延时星轨」，右侧出现「新文件」牌；只做接收特效，不把照片铺成皮肤壁纸。",
                            "收到文件自动存「下载/余白投送」，浮窗预览、多图宫格、点浮窗编辑、贴边滑走关闭、5 分钟无操作自动消失。",
                            "设置里可切换四套皮肤；空月之歌的星夜底图与月落桌面会随皮肤自动恢复。"},
                    {"设置、权限与省电",
                            "长按月落桌面空白处，或在全部应用页顶栏点齿轮，打开余白设置。",
                            "通知使用权让磁贴与状态显示正在播放的音乐 / 视频；短信与相册权限用于读取真实内容。",
                            "设为默认桌面后按 Home 返回；华为 / 荣耀等限制第三方桌面的机型，可保留图标从应用列表打开。",
                            "省电或系统「移除动画」时，月落角色与星轨动效会暂停，翻页改为瞬切，退出后恢复。",
                            "设置底部「联系我」可复制 QQ、发邮件或打开 GitHub；「新手引导」可随时重看这套引导。"}
            };
        }
        if (Settings.SKIN_ZZZ.equals(skin)) {
            return new String[][]{
                    {"欢迎来到新艾利都终端",
                            "整屏游戏化皮肤：黑底、橙红海报与纸白档案的双极世界，界面交给 WebView 自绘，横竖屏与折叠屏都会自动重排。",
                            "主页面有四个频道：CH.01 今日、CH.02 游戏、CH.03 工具 · 档案、CH.04 绳网推送。",
                            "左右滑动、点右侧方块分页器或底部提示切换频道；每个频道底部都有「上滑 · 全部应用」入口。",
                            "这是个性皮肤：壁纸固定为皮肤原画，不会被相册图片或投送照片铺成桌面壁纸。",
                            "整屏元素按游戏界面逻辑操作，点按钮、卡片、立绘都有对应的动作或跳转。"},
                    {"CH.01 今日 · 常用应用",
                            "CH.01 是大钟、实时天气、电量、通告条与 6 个常用应用卡的今日桌面。",
                            "点常用应用卡直接启动；长按任意常用应用卡约 0.5 秒打开更换面板，选中的应用会立即替换该槽位并保存。",
                            "通告条滚动播报新艾利都快讯；右上角显示电量、温度与日期。",
                            "收到投送照片会出现「隔空投送 · RECEIVED」收图牌：点整块收图牌进入投送文件管理，点「移除照片」只移除收图牌。",
                            "投送特效期间天气条有彩虹渐变，右侧空白处显示「新文件」贴纸，关闭弹窗或切走页面才停止。"},
                    {"CH.02–CH.04 · 游戏 / 工具 / 绳网",
                            "CH.02 游戏：2×2 游戏封面，按最近启动排序，点封面启动游戏。",
                            "CH.03 工具 · 档案：4×2 工具格（含「设置」快捷方式）、近 7 天启动统计 TOP5 与柱状图、设备与皮肤卡（电量 / 内存 / 存储 / 分辨率 / 版本）。",
                            "CH.04 绳网推送：推送（全部 / Fairy精选 / 求助信息，聚合多个新闻来源，点开阅读原文）、情报板（独立绳网帖子 / 求助筛选）、日程（读取系统日历，没有日程就留空，左侧绿色区块中间的「+」可直接添加日程）。",
                            "收到投送时，CH.02–CH.04 底部「上滑 · 全部应用」栏同样播放彩虹渐变与扫光，右侧显示「新文件」。"},
                    {"CH.05 · 全部应用（代理人终端）",
                            "从任意频道底部「上滑 · 全部应用」或向上滑进入 CH.05；左上返回箭头或下滑可回到主页面。",
                            "左侧是仪玄（墨形影踪）的录屏动态立绘：点立绘或底部「全部 / 最近 / 收藏」胶囊，会播放录屏里的切换动作并切换应用分类。",
                            "横屏：右侧是游戏原版面板应用列表与分页，点应用启动；竖屏 / 折叠外屏：不显示右侧列表，下方变为 8×2 应用格分页。",
                            "点左上「代理人攻略」查看仪玄档案说明；点「影画 0/6」徽章可打开余白设置。",
                            "应用图标随分类切换：全部 / 最近 / 收藏，点按即可直接打开。"},
                    {"设置、投送与权限",
                            "打开余白设置：CH.05 的「影画 0/6」徽章，或 CH.03 工具格里的「设置」快捷方式。",
                            "设置里可切换钴蓝秩序 / 若娜瓦 / 空月之歌 / 新艾利都终端，管理投送文件、通知使用权、短信与相册权限、省电模式与新手引导重看。",
                            "余白投送收到文件自动存「下载/余白投送」，小浮窗预览，多图宫格，点浮窗编辑，贴边滑走关闭，5 分钟自动消失。",
                            "把余白设为默认桌面后按 Home 返回；华为 / 荣耀等限制第三方桌面的系统可保留图标从应用列表打开。",
                            "设置底部「联系我」可复制 QQ、发邮件或打开 GitHub；所有引导都能跳过并随时重看。"}
            };
        }
        return new String[][]{
                {"欢迎来到钴蓝秩序",
                        "默认的钴蓝秩序是一张可自由编排的磁贴桌面：冷灰蓝底、白卡圆角，时钟、电量、天气、日历和常用应用已经排好。",
                        "点按磁贴即可打开应用；正在播放的视频磁贴，右半区是播放控制。",
                        "应用、图片、视频、时钟、天气、AI 小组件都能钉成任意大小的磁贴。",
                        "时钟、天气、日历等大磁贴闲置时会自动翻面，背面显示日程、天气或更多信息。",
                        "全新安装会直接铺好默认磁贴布局；之后可在设置里恢复默认或把当前布局存为默认。"},
                {"手势与桌面编辑",
                        "桌面上三种手势最常用：左滑进全部应用，双指捏合进编辑，长按呼出菜单。",
                        "左滑进入全部应用、右滑回到桌面；也可点底部「全部应用」栏进入。",
                        "双指捏合进入编辑：拖动磁贴换位、拖动边角改尺寸；顶部编辑栏点磁贴展开，拖动时自动收起、松手展开。",
                        "长按磁贴打开菜单：改尺寸、翻面、锁定或移除；长按空白处打开设置。",
                        "编辑栏可点「收起」或拖动右下悬浮球；全部应用页长按应用可进入多选，批量添加或卸载。"},
                {"全部应用页",
                        "全部应用页按字母分组，右侧是字母索引条，顶部搜索框可快速找应用，右上角「设置」进入余白设置。",
                        "点右侧字母或拖动索引条快速跳转；搜索后回车直接定位。",
                        "长按应用进入多选：可勾选多个应用「添加到桌面」，也可批量「卸载」。",
                        "从全部应用页右滑或点左上返回，回到磁贴桌面；底部「设为默认桌面」可请求设为系统桌面。",
                        "新装应用会自动出现在列表；卸载应用后桌面磁贴会暂存，重装可回到原位。"},
                {"皮肤与壁纸",
                        "设置里可切换四套皮肤：钴蓝秩序、若娜瓦、空月之歌、新艾利都终端，它们共用同一份桌面布局与素材。",
                        "桌面壁纸与全部应用页壁纸各自独立：背景设置里分别选择「桌面壁纸」或「全部应用页壁纸」。",
                        "每个槽位可选相册图片、系统壁纸（跟随壁纸引擎 / 动态壁纸）或皮肤默认。",
                        "相册图片按原比例居中裁切铺满，不会拉伸变形；全部应用页的相册壁纸同样等比铺满。",
                        "新艾利都终端是整屏个性皮肤，壁纸固定为原画，不会被相册或投送图片覆盖。"},
                {"权限、投送与省电",
                        "通知使用权让磁贴显示正在播放的音乐、视频与购物物流；短信 / 相册权限用于读取真实内容。",
                        "把余白设为默认桌面后按 Home 返回；华为 / 荣耀等限制第三方桌面的系统，可保留图标从应用列表打开。",
                        "余白投送收到图片或文件会自动存到「下载/余白投送」，小浮窗预览；多图以宫格显示，点浮窗进图片编辑，贴边可滑走关闭，5 分钟无操作自动消失。",
                        "「跟随系统省电」开启后，省电模式会自动暂停动画、翻面与轮询，退出省电自动恢复。",
                        "设置底部「联系我」可复制 QQ、发邮件或打开 GitHub；「新手引导」可随时重看这套引导。"}
        };
    }

    /** 按皮肤主题展示它的专属多页新手引导。 */
    private void showSkinGuide(String skin) {
        if (guideOverlay != null) return;
        if (skin == null) skin = Settings.skin(this);
        stopIdleFx();
        guideSkin = skin;
        guidePagesData = skinGuidePages(skin);
        int pages = guidePagesData.length;
        boolean zzz = Settings.SKIN_ZZZ.equals(skin);
        boolean ronova = Settings.SKIN_RONOVA.equals(skin);
        boolean moon = Settings.SKIN_MOON.equals(skin);
        boolean candy = !zzz && !ronova && !moon;

        FrameLayout overlay = new FrameLayout(this);
        if (candy) {
            overlay.setBackground(new CandyBackdrop());
            gAccent = Settings.accentOr(this, 0xFF2457F5);
            gOnAccent = 0xFFFFFFFF;
            gTitleColor = 0xFF0F172A;
            gBodyColor = 0xFF55657D;
            gBulletColor = 0xFF334155;
            gMutedColor = 0xFF64748B;
            gCardBg = 0xFFFFFFFF;
            gCardLine = 0xFFDCE5F2;
            gDotColor = 0xFFC9D4E4;
            gSkipColor = 0xFF55657D;
            gCorner = dp(14);
        } else if (ronova) {
            overlay.setBackground(new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                    new int[]{0xFF080406, 0xFF1C0B10, 0xFF090507}));
            gAccent = 0xFFFF6B5E;
            gOnAccent = 0xFF1A0508;
            gTitleColor = 0xFFFFF2EE;
            gBodyColor = 0xFFD6C3BF;
            gBulletColor = 0xFFFFDDD6;
            gMutedColor = 0xFFB89A94;
            gCardBg = 0xCC1A0D11;
            gCardLine = 0x55E2B56B;
            gDotColor = 0x553A2226;
            gSkipColor = 0xFFB89A94;
            gCorner = dp(14);
        } else if (moon) {
            overlay.setBackground(new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                    new int[]{0xFF040818, 0xFF0D1633, 0xFF05091C}));
            gAccent = 0xFF8CC4F8;
            gOnAccent = 0xFF061124;
            gTitleColor = 0xFFF2F7FF;
            gBodyColor = 0xFFB8C6E6;
            gBulletColor = 0xFFDCE8FF;
            gMutedColor = 0xFF8FA2C8;
            gCardBg = 0xCC0E1936;
            gCardLine = 0x447FB8F0;
            gDotColor = 0x447FB8F0;
            gSkipColor = 0xFF8FA2C8;
            gCorner = dp(16);
        } else {
            overlay.setBackgroundColor(0xFF0A0A0C);
            gAccent = 0xFFD8FA00;
            gOnAccent = 0xFF0A0A0C;
            gTitleColor = 0xFFFFFFFF;
            gBodyColor = 0xFFC8C8CC;
            gBulletColor = 0xFFEDEDF0;
            gMutedColor = 0xFF8A8A90;
            gCardBg = 0xFF151518;
            gCardLine = 0x33FFFFFF;
            gDotColor = 0xFF3A3A40;
            gSkipColor = 0xFF8A8A90;
            gCorner = dp(4);
        }
        overlay.setClickable(true);
        overlay.setFocusable(true);

        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        sv.setVerticalScrollBarEnabled(false);
        sv.setClipToPadding(false);
        sv.setPadding(0, 0, 0, dp(82));
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(24), dp(30), dp(24), dp(18));

        guideStep = new TextView(this);
        guideStep.setTextColor(gAccent);
        guideStep.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
        guideStep.setLetterSpacing(0.14f);
        guideStep.setTypeface(Typeface.DEFAULT_BOLD);
        content.addView(guideStep);

        guideTitle = new TextView(this);
        guideTitle.setTextColor(gTitleColor);
        guideTitle.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 27);
        guideTitle.setTypeface(Typeface.DEFAULT_BOLD);
        guideTitle.setLineSpacing(dp(2), 1.1f);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tp.topMargin = dp(10);
        content.addView(guideTitle, tp);

        guideBody = new TextView(this);
        guideBody.setTextColor(gBodyColor);
        guideBody.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14.5f);
        guideBody.setLineSpacing(dp(5), 1.2f);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bp.topMargin = dp(12);
        content.addView(guideBody, bp);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(15), dp(14), dp(15), dp(6));
        GradientDrawable cbg = new GradientDrawable();
        cbg.setColor(gCardBg);
        cbg.setCornerRadius(gCorner);
        cbg.setStroke(dp(1), gCardLine);
        card.setBackground(cbg);
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cp.topMargin = dp(18);
        content.addView(card, cp);
        guideBullets = new LinearLayout(this);
        guideBullets.setOrientation(LinearLayout.VERTICAL);
        card.addView(guideBullets, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        sv.addView(content, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 底部：跳过 / 指示点 / 下一步
        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.HORIZONTAL);
        bottom.setGravity(Gravity.CENTER_VERTICAL);
        bottom.setPadding(dp(24), dp(10), dp(24), dp(16));

        guideSkip = new TextView(this);
        guideSkip.setText("跳过");
        guideSkip.setTextColor(gSkipColor);
        guideSkip.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
        guideSkip.setPadding(dp(6), dp(10), dp(6), dp(10));
        guideSkip.setOnClickListener(v -> finishGuide());
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        bottom.addView(guideSkip, sp);

        guideDots = new LinearLayout(this);
        guideDots.setOrientation(LinearLayout.HORIZONTAL);
        guideDots.setGravity(Gravity.CENTER);
        for (int i = 0; i < pages; i++) {
            View dot = new View(this);
            GradientDrawable dg = new GradientDrawable();
            dg.setShape(GradientDrawable.OVAL);
            dg.setColor(gDotColor);
            dot.setBackground(dg);
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(7), dp(7));
            dlp.setMargins(dp(4), 0, dp(4), 0);
            guideDots.addView(dot, dlp);
        }
        bottom.addView(guideDots);

        guideNext = new TextView(this);
        guideNext.setTextColor(gOnAccent);
        guideNext.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
        guideNext.setTypeface(Typeface.DEFAULT_BOLD);
        guideNext.setGravity(Gravity.CENTER);
        GradientDrawable ng = new GradientDrawable();
        ng.setColor(gAccent);
        ng.setCornerRadius(candy ? dp(9) : (zzz ? dp(4) : dp(12)));
        guideNext.setBackground(ng);
        guideNext.setPadding(dp(22), dp(11), dp(22), dp(11));
        guideNext.setOnClickListener(v -> {
            if (guidePage < guidePagesData.length - 1) setGuidePage(guidePage + 1);
            else finishGuide();
        });
        LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        np.leftMargin = dp(10);
        bottom.addView(guideNext, np);

        FrameLayout.LayoutParams bfp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bfp.gravity = Gravity.BOTTOM;
        overlay.addView(sv, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        overlay.addView(bottom, bfp);
        overlay.setAlpha(0f);
        attachGuideOverlay(overlay);
        overlay.animate().alpha(1f).setDuration(animOn ? 240 : 1).start();
        if (animOn) {
            content.setAlpha(0f);
            content.setTranslationY(dp(10));
            content.animate().alpha(1f).translationY(0f).setDuration(320)
                    .setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
        }
        setGuidePage(0);
    }

    private void addGuideBullet(String text) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.bottomMargin = dp(9);
        row.setLayoutParams(rlp);
        TextView dot = new TextView(this);
        dot.setText("•");
        dot.setTextColor(gAccent);
        dot.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
        dot.setTypeface(Typeface.DEFAULT_BOLD);
        dot.setGravity(Gravity.TOP);
        row.addView(dot, new LinearLayout.LayoutParams(dp(16), ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView tx = new TextView(this);
        tx.setText(text);
        tx.setTextColor(gBulletColor);
        tx.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13.5f);
        tx.setLineSpacing(dp(4), 1.18f);
        row.addView(tx, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        guideBullets.addView(row);
    }

    private void setGuidePage(int page) {
        if (guidePagesData == null || page < 0 || page >= guidePagesData.length) return;
        guidePage = page;
        int total = guidePagesData.length;
        guideStep.setText(skinLabel(guideSkin) + "  ·  "
                + String.format(java.util.Locale.US, "%02d / %02d", page + 1, total));
        guideTitle.setText(guidePagesData[page][0]);
        guideBody.setText(guidePagesData[page][1]);
        if (guideBullets != null) {
            guideBullets.removeAllViews();
            for (int i = 2; i < guidePagesData[page].length; i++) {
                addGuideBullet(guidePagesData[page][i]);
            }
        }
        guideNext.setText(page == total - 1 ? "开始使用" : "下一步");
        if (guideDots != null) {
            for (int i = 0; i < guideDots.getChildCount(); i++) {
                GradientDrawable d = (GradientDrawable) guideDots.getChildAt(i).getBackground();
                d.setColor(i == page ? gAccent : gDotColor);
            }
        }
        if (guideSkip != null) {
            guideSkip.setVisibility(page == total - 1 ? View.INVISIBLE : View.VISIBLE);
        }
    }

    private void finishGuide() {
        SharedPreferences p = getSharedPreferences(PREF_GUIDE, MODE_PRIVATE);
        p.edit().putBoolean("done", true)
                .putBoolean("welcome_done", true)
                .putBoolean("pending_skin_guide", false)
                .putBoolean("tutorial_done", true)
                .commit();
        if (guideOverlay != null) {
            final FrameLayout ov = guideOverlay;
            guideOverlay = null;
            ov.animate().alpha(0f).setDuration(animOn ? 180 : 1).withEndAction(() -> {
                root.removeView(ov);
                afterGuideClosed();
            }).start();
        } else {
            afterGuideClosed();
        }
    }

    private void afterGuideClosed() {
        if (zzzSkin) return;
        ensureDefaultBoard();
        if (pane != PANE_START) showStart();
        restoreIdleFx();
    }

    private void openNotificationAccess() {
        try {
            startActivity(new Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"));
        } catch (Exception e) {
            try {
                startActivity(new Intent("android.settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS")
                        .putExtra("android.provider.extra.NOTIFICATION_LISTENER_COMPONENT_NAME",
                                new ComponentName(this, MediaSessionWatcher.class).flattenToString()));
            } catch (Exception e2) {
                toast("请在系统设置里开启「通知使用权」");
            }
        }
    }

    // ================= 主界面：类游戏新手教程 =================

    private static final String[][] TUT = {
            {"轻点磁贴，打开应用", "点一下应用磁贴就会打开它；正在播放的视频磁贴，右半边是播放控制。"},
            {"磁贴会自己翻面", "时钟、天气、日历和部分大磁贴闲置时会自动翻面，背面直接看日程、天气或更多信息；不想让它翻，可在设置里关掉自动翻面。"},
            {"左滑，打开全部应用", "在桌面空白处向左滑，进入全部应用列表；向右滑就回到桌面。"},
            {"双指捏合，进入编辑", "两指向中间捏合进入编辑：拖动磁贴换位、改尺寸。顶部编辑栏点磁贴展开，拖动时自动收起、松手展开；也可点「收起」或拖动右下悬浮球。"},
            {"长按磁贴，弹出菜单", "长按磁贴打开它的菜单，可改尺寸、翻面或锁定；长按桌面空白处打开设置，换肤、换壁纸和「跟随系统省电」都在那里。系统省电时会自动暂停动画、翻面与轮询。"}
    };

    private void maybeShowTutorial() {
        if (tutOverlay != null) return;
        if (pane != PANE_START || settingsOpen || editing) return;
        SharedPreferences p = getSharedPreferences(PREF_GUIDE, MODE_PRIVATE);
        if (p.getBoolean("tutorial_done", false)
                && !dbgBool("yohaku_show_tutorial", false)) return;
        startTutorial();
        int jump = dbgInt("yohaku_tut_step", -1);
        if (jump > 0) root.postDelayed(() -> showTutStep(jump), 320);
    }

    private void startTutorial() {
        stopIdleFx();
        tutOverlay = new FrameLayout(this);
        tutOverlay.setClickable(true);
        tutOverlay.setFocusable(true);

        tutSpot = new TutorialSpotlight(this);
        tutSpot.setAccent(ACCENT);
        tutOverlay.addView(tutSpot, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        tutBubble = buildTutBubble();
        tutOverlay.addView(tutBubble, new FrameLayout.LayoutParams(
                dp(300), ViewGroup.LayoutParams.WRAP_CONTENT));
        tutOverlay.setAlpha(0f);
        root.addView(tutOverlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        tutOverlay.animate().alpha(1f).setDuration(240).start();
        showTutStep(0);
    }

    private LinearLayout buildTutBubble() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(15), dp(18), dp(14));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(candySkin ? 0xFFFFFFFF : 0xF21B1B22);
        bg.setCornerRadius(dp(candySkin ? 8 : 14));
        bg.setStroke(dp(1), candySkin ? 0xFFE2E8F0 : 0x55FFFFFF);
        box.setBackground(bg);
        box.setElevation(dp(12));

        tutStepLabel = new TextView(this);
        tutStepLabel.setTextColor(ACCENT);
        tutStepLabel.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11);
        tutStepLabel.setLetterSpacing(0.12f);
        tutStepLabel.setTypeface(Typeface.DEFAULT_BOLD);
        box.addView(tutStepLabel);

        tutGlyph = new TextView(this);
        tutGlyph.setTextColor(candySkin ? 0xFF2457F5 : 0xFFFFD166);
        tutGlyph.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 22);
        tutGlyph.setTypeface(Typeface.DEFAULT_BOLD);
        tutGlyph.setVisibility(View.GONE);
        LinearLayout.LayoutParams gp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        gp.topMargin = dp(4);
        box.addView(tutGlyph, gp);

        tutTitle = new TextView(this);
        tutTitle.setTextColor(candySkin ? 0xFF0F172A : 0xFFFFFFFF);
        tutTitle.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 18);
        tutTitle.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tp.topMargin = dp(6);
        box.addView(tutTitle, tp);

        tutBody = new TextView(this);
        tutBody.setTextColor(candySkin ? 0xFF55657D : 0xFFC3C3CE);
        tutBody.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        tutBody.setLineSpacing(dp(5), 1.18f);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bp.topMargin = dp(7);
        box.addView(tutBody, bp);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rp.topMargin = dp(12);
        box.addView(row, rp);

        TextView skip = new TextView(this);
        skip.setText("跳过教程");
        skip.setTextColor(candySkin ? 0xFF55657D : 0xFF8B8B98);
        skip.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        skip.setPadding(0, dp(9), dp(10), dp(9));
        skip.setOnClickListener(v -> closeTutorial());
        row.addView(skip, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        tutNext = new TextView(this);
        tutNext.setText("下一步");
        tutNext.setTextColor(0xFFFFFFFF);
        tutNext.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        tutNext.setTypeface(Typeface.DEFAULT_BOLD);
        tutNext.setGravity(Gravity.CENTER);
        GradientDrawable nb = new GradientDrawable();
        nb.setColor(ACCENT);
        nb.setCornerRadius(dp(candySkin ? 8 : 6));
        tutNext.setBackground(nb);
        tutNext.setPadding(dp(18), dp(9), dp(18), dp(9));
        tutNext.setOnClickListener(v -> {
            if (tutIdx < TUT.length - 1) showTutStep(tutIdx + 1);
            else closeTutorial();
        });
        row.addView(tutNext);
        return box;
    }

    private void showTutStep(int step) {
        int i = step;
        View target = tutTarget(i);
        android.util.Log.d("YohakuTut", "step=" + i + " target=" + target
                + " w=" + (target == null ? -1 : target.getWidth())
                + " unit=" + (board == null ? -1 : board.unitSize()));
        if (target == null) target = board;
        if (target == null) {
            closeTutorial();
            return;
        }
        tutIdx = i;
        tutStepLabel.setText("新手任务　" + (i + 1) + " / " + TUT.length);
        tutTitle.setText(TUT[i][0]);
        tutBody.setText(TUT[i][1]);
        tutNext.setText(i == TUT.length - 1 ? "开始使用" : "下一步");

        RectF hole = tutHole(i, target);
        boolean gesture = i == 2 || i == 3;
        tutGlyph.setVisibility(gesture ? View.VISIBLE : View.GONE);
        tutGlyph.setText(i == 2 ? "← 向左滑" : "◉ 双指捏合");
        tutSpot.setHint(0);
        tutSpot.setHole(gesture ? null : hole);
        tutBubble.measure(View.MeasureSpec.makeMeasureSpec(dp(300), View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        placeTutBubble(hole);
        tutSpot.animate().alpha(1f).setDuration(180).start();
    }

    private RectF tutHole(int step, View target) {
        float pad = dp(8);
        float w = root.getWidth() > 0 ? root.getWidth() : getResources().getDisplayMetrics().widthPixels;
        float h = root.getHeight() > 0 ? root.getHeight() : getResources().getDisplayMetrics().heightPixels;
        if (step == 2 || step == 3) {
            // 手势示意放在底部空白处，不覆盖任何磁贴，避免被误读成"这一块磁贴"
            return new RectF(w * 0.12f, h - dp(124), w * 0.88f, h - dp(64));
        }
        int[] tv = new int[2], rv = new int[2];
        target.getLocationInWindow(tv);
        root.getLocationInWindow(rv);
        float l = tv[0] - rv[0], t = tv[1] - rv[1];
        return new RectF(l - pad, t - pad, l + target.getWidth() + pad, t + target.getHeight() + pad);
    }

    private void placeTutBubble(RectF hole) {
        int rw = root.getWidth();
        int rh = root.getHeight();
        int bw = Math.min(dp(300), rw - dp(32));
        int bh = tutBubble.getMeasuredHeight();
        if (bw != dp(300)) {
            tutBubble.measure(View.MeasureSpec.makeMeasureSpec(bw, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            bh = tutBubble.getMeasuredHeight();
        }
        int margin = dp(14);
        float above = hole.top - margin - bh;
        float below = hole.bottom + margin;
        float y = above >= dp(18) ? above : below;
        int safeBottom = tutorialSafeBottom(0);
        if (y + bh > rh - safeBottom - dp(10)) y = rh - safeBottom - dp(10) - bh;
        if (y < dp(18)) y = dp(18);
        float x = hole.centerX() - bw / 2f;
        if (x < dp(16)) x = dp(16);
        if (x + bw > rw - dp(16)) x = rw - dp(16) - bw;

        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) tutBubble.getLayoutParams();
        lp.width = bw;
        lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
        lp.leftMargin = Math.round(x);
        lp.topMargin = Math.round(y);
        tutBubble.setLayoutParams(lp);
    }

    private View tutTarget(int step) {
        if (step == 1) return clockTile;
        if (step == 2 || step == 3) return board;
        if (board == null) return null;
        int wantSpan = step == 0 ? 2 : 1;
        for (int i = 0; i < board.getChildCount(); i++) {
            View v = board.getChildAt(i);
            if (v == clockTile || v == batteryTile) continue;
            ViewGroup.LayoutParams lp = v.getLayoutParams();
            if (lp instanceof TileBoard.LP) {
                TileBoard.LP tlp = (TileBoard.LP) lp;
                if (tlp.span == wantSpan && tlp.rowSpan == (step == 0 ? 2 : 1)) return v;
            }
        }
        // 兜底：任何一块应用磁贴，绝不让教程因找不到目标而直接退出
        for (int i = 0; i < board.getChildCount(); i++) {
            View v = board.getChildAt(i);
            if (v != clockTile && v != batteryTile) return v;
        }
        return board;
    }

    private void closeTutorial() {
        getSharedPreferences(PREF_GUIDE, MODE_PRIVATE).edit().putBoolean("tutorial_done", true).commit();
        if (tutOverlay != null) {
            final FrameLayout ov = tutOverlay;
            tutOverlay = null;
            ov.animate().alpha(0f).setDuration(200).withEndAction(() -> {
                root.removeView(ov);
                restoreIdleFx();
            }).start();
        } else {
            restoreIdleFx();
        }
    }

    /** 全屏覆盖层（设置/引导/教程）打开时停掉闲置特效 */
    private void stopIdleFx() {
        if (fxManager != null) fxManager.setActive(false);
        if (fxLayer != null) fxLayer.cancel();
    }

    /** 覆盖层关闭后按当前状态恢复空闲特效 */
    private void restoreIdleFx() {
        if (fxManager == null || !idleFxOn || powerSaveActive) return;
        fxManager.setActive(pane == PANE_START && !editing && !settingsOpen
                && tutOverlay == null && guideOverlay == null);
    }

    // ================= 初始桌面预览（不改动已保存布局） =================

    private void showDefaultPreview() {
        if (previewBackup != null) return;
        previewBackup = copyAll(specs);
        int scrollY = startScroll != null ? startScroll.getScrollY() : 0;
        ArrayList<TileSpec> def = generateDefaultSpecs(availH > 0 ? availH
                : getResources().getDisplayMetrics().heightPixels);
        specs = def;
        clearSelection();
        buildBoard();
        if (startScroll != null) startScroll.scrollTo(0, scrollY);

        FrameLayout ov = new FrameLayout(this);
        ov.setClickable(true);
        View blocker = new View(this);
        blocker.setClickable(true);
        ov.addView(blocker, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(18), dp(12), dp(18), dp(12));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xF20A0A0C);
        bg.setCornerRadius(dp(0));
        bar.setBackground(bg);

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView t1 = new TextView(this);
        t1.setText("初始桌面预览");
        t1.setTextColor(0xFFFFFFFF);
        t1.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
        t1.setTypeface(Typeface.DEFAULT_BOLD);
        texts.addView(t1);
        TextView t2 = new TextView(this);
        t2.setText("新用户第一次打开余白时的样子");
        t2.setTextColor(0xFF8E8E9A);
        t2.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11);
        texts.addView(t2);
        bar.addView(texts, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView back = new TextView(this);
        back.setText("返回我的桌面");
        back.setTextColor(0xFFFFFFFF);
        back.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        back.setTypeface(Typeface.DEFAULT_BOLD);
        back.setGravity(Gravity.CENTER);
        GradientDrawable bb = new GradientDrawable();
        bb.setColor(ACCENT);
        bb.setCornerRadius(dp(6));
        back.setBackground(bb);
        back.setPadding(dp(16), dp(9), dp(16), dp(9));
        back.setOnClickListener(v -> exitDefaultPreview());
        bar.addView(back);

        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.gravity = Gravity.BOTTOM;
        ov.addView(bar, blp);
        previewOverlay = ov;
        root.addView(ov, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private void exitDefaultPreview() {
        if (previewBackup == null) return;
        specs = previewBackup;
        previewBackup = null;
        if (previewOverlay != null) {
            root.removeView(previewOverlay);
            previewOverlay = null;
        }
        clearSelection();
        buildBoard();
    }


    /** 读取系统导航方式。AOSP 约定：0/1 = 导航键，2 = 全面屏手势。 */
    private int systemNavMode() {
        int cfgMode = -1;
        try {
            int id = getResources().getIdentifier(
                    "config_navBarInteractionMode", "integer", "android");
            if (id != 0) {
                int mode = getResources().getInteger(id);
                if (mode >= 0 && mode <= 2) cfgMode = mode;
            }
        } catch (Throwable ignored) { Logs.once("MainActivity.java:2724", ignored); }
        // 小米 / POCO 的 MIUI、HyperOS 用这个全局开关记录“全面屏手势”；
        // 第三方桌面被系统切成经典导航键时，它比 AOSP 资源更能反映实际状态。
        try {
            int fsg = android.provider.Settings.Global.getInt(
                    getContentResolver(), "force_fsg_nav_bar", -1);
            if (fsg == 1) return 2;
            if (fsg == 0) return 0;
        } catch (Throwable ignored) { Logs.once("MainActivity.java:2733", ignored); }
        if (cfgMode != -1) return cfgMode;
        try {
            int mode = android.provider.Settings.Secure.getInt(
                    getContentResolver(), "navigation_mode", -1);
            if (mode >= 0 && mode <= 2) return mode;
        } catch (Throwable ignored) { Logs.once("MainActivity.java:2740", ignored); }
        return -1;
    }

    /** 是否全面屏手势。三键/二键导航返回 false。 */
    private boolean isGestureNav() {
        if (navModeOverride == 2) return true;
        if (navModeOverride == 0 || navModeOverride == 1) return false;
        // 实际底部栏高度是最可靠的兜底：48dp 左右是经典导航键，24dp 是手势条。
        if (insetBottom > dp(32)) return false;
        int mode = systemNavMode();
        if (mode == 2) return true;
        if (mode == 0 || mode == 1) {
            // 少数 ROM 会把资源值缺省成 0；底部只有一条窄手势条、左右有系统手势区时按手势处理
            return (insetBottom > dp(8) && insetBottom <= dp(32))
                    || gestureLeft > 0 || gestureRight > 0;
        }
        return (insetBottom > dp(8) && insetBottom <= dp(32))
                || gestureLeft > 0 || gestureRight > 0;
    }

    /**
     * 系统底部导航区高度。三键导航是整条导航栏，全面屏手势是底部手势条；
     * 两种模式都把可点内容抬到它上方，壁纸仍然铺到屏幕底。
     */
    private int desktopBottomInset() {
        return insetBottom;
    }

    private int gestureEdgeLeft() {
        return isGestureNav() ? Math.max(gestureLeft, dp(20)) : 0;
    }

    private int gestureEdgeRight() {
        return isGestureNav() ? Math.max(gestureRight, dp(20)) : 0;
    }

    private int gestureBottomSize() {
        return isGestureNav() ? Math.max(gestureBottom, dp(16)) : 0;
    }

    /**
     * 小米/其他 ROM 的导航栏外观：
     * 全面屏手势 -> 透明沉浸，露出壁纸；
     * 经典导航键 -> 不透明深色底，避免导航键浮在壁纸上。
     */
    private void applyNavigationBarStyle() {
        try {
            Window w = getWindow();
            if (isGestureNav()) {
                w.setNavigationBarColor(Color.TRANSPARENT);
                if (Build.VERSION.SDK_INT >= 29) {
                    w.setNavigationBarContrastEnforced(false);
                }
            } else {
                w.setNavigationBarColor(candySkin ? 0xFFF5F7FB : 0xFF0A0A0C);
                if (Build.VERSION.SDK_INT >= 29) {
                    w.setNavigationBarContrastEnforced(true);
                }
                if (Build.VERSION.SDK_INT >= 28) {
                    w.setNavigationBarDividerColor(candySkin ? 0xFFE2E8F0 : 0xFF1A1A1F);
                }
            }
        } catch (Throwable ignored) { Logs.once("MainActivity.java:2804", ignored); }
    }

    private void applyBars() {
        try {
            WindowInsetsController ic = getWindow().getInsetsController();
            if (ic != null) {
                ic.setSystemBarsAppearance(0,
                        WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                                | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS);
            }
        } catch (Exception ignored) { Logs.once("MainActivity.java:2816", ignored); }
        updateStatusBar();
        applyNavigationBarStyle();
    }

    /** 桌面常态隐藏通知栏/状态栏；编辑态/应用列表/设置页恢复显示。 */
    private void updateStatusBar() {
        boolean hide = pane == PANE_START && !editing && !settingsOpen;
        try {
            WindowInsetsController ic = getWindow().getInsetsController();
            if (ic != null) {
                if (hide) {
                    // 旧系统/部分厂商只认 FLAG_FULLSCREEN，新系统用 InsetsController；两套都上
                    getWindow().addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
                    ic.hide(WindowInsets.Type.statusBars());
                    ic.setSystemBarsBehavior(
                            WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                } else {
                    getWindow().clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
                    ic.show(WindowInsets.Type.statusBars());
                    ic.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_DEFAULT);
                }
            }
        } catch (Throwable ignored) { Logs.once("MainActivity.java:2840", ignored); }
        int newTop = hide ? 0 : realTop;
        if (newTop != insetTop) {
            insetTop = newTop;
            applyInsets();
        }
    }

    private void applyInsets() {
        int deskBottom = desktopBottomInset();
        // 三键导航栏（经典导航键）：自绘的月落桌面 / ZZZ WebView 皮肤不读 insets，由宿主把导航栏高度传进去，
        // 让底注 / Dock / 胶囊条 / 图标格抬到导航栏上方（壁纸仍铺到屏幕底）；手势导航传 0，保持原来的铺满样子。
        int navPx = isGestureNav() ? 0 : insetBottom;
        if (zzzView != null) zzzView.setNavInset(navPx);
        if (moonDesk != null) moonDesk.setNavInset(navPx);
        if (startScroll != null) {
            // 底部给系统导航栏/手势条留出安全区；编辑栏改为浮动覆盖，不再把桌面整体下推
            startScroll.setPadding(0, insetTop + (pixelSkin ? dp(22) : (ronovaSkin ? dp(62) : (moonSkin ? dp(62) : 0))), 0,
                    deskBottom + (pixelSkin ? dp(18) : (ronovaSkin ? dp(10) : (moonSkin ? dp(10) : 0))));
        }
        if (toolbar != null) {
            toolbar.setPadding(dp(10), insetTop + dp(8), dp(10), 0);
        }
        if (editBall != null) {
            layoutEditBall();
        }
        if (settingsAppBar != null) {
            settingsAppBar.setPadding(dp(16), realTop + dp(6), dp(16), dp(6));
        }
        if (settingsScroll != null) {
            settingsScroll.setPadding(0, ronovaSkin ? 0 : realTop + dp(SETTINGS_BAR_H), 0,
                    Math.max(insetBottom, insetIme) + dp(24));
        }
        if (ronovaHeader != null) {
            ronovaHeader.setPadding(dp(22), insetTop + dp(14), dp(22), dp(10));
        }
        if (moonHeader != null) {
            moonHeader.setPadding(dp(22), insetTop + dp(14), dp(22), dp(10));
        }
        if (appList != null) {
            appList.setClipToPadding(false);
            appList.setPadding(0, 0, 0, Math.max(insetBottom, insetIme) + dp(8));
        }
        if (ronovaApps != null) {
            ronovaApps.setSystemInsets(realTop, insetBottom, insetIme);
        }
        if (moonApps != null) {
            // 空月之歌：返回月落桌面的过渡期间，桌面态会把状态栏重新隐藏 → 系统分发上 statusBars 顶部 inset 归零。
            // 此刻全部应用页仍在屏上做倒放（introMode），若跟着重排：顶栏「全部应用」、字母轨、拱形星图会整体
            // 瞬间上跳一个状态栏高度（真机逐帧实测 ~114–120px）。过渡期间冻结为过渡前的高度，结束后页面已隐藏，
            // 下次进页状态栏已重新显示、inset 恢复真实值。
            int moonTop = realTop;
            if (moonTop <= 0 && pane == PANE_START && moonApps.isIntroMode() && moonApps.getWidth() > 0) {
                moonTop = moonApps.systemInsetTop();
            }
            moonApps.setSystemInsets(moonTop, insetBottom, insetIme);
            // 不在全部应用页时顺手把底图按新几何补画一遍，进页首帧只贴图
            if (pane != PANE_APPS && moonApps.getWidth() > 0) moonApps.warmBackdrop();
        }
        if (headerBox != null) {
            headerBox.setPadding(dp(12), insetTop + dp(8), dp(12), 0);
        }
        if (rolePill != null) {
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) rolePill.getLayoutParams();
            lp.bottomMargin = insetBottom + dp(26);
            rolePill.setLayoutParams(lp);
        }
        if (settingsPane != null) {
            // 设置页是独立全屏层；底部安全区已交给 settingsScroll，背景仍铺满导航栏
            settingsPane.setPadding(0, 0, 0, 0);
        }
        // 导航键 / 手势条切换时同步改变导航栏外观
        applyNavigationBarStyle();
    }

    /** 右下角编辑悬浮球：收起时是入口，展开后是收起按钮，也是拖动删除的落点 */
    private TextView buildEditBall() {
        SharedPreferences bp = getSharedPreferences("yohaku_edit_ball", MODE_PRIVATE);
        ballXRatio = bp.getFloat("x", 1f);
        ballYRatio = bp.getFloat("y", 1f);

        TextView ball = new TextView(this);
        ball.setText("✎");
        ball.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 21);
        ball.setTextColor(0xFFFFFFFF);
        ball.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        ball.setGravity(Gravity.CENTER);
        ball.setContentDescription("展开编辑栏");
        ball.setClickable(true);
        ball.setFocusable(true);
        GradientDrawable bg = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{ACCENT, darken(ACCENT, 0.7f)});
        bg.setShape(GradientDrawable.OVAL);
        bg.setStroke(dp(1), 0x3AFFFFFF);
        ball.setBackground(bg);
        ball.setElevation(dp(20));
        ball.setOnTouchListener((v, e) -> onEditBallTouch(v, e));
        return ball;
    }

    /** 手感：球按下轻微放大；拖动时跟手；轻点则展开编辑栏 */
    private boolean onEditBallTouch(View v, MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                ballDownRawX = e.getRawX();
                ballDownRawY = e.getRawY();
                FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) editBall.getLayoutParams();
                ballDownLeft = lp.leftMargin;
                ballDownTop = lp.topMargin;
                ballMoved = false;
                v.animate().cancel();
                v.animate().scaleX(1.06f).scaleY(1.06f).setDuration(90).start();
                return true;
            }
            case MotionEvent.ACTION_MOVE: {
                float dx = e.getRawX() - ballDownRawX;
                float dy = e.getRawY() - ballDownRawY;
                if (!ballMoved && Math.hypot(dx, dy) > ViewConfiguration.get(this).getScaledTouchSlop()) {
                    ballMoved = true;
                    v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                }
                if (ballMoved) {
                    moveEditBallTo(ballDownLeft + dx, ballDownTop + dy);
                }
                return true;
            }
            case MotionEvent.ACTION_UP: {
                v.animate().scaleX(1f).scaleY(1f).setDuration(120).start();
                if (!ballMoved) {
                    if (editBall != null) editBall.setVisibility(View.VISIBLE);
                    setEditBarExpanded(true, true);
                } else {
                    saveEditBallPosition();
                }
                return true;
            }
            case MotionEvent.ACTION_CANCEL: {
                v.animate().scaleX(1f).scaleY(1f).setDuration(120).start();
                if (ballMoved) saveEditBallPosition();
                return true;
            }
        }
        return false;
    }

    /** 球可拖到屏幕任意位置；贴边留 10dp，避免被系统手势吃掉 */
    private void moveEditBallTo(float rawLeft, float rawTop) {
        if (editBall == null || root == null) return;
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) editBall.getLayoutParams();
        int size = lp.width > 0 ? lp.width : dp(52);
        int w = root.getWidth() > 0 ? root.getWidth() : getResources().getDisplayMetrics().widthPixels;
        int h = root.getHeight() > 0 ? root.getHeight() : getResources().getDisplayMetrics().heightPixels;
        int m = dp(10);
        int minX = m, maxX = Math.max(minX, w - size - m);
        int minY = insetTop + m, maxY = Math.max(minY, h - insetBottom - size - m);
        int left = Math.max(minX, Math.min(maxX, Math.round(rawLeft)));
        int top = Math.max(minY, Math.min(maxY, Math.round(rawTop)));
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.leftMargin = left;
        lp.topMargin = top;
        editBall.setLayoutParams(lp);
        ballXRatio = maxX > minX ? (left - minX) / (float) (maxX - minX) : 0f;
        ballYRatio = maxY > minY ? (top - minY) / (float) (maxY - minY) : 0f;
    }

    /** 根据存储的比例把球摆到当前屏幕可用区域；旋转/导航模式变化也能保持相对位置 */
    private void layoutEditBall() {
        if (editBall == null || root == null) return;
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) editBall.getLayoutParams();
        int size = lp.width > 0 ? lp.width : dp(52);
        int w = root.getWidth() > 0 ? root.getWidth() : getResources().getDisplayMetrics().widthPixels;
        int h = root.getHeight() > 0 ? root.getHeight() : getResources().getDisplayMetrics().heightPixels;
        int m = dp(10);
        int minX = m, maxX = Math.max(minX, w - size - m);
        int minY = insetTop + m, maxY = Math.max(minY, h - insetBottom - size - m);
        float xr = Math.max(0f, Math.min(1f, ballXRatio));
        float yr = Math.max(0f, Math.min(1f, ballYRatio));
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.leftMargin = minX + Math.round(xr * (maxX - minX));
        lp.topMargin = minY + Math.round(yr * (maxY - minY));
        editBall.setLayoutParams(lp);
    }

    private void saveEditBallPosition() {
        getSharedPreferences("yohaku_edit_ball", MODE_PRIVATE).edit()
                .putFloat("x", ballXRatio).putFloat("y", ballYRatio).commit();
    }

    private View buildToolbar() {
        // 外层保持透明，真正显示的是下面这张浮动胶囊；顶部留白由 applyInsets 处理
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.VERTICAL);
        bar.setBackgroundColor(Color.TRANSPARENT);
        bar.setPadding(dp(10), insetTop + dp(8), dp(10), 0);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable cardBg = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                ronovaSkin ? new int[]{0xFF120A0E, 0xFF1A0D13}
                        : (candySkin ? new int[]{0xFFFFFFFF, 0xFFF8FAFD}
                        : new int[]{lightSkin ? 0xFFFFFFFF : 0xF21B1822, lightSkin ? 0xFFF7F9FC : 0xF20E0C12}));
        cardBg.setCornerRadius(dp(ronovaSkin ? 4 : (candySkin ? 8 : 22)));
        cardBg.setStroke(dp(1), ronovaSkin ? 0x88C8102E : (candySkin ? 0xFFE2E8F0
                : (lightSkin ? 0xFFE2E8F0 : withAlpha(ACCENT, 0x32))));
        card.setBackground(cardBg);
        toolbarCardBg = cardBg;
        card.setPadding(dp(9), dp(7), dp(9), dp(7));
        card.setElevation(dp(18));
        bar.addView(card, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // ---- 第一行：完成 + 标题 + 更多 ----
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setMinimumHeight(dp(34));

        btnDone = new TextView(this);
        btnDone.setText("✓ 完成");
        btnDone.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 10.5f);
        btnDone.setTextColor(0xFFFFFFFF);
        btnDone.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        btnDone.setGravity(Gravity.CENTER);
        btnDone.setMinHeight(dp(30));
        btnDone.setPadding(dp(11), 0, dp(11), 0);
        GradientDrawable doneBg = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{ACCENT, darken(ACCENT, 0.74f)});
        doneBg.setCornerRadius(dp(candySkin ? 8 : 13));
        doneBg.setStroke(dp(1), 0x22FFFFFF);
        btnDone.setBackground(doneBg);
        toolbarDoneBg = doneBg;
        btnDone.setOnClickListener(v -> setEditing(false));
        head.addView(btnDone);

        LinearLayout titleBox = new LinearLayout(this);
        titleBox.setOrientation(LinearLayout.VERTICAL);
        titleBox.setPadding(dp(9), 0, dp(4), 0);
        editTitle = new TextView(this);
        editTitle.setText("编辑桌面");
        editTitle.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12.2f);
        editTitle.setTextColor(ronovaSkin ? 0xFFEADFD8 : (candySkin ? 0xFF0F172A
                : (lightSkin ? 0xFF0F172A : (pixelSkin ? px(0xFF0F172A) : 0xFFF1EEF4))));
        editTitle.setTypeface(Typeface.create(ronovaSkin ? "serif" : "sans-serif-medium", Typeface.NORMAL));
        editTitle.setSingleLine(true);
        editTitle.setEllipsize(TextUtils.TruncateAt.END);
        titleBox.addView(editTitle);
        editSubtitle = new TextView(this);
        editSubtitle.setText("拖动磁贴调整位置 · 点选后改尺寸");
        editSubtitle.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 8.8f);
        editSubtitle.setTextColor(ronovaSkin ? 0xFFB9A9A5 : (candySkin ? 0xFF55657D
                : (lightSkin ? 0xFF55657D : (pixelSkin ? px(0xFF55657D) : 0xFF85818D))));
        editSubtitle.setSingleLine(true);
        editSubtitle.setEllipsize(TextUtils.TruncateAt.END);
        editSubtitle.setPadding(0, dp(2), 0, 0);
        titleBox.addView(editSubtitle);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        head.addView(titleBox, titleLp);

        // 收起按钮放在编辑栏里，不依赖右下角悬浮球
        btnCollapse = new TextView(this);
        btnCollapse.setText("收起");
        btnCollapse.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 9.4f);
        btnCollapse.setTextColor(ronovaSkin ? 0xFFB9A9A5 : (candySkin ? 0xFF55657D
                : (lightSkin ? 0xFF55657D : (pixelSkin ? px(0xFF55657D) : 0xFFB9B3C4))));
        btnCollapse.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        btnCollapse.setGravity(Gravity.CENTER);
        btnCollapse.setMinWidth(dp(38));
        btnCollapse.setMinHeight(dp(28));
        btnCollapse.setPadding(dp(9), 0, dp(9), 0);
        GradientDrawable collapseBg = new GradientDrawable();
        collapseBg.setCornerRadius(dp(ronovaSkin ? 3 : (candySkin ? 8 : 12)));
        collapseBg.setColor(ronovaSkin ? 0xFF1A0D13 : (candySkin ? 0xFFEEF2F9
                : (lightSkin ? 0xFFEEF2F9 : (pixelSkin ? px(0xFFEEF2F9) : 0x10FFFFFF))));
        collapseBg.setStroke(dp(1), ronovaSkin ? 0x55C8102E : (candySkin ? 0xFFE2E8F0
                : (lightSkin ? 0xFFE2E8F0 : (pixelSkin ? px(0xFFE2E8F0) : 0x18FFFFFF))));
        btnCollapse.setBackground(collapseBg);
        btnCollapse.setContentDescription("收起编辑栏");
        btnCollapse.setOnClickListener(v -> setEditBarExpanded(false, true));
        LinearLayout.LayoutParams collapseLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(28));
        collapseLp.leftMargin = dp(4);
        collapseLp.rightMargin = dp(4);
        head.addView(btnCollapse, collapseLp);

        btnMore = new TextView(this);
        btnMore.setText("⋯");
        btnMore.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 17);
        btnMore.setTextColor(ronovaSkin ? 0xFFEADFD8 : (candySkin ? 0xFF0F172A
                : (lightSkin ? 0xFF334155 : (pixelSkin ? px(0xFF334155) : 0xFFE7E3EB))));
        btnMore.setGravity(Gravity.CENTER);
        GradientDrawable moreBg = new GradientDrawable();
        moreBg.setShape(GradientDrawable.OVAL);
        moreBg.setColor(ronovaSkin ? 0xFF1A0D13 : (candySkin ? 0xFFEEF2F9
                : (lightSkin ? 0xFFEEF2F9 : (pixelSkin ? px(0xFFEEF2F9) : 0x16FFFFFF))));
        moreBg.setStroke(dp(1), ronovaSkin ? 0x55C8102E : (candySkin ? 0xFFE2E8F0
                : (lightSkin ? 0xFFE2E8F0 : (pixelSkin ? px(0xFFE2E8F0) : 0x18FFFFFF))));
        btnMore.setBackground(moreBg);
        btnMore.setOnClickListener(v -> showEditMoreMenu(v));
        head.addView(btnMore, new LinearLayout.LayoutParams(dp(28), dp(28)));

        card.addView(head, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        View divider = new View(this);
        divider.setBackgroundColor(candySkin ? 0xFFE2E8F0
                : (lightSkin ? 0xFFE2E8F0 : (pixelSkin ? px(0xFFE2E8F0) : 0x12FFFFFF)));
        LinearLayout.LayoutParams dividerLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1));
        dividerLp.topMargin = dp(4);
        card.addView(divider, dividerLp);

        // ---- 第二行：未选中 = 全局动作 ----
        editGlobalRow = new LinearLayout(this);
        editGlobalRow.setOrientation(LinearLayout.HORIZONTAL);
        editGlobalRow.setGravity(Gravity.CENTER_VERTICAL);
        editGlobalRow.setPadding(0, dp(6), 0, 0);
        editGlobalRow.setMinimumHeight(dp(29));

        btnWall = editPill("背景", false);
        btnWall.setOnClickListener(v -> showWallSettings());
        editGlobalRow.addView(btnWall);

        btnWidget = editPill("小组件", false);
        btnWidget.setOnClickListener(v -> openWidgetSettings());
        editGlobalRow.addView(btnWidget, editPillLp());

        btnClear = editPill("清空", true);
        btnClear.setOnClickListener(v -> confirmClear());
        editGlobalRow.addView(btnClear, editPillLp());

        TextView globalHint = new TextView(this);
        globalHint.setText("更多操作收在右侧菜单");
        globalHint.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 8.2f);
        globalHint.setTextColor(candySkin ? 0xFF55657D
                : (lightSkin ? 0xFF7C8AA0 : (pixelSkin ? px(0xFF7C8AA0) : 0xFF66626D)));
        globalHint.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        globalHint.setSingleLine(true);
        globalHint.setEllipsize(TextUtils.TruncateAt.END);
        editGlobalRow.addView(globalHint, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        card.addView(editGlobalRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // ---- 第二行：已选中 = 尺寸 / 图标 / 移出 ----
        editSelectionRow = new LinearLayout(this);
        editSelectionRow.setOrientation(LinearLayout.HORIZONTAL);
        editSelectionRow.setGravity(Gravity.CENTER_VERTICAL);
        editSelectionRow.setPadding(0, dp(6), 0, 0);
        editSelectionRow.setMinimumHeight(dp(29));
        editSelectionRow.setVisibility(View.GONE);

        sizeGroup = new LinearLayout(this);
        sizeGroup.setOrientation(LinearLayout.HORIZONTAL);
        sizeGroup.setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable segBg = new GradientDrawable();
        segBg.setCornerRadius(dp(candySkin ? 8 : 9));
        segBg.setColor(candySkin ? 0xFFEEF2F9
                : (lightSkin ? 0xFFEEF2F9 : (pixelSkin ? px(0xFFEEF2F9) : 0x0CFFFFFF)));
        segBg.setStroke(dp(1), candySkin ? 0xFFE2E8F0
                : (lightSkin ? 0xFFE2E8F0 : (pixelSkin ? px(0xFFE2E8F0) : 0x10FFFFFF)));
        sizeGroup.setBackground(segBg);
        sizeGroup.setPadding(dp(2), dp(2), dp(2), dp(2));
        segSmall = segButton("小");
        segMed = segButton("中");
        segWide = segButton("宽");
        sizeGroup.addView(segSmall);
        sizeGroup.addView(segMed, segLp());
        sizeGroup.addView(segWide, segLp());
        editSelectionRow.addView(sizeGroup);

        btnIcon = editPill("图标", false);
        btnIcon.setOnClickListener(v -> cycleIconStyle());
        editSelectionRow.addView(btnIcon, editPillLp());

        btnRemove = editPill("移出", true);
        btnRemove.setOnClickListener(v -> removeSelected());
        editSelectionRow.addView(btnRemove, editPillLp());

        editHint = new TextView(this);
        editHint.setText("长按拖动可跨屏换位");
        editHint.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 8.2f);
        editHint.setTextColor(candySkin ? 0xFF55657D
                : (lightSkin ? 0xFF7C8AA0 : (pixelSkin ? px(0xFF7C8AA0) : 0xFF66626D)));
        editHint.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        editHint.setSingleLine(true);
        editHint.setEllipsize(TextUtils.TruncateAt.END);
        editSelectionRow.addView(editHint, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        card.addView(editSelectionRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        return bar;
    }

    private LinearLayout.LayoutParams editPillLp() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dp(4);
        return lp;
    }

    private LinearLayout.LayoutParams segLp() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dp(2);
        return lp;
    }

    /** 编辑栏上的小药丸按钮 */
    private TextView editPill(String text, boolean danger) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 9.2f);
        t.setTextColor(danger ? (ronovaSkin ? 0xFFF24A6B : (lightSkin ? 0xFFB42318 : (pixelSkin ? px(0xFFB42318) : (candySkin ? cy(0xFFB42318) : 0xFFFF9AA4))))
                : (ronovaSkin ? 0xFFEADFD8 : (lightSkin ? 0xFF334155 : (pixelSkin ? px(0xFF334155) : (candySkin ? cy(0xFF334155) : 0xFFC4C0CB)))));
        t.setGravity(Gravity.CENTER);
        t.setMinHeight(dp(24));
        t.setPadding(dp(9), dp(3), dp(9), dp(3));
        t.setSingleLine(true);
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(ronovaSkin ? 3 : (candySkin ? 8 : 7)));
        if (danger) {
            g.setColor(ronovaSkin ? 0xFF2A0F16 : (candySkin ? 0xFFFDECEA
                    : (lightSkin ? 0xFFFDECEA : (pixelSkin ? px(0xFFFDECEA) : 0x14FF6473))));
            g.setStroke(dp(1), ronovaSkin ? 0x88C8102E : (candySkin ? 0x33B42318
                    : (lightSkin ? 0x33B42318 : (pixelSkin ? px(0x33B42318) : 0x26FF6473))));
        } else {
            g.setColor(ronovaSkin ? 0xFF1A0D13 : (candySkin ? 0xFFEEF2F9
                    : (lightSkin ? 0xFFEEF2F9 : (pixelSkin ? px(0xFFEEF2F9) : 0x0EFFFFFF))));
            g.setStroke(dp(1), ronovaSkin ? 0x55C8102E : (candySkin ? 0xFFE2E8F0
                    : (lightSkin ? 0xFFE2E8F0 : (pixelSkin ? px(0xFFE2E8F0) : 0x14FFFFFF))));
        }
        t.setBackground(g);
        return t;
    }

    /** 编辑栏右下角「更多」菜单：设置 / 恢复默认布局，保留旧工具栏能力 */
    private void showEditMoreMenu(View anchor) {
        if (editMoreMenu != null) {
            try { editMoreMenu.dismiss(); } catch (Exception ignored) { Logs.once("MainActivity.java:3281", ignored); }
            editMoreMenu = null;
        }
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(6), dp(6), dp(6), dp(6));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(ronovaSkin ? 0xFF120A0E : (candySkin ? 0xFFFFFFFF : 0xFF1B1822));
        bg.setCornerRadius(dp(ronovaSkin ? 4 : (candySkin ? 8 : 14)));
        bg.setStroke(dp(1), ronovaSkin ? 0x66C8102E : (candySkin ? 0xFFE2E8F0 : 0x2AFFFFFF));
        box.setBackground(bg);

        TextView settings = editMenuItem("设置");
        settings.setOnClickListener(v -> {
            dismissEditMoreMenu();
            showSettings();
        });
        box.addView(settings);

        TextView reset = editMenuItem("恢复默认布局");
        reset.setTextColor(0xFFFF9AA4);
        reset.setOnClickListener(v -> {
            dismissEditMoreMenu();
            doReset();
        });
        box.addView(reset);

        editMoreMenu = new PopupWindow(box, dp(172), ViewGroup.LayoutParams.WRAP_CONTENT, true);
        editMoreMenu.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        editMoreMenu.setOutsideTouchable(true);
        editMoreMenu.setElevation(dp(14));
        editMoreMenu.setOnDismissListener(() -> editMoreMenu = null);
        editMoreMenu.showAsDropDown(anchor, 0, dp(6), Gravity.TOP | Gravity.END);
    }

    private TextView editMenuItem(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
        t.setTextColor(ronovaSkin ? 0xFFEADFD8 : (candySkin ? 0xFF0F172A : 0xFFF1EEF4));
        t.setGravity(Gravity.CENTER_VERTICAL);
        t.setPadding(dp(12), dp(9), dp(12), dp(9));
        t.setOnClickListener(v -> { });
        return t;
    }

    private void dismissEditMoreMenu() {
        if (editMoreMenu != null) {
            try { editMoreMenu.dismiss(); } catch (Exception ignored) { Logs.once("MainActivity.java:3329", ignored); }
            editMoreMenu = null;
        }
    }

    private LinearLayout.LayoutParams marginLp(int m) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = m;
        return lp;
    }

    /** 多选添加磁贴的工具条：取消 | 已选 N | 全选 | 添加到桌面 */
    private LinearLayout buildMultiBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(candySkin ? 0xFFEEF2F9 : 0xF2131318);
        bar.setMinimumHeight(dp(TOOLBAR_H));
        bar.setPadding(dp(12), 0, dp(12), 0);
        bar.setVisibility(View.GONE);

        btnMultiCancel = new TextView(this);
        btnMultiCancel.setText("取消");
        btnMultiCancel.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        btnMultiCancel.setTextColor(candySkin ? 0xFF55657D : 0xFF9A9AA6);
        btnMultiCancel.setPadding(0, dp(10), dp(14), dp(10));
        btnMultiCancel.setOnClickListener(v -> exitMultiSelect());
        bar.addView(btnMultiCancel);

        multiCount = new TextView(this);
        multiCount.setText("选择应用");
        multiCount.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
        multiCount.setTextColor(candySkin ? 0xFF0F172A : 0xFFFFFFFF);
        multiCount.setGravity(Gravity.CENTER);
        bar.addView(multiCount, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        btnMultiAll = new TextView(this);
        btnMultiAll.setText("全选");
        btnMultiAll.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
        btnMultiAll.setTextColor(candySkin ? 0xFF2457F5 : 0xFFD8D8DE);
        btnMultiAll.setPadding(dp(10), dp(10), dp(10), dp(10));
        btnMultiAll.setOnClickListener(v -> toggleSelectAll());
        bar.addView(btnMultiAll);

        btnMultiAdd = new TextView(this);
        btnMultiAdd.setText("添加");
        btnMultiAdd.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
        btnMultiAdd.setTextColor(0xFFFFFFFF);
        GradientDrawable addBg = new GradientDrawable();
        addBg.setColor(ACCENT);
        addBg.setCornerRadius(dp(4));
        btnMultiAdd.setBackground(addBg);
        multiAddBg = addBg;
        btnMultiAdd.setPadding(dp(14), dp(7), dp(14), dp(7));
        btnMultiAdd.setOnClickListener(v -> addSelectedApps());
        bar.addView(btnMultiAdd);

        btnMultiUninstall = new TextView(this);
        btnMultiUninstall.setText("卸载");
        btnMultiUninstall.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
        btnMultiUninstall.setTextColor(0xFFFF8A8A);
        btnMultiUninstall.setPadding(dp(12), dp(10), dp(4), dp(10));
        btnMultiUninstall.setOnClickListener(v -> confirmUninstallSelected());
        bar.addView(btnMultiUninstall);

        return bar;
    }

    private TextView segButton(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 9.2f);
        t.setGravity(Gravity.CENTER);
        t.setMinWidth(dp(30));
        t.setMinHeight(dp(23));
        t.setPadding(dp(8), dp(3), dp(8), dp(3));
        t.setOnClickListener(v -> {
            TileSpec sel = specOf(selectedTile);
            if (sel != null && sel.isPicture()) {
                // 图片磁贴：左键竖版 2×4，右键横版 4×2（中键隐藏）
                changePicSize(t == segSmall ? 2 : 4);
            } else {
                int span = t == segSmall ? 1 : (t == segMed ? 2 : 4);
                changeSize(span);
            }
        });
        return t;
    }

    private FrameLayout buildAppPane() {
        // 若娜瓦皮肤：全部应用页换成「命之座 · 七元素星图」整页自绘，旧的字母列表不再创建
        if (ronovaSkin) return buildRonovaAppsPane();
        // 空月之歌皮肤：全部应用页换成「月面星图」整页自绘
        if (moonSkin) return buildMoonAppsPane();
        FrameLayout paneView = new FrameLayout(this);
        paneView.setBackgroundColor(Color.BLACK);
        // 空白处（表头/搜索栏/吸顶字母条）自己兜住触摸，否则会穿透到下面的磁贴页点开应用
        paneView.setClickable(true);
        paneView.setFocusable(true);

        // 浅色/图片应用页壁纸时，表头和搜索栏后面压一层顶部渐变；
        // 只负责把背景压暗，不遮列表，也不改现有文字颜色。
        appsTopScrim = new View(this);
        GradientDrawable scrim = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xCC000000, 0x00000000});
        appsTopScrim.setBackground(scrim);
        appsTopScrim.setVisibility(View.GONE);
        FrameLayout.LayoutParams scrimLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(220));
        scrimLp.gravity = Gravity.TOP;
        paneView.addView(appsTopScrim, scrimLp);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        paneView.addView(col, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        headerBox = new LinearLayout(this);
        headerBox.setOrientation(LinearLayout.HORIZONTAL);
        headerBox.setGravity(Gravity.CENTER_VERTICAL);
        headerBox.setPadding(dp(12), dp(8), dp(12), 0);

        TextView back = new TextView(this);
        back.setText("‹");
        back.setTextSize(TypedValue.COMPLEX_UNIT_DIP, ronovaSkin || moonSkin ? 21 : 26);
        back.setTextColor(moonSkin ? 0xFFEAF3FF : (ronovaSkin ? 0xFFEADFD8 : (candySkin ? 0xFF0F172A : 0xFFFFFFFF)));
        back.setTypeface(Typeface.create(ronovaSkin || moonSkin ? "serif" : "sans-serif-light", Typeface.NORMAL));
        back.setGravity(Gravity.CENTER);
        back.setOnClickListener(v -> showStart());
        if (ronovaSkin) {
            GradientDrawable bb = new GradientDrawable();
            bb.setCornerRadius(dp(3));
            bb.setColor(0x660C0508);
            bb.setStroke(dp(1), 0x99C8102E);
            back.setBackground(bb);
            back.setShadowLayer(dp(4), 0, dp(1), 0xAA060407);
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(dp(32), dp(32));
            blp.rightMargin = dp(10);
            headerBox.addView(back, blp);
        } else if (moonSkin) {
            GradientDrawable bb = new GradientDrawable();
            bb.setCornerRadius(dp(9));
            bb.setColor(0x26101838);
            bb.setStroke(dp(1), 0x557FB8F0);
            back.setBackground(bb);
            back.setShadowLayer(dp(5), 0, dp(1), 0x99040A1C);
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(dp(34), dp(34));
            blp.rightMargin = dp(10);
            headerBox.addView(back, blp);
        } else {
            back.setPadding(dp(4), 0, dp(10), dp(2));
            headerBox.addView(back);
        }

        listTitle = new TextView(this);
        listTitle.setText(ronovaSkin || moonSkin ? "全部应用" : "すべてのアプリ");
        listTitle.setTextSize(TypedValue.COMPLEX_UNIT_DIP, ronovaSkin || moonSkin ? 19 : 11);
        listTitle.setTextColor(moonSkin ? 0xFFEAF3FF : (ronovaSkin ? 0xFFEADFD8 : (lightSkin ? 0xFF55657D : (pixelSkin ? 0xFFA09CC8 : (candySkin ? 0xFF55657D : 0x8AFFFFFF)))));
        listTitle.setTypeface(Typeface.create(ronovaSkin || moonSkin ? "serif" : "sans-serif-medium", Typeface.NORMAL));
        listTitle.setLetterSpacing(ronovaSkin ? 0.16f : (moonSkin ? 0.18f : 0.26f));
        if (ronovaSkin) {
            listTitle.setSingleLine(true);
            listTitle.setShadowLayer(dp(6), 0, dp(1), 0xCC060407);
        }
        if (moonSkin) {
            listTitle.setSingleLine(true);
            listTitle.setShadowLayer(dp(6), 0, dp(1), 0xAA040A1C);
        }
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.weight = 1f;
        headerBox.addView(listTitle, tlp);

        // 应用列表右上角：随时进设置，不必先进编辑模式
        TextView setBtn = new TextView(this);
        setBtn.setText("设置");
        setBtn.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
        setBtn.setTextColor(moonSkin ? 0xFF9CCBFF : (ronovaSkin ? 0xFFF24A6B : (candySkin ? 0xFF2457F5 : (lightSkin ? 0xFF2457F5 : (pixelSkin ? px(0xFF2457F5) : 0xCCFFFFFF)))));
        if (ronovaSkin) setBtn.setShadowLayer(dp(5), 0, dp(1), 0xCC060407);
        if (moonSkin) setBtn.setShadowLayer(dp(5), 0, dp(1), 0xAA040A1C);
        setBtn.setPadding(dp(10), dp(6), dp(4), dp(6));
        setBtn.setOnClickListener(v -> showSettings());
        headerBox.addView(setBtn);
        col.addView(headerBox);

        multiBar = buildMultiBar();
        col.addView(multiBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(TOOLBAR_H)));

        LinearLayout searchWrap = new LinearLayout(this);
        searchWrap.setOrientation(LinearLayout.VERTICAL);
        searchWrap.setPadding(dp(16), dp(10), dp(16), dp(4));
        searchBox = new EditText(this);
        searchBox.setHint(ronovaSkin ? "搜应用 · 名称 / 拼音 / 元素" : "搜应用");
        searchBox.setHintTextColor(moonSkin ? 0xFF7FA3D4 : (ronovaSkin ? 0xFF8A7A78 : 0x7AFFFFFF));
        searchBox.setTextColor(moonSkin ? 0xFFEAF3FF : (ronovaSkin ? 0xFFEADFD8 : (lightSkin ? 0xFF0F172A : (pixelSkin ? 0xFFE9E6FF : (candySkin ? 0xFF0F172A : 0xFFFFFFFF)))));
        searchBox.setHintTextColor(moonSkin ? 0xFF7FA3D4 : (ronovaSkin ? 0xFF8A7A78 : (lightSkin ? 0xFF7C8AA0 : (pixelSkin ? 0xFFA09CC8 : (candySkin ? 0xFF55657D : 0x66FFFFFF)))));
        searchBox.setTextSize(TypedValue.COMPLEX_UNIT_DIP, ronovaSkin || moonSkin ? 13.5f : 13);
        if (ronovaSkin) {
            GradientDrawable sbg = new GradientDrawable();
            sbg.setColor(0x66060407);
            sbg.setCornerRadius(dp(2));
            sbg.setStroke(dp(1), 0x66C8102E);
            searchBox.setBackground(sbg);
            searchBox.setPadding(dp(14), 0, dp(14), 0);
            searchBox.setMinHeight(dp(44));
            searchBox.setShadowLayer(dp(5), 0, dp(1), 0x66060407);
        } else if (moonSkin) {
            GradientDrawable sbg = new GradientDrawable();
            sbg.setColor(0x33101838);
            sbg.setCornerRadius(dp(12));
            sbg.setStroke(dp(1), 0x557FB8F0);
            searchBox.setBackground(sbg);
            searchBox.setPadding(dp(14), 0, dp(14), 0);
            searchBox.setMinHeight(dp(44));
            searchBox.setShadowLayer(dp(6), 0, dp(1), 0x99040A1C);
        } else if (lightSkin) {
            // 浅色皮肤：白底圆角卡片。必须走 setBackground(drawable)，
            // 之前的 setBackgroundColor 会把圆角和描边整个覆盖成硬边白条。
            GradientDrawable sbg = new GradientDrawable();
            sbg.setColor(0xFFFFFFFF);
            sbg.setCornerRadius(dp(8));
            sbg.setStroke(dp(1), 0xFFE2E8F0);
            searchBox.setBackground(sbg);
        } else if (candySkin) {
            // 钴蓝秩序：搜索框也是白卡、8dp 圆角、1dp 冷灰线。
            GradientDrawable sbg = new GradientDrawable();
            sbg.setColor(0xFFFFFFFF);
            sbg.setCornerRadius(dp(8));
            sbg.setStroke(dp(1), 0xFFE2E8F0);
            searchBox.setBackground(sbg);
        } else {
            searchBox.setBackgroundColor(pixelSkin ? px(0xFFFFFFFF) : 0x00000000);
        }
        searchBox.setSingleLine(true);
        searchBox.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        if (!ronovaSkin && !moonSkin) {
            // 圆角卡片要留左右内边距，非卡片皮肤贴边即可
            searchBox.setPadding((lightSkin || candySkin) ? dp(12) : 0, dp(6),
                    (lightSkin || candySkin) ? dp(12) : 0, dp(8));
        }
        searchBox.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) { buildAppList(s.toString()); }
        });
        searchWrap.addView(searchBox, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        View searchLine = new View(this);
        searchLine.setBackgroundColor(moonSkin ? 0x227FB8F0 : (ronovaSkin ? 0x66C8102E : (lightSkin ? 0xFFE2E8F0 : (candySkin ? 0xFFE2E8F0 : (pixelSkin ? 0xFF2E2B52 : 0x26FFFFFF)))));
        if (ronovaSkin || moonSkin) searchLine.setVisibility(View.GONE);
        searchWrap.addView(searchLine, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));
        col.addView(searchWrap);

        stickyLetter = new StickyLetterView(this);
        stickyLetter.setLight(lightSkin || ronovaSkin || candySkin);
        stickyLetter.setRonova(ronovaSkin);
        // 高度和旧 TextView 版本（11sp 文本 + 上下 padding）保持一致
        col.addView(stickyLetter, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(19)));

        appList = new ListView(this);
        appList.setDivider(null);
        appList.setDividerHeight(0);
        appList.setSelector(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        appList.setCacheColorHint(Color.TRANSPARENT);
        appList.setVerticalScrollBarEnabled(false);
        appList.setOverScrollMode(View.OVER_SCROLL_NEVER);
        appAdapter = new AppAdapter();
        appList.setAdapter(appAdapter);
        appList.setOnScrollListener(new AbsListView.OnScrollListener() {
            @Override public void onScrollStateChanged(AbsListView v, int state) {}
            @Override public void onScroll(AbsListView v, int first, int visible, int total) {
                if (first < 0 || first >= appItems.size()) return;
                AppItem head = appItems.get(first);
                String letter = head.letter;
                if (letter == null || letter.isEmpty()) return;
                if (letterRail != null) letterRail.setActive(letter);
                // 索引条跳转进行中不动吸顶条：setText 每次都可能触发整列 relayout，
                // 会打断 smoothScrollToPositionFromTop 的多阶段滚动，让目标停在视口底部
                if (SystemClock.uptimeMillis() < railJumpUntil) return;
                // 列表里那条字母带本身就在屏幕上时不必再吸顶，否则会看到两个 A
                boolean bandVisible = head.type == 0;
                boolean show = lastQuery.isEmpty() && !bandVisible;
                // StickyLetterView 全部走 invalidate，滚动期间不产生 requestLayout
                stickyLetter.update(letter, show);
            }
        });
        letterRail = new LetterRail(this);
        letterRail.setLight(lightSkin || ronovaSkin);
        letterRail.setRonova(ronovaSkin);
        letterRail.setCandy(candySkin);
        letterRail.setOnPick(letter -> {
            for (int i = 0; i < appItems.size(); i++) {
                AppItem it = appItems.get(i);
                if (it.type == 0 && letter.equals(it.letter)) {
                    final int target = i;
                    // setSelection 在触摸模式下不生效；smooth 的远距离滚动被 relayout
                    // 打断会停在半路，所以跳转期间冻结吸顶条更新，并在末尾补一跳校准
                    railJumpUntil = SystemClock.uptimeMillis() + 700;
                    appList.post(() -> {
                        appList.smoothScrollToPositionFromTop(target, 0, 240);
                        appList.postDelayed(() -> {
                            appList.smoothScrollToPositionFromTop(target, 0, 140);
                            railJumpUntil = SystemClock.uptimeMillis() + 200;
                        }, 300);
                    });
                    break;
                }
            }
        });

        FrameLayout listWrap = new FrameLayout(this);
        listWrap.addView(appList, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        // 往里缩一点：贴着屏幕边缘会被系统的返回手势区吃掉，点不动
        FrameLayout.LayoutParams railLp = new FrameLayout.LayoutParams(
                dp(28), ViewGroup.LayoutParams.MATCH_PARENT);
        railLp.gravity = Gravity.RIGHT;
        railLp.rightMargin = dp(12);
        listWrap.addView(letterRail, railLp);
        col.addView(listWrap, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        return paneView;
    }

    /** 若娜瓦皮肤全部应用页：不建任何旧列表控件，只挂一张整页自绘的命题座星图 */
    private FrameLayout buildRonovaAppsPane() {
        FrameLayout paneView = new FrameLayout(this);
        paneView.setBackgroundColor(0xFF040307);
        paneView.setClickable(true);
        paneView.setFocusable(true);
        loadRonovaElemOverride();
        ronovaApps = new RonovaConstellationView(this, new RonovaConstellationView.Host() {
            @Override public List<AppInfo> allApps() { return allApps; }
            @Override public Bitmap iconOf(AppInfo a) { return MainActivity.this.iconOf(a); }
            @Override public int elementOf(AppInfo a) { return MainActivity.this.elementOf(a); }
            @Override public void onLaunch(AppInfo a) { launch(a); }
            @Override public void onBack() { showStart(); }
            @Override public void onOpenSettings() { showSettings(); }
            @Override public void onAssignElement(AppInfo a, int elem) {
                if (a == null || a.pkg == null) return;
                ronovaElemOverride.put(a.pkg, elem);
                Settings.setRonovaElemMap(MainActivity.this, ronovaElemOverride);
            }
            @Override public int onAddTiles(List<AppInfo> apps) {
                HashSet<String> pkgs = new HashSet<>();
                for (AppInfo a : apps) if (a != null && a.pkg != null) pkgs.add(a.pkg);
                return addAppsAsTiles(pkgs);
            }
            @Override public void onUninstall(List<AppInfo> apps) {
                HashSet<String> pkgs = new HashSet<>();
                for (AppInfo a : apps) if (a != null && a.pkg != null) pkgs.add(a.pkg);
                confirmUninstallPkgs(pkgs);
            }
            @Override public void toast(String msg) { MainActivity.this.toast(msg); }
            @Override public boolean tapSuppressed() { return System.currentTimeMillis() < suppressTapUntil; }
            @Override public boolean hapticEnabled() { return Settings.haptic(MainActivity.this); }
        });
        paneView.addView(ronovaApps, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        return paneView;
    }

    private FrameLayout buildMoonAppsPane() {
        FrameLayout paneView = new FrameLayout(this);
        paneView.setBackgroundColor(Color.TRANSPARENT);
        paneView.setClickable(true);
        paneView.setFocusable(true);
        moonApps = new MoonTrackView(this, new MoonTrackView.Host() {
            @Override public List<AppInfo> allApps() { return allApps; }
            @Override public Bitmap iconOf(AppInfo a) { return MainActivity.this.iconOf(a); }
            @Override public boolean iconCached(AppInfo a) { return a != null && a.pkg != null && iconCache.get(a.pkg) != null; }
            @Override public void onLaunch(AppInfo a) { launch(a); }
            @Override public void onBack() { showStart(); }
            @Override public void onOpenSettings() { showSettings(); }
            @Override public int onAddTiles(List<AppInfo> apps) {
                HashSet<String> pkgs = new HashSet<>();
                for (AppInfo a : apps) if (a != null && a.pkg != null) pkgs.add(a.pkg);
                return addAppsAsTiles(pkgs);
            }
            @Override public void onUninstall(List<AppInfo> apps) {
                HashSet<String> pkgs = new HashSet<>();
                for (AppInfo a : apps) if (a != null && a.pkg != null) pkgs.add(a.pkg);
                confirmUninstallPkgs(pkgs);
            }
            @Override public boolean hapticEnabled() { return Settings.haptic(MainActivity.this); }
        });
        // 全部应用页动态壁纸：录屏「月灵晶塔」处理后的循环视频（已去游戏 UI / UID），垫在 moonApps 之下；
        // 解码启动成功后回调 setVideoBackdrop(true) → MoonTrackView 不再自绘静态底图，只叠压暗层/星点/星轨/图标
        moonVideo = new MoonVideoBg(this);
        moonVideo.setListener(rendering -> {
            if (moonApps != null) moonApps.setVideoBackdrop(rendering);
        });
        paneView.addView(moonVideo, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        paneView.addView(moonApps, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        moonApps.attachVideoLayer(moonVideo);
        searchBox = moonApps.getSearchBox();
        // 建视图时就把 insets 推给星盘：预热底图按最终几何画，进页不再重建
        moonApps.setSystemInsets(realTop, insetBottom, insetIme);
        // 启动后空闲时预热星盘条目（图标裁切 / 分组 / 分类）与静态底图，首次切到全部应用页不再现算
        paneView.postDelayed(() -> {
            if (moonApps == null || isFinishing() || isDestroyed()) return;
            if (pane != PANE_APPS) {
                // 页面保持 INVISIBLE（而非 GONE）才能参与布局拿到尺寸，底图才有处可画
                if (appPane != null && appPane.getVisibility() == View.GONE
                        && pane == PANE_START) appPane.setVisibility(View.INVISIBLE);
                moonApps.warmUp();
                paneView.postDelayed(() -> {
                    if (moonApps != null && pane != PANE_APPS) moonApps.warmBackdrop();
                }, 420);
            }
        }, 2000);
        return paneView;
    }

    private void loadRonovaElemOverride() {
        ronovaElemOverride.clear();
        ronovaElemOverride.putAll(Settings.ronovaElemMap(this));
    }

    // ================= 应用数据 =================

    /** 应用安装/卸载/更新：标记列表需要重扫，并合并短时间内的多次广播 */
    private void markAppsDirty() {
        markAppsDirty(null, false, false, false);
    }

    private void markAppsDirty(String pkg, boolean added, boolean removed, boolean forceBoard) {
        ui.post(() -> {
            if (isFinishing() || isDestroyed()) return;
            if (pkg != null && !pkg.isEmpty()) {
                if (added) pendingAddedPkgs.add(pkg);
                if (removed) pendingRemovedPkgs.add(pkg);
            }
            if (forceBoard) appForceBoard = true;
            appsDirty = true;
            appReloadRetries = 0;
            scheduleAppReload(forceBoard ? 120 : 320);
        });
    }

    private void scheduleAppReload(long delayMs) {
        if (appReloadPosted) return;
        appReloadPosted = true;
        ui.postDelayed(() -> {
            appReloadPosted = false;
            if (isFinishing() || isDestroyed()) return;
            reloadApps();
        }, Math.max(0, delayMs));
    }

    /**
     * 廉价判断「应用集合可能变了没有」，用于 onResume 决定要不要立刻重扫。
     *
     * 只看两件事：LauncherApps 的条目数与上次扫描是否一致、以及最近有没有包变动。
     * 比全量 scanApps() 便宜得多，也足够避开「按 Home 回桌面就把整桌磁贴重建一遍」。
     * 数量一致但换了应用（一装一卸）时这里会漏判 —— 由 ACTION_PACKAGE_* 广播兜底，
     * 那些路径会显式设 appForceBoard，不依赖本方法。
     */
    private boolean appSetMaybeChanged() {
        if (allApps.isEmpty()) return true;
        if (!pendingAddedPkgs.isEmpty() || !pendingRemovedPkgs.isEmpty()) return true;
        try {
            LauncherApps la = (LauncherApps) getSystemService(LAUNCHER_APPS_SERVICE);
            if (la == null) return true;
            List<LauncherActivityInfo> infos = la.getActivityList(null, Process.myUserHandle());
            if (infos == null) return true;
            // 用条数比对而不是包名集合：这里只求快。误判成「变了」的代价只是多扫一次；
            // 「一装一卸数量恰好不变」的情况由 ACTION_PACKAGE_* 广播显式置 appForceBoard 兜底。
            int now = infos.size();
            HashSet<String> pkgs = new HashSet<>();
            for (AppInfo a : allApps) {
                if (a != null && a.pkg != null) pkgs.add(a.pkg);
            }
            return now != pkgs.size();
        } catch (Throwable ignored) {
            return true;   // 查不到就按「可能变了」处理，宁可多扫
        }
    }

    /**
     * 重新扫描应用列表。LauncherApps 在部分 ROM 上会缓存旧结果：
     * 新装应用看不到、已卸载应用还在。这里始终用 PackageManager 再合并一遍，
     * 并按包名集合判断是否真的发生变化，避免「数量没变但换了应用」时漏刷新。
     */
    private void reloadApps() {
        boolean forceBoard = appForceBoard;
        appForceBoard = false;
        HashSet<String> before = appPackages();

        allApps.clear();
        loadApps();

        // 包管理器已经确认卸载、但 LauncherApps 还缓存着的包，直接从列表里剔除
        if (!pendingRemovedPkgs.isEmpty()) {
            for (String p : new ArrayList<>(pendingRemovedPkgs)) {
                if (!packageInstalled(p)) allApps.removeIf(a -> p.equals(a.pkg));
            }
        }

        HashSet<String> after = appPackages();
        boolean setChanged = !before.equals(after);
        if (setChanged || forceBoard) {
            // 重装/更新后图标、名称、版本号都可能变化，旧缓存必须一起清掉
            iconCache.evictAll();
            clearAppListIcons();
            tintCache.clear();
            boundsCache.clear();
            styleCache.clear();
            verCache.clear();
            zzzResetIconCaches();   // 新艾利都终端：应用增减/更新后重算游戏归类与图标 dataURL（内存+落盘缓存一起重置，按 lastUpdateTime 校验自动重算变动的）
        }

        // 卸载时记下的磁贴先尝试恢复；再清理仍然失效的磁贴
        boolean restored = restoreMissingTiles();
        boolean sanitized = sanitizeSpecs();

        // 新装应用自动补到桌面（首次扫描不补，避免第一次启动把整机应用铺满）
        boolean addedTiles = false;
        if (!before.isEmpty()) {
            for (String pkg : after) {
                if (before.contains(pkg) || findApp(pkg) == null || hasSpec(pkg)) continue;
                addNewAppTile(pkg);
                addedTiles = true;
            }
        }
        if (addedTiles) PinnedStore.save(this, specs);

        // LauncherApps 偶尔晚一拍才刷新：广播已到但列表里还没有的包，短延迟重试几次
        pendingAddedPkgs.removeIf(p -> findApp(p) != null || !packageInstalled(p));
        pendingRemovedPkgs.removeIf(p -> findApp(p) == null);
        appsDirty = !pendingAddedPkgs.isEmpty() || !pendingRemovedPkgs.isEmpty();
        if (appsDirty && appReloadRetries < 3) {
            appReloadRetries++;
            appForceBoard = true;
            scheduleAppReload(600);
        } else if (!appsDirty) {
            appReloadRetries = 0;
        } else {
            // 重试到上限仍拿不到，放弃等待，避免广播丢包后无限扫描
            pendingAddedPkgs.clear();
            pendingRemovedPkgs.clear();
            appsDirty = false;
            appReloadRetries = 0;
        }

        lastAppScanAt = SystemClock.uptimeMillis();
        if (forceBoard || setChanged || restored || sanitized || addedTiles) buildBoard();
        // 只有应用页在前台时才重建列表，回桌面时的无变化补扫不打断应用页滚动位置
        if (appList != null && pane == PANE_APPS) buildAppList(lastQuery);
        if (ronovaApps != null && pane == PANE_APPS) ronovaApps.refreshData();
        if (moonApps != null && pane == PANE_APPS) moonApps.refreshData();
        if (moonDesk != null) moonDesk.onAppsChanged(setChanged || forceBoard);
        if (zzzView != null && (setChanged || forceBoard)) zzzPushSnapshots();   // 新艾利都终端：应用增减/图标变化后重推
        writeDebugLayout();
        android.util.Log.d("YOH", "reload apps=" + allApps.size()
                + " changed=" + setChanged + " board=" + (forceBoard || setChanged || restored || sanitized || addedTiles));
    }

    private HashSet<String> appPackages() {
        HashSet<String> out = new HashSet<>();
        for (AppInfo a : allApps) if (a != null && a.pkg != null) out.add(a.pkg);
        return out;
    }

    /** 卸载时把应用磁贴暂存起来：重新安装后能回到原来的位置，而不是永久消失 */
    private boolean restoreMissingTiles() {
        ArrayList<TileSpec> missing = PinnedStore.loadMissing(this);
        if (missing.isEmpty()) {
            android.util.Log.d("YOH", "restore missing=0");
            return false;
        }
        android.util.Log.d("YOH", "restore missing=" + missing.size());
        boolean changed = false;
        ArrayList<TileSpec> remain = new ArrayList<>();
        for (TileSpec m : missing) {
            if (m == null || m.id == null || m.id.isEmpty()) continue;
            // 自愈：历史版本把 AI 小组件等非包名条目写进了暂存区（PinnedStore.rememberMissing
            // 早期没排除 isAi），这类 id 永远等不到「重装」，留着只会永久占位，直接丢弃。
            if (m.isSystem() || m.isPicture() || m.isWidget() || m.isVpn() || m.isAi()) continue;
            if (findApp(m.id) == null) {
                remain.add(m);
                continue;
            }
            if (hasSpec(m.id)) continue;
            android.util.Log.d("YOH", "restore tile " + m.id + " at " + m.row + "," + m.col);
            TileSpec s = m.copy();
            s.span = Math.max(1, Math.min(COLS, s.span));
            s.rowSpan = Math.max(1, Math.min(4, s.rowSpan));
            s.col = Math.max(0, Math.min(COLS - s.span, s.col));
            s.row = Math.max(0, s.row);
            boolean[][] occ = new boolean[400][COLS];
            for (TileSpec t : specs) markOcc(occ, t);
            if (!fits(occ, s.span, s.rowSpan, s.row, s.col)) {
                int[] p = nearestFree(occ, s.span, s.rowSpan, s.row, s.col);
                s.row = p[0];
                s.col = p[1];
            }
            specs.add(s);
            changed = true;
        }
        if (changed) PinnedStore.save(this, specs);
        PinnedStore.saveMissing(this, remain);
        return changed;
    }

    /** 新装应用补一块 1×1 磁贴，放在当前版面最近的空位；用户可再改尺寸/位置 */
    private void addNewAppTile(String pkg) {
        if (pkg == null || hasSpec(pkg)) return;
        boolean[][] occ = new boolean[400][COLS];
        for (TileSpec t : specs) markOcc(occ, t);
        int[] p = firstFree(occ, 1, 1);
        specs.add(new TileSpec(pkg, 1, 1, p[0], p[1]));
    }

    private void registerAppChangeListeners() {
        if (appChangeRegistered) return;
        appChangeRegistered = true;
        try {
            LauncherApps la = (LauncherApps) getSystemService(LAUNCHER_APPS_SERVICE);
            if (la != null) la.registerCallback(appsCallback);
        } catch (Throwable ignored) { Logs.once("MainActivity.java:3942", ignored); }
        try {
            IntentFilter filter = new IntentFilter();
            filter.addAction(Intent.ACTION_PACKAGE_ADDED);
            filter.addAction(Intent.ACTION_PACKAGE_REMOVED);
            filter.addAction(Intent.ACTION_PACKAGE_CHANGED);
            filter.addAction(Intent.ACTION_PACKAGE_REPLACED);
            filter.addDataScheme("package");
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(packageRx, filter, Context.RECEIVER_EXPORTED);
            } else {
                registerReceiver(packageRx, filter);
            }
        } catch (Throwable ignored) {
            // LauncherApps 回调仍然可用；广播注册失败不影响应用页刷新
        }
    }

    private void unregisterAppChangeListeners() {
        if (!appChangeRegistered) return;
        appChangeRegistered = false;
        try {
            LauncherApps la = (LauncherApps) getSystemService(LAUNCHER_APPS_SERVICE);
            if (la != null) la.unregisterCallback(appsCallback);
        } catch (Throwable ignored) { Logs.once("MainActivity.java:3967", ignored); }
        try { unregisterReceiver(packageRx); } catch (Throwable ignored) { Logs.once("MainActivity.java:3969", ignored); }
    }

    /**
     * 启动时先读上次扫描结果，让桌面磁贴不用等 LauncherApps 的 500–800ms 系统调用。
     * 缓存只存在应用私有目录；首帧后再后台扫描一次，应用增删/改语言时会自动校正。
     */
    private boolean loadCachedApps() {
        if (!allApps.isEmpty()) return true;
        try {
            SharedPreferences sp = getSharedPreferences("yohaku_app_cache", MODE_PRIVATE);
            String raw = sp.getString("apps_v1", "");
            if (raw == null || raw.isEmpty()) return false;
            org.json.JSONArray arr = new org.json.JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                org.json.JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                String pkg = o.optString("p", "");
                if (pkg.isEmpty() || getPackageName().equals(pkg)) continue;
                AppInfo a = new AppInfo();
                a.pkg = pkg;
                a.cls = o.optString("c", "");
                a.label = o.optString("l", pkg);
                String ini = o.optString("i", "");
                a.initial = ini.isEmpty() ? initialOf(a.label) : ini;
                allApps.add(a);
            }
        } catch (Throwable ignored) {
            allApps.clear();
        }
        if (allApps.isEmpty()) return false;
        // 缓存本身按上次的顺序保存；这里不再跑 Collator 排序。
        // ICU 首次 compare 会加载排序数据，放在启动路径上反而要多几百毫秒。
        lastScanOk = true;
        lastAppScanAt = SystemClock.uptimeMillis();
        android.util.Log.d("YOH", "apps=" + allApps.size() + " cached=true");
        return true;
    }

    private void saveAppsCache() {
        try {
            org.json.JSONArray arr = new org.json.JSONArray();
            for (AppInfo a : allApps) {
                if (a == null || a.pkg == null) continue;
                org.json.JSONObject o = new org.json.JSONObject();
                o.put("p", a.pkg);
                o.put("c", a.cls == null ? "" : a.cls);
                o.put("l", a.label == null ? a.pkg : a.label);
                o.put("i", a.initial == null ? "" : a.initial);
                arr.put(o);
            }
            getSharedPreferences("yohaku_app_cache", MODE_PRIVATE)
                    .edit().putString("apps_v1", arr.toString()).apply();
        } catch (Throwable ignored) { Logs.once("MainActivity.java:4022", ignored); }
    }

    /** 扫描应用列表，不直接改 allApps，便于放到后台线程执行。 */
    private ArrayList<AppInfo> scanApps() {
        ArrayList<AppInfo> out = new ArrayList<>();
        try {
            LauncherApps la = (LauncherApps) getSystemService(LAUNCHER_APPS_SERVICE);
            if (la != null) {
                List<LauncherActivityInfo> infos = la.getActivityList(null, Process.myUserHandle());
                if (infos != null) {
                    for (LauncherActivityInfo info : infos) {
                        if (info == null || info.getComponentName() == null) continue;
                        AppInfo a = makeApp(info.getComponentName().getPackageName(),
                                info.getComponentName().getClassName(), info.getLabel(), null);
                        if (a != null && findIn(out, a.pkg) == null) out.add(a);
                    }
                }
            }
        } catch (Throwable ignored) { Logs.once("MainActivity.java:4042", ignored); }

        // LauncherApps 偶发返回空缓存时，再用 PackageManager 兜底一次。
        if (out.isEmpty()) {
            try {
                Intent main = new Intent(Intent.ACTION_MAIN);
                main.addCategory(Intent.CATEGORY_LAUNCHER);
                List<ResolveInfo> ris = pm.queryIntentActivities(main, 0);
                if (ris != null) {
                    for (ResolveInfo ri : ris) {
                        if (ri == null || ri.activityInfo == null) continue;
                        AppInfo a = makeApp(ri.activityInfo.packageName, ri.activityInfo.name,
                                ri.loadLabel(pm), null);
                        if (a != null && findIn(out, a.pkg) == null) out.add(a);
                    }
                }
            } catch (Throwable ignored) { Logs.once("MainActivity.java:4059", ignored); }
        }
        return out;
    }

    private void sortApps(ArrayList<AppInfo> list) {
        list.sort((x, y) -> {
            int c = x.initial.compareTo(y.initial);
            return c != 0 ? c : collator.compare(x.label, y.label);
        });
    }

    private void loadApps() {
        // 启动路径只走 LauncherApps：它已经是系统维护的已安装应用索引，
        // 不再额外 getInstalledPackages / getBadgedIcon 全量解码图标。
        // 图标由 iconOf() 在磁贴真正创建时按需解码，桌面冷启动能少几秒。
        ArrayList<AppInfo> scanned = scanApps();
        if (!scanned.isEmpty()) {
            allApps.clear();
            allApps.addAll(scanned);
            lastScanOk = true;
        } else {
            lastScanOk = !allApps.isEmpty();
        }
        sortApps(allApps);
        lastAppScanAt = SystemClock.uptimeMillis();
        android.util.Log.d("YOH", "apps=" + allApps.size() + " scanOk=" + lastScanOk);
        if (lastScanOk) saveAppsCache();
        if (dbgBool("yohaku_debug_apps", false)) writeDebugApps();
    }

    /** 首帧后后台刷新缓存，列表有变化才重建桌面，不阻塞启动。 */
    private void refreshAppsFromCache() {
        if (allApps.isEmpty() || isFinishing() || isDestroyed()) return;
        new Thread(() -> {
            ArrayList<AppInfo> fresh = scanApps();
            if (fresh == null || fresh.isEmpty()) return;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                ArrayList<String> before = new ArrayList<>();
                for (AppInfo a : allApps) before.add(a.pkg + "|" + a.label);
                allApps.clear();
                allApps.addAll(fresh);
                sortApps(allApps);
                lastScanOk = true;
                lastAppScanAt = SystemClock.uptimeMillis();
                appsDirty = false;
                saveAppsCache();
                ArrayList<String> after = new ArrayList<>();
                for (AppInfo a : allApps) after.add(a.pkg + "|" + a.label);
                android.util.Log.d("YOH", "apps=" + allApps.size() + " refresh changed="
                        + !before.equals(after));
                if (!before.equals(after)) {
                    buildBoard();
                    if (moonApps != null && pane == PANE_APPS) moonApps.refreshData();
                    if (moonDesk != null) moonDesk.onAppsChanged(true);
                    zzzResetIconCaches();
                    if (zzzView != null) zzzPushSnapshots();
                }
            });
        }, "YohakuAppRefresh").start();
    }

    private AppInfo findIn(List<AppInfo> list, String pkg) {
        for (AppInfo a : list) if (a != null && pkg.equals(a.pkg)) return a;
        return null;
    }

    private AppInfo makeApp(String pkg, String cls, CharSequence label, Drawable icon) {
        if (pkg == null || getPackageName().equals(pkg)) return null;
        AppInfo a = new AppInfo();
        a.pkg = pkg;
        a.cls = cls;
        a.label = label == null ? pkg : label.toString();
        a.initial = initialOf(a.label);
        a.icon = icon;
        return a;
    }

    /** 排查「新装应用没出现在全部应用」：记录本次扫描到的包名与数量 */
    private void writeDebugApps() {
        try {
            java.io.File dir = getExternalFilesDir(null);
            if (dir == null) return;
            java.io.File f = new java.io.File(dir, "debug_apps.txt");
            java.io.FileWriter w = new java.io.FileWriter(f, false);
            w.write("count=" + allApps.size()
                    + "\ntime=" + new java.util.Date().toString()
                    + "\n");
            for (AppInfo a : allApps) w.write(a.pkg + " | " + a.label + "\n");
            w.close();
            writeDebugLayout();
        } catch (Throwable ignored) { Logs.once("MainActivity.java:4153", ignored); }
    }

    /** 布局/暂存快照：排查「应用列表更新了但桌面磁贴没动」时直接对照 */
    private void writeDebugLayout() {
        try {
            java.io.File dir = getExternalFilesDir(null);
            if (dir == null) return;
            java.io.FileWriter lw = new java.io.FileWriter(
                    new java.io.File(dir, "debug_layout.txt"), false);
            lw.write("cols=" + COLS + "\n" + PinnedStore.encode(specs) + "\n");
            lw.close();
            java.io.FileWriter mw = new java.io.FileWriter(
                    new java.io.File(dir, "debug_missing.txt"), false);
            mw.write(PinnedStore.encode(PinnedStore.loadMissing(this)) + "\n");
            mw.close();
        } catch (Throwable ignored) { Logs.once("MainActivity.java:4170", ignored); }
    }

    private AppInfo findApp(String pkg) {
        for (AppInfo a : allApps) if (a.pkg.equals(pkg)) return a;
        return null;
    }

    private static Transliterator tl;

    private static synchronized String initialOf(String name) {
        if (name == null || name.isEmpty()) return "#";
        if (tl == null) {
            try {
                tl = Transliterator.getInstance("Han-Latin/Names");
            } catch (Exception e) {
                try {
                    tl = Transliterator.getInstance("Han-Latin");
                } catch (Exception ignored) { Logs.once("MainActivity.java:4189", ignored); }
            }
        }
        if (tl != null) {
            try {
                String p = tl.transliterate(name).trim();
                p = java.text.Normalizer.normalize(p, java.text.Normalizer.Form.NFD)
                        .replaceAll("\\p{InCombiningDiacriticalMarks}+", "");
                if (!p.isEmpty()) {
                    char c = Character.toUpperCase(p.charAt(0));
                    if (c >= 'A' && c <= 'Z') return String.valueOf(c);
                }
            } catch (Exception ignored) { Logs.once("MainActivity.java:4202", ignored); }
        }
        return "#";
    }

    /** 默认桌面优先使用的应用（2×2 大磁贴，按顺序取前 3 个已安装） */
    private static final String[] DESKTOP_MEDIUM = {
            "com.tencent.mm", "tv.danmaku.bili", "com.ss.android.ugc.aweme",
            "com.taobao.taobao", "com.xingin.xhs", "com.tencent.mobileqq",
            "com.miHoYo.Yuanshen", "com.miHoYo.hkrpg", "com.miHoYo.Nap"
    };
    /** 默认桌面 1×1 小磁贴的应用 */
    private static final String[] DESKTOP_SMALL = {
            "com.tencent.mobileqq", "com.eg.android.AlipayGphone", "com.autonavi.minimap",
            "com.netease.cloudmusic", "com.zui.gallery", "com.android.settings",
            "bin.mt.plus", "com.zui.notes", "com.estrongs.android.pop",
            "com.quark.browser", "com.tencent.qqmusic", "io.moreless.tide",
            "tv.danmaku.bilibilihd", "com.miHoYo.hkrpg", "com.miHoYo.Nap",
            "com.soulgamechst.majsoul"
    };

    private ArrayList<AppInfo> pickPreferred(String[] prefer, int min, ArrayList<AppInfo> exclude) {
        ArrayList<AppInfo> out = new ArrayList<>();
        for (String p : prefer) {
            if (out.size() >= min) break;
            AppInfo a = findApp(p);
            if (a != null && !exclude.contains(a) && !out.contains(a)) out.add(a);
        }
        for (AppInfo a : allApps) {
            if (out.size() >= min) break;
            if (!exclude.contains(a) && !out.contains(a)) out.add(a);
        }
        return out;
    }

    // ================= 布局 =================

    /** 旧的独立米游社 4×2 战绩磁贴：升级时把 widgetId 直接转移到同游戏磁贴背面。 */
    private int gameKindFromProvider(String provider) {
        if (W_GENSHIN.equals(provider)) return GAME_GENSHIN;
        if (W_STARRAIL.equals(provider)) return GAME_STARRAIL;
        if (W_NAPRO.equals(provider)) return GAME_NAPRO;
        return GAME_NONE;
    }

    private TileSpec findHostableGameSpec(int kind) {
        for (TileSpec s : specs) {
            if (s == null || s.isWidget() || s.hasBackWidget() || !canHostGameWidget(s)) continue;
            AppInfo a = findApp(s.id);
            if (gameKindOf(s.id, a == null ? "" : a.label) == kind) return s;
        }
        return null;
    }

    /**
     * 升级迁移：旧桌面上的独立米游社 4×2 战绩磁贴不再保留，
     * 但把它已经绑定好的 widgetId 转到对应游戏磁贴背面，避免删掉后重建、数据重新加载。
     * 4×4 活动日历等非 4×2 组件不转移，仍按「取消独立米游社小组件」删除。
     */
    private boolean adoptStandaloneMihoyoWidgets() {
        if (widgetManager == null) return false;
        boolean changed = false;
        for (TileSpec w : specs) {
            if (w == null || !w.isWidget()) continue;
            AppWidgetProviderInfo info = widgetManager.getAppWidgetInfo(w.widgetId);
            String provider = info != null && info.provider != null
                    ? info.provider.flattenToString() : w.widgetProvider;
            int kind = gameKindFromProvider(provider);
            if (kind == GAME_NONE) continue;
            TileSpec game = findHostableGameSpec(kind);
            if (game == null) continue;
            // 只转移已经真实绑定的 4×2 战绩组件；4×4 日历 provider 不在上面三个常量里
            game.backWidgetId = w.widgetId;
            game.backWidgetProvider = provider;
            w.widgetId = -1;
            w.widgetProvider = "";
            w.backWidgetId = -1;
            w.backWidgetProvider = "";
            changed = true;
        }
        return changed;
    }

    private boolean sanitizeSpecs() {
        ArrayList<TileSpec> keep = new ArrayList<>();
        HashSet<String> seen = new HashSet<>();
        boolean changed = adoptStandaloneMihoyoWidgets();
        for (TileSpec s : specs) {
            // 同一个应用/系统磁贴最多一个：已卸载的丢掉，重复的只保留第一次出现的
            // 图片磁贴 id 不是包名，且没有图片文件就丢掉
            // 「全部应用」磁贴已废弃：改用桌面横滑进入应用列表
            if ("more".equals(s.id)) continue;
            if (s.isPicture()) { if (s.pics.isEmpty()) { changed = true; continue; } }
            else if (s.isWidget()) {
                AppWidgetProviderInfo wi = widgetManager == null ? null
                        : widgetManager.getAppWidgetInfo(s.widgetId);
                // 米游社不再允许独立小组件磁贴：升级时自动移除，改用游戏磁贴背面
                if (wi == null || isHyperionProvider(wi.provider)
                        || isHyperionProvider(s.widgetProvider)) {
                    releaseWidget(s);
                    changed = true;
                    continue;
                }
            }
            else if (s.isVpn()) {
                // 内置 VPN 磁贴不依赖第三方包，永远保留；旧版 vpn:<客户端> id 也直接沿用
            }
            else if (s.isAi()) {
                // AI 小组件不依赖第三方包，永远保留
            }
            else if (!s.isSystem() && findApp(s.id) == null) {
                // 扫描失败时 allApps 可能为空，此时不能把所有应用磁贴当成「已卸载」清掉
                if (!lastScanOk) {
                    keep.add(s);
                    continue;
                }
                // 先暂存原位置：应用重新安装后还能回到桌面，而不是永久消失
                PinnedStore.rememberMissing(this, s);
                releaseWidget(s);
                changed = true;
                continue;
            }

            // 背面的第三方组件失效（米游社被卸载/绑定丢失/provider 换版本）时只清链接，保留游戏磁贴
            if (s.hasBackWidget()) {
                AppWidgetProviderInfo bi = widgetManager == null ? null
                        : widgetManager.getAppWidgetInfo(s.backWidgetId);
                String current = bi == null || bi.provider == null
                        ? "" : bi.provider.flattenToString();
                AppInfo app = findApp(s.id);
                String expected = gameWidgetProvider(gameKindOf(s.id,
                        app == null ? "" : app.label));
                if (bi == null || bi.provider == null
                        || !HYPERION_PKG.equals(bi.provider.getPackageName())
                        || (expected != null && !expected.equals(current))) {
                    releaseBackWidget(s);
                    changed = true;
                }
            }

            if (!seen.add(s.id)) {
                releaseWidget(s);
                changed = true;
                continue;
            }
            keep.add(s);
        }
        if (keep.size() != specs.size()) changed = true;
        specs = keep;
        if (changed) PinnedStore.save(this, specs);
        return changed;
    }

    /** 系统应用包名在不同品牌不一样（ZUI / 华为 HarmonyOS），按候选包名 + 中文名兜底 */
    private String findSystemPkg(String[] pkgs, String... keywords) {
        for (String p : pkgs) if (findApp(p) != null) return p;
        for (AppInfo a : allApps) {
            if (a.label == null) continue;
            for (String k : keywords) if (a.label.contains(k)) return a.pkg;
        }
        return null;
    }

    /** 用系统标准 CATEGORY_APP_* 找默认应用，比硬编码各家包名更通用 */
    private String findCategoryPkg(String category) {
        try {
            Intent intent = Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, category);
            List<ResolveInfo> list = pm.queryIntentActivities(intent, 0);
            for (ResolveInfo ri : list) {
                if (ri.activityInfo == null) continue;
                String pkg = ri.activityInfo.packageName;
                if (pkg != null && !pkg.equals(getPackageName())) return pkg;
            }
        } catch (Throwable ignored) { Logs.once("MainActivity.java:4376", ignored); }
        return null;
    }

    private String pickPkg(String category, String[] pkgs, String... keywords) {
        String c = findCategoryPkg(category);
        // 标准 category 可能解析到没有启动入口的包（例如华为应用市场），这种不能做成磁贴
        if (c != null && findApp(c) != null) return c;
        return findSystemPkg(pkgs, keywords);
    }

    private boolean hasPkg(ArrayList<TileSpec> out, String pkg) {
        if (pkg == null) return false;
        for (TileSpec t : out) if (pkg.equals(t.id)) return true;
        return false;
    }

    /** 默认布局里某个可选应用缺失时，用用户已安装的常用应用补位，避免整格黑掉 */
    private void addSmallOrFallback(ArrayList<TileSpec> out, String pkg, int row, int col) {
        if (pkg != null && !hasPkg(out, pkg)) {
            out.add(new TileSpec(pkg, 1, 1, row, col));
            return;
        }
        for (String p : DESKTOP_SMALL) {
            if (findApp(p) != null && !hasPkg(out, p)) {
                out.add(new TileSpec(p, 1, 1, row, col));
                return;
            }
        }
        for (AppInfo a : allApps) {
            if (a.pkg != null && !a.pkg.equals(getPackageName()) && !hasPkg(out, a.pkg)) {
                out.add(new TileSpec(a.pkg, 1, 1, row, col));
                return;
            }
        }
    }

    /** 这套桌面：时钟 + 电量 + 系统应用（华为/荣耀/小米/OPPO/一加/realme/vivo/三星/魅族/Pixel/ZUI 通用） */
    private ArrayList<TileSpec> curatedDefaultSpecs() {
        String weather = findSystemPkg(new String[]{
                "com.huawei.hmsapp.totemweather", "com.huawei.weather", "com.huawei.hms.weather",
                "com.hihonor.weather", "com.miui.weather2", "com.coloros.weather2",
                "com.oplus.weather", "com.vivo.weather", "com.samsung.android.weather",
                "com.meizu.weather", "com.google.android.apps.weather", "com.zui.weather"}, "天气");
        String gallery = pickPkg(Intent.CATEGORY_APP_GALLERY, new String[]{
                "com.huawei.photos", "com.huawei.gallery", "com.hihonor.photos",
                "com.miui.gallery", "com.coloros.gallery3d", "com.oplus.gallery",
                "com.vivo.gallery", "com.sec.android.gallery3d", "com.samsung.android.gallery",
                "com.meizu.gallery", "com.google.android.apps.photos",
                "com.android.gallery3d", "com.zui.gallery"}, "图库", "相册", "照片");
        String calendar = pickPkg(Intent.CATEGORY_APP_CALENDAR, new String[]{
                "com.huawei.calendar", "com.hihonor.calendar",
                "com.miui.calendar", "com.coloros.calendar", "com.oplus.calendar",
                "com.vivo.calendar", "com.samsung.android.calendar", "com.meizu.calendar",
                "com.google.android.calendar", "com.android.calendar", "com.zui.calendar"}, "日历");
        String contacts = pickPkg(Intent.CATEGORY_APP_CONTACTS, new String[]{
                "com.huawei.contacts", "com.hihonor.contacts",
                "com.miui.contacts", "com.coloros.contacts", "com.oplus.contacts",
                "com.vivo.contacts", "com.samsung.android.contacts", "com.meizu.contacts",
                "com.google.android.contacts", "com.android.contacts", "com.zui.contacts"}, "通讯录", "联系人");
        String settings = findSystemPkg(new String[]{
                "com.android.settings", "com.samsung.android.settings"}, "设置");
        String notes = findSystemPkg(new String[]{
                "com.huawei.notepad", "com.huawei.notes", "com.hihonor.notepad",
                "com.miui.notes", "com.coloros.note", "com.oplus.note",
                "com.vivo.note", "com.samsung.android.app.notes", "com.meizu.note",
                "com.google.android.keep", "com.zui.notes"}, "备忘录", "便签", "笔记");
        String deskclock = findSystemPkg(new String[]{
                "com.huawei.deskclock", "com.hihonor.deskclock",
                "com.miui.clock", "com.coloros.clock", "com.oplus.clock",
                "com.vivo.clock", "com.sec.android.app.clockpackage", "com.meizu.clock",
                "com.google.android.deskclock", "com.android.deskclock", "com.zui.deskclock"}, "时钟", "闹钟");
        String recorder = findSystemPkg(new String[]{
                "com.huawei.soundrecorder", "com.huawei.recorder", "com.hihonor.soundrecorder",
                "com.miui.soundrecorder", "com.coloros.soundrecorder", "com.oplus.soundrecorder",
                "com.vivo.soundrecorder", "com.sec.android.app.voicenote", "com.meizu.soundrecorder",
                "com.google.android.apps.recorder", "com.zui.recorder"}, "录音", "录音机");
        String calculator = pickPkg(Intent.CATEGORY_APP_CALCULATOR, new String[]{
                "com.huawei.calculator", "com.hihonor.calculator",
                "com.miui.calculator", "com.coloros.calculator", "com.oplus.calculator",
                "com.vivo.calculator", "com.sec.android.app.popupcalculator", "com.meizu.calculator",
                "com.google.android.calculator", "com.android.calculator2", "com.zui.calculator"}, "计算器");
        String files = findSystemPkg(new String[]{
                "com.huawei.hidisk", "com.huawei.filemanager", "com.hihonor.filemanager",
                "com.miui.filemanager", "com.coloros.filemanager", "com.oplus.filemanager",
                "com.vivo.filemanager", "com.myfiles", "com.samsung.android.myfiles",
                "com.meizu.filemanager", "com.google.android.apps.nbu.files",
                "com.android.documentsui", "com.zui.filemanager"}, "文件", "文件管理");
        String camera = findSystemPkg(new String[]{
                "com.huawei.camera", "com.hihonor.camera",
                "com.android.camera", "com.oplus.camera", "com.coloros.camera",
                "com.vivo.camera", "com.sec.android.app.camera", "com.meizu.camera",
                "com.google.android.GoogleCamera", "com.google.android.apps.camera",
                "com.zui.camera"}, "相机", "拍照");
        String music = pickPkg(Intent.CATEGORY_APP_MUSIC, new String[]{
                "com.huawei.music", "com.hihonor.music", "com.miui.player",
                "com.coloros.music", "com.oplus.music", "com.vivo.music",
                "com.sec.android.app.music", "com.meizu.media.music",
                "com.google.android.apps.youtube.music", "com.google.android.music",
                "com.zui.music"}, "音乐");
        String browser = findSystemPkg(new String[]{
                "com.huawei.browser", "com.hihonor.browser", "com.android.browser",
                "com.miui.browser", "com.coloros.browser", "com.oplus.browser",
                "com.vivo.browser", "com.sec.android.app.sbrowser",
                "com.meizu.flyme.browser", "com.android.chrome", "com.zui.browser"}, "浏览器");
        String email = pickPkg(Intent.CATEGORY_APP_EMAIL, new String[]{
                "com.huawei.email", "com.hihonor.email", "com.android.email",
                "com.coloros.email", "com.oplus.email", "com.vivo.email",
                "com.samsung.android.email.provider", "com.meizu.flyme.email",
                "com.google.android.gm", "com.zui.mail"}, "邮件", "邮箱");
        String messages = pickPkg(Intent.CATEGORY_APP_MESSAGING, new String[]{
                "com.huawei.mms", "com.hihonor.mms", "com.android.mms",
                "com.coloros.mms", "com.oplus.mms", "com.vivo.mms",
                "com.samsung.android.messaging", "com.meizu.mms",
                "com.google.android.apps.messaging", "com.zui.mms"}, "短信", "信息");
        String market = pickPkg(Intent.CATEGORY_APP_MARKET, new String[]{
                "com.huawei.appmarket", "com.hihonor.appmarket", "com.xiaomi.market",
                "com.heytap.market", "com.oplus.market", "com.vivo.appstore",
                "com.sec.android.app.samsungapps", "com.meizu.mstore",
                "com.android.vending", "com.zui.appstore"}, "应用市场", "应用商店");
        String maps = pickPkg(Intent.CATEGORY_APP_MAPS, new String[]{
                "com.huawei.maps", "com.huawei.maps.app", "com.hihonor.maps",
                "com.baidu.BaiduMap", "com.autonavi.minimap", "com.tencent.map",
                "com.google.android.apps.maps", "com.samsung.android.maps",
                "com.zui.maps"}, "地图", "导航");

        ArrayList<TileSpec> out = new ArrayList<>();
        out.add(new TileSpec("clock", 4, 2, 0, 0));
        if (COLS == 4) {
            // 手机 4 列：4×2 正好 1063px 满宽，2×2 半宽，1×1 四分之一
            out.add(new TileSpec("battery", 2, 2, 2, 0));
            if (weather != null) out.add(new TileSpec(weather, 2, 2, 2, 2));
            if (gallery != null) out.add(new TileSpec(gallery, 2, 2, 4, 0));
            if (calendar != null) out.add(new TileSpec(calendar, 2, 2, 4, 2));
            if (contacts != null) out.add(new TileSpec(contacts, 2, 2, 6, 0));
            if (settings != null) out.add(new TileSpec(settings, 2, 2, 6, 2));
            if (notes != null) out.add(new TileSpec(notes, 1, 1, 8, 0));
            if (deskclock != null) out.add(new TileSpec(deskclock, 1, 1, 8, 1));
            if (calculator != null) out.add(new TileSpec(calculator, 1, 1, 8, 2));
            if (files != null) out.add(new TileSpec(files, 1, 1, 8, 3));
        } else if (COLS == 8) {
            // 折叠屏展开 8 列：8×8 全铺满，顶部常用、底部工具
            out.add(new TileSpec("battery", 2, 2, 0, 4));
            if (music != null) out.add(new TileSpec(music, 2, 2, 0, 6));
            if (weather != null) out.add(new TileSpec(weather, 4, 2, 2, 0));
            if (gallery != null) out.add(new TileSpec(gallery, 2, 2, 2, 4));
            if (calendar != null) out.add(new TileSpec(calendar, 2, 2, 2, 6));
            if (contacts != null) out.add(new TileSpec(contacts, 4, 2, 4, 0));
            if (settings != null) out.add(new TileSpec(settings, 2, 2, 4, 4));
            if (browser != null) out.add(new TileSpec(browser, 2, 2, 4, 6));
            if (recorder != null) out.add(new TileSpec(recorder, 2, 2, 6, 0));
            if (camera != null) out.add(new TileSpec(camera, 2, 2, 6, 2));
            addSmallOrFallback(out, notes, 6, 4);
            addSmallOrFallback(out, deskclock, 6, 5);
            addSmallOrFallback(out, calculator, 6, 6);
            addSmallOrFallback(out, files, 6, 7);
            addSmallOrFallback(out, email, 7, 4);
            addSmallOrFallback(out, messages, 7, 5);
            addSmallOrFallback(out, market, 7, 6);
            addSmallOrFallback(out, maps, 7, 7);
        } else {
            // 平板/中等宽度 6 列：6×9 全铺满
            out.add(new TileSpec("battery", 2, 2, 0, 4));
            if (weather != null) out.add(new TileSpec(weather, 4, 2, 2, 0));
            if (gallery != null) out.add(new TileSpec(gallery, 2, 2, 2, 4));
            if (calendar != null) out.add(new TileSpec(calendar, 2, 2, 4, 0));
            if (contacts != null) out.add(new TileSpec(contacts, 4, 2, 4, 2));
            if (settings != null) out.add(new TileSpec(settings, 2, 2, 6, 0));
            if (notes != null) out.add(new TileSpec(notes, 1, 1, 6, 2));
            if (recorder != null) out.add(new TileSpec(recorder, 2, 2, 6, 3));
            if (calculator != null) out.add(new TileSpec(calculator, 1, 1, 6, 5));
            if (deskclock != null) out.add(new TileSpec(deskclock, 1, 1, 7, 2));
            if (files != null) out.add(new TileSpec(files, 1, 1, 7, 5));
            addSmallOrFallback(out, camera, 8, 0);
            addSmallOrFallback(out, browser, 8, 1);
            addSmallOrFallback(out, email, 8, 2);
            addSmallOrFallback(out, messages, 8, 3);
            addSmallOrFallback(out, music, 8, 4);
            addSmallOrFallback(out, market, 8, 5);
        }
        if (layoutHasOverlap(out)) repackInOrder(out);
        return out;
    }

    private ArrayList<TileSpec> generateDefaultSpecs(int h) {
        // 用户保存过默认布局就用它（原样恢复位置），只剔除已卸载的应用
        ArrayList<TileSpec> savedDefault = PinnedStore.loadDefault(this);
        if (!savedDefault.isEmpty()) {
            ArrayList<TileSpec> out = new ArrayList<>();
            for (TileSpec t : savedDefault) {
                if (!t.isSystem() && !t.isPicture() && !t.isWidget() && !t.isVpn()
                        && findApp(t.id) == null) continue;
                TileSpec c = t.copy();
                // 默认布局里的组件实例 id 属于上一轮桌面，恢复默认时不能带着旧 id 复活
                c.backWidgetId = -1;
                c.backWidgetProvider = "";
                out.add(c);
            }
            if (!out.isEmpty()) {
                fitSpecsToCols(out);
                return out;
            }
        }

        int d = Math.round(getResources().getDisplayMetrics().density);
        int gap = 3 * d;
        int w = currentWindowWidthPx();
        int unit = (w - gap * (COLS - 1)) / COLS;

        // 内置默认：当前这台机器的桌面（时钟/电量 + ZUI 系统应用磁贴）
        ArrayList<TileSpec> curated = curatedDefaultSpecs();
        if (curated.size() >= 6) return curated;

        // 初始桌面是有意留白的：时钟 + 电量，一行 3 块 2×2 常用应用，再加两行 1×1 工具
        int smallSlots = 12;

        ArrayList<TileSpec> out = new ArrayList<>();
        out.add(new TileSpec("clock", 4, 2, 0, 0));
        out.add(new TileSpec("battery", 2, 2, 0, COLS - 2));

        ArrayList<AppInfo> used = new ArrayList<>();
        ArrayList<AppInfo> medium = pickPreferred(DESKTOP_MEDIUM, 3, used);
        for (AppInfo a : medium) {
            out.add(new TileSpec(a.pkg, 2, 2, 0, 0));
            used.add(a);
        }
        ArrayList<AppInfo> smallPicks = new ArrayList<>();
        for (String p : DESKTOP_SMALL) {
            if (smallPicks.size() >= smallSlots) break;
            AppInfo a = findApp(p);
            if (a != null && !used.contains(a) && !smallPicks.contains(a)) smallPicks.add(a);
        }
        int appSmalls = smallSlots;
        for (int i = 0; i < appSmalls && i < smallPicks.size(); i++) {
            out.add(new TileSpec(smallPicks.get(i).pkg, 1, 1, 0, 0));
        }
        packAssign(out);
        return out;
    }

    /** 按顺序稠密填空位，只用于生成默认布局 */
    private void packAssign(ArrayList<TileSpec> list) {
        boolean[][] occ = new boolean[400][COLS];
        for (TileSpec t : list) {
            int[] p = firstFree(occ, t.span, t.rowSpan);
            t.row = p[0];
            t.col = p[1];
            markOcc(occ, t);
        }
    }

    private int[] firstFree(boolean[][] occ, int span, int rowSpan) {
        for (int r = 0; r < 399; r++) {
            for (int c = 0; c + span <= COLS; c++) {
                if (fits(occ, r, c, span, rowSpan)) return new int[]{r, c};
            }
        }
        return new int[]{399, 0};
    }

    private boolean fits(boolean[][] occ, int r, int c, int span, int rowSpan) {
        if (c < 0 || c + span > COLS || r < 0 || r + rowSpan > 400) return false;
        for (int rr = r; rr < r + rowSpan; rr++)
            for (int cc = c; cc < c + span; cc++)
                if (occ[rr][cc]) return false;
        return true;
    }

    private void markOcc(boolean[][] occ, TileSpec t) {
        for (int rr = t.row; rr < t.row + t.rowSpan && rr < 400; rr++)
            for (int cc = t.col; cc < t.col + t.span && cc < COLS; cc++)
                occ[rr][cc] = true;
    }

    private int maxRowOf(ArrayList<TileSpec> list) {
        int m = 0;
        for (TileSpec t : list) m = Math.max(m, t.row + t.rowSpan);
        return m;
    }

    /** 旧布局从平板搬到手机时，列数放不下的按当前视觉顺序重排，绝不丢磁贴 */
    /** 布局最右边界（列号+跨度）：用来识别“4 列布局被误存进 6/8 列槽” */
    private boolean containsWidget(ArrayList<TileSpec> list) {
        if (list == null) return false;
        for (TileSpec t : list) if (t != null && (t.isWidget() || t.hasBackWidget())) return true;
        return false;
    }

    private int layoutRightEdge(ArrayList<TileSpec> list) {
        int right = 0;
        if (list == null) return right;
        for (TileSpec t : list) right = Math.max(right, t.col + t.span);
        return right;
    }

    private boolean fitSpecsToCols(ArrayList<TileSpec> list) {
        if (list == null || list.isEmpty()) return false;
        boolean bad = false;
        for (TileSpec t : list) {
            if (t.span > COLS) { t.span = COLS; bad = true; }
            if (t.col < 0) { t.col = 0; bad = true; }
            if (t.col >= COLS || t.col + t.span > COLS) bad = true;
        }
        if (bad) repackInOrder(list);
        else if (layoutHasOverlap(list)) repackInOrder(list);
        return bad;
    }

    /** 检查磁贴是否越界或互相重叠，默认布局和旧存档都用它兜底 */
    private boolean layoutHasOverlap(ArrayList<TileSpec> list) {
        if (list == null || list.isEmpty()) return false;
        boolean[][] occ = new boolean[400][COLS];
        for (TileSpec t : list) {
            if (t.row < 0 || t.col < 0 || t.row + t.rowSpan > 400
                    || t.col + t.span > COLS || t.span <= 0 || t.rowSpan <= 0) return true;
            for (int rr = t.row; rr < t.row + t.rowSpan; rr++)
                for (int cc = t.col; cc < t.col + t.span; cc++) {
                    if (occ[rr][cc]) return true;
                    occ[rr][cc] = true;
                }
        }
        return false;
    }

    /** 按当前视觉顺序（上到下、左到右）整屏收紧重排——保证不会有磁贴被顶到屏幕外。
     *  锁定块先占住原坐标，重排只动未锁定的，保证「锁定位置」在兜底路径上也成立。 */
    private void repackInOrder(ArrayList<TileSpec> list) {
        boolean[][] occ = new boolean[400][COLS];
        ArrayList<TileSpec> movable = new ArrayList<>();
        for (TileSpec t : list) {
            if (t.locked) markOcc(occ, t);
            else movable.add(t);
        }
        movable.sort((a, b) -> a.row != b.row ? Integer.compare(a.row, b.row)
                : Integer.compare(a.col, b.col));
        for (TileSpec t : movable) {
            int[] p = firstFree(occ, t.span, t.rowSpan);
            t.row = p[0];
            t.col = p[1];
            markOcc(occ, t);
        }
    }

    private ArrayList<TileSpec> copyAll(ArrayList<TileSpec> in) {
        ArrayList<TileSpec> out = new ArrayList<>(in.size());
        for (TileSpec t : in) out.add(t.copy());
        return out;
    }

    /**
     * 把 id 这块放到 (row,col)，只把真正被压住的磁贴挤到最近空位。
     * 挤的人越少越好：不重叠的一律原地不动。
     */
    private ArrayList<TileSpec> resolveDrag(ArrayList<TileSpec> base, String id, int row, int col) {
        TileSpec self = null;
        for (TileSpec t : base) if (t.id.equals(id)) { self = t; break; }
        if (self == null) return copyAll(base);
        return resolveDrag(base, id, row, col,
                self.row, self.col, self.span, self.rowSpan, true);
    }

    /**
     * @param oldRow/oldCol/oldSpan/oldRowSpan 调用前的矩形：被压住的块优先塞回这里
     * @param allowSwap 落点压住同尺寸块时是否允许直接对调（拖动 true / 改尺寸 false）
     */
    private ArrayList<TileSpec> resolveDrag(ArrayList<TileSpec> base, String id, int row, int col,
            int oldRow, int oldCol, int oldSpan, int oldRowSpan, boolean allowSwap) {

        ArrayList<TileSpec> out = copyAll(base);
        TileSpec d = null;
        for (TileSpec t : out) if (t.id.equals(id)) { d = t; break; }
        if (d == null) return out;
        d.row = Math.max(0, row);
        d.col = Math.max(0, Math.min(COLS - d.span, col));

        boolean[][] occ = new boolean[400][COLS];
        ArrayList<TileSpec> pushed = new ArrayList<>();
        for (TileSpec t : out) {
            if (t == d) continue;
            if (t.overlaps(d)) pushed.add(t);
            else markOcc(occ, t);
        }
        // 兜底：锁定磁贴绝不能被挤走（拖拽/改尺寸/换位即使漏检，这里也直接作废本次移动）
        for (TileSpec t : pushed) if (t.locked) return copyAll(base);
        // 同尺寸交换：只要落点正好压在某块同样大的磁贴上（哪怕还顺带压到别的），
        // 就直接对调——两块一样大时任何"部分重叠"都必然互相压住一格，对调是唯一干净解
        // 在所有"同样大"的被压磁贴里挑重叠面积最大的那块来对调：
        // 拖到哪块身上就跟哪块换，落点精确等于对方原来的格子，因此永远不会牵连第三块
        TileSpec swapTarget = null;
        int bestOverlap = 0;
        for (TileSpec t : pushed) {
            if (t.span != d.span || t.rowSpan != d.rowSpan) continue;
            int ow = Math.min(d.col + d.span, t.col + t.span) - Math.max(d.col, t.col);
            int oh = Math.min(d.row + d.rowSpan, t.row + t.rowSpan) - Math.max(d.row, t.row);
            int area = Math.max(0, ow) * Math.max(0, oh);
            if (area > bestOverlap) {
                bestOverlap = area;
                swapTarget = t;
            }
        }
        if (allowSwap && swapTarget != null) {
            TileSpec t = swapTarget;
            {
                int tr = t.row, tc = t.col;
                t.row = oldRow;
                t.col = oldCol;
                d.row = tr;
                d.col = tc;
                return out;
            }
        }

        markOcc(occ, d);

        int before = maxRowOf(out);
        for (TileSpec t : pushed) {
            // 优先塞回被拖那块腾出来的区域（"小磁贴往上面的空隙跑"），塞不下再找最近的空位
            int[] p = null;
            for (int r = oldRow; r < oldRow + oldRowSpan && p == null; r++) {
                for (int c = oldCol; c + t.span <= oldCol + oldSpan && p == null; c++) {
                    if (fits(occ, r, c, t.span, t.rowSpan)) p = new int[]{r, c};
                }
            }
            if (p == null) p = nearestFree(occ, t.span, t.rowSpan, t.row, t.col);
            t.row = p[0];
            t.col = p[1];
            markOcc(occ, t);
        }

        // 兜底：如果谁被顶到了版面之外（会直接看不见），整屏收紧一遍，宁可多动几块也不能丢磁贴
        if (maxRowOf(out) > before + 1) repackInOrder(out);
        return out;
    }

    /** 离原位最近的空位（同一行优先，再上下） */
    private int[] nearestFree(boolean[][] occ, int span, int rowSpan, int row, int col) {
        int bestR = -1, bestC = -1, bestD = Integer.MAX_VALUE;
        for (int r = 0; r < 400 - rowSpan; r++) {
            for (int c = 0; c + span <= COLS; c++) {
                if (!fits(occ, r, c, span, rowSpan)) continue;
                int dist = Math.abs(r - row) * 2 + Math.abs(c - col);
                if (dist < bestD) { bestD = dist; bestR = r; bestC = c; }
            }
        }
        if (bestR < 0) return new int[]{399, 0};
        return new int[]{bestR, bestC};
    }

    private void buildBoard() {
        board.setGap(dp(candySkin ? 8 : 3));
        board.setPad(dp(candySkin ? 14 : 0));
        for (TileSpec t : specs) {
            if (t.isAi()) android.util.Log.e("YohakuAI", "build ai spec " + t.span + "x" + t.rowSpan
                    + " @" + t.row + "," + t.col + " cols=" + COLS);
        }
        liveTiles.clear();
        vpnTiles.clear();
        animTiles.clear();          // 旧磁贴的动画随 removeAllViews 一起释放
        flippedTile = null;
        if (gameBackEnd != null) ui.removeCallbacks(gameBackEnd);
        gameBackEnd = null;
        gameBackShowing = false;
        gameBackTile = null;
        flipHoldUntil = 0L;
        selectedTile = null;
        clockTile = null;
        // 重建会把 clockTile 换掉/置空：先取消 18 秒后翻回的任务，避免空指针
        clockBackShowing = false;
        ui.removeCallbacks(clockBackEnd);
        batteryTile = null;
        board.removeAllViews();

        for (TileSpec s : specs) {
            TileView tv = createTile(s);
            if (tv == null) continue;
            board.addView(tv, new TileBoard.LP(s.span, s.rowSpan, s.row, s.col));
            tv.setTag(s.id);
            attachTileEvents(tv, s);
            if (s.isAi()) tv.bringToFront();
        }

        // 绝区零皮肤：整屏是 WebView，原生磁贴不可见 → 刚建出来的磁贴立刻暂停，防止隐藏的无限循环动画（设计/播放呼吸）60fps 空转耗电
        if (zzzSkin) {
            setBoardPaused(true);
            releaseHiddenTiles();   // 隐藏磁贴的图标/素材位图也放掉（实测 Bitmap malloced ~14.5MB），切皮肤走 recreate 重建
        }
        paintClock();
        updateBattery(lastBatteryIntent);
        // 任何一次重建都统一重载所有磁贴真实数据，不只联系人
        loadDesignData();
        if (editing) applyEditVisuals();
        updateToolbar();
        // buildBoard 时磁贴还没 measure（getHeight=0），延迟一帧再判可见性
        ui.post(() -> {
            if (!powerSaveActive) {
                try { MediaSessionWatcher.refresh(this); } catch (Exception ignored) { Logs.once("MainActivity.java:4869", ignored); }
            }
            updateAnimPlayback();
            ensureAiVisible();
            syncNowPlaying();   // 重建后恢复正面播放条
        });
    }

    /** 动画播放调度：只在桌面态、非编辑、可见的磁贴播放；其余停掉省性能 */
    /** 闲置特效候选：桌面上的 2×2 / 4×2 app 磁贴（系统/图片/1×1 不参与） */
    private List<TileView> idleCandidates() {
        List<TileView> out = new ArrayList<>();
        for (int i = 0; i < board.getChildCount(); i++) {
            View v = board.getChildAt(i);
            if (!(v instanceof TileView)) continue;
            TileView tv = (TileView) v;
            if (tv.getKind() != TileView.KIND_APP) continue;
            // 播放器磁贴不参与闲置特效：特效会把磁贴缩放/移走，播放信息就看不成了
            if (tv.isPlayerActive()) continue;
            int sz = tv.getSizeClass();
            if (sz != TileView.SZ_MEDIUM && sz != TileView.SZ_WIDE) continue;
            out.add(tv);
        }
        return out;
    }

    /** 隐藏调试：直接播放指定闲置特效，不改布局/设置 */
    private void demoIdleFx(int effect) {
        List<TileView> pool = idleCandidates();
        if (pool.isEmpty()) return;
        TileView tile = pool.get(0);
        int[] loc = new int[2];
        tile.getLocationOnScreen(loc);
        int[] fxLoc = new int[2];
        fxLayer.getLocationOnScreen(fxLoc);
        float cx = loc[0] + tile.getWidth() / 2f - fxLoc[0];
        float cy = loc[1] + tile.getHeight() / 2f - fxLoc[1];
        Bitmap snap = tile.snapshot();
        if (snap == null) return;
        fxLayer.play(effect, snap, cx, cy, tile.getWidth(), tile.getHeight(), null);
    }


    private void updateAnimPlayback() {
        boolean playAllowed = animOn && !powerSaveActive && (pane == PANE_START) && !editing && !zzzSkin;
        if (moonDesk != null) moonDesk.setAnimActive(animOn && !powerSaveActive && pane == PANE_START && !settingsOpen);   // 月落 v3：角色帧 + 环境动效跟桌面可见性/省电/动画开关走
        int top = startScroll.getScrollY();
        int bottom = top + startScroll.getHeight();
        for (java.util.Map.Entry<String, TileView> e : animTiles.entrySet()) {
            TileView tv = e.getValue();
            int t = tv.getTop(), b = t + tv.getHeight();
            boolean visible = b > top && t < bottom;
            tv.setAnimPlaying(playAllowed && visible);
        }
        // 视频磁贴：自动播放开着才跟随可见性；关着时由点击控制。
        // 离开桌面页 / 进编辑 / 系统省电一律停掉，释放解码器。
        boolean leaveStart = pane != PANE_START || editing || powerSaveActive || zzzSkin;
        for (int i = 0; i < board.getChildCount(); i++) {
            View v = board.getChildAt(i);
            if (!(v instanceof TileView)) continue;
            TileView tv = (TileView) v;
            if (!tv.isVideo()) continue;
            int t = tv.getTop(), b = t + tv.getHeight();
            boolean visible = b > top && t < bottom;
            if (leaveStart) tv.setVideoPlaying(false);
            else if (videoAutoplayOn) tv.setVideoPlaying(visible);
        }
        updateMoonAppsVideo();
    }

    /**
     * 空月之歌全部应用页动态壁纸（MoonVideoBg）开关：
     * 只在全部应用页可见（或切页过渡进行中——淡入淡出/倒放需要它还在播）、未开设置页、未进后台、未省电/关动画时播放；
     * 其余一律释放解码器，回落静态底图（scene_bg*.jpg，同一视频的静帧）。
     */
    private void updateMoonAppsVideo() {
        if (moonVideo == null) return;
        boolean on = moonSkin && !zzzSkin && animOn && !powerSaveActive && !settingsOpen
                && (pane == PANE_APPS || (moonApps != null && moonApps.isIntroMode()));
        moonVideo.setActive(on);
    }

    private TileView createTile(TileSpec s) {
        TileView tv = new TileView(this);
        tv.setPowerSave(powerSaveActive);
        tv.setAccent(ACCENT);
        tv.setSkin(lightSkin);
        tv.setPixelSkin(pixelSkin);
        tv.setCandySkin(candySkin);
        tv.setRonovaSkin(ronovaSkin);
        tv.setMoonSkin(moonSkin);
        tv.setEditingMode(editing);
        tv.setLocked(s.locked);
        tv.setSizeClass(s.sizeClass());
        if (s.bgColor != 0) tv.setTileColor(s.bgColor);   // 自定义背景色（系统磁贴等）

        if (s.isAi()) {
            tv.setKind(TileView.KIND_AI);
            tv.setLabel("大肥鱼");
            tv.setContentDescription("大肥鱼 AI 小组件");
            // WebView 也是启动成本：先放透明空壳，滚到 AI 磁贴附近再创建。
            return tv;
        }

        if (s.isWidget()) {
            return createWidgetTile(s);
        }
        if ("clock".equals(s.id)) {
            tv.setKind(TileView.KIND_CLOCK);
            tv.setDesign(TileView.DESIGN_CLOCK);
            tv.setDesignInfo("时钟", "");
            tv.setRonovaElement(5);
            clockTile = tv;
            return tv;
        }
        if ("battery".equals(s.id)) {
            tv.setKind(TileView.KIND_BATTERY);
            tv.setRonovaElement(2);
            batteryTile = tv;
            return tv;
        }
        if ("more".equals(s.id)) {
            tv.setKind(TileView.KIND_MORE);
            tv.setDesign(TileView.DESIGN_MORE);
            tv.setDesignInfo("全部应用", "81 个应用");
            tv.setRonovaElement(4);
            return tv;
        }
        if (s.isPicture()) {
            tv.setKind(TileView.KIND_PIC);
            tv.setFullBleed(true);
            tv.setContentDescription("图片磁贴");
            String first = firstAvailableMedia(s);
            if (first != null && isVideoPath(first)) {
                tv.setVideoPath(first);          // 视频：TextureView + MediaPlayer 真播放
            } else {
                Bitmap p = firstAvailablePic(s);
                if (p != null) tv.setPicture(p);
            }
            return tv;
        }

        // 余白内置 VPN：一键启停，不再打开第三方客户端；没有背面
        if (s.isVpn()) {
            tv.setKind(TileView.KIND_VPN);
            tv.setRonovaElement(0);
            tv.setVpn(VpnManager.nodeName(this), VpnManager.running);
            if (s.bgColor == 0) tv.setTileColor(0xFF111A26);
            tv.setContentDescription("余白 VPN");
            vpnTiles.add(tv);
            return tv;
        }

        AppInfo a = findApp(s.id);
        if (a == null) return null;
        tv.setKind(TileView.KIND_APP);
        tv.setRonovaElement(elementOf(a));
        tv.setEditingMode(editing);
        tv.setLocked(s.locked);
        tv.setLabel(a.label);
        // 13 磁贴差异化设计（本次先接 settings/calc 等；未匹配保持通用渲染）
        int des = designOf(a);
        if (des != TileView.DESIGN_NONE) {
            tv.setDesign(des);
            tv.setDesignInfo(a.label, "");
        }

        // 定制素材：有则用 assets/tiles 里的整块磁贴图替代系统图标
        int baseTint = s.bgColor != 0 ? s.bgColor : tintOf(a);
        String tileKey = TileAssets.keyOf(this, a.pkg, a.label);
        int szClass = s.sizeClass();
        Bitmap custom = tileKey != null ? TileAssets.still(this, tileKey, szClass) : null;
        if (custom != null) {
            tv.setIcon(custom);
            tv.setIconBounds(null);          // 整块图满铺，不按系统图标 crop
            tv.setTileColor(baseTint);
            tv.setFullBleed(true);
            tv.setIconStyle(TileView.ICON_FILL);
            tv.setCustomArt(true);           // 定制整块素材，4×2 也满铺，不走模糊底+居中
            // 2×2 / 4×2 且有动画：加载 animated WebP，静止图作兜底
            if ((szClass == TileView.SZ_WIDE || szClass == TileView.SZ_MEDIUM)
                    && TileAssets.hasAnim(this, tileKey, szClass)) {
                android.graphics.drawable.Drawable anim = TileAssets.anim(this, tileKey, szClass);
                if (anim != null) {
                    tv.setAnimDrawable(anim);
                    animTiles.put(s.id, tv);   // 由播放调度统一管理
                }
            }
        } else {
            tv.setIcon(iconOf(a));
            tv.setIconBounds(boundsOf(a));
            tv.setTileColor(baseTint);
            tv.setFullBleed(true);
            tv.setIconStyle(styleOf(a));
            tv.setHoloBottomCrop(holoBottomCropOf(a.pkg));
        }
        // 背面信息面板：纯色底 + 应用名 + 真实版本号（替代原来的「收藏 18 / 剩余 82 GB」占位假数据）
        tv.setBackInfo(a.label, versionOf(a.pkg));
        // 游戏磁贴背面：挂对应米游社 4×2 战绩组件；正面依然是原来的游戏海报
        if (s.hasBackWidget()) attachBackWidget(tv, s);
        // 播放器按钮回调：播放态点击上一曲/播放/下一曲/进度条
        tv.setPlayerControlListener((button, fraction) -> {
            if (editing) return;
            switch (button) {
                case TileView.PLAYER_BTN_PLAY: MediaSessionWatcher.togglePlay(); break;
                case TileView.PLAYER_BTN_PREV: MediaSessionWatcher.skipPrev(); break;
                case TileView.PLAYER_BTN_NEXT: MediaSessionWatcher.skipNext(); break;
                case TileView.PLAYER_BTN_PROGRESS:
                    if (MediaSessionWatcher.duration > 0) {
                        MediaSessionWatcher.seekTo((long) (fraction * MediaSessionWatcher.duration));
                    }
                    break;
            }
            // 操作后立刻刷新一次状态并回写界面
            ui.postDelayed(() -> {
                try { MediaSessionWatcher.refresh(this); } catch (Exception ignored) { Logs.once("MainActivity.java:5071", ignored); }
                syncNowPlaying();
            }, 300);
        });

        // 翻面轮换：所有尺寸的 app 磁贴都参与（含 1×1）；挂米游社背面的游戏磁贴也参与
        if (!isGameApp(a.pkg, a.label) || s.hasBackWidget()) liveTiles.add(tv);
        return tv;
    }

    /**
     * AI 的 WebView 在整个 Activity 生命周期内只建一次，之后跨 buildBoard 复用。
     *
     * 起因（2026-11-30 实测）：从应用按 Home 回桌面会走 onResume → appsDirty=true →
     * reloadApps → buildBoard → removeAllViews，把挂着的 WebView 一起销毁；下帧再新建，
     * 于是每次都重新起 WebView 沙箱进程、重新解析 15.7MB Live2D 模型，大肥鱼要等一会儿才出。
     * 现在把实例挂在 Activity 上，TileView 重建时直接重新挂载，模型不用重解析。
     */
    private AiLive2DView aiView;

    /** 把（可能已存在的）AI WebView 挂到这块新磁贴上；没有就建一个。 */
    private AiLive2DView attachAiView(TileView tv) {
        if (tv == null || tv.getKind() != TileView.KIND_AI) return null;
        AiLive2DView existing = tv.getAiView();
        if (existing != null) return existing;
        if (aiView == null) {
            aiView = new AiLive2DView(this);
            aiView.setPowerSave(powerSaveActive);
        }
        final AiLive2DView ai = aiView;
        // 长按目标每次重建都会变，所以每次挂载都重设一次（不能只在构造时设）
        ai.setLongPressAction(() -> showTileMenu(tv));
        tv.setAiView(ai);
        return ai;
    }

    /** 滚动/首帧后检查 AI 磁贴是否进入可视区域；进入后再创建透明 WebView。 */
    private void ensureAiVisible() {
        if (board == null) return;
        Rect r = new Rect();
        for (int i = 0; i < board.getChildCount(); i++) {
            View v = board.getChildAt(i);
            if (!(v instanceof TileView)) continue;
            TileView tv = (TileView) v;
            if (tv.getKind() != TileView.KIND_AI) continue;
            if (tv.getGlobalVisibleRect(r) && r.width() > 0 && r.height() > 0) {
                attachAiView(tv);
            }
        }
    }

    /** 首帧之后预热 AI 页面：磁贴仍离屏时也提前建 WebView，用户滚下来时不用再等模型。 */
    private void preloadAiAfterFirstFrame() {
        if (board == null || isFinishing() || isDestroyed()) return;
        for (int i = 0; i < board.getChildCount(); i++) {
            View v = board.getChildAt(i);
            if (!(v instanceof TileView)) continue;
            TileView tv = (TileView) v;
            if (tv.getKind() != TileView.KIND_AI) continue;
            AiLive2DView ai = attachAiView(tv);
            if (ai != null) ai.preloadNow();
        }
    }

    /** 第三方 AppWidget 磁贴：内容全部交给 AppWidgetHostView，TileView 只做壳。 */
    private TileView createWidgetTile(TileSpec s) {
        if (widgetHost == null || widgetManager == null) return null;
        AppWidgetProviderInfo info = widgetManager.getAppWidgetInfo(s.widgetId);
        if (info == null) return null;
        TileView tv = new TileView(this);
        tv.setKind(TileView.KIND_WIDGET);
        tv.setPowerSave(powerSaveActive);
        tv.setAccent(ACCENT);
        tv.setSkin(lightSkin);
        tv.setPixelSkin(pixelSkin);
        tv.setEditingMode(editing);
        tv.setLocked(s.locked);
        tv.setSizeClass(s.sizeClass());
        tv.setContentDescription(widgetLabel(s));
        if (!attachWidgetHostView(tv, s.widgetId, info, false)) return null;
        return tv;
    }

    /** 米游社 4×2 组件的边缘底色：贴合组件自身的卡片底色，不再额外加一圈异色边框。 */
    private static int backWidgetEdgeColor(AppWidgetProviderInfo info) {
        if (info == null || info.provider == null) return 0;
        String cls = info.provider.getClassName();
        if (cls.contains("GenshinWidgetProvider")) return 0xFFFDF8F0;
        if (cls.contains("StarRailWidgetProvider")) return 0xFF000000;
        if (cls.contains("NapWidgetProvider")) return 0xFF000000;
        return 0;
    }

    /** 创建并挂载一个 AppWidgetHostView；返回 false 表示绑定/创建失败。 */
    private boolean attachWidgetHostView(TileView tv, int id, AppWidgetProviderInfo info,
                                         boolean onBack) {
        if (tv == null || info == null || widgetHost == null) return false;
        try {
            AppWidgetHostView hostView = widgetHost.createView(this, id, info);
            hostView.setAppWidget(id, info);
            if (onBack) {
                tv.setBackWidgetView(hostView);
                tv.setBackWidgetBackground(backWidgetEdgeColor(info));
            } else {
                tv.setWidgetView(hostView);
            }
        } catch (Exception e) {
            android.util.Log.w("YohakuWidget", "create widget view failed", e);
            return false;
        }
        // 等布局完成再上报尺寸：post 在 measure 之前，宽高还是 0
        tv.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override public void onLayoutChange(View v, int l, int t, int r, int b,
                                                 int ol, int ot, int or, int ob) {
                if (r - l <= 0 || b - t <= 0) return;
                v.removeOnLayoutChangeListener(this);
                updateWidgetOptions(id, tv);
            }
        });
        return true;
    }

    /** 给游戏磁贴背面挂对应米游社 4×2 组件；组件失效时保留正面游戏，不整块丢。 */
    private void attachBackWidget(TileView tv, TileSpec s) {
        if (tv == null || s == null || !s.hasBackWidget()) return;
        AppWidgetProviderInfo info = widgetManager == null ? null
                : widgetManager.getAppWidgetInfo(s.backWidgetId);
        if (info == null || info.provider == null) return;
        if (!HYPERION_PKG.equals(info.provider.getPackageName())) return;
        if (!attachWidgetHostView(tv, s.backWidgetId, info, true)) {
            android.util.Log.w("YohakuWidget", "attach back widget failed id=" + s.backWidgetId);
        }
    }

    private void updateWidgetOptions(int id, TileView tv) {
        if (widgetManager == null || tv == null) return;
        int w = tv.getWidth(), h = tv.getHeight();
        if (w <= 0 || h <= 0) return;
        float density = getResources().getDisplayMetrics().density;
        int minW = Math.max(1, (int) (w / density));
        int minH = Math.max(1, (int) (h / density));
        Bundle opts = new Bundle();
        opts.putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, minW);
        opts.putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, minH);
        opts.putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, minW);
        opts.putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, minH);
        // 让 provider 知道这是桌面宿主，而不是锁屏/搜索页
        opts.putInt(AppWidgetManager.OPTION_APPWIDGET_HOST_CATEGORY, 1);
        try { widgetManager.updateAppWidgetOptions(id, opts); } catch (Exception ignored) { Logs.once("MainActivity.java:5219", ignored); }
        AppWidgetHostView hostView = tv.getWidgetView();
        if (hostView != null) {
            try { hostView.updateAppWidgetOptions(opts); } catch (Exception ignored) { Logs.once("MainActivity.java:5222", ignored); }
        }
    }

    /** 13 磁贴差异化设计：按包名/label 匹配到 DESIGN_*，未匹配返回 DESIGN_NONE */
    private int designOf(AppInfo a) {
        if (a == null) return TileView.DESIGN_NONE;
        String p = a.pkg.toLowerCase(Locale.ROOT), l = a.label == null ? "" : a.label;
        if (p.contains("settings") || l.contains("设置")) return TileView.DESIGN_SETTINGS;
        if (p.contains("calculator") || l.contains("计算器")) return TileView.DESIGN_CALC;
        if (p.contains("messag") || p.contains("sms") || l.contains("短信")) return TileView.DESIGN_SMS;
        if (p.contains("weather") || l.contains("天气")) return TileView.DESIGN_WEATHER;
        if (p.contains("gallery") || p.contains("photos") || l.contains("图库") || l.contains("相册")) return TileView.DESIGN_GALLERY;
        if (p.contains("camera") || l.contains("相机")) return TileView.DESIGN_CAMERA;
        if (p.contains("notes") || p.contains("notepad") || l.contains("便签") || l.contains("笔记") || l.contains("备忘录")) return TileView.DESIGN_NOTES;
        if (p.contains("file") || l.contains("文件")) return TileView.DESIGN_FILES;
        if (p.contains("contacts") || l.contains("通讯录") || l.contains("联系人")) return TileView.DESIGN_CONTACTS;
        if (p.contains("record") || l.contains("录音")) return TileView.DESIGN_RECORDER;
        if (p.contains("calendar") || l.contains("日历")) return TileView.DESIGN_CALENDAR;
        return TileView.DESIGN_NONE;
    }

    /** Ronova 七元素：风/水/岩/火/雷/冰/草，按应用类别给全部应用加一个小字标签。 */
    private static final String[] RONOVA_ELEMENTS = {"风", "水", "岩", "火", "雷", "冰", "草"};
    private static final int[] RONOVA_ELEMENT_COLORS = {
            0xFF5FAF97, 0xFF4E93CE, 0xFFC99A3F, 0xFFC9624B,
            0xFF8E6BC8, 0xFF7FB9CC, 0xFF6FA845
    };

    private int elementOf(AppInfo a) {
        if (a == null) return -1;
        // 拖星改属：用户在命之座里手动指定的归属最优先，持久化在 ronova_elem_map
        if (a.pkg != null) {
            Integer ov = ronovaElemOverride.get(a.pkg);
            if (ov != null && ov >= 0 && ov <= 6) return ov;
        }
        String p = a.pkg == null ? "" : a.pkg.toLowerCase(Locale.ROOT);
        String l = a.label == null ? "" : a.label;
        String ll = l.toLowerCase(Locale.ROOT);
        // 雷 · 游戏
        if (isGameApp(p, l) || p.contains("steam") || p.contains("majsoul")
                || p.contains("egggame") || p.contains("sgame") || p.contains("cfm")
                || p.contains("pubgm") || p.contains("arknights") || p.contains("genshin")
                || p.contains("starrail") || p.contains("zzz") || p.contains("wuwa")
                || p.contains("endfield") || p.contains("miyoushe") || p.contains("hyperion")
                || p.contains("gaibai") || p.contains("gaishi") || p.contains("baiyin")
                || p.contains("shatta") || ll.contains("游戏") || ll.contains("原神")
                || ll.contains("星穹铁道") || ll.contains("绝区零") || ll.contains("米游社")
                || ll.contains("王者荣耀") || ll.contains("杀戮尖塔") || ll.contains("白银之城")
                || ll.contains("煌星") || ll.contains("明日方舟")) return 4;
        // 草 · 社交
        if (p.contains("wechat") || p.contains("tencent.mm") || p.equals("com.tencent.mobileqq")
                || p.contains("dingtalk") || p.contains("feishu") || p.contains("wework")
                || p.contains("weibo") || p.contains("xiaohongshu") || p.contains("zhihu")
                || p.contains("tieba") || p.contains("discord") || p.contains("telegram")
                || ll.contains("微信") || ll.contains("社交")) return 6;
        // 风 · 网络（VPN / 代理 / 互传 / 路由与网络工具）
        if (p.contains("vpn") || p.contains("v2ray") || p.contains("kazumi") || p.contains("proxy")
                || p.contains("wifi") || p.contains("tplink") || p.contains("tp-link")
                || p.contains("tp.common") || p.contains("transmit") || p.contains("lanshare")
                || ll.contains("vpn") || ll.contains("v2ray") || ll.contains("kazumi")
                || ll.contains("近传") || ll.contains("wifi") || ll.contains("tp-link")
                || ll.contains("魔盒") || ll.contains("快车")) return 0;
        // 水 · 生活
        if (p.contains("alipay") || p.contains("taobao") || p.contains("tmall")
                || p.contains("jd.") || p.contains("pinduoduo") || p.contains("meituan")
                || p.contains("eleme") || p.contains("dewu") || p.contains("vipshop")
                || p.contains("xianyu") || p.contains("dianping") || p.contains("wallet")
                || ll.contains("支付") || ll.contains("购物")) return 1;
        // 风 · 出行
        if (p.contains("amap") || p.contains("baidumap") || p.contains("didi")
                || p.contains("ctrip") || p.contains("rail12306") || p.contains("map")
                || p.contains("travel") || ll.contains("地图") || ll.contains("出行")) return 0;
        // 火 · 影音（视频 / 音乐 / 动漫 / 漫画 / 小说 / 短剧）
        if (p.contains("bilibili") || p.contains("douyin") || p.contains("iqiyi")
                || p.contains("youku") || p.contains("mgtv") || p.contains("tencentvideo")
                || p.contains("kuaishou") || p.contains("music") || p.contains("kugou")
                || p.contains("ximalaya") || p.contains("netease") || p.contains("agefans")
                || p.contains("lanerc") || p.contains("yukihub") || p.contains("picacomic")
                || p.contains("picacg") || p.contains("pipimiao") || p.contains("novel")
                || p.contains("tomato") || p.contains("shortplay") || p.contains("redfinger")
                || ll.contains("影音") || ll.contains("视频") || ll.contains("音乐")
                || ll.contains("哔哩") || ll.contains("抖音") || ll.contains("番茄")
                || ll.contains("红果") || ll.contains("短剧") || ll.contains("小说")
                || ll.contains("动漫") || ll.contains("漫画") || ll.contains("yukihub")
                || ll.contains("picacg") || ll.contains("皮皮喵")) return 3;
        // 冰 · 记录（相册 / 时钟 / 日历 / 天气 / 便签 / 录音 / 计算器 / 通讯录）
        if (p.contains("gallery") || p.contains("photos") || p.contains("camera")
                || p.contains("clock") || p.contains("calendar") || p.contains("weather")
                || p.contains("notes") || p.contains("notepad") || p.contains("calculator")
                || p.contains("contacts") || p.contains("recorder") || p.contains("alarm")
                || ll.contains("相册") || ll.contains("图库") || ll.contains("相机")
                || ll.contains("时钟") || ll.contains("日历") || ll.contains("天气")
                || ll.contains("便签") || ll.contains("录音") || ll.contains("计算器")
                || ll.contains("通讯录")) return 5;
        // 岩 · 工具
        if (p.contains("settings") || p.contains("file") || p.contains("es.")
                || p.contains("mtmanager") || p.contains("aida64") || p.contains("apkupdater")
                || p.contains("droidmodloader") || p.contains("tide") || p.contains("deepseek")
                || p.contains("chatgpt") || p.contains("claude") || p.contains("gemini")
                || p.contains("doubao") || p.contains("kimi") || p.contains("tongyi")
                || p.contains("yuanbao") || p.contains("zhipu") || p.contains("grok")
                || p.contains("browser") || p.contains("via") || p.contains("quark")
                || p.contains("wps") || p.contains("office") || p.contains("tool")
                || ll.contains("工具") || ll.contains("设置")) return 2;
        return -1;
    }

    /** 游戏 app 不参与翻页特效 */
    private static boolean isGameApp(String pkg, String label) {
        String key = null;   // 包名/名称关键字判定足够，无需 assets 匹配
        // 包名关键字判定（含新素材里的游戏）
        String p0 = pkg.toLowerCase(Locale.ROOT);
        if (p0.contains("mihoyo") || p0.contains("hypergryph") || p0.contains("tencent.tmgp")
                || p0.contains("megacrit") || p0.contains("soulgame") || p0.contains("yostarjp")
                || p0.contains("kurogame")) return true;
        if (key != null && (key.equals("starrail") || key.equals("genshin")
                || key.equals("zzz") || key.equals("arknights") || key.equals("endfield"))) {
            return true;
        }
        String p = pkg.toLowerCase(Locale.ROOT);
        return p.contains("mihoyo") || p.contains("hypergryph")
                || p.contains("tencent.tmgp") || p.contains("megacrit")
                || p.contains("soulgame") || p.contains("yostarjp");
    }

    /**
     * 同步微信未读：正面角标 + 背面消息面数据。
     * 新消息到达（serial 变化）且桌面空闲时，把微信磁贴主动翻到消息面 9 秒；
     * 读完后如果没有未读，立即恢复普通正面。
     */
    private void syncWechatUnread() {
        int count = Math.max(0, MediaSessionWatcher.wechatUnread);
        View v = childById(MediaSessionWatcher.WECHAT_PKG);
        if (!(v instanceof TileView)) return;
        TileView tv = (TileView) v;
        tv.setBadge(count);

        if (count <= 0) {
            boolean wasUnread = tv.isUnreadBackShown();
            tv.setUnreadInfo(0, "", "");
            if (wasUnread) {
                tv.setBackInfo("微信", versionOf(MediaSessionWatcher.WECHAT_PKG));
                if (tv.isBackShown()) tv.setFlipped(false);
                if (flippedTile == tv) flippedTile = null;
            }
            if (wechatBackShowing) {
                wechatBackShowing = false;
                if (wechatBackEnd != null) {
                    ui.removeCallbacks(wechatBackEnd);
                    wechatBackEnd = null;
                }
            }
            lastWechatUnread = 0;
            lastWechatSerial = MediaSessionWatcher.wechatSerial;
            return;
        }

        tv.setUnreadInfo(count, MediaSessionWatcher.wechatSender, MediaSessionWatcher.wechatText);
        boolean changed = count != lastWechatUnread
                || MediaSessionWatcher.wechatSerial != lastWechatSerial;
        lastWechatUnread = count;
        lastWechatSerial = MediaSessionWatcher.wechatSerial;
        if (changed) maybeFlipWechatForUnread(tv);
    }

    /** 新微信消息到达时主动翻到消息面；停留 9 秒后翻回，随机翻面在此期间让位 */
    private void maybeFlipWechatForUnread(TileView tv) {
        if (powerSaveActive) return;
        if (!wechatFlipOn || MediaSessionWatcher.wechatUnread <= 0) return;
        if (pane != PANE_START || editing || settingsOpen
                || tutOverlay != null || guideOverlay != null) return;
        if (clockBackShowing || wechatBackShowing) return;
        long now = android.os.SystemClock.elapsedRealtime();
        if (now < wechatFlipCooldownUntil) return;
        if (tv.isBackShown()) return;
        if (tv.getWidth() <= 0 || tv.getHeight() <= 0) return;

        if (flippedTile != null && flippedTile != tv) {
            flippedTile.setFlipped(false);
        }
        applyBackFace(tv);
        flippedTile = tv;
        wechatBackShowing = true;
        wechatFlipCooldownUntil = now + 12000L;
        tv.setFlipped(true);

        if (wechatBackEnd != null) ui.removeCallbacks(wechatBackEnd);
        wechatBackEnd = new Runnable() {
            @Override public void run() {
                if (!wechatBackShowing) return;
                wechatBackShowing = false;
                wechatBackEnd = null;
                if (tv.isBackShown() && tv.isUnreadBackShown()) tv.setFlipped(false);
                if (flippedTile == tv) flippedTile = null;
            }
        };
        ui.postDelayed(wechatBackEnd, 9000L);
    }

    /** 清除微信消息面；进入编辑态或未读归零时调用 */
    private void clearWechatBack(boolean flipFront) {
        wechatBackShowing = false;
        if (wechatBackEnd != null) {
            ui.removeCallbacks(wechatBackEnd);
            wechatBackEnd = null;
        }
        View v = childById(MediaSessionWatcher.WECHAT_PKG);
        if (!(v instanceof TileView)) return;
        TileView tv = (TileView) v;
        if (!tv.isUnreadBackShown()) return;
        tv.setBackInfo("微信", versionOf(MediaSessionWatcher.WECHAT_PKG));
        if (flipFront && tv.isBackShown()) tv.setFlipped(false);
        if (flippedTile == tv) flippedTile = null;
    }

    private final HashMap<String, String> verCache = new HashMap<>();

    /** 关闭购物物流翻面时，把正在显示的物流背面恢复成普通应用信息 */
    private void clearShippingBacks() {
        for (TileView tv : liveTiles) {
            if (!tv.isShippingBackShown()) continue;
            Object tag = tv.getTag();
            if (!(tag instanceof String)) continue;
            String id = (String) tag;
            AppInfo a = findApp(id);
            tv.setBackInfo(a != null ? a.label : id, versionOf(id));
            if (tv.isBackShown()) tv.setFlipped(false);
            if (flippedTile == tv) flippedTile = null;
        }
    }

    /** 有媒体会话时给对应 app 磁贴正面常驻显示播放界面；暂停也保留（按钮变 ▶），会话结束才清除 */
    private void syncNowPlaying() {
        String pkg = MediaSessionWatcher.pkg;
        boolean active = pkg != null;
        // 先清掉所有非当前播放包的磁贴（快速遍历桌面上所有子 View）
        for (int i = 0; i < board.getChildCount(); i++) {
            View v = board.getChildAt(i);
            if (!(v instanceof TileView)) continue;
            Object tag = v.getTag();
            if (!(tag instanceof String)) continue;
            String id = (String) tag;
            if (active && id.equals(pkg)) continue;
            TileView tv = (TileView) v;
            boolean wasPlayer = tv.isPlayerActive();
            tv.setNowPlaying(null, null, null, false, 0f);   // 切回主图标页
            // 从播放态退出：背面也从「媒体信息」复位成普通「应用信息页」，别残留旧曲目
            if (wasPlayer) {
                AppInfo a = findApp(id);
                if (a != null) tv.setBackInfo(a.label, versionOf(a.pkg));
            }
        }
        if (!active) return;
        View v = childById(pkg);
        if (v instanceof TileView) {
            TileView tv = (TileView) v;
            // 翻在背面时先把这块翻回正面：播放界面只在正面画，留在背面就看不到封面和进度了
            if (tv.isBackShown()) {
                tv.setFlipped(false);
                if (flippedTile == tv) flippedTile = null;
            }
            float progress = MediaSessionWatcher.duration > 0
                    ? (float) MediaSessionWatcher.position / MediaSessionWatcher.duration : 0f;
            boolean wasActive = tv.isPlayerActive();
            tv.setNowPlaying(MediaSessionWatcher.title, MediaSessionWatcher.artist,
                    MediaSessionWatcher.art, MediaSessionWatcher.playing, progress);
            // 只在播放器态首次生效时打一行，避免 1.2s 一次刷屏
            if (tv.isPlayerActive() != wasActive) {
                // 磁贴会因闲置特效持续漂移，靠肉眼对齐裁图必定出错；这里打出真实屏幕坐标
                int[] loc = new int[2];
                tv.getLocationOnScreen(loc);
                MediaSessionWatcher.dbg("player front " + (tv.isPlayerActive() ? "ON" : "OFF")
                        + " pkg=" + pkg + " " + tv.getWidth() + "x" + tv.getHeight()
                        + " @" + loc[0] + "," + loc[1]
                        + " art=" + (MediaSessionWatcher.art != null
                                ? MediaSessionWatcher.art.getWidth() + "x" + MediaSessionWatcher.art.getHeight()
                                        + "/" + MediaSessionWatcher.fingerprint(MediaSessionWatcher.art)
                                : "none")
                        + " playing=" + MediaSessionWatcher.playing
                        + " back=" + tv.isBackShown() + " flipped=" + (flippedTile == tv));
            }
        } else if (active) {
            MediaSessionWatcher.dbg("player pkg=" + pkg + " but no tile on board");
        }
    }

    /**
     * 决定一块磁贴翻到背面时显示什么：
     * 正在播放的 app → 封面 + 曲目/视频标题 + 艺术家/播放状态；
     * 其他 app → 应用名 + 版本号；系统磁贴保持自己的 backTexts（不在这里管）。
     */
    private void applyBackFace(TileView tv) {
        try { MediaSessionWatcher.refresh(this); } catch (Exception ignored) { Logs.once("MainActivity.java:5515", ignored); }
        Object tag = tv.getTag();
        if (!(tag instanceof String)) return;
        String id = (String) tag;
        if ("clock".equals(id) || "battery".equals(id) || "more".equals(id)) return;
        if (id.startsWith("pic_")) return;   // 图片磁贴不参与翻面
        if (id.startsWith(TileSpec.VPN_PREFIX) || tv.isVpn()) return;   // VPN 快捷磁贴没有背面

        // 游戏磁贴背面已经挂了米游社组件：别再用「应用名+版本号」盖住 RemoteViews
        TileSpec s = specById(id);
        if (s != null && s.hasBackWidget() && tv.hasBackWidgetView()) return;

        // 购物磁贴：有物流通知时，背面优先显示最新状态；没有就退回应用名/版本号
        if (shippingFlipOn && MediaSessionWatcher.isShoppingPkg(this, id)) {
            MediaSessionWatcher.ShipInfo ship = MediaSessionWatcher.shipping(id);
            if (ship != null) {
                AppInfo a = findApp(id);
                tv.setShippingInfo(a != null ? a.label : id,
                        ship.status, ship.detail, ship.time);
                return;
            }
        }

        if (MediaSessionWatcher.WECHAT_PKG.equals(id) && MediaSessionWatcher.wechatUnread > 0) {
            tv.setUnreadInfo(MediaSessionWatcher.wechatUnread,
                    MediaSessionWatcher.wechatSender, MediaSessionWatcher.wechatText);
            return;
        }

        if (MediaSessionWatcher.pkg != null && MediaSessionWatcher.pkg.equals(id)) {
            String t = MediaSessionWatcher.title;
            AppInfo a = findApp(id);
            if (t == null || t.isEmpty()) t = a != null ? a.label : id;
            tv.setBackMedia(t, MediaSessionWatcher.artist,
                    MediaSessionWatcher.art, MediaSessionWatcher.playing);
            return;
        }
        AppInfo a = findApp(id);
        if (a != null) tv.setBackInfo(a.label, versionOf(a.pkg));
    }

    /** 余白内置 VPN 的运行状态来自同进程的 XrayVpnService */
    private boolean vpnConnected() {
        return VpnManager.running;
    }

    private void refreshVpnTiles() {
        boolean on = VpnManager.running;
        String node = VpnManager.nodeName(this);
        for (TileView tv : vpnTiles) {
            if (tv != null && tv.isVpn()) {
                tv.setVpnNode(node);
                tv.setVpnConnected(on);
            }
        }
        String err = VpnManager.lastError;
        if (err != null && !err.trim().isEmpty() && !err.equals(lastVpnErrorShown)) {
            lastVpnErrorShown = err;
            toast("VPN：" + err);
        }
        if (on) lastVpnErrorShown = null;
    }

    /** 点 VPN 磁贴：有节点就直连；没节点先导入，首次再走系统授权页 */
    private void connectVpn() {
        if (!VpnManager.configured(this)) {
            showVpnSettings(true);
            return;
        }
        // 订阅过期时先刷新再连：否则会拿着机场已经下线的旧 IP 去连，表现为「节点过期」
        if (!subAutoRefreshing && VpnManager.subscriptionDue(this)) {
            subAutoRefreshing = true;
            toast("订阅已过期，正在更新节点…");
            new Thread(() -> {
                String error = null;
                String switchedName = null;
                try {
                    VpnManager.refreshSubscription(this);
                    switchedName = VpnManager.lastRefreshSwitch;
                } catch (Exception e) {
                    error = e.getMessage();
                }
                final String fname = switchedName;
                final String fe = error;
                runOnUiThread(() -> {
                    subAutoRefreshing = false;
                    refreshVpnTiles();
                    if (fe != null) {
                        // 刷新失败也别拦着用户——可能订阅暂时 502，旧节点也许还能用
                        toast("订阅更新失败，先试用现有节点");
                    } else if (fname != null) {
                        toast("节点已迁移：" + (fname.isEmpty() ? "新节点" : fname));
                    }
                    doConnectVpn();
                });
            }, "yohaku-sub-before-connect").start();
            return;
        }
        doConnectVpn();
    }

    private void doConnectVpn() {
        Intent prep = VpnManager.prepare(this);
        if (prep != null) {
            vpnPendingStart = true;
            try {
                startActivityForResult(prep, REQ_VPN_PREPARE);
            } catch (Exception e) {
                vpnPendingStart = false;
                toast("无法打开 VPN 授权页");
            }
            return;
        }
        startVpnService();
    }

    private void startVpnService() {
        VpnManager.start(this);
        toast("正在连接 VPN…");
        ui.postDelayed(this::refreshVpnTiles, 700);
        ui.postDelayed(this::refreshVpnTiles, 1800);
        ui.postDelayed(this::refreshVpnTiles, 3500);
    }

    // ================= 订阅自动刷新 =================

    /** 正在后台拉订阅，避免 onResume 反复触发 */
    private boolean subAutoRefreshing = false;
    /** uiSyncTick 每 1.2s 调一次检查，用内存节流避免高频读 SharedPreferences */
    private long subDueCheckedAt = 0L;

    /**
     * 回到桌面时后台拉一次订阅（超过 6 小时或从没刷过才拉）。
     *
     * 机场换 IP / 改端口 / 撤节点时，旧分享链接会静默失效——界面一切正常，但连不上，
     * 表现就是「节点过期」。这里主动更新节点列表，并在当前节点消失时按同名迁到新节点。
     * 全程后台线程 + 不弹窗，失败只记日志，不打扰桌面。
     */
    private void autoRefreshSubscriptionIfDue() {
        if (subAutoRefreshing || powerSaveActive) return;
        long now = System.currentTimeMillis();
        if (now - subDueCheckedAt < 60_000L) return;   // 一分钟查一次 SP 就够
        subDueCheckedAt = now;
        if (!VpnManager.subscriptionDue(this)) return;
        subAutoRefreshing = true;
        new Thread(() -> {
            String error = null;
            boolean switched = false;
            String switchedName = null;
            boolean wasRunning = VpnManager.running;
            try {
                VpnManager.refreshSubscription(this);
                switchedName = VpnManager.lastRefreshSwitch;
                switched = switchedName != null;
            } catch (Exception e) {
                error = e.getMessage();
            }
            final boolean fs = switched;
            final String fname = switchedName;
            final String fe = error;
            runOnUiThread(() -> {
                subAutoRefreshing = false;
                if (fe != null) {
                    // 静默失败：订阅服务器偶尔 502 / 超时很正常，下次 onResume 再试
                    android.util.Log.w("YohakuVPN", "auto refresh subscription failed: " + fe);
                    return;
                }
                refreshVpnTiles();
                if (fs && wasRunning) {
                    // 节点换了地址但连接还挂在旧节点上——重启一次接管新配置
                    toast("订阅已更新，节点已迁移：" + (fname == null || fname.isEmpty() ? "新节点" : fname));
                    VpnManager.stop(this);
                    ui.postDelayed(this::connectVpn, 1800);
                } else if (fs) {
                    toast("订阅已更新，节点已迁移：" + (fname == null || fname.isEmpty() ? "新节点" : fname));
                }
            });
        }, "yohaku-sub-refresh").start();
    }

    /** VPN 节点设置：内置 Xray 只认识分享链接，不提供机场客户端列表 */
    private String subscriptionAgeText() {
        long ms = VpnManager.sinceRefresh(this);
        if (ms == Long.MAX_VALUE) return "从未更新（进桌面会自动拉取）";
        long min = ms / 60000L;
        int count = VpnManager.nodeCount(this);
        String age;
        if (min < 1) age = "刚刚";
        else if (min < 60) age = min + " 分钟前";
        else if (min < 60 * 24) age = (min / 60) + " 小时前";
        else age = (min / (60 * 24)) + " 天前";
        return count + " 个节点 · " + age;
    }

    private void showVpnSettings(boolean connectAfter) {
        final AlertDialog[] dialogRef = new AlertDialog[1];
        final LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), 0);

        TextView desc = new TextView(this);
        desc.setText("粘贴新的节点链接或机场订阅地址");
        desc.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
        desc.setTextColor(lightSkin ? 0xFF55657D : 0xFF9A9AA8);
        box.addView(desc);

        if (VpnManager.configured(this)) {
            LinearLayout currentRow = new LinearLayout(this);
            currentRow.setOrientation(LinearLayout.HORIZONTAL);
            currentRow.setGravity(Gravity.CENTER_VERTICAL);

            TextView current = new TextView(this);
            String n = VpnManager.nodeName(this);
            current.setText("当前节点：" + (n == null || n.trim().isEmpty() ? "未命名" : n));
            current.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
            current.setTextColor(lightSkin ? 0xFF334155 : 0xFFDCE7F5);
            current.setSingleLine(true);
            current.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams currentLp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            currentRow.addView(current, currentLp);

            if (VpnManager.nodes(this).size() > 1 || !VpnManager.subscription(this).isEmpty()) {
                TextView change = new TextView(this);
                change.setText("更换");
                change.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
                change.setTextColor(ACCENT);
                change.setPadding(dp(12), dp(6), dp(2), dp(6));
                change.setBackground(null);
                change.setOnClickListener(v -> {
                    if (dialogRef[0] != null) dialogRef[0].dismiss();
                    showNodePicker();
                });
                currentRow.addView(change);
            }
            LinearLayout.LayoutParams currentRowLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            currentRowLp.topMargin = dp(6);
            box.addView(currentRow, currentRowLp);
        }

        // 订阅状态 + 手动刷新：机场换 IP 后能立刻拉到新节点，不用等 6 小时
        if (VpnManager.isSubscription(VpnManager.subscription(this))) {
            LinearLayout subRow = new LinearLayout(this);
            subRow.setOrientation(LinearLayout.HORIZONTAL);
            subRow.setGravity(Gravity.CENTER_VERTICAL);

            TextView subInfo = new TextView(this);
            subInfo.setText("订阅：" + subscriptionAgeText());
            subInfo.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11);
            subInfo.setTextColor(lightSkin ? 0xFF55657D : 0xFF9A9AA8);
            LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            subRow.addView(subInfo, subLp);

            TextView refresh = new TextView(this);
            refresh.setText("立即更新");
            refresh.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
            refresh.setTextColor(ACCENT);
            refresh.setPadding(dp(12), dp(6), dp(2), dp(6));
            refresh.setBackground(null);
            refresh.setOnClickListener(v -> {
                if (subAutoRefreshing) {
                    toast("正在更新订阅…");
                    return;
                }
                refresh.setText("更新中…");
                refresh.setEnabled(false);
                subAutoRefreshing = true;
                subDueCheckedAt = 0L;   // 手动刷新后允许自动检查立刻重新评估
                new Thread(() -> {
                    String error = null;
                    String switched = "NONE";
                    try {
                        VpnManager.refreshSubscription(this);
                        String s = VpnManager.lastRefreshSwitch;
                        switched = s == null ? "NONE" : s;
                    } catch (Exception e) {
                        error = e.getMessage() == null ? "订阅更新失败" : e.getMessage();
                    }
                    final String fe = error;
                    final String fs = switched;
                    runOnUiThread(() -> {
                        subAutoRefreshing = false;
                        refresh.setEnabled(true);
                        refresh.setText("立即更新");
                        subInfo.setText("订阅：" + subscriptionAgeText());
                        refreshVpnTiles();
                        if (fe != null) {
                            toast("订阅更新失败：" + fe);
                        } else if ("NONE".equals(fs)) {
                            toast("订阅已更新");
                        } else {
                            toast("订阅已更新，节点已迁移：" + (fs.isEmpty() ? "新节点" : fs));
                        }
                    });
                }, "yohaku-sub-manual").start();
            });
            subRow.addView(refresh);

            LinearLayout.LayoutParams subRowLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            subRowLp.topMargin = dp(2);
            box.addView(subRow, subRowLp);
        }

        final EditText input = new EditText(this);
        input.setText("");
        input.setHint("vless://… 或订阅 https://…");
        input.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
        input.setTextColor(lightSkin ? 0xFF0F172A : 0xFFFFFFFF);
        input.setHintTextColor(lightSkin ? 0xFF8A9AAF : 0xFF6E7A8A);
        input.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | android.text.InputType.TYPE_TEXT_VARIATION_URI);
        input.setMinLines(2);
        input.setMaxLines(4);
        input.setGravity(Gravity.TOP | Gravity.START);
        input.setPadding(dp(4), dp(8), dp(4), dp(8));
        LinearLayout.LayoutParams inputLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        inputLp.topMargin = dp(6);
        box.addView(input, inputLp);

        LinearLayout actionRow = new LinearLayout(this);
        actionRow.setOrientation(LinearLayout.HORIZONTAL);

        TextView paste = new TextView(this);
        paste.setText("从剪贴板粘贴");
        paste.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
        paste.setTextColor(ACCENT);
        paste.setPadding(dp(2), dp(6), dp(12), dp(6));
        paste.setBackground(null);
        paste.setOnClickListener(v -> {
            try {
                ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                ClipData clip = cm == null ? null : cm.getPrimaryClip();
                if (clip == null || clip.getItemCount() == 0) {
                    toast("剪贴板是空的");
                    return;
                }
                CharSequence text = clip.getItemAt(0).coerceToText(this);
                String s = text == null ? "" : text.toString().trim();
                if (s.isEmpty()) {
                    toast("剪贴板是空的");
                    return;
                }
                input.setText(s);
                input.setSelection(input.length());
            } catch (Exception e) {
                toast("读取剪贴板失败");
            }
        });
        actionRow.addView(paste);

        TextView clear = new TextView(this);
        clear.setText("清空");
        clear.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
        clear.setTextColor(lightSkin ? 0xFF55657D : 0xFF9A9AA8);
        clear.setPadding(dp(2), dp(6), dp(2), dp(6));
        clear.setBackground(null);
        clear.setOnClickListener(v -> {
            input.setText("");
            input.requestFocus();
        });
        LinearLayout.LayoutParams clearLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clearLp.leftMargin = dp(10);
        actionRow.addView(clear, clearLp);

        LinearLayout.LayoutParams pasteLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pasteLp.topMargin = dp(2);
        box.addView(actionRow, pasteLp);

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("VPN 设置")
                .setView(box)
                .setPositiveButton("保存", null)
                .setNegativeButton("取消", null)
                .create();
        dialogRef[0] = dialog;
        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(v -> {
                    String raw = input.getText() == null ? "" : input.getText().toString().trim();
                    if (raw.isEmpty()) {
                        if (VpnManager.configured(this)) {
                            dialog.dismiss();
                            return;
                        }
                        toast("请先粘贴节点链接或订阅 URL");
                        return;
                    }
                    if (VpnManager.isSubscription(raw)) {
                        // 订阅下载/解析放到后台，别卡住桌面
                        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);
                        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setText("获取订阅中…");
                        new Thread(() -> {
                            String error = null;
                            VpnManager.Profile p = null;
                            try {
                                p = VpnManager.saveSubscription(this, raw);
                            } catch (Exception e) {
                                error = e.getMessage() == null ? "订阅格式不正确" : e.getMessage();
                            }
                            final VpnManager.Profile fp = p;
                            final String fe = error;
                            runOnUiThread(() -> {
                                if (fe != null) {
                                    toast("订阅导入失败：" + fe);
                                    dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                                            .setEnabled(true);
                                    dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                                            .setText("保存");
                                    return;
                                }
                                toast("已导入订阅节点：" + fp.name);
                                dialog.dismiss();
                                refreshVpnTiles();
                                if (connectAfter) connectVpn();
                            });
                        }, "yohaku-sub").start();
                        return;
                    }
                    try {
                        VpnManager.Profile p = VpnManager.save(this, raw);
                        toast("已保存节点：" + p.name);
                        dialog.dismiss();
                        refreshVpnTiles();
                        if (connectAfter) connectVpn();
                    } catch (Exception e) {
                        String m = e.getMessage();
                        toast("节点无效：" + (m == null ? "格式不正确" : m));
                    }
                }));
        dialog.show();
    }

    /** 打开代理节点列表；如果订阅节点过期或还没缓存，先刷新订阅再列出来 */
    private void showNodePicker() {
        List<VpnManager.Profile> cached = VpnManager.nodes(this);
        String sub = VpnManager.subscription(this);
        boolean hasSub = sub != null && !sub.trim().isEmpty();
        // 缓存够用且订阅没过期 → 直接列；过期时哪怕缓存里有节点也要拉一次，
        // 否则机场换了 IP 就会一直列出失效的旧节点。
        if (cached.size() > 1 && !(hasSub && VpnManager.subscriptionDue(this))) {
            showNodeList(cached);
            return;
        }
        if (!hasSub) {
            toast("当前只有一个节点，先粘贴机场订阅地址");
            return;
        }
        AlertDialog loading = new AlertDialog.Builder(this)
                .setTitle("代理节点")
                .setMessage("正在获取订阅节点…")
                .setCancelable(false)
                .create();
        loading.show();
        new Thread(() -> {
            List<VpnManager.Profile> list = null;
            String error = null;
            try {
                VpnManager.refreshSubscription(this);
                list = VpnManager.nodes(this);
            } catch (Exception e) {
                error = e.getMessage() == null ? "订阅获取失败" : e.getMessage();
            }
            final List<VpnManager.Profile> fl = list;
            final String fe = error;
            runOnUiThread(() -> {
                try { loading.dismiss(); } catch (Exception ignored) { Logs.once("MainActivity.java:5986", ignored); }
                if (fe != null) {
                    toast("获取节点失败：" + fe);
                    return;
                }
                if (fl == null || fl.size() <= 1) {
                    toast("订阅里没有更多节点");
                    return;
                }
                showNodeList(fl);
            });
        }, "yohaku-node-list").start();
    }

    private void showNodeList(List<VpnManager.Profile> list) {
        final String current = VpnManager.uri(this);
        String[] labels = new String[list.size()];
        for (int i = 0; i < list.size(); i++) {
            VpnManager.Profile p = list.get(i);
            String name = p.name == null ? "" : p.name.trim();
            if (name.isEmpty()) name = p.host + ":" + p.port;
            labels[i] = (p.raw != null && p.raw.trim().equals(current.trim()) ? "✓ " : "") + name;
        }
        new AlertDialog.Builder(this)
                .setTitle("选择代理节点")
                .setItems(labels, (d, which) -> {
                    VpnManager.Profile p = list.get(which);
                    if (p.raw == null || p.raw.trim().equals(current.trim())) {
                        toast("已经是当前节点");
                        return;
                    }
                    boolean wasRunning = VpnManager.running;
                    VpnManager.selectNode(this, p);
                    refreshVpnTiles();
                    String name = p.name == null ? "" : p.name.trim();
                    toast("已切换：" + (name.isEmpty() ? p.host : name));
                    if (wasRunning) {
                        VpnManager.stop(this);
                        ui.postDelayed(this::connectVpn, 1800);
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /** 小组件入口：只添加一块内置 VPN 磁贴，不再选第三方客户端 */
    private void addBuiltInVpnTile() {
        String id = TileSpec.VPN_PREFIX + "yohaku";
        if (hasSpec(id)) {
            selectById(id);
            toast("桌面上已经有 VPN 磁贴了");
            return;
        }
        TileSpec s = new TileSpec(id, 2, 2, nextFreeRow(), 0);
        specs.add(s);
        PinnedStore.save(this, specs);
        buildBoard();
        selectById(s.id);
        warnIfOverflow();
        toast("已添加 VPN 磁贴");
        if (!VpnManager.configured(this)) showVpnSettings(false);
    }

    private static String vpnPkgOf(String id) {
        if (id == null || !id.startsWith(TileSpec.VPN_PREFIX)) return null;
        String pkg = id.substring(TileSpec.VPN_PREFIX.length());
        return pkg.isEmpty() ? null : pkg;
    }

    /** VPN 客户端可能没有 launcher Activity；先查桌面应用表，再按包名兜底 */
    private AppInfo vpnAppInfo(String pkg) {
        if (pkg == null || pkg.isEmpty()) return null;
        AppInfo a = findApp(pkg);
        if (a != null) return a;
        try {
            android.content.pm.PackageInfo pi = pm.getPackageInfo(pkg, 0);
            if (pi == null || pi.applicationInfo == null) return null;
            AppInfo out = new AppInfo();
            out.pkg = pkg;
            out.label = pm.getApplicationLabel(pi.applicationInfo).toString();
            out.icon = pm.getApplicationIcon(pi.applicationInfo);
            return out;
        } catch (Throwable t) {
            return null;
        }
    }

    /** 应用版本号（背面副信息用，真实数据） */
    private String versionOf(String pkg) {
        String v = verCache.get(pkg);
        if (v != null) return v;
        v = "";
        try {
            String n = pm.getPackageInfo(pkg, 0).versionName;
            if (n != null && !n.isEmpty()) v = "v" + n;
        } catch (Exception ignored) { Logs.once("MainActivity.java:6081", ignored); }
        verCache.put(pkg, v);
        return v;
    }

    private void attachTileEvents(TileView tv, TileSpec s) {
        tv.setOnTouchListener((v, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    lastRawX = e.getRawX();
                    lastRawY = e.getRawY();
                    lastDownX = e.getX();
                    lastDownY = e.getY();
                    pressTile = editing ? null : v;
                    if (editing) {
                        if (v instanceof TileView && ((TileView) v).lockHit(lastDownX, lastDownY)) {
                            lockTapPending = true;
                            break;
                        }
                        dragCandidate = v;
                        dragStartRawX = lastRawX;
                        dragStartRawY = lastRawY;
                        dragStartScrollY = startScroll.getScrollY();
                        // 关键：编辑态下必须当场禁掉父容器拦截，否则 ScrollView 会在第一个
                        // MOVE 把整个手势抢走（当成滚动），磁贴永远收不到 MOVE，拖不起来
                        startScroll.requestDisallowInterceptTouchEvent(true);
                        break;
                    }
                    suppressClick = false;   // 上一次长按/拖动留下的屏蔽只作用于那一次点击
                    pressX = e.getX();
                    pressY = e.getY();
                    touchMoveDist = 0f;
                    longPressTile = v;
                    ui.removeCallbacks(longPressRunnable);
                    ui.postDelayed(longPressRunnable, LONG_PRESS_MS);
                    break;

                case MotionEvent.ACTION_MOVE:
                    lastRawX = e.getRawX();
                    lastRawY = e.getRawY();
                    if (dragging) {
                        onDragMove(lastRawX, lastRawY);
                        break;
                    }
                    if (editing && dragCandidate != null) {
                        float moved = (float) Math.hypot(
                                lastRawX - dragStartRawX, lastRawY - dragStartRawY);
                        if (moved > dp(8)) {
                            TileSpec self = specById((String) dragCandidate.getTag());
                            if (self != null && self.locked) {
                                toast("磁贴已锁定，先点右上角的锁解锁");
                                dragCandidate = null;
                                break;
                            }
                            beginDrag(dragCandidate);
                            onDragMove(lastRawX, lastRawY);
                        }
                        break;
                    }
                    // 位移要一直追到抬手：以前长按在 8dp 取消后就不再更新 touchMoveDist，
                    // 8~10dp 的小抖动漏过去照样当点击；大磁贴里手指滑出 56dp 仍停在磁贴
                    // 范围内，按下态不会自己取消，抬手还会补一次 click。统一用一个阈值。
                    if (pressTile == v) {
                        float md = (float) Math.hypot(e.getX() - pressX, e.getY() - pressY);
                        if (md > touchMoveDist) touchMoveDist = md;
                        if (longPressTile == v && md > dp(10)) {
                            ui.removeCallbacks(longPressRunnable);
                            longPressTile = null;
                        }
                    }
                    break;

                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL: {
                    boolean canceled = e.getActionMasked() == MotionEvent.ACTION_CANCEL;
                    dragCandidate = null;
                    if (dragging) {
                        endDrag(canceled);
                    } else {
                        startScroll.requestDisallowInterceptTouchEvent(false);
                    }
                    if (lockTapPending) {
                        lockTapPending = false;
                        suppressClick = true;
                        if (!canceled && v.getTag() != null) toggleLock((String) v.getTag());
                    }
                    // 手指移出过点击范围（滑动桌面时的微移）：这次不当作点击，避免误开 App
                    if (!editing && touchMoveDist > dp(10)) {
                        suppressTapUntil = Math.max(suppressTapUntil,
                                System.currentTimeMillis() + 260);
                    }
                    pressTile = null;
                    ui.removeCallbacks(longPressRunnable);
                    longPressTile = null;
                    break;
                }
            }
            return false;
        });

        tv.setOnClickListener(v -> {
            if (suppressClick || System.currentTimeMillis() < suppressTapUntil) {
                suppressClick = false;
                return;
            }
            // 播放态按钮命中：交给 TileView 处理控制，不启动 app
            if (!editing && v instanceof TileView) {
                int btn = ((TileView) v).playerButtonAt(pressX, pressY);
                if (btn != TileView.PLAYER_BTN_NONE) {
                    float frac = ((TileView) v).progressFractionAt(pressX);
                    ((TileView) v).onPlayerControl(btn, frac);
                    return;
                }
            }
            if (editing) {
                if ("more".equals(s.id)) {
                    showApps();
                } else if (selectedTile == v) {
                    clearSelection();          // 再点同一块 = 取消选中
                } else {
                    selectTile((TileView) v);  // 点击只做选中；换位交给拖拽
                    // 已经展开时只刷新编辑栏内容，不重复播放展开动画
                    if (!editBarExpanded) setEditBarExpanded(true, true);
                }
                return;
            }
            if ("more".equals(s.id)) {
                showApps();
                return;
            }
            // 视频磁贴：点一下播放 / 再点一下停
            if (!editing && v instanceof TileView && ((TileView) v).isVideo()) {
                TileView vt = (TileView) v;
                vt.setVideoPlaying(!vt.isVideoPlaying());
                return;
            }
            if (s.isSystem()) {
                // 时钟/电量也有对应系统页：时钟进时钟应用，电量进系统电量页
                if ("clock".equals(s.id)) {
                    launchPackage("com.zui.deskclock");
                } else {
                    try {
                        startActivity(new Intent(Intent.ACTION_POWER_USAGE_SUMMARY)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                    } catch (Exception e) {
                        launchPackage("com.android.settings");
                    }
                }
                return;
            }
            // 第三方小组件内部点击由 RemoteViews 自己处理；父磁贴不再启动任何 app
            if (s.isWidget()) return;
            // 余白内置 VPN：点一下直接开/关，不打开任何第三方客户端
            if (s.isVpn()) {
                if (VpnManager.running) {
                    VpnManager.stop(this);
                    toast("正在断开 VPN");
                    ui.postDelayed(this::refreshVpnTiles, 500);
                } else {
                    connectVpn();
                }
                return;
            }
            // AI 小组件的点击由 WebView 内的角色/对话处理，父磁贴不启动任何应用
            if (s.isAi()) return;
            // 游戏背面显示米游社组件时，空白处也不能误启动游戏；组件内部按钮由 RemoteViews 接管
            if (v instanceof TileView && ((TileView) v).isBackShown() && s.hasBackWidget()) return;
            AppInfo a = findApp(s.id);
            if (a != null) launch(a);
            else launchPackage(s.id);   // 系统应用磁贴没有 launcher Activity 时按包名兜底打开
        });
    }

    private final Runnable longPressRunnable = new Runnable() {
        @Override public void run() {
            if (!(longPressTile instanceof TileView)) return;
            suppressClick = true;
            buzz(longPressTile, HapticFeedbackConstants.LONG_PRESS);
            showTileMenu((TileView) longPressTile);   // 长按改为弹出磁贴设置浮窗
            longPressTile = null;
        }
    };

    // ================= 拖动 =================

    /** AI 组件专用拖动：菜单点“拖动位置”后，整个 2×4 区域临时变成拖拽面。 */
    private void armAiDrag(TileView tv) {
        if (tv == null) return;
        if (aiDragOverlay != null && aiDragOverlay.getParent() instanceof ViewGroup) {
            ((ViewGroup) aiDragOverlay.getParent()).removeView(aiDragOverlay);
        }
        final View overlay = new View(this);
        overlay.setBackgroundColor(0x1A000000);
        overlay.setClickable(true);
        tv.addView(overlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        aiDragOverlay = overlay;
        toast("拖动大肥鱼到新位置，松手保存");
        overlay.setOnTouchListener((v, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    dragStartRawX = e.getRawX();
                    dragStartRawY = e.getRawY();
                    dragStartScrollY = startScroll.getScrollY();
                    aiDragSave = true;
                    beginDrag(tv);
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (dragging) onDragMove(e.getRawX(), e.getRawY());
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    boolean canceled = e.getActionMasked() == MotionEvent.ACTION_CANCEL;
                    if (dragging) endDrag(canceled);
                    aiDragSave = false;
                    if (overlay.getParent() instanceof ViewGroup) {
                        ((ViewGroup) overlay.getParent()).removeView(overlay);
                    }
                    if (aiDragOverlay == overlay) aiDragOverlay = null;
                    return true;
            }
            return false;
        });
    }

    private void beginDrag(View v) {
        if (dragging || !(v instanceof TileView)) return;
        // 开始拖动磁贴时自动收起编辑栏，给拖动和悬浮球删除让出空间
        if (editBarExpanded) setEditBarExpanded(false, true);
        stopEditShake();   // 抖动期间若开始拖动，立即停抖动并归零，避免 translation 冲突
        dragging = true;
        if (fxManager != null) fxManager.setActive(false);
        if (fxLayer != null) fxLayer.cancel();
        dragTile = (TileView) v;
        dragId = (String) v.getTag();
        baseSpecs = copyAll(specs);
        TileSpec self = null;
        for (TileSpec t : baseSpecs) if (t.id.equals(dragId)) { self = t; break; }
        dragRow = self != null ? self.row : 0;
        dragCol = self != null ? self.col : 0;
        dragSpan = self != null ? self.span : 1;
        dragRowSpan = self != null ? self.rowSpan : 1;
        suppressClick = true;
        startScroll.requestDisallowInterceptTouchEvent(true);
        // 临时放开各层裁剪，磁贴才能在视觉上拖出列表、盖到顶部工具栏上
        startScroll.setClipToPadding(false);
        startScroll.setClipChildren(false);
        board.setClipChildren(false);
        dropToDelete = false;
        v.setElevation(dp(16));
        v.animate().scaleX(1.05f).scaleY(1.05f).setDuration(120).start();
        buzz(v, HapticFeedbackConstants.CLOCK_TICK);
        dragOriginCx = v.getLeft() + v.getWidth() / 2f;
        dragOriginCy = v.getTop() + v.getHeight() / 2f;
        selectTile(dragTile);
        ui.postDelayed(autoScrollRunnable, 16);
    }

    private void onDragMove(float rawX, float rawY) {
        if (!dragging || dragTile == null) return;
        int scrollDelta = startScroll.getScrollY() - dragStartScrollY;
        float tx = rawX - dragStartRawX;
        float ty = rawY - dragStartRawY + scrollDelta;

        // 连续跟手，不做视觉吸附——吸附放在松手时做，拖动过程才不会一格格地跳
        dragTile.setTranslationX(tx);
        dragTile.setTranslationY(ty);

        // 收起状态下悬到悬浮球上 = 删除意向：球变红并显示垃圾桶
        boolean overBall = isOverEditBall(rawX, rawY);
        if (overBall != dropToDelete) {
            dropToDelete = overBall;
            updateEditBallVisual(overBall);
            dragTile.setAlpha(overBall ? 0.5f : 1f);
            buzz(dragTile, overBall
                    ? HapticFeedbackConstants.CLOCK_TICK : HapticFeedbackConstants.VIRTUAL_KEY);
        }
        if (overBall) return; // 删除意向状态下不结算网格坐标

        int unit = board.unitSize();
        int gx = board.gapSize();
        int gy = board.gapYSize();
        int col = Math.round((dragTile.getLeft() + tx) / (unit + gx));
        int row = Math.round((dragTile.getTop() + ty) / (unit + gy));
        dragRow = Math.max(0, row);
        dragCol = Math.max(0, Math.min(COLS - dragSpan, col));
    }

    private void endDrag(boolean canceled) {
        ui.removeCallbacks(autoScrollRunnable);
        dragging = false;
        boolean wasDelete = dropToDelete && !canceled;
        dropToDelete = false;
        updateEditBallVisual(false);

        // 松手后自动展开编辑栏；取消手势和删除磁贴不展开
        if (!canceled && !wasDelete && editing && pane == PANE_START) {
            ui.postDelayed(() -> {
                if (editing && pane == PANE_START && !dragging) {
                    setEditBarExpanded(true, true);
                }
            }, 220);
        }
        View t = dragTile;
        dragTile = null;
        if (t != null) {
            t.setElevation(0);
            t.setAlpha(1f);
            // 不要先把 translation 归零：那会让磁贴先闪回原位，再动画到落点
            t.animate().scaleX(1f).scaleY(1f).setDuration(120).start();
        }
        // 恢复拖动时临时放开的裁剪
        startScroll.setClipToPadding(true);
        startScroll.setClipChildren(true);
        board.setClipChildren(true);
        startScroll.requestDisallowInterceptTouchEvent(false);

        // 系统取消手势（例如被父容器拦截）一律回到原位，不删除、不落位
        if (canceled) {
            if (t != null) snapDragBack(t);
            baseSpecs = null;
            return;
        }

        String id = dragId;
        TileSpec self = null;
        for (TileSpec sp : baseSpecs) if (sp.id.equals(id)) { self = sp; break; }

        // 拖到悬浮球松手 = 删除磁贴
        if (wasDelete) {
            if (t != null) { t.setTranslationX(0); t.setTranslationY(0); }
            baseSpecs = null;
            if (self == null) { buildBoard(); return; }
            if ("more".equals(self.id)) {
                selectById(id);
                toast("「＋」不能移出");
                return;
            }
            AppInfo del = findApp(self.id);
            // self 是 baseSpecs 副本（TileSpec 未重写 equals），必须按 id 删 specs 里的原对象
            final String delId = self.id;
            for (TileSpec sp : specs) {
                if (sp.id.equals(delId)) { releaseWidget(sp); break; }
            }
            boolean removed = specs.removeIf(sp -> sp.id.equals(delId));
            PinnedStore.save(this, specs);
            clearSelection();
            buildBoard();
            buildAppList(lastQuery);
            if (removed) {
                toast(del != null ? "已删除「" + del.label + "」" : "已删除磁贴");
            } else {
                toast("删除失败，请重试");
            }
            return;
        }

        if (self != null && hitsLocked(baseSpecs, id, dragRow, dragCol, self.span, self.rowSpan)) {
            selectById(id);
            toast("锁定位置无法移动到此位置");
            snapDragBack(t);
            baseSpecs = null;
            return;
        }

        // 小磁贴不能盖在更大的磁贴上：否则大块会被挤到很远的空位，看起来像消失
        if (self != null && hitsBigger(baseSpecs, id, dragRow, dragCol)) {
            selectById(id);
            toast("不能盖住更大的磁贴");
            snapDragBack(t);
            baseSpecs = null;
            return;
        }

        // 放不下就拒绝：不把旁边的磁贴挤到屏幕下方（用户明确要求）
        if (self != null && cannotPlace(baseSpecs, id, dragRow, dragCol)) {
            selectById(id);
            toast("这里放不下，换个位置");
            snapDragBack(t);
            baseSpecs = null;
            return;
        }

        // 松手才结算：只改布局参数、复用现有磁贴，避免整屏重建闪一下
        HashMap<String, int[]> before = capturePositions();
        if (t != null) { t.setTranslationX(0); t.setTranslationY(0); }

        if (self != null && (editing || aiDragSave)) {
            specs = resolveDrag(baseSpecs, id, dragRow, dragCol);
            PinnedStore.save(this, specs);
        }
        baseSpecs = null;
        reflowBoard(before);
        if (id != null) selectById(id);

        if (fxManager != null) fxManager.setActive(pane == PANE_START && !editing && !powerSaveActive);
    }

    private final Runnable autoScrollRunnable = new Runnable() {
        @Override public void run() {
            if (!dragging) return;
            int top = insetTop + (editBarExpanded ? dp(EDIT_BAR_H) : dp(16)) + dp(12);
            int bottom = getResources().getDisplayMetrics().heightPixels - insetBottom - dp(24);
            int dy = 0;
            int maxStep = dp(18);
            if (lastRawY < top) {
                dy = -Math.min(maxStep, Math.max(dp(5), (int) ((top - lastRawY) / 2.5f)));
            } else if (lastRawY > bottom) {
                dy = Math.min(maxStep, Math.max(dp(5), (int) ((lastRawY - bottom) / 2.5f)));
            }
            if (dy != 0) {
                startScroll.scrollBy(0, dy);
                onDragMove(lastRawX, lastRawY);
            }
            ui.postDelayed(this, 16);
        }
    };

    private View childById(String id) {
        for (int i = 0; i < board.getChildCount(); i++) {
            View v = board.getChildAt(i);
            if (id.equals(v.getTag())) return v;
        }
        return null;
    }

    // ================= 编辑态 =================

    // 编辑态过渡动画（工具栏滑入 + 内容区下移 + 磁贴错落缩放），只在这 260ms 内 requestLayout
    private android.animation.ValueAnimator editTransAnim;
    private int editPadFrom = 0, editPadTo = 0;

    private void setEditing(boolean on) {
        if (editing == on) return;
        editing = on;
        if (on) clearWechatBack(true);
        if (on) hideGameWidgetBack(true);
        boolean showStart = on && pane == PANE_START;
        // 闲置特效：编辑态完全停用（用户硬约束），并取消正在演示的特效
        if (fxManager != null) fxManager.setActive(!on && pane == PANE_START && !powerSaveActive);
        if (on && fxLayer != null) fxLayer.cancel();
        updateStatusBar();

        editBarExpanded = false;
        if (toolbar != null) {
            toolbar.animate().cancel();
            toolbar.setVisibility(View.GONE);
            toolbar.setTranslationY(0f);
            toolbar.setAlpha(0f);
        }
        if (fastScrollBar != null) {
            fastScrollBar.animate().cancel();
            fastScrollBar.setVisibility(View.GONE);
            fastScrollBar.setAlpha(1f);
        }
        if (editBall != null) {
            editBall.animate().cancel();
            layoutEditBall();
            editBall.setAlpha(1f);
            editBall.setScaleX(1f);
            editBall.setScaleY(1f);
            editBall.setVisibility(showStart ? View.VISIBLE : View.GONE);
            updateEditBallVisual(false);
            if (showStart) {
                editBall.setScaleX(0.82f);
                editBall.setScaleY(0.82f);
                editBall.setAlpha(0f);
                editBall.animate().scaleX(1f).scaleY(1f).alpha(1f)
                        .setDuration(220).setInterpolator(new DecelerateInterpolator(1.4f)).start();
            }
        }
        startScroll.setPadding(0, insetTop, 0, desktopBottomInset());
        startScroll.setVerticalScrollBarEnabled(on);

        // 磁贴错落缩放（进入时按索引延迟，退出时一起恢复）
        for (int i = 0; i < board.getChildCount(); i++) {
            View v = board.getChildAt(i);
            v.animate().cancel();
            v.animate().scaleX(on ? 0.94f : 1f).scaleY(on ? 0.94f : 1f)
                    .setDuration(280)
                    .setStartDelay(on ? Math.min(i * 26, 260) : 0)
                    .setInterpolator(new DecelerateInterpolator(1.5f)).start();
        }
        // 进入编辑态：磁贴抖动（延后到过渡快结束时再开始，避免和缩放打架）
        if (on && showStart) {
            ui.postDelayed(this::startEditShake, 300);
        } else stopEditShake();
        if (!on) {
            clearSelection();
            if (flippedTile != null) {
                flippedTile.setFlipped(false);
                flippedTile = null;
            }
        }
        applyEditVisuals();
        buildAppList(lastQuery);
        updateAnimPlayback();   // 编辑态停播动画
    }

    private void setEditBarExpanded(boolean expanded, boolean animate) {
        if (!editing || toolbar == null) return;
        editBarExpanded = expanded;

        if (editBall != null) {
            editBall.animate().cancel();
            if (expanded) {
                editBall.animate().scaleX(0.84f).scaleY(0.84f).alpha(0f)
                        .setDuration(animate ? 130 : 0)
                        .withEndAction(() -> {
                            if (editBarExpanded) editBall.setVisibility(View.GONE);
                        }).start();
            } else {
                updateEditBallVisual(false);
                layoutEditBall();
                editBall.setVisibility(View.VISIBLE);
                if (animate) {
                    editBall.setAlpha(0f);
                    editBall.setScaleX(0.82f);
                    editBall.setScaleY(0.82f);
                    editBall.animate().alpha(1f).scaleX(1f).scaleY(1f)
                            .setDuration(190).setInterpolator(new DecelerateInterpolator(1.5f)).start();
                } else {
                    editBall.setAlpha(1f);
                    editBall.setScaleX(1f);
                    editBall.setScaleY(1f);
                }
            }
        }

        toolbar.animate().cancel();
        if (fastScrollBar != null) fastScrollBar.animate().cancel();
        int h = toolbar.getHeight() > 0 ? toolbar.getHeight() : dp(EDIT_BAR_H);

        if (expanded) {
            toolbar.setVisibility(View.VISIBLE);
            toolbar.setAlpha(animate ? 0f : 1f);
            toolbar.setTranslationY(animate ? -h : 0f);
            if (fastScrollBar != null) {
                fastScrollBar.setVisibility(View.VISIBLE);
                fastScrollBar.setAlpha(animate ? 0f : 1f);
            }
            if (animate) {
                toolbar.animate().translationY(0f).alpha(1f)
                        .setDuration(240).setInterpolator(new DecelerateInterpolator(1.4f)).start();
                if (fastScrollBar != null) {
                    fastScrollBar.animate().alpha(1f).setDuration(220).start();
                }
            }
            updateToolbar();
            if (fastScrollBar instanceof FastScrollBar) {
                fastScrollBar.post(() -> ((FastScrollBar) fastScrollBar).updateThumb());
            }
        } else {
            if (animate) {
                toolbar.animate().translationY(-h).alpha(0f).setDuration(220)
                        .setInterpolator(new DecelerateInterpolator(1.4f))
                        .withEndAction(() -> {
                            if (!editBarExpanded) {
                                toolbar.setVisibility(View.GONE);
                                toolbar.setTranslationY(0f);
                                toolbar.setAlpha(0f);
                            }
                        }).start();
                if (fastScrollBar != null) {
                    fastScrollBar.animate().alpha(0f).setDuration(160)
                            .withEndAction(() -> {
                                if (!editBarExpanded) fastScrollBar.setVisibility(View.GONE);
                            }).start();
                }
            } else {
                toolbar.setVisibility(View.GONE);
                toolbar.setTranslationY(0f);
                toolbar.setAlpha(0f);
                if (fastScrollBar != null) {
                    fastScrollBar.setVisibility(View.GONE);
                    fastScrollBar.setAlpha(0f);
                }
            }
        }
    }

    private void updateEditBallVisual(boolean danger) {
        if (editBall == null) return;
        int topColor = lightSkin ? (danger ? 0xFFFFF1F1 : 0xFFFFFFFF) : (danger ? 0xFFE04755 : ACCENT);
        int bottomColor = lightSkin ? (danger ? 0xFFFFE3E3 : 0xFFFFFFFF) : (danger ? 0xFF941D2A : darken(ACCENT, 0.7f));
        GradientDrawable bg = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR, new int[]{topColor, bottomColor});
        bg.setShape(GradientDrawable.OVAL);
        bg.setStroke(dp(1), lightSkin ? (danger ? 0x66B42318 : 0x332457F5) : (danger ? 0x66FFFFFF : 0x3AFFFFFF));
        editBall.setBackground(bg);
        editBall.setText(danger ? "🗑" : "✎");
        editBall.setTextColor(lightSkin ? (danger ? 0xFFB42318 : 0xFF2457F5) : 0xFFFFFFFF);
        editBall.setTextSize(TypedValue.COMPLEX_UNIT_DIP, danger ? 18 : 21);
        editBall.setContentDescription(danger ? "松手删除磁贴" : "展开编辑栏");
        editBall.animate().scaleX(danger ? 1.12f : 1f).scaleY(danger ? 1.12f : 1f)
                .setDuration(120).start();
    }

    private boolean isOverEditBall(float rawX, float rawY) {
        if (editBarExpanded || editBall == null || editBall.getVisibility() != View.VISIBLE) return false;
        int[] loc = new int[2];
        editBall.getLocationOnScreen(loc);
        float slop = dp(16);
        return rawX >= loc[0] - slop && rawX <= loc[0] + editBall.getWidth() + slop
                && rawY >= loc[1] - slop && rawY <= loc[1] + editBall.getHeight() + slop;
    }

    /** 工具栏滑入/滑出 + 内容区 padding 平滑过渡（编辑态进出场动画） */
    private void animateEditTransition(boolean on, int topPad) {
        if (editTransAnim != null) editTransAnim.cancel();
        int h = toolbar.getHeight() > 0 ? toolbar.getHeight() : dp(EDIT_BAR_H);

        if (on) {
            toolbar.setVisibility(View.VISIBLE);
            toolbar.setAlpha(0f);
            toolbar.setTranslationY(-h);
            fastScrollBar.setVisibility(View.VISIBLE);
            fastScrollBar.setAlpha(0f);
        }
        editPadFrom = startScroll.getPaddingTop();
        editPadTo = topPad;
        final float barFromY = toolbar.getTranslationY();
        final float barFromA = toolbar.getAlpha();
        final float barToY = on ? 0f : -h;
        final float barToA = on ? 1f : 0f;
        final float fsFromA = fastScrollBar.getAlpha();

        editTransAnim = android.animation.ValueAnimator.ofFloat(0f, 1f);
        editTransAnim.setDuration(320);
        editTransAnim.setInterpolator(new DecelerateInterpolator(1.3f));
        editTransAnim.addUpdateListener(a -> {
            float t = (float) a.getAnimatedValue();
            toolbar.setTranslationY(barFromY + (barToY - barFromY) * t);
            toolbar.setAlpha(barFromA + (barToA - barFromA) * t);
            fastScrollBar.setAlpha(on ? fsFromA + (1f - fsFromA) * t : fsFromA * (1f - t));
            startScroll.setPadding(0,
                    Math.round(editPadFrom + (editPadTo - editPadFrom) * t), 0, 0);
        });
        editTransAnim.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator a) {
                if (!on) {
                    toolbar.setVisibility(View.GONE);
                    fastScrollBar.setVisibility(View.GONE);
                    toolbar.setTranslationY(0);
                    toolbar.setAlpha(1f);
                    fastScrollBar.setAlpha(1f);
                }
            }
        });
        editTransAnim.start();
    }

    /** 进入编辑态：所有磁贴左右轻微抖动 1 秒（iOS 桌面图标式），到时自动归零 */
    private void startEditShake() {
        stopEditShake();
        final ArrayList<View> tiles = new ArrayList<>();
        for (int i = 0; i < board.getChildCount(); i++) tiles.add(board.getChildAt(i));
        if (tiles.isEmpty()) return;
        editShakeAnim = android.animation.ValueAnimator.ofFloat(0f, 1f);
        editShakeAnim.setDuration(1000);
        editShakeAnim.addUpdateListener(an -> {
            float t = (float) an.getAnimatedValue();
            // 8 个来回，幅度随进度线性衰减到 0，收尾干净
            float decay = 1f - t;
            float angle = (float) Math.sin(t * Math.PI * 2 * 8) * 2.0f * decay;
            float dx = (float) Math.sin(t * Math.PI * 2 * 8) * dp(1.5f) * decay;
            for (View v : tiles) {
                v.setRotation(angle);
                v.setTranslationX(dx);
            }
        });
        editShakeAnim.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator a) { resetShake(tiles); }
            @Override public void onAnimationCancel(android.animation.Animator a) { resetShake(tiles); }
        });
        editShakeAnim.start();
    }

    private void resetShake(ArrayList<View> tiles) {
        for (View v : tiles) {
            v.setRotation(0f);
            v.setTranslationX(0f);
        }
    }

    private void stopEditShake() {
        if (editShakeAnim != null) {
            editShakeAnim.cancel();
            editShakeAnim = null;
        }
    }

    private void applyEditVisuals() {
        for (int i = 0; i < board.getChildCount(); i++) {
            View v = board.getChildAt(i);
            if (v instanceof TileView) {
                ((TileView) v).setEditingMode(editing);
                ((TileView) v).setDimmed(editing && v != selectedTile);
                ((TileView) v).setSelectedTile(v == selectedTile);
            }
        }
    }

    /** 统一振动入口：设置里关掉振动后完全静默 */
    private void buzz(View v, int kind) {
        if (!hapticOn || v == null) return;
        v.performHapticFeedback(kind);
    }

    private void selectTile(TileView tv) {
        if (tv == null || tv == selectedTile) return;
        selectedTile = tv;
        applyEditVisuals();
        updateToolbar();
    }

    private void clearSelection() {
        selectedTile = null;
        applyEditVisuals();
        updateToolbar();
    }

    private void selectById(String id) {
        for (int i = 0; i < board.getChildCount(); i++) {
            View v = board.getChildAt(i);
            if (v instanceof TileView && v.getTag() != null && v.getTag().equals(id)) {
                selectTile((TileView) v);
                return;
            }
        }
    }

    private TileSpec specOf(View v) {
        if (v == null || v.getTag() == null) return null;
        String id = (String) v.getTag();
        for (TileSpec s : specs) if (s.id.equals(id)) return s;
        return null;
    }

    // ================= 长按磁贴设置弹窗（屏幕居中） =================
    private PopupWindow tileMenu;

    /** 长按磁贴弹出居中设置弹窗：遮罩 + 卡片，WP 风格分段按钮 + 操作列表 */
    private void showTileMenu(TileView tv) {
        Logs.d("YohakuAI", "showTileMenu kind=" + (tv == null ? -1 : tv.getKind()));
        dismissTileMenu();
        final TileSpec s = specOf(tv);
        if (s == null) return;
        final AiLive2DView tileAi = s.isAi() ? attachAiView(tv) : null;
        if (tileAi != null) tileAi.setMenuShowing(true);
        final String id = s.id;
        selectTile(tv);   // 复用「选中磁贴」状态，各项操作大多依赖它
        AppInfo ai = findApp(id);

        // ---- 全屏遮罩（点外面关闭）----
        FrameLayout overlay = new FrameLayout(this);
        overlay.setBackgroundColor(ronovaSkin ? 0xB8060407 : (candySkin ? 0x660F172A
                : (lightSkin ? 0x660F172A : (pixelSkin ? px(0x660F172A) : 0xCC08080C))));
        overlay.setClickable(true);
        overlay.setOnClickListener(v -> dismissTileMenu());

        // ---- 中央卡片 ----
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        if (ronovaSkin) {
            Bitmap bg = ronovaAsset("menu-bg.jpg", true);
            if (bg != null) card.setBackground(new RonovaMenuBackdrop(bg));
            else {
                GradientDrawable rbg = new GradientDrawable(
                        GradientDrawable.Orientation.TL_BR,
                        new int[]{0xFF120A0E, 0xFF1A0D13});
                rbg.setCornerRadius(dp(16));
                rbg.setStroke(dp(1), 0x66C8102E);
                card.setBackground(rbg);
            }
        } else {
        GradientDrawable cardBg = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                candySkin ? new int[]{0xFFFFFFFF, 0xFFF8FAFD}
                        : new int[]{lightSkin ? 0xFFFFFFFF : (pixelSkin ? px(0xFFFFFFFF) : 0xFF1C1C24), lightSkin ? 0xFFF7F9FC : (pixelSkin ? px(0xFFF7F9FC) : 0xFF111015)});
        cardBg.setCornerRadius(dp(candySkin ? 8 : 3));
        cardBg.setStroke(1, candySkin ? 0xFFE2E8F0
                : (lightSkin ? 0xFFE2E8F0 : (pixelSkin ? px(0xFFE2E8F0) : 0xFF3A3A46)));
        card.setBackground(cardBg);
        }
        card.setElevation(dp(ronovaSkin ? 24 : 16));

        String media = s.isPicture() ? firstAvailableMedia(s) : null;
        String name = "clock".equals(id) ? "时钟" : "battery".equals(id) ? "电量"
                : s.isAi() ? AiLive2DView.characterLabel(this) + " · AI 小组件"
                : s.isPicture() ? (isVideoPath(media) ? "视频磁贴" : "图片磁贴")
                : s.isWidget() ? widgetLabel(s)
                : s.isVpn() ? "余白 VPN"
                : ai != null ? ai.label : "磁贴";
        String type = "clock".equals(id) || "battery".equals(id) ? "系统磁贴"
                : s.isAi() ? "AI 小组件 · 2 × 4 · 透明角色"
                : s.isPicture() ? (isVideoPath(media) ? "视频" : "图片")
                : s.isWidget() ? "第三方小组件"
                : s.isVpn() ? ("内置 VPN · " + (vpnConnected() ? "已连接"
                        : VpnManager.configured(this) ? "未连接" : "未配置节点"))
                : s.hasBackWidget() ? "应用 · 背面米游社战绩" : "应用";

        // 标题区：品红竖条 + 名称 + 类型
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(dp(18), dp(16), dp(18), dp(14));
        View bar = new View(this);
        bar.setBackgroundColor(ACCENT);
        head.addView(bar, new LinearLayout.LayoutParams(dp(4), dp(30)));
        LinearLayout nameBox = new LinearLayout(this);
        nameBox.setOrientation(LinearLayout.VERTICAL);
        TextView nameTv = new TextView(this);
        nameTv.setText(name);
        nameTv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 17);
        nameTv.setTextColor(ronovaSkin ? 0xFFEADFD8 : (candySkin ? 0xFF0F172A
                : (lightSkin ? 0xFF0F172A : (pixelSkin ? px(0xFF0F172A) : 0xFFFFFFFF))));
        nameTv.setTypeface(Typeface.create(ronovaSkin ? "serif" : "sans-serif-medium", Typeface.NORMAL));
        nameTv.setSingleLine(true);
        nameTv.setMaxWidth(dp(240));
        nameTv.setEllipsize(TextUtils.TruncateAt.END);
        nameBox.addView(nameTv);
        TextView typeTv = new TextView(this);
        typeTv.setText(type);
        typeTv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11);
        typeTv.setTextColor(ronovaSkin ? 0xFFB9A9A5 : (candySkin ? 0xFF55657D
                : (lightSkin ? 0xFF55657D : (pixelSkin ? px(0xFF55657D) : 0xFF8A8A98))));
        nameBox.addView(typeTv);
        head.addView(nameBox, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f) {
            { leftMargin = dp(12); }
        });
        card.addView(head);

        // 分隔线
        card.addView(menuDivider());

        // AI 小组件固定 2×4，不给尺寸切换；其余磁贴仍显示小/中/宽
        if (!s.isAi()) {
            TextView sizeLabel = new TextView(this);
            sizeLabel.setText(s.isPicture() ? "版式" : "磁贴尺寸");
            sizeLabel.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11);
            sizeLabel.setTextColor(ronovaSkin ? 0xFFB9A9A5 : (candySkin ? 0xFF55657D
                    : (lightSkin ? 0xFF55657D : (pixelSkin ? px(0xFF55657D) : 0xFF7A7A88))));
            sizeLabel.setPadding(dp(18), dp(12), dp(18), dp(6));
            card.addView(sizeLabel);

            LinearLayout seg = new LinearLayout(this);
            seg.setOrientation(LinearLayout.HORIZONTAL);
            seg.setPadding(dp(16), 0, dp(16), dp(6));
            if (s.isPicture()) {
                addSeg(seg, "竖版 2×4", s.rowSpan == 4, () -> changePicSize(2));
                addSeg(seg, "横版 4×2", s.rowSpan == 2, () -> changePicSize(4));
            } else {
                addSeg(seg, "小", s.span == 1, () -> changeSize(1));
                addSeg(seg, "中", s.span == 2, () -> changeSize(2));
                addSeg(seg, "宽", s.span == 4, () -> changeSize(4));
            }
            card.addView(seg);
        }

        card.addView(menuDivider());

        // 操作列表
        if (s.isAi()) {
            addMenuRow(card, "✎", "开始对话", 0xFFE8E8EE, () -> {
                dismissTileMenu();
                if (tv.getAiView() != null) tv.getAiView().showChatInput();
            });
            addMenuRow(card, "✦", "AI 形象 · " + AiLive2DView.characterLabel(this), 0xFFE8E8EE,
                    () -> {
                        dismissTileMenu();
                        showAiCharacterPicker(tv);
                    });
            boolean voiceOn = AiVoice.isEnabled(this);
            String voiceName = AiLive2DView.CHAR_ELLEN.equals(AiLive2DView.character(this))
                    ? "艾莲声线" : "自然语气";
            addMenuRow(card, "♫", voiceOn ? "配音：开 · " + voiceName : "配音：关", 0xFFE8E8EE, () -> {
                dismissTileMenu();
                boolean next = !AiVoice.isEnabled(this);
                AiVoice.setEnabled(this, next);
                toast(next ? "配音已打开" : "配音已关闭");
                if (next && tv.getAiView() != null) tv.getAiView().speakVoiceSample();
            });
            addMenuRow(card, "✥", "拖动位置（松手保存）", 0xFFE8E8EE, () -> {
                dismissTileMenu();
                armAiDrag(tv);
            });
            addMenuRow(card, "⚙", "AI 接口设置（Base / Key / 模型）", 0xFFE8E8EE,
                    () -> AiLive2DView.showSettingsDialog(this, null));
            addMenuRow(card, "↺", "清空对话", 0xFFE8E8EE, () -> {
                dismissTileMenu();
                if (tv.getAiView() != null) tv.getAiView().clearHistory();
            });
            addMenuRow(card, "☺", "逗她一下（换表情 / 动作）", 0xFFE8E8EE, () -> {
                dismissTileMenu();
                if (tv.getAiView() != null) tv.getAiView().playRandomAction();
            });
        }
        if (s.isPicture()) {
            addMenuRow(card, "▣", "更换图片", 0xFFE8E8EE, () -> {
                picTargetId = id;
                pickPicture(REQ_PIC_EDIT);
            });
            addMenuRow(card, "▶", "更换视频（单个）", 0xFFE8E8EE, () -> {
                picTargetId = id;
                pickPicture(REQ_VIDEO_EDIT);
            });
        } else if (ai != null && !s.isVpn() && (tv == null || !tv.isCustomArt())) {
            // 该应用已有定制整块素材（满铺），图标样式对渲染没有影响；
            // 再给这一行只会让人点了没反应，所以直接不显示。
            addMenuRow(card, "◈", "图标样式 · 铺满/留边/符号/彩虹", 0xFFE8E8EE, this::cycleIconStyle);
        }
        if (s.isVpn()) {
            addMenuRow(card, "⏻", VpnManager.running ? "断开 VPN" : "连接 VPN", 0xFFE8E8EE, () -> {
                dismissTileMenu();
                if (VpnManager.running) {
                    VpnManager.stop(this);
                    toast("正在断开 VPN");
                    ui.postDelayed(this::refreshVpnTiles, 500);
                } else {
                    connectVpn();
                }
            });
            addMenuRow(card, "⇄", "更换代理节点", 0xFFE8E8EE, () -> {
                dismissTileMenu();
                showNodePicker();
            });
            addMenuRow(card, "⚙", "VPN 节点设置", 0xFFE8E8EE, () -> {
                dismissTileMenu();
                showVpnSettings(false);
            });
        }
        // 三个游戏磁贴：背面米游社战绩的关联 / 翻面 / 重绑入口
        int gameKind = ai == null ? GAME_NONE : gameKindOf(id, ai.label);
        boolean hasGameProvider = gameKind != GAME_NONE
                && findWidgetProvider(gameWidgetProvider(gameKind)) != null
                && canHostGameWidget(s);
        if (hasGameProvider) {
            if (s.hasBackWidget()) {
                addMenuRow(card, "◧", tv.isBackShown() ? "翻回游戏封面" : "翻到米游社战绩",
                        0xFFE8E8EE, () -> toggleGameWidgetBack(tv));
                addMenuRow(card, "↻", "重新关联米游社战绩", 0xFFE8E8EE,
                        () -> requestGameWidgetBack(s, true));
            } else {
                addMenuRow(card, "▦", "关联米游社战绩组件", 0xFFE8E8EE,
                        () -> requestGameWidgetBack(s, false));
            }
        }
        if (!s.isPicture() && !s.isWidget() && !s.isAi()) {
            addMenuRow(card, "◐", "更改背景色", 0xFFE8E8EE, () -> pickTileBg(specById(id)));
        }
        addMenuRow(card, s.locked ? "▣" : "▢", s.locked ? "解锁位置" : "锁定位置",
                0xFFE8E8EE, () -> toggleLock(id));
        // 没有进入编辑态也能从任意磁贴长按进入小组件管理页；米游社组件已改为跟随游戏磁贴背面
        addMenuRow(card, "▦", "添加/管理小组件", 0xFFE8E8EE, this::openWidgetSettings);
        if (!"more".equals(id)) {
            addMenuRow(card, "✕", "移出磁贴", 0xFFFF7A7A, this::removeSelected);
        }

        // 取消按钮
        card.addView(menuDivider());
        TextView cancel = new TextView(this);
        cancel.setText("取消");
        cancel.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
        cancel.setTextColor(ronovaSkin ? 0xFFB9A9A5 : (candySkin ? 0xFF55657D
                : (lightSkin ? 0xFF55657D : (pixelSkin ? px(0xFF55657D) : 0xFF9A9AA8))));
        cancel.setGravity(Gravity.CENTER);
        cancel.setPadding(dp(18), dp(13), dp(18), dp(13));
        cancel.setOnClickListener(v -> dismissTileMenu());
        card.addView(cancel);

        // 卡片居中
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ronovaSkin ? Math.min(dp(520), (int) (getResources().getDisplayMetrics().widthPixels * 0.68f)) : dp(280),
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        overlay.addView(card, lp);

        tileMenu = new PopupWindow(overlay,
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, true);
        tileMenu.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        tileMenu.setOnDismissListener(() -> {
            tileMenu = null;
            if (tileAi != null) tileAi.setMenuShowing(false);
        });
        tileMenu.showAtLocation(root, Gravity.CENTER, 0, 0);

        // 进入动效：轻微放大淡入
        card.setScaleX(0.92f); card.setScaleY(0.92f); card.setAlpha(0f);
        card.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(180)
                .setInterpolator(new DecelerateInterpolator(1.4f)).start();
    }

    private View menuDivider() {
        View v = new View(this);
        v.setBackgroundColor(ronovaSkin ? 0x55C8102E : (candySkin ? 0xFFE2E8F0
                : (lightSkin ? 0xFFE2E8F0 : (pixelSkin ? px(0xFFE2E8F0) : 0xFF2E2E38))));
        // 必须显式给高度，否则在 LinearLayout 里 WRAP_CONTENT 会被撑成 MATCH_PARENT
        v.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1))));
        return v;
    }

    /** 分段按钮（尺寸选择） */
    private void addSeg(LinearLayout row, String label, boolean active, Runnable action) {
        TextView t = new TextView(this);
        t.setText(label);
        t.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(6), dp(8), dp(6), dp(8));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(ronovaSkin ? 3 : 2));
        if (active) {
            bg.setColor(ACCENT);
            t.setTextColor(0xFFFFFFFF);
            t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        } else {
            bg.setColor(ronovaSkin ? 0xFF1A0D13 : (candySkin ? 0xFFEEF2F9 : 0xFF2C2C36));
            if (ronovaSkin) bg.setStroke(dp(1), 0x55C8102E);
            t.setTextColor(ronovaSkin ? 0xFFB9A9A5 : (candySkin ? 0xFF55657D : 0xFFB0B0BC));
        }
        t.setBackground(bg);
        t.setOnClickListener(v -> {
            dismissTileMenu();
            action.run();
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        if (row.getChildCount() > 0) lp.leftMargin = dp(6);
        row.addView(t, lp);
    }

    /** 操作列表项：左侧符号 + 文字 */
    private void addMenuRow(LinearLayout box, String glyph, String label, int color,
                            Runnable action) {
        // 浅色卡片上用深色文字；0xFFE8E8EE 是深色皮肤下的常规项颜色
        int fg = color == 0xFFE8E8EE && (lightSkin || pixelSkin || candySkin || ronovaSkin)
                ? (ronovaSkin ? 0xFFEADFD8 : (candySkin ? 0xFF0F172A : 0xFF243044)) : color;
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(18), dp(11), dp(18), dp(11));
        TextView g = new TextView(this);
        g.setText(glyph);
        g.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
        g.setTextColor(fg);
        g.setMinWidth(dp(20));
        row.addView(g);
        TextView t = new TextView(this);
        t.setText(label);
        t.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
        t.setTextColor(fg);
        row.addView(t, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f) {
            { leftMargin = dp(10); }
        });
        row.setBackground(menuRowBg());
        row.setOnClickListener(v -> {
            dismissTileMenu();
            action.run();
        });
        box.addView(row);
    }

    /** 列表项按压态背景 */
    private android.graphics.drawable.StateListDrawable menuRowBg() {
        android.graphics.drawable.StateListDrawable d =
                new android.graphics.drawable.StateListDrawable();
        GradientDrawable pressed = new GradientDrawable();
        pressed.setColor(candySkin ? 0xFFEEF2F9 : ((lightSkin || pixelSkin) ? 0xFFEDF1F7 : 0xFF30303C));
        d.addState(new int[]{android.R.attr.state_pressed}, pressed);
        GradientDrawable normal = new GradientDrawable();
        normal.setColor(0x00000000);
        d.addState(new int[]{}, normal);
        return d;
    }

    private void showAiCharacterPicker(TileView tv) {
        String[] names = {"大肥鱼", "艾莲 · 乔"};
        String[] ids = {AiLive2DView.CHAR_DAFEIYU, AiLive2DView.CHAR_ELLEN};
        int checked = AiLive2DView.CHAR_ELLEN.equals(AiLive2DView.character(this)) ? 1 : 0;
        new AlertDialog.Builder(this)
                .setTitle("AI 形象")
                .setSingleChoiceItems(names, checked, (d, which) -> {
                    d.dismiss();
                    if (tv != null && tv.getAiView() != null) {
                        tv.getAiView().reloadCharacter(ids[which]);
                    } else {
                        AiLive2DView.setCharacter(this, ids[which]);
                    }
                    toast("AI 形象 · " + names[which]);
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void dismissTileMenu() {
        if (tileMenu != null) {
            try { tileMenu.dismiss(); } catch (Exception ignored) { Logs.once("MainActivity.java:7180", ignored); }
            tileMenu = null;
            // 菜单里的操作先同步跑完（有的依赖 selectedTile），再把白框收掉。
            ui.postDelayed(this::clearSelection, 150);
        }
    }

    private void updateToolbar() {
        if (toolbar == null || editGlobalRow == null || editSelectionRow == null) return;
        TileSpec s = specOf(selectedTile);
        boolean has = s != null;
        editGlobalRow.setVisibility(has ? View.GONE : View.VISIBLE);
        editSelectionRow.setVisibility(has ? View.VISIBLE : View.GONE);

        if (!has) {
            editTitle.setText("编辑桌面");
            editSubtitle.setText("拖动磁贴调整位置 · 点选后改尺寸");
            return;
        }

        String name = "clock".equals(s.id) ? "时钟" : "battery".equals(s.id) ? "电量"
                : "more".equals(s.id) ? "更多" : s.isAi() ? "大肥鱼 AI"
                : s.isPicture() ? "图片"
                : s.isWidget() ? widgetLabel(s)
                : findApp(s.id) != null ? findApp(s.id).label : "磁贴";
        editTitle.setText("已选 · " + name);
        String kind = s.isAi() ? "AI 小组件"
                : s.isPicture() ? "图片磁贴" : s.isWidget() ? "第三方小组件"
                : s.isSystem() ? "系统磁贴" : "应用磁贴";
        editSubtitle.setText(s.span + " × " + s.rowSpan + " " + kind + " · 可拖动换位");

        boolean removable = has && !"more".equals(s.id);
        btnRemove.setVisibility(removable ? View.VISIBLE : View.GONE);
        sizeGroup.setVisibility(has && !"more".equals(s.id) && !s.isAi() ? View.VISIBLE : View.GONE);

        boolean appTile = has && !s.isSystem() && !s.isPicture() && !s.isWidget() && !s.isAi();
        btnIcon.setVisibility(appTile ? View.VISIBLE : View.GONE);
        if (appTile) {
            AppInfo ai = findApp(s.id);
            if (ai != null) btnIcon.setText("图标 · " + STYLE_NAME[styleOf(ai)]);
        }

        if (s.isPicture()) {
            // 图片磁贴：小/中/宽 变成 竖版/横版（中按钮隐藏），不显示「图标」按钮
            segSmall.setText("竖版");
            segWide.setText("横版");
            segMed.setVisibility(View.GONE);
            styleSeg(segSmall, s.span == 2 && s.rowSpan >= 3);
            styleSeg(segWide, s.span >= 4);
        } else {
            segSmall.setText("小");
            segMed.setText("中");
            segWide.setText("宽");
            segMed.setVisibility(View.VISIBLE);
            styleSeg(segSmall, s.span == 1);
            styleSeg(segMed, s.span == 2);
            styleSeg(segWide, s.span >= 4);
        }
    }

    private void styleSeg(TextView v, boolean on) {
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(6));
        if (on) {
            g.setColor(ACCENT);
            v.setTextColor(0xFFFFFFFF);
        } else {
            g.setColor(0x00000000);
            v.setTextColor(0xFFAAA6B1);
        }
        v.setBackground(g);
    }

    private void changeSize(int span) {
        TileSpec s = specOf(selectedTile);
        if (s == null || "more".equals(s.id) || s.isAi()) return;
        if (s.span == span) return;
        int nRowSpan = span >= 3 ? 2 : span;
        int nCol = Math.max(0, Math.min(COLS - span, s.col));
        int oldRow = s.row, oldCol = s.col, oldSpan = s.span, oldRowSpan = s.rowSpan;
        // 锁定保护：新尺寸会覆盖锁定磁贴就拒绝，别把它们挤走
        if (hitsLocked(specs, s.id, s.row, nCol, span, nRowSpan)) {
            toast("该位置有锁定的磁贴，无法改尺寸");
            return;
        }
        // 小盖大：新尺寸不能盖住更大的磁贴（改尺寸路径以前完全没查这个）
        if (coversBigger(specs, s.id, s.row, nCol, span, nRowSpan)) {
            toast("不能盖住更大的磁贴");
            return;
        }
        ArrayList<TileSpec> base = copyAll(specs);
        TileSpec d = null;
        for (TileSpec t : base) if (t.id.equals(s.id)) { d = t; break; }
        if (d == null) return;
        d.span = span;
        d.rowSpan = nRowSpan;
        d.col = nCol;
        // 放不下就拒绝：被压住的块必须能全部塞回旧矩形，否则宁可不动
        if (!canRehomeIntoRect(base, s.id, s.row, nCol, oldRow, oldCol, oldSpan, oldRowSpan)) {
            toast("这里放不下，换个位置");
            return;
        }
        // E3 改尺寸过渡：先记下所有磁贴此刻的视觉矩形（进入编辑态的 1s 抖动还在改平移，先停掉再量），
        // 重建后从旧矩形 FLIP 到新矩形，避免整屏直接跳变
        stopEditShake();
        HashMap<String, float[]> fromRects = captureVisualRects();
        s.span = span;
        s.rowSpan = nRowSpan;
        s.col = nCol;
        specs = resolveDrag(base, s.id, s.row, nCol, oldRow, oldCol, oldSpan, oldRowSpan, false);
        PinnedStore.save(this, specs);
        String id = s.id;
        rebuildBoardWithResizeFlip(fromRects, id);
    }

    /** 图片磁贴改尺寸：竖版 2×4 / 横版 4×2，保持各自的宽高比 */
    private void changePicSize(int span) {
        TileSpec s = specOf(selectedTile);
        if (s == null || !s.isPicture()) return;
        int rowSpan = (span == 4) ? 2 : 4;
        if (s.span == span && s.rowSpan == rowSpan) return;
        int nCol = Math.max(0, Math.min(COLS - span, s.col));
        int oldRow = s.row, oldCol = s.col, oldSpan = s.span, oldRowSpan = s.rowSpan;
        // 锁定保护：覆盖锁定磁贴就拒绝
        if (hitsLocked(specs, s.id, s.row, nCol, span, rowSpan)) {
            toast("该位置有锁定的磁贴，无法改尺寸");
            return;
        }
        if (coversBigger(specs, s.id, s.row, nCol, span, rowSpan)) {
            toast("不能盖住更大的磁贴");
            return;
        }
        ArrayList<TileSpec> base = copyAll(specs);
        TileSpec d = null;
        for (TileSpec t : base) if (t.id.equals(s.id)) { d = t; break; }
        if (d == null) return;
        d.span = span;
        d.rowSpan = rowSpan;
        d.col = nCol;
        if (!canRehomeIntoRect(base, s.id, s.row, nCol, oldRow, oldCol, oldSpan, oldRowSpan)) {
            toast("这里放不下，换个位置");
            return;
        }
        stopEditShake();
        HashMap<String, float[]> fromRects = captureVisualRects();
        s.span = span;
        s.rowSpan = rowSpan;
        s.col = nCol;
        specs = resolveDrag(base, s.id, s.row, nCol, oldRow, oldCol, oldSpan, oldRowSpan, false);
        PinnedStore.save(this, specs);
        String id = s.id;
        rebuildBoardWithResizeFlip(fromRects, id);
        toast(span == 4 ? "横版 4×2" : "竖版 2×4");
    }

    // ================= E3 改尺寸过渡（FLIP） =================
    // 方案「磁贴编辑方案.md §2.7」：改尺寸 200ms 过渡（scale + translate 到新 rect）。
    // 改尺寸必须走 buildBoard()：尺寸类（sizeClass）变了，整块素材 / 动画 WebP / 设计磁贴布局
    // 都要按新尺寸重新取，原 View 复用不了。所以用 FLIP：重建前拍下每块磁贴的「视觉矩形」，
    // 新板子布局完成、还没绘制的那一帧把它们摆回旧矩形，再用 180–220ms 减速滑到新矩形。
    // 只动 transform（scale / translation），动画期间不触发 requestLayout。

    /** 记下所有磁贴在 board 坐标系里的视觉矩形：{中心 cx, 中心 cy, 视觉宽, 视觉高}。
     *  必须把编辑态 0.94 缩放 / 未播完的位移算进去，动画首帧才能和旧画面对齐。 */
    private HashMap<String, float[]> captureVisualRects() {
        HashMap<String, float[]> out = new HashMap<>();
        for (int i = 0; i < board.getChildCount(); i++) {
            View c = board.getChildAt(i);
            if (c.getTag() == null) continue;
            int w = c.getWidth(), h = c.getHeight();
            if (w <= 0 || h <= 0) continue;
            out.put((String) c.getTag(), new float[]{
                    c.getLeft() + w * 0.5f + c.getTranslationX(),
                    c.getTop() + h * 0.5f + c.getTranslationY(),
                    w * c.getScaleX(), h * c.getScaleY()});
        }
        return out;
    }

    /** 改尺寸落地：重建整板（新尺寸的素材 / 动画 / 设计布局）并播放 FLIP 过渡 */
    private void rebuildBoardWithResizeFlip(HashMap<String, float[]> from, String id) {
        buildBoard();
        selectById(id);
        playResizeFlip(from, id);
    }

    /** 改尺寸 FLIP。board 布局回调在子 View 全部 layout 完、本帧绘制前触发，此时把每块磁贴：
     *  - 目标块：从旧视觉矩形（scale = 旧视觉宽高 / 新宽高，平移 = 旧中心 - 新中心）220ms 减速回到静止态；
     *  - 被挤开的邻居：先停在旧位，再延后 16ms 起步、180ms 纯平移滑到新位（依次让位）；
     *  - 原位没动的：重建丢了编辑态的 0.94 缩放，这里直接补回（不播动画）。
     *  静止缩放 rest：编辑态 0.94（与 setEditing 的磁贴错落缩放一致，重建后不会变大一圈），平时 1。 */
    private void playResizeFlip(HashMap<String, float[]> from, final String id) {
        final float rest = editing ? 0.94f : 1f;
        board.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override
            public void onLayoutChange(View v, int l, int t, int r, int b, int ol, int ot, int or, int ob) {
                board.removeOnLayoutChangeListener(this);
                int yieldIdx = 0;
                for (int i = 0; i < board.getChildCount(); i++) {
                    View c = board.getChildAt(i);
                    Object tag = c.getTag();
                    float[] o = tag == null ? null : from.get(tag);
                    if (o == null) continue;
                    int w = c.getWidth(), h = c.getHeight();
                    if (w <= 0 || h <= 0) continue;
                    c.animate().cancel();
                    c.setPivotX(w * 0.5f);
                    c.setPivotY(h * 0.5f);
                    float sx0 = o[2] / w, sy0 = o[3] / h;
                    float dx0 = o[0] - (c.getLeft() + w * 0.5f);
                    float dy0 = o[1] - (c.getTop() + h * 0.5f);
                    boolean resized = Math.abs(sx0 - rest) > 0.01f || Math.abs(sy0 - rest) > 0.01f;
                    boolean moved = Math.abs(dx0) > 0.5f || Math.abs(dy0) > 0.5f;
                    if (!resized && !moved) {
                        c.setScaleX(rest);
                        c.setScaleY(rest);
                        c.setTranslationX(0f);
                        c.setTranslationY(0f);
                        continue;
                    }
                    c.setScaleX(sx0);
                    c.setScaleY(sy0);
                    c.setTranslationX(dx0);
                    c.setTranslationY(dy0);
                    boolean target = tag.equals(id);
                    // 目标块先动（ease-out，DecelerateInterpolator 即减速曲线，非 linear）；
                    // 邻居错开 16ms 依次让位，错开上限 64ms，总时长不超过 244ms
                    c.animate().scaleX(rest).scaleY(rest).translationX(0f).translationY(0f)
                            .setDuration(target ? 220 : 180)
                            .setStartDelay(target ? 0 : Math.min(64L, 16L * (yieldIdx++)))
                            .setInterpolator(new DecelerateInterpolator(target ? 1.5f : 1.8f))
                            .start();
                }
            }
        });
    }

    /** 只更新磁贴的 (row,col,span,rowSpan) 布局参数，复用现有 View。
     *  拖动/互换/被挤开的邻居都用它，避免 buildBoard 整屏重建导致所有图标闪一下。 */
    private void reflowBoard(HashMap<String, int[]> before) {
        for (int i = 0; i < board.getChildCount(); i++) {
            View c = board.getChildAt(i);
            Object tag = c.getTag();
            if (tag == null) continue;
            TileSpec s = specById((String) tag);
            if (s == null) continue;
            ViewGroup.LayoutParams p = c.getLayoutParams();
            if (!(p instanceof TileBoard.LP)) continue;
            TileBoard.LP lp = (TileBoard.LP) p;
            lp.row = s.row;
            lp.col = s.col;
            lp.span = s.span;
            lp.rowSpan = s.rowSpan;
        }
        if (before != null) {
            // 布局完成后再按新位置计算位移差，从旧位置滑过去
            board.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
                @Override
                public void onLayoutChange(View v, int l, int t, int r, int b, int ol, int ot, int or, int ob) {
                    board.removeOnLayoutChangeListener(this);
                    animateFrom(before);
                }
            });
        }
        if (editing) applyEditVisuals();
        updateToolbar();
        board.requestLayout();
    }

    /** 版面没余地时，改大/拖动会把邻居顶到屏幕外——明说，别让人以为丢了 */
    private HashMap<String, int[]> capturePositions() {
        HashMap<String, int[]> out = new HashMap<>();
        for (int i = 0; i < board.getChildCount(); i++) {
            View c = board.getChildAt(i);
            if (c.getTag() == null) continue;
            out.put((String) c.getTag(), new int[]{
                    Math.round(c.getLeft() + c.getTranslationX()),
                    Math.round(c.getTop() + c.getTranslationY())});
        }
        return out;
    }

    private void animateFrom(HashMap<String, int[]> before) {
        for (int i = 0; i < board.getChildCount(); i++) {
            View c = board.getChildAt(i);
            Object tag = c.getTag();
            if (tag == null) continue;
            int[] old = before.get(tag);
            if (old == null) continue;
            float dx = old[0] - c.getLeft();
            float dy = old[1] - c.getTop();
            if (Math.abs(dx) < 1f && Math.abs(dy) < 1f) continue;
            c.setTranslationX(dx);
            c.setTranslationY(dy);
            c.animate().translationX(0).translationY(0).setDuration(180)
                    .setInterpolator(new DecelerateInterpolator(1.6f)).start();
        }
    }

    /**
     * 两块磁贴对调坐标。只允许同尺寸——2×2 塞不进 1×1 的格子，
     * 硬换必然压到周围三块，只能把它们挤到别处，那就违背"最小影响"了。
     */
    private void swapTiles(String aId, String bId) {
        if (aId == null || bId == null || aId.equals(bId)) return;
        TileSpec a = specById(aId);
        TileSpec b = specById(bId);
        if (a == null || b == null) return;
        if (a.locked || b.locked) {
            toast("锁定位置无法移动到此位置");
            return;
        }
        // 小块不能换到大块的格子上：否则大块会被挤到很远的空位（看起来像消失）
        if (a.span * a.rowSpan < b.span * b.rowSpan) {
            toast("不能盖住更大的磁贴");
            return;
        }
        if (a.span != b.span || a.rowSpan != b.rowSpan) {
            // 尺寸不同：大磁贴搬到小磁贴的格子，被它压住的几块小磁贴补进大磁贴腾出来的空位
            specs = resolveDrag(copyAll(specs), aId, b.row, b.col);
            PinnedStore.save(this, specs);
            HashMap<String, int[]> beforeB = capturePositions();
            clearSelection();
            reflowBoard(beforeB);
            toast("已移动到该位置");
            return;
        }

        int ar = a.row, ac = a.col;
        a.row = b.row;
        a.col = b.col;
        b.row = ar;
        b.col = ac;

        PinnedStore.save(this, specs);
        HashMap<String, int[]> before = capturePositions();
        clearSelection();
        reflowBoard(before);
        toast("已互换位置");
    }

    private void warnIfOverflow() {
        startScroll.post(() -> {
            // 用"屏幕可用高度"而不是当前可视高度：编辑态工具条会把可视区压矮 56dp，
            // 拿它来比会每次都判成溢出，误报
            int limit = availH > 0 ? availH : startScroll.getHeight();
            if (board.getHeight() > limit + dp(8)) {
                // 频率由统一 toast() 节流控制（同一消息 2.5s 内不重复）
                // 桌面可纵向滚动，不再提示“被挤到下面”
                // toast("有磁贴被挤到屏幕下方，向上滑动可查看");
            }
        });
    }

    private TileSpec specById(String id) {
        for (TileSpec t : specs) if (t.id.equals(id)) return t;
        return null;
    }

    private void toggleLock(String id) {
        TileSpec t = specById(id);
        if (t == null) return;
        t.locked = !t.locked;
        View v = childById(id);
        if (v instanceof TileView) ((TileView) v).setLocked(t.locked);
        PinnedStore.save(this, specs);
        toast(t.locked ? "已锁定位置" : "已解锁");
    }

    /** 目标区域是否压到锁定磁贴 */
    private boolean hitsLocked(ArrayList<TileSpec> list, String id,
                               int row, int col, int span, int rowSpan) {
        for (TileSpec t : list) {
            if (t.id.equals(id) || !t.locked) continue;
            if (col < t.col + t.span && t.col < col + span
                    && row < t.row + t.rowSpan && t.row < row + rowSpan) return true;
        }
        return false;
    }

    /** 落点是否压住了比自己大的磁贴。小盖大会把大块挤到很远的空位（看起来像消失），
     *  所以直接拒绝；大压小保持原有"大块搬走、小块填坑"逻辑。 */
    private boolean hitsBigger(ArrayList<TileSpec> list, String id, int row, int col) {
        TileSpec self = null;
        for (TileSpec t : list) if (t.id.equals(id)) { self = t; break; }
        if (self == null) return false;
        int myArea = self.span * self.rowSpan;
        int c0 = Math.max(0, Math.min(COLS - self.span, col));
        int r0 = Math.max(0, row);
        for (TileSpec t : list) {
            if (t.id.equals(id)) continue;
            if (t.span * t.rowSpan <= myArea) continue;   // 只看比自己大的
            if (c0 < t.col + t.span && t.col < c0 + self.span
                    && r0 < t.row + t.rowSpan && t.row < r0 + self.rowSpan) return true;
        }
        return false;
    }

    /** 改尺寸用：新矩形是否盖住「任一维度更大」的磁贴（面积相同但形状更大的也算） */
    private boolean coversBigger(ArrayList<TileSpec> list, String id, int row, int col,
            int span, int rowSpan) {
        int c0 = Math.max(0, Math.min(COLS - span, col));
        int r0 = Math.max(0, row);
        for (TileSpec t : list) {
            if (t.id.equals(id)) continue;
            if (t.span <= span && t.rowSpan <= rowSpan) continue;   // 两个维度都不更大
            if (c0 < t.col + t.span && t.col < c0 + span
                    && r0 < t.row + t.rowSpan && t.row < r0 + rowSpan) return true;
        }
        return false;
    }

    /**
     * 改尺寸用：新矩形压住的磁贴，必须能全部塞回「旧矩形」才允许改。
     * 与 cannotPlace 的区别：① 旧矩形显式传入（调用方已把坐标改成新值）；
     * ② 不允许「同尺寸对调」（改尺寸不是拖动，对调只会让两块重叠）。
     */
    private boolean canRehomeIntoRect(ArrayList<TileSpec> list, String id, int row, int col,
            int oldRow, int oldCol, int oldSpan, int oldRowSpan) {
        TileSpec self = null;
        for (TileSpec t : list) if (t.id.equals(id)) { self = t; break; }
        if (self == null) return true;
        int r0 = Math.max(0, row);
        int c0 = Math.max(0, Math.min(COLS - self.span, col));
        ArrayList<TileSpec> pushed = new ArrayList<>();
        for (TileSpec t : list) {
            if (t.id.equals(id)) continue;
            if (c0 < t.col + t.span && t.col < c0 + self.span
                    && r0 < t.row + t.rowSpan && t.row < r0 + self.rowSpan) pushed.add(t);
        }
        if (pushed.isEmpty()) return true;
        boolean[][] occ = new boolean[400][COLS];
        for (TileSpec t : list) {
            if (t.id.equals(id) || pushed.contains(t)) continue;
            markOcc(occ, t);
        }
        for (TileSpec t : pushed) {
            boolean ok = false;
            for (int r = oldRow; r < oldRow + oldRowSpan && !ok; r++) {
                for (int c = oldCol; c + t.span <= oldCol + oldSpan && !ok; c++) {
                    if (!fits(occ, r, c, t.span, t.rowSpan)) continue;
                    t.row = r;
                    t.col = c;
                    markOcc(occ, t);
                    ok = true;
                }
            }
            if (!ok) return false;
        }
        return true;
    }

    /** 落点是否「放不下」，放不下就拒绝放置而不是硬塞。
     *  允许两种情况：① 落点是空地；② 只压住一块同尺寸磁贴（对调）。
     *  其余（压住多块 / 尺寸不匹配）都要求被压的磁贴能全部塞回被拖块腾出的区域，
     *  塞不进就判定放不下——否则它们会被 nearestFree 丢到屏幕下方看不见。
     *  典型例：左右两块 2×4 竖版，中间只剩 2 列，4×2 横版放进去必然压住两块 → 拒绝。 */
    private boolean cannotPlace(ArrayList<TileSpec> list, String id, int row, int col) {
        TileSpec self = null;
        for (TileSpec t : list) if (t.id.equals(id)) { self = t; break; }
        if (self == null) return false;
        int r0 = Math.max(0, row);
        int c0 = Math.max(0, Math.min(COLS - self.span, col));

        ArrayList<TileSpec> pushed = new ArrayList<>();
        for (TileSpec t : list) {
            if (t.id.equals(id)) continue;
            if (c0 < t.col + t.span && t.col < c0 + self.span
                    && r0 < t.row + t.rowSpan && t.row < r0 + self.rowSpan) pushed.add(t);
        }
        if (pushed.isEmpty()) return false;                          // 空地，能放
        if (pushed.size() == 1) {
            TileSpec t = pushed.get(0);
            if (t.span == self.span && t.rowSpan == self.rowSpan) return false;  // 单块同尺寸对调
        }

        // 其余情况：被压住的每一块都必须能塞进被拖块腾出的矩形，否则算放不下
        boolean[][] occ = new boolean[400][COLS];
        for (TileSpec t : list) {
            if (t.id.equals(id) || pushed.contains(t)) continue;
            markOcc(occ, t);
        }
        for (TileSpec t : pushed) {
            boolean ok = false;
            for (int r = self.row; r < self.row + self.rowSpan && !ok; r++) {
                for (int c = self.col; c + t.span <= self.col + self.span && !ok; c++) {
                    if (!fits(occ, r, c, t.span, t.rowSpan)) continue;
                    for (int rr = r; rr < r + t.rowSpan; rr++)
                        for (int cc = c; cc < c + t.span; cc++) occ[rr][cc] = true;
                    ok = true;
                }
            }
            if (!ok) return true;    // 有块塞不回去 → 放不下
        }
        return false;
    }

    private void snapDragBack(View t) {
        if (t == null) return;
        t.animate().translationX(0).translationY(0).setDuration(180)
                .setInterpolator(new DecelerateInterpolator(1.6f)).start();
    }

    private void resetOthersToBase() {
        if (baseSpecs == null) return;
        for (TileSpec t : baseSpecs) {
            if (t.id.equals(dragId)) continue;
            View c = childById(t.id);
            if (c == null) continue;
            c.animate().translationX(0).translationY(0).setDuration(140).start();
        }
    }

    private void removeSelected() {
        TileSpec s = specOf(selectedTile);
        if (s == null) return;
        if ("more".equals(s.id)) {
            toast("「＋」不能移出");
            return;
        }
        releaseWidget(s);
        specs.remove(s);
        PinnedStore.save(this, specs);
        clearSelection();
        buildBoard();
        buildAppList(lastQuery);
        toast("已移出");
    }

    private void ensureDefaultBoard() {
        if (hasAppTiles(specs)) return;
        specs = generateDefaultSpecs(availH > 0 ? availH
                : getResources().getDisplayMetrics().heightPixels);
        ensureGameWidgetBacks(false);
        PinnedStore.save(this, specs);
        PinnedStore.saveDefault(this, specs);
        buildBoard();
    }

    private void saveCurrentAsDefault() {
        PinnedStore.saveDefault(this, specs);
        toast("已把当前布局设为默认");
    }

    private void doReset() {
        releaseWidgetsOf(specs);
        PinnedStore.clearAllCols(this);
        getSharedPreferences("yohaku_layout_state", MODE_PRIVATE)
                .edit().putBoolean("cleared", false).apply();
        specs = generateDefaultSpecs(availH > 0 ? availH
                : getResources().getDisplayMetrics().heightPixels);
        ensureGameWidgetBacks(false);
        PinnedStore.save(this, specs);
        clearSelection();
        buildBoard();
        buildAppList(lastQuery);
        toast("已恢复默认布局");
    }

    // ================= 命名布局：保存 / 加载 / 重命名 / 删除 =================

    private void showNameDialog(String title, String initial, String hint, String positive,
                                java.util.function.Consumer<String> onOk) {
        EditText et = new EditText(this);
        et.setText(initial);
        // 输入框只显示用户已经输入的内容，不预填任何默认名；光标放在末尾。
        et.setSelection(et.getText().length());
        et.setSingleLine(true);
        et.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
        et.setHint(hint);
        FrameLayout wrap = new FrameLayout(this);
        wrap.setPadding(dp(20), dp(6), dp(20), 0);
        wrap.addView(et, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle(title)
                .setView(wrap)
                .setPositiveButton(positive, null)
                .setNegativeButton("取消", null)
                .create();
        dlg.setOnShowListener(x -> dlg.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(v -> {
                    String name = et.getText().toString().trim();
                    if (name.isEmpty()) {
                        toast("名字不能为空");
                        return;
                    }
                    onOk.accept(name);
                    dlg.dismiss();
                }));
        dlg.show();
        et.postDelayed(() -> {
            et.requestFocus();
            android.view.inputmethod.InputMethodManager im =
                    (android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (im != null) im.showSoftInput(et, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
        }, 160);
    }

    private void promptSaveLayout() {
        ArrayList<String> names = PinnedStore.names(this);
        // 不要预填「布局 N」：否则用户直接输入会拼在默认名后面，
        // 保存出来的名字就不是用户写的名字。
        showNameDialog("保存当前布局", "", "给这套布局起个名字", "保存", name -> {
            boolean exists = names.contains(name);
            if (!PinnedStore.saveNamed(this, name, specs)) {
                toast("保存失败，请重试");
                return;
            }
            refreshSettings();
            toast(exists ? "已更新布局「" + name + "」" : "已保存布局「" + name + "」");
        });
    }

    private void showSavedLayoutMenu(String name) {
        new AlertDialog.Builder(this)
                .setTitle(name)
                .setItems(new String[]{"加载这份布局", "重命名", "删除"}, (d, w) -> {
                    if (w == 0) confirmLoadLayout(name);
                    else if (w == 1) promptRenameLayout(name);
                    else confirmDeleteLayout(name);
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void confirmLoadLayout(String name) {
        ArrayList<TileSpec> loaded = PinnedStore.loadNamed(this, name);
        if (loaded.isEmpty()) {
            toast("这份布局是空的或已损坏");
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("加载「" + name + "」？")
                .setMessage("当前桌面的排布会被替换，没保存的改动会丢失。")
                .setPositiveButton("加载", (d, w) -> {
                    // 不同列数存下来的布局要先按当前列数归一化，并把当前桌面的组件实例释放掉
                    fitSpecsToCols(loaded);
                    releaseWidgetsOf(specs);
                    specs = loaded;
                    sanitizeSpecs();
                    ensureGameWidgetBacks(false);
                    PinnedStore.save(this, specs);
                    getSharedPreferences("yohaku_layout_state", MODE_PRIVATE)
                            .edit().putBoolean("cleared", !hasAppTiles(specs)).apply();
                    clearSelection();
                    buildBoard();
                    buildAppList(lastQuery);
                    hideSettings();
                    toast("已加载布局「" + name + "」");
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void promptRenameLayout(String name) {
        // 重命名同样不预填原名：很多输入法会把光标放到点按位置或末尾，
        // 预填后直接输入就会拼成「新名+旧名」。这里让用户输入完整的新名字。
        showNameDialog("重命名布局", "", "当前：「" + name + "」，输入新名字", "确定", to -> {
            if (to.equals(name)) return;
            if (!PinnedStore.renameNamed(this, name, to)) {
                toast("已经有同名布局了");
                return;
            }
            refreshSettings();
            toast("已重命名为「" + to + "」");
        });
    }

    private void confirmDeleteLayout(String name) {
        new AlertDialog.Builder(this)
                .setTitle("删除「" + name + "」？")
                .setMessage("只会删除这份保存的布局，不影响当前桌面。")
                .setPositiveButton("删除", (d, w) -> {
                    PinnedStore.deleteNamed(this, name);
                    refreshSettings();
                    toast("已删除布局「" + name + "」");
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /** 清空磁贴：先确认，确认后只保留系统磁贴（时钟/电量/＋） */
    private void confirmClear() {
        new AlertDialog.Builder(this)
                .setTitle("清空磁贴")
                .setMessage("应用磁贴将全部移除，保留时钟、电量和「＋」。\n\n之后可在应用列表重新添加，或长按「重置」恢复默认布局。")
                .setPositiveButton("清空", (d, w) -> doClear())
                .setNegativeButton("取消", null)
                .show();
    }

    private void doClear() {
        ArrayList<TileSpec> keep = new ArrayList<>();
        for (TileSpec t : specs) if (t.isSystem()) keep.add(t);
        int removed = specs.size() - keep.size();
        if (removed == 0) {
            toast("桌面上没有应用磁贴");
            return;
        }
        releaseWidgetsOf(specs);
        specs = keep;
        PinnedStore.save(this, specs);
        getSharedPreferences("yohaku_layout_state", MODE_PRIVATE)
                .edit().putBoolean("cleared", true).apply();
        clearSelection();
        buildBoard();
        updateToolbar();
        toast("已清空 " + removed + " 个磁贴");
    }

    private boolean hasAppTiles(ArrayList<TileSpec> list) {
        // AI 小组件是首次启动自动补的，不能拿它当作「用户桌面已有布局」的证据。
        for (TileSpec t : list) if (!t.isSystem() && !t.isAi()) return true;
        return false;
    }

    /** 背景设置入口：先选桌面 / 全部应用页，再选各自的壁纸；两个槽位完全独立。 */
    private void showWallSettings() {
        String[] targets = {
                "桌面壁纸 · " + wallOptionName(wall, false),
                "全部应用页壁纸 · " + wallOptionName(appsWall, true)
        };
        new AlertDialog.Builder(this)
                .setTitle("背景设置 · 桌面 / 全部应用页可分别设置")
                .setItems(targets, (d, w) -> pickWallFor(w))
                .setNegativeButton("关闭", null)
                .show();
    }

    private String wallOptionName(int w, boolean apps) {
        switch (w) {
            case 0: return "墨";
            case 1: return "纸";
            case 2: return "色";
            case 3: return apps
                    ? (appsBgBitmap != null ? "相册图片" : "相册图片 · 未选择")
                    : (bgBitmap != null ? "相册图片" : "相册图片 · 未选择");
            case 4: return "系统壁纸";
            case 5: return "皮肤默认";
            default: return "皮肤默认";
        }
    }

    private String[] wallOptionLabels(int current) {
        return new String[]{
                (current == 3 ? "✓ " : "") + "从相册选择…",
                (current == 4 ? "✓ " : "") + "系统壁纸 · 跟随壁纸引擎",
                (current == 5 ? "✓ " : "") + "皮肤默认背景 · 还原当前皮肤"
        };
    }

    /** target: 0=桌面，1=全部应用页。只改目标槽位，不碰另一边。 */
    private void pickWallFor(final int target) {
        final int current = target == 1 ? appsWall : wall;
        new AlertDialog.Builder(this)
                .setTitle(target == 1 ? "全部应用页壁纸" : "桌面壁纸")
                .setItems(wallOptionLabels(current), (d, which) -> {
                    final int value = WALL_PICK_VALUES[which];
                    if (value == 3) {
                        bgPickTarget = target;
                        Intent i = new Intent(Intent.ACTION_GET_CONTENT);
                        i.setType("image/*");
                        i.addCategory(Intent.CATEGORY_OPENABLE);
                        startActivityForResult(
                                Intent.createChooser(i, "选择背景图片"), REQ_BG);
                        return;
                    }
                    if (target == 1) {
                        appsWall = value;
                        Settings.setAppsWall(this, appsWall);
                        applyAppsPaneBackground();
                        toast("全部应用页背景 · " + WALL_NAMES[appsWall]);
                    } else {
                        wall = value;
                        saveWall();
                        applyWall();
                        toast("桌面背景 · " + WALL_NAMES[wall]);
                    }
                    refreshSettings();
                })
                .show();
    }

    private void saveWall() {
        getSharedPreferences("yohaku_wall", MODE_PRIVATE).edit()
                .putInt("wall", wall).commit();
    }

    /** 解码到目标宽度以内，防止 4000px 原图占几十 MB 内存 */
    private Bitmap decodeScaled(Uri uri) {
        return decodeScaled(uri, 1600, false);
    }

    /** 壁纸专用：目标宽度 + RGB_565（无透明通道，内存减半） */
    private Bitmap decodeBg(Uri uri) {
        return decodeScaled(uri, 1600, true);
    }

    private Bitmap decodeScaled(Uri uri, int targetWidth, boolean rgb565) {
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeStream(
                    getContentResolver().openInputStream(uri), null, o);
            int sample = 1;
            while (o.outWidth / sample > targetWidth) sample *= 2;   // 结果宽 ≤ 目标（inSampleSize 是 2 的幂）
            BitmapFactory.Options o2 = new BitmapFactory.Options();
            o2.inSampleSize = sample;
            if (rgb565) o2.inPreferredConfig = Bitmap.Config.RGB_565;
            return BitmapFactory.decodeStream(
                    getContentResolver().openInputStream(uri), null, o2);
        } catch (Exception e) {
            return null;
        }
    }

    /** 背景图片副本存私有目录：选一次永久生效，不依赖相册文件和权限 */
    private void saveBg(Bitmap b) {
        try {
            java.io.FileOutputStream f = new java.io.FileOutputStream(
                    new java.io.File(getFilesDir(), "background.jpg"));
            b.compress(Bitmap.CompressFormat.JPEG, 88, f);
            f.close();
        } catch (Exception ignored) { Logs.once("MainActivity.java:8004", ignored); }
    }

    private void loadBg() {
        try {
            java.io.File f = new java.io.File(getFilesDir(), "background.jpg");
            if (!f.exists()) return;
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(f.getPath(), o);
            int sample = 1;
            while (o.outWidth / sample > 1600) sample *= 2;
            BitmapFactory.Options o2 = new BitmapFactory.Options();
            o2.inSampleSize = sample;
            o2.inPreferredConfig = Bitmap.Config.RGB_565;
            replaceBgBitmap(BitmapFactory.decodeFile(f.getPath(), o2));
        } catch (Exception ignored) { Logs.once("MainActivity.java:8021", ignored); }
    }

    /** 全部应用页独立背景图，和桌面 background.jpg 分开存，互不覆盖。 */
    private void saveAppsBg(Bitmap b) {
        try {
            java.io.FileOutputStream f = new java.io.FileOutputStream(
                    new java.io.File(getFilesDir(), "apps_background.jpg"));
            b.compress(Bitmap.CompressFormat.JPEG, 88, f);
            f.close();
        } catch (Exception ignored) { Logs.once("MainActivity.java:8032", ignored); }
    }

    private void loadAppsBg() {
        try {
            java.io.File f = new java.io.File(getFilesDir(), "apps_background.jpg");
            if (!f.exists()) return;
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(f.getPath(), o);
            int sample = 1;
            while (o.outWidth / sample > 1600) sample *= 2;
            BitmapFactory.Options o2 = new BitmapFactory.Options();
            o2.inSampleSize = sample;
            o2.inPreferredConfig = Bitmap.Config.RGB_565;
            replaceAppsBgBitmap(BitmapFactory.decodeFile(f.getPath(), o2));
        } catch (Exception ignored) { Logs.once("MainActivity.java:8049", ignored); }
    }

    /** 换全部应用页背景图：先把旧 Drawable 从 appPane 摘掉，再回收。 */
    private void replaceAppsBgBitmap(Bitmap b) {
        Bitmap old = appsBgBitmap;
        appsBgBitmap = b;
        if (appPane != null && (appPane.getBackground() instanceof android.graphics.drawable.BitmapDrawable
                || appPane.getBackground() instanceof CenterCropDrawable)) {
            appPane.setBackground(null);
        }
        if (old != null && old != b && !old.isRecycled()) {
            try { old.recycle(); } catch (Exception ignored) { Logs.once("MainActivity.java:8061", ignored); }
        }
    }

    /** 换壁纸：先把旧图从 ImageView 摘下来再回收，避免绘制已回收位图 */
    private void replaceBgBitmap(Bitmap b) {
        Bitmap old = bgBitmap;
        bgBitmap = b;
        if (old != null && old != b && !old.isRecycled()) {
            try { bgImage.setImageBitmap(null); } catch (Exception ignored) { Logs.once("MainActivity.java:8070", ignored); }
            try { old.recycle(); } catch (Exception ignored) { Logs.once("MainActivity.java:8071", ignored); }
        }
    }


    /** 像素皮肤背景：26dp 网格 + 深底（返回平铺 Drawable，供桌面底使用） */
    private Drawable pixelBackdrop() {
        float dens = getResources().getDisplayMetrics().density;
        int cell = Math.round(26 * dens);
        android.graphics.Bitmap bmp = android.graphics.Bitmap.createBitmap(cell, cell,
                android.graphics.Bitmap.Config.ARGB_8888);
        android.graphics.Canvas c = new android.graphics.Canvas(bmp);
        c.drawColor(0xFF0B0B16);
        android.graphics.Paint p = new android.graphics.Paint();
        p.setColor(0x552E2B52);
        p.setStrokeWidth(1);
        c.drawLine(0, 0, cell, 0, p);
        c.drawLine(0, 0, 0, cell, p);
        android.graphics.drawable.BitmapDrawable bd =
                new android.graphics.drawable.BitmapDrawable(getResources(), bmp);
        bd.setTileModeXY(android.graphics.Shader.TileMode.REPEAT,
                android.graphics.Shader.TileMode.REPEAT);
        return bd;
    }

    /** Ronova 素材按需解码并按类型缓存，避免每次重建都读 1MB+ 大图。 */
    private Bitmap ronovaAsset(String name, boolean rgb565) {
        if ("ronova-eyes-full.png".equals(name) && sRonovaEyes != null) return sRonovaEyes;
        if ("ronova-sleep.jpg".equals(name) && sRonovaSleep != null) return sRonovaSleep;
        if ("menu-bg.jpg".equals(name) && sRonovaMenuBg != null) return sRonovaMenuBg;
        Bitmap b = null;
        try (java.io.InputStream in = getAssets().open("ronova/" + name)) {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inPreferredConfig = rgb565 ? Bitmap.Config.RGB_565 : Bitmap.Config.ARGB_8888;
            b = BitmapFactory.decodeStream(in, null, o);
        } catch (Throwable ignored) { Logs.once("MainActivity.java:8106", ignored); }
        if ("ronova-eyes-full.png".equals(name)) sRonovaEyes = b;
        else if ("ronova-sleep.jpg".equals(name)) sRonovaSleep = b;
        else if ("menu-bg.jpg".equals(name)) sRonovaMenuBg = b;
        return b;
    }

    /** 窗口最底层：当前页面选了系统壁纸才透明，否则用皮肤基色兜底；桌面与全部应用页分开判断。 */
    private void applyWindowBackground() {
        try {
            View decor = getWindow().getDecorView();
            boolean sys = !zzzSkin && ((pane == PANE_APPS) ? appsWall == 4 : wall == 4);
            if (sys) {
                getWindow().setBackgroundDrawable(
                        new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
                decor.setBackgroundColor(Color.TRANSPARENT);
            } else {
                int c = skinBaseColor();
                getWindow().setBackgroundDrawable(
                        new android.graphics.drawable.ColorDrawable(c));
                decor.setBackgroundColor(c);
            }
            decor.invalidate();
        } catch (Throwable ignored) { Logs.once("MainActivity.java:8129", ignored); }
    }

    private int skinBaseColor() {
        return zzzSkin ? 0xFF000000 : (ronovaSkin ? 0xFF060407
                : (moonSkin ? 0xFF05091C : (candySkin ? 0xFFF5F7FB : (pixelSkin ? 0xFF0B0B16 : (lightSkin ? 0xFFF5F7FB : 0xFF000000)))));
    }

    private Drawable skinBackdrop() {
        if (ronovaSkin) return new RonovaBackdrop(this);
        if (moonSkin) return new android.graphics.drawable.ColorDrawable(0xFF05091C);
        if (candySkin) return new CandyBackdrop();
        if (pixelSkin) return pixelBackdrop();
        return new android.graphics.drawable.ColorDrawable(
                lightSkin ? 0xFFF5F7FB : 0xFF000000);
    }

    /** 应用页底是否偏亮：纸、浅色皮肤默认、浅色系统壁纸。 */
    private boolean appsLightSurface() {
        return appsWall == 1
                || ((appsWall == 4 || appsWall == 5) && (lightSkin || candySkin));
    }

    /** 全部应用页「皮肤默认」：保留各皮肤原本的应用页底，不跟桌面槽位走。 */
    private Drawable appsSkinBackdrop() {
        int base;
        Drawable top = null;
        if (ronovaSkin) {
            base = 0xFF060407;
            Bitmap sleep = ronovaAsset("ronova-sleep.jpg", true);
            if (sleep != null) top = new CenterCropDrawable(sleep);
        } else if (moonSkin) {
            // 星轨过境页整页自绘（底图 / 压暗 / 特效全在 MoonTrackView.onDraw 里）：
            // appPane 必须保持透明——切页「星落成拱 · 穿云版」前 1.5s 靠它透出下层桌面，
            // 由 MoonTrackView 的 intro 时间轴在云层里把新页底图淡入。
            return new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT);
        } else if (candySkin) {
            // 钴蓝秩序：全部应用页也使用同一套冷灰蓝点阵底，而不是一整块奶油色。
            return new CandyBackdrop();
        } else if (pixelSkin) {
            base = 0xFF0B0B16;
        } else if (lightSkin) {
            base = 0xFFF5F7FB;
        } else {
            base = Color.BLACK;
        }
        android.graphics.drawable.ColorDrawable baseD =
                new android.graphics.drawable.ColorDrawable(base);
        if (top == null) return baseD;
        // 皮肤底图下面永远垫一层实色：解锁/窗口重建时即使位图暂时不可用，
        // 也不会露出 root 的桌面底或系统壁纸。
        return new android.graphics.drawable.LayerDrawable(
                new Drawable[]{baseD, top});
    }

    /** 只负责全部应用页自己的背景；桌面由 applyWall() 独立管理。 */
    private void applyAppsPaneBackground() {
        if (appPane == null) return;
        if (zzzSkin) return;   // 新艾利都终端：原生全部应用页不参与绘制
        if (ronovaSkin && ronovaApps != null) {
            // 若娜瓦命之座页：跟随「全部应用页壁纸」——相册 / 系统 / 皮肤壁纸都能换，命之座视图只罩半透明暗纱；
            // 墨 / 纸 / 色 或未选图时仍用命之座自带深空底。
            if (appsTopScrim != null) appsTopScrim.setVisibility(View.GONE);
            if (appsWall == 3 && appsBgBitmap == null) loadAppsBg();
            if (appsWall == 3 && appsBgBitmap != null) {
                appPane.setBackground(new CenterCropDrawable(appsBgBitmap));
                ronovaApps.setBackdropBehind(true);
                if (pane == PANE_APPS) {
                    applyWall();
                    if (ronovaBase != null) ronovaBase.setVisibility(View.GONE);
                }
            } else if (appsWall == 4) {
                // 系统壁纸：让出窗口给系统壁纸（含壁纸引擎的动态壁纸）
                appPane.setBackgroundColor(Color.TRANSPARENT);
                ronovaApps.setBackdropBehind(true);
                if (pane == PANE_APPS) {
                    if (ronovaBase != null) ronovaBase.setVisibility(View.GONE);
                    root.setBackgroundColor(Color.TRANSPARENT);
                    applyWindowBackground();
                }
            } else if (appsWall == 5) {
                // 皮肤默认：若娜瓦皮肤壁纸（ronovaBase 绘制的 RonovaWallpaper）
                appPane.setBackgroundColor(Color.TRANSPARENT);
                ronovaApps.setBackdropBehind(true);
                if (pane == PANE_APPS) {
                    applyWall();
                    if (ronovaBase != null) ronovaBase.setVisibility(View.VISIBLE);
                }
            } else {
                appPane.setBackgroundColor(0xFF040307);
                ronovaApps.setBackdropBehind(false);
                if (pane == PANE_APPS) {
                    if (ronovaBase != null) ronovaBase.setVisibility(View.VISIBLE);
                    applyWall();
                }
            }
            setBarIconsDark(false);
            return;
        }
        boolean lightPalette = appsLightSurface();
        if (moonBase != null && pane == PANE_APPS) moonBase.setVisibility(View.GONE);
        if (lightPalette != appsPaletteLight) {
            appsPaletteLight = lightPalette;
            if (appList != null && appAdapter != null) {
                appAdapter = new AppAdapter();
                appList.setAdapter(appAdapter);
                if (!appItems.isEmpty()) buildAppList(lastQuery);
            }
        }
        if (appsWall == 3 && appsBgBitmap == null) loadAppsBg();
        if (appsTopScrim != null) {
            boolean darkTop = (appsWall == 1 || appsWall == 3 || appsWall == 4)
                    && !(lightSkin || candySkin);
            appsTopScrim.setVisibility(darkTop ? View.VISIBLE : View.GONE);
        }
        if (appsWall == 4) {
            // 系统壁纸：应用页用半透明压暗层保证白字可读；只有应用页可见时才让出 root/窗口。
            appPane.setBackgroundColor((lightSkin || candySkin) ? 0xB3FFF9F4 : 0xB3060407);
            if (pane == PANE_APPS) {
                if (ronovaBase != null) ronovaBase.setVisibility(View.GONE);
                root.setBackgroundColor(Color.TRANSPARENT);
                applyWindowBackground();
                setBarIconsDark(appsWall == 1 || (lightSkin || candySkin));
            }
            return;
        }
        // 非系统壁纸：root 回到桌面底（如果之前被系统壁纸让成透明），应用页自己再盖一层实底。
        if (pane == PANE_APPS) {
            if (ronovaBase != null && ronovaSkin && wall == 5) {
                ronovaBase.setVisibility(View.VISIBLE);
            }
            applyWall();
        }
        if (appsWall == 3 && appsBgBitmap != null) {
            appPane.setBackground(new CenterCropDrawable(appsBgBitmap));
        } else if (appsWall == 0) {
            appPane.setBackgroundColor(Color.BLACK);
        } else if (appsWall == 1) {
            appPane.setBackgroundColor(0xFFFFFFFF);
        } else if (appsWall == 2) {
            appPane.setBackgroundColor(ACCENT);
        } else {
            appPane.setBackground(appsSkinBackdrop());
        }
        if (pane == PANE_APPS) {
            setBarIconsDark(appsWall == 1
                    || (appsWall == 5 && (lightSkin || candySkin)));
        }
    }

    private void applyWall() {
        if (root == null) return;
        if (zzzSkin) {
            // 新艾利都终端：壁纸/底色设置一律不参与，窗口与根布局恒为纯黑，整屏交给 ZzzSkinView
            root.setBackgroundColor(0xFF000000);
            if (bgImage != null) bgImage.setVisibility(View.GONE);
            applyWindowBackground();
            setBarIconsDark(false);
            return;
        }
        applyWindowBackground();
        boolean img = wall == 3 && bgBitmap != null;
        boolean sysWall = wall == 4;
        if (bgImage != null) {
            if (img) {
                bgImage.setImageBitmap(bgBitmap);
                bgImage.setVisibility(View.VISIBLE);
            } else {
                bgImage.setVisibility(View.GONE);
            }
        }
        // 桌面壁纸：0墨 1纸 2色 3相册图片 4系统壁纸 5皮肤默认。
        // 全部应用页由 applyAppsPaneBackground() 单独处理，这里绝不碰 appPane。
        if (sysWall) {
            root.setBackgroundColor(Color.TRANSPARENT);
            if (ronovaBase != null) ronovaBase.setVisibility(View.GONE);
            if (moonBase != null) moonBase.setVisibility(View.GONE);
        } else if (img) {
            root.setBackgroundColor(Color.BLACK);
            if (ronovaBase != null) ronovaBase.setVisibility(View.GONE);
            if (moonBase != null) moonBase.setVisibility(View.GONE);
        } else {
            if (ronovaBase != null) {
                ronovaBase.setVisibility(ronovaSkin && wall == 5 ? View.VISIBLE : View.GONE);
            }
            if (moonBase != null) {
                moonBase.setVisibility(moonSkin && wall == 5 ? View.VISIBLE : View.GONE);
            }
            if (wall == 5) {
                // 月壁纸建一次就复用：每次进页都 new MoonWallpaper 会重解码大图 + 重烘
                // 1600×2560 底图（主线程 ~150ms），正是切页「卡一下」的元凶
                // 空月之歌桌面由 MoonDeskView 自绘月落夜景，不铺壁纸，root 底保持深靛实色即可
                if (!moonSkin) {
                    root.setBackground(skinBackdrop());
                }
            } else if (wall == 1) {
                root.setBackgroundColor(0xFFFFFFFF);
            } else if (wall == 2) {
                root.setBackgroundColor(ACCENT);
            } else {
                root.setBackgroundColor(Color.BLACK);
            }
        }
        // 纸（白）壁面下状态栏图标转深色，否则看不见；图片/系统壁纸保持白色图标。
        // 应用页可见时由 applyAppsPaneBackground 再按应用页壁纸覆盖。
        if (pane != PANE_APPS) {
            setBarIconsDark(wall == 1 || (wall == 5 && (lightSkin || candySkin)));
        }
        // 系统壁纸时让壁纸跟着磁贴页上下滚动做视差(静态壁纸才有意义，动态壁纸自行处理)
        if (sysWall) hookWallpaperScroll();
        // 应用页可见时 appPane 已经是不透明实底，不要再在下面每帧重画糖果渐变/粒子桌面底
        if (pane == PANE_APPS && appsBackdropSettled) applyAppsPageRootBackdrop();
    }

    /** 应用页不透明底色下，root 只需同色纯色兜底；系统壁纸（应用页半透明）时保持透明，不能盖掉壁纸。 */
    private void applyAppsPageRootBackdrop() {
        if (root == null || pane != PANE_APPS || !appsBackdropSettled) return;
        if (zzzSkin || ronovaSkin || moonSkin) return;
        if (appsWall == 4) return;
        int color;
        if (appsWall == 1) color = 0xFFFFFFFF;
        else if (appsWall == 2) color = ACCENT;
        else if (appsWall == 5) color = skinBaseColor();
        else color = Color.BLACK; // 0 墨 / 3 相册图片：appPane 自身不透明，root 只做同色兜底
        root.setBackgroundColor(color);
    }

    private void setBarIconsDark(boolean dark) {
        try {
            WindowInsetsController ic = getWindow().getInsetsController();
            if (ic != null) {
                int mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                        | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                ic.setSystemBarsAppearance(dark ? mask : 0, mask);
            }
        } catch (Exception ignored) { Logs.once("MainActivity.java:8351", ignored); }
    }
    private boolean wallOffsetHooked = false;

    private void hookWallpaperScroll() {
        if (wallOffsetHooked || startScroll == null) return;
        wallOffsetHooked = true;
        try {
            final android.app.WallpaperManager wm = android.app.WallpaperManager.getInstance(this);
            startScroll.getViewTreeObserver().addOnScrollChangedListener(() -> {
                if (wall != 4 || startScroll == null) return;
                try {
                    float range = Math.max(1f, startScroll.getChildAt(0) == null
                            ? 1f : startScroll.getChildAt(0).getHeight() - startScroll.getHeight());
                    float y = Math.min(1f, Math.max(0f, startScroll.getScrollY() / range));
                    wm.setWallpaperOffsets(getWindow().getDecorView().getWindowToken(), 0.5f, y);
                } catch (Exception ignored) { Logs.once("MainActivity.java:8368", ignored); }
            });
        } catch (Exception ignored) { Logs.once("MainActivity.java:8371", ignored); }
    }

    // ================= 图片磁贴 =================

    /** 从指定下标开始找第一张还存在的图片文件 */
    private Bitmap loadPic(TileSpec s, int startIdx) {
        if (s == null || s.pics.isEmpty()) return null;
        int n = s.pics.size();
        for (int k = 0; k < n; k++) {
            int i = (startIdx + k) % n;
            if (isVideoPath(s.pics.get(i))) continue;   // 视频走 MediaPlayer，不当图片解码
            java.io.File f = new java.io.File(s.pics.get(i));
            if (!f.exists()) continue;
            try {
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inJustDecodeBounds = true;
                BitmapFactory.decodeFile(f.getPath(), o);
                int sample = 1;
                // 磁贴最大 4×2 ≈ 1063px，降到 1200 宽以内足够
                while (o.outWidth / sample > 1200) sample *= 2;
                BitmapFactory.Options o2 = new BitmapFactory.Options();
                o2.inSampleSize = sample;
                Bitmap b = BitmapFactory.decodeFile(f.getPath(), o2);
                if (b != null) { picIndex.put(s.id, i); return b; }
            } catch (Exception ignored) { Logs.once("MainActivity.java:8397", ignored); }
        }
        return null;
    }

    private Bitmap firstAvailablePic(TileSpec s) {
        int idx = s != null && picIndex.containsKey(s.id) ? picIndex.get(s.id) : 0;
        return loadPic(s, idx);
    }

    /** 图片磁贴第一个存在的素材（图片或视频都算） */
    private String firstAvailableMedia(TileSpec s) {
        if (s == null) return null;
        for (String p : s.pics) {
            if (p == null) continue;
            if (new java.io.File(p).exists()) return p;
        }
        return null;
    }

    // ================= RONOVA 竖版视频磁贴 =================

    /** 把内置短片从 assets 拷到私有目录；已存在且长度与上次一致就不重复拷 */
    private String ensureRonovaVideoAsset() {
        try {
            java.io.File dst = new java.io.File(getFilesDir(), RONOVA_PIC_FILE);
            SharedPreferences st = getSharedPreferences("yohaku_layout_state", MODE_PRIVATE);
            long saved = st.getLong("ronova_pic_len", -1L);
            if (dst.exists() && dst.length() > 0 && dst.length() == saved) return dst.getAbsolutePath();
            // assets 里的 mp4 在 APK 中是 deflate 压缩的，openFd() 会抛异常，只能流式拷贝
            java.io.InputStream in = getAssets().open(RONOVA_PIC_ASSET);
            java.io.FileOutputStream out = new java.io.FileOutputStream(dst);
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            out.close();
            in.close();
            if (dst.length() <= 0) return null;
            st.edit().putLong("ronova_pic_len", dst.length()).apply();
            return dst.getAbsolutePath();
        } catch (Exception e) {
            Logs.w("YohakuPic", "ronova video asset 拷贝失败", e);
            return null;
        }
    }

    /**
     * RONOVA 皮肤下补一块竖版图片磁贴（2 列 × 4 行），默认循环播放内置短片。
     * 只在第一次进入 RONOVA 皮肤时补一次；用户删掉后不再复活。
     */
    private void seedRonovaVideoTile() {
        if (!ronovaSkin) return;
        String path = ensureRonovaVideoAsset();
        if (path == null) return;
        // 磁贴已在：只校正素材路径（换机恢复 / 清过私有目录时会指向不存在的文件）
        for (TileSpec t : specs) {
            if (!RONOVA_PIC_ID.equals(t.id)) continue;
            if (firstAvailableMedia(t) == null) {
                t.pics.clear();
                t.pics.add(path);
                PinnedStore.save(this, specs);
            }
            return;
        }
        SharedPreferences st = getSharedPreferences("yohaku_layout_state", MODE_PRIVATE);
        if (st.getBoolean("ronova_pic_seeded", false)) return;
        int[] slot = findFreeSlot(specs, 2, 4, COLS);
        TileSpec s = new TileSpec(RONOVA_PIC_ID, 2, 4, slot[0], slot[1]);
        s.pics.add(path);
        specs.add(s);
        PinnedStore.save(this, specs);
        st.edit().putBoolean("ronova_pic_seeded", true).apply();
    }

    /** 找一块能放下 span×rowSpan 的空位；整张桌面都放不下就落到底部新起一行 */
    private int[] findFreeSlot(ArrayList<TileSpec> list, int span, int rowSpan, int cols) {
        int maxRow = 0;
        for (TileSpec t : list) maxRow = Math.max(maxRow, t.row + t.rowSpan);
        for (int r = 0; r <= maxRow; r++) {
            for (int c = 0; c + span <= cols; c++) {
                boolean hit = false;
                for (TileSpec t : list) {
                    if (c < t.col + t.span && t.col < c + span
                            && r < t.row + t.rowSpan && t.row < r + rowSpan) {
                        hit = true;
                        break;
                    }
                }
                if (!hit) return new int[]{r, c};
            }
        }
        return new int[]{maxRow, 0};
    }

    /** 把相册选中的图片存私有目录，返回绝对路径 */
    private String savePic(Uri uri) {
        Bitmap b = decodeScaled(uri);
        if (b == null) return null;
        String name = "pic_" + System.currentTimeMillis() + ".jpg";
        try {
            java.io.FileOutputStream f = new java.io.FileOutputStream(
                    new java.io.File(getFilesDir(), name));
            boolean ok = b.compress(Bitmap.CompressFormat.JPEG, 88, f);
            f.close();
            return ok ? new java.io.File(getFilesDir(), name).getAbsolutePath() : null;
        } catch (Exception e) {
            return null;
        }
    }

    /** 5 秒轮播：只翻桌面态的图片磁贴，编辑态/非桌面/省电暂停，随机换成另一张 */
    private void startPicRotate() {
        ui.removeCallbacks(picRotate);
        ui.postDelayed(picRotate, powerSaveActive ? 30000 : PIC_INTERVAL);
    }

    private final Runnable picRotate = new Runnable() {
        @Override public void run() {
            if (pane == PANE_START && !editing && !powerSaveActive) {
                for (TileSpec s : specs) {
                    if (!s.isPicture()) continue;
                    if (s.pics.size() < 2) continue;   // 单图磁贴不轮播，避免出现未选中的示例图
                    View v = childById(s.id);
                    if (!(v instanceof TileView)) continue;
                    TileView tv = (TileView) v;
                    if (tv.isVideo()) continue;   // 视频磁贴自己循环播放，不参与 5 秒轮播
                    int cur = picIndex.containsKey(s.id) ? picIndex.get(s.id) : 0;
                    int next = cur;
                    do { next = (int) (Math.random() * s.pics.size()); } while (next == cur);
                    Bitmap bmp = loadPic(s, next);
                    if (bmp != null) {
                        // 5 种图片切换过渡随机选一个
                        int fx = new java.util.Random().nextInt(5);
                        tv.transitionTo(bmp, fx);
                    }
                }
            }
            ui.postDelayed(this, powerSaveActive ? 30000 : PIC_INTERVAL);
        }
    };

    private void buildSettingsView() {
        settingsPane.removeAllViews();
        settingsPane.setBackgroundColor(ronovaSkin ? 0xFF060407 : (moonSkin ? 0xFF05091C : (candySkin ? 0xFFF5F7FB
                : (lightSkin ? 0xFFF5F7FB : (pixelSkin ? px(0xFFF5F7FB) : 0xFF070709)))));
        settingsPane.setPadding(0, 0, 0, 0);

        SettingsBackdrop backdrop = new SettingsBackdrop(this);
        settingsPane.addView(backdrop, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        settingsScroll = new ScrollView(this);
        settingsScroll.setVerticalScrollBarEnabled(false);
        settingsScroll.setClipToPadding(true);
        settingsScroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        settingsScroll.setPadding(0, ronovaSkin ? 0 : realTop + dp(SETTINGS_BAR_H), 0,
                Math.max(insetBottom, insetIme) + dp(24));

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(ronovaSkin ? 0 : dp(18), dp(2), ronovaSkin ? 0 : dp(18), dp(40));
        settingsScroll.addView(content, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        settingsPane.addView(settingsScroll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        settingsAppBar = buildSettingsAppBar();
        settingsPane.addView(settingsAppBar, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Ronova：贴顶时保留眼部 Hero，向下滚后顶栏转实心，避免祷词/分组标题透出来叠字。
        if (ronovaSkin) {
            final GradientDrawable topBg = new GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{0xF2060407, 0x00060407});
            final GradientDrawable solidBg = new GradientDrawable();
            solidBg.setColor(0xFF060407);
            settingsAppBar.setBackground(topBg);
            settingsScroll.getViewTreeObserver().addOnScrollChangedListener(() -> {
                boolean solid = settingsScroll.getScrollY() > dp(4);
                settingsAppBar.setBackground(solid ? solidBg : topBg);
            });
            settingsScroll.post(() -> settingsAppBar.setBackground(
                    settingsScroll.getScrollY() > dp(4) ? solidBg : topBg));
        }

        // ---- Hero：Ronova 用满幅眼部图；其余皮肤保留原文字 Hero ----
        if (ronovaSkin) {
            content.addView(buildRonovaSettingsHero(), new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        if (!ronovaSkin) {
        LinearLayout hero = new LinearLayout(this);
        hero.setOrientation(LinearLayout.VERTICAL);
        hero.setPadding(dp(2), dp(16), dp(2), dp(10));

        LinearLayout eyebrow = new LinearLayout(this);
        eyebrow.setOrientation(LinearLayout.HORIZONTAL);
        eyebrow.setGravity(Gravity.CENTER_VERTICAL);
        TextView eyebrowText = new TextView(this);
        eyebrowText.setText("个性化");
        eyebrowText.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 9);
        eyebrowText.setTextColor(candySkin ? 0xFF55657D
                : (lightSkin ? 0xFF65758B : 0xFFB5B1BD));
        eyebrowText.setLetterSpacing(0.22f);
        eyebrow.addView(eyebrowText);
        View eyebrowRule = new View(this);
        GradientDrawable eyebrowRuleBg = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{candySkin ? 0x332457F5 : (lightSkin ? 0x332457F5 : (pixelSkin ? px(0x332457F5) : 0x48FFFFFF)), 0x00FFFFFF});
        eyebrowRule.setBackground(eyebrowRuleBg);
        LinearLayout.LayoutParams erLp = new LinearLayout.LayoutParams(dp(31), dp(1));
        erLp.leftMargin = dp(8);
        eyebrow.addView(eyebrowRule, erLp);
        hero.addView(eyebrow);

        TextView heroTitle = new TextView(this);
        heroTitle.setText("桌面，由你定义。");
        heroTitle.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 30);
        heroTitle.setTextColor(candySkin ? 0xFF0F172A
                : (lightSkin ? 0xFF0F172A : 0xFFF1EFF4));
        heroTitle.setTypeface(Typeface.create(candySkin ? "sans-serif-medium" : "serif", Typeface.NORMAL));
        heroTitle.setIncludeFontPadding(false);
        heroTitle.setLineSpacing(dp(2), 1f);
        heroTitle.setPadding(0, dp(9), 0, dp(7));
        hero.addView(heroTitle);

        TextView heroSub = new TextView(this);
        heroSub.setText("外观、磁贴、布局与系统权限。每一项都在行内直接显示当前状态。");
        heroSub.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11);
        heroSub.setTextColor(candySkin ? 0xFF55657D
                : (lightSkin ? 0xFF55657D : 0xFF898691));
        heroSub.setLineSpacing(dp(4), 1f);
        hero.addView(heroSub);

        LinearLayout stats = new LinearLayout(this);
        stats.setOrientation(LinearLayout.HORIZONTAL);
        stats.setPadding(0, dp(13), 0, dp(2));
        stats.addView(settingsStat(specs.size() + " 块磁贴"));
        stats.addView(settingsStat(allApps.size() + " 个应用"), statLp());
        stats.addView(settingsStat(PinnedStore.names(this).size() + " 套布局"), statLp());
        hero.addView(stats);
        content.addView(hero, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }

        // Ronova 的分组/卡片需要左右留白，但 Hero 必须通栏，所以单独套一层 body
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(18), dp(2), dp(18), dp(0));
        if (ronovaSkin) content.addView(body, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout host = ronovaSkin ? body : content;

        // ---- 外观 ----
        addSettingsSection(host, "外观");
        LinearLayout appearance = addSettingsCard(host);
        addSettingsRow(appearance, GlyphView.GRID, "便当格重排",
                "把现有磁贴重排成大块优先的便当格（可撤销：恢复默认布局）",
                settingsChip("重排", false, false), false, false, () -> {
                    new AlertDialog.Builder(this)
                            .setTitle("重排成便当格？")
                            .setMessage("只改位置和排列顺序，不动磁贴尺寸、图片和小组件。")
                            .setNegativeButton("取消", null)
                            .setPositiveButton("重排", (d, w) -> applyCandyBento())
                            .show();
                });
        addSettingsRow(appearance, GlyphView.PALETTE, "皮肤",
                skinName() + " · 切换只改外观，布局与素材不变", settingsChip("切换", false, false),
                false, false, () -> pickSkin());
        addSettingsRow(appearance, GlyphView.IMAGE, "背景",
                moonSkin ? "月落夜景 · 空月之歌专属（固定，不随壁纸切换）"
                        : "桌面 " + wallOptionName(wall, false)
                        + " · 全部应用页 " + wallOptionName(appsWall, true) + " · 点击分别设置",
                moonSkin ? settingsChip("专属", false, false) : new SwatchStrip(this, wall),
                !moonSkin, false, moonSkin ? null : (Runnable) () -> showWallSettings());
        addSettingsRow(appearance, GlyphView.PALETTE, "强调色",
                ronovaSkin ? "赤红 #C8102E · 金 #E8B44A · 皮肤固定"
                        : (moonSkin ? "冰蓝 #7FB8F0 · 月银 #EAF3FF · 皮肤固定"
                        : accentName() + " · 按钮、分组与选中态"),
                ronovaSkin ? ronovaDotStrip(0xFFC8102E, 0xFFE8B44A, 0xFFEADFD8, 0xFF5FAF97)
                        : (moonSkin ? ronovaDotStrip(0xFF7FB8F0, 0xFFEAF3FF, 0xFF9FC3EE, 0xFFFFE8B0)
                        : new AccentDots(this, ACCENT)),
                true, false, (ronovaSkin || moonSkin) ? null : (Runnable) () -> pickAccent());
        addSettingsRow(appearance, GlyphView.GRID, "图标样式",
                "逐磁贴自动适配 · 可恢复", settingsChip("恢复", false, false),
                false, false, () -> resetIconStyles());
        addSettingsRow(appearance, GlyphView.FLOW, "页面过渡",
                ronovaSkin ? "星垣启幕 · 七元素星轨 · 若娜瓦专属"
                        : (moonSkin ? "星落成拱 · 穿云版 · 空月之歌专属"
                        : pageFxName() + " · 应用与设置页共用"),
                settingsChip(ronovaSkin ? "专属" : (moonSkin ? "专属" : pageFxName()), false, false),
                false, false, (ronovaSkin || moonSkin) ? null : (Runnable) () -> pickPageFx());

        // ---- 磁贴 ----
        addSettingsSection(host, "磁贴");
        LinearLayout tiles = addSettingsCard(host);
        addSwitchRow(tiles, GlyphView.FLIP, "自动翻面",
                autoFlipOn ? "每 " + flipLabel() + " 自动翻一块磁贴 · 编辑态暂停" : "已关闭 · 磁贴保持正面",
                autoFlipOn, on -> {
                    autoFlipOn = on;
                    Settings.setBool(this, Settings.K_AUTO_FLIP, on);
                    if (!on && flippedTile != null) {
                        flippedTile.setFlipped(false);
                        flippedTile = null;
                    }
                    refreshSettings();
                });
        addSwitchRow(tiles, GlyphView.BELL, "微信未读翻面",
                wechatFlipOn ? "有新消息时翻到消息面 9 秒 · 不受随机翻面影响"
                        : "已关闭 · 只保留正面未读角标",
                wechatFlipOn, on -> {
                    wechatFlipOn = on;
                    Settings.setBool(this, Settings.K_WECHAT_UNREAD_FLIP, on);
                    if (!on) clearWechatBack(true);
                    else {
                        View wv = childById(MediaSessionWatcher.WECHAT_PKG);
                        if (wv instanceof TileView) maybeFlipWechatForUnread((TileView) wv);
                    }
                    refreshSettings();
                });
        addSwitchRow(tiles, GlyphView.BOX, "购物物流翻面",
                shippingFlipOn ? "常见购物 / 商城 App 的磁贴背面显示最新物流通知"
                        : "已关闭 · 购物磁贴背面只显示应用信息",
                shippingFlipOn, on -> {
                    shippingFlipOn = on;
                    Settings.setBool(this, Settings.K_SHOPPING_SHIPPING, on);
                    if (!on) clearShippingBacks();
                    refreshSettings();
                });
        addSettingsRow(tiles, GlyphView.CLOCK, "翻面间隔",
                "仅自动翻面开启时生效", settingsChip(flipLabel(), false, false),
                false, false, () -> pickFlipInterval());
        addSwitchRow(tiles, GlyphView.PLAY, "磁贴动画",
                animOn ? "WebP / GIF 自动播放" : "已关闭 · 只显示首帧",
                animOn, on -> {
                    animOn = on;
                    Settings.setBool(this, Settings.K_ANIM, on);
                    updateAnimPlayback();
                    refreshSettings();
                });
        addSwitchRow(tiles, GlyphView.FILM, "视频磁贴自动播放",
                videoAutoplayOn ? "回到桌面自动播放 · 可能触发系统提示"
                        : "已关闭 · 点一下磁贴才播，避免系统提示",
                videoAutoplayOn, on -> {
                    videoAutoplayOn = on;
                    Settings.setBool(this, Settings.K_VIDEO_AUTOPLAY, on);
                    updateAnimPlayback();
                    refreshSettings();
                });
        addSwitchRow(tiles, GlyphView.SPARK, "闲置特效",
                idleFxOn ? "方块爆散 / 碎块波浪 · 15 秒一次" : "已关闭",
                idleFxOn, on -> {
                    idleFxOn = on;
                    Settings.setBool(this, Settings.K_IDLE_FX, on);
                    if (fxManager != null) {
                        if (on && !powerSaveActive) {
                            fxManager.start();
                            fxManager.setActive(pane == PANE_START && !editing && !settingsOpen);
                        } else {
                            fxManager.stop();
                            fxManager.setActive(false);
                        }
                    }
                    refreshSettings();
                });

        addSettingsSection(host, "磁贴操作");
        LinearLayout tileOps = addSettingsCard(host);
        addSettingsRow(tileOps, GlyphView.LOCK, "全部锁定",
                "锁定后拖拽 / 改尺寸都不会挪走", settingsChip("锁定", false, false),
                false, false, () -> lockAll(true));
        addSettingsRow(tileOps, GlyphView.UNLOCK, "全部解锁",
                "解除所有磁贴的位置锁", settingsChip("解锁", false, false),
                false, false, () -> lockAll(false));

        // ---- 布局 ----
        addSettingsSection(host, "布局");
        LinearLayout layoutCard = addSettingsCard(host);
        addSettingsRow(layoutCard, GlyphView.SAVE, "保存当前布局",
                "给现在的磁贴位置起一个名字", settingsChip("保存", true, false),
                true, false, () -> promptSaveLayout());
        String[] savedNames = PinnedStore.names(this).toArray(new String[0]);
        if (savedNames.length == 0) {
            addSettingsRow(layoutCard, GlyphView.LAYERS, "还没有保存的布局",
                    "先保存当前桌面，之后可随时切回", null,
                    false, false, null);
        } else {
            for (String name : savedNames) {
                addSettingsRow(layoutCard, GlyphView.LAYERS, name,
                        "点按加载 · 重命名 · 删除", settingsChip("载入", false, false),
                        false, false, () -> showSavedLayoutMenu(name));
            }
        }
        addSettingsRow(layoutCard, GlyphView.HOME, "把当前布局设为默认",
                "引导结束与恢复默认都使用这套排布", settingsChip("设为默认", false, false),
                false, false, () -> saveCurrentAsDefault());
        addSettingsRow(layoutCard, GlyphView.EYE, "预览初始桌面",
                "不改动当前桌面，只看默认排布", settingsChip("预览", false, false),
                false, false, () -> {
                    hideSettings();
                    showDefaultPreview();
                });
        addSettingsRow(layoutCard, GlyphView.RESET, "恢复默认布局",
                "按默认重排全部磁贴", settingsChip("重置", false, false),
                false, false, () -> doReset());
        addSettingsRow(layoutCard, GlyphView.BROOM, "清空桌面",
                "只保留时钟、电量等系统磁贴", settingsChip("清空", false, true),
                false, true, () -> confirmClear());

        // ---- 交互 ----
        addSettingsSection(host, "交互");
        LinearLayout interaction = addSettingsCard(host);
        addSwitchRow(interaction, GlyphView.WAVE, "振动反馈",
                hapticOn ? "长按 / 拖拽有触感" : "已关闭",
                hapticOn, on -> {
                    hapticOn = on;
                    Settings.setBool(this, Settings.K_HAPTIC, on);
                    refreshSettings();
                });
        addSwitchRow(interaction, GlyphView.PINCH, "双指捏合进编辑",
                pinchEditOn ? "桌面捏合收拢进入编辑模式" : "已关闭",
                pinchEditOn, on -> {
                    pinchEditOn = on;
                    Settings.setBool(this, Settings.K_PINCH_EDIT, on);
                    refreshSettings();
                });

        // ---- 系统与权限 ----
        addSettingsSection(host, "系统与权限");
        LinearLayout system = addSettingsCard(host);
        boolean sysPowerSave = isSystemPowerSaveMode();
        addSwitchRow(system, GlyphView.BATTERY, "跟随系统省电",
                followSystemPowerSave
                        ? (sysPowerSave ? "系统省电中 · 动画、翻面与轮询已暂停"
                                : "系统省电开启时自动暂停动画与轮询")
                        : "已关闭 · 桌面保持完整动画和刷新",
                followSystemPowerSave, on -> {
                    followSystemPowerSave = on;
                    Settings.setBool(this, Settings.K_FOLLOW_SYSTEM_POWER_SAVE, on);
                    refreshPowerSaveState();
                    refreshSettings();
                });
        String refreshSub = refresh60On
                ? "余白窗口优先 60Hz · 切到其它应用自动释放"
                : "把余白桌面的显示模式降到 60Hz · 更省电";
        addSwitchRow(system, GlyphView.BATTERY, "60Hz 省电刷新",
                refreshSub, refresh60On, this::setRefresh60);
        // 余白投送：电脑端（机场流量管家·手机互通）拖照片/文件到屏幕边缘，松手后这里弹预览
        final boolean dropOn = DropFlash.enabled(this);
        final boolean dropOverlay = DropFlash.canOverlay(this);
        String dropSub = !dropOn
                ? "已关闭 · 电脑拖到屏幕边缘不会弹窗"
                : (dropOverlay ? "无边框小窗贴边微浮 · 自动存下载目录（点开编辑 / 左右滑关闭 / 长按拖进微信、QQ 输入框）"
                        : "还差「显示在其他应用上层」权限 · 点右侧去开启");
        addSwitchRow(system, GlyphView.SPARK, "余白投送 · 悬浮窗接收",
                dropSub, dropOn, on -> {
                    DropFlash.setEnabled(this, on);
                    if (on && !DropFlash.canOverlay(this)) DropFlash.openOverlaySettings(this);
                    refreshSettings();
                });
        if (dropOn && !dropOverlay) {
            addSettingsRow(system, GlyphView.SHIELD, "投送悬浮窗权限",
                    "允许余白显示在其他应用上层 · 其它 App / 游戏里也能弹",
                    settingsChip("去开启", false, false), false, false,
                    () -> DropFlash.openOverlaySettings(this));
        }
        // 后台防杀保活：投送开着时由 DropGuardService 前台服务看家（START_STICKY 被杀自动拉起并续跑投送）；
        // 这里管系统的「电池优化白名单」——没加白名单的话熄屏 / Doze 会冻结网络，前台服务也收不到图。
        if (dropOn) {
            final boolean guardExempt = DropGuardService.isBatteryExempt(this);
            addSettingsRow(system, GlyphView.SHIELD, "后台防杀保活",
                    guardExempt
                            ? "在线守护中 · 已加入电池优化白名单，熄屏 / 切到游戏也持续接收投送"
                            : "在线守护中 · 未加入电池优化白名单，熄屏后可能被系统冻结断投送，点右侧去允许",
                    settingsChip(guardExempt ? "已加入" : "去允许", !guardExempt, false),
                    false, false, () -> DropGuardService.openBatterySettings(this));
            // 多设备共享文件夹（0.3.212）：电脑 / 手机 / 平板所有投送文件看同一份列表，任意终端可管理
            addSettingsRow(system, GlyphView.BOX, "共享文件夹",
                    "电脑 / 手机 / 平板共用 · 缩略图、打开、删除；支持发送到电脑与附近互传（LocalSend 兼容）",
                    settingsChip("管理", false, false), false, false,
                    () -> startActivity(new Intent(MainActivity.this, DropLibraryActivity.class)));
            final boolean lsPinOn = LocalSend.hasPin(this);
            addSettingsRow(system, GlyphView.SHIELD, "附近互传 PIN",
                    lsPinOn ? "已设置 PIN · 附近设备发文件到余白时需要输入该 PIN"
                            : "未设置 · 同一 Wi-Fi 下的附近设备首次确认后即可发送",
                    settingsChip(lsPinOn ? "修改" : "设置", !lsPinOn, false), false, false,
                    () -> showLocalSendPinDialog());
        }
        boolean notified = MediaSessionWatcher.authorized(this);
        addSettingsRow(system, GlyphView.BELL, "通知使用权",
                notified ? "磁贴显示播放信息 / 购物物流" : "未开启 · 点击授权后磁贴显示播放信息与物流",
                settingsChip(notified ? "已开启" : "去开启", notified, false),
                false, false, () -> openNotificationAccess());
        boolean held = homeHeld();
        addSettingsRow(system, GlyphView.HOME, "默认桌面",
                held ? "当前是余白 · 可打开系统设置切换" : "当前不是余白 · 点击设为默认桌面",
                settingsChip(held ? "当前是余白" : "去设置", held, false),
                false, false, () -> switchDefaultHome());
        boolean perms = permissionsGranted();
        addSettingsRow(system, GlyphView.SHIELD, "权限",
                "短信与相册，用于真实磁贴数据",
                settingsChip(perms ? "已授权" : "待授权", perms, false),
                false, false, () -> askPermissions());
        addSettingsRow(system, GlyphView.GUIDE, "新手引导",
                "四套皮肤欢迎页与专属引导", settingsChip("重看", false, false),
                false, false, () -> {
                    hideSettings();
                    showWelcome();
                });
        addSettingsRow(system, GlyphView.GUIDE, "桌面教程",
                "聚光灯认识磁贴桌面", settingsChip("重看", false, false),
                false, false, () -> {
                    hideSettings();
                    if (moonSkin || zzzSkin) {
                        toast("当前皮肤没有磁贴，请重看「新手引导」");
                        return;
                    }
                    getSharedPreferences(PREF_GUIDE, MODE_PRIVATE).edit()
                            .putBoolean("tutorial_done", false).commit();
                    root.post(this::maybeShowTutorial);
                });

        // ---- 关于 ----
        addSettingsSection(host, "关于");
        LinearLayout about = addSettingsCard(host);
        addSettingsRow(about, GlyphView.INFO, "余白 YOHAKU",
                "v" + versionName() + " · " + specs.size() + " 块磁贴 · " + allApps.size() + " 个应用",
                settingsChip("v" + versionName(), false, false),
                false, false, null);
        addSettingsRow(about, GlyphView.SPARK, "检查 GitHub 更新",
                "有新版本时会在桌面提示更新",
                settingsChip("检查", true, false),
                false, false, this::manualCheckGithubUpdate);

        // ---- 联系我（设置页最底部） ----
        final String contactQq = "1310617762";
        final String contactMail = "q1310617762@gmail.com";
        final String contactGitHub = "q1310617762-web";
        addSettingsSection(host, "联系我");
        LinearLayout contact = addSettingsCard(host);
        addSettingsRow(contact, GlyphView.SPARK, "余白 YOHAKU", "网名 · 桌面作者",
                settingsChip("作者", true, false), false, false, null);
        addSettingsRow(contact, GlyphView.CHAT, "QQ", contactQq,
                settingsChip("复制", true, false), false, false,
                () -> copyContactValue("QQ", contactQq));
        addSettingsRow(contact, GlyphView.MAIL, "邮箱", contactMail,
                settingsChip("发邮件", true, false), false, false,
                () -> openContactMail(contactMail));
        addSettingsRow(contact, GlyphView.CODE, "GitHub", contactGitHub,
                settingsChip("打开", true, false), false, false,
                () -> openBrowser("https://github.com/" + contactGitHub));

        TextView footer = new TextView(this);
        footer.setText("余白 YOHAKU · 设置与编辑栏 " + versionName());
        footer.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 9);
        footer.setTextColor(ronovaSkin ? 0xFF8A7A78 : (candySkin ? 0xFF55657D
                : (lightSkin ? 0xFF55657D : (pixelSkin ? px(0xFF55657D) : 0xFF9A97A2))));
        footer.setGravity(Gravity.CENTER);
        footer.setLetterSpacing(0.08f);
        footer.setPadding(0, dp(18), 0, dp(8));
        host.addView(footer);

        TextView returnPill = new TextView(this);
        returnPill.setText("返回桌面");
        returnPill.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11);
        returnPill.setTextColor(ronovaSkin ? 0xFFF24A6B : (candySkin || lightSkin || pixelSkin
                ? ACCENT : lighten(ACCENT, 0.32f)));
        returnPill.setGravity(Gravity.CENTER);
        returnPill.setMinHeight(dp(42));
        GradientDrawable returnBg = new GradientDrawable();
        returnBg.setCornerRadius(dp(13));
        returnBg.setColor(withAlpha(ACCENT, 0x14));
        returnBg.setStroke(dp(1), withAlpha(ACCENT, 0x58));
        returnPill.setBackground(returnBg);
        returnPill.setOnClickListener(v -> hideSettings());
        host.addView(returnPill, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(42)));
    }

    /** Ronova 设置页满幅眼部 Hero：原图直铺，上下渐隐到 #060407。 */
    private FrameLayout buildRonovaSettingsHero() {
        FrameLayout hero = new FrameLayout(this);
        int w = getResources().getDisplayMetrics().widthPixels;
        int h = Math.max(dp(250), Math.round(w * 9f / 16f));
        hero.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, h));

        Bitmap eyes = ronovaAsset("ronova-eyes-full.png", false);
        ImageView img = new ImageView(this);
        img.setScaleType(ImageView.ScaleType.CENTER_CROP);
        if (eyes != null) img.setImageBitmap(eyes);
        img.setAlpha(0.96f);
        hero.addView(img, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        View scrim = new View(this);
        GradientDrawable sg = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xCC060407, 0x00060407, 0x33060407, 0xFF060407});
        scrim.setBackground(sg);
        hero.addView(scrim, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        View redWash = new View(this);
        redWash.setBackgroundColor(0x14C8102E);
        hero.addView(redWash, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout copy = new LinearLayout(this);
        copy.setOrientation(LinearLayout.VERTICAL);
        copy.setPadding(dp(22), 0, dp(22), dp(18));
        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.gravity = Gravity.BOTTOM;

        // 标题和「死之执政 · RONOVA」已经在顶栏出现，Hero 只留祷词，避免重复。
        TextView prayer = new TextView(this);
        prayer.setText("赤月照临，黑羽覆于长夜。\n愿你在灰烬与星尘之间，仍能辨认自己的名字。");
        prayer.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 10);
        prayer.setTextColor(0xFFB9A9A5);
        prayer.setLineSpacing(dp(3), 1.15f);
        prayer.setLetterSpacing(0.04f);
        copy.addView(prayer);

        hero.addView(copy, clp);
        return hero;
    }

    private LinearLayout buildRonovaSettingsAppBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.VERTICAL);
        bar.setPadding(dp(16), realTop + dp(6), dp(16), dp(6));
        GradientDrawable barBg = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xF2060407, 0x00060407});
        bar.setBackground(barBg);
        bar.setElevation(0);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(44));

        FrameLayout back = new FrameLayout(this);
        back.setClickable(true);
        back.setFocusable(true);
        GradientDrawable backBg = new GradientDrawable();
        backBg.setCornerRadius(dp(3));
        backBg.setColor(0x660C0508);
        backBg.setStroke(dp(1), 0x99C8102E);
        back.setBackground(backBg);
        GlyphView backGlyph = new GlyphView(this, GlyphView.BACK);
        backGlyph.setGlyphColor(0xFFE8B44A);
        FrameLayout.LayoutParams bglp = new FrameLayout.LayoutParams(dp(15), dp(15));
        bglp.gravity = Gravity.CENTER;
        back.addView(backGlyph, bglp);
        back.setOnClickListener(v -> hideSettings());
        row.addView(back, new LinearLayout.LayoutParams(dp(32), dp(32)));

        LinearLayout titleBox = new LinearLayout(this);
        titleBox.setOrientation(LinearLayout.VERTICAL);
        titleBox.setPadding(dp(11), 0, dp(4), 0);
        TextView title = new TextView(this);
        title.setText("设 置");
        title.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
        title.setTextColor(0xFFEADFD8);
        title.setTypeface(Typeface.create("serif", Typeface.NORMAL));
        title.setLetterSpacing(0.18f);
        titleBox.addView(title);
        TextView sub = new TextView(this);
        sub.setText("死之执政 · RONOVA");
        sub.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 8.5f);
        sub.setTextColor(0xFFE8B44A);
        sub.setLetterSpacing(0.14f);
        sub.setPadding(0, dp(1), 0, 0);
        titleBox.addView(sub);
        row.addView(titleBox, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView version = settingsChip("v" + versionName(), false, false);
        version.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 9);
        version.setPadding(dp(8), 0, dp(8), 0);
        row.addView(version, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(24)));

        bar.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return bar;
    }

    private LinearLayout buildSettingsAppBar() {
        if (ronovaSkin) return buildRonovaSettingsAppBar();
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.VERTICAL);
        bar.setPadding(dp(16), realTop + dp(6), dp(16), dp(6));
        GradientDrawable barBg = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                moonSkin ? new int[]{0xF205091C, 0xA605091C}
                        : (candySkin ? new int[]{0xF2F8FAFD, 0xA6F5F7FB}
                        : new int[]{lightSkin ? 0xF2F5F7FB : (pixelSkin ? px(0xF2F5F7FB) : 0xE60D0B10), lightSkin ? 0xF2F5F7FB : (pixelSkin ? px(0xF2F5F7FB) : 0xA60D0B10)}));
        bar.setBackground(barBg);
        bar.setElevation(dp(10));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(44));

        FrameLayout back = new FrameLayout(this);
        back.setClickable(true);
        back.setFocusable(true);
        GradientDrawable backBg = new GradientDrawable();
        backBg.setShape(GradientDrawable.OVAL);
        backBg.setColor(moonSkin ? 0x207FB8F0 : (candySkin ? 0xFFEEF2F9
                : (lightSkin ? 0xFFEEF2F9 : (pixelSkin ? px(0xFFEEF2F9) : 0x0CFFFFFF))));
        backBg.setStroke(dp(1), moonSkin ? 0x557FB8F0 : (candySkin ? 0xFFE2E8F0
                : (lightSkin ? 0xFFE2E8F0 : (pixelSkin ? px(0xFFE2E8F0) : 0x1CFFFFFF))));
        back.setBackground(backBg);
        GlyphView backGlyph = new GlyphView(this, GlyphView.BACK);
        backGlyph.setGlyphColor(moonSkin ? 0xFFDCEBFF : (candySkin ? 0xFF0F172A
                : (lightSkin ? 0xFF334155 : 0xFFE9E6EF)));
        FrameLayout.LayoutParams bglp = new FrameLayout.LayoutParams(dp(15), dp(15));
        bglp.gravity = Gravity.CENTER;
        back.addView(backGlyph, bglp);
        back.setOnClickListener(v -> hideSettings());
        row.addView(back, new LinearLayout.LayoutParams(dp(32), dp(32)));

        LinearLayout titleBox = new LinearLayout(this);
        titleBox.setOrientation(LinearLayout.VERTICAL);
        titleBox.setPadding(dp(10), 0, dp(4), 0);
        TextView title = new TextView(this);
        title.setText("设置");
        title.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
        title.setTextColor(moonSkin ? 0xFFEAF3FF : (candySkin ? 0xFF0F172A
                : (lightSkin ? 0xFF0F172A : 0xFFF1EEF4)));
        title.setTypeface(Typeface.create(moonSkin ? "serif" : "sans-serif-medium", Typeface.NORMAL));
        title.setLetterSpacing(moonSkin ? 0.16f : 0.06f);
        titleBox.addView(title);
        TextView sub = new TextView(this);
        sub.setText(moonSkin ? "SONG OF THE WELKIN MOON" : "余白 YOHAKU");
        sub.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 9.5f);
        sub.setTextColor(moonSkin ? 0xFF8FB4E4 : (candySkin ? 0xFF55657D
                : (lightSkin ? 0xFF55657D : (pixelSkin ? px(0xFF55657D) : 0xFF6E6B77))));
        sub.setLetterSpacing(0.12f);
        sub.setPadding(0, dp(1), 0, 0);
        titleBox.addView(sub);
        row.addView(titleBox, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView version = settingsChip("v" + versionName(), false, false);
        version.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 9);
        version.setPadding(dp(8), dp(0), dp(8), dp(0));
        row.addView(version, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(24)));

        bar.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        View divider = new View(this);
        divider.setBackgroundColor(moonSkin ? 0x227FB8F0 : (candySkin ? 0xFFE2E8F0
                : (lightSkin ? 0xFFE2E8F0 : (pixelSkin ? px(0xFFE2E8F0) : 0x0EFFFFFF))));
        bar.addView(divider, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));
        return bar;
    }

    private void addSettingsSection(LinearLayout parent, String label) {
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        View bar = new View(this);
        GradientDrawable barBg = new GradientDrawable();
        barBg.setColor(ronovaSkin ? 0xFFC8102E : ACCENT);
        barBg.setCornerRadius(dp(2));
        bar.setBackground(barBg);
        head.addView(bar, new LinearLayout.LayoutParams(dp(3), dp(13)));
        TextView title = new TextView(this);
        title.setText(label);
        title.setTextSize(TypedValue.COMPLEX_UNIT_DIP, ronovaSkin || moonSkin ? 11.5f : 10.5f);
        title.setTextColor(moonSkin ? 0xFFEAF3FF : (ronovaSkin ? 0xFFE8B44A : (candySkin ? 0xFF0F172A
                : (lightSkin ? 0xFF0F172A : (pixelSkin ? px(0xFF0F172A) : 0xFFD9D5DF)))));
        title.setLetterSpacing(ronovaSkin ? 0.22f : (moonSkin ? 0.18f : 0.14f));
        title.setTypeface(Typeface.create(ronovaSkin || moonSkin ? "serif" : "sans-serif-medium", Typeface.NORMAL));
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        titleLp.leftMargin = dp(8);
        head.addView(title, titleLp);
        View rule = new View(this);
        GradientDrawable ruleBg = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{moonSkin ? 0x997FB8F0 : (ronovaSkin ? 0x99C8102E : (candySkin ? 0xFFE2E8F0
                        : (lightSkin ? 0xFFEEF2F9 : (pixelSkin ? px(0xFFEEF2F9) : 0x18FFFFFF)))), 0x00FFFFFF});
        rule.setBackground(ruleBg);
        LinearLayout.LayoutParams ruleLp = new LinearLayout.LayoutParams(
                0, dp(1), 1f);
        ruleLp.leftMargin = dp(8);
        head.addView(rule, ruleLp);
        LinearLayout.LayoutParams headLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        headLp.topMargin = dp(20);
        headLp.bottomMargin = dp(8);
        parent.addView(head, headLp);
    }

    private LinearLayout addSettingsCard(LinearLayout parent) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                moonSkin ? new int[]{0xFF0B1230, 0xFF070C22}
                        : (ronovaSkin ? new int[]{0xFF120A0E, 0xFF1A0D13}
                        : (candySkin ? new int[]{0xFFFFFFFF, 0xFFF8FAFD}
                        : new int[]{lightSkin ? 0xFFFFFFFF : (pixelSkin ? px(0xFFFFFFFF) : 0xFF1A171E), lightSkin ? 0xFFF7F9FC : (pixelSkin ? px(0xFFF7F9FC) : 0xFF111015)})));
        bg.setCornerRadius(dp(moonSkin ? 14 : (ronovaSkin ? 6 : (candySkin ? 8 : 18))));
        bg.setStroke(dp(1), moonSkin ? 0x557FB8F0 : (ronovaSkin ? 0x66C8102E : (candySkin ? 0xFFE2E8F0 : (lightSkin ? 0xFFE2E8F0 : (pixelSkin ? px(0xFFE2E8F0) : 0x14FFFFFF)))));
        card.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        parent.addView(card, lp);
        return card;
    }

    /** Ronova 固定配色点：背景 / 强调色在皮肤下不可改，只展示指定色板 */
    private View ronovaDotStrip(int... colors) {
        LinearLayout strip = new LinearLayout(this);
        strip.setOrientation(LinearLayout.HORIZONTAL);
        strip.setGravity(Gravity.CENTER_VERTICAL);
        strip.setPadding(dp(2), 0, dp(2), 0);
        for (int i = 0; i < colors.length; i++) {
            View dot = new View(this);
            GradientDrawable gd = new GradientDrawable();
            gd.setShape(GradientDrawable.OVAL);
            gd.setColor(colors[i]);
            gd.setStroke(dp(i == 0 ? 1.6f : 1f), i == 0 ? 0xFFE8B44A : 0x66C8102E);
            dot.setBackground(gd);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(17), dp(17));
            if (i > 0) lp.leftMargin = dp(7);
            strip.addView(dot, lp);
        }
        return strip;
    }

    private void addSettingsRow(LinearLayout card, int glyph, String title, String sub,
                                View trailing, boolean accent, boolean danger, Runnable action) {
        if (card.getChildCount() > 0) addSettingsSeparator(card);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(ronovaSkin || moonSkin ? 64 : 57));
        row.setPadding(dp(12), dp(9), dp(12), dp(9));

        FrameLayout icon = new FrameLayout(this);
        GradientDrawable iconBg = new GradientDrawable();
        iconBg.setCornerRadius(dp(moonSkin ? 10 : (ronovaSkin ? 4 : 10)));
        if (danger) {
            iconBg.setColor(0x1AFF5A69);
        } else if (accent) {
            iconBg.setColor(withAlpha(ACCENT, 0x26));
        } else {
            iconBg.setColor(moonSkin ? 0x1A7FB8F0 : (ronovaSkin ? 0xFF2A0F16 : (candySkin ? 0xFFEEF2F9
                    : (lightSkin ? 0xFFEEF2F9 : (pixelSkin ? px(0xFFE2E8F0) : 0x0EFFFFFF)))));
        }
        if (ronovaSkin) iconBg.setStroke(dp(1), 0x55C8102E);
        if (moonSkin) iconBg.setStroke(dp(1), 0x4D7FB8F0);
        icon.setBackground(iconBg);
        GlyphView glyphView = new GlyphView(this, glyph);
        glyphView.setGlyphColor(danger ? 0xFFFF98A0 : (moonSkin ? 0xFFBFE0FF : (ronovaSkin ? 0xFFF24A6B : (accent ? lighten(ACCENT, 0.34f)
                : (candySkin ? 0xFF55657D : (lightSkin ? 0xFF65758B : 0xFFB9B6C1))))));
        FrameLayout.LayoutParams glp = new FrameLayout.LayoutParams(dp(ronovaSkin || moonSkin ? 18 : 16), dp(ronovaSkin || moonSkin ? 18 : 16));
        glp.gravity = Gravity.CENTER;
        icon.addView(glyphView, glp);
        row.addView(icon, new LinearLayout.LayoutParams(dp(ronovaSkin || moonSkin ? 42 : 32), dp(ronovaSkin || moonSkin ? 42 : 32)));

        LinearLayout copy = new LinearLayout(this);
        copy.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams copyLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        copyLp.leftMargin = dp(10);
        row.addView(copy, copyLp);

        TextView titleView = new TextView(this);
        titleView.setText(title);
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13.2f);
        titleView.setTextColor(danger ? 0xFFFF9FA7
                : (moonSkin ? 0xFFEAF3FF : (ronovaSkin ? 0xFFEADFD8 : (candySkin ? 0xFF0F172A : (lightSkin ? 0xFF0F172A : 0xFFEFECF3)))));
        titleView.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        titleView.setSingleLine(true);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        copy.addView(titleView);

        TextView subView = new TextView(this);
        subView.setText(sub);
        subView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 10.0f);
        subView.setTextColor(moonSkin ? 0xFF8FB4E4 : (ronovaSkin ? 0xFFB9A9A5 : (candySkin ? 0xFF55657D
                : (lightSkin ? 0xFF55657D : (pixelSkin ? px(0xFF55657D) : 0xFF7F7C87)))));
        subView.setSingleLine(true);
        subView.setEllipsize(TextUtils.TruncateAt.END);
        subView.setPadding(0, dp(2), 0, 0);
        copy.addView(subView);

        if (trailing != null) {
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tlp.leftMargin = dp(8);
            row.addView(trailing, tlp);
        }

        if (action != null) {
            row.setClickable(true);
            row.setFocusable(true);
            row.setBackground(new RippleDrawable(
                    ColorStateList.valueOf(0x22FFFFFF), null, null));
            row.setOnClickListener(v -> action.run());
        }
        card.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private void addSettingsSeparator(LinearLayout card) {
        View line = new View(this);
        line.setBackgroundColor(moonSkin ? 0x227FB8F0 : (ronovaSkin ? 0x33C8102E : (candySkin ? 0xFFE9EEF8
                : (lightSkin ? 0xFFE2E8F0 : (pixelSkin ? px(0xFFE2E8F0) : 0x0EFFFFFF)))));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1));
        lp.leftMargin = dp(ronovaSkin || moonSkin ? 64 : 52);
        lp.rightMargin = dp(12);
        card.addView(line, lp);
    }

    private void addSwitchRow(LinearLayout card, int glyph, String title, String sub,
                              boolean on, java.util.function.Consumer<Boolean> apply) {
        SettingsToggle toggle = new SettingsToggle(this, on);
        addSettingsRow(card, glyph, title, sub, toggle, false, false, () -> apply.accept(!on));
    }

    private TextView settingsChip(String text, boolean accent, boolean danger) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 9.2f);
        t.setGravity(Gravity.CENTER);
        t.setSingleLine(true);
        t.setMinHeight(dp(24));
        t.setPadding(dp(8), dp(0), dp(8), dp(0));
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(moonSkin ? 9 : (ronovaSkin ? 3 : (candySkin ? 8 : 8))));
        if (danger) {
            g.setColor(0x18FF5A69);
            g.setStroke(dp(1), 0x2AFF5A69);
            t.setTextColor(0xFFFF9FA7);
        } else if (accent) {
            g.setColor(withAlpha(ACCENT, 0x22));
            g.setStroke(dp(1), withAlpha(ACCENT, 0x55));
            t.setTextColor(moonSkin ? 0xFFCFE6FF : (ronovaSkin ? 0xFFF24A6B : (lightSkin || candySkin
                    ? ACCENT : lighten(ACCENT, 0.34f))));
        } else {
            g.setColor(moonSkin ? 0x1A7FB8F0 : (ronovaSkin ? 0xFF1A0D13 : (candySkin ? 0xFFEEF2F9 : (lightSkin ? 0xFFFFFFFF : (pixelSkin ? px(0xFFFFFFFF) : 0x08FFFFFF)))));
            g.setStroke(dp(1), moonSkin ? 0x557FB8F0 : (ronovaSkin ? 0x66C8102E : (candySkin ? 0xFFE2E8F0
                    : (lightSkin ? 0xFFE2E8F0 : (pixelSkin ? px(0xFFE2E8F0) : 0x14FFFFFF)))));
            t.setTextColor(moonSkin ? 0xFFBFE0FF : (ronovaSkin ? 0xFFE8B44A : (candySkin ? 0xFF55657D
                    : (lightSkin ? 0xFF55657D : (pixelSkin ? px(0xFF55657D) : 0xFFAAA7B2)))));
        }
        t.setBackground(g);
        return t;
    }

    private LinearLayout settingsStat(String text) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setPadding(dp(8), 0, dp(8), 0);
        box.setMinimumHeight(dp(26));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(ronovaSkin ? 3 : 99));
        bg.setColor(ronovaSkin ? 0xFF120A0E : (candySkin ? 0xFFEEF2F9 : (lightSkin ? 0xFFFFFFFF : (pixelSkin ? px(0xFFFFFFFF) : 0x08FFFFFF))));
        bg.setStroke(dp(1), ronovaSkin ? 0x55C8102E : (candySkin ? 0xFFE2E8F0
                : (lightSkin ? 0xFFE2E8F0 : (pixelSkin ? px(0xFFE2E8F0) : 0x14FFFFFF))));
        box.setBackground(bg);
        View dot = new View(this);
        GradientDrawable dotBg = new GradientDrawable();
        dotBg.setShape(GradientDrawable.OVAL);
        dotBg.setColor(ronovaSkin ? 0xFFE8B44A : lighten(ACCENT, 0.20f));
        dot.setBackground(dotBg);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(4), dp(4));
        dlp.rightMargin = dp(5);
        box.addView(dot, dlp);
        TextView label = new TextView(this);
        label.setText(text);
        label.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 9.2f);
        label.setTextColor(ronovaSkin ? 0xFFB9A9A5 : (candySkin ? 0xFF55657D
                : (lightSkin ? 0xFF55657D : (pixelSkin ? px(0xFF55657D) : 0xFFAAA7B2))));
        box.addView(label);
        return box;
    }

    private LinearLayout.LayoutParams statLp() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dp(6);
        return lp;
    }

    private boolean permissionsGranted() {
        boolean sms = checkSelfPermission(android.Manifest.permission.READ_SMS)
                == android.content.pm.PackageManager.PERMISSION_GRANTED;
        boolean images;
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            images = checkSelfPermission(android.Manifest.permission.READ_MEDIA_IMAGES)
                    == android.content.pm.PackageManager.PERMISSION_GRANTED;
        } else {
            images = checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE)
                    == android.content.pm.PackageManager.PERMISSION_GRANTED;
        }
        return sms && images;
    }
    /** 设置页开关行：标题 + 说明，右侧「开 / 关」药丸，点整行切换 */
    private void addSwitchItem(LinearLayout box, String title, String sub, boolean on,
                               java.util.function.Consumer<Boolean> apply) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(10), 0, dp(10));

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView t = new TextView(this);
        t.setText(title);
        t.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
        t.setTextColor(candySkin ? 0xFF0F172A
                : (lightSkin ? 0xFF0F172A : (pixelSkin ? px(0xFF0F172A) : 0xFFE8E8EE)));
        texts.addView(t);
        TextView s = new TextView(this);
        s.setText(sub);
        s.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
        s.setTextColor(candySkin ? 0xFF55657D
                : (lightSkin ? 0xFF55657D : (pixelSkin ? px(0xFF55657D) : 0xFF8A8A96)));
        s.setPadding(0, dp(3), 0, 0);
        texts.addView(s);
        row.addView(texts, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView pill = new TextView(this);
        pill.setText(on ? "开" : "关");
        pill.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
        pill.setTextColor(on ? 0xFFFFFFFF : (candySkin ? 0xFF55657D
                : (lightSkin ? 0xFF55657D : (pixelSkin ? px(0xFF55657D) : 0xFF9A9AA6))));
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(2));
        if (on) g.setColor(ACCENT);
        else { g.setColor(0x00000000); g.setStroke(dp(1), candySkin ? 0x332457F5
                : (lightSkin ? 0x332457F5 : (pixelSkin ? px(0x332457F5) : 0x55FFFFFF))); }
        pill.setBackground(g);
        pill.setPadding(dp(14), dp(4), dp(14), dp(4));
        row.addView(pill);

        row.setOnClickListener(v -> apply.accept(!on));
        box.addView(row);
    }

    private String flipLabel() {
        if (flipMs <= 3200L) return "3.2 秒";
        if (flipMs <= 4200L) return "4.2 秒";
        if (flipMs <= 6000L) return "6 秒";
        return "8 秒";
    }

    private String wallName() {
        if (candySkin) {
            if (wall == 3 && bgBitmap != null) return "相册图片";
            if (wall == 4) return "系统壁纸 · 壁纸引擎";
            return "冷灰蓝点阵";
        }
        return WALL_NAMES[wall];
    }

    private String accentName() {
        switch (ACCENT) {
            case 0xFF2457F5: return "钴蓝";
            case 0xFF0F8F8E: return "青";
            case 0xFF334155: return "石墨";
            case 0xFF7C4DFF: return "紫";
            case 0xFFFF7A1A: return "橙";
            case 0xFF23A55A: return "绿";
            // 旧版默认皮肤存下来的颜色保留可读名称，避免“自定义/品红”误报。
            case 0xFFE84A7A: return "玫瑰";
            case 0xFF00B0B9: return "青";
            case 0xFF3B7DD8: return "蓝";
            default: return "自定义";
        }
    }

    private String pageFxName() {
        switch (pageFx) {
            case 1: return "缩放淡入";
            case 2: return "淡入淡出";
            default: return "横向滑入";
        }
    }

    /** 页面切换过渡：横向滑入 / 缩放淡入 / 淡入淡出 */
    private void pickPageFx() {
        final String[] names = {"横向滑入", "缩放淡入", "淡入淡出"};
        new AlertDialog.Builder(this)
                .setTitle("页面过渡")
                .setItems(names, (d, w) -> {
                    pageFx = w;
                    Settings.setPageFx(this, pageFx);
                    resetPaneTransform();
                    refreshSettings();
                    toast("页面过渡 · " + names[w]);
                })
                .show();
    }

    /** 强调色：工具栏、分段按钮、设置页分组色、品红壁面同步变 */

    /** 浅色/深色 token → 像素星球 token（仅像素皮肤生效） */

    /** 浅色 token → 糖果 token（仅糖果皮肤生效） */
    private int cy(int lightColor) {
        switch (lightColor) {
            case 0xFFFFFFFF: return 0xFFFFFFFF;
            case 0xFFF5F7FB: return 0xFFF5F7FB;
            case 0xFFF7F9FC: return 0xFFF8FAFD;
            case 0xFF0F172A: return 0xFF0F172A;
            case 0xFF55657D: return 0xFF55657D;
            case 0xFF2457F5: return 0xFF2457F5;
            case 0xFFE2E8F0: return 0xFFE2E8F0;
            case 0xFFEEF2F9: return 0xFFEEF2F9;
            case 0xFF7C8AA0: return 0xFF55657D;
            default: return lightColor;
        }
    }

    private int px(int lightColor) {
        switch (lightColor) {
            case 0xFFFFFFFF: return 0xFF151528;
            case 0xFFF5F7FB: return 0xFF0B0B16;
            case 0xFFF7F9FC: return 0xFF151528;
            case 0xFF0F172A: return 0xFFE9E6FF;
            case 0xFF55657D: return 0xFFA09CC8;
            case 0xFF2457F5: return 0xFFFF2E88;
            case 0xFFE2E8F0: return 0xFF2E2B52;
            case 0xFFEEF2F9: return 0xFF1C1C36;
            case 0xFF7C8AA0: return 0xFFA09CC8;
            default: return lightColor;
        }
    }

    private String skinName() {
        String s = Settings.skin(this);
        if (Settings.SKIN_RONOVA.equals(s)) return "死之执政 · RONOVA";
        if (Settings.SKIN_MOON.equals(s)) return "空月之歌 · MOON";
        if (Settings.SKIN_ZZZ.equals(s)) return "绝区零 · 新艾利都终端";
        return "钴蓝秩序（默认）";
    }

    /** 皮肤切换：两套皮肤共用同一份布局/素材，只换外观 */

    /** 糖果皮肤：把现有磁贴按「便当格」重排（大块优先、保持各自尺寸，不改图片/组件） */
    private void applyCandyBento() {
        ArrayList<TileSpec> specs = PinnedStore.load(this);
        if (specs == null || specs.isEmpty()) {
            toast("桌面上还没有磁贴");
            return;
        }
        java.util.Collections.sort(specs, (a, b) ->
                Integer.compare(b.span * b.rowSpan, a.span * a.rowSpan));
        int cols = Math.max(1, COLS);
        boolean[][] used = new boolean[240][cols];
        ArrayList<TileSpec> out = new ArrayList<>();
        for (TileSpec sp : specs) {
            int span = Math.max(1, Math.min(sp.span, cols));
            int rows = Math.max(1, sp.rowSpan);
            if (sp.isPicture()) { span = Math.min(2, cols); rows = Math.max(2, rows); }
            boolean placed = false;
            for (int r = 0; r < 200 && !placed; r++) {
                for (int c = 0; c + span <= cols; c++) {
                    boolean ok = true;
                    for (int y = r; y < r + rows && ok; y++)
                        for (int x = c; x < c + span; x++) if (used[y][x]) { ok = false; break; }
                    if (!ok) continue;
                    for (int y = r; y < r + rows; y++)
                        for (int x = c; x < c + span; x++) used[y][x] = true;
                    sp.row = r; sp.col = c; sp.span = span; sp.rowSpan = rows;
                    out.add(sp);
                    placed = true;
                    break;
                }
            }
            if (!placed) out.add(sp);
        }
        PinnedStore.save(this, out);
        buildBoard();
        toast("已排成便当格 · 大块优先");
    }

    private void pickSkin() {
        String cur = Settings.skin(this);
        new AlertDialog.Builder(this)
                .setTitle("皮肤")
                .setSingleChoiceItems(new String[]{
                        "钴蓝秩序（默认）",
                        "死之执政 · RONOVA（赤月、黑羽、白发、金瞳）",
                        "空月之歌 · MOON（深靛夜空、冰蓝满月、银白星轨）",
                        "绝区零 · 新艾利都终端（桌面 4 频道 + 仪玄动态立绘代理人终端）"
                }, Settings.SKIN_RONOVA.equals(cur) ? 1 : (Settings.SKIN_MOON.equals(cur) ? 2
                        : (Settings.SKIN_ZZZ.equals(cur) ? 3 : 0)), (d, which) -> {
                    String skin = which == 1 ? Settings.SKIN_RONOVA
                            : (which == 2 ? Settings.SKIN_MOON
                            : (which == 3 ? Settings.SKIN_ZZZ : Settings.SKIN_CANDY));
                    Settings.setSkin(this, skin);
                    lightSkin = Settings.SKIN_LIGHT.equals(skin);
                    pixelSkin = Settings.SKIN_PIXEL.equals(skin);
                    candySkin = Settings.SKIN_CANDY.equals(skin);
                    ronovaSkin = Settings.SKIN_RONOVA.equals(skin);
                    moonSkin = Settings.SKIN_MOON.equals(skin);
                    zzzSkin = Settings.SKIN_ZZZ.equals(skin);
                    SKIN_LIGHT = lightSkin;
                    SKIN_CANDY = candySkin;
                    SKIN_RONOVA = ronovaSkin;
                    SKIN_MOON = moonSkin;
                    d.dismiss();
                    toast("已切换皮肤 · " + skinName());
                    // 皮肤会影响根布局（HUD 条、网格背景、圆角），整页重建最稳
                    recreate();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /** 强调色换了：把 buildRoot 时一次性建好、已经按旧 ACCENT 上色的常驻界面重新上色（§7-34）。
     *  编辑栏胶囊描边 / 「完成」渐变 / 编辑悬浮球 / 多选条「添加」按钮。磁贴、设置页、全部应用页
     *  由 pickAccent 里各自的 buildBoard() / refreshSettings() 重建覆盖；分段按钮由 updateToolbar() 重刷。 */
    private void applyAccentChrome() {
        if (toolbarCardBg != null) {
            toolbarCardBg.setStroke(dp(1), ronovaSkin ? 0x88C8102E : (candySkin ? 0xFFE2E8F0
                    : (lightSkin ? 0xFFE2E8F0 : withAlpha(ACCENT, 0x32))));
        }
        if (toolbarDoneBg != null) toolbarDoneBg.setColors(new int[]{ACCENT, darken(ACCENT, 0.74f)});
        if (multiAddBg != null) multiAddBg.setColor(ACCENT);
        updateEditBallVisual(false);
    }

    private void pickAccent() {
        // 第一颗是糖果皮肤的默认玫瑰 #E84A7A（以前第一颗是 WP 品红 #D80073，糖果皮肤下永远选不中）
        final int[] colors = {0xFF2457F5, 0xFF0F8F8E, 0xFF334155,
                0xFF7C4DFF, 0xFFFF7A1A, 0xFF23A55A};
        final String[] names = {"钴蓝", "青", "石墨", "紫", "橙", "绿"};
        new AlertDialog.Builder(this)
                .setTitle("强调色")
                .setItems(names, (d, w) -> {
                    ACCENT = colors[w];
                    Settings.setAccent(this, ACCENT);
                    applyAccentChrome();
                    applyWall();
                    buildBoard();
                    updateToolbar();
                    refreshSettings();
                    toast("强调色 · " + names[w]);
                })
                .show();
    }

    private void pickFlipInterval() {
        final String[] names = {"3.2 秒", "4.2 秒", "6 秒", "8 秒"};
        final long[] vals = {3200L, 4200L, 6000L, 8000L};
        new AlertDialog.Builder(this)
                .setTitle("翻面间隔")
                .setItems(names, (d, w) -> {
                    flipMs = vals[w];
                    Settings.setFlipMs(this, flipMs);
                    refreshSettings();
                    toast("翻面间隔 · " + names[w]);
                })
                .show();
    }

    /** 清掉逐磁贴的图标样式覆盖，全部回到自动适配 */
    private void resetIconStyles() {
        getSharedPreferences(PREF_ICON, MODE_PRIVATE).edit().clear().commit();
        styleCache.clear();
        buildBoard();
        refreshSettings();
        toast("图标已全部恢复自动适配");
    }

    /** 一键锁定 / 解锁全部磁贴（跳过「更多」块） */
    private void lockAll(boolean lock) {
        int n = 0;
        for (TileSpec t : specs) {
            if ("more".equals(t.id)) continue;
            if (t.locked != lock) { t.locked = lock; n++; }
        }
        PinnedStore.save(this, specs);
        buildBoard();
        refreshSettings();
        toast((lock ? "已锁定 " : "已解锁 ") + n + " 块磁贴");
    }

    private boolean homeHeld() {
        RoleManager rm = getSystemService(RoleManager.class);
        return rm != null && rm.isRoleHeld(RoleManager.ROLE_HOME);
    }

    private void askPermissions() {
        java.util.List<String> need = new java.util.ArrayList<>();
        if (checkSelfPermission(android.Manifest.permission.READ_SMS)
                != android.content.pm.PackageManager.PERMISSION_GRANTED)
            need.add(android.Manifest.permission.READ_SMS);
        if (android.os.Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(android.Manifest.permission.READ_MEDIA_IMAGES)
                != android.content.pm.PackageManager.PERMISSION_GRANTED)
            need.add(android.Manifest.permission.READ_MEDIA_IMAGES);
        else if (android.os.Build.VERSION.SDK_INT < 33
                && checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE)
                != android.content.pm.PackageManager.PERMISSION_GRANTED)
            need.add(android.Manifest.permission.READ_EXTERNAL_STORAGE);
        if (need.isEmpty()) {
            toast("短信 / 图片权限都已授权");
            return;
        }
        requestPermissions(need.toArray(new String[0]), 9001);
        toast("已发起权限申请，允许后磁贴显示真实数据");
    }

    private String versionName() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "0.3.0";
        }
    }

    // ================= GitHub 更新提示 =================

    private final GithubUpdate.Listener githubUpdateListener = new GithubUpdate.Listener() {
        @Override public void onUpdate(GithubUpdate.Release release, boolean manual) {
            if (isFinishing() || isDestroyed()) return;
            if (!githubUpdateUiActive || guideOverlay != null) {
                pendingGithubUpdate = release;
                return;
            }
            showGithubUpdate(release);
        }

        @Override public void onUpToDate(boolean manual) {
            if (manual && githubUpdateUiActive && !isFinishing()) {
                toast("当前已是最新版本 v" + versionName());
            }
        }

        @Override public void onError(boolean manual, String message) {
            if (manual && githubUpdateUiActive && !isFinishing()) {
                toast("检查更新失败：" + (message == null || message.trim().isEmpty() ? "请稍后重试" : message));
            }
        }
    };

    private void autoCheckGithubUpdate() {
        if (!githubUpdateUiActive || deviceBlocked || isFinishing() || isDestroyed()) return;
        if (guideOverlay != null) return;
        GithubUpdate.check(this, false, githubUpdateListener);
    }

    private void manualCheckGithubUpdate() {
        toast("正在检查 GitHub 更新…");
        GithubUpdate.check(this, true, githubUpdateListener);
    }

    private void showGithubUpdate(final GithubUpdate.Release release) {
        if (release == null || isFinishing() || isDestroyed()) return;
        if (UpdateVersion.compare(release.version, versionName()) <= 0) return;
        if (githubUpdateDialog != null && githubUpdateDialog.isShowing()) return;
        GithubUpdate.markPrompted(this, release.version);
        String msg = "GitHub 上发现了新版本 v" + release.version + "\n"
                + "当前版本：v" + versionName() + "\n\n"
                + "点击「下载更新」将在浏览器打开 APK 下载，下载完成后按系统提示安装。";
        AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle("发现新版本 v" + release.version)
                .setMessage(msg)
                .setPositiveButton("下载更新", (d, w) -> openBrowser(release.apkUrl))
                .setNegativeButton("稍后", null)
                .create();
        dlg.setOnDismissListener(d -> {
            if (githubUpdateDialog == dlg) githubUpdateDialog = null;
        });
        githubUpdateDialog = dlg;
        try {
            dlg.show();
        } catch (Throwable t) {
            githubUpdateDialog = null;
            pendingGithubUpdate = release;
            Logs.once("MainActivity.java:githubUpdateDialog", t);
        }
    }

    /** 设置项变了就地重建设置页，副标与开关状态立刻同步（保留滚动位置，不跳回顶部） */
    private void refreshSettings() {
        if (settingsPane == null) return;
        int keepY = settingsScroll != null ? settingsScroll.getScrollY() : 0;
        settingsPane.removeAllViews();
        buildSettingsView();
        if (keepY > 0 && settingsScroll != null) {
            final ScrollView sv = settingsScroll;
            final int ky = keepY;
            sv.post(() -> sv.scrollTo(0, ky));
        }
    }

    private void addPlaceholder(LinearLayout box, String text) {
        TextView t = new TextView(this);
        t.setText(text + "（即将支持）");
        t.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        t.setTextColor(lightSkin ? 0xFF55657D : (pixelSkin ? px(0xFF55657D) : 0xFF7A7A84));
        t.setPadding(0, dp(8), 0, dp(8));
        box.addView(t);
    }

    /** 可点击的设置条目：标题 + 说明 */
    private void addSettingsItem(LinearLayout box, String title, String sub,
                                 View.OnClickListener onClick) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(0, dp(10), 0, dp(10));
        TextView t = new TextView(this);
        t.setText(title);
        t.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
        t.setTextColor(candySkin ? 0xFF0F172A
                : (lightSkin ? 0xFF0F172A : (pixelSkin ? px(0xFF0F172A) : 0xFFE8E8EE)));
        row.addView(t);
        TextView s = new TextView(this);
        s.setText(sub);
        s.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
        s.setTextColor(candySkin ? 0xFF55657D
                : (lightSkin ? 0xFF55657D : (pixelSkin ? px(0xFF55657D) : 0xFF8A8A96)));
        s.setPadding(0, dp(3), 0, 0);
        row.addView(s);
        row.setOnClickListener(onClick);
        box.addView(row);
    }

    private void showSettings() {
        // 设置页是不透明覆盖层：先停特效，别在它后面继续抓快照/跑动画
        stopIdleFx();
        if (settingsPane.getChildCount() == 0) buildSettingsView();
        settingsPane.setVisibility(View.VISIBLE);
        settingsOpen = true;
        if (moonDesk != null) moonDesk.setAnimActive(false);   // 设置页不透明盖住桌面：停掉月落桌面动效
        if (moonDesk != null) moonDesk.hideDropFx();            // 投送星轨特效也不在设置页后面空转
        if (zzzView != null) zzzView.setCovered(true);          // 停掉立绘视频解码
        updateMoonAppsVideo();                                  // 设置页不透明盖住全部应用页：停掉动态壁纸解码
        updateStatusBar();
    }

    private void hideSettings() {
        settingsPane.setVisibility(View.GONE);
        settingsOpen = false;
        if (moonDesk != null) moonDesk.setAnimActive(animOn && !powerSaveActive && pane == PANE_START && !settingsOpen);
        if (zzzView != null) {
            zzzPushSnapshots();          // 设置页里可能改了皮肤/应用，回来刷新一帧
            zzzView.setCovered(false);
        }
        updateMoonAppsVideo();           // 关设置页：若仍在全部应用页则恢复动态壁纸
        updateStatusBar();
        restoreIdleFx();
    }

    /** 小组件设置页：时钟/电量/图片都是小组件，统一在这里添加管理 */
    private void openWidgetSettings() {
        final TileSpec sel = selectedTile != null && selectedTile.getTag() instanceof String
                ? specById((String) selectedTile.getTag()) : null;
        final boolean hasPicSelected = sel != null && sel.isPicture();
        final boolean hasSysSelected = sel != null
                && ("clock".equals(sel.id) || "battery".equals(sel.id));

        // 标签 + 动作配对，避免手算索引错位
        ArrayList<String> labels = new ArrayList<>();
        ArrayList<Runnable> actions = new ArrayList<>();

        labels.add("添加图片磁贴");
        actions.add(() -> { picTargetId = null; pickPicSize(false); });

        labels.add("添加视频磁贴");
        actions.add(() -> { picTargetId = null; pickPicSize(true); });

        labels.add("添加 AI 小组件（大肥鱼 · 2×4）");
        actions.add(this::addAiTile);

        labels.add("AI 小组件 · 接口设置");
        actions.add(() -> AiLive2DView.showSettingsDialog(this, null));

        // 内置 VPN 归在「小组件」里，不再选第三方客户端
        labels.add("添加 VPN 磁贴");
        actions.add(this::addBuiltInVpnTile);

        // 第三方 AppWidget：米游社不再单独作为可添加磁贴，只跟随游戏磁贴背面；
        // 其他应用的系统小组件仍可独立添加。
        List<AppWidgetProviderInfo> allWidgets = installedWidgetProviders();
        List<AppWidgetProviderInfo> otherWidgets = new ArrayList<>();
        for (AppWidgetProviderInfo info : allWidgets) {
            if (info.provider != null && HYPERION_PKG.equals(info.provider.getPackageName())) continue;
            otherWidgets.add(info);
        }
        if (hasMihoyoGameProvider() && hasHostableGameTile()) {
            labels.add("米游社战绩 · 随游戏磁贴翻面");
            actions.add(this::repairGameWidgetBacks);
        }
        if (!otherWidgets.isEmpty()) {
            labels.add("添加其他系统小组件");
            actions.add(() -> showWidgetProviderPicker(otherWidgets, "系统小组件"));
        }
        if (allWidgets.isEmpty()) {
            labels.add("未检测到系统小组件");
            actions.add(() -> toast("当前设备没有可添加的系统小组件"));
        }

        labels.add("添加时钟磁贴");
        actions.add(() -> addSystemTile("clock", "时钟"));

        labels.add("添加电量磁贴");
        actions.add(() -> addSystemTile("battery", "电量"));

        // 系统天气应用通常没有 launcher 入口，只能从这里补回；被误删时可一键恢复
        String weatherPkg = findSystemPkg(new String[]{
                "com.huawei.hmsapp.totemweather", "com.huawei.weather", "com.huawei.hms.weather",
                "com.hihonor.weather", "com.miui.weather2", "com.coloros.weather2",
                "com.oplus.weather", "com.vivo.weather", "com.samsung.android.weather",
                "com.meizu.weather", "com.google.android.apps.weather", "com.zui.weather"}, "天气");
        if (weatherPkg != null && !hasSpec(weatherPkg)) {
            labels.add("添加天气磁贴");
            actions.add(() -> addSystemTile(weatherPkg, "天气"));
        }

        if (hasPicSelected) {
            labels.add("更改此磁贴的图片");
            actions.add(() -> {
                picTargetId = (String) selectedTile.getTag();
                pickPicture(REQ_PIC_EDIT);
            });
            labels.add("更改此磁贴的视频（单个）");
            actions.add(() -> {
                picTargetId = (String) selectedTile.getTag();
                pickPicture(REQ_VIDEO_EDIT);
            });
        }
        if (hasSysSelected) {
            labels.add("更改磁贴背景色");
            actions.add(() -> pickTileBg(sel));
        }
        labels.add("取消");
        actions.add(() -> {});

        String[] items = labels.toArray(new String[0]);
        new AlertDialog.Builder(this)
                .setTitle("小组件")
                .setItems(items, (d, w) -> actions.get(w).run())
                .show();
    }

    /**
     * VPN 客户端选择器。replaceId 非空时，直接把现有 VPN 磁贴换成新客户端；
     * 不在常见包名表里的机场 App，可以从「全部应用」里手动选。
     */
    private void pickVpnApp(String replaceId) {
        ArrayList<AppInfo> apps = vpnApps();
        ArrayList<String> labels = new ArrayList<>();
        ArrayList<Runnable> actions = new ArrayList<>();
        for (AppInfo a : apps) {
            labels.add(a.label);
            actions.add(() -> addVpnTile(a, replaceId));
        }
        if (apps.isEmpty()) {
            labels.add("未检测到常见 VPN 客户端");
            actions.add(() -> toast("没有检测到 VPN，可从「全部应用」里手动选择"));
        }
        labels.add("从全部应用中选择…");
        actions.add(() -> pickAnyVpnApp(replaceId));
        labels.add("取消");
        actions.add(() -> {});

        new AlertDialog.Builder(this)
                .setTitle("选择 VPN 客户端")
                .setItems(labels.toArray(new String[0]), (d, w) -> actions.get(w).run())
                .show();
    }

    private void pickAnyVpnApp(String replaceId) {
        if (allApps.isEmpty()) {
            toast("应用列表还没有加载完成");
            return;
        }
        ArrayList<String> labels = new ArrayList<>();
        for (AppInfo a : allApps) labels.add(a.label + "  ·  " + a.pkg);
        labels.add("取消");
        new AlertDialog.Builder(this)
                .setTitle("选择要快捷打开的客户端")
                .setItems(labels.toArray(new String[0]), (d, w) -> {
                    if (w < 0 || w >= allApps.size()) return;
                    addVpnTile(allApps.get(w), replaceId);
                })
                .show();
    }

    private ArrayList<AppInfo> vpnApps() {
        ArrayList<AppInfo> out = new ArrayList<>();
        HashSet<String> seen = new HashSet<>();
        for (AppInfo a : allApps) {
            if (a == null || a.pkg == null || seen.contains(a.pkg)) continue;
            if (isVpnPackage(a.pkg) || isVpnLabel(a.label)) {
                seen.add(a.pkg);
                out.add(a);
            }
        }
        // 有些 VPN 没有 launcher Activity，不会出现在 allApps 里，按常见包名补一遍
        for (String pkg : VPN_PKGS) {
            if (seen.contains(pkg) || !packageInstalled(pkg)) continue;
            AppInfo a = vpnAppInfo(pkg);
            if (a != null) {
                seen.add(pkg);
                out.add(a);
            }
        }
        out.sort((x, y) -> collator.compare(
                x.label == null ? "" : x.label, y.label == null ? "" : y.label));
        return out;
    }

    private boolean isVpnPackage(String pkg) {
        if (pkg == null) return false;
        for (String p : VPN_PKGS) if (p.equals(pkg)) return true;
        String low = pkg.toLowerCase(Locale.US);
        for (String w : VPN_WORD_EN) {
            if (low.contains(w)) return true;
        }
        return false;
    }

    private boolean isVpnLabel(String label) {
        if (label == null || label.isEmpty()) return false;
        String low = label.toLowerCase(Locale.US);
        for (String w : VPN_WORD_EN) {
            if (low.contains(w)) return true;
        }
        for (String w : VPN_WORD_CN) {
            if (label.contains(w)) return true;
        }
        return false;
    }

    private void addVpnTile(AppInfo a, String replaceId) {
        if (a == null || a.pkg == null || a.pkg.isEmpty()) return;
        String newId = TileSpec.VPN_PREFIX + a.pkg;
        TileSpec old = replaceId == null ? null : specById(replaceId);

        if (old != null) {
            if (hasSpec(newId) && !newId.equals(old.id)) {
                toast("这个客户端已经有 VPN 磁贴了");
                return;
            }
            old.id = newId;
            PinnedStore.save(this, specs);
            buildBoard();
            selectById(newId);
            toast("已更换为 " + a.label);
            return;
        }

        if (hasSpec(newId)) {
            toast("已经有 " + a.label + " 的 VPN 磁贴");
            return;
        }
        TileSpec s = new TileSpec(newId, 2, 2, nextFreeRow(), 0);
        specs.add(s);
        PinnedStore.save(this, specs);
        buildBoard();
        selectById(s.id);
        warnIfOverflow();
        toast("已添加 VPN 快捷磁贴 · " + a.label);
    }

    private List<AppWidgetProviderInfo> installedWidgetProviders() {
        ArrayList<AppWidgetProviderInfo> out = new ArrayList<>();
        if (widgetManager == null) return out;
        try {
            for (AppWidgetProviderInfo info : widgetManager.getInstalledProviders()) {
                if (info == null || info.provider == null) continue;
                if (getPackageName().equals(info.provider.getPackageName())) continue;
                out.add(info);
            }
        } catch (Exception e) {
            android.util.Log.w("YohakuWidget", "list providers failed", e);
        }
        return out;
    }

    private void showWidgetProviderPicker(List<AppWidgetProviderInfo> providers, String title) {
        ArrayList<String> labels = new ArrayList<>();
        float density = getResources().getDisplayMetrics().density;
        for (AppWidgetProviderInfo info : providers) {
            CharSequence label = null;
            try { label = info.loadLabel(pm); } catch (Exception ignored) { Logs.once("MainActivity.java:9962", ignored); }
            String name = label == null ? "" : label.toString().trim();
            if (name.isEmpty()) name = info.provider.flattenToString();
            int minW = Math.round(info.minWidth / density);
            int minH = Math.round(info.minHeight / density);
            labels.add(name + "  ·  " + minW + "×" + minH + "dp");
        }
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setItems(labels.toArray(new String[0]), (d, which) -> addWidget(providers.get(which)))
                .show();
    }

    /** 选择组件后：分配 id → 申请绑定权限 → 配置页 → 落到桌面。 */
    private void addWidget(AppWidgetProviderInfo info) {
        if (widgetHost == null) {
            toast("系统小组件服务不可用");
            return;
        }
        int id;
        try {
            id = widgetHost.allocateAppWidgetId();
        } catch (Exception e) {
            toast("无法分配小组件 id");
            return;
        }
        pendingWidgetId = id;
        pendingWidgetInfo = info;
        pendingBackTileId = null;
        boolean allowed = false;
        try {
            allowed = widgetManager != null
                    && widgetManager.bindAppWidgetIdIfAllowed(id, info.provider);
        } catch (Exception e) {
            android.util.Log.w("YohakuWidget", "bind directly failed", e);
        }
        if (allowed) {
            configureOrCommitWidget(id, info);
            return;
        }
        try {
            Intent bind = new Intent(AppWidgetManager.ACTION_APPWIDGET_BIND);
            bind.putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id);
            bind.putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, info.provider);
            startActivityForResult(bind, REQ_WIDGET_BIND);
        } catch (Exception e) {
            releasePendingWidget();
            toast("无法绑定小组件");
        }
    }

    private void configureOrCommitWidget(int id, AppWidgetProviderInfo info) {
        pendingWidgetId = id;
        pendingWidgetInfo = info;
        if (info != null && info.configure != null) {
            try {
                Intent cfg = new Intent(AppWidgetManager.ACTION_APPWIDGET_CONFIGURE);
                cfg.setComponent(info.configure);
                cfg.putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id);
                startActivityForResult(cfg, REQ_WIDGET_CONFIGURE);
                return;
            } catch (Exception e) {
                android.util.Log.w("YohakuWidget", "configure activity failed", e);
            }
        }
        commitWidget(id, info);
    }

    private void commitWidget(int id, AppWidgetProviderInfo info) {
        if (widgetManager == null) { releasePendingWidget(); return; }
        AppWidgetProviderInfo current = widgetManager.getAppWidgetInfo(id);
        if (current != null) info = current;
        if (info == null || info.provider == null) {
            toast("小组件绑定失败");
            releasePendingWidget();
            return;
        }
        int span;
        int rowSpan;
        float density = getResources().getDisplayMetrics().density;
        int minWdp = Math.round(info.minWidth / density);
        int minHdp = Math.round(info.minHeight / density);
        if ("com.mihoyo.hyperion".equals(info.provider.getPackageName())) {
            // 米游社 300×250dp 是 4×4 活动日历，300×110dp 是 4×2 战绩/工具
            span = 4;
            rowSpan = minHdp >= 180 ? 4 : 2;
        } else {
            span = minWdp >= 250 ? 4 : minWdp >= 170 ? 3 : minWdp >= 110 ? 2 : 1;
            rowSpan = minHdp >= 180 ? 4 : minHdp >= 100 ? 2 : 1;
        }
        span = Math.max(1, Math.min(COLS, span));
        rowSpan = Math.max(1, Math.min(4, rowSpan));
        TileSpec s = new TileSpec("widget_" + id, span, rowSpan, nextFreeRow(), 0);
        s.widgetId = id;
        s.widgetProvider = info.provider.flattenToString();
        pendingWidgetId = -1;
        pendingWidgetInfo = null;
        pendingBackTileId = null;
        specs.add(s);
        PinnedStore.save(this, specs);
        buildBoard();
        selectById(s.id);
        scrollToTile(s.id);
        warnIfOverflow();
        toast("已添加小组件");
    }

    private void scrollToTile(String id) {
        if (startScroll == null || board == null || id == null) return;
        startScroll.postDelayed(() -> {
            try {
                View tile = board.findViewWithTag(id);
                if (tile == null) return;
                float density = getResources().getDisplayMetrics().density;
                int top = Math.max(0, tile.getTop() - Math.round(16 * density));
                startScroll.smoothScrollTo(0, top);
            } catch (Exception ignored) { Logs.once("MainActivity.java:10078", ignored); }
        }, 300);
    }

    private void releasePendingWidget() {
        if (widgetHost != null && pendingWidgetId >= 0) {
            try { widgetHost.deleteAppWidgetId(pendingWidgetId); } catch (Exception ignored) { Logs.once("MainActivity.java:10085", ignored); }
        }
        pendingWidgetId = -1;
        pendingWidgetInfo = null;
        pendingBackTileId = null;
    }

    private void cleanupOrphanWidgets() {
        if (widgetHost == null) return;
        try {
            ArrayList<Integer> known = PinnedStore.allWidgetIds(this);
            int[] bound = widgetHost.getAppWidgetIds();
            if (bound == null) return;
            for (int id : bound) {
                if (!known.contains(id)) {
                    try { widgetHost.deleteAppWidgetId(id); } catch (Exception ignored) { Logs.once("MainActivity.java:10100", ignored); }
                }
            }
        } catch (Exception e) {
            android.util.Log.w("YohakuWidget", "cleanup orphan widgets failed", e);
        }
    }

    private void releaseWidget(TileSpec s) {
        if (s == null) return;
        if (s.isWidget() && widgetHost != null) {
            try { widgetHost.deleteAppWidgetId(s.widgetId); } catch (Exception ignored) { Logs.once("MainActivity.java:10111", ignored); }
            s.widgetId = -1;
            s.widgetProvider = "";
        }
        releaseBackWidget(s);
    }

    /** 只解除应用磁贴背面的组件，保留正面游戏磁贴 */
    private void releaseBackWidget(TileSpec s) {
        if (s == null) return;
        int id = s.backWidgetId;
        s.backWidgetId = -1;
        s.backWidgetProvider = "";
        if (id >= 0 && widgetHost != null) {
            try { widgetHost.deleteAppWidgetId(id); } catch (Exception ignored) { Logs.once("MainActivity.java:10125", ignored); }
        }
    }

    /** 释放这批磁贴里的 widgetId：清空/重置/换布局时必须调用，否则组件实例继续推送更新 */
    private void releaseWidgetsOf(ArrayList<TileSpec> list) {
        if (list == null) return;
        for (TileSpec t : list) if (t != null) releaseWidget(t);
    }

    /** 三个米游社游戏：只按包名/名称识别，不绑定某个渠道或某个机型。 */
    private int gameKindOf(String pkg, String label) {
        String p = pkg == null ? "" : pkg.toLowerCase(java.util.Locale.ROOT);
        String l = label == null ? "" : label;
        String ll = l.toLowerCase(java.util.Locale.ROOT);
        if (p.equals("com.mihoyo.yuanshen") || p.contains("genshinimpact")) return GAME_GENSHIN;
        if (p.equals("com.mihoyo.hkrpg") || p.startsWith("com.mihoyo.hkrpg.")
                || p.contains("hkrpg")) return GAME_STARRAIL;
        if (p.equals("com.mihoyo.nap") || p.startsWith("com.mihoyo.nap.")
                || p.startsWith("com.hoyoverse.nap")) return GAME_NAPRO;
        if (l.contains("原神") || ll.contains("genshin")) return GAME_GENSHIN;
        if (l.contains("星穹") || l.contains("星铁") || ll.contains("star rail")
                || ll.contains("starrail")) return GAME_STARRAIL;
        if (l.contains("绝区零") || ll.contains("zenless") || ll.contains("zzz")) return GAME_NAPRO;
        return GAME_NONE;
    }

    /** 对应游戏的米游社 4×2 战绩 provider */
    private String gameWidgetProvider(int kind) {
        switch (kind) {
            case GAME_GENSHIN: return W_GENSHIN;
            case GAME_STARRAIL: return W_STARRAIL;
            case GAME_NAPRO: return W_NAPRO;
            default: return null;
        }
    }

    private AppWidgetProviderInfo findWidgetProvider(String flattened) {
        if (flattened == null) return null;
        for (AppWidgetProviderInfo info : installedWidgetProviders()) {
            if (info.provider != null && flattened.equals(info.provider.flattenToString())) return info;
        }
        return null;
    }

    private boolean hasMihoyoGameProvider() {
        return findWidgetProvider(W_GENSHIN) != null
                || findWidgetProvider(W_STARRAIL) != null
                || findWidgetProvider(W_NAPRO) != null;
    }

    /** 4×2 组件至少需要 4 列 × 2 行；手机上 4 列、平板上 4 列都满足。 */
    private boolean canHostGameWidget(TileSpec s) {
        return s != null && s.span >= Math.min(4, COLS) && s.rowSpan >= 2;
    }

    private boolean hasHostableGameTile() {
        for (TileSpec s : specs) {
            if (s == null || s.isWidget() || !canHostGameWidget(s)) continue;
            AppInfo a = findApp(s.id);
            if (gameKindOf(s.id, a == null ? "" : a.label) != GAME_NONE) return true;
        }
        return false;
    }

    private boolean isHyperionProvider(ComponentName cn) {
        return cn != null && HYPERION_PKG.equals(cn.getPackageName());
    }

    private boolean isHyperionProvider(String flattened) {
        return flattened != null && flattened.startsWith(HYPERION_PKG + "/");
    }

    /**
     * 自动把三个游戏磁贴的 4×2 米游社组件补到背面。
     * force=true 时重新分配 id（用于「重新关联」），但只有新绑定成功后才释放旧 id。
     * 返回已关联的游戏磁贴数量。
     */
    private int ensureGameWidgetBacks(boolean force) {
        if (widgetHost == null || widgetManager == null) return 0;
        int paired = 0;
        boolean changed = false;
        List<AppWidgetProviderInfo> providers = installedWidgetProviders();
        for (TileSpec s : specs) {
            if (s == null || s.isWidget()) continue;
            AppInfo a = findApp(s.id);
            int kind = gameKindOf(s.id, a == null ? "" : a.label);
            if (kind == GAME_NONE) continue;
            if (!canHostGameWidget(s)) continue;
            String expected = gameWidgetProvider(kind);
            AppWidgetProviderInfo info = null;
            for (AppWidgetProviderInfo p : providers) {
                if (p.provider != null && expected.equals(p.provider.flattenToString())) {
                    info = p;
                    break;
                }
            }
            if (info == null) continue;

            if (!force && s.hasBackWidget()) {
                AppWidgetProviderInfo cur = widgetManager.getAppWidgetInfo(s.backWidgetId);
                if (cur != null && cur.provider != null && expected.equals(cur.provider.flattenToString())) {
                    paired++;
                    continue;
                }
                releaseBackWidget(s);
                changed = true;
            }

            int id;
            try {
                id = widgetHost.allocateAppWidgetId();
            } catch (Exception e) {
                continue;
            }
            boolean allowed = false;
            try {
                allowed = widgetManager.bindAppWidgetIdIfAllowed(id, info.provider);
            } catch (Exception e) {
                android.util.Log.w("YohakuWidget", "bind game back failed", e);
            }
            if (!allowed) {
                try { widgetHost.deleteAppWidgetId(id); } catch (Exception ignored) { Logs.once("MainActivity.java:10247", ignored); }
                // force 重绑失败时保留旧链接，避免「修复」反而把能用的组件弄丢
                if (force && s.hasBackWidget()) paired++;
                continue;
            }
            int old = s.backWidgetId;
            s.backWidgetId = id;
            s.backWidgetProvider = info.provider.flattenToString();
            if (old >= 0 && old != id) {
                try { widgetHost.deleteAppWidgetId(old); } catch (Exception ignored) { Logs.once("MainActivity.java:10256", ignored); }
            }
            changed = true;
            paired++;
        }
        if (changed) PinnedStore.save(this, specs);
        return paired;
    }

    /** 长按游戏磁贴 →「关联米游社战绩组件」：直绑失败时走系统绑定页。 */
    private void requestGameWidgetBack(TileSpec s, boolean force) {
        if (s == null) return;
        if (widgetHost == null || widgetManager == null) {
            toast("系统小组件服务不可用");
            return;
        }
        AppInfo a = findApp(s.id);
        int kind = gameKindOf(s.id, a == null ? "" : a.label);
        String expected = gameWidgetProvider(kind);
        if (expected == null) {
            toast("这个磁贴不是原神/星穹铁道/绝区零");
            return;
        }
        if (!canHostGameWidget(s)) {
            toast("先把游戏磁贴改成宽版 4×2，再关联米游社战绩");
            return;
        }
        if (!force && s.hasBackWidget()) {
            toggleGameWidgetBack(findTileView(s.id));
            return;
        }
        AppWidgetProviderInfo info = findWidgetProvider(expected);
        if (info == null) {
            toast("米游社没有提供这个游戏的 4×2 战绩组件");
            return;
        }
        int id;
        try {
            id = widgetHost.allocateAppWidgetId();
        } catch (Exception e) {
            toast("无法分配小组件 id");
            return;
        }
        pendingWidgetId = id;
        pendingWidgetInfo = info;
        pendingBackTileId = s.id;
        boolean allowed = false;
        try {
            allowed = widgetManager.bindAppWidgetIdIfAllowed(id, info.provider);
        } catch (Exception e) {
            android.util.Log.w("YohakuWidget", "bind game back directly failed", e);
        }
        if (allowed) {
            commitBackWidget(s.id, id, info);
            return;
        }
        try {
            Intent bind = new Intent(AppWidgetManager.ACTION_APPWIDGET_BIND);
            bind.putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id);
            bind.putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, info.provider);
            startActivityForResult(bind, REQ_WIDGET_BIND_BACK);
        } catch (Exception e) {
            releasePendingWidget();
            toast("无法绑定米游社战绩组件");
        }
    }

    private void commitBackWidget(String tileId, int id, AppWidgetProviderInfo info) {
        TileSpec s = tileId == null ? null : specById(tileId);
        if (s == null) {
            releasePendingWidget();
            return;
        }
        if (widgetManager == null) { releasePendingWidget(); return; }
        AppWidgetProviderInfo current = widgetManager.getAppWidgetInfo(id);
        if (current != null) info = current;
        if (info == null || info.provider == null || !isHyperionProvider(info.provider)) {
            releasePendingWidget();
            toast("小组件绑定失败");
            return;
        }
        AppInfo a = findApp(s.id);
        int kind = gameKindOf(s.id, a == null ? "" : a.label);
        String expected = gameWidgetProvider(kind);
        if (expected != null && !expected.equals(info.provider.flattenToString())) {
            releasePendingWidget();
            toast("绑定到的不是这个游戏的战绩组件");
            return;
        }
        int old = s.backWidgetId;
        s.backWidgetId = id;
        s.backWidgetProvider = info.provider.flattenToString();
        if (old >= 0 && old != id && widgetHost != null) {
            try { widgetHost.deleteAppWidgetId(old); } catch (Exception ignored) { Logs.once("MainActivity.java:10349", ignored); }
        }
        pendingWidgetId = -1;
        pendingWidgetInfo = null;
        pendingBackTileId = null;
        PinnedStore.save(this, specs);
        buildBoard();
        toast("已关联米游社战绩，翻面即可查看");
    }

    private void repairGameWidgetBacks() {
        int paired = ensureGameWidgetBacks(true);
        if (paired > 0) {
            buildBoard();
            toast("已重新关联 " + paired + " 个游戏的战绩组件");
        } else {
            toast("未找到可关联的游戏磁贴或米游社组件");
        }
    }

    private TileView findTileView(String id) {
        View v = board == null ? null : board.findViewWithTag(id);
        return v instanceof TileView ? (TileView) v : null;
    }

    /** 长按菜单「翻到米游社战绩 / 翻回游戏封面」；手动查看时随机翻面暂停 14 秒。 */
    private void toggleGameWidgetBack(TileView tv) {
        if (tv == null) return;
        if (tv.isBackShown()) {
            hideGameWidgetBack(true);
            return;
        }
        showGameWidgetBack(tv);
    }

    private void showGameWidgetBack(TileView tv) {
        if (tv == null) return;
        TileSpec s = specById((String) tv.getTag());
        if (s == null || !s.hasBackWidget() || !tv.hasBackWidgetView()) {
            toast("这个游戏磁贴还没有关联米游社战绩组件");
            return;
        }
        if (flippedTile != null && flippedTile != tv) flippedTile.setFlipped(false);
        applyBackFace(tv);
        flippedTile = tv;
        gameBackTile = tv;
        gameBackShowing = true;
        flipHoldUntil = 0L;
        if (!tv.isBackShown()) tv.setFlipped(true);
        if (gameBackEnd != null) ui.removeCallbacks(gameBackEnd);
        gameBackEnd = () -> {
            gameBackShowing = false;
            gameBackEnd = null;
            if (tv.isBackShown()) tv.setFlipped(false);
            if (flippedTile == tv) flippedTile = null;
            gameBackTile = null;
        };
        ui.postDelayed(gameBackEnd, 14000L);
    }

    private void hideGameWidgetBack(boolean flipFront) {
        if (gameBackEnd != null) ui.removeCallbacks(gameBackEnd);
        gameBackEnd = null;
        gameBackShowing = false;
        TileView tv = gameBackTile;
        if (tv == null && flippedTile != null && flippedTile.isBackShown()) tv = flippedTile;
        gameBackTile = null;
        flipHoldUntil = 0L;
        if (flipFront && tv != null && tv.isBackShown()) tv.setFlipped(false);
        if (flippedTile == tv) flippedTile = null;
    }

    private String widgetLabel(TileSpec s) {        if (s == null || widgetManager == null || !s.isWidget()) return "小组件";
        AppWidgetProviderInfo info = widgetManager.getAppWidgetInfo(s.widgetId);
        if (info == null) return "小组件";
        try {
            CharSequence l = info.loadLabel(pm);
            return l == null || l.length() == 0 ? "小组件" : l.toString();
        } catch (Exception e) {
            return "小组件";
        }
    }

    private boolean hasSpec(String id) {
        for (TileSpec t : specs) if (id.equals(t.id)) return true;
        return false;
    }

    /** 磁贴背景色预设：0=默认强调色，其余为 ARGB */
    private static final int[] TILE_BG_COLORS = {
            0, 0xFFD80073, 0xFFE91E63, 0xFFFF5252, 0xFFFF9100,
            0xFFFFD600, 0xFF69F0AE, 0xFF00B8D4, 0xFF2979FF,
            0xFF7C4DFF, 0xFF424242, 0xFF1A1A1A
    };
    private static final String[] TILE_BG_NAMES = {
            "默认（图标色）", "品红", "玫红", "红", "橙", "黄",
            "绿", "青", "蓝", "紫", "深灰", "黑"
    };

    /** 更改磁贴背景色：预设色板 -> 即时预览并落盘 */
    private void pickTileBg(TileSpec sel) {
        if (sel == null) return;
        final String id = sel.id;
        new AlertDialog.Builder(this)
                .setTitle("磁贴背景色")
                .setItems(TILE_BG_NAMES, (d, w) -> {
                    TileSpec s = specById(id);
                    if (s == null) return;
                    s.bgColor = TILE_BG_COLORS[w];
                    PinnedStore.save(this, specs);
                    View v = childById(id);
                    if (v instanceof TileView) {
                        AppInfo a = findApp(id);
                        ((TileView) v).setTileColor(s.bgColor != 0
                                ? s.bgColor : (a != null ? tintOf(a) : ACCENT));
                    }
                    toast("背景 · " + TILE_BG_NAMES[w]);
                })
                .show();
    }

    /** 恢复被删的系统磁贴：时钟 4×2、电量 2×2，放到末尾空行 */
    /** 添加 2×4 的透明 AI 小组件；不占用普通磁贴的图标/边框逻辑 */
    private void addAiTile() {
        addAiTileInternal(true);
    }

    private boolean addAiTileInternal(boolean announce) {
        TileSpec existing = null;
        for (TileSpec t : specs) if (t.isAi()) { existing = t; break; }
        if (existing != null) {
            if (existing.span == 2 && existing.rowSpan == 4) {
                if (announce) toast("AI 小组件已经在桌面上了");
                return false;
            }
            // 旧版本可能留下 1×4 的 AI 磁贴：先移除，再按 2×4 重新找位置。
            specs.remove(existing);
        }
        boolean[][] occ = new boolean[400][COLS];
        for (TileSpec t : specs) markOcc(occ, t);
        int[] p = firstFree(occ, 2, 4);
        if (p[0] >= 396 || !fits(occ, p[0], p[1], 2, 4)) {
            // 桌面很满时不硬塞进已有空隙：放到最底部新起一行，保证 2×4 完整
            p = new int[]{Math.min(396, maxRowOf(specs)), 0};
        }
        TileSpec s = new TileSpec(TileSpec.AI_ID, 2, 4, p[0], p[1]);
        specs.add(s);
        PinnedStore.save(this, specs);
        buildBoard();
        if (announce) {
            selectById(s.id);
            toast("已添加 AI 小组件 · 长按可配置接口");
        }
        return true;
    }

    /** 旧布局里的 AI 可能被存成 1×4；启动时统一纠正成 2×4，并重新找不重叠的位置。 */
    private void normalizeAiTile() {
        TileSpec ai = null;
        for (TileSpec t : specs) if (t.isAi()) { ai = t; break; }
        if (ai == null) return;
        if (ai.span == 2 && ai.rowSpan == 4) {
            if (ai.col > Math.max(0, COLS - 2)) ai.col = Math.max(0, COLS - 2);
            return;
        }
        specs.remove(ai);
        boolean[][] occ = new boolean[400][COLS];
        for (TileSpec t : specs) markOcc(occ, t);
        int[] p = firstFree(occ, 2, 4);
        if (p[0] >= 396 || !fits(occ, p[0], p[1], 2, 4)) {
            p = new int[]{Math.min(396, maxRowOf(specs)), 0};
        }
        TileSpec s = new TileSpec(TileSpec.AI_ID, 2, 4, p[0], p[1]);
        specs.add(s);
        PinnedStore.save(this, specs);
        android.util.Log.i("YohakuAI", "normalize AI tile " + ai.span + "x" + ai.rowSpan
                + " -> 2x4 @" + p[0] + "," + p[1]);
    }

    /** 新版本首次启动给现有桌面补一个 AI 小组件；用户删掉后不再自动加回 */
    private void ensureAiTileSeeded() {
        SharedPreferences p = getSharedPreferences("yohaku_ai", MODE_PRIVATE);
        if (p.getBoolean("seeded_v1", false)) return;
        if (!hasSpec(TileSpec.AI_ID)) addAiTileInternal(false);
        if (hasSpec(TileSpec.AI_ID)) p.edit().putBoolean("seeded_v1", true).apply();
    }

    private void addSystemTile(String id, String label) {
        if (hasSpec(id)) { toast(label + "磁贴已存在"); return; }
        int span = "clock".equals(id) ? 4 : 2;
        TileSpec s = new TileSpec(id, span, 2, nextFreeRow(), 0);
        specs.add(s);
        PinnedStore.save(this, specs);
        buildBoard();
        selectById(s.id);
        warnIfOverflow();
        toast("已恢复" + label + "磁贴");
    }

    /** 新增图片 / 视频磁贴的尺寸：竖版 2×4 / 横版 4×2 */
    private void pickPicSize(boolean video) {
        new AlertDialog.Builder(this)
                .setTitle(video ? "视频磁贴尺寸（单个视频）" : "图片磁贴尺寸")
                .setItems(new String[]{"竖版（2×4）", "横版（4×2）"}, (d, w) -> {
                    picNewSpan = (w == 0) ? 2 : 4;
                    picNewRowSpan = (w == 0) ? 4 : 2;
                    pickPicture(video ? REQ_VIDEO_ADD : REQ_PIC_ADD);
                })
                .show();
    }

    private void pickPicture(int req) {
        boolean video = req == REQ_VIDEO_ADD || req == REQ_VIDEO_EDIT;
        Intent i = new Intent(Intent.ACTION_GET_CONTENT);
        i.setType(video ? "video/*" : "image/*");
        i.addCategory(Intent.CATEGORY_OPENABLE);
        if (video) {
            // 视频磁贴只允许一个视频：系统选择器也关掉多选
            i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, false);
            i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"video/*"});
        } else {
            // 图片磁贴只选图片，可多选做轮播；不会再混进视频
            i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"image/*"});
        }
        startActivityForResult(Intent.createChooser(i,
                video ? "选择 1 个视频" : "选择图片"), req);
    }

    /** 相册选中项存进私有目录：图片转 jpg，视频原样复制；返回绝对路径 */
    private String saveMedia(Uri uri) {
        String type = null;
        try { type = getContentResolver().getType(uri); } catch (Exception ignored) { Logs.once("MainActivity.java:10581", ignored); }
        boolean video = type != null && type.startsWith("video/");
        if (!video) {
            // 有些机型的 mime 缺失，再按文件名兜一次
            String n = uri.getLastPathSegment();
            if (n != null) {
                String low = n.toLowerCase(Locale.ROOT);
                video = low.endsWith(".mp4") || low.endsWith(".mov") || low.endsWith(".webm")
                        || low.endsWith(".mkv") || low.endsWith(".3gp") || low.endsWith(".m4v");
            }
        }
        if (!video) return savePic(uri);

        String ext = ".mp4";
        if (type != null) {
            if (type.contains("webm")) ext = ".webm";
            else if (type.contains("matroska")) ext = ".mkv";
            else if (type.contains("3gpp")) ext = ".3gp";
            else if (type.contains("quicktime")) ext = ".mov";
        }
        String name = "vid_" + System.currentTimeMillis() + ext;
        try {
            java.io.InputStream in = getContentResolver().openInputStream(uri);
            java.io.File outFile = new java.io.File(getFilesDir(), name);
            java.io.FileOutputStream out = new java.io.FileOutputStream(outFile);
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            in.close();
            out.close();
            return outFile.getAbsolutePath();
        } catch (Exception e) {
            return null;
        }
    }

    /** 路径是不是视频（图片磁贴素材可能是图片也可能是视频） */
    private boolean isVideoPath(String path) {
        if (path == null) return false;
        String n = path.toLowerCase(Locale.ROOT);
        return n.endsWith(".mp4") || n.endsWith(".mov") || n.endsWith(".webm")
                || n.endsWith(".mkv") || n.endsWith(".3gp") || n.endsWith(".m4v")
                || n.endsWith(".avi") || n.endsWith(".ts");
    }

    /** 处理选图/选视频返回：图片可多选，视频只取 1 个；两者互不混用 */
    private void handlePickedPictures(Intent data, int requestCode) {
        boolean videoOnly = requestCode == REQ_VIDEO_ADD || requestCode == REQ_VIDEO_EDIT;
        boolean isEdit = requestCode == REQ_PIC_EDIT || requestCode == REQ_VIDEO_EDIT;

        ArrayList<String> paths = new ArrayList<>();
        if (data.getClipData() != null) {
            int n = data.getClipData().getItemCount();
            int max = videoOnly ? 1 : 12;
            for (int k = 0; k < n && k < max; k++) {
                String p = saveMedia(data.getClipData().getItemAt(k).getUri());
                if (p != null) paths.add(p);
            }
        } else if (data.getData() != null) {
            String p = saveMedia(data.getData());
            if (p != null) paths.add(p);
        }

        // 系统选择器已经按 MIME 过滤；这里再兜一层，防止个别 ROM 返回混合类型
        ArrayList<String> filtered = new ArrayList<>();
        for (String p : paths) {
            if (isVideoPath(p) == videoOnly) filtered.add(p);
        }
        paths = filtered;
        if (paths.isEmpty()) {
            toast(videoOnly ? "请选择一个视频" : "请选择图片");
            return;
        }
        if (videoOnly && paths.size() > 1) {
            paths = new ArrayList<>(paths.subList(0, 1));
        }

        String kinds = videoOnly ? "视频" : "图片";
        String unit = videoOnly ? " 个视频" : " 张图片";

        if (isEdit && picTargetId != null) {
            TileSpec s = specById(picTargetId);
            if (s != null && s.isPicture()) {
                // 更换图片 / 更换视频都是替换，不是追加：旧素材留在第一张会导致
                // 用户选了视频、桌面却继续显示旧图片。
                s.pics.clear();
                s.pics.addAll(paths);
                picIndex.put(s.id, 0);
                PinnedStore.save(this, specs);
                buildBoard();
                updateAnimPlayback();
                toast("已更换为 " + paths.size() + unit);
            }
        } else {
            TileSpec s = new TileSpec("pic_" + System.currentTimeMillis(),
                    picNewSpan, picNewRowSpan, nextFreeRow(), 0);
            s.pics.addAll(paths);
            specs.add(s);
            picIndex.put(s.id, 0);
            PinnedStore.save(this, specs);
            buildBoard();
            selectById(s.id);   // 添加后自动选中，工具栏立刻显示「竖版/横版」，方便接着改尺寸
            updateAnimPlayback();
            warnIfOverflow();
            toast("已添加" + kinds + "磁贴 · " + paths.size() + unit);
        }
        picTargetId = null;
        startPicRotate();
    }

    /** 找一个空闲的落点行（在现有磁贴下方） */
    private int nextFreeRow() {
        int max = 0;
        for (TileSpec s : specs) max = Math.max(max, s.row + s.rowSpan);
        return max;
    }

    private void togglePin(AppInfo a) {
        // 移除该应用的全部磁贴（含历史遗留重复），保证桌面最多一个
        boolean had = specs.removeIf(t -> t.id.equals(a.pkg));
        if (had) {
            toast("已取消固定");
        } else {
            boolean[][] occ = new boolean[400][COLS];
            int maxRow = 0;
            for (TileSpec t : specs) {
                markOcc(occ, t);
                maxRow = Math.max(maxRow, t.row + t.rowSpan);
            }
            int[] p = firstFree(occ, 1, 1);
            if (p[0] < maxRow) p = new int[]{maxRow, 0};
            specs.add(new TileSpec(a.pkg, 1, 1, p[0], p[1]));
            toast("已固定到桌面");
        }
        PinnedStore.save(this, specs);
        buildBoard();
        buildAppList(lastQuery);
        warnIfOverflow();
    }

    // ================= 应用列表 =================

    /** 列表项：type 0 = 字母带，1 = 一行 3 个应用 */
    static class AppItem {
        int type;
        String letter;
        final ArrayList<AppInfo> apps = new ArrayList<>();
    }

    static class CellHolder {
        ImageView icon;
        TextView name;
        TextView element;
        View dot;        // 编辑态：已固定的小方块
        TextView check;  // 多选态：右上角勾选圈
        AppInfo app;     // 当前绑定的应用；点击/长按监听复用，避免每次绑定新建 lambda
    }

    private boolean isPinned(String pkg) {
        for (TileSpec t : specs) if (t.id.equals(pkg)) return true;
        return false;
    }

    private void buildAppList(String q) {
        lastQuery = q == null ? "" : q;
        // 若娜瓦皮肤：不建旧列表项，直接让命之座星图重扫数据
        if (ronovaSkin && ronovaApps != null) {
            ronovaApps.refreshData();
            return;
        }
        // 空月之歌皮肤：同样不建旧列表，交给月面星图刷新
        if (moonSkin && moonApps != null) {
            moonApps.setQuery(lastQuery);
            moonApps.refreshData();
            return;
        }
        String query = lastQuery.trim().toLowerCase(Locale.ROOT);

        appItems.clear();
        String last = null;
        AppItem row = null;
        for (AppInfo a : allApps) {
            if (!query.isEmpty()
                    && !a.label.toLowerCase(Locale.ROOT).contains(query)
                    && !a.pkg.contains(query)) continue;

            if (query.isEmpty() && !a.initial.equals(last)) {
                AppItem head = new AppItem();
                head.type = 0;
                head.letter = a.initial;
                appItems.add(head);
                last = a.initial;
                row = null;
            }
            if (row == null || row.apps.size() >= 3) {
                row = new AppItem();
                row.type = 1;
                row.letter = a.initial;
                appItems.add(row);
            }
            last = a.initial;
            row.apps.add(a);
        }

        if (listTitle != null && !multiSelect) {
            listTitle.setText(editing ? "固定磁贴 · 点一下切换" : "全部应用");
        }
        if (appAdapter != null) appAdapter.notifyDataSetChanged();
        if (letterRail != null) {
            ArrayList<String> rail = new ArrayList<>();
            if (query.isEmpty()) {
                for (AppItem it : appItems) {
                    if (it.type == 0 && !it.letter.isEmpty() && !rail.contains(it.letter)) {
                        rail.add(it.letter);
                    }
                }
            }
            letterRail.setLetters(rail);
        }
        if (stickyLetter != null) {
            stickyLetter.update(
                    appItems.isEmpty() ? "" : appItems.get(0).letter,
                    query.isEmpty() && !appItems.isEmpty());
        }
        if (appItems.isEmpty()) {
            AppItem empty = new AppItem();
            empty.type = 0;
            empty.letter = "";
            appItems.add(empty);
        }
    }

    private class AppAdapter extends BaseAdapter {
        @Override public int getCount() { return appItems.size(); }

        @Override public Object getItem(int position) { return appItems.get(position); }

        @Override public long getItemId(int position) { return position; }

        @Override public int getViewTypeCount() { return 2; }

        @Override public int getItemViewType(int position) {
            return appItems.get(position).type;
        }

        @Override public boolean isEnabled(int position) { return false; }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            AppItem item = appItems.get(position);
            if (item.type == 0) {
                LinearLayout box;
                if (convertView instanceof LinearLayout) {
                    box = (LinearLayout) convertView;
                } else {
                    box = buildLetterRow();
                }
                TextView t = (TextView) box.getChildAt(0);
                t.setText(item.letter);
                t.setVisibility(item.letter.isEmpty() ? View.INVISIBLE : View.VISIBLE);
                View line = box.getChildAt(1);
                line.setVisibility(item.letter.isEmpty() ? View.INVISIBLE : View.VISIBLE);
                return box;
            }

            LinearLayout rowView;
            if (convertView instanceof LinearLayout) {
                rowView = (LinearLayout) convertView;
            } else {
                rowView = buildCellRow();
            }
            for (int i = 0; i < 3; i++) {
                View cell = rowView.getChildAt(i);
                if (i < item.apps.size()) {
                    cell.setVisibility(View.VISIBLE);
                    bindCell(cell, item.apps.get(i));
                } else {
                    cell.setVisibility(View.INVISIBLE);
                }
            }
            return rowView;
        }
    }

    private LinearLayout buildLetterRow() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setPadding(dp(16), dp(8), dp(16), dp(2));

        TextView t = new TextView(this);
        boolean lightApps = appsLightSurface();
        t.setTextColor(lightApps ? (candySkin ? 0xFF2457F5 : 0xFFB03060)
                : (ronovaSkin ? 0xFFC8102E : (lightSkin ? 0xFF2457F5 : (pixelSkin ? 0xFFFF2E88 : (candySkin ? 0xFF2457F5 : ACCENT)))));
        t.setTextSize(TypedValue.COMPLEX_UNIT_DIP, ronovaSkin ? 13 : 10);
        t.setLetterSpacing(ronovaSkin ? 0.30f : 0.2f);
        if (ronovaSkin && !lightApps) t.setShadowLayer(dp(8), 0, 0, 0x66C8102E);
        box.addView(t);

        View line = new View(this);
        line.setBackgroundColor(lightApps ? (candySkin ? 0x332457F5 : 0x66B03060)
                : (ronovaSkin ? 0x66C8102E : (lightSkin ? 0xFFE2E8F0 : (pixelSkin ? 0xFF2E2B52 : (candySkin ? 0xFFE2E8F0 : 0x24FFFFFF)))));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(1), 1f);
        lp.leftMargin = dp(8);
        box.addView(line, lp);
        return box;
    }

    private LinearLayout buildCellRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(dp(6), 0, dp(6), 0);
        row.setLayoutParams(new AbsListView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(ronovaSkin ? 94 : 80)));
        for (int i = 0; i < 3; i++) {
            row.addView(buildCell());
        }
        return row;
    }

    private View buildCell() {
        LinearLayout cell = new LinearLayout(this);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setGravity(Gravity.CENTER_HORIZONTAL);
        cell.setPadding(dp(3), dp(4), dp(3), dp(2));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        cell.setLayoutParams(clp);

        CellHolder h = new CellHolder();

        FrameLayout iconWrap = new FrameLayout(this);
        h.icon = new ImageView(this);
        iconWrap.addView(h.icon, new FrameLayout.LayoutParams(dp(40), dp(40)));
        LinearLayout.LayoutParams wrapLp = new LinearLayout.LayoutParams(dp(40), dp(40));
        wrapLp.gravity = Gravity.CENTER_HORIZONTAL;

        h.dot = new View(this);
        GradientDrawable g = new GradientDrawable();
        g.setColor(ACCENT);
        g.setCornerRadius(dp(1.5f));
        h.dot.setBackground(g);
        FrameLayout.LayoutParams dlp = new FrameLayout.LayoutParams(dp(9), dp(9));
        dlp.gravity = Gravity.TOP | Gravity.RIGHT;
        iconWrap.addView(h.dot, dlp);
        h.dot.setVisibility(View.GONE);

        // 多选态右上角勾选圈：默认空心，选中变实心品红底白勾
        h.check = new TextView(this);
        h.check.setText("✓");
        h.check.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11);
        h.check.setTextColor(0xFFFFFFFF);
        h.check.setGravity(Gravity.CENTER);
        h.check.setPadding(0, dp(1), 0, 0);
        FrameLayout.LayoutParams checkLp = new FrameLayout.LayoutParams(dp(19), dp(19));
        checkLp.gravity = Gravity.TOP | Gravity.RIGHT;
        checkLp.rightMargin = dp(1);
        iconWrap.addView(h.check, checkLp);
        h.check.setVisibility(View.GONE);

        cell.addView(iconWrap, wrapLp);

        boolean lightApps = appsLightSurface();
        h.name = (ronovaSkin && !lightApps) ? new OutlineTextView(this, 0.45f, 0xF0060407) : new TextView(this);
        h.name.setTextColor(lightApps ? (candySkin ? 0xFF0F172A : 0xFF3A2430)
                : (ronovaSkin ? 0xFFEADFD8 : (lightSkin ? 0xFF0F172A : (pixelSkin ? 0xFFE9E6FF : (candySkin ? 0xFF0F172A : 0xFFFFFFFF)))));
        h.name.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 11);
        h.name.setGravity(Gravity.CENTER);
        h.name.setMaxLines(2);
        h.name.setEllipsize(TextUtils.TruncateAt.END);
        h.name.setLineSpacing(0, 1.1f);
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        nlp.topMargin = dp(4);
        cell.addView(h.name, nlp);

        h.element = ronovaSkin ? new OutlineTextView(this, 0.35f, 0xF0060407) : new TextView(this);
        h.element.setTextSize(TypedValue.COMPLEX_UNIT_DIP, ronovaSkin ? 8.2f : 7.5f);
        h.element.setGravity(Gravity.CENTER);
        h.element.setLetterSpacing(0.20f);
        h.element.setSingleLine(true);
        h.element.setVisibility(View.GONE);
        cell.addView(h.element, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        cell.setTag(h);

        // 点击/长按监听只建一次：ListView 复用行时只换 h.app，不再每格每帧 new lambda。
        cell.setOnClickListener(v -> {
            AppInfo a = h.app;
            if (a == null) return;
            // 滑动切页/捏合后的残余抬手不算点击（多选态之外，误开 App 的主要来源）
            if (!multiSelect && System.currentTimeMillis() < suppressTapUntil) return;
            if (multiSelect) {
                togglePicked(a.pkg);
            } else if (editing) {
                togglePin(a);
            } else {
                launch(a);
            }
        });
        cell.setOnLongClickListener(v -> {
            AppInfo a = h.app;
            if (a == null) return true;
            if (!multiSelect) {
                enterMultiSelect(a.pkg);
            } else {
                togglePicked(a.pkg);
            }
            return true;
        });
        return cell;
    }

    private void bindCell(View cell, AppInfo a) {
        CellHolder h = (CellHolder) cell.getTag();
        h.app = a;
        boolean lightApps = appsLightSurface();
        bindAppListIcon(h, a);
        h.name.setText(a.label);
        int elem = ronovaSkin ? elementOf(a) : -1;
        if (elem >= 0) {
            if (h.element.getVisibility() != View.VISIBLE) h.element.setVisibility(View.VISIBLE);
            h.element.setText(RONOVA_ELEMENTS[elem]);
            h.element.setTextColor(lightApps ? 0xFF8A5A00 : 0xFFE8B44A);
        } else if (h.element.getVisibility() != View.GONE) {
            h.element.setVisibility(View.GONE);
        }
        // 普通桌面态不显示固定小方块，避免每格每帧都遍历一遍桌面磁贴
        if (editing && !multiSelect) {
            h.dot.setVisibility(isPinned(a.pkg) ? View.VISIBLE : View.GONE);
        } else if (h.dot.getVisibility() != View.GONE) {
            h.dot.setVisibility(View.GONE);
        }

        // ===== 多选态渲染 =====
        if (multiSelect) {
            if (h.check.getVisibility() != View.VISIBLE) h.check.setVisibility(View.VISIBLE);
            boolean picked = pickedPkgs.contains(a.pkg);
            GradientDrawable ring = new GradientDrawable();
            ring.setShape(GradientDrawable.OVAL);
            ring.setStroke(dp(1.5f), 0xB0FFFFFF);
            if (picked) {
                ring.setColor(ACCENT);
                ring.setStroke(dp(1.5f), ACCENT);
                h.check.setTextColor(0xFFFFFFFF);
            } else {
                // 多选同时服务于「添加」和「卸载」：已固定在桌面的应用也允许勾选，
                // 点「添加」时会自动跳过，点「卸载」时可以正常移除。
                ring.setColor(0x33000000);
                ring.setStroke(dp(1.5f), 0xB0FFFFFF);
                h.check.setTextColor(0x00000000); // 空心：勾透明
            }
            h.check.setBackground(ring);
        } else if (h.check.getVisibility() != View.GONE) {
            h.check.setVisibility(View.GONE);
        }
    }

    // ================= 多选添加磁贴 =================

    private void enterMultiSelect(String firstPkg) {
        multiSelect = true;
        pickedPkgs.clear();
        if (firstPkg != null && !getPackageName().equals(firstPkg)) pickedPkgs.add(firstPkg);
        if (multiBar != null) multiBar.setVisibility(View.VISIBLE);
        if (listTitle != null) listTitle.setText("选择应用");
        if (searchBox != null) searchBox.setHint("搜索应用（多选）");
        updateMultiBar();
        if (appAdapter != null) appAdapter.notifyDataSetChanged();
    }

    private void exitMultiSelect() {
        multiSelect = false;
        pickedPkgs.clear();
        uninstallQueue.clear();
        uninstallInFlight = false;
        if (multiBar != null) multiBar.setVisibility(View.GONE);
        if (listTitle != null) {
            listTitle.setText(editing ? "固定磁贴 · 点一下切换" : "全部应用");
        }
        if (searchBox != null) searchBox.setHint("搜应用");
        if (appAdapter != null) appAdapter.notifyDataSetChanged();
    }

    private void togglePicked(String pkg) {
        if (pickedPkgs.contains(pkg)) pickedPkgs.remove(pkg);
        else pickedPkgs.add(pkg);
        updateMultiBar();
        if (appAdapter != null) appAdapter.notifyDataSetChanged();
    }

    private void toggleSelectAll() {
        // 只勾选当前列表里可见的应用；全选状态再点一次清空
        int selectable = 0;
        for (AppItem it : appItems) {
            if (it.type != 1) continue;
            for (AppInfo a : it.apps) {
                if (a != null && !getPackageName().equals(a.pkg)) selectable++;
            }
        }
        boolean allSelected = pickedPkgs.size() >= selectable && selectable > 0;
        pickedPkgs.clear();
        if (!allSelected) {
            for (AppItem it : appItems) {
                if (it.type != 1) continue;
                for (AppInfo a : it.apps) {
                    if (a != null && !getPackageName().equals(a.pkg)) pickedPkgs.add(a.pkg);
                }
            }
        }
        updateMultiBar();
        if (appAdapter != null) appAdapter.notifyDataSetChanged();
    }

    private void updateMultiBar() {
        if (multiCount != null) {
            multiCount.setText(pickedPkgs.isEmpty() ? "选择应用" : "已选 " + pickedPkgs.size() + " 个");
        }
        if (btnMultiAdd != null) {
            btnMultiAdd.setEnabled(!pickedPkgs.isEmpty());
            btnMultiAdd.setAlpha(pickedPkgs.isEmpty() ? 0.4f : 1f);
        }
        if (btnMultiUninstall != null) {
            btnMultiUninstall.setEnabled(!pickedPkgs.isEmpty());
            btnMultiUninstall.setAlpha(pickedPkgs.isEmpty() ? 0.35f : 1f);
        }
        if (btnMultiAll != null) {
            btnMultiAll.setText("全选");
        }
    }

    /** 把一批包名各加为 1×1 磁贴（追加到末尾新行）；返回实际新增数量。供多选与命之座缔约共用 */
    private int addAppsAsTiles(java.util.Collection<String> pkgs) {
        if (pkgs == null || pkgs.isEmpty()) return 0;
        boolean[][] occ = new boolean[400][COLS];
        int maxRow = 0;
        HashSet<String> already = new HashSet<>();  // 当前桌面已有的 id，杜绝重复
        for (TileSpec t : specs) {
            markOcc(occ, t);
            maxRow = Math.max(maxRow, t.row + t.rowSpan);
            already.add(t.id);
        }
        int added = 0;
        for (AppInfo a : allApps) {
            if (!pkgs.contains(a.pkg) || !already.add(a.pkg)) continue;
            // 从末尾新行开始顺序铺，每行 COLS 个
            int row = maxRow + added / COLS;
            int col = added % COLS;
            specs.add(new TileSpec(a.pkg, 1, 1, row, col));
            added++;
        }
        if (added > 0) {
            PinnedStore.save(this, specs);
            getSharedPreferences("yohaku_layout_state", MODE_PRIVATE)
                    .edit().putBoolean("cleared", false).apply();
            buildBoard();
            warnIfOverflow();
        }
        return added;
    }

    /** 一键把勾选的应用加为 1×1 磁贴 */
    private void addSelectedApps() {
        if (pickedPkgs.isEmpty()) return;
        int added = addAppsAsTiles(pickedPkgs);
        exitMultiSelect();
        showStart();
        toast("已添加 " + added + " 个磁贴");
        // 新磁贴追加在末尾，布局完成后自动滚到底，回桌面立刻能看到
        startScroll.post(() -> startScroll.post(() -> startScroll.fullScroll(View.FOCUS_DOWN)));
    }

    // ================= 多选卸载 =================

    private void confirmUninstallSelected() {
        if (pickedPkgs.isEmpty()) return;
        confirmUninstallPkgs(pickedPkgs);
    }

    /** 确认并卸载一组包名（系统应用会自动跳过）；供多选与命之座缔约共用 */
    private void confirmUninstallPkgs(java.util.Collection<String> pkgs) {
        if (pkgs == null || pkgs.isEmpty()) return;
        ArrayList<String> targets = new ArrayList<>();
        ArrayList<String> blocked = new ArrayList<>();
        ArrayList<String> names = new ArrayList<>();
        for (String pkg : pkgs) {
            if (getPackageName().equals(pkg)) continue;
            AppInfo a = findApp(pkg);
            if (a == null) continue;
            try {
                android.content.pm.ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
                if ((ai.flags & android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0
                        || (ai.flags & android.content.pm.ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0) {
                    blocked.add(a.label);
                    continue;
                }
            } catch (Exception ignored) {
                continue;
            }
            targets.add(pkg);
            names.add(a.label);
        }
        if (targets.isEmpty()) {
            toast(blocked.isEmpty() ? "没有可卸载的应用" : "选中的是系统应用，不能卸载");
            return;
        }

        StringBuilder msg = new StringBuilder();
        msg.append("将卸载 ").append(targets.size()).append(" 个应用：\n\n");
        int show = Math.min(8, names.size());
        for (int i = 0; i < show; i++) msg.append("• ").append(names.get(i)).append("\n");
        if (names.size() > show) msg.append("… 等共 ").append(names.size()).append(" 个\n");
        if (!blocked.isEmpty()) {
            msg.append("\n").append(blocked.size()).append(" 个系统应用会跳过。\n");
        }
        msg.append("\n卸载会清除这些应用的数据，之后需要重新安装。");

        new AlertDialog.Builder(this)
                .setTitle("卸载应用")
                .setMessage(msg.toString())
                .setNegativeButton("取消", null)
                .setPositiveButton("卸载", (dialog, which) -> beginUninstall(targets))
                .show();
    }

    private void beginUninstall(ArrayList<String> targets) {
        uninstallQueue.clear();
        uninstallQueue.addAll(targets);
        uninstallInFlight = false;
        launchNextUninstall();
    }

    private void launchNextUninstall() {
        if (uninstallQueue.isEmpty()) {
            uninstallInFlight = false;
            uninstallCurrentPkg = null;
            if (multiSelect) exitMultiSelect();
            toast("卸载完成");
            return;
        }
        uninstallCurrentPkg = uninstallQueue.remove(0);
        uninstallInFlight = true;
        // Android 16 上 ACTION_UNINSTALL_PACKAGE 会直接返回取消，改用系统卸载器认识的 ACTION_DELETE
        Intent intent = new Intent(Intent.ACTION_DELETE,
                Uri.parse("package:" + uninstallCurrentPkg));
        intent.putExtra(Intent.EXTRA_RETURN_RESULT, true);
        try {
            startActivityForResult(intent, REQ_UNINSTALL);
        } catch (Exception e) {
            try {
                Intent fallback = new Intent(Intent.ACTION_UNINSTALL_PACKAGE,
                        Uri.parse("package:" + uninstallCurrentPkg));
                fallback.putExtra(Intent.EXTRA_RETURN_RESULT, true);
                startActivityForResult(fallback, REQ_UNINSTALL);
            } catch (Exception e2) {
                uninstallInFlight = false;
                launchNextUninstall();
            }
        }
    }

    private boolean packageInstalled(String pkg) {
        try {
            pm.getPackageInfo(pkg, 0);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    // ================= 导航 =================

    private void launch(AppInfo a) {
        if (a == null) return;
        if (a.cls == null || a.cls.isEmpty()) {
            launchPackage(a.pkg);
            return;
        }
        Intent i = new Intent(Intent.ACTION_MAIN);
        i.addCategory(Intent.CATEGORY_LAUNCHER);
        i.setComponent(new ComponentName(a.pkg, a.cls));
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        try {
            startActivity(i);
        } catch (Exception e) {
            launchPackage(a.pkg);
        }
    }

    /** 系统应用兜底：有些 ZUI 应用没有独立 launcher Activity，只能按包名找入口 */
    private void launchPackage(String pkg) {
        if (!launchPackageChecked(pkg)) toast("打不开这个应用");
    }

    private boolean launchPackageChecked(String pkg) {
        if (pkg == null || pkg.isEmpty()) return false;
        try {
            Intent i = pm.getLaunchIntentForPackage(pkg);
            if (i == null) {
                i = new Intent(Intent.ACTION_MAIN);
                i.addCategory(Intent.CATEGORY_LAUNCHER);
                i.setPackage(pkg);
            }
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
            startActivity(i);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    // ================= AI 指令：打开应用 / 上网 =================

    private static String normCommand(String s) {
        if (s == null) return "";
        return s.replaceAll("[\\s，。！？、；：\"'“”‘’（）()\\[\\]【】]", "")
                .toLowerCase(Locale.ROOT).trim();
    }

    private static String aliasPackage(String q) {
        if (q.contains("哔哩") || q.contains("b站") || q.contains("bilibili")) return "tv.danmaku.bili";
        // 语音识别常把“哔哩”听成这些同音/近音词，直接兜住，别让指令掉回聊天。
        if (q.contains("逼里") || q.contains("逼哩") || q.contains("比里")
                || q.contains("比利") || q.contains("哔哩") || q.contains("b里")) {
            return "tv.danmaku.bili";
        }
        if (q.contains("抖音") || q.contains("斗音") || q.contains("抖英")) return "com.ss.android.ugc.aweme";
        if (q.contains("原神") || q.contains("圆神") || q.contains("原审")) return "com.miHoYo.Yuanshen";
        if (q.contains("星穹") || q.contains("崩铁") || q.contains("星铁")
                || q.contains("星穷") || q.contains("星琼")) return "com.miHoYo.hkrpg";
        if (q.contains("绝区零") || q.contains("绝曲零") || q.contains("绝屈零")) return "com.miHoYo.Nap";
        if (q.contains("米游社") || q.contains("米游舍") || q.contains("米友社")) return "com.mihoyo.hyperion";
        if (q.contains("微信")) return "com.tencent.mm";
        if (q.equals("qq") || q.contains("qq")) return "com.tencent.mobileqq";
        if (q.contains("支付宝")) return "com.eg.android.AlipayGphone";
        if (q.contains("淘宝")) return "com.taobao.taobao";
        if (q.contains("京东")) return "com.jingdong.app.mall";
        if (q.contains("小红书") || q.contains("小红暑")) return "com.xingin.xhs";
        if (q.contains("夸克")) return "com.quark.browser";
        if (q.contains("uc")) return "com.UCMobile";
        if (q.contains("百度网盘")) return "com.baidu.netdisk";
        if (q.contains("设置")) return "com.android.settings";
        return null;
    }

    private String labelOfPackage(String pkg, String fallback) {
        if (allApps.isEmpty()) loadApps();
        for (AppInfo a : allApps) {
            if (a != null && pkg.equals(a.pkg)) return a.label;
        }
        return fallback;
    }

    /**
     * 按中文名/别名/包名打开应用。返回实际打开的应用名，找不到返回 null。
     */
    public String openAppByQuery(String raw) {
        String q = normCommand(raw);
        if (q.isEmpty()) return null;

        String alias = aliasPackage(q);
        if (alias != null) {
            String label = labelOfPackage(alias, raw.trim());
            if (launchPackageChecked(alias)) return label;
            // 平板上的 B 站是 HD 包时，别名包可能不存在，继续按名字扫。
            if (alias.equals("tv.danmaku.bili") && launchPackageChecked("tv.danmaku.bilibilihd")) {
                return labelOfPackage("tv.danmaku.bilibilihd", raw.trim());
            }
        }

        if (allApps.isEmpty()) loadApps();
        AppInfo best = null;
        int bestScore = 0;
        for (AppInfo a : allApps) {
            if (a == null) continue;
            String label = normCommand(a.label);
            String pkg = normCommand(a.pkg);
            int score = 0;
            if (label.equals(q)) score = 100;
            else if (label.startsWith(q)) score = 90;
            else if (label.contains(q)) score = 80;
            else if (q.contains(label) && label.length() >= 2) score = 70;
            else if (pkg.contains(q)) score = 60;
            if (score > bestScore) {
                bestScore = score;
                best = a;
            }
        }
        if (best != null && launchPackageChecked(best.pkg)) return best.label;
        return null;
    }

    /** 联系我：复制 QQ / 邮箱等内容到剪贴板 */
    private void copyContactValue(String label, String value) {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(ClipData.newPlainText(label, value));
            toast("已复制" + label + "：" + value);
        } catch (Throwable t) {
            toast("复制失败");
        }
    }

    /** 联系我：调用邮件应用；没有邮件应用时退回复制邮箱 */
    private void openContactMail(String email) {
        try {
            Intent i = new Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:" + email));
            i.putExtra(Intent.EXTRA_SUBJECT, "余白 YOHAKU 反馈");
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Throwable t) {
            copyContactValue("邮箱", email);
        }
    }

    /** 打开浏览器首页；传空串就是百度首页。 */
    public boolean openBrowser(String urlOrEmpty) {
        String url = urlOrEmpty == null ? "" : urlOrEmpty.trim();
        if (url.isEmpty()) url = "https://www.baidu.com";
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
            return true;
        } catch (Throwable t) {
            toast("没有可用的浏览器");
            return false;
        }
    }

    /** 有网址就直开，否则用百度搜索。 */
    public boolean openWebQuery(String raw) {
        String q = raw == null ? "" : raw.trim();
        if (q.isEmpty()) return openBrowser("");
        String lower = q.toLowerCase(Locale.ROOT);
        if (lower.startsWith("http://") || lower.startsWith("https://")) return openBrowser(q);
        if (lower.startsWith("www.")) return openBrowser("https://" + q);
        if (!q.contains(" ") && q.contains(".")) return openBrowser("https://" + q);
        return openBrowser("https://www.baidu.com/s?wd=" + Uri.encode(q));
    }

    /** 相机距离：按屏宽拉远，避免大角度透视变形过头 */
    private float pageCam() {
        int w = root.getWidth() > 0 ? root.getWidth()
                : getResources().getDisplayMetrics().widthPixels;
        return Math.max(dp(2000), w * 6f);
    }

    private void resetPaneTransform() {
        appPane.setRotationY(0f);
        appPane.setScaleX(1f);
        appPane.setScaleY(1f);
        appPane.setAlpha(1f);
        appPane.setTranslationX(0f);
        startPane.setRotationY(0f);
        startPane.setScaleX(1f);
        startPane.setScaleY(1f);
        startPane.setTranslationX(0f);
        startPane.setAlpha(1f);
    }

    private void showApps() {
        if (zzzSkin) return;   // ZZZ：全部应用是 WebView 里的「代理人终端」，原生应用页永不显示
        if (pane == PANE_APPS) return;
        if (tutOverlay != null) closeTutorial();
        pane = PANE_APPS;
        appsBackdropSettled = false;
        if (moonDesk != null) moonDesk.hideDropFx();   // 离开主页面：投送星轨与「新文件」牌随之消散
        if (fxManager != null) fxManager.setActive(false);
        updateStatusBar();
        toolbar.setVisibility(View.GONE);
        if (editBall != null) editBall.setVisibility(View.GONE);

        final int w = root.getWidth() > 0 ? root.getWidth()
                : getResources().getDisplayMetrics().widthPixels;
        final float h = root.getHeight() > 0 ? root.getHeight()
                : getResources().getDisplayMetrics().heightPixels;

        resetPaneTransform();
        appPane.setVisibility(View.VISIBLE);
        if (ronovaHeader != null) ronovaHeader.setVisibility(View.GONE);
        applyAppsPaneBackground();

        if (moonSkin && moonPageFx != null) {
            // 空月之歌专属「星落成拱 · 穿云版」(3.2s)：桌面沉入云层 → 云后完成新页交接 → 穿出云顶六星坠落入拱、界面依次就位。
            // 桌面留在下层透过云层可见；全部应用页由 MoonTrackView 的 intro 时间轴按同一个 t（秒）自绘。
            startPane.animate().cancel();
            appPane.animate().cancel();
            startPane.setScaleX(1f);
            startPane.setScaleY(1f);
            startPane.setAlpha(1f);
            startPane.setTranslationX(0f);
            startPane.setTranslationY(0f);
            startPane.setVisibility(View.VISIBLE);
            appPane.setLayerType(View.LAYER_TYPE_NONE, null);
            appPane.setTranslationX(0f);
            appPane.setTranslationY(0f);
            appPane.setScaleX(1f);
            appPane.setScaleY(1f);
            appPane.setAlpha(1f);
            appPane.setVisibility(View.VISIBLE);
            if (moonApps != null) moonApps.beginIntro(0f);
            moonPageFx.play(MoonPageFxView.DIR_TO_APPS, moonIntroSync);
        } else if (ronovaSkin && ronovaPageFx != null) {
            // 若娜瓦专属「星垣启幕」：磁贴页向后沉没，全部应用页从星图深处浮起，中间叠七元素星轨特效
            ronovaPageFx.play(RonovaPageFxView.DIR_TO_APPS);
            startPane.animate().cancel();
            appPane.animate().cancel();
            if (ronovaHeader != null) {
                ronovaHeader.animate().cancel();
                ronovaHeader.setAlpha(1f);
            }
            startPane.setTranslationX(0f);
            startPane.setTranslationY(0f);
            startPane.animate().scaleX(0.92f).scaleY(0.92f).alpha(0f)
                    .setDuration(360).setInterpolator(new DecelerateInterpolator(1.8f))
                    .withEndAction(() -> {
                        if (pane == PANE_APPS) {
                            startPane.setScaleX(1f);
                            startPane.setScaleY(1f);
                            startPane.setAlpha(1f);
                            startPane.setTranslationX(0f);
                            startPane.setTranslationY(0f);
                            startPane.setVisibility(View.INVISIBLE);
                        }
                    }).start();
            appPane.setTranslationX(0f);
            appPane.setTranslationY(dp(12));
            appPane.setScaleX(1.035f);
            appPane.setScaleY(1.035f);
            appPane.setAlpha(0f);
            appPane.animate().alpha(1f).scaleX(1f).scaleY(1f).translationY(0f)
                    .setStartDelay(70).setDuration(430)
                    .setInterpolator(new DecelerateInterpolator(2.2f)).start();
        } else switch (pageFx) {
            case 1: {   // 缩放淡入：列表从近处落定，桌面轻微后退
                appPane.setScaleX(1.07f);
                appPane.setScaleY(1.07f);
                appPane.setAlpha(0f);
                appPane.animate().scaleX(1f).scaleY(1f).alpha(1f)
                        .setDuration(320).setInterpolator(new DecelerateInterpolator(2f)).start();
                startPane.animate().scaleX(0.96f).scaleY(0.96f).alpha(0f)
                        .setDuration(320).setInterpolator(new DecelerateInterpolator(1.7f))
                        .withEndAction(() -> {
                            if (pane == PANE_APPS) {
                                startPane.setScaleX(1f);
                                startPane.setScaleY(1f);
                                startPane.setAlpha(1f);
                                startPane.setVisibility(View.INVISIBLE);
                            }
                        }).start();
                break;
            }
            case 2: {   // 淡入淡出
                appPane.setAlpha(0f);
                appPane.animate().alpha(1f).setDuration(260)
                        .setInterpolator(new DecelerateInterpolator(1.6f)).start();
                startPane.animate().alpha(0f).setDuration(260)
                        .setInterpolator(new DecelerateInterpolator(1.6f))
                        .withEndAction(() -> {
                            if (pane == PANE_APPS) startPane.setVisibility(View.INVISIBLE);
                        }).start();
                break;
            }
            default: {  // 横向滑入（默认）：应用页滑入，磁贴页立即隐去，避免透出左侧残影
                startPane.setAlpha(0f);
                appPane.setTranslationX(w);
                appPane.animate().translationX(0f).setDuration(320)
                        .setInterpolator(new DecelerateInterpolator(2.0f)).start();
                startPane.animate().translationX(-w).setDuration(320)
                        .setInterpolator(new DecelerateInterpolator(1.7f))
                        .withEndAction(() -> {
                            if (pane == PANE_APPS) {
                                startPane.setTranslationX(0f);
                                startPane.setAlpha(1f);
                                startPane.setVisibility(View.INVISIBLE);
                            }
                        }).start();
                break;
            }
        }

        // 动画结束后的兜底：无论过渡是否被中断，应用页稳定后都不再绘制下面磁贴页
        // （空月穿云版要等 1.52s 底图交接完成，桌面层 1.56s 由同步回调撤掉，这里放到 1.7s 兜底）
        ui.postDelayed(() -> {
            if (pane == PANE_APPS) {
                startPane.setVisibility(View.INVISIBLE);
                appsBackdropSettled = true;
                applyAppsPageRootBackdrop();
            }
        }, moonSkin ? 1700 : (ronovaSkin ? 440 : 360));

        // 进应用页时如果距上次扫描超过 1 秒，补扫一次；避免包广播丢失后一直停在旧列表
        if (ronovaApps != null) ronovaApps.onPaneShown();
        if (moonApps != null) moonApps.onPaneShown();
        if (moonSkin) {
            // 空月：包扫描 / 图标重建 / 列表重排全部推到过渡动画（3.2s 穿云版）之后，
            // 切页期间只画已缓存内容，不再和过渡抢主线程
            ui.removeCallbacks(moonAppsRefreshTask);
            ui.postDelayed(moonAppsRefreshTask, 3400);
        } else if (appsDirty || SystemClock.uptimeMillis() - lastAppScanAt > 1000) reloadApps();
        else buildAppList(lastQuery);
        updateAnimPlayback();   // 离开桌面停播
    }

    private void showStart() {
        if (zzzSkin) return;   // ZZZ：回桌面由页面内的返回（ZZZ.close）自己处理
        if (multiSelect) exitMultiSelect();
        if (pane == PANE_START) return;
        pane = PANE_START;
        appsBackdropSettled = false;
        if (ronovaHeader != null) ronovaHeader.setVisibility(View.VISIBLE);
        // 从应用页回来时恢复桌面底色；系统壁纸模式下窗口继续保持透明。
        applyWall();
        applyWindowBackground();
        if (fxManager != null) fxManager.setActive(!editing && !powerSaveActive);
        updateStatusBar();
        if (searchBox != null) {
            searchBox.setText("");
            searchBox.clearFocus();
        }
        if (ronovaApps != null) ronovaApps.onPaneHidden();
        if (moonApps != null) moonApps.onPaneHidden();
        if (moonDesk != null) moonDesk.refreshNow();   // 回桌面：对齐时间 / 跨周换座 / 天气

        final int w = root.getWidth() > 0 ? root.getWidth()
                : getResources().getDisplayMetrics().widthPixels;
        final float h = root.getHeight() > 0 ? root.getHeight()
                : getResources().getDisplayMetrics().heightPixels;

        startPane.setVisibility(View.VISIBLE);
        if (moonSkin && moonPageFx != null) {
            // 空月之歌专属「星落成拱 · 穿云版」回程：同一时间轴倒放（星光收回 → 界面收束 → 云自屏顶倒灌 → 沉回桌面）
            appPane.animate().cancel();
            startPane.animate().cancel();
            appPane.setLayerType(View.LAYER_TYPE_NONE, null);
            appPane.setTranslationX(0f);
            appPane.setTranslationY(0f);
            appPane.setScaleX(1f);
            appPane.setScaleY(1f);
            appPane.setAlpha(1f);
            appPane.setVisibility(View.VISIBLE);
            startPane.setTranslationX(0f);
            startPane.setTranslationY(0f);
            startPane.setScaleX(1f);
            startPane.setScaleY(1f);
            startPane.setAlpha(1f);
            startPane.setVisibility(View.VISIBLE);
            if (moonApps != null) moonApps.beginIntro(MoonPageFxView.DUR);
            moonPageFx.play(MoonPageFxView.DIR_TO_START, moonIntroSync);
        } else if (ronovaSkin && ronovaPageFx != null) {
            // 若娜瓦专属「星垣启幕」回程：元素星轨与星尘向中心收束，全部应用页退远隐没，磁贴页浮回
            ronovaPageFx.play(RonovaPageFxView.DIR_TO_START);
            appPane.animate().cancel();
            startPane.animate().cancel();
            if (ronovaHeader != null) {
                ronovaHeader.animate().cancel();
                ronovaHeader.setAlpha(0f);
                ronovaHeader.animate().alpha(1f).setStartDelay(70).setDuration(380)
                        .setInterpolator(new DecelerateInterpolator(1.6f)).start();
            }
            appPane.setTranslationX(0f);
            appPane.setTranslationY(0f);
            appPane.setScaleX(1f);
            appPane.setScaleY(1f);
            appPane.setAlpha(1f);
            appPane.animate().scaleX(1.05f).scaleY(1.05f).alpha(0f)
                    .setDuration(340).setInterpolator(new DecelerateInterpolator(1.7f))
                    .withEndAction(() -> {
                        if (pane == PANE_START) {
                            appPane.setVisibility(View.GONE);
                            appPane.setScaleX(1f);
                            appPane.setScaleY(1f);
                            appPane.setAlpha(1f);
                            appPane.setTranslationX(0f);
                            appPane.setTranslationY(0f);
                        }
                    }).start();
            startPane.setTranslationX(0f);
            startPane.setTranslationY(0f);
            startPane.setScaleX(0.93f);
            startPane.setScaleY(0.93f);
            startPane.setAlpha(0f);
            startPane.animate().scaleX(1f).scaleY(1f).alpha(1f)
                    .setStartDelay(50).setDuration(430)
                    .setInterpolator(new DecelerateInterpolator(2.1f)).start();
        } else switch (pageFx) {
            case 1: {   // 缩放淡入（反向）
                appPane.animate().scaleX(1.06f).scaleY(1.06f).alpha(0f)
                        .setDuration(280).setInterpolator(new DecelerateInterpolator(1.8f))
                        .withEndAction(() -> {
                            appPane.setVisibility(View.GONE);
                            appPane.setScaleX(1f);
                            appPane.setScaleY(1f);
                            appPane.setAlpha(1f);
                        }).start();
                startPane.setScaleX(0.96f);
                startPane.setScaleY(0.96f);
                startPane.setAlpha(0f);
                startPane.animate().scaleX(1f).scaleY(1f).alpha(1f)
                        .setDuration(320).setInterpolator(new DecelerateInterpolator(2f)).start();
                break;
            }
            case 2: {   // 淡入淡出（反向）
                appPane.animate().alpha(0f).setDuration(240)
                        .setInterpolator(new DecelerateInterpolator(1.4f))
                        .withEndAction(() -> {
                            appPane.setVisibility(View.GONE);
                            appPane.setAlpha(1f);
                        }).start();
                startPane.setAlpha(0f);
                startPane.animate().alpha(1f).setDuration(300)
                        .setInterpolator(new DecelerateInterpolator(1.8f)).start();
                break;
            }
            default: {  // 横向滑出（默认）
                appPane.animate().translationX(w).setDuration(300)
                        .setInterpolator(new DecelerateInterpolator(2.0f))
                        .withEndAction(() -> {
                            appPane.setVisibility(View.GONE);
                            appPane.setTranslationX(0f);
                        }).start();
                startPane.setTranslationX(-w * 0.85f);
                startPane.animate().translationX(0f)
                        .setDuration(320).setInterpolator(new DecelerateInterpolator(2.0f)).start();
                break;
            }
        }

        if (editing) {
            editBarExpanded = false;
            toolbar.setVisibility(View.GONE);
            toolbar.setTranslationY(0f);
            toolbar.setAlpha(0f);
            if (fastScrollBar != null) fastScrollBar.setVisibility(View.GONE);
            if (editBall != null) {
                layoutEditBall();
                editBall.setVisibility(View.VISIBLE);
                updateEditBallVisual(false);
            }
        } else {
            toolbar.setVisibility(View.GONE);
            if (editBall != null) editBall.setVisibility(View.GONE);
        }
        updateAnimPlayback();   // 回到桌面恢复播放
    }

    // ===== 双指捏合进入编辑态 =====
    private float pinchStartDist = -1f;      // 两指初始距离
    private boolean pinchInProgress = false; // 本次手势是否已识别为捏合
    private boolean pinchConsumed = false;   // 已触发过编辑，避免一次手势重复触发
    private long suppressTapUntil = 0;       // 捏合后短暂屏蔽误点击的时间戳

    private float twoFingerDist(MotionEvent e) {
        if (e.getPointerCount() < 2) return -1f;
        float dx = e.getX(0) - e.getX(1);
        float dy = e.getY(0) - e.getY(1);
        return (float) Math.hypot(dx, dy);
    }

    /**
     * 作废当前正在跟手的子视图触摸序列：给当前触摸目标补发 ACTION_CANCEL，
     * 让按下态复位、抬手不会再补 click（大磁贴里滑动切页后误开 App 的根因之一）。
     */
    private void cancelActiveTouch(MotionEvent src) {
        if (src == null) return;
        try {
            MotionEvent cancel = MotionEvent.obtain(src);
            cancel.setAction(MotionEvent.ACTION_CANCEL);
            super.dispatchTouchEvent(cancel);
            cancel.recycle();
        } catch (Throwable ignored) { Logs.once("MainActivity.java:11719", ignored); }
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent e) {
        int action = e.getActionMasked();
        // 绝区零 · 新艾利都终端：触摸全部交给 WebView（横滑换台 / 上滑进应用页 / 点按都在页面里），
        // 原生磁贴的捏合编辑、边缘横滑一概不接管
        if (zzzSkin && !settingsOpen) {
            return super.dispatchTouchEvent(e);
        }
        // 若娜瓦全部应用页：左右横滑是给「命之座」星图切换七元素用的，
        // 不能再走全局横滑（右滑回桌面 / 左滑进应用页），全部交给星图视图自己处理
        if (pane == PANE_APPS && ronovaSkin && ronovaApps != null && !settingsOpen) {
            return super.dispatchTouchEvent(e);
        }
        // 空月之歌（MOON）：进出全部应用页改为上下滑 —— 月落桌面 MoonDeskView 上滑进（底注「上滑 · 全部应用」），
        // 全部应用页 MoonTrackView 下滑退（host.onBack → showStart）。全局左右横滑在这个皮肤下停用，
        // 其余皮肤（含若娜瓦星图）不受影响；设置页打开时照常放行。
        if (moonSkin && !settingsOpen) {
            return super.dispatchTouchEvent(e);
        }

        // 双指捏合：只在桌面态、非编辑、非多选时识别
        if (pane == PANE_START && !editing && !multiSelect && !settingsOpen) {
            switch (action) {
                case MotionEvent.ACTION_DOWN:
                    pinchStartDist = -1f;
                    pinchInProgress = false;
                    pinchConsumed = false;
                    break;
                case MotionEvent.ACTION_POINTER_DOWN:
                    if (e.getPointerCount() == 2) {
                        pinchStartDist = twoFingerDist(e);
                        pinchInProgress = true;
                        ui.removeCallbacks(longPressRunnable);  // 双指落下，取消可能的长按
                        longPressTile = null;
                    }
                    break;
                case MotionEvent.ACTION_MOVE:
                    if (pinchInProgress && !pinchConsumed && e.getPointerCount() >= 2) {
                        float d = twoFingerDist(e);
                        // 收拢超过初始距离的 28%（且绝对缩小 > 60dp）才算捏合
                        if (pinchEditOn && pinchStartDist > 0
                                && d < pinchStartDist - dp(60)
                                && d < pinchStartDist * 0.72f) {
                            pinchConsumed = true;
                            tracking = false;
                            setEditing(true);
                            buzz(root, HapticFeedbackConstants.LONG_PRESS);
                            return true;   // 消费这次 MOVE，避免误判成横滑切页
                        }
                    }
                    break;
                case MotionEvent.ACTION_POINTER_UP:
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (pinchInProgress || pinchConsumed) {
                        suppressTapUntil = System.currentTimeMillis() + 350;
                        suppressClick = true;   // 屏蔽第二指抬起产生的 click
                    }
                    if (e.getPointerCount() <= 2) {
                        pinchInProgress = false;
                        pinchStartDist = -1f;
                    }
                    break;
            }
            if (pinchInProgress || pinchConsumed) {
                // 双指期间不走单指横滑逻辑
                if (action == MotionEvent.ACTION_MOVE || action == MotionEvent.ACTION_POINTER_UP) {
                    return super.dispatchTouchEvent(e);
                }
            }
        }

        switch (action) {
            case MotionEvent.ACTION_DOWN:
                downX = e.getX();
                downY = e.getY();
                int w = root != null && root.getWidth() > 0
                        ? root.getWidth() : getResources().getDisplayMetrics().widthPixels;
                int h = root != null && root.getHeight() > 0
                        ? root.getHeight() : getResources().getDisplayMetrics().heightPixels;
                // 全面屏手势：从屏幕左/右边缘或底部开始的滑动交给系统（返回/Home），
                // 不再被应用内的左滑“打开全部应用”抢走；三键导航没有这个边缘区。
                downFromGestureEdge = isGestureNav()
                        && (downX < gestureEdgeLeft()
                        || downX > w - gestureEdgeRight()
                        || downY > h - gestureBottomSize());
                tracking = !downFromGestureEdge;
                break;
            case MotionEvent.ACTION_MOVE:
                if (!tracking || editing || e.getPointerCount() > 1) break;
                float dx = e.getX() - downX;
                float dy = e.getY() - downY;
                if (Math.abs(dx) > dp(56) && Math.abs(dx) > Math.abs(dy) * 1.5f) {
                    tracking = false;
                    // 大磁贴上滑 56dp 手指往往还在磁贴范围内：子视图按下态不会自己取消，
                    // 抬手会补一个 click 把 App 打开。滑动一成立就作废这次触摸序列并屏蔽抬手。
                    suppressTapUntil = System.currentTimeMillis() + 450;
                    suppressClick = true;
                    cancelActiveTouch(e);
                    // 多选态：横向左滑进添加、右滑退出多选，不直接离开应用列表
                    if (pane == PANE_APPS && multiSelect) {
                        if (dx > 0) exitMultiSelect();
                    } else if (dx < 0) showApps();
                    else showStart();
                }
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                tracking = false;
                downFromGestureEdge = false;
                break;
        }
        return super.dispatchTouchEvent(e);
    }

    @Override
    public void onBackPressed() {
        if (deviceBlocked) { finishAndRemoveTask(); return; }
        if (previewOverlay != null) { exitDefaultPreview(); return; }
        if (settingsOpen) { hideSettings(); return; }
        if (zzzSkin) {
            // 新艾利都终端：应用页打开时先关应用页（页面自己带过渡），否则什么都不做
            if (zzzView != null && zzzView.handleBack()) return;
            return;
        }
        if (pane == PANE_APPS) {
            if (multiSelect) exitMultiSelect();
            else if (ronovaApps != null && ronovaApps.handleBack()) {
                // 命之座星图自己消费了返回：退出缔约 / 清空唤名搜索
            } else if (moonApps != null && moonApps.handleBack()) {
                // 空月星盘自己消费了返回：先退出星图检索，再回到全部分类
            } else showStart();
        } else if (editing) {
            if (editBarExpanded) setEditBarExpanded(false, true);
            else setEditing(false);
        }
    }

    // ================= 时钟 / 电量 =================

    private void paintClock() {
        if (clockTile != null) {
            clockTile.setTexts(timeStr(), dateStr());
            // 背面用真实周数（原来硬编码「第 47 周」下周就错了）
            java.util.Calendar c = java.util.Calendar.getInstance();
            c.setFirstDayOfWeek(java.util.Calendar.MONDAY);
            c.setMinimalDaysInFirstWeek(4);
            clockTile.setBackTexts("第 " + c.get(java.util.Calendar.WEEK_OF_YEAR) + " 周",
                    c.get(java.util.Calendar.YEAR) + " 年");
            // 背面改版：整月日历 + 当前天气（同一个周规则，避免 12 月末显示成第 1 周）
            clockTile.setClockBack(c,
                    Weather.temp(), Weather.cond(), Weather.city(), Weather.icon(),
                    Weather.humidity(), Weather.wind());
        }
        // 天气每 30 分钟取一次；失败时 Weather 内部会退避重试。省电模式也允许这一步，
        // 否则天气会一直停在旧缓存上（这是之前磁贴显示旧温度的主要原因之一）。
        Weather.refresh(this, () -> runOnUiThread(() -> {
            paintClock();
            refreshWeatherTile();
            if (moonDesk != null) moonDesk.refreshNow();
            if (zzzView != null) zzzPushInfo();   // 新艾利都终端：天气/温度刷新后捎给页面
        }));
        if (zzzSkin) zzzNewsTick();   // 新艾利都终端 CH.01 通告条：新闻快讯滚动（10 分钟 TTL，过期才联网）
    }

    private String timeStr() {
        return hm.format(new Date());
    }

    private String dateStr() {
        return md.format(new Date());
    }

    private void updateClock() {
        if (hudTop != null) hudTop.setText("YOHAKU // DESKTOP   ·   " + hm.format(new java.util.Date()));
        paintClock();
    }

    // 安装/卸载/更新应用后，全部应用页需要重新扫描，否则会一直停留在启动时那份列表
    private boolean appsDirty;
    private boolean appReloadPosted;
    private boolean appChangeRegistered;
    private long lastAppScanAt;
    /** 上一次扫描是否拿到了可用的启动器应用列表：扫描失败时禁止清理桌面磁贴 */
    private boolean lastScanOk;
    /** 本次扫描需要强制重建桌面（更新图标 / 名称 / 组件） */
    private boolean appForceBoard;
    private int appReloadRetries;
    /** 已收到但还没在 LauncherApps 里看到的包，用于延迟重试，避开包管理器缓存 */
    private final HashSet<String> pendingAddedPkgs = new HashSet<>();
    private final HashSet<String> pendingRemovedPkgs = new HashSet<>();

    private final BroadcastReceiver packageRx = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            String action = intent == null ? null : intent.getAction();
            Uri data = intent == null ? null : intent.getData();
            String pkg = data == null ? null : data.getSchemeSpecificPart();
            boolean replacing = intent != null
                    && intent.getBooleanExtra(Intent.EXTRA_REPLACING, false);
            boolean added = Intent.ACTION_PACKAGE_ADDED.equals(action) && !replacing;
            boolean removed = Intent.ACTION_PACKAGE_REMOVED.equals(action) && !replacing;
            markAppsDirty(pkg, added, removed, true);
        }
    };

    private final LauncherApps.Callback appsCallback = new LauncherApps.Callback() {
        @Override public void onPackageRemoved(String packageName, android.os.UserHandle user) {
            markAppsDirty(packageName, false, true, true);
        }
        @Override public void onPackageAdded(String packageName, android.os.UserHandle user) {
            markAppsDirty(packageName, true, false, true);
        }
        @Override public void onPackageChanged(String packageName, android.os.UserHandle user) {
            markAppsDirty(packageName, false, false, true);
        }
        @Override public void onPackagesAvailable(String[] packageNames,
                                                  android.os.UserHandle user, boolean replacing) {
            markAppsDirty(null, false, false, true);
        }
        @Override public void onPackagesUnavailable(String[] packageNames,
                                                    android.os.UserHandle user, boolean replacing) {
            markAppsDirty(null, false, false, true);
        }
    };

    private BroadcastReceiver batteryRx = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            lastBatteryIntent = intent;
            updateBattery(intent);
            refreshPowerSaveState();   // 电量变化时兜底同步，部分 ROM 不广播标准省电事件
        }
    };

    private final BroadcastReceiver powerSaveRx = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            boolean changed = refreshPowerSaveState();
            if (changed && settingsOpen) refreshSettings();
        }
    };

    /** Android 标准省电状态；部分厂商只写全局开关时，再用系统设置兜底。 */
    private boolean isSystemPowerSaveMode() {
        try {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            if (pm != null && pm.isPowerSaveMode()) return true;
        } catch (Throwable ignored) { Logs.once("MainActivity.java:11967", ignored); }
        try {
            return android.provider.Settings.Global.getInt(
                    getContentResolver(), "low_power_mode", 0) == 1;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * 60Hz 省电刷新：只给余白窗口请求 60Hz，不直接写系统设置；离开桌面释放请求。
     * 开启时记住当前 display mode，关闭时精确还原，避免留在 60Hz。
     */
    private void applyWindowRefresh60(boolean enable, boolean rememberPrev) {
        try {
            Window w = getWindow();
            if (w == null) return;
            WindowManager.LayoutParams lp = w.getAttributes();
            if (enable) {
                if (rememberPrev) {
                    android.view.Display d = getDisplay();
                    int prev = d == null ? 0 : d.getMode().getModeId();
                    if (prev > 0) Settings.setRefresh60PrevMode(this, prev);
                }
                int modeId = findRefreshModeId(60f);
                if (modeId > 0) lp.preferredDisplayModeId = modeId;
                lp.preferredRefreshRate = 60f;
            } else {
                int prev = Settings.refresh60PrevMode(this);
                if (prev <= 0) prev = findRefreshModeId(120f);   // 旧数据兜底
                lp.preferredDisplayModeId = prev > 0 ? prev : 0;
                lp.preferredRefreshRate = 0f;
            }
            w.setAttributes(lp);
            android.util.Log.i("YohakuPower", "windowRefresh60=" + enable
                    + " remember=" + rememberPrev
                    + " mode=" + lp.preferredDisplayModeId
                    + " rate=" + lp.preferredRefreshRate);
        } catch (Throwable t) {
            android.util.Log.w("YohakuPower", "windowRefresh60 failed", t);
        }
    }

    /** 找分辨率相同、刷新率最接近目标的 display mode；找不到返回 0（不指定）。 */
    private int findRefreshModeId(float targetHz) {
        try {
            android.view.Display display = getDisplay();
            if (display == null) return 0;
            android.graphics.Point size = new android.graphics.Point();
            display.getRealSize(size);
            android.view.Display.Mode best = null;
            float bestDelta = Float.MAX_VALUE;
            for (android.view.Display.Mode m : display.getSupportedModes()) {
                if (m.getPhysicalWidth() != size.x || m.getPhysicalHeight() != size.y) continue;
                float delta = Math.abs(m.getRefreshRate() - targetHz);
                if (delta < bestDelta) {
                    bestDelta = delta;
                    best = m;
                }
            }
            // 不要为了 60Hz 选到 30Hz；允许 55–65Hz 的容差。
            if (best != null && bestDelta <= 8f) return best.getModeId();
        } catch (Throwable ignored) { Logs.once("MainActivity.java:12030", ignored); }
        return 0;
    }

    private void setRefresh60(boolean on) {
        refresh60On = on;
        Settings.setRefresh60(this, on);
        applyWindowRefresh60(on, on);
        toast(on ? "余白桌面已优先 60Hz" : "余白桌面已恢复原刷新率");
        if (settingsOpen) refreshSettings();
    }

    private void registerPowerSaveReceiver() {
        try {
            IntentFilter filter = new IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED);
            if (Build.VERSION.SDK_INT >= 33) {
                // 系统广播可能来自高权限进程，必须用 EXPORTED 才能稳定收到；
                // 该 action 是系统省电状态，应用侧不主动发送。
                registerReceiver(powerSaveRx, filter, Context.RECEIVER_EXPORTED);
            } else {
                registerReceiver(powerSaveRx, filter);
            }
        } catch (Throwable ignored) { Logs.once("MainActivity.java:12053", ignored); }
    }

    private boolean refreshPowerSaveState() {
        boolean active = followSystemPowerSave && isSystemPowerSaveMode();
        if (active == powerSaveActive) return false;
        applyPowerSaveState(active);
        return true;
    }

    /** 系统省电开关变化时只做运行态切换，不动布局、不弹提示。 */
    private void applyPowerSaveState(boolean active) {
        if (powerSaveActive == active) return;
        powerSaveActive = active;
        android.util.Log.i("YohkPower", "powerSaveActive=" + active
                + " followSystem=" + followSystemPowerSave);

        if (active) {
            // 停止所有自动翻面，把正在展示的背面收回正面
            if (flippedTile != null) {
                flippedTile.setFlipped(false);
                flippedTile = null;
            }
            clockBackShowing = false;
            if (clockTile != null && clockTile.isBackShown()) clockTile.setFlipped(false);
            clearWechatBack(true);
            if (fxManager != null) {
                fxManager.stop();
                fxManager.setActive(false);
            }
        } else if (fxManager != null && idleFxOn) {
            fxManager.start();
            fxManager.setActive(pane == PANE_START && !editing && !settingsOpen);
        }

        for (int i = 0; i < board.getChildCount(); i++) {
            View v = board.getChildAt(i);
            if (v instanceof TileView) ((TileView) v).setPowerSave(active);
        }
        if (aiView != null) aiView.setPowerSave(active);
        updateAnimPlayback();

        if (!active) {
            // 退出省电时补一次数据，避免停留在旧天气/未读/播放状态
            startPicRotate();
            syncNowPlaying();
            syncWechatUnread();
            refreshWeatherTile();
            paintClock();
        }
    }

    private void updateBattery(Intent intent) {
        if (batteryTile == null) return;
        int pct = -1;
        boolean charging = false;
        long cur = 0;
        try {
            BatteryManager bm = (BatteryManager) getSystemService(BATTERY_SERVICE);
            if (bm != null) {
                pct = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
                cur = bm.getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW);
            }
            if (intent != null) {
                int st = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
                charging = st == BatteryManager.BATTERY_STATUS_CHARGING
                        || st == BatteryManager.BATTERY_STATUS_FULL;
            }
        } catch (Exception ignored) { Logs.once("MainActivity.java:12122", ignored); }
        if (pct < 0) pct = 0;

        String sub;
        if (charging) {
            sub = "充电中";
        } else if (cur < -50000) {
            double hours = (pct / 100.0 * 6550.0) / (Math.abs(cur) / 1000.0);
            sub = (hours > 0.3 && hours < 40) ? "预计 " + Math.round(hours) + " 小时" : "电池";
        } else {
            sub = "电池";
        }
        batteryTile.setTexts(pct + "%", sub);
        // 背面用真实电池温度（原来硬编码「今日 22% / 已充电 1 次」是假数据）
        int t10 = -1;
        try {
            if (intent != null) t10 = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1);
        } catch (Exception ignored) { Logs.once("MainActivity.java:12140", ignored); }
        if (t10 > 0) {
            batteryTile.setBackTexts(String.format(java.util.Locale.US, "%.1f°C", t10 / 10f),
                    charging ? "充电中" : "使用中");
        } else {
            batteryTile.setBackTexts(pct + "%", charging ? "充电中" : "使用中");
        }
    }

    // ================= 图标 =================

    private Bitmap iconOf(AppInfo a) {
        Bitmap b = iconCache.get(a.pkg);
        if (b == null) {
            try {
                Drawable d = a.icon != null ? a.icon : pm.getApplicationIcon(a.pkg);
                int iw = d.getIntrinsicWidth() > 0 ? d.getIntrinsicWidth() : 96;
                int ih = d.getIntrinsicHeight() > 0 ? d.getIntrinsicHeight() : iw;
                // 至少渲染到 80dp：符号型 contain 要放大进 2×2 磁贴，96px 源图会糊
                int size = Math.max(iw, dp(80));
                int h = Math.round(size * ih / (float) iw);
                b = Bitmap.createBitmap(size, h, Bitmap.Config.ARGB_8888);
                Canvas c = new Canvas(b);
                d.setBounds(0, 0, size, h);
                d.draw(c);
                iconCache.put(a.pkg, b);
            } catch (Exception e) {
                return null;
            }
        }
        return b;
    }

    private LruCache<String, Bitmap> appListIconCache() {
        if (appListIconCache == null) {
            int capKb = Math.max(6 * 1024,
                    (int) (Runtime.getRuntime().maxMemory() / 1024 / 20));
            appListIconCache = new LruCache<String, Bitmap>(capKb) {
                @Override protected int sizeOf(String key, Bitmap b) {
                    return b == null ? 0 : (b.getByteCount() + 1023) / 1024;
                }
            };
        }
        return appListIconCache;
    }

    private Bitmap appListIconPlaceholder() {
        if (appListIconPlaceholder == null) {
            int s = Math.max(1, Math.round(APP_LIST_ICON_DP
                    * getResources().getDisplayMetrics().density));
            Bitmap b = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(b);
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setColor(0x2B808080);
            float r = s * 0.24f;
            c.drawRoundRect(0.5f, 0.5f, s - 0.5f, s - 0.5f, r, r, p);
            appListIconPlaceholder = b;
        }
        return appListIconPlaceholder;
    }

    private java.util.concurrent.ExecutorService appListIconExec() {
        if (appListIconExec == null) {
            appListIconExec = java.util.concurrent.Executors.newFixedThreadPool(2, r -> {
                Thread t = new Thread(r, "yohaku-applist-icon");
                t.setDaemon(true);
                try {
                    android.os.Process.setThreadPriority(
                            android.os.Process.THREAD_PRIORITY_BACKGROUND);
                } catch (Throwable e) {
                    Logs.once("MainActivity.java:appListIconPriority", e);
                }
                return t;
            });
        }
        return appListIconExec;
    }

    /** 后台线程专用：只按包名取图标并画到 40dp 位图，不碰 View。 */
    private Bitmap loadAppListIcon(String pkg, int sizePx) {
        try {
            Drawable d = pm.getApplicationIcon(pkg);
            int iw = d.getIntrinsicWidth() > 0 ? d.getIntrinsicWidth() : sizePx;
            int ih = d.getIntrinsicHeight() > 0 ? d.getIntrinsicHeight() : iw;
            if (iw <= 0 || ih <= 0) return null;
            int w = sizePx;
            int h = Math.max(1, Math.round(w * ih / (float) iw));
            Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(b);
            d.setBounds(0, 0, w, h);
            d.draw(c);
            return b;
        } catch (Throwable t) {
            Logs.once("MainActivity.java:appListIconLoad", t);
            return null;
        }
    }

    /**
     * 列表图标入口：只在主线程读缓存/设占位图；缺失时丢给后台线程解码，
     * 结果回来前若行已被复用（tag 变化）就丢弃，避免串图标。
     */
    private void bindAppListIcon(CellHolder h, AppInfo a) {
        String pkg = a.pkg;
        h.icon.setTag(pkg);
        LruCache<String, Bitmap> cache = appListIconCache();
        Bitmap small = cache.get(pkg);
        if (small != null) {
            h.icon.setImageBitmap(small);
            return;
        }
        Bitmap big = iconCache.get(pkg);
        h.icon.setImageBitmap(big != null ? big : appListIconPlaceholder());
        if (appListIconPending.contains(pkg)) return;
        appListIconPending.add(pkg);
        final int gen = appListIconGen;
        final int sizePx = Math.max(1, Math.round(APP_LIST_ICON_DP
                * getResources().getDisplayMetrics().density));
        try {
            appListIconExec().execute(() -> {
                Bitmap loaded = loadAppListIcon(pkg, sizePx);
                if (loaded == null) {
                    ui.post(() -> appListIconPending.remove(pkg));
                    return;
                }
                if (gen == appListIconGen) appListIconCache().put(pkg, loaded);
                ui.post(() -> {
                    appListIconPending.remove(pkg);
                    if (gen != appListIconGen || isFinishing() || isDestroyed()) return;
                    if (pkg.equals(h.icon.getTag())) h.icon.setImageBitmap(loaded);
                });
            });
        } catch (Throwable t) {
            appListIconPending.remove(pkg);
            Logs.once("MainActivity.java:appListIconSubmit", t);
        }
    }

    /** 图标缓存被清（包更新/内存吃紧/销毁）时一起作废列表小图标与在途任务。 */
    private void clearAppListIcons() {
        appListIconGen++;
        appListIconPending.clear();
        if (appListIconCache != null) appListIconCache.evictAll();
        if (appListIconExec != null) {
            try { appListIconExec.shutdownNow(); } catch (Throwable ignored) {
                Logs.once("MainActivity.java:clearAppListIcons", ignored);
            }
            appListIconExec = null;
        }
    }

    private Rect opaqueBounds(Bitmap b) {
        if (b == null) return null;
        int w = b.getWidth(), h = b.getHeight();
        int top = -1, bottom = -1, left = w, right = -1;
        int[] px;
        try {
            // 一次 getPixels 拿整块，比逐像素 getPixel 少几万次 JNI 调用
            px = new int[w * h];
            b.getPixels(px, 0, w, 0, 0, w, h);
        } catch (Throwable t) {
            return null;
        }
        for (int y = 0; y < h; y++) {
            int base = y * w;
            for (int x = 0; x < w; x++) {
                if ((px[base + x] >>> 24) > 32) {
                    if (top < 0) top = y;
                    bottom = y;
                    if (x < left) left = x;
                    if (x > right) right = x;
                }
            }
        }
        if (top < 0 || right < 0) return null;
        int pad = Math.max(1, w / 72);
        left = Math.max(0, left - pad);
        top = Math.max(0, top - pad);
        right = Math.min(w - 1, right + pad);
        bottom = Math.min(h - 1, bottom + pad);
        if (right - left < 4 || bottom - top < 4) return null;
        return new Rect(left, top, right + 1, bottom + 1);
    }

    private Rect boundsOf(AppInfo a) {
        if (boundsCache.containsKey(a.pkg)) return boundsCache.get(a.pkg);
        Rect r = opaqueBounds(iconOf(a));
        boundsCache.put(a.pkg, r);
        return r;
    }

    private int edgeTint(Bitmap b) {
        if (b == null) return 0;
        int w = b.getWidth(), h = b.getHeight();
        if (w < 8 || h < 8) return 0;
        int inset = Math.max(2, (int) (w * 0.10f));
        int step = Math.max(1, w / 20);
        long r = 0, g = 0, bl = 0;
        int n = 0;
        for (int y = inset; y < h - inset; y += step) {
            for (int x : new int[]{inset, w - 1 - inset}) {
                int c = b.getPixel(x, y);
                if (Color.alpha(c) > 200) { r += Color.red(c); g += Color.green(c); bl += Color.blue(c); n++; }
            }
        }
        for (int x = inset; x < w - inset; x += step) {
            for (int y : new int[]{inset, h - 1 - inset}) {
                int c = b.getPixel(x, y);
                if (Color.alpha(c) > 200) { r += Color.red(c); g += Color.green(c); bl += Color.blue(c); n++; }
            }
        }
        if (n == 0) return 0;
        return Color.rgb((int) (r / n * 0.86f), (int) (g / n * 0.86f), (int) (bl / n * 0.86f));
    }

    private int tintOf(AppInfo a) {
        Integer c = tintCache.get(a.pkg);
        if (c == null) {
            c = edgeTint(iconOf(a));
            tintCache.put(a.pkg, c);
        }
        return c;
    }

    // ================= 图标适配分类（设计方案 §12.1） =================

    /**
     * 手工适配表（2026-11-18 真机逐个看图定稿）：包名 → 样式。
     * 覆盖本机全部 80 个应用；未命中的新装 app 交给 styleByLabel / guessIconStyle 兜底。
     * 分类依据见项目根目录《图标适配表.md》。
     */
    private static final HashMap<String, Integer> ICON_STYLE_PKG = new HashMap<>();
    static {
        // ===== FILL 立绘型：角色/游戏海报，整块铺满 + 焦点偏上 =====
        for (String p : new String[]{
                "tv.danmaku.bilibilihd", "com.rjkapp.ddfxk", "com.xiaok1.ddfxk7",
                "com.jialuo.game", "com.hx.gamestore3", "com.predidit.kazumi",
                "uk.anon_tokyo.hamikuri", "com.clggjv.xcjfmd.ffo", "net.moefun.www",
                "com.gentle.ppcat", "com.picacomic.fregata", "com.soulgamechst.majsoul",
                "com.megacrit.sts2re", "com.nvyou3.chs", "com.akira.tyranoemu",
                "com.tencent.tmgp.sgame", "com.yuki.yukihub",
                "com.happyelements.silverpalace",
                "com.yostarjp.majsoul", "com.StrengthGames.MahjongSoul"}) ICON_STYLE_PKG.put(p, TileView.ICON_FILL);

        // ===== LETTER 带字型：满铺，但裁掉下缘 14% 盖住水印 =====
        // 米哈游三款底部压着 miHoYo 水印（真机实测在底部 7~10%，6% 安全边盖不住）；
        // AGE.TV / heibai 底部带字；bilibili 是大字 logo
        for (String p : new String[]{
                "com.miHoYo.Yuanshen", "com.miHoYo.hkrpg", "com.miHoYo.Nap",
                "com.miHoYo.bh3", "com.HoYoverse.Nap", "com.miHoYo.GenshinImpact",
                "com.agefans.sp3", "com.mg.tool.p3", "tv.danmaku.bili",
                "com.bilibili.app.in"}) ICON_STYLE_PKG.put(p, TileView.ICON_LETTER);

        // ===== CONTAIN 符号型：居中 contain + 边缘色底，不裁包围盒放大 =====
        // 系统工具、单色符号、带字 logo（保证字完整不被裁）
        for (String p : new String[]{
                "com.zui.safecenter", "com.finalwire.aida64", "com.apkupdater.ci",
                "com.baidu.netdisk", "io.wallpaperengine.weclient", "com.zui.notes",
                "com.motorola.mobiledesktop", "com.zui.filemanager", "io.moreless.tide",
                "com.ss.android.ugc.aweme", "com.shonkware.droidmodloader", "com.estrongs.android.pop",
                "com.dragon.read", "com.tblenovo.center", "com.xiaoji.egggame",
                "com.cz.GJ2X", "com.jamcz.powerdumper", "com.miku.tool.p3", "com.phoenix.read",
                "com.zui.calculator", "com.local.neardrop", "com.quark.browser", "vpn.wjkc.com",
                "com.cffyzp.szt", "com.lenovo.club.app", "com.zui.recorder", "com.lenovo.legionzone",
                "com.mihoyo.hyperion", "com.twilight.toolsapp", "bin.mt.plus", "com.zui.calendar",
                "com.valvesoftware.android.steam.community", "com.valvesoftware.steamlink",
                "com.zui.weather", "com.lenovo.menu_assistant.hd", "com.local.adskip",
                "com.zui.contacts", "com.zui.gallery", "com.tg.launcher", "com.tplink.ipc",
                "com.UCMobile", "com.netease.uu", "com.v2ray.ang", "mark.via",
                "com.ruijie.wifim", "cn.wps.moffice_eng", "com.zui.camera", "com.newskyer.draw",
                "com.max.xiaoheihe", "com.iflytek.inputmethod", "com.xunlei.browser", "com.twitter.android",
                "com.caribdis.eternum", "com.limelight.unofficialA", "cn.axi.gamepad.an",
                "com.zui.deskclock", "com.android.settings", "com.android.calculator2",
                "com.google.android.calculator", "com.android.gallery3d", "com.google.android.apps.photos",
                "com.android.documentsui", "com.android.deskclock", "com.google.android.deskclock"
        }) ICON_STYLE_PKG.put(p, TileView.ICON_CONTAIN);
    }

    /** 按应用名兜底：不同 ROM 包名会变，中文名相对稳定 */
    private static int styleByLabel(String label) {
        if (label == null) return -1;
        // 米哈游/二次元立绘：底部普遍带 logo，留边同时解决焦点和水印
        if (label.contains("原神") || label.contains("星穹") || label.contains("绝区零")
                || label.contains("崩坏") || label.contains("鸣潮") || label.contains("哔哩哔哩")
                || label.contains("bilibili") || label.contains("B站"))
            return TileView.ICON_LETTER;
        if (label.contains("雀魂") || label.contains("明日方舟") || label.contains("碧蓝")
                || label.contains("FGO") || label.contains("白银之城") || label.contains("Silver Palace"))
            return TileView.ICON_FILL;
        // 符号型：主体小、留白多
        if (label.contains("设置") || label.contains("计算器") || label.contains("相册")
                || label.contains("图库") || label.contains("文件") || label.contains("MT管理器")
                || label.contains("时钟") || label.contains("日历") || label.contains("指南针")
                || label.contains("录音") || label.contains("相机"))
            return TileView.ICON_CONTAIN;
        return -1;
    }

    /** 谁都没命中时按图标自身特征猜：留白占比 / 颜色丰富度 */
    private int guessIconStyle(AppInfo a) {
        Bitmap b = iconOf(a);
        if (b == null) return TileView.ICON_FILL;
        Rect r = boundsOf(a);
        if (r != null) {
            float full = b.getWidth() * (float) b.getHeight();
            if (full > 0 && r.width() * (float) r.height() / full < 0.28f)
                return TileView.ICON_CONTAIN;
        }
        // RGB 种类少（近似单色/双色符号）→ contain；色彩丰富（立绘/海报）→ fill
        return countColors(b, r) < 10 ? TileView.ICON_CONTAIN : TileView.ICON_FILL;
    }

    private static int countColors(Bitmap b, Rect bounds) {
        HashSet<Integer> seen = new HashSet<>();
        Rect r = bounds != null ? bounds : new Rect(0, 0, b.getWidth(), b.getHeight());
        int step = Math.max(1, Math.min(r.width(), r.height()) / 28);
        for (int y = r.top; y < r.bottom; y += step) {
            for (int x = r.left; x < r.right; x += step) {
                int c = b.getPixel(x, y);
                if (Color.alpha(c) < 160) continue;
                // 忽略 alpha（抗锯齿渐变），只量化 RGB 到 4bit/通道
                int q = ((Color.red(c) >> 4) << 8) | ((Color.green(c) >> 4) << 4) | (Color.blue(c) >> 4);
                seen.add(q);
                if (seen.size() >= 12) return seen.size();
            }
        }
        return seen.size();
    }

    /** 覆盖优先级：用户逐个指定 > 手工包表 > 标签启发 > 图标特征 */
    private int styleOf(AppInfo a) {
        if (a == null) return TileView.ICON_FILL;
        int ov = getSharedPreferences(PREF_ICON, MODE_PRIVATE)
                .getInt("style_" + a.pkg, -1);
        if (ov >= TileView.ICON_FILL && ov <= TileView.ICON_HOLO) return ov;
        Integer cached = styleCache.get(a.pkg);
        if (cached != null) return cached;
        int st = ICON_STYLE_PKG.containsKey(a.pkg) ? ICON_STYLE_PKG.get(a.pkg) : -1;
        if (st < 0) st = styleByLabel(a.label);
        if (st < 0) st = guessIconStyle(a);
        styleCache.put(a.pkg, st);
        return st;
    }

    /** 米哈游星铁 / 绝区零 / 崩三图标底部带 miHoYo 条；虹彩无框模式需裁掉，避免深色底角 */
    private float holoBottomCropOf(String pkg) {
        if (pkg == null) return 0f;
        if (pkg.contains("hkrpg") || pkg.endsWith(".Nap") || pkg.equals("com.miHoYo.bh3")) {
            return 0.105f;
        }
        return 0f;
    }

    /** 编辑态「图标」按钮：循环切换选中磁贴的适配样式并落盘 */
    private void cycleIconStyle() {
        TileSpec s = specOf(selectedTile);
        if (s == null || s.isSystem()) return;
        AppInfo a = findApp(s.id);
        if (a == null) return;
        int next = (styleOf(a) + 1) % 4;
        getSharedPreferences(PREF_ICON, MODE_PRIVATE).edit()
                .putInt("style_" + s.id, next).commit();
        if (selectedTile != null) {
            selectedTile.setIconStyle(next);
            selectedTile.setHoloBottomCrop(next == TileView.ICON_HOLO ? holoBottomCropOf(s.id) : 0f);
        }
        toast("图标：" + STYLE_NAME[next]);
        updateToolbar();
    }

    // ================= 角色 =================

    private void checkRole() {
        RoleManager rm = getSystemService(RoleManager.class);
        boolean held = rm != null && rm.isRoleHeld(RoleManager.ROLE_HOME);
        if (rolePill != null) rolePill.setVisibility(held ? View.GONE : View.VISIBLE);
    }

    private void requestHome() {
        RoleManager rm = getSystemService(RoleManager.class);
        if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_HOME)) {
            startActivityForResult(rm.createRequestRoleIntent(RoleManager.ROLE_HOME), REQ_HOME);
        } else {
            try {
                startActivity(new Intent(android.provider.Settings.ACTION_HOME_SETTINGS));
            } catch (Exception ignored) { Logs.once("MainActivity.java:12408", ignored); }
        }
    }

    /** 设置里的「切换默认桌面」：没拿到 Home 角色时请求余白，已经是默认时打开系统桌面选择 */
    private void switchDefaultHome() {
        if (!homeHeld()) {
            requestHome();
            return;
        }
        hideSettings();
        openHomeSettings();
    }

    private void openHomeSettings() {
        // AOSP / 大部分 ROM 的「默认桌面」设置页
        try {
            startActivity(new Intent(android.provider.Settings.ACTION_HOME_SETTINGS));
            return;
        } catch (Throwable ignored) { Logs.once("MainActivity.java:12428", ignored); }
        // 少数 ROM 只认字符串 action
        try {
            startActivity(new Intent("android.settings.HOME_SETTINGS"));
            return;
        } catch (Throwable ignored) { Logs.once("MainActivity.java:12434", ignored); }
        // 最后兜底：系统 Home 选择器，让用户选择其他桌面
        try {
            Intent home = new Intent(Intent.ACTION_MAIN);
            home.addCategory(Intent.CATEGORY_HOME);
            home.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(Intent.createChooser(home, "选择默认桌面"));
        } catch (Throwable ignored) {
            toast("当前系统没有默认桌面设置入口");
        }
    }

    private AiLive2DView findAiView() {
        if (board != null) {
            for (int i = 0; i < board.getChildCount(); i++) {
                View v = board.getChildAt(i);
                if (v instanceof TileView && ((TileView) v).getAiView() != null) {
                    return ((TileView) v).getAiView();
                }
            }
        }
        return null;
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == AiLive2DView.REQ_VOICE) {
            if (resultCode == RESULT_OK && data != null) {
                java.util.ArrayList<String> results = data.getStringArrayListExtra(
                        RecognizerIntent.EXTRA_RESULTS);
                String text = results == null || results.isEmpty() ? "" : results.get(0);
                if (text != null && !text.trim().isEmpty()) {
                    AiLive2DView ai = findAiView();
                    if (ai != null) ai.submitText(text);
                } else {
                    toast("没有听清，再说一次");
                }
            } else {
                toast("已取消语音输入");
            }
            return;
        }
        if (requestCode == REQ_VPN_PREPARE) {
            boolean go = resultCode == RESULT_OK && vpnPendingStart;
            vpnPendingStart = false;
            if (go) startVpnService();
            else toast("未授予 VPN 权限");
            return;
        }
        if (requestCode == REQ_WIDGET_BIND_BACK) {
            if (resultCode == RESULT_OK && pendingWidgetId >= 0 && pendingBackTileId != null) {
                AppWidgetProviderInfo info = widgetManager == null ? null
                        : widgetManager.getAppWidgetInfo(pendingWidgetId);
                if (info == null) info = pendingWidgetInfo;
                if (info == null) {
                    releasePendingWidget();
                    toast("米游社战绩组件绑定失败");
                } else {
                    commitBackWidget(pendingBackTileId, pendingWidgetId, info);
                }
            } else {
                releasePendingWidget();
                toast("已取消关联米游社战绩组件");
            }
            return;
        }
        if (requestCode == REQ_WIDGET_BIND) {
            if (resultCode == RESULT_OK && pendingWidgetId >= 0) {
                AppWidgetProviderInfo info = widgetManager == null ? null
                        : widgetManager.getAppWidgetInfo(pendingWidgetId);
                if (info == null) info = pendingWidgetInfo;
                if (info == null) {
                    releasePendingWidget();
                    toast("小组件绑定失败");
                } else {
                    configureOrCommitWidget(pendingWidgetId, info);
                }
            } else {
                releasePendingWidget();
                toast("已取消添加小组件");
            }
            return;
        }
        if (requestCode == REQ_WIDGET_CONFIGURE) {
            if (resultCode == RESULT_OK && pendingWidgetId >= 0) {
                commitWidget(pendingWidgetId, pendingWidgetInfo);
            } else {
                releasePendingWidget();
                toast("已取消小组件配置");
            }
            return;
        }
        if (requestCode == REQ_UNINSTALL) {
            String finished = uninstallCurrentPkg;
            boolean removed = finished != null && !packageInstalled(finished);
            // 有的 ROM 卸载成功后返回 RESULT_CANCELED，以包是否还在为准；
            // 接近同时返回 RESULT_OK 时也直接按成功处理，避免包管理器延迟造成误判。
            boolean success = resultCode == RESULT_OK || removed;
            uninstallInFlight = false;
            if (finished != null) pickedPkgs.remove(finished);
            if (success) {
                markAppsDirty(finished, false, true, true);
                ui.postDelayed(this::launchNextUninstall, 450);
            } else {
                uninstallQueue.clear();
                uninstallCurrentPkg = null;
                if (multiSelect) exitMultiSelect();
                toast("已取消卸载");
            }
            return;
        }
        if (requestCode == REQ_HOME) checkRole();
        if (requestCode == REQ_BG && resultCode == RESULT_OK
                && data != null && data.getData() != null) {
            Bitmap b = decodeBg(data.getData());
            if (b == null) {
                toast("图片读取失败");
                bgPickTarget = 0;
                return;
            }
            if (bgPickTarget == 1) {
                saveAppsBg(b);
                replaceAppsBgBitmap(b);
                appsWall = 3;
                Settings.setAppsWall(this, appsWall);
                applyAppsPaneBackground();
                refreshSettings();
                toast("全部应用页背景 · 相册图片");
            } else {
                saveBg(b);
                replaceBgBitmap(b);
                wall = 3;
                saveWall();
                applyWall();
                refreshSettings();
                toast("桌面背景 · 相册图片");
            }
            bgPickTarget = 0;
        }
        if ((requestCode == REQ_PIC_ADD || requestCode == REQ_PIC_EDIT
                || requestCode == REQ_VIDEO_ADD || requestCode == REQ_VIDEO_EDIT)
                && resultCode == RESULT_OK && data != null) {
            handlePickedPictures(data, requestCode);
        }
    }

    // ================= 小工具 =================

    // ===== 统一提示节流：同一消息短期内不重复；不同消息复用同一个 Toast 不排队 =====
    private Toast toastInstance;
    private String lastToastMsg;
    private long lastToastAt;
    private static final long TOAST_SAME_MS = 2500;   // 相同消息最小间隔

    private void toast(String msg) {
        long now = System.currentTimeMillis();
        // 同一条消息 2.5s 内不重复弹（连点/循环触发时防刷屏）
        if (msg.equals(lastToastMsg) && now - lastToastAt < TOAST_SAME_MS) return;
        lastToastMsg = msg;
        lastToastAt = now;
        if (toastInstance == null) {
            toastInstance = Toast.makeText(this, msg, Toast.LENGTH_SHORT);
        } else {
            toastInstance.setText(msg);   // 复用，取消上一条排队
        }
        toastInstance.show();
    }

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private static int withAlpha(int color, int alpha) {
        return Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color));
    }

    private static int darken(int color, float factor) {
        return Color.rgb(Math.round(Color.red(color) * factor),
                Math.round(Color.green(color) * factor),
                Math.round(Color.blue(color) * factor));
    }

    private static int lighten(int color, float amount) {
        return Color.rgb(Math.round(Color.red(color) + (255 - Color.red(color)) * amount),
                Math.round(Color.green(color) + (255 - Color.green(color)) * amount),
                Math.round(Color.blue(color) + (255 - Color.blue(color)) * amount));
    }

    /** 编辑态右侧快速滚动条：拖滑块按 ScrollView 可滚动比例跳到对应位置 */
    private class FastScrollBar extends View {
        private final android.graphics.Paint thumbPaint = new android.graphics.Paint();
        private float thumbTop, thumbH;
        private float trackTop, trackH;

        FastScrollBar(Context c) {
            super(c);
            thumbPaint.setColor(lightSkin ? 0xFFB6C2D4 : (pixelSkin ? px(0xFFB6C2D4) : 0xFFFFFFFF));   // 浅色皮肤用浅灰胶囊
        }

        @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
            super.onSizeChanged(w, h, ow, oh);
            // 轨道留状态栏高度 + 工具栏高度 + 上下边距
            trackTop = insetTop + dp(EDIT_BAR_H) + dp(16);
            trackH = Math.max(dp(40), h - trackTop - dp(24));
            thumbH = Math.max(dp(36), trackH * 0.18f);
            updateThumb();
        }

        /** 按当前 scrollY 更新滑块位置（只改字段+invalidate，不 requestLayout） */
        void updateThumb() {
            if (startScroll == null || trackH <= 0) return;
            int range = scrollRange();
            float ratio = range > 0 ? (float) startScroll.getScrollY() / range : 0f;
            thumbTop = trackTop + ratio * (trackH - thumbH);
            invalidate();
        }

        private int scrollRange() {
            if (board == null || startScroll == null) return 0;
            return Math.max(0, board.getHeight() - startScroll.getHeight()
                    + startScroll.getPaddingTop() + startScroll.getPaddingBottom());
        }

        @Override protected void onDraw(android.graphics.Canvas c) {
            super.onDraw(c);
            if (getVisibility() != View.VISIBLE) return;
            float x = getWidth() * 0.5f;
            // 仅一枚不透明白色胶囊滑块（无竖线轨道、无握持线）
            c.drawRoundRect(x - dp(9), thumbTop, x + dp(9), thumbTop + thumbH,
                    dp(9), dp(9), thumbPaint);
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    // 只有点在白色滑块上才接管，其余区域放行给磁贴（避免挡住右上角锁按钮）
                    float x = getWidth() * 0.5f;
                    boolean onThumb = e.getX() >= x - dp(14) && e.getX() <= x + dp(14)
                            && e.getY() >= thumbTop - dp(6) && e.getY() <= thumbTop + thumbH + dp(6);
                    if (!onThumb) return false;
                    fastScrollDragging = true;
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (fastScrollDragging) moveTo(e.getY());
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    fastScrollDragging = false;
                    return true;
            }
            return super.onTouchEvent(e);
        }

        private void moveTo(float y) {
            // 下限必须是轨道顶部，不能用当前 thumbTop——否则往上拖会被钳住，只能下拖
            float center = Math.max(trackTop + thumbH / 2f,
                    Math.min(trackTop + trackH - thumbH / 2f, y));
            float ratio = (center - thumbH / 2f - trackTop) / Math.max(1f, trackH - thumbH);
            ratio = Math.max(0f, Math.min(1f, ratio));
            startScroll.scrollTo(0, Math.round(scrollRange() * ratio));
            thumbTop = trackTop + ratio * (trackH - thumbH);
            invalidate();
        }
    }
    /** Ronova 桌面：赤月、黑羽剪影、星尘与极细红线。 */
    private static class RonovaBackdrop extends android.graphics.drawable.Drawable {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path wing = new Path();
        private final float d;

        RonovaBackdrop(android.content.Context c) {
            d = c.getResources().getDisplayMetrics().density;
        }

        @Override public void draw(Canvas c) {
            int w = getBounds().width(), h = getBounds().height();
            if (w <= 0 || h <= 0) return;
            p.setStyle(Paint.Style.FILL);
            p.setShader(new LinearGradient(0, 0, 0, h,
                    new int[]{0xFF060407, 0xFF0A0508, 0xFF060407}, null, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, w, h, p);
            p.setShader(new RadialGradient(w * 0.78f, h * 0.08f, Math.max(w, h) * 0.46f,
                    new int[]{0x3DC8102E, 0x12C8102E, 0x00C8102E}, null, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, w, h, p);
            p.setShader(null);

            // 赤月：只留一圈暗红轮廓，不抢磁贴
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(Math.max(1f, d * 1.1f));
            p.setColor(0x33C8102E);
            c.drawCircle(w * 0.78f, h * 0.08f, Math.min(w, h) * 0.155f, p);

            // 黑羽剪影：左右各三束长羽，从肩部向屏幕外掠过
            for (int side = -1; side <= 1; side += 2) {
                for (int i = 0; i < 4; i++) {
                    float y0 = h * (0.12f + i * 0.055f);
                    float y1 = h * (0.50f + i * 0.10f);
                    wing.reset();
                    wing.moveTo(side < 0 ? 0 : w, y0);
                    wing.cubicTo(w * (side < 0 ? 0.18f : 0.82f), h * (0.15f + i * 0.06f),
                            w * (side < 0 ? 0.42f : 0.58f), h * (0.22f + i * 0.08f),
                            w * (side < 0 ? 0.55f : 0.45f), y1);
                    p.setStyle(Paint.Style.STROKE);
                    p.setStrokeWidth(d * (5f + i * 1.4f));
                    p.setColor(i % 2 == 0 ? 0x2E1A0B10 : 0x1E12070C);
                    c.drawPath(wing, p);
                    p.setStrokeWidth(Math.max(1f, d * 0.55f));
                    p.setColor(0x28C8102E);
                    c.drawPath(wing, p);
                }
            }

            // 星尘：固定种子，每次重绘位置稳定
            java.util.Random rnd = new java.util.Random(0x524F4E4F5641L);
            p.setStyle(Paint.Style.FILL);
            for (int i = 0; i < 90; i++) {
                float x = rnd.nextFloat() * w;
                float y = rnd.nextFloat() * h * 0.86f;
                float r = (0.4f + rnd.nextFloat() * 1.1f) * d;
                int a = 0x18 + rnd.nextInt(0x38);
                p.setColor((a << 24) | ((i % 7 == 0) ? 0xC8102E : 0xEADFD8));
                c.drawCircle(x, y, r, p);
            }
            // 底部一条极细赤线，像舞台边缘
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(Math.max(1f, d * 0.6f));
            p.setColor(0x33C8102E);
            c.drawLine(w * 0.06f, h * 0.985f, w * 0.94f, h * 0.985f, p);
        }

        @Override public void setAlpha(int alpha) { p.setAlpha(alpha); }
        @Override public void setColorFilter(android.graphics.ColorFilter cf) { p.setColorFilter(cf); }
        @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
    }

    /** Ronova 全部应用页：睡眠图直铺，不加整层黑蒙版。 */
    private static class RonovaAppsBackdrop extends android.graphics.drawable.Drawable {
        private final Bitmap bmp;
        private final Paint p = new Paint(Paint.FILTER_BITMAP_FLAG);
        private final Rect src = new Rect();
        private final RectF dst = new RectF();

        RonovaAppsBackdrop(Bitmap b) { bmp = b; }

        @Override public void draw(Canvas c) {
            int w = getBounds().width(), h = getBounds().height();
            if (bmp == null || bmp.isRecycled() || w <= 0 || h <= 0) return;
            float scale = Math.max(w / (float) bmp.getWidth(), h / (float) bmp.getHeight());
            float sw = w / scale, sh = h / scale;
            float left = (bmp.getWidth() - sw) / 2f, top = (bmp.getHeight() - sh) / 2f;
            src.set(Math.round(left), Math.round(top),
                    Math.round(left + sw), Math.round(top + sh));
            dst.set(0, 0, w, h);
            c.drawBitmap(bmp, src, dst, p);
            // 只加一层极淡的白纱，让深色应用名在暗部也能读；不盖掉画面
            p.setShader(null);
            p.setColor(0x14FFF9F4);
            c.drawRect(0, 0, w, h, p);
            p.setShader(new LinearGradient(0, 0, 0, h,
                    new int[]{0x33060407, 0x00060407, 0x22060407}, null, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, w, h, p);
            p.setShader(null);
        }

        @Override public void setAlpha(int alpha) { p.setAlpha(alpha); }
        @Override public void setColorFilter(android.graphics.ColorFilter cf) { p.setColorFilter(cf); }
        @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
    }

    /** 长按浮窗：menu-bg 居中裁切 + 深赤蒙版 + 16dp 圆角红边。 */
    private static class RonovaMenuBackdrop extends android.graphics.drawable.Drawable {
        private final Bitmap bmp;
        private final Paint p = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
        private final Paint edge = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Rect src = new Rect();
        private final RectF dst = new RectF();
        private final Path clip = new Path();

        RonovaMenuBackdrop(Bitmap b) { bmp = b; }

        @Override public void draw(Canvas c) {
            int w = getBounds().width(), h = getBounds().height();
            if (w <= 0 || h <= 0) return;
            float r = 16f * c.getDensity();
            clip.reset();
            clip.addRoundRect(new RectF(0, 0, w, h), r, r, Path.Direction.CW);
            c.save();
            c.clipPath(clip);
            if (bmp != null && !bmp.isRecycled()) {
                float scale = Math.max(w / (float) bmp.getWidth(), h / (float) bmp.getHeight());
                float sw = w / scale, sh = h / scale;
                float left = (bmp.getWidth() - sw) / 2f, top = (bmp.getHeight() - sh) / 2f;
                src.set(Math.round(left), Math.round(top),
                        Math.round(left + sw), Math.round(top + sh));
                dst.set(0, 0, w, h);
                c.drawBitmap(bmp, src, dst, p);
            }
            p.setShader(null);
            p.setColor(0xC9060407);
            c.drawRect(0, 0, w, h, p);
            p.setShader(new LinearGradient(0, 0, 0, h,
                    new int[]{0xCC120A0E, 0xE6060407}, null, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, w, h, p);
            p.setShader(null);
            c.restore();
            edge.setStyle(Paint.Style.STROKE);
            edge.setStrokeWidth(Math.max(1f, c.getDensity()));
            edge.setColor(0x88C8102E);
            c.drawRoundRect(new RectF(0, 0, w, h), r, r, edge);
        }

        @Override public void setAlpha(int alpha) { p.setAlpha(alpha); }
        @Override public void setColorFilter(android.graphics.ColorFilter cf) { p.setColorFilter(cf); }
        @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
    }

    /** 设置页的深色渐变 + 顶部品红辉光 + 细网格 */
    private static class SettingsBackdrop extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float density;

        SettingsBackdrop(Context c) {
            super(c);
            density = c.getResources().getDisplayMetrics().density;
            setWillNotDraw(false);
        }

        private int d(float v) { return Math.round(v * density); }

        @Override protected void onDraw(Canvas canvas) {
            int w = getWidth(), h = getHeight();
            if (SKIN_RONOVA) {
                paint.setShader(new LinearGradient(0, 0, 0, h,
                        new int[]{0xFF060407, 0xFF0A0508, 0xFF060407},
                        null, Shader.TileMode.CLAMP));
                canvas.drawRect(0, 0, w, h, paint);
                paint.setShader(new RadialGradient(w * 0.78f, -h * 0.02f,
                        Math.max(w, h) * 0.52f,
                        new int[]{0x40C8102E, 0x12C8102E, 0x00C8102E},
                        null, Shader.TileMode.CLAMP));
                canvas.drawRect(0, 0, w, h, paint);
                paint.setShader(null);
                paint.setColor(0x14C8102E);
                paint.setStrokeWidth(d(1));
                for (int y = 0; y < h * 0.5f; y += d(26)) {
                    canvas.drawLine(0, y, w, y, paint);
                }
                return;
            }
            if (SKIN_MOON) {
                paint.setShader(new LinearGradient(0, 0, 0, h,
                        new int[]{0xFF040817, 0xFF0A1233, 0xFF060B22},
                        null, Shader.TileMode.CLAMP));
                canvas.drawRect(0, 0, w, h, paint);
                paint.setShader(new RadialGradient(w * 0.80f, h * 0.10f,
                        Math.max(w, h) * 0.58f,
                        new int[]{0x4A3B63C8, 0x1E3A4FA8, 0x003A4FA8},
                        null, Shader.TileMode.CLAMP));
                canvas.drawRect(0, 0, w, h, paint);
                paint.setShader(new RadialGradient(w * 0.10f, h * 0.84f,
                        Math.max(w, h) * 0.50f,
                        new int[]{0x2E5140A6, 0x122A2C78, 0x002A2C78},
                        null, Shader.TileMode.CLAMP));
                canvas.drawRect(0, 0, w, h, paint);
                paint.setShader(null);
                // 稀疏星点
                java.util.Random r = new java.util.Random(0x5345544EL);
                paint.setStyle(Paint.Style.FILL);
                for (int i = 0; i < 90; i++) {
                    float x = r.nextFloat() * w, y = r.nextFloat() * h;
                    float rad = (0.6f + r.nextFloat() * 1.4f) * density;
                    paint.setColor((0x24 + r.nextInt(0x70)) << 24 | ((i % 4 == 0) ? 0x9CC7FF : 0xE6F1FF));
                    canvas.drawCircle(x, y, rad, paint);
                }
                // 右上月轮与星轨水印
                float cxm = w * 0.86f, cym = h * 0.10f, rm = Math.min(w, h) * 0.24f;
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(d(1f));
                paint.setColor(0x3A9BC8FF);
                canvas.drawCircle(cxm, cym, rm, paint);
                paint.setColor(0x267FB0F0);
                canvas.drawCircle(cxm, cym, rm * 1.28f, paint);
                paint.setStyle(Paint.Style.FILL);
                paint.setShader(new RadialGradient(cxm - rm * 0.3f, cym - rm * 0.32f, rm * 1.4f,
                        new int[]{0x55EAF3FF, 0x2A9EC8FF, 0x00000000},
                        null, Shader.TileMode.CLAMP));
                canvas.drawCircle(cxm, cym, rm * 0.86f, paint);
                paint.setShader(null);
                return;
            }
            if (SKIN_CANDY) {
                paint.setShader(new LinearGradient(0, 0, 0, h,
                        new int[]{0xFFF8FAFD, 0xFFF5F7FB, 0xFFF2F5FA},
                        null, Shader.TileMode.CLAMP));
                canvas.drawRect(0, 0, w, h, paint);
                paint.setShader(new RadialGradient(w * 0.84f, -h * 0.08f,
                        Math.max(w, h) * 0.76f,
                        new int[]{0x142457F5, 0x082457F5, 0x002457F5},
                        null, Shader.TileMode.CLAMP));
                canvas.drawRect(0, 0, w, h, paint);
                paint.setShader(new RadialGradient(w * 0.04f, h * 0.96f,
                        Math.max(w, h) * 0.56f,
                        new int[]{0x0C0F8F8E, 0x060F8F8E, 0x000F8F8E},
                        null, Shader.TileMode.CLAMP));
                canvas.drawRect(0, 0, w, h, paint);
                paint.setShader(null);
                // 与桌面同一套细腻点阵，避免设置页又回到网格纸。
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(0x0C0F172A);
                float dot = Math.max(1f, 0.85f * density);
                float step = 24f * density;
                for (float x = 0; x < w; x += step) {
                    for (float y = 0; y < h; y += step) canvas.drawCircle(x, y, dot, paint);
                }
                return;
            }
            paint.setShader(new LinearGradient(0, 0, 0, h,
                    SKIN_LIGHT ? new int[]{0xFFFBFCFF, 0xFFF5F7FB, 0xFFF0F4FA}
                               : new int[]{0xFF151117, 0xFF0B0A0E, 0xFF070709},
                    null, Shader.TileMode.CLAMP));
            canvas.drawRect(0, 0, w, h, paint);

            paint.setShader(new RadialGradient(w * 0.82f, -h * 0.08f,
                    Math.max(w, h) * 0.78f,
                    SKIN_LIGHT ? new int[]{0x142457F5, 0x082457F5, 0x002457F5}
                               : new int[]{0x42D80073, 0x10D80073, 0x00D80073},
                    null, Shader.TileMode.CLAMP));
            canvas.drawRect(0, 0, w, h, paint);

            paint.setShader(null);
            paint.setColor(SKIN_LIGHT ? 0x0A0F172A : 0x06FFFFFF);
            paint.setStrokeWidth(d(1));
            for (int x = 0; x < w; x += d(50)) canvas.drawLine(x, 0, x, h * 0.72f, paint);
            for (int y = 0; y < h * 0.72f; y += d(50)) canvas.drawLine(0, y, w, y, paint);
        }
    }

    /** 设置行左侧的线稿图标 */
    private static class GlyphView extends View {
        static final int IMAGE = 0, PALETTE = 1, GRID = 2, FLOW = 3, FLIP = 4,
                CLOCK = 5, PLAY = 6, FILM = 7, SPARK = 8, LOCK = 9, UNLOCK = 10,
                SAVE = 11, LAYERS = 12, HOME = 13, EYE = 14, BROOM = 15,
                WAVE = 16, PINCH = 17, BELL = 18, SHIELD = 19, GUIDE = 20,
                INFO = 21, RESET = 22, WIDGET = 23, CHECK = 24, MORE = 25,
                SLIDERS = 26, PLUS = 27, TRASH = 28, BACK = 29, CLOSE = 30, BATTERY = 31, BOX = 32,
                CHAT = 33, MAIL = 34, CODE = 35;

        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private int color = 0xFFB9B6C1;
        private final int type;

        GlyphView(Context c, int type) {
            super(c);
            this.type = type;
            setWillNotDraw(false);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.45f);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
        }

        void setGlyphColor(int c) {
            color = c;
            invalidate();
        }

        @Override protected void onDraw(Canvas canvas) {
            float w = getWidth(), h = getHeight();
            float s = Math.min(w, h) / 24f;
            canvas.save();
            canvas.translate((w - 24f * s) / 2f, (h - 24f * s) / 2f);
            canvas.scale(s, s);
            paint.setColor(SKIN_LIGHT ? 0xFF55657D : color);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.45f);
            Path p = new Path();
            switch (type) {
                case IMAGE:
                    roundRect(canvas, 3, 4, 21, 20, 2.5f);
                    circle(canvas, 8, 9, 1.6f, false);
                    p.moveTo(4.5f, 17); p.lineTo(9.5f, 11.5f); p.lineTo(13f, 14.8f);
                    p.lineTo(16.5f, 11f); p.lineTo(20f, 17f); canvas.drawPath(p, paint);
                    break;
                case PALETTE:
                    circle(canvas, 12, 12, 8, true);
                    paint.setStyle(Paint.Style.FILL);
                    dot(canvas, 8, 8, 1.25f); dot(canvas, 13, 7, 1.25f);
                    dot(canvas, 17, 11, 1.25f); dot(canvas, 15, 16, 1.25f);
                    break;
                case GRID:
                    roundRect(canvas, 4, 4, 10, 10, 1.5f);
                    roundRect(canvas, 14, 4, 20, 10, 1.5f);
                    roundRect(canvas, 4, 14, 10, 20, 1.5f);
                    roundRect(canvas, 14, 14, 20, 20, 1.5f);
                    break;
                case FLOW:
                    roundRect(canvas, 3, 6, 9, 12, 1.5f);
                    roundRect(canvas, 15, 6, 21, 12, 1.5f);
                    p.moveTo(10, 18); p.lineTo(18, 18); p.moveTo(16, 15); p.lineTo(19, 18);
                    p.lineTo(16, 21); canvas.drawPath(p, paint);
                    break;
                case FLIP:
                    roundRect(canvas, 3, 5, 10, 11, 1.5f);
                    roundRect(canvas, 14, 13, 21, 19, 1.5f);
                    p.moveTo(11, 8); p.lineTo(16, 8); p.lineTo(14, 6);
                    p.moveTo(13, 16); p.lineTo(8, 16); p.lineTo(10, 18);
                    canvas.drawPath(p, paint);
                    break;
                case CLOCK:
                    circle(canvas, 12, 12, 8, true);
                    p.moveTo(12, 12); p.lineTo(12, 7); p.moveTo(12, 12); p.lineTo(16, 14);
                    canvas.drawPath(p, paint);
                    break;
                case PLAY:
                    circle(canvas, 12, 12, 8, true);
                    p.moveTo(9.5f, 7.5f); p.lineTo(17f, 12f); p.lineTo(9.5f, 16.5f);
                    p.close(); canvas.drawPath(p, paint);
                    break;
                case FILM:
                    roundRect(canvas, 3, 5, 21, 19, 2.5f);
                    p.moveTo(7, 5); p.lineTo(7, 19); p.moveTo(17, 5); p.lineTo(17, 19);
                    canvas.drawPath(p, paint);
                    roundRect(canvas, 10, 8, 14, 11, 1f);
                    break;
                case SPARK:
                    p.moveTo(12, 3); p.lineTo(14, 10); p.lineTo(21, 12); p.lineTo(14, 14);
                    p.lineTo(12, 21); p.lineTo(10, 14); p.lineTo(3, 12); p.lineTo(10, 10);
                    p.close(); canvas.drawPath(p, paint);
                    break;
                case BATTERY:
                    roundRect(canvas, 3, 7, 19, 18, 2.5f);
                    p.moveTo(20, 10); p.lineTo(22, 10); p.lineTo(22, 15); p.lineTo(20, 15);
                    canvas.drawPath(p, paint);
                    p.moveTo(12, 8.5f); p.lineTo(9.2f, 12.8f); p.lineTo(11.6f, 12.8f);
                    p.lineTo(9.8f, 16.5f); canvas.drawPath(p, paint);
                    break;
                case LOCK:
                case UNLOCK:
                    roundRect(canvas, 5, 11, 19, 20, 2f);
                    p.moveTo(8, 11); p.cubicTo(8, 5, 16, 5, 16, 11);
                    if (type == UNLOCK) { p.lineTo(18.5f, 13); }
                    canvas.drawPath(p, paint);
                    circle(canvas, 12, 15.5f, 1f, false);
                    break;
                case SAVE:
                    roundRect(canvas, 4, 4, 20, 20, 2f);
                    roundRect(canvas, 7, 4, 17, 10, 1f);
                    roundRect(canvas, 7, 14, 17, 19, 1f);
                    break;
                case LAYERS:
                    p.moveTo(12, 3.5f); p.lineTo(20, 8); p.lineTo(12, 12.5f); p.lineTo(4, 8);
                    p.close(); canvas.drawPath(p, paint);
                    p.moveTo(4, 12.5f); p.lineTo(12, 17); p.lineTo(20, 12.5f);
                    p.moveTo(4, 16.5f); p.lineTo(12, 21); p.lineTo(20, 16.5f);
                    canvas.drawPath(p, paint);
                    break;
                case HOME:
                    p.moveTo(4, 11); p.lineTo(12, 4); p.lineTo(20, 11);
                    canvas.drawPath(p, paint);
                    p.moveTo(6.5f, 10); p.lineTo(6.5f, 20); p.lineTo(17.5f, 20);
                    p.lineTo(17.5f, 10); canvas.drawPath(p, paint);
                    roundRect(canvas, 10, 14, 14, 20, 1f);
                    break;
                case EYE:
                    p.moveTo(3, 12); p.cubicTo(6, 7, 18, 7, 21, 12);
                    p.cubicTo(18, 17, 6, 17, 3, 12); canvas.drawPath(p, paint);
                    circle(canvas, 12, 12, 2.5f, true);
                    break;
                case BROOM:
                    p.moveTo(5, 20); p.lineTo(18, 5); canvas.drawPath(p, paint);
                    p.moveTo(3, 17); p.lineTo(10, 10); p.moveTo(5, 19); p.lineTo(12, 12);
                    p.moveTo(3, 20); p.lineTo(9, 14); canvas.drawPath(p, paint);
                    break;
                case WAVE:
                    p.moveTo(5, 16); p.lineTo(5, 19); p.moveTo(10, 12); p.lineTo(10, 20);
                    p.moveTo(15, 9); p.lineTo(15, 20); p.moveTo(20, 5); p.lineTo(20, 20);
                    canvas.drawPath(p, paint);
                    break;
                case PINCH:
                    p.moveTo(4, 9); p.lineTo(9, 12); p.lineTo(4, 15);
                    p.moveTo(20, 9); p.lineTo(15, 12); p.lineTo(20, 15);
                    p.moveTo(9, 12); p.lineTo(15, 12); canvas.drawPath(p, paint);
                    break;
                case BELL:
                    p.moveTo(7, 17); p.cubicTo(5, 11, 8, 5, 12, 5);
                    p.cubicTo(16, 5, 19, 11, 17, 17); p.lineTo(7, 17);
                    canvas.drawPath(p, paint);
                    p.moveTo(4, 17); p.lineTo(20, 17);
                    p.moveTo(10, 20); p.quadTo(12, 22, 14, 20); canvas.drawPath(p, paint);
                    break;
                case SHIELD:
                    p.moveTo(12, 3); p.lineTo(19, 6); p.lineTo(18, 13);
                    p.cubicTo(17, 18, 14, 20, 12, 21);
                    p.cubicTo(10, 20, 7, 18, 6, 13); p.lineTo(5, 6); p.close();
                    canvas.drawPath(p, paint);
                    break;
                case GUIDE:
                    p.moveTo(12, 6); p.cubicTo(8, 3, 4, 4, 3, 5); p.lineTo(3, 18);
                    p.cubicTo(6, 17, 10, 17, 12, 19);
                    p.cubicTo(14, 17, 18, 17, 21, 18); p.lineTo(21, 5);
                    p.cubicTo(18, 4, 14, 3, 12, 6); canvas.drawPath(p, paint);
                    p.moveTo(12, 7); p.lineTo(12, 19); canvas.drawPath(p, paint);
                    break;
                case INFO:
                    circle(canvas, 12, 12, 8, true);
                    paint.setStyle(Paint.Style.FILL);
                    dot(canvas, 12, 7.5f, 0.8f);
                    paint.setStyle(Paint.Style.STROKE);
                    p.moveTo(12, 10.5f); p.lineTo(12, 16); canvas.drawPath(p, paint);
                    break;
                case RESET:
                    p.moveTo(5, 12); p.cubicTo(5, 6, 11, 4, 16, 6);
                    p.cubicTo(20, 8, 21, 13, 18, 17);
                    p.cubicTo(15, 21, 8, 20, 5.5f, 16);
                    p.moveTo(5, 7); p.lineTo(5, 12); p.lineTo(10, 12);
                    canvas.drawPath(p, paint);
                    break;
                case WIDGET:
                    roundRect(canvas, 4, 4, 10, 10, 1.5f);
                    roundRect(canvas, 14, 4, 20, 10, 1.5f);
                    roundRect(canvas, 4, 14, 10, 20, 1.5f);
                    p.moveTo(17, 14); p.lineTo(17, 20); p.moveTo(14, 17); p.lineTo(20, 17);
                    canvas.drawPath(p, paint);
                    break;
                case CHECK:
                    p.moveTo(4, 12); p.lineTo(9, 18); p.lineTo(20, 6); canvas.drawPath(p, paint);
                    break;
                case MORE:
                    paint.setStyle(Paint.Style.FILL);
                    dot(canvas, 6, 12, 1.3f); dot(canvas, 12, 12, 1.3f); dot(canvas, 18, 12, 1.3f);
                    break;
                case SLIDERS:
                    p.moveTo(4, 7); p.lineTo(20, 7); p.moveTo(4, 17); p.lineTo(20, 17);
                    p.moveTo(4, 12); p.lineTo(20, 12); canvas.drawPath(p, paint);
                    paint.setStyle(Paint.Style.FILL);
                    dot(canvas, 8, 7, 1.6f); dot(canvas, 15, 12, 1.6f); dot(canvas, 10, 17, 1.6f);
                    break;
                case PLUS:
                    p.moveTo(12, 5); p.lineTo(12, 19); p.moveTo(5, 12); p.lineTo(19, 12);
                    canvas.drawPath(p, paint);
                    break;
                case TRASH:
                    roundRect(canvas, 6, 7, 18, 20, 2f);
                    p.moveTo(4, 7); p.lineTo(20, 7); p.moveTo(9, 4); p.lineTo(15, 4);
                    p.moveTo(10, 11); p.lineTo(10, 17); p.moveTo(14, 11); p.lineTo(14, 17);
                    canvas.drawPath(p, paint);
                    break;
                case BACK:
                    p.moveTo(14, 4); p.lineTo(6, 12); p.lineTo(14, 20); canvas.drawPath(p, paint);
                    break;
                case CLOSE:
                    p.moveTo(6, 6); p.lineTo(18, 18); p.moveTo(18, 6); p.lineTo(6, 18);
                    canvas.drawPath(p, paint);
                    break;
                case BOX:
                    roundRect(canvas, 4, 7, 20, 19, 1.5f);
                    p.moveTo(4, 11); p.lineTo(20, 11);
                    p.moveTo(12, 7); p.lineTo(12, 11);
                    p.moveTo(8, 15); p.lineTo(16, 15);
                    canvas.drawPath(p, paint);
                    break;
                case CHAT:
                    roundRect(canvas, 3, 5, 21, 17, 4f);
                    p.moveTo(7.5f, 17); p.lineTo(6.5f, 21); p.lineTo(11.5f, 17);
                    canvas.drawPath(p, paint);
                    paint.setStyle(Paint.Style.FILL);
                    dot(canvas, 8, 11, 1.1f); dot(canvas, 12, 11, 1.1f); dot(canvas, 16, 11, 1.1f);
                    break;
                case MAIL:
                    roundRect(canvas, 3, 5, 21, 19, 2.5f);
                    p.moveTo(4, 7); p.lineTo(12, 13); p.lineTo(20, 7);
                    canvas.drawPath(p, paint);
                    break;
                case CODE:
                    p.moveTo(9, 7); p.lineTo(4, 12); p.lineTo(9, 17);
                    p.moveTo(15, 7); p.lineTo(20, 12); p.lineTo(15, 17);
                    p.moveTo(13, 5); p.lineTo(11, 19);
                    canvas.drawPath(p, paint);
                    break;
            }
            canvas.restore();
        }

        private void roundRect(Canvas c, float l, float t, float r, float b, float radius) {
            Path p = new Path();
            p.addRoundRect(new RectF(l, t, r, b), radius, radius, Path.Direction.CW);
            c.drawPath(p, paint);
        }

        private void circle(Canvas c, float cx, float cy, float r, boolean stroke) {
            paint.setStyle(stroke ? Paint.Style.STROKE : Paint.Style.FILL);
            c.drawCircle(cx, cy, r, paint);
            paint.setStyle(Paint.Style.STROKE);
        }

        private void dot(Canvas c, float cx, float cy, float r) {
            paint.setStyle(Paint.Style.FILL);
            c.drawCircle(cx, cy, r, paint);
            paint.setStyle(Paint.Style.STROKE);
        }
    }

    /** 设置页开关：比系统 Switch 更贴近深色卡片 */
    private static class SettingsToggle extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float density;
        private boolean checked;

        SettingsToggle(Context c, boolean checked) {
            super(c);
            density = c.getResources().getDisplayMetrics().density;
            this.checked = checked;
            setWillNotDraw(false);
        }

        private int d(float v) { return Math.round(v * density); }

        void setChecked(boolean v) { checked = v; invalidate(); }

        @Override protected void onMeasure(int widthSpec, int heightSpec) {
            setMeasuredDimension(SKIN_RONOVA ? d(44) : (SKIN_CANDY ? d(52) : d(38)),
                    SKIN_RONOVA ? d(24) : (SKIN_CANDY ? d(30) : d(22)));
        }

        @Override protected void onDraw(Canvas canvas) {
            float w = SKIN_RONOVA ? d(44) : (SKIN_CANDY ? d(52) : d(38));
            float h = SKIN_RONOVA ? d(24) : (SKIN_CANDY ? d(30) : d(22));
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(checked ? ACCENT : (SKIN_RONOVA ? 0xFF2A0F16
                    : (SKIN_CANDY ? 0xFFEEF2F9 : (SKIN_LIGHT ? 0xFFDCE4EE : 0x24FFFFFF))));
            if (SKIN_RONOVA && checked) {
                paint.setShadowLayer(d(7), 0, 0, 0x99C8102E);
            }
            canvas.drawRoundRect(new RectF(0, 0, w, h), h / 2f, h / 2f, paint);
            paint.clearShadowLayer();
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(d(1));
            paint.setColor(checked ? 0x33FFFFFF : (SKIN_RONOVA ? 0x66C8102E
                    : (SKIN_CANDY ? 0xFFE2E8F0 : (SKIN_LIGHT ? 0xFFCBD5E1 : 0x18FFFFFF))));
            canvas.drawRoundRect(new RectF(0, 0, w, h), h / 2f, h / 2f, paint);
            float cx = checked ? w - (SKIN_RONOVA ? d(12) : (SKIN_CANDY ? d(15) : d(11)))
                    : (SKIN_RONOVA ? d(12) : (SKIN_CANDY ? d(15) : d(11)));
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(checked ? 0xFFFFFFFF : (SKIN_LIGHT ? 0xFFFFFFFF : 0xFF9996A2));
            canvas.drawCircle(cx, h / 2f, SKIN_RONOVA ? d(8) : (SKIN_CANDY ? d(11) : d(8)), paint);
        }
    }

    /** 背景行右侧的 5 个色点，当前项带白色选中环 */
    /** 浅色壁纸上的白字：先描一圈深色边，再填字，避免只靠单层阴影糊掉 */
    private static class OutlineTextView extends TextView {
        private final float density;
        private final float strokeDp;
        private final int strokeColor;

        OutlineTextView(Context c, float strokeDp, int strokeColor) {
            super(c);
            density = c.getResources().getDisplayMetrics().density;
            this.strokeDp = strokeDp;
            this.strokeColor = strokeColor;
        }

        @Override protected void onDraw(Canvas c) {
            Paint p = getPaint();
            int color = p.getColor();
            Paint.Style style = p.getStyle();
            float width = p.getStrokeWidth();
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(strokeDp * density);
            p.setColor(strokeColor);
            super.onDraw(c);
            p.setStyle(style == Paint.Style.STROKE ? Paint.Style.FILL : style);
            p.setStrokeWidth(width);
            p.setColor(color);
            super.onDraw(c);
        }
    }

    private static class SwatchStrip extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float density;
        private final int selected;
        /** 与选择器保持一致：3 相册图片 / 4 系统壁纸 / 5 皮肤默认 */
        private static final int COUNT = 3;

        SwatchStrip(Context c, int selected) {
            super(c);
            density = c.getResources().getDisplayMetrics().density;
            this.selected = selected;
            setWillNotDraw(false);
        }

        private int d(float v) { return Math.round(v * density); }

        @Override protected void onMeasure(int widthSpec, int heightSpec) {
            setMeasuredDimension(d(72), d(30));
        }

        @Override protected void onDraw(Canvas canvas) {
            float cy = getHeight() / 2f;
            float radius = d(7.2f);
            float step = d(21f);
            float first = d(8);
            for (int i = 0; i < COUNT; i++) {
                float cx = first + i * step;
                Path clip = new Path();
                clip.addCircle(cx, cy, radius, Path.Direction.CW);
                canvas.save();
                canvas.clipPath(clip);
                paint.setStyle(Paint.Style.FILL);
                paint.setShader(null);
                if (i == 0) {
                    // 相册图片：天空渐变 + 太阳 + 山，一眼能认出是照片而不是纯色
                    paint.setShader(new LinearGradient(cx - radius, cy - radius,
                            cx + radius, cy + radius,
                            new int[]{0xFF9FD9F6, 0xFF3E6F97}, null, Shader.TileMode.CLAMP));
                    canvas.drawCircle(cx, cy, radius, paint);
                    paint.setShader(null);
                    paint.setColor(0xFFFFF1CF);
                    canvas.drawCircle(cx + radius * 0.42f, cy - radius * 0.34f, radius * 0.2f, paint);
                    Path hill = new Path();
                    hill.moveTo(cx - radius, cy + radius);
                    hill.lineTo(cx - radius * 0.2f, cy - radius * 0.02f);
                    hill.lineTo(cx + radius * 0.22f, cy + radius * 0.6f);
                    hill.lineTo(cx + radius, cy + radius * 0.1f);
                    hill.lineTo(cx + radius, cy + radius);
                    hill.close();
                    paint.setColor(0xFF2C4A5E);
                    canvas.drawPath(hill, paint);
                } else if (i == 1) {
                    // 系统壁纸：跟随壁纸引擎，用深色斜渐变示意
                    paint.setShader(new LinearGradient(cx - radius, cy - radius,
                            cx + radius, cy + radius,
                            new int[]{0xFF35333A, 0xFF7F7B86}, null, Shader.TileMode.CLAMP));
                    canvas.drawCircle(cx, cy, radius, paint);
                } else {
                    // 皮肤默认：随当前皮肤，用扫描渐变示意
                    paint.setShader(new SweepGradient(cx, cy,
                            new int[]{0xFF0C0C0E, 0xFF39363F, 0xFF0C0C0E}, null));
                    canvas.drawCircle(cx, cy, radius, paint);
                }
                canvas.restore();
                paint.setShader(null);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(d(1));
                paint.setColor(0x30FFFFFF);
                canvas.drawCircle(cx, cy, radius, paint);
                // 旧值 0/1/2 已不在选择器里，不点亮任何一颗，避免暗示还能选纯色
                if (selected >= 3 && i == selected - 3) {
                    paint.setStrokeWidth(d(1.6f));
                    paint.setColor(0xF2FFFFFF);
                    canvas.drawCircle(cx, cy, radius + d(2.2f), paint);
                }
            }
        }
    }

    /** 强调色行右侧的 6 个色点 */
    private static class AccentDots extends View {
        private static final int[] COLORS = {0xFF2457F5, 0xFF0F8F8E, 0xFF334155,
                0xFF7C4DFF, 0xFFFF7A1A, 0xFF23A55A};
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float density;
        private final int selectedColor;

        AccentDots(Context c, int selectedColor) {
            super(c);
            density = c.getResources().getDisplayMetrics().density;
            this.selectedColor = selectedColor;
            setWillNotDraw(false);
        }

        private int d(float v) { return Math.round(v * density); }

        @Override protected void onMeasure(int widthSpec, int heightSpec) {
            setMeasuredDimension(d(108), d(30));
        }

        @Override protected void onDraw(Canvas canvas) {
            float cy = getHeight() / 2f;
            float radius = d(6.6f);
            float step = d(18.5f);
            float first = d(7);
            for (int i = 0; i < COLORS.length; i++) {
                float cx = first + i * step;
                paint.setStyle(Paint.Style.FILL);
                paint.setShader(null);
                paint.setColor(COLORS[i]);
                canvas.drawCircle(cx, cy, radius, paint);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(d(1));
                paint.setColor(0x22FFFFFF);
                canvas.drawCircle(cx, cy, radius, paint);
                if (COLORS[i] == selectedColor) {
                    paint.setStrokeWidth(d(1.6f));
                    paint.setColor(0xF2FFFFFF);
                    canvas.drawCircle(cx, cy, radius + d(2.2f), paint);
                }
            }
        }
    }
// ================= 绝区零 · 新艾利都终端（ZZZ 皮肤，0.3.188） =================
    // 数据源全部来自真实设备：已装应用 allApps（图标现画成 112px PNG dataURL）、
    // 真实启动记录（yohaku_zzz prefs）、系统电量 / 内存 / 存储 / 开机时长、Weather 缓存。
    // JS 侧（assets/zzz/index.html）通过 YohakuZzz.bootstrap()/dynamic()/info() 取 JSON 快照。

    private static final String ZZZ_PREF = "yohaku_zzz";
    private static final HashMap<String, String> ZZZ_EN = new HashMap<>();
    static {
        ZZZ_EN.put("com.tencent.mm", "WECHAT");
        ZZZ_EN.put("com.ss.android.ugc.aweme", "DOUYIN");
        ZZZ_EN.put("tv.danmaku.bili", "BILIBILI");
        ZZZ_EN.put("tv.danmaku.bilibilihd", "BILIBILI");
        ZZZ_EN.put("com.miHoYo.Yuanshen", "GENSHIN");
        ZZZ_EN.put("com.miHoYo.hkrpg", "STARRAIL");
        ZZZ_EN.put("com.miHoYo.hkrpg.bilibili", "STARRAIL");
        ZZZ_EN.put("com.miHoYo.Nap", "ZENLESS");
        ZZZ_EN.put("com.silverpalace.cn", "PALACE");
        ZZZ_EN.put("com.tencent.tmgp.sgame", "HOK");
        ZZZ_EN.put("com.tencent.tmgp.pubgmhd", "PUBGM");
        ZZZ_EN.put("com.tencent.mobileqq", "QQ");
        ZZZ_EN.put("com.eg.android.AlipayGphone", "ALIPAY");
        ZZZ_EN.put("com.autonavi.minimap", "AMAP");
        ZZZ_EN.put("com.baidu.BaiduMap", "BAIDUMAP");
        ZZZ_EN.put("com.tencent.qqmusic", "QQMUSIC");
        ZZZ_EN.put("com.netease.cloudmusic", "NETEASE");
        ZZZ_EN.put("com.MobileTicket", "RAIL12306");
        ZZZ_EN.put("com.xingin.xhs", "RED");
        ZZZ_EN.put("com.larus.nova", "DOUBAO");
        ZZZ_EN.put("com.taobao.taobao", "TAOBAO");
        ZZZ_EN.put("com.jingdong.app.mall", "JD");
        ZZZ_EN.put("com.android.settings", "SETTINGS");
        ZZZ_EN.put("com.android.calculator2", "CALC");
        ZZZ_EN.put("com.android.calendar", "CALENDAR");
        ZZZ_EN.put("com.android.deskclock", "CLOCK");
        ZZZ_EN.put("com.android.camera", "CAMERA");
        ZZZ_EN.put("com.android.soundrecorder", "RECORDER");
        ZZZ_EN.put("com.android.documentsui", "FILES");
        ZZZ_EN.put("com.android.gallery3d", "GALLERY");
        ZZZ_EN.put("com.android.chrome", "CHROME");
        ZZZ_EN.put("com.microsoft.emmx", "EDGE");
        ZZZ_EN.put("com.android.vending", "PLAY");
        ZZZ_EN.put("com.tencent.wework", "WEWORK");
        ZZZ_EN.put("com.sina.weibo", "WEIBO");
        ZZZ_EN.put("com.smile.gifmaker", "KUAISHOU");
        ZZZ_EN.put("com.zhihu.android", "ZHIHU");
    }
    /** 默认收藏：按顺序取本机真实安装的前 4 个，一个都没装时再按应用列表顺序补 */
    private static final String[] ZZZ_DEFAULT_FAVS = {
            "com.miHoYo.Nap", "tv.danmaku.bili", "com.tencent.mm", "com.tencent.qqmusic",
            "com.larus.nova", "com.miHoYo.Yuanshen", "com.eg.android.AlipayGphone", "com.autonavi.minimap"
    };

    private final ZzzSkinView.Host zzzHost = new ZzzSkinView.Host() {
        @Override public String zzzBootstrapJson() { return zzzBootJson; }
        @Override public String zzzDynamicJson() { return zzzDynJson; }
        @Override public String zzzInfoJson() { return zzzBuildInfoJson(); }
        @Override public String zzzNewsJson() { return ZzzNews.json(); }
        @Override public void zzzOnLaunch(String pkg) { zzzHandleLaunch(pkg); }
        @Override public void zzzOnOpenSettings() { showSettings(); }
        @Override public void zzzOnOpenUrl(String url) { zzzOpenNewsUrl(url); }
        @Override public void zzzOnSetFavs(String json) { zzzSaveFavs(json); }
        @Override public void zzzOnSetPicks(String json) { zzzSavePicks(json); }
        @Override public void zzzOnHaptic() { zzzBuzz(); }
        @Override public void zzzOnPage(String page) { /* 页面位置只记在 ZzzSkinView.lastPage，返回键用 */ }
        @Override public void zzzOnInputFocus(boolean on) { if (zzzView != null) zzzView.setInputFocus(on); }
        @Override public void zzzOnDropClear() { DropFlash.clearDesktopPhoto(MainActivity.this); zzzPushedDrop = ""; }
        @Override public void zzzOnOpenDropLibrary() { zzzOpenDropLibrary(); }
        @Override public String zzzCalendarJson() { return zzzReadCalendarJson(); }
        @Override public void zzzOnAddEvent() { zzzAddCalendarEvent(); }
        @Override public void zzzOnRequestCalendar() { zzzRequestCalendarPerm(); }
    };

    /** onCreate 末尾（应用列表就绪后）：生成快照并开始加载 assets/zzz 页面 */
    private void zzzStart() {
        zzzPushedBoot = null;
        zzzPushedDyn = null;
        zzzPushSnapshots();
        if (zzzView != null) {
            long code = 0;
            try { code = pm.getPackageInfo(getPackageName(), 0).getLongVersionCode(); } catch (Throwable ignored) { Logs.once("MainActivity.java:13479", ignored); }
            zzzView.load((int) code);
            zzzPushDropPhoto();   // 隔空投送：上次留下的投送照片（页面加载完由 onPageFinished 补推）
        }
        // CH.01 通告条 · 新闻快讯滚动：先用缓存（页面加载完补推），再按 TTL 触发一次联网刷新
        ZzzNews.load(this);
        zzzPushNews();
        zzzNewsTick();
    }

    /** CH.04 绳网推送新闻页：点新闻卡 → 系统浏览器打开原文（只放行 http/https） */
    /** 绝区零 CH.01 隔空投送收图牌：点整块 → 打开投送文件管理页（与设置「共享文件夹 · 管理」同一页面 DropLibraryActivity） */
    private void zzzOpenDropLibrary() {
        try {
            startActivity(new Intent(MainActivity.this, DropLibraryActivity.class));
        } catch (Throwable t) {
            Logs.once("MainActivity.java:zzzOpenDropLibrary", t);
            Toast.makeText(this, "打不开投送文件管理", Toast.LENGTH_SHORT).show();
        }
    }

    private void zzzOpenNewsUrl(String url) {
        try {
            if (url == null) return;
            String u = url.trim();
            if (!(u.startsWith("http://") || u.startsWith("https://"))) return;
            android.content.Intent it = new android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(u));
            it.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(it);
        } catch (Throwable t) {
            android.util.Log.w("YohakuZzz", "open news url failed", t);
            Toast.makeText(this, "没有可打开网页的浏览器", Toast.LENGTH_SHORT).show();
        }
    }

    /** 绝区零 CH.01 通告条 · 新闻快讯：页面随 updateClock 每 60 秒问一次（ZzzNews 内部 10 分钟 TTL，过期才真联网） */
    private void zzzNewsTick() {
        if (!zzzSkin || zzzView == null) return;
        ZzzNews.refresh(this, () -> ui.post(() -> {
            if (!zzzSkin || zzzView == null) return;
            zzzPushNews();
        }));
    }

    /** 把 ZzzNews 当前这批复盘 JSON 推给页面（同一批 ZzzSkinView 自己去重） */
    private void zzzPushNews() {
        if (!zzzSkin || zzzView == null) return;
        String j = ZzzNews.json();
        if (j != null && !j.isEmpty()) zzzView.pushNews(j);
    }

    /* ---------------- CH.04 日程：读系统日历今日日程 / 打开系统日历新建 / 申请读权限 ---------------- */

    private static final int REQ_ZZZ_CAL = 9003;

    /** 读系统日历今日 00:00–24:00 的日程（CalendarContract.Instances 已展开重复日程）；没权限返回 {"perm":0,"items":[]} */
    private String zzzReadCalendarJson() {
        org.json.JSONObject o = new org.json.JSONObject();
        org.json.JSONArray arr = new org.json.JSONArray();
        boolean perm = false;
        try {
            perm = checkSelfPermission(android.Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED;
            o.put("perm", perm ? 1 : 0);
            if (perm) {
                java.util.Calendar c = java.util.Calendar.getInstance();
                c.set(java.util.Calendar.HOUR_OF_DAY, 0);
                c.set(java.util.Calendar.MINUTE, 0);
                c.set(java.util.Calendar.SECOND, 0);
                c.set(java.util.Calendar.MILLISECOND, 0);
                long ds = c.getTimeInMillis();
                c.add(java.util.Calendar.DAY_OF_MONTH, 1);
                long de = c.getTimeInMillis();
                android.net.Uri uri = android.provider.CalendarContract.Instances.CONTENT_URI.buildUpon()
                        .appendPath(String.valueOf(ds)).appendPath(String.valueOf(de)).build();
                String[] proj = {
                        android.provider.CalendarContract.Instances.TITLE,
                        android.provider.CalendarContract.Instances.BEGIN,
                        android.provider.CalendarContract.Instances.END,
                        android.provider.CalendarContract.Instances.ALL_DAY,
                        android.provider.CalendarContract.Instances.EVENT_LOCATION,
                        android.provider.CalendarContract.Instances.CALENDAR_DISPLAY_NAME };
                android.database.Cursor cur = null;
                try {
                    cur = getContentResolver().query(uri, proj, null, null,
                            android.provider.CalendarContract.Instances.BEGIN + " ASC");
                    while (cur != null && cur.moveToNext() && arr.length() < 40) {
                        String t = cur.getString(0);
                        if (t == null || t.trim().isEmpty()) continue;
                        org.json.JSONObject it = new org.json.JSONObject();
                        it.put("t", t.trim());
                        it.put("s", cur.getLong(1));
                        it.put("e", cur.getLong(2));
                        if (cur.getInt(3) == 1) it.put("allday", 1);
                        String loc = cur.getString(4);
                        if (loc != null && !loc.trim().isEmpty()) it.put("l", loc.trim());
                        String cal = cur.getString(5);
                        if (cal != null && !cal.trim().isEmpty()) it.put("c", cal.trim());
                        arr.put(it);
                    }
                } catch (SecurityException se) {
                    perm = false;
                    o.put("perm", 0);
                    arr = new org.json.JSONArray();
                } finally {
                    if (cur != null) { try { cur.close(); } catch (Throwable ignored) { Logs.once("MainActivity.java:zzzcal", ignored); } }
                }
            }
            o.put("items", arr);
            o.put("at", System.currentTimeMillis());
        } catch (Throwable t) {
            try { o.put("perm", perm ? 1 : 0); o.put("items", arr); } catch (Throwable ignored) { Logs.once("MainActivity.java:zzzcal2", ignored); }
        }
        return o.toString();
    }

    /** CH.04 日程：日期牌「+」→ 调起系统日历新建日程界面（ACTION_INSERT 无需 WRITE_CALENDAR 写权限）；默认从下一个整点起 1 小时 */
    private void zzzAddCalendarEvent() {
        try {
            long now = System.currentTimeMillis();
            long begin = ((now / 3600000L) + 1) * 3600000L;
            android.content.Intent it = new android.content.Intent(android.content.Intent.ACTION_INSERT);
            it.setData(android.provider.CalendarContract.Events.CONTENT_URI);
            it.putExtra(android.provider.CalendarContract.EXTRA_EVENT_BEGIN_TIME, begin);
            it.putExtra(android.provider.CalendarContract.EXTRA_EVENT_END_TIME, begin + 3600000L);
            it.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(it);
        } catch (Throwable t) {
            android.util.Log.w("YohakuZzz", "add calendar event failed", t);
            Toast.makeText(this, "没有可用的日历应用", Toast.LENGTH_SHORT).show();
        }
    }

    /** CH.04 日程：申请读取日历权限（已授权就直接推一份最新日程） */
    private void zzzRequestCalendarPerm() {
        if (checkSelfPermission(android.Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED) {
            zzzPushCalendar();
            return;
        }
        try {
            requestPermissions(new String[]{ android.Manifest.permission.READ_CALENDAR }, REQ_ZZZ_CAL);
        } catch (Throwable t) {
            android.util.Log.w("YohakuZzz", "request calendar perm failed", t);
        }
    }

    /** 读一份最新的系统日历今日日程推给绝区零页面（授权回调 / 回到桌面时调用） */
    private void zzzPushCalendar() {
        if (!zzzSkin || zzzView == null) return;
        try { zzzView.pushCalendar(zzzReadCalendarJson()); } catch (Throwable t) { Logs.once("MainActivity.java:zzzcalpush", t); }
    }

    /** 隔空投送 · 桌面收图：把最近一张投送照片（DropFlash 留的副本）连同本机 127.0.0.1 地址推给 ZZZ 页面；没变就不推 */
    private void zzzPushDropPhoto() {
        if (!zzzSkin || zzzView == null) return;
        try {
            org.json.JSONObject d = DropFlash.lastDesktopPhoto(this);
            String json = "";
            if (d != null) {
                String url = zzzView.dropPhotoUrl(d.optString("file"));
                if (!url.isEmpty()) {
                    d.put("url", url);
                    d.put("popupClosed", DropFlash.lastOverlayClosedAt(this));   // 页面重载 / 迟到补推时据此判断弹窗是否已关（关过就不再播特效）
                    json = d.toString();
                }
            }
            if (json.equals(zzzPushedDrop)) return;
            zzzPushedDrop = json;
            if (!json.isEmpty()) zzzView.pushDropPhoto(json);
        } catch (Throwable t) {
            android.util.Log.w("YohakuZzz", "push drop photo failed", t);
        }
    }

    /** 隔空投送 · 投送弹窗已关：通知绝区零页面停掉天气条渐变特效 / 「新文件」牌，并刷新缓存的收图 JSON（带最新 popupClosed） */
    private void zzzPushDropFxStop() {
        if (!zzzSkin || zzzView == null) return;
        zzzView.pushDropFxStop();
        zzzPushedDrop = "";
        zzzPushDropPhoto();
    }

    /**
     * 空月之歌 · 隔空投送：投送到达（DropFlash 主线程回调，info = {name,file,at,size,kind}）→
     * 主页面远月上空的「延时星轨」+ 右侧「新文件」牌（投送浮窗还开着就一直播；弹窗关了由 OverlayListener 停）。
     * 同绝区零：只对「刚到的这条」起特效（20s 内且弹窗还没关过）；在全部应用页收到 → 先回主页面再播。
     */
    private void moonPushDropPhoto(org.json.JSONObject info) {
        if (!moonSkin || moonDesk == null) return;
        try {
            org.json.JSONObject d = info != null ? info : DropFlash.lastDesktopPhoto(this);
            if (d == null) return;
            long at = d.optLong("at", 0);
            String name = d.optString("name", "");
            String key = at + "|" + name;
            if (key.equals(moonDropKey)) return;                                // 同一条投送不重复起特效
            boolean fresh = at > 0 && Math.abs(System.currentTimeMillis() - at) < 20000;
            boolean popupGone = at > 0 && DropFlash.lastOverlayClosedAt(this) > at;   // 弹窗在这条投送之后已经关了 → 不播
            if (!fresh || popupGone) return;
            moonDropKey = key;
            if (pane == PANE_APPS && !settingsOpen) showStart();                 // 在全部应用页收到 → 先回主页面（同绝区零回 CH.01）
            moonDesk.showDropFx(name);
        } catch (Throwable t) {
            android.util.Log.w("YohakuMoon", "push drop fx failed", t);
        }
    }

    /** 主线程：重算三份快照（bootstrap 全量 + dynamic）并推到页面（页面没加载完时由 onPageFinished 再推一次） */
    private void zzzPushSnapshots() {
        if (!zzzSkin || zzzView == null) return;
        try {
            zzzSeedFavsIfNeeded();
            org.json.JSONArray appsArr = zzzAppsArray();
            org.json.JSONArray favsArr = new org.json.JSONArray(zzzFavs());
            org.json.JSONArray picksArr = new org.json.JSONArray(zzzPicksJson());
            org.json.JSONArray recArr = zzzRecentsArray();
            org.json.JSONArray lauArr = zzzLaunchesArray();
            org.json.JSONObject boot = new org.json.JSONObject();
            boot.put("apps", appsArr);
            boot.put("favs", favsArr);
            boot.put("picks", picksArr);
            boot.put("recents", recArr);
            boot.put("launches", lauArr);
            zzzInfoJson = zzzInfoObject().toString();
            boot.put("info", new org.json.JSONObject(zzzInfoJson));
            zzzBootJson = boot.toString();
            zzzDynJson = zzzDynamicObject().toString();
            // 省电：bootstrap 装着全部应用图标（dataURL，可达 MB 级）—— 只有应用/收藏/最近/启动记录真变了才重推；
            // 回桌面时电量 / 天气 / uptime 这类易变字段走 dynamic（几 KB）就够
            String sig = appsArr.length() + ":" + appsArr.toString().hashCode() + "|" + favsArr + "|" + picksArr + "|" + recArr + "|" + lauArr;
            if (!sig.equals(zzzPushedBoot)) {
                zzzPushedBoot = sig;
                zzzView.pushApps(zzzBootJson);
            }
            if (!zzzDynJson.equals(zzzPushedDyn)) {
                zzzPushedDyn = zzzDynJson;
                zzzView.pushDynamic(zzzDynJson);
            }
            zzzPushDropPhoto();   // 隔空投送：回桌面时把最近一张投送照片补推给页面（没变就不推）
        } catch (Throwable t) {
            android.util.Log.w("YohakuZzz", "push snapshots failed", t);
        }
        // 本轮现算过图标/归类 → 落盘，下次进程被回收后冷启动直接读回
        if (zzzIconsDirty) zzzSaveDiskIconsAsync();
    }

    /** 只重算动态部分（收藏 / 最近 / 启动记录 / 设备信息）；内容没变就不推 */
    private void zzzPushDynamic() {
        if (!zzzSkin || zzzView == null) return;
        try {
            zzzInfoJson = zzzInfoObject().toString();
            zzzDynJson = zzzDynamicObject().toString();
            if (zzzDynJson.equals(zzzPushedDyn)) return;
            zzzPushedDyn = zzzDynJson;
            zzzView.pushDynamic(zzzDynJson);
        } catch (Throwable ignored) { Logs.once("MainActivity.java:13527", ignored); }
    }

    /** 天气回调等轻量时机：把最新 info 捎给页面（内容没变就不推） */
    private void zzzPushInfo() {
        if (!zzzSkin || zzzView == null) return;
        try {
            zzzInfoJson = zzzInfoObject().toString();
            zzzDynJson = zzzDynamicObject().toString();
            if (zzzDynJson.equals(zzzPushedDyn)) return;
            zzzPushedDyn = zzzDynJson;
            zzzView.pushDynamic(zzzDynJson);
        } catch (Throwable ignored) { Logs.once("MainActivity.java:13539", ignored); }
    }

    private org.json.JSONObject zzzDynamicObject() throws Exception {
        org.json.JSONObject d = new org.json.JSONObject();
        d.put("favs", new org.json.JSONArray(zzzFavs()));
        d.put("picks", new org.json.JSONArray(zzzPicksJson()));
        d.put("recents", zzzRecentsArray());
        d.put("launches", zzzLaunchesArray());
        d.put("info", new org.json.JSONObject(zzzInfoJson));
        return d;
    }

    private org.json.JSONArray zzzAppsArray() {
        zzzLoadDiskIcons();   // 先用上次落盘的图标/归类（按 lastUpdateTime 校验），缺的才现算
        org.json.JSONArray arr = new org.json.JSONArray();
        final String self = getPackageName();
        for (AppInfo a : allApps) {
            if (a == null || a.pkg == null || a.pkg.isEmpty() || self.equals(a.pkg)) continue;
            try {
                org.json.JSONObject o = new org.json.JSONObject();
                o.put("id", a.pkg);
                o.put("cn", a.label == null || a.label.isEmpty() ? a.pkg : a.label);
                o.put("en", zzzEnOf(a.pkg));
                o.put("cat", zzzIsGame(a.pkg) ? "game" : "app");
                String icon = zzzIconDataUrl(a);
                if (icon != null && !icon.isEmpty()) o.put("icon", icon);
                arr.put(o);
            } catch (Throwable ignored) { Logs.once("MainActivity.java:13565", ignored); }
        }
        return arr;
    }

    private String zzzEnOf(String pkg) {
        String hit = ZZZ_EN.get(pkg);
        if (hit != null) return hit;
        int dot = pkg.lastIndexOf('.');
        String tail = dot >= 0 ? pkg.substring(dot + 1) : pkg;
        tail = tail.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9_]", "");
        if (tail.isEmpty()) tail = "APP";
        if (tail.length() > 12) tail = tail.substring(0, 12);
        return tail;
    }

    /** 系统是否把该应用归为游戏（PackageManager FLAG_IS_GAME / CATEGORY_GAME） */
    private boolean zzzIsGame(String pkg) {
        Boolean hit = zzzGameCache.get(pkg);
        if (hit != null) return hit;
        boolean g = false;
        try {
            android.content.pm.ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
            g = (ai.flags & android.content.pm.ApplicationInfo.FLAG_IS_GAME) != 0
                    || ai.category == android.content.pm.ApplicationInfo.CATEGORY_GAME;
        } catch (Throwable ignored) { Logs.once("MainActivity.java:13590", ignored); }
        zzzGameCache.put(pkg, g);
        zzzIconsDirty = true;
        return g;
    }

    /** 应用图标 → 112×112 PNG dataURL（居中贴合，透明留边），按包名缓存 */
    private String zzzIconDataUrl(AppInfo a) {
        String hit = zzzIconCache.get(a.pkg);
        if (hit != null) return hit;
        try {
            Bitmap b = iconOf(a);
            if (b == null || b.getWidth() <= 0 || b.getHeight() <= 0) return "";
            final int S = 112;
            Bitmap out = Bitmap.createBitmap(S, S, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(out);
            float sc = Math.min(S / (float) b.getWidth(), S / (float) b.getHeight());
            int dw = Math.max(1, Math.round(b.getWidth() * sc));
            int dh = Math.max(1, Math.round(b.getHeight() * sc));
            Paint pt = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
            c.drawBitmap(b, new Rect(0, 0, b.getWidth(), b.getHeight()),
                    new Rect((S - dw) / 2, (S - dh) / 2, (S - dw) / 2 + dw, (S - dh) / 2 + dh), pt);
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream(8192);
            out.compress(Bitmap.CompressFormat.PNG, 100, bo);
            out.recycle();
            String url = "data:image/png;base64,"
                    + android.util.Base64.encodeToString(bo.toByteArray(), android.util.Base64.NO_WRAP);
            zzzIconCache.put(a.pkg, url);
            zzzIconsDirty = true;
            return url;
        } catch (Throwable t) {
            return "";
        }
    }

    private static final String ZZZ_ICON_CACHE_FILE = "zzz_icon_cache.json";

    /** 应用增减/更新后重置内存缓存并允许下次重新从磁盘校验加载 */
    private void zzzResetIconCaches() {
        zzzGameCache.clear();
        zzzIconCache.clear();
        zzzDiskLoaded = false;
        zzzIconsDirty = false;
    }

    /** 冷启动提速：把上次算好的图标 dataURL / 游戏归类从磁盘读回内存（按 lastUpdateTime 校验，升级过的应用跳过、留给现算） */
    private void zzzLoadDiskIcons() {
        if (zzzDiskLoaded) return;
        zzzDiskLoaded = true;
        long t0 = SystemClock.uptimeMillis();
        try {
            java.io.File f = new java.io.File(getFilesDir(), ZZZ_ICON_CACHE_FILE);
            if (!f.exists()) return;
            long len = f.length();
            if (len <= 0 || len > 64L * 1024 * 1024) return;
            String s = new String(java.nio.file.Files.readAllBytes(f.toPath()), java.nio.charset.StandardCharsets.UTF_8);
            org.json.JSONObject root = new org.json.JSONObject(s);
            if (root.optInt("v", 0) != 1) return;
            org.json.JSONObject cached = root.optJSONObject("apps");
            if (cached == null) return;
            HashMap<String, Long> vers = new HashMap<>();
            try {
                for (android.content.pm.PackageInfo pi : pm.getInstalledPackages(0)) {
                    vers.put(pi.packageName, pi.lastUpdateTime);
                }
            } catch (Throwable ignored) { Logs.once("MainActivity.java:zzzdisk-vers", ignored); }
            int hit = 0, miss = 0;
            java.util.Iterator<String> it = cached.keys();
            while (it.hasNext()) {
                String pkg = it.next();
                org.json.JSONObject e = cached.optJSONObject(pkg);
                if (e == null) continue;
                String u = e.optString("u", "");
                long t = e.optLong("t", 0);
                Long ver = vers.get(pkg);
                if (u.isEmpty() || t <= 0 || ver == null || ver.longValue() != t) { miss++; continue; }
                zzzIconCache.put(pkg, u);
                if (e.has("g")) zzzGameCache.put(pkg, e.optBoolean("g", false));
                hit++;
            }
            android.util.Log.i("YohakuPerf", "zzzIcons disk hit=" + hit + " miss=" + miss + " " + (SystemClock.uptimeMillis() - t0) + "ms");
        } catch (Throwable t) {
            Logs.once("MainActivity.java:zzzLoadDiskIcons", t);
        }
    }

    /** 把新算出来的图标 dataURL / 游戏归类写盘（后台线程：先写 tmp 再 rename，主线程只做快照） */
    private void zzzSaveDiskIconsAsync() {
        if (!zzzIconsDirty) return;
        zzzIconsDirty = false;
        try {
            final org.json.JSONArray snap = new org.json.JSONArray();
            for (AppInfo a : allApps) {
                if (a == null || a.pkg == null || a.pkg.isEmpty()) continue;
                String u = zzzIconCache.get(a.pkg);
                if (u == null || u.isEmpty()) continue;
                Boolean g = zzzGameCache.get(a.pkg);
                org.json.JSONObject e = new org.json.JSONObject();
                e.put("p", a.pkg);
                e.put("u", u);
                e.put("g", g != null && g);
                snap.put(e);
            }
            if (snap.length() == 0) return;
            final android.content.pm.PackageManager pmBg = pm;
            Thread th = new Thread(() -> {
                java.io.FileOutputStream fo = null;
                java.io.File tmp = new java.io.File(getFilesDir(), ZZZ_ICON_CACHE_FILE + ".tmp");
                java.io.File dst = new java.io.File(getFilesDir(), ZZZ_ICON_CACHE_FILE);
                try {
                    HashMap<String, Long> vers = new HashMap<>();
                    for (android.content.pm.PackageInfo pi : pmBg.getInstalledPackages(0)) {
                        vers.put(pi.packageName, pi.lastUpdateTime);
                    }
                    org.json.JSONObject apps = new org.json.JSONObject();
                    for (int i = 0; i < snap.length(); i++) {
                        org.json.JSONObject e = snap.getJSONObject(i);
                        String pkg = e.getString("p");
                        Long ver = vers.get(pkg);
                        if (ver == null) continue;   // 已卸载的不写
                        org.json.JSONObject out = new org.json.JSONObject();
                        out.put("u", e.getString("u"));
                        out.put("g", e.optBoolean("g", false));
                        out.put("t", ver.longValue());
                        apps.put(pkg, out);
                    }
                    org.json.JSONObject root = new org.json.JSONObject();
                    root.put("v", 1);
                    root.put("apps", apps);
                    fo = new java.io.FileOutputStream(tmp);
                    fo.write(root.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    fo.flush();
                    fo.close();
                    fo = null;
                    if (dst.exists()) dst.delete();
                    if (!tmp.renameTo(dst)) Logs.w("YohakuZzz", "icon cache rename failed");
                } catch (Throwable t) {
                    Logs.once("MainActivity.java:zzzSaveDiskIcons", t);
                } finally {
                    if (fo != null) try { fo.close(); } catch (Throwable t) { Logs.once("MainActivity.java:zzzSaveDiskIconsClose", t); }
                }
            }, "yohaku-zzz-icon-cache");
            th.setDaemon(true);
            th.start();
        } catch (Throwable t) {
            Logs.once("MainActivity.java:zzzSaveDiskIcons2", t);
        }
    }

    private SharedPreferences zzzPrefs() {
        return getSharedPreferences(ZZZ_PREF, MODE_PRIVATE);
    }

    private void zzzSeedFavsIfNeeded() {
        SharedPreferences p = zzzPrefs();
        if (p.contains("favs")) return;
        ArrayList<String> pick = new ArrayList<>();
        for (String pkg : ZZZ_DEFAULT_FAVS) {
            if (findApp(pkg) != null && !pick.contains(pkg)) pick.add(pkg);
            if (pick.size() >= 4) break;
        }
        if (pick.size() < 4) {
            for (AppInfo a : allApps) {
                if (pick.size() >= 4) break;
                if (a != null && a.pkg != null && !pick.contains(a.pkg)) pick.add(a.pkg);
            }
        }
        p.edit().putString("favs", zzzJoin(pick)).apply();
    }

    private static String zzzJoin(java.util.List<String> list) {
        StringBuilder sb = new StringBuilder();
        for (String s : list) {
            if (s == null || s.isEmpty()) continue;
            if (sb.length() > 0) sb.append('\n');
            sb.append(s);
        }
        return sb.toString();
    }

    private static ArrayList<String> zzzSplit(String raw) {
        ArrayList<String> out = new ArrayList<>();
        if (raw == null || raw.isEmpty()) return out;
        for (String s : raw.split("\n")) {
            s = s.trim();
            if (!s.isEmpty() && !out.contains(s)) out.add(s);
        }
        return out;
    }

    private ArrayList<String> zzzFavs() {
        return zzzSplit(zzzPrefs().getString("favs", ""));
    }

    private void zzzSaveFavs(String json) {
        if (json == null) return;
        try {
            org.json.JSONArray arr = new org.json.JSONArray(json);
            ArrayList<String> out = new ArrayList<>();
            for (int i = 0; i < arr.length() && out.size() < 64; i++) {
                String pkg = arr.optString(i, "");
                if (!pkg.isEmpty() && !out.contains(pkg)) out.add(pkg);
            }
            zzzPrefs().edit().putString("favs", zzzJoin(out)).apply();
            zzzPushDynamic();
        } catch (Throwable ignored) { Logs.once("MainActivity.java:13679", ignored); }
    }

    /* ---- CH.01 常用应用槽位（6 格）：按序号存包名，空串 = 该槽自动补位；存 JSON 数组文本 ---- */

    /** 已保存的常用应用槽位 JSON 数组文本（未设置过返回 "[]"） */
    private String zzzPicksJson() {
        String raw = zzzPrefs().getString("picks", "");
        if (raw == null || raw.isEmpty()) return "[]";
        try {
            org.json.JSONArray a = new org.json.JSONArray(raw);
            org.json.JSONArray out = new org.json.JSONArray();
            for (int i = 0; i < a.length() && out.length() < 12; i++) {
                String pkg = a.optString(i, "");
                out.put(pkg == null ? "" : pkg.trim());
            }
            return out.toString();
        } catch (Throwable ignored) {
            return "[]";
        }
    }

    /** 页面 YohakuZzz.setPicks(json)：只收字符串数组（最多 12 项，包名长度上限 200），不合法直接丢弃 */
    private void zzzSavePicks(String json) {
        if (json == null) return;
        try {
            org.json.JSONArray arr = new org.json.JSONArray(json);
            org.json.JSONArray out = new org.json.JSONArray();
            for (int i = 0; i < arr.length() && out.length() < 12; i++) {
                Object v = arr.opt(i);
                String pkg = v instanceof String ? ((String) v).trim() : "";
                if (pkg.length() > 200) pkg = "";
                out.put(pkg);
            }
            zzzPrefs().edit().putString("picks", out.toString()).apply();
            zzzPushDynamic();
        } catch (Throwable ignored) { Logs.once("MainActivity.java:zzzSavePicks", ignored); }
    }

    /** 读取 "a|b|c" 行记录（最近 / 启动日志），保持写入顺序（最新在前） */
    private ArrayList<String[]> zzzPairs(String key, int max) {
        ArrayList<String[]> out = new ArrayList<>();
        String raw = zzzPrefs().getString(key, "");
        if (raw == null || raw.isEmpty()) return out;
        for (String line : raw.split("\n")) {
            if (line.isEmpty()) continue;
            String[] sp = line.split("\\|");
            if (sp.length < 2) continue;
            out.add(sp);
            if (out.size() >= max) break;
        }
        return out;
    }

    private org.json.JSONArray zzzRecentsArray() {
        org.json.JSONArray arr = new org.json.JSONArray();
        for (String[] sp : zzzPairs("recents", 40)) {
            try {
                org.json.JSONObject o = new org.json.JSONObject();
                o.put("id", sp[0]);
                o.put("ts", Long.parseLong(sp[1]));
                arr.put(o);
            } catch (Throwable ignored) { Logs.once("MainActivity.java:13705", ignored); }
        }
        return arr;
    }

    private org.json.JSONArray zzzLaunchesArray() {
        org.json.JSONArray arr = new org.json.JSONArray();
        for (String[] sp : zzzPairs("launches", 240)) {
            try {
                org.json.JSONObject o = new org.json.JSONObject();
                o.put("id", sp[0]);
                o.put("ts", Long.parseLong(sp[1]));
                o.put("g", sp.length > 2 && "1".equals(sp[2]));
                arr.put(o);
            } catch (Throwable ignored) { Logs.once("MainActivity.java:13719", ignored); }
        }
        return arr;
    }

    /** 记一次启动：最近 40 条置顶去重；启动日志 240 条（供 CH.04 近 7 天统计） */
    private void zzzRecordLaunch(String pkg, boolean game) {
        long now = System.currentTimeMillis();
        ArrayList<String[]> rec = zzzPairs("recents", 40);
        rec.removeIf(sp -> pkg.equals(sp[0]));
        rec.add(0, new String[]{pkg, String.valueOf(now)});
        while (rec.size() > 40) rec.remove(rec.size() - 1);
        StringBuilder sb = new StringBuilder();
        for (String[] sp : rec) {
            if (sb.length() > 0) sb.append('\n');
            sb.append(sp[0]).append('|').append(sp[1]);
        }
        ArrayList<String[]> lg = zzzPairs("launches", 240);
        lg.add(0, new String[]{pkg, String.valueOf(now), game ? "1" : "0"});
        while (lg.size() > 240) lg.remove(lg.size() - 1);
        StringBuilder lb = new StringBuilder();
        for (String[] sp : lg) {
            if (lb.length() > 0) lb.append('\n');
            lb.append(sp[0]).append('|').append(sp[1]).append('|').append(sp.length > 2 ? sp[2] : "0");
        }
        zzzPrefs().edit().putString("recents", sb.toString()).putString("launches", lb.toString()).apply();
    }

    private void zzzHandleLaunch(String pkg) {
        if (!zzzSkin) return;
        AppInfo a = findApp(pkg);
        if (a == null) {
            toast("应用已不存在");
            reloadApps();
            zzzPushSnapshots();
            return;
        }
        zzzRecordLaunch(pkg, zzzIsGame(pkg));
        launch(a);
        zzzPushDynamic();
    }

    private void zzzBuzz() {
        try {
            if (!Settings.haptic(this)) return;
            if (root != null) {
                root.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY,
                        HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING);
            }
        } catch (Throwable ignored) { Logs.once("MainActivity.java:13768", ignored); }
    }

    private String zzzBuildInfoJson() {
        try {
            return zzzInfoObject().toString();
        } catch (Throwable t) {
            return "{}";
        }
    }

    /** 设备 / 电量 / 内存 / 存储 / 开机时长 / 天气 / 版本（只读系统服务与 Weather 静态缓存，任意线程可调） */
    private org.json.JSONObject zzzInfoObject() {
        org.json.JSONObject o = new org.json.JSONObject();
        try {
            try {
                Intent b = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
                if (b != null) {
                    int lv = b.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
                    int sc = b.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
                    int st = b.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
                    if (lv >= 0 && sc > 0) o.put("batt", Math.round(lv * 100f / sc));
                    o.put("charging", st == BatteryManager.BATTERY_STATUS_CHARGING
                            || st == BatteryManager.BATTERY_STATUS_FULL);
                }
            } catch (Throwable ignored) { Logs.once("MainActivity.java:13793", ignored); }
            try {
                android.app.ActivityManager am = (android.app.ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
                if (am != null) {
                    android.app.ActivityManager.MemoryInfo mi = new android.app.ActivityManager.MemoryInfo();
                    am.getMemoryInfo(mi);
                    double totalGb = mi.totalMem / 1073741824.0;
                    double usedGb = (mi.totalMem - mi.availMem) / 1073741824.0;
                    o.put("ramUsed", String.format(Locale.US, "%.1f", usedGb));
                    o.put("ramTotal", String.format(Locale.US, totalGb >= 9.5 ? "%.0f" : "%.1f", totalGb));
                    o.put("ramPct", Math.round(usedGb * 100f / Math.max(0.001, totalGb)));
                }
            } catch (Throwable ignored) { Logs.once("MainActivity.java:13805", ignored); }
            try {
                android.os.StatFs sf = new android.os.StatFs(android.os.Environment.getDataDirectory().getPath());
                long total = sf.getTotalBytes();
                long avail = sf.getAvailableBytes();
                o.put("storage", (avail / 1073741824L) + " GB 可用");
                o.put("storagePct", Math.round((total - avail) * 100f / Math.max(1L, total)));
            } catch (Throwable ignored) { Logs.once("MainActivity.java:13812", ignored); }
            try { o.put("uptimeSec", android.os.SystemClock.elapsedRealtime() / 1000L); } catch (Throwable ignored) { Logs.once("MainActivity.java:13813", ignored); }
            try {
                String temp = Weather.temp();
                if (temp != null && !temp.isEmpty()) {
                    o.put("temp", temp);
                    if (Weather.cond() != null) o.put("cond", Weather.cond());
                    if (Weather.humidity() != null) o.put("humidity", Weather.humidity());
                    if (Weather.wind() != null) o.put("wind", Weather.wind());
                    if (Weather.updated() != null) o.put("weatherAt", Weather.updated());
                    if (Weather.city() != null) o.put("city", Weather.city());
                }
            } catch (Throwable ignored) { Logs.once("MainActivity.java:13824", ignored); }
            o.put("device", zzzPrettyDevice());
            o.put("model", Build.MODEL == null ? "" : Build.MODEL);
            try {
                android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
                int pw = Math.max(dm.widthPixels, dm.heightPixels);
                int ph = Math.min(dm.widthPixels, dm.heightPixels);
                o.put("res", pw + " × " + ph);
            } catch (Throwable ignored) { Logs.once("MainActivity.java:13832", ignored); }
            o.put("ver", versionName());
            if (Build.VERSION.RELEASE != null) o.put("android", Build.VERSION.RELEASE);
        } catch (Throwable ignored) { Logs.once("MainActivity.java:13835", ignored); }
        return o;
    }

    private String zzzPrettyDevice() {
        String name = null;
        try {
            name = android.provider.Settings.Global.getString(
                    getContentResolver(), android.provider.Settings.Global.DEVICE_NAME);
        } catch (Throwable ignored) { Logs.once("MainActivity.java:13844", ignored); }
        if (name == null || name.trim().isEmpty()) name = Build.MODEL;
        return name == null ? "YOHAKU DEVICE" : name.trim();
    }

    /** 附近互传 PIN：留空保存 = 关闭 PIN（同 Wi-Fi 首次确认后只要信任即可）；填 1~12 位 = 发送方必须带对 PIN。 */
    private void showLocalSendPinDialog() {
        final EditText et = new EditText(this);
        et.setInputType(android.text.InputType.TYPE_CLASS_NUMBER | android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        et.setHint("留空 = 关闭 PIN；建议 4~6 位数字");
        et.setSingleLine(true);
        String cur = LocalSend.hasPin(this) ? getSharedPreferences("yohaku_localsend", MODE_PRIVATE).getString("pin", "") : "";
        et.setText(cur == null ? "" : cur);
        try { et.setSelection(et.getText() == null ? 0 : et.getText().length()); } catch (Throwable t) { Logs.once("MainActivity.java:lsPinSel", t); }
        int pad = Math.round(18 * getResources().getDisplayMetrics().density);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(pad, pad / 3, pad, 0);
        box.addView(et, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        new AlertDialog.Builder(this)
                .setTitle("附近互传 PIN")
                .setMessage("设置后，其它设备（余白或 LocalSend 客户端）要发文件到这台设备，必须在对方设备上输入这个 PIN。\n留空保存即关闭 PIN。")
                .setView(box)
                .setNegativeButton("取消", null)
                .setNeutralButton("清除 PIN", new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int which) {
                        LocalSend.setPin(MainActivity.this, "");
                        Toast.makeText(MainActivity.this, "已清除附近互传 PIN", Toast.LENGTH_SHORT).show();
                        refreshSettings();
                    }
                })
                .setPositiveButton("保存", new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int which) {
                        String p = et.getText() == null ? "" : et.getText().toString().trim();
                        if (p.length() > 12) p = p.substring(0, 12);
                        LocalSend.setPin(MainActivity.this, p);
                        Toast.makeText(MainActivity.this, p.isEmpty() ? "已关闭附近互传 PIN" : "已设置附近互传 PIN", Toast.LENGTH_SHORT).show();
                        refreshSettings();
                    }
                })
                .show();
    }
}
