package com.yohaku.launcher;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.widget.Toast;

import java.util.Locale;

/**
 * 余白投送 · APK 安装入口（电脑 / 附近互传收到 .apk，或文件管理里点开 .apk）。
 *
 * 流程：保存到 Download/余白投送 后，透明 ApkInstallActivity 调起系统安装器（ACTION_VIEW + content:// + 读权限）。
 * Android 8+ 若尚未开启本应用的「安装未知应用」权限，先跳到系统对应设置页，用户开启返回后自动继续调起安装器；
 * 同时发一条通知兜底（后台启动 Activity 被某些 ROM 拦住时，点通知仍可安装）。
 * 系统安装器始终会要求用户点「安装/更新」，不会静默安装。
 */
public final class ApkInstall {
    private ApkInstall() {}

    public static final String EXTRA_NAME = "apk_name";
    public static final String CHANNEL = "yohaku_apk_install";
    public static final int NOTIFY_ID = 0x4150;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    public static boolean isApk(String name) {
        return name != null && name.trim().toLowerCase(Locale.ROOT).endsWith(".apk");
    }

    public static boolean canInstall(Context c) {
        try {
            return Build.VERSION.SDK_INT < 26 || c.getPackageManager().canRequestPackageInstalls();
        } catch (Throwable t) {
            return false;
        }
    }

    /** 收到 .apk 后调用：发通知兜底 + 尝试立即拉起安装流程（或先去开权限）。 */
    public static void onApkReceived(final Context ctx, final Uri uri, final String name) {
        if (ctx == null || uri == null) return;
        final Context app = ctx.getApplicationContext();
        final String label = name == null || name.trim().isEmpty() ? "安装包" : name.trim();
        Logs.d("YohakuApk", "onApkReceived " + label + " uri=" + uri);
        notifyPending(app, uri, label, "收到安装包 · 点按安装", label);
        MAIN.post(new Runnable() {
            @Override public void run() {
                try {
                    start(app, uri, label);
                } catch (Throwable t) {
                    Logs.once("ApkInstall.java:start", t);
                }
            }
        });
    }

    /** 打开透明安装中转 Activity（从 Activity 或 Service/后台线程调用都行）。 */
    public static void start(Context ctx, Uri uri, String name) {
        if (ctx == null || uri == null) return;
        try {
            Intent i = new Intent(ctx, ApkInstallActivity.class);
            i.setData(uri);
            i.putExtra(EXTRA_NAME, name == null ? "安装包" : name);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION);
            ctx.startActivity(i);
        } catch (Throwable t) {
            Logs.w("YohakuApk", "start activity fail: " + t);
            try {
                Toast.makeText(ctx.getApplicationContext(), "点通知里的「收到安装包」打开安装", Toast.LENGTH_LONG).show();
            } catch (Throwable t2) { Logs.once("ApkInstall.java:toast", t2); }
        }
    }

    public static PendingIntent pendingIntent(Context ctx, Uri uri, String name, int requestCode) {
        Intent i = new Intent(ctx, ApkInstallActivity.class);
        i.setData(uri);
        i.putExtra(EXTRA_NAME, name == null ? "安装包" : name);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getActivity(ctx, requestCode, i, flags);
    }

    public static void notifyPending(Context ctx, Uri uri, String name, String title, String text) {
        try {
            NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            String ch = CHANNEL;
            if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(ch) == null) {
                NotificationChannel c = new NotificationChannel(ch, "余白 · 安装更新", NotificationManager.IMPORTANCE_HIGH);
                c.setDescription("通过投送收到 APK 安装包时的安装提醒");
                c.setShowBadge(true);
                nm.createNotificationChannel(c);
            }
            int icon = ctx.getResources().getIdentifier("ic_stat_yohaku", "drawable", ctx.getPackageName());
            if (icon == 0) icon = android.R.drawable.stat_sys_download_done;
            PendingIntent pi = pendingIntent(ctx, uri, name, uri.hashCode());
            Notification.Builder b = Build.VERSION.SDK_INT >= 26
                    ? new Notification.Builder(ctx, ch) : new Notification.Builder(ctx);
            b.setSmallIcon(icon)
                    .setContentTitle(title)
                    .setContentText(text)
                    .setAutoCancel(true)
                    .setContentIntent(pi)
                    .setCategory(Notification.CATEGORY_EVENT);
            nm.notify(NOTIFY_ID, b.build());
        } catch (Throwable t) {
            Logs.once("ApkInstall.java:notify", t);
        }
    }

    static void openUnknownSourcesSettings(Context ctx) {
        try {
            Intent i = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + ctx.getPackageName()));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(i);
        } catch (Throwable t) {
            try {
                Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + ctx.getPackageName()));
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(i);
            } catch (Throwable t2) {
                Logs.w("YohakuApk", "open settings fail: " + t2);
                Toast.makeText(ctx, "无法打开安装权限设置，请到系统设置里允许余白安装应用", Toast.LENGTH_LONG).show();
            }
        }
    }
}