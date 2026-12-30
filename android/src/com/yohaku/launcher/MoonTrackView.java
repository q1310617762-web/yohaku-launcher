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
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.SweepGradient;
import android.graphics.Typeface;
import android.os.Process;
import android.os.SystemClock;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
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
 * 空月之歌（MOON）· 全部应用页 —— 「星轨过境」（方案 C 定稿 v2.0）。
 *
 * 设计定稿：余白迭代文件夹/空月之歌_全部应用页_应用摆放重设计_v1/方案C_星轨过境_1600x2560.png
 *           + 空月之歌_全部应用页_月落壁纸_v1（官网主视觉壁纸 + 网页特效）。
 *
 * 结构：
 *  - 底图：官网主视觉「月落」壁纸（assets/moon/scene_bg.jpg / scene_bg_land.jpg）；
 *    竖屏 cover 等比铺满 + 月核锚点 (0.4876, 0.4161)；横屏按 2560 宽整幅铺满（不裁画面），
 *    多出的高度（1234 之外）留在顶部做延展夜空，月核落 (1280, coreY) 作版面锚点，超宽屏才按高铺满；
 *  - 星轨：一道以屏幕中轴对称的正拱圆弧（竖屏圆心 (800,1280) R=680 / 横屏圆心 (1280, apex+R) R=940），
 *    两端渐隐、拱顶最亮；最多 6 个应用等大（竖 r=74 / 横 r=80）沿弧从左到右按频次入座，常用在右；
 *  - 界面极简：顶栏月牙 + 「全部应用」+ 搜索/设置两枚线描图标；右侧 24 字母轨；
 *    底部中央大标题 = 当前最常用应用名 + 「01 / 06」；底部分类为纯文字 tab（选中加粗 + 下划短线）。
 *
 * 交互：点星点启动应用（长按弹「添加到桌面 / 卸载」）；点分类切换；右侧字母轨点/拖跳字母；
 *      左右滑动或点标题两侧 ‹ › 翻页；搜索图标展开检索；返回键：搜索→分类→桌面。
 *
 * 通用适配：竖屏按 1600 宽、横屏按 2560 宽等比缩放，Hd 随实际屏比延伸（底部栏锚定底边）。
 */
@SuppressWarnings("deprecation")
public class MoonTrackView extends FrameLayout {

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

    // ===== 触摸目标 =====
    private static final int T_NONE = 0;
    private static final int T_HOME = 1;
    private static final int T_SEARCH = 2;
    private static final int T_SETTINGS = 3;
    private static final int T_CAT = 4;
    private static final int T_PREV = 5;
    private static final int T_NEXT = 6;
    private static final int T_CLEAR = 7;
    private static final int T_NODE = 8;
    private static final int T_RAIL = 9;

    private static final int PAGE = 6;
    private static final String RAIL_BASE = "ABCDEFGHJKLMNOPQRSTWXYZ#";

    private static final int C_TEXT = 0xFFF3F6FF;
    private static final int C_DIM = 0x9AB4CAF0;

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

    private final Host host;
    private final Context ctx;
    private final SharedPreferences prefs;
    private final EditText searchBox;
    private final float density;
    private final int touchSlop;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bmpPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Path tmpPath = new Path();
    private final Path tmpPath2 = new Path();
    private final Rect tmpRect = new Rect();
    private final RectF tmpRectF = new RectF();

    private final Typeface serif = Typeface.create("serif", Typeface.NORMAL);
    private final Typeface serifBold = Typeface.create("serif", Typeface.BOLD);
    private final Typeface sans = Typeface.create("sans-serif", Typeface.NORMAL);
    private final Typeface sansMed = Typeface.create("sans-serif-medium", Typeface.NORMAL);

    // ===== 数据 =====
    private final ArrayList<Entry> allEntries = new ArrayList<>();
    private final ArrayList<LetterGroup> groups = new ArrayList<>();
    private final ArrayList<Entry> categoryApps = new ArrayList<>();
    private final ArrayList<Entry> searchApps = new ArrayList<>();
    private final ArrayList<Entry> emptyList = new ArrayList<>();
    private final Map<String, Integer> localCounts = new HashMap<>();
    private final Map<String, Float> sysUsage = new HashMap<>();
    private boolean built = false;
    private boolean firstBuild = true;
    private boolean queryDirty = false;
    private long lastUsageQueryAt = 0L;
    private boolean usageQueried = false;
    private boolean usageDirty = false;
    private long dataSig = Long.MIN_VALUE;
    private int totalApps = 0;

    private String query = "";
    private boolean searchMode = false;
    private boolean settingText = false;
    private int activeCategory = CAT_ALL;
    private int letterIdx = 0;
    private int letterPage = 0;
    private int catPage = 0;
    private int searchPage = 0;
    private String activeLetter = "";

    // ===== 几何（设计坐标）=====
    private float k = 1f;
    private float Wd = 1600f;
    private float Hd = 2560f;
    private boolean land = false;
    /** 手机竖屏专属版式：窄长屏（宽高比 < 0.58，手机 / 折叠外屏）放大字号与触控尺寸，平板/横屏不变 */
    private boolean phone = false;
    /** 手机竖屏文字放大系数（平板/横屏恒 1，保证原版式逐像素不变） */
    private float tsf = 1f;
    private float insetTopD = 0f, insetBottomD = 0f, insetImeD = 0f;
    private int insetTopPx = 0, insetBottomPx = 0, insetImePx = 0;

    private float arcCx = 800f, arcCy = 1280f, arcR = 680f, nodeR = 74f;
    private float railCx = 1550f, railTop = 620f, railBottom = 1670f, railStep = 45.65f;
    private float topCy = 186f;
    private float brandCresX = 112f, brandTextX = 152f;
    private float searchCx = 1440f, setCx = 1540f, iconR = 22f;
    private float titleY = 1912f, titleSize = 118f, subY = 1988f;
    private float tabsY = 2210f;
    private float anchorX = 780f, anchorY = 1065f;
    private float fxW = 1600f, fxSkyH = 1500f;
    private float clusterCx = 352f, clusterCy = 700f;
    private LinearGradient topScrim, bottomScrim, skyFade;
    private RadialGradient vignette, titleDim;
    private SweepGradient arcShader;
    // 横屏底图布局（设计坐标）：bgTop=底图顶边，bgScale=底图缩放（>1 时超宽屏围绕月核裁两侧）
    private float bgTop = 0f, bgLeft = 0f, bgScale = 1f;
    private float scrimTopBot = 620f, scrimBotTop = 1740f;
    private boolean bgLand = false;

    private Bitmap bgBitmap;
    private boolean bgTried = false;
    private int warmRetry = 0;
    // 横屏顶部延展夜空的「一行色带」：从底图顶端若干行按列取均值（滤星点）再横向平滑得到 2560×1，
    // 竖向拉伸铺满 0..bgTop，与底图首行同色衔接，不再出现固定色带造成的横向分界线
    private Bitmap skyBandBmp;
    private boolean skyBandTried = false;

    // ===== FX 表 =====
    private static final class Star { float x, y, r, per, ph; }
    private static final class Mote { float x, y, rise, life, sway, ph; }
    private static final class Meteor { float x0, y0, vx, vy, born; }
    private final ArrayList<Star> stars = new ArrayList<>();
    private final ArrayList<Star> sparkles = new ArrayList<>();
    private final ArrayList<Star> cluster = new ArrayList<>();
    private final ArrayList<Mote> motes = new ArrayList<>();
    private final ArrayList<Meteor> meteors = new ArrayList<>();
    private boolean fxLand = false;
    private boolean fxBuilt = false;
    private long nextMeteorAt = 0;

    // ===== 动画 / 交互 =====
    private boolean paneShown = false;
    private long enterStartMs = 0;
    // 切页过渡「星落成拱 · 穿云版」intro 时间轴（t = 秒，0 → 3.2；由 MoonPageFxView 动画逐帧推入）
    private boolean introMode = false;
    private float introT = 0f;
    private float introNodeDy = 0f, introLabelMul = 1f, introLabelDy = 0f;
    // 全部应用页动态壁纸（录屏处理后的循环视频，见 MoonVideoBg）：下层 TextureView，与本视图同挂 paneView。
    // bgVideoArmed=true 表示视频层已接管背景：本视图不再自绘静态底图 scene_bg*.jpg，intro 期间视频层透明度跟 wv 同步淡入。
    private View bgVideoView = null;
    private boolean bgVideoArmed = false;
    private int downTarget = T_NONE, pressedTarget = T_NONE;
    private int downSlot = -1, pressedSlot = -1, downCat = -1;
    private float downXD = 0f, downYD = 0f;
    private float downX = 0f, downY = 0f;
    private boolean moved = false, longPressed = false, railDragging = false, swipeStage = false, downSwiped = false;
    private Entry downEntry = null;

    private final Runnable frameRun = new Runnable() {
        @Override public void run() {
            if (!paneShown) return;
            invalidate();
            postDelayed(this, 40);
        }
    };

    private final Runnable longPressRun = new Runnable() {
        @Override public void run() {
            if (moved || longPressed || downEntry == null) return;
            longPressed = true;
            pressedSlot = -1;
            if (host.hapticEnabled()) {
                try { performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); } catch (Throwable ignored) { Logs.once("MoonTrackView.java:246", ignored); }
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

    public MoonTrackView(Context context, Host host) {
        super(context);
        this.ctx = context;
        this.host = host;
        this.prefs = context.getSharedPreferences("yohaku_moon_apps", Context.MODE_PRIVATE);
        this.density = context.getResources().getDisplayMetrics().density;
        this.touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        setWillNotDraw(false);
        setClickable(true);
        // 背景由 onDraw 自绘（整屏壁纸位图 / 兜底深色）；View 自身保持透明，切页「穿云」过渡时下层桌面才能透出来
        setBackgroundColor(0x00000000);

        searchBox = new EditText(context);
        searchBox.setBackground(null);
        searchBox.setSingleLine(true);
        searchBox.setHint("搜索应用");
        // 普通文本类型：与主应用列表搜索框一致，中文输入法（讯飞 / Gboard）在输入框内显示拼音预编辑
        searchBox.setInputType(InputType.TYPE_CLASS_TEXT);
        searchBox.setImeOptions(EditorInfo.IME_ACTION_SEARCH | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        searchBox.setGravity(Gravity.LEFT | Gravity.CENTER_VERTICAL);
        searchBox.setPadding(0, 0, 0, 0);
        searchBox.setIncludeFontPadding(false);
        searchBox.setVisibility(GONE);
        searchBox.setFocusable(true);
        searchBox.setFocusableInTouchMode(true);
        searchBox.setTextColor(C_TEXT);
        searchBox.setHintTextColor(0x887FA0D6);
        searchBox.setTypeface(serif);
        searchBox.setTextSize(TypedValue.COMPLEX_UNIT_PX, 46f);
        searchBox.setLetterSpacing(0.05f);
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
                if (searchMode && !searchApps.isEmpty()) launchEntry(searchApps.get(0));
                return true;
            }
            return false;
        });
        // 用 LayoutParams（宽高 + 左上边距）定位，交给 FrameLayout 正常 measure/layout：
        // 旧写法 MATCH_PARENT 参数 + 在 onLayout 里手动 searchBox.layout(l,t,r,b) 会绕开 measure，
        // TextView 的 Layout 仍按整屏宽算且尺寸变化后不重建 → 文字能进 Editable（查询生效）却画不出来。
        FrameLayout.LayoutParams sbLp = new FrameLayout.LayoutParams(0, 0);
        sbLp.leftMargin = 210; sbLp.topMargin = 128; sbLp.width = 1120; sbLp.height = 120;
        addView(searchBox, sbLp);
        loadLocalCounts();
    }

    /** 搜索输入框定位：每套版式的设计坐标 × k 换算成 LayoutParams（只在几何变化时 setLayoutParams） */
    private void placeSearchBox() {
        if (searchBox == null) return;
        searchBox.setTextSize(TypedValue.COMPLEX_UNIT_PX, 46f * tsf * k);
        float lx = land ? 260f : (phone ? 190f : 210f);
        float rx = land ? 2240f : 1330f;
        float st = tsf;
        int left = Math.round(lx * k);
        int top = Math.round((topCy - 58f * st) * k);
        int w = Math.round((rx - lx) * k);
        int h = Math.round(120f * st * k);
        ViewGroup.LayoutParams raw = searchBox.getLayoutParams();
        if (!(raw instanceof FrameLayout.LayoutParams)) return;
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) raw;
        if (lp.leftMargin == left && lp.topMargin == top && lp.width == w && lp.height == h) return;
        lp.leftMargin = left;
        lp.topMargin = top;
        lp.width = w;
        lp.height = h;
        searchBox.setLayoutParams(lp);
    }

    // ===================== 对外接口 =====================
    public EditText getSearchBox() { return searchBox; }

    public void warmUp() {
        if (built) return;
        List<MainActivity.AppInfo> apps = host.allApps();
        if (apps == null || apps.isEmpty()) {
            if (warmRetry < 24) {
                warmRetry++;
                postDelayed(this::warmUp, 300);
            }
            return;
        }
        warmRetry = 0;
        rebuild();
    }

    public void warmBackdrop() { }

    /** 当前顶栏（系统状态栏）顶部 inset，px。切页过渡期间 MainActivity 用它冻结顶栏高度，
     *  避免返回桌面时状态栏隐藏导致 inset 归零、整页重排（顶栏与拱形星图瞬跳一个状态栏高度）。 */
    public int systemInsetTop() { return insetTopPx; }

    public void setSystemInsets(int top, int bottom, int ime) {
        top = Math.max(0, top);
        bottom = Math.max(0, bottom);
        ime = Math.max(0, ime);
        if (top == insetTopPx && bottom == insetBottomPx && ime == insetImePx) return;
        insetTopPx = top;
        insetBottomPx = bottom;
        insetImePx = ime;
        insetTopD = top / k;
        insetBottomD = bottom / k;
        insetImeD = ime / k;
        if (getWidth() > 0 && getHeight() > 0) updateGeometry(getWidth(), getHeight());
        invalidate();
    }

    public void onPaneShown() {
        paneShown = true;
        if (!built) rebuild();
        else if (usageDirty) {
            usageDirty = false;
            resortExisting();
        }
        restartAnim();
        removeCallbacks(frameRun);
        post(frameRun);
        invalidate();
    }

    public void onPaneHidden() {
        paneShown = false;
        removeCallbacks(frameRun);
        removeCallbacks(longPressRun);
        resetTouch();
        hideKeyboard();
        settingText = true;
        if (searchBox != null) {
            searchBox.clearFocus();
            if (searchBox.length() > 0) searchBox.setText("");
            searchBox.setVisibility(GONE);
        }
        settingText = false;
        if (searchMode) {
            searchMode = false;
            query = "";
            queryDirty = false;
            searchApps.clear();
            searchPage = 0;
        }
        requestLayout();
        invalidate();
    }

    public void setQuery(String q) {
        String nq = q == null ? "" : q.trim();
        if (!built) { query = nq; return; }
        if (nq.equals(query)) return;
        query = nq;
        queryDirty = true;
        if (!query.isEmpty() && !searchMode) {
            searchMode = true;
            if (searchBox != null) searchBox.setVisibility(VISIBLE);
            requestLayout();
        }
        searchPage = 0;
        rebuildSearchList();
        restartAnim();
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

    public boolean handleBack() {
        if (searchMode) { exitSearchMode(); return true; }
        if (activeCategory != CAT_ALL) { selectCategory(CAT_ALL); return true; }
        return false;
    }

    /** 计入本地启动次数（与桌面周星座共用 yohaku_moon_apps 的 c_ 键） */
    public void noteLaunch(String pkg) {
        if (pkg == null || pkg.isEmpty()) return;
        int c = localCounts.containsKey(pkg) ? localCounts.get(pkg) : 0;
        c++;
        localCounts.put(pkg, c);
        prefs.edit().putInt("c_" + pkg, c).apply();
        usageDirty = true;
    }

    public List<MainActivity.AppInfo> topDeskApps(int n) {
        if (!built || computeDataSig(host.allApps()) != dataSig) {
            try { rebuild(); } catch (Throwable ignored) { Logs.once("MoonTrackView.java:476", ignored); }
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

    // ===================== 数据 =====================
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

    private void loadLocalCounts() {
        try {
            Map<String, ?> all = prefs.getAll();
            if (all == null) return;
            for (Map.Entry<String, ?> en : all.entrySet()) {
                String key = en.getKey();
                if (key != null && key.startsWith("c_") && en.getValue() instanceof Number) {
                    localCounts.put(key.substring(2), ((Number) en.getValue()).intValue());
                }
            }
        } catch (Throwable ignored) { Logs.once("MoonTrackView.java:521", ignored); }
    }

    private void rebuild() {
        allEntries.clear();
        groups.clear();
        List<MainActivity.AppInfo> apps = host.allApps();
        dataSig = computeDataSig(apps);
        totalApps = apps == null ? 0 : apps.size();
        refreshSystemUsageIfNeeded();

        HashMap<String, LetterGroup> groupMap = new HashMap<>();
        if (apps != null) {
            for (MainActivity.AppInfo a : apps) {
                if (a == null || a.label == null) continue;
                Entry e = new Entry();
                e.app = a;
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
        rebuildCategoryList();
        rebuildSearchList();
        catPage = clampPage(catPage, categoryApps);
        letterPage = clampPageForLetter();
        searchPage = clampPage(searchPage, searchApps);
        built = true;
        restartAnim();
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

    private int groupOfLetter(char c) {
        for (int i = 0; i < groups.size(); i++) {
            String l = groups.get(i).letter;
            if (l != null && l.length() == 1 && l.charAt(0) == c) return i;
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

    private void resortExisting() {
        for (Entry e : allEntries) e.score = scoreOf(e.app);
        for (LetterGroup g : groups) Collections.sort(g.apps, SCORE_SORT);
        rebuildCategoryList();
        rebuildSearchList();
        catPage = clampPage(catPage, categoryApps);
        letterPage = clampPageForLetter();
        searchPage = clampPage(searchPage, searchApps);
    }

    private void queueIcon(final Entry target, final MainActivity.AppInfo a) {
        post(new Runnable() {
            @Override public void run() {
                if (target.rounded != null) return;
                Bitmap b = safeIcon(a);
                Bitmap r = makeRoundedIcon(b);
                if (b == null && r == null) return;
                target.icon = b;
                target.rounded = r;
                invalidate();
            }
        });
    }

    private Bitmap safeIcon(MainActivity.AppInfo a) {
        try {
            Bitmap b = host.iconOf(a);
            if (b != null) return b;
        } catch (Throwable ignored) { Logs.once("MoonTrackView.java:679", ignored); }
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
        } catch (Throwable ignored) { Logs.once("MoonTrackView.java:691", ignored); }
        return null;
    }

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

    // ---- 分类判定（同星盘版：系统 category + 关键词 + 系统标记，全设备通用）----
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
        } catch (Throwable ignored) { Logs.once("MoonTrackView.java:734", ignored); }
        if (acat == ApplicationInfo.CATEGORY_GAME || isGameText(ll, pl)) return CAT_GAME;
        if (isSystemPriorityText(ll, pl)) return CAT_SYS;
        if (acat == ApplicationInfo.CATEGORY_AUDIO || acat == ApplicationInfo.CATEGORY_VIDEO
                || acat == ApplicationInfo.CATEGORY_IMAGE || isMediaText(ll, pl)) return CAT_MEDIA;
        boolean sysFlag = (flags & (ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0;
        if (sysFlag || isSystemText(ll, pl)) return CAT_SYS;
        return CAT_TOOL;
    }

    private boolean has(String text, String... keys) {
        for (String s : keys) if (text.contains(s)) return true;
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

    // ---- 使用频率（与桌面周星座同一套打分）----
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
        } catch (Throwable ignored) { Logs.once("MoonTrackView.java:863", ignored); }
    }

    // ===================== 列表 / 分页 =====================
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

    private int pageCountFor(List<Entry> list) {
        return Math.max(1, (list.size() + PAGE - 1) / PAGE);
    }

    private int pageCount() { return pageCountFor(activeList()); }

    private int clampPage(int page, List<Entry> list) {
        int pc = pageCountFor(list);
        return Math.max(0, Math.min(pc - 1, page));
    }

    private int clampPageForLetter() {
        if (groups.isEmpty() || letterIdx < 0 || letterIdx >= groups.size()) return 0;
        return clampPage(letterPage, groups.get(letterIdx).apps);
    }

    /** 当前页显示的应用数（≤6） */
    private int pageItemCount() {
        List<Entry> l = activeList();
        int st = getPage() * PAGE;
        return Math.max(0, Math.min(PAGE, l.size() - st));
    }

    /** 槽位 slot 从左到右（0=最左）→ 频次升序，最常用在右端 */
    private Entry slotEntry(int slot) {
        List<Entry> l = activeList();
        int m = pageItemCount();
        int st = getPage() * PAGE;
        if (slot < 0 || slot >= m) return null;
        return l.get(st + (m - 1 - slot));
    }

    private float slotAngle(int slot) {
        int m = Math.max(1, pageItemCount());
        return 270f + (slot - (m - 1) / 2f) * 18f;
    }

    private float slotX(int slot) {
        return arcCx + arcR * (float) Math.cos(Math.toRadians(slotAngle(slot)));
    }

    private float slotY(int slot) {
        return arcCy + arcR * (float) Math.sin(Math.toRadians(slotAngle(slot)));
    }

    private void changePage(int delta) {
        int pc = pageCount();
        if (pc <= 1) return;
        int np = getPage() + delta;
        if (np < 0 || np >= pc) return;
        setPage(np);
        if (host.hapticEnabled()) {
            try { performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); } catch (Throwable ignored) { Logs.once("MoonTrackView.java:938", ignored); }
        }
        restartAnim();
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
            try { performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); } catch (Throwable ignored) { Logs.once("MoonTrackView.java:952", ignored); }
        }
        restartAnim();
        invalidate();
    }

    private void jumpRailAt(float yd) {
        int idx = Math.round((yd - railTop) / railStep);
        idx = Math.max(0, Math.min(RAIL_BASE.length() - 1, idx));
        int gi = groupOfLetter(RAIL_BASE.charAt(idx));
        if (gi < 0) {
            // 找最近的已有分组
            for (int d = 1; d < RAIL_BASE.length(); d++) {
                if (idx - d >= 0) {
                    int g2 = groupOfLetter(RAIL_BASE.charAt(idx - d));
                    if (g2 >= 0) { gi = g2; break; }
                }
                if (idx + d < RAIL_BASE.length()) {
                    int g2 = groupOfLetter(RAIL_BASE.charAt(idx + d));
                    if (g2 >= 0) { gi = g2; break; }
                }
            }
        }
        if (gi >= 0 && gi != letterIdx) jumpLetter(gi);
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
            try { performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); } catch (Throwable ignored) { Logs.once("MoonTrackView.java:990", ignored); }
        }
        if (changed) {
            restartAnim();
            invalidate();
        }
    }

    private void launchEntry(Entry e) {
        if (e == null || e.app == null) return;
        if (host.hapticEnabled()) {
            try { performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); } catch (Throwable ignored) { Logs.once("MoonTrackView.java:1001", ignored); }
        }
        String pkg = e.app.pkg;
        if (pkg != null) {
            noteLaunch(pkg);
            e.score += 12f;
            usageDirty = true;
        }
        host.onLaunch(e.app);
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

    // ===== 搜索 =====
    private void enterSearchMode() {
        searchMode = true;
        searchPage = 0;
        if (searchBox != null) {
            searchBox.setVisibility(VISIBLE);
            searchBox.setTextSize(TypedValue.COMPLEX_UNIT_PX, 46f * tsf * k);
        }
        requestLayout();
        restartAnim();
        if (host.hapticEnabled()) {
            try { performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); } catch (Throwable ignored) { Logs.once("MoonTrackView.java:1044", ignored); }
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
        settingText = true;
        if (searchBox != null) {
            if (searchBox.length() > 0) searchBox.setText("");
            searchBox.clearFocus();
            searchBox.setVisibility(GONE);
        }
        settingText = false;
        hideKeyboard();
        requestLayout();
        restartAnim();
        invalidate();
    }

    private void toggleSearch() {
        if (searchMode) exitSearchMode();
        else enterSearchMode();
    }

    private void clearSearchText() {
        if (searchBox == null) return;
        if (searchBox.length() > 0) {
            settingText = true;
            searchBox.setText("");
            settingText = false;
            query = "";
            queryDirty = false;
            searchApps.clear();
            searchPage = 0;
            restartAnim();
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
        } catch (Throwable ignored) { Logs.once("MoonTrackView.java:1103", ignored); }
    }

    private void hideKeyboard() {
        if (searchBox == null) return;
        try {
            InputMethodManager imm = (InputMethodManager) ctx.getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) imm.hideSoftInputFromWindow(searchBox.getWindowToken(), 0);
        } catch (Throwable ignored) { Logs.once("MoonTrackView.java:1111", ignored); }
    }

    private void restartAnim() {
        enterStartMs = SystemClock.uptimeMillis();
        if (paneShown) {
            removeCallbacks(frameRun);
            post(frameRun);
        }
    }

    // ===================== 切页过渡 intro 时间轴（星落成拱 · 穿云版） =====================
    /** 进入过渡态：页面按 intro 时间轴自绘（t0：进入=0，返回=3.2），期间不响应触摸 */
    public void beginIntro(float t0) {
        introMode = true;
        introT = t0;
        syncVideoIntroAlpha();
        resetTouch();
        removeCallbacks(longPressRun);
        removeCallbacks(frameRun);
        invalidate();
    }

    /** 过渡动画每帧推入时间（秒，沿前进时间轴 0 → 3.2） */
    public void setIntroTime(float t) {
        if (!introMode) return;
        introT = t;
        syncVideoIntroAlpha();
        invalidate();
    }

    /** 退出过渡态：正常渲染（入场动画视为已完成，避免收尾后再播一遍入场） */
    public void endIntro() {
        if (!introMode) return;
        introMode = false;
        introNodeDy = 0f; introLabelMul = 1f; introLabelDy = 0f;
        enterStartMs = SystemClock.uptimeMillis() - 3000L;
        invalidate();
    }

    public boolean isIntroMode() { return introMode; }

    // ===================== 全部应用页动态壁纸（底层视频） =====================
    /** 挂接下层视频层（MoonVideoBg，paneView 的第一个子节点，位于本视图之下） */
    public void attachVideoLayer(View v) { bgVideoView = v; }

    /**
     * 视频层是否已接管背景：解码启动成功后由 MainActivity 置 true；释放 / 失败置 false → 回落静态底图 scene_bg*.jpg。
     * 过渡期间（introMode）透明度跟底图淡入曲线 wv 同步，返回/进入都是同一时间轴原路倒放，无跳变。
     */
    public void setVideoBackdrop(boolean on) {
        bgVideoArmed = on;
        if (bgVideoView != null) {
            if (on) {
                bgVideoView.setVisibility(View.VISIBLE);
                bgVideoView.setAlpha(introMode ? introWv() : 1f);
            } else {
                bgVideoView.setAlpha(0f);
                bgVideoView.setVisibility(View.INVISIBLE);
            }
        }
        invalidate();
    }

    public boolean isVideoBackdrop() { return bgVideoArmed; }

    /** 过渡里底图淡入系数（1.02–1.52s 0→1）：静态底图与视频层共用 */
    private float introWv() { return easeOut(clamp((introT - 1.02f) / 0.50f, 0f, 1f)); }

    private void syncVideoIntroAlpha() {
        if (bgVideoView != null && bgVideoArmed) bgVideoView.setAlpha(introWv());
    }

    /** 供过渡层取当前页拱形落位点（px，含 intro 整页缩放），返回节点数 */
    public int introNodes(float[] out) {
        if (out == null) return 0;
        int m = Math.min(6, pageItemCount());
        float sa = introPageScale();
        float cx = getWidth() * 0.5f, cy = getHeight() * 0.5f;
        for (int i = 0; i < m; i++) {
            float x = slotX(i) * k, y = slotY(i) * k;
            out[i * 2] = cx + (x - cx) * sa;
            out[i * 2 + 1] = cy + (y - cy) * sa;
        }
        return m;
    }

    /** 星落图层尺寸倍率（竖屏 1；横屏随节点半径缩小） */
    public float introScale() { return nodeR / 74f; }

    private float introPageScale() {
        float u = clamp01((introT - 0.80f) / 1.50f);
        return 1.06f - 0.06f * easeOut(u);
    }

    // ===================== 几何 =====================
    @Override protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int w = MeasureSpec.getSize(widthMeasureSpec);
        int h = MeasureSpec.getSize(heightMeasureSpec);
        super.onMeasure(widthMeasureSpec, heightMeasureSpec);
    }

    @Override protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w > 0 && h > 0) updateGeometry(w, h);
    }

    private void updateGeometry(int w, int h) {
        land = w > h;
        phone = !land && (w / (float) Math.max(1, h)) < 0.58f;
        tsf = phone ? 1.38f : 1f;
        k = land ? w / 2560f : w / 1600f;
        Wd = land ? 2560f : 1600f;
        Hd = h / k;
        insetTopD = insetTopPx / k;
        insetBottomD = insetBottomPx / k;
        insetImeD = insetImePx / k;
        if (!land) {
            arcCx = 800f; arcCy = 1280f; arcR = 680f; nodeR = 74f;
            railCx = 1550f; railTop = 620f + insetTopD; railBottom = 1670f + insetTopD;
            railStep = (railBottom - railTop) / (RAIL_BASE.length() - 1);
            topCy = 186f + insetTopD;
            brandCresX = 112f; brandTextX = 152f; iconR = 22f;
            searchCx = 1440f; setCx = 1540f;
            titleY = 1912f; titleSize = 118f; subY = 1988f;
            tabsY = Hd - Math.max(270f, 350f);
            anchorX = 780f; anchorY = 1065f;
            fxW = 1600f; fxSkyH = 1500f;
            clusterCx = 352f; clusterCy = 700f;
            bgTop = 0f; bgLeft = 0f; bgScale = 1f;
            scrimTopBot = 620f; scrimBotTop = 1740f;
            if (phone) {
                // 手机竖屏专属版式：同一套 1600 设计坐标缩到手机宽后，图标尺寸合适但字只有 6~7sp；
                // 这里单独放大顶栏 / 图标名 / 页码 / 分类 / 字母轨字号与图标半径，并拉长字母轨占满可用高度，
                // 平板竖屏（1600×2560 比例 0.625）和横屏不进这个分支，保持原版式。
                brandCresX = 100f; brandTextX = 142f; iconR = 30f;
                searchCx = 1410f; setCx = 1522f;
                railCx = 1536f;
                railTop = topCy + 190f;
                railBottom = tabsY - 190f;
                railStep = (railBottom - railTop) / (RAIL_BASE.length() - 1);
                subY = 2002f;
            }
        } else {
            // 横屏（2560 设计宽，Hd 随屏比 ≈1600）：
            // 底图按 2560 宽整幅铺满（不裁画面），比底图多出的高度（1234 之外）留在顶部做延展夜空；
            // 超宽屏（Hd < 1234）才按高铺满、围绕月核裁两侧。月核落 (1280, coreY) 作为版面锚点。
            final float imgW = 2560f, imgH = 1234f;
            if (Hd >= imgH) {
                bgScale = 1f; bgLeft = 0f; bgTop = Hd - imgH;
            } else {
                bgScale = imgH / Hd;
                bgLeft = 1280f - 0.5273f * imgW * bgScale;
                bgTop = 0f;
            }
            float coreY = bgTop + 0.2585f * imgH * bgScale;
            topCy = 108f + insetTopD;
            nodeR = 80f;
            arcCx = 1280f; arcR = 940f;
            float apexY = Math.max(topCy + 170f, coreY - 285f);   // 拱顶图标中心：落在月核光晕上方
            arcCy = apexY + arcR;
            tabsY = Hd - Math.max(88f, 108f);
            titleY = Math.max(tabsY - 262f, apexY + 470f); titleSize = 96f; subY = titleY + 64f;
            // 字母轨离右边缘留 ≥110 设计px：贴边的竖轨在横屏会被系统侧边手势热区吞掉点按
            // （实测荣耀平板横屏 右边缘 ~96px 为系统拦截带，railCx=2484 时 C~G 几行点不动；2380 全段可点）
            railCx = 2380f;
            railTop = topCy + 180f; railBottom = tabsY - 88f;
            railStep = (railBottom - railTop) / (RAIL_BASE.length() - 1);
            brandCresX = 96f; brandTextX = 140f; iconR = 26f;
            searchCx = 2432f; setCx = 2506f;
            anchorX = 1280f; anchorY = coreY;
            fxW = 2560f; fxSkyH = Math.max(760f, coreY + 260f);
            clusterCx = 500f; clusterCy = coreY + 47f;
            scrimTopBot = bgTop + 170f; scrimBotTop = tabsY - 210f;
        }
        // 横竖屏切换：换用对应底图（scene_bg.jpg / scene_bg_land.jpg）
        if (bgLand != land) { bgLand = land; dropBg(); }
        // 压暗层 / 光效 shader（设计坐标）
        float skyTop0 = -20f, skyTop1 = land ? scrimTopBot : 620f;
        topScrim = new LinearGradient(0f, skyTop0, 0f, skyTop1,
                new int[]{0x7805091F, 0x2E05091F, 0x0005091F},
                new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP);
        float b0 = land ? scrimBotTop : 1740f, b1 = land ? Hd : 2420f;
        bottomScrim = new LinearGradient(0f, b0, 0f, b1,
                new int[]{0x0005091F, 0xA805091F},
                new float[]{0f, 1f}, Shader.TileMode.CLAMP);
        vignette = new RadialGradient(land ? 1280f : 800f, Hd * 0.46f, Math.max(w, h) * 0.62f / k,
                new int[]{0x0005091F, 0x0005091F, 0x3805091F},
                new float[]{0f, 0.62f, 1f}, Shader.TileMode.CLAMP);
        titleDim = new RadialGradient(land ? 1280f : 800f, titleY + 26f, land ? 680f : 620f,
                new int[]{land ? 0x7C05091F : 0x5205091F, 0x0005091F}, null, Shader.TileMode.CLAMP);
        if (land && bgTop > 1f) {
            // 顶部延展夜空：色带用底图顶端像素均值（skyBand()）竖向拉伸，这里只留一层「自上而下渐隐」的夜空压暗；
            // 旧方案用固定渐变 bandShader 垫底图，末端色与底图首行差 2~4 级、再叠 seamShader 反而压出一条横向暗带
            skyFade = new LinearGradient(0f, 0f, 0f, bgTop,
                    new int[]{0xF505091F, 0x0005091F},
                    new float[]{0f, 1f}, Shader.TileMode.CLAMP);
        } else {
            skyFade = null;
            skyBandBmp = null; skyBandTried = false;
        }
        arcShader = new SweepGradient(arcCx, arcCy,
                new int[]{0x00E4EEFF, 0x00E4EEFF, 0xC8EEF4FF, 0x00E4EEFF, 0x00E4EEFF},
                new float[]{0f, 0.598f, 0.75f, 0.902f, 1f});
        if (!fxBuilt || fxLand != land) {
            fxLand = land;
            fxBuilt = true;
            buildFx();
        }
        placeSearchBox();
        invalidate();
    }

    private void buildFx() {
        stars.clear(); sparkles.clear(); cluster.clear(); motes.clear(); meteors.clear();
        Random rnd = new Random(20261225L);
        for (int i = 0; i < 110; i++) {
            Star s = new Star();
            s.x = rnd.nextFloat() * fxW;
            s.y = 70f + rnd.nextFloat() * (fxSkyH - 130f);
            s.r = 0.8f + rnd.nextFloat() * 2.6f;
            s.per = 2f + rnd.nextFloat() * 4f;
            s.ph = rnd.nextFloat() * 6.283f;
            stars.add(s);
        }
        for (int i = 0; i < 12; i++) {
            Star s = new Star();
            s.x = 60f + rnd.nextFloat() * (fxW - 120f);
            s.y = 120f + rnd.nextFloat() * (fxSkyH * 0.62f);
            s.r = 6f + rnd.nextFloat() * 9f;
            s.per = 3f + rnd.nextFloat() * 2f;
            s.ph = rnd.nextFloat() * 6.283f;
            sparkles.add(s);
        }
        float cx = clusterCx, cy = clusterCy;
        float aa = land ? 150f : 236f, bb = land ? 30f : 46f;
        double rot = Math.toRadians(-7);
        for (int i = 0; i < 130; i++) {
            Star s = new Star();
            float gx = (float) (rnd.nextGaussian() * 0.55) * aa;
            float gy = (float) (rnd.nextGaussian() * 0.55) * bb;
            s.x = cx + gx * (float) Math.cos(rot) - gy * (float) Math.sin(rot);
            s.y = cy + gx * (float) Math.sin(rot) + gy * (float) Math.cos(rot);
            s.r = 0.7f + rnd.nextFloat() * 1.7f;
            s.per = 2f + rnd.nextFloat() * 4f;
            s.ph = rnd.nextFloat() * 6.283f;
            cluster.add(s);
        }
        for (int i = 0; i < 18; i++) {
            Mote m = new Mote();
            if (land) {
                m.x = 300f + rnd.nextFloat() * 1960f;
                m.y = anchorY - 50f + rnd.nextFloat() * 430f;
            } else {
                m.x = 200f + rnd.nextFloat() * 1200f;
                m.y = 1080f + rnd.nextFloat() * 420f;
            }
            m.rise = land ? 120f + rnd.nextFloat() * 180f : 180f + rnd.nextFloat() * 240f;
            m.life = 4f + rnd.nextFloat() * 2f;
            m.sway = 8f + rnd.nextFloat() * 12f;
            m.ph = rnd.nextFloat() * 6.283f;
            motes.add(m);
        }
        nextMeteorAt = SystemClock.uptimeMillis() + 1200L;
    }

    private Bitmap bgBitmap() {
        if (bgBitmap != null || bgTried) return bgBitmap;
        bgTried = true;
        bgLand = land;
        String path = land ? "moon/scene_bg_land.jpg" : "moon/scene_bg.jpg";
        try (InputStream is = ctx.getAssets().open(path)) {
            bgBitmap = BitmapFactory.decodeStream(is);
        } catch (Throwable ignored) { Logs.once("MoonTrackView.java:1337", ignored); }
        if (bgBitmap == null && land) {
            // 横版素材缺失时退回竖版
            try (InputStream is = ctx.getAssets().open("moon/scene_bg.jpg")) {
                bgBitmap = BitmapFactory.decodeStream(is);
            } catch (Throwable ignored) { Logs.once("MoonTrackView.java:1342", ignored); }
        }
        return bgBitmap;
    }

    private void dropBg() {
        bgTried = false;
        bgBitmap = null;
        skyBandBmp = null;
        skyBandTried = false;
    }

    /**
     * 横屏顶部延展夜空用的 2560×1 色带：取底图顶端 12 行按列求 RGB 均值（抹掉星点/噪点），
     * 再做 ±12px 横向盒式平滑（保留大尺度辉光起伏），竖向拉伸后贴在 0..bgTop，底边即底图首行同色，零接缝。
     */
    private Bitmap skyBand() {
        if (skyBandBmp != null || skyBandTried) return skyBandBmp;
        skyBandTried = true;
        Bitmap bg = bgBitmap();
        if (bg == null) return null;
        try {
            final int W = bg.getWidth();
            final int ROWS = Math.min(12, bg.getHeight());
            if (W <= 0 || ROWS <= 0) return null;
            int[] px = new int[W * ROWS];
            bg.getPixels(px, 0, W, 0, 0, W, ROWS);
            int[] col = new int[W];
            for (int x = 0; x < W; x++) {
                long r = 0, g = 0, b = 0;
                for (int y = 0; y < ROWS; y++) {
                    int c = px[y * W + x];
                    r += (c >> 16) & 255; g += (c >> 8) & 255; b += c & 255;
                }
                col[x] = 0xFF000000 | ((int) (r / ROWS) << 16) | ((int) (g / ROWS) << 8) | (int) (b / ROWS);
            }
            int[] band = new int[W];
            final int R = 12;
            for (int x = 0; x < W; x++) {
                long r = 0, g = 0, b = 0; int n = 0;
                for (int d = -R; d <= R; d++) {
                    int xx = Math.max(0, Math.min(W - 1, x + d));
                    int c = col[xx];
                    r += (c >> 16) & 255; g += (c >> 8) & 255; b += c & 255; n++;
                }
                band[x] = 0xFF000000 | ((int) (r / n) << 16) | ((int) (g / n) << 8) | (int) (b / n);
            }
            skyBandBmp = Bitmap.createBitmap(band, W, 1, Bitmap.Config.ARGB_8888);
        } catch (Throwable ignored) {
            skyBandBmp = null;
        }
        return skyBandBmp;
    }

    // ===================== 绘制 =====================
    @Override protected void onDraw(Canvas canvas) {
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        long now = SystemClock.uptimeMillis();
        float ts = now / 1000f;
        if (introMode) { drawIntro(canvas, w, h, ts); return; }

        drawBackground(canvas, w, h);

        canvas.save();
        canvas.scale(k, k);
        // 压暗层
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(topScrim);
        canvas.drawRect(0f, 0f, Wd, scrimTopBot, paint);
        paint.setShader(bottomScrim);
        canvas.drawRect(0f, scrimBotTop, Wd, Hd, paint);
        paint.setShader(vignette);
        canvas.drawRect(0f, 0f, Wd, Hd, paint);
        paint.setShader(titleDim);
        canvas.drawRect(0f, titleY - 800f, Wd, titleY + 800f, paint);
        paint.setShader(null);

        drawFx(canvas, ts, now);

        float t = (now - enterStartMs) / 1000f;
        drawTrack(canvas, t);
        drawNodes(canvas, t, ts);
        drawTopbar(canvas);
        if (!searchMode) drawRail(canvas);
        drawTitle(canvas, t);
        drawTabs(canvas);
        canvas.restore();
    }

    private void drawBackground(Canvas canvas, int w, int h) {
        drawBackground(canvas, w, h, 1f);
    }

    /** alphaMul：整幅底图淡入系数（0..1，切页过渡 intro 用）；视频层接管背景时底图由下层 TextureView 画，这里直接跳过 */
    private void drawBackground(Canvas canvas, int w, int h, float alphaMul) {
        if (bgVideoArmed) return;
        Bitmap bg = bgBitmap();
        if (bg == null) {
            canvas.drawColor(withAlpha(0xFF070C24, Math.round(255f * alphaMul)));
            return;
        }
        int oldA = bmpPaint.getAlpha();
        if (land) {
            // 顶部延展夜空（底图 2560×1234 比屏矮时）：用底图自身顶端色带竖向拉伸 + 夜空渐隐压暗，
            // 与底图首行无缝相接（旧固定色 bandShader/seamShader 会在 y=bgTop 留下一条横向分界线）
            if (bgTop > 1f) {
                Bitmap band = skyBand();
                if (band != null) {
                    tmpRectF.set(bgLeft, 0f, bgLeft + 2560f * bgScale, bgTop + 1f);
                    bmpPaint.setAlpha(Math.round(255f * alphaMul));
                    canvas.drawBitmap(band, null, tmpRectF, bmpPaint);
                    if (skyFade != null) {
                        paint.setStyle(Paint.Style.FILL);
                        paint.setShader(skyFade);
                        paint.setAlpha(Math.round(255f * alphaMul));
                        canvas.drawRect(bgLeft, 0f, bgLeft + 2560f * bgScale, bgTop, paint);
                        paint.setAlpha(255);
                        paint.setShader(null);
                    }
                }
            }
            bmpPaint.setAlpha(Math.round(255f * alphaMul));
            tmpRectF.set(bgLeft, bgTop, bgLeft + 2560f * bgScale, bgTop + 1234f * bgScale);
            canvas.drawBitmap(bg, null, tmpRectF, bmpPaint);
            bmpPaint.setAlpha(oldA);
            return;
        }
        float iw = bg.getWidth(), ih = bg.getHeight();
        float sc = Math.max(w / iw, h / ih);
        float dw = iw * sc, dh = ih * sc;
        float ax = 0.4876f, ay = 0.4161f;
        float px = anchorX * k, py = anchorY * k;
        float dx = px - ax * dw, dy = py - ay * dh;
        tmpRectF.set(dx, dy, dx + dw, dy + dh);
        bmpPaint.setAlpha(Math.round(255f * alphaMul));
        canvas.drawBitmap(bg, null, tmpRectF, bmpPaint);
        bmpPaint.setAlpha(oldA);
    }

    private void drawFx(Canvas canvas, float ts, long now) {
        // 1) 月核呼吸（4s 周期）
        float breath = 0.5f + 0.5f * (float) Math.sin(ts * (float) (Math.PI * 2.0 / 4.0));
        float br = (land ? 210f : 320f) * (0.94f + 0.08f * breath);
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(new RadialGradient(anchorX, anchorY, br,
                new int[]{withAlpha(0xFFD2E4FF, (int) (34 + 44 * breath)), 0x2A7EA8F0, 0x007EA8F0},
                new float[]{0f, 0.42f, 1f}, Shader.TileMode.CLAMP));
        canvas.drawCircle(anchorX, anchorY, br, paint);
        paint.setShader(null);

        // 2) 星云流雾（12s 往返 ±26px）
        float ph = (float) Math.sin(ts * (float) (Math.PI * 2.0 / 12.0));
        drawGlow(canvas, (land ? 760f : 520f) + ph * 26f, land ? 380f : 640f, land ? 300f : 430f,
                withAlpha(0xFF846EE2, (int) (66 + 34 * ph)));
        drawGlow(canvas, (land ? 1760f : 1080f) - ph * 26f, land ? 500f : 900f, land ? 360f : 520f,
                withAlpha(0xFF4C76EC, (int) (58 - 22 * ph)));

        // 3) 星点闪烁
        paint.setStyle(Paint.Style.FILL);
        for (int i = 0; i < stars.size(); i++) {
            Star s = stars.get(i);
            float a = 0.28f + 0.72f * (0.5f + 0.5f * (float) Math.sin(ts * (float) (Math.PI * 2.0 / s.per) + s.ph));
            paint.setColor(withAlpha(0xFFE8F0FF, (int) (a * 205)));
            canvas.drawCircle(s.x, s.y, s.r * (0.85f + 0.25f * a), paint);
        }
        // 四角星芒
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        for (int i = 0; i < sparkles.size(); i++) {
            Star s = sparkles.get(i);
            float a = 0.35f + 0.65f * (0.5f + 0.5f * (float) Math.sin(ts * (float) (Math.PI * 2.0 / s.per) + s.ph));
            float L = s.r * (0.75f + 0.35f * a);
            stroke.setColor(withAlpha(0xFFEAF2FF, (int) (a * 185)));
            stroke.setStrokeWidth(1.6f);
            canvas.drawLine(s.x - L, s.y, s.x + L, s.y, stroke);
            canvas.drawLine(s.x, s.y - L, s.x, s.y + L, stroke);
        }
        // 星屑群
        paint.setStyle(Paint.Style.FILL);
        for (int i = 0; i < cluster.size(); i++) {
            Star s = cluster.get(i);
            float a = 0.25f + 0.75f * (0.5f + 0.5f * (float) Math.sin(ts * (float) (Math.PI * 2.0 / s.per) + s.ph));
            paint.setColor(withAlpha(0xFFDCE8FF, (int) (a * 190)));
            canvas.drawCircle(s.x, s.y, s.r, paint);
        }
        // 流星（4–7s 一颗，同屏 ≤2，0.75s 划 220–340px）
        if (now > nextMeteorAt && meteors.size() < 2) {
            Meteor m = new Meteor();
            Random r = new Random(now);
            m.x0 = fxW * (0.25f + r.nextFloat() * 0.6f);
            m.y0 = fxSkyH * (0.06f + r.nextFloat() * 0.28f);
            float ang = (float) Math.toRadians(150 + r.nextFloat() * 20);
            float len = land ? 260f : 300f;
            m.vx = (float) Math.cos(ang) * len / 0.75f;
            m.vy = (float) Math.sin(ang) * len / 0.75f;
            m.born = now;
            meteors.add(m);
            nextMeteorAt = now + 4000L + (long) (r.nextFloat() * 3000L);
        }
        for (int i = meteors.size() - 1; i >= 0; i--) {
            Meteor m = meteors.get(i);
            float p = (now - m.born) / 750f;
            if (p >= 1f) { meteors.remove(i); continue; }
            float hx = m.x0 + m.vx * p * 0.75f, hy = m.y0 + m.vy * p * 0.75f;
            float tail = (land ? 0.16f : 0.22f);
            float fade = (float) Math.sin(Math.PI * Math.min(1f, p));
            if (p < 0.15f) fade = p / 0.15f;
            for (int seg = 0; seg < 14; seg++) {
                float u0 = seg / 14f, u1 = (seg + 1) / 14f;
                float sa = (1f - u0) * (1f - u0) * fade * 0.85f;
                stroke.setStrokeWidth(3.2f - 2.2f * u0);
                stroke.setColor(withAlpha(0xFFEFF6FF, (int) (sa * 235)));
                canvas.drawLine(hx - m.vx * u0 * tail, hy - m.vy * u0 * tail,
                        hx - m.vx * u1 * tail, hy - m.vy * u1 * tail, stroke);
            }
        }
        // 浮游光粒
        paint.setStyle(Paint.Style.FILL);
        for (int i = 0; i < motes.size(); i++) {
            Mote m = motes.get(i);
            float u = ((ts + m.ph) % m.life) / m.life;
            float y = m.y - u * m.rise;
            float x = m.x + (float) Math.sin(u * 6.283f * 1.5f + m.ph) * m.sway;
            float a = (float) Math.sin(Math.PI * u);
            paint.setColor(withAlpha(0xFFD4E6FF, (int) (a * 150)));
            canvas.drawCircle(x, y, 2.0f + (i % 3) * 0.7f, paint);
        }
    }

    private void drawGlow(Canvas canvas, float cx, float cy, float r, int color) {
        int c0 = color;
        int c1 = color & 0x00FFFFFF;
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(new RadialGradient(cx, cy, r, new int[]{c0, c1}, null, Shader.TileMode.CLAMP));
        canvas.drawCircle(cx, cy, r, paint);
        paint.setShader(null);
    }

    private void drawTrack(Canvas canvas, float t) {
        drawTrackP(canvas, easeOut(clamp(t / 0.30f, 0f, 1f)));
    }

    /** p：0..1 描出进度（自拱顶 270° 向两侧对称展开） */
    private void drawTrackP(Canvas canvas, float p) {
        if (p <= 0f) return;
        float sweep = 104f * p;
        float start = 270f - sweep / 2f;
        tmpRectF.set(arcCx - arcR, arcCy - arcR, arcCx + arcR, arcCy + arcR);
        // 柔光
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeWidth(land ? 10f : 13f);
        paint.setShader(arcShader);
        paint.setAlpha((int) (100 * p));
        canvas.drawArc(tmpRectF, start, sweep, false, paint);
        // 主线
        paint.setStrokeWidth(land ? 3.2f : 4f);
        paint.setAlpha((int) (255 * p));
        canvas.drawArc(tmpRectF, start, sweep, false, paint);
        paint.setAlpha(255);
        paint.setShader(null);
    }

    private void drawNodes(Canvas canvas, float t, float ts) {
        int m = pageItemCount();
        if (m <= 0) return;
        for (int slot = 0; slot < m; slot++) {
            Entry e = slotEntry(slot);
            if (e == null) continue;
            float aT = clamp((t - 0.05f - slot * 0.035f) / 0.34f, 0f, 1f);
            float a = easeOut(aT);
            if (a <= 0f) continue;
            float ang = 270f + (slotAngle(slot) - 270f) * a;
            float nx = arcCx + arcR * (float) Math.cos(Math.toRadians(ang));
            float ny = arcCy + arcR * (float) Math.sin(Math.toRadians(ang));
            boolean sel = (slot == m - 1);
            float scale = (pressedSlot == slot && !moved) ? 0.94f : 1f;
            drawNode(canvas, e, nx, ny, sel, a, scale, ts);
        }
    }

    private void drawNode(Canvas canvas, Entry e, float cx, float cy, boolean sel, float alpha, float scale, float ts) {
        float R = nodeR;
        float cyI = cy + introNodeDy;   // 过渡态：图标/辉光整体下移量（正常渲染恒为 0）
        // 冷光晕（选中更强 + 轻微呼吸）
        float pulse = sel ? (0.86f + 0.14f * (float) Math.sin(ts * 1.7f)) : 1f;
        float gr = R * (sel ? 2.35f : 1.85f);
        int c0 = sel ? withAlpha(0xFFEAF3FF, (int) (150 * alpha * pulse))
                : withAlpha(0xFFCFE4FF, (int) (78 * alpha));
        int c1 = sel ? withAlpha(0xFFB8D4FF, (int) (52 * alpha)) : withAlpha(0xFFB8D4FF, (int) (22 * alpha));
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(new RadialGradient(cx, cyI, gr,
                new int[]{c0, c1, c1 & 0x00FFFFFF}, new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
        canvas.drawCircle(cx, cyI, gr, paint);
        paint.setShader(null);

        // 图标
        float half = R * scale;
        Bitmap bmp = e.rounded != null ? e.rounded : e.icon;
        if (bmp != null) {
            tmpRectF.set(cx - half, cyI - half, cx + half, cyI + half);
            int oldA = bmpPaint.getAlpha();
            bmpPaint.setAlpha((int) (255 * alpha));
            canvas.drawBitmap(bmp, null, tmpRectF, bmpPaint);
            bmpPaint.setAlpha(oldA);
        } else {
            paint.setColor(withAlpha(0xCC2A3A6E, (int) (200 * alpha)));
            tmpRectF.set(cx - half, cyI - half, cx + half, cyI + half);
            canvas.drawRoundRect(tmpRectF, half * 0.24f, half * 0.24f, paint);
        }

        // 标签（选中更大加粗，带深色柔影保证亮雾上可读）
        float la = alpha * introLabelMul;
        if (la <= 0.003f) return;
        String label = e.app.label == null ? "" : e.app.label;
        if (label.isEmpty()) return;
        float ls = sel ? (land ? 44f : 46f * tsf) : 30f * tsf;
        textPaint.setTypeface(sel ? serifBold : serif);
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setColor(sel ? withAlpha(0xFFFFFFFF, (int) (255 * la))
                : withAlpha(0xFFE6EEFF, (int) (238 * la)));
        float maxW = land ? 230f : (phone ? (sel ? 196f : 176f) : 216f);
        float minLs = 18f * tsf;
        while (ls > minLs) {
            textPaint.setTextSize(ls);
            if (textPaint.measureText(label) <= maxW) break;
            ls -= 2f;
        }
        float ly = cy + R + (sel ? (land ? 52f : 62f) : (land ? 40f : 50f)) * tsf + introLabelDy;
        textPaint.setShadowLayer(9f, 0f, 3f, withAlpha(0xE0050A1E, (int) (225 * la)));
        canvas.drawText(label, cx, ly, textPaint);
        textPaint.clearShadowLayer();
    }

    private void drawTopbar(Canvas canvas) {
        boolean hp = pressedTarget == T_HOME && !moved;
        int brandColor = withAlpha(hp ? 0xFFB8CCFF : 0xFFF2F4FA, 245);
        if (searchMode) {
            // 搜索行：🔍 + EditText（真实控件）+ 清除 ×
            drawSearchIcon(canvas, brandTextX + 14f, topCy, iconR * 1.05f, withAlpha(0xFFDCE8FF, 235));
            // 输入下划线
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeWidth(1.6f);
            stroke.setColor(0x66B8CEFF);
            canvas.drawLine(land ? 260f : 210f, topCy + 66f * tsf, land ? 2240f : 1330f, topCy + 66f * tsf, stroke);
            if (query != null && !query.isEmpty()) {
                drawClearIcon(canvas, land ? 2286f : 1392f, topCy, iconR * 0.86f);
            }
        } else {
            // 月牙 + 「全部应用」：无圆盘、无胶囊（v1.5 极简）
            drawCrescent(canvas, brandCresX, topCy, iconR * 1.02f, brandColor);
            textPaint.setTypeface(serif);
            textPaint.setTextSize(50f * tsf);
            textPaint.setColor(brandColor);
            textPaint.setTextAlign(Paint.Align.LEFT);
            textPaint.setLetterSpacing(0.06f);
            Paint.FontMetrics fm = textPaint.getFontMetrics();
            float base = topCy - (fm.ascent + fm.descent) / 2f;
            drawTracked(canvas, "全部应用", brandTextX, base, textPaint, 3f * tsf, withAlpha(0xE0050A1E, 200));
            textPaint.setLetterSpacing(0f);
        }
        // 搜索 / 设置 两枚线描图标
        boolean sp = pressedTarget == T_SEARCH && !moved;
        boolean gp = pressedTarget == T_SETTINGS && !moved;
        if (!searchMode) {
            drawSearchIcon(canvas, searchCx, topCy, iconR * (sp ? 0.9f : 1f),
                    withAlpha(sp ? 0xFFFFFFFF : 0xFFDCE8FF, 235));
        }
        drawSunIcon(canvas, setCx, topCy, iconR * (gp ? 0.9f : 1f),
                withAlpha(gp ? 0xFFFFFFFF : 0xFFDCE8FF, 235));
    }

    private void drawTitle(Canvas canvas, float t) {
        List<Entry> list = activeList();
        int m = pageItemCount();
        if (list.isEmpty()) {
            textPaint.setTypeface(serif);
            textPaint.setTextSize(land ? 56f : 56f * tsf);
            textPaint.setTextAlign(Paint.Align.CENTER);
            textPaint.setColor(withAlpha(0xFFB8CCF2, 190));
            String s = searchMode ? (query.isEmpty() ? "" : "未找到应用") : "此分类暂无应用";
            if (searchMode && query.isEmpty()) s = "输入应用名开始搜索";
            if (!s.isEmpty()) canvas.drawText(s, land ? 1280f : 800f, titleY, textPaint);
            return;
        }
        Entry sel = list.get(getPage() * PAGE);
        if (sel == null || sel.app == null) return;
        String name = sel.app.label == null ? "" : sel.app.label;
        float baseAlpha = easeOut(clamp((t - 0.16f) / 0.24f, 0f, 1f));
        float cx = land ? 1280f : 800f;
        float ts = titleSize;
        float maxW = land ? 1400f : 1180f;
        textPaint.setTypeface(serifBold);
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setColor(withAlpha(0xFFFFFFFF, (int) (255 * baseAlpha)));
        textPaint.setLetterSpacing(0.04f);
        while (ts > 34f) {
            textPaint.setTextSize(ts);
            if (textPaint.measureText(name) <= maxW) break;
            ts -= 4f;
        }
        textPaint.setShadowLayer(14f, 0f, 4f, withAlpha(0xD004091C, (int) (220 * baseAlpha)));
        canvas.drawText(name, cx, titleY, textPaint);
        textPaint.clearShadowLayer();
        textPaint.setLetterSpacing(0f);

        // 序号「01 / 06」（当前最常用排名 / 总数）
        int total = list.size();
        int rank = getPage() * PAGE + 1;
        String sub = String.format(Locale.ROOT, "%02d / %02d", rank, total);
        textPaint.setTypeface(sans);
        textPaint.setTextSize(land ? 26f : 30f * tsf);
        textPaint.setColor(withAlpha(0xB8C6E6, (int) (200 * baseAlpha)));
        textPaint.setLetterSpacing(0.28f);
        canvas.drawText(sub, cx + 4.5f, subY, textPaint);
        textPaint.setLetterSpacing(0f);

        // 翻页：标题两侧 ‹ › + 底部小点
        if (pageCount() > 1) {
            boolean canPrev = getPage() > 0, canNext = getPage() < pageCount() - 1;
            float cy2 = titleY - ts * 0.32f;
            drawChevron(canvas, cx - (land ? 740f : 620f), cy2, (land ? 26f : 30f) * tsf, -1,
                    canPrev ? 0xCCDCE8FF : 0x3390A8D8);
            drawChevron(canvas, cx + (land ? 740f : 620f), cy2, (land ? 26f : 30f) * tsf, 1,
                    canNext ? 0xCCDCE8FF : 0x3390A8D8);
        }
    }

    private void drawChevron(Canvas canvas, float x, float y, float h, int dir, int color) {
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(land ? 3.6f : 4f * tsf);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        stroke.setStrokeJoin(Paint.Join.ROUND);
        stroke.setColor(color);
        tmpPath.reset();
        tmpPath.moveTo(x - dir * h * 0.45f, y - h);
        tmpPath.lineTo(x + dir * h * 0.45f, y);
        tmpPath.lineTo(x - dir * h * 0.45f, y + h);
        canvas.drawPath(tmpPath, stroke);
    }

    private void drawTabs(Canvas canvas) {
        int cx0 = land ? 1280 : 800;
        float gap = land ? 230f : (phone ? 202f : 186f);
        float size = 44f * tsf;
        for (int i = 0; i < 5; i++) {
            boolean active = !searchMode && activeCategory == i;
            float cx = cx0 + (i - 2) * gap;
            textPaint.setTypeface(active ? serifBold : serif);
            textPaint.setTextSize(active ? size * 1.06f : size);
            textPaint.setTextAlign(Paint.Align.CENTER);
            textPaint.setColor(active ? 0xFFFFFFFF : withAlpha(0xFFA6BADF, 190));
            textPaint.setLetterSpacing(0.05f);
            if (active || (pressedTarget == T_CAT && downCat == i)) {
                textPaint.setShadowLayer(10f, 0f, 2f, 0xB004091C);
            }
            canvas.drawText(CAT_NAMES[i], cx, tabsY, textPaint);
            textPaint.clearShadowLayer();
            if (active) {
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(0xFFFFFFFF);
                float hw = 26f * tsf;
                canvas.drawRoundRect(cx - hw, tabsY + 16f * tsf, cx + hw, tabsY + 22f * tsf, 3f, 3f, paint);
            }
        }
        textPaint.setLetterSpacing(0f);
    }

    private void drawRail(Canvas canvas) {
        if (activeCategory != CAT_ALL || groups.isEmpty()) return;
        int n = RAIL_BASE.length();
        for (int i = 0; i < n; i++) {
            char letter = RAIL_BASE.charAt(i);
            int gi = groupOfLetter(letter);
            float cy = railTop + railStep * i;
            boolean active = gi >= 0 && gi == letterIdx;
            String ls = String.valueOf(letter);
            textPaint.setTextAlign(Paint.Align.CENTER);
            if (active) {
                textPaint.setTypeface(sansMed);
                textPaint.setTextSize(31f * tsf);
                textPaint.setColor(0xFFFFFFFF);
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(0xFFFFFFFF);
                float dashR = railCx - (land ? 38f : 34f * tsf), dashL = railCx - (land ? 70f : 60f * tsf);
                canvas.drawRoundRect(dashL, cy - 1.6f * tsf, dashR, cy + 1.6f * tsf, 1.6f * tsf, 1.6f * tsf, paint);
            } else {
                textPaint.setTypeface(sans);
                textPaint.setTextSize(27f * tsf);
                textPaint.setColor(gi >= 0 ? withAlpha(0xFFCADAF8, 175) : withAlpha(0xFF8AA2D8, 70));
            }
            Paint.FontMetrics fm = textPaint.getFontMetrics();
            if (land) textPaint.setShadowLayer(7f, 0f, 2f, 0xD0050A1E);
            canvas.drawText(ls, railCx, cy - (fm.ascent + fm.descent) / 2f, textPaint);
            if (land) textPaint.clearShadowLayer();
        }
    }

    // ===================== 切页过渡：星落成拱 · 穿云版（intro 时间轴自绘） =====================
    private static float eoback(float x, float c1) {
        x = clamp01(x);
        float c3 = c1 + 1f;
        float u = x - 1f;
        return 1f + c3 * u * u * u + c1 * u * u;
    }

    /**
     * intro 态整页自绘（t = 秒，0 → 3.2；返回由 3.2 倒回 0，同一时间轴原路倒放）：
     *  1.02–1.52s 底图在雾白里淡入（整页 0.80–2.30s 由 1.06 回到 1.00）
     *  1.78–2.56s 星轨弧线描出；1.95s 起图标依次回弹落位（+60ms 标签）
     *  2.10s 顶栏 → 2.12s 底栏 → 2.18s 字母轨 → 2.20s 主标题 → 2.26s 页码
     * 云层 / 速度线 / 泛白 / 压暗 / 六星坠落由 MoonPageFxView 在本页之上绘制。
     */
    private void drawIntro(Canvas canvas, int w, int h, float ts) {
        final float t = introT;
        final float S = nodeR / 74f;
        final float wv = introWv();
        final float sa = introPageScale();

        if (wv > 0.003f) {
            canvas.save();
            canvas.scale(sa, sa, w * 0.5f, h * 0.5f);
            drawBackground(canvas, w, h, wv);
            canvas.restore();
        }
        if (wv <= 0.003f) return;   // 还没交接：整页透明，下方桌面可见

        canvas.save();
        canvas.scale(k, k);
        canvas.scale(sa, sa, Wd * 0.5f, Hd * 0.5f);

        // 压暗层
        int pa = Math.round(255f * wv);
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setAlpha(pa);
        paint.setShader(topScrim);
        canvas.drawRect(0f, 0f, Wd, scrimTopBot, paint);
        paint.setShader(bottomScrim);
        canvas.drawRect(0f, scrimBotTop, Wd, Hd, paint);
        paint.setShader(vignette);
        canvas.drawRect(0f, 0f, Wd, Hd, paint);
        paint.setShader(titleDim);
        canvas.drawRect(0f, titleY - 800f, Wd, titleY + 800f, paint);
        paint.setShader(null);
        paint.setAlpha(255);

        // 环境光效（月核 / 星云 / 星点 / 流星 / 光粒）：随底图淡入
        long nowMs = SystemClock.uptimeMillis();
        if (wv > 0.995f) {
            drawFx(canvas, ts, nowMs);
        } else {
            canvas.saveLayerAlpha(0f, 0f, Wd, Hd, pa);
            drawFx(canvas, ts, nowMs);
            canvas.restore();
        }

        // 星轨弧线：1.78–2.56s 自拱顶向两侧描出
        drawTrackP(canvas, easeOut(clamp((t - 1.78f) / 0.78f, 0f, 1f)));

        // 六个星点图标：1.95s 起依次 55ms 间隔，各 240ms 回弹落位（0.72→1.0 ease-out-back）
        int m = pageItemCount();
        for (int slot = 0; slot < m; slot++) {
            Entry e = slotEntry(slot);
            if (e == null) continue;
            float ti = 1.95f + 0.055f * slot;
            float raw = clamp((t - ti) / 0.24f, 0f, 1f);
            if (raw <= 0f) continue;
            float iconA = easeOut(clamp(raw * 1.5f, 0f, 1f));
            float sc = 0.72f + 0.28f * eoback(raw, 1.15f);
            float lblA = easeOut(clamp((t - (ti + 0.06f)) / 0.17f, 0f, 1f));
            introNodeDy = (1f - easeOut(raw)) * 21.3f * S;
            introLabelMul = lblA;
            introLabelDy = (1f - lblA) * 8f * S;
            boolean sel = (slot == m - 1);
            drawNode(canvas, e, slotX(slot), slotY(slot), sel, iconA, sc, ts);
        }
        introNodeDy = 0f; introLabelMul = 1f; introLabelDy = 0f;

        // 顶栏 2.10–2.42s（下滑 8px→0 + 淡入）
        float aTop = easeOut(clamp((t - 2.10f) / 0.32f, 0f, 1f));
        if (aTop > 0.003f) {
            float dy = -(1f - easeOut(aTop)) * 10.7f * S;
            canvas.save();
            canvas.translate(0f, dy);
            canvas.saveLayerAlpha(0f, topCy - 120f, Wd, topCy + 120f, Math.round(255f * aTop));
            drawTopbar(canvas);
            canvas.restore();
            canvas.restore();
        }
        // 右侧字母轨 2.18s 起逐字母淡入
        if (!searchMode) drawRailIntro(canvas, t - 2.18f);
        // 主标题 2.20–2.52s / 页码 2.26–2.56s / 翻页 ‹ ›
        drawTitleIntro(canvas, t);
        // 底部分类 2.12 + k·28ms，各 300ms（上浮 10px→0 + 淡入）
        drawTabsIntro(canvas, t);

        canvas.restore();
    }

    private void drawRailIntro(Canvas canvas, float railT) {
        if (activeCategory != CAT_ALL || groups.isEmpty()) return;
        int n = RAIL_BASE.length();
        for (int i = 0; i < n; i++) {
            float a = easeOut(clamp((railT - i * 0.0045f) / 0.22f, 0f, 1f));
            if (a <= 0.003f) continue;
            char letter = RAIL_BASE.charAt(i);
            int gi = groupOfLetter(letter);
            float cy = railTop + railStep * i;
            boolean active = gi >= 0 && gi == letterIdx;
            String ls = String.valueOf(letter);
            textPaint.setTextAlign(Paint.Align.CENTER);
            if (active) {
                textPaint.setTypeface(sansMed);
                textPaint.setTextSize(31f * tsf);
                textPaint.setColor(withAlpha(0xFFFFFFFF, Math.round(255f * a)));
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(withAlpha(0xFFFFFFFF, Math.round(255f * a)));
                float dashR = railCx - (land ? 38f : 34f * tsf), dashL = railCx - (land ? 70f : 60f * tsf);
                canvas.drawRoundRect(dashL, cy - 1.6f * tsf, dashR, cy + 1.6f * tsf, 1.6f * tsf, 1.6f * tsf, paint);
            } else {
                textPaint.setTypeface(sans);
                textPaint.setTextSize(27f * tsf);
                textPaint.setColor(gi >= 0 ? withAlpha(0xFFCADAF8, Math.round(175f * a))
                        : withAlpha(0xFF8AA2D8, Math.round(70f * a)));
            }
            Paint.FontMetrics fm = textPaint.getFontMetrics();
            if (land) textPaint.setShadowLayer(7f, 0f, 2f, withAlpha(0x050A1E, Math.round(200f * a)));
            canvas.drawText(ls, railCx, cy - (fm.ascent + fm.descent) / 2f, textPaint);
            if (land) textPaint.clearShadowLayer();
        }
    }

    private void drawTitleIntro(Canvas canvas, float t) {
        List<Entry> list = activeList();
        if (list.isEmpty()) return;
        Entry sel = list.get(getPage() * PAGE);
        if (sel == null || sel.app == null) return;
        String name = sel.app.label == null ? "" : sel.app.label;
        float cx = land ? 1280f : 800f;
        float ts = titleSize;
        float maxW = land ? 1400f : 1180f;
        float S = nodeR / 74f;
        // 主标题 2.20–2.52s（上浮 14px→0）
        float aT = easeOut(clamp((t - 2.20f) / 0.32f, 0f, 1f));
        float dyT = (1f - easeOut(aT)) * 18.7f * S;
        if (aT > 0.003f) {
            textPaint.setTypeface(serifBold);
            textPaint.setTextAlign(Paint.Align.CENTER);
            textPaint.setColor(withAlpha(0xFFFFFFFF, Math.round(255f * aT)));
            textPaint.setLetterSpacing(0.04f);
            while (ts > 34f) {
                textPaint.setTextSize(ts);
                if (textPaint.measureText(name) <= maxW) break;
                ts -= 4f;
            }
            textPaint.setShadowLayer(14f, 0f, 4f, withAlpha(0xD004091C, Math.round(220f * aT)));
            canvas.drawText(name, cx, titleY + dyT, textPaint);
            textPaint.clearShadowLayer();
            textPaint.setLetterSpacing(0f);
        }
        // 序号 2.26–2.56s（上浮 12px→0）
        float aP = easeOut(clamp((t - 2.26f) / 0.30f, 0f, 1f));
        if (aP > 0.003f) {
            float dy = (1f - easeOut(aP)) * 16f * S;
            int total = list.size();
            int rank = getPage() * PAGE + 1;
            String sub = String.format(Locale.ROOT, "%02d / %02d", rank, total);
            textPaint.setTypeface(sans);
            textPaint.setTextSize(land ? 26f : 30f * tsf);
            textPaint.setColor(withAlpha(0xB8C6E6, Math.round(200f * aP)));
            textPaint.setLetterSpacing(0.28f);
            canvas.drawText(sub, cx + 4.5f, subY + dy, textPaint);
            textPaint.setLetterSpacing(0f);
        }
        // 翻页 ‹ ›：跟主标题一起淡入
        if (aT > 0.003f && pageCount() > 1) {
            boolean canPrev = getPage() > 0, canNext = getPage() < pageCount() - 1;
            float cy2 = titleY - ts * 0.32f + dyT;
            drawChevron(canvas, cx - (land ? 740f : 620f), cy2, (land ? 26f : 30f) * tsf, -1,
                    withAlpha(0xDCE8FF, Math.round((canPrev ? 0xCC : 0x33) * aT)));
            drawChevron(canvas, cx + (land ? 740f : 620f), cy2, (land ? 26f : 30f) * tsf, 1,
                    withAlpha(0xDCE8FF, Math.round((canNext ? 0xCC : 0x33) * aT)));
        }
    }

    private void drawTabsIntro(Canvas canvas, float t) {
        int cx0 = land ? 1280 : 800;
        float gap = land ? 230f : (phone ? 202f : 186f);
        float size = 44f * tsf;
        float S = nodeR / 74f;
        for (int i = 0; i < 5; i++) {
            float a = easeOut(clamp((t - (2.12f + 0.028f * i)) / 0.30f, 0f, 1f));
            if (a <= 0.003f) continue;
            float dy = (1f - easeOut(a)) * 13.3f * S;
            boolean active = !searchMode && activeCategory == i;
            float cx = cx0 + (i - 2) * gap;
            textPaint.setTypeface(active ? serifBold : serif);
            textPaint.setTextSize(active ? size * 1.06f : size);
            textPaint.setTextAlign(Paint.Align.CENTER);
            textPaint.setColor(active ? withAlpha(0xFFFFFFFF, Math.round(255f * a))
                    : withAlpha(0xFFA6BADF, Math.round(190f * a)));
            textPaint.setLetterSpacing(0.05f);
            if (active) textPaint.setShadowLayer(10f, 0f, 2f, withAlpha(0x04091C, Math.round(0xB0 * a)));
            canvas.drawText(CAT_NAMES[i], cx, tabsY + dy, textPaint);
            textPaint.clearShadowLayer();
            if (active) {
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(withAlpha(0xFFFFFFFF, Math.round(255f * a)));
                float hw = 26f * tsf;
                canvas.drawRoundRect(cx - hw, tabsY + dy + 16f * tsf, cx + hw, tabsY + dy + 22f * tsf, 3f, 3f, paint);
            }
        }
        textPaint.setLetterSpacing(0f);
    }

    // ===== 小图标 =====
    private void drawCrescent(Canvas canvas, float cx, float cy, float r, int color) {
        tmpPath.reset();
        tmpPath.addCircle(cx, cy, r, Path.Direction.CW);
        tmpPath2.reset();
        tmpPath2.addCircle(cx + r * 0.52f, cy - r * 0.22f, r * 0.88f, Path.Direction.CW);
        tmpPath.op(tmpPath2, Path.Op.DIFFERENCE);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(color);
        canvas.drawPath(tmpPath, paint);
    }

    private void drawSearchIcon(Canvas canvas, float cx, float cy, float r, int color) {
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(Math.max(2.4f, r * 0.16f));
        stroke.setStrokeCap(Paint.Cap.ROUND);
        stroke.setColor(color);
        canvas.drawCircle(cx - r * 0.14f, cy - r * 0.14f, r * 0.62f, stroke);
        canvas.drawLine(cx + r * 0.32f, cy + r * 0.32f, cx + r * 0.86f, cy + r * 0.86f, stroke);
    }

    private void drawClearIcon(Canvas canvas, float cx, float cy, float r) {
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(Math.max(2.4f, r * 0.18f));
        stroke.setStrokeCap(Paint.Cap.ROUND);
        stroke.setColor(0xCCDCE8FF);
        canvas.drawCircle(cx, cy, r, stroke);
        float d = r * 0.36f;
        canvas.drawLine(cx - d, cy - d, cx + d, cy + d, stroke);
        canvas.drawLine(cx + d, cy - d, cx - d, cy + d, stroke);
    }

    private void drawSunIcon(Canvas canvas, float cx, float cy, float r, int color) {
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(Math.max(2.4f, r * 0.15f));
        stroke.setStrokeCap(Paint.Cap.ROUND);
        stroke.setColor(color);
        canvas.drawCircle(cx, cy, r * 0.46f, stroke);
        for (int i = 0; i < 8; i++) {
            double a = Math.toRadians(i * 45);
            float c = (float) Math.cos(a), s = (float) Math.sin(a);
            canvas.drawLine(cx + c * r * 0.72f, cy + s * r * 0.72f,
                    cx + c * r * 1.06f, cy + s * r * 1.06f, stroke);
        }
    }

    // ===== 文本工具 =====
    private void drawTracked(Canvas canvas, String s, float x, float baseY, Paint p, float tr, int shadowColor) {
        float cur = x;
        if (shadowColor != 0) p.setShadowLayer(6f, 0f, 2f, shadowColor);
        for (int i = 0; i < s.length(); ) {
            int cp = s.codePointAt(i), cc = Character.charCount(cp);
            canvas.drawText(s, i, i + cc, cur, baseY, p);
            cur += p.measureText(s, i, i + cc) + tr;
            i += cc;
        }
        p.clearShadowLayer();
    }

    private static int withAlpha(int color, int alpha) {
        alpha = Math.max(0, Math.min(255, alpha));
        return (color & 0x00FFFFFF) | (alpha << 24);
    }

    private static float clamp(float v, float lo, float hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    private static float clamp01(float v) {
        return v < 0f ? 0f : (v > 1f ? 1f : v);
    }

    private static float easeOut(float x) {
        float u = 1f - clamp(x, 0f, 1f);
        return 1f - u * u * u;
    }

    // ===================== 触摸 =====================
    @Override public boolean onTouchEvent(MotionEvent ev) {
        if (introMode) return true;   // 切页过渡进行中：不响应触摸
        int action = ev.getActionMasked();
        float xd = ev.getX() / k;
        float yd = ev.getY() / k;
        float slopD = touchSlop / k;
        switch (action) {
            case MotionEvent.ACTION_DOWN: {
                resetTouch();
                moved = false;
                longPressed = false;
                downX = ev.getX();
                downY = ev.getY();
                downXD = xd;
                downYD = yd;
                downTarget = hitTest(xd, yd);
                if (downTarget == T_CAT) {
                    downCat = hitCategory(xd, yd);
                    pressedTarget = T_CAT;
                } else if (downTarget == T_NODE) {
                    downSlot = hitSlot(xd, yd);
                    downEntry = slotEntry(downSlot);
                    pressedSlot = downSlot;
                    pressedTarget = T_NODE;
                    // 从星点图标上起手往下滑也算「下滑返回」（与桌面在图标上起手上滑进页对称）；没滑够就松手仍是点开
                    swipeStage = true;
                    if (downEntry != null) postDelayed(longPressRun, ViewConfiguration.getLongPressTimeout() + 36L);
                } else if (downTarget == T_RAIL) {
                    railDragging = true;
                    jumpRailAt(yd);
                    pressedTarget = T_NONE;
                } else if (downTarget == T_NONE) {
                    swipeStage = yd > topCy + 90f && yd < tabsY - 80f;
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
                if (!moved && (Math.abs(ev.getX() - downX) > touchSlop || Math.abs(ev.getY() - downY) > touchSlop)) {
                    moved = true;
                    removeCallbacks(longPressRun);
                    pressedTarget = T_NONE;
                    pressedSlot = -1;
                    invalidate();
                }
                // 空月之歌：全部应用页「下滑返回月落桌面」（与桌面底注「上滑 · 全部应用」成对上滑进、下滑退）。
                // 只在空白区起手（swipeStage：非顶栏/节点/分类/字母轨/翻页钮）且以下滑为主方向时触发，触发即消费，一次性。
                if (moved && swipeStage && !downSwiped) {
                    float uy = ev.getY() - downY, ux = Math.abs(ev.getX() - downX);
                    if (uy > 56f * density && uy > ux * 1.25f) {
                        downSwiped = true;
                        removeCallbacks(longPressRun);
                        resetTouch();
                        invalidate();
                        host.onBack();
                        return true;
                    }
                }
                return true;
            }
            case MotionEvent.ACTION_UP: {
                removeCallbacks(longPressRun);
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
                        } else if (downTarget == T_NODE) {
                            int s2 = hitSlot(xd, yd);
                            if (s2 == downSlot) fireTarget(T_NODE, downSlot, downEntry);
                        } else {
                            fireTarget(downTarget, downSlot, downEntry);
                        }
                    }
                } else if (swipeStage) {
                    // 翻页交给标题两侧 ‹ ›；下滑返回月落桌面已在 ACTION_MOVE 里即时触发（此处不重复处理）
                }
                resetTouch();
                invalidate();
                return true;
            }
            case MotionEvent.ACTION_CANCEL: {
                removeCallbacks(longPressRun);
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
        downSlot = -1;
        pressedSlot = -1;
        downCat = -1;
        downEntry = null;
        railDragging = false;
        swipeStage = false;
        downSwiped = false;
    }

    private void fireTarget(int target, int slot, Entry entry) {
        if (host.hapticEnabled()) {
            try { performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); } catch (Throwable ignored) { Logs.once("MoonTrackView.java:2264", ignored); }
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
                    if (downCat == CAT_ALL) { letterPage = 0; updateActiveLetter(); }
                    else catPage = 0;
                    restartAnim();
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
            case T_NODE:
                launchEntry(entry);
                break;
            default:
                break;
        }
    }

    private int hitTest(float x, float y) {
        // 顶栏
        if (y >= topCy - 84f && y <= topCy + 84f) {
            if (x >= 30f && x <= (land ? 480f : 420f)) return T_HOME;
            if (searchMode && query != null && !query.isEmpty()) {
                float clx = land ? 2286f : 1392f;
                if (dist(x, y, clx, topCy) <= (land ? 78f : 64f)) return T_CLEAR;
            }
            if (!searchMode && dist(x, y, searchCx, topCy) <= (land ? 74f : 62f)) return T_SEARCH;
            if (dist(x, y, setCx, topCy) <= (land ? 74f : 62f)) return T_SETTINGS;
        }
        // 底部分类
        int cat = hitCategory(x, y);
        if (cat >= 0) return T_CAT;
        // 标题两侧翻页
        if (pageCount() > 1) {
            float cx = land ? 1280f : 800f;
            float off = land ? 740f : 620f;
            float cy2 = titleY - titleSize * 0.32f;
            if (Math.abs(y - cy2) <= (land ? 88f : 96f)) {
                if (Math.abs(x - (cx - off)) <= (land ? 76f : 78f)) return T_PREV;
                if (Math.abs(x - (cx + off)) <= (land ? 76f : 78f)) return T_NEXT;
            }
        }
        // 星点
        if (hitSlot(x, y) >= 0) return T_NODE;
        // 字母轨
        if (!searchMode && activeCategory == CAT_ALL && !groups.isEmpty()) {
            if (x >= railCx - (phone ? 96f : 64f) && x <= (land ? 2560f : 1600f)
                    && y >= railTop - 26f && y <= railBottom + 26f) return T_RAIL;
        }
        return T_NONE;
    }

    private int hitSlot(float x, float y) {
        int m = pageItemCount();
        if (m <= 0) return -1;
        float hitR = nodeR + 26f;
        for (int slot = 0; slot < m; slot++) {
            float sx = slotX(slot), sy = slotY(slot);
            if (dist(x, y, sx, sy) <= hitR) return slot;
            // 标签区域也属于该节点
            if (Math.abs(x - sx) <= nodeR + 20f && y > sy + nodeR * 0.4f && y <= sy + nodeR + 84f * tsf) return slot;
        }
        return -1;
    }

    private int hitCategory(float x, float y) {
        if (Math.abs(y - (tabsY - 14f * tsf)) > 76f * tsf) return -1;
        int cx0 = land ? 1280 : 800;
        float gap = land ? 230f : (phone ? 202f : 186f);
        for (int i = 0; i < 5; i++) {
            float cx = cx0 + (i - 2) * gap;
            if (Math.abs(x - cx) <= gap * 0.48f) return i;
        }
        return -1;
    }

    private static float dist(float x1, float y1, float x2, float y2) {
        float dx = x1 - x2, dy = y1 - y2;
        return (float) Math.sqrt(dx * dx + dy * dy);
    }
}