package com.yohaku.launcher;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.Uri;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.provider.OpenableColumns;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.HttpURLConnection;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.MulticastSocket;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URL;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.cert.Certificate;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import javax.net.ssl.HostnameVerifier;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLPeerUnverifiedException;
import javax.net.ssl.SSLSession;

/**
 * 余白 · 附近互传（LocalSend Protocol v2.2 兼容 + 余白设备之间对等直传）
 *
 * 每台开了「余白投送」的设备同时是客户端和服务端：
 *   · 发现：UDP 组播 224.0.0.167:53317 + 广播兜底，发送 LocalSend announce；
 *           收到 announce 后按协议 POST /api/localsend/v2/register 回登记。
 *   · 接收：HTTPS 服务端（默认 53317，被占用时自动换端口并在 announce 里声明），
 *           实现 /info、/register、/prepare-upload、/upload、/cancel。
 *           首次来的设备用悬浮窗确认一次，接收后记住指纹；支持可选 PIN。
 *   · 发送：HTTPS 客户端，按 LocalSend v2 流程 prepare-upload → 逐个 upload。
 *   · 文件落盘：统一存 Download/余白投送，和电脑端投送共用同一目录与文件管理列表。
 *   · 安全：HTTPS 自签证书 + 证书 DER 的 SHA-256 指纹校验；拒绝路径穿越；.part 临时文件
 *           写完并校验 sha256 后才落进 MediaStore；有 PIN 时 prepare-upload 不带/带错返回 401。
 */
public final class LocalSend {
    private static final String TAG = "LocalSend";
    private static final String PREFS = "yohaku_localsend";
    private static final String K_PIN = "pin";
    private static final String K_TRUSTED = "trusted";
    private static final String ALBUM_DIR = "余白投送";
    private static final int DEFAULT_PORT = 53317;
    private static final String MULTICAST_ADDR = "224.0.0.167";
    private static final int UDP_PORT = 53317;
    private static final String PROTO_VERSION = "2.0";
    private static final String IDENTITY_DIR = "localsend";
    private static final long PEER_TTL_MS = 30_000L;
    private static final long SESSION_TTL_MS = 180_000L;
    private static final long MAX_JSON_BODY = 8 * 1024 * 1024L;

    private static LocalSend sInst;
    private static volatile SSLContext sClientSsl;

    private final Context app;
    private final SharedPreferences prefs;
    private final Object startLock = new Object();
    private final Object sessionLock = new Object();
    private final Map<String, Peer> peers = new ConcurrentHashMap<>();
    private final Set<String> trusted = Collections.synchronizedSet(new HashSet<String>());

    private volatile boolean running = false;
    private volatile int serverPort = DEFAULT_PORT;
    private volatile String fingerprint = "";

    private SSLContext serverSsl;
    private ServerSocket serverSocket;
    private MulticastSocket multicastSocket;
    private WifiManager.MulticastLock multicastLock;
    private ExecutorService pool;
    private Thread serverThread;
    private Thread discoverThread;
    private Thread announceThread;
    private volatile long scanBoostUntil = 0L;
    private volatile long lastAnnounceAt = 0L;
    private final Object announceLock = new Object();

    private Session activeSession;

    /** 附近设备（内存里按指纹去重；lastSeen 由 announce / register 刷新）。 */
    public static final class Peer {
        public String alias = "附近设备";
        public String deviceModel = "";
        public String deviceType = "mobile";
        public String fingerprint = "";
        public String protocol = "https";
        public String host = "";
        public int port = DEFAULT_PORT;
        public boolean download = false;
        public long lastSeen = 0L;

        public String key() {
            String fp = LocalSendCrypto.normalizeFingerprint(fingerprint);
            return fp.isEmpty() ? (host + ":" + port) : fp;
        }

        public String displayName() {
            String a = alias == null ? "" : alias.trim();
            if (a.isEmpty()) a = host;
            return a;
        }
    }

    /** 发送端收到 401：对方需要 PIN，UI 弹出输入后可以带 pin 重试。 */
    public static class PinRequiredException extends Exception {
        private static final long serialVersionUID = 1L;
        public PinRequiredException(String msg) { super(msg); }
    }

    public interface Progress {
        void onProgress(int index, int total, String name, long sent, long totalBytes);
    }

    private static final class RxFile {
        String id;
        String name;
        String mime;
        String sha256;
        String token;
        long size = -1;
        boolean done = false;
    }

    private static final class Session {
        String id;
        String peerIp;
        String peerAlias;
        String dir;
        long createdAt;
        final Map<String, RxFile> files = new HashMap<>();
        final List<String> receivedNames = new ArrayList<>();
        Uri apkUri;
        String apkName = "";
        int remaining = 0;
    }

    private static final class HttpResult {
        int code;
        String text = "";
    }

    private static final class HttpHead {
        String method = "";
        String target = "";
        String path = "";
        final Map<String, String> query = new HashMap<>();
        final Map<String, String> headers = new HashMap<>();
        long contentLength = -1;
    }

    private static final class SendFile {
        Uri uri;
        String name;
        long size;
        String mime;
        String sha256 = "";
    }

    private LocalSend(Context c) {
        app = c.getApplicationContext();
        prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        loadTrusted();
    }

    public static synchronized void start(Context c) {
        if (c == null) return;
        if (sInst == null) sInst = new LocalSend(c);
        sInst.startInstance();
    }

    public static synchronized void stop(Context c) {
        if (sInst != null) sInst.stopInstance();
    }

    public static void scan(Context c) {
        if (c == null) return;
        start(c);
        LocalSend s = sInst;
        if (s != null) {
            // 附近互传/选设备窗口打开期间 1s 一次广播，快速发现刚上线的设备或对端转圈；
            // 平时 5s 一次即可（省电，同时 30s peer TTL 仍允许漏掉几次公告）。
            s.scanBoostUntil = android.os.SystemClock.elapsedRealtime() + 15000L;
            synchronized (s.announceLock) {
                try { s.announceLock.notifyAll(); } catch (Throwable t) { Logs.once("LocalSend.java:scanWake", t); }
            }
            s.announceNow();
        }
    }

    public static boolean isRunning() {
        return sInst != null && sInst.running;
    }

    public static String selfAlias(Context c) {
        return deviceAlias(c);
    }

    public static List<Peer> peers() {
        LocalSend s = sInst;
        if (s == null) return new ArrayList<>();
        return s.peerSnapshot();
    }

    public static boolean hasPin(Context c) {
        if (c == null) return false;
        String p = c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(K_PIN, "");
        return p != null && !p.trim().isEmpty();
    }

    public static void setPin(Context c, String pin) {
        if (c == null) return;
        String p = pin == null ? "" : pin.trim();
        if (p.length() > 12) p = p.substring(0, 12);
        c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(K_PIN, p).apply();
    }

    private String pin() {
        String p = prefs.getString(K_PIN, "");
        return p == null ? "" : p.trim();
    }

    private void loadTrusted() {
        trusted.clear();
        try {
            String raw = prefs.getString(K_TRUSTED, "");
            if (raw != null && !raw.isEmpty()) {
                JSONArray a = new JSONArray(raw);
                for (int i = 0; i < a.length(); i++) {
                    String fp = LocalSendCrypto.normalizeFingerprint(a.optString(i, ""));
                    if (fp.length() == 64) trusted.add(fp);
                }
            }
        } catch (Throwable t) {
            Logs.once("LocalSend.java:loadTrusted", t);
        }
    }

    private boolean isTrusted(String fp) {
        String n = LocalSendCrypto.normalizeFingerprint(fp);
        return n.length() == 64 && trusted.contains(n);
    }

    private void trust(String fp) {
        String n = LocalSendCrypto.normalizeFingerprint(fp);
        if (n.length() != 64) return;
        if (!trusted.add(n)) return;
        try {
            JSONArray a = new JSONArray();
            synchronized (trusted) {
                for (String s : trusted) a.put(s);
            }
            prefs.edit().putString(K_TRUSTED, a.toString()).apply();
        } catch (Throwable t) {
            Logs.once("LocalSend.java:trustSave", t);
        }
    }

    private static String deviceAlias(Context c) {
        String m = "";
        try { m = Build.MODEL == null ? "" : Build.MODEL.trim(); } catch (Throwable t) { m = ""; }
        if (m.isEmpty()) m = "余白设备";
        return m.length() > 32 ? m.substring(0, 32) : m;
    }

    private static String deviceModel() {
        String man = Build.MANUFACTURER == null ? "" : Build.MANUFACTURER.trim();
        String mod = Build.MODEL == null ? "" : Build.MODEL.trim();
        if (man.isEmpty()) return mod;
        if (mod.isEmpty() || mod.toLowerCase(Locale.US).startsWith(man.toLowerCase(Locale.US))) return mod;
        return man + " " + mod;
    }

    // ------------------------------------------------------------------ 生命周期

    private void startInstance() {
        synchronized (startLock) {
            if (running) return;
            if (!DropFlash.enabled(app)) {
                Logs.d(TAG, "start skipped: drop disabled");
                return;
            }
            try {
                ensureIdentity();
            } catch (Throwable t) {
                Logs.w(TAG, "identity init fail", t);
                return;
            }
            running = true;
            pool = new ThreadPoolExecutor(0, 32, 45L, TimeUnit.SECONDS, new SynchronousQueue<Runnable>(),
                    new ThreadFactory() {
                        private final AtomicInteger seq = new AtomicInteger(1);
                        @Override public Thread newThread(Runnable r) {
                            Thread t = new Thread(r, "yohaku-ls-" + seq.getAndIncrement());
                            t.setDaemon(true);
                            return t;
                        }
                    });
            startServer();
            if (!running) {
                try { if (pool != null) pool.shutdownNow(); } catch (Throwable t) { Logs.once("LocalSend.java:poolStopFail", t); }
                pool = null;
                return;
            }
            startDiscovery();
            Logs.d(TAG, "started · port=" + serverPort + " fp=" + shortFp(fingerprint));
        }
    }

    private void stopInstance() {
        synchronized (startLock) {
            if (!running) return;
            running = false;
            try { if (serverSocket != null) serverSocket.close(); } catch (Throwable t) { Logs.once("LocalSend.java:closeSrv", t); }
            serverSocket = null;
            try { if (multicastSocket != null) multicastSocket.close(); } catch (Throwable t) { Logs.once("LocalSend.java:closeUdp", t); }
            multicastSocket = null;
            try { if (multicastLock != null && multicastLock.isHeld()) multicastLock.release(); } catch (Throwable t) { Logs.once("LocalSend.java:lockRel", t); }
            multicastLock = null;
            try { if (pool != null) pool.shutdownNow(); } catch (Throwable t) { Logs.once("LocalSend.java:poolStop", t); }
            pool = null;
            synchronized (sessionLock) {
                if (activeSession != null) cleanupSession(activeSession);
                activeSession = null;
            }
            try { if (discoverThread != null) discoverThread.interrupt(); } catch (Throwable t) { Logs.once("LocalSend.java:disInt", t); }
            try { if (announceThread != null) announceThread.interrupt(); } catch (Throwable t) { Logs.once("LocalSend.java:annInt", t); }
            Logs.d(TAG, "stopped");
        }
    }

    private void ensureIdentity() throws Exception {
        if (serverSsl != null && !fingerprint.isEmpty()) return;
        File dir = new File(app.getFilesDir(), IDENTITY_DIR);
        if (!dir.exists() && !dir.mkdirs()) throw new IOException("mkdir identity failed");
        File certFile = new File(dir, "cert.der");
        File keyFile = new File(dir, "key.der");
        PrivateKey priv = null;
        X509Certificate cert = null;
        try {
            if (certFile.isFile() && keyFile.isFile()) {
                byte[] certDer = readFile(certFile);
                byte[] keyDer = readFile(keyFile);
                cert = LocalSendCrypto.parseCert(certDer);
                priv = LocalSendCrypto.parsePrivateKey(keyDer);
                // 简单确认证书公钥与私钥是一对：用私钥签一段随机数据再用证书验签
                byte[] probe = "yohaku-localsend-identity".getBytes("UTF-8");
                java.security.Signature sg = java.security.Signature.getInstance("SHA256withRSA");
                sg.initSign(priv);
                sg.update(probe);
                byte[] sig = sg.sign();
                java.security.Signature vf = java.security.Signature.getInstance("SHA256withRSA");
                vf.initVerify(cert.getPublicKey());
                vf.update(probe);
                if (!vf.verify(sig)) throw new IOException("identity key mismatch");
            }
        } catch (Throwable t) {
            Logs.w(TAG, "regen identity: " + t);
            priv = null;
            cert = null;
        }
        if (priv == null || cert == null) {
            java.security.KeyPair kp = LocalSendCrypto.generateRsaKeyPair();
            byte[] der = LocalSendCrypto.buildSelfSignedCert(kp, "Yohaku LocalSend");
            cert = LocalSendCrypto.parseCert(der);
            priv = kp.getPrivate();
            writeFile(certFile, der);
            writeFile(keyFile, priv.getEncoded());
        }
        fingerprint = LocalSendCrypto.sha256Hex(cert.getEncoded());
        serverSsl = LocalSendCrypto.serverContext(priv, cert);
    }

    private static byte[] readFile(File f) throws IOException {
        FileInputStream in = new FileInputStream(f);
        try {
            ByteArrayOutputStream bo = new ByteArrayOutputStream((int) Math.min(f.length(), 64 * 1024));
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            return bo.toByteArray();
        } finally {
            try { in.close(); } catch (Throwable t) { Logs.once("LocalSend.java:readClose", t); }
        }
    }

    private static void writeFile(File f, byte[] data) throws IOException {
        File tmp = new File(f.getParentFile(), f.getName() + ".tmp");
        FileOutputStream out = new FileOutputStream(tmp);
        try {
            out.write(data);
            out.flush();
        } finally {
            try { out.close(); } catch (Throwable t) { Logs.once("LocalSend.java:writeClose", t); }
        }
        if (f.exists() && !f.delete()) Logs.w(TAG, "delete old file fail " + f);
        if (!tmp.renameTo(f)) throw new IOException("rename identity fail");
    }

    private static String shortFp(String fp) {
        if (fp == null) return "";
        return fp.length() <= 12 ? fp : fp.substring(0, 12);
    }

    private synchronized SSLContext clientSsl() throws Exception {
        if (sClientSsl == null) sClientSsl = LocalSendCrypto.trustAllContext();
        return sClientSsl;
    }

    // ------------------------------------------------------------------ 设备信息 JSON

    private JSONObject infoJson(boolean announce) throws Exception {
        JSONObject o = new JSONObject();
        o.put("alias", deviceAlias(app));
        o.put("version", PROTO_VERSION);
        o.put("deviceModel", deviceModel());
        o.put("deviceType", "mobile");
        o.put("fingerprint", fingerprint);
        o.put("port", serverPort);
        o.put("protocol", "https");
        o.put("download", false);
        if (announce) o.put("announce", true);
        return o;
    }

    private JSONObject registerResponseJson() throws Exception {
        JSONObject o = infoJson(false);
        o.remove("port");
        o.remove("protocol");
        return o;
    }

    // ------------------------------------------------------------------ 发现（UDP 组播 + 广播兜底）

    private void startDiscovery() {
        // MulticastLock：部分手机（华为/小米/OPPO）不加锁会过滤组播包
        try {
            WifiManager wm = (WifiManager) app.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wm != null) {
                multicastLock = wm.createMulticastLock("yohaku-localsend");
                multicastLock.setReferenceCounted(false);
                multicastLock.acquire();
            }
        } catch (Throwable t) {
            Logs.w(TAG, "multicast lock fail: " + t);
        }
        try {
            MulticastSocket ms = new MulticastSocket(null);
            ms.setReuseAddress(true);
            ms.setBroadcast(true);
            ms.bind(new InetSocketAddress(UDP_PORT));
            ms.setSoTimeout(1200);
            try {
                ms.joinGroup(InetAddress.getByName(MULTICAST_ADDR));
            } catch (Throwable t) {
                Logs.w(TAG, "join multicast fail: " + t);
            }
            multicastSocket = ms;
        } catch (Throwable t) {
            Logs.w(TAG, "udp bind fail: " + t);
            multicastSocket = null;
        }

        discoverThread = new Thread(new Runnable() {
            @Override public void run() { discoverLoop(); }
        }, "yohaku-ls-discover");
        discoverThread.setDaemon(true);
        discoverThread.start();

        announceThread = new Thread(new Runnable() {
            @Override public void run() {
                announceNow();
                while (running) {
                    long now = android.os.SystemClock.elapsedRealtime();
                    long interval = now < scanBoostUntil ? 1000L : 5000L;
                    long wait = interval - (now - lastAnnounceAt);
                    if (wait > 0) {
                        synchronized (announceLock) {
                            try { announceLock.wait(wait); } catch (InterruptedException e) { break; }
                        }
                        continue;
                    }
                    announceNow();
                }
            }
        }, "yohaku-ls-announce");
        announceThread.setDaemon(true);
        announceThread.start();
    }

    private void announceNow() {
        ExecutorService p = pool;
        if (p == null) return;
        try {
            p.execute(new Runnable() {
                @Override public void run() { sendAnnounce(); }
            });
        } catch (Throwable t) {
            Logs.once("LocalSend.java:annExec", t);
        }
    }

    private void sendAnnounce() {
        MulticastSocket ms = multicastSocket;
        if (ms == null || !running) return;
        lastAnnounceAt = android.os.SystemClock.elapsedRealtime();
        try {
            byte[] data = infoJson(true).toString().getBytes("UTF-8");
            for (InetAddress addr : announceTargets()) {
                try {
                    ms.send(new DatagramPacket(data, data.length, addr, UDP_PORT));
                } catch (Throwable t) {
                    Logs.once("LocalSend.java:annSend:" + addr, t);
                }
            }
            Logs.d(TAG, "announce sent");
        } catch (Throwable t) {
            Logs.once("LocalSend.java:announce", t);
        }
    }

    private List<InetAddress> announceTargets() {
        List<InetAddress> out = new ArrayList<>();
        try { out.add(InetAddress.getByName(MULTICAST_ADDR)); } catch (Throwable t) { Logs.once("LocalSend.java:mcastAddr", t); }
        try { out.add(InetAddress.getByName("255.255.255.255")); } catch (Throwable t) { Logs.once("LocalSend.java:bcastAddr", t); }
        try {
            ConnectivityManager cm = (ConnectivityManager) app.getSystemService(Context.CONNECTIVITY_SERVICE);
            Network net = cm == null ? null : cm.getActiveNetwork();
            LinkProperties lp = net == null ? null : cm.getLinkProperties(net);
            if (lp != null) {
                for (LinkAddress la : lp.getLinkAddresses()) {
                    InetAddress a = la.getAddress();
                    if (!(a instanceof Inet4Address) || a.isLoopbackAddress()) continue;
                    byte[] ab = a.getAddress();
                    if ((ab[0] & 0xFF) == 127) continue;
                    byte[] bc = new byte[]{ab[0], ab[1], ab[2], (byte) 0xFF};
                    InetAddress b = InetAddress.getByAddress(bc);
                    if (!out.contains(b)) out.add(b);
                }
            }
        } catch (Throwable t) {
            Logs.once("LocalSend.java:subnetBc", t);
        }
        return out;
    }

    private void discoverLoop() {
        byte[] buf = new byte[8192];
        while (running) {
            MulticastSocket ms = multicastSocket;
            if (ms == null) break;
            try {
                DatagramPacket p = new DatagramPacket(buf, buf.length);
                ms.receive(p);
                String s = new String(p.getData(), p.getOffset(), p.getLength(), "UTF-8").trim();
                if (!s.startsWith("{")) continue;
                final JSONObject o = new JSONObject(s);
                String fp = LocalSendCrypto.normalizeFingerprint(o.optString("fingerprint", ""));
                if (fp.isEmpty() || fp.equals(fingerprint)) continue;
                final String ip = p.getAddress().getHostAddress();
                final int replyPort = p.getPort();
                final Peer peer = peerFromInfo(o, ip, o.optInt("port", DEFAULT_PORT));
                if (peer == null) continue;
                rememberPeer(peer);
                final boolean announce = o.optBoolean("announce", false);
                if (announce) {
                    ExecutorService ps = pool;
                    if (ps != null) {
                        ps.execute(new Runnable() {
                            @Override public void run() {
                                boolean ok = registerWithPeer(peer);
                                if (!ok) sendUdpReply(peer, replyPort);
                            }
                        });
                    }
                }
            } catch (java.net.SocketTimeoutException e) {
                // 正常轮询超时：继续下一轮
            } catch (Throwable t) {
                if (running) Logs.once("LocalSend.java:discoverLoop", t);
            }
        }
    }

    private void sendUdpReply(Peer peer, int port) {
        MulticastSocket ms = multicastSocket;
        if (ms == null) return;
        try {
            JSONObject o = infoJson(false);
            o.put("announce", false);
            byte[] b = o.toString().getBytes("UTF-8");
            InetAddress addr = InetAddress.getByName(peer.host);
            ms.send(new DatagramPacket(b, b.length, addr, port > 0 ? port : UDP_PORT));
        } catch (Throwable t) {
            Logs.once("LocalSend.java:udpReply", t);
        }
    }

    private Peer peerFromInfo(JSONObject o, String host, int fallbackPort) {
        if (o == null) return null;
        String fp = LocalSendCrypto.normalizeFingerprint(o.optString("fingerprint", ""));
        if (fp.isEmpty() || fp.equals(fingerprint)) return null;
        Peer p = new Peer();
        p.fingerprint = fp;
        p.alias = o.optString("alias", host);
        p.deviceModel = o.optString("deviceModel", "");
        p.deviceType = o.optString("deviceType", "mobile");
        p.protocol = "http".equalsIgnoreCase(o.optString("protocol", "https")) ? "http" : "https";
        p.port = o.optInt("port", fallbackPort > 0 ? fallbackPort : DEFAULT_PORT);
        if (p.port <= 0 || p.port > 65535) p.port = DEFAULT_PORT;
        p.host = host;
        p.download = o.optBoolean("download", false);
        p.lastSeen = System.currentTimeMillis();
        return p;
    }

    private void rememberPeer(Peer p) {
        if (p == null || p.host == null || p.host.isEmpty()) return;
        String fp = LocalSendCrypto.normalizeFingerprint(p.fingerprint);
        if (fp.isEmpty() || fp.equals(fingerprint)) return;
        p.fingerprint = fp;
        p.lastSeen = System.currentTimeMillis();
        Peer old = peers.get(p.key());
        if (old != null) {
            // 端口 / 协议变化也要更新
            old.alias = p.alias;
            old.deviceModel = p.deviceModel;
            old.deviceType = p.deviceType;
            old.protocol = p.protocol;
            old.host = p.host;
            old.port = p.port;
            old.download = p.download;
            old.lastSeen = p.lastSeen;
        } else {
            peers.put(p.key(), p);
        }
    }

    private List<Peer> peerSnapshot() {
        long now = System.currentTimeMillis();
        List<Peer> out = new ArrayList<>();
        for (Iterator<Map.Entry<String, Peer>> it = peers.entrySet().iterator(); it.hasNext(); ) {
            Peer p = it.next().getValue();
            if (p == null || now - p.lastSeen > PEER_TTL_MS) {
                it.remove();
                continue;
            }
            out.add(p);
        }
        Collections.sort(out, new Comparator<Peer>() {
            @Override public int compare(Peer a, Peer b) {
                return Long.compare(b.lastSeen, a.lastSeen);
            }
        });
        return out;
    }

    // ------------------------------------------------------------------ HTTPS 客户端

    private HttpURLConnection openConnection(Peer peer, String method, String path, int readTimeoutMs) throws Exception {
        if (peer == null || peer.host == null || peer.host.isEmpty()) throw new IOException("设备地址为空");
        String host = peer.host;
        if (host.contains(":") && !host.startsWith("[")) host = "[" + host + "]";
        String scheme = "http".equalsIgnoreCase(peer.protocol) ? "http" : "https";
        URL u = new URL(scheme + "://" + host + ":" + peer.port + path);
        HttpURLConnection conn = (HttpURLConnection) u.openConnection();
        if (conn instanceof HttpsURLConnection) {
            HttpsURLConnection hc = (HttpsURLConnection) conn;
            hc.setSSLSocketFactory(clientSsl().getSocketFactory());
            hc.setHostnameVerifier(new HostnameVerifier() {
                @Override public boolean verify(String hostname, SSLSession session) { return true; }
            });
        }
        conn.setConnectTimeout(3500);
        conn.setReadTimeout(readTimeoutMs);
        conn.setInstanceFollowRedirects(false);
        conn.setRequestMethod(method);
        conn.setRequestProperty("Accept", "application/json");
        return conn;
    }

    private void verifyPeerFingerprint(HttpURLConnection conn, Peer peer) throws Exception {
        if (!(conn instanceof HttpsURLConnection)) return;
        Certificate[] certs = ((HttpsURLConnection) conn).getServerCertificates();
        if (certs == null || certs.length == 0) throw new SSLPeerUnverifiedException("对方没有证书");
        String got = LocalSendCrypto.sha256Hex(certs[0].getEncoded());
        String want = LocalSendCrypto.normalizeFingerprint(peer.fingerprint);
        if (want.length() == 64 && !want.equals(got)) {
            throw new SSLPeerUnverifiedException("证书指纹不一致，已中止连接");
        }
    }

    private HttpResult requestJson(Peer peer, String method, String path, JSONObject body) throws Exception {
        byte[] payload = body == null ? null : body.toString().getBytes("UTF-8");
        HttpURLConnection conn = openConnection(peer, method, path, 45000);
        try {
            if (payload != null) {
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                conn.setFixedLengthStreamingMode(payload.length);
            }
            conn.connect();
            verifyPeerFingerprint(conn, peer);
            if (payload != null) {
                OutputStream out = conn.getOutputStream();
                try {
                    out.write(payload);
                    out.flush();
                } finally {
                    try { out.close(); } catch (Throwable t) { Logs.once("LocalSend.java:reqOut", t); }
                }
            }
            HttpResult r = new HttpResult();
            r.code = conn.getResponseCode();
            InputStream in = r.code >= 400 ? conn.getErrorStream() : conn.getInputStream();
            r.text = readText(in, 1024 * 1024);
            return r;
        } finally {
            conn.disconnect();
        }
    }

    private HttpResult uploadFile(Peer peer, String path, SendFile sf, final int index, final int total, final Progress cb) throws Exception {
        HttpURLConnection conn = openConnection(peer, "POST", path, 120000);
        InputStream in = null;
        try {
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/octet-stream");
            if (sf.size > Integer.MAX_VALUE - 8) conn.setChunkedStreamingMode(64 * 1024);
            else conn.setFixedLengthStreamingMode((int) sf.size);
            conn.connect();
            verifyPeerFingerprint(conn, peer);
            OutputStream out = conn.getOutputStream();
            in = app.getContentResolver().openInputStream(sf.uri);
            if (in == null) throw new IOException("无法读取文件: " + sf.name);
            byte[] buf = new byte[64 * 1024];
            long sent = 0L;
            long lastCb = 0L;
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                sent += n;
                long now = System.currentTimeMillis();
                if (cb != null && (now - lastCb >= 120 || sent >= sf.size)) {
                    lastCb = now;
                    cb.onProgress(index, total, sf.name, sent, sf.size);
                }
            }
            out.flush();
            try { out.close(); } catch (Throwable t) { Logs.once("LocalSend.java:upOutClose", t); }
            HttpResult r = new HttpResult();
            r.code = conn.getResponseCode();
            InputStream err = r.code >= 400 ? conn.getErrorStream() : conn.getInputStream();
            r.text = readText(err, 256 * 1024);
            return r;
        } finally {
            if (in != null) try { in.close(); } catch (Throwable t) { Logs.once("LocalSend.java:upInClose", t); }
            conn.disconnect();
        }
    }

    private boolean registerWithPeer(final Peer peer) {
        try {
            HttpResult r = requestJson(peer, "POST", "/api/localsend/v2/register", infoJson(false));
            if (r.code != 200 || r.text.isEmpty()) return false;
            JSONObject o = new JSONObject(r.text);
            Peer resp = peerFromInfo(o, peer.host, peer.port);
            if (resp != null) {
                resp.protocol = peer.protocol;
                resp.port = peer.port;
                rememberPeer(resp);
            }
            return true;
        } catch (Throwable t) {
            Logs.once("LocalSend.java:registerPeer", t);
            return false;
        }
    }

    private static String readText(InputStream in, int maxBytes) {
        if (in == null) return "";
        try {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                if (bo.size() + n > maxBytes) break;
                bo.write(buf, 0, n);
            }
            return new String(bo.toByteArray(), "UTF-8");
        } catch (Throwable t) {
            Logs.once("LocalSend.java:readText", t);
            return "";
        } finally {
            try { in.close(); } catch (Throwable t) { Logs.once("LocalSend.java:readTextClose", t); }
        }
    }

    // ------------------------------------------------------------------ 发送入口

    /**
     * 把若干 content:// 文件按 LocalSend v2 发给附近设备。
     * 阻塞方法，调用方放在后台线程；progress 回调在后台线程。
     */
    public static int send(Context c, Peer peer, List<Uri> uris, String pin, Progress progress) throws Exception {
        LocalSend s = sInst;
        if (s == null) {
            start(c);
            s = sInst;
        }
        if (s == null) throw new IOException("余白投送未开启，附近互传服务不可用");
        if (peer == null) throw new IOException("没有选择设备");
        if (uris == null || uris.isEmpty()) throw new IOException("没有选择文件");
        return s.doSend(peer, uris, pin, progress);
    }

    private int doSend(Peer peer, List<Uri> uris, String pin, Progress progress) throws Exception {
        List<SendFile> files = new ArrayList<>();
        for (Uri uri : uris) {
            SendFile sf = resolveUri(uri);
            if (sf != null) files.add(sf);
        }
        if (files.isEmpty()) throw new IOException("选中的文件无法读取");
        final int total = files.size();
        JSONObject filesObj = new JSONObject();
        for (int i = 0; i < total; i++) {
            SendFile sf = files.get(i);
            JSONObject meta = new JSONObject();
            String id = String.valueOf(i);
            meta.put("id", id);
            meta.put("fileName", sf.name);
            meta.put("size", sf.size);
            meta.put("fileType", sf.mime);
            if (!sf.sha256.isEmpty()) meta.put("sha256", sf.sha256);
            filesObj.put(id, meta);
        }
        JSONObject req = new JSONObject();
        req.put("info", infoJson(false));
        req.put("files", filesObj);
        String q = "";
        if (pin != null && !pin.trim().isEmpty()) q = "?pin=" + urlEnc(pin.trim());
        HttpResult prep = requestJson(peer, "POST", "/api/localsend/v2/prepare-upload" + q, req);
        if (prep.code == 401) throw new PinRequiredException("对方设置了 PIN，请输入后重试");
        if (prep.code == 204) return 0;
        if (prep.code == 403) throw new IOException("对方拒绝了接收");
        if (prep.code == 409) throw new IOException("对方正在接收其它设备发来的文件，请稍后再试");
        if (prep.code == 429) throw new IOException("对方请求太频繁，请稍后再试");
        if (prep.code != 200) throw new IOException("对方没有接受发送（HTTP " + prep.code + "）");
        JSONObject resp = new JSONObject(prep.text);
        String sessionId = resp.optString("sessionId", "");
        JSONObject tokens = resp.optJSONObject("files");
        if (sessionId.isEmpty() || tokens == null) throw new IOException("对方返回的数据不完整");
        int sentFiles = 0;
        try {
            for (int i = 0; i < total; i++) {
                String id = String.valueOf(i);
                String token = tokens.optString(id, "");
                if (token.isEmpty()) continue;
                SendFile sf = files.get(i);
                String path = "/api/localsend/v2/upload?sessionId=" + urlEnc(sessionId)
                        + "&fileId=" + urlEnc(id) + "&token=" + urlEnc(token);
                HttpResult up = uploadFile(peer, path, sf, i + 1, total, progress);
                if (up.code == 422) throw new IOException("文件校验失败：" + sf.name);
                if (up.code != 200) throw new IOException("发送失败：" + sf.name + "（HTTP " + up.code + "）");
                sentFiles++;
            }
        } catch (Exception e) {
            try {
                requestJson(peer, "POST", "/api/localsend/v2/cancel?sessionId=" + urlEnc(sessionId), null);
            } catch (Throwable t) {
                Logs.once("LocalSend.java:cancelAfterFail", t);
            }
            throw e;
        }
        return sentFiles;
    }

    private SendFile resolveUri(Uri uri) {
        if (uri == null) return null;
        SendFile sf = new SendFile();
        sf.uri = uri;
        sf.name = "文件";
        sf.size = -1;
        sf.mime = "application/octet-stream";
        Cursor cur = null;
        try {
            cur = app.getContentResolver().query(uri, new String[]{
                    OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE
            }, null, null, null);
            if (cur != null && cur.moveToFirst()) {
                String dn = cur.getString(0);
                long sz = cur.isNull(1) ? -1 : cur.getLong(1);
                if (dn != null && !dn.trim().isEmpty()) sf.name = dn;
                if (sz >= 0) sf.size = sz;
            }
        } catch (Throwable t) {
            Logs.once("LocalSend.java:resolveQuery", t);
        } finally {
            if (cur != null) try { cur.close(); } catch (Throwable t) { Logs.once("LocalSend.java:resolveCur", t); }
        }
        try { sf.mime = app.getContentResolver().getType(uri); } catch (Throwable t) { Logs.once("LocalSend.java:resolveType", t); }
        if (sf.mime == null || sf.mime.isEmpty()) sf.mime = mimeOf(sf.name);
        // 有些文件管理器不给 SIZE：拷到缓存确认；正常 MediaStore/文档 URI 都有大小
        if (sf.size < 0) {
            try {
                File tmp = new File(app.getCacheDir(), "ls_size_probe_" + System.nanoTime());
                InputStream in = app.getContentResolver().openInputStream(uri);
                if (in == null) return null;
                FileOutputStream out = new FileOutputStream(tmp);
                long n = copy(in, out, null);
                try { out.close(); } catch (Throwable t) { Logs.once("LocalSend.java:probeOut", t); }
                try { in.close(); } catch (Throwable t) { Logs.once("LocalSend.java:probeIn", t); }
                sf.size = n;
                if (tmp.exists() && !tmp.delete()) Logs.once("LocalSend.java:probeDel", new IOException("delete probe fail"));
            } catch (Throwable t) {
                Logs.w(TAG, "size probe fail: " + t);
                return null;
            }
        }
        try {
            sf.sha256 = sha256OfUri(uri);
        } catch (Throwable t) {
            Logs.once("LocalSend.java:shaUri", t);
            sf.sha256 = "";
        }
        return sf;
    }

    private String sha256OfUri(Uri uri) throws Exception {
        InputStream in = app.getContentResolver().openInputStream(uri);
        if (in == null) return "";
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
            byte[] d = md.digest();
            StringBuilder sb = new StringBuilder(d.length * 2);
            for (byte b : d) sb.append(String.format(Locale.US, "%02x", b & 0xFF));
            return sb.toString();
        } finally {
            try { in.close(); } catch (Throwable t) { Logs.once("LocalSend.java:shaClose", t); }
        }
    }

    private static long copy(InputStream in, OutputStream out, MessageDigest md) throws IOException {
        byte[] buf = new byte[64 * 1024];
        long total = 0;
        int n;
        while ((n = in.read(buf)) > 0) {
            out.write(buf, 0, n);
            if (md != null) md.update(buf, 0, n);
            total += n;
        }
        out.flush();
        return total;
    }

    // ------------------------------------------------------------------ HTTPS 服务端

    private void startServer() {
        try {
            int bound = -1;
            ServerSocket chosen = null;
            for (int p = DEFAULT_PORT; p < DEFAULT_PORT + 20; p++) {
                ServerSocket ss = null;
                try {
                    ss = serverSsl.getServerSocketFactory().createServerSocket();
                    ss.setReuseAddress(true);
                    ss.bind(new InetSocketAddress(p), 24);
                    bound = p;
                    chosen = ss;
                    break;
                } catch (Throwable t) {
                    Logs.once("LocalSend.java:bind:" + p, t);
                    if (ss != null) try { ss.close(); } catch (Throwable t2) { Logs.once("LocalSend.java:bindClose", t2); }
                }
            }
            if (bound < 0 || chosen == null) throw new IOException("no free port near " + DEFAULT_PORT);
            serverPort = bound;
            serverSocket = chosen;
        } catch (Throwable t) {
            Logs.w(TAG, "server bind fail", t);
            running = false;
            return;
        }
        serverThread = new Thread(new Runnable() {
            @Override public void run() { acceptLoop(); }
        }, "yohaku-ls-server");
        serverThread.setDaemon(true);
        serverThread.start();
    }

    private void acceptLoop() {
        while (running) {
            ServerSocket ss = serverSocket;
            if (ss == null) break;
            try {
                final Socket sock = ss.accept();
                ExecutorService p = pool;
                if (p == null) {
                    try { sock.close(); } catch (Throwable t) { Logs.once("LocalSend.java:accNoPoolClose", t); }
                    break;
                }
                p.execute(new Runnable() {
                    @Override public void run() { handleClient(sock); }
                });
            } catch (Throwable t) {
                if (running) Logs.once("LocalSend.java:accept", t);
            }
        }
    }

    private void handleClient(Socket sock) {
        try {
            sock.setSoTimeout(120000);
            BufferedInputStream in = new BufferedInputStream(sock.getInputStream());
            OutputStream out = sock.getOutputStream();
            HttpHead h = readHead(in);
            if (h == null) return;
            String ip = sock.getInetAddress() == null ? "" : sock.getInetAddress().getHostAddress();
            String path = h.path;
            if ("/api/localsend/v2/info".equals(path) && "GET".equals(h.method)) {
                sendJson(out, 200, registerResponseJson());
                return;
            }
            if ("/api/localsend/v2/register".equals(path) && "POST".equals(h.method)) {
                byte[] body = readBody(in, h);
                JSONObject o = body == null || body.length == 0 ? null : new JSONObject(new String(body, "UTF-8"));
                if (o != null) {
                    Peer p = peerFromInfo(o, ip, o.optInt("port", DEFAULT_PORT));
                    if (p != null) p.protocol = "http".equalsIgnoreCase(o.optString("protocol", "https")) ? "http" : "https";
                    if (p != null) rememberPeer(p);
                }
                sendJson(out, 200, registerResponseJson());
                return;
            }
            if ("/api/localsend/v2/prepare-upload".equals(path) && "POST".equals(h.method)) {
                handlePrepareUpload(in, out, h, ip);
                return;
            }
            if ("/api/localsend/v2/upload".equals(path) && "POST".equals(h.method)) {
                handleUpload(in, out, h, ip);
                return;
            }
            if ("/api/localsend/v2/cancel".equals(path) && "POST".equals(h.method)) {
                handleCancel(out, h);
                return;
            }
            sendEmpty(out, 404);
        } catch (Throwable t) {
            Logs.w(TAG, "client handle fail: " + t);
        } finally {
            try { sock.close(); } catch (Throwable t) { Logs.once("LocalSend.java:sockClose", t); }
        }
    }

    private void handlePrepareUpload(InputStream in, OutputStream out, HttpHead h, String ip) throws Exception {
        byte[] body = readBody(in, h);
        if (body == null || body.length == 0) {
            sendEmpty(out, 400);
            return;
        }
        JSONObject req;
        try {
            req = new JSONObject(new String(body, "UTF-8"));
        } catch (Throwable t) {
            sendEmpty(out, 400);
            return;
        }
        JSONObject files = req.optJSONObject("files");
        if (files == null || files.length() == 0) {
            sendEmpty(out, 400);
            return;
        }
        JSONObject info = req.optJSONObject("info");
        String fp = info == null ? "" : LocalSendCrypto.normalizeFingerprint(info.optString("fingerprint", ""));
        String peerAlias = info == null ? "附近设备" : info.optString("alias", "附近设备");
        if (info != null) {
            Peer p = peerFromInfo(info, ip, info.optInt("port", DEFAULT_PORT));
            if (p != null) rememberPeer(p);
        }
        String expectedPin = pin();
        String gotPin = h.query.get("pin");
        if (!expectedPin.isEmpty() && !expectedPin.equals(gotPin)) {
            sendEmpty(out, 401);
            return;
        }
        if (!isTrusted(fp)) {
            long totalSize = 0L;
            int count = 0;
            for (Iterator<String> it = files.keys(); it.hasNext(); ) {
                JSONObject f = files.optJSONObject(it.next());
                if (f == null) continue;
                count++;
                totalSize += Math.max(0L, f.optLong("size", 0L));
            }
            boolean ok = LocalSendConfirm.ask(app, peerAlias, count, totalSize, 30000L);
            if (!ok) {
                sendEmpty(out, 403);
                return;
            }
            trust(fp);
        }
        Session s = new Session();
        s.id = UUID.randomUUID().toString();
        s.peerIp = ip == null ? "" : ip;
        s.peerAlias = peerAlias;
        s.createdAt = System.currentTimeMillis();
        s.dir = new File(new File(app.getCacheDir(), "localsend_rx"), s.id).getAbsolutePath();
        JSONObject tokens = new JSONObject();
        synchronized (sessionLock) {
            if (activeSession != null) {
                if (System.currentTimeMillis() - activeSession.createdAt > SESSION_TTL_MS) {
                    cleanupSession(activeSession);
                    activeSession = null;
                } else {
                    sendEmpty(out, 409);
                    return;
                }
            }
            for (Iterator<String> it = files.keys(); it.hasNext(); ) {
                String key = it.next();
                JSONObject f = files.optJSONObject(key);
                if (f == null) continue;
                RxFile rx = new RxFile();
                // 协议里的 files 是以 fileId 为 key 的字典，上传时 fileId 用这个 key；
                // 不能盲信内层 id 字段（个别客户端两者不一致）
                String id = (key == null || key.isEmpty()) ? f.optString("id", "") : key;
                if (id.isEmpty()) continue;
                rx.id = id;
                rx.name = sanitizeName(f.optString("fileName", "文件"));
                rx.mime = f.optString("fileType", mimeOf(rx.name));
                rx.size = f.optLong("size", -1L);
                rx.sha256 = LocalSendCrypto.normalizeFingerprint(f.optString("sha256", ""));
                rx.token = UUID.randomUUID().toString();
                s.files.put(rx.id, rx);
                tokens.put(rx.id, rx.token);
            }
            if (s.files.isEmpty()) {
                sendEmpty(out, 400);
                return;
            }
            s.remaining = s.files.size();
            activeSession = s;
        }
        JSONObject resp = new JSONObject();
        resp.put("sessionId", s.id);
        resp.put("files", tokens);
        Logs.d(TAG, "prepare-upload ok " + peerAlias + " files=" + s.files.size() + " ip=" + ip);
        sendJson(out, 200, resp);
    }

    private void handleUpload(InputStream in, OutputStream out, HttpHead h, String ip) throws Exception {
        String sid = h.query.get("sessionId");
        String fid = h.query.get("fileId");
        String token = h.query.get("token");
        if (sid == null || sid.isEmpty() || fid == null || fid.isEmpty() || token == null || token.isEmpty()) {
            sendEmpty(out, 400);
            return;
        }
        Session s;
        RxFile rx;
        synchronized (sessionLock) {
            s = activeSession;
            if (s == null || !sid.equals(s.id)) {
                sendEmpty(out, 409);
                return;
            }
            if (s.peerIp != null && !s.peerIp.isEmpty() && !s.peerIp.equals(ip)) {
                sendEmpty(out, 403);
                return;
            }
            rx = s.files.get(fid);
            if (rx == null || !rx.token.equals(token)) {
                sendEmpty(out, 403);
                return;
            }
            if (rx.done) {
                sendEmpty(out, 409);
                return;
            }
        }
        long cl = h.contentLength;
        if (cl < 0) {
            sendEmpty(out, 400);
            return;
        }
        if (rx.size >= 0 && cl != rx.size) {
            sendEmpty(out, 400);
            return;
        }
        File dir = new File(s.dir);
        if (!dir.exists() && !dir.mkdirs()) {
            sendEmpty(out, 500);
            return;
        }
        File part = new File(dir, sanitizeName(rx.id) + ".part");
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        FileOutputStream fo = new FileOutputStream(part);
        long got = 0;
        try {
            byte[] buf = new byte[64 * 1024];
            while (got < cl) {
                int want = (int) Math.min(buf.length, cl - got);
                int n = in.read(buf, 0, want);
                if (n < 0) throw new IOException("连接提前结束");
                fo.write(buf, 0, n);
                md.update(buf, 0, n);
                got += n;
            }
            fo.flush();
        } catch (Throwable t) {
            try { fo.close(); } catch (Throwable t2) { Logs.once("LocalSend.java:upPartClose", t2); }
            if (part.exists() && !part.delete()) Logs.once("LocalSend.java:partDel", new IOException("delete part fail"));
            sendEmpty(out, 500);
            return;
        }
        try { fo.close(); } catch (Throwable t) { Logs.once("LocalSend.java:upPartClose2", t); }
        String gotSha = hex(md.digest());
        if (!rx.sha256.isEmpty() && rx.sha256.length() == 64 && !rx.sha256.equals(gotSha)) {
            if (part.exists() && !part.delete()) Logs.once("LocalSend.java:partDel2", new IOException("delete part fail"));
            sendEmpty(out, 422);
            return;
        }
        Uri savedUri = null;
        String savedName = rx.name;
        try {
            String[] saved = saveToDownloads(part, rx.name, rx.mime);
            savedUri = Uri.parse(saved[0]);
            savedName = saved[1];
            if (part.exists() && !part.delete()) Logs.once("LocalSend.java:partDel3", new IOException("delete part fail"));
        } catch (Throwable t) {
            Logs.w(TAG, "save received fail: " + t);
            if (part.exists() && !part.delete()) Logs.once("LocalSend.java:partDel4", new IOException("delete part fail"));
            sendEmpty(out, 500);
            return;
        }
        boolean finished = false;
        String alias;
        int count;
        String last;
        Uri apkUri = null;
        String apkName = "";
        synchronized (sessionLock) {
            rx.done = true;
            s.remaining--;
            s.receivedNames.add(savedName);
            if (savedUri != null && ApkInstall.isApk(savedName)) {
                s.apkUri = savedUri;
                s.apkName = savedName;
            }
            if (s.remaining <= 0) {
                finished = true;
                alias = s.peerAlias;
                count = s.receivedNames.size();
                last = s.receivedNames.get(count - 1);
                apkUri = s.apkUri;
                apkName = s.apkName == null ? "" : s.apkName;
                if (activeSession == s) activeSession = null;
                cleanupSession(s);
            } else {
                alias = null; count = 0; last = null;
            }
        }
        sendEmpty(out, 200);
        Logs.d(TAG, "received " + rx.name + " " + cl + "B from " + ip);
        if (finished) {
            if (apkUri != null) {
                // onApkReceived 自己会发「安装更新」通知并拉起安装流程，这里不再重复发一条互传通知
                ApkInstall.onApkReceived(app, apkUri, apkName);
            } else {
                notifyReceived(alias, count, last);
            }
            DropFlash.wakePollFromLibrary();
        }
    }

    private void handleCancel(OutputStream out, HttpHead h) throws Exception {
        String sid = h.query.get("sessionId");
        synchronized (sessionLock) {
            if (activeSession != null && activeSession.id.equals(sid)) {
                cleanupSession(activeSession);
                activeSession = null;
            }
        }
        sendEmpty(out, 200);
    }

    private void cleanupSession(Session s) {
        if (s == null) return;
        try {
            File dir = s.dir == null ? null : new File(s.dir);
            if (dir != null && dir.isDirectory()) {
                File[] fs = dir.listFiles();
                if (fs != null) for (File f : fs) {
                    if (f.isFile() && !f.delete()) Logs.once("LocalSend.java:cleanFile", new IOException("delete fail"));
                }
                if (!dir.delete()) Logs.once("LocalSend.java:cleanDir", new IOException("delete dir fail"));
            }
        } catch (Throwable t) {
            Logs.once("LocalSend.java:cleanup", t);
        }
    }

    // ------------------------------------------------------------------ HTTP 读写

    private static HttpHead readHead(InputStream in) throws IOException {
        String line = readLine(in, 8192);
        if (line == null || line.isEmpty()) return null;
        String[] parts = line.split(" ");
        if (parts.length < 2) throw new IOException("bad request line");
        HttpHead h = new HttpHead();
        h.method = parts[0].trim().toUpperCase(Locale.US);
        h.target = parts[1].trim();
        int q = h.target.indexOf('?');
        h.path = q >= 0 ? h.target.substring(0, q) : h.target;
        if (q >= 0) {
            String qs = h.target.substring(q + 1);
            for (String kv : qs.split("&")) {
                if (kv.isEmpty()) continue;
                int eq = kv.indexOf('=');
                String k = eq >= 0 ? kv.substring(0, eq) : kv;
                String v = eq >= 0 ? kv.substring(eq + 1) : "";
                try {
                    h.query.put(URLDecoder.decode(k, "UTF-8"), URLDecoder.decode(v, "UTF-8"));
                } catch (Throwable t) {
                    Logs.once("LocalSend.java:queryDecode", t);
                }
            }
        }
        int guard = 0;
        while (true) {
            line = readLine(in, 8192);
            if (line == null) break;
            if (line.isEmpty()) break;
            int c = line.indexOf(':');
            if (c <= 0) continue;
            h.headers.put(line.substring(0, c).trim().toLowerCase(Locale.US), line.substring(c + 1).trim());
            if (++guard > 128) throw new IOException("too many headers");
        }
        String cl = h.headers.get("content-length");
        if (cl != null) {
            try { h.contentLength = Long.parseLong(cl.trim()); } catch (Throwable t) { h.contentLength = -1; }
        }
        return h;
    }

    private static String readLine(InputStream in, int max) throws IOException {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        int prev = -1;
        while (true) {
            int b = in.read();
            if (b < 0) return bo.size() == 0 ? null : new String(bo.toByteArray(), "ISO-8859-1");
            if (b == '\n') {
                byte[] arr = bo.toByteArray();
                int len = arr.length;
                if (len > 0 && arr[len - 1] == '\r') len--;
                return new String(arr, 0, len, "ISO-8859-1");
            }
            bo.write(b);
            if (bo.size() > max) throw new IOException("header line too long");
            prev = b;
            if (prev == 0) throw new IOException("bad header");
        }
    }

    private static byte[] readBody(InputStream in, HttpHead h) throws IOException {
        if (h.contentLength < 0) return new byte[0];
        if (h.contentLength > MAX_JSON_BODY) throw new IOException("body too large");
        int len = (int) h.contentLength;
        byte[] b = new byte[len];
        int off = 0;
        while (off < len) {
            int n = in.read(b, off, len - off);
            if (n < 0) throw new IOException("body truncated");
            off += n;
        }
        return b;
    }

    private static void sendJson(OutputStream out, int code, JSONObject obj) throws IOException {
        byte[] b = obj == null ? new byte[0] : obj.toString().getBytes("UTF-8");
        String head = "HTTP/1.1 " + code + " " + reason(code) + "\r\n"
                + "Content-Type: application/json; charset=utf-8\r\n"
                + "Content-Length: " + b.length + "\r\n"
                + "Connection: close\r\n\r\n";
        out.write(head.getBytes("ISO-8859-1"));
        out.write(b);
        out.flush();
    }

    private static void sendEmpty(OutputStream out, int code) throws IOException {
        String head = "HTTP/1.1 " + code + " " + reason(code) + "\r\n"
                + "Content-Length: 0\r\n"
                + "Connection: close\r\n\r\n";
        out.write(head.getBytes("ISO-8859-1"));
        out.flush();
    }

    private static String reason(int code) {
        if (code == 200) return "OK";
        if (code == 204) return "No Content";
        if (code == 400) return "Bad Request";
        if (code == 401) return "Unauthorized";
        if (code == 403) return "Forbidden";
        if (code == 404) return "Not Found";
        if (code == 409) return "Conflict";
        if (code == 422) return "Unprocessable Entity";
        if (code == 429) return "Too Many Requests";
        if (code == 500) return "Internal Server Error";
        return "Status";
    }

    // ------------------------------------------------------------------ 落盘到 Download/余白投送

    private static String safeFileName(String fileName) {
        return sanitizeName(fileName);
    }

    private static String sanitizeName(String src) {
        if (src == null) return "文件";
        String s = src.replace('\\', '/');
        int slash = s.lastIndexOf('/');
        if (slash >= 0) s = s.substring(slash + 1);
        s = s.replaceAll("[\\\\/:*?\"<>|\\x00-\\x1f]", "_").trim();
        while (s.startsWith(".")) s = s.substring(1).trim();
        if (s.isEmpty()) s = "文件";
        if (s.length() > 160) {
            int dot = s.lastIndexOf('.');
            String ext = dot > 0 && s.length() - dot <= 12 ? s.substring(dot) : "";
            s = s.substring(0, 160 - ext.length()) + ext;
        }
        return s;
    }

    private static String mimeOf(String name) {
        String n = name == null ? "" : name.toLowerCase(Locale.US);
        if (n.endsWith(".jpg") || n.endsWith(".jpeg")) return "image/jpeg";
        if (n.endsWith(".png")) return "image/png";
        if (n.endsWith(".gif")) return "image/gif";
        if (n.endsWith(".webp")) return "image/webp";
        if (n.endsWith(".bmp")) return "image/bmp";
        if (n.endsWith(".heic") || n.endsWith(".heif")) return "image/heic";
        if (n.endsWith(".mp4") || n.endsWith(".m4v")) return "video/mp4";
        if (n.endsWith(".mp3")) return "audio/mpeg";
        if (n.endsWith(".wav")) return "audio/wav";
        if (n.endsWith(".pdf")) return "application/pdf";
        if (n.endsWith(".txt") || n.endsWith(".md")) return "text/plain";
        if (n.endsWith(".zip")) return "application/zip";
        if (n.endsWith(".apk")) return "application/vnd.android.package-archive";
        return "application/octet-stream";
    }

    private String uniqueName(String relPath, String name) {
        String dot = "";
        String base = name;
        int d = name.lastIndexOf('.');
        if (d > 0) {
            base = name.substring(0, d);
            dot = name.substring(d);
        }
        ContentResolver cr = app.getContentResolver();
        Uri coll = MediaStore.Downloads.EXTERNAL_CONTENT_URI;
        for (int i = 1; i <= 200; i++) {
            String test = i == 1 ? name : base + " (" + i + ")" + dot;
            Cursor cur = null;
            try {
                cur = cr.query(coll, new String[]{MediaStore.MediaColumns._ID},
                        MediaStore.MediaColumns.RELATIVE_PATH + "=? AND " + MediaStore.MediaColumns.DISPLAY_NAME + "=?",
                        new String[]{relPath, test}, null);
                if (cur == null || !cur.moveToFirst()) return test;
            } catch (Throwable t) {
                Logs.once("LocalSend.java:uniq", t);
                return test;
            } finally {
                if (cur != null) try { cur.close(); } catch (Throwable t) { Logs.once("LocalSend.java:uniqClose", t); }
            }
        }
        return base + "_" + System.currentTimeMillis() + dot;
    }

    private String[] saveToDownloads(File part, String name, String mime) throws Exception {
        ContentResolver cr = app.getContentResolver();
        String rel = Environment.DIRECTORY_DOWNLOADS + "/" + ALBUM_DIR + "/";
        String display = uniqueName(rel, safeFileName(name));
        if (mime == null || mime.isEmpty() || "application/octet-stream".equals(mime)) mime = mimeOf(display);
        ContentValues v = new ContentValues();
        v.put(MediaStore.MediaColumns.DISPLAY_NAME, display);
        v.put(MediaStore.MediaColumns.MIME_TYPE, mime);
        v.put(MediaStore.MediaColumns.RELATIVE_PATH, rel);
        v.put(MediaStore.MediaColumns.IS_PENDING, 1);
        Uri uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
        if (uri == null) throw new IOException("无法创建媒体记录");
        InputStream in = new FileInputStream(part);
        OutputStream out = null;
        try {
            out = cr.openOutputStream(uri);
            if (out == null) throw new IOException("无法写入媒体文件");
            copy(in, out, null);
            out.close();
            out = null;
            ContentValues done = new ContentValues();
            done.put(MediaStore.MediaColumns.IS_PENDING, 0);
            cr.update(uri, done, null, null);
        } catch (Throwable t) {
            if (out != null) try { out.close(); } catch (Throwable t2) { Logs.once("LocalSend.java:saveOut", t2); }
            try { cr.delete(uri, null, null); } catch (Throwable t2) { Logs.once("LocalSend.java:saveDel", t2); }
            throw t instanceof Exception ? (Exception) t : new IOException(t);
        } finally {
            try { in.close(); } catch (Throwable t) { Logs.once("LocalSend.java:saveIn", t); }
        }
        return new String[]{uri.toString(), display};
    }

    
    private void notifyReceived(String alias, int count, String lastName) {
        try {
            NotificationManager nm = (NotificationManager) app.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            String ch = "yohaku_localsend";
            if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(ch) == null) {
                NotificationChannel c = new NotificationChannel(ch, "余白 · 附近互传", NotificationManager.IMPORTANCE_DEFAULT);
                c.setDescription("附近设备通过 LocalSend 发来的文件");
                c.setShowBadge(true);
                nm.createNotificationChannel(c);
            }
            Intent i = new Intent(app, DropLibraryActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            PendingIntent pi = PendingIntent.getActivity(app, 0x5948, i,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            int icon = app.getResources().getIdentifier("ic_stat_yohaku", "drawable", app.getPackageName());
            if (icon == 0) icon = android.R.drawable.stat_sys_download_done;
            String from = alias == null || alias.trim().isEmpty() ? "附近设备" : alias.trim();
            String txt = count <= 1
                    ? "已收到「" + (lastName == null ? "文件" : lastName) + "」"
                    : "已收到 " + count + " 个文件，最新：" + (lastName == null ? "文件" : lastName);
            Notification.Builder b = Build.VERSION.SDK_INT >= 26
                    ? new Notification.Builder(app, ch) : new Notification.Builder(app);
            b.setSmallIcon(icon)
                    .setContentTitle("来自「" + from + "」的文件")
                    .setContentText(txt)
                    .setAutoCancel(true)
                    .setContentIntent(pi)
                    .setCategory(Notification.CATEGORY_EVENT);
            nm.notify(0x5948, b.build());
        } catch (Throwable t) {
            Logs.once("LocalSend.java:notify", t);
        }
    }

    private static String hex(byte[] d) {
        StringBuilder sb = new StringBuilder(d.length * 2);
        for (byte b : d) sb.append(String.format(Locale.US, "%02x", b & 0xFF));
        return sb.toString();
    }

    private static String urlEnc(String s) {
        try { return URLEncoder.encode(s == null ? "" : s, "UTF-8"); } catch (Throwable t) { return ""; }
    }
}
