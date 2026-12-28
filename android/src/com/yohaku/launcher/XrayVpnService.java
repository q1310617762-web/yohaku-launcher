package com.yohaku.launcher;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Intent;
import android.net.VpnService;
import android.os.Build;
import android.os.ParcelFileDescriptor;
import android.util.Log;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

import libXray.DialerController;
import libXray.LibXray;

/**
 * 余白自己的 VPN 服务：VpnService 建 TUN，把 fd 交给同进程内的 libXray（Go 内核）。
 *
 * 不再启动外部 xray 子进程，也不再打开 v2rayNG / Clash。TUN fd 通过 Xray 配置根部的
 * env.xray.tun.fd 传入；libXray 在进程内运行时可以直接读到。
 */
@SuppressWarnings("deprecation")
public class XrayVpnService extends VpnService {

    private static final String CHANNEL = "yohaku_vpn";
    private static final int NOTIFICATION_ID = 2401;

    private ParcelFileDescriptor tun;
    private Thread worker;
    private Thread monitor;
    private volatile boolean stopping;
    private volatile boolean coreStarted;
    private volatile boolean controllerRegistered;

    private final DialerController dialerController = new DialerController() {
        @Override
        public boolean protectFd(long fd) {
            try {
                return protect((int) fd);
            } catch (Throwable t) {
                Log.w("YohakuVPN", "protectFd failed fd=" + fd, t);
                return false;
            }
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        createChannel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? "" : intent.getAction();
        Log.i("YohakuVPN", "onStartCommand " + action);
        if (VpnManager.ACTION_STOP.equals(action)) {
            stopVpn("已断开");
            return START_NOT_STICKY;
        }
        if (!VpnManager.ACTION_START.equals(action)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (coreStarted || (worker != null && worker.isAlive())) return START_STICKY;

        stopping = false;
        try {
            startForeground(NOTIFICATION_ID, notification("正在连接…", true));
        } catch (Throwable t) {
            Log.e("YohakuVPN", "startForeground failed", t);
            fail("前台服务启动失败：" + messageOf(t));
            return START_NOT_STICKY;
        }
        worker = new Thread(this::connect, "yohaku-vpn-connect");
        worker.start();
        return START_STICKY;
    }

    private void connect() {
        try {
            startVpn();
        } catch (Throwable t) {
            Log.e("YohakuVPN", "startVpn failed", t);
            fail("启动失败：" + messageOf(t));
        }
    }

    private void startVpn() throws Exception {
        String uri = VpnManager.uri(this);
        if (uri.trim().isEmpty()) throw new IllegalException("还没有导入 VPN 节点");

        // Android 的 VpnService 负责建接口、地址、路由与 DNS；Xray 只接管这个 fd 的流量。
        Builder b = new Builder();
        b.setSession("余白 VPN");
        b.setMtu(1500);
        b.addAddress("198.18.0.1", 30);
        b.addRoute("0.0.0.0", 0);
        b.addAddress("fd00:1:fd00:1::1", 120);
        b.addRoute("::", 0);
        b.addDnsServer("1.1.1.1");
        b.addDnsServer("8.8.8.8");
        b.addDnsServer("2606:4700:4700::1111");
        try {
            // 余白自己的上行连接不走 TUN，避免 Xray 的代理流量绕回自己。
            b.addDisallowedApplication(getPackageName());
        } catch (Exception ignored) { Logs.once("XrayVpnService.java:112", ignored); }
        tun = b.establish();
        if (tun == null) throw new IllegalException("系统没有授予 TUN（VPN 权限被拒绝）");
        int fd = tun.getFd();
        Log.i("YohakuVPN", "tun fd " + fd);

        String json = VpnManager.buildConfig(this, fd);
        Log.i("YohakuVPN", "config built " + json.length());
        File dir = new File(getFilesDir(), "xray");
        if (!dir.exists() && !dir.mkdirs()) throw new IllegalException("无法创建配置目录");
        try (FileOutputStream out = new FileOutputStream(new File(dir, "config.json"))) {
            out.write(json.getBytes(StandardCharsets.UTF_8));
            out.flush();
        }

        try {
            if (!controllerRegistered) {
                LibXray.registerDialerController(dialerController);
                controllerRegistered = true;
            }
            // Go 解析器的 DNS 也走物理网络，避免 VPN 激活后解析器被 TUN 带偏。
            LibXray.setDNS(dialerController, "1.1.1.1:53");
        } catch (Throwable t) {
            Log.w("YohakuVPN", "register controller / setDNS failed", t);
        }

        JSONObject payload = new JSONObject();
        payload.put("xrayJson", json);
        String response = invoke("runXray", payload);
        Log.i("YohakuVPN", "runXray response " + response);

        coreStarted = true;
        VpnManager.publishState(this, true, null);
        updateNotification("已连接 · " + safeName(), true);
        startMonitor();
    }

    private String invoke(String method, JSONObject payload) throws Exception {
        JSONObject req = new JSONObject();
        req.put("apiVersion", 3);
        req.put("method", method);
        req.put("payload", payload == null ? new JSONObject() : payload);
        String response = LibXray.invoke(req.toString());
        JSONObject obj = new JSONObject(response == null ? "{}" : response);
        if (!obj.optBoolean("success", false)) {
            String err = obj.optString("error", "");
            if (err.trim().isEmpty()) err = "Xray 内核没有返回成功";
            throw new IllegalException(err);
        }
        return response;
    }

    private void startMonitor() {
        monitor = new Thread(() -> {
            while (!stopping && coreStarted) {
                try {
                    Thread.sleep(2000);
                } catch (InterruptedException e) {
                    return;
                }
                if (stopping || !coreStarted) return;
                try {
                    String resp = invoke("getXrayState", new JSONObject());
                    JSONObject obj = new JSONObject(resp);
                    JSONObject data = obj.optJSONObject("data");
                    boolean running = data != null && data.optBoolean("running", false);
                    if (!running) {
                        fail("Xray 内核已停止");
                        return;
                    }
                } catch (Throwable t) {
                    Log.w("YohakuVPN", "getXrayState failed", t);
                }
            }
        }, "yohaku-vpn-monitor");
        monitor.setDaemon(true);
        monitor.start();
    }

    private void stopVpn(String toastText) {
        stopping = true;
        coreStarted = false;
        try {
            if (controllerRegistered) invoke("stopXray", new JSONObject());
        } catch (Throwable t) {
            Log.w("YohakuVPN", "stopXray failed", t);
        }
        try {
            LibXray.resetDNS();
        } catch (Throwable ignored) { Logs.once("XrayVpnService.java:201", ignored); }
        if (tun != null) {
            try { tun.close(); } catch (Exception ignored) { Logs.once("XrayVpnService.java:203", ignored); }
            tun = null;
        }
        VpnManager.publishState(this, false, null);
        try {
            updateNotification(toastText, false);
            stopForeground(STOP_FOREGROUND_REMOVE);
        } catch (Exception ignored) { Logs.once("XrayVpnService.java:210", ignored); }
        stopSelf();
    }

    private void fail(String message) {
        Log.e("YohakuVPN", "fail: " + message);
        stopping = true;
        coreStarted = false;
        try {
            if (controllerRegistered) invoke("stopXray", new JSONObject());
        } catch (Throwable ignored) { Logs.once("XrayVpnService.java:220", ignored); }
        try {
            LibXray.resetDNS();
        } catch (Throwable ignored) { Logs.once("XrayVpnService.java:223", ignored); }
        if (tun != null) {
            try { tun.close(); } catch (Exception ignored) { Logs.once("XrayVpnService.java:225", ignored); }
            tun = null;
        }
        VpnManager.publishState(this, false, message);
        try {
            updateNotification("未连接 · " + message, false);
        } catch (Exception ignored) { Logs.once("XrayVpnService.java:231", ignored); }
        stopSelf();
    }

    @Override
    public void onRevoke() {
        stopVpn("VPN 权限被系统收回");
    }

    @Override
    public void onDestroy() {
        boolean hadStopped = stopping;
        stopping = true;
        coreStarted = false;
        try {
            if (controllerRegistered) invoke("stopXray", new JSONObject());
        } catch (Throwable ignored) { Logs.once("XrayVpnService.java:247", ignored); }
        try {
            LibXray.resetDNS();
        } catch (Throwable ignored) { Logs.once("XrayVpnService.java:250", ignored); }
        if (tun != null) {
            try { tun.close(); } catch (Exception ignored) { Logs.once("XrayVpnService.java:252", ignored); }
            tun = null;
        }
        // fail()/stopVpn() 已经发布过状态，这里不要用 null 覆盖错误信息
        if (!hadStopped) VpnManager.publishState(this, false, null);
        try {
            stopForeground(STOP_FOREGROUND_REMOVE);
        } catch (Exception ignored) { Logs.once("XrayVpnService.java:259", ignored); }
        super.onDestroy();
    }

    private String safeName() {
        String n = VpnManager.nodeName(this);
        return n == null || n.trim().isEmpty() ? "余白 VPN" : n;
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT < 26) return;
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm == null) return;
        NotificationChannel ch = new NotificationChannel(CHANNEL, "余白 VPN",
                NotificationManager.IMPORTANCE_LOW);
        ch.setDescription("VPN 连接状态");
        ch.setShowBadge(false);
        nm.createNotificationChannel(ch);
    }

    private Notification notification(String text, boolean ongoing) {
        Intent open = new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL)
                : new Notification.Builder(this);
        b.setSmallIcon(android.R.drawable.ic_lock_lock)
                .setContentTitle("余白 VPN")
                .setContentText(text)
                .setContentIntent(pi)
                .setOngoing(ongoing)
                .setOnlyAlertOnce(true)
                .setCategory(Notification.CATEGORY_SERVICE);
        if (Build.VERSION.SDK_INT >= 31) b.setForegroundServiceBehavior(
                Notification.FOREGROUND_SERVICE_IMMEDIATE);
        if (ongoing) {
            Intent stop = new Intent(this, XrayVpnService.class).setAction(VpnManager.ACTION_STOP);
            PendingIntent sp = PendingIntent.getService(this, 1, stop,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            b.addAction(new Notification.Action.Builder(
                    android.R.drawable.ic_menu_close_clear_cancel, "断开", sp).build());
        }
        return b.build();
    }

    private void updateNotification(String text, boolean ongoing) {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) nm.notify(NOTIFICATION_ID, notification(text, ongoing));
    }

    private static String messageOf(Throwable t) {
        String m = t.getMessage();
        if (m == null || m.trim().isEmpty()) m = t.getClass().getSimpleName();
        return TextUtil.clamp(m, 160);
    }

    /** 简单的配置错误，避免把 Android 异常类名暴露到磁贴上 */
    static class IllegalException extends Exception {
        private static final long serialVersionUID = 1L;
        IllegalException(String m) { super(m); }
    }
}
