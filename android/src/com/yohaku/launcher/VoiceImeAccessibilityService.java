package com.yohaku.launcher;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.accessibilityservice.GestureDescription;
import android.content.Context;
import android.graphics.Path;
import android.graphics.Rect;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.WindowMetrics;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import android.view.inputmethod.InputMethodInfo;import android.view.inputmethod.InputMethodManager;

import java.util.List;
import java.util.Locale;

/**
 * 只做一件事：余白面板点麦克风后，替用户点一下“当前输入法键盘上的语音输入按钮”。
 *
 * 为什么需要无障碍：Android 没有公开 API 能让第三方 App 直接启动输入法的语音输入，
 * 输入法的麦克风按钮只存在于输入法自己的窗口里。这里通过无障碍读取输入法窗口节点，
 * 找到“语音输入 / 麦克风 / voice”按钮并点击，录音和识别仍然完全由输入法完成。
 */
public class VoiceImeAccessibilityService extends AccessibilityService {
    private static final String TAG = "YohakuVoiceIme";
    private static final long REQUEST_WINDOW_MS = 4200L;
    private static final long RETRY_MS = 140L;

    private static volatile VoiceImeAccessibilityService instance;
    private static volatile String lastAppPkg = "";   // 最近一次窗口切换到的第三方应用包名（判断当前是不是微信/QQ 等聊天软件）

    private final Handler main = new Handler(Looper.getMainLooper());
    private long requestAt = 0L;
    private int dumpBudget = 0;
    private boolean clicking = false;
    private boolean gestureTried = false;

    private final Runnable retry = new Runnable() {
        @Override public void run() {
            if (requestAt <= 0L) return;
            if (SystemClock.uptimeMillis() - requestAt > REQUEST_WINDOW_MS) {
                requestAt = 0L;
                Log.d(TAG, "mic click timeout");
                return;
            }
            clickMicOnce();
            if (requestAt > 0L) main.postDelayed(this, RETRY_MS);
        }
    };

    public static boolean isConnected() {
        return instance != null;
    }

    /** 由面板调用：在接下来几秒内，等键盘窗口出现后点它的语音按钮。 */
    public static boolean requestMicClick() {
        VoiceImeAccessibilityService s = instance;
        if (s == null) return false;
        s.requestAt = SystemClock.uptimeMillis();
        s.dumpBudget = 2;
        s.gestureTried = false;
        s.main.removeCallbacks(s.retry);
        s.main.post(s.retry);
        Log.d(TAG, "mic click requested");
        return true;
    }

    /**
     * 余白投送小窗长按拖到聊天输入框松手时调用：在 (x,y) 找到可编辑输入框，
     * 先聚焦再执行系统的 ACTION_PASTE（剪贴板里已经是图片 content://）。
     * 微信聊天输入框收到粘贴后会弹出「发送到当前聊天」大图预览，用户点发送即可。
     */
    public static boolean pasteClipboardAt(int x, int y) {
        VoiceImeAccessibilityService s = instance;
        if (s == null) return false;
        return s.doPasteAt(x, y);
    }

    /** 余白投送：在屏幕 (x,y) 轻点一下，把聊天输入框从语音态切到键盘编辑态并聚焦（通用，不依赖节点树）。 */
    public static boolean tapAt(int x, int y) {
        VoiceImeAccessibilityService s = instance;
        if (s == null) return false;
        return s.doQuickTap(x, y);
    }

    /**
     * 余白投送：判断 (x,y) 是否真的落在「能接收图片的输入框」上，供拖入时切换系统原生拖放。
     *   1) 通用 App：无障碍节点树在坐标处能找到可编辑 EditText → 直接算命中；
     *   2) 微信 / QQ / TIM 等聊天软件：节点树不暴露，按输入框的真实几何位置判断：
     *        · 键盘弹起时：输入框紧贴键盘顶边，只认键盘顶边上方 64dp 内一条窄带（不含键盘本身）；
     *        · 键盘收起时：只认应用窗口底部（扣掉系统导航栏后）上方 60dp 内的输入条那一小块，
     *          不再用「底部 16% 整片区域」——聊天记录最下面一大截不算输入框，随便拖到那里不会误发。
     * 0.3.211 收紧：旧版底部 16% 会在输入框上方约 100~250px 的聊天记录区就触发系统拖放；
     * 微信收到系统拖放后整页都会接收，于是「没拖到输入框也直接发出去」。
     */
    public static boolean isPasteDropTarget(int x, int y, int screenH) {
        VoiceImeAccessibilityService s = instance;
        if (s == null) return false;
        try {
            if (s.findEditableAtPoint(x, y, false) != null) return true;
            String pkg = s.activeAppPackage();
            if (!isChatPackage(pkg)) return false;
            float density = s.getResources().getDisplayMetrics().density;
            int h = screenH > 0 ? screenH : s.getResources().getDisplayMetrics().heightPixels;
            int displayW = s.getResources().getDisplayMetrics().widthPixels;
            List<AccessibilityWindowInfo> ws = s.getWindows();
            int imeTop = -1;
            int appBottom = h;
            if (ws != null) {
                for (AccessibilityWindowInfo w : ws) {
                    if (w == null) continue;
                    Rect wb = new Rect();
                    try { w.getBoundsInScreen(wb); } catch (Throwable ignored) { continue; }
                    if (w.getType() == AccessibilityWindowInfo.TYPE_INPUT_METHOD) {
                        // 只认停靠在屏幕底部、接近满宽的键盘；悬浮小键盘不算，避免误把键盘上方当输入框
                        if (wb.height() > 0 && wb.top > 0 && wb.width() >= displayW * 0.6f) imeTop = wb.top;
                        continue;
                    }
                    if (w.getType() == AccessibilityWindowInfo.TYPE_APPLICATION && wb.height() > 0) {
                        boolean mine = false;
                        try {
                            AccessibilityNodeInfo root = w.getRoot();
                            CharSequence rp = root == null ? null : root.getPackageName();
                            if (rp != null && pkg.equals(rp.toString())) mine = true;
                        } catch (Throwable ignored) { Logs.once("VoiceImeAccessibilityService.java:dropwin", ignored); }
                        if (mine || w.isActive()) appBottom = Math.min(appBottom, wb.bottom);
                    }
                }
            }
            if (imeTop > 0) {
                // 键盘弹起：输入框就是紧挨键盘顶边的一条（约 40~50dp 高），上方聊天记录不算
                if (x < Math.round(density * 24f) || x > displayW - Math.round(density * 40f)) return false;
                int top = imeTop - Math.round(density * 52f);
                int bottom = imeTop + Math.round(density * 2f);
                return y >= top && y <= bottom;
            }
            int navBottom = s.navBarBottomInset();
            int contentBottom = Math.max(appBottom - navBottom, Math.round(h * 0.5f));
            // 0.3.211：只认紧贴应用底边的 48dp 输入条（含文字框和发送区），再往上的聊天记录哪怕只差几十像素也不算
            if (x < Math.round(density * 32f) || x > displayW - Math.round(density * 64f)) return false;
            int top = contentBottom - Math.round(density * 48f);
            int bottom = contentBottom + Math.round(density * 2f);
            return y >= top && y <= bottom;
        } catch (Throwable t) {
            Logs.once("VoiceImeAccessibilityService.java:droptarget", t);
            return false;
        }
    }

    /** 系统导航栏底边高度（px）；拿不到时返回 0（用屏幕/窗口底边兜底）。 */
    private int navBarBottomInset() {
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                WindowManager wm = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
                if (wm != null) {
                    WindowMetrics mx = wm.getMaximumWindowMetrics();
                    WindowInsets ins = mx.getWindowInsets();
                    return Math.max(0, ins.getInsets(WindowInsets.Type.navigationBars()).bottom);
                }
            }
        } catch (Throwable ignored) { Logs.once("VoiceImeAccessibilityService.java:navbar", ignored); }
        return 0;
    }

    public static String foregroundPackage() {
        VoiceImeAccessibilityService s = instance;
        if (s == null) return "";
        return s.activeAppPackage();
    }

    // ===== 余白投送 0.3.201：自动点掉 Android 13+ 系统剪贴板预览浮窗（SystemUI ClipboardOverlay） =====
    // Android 15/16 的 SystemUI 对普通 App 写剪贴板一律弹 ClipboardOverlay（EXTRA_IS_SENSITIVE 只会把预览图藏起来，
    // 浮窗本身仍在，且会挡住注入点击/盖住微信自己的发送预览）。这里通过无障碍在浮窗出现后点它自带的关闭按钮
    // （dismiss_button，只做退出动画，不清空剪贴板）；找不到该窗口（其它 ROM 没有这个浮窗）时静默跳过。
    private AccessibilityNodeInfo findClipboardUiNode(AccessibilityNodeInfo n, int depth) {
        if (n == null || depth > 24) return null;
        String id = safe(n.getViewIdResourceName());
        String low = id.toLowerCase(Locale.ROOT);
        if ((low.contains("clipboard") && (low.contains("_ui") || low.contains("overlay")
                || low.contains("preview") || low.contains("container") || low.contains("panel")
                || low.contains("root"))) || low.endsWith(":id/clipboard_ui")) return n;
        int count = 0;
        try { count = n.getChildCount(); } catch (Throwable ignored) { Logs.once("VoiceImeAccessibilityService.java:clipkids", ignored); }
        for (int i = 0; i < count; i++) {
            AccessibilityNodeInfo child = null;
            try { child = n.getChild(i); } catch (Throwable ignored) { Logs.once("VoiceImeAccessibilityService.java:clipchild", ignored); }
            if (child == null) continue;
            AccessibilityNodeInfo found = findClipboardUiNode(child, depth + 1);
            if (found != null) return found;
        }
        return null;
    }

    private AccessibilityNodeInfo findSystemClipboardContainer() {
        try {
            List<AccessibilityWindowInfo> ws = getWindows();
            if (ws == null) return null;
            for (AccessibilityWindowInfo w : ws) {
                if (w == null || w.getType() == AccessibilityWindowInfo.TYPE_INPUT_METHOD) continue;
                AccessibilityNodeInfo root = null;
                try { root = w.getRoot(); } catch (Throwable ignored) { Logs.once("VoiceImeAccessibilityService.java:cliproot", ignored); }
                if (root == null) continue;
                CharSequence pkg = root.getPackageName();
                if (pkg == null || !"com.android.systemui".contentEquals(pkg)) continue;
                AccessibilityNodeInfo found = findClipboardUiNode(root, 0);
                if (found != null) return found;
            }
        } catch (Throwable ignored) { Logs.once("VoiceImeAccessibilityService.java:clipwin", ignored); }
        return null;
    }

    public static boolean isClipboardOverlayShowing() {
        VoiceImeAccessibilityService s = instance;
        if (s == null) return false;
        return s.findSystemClipboardContainer() != null;
    }

    /** 找到系统剪贴板浮窗并点它自带的关闭按钮；点成功返回 true（剪贴板内容保留）。 */
    public static boolean dismissClipboardOverlayOnce() {
        VoiceImeAccessibilityService s = instance;
        if (s == null) return false;
        try {
            AccessibilityNodeInfo container = s.findSystemClipboardContainer();
            if (container == null) return false;
            AccessibilityNodeInfo btn = s.findClipboardDismissButton(container, 0);
            if (btn == null) return false;
            boolean ok = btn.performAction(AccessibilityNodeInfo.ACTION_CLICK);
            Logs.d(TAG, "clipboard overlay dismiss click ok=" + ok
                    + " id=" + safe(btn.getViewIdResourceName()) + " bounds=" + boundsOf(btn));
            return ok;
        } catch (Throwable t) {
            Logs.once("VoiceImeAccessibilityService.java:clipdismiss", t);
            return false;
        }
    }

    private AccessibilityNodeInfo findClipboardDismissButton(AccessibilityNodeInfo n, int depth) {
        if (n == null || depth > 16) return null;
        String id = safe(n.getViewIdResourceName());
        String low = id.toLowerCase(Locale.ROOT);
        if ((low.contains("dismiss") || low.contains("ignore")) && n.isClickable()) return n;
        String desc = safe(n.getContentDescription()).toLowerCase(Locale.ROOT);
        if (n.isClickable() && (desc.contains("忽略") || desc.contains("dismiss") || desc.contains("ignore"))) return n;
        int count = 0;
        try { count = n.getChildCount(); } catch (Throwable ignored) { Logs.once("VoiceImeAccessibilityService.java:clbtdkids", ignored); }
        for (int i = 0; i < count; i++) {
            AccessibilityNodeInfo child = null;
            try { child = n.getChild(i); } catch (Throwable ignored) { Logs.once("VoiceImeAccessibilityService.java:clbtdchild", ignored); }
            if (child == null) continue;
            AccessibilityNodeInfo found = findClipboardDismissButton(child, depth + 1);
            if (found != null) return found;
        }
        return null;
    }

    private String activeAppPackage() {
        try {
            List<AccessibilityWindowInfo> ws = getWindows();
            if (ws != null) {
                for (AccessibilityWindowInfo w : ws) {
                    if (w == null || w.getType() == AccessibilityWindowInfo.TYPE_INPUT_METHOD) continue;
                    CharSequence p = null;
                    try { if (w.isActive() && w.getRoot() != null) p = w.getRoot().getPackageName(); }
                    catch (Throwable ignored) { Logs.once("VoiceImeAccessibilityService.java:actpkg", ignored); }
                    if (p != null) {
                        String ps = p.toString();
                        if (!getPackageName().equals(ps) && !isImePackage(ps)) return ps;
                    }
                }
            }
        } catch (Throwable ignored) { Logs.once("VoiceImeAccessibilityService.java:actwin", ignored); }
        return lastAppPkg == null ? "" : lastAppPkg;
    }

    private static boolean isChatPackage(String pkg) {
        if (pkg == null) return false;
        String p = pkg.toLowerCase(Locale.ROOT);
        return p.equals("com.tencent.mm")          // 微信
                || p.equals("com.tencent.mobileqq") // QQ
                || p.equals("com.tencent.qqlite")   // QQ 轻聊版
                || p.equals("com.tencent.tim")      // TIM
                || p.equals("com.tencent.wework")   // 企业微信
                || p.equals("org.telegram.messenger")
                || p.equals("org.telegram.plus")
                || p.equals("com.whatsapp")
                || p.equals("com.whatsapp.w4b");
    }

    private boolean doQuickTap(int x, int y) {
        try {
            Path p = new Path();
            p.moveTo(x, y);
            GestureDescription.StrokeDescription st =
                    new GestureDescription.StrokeDescription(p, 0L, 55L);
            GestureDescription g = new GestureDescription.Builder().addStroke(st).build();
            boolean ok = dispatchGesture(g, new GestureResultCallback() {
                @Override public void onCompleted(GestureDescription gd) { Log.d(TAG, "tapAt completed"); }
                @Override public void onCancelled(GestureDescription gd) { Log.d(TAG, "tapAt cancelled"); }
            }, null);
            Log.d(TAG, "tapAt " + x + "," + y + " accepted=" + ok);
            return ok;
        } catch (Throwable t) {
            Log.w(TAG, "tapAt failed", t);
            return false;
        }
    }

    /** 供调试：把 (x,y) 处最上层应用窗口的无障碍树打到日志里。 */
    private void dumpWindowsAt(int x, int y) {
        try {
            List<AccessibilityWindowInfo> ws = getWindows();
            if (ws == null) { Log.d(TAG, "paste dump: windows=null"); return; }
            Log.d(TAG, "paste dump at " + x + "," + y + " windows=" + ws.size());
            for (AccessibilityWindowInfo w : ws) {
                if (w == null || w.getType() == AccessibilityWindowInfo.TYPE_INPUT_METHOD) continue;
                Rect wb = new Rect();
                w.getBoundsInScreen(wb);
                if (x < wb.left - 4 || x > wb.right + 4 || y < wb.top - 4 || y > wb.bottom + 4) continue;
                AccessibilityNodeInfo root = w.getRoot();
                Log.d(TAG, "win type=" + w.getType() + " bounds=" + wb.toShortString()
                        + " rootPkg=" + safe(root == null ? null : root.getPackageName())
                        + " rootClass=" + safe(root == null ? null : root.getClassName()));
                if (root != null) dumpTree(root, 0);
            }
        } catch (Throwable t) {
            Log.w(TAG, "paste dump failed", t);
        }
    }

    private boolean doPasteAt(int x, int y) {
        try {
            AccessibilityNodeInfo target = findEditableAtPoint(x, y, true);
            if (target == null) {
                Log.d(TAG, "paste NO editable at " + x + "," + y);
                dumpWindowsAt(x, y);
                return false;
            }
            Log.d(TAG, "paste target class=" + safe(target.getClassName())
                    + " pkg=" + safe(target.getPackageName())
                    + " editable=" + target.isEditable()
                    + " focusable=" + target.isFocusable()
                    + " bounds=" + boundsOf(target));
            boolean focused = target.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
            boolean ok = target.performAction(AccessibilityNodeInfo.ACTION_PASTE);
            Log.d(TAG, "paste action focus=" + focused + " paste=" + ok);
            return ok;
        } catch (Throwable t) {
            Log.w(TAG, "paste failed", t);
            return false;
        }
    }

    private AccessibilityNodeInfo findEditableAtPoint(int x, int y, boolean verbose) {
        List<AccessibilityWindowInfo> ws = getWindows();
        if (ws == null) return null;
        float density = getResources().getDisplayMetrics().density;
        int tolX = Math.round(density * 14f);
        int tolY = Math.round(density * 26f);
        for (AccessibilityWindowInfo w : ws) {
            if (w == null || w.getType() == AccessibilityWindowInfo.TYPE_INPUT_METHOD) continue;
            Rect wb = new Rect();
            w.getBoundsInScreen(wb);
            if (x < wb.left - tolX || x > wb.right + tolX || y < wb.top - tolY || y > wb.bottom + tolY) continue;
            AccessibilityNodeInfo root = w.getRoot();
            if (root == null) continue;
            CharSequence pkg = root.getPackageName();
            if (pkg != null && getPackageName().contentEquals(pkg)) continue;
            AccessibilityNodeInfo found = findEditableNode(root, x, y, tolX, tolY, 0);
            if (found != null) return found;
            if (verbose) Log.d(TAG, "window pkg=" + safe(pkg) + " bounds=" + wb.toShortString() + " no editable at point");
        }
        return null;
    }

    private AccessibilityNodeInfo findEditableNode(AccessibilityNodeInfo n, int x, int y,
                                                    int tolX, int tolY, int depth) {
        if (n == null || depth > 48) return null;
        Rect r = new Rect();
        n.getBoundsInScreen(r);
        boolean near = x >= r.left - tolX && x <= r.right + tolX
                && y >= r.top - tolY && y <= r.bottom + tolY;
        if (!near) return null;
        CharSequence cn = n.getClassName();
        String cls = cn == null ? "" : cn.toString();
        boolean isEdit = n.isEditable() || cls.contains("EditText");
        if (isEdit && n.isVisibleToUser() && n.isEnabled()) return n;
        int count = 0;
        try { count = n.getChildCount(); } catch (Throwable ignored) { Logs.once("VoiceImeAccessibilityService.java:editkids", ignored); }
        for (int i = 0; i < count; i++) {
            AccessibilityNodeInfo child = null;
            try { child = n.getChild(i); } catch (Throwable ignored) { Logs.once("VoiceImeAccessibilityService.java:editchild", ignored); }
            if (child == null) continue;
            AccessibilityNodeInfo found = findEditableNode(child, x, y, tolX, tolY, depth + 1);
            if (found != null) return found;
        }
        return null;
    }

    @Override protected void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
        Log.d(TAG, "accessibility connected");
        try {
            AccessibilityServiceInfo info = getServiceInfo();
            if (info != null) {
                info.flags |= AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
                        | AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
                        | AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS;
                setServiceInfo(info);
            }
        } catch (Throwable t) {
            Log.w(TAG, "service info update failed", t);
        }
    }

    @Override public void onDestroy() {
        if (instance == this) instance = null;
        main.removeCallbacksAndMessages(null);
        Log.d(TAG, "accessibility destroyed");
        super.onDestroy();
    }

    @Override public void onInterrupt() { }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null) return;
        // 始终记录前台应用切换（用于投送拖到微信/QQ 输入框时的目标判断），不能只在语音点麦时才处理
        try {
            if (event.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
                CharSequence p = event.getPackageName();
                if (p != null) {
                    String ps = p.toString();
                    if (!getPackageName().equals(ps) && !isImePackage(ps)
                            && !"com.android.systemui".equals(ps)) lastAppPkg = ps;
                }
            }
        } catch (Throwable ignored) { Logs.once("VoiceImeAccessibilityService.java:trackpkg", ignored); }
        if (requestAt <= 0L) return;
        if (SystemClock.uptimeMillis() - requestAt > REQUEST_WINDOW_MS) {
            requestAt = 0L;
            return;
        }
        CharSequence pkg = event.getPackageName();
        if (pkg == null || !isImePackage(pkg.toString())) return;
        clickMicOnce();
    }

    private boolean isImePackage(String pkg) {
        try {
            InputMethodManager imm = (InputMethodManager)
                    getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) {
                List<InputMethodInfo> list = imm.getEnabledInputMethodList();
                if (list != null) {
                    for (InputMethodInfo imi : list) {
                        if (pkg.equals(imi.getPackageName())) return true;
                    }
                }
            }
        } catch (Throwable ignored) { Logs.once("VoiceImeAccessibilityService.java:120", ignored); }
        String p = pkg.toLowerCase(Locale.ROOT);
        return p.contains("inputmethod") || p.contains("keyboard") || p.endsWith(".ime");
    }

    private void clickMicOnce() {
        if (clicking || requestAt <= 0L) return;
        clicking = true;
        try {
            List<AccessibilityWindowInfo> windows = getWindows();
            if (windows == null) return;
            for (AccessibilityWindowInfo w : windows) {
                if (w == null || w.getType() != AccessibilityWindowInfo.TYPE_INPUT_METHOD) continue;
                Rect wb = new Rect();
                w.getBoundsInScreen(wb);
                CharSequence wp = w.getRoot() == null ? null : w.getRoot().getPackageName();
                Log.d(TAG, "ime window pkg=" + safe(wp) + " bounds=" + wb.toShortString());
                AccessibilityNodeInfo root = w.getRoot();
                if (root == null) continue;
                AccessibilityNodeInfo target = findMic(root, 0);
                if (target != null) {
                    AccessibilityNodeInfo clickable = target;
                    while (clickable != null && !clickable.isClickable()) {
                        clickable = clickable.getParent();
                    }
                    if (clickable == null) clickable = target;
                    boolean ok = clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK);
                    Log.d(TAG, "mic node click ok=" + ok
                            + " id=" + safe(clickable.getViewIdResourceName())
                            + " desc=" + safe(clickable.getContentDescription())
                            + " text=" + safe(clickable.getText())
                            + " bounds=" + boundsOf(clickable));
                    if (ok) {
                        requestAt = 0L;
                        main.removeCallbacks(retry);
                        return;
                    }
                } else if (dumpBudget > 0) {
                    dumpBudget--;
                    dumpTree(root, 0);
                }
                // 讯飞键盘的工具栏按钮是自绘的，无障碍树里没有独立节点；
                // 键盘完全展开后按工具栏的相对位置点一下麦克风。
                String pkg = safe(wp).toLowerCase(Locale.ROOT);
                if (!gestureTried && pkg.equals("com.iflytek.inputmethod")
                        && SystemClock.uptimeMillis() - requestAt > 700L) {
                    gestureTried = true;
                    tapImeMicByProfile(w);
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "click mic failed", t);
        } finally {
            clicking = false;
        }
    }

    private void tapImeMicByProfile(AccessibilityWindowInfo w) {
        try {
            Rect b = new Rect();
            w.getBoundsInScreen(b);
            int x = b.left + Math.round(b.width() * 0.36f);
            // 这台 ROM 的输入法窗口 bounds 不含状态栏，而 dispatchGesture 用屏幕坐标；
            // 补上状态栏高度，否则会点在工具栏上方约 125px。
            int y = b.top + statusBarHeight()
                    + Math.max(24, Math.round(b.height() * 0.038f));
            Log.d(TAG, "dispatch profile mic tap x=" + x + " y=" + y);
            Path p = new Path();
            p.moveTo(x, y);
            GestureDescription.StrokeDescription stroke =
                    new GestureDescription.StrokeDescription(p, 0L, 60L);
            GestureDescription gesture = new GestureDescription.Builder()
                    .addStroke(stroke).build();
            boolean ok = dispatchGesture(gesture, new GestureResultCallback() {
                @Override public void onCompleted(GestureDescription g) {
                    requestAt = 0L;
                    main.removeCallbacks(retry);
                    Log.d(TAG, "profile mic tap completed");
                }
                @Override public void onCancelled(GestureDescription g) {
                    gestureTried = false;
                    Log.d(TAG, "profile mic tap cancelled");
                }
            }, null);
            Log.d(TAG, "dispatch profile mic tap accepted=" + ok);
            if (!ok) gestureTried = false;
        } catch (Throwable t) {
            gestureTried = false;
            Log.w(TAG, "profile mic tap failed", t);
        }
    }

    private int statusBarHeight() {
        int id = getResources().getIdentifier("status_bar_height", "dimen", "android");
        return id > 0 ? getResources().getDimensionPixelSize(id) : 0;
    }

    private AccessibilityNodeInfo findMic(AccessibilityNodeInfo node, int depth) {
        if (node == null || depth > 32) return null;
        if (looksLikeMic(node)) return node;
        int count = node.getChildCount();
        for (int i = 0; i < count; i++) {
            AccessibilityNodeInfo child = null;
            try {
                child = node.getChild(i);
            } catch (Throwable ignored) { Logs.once("VoiceImeAccessibilityService.java:225", ignored); }
            if (child == null) continue;
            AccessibilityNodeInfo found = findMic(child, depth + 1);
            if (found != null) return found;
        }
        return null;
    }

    private boolean looksLikeMic(AccessibilityNodeInfo n) {
        String text = (safe(n.getText()) + " " + safe(n.getContentDescription()) + " "
                + safe(n.getViewIdResourceName())).toLowerCase(Locale.ROOT);
        if (text.trim().isEmpty()) return false;
        // 键盘按键一般很短；超长文本多半是整块说明，不点。
        if (text.length() > 40) return false;
        return text.contains("语音输入") || text.contains("语音") || text.contains("麦克风")
                || text.contains("按住说话") || text.contains("说话")
                || text.contains("voice input") || text.contains("voice")
                || text.contains("speech") || text.contains("microphone")
                || text.contains("mic");
    }

    private void dumpTree(AccessibilityNodeInfo node, int depth) {
        if (node == null || depth > 20) return;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < depth; i++) sb.append("  ");
        sb.append(node.getClassName()).append(" id=").append(safe(node.getViewIdResourceName()))
                .append(" text=").append(safe(node.getText()))
                .append(" desc=").append(safe(node.getContentDescription()))
                .append(" click=").append(node.isClickable())
                .append(" bounds=").append(boundsOf(node));
        Log.d(TAG, sb.toString());
        int count = node.getChildCount();
        for (int i = 0; i < count; i++) {
            AccessibilityNodeInfo child = null;
            try {
                child = node.getChild(i);
            } catch (Throwable ignored) { Logs.once("VoiceImeAccessibilityService.java:261", ignored); }
            if (child != null) dumpTree(child, depth + 1);
        }
    }

    private static String safe(CharSequence cs) {
        return cs == null ? "" : cs.toString();
    }

    private static String boundsOf(AccessibilityNodeInfo n) {
        if (n == null) return "";
        Rect r = new Rect();
        n.getBoundsInScreen(r);
        return r.toShortString();
    }
}
