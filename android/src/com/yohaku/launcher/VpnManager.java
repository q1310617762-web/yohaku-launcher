package com.yohaku.launcher;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.VpnService;
import android.os.Build;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 余白内置 VPN 的配置与状态。
 *
 * 这里只负责把机场节点链接翻译成 Xray-core 的配置，真正的 TUN 与进程由
 * {@link XrayVpnService} 管理。支持 vless / vmess / trojan / shadowsocks 四种
 * 常见分享链接，够覆盖主流机场；不做第三方客户端适配。
 */
public final class VpnManager {

    public static final String ACTION_START = "com.yohaku.launcher.VPN_START";
    public static final String ACTION_STOP = "com.yohaku.launcher.VPN_STOP";
    public static final String ACTION_STATE = "com.yohaku.launcher.VPN_STATE";
    public static final String EXTRA_ERROR = "error";
    public static final String EXTRA_RUNNING = "running";

    private static final String PREF = "yohaku_vpn";
    private static final String KEY_URI = "uri";
    private static final String KEY_NAME = "name";
    private static final String KEY_SUB = "subscription";
    private static final String KEY_NODES = "nodes";
    /** 上次成功刷新订阅的时间戳（毫秒）；0 = 从没刷新过 */
    private static final String KEY_SUB_AT = "subscription_at";
    /** 订阅自动刷新最短间隔：6 小时。机场换 IP 一般不会比这更频繁，
    更密的轮询只会增加订阅服务器压力（有些机场对频繁拉取会限流/封订阅） */
    private static final long SUB_MIN_INTERVAL_MS = 6L * 60L * 60L * 1000L;

    /** 由 XrayVpnService 在同一进程里更新，桌面只读。 */
    public static volatile boolean running = false;
    public static volatile String lastError = null;

    private VpnManager() {}

    // ================= 配置存取 =================

    public static String uri(Context c) {
        try {
            return c.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString(KEY_URI, "");
        } catch (Exception e) {
            return "";
        }
    }

    public static boolean configured(Context c) {
        return !uri(c).trim().isEmpty();
    }

    public static String nodeName(Context c) {
        String saved = "";
        try {
            saved = c.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString(KEY_NAME, "");
        } catch (Exception ignored) { Logs.once("VpnManager.java:74", ignored); }
        if (saved != null && !saved.trim().isEmpty()) return saved.trim();
        try {
            Profile p = parse(uri(c));
            return p.name;
        } catch (Exception e) {
            return "";
        }
    }

    /** 保存并校验节点；失败会抛出带可读原因的异常。 */
    public static Profile save(Context c, String raw) throws Exception {
        Profile p = parse(raw);
        String normalized = raw.trim();
        JSONArray nodes = new JSONArray();
        nodes.put(normalized);
        SharedPreferences sp = c.getSharedPreferences(PREF, Context.MODE_PRIVATE);
        sp.edit().putString(KEY_URI, normalized)
                .putString(KEY_NAME, p.name)
                .putString(KEY_SUB, "")
                .putString(KEY_NODES, nodes.toString())
                .apply();
        return p;
    }

    /** 订阅导入后保存的完整节点列表；节点按订阅顺序排列。 */
    public static List<Profile> nodes(Context c) {
        List<Profile> out = new ArrayList<>();
        try {
            SharedPreferences sp = c.getSharedPreferences(PREF, Context.MODE_PRIVATE);
            String json = sp.getString(KEY_NODES, "");
            if (!json.trim().isEmpty()) {
                JSONArray arr = new JSONArray(json);
                for (int i = 0; i < arr.length(); i++) {
                    String raw = arr.optString(i, "");
                    if (raw.trim().isEmpty()) continue;
                    try {
                        Profile p = parse(raw);
                        if (!p.host.isEmpty()) out.add(p);
                    } catch (Exception ignored) { Logs.once("VpnManager.java:113", ignored); }
                }
            }
            if (out.isEmpty()) {
                String raw = uri(c);
                if (!raw.trim().isEmpty()) out.add(parse(raw));
            }
        } catch (Exception ignored) { Logs.once("VpnManager.java:120", ignored); }
        return out;
    }

    /** 只切换当前使用的节点，保留订阅节点列表。 */
    public static void selectNode(Context c, Profile p) {
        if (p == null || p.raw == null || p.raw.trim().isEmpty()) return;
        c.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
                .putString(KEY_URI, p.raw.trim())
                .putString(KEY_NAME, p.name)
                .apply();
    }

    public static int nodeCount(Context c) {
        try {
            String json = c.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString(KEY_NODES, "");
            if (json.trim().isEmpty()) return 0;
            return new JSONArray(json).length();
        } catch (Exception e) {
            return 0;
        }
    }

    public static String subscription(Context c) {
        try {
            return c.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString(KEY_SUB, "");
        } catch (Exception e) {
            return "";
        }
    }

    /** 上次成功刷新订阅的时间（毫秒）；0 表示从未刷新 */
    public static long subscriptionUpdatedAt(Context c) {
        try {
            return c.getSharedPreferences(PREF, Context.MODE_PRIVATE).getLong(KEY_SUB_AT, 0L);
        } catch (Exception e) {
            return 0L;
        }
    }

    /** 配了订阅地址，且距上次刷新已超过 {@link #SUB_MIN_INTERVAL_MS}（或从没刷过） */
    public static boolean subscriptionDue(Context c) {
        if (!isSubscription(subscription(c))) return false;
        long at = subscriptionUpdatedAt(c);
        return at <= 0 || System.currentTimeMillis() - at > SUB_MIN_INTERVAL_MS;
    }

    /** 距上次刷新过了多久（毫秒）；从没刷过返回 Long.MAX_VALUE */
    public static long sinceRefresh(Context c) {
        long at = subscriptionUpdatedAt(c);
        return at <= 0 ? Long.MAX_VALUE : System.currentTimeMillis() - at;
    }

    public static boolean isSubscription(String raw) {
        if (raw == null) return false;
        String s = raw.trim().toLowerCase(Locale.ROOT);
        return s.startsWith("http://") || s.startsWith("https://");
    }

    /**
     * 导入机场订阅：下载订阅内容（通常是 base64 的节点列表），挑一个可用的真实节点。
     * 过滤掉「剩余流量 / 套餐到期 / 官网」这类信息节点。
     */
    public static Profile saveSubscription(Context c, String url) throws Exception {
        return importSubscription(c, url, true);
    }

    /** 只刷新订阅节点列表，不改变当前正在使用的节点。 */
    public static Profile refreshSubscription(Context c) throws Exception {
        String url = subscription(c);
        if (url == null || url.trim().isEmpty()) {
            throw new IllegalArgumentException("还没有保存订阅地址");
        }
        return importSubscription(c, url, false);
    }

    private static Profile importSubscription(Context c, String url, boolean selectFirst) throws Exception {
        lastRefreshSwitch = null;
        String body = download(url);
        String text = body;
        if (!text.contains("://")) {
            try {
                text = new String(decodeBase64(text), "UTF-8");
            } catch (Exception ignored) { Logs.once("VpnManager.java:203", ignored); }
        }
        String chosen = "";
        String fallback = "";
        Profile chosenProfile = null;
        JSONArray nodes = new JSONArray();
        for (String line : text.split("\\r?\\n")) {
            String s = line.trim();
            if (s.isEmpty() || s.startsWith("#")) continue;
            String low = s.toLowerCase(Locale.ROOT);
            if (!low.startsWith("vless://") && !low.startsWith("vmess://")
                    && !low.startsWith("trojan://") && !low.startsWith("ss://")) continue;
            try {
                Profile p = parse(s);
                if (p.host.isEmpty()) continue;
                if (fallback.isEmpty()) fallback = s;
                if (!isInfoNode(p.name)) {
                    nodes.put(s);
                    if (chosen.isEmpty()) {
                        chosen = s;
                        chosenProfile = p;
                    }
                }
            } catch (Exception ignored) { Logs.once("VpnManager.java:226", ignored); }
        }
        if (chosen.isEmpty()) chosen = fallback;
        if (chosen.isEmpty() || chosenProfile == null) {
            // fallback 也可能被解析过但没保存 Profile；再解析一次
            if (chosen.isEmpty()) throw new IllegalArgumentException("订阅里没有可用节点");
            chosenProfile = parse(chosen);
        }
        if (nodes.length() == 0) nodes.put(chosen);

        // 新列表就绪后，先判断「当前在用的节点」还在不在——机场换 IP / 改端口 / 撤节点时，
        // 旧链接会静默失效（连不上但界面看着正常），这是「节点过期」最主要的表现。
        String switchedTo = null;
        if (!selectFirst) {
            String oldUri = uri(c).trim();
            String oldName = nodeName(c);
            if (!oldUri.isEmpty() && !containsNode(nodes, oldUri)) {
                String migrated = findByName(nodes, oldName);
                String use = !migrated.isEmpty() ? migrated : chosen;
                try {
                    Profile np = parse(use);
                    switchedTo = np.name;
                } catch (Exception ignored) {
                    switchedTo = "";
                }
                chosen = use;
            }
        }

        SharedPreferences.Editor editor = c.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
                .putString(KEY_SUB, url.trim())
                .putString(KEY_NODES, nodes.toString())
                .putLong(KEY_SUB_AT, System.currentTimeMillis());
        if (selectFirst || switchedTo != null) {
            Profile fp = parse(chosen);
            editor.putString(KEY_URI, chosen).putString(KEY_NAME, fp.name);
            chosenProfile = fp;
        }
        editor.apply();
        lastRefreshSwitch = switchedTo;
        return chosenProfile;
    }

    /** 最近一次订阅刷新是否把当前节点自动迁到了新列表（null = 没动） */
    public static volatile String lastRefreshSwitch = null;

    private static boolean containsNode(JSONArray nodes, String raw) {
        if (raw == null) return false;
        String t = raw.trim();
        for (int i = 0; i < nodes.length(); i++) {
            if (t.equals(nodes.optString(i, "").trim())) return true;
        }
        return false;
    }

    /** 按名字在新列表里找等价节点（机场换 IP 时名字通常不变）；找不到返回空串 */
    private static String findByName(JSONArray nodes, String name) {
        if (name == null || name.trim().isEmpty()) return "";
        String want = name.trim();
        for (int i = 0; i < nodes.length(); i++) {
            String s = nodes.optString(i, "");
            if (s.trim().isEmpty()) continue;
            try {
                if (want.equals(parse(s).name)) return s;
            } catch (Exception ignored) { Logs.once("VpnManager.java:290", ignored); }
        }
        return "";
    }

    private static boolean isInfoNode(String name) {
        if (name == null) return false;
        String n = name.toLowerCase(Locale.ROOT);
        String[] bad = {"剩余", "流量", "到期", "套餐", "官网", "重置", "距离", "订阅", "客服", "过期"};
        for (String b : bad) if (n.contains(b)) return true;
        return false;
    }

    private static String download(String url) throws Exception {
        java.net.HttpURLConnection conn = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
        conn.setConnectTimeout(9000);
        conn.setReadTimeout(12000);
        conn.setInstanceFollowRedirects(true);
        conn.setRequestProperty("User-Agent", "v2rayNG/1.10.10");
        conn.setRequestProperty("Accept", "*/*");
        try {
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) throw new IllegalArgumentException("订阅返回 HTTP " + code);
            // try-with-resources：原先 in.close() 在末尾，read 抛异常（超时/断流）时流不会关
            try (InputStream in = conn.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                return out.toString("UTF-8");
            }
        } finally {
            conn.disconnect();
        }
    }

    public static void clear(Context c) {
        try {
            c.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().clear().apply();
        } catch (Exception ignored) { Logs.once("VpnManager.java:329", ignored); }
    }

    // ================= 启停 =================

    public static Intent prepare(Context c) {
        try {
            return VpnService.prepare(c);
        } catch (Exception e) {
            return null;
        }
    }

    public static void start(Context c) {
        lastError = null;
        Intent i = new Intent(c, XrayVpnService.class).setAction(ACTION_START);
        try {
            android.util.Log.i("YohakuVPN", "request startForegroundService");
            if (Build.VERSION.SDK_INT >= 26) {
                try {
                    c.startForegroundService(i);
                    android.util.Log.i("YohakuVPN", "startForegroundService returned");
                } catch (Exception fgs) {
                    android.util.Log.w("YohakuVPN", "startForegroundService failed, fallback startService", fgs);
                    c.startService(i);
                    android.util.Log.i("YohakuVPN", "fallback startService returned");
                }
            } else {
                c.startService(i);
                android.util.Log.i("YohakuVPN", "startService returned");
            }
        } catch (Exception e) {
            lastError = shortMessage(e);
            android.util.Log.e("YohakuVPN", "startService failed", e);
        }
    }

    public static void stop(Context c) {
        try {
            c.startService(new Intent(c, XrayVpnService.class).setAction(ACTION_STOP));
        } catch (Exception e) {
            try { c.stopService(new Intent(c, XrayVpnService.class)); } catch (Exception ignored) { Logs.once("VpnManager.java:370", ignored); }
            lastError = shortMessage(e);
        }
    }

    public static void publishState(Context c, boolean on, String error) {
        running = on;
        lastError = error;
        try {
            c.sendBroadcast(new Intent(ACTION_STATE)
                    .setPackage(c.getPackageName())
                    .putExtra(EXTRA_RUNNING, on)
                    .putExtra(EXTRA_ERROR, error));
        } catch (Exception ignored) { Logs.once("VpnManager.java:383", ignored); }
    }

    private static String shortMessage(Throwable t) {
        String m = t == null ? "" : t.getMessage();
        if (m == null || m.trim().isEmpty()) m = t == null ? "未知错误" : t.getClass().getSimpleName();
        if (m.length() > 120) m = TextUtil.clamp(m, 120);
        return m;
    }

    // ================= 分享链接解析 =================

    public static final class Profile {
        public String raw = "";
        public String protocol = "";
        public String name = "";
        public String host = "";
        public int port = 443;

        public String uuid = "";
        public String password = "";
        public String method = "";
        public int alterId = 0;
        public String vmessSecurity = "auto";

        public String security = "none";      // none / tls / reality
        public String network = "tcp";        // tcp / ws / grpc / httpupgrade / xhttp / h2
        public String sni = "";
        public String hostHeader = "";
        public String path = "";
        public String serviceName = "";
        public String flow = "";
        public String publicKey = "";
        public String shortId = "";
        public String spiderX = "";
        public String fingerprint = "";
        public String alpn = "";
        public boolean allowInsecure = false;
    }

    public static Profile parse(String raw) throws Exception {
        if (raw == null) throw new IllegalArgumentException("节点链接为空");
        String s = raw.trim().replace("\r", "").replace("\n", "").replace(" ", "");
        if (s.isEmpty()) throw new IllegalArgumentException("节点链接为空");

        String lower = s.toLowerCase(Locale.ROOT);
        Profile p;
        if (lower.startsWith("vless://")) p = parseVless(s);
        else if (lower.startsWith("vmess://")) p = parseVmess(s);
        else if (lower.startsWith("trojan://")) p = parseTrojan(s);
        else if (lower.startsWith("ss://")) p = parseShadowsocks(s);
        else throw new IllegalArgumentException("只认识 vless / vmess / trojan / ss:// 分享链接");
        p.raw = s;
        return p;
    }

    private static Profile parseVless(String raw) throws Exception {
        URI u = new URI(raw);
        Profile p = baseUri(u, "vless");
        String user = decode(u.getRawUserInfo());
        if (user.isEmpty()) throw new IllegalArgumentException("VLESS 缺少 UUID");
        p.uuid = user;
        Map<String, String> q = query(u.getRawQuery());

        p.security = q.getOrDefault("security", "none").toLowerCase(Locale.ROOT);
        p.network = q.getOrDefault("type", "tcp").toLowerCase(Locale.ROOT);
        p.sni = first(q, "sni", "serverName", "peer");
        p.hostHeader = first(q, "host", "authority");
        p.path = first(q, "path");
        p.serviceName = first(q, "serviceName", "service");
        p.flow = first(q, "flow");
        p.publicKey = first(q, "pbk", "publicKey");
        p.shortId = first(q, "sid", "shortId");
        p.spiderX = first(q, "spx", "spiderX");
        p.fingerprint = first(q, "fp", "fingerprint");
        p.alpn = first(q, "alpn");
        p.allowInsecure = truthy(first(q, "allowInsecure", "insecure", "skipCertVerify"));
        if (p.sni.isEmpty()) p.sni = p.hostHeader;
        if (p.sni.isEmpty() && !p.host.isEmpty()) p.sni = p.host;
        if (p.network.isEmpty()) p.network = "tcp";
        if (p.security.isEmpty()) p.security = "none";
        if (p.path.isEmpty() && ("ws".equals(p.network) || "httpupgrade".equals(p.network)
                || "xhttp".equals(p.network) || "h2".equals(p.network))) p.path = "/";
        if ("reality".equals(p.security) && p.publicKey.isEmpty())
            throw new IllegalArgumentException("REALITY 节点缺少 pbk 公钥");
        return p;
    }

    private static Profile parseVmess(String raw) throws Exception {
        String body = raw.substring("vmess://".length());
        int hash = body.indexOf('#');
        if (hash >= 0) body = body.substring(0, hash);
        String json = new String(decodeBase64(body), "UTF-8");
        JSONObject o = new JSONObject(json.trim());
        Profile p = new Profile();
        p.protocol = "vmess";
        p.name = opt(o, "ps");
        if (p.name.isEmpty()) p.name = opt(o, "remarks");
        p.host = opt(o, "add");
        p.port = optInt(o, "port", 443);
        p.uuid = opt(o, "id");
        p.alterId = optInt(o, "aid", 0);
        p.vmessSecurity = opt(o, "scy");
        if (p.vmessSecurity.isEmpty()) p.vmessSecurity = "auto";
        p.network = opt(o, "net");
        if (p.network.isEmpty()) p.network = "tcp";
        p.hostHeader = opt(o, "host");
        p.path = opt(o, "path");
        p.sni = opt(o, "sni");
        if (p.sni.isEmpty()) p.sni = p.hostHeader;
        p.alpn = opt(o, "alpn");
        p.fingerprint = opt(o, "fp");
        String tls = opt(o, "tls").toLowerCase(Locale.ROOT);
        p.security = (tls.equals("tls") || tls.equals("reality")) ? tls : "none";
        p.allowInsecure = truthy(opt(o, "allowInsecure"));
        if (p.host.isEmpty() || p.uuid.isEmpty())
            throw new IllegalArgumentException("VMess 节点缺少地址或 UUID");
        if (p.name.isEmpty()) p.name = p.host + ":" + p.port;
        if (p.path.isEmpty() && ("ws".equals(p.network)
                || "httpupgrade".equals(p.network) || "h2".equals(p.network))) p.path = "/";
        return p;
    }

    private static Profile parseTrojan(String raw) throws Exception {
        URI u = new URI(raw);
        Profile p = baseUri(u, "trojan");
        p.password = decode(u.getRawUserInfo());
        if (p.password.isEmpty()) throw new IllegalArgumentException("Trojan 缺少密码");
        Map<String, String> q = query(u.getRawQuery());
        p.security = q.getOrDefault("security", "tls").toLowerCase(Locale.ROOT);
        p.network = q.getOrDefault("type", "tcp").toLowerCase(Locale.ROOT);
        p.sni = first(q, "sni", "serverName", "peer");
        p.hostHeader = first(q, "host", "authority");
        p.path = first(q, "path");
        p.serviceName = first(q, "serviceName", "service");
        p.alpn = first(q, "alpn");
        p.fingerprint = first(q, "fp", "fingerprint");
        p.allowInsecure = truthy(first(q, "allowInsecure", "insecure", "skipCertVerify"));
        if (p.sni.isEmpty()) p.sni = p.hostHeader;
        if (p.sni.isEmpty() && !p.host.isEmpty()) p.sni = p.host;
        if (p.security.isEmpty()) p.security = "tls";
        if (p.path.isEmpty() && ("ws".equals(p.network)
                || "httpupgrade".equals(p.network) || "h2".equals(p.network))) p.path = "/";
        return p;
    }

    private static Profile parseShadowsocks(String raw) throws Exception {
        String body = raw.substring("ss://".length());
        int hash = body.indexOf('#');
        String fragment = "";
        if (hash >= 0) {
            fragment = body.substring(hash + 1);
            body = body.substring(0, hash);
        }
        int qm = body.indexOf('?');
        if (qm >= 0) body = body.substring(0, qm);

        String userInfo;
        String hostPort;
        int at = body.lastIndexOf('@');
        if (at >= 0) {
            userInfo = body.substring(0, at);
            hostPort = body.substring(at + 1);
        } else {
            // 旧版 ss://base64(method:password@host:port)
            String decoded = new String(decodeBase64(body), "UTF-8");
            int a = decoded.lastIndexOf('@');
            if (a < 0) throw new IllegalArgumentException("Shadowsocks 链接格式不正确");
            userInfo = decoded.substring(0, a);
            hostPort = decoded.substring(a + 1);
        }
        String method;
        String password;
        int colon = userInfo.indexOf(':');
        if (colon >= 0) {
            method = decode(userInfo.substring(0, colon));
            password = decode(userInfo.substring(colon + 1));
        } else {
            String decoded = new String(decodeBase64(userInfo), "UTF-8");
            int c2 = decoded.indexOf(':');
            if (c2 < 0) throw new IllegalArgumentException("Shadowsocks 缺少加密方式或密码");
            method = decoded.substring(0, c2);
            password = decoded.substring(c2 + 1);
        }
        String host;
        int port;
        if (hostPort.startsWith("[")) {
            int end = hostPort.indexOf(']');
            if (end < 0) throw new IllegalArgumentException("Shadowsocks 地址格式不正确");
            host = hostPort.substring(1, end);
            port = Integer.parseInt(hostPort.substring(end + 2));
        } else {
            int c = hostPort.lastIndexOf(':');
            if (c < 0) throw new IllegalArgumentException("Shadowsocks 缺少端口");
            host = hostPort.substring(0, c);
            port = Integer.parseInt(hostPort.substring(c + 1));
        }
        Profile p = new Profile();
        p.protocol = "shadowsocks";
        p.host = host;
        p.port = port;
        p.method = method;
        p.password = password;
        p.name = fragment.isEmpty() ? host + ":" + port : decode(fragment);
        return p;
    }

    private static Profile baseUri(URI u, String protocol) throws Exception {
        Profile p = new Profile();
        p.protocol = protocol;
        String host = u.getHost();
        if (host == null || host.isEmpty()) {
            String auth = u.getRawAuthority();
            if (auth != null) {
                int at = auth.lastIndexOf('@');
                String hp = at >= 0 ? auth.substring(at + 1) : auth;
                if (hp.startsWith("[")) {
                    int end = hp.indexOf(']');
                    host = end > 0 ? hp.substring(1, end) : hp;
                    if (end > 0 && hp.length() > end + 2)
                        p.port = Integer.parseInt(hp.substring(end + 2));
                } else {
                    int c = hp.lastIndexOf(':');
                    if (c > 0) {
                        host = hp.substring(0, c);
                        p.port = Integer.parseInt(hp.substring(c + 1));
                    } else {
                        host = hp;
                    }
                }
            }
        }
        if (host == null || host.isEmpty()) throw new IllegalArgumentException("节点缺少服务器地址");
        p.host = host;
        if (u.getPort() > 0) p.port = u.getPort();
        String frag = u.getRawFragment();
        p.name = frag == null || frag.isEmpty() ? host + ":" + p.port : decode(frag);
        return p;
    }

    private static Map<String, String> query(String raw) {
        HashMap<String, String> out = new HashMap<>();
        if (raw == null || raw.isEmpty()) return out;
        for (String part : raw.split("&")) {
            if (part.isEmpty()) continue;
            int eq = part.indexOf('=');
            String k = eq >= 0 ? part.substring(0, eq) : part;
            String v = eq >= 0 ? part.substring(eq + 1) : "";
            out.put(decode(k).toLowerCase(Locale.ROOT), decode(v));
        }
        return out;
    }

    private static String first(Map<String, String> q, String... keys) {
        for (String k : keys) {
            String v = q.get(k.toLowerCase(Locale.ROOT));
            if (v != null && !v.trim().isEmpty()) return v.trim();
        }
        return "";
    }

    private static boolean truthy(String s) {
        if (s == null) return false;
        String v = s.trim().toLowerCase(Locale.ROOT);
        return v.equals("1") || v.equals("true") || v.equals("yes") || v.equals("on");
    }

    private static String decode(String s) {
        if (s == null) return "";
        try {
            return URLDecoder.decode(s, "UTF-8");
        } catch (Exception e) {
            return s;
        }
    }

    private static byte[] decodeBase64(String s) throws Exception {
        String v = s.trim();
        try {
            return Base64.decode(v, Base64.URL_SAFE | Base64.NO_WRAP);
        } catch (Exception ignored) {
            return Base64.decode(v, Base64.DEFAULT | Base64.NO_WRAP);
        }
    }

    private static String opt(JSONObject o, String k) {
        String v = o.optString(k, "");
        return v == null ? "" : v.trim();
    }

    private static int optInt(JSONObject o, String k, int def) {
        Object v = o.opt(k);
        if (v instanceof Number) return ((Number) v).intValue();
        try { return Integer.parseInt(String.valueOf(v)); } catch (Exception e) { return def; }
    }

    // ================= Xray 配置生成 =================

    /** 生成完整的 Xray config.json；抛异常说明节点字段不足以连接。 */
    public static String buildConfig(Context c) throws Exception {
        Profile p = parse(uri(c));
        return buildConfig(p, -1);
    }

    public static String buildConfig(Context c, int tunFd) throws Exception {
        Profile p = parse(uri(c));
        return buildConfig(p, tunFd);
    }

    public static String buildConfig(Profile p) throws Exception {
        return buildConfig(p, -1);
    }

    /**
     * @param tunFd VpnService 建好的 TUN fd。Android 上 Xray 的 tun inbound 不自己建接口，
     *              必须通过配置根部的 env.xray.tun.fd 接管系统 TUN。传 -1 仅用于本地校验。
     */
    public static String buildConfig(Profile p, int tunFd) throws Exception {
        JSONObject root = new JSONObject();
        root.put("log", new JSONObject().put("loglevel", "warning"));
        if (tunFd >= 0) {
            JSONObject env = new JSONObject();
            env.put("xray.tun.fd", Integer.toString(tunFd));
            root.put("env", env);
        }

        JSONArray inbounds = new JSONArray();
        JSONObject tun = new JSONObject();
        tun.put("protocol", "tun");
        JSONObject tunSettings = new JSONObject();
        tunSettings.put("name", "yohaku0");
        tunSettings.put("mtu", 1500);
        tun.put("settings", tunSettings);
        inbounds.put(tun);
        root.put("inbounds", inbounds);

        // 内置 DNS：TUN 收到的 53 端口查询交给 dns 出站处理，避免把 DNS 当普通 UDP 丢给机场。
        JSONObject dns = new JSONObject();
        JSONArray dnsServers = new JSONArray();
        dnsServers.put("1.1.1.1");
        dnsServers.put("8.8.8.8");
        dns.put("servers", dnsServers);
        dns.put("queryStrategy", "UseIP");
        root.put("dns", dns);

        JSONObject proxy = new JSONObject();
        proxy.put("tag", "proxy");
        JSONObject stream = streamSettings(p);
        if (p.protocol.equals("vless")) {
            proxy.put("protocol", "vless");
            JSONObject settings = new JSONObject();
            JSONArray vnext = new JSONArray();
            JSONObject server = new JSONObject();
            server.put("address", p.host);
            server.put("port", p.port);
            JSONArray users = new JSONArray();
            JSONObject user = new JSONObject();
            user.put("id", p.uuid);
            user.put("encryption", "none");
            if (!p.flow.isEmpty()) user.put("flow", p.flow);
            users.put(user);
            server.put("users", users);
            vnext.put(server);
            settings.put("vnext", vnext);
            proxy.put("settings", settings);
        } else if (p.protocol.equals("vmess")) {
            proxy.put("protocol", "vmess");
            JSONObject settings = new JSONObject();
            JSONArray vnext = new JSONArray();
            JSONObject server = new JSONObject();
            server.put("address", p.host);
            server.put("port", p.port);
            JSONArray users = new JSONArray();
            JSONObject user = new JSONObject();
            user.put("id", p.uuid);
            user.put("alterId", p.alterId);
            user.put("security", p.vmessSecurity);
            users.put(user);
            server.put("users", users);
            vnext.put(server);
            settings.put("vnext", vnext);
            proxy.put("settings", settings);
        } else if (p.protocol.equals("trojan")) {
            proxy.put("protocol", "trojan");
            JSONObject settings = new JSONObject();
            JSONArray servers = new JSONArray();
            JSONObject server = new JSONObject();
            server.put("address", p.host);
            server.put("port", p.port);
            server.put("password", p.password);
            servers.put(server);
            settings.put("servers", servers);
            proxy.put("settings", settings);
        } else if (p.protocol.equals("shadowsocks")) {
            proxy.put("protocol", "shadowsocks");
            JSONObject settings = new JSONObject();
            JSONArray servers = new JSONArray();
            JSONObject server = new JSONObject();
            server.put("address", p.host);
            server.put("port", p.port);
            server.put("method", p.method);
            server.put("password", p.password);
            server.put("uot", true);
            servers.put(server);
            settings.put("servers", servers);
            proxy.put("settings", settings);
        } else {
            throw new IllegalArgumentException("不支持的协议：" + p.protocol);
        }
        if (stream != null) proxy.put("streamSettings", stream);

        JSONArray outbounds = new JSONArray();
        outbounds.put(proxy);
        outbounds.put(new JSONObject().put("protocol", "freedom").put("tag", "direct"));
        outbounds.put(new JSONObject().put("protocol", "dns").put("tag", "dns-out"));
        root.put("outbounds", outbounds);

        JSONObject routing = new JSONObject();
        routing.put("domainStrategy", "AsIs");
        JSONArray rules = new JSONArray();
        JSONObject dnsRule = new JSONObject();
        dnsRule.put("type", "field");
        dnsRule.put("port", "53");
        dnsRule.put("outboundTag", "dns-out");
        rules.put(dnsRule);
        JSONObject all = new JSONObject();
        all.put("type", "field");
        all.put("network", "tcp,udp");
        all.put("outboundTag", "proxy");
        rules.put(all);
        routing.put("rules", rules);
        root.put("routing", routing);
        return root.toString(2);
    }

    private static JSONObject streamSettings(Profile p) throws Exception {
        if ("tcp".equals(p.network) && "none".equals(p.security)) return null;
        JSONObject s = new JSONObject();
        s.put("network", p.network);
        if ("tls".equals(p.security)) {
            s.put("security", "tls");
            JSONObject tls = new JSONObject();
            if (!p.sni.isEmpty()) tls.put("serverName", p.sni);
            tls.put("allowInsecure", p.allowInsecure);
            if (!p.alpn.isEmpty()) tls.put("alpn", splitAlpn(p.alpn));
            if (!p.fingerprint.isEmpty()) tls.put("fingerprint", p.fingerprint);
            s.put("tlsSettings", tls);
        } else if ("reality".equals(p.security)) {
            s.put("security", "reality");
            JSONObject reality = new JSONObject();
            reality.put("serverName", p.sni);
            reality.put("fingerprint", p.fingerprint.isEmpty() ? "chrome" : p.fingerprint);
            reality.put("publicKey", p.publicKey);
            if (!p.shortId.isEmpty()) reality.put("shortId", p.shortId);
            if (!p.spiderX.isEmpty()) reality.put("spiderX", p.spiderX);
            s.put("realitySettings", reality);
        }
        if ("ws".equals(p.network)) {
            JSONObject ws = new JSONObject();
            ws.put("path", p.path.isEmpty() ? "/" : p.path);
            if (!p.hostHeader.isEmpty()) {
                JSONObject headers = new JSONObject();
                headers.put("Host", p.hostHeader);
                ws.put("headers", headers);
            }
            s.put("wsSettings", ws);
        } else if ("grpc".equals(p.network)) {
            JSONObject grpc = new JSONObject();
            if (!p.serviceName.isEmpty()) grpc.put("serviceName", p.serviceName);
            s.put("grpcSettings", grpc);
        } else if ("httpupgrade".equals(p.network)) {
            JSONObject hu = new JSONObject();
            hu.put("path", p.path.isEmpty() ? "/" : p.path);
            if (!p.hostHeader.isEmpty()) hu.put("host", p.hostHeader);
            s.put("httpupgradeSettings", hu);
        } else if ("xhttp".equals(p.network)) {
            JSONObject xhttp = new JSONObject();
            xhttp.put("path", p.path.isEmpty() ? "/" : p.path);
            if (!p.hostHeader.isEmpty()) xhttp.put("host", p.hostHeader);
            s.put("xhttpSettings", xhttp);
        } else if ("h2".equals(p.network)) {
            JSONObject http = new JSONObject();
            http.put("path", p.path.isEmpty() ? "/" : p.path);
            if (!p.hostHeader.isEmpty()) {
                JSONArray hosts = new JSONArray();
                hosts.put(p.hostHeader);
                http.put("host", hosts);
            }
            s.put("httpSettings", http);
        } else if (!"tcp".equals(p.network)) {
            throw new IllegalArgumentException("暂不支持传输方式：" + p.network);
        }
        return s;
    }

    private static JSONArray splitAlpn(String alpn) {
        JSONArray out = new JSONArray();
        for (String x : alpn.split(",")) {
            if (!x.trim().isEmpty()) out.put(x.trim());
        }
        return out;
    }

    // 让编辑器/诊断日志里不出现未转义的控制字符；URLEncoder 仅用于辅助文本。
    static String encodeHint(String s) {
        try { return URLEncoder.encode(s, "UTF-8"); } catch (Exception e) { return s; }
    }
}
