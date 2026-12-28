package com.yohaku.launcher;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.graphics.Color;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.View;
import android.webkit.ConsoleMessage;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;

/**
 * 绝区零 · 新艾利都终端（ZZZ 皮肤）承载层。
 *
 * 整个皮肤是 assets/zzz/ 下的一套自包含 HTML/CSS/JS（设计稿 v7 实装版）：
 *   · 桌面 4 频道（今日 / 游戏 / 工具 / 档案）+ 全部应用「代理人终端」
 *   · 仪玄动态立绘 = 12 段 1340×1440 H.264 视频（8 条有向切换片段 + 4 段自然周期待机）
 *
 * 本类只做四件事：
 *   1) 建 WebView（file:///android_asset/zzz/index.html?vhost=1）并拦截其中的外跳
 *   2) 给页面供数据：YohakuZzz.bootstrap() / dynamic() / info()（返回值都是宿主在主线程预生成的 JSON 快照）
 *   3) 把页面动作转回 Activity：launch / openSettings / setFavs / haptic / page
 *   4) 拦截 https://appassets.local/zzz-live/*.mp4：从 assets 读出来带 Content-Length / Range(206) 响应，
 *      让 Chromium 媒体栈像播网络视频一样逐段取流（file:///android_asset 直读在 WebView 媒体栈里不可靠）
 */
@SuppressWarnings("deprecation")
public class ZzzSkinView extends FrameLayout {

    private static final String TAG = "YohakuZzz";
    private static final String LIVE_HOST = "appassets.local";
    private static final String LIVE_PREFIX = "/zzz-live/";
    private static final String LIVE_ASSET_DIR = "zzz/assets/agent/live/";
    private static final String TRUSTED_PREFIX = "file:///android_asset/zzz/";
    /** 本地 HTTP 视频服务的路径口令；同机其他应用无法只靠扫端口取到视频 */
    private final String liveToken = java.util.UUID.randomUUID().toString().replace("-", "");
    /** 只信任本地加载的 ZZZ 页面；别的页面即使拿到 YohakuZzz 也调不动宿主 */
    private volatile String trustedUrl = "";

    public interface Host {
        /** 宿主在主线程预生成的三份快照（bridge 线程直接读 vol 字段，不再碰 Activity 状态） */
        String zzzBootstrapJson();
        String zzzDynamicJson();
        String zzzInfoJson();
        /** 桥里来的动作：宿主自己 post 到主线程 */
        void zzzOnLaunch(String pkg);
        void zzzOnOpenSettings();
        void zzzOnSetFavs(String json);
        void zzzOnHaptic();
        void zzzOnPage(String page);
        /** 隔空投送：CH.01 桌面点了「移除照片」→ 宿主清掉 DropFlash 里最近一张投送照片 */
        void zzzOnDropClear();
    }

    private final Host host;
    private final WebView web;
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile boolean pageReady = false;
    private volatile boolean destroyed = false;
    private boolean resumed = false;
    private boolean covered = false;
    /** 页面当前所在的逻辑页：desk / apps（由 JS 的 YohakuZzz.page() 上报），返回键据此决定是否先关应用页 */
    private volatile String lastPage = "desk";
    /** 隔空投送 · 最近一次推给页面的收图 JSON（ZZZHost.drop）；页面没就绪 / 从后台回来时补推 */
    private volatile String pendingDrop = "";
    /** 投送浮窗关掉的信号在页面没就绪时先记下，onPageFinished / onHostResume 补发一次 dropFxStop */
    private volatile boolean pendingFxStop = false;
    /** 本地 127.0.0.1 HTTP 服务：给 <video> 媒体栈一个真 HTTP 视频源（带 Range），WebView 的媒体请求不走 shouldInterceptRequest */
    private java.net.ServerSocket liveServer;
    private volatile int livePort = 0;
    private java.util.concurrent.ExecutorService livePool;
    private final java.util.LinkedHashMap<String, byte[]> liveCache =
            new java.util.LinkedHashMap<String, byte[]>(4, 0.75f, true) {
                @Override protected boolean removeEldestEntry(Map.Entry<String, byte[]> eldest) { return size() > 3; }
            };

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    public ZzzSkinView(Context ctx, Host host) {
        super(ctx);
        this.host = host;
        setBackgroundColor(Color.BLACK);
        setClipChildren(true);

        web = new WebView(ctx);
        web.setBackgroundColor(Color.BLACK);
        web.setVerticalScrollBarEnabled(false);
        web.setHorizontalScrollBarEnabled(false);
        web.setOverScrollMode(View.OVER_SCROLL_NEVER);
        web.setLongClickable(false);
        web.setHapticFeedbackEnabled(false);
        web.setFocusable(false);
        web.setFocusableInTouchMode(false);
        // 长按保护：消费 WebView 原生长按与上下文菜单，避免按住图标进入系统拖拽 / 选区态导致卡片图案缺失
        web.setOnCreateContextMenuListener((v, menu, info) -> { });
        web.setOnLongClickListener(v -> true);
        web.setLongClickable(false);
        web.setContentDescription("绝区零 · 新艾利都终端");
        try { WebView.setWebContentsDebuggingEnabled(false); } catch (Throwable ignored) { Logs.once("ZzzSkinView.java:108", ignored); }

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(true);
        s.setAllowContentAccess(true);
        try {
            s.setAllowFileAccessFromFileURLs(false);
            s.setAllowUniversalAccessFromFileURLs(false);
        } catch (Throwable ignored) { Logs.once("ZzzSkinView.java:118", ignored); }
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setCacheMode(WebSettings.LOAD_NO_CACHE);
        s.setTextZoom(100);
        s.setSupportZoom(false);
        s.setBuiltInZoomControls(false);
        s.setDisplayZoomControls(false);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(false);
        try { s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW); } catch (Throwable ignored) { Logs.once("ZzzSkinView.java:127", ignored); }

        web.setWebChromeClient(new WebChromeClient() {
            @Override public boolean onConsoleMessage(ConsoleMessage m) {
                Log.d(TAG, "console " + m.message() + " @" + m.sourceId() + ":" + m.lineNumber());
                return true;
            }
        });

        web.setWebViewClient(new WebViewClient() {
            @Override public void onPageStarted(WebView view, String url, android.graphics.Bitmap favicon) {
                trustedUrl = url == null ? "" : url;
            }

            @Override public void onPageFinished(WebView view, String url) {
                trustedUrl = url == null ? "" : url;
                pageReady = true;
                if (destroyed) return;
                Log.i(TAG, "page finish " + url + " size=" + view.getWidth() + "x" + view.getHeight());
                // 页面 init 时会先同步读一次 bootstrap()；这里再推一遍，防止首帧时序差（幂等）
                try {
                    js("window.ZZZHost&&ZZZHost.apply(" + JSONObject.quote(host.zzzBootstrapJson()) + ")");
                    applyActive();
                    pushPendingDrop();
                    flushPendingFxStop();
                } catch (Throwable t) {
                    Log.w(TAG, "page finish push failed", t);
                }
            }

            @Override public void onReceivedError(WebView view, WebResourceRequest req, android.webkit.WebResourceError err) {
                Log.w(TAG, "page error " + req.getUrl() + " · " + err.getDescription());
            }

            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest req) {
                // 皮肤内部不应发生页面级跳转；外链一律不在 WebView 里打开
                Log.d(TAG, "block nav " + req.getUrl());
                return true;
            }

            @Override public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest req) {
                try {
                    Uri u = req.getUrl();
                    if (u == null || !LIVE_HOST.equals(u.getHost())) return null;
                    String path = u.getPath();
                    if (path == null || !path.startsWith(LIVE_PREFIX)) return notFound();
                    String name = path.substring(LIVE_PREFIX.length());
                    if (!isSafeLiveName(name)) return notFound();
                    return serveLive(name, req.getRequestHeaders());
                } catch (Throwable t) {
                    Log.w(TAG, "intercept failed", t);
                    return null;
                }
            }
        });

        web.addJavascriptInterface(new Bridge(), "YohakuZzz");
        addView(web, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        startLiveServer();
    }

    private boolean trustedPage() {
        String u = trustedUrl;
        return u != null && u.startsWith(TRUSTED_PREFIX);
    }

    /** 开始加载页面：宿主在 onCreate 完成应用列表/快照之后调用一次 */
    public void load(int verCode) {
        if (destroyed) return;
        String lb = livePort > 0 ? "&lbase=" + Uri.encode("http://127.0.0.1:" + livePort + "/live/" + liveToken + "/") : "";
        web.loadUrl("file:///android_asset/zzz/index.html?vhost=1&v=" + verCode + lb);
    }

    /* ---------------- 宿主 → 页面 ---------------- */

    public void pushApps(String bootstrapJson) {
        if (bootstrapJson == null) return;
        js("window.ZZZHost&&ZZZHost.apply(" + JSONObject.quote(bootstrapJson) + ")");
    }

    public void pushDynamic(String dynamicJson) {
        if (dynamicJson == null) return;
        js("window.ZZZHost&&ZZZHost.dynamic(" + JSONObject.quote(dynamicJson) + ")");
    }

    /* ---------------- 隔空投送（余白投送）：桌面显示收到的照片 ---------------- */

    /** 给宿主拼收图地址：http://127.0.0.1:<port>/drop/<token>/<file>（token 同视频流，同机其它应用扫端口拿不到）；服务没起来返回空串 */
    public String dropPhotoUrl(String file) {
        if (livePort <= 0 || file == null || file.isEmpty()) return "";
        return "http://127.0.0.1:" + livePort + "/drop/" + liveToken + "/" + Uri.encode(file);
    }

    /** 宿主：收到投送照片了 → 推给页面（ZZZHost.drop({name,url,at,size})）→ CH.01 桌面显示照片 + 天气条渐变特效 */
    public void pushDropPhoto(String json) {
        if (destroyed || json == null || json.isEmpty()) return;
        pendingDrop = json;
        pushPendingDrop();
    }

    /** 页面就绪 / 回到前台时把最近一次收图 JSON 补推一遍（页面按 at+name 去重，不会重播特效） */
    private void pushPendingDrop() {
        String d = pendingDrop;
        if (destroyed || d == null || d.isEmpty()) return;
        js("window.ZZZHost&&ZZZHost.drop(" + JSONObject.quote(d) + ")");
    }

    /** 宿主：投送弹窗彻底关掉 → 让页面停掉「新文件」特效（天气条渐变 + 新文件牌）；页面没就绪就等就绪后补发 */
    public void pushDropFxStop() {
        if (destroyed) return;
        if (!pageReady) { pendingFxStop = true; return; }
        js("window.ZZZHost&&ZZZHost.dropFxStop&&ZZZHost.dropFxStop()");
    }

    private void flushPendingFxStop() {
        if (!pendingFxStop) return;
        pendingFxStop = false;
        js("window.ZZZHost&&ZZZHost.dropFxStop&&ZZZHost.dropFxStop()");
    }

    /** 页面被原生设置页盖住时停掉视频解码；设置页关掉再恢复 */
    public void setCovered(boolean c) {
        if (covered == c) return;
        covered = c;
        applyActive();
    }

    public void onHostResume() {
        if (destroyed) return;
        resumed = true;
        try { web.onResume(); } catch (Throwable ignored) { Logs.once("ZzzSkinView.java:220", ignored); }
        applyActive();
        pushPendingDrop();
        flushPendingFxStop();
    }

    public void onHostPause() {
        if (destroyed) return;
        resumed = false;
        try { web.onPause(); } catch (Throwable ignored) { Logs.once("ZzzSkinView.java:227", ignored); }
        applyActive();
    }

    /** 系统内存吃紧 / 桌面不可见：让 Chromium 释放可回收的图片与渲染缓存（页面、JS 状态保留，回到桌面自动重画） */
    public void trimMemory() {
        if (destroyed || web == null) return;
        try { web.freeMemory(); } catch (Throwable ignored) { Logs.once("ZzzSkinView.java:trim", ignored); }
    }

    /** 返回键：应用页打开时让页面自己关（带过渡），返回 true 表示已消费 */
    public boolean handleBack() {
        if (destroyed || !pageReady) return false;
        if (!"apps".equals(lastPage)) return false;
        js("window.ZZZ&&ZZZ.close&&ZZZ.close()");
        return true;
    }

    public void destroy() {
        if (destroyed) return;
        destroyed = true;
        trustedUrl = "";
        try {
            web.removeJavascriptInterface("YohakuZzz");
            web.stopLoading();
            web.loadUrl("about:blank");
            web.clearHistory();
            web.destroy();
        } catch (Throwable ignored) { Logs.once("ZzzSkinView.java:249", ignored); }
        try { if (liveServer != null) liveServer.close(); } catch (Throwable ignored) { Logs.once("ZzzSkinView.java:250", ignored); }
        try { if (livePool != null) livePool.shutdownNow(); } catch (Throwable ignored) { Logs.once("ZzzSkinView.java:251", ignored); }
        liveServer = null;
        livePool = null;
    }

    /* ---------------- 本地 127.0.0.1 视频服务（GET/HEAD /live/<name>.mp4，支持 Range） ---------------- */

    private void startLiveServer() {
        try {
            liveServer = new java.net.ServerSocket(0, 8, java.net.InetAddress.getByName("127.0.0.1"));
            livePort = liveServer.getLocalPort();
            livePool = java.util.concurrent.Executors.newFixedThreadPool(4);
            Thread t = new Thread(this::liveAcceptLoop, "ZzzLiveHttp");
            t.setDaemon(true);
            t.start();
            Log.i(TAG, "live http on 127.0.0.1:" + livePort);
        } catch (Throwable e) {
            Log.w(TAG, "live http start failed", e);
            livePort = 0;
        }
    }

    private void liveAcceptLoop() {
        while (!destroyed) {
            java.net.ServerSocket ss = liveServer;
            if (ss == null || ss.isClosed()) break;
            try {
                java.net.Socket s = ss.accept();
                java.util.concurrent.ExecutorService pool = livePool;
                if (pool == null || pool.isShutdown()) { try { s.close(); } catch (Throwable ignored) { Logs.once("ZzzSkinView.java:280", ignored); } break; }
                pool.execute(() -> handleLiveConn(s));
            } catch (Throwable e) {
                if (!destroyed) Log.w(TAG, "live accept " + e);
                if (ss.isClosed()) break;
            }
        }
    }

    private void handleLiveConn(java.net.Socket s) {
        try (java.net.Socket sock = s) {
            sock.setSoTimeout(8000);
            java.io.InputStream in = sock.getInputStream();
            java.io.OutputStream out = sock.getOutputStream();
            // 读请求头（到空行为止，最多 8KB）
            ByteArrayOutputStream hb = new ByteArrayOutputStream(512);
            int st = 0, c;
            while (hb.size() < 8192 && (c = in.read()) >= 0) {
                hb.write(c);
                if ((st == 0 || st == 2) && c == '\r') st++;
                else if ((st == 1 || st == 3) && c == '\n') st++;
                else st = (c == '\r') ? 1 : 0;
                if (st == 4) break;
            }
            String head = hb.toString("UTF-8");
            String[] lines = head.split("\r\n");
            if (lines.length == 0) return;
            String[] rl = lines[0].split(" ");
            if (rl.length < 2) return;
            String method = rl[0];
            String path = rl[1];
            int qm = path.indexOf('?');
            if (qm >= 0) path = path.substring(0, qm);
            if (path.startsWith("http")) {
                try { path = new java.net.URI(path).getPath(); } catch (Throwable ignored) { Logs.once("ZzzSkinView.java:314", ignored); }
            }
            String range = null;
            for (int i = 1; i < lines.length; i++) {
                int colon = lines[i].indexOf(':');
                if (colon <= 0) continue;
                if (lines[i].substring(0, colon).trim().equalsIgnoreCase("Range")) {
                    range = lines[i].substring(colon + 1).trim();
                }
            }
            if (!"GET".equals(method) && !"HEAD".equals(method)) {
                writeHttp(out, "405 Method Not Allowed", "text/plain", null, 0, 0, 0, false, 0, null);
                return;
            }
            String livePrefix = "/live/" + liveToken + "/";
            String dropPrefix = "/drop/" + liveToken + "/";
            if (path.startsWith(dropPrefix)) {
                // 隔空投送 · 桌面收图：GET /drop/<token>/<file> → files/drop/<file>（只认当前这一张）
                String dname = path.substring(dropPrefix.length());
                if (!serveDropPhoto(out, method, dname)) {
                    writeHttp(out, "404 Not Found", "text/plain", null, 0, 0, 0, false, 0, null);
                }
                return;
            }
            if (!path.startsWith(livePrefix)) {
                writeHttp(out, "404 Not Found", "text/plain", null, 0, 0, 0, false, 0, null);
                return;
            }
            String name = path.substring(livePrefix.length());
            if (!isSafeLiveName(name)) {
                writeHttp(out, "404 Not Found", "text/plain", null, 0, 0, 0, false, 0, null);
                return;
            }
            // 优先流式读取未压缩的 mp4（build.sh 以 STORED 打包），不必把整段视频读进 Java 堆。
            if (serveLiveFd(out, method, range, name)) return;
            byte[] data = liveBytes(name);
            if (data == null || data.length == 0) {
                writeHttp(out, "404 Not Found", "text/plain", null, 0, 0, 0, false, 0, null);
                return;
            }
            int total = data.length;
            HttpRange.Range rg = HttpRange.parse(range, total);
            int start = rg.start, end = rg.end;
            boolean partial = rg.partial;
            int len = end - start + 1;
            Log.d(TAG, "live " + method + " " + name + " range=" + range + " -> "
                    + (partial ? "206 " + start + "-" + end + "/" + total : "200 " + total));
            writeHttp(out, partial ? "206 Partial Content" : "200 OK", "video/mp4",
                    "GET".equals(method) ? data : null, start, len, total, partial, start, end);
        } catch (Throwable e) {
            Log.w(TAG, "live conn " + e);
        }
    }

    /**
     * 从 assets 流式返回视频（GET/HEAD + Range）。mp4 以 ZIP_STORED 打包后可用 openFd，
     * 直接从 APK 偏移读取，只持有 64 KB 拷贝缓冲；失败时返回 false，由调用方退回整读缓存路径。
     */
    private boolean serveLiveFd(java.io.OutputStream out, String method, String range, String name) {
        AssetFileDescriptor afd = null;
        InputStream in = null;
        boolean headersSent = false;
        try {
            afd = getContext().getAssets().openFd(LIVE_ASSET_DIR + name);
            long totalLong = afd.getLength();
            if (totalLong <= 0 || totalLong > Integer.MAX_VALUE) return false;
            int total = (int) totalLong;
            HttpRange.Range rg = HttpRange.parse(range, total);
            int start = rg.start, end = rg.end;
            boolean partial = rg.partial;
            int len = end - start + 1;
            Log.d(TAG, "live " + method + " " + name + " range=" + range + " -> "
                    + (partial ? "206 " + start + "-" + end + "/" + total : "200 " + total) + " (fd)");
            writeHeaders(out, partial ? "206 Partial Content" : "200 OK", "video/mp4",
                    len, total, partial, start, end);
            headersSent = true;
            if ("GET".equals(method) && len > 0) {
                in = afd.createInputStream();
                skipFully(in, start);
                byte[] buf = new byte[64 * 1024];
                int remaining = len;
                while (remaining > 0) {
                    int n = in.read(buf, 0, Math.min(buf.length, remaining));
                    if (n < 0) throw new java.io.IOException("live eof");
                    out.write(buf, 0, n);
                    remaining -= n;
                }
            }
            out.flush();
            return true;
        } catch (Throwable t) {
            if (headersSent) {
                // 响应头已发出，不能再写第二份。视频播放器频繁 seek/取消旧的 Range 请求会产生
                // Connection reset / broken pipe，这是它正常换段，不该按错误刷日志。
                if (t instanceof java.net.SocketException) {
                    Log.d(TAG, "live fd client closed " + name);
                } else {
                    Log.w(TAG, "live fd stream " + name + " · " + t);
                }
                return true;
            }
            Log.d(TAG, "live fd fallback " + name + " · " + t);
            return false;
        } finally {
            if (in != null) {
                try { in.close(); } catch (Throwable ignored) { Logs.once("ZzzSkinView.java:410", ignored); }
            }
            if (afd != null) {
                try { afd.close(); } catch (Throwable ignored) { Logs.once("ZzzSkinView.java:413", ignored); }
            }
        }
    }

    private static void skipFully(InputStream in, int count) throws java.io.IOException {
        long remaining = count;
        while (remaining > 0) {
            long skipped = in.skip(remaining);
            if (skipped <= 0) {
                if (in.read() < 0) throw new java.io.IOException("live eof");
                remaining--;
            } else {
                remaining -= skipped;
            }
        }
    }

    /**
     * 隔空投送 · 桌面收图：把 files/drop/<file>（DropFlash 留的最近一张投送照片）按 200 整段返回。
     * 只认当前这一张：名字做白名单校验，且必须等于 DropFlash.lastDesktopPhoto 记录的文件名。
     */
    private boolean serveDropPhoto(java.io.OutputStream out, String method, String name) {
        if (name == null || name.isEmpty() || name.length() > 48 || name.contains("/") || name.contains("\\")
                || name.contains("..")) return false;
        JSONObject cur = DropFlash.lastDesktopPhoto(getContext());
        if (cur == null || !name.equals(cur.optString("file"))) return false;
        java.io.File f = new java.io.File(new java.io.File(getContext().getFilesDir(), "drop"), name);
        if (!f.isFile() || f.length() <= 0 || f.length() > Integer.MAX_VALUE) return false;
        int total = (int) f.length();
        boolean headersSent = false;
        try {
            Log.d(TAG, "drop " + method + " " + name + " " + total);
            writeHeaders(out, "200 OK", dropMime(name), total, total, false, 0, null);
            headersSent = true;
            if ("GET".equals(method)) {
                try (InputStream in = new java.io.FileInputStream(f)) {
                    byte[] buf = new byte[64 * 1024];
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                }
            }
            out.flush();
            return true;
        } catch (Throwable t) {
            if (!headersSent) Log.w(TAG, "drop serve fail " + name + " · " + t);
            else Log.d(TAG, "drop client closed " + name);
            return true;   // 头已发出就不能再补写第二份
        }
    }

    private static String dropMime(String name) {
        String n = name == null ? "" : name.toLowerCase(java.util.Locale.US);
        if (n.endsWith(".png")) return "image/png";
        if (n.endsWith(".webp")) return "image/webp";
        if (n.endsWith(".gif")) return "image/gif";
        if (n.endsWith(".bmp")) return "image/bmp";
        return "image/jpeg";
    }

    private void writeHttp(java.io.OutputStream out, String status, String mime, byte[] data,
                           int off, int len, int total, boolean partial, int start, Integer end) throws java.io.IOException {
        writeHeaders(out, status, mime, len, total, partial, start, end);
        if (data != null && len > 0) out.write(data, off, len);
        out.flush();
    }

    private void writeHeaders(java.io.OutputStream out, String status, String mime, int len,
                              int total, boolean partial, int start, Integer end) throws java.io.IOException {
        StringBuilder h = new StringBuilder(256);
        h.append("HTTP/1.1 ").append(status).append("\r\n");
        h.append("Content-Type: ").append(mime).append("\r\n");
        h.append("Accept-Ranges: bytes\r\n");
        h.append("Content-Length: ").append(len).append("\r\n");
        if (partial && end != null) {
            h.append("Content-Range: bytes ").append(start).append('-').append(end).append('/').append(total).append("\r\n");
        }
        h.append("Cache-Control: no-store\r\n");
        h.append("Access-Control-Allow-Origin: *\r\n");
        h.append("Connection: close\r\n\r\n");
        out.write(h.toString().getBytes("ISO-8859-1"));
    }

    private byte[] liveBytes(String name) {
        synchronized (liveCache) {
            byte[] hit = liveCache.get(name);
            if (hit != null) return hit;
        }
        try (InputStream in = getContext().getAssets().open(LIVE_ASSET_DIR + name)) {
            ByteArrayOutputStream bo = new ByteArrayOutputStream(1 << 20);
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            byte[] data = bo.toByteArray();
            synchronized (liveCache) { liveCache.put(name, data); }
            return data;
        } catch (Throwable t) {
            Log.w(TAG, "live read " + name + " · " + t);
            return null;
        }
    }

    /* ---------------- 内部 ---------------- */

    private void applyActive() {
        final boolean on = resumed && !covered;
        final String code = "window.ZZZ&&ZZZ.setActive&&ZZZ.setActive(" + on + ")";
        if (Looper.myLooper() == Looper.getMainLooper()) {
            if (!destroyed && pageReady) {
                try { web.evaluateJavascript(code, null); } catch (Throwable ignored) { Logs.once("ZzzSkinView.java:480", ignored); }
            }
        } else {
            main.post(() -> {
                if (!destroyed && pageReady) {
                    try { web.evaluateJavascript(code, null); } catch (Throwable ignored) { Logs.once("ZzzSkinView.java:485", ignored); }
                }
            });
        }
    }

    private void js(final String code) {
        if (destroyed) return;
        Runnable r = () -> {
            if (destroyed || !pageReady) return;
            try { web.evaluateJavascript(code, null); } catch (Throwable t) { Log.w(TAG, "js failed", t); }
        };
        if (Looper.myLooper() == Looper.getMainLooper()) r.run(); else main.post(r);
    }

    private static boolean isSafeLiveName(String name) {
        if (name == null || name.isEmpty() || name.length() > 64) return false;
        if (name.contains("/") || name.contains("\\") || name.contains("..")) return false;
        return name.endsWith(".mp4");
    }

    private static WebResourceResponse notFound() {
        return new WebResourceResponse("text/plain", "UTF-8", 404, "Not Found",
                new HashMap<String, String>(), null);
    }

    private static String header(Map<String, String> headers, String key) {
        if (headers == null) return null;
        for (Map.Entry<String, String> e : headers.entrySet()) {
            if (e.getKey() != null && e.getKey().equalsIgnoreCase(key)) return e.getValue();
        }
        return null;
    }

    /**
     * 把 assets/zzz/assets/agent/live/x.mp4 当作 HTTP 视频流返回：
     * 支持 Range（206 Partial Content + Content-Range）与整段（200），带 Content-Length / Accept-Ranges。
     * 单文件 ≤ 7MB，整段读入内存后按区间切片返回（ByteArrayInputStream），逻辑简单且可随机 seek。
     */
    private WebResourceResponse serveLive(String name, Map<String, String> reqHeaders) {
        try {
            byte[] data;
            try (InputStream in = getContext().getAssets().open(LIVE_ASSET_DIR + name)) {
                ByteArrayOutputStream bo = new ByteArrayOutputStream(1 << 20);
                byte[] buf = new byte[64 * 1024];
                int n;
                while ((n = in.read(buf)) > 0) {
                    bo.write(buf, 0, n);
                    if (bo.size() > 32 * 1024 * 1024) break;
                }
                data = bo.toByteArray();
            }
            final int total = data.length;
            if (total <= 0) return notFound();

            HttpRange.Range rg = HttpRange.parse(header(reqHeaders, "Range"), total);
            int len = rg.length();
            HashMap<String, String> h = new HashMap<>();
            h.put("Accept-Ranges", "bytes");
            h.put("Content-Length", String.valueOf(len));
            h.put("Access-Control-Allow-Origin", "*");
            h.put("Cache-Control", "no-store");
            if (rg.partial) h.put("Content-Range", "bytes " + rg.start + "-" + rg.end + "/" + total);
            ByteArrayInputStream body = new ByteArrayInputStream(data, rg.start, len);
            return new WebResourceResponse("video/mp4", null,
                    rg.partial ? 206 : 200, rg.partial ? "Partial Content" : "OK", h, body);
        } catch (Throwable t) {
            Log.w(TAG, "live miss " + name + " · " + t);
            return notFound();
        }
    }

    /* ---------------- JS 桥：YohakuZzz（JavaBridge 线程调用） ---------------- */

    private class Bridge {
        @JavascriptInterface
        public String bootstrap() {
            return trustedPage() ? host.zzzBootstrapJson() : "";
        }

        @JavascriptInterface
        public String dynamic() {
            return trustedPage() ? host.zzzDynamicJson() : "";
        }

        @JavascriptInterface
        public String info() {
            return trustedPage() ? host.zzzInfoJson() : "";
        }

        @JavascriptInterface
        public void launch(String pkg) {
            if (!trustedPage() || pkg == null || pkg.isEmpty()) return;
            main.post(() -> { if (!destroyed) host.zzzOnLaunch(pkg); });
        }

        @JavascriptInterface
        public void openSettings() {
            if (!trustedPage()) return;
            main.post(() -> { if (!destroyed) host.zzzOnOpenSettings(); });
        }

        @JavascriptInterface
        public void setFavs(String json) {
            if (!trustedPage()) return;
            main.post(() -> { if (!destroyed) host.zzzOnSetFavs(json); });
        }

        @JavascriptInterface
        public void haptic() {
            if (!trustedPage()) return;
            main.post(() -> { if (!destroyed) host.zzzOnHaptic(); });
        }

        @JavascriptInterface
        public void page(String p) {
            if (!trustedPage()) return;
            lastPage = "apps".equals(p) ? "apps" : "desk";
            main.post(() -> {
                if (destroyed) return;
                // 切页后补一帧整层重绘（配合页面内 kickRepaint 一起兜底，防止 WebView 丢 tile 缺图）
                try { web.invalidate(); } catch (Throwable ignored) { Logs.once("ZzzSkinView.java:606", ignored); }
                host.zzzOnPage(lastPage);
            });
        }

        /** 隔空投送：CH.01 桌面点了「移除照片」→ 宿主清掉最近一张投送照片的桌面副本 */
        @JavascriptInterface
        public void dropClear() {
            if (!trustedPage()) return;
            main.post(() -> { if (!destroyed) host.zzzOnDropClear(); });
        }
    }
}