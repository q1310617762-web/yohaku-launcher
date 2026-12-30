package com.yohaku.launcher;

import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.WindowManager;
import android.widget.Toast;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 附近互传首次接收确认：别的设备用 LocalSend 协议发文件到余白时，如果对方指纹还没被信任，
 * 用悬浮窗弹一张确认卡（TYPE_APPLICATION_OVERLAY）。这样后台接收服务不需要拉起 Activity，
 * 也不会在其它 App / 游戏上面抢焦点。
 */
final class LocalSendConfirm {
    private LocalSendConfirm() { }

    static boolean ask(Context c, String alias, int count, long totalBytes, long timeoutMs) {
        if (c == null) return false;
        final Context app = c.getApplicationContext();
        if (!Settings.canDrawOverlays(app)) {
            Logs.w("LocalSendConfirm", "no overlay permission, reject incoming transfer");
            try {
                new Handler(Looper.getMainLooper()).post(new Runnable() {
                    @Override public void run() {
                        try {
                            Toast.makeText(app, "有附近设备想发送文件，请先在设置里允许余白显示悬浮窗再让对方重发", Toast.LENGTH_LONG).show();
                        } catch (Throwable t) { Logs.once("LocalSendConfirm.toast", t); }
                    }
                });
            } catch (Throwable t) { Logs.once("LocalSendConfirm.toastPost", t); }
            return false;
        }
        final CountDownLatch latch = new CountDownLatch(1);
        final AtomicBoolean accepted = new AtomicBoolean(false);
        final AtomicReference<AlertDialog> ref = new AtomicReference<>();
        final Handler main = new Handler(Looper.getMainLooper());
        final Runnable autoDismiss = new Runnable() {
            @Override public void run() {
                AlertDialog d = ref.get();
                if (d != null) {
                    try { d.dismiss(); } catch (Throwable t) { Logs.once("LocalSendConfirm.autoDismiss", t); }
                }
            }
        };
        main.post(new Runnable() {
            @Override public void run() {
                try {
                    String who = alias == null || alias.trim().isEmpty() ? "附近设备" : alias.trim();
                    if (who.length() > 28) who = who.substring(0, 26) + "…";
                    String size = totalBytes <= 0 ? "" : " · " + fmtSize(totalBytes);
                    AlertDialog.Builder b = new AlertDialog.Builder(app, android.R.style.Theme_DeviceDefault_Dialog_Alert);
                    b.setTitle("附近设备想发送文件");
                    b.setMessage(who + " 想发送 " + count + " 个文件" + size + "\n\n接收后会存到 Download/余白投送，并出现在共享文件夹里。");
                    b.setNegativeButton("拒绝", new DialogInterface.OnClickListener() {
                        @Override public void onClick(DialogInterface d, int which) {
                            accepted.set(false);
                            latch.countDown();
                        }
                    });
                    b.setPositiveButton("接收", new DialogInterface.OnClickListener() {
                        @Override public void onClick(DialogInterface d, int which) {
                            accepted.set(true);
                            latch.countDown();
                        }
                    });
                    b.setOnCancelListener(new DialogInterface.OnCancelListener() {
                        @Override public void onCancel(DialogInterface d) {
                            accepted.set(false);
                            latch.countDown();
                        }
                    });
                    AlertDialog d = b.create();
                    d.setCanceledOnTouchOutside(false);
                    if (d.getWindow() != null) {
                        d.getWindow().setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY);
                    }
                    ref.set(d);
                    d.show();
                    main.postDelayed(autoDismiss, Math.max(5000, timeoutMs));
                } catch (Throwable t) {
                    Logs.w("LocalSendConfirm", "show dialog fail", t);
                    accepted.set(false);
                    latch.countDown();
                }
            }
        });
        try {
            boolean done = latch.await(Math.max(5000, timeoutMs) + 1500L, TimeUnit.MILLISECONDS);
            if (!done) {
                main.post(autoDismiss);
                return false;
            }
            return accepted.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            main.post(autoDismiss);
            return false;
        }
    }

    private static String fmtSize(long b) {
        if (b < 1024) return b + " B";
        double k = b / 1024.0;
        if (k < 1024) return String.format(java.util.Locale.US, "%.1f KB", k);
        double m = k / 1024.0;
        if (m < 1024) return String.format(java.util.Locale.US, "%.1f MB", m);
        return String.format(java.util.Locale.US, "%.2f GB", m / 1024.0);
    }
}