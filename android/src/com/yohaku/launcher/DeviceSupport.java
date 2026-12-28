package com.yohaku.launcher;

import android.app.Activity;
import android.app.Dialog;
import android.app.role.RoleManager;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Locale;

/**
 * 设备能力判定：华为 / 荣耀系统只允许自家桌面接管 Home 角色，第三方桌面在这里装得上、设不成。
 * 与其做无障碍悬浮条、改 ADB 之类绕行，不如启动时把话说清楚再退出。
 */
final class DeviceSupport {

    private static final String STALE_EDGE_SERVICE =
            "com.yohaku.launcher/com.yohaku.launcher.EdgeSwipeAccessibilityService";

    private DeviceSupport() {
    }

    /** 华为 / 荣耀 + 没拿到 Home 角色 = 这台机器用不了余白桌面（显式豁免的设备除外） */
    static boolean unsupported(Activity a) {
        if (!isHuaweiFamily()) return false;
        RoleManager rm = a.getSystemService(RoleManager.class);
        if (rm != null && rm.isRoleHeld(RoleManager.ROLE_HOME)) return false;
        return !deviceExempted(a);
    }

    private static final String EXEMPT_PREF = "yohaku_device";
    private static final String EXEMPT_KEY = "exempt";
    private static final String EXEMPT_FILE = "device_exempt";

    /**
     * 设备豁免（通用，不挑机型）：给验收/测屏幕尺寸用的显式豁免开关，两种方式都持久生效：
     * ① 启动时带 intent extra：am start -n com.yohaku.launcher/.MainActivity --ez yohaku_device_exempt true
     *    → 写进 SharedPreferences，之后直接点图标也豁免；
     * ② 或存在文件 Android/data/com.yohaku.launcher/files/device_exempt（adb 可写）→ 同样豁免。
     * 豁免后华为/荣耀上余白能照常启动看布局（Home 角色仍被系统限制，当不了默认桌面）。
     */
    static boolean deviceExempted(Activity a) {
        try {
            android.content.SharedPreferences sp =
                    a.getSharedPreferences(EXEMPT_PREF, Context.MODE_PRIVATE);
            if (a.getIntent() != null
                    && a.getIntent().getBooleanExtra("yohaku_device_exempt", false)) {
                sp.edit().putBoolean(EXEMPT_KEY, true).apply();
                return true;
            }
            if (sp.getBoolean(EXEMPT_KEY, false)) return true;
            java.io.File ext = a.getExternalFilesDir(null);
            if (ext != null && new java.io.File(ext, EXEMPT_FILE).exists()) return true;
        } catch (Throwable t) {
            Logs.once("DeviceSupport.java:exempt", t);
        }
        return false;
    }

    private static boolean isHuaweiFamily() {
        String m = lower(Build.MANUFACTURER);
        String b = lower(Build.BRAND);
        return m.contains("huawei") || m.contains("honor")
                || b.contains("huawei") || b.contains("honor");
    }

    private static String lower(String s) {
        return s == null ? "" : s.toLowerCase(Locale.ROOT);
    }

    /**
     * 0.3.164 起废掉「底边上滑」无障碍服务。旧版本在这台机器上把它写进了
     * enabled_accessibility_services，这里一次性摘掉，免得留一个空的开关项。
     */
    static void retireEdgeSwipe(Context c) {
        if (!Settings.getBool(c, Settings.K_EDGE_SWIPE_HOME, false)) return;
        Settings.setBool(c, Settings.K_EDGE_SWIPE_HOME, false);
        try {
            String cur = android.provider.Settings.Secure.getString(c.getContentResolver(),
                    android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            if (cur == null || !cur.contains(STALE_EDGE_SERVICE)) return;
            StringBuilder sb = new StringBuilder();
            for (String s : cur.split(":")) {
                if (s.isEmpty() || s.startsWith(STALE_EDGE_SERVICE)) continue;
                if (sb.length() > 0) sb.append(':');
                sb.append(s);
            }
            android.provider.Settings.Secure.putString(c.getContentResolver(),
                    android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, sb.toString());
        } catch (Throwable ignored) {
            // 没有 WRITE_SECURE_SETTINGS 的机器上摘不掉，服务类已随包删除，不会再被绑定
        }
    }

    /** 启动即提示「这里用不了第三方桌面」，读秒结束自动退出 */
    static void showUnsupportedNotice(final Activity a) {
        final String skin = Settings.skin(a);
        final boolean dark = Settings.SKIN_INK.equals(skin) || Settings.SKIN_RONOVA.equals(skin)
                || Settings.SKIN_MOON.equals(skin);
        final int accent;
        if (Settings.SKIN_CANDY.equals(skin)) accent = 0xFF2457F5;
        else if (Settings.SKIN_PIXEL.equals(skin)) accent = 0xFFFF2E88;
        else if (Settings.SKIN_RONOVA.equals(skin)) accent = 0xFFC8102E;
        else if (Settings.SKIN_MOON.equals(skin)) accent = 0xFF7FB8F0;
        else accent = Settings.accent(a);

        final int cardBg = dark ? 0xFF1B1B1F : 0xFFFFFFFF;
        final int titleColor = dark ? 0xFFF2F2F5 : 0xFF1B1B20;
        final int bodyColor = dark ? 0xFFB9B9C2 : 0xFF5A5A66;

        LinearLayout card = new LinearLayout(a);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(a, 22), dp(a, 20), dp(a, 22), dp(a, 18));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(cardBg);
        bg.setCornerRadius(dp(a, 24));
        card.setBackground(bg);
        card.setElevation(dp(a, 18));

        TextView eyebrow = new TextView(a);
        eyebrow.setText("余白 YOHAKU");
        eyebrow.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 10);
        eyebrow.setLetterSpacing(0.18f);
        eyebrow.setTextColor(accent);
        card.addView(eyebrow, lp(0, 0, 0, 6));

        TextView title = new TextView(a);
        title.setText("这台设备用不了余白桌面");
        title.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 17);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(titleColor);
        card.addView(title, lp(0, 0, 0, 10));

        TextView body = new TextView(a);
        body.setText("华为 / 荣耀系统只允许自家桌面接管桌面（Home）角色，"
                + "第三方桌面既设不成默认、也无法用 ADB 改写。\n\n"
                + "余白在这里不能充当桌面，\n请点「确认」退出。");
        body.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        body.setTextColor(bodyColor);
        body.setLineSpacing(dp(a, 5), 1f);
        card.addView(body, lp(0, 0, 0, 18));

        final TextView exit = new TextView(a);
        exit.setText("确认");
        exit.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        exit.setTypeface(Typeface.DEFAULT_BOLD);
        exit.setTextColor(Color.WHITE);
        exit.setGravity(android.view.Gravity.CENTER);
        GradientDrawable exitBg = new GradientDrawable();
        exitBg.setColor(accent);
        exitBg.setCornerRadius(dp(a, 22));
        exit.setBackground(exitBg);
        card.addView(exit, lp(0, 0, 0, 0, dp(a, 44)));

        final Dialog dialog = new Dialog(a);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(card);
        dialog.setCancelable(false);
        Window w = dialog.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            WindowManager.LayoutParams attrs = w.getAttributes();
            attrs.dimAmount = 0.62f;
            w.setAttributes(attrs);
        }
        dialog.show();
        if (w != null) {
            int screen = a.getResources().getDisplayMetrics().widthPixels;
            w.setLayout(Math.min(screen - dp(a, 56), dp(a, 336)),
                    ViewGroup.LayoutParams.WRAP_CONTENT);
        }

        exit.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                quit(a, dialog);
            }
        });
    }

    private static void quit(Activity a, Dialog dialog) {
        try {
            dialog.dismiss();
        } catch (Throwable ignored) { Logs.once("DeviceSupport.java:166", ignored); }
        if (Build.VERSION.SDK_INT >= 21) a.finishAndRemoveTask();
        else a.finish();
    }

    private static LinearLayout.LayoutParams lp(int l, int t, int r, int b) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.setMargins(l, t, r, b);
        return p;
    }

    private static LinearLayout.LayoutParams lp(int l, int t, int r, int b, int h) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, h);
        p.setMargins(l, t, r, b);
        return p;
    }

    private static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }
}