package com.yohaku.launcher;

import android.content.ComponentName;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.inputmethodservice.InputMethodService;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputMethodInfo;
import android.view.inputmethod.InputMethodManager;
import java.util.List;

/**
 * 余白投送 · 粘贴中转输入法（不会真的当键盘用）。
 *
 * 为什么需要它：微信 / QQ 等聊天软件不把无障碍节点树暴露给第三方，拿不到 EditText 也就不能
 * 直接调 ACTION_PASTE；但它们都走 Android 标准的 TextView 粘贴键（KEYCODE_PASTE / 上下文菜单
 * 粘贴），会把剪贴板里的图片 content:// 交给聊天软件自己处理（微信会弹「发送到当前聊天」预览）。
 *
 * 流程（只在长按小窗拖到输入框松手那一下，约 0.8 秒，通用、不依赖具体品牌/机型）：
 *   1. 无障碍服务在松手坐标轻点一下，把输入框（含微信语音态输入条）切到键盘编辑态并聚焦；
 *   2. 用 WRITE_SECURE_SETTINGS 把默认输入法临时切到本服务（不显示键盘界面）；
 *   3. 系统把当前输入框的 InputConnection 交给我们，我们对它发 KEYCODE_PASTE；
 *   4. 立刻切回原输入法（讯飞 / Gboard / 搜狗等），恢复原来的已启用输入法列表；
 *   5. 聊天软件自己收到粘贴 → 微信弹「发送到当前聊天」大图预览，用户点发送才真正发出。
 *
 * 没有 WRITE_SECURE_SETTINGS 的设备会用不了这条路，调用方会退回无障碍节点粘贴。
 */
public class PasteImeService extends InputMethodService {
    private static final String TAG = "YohakuPasteIme";
    private static final long UNTOUCH_SETTLE_MS = 150L;   // 等悬浮窗 FLAG_NOT_TOUCHABLE 真正生效，注入点击才不会点回小窗自己
    private static final long CLIP_SETTLE_MS = 170L;      // 设完剪贴板先给系统 ClipboardOverlay 一点时间出现，便于立刻点掉它
    private static final long OVERLAY_POLL_MS = 70L;
    private static final int OVERLAY_POLL_MAX = 14;
    private static final long TAP_TO_SWITCH_MS = 560L;
    private static final long ENABLE_TO_DEFAULT_MS = 200L;
    private static final long IME_WAIT_MS = 1200L;
    private static final long RESTORE_DELAY_MS = 190L;

    public interface Callback { void onDone(boolean ok); }
    /** 在无障碍轻点输入框之后、切输入法之前才写系统剪贴板，避免系统剪贴板浮窗先弹出来挡住点击/抢焦点。 */
    public interface PrePaste { boolean prepare(); }

    private static Handler sMain;
    private static boolean sArmed;
    private static boolean sWeSwitched;
    private static boolean sClipReady;
    private static int sToken;
    private static String sOldIme;
    private static String sOldEnabled;
    private static Context sAppCtx;
    private static Callback sCallback;
    private static PrePaste sPrePaste;

    private static Handler main() {
        if (sMain == null) sMain = new Handler(Looper.getMainLooper());
        return sMain;
    }

    private static Context appOf(Context c) {
        return c.getApplicationContext();
    }

    private static String ourImeId(Context app) {
        return new ComponentName(app, PasteImeService.class).flattenToShortString();
    }

    private static boolean listHas(String colonList, String id) {
        if (colonList == null || colonList.isEmpty()) return false;
        for (String s : colonList.split(":")) {
            if (id.equals(s)) return true;
        }
        return false;
    }

    /** 由投送小窗调用（主线程）：把 (prep) 准备到剪贴板的图片直接粘贴到 (x,y) 处的聊天输入框。 */
    public static void pasteAt(final Context ctx, final int x, final int y,
                               final PrePaste prep, final Callback cb) {
        final Context app = appOf(ctx);
        main().post(new Runnable() {
            @Override public void run() {
                try { startFlow(app, x, y, prep, cb); }
                catch (Throwable t) {
                    Logs.w(TAG, "startFlow fail: " + t);
                    finish(false);
                }
            }
        });
    }

    private static void startFlow(final Context app, final int x, final int y,
                                  final PrePaste prep, final Callback cb) {
        // 上一轮残留先收尾
        if (sArmed || sWeSwitched || sCallback != null) finish(false);
        final int token = ++sToken;
        sCallback = cb;
        sAppCtx = app;
        sPrePaste = prep;
        sClipReady = false;
        sArmed = false;
        sWeSwitched = false;
        sOldEnabled = null;
        if (app.checkSelfPermission(android.Manifest.permission.WRITE_SECURE_SETTINGS)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            Logs.d(TAG, "flow abort: no WRITE_SECURE_SETTINGS");
            finish(false);
            return;
        }
        if (!VoiceImeAccessibilityService.isConnected()) {
            Logs.d(TAG, "flow abort: accessibility not connected");
            finish(false);
            return;
        }
        String old = Settings.Secure.getString(app.getContentResolver(), Settings.Secure.DEFAULT_INPUT_METHOD);
        if (old == null) old = "";
        String ours = ourImeId(app);
        if (ours.equals(old)) {
            Logs.d(TAG, "flow abort: default ime is already ours");
            finish(false);
            return;
        }
        sOldIme = old;
        Logs.d(TAG, "flow start x=" + x + " y=" + y + " oldIme=" + old + " waitUntouch=" + UNTOUCH_SETTLE_MS);
        // 0.3.201 关键顺序（0.3.200 失败根因：设剪贴板后系统剪贴板浮窗先出现，且注入点击落在还没变 not-touchable 的小窗上）：
        //   1) 先等 FLAG_NOT_TOUCHABLE 生效
        //   2) 再写剪贴板，并在系统剪贴板浮窗出现后由无障碍点掉它（不点会挡住下面/盖住微信预览）
        //   3) 确认浮窗消失后，才无障碍轻点微信/QQ 输入框聚焦
        //   4) 等键盘/光标就绪后再临时切粘贴输入法，发 KEYCODE_PASTE
        main().postDelayed(new Runnable() {
            @Override public void run() { stageSetClipboard(app, token, x, y); }
        }, UNTOUCH_SETTLE_MS);
    }

    private static void stageSetClipboard(final Context app, final int token, final int x, final int y) {
        if (token != sToken) return;
        boolean ok = false;
        try { ok = sPrePaste != null && sPrePaste.prepare(); }
        catch (Throwable t) { Logs.w(TAG, "prepare clipboard fail: " + t); }
        Logs.d(TAG, "clipboard prepared ok=" + ok);
        if (!ok) { finish(false); return; }
        sClipReady = true;
        main().postDelayed(new Runnable() {
            @Override public void run() { waitOverlayThenTap(app, token, x, y, 0); }
        }, CLIP_SETTLE_MS);
    }

    /** 反复点掉系统剪贴板预览浮窗，直到窗口消失（或超过重试上限）再轻点输入框。 */
    private static void waitOverlayThenTap(final Context app, final int token, final int x, final int y,
                                           final int tries) {
        if (token != sToken || !sClipReady) return;
        try { VoiceImeAccessibilityService.dismissClipboardOverlayOnce(); }
        catch (Throwable t) { Logs.once("PasteImeService.java:dismissclip", t); }
        boolean showing = false;
        try { showing = VoiceImeAccessibilityService.isClipboardOverlayShowing(); }
        catch (Throwable t) { Logs.once("PasteImeService.java:clipshow", t); }
        // 还没看到浮窗时至少多等 1 个轮询周期，防止慢设备上浮窗在 170ms 之后才画出来；
        // 已经看到浮窗（showing=true）则一直等到关闭按钮把它点掉、窗口退出动画结束为止。
        if ((showing || tries < 1) && tries < OVERLAY_POLL_MAX) {
            main().postDelayed(new Runnable() {
                @Override public void run() { waitOverlayThenTap(app, token, x, y, tries + 1); }
            }, OVERLAY_POLL_MS);
            return;
        }
        Logs.d(TAG, "clipboard overlay cleared showing=" + showing + " tries=" + tries);
        tapNowAndScheduleSwitch(app, token, x, y);
    }

    private static void tapNowAndScheduleSwitch(final Context app, final int token, final int x, final int y) {
        if (token != sToken || !sClipReady) return;
        boolean tapped = VoiceImeAccessibilityService.tapAt(x, y);
        Logs.d(TAG, "flow tapAt " + x + "," + y + " accepted=" + tapped);
        final long waitSwitch = tapped ? TAP_TO_SWITCH_MS : 180L;
        main().postDelayed(new Runnable() {
            @Override public void run() {
                if (token != sToken) return;
                try { enableAndSwitch(app, token); }
                catch (Throwable t) { Logs.w(TAG, "enableAndSwitch fail: " + t); finish(false); }
            }
        }, waitSwitch);
        main().postDelayed(new Runnable() {
            @Override public void run() {
                if (token != sToken) return;
                if (!sArmed) return;   // 已经拿到连接在粘贴了，交给 handleConnection 收尾
                Logs.d(TAG, "wait ime connection timeout");
                finish(false);
            }
        }, waitSwitch + IME_WAIT_MS);
    }

    /**
     * Android 14+ 对 targetSdk >= 34 的应用禁止读取 Settings.Secure.ENABLED_INPUT_METHODS
     * （会抛 SecurityException: Settings key: <enabled_input_methods> is only readable to apps
     * with targetSdkVersion lower than or equal to: 33），所以不能再用 Settings.Secure.getString。
     * 改用公开 API InputMethodManager.getEnabledInputMethodList() 拼出当前已启用输入法列表
     * （component 短名，冒号分隔，与系统设置格式一致）。
     */
    private static String enabledListFromImm(Context app) {
        try {
            InputMethodManager imm = (InputMethodManager) app.getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm == null) return null;
            List<InputMethodInfo> list = imm.getEnabledInputMethodList();
            if (list == null) return null;
            StringBuilder sb = new StringBuilder();
            for (InputMethodInfo imi : list) {
                if (imi == null) continue;
                String id = null;
                try {
                    id = new ComponentName(imi.getPackageName(), imi.getServiceName()).flattenToShortString();
                } catch (Throwable t) {
                    try { id = imi.getId(); } catch (Throwable ignored) { Logs.once("PasteImeService.java:imiid", ignored); }
                }
                if (id == null || id.isEmpty()) continue;
                if (listHas(sb.toString(), id)) continue;
                if (sb.length() > 0) sb.append(':');
                sb.append(id);
            }
            return sb.toString();
        } catch (Throwable t) {
            Logs.w(TAG, "read enabled ime list via IMM fail: " + t);
            return null;
        }
    }

    private static void enableAndSwitch(final Context app, final int token) {
        String ours = ourImeId(app);
        // 注意：绝不读 Settings.Secure.ENABLED_INPUT_METHODS（Android 14+ targetSdk 35 会 SecurityException）
        String enabled = enabledListFromImm(app);
        sOldEnabled = null;
        boolean needEnable = !listHas(enabled, ours);
        if (needEnable) {
            if (enabled == null) {
                Logs.w(TAG, "enabled ime list unavailable, abort switch");
                finish(false);
                return;
            }
            String ne = enabled.isEmpty() ? ours : enabled + ":" + ours;
            boolean w;
            try {
                w = Settings.Secure.putString(app.getContentResolver(),
                        Settings.Secure.ENABLED_INPUT_METHODS, ne);
            } catch (Throwable t) {
                Logs.w(TAG, "write enabled ime list fail: " + t);
                w = false;
            }
            Logs.d(TAG, "enable our ime via IMM list ok=" + w + " list=" + ne);
            if (!w) { finish(false); return; }
            sOldEnabled = enabled;
        }
        main().postDelayed(new Runnable() {
            @Override public void run() {
                if (token != sToken || sWeSwitched) return;
                try {
                    String id = ourImeId(app);
                    sArmed = true;
                    boolean w = Settings.Secure.putString(app.getContentResolver(),
                            Settings.Secure.DEFAULT_INPUT_METHOD, id);
                    sWeSwitched = w;
                    Logs.d(TAG, "switch default ime -> " + id + " ok=" + w);
                    if (!w) finish(false);
                } catch (Throwable t) {
                    Logs.w(TAG, "put default ime fail: " + t);
                    finish(false);
                }
            }
        }, needEnable ? ENABLE_TO_DEFAULT_MS : 10L);
    }

    private static long sArmedAt;

    /** 从 onStartInput / onStartInputView 进来：拿到聊天软件输入框的连接后发标准粘贴键。 */
    private static void handleConnection(final InputMethodService svc, EditorInfo info) {
        if (!sArmed || info == null) return;
        String pkg = info.packageName == null ? "" : info.packageName.toString();
        if (svc.getPackageName().equals(pkg)) return;
        InputConnection ic = svc.getCurrentInputConnection();
        Logs.d(TAG, "connection pkg=" + pkg + " ic=" + (ic != null)
                + " inputType=0x" + Integer.toHexString(info.inputType)
                + " fieldId=" + info.fieldId + " armed=" + sArmed);
        if (ic == null) return;
        sArmed = false;
        // 0.3.202 关键修正：不再用 KEYCODE_PASTE 键盘事件作为主路径。
        // 0.3.201 日志已确认收到的是微信真实 EditText 的连接（inputType=0x24001 fieldId=2131365787），
        // KEYCODE_PASTE 经 InputConnection.sendKeyEvent 发出也返回 true，但微信 MMEditText 不响应这条 IME 按键路径。
        // 改用 InputConnection.performContextMenuAction(android.R.id.paste)——等价于点输入框上下文菜单里的「粘贴」，
        // 直接调用 TextView.onTextContextMenuItem(android.R.id.paste)，微信自带的图片粘贴预览才会被触发。
        boolean menuOk = false;
        try { menuOk = ic.performContextMenuAction(android.R.id.paste); }
        catch (Throwable t) { Logs.w(TAG, "performContextMenuAction paste fail: " + t); }
        Logs.d(TAG, "context-menu paste sent ok=" + menuOk + " pkg=" + pkg + " fieldId=" + info.fieldId);
        if (!menuOk) {
            // 极少数 InputConnection 不实现 performContextMenuAction 时再试标准粘贴键兜底
            boolean down = false;
            boolean up = false;
            try {
                long t = SystemClock.uptimeMillis();
                down = ic.sendKeyEvent(new KeyEvent(t, t, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_PASTE, 0, 0));
                up = ic.sendKeyEvent(new KeyEvent(t, SystemClock.uptimeMillis(),
                        KeyEvent.ACTION_UP, KeyEvent.KEYCODE_PASTE, 0, 0));
            } catch (Throwable t) {
                Logs.w(TAG, "send KEYCODE_PASTE fail: " + t);
            }
            Logs.d(TAG, "KEYCODE_PASTE fallback sent down=" + down + " up=" + up + " pkg=" + pkg);
        }
        final Context app = svc.getApplicationContext();
        final int token = sToken;
        main().postDelayed(new Runnable() {
            @Override public void run() {
                if (token != sToken) return;
                restore(app);
                Callback cb = sCallback;
                sCallback = null;
                sPrePaste = null;
                sClipReady = false;
                if (cb != null) cb.onDone(true);
            }
        }, RESTORE_DELAY_MS);
    }

    /** 恢复原输入法 + 原已启用输入法列表；所有失败/超时路径也走这里。 */
    private static void restore(Context app) {
        final boolean switched = sWeSwitched;
        sWeSwitched = false;
        final String oldEnabled = sOldEnabled;
        sOldEnabled = null;
        if (switched) {
            try {
                if (sOldIme != null && !sOldIme.isEmpty()) {
                    boolean ok = Settings.Secure.putString(app.getContentResolver(),
                            Settings.Secure.DEFAULT_INPUT_METHOD, sOldIme);
                    Logs.d(TAG, "restore default ime=" + sOldIme + " ok=" + ok);
                }
            } catch (Throwable t) { Logs.w(TAG, "restore default ime fail: " + t); }
        }
        if (oldEnabled == null) return;
        // 过一会儿再把临时加进「已启用输入法」的自己摘掉，避免和切回原输入法抢时序；
        // 若本轮根本没切成默认输入法（switched=false），直接恢复即可，不能把输入法列表留在被改过的状态。
        Runnable restoreEnabled = new Runnable() {
            @Override public void run() {
                try {
                    Settings.Secure.putString(app.getContentResolver(),
                            Settings.Secure.ENABLED_INPUT_METHODS, oldEnabled);
                    Logs.d(TAG, "restore enabled list (switched=" + switched + ")");
                } catch (Throwable t) { Logs.w(TAG, "restore enabled list fail: " + t); }
            }
        };
        if (switched) main().postDelayed(restoreEnabled, 160L);
        else restoreEnabled.run();
    }

    private static void finish(boolean ok) {
        Context app = sAppCtx;
        if (app == null) {
            try { if (sInstance != null) app = sInstance.getApplicationContext(); }
            catch (Throwable ignored) { Logs.once("PasteImeService.java:finishapp", ignored); }
        }
        sArmed = false;
        sClipReady = false;
        sPrePaste = null;
        if (app != null) restore(app);
        sWeSwitched = false;
        Callback cb = sCallback;
        sCallback = null;
        if (cb != null) cb.onDone(ok);
    }

    private static volatile PasteImeService sInstance;

    @Override public void onCreate() {
        super.onCreate();
        sInstance = this;
        Logs.d(TAG, "ime onCreate");
    }

    @Override public void onDestroy() {
        if (sInstance == this) sInstance = null;
        Logs.d(TAG, "ime onDestroy");
        super.onDestroy();
    }

    @Override public void onStartInput(EditorInfo attribute, boolean restarting) {
        super.onStartInput(attribute, restarting);
        handleConnection(this, attribute);
    }

    @Override public void onStartInputView(EditorInfo info, boolean restarting) {
        super.onStartInputView(info, restarting);
        handleConnection(this, info);
    }

    /** 只是粘贴中转：永远不显示键盘界面，避免切输入法时闪一下占位面板。 */
    @Override public boolean onEvaluateInputViewShown() {
        return false;
    }

    @Override public View onCreateInputView() {
        View v = new View(this);
        v.setLayoutParams(new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1));
        return v;
    }
}