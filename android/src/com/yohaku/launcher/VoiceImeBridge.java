package com.yohaku.launcher;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.accessibility.AccessibilityManager;
import android.widget.Toast;

import java.util.List;

/**
 * 面板麦克风 -> 输入法键盘语音。
 *
 * 第一次使用需要无障碍权限：优先用 WRITE_SECURE_SETTINGS 自动打开余白自己的无障碍服务；
 * 没有该权限时退回系统无障碍设置，让用户手动打开一次。之后每次点麦克风只负责唤起键盘，
 * 由无障碍服务点击键盘上的语音按钮。
 */
public final class VoiceImeBridge {
    private VoiceImeBridge() { }

    public static boolean isServiceEnabled(Context ctx) {
        if (VoiceImeAccessibilityService.isConnected()) return true;
        try {
            AccessibilityManager am = (AccessibilityManager)
                    ctx.getSystemService(Context.ACCESSIBILITY_SERVICE);
            if (am == null || !am.isEnabled()) return false;
            List<AccessibilityServiceInfo> list =
                    am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK);
            if (list == null) return false;
            String pkg = ctx.getPackageName();
            for (AccessibilityServiceInfo info : list) {
                if (info == null || info.getResolveInfo() == null
                        || info.getResolveInfo().serviceInfo == null) continue;
                if (pkg.equals(info.getResolveInfo().serviceInfo.packageName)
                        && info.getResolveInfo().serviceInfo.name != null
                        && info.getResolveInfo().serviceInfo.name.contains("VoiceImeAccessibilityService")) {
                    return true;
                }
            }
        } catch (Throwable ignored) { Logs.once("VoiceImeBridge.java:46", ignored); }
        return false;
    }

    /** 有 WRITE_SECURE_SETTINGS 时直接写入系统无障碍开关；没有则返回 false。 */
    public static boolean ensureServiceEnabled(Context ctx) {
        if (isServiceEnabled(ctx)) return true;
        if (ctx.checkSelfPermission(android.Manifest.permission.WRITE_SECURE_SETTINGS)
                != PackageManager.PERMISSION_GRANTED) {
            return false;
        }
        try {
            ComponentName cn = new ComponentName(ctx, VoiceImeAccessibilityService.class);
            String component = cn.flattenToString();
            String enabled = Settings.Secure.getString(ctx.getContentResolver(),
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            if (enabled == null) enabled = "";
            boolean present = false;
            for (String part : enabled.split(":")) {
                if (part.equalsIgnoreCase(component)) { present = true; break; }
            }
            if (!present) {
                enabled = enabled.isEmpty() ? component : enabled + ":" + component;
                Settings.Secure.putString(ctx.getContentResolver(),
                        Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, enabled);
            }
            Settings.Secure.putInt(ctx.getContentResolver(),
                    Settings.Secure.ACCESSIBILITY_ENABLED, 1);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** 面板点麦克风后调用；键盘已经由面板 focusVoiceInput() 拉起。 */
    public static void start(Activity activity) {
        if (activity == null) return;
        if (!ensureServiceEnabled(activity)) {
            Toast.makeText(activity,
                    "首次使用：请在 设置 → 无障碍 打开「余白 · 键盘语音」",
                    Toast.LENGTH_LONG).show();
            try {
                Intent i = new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                activity.startActivity(i);
            } catch (Throwable ignored) { Logs.once("VoiceImeBridge.java:91", ignored); }
            return;
        }
        // 无障碍服务可能刚被写入、还没连上；等它连上后只请求一次，
        // 后续的键盘动画等待、重试和点按都由服务内部负责，避免重复点把语音面板点关。
        Handler h = new Handler(Looper.getMainLooper());
        final int[] attempts = {0};
        Runnable waitConnected = new Runnable() {
            @Override public void run() {
                if (VoiceImeAccessibilityService.isConnected()) {
                    VoiceImeAccessibilityService.requestMicClick();
                    return;
                }
                if (++attempts[0] >= 25) {
                    Toast.makeText(activity,
                            "键盘语音没有启动，请点键盘上的麦克风",
                            Toast.LENGTH_SHORT).show();
                    return;
                }
                h.postDelayed(this, 100L);
            }
        };
        h.post(waitConnected);
    }
}
