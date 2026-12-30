package com.yohaku.launcher;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.net.Uri;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

/**
 * 余白 · 后台在线守护（前台服务）。
 *
 * 为什么需要它：余白是默认桌面，正常会常驻；但切到其它应用/大型游戏、内存吃紧时，系统会把桌面当
 * 缓存进程回收。回收后两件事一起坏：① 再回桌面要冷启动（约 1.6~2.5 秒）；② 隔空投送（DropFlash）
 * 的接收轮询线程长在桌面进程里，进程一死投送就收不到了，直到再次打开桌面才恢复。
 *
 * 做法：投送开着的时候跑一个 specialUse 前台服务（IMPORTANCE_LOW 静默通知：无声音、不弹横幅）：
 *   · 前台服务让进程的重要性高于普通缓存进程，系统内存回收不会先挑它；
 *   · START_STICKY：万一还是被系统杀掉，系统会把服务重新拉起来 → 进程重建 → onStartCommand 里
 *     把 DropFlash 轮询重新拉起，不用打开桌面也能继续收投送；
 *   · 配合系统「电池优化白名单」（设置页「后台防杀保活」可一键去允许），熄屏 / 深度休眠也不断网。
 * 用户关掉余白投送（DropFlash.setEnabled(false)）时服务立即停掉，不留常驻通知。
 *
 * 说明：通知权限（POST_NOTIFICATIONS）没授权也能跑前台服务——通知不进通知栏，只在系统的
 * 「正在运行的应用」里可见，正好不打扰；授权了则能看到一条低优先级常驻通知。
 */
public class DropGuardService extends Service {
    private static final String TAG = "YohakuGuard";
    private static final String CHANNEL = "yohaku_guard";
    private static final int NOTIF_ID = 0x5947;   // 22855，避开 VPN / 其它常驻通知

    /** 投送开着 → 确保守护服务在跑；投送关了 → 停掉。任何入口（onCreate / onResume / 设置开关）都可调用。 */
    public static void sync(Context c) {
        if (c == null) return;
        try {
            if (DropFlash.enabled(c)) start(c);
            else stop(c);
        } catch (Throwable t) {
            Logs.once("DropGuardService.java:sync", t);
        }
    }

    public static void start(Context c) {
        if (c == null) return;
        try {
            Context app = c.getApplicationContext();
            app.startForegroundService(new Intent(app, DropGuardService.class));
        } catch (Throwable t) {
            // Android 12+ 后台启动限制：万一抛 ForegroundServiceStartNotAllowedException，
            // 等回到桌面 onResume（可见状态）会再 sync 一次
            Logs.once("DropGuardService.java:start", t);
        }
    }

    public static void stop(Context c) {
        if (c == null) return;
        try {
            Context app = c.getApplicationContext();
            app.stopService(new Intent(app, DropGuardService.class));
        } catch (Throwable t) {
            Logs.once("DropGuardService.java:stop", t);
        }
    }

    /** 系统是否已把余白列进「电池优化白名单」（脱离 Doze 断网 / 后台冻结）。 */
    public static boolean isBatteryExempt(Context c) {
        if (c == null) return false;
        try {
            PowerManager pm = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
            return pm != null && pm.isIgnoringBatteryOptimizations(c.getPackageName());
        } catch (Throwable t) {
            return false;
        }
    }

    /** 设置页用：弹系统「允许后台使用电量」确认框；厂商 ROM 不支持直接弹框时退回电池优化列表。 */
    public static void openBatterySettings(Context c) {
        if (c == null) return;
        boolean fromActivity = c instanceof Activity;
        try {
            Intent i = new Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:" + c.getPackageName()));
            if (!fromActivity) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(i);
            return;
        } catch (Throwable t) {
            Logs.w(TAG, "request ignore battery dialog: " + t);
        }
        try {
            Intent i = new Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS);
            if (!fromActivity) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(i);
        } catch (Throwable t2) {
            Logs.w(TAG, "ignore battery settings list: " + t2);
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        ensureChannel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (!DropFlash.enabled(this)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        try {
            Notification n = buildNotification();
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            } else {
                startForeground(NOTIF_ID, n);
            }
        } catch (Throwable t) {
            Logs.w(TAG, "startForeground failed: " + t);
            stopSelf();
            return START_NOT_STICKY;
        }
        // 进程里拉起投送轮询：Activity 没创建（被系统杀掉后服务自动重启 / 开机的粘性重启）时也能继续收图
        DropFlash.start(this);
        // 同时拉起附近互传（LocalSend 兼容）：每台设备既是客户端也是 HTTPS 服务端，手机↔手机无需电脑中转
        LocalSend.start(this);
        Logs.d(TAG, "guard running · sticky=" + (flags != 0));
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        Logs.d(TAG, "guard destroyed");
        try { LocalSend.stop(this); } catch (Throwable t) { Logs.once("DropGuardService.java:lsStop", t); }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void ensureChannel() {
        try {
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm == null || nm.getNotificationChannel(CHANNEL) != null) return;
            NotificationChannel ch = new NotificationChannel(CHANNEL, "余白 · 后台在线",
                    NotificationManager.IMPORTANCE_LOW);
            ch.setDescription("投送开着时保持余白后台在线：隔空投送随时能收到，回桌面不用等冷启动");
            ch.setShowBadge(false);
            ch.setSound(null, null);
            ch.enableVibration(false);
            nm.createNotificationChannel(ch);
        } catch (Throwable t) {
            Logs.once("DropGuardService.java:channel", t);
        }
    }

    private Notification buildNotification() {
        Intent home = new Intent(this, MainActivity.class);
        home.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent pi = PendingIntent.getActivity(this, 0, home,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        int icon = getResources().getIdentifier("ic_stat_yohaku", "drawable", getPackageName());
        if (icon == 0) icon = android.R.drawable.stat_notify_sync;
        Notification.Builder b = new Notification.Builder(this, CHANNEL);
        b.setSmallIcon(icon)
                .setContentTitle("余白 · 后台在线")
                .setContentText("隔空投送与附近互传接收中 · 切到其它应用或熄屏也能收到")
                .setContentIntent(pi)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setCategory(Notification.CATEGORY_SERVICE)
                .setVisibility(Notification.VISIBILITY_PUBLIC);
        if (Build.VERSION.SDK_INT >= 31) {
            b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
        }
        return b.build();
    }
}