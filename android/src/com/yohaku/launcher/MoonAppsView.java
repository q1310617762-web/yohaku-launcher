package com.yohaku.launcher;

import android.app.AlertDialog;
import android.app.AppOpsManager;
import android.app.usage.UsageStats;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathEffect;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.Process;
import android.os.SystemClock;
import android.text.Editable;
import android.text.InputType;
import android.text.TextPaint;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.util.Log;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;

/**
 * 空月之歌 · MOON 皮肤「全部应用 · 星盘」整页自绘视图。
 *
 * 视觉：星空底 + 中央星盘（中心应用 + 3 个卫星节点）+ 右侧字母星轨
 *      + 下方 5 枚概念站徽记分类按钮 + 居中标题信息区。
 * 交互：点中央/卫星启动；长按弹出「添加到桌面 / 卸载应用」；
 *      右侧字母轨拖动/点选切换章节；底部分类进入该分类最常用应用；
 *      搜索按钮展开居中星图检索；右上角设置；左上角返回/回到全部；
 *      章节/分类/搜索结果多于 4 个应用时用标题下方的左右尖括号翻页。
 *
 * 通用适配：所有坐标按 1600x2560 设计稿等比缩放居中，Hd 随实际屏幕长宽比延伸；
 *          顶栏/底部分类跟随系统栏 inset，搜索输入框为真实 EditText。
 */
@SuppressWarnings("deprecation")
public class MoonAppsView extends FrameLayout {

    public interface Host {
        List<MainActivity.AppInfo> allApps();
        Bitmap iconOf(MainActivity.AppInfo a);
        boolean iconCached(MainActivity.AppInfo a);
        void onLaunch(MainActivity.AppInfo a);
        void onBack();
        void onOpenSettings();
        int onAddTiles(List<MainActivity.AppInfo> apps);
        void onUninstall(List<MainActivity.AppInfo> apps);
        boolean hapticEnabled();
    }

    // ===== 分类 =====
    private static final int CAT_GAME = 0;
    private static final int CAT_MEDIA = 1;
    private static final int CAT_ALL = 2;
    private static final int CAT_TOOL = 3;
    private static final int CAT_SYS = 4;
    private static final String[] CAT_NAMES = {"游戏", "影音", "全部", "工具", "系统"};
    private static final String[] CAT_EN = {"GAME", "MEDIA", "ALL", "TOOLS", "SYSTEM"};
    private static final String[] MEDAL_FILES = {
            "medal_game.png", "medal_media.png", "medal_all.png", "medal_tool.png", "medal_sys.png"};

    // ===== 触摸目标 =====
    private static final int T_NONE = 0;
    private static final int T_HOME = 1;
    private static final int T_SEARCH = 2;
    private static final int T_SETTINGS = 3;
    private static final int T_CAT = 4;
    private static final int T_PREV = 5;
    private static final int T_NEXT = 6;
    private static final int T_CLEAR = 7;
    private static final int T_CENTER = 8;
    private static final int T_SAT = 9;
    private static final int T_RAIL = 10;

    // ===== 颜色 =====
    private static final int C_TEXT = 0xFFEEF2FF;
    private static final int C_SUB = 0xFF8EA3DD;
    private static final int C_DESC = 0xB8C0CEF2;
    private static final int C_GLOW = 0xFFF4F7FF;
    private static final int C_LINE = 0x66B4C8FF;

    private static final class Entry {
        MainActivity.AppInfo app;
        volatile Bitmap icon;
        volatile Bitmap rounded;
        int category;
        float score;
    }

    private static final class LetterGroup {
        String letter;
        final ArrayList<Entry> apps = new ArrayList<>();
        LetterGroup(String l) { letter = l; }
    }

    private static final class StarDot {
        float x, y, r;
        int color;
        boolean sparkle;
    }

    private static final class PatchDot {
        float x, y, size;
        int color;
        boolean sparkle;
        boolean plus;
    }

    private final Host host;
    private final Context ctx;
    private final SharedPreferences prefs;
    private final EditText searchBox;
    private final float density;
    private final float scaledDensity;
    private final int touchSlop;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    // P2-2：卫星节点 glow / 圆盘的 shader 缓存（原点坐标，绘制时平移 canvas，避免每节点每帧新建渐变）
    private Shader satGlowOuter, satGlowOuterPressed, satGlowInner, satGlowInnerPressed;
    private Shader satDiscOuter, satDiscInner;
    private final TextPaint textPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Rect srcRect = new Rect();
    private final RectF dstRect = new RectF();
    private final RectF tmpRect = new RectF();
    private final Path tmpPath = new Path();
    private final Path tmpPath2 = new Path();

    private final Typeface serif = Typeface.create("serif", Typeface.NORMAL);
    private final Typeface serifBold = Typeface.create("serif", Typeface.BOLD);
    private final Typeface sans = Typeface.create("sans-serif", Typeface.NORMAL);
    private final Typeface sansBold = Typeface.create("sans-serif-medium", Typeface.NORMAL);

    private final PathEffect dash2_8 = new DashPathEffect(new float[]{2f, 8f}, 0f);
    private final PathEffect dash2_16 = new DashPathEffect(new float[]{2f, 16f}, 0f);
    private final PathEffect dash1_7 = new DashPathEffect(new float[]{1.2f, 7f}, 0f);
    private final PathEffect dash3_10 = new DashPathEffect(new float[]{3f, 10f}, 0f);
    private final PathEffect dash150_24 = new DashPathEffect(new float[]{150f, 24f, 14f, 24f}, 0f);

    // ===== 数据 =====
    private final ArrayList<Entry> allEntries = new ArrayList<>();
    private final ArrayList<LetterGroup> groups = new ArrayList<>();
    private final ArrayList<Entry> categoryApps = new ArrayList<>();
    private final ArrayList<Entry> searchApps = new ArrayList<>();
    private final ArrayList<Entry> emptyList = new ArrayList<>();
    private final Map<String, Integer> localCounts = new HashMap<>();
    private final Map<String, Float> sysUsage = new HashMap<>();
    private final Bitmap[] medals = new Bitmap[5];
    private boolean assetsLoaded = false;
    private boolean built = false;
    private boolean firstBuild = true;
    private boolean queryDirty = false;
    private long lastUsageQueryAt = 0L;
    private boolean usageQueried = false;
    private boolean usageDirty = false;
    private long dataSig = Long.MIN_VALUE;

    // ===== 轨道布局参数（1600 宽设计坐标）=====
    private static final int INNER_SLOTS = 9;
    private static final int OUTER_SLOTS = 11;
    private static final float INNER_ORBIT_R = 442f;
    private static final float OUTER_ORBIT_R = 640f;
    private static final float INNER_PHI_STEP = 27.5f;
    private static final float OUTER_PHI_STEP = 21f;
    private static final float INNER_NODE_R = 84f;
    private static final float OUTER_NODE_R = 68f;

    private String query = "";
    private boolean searchMode = false;
    /** 临时卡顿诊断开关：Logcat 过滤 MoonPerf 看各段耗时 */
    private static final boolean PERF = false; // 切页性能日志开关，排查卡顿时再开
    private static final String TAGP = "MoonPerf";
    private int activeCategory = CAT_ALL;
    private int letterIdx = 0;
    private int letterPage = 0;
    /** 右侧字母轨固定底座：拼音首字母用不到 I / U / V，23 个字母 + # 共 24 列 */
    private static final String RAIL_BASE = "ABCDEFGHJKLMNOPQRSTWXYZ#";
    private final char[] railSet = new char[27];
    private int railSetN = 0;
    private float railBandTop = 0f;
    private float railBandBottom = 0f;
    private int catPage = 0;
    private int searchPage = 0;
    private String activeLetter = "";
    private int totalApps = 0;

    // ===== 几何（设计坐标，1600 宽，Hd 高）=====
    private float s = 1f;
    private float offX = 0f;
    private float Hd = 2560f;
    private float insetTopD = 0f;
    private float insetBottomD = 0f;
    private float insetImeD = 0f;
    private int insetTopPx = 0, insetBottomPx = 0, insetImePx = 0;
    private float topbarTop = 136f;
    private float topbarBottom = 224f;
    private float dialCY = 940f;
    private float infoTop = 1418f;
    private float catTop = 2066f;
    private int warmRetry = 0;
    private int warmRetryB = 0;
    private final RectF backdropDst = new RectF();
    private final java.util.concurrent.ExecutorService iconExec =
            java.util.concurrent.Executors.newFixedThreadPool(2);
    private volatile boolean iconFlushPosted = false;
    private float footBase = 2420f;
    private float railRight = 42f;
    private float railLeft = 1382f;
    private float railTop = 636f;
    private float searchInputTop = 320f;
    private float searchUnderlineY = 446f;
    private float searchHintBase = 490f;
    private final RectF editRectD = new RectF(590f, 320f, 1010f, 430f);
    private boolean layoutValid = false;

    // ===== 横屏自适应（竖屏下全部保持原值，渲染结果与之前逐像素一致）=====
    private boolean land = false;
    private float dialCX = 800f;          // 星盘中心 X（竖屏 800）
    private float dialK = 1f;             // 星盘整体缩放（竖屏 1）
    private float capCX = 800f;           // 说明文字 / 翻页箭头中心
    private float capBaseY = 0f;
    private float arrowCX = 800f, arrowY = 0f, arrowDX = 272f, arrowHitDX = 48f, arrowHitDY = 52f;
    private float infoCX = 800f;
    private float infoTitleBase = 0f;
    private float infoSubBase = 0f;
    private float infoTitleSize = 74f;
    private float infoTitleMinSp = 23f;
    private float infoTitleMaxW = 1260f;
    private float infoSubMaxW = 1320f;
    private float infoAvailW = 1480f;
    private float landCatCY = 0f;         // 横屏分类行圆心 Y
    private float footCX = 800f;
    private float footMaxW = 1320f;
    private float searchCX = 800f;
    private float searchLabelBase = 0f;
    private float searchUnderW = 460f;
    private float searchIconX = 541f;
    private float searchClearX = 1055f;
    private float searchMidY = 0f;
    private float searchHintMaxW = 1180f;

    // ===== 背景装饰 =====
    private final ArrayList<StarDot> bgStars = new ArrayList<>();
    private final ArrayList<StarDot> bgSparkles = new ArrayList<>();
    private final ArrayList<PatchDot> leftPatch = new ArrayList<>();
    private final ArrayList<PatchDot> rightPatch = new ArrayList<>();
    private float decorHd = -1f;
    private float decorInsetBottom = -1f;
    private float decorTopbar = -1f;
    private Shader bgLinear;
    private Shader bgGlowCenter;
    private Shader bgGlowTL;
    private Shader bgGlowBR;
    private Shader haloShader;
    private Bitmap backdrop;
    private String backdropKey = "";
    private final Paint bitmapPaint = new Paint();
    private final PorterDuffColorFilter medalFilterNormal =
            new PorterDuffColorFilter(0xFFD4DFFF, PorterDuff.Mode.SRC_IN);
    private final PorterDuffColorFilter medalFilterActive =
            new PorterDuffColorFilter(0xFFF2F6FF, PorterDuff.Mode.SRC_IN);
    private final PorterDuffColorFilter medalFilterCore =
            new PorterDuffColorFilter(0xFFE4ECFF, PorterDuff.Mode.SRC_IN);

    // ===== 动画 / 按压 =====
    private boolean paneShown = false;
    private float animPhase = 0f;
    private int downTarget = T_NONE;
    private int pressedTarget = T_NONE;
    private int downCat = 0;
    private float downXD = 0f, downYD = 0f;
    private boolean moved = false;
    private boolean longPressed = false;
    private boolean railDragging = false;
    private Entry downEntry = null;
    private Entry pressedEntry = null;
    private int downSat = -1;
    private boolean settingText = false;

    private final Runnable pulseRunnable = new Runnable() {
        @Override public void run() {
            if (!paneShown || !isShown() || getWindowVisibility() != VISIBLE) return;
            animPhase += 0.045f;
            if (animPhase > 1f) animPhase -= 1f;
            invalidate();
            postDelayed(this, 85);
        }
    };

    private final Runnable longPressRunnable = new Runnable() {
        @Override public void run() {
            if (moved || longPressed || downEntry == null) return;
            longPressed = true;
            pressedEntry = null;
            pressedTarget = T_NONE;
            if (host.hapticEnabled()) {
                try { performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); } catch (Throwable ignored) { Logs.once("MoonAppsView.java:326", ignored); }
            }
            invalidate();
            showAppMenu(downEntry);
        }
    };

    private final Comparator<Entry> SCORE_SORT = new Comparator<Entry>() {
        @Override public int compare(Entry a, Entry b) {
            int sc = Float.compare(b.score, a.score);
            if (sc != 0) return sc;
            String la = a.app != null && a.app.label != null ? a.app.label : "";
            String lb = b.app != null && b.app.label != null ? b.app.label : "";
            return la.compareToIgnoreCase(lb);
        }
    };

    public MoonAppsView(Context context, Host host) {
        super(context);
        this.ctx = context;
        this.host = host;
        this.prefs = context.getSharedPreferences("yohaku_moon_apps", Context.MODE_PRIVATE);
        this.density = context.getResources().getDisplayMetrics().density;
        this.scaledDensity = context.getResources().getDisplayMetrics().scaledDensity;
        this.touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        setWillNotDraw(false);
        setClickable(true);
        // 实底：即使离屏底图还没就位，也绝不让桌面壁纸透上来
        setBackgroundColor(0xFF05071A);

        searchBox = new EditText(context);
        searchBox.setBackground(null);
        searchBox.setSingleLine(true);
        searchBox.setHint("搜索应用");
        searchBox.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        searchBox.setImeOptions(EditorInfo.IME_ACTION_SEARCH | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        searchBox.setGravity(Gravity.CENTER);
        searchBox.setPadding(0, 0, 0, 0);
        searchBox.setIncludeFontPadding(false);
        searchBox.setVisibility(GONE);
        searchBox.setFocusable(true);
        searchBox.setFocusableInTouchMode(true);
        searchBox.setTextColor(C_TEXT);
        searchBox.setHintTextColor(0x668EA3DD);
        searchBox.setTypeface(serif);
        searchBox.setTextSize(TypedValue.COMPLEX_UNIT_PX, 88f * s);
        searchBox.setLetterSpacing(0.06f);
        searchBox.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                if (settingText) return;
                setQuery(s == null ? "" : s.toString());
            }
        });
        searchBox.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE) {
                hideKeyboard();
                if (searchMode && !searchApps.isEmpty()) {
                    launchEntry(searchApps.get(0));
                }
                return true;
            }
            return false;
        });
        addView(searchBox, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        loadLocalCounts();
    }

    public EditText getSearchBox() {
        return searchBox;
    }

    /** 预热：空闲时先把应用条目、图标圆角位图与分类/检索列表算好，首次进页不再现算卡一下 */
    public void warmUp() {
        if (built) return;
        List<MainActivity.AppInfo> apps = host.allApps();
        if (apps == null || apps.isEmpty()) {
            // 应用列表还没扫完：稍后重试，别把 rebuild 留到用户进页那一刻
            if (warmRetry < 24) {
                warmRetry++;
                postDelayed(this::warmUp, 300);
            }
            return;
        }
        warmRetry = 0;
        rebuild();
        // 条目建好后立刻把静态底图也画好（此时视图应已布局，拿得到尺寸）
        post(this::warmBackdrop);
    }

    /** 预热静态底图：把星盘背景先画进离屏位图，进页首帧少一大块绘制开销 */
    public void warmBackdrop() {
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) {
            if (warmRetryB < 20) {
                warmRetryB++;
                postDelayed(this::warmBackdrop, 200);
            }
            return;
        }
        warmRetryB = 0;
        if (PERF) Log.d(TAGP, "warmBackdrop w=" + w + " h=" + h + " built=" + built);
        ensureBackdrop(w, h);
    }

    // ===================== 对外接口 =====================

    public void setSystemInsets(int top, int bottom, int ime) {
        top = Math.max(0, top);
        bottom = Math.max(0, bottom);
        ime = Math.max(0, ime);
        long _ts = PERF ? SystemClock.uptimeMillis() : 0L;
        // 数值没变就直接返回：避免进页瞬间再跑一遍几何/底图重建
        if (top == insetTopPx && bottom == insetBottomPx && ime == insetImePx && layoutValid) return;
        insetTopPx = top;
        insetBottomPx = bottom;
        insetImePx = ime;
        if (PERF) Log.d(TAGP, "setInsets top=" + top + " bottom=" + bottom + " ime=" + ime
                + " w=" + getWidth() + " h=" + getHeight());
        if (getWidth() > 0 && getHeight() > 0) {
            updateGeometry(getWidth(), getHeight());
            requestLayout();
            invalidate();
            if (PERF) Log.d(TAGP, "setInsets done " + (SystemClock.uptimeMillis() - _ts) + "ms");
        }
    }

    /** 由 MainActivity 在页面显示时调用 */
    public void onPaneShown() {
        long t0 = PERF ? SystemClock.uptimeMillis() : 0L;
        paneShown = true;
        if (!built) {
            rebuild();
            if (PERF) Log.d(TAGP, "onPaneShown rebuild " + (SystemClock.uptimeMillis() - t0) + "ms notBuilt");
        } else if (usageDirty) {
            // 从应用返回只重排分数，避免重新查询 UsageStats / 重裁切所有图标造成进入掉帧
            usageDirty = false;
            resortExisting();
        }
        invalidate();
        syncPulse();
    }

    /** 由 MainActivity 在返回桌面时调用 */
    public void onPaneHidden() {
        paneShown = false;
        removeCallbacks(longPressRunnable);
        syncPulse();
        resetTouch();
        hideKeyboard();
        if (searchBox != null) {
            searchBox.clearFocus();
            if (searchBox.length() > 0) {
                searchBox.setText("");
            }
        }
        if (searchMode) {
            searchMode = false;
            query = "";
            searchApps.clear();
            searchPage = 0;
            if (searchBox != null) searchBox.setVisibility(GONE);
            if (getWidth() > 0 && getHeight() > 0) updateGeometry(getWidth(), getHeight());
            requestLayout();
        }
        invalidate();
    }

    public void setQuery(String q) {
        String nq = q == null ? "" : q.trim();
        if (!built) {
            query = nq;
            return;
        }
        if (nq.equals(query)) return;
        query = nq;
        queryDirty = true;
        if (!query.isEmpty() && !searchMode) {
            searchMode = true;
            if (getWidth() > 0 && getHeight() > 0) updateGeometry(getWidth(), getHeight());
            if (searchBox != null) searchBox.setVisibility(VISIBLE);
            requestLayout();
        }
        searchPage = 0;
        rebuildSearchList();
        invalidate();
    }

    public void refreshData() {
        if (!built) {
            rebuild();
            queryDirty = false;
            invalidate();
            return;
        }
        if (queryDirty) {
            queryDirty = false;
            searchPage = 0;
            rebuildSearchList();
            invalidate();
            return;
        }
        // 应用集合未变时不重建图标与 UsageStats；只有安装/卸载/改名等才全量重建
        long sig = computeDataSig(host.allApps());
        if (sig != dataSig) {
            rebuild();
            invalidate();
            return;
        }
        if (usageDirty) {
            usageDirty = false;
            resortExisting();
        }
        invalidate();
    }

    private long computeDataSig(List<MainActivity.AppInfo> apps) {
        long h = 1125899906842597L;
        if (apps != null) {
            for (MainActivity.AppInfo a : apps) {
                if (a == null) continue;
                h = 31L * h + (a.pkg == null ? 0 : a.pkg.hashCode());
                h = 31L * h + (a.label == null ? 0 : a.label.hashCode());
            }
            h = 31L * h + apps.size();
        }
        return h;
    }

    /** 仅重排已有 Entry 的分数（本地启动次数变化后），不重查系统用量、不重建图标 */
    private void resortExisting() {
        for (Entry e : allEntries) e.score = scoreOf(e.app);
        for (LetterGroup g : groups) Collections.sort(g.apps, SCORE_SORT);
        rebuildCategoryList();
        rebuildSearchList();
        catPage = clampPage(catPage, categoryApps);
        letterPage = clampPageForLetter();
        searchPage = clampPage(searchPage, searchApps);
    }

    /** 返回键：先退出搜索，再退出分类，最后交回桌面 */
    public boolean handleBack() {
        if (searchMode) {
            exitSearchMode();
            return true;
        }
        if (activeCategory != CAT_ALL) {
            selectCategory(CAT_ALL);
            return true;
        }
        return false;
    }

    // ===================== 数据 =====================

    private void loadLocalCounts() {
        try {
            Map<String, ?> all = prefs.getAll();
            if (all == null) return;
            for (Map.Entry<String, ?> en : all.entrySet()) {
                String k = en.getKey();
                if (k != null && k.startsWith("c_") && en.getValue() instanceof Number) {
                    localCounts.put(k.substring(2), ((Number) en.getValue()).intValue());
                }
            }
        } catch (Throwable ignored) { Logs.once("MoonAppsView.java:594", ignored); }
    }

    private void rebuild() {
        long _tr = PERF ? SystemClock.uptimeMillis() : 0L;
        allEntries.clear();
        groups.clear();
        ensureAssets();
        List<MainActivity.AppInfo> apps = host.allApps();
        dataSig = computeDataSig(apps);
        totalApps = apps == null ? 0 : apps.size();
        long _tu = PERF ? SystemClock.uptimeMillis() : 0L;
        refreshSystemUsageIfNeeded();
        if (PERF) Log.d(TAGP, "  usage " + (SystemClock.uptimeMillis() - _tu) + "ms");
        long _ti = PERF ? SystemClock.uptimeMillis() : 0L;

        HashMap<String, LetterGroup> groupMap = new HashMap<>();
        if (apps != null) {
            for (MainActivity.AppInfo a : apps) {
                if (a == null || a.label == null) continue;
                Entry e = new Entry();
                e.app = a;
                // 图标已缓存就当场裁圆（很快）；未缓存（冷启动首次）甩到后台线程，
                // 否则 79 个应用要 2 秒，进页会直接冻住
                if (host.iconCached(a)) {
                    e.icon = safeIcon(a);
                    e.rounded = makeRoundedIcon(e.icon);
                } else {
                    queueIcon(e, a);
                }
                e.category = classify(a);
                e.score = scoreOf(a);
                allEntries.add(e);
                String initial = a.initial == null ? "" : a.initial.trim().toUpperCase(Locale.ROOT);
                if (initial.isEmpty()) initial = "#";
                LetterGroup g = groupMap.get(initial);
                if (g == null) {
                    g = new LetterGroup(initial);
                    groupMap.put(initial, g);
                    groups.add(g);
                }
                g.apps.add(e);
            }
        }
        for (LetterGroup g : groups) Collections.sort(g.apps, SCORE_SORT);
        if (PERF) Log.d(TAGP, "  icons " + (SystemClock.uptimeMillis() - _ti) + "ms n=" + allEntries.size());

        if (firstBuild) {
            firstBuild = false;
            String saved = prefs.getString("letter", "");
            int idx = -1;
            for (int i = 0; i < groups.size(); i++) {
                if (groups.get(i).letter.equals(saved)) { idx = i; break; }
            }
            if (idx < 0) {
                float best = -1f;
                idx = 0;
                for (int i = 0; i < groups.size(); i++) {
                    for (Entry e : groups.get(i).apps) {
                        if (e.score > best) { best = e.score; idx = i; }
                    }
                }
            }
            letterIdx = groups.isEmpty() ? 0 : Math.max(0, Math.min(groups.size() - 1, idx));
        } else {
            int idx = findGroup(activeLetter);
            if (idx >= 0) letterIdx = idx;
            if (groups.isEmpty()) letterIdx = 0;
            else letterIdx = Math.max(0, Math.min(groups.size() - 1, letterIdx));
        }
        updateActiveLetter();
        buildRailSet();

        rebuildCategoryList();
        rebuildSearchList();
        catPage = clampPage(catPage, categoryApps);
        letterPage = clampPageForLetter();
        searchPage = clampPage(searchPage, searchApps);
        built = true;
        if (PERF) Log.d(TAGP, "rebuild " + (SystemClock.uptimeMillis() - _tr) + "ms apps=" + totalApps);
    }

    /** 后台补图标：取图标 + 裁圆，完成后回主线程刷新，避免进页时同步等 PM 两秒 */
    private void queueIcon(Entry e, MainActivity.AppInfo a) {
        final Entry target = e;
        iconExec.execute(() -> {
            Bitmap b = safeIcon(a);
            Bitmap r = makeRoundedIcon(b);
            if (b == null && r == null) return;
            target.icon = b;
            target.rounded = r;
            if (iconFlushPosted) return;
            iconFlushPosted = true;
            postDelayed(() -> {
                iconFlushPosted = false;
                invalidate();
            }, 120);
        });
    }

    private Bitmap safeIcon(MainActivity.AppInfo a) {
        try {
            Bitmap b = host.iconOf(a);
            if (b != null) return b;
        } catch (Throwable ignored) { Logs.once("MoonAppsView.java:698", ignored); }
        try {
            android.graphics.drawable.Drawable d = ctx.getPackageManager().getApplicationIcon(a.pkg);
            if (d != null) {
                int w = Math.max(1, d.getIntrinsicWidth());
                int h = Math.max(1, d.getIntrinsicHeight());
                Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                Canvas c = new Canvas(b);
                d.setBounds(0, 0, w, h);
                d.draw(c);
                return b;
            }
        } catch (Throwable ignored) { Logs.once("MoonAppsView.java:710", ignored); }
        return null;
    }

    /** 启动器图标（可能非正方形）→ 预裁切圆角方图，绘制时直接 drawBitmap，避免每帧 clipPath */
    private Bitmap makeRoundedIcon(Bitmap src) {
        if (src == null) return null;
        try {
            int bw = src.getWidth(), bh = src.getHeight();
            if (bw <= 0 || bh <= 0) return null;
            int side = Math.min(bw, bh);
            int left = (bw - side) / 2;
            int top = (bh - side) / 2;
            final int out = 256;
            Bitmap outBmp = Bitmap.createBitmap(out, out, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(outBmp);
            float r = out * 0.24f;
            RectF dst = new RectF(0f, 0f, out, out);
            Path p = new Path();
            p.addRoundRect(dst, r, r, Path.Direction.CW);
            c.save();
            c.clipPath(p);
            Paint pnt = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
            Rect srect = new Rect(left, top, left + side, top + side);
            c.drawBitmap(src, srect, dst, pnt);
            c.restore();
            return outBmp;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private void updateActiveLetter() {
        activeLetter = (!groups.isEmpty() && letterIdx >= 0 && letterIdx < groups.size())
                ? groups.get(letterIdx).letter : "";
    }

    private int findGroup(String letter) {
        if (letter == null) return -1;
        for (int i = 0; i < groups.size(); i++) {
            if (groups.get(i).letter.equals(letter)) return i;
        }
        return -1;
    }

    private void rebuildCategoryList() {
        categoryApps.clear();
        if (activeCategory != CAT_ALL) {
            for (Entry e : allEntries) {
                if (e.category == activeCategory) categoryApps.add(e);
            }
            Collections.sort(categoryApps, SCORE_SORT);
        }
        catPage = clampPage(catPage, categoryApps);
    }

    private void rebuildSearchList() {
        searchApps.clear();
        if (query.isEmpty()) {
            searchPage = 0;
            return;
        }
        String q = query.toLowerCase(Locale.ROOT);
        for (Entry e : allEntries) {
            String label = e.app.label == null ? "" : e.app.label.toLowerCase(Locale.ROOT);
            String pkg = e.app.pkg == null ? "" : e.app.pkg.toLowerCase(Locale.ROOT);
            if (label.contains(q) || pkg.contains(q)) searchApps.add(e);
        }
        Collections.sort(searchApps, new Comparator<Entry>() {
            @Override public int compare(Entry a, Entry b) {
                String la = a.app.label == null ? "" : a.app.label.toLowerCase(Locale.ROOT);
                String lb = b.app.label == null ? "" : b.app.label.toLowerCase(Locale.ROOT);
                boolean ea = la.equals(q), eb = lb.equals(q);
                if (ea != eb) return ea ? -1 : 1;
                boolean sa = la.startsWith(q), sb = lb.startsWith(q);
                if (sa != sb) return sa ? -1 : 1;
                return SCORE_SORT.compare(a, b);
            }
        });
        searchPage = clampPage(searchPage, searchApps);
    }

    // ===== 分类判定（系统 category + 名称/包名关键词 + 系统标记，全设备通用） =====

    private int classify(MainActivity.AppInfo a) {
        String label = a.label == null ? "" : a.label;
        String pkg = a.pkg == null ? "" : a.pkg;
        String pl = pkg.toLowerCase(Locale.ROOT);
        String ll = label.toLowerCase(Locale.ROOT);
        int acat = ApplicationInfo.CATEGORY_UNDEFINED;
        int flags = 0;
        try {
            ApplicationInfo ai = ctx.getPackageManager().getApplicationInfo(pkg, 0);
            acat = ai.category;
            flags = ai.flags;
        } catch (Throwable ignored) { Logs.once("MoonAppsView.java:805", ignored); }

        if (acat == ApplicationInfo.CATEGORY_GAME || isGameText(ll, pl)) return CAT_GAME;
        // 相机/设置/安全中心等即使系统给了 image 分类，也优先归入系统
        if (isSystemPriorityText(ll, pl)) return CAT_SYS;
        if (acat == ApplicationInfo.CATEGORY_AUDIO || acat == ApplicationInfo.CATEGORY_VIDEO
                || acat == ApplicationInfo.CATEGORY_IMAGE || isMediaText(ll, pl)) return CAT_MEDIA;
        boolean sysFlag = (flags & (ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0;
        if (sysFlag || isSystemText(ll, pl)) return CAT_SYS;
        return CAT_TOOL;
    }

    private boolean has(String text, String... keys) {
        for (String k : keys) if (text.contains(k)) return true;
        return false;
    }

    private boolean isGameText(String ll, String pl) {
        return has(ll, "原神", "星穹铁道", "崩坏", "绝区零", "明日方舟", "王者荣耀", "和平精英", "永恒世界", "月光·阿西西", "月光阿西西", "碧蓝航线", "鸣潮", "白银之城")
                || has(pl, "genshin", "yuanshen", "starrail", "honkai", "arknights", "zenless", "eternum", "axixi", "wuthering", "silverpalace");
    }

    private boolean isSystemPriorityText(String ll, String pl) {
        return has(ll, "相机", "设置", "安全中心", "电话", "短信", "联系人", "时钟", "日历", "天气", "录音机", "指南针")
                || has(pl, "com.android.camera", "com.android.settings", "systemmanager", "safecenter", "deskclock", "dialer", "com.android.mms");
    }

    private boolean isMediaText(String ll, String pl) {
        return has(ll, "哔哩哔哩", "抖音", "快手", "腾讯视频", "爱奇艺", "优酷", "芒果", "网易云音乐", "qq音乐", "酷狗", "酷我", "音乐", "视频", "影视", "播放器", "直播", "动漫", "漫画", "相册", "图库", "电台", "播客")
                || has(pl, "bilibili", "aweme", "douyin", "kuaishou", "qqlive", "iqiyi", "youku", "mgtv", "cloudmusic", "kugou", "kuwo", "agefans", "music");
    }

    private boolean isSystemText(String ll, String pl) {
        return has(ll, "系统更新", "手机管家", "超级互联", "超级文件")
                || has(pl, "com.android.", "hyperconnect", "hyperfile", "hihonor", "lenovo");
    }

    // ===== 使用频率 =====

    private float scoreOf(MainActivity.AppInfo a) {
        float sc = priorOf(a);
        if (a.pkg != null) {
            Integer c = localCounts.get(a.pkg);
            if (c != null) sc += c * 12f;
            Float us = sysUsage.get(a.pkg);
            if (us != null) sc += us;
        }
        return sc;
    }

    private float priorOf(MainActivity.AppInfo a) {
        String ll = a.label == null ? "" : a.label.toLowerCase(Locale.ROOT);
        String pl = a.pkg == null ? "" : a.pkg.toLowerCase(Locale.ROOT);
        String both = ll + " " + pl;
        if (has(both, "原神", "genshin", "yuanshen")) return 100f;
        if (has(both, "星穹铁道", "starrail", "honkai")) return 92f;
        if (has(both, "微信", "wechat")) return 98f;
        if (has(both, "qq")) return 90f;
        if (has(both, "哔哩哔哩", "bilibili")) return 96f;
        if (has(both, "抖音", "aweme", "douyin")) return 94f;
        if (has(both, "明日方舟", "arknights")) return 86f;
        if (has(both, "白银之城", "silverpalace")) return 86f;
        if (has(both, "百度网盘", "baidunetdisk")) return 90f;
        if (has(both, "网易云音乐", "cloudmusic")) return 86f;
        if (has(both, "qq音乐", "qqmusic")) return 84f;
        if (has(both, "腾讯视频", "qqlive")) return 84f;
        if (has(both, "爱奇艺", "iqiyi", "qiyi")) return 78f;
        if (has(both, "快手", "kuaishou")) return 80f;
        if (has(both, "优酷", "youku")) return 74f;
        if (has(both, "小红", "xiaohongshu")) return 86f;
        if (has(both, "享做笔记", "xiangzuo")) return 84f;
        if (has(both, "小黑盒", "xiaoheihe")) return 70f;
        if (has(both, "永恒世界", "eternum")) return 72f;
        if (has(both, "月光", "axixi")) return 66f;
        if (has(both, "age动漫", "agefans")) return 74f;
        if (has(both, "yukihub")) return 58f;
        if (has(both, "酷狗", "kugou")) return 78f;
        if (has(both, "讯飞输入法", "iflytek")) return 66f;
        if (has(both, "超级文件", "hyperfile")) return 62f;
        if (has(both, "超级互联", "hyperconnect")) return 58f;
        if (has(both, "安全中心", "safecenter")) return 74f;
        if (has(both, "相机", "camera")) return 76f;
        if (has(both, "相册", "gallery")) return 68f;
        if (has(both, "设置", "settings")) return 60f;
        if (has(both, "deepseek")) return 56f;
        if (has(both, "wallpaper")) return 54f;
        if (has(both, "潮汐", "tide")) return 52f;
        if (has(both, "小黑盒")) return 70f;
        if (has(both, "时钟", "clock")) return 50f;
        if (has(both, "日历", "calendar")) return 48f;
        if (has(both, "计算器", "calculator")) return 46f;
        if (has(both, "高德", "amap")) return 70f;
        if (has(both, "百度地图")) return 65f;
        if (has(both, "微博", "weibo")) return 78f;
        if (has(both, "今日头条")) return 60f;
        return 5f;
    }

    private boolean hasUsageAccess() {
        try {
            AppOpsManager ops = (AppOpsManager) ctx.getSystemService(Context.APP_OPS_SERVICE);
            if (ops == null) return false;
            int mode = ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,
                    Process.myUid(), ctx.getPackageName());
            return mode == AppOpsManager.MODE_ALLOWED;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private void refreshSystemUsageIfNeeded() {
        long now = System.currentTimeMillis();
        if (usageQueried && now - lastUsageQueryAt < 60000L) return;
        usageQueried = true;
        lastUsageQueryAt = now;
        sysUsage.clear();
        try {
            if (!hasUsageAccess()) return;
            UsageStatsManager usm = (UsageStatsManager) ctx.getSystemService(Context.USAGE_STATS_SERVICE);
            if (usm == null) return;
            List<UsageStats> list = usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY,
                    now - 7L * 24L * 3600L * 1000L, now);
            if (list == null) return;
            Map<String, Long> sum = new HashMap<>();
            for (UsageStats st : list) {
                if (st == null || st.getPackageName() == null) continue;
                Long prev = sum.get(st.getPackageName());
                sum.put(st.getPackageName(), (prev == null ? 0L : prev) + Math.max(0L, st.getTotalTimeInForeground()));
            }
            for (Map.Entry<String, Long> en : sum.entrySet()) {
                float minutes = en.getValue() / 60000f;
                if (minutes > 0f) sysUsage.put(en.getKey(), Math.min(600f, minutes));
            }
        } catch (Throwable ignored) { Logs.once("MoonAppsView.java:938", ignored); }
    }

    // ===================== 页面状态 =====================

    private List<Entry> activeList() {
        if (searchMode) return searchApps;
        if (activeCategory != CAT_ALL) return categoryApps;
        if (letterIdx >= 0 && letterIdx < groups.size()) return groups.get(letterIdx).apps;
        return emptyList;
    }

    private int getPage() {
        if (searchMode) return searchPage;
        if (activeCategory != CAT_ALL) return catPage;
        return letterPage;
    }

    private void setPage(int p) {
        if (searchMode) searchPage = p;
        else if (activeCategory != CAT_ALL) catPage = p;
        else letterPage = p;
    }

    /** 每页容量：分类页无字母轨，用内 9 + 外 11 = 20 个卫星 + 中心（共 21 个应用，分类内应用一屏覆盖）；
     *  字母主视图有右侧字母轨、检索页有顶部搜索栏，保留内圈 9 个卫星 + 中心（共 10 个/页）。 */
    private int pageCapacity() {
        if (!searchMode && activeCategory != CAT_ALL) return 1 + INNER_SLOTS + OUTER_SLOTS;
        return 1 + INNER_SLOTS;
    }

    private int pageCountFor(List<Entry> list) {
        int cap = pageCapacity();
        return Math.max(1, (list.size() + cap - 1) / cap);
    }

    private int pageCount() {
        return pageCountFor(activeList());
    }

    private int clampPage(int page, List<Entry> list) {
        int pc = pageCountFor(list);
        return Math.max(0, Math.min(pc - 1, page));
    }

    private int clampPageForLetter() {
        if (groups.isEmpty() || letterIdx < 0 || letterIdx >= groups.size()) return 0;
        return clampPage(letterPage, groups.get(letterIdx).apps);
    }

    private Entry pageEntry(int slot) {
        List<Entry> list = activeList();
        int idx = getPage() * pageCapacity() + slot;
        if (idx >= 0 && idx < list.size()) return list.get(idx);
        return null;
    }

    /** 当前页卫星数量（不含中心），最多 20 个（分类页）或 9 个（主视图/检索页） */
    private int satCountOnPage() {
        List<Entry> list = activeList();
        int cap = pageCapacity();
        int off = getPage() * cap;
        int remain = list.size() - off - 1;
        return Math.max(0, Math.min(cap - 1, remain));
    }

    /** 对称排列角度（度，0=正上方，顺时针为正）：奇数含顶部 0°，偶数只排左右对称的角 */
    private static float symmetricPhi(int count, int idx, float step) {
        if (count <= 0 || idx < 0 || idx >= count) return 0f;
        if ((count & 1) == 1) {
            if (idx == 0) return 0f;
            idx -= 1;
        }
        int pair = idx / 2;
        int sign = (idx & 1) == 0 ? -1 : 1;
        return sign * step * (pair + 1);
    }

    private float satPhi(int satCount, int idx) {
        if (idx < INNER_SLOTS) {
            return symmetricPhi(Math.min(satCount, INNER_SLOTS), idx, INNER_PHI_STEP);
        }
        int outerCount = satCount - INNER_SLOTS;
        return symmetricPhi(outerCount, idx - INNER_SLOTS, OUTER_PHI_STEP);
    }

    private float satOrbitR(int idx) {
        return idx < INNER_SLOTS ? INNER_ORBIT_R : OUTER_ORBIT_R;
    }

    private float satX(int satCount, int idx) {
        double rad = Math.toRadians(satPhi(satCount, idx));
        return 800f + satOrbitR(idx) * (float) Math.sin(rad);
    }

    private float satY(int satCount, int idx) {
        double rad = Math.toRadians(satPhi(satCount, idx));
        return dialCY - satOrbitR(idx) * (float) Math.cos(rad);
    }

    private void changePage(int delta) {
        int pc = pageCount();
        if (pc <= 1) return;
        int np = getPage() + delta;
        if (np < 0 || np >= pc) return;
        setPage(np);
        if (host.hapticEnabled()) {
            try { performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); } catch (Throwable ignored) { Logs.once("MoonAppsView.java:1045", ignored); }
        }
        invalidate();
    }

    private void jumpLetter(int idx) {
        if (idx < 0 || idx >= groups.size()) return;
        if (idx == letterIdx && letterPage == 0) return;
        letterIdx = idx;
        letterPage = 0;
        updateActiveLetter();
        prefs.edit().putString("letter", activeLetter).apply();
        if (host.hapticEnabled()) {
            try { performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); } catch (Throwable ignored) { Logs.once("MoonAppsView.java:1058", ignored); }
        }
        invalidate();
    }

    private void selectCategory(int cat) {
        if (cat < 0 || cat >= 5) return;
        if (searchMode) exitSearchMode();
        boolean changed = activeCategory != cat;
        activeCategory = cat;
        if (cat == CAT_ALL) {
            letterPage = clampPageForLetter();
        } else {
            catPage = 0;
            rebuildCategoryList();
        }
        if (host.hapticEnabled()) {
            try { performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); } catch (Throwable ignored) { Logs.once("MoonAppsView.java:1075", ignored); }
        }
        if (changed) invalidate();
    }

    private void launchEntry(Entry e) {
        if (e == null || e.app == null) return;
        if (host.hapticEnabled()) {
            try { performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); } catch (Throwable ignored) { Logs.once("MoonAppsView.java:1083", ignored); }
        }
        String pkg = e.app.pkg;
        if (pkg != null) {
            noteLaunch(pkg);
            e.score += 12f;
            usageDirty = true;
        }
        host.onLaunch(e.app);
    }

    /** 计入本地启动次数（星盘页与桌面周星座共用同一份计数，存 yohaku_moon_apps 的 c_ 前缀键） */
    public void noteLaunch(String pkg) {
        if (pkg == null || pkg.isEmpty()) return;
        int c = localCounts.containsKey(pkg) ? localCounts.get(pkg) : 0;
        c++;
        localCounts.put(pkg, c);
        prefs.edit().putInt("c_" + pkg, c).apply();
        usageDirty = true;
    }

    /**
     * 桌面周星座：按使用频率取常用应用 Top N
     * （近 7 天系统前台时长 + 本地启动次数×12 + 静态先验，与星盘页同一套打分）。
     * 无使用情况权限时自动退回静态先验；自身（启动器）不参与。
     */
    public List<MainActivity.AppInfo> topDeskApps(int n) {
        if (!built || computeDataSig(host.allApps()) != dataSig) {
            try { rebuild(); } catch (Throwable ignored) { Logs.once("MoonAppsView.java:1111", ignored); }
        }
        refreshSystemUsageIfNeeded();
        loadLocalCounts();
        ArrayList<Entry> tmp = new ArrayList<>(allEntries);
        for (Entry e : tmp) {
            if (e == null || e.app == null) continue;
            e.score = scoreOf(e.app);
        }
        Collections.sort(tmp, SCORE_SORT);
        ArrayList<MainActivity.AppInfo> out = new ArrayList<>();
        String self = ctx.getPackageName();
        for (Entry e : tmp) {
            if (e == null || e.app == null || e.app.pkg == null) continue;
            if (self.equals(e.app.pkg)) continue;
            out.add(e.app);
            if (out.size() >= n) break;
        }
        return out;
    }

    private void showAppMenu(final Entry e) {
        if (e == null || e.app == null) return;
        final MainActivity.AppInfo app = e.app;
        final String[] items = new String[]{"添加到桌面", "卸载应用"};
        new AlertDialog.Builder(ctx)
                .setTitle(app.label)
                .setItems(items, (d, which) -> {
                    if (which == 0) {
                        ArrayList<MainActivity.AppInfo> one = new ArrayList<>();
                        one.add(app);
                        host.onAddTiles(one);
                    } else if (which == 1) {
                        ArrayList<MainActivity.AppInfo> one = new ArrayList<>();
                        one.add(app);
                        host.onUninstall(one);
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    // ===== 搜索状态 =====

    private void enterSearchMode() {
        searchMode = true;
        if (getWidth() > 0 && getHeight() > 0) updateGeometry(getWidth(), getHeight());
        if (searchBox != null) {
            searchBox.setVisibility(VISIBLE);
            searchPage = 0;
        }
        requestLayout();
        if (host.hapticEnabled()) {
            try { performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); } catch (Throwable ignored) { Logs.once("MoonAppsView.java:1164", ignored); }
        }
        invalidate();
        if (searchBox != null) {
            searchBox.post(() -> {
                if (!searchMode || searchBox == null) return;
                searchBox.requestFocus();
                showKeyboard();
            });
        }
    }

    private void exitSearchMode() {
        if (!searchMode) return;
        searchMode = false;
        query = "";
        queryDirty = false;
        searchApps.clear();
        searchPage = 0;
        if (searchBox != null) {
            if (searchBox.length() > 0) {
                searchBox.setText("");
            }
            searchBox.clearFocus();
            searchBox.setVisibility(GONE);
        }
        hideKeyboard();
        if (getWidth() > 0 && getHeight() > 0) updateGeometry(getWidth(), getHeight());
        requestLayout();
        invalidate();
    }

    private void toggleSearch() {
        if (searchMode) exitSearchMode();
        else enterSearchMode();
    }

    private void clearSearchText() {
        if (searchBox == null) return;
        if (searchBox.length() > 0) {
            searchBox.setText("");
            query = "";
            queryDirty = false;
            searchApps.clear();
            searchPage = 0;
            invalidate();
        }
        searchBox.requestFocus();
        showKeyboard();
    }

    private void showKeyboard() {
        if (searchBox == null) return;
        try {
            InputMethodManager imm = (InputMethodManager) ctx.getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) imm.showSoftInput(searchBox, InputMethodManager.SHOW_IMPLICIT);
        } catch (Throwable ignored) { Logs.once("MoonAppsView.java:1220", ignored); }
    }

    private void hideKeyboard() {
        if (searchBox == null) return;
        try {
            InputMethodManager imm = (InputMethodManager) ctx.getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) imm.hideSoftInputFromWindow(searchBox.getWindowToken(), 0);
        } catch (Throwable ignored) { Logs.once("MoonAppsView.java:1228", ignored); }
    }

    // ===================== 布局 =====================

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int w = MeasureSpec.getSize(widthMeasureSpec);
        int h = MeasureSpec.getSize(heightMeasureSpec);
        updateGeometry(w, h);
        if (searchBox != null) {
            int ew = Math.max(1, Math.round(editRectD.width() * s));
            int eh = Math.max(1, Math.round(editRectD.height() * s));
            searchBox.measure(MeasureSpec.makeMeasureSpec(ew, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(eh, MeasureSpec.EXACTLY));
        }
        setMeasuredDimension(w, h);
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        int w = right - left;
        int h = bottom - top;
        if (w > 0 && h > 0) updateGeometry(w, h);
        if (searchBox != null) {
            int l = Math.round(offX + editRectD.left * s);
            int t = Math.round(editRectD.top * s);
            int r = Math.round(offX + editRectD.right * s);
            int b = Math.round(editRectD.bottom * s);
            searchBox.layout(l, t, r, b);
        }
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w > 0 && h > 0) {
            updateGeometry(w, h);
            requestLayout();
            invalidate();
        }
    }

    private void updateGeometry(int w, int h) {
        if (w <= 0 || h <= 0) return;
        land = w > h;
        if (land) {
            updateGeometryLand(w, h);
        } else {
            updateGeometryPortrait(w, h);
        }
        if (searchBox != null) {
            searchBox.setTextSize(TypedValue.COMPLEX_UNIT_PX, (land ? 62f : 88f) * s);
        }
        createShaders();
        ensureDecor();
        layoutValid = true;
    }

    /** 竖屏：沿用 1600×2560 竖版设计稿（原逻辑原样保留） */
    private void updateGeometryPortrait(int w, int h) {
        s = Math.min(w / 1600f, h / 2560f);
        if (s <= 0f) s = 1f;
        offX = (w - 1600f * s) / 2f;
        Hd = h / s;
        insetTopD = insetTopPx / s;
        insetBottomD = insetBottomPx / s;
        insetImeD = insetImePx / s;

        topbarTop = insetTopD + 8f;
        topbarBottom = topbarTop + 88f;
        catTop = Hd - insetBottomD - 494f;
        footBase = Hd - insetBottomD - 140f;

        // 标题信息区整体下移（两行提示文字已去掉），把顶栏到标题之间的纵向空间全部让给星盘，
        // 应用图标才有位置放大；星盘按「最满一页」的纵向范围在可用带内居中
        infoTop = catTop - 380f;
        float bandMid = (topbarBottom + infoTop) * 0.5f;
        if (searchMode) {
            // 检索页顶部还有搜索头，内圈最上方标签不能压到检索提示
            dialCY = Math.max(bandMid + 85f, topbarTop + 950f);
        } else {
            // 分类页含外圈（11 个卫星 + 标签），按外圈上沿与底部说明文字居中
            dialCY = bandMid + 170f;
        }
        railTop = dialCY - 304f;
        // 字母轨纵向吃满可用高度：顶栏下沿到分类行上沿，列与列之间拉开距离方便点选
        railBandTop = topbarBottom + 74f;
        railBandBottom = catTop - 96f;
        if (railBandBottom - railBandTop < 640f) {
            railBandTop = railTop + 60f;
            railBandBottom = railTop + 892f;
        }
        float targetMarginPx = 32f * density;
        railRight = Math.max(42f, Math.min(130f, targetMarginPx / s - 60f));
        railLeft = 1600f - railRight - 176f;

        searchInputTop = topbarTop + 184f;
        searchUnderlineY = searchInputTop + 110f + 16f;
        searchHintBase = topbarTop + 356f;
        editRectD.set(590f, searchInputTop, 1010f, searchInputTop + 110f);

        // —— 以下字段取竖屏固定值，供各绘制函数统一读取 ——
        dialCX = 800f;
        dialK = 1f;
        capCX = 800f;
        capBaseY = dialCY + 388f;
        arrowCX = 800f;
        arrowY = dialCY + 382f;
        arrowDX = 272f;
        arrowHitDX = 48f;
        arrowHitDY = 52f;
        infoCX = 800f;
        infoTitleSize = 74f;
        infoTitleMinSp = 23f;
        float ts = fs(infoTitleSize, infoTitleMinSp);
        infoTitleBase = infoTop + 52f + ts * 0.36f;
        infoSubBase = infoTop + 150f;
        infoTitleMaxW = 1260f;
        infoSubMaxW = 1320f;
        infoAvailW = 1480f;
        footCX = 800f;
        footMaxW = 1320f;
        searchCX = 800f;
        searchLabelBase = topbarTop + 158f;
        searchUnderW = 460f;
        searchIconX = 541f;
        searchClearX = 1055f;
        searchMidY = searchInputTop + 55f;
        searchHintMaxW = 1180f;
    }

    /**
     * 横屏：设计宽仍是 1600（s = w/1600，铺满整块屏幕，无左右大留白），Hd = h/s 随纵横比伸缩。
     * 版式改为左右分栏：左栏 = 缩放后的星盘（纵向居中），右栏 = 说明/标题/副标题/分类徽记，
     * 字母轨仍贴最右侧；检索框、翻页箭头、分类、落款全部跟着新几何走。
     */
    private void updateGeometryLand(int w, int h) {
        s = w / 1600f;
        if (s <= 0f) s = 1f;
        offX = 0f;
        Hd = h / s;
        insetTopD = insetTopPx / s;
        insetBottomD = insetBottomPx / s;
        insetImeD = insetImePx / s;

        topbarTop = insetTopD + 8f;
        topbarBottom = topbarTop + 88f;

        // 左栏星盘：可用竖向带 = 顶栏下沿 ~ 落款上方
        float bandTop = topbarBottom + 10f;
        float bandBottom = Hd - insetBottomD - 42f;
        float bandH = Math.max(180f, bandBottom - bandTop);
        // 右栏至少留 430 宽 + 字母轨预留 244 + 间距 → 星盘最大宽度受限
        float maxKW = (1600f - 244f - 36f - 430f - 48f) / 1436f;
        dialK = Math.max(0.30f, Math.min(1f, Math.min(bandH / 1600f, maxKW)));
        float extX = 718f * dialK;
        dialCX = 48f + extX;
        dialCY = (bandTop + bandBottom) * 0.5f;

        float colL = dialCX + extX + 36f;
        float colR = 1600f - 244f;
        float colW = Math.max(220f, colR - colL);
        infoCX = (colL + colR) * 0.5f;
        infoAvailW = colW;
        infoTitleSize = 56f;
        infoTitleMinSp = 20f;
        infoTitleMaxW = Math.max(180f, colW - 112f);
        infoSubMaxW = Math.max(160f, colW - 8f);
        float ts = fs(infoTitleSize, infoTitleMinSp);

        footCX = dialCX;
        footBase = Hd - insetBottomD - 18f;
        footMaxW = Math.max(260f, dialCX * 2f - 40f);

        // 字母轨贴右，贯穿顶栏下沿到屏幕底部
        railRight = 42f;
        railLeft = 1600f - railRight - 176f;
        railBandTop = topbarBottom + 52f;
        railBandBottom = Hd - insetBottomD - 26f;
        railTop = railBandTop;

        // 检索头放进右栏
        float halfW = Math.max(120f, Math.min(200f, colW * 0.5f - 54f));
        searchCX = infoCX;
        searchInputTop = topbarBottom + 44f;
        searchLabelBase = topbarBottom + 34f;
        searchUnderW = Math.min(260f, Math.max(140f, colW * 0.5f - 4f));
        searchUnderlineY = searchInputTop + 96f + 12f;
        searchHintBase = searchUnderlineY + 42f;
        searchIconX = infoCX - halfW - 26f;
        searchClearX = infoCX + halfW + 42f;
        searchMidY = searchInputTop + 48f;
        searchHintMaxW = Math.max(200f, colW + 30f);
        editRectD.set(infoCX - halfW, searchInputTop, infoCX + halfW, searchInputTop + 96f);

        capCX = infoCX;
        if (searchMode) {
            capBaseY = searchHintBase + 62f;
            infoTitleBase = capBaseY + 58f + ts * 0.36f;
            infoSubBase = infoTitleBase + 54f;
        } else {
            infoTitleBase = dialCY - 12f;
            capBaseY = infoTitleBase - 92f;
            infoSubBase = infoTitleBase + 60f;
        }
        arrowCX = infoCX;
        arrowDX = Math.max(70f, colW * 0.5f - 10f);
        arrowY = infoTitleBase - ts * 0.32f;
        arrowHitDX = 40f;
        arrowHitDY = 44f;

        // 分类徽记放右栏下半区，跟随副标题与底部之间居中
        float catMin = infoSubBase + 98f;
        float catMax = Hd - insetBottomD - 104f;
        float ccy = (infoSubBase + Hd - insetBottomD) * 0.5f + 10f;
        if (ccy < catMin) ccy = catMin;
        if (ccy > catMax) ccy = catMax;
        landCatCY = ccy;
        catTop = landCatCY - 41f;
    }

    private void createShaders() {
        bgLinear = new LinearGradient(0f, 0f, 0f, Hd,
                new int[]{0xFF05071A, 0xFF090B25, 0xFF0D0E32, 0xFF090A24, 0xFF050617},
                new float[]{0f, 0.30f, 0.52f, 0.76f, 1f}, Shader.TileMode.CLAMP);
        bgGlowCenter = new RadialGradient(dialCX, dialCY, 1200f,
                new int[]{0x3D423EA8, 0x26464CC0, 0x1028227A, 0x00090A22},
                new float[]{0f, 0.34f, 0.66f, 1f}, Shader.TileMode.CLAMP);
        bgGlowTL = new RadialGradient(0f, 0f, 1050f,
                new int[]{0x4A3E2594, 0x221E1654, 0x0009061A},
                new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP);
        bgGlowBR = new RadialGradient(1600f, Hd, 1150f,
                new int[]{0x47422A98, 0x2221195C, 0x0007061A},
                new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP);
        haloShader = new RadialGradient(800f, dialCY, 530f,
                new int[]{0x4A5B60DC, 0x27464AC0, 0x0F28227A, 0x005050C8},
                new float[]{0f, 0.34f, 0.68f, 1f}, Shader.TileMode.CLAMP);
    }

    private void ensureDecor() {
        if (Math.abs(decorHd - Hd) < 1f && Math.abs(decorInsetBottom - insetBottomD) < 1f
                && Math.abs(decorTopbar - topbarTop) < 1f) {
            return;
        }
        decorHd = Hd;
        decorInsetBottom = insetBottomD;
        decorTopbar = topbarTop;
        Random rnd = new Random(20261218L);
        bgStars.clear();
        bgSparkles.clear();
        leftPatch.clear();
        rightPatch.clear();
        int[] starCols = {0xB3E6ECFF, 0x99C6D4FF, 0x806F82E8, 0x66A8B8FF, 0x99FFFFFF};
        for (int i = 0; i < 230; i++) {
            StarDot st = new StarDot();
            st.x = rnd.nextFloat() * 1600f;
            st.y = rnd.nextFloat() * Hd;
            st.r = 0.6f + rnd.nextFloat() * 1.7f;
            st.color = starCols[rnd.nextInt(starCols.length)];
            st.sparkle = false;
            bgStars.add(st);
        }
        for (int i = 0; i < 16; i++) {
            StarDot st = new StarDot();
            st.x = 40f + rnd.nextFloat() * 1520f;
            st.y = 120f + rnd.nextFloat() * Math.max(200f, Hd - 300f);
            st.r = 5f + rnd.nextFloat() * 9f;
            st.color = rnd.nextInt(4) == 0 ? 0xCCB9D8FF : 0xAAE4EBFF;
            st.sparkle = true;
            bgSparkles.add(st);
        }
        int[] patchCols = {0xFFDCE6FF, 0xFF9FB2E8, 0xFF6E82D8};
        float p1x = 24f;
        float p1y = topbarTop + 152f;
        for (int r = 0; r < 12; r++) {
            for (int c = 0; c < 4; c++) {
                if (rnd.nextFloat() < 0.22f) continue;
                PatchDot d = new PatchDot();
                d.x = p1x + c * 38f;
                d.y = p1y + r * 38f;
                int kind = rnd.nextInt(10);
                d.sparkle = kind == 0;
                d.plus = kind >= 1 && kind <= 4;
                d.size = d.sparkle ? 6f : 4f;
                d.color = (patchCols[rnd.nextInt(patchCols.length)] & 0x00FFFFFF) | ((int) (50 + rnd.nextFloat() * 80f) << 24);
                leftPatch.add(d);
            }
        }
        float p2x = 1600f - 14f - 7f * 38f;
        float p2y = Hd - insetBottomD - 24f - 9f * 38f;
        for (int r = 0; r < 9; r++) {
            for (int c = 0; c < 7; c++) {
                if (rnd.nextFloat() < 0.18f) continue;
                PatchDot d = new PatchDot();
                d.x = p2x + c * 38f;
                d.y = p2y + r * 38f;
                int kind = rnd.nextInt(10);
                d.sparkle = kind == 0;
                d.plus = kind >= 1 && kind <= 4;
                d.size = d.sparkle ? 6f : 4f;
                d.color = (patchCols[rnd.nextInt(patchCols.length)] & 0x00FFFFFF) | ((int) (50 + rnd.nextFloat() * 80f) << 24);
                rightPatch.add(d);
            }
        }
    }

    private void ensureAssets() {
        if (assetsLoaded) return;
        assetsLoaded = true;
        for (int i = 0; i < MEDAL_FILES.length; i++) {
            try (InputStream is = ctx.getAssets().open("moon/" + MEDAL_FILES[i])) {
                medals[i] = BitmapFactory.decodeStream(is);
            } catch (Throwable ignored) {
                medals[i] = null;
            }
        }
    }

    // ===================== 绘制 =====================

    @Override
    protected void onDraw(Canvas canvas) {
        long _t0 = PERF ? SystemClock.uptimeMillis() : 0L;
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        float expS = (w > h) ? (w / 1600f) : Math.min(w / 1600f, h / 2560f);
        if (!layoutValid || Math.abs((h / Math.max(0.001f, expS)) - Hd) > 1f) {
            updateGeometry(w, h);
        }
        if (!built) {
            rebuild();
        }
        ensureAssets();

        // 静态背景（渐变/星点/大环/星格）离屏缓存，页面只在状态变化时重绘
        ensureBackdrop(w, h);
        if (backdrop != null) {
            backdropDst.set(0f, 0f, w, h);
            canvas.drawBitmap(backdrop, null, backdropDst, bitmapPaint);
        }

        canvas.save();
        canvas.translate(offX, 0f);
        canvas.scale(s, s);

        drawDecor(canvas);
        // 大环跟随 dialCY 实时画（只是细描边，代价很低），这样底图只跟尺寸有关、进页永不重建
        drawRings(canvas);
        drawStage(canvas);
        drawInfo(canvas);
        drawCategories(canvas);
        if (!searchMode) drawRail(canvas);
        drawTopbar(canvas);
        if (searchMode) drawSearchHeader(canvas);
        drawFootmark(canvas);

        canvas.restore();
        if (PERF) {
            long dt = SystemClock.uptimeMillis() - _t0;
            if (dt >= 4) Log.d(TAGP, "onDraw " + dt + "ms built=" + built
                    + " backdrop=" + (backdrop != null ? backdrop.getWidth() + "x" + backdrop.getHeight() : "null"));
        }
    }

    private void ensureBackdrop(int w, int h) {
        long _t0 = PERF ? SystemClock.uptimeMillis() : 0L;
        String key = w + "|" + h + "|" + Math.round(insetBottomD * 10f);
        if (backdrop != null && !backdrop.isRecycled() && key.equals(backdropKey)) return;
        try {
            if (backdrop != null && !backdrop.isRecycled()) backdrop.recycle();
            // 底图只放渐变夜色，按 1/8 分辨率存（上传只几十 KB），星点/星格每帧实时画
            int bw = Math.max(1, w / 8), bh = Math.max(1, h / 8);
            backdrop = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
            Canvas bc = new Canvas(backdrop);
            bc.save();
            bc.translate(offX / 8f, 0f);
            bc.scale(s / 8f, s / 8f);
            drawBackground(bc);
            bc.restore();
            backdropKey = key;
            if (PERF) Log.d(TAGP, "buildBackdrop " + (SystemClock.uptimeMillis() - _t0) + "ms " + w + "x" + h
                    + " insetBottomD=" + insetBottomD);
        } catch (Throwable t) {
            backdrop = null;
            backdropKey = "";
        }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (PERF) Log.d(TAGP, "attach w=" + getWidth() + " h=" + getHeight());
    }

    private void syncPulse() {
        if (pulseRunnable == null) return;
        removeCallbacks(pulseRunnable);
        if (paneShown && isShown() && getWindowVisibility() == VISIBLE) post(pulseRunnable);
    }

    @Override protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        syncPulse();
    }

    @Override protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        syncPulse();
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        if (PERF) Log.d(TAGP, "detach built=" + built + " backdrop=" + (backdrop != null));
        paneShown = false;
        removeCallbacks(pulseRunnable);
        removeCallbacks(longPressRunnable);
        if (backdrop != null && !backdrop.isRecycled()) {
            backdrop.recycle();
            backdrop = null;
        }
        backdropKey = "";
    }

    private void drawBackground(Canvas c) {
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(bgLinear);
        c.drawRect(0f, 0f, 1600f, Hd, paint);
        paint.setShader(bgGlowCenter);
        c.drawRect(0f, 0f, 1600f, Hd, paint);
        paint.setShader(bgGlowTL);
        c.drawRect(0f, 0f, 1600f, Hd, paint);
        paint.setShader(bgGlowBR);
        c.drawRect(0f, 0f, 1600f, Hd, paint);
        paint.setShader(null);
    }

    private void drawDecor(Canvas c) {
        // 星点
        paint.setStyle(Paint.Style.FILL);
        for (StarDot st : bgStars) {
            paint.setColor(st.color);
            c.drawCircle(st.x, st.y, st.r, paint);
        }
        for (StarDot st : bgSparkles) {
            drawSparkle(c, st.x, st.y, st.r, st.color);
        }
        // 左上 / 右下星格
        drawPatch(c, leftPatch);
        drawPatch(c, rightPatch);
    }

    private void drawPatch(Canvas c, List<PatchDot> list) {
        stroke.setStrokeCap(Paint.Cap.BUTT);
        for (PatchDot d : list) {
            if (d.sparkle) {
                drawSparkle(c, d.x, d.y, d.size, d.color);
            } else if (d.plus) {
                stroke.setColor(d.color);
                stroke.setStrokeWidth(1.1f);
                c.drawLine(d.x - d.size, d.y, d.x + d.size, d.y, stroke);
                c.drawLine(d.x, d.y - d.size, d.x, d.y + d.size, stroke);
            } else {
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(d.color);
                c.drawCircle(d.x, d.y, 1.5f, paint);
            }
        }
    }

    private void drawRings(Canvas c) {
        // 大环整体跟随星盘中心/缩放（竖屏 dialCX=800、dialK=1 即原样）
        c.save();
        c.translate(dialCX, dialCY);
        c.scale(dialK, dialK);
        c.translate(-800f, -dialCY);
        drawRingsCore(c);
        c.restore();
        drawCornerDecor(c);
    }

    private void drawRingsCore(Canvas c) {
        float cx = 800f, cy = dialCY;
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeCap(Paint.Cap.BUTT);
        stroke.setPathEffect(null);

        // 大环
        stroke.setShader(null);
        stroke.setColor(0x24A8B8DF);
        stroke.setStrokeWidth(1.1f);
        c.drawCircle(cx, cy, 1128f, stroke);
        stroke.setColor(0x28A8B8DF);
        stroke.setStrokeWidth(1.2f);
        c.drawCircle(cx, cy, 960f, stroke);
        stroke.setColor(0x3A9AAEFF);
        stroke.setPathEffect(dash2_16);
        c.drawCircle(cx, cy, 815f, stroke);
        stroke.setPathEffect(null);
        stroke.setColor(0x18A8B8DF);
        stroke.setStrokeWidth(1f);
        c.drawCircle(cx, cy, 690f, stroke);
        stroke.setColor(0x1F9EB0FF);
        c.drawCircle(cx, cy, 650f, stroke);
        stroke.setColor(0x42A0B4FF);
        stroke.setPathEffect(dash150_24);
        c.drawCircle(cx, cy, 552f, stroke);
        stroke.setPathEffect(null);
        stroke.setColor(0x1FA8B8DF);
        c.drawCircle(cx, cy, 492f, stroke);

        // 高亮弧段
        tmpRect.set(cx - 690f, cy - 690f, cx + 690f, cy + 690f);
        stroke.setColor(0x99CAD8FF);
        stroke.setStrokeWidth(1.6f);
        c.drawArc(tmpRect, -46f, 30f, false, stroke);
        stroke.setColor(0x55B6C8FF);
        stroke.setStrokeWidth(1.2f);
        tmpRect.set(cx - 960f, cy - 960f, cx + 960f, cy + 960f);
        c.drawArc(tmpRect, 112f, 22f, false, stroke);
        tmpRect.set(cx - 552f, cy - 552f, cx + 552f, cy + 552f);
        stroke.setColor(0x66C6D8FF);
        c.drawArc(tmpRect, 164f, 16f, false, stroke);
        tmpRect.set(cx - 650f, cy - 650f, cx + 650f, cy + 650f);
        stroke.setColor(0x33B6C8FF);
        c.drawArc(tmpRect, 62f, 14f, false, stroke);

        // 十字与对角线
        stroke.setColor(0x14A8B8DF);
        stroke.setStrokeWidth(1f);
        c.drawLine(cx - 620f, cy, cx + 620f, cy, stroke);
        c.drawLine(cx, cy - 620f, cx, cy + 620f, stroke);
        c.drawLine(cx - 520f, cy - 520f, cx + 520f, cy + 520f, stroke);
        c.drawLine(cx + 520f, cy - 520f, cx - 520f, cy + 520f, stroke);

        // 卫星轨道
        stroke.setColor(0x3A9DB2FF);
        stroke.setPathEffect(dash3_10);
        stroke.setStrokeWidth(1.1f);
        c.drawCircle(cx, cy, INNER_ORBIT_R, stroke);
        stroke.setPathEffect(null);

        // 卫星连线
        stroke.setColor(0x66AFC2FF);
        stroke.setStrokeWidth(1.2f);
        c.drawLine(cx, cy - 336f, cx, cy - INNER_ORBIT_R, stroke);
        c.drawLine(cx - 305f, cy + 111f, cx - 412f, cy + 150f, stroke);
        c.drawLine(cx + 305f, cy + 111f, cx + 412f, cy + 150f, stroke);

        // 环上星标
        drawSparkle(c, cx - 590f, cy - 372f, 11f, 0x88DCE6FF);
        drawSparkle(c, cx + 640f, cy + 240f, 9f, 0x66CCD8FF);
        drawSparkle(c, cx - 620f, cy + 410f, 12f, 0x77DCE6FF);
        drawSparkle(c, cx + 560f, cy - 430f, 8f, 0x66E0EAFF);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0x99C8D6FF);
        c.drawCircle(cx + 470f, cy + 360f, 3.2f, paint);
        c.drawCircle(cx - 480f, cy - 300f, 2.8f, paint);
        paint.setColor(0x88E6EEFF);
        c.drawCircle(cx + 610f, cy - 170f, 2.6f, paint);
    }

    /** 屏幕四角装饰弧线与直角标（不随星盘缩放） */
    private void drawCornerDecor(Canvas c) {
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeCap(Paint.Cap.BUTT);
        // 角落弧线与直角标
        stroke.setColor(0x33A8B8FF);
        stroke.setStrokeWidth(1.2f);
        tmpRect.set(-150f, Hd - 560f, 450f, Hd - 60f);
        c.drawArc(tmpRect, 260f, 80f, false, stroke);
        tmpRect.set(1150f, 300f, 1750f, 900f);
        c.drawArc(tmpRect, 165f, 72f, false, stroke);
        tmpPath.reset();
        tmpPath.moveTo(42f, 520f); tmpPath.lineTo(42f, 470f); tmpPath.lineTo(92f, 470f);
        stroke.setColor(0x4DAFC0FF);
        c.drawPath(tmpPath, stroke);
        tmpPath.reset();
        tmpPath.moveTo(1508f, Hd - 500f); tmpPath.lineTo(1558f, Hd - 500f); tmpPath.lineTo(1558f, Hd - 450f);
        c.drawPath(tmpPath, stroke);
    }

    private void drawStage(Canvas c) {
        List<Entry> list = activeList();
        Entry center = pageEntry(0);
        boolean hasCenter = center != null;

        // 光晕 / 星盘 / 卫星统一在星盘局部坐标系内绘制，再整体映射到 (dialCX, dialCY) 并按 dialK 缩放
        c.save();
        c.translate(dialCX, dialCY);
        c.scale(dialK, dialK);
        c.translate(-800f, -dialCY);
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(haloShader);
        c.drawCircle(800f, dialCY, 530f, paint);
        float pulse = 0.5f + 0.5f * (float) Math.sin(animPhase * 2.0 * Math.PI);
        paint.setShader(null);
        paint.setColor(Color.argb((int) (7 + 7 * pulse), 140, 168, 255));
        c.drawCircle(800f, dialCY, 415f, paint);
        paint.setColor(Color.argb((int) (5 + 5 * pulse), 132, 152, 255));
        c.drawCircle(800f, dialCY, 372f, paint);

        drawDial(c, center);

        if (hasCenter) {
            int satCount = satCountOnPage();
            for (int i = 0; i < satCount; i++) {
                Entry sat = pageEntry(i + 1);
                if (sat != null) drawSatellite(c, sat, i, satCount);
            }
        }
        c.restore();
        if (land) drawSatelliteLabels(c);
        drawCaption(c, list.size());
    }

    /** 横屏：卫星标签在屏幕设计坐标系里按缩放后的节点位置绘制，字号与竖屏一致（不跟着星盘缩小） */
    private void drawSatelliteLabels(Canvas c) {
        if (pageEntry(0) == null) return;
        int satCount = satCountOnPage();
        for (int i = 0; i < satCount; i++) {
            Entry e = pageEntry(i + 1);
            if (e == null) continue;
            boolean outer = i >= INNER_SLOTS;
            float phi = satPhi(satCount, i);
            double rad = Math.toRadians(phi);
            float orbitR = outer ? OUTER_ORBIT_R : INNER_ORBIT_R;
            float sx = dialCX + orbitR * dialK * (float) Math.sin(rad);
            float sy = dialCY - orbitR * dialK * (float) Math.cos(rad);
            float nodeRs = (outer ? OUTER_NODE_R : INNER_NODE_R) * dialK;
            boolean labelAbove = Math.cos(rad) >= 0f;
            if (outer) {
                float ls = fs(19f, 5.6f);
                float base = labelAbove
                        ? sy - nodeRs - 12f * dialK
                        : sy + nodeRs + 11f * dialK + ls * 0.84f;
                float maxW = Math.max(120f, 156f * dialK);
                textFit(c, e.app.label, sx, base, ls, 0xCCD9E4FF, Paint.Align.CENTER,
                        true, false, 0.04f, maxW, false);
            } else {
                float ls = fs(23f, 7.0f);
                float base = labelAbove
                        ? sy - nodeRs - 15f * dialK
                        : sy + nodeRs + 14f * dialK + ls * 0.84f;
                float maxW = Math.max(130f, 190f * dialK);
                textFit(c, e.app.label, sx, base, ls, 0xFFDDE6FF, Paint.Align.CENTER,
                        true, false, 0.05f, maxW, false);
            }
        }
    }

    private void drawDial(Canvas c, Entry center) {
        float cx = 800f, cy = dialCY;
        float pulse = 0.5f + 0.5f * (float) Math.sin(animPhase * 2.0 * Math.PI);

        // 外环：亮银渐变
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        stroke.setPathEffect(null);
        stroke.setShader(new LinearGradient(cx - 320f, cy - 320f, cx + 320f, cy + 320f,
                new int[]{0xFFF4F7FF, 0xFFA9BAFF, 0xFF7C8EE8, 0xFFDCE5FF},
                new float[]{0f, 0.38f, 0.72f, 1f}, Shader.TileMode.CLAMP));
        stroke.setStrokeWidth(2.8f);
        c.drawCircle(cx, cy, 320f, stroke);
        stroke.setShader(null);
        stroke.setColor(0x72C6D2FF);
        stroke.setStrokeWidth(1.4f);
        c.drawCircle(cx, cy, 305f, stroke);
        stroke.setColor(0x3AAAB8FF);
        stroke.setPathEffect(dash2_8);
        stroke.setStrokeWidth(1.2f);
        c.drawCircle(cx, cy, 288f, stroke);
        stroke.setPathEffect(null);

        // 内盘
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(new RadialGradient(cx, cy - 66f, 348f,
                new int[]{0xE6191F54, 0xEB0D0F30, 0xFF050716},
                new float[]{0f, 0.56f, 1f}, Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, 270f, paint);
        paint.setShader(null);

        stroke.setColor(0xA4C4D2FF);
        stroke.setStrokeWidth(1.4f);
        c.drawCircle(cx, cy, 270f, stroke);
        stroke.setColor(0x44B0C0FF);
        stroke.setPathEffect(dash1_7);
        stroke.setStrokeWidth(1.1f);
        c.drawCircle(cx, cy, 238f, stroke);
        stroke.setPathEffect(null);

        // 刻度
        stroke.setStrokeCap(Paint.Cap.BUTT);
        for (int k = 0; k < 72; k++) {
            double a = Math.toRadians(k * 5.0);
            boolean longTick = (k % 6 == 0);
            float r1 = 320f;
            float r2 = longTick ? 338f : 330f;
            stroke.setColor(longTick ? 0x9ECBD8FF : 0x50C2D0FF);
            stroke.setStrokeWidth(longTick ? 1.8f : 1.1f);
            float cos = (float) Math.cos(a), sin = (float) Math.sin(a);
            c.drawLine(cx + cos * r1, cy + sin * r1, cx + cos * r2, cy + sin * r2, stroke);
        }
        // 射线
        stroke.setColor(0x4499ACFF);
        stroke.setStrokeWidth(1.3f);
        for (int k = 0; k < 8; k++) {
            double a = Math.toRadians(k * 45.0 + 22.5);
            float cos = (float) Math.cos(a), sin = (float) Math.sin(a);
            c.drawLine(cx + cos * 270f, cy + sin * 270f, cx + cos * 240f, cy + sin * 240f, stroke);
        }

        // 外环四向菱形
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xFFE0EAFF);
        drawDiamond(c, cx, cy - 320f, 8f, 15f, null);
        drawDiamond(c, cx, cy + 320f, 8f, 15f, null);
        drawDiamond(c, cx - 320f, cy, 15f, 8f, null);
        drawDiamond(c, cx + 320f, cy, 15f, 8f, null);
        // 对角星芒
        drawSparkle(c, cx - 200f, cy - 200f, 15f, 0x99D4E0FF);
        drawSparkle(c, cx + 200f, cy - 200f, 13f, 0x88D4E0FF);
        drawSparkle(c, cx - 200f, cy + 200f, 13f, 0x88D4E0FF);
        drawSparkle(c, cx + 200f, cy + 200f, 15f, 0x99D4E0FF);

        // 中心应用 / 徽记
        if (center != null && center.icon != null) {
            drawCoreGlow(c, cx, cy, pulse);
            drawEntryIcon(c, center, cx, cy, 252f, 60f, true);
        } else {
            Bitmap medal = currentCoreMedal();
            drawCoreGlow(c, cx, cy, pulse);
            drawMedal(c, medal, cx, cy, 190f, 0xFFE4ECFF, 255);
            if (center != null && center.icon == null) {
                float ts = 46f;
                text(c, initialOf(center.app), cx, cy + ts * 0.34f, ts, C_TEXT, Paint.Align.CENTER, true, true, 0.05f, false);
            }
        }
    }

    private void drawCoreGlow(Canvas c, float cx, float cy, float pulse) {
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(new RadialGradient(cx, cy, 320f,
                new int[]{Color.argb((int) (22 + 8 * pulse), 94, 116, 242), 0x1C5868E0, 0x00141648},
                new float[]{0f, 0.52f, 1f}, Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, 320f, paint);
        paint.setShader(null);
    }

    private Bitmap currentCoreMedal() {
        if (searchMode) return medals[CAT_ALL];
        if (activeCategory != CAT_ALL) return medals[activeCategory];
        return medals[CAT_ALL];
    }

    private Shader satGlowShader(boolean outer, boolean pressed) {
        if (outer) {
            if (pressed) {
                if (satGlowOuterPressed == null) satGlowOuterPressed = new RadialGradient(0f, 0f, 104f,
                        new int[]{0x8A3E44AC, 0x00202258}, new float[]{0f, 1f}, Shader.TileMode.CLAMP);
                return satGlowOuterPressed;
            }
            if (satGlowOuter == null) satGlowOuter = new RadialGradient(0f, 0f, 104f,
                    new int[]{0x443E44AC, 0x00202258}, new float[]{0f, 1f}, Shader.TileMode.CLAMP);
            return satGlowOuter;
        }
        if (pressed) {
            if (satGlowInnerPressed == null) satGlowInnerPressed = new RadialGradient(0f, 0f, 146f,
                    new int[]{0x8A3E44AC, 0x00202258}, new float[]{0f, 1f}, Shader.TileMode.CLAMP);
            return satGlowInnerPressed;
        }
        if (satGlowInner == null) satGlowInner = new RadialGradient(0f, 0f, 146f,
                new int[]{0x553E44AC, 0x00202258}, new float[]{0f, 1f}, Shader.TileMode.CLAMP);
        return satGlowInner;
    }

    private Shader satDiscShader(boolean outer) {
        if (outer) {
            if (satDiscOuter == null) satDiscOuter = new RadialGradient(0f, -58f * 0.28f, 58f * 1.25f,
                    new int[]{0xFF2E356F, 0xFF10143A, 0xFF080A22},
                    new float[]{0f, 0.6f, 1f}, Shader.TileMode.CLAMP);
            return satDiscOuter;
        }
        if (satDiscInner == null) satDiscInner = new RadialGradient(0f, -72f * 0.28f, 72f * 1.25f,
                new int[]{0xFF343B7E, 0xFF12163C, 0xFF080A22},
                new float[]{0f, 0.6f, 1f}, Shader.TileMode.CLAMP);
        return satDiscInner;
    }

    private void drawSatellite(Canvas c, Entry e, int idx, int satCount) {
        boolean outer = idx >= INNER_SLOTS;
        float phi = satPhi(satCount, idx);
        double rad = Math.toRadians(phi);
        float orbitR = outer ? OUTER_ORBIT_R : INNER_ORBIT_R;
        float sx = 800f + orbitR * (float) Math.sin(rad);
        float sy = dialCY - orbitR * (float) Math.cos(rad);

        float nodeR = outer ? OUTER_NODE_R : INNER_NODE_R;
        float discR = outer ? 58f : 72f;
        float innerRingR = outer ? 51f : 64f;
        float iconSize = outer ? 80f : 108f;
        float iconRound = outer ? 20f : 27f;
        float glowR = outer ? 104f : 146f;
        boolean labelAbove = Math.cos(rad) >= 0f;

        boolean pressed = (pressedEntry == e);
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(satGlowShader(outer, pressed));
        c.save();
        c.translate(sx, sy);
        c.drawCircle(0f, 0f, glowR, paint);
        c.restore();
        paint.setShader(null);

        // 外细环
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setPathEffect(null);
        stroke.setColor(pressed ? 0x9AD4E0FF : (outer ? 0x2CA0B2FF : 0x33A0B2FF));
        stroke.setStrokeWidth(outer ? 1.0f : 1.2f);
        c.drawCircle(sx, sy, nodeR, stroke);

        // 节点圆盘
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(satDiscShader(outer));
        c.save();
        c.translate(sx, sy);
        c.drawCircle(0f, 0f, discR, paint);
        c.restore();
        paint.setShader(null);

        stroke.setColor(pressed ? 0xFFF4F7FF : (outer ? 0x98BACBFF : 0xB0BACBFF));
        stroke.setStrokeWidth(pressed ? 2.4f : (outer ? 1.3f : 1.6f));
        c.drawCircle(sx, sy, discR, stroke);
        stroke.setColor(0x55C6D4FF);
        stroke.setStrokeWidth(outer ? 0.8f : 1f);
        c.drawCircle(sx, sy, innerRingR, stroke);

        // 小菱形放在远离标签的一侧
        float diamondOff = nodeR + (outer ? 13f : 18f);
        float diamondY = labelAbove ? sy + diamondOff : sy - diamondOff;
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xFFD8E4FF);
        drawDiamond(c, sx, diamondY, outer ? 4f : 5.5f, outer ? 6f : 8f, null);
        if (pressed) {
            drawSparkle(c, sx, diamondY, outer ? 10f : 14f, 0x99E6EEFF);
        }

        if (e.rounded != null || e.icon != null) drawEntryIcon(c, e, sx, sy, iconSize, iconRound, false);
        else drawMedal(c, medals[e.category], sx, sy, outer ? 56f : 70f, 0xFFD6E2FF, 255);

        // 竖屏在局部坐标系里画标签；横屏标签放到屏幕坐标系里画（字号不随星盘缩小），见 drawSatelliteLabels
        if (land) return;
        if (outer) {
            float ls = fs(19f, 5.6f);
            float base = labelAbove
                    ? sy - nodeR - 12f
                    : sy + nodeR + 11f + ls * 0.84f;
            textFit(c, e.app.label, sx, base, ls, 0xCCD9E4FF, Paint.Align.CENTER,
                    true, false, 0.04f, 156f, false);
        } else {
            float ls = fs(23f, 7.0f);
            float base = labelAbove
                    ? sy - nodeR - 15f
                    : sy + nodeR + 14f + ls * 0.84f;
            textFit(c, e.app.label, sx, base, ls, 0xFFDDE6FF, Paint.Align.CENTER,
                    true, false, 0.05f, 190f, false);
        }
    }

    private void drawCaption(Canvas c, int count) {
        int pc = pageCount();
        String cap;
        if (searchMode) {
            if (query.isEmpty()) cap = "SEARCH · 星图检索";
            else if (searchApps.isEmpty()) cap = "RESULTS · 找到 0 项";
            else cap = "RESULTS · 找到 " + searchApps.size() + " 项";
        } else if (activeCategory != CAT_ALL) {
            if (categoryApps.isEmpty()) cap = CAT_NAMES[activeCategory] + "分类 · 0 APPS";
            else if (getPage() == 0) cap = "MOST USED · " + CAT_NAMES[activeCategory] + "分类";
            else cap = "CATEGORY · " + CAT_NAMES[activeCategory] + "分类";
        } else if (groups.isEmpty()) {
            cap = "ALL APPLICATIONS · 0 APPS";
        } else {
            LetterGroup g = groups.get(letterIdx);
            cap = String.format(Locale.US, "CHAPTER %s · %02d APPS", g.letter, g.apps.size());
        }
        if (pc > 1) {
            cap += String.format(Locale.US, " · %02d / %02d", getPage() + 1, pc);
        }
        float cs = fs(15f, 4.2f);
        float base = capBaseY;
        if (land) {
            textFit(c, cap, capCX, base, cs, 0xABA6B6EC, Paint.Align.CENTER, false, false, 0.34f,
                    Math.max(160f, infoAvailW + 30f), false);
        } else {
            text(c, cap, capCX, base, cs, 0xABA6B6EC, Paint.Align.CENTER, false, false, 0.34f, false);
        }

        if (pc > 1) {
            float ay = arrowY;
            float xl = arrowCX - arrowDX, xr = arrowCX + arrowDX;
            boolean canPrev = getPage() > 0;
            boolean canNext = getPage() < pc - 1;
            int colL = (pressedTarget == T_PREV && canPrev) ? 0xFFF4F7FF : (canPrev ? 0xD8D4E0FF : 0x40C4D2FF);
            int colR = (pressedTarget == T_NEXT && canNext) ? 0xFFF4F7FF : (canNext ? 0xD8D4E0FF : 0x40C4D2FF);
            drawChevron(c, xl, ay, -1, colL);
            drawChevron(c, xr, ay, 1, colR);
        }
    }

    private void drawChevron(Canvas c, float x, float y, int dir, int color) {
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        stroke.setStrokeWidth(2.6f);
        stroke.setColor(color);
        stroke.setPathEffect(null);
        pathChevron(x, y, 9f, 14f, dir);
        c.drawPath(tmpPath, stroke);
    }

    private void pathChevron(float x, float y, float hw, float hh, int dir) {
        tmpPath.reset();
        tmpPath.moveTo(x - dir * hw, y - hh);
        tmpPath.lineTo(x + dir * hw, y);
        tmpPath.lineTo(x - dir * hw, y + hh);
    }

    // ===== 标题信息区 =====

    private void drawInfo(Canvas c) {
        Entry center = pageEntry(0);
        String title, sub;
        if (searchMode) {
            if (query.isEmpty()) {
                title = "星图检索";
                sub = "SEARCH · ALL APPLICATIONS";
            } else if (searchApps.isEmpty()) {
                title = "未找到相关应用";
                sub = "NO RESULTS · 换个关键词";
            } else {
                title = center == null ? "星图检索" : center.app.label;
                int total = searchApps.size();
                int pos = getPage() * pageCapacity() + 1;
                sub = (center == null ? "SEARCH" : enName(center)) + " · "
                        + (center == null ? "全部" : CAT_NAMES[center.category])
                        + String.format(Locale.US, " · 检索结果 %02d / %d", pos, total);
            }
        } else if (activeCategory != CAT_ALL) {
            if (categoryApps.isEmpty()) {
                title = CAT_NAMES[activeCategory];
                sub = "CATEGORY · 0 APPS";
            } else {
                title = center == null ? CAT_NAMES[activeCategory] : center.app.label;
                int total = categoryApps.size();
                if (getPage() == 0) {
                    sub = (center == null ? CAT_EN[activeCategory] : enName(center))
                            + " · " + CAT_NAMES[activeCategory] + "分类 · 最常使用 01";
                } else {
                    int pos = getPage() * pageCapacity() + 1;
                    sub = (center == null ? CAT_EN[activeCategory] : enName(center))
                            + " · " + CAT_NAMES[activeCategory] + String.format(Locale.US, "分类 · 第 %02d / %d 项", pos, total);
                }
            }
        } else {
            if (groups.isEmpty()) {
                title = "全部应用";
                sub = "ALL APPLICATIONS · 0 APPS";
            } else {
                title = center == null ? CAT_NAMES[CAT_ALL] : center.app.label;
                LetterGroup g = groups.get(letterIdx);
                int total = g.apps.size();
                int pos = getPage() * pageCapacity() + 1;
                sub = (center == null ? "ALL" : enName(center)) + " · "
                        + (center == null ? "全部" : CAT_NAMES[center.category])
                        + String.format(Locale.US, " · %s 组 %d / %d", g.letter, pos, total);
            }
        }

        float ts = fs(infoTitleSize, infoTitleMinSp);
        float titleBase = infoTitleBase;
        float tw = measureText(title, ts, serifBold, 0.04f);
        float ornY = titleBase - ts * 0.32f;
        float gap = land ? 42f : 64f;
        float lineW = Math.min(300f, Math.max(land ? 36f : 60f, (infoAvailW - tw - gap * 2f) / 2f));
        float titleEdge = infoCX - tw / 2f;

        // 两侧渐变线（横屏窄栏且标题占满时省略装饰，避免和标题叠在一起）
        if (!land || lineW >= 36f) {
            float lEnd = titleEdge - gap;
            float lStart = lEnd - lineW;
            if (lineW > 30f) {
                LinearGradient lgL = new LinearGradient(lStart, ornY, lEnd, ornY,
                        new int[]{0x00D8E2FF, 0x99D8E2FF}, null, Shader.TileMode.CLAMP);
                paint.setShader(lgL);
                paint.setColor(0xFFFFFFFF);
                paint.setStyle(Paint.Style.FILL);
                c.drawRect(lStart, ornY - 0.9f, lEnd, ornY + 0.9f, paint);
                paint.setShader(null);

                float rStart = infoCX + tw / 2f + gap;
                float rEnd = rStart + lineW;
                LinearGradient lgR = new LinearGradient(rStart, ornY, rEnd, ornY,
                        new int[]{0x99D8E2FF, 0x00D8E2FF}, null, Shader.TileMode.CLAMP);
                paint.setShader(lgR);
                paint.setColor(0xFFFFFFFF);
                c.drawRect(rStart, ornY - 0.9f, rEnd, ornY + 0.9f, paint);
                paint.setShader(null);
            }
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xBBD8E2FF);
            drawDiamond(c, lEnd - 24f, ornY, 6f, 6f, null);
            drawDiamond(c, infoCX + tw / 2f + gap + 24f, ornY, 6f, 6f, null);
            drawSparkle(c, titleEdge - 40f, ornY, 6.5f, 0xCCD4E0FF);
            drawSparkle(c, infoCX + tw / 2f + 40f, ornY, 6.5f, 0xCCD4E0FF);
        }

        textFit(c, title, infoCX, titleBase, ts, C_TEXT, Paint.Align.CENTER, true, true, 0.04f, infoTitleMaxW, true);

        float ss = fs(17f, 5.2f);
        textFit(c, sub, infoCX, infoSubBase, ss, C_SUB, Paint.Align.CENTER, false, false, 0.26f, infoSubMaxW, false);
    }

    // ===== 底部分类徽记 =====

    private void drawCategories(Canvas c) {
        int dim = searchMode ? 105 : 255;
        for (int i = 0; i < 5; i++) {
            float cx = land ? (infoCX + (i - 2) * 84f) : (428f + i * 186f);
            boolean active = (i == activeCategory);
            boolean pressed = pressedTarget == T_CAT && downCat == i;
            float cy = land ? (landCatCY + (active ? -2f : 0f)) : (catTop + (active ? 41f : 45f));
            float r = active ? (land ? 31f : 56f) : (land ? 26f : 45f);
            float ringOut = land ? 13f : 23f;
            float ringIn = land ? 7f : 13f;
            float ringInner = land ? 5f : 7f;
            float medAct = land ? 46f : 76f;
            float medIdle = land ? 36f : 60f;
            float labelBase = land ? (landCatCY + 74f) : (catTop + 130f);
            float labelMaxW = land ? 84f : 170f;
            float pulse = 0.5f + 0.5f * (float) Math.sin(animPhase * 2.0 * Math.PI);

            if (active && !searchMode) {
                paint.setStyle(Paint.Style.FILL);
                paint.setShader(new RadialGradient(cx, cy, r * 2.3f,
                        new int[]{Color.argb((int) (86 + 22 * pulse), 132, 152, 255), 0x334C5CC8, 0x00141648},
                        new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
                c.drawCircle(cx, cy, r * 2.3f, paint);
                paint.setShader(null);
            }

            // 圆盘
            paint.setStyle(Paint.Style.FILL);
            paint.setShader(new RadialGradient(cx, cy - r * 0.34f, r * 1.5f,
                    active ? new int[]{0xFF39458A, 0xFF1A204B, 0xFF0A0E25}
                            : new int[]{0xFF222A56, 0xFF111637, 0xFF070A1D},
                    new float[]{0f, 0.58f, 1f}, Shader.TileMode.CLAMP));
            paint.setAlpha(dim);
            c.drawCircle(cx, cy, r, paint);
            paint.setShader(null);
            paint.setAlpha(255);

            // 内外圈
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setPathEffect(null);
            if (active && !searchMode) {
                stroke.setColor(0x55C2D0FF);
                stroke.setStrokeWidth(1.4f);
                c.drawCircle(cx, cy, r + ringOut, stroke);
                stroke.setColor(0x33C2D0FF);
                c.drawCircle(cx, cy, r + ringIn, stroke);
            }
            stroke.setColor(active ? (searchMode ? 0x77DCE6FF : 0xFFF4F7FF) : 0x99BAC8FF);
            stroke.setStrokeWidth(active ? 2.2f : 1.5f);
            c.drawCircle(cx, cy, r, stroke);
            stroke.setColor(active ? 0x66E4ECFF : 0x3FB8C6FF);
            stroke.setStrokeWidth(1f);
            c.drawCircle(cx, cy, r - ringInner, stroke);

            // 徽记
            drawMedal(c, medals[i], cx, cy, active ? medAct : medIdle,
                    active ? 0xFFF2F6FF : 0xFFD4DFFF, dim);

            // 标签
            float ls = land ? fs(16f, 5.0f) : fs(21f, 6.2f);
            int lc = active
                    ? (searchMode ? 0x99C6D4FF : 0xFFF0F4FF)
                    : (searchMode ? 0x669AAEDF : 0xAAAEBFE8);
            if (pressed) lc = 0xFFF4F7FF;
            textFit(c, CAT_NAMES[i], cx, labelBase, ls, lc, Paint.Align.CENTER, false, active, 0.12f, labelMaxW, true);
        }
    }

    private void drawMedal(Canvas c, Bitmap bmp, float cx, float cy, float size, int color, int alpha) {
        if (bmp == null) {
            // 无素材时画罗盘星兜底
            paint.setStyle(Paint.Style.FILL);
            paint.setColor((alpha << 24) | (color & 0x00FFFFFF));
            drawSparkle(c, cx, cy, size * 0.42f, (alpha << 24) | (color & 0x00FFFFFF));
            return;
        }
        paint.setFilterBitmap(true);
        paint.setStyle(Paint.Style.FILL);
        PorterDuffColorFilter filter = color == 0xFFF2F6FF ? medalFilterActive
                : (color == 0xFFE4ECFF ? medalFilterCore : medalFilterNormal);
        paint.setColorFilter(filter);
        paint.setAlpha(alpha);
        dstRect.set(cx - size / 2f, cy - size / 2f, cx + size / 2f, cy + size / 2f);
        c.drawBitmap(bmp, null, dstRect, paint);
        paint.setAlpha(255);
        paint.setColorFilter(null);
    }

    // ===== 右侧字母星轨（固定 24 列完整显示，无上下翻动）=====

    /** 字母轨固定底座 + 实际出现过的其它首字母，按 A→Z→# 排列 */
    private void buildRailSet() {
        boolean[] on = new boolean[27];
        for (int i = 0; i < RAIL_BASE.length(); i++) on[railIndexOf(RAIL_BASE.charAt(i))] = true;
        for (LetterGroup g : groups) {
            if (g.letter == null || g.letter.isEmpty()) continue;
            on[railIndexOf(g.letter.charAt(0))] = true;
        }
        railSetN = 0;
        for (int i = 0; i < 27; i++) if (on[i]) railSet[railSetN++] = railLetterOf(i);
    }

    private static int railIndexOf(char c) {
        int v = c - 'A';
        return (v < 0 || v > 25) ? 26 : v;
    }

    private static char railLetterOf(int i) {
        return i == 26 ? '#' : (char) ('A' + i);
    }

    private int groupOfLetter(char c) {
        for (int i = 0; i < groups.size(); i++) {
            String l = groups.get(i).letter;
            if (l != null && l.length() == 1 && l.charAt(0) == c) return i;
        }
        return -1;
    }

    private float railSlot() {
        int n = Math.max(1, railSetN);
        return (railBandBottom - railBandTop) / n;
    }

    private void drawRail(Canvas c) {
        if (activeCategory != CAT_ALL || groups.isEmpty() || railSetN <= 0) return;
        int n = railSetN;
        float slot = railSlot();
        float right = 1600f - railRight;
        float lineX = right - 28f;
        float letterX = right - 46f;
        // 列数越多字号越小，保证 24 列完整一屏；横屏高度有限时再按槽高收紧，避免字母上下叠在一起
        float k = Math.min(1f, 24f / n);
        if (land) k = Math.min(k, Math.max(0.42f, slot / 46f));

        // 轨道竖线
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(new LinearGradient(0f, railBandTop, 0f, railBandBottom,
                new int[]{0x00AABAFF, 0x7AAABAFF, 0x3AAABAFF, 0x00AABAFF},
                new float[]{0f, 0.35f, 0.76f, 1f}, Shader.TileMode.CLAMP));
        c.drawRect(lineX - 0.9f, railBandTop, lineX + 0.9f, railBandBottom, paint);
        paint.setShader(null);

        for (int j = 0; j < n; j++) {
            char letter = railSet[j];
            int gi = groupOfLetter(letter);
            float cy = railBandTop + slot * (j + 0.5f);
            boolean active = gi >= 0 && gi == letterIdx;
            String ls1 = String.valueOf(letter);
            // 所有字母同一字号：激活列只靠白羽旗 + 菱形锚点区分，不再放大字号
            float ls = fs(30f * k, 9.4f * k);

            if (active) {
                float halfH = Math.min(21f, slot * 0.40f);
                float leftX = lineX - 150f;
                tmpPath.reset();
                tmpPath.moveTo(leftX, cy - halfH + halfH * 0.34f);
                tmpPath.lineTo(lineX, cy - halfH);
                tmpPath.lineTo(lineX, cy + halfH);
                tmpPath.lineTo(leftX, cy + halfH - halfH * 0.34f);
                tmpPath.close();
                paint.setStyle(Paint.Style.FILL);
                paint.setShader(new LinearGradient(leftX, cy, lineX, cy,
                        new int[]{0x00E8EEFF, 0x3DE4ECFF, 0xDBECF2FF, 0xFFF8FAFF},
                        new float[]{0f, 0.28f, 0.72f, 1f}, Shader.TileMode.CLAMP));
                c.drawPath(tmpPath, paint);
                paint.setShader(null);

                text(c, ls1, letterX, cy + ls * 0.35f, ls, 0xFF12142F,
                        Paint.Align.RIGHT, true, true, 0.02f, false);

                paint.setStyle(Paint.Style.FILL);
                paint.setShader(new RadialGradient(lineX, cy, Math.min(22f, slot * 0.46f),
                        new int[]{0x99F4F7FF, 0x44C8D8FF, 0x00141648},
                        new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP));
                c.drawCircle(lineX, cy, Math.min(22f, slot * 0.46f), paint);
                paint.setShader(null);
                paint.setColor(0xFFF4F7FF);
                drawDiamond(c, lineX, cy, 5f, 7f, null);
            } else {
                boolean has = gi >= 0;
                text(c, ls1, letterX, cy + ls * 0.35f, ls,
                        has ? 0xFFD6E2FF : 0x42869ED4,
                        Paint.Align.RIGHT, true, false, 0.02f, false);
                paint.setStyle(Paint.Style.FILL);
                paint.setShader(null);
                paint.setColor(0xFF101236);
                drawDiamond(c, lineX, cy, 3.6f, 4.8f, null);
                drawDiamond(c, lineX, cy, 3.6f, 4.8f, has ? 0xB2C6E6FF : 0x3C7A8CC8);
            }
        }
    }

    // ===== 顶栏 =====

    private void drawTopbar(Canvas c) {
        float cy = topbarTop + 42f;
        boolean hp = pressedTarget == T_HOME && !moved;
        float hx = 112f;
        float hr = 42f;

        // 左上圆形月牙徽记按钮
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(new RadialGradient(hx - 12f, cy - 14f, 66f,
                new int[]{hp ? 0x883A3C9E : 0x6B383A94, hp ? 0x553C3A94 : 0x36090A20},
                new float[]{0f, 1f}, Shader.TileMode.CLAMP));
        c.drawCircle(hx, cy, hr, paint);
        paint.setShader(null);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setPathEffect(null);
        stroke.setStrokeWidth(hp ? 2.6f : 1.6f);
        stroke.setColor(hp ? 0xFFF4F7FF : 0x88B4C4FF);
        c.drawCircle(hx, cy, hr, stroke);
        stroke.setColor(0x77B8C8FF);
        stroke.setStrokeWidth(1.4f);
        c.drawCircle(hx, cy, 37.5f, stroke);
        drawCrescent(c, hx - 2f, cy + 1.5f, 17f, 0xFFEEF3FF);
        drawSparkle(c, hx + 9f, cy - 8f, 6.5f, 0xFFC9D6FF);

        // 「全部应用」胶囊
        tmpRect.set(176f, topbarTop + 4f, 432f, topbarTop + 80f);
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(new LinearGradient(0f, topbarTop + 4f, 0f, topbarTop + 80f,
                new int[]{hp ? 0x88262C64 : 0x77252C60, hp ? 0x66212650 : 0x55111638},
                null, Shader.TileMode.CLAMP));
        c.drawRoundRect(tmpRect, 38f, 38f, paint);
        paint.setShader(null);
        stroke.setColor(hp ? 0xFFF0F5FF : 0x88B4C4FF);
        stroke.setStrokeWidth(hp ? 2.2f : 1.5f);
        c.drawRoundRect(tmpRect, 38f, 38f, stroke);
        float pillFs = fs(30f, 9.4f);
        text(c, "全部应用", 304f, cy + pillFs * 0.35f, pillFs,
                hp ? 0xFFF7FAFF : 0xFFEEF2FF, Paint.Align.CENTER, true, false, 0.14f, true);
        drawSparkle(c, 206f, cy, 5.5f, 0xCCD8E2FF);
        drawSparkle(c, 402f, cy, 5.5f, 0xCCD8E2FF);

        // 右上搜索圆钮
        drawRoundButton(c, 1407f, cy, T_SEARCH, searchMode);
        boolean sp = pressedTarget == T_SEARCH || searchMode;
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        stroke.setPathEffect(null);
        stroke.setColor(sp ? 0xFFFFFFFF : 0xCCD4E0FF);
        stroke.setStrokeWidth(2.2f);
        c.drawCircle(1404f, cy - 3f, 10f, stroke);
        c.drawLine(1411.5f, cy + 4.5f, 1421f, cy + 14f, stroke);

        // 右上设置圆钮
        drawRoundButton(c, 1497f, cy, T_SETTINGS, false);
        drawGearIcon(c, 1497f, cy, pressedTarget == T_SETTINGS);
    }

    private void drawRoundButton(Canvas c, float cx, float cy, int target, boolean active) {
        boolean p = pressedTarget == target || active;
        float r = 35f;
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(new RadialGradient(cx - 8f, cy - 10f, 56f,
                new int[]{p ? 0x88363C8C : 0x6B2A3168, p ? 0x5524285C : 0x360C0E28},
                new float[]{0f, 1f}, Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, r, paint);
        paint.setShader(null);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setPathEffect(null);
        stroke.setStrokeWidth(p ? 2.2f : 1.5f);
        stroke.setColor(p ? 0xFFF4F7FF : 0x77B4C4FF);
        c.drawCircle(cx, cy, r, stroke);
        if (active) {
            stroke.setColor(0x44D4E0FF);
            stroke.setStrokeWidth(1.3f);
            c.drawCircle(cx, cy, r + 7f, stroke);
        }
    }

    private void drawGearIcon(Canvas c, float cx, float cy, boolean pressed) {
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        stroke.setPathEffect(null);
        stroke.setColor(pressed ? 0xFFFFFFFF : 0xCCD4E0FF);
        stroke.setStrokeWidth(2.0f);
        c.drawCircle(cx, cy, 6.2f, stroke);
        stroke.setStrokeWidth(2.2f);
        for (int i = 0; i < 8; i++) {
            double a = Math.toRadians(i * 45.0);
            float cos = (float) Math.cos(a), sin = (float) Math.sin(a);
            c.drawLine(cx + cos * 9.4f, cy + sin * 9.4f, cx + cos * 14.4f, cy + sin * 14.4f, stroke);
        }
        stroke.setColor(pressed ? 0xAAFFFFFF : 0x55D4E0FF);
        stroke.setStrokeWidth(1.2f);
        c.drawCircle(cx, cy, 13.2f, stroke);
    }

    // ===== 星图检索头 =====

    private void drawSearchHeader(Canvas c) {
        if (!searchMode) return;
        float labelBase = searchLabelBase;
        text(c, "星图检索 · SEARCH", searchCX, labelBase, fs(17f, 5.2f), C_SUB,
                Paint.Align.CENTER, false, false, 0.38f, false);

        // 细线
        float ux1 = searchCX - searchUnderW, ux2 = searchCX + searchUnderW;
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(new LinearGradient(ux1, 0f, ux2, 0f,
                new int[]{0x00D6E0FF, 0xBBD6E0FF, 0xE0E2EEFF, 0xBBD6E0FF, 0x00D6E0FF},
                new float[]{0f, 0.16f, 0.5f, 0.84f, 1f}, Shader.TileMode.CLAMP));
        c.drawRect(ux1, searchUnderlineY - 0.9f, ux2, searchUnderlineY + 0.9f, paint);
        paint.setShader(null);

        float midY = searchMidY;
        // 放大镜
        float ix = searchIconX;
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        stroke.setPathEffect(null);
        stroke.setColor(0xE0DCE8FF);
        stroke.setStrokeWidth(2.6f);
        c.drawCircle(ix, midY - 4f, 14f, stroke);
        c.drawLine(ix + 10.5f, midY + 6.5f, ix + 22f, midY + 18f, stroke);

        // 清除按钮
        boolean hasText = searchBox != null && searchBox.length() > 0;
        boolean cp = pressedTarget == T_CLEAR && hasText;
        int ccx = Math.round(searchClearX);
        float ccy = midY;
        float cr = land ? 22f : 27f;
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(new RadialGradient(ccx - 6f, ccy - 8f, cr * 1.7f,
                new int[]{cp ? 0x99404890 : 0x55303870, 0x280D1030},
                new float[]{0f, 1f}, Shader.TileMode.CLAMP));
        c.drawCircle(ccx, ccy, cr, paint);
        paint.setShader(null);
        int ccol = hasText ? (cp ? 0xFFF4F7FF : 0xDCCAD8FF) : 0x50C4D2FF;
        stroke.setColor(ccol);
        stroke.setStrokeWidth(1.5f);
        c.drawCircle(ccx, ccy, cr, stroke);
        stroke.setStrokeWidth(land ? 1.9f : 2.2f);
        float cg = land ? 6.5f : 8f;
        c.drawLine(ccx - cg, ccy - cg, ccx + cg, ccy + cg, stroke);
        c.drawLine(ccx + cg, ccy - cg, ccx - cg, ccy + cg, stroke);

        // 结果提示
        String hint;
        if (query.isEmpty()) {
            hint = "键入应用名称或首字母，星图即时收束";
        } else if (searchApps.isEmpty()) {
            hint = "RESULTS · 找到 0 项 · 换个关键词试试";
        } else {
            hint = "RESULTS · 找到 " + searchApps.size() + " 项 · 键入名称或首字母即时检索";
        }
        textFit(c, hint, searchCX, searchHintBase, fs(18f, 5.6f), 0xB39AAEE0,
                Paint.Align.CENTER, false, false, 0.18f, searchHintMaxW, false);
    }

    // ===== 落款 =====

    private void drawFootmark(Canvas c) {
        String word = searchMode ? "SEARCH"
                : (activeCategory != CAT_ALL ? CAT_EN[activeCategory] : "ALL APPLICATIONS");
        String foot = "SONG OF THE WELKIN MOON  ·  YOHAKU  ·  " + word;
        textFit(c, foot, footCX, footBase, fs(15f, 4.2f), 0x6B96A6DC,
                Paint.Align.CENTER, false, false, 0.34f, footMaxW, false);
    }

    // ===== 基础绘制工具 =====

    private float fs(float designPx, float minSp) {
        return Math.max(designPx, minSp * scaledDensity / s);
    }

    private void applyTextStyle(float size, int color, Paint.Align align,
                                boolean useSerif, boolean bold, float ls, boolean shadow) {
        Typeface tf;
        if (useSerif) tf = bold ? serifBold : serif;
        else tf = bold ? sansBold : sans;
        textPaint.setTypeface(tf);
        textPaint.setTextSize(size);
        textPaint.setColor(color);
        textPaint.setTextAlign(align);
        textPaint.setLetterSpacing(ls);
        textPaint.setStyle(Paint.Style.FILL);
        textPaint.setFakeBoldText(false);
        // 关闭文字 shadowLayer：避免硬件层为每段文字生成离屏纹理，保持滚动/拖拽帧率与省电
        textPaint.clearShadowLayer();
    }

    private float measureText(String s, float size, Typeface tf, float ls) {
        if (s == null) s = "";
        textPaint.setTypeface(tf);
        textPaint.setTextSize(size);
        textPaint.setLetterSpacing(ls);
        return textPaint.measureText(s);
    }

    private void text(Canvas c, String s, float x, float y, float size, int color, Paint.Align align,
                      boolean useSerif, boolean bold, float ls, boolean shadow) {
        applyTextStyle(size, color, align, useSerif, bold, ls, shadow);
        c.drawText(s == null ? "" : s, x, y, textPaint);
        textPaint.clearShadowLayer();
    }

    private void textFit(Canvas c, String s, float x, float y, float size, int color, Paint.Align align,
                         boolean useSerif, boolean bold, float ls, float maxW, boolean shadow) {
        if (s == null) s = "";
        Typeface tf = useSerif ? (bold ? serifBold : serif) : (bold ? sansBold : sans);
        float sz = size;
        textPaint.setTypeface(tf);
        textPaint.setLetterSpacing(ls);
        textPaint.setTextSize(sz);
        float w = textPaint.measureText(s);
        if (w > maxW && w > 0f) {
            sz = sz * (maxW / w) * 0.985f;
        }
        applyTextStyle(sz, color, align, useSerif, bold, ls, shadow);
        c.drawText(s, x, y, textPaint);
        textPaint.clearShadowLayer();
    }

    private void drawSparkle(Canvas c, float x, float y, float r, int color) {
        tmpPath.reset();
        tmpPath.moveTo(x, y - r);
        tmpPath.quadTo(x + r * 0.16f, y - r * 0.16f, x + r, y);
        tmpPath.quadTo(x + r * 0.16f, y + r * 0.16f, x, y + r);
        tmpPath.quadTo(x - r * 0.16f, y + r * 0.16f, x - r, y);
        tmpPath.quadTo(x - r * 0.16f, y - r * 0.16f, x, y - r);
        tmpPath.close();
        paint.setShader(null);
        paint.setColorFilter(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(color);
        c.drawPath(tmpPath, paint);
    }

    private void drawDiamond(Canvas c, float x, float y, float rx, float ry, Integer strokeColor) {
        tmpPath.reset();
        tmpPath.moveTo(x, y - ry);
        tmpPath.lineTo(x + rx, y);
        tmpPath.lineTo(x, y + ry);
        tmpPath.lineTo(x - rx, y);
        tmpPath.close();
        if (strokeColor != null) {
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeWidth(1.4f);
            stroke.setStrokeCap(Paint.Cap.BUTT);
            stroke.setPathEffect(null);
            stroke.setColor(strokeColor);
            c.drawPath(tmpPath, stroke);
        } else {
            paint.setShader(null);
            paint.setColorFilter(null);
            paint.setStyle(Paint.Style.FILL);
            c.drawPath(tmpPath, paint);
        }
    }

    private void drawCrescent(Canvas c, float cx, float cy, float r, int color) {
        tmpPath.reset();
        tmpPath.addCircle(cx, cy, r, Path.Direction.CW);
        tmpPath2.reset();
        tmpPath2.addCircle(cx + r * 0.38f, cy - r * 0.32f, r * 0.98f, Path.Direction.CW);
        tmpPath.op(tmpPath2, Path.Op.DIFFERENCE);
        paint.setShader(null);
        paint.setColorFilter(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(color);
        c.drawPath(tmpPath, paint);
    }

    private void drawEntryIcon(Canvas c, Entry e, float cx, float cy, float size, float radius, boolean border) {
        if (e == null) return;
        dstRect.set(cx - size / 2f, cy - size / 2f, cx + size / 2f, cy + size / 2f);
        paint.setShader(null);
        paint.setColorFilter(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0x8A05071E);
        c.drawRoundRect(dstRect, radius, radius, paint);

        Bitmap bmp = e.rounded;
        if (bmp != null) {
            bitmapPaint.setFilterBitmap(true);
            bitmapPaint.setColorFilter(null);
            c.drawBitmap(bmp, null, dstRect, bitmapPaint);
        } else if (e.icon != null) {
            int bw = e.icon.getWidth(), bh = e.icon.getHeight();
            if (bw > 0 && bh > 0) {
                int side = Math.min(bw, bh);
                int l = (bw - side) / 2, t = (bh - side) / 2;
                srcRect.set(l, t, l + side, t + side);
                bitmapPaint.setFilterBitmap(true);
                c.drawBitmap(e.icon, srcRect, dstRect, bitmapPaint);
            }
        }
        if (border) {
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setPathEffect(null);
            stroke.setColor(0x4DD4E0FF);
            stroke.setStrokeWidth(1.6f);
            c.drawRoundRect(dstRect, radius, radius, stroke);
        }
    }

    private String enName(Entry e) {
        if (e == null || e.app == null) return "ALL";
        String l = e.app.label == null ? "" : e.app.label;
        String p = e.app.pkg == null ? "" : e.app.pkg;
        String both = (l + " " + p).toLowerCase(Locale.ROOT);
        if (has(both, "原神", "genshin", "yuanshen")) return "GENSHIN IMPACT";
        if (has(both, "星穹铁道", "starrail")) return "HONKAI: STAR RAIL";
        if (has(both, "明日方舟", "arknights")) return "ARKNIGHTS";
        if (has(both, "永恒世界", "eternum")) return "ETERNUM";
        if (has(both, "月光")) return "MOON AXIXI";
        if (has(both, "yukihub")) return "YUKIHUB";
        if (has(both, "崩坏", "honkai")) return "HONKAI";
        if (has(both, "绝区零")) return "ZENLESS ZONE ZERO";
        if (has(both, "白银之城", "silverpalace")) return "SILVER PALACE";
        if (has(both, "安全中心")) return "SECURITY";
        if (has(both, "相机")) return "CAMERA";
        if (has(both, "相册")) return "GALLERY";
        if (has(both, "设置")) return "SETTINGS";
        if (has(both, "百度网盘")) return "BAIDU NETDISK";
        if (has(both, "哔哩哔哩", "bilibili")) return "BILIBILI";
        if (has(both, "抖音", "douyin", "aweme")) return "DOUYIN";
        if (has(both, "享做笔记")) return "NOTES";
        if (has(both, "小黑盒")) return "XIAOHEIHE";
        if (has(both, "讯飞输入法")) return "IFLYTEK IME";
        if (has(both, "超级互联")) return "HYPER CONNECT";
        if (has(both, "超级文件")) return "HYPER FILE";
        if (has(both, "age动漫", "agefans")) return "AGE FANS";
        if (has(both, "deepseek")) return "DEEPSEEK";
        if (has(both, "wallpaper")) return "WALLPAPER ENGINE";
        if (has(both, "潮汐", "tide")) return "TIDE";
        if (has(both, "日历")) return "CALENDAR";
        if (has(both, "时钟")) return "CLOCK";
        if (has(both, "计算器")) return "CALCULATOR";
        if (e.category >= 0 && e.category < CAT_EN.length) return CAT_EN[e.category];
        return "APP";
    }

    private String initialOf(MainActivity.AppInfo a) {
        if (a == null) return "?";
        if (a.initial != null && !a.initial.trim().isEmpty()) {
            return a.initial.trim().toUpperCase(Locale.ROOT);
        }
        String l = a.label == null ? "" : a.label.trim();
        return l.isEmpty() ? "?" : l.substring(0, 1).toUpperCase(Locale.ROOT);
    }

    // ===================== 触摸 =====================

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        int action = ev.getActionMasked();
        float xd = (ev.getX() - offX) / s;
        float yd = ev.getY() / s;
        float slopD = touchSlop / s;
        switch (action) {
            case MotionEvent.ACTION_DOWN: {
                resetTouch();
                moved = false;
                longPressed = false;
                downXD = xd;
                downYD = yd;
                downTarget = hitTest(xd, yd);
                if (downTarget == T_CAT) {
                    downCat = hitCategory(xd, yd);
                    pressedTarget = T_CAT;
                } else if (downTarget == T_CENTER) {
                    downEntry = pageEntry(0);
                    pressedEntry = downEntry;
                    pressedTarget = T_CENTER;
                    if (downEntry != null) postDelayed(longPressRunnable, ViewConfiguration.getLongPressTimeout() + 36L);
                } else if (downTarget == T_SAT) {
                    downSat = hitSatellite(xd, yd);
                    downEntry = downSat >= 0 ? pageEntry(downSat + 1) : null;
                    pressedEntry = downEntry;
                    pressedTarget = T_SAT;
                    if (downEntry != null) postDelayed(longPressRunnable, ViewConfiguration.getLongPressTimeout() + 36L);
                } else if (downTarget == T_RAIL) {
                    railDragging = true;
                    jumpRailAt(yd);
                    pressedTarget = T_NONE;
                } else {
                    pressedTarget = downTarget;
                }
                if (downTarget == T_NONE && searchMode && searchBox != null && searchBox.hasFocus()) {
                    searchBox.clearFocus();
                    hideKeyboard();
                }
                invalidate();
                return true;
            }
            case MotionEvent.ACTION_MOVE: {
                if (railDragging) {
                    jumpRailAt(yd);
                    return true;
                }
                if (downTarget != T_NONE && !moved) {
                    if (Math.abs(xd - downXD) > slopD || Math.abs(yd - downYD) > slopD) {
                        moved = true;
                        removeCallbacks(longPressRunnable);
                        pressedTarget = T_NONE;
                        pressedEntry = null;
                        invalidate();
                    }
                }
                return true;
            }
            case MotionEvent.ACTION_UP: {
                removeCallbacks(longPressRunnable);
                if (railDragging) {
                    railDragging = false;
                    resetTouch();
                    invalidate();
                    return true;
                }
                if (longPressed) {
                    resetTouch();
                    invalidate();
                    return true;
                }
                if (!moved) {
                    int upTarget = hitTest(xd, yd);
                    if (upTarget != T_NONE && upTarget == downTarget) {
                        if (downTarget == T_CAT) {
                            int c2 = hitCategory(xd, yd);
                            if (c2 == downCat) fireTarget(downTarget, downCat, downEntry);
                        } else if (downTarget == T_RAIL) {
                            jumpRailAt(yd);
                        } else {
                            fireTarget(downTarget, downSat, downEntry);
                        }
                    }
                }
                resetTouch();
                invalidate();
                return true;
            }
            case MotionEvent.ACTION_CANCEL: {
                removeCallbacks(longPressRunnable);
                resetTouch();
                invalidate();
                return true;
            }
            default:
                return super.onTouchEvent(ev);
        }
    }

    private void resetTouch() {
        downTarget = T_NONE;
        pressedTarget = T_NONE;
        pressedEntry = null;
        downEntry = null;
        downSat = -1;
        railDragging = false;
    }

    private void fireTarget(int target, int sat, Entry entry) {
        if (host.hapticEnabled()) {
            try { performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); } catch (Throwable ignored) { Logs.once("MoonAppsView.java:2911", ignored); }
        }
        switch (target) {
            case T_HOME:
                if (searchMode) exitSearchMode();
                else if (activeCategory != CAT_ALL) selectCategory(CAT_ALL);
                else host.onBack();
                break;
            case T_SEARCH:
                toggleSearch();
                break;
            case T_SETTINGS:
                host.onOpenSettings();
                break;
            case T_CAT:
                if (activeCategory == downCat && !searchMode) {
                    // 再次点击当前分类：回到第一页
                    if (downCat == CAT_ALL) { letterPage = 0; updateActiveLetter(); }
                    else catPage = 0;
                    invalidate();
                } else {
                    selectCategory(downCat);
                }
                break;
            case T_CLEAR:
                clearSearchText();
                break;
            case T_PREV:
                changePage(-1);
                break;
            case T_NEXT:
                changePage(1);
                break;
            case T_CENTER:
            case T_SAT:
                launchEntry(entry);
                break;
            default:
                break;
        }
    }

    private int hitTest(float x, float y) {
        // 顶栏
        if (y >= topbarTop - 10f && y <= topbarTop + 94f) {
            if (x >= 64f && x <= 452f) return T_HOME;
            if (dist(x, y, 1407f, topbarTop + 42f) <= 50f) return T_SEARCH;
            if (dist(x, y, 1497f, topbarTop + 42f) <= 50f) return T_SETTINGS;
        }
        // 顶部分类
        int cat = hitCategory(x, y);
        if (cat >= 0) return T_CAT;
        // 搜索区清除按钮
        if (searchMode && dist(x, y, searchClearX, searchMidY) <= (land ? 36f : 46f)) return T_CLEAR;
        // 翻页箭头
        if (pageCount() > 1) {
            float ay = arrowY;
            if (Math.abs(x - (arrowCX - arrowDX)) <= arrowHitDX && Math.abs(y - ay) <= arrowHitDY) return T_PREV;
            if (Math.abs(x - (arrowCX + arrowDX)) <= arrowHitDX && Math.abs(y - ay) <= arrowHitDY) return T_NEXT;
        }
        // 中央星盘（可点范围大于中心图标）
        if (dist(x, y, dialCX, dialCY) <= 268f * dialK) return T_CENTER;
        // 卫星节点
        int sat = hitSatellite(x, y);
        if (sat >= 0 && pageEntry(sat + 1) != null) return T_SAT;
        // 字母轨
        if (!searchMode && activeCategory == CAT_ALL && !groups.isEmpty() && railSetN > 0) {
            if (x >= railLeft - 140f && x <= 1600f - railRight + 8f
                    && y >= railBandTop - 12f && y <= railBandBottom + 12f) {
                return T_RAIL;
            }
        }
        return T_NONE;
    }

    private int hitCategory(float x, float y) {
        if (land) {
            if (y < landCatCY - 44f || y > landCatCY + 90f) return -1;
            for (int i = 0; i < 5; i++) {
                float cx = infoCX + (i - 2) * 84f;
                if (Math.abs(x - cx) <= 42f) return i;
            }
            return -1;
        }
        if (y < catTop - 34f || y > catTop + 154f) return -1;
        for (int i = 0; i < 5; i++) {
            float cx = 428f + i * 186f;
            if (Math.abs(x - cx) <= 88f) return i;
        }
        return -1;
    }

    private int hitSatellite(float x, float y) {
        int count = satCountOnPage();
        if (count <= 0) return -1;
        for (int i = 0; i < count; i++) {
            boolean outer = i >= INNER_SLOTS;
            float phi = satPhi(count, i);
            double rad = Math.toRadians(phi);
            float orbitR = (outer ? OUTER_ORBIT_R : INNER_ORBIT_R) * dialK;
            float sx = dialCX + orbitR * (float) Math.sin(rad);
            float sy = dialCY - orbitR * (float) Math.cos(rad);
            float nodeR = (outer ? OUTER_NODE_R : INNER_NODE_R) * dialK;
            float hitR = (outer ? OUTER_NODE_R + 14f : INNER_NODE_R + 16f) * dialK;
            if (dist(x, y, sx, sy) <= hitR) return i;
            boolean labelAbove = Math.cos(rad) >= 0f;
            float halfW, labelFs, padTop, padBottom;
            if (land) {
                labelFs = outer ? fs(19f, 5.6f) : fs(23f, 7.0f);
                halfW = (outer ? Math.max(120f, 156f * dialK) : Math.max(130f, 190f * dialK)) * 0.5f + 10f;
                padTop = 18f;
                padBottom = 16f;
            } else {
                halfW = outer ? 80f : 98f;
                labelFs = outer ? 21f : 26f;
                padTop = 22f;
                padBottom = 24f;
            }
            if (labelAbove) {
                if (Math.abs(x - sx) <= halfW && y >= sy - nodeR - labelFs - padTop && y <= sy - nodeR - 4f) return i;
            } else {
                if (Math.abs(x - sx) <= halfW && y >= sy + nodeR + 2f && y <= sy + nodeR + labelFs + padBottom) return i;
            }
        }
        return -1;
    }

    private void jumpRailAt(float yd) {
        if (groups.isEmpty() || railSetN <= 0) return;
        float slot = railSlot();
        int j = (int) Math.floor((yd - railBandTop) / slot);
        if (j < 0) j = 0;
        if (j > railSetN - 1) j = railSetN - 1;
        int idx = groupOfLetter(railSet[j]);
        if (idx < 0) {
            // 该字母暂时没有应用：就近跳到后面/前面最近的有应用的章节，拖动整列时不会“点不动”
            int ri = railIndexOf(railSet[j]);
            int best = -1, bestD = 99;
            for (int i = 0; i < groups.size(); i++) {
                String l = groups.get(i).letter;
                if (l == null || l.isEmpty()) continue;
                int d = railIndexOf(l.charAt(0)) - ri;
                if (d >= 0 && d < bestD) { bestD = d; best = i; }
            }
            if (best < 0) {
                bestD = 99;
                for (int i = 0; i < groups.size(); i++) {
                    String l = groups.get(i).letter;
                    if (l == null || l.isEmpty()) continue;
                    int d = ri - railIndexOf(l.charAt(0));
                    if (d >= 0 && d < bestD) { bestD = d; best = i; }
                }
            }
            idx = best;
        }
        if (idx < 0) return;
        jumpLetter(idx);
    }

    private static float dist(float x1, float y1, float x2, float y2) {
        float dx = x1 - x2, dy = y1 - y2;
        return (float) Math.sqrt(dx * dx + dy * dy);
    }
}