package com.yohaku.launcher;

import android.animation.ValueAnimator;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.ImageDecoder;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.AnimatedImageDrawable;
import android.graphics.drawable.Drawable;
import android.os.BatteryManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.animation.DecelerateInterpolator;

import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.time.LocalDate;
import java.time.temporal.WeekFields;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;

/**
 * 空月之歌（MOON）· 「月落」桌面 v3「星落 · 月下少女」—— 无磁贴 · 周星座 · 角色 + 星座左右滑轮换。
 *
 * 设计定稿：桌面「余白迭代文件夹/空月之歌_月落桌面_角色替换星座_v1」（横竖屏两套版式）。
 * 整页 Canvas 自绘：夜空 + 月面地平线底图（assets/moon/desk_bg.jpg / desk_bg_land.jpg）之上，
 * 静态层 = HUD（大钟 / 日期 / 天气 / 远月 / 小月历）+ 月面泊位 Dock + 底注；
 * 轮播层（每页一个「星座 × 角色」）= 星座星幕（星点闪烁 + 流光巡游）+ 壁纸抠像动态角色（哥伦比娅，
 * assets/moon/char_loop.webp，96 帧 24fps 无缝循环，AnimatedImageDrawable）+ 6 个常用应用
 * （竖屏落角色下方星弧，横屏绕角色一圈椭圆星轨环）+ 页头（本周星座 / 角色名）+ 十二座周刻度。
 *
 * 规则：
 *  - 每周一 00:00 按 ISO 周换一座：weekIdx = (ISO周 − 1) % 12（第 1 周北斗，第 52 周金牛）；
 *  - 轮播层 = 12 页（顺序同 MoonDeskView.CONS），默认停在当周那一页；左右滑跟手翻页、松手吸附（470ms）；
 *    上下滑仍为进出全部应用（上滑进入 / 全部应用页下滑退出）；
 *  - 星弧 6 个应用 = 近 7 天使用频率 Top 的常用应用（与全部应用星盘共用打分：系统用量 + 本地启动 + 静态先验），
 *    每周首次算定后锁定整周（存 yohaku_moon_desk），周内不跳动；
 *  - 点星弧图标启动对应应用；点 Dock 启动泊位应用；点底注「上滑 · 全部应用」或向上滑进全部应用页；
 *    空白处长按进设置（与磁贴桌面空白长按一致）；
 *  - 系统「移除动画」/ 省电模式 / 应用页遮挡时：角色退回静态、动效全停、翻页瞬切。
 */
public class MoonDeskView extends View {

    public interface Host {
        List<MainActivity.AppInfo> allApps();
        Bitmap iconOf(MainActivity.AppInfo a);
        List<MainActivity.AppInfo> topApps(int n);
        void onLaunch(MainActivity.AppInfo a);
        void onOpenApps();
        void onOpenSettings();
        boolean hapticEnabled();
    }

    // ===================== 星座数据（与设计稿 mc_data.py 一致） =====================
    private static final String[] GREEK = {"α", "β", "γ", "δ", "ε", "ζ", "η", "θ"};
    private static final int MAX_STARS = 8;
    private static final int MAX_LINKS = 12;

    private static final class Con {
        final String cn, en;
        final String[] names;
        final float[] x, y;     // 本地坐标
        final int[] links;      // [a,b, c,d, ...]
        Con(String cn, String en, String[] names, float[] xy, int[] links) {
            this.cn = cn; this.en = en; this.names = names;
            int n = names.length;
            x = new float[n]; y = new float[n];
            for (int i = 0; i < n; i++) { x[i] = xy[i * 2]; y[i] = xy[i * 2 + 1]; }
            this.links = links;
        }
    }

    private static String[] greek(int n) {
        String[] out = new String[n];
        for (int i = 0; i < n; i++) out[i] = GREEK[i];
        return out;
    }

    private static final Con[] CONS = {
        new Con("北斗", "URSA MAJOR",
                new String[]{"天枢", "天璇", "天玑", "天权", "玉衡", "开阳", "摇光"},
                new float[]{0.44f, 0.54f, 0.00f, 2.68f, 1.86f, 3.28f, 2.90f, 1.80f,
                        5.30f, 1.46f, 8.00f, 0.60f, 10.50f, 0.00f},
                new int[]{0, 1, 1, 2, 2, 3, 3, 0, 3, 4, 4, 5, 5, 6}),
        new Con("仙后", "CASSIOPEIA", greek(5),
                new float[]{0.00f, 0.00f, 2.40f, 3.58f, 4.92f, 0.46f, 7.34f, 3.66f, 10.44f, 0.14f},
                new int[]{0, 1, 1, 2, 2, 3, 3, 4}),
        new Con("猎户", "ORION",
                new String[]{"参宿四", "参宿五", "参宿一", "参宿二", "参宿三", "参宿六", "参宿七"},
                new float[]{1.00f, 1.20f, 7.40f, 1.90f, 2.75f, 5.00f, 4.10f, 4.95f,
                        5.45f, 4.90f, 1.50f, 8.90f, 7.20f, 9.40f},
                new int[]{0, 1, 1, 6, 6, 5, 5, 0, 2, 3, 3, 4}),
        new Con("金牛", "TAURUS", greek(6),
                new float[]{3.20f, 3.70f, 1.40f, 1.90f, 2.20f, 2.90f, 1.70f, 4.80f, 8.60f, 0.50f, 9.00f, 2.20f},
                new int[]{0, 1, 0, 2, 0, 3, 0, 4, 0, 5}),
        new Con("双子", "GEMINI", greek(6),
                new float[]{2.40f, 0.70f, 3.60f, 1.40f, 1.90f, 3.20f, 1.10f, 5.00f, 3.00f, 4.40f, 5.40f, 6.80f},
                new int[]{0, 1, 0, 2, 2, 3, 1, 4, 4, 5}),
        new Con("御夫", "AURIGA", greek(5),
                new float[]{3.40f, 0.60f, 5.40f, 1.40f, 6.60f, 4.40f, 3.20f, 6.80f, 1.40f, 4.20f},
                new int[]{0, 1, 1, 2, 2, 3, 3, 4, 4, 0}),
        new Con("大犬", "CANIS MAJOR", greek(6),
                new float[]{3.20f, 1.30f, 0.80f, 2.30f, 6.80f, 4.40f, 5.60f, 6.80f, 8.70f, 5.50f, 6.10f, 8.00f},
                new int[]{1, 0, 0, 2, 2, 3, 2, 4, 3, 5}),
        new Con("狮子", "LEO", greek(8),
                new float[]{1.60f, 4.40f, 9.20f, 2.40f, 2.00f, 2.20f, 6.40f, 1.60f,
                        4.60f, 0.40f, 2.60f, 1.00f, 1.90f, 3.30f, 6.60f, 3.90f},
                new int[]{4, 5, 5, 2, 2, 6, 6, 0, 2, 3, 3, 1, 1, 7, 7, 3}),
        new Con("天蝎", "SCORPIUS", greek(8),
                new float[]{2.80f, 2.10f, 0.80f, 0.80f, 4.05f, 2.65f, 5.15f, 3.05f,
                        6.15f, 3.75f, 6.60f, 4.75f, 7.60f, 5.85f, 9.80f, 4.90f},
                new int[]{1, 0, 0, 2, 2, 3, 3, 4, 4, 5, 5, 6, 6, 7}),
        new Con("天琴", "LYRA", greek(5),
                new float[]{1.80f, 0.30f, 7.00f, 2.40f, 6.60f, 5.20f, 4.20f, 4.60f, 4.00f, 1.60f},
                new int[]{0, 4, 4, 1, 1, 2, 2, 3, 3, 4}),
        new Con("天鹅", "CYGNUS", greek(5),
                new float[]{5.20f, 0.40f, 4.80f, 7.60f, 5.00f, 3.50f, 1.50f, 4.60f, 8.80f, 2.60f},
                new int[]{0, 2, 2, 1, 3, 2, 2, 4}),
        new Con("飞马", "PEGASUS", greek(5),
                new float[]{0.90f, 4.80f, 1.20f, 1.00f, 4.80f, 5.40f, 5.20f, 1.70f, 8.80f, 4.40f},
                new int[]{0, 1, 1, 3, 3, 2, 2, 0, 0, 4}),
    };

    // ===================== 角色（壁纸《空月之歌少女动态》抠像 · 哥伦比娅） =====================
    private static final String CHAR_TAG = "月之少女";
    private static final String CHAR_CN = "哥伦比娅";
    private static final String CHAR_EN = "COLUMBINA";

    // ===================== 动效参数（与设计预览 HTML 的 M 对象一一对应，集中可调） =====================
    private static final float TAU = (float) (Math.PI * 2);
    private static final float SWIPE_DUR_MS = 470f;     // 松手吸附时长（整页转场 450–600ms）
    private static final float SNAP_DIST = 0.22f;       // 拖过 22% 宽即翻页
    private static final float SNAP_VEL = 0.55f;        // 甩动速度阈值（页/秒）
    private static final float SLIDE_FACTOR = 0.92f;    // 相邻页位移系数
    private static final float FAR_SCALE = 0.07f;       // 相邻页缩小量
    private static final float FAR_ALPHA = 0.85f;       // 相邻页淡出系数（滑动中段两页都还看得清）
    private static final float BOB_AMP = 4f, BOB_DUR = 5.2f;        // 角色额外浮动 ±px / 周期 s
    private static final float GLOW_DUR = 6.4f;                     // 角色背后月白光晕呼吸 s
    private static final float TWINKLE_DUR = 3.4f;                  // 星点闪烁周期 s
    private static final float LIGHT_DUR = 8.5f;                    // 星图流光一圈 s
    private static final float ICON_FLOAT_AMP = 3.2f, ICON_FLOAT_DUR = 4.6f, ICON_FLOAT_LAG = 0.55f;
    private static final float DOT_PULSE_DUR = 2.6f;                // 周刻度呼吸 s
    private static final float SHIMMER_PERIOD = 5.2f, SHIMMER_LEN = 1.15f, SHIMMER_SPAN = 140f;
    private static final float METEOR_SLOT = 2.35f;                 // 流星时隙 s（约 2/3 时隙有流星，均值 ≈3.5s 一颗）
    // —— 点击远月彩蛋（月晕涟漪 + 月屑星火 + 一波流星雨 + 台词） ——
    private static final float EGG_RING_DUR = 1.25f;                // 月缘涟漪寿命 s
    private static final float EGG_SPARK_DUR = 1.10f;               // 月屑星火寿命 s
    private static final float EGG_TEXT_DUR = 4.20f;                // 台词停留 s
    private static final float EGG_BURST_SPAN = 3.5f;               // 流星雨整波最长寿命 s（含错峰延迟）
    private static final float EGG_COMBO_WIN = 2.80f;               // 连击窗口 s（窗口内再点月亮：流星雨加大）
    private static final int EGG_BURST_MAX = 10;                    // 单波流星雨上限（颗）
    private static final String[] EGG_LINES = {                     // 每次点击轮换一句（≤7 字，保证在远月注记位放得下）
            "月落，晚安。", "月亮听见了。", "月光分你一半。", "许个愿吧。" };
    private static final int DUST_N = 10;                           // 星尘粒子数（全页唯一粒子层）
    private static final int ARC_APPS = 6;                          // 星弧/星轨环上的常用应用数
    private static final long TICK_MS = 33L;                        // 主循环 ~30fps 重绘（驱动全部环境动效）
    private static final float CHAR_FALLBACK_ASPECT = 803f / 812f;

    // ===================== 颜色 =====================
    private static final int C_BG = 0xFF05091C;

    private static final String PREFS = "yohaku_moon_desk";
    private static final String K_WEEK = "week", K_PKGS = "pkgs";

    private final Host host;
    private final Context ctx;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final SharedPreferences prefs;

    // ===================== Paint / Typeface =====================
    private final Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ln = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fl = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bp = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint gp = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);   // 渐变光晕（复用单位 shader + 局部矩阵，零分配）
    private final Matrix gm = new Matrix();
    private final HashMap<Integer, Shader> glowCache = new HashMap<>();
    private Shader softShader;      // 竖屏星弧柔暗托底
    private Shader shimmerShader;   // 页头细线流光
    private final Rect srcR = new Rect();
    private final Rect tallSrc = new Rect();   // 细长竖屏月面延展（drawTallBg）的源 / 目标矩形
    private final Rect tallDst = new Rect();
    private final RectF dstR = new RectF();
    private final RectF tmpR = new RectF();
    private final RectF charRect = new RectF();
    private final Path path = new Path();
    private float pageAlpha = 1f;   // 轮播页淡出系数（不进场时恒为 1）

    private final Typeface serif = Typeface.create("serif", Typeface.NORMAL);
    private final Typeface serifSemi = Typeface.create(Typeface.create("serif", Typeface.NORMAL), 600, false);
    private final Typeface serifMed = Typeface.create(Typeface.create("serif", Typeface.NORMAL), 500, false);
    private final Typeface serifLight = Typeface.create(Typeface.create("serif", Typeface.NORMAL), 300, false);
    private final Typeface sansLight = Typeface.create("sans-serif-light", Typeface.NORMAL);

    // ===================== 底图 =====================
    private Bitmap bgPortrait;   // 1600×2560
    private Bitmap bgLand;       // 2560×1600
    private Bitmap moonCropPortrait, moonCropLand;   // 同版式底图里远月及其辉光的圆形羽化裁片（交叉底图时补画）
    private boolean bgCrossMode;
    private boolean bgTried;

    // ===================== 角色（AnimatedImageDrawable，API 28+；失败退回静态帧） =====================
    private AnimatedImageDrawable charAnim;
    private Bitmap charStatic;
    private boolean charTried;
    private int charW, charH;

    // ===================== 几何（设计坐标） =====================
    private float k = 1f;        // 设计 → 屏幕像素
    private float ox = 0f, oy = 0f;
    private boolean landMode;
    private int dw = 1600, dh = 2560;  // 当前设计画布
    private float stageSc = 1f;        // 舞台层（星幕/角色/星弧/周刻度）纵向不够时的等比缩放（≤1）
    private static final float STAGE_TOP_P = 780f, STAGE_BOT_P = 2170f;   // 竖屏舞台占位（设计坐标）
    private static final float STAGE_TOP_L = 170f, STAGE_BOT_L = 1100f;   // 横屏舞台占位
    private static final float DOCK_RESERVE = 365f;                       // 底部留给 Dock(环+标签)/底注 的设计高度

    // —— 轮播层版式（竖屏 / 横屏两套，数值与设计预览 HTML 的 LAYOUTS 一致） ——
    private float hdX, hdYTag, hdYCn, hdYEn, hdEnSz, hdCnSz, hdTagSz, hdIdxSz, hdLineY, hdLineX2, hdIdxX, hdIdxY;
    private float rlX, rlTagTop, rlCnTop, rlEnTop, rlTagSz, rlCnSz, rlEnSz;
    private float cbX, cbY, cbW, cbH;                 // 星座星幕框
    private float chCx, chTop, chH, chGlowY, chGlowR, chGlowAdd;   // 角色
    private boolean icRing;                            // false = 竖屏星弧；true = 横屏椭圆星轨环
    private float icCx, icY, icStep, icCurve, icSz, icLabelSz, icLabelGap;
    private float icBackY, icBackRx, icBackRy;         // 竖屏星弧托底
    private float dockRingR = 74f, dockIconSz = 92f, dockStep = 204f;  // Dock 刻度环半径 / 图标尺寸 / 间距（细长竖屏由 applyTallPortrait 放大）
    private float icCy, icRingRx, icRingRy, icTilt;    // 横屏星轨环
    private float dotCx, dotY, dotStep;                // 十二座周刻度
    private float dustX0, dustX1, dustYTop, dustYBot;  // 星尘漂移范围
    // 三键导航栏（经典导航键）高度：0 = 手势导航（不预留，保持原样）。>0 时 Dock / 底注整体抬到导航栏上方，
    // 壁纸仍铺到屏幕底；周刻度 / 星弧图标靠 applyNavPortrait 略收，避免 Dock 环顶到刻度点。
    private int navInsetPx = 0;

    // —— 静态 HUD 版式 ——
    private float moonCx, moonCy, moonR, moonLabelY;
    private float calGx, calGy, calTitleX, calTitleY, calRight;

    // —— 右上远月 = 电池电量：亮面占比 = 电量%，暗面从右向左按缺失电量扩大 ——
    private int battPct = -1;                       // -1 = 尚未收到电量广播
    private boolean battCharging;
    private boolean battRxOn;
    private final BroadcastReceiver battRx = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent it) { applyBattery(it); }
    };
    private final Path moonDark = new Path();
    private final Path moonOval = new Path();
    private final Path moonClip = new Path();
    private int moonPathKey = Integer.MIN_VALUE;

    // —— 点击远月彩蛋状态（时间戳均为 SystemClock.uptimeMillis） ——
    private long eggTapAt = -1L;          // 最近一次点月亮时刻
    private long eggBurstAt = -1L;        // 本波流星雨起爆时刻
    private long eggBurstSeed = 1L;       // 本波流星雨哈希种子（由点击时刻 + 连击数派生）
    private int eggBurstN;                // 本波流星雨颗数
    private int eggCombo;                 // 连击数 1..4（决定流星雨规模）
    private int eggLine = EGG_LINES.length - 1;   // 当前台词索引（首击 → 第 0 句「月落，晚安。」）
    private boolean pressedMoon;          // 手指正按在远月上（仅作按压亮环反馈）
    private final Runnable eggExpireRun = new Runnable() {
        @Override public void run() { invalidate(); }   // 台词到期后补一帧，恢复电量注记（减少动效下没有主循环时靠它）
    };

    // ===================== 星座星幕布局缓存（12 页 × 8 星） =====================
    private final float[][] cX = new float[12][MAX_STARS];
    private final float[][] cY = new float[12][MAX_STARS];
    private final float[] cScale = new float[12];
    private final float[][] segAcc = new float[12][MAX_LINKS];
    private final float[][] segLen = new float[12][MAX_LINKS];
    private final float[] segTotal = new float[12];
    private final int[] segCount = new int[12];
    private boolean chartsReady;

    // ===================== 当周数据 =====================
    private String weekKey = "";
    private int weekIdx = 0;
    private final ArrayList<MainActivity.AppInfo> arcApps = new ArrayList<>();
    private final MainActivity.AppInfo[] dockApps = new MainActivity.AppInfo[4];

    private final HashMap<String, Bitmap> roundIcons = new HashMap<>();

    // ===================== 轮播状态（左右滑 · 跟手 · 吸附） =====================
    private float pagePos = 0f;          // 浮点页位（≈ 当前查看页；可 ±n×12 循环）
    private boolean snapRunning;
    private float snapFrom, snapTo, snapDur;
    private long snapT0;
    private final DecelerateInterpolator snapInterp = new DecelerateInterpolator(1.5f);
    private float dragPos0;
    private float dragLastX;
    private long dragLastT;
    private float dragVel;
    private boolean dragMode;            // 本次手势已判定为横向翻页
    private final float[] iconTmp = new float[2];
    private final float[] dustU = new float[DUST_N], dustR = new float[DUST_N], dustPhase = new float[DUST_N],
            dustDur = new float[DUST_N], dustSway = new float[DUST_N];
    private final boolean[] dustStar = new boolean[DUST_N];

    // ===================== 隔空投送：主页面「延时星轨」+ 右侧「新文件」牌 =====================
    // 收到新文件（投送浮窗还在）→ 远月上空的夜空像延时摄影长曝光一样长出绕极星轨（远月 = 极心）：
    // 各条星轨错峰起笔、逆时针拉出弧段（曝光累积）→ 满弧后整片随夜空缓转；投送浮窗彻底关掉 / 离开主页面 → 消散。
    private static final float DROP_EXPO = 1.65f;      // 曝光累积：从起笔到划满全弧的时长（秒）
    private static final float DROP_STAGGER = 0.55f;   // 各条星轨起笔的错峰上限（秒）
    private static final float DROP_FADE = 0.85f;      // 停播消散时长（秒）
    private static final float DROP_ROT = 5.4f;        // 满弧后整片星轨随夜空旋转（°/s，逆时针）
    private static final int DROP_MAX = 170;
    private static final float[] DROP_BW = {1.5f, 2.2f, 3.05f, 2.55f};              // 四档轨宽：淡 / 中 / 亮 / 暖金
    private static final int[] DROP_BC = {0xA8C6F6, 0xCEE0FF, 0xECF4FF, 0xFFE0AA};  // 四档轨色
    private static final int[] DROP_BA = {76, 126, 190, 136};                       // 四档常驻亮度（0–255）
    private boolean dropFx;            // 星轨特效在播（含消散段）
    private long dropAt;               // 收到这条投送的时刻（uptimeMillis）
    private long dropStopAt;           // 开始消散的时刻（0 = 未停）
    private String dropName = "";      // 最近一次投送的文件名（「新文件」牌下方展示）
    private boolean dropBuilt, dropBuiltLand;
    private int dropN;
    private final float[] dropR = new float[DROP_MAX], dropA0 = new float[DROP_MAX], dropSpan = new float[DROP_MAX],
            dropDelay = new float[DROP_MAX], dropW = new float[DROP_MAX], dropAl = new float[DROP_MAX];
    private final byte[] dropB = new byte[DROP_MAX];
    private final Path dropP0 = new Path(), dropP1 = new Path(), dropP2 = new Path(), dropP3 = new Path(),
            dropBloom = new Path(), dropSky = new Path();
    private final RectF dropOval = new RectF();
    private final RectF dropSkyOval = new RectF();
    private final Paint dropPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    // ===================== 动效主循环 =====================
    private final long animOrigin = SystemClock.uptimeMillis();
    private boolean animAllowed = true;   // 由 MainActivity 控制（动画开关 / 省电 / 是否在桌面 / 设置页）
    private boolean animTicking;

    // ===================== 交互 =====================
    private float downX, downY;
    private int pressedIcon = -1, pressedDock = -1;
    private boolean pressedAppsHint;
    private boolean moved, longFired, tracking;
    private int touchSlop;
    private final Runnable longPressRun = new Runnable() {
        @Override public void run() {
            if (!tracking || moved) return;
            longFired = true;
            pressedIcon = -1; pressedDock = -1; pressedAppsHint = false;
            invalidate();
            if (host.hapticEnabled()) performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            host.onOpenSettings();
        }
    };

    // ===================== 时间 / 天气缓存 =====================
    private long lastTickMinute = -1;
    private String cachedTime = "", cachedWeekDayEn = "", cachedWeekDayCn = "";
    private String cachedDateLine = "", cachedMonthDay = "";
    private boolean ticking;

    private final Runnable tickRun = new Runnable() {
        @Override public void run() {
            ticking = false;
            if (!isAttachedToWindow()) return;
            boolean changed = syncTime(false);
            checkWeek();
            if (changed) invalidate();
            scheduleTick();
        }
    };

    private final Runnable animTick = new Runnable() {
        @Override public void run() {
            if (!animTicking) return;
            if (dropFx && dropStopAt > 0 && SystemClock.uptimeMillis() - dropStopAt >= (long) (DROP_FADE * 1000f)) {
                dropFx = false; dropStopAt = 0;   // 投送星轨消散完：收尾，动画循环按常规规则停
                syncAnim();
            }
            invalidate();
            if (animTicking) ui.postDelayed(this, TICK_MS);
        }
    };

    public MoonDeskView(Context c, Host h) {
        super(c);
        this.ctx = c;
        this.host = h;
        this.prefs = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        this.touchSlop = ViewConfiguration.get(c).getScaledTouchSlop();
        setWillNotDraw(false);
        setClickable(true);
        setFocusable(false);
        setLayerType(View.LAYER_TYPE_HARDWARE, null);
        initDust();
        computeLayout(false);
        pagePos = 0f;
    }

    private void initDust() {
        long seed = 20261226L;
        for (int i = 0; i < DUST_N; i++) {
            seed = (seed * 1664525L + 1013904223L) & 0xFFFFFFFFL; dustU[i] = (float) (seed / 4294967296.0);
            seed = (seed * 1664525L + 1013904223L) & 0xFFFFFFFFL; dustR[i] = 1.8f + (float) (seed / 4294967296.0) * 2.0f;
            seed = (seed * 1664525L + 1013904223L) & 0xFFFFFFFFL; dustPhase[i] = (float) (seed / 4294967296.0) * 22f;
            seed = (seed * 1664525L + 1013904223L) & 0xFFFFFFFFL; dustDur[i] = 17f + (float) (seed / 4294967296.0) * 8f;
            seed = (seed * 1664525L + 1013904223L) & 0xFFFFFFFFL; dustSway[i] = 16f + (float) (seed / 4294967296.0) * 22f;
            dustStar[i] = (i % 3 == 0);
        }
    }

    // ===================== 动效开关（MainActivity 调） =====================
    /** 动画总开关：animOn && !powerSaveActive && 桌面在前台 && 未开设置页 */
    public void setAnimActive(boolean on) {
        if (animAllowed == on) return;
        animAllowed = on;
        syncAnim();
    }

    /** 系统「移除动画/动画时长 0」时按减少动效处理：静态角色帧 + 停环境动效 + 翻页瞬切 */
    private boolean rm() {
        try {
            return !ValueAnimator.areAnimatorsEnabled();
        } catch (Throwable t) {
            return false;
        }
    }

    private void syncAnim() {
        // 投送星轨在播时单独放行（动画开关/省电关掉环境动效，投送通知本身仍应完整播放到消散）
        boolean want = (animAllowed || dropFx) && isShown() && getWindowVisibility() == View.VISIBLE && !rm();
        if (want) {
            if (charAnim != null && !charAnim.isRunning()) {
                try { charAnim.start(); } catch (Throwable ignored) { Logs.once("MoonDeskView.java:402", ignored); }
            }
            if (!animTicking) {
                animTicking = true;
                ui.postDelayed(animTick, TICK_MS);
            }
        } else {
            if (charAnim != null && charAnim.isRunning()) {
                try { charAnim.stop(); } catch (Throwable ignored) { Logs.once("MoonDeskView.java:410", ignored); }
            }
            if (animTicking) {
                animTicking = false;
                ui.removeCallbacks(animTick);
            }
        }
    }

    private float animT() {
        long up = SystemClock.uptimeMillis() - animOrigin;
        return (up % 3600000L) / 1000f;
    }

    // ===================== 生命周期 =====================
    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        ensureChar();
        if (charAnim != null) charAnim.setCallback(this);
        refreshWeek(false);
        syncTime(true);
        scheduleTick();
        syncAnim();
        if (!battRxOn) {
            try {
                Intent sticky = getContext().registerReceiver(battRx, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
                battRxOn = true;
                if (sticky != null) applyBattery(sticky);
            } catch (Throwable ignored) { Logs.once("MoonDeskView.java:438", ignored); }
        }
    }

    @Override protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        if (battRxOn) {
            try { getContext().unregisterReceiver(battRx); } catch (Throwable ignored) { Logs.once("MoonDeskView.java:445", ignored); }
            battRxOn = false;
        }
        ui.removeCallbacks(tickRun);
        ui.removeCallbacks(longPressRun);
        ui.removeCallbacks(animTick);
        ui.removeCallbacks(eggExpireRun);
        pressedMoon = false;
        ticking = false;
        animTicking = false;
        if (charAnim != null) {
            try { if (charAnim.isRunning()) charAnim.stop(); } catch (Throwable ignored) { Logs.once("MoonDeskView.java:456", ignored); }
            charAnim.setCallback(null);
        }
    }

    @Override protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        syncAnim();
    }

    @Override protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        syncAnim();
    }

    /** 只为角色 Drawable 放行（View 默认只认 background/src）；角色帧推进靠 scheduleDrawable 回调 */
    @Override protected boolean verifyDrawable(Drawable who) {
        return who == charAnim || super.verifyDrawable(who);
    }

    /**
     * 角色自带的 24fps invalidate 由 animTick 统一按 33ms 节拍重绘，这里吞掉避免 24fps + 30fps 叠加成 60fps 重绘。
     * 只吞 invalidate；scheduleDrawable（推进帧）照常走 View 的定时投递。
     */
    @Override public void invalidateDrawable(Drawable who) {
        if (who == charAnim) return;
        super.invalidateDrawable(who);
    }

    private void scheduleTick() {
        if (ticking) return;
        ticking = true;
        long now = System.currentTimeMillis();
        long next = (now / 60000L + 1L) * 60000L + 80L;
        ui.postDelayed(tickRun, Math.max(250L, next - now));
    }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        relayout();
    }

    /** 宿主（MainActivity.applyInsets）：系统三键导航栏高度变化 → 重排桌面。0 = 手势导航，保持原样。 */
    public void setNavInset(int px) {
        px = Math.max(0, px);
        if (px == navInsetPx) return;
        navInsetPx = px;
        relayout();
    }

    private void relayout() {
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        landMode = w > h;
        computeLayout(landMode);
        applyTallPortrait(w, h);
        applyNavPortrait(w, h);
        invalidate();
    }

    /** 与 onDraw 同一套「等比铺满」系数：设计 → 屏幕像素 */
    private float fitK(int w, int h) {
        float kw = w / (float) dw;
        return (h / kw >= dh - 0.5f) ? kw : h / (float) dh;
    }

    /** 三键导航栏占用的设计行数（设备 px ÷ 缩放） */
    private float navRows() {
        int w = getWidth(), h = getHeight();
        if (navInsetPx <= 0 || w <= 0 || h <= 0) return 0f;
        float kk = fitK(w, h);
        return kk > 0f ? navInsetPx / kk : 0f;
    }

    /** 竖屏三键导航：底注 / Dock 在 onDraw 里靠 bottomY − navRows 上移；星弧图标行与周刻度按比例收一点，
     *  给上移后的 Dock 刻度环让出间距（平板 1600×2560 时：图标行 −23 行、周刻度 −67 行）。 */
    private void applyNavPortrait(int w, int h) {
        if (navInsetPx <= 0 || landMode) return;
        float nd = navRows();
        if (nd <= 0f) return;
        icY -= nd * 0.18f;
        icBackY -= nd * 0.18f;
        dotY -= nd * 0.52f;
        dustYBot -= nd * 0.30f;
    }

    /** 比 10:16 更细长的竖屏（折叠外屏 1176×2480 / 手机 1080×2400 等）：按宽铺满后底部多出一截可用高度，
     *  星弧图标行放大一档并整体下移（不再挤在少女裙摆正下方、也不显得小），托底椭圆 / 星弧细线 / 周刻度 / 星尘跟着走。
     *  10:16 及更方的屏（平板 1600×2560、展开竖屏 2200×2480）走不到这里，比例保持设计原样。 */
    private void applyTallPortrait(int w, int h) {
        if (landMode || w <= 0 || h <= 0) return;
        float kw = w / (float) dw;
        if (h / kw < dh - 0.5f) return;                // 不是「按宽铺满、底边有余」的细长屏
        float extra = h / kw - dh;                     // 底部多出的设计行数（折叠外屏 814 / 手机 1080×2400 ≈ 996）
        float tt = clampF(extra / 900f, 0f, 1f);
        icY += 130f * tt;
        icSz = 90f + 44f * tt;                         // 90 → 129.6 设计（折叠外屏 95.3px；0.3.218 的 75.5px / 88.6px 用户仍嫌小）
        icStep = 190f + 50f * tt;                      // → 235（6 枚总宽 5×235+129.6=1305，左右留边约 147）
        icLabelSz = 29f + 8f * tt;
        icLabelGap = 26f + 6f * tt;
        icBackY += 130f * tt;
        icBackRx = 640f + 110f * tt;
        icBackRy = 118f + 34f * tt;
        dotY += 130f * tt;
        dustYBot += 130f * tt;
        dockRingR = 74f + 5f * tt;                     // Dock 跟着大一点：92 → 102.8（折叠外屏 75.6px），刻度环 74 → 78.5
        dockIconSz = 92f + 12f * tt;
    }

    /** 由 MainActivity 在应用列表刷新 / 回到桌面时调用 */
    public void onAppsChanged(boolean force) {
        roundIcons.clear();
        resolveDockCore();
        if (force || weekKey.isEmpty() || hasDockDup()) refreshWeek(true);
        else {
            // 周内已锁定的应用若被卸载：重算本周名单
            List<MainActivity.AppInfo> all = host.allApps();
            boolean missing = arcApps.isEmpty();
            for (int i = 0; i < Math.min(ARC_APPS, arcApps.size()); i++) {
                MainActivity.AppInfo a = arcApps.get(i);
                if (a == null || findPkg(all, a.pkg) == null) { missing = true; break; }
            }
            if (missing) refreshWeek(true);
        }
        resolveDockFill();
        invalidate();
    }

    public void refreshNow() {
        syncTime(true);
        checkWeek();
        invalidate();
    }

    // ===================== 角色素材 =====================
    private void ensureChar() {
        if (charTried) return;
        charTried = true;
        try {
            ImageDecoder.Source src = ImageDecoder.createSource(ctx.getAssets(), "moon/char_loop.webp");
            Drawable d = ImageDecoder.decodeDrawable(src, (decoder, info, s) -> {
                charW = info.getSize().getWidth();
                charH = info.getSize().getHeight();
            });
            if (d instanceof AnimatedImageDrawable) {
                charAnim = (AnimatedImageDrawable) d;
                charAnim.setRepeatCount(AnimatedImageDrawable.REPEAT_INFINITE);
                charAnim.setCallback(this);
                charAnim.setVisible(true, false);
            }
        } catch (Throwable t) {
            charAnim = null;
        }
        if (charAnim == null) {
            try (InputStream in = ctx.getAssets().open("moon/char_static.png")) {
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inScaled = false;
                o.inPreferredConfig = Bitmap.Config.ARGB_8888;
                charStatic = BitmapFactory.decodeStream(in, null, o);
                if (charStatic != null) {
                    charW = charStatic.getWidth();
                    charH = charStatic.getHeight();
                }
            } catch (Throwable ignored) { Logs.once("MoonDeskView.java:555", ignored); }
        }
    }

    private float charAspect() {
        return charH > 0 && charW > 0 ? charW / (float) charH : CHAR_FALLBACK_ASPECT;
    }

    // ===================== 周星座数据 =====================
    private static String isoWeekKey(LocalDate d) {
        WeekFields wf = WeekFields.ISO;
        int week = d.get(wf.weekOfWeekBasedYear());
        int year = d.get(wf.weekBasedYear());
        return year + "-W" + (week < 10 ? "0" : "") + week;
    }

    private static int isoWeekNum(LocalDate d) {
        return d.get(WeekFields.ISO.weekOfWeekBasedYear());
    }

    private void checkWeek() {
        String key = isoWeekKey(LocalDate.now());
        if (!key.equals(weekKey)) {
            refreshWeek(false);
            invalidate();
        }
    }

    /**
     * 算定当周星座与星弧应用。force=true 时无视本周缓存重算（应用被卸载等）。
     * 周内首次算定后写入 prefs 锁定整周；换周时轮播位回到新一周的那一页。
     */
    private void refreshWeek(boolean force) {
        LocalDate now = LocalDate.now();
        String key = isoWeekKey(now);
        int weekNum = isoWeekNum(now);
        int idx = ((weekNum - 1) % 12 + 12) % 12;
        weekKey = key;
        if (weekIdx != idx) {
            weekIdx = idx;
            pagePos = idx;           // 换周：直接落到新一周的星座页
            snapRunning = false;
        }
        List<MainActivity.AppInfo> all = host.allApps();
        if (!force && arcApps.size() >= ARC_APPS && allResolvable(arcApps, all)) {
            // 周内已锁定：沿用
            while (arcApps.size() > ARC_APPS) arcApps.remove(arcApps.size() - 1);
            return;
        }
        ArrayList<MainActivity.AppInfo> chosen = new ArrayList<>();
        if (!force && key.equals(prefs.getString(K_WEEK, ""))) {
            String saved = prefs.getString(K_PKGS, "");
            if (saved != null && !saved.isEmpty()) {
                for (String pkg : saved.split(",")) {
                    if (chosen.size() >= ARC_APPS) break;
                    MainActivity.AppInfo a = findPkg(all, pkg);
                    if (a != null && !isDockCorePkg(a.pkg)) chosen.add(a);
                }
            }
        }
        if (chosen.size() < ARC_APPS) {
            chosen.clear();
            try {
                List<MainActivity.AppInfo> top = host.topApps(ARC_APPS + 8);
                if (top != null) {
                    // 泊位里的固定应用不重复进星弧（设计：Dock=固定工具位，星弧=常用应用）
                    for (MainActivity.AppInfo a : top) {
                        if (a == null || a.pkg == null || isDockCorePkg(a.pkg)) continue;
                        chosen.add(a);
                        if (chosen.size() >= ARC_APPS) break;
                    }
                }
            } catch (Throwable ignored) { Logs.once("MoonDeskView.java:627", ignored); }
        }
        arcApps.clear();
        arcApps.addAll(chosen);
        if (!arcApps.isEmpty()) {
            StringBuilder sb = new StringBuilder();
            for (MainActivity.AppInfo a : arcApps) {
                if (a == null || a.pkg == null) continue;
                if (sb.length() > 0) sb.append(',');
                sb.append(a.pkg);
            }
            prefs.edit().putString(K_WEEK, key).putString(K_PKGS, sb.toString()).apply();
        }
    }

    private boolean allResolvable(List<MainActivity.AppInfo> list, List<MainActivity.AppInfo> all) {
        if (list == null || list.size() < ARC_APPS) return false;
        for (int i = 0; i < ARC_APPS; i++) {
            MainActivity.AppInfo a = list.get(i);
            if (a == null || a.pkg == null) return false;
            MainActivity.AppInfo cur = findPkg(all, a.pkg);
            if (cur == null) return false;
            list.set(i, cur);
        }
        return true;
    }

    private static MainActivity.AppInfo findPkg(List<MainActivity.AppInfo> all, String pkg) {
        if (all == null || pkg == null) return null;
        for (MainActivity.AppInfo a : all) {
            if (a != null && pkg.equals(a.pkg)) return a;
        }
        return null;
    }

    // ===================== Dock 应用 =====================
    private static final String[][] DOCK_HINTS = {
        {"via"}, {"qqmusic"}, {"taobao"}, {"moonlight", "limelight"}
    };
    private static final String[] DOCK_LABEL_HINTS = {"via", "qq音乐", "淘宝", "moonlight"};

    /** 第一段：按包名/标签命中固定泊位（Via / QQ音乐 / 淘宝 / Moonlight） */
    private void resolveDockCore() {
        List<MainActivity.AppInfo> all = host.allApps();
        HashSet<String> used = new HashSet<>();
        for (int i = 0; i < 4; i++) dockApps[i] = null;
        if (all != null) {
            for (int i = 0; i < 4; i++) {
                for (MainActivity.AppInfo a : all) {
                    if (a == null || a.pkg == null || used.contains(a.pkg)) continue;
                    String pl = a.pkg.toLowerCase(Locale.ROOT);
                    String ll = a.label == null ? "" : a.label.toLowerCase(Locale.ROOT);
                    boolean hit = false;
                    for (String h : DOCK_HINTS[i]) if (pl.contains(h)) { hit = true; break; }
                    if (!hit) hit = ll.contains(DOCK_LABEL_HINTS[i]);
                    if (hit) { dockApps[i] = a; used.add(a.pkg); break; }
                }
            }
        }
    }

    private boolean isDockCorePkg(String pkg) {
        if (pkg == null) return false;
        for (int i = 0; i < 4; i++) if (dockApps[i] != null && pkg.equals(dockApps[i].pkg)) return true;
        return false;
    }

    private boolean hasDockDup() {
        for (int i = 0; i < arcApps.size(); i++) {
            MainActivity.AppInfo a = arcApps.get(i);
            if (a != null && isDockCorePkg(a.pkg)) return true;
        }
        return false;
    }

    /** 第二段：缺位兜底——常用应用里补（避开星弧应用），保持四枚泊位（通用设备适配） */
    private void resolveDockFill() {
        List<MainActivity.AppInfo> all = host.allApps();
        boolean anyMissing = false;
        for (int i = 0; i < 4; i++) if (dockApps[i] == null) anyMissing = true;
        if (!anyMissing) return;
        HashSet<String> used = new HashSet<>();
        for (int i = 0; i < 4; i++) if (dockApps[i] != null) used.add(dockApps[i].pkg);
        try {
            List<MainActivity.AppInfo> top = host.topApps(16);
            HashSet<String> inArc = new HashSet<>();
            for (int i = 0; i < Math.min(ARC_APPS, arcApps.size()); i++) {
                if (arcApps.get(i) != null && arcApps.get(i).pkg != null) inArc.add(arcApps.get(i).pkg);
            }
            if (top != null) {
                int p = 0;
                for (int i = 0; i < 4; i++) {
                    if (dockApps[i] != null) continue;
                    while (p < top.size()) {
                        MainActivity.AppInfo a = top.get(p++);
                        if (a == null || a.pkg == null || used.contains(a.pkg) || inArc.contains(a.pkg)) continue;
                        dockApps[i] = a; used.add(a.pkg); break;
                    }
                }
            }
        } catch (Throwable ignored) { Logs.once("MoonDeskView.java:727", ignored); }
        // 仍缺位的（应用极少）：允许重复用已选应用兜底
        for (int i = 0; i < 4; i++) {
            if (dockApps[i] == null && all != null && !all.isEmpty()) {
                dockApps[i] = all.get(i % all.size());
            }
        }
    }

    // ===================== 布局 =====================
    private void computeLayout(boolean land) {
        if (!land) {
            dw = 1600; dh = 2560;
            // 页头 / 角色名
            hdX = 104; hdYTag = 800; hdYCn = 792; hdYEn = 800; hdEnSz = 24; hdCnSz = 40; hdTagSz = 28; hdIdxSz = 28;
            hdLineY = 858; hdLineX2 = 470; hdIdxX = 1504; hdIdxY = 796;
            rlX = 104; rlTagTop = 886; rlCnTop = 880; rlEnTop = 888; rlTagSz = 26; rlCnSz = 34; rlEnSz = 21;
            // 星座星幕 / 角色
            cbX = 120; cbY = 905; cbW = 1360; cbH = 985;
            chCx = 800; chTop = 940; chH = 940; chGlowY = 1330; chGlowR = 440; chGlowAdd = 50;
            // 应用图标：角色下方星弧
            icRing = false;
            icCx = 800; icY = 1940; icStep = 190; icCurve = 9; icSz = 90; icLabelSz = 29; icLabelGap = 26;
            icBackY = 1978; icBackRx = 640; icBackRy = 118;
            icCy = 0; icRingRx = 0; icRingRy = 0; icTilt = 0;
            // 周刻度 / 星尘
            dotCx = 800; dotY = 2150; dotStep = 26;
            dustX0 = 180; dustX1 = 1420; dustYTop = 930; dustYBot = 2110;
            // HUD
            moonCx = 1352; moonCy = 296; moonR = 134; moonLabelY = 452;
            calGx = 1224; calGy = 540; calTitleX = 1504; calTitleY = 504; calRight = 1504;
        } else {
            dw = 2560; dh = 1600;
            hdX = 1000; hdYTag = 196; hdYCn = 180; hdYEn = 196; hdEnSz = 24; hdCnSz = 46; hdTagSz = 26; hdIdxSz = 24;
            hdLineY = 268; hdLineX2 = 1500; hdIdxX = 2130; hdIdxY = 192;
            rlX = 1000; rlTagTop = 300; rlCnTop = 294; rlEnTop = 302; rlTagSz = 24; rlCnSz = 32; rlEnSz = 20;
            cbX = 1000; cbY = 330; cbW = 1130; cbH = 710;
            chCx = 1565; chTop = 352; chH = 686; chGlowY = 700; chGlowR = 330; chGlowAdd = 36;
            // 应用图标：绕角色一圈的椭圆星轨环（左列 148°/180°/212°，右列 32°/0°/−32°）
            icRing = true;
            icCx = 1565; icCy = 700; icRingRx = 505; icRingRy = 330; icTilt = 32;
            icSz = 90; icLabelSz = 29; icLabelGap = 26;
            icY = 0; icStep = 0; icCurve = 0; icBackY = 0; icBackRx = 0; icBackRy = 0;
            dotCx = 1565; dotY = 1082; dotStep = 26;
            dustX0 = 1040; dustX1 = 2090; dustYTop = 520; dustYBot = 1050;
            moonCx = 2300; moonCy = 232; moonR = 107; moonLabelY = 352;
            calGx = 2184; calGy = 424; calTitleX = 2464; calTitleY = 388; calRight = 2464;
        }
        layoutCharts();
    }

    /** 12 个星座星幕在星幕框内等比 fit（与预览 chartLayout 同一套算法），缓存点坐标与连线分段长度 */
    private void layoutCharts() {
        for (int p = 0; p < 12; p++) {
            Con c = CONS[p];
            int n = c.names.length;
            float minX = 1e9f, maxX = -1e9f, minY = 1e9f, maxY = -1e9f;
            for (int i = 0; i < n; i++) {
                minX = Math.min(minX, c.x[i]); maxX = Math.max(maxX, c.x[i]);
                minY = Math.min(minY, c.y[i]); maxY = Math.max(maxY, c.y[i]);
            }
            float s = Math.min(cbW / Math.max(0.001f, maxX - minX), cbH / Math.max(0.001f, maxY - minY));
            float mx = (minX + maxX) / 2f, my = (minY + maxY) / 2f;
            float bcx = cbX + cbW / 2f, bcy = cbY + cbH / 2f;
            for (int i = 0; i < n && i < MAX_STARS; i++) {
                cX[p][i] = bcx + (c.x[i] - mx) * s;
                cY[p][i] = bcy + (c.y[i] - my) * s;
            }
            cScale[p] = s;
            float total = 0f;
            int j = 0;
            for (int i = 0; i + 1 < c.links.length && j < MAX_LINKS; i += 2) {
                int a = c.links[i], b = c.links[i + 1];
                float len = (float) Math.hypot(cX[p][b] - cX[p][a], cY[p][b] - cY[p][a]);
                segAcc[p][j] = total;
                segLen[p][j] = len;
                total += len;
                j++;
            }
            segCount[p] = j;
            segTotal[p] = total;
        }
        chartsReady = true;
    }

    // ===================== 时间同步 =====================
    private boolean syncTime(boolean force) {
        long now = System.currentTimeMillis();
        long minute = now / 60000L;
        if (!force && minute == lastTickMinute) return false;
        lastTickMinute = minute;
        Date d = new Date(now);
        cachedTime = new SimpleDateFormat("HH:mm", Locale.getDefault()).format(d);
        Calendar cal = Calendar.getInstance();
        cal.setTime(d);
        String[] en = {"SUN", "MON", "TUE", "WED", "THU", "FRI", "SAT"};
        String[] cn = {"星期日", "星期一", "星期二", "星期三", "星期四", "星期五", "星期六"};
        cachedWeekDayEn = en[cal.get(Calendar.DAY_OF_WEEK) - 1];
        cachedWeekDayCn = cn[cal.get(Calendar.DAY_OF_WEEK) - 1];
        cachedMonthDay = String.format(Locale.ROOT, "%02d.%02d",
                cal.get(Calendar.MONTH) + 1, cal.get(Calendar.DAY_OF_MONTH));
        String lunar = lunarText(cal);
        cachedDateLine = cachedWeekDayCn + (lunar.isEmpty() ? "" : " · " + lunar);
        return true;
    }

    private String lunarText(Calendar cal) {
        try {
            android.icu.util.ChineseCalendar cc = new android.icu.util.ChineseCalendar();
            cc.setTimeInMillis(cal.getTimeInMillis());
            int m = cc.get(android.icu.util.ChineseCalendar.MONTH);
            int day = cc.get(android.icu.util.ChineseCalendar.DAY_OF_MONTH);
            int leap = cc.get(android.icu.util.ChineseCalendar.IS_LEAP_MONTH);
            if (m < 0) m = 0;
            if (m > 11) m = 11;
            String[] monthNames = {"正月", "二月", "三月", "四月", "五月", "六月",
                    "七月", "八月", "九月", "十月", "冬月", "腊月"};
            String[] dayNames = {"初一", "初二", "初三", "初四", "初五", "初六", "初七", "初八", "初九", "初十",
                    "十一", "十二", "十三", "十四", "十五", "十六", "十七", "十八", "十九", "二十",
                    "廿一", "廿二", "廿三", "廿四", "廿五", "廿六", "廿七", "廿八", "廿九", "三十"};
            if (day < 1 || day > 30) return "";
            return (leap == 1 ? "闰" : "") + monthNames[m] + dayNames[day - 1];
        } catch (Throwable t) {
            return "";
        }
    }

    // ===================== 月相 / 月出 =====================
    private static final double SYNODIC = 29.530588853;
    private static final double NEW_MOON_MS = 947182440000.0; // 2000-01-06 18:14 UTC

    private static double moonAgeDays(long now) {
        double days = (now - NEW_MOON_MS) / 86400000.0;
        double age = days % SYNODIC;
        if (age < 0) age += SYNODIC;
        return age;
    }

    private static float moonIllum(double age) {
        return (float) ((1.0 - Math.cos(2.0 * Math.PI * age / SYNODIC)) / 2.0);
    }

    private static String moonPhaseName(double age) {
        if (age < 1.0 || age >= 28.53) return "新月";
        if (age < 6.38) return "蛾眉月";
        if (age < 8.38) return "上弦月";
        if (age < 13.77) return "盈凸月";
        if (age < 15.77) return "望 · 满月";
        if (age < 21.02) return "亏凸月";
        if (age < 23.02) return "下弦月";
        return "残月";
    }

    private static String moonRiseText(double age) {
        double h = 6.6 + age / SYNODIC * 24.0 - 0.6;
        int mins = (int) Math.round((h * 60.0) % 1440.0);
        if (mins < 0) mins += 1440;
        return String.format(Locale.ROOT, "%02d:%02d", mins / 60, mins % 60);
    }

    // ===================== 文本工具 =====================
    /** 轮播页淡出时，所有颜色/透明度都乘上 pageAlpha（不进场时 pageAlpha=1，等价于原色） */
    private int pa(int color) {
        if (pageAlpha >= 0.999f) return color;
        int a = (int) (((color >>> 24) & 0xFF) * pageAlpha);
        return (color & 0x00FFFFFF) | (a << 24);
    }

    private int paA(int a) {
        if (pageAlpha >= 0.999f) return a;
        return (int) (a * pageAlpha + 0.5f);
    }

    private void tp(Typeface tf, float size, int color) {
        tp.setTypeface(tf);
        tp.setTextSize(size);
        tp.setColor(pa(color));
        tp.setStyle(Paint.Style.FILL);
    }

    private float trackedWidth(String s, Paint p, float tr) {
        if (s == null || s.isEmpty()) return 0f;
        float w = 0f; int count = 0;
        for (int i = 0; i < s.length(); ) {
            int cp = s.codePointAt(i); int cc = Character.charCount(cp);
            w += p.measureText(s, i, i + cc);
            i += cc; count++;
        }
        return w + tr * Math.max(0, count - 1);
    }

    /** 顶部对齐 + 字距 + 锚点；返回总宽。anchor: 0 左 1 中 2 右 */
    private float drawTracked(Canvas c, String s, float x, float yTop, Paint p, float tr, int anchor) {
        if (s == null || s.isEmpty()) return 0f;
        float w = trackedWidth(s, p, tr);
        float cur = x - (anchor == 1 ? w / 2f : anchor == 2 ? w : 0f);
        Paint.FontMetrics fm = p.getFontMetrics();
        float base = yTop - fm.top;
        for (int i = 0; i < s.length(); ) {
            int cp = s.codePointAt(i); int cc = Character.charCount(cp);
            c.drawText(s, i, i + cc, cur, base, p);
            cur += p.measureText(s, i, i + cc) + tr;
            i += cc;
        }
        return w;
    }

    /** 亮底（月面）文字：先画 3 遍深色偏移当柔和暗影，再画本色；替代 blur 阴影，零分配 */
    private float drawTrackedShadow(Canvas c, String s, float x, float yTop, Paint p, float tr, int anchor) {
        int keep = p.getColor();
        p.setColor(pa(0xAA02081A));
        drawTracked(c, s, x + 2f, yTop + 2.5f, p, tr, anchor);
        drawTracked(c, s, x - 2f, yTop + 2.5f, p, tr, anchor);
        drawTracked(c, s, x, yTop + 3.5f, p, tr, anchor);
        p.setColor(keep);
        return drawTracked(c, s, x, yTop, p, tr, anchor);
    }

    /** 垂直居中（视觉）+ 锚点；返回宽。anchor: 0 左 1 中 2 右 */
    private float drawMid(Canvas c, String s, float x, float cy, Paint p, int anchor) {
        if (s == null || s.isEmpty()) return 0f;
        float w = p.measureText(s);
        float tx = anchor == 1 ? x - w / 2f : anchor == 2 ? x - w : x;
        Paint.FontMetrics fm = p.getFontMetrics();
        float base = cy - (fm.ascent + fm.descent) / 2f;
        c.drawText(s, tx, base, p);
        return w;
    }

    private void drawMidShadow(Canvas c, String s, float x, float cy, Paint p, int anchor) {
        int keep = p.getColor();
        p.setColor(pa(0xAA02081A));
        drawMid(c, s, x + 2f, cy + 2.5f, p, anchor);
        drawMid(c, s, x - 2f, cy + 2.5f, p, anchor);
        drawMid(c, s, x, cy + 3.5f, p, anchor);
        p.setColor(keep);
        drawMid(c, s, x, cy, p, anchor);
    }

    private void hairline(Canvas c, float x1, float y1, float x2, float y2, int color, float w) {
        ln.setStyle(Paint.Style.STROKE);
        ln.setColor(pa(color));
        ln.setStrokeWidth(w);
        ln.setStrokeCap(Paint.Cap.BUTT);
        c.drawLine(x1, y1, x2, y2, ln);
    }

    /**
     * 径向柔光（与旧实现同样的三段衰减 1 / 0.55@0.55 / 0），改用「单位 shader + 局部矩阵 + paint alpha」，
     * 每帧零 RadialGradient 分配（旧版每次调用都 new 一个）。
     */
    private void glow(Canvas c, float x, float y, float r, int rgb, int a) {
        int aa = paA(a);
        if (r <= 0f || aa <= 0) return;
        int rr = rgb & 0xFFFFFF;
        Shader s = glowCache.get(rr);
        if (s == null) {
            s = new RadialGradient(0f, 0f, 1f,
                    new int[]{0xFF000000 | rr, 0x8C000000 | rr, 0x00000000 | rr},
                    new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP);
            glowCache.put(rr, s);
        }
        gm.setScale(r, r);
        gm.postTranslate(x, y);
        s.setLocalMatrix(gm);
        gp.setShader(s);
        gp.setAlpha(aa);
        gp.setStyle(Paint.Style.FILL);
        c.drawCircle(x, y, r, gp);
        gp.setShader(null);
    }

    /** 四芒星闪点（star4） */
    private void star4(Canvas c, float x, float y, float r, int rgb, int a, boolean soft) {
        int aa = paA(a);
        int col = (aa << 24) | rgb;
        path.reset();
        for (int i = 0; i < 8; i++) {
            double ang = -Math.PI / 2 + i * Math.PI / 4;
            float rr = (i % 2 == 0) ? r : r * 0.16f;
            float px = x + (float) Math.cos(ang) * rr;
            float py = y + (float) Math.sin(ang) * rr;
            if (i == 0) path.moveTo(px, py); else path.lineTo(px, py);
        }
        path.close();
        fl.setStyle(Paint.Style.FILL);
        fl.setColor(col);
        c.drawPath(path, fl);
        if (soft) {
            int ra = (paA((int) (a * 0.45f)) << 24) | rgb;
            ln.setStyle(Paint.Style.STROKE);
            ln.setColor(ra);
            ln.setStrokeWidth(2f);
            ln.setStrokeCap(Paint.Cap.BUTT);
            c.drawLine(x - r * 1.7f, y, x + r * 1.7f, y, ln);
            c.drawLine(x, y - r * 1.7f, x, y + r * 1.7f, ln);
        }
    }

    // ===================== 图标 =====================
    private Bitmap roundedIcon(MainActivity.AppInfo a) {
        if (a == null || a.pkg == null) return null;
        Bitmap cached = roundIcons.get(a.pkg);
        if (cached != null && !cached.isRecycled()) return cached;
        Bitmap src = null;
        try { src = host.iconOf(a); } catch (Throwable ignored) { Logs.once("MoonDeskView.java:1032", ignored); }
        if (src == null || src.isRecycled()) return null;
        Bitmap out = roundIcon(src, 0.235f);
        if (out != null) roundIcons.put(a.pkg, out);
        return out;
    }

    private static Bitmap roundIcon(Bitmap src, float radFrac) {
        try {
            int bw = src.getWidth(), bh = src.getHeight();
            if (bw <= 0 || bh <= 0) return null;
            int side = Math.min(bw, bh);
            int left = (bw - side) / 2, top = (bh - side) / 2;
            final int out = 256;
            Bitmap outBmp = Bitmap.createBitmap(out, out, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(outBmp);
            float r = out * radFrac;
            RectF dst = new RectF(0f, 0f, out, out);
            Path p = new Path();
            p.addRoundRect(dst, r, r, Path.Direction.CW);
            c.save();
            c.clipPath(p);
            Paint pnt = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
            c.drawBitmap(src, new Rect(left, top, left + side, top + side), dst, pnt);
            c.restore();
            return outBmp;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private void drawIconAt(Canvas c, Bitmap icon, float cx, float cy, float size, int shadowA) {
        if (icon == null) return;
        if (shadowA > 0) {
            // 柔和落影：暖黑径向渐变压在图标正下方（同旧实现：半径 1.18×0.47·size、中心下移 0.07·size）
            glow(c, cx, cy + size * 0.07f, size * 0.5546f, 0x000410, shadowA);
        }
        bp.setAlpha(paA(255));
        dstR.set(cx - size / 2f, cy - size / 2f, cx + size / 2f, cy + size / 2f);
        c.drawBitmap(icon, null, dstR, bp);
        bp.setAlpha(255);
    }

    // ===================== 底图 =====================
    private void ensureBg() {
        if (bgTried) return;
        bgTried = true;
        bgPortrait = loadBg("moon/desk_bg.jpg");
        bgLand = loadBg("moon/desk_bg_land.jpg");
        moonCropPortrait = makeMoonCrop(bgPortrait, 1352f, 296f, 230f);
        moonCropLand = makeMoonCrop(bgLand, 2300f, 232f, 170f);
    }

    /** 从本版式底图中裁出远月及辉光，边缘做圆形羽化；交叉底图铺满时用来补回原图里的那轮月。 */
    private Bitmap makeMoonCrop(Bitmap src, float cx, float cy, float radius) {
        if (src == null) return null;
        try {
            int size = Math.round(radius * 2f);
            int x0 = Math.round(cx - radius), y0 = Math.round(cy - radius);
            if (x0 < 0 || y0 < 0 || x0 + size > src.getWidth() || y0 + size > src.getHeight()) return null;
            Bitmap crop = Bitmap.createBitmap(src, x0, y0, size, size).copy(Bitmap.Config.ARGB_8888, true);
            int[] px = new int[size * size];
            crop.getPixels(px, 0, size, 0, 0, size, size);
            float inner = radius * 0.56f;
            float inner2 = inner * inner, outer2 = radius * radius;
            float c = size / 2f;
            for (int y = 0; y < size; y++) {
                float dy = y + 0.5f - c;
                for (int x = 0; x < size; x++) {
                    float dx = x + 0.5f - c;
                    float d2 = dx * dx + dy * dy;
                    int a;
                    if (d2 <= inner2) a = 255;
                    else if (d2 >= outer2) a = 0;
                    else {
                        float t = (float) Math.sqrt(d2);
                        a = Math.round(255f * (1f - (t - inner) / (radius - inner)));
                    }
                    // ARGB_8888 的 setPixels 数据会被 Skia 直接按「预乘 alpha」绘制（不会再替我们乘一次）：
                    // 必须自己把 rgb 乘 a/255，否则羽化区会按「原色 + 底色×(1-a)」加亮，裁片范围会变成一块亮蓝方块。
                    int rgb = px[y * size + x] & 0x00FFFFFF;
                    if (a == 0) {
                        rgb = 0;
                    } else if (a != 255) {
                        int r = ((rgb >> 16) & 0xFF) * a / 255;
                        int g = ((rgb >> 8) & 0xFF) * a / 255;
                        int b = (rgb & 0xFF) * a / 255;
                        rgb = (r << 16) | (g << 8) | b;
                    }
                    px[y * size + x] = (a << 24) | rgb;
                }
            }
            crop.setPixels(px, 0, size, 0, 0, size, size);
            crop.setHasAlpha(true);   // 背景 JPEG 裁出来的副本默认按不透明纹理处理；不标 alpha 会把圆形羽化当白矩形画
            return crop;
        } catch (Throwable t) {
            Logs.once("MoonDeskView.java:makeMoonCrop", t);
            return null;
        }
    }

    private Bitmap loadBg(String name) {
        try (InputStream in = ctx.getAssets().open(name)) {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inScaled = false;
            o.inPreferredConfig = Bitmap.Config.ARGB_8888;
            return BitmapFactory.decodeStream(in, null, o);
        } catch (Throwable t) {
            return null;
        }
    }

    private void drawBg(Canvas c, int w, int h) {
        ensureBg();
        Bitmap bg = landMode ? bgLand : bgPortrait;
        float left = ox, top = oy, right = ox + dw * k, bottom = oy + dh * k;
        if (bg == null) {
            c.drawColor(C_BG);
            return;
        }
        c.drawColor(C_BG);
        // 屏幕比例与当前版式画布不一致时，不再把同图硬留在中间、四周铺黑/深空底。
        // 改用「另一套版式的月落底图」放大铺满全屏，并把这条地平线对齐到当前版式地平线所在的高度：
        //  · 竖屏版式（1600×2560）里屏幕比画布更宽/更方时 → 横屏底图 2560×1600 铺满并上下裁；
        //  · 横屏版式（2560×1600）里屏幕比画布更高/更方时 → 竖屏底图 1600×2560 铺满并左右裁。
        // 另一版式的底图会把远月裁出可见范围，远月只由 drawMoonBattery 画一次；舞台/角色/HUD 的等比尺寸不变。
        boolean needFillH = left > 0.5f || right < w - 0.5f;   // 左右铺不满（折叠内屏竖屏 2200×2480 / 手机横屏 2480×1176 等）
        boolean needFillV = bottom < h - 0.5f;                  // 只差底边（折叠外屏 1176×2480 / 手机竖屏 1080×2400 等比 10:16 更细长的屏）
        boolean needFill = needFillH || needFillV;
        bgCrossMode = false;
        // 竖屏版式「只差底边」不走交叉底图：横屏底图要放大 2.37×（1620×1600 的月面尾巴要盖 1230px）才能填满下半屏，
        // 月面会被撑成巨坑（用户 0.3.215 反馈「少女下面的月球也变大了、图标显得小、离少女过近」）→
        // 这类屏回到「本版式底图原比例 + 下缘渐隐进深空」；左右差边（展开竖屏）与横屏底边（展开横屏）仍走交叉底图铺满。
        boolean crossOk = needFillH || landMode;
        if (needFill && crossOk) {
            Bitmap cross = landMode ? bgPortrait : bgLand;
            if (cross != null) {
                int sw = cross.getWidth(), sh = cross.getHeight();
                float srcHorizon = landMode ? 1700f : 1080f;   // 交叉底图自身的地平线（设计行）
                float dstHorizon = (landMode ? 1080f : 1700f) * k;   // 当前版式地平线在屏幕上的高度
                float kc = Math.max(w / (float) sw, h / (float) sh);
                kc = Math.max(kc, dstHorizon / srcHorizon);
                float tail = sh - srcHorizon;
                if (tail > 1f) kc = Math.max(kc, (h - dstHorizon) / tail);
                float bx = (w - sw * kc) / 2f;
                float by = dstHorizon - srcHorizon * kc;
                dstR.set(bx, by, bx + sw * kc, by + sh * kc);
                bp.setAlpha(255);
                c.drawBitmap(cross, null, dstR, bp);
                bgCrossMode = true;
                return;
            }
        }
        dstR.set(left, top, right, bottom);
        bp.setAlpha(255);
        // 只差底边的细长竖屏（折叠外屏 1176×2480 / 手机 1080×2400）：不走交叉底图（月面会被放大成巨坑），
        // 也不再「原比例画到 2560 就硬切留黑」（0.3.216 用户反馈「下面黑太多」）→
        // 月面地平线以下延展到 Dock 下方：亮面环形山保持 1:1，只把越往下越暗的月缘拉开成渐暗月影。
        if (!landMode && !needFillH && bottom < h - 0.5f && drawTallBg(c, w, h, bg)) return;
        c.drawBitmap(bg, null, dstR, bp);
        ensureFadeBmps();
        fl.setStyle(Paint.Style.FILL);
        fl.setShader(null);
        // 兜底（交叉底图缺失时）：仍按旧方式做边缘渐隐，不出现硬接缝。
        if (bottom < h - 0.5f) {
            float fd = Math.min(bottom, 210f * k);
            dstR.set(left, bottom - fd, right, bottom);
            c.drawBitmap(fadeDown, null, dstR, bp);
            fl.setColor(C_BG);
            c.drawRect(left, bottom, right, h, fl);
        }
        float sf = 64f * k;
        if (left > 0.5f) {
            dstR.set(left, 0f, left + sf, h);
            c.drawBitmap(fadeOut, null, dstR, bp);
        }
        if (right < w - 0.5f) {
            dstR.set(right - sf, 0f, right, h);
            c.drawBitmap(fadeIn, null, dstR, bp);
        }
    }

    private Bitmap fadeOut, fadeIn, fadeDown;   // 64×1：左实右透 / 左透右实；1×64：上透下实（深空底色 C_BG 的 alpha 斜坡）

    /** 细长竖屏（比 10:16 更长）月面纵向延展，把「月面以下到 Dock 之间」的留黑换成月面暗影：
     *  · 0..1664（天空 + 地平线）原样 1:1；
     *  · 1664..2100 亮面环形山 1:1 不变形（保持 0.3.216「月球原比例」）；
     *  · 2100..2280 纵向缓升到 1.6×，2280..2560（只剩月面暗缘）再线性升到 F×（由屏幕高度解出），
     *    暗缘被拉开成一片渐暗的月影铺到 Dock 下方 60 设计行（Dock 中心在 bottomY-234）；
     *  · 尾部 150 设计行渐隐回深空底色 C_BG，底注仍压在深空上。
     *  屏幕更长（1080×2400）F 自动更大；10:16 屏 / 展开竖屏 / 横屏走不到这里。 */
    private boolean drawTallBg(Canvas c, int w, int h, Bitmap bg) {
        if (bg == null || bg.getHeight() < 2560 || k <= 0f) return false;
        final float H0 = 1664f, H1 = 2100f, H2 = 2280f, H3 = 2560f;
        float horizonPx = oy + H0 * k;
        float endPx = h - 174f * k;                 // Dock 中心 = bottomY-234 → 月面画到 Dock 下方 60 设计行
        if (endPx <= horizonPx + 60f) return false;
        float need = (endPx - horizonPx) / k;       // 1664..2560 需要拉出的设计行数
        float known = (H1 - H0) + (H2 - H1) * 1.3f; // 前两段面积（1× 段 + 1→1.6 梯形）
        float F = (need - known) / ((H3 - H2) * 0.5f) - 1.6f;
        F = Math.max(1.6f, Math.min(9f, F));
        ensureFadeBmps();
        bp.setAlpha(255);
        float lx = ox, rx = ox + dw * k;
        int lxi = Math.round(lx), rxi = Math.round(rx);
        // 天空（含地平线以上的原图）原样铺
        tallSrc.set(0, 0, bg.getWidth(), (int) H0);
        tallDst.set(lxi, Math.round(oy), rxi, Math.round(horizonPx));
        c.drawBitmap(bg, tallSrc, tallDst, bp);
        // 月面：16 设计行一带分段缩放（整数像素边界，带与带之间不重叠、不留缝）
        float acc = 0f;
        int prev = Math.round(horizonPx);
        int y = (int) H0;
        int endI = Math.round(endPx);
        while (y < (int) H3 && prev < endI) {
            int ny = Math.min((int) H3, y + 16);
            acc += tallWarpArea(y, ny, H1, H2, H3, F);
            int dstY = ny >= (int) H3 ? endI : Math.min(endI, Math.round(horizonPx + acc * k));
            if (dstY > prev) {
                tallSrc.set(0, y, bg.getWidth(), ny);
                tallDst.set(lxi, prev, rxi, dstY);
                c.drawBitmap(bg, tallSrc, tallDst, bp);
                prev = dstY;
            }
            y = ny;
        }
        // 尾段渐隐回深空底色，其下填 C_BG
        float fadePx = 150f * k;
        dstR.set(lx, endPx - fadePx, rx, endPx);
        c.drawBitmap(fadeDown, null, dstR, bp);
        fl.setStyle(Paint.Style.FILL);
        fl.setShader(null);
        fl.setColor(C_BG);
        c.drawRect(lx, endPx, rx, h, fl);
        return true;
    }

    /** 细长竖屏月面延展的纵向倍率 f(y)（y 为底图设计行 1664..2560） */
    private static float tallWarpF(float y, float H1, float H2, float H3, float F) {
        if (y <= H1) return 1f;
        if (y <= H2) return 1f + (y - H1) / (H2 - H1) * 0.6f;
        return 1.6f + Math.min(1f, Math.max(0f, (y - H2) / (H3 - H2))) * (F - 1.6f);
    }

    /** f(y) 在 [a,b] 上的积分（梯形） */
    private static float tallWarpArea(float a, float b, float H1, float H2, float H3, float F) {
        if (b <= a) return 0f;
        float s = 0f;
        float m1 = Math.min(b, H1);
        if (m1 > a) s += m1 - a;
        float a2 = Math.max(a, H1), m2 = Math.min(b, H2);
        if (m2 > a2) s += (m2 - a2) * (tallWarpF(a2, H1, H2, H3, F) + tallWarpF(m2, H1, H2, H3, F)) * 0.5f;
        float a3 = Math.max(a, H2);
        if (b > a3) s += (b - a3) * (tallWarpF(a3, H1, H2, H3, F) + tallWarpF(b, H1, H2, H3, F)) * 0.5f;
        return s;
    }

    private void ensureFadeBmps() {
        if (fadeOut != null) return;
        int[] o = new int[64], in = new int[64], d = new int[64];
        for (int i = 0; i < 64; i++) {
            int aOut = 255 - Math.round(255f * i / 63f);
            int aIn = Math.round(255f * i / 63f);
            o[i] = (aOut << 24) | 0x05091C;
            in[i] = (aIn << 24) | 0x05091C;
            d[i] = (aIn << 24) | 0x05091C;
        }
        fadeOut = Bitmap.createBitmap(o, 64, 1, Bitmap.Config.ARGB_8888);
        fadeIn = Bitmap.createBitmap(in, 64, 1, Bitmap.Config.ARGB_8888);
        fadeDown = Bitmap.createBitmap(d, 1, 64, Bitmap.Config.ARGB_8888);
    }

    // ===================== onDraw =====================
    @Override protected void onDraw(Canvas canvas) {
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        // 等比铺满、不裁切也不压扁（0.3.213 的「压舞台 + 镜像月面」在折叠内屏上被看成畸变，改回整套等比）：
        //  · 屏幕不比设计更宽（手机竖屏等）：按宽度铺满；若屏幕比设计更高，底部余量由 drawBg 渐隐入深空补上；
        //  · 屏幕比设计更宽（折叠内屏竖屏 / 手机横屏等近方屏）：改为按高度铺满，左右余量留深空底（drawBg 边缘渐隐）。
        float kw = w / (float) dw;
        float bottomY;
        if (h / kw >= dh - 0.5f) {
            k = kw; ox = 0f; oy = 0f;
            bottomY = h / k;                                    // 当前屏高（设计坐标）≥ dh
        } else {
            k = h / (float) dh; ox = (w - dw * k) / 2f; oy = 0f;
            bottomY = dh;                                       // 按高铺满：可见设计区正好等于设计画布
        }
        stageSc = 1f;
        pageAlpha = 1f;
        drawBg(canvas, w, h);
        canvas.save();
        canvas.translate(ox, oy);
        canvas.scale(k, k);
        // 三键导航栏：底注 / Dock 的锚点整体上移导航栏高度的设计行数（壁纸仍铺到屏幕底）
        float bottomYEff = bottomY - (navInsetPx > 0 ? navInsetPx / k : 0f);
        // 统一在「1600×2560 / 2560×1600」设计坐标系里画
        float t = animT();
        boolean reduce = rm();
        // 天空层：隔空投送「延时星轨」（在流星/远月/角色等一切之上层元素之下，月面地平线以上）
        drawDropTrails(canvas, t, reduce);
        // 天空层：流星（在远月/月相暗面之下、HUD 与角色之上层覆盖它）——相对时间 t 由时隙哈希决定
        drawMeteors(canvas, t, reduce);
        drawMoonBattery(canvas);
        // 远月彩蛋：按压亮环 / 月缘涟漪 / 月屑星火（HUD 在其上，台词在远月注记位画）
        drawMoonEgg(canvas, reduce);
        if (!landMode) {
            drawHudPortrait(canvas);
            drawCalendar(canvas);
            drawDock(canvas, 800f, bottomYEff - 234f);
            drawBottom(canvas, bottomYEff, 800f, 1504f);
            drawStage(canvas, t, reduce);
        } else {
            drawHudLandscape(canvas);
            drawCalendar(canvas);
            drawDock(canvas, 1280f, bottomYEff - 234f);
            drawBottom(canvas, bottomYEff, 1280f, 2464f);
            drawStage(canvas, t, reduce);
        }
        pageAlpha = 1f;
        drawDust(canvas, t, reduce);
        drawDropLabel(canvas, t);
        canvas.restore();
    }

    /** 系统电量广播 → 更新远月亮面（电量变化才重绘） */
    private void applyBattery(Intent it) {
        if (it == null) return;
        int lvl = it.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int sc = it.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
        int st = it.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
        if (lvl < 0 || sc <= 0) return;
        int pct = Math.max(0, Math.min(100, Math.round(lvl * 100f / sc)));
        boolean chg = st == BatteryManager.BATTERY_STATUS_CHARGING || st == BatteryManager.BATTERY_STATUS_FULL;
        if (pct != battPct || chg != battCharging) {
            battPct = pct;
            battCharging = chg;
            invalidate();
        }
    }

    private String batteryLabel() {
        if (battPct < 0) return "电量 —%";
        return (battCharging ? "充电中 " : "电量 ") + battPct + "%";
    }

    /**
     * 远月 = 电池电量：亮面占比 = 电量%（满电 = 原图满月；电量越低，暗面月牙从右向左按缺失比例吃掉月面；0% 全暗）。
     * 明暗界线用半宽 a = r·|2p−1| 的椭圆（月相晨昏线几何），亮面面积严格等于 p。
     */
    private void drawMoonBattery(Canvas canvas) {
        int pct = battPct < 0 ? 100 : battPct;
        if (bgCrossMode) {
            // 交叉底图（横屏图给竖屏版式、竖屏图给横屏版式）裁掉了原图右上角的远月，这里把本版式的远月裁片补回原位置；
            // 满电不再依赖底图原月，月相暗面仍由下面的电量蒙版叠在它上面。
            Bitmap base = landMode ? moonCropLand : moonCropPortrait;
            if (base != null) {
                float r = base.getWidth() / 2f;
                dstR.set(moonCx - r, moonCy - r, moonCx + r, moonCy + r);
                bp.setAlpha(255);
                // 裁片边缘双保险走圆形 clip：部分 ROM 上 copy 出来的 JPEG 裁片会被当不透明纹理，方形底可见；
                // clip 后即使 per-pixel alpha 失效，也只会留下一圈月晕，不会出现方块补丁。
                canvas.save();
                moonClip.reset();
                moonClip.addCircle(moonCx, moonCy, moonR * 1.5f, Path.Direction.CW);
                canvas.clipPath(moonClip);
                canvas.drawBitmap(base, null, dstR, bp);
                canvas.restore();
            }
        }
        if (pct >= 100) { moonPathKey = Integer.MIN_VALUE; return; }   // 满电：保留原图满月
        float cx = moonCx, cy = moonCy;
        float rm = moonR * 0.902f;                                     // 底图里月面实体半径（moonR 含外圈辉光）
        float p = pct / 100f;
        int key = (Math.round(cx) * 31 + Math.round(cy)) * 31 + Math.round(rm) * 7 + pct;
        if (key != moonPathKey) {
            moonPathKey = key;
            float a = rm * Math.abs(2f * p - 1f);                      // 晨昏线椭圆半宽
            moonOval.reset();
            moonOval.addOval(cx - a, cy - rm, cx + a, cy + rm, Path.Direction.CW);
            if (p >= 0.5f) {
                // 凸月：暗面 = 月面 ∩（右半矩形 − 椭圆），右侧月牙
                path.reset();
                path.addRect(cx, cy - rm, cx + rm + 2f, cy + rm, Path.Direction.CW);
                path.op(moonOval, Path.Op.DIFFERENCE);
                moonDark.reset();
                moonDark.addCircle(cx, cy, rm + 0.4f, Path.Direction.CW);
                moonDark.op(path, Path.Op.INTERSECT);
            } else {
                // 残月：亮面 = 月面 ∩（左半矩形 − 椭圆），暗面 = 月面 − 亮面
                path.reset();
                path.addRect(cx - rm - 2f, cy - rm, cx, cy + rm, Path.Direction.CW);
                path.op(moonOval, Path.Op.DIFFERENCE);
                moonDark.reset();
                moonDark.addCircle(cx, cy, rm + 0.4f, Path.Direction.CW);
                moonDark.op(path, Path.Op.DIFFERENCE);
            }
        }
        fl.setStyle(Paint.Style.FILL);
        fl.setColor(0xD8060C20);
        canvas.drawPath(moonDark, fl);
    }

    // ===================== 静态 HUD（竖屏 / 横屏） =====================
    private void drawHudPortrait(Canvas canvas) {
        // 顶栏品牌
        tp(serifSemi, 36, withA(0xE2, 0xF0, 0xFF, 245));
        float w1 = drawTracked(canvas, "余白 YOHAKU", 96, 96, tp, 5, 0);
        tp(serif, 32, withA(198, 220, 252, 225));
        drawTracked(canvas, "空月之歌", 96 + w1 + 30, 100, tp, 10, 0);
        tp(sansLight, 24, withA(176, 204, 244, 215));
        drawTracked(canvas, "MOONFALL  /  月落", 1504, 102, tp, 6, 2);
        hairline(canvas, 96, 170, 1504, 170, withA(190, 214, 255, 100), 2);

        // 大钟（按 Noto Serif 实际字面高度校准：字顶≈208、字底≈466，与设计稿一致，不压日期行）
        tp(serif, 352, withA(244, 249, 255, 255));
        drawTracked(canvas, cachedTime, 88, 94, tp, -10, 0);

        // 日期行
        float y = 588;
        tp(serif, 66, withA(220, 236, 255, 245));
        float w = drawTracked(canvas, cachedMonthDay, 100, y, tp, 3, 0);
        tp(serif, 48, withA(176, 204, 244, 230));
        float w2 = drawTracked(canvas, cachedWeekDayEn, 100 + w + 24, y + 14, tp, 10, 0);
        float x3 = 100 + w + 24 + w2 + 30;
        hairline(canvas, x3, y + 30, x3 + 64, y + 30, withA(190, 214, 255, 130), 2);
        tp(serif, 41, withA(206, 224, 250, 245));
        drawTracked(canvas, cachedDateLine, x3 + 88, y + 8, tp, 4, 0);

        // HUD 行（中心 y=724）
        float hy = 724;
        drawCrescent(canvas, 122, hy, 17, withA(236, 244, 255, 235));
        String weather = weatherLine();
        tp(serif, 33, withA(196, 218, 250, 240));
        float tw = drawTracked(canvas, weather, 154, 700, tp, 3, 0);
        float x = 154 + tw + 34;
        dotSep(canvas, x, hy);
        x += 30;
        drawMoonriseIcon(canvas, x + 17, hy + 4, 16, withA(214, 232, 255, 235));
        x += 54;
        double age = moonAgeDays(System.currentTimeMillis());
        drawTracked(canvas, "月出 " + moonRiseText(age), x, 700, tp, 3, 0);
        // 注：原「电池图标 + 月轮 NN%」一项已移除（远月已改为电量显示，见 drawMoonBattery）

        // 远月注记（右上远月 = 电量；点击彩蛋期间淡变为台词）
        drawMoonNote(canvas, 26f, 6f);
    }

    /**
     * 远月注记：平时「电量/充电中 NN%」；点击彩蛋期间替换为台词（淡入 0.22s / 淡出 0.75s，不与电量文字重叠），
     * 台词退场后电量注记 0.3s 淡回。竖屏/横屏各自沿用本版式的字号与字距。
     */
    private void drawMoonNote(Canvas canvas, float size, float tracking) {
        float el = eggTapAt < 0 ? -1f : (SystemClock.uptimeMillis() - eggTapAt) / 1000f;
        if (el >= 0f && el < EGG_TEXT_DUR) {
            float eggA = eggTextAlpha();
            tp(serif, size + 3f, withA(238, 244, 255, Math.round(245f * eggA)));
            drawTracked(canvas, EGG_LINES[eggLine], moonCx, moonLabelY, tp, 4f, 4);
            return;
        }
        float batA = 1f;
        if (el >= EGG_TEXT_DUR && !rm()) {
            float post = el - EGG_TEXT_DUR;
            if (post < 0.30f) batA = post / 0.30f;              // 台词退场后电量注记淡回
        }
        tp(serif, size, withA(186, 210, 246, Math.round(215f * batA)));
        drawTracked(canvas, batteryLabel(), moonCx, moonLabelY, tp, tracking, 1);
    }

    /** 彩蛋台词透明度：0.22s 淡入，最后 0.75s 淡出；减少动效时不做渐变（只看得到/看不到） */
    private float eggTextAlpha() {
        if (eggTapAt < 0) return 0f;
        float el = (SystemClock.uptimeMillis() - eggTapAt) / 1000f;
        if (el >= EGG_TEXT_DUR) return 0f;
        if (rm()) return 1f;
        float fin = Math.min(1f, el / 0.22f);
        float fout = Math.min(1f, (EGG_TEXT_DUR - el) / 0.75f);
        return Math.min(fin, fout);
    }

    private void drawHudLandscape(Canvas canvas) {
        tvBrand(canvas, 96, 64, 2464, 70);
        hairline(canvas, 96, 120, 2464, 120, withA(190, 214, 255, 100), 2);
        tp(serif, 300, withA(244, 249, 255, 255));
        drawTracked(canvas, cachedTime, 88, 122, tp, -9, 0);

        float y = 470;
        tp(serif, 58, withA(220, 236, 255, 245));
        float w = drawTracked(canvas, cachedMonthDay, 100, y, tp, 3, 0);
        tp(serif, 42, withA(176, 204, 244, 230));
        float w2 = drawTracked(canvas, cachedWeekDayEn, 100 + w + 22, y + 12, tp, 9, 0);
        float x3 = 100 + w + 22 + w2 + 26;
        hairline(canvas, x3, y + 28, x3 + 56, y + 28, withA(190, 214, 255, 130), 2);
        tp(serif, 36, withA(206, 224, 250, 245));
        drawTracked(canvas, cachedDateLine, x3 + 78, y + 8, tp, 4, 0);

        // HUD 行（中心 y=568）
        float hy = 568;
        drawCrescent(canvas, 122, hy, 15, withA(236, 244, 255, 235));
        tp(serif, 30, withA(196, 218, 250, 240));
        float tw = drawTracked(canvas, weatherLine(), 152, hy - 21, tp, 3, 0);
        float x = 152 + tw + 30;
        dotSep(canvas, x, hy);
        x += 26;
        drawMoonriseIcon(canvas, x + 15, hy + 4, 14, withA(214, 232, 255, 235));
        x += 50;
        double age = moonAgeDays(System.currentTimeMillis());
        drawTracked(canvas, "月出 " + moonRiseText(age), x, hy - 21, tp, 3, 0);

        drawMoonNote(canvas, 24f, 5f);
    }

    private void tvBrand(Canvas canvas, float x, float y, float rx, float ry) {
        tp(serifSemi, 36, withA(0xE2, 0xF0, 255, 245));
        float w1 = drawTracked(canvas, "余白 YOHAKU", x, y, tp, 5, 0);
        tp(serif, 32, withA(198, 220, 252, 225));
        drawTracked(canvas, "空月之歌", x + w1 + 30, y + 4, tp, 10, 0);
        tp(sansLight, 24, withA(176, 204, 244, 215));
        drawTracked(canvas, "MOONFALL  /  月落", rx, ry, tp, 6, 2);
    }

    private String weatherLine() {
        String cond = Weather.cond();
        if (cond == null || cond.isEmpty()) cond = "晴";
        String lo = Weather.todayLow(), hi = Weather.todayHigh();
        if (lo != null && !lo.isEmpty() && hi != null && !hi.isEmpty()) {
            return cond + "  " + signedDeg(lo) + " ~ " + signedDeg(hi);
        }
        String t = Weather.temp();
        if (t == null || t.isEmpty()) return cond + "  —°";
        return cond + "  " + t;
    }

    private static String signedDeg(String v) {
        if (v == null || v.isEmpty()) return "—°";
        String s = v.trim();
        if (s.endsWith("°")) s = s.substring(0, s.length() - 1);
        if (s.startsWith("-")) return "−" + s.substring(1) + "°";
        return s + "°";
    }

    private static String moonPhaseLabel(double age) {
        int pct = Math.round(moonIllum(age) * 100f);
        return moonPhaseName(age) + " " + pct + "%";
    }

    private void dotSep(Canvas canvas, float x, float cy) {
        fl.setStyle(Paint.Style.FILL);
        fl.setColor(withA(176, 200, 240, 170));
        canvas.drawCircle(x, cy, 3f, fl);
    }

    /** 小月牙（弯月）图标 */
    private void drawCrescent(Canvas canvas, float cx, float cy, float r, int color) {
        canvas.save();
        path.reset();
        path.addCircle(cx, cy, r, Path.Direction.CW);
        Path cut = new Path();
        cut.addCircle(cx + r * 0.55f, cy - r * 0.22f, r * 0.92f, Path.Direction.CW);
        path.op(cut, Path.Op.DIFFERENCE);
        fl.setStyle(Paint.Style.FILL);
        fl.setColor(color);
        canvas.drawPath(path, fl);
        canvas.restore();
    }

    /** 月出图标：半圆 + 地平线 + 上箭头 */
    private void drawMoonriseIcon(Canvas canvas, float cx, float cy, float r, int color) {
        ln.setStyle(Paint.Style.STROKE);
        ln.setColor(color);
        ln.setStrokeWidth(3f);
        ln.setStrokeCap(Paint.Cap.BUTT);
        tmpR.set(cx - r, cy - r, cx + r, cy + r);
        canvas.drawArc(tmpR, 195, 150, false, ln);
        canvas.drawLine(cx - r * 1.45f, cy, cx + r * 1.45f, cy, ln);
        canvas.drawLine(cx, cy - r * 2.1f, cx - r * 0.46f, cy - r * 1.55f, ln);
        canvas.drawLine(cx, cy - r * 2.1f, cx + r * 0.46f, cy - r * 1.55f, ln);
    }

    /** 电池图标（电量按真实百分比填充） */
    @SuppressWarnings("unused")
    private void drawBatteryIcon(Canvas canvas, float x, float cy, float w, float h, float fill, int color) {
        ln.setStyle(Paint.Style.STROKE);
        ln.setColor(color);
        ln.setStrokeWidth(3f);
        tmpR.set(x, cy - h / 2f, x + w, cy + h / 2f);
        canvas.drawRoundRect(tmpR, 6f, 6f, ln);
        fl.setStyle(Paint.Style.FILL);
        fl.setColor(color);
        tmpR.set(x + w + 2f, cy - h * 0.22f, x + w + 8f, cy + h * 0.22f);
        canvas.drawRoundRect(tmpR, 2f, 2f, fl);
        if (fill > 0f) {
            float fw = (w - 10f) * Math.min(1f, fill);
            if (fw > 2f) {
                tmpR.set(x + 5f, cy - h / 2f + 5f, x + 5f + fw, cy + h / 2f - 5f);
                canvas.drawRoundRect(tmpR, 3f, 3f, fl);
            }
        }
    }

    // ===================== 小月历 =====================
    private static final String[] MONTH_EN = {"JANUARY", "FEBRUARY", "MARCH", "APRIL", "MAY", "JUNE",
            "JULY", "AUGUST", "SEPTEMBER", "OCTOBER", "NOVEMBER", "DECEMBER"};
    private static final String[] WEEK_CN = {"一", "二", "三", "四", "五", "六", "日"};

    private void drawCalendar(Canvas canvas) {
        Calendar today = Calendar.getInstance();
        int year = today.get(Calendar.YEAR), month = today.get(Calendar.MONTH);
        int todayDom = today.get(Calendar.DAY_OF_MONTH);
        float cw = 40f, ch = 31f, gx = calGx, gy = calGy;
        // 标题（右对齐）
        tp(serif, calTitleX == calRight ? 26 : 26, withA(204, 222, 250, 225));
        drawTracked(canvas, MONTH_EN[month] + " · " + year, calTitleX, calTitleY, tp, 5, 2);

        // 星期行（中心 y = gy + 10）
        tp(serif, 18, withA(182, 204, 242, 215));
        for (int i = 0; i < 7; i++) {
            drawMid(canvas, WEEK_CN[i], gx + i * cw + cw / 2f, gy + 10f, tp, 1);
        }
        hairline(canvas, gx - 4, gy + 26, gx + 7 * cw - 4, gy + 26, withA(200, 220, 252, 125), 2);

        // 日历格：周一为第一列
        Calendar first = Calendar.getInstance();
        first.set(year, month, 1);
        int firstDow = first.get(Calendar.DAY_OF_WEEK); // 1=周日 … 7=周六
        int col0 = (firstDow + 5) % 7;                    // 周一 → 0
        int daysInMonth = first.getActualMaximum(Calendar.DAY_OF_MONTH);
        for (int dom = 1; dom <= daysInMonth; dom++) {
            int idx = col0 + dom - 1;
            int r = idx / 7, col = idx % 7;
            float cx = gx + col * cw + cw / 2f;
            float cy = gy + 47f + r * ch;
            if (dom == todayDom) {
                fl.setStyle(Paint.Style.FILL);
                fl.setColor(withA(238, 246, 255, 248));
                canvas.drawCircle(cx, cy, 17f, fl);
                tp(serif, 25, 0xFF0A1838);
                drawMid(canvas, String.valueOf(dom), cx, cy, tp, 1);
            } else {
                int colr = col < 5 ? withA(226, 238, 255, 240) : withA(190, 212, 248, 225);
                tp(serif, 25, colr);
                drawMid(canvas, String.valueOf(dom), cx, cy, tp, 1);
            }
        }
    }

    // ===================== 轮播层（每页 = 星幕 + 角色 + 应用 + 页头 + 周刻度） =====================
    private static int mod12(int v) {
        int m = v % 12;
        return m < 0 ? m + 12 : m;
    }

    private float currentPos(long now) {
        if (!snapRunning) return pagePos;
        float p = (now - snapT0) / snapDur;
        if (p >= 1f) {
            snapRunning = false;
            pagePos = snapTo;
            return pagePos;
        }
        if (p < 0f) p = 0f;
        return snapFrom + (snapTo - snapFrom) * snapInterp.getInterpolation(p);
    }

    private void startSnap(float to, float from) {
        if (rm() || !animAllowed) {
            pagePos = to;
            snapRunning = false;
            invalidate();
            return;
        }
        float d = Math.abs(to - from);
        float dur = SWIPE_DUR_MS * (0.55f + 0.45f * d);
        if (dur < SWIPE_DUR_MS * 0.55f) dur = SWIPE_DUR_MS * 0.55f;
        if (dur > SWIPE_DUR_MS) dur = SWIPE_DUR_MS;
        snapFrom = from;
        snapTo = to;
        snapT0 = SystemClock.uptimeMillis();
        snapDur = Math.max(1f, dur);
        snapRunning = true;
        invalidate();
    }

    private static float easeInOut(float p) {
        return p < 0.5f ? 2f * p * p : 1f - (float) Math.pow(-2f * p + 2f, 2) / 2f;
    }

    /** 轮播舞台：把当前可见的至多两页（相邻页，按 |d| 大的先画）画出来 */
    private void drawStage(Canvas canvas, float t, boolean reduce) {
        if (!chartsReady) layoutCharts();
        long now = SystemClock.uptimeMillis();
        float p = currentPos(now);
        int k0 = (int) Math.floor(p);
        int scSave = canvas.save();
        float st = landMode ? STAGE_TOP_L : STAGE_TOP_P;
        if (Math.abs(stageSc - 1f) > 0.001f) {
            // 纵向不够时：舞台整层等比缩小（锚点 = 舞台区顶边中点），保持圆形/图标不变形
            canvas.translate(dw / 2f, st);
            canvas.scale(stageSc, stageSc);
            canvas.translate(-dw / 2f, -st);
        }
        for (int pass = 0; pass < 2; pass++) {
            for (int kk = k0 - 1; kk <= k0 + 2; kk++) {
                float d = kk - p;
                float ad = Math.min(1f, Math.abs(d));
                if (ad >= 0.999f) continue;
                if (pass == 0 && ad < 0.5f) continue;
                if (pass == 1 && ad >= 0.5f) continue;
                float tx = d * dw * SLIDE_FACTOR;
                float sc = 1f - FAR_SCALE * ad;
                float alpha = Math.max(0f, 1f - FAR_ALPHA * ad);
                if (alpha <= 0.01f) continue;
                drawPage(canvas, mod12(kk), alpha, sc, tx, t, reduce);
            }
        }
        canvas.restoreToCount(scSave);
        pageAlpha = 1f;
    }

    private void drawPage(Canvas canvas, int page, float alpha, float sc, float tx, float t, boolean reduce) {
        int outer = canvas.save();
        canvas.translate(dw / 2f + tx, dh / 2f);
        canvas.scale(sc, sc);
        canvas.translate(-dw / 2f, -dh / 2f);
        pageAlpha = alpha;
        drawChart(canvas, page, t, reduce);
        drawCharGlow(canvas, t, reduce);
        drawChar(canvas, t, reduce, alpha);
        drawArcApps(canvas, t, reduce);
        drawPageHeader(canvas, page, t, reduce);
        drawWeekDots(canvas, page, t, reduce);
        canvas.restoreToCount(outer);
        pageAlpha = 1f;
    }

    // --------------------- 星图（星座化作角色身后星幕） ---------------------
    private void drawChart(Canvas canvas, int page, float t, boolean reduce) {
        Con c = CONS[page];
        int n = c.names.length;
        // 连线（星幕，常亮低透明）
        ln.setStyle(Paint.Style.STROKE);
        ln.setColor(pa(withA(178, 206, 255, 117)));
        ln.setStrokeWidth(3.5f);
        ln.setStrokeCap(Paint.Cap.ROUND);
        path.reset();
        for (int i = 0; i + 1 < c.links.length; i += 2) {
            int a = c.links[i], b = c.links[i + 1];
            if (a >= n || b >= n) continue;
            path.moveTo(cX[page][a], cY[page][a]);
            path.lineTo(cX[page][b], cY[page][b]);
        }
        canvas.drawPath(path, ln);

        // 星点：各自相位错峰闪烁（3.4s 周期）
        float sc = cScale[page];
        for (int i = 0; i < n; i++) {
            float ph = reduce ? 0.5f : 0.5f + 0.5f * (float) Math.sin(TAU * t / TWINKLE_DUR + i * 1.9f);
            float tw = 0.62f + 0.38f * ph;
            float x = cX[page][i], y = cY[page][i];
            glow(canvas, x, y, 64f, 0x8CBAFF, Math.round(0.24f * tw * 255f));
            float r0 = clampF(sc * 0.13f, 9f, 19f) * (0.84f + 0.24f * tw);
            star4(canvas, x, y, r0, 0xE6F2FF, Math.round((0.55f + 0.32f * tw) * 255f), i == 0);
        }
        // 星名（希腊字母 / 星官名）
        tp(serif, 24, withA(186, 212, 250, 143));
        for (int i = 0; i < n; i++) {
            String nm = c.names[i];
            if (nm == null || nm.isEmpty()) continue;
            drawTracked(canvas, nm, cX[page][i] - 22f, cY[page][i] - 44f, tp, 3, 2);
        }
        // 流光：沿星座连线一笔巡游（8.5s 一圈），头亮尾淡
        if (!reduce && segTotal[page] > 0f) {
            float total = segTotal[page];
            float cyc = (t % LIGHT_DUR) / LIGHT_DUR;
            float sNow = cyc * total;
            int cnt = segCount[page];
            int seg = 0;
            for (int j = 0; j < cnt; j++) if (sNow >= segAcc[page][j]) seg = j;
            float sl = Math.max(1f, segLen[page][seg]);
            float kk = clampF((sNow - segAcc[page][seg]) / sl, 0f, 1f);
            int la = c.links[seg * 2], lb = c.links[seg * 2 + 1];
            float hx = cX[page][la] + (cX[page][lb] - cX[page][la]) * kk;
            float hy = cY[page][la] + (cY[page][lb] - cY[page][la]) * kk;
            ln.setStyle(Paint.Style.STROKE);
            ln.setStrokeWidth(4f);
            ln.setStrokeCap(Paint.Cap.ROUND);
            float remain = 150f, curK = kk, px = hx, py = hy;
            int cur = seg;
            for (int guard = 0; guard < 12 && remain > 0f; guard++) {
                int ia = c.links[cur * 2], ib = c.links[cur * 2 + 1];
                float ax = cX[page][ia], ay = cY[page][ia], bx = cX[page][ib], by = cY[page][ib];
                float len = Math.max(0.001f, segLen[page][cur]);
                float back = Math.min(remain, curK * len);
                if (back <= 0.01f) {
                    if (cur <= 0) break;
                    cur--;
                    curK = 1f;
                    continue;
                }
                float q = curK - back / len;
                float qx = ax + (bx - ax) * q;
                float qy = ay + (by - ay) * q;
                float fade = (150f - remain) / 150f;             // 0 头 → 1 尾
                ln.setColor(pa(withA(190, 220, 255, Math.round((0.10f + 0.42f * (1f - fade)) * 255f))));
                canvas.drawLine(qx, qy, px, py, ln);
                px = qx;
                py = qy;
                remain -= back;
                curK = q;
            }
            glow(canvas, hx, hy, 34f, 0xAAD0FF, 128);
            star4(canvas, hx, hy, 15f, 0xF4FAFF, 235, true);
        }
    }

    // --------------------- 角色 ---------------------
    private void drawCharGlow(Canvas canvas, float t, boolean reduce) {
        float ph = reduce ? 0.5f : 0.5f + 0.5f * (float) Math.sin(TAU * t / GLOW_DUR);
        float a = 0.15f + 0.08f * ph;
        float r = chGlowR + chGlowAdd * ph;
        glow(canvas, chCx, chGlowY, r, 0x96BEFF, Math.round(a * 255f));
    }

    private void drawChar(Canvas canvas, float t, boolean reduce, float alpha) {
        if (charAnim == null && charStatic == null) return;
        float bob = reduce ? 0f : (float) Math.sin(TAU * t / BOB_DUR) * BOB_AMP;
        float h = chH;
        float w = h * charAspect();
        float x = chCx - w / 2f;
        float y = chTop + bob;
        if (charAnim != null) {
            int iw = Math.round(w), ih = Math.round(h);
            int ix = Math.round(x), iy = Math.round(y);
            int lc = 0;
            boolean layered = alpha < 0.999f;
            if (layered) {
                charRect.set(ix - 2f, iy - 2f, ix + iw + 2f, iy + ih + 2f);
                lc = canvas.saveLayerAlpha(charRect, Math.max(0, Math.round(alpha * 255f)));
            }
            charAnim.setBounds(ix, iy, ix + iw, iy + ih);
            charAnim.draw(canvas);
            if (layered) canvas.restoreToCount(lc);
        } else if (charStatic != null) {
            dstR.set(x, y, x + w, y + h);
            bp.setAlpha(Math.max(0, Math.round(255f * alpha)));
            canvas.drawBitmap(charStatic, null, dstR, bp);
            bp.setAlpha(255);
        }
    }

    // --------------------- 应用图标：竖屏星弧 / 横屏椭圆星轨环 ---------------------
    private void iconPos(int i, float[] out) {
        if (!icRing) {
            float dx = (i - 2.5f) * icStep;
            out[0] = icCx + dx;
            out[1] = icY + icCurve * (i - 2.5f) * (i - 2.5f);
        } else {
            // 左列 上/中/下 = 148°/180°/212°，右列 上/中/下 = 32°/0°/−32°
            float deg = i < 3 ? (148f + i * icTilt) : (icTilt - (i - 3) * icTilt);
            double a = Math.toRadians(deg);
            out[0] = icCx + icRingRx * (float) Math.cos(a);
            out[1] = icCy - icRingRy * (float) Math.sin(a);
        }
    }

    private void drawArcApps(Canvas canvas, float t, boolean reduce) {
        int n = Math.min(ARC_APPS, arcApps.size());
        if (!icRing) {
            // 星弧下的柔暗托底（压一压月面的亮纹理，让图标与标签浮出来）
            if (softShader == null) {
                softShader = new RadialGradient(0f, 0f, 1f,
                        new int[]{0xFF040A1E, 0x96040A1E, 0x00040A1E},
                        new float[]{0f, 0.62f, 1f}, Shader.TileMode.CLAMP);
            }
            canvas.save();
            canvas.translate(icCx, icBackY);
            canvas.scale(1f, icBackRy / Math.max(1f, icBackRx));
            gm.setScale(icBackRx, icBackRx);
            softShader.setLocalMatrix(gm);
            gp.setShader(softShader);
            gp.setAlpha(paA(112));
            gp.setStyle(Paint.Style.FILL);
            canvas.drawCircle(0f, 0f, icBackRx, gp);
            gp.setShader(null);
            canvas.restore();
            // 星弧细线（很淡，抬高到图标上方 ~39，贴着图标顶部走，不压图标）；两端随图标行宽度伸缩
            ln.setStyle(Paint.Style.STROKE);
            ln.setColor(pa(withA(178, 206, 255, 43)));
            ln.setStrokeWidth(2.5f);
            ln.setStrokeCap(Paint.Cap.ROUND);
            path.reset();
            boolean first = true;
            float arcHalf = icStep * 2.5f + icSz * 0.5f + 40f;
            for (float x = -arcHalf; x <= arcHalf; x += 20f) {
                float kq = x / icStep;
                float qx = icCx + x, qy = icY + icCurve * kq * kq - (icSz * 0.5f + 39f);
                if (first) { path.moveTo(qx, qy); first = false; } else path.lineTo(qx, qy);
            }
            canvas.drawPath(path, ln);
        } else {
            // 横屏：椭圆星轨环（很淡的一圈，从角色身后绕过）
            ln.setStyle(Paint.Style.STROKE);
            ln.setColor(pa(withA(178, 206, 255, 43)));
            ln.setStrokeWidth(2.5f);
            ln.setStrokeCap(Paint.Cap.BUTT);
            tmpR.set(icCx - icRingRx, icCy - icRingRy, icCx + icRingRx, icCy + icRingRy);
            canvas.drawOval(tmpR, ln);
        }

        for (int i = 0; i < n; i++) {
            MainActivity.AppInfo app = arcApps.get(i);
            iconPos(i, iconTmp);
            float bx = iconTmp[0], by = iconTmp[1];
            float flt = reduce ? 0f : (float) Math.sin(TAU * t / ICON_FLOAT_DUR - i * ICON_FLOAT_LAG) * ICON_FLOAT_AMP;
            float y = by + flt;
            Bitmap ic = roundedIcon(app);
            if (ic != null) drawIconAt(canvas, ic, bx, y, icSz, 150);
            String label = shortLabel(app == null ? "—" : app.label);
            tp(serifMed, icLabelSz, withA(236, 245, 255, 250));
            drawTrackedShadow(canvas, label, bx, y + icSz / 2f + icLabelGap, tp, 0, 1);
            // 图标旁四芒星闪点（错峰呼吸，给星轨一点生气）
            float sp = reduce ? 0.5f : 0.5f + 0.5f * (float) Math.sin(TAU * t / 3.6f + i * 1.3f);
            star4(canvas, bx + icSz * 0.44f, y - icSz * 0.47f, 10f + 3f * sp, 0xF0F8FF, Math.round((0.30f + 0.55f * sp) * 255f), false);
        }
    }

    // --------------------- 十二座周刻度 ---------------------
    private void drawWeekDots(Canvas canvas, int page, float t, boolean reduce) {
        int n = 12;
        float step = dotStep;
        float x0 = dotCx - (n - 1) * step / 2f;
        for (int i = 0; i < n; i++) {
            float x = x0 + i * step;
            if (i == page) {
                float ph = reduce ? 0.5f : 0.5f + 0.5f * (float) Math.sin(TAU * t / DOT_PULSE_DUR);
                glow(canvas, x, dotY, 30f + 6f * ph, 0xBEDAFF, Math.round((0.42f + 0.14f * ph) * 255f));
                fl.setStyle(Paint.Style.FILL);
                fl.setColor(pa(withA(242, 248, 255, 255)));
                canvas.drawCircle(x, dotY, 9f, fl);
            } else {
                fl.setStyle(Paint.Style.FILL);
                fl.setColor(pa(withA(200, 222, 255, 118)));
                canvas.drawCircle(x, dotY, 3.2f, fl);
            }
        }
    }

    // --------------------- 页头（本周星座 + 角色名 + 细线流光） ---------------------
    private void drawPageHeader(Canvas canvas, int page, float t, boolean reduce) {
        Con c = CONS[page];
        tp(serif, hdTagSz, withA(168, 196, 240, 212));
        String tag = page == mod12(weekIdx) ? "本周星座" : "十二星座";
        float w = drawTracked(canvas, tag, hdX, hdYTag, tp, 8, 0);
        float x2 = hdX + w + 22f;
        tp(serifSemi, hdCnSz, withA(232, 242, 255, 242));
        float w2 = drawTracked(canvas, c.cn, x2, hdYCn, tp, 10, 0);
        tp(serif, hdEnSz, withA(156, 184, 228, 190));
        drawTracked(canvas, c.en, x2 + w2 + 24f, hdYEn, tp, 6, 0);
        // 细线 + 流光（每 5.2s 扫一次、每次 1.15s 长 140px）
        hairline(canvas, hdX, hdLineY, hdLineX2, hdLineY, withA(188, 214, 255, 90), 2);
        if (!reduce) {
            float local = t % SHIMMER_PERIOD;
            if (local < SHIMMER_LEN) {
                float pr = easeInOut(local / SHIMMER_LEN);
                float span = hdLineX2 - hdX;
                float sx = hdX + (span + SHIMMER_SPAN) * pr - SHIMMER_SPAN;
                if (shimmerShader == null) {
                    shimmerShader = new LinearGradient(0f, 0f, 1f, 0f,
                            new int[]{0x00D2E6FF, 0xFFE6F2FF, 0x00D2E6FF},
                            new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP);
                }
                gm.setScale(SHIMMER_SPAN, 1f);
                gm.postTranslate(sx, 0f);
                shimmerShader.setLocalMatrix(gm);
                gp.setShader(shimmerShader);
                gp.setAlpha(paA(242));
                gp.setStyle(Paint.Style.FILL);
                canvas.save();
                canvas.clipRect(hdX, hdLineY - 6f, hdLineX2, hdLineY + 6f);
                canvas.drawRect(sx, hdLineY - 3f, sx + SHIMMER_SPAN, hdLineY + 2f, gp);
                canvas.restore();
                gp.setShader(null);
            }
        }
        // 页码
        tp(serif, hdIdxSz, withA(200, 220, 250, 215));
        drawTracked(canvas, String.format(Locale.ROOT, "%02d / %d", page + 1, CONS.length), hdIdxX, hdIdxY, tp, 4, 2);

        // 角色名行：「月之少女 哥伦比娅 COLUMBINA」
        tp(serif, rlTagSz, withA(168, 196, 240, 212));
        float rw = drawTracked(canvas, CHAR_TAG, rlX, rlTagTop, tp, 8, 0);
        tp(serifSemi, rlCnSz, withA(232, 242, 255, 236));
        float rw2 = drawTracked(canvas, CHAR_CN, rlX + rw + 20f, rlCnTop, tp, 8, 0);
        tp(serif, rlEnSz, withA(156, 184, 228, 185));
        drawTracked(canvas, CHAR_EN, rlX + rw + 20f + rw2 + 22f, rlEnTop, tp, 6, 0);
    }

    // --------------------- 流星（天空层；时隙确定性生成，按 t 推进，零对象分配） ---------------------
    /** splitmix 风格 64bit 哈希 → [0,1)，给流星时隙生成确定性随机数 */
    private static float hash01(long x) {
        x = (x ^ (x >>> 30)) * 0xBF58476D1CE4E5B9L;
        x = (x ^ (x >>> 27)) * 0x94D049BB133111EBL;
        x ^= (x >>> 31);
        return (float) ((x >>> 11) * (1.0 / 9007199254740992.0));
    }

    /** 流星调度：每 2.35s 一个时隙，约 62% 时隙有主星、其中 28% 带一颗错开 0.2–0.46s 的伴星；检查当前与上一时隙以收尾跨槽流星 */
    private void drawMeteors(Canvas canvas, float t, boolean reduce) {
        if (reduce) return;                                   // 减少动效：不放流星
        long slot = (long) Math.floor(t / METEOR_SLOT);
        drawMeteorSlot(canvas, t, slot, false);
        drawMeteorSlot(canvas, t, slot - 1L, false);
        drawMeteorSlot(canvas, t, slot, true);
        drawMeteorSlot(canvas, t, slot - 1L, true);
        drawEggBurst(canvas);                                 // 点月亮彩蛋的流星雨（与常规流星同一天空层）
    }

    private void drawMeteorSlot(Canvas canvas, float t, long slot, boolean mate) {
        long seed = slot * 0x9E3779B97F4A7C15L + (mate ? 0x51ED270B3A9D1F2BL : 0x1B873593L);
        if (hash01(seed + 1) > (mate ? 0.28f : 0.62f)) return; // 该时隙没有流星
        float delay = hash01(seed + 2) * 0.9f + (mate ? 0.20f + hash01(seed + 3) * 0.26f : 0f);
        float life = (mate ? 0.80f : 0.95f) + hash01(seed + 4) * (mate ? 0.28f : 0.48f);
        drawMeteorStreak(canvas, seed, t - slot * METEOR_SLOT - delay, life, false);
    }

    /** 点击远月彩蛋：一波 4–10 颗流星在 ~0.95s 内错峰起爆，整波最长 EGG_BURST_SPAN 秒（种子取点击时刻 + 连击数） */
    private void drawEggBurst(Canvas canvas) {
        if (eggBurstAt < 0 || eggBurstN <= 0) return;
        float el = (SystemClock.uptimeMillis() - eggBurstAt) / 1000f;
        if (el > EGG_BURST_SPAN) return;
        for (int k = 0; k < eggBurstN; k++) {
            long seed = eggBurstSeed + k * 0x632BE59BD9B4E019L;
            float delay = hash01(seed + 2) * 0.95f;
            float life = 0.90f + hash01(seed + 4) * 0.34f;
            drawMeteorStreak(canvas, seed, el - delay, life, true);
        }
    }

    /**
     * 画一颗流星：由 seed 派生倾角/起点/行程/尾长（零对象分配）；local 为起爆后经过的秒数，life 为寿命。
     * boost=true 时用于月亮的流星雨：起点铺满整片天空、尾巴略长、头光略亮，下倾角更平缓一些。
     */
    private void drawMeteorStreak(Canvas canvas, long seed, float local, float life, boolean boost) {
        if (local <= 0f || local >= life) return;
        float u = local / life;
        // 透明度包络：0.1 寿命内淡入，之后按 1.35 次方淡出（各自退场，不是整批消失）
        float env = Math.min(1f, u / 0.10f) * (float) Math.pow(1f - u, 1.35f);
        if (env <= 0.02f) return;
        // 天空范围（设计坐标）：竖屏 1600 宽天空到 y=1180；横屏 2560 宽天空到 y=880
        float w = landMode ? 2560f : 1600f;
        float skyH = landMode ? 880f : 1180f;
        float ang = (boost ? 0.26f : 0.34f) + hash01(seed + 5) * 0.30f;   // 下倾角 tan 15°–35°（同向一致、各自微差）
        float norm = (float) Math.sqrt(1f + ang * ang);
        float ux = -1f / norm, uy = ang / norm;                    // 右上 → 左下
        float sx = w * (boost
                ? 0.10f + 0.92f * hash01(seed + 6)                  // 流星雨：起点铺满天空
                : Math.min(1.04f, 0.30f + 0.70f * hash01(seed + 6)));
        float sy = skyH * (0.02f + 0.50f * hash01(seed + 7));
        float travel = (landMode ? 470f : 540f) + hash01(seed + 8) * 280f;
        if (boost) travel *= 0.88f;
        float ease = 1f - (1f - u) * (1f - u);                     // ease-out：先快后慢（阻力感）
        float hx = sx + ux * travel * ease, hy = sy + uy * travel * ease;
        // 尾长：前 16% 寿命快速拉长，末端随亮度收短
        float tailMax = ((landMode ? 200f : 240f) + hash01(seed + 9) * 70f) * (boost ? 1.18f : 1f);
        float tailLen = tailMax * Math.min(1f, u / 0.16f) * (1f - 0.42f * u);
        int aHead = Math.round(255f * env);
        // 头光晕 + 峰值一闪的四芒星
        glow(canvas, hx, hy, (boost ? 34f : 30f) * (0.75f + 0.25f * env), 0xC4DCFF, Math.round(aHead * (boost ? 0.62f : 0.55f)));
        if (env > 0.45f) {
            star4(canvas, hx, hy, 15f + 7f * env, 0xEAF3FF, Math.round(0.8f * 255f * (env - 0.45f) / 0.55f), true);
        }
        // 尾根柔光
        glow(canvas, hx + ux * tailLen * 0.22f, hy + uy * tailLen * 0.22f,
                18f + tailLen * 0.10f, 0xBED6FF, Math.round(aHead * 0.28f));
        // 尾巴：6 段折线，越远越细越淡（零 shader 分配）
        ln.setStyle(Paint.Style.STROKE);
        ln.setStrokeCap(Paint.Cap.ROUND);
        for (int j = 0; j < 6; j++) {
            float f0 = j / 6f, f1 = (j + 1) / 6f;
            float aa = aHead * (boost ? 0.84f : 0.72f) * (1f - f0) * (1f - f0);
            if (aa <= 3f) break;
            ln.setColor(withA(196, 220, 255, Math.min(255, Math.round(aa))));
            ln.setStrokeWidth(0.7f + (boost ? 3.6f : 3.1f) * (1f - f0));
            canvas.drawLine(hx + ux * tailLen * f0, hy + uy * tailLen * f0,
                    hx + ux * tailLen * f1, hy + uy * tailLen * f1, ln);
        }
        // 亮头
        fl.setStyle(Paint.Style.FILL);
        fl.setColor(withA(246, 250, 255, aHead));
        canvas.drawCircle(hx, hy, 2.6f + 1.0f * env, fl);
    }

    // --------------------- 点击远月彩蛋（按压亮环 / 月晕涟漪 / 月屑星火） ---------------------
    private boolean hitMoon(float dx, float dy) {
        float ex = dx - moonCx, ey = dy - moonCy, rr = moonR * 1.18f;
        return ex * ex + ey * ey <= rr * rr;
    }

    /** 点月亮：连击（2.8s 窗口）决定流星雨颗数 3→5→7→9，台词逐次轮换；减少动效时仍给台词 + 触感反馈 */
    private void moonEggTap() {
        long now = SystemClock.uptimeMillis();
        boolean chained = eggTapAt > 0 && now - eggTapAt <= (long) (EGG_COMBO_WIN * 1000f);
        eggCombo = chained ? Math.min(4, eggCombo + 1) : 1;
        eggTapAt = now;
        eggLine = (eggLine + 1) % EGG_LINES.length;
        eggBurstAt = now;
        eggBurstSeed = now * 0x9E3779B97F4A7C15L ^ (eggCombo * 0x51ED270B3A9D1F2BL);
        eggBurstN = Math.min(EGG_BURST_MAX, 2 + eggCombo * 2);   // 4 → 6 → 8 → 10 颗
        haptic();
        ui.removeCallbacks(eggExpireRun);
        ui.postDelayed(eggExpireRun, (long) (EGG_TEXT_DUR * 1000f) + 80L);
        invalidate();
    }

    private void drawMoonEgg(Canvas canvas, boolean reduce) {
        float cx = moonCx, cy = moonCy, rm = moonR * 0.902f;
        if (pressedMoon) {
            // 按住期间：月缘一圈细亮环（即时反馈，不依赖动画循环）
            ln.setStyle(Paint.Style.STROKE);
            ln.setStrokeCap(Paint.Cap.BUTT);
            ln.setColor(withA(214, 232, 255, 150));
            ln.setStrokeWidth(2.5f);
            canvas.drawCircle(cx, cy, rm + 10f, ln);
        }
        if (reduce || eggTapAt < 0) return;
        float el = (SystemClock.uptimeMillis() - eggTapAt) / 1000f;
        if (el > Math.max(EGG_RING_DUR, EGG_SPARK_DUR)) return;
        // 月面柔光脉冲（1.25s 内从月缘退掉）
        float rq = clampF(el / EGG_RING_DUR, 0f, 1f);
        if (rq < 1f) {
            float fade = (1f - rq) * (1f - rq);
            glow(canvas, cx, cy, rm * (1.9f + 0.55f * rq), 0xC8DCFF, Math.round(120f * fade));
        }
        // 两圈错峰 0.14s 的月缘涟漪：先快后慢扩散、越往外越细越淡
        ln.setStyle(Paint.Style.STROKE);
        ln.setStrokeCap(Paint.Cap.BUTT);
        for (int i = 0; i < 2; i++) {
            float tt = el - i * 0.14f;
            if (tt <= 0f || tt >= EGG_RING_DUR) continue;
            float q = tt / EGG_RING_DUR;
            float ease = 1f - (1f - q) * (1f - q);
            float rad = rm + 6f + ease * moonR * 0.95f;
            ln.setColor(withA(206, 226, 255, Math.round((1f - q) * (1f - q) * (i == 0 ? 170f : 110f))));
            ln.setStrokeWidth(3.4f - 2.2f * q);
            canvas.drawCircle(cx, cy, rad, ln);
        }
        // 月屑星火：7 颗四芒星从月缘向外飘散（角度/落点由本波种子决定，逐颗错开 0.045s 淡入淡出）
        for (int k = 0; k < 7; k++) {
            float q = clampF((el - k * 0.045f) / (EGG_SPARK_DUR * 0.85f), 0f, 1f);
            float a = (float) Math.sin(Math.PI * q);
            if (a <= 0.02f) continue;
            float ang = hash01(eggBurstSeed + k * 131L + 7L) * TAU;
            float dist0 = rm + 8f;
            float dist1 = moonR + 36f + hash01(eggBurstSeed + k * 131L + 9L) * moonR * 0.55f;
            float ease = 1f - (1f - q) * (1f - q);
            float rr = dist0 + (dist1 - dist0) * ease;
            float sx = cx + (float) Math.cos(ang) * rr;
            float sy = cy + (float) Math.sin(ang) * rr * 0.96f;
            star4(canvas, sx, sy, 8f + 5f * a, 0xEAF3FF, Math.round(220f * a), true);
        }
    }

    // --------------------- 星尘微粒（全页唯一粒子层，缓漂；范围随版式） ---------------------
    private void drawDust(Canvas canvas, float t, boolean reduce) {
        if (reduce) return;
        float x0 = dustX0, x1 = dustX1, spanY = dustYBot - dustYTop;
        for (int i = 0; i < DUST_N; i++) {
            float life = ((t + dustPhase[i]) % dustDur[i]) / dustDur[i];   // 0→1 自下而上
            float y = dustYBot - life * spanY;
            float x = x0 + dustU[i] * (x1 - x0) + (float) Math.sin(TAU * (life * 0.9f + dustPhase[i])) * dustSway[i];
            float a = (float) Math.sin(Math.PI * life);                    // 两端淡入淡出
            if (a <= 0.01f) continue;
            glow(canvas, x, y, dustR[i] * 5f, 0xBED6FF, Math.round(0.10f * a * 255f));
            if (dustStar[i]) {
                star4(canvas, x, y, dustR[i] * 3.2f, 0xE6F2FF, Math.round(0.55f * a * 255f), false);
            } else {
                fl.setStyle(Paint.Style.FILL);
                fl.setColor(withA(214, 230, 255, Math.round(0.5f * a * 255f)));
                canvas.drawCircle(x, y, dustR[i], fl);
            }
        }
    }

    // ===================== 隔空投送：主页面「延时星轨」+ 右侧「新文件」牌 =====================
    /**
     * 隔空投送 · 收到新文件（投送浮窗还开着，由 MainActivity 在 DropFlash 回调里按皮肤分发调用）：
     * 主页面远月上空的整片夜空按「延时摄影长曝光」长出绕极星轨（远月 = 极心）——
     * 各条星轨错峰起笔、逆时针划出弧段（曝光累积），满弧后整片随夜空缓转；右侧居中浮出「新文件」牌 + 文件名。
     * 再来新文件重新曝光；投送浮窗彻底关掉 / 离开主页面 / 进后台时由 MainActivity 调 {@link #hideDropFx()} 消散。
     */
    public void showDropFx(String name) {
        dropFx = true;
        dropAt = SystemClock.uptimeMillis();
        dropStopAt = 0;
        dropName = (name == null || name.trim().isEmpty()) ? "投送文件" : name.trim();
        syncAnim();
        invalidate();
    }

    /** 隔空投送 · 停播（投送浮窗关了 / 离开主页面）：星轨与「新文件」牌开始 0.85s 消散；减少动效时直接收掉 */
    public void hideDropFx() {
        if (!dropFx || dropStopAt > 0) return;
        if (rm()) {
            dropFx = false;
            syncAnim();
            invalidate();
            return;
        }
        dropStopAt = SystemClock.uptimeMillis();
        syncAnim();
        invalidate();
    }

    /** 隔空投送 · 立刻收掉（不播消散） */
    public void clearDropFx() {
        if (!dropFx) return;
        dropFx = false;
        dropStopAt = 0;
        syncAnim();
        invalidate();
    }

    public boolean isDropFxOn() {
        return dropFx;
    }

    /**
     * 按当前版式（横/竖）构建整片星轨：极心 = 远月圆心，r 从月缘外 34 起等面积散点（约 56% 淡 / 31% 中 / 8.5% 亮 / 4.5% 暖金），
     * 弧长 58°–98°；四条分组 Path 供满弧后整片旋转复用（每帧零重建、零对象分配）。
     * 天空裁切 = 月面地平线以上的圆弧（地平线参数与底图一致：竖屏顶 1664 / R5100，横屏顶 1080 / R7200）。
     */
    private void buildDropTrails() {
        dropBuilt = true;
        dropBuiltLand = landMode;
        dropP0.reset(); dropP1.reset(); dropP2.reset(); dropP3.reset(); dropBloom.reset();
        float px = moonCx, py = moonCy;
        float rMin = moonR + 34f;
        float rMax = landMode ? 2250f : 1820f;
        dropN = landMode ? 160 : 138;
        for (int i = 0; i < dropN; i++) {
            long h = (landMode ? 0x4D4F4F4E4C4CL : 0x4D4F4F4E5050L) + i * 0x9E3779B97F4A7C15L;
            float r = rMin + (rMax - rMin) * hash01(h + 1);
            float a0 = hash01(h + 2) * 360f;
            float span = 58f + hash01(h + 3) * 40f;
            float kind = hash01(h + 4);
            int b;
            if (kind < 0.56f) b = 0;
            else if (kind < 0.87f) b = 1;
            else if (kind < 0.955f) b = 2;
            else b = 3;
            dropR[i] = r;
            dropA0[i] = a0;
            dropSpan[i] = span;
            dropB[i] = (byte) b;
            dropW[i] = DROP_BW[b] * (0.86f + 0.28f * hash01(h + 5));
            dropAl[i] = DROP_BA[b] * (0.78f + 0.44f * hash01(h + 6));
            dropDelay[i] = hash01(h + 7) * DROP_STAGGER;
            dropOval.set(px - r, py - r, px + r, py + r);
            Path dst = b == 0 ? dropP0 : (b == 1 ? dropP1 : (b == 2 ? dropP2 : dropP3));
            dst.arcTo(dropOval, a0 - span, span, true);
            if (b >= 2) dropBloom.arcTo(dropOval, a0 - span, span, true);   // 亮轨 / 暖金轨再进一遍柔光晕
        }
        float cxh = landMode ? 1280f : 800f;
        float apex = landMode ? 1080f : 1664f;
        float R = landMode ? 7200f : 5100f;
        float cyc = apex + R;
        float x0 = -1200f, x1 = dw + 1200f;
        dropSkyOval.set(cxh - R, cyc - R, cxh + R, cyc + R);
        float aR = (float) -Math.toDegrees(Math.acos(clampF((x1 - cxh) / R, -1f, 1f)));
        float aL = (float) -Math.toDegrees(Math.acos(clampF((x0 - cxh) / R, -1f, 1f)));
        dropSky.reset();
        dropSky.moveTo(x0, -1400f);
        dropSky.lineTo(x1, -1400f);
        dropSky.lineTo(x1, cyc);
        dropSky.arcTo(dropSkyOval, aR, aL - aR, false);   // arcTo 自动把 (x1,cyc) 接到弧起点 → 右边界竖线
        dropSky.lineTo(x0, -1400f);
        dropSky.close();
    }

    /** 天空层：隔空投送「延时星轨」（画在远月/流星/角色之下；星头亮点只在曝光累积段出现） */
    private void drawDropTrails(Canvas canvas, float t, boolean reduce) {
        if (!dropFx) return;
        long now = SystemClock.uptimeMillis();
        float el = (now - dropAt) / 1000f;
        float fo = 1f;
        if (dropStopAt > 0) {
            fo = 1f - clampF((now - dropStopAt) / (DROP_FADE * 1000f), 0f, 1f);
            if (fo <= 0f) return;
        }
        if (!dropBuilt || dropBuiltLand != landMode) buildDropTrails();
        float px = moonCx, py = moonCy;
        float rot = -DROP_ROT * el;                       // 逆时针缓转（与星轨起笔方向一致）
        int save = canvas.save();
        canvas.clipPath(dropSky);
        canvas.rotate(rot, px, py);
        boolean growing = !reduce && el < DROP_EXPO;
        dropPaint.setStyle(Paint.Style.STROKE);
        dropPaint.setStrokeCap(Paint.Cap.ROUND);
        if (growing) {
            // —— 曝光累积段：各条星轨自 a0 起逆时针拉出（先快后慢），亮轨/暖金轨带一颗划弧的星头 ——
            float grow = DROP_EXPO - DROP_STAGGER;
            float fin = clampF(el / 0.16f, 0f, 1f);      // 整片 0.16s 淡入
            for (int i = 0; i < dropN; i++) {
                float g = clampF((el - dropDelay[i]) / grow, 0f, 1f);
                if (g <= 0f) continue;
                float e = 1f - (1f - g) * (1f - g);
                float sw = dropSpan[i] * e;
                if (sw < 0.8f) continue;
                float r = dropR[i];
                dropOval.set(px - r, py - r, px + r, py + r);
                int b = dropB[i];
                int rgb = DROP_BC[b];
                float a = dropAl[i] * fin * fo * Math.min(1f, 0.35f + g * 1.8f);
                int alpha = Math.round(clampF(a, 0f, 255f));
                int cr = (rgb >> 16) & 0xFF, cg = (rgb >> 8) & 0xFF, cb = rgb & 0xFF;
                float st = dropA0[i] - sw;
                if (b >= 2) {
                    dropPaint.setStrokeWidth(dropW[i] * 3.4f);
                    dropPaint.setColor(withA(cr, cg, cb, Math.round(alpha * 0.13f)));
                    canvas.drawArc(dropOval, st, sw, false, dropPaint);
                }
                dropPaint.setStrokeWidth(dropW[i]);
                dropPaint.setColor(withA(cr, cg, cb, alpha));
                canvas.drawArc(dropOval, st, sw, false, dropPaint);
                if (b >= 2 && g < 1f) {
                    double ang = Math.toRadians(st + rot);
                    float hx = px + (float) Math.cos(ang) * r;
                    float hy = py + (float) Math.sin(ang) * r;
                    float ha = fin * fo * Math.min(1f, g * 5f) * (1f - 0.55f * g);
                    glow(canvas, hx, hy, 30f, 0xCFE2FF, Math.round(120f * ha));
                    star4(canvas, hx, hy, 9f + 3f * ha, 0xF6FAFF, Math.round(225f * ha), true);
                }
            }
        } else {
            // —— 满弧常驻段：先一层宽而淡的柔光（亮轨+暖金轨），再描四档实线；整体缓慢呼吸 ——
            float pulse = reduce ? 1f : 0.88f + 0.12f * (float) Math.sin(TAU * t / 3.8f);
            float am = fo * pulse;
            dropPaint.setStrokeWidth(11f);
            dropPaint.setColor(withA(0xD2, 0xE4, 0xFF, Math.round(clampF(26f * am, 0f, 255f))));
            canvas.drawPath(dropBloom, dropPaint);
            for (int b = 0; b < 4; b++) {
                int rgb = DROP_BC[b];
                dropPaint.setStrokeWidth(DROP_BW[b]);
                dropPaint.setColor(withA((rgb >> 16) & 0xFF, (rgb >> 8) & 0xFF, rgb & 0xFF,
                        Math.round(clampF(DROP_BA[b] * am, 0f, 255f))));
                canvas.drawPath(b == 0 ? dropP0 : (b == 1 ? dropP1 : (b == 2 ? dropP2 : dropP3)), dropPaint);
            }
        }
        canvas.restoreToCount(save);
    }

    /** 隔空投送 · 右侧居中「新文件」牌：小标 + 大字 + NEW FILE + 细线 + 文件名 + 去向（空月 HUD 同一套衬线 / 线 / 星） */
    private void drawDropLabel(Canvas canvas, float t) {
        if (!dropFx) return;
        long now = SystemClock.uptimeMillis();
        float el = (now - dropAt) / 1000f;
        float fo = 1f;
        if (dropStopAt > 0) {
            fo = 1f - clampF((now - dropStopAt) / (DROP_FADE * 1000f), 0f, 1f);
            if (fo <= 0f) return;
        }
        boolean reduce = rm();
        float in = reduce ? 1f : clampF(el / 0.42f, 0f, 1f);
        float e = 1f - (1f - in) * (1f - in);
        float a = fo * e;
        if (a <= 0.004f) return;
        float rx = calRight + (1f - e) * 54f;            // 与右上月历同一右缘（竖 1504 / 横 2464）；入场从右滑入
        float cyMid = dh / 2f;                           // 版式竖向中点（竖 1280 / 横 800）
        // 横屏右侧星弧图标列最右到 x≈2115（竖屏星弧只到 1320），而牌宽被 2464 的右缘卡死：
        // 横屏把整块收一档（小标 21/字距 4、新文件 100/16、细线 330），避免「隔空投送」与大字压到最右那颗图标
        float tSz = landMode ? 21f : 26f, tTr = landMode ? 4f : 7f;
        float bSz = landMode ? 100f : 106f, bTr = landMode ? 16f : 18f;
        float lineLen = landMode ? 330f : 380f;
        float maxNameW = landMode ? 330f : 420f;
        float sp = reduce ? 0.7f : 0.62f + 0.38f * (float) Math.sin(TAU * t / 1.7f);

        // 1) 小标：✦ 隔空投送 · RECEIVED（左侧小四芒星随呼吸闪）
        tp(serif, tSz, withA(172, 202, 248, Math.round(230f * a)));
        String tag = "隔空投送  ·  RECEIVED";
        float tagW = drawTracked(canvas, tag, rx, cyMid - 166f, tp, tTr, 2);
        star4(canvas, rx - tagW - (landMode ? 19f : 26f), cyMid - 166f + tSz * 0.65f, 8f + 4f * sp, 0xEAF3FF,
                Math.round(235f * a * (0.55f + 0.45f * sp)), true);

        // 2) 大字「新文件」：柔光垫底 + 衬线半粗宽字距
        tp(serifSemi, bSz, withA(240, 246, 255, Math.round(255f * a)));
        float bigW = trackedWidth("新文件", tp, bTr);
        glow(canvas, rx - bigW / 2f, cyMid - 52f, 250f, 0x7FB8F0, Math.round(64f * a * (reduce ? 1f : 0.8f + 0.2f * sp)));
        drawTracked(canvas, "新文件", rx, cyMid - 128f, tp, bTr, 2);

        // 3) 拉丁小字
        tp(serif, 26, withA(170, 200, 246, Math.round(182f * a)));
        drawTracked(canvas, "NEW FILE", rx, cyMid + 4f, tp, 13f, 2);

        // 4) 细线（入场时长出）
        float lg = reduce ? 1f : clampF((el - 0.12f) / 0.55f, 0f, 1f);
        float lw = lineLen * (1f - (1f - lg) * (1f - lg));
        if (lw > 1f) hairline(canvas, rx - lw, cyMid + 58f, rx, cyMid + 58f, withA(196, 220, 255, Math.round(140f * a)), 2f);

        // 5) 文件名（超长省略）
        tp(serifMed, 31, withA(222, 236, 255, Math.round(240f * a)));
        drawTracked(canvas, fitTracked(dropName, 2f, maxNameW), rx, cyMid + 86f, tp, 2f, 2);

        // 6) 去向小字
        tp(serif, 23, withA(162, 190, 234, Math.round(150f * a)));
        drawTracked(canvas, "已存入  ·  余白投送", rx, cyMid + 134f, tp, 4f, 2);
    }

    /** 追踪字距文本超宽时截断加省略号（用当前 tp 量宽，调用前先 tp(字体/字号)） */
    private String fitTracked(String s, float tr, float maxW) {
        if (s == null) return "";
        if (trackedWidth(s, tp, tr) <= maxW) return s;
        String out = s;
        while (out.length() > 1 && trackedWidth(out + "…", tp, tr) > maxW) out = out.substring(0, out.length() - 1);
        return out + "…";
    }

    private String shortLabel(String label) {
        if (label == null) return "";
        String s = label.trim();
        if (s.contains("星穹铁道")) return "星铁";
        if (s.startsWith("明日方舟：") || s.startsWith("明日方舟:")) s = s.substring(5);
        if (s.length() > 7) s = s.substring(0, 6) + "…";
        return s;
    }

    // ===================== Dock（月面泊位） =====================
    private void drawDock(Canvas canvas, float cx, float cy) {
        float rr = dockRingR;
        for (int i = 0; i < 4; i++) {
            float x = cx + (i - 1.5f) * dockStep;
            boolean pressed = (i == pressedDock);
            // 落影
            glow(canvas, x, cy + 10f, 62f * (dockIconSz / 92f), 0x00020A, 130);
            // 刻度环
            ln.setStyle(Paint.Style.STROKE);
            ln.setColor(withA(202, 222, 255, pressed ? 180 : 96));
            ln.setStrokeWidth(3f);
            ln.setStrokeCap(Paint.Cap.BUTT);
            canvas.drawCircle(x, cy, rr, ln);
            ln.setColor(withA(202, 222, 255, pressed ? 210 : 136));
            for (int t = 0; t < 4; t++) {
                double a = Math.toRadians(45 + t * 90);
                float c0 = (float) Math.cos(a), s0 = (float) Math.sin(a);
                canvas.drawLine(x + c0 * (rr + 3f), cy + s0 * (rr + 3f),
                        x + c0 * (rr + 13f), cy + s0 * (rr + 13f), ln);
            }
            MainActivity.AppInfo app = dockApps[i];
            Bitmap ic = roundedIcon(app);
            if (ic != null) drawIconAt(canvas, ic, x, cy, pressed ? dockIconSz - 8f : dockIconSz, 155);
            String name = app == null ? "" : (app.label == null ? "" : app.label.trim());
            if (name.length() > 9) name = name.substring(0, 8) + "…";
            tp(serif, 27, withA(224, 236, 255, 246));
            drawMidShadow(canvas, name, x, cy + rr + 32f, tp, 1);
        }
    }

    // ===================== 底注 =====================
    private void drawBottom(Canvas canvas, float bottomY, float cx, float rightX) {
        float leftX = 96f;
        // 上箭头
        ln.setStyle(Paint.Style.STROKE);
        ln.setColor(withA(180, 204, 244, 190));
        ln.setStrokeWidth(3f);
        ln.setStrokeCap(Paint.Cap.ROUND);
        canvas.drawLine(cx - 14f, bottomY - 76f, cx, bottomY - 90f, ln);
        canvas.drawLine(cx + 14f, bottomY - 76f, cx, bottomY - 90f, ln);
        tp(sansLight, 25, withA(178, 202, 240, 205));
        drawTracked(canvas, "上滑 · 全部应用", cx, bottomY - 66f, tp, 6, 1);
        tp(serif, 22, withA(160, 184, 226, 150));
        drawTracked(canvas, "MOON OS  " + versionName(), leftX, bottomY - 64f, tp, 4, 0);
        tp(serifLight, 24, withA(176, 198, 234, 180));
        drawTracked(canvas, "星落为点 · 月升成幕", rightX, bottomY - 66f, tp, 5, 2);
    }

    private String versionName() {
        try {
            return ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0).versionName;
        } catch (Throwable t) {
            return "";
        }
    }

    private static int withA(int r, int g, int b, int a) {
        return (a << 24) | ((r & 0xFF) << 16) | ((g & 0xFF) << 8) | (b & 0xFF);
    }

    private static float clampF(float v, float a, float b) {
        return v < a ? a : Math.min(v, b);
    }

    // ===================== 触摸 =====================
    private float tx(float x) { return (x - ox) / k; }
    private float ty(float y) { return (y - oy) / k; }

    private int hitArc(float dx, float dy) {
        int n = Math.min(ARC_APPS, arcApps.size());
        // 舞台层被缩放时，把设计坐标反变换回舞台自身坐标
        float st = landMode ? STAGE_TOP_L : STAGE_TOP_P;
        float hx = dw / 2f + (dx - dw / 2f) / Math.max(0.05f, stageSc);
        float hy = st + (dy - st) / Math.max(0.05f, stageSc);
        for (int i = n - 1; i >= 0; i--) {
            iconPos(i, iconTmp);
            float r = icSz / 2f + 18f;
            if (Math.hypot(hx - iconTmp[0], hy - iconTmp[1]) <= r) return i;
        }
        return -1;
    }

    private int hitDock(float dx, float dy) {
        float bottomY = getHeight() / k - (navInsetPx > 0 ? navInsetPx / k : 0f);
        float cy = bottomY - 234f;
        float cx = landMode ? 1280f : 800f;
        for (int i = 0; i < 4; i++) {
            float x = cx + (i - 1.5f) * dockStep;
            if (Math.hypot(dx - x, dy - cy) <= dockRingR + 12f) return i;
        }
        return -1;
    }

    private boolean hitAppsHint(float dx, float dy) {
        float bottomY = getHeight() / k - (navInsetPx > 0 ? navInsetPx / k : 0f);
        float cx = landMode ? 1280f : 800f;
        return Math.abs(dx - cx) <= 210f && dy >= bottomY - 110f && dy <= bottomY - 24f;
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        float dx = tx(e.getX()), dy = ty(e.getY());
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = e.getX(); downY = e.getY();
                tracking = true; moved = false; longFired = false; dragMode = false;
                // 若正在吸附动画中：先接住当前浮点页位，跟手继续拖（松手无位移时再吸附回整页）
                if (snapRunning) {
                    pagePos = currentPos(SystemClock.uptimeMillis());
                    snapRunning = false;
                }
                dragPos0 = pagePos;
                dragLastX = e.getX();
                dragLastT = e.getEventTime();
                dragVel = 0f;
                pressedMoon = hitMoon(dx, dy);                       // 远月彩蛋：不触发长按设置，也不参与滑动
                pressedIcon = pressedMoon ? -1 : hitArc(dx, dy);
                pressedDock = pressedIcon < 0 && !pressedMoon ? hitDock(dx, dy) : -1;
                pressedAppsHint = pressedIcon < 0 && pressedDock < 0 && !pressedMoon && hitAppsHint(dx, dy);
                if (pressedIcon >= 0 || pressedDock >= 0 || pressedAppsHint || pressedMoon) invalidate();
                else ui.postDelayed(longPressRun, 550L);
                return true;
            case MotionEvent.ACTION_MOVE:
                if (!tracking) return true;
                float mx = e.getX() - downX, my = e.getY() - downY;
                if (!moved && Math.hypot(mx, my) > touchSlop) {
                    moved = true;
                    ui.removeCallbacks(longPressRun);
                    if (pressedIcon >= 0 || pressedDock >= 0 || pressedAppsHint || pressedMoon) {
                        pressedIcon = -1; pressedDock = -1; pressedAppsHint = false; pressedMoon = false;
                        invalidate();
                    }
                    // 横向 = 翻星座页；纵向 = 留给「上滑进全部应用」
                    dragMode = Math.abs(mx) > Math.abs(my) * 1.15f;
                }
                if (moved && dragMode) {
                    pagePos = dragPos0 - (e.getX() - downX) / k / dw;
                    long now = e.getEventTime();
                    long dt = Math.max(1L, now - dragLastT);
                    float v = -((e.getX() - dragLastX) / k / dw) / (dt / 1000f);
                    dragVel = dragVel * 0.65f + v * 0.35f;
                    dragLastX = e.getX();
                    dragLastT = now;
                    invalidate();
                }
                return true;
            case MotionEvent.ACTION_UP:
                tracking = false;
                ui.removeCallbacks(longPressRun);
                float ux = e.getX() - downX, uy = e.getY() - downY;
                if (moved && dragMode) {
                    // 松手吸附（按当前页位小数部分判定，拖过 22% 页宽即翻到下一页；反之回弹）：
                    // 甩动速度 > 0.55 页/秒 时按速度方向翻页/回弹
                    float p = pagePos;
                    float base = (float) Math.floor(p);
                    float frac = p - base;
                    float target = base;
                    if (frac > SNAP_DIST) target = base + 1f;
                    if (dragVel > SNAP_VEL) target = base + 1f;
                    else if (dragVel < -SNAP_VEL) target = base;
                    dragMode = false;
                    startSnap(target, p);
                    return true;
                }
                // 上滑：进全部应用（与「上滑 · 全部应用」底注一致）
                if (moved && uy < -dp(56) && Math.abs(uy) > Math.abs(ux) * 1.3f) {
                    pressedIcon = -1; pressedDock = -1; pressedAppsHint = false; pressedMoon = false;
                    invalidate();
                    host.onOpenApps();
                    return true;
                }
                if (!moved && !longFired) {
                    int ps = pressedIcon, pd = pressedDock;
                    boolean hint = pressedAppsHint, moon = pressedMoon;
                    pressedIcon = -1; pressedDock = -1; pressedAppsHint = false; pressedMoon = false;
                    if (moon) {
                        moonEggTap();                        // 点远月：月晕涟漪 + 月屑星火 + 流星雨 + 台词
                    } else if (ps >= 0 && ps < arcApps.size()) {
                        haptic();
                        host.onLaunch(arcApps.get(ps));
                    } else if (pd >= 0 && dockApps[pd] != null) {
                        haptic();
                        host.onLaunch(dockApps[pd]);
                    } else if (hint) {
                        host.onOpenApps();
                    }
                    invalidate();
                }
                // 若本次按下时打断了吸附动画、又没拖动：回到最近整页
                if (!moved && !snapRunning) {
                    float nr = Math.round(pagePos);
                    if (Math.abs(pagePos - nr) > 0.001f) startSnap(nr, pagePos);
                }
                return true;
            case MotionEvent.ACTION_CANCEL:
                tracking = false;
                ui.removeCallbacks(longPressRun);
                pressedIcon = -1; pressedDock = -1; pressedAppsHint = false; pressedMoon = false;
                dragMode = false;
                if (!snapRunning) {
                    float nr = Math.round(pagePos);
                    if (Math.abs(pagePos - nr) > 0.001f) startSnap(nr, pagePos);
                }
                invalidate();
                return true;
        }
        return super.onTouchEvent(e);
    }

    private float dp(float v) { return v * ctx.getResources().getDisplayMetrics().density; }

    private void haptic() {
        try {
            if (host.hapticEnabled()) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
        } catch (Throwable ignored) { Logs.once("MoonDeskView.java:2219", ignored); }
    }
}