package com.yohaku.launcher;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.DashPathEffect;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;

import java.text.Collator;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;

/**
 * 若娜瓦（RONOVA）皮肤 · 全部应用页「命之座 · 七元素星图」。
 *
 * 整页由 Canvas 直接绘制（背景星空 → 元素水印 → 顶栏 → 铭牌 → 星点 → 换相星盘 → 唤名栏 / 缔约栏 → 提示行 → 页脚），
 * 搜索框位置内嵌一个透明 EditText 承接输入法；其余触控全部在本 View 内做状态机：
 *   点星启程 / 拨图或点元素印换相 / 拖星到元素印改属 / 长按星进入缔约（点选、加为磁贴、卸除）。
 * 设计基准 800×1280（dp），按屏幕宽度缩放 u = density * clamp(widthDp/800, 0.78, 1.12) 做通用设备适配，
 * 星域按归一化坐标铺满实际可用区域，手机 / 平板 / 折叠屏通用。
 */
public class RonovaConstellationView extends FrameLayout {

    /** 与 MainActivity 之间的回调（只暴露本视图需要的能力，不反向持有 Activity 类型） */
    public interface Host {
        List<MainActivity.AppInfo> allApps();
        Bitmap iconOf(MainActivity.AppInfo a);
        int elementOf(MainActivity.AppInfo a);
        void onLaunch(MainActivity.AppInfo a);
        void onBack();
        void onOpenSettings();
        void onAssignElement(MainActivity.AppInfo a, int elem);
        int onAddTiles(List<MainActivity.AppInfo> apps);
        void onUninstall(List<MainActivity.AppInfo> apps);
        void toast(String msg);
        boolean tapSuppressed();
        boolean hapticEnabled();
    }

    // ===== 七元素配色（0 风 / 1 水 / 2 岩 / 3 火 / 4 雷 / 5 冰 / 6 草） =====
    public static final int[] COLORS = {
            0xFF32D7A0, 0xFF00C0FF, 0xFFFFAC00, 0xFFFF6640, 0xFFCC80FF, 0xFF80FFFF, 0xFF90CC00
    };
    public static final int[] BRIGHT = {
            0xFF9BF2D8, 0xFF7FDBFF, 0xFFFFD46B, 0xFFFFA58C, 0xFFE9C8FF, 0xFFC4FFFF, 0xFFC9EB66
    };
    private static final String[] CN = {"风", "水", "岩", "火", "雷", "冰", "草"};
    private static final String[] EN = {"ANEMO", "HYDRO", "GEO", "PYRO", "ELECTRO", "CRYO", "DENDRO"};
    private static final String[] DOMAIN = {"网络", "生活", "工具", "影音", "游戏", "记录", "社交"};
    private static final String[] CN_PY = {"feng", "shui", "yan", "huo", "lei", "bing", "cao"};
    private static final String[] DOMAIN_PY = {"wangluo", "shenghuo", "gongju", "yingyin", "youxi", "jilu", "shejiao"};

    /**
     * 底部分类印（七元素）从左到右的摆放顺序，按官方七元素图示：火 · 水 · 风 · 雷 · 草 · 冰 · 岩。
     * 只决定摆放/横滑顺序，元素索引（0 风 / 1 水 / 2 岩 / 3 火 / 4 雷 / 5 冰 / 6 草）与已存归属数据保持不变。
     */
    private static final int[] SIGIL_ORDER = {3, 1, 0, 4, 6, 5, 2};

    /** 元素索引在分类印行里的位置（0 = 最左） */
    private static int orderPos(int elem) {
        for (int p = 0; p < SIGIL_ORDER.length; p++) {
            if (SIGIL_ORDER[p] == elem) return p;
        }
        return 0;
    }

    /** 设计稿里的策展顺序（其余应用按中文名排序接在后面） */
    private static final String[][] CURATED = {
            {"Kazumi", "v2rayNG", "快车VPN", "近传", "WiFi魔盒", "TP-LINK"},
            {},
            {},
            {"哔哩哔哩", "抖音", "QQ音乐", "AGE动漫", "YukiHub", "番茄免费小说", "红果免费短剧", "PicACG", "皮皮喵"},
            {"原神", "崩坏：星穹铁道", "绝区零", "王者荣耀", "白银之城", "杀戮尖塔", "Steam Link", "Steam", "盖世游戏", "煌星", "米游社"},
            {"相机", "图库", "时钟", "日历", "天气", "便签", "录音机", "计算器", "通讯录"},
            {}
    };

    /** 设计稿 800×1280 坐标下的星点分布（x 40..760 / y 250..900），没有预置的元素运行时确定性补齐 */
    private static final float[][][] SLOTS = {
            {{210, 332}, {470, 276}, {622, 422}, {600, 690}, {380, 762}, {170, 602}},                         // 风
            {},                                                                                                // 水
            {},                                                                                                // 岩
            {{150, 782}, {118, 622}, {222, 472}, {372, 406}, {352, 562}, {480, 670}, {618, 592}, {668, 426}, {520, 300}}, // 火
            {{130, 331}, {262, 268}, {368, 369}, {270, 496}, {132, 566}, {250, 678}, {398, 636}, {512, 771}, {655, 701}, {695, 518}, {575, 380}}, // 雷
            {{420, 310}, {640, 398}, {650, 616}, {585, 790}, {350, 838}, {160, 712}, {112, 492}, {262, 428}, {455, 590}}, // 冰
            {}                                                                                                 // 草
    };

    /** 归一化到 0..1 的预置坐标 */
    private static final float[][][] SLOT_NORM = new float[7][][];

    static {
        for (int e = 0; e < 7; e++) {
            SLOT_NORM[e] = new float[SLOTS[e].length][2];
            for (int i = 0; i < SLOTS[e].length; i++) {
                SLOT_NORM[e][i][0] = (SLOTS[e][i][0] - 40f) / 720f;
                SLOT_NORM[e][i][1] = (SLOTS[e][i][1] - 250f) / 650f;
            }
        }
    }

    // 触控状态
    private static final int TOUCH_NONE = 0, TOUCH_PENDING = 1, TOUCH_STAR = 2, TOUCH_SIGIL = 3,
            TOUCH_BUTTON = 4, TOUCH_DRAG = 5, TOUCH_DONE = 6;

    private static final int SWITCH_NONE = 0, SWITCH_SIGIL = 1, SWITCH_SWIPE = 2, SWITCH_SEARCH = 3, SWITCH_ASSIGN = 4;

    private static final Typeface SERIF = Typeface.create("serif", Typeface.NORMAL);
    private static final Typeface SANS = Typeface.create("sans-serif", Typeface.NORMAL);
    private static final Typeface SANS_MED = Typeface.create("sans-serif-medium", Typeface.NORMAL);

    private final Host host;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final float density;
    private int width, height;
    private float k = 1f, u = 2f;
    private int sysTop = 0, sysBottom = 0, sysIme = 0;
    private boolean paneVisible = false;

    // ===== 数据 =====
    @SuppressWarnings({"unchecked", "rawtypes"})
    private final ArrayList<MainActivity.AppInfo>[] elemApps = new ArrayList[7];
    private final float[][][] posNorm = new float[7][][];
    private final int[] posCount = new int[7];
    private final float[] posWU = new float[7], posHU = new float[7];
    /** 星点多时整体缩放（1 = 设计尺寸），非预置元素按自适应星阵排布 */
    private final float[] elemScale = {1f, 1f, 1f, 1f, 1f, 1f, 1f};
    /** 星名最大字数（0 = 默认 shortLabel），避免密排时相邻星名相压 */
    private final int[] elemLabelCap = new int[7];
    private int activeElem = 4;
    private int totalApps = 0;

    // ===== 几何 =====
    private float pad, headerTop, ruleY, plaqueTop, plaqueEnBaseline, plaqueBaseline, plaqueHalfW;
    private float searchH, pactH, switchTop, sigilCenterY, sigilIdleSize, sigilActiveSize;
    private float starLeft, starRight, starTop, starBottom, centerY;
    /** 背景元素水印 / 元素辉光的中心：按无键盘时的星域算，键盘弹出时不跟着上移 */
    private float bgCenterY;
    /** 身后有壁纸（相册 / 系统 / 皮肤壁纸）：不铺不透明深空底，改罩半透明暗纱 */
    private boolean backdropBehind;
    private float footerBaseline;
    private float settingsTextX, settingsTextW;
    private final float[] sigilCx = new float[7];
    private final RectF backRect = new RectF();
    private final RectF settingsRect = new RectF();
    private final RectF searchRect = new RectF();
    private boolean searchWide = true, searchMed = true;
    // 响应式尺寸（u 单位）：窄屏手机 / 平板三档收紧，宽屏维持设计稿尺寸
    private boolean compact;
    /** 矮屏（折叠屏展开横持 / 三折全展开 / 短屏）：宽度大但高度不够，排版按紧凑档走 */
    private boolean shortH;
    /** compact || shortH：紧凑字号 / 间距 / 提示 / 页脚都看这个 */
    private boolean tight;
    private float titleU = 34f, subU = 10.5f, setU = 16f, backU = 46f, titleGapU = 20f, plaqueU = 40f;
    private float titleX, titleBase, subBase, setBase;
    private float sigilScale = 1f;
    private float watermarkSize;
    private final RectF pactRect = new RectF();
    private final RectF pactAddRect = new RectF();
    private final RectF pactUninstallRect = new RectF();
    private final RectF pactCancelRect = new RectF();

    // ===== 画笔 =====
    private final Paint pf = new Paint(Paint.ANTI_ALIAS_FLAG);     // 形状（填充/描边复用，每次重设状态）
    private final Paint pg = new Paint(Paint.ANTI_ALIAS_FLAG);     // 官方元素符号
    private final Paint pt = new Paint(Paint.ANTI_ALIAS_FLAG);     // 通用文字
    private final Paint ptN = new Paint(Paint.ANTI_ALIAS_FLAG);    // 星名（自带黑投影）
    private final Paint bgGradPaint = new Paint();
    private final Paint bgRedTopPaint = new Paint();
    private final Paint bgRedBotPaint = new Paint();
    private final Paint bgElemGlowPaint = new Paint();
    private final Paint bgVignettePaint = new Paint();
    private final Paint bgWallScrimPaint = new Paint();   // 壁纸模式下的暗纱
    private final Paint headerBandPaint = new Paint();    // 顶部一体暗带（把状态栏融进顶栏）
    private final Paint plaqueLineL = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint plaqueLineR = new Paint(Paint.ANTI_ALIAS_FLAG);
    private Shader ruleShader, settingsUnderShader, goldGlowShader, pactAddShader;
    private Shader searchUnderShader, searchUnderFocusShader, searchUnderGlow;
    private final RadialGradient[] glowShaders = new RadialGradient[7];
    private final RadialGradient[] sigilGlowShaders = new RadialGradient[7];
    private DashPathEffect pactDash, targetDash, ghostDash;
    private final ColorMatrixColorFilter grayFilter;
    private final Path pathTmp = new Path();
    private final Path shapePath = new Path();
    private final Path iconClip = new Path();
    private final Path sparklePath = new Path();
    private final Rect srcRect = new Rect();
    private final RectF dstTmp = new RectF();
    private final RectF dstTmp2 = new RectF();

    // ===== 背景星空 =====
    private float[] skyX, skyY, skySize, skyPhase;
    private int[] skyKind;
    private int skyCount = 0;

    // ===== 搜索 =====
    private EditText searchEt;
    private String query = "";
    private final HashSet<String> matchPkgs = new HashSet<>();
    private int queryElemMatch = -1;
    private long queryPulseT0 = 0;
    private final HashMap<String, PyInfo> pyCache = new HashMap<>();

    // ===== 唤名键盘态：星图切换为紧凑星阵，避免与键盘/唤名框重叠 =====
    private boolean imeOpen = false;
    private int[] imeApps = new int[0];        // 下标指向 elemApps[activeElem]
    private float[][] imePts = new float[0][]; // 归一化坐标（映射到 starTop..starBottom）
    private float imeScale = 1f;

    // 键盘态星阵「跳位」动效
    private boolean layoutInit = false;
    private boolean lastGridMode = false;
    private int lastGridElem = -1;
    private String lastGridKey = "";
    private HashMap<String, float[]> pendingFrom = null;
    private HashMap<String, float[]> imeAnimFrom = null;
    private long imeMoveT0 = 0;
    private int imeMoveDur = 430;
    private boolean imeMoving = false;
    private int imeMoveCount = 0;

    // ===== 换相过渡 =====
    private boolean switching = false;
    private long switchT0 = 0, switchDur = 600;
    private int prevElem = -1;
    private int switchKind = SWITCH_NONE;
    private ArrayList<MainActivity.AppInfo> prevApps = new ArrayList<>();
    private float[][] prevPos = new float[0][];
    private float prevScale = 1f;
    private final HashSet<String> landedPkgs = new HashSet<>();
    private long landedT0 = 0;

    // ===== 触控 =====
    private int touchMode = TOUCH_NONE;
    private float downX, downY;
    private int downButton = -1, downSigil = -1;
    private MainActivity.AppInfo touchApp = null;
    private MainActivity.AppInfo dragApp = null, tapApp = null;
    /** 拖动时随手指一起走的聚合星组（缔约态 = 全部已缔约星；普通态 = 被拖的那一颗） */
    private final ArrayList<MainActivity.AppInfo> dragBundle = new ArrayList<>();
    private float dragX, dragY, dragOriginX, dragOriginY;
    private int dragTarget = -1;
    private boolean dragMoved = false;
    private long tapT0 = 0;

    // ===== 缔约 =====
    private boolean pactMode = false;
    private final LinkedHashSet<String> pactPkgs = new LinkedHashSet<>();

    // ===== 动画循环 =====
    private boolean animLoopOn = false;
    private String footerCount = "";

    private final Runnable animTick = new Runnable() {
        @Override
        public void run() {
            animLoopOn = false;
            invalidate();
            if (hasMotion()) ensureAnim();
        }
    };

    private final Runnable longPressRun = new Runnable() {
        @Override
        public void run() {
            if (touchMode == TOUCH_STAR && touchApp != null) {
                beginDrag(touchApp, downX, downY);
            }
        }
    };

    /** 开始拖动：缔约态下把所有已缔约星聚合成一束跟着手指走（dragApp 为被按住的排头星） */
    private void beginDrag(MainActivity.AppInfo a, float x, float y) {
        touchMode = TOUCH_DRAG;
        dragApp = a;
        dragMoved = false;
        dragTarget = -1;
        dragBundle.clear();
        if (pactMode) {
            if (a != null && a.pkg != null && !pactPkgs.contains(a.pkg)) pactPkgs.add(a.pkg);
            for (MainActivity.AppInfo s : pactApps()) dragBundle.add(s);
        }
        if (dragBundle.isEmpty() && a != null) dragBundle.add(a);
        // 排头星放到首位
        if (a != null && dragBundle.size() > 1) {
            int pi = -1;
            for (int i = 0; i < dragBundle.size(); i++) if (dragBundle.get(i) == a) { pi = i; break; }
            if (pi > 0) {
                dragBundle.remove(pi);
                dragBundle.add(0, a);
            }
        }
        float[] p = findPos(a);
        if (p != null) {
            dragOriginX = p[0];
            dragOriginY = p[1];
        } else {
            dragOriginX = x;
            dragOriginY = y;
        }
        dragX = x;
        dragY = y;
        performHaptic();
        invalidate();
        ensureAnim();
    }

    private final Runnable launchRun = new Runnable() {
        @Override
        public void run() {
            if (paneVisible && tapApp != null) host.onLaunch(tapApp);
        }
    };

    private final Runnable showImeRun = new Runnable() {
        @Override
        public void run() {
            if (!searchEt.hasFocus() || pactMode) return;
            InputMethodManager imm = (InputMethodManager) getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) imm.showSoftInput(searchEt, InputMethodManager.SHOW_IMPLICIT);
        }
    };

    private static final class PyInfo {
        final String py, initials;
        PyInfo(String py, String initials) { this.py = py; this.initials = initials; }
    }

    public RonovaConstellationView(Context context, Host host) {
        super(context);
        this.host = host;
        this.density = context.getResources().getDisplayMetrics().density;
        for (int i = 0; i < 7; i++) elemApps[i] = new ArrayList<>();
        setWillNotDraw(false);
        setClipChildren(false);
        setClickable(true);
        ColorMatrix cm = new ColorMatrix();
        cm.setSaturation(0f);
        grayFilter = new ColorMatrixColorFilter(cm);
        activeElem = Settings.ronovaLastElem(context);
        if (activeElem < 0 || activeElem > 6) activeElem = 4;

        plaqueLineL.setStyle(Paint.Style.STROKE);
        plaqueLineR.setStyle(Paint.Style.STROKE);

        searchEt = new EditText(context);
        searchEt.setBackground(null);
        searchEt.setSingleLine(true);
        searchEt.setTextColor(0xFFF5ECE4);
        searchEt.setHintTextColor(0x8CEADFD8);
        searchEt.setHint("唤名 — 应用名 · 拼音 · 元素");
        searchEt.setPadding(0, 0, 0, 0);
        searchEt.setIncludeFontPadding(false);
        searchEt.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        searchEt.setImeOptions(EditorInfo.IME_ACTION_SEARCH | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        searchEt.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        searchEt.setFocusable(true);
        searchEt.setFocusableInTouchMode(true);
        searchEt.setOnFocusChangeListener((v, hasFocus) -> invalidate());   // 聚焦时底线高亮
        searchEt.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override public void afterTextChanged(Editable s) {
                applyQuery(s == null ? "" : s.toString(), true);
            }
        });
        addView(searchEt, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
    }

    // ================= 对外接口 =================

    public void setSystemInsets(int top, int bottom, int ime) {
        if (top == sysTop && bottom == sysBottom && ime == sysIme) return;
        if (layoutInit) {
            // 几何变更前先抓住旧版绝对坐标，供键盘弹出时星点跳位动效使用
            HashMap<String, float[]> snap = new HashMap<>();
            snapshotAbsPositions(snap);
            pendingFrom = snap;
        }
        sysTop = top;
        sysBottom = bottom;
        sysIme = ime;
        computeMetrics();
        rebuildImeLayout();
        requestLayout();
        invalidate();
    }

    /** 背景壁纸在视图身后时打开：星图不再盖掉壁纸，只罩暗纱保证文字可读 */
    public void setBackdropBehind(boolean on) {
        if (backdropBehind == on) return;
        backdropBehind = on;
        invalidate();
    }

    public void onPaneShown() {
        paneVisible = true;
        resetTransient();
        if (searchEt.length() > 0) searchEt.setText("");
        refreshData();
        invalidate();
    }

    public void onPaneHidden() {
        paneVisible = false;
        resetTransient();
        hideKeyboard();
        searchEt.clearFocus();
    }

    public void refreshData() {
        List<MainActivity.AppInfo> all = host.allApps();
        for (int e = 0; e < 7; e++) elemApps[e].clear();
        totalApps = 0;
        HashSet<String> exist = new HashSet<>();
        if (all != null) {
            for (MainActivity.AppInfo a : all) {
                if (a == null || a.pkg == null) continue;
                int e = host.elementOf(a);
                if (e < 0 || e > 6) e = 2; // 未分类默认归岩相
                elemApps[e].add(a);
                exist.add(a.pkg);
                totalApps++;
            }
        }
        Collator col = Collator.getInstance(Locale.CHINA);
        for (int e = 0; e < 7; e++) {
            ArrayList<MainActivity.AppInfo> sorted = new ArrayList<>();
            HashSet<String> used = new HashSet<>();
            for (String key : CURATED[e]) {
                String kl = key.toLowerCase(Locale.ROOT);
                for (MainActivity.AppInfo a : elemApps[e]) {
                    if (!used.contains(a.pkg) && a.label != null && a.label.equalsIgnoreCase(key)) {
                        sorted.add(a);
                        used.add(a.pkg);
                    }
                }
                for (MainActivity.AppInfo a : elemApps[e]) {
                    if (used.contains(a.pkg)) continue;
                    String lab = a.label == null ? "" : a.label.toLowerCase(Locale.ROOT);
                    String pkg = a.pkg.toLowerCase(Locale.ROOT);
                    if (lab.contains(kl) || pkg.contains(kl)) {
                        sorted.add(a);
                        used.add(a.pkg);
                    }
                }
            }
            ArrayList<MainActivity.AppInfo> rest = new ArrayList<>();
            for (MainActivity.AppInfo a : elemApps[e]) if (!used.contains(a.pkg)) rest.add(a);
            java.util.Collections.sort(rest, (x, y) -> col.compare(x.label == null ? "" : x.label, y.label == null ? "" : y.label));
            sorted.addAll(rest);
            elemApps[e].clear();
            elemApps[e].addAll(sorted);
            ensurePositions(e);
        }
        if (!pactPkgs.isEmpty()) pactPkgs.retainAll(exist);
        rebuildFooterCount();
        applyQuery(query, false);
        rebuildImeLayout();
        invalidate();
    }

    /** 是否消费了返回键（缔约中 / 拖拽中 / 搜索有内容） */
    public boolean handleBack() {
        if (touchMode == TOUCH_DRAG) {
            cancelLongPressRun();
            resetTouch();
            dragApp = null;
            invalidate();
            return true;
        }
        if (pactMode) {
            exitPact();
            return true;
        }
        if (searchEt.hasFocus() || !query.isEmpty() || searchEt.length() > 0) {
            if (searchEt.length() > 0) searchEt.setText("");
            searchEt.clearFocus();
            hideKeyboard();
            return true;
        }
        return false;
    }

    // ================= 生命周期 / 测量 =================

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        width = w;
        height = h;
        computeMetrics();
        rebuildElementShaders();
        requestLayout();
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        removeCallbacks(animTick);
        ui.removeCallbacksAndMessages(null);
        animLoopOn = false;
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int w = MeasureSpec.getSize(widthMeasureSpec);
        int h = MeasureSpec.getSize(heightMeasureSpec);
        if (searchEt != null) {
            searchEt.measure(MeasureSpec.makeMeasureSpec(Math.max(0, w), MeasureSpec.AT_MOST),
                    MeasureSpec.makeMeasureSpec(Math.max(0, h), MeasureSpec.AT_MOST));
        }
        setMeasuredDimension(w, h);
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        if (searchEt == null || width <= 0) return;
        int sl = (int) (searchRect.left + U(26));
        int sr = (int) (searchRect.right - (searchWide ? U(44) : U(6)));
        int st = (int) (searchRect.top + U(4));
        int sb = (int) (searchRect.bottom - U(7));
        if (sr < sl) sr = sl;
        if (sb < st) sb = st;
        searchEt.layout(sl, st, sr, sb);
    }

    private float U(float v) {
        return v * u;
    }

    private static int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | ((alpha & 0xFF) << 24);
    }

    private static float clampF(float v, float lo, float hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    private static float dist(float x1, float y1, float x2, float y2) {
        float dx = x1 - x2, dy = y1 - y2;
        return (float) Math.sqrt(dx * dx + dy * dy);
    }

    private void computeMetrics() {
        if (width <= 0 || height <= 0) return;
        float wDp = width / density;
        k = Math.max(0.78f, Math.min(1.12f, wDp / 800f));
        u = density * k;
        float cw = width * 0.5f;
        // 通用比例适配：同一套绘制按逻辑宽度分三档 + 按逻辑高度加一档「矮屏」
        //   宽屏（≥560u 且高≥800u，多数平板 / 大折竖持）：维持设计稿尺寸
        //   中窄（450~560u，360~412dp 手机）：顶栏 / 铭牌 / 元素印收紧一档
        //   超窄（<450u，320dp 华为 / 小折外屏）：再收紧一档，底部提示改两行、页脚中段按需省略
        //   矮屏（hU<800u，折叠屏展开横持 / 三折全展开 / 短屏）：宽度再大也按紧凑档排，把高度让给星域
        float wU = width / u, hU = height / u;
        compact = wU < 560f;
        shortH = hU < 800f;
        tight = compact || shortH;
        pad = Math.min(U(44), width * 0.085f);
        if (!tight) {
            titleU = 34f; subU = 10.5f; setU = 16f; backU = 46f; titleGapU = 20f; plaqueU = 40f;
        } else if (wU >= 450f) {
            titleU = 29f; subU = 9.8f; setU = 14.5f; backU = 32f; titleGapU = 14f; plaqueU = 36f;
        } else {
            titleU = 25f; subU = 8.8f; setU = 13.5f; backU = 30f; titleGapU = 12f; plaqueU = 34f;
        }

        headerTop = sysTop + U(tight ? 26f : 36f);
        titleBase = headerTop + U(titleU * 0.97f);
        subBase = titleBase + U(subU * 2.19f);
        backRect.set(pad, titleBase - U(backU) * 0.5f, pad + U(backU), titleBase + U(backU) * 0.5f);
        ruleY = subBase + U(tight ? 24f : 30f);
        titleX = pad + U(backU + titleGapU);

        setText(pt, 0xFFE8B44A, U(setU), SERIF, 0);
        settingsTextW = spacedWidth("设置", pt, U(setU) * 0.24f);
        settingsTextX = width - pad - settingsTextW;
        setBase = headerTop + U(setU * 1.5625f);
        settingsRect.set(settingsTextX - U(setU * 1.6f), headerTop - U(4), width - pad + U(18), headerTop + U(48));

        // 唤名框：紧挨「命之座」右侧、设置左侧；无框下划线式，和标题 / 设置同属一套顶栏金线语言
        setText(pt, 0xFFEFE4DC, U(titleU), SERIF, 0);
        float titleW = spacedWidth("命之座", pt, U(titleU) * 0.16f);
        setText(pt, 0xFFE8B44A, U(subU), SANS, 0);
        float subW = spacedWidth("全部应用", pt, U(subU) * 0.30f) + U(subU * 1.24f) + spacedWidth("七元素星图", pt, U(subU) * 0.30f);
        float headRight = titleX + Math.max(titleW, subW);
        float srLeft = headRight + U(tight ? 10f : 18f);
        float srRight = settingsTextX - U(tight ? 16f : 24f);
        if (srRight < srLeft + U(96)) srRight = Math.min(width - pad + U(10), srLeft + U(96));
        float srTop = tight ? headerTop + U(4) : headerTop + U(2);
        float srBottom = tight ? subBase + U(2) : headerTop + U(48);
        searchRect.set(srLeft, srTop, srRight, srBottom);
        searchH = srBottom - srTop;
        searchWide = (srRight - srLeft) >= U(240);
        searchMed = (srRight - srLeft) >= U(150);
        searchUnderShader = new LinearGradient(srLeft, 0, srRight, 0,
                new int[]{withAlpha(0xFFE8B44A, 0x00), withAlpha(0xFFE8B44A, 0x70), withAlpha(0xFFE8B44A, 0x2A)},
                new float[]{0f, 0.24f, 1f}, Shader.TileMode.CLAMP);
        searchUnderFocusShader = new LinearGradient(srLeft, 0, srRight, 0,
                new int[]{withAlpha(0xFFEBC06A, 0x33), withAlpha(0xFFF6CB7A, 0xF0), withAlpha(0xFFE8B44A, 0x59)},
                new float[]{0f, 0.28f, 1f}, Shader.TileMode.CLAMP);
        searchUnderGlow = new LinearGradient(srLeft, 0, srRight, 0,
                new int[]{withAlpha(0xFFF2C469, 0x00), withAlpha(0xFFF2C469, 0x4D), withAlpha(0xFFF2C469, 0x00)},
                new float[]{0.08f, 0.30f, 0.86f}, Shader.TileMode.CLAMP);
        if (searchEt != null) {
            searchEt.setHint(searchWide ? "唤名 — 应用名 · 拼音 · 元素" : (searchMed ? "唤名 · 应用" : "唤名"));
            searchEt.setTextSize(TypedValue.COMPLEX_UNIT_PX, U(searchMed ? 13.5f : 12f));
        }

        plaqueTop = ruleY + U(tight ? 8f : 14f);
        plaqueEnBaseline = plaqueTop + U(tight ? 9f : 11f);
        plaqueBaseline = plaqueTop + U(tight ? 50f : 63f);
        plaqueHalfW = plaqueTotalWidth() * 0.5f;

        // 键盘弹出时：底部分类印/提示/页脚不动（被键盘盖住），星域直接铺到键盘上沿；唤名框在顶栏不受影响
        imeOpen = sysIme > sysBottom + (int) Math.max(U(80), 1f);
        float bSafe = sysBottom;
        // 去掉底部操作提示条，把分类印整体下移；空出的高度全部让给星域
        // 缔约模式底部有缔约栏，保留更大的底部让位，避免元素印与缔约栏叠压
        switchTop = height - bSafe - U(pactMode ? 176 : 136);
        footerBaseline = height - bSafe - U(32);

        // 元素印：窄屏按可用宽度等比缩小，相邻菱形不叠压
        sigilScale = clampF((width - pad * 0.95f * 2) / U(368f), 0.66f, 1f);
        sigilIdleSize = U(44) * sigilScale;
        sigilActiveSize = U(64) * sigilScale;
        float swGap = Math.min(U(66), (width - pad * 0.95f * 2 - sigilIdleSize) / 6f);
        // 按 SIGIL_ORDER 摆放：火 水 风 雷 草 冰 岩（从左到右）
        for (int pos = 0; pos < 7; pos++) sigilCx[SIGIL_ORDER[pos]] = cw + (pos - 3) * swGap;
        sigilCenterY = switchTop + U(47);
        watermarkSize = U(shortH ? 260f : (tight ? 330f : 400f));

        // 缔约栏：贴底（页脚 / 提示区位置），不再占用星域上方
        pactH = U(56);
        float pactW = Math.min(width - pad * 1.1f, U(660));
        float pactBottom = height - bSafe - U(12);
        float pactTop = pactBottom - pactH;
        pactRect.set(cw - pactW * 0.5f, pactTop, cw + pactW * 0.5f, pactBottom);

        float pcy = (pactRect.top + pactRect.bottom) * 0.5f;
        float bh = U(36);
        float addW = U(88), unW = U(60), caW = U(50);
        float ax = pactRect.left + U(122);
        pactAddRect.set(ax, pcy - bh * 0.5f, ax + addW, pcy + bh * 0.5f);
        float ux = pactAddRect.right + U(10);
        pactUninstallRect.set(ux, pcy - bh * 0.5f, ux + unW, pcy + bh * 0.5f);
        pactCancelRect.set(pactRect.right - U(12) - caW, pcy - bh * 0.5f, pactRect.right - U(12), pcy + bh * 0.5f);
        pactAddShader = new LinearGradient(pactAddRect.left, 0, pactAddRect.right, 0, 0xFFF2C469, 0xFFD89B36, Shader.TileMode.CLAMP);

        starLeft = Math.max(pad * 0.58f, cw - U(360));
        starRight = width - starLeft;
        starTop = plaqueTop + U(shortH ? 82f : (tight ? 92f : 114f));
        starBottom = imeOpen
                ? Math.max(starTop + U(140), height - sysIme - U(14))
                : Math.max(starTop + U(140), switchTop - U(52));
        centerY = (starTop + starBottom) * 0.5f;
        // 背景水印 / 元素辉光固定按「无键盘」星域居中：唤起键盘时背景元素图标不能向上移动
        float starBottomRest = Math.max(starTop + U(140), switchTop - U(52));
        bgCenterY = (starTop + starBottomRest) * 0.5f;

        ruleShader = new LinearGradient(pad, 0, width - pad, 0,
                new int[]{withAlpha(0xFFC8102E, 0x9E), withAlpha(0xFFE8B44A, 0x4D), withAlpha(0xFFE8B44A, 0x0D)},
                new float[]{0f, 0.42f, 1f}, Shader.TileMode.CLAMP);
        settingsUnderShader = new LinearGradient(settingsTextX, 0, settingsTextX + settingsTextW, 0,
                withAlpha(0xFFE8B44A, 0x00), withAlpha(0xFFE8B44A, 0xC8), Shader.TileMode.CLAMP);

        bgGradPaint.setShader(new LinearGradient(0, 0, 0, height,
                new int[]{0xFF08030A, 0xFF040307, 0xFF070308}, new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
        bgRedTopPaint.setShader(new RadialGradient(width * 0.86f, height * 0.10f, Math.max(width * 0.72f, 1f),
                new int[]{0x40C8102E, 0x00C8102E}, null, Shader.TileMode.CLAMP));
        bgRedBotPaint.setShader(new RadialGradient(width * 0.10f, height * 0.92f, Math.max(width * 0.66f, 1f),
                new int[]{0x33C8102E, 0x00C8102E}, null, Shader.TileMode.CLAMP));
        bgVignettePaint.setShader(new RadialGradient(cw, height * 0.46f, Math.max(width, height) * 0.70f,
                new int[]{0x00000000, 0x8C000000, 0xB8000000}, new float[]{0f, 0.62f, 1f}, Shader.TileMode.CLAMP));
        // 壁纸模式：只罩半透明暗纱（上下压得更深，保证顶栏 / 底栏文字可读，中段留给壁纸）
        bgWallScrimPaint.setShader(new LinearGradient(0, 0, 0, height,
                new int[]{0xF2050408, 0xB8050408, 0x7A050408, 0x80050408, 0xE6050408},
                new float[]{0f, 0.15f, 0.32f, 0.72f, 1f}, Shader.TileMode.CLAMP));
        // 顶部一体暗带：从状态栏一路渐隐到分隔线，让状态栏图标与顶栏像同一块帘幕
        float bandBottom = ruleY + U(18);
        headerBandPaint.setShader(new LinearGradient(0, 0, 0, bandBottom,
                new int[]{0xFF040307, 0xE6040307, 0x99040307, 0x00040307},
                new float[]{0f, 0.42f, 0.74f, 1f}, Shader.TileMode.CLAMP));

        float glowR = Math.max(U(40), 1f);
        for (int i = 0; i < 7; i++) {
            glowShaders[i] = new RadialGradient(0, 0, glowR,
                    new int[]{withAlpha(COLORS[i], 140), withAlpha(COLORS[i], 0)}, null, Shader.TileMode.CLAMP);
            sigilGlowShaders[i] = new RadialGradient(0, 0, Math.max(U(46), 1f),
                    new int[]{withAlpha(COLORS[i], 150), withAlpha(COLORS[i], 0)}, null, Shader.TileMode.CLAMP);
        }
        goldGlowShader = new RadialGradient(0, 0, Math.max(U(44), 1f),
                new int[]{withAlpha(0xFFF2C469, 156), withAlpha(0xFFF2C469, 0)}, null, Shader.TileMode.CLAMP);
        pactDash = new DashPathEffect(new float[]{Math.max(U(1f), 1f), Math.max(U(6f), 2f)}, 0);
        targetDash = new DashPathEffect(new float[]{Math.max(U(4f), 2f), Math.max(U(4f), 2f)}, 0);
        ghostDash = new DashPathEffect(new float[]{Math.max(U(4f), 2f), Math.max(U(4f), 2f)}, 0);

        plaqueLineL.setStrokeWidth(Math.max(U(1f), 1f));
        plaqueLineR.setStrokeWidth(Math.max(U(1f), 1f));

        ptN.setTypeface(SANS);
        ptN.setShadowLayer(Math.max(1.5f, U(2.6f)), 0, Math.max(0.5f, U(1.2f)), 0xE6000000);

        if (searchEt != null) {
            searchEt.setLetterSpacing(0.05f);
        }
        buildSky();
    }

    private void buildSky() {
        Random rnd = new Random(0x5741524CL);
        int n = 190 + 7 + 4;
        if (skyX == null || skyX.length < n) {
            skyX = new float[n];
            skyY = new float[n];
            skySize = new float[n];
            skyPhase = new float[n];
            skyKind = new int[n];
        }
        skyCount = n;
        int idx = 0;
        for (int i = 0; i < 190; i++, idx++) {
            skyX[idx] = rnd.nextFloat();
            skyY[idx] = rnd.nextFloat();
            skyKind[idx] = rnd.nextFloat() < 0.72f ? 0 : 1;
            skySize[idx] = U(0.9f + rnd.nextFloat() * 1.4f);
            skyPhase[idx] = rnd.nextFloat() * 6.2832f;
        }
        float[] big = {0.12f, 0.17f, 0.82f, 0.13f, 0.90f, 0.40f, 0.10f, 0.55f, 0.24f, 0.80f, 0.74f, 0.86f, 0.52f, 0.07f};
        for (int i = 0; i < 7; i++, idx++) {
            skyX[idx] = big[i * 2];
            skyY[idx] = big[i * 2 + 1];
            skyKind[idx] = 2;
            skySize[idx] = U(2.6f);
            skyPhase[idx] = i * 0.9f;
        }
        float[] sp = {0.18f, 0.29f, 0.86f, 0.30f, 0.14f, 0.70f, 0.84f, 0.64f};
        for (int i = 0; i < 4; i++, idx++) {
            skyX[idx] = sp[i * 2];
            skyY[idx] = sp[i * 2 + 1];
            skyKind[idx] = 3;
            skySize[idx] = U(6f);
            skyPhase[idx] = i * 1.3f;
        }
    }

    private void rebuildElementShaders() {
        if (width <= 0 || u <= 0) return;
        int c = COLORS[activeElem];
        bgElemGlowPaint.setShader(new RadialGradient(width * 0.5f, bgCenterY, Math.max(width * 0.56f, U(300)),
                new int[]{withAlpha(c, 0x2B), withAlpha(c, 0x00)}, null, Shader.TileMode.CLAMP));

        float ly = plaqueBaseline - U(14);
        float lx1 = width * 0.5f - plaqueHalfW - U(16);
        float lx0 = lx1 - U(70);
        plaqueLineL.setShader(new LinearGradient(lx0, 0, lx1, 0,
                withAlpha(0xFFE8B44A, 0x00), withAlpha(0xFFE8B44A, 0x80), Shader.TileMode.CLAMP));
        float rx0 = width * 0.5f + plaqueHalfW + U(16);
        float rx1 = rx0 + U(70);
        plaqueLineR.setShader(new LinearGradient(rx0, 0, rx1, 0,
                withAlpha(0xFFE8B44A, 0x80), withAlpha(0xFFE8B44A, 0x00), Shader.TileMode.CLAMP));
        plaqueLineL.setAlpha(255);
        plaqueLineR.setAlpha(255);
    }

    private void ensurePositions(int e) {
        int n = elemApps[e].size();
        float wU = Math.max(1f, (starRight - starLeft) / u);
        float hU = Math.max(1f, (starBottom - starTop) / u);
        if (posNorm[e] != null && posCount[e] == n && Math.abs(posWU[e] - wU) < 0.8f && Math.abs(posHU[e] - hU) < 0.8f) return;
        posCount[e] = n;
        posWU[e] = wU;
        posHU[e] = hU;
        // 空元素（掉到这个元素下的应用为 0，或还没分配应用）：不排星点。
        // 必须在 presetFits 之前返回——手机窄星域放不下预置星座模板时 presetFits 会返回 false，
        // 旧代码随即把 n=0 交给 layoutAdaptive，cells=cols*rows=0，在 `% cells` 处除零崩溃。
        if (n <= 0) {
            posNorm[e] = new float[0][2];
            elemScale[e] = 1f;
            elemLabelCap[e] = 0;
            return;
        }
        if (n <= SLOT_NORM[e].length && presetFits(e, wU, hU)) {
            posNorm[e] = SLOT_NORM[e];
            elemScale[e] = 1f;
            elemLabelCap[e] = 0;
            return;
        }
        layoutAdaptive(e, n, wU, hU);
    }

    /**
     * 预置星座在当前星域里是否还「摆得下」：窄长手机 / 矮屏把星域压扁后，
     * 预置点之间的间距会小于图标宽 + 间距或星名压到邻星，此时改走自适应星阵保证不重叠。
     */
    private boolean presetFits(int e, float wU, float hU) {
        float[][] p = SLOT_NORM[e];
        float minGap = compact ? 86f : 74f;      // 图标宽 52u + 间距 22u（手机紧凑档星名更大，再多留一点）
        float nameGap = compact ? 78f : 62f;
        for (int i = 0; i < p.length; i++) {
            for (int j = i + 1; j < p.length; j++) {
                float dx = (p[i][0] - p[j][0]) * wU;
                float dy = (p[i][1] - p[j][1]) * hU;
                if ((float) Math.sqrt(dx * dx + dy * dy) < minGap) return false;
                // 同一水平带内两颗星：横向至少隔开星名宽度，避免星名压到邻星图标
                if (Math.abs(dy) < 30f && Math.abs(dx) < nameGap) return false;
            }
        }
        return true;
    }

    private static int gcdInt(int a, int b) {
        while (b != 0) { int t = a % b; a = b; b = t; }
        return a;
    }

    /**
     * 应用多的分类：自适应「无序星阵」——按星域宽高比自动定行列、散列填充 + 抖动，
     * 并保证相邻星点中心距 ≥ 图标宽 + 间距、行距 ≥ 图标 + 星名高度（不相互覆盖、星名不压字）。
     * 结果按当前星域归一化，屏宽 / 键盘态变化时重排。
     */
    private void layoutAdaptive(int e, int n, float wU, float hU) {
        if (n <= 0) {
            posNorm[e] = new float[0][2];
            elemScale[e] = 1f;
            elemLabelCap[e] = 0;
            return;
        }
        float gap = 4f;
        int cols = (int) Math.ceil(Math.sqrt((double) n * wU / Math.max(1f, hU)));
        cols = Math.max(1, Math.min(n, cols));
        int rows = (n + cols - 1) / cols;
        float cellW = wU / cols, cellH = hU / rows;
        float s = Math.min(1f, Math.min(cellW / 78f, cellH / 80f));
        s = clampF(s, 0.5f, 1f);
        int cells = cols * rows;
        int step = 1;
        int base = Math.max(1, Math.round(cells * 0.382f));
        for (int cand = base; cand < base + cells; cand++) {
            if (gcdInt(cand, cells) == 1) { step = cand % cells; break; }
        }
        if (step < 1) step = 1;
        int offset = Math.abs((e * 7919 + n * 131 + 17) % cells);
        Random rnd = new Random(0x570A7E00L + e * 1009L + n * 31L);
        float iconW = 52f * s;
        float jx = 0.34f * Math.max(0f, cellW - (iconW + 10f * s) - gap);
        float jy = 0.34f * Math.max(0f, cellH - 71f * s - gap);
        float minDist = Math.max(1f, cellW - 2f * jx);
        float charU = compact ? 12.5f : 10f;
        int cap = (int) Math.floor((minDist - gap) / (charU * s));
        cap = Math.max(3, Math.min(9, cap));
        float[][] out = new float[n][2];
        for (int k = 0; k < n; k++) {
            int ci = (int) (((long) k * step + offset) % cells);
            int r = ci / cols, cIdx = ci % cols;
            float cx = (cIdx + 0.5f) * cellW + (rnd.nextFloat() * 2f - 1f) * jx;
            float cy = (r + 0.5f) * cellH + (rnd.nextFloat() * 2f - 1f) * jy;
            cx = clampF(cx, 26f * s + 2f, wU - 26f * s - 2f);
            cy = clampF(cy, 30f * s, hU - 46f * s);
            out[k][0] = clampF(cx / wU, 0f, 1f);
            out[k][1] = clampF(cy / hU, 0f, 1f);
        }
        posNorm[e] = out;
        elemScale[e] = s;
        elemLabelCap[e] = cap >= 9 ? 0 : cap;
    }

    private float posX(float nx) {
        return starLeft + nx * (starRight - starLeft);
    }

    private float posY(float ny) {
        return starTop + ny * (starBottom - starTop);
    }

    /** 唤名键盘态且非缔约：星点改用紧凑星阵布局 */
    private boolean gridActive() {
        return imeOpen && !pactMode;
    }

    /** 键盘弹出时重排星点：唤名有结果只列命中星，否则列当前元素全部星；自适应列数/行高，居中铺在星域内 */
    /** 抓取当前星点绝对坐标（星图态或星阵态），供跳位动效取起点 */
    private void snapshotAbsPositions(HashMap<String, float[]> out) {
        out.clear();
        ArrayList<MainActivity.AppInfo> apps = elemApps[activeElem];
        if (gridActive()) {
            int cnt = Math.min(imeApps.length, imePts.length);
            for (int k = 0; k < cnt; k++) {
                int ai = imeApps[k];
                if (ai < 0 || ai >= apps.size()) continue;
                MainActivity.AppInfo a = apps.get(ai);
                if (a == null || a.pkg == null) continue;
                out.put(a.pkg, new float[]{posX(imePts[k][0]), posY(imePts[k][1])});
            }
        } else {
            float[][] pos = posNorm[activeElem];
            if (pos == null) return;
            int n = Math.min(apps.size(), pos.length);
            for (int i = 0; i < n; i++) {
                MainActivity.AppInfo a = apps.get(i);
                if (a == null || a.pkg == null) continue;
                out.put(a.pkg, new float[]{posX(pos[i][0]), posY(pos[i][1])});
            }
        }
    }

    private static float easeOutBack(float f) {
        float c1 = 1.70158f, c3 = c1 + 1f;
        float x = f - 1f;
        return 1f + c3 * x * x * x + c1 * x * x;
    }

    private void rebuildImeLayout() {
        boolean newMode = gridActive();
        int[] newApps = new int[0];
        float[][] newPts = new float[0][];
        float newScale = 1f;
        ArrayList<MainActivity.AppInfo> apps = elemApps[activeElem];
        StringBuilder keySb = new StringBuilder();
        keySb.append(newMode ? 'G' : 'N').append('|').append(activeElem).append('|');
        int n0 = apps.size();
        boolean hasQuery = !query.isEmpty();
        boolean elemOnly = hasQuery && queryElemMatch >= 0 && matchPkgs.isEmpty();
        boolean filter = hasQuery && !elemOnly;
        if (newMode) {
            int[] idx = new int[n0];
            int n = 0;
            for (int i = 0; i < n0; i++) {
                MainActivity.AppInfo a = apps.get(i);
                if (a == null) continue;
                if (filter && !matchPkgs.contains(a.pkg)) continue;
                idx[n++] = i;
            }
            if (n > 0) {
                float gl = pad * 0.72f, gr = width - pad * 0.72f;
                float gt = starTop + U(6), gb = starBottom - U(2);
                float W = Math.max(1f, gr - gl), H = Math.max(1f, gb - gt);
                int cols = Math.max(1, (int) Math.ceil(Math.sqrt((double) n * W / H)));
                cols = Math.min(cols, n);
                int rows = (n + cols - 1) / cols;
                float cellW = W / cols, cellH = H / rows;
                float sc = (float) Math.min(Math.min(cellW / U(60), cellH / U(88)), 1.08);
                if (sc < 0.5f) sc = 0.5f;
                newScale = Math.min(1f, sc);
                newApps = new int[n];
                newPts = new float[n][2];
                float spanX = Math.max(1f, starRight - starLeft);
                float spanY = Math.max(1f, starBottom - starTop);
                int k = 0;
                for (int r = 0; r < rows; r++) {
                    int rowStart = r * cols;
                    int cnt = Math.min(cols, n - rowStart);
                    float cy = gt + cellH * (r + 0.5f);
                    float x0 = width * 0.5f - cnt * cellW * 0.5f + cellW * 0.5f;
                    for (int cIdx = 0; cIdx < cnt; cIdx++) {
                        float cx = x0 + cIdx * cellW;
                        int ai = idx[rowStart + cIdx];
                        newApps[k] = ai;
                        newPts[k][0] = clampF((cx - starLeft) / spanX, 0f, 1f);
                        newPts[k][1] = clampF((cy - starTop) / spanY, 0f, 1f);
                        k++;
                    }
                }
                for (int i = 0; i < n; i++) keySb.append(apps.get(idx[i]).pkg).append(',');
            } else {
                keySb.append("empty");
            }
        } else {
            keySb.append('x');
        }
        String newKey = keySb.toString();
        boolean layoutChanged = newMode && (lastGridElem != activeElem || !newKey.equals(lastGridKey));
        if (layoutInit && layoutChanged) {
            // 起点：几何变更（键盘弹出/收起）用 setSystemInsets 之前抓的快照；同一几何内（输入唤名筛选）此刻抓旧星阵
            HashMap<String, float[]> from;
            if (lastGridElem != activeElem || !lastGridMode) {
                // 星图态→星阵态：用几何变更前抓的绝对坐标快照；没有则当新星弹入
                from = pendingFrom;
                if (from == null) from = new HashMap<>();
            } else {
                from = new HashMap<>();
                snapshotAbsPositions(from);
            }
            pendingFrom = null;
            imeAnimFrom = from;
            imeMoveT0 = SystemClock.uptimeMillis();
            imeMoveDur = 430;
            imeMoveCount = newApps.length;
            imeMoving = newApps.length > 0;
            if (imeMoving) ensureAnim();
        } else if (pendingFrom != null) {
            pendingFrom = null;
        }
        imeApps = newApps;
        imePts = newPts;
        imeScale = newScale;
        lastGridMode = newMode;
        lastGridElem = activeElem;
        lastGridKey = newKey;
        layoutInit = true;
    }

    private void rebuildFooterCount() {
        footerCount = "已列 " + elemApps[activeElem].size() + " 星 / " + totalApps;
    }

    // ================= 绘制辅助 =================

    private void setFill(Paint p, int color) {
        p.setShader(null);
        p.setStyle(Paint.Style.FILL);
        p.setPathEffect(null);
        p.setStrokeCap(Paint.Cap.BUTT);
        p.setStrokeJoin(Paint.Join.MITER);
        p.setColor(color);
        p.setAlpha(Color.alpha(color));
    }

    private void setStroke(Paint p, int color, float w) {
        p.setShader(null);
        p.setStyle(Paint.Style.STROKE);
        p.setPathEffect(null);
        p.setColor(color);
        p.setAlpha(Color.alpha(color));
        p.setStrokeWidth(Math.max(w, 0.6f));
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeJoin(Paint.Join.ROUND);
    }

    private void setText(Paint p, int color, float sizePx, Typeface tf, float shadowPx) {
        p.setShader(null);
        p.setStyle(Paint.Style.FILL);
        p.setPathEffect(null);
        p.setColor(color);
        p.setAlpha(Color.alpha(color));
        p.setTextSize(Math.max(sizePx, 1f));
        p.setTypeface(tf);
        p.setTextAlign(Paint.Align.LEFT);
        if (shadowPx > 0) p.setShadowLayer(shadowPx, 0, 0, 0x55E8B44A);
        else p.clearShadowLayer();
    }

    /** 星名文字：保留 ptN 上预置的黑色投影，不清掉 shadowLayer */
    private void setNameText(Paint p, int color, float sizePx, Typeface tf) {
        p.setShader(null);
        p.setStyle(Paint.Style.FILL);
        p.setPathEffect(null);
        p.setColor(color);
        p.setAlpha(Color.alpha(color));
        p.setTextSize(Math.max(sizePx, 1f));
        p.setTypeface(tf);
        p.setTextAlign(Paint.Align.LEFT);
    }
    private float spacedWidth(String s, Paint p, float extra) {
        float w = 0;
        for (int i = 0; i < s.length(); i++) w += p.measureText(s, i, i + 1);
        return w + extra * Math.max(0, s.length() - 1);
    }

    private float drawSpaced(Canvas c, String s, float x, float baseline, Paint p, float extra) {
        for (int i = 0; i < s.length(); i++) {
            c.drawText(s, i, i + 1, x, baseline, p);
            x += p.measureText(s, i, i + 1) + extra;
        }
        return x - extra;
    }

    private float centeredSpaced(Canvas c, String s, float cx, float baseline, Paint p, float extra) {
        float w = spacedWidth(s, p, extra);
        drawSpaced(c, s, cx - w * 0.5f, baseline, p, extra);
        return w;
    }

    private void drawDiamond(Canvas c, float cx, float cy, float r, Paint p) {
        pathTmp.reset();
        pathTmp.moveTo(cx, cy - r);
        pathTmp.lineTo(cx + r, cy);
        pathTmp.lineTo(cx, cy + r);
        pathTmp.lineTo(cx - r, cy);
        pathTmp.close();
        c.drawPath(pathTmp, p);
    }

    /** 圆角菱形（正方形旋转 45°），diag 为上下顶点间距 */
    private void drawRoundedDiamond(Canvas c, float cx, float cy, float diag, float corner, Paint p) {
        float hs = diag / 1.41421356f * 0.5f;
        c.save();
        c.translate(cx, cy);
        c.rotate(45f);
        shapePath.reset();
        shapePath.addRoundRect(-hs, -hs, hs, hs, corner, corner, Path.Direction.CW);
        c.drawPath(shapePath, p);
        c.restore();
    }

    private float plaqueTotalWidth() {
        setText(pt, 0xFFF5ECE4, U(plaqueU), SERIF, 0);
        float wcn = pt.measureText("雷");
        float w2 = spacedWidth("· " + DOMAIN[0], pt, U(plaqueU) * 0.12f);
        return wcn + U(6) + w2;
    }

    private void drawGlyph(Canvas c, int elem, float left, float top, float size, int color, boolean glow) {
        Path gp = RonovaGlyphs.path(elem);
        if (gp == null) return;
        c.save();
        c.translate(left, top);
        float sc = size / 1600f;
        c.scale(sc, sc);
        pg.setPathEffect(null);
        pg.setShader(null);
        pg.setStrokeJoin(Paint.Join.ROUND);
        if (glow) {
            pg.setStyle(Paint.Style.STROKE);
            pg.setStrokeWidth(86f);
            pg.setColor(withAlpha(color, 0x59));
            c.drawPath(gp, pg);
        }
        pg.setStyle(Paint.Style.FILL);
        pg.setColor(color);
        pg.setAlpha(Color.alpha(color));
        c.drawPath(gp, pg);
        c.restore();
    }

    // ================= 主绘制 =================

    @Override
    protected void onDraw(Canvas c) {
        if (width <= 0 || height <= 0) return;
        long now = SystemClock.uptimeMillis();
        if (switching && now - switchT0 >= switchDur) switching = false;
        ensurePositions(activeElem);
        if (gridActive()) rebuildImeLayout();
        drawBackground(c, now);
        drawWatermark(c);
        if (!backdropBehind) c.drawPaint(bgVignettePaint);
        // 顶部一体暗带：压住背景星空 / 壁纸，把状态栏与顶栏融成同一层
        c.drawRect(0, 0, width, ruleY + U(18), headerBandPaint);
        drawHeader(c);
        drawSearchChrome(c);
        drawPlaque(c);
        if (switching && prevElem >= 0 && !gridActive()) drawScatter(c, now);
        drawStars(c, now);
        if (!imeOpen || pactMode) drawSigils(c, now);
        if (pactMode) drawPactBar(c);
        if (!imeOpen) {
            if (!pactMode) drawFooter(c);
        }
        if (touchMode == TOUCH_DRAG && dragTarget >= 0) drawDropTip(c);
        if (hasMotion()) ensureAnim();
    }

    private void drawBackground(Canvas c, long now) {
        if (backdropBehind) {
            // 壁纸模式：壁纸由页面底层绘制，这里只罩一层暗纱
            c.drawPaint(bgWallScrimPaint);
        } else {
            c.drawPaint(bgGradPaint);
            c.drawPaint(bgRedTopPaint);
            c.drawPaint(bgRedBotPaint);
        }
        if (bgElemGlowPaint.getShader() != null) c.drawPaint(bgElemGlowPaint);
        for (int i = 0; i < skyCount; i++) {
            float x = skyX[i] * width, y = skyY[i] * height;
            int kind = skyKind[i];
            float tw = 0.72f + 0.28f * (float) Math.sin(now * 0.0011f + skyPhase[i]);
            if (kind == 3) {
                drawSparkle(c, x, y, skySize[i], 0.55f + 0.35f * tw);
            } else if (kind == 2) {
                int ci = (i - 190) % 7;
                int col = COLORS[ci];
                setFill(pf, withAlpha(col, Math.round(46 * tw)));
                c.drawCircle(x, y, skySize[i] * 3.4f, pf);
                setFill(pf, withAlpha(BRIGHT[ci], Math.round(235 * tw)));
                c.drawCircle(x, y, skySize[i], pf);
            } else {
                float a = kind == 0 ? 0.34f * tw : 0.62f * tw;
                setFill(pf, withAlpha(0xFFEADFD8, Math.round(255 * a)));
                c.drawCircle(x, y, skySize[i], pf);
            }
        }
    }

    private void drawSparkle(Canvas c, float cx, float cy, float r, float alpha) {
        sparklePath.reset();
        sparklePath.moveTo(cx, cy - r);
        sparklePath.quadTo(cx, cy, cx + r * 1.8f, cy);
        sparklePath.quadTo(cx, cy, cx, cy + r);
        sparklePath.quadTo(cx, cy, cx - r * 1.8f, cy);
        sparklePath.quadTo(cx, cy, cx, cy - r);
        sparklePath.close();
        setFill(pf, withAlpha(0xFFF5ECE4, Math.round(255 * clampF(alpha, 0f, 1f))));
        c.drawPath(sparklePath, pf);
    }

    private void drawWatermark(Canvas c) {
        Path gp = RonovaGlyphs.path(activeElem);
        if (gp == null) return;
        float size = watermarkSize > 0 ? watermarkSize : U(400);
        float half = size * 0.5f;
        int col = COLORS[activeElem];
        c.save();
        c.translate(width * 0.5f - half, bgCenterY - half);
        float sc = size / 1600f;
        c.scale(sc, sc);
        pg.setShader(null);
        pg.setPathEffect(null);
        pg.setStrokeJoin(Paint.Join.ROUND);
        pg.setStyle(Paint.Style.FILL);
        pg.setColor(withAlpha(col, 0x12));
        pg.setAlpha(0x12);
        c.drawPath(gp, pg);
        pg.setStyle(Paint.Style.STROKE);
        pg.setStrokeWidth(34f);
        pg.setColor(withAlpha(col, 0x1F));
        pg.setAlpha(0x1F);
        c.drawPath(gp, pg);
        pg.setStrokeWidth(8f);
        pg.setColor(withAlpha(col, 0x4D));
        pg.setAlpha(0x4D);
        c.drawPath(gp, pg);
        c.restore();
    }

    private void drawHeader(Canvas c) {
        float l = backRect.left, t = backRect.top, r = backRect.right, b = backRect.bottom;
        float rad = U(backU / 12f);
        // 返回方框
        setFill(pf, 0x8C18050A);
        c.drawRoundRect(backRect, rad, rad, pf);
        setStroke(pf, withAlpha(0xFFC8102E, 0xC4), U(1));
        c.drawRoundRect(backRect, rad, rad, pf);
        // 金角标
        setStroke(pf, withAlpha(0xFFEBC06A, 0xD8), U(1.4f));
        float tk = U(backU * 0.152f);
        pathTmp.reset();
        pathTmp.moveTo(l, t + tk);
        pathTmp.lineTo(l, t);
        pathTmp.lineTo(l + tk, t);
        pathTmp.moveTo(r, b - tk);
        pathTmp.lineTo(r, b);
        pathTmp.lineTo(r - tk, b);
        c.drawPath(pathTmp, pf);
        // 返回箭头
        float bs = backRect.width();
        pathTmp.reset();
        pathTmp.moveTo(l + bs * 0.60f, t + bs * 0.27f);
        pathTmp.lineTo(l + bs * 0.34f, t + bs * 0.50f);
        pathTmp.lineTo(l + bs * 0.60f, t + bs * 0.73f);
        setStroke(pf, 0xFFEADFD8, U(backU >= 40f ? 1.8f : 1.6f));
        c.drawPath(pathTmp, pf);

        // 标题
        float tx = titleX;
        setText(pt, 0xFFEFE4DC, U(titleU), SERIF, 0);
        pt.setShadowLayer(Math.max(2f, U(titleU * 0.3f)), 0, 0, 0x40E8B44A);
        drawSpaced(c, "命之座", tx, titleBase, pt, U(titleU) * 0.16f);
        // 副标
        float sb = subBase;
        float ss = subU / 10.5f;
        setText(pt, withAlpha(0xFFE8B44A, 0xC8), U(subU), SANS, 0);
        float x = drawSpaced(c, "全部应用", tx, sb, pt, U(subU) * 0.30f);
        setFill(pf, withAlpha(0xFFE8B44A, 0x9C));
        drawDiamond(c, x + U(7f * ss), sb - U(3.6f * ss), U(2.6f * ss), pf);
        setText(pt, withAlpha(0xFFEADFD8, 0xB8), U(subU), SANS, 0);
        drawSpaced(c, "七元素星图", x + U(13f * ss), sb, pt, U(subU) * 0.30f);

        // 设置
        setText(pt, withAlpha(0xFFE8B44A, 0xDE), U(setU), SERIF, 0);
        pt.setShadowLayer(Math.max(1.5f, U(setU * 0.44f)), 0, 0, 0x33E8B44A);
        drawSpaced(c, "设置", settingsTextX, setBase, pt, U(setU) * 0.24f);
        setFill(pf, withAlpha(0xFFE8B44A, 0xCC));
        drawDiamond(c, settingsTextX - U(setU * 0.75f), setBase - U(setU * 0.375f), U(setU * 0.1875f), pf);
        setStroke(pf, 0xFFFFFFFF, U(1));
        pf.setShader(settingsUnderShader);
        pf.setAlpha(255);
        c.drawLine(settingsTextX, setBase + U(setU * 0.6875f), settingsTextX + settingsTextW, setBase + U(setU * 0.6875f), pf);
        pf.setShader(null);

        // 渐变分隔线
        setStroke(pf, 0xFFFFFFFF, U(1));
        pf.setShader(ruleShader);
        pf.setAlpha(255);
        c.drawLine(pad, ruleY, width - pad, ruleY, pf);
        pf.setShader(null);
    }

    private void drawPlaque(Canvas c) {
        int col = COLORS[activeElem], br = BRIGHT[activeElem];
        float enU = tight ? 9.5f : 10.5f;
        setText(pt, withAlpha(0xFFE8B44A, 0xD1), U(enU), SERIF, 0);
        centeredSpaced(c, EN[activeElem], width * 0.5f, plaqueEnBaseline, pt, U(enU) * 0.52f);

        float total = plaqueTotalWidth();
        float startX = width * 0.5f - total * 0.5f;
        float base = plaqueBaseline;
        setText(pt, br, U(plaqueU), SERIF, 0);
        pt.setShadowLayer(Math.max(2f, U(plaqueU * 0.3f)), 0, 0, withAlpha(col, 0x66));
        float x = drawSpaced(c, CN[activeElem], startX, base, pt, 0);
        x += U(6);
        setText(pt, 0xFFF5ECE4, U(plaqueU), SERIF, 0);
        pt.setShadowLayer(Math.max(2f, U(plaqueU * 0.3f)), 0, 0, withAlpha(col, 0x40));
        drawSpaced(c, "· " + DOMAIN[activeElem], x, base, pt, U(plaqueU) * 0.12f);
        pt.clearShadowLayer();

        float ly = base - U(plaqueU * 0.35f);
        float side = tight ? U(50) : U(70);
        c.drawLine(width * 0.5f - plaqueHalfW - U(16) - side, ly, width * 0.5f - plaqueHalfW - U(16), ly, plaqueLineL);
        c.drawLine(width * 0.5f + plaqueHalfW + U(16), ly, width * 0.5f + plaqueHalfW + U(16) + side, ly, plaqueLineR);
    }

    private void drawScatter(Canvas c, long now) {
        if (prevElem < 0 || prevApps == null || prevPos == null) return;
        float t = clampF((now - switchT0) / 320f, 0f, 1f);
        if (t >= 1f) return;
        float e = 1f - (1f - t) * (1f - t);
        float cx = width * 0.5f, cy = centerY;
        int n = Math.min(prevApps.size(), prevPos.length);
        for (int i = 0; i < n; i++) {
            float px = posX(prevPos[i][0]), py = posY(prevPos[i][1]);
            float dx = px - cx, dy = py - cy;
            float len = (float) Math.hypot(dx, dy);
            if (len < 1f) { dx = 0; dy = -1; len = 1; }
            float d = U(52) * e;
            float nx = px + dx / len * d, ny = py + dy / len * d;
            float sc = prevScale * (1f - 0.45f * e);
            drawStarCore(c, prevApps.get(i), nx, ny, sc, 1f - t, prevElem, false, false, false);
        }
    }

    private void drawStars(Canvas c, long now) {
        ArrayList<MainActivity.AppInfo> apps = elemApps[activeElem];
        if (gridActive()) {
            drawStarsIme(c, now, apps);
            return;
        }
        float[][] pos = posNorm[activeElem];
        if (pos == null) return;
        int n = Math.min(apps.size(), pos.length);
        long elapsed = now - switchT0;
        boolean trans = switching && elapsed < switchDur && switchKind != SWITCH_NONE && prevElem >= 0;
        boolean hasQuery = !query.isEmpty();
        boolean elemOnly = hasQuery && queryElemMatch >= 0 && matchPkgs.isEmpty();

        boolean dragging = touchMode == TOUCH_DRAG && dragApp != null;
        float baseScale = elemScale[activeElem];
        for (int i = 0; i < n; i++) {
            MainActivity.AppInfo a = apps.get(i);
            if (dragging && dragBundle.contains(a)) continue;
            float px = posX(pos[i][0]), py = posY(pos[i][1]);
            float al = 1f, sc = baseScale;
            if (trans) {
                float t = clampF((elapsed - i * 30f) / 280f, 0f, 1f);
                if (t <= 0f) continue;
                float eo = 1f - (1f - t) * (1f - t) * (1f - t);
                al = t;
                sc = 0.55f + 0.45f * eo;
            }
            boolean dim = false, hl = false, sel = false;
            if (pactMode) {
                sel = pactPkgs.contains(a.pkg);
                dim = !sel;
            } else if (hasQuery && !elemOnly) {
                hl = matchPkgs.contains(a.pkg);
                dim = !hl;
            }
            float pulse = 0f;
            if (hl && queryPulseT0 > 0) {
                float qt = (now - queryPulseT0) / 900f;
                if (qt >= 0 && qt < 1) pulse = (float) Math.sin(qt * Math.PI * 3) * (1 - qt);
            }
            if (hl) sc *= 1f + pulse * 0.14f;
            boolean landed = !landedPkgs.isEmpty() && landedPkgs.contains(a.pkg) && now - landedT0 < 1400;
            if (landed) {
                float lt = (now - landedT0) / 1400f;
                sc *= 1f + 0.10f * (float) Math.sin(lt * Math.PI);
            }
            drawStarCore(c, a, px, py, sc, al, activeElem, sel, dim, hl || landed);
            if (hl) drawMatchRing(c, px, py, sc, pulse);
            if (landed) drawLandRing(c, px, py, sc, (now - landedT0) / 1400f);
        }

        if (dragging) {
            if (dragBundle.size() <= 1) drawGhost(c, dragOriginX, dragOriginY);
            drawDragBundle(c);
        }
        if (pactMode && !dragging) drawPactLines(c);
        if (tapApp != null) {
            float t = (now - tapT0) / 260f;
            if (t >= 0 && t < 1) {
                float[] p = findPos(tapApp);
                if (p != null) {
                    float rr = U(26) * 1.22f + U(8) * t;
                    setStroke(pf, withAlpha(0xFFFFFFFF, Math.round(255 * (1f - t))), U(2));
                    c.drawRoundRect(p[0] - rr, p[1] - rr, p[0] + rr, p[1] + rr, rr * 0.48f, rr * 0.48f, pf);
                }
            }
        }
    }

    /** 唤名键盘态：只绘制紧凑星阵里的星（有唤名时仅命中星），不画拖拽/缔约连线 */
    private void drawStarsIme(Canvas c, long now, ArrayList<MainActivity.AppInfo> apps) {
        if (imeApps.length == 0) return;
        int cnt = Math.min(imeApps.length, imePts.length);
        boolean hasQuery = !query.isEmpty();
        boolean elemOnly = hasQuery && queryElemMatch >= 0 && matchPkgs.isEmpty();
        boolean filter = hasQuery && !elemOnly;
        boolean moving = imeMoving;
        if (moving && now - imeMoveT0 > imeMoveDur + cnt * 26L + 80L) {
            imeMoving = false;
            moving = false;
        }
        for (int k = 0; k < cnt; k++) {
            int ai = imeApps[k];
            if (ai < 0 || ai >= apps.size()) continue;
            MainActivity.AppInfo a = apps.get(ai);
            float px = posX(imePts[k][0]), py = posY(imePts[k][1]);
            float sc = imeScale, al = 1f;
            if (moving) {
                long mt = now - imeMoveT0 - k * 26L;
                float f = mt <= 0 ? 0f : clampF(mt / (float) imeMoveDur, 0f, 1f);
                if (f < 1f) {
                    float[] fp = imeAnimFrom == null ? null : imeAnimFrom.get(a.pkg);
                    float e = easeOutBack(f);
                    float arc = (float) Math.sin(Math.PI * f);
                    if (fp != null) {
                        // 从原位置跃向星阵位：抛物线小跳 + 轻微过冲 + 途中放大
                        px = fp[0] + (px - fp[0]) * e;
                        py = fp[1] + (py - fp[1]) * e;
                        py -= U(24) * arc;
                        sc *= 1f + 0.13f * arc;
                        al = clampF(0.30f + f * 2.8f, 0f, 1f);
                    } else {
                        // 新出现（唤名换相/筛选出的星）：从下方弹入
                        py += U(34) * (1f - e);
                        sc *= 0.80f + 0.20f * e;
                        al = clampF(f * 1.8f, 0f, 1f);
                    }
                }
            }
            boolean hl = filter && matchPkgs.contains(a.pkg);
            float pulse = 0f;
            if (hl && queryPulseT0 > 0) {
                float qt = (now - queryPulseT0) / 900f;
                if (qt >= 0 && qt < 1) pulse = (float) Math.sin(qt * Math.PI * 3) * (1 - qt);
            }
            if (hl) sc *= 1f + pulse * 0.14f;
            drawStarCore(c, a, px, py, sc, 1f, activeElem, false, false, hl);
            if (hl) drawMatchRing(c, px, py, sc, pulse);
        }
        if (tapApp != null) {
            float t = (now - tapT0) / 260f;
            if (t >= 0 && t < 1) {
                float[] p = findPos(tapApp);
                    if (p != null) {
                        float rr = U(26) * imeScale * 1.22f + U(8) * t;
                        setStroke(pf, withAlpha(0xFFFFFFFF, Math.round(255 * (1f - t))), U(2));
                        c.drawRoundRect(p[0] - rr, p[1] - rr, p[0] + rr, p[1] + rr, rr * 0.48f, rr * 0.48f, pf);
                    }
            }
        }
    }

    private void drawStarCore(Canvas c, MainActivity.AppInfo a, float px, float py, float scale, float alpha,
                              int elemIdx, boolean pactSel, boolean dimmed, boolean highlight) {
        if (alpha <= 0.012f) return;
        float eff = alpha * (dimmed ? 0.34f : 1f);
        float half = U(26) * scale;
        float rad = half * 0.48f;

        // 元素色柔光
        c.save();
        c.translate(px, py);
        c.scale(scale, scale);
        pf.setShader(glowShaders[elemIdx]);
        pf.setStyle(Paint.Style.FILL);
        pf.setPathEffect(null);
        pf.setColorFilter(null);
        pf.setAlpha(Math.round(255 * eff * (dimmed ? 0.10f : (highlight ? 0.85f : 0.55f))));
        c.drawCircle(0, 0, U(40), pf);
        if (pactSel) {
            pf.setShader(goldGlowShader);
            pf.setAlpha(255);
            c.drawCircle(0, 0, U(42), pf);
        }
        pf.setShader(null);
        c.restore();

        // 暗投影
        dstTmp.set(px - half, py - half + U(2.4f) * scale, px + half, py + half + U(2.4f) * scale);
        setFill(pf, 0x73000000);
        c.drawRoundRect(dstTmp, rad, rad, pf);

        // 原图标
        dstTmp.set(px - half, py - half, px + half, py + half);
        Bitmap bmp = host.iconOf(a);
        if (bmp != null && bmp.getWidth() > 0 && bmp.getHeight() > 0) {
            srcRect.set(0, 0, bmp.getWidth(), bmp.getHeight());
            iconClip.reset();
            iconClip.addRoundRect(dstTmp, rad, rad, Path.Direction.CW);
            c.save();
            c.clipPath(iconClip);
            pf.setShader(null);
            pf.setStyle(Paint.Style.FILL);
            pf.setPathEffect(null);
            pf.setColorFilter(null);
            pf.setColor(0xFFFFFFFF);
            pf.setAlpha(Math.round(255 * eff));
            c.drawBitmap(bmp, srcRect, dstTmp, pf);
            c.restore();
            pf.setAlpha(255);
        } else {
            setFill(pf, withAlpha(COLORS[elemIdx], 0x66));
            c.drawRoundRect(dstTmp, rad, rad, pf);
            String lab = shortLabel(a);
            setText(pt, 0xFFFFFFFF, half * 0.9f, SERIF, 0);
            pt.setAlpha(Math.round(255 * eff));
            pt.setTextAlign(Paint.Align.CENTER);
            c.drawText(lab.length() > 0 ? lab.substring(0, 1) : "?", px, py + half * 0.36f, pt);
            pt.setTextAlign(Paint.Align.LEFT);
        }

        // 元素色细描边
        int borderCol = highlight ? 0xFFFFFFFF : COLORS[elemIdx];
        int borderA = Math.round((highlight ? 210 : 150) * eff);
        setStroke(pf, withAlpha(borderCol, borderA), U(1.1f) * Math.max(0.9f, scale));
        c.drawRoundRect(dstTmp, rad, rad, pf);

        // 星名（星阵 / 密排星图缩小时字号同步略缩并截短，避免相邻星名压字）
        int cap = 0;
        if (gridActive()) {
            if (scale < 0.82f) cap = scale < 0.6f ? 4 : 6;
        } else {
            cap = elemLabelCap[elemIdx];
        }
        String label = cap > 0 ? shortLabelCap(a, cap) : shortLabel(a);
        float nameF = scale < 1f ? Math.max(0.72f, scale) : 1f;
        float nameU = gridActive() ? 10f : (compact ? 12.5f : (label.length() > 5 ? 9f : 10f));
        setNameText(ptN, 0xFFE6DAD4, U(nameU) * nameF, SANS);
        ptN.setAlpha(Math.round(235 * eff));
        ptN.setTextAlign(Paint.Align.CENTER);
        c.drawText(label, px, py + half + U(16) * scale, ptN);
        ptN.setTextAlign(Paint.Align.LEFT);

        // 缔约契印
        if (pactSel) {
            float sx = px + half * 0.80f, sy = py - half * 0.80f;
            setFill(pf, 0xFF08040A);
            drawDiamond(c, sx, sy, U(9.4f), pf);
            setFill(pf, 0xFFF2C469);
            drawDiamond(c, sx, sy, U(7.2f), pf);
            setStroke(pf, 0xFFFFF0C8, U(0.9f));
            drawDiamond(c, sx, sy, U(6.2f), pf);
        }
    }

    private void drawMatchRing(Canvas c, float px, float py, float sc, float pulse) {
        float rr = U(26) * sc * 1.12f + U(6) + pulse * U(4);
        int a = Math.round(130 + 110 * Math.max(0f, pulse));
        setStroke(pf, withAlpha(0xFFFFFFFF, Math.min(255, a)), U(1.6f));
        c.drawRoundRect(px - rr, py - rr, px + rr, py + rr, rr * 0.5f, rr * 0.5f, pf);
    }

    private void drawLandRing(Canvas c, float px, float py, float sc, float lt) {
        float r = U(26) * sc * (1.08f + 0.9f * lt) + U(6);
        int a = Math.round(255 * Math.max(0f, 1f - lt));
        setStroke(pf, withAlpha(0xFFF2C469, a), U(2f));
        c.drawRoundRect(px - r, py - r, px + r, py + r, r * 0.48f, r * 0.48f, pf);
    }

    private void drawGhost(Canvas c, float gx, float gy) {
        float sz = U(28);
        dstTmp.set(gx - sz, gy - sz, gx + sz, gy + sz);
        float rad = U(13);
        setFill(pf, 0x590A0408);
        c.drawRoundRect(dstTmp, rad, rad, pf);
        setStroke(pf, withAlpha(COLORS[activeElem], 0x66), U(1));
        pf.setPathEffect(ghostDash);
        shapePath.reset();
        shapePath.addRoundRect(dstTmp, rad, rad, Path.Direction.CW);
        c.drawPath(shapePath, pf);
        pf.setPathEffect(null);
        if (dragApp == null) return;
        Bitmap bmp = host.iconOf(dragApp);
        if (bmp != null && bmp.getWidth() > 0 && bmp.getHeight() > 0) {
            float isz = U(16);
            dstTmp2.set(gx - isz, gy - isz, gx + isz, gy + isz);
            srcRect.set(0, 0, bmp.getWidth(), bmp.getHeight());
            iconClip.reset();
            iconClip.addRoundRect(dstTmp2, U(7), U(7), Path.Direction.CW);
            c.save();
            c.clipPath(iconClip);
            pf.setShader(null);
            pf.setStyle(Paint.Style.FILL);
            pf.setPathEffect(null);
            pf.setColorFilter(grayFilter);
            pf.setAlpha(72);
            c.drawBitmap(bmp, srcRect, dstTmp2, pf);
            c.restore();
            pf.setColorFilter(null);
            pf.setAlpha(255);
        }
    }

    private void drawDraggedStar(Canvas c, MainActivity.AppInfo a, float x, float y) {
        float scale = 1.16f;
        float half = U(26) * scale;
        float rad = half * 0.48f;
        c.save();
        c.translate(x, y);
        c.scale(scale, scale);
        pf.setShader(glowShaders[activeElem]);
        pf.setStyle(Paint.Style.FILL);
        pf.setPathEffect(null);
        pf.setColorFilter(null);
        pf.setAlpha(215);
        c.drawCircle(0, 0, U(44), pf);
        pf.setShader(null);
        c.restore();

        dstTmp.set(x - half, y - half, x + half, y + half);
        setFill(pf, 0x99000000);
        c.drawRoundRect(dstTmp.left, dstTmp.top + U(5), dstTmp.right, dstTmp.bottom + U(5), rad, rad, pf);
        Bitmap bmp = host.iconOf(a);
        if (bmp != null && bmp.getWidth() > 0 && bmp.getHeight() > 0) {
            srcRect.set(0, 0, bmp.getWidth(), bmp.getHeight());
            iconClip.reset();
            iconClip.addRoundRect(dstTmp, rad, rad, Path.Direction.CW);
            c.save();
            c.clipPath(iconClip);
            pf.setShader(null);
            pf.setStyle(Paint.Style.FILL);
            pf.setPathEffect(null);
            pf.setColorFilter(null);
            pf.setAlpha(255);
            c.drawBitmap(bmp, srcRect, dstTmp, pf);
            c.restore();
        } else {
            setFill(pf, withAlpha(COLORS[activeElem], 0xAA));
            c.drawRoundRect(dstTmp, rad, rad, pf);
        }
        setStroke(pf, 0xFFFFFFFF, U(2f));
        c.drawRoundRect(dstTmp, rad, rad, pf);

        String label = shortLabel(a);
        setNameText(ptN, 0xFFFFFFFF, U(11f), SANS_MED);
        ptN.setAlpha(255);
        ptN.setTextAlign(Paint.Align.CENTER);
        c.drawText(label, x, y + half + U(18), ptN);
        ptN.setTextAlign(Paint.Align.LEFT);
    }

    /** 缔约聚合拖动：其它已缔约星叠在排头星背后一起走，右上角标数量 */
    private void drawDragBundle(Canvas c) {
        if (dragApp == null) return;
        ArrayList<MainActivity.AppInfo> others = new ArrayList<>();
        for (MainActivity.AppInfo a : dragBundle) if (a != null && a != dragApp) others.add(a);
        int show = Math.min(others.size(), 3);
        for (int j = show; j >= 1; j--) {
            MainActivity.AppInfo o = others.get(j - 1);
            float ox = dragX - U(11) * j;
            float oy = dragY - U(11) * j;
            drawStackedIcon(c, o, ox, oy, U(26) * (1.04f - 0.04f * j), 0.86f);
        }
        drawDraggedStar(c, dragApp, dragX, dragY);
        int total = dragBundle.size();
        if (total > 1) {
            float half = U(26) * 1.16f;
            float bx = dragX + half * 0.86f, by = dragY - half * 0.86f;
            setFill(pf, 0xFF08040A);
            drawDiamond(c, bx, by, U(13.5f), pf);
            setFill(pf, 0xFFF2C469);
            drawDiamond(c, bx, by, U(11.4f), pf);
            setStroke(pf, 0xFFFFF0C8, U(1f));
            drawDiamond(c, bx, by, U(9.8f), pf);
            String num = total > 99 ? "99+" : String.valueOf(total);
            setText(pt, 0xFF1A0A06, U(total > 9 ? 9f : 11f), SANS_MED, 0);
            pt.setTextAlign(Paint.Align.CENTER);
            c.drawText(num, bx, by + U(total > 9 ? 3.2f : 4f), pt);
            pt.setTextAlign(Paint.Align.LEFT);
        }
    }

    private void drawStackedIcon(Canvas c, MainActivity.AppInfo a, float x, float y, float half, float alpha) {
        if (a == null) return;
        float rad = half * 0.48f;
        dstTmp.set(x - half, y - half, x + half, y + half);
        setFill(pf, 0x99000000);
        c.drawRoundRect(dstTmp.left, dstTmp.top + U(3), dstTmp.right, dstTmp.bottom + U(3), rad, rad, pf);
        Bitmap bmp = host.iconOf(a);
        if (bmp != null && bmp.getWidth() > 0 && bmp.getHeight() > 0) {
            srcRect.set(0, 0, bmp.getWidth(), bmp.getHeight());
            iconClip.reset();
            iconClip.addRoundRect(dstTmp, rad, rad, Path.Direction.CW);
            c.save();
            c.clipPath(iconClip);
            pf.setShader(null);
            pf.setStyle(Paint.Style.FILL);
            pf.setPathEffect(null);
            pf.setColorFilter(null);
            pf.setColor(0xFFFFFFFF);
            pf.setAlpha(Math.round(255 * alpha));
            c.drawBitmap(bmp, srcRect, dstTmp, pf);
            c.restore();
            pf.setAlpha(255);
        } else {
            setFill(pf, withAlpha(COLORS[activeElem], 0xAA));
            c.drawRoundRect(dstTmp, rad, rad, pf);
        }
        setStroke(pf, withAlpha(0xFFF2C469, Math.round(220 * alpha)), U(1.6f));
        c.drawRoundRect(dstTmp, rad, rad, pf);
    }

    private void drawPactLines(Canvas c) {
        ArrayList<MainActivity.AppInfo> sel = pactApps();
        if (sel.size() < 2) return;
        float lx = 0, ly = 0;
        boolean first = true;
        for (MainActivity.AppInfo a : sel) {
            float[] p = findPos(a);
            if (p == null) continue;
            if (!first) {
                pathTmp.reset();
                pathTmp.moveTo(lx, ly);
                pathTmp.lineTo(p[0], p[1]);
                setStroke(pf, withAlpha(0xFFF2C469, 0x29), U(5));
                c.drawPath(pathTmp, pf);
                setStroke(pf, withAlpha(0xFFF2C469, 0xE0), U(1.6f));
                pf.setPathEffect(pactDash);
                c.drawPath(pathTmp, pf);
                pf.setPathEffect(null);
            }
            lx = p[0];
            ly = p[1];
            first = false;
        }
    }

    private void drawSigils(Canvas c, long now) {
        for (int i = 0; i < 7; i++) {
            int col = COLORS[i], br = BRIGHT[i];
            boolean active = i == activeElem;
            boolean target = touchMode == TOUCH_DRAG && dragTarget == i;
            float size = active ? sigilActiveSize : sigilIdleSize;
            float top = switchTop + (active ? U(3) : U(15));
            float cx = sigilCx[i], cy = top + size * 0.5f;
            float af = (active || target) ? 1f : 0.62f;
            int a255 = Math.round(255 * af);

            // 光晕
            if (active || target) {
                c.save();
                c.translate(cx, cy);
                pf.setShader(sigilGlowShaders[i]);
                pf.setStyle(Paint.Style.FILL);
                pf.setPathEffect(null);
                pf.setColorFilter(null);
                float ga = target ? (0.55f + 0.35f * (float) Math.abs(Math.sin(now * 0.009f))) : 0.85f;
                pf.setAlpha(Math.round(255 * ga));
                c.drawCircle(0, 0, U(48), pf);
                pf.setShader(null);
                c.restore();
            }
            // 目标虚线菱环
            if (target) {
                float pul = 0.55f + 0.45f * (float) Math.abs(Math.sin(now * 0.008f));
                setStroke(pf, withAlpha(col, Math.round(255 * pul)), U(1.6f));
                pf.setPathEffect(targetDash);
                drawRoundedDiamond(c, cx, cy, size * 1.86f, U(4), pf);
                pf.setPathEffect(null);
            }

            // 底菱
            setFill(pf, withAlpha(0xFF0A0608, Math.round(0x9E * af)));
            drawRoundedDiamond(c, cx, cy, size * 0.94f, U(2.6f), pf);
            // 元素宝石
            float gemA = (active || target) ? 0.52f : 0.34f;
            setFill(pf, withAlpha(col, Math.round(255 * gemA * af)));
            drawRoundedDiamond(c, cx, cy, size * 0.56f, U(2f), pf);
            setStroke(pf, withAlpha(br, Math.round(200 * af)), U(1.3f));
            drawRoundedDiamond(c, cx, cy, size * 0.56f, U(2f), pf);
            // 外菱金框
            setStroke(pf, withAlpha(0xFFEBC06A, a255), U(active || target ? 3.0f : 2.0f));
            drawRoundedDiamond(c, cx, cy, size * 0.94f, U(2.8f), pf);
            // 内菱金线
            setStroke(pf, withAlpha(0xFFE8B44A, Math.round((active || target ? 0xD8 : 0x7A) * af)), U(1.2f));
            drawRoundedDiamond(c, cx, cy, size * 0.78f, U(2.4f), pf);
            // 官方元素符号
            float gs = size * 0.44f;
            int gc = (active || target) ? 0xFFFFFFFF : withAlpha(br, Math.round(230 * af));
            drawGlyph(c, i, cx - gs * 0.5f, cy - gs * 0.5f, gs, gc, active || target);
            // 元素名
            setText(pt, (active || target) ? 0xFFFFFFFF : withAlpha(br, Math.round(215 * af)),
                    U(active ? 11f : 10f), SANS, 0);
            pt.setTextAlign(Paint.Align.CENTER);
            float lb = switchTop + (active ? U(80f) : U(72f));
            c.drawText(CN[i], cx, lb, pt);
            pt.setTextAlign(Paint.Align.LEFT);
        }
    }

    /** 顶栏唤名框：无框下划线式（放大镜 + 输入文字 + 金线底线），和标题 / 设置下划线同一套金线语言；
     * 不再用描边方框和角标，空态不重复「唤名」字样，输入后才在右侧显示命中数 / 无此星 */
    private void drawSearchChrome(Canvas c) {
        RectF r = searchRect;
        boolean focused = searchEt != null && searchEt.hasFocus();
        float cy = (r.top + r.bottom) * 0.5f - U(2);
        // 底线：和「设置」下划线同色同向（左淡右亮再渐隐），聚焦时加粗变亮并带一道柔光
        float ly = r.bottom - U(3);
        if (focused) {
            setStroke(pf, 0xFFFFFFFF, U(3.4f));
            pf.setShader(searchUnderGlow);
            pf.setAlpha(255);
            c.drawLine(r.left + U(6), ly + U(1.2f), r.right - U(6), ly + U(1.2f), pf);
        }
        setStroke(pf, 0xFFFFFFFF, focused ? U(1.7f) : U(1f));
        pf.setShader(focused ? searchUnderFocusShader : searchUnderShader);
        pf.setAlpha(255);
        c.drawLine(r.left, ly, r.right, ly, pf);
        pf.setShader(null);
        if (focused) {
            setFill(pf, 0xFFF6CB7A);
            drawDiamond(c, r.left, ly, U(2.6f), pf);
        }
        // 放大镜
        float ix = r.left + U(10), iy = cy - U(0.6f);
        setStroke(pf, withAlpha(focused ? 0xFFF6CB7A : 0xFFE8B44A, focused ? 0xF2 : 0xB0), U(1.3f));
        c.drawCircle(ix - U(0.6f), iy - U(1.0f), U(4.4f), pf);
        c.drawLine(ix + U(2.5f), iy + U(2.5f), ix + U(5.6f), iy + U(5.6f), pf);
        // 右侧：只在输入后显示命中数 / 无此星（空态交给占位文字，避免重复）
        if (!searchWide || query.isEmpty()) return;
        String tail;
        int tc = withAlpha(0xFFE8B44A, 0x9E);
        if (!matchPkgs.isEmpty()) {
            tail = matchPkgs.size() + " 星";
            tc = withAlpha(0xFFEBC06A, 0xE6);
        } else if (queryElemMatch >= 0) {
            tail = elemApps[activeElem].size() + " 星";
            tc = withAlpha(0xFFEBC06A, 0xE6);
        } else {
            tail = "无此星";
            tc = 0xFFF24A6B;
        }
        setText(pt, tc, U(10), SANS, 0);
        float tw = spacedWidth(tail, pt, U(10) * 0.24f);
        drawSpaced(c, tail, r.right - U(6) - tw, cy + U(3.6f), pt, U(10) * 0.24f);
    }

    private void drawPactBar(Canvas c) {
        RectF r = pactRect;
        setFill(pf, 0xC70D060A);
        c.drawRoundRect(r, U(3), U(3), pf);
        setStroke(pf, withAlpha(0xFFE8B44A, 0x8C), U(1));
        c.drawRoundRect(r, U(3), U(3), pf);
        setStroke(pf, withAlpha(0xFFEBC06A, 0xD8), U(1.4f));
        float l = r.left, t = r.top, rr = r.right, b = r.bottom, tk = U(7);
        pathTmp.reset();
        pathTmp.moveTo(l, t + tk);
        pathTmp.lineTo(l, t);
        pathTmp.lineTo(l + tk, t);
        pathTmp.moveTo(rr, b - tk);
        pathTmp.lineTo(rr, b);
        pathTmp.lineTo(rr - tk, b);
        c.drawPath(pathTmp, pf);

        float cy = (t + b) * 0.5f;
        int cnt = pactPkgs.size();
        float x = l + U(18);
        setText(pt, 0xFFEADFD8, U(15), SERIF, 0);
        x = drawSpaced(c, "已缔约", x, cy + U(5.5f), pt, U(15) * 0.10f);
        x += U(8);
        setText(pt, 0xFFEBC06A, U(19), SERIF, 0);
        pt.setShadowLayer(Math.max(2f, U(8)), 0, 0, 0x55E8B44A);
        x = drawSpaced(c, String.valueOf(cnt), x, cy + U(6.5f), pt, 0);
        x += U(8);
        setText(pt, 0xFFEADFD8, U(15), SERIF, 0);
        drawSpaced(c, "星", x, cy + U(5.5f), pt, 0);

        boolean hasSel = cnt > 0;
        float rad = U(3);
        // 加为磁贴
        if (hasSel) {
            pf.setShader(pactAddShader);
            pf.setStyle(Paint.Style.FILL);
            pf.setPathEffect(null);
            pf.setAlpha(255);
            c.drawRoundRect(pactAddRect, rad, rad, pf);
            pf.setShader(null);
        } else {
            setFill(pf, 0x59E5AE45);
            c.drawRoundRect(pactAddRect, rad, rad, pf);
        }
        setText(pt, hasSel ? 0xFF1A0A06 : 0x991A0A06, U(12.5f), SANS_MED, 0);
        float tw = spacedWidth("加为磁贴", pt, U(12.5f) * 0.16f);
        drawSpaced(c, "加为磁贴", (pactAddRect.left + pactAddRect.right) * 0.5f - tw * 0.5f, cy + U(4.4f), pt, U(12.5f) * 0.16f);

        // 卸除
        setFill(pf, withAlpha(0xFFC8102E, 0x1F));
        c.drawRoundRect(pactUninstallRect, rad, rad, pf);
        setStroke(pf, withAlpha(0xFFC8102E, 0x99), U(1));
        c.drawRoundRect(pactUninstallRect, rad, rad, pf);
        setText(pt, 0xFFEADFD8, U(12.5f), SANS, 0);
        tw = spacedWidth("卸除", pt, U(12.5f) * 0.16f);
        drawSpaced(c, "卸除", (pactUninstallRect.left + pactUninstallRect.right) * 0.5f - tw * 0.5f, cy + U(4.4f), pt, U(12.5f) * 0.16f);

        // 取消
        setStroke(pf, withAlpha(0xFFE8B44A, 0x66), U(1));
        c.drawRoundRect(pactCancelRect, rad, rad, pf);
        setText(pt, withAlpha(0xFFEADFD8, 0xCC), U(12.5f), SANS, 0);
        tw = spacedWidth("取消", pt, U(12.5f) * 0.16f);
        drawSpaced(c, "取消", (pactCancelRect.left + pactCancelRect.right) * 0.5f - tw * 0.5f, cy + U(4.4f), pt, U(12.5f) * 0.16f);
    }

    private void drawFooter(Canvas c) {
        float base = footerBaseline, sz = U(tight ? 9.2f : 10f);
        setText(pt, withAlpha(0xFFE8B44A, 0x8F), sz, SANS, 0);
        float lw = spacedWidth("余白 YOHAKU · 若娜瓦", pt, sz * 0.18f);
        drawSpaced(c, "余白 YOHAKU · 若娜瓦", pad, base, pt, sz * 0.18f);
        setText(pt, withAlpha(0xFFE8B44A, 0x99), sz, SANS, 0);
        float rw = spacedWidth(footerCount, pt, sz * 0.14f);
        float rx = width - pad - rw;
        drawSpaced(c, footerCount, rx, base, pt, sz * 0.14f);
        // 中段拉丁文：只在左右两段之间放得下时绘制（窄屏手机自动省略，避免叠字）
        setText(pt, withAlpha(0xFFEADFD8, 0x8C), sz, SANS, 0);
        float mw = spacedWidth("CONSTELLATIO · 07 ELEMENTA", pt, sz * 0.26f);
        float room = rx - (pad + lw) - U(18f) * 2;
        if (mw <= room) {
            centeredSpaced(c, "CONSTELLATIO · 07 ELEMENTA", width * 0.5f, base, pt, sz * 0.26f);
        }
    }

    /** 拖到分类（元素印）上的提示：分类名 + 元素，如「游戏 · 雷元素」 */
    private String dropTipText() {
        int t = dragTarget;
        if (t < 0 || t > 6) return "";
        String base = "松手 · 归入 " + DOMAIN[t] + " · " + CN[t] + "元素";
        if (pactMode && dragBundle.size() > 1) base += " ×" + dragBundle.size();
        return base;
    }

    private void drawDropTip(Canvas c) {
        String t = dropTipText();
        if (t.isEmpty()) return;
        float sz = U(12);
        setText(pt, 0xFFF5ECE4, sz, SANS, 0);
        float tw = spacedWidth(t, pt, sz * 0.12f);
        float w = tw + U(26), h = U(30);
        float cx = clampF(sigilCx[dragTarget], w * 0.5f + U(6), width - w * 0.5f - U(6));
        float cy = switchTop - U(8) - h * 0.5f;
        dstTmp.set(cx - w * 0.5f, cy - h * 0.5f, cx + w * 0.5f, cy + h * 0.5f);
        setFill(pf, 0xEB0D060A);
        c.drawRoundRect(dstTmp, U(4), U(4), pf);
        setStroke(pf, withAlpha(COLORS[dragTarget], 0xCC), U(1));
        c.drawRoundRect(dstTmp, U(4), U(4), pf);
        drawSpaced(c, t, cx - tw * 0.5f, cy + U(4.2f), pt, sz * 0.12f);
        pathTmp.reset();
        pathTmp.moveTo(cx - U(5), dstTmp.bottom);
        pathTmp.lineTo(cx + U(5), dstTmp.bottom);
        pathTmp.lineTo(cx, dstTmp.bottom + U(6));
        pathTmp.close();
        setFill(pf, 0xEB0D060A);
        c.drawPath(pathTmp, pf);
    }

    // ================= 数据操作 =================

    private String labelOf(MainActivity.AppInfo a) {
        return (a == null || a.label == null || a.label.isEmpty()) ? (a == null || a.pkg == null ? "" : a.pkg) : a.label;
    }

    private String shortLabel(MainActivity.AppInfo a) {
        String l = labelOf(a);
        if (l.length() > 9) return l.substring(0, 8) + "…";
        return l;
    }

    private String shortLabelCap(MainActivity.AppInfo a, int max) {
        String l = labelOf(a);
        if (max < 1) max = 1;
        if (l.length() > max) return l.substring(0, max) + "…";
        return l;
    }

    private float[] findPos(MainActivity.AppInfo a) {
        ArrayList<MainActivity.AppInfo> apps = elemApps[activeElem];
        if (gridActive()) {
            int cnt = Math.min(imeApps.length, imePts.length);
            for (int k = 0; k < cnt; k++) {
                int ai = imeApps[k];
                if (ai >= 0 && ai < apps.size() && apps.get(ai) == a)
                    return new float[]{posX(imePts[k][0]), posY(imePts[k][1])};
            }
            return null;
        }
        float[][] pos = posNorm[activeElem];
        if (pos == null) return null;
        int n = Math.min(apps.size(), pos.length);
        for (int i = 0; i < n; i++) {
            if (apps.get(i) == a) return new float[]{posX(pos[i][0]), posY(pos[i][1])};
        }
        return null;
    }

    private ArrayList<MainActivity.AppInfo> pactApps() {
        ArrayList<MainActivity.AppInfo> out = new ArrayList<>();
        ArrayList<MainActivity.AppInfo> cur = elemApps[activeElem];
        for (String pkg : pactPkgs) {
            for (int i = 0; i < cur.size(); i++) {
                if (pkg.equals(cur.get(i).pkg)) {
                    out.add(cur.get(i));
                    break;
                }
            }
        }
        return out;
    }

    private void switchElement(int newElem, int kind) {
        if (newElem < 0 || newElem > 6 || newElem == activeElem) return;
        long now = SystemClock.uptimeMillis();
        ensurePositions(activeElem);
        prevElem = activeElem;
        prevApps = new ArrayList<>(elemApps[activeElem]);
        prevPos = posNorm[activeElem];
        prevScale = elemScale[activeElem];
        activeElem = newElem;
        ensurePositions(newElem);
        Settings.setRonovaLastElem(getContext(), newElem);
        rebuildElementShaders();
        rebuildFooterCount();
        landedPkgs.clear();
        if (kind == SWITCH_SIGIL || kind == SWITCH_SWIPE || kind == SWITCH_SEARCH) {
            cancelLongPressRun();
            resetTouch();
            if (pactMode) exitPactInternal();
        }
        int n = elemApps[newElem].size();
        if (kind == SWITCH_SEARCH) switchDur = Math.min(560, Math.max(300, n * 30 + 320));
        else switchDur = Math.min(820, Math.max(360, n * 30 + 320));
        switchKind = kind;
        switchT0 = now;
        switching = true;
        if (gridActive()) rebuildImeLayout();
        invalidate();
        ensureAnim();
    }

    private void swipeSwitch(int dir) {
        // 横滑换相沿分类印的摆放顺序走（与底栏从左到右一致）
        int next = SIGIL_ORDER[(orderPos(activeElem) + dir + 7) % 7];
        switchElement(next, SWITCH_SWIPE);
    }

    private void assignDrag(MainActivity.AppInfo app, int target) {
        if (app == null || target < 0 || target > 6 || target == activeElem) return;
        long now = SystemClock.uptimeMillis();
        ensurePositions(activeElem);
        prevElem = activeElem;
        prevApps = new ArrayList<>(elemApps[activeElem]);
        prevPos = posNorm[activeElem];
        prevScale = elemScale[activeElem];
        host.onAssignElement(app, target);
        refreshData();
        if (pactMode) exitPactInternal();
        activeElem = target;
        Settings.setRonovaLastElem(getContext(), target);
        ensurePositions(target);
        rebuildElementShaders();
        rebuildFooterCount();
        switchKind = SWITCH_ASSIGN;
        switchT0 = now;
        switchDur = Math.min(820, Math.max(380, elemApps[target].size() * 30 + 340));
        switching = true;
        landedPkgs.clear();
        landedPkgs.add(app.pkg);
        landedT0 = now;
        queryPulseT0 = 0;
        invalidate();
        ensureAnim();
        host.toast("已归入 " + DOMAIN[target] + " · " + CN[target] + "元素");
    }

    /** 缔约聚合拖到分类印松手：全部星改属到该分类 + 加为磁贴，并切到该分类展示落定光环 */
    private void applyBundleTo(ArrayList<MainActivity.AppInfo> apps, int target) {
        if (apps == null || apps.isEmpty() || target < 0 || target > 6) return;
        long now = SystemClock.uptimeMillis();
        boolean same = target == activeElem;
        ensurePositions(activeElem);
        prevElem = activeElem;
        prevApps = new ArrayList<>(elemApps[activeElem]);
        prevPos = posNorm[activeElem];
        prevScale = elemScale[activeElem];
        for (MainActivity.AppInfo a : apps) host.onAssignElement(a, target);
        int added = host.onAddTiles(apps);
        exitPactInternal();
        refreshData();
        activeElem = target;
        Settings.setRonovaLastElem(getContext(), target);
        ensurePositions(target);
        rebuildElementShaders();
        rebuildFooterCount();
        landedPkgs.clear();
        for (MainActivity.AppInfo a : apps) if (a != null && a.pkg != null) landedPkgs.add(a.pkg);
        landedT0 = now;
        queryPulseT0 = 0;
        if (same) {
            prevElem = -1;
            switching = false;
        } else {
            switchKind = SWITCH_ASSIGN;
            switchT0 = now;
            switchDur = Math.min(820, Math.max(380, elemApps[target].size() * 30 + 340));
            switching = true;
        }
        invalidate();
        ensureAnim();
        host.toast("已加为磁贴 " + added + " 个 · 归入 " + DOMAIN[target] + " · " + CN[target] + "元素");
    }

    private void enterPactWith(MainActivity.AppInfo a) {
        cancelLongPressRun();
        pactMode = true;
        pactPkgs.clear();
        if (a != null) pactPkgs.add(a.pkg);
        if (searchEt.length() > 0) searchEt.setText("");
        searchEt.clearFocus();
        hideKeyboard();
        computeMetrics();
        invalidate();
    }

    private void exitPactInternal() {
        if (!pactMode) return;
        pactMode = false;
        pactPkgs.clear();
        dragBundle.clear();
        computeMetrics();
    }

    public void exitPact() {
        if (!pactMode) return;
        exitPactInternal();
        invalidate();
    }

    private void togglePact(MainActivity.AppInfo a) {
        if (a == null) return;
        if (pactPkgs.contains(a.pkg)) {
            pactPkgs.remove(a.pkg);
            if (pactPkgs.isEmpty()) {
                exitPactInternal();
                invalidate();
                return;
            }
        } else {
            pactPkgs.add(a.pkg);
        }
        performHaptic();
        invalidate();
    }

    private void clickPactAdd() {
        ArrayList<MainActivity.AppInfo> sel = pactApps();
        exitPact();
        if (sel.isEmpty()) return;
        int added = host.onAddTiles(sel);
        host.toast("已加为磁贴 · " + added + " 个");
    }

    private void clickPactUninstall() {
        ArrayList<MainActivity.AppInfo> sel = pactApps();
        exitPact();
        if (sel.isEmpty()) return;
        host.onUninstall(sel);
    }

    // ================= 搜索 =================

    private void applyQuery(String q, boolean allowSwitch) {
        String nq = q == null ? "" : q.trim();
        query = nq;
        matchPkgs.clear();
        queryElemMatch = -1;
        if (query.isEmpty()) {
            queryPulseT0 = 0;
            if (gridActive()) rebuildImeLayout();
            invalidate();
            return;
        }
        String low = query.toLowerCase(Locale.ROOT);
        int em = matchElementKeyword(low);
        queryElemMatch = em;
        int bestScore = 0;
        MainActivity.AppInfo best = null;
        int p0 = orderPos(activeElem);
        for (int kk = 0; kk < 7; kk++) {
            int e = SIGIL_ORDER[(p0 + kk) % 7];
            for (MainActivity.AppInfo a : elemApps[e]) {
                int sc = scoreApp(a, low);
                if (sc > 0) {
                    matchPkgs.add(a.pkg);
                    if (sc > bestScore) {
                        bestScore = sc;
                        best = a;
                    }
                }
            }
        }
        if (allowSwitch) {
            if (em >= 0) {
                if (em != activeElem) switchElement(em, SWITCH_SEARCH);
            } else if (best != null) {
                int be = host.elementOf(best);
                if (be < 0 || be > 6) be = 2;
                if (be != activeElem) switchElement(be, SWITCH_SEARCH);
            }
            queryPulseT0 = SystemClock.uptimeMillis();
            ensureAnim();
            invalidate();
        }
        if (gridActive()) rebuildImeLayout();
    }

    private int matchElementKeyword(String low) {
        if (low.isEmpty()) return -1;
        for (int i = 0; i < 7; i++) {
            if (low.equals(CN[i]) || low.equals(CN_PY[i]) || low.equals(DOMAIN[i]) || low.equals(DOMAIN_PY[i])
                    || low.equals(EN[i].toLowerCase(Locale.ROOT))) return i;
        }
        if (low.length() >= 3) {
            for (int i = 0; i < 7; i++) {
                if (CN_PY[i].startsWith(low) || DOMAIN_PY[i].startsWith(low)
                        || EN[i].toLowerCase(Locale.ROOT).startsWith(low)) return i;
            }
        }
        return -1;
    }

    private int scoreApp(MainActivity.AppInfo a, String q) {
        if (a == null || a.pkg == null) return 0;
        String label = a.label == null ? "" : a.label;
        String low = label.toLowerCase(Locale.ROOT);
        String pkg = a.pkg.toLowerCase(Locale.ROOT);
        int sc = 0;
        if (!low.isEmpty()) {
            if (low.equals(q)) sc = 100;
            else if (low.startsWith(q)) sc = 85;
            else if (low.contains(q)) sc = 70;
        }
        PyInfo pi = pyOf(label.isEmpty() ? a.pkg : label);
        if (sc < 70) {
            if (pi.py.equals(q)) sc = Math.max(sc, 80);
            else if (pi.py.startsWith(q)) sc = Math.max(sc, 68);
            else if (pi.initials.equals(q)) sc = Math.max(sc, 66);
            else if (pi.initials.startsWith(q)) sc = Math.max(sc, 58);
            else if (pi.py.contains(q)) sc = Math.max(sc, 46);
        }
        if (sc == 0 && q.length() >= 3 && pkg.contains(q)) sc = 36;
        return sc;
    }

    private PyInfo pyOf(String label) {
        if (label == null) label = "";
        PyInfo pi = pyCache.get(label);
        if (pi != null) return pi;
        StringBuilder py = new StringBuilder();
        StringBuilder ini = new StringBuilder();
        try {
            android.icu.text.Transliterator tr = android.icu.text.Transliterator.getInstance("Han-Latin; Latin-ASCII; Lower");
            String raw = tr.transliterate(label);
            boolean prevSpace = true;
            for (int i = 0; i < raw.length(); i++) {
                char ch = raw.charAt(i);
                if (Character.isWhitespace(ch) || ch == '\'' || ch == '-') {
                    prevSpace = true;
                    continue;
                }
                char lc = Character.toLowerCase(ch);
                if (!((lc >= 'a' && lc <= 'z') || (lc >= '0' && lc <= '9'))) continue;
                py.append(lc);
                if (prevSpace) ini.append(lc);
                prevSpace = false;
            }
        } catch (Throwable t) {
            String l = label.toLowerCase(Locale.ROOT);
            for (int i = 0; i < l.length(); i++) {
                char ch = l.charAt(i);
                if (ch == ' ') continue;
                py.append(ch);
                if (i == 0) ini.append(ch);
            }
        }
        pi = new PyInfo(py.toString(), ini.toString());
        pyCache.put(label, pi);
        return pi;
    }

    // ================= 动画 =================

    private void ensureAnim() {
        if (!animLoopOn) {
            animLoopOn = true;
            postOnAnimation(animTick);
        }
    }

    private boolean hasMotion() {
        long now = SystemClock.uptimeMillis();
        if (switching && now - switchT0 < switchDur) return true;
        if (tapApp != null && now - tapT0 < 280) return true;
        if (imeMoving && now - imeMoveT0 < imeMoveDur + Math.max(1, imeMoveCount) * 26L + 120L) return true;
        if (touchMode == TOUCH_DRAG) return true;
        if (queryPulseT0 > 0 && now - queryPulseT0 < 1300) return true;
        if (!landedPkgs.isEmpty() && now - landedT0 < 1400) return true;
        return false;
    }

    // ================= 触控 =================

    private void performHaptic() {
        try {
            if (host.hapticEnabled()) performHapticFeedback(android.view.HapticFeedbackConstants.CONTEXT_CLICK);
        } catch (Throwable ignored) { Logs.once("RonovaConstellationView.java:2337", ignored); }
    }

    private void cancelLongPressRun() {
        ui.removeCallbacks(longPressRun);
    }

    private void resetTouch() {
        touchMode = TOUCH_NONE;
        downButton = -1;
        downSigil = -1;
        touchApp = null;
        dragTarget = -1;
        if (dragApp != null) dragApp = null;
        dragBundle.clear();
    }

    private void resetTransient() {
        cancelLongPressRun();
        ui.removeCallbacks(launchRun);
        resetTouch();
        tapApp = null;
        dragApp = null;
        dragTarget = -1;
        switching = false;
        prevElem = -1;
        prevApps = new ArrayList<>();
        prevPos = new float[0][];
        landedPkgs.clear();
        queryPulseT0 = 0;
        imeMoving = false;
        imeAnimFrom = null;
        pendingFrom = null;
        matchPkgs.clear();
        if (searchEt != null && searchEt.length() > 0) searchEt.setText("");
        query = "";
        queryElemMatch = -1;
        if (pactMode) exitPactInternal();
    }

    private void focusSearch() {
        if (pactMode) return;
        searchEt.setVisibility(VISIBLE);
        searchEt.requestFocus();
        ui.removeCallbacks(showImeRun);
        ui.postDelayed(showImeRun, 80);
        invalidate();
    }

    private void hideKeyboard() {
        try {
            InputMethodManager imm = (InputMethodManager) getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) imm.hideSoftInputFromWindow(searchEt.getWindowToken(), 0);
        } catch (Throwable ignored) { Logs.once("RonovaConstellationView.java:2390", ignored); }
    }

    private void tapLaunch(MainActivity.AppInfo a) {
        if (host.tapSuppressed()) return;
        hideKeyboard();
        tapApp = a;
        tapT0 = SystemClock.uptimeMillis();
        performHaptic();
        invalidate();
        ensureAnim();
        ui.removeCallbacks(launchRun);
        ui.postDelayed(launchRun, 90);
    }

    private int hitSigil(float x, float y) {
        float top = switchTop - U(6), bottom = switchTop + U(100);
        if (y < top || y > bottom) return -1;
        int best = -1;
        float bd = Float.MAX_VALUE;
        float lim = Math.max(U(28), U(66) * 0.45f);
        for (int i = 0; i < 7; i++) {
            float d = Math.abs(x - sigilCx[i]);
            if (d <= lim && d < bd) {
                bd = d;
                best = i;
            }
        }
        return best;
    }

    private MainActivity.AppInfo hitStar(float x, float y) {
        ArrayList<MainActivity.AppInfo> apps = elemApps[activeElem];
        if (gridActive()) {
            int cnt = Math.min(imeApps.length, imePts.length);
            MainActivity.AppInfo best = null;
            float bd = U(31) * Math.max(0.72f, imeScale);
            for (int k = 0; k < cnt; k++) {
                int ai = imeApps[k];
                if (ai < 0 || ai >= apps.size()) continue;
                float d = dist(x, y, posX(imePts[k][0]), posY(imePts[k][1]));
                if (d < bd) {
                    bd = d;
                    best = apps.get(ai);
                }
            }
            return best;
        }
        float[][] pos = posNorm[activeElem];
        if (pos == null) return null;
        int n = Math.min(apps.size(), pos.length);
        MainActivity.AppInfo best = null;
        float bd = U(31) * Math.max(0.85f, elemScale[activeElem]);
        for (int i = 0; i < n; i++) {
            float px = posX(pos[i][0]), py = posY(pos[i][1]);
            float d = dist(x, y, px, py);
            if (d < bd) {
                bd = d;
                best = apps.get(i);
            }
        }
        return best;
    }

    private void updateDrag(float x, float y) {
        if (dragApp == null) return;
        if (!dragMoved && dist(x, y, downX, downY) > U(5)) dragMoved = true;
        dragX = x;
        dragY = y;
        int nt = -1;
        float zoneTop = switchTop - U(34), zoneBottom = switchTop + U(100);
        if (y >= zoneTop && y <= zoneBottom) {
            int sg = hitSigil(x, y);
            // 缔约聚合拖动：任意分类印（含当前分类）都可承接；普通拖星改属仍排除当前分类
            if (sg >= 0 && (pactMode || sg != activeElem)) nt = sg;
        }
        if (nt != dragTarget) {
            dragTarget = nt;
            if (nt >= 0) performHaptic();
        }
        invalidate();
        ensureAnim();
    }

    private void finishDrag(float x, float y) {
        updateDrag(x, y);
        MainActivity.AppInfo a = dragApp;
        boolean moved = dragMoved;
        int target = dragTarget;
        ArrayList<MainActivity.AppInfo> bundle = new ArrayList<>(dragBundle);
        boolean wasPact = pactMode;
        resetTouch();
        dragApp = null;
        if (a == null) {
            invalidate();
            return;
        }
        if (!moved) {
            if (!wasPact) {
                enterPactWith(a);
                performHaptic();
            }
            invalidate();
        } else if (target >= 0) {
            if (wasPact) applyBundleTo(bundle, target);
            else assignDrag(a, target);
        } else {
            invalidate();
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        float x = e.getX(), y = e.getY();
        int action = e.getActionMasked();
        switch (action) {
            case MotionEvent.ACTION_DOWN: {
                cancelLongPressRun();
                resetTouch();
                downX = x;
                downY = y;
                downButton = -1;
                downSigil = -1;
                if (tapApp != null) {
                    ui.removeCallbacks(launchRun);
                    tapApp = null;
                }
                if (searchEt.hasFocus()) searchEt.clearFocus();
                if (pactMode) {
                    if (pactAddRect.contains(x, y)) {
                        downButton = 2;
                        touchMode = TOUCH_BUTTON;
                    } else if (pactUninstallRect.contains(x, y)) {
                        downButton = 3;
                        touchMode = TOUCH_BUTTON;
                    } else if (pactCancelRect.contains(x, y)) {
                        downButton = 4;
                        touchMode = TOUCH_BUTTON;
                    }
                }
                if (touchMode != TOUCH_BUTTON) {
                    if (backRect.contains(x, y)) {
                        downButton = 0;
                        touchMode = TOUCH_BUTTON;
                    } else if (settingsRect.contains(x, y)) {
                        downButton = 1;
                        touchMode = TOUCH_BUTTON;
                    } else if (!pactMode && searchRect.contains(x, y)) {
                        touchMode = TOUCH_DONE;
                        focusSearch();
                    } else {
                        int sg = hitSigil(x, y);
                        if (sg >= 0) {
                            downSigil = sg;
                            touchMode = TOUCH_SIGIL;
                        } else {
                            MainActivity.AppInfo st = hitStar(x, y);
                            if (st != null) {
                                touchApp = st;
                                touchMode = TOUCH_STAR;
                                if (!gridActive()) ui.postDelayed(longPressRun, 480);
                            } else {
                                touchMode = TOUCH_PENDING;
                            }
                        }
                    }
                }
                return true;
            }
            case MotionEvent.ACTION_MOVE: {
                if (touchMode == TOUCH_STAR) {
                    float dd = dist(x, y, downX, downY);
                    if (pactMode && dd > U(16) && touchApp != null) {
                        // 缔约态直接拖动：全部已缔约星聚合成一束跟随手指
                        cancelLongPressRun();
                        beginDrag(touchApp, x, y);
                        updateDrag(x, y);
                    } else if (dd > U(14)) {
                        cancelLongPressRun();
                        touchMode = TOUCH_PENDING;
                    }
                } else if (touchMode == TOUCH_SIGIL) {
                    if (dist(x, y, downX, downY) > U(24)) touchMode = TOUCH_DONE;
                } else if (touchMode == TOUCH_BUTTON) {
                    if (dist(x, y, downX, downY) > U(28)) touchMode = TOUCH_DONE;
                } else if (touchMode == TOUCH_PENDING) {
                    float dx = x - downX, dy = y - downY;
                    if (Math.abs(dx) > U(56) && Math.abs(dx) > Math.abs(dy) * 1.4f) {
                        touchMode = TOUCH_DONE;
                        swipeSwitch(dx < 0 ? 1 : -1);
                    }
                } else if (touchMode == TOUCH_DRAG) {
                    updateDrag(x, y);
                }
                return true;
            }
            case MotionEvent.ACTION_UP: {
                cancelLongPressRun();
                if (touchMode == TOUCH_BUTTON && downButton >= 0) {
                    int b = downButton;
                    if (b == 0 && backRect.contains(x, y)) {
                        hideKeyboard();
                        host.onBack();
                    } else if (b == 1 && settingsRect.contains(x, y)) {
                        hideKeyboard();
                        host.onOpenSettings();
                    } else if (b == 2 && pactAddRect.contains(x, y)) {
                        clickPactAdd();
                    } else if (b == 3 && pactUninstallRect.contains(x, y)) {
                        clickPactUninstall();
                    } else if (b == 4 && pactCancelRect.contains(x, y)) {
                        exitPact();
                    }
                } else if (touchMode == TOUCH_SIGIL && downSigil >= 0) {
                    int sg = downSigil;
                    if (hitSigil(x, y) == sg) {
                        if (pactMode) exitPact();
                        switchElement(sg, SWITCH_SIGIL);
                    }
                } else if (touchMode == TOUCH_STAR && touchApp != null) {
                    MainActivity.AppInfo a = touchApp;
                    if (pactMode) togglePact(a);
                    else tapLaunch(a);
                } else if (touchMode == TOUCH_DRAG) {
                    finishDrag(x, y);
                    return true;
                }
                resetTouch();
                invalidate();
                return true;
            }
            case MotionEvent.ACTION_CANCEL: {
                cancelLongPressRun();
                resetTouch();
                dragApp = null;
                invalidate();
                return true;
            }
        }
        return super.onTouchEvent(e);
    }
}