package com.yohaku.launcher;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.util.Size;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.ConnectException;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 余白投送 · 多设备共享文件夹（0.3.212）
 *
 * 电脑端（机场流量管家）维护一份「逻辑共享文件夹」索引：不管文件是发给手机、平板还是广播，
 * 所有终端看到的是同一份列表；原件分别落在被投送设备的 Download/余白投送（手机/平板）
 * 和电脑的「图片」根目录。任何终端删掉其中一个文件，其它设备只静默删本地副本，不弹提醒、不响提示音；
 * 只有发起删除的那台设备显示「已删除 · 其它设备将同步删除」。
 *
 * 本类负责：
 *   · 本机收到的文件 fid → MediaStore content:// 的映射（lib_local）
 *   · 电脑端删除墓碑的增量游标（lib_del_rev + /api/flash?lsince=）
 *   · 本机主动删除 / 系统「文件管理」里删掉后，待上报给电脑的删除队列（lib_pending_del）
 *   · 远程共享文件按需拉回本机 Download/余白投送（点开别台设备收到的文件时）
 */
public final class DropLibrary {
    private static final String TAG = "DropLibrary";
    private static final String PREFS = DropFlash.PREFS;
    private static final String K_LOCAL = "lib_local";            // {fid:{uri,name,at}}
    private static final String K_DEL_REV = "lib_del_rev";        // int，-1 = 还没同步过
    private static final String K_PENDING = "lib_pending_del";    // [fid,...]
    private static final String ALBUM_DIR = "余白投送";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private DropLibrary() { }

    private static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static String deviceName(Context c) {
        String m = "";
        try { m = Build.MODEL == null ? "" : Build.MODEL.trim(); } catch (Throwable t) { m = ""; }
        if (m.isEmpty()) m = "余白设备";
        return m.length() > 28 ? m.substring(0, 28) : m;
    }

    public static String serverIp(Context c) {
        String ip = prefs(c).getString(DropFlash.K_IP, "");
        return ip == null ? "" : ip;
    }

    public static int serverPort(Context c) {
        return prefs(c).getInt(DropFlash.K_PORT, 38921);
    }

    // ------------------------------------------------------------------ 本机副本映射
    private static synchronized JSONObject localMap(Context c) {
        String raw = prefs(c).getString(K_LOCAL, "");
        if (raw != null && !raw.isEmpty()) {
            try { return new JSONObject(raw); } catch (Throwable t) { Logs.once("DropLibrary.java:map", t); }
        }
        return new JSONObject();
    }

    private static synchronized void saveLocalMap(Context c, JSONObject m) {
        try { prefs(c).edit().putString(K_LOCAL, m.toString()).apply(); } catch (Throwable t) { Logs.once("DropLibrary.java:mapw", t); }
    }

    /** 保存成功后登记：fid → 本机 Download/余白投送 里的 MediaStore Uri。 */
    public static void recordLocal(Context c, String fid, Uri uri, String name) {
        if (fid == null || fid.isEmpty() || uri == null) return;
        synchronized (DropLibrary.class) {
            JSONObject m = localMap(c);
            try {
                JSONObject o = new JSONObject();
                o.put("uri", uri.toString());
                o.put("name", name == null ? "" : name);
                o.put("at", System.currentTimeMillis());
                m.put(fid, o);
                saveLocalMap(c, m);
            } catch (Throwable t) { Logs.once("DropLibrary.java:rec", t); }
        }
    }

    /** 返回 {uriString, displayName}；没有映射返回 null。 */
    public static String[] localRef(Context c, String fid) {
        if (c == null || fid == null || fid.isEmpty()) return null;
        if (fid.startsWith("local:")) {
            long id;
            try { id = Long.parseLong(fid.substring(6)); } catch (Throwable t) { return null; }
            Cursor cur = null;
            try {
                Uri coll = MediaStore.Downloads.EXTERNAL_CONTENT_URI;
                cur = c.getContentResolver().query(coll, new String[]{MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME},
                        MediaStore.MediaColumns._ID + "=?", new String[]{String.valueOf(id)}, null);
                if (cur == null || !cur.moveToFirst()) return null;
                String name = cur.getString(1);
                Uri uri = ContentUris.withAppendedId(coll, id);
                return new String[]{uri.toString(), name == null ? "" : name};
            } catch (Throwable t) {
                return null;
            } finally {
                if (cur != null) try { cur.close(); } catch (Throwable t) { Logs.once("DropLibrary.java:localRef", t); }
            }
        }
        synchronized (DropLibrary.class) {
            JSONObject o = localMap(c).optJSONObject(fid);
            if (o == null) return null;
            String uri = o.optString("uri", "");
            if (uri.isEmpty()) return null;
            return new String[]{uri, o.optString("name", "")};
        }
    }

    public static boolean isLocalOnlyFid(String fid) {
        return fid != null && fid.startsWith("local:");
    }

    public static boolean isLocal(Context c, String fid) {
        return localRef(c, fid) != null;
    }

    /** 本机文件（仅本机，不在共享库索引里）直接删 MediaStore 副本，不产生电脑端墓碑。 */
    public static String deleteLocalOnly(Context c, String fid) {
        if (!isLocalOnlyFid(fid)) return "";
        String[] ref = localRef(c, fid);
        if (ref == null) return "";
        deleteMediaUri(c, ref[0]);
        return ref[1] == null ? "" : ref[1];
    }

    private static String kindOf(String name, String mime) {
        String m = mime == null ? "" : mime.toLowerCase(Locale.US);
        String n = name == null ? "" : name.toLowerCase(Locale.US);
        if (m.startsWith("image/") || n.matches(".*\\.(jpg|jpeg|png|gif|webp|bmp|heic|heif)$")) return "image";
        if (m.startsWith("video/") || n.matches(".*\\.(mp4|m4v|mkv|mov|avi|webm)$")) return "video";
        if (m.startsWith("audio/") || n.matches(".*\\.(mp3|wav|flac|aac|ogg|m4a)$")) return "audio";
        if (m.contains("zip") || m.contains("rar") || m.contains("7z") || n.matches(".*\\.(zip|rar|7z|tar|gz)$")) return "archive";
        if (m.startsWith("text/") || m.contains("pdf") || m.contains("word") || m.contains("excel") || m.contains("powerpoint")
                || n.matches(".*\\.(txt|md|pdf|doc|docx|xls|xlsx|ppt|pptx|json|xml|csv)$")) return "doc";
        return "file";
    }

    /**
     * 列出本机 Download/余白投送 里的文件（含电脑端投送收到的、LocalSend 附近互传收到的）。
     * 电脑不在线时也能在共享文件夹页看到并管理本机文件；能和共享库 fid 对上的沿用共享库 fid，
     * 这样离线删除仍会进待同步队列，连上电脑后补报。
     */
    public static List<JSONObject> listLocalFiles(Context c) {
        List<JSONObject> out = new ArrayList<>();
        if (c == null) return out;
        Map<String, String> uriToFid = new HashMap<>();
        try {
            JSONObject m = localMap(c);
            Iterator<String> it = m.keys();
            while (it.hasNext()) {
                String fid = it.next();
                JSONObject o = m.optJSONObject(fid);
                if (o == null) continue;
                String u = o.optString("uri", "");
                if (!u.isEmpty()) uriToFid.put(u, fid);
            }
        } catch (Throwable t) {
            Logs.once("DropLibrary.java:listLocalMap", t);
        }
        Cursor cur = null;
        try {
            String rel = Environment.DIRECTORY_DOWNLOADS + "/" + ALBUM_DIR + "/";
            Uri coll = MediaStore.Downloads.EXTERNAL_CONTENT_URI;
            cur = c.getContentResolver().query(coll, new String[]{
                    MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME,
                    MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.MIME_TYPE,
                    MediaStore.MediaColumns.DATE_MODIFIED
            }, MediaStore.MediaColumns.RELATIVE_PATH + " LIKE ?", new String[]{rel + "%"},
                    MediaStore.MediaColumns.DATE_MODIFIED + " DESC");
            if (cur == null) return out;
            Set<String> usedFid = new HashSet<>();
            while (cur.moveToNext()) {
                long id = cur.getLong(0);
                String name = cur.getString(1);
                long size = cur.getLong(2);
                String mime = cur.getString(3);
                long mtime = cur.getLong(4);
                if (name == null || name.isEmpty()) continue;
                Uri uri = ContentUris.withAppendedId(coll, id);
                String mapped = uriToFid.get(uri.toString());
                String fid = mapped != null && !mapped.isEmpty() ? mapped : ("local:" + id);
                if (!usedFid.add(fid)) continue;
                String kind = kindOf(name, mime);
                JSONObject f = new JSONObject();
                try {
                    f.put("fid", fid);
                    f.put("name", name);
                    f.put("size", size);
                    f.put("kind", kind);
                    f.put("mtime", mtime);
                    f.put("has_thumb", "image".equals(kind));
                    f.put("sensitive", false);
                    f.put("target_name", "本机");
                    f.put("target", "local");
                    f.put("_uri", uri.toString());
                    out.add(f);
                } catch (Throwable t) {
                    Logs.once("DropLibrary.java:listLocalObj", t);
                }
            }
        } catch (Throwable t) {
            Logs.once("DropLibrary.java:listLocal", t);
        } finally {
            if (cur != null) try { cur.close(); } catch (Throwable t) { Logs.once("DropLibrary.java:listLocalClose", t); }
        }
        return out;
    }

    /** 合并电脑共享库列表 + 本机 Download/余白投送 里有但共享库列表没出现的文件。 */
    public static JSONObject withLocalFiles(Context c, JSONObject data) {
        JSONObject out = new JSONObject();
        JSONArray files = new JSONArray();
        Set<String> fids = new HashSet<>();
        Set<String> nameSizes = new HashSet<>();
        Map<String, String> fidByNameSize = new HashMap<>();
        try {
            if (data != null) {
                Iterator<String> it = data.keys();
                while (it.hasNext()) {
                    String k = it.next();
                    if ("files".equals(k)) continue;
                    out.put(k, data.opt(k));
                }
            }
            JSONArray src = data == null ? null : data.optJSONArray("files");
            if (src != null) {
                for (int i = 0; i < src.length(); i++) {
                    JSONObject f = src.optJSONObject(i);
                    if (f == null) continue;
                    files.put(f);
                    String fid = f.optString("fid", "");
                    String ns = f.optString("name", "") + "\u0000" + f.optLong("size", -1);
                    if (!fid.isEmpty()) fids.add(fid);
                    nameSizes.add(ns);
                    fidByNameSize.put(ns, fid);
                }
            }
        } catch (Throwable t) {
            Logs.once("DropLibrary.java:mergeHub", t);
        }
        int localAdded = 0;
        for (JSONObject lf : listLocalFiles(c)) {
            String fid = lf.optString("fid", "");
            String ns = lf.optString("name", "") + "\u0000" + lf.optLong("size", -1);
            if (fids.contains(fid)) continue;
            if (nameSizes.contains(ns)) {
                // 共享库里有同名同大小的条目但还没建立 fid→本机 Uri 映射（例如旧版投送留下的副本）：
                // 补登记映射，让它直接显示为「本机已存」，电脑离线也能打开/删除同步
                String sharedFid = fidByNameSize.get(ns);
                String uri = lf.optString("_uri", "");
                if (sharedFid != null && !sharedFid.isEmpty() && !uri.isEmpty()) {
                    recordLocal(c, sharedFid, Uri.parse(uri), lf.optString("name", ""));
                    fids.add(sharedFid);
                }
                continue;
            }
            files.put(lf);
            fids.add(fid);
            nameSizes.add(ns);
            fidByNameSize.put(ns, fid);
            localAdded++;
        }
        try {
            out.put("ok", true);
            out.put("files", files);
            out.put("local_only", localAdded);
        } catch (Throwable t) {
            Logs.once("DropLibrary.java:mergeOut", t);
        }
        return out;
    }

    /** 本机下载目录里的图片缩略图（给共享文件夹页本机行/离线行用）。 */
    public static Bitmap localThumb(Context c, String fid) {
        String[] ref = localRef(c, fid);
        if (ref == null) return null;
        try {
            return c.getContentResolver().loadThumbnail(Uri.parse(ref[0]), new Size(160, 160), null);
        } catch (Throwable t) {
            Logs.once("DropLibrary.java:localThumb", t);
            return null;
        }
    }

    /** 从映射里取走并返回 {uri,name}（不删 MediaStore 本身）。 */
    private static synchronized String[] takeLocal(Context c, String fid) {
        JSONObject m = localMap(c);
        JSONObject o = m.optJSONObject(fid);
        if (o == null) return null;
        m.remove(fid);
        saveLocalMap(c, m);
        return new String[]{o.optString("uri", ""), o.optString("name", "")};
    }

    public static boolean uriExists(Context c, String uriStr) {
        if (uriStr == null || uriStr.isEmpty()) return false;
        Cursor cur = null;
        try {
            cur = c.getContentResolver().query(Uri.parse(uriStr), new String[]{MediaStore.MediaColumns._ID},
                    null, null, null);
            if (cur == null) return true;      // 查不到结果时不误删
            return cur.moveToFirst();
        } catch (SecurityException se) {
            return true;                        // 没权限查就认为还在，绝不误发删除
        } catch (Throwable t) {
            return true;
        } finally {
            if (cur != null) try { cur.close(); } catch (Throwable t) { Logs.once("DropLibrary.java:cur", t); }
        }
    }

    /** 删除 MediaStore 里的本机副本（已不存在也算成功）。 */
    public static boolean deleteMediaUri(Context c, String uriStr) {
        if (uriStr == null || uriStr.isEmpty()) return true;
        try {
            c.getContentResolver().delete(Uri.parse(uriStr), null, null);
            return true;
        } catch (Throwable t) {
            Logs.w(TAG, "delete media fail " + uriStr + ": " + t);
            return false;
        }
    }

    /**
     * 本机发起删除（App 内共享文件夹页）：删本机 Download/余白投送 副本，并记入待同步删除队列。
     * 返回被删文件名（本来就不在本机则返回空串）。提醒 Toast 由调用方在合适时机显示。
     */
    public static String deleteLocalAndQueue(Context c, String fid) {
        String[] ref = fid == null ? null : takeLocal(c, fid);
        String name = "";
        if (ref != null) {
            name = ref[1] == null ? "" : ref[1];
            deleteMediaUri(c, ref[0]);
        }
        addPending(c, fid);
        return name;
    }

    /** 其它设备（电脑）删了：静默删掉本机副本与映射，不弹任何提醒。 */
    public static String deleteLocalSilent(Context c, String fid) {
        if (fid == null || fid.isEmpty()) return "";
        String[] ref = takeLocal(c, fid);
        if (ref == null) return "";
        deleteMediaUri(c, ref[0]);
        return ref[1] == null ? "" : ref[1];
    }

    // ------------------------------------------------------------------ 待上报删除队列
    private static synchronized JSONArray pendingArr(Context c) {
        String raw = prefs(c).getString(K_PENDING, "");
        if (raw != null && !raw.isEmpty()) {
            try { return new JSONArray(raw); } catch (Throwable t) { Logs.once("DropLibrary.java:penda", t); }
        }
        return new JSONArray();
    }

    private static synchronized void savePending(Context c, JSONArray a) {
        try { prefs(c).edit().putString(K_PENDING, a.toString()).apply(); } catch (Throwable t) { Logs.once("DropLibrary.java:pendw", t); }
    }

    public static synchronized void addPending(Context c, String fid) {
        if (fid == null || fid.isEmpty()) return;
        JSONArray a = pendingArr(c);
        for (int i = 0; i < a.length(); i++) if (fid.equals(a.optString(i))) return;
        a.put(fid);
        savePending(c, a);
    }

    public static synchronized void removePending(Context c, String fid) {
        JSONArray a = pendingArr(c);
        JSONArray b = new JSONArray();
        for (int i = 0; i < a.length(); i++) {
            String s = a.optString(i);
            if (!fid.equals(s)) b.put(s);
        }
        savePending(c, b);
    }

    public static synchronized List<String> pendingList(Context c) {
        JSONArray a = pendingArr(c);
        List<String> out = new ArrayList<>();
        for (int i = 0; i < a.length(); i++) {
            String s = a.optString(i);
            if (!s.isEmpty()) out.add(s);
        }
        return out;
    }

    /** 连上电脑后把本机发起的删除补报给 hub（离线删除也能在下次连上时同步到其它设备）。 */
    public static int flushPending(Context c, String ip, int port) {
        if (ip == null || ip.isEmpty() || port <= 0) return pendingList(c).size();
        List<String> list = pendingList(c);
        if (list.isEmpty()) return 0;
        String from = enc(deviceName(c));
        int left = 0;
        for (String fid : list) {
            boolean ok = postEmpty("http://" + ip + ":" + port + "/api/library/delete?fid=" + enc(fid)
                    + "&from=" + from, 2500);
            if (ok) removePending(c, fid);
            else left++;
        }
        return left;
    }

    // ------------------------------------------------------------------ 删除墓碑同步（轮询响应）
    public static int lastDelRev(Context c) {
        return prefs(c).getInt(K_DEL_REV, -1);
    }

    /**
     * 应用 /api/flash 响应里的共享文件夹变化：
     *   · deleted: 兼容设备已删的 fid → 静默删本地副本
     *   · lib_reset: 电脑端索引重置 → 本机映射里不在 active_fids 的副本全部静默删掉
     * 不弹提醒、不响提示音；返回静默删掉的本机文件数。
     */
    public static int applySyncResult(Context c, JSONObject o) {
        if (o == null) return 0;
        int removed = 0;
        try {
            if (o.optBoolean("lib_reset", false)) {
                JSONArray act = o.optJSONArray("active_fids");
                JSONObject keep = new JSONObject();
                if (act != null) for (int i = 0; i < act.length(); i++) keep.put(act.optString(i), true);
                JSONObject map = localMap(c);
                List<String> gone = new ArrayList<>();
                Iterator<String> it = map.keys();
                while (it.hasNext()) {
                    String fid = it.next();
                    if (!keep.optBoolean(fid, false)) gone.add(fid);
                }
                for (String fid : gone) {
                    if (!deleteLocalSilent(c, fid).isEmpty()) removed++;
                }
            } else {
                JSONArray del = o.optJSONArray("deleted");
                if (del != null) {
                    for (int i = 0; i < del.length(); i++) {
                        JSONObject d = del.optJSONObject(i);
                        String fid = d == null ? "" : d.optString("fid", "");
                        if (fid.isEmpty()) continue;
                        if (!deleteLocalSilent(c, fid).isEmpty()) removed++;
                    }
                }
            }
            int cur = lastDelRev(c);
            int rev = o.optInt("del_rev", cur);
            if (rev != cur) prefs(c).edit().putInt(K_DEL_REV, rev).apply();
        } catch (Throwable t) {
            Logs.w(TAG, "apply sync fail: " + t);
        }
        return removed;
    }

    // ------------------------------------------------------------------ 系统「文件管理」里被删后的检测
    private static final Object CHECK_LOCK = new Object();
    private static long lastCheckAt = 0L;

    /**
     * MediaStore 变化后检查：本机收到过的文件如果在系统「文件管理」里被用户删了，
     * 就把它加入待同步删除队列，并在本机（发起删除的设备）提示一次；
     * 等轮询线程连上电脑后补报删除，其它设备静默删掉自己的副本。
     */
    public static void checkExternalDeletions(Context c) {
        final Context app = c.getApplicationContext();
        long now = System.currentTimeMillis();
        synchronized (CHECK_LOCK) {
            if (now - lastCheckAt < 250) return;   // 自己保存/删除时的 MediaStore 通知风暴做一下节流
            lastCheckAt = now;
        }
        List<String> names = new ArrayList<>();
        try {
            synchronized (DropLibrary.class) {
                JSONObject m = localMap(app);
                List<String> fids = new ArrayList<>();
                Iterator<String> it = m.keys();
                while (it.hasNext()) fids.add(it.next());
                for (String fid : fids) {
                    JSONObject o = m.optJSONObject(fid);
                    if (o == null) continue;
                    String uri = o.optString("uri", "");
                    if (uri.isEmpty()) continue;
                    if (!uriExists(app, uri)) {
                        m.remove(fid);
                        names.add(o.optString("name", "文件"));
                        addPending(app, fid);
                    }
                }
                if (!names.isEmpty()) saveLocalMap(app, m);
            }
        } catch (Throwable t) {
            Logs.once("DropLibrary.java:extchk", t);
            return;
        }
        if (names.isEmpty()) return;
        final String msg = names.size() == 1
                ? "已删除「" + names.get(0) + "」· 其它设备将同步删除"
                : "已删除 " + names.size() + " 个文件 · 其它设备将同步删除";
        MAIN.post(new Runnable() {
            @Override public void run() {
                try { Toast.makeText(app, msg, Toast.LENGTH_SHORT).show(); } catch (Throwable t) { Logs.once("DropLibrary.java:exctoast", t); }
            }
        });
        try { DropFlash.wakePollFromLibrary(); } catch (Throwable t) { Logs.once("DropLibrary.java:wake", t); }
    }

    // ------------------------------------------------------------------ 网络：共享列表 / 缩略图 / 原件 / 删除
    private static String enc(String s) {
        try { return URLEncoder.encode(s == null ? "" : s, "UTF-8"); } catch (Throwable t) { return ""; }
    }

    private static String readAll(InputStream in) throws Exception {
        BufferedReader br = new BufferedReader(new InputStreamReader(in, "UTF-8"));
        StringBuilder sb = new StringBuilder();
        String line;
        while ((line = br.readLine()) != null) sb.append(line);
        br.close();
        return sb.toString();
    }

    private static boolean postEmpty(String url, int timeoutMs) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(timeoutMs);
            c.setReadTimeout(timeoutMs);
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setFixedLengthStreamingMode(0);
            OutputStream os = c.getOutputStream();
            os.close();
            int code = c.getResponseCode();
            if (code != 200) return false;
            try { readAll(c.getInputStream()); } catch (Throwable t) { Logs.once("DropLibrary.java:postread", t); }
            return true;
        } catch (Throwable t) {
            return false;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    /** 直接向电脑端 DELETE 一个共享文件（200 = 成功；失败时调用方会留在 pending 队列等重试）。 */
    public static boolean requestDelete(Context c, String ip, int port, String fid) {
        if (ip == null || ip.isEmpty() || port <= 0 || fid == null || fid.isEmpty()) return false;
        return postEmpty("http://" + ip + ":" + port + "/api/library/delete?fid=" + enc(fid)
                + "&from=" + enc(deviceName(c)), 2600);
    }

    /** GET /api/library → {ok,del_rev,files:[...],devices:[...]}；连不上返回 null。 */
    public static JSONObject fetchLibrary(Context c, String ip, int port) {
        if (ip == null || ip.isEmpty() || port <= 0) return null;
        HttpURLConnection conn = null;
        try {
            URL u = new URL("http://" + ip + ":" + port + "/api/library");
            conn = (HttpURLConnection) u.openConnection();
            conn.setConnectTimeout(2200);
            conn.setReadTimeout(4500);
            if (conn.getResponseCode() != 200) return null;
            String s = readAll(conn.getInputStream());
            JSONObject o = new JSONObject(s);
            if (!o.optBoolean("ok")) return null;
            try { reconcileLocalByNames(c, o); } catch (Throwable t) { Logs.once("DropLibrary.java:recon", t); }
            return o;
        } catch (Throwable t) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /**
     * 0.3.213：把旧版 0.3.211 已保存到 Download/余白投送 的文件按「文件名 + 大小」认领回共享库映射。
     * 旧版保存时还没带 fid，不认领的话共享页会显示成「在别的设备」、删除时也删不到本机原件。
     */
    private static synchronized void reconcileLocalByNames(Context c, JSONObject o) {
        JSONArray files = o == null ? null : o.optJSONArray("files");
        if (files == null || files.length() == 0) return;
        JSONObject m = localMap(c);
        boolean changed = false;
        java.util.Set<String> usedUris = new java.util.HashSet<>();
        Iterator<String> it0 = m.keys();
        while (it0.hasNext()) {
            JSONObject e = m.optJSONObject(it0.next());
            if (e != null) usedUris.add(e.optString("uri", ""));
        }
        // 收集 Download/余白投送 里现有文件：displayName → [{uri,size}]
        java.util.Map<String, List<String[]>> disk = new java.util.HashMap<>();
        Cursor cur = null;
        try {
            String rel = Environment.DIRECTORY_DOWNLOADS + "/" + ALBUM_DIR + "/";
            cur = c.getContentResolver().query(MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    new String[]{MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME,
                            MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.RELATIVE_PATH},
                    MediaStore.MediaColumns.RELATIVE_PATH + " LIKE ?",
                    new String[]{rel + "%"}, null);
            if (cur != null) {
                while (cur.moveToNext()) {
                    long id = cur.getLong(0);
                    String dn = cur.getString(1);
                    long sz = cur.getLong(2);
                    if (dn == null || dn.isEmpty()) continue;
                    Uri uri = android.content.ContentUris.withAppendedId(
                            MediaStore.Downloads.EXTERNAL_CONTENT_URI, id);
                    List<String[]> lst = disk.get(dn);
                    if (lst == null) { lst = new ArrayList<>(); disk.put(dn, lst); }
                    lst.add(new String[]{uri.toString(), String.valueOf(sz)});
                }
            }
        } catch (Throwable t) {
            Logs.once("DropLibrary.java:reconq", t);
        } finally {
            if (cur != null) try { cur.close(); } catch (Throwable t) { Logs.once("DropLibrary.java:reconc", t); }
        }
        if (disk.isEmpty()) return;
        for (int i = 0; i < files.length(); i++) {
            JSONObject f = files.optJSONObject(i);
            if (f == null) continue;
            String fid = f.optString("fid", "");
            String name = f.optString("name", "");
            long size = f.optLong("size", -1);
            if (fid.isEmpty() || name.isEmpty() || m.has(fid)) continue;
            List<String[]> lst = disk.get(name);
            if (lst == null) continue;
            String pickUri = "", pickName = "";
            for (String[] cand : lst) {
                if (cand[0].isEmpty() || usedUris.contains(cand[0])) continue;
                if (size >= 0 && cand[1] != null && !cand[1].isEmpty()
                        && Long.parseLong(cand[1]) != size && lst.size() > 1) continue;
                pickUri = cand[0]; pickName = name; break;
            }
            if (pickUri.isEmpty()) {
                // 文件唯一但大小不同（例如图片被重新编码）也认领，避免旧文件永久无法同步删
                for (String[] cand : lst) {
                    if (!cand[0].isEmpty() && !usedUris.contains(cand[0])) { pickUri = cand[0]; pickName = name; break; }
                }
            }
            if (pickUri.isEmpty()) continue;
            try {
                JSONObject v = new JSONObject();
                v.put("uri", pickUri);
                v.put("name", pickName);
                v.put("at", System.currentTimeMillis());
                m.put(fid, v);
                usedUris.add(pickUri);
                changed = true;
            } catch (Throwable t) { Logs.once("DropLibrary.java:reconw", t); }
        }
        if (changed) saveLocalMap(c, m);
    }

    /** GET /api/thumb?fid= → JPEG 字节；没有缩略图返回 null。 */
    public static byte[] fetchThumb(Context c, String ip, int port, String fid) {
        if (ip == null || ip.isEmpty() || port <= 0 || fid == null || fid.isEmpty()) return null;
        HttpURLConnection conn = null;
        InputStream in = null;
        try {
            URL u = new URL("http://" + ip + ":" + port + "/api/thumb?fid=" + enc(fid));
            conn = (HttpURLConnection) u.openConnection();
            conn.setConnectTimeout(2200);
            conn.setReadTimeout(3500);
            if (conn.getResponseCode() != 200) return null;
            in = conn.getInputStream();
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[16 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            return bo.toByteArray();
        } catch (Throwable t) {
            return null;
        } finally {
            if (in != null) try { in.close(); } catch (Throwable t) { Logs.once("DropLibrary.java:thin", t); }
            if (conn != null) conn.disconnect();
        }
    }

    private static String mimeOf(String name) {
        String n = name == null ? "" : name.toLowerCase(java.util.Locale.ROOT);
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

    private static String uniqueName(Context c, String relPath, String name) {
        String base = name, dot = "";
        int d = name.lastIndexOf('.');
        if (d > 0) { base = name.substring(0, d); dot = name.substring(d); }
        ContentResolver cr = c.getContentResolver();
        Uri coll = MediaStore.Downloads.EXTERNAL_CONTENT_URI;
        for (int i = 1; i <= 100; i++) {
            String test = i == 1 ? name : base + " (" + i + ")" + dot;
            Cursor cur = null;
            try {
                cur = cr.query(coll, new String[]{MediaStore.MediaColumns._ID},
                        MediaStore.MediaColumns.RELATIVE_PATH + "=? AND " + MediaStore.MediaColumns.DISPLAY_NAME + "=?",
                        new String[]{relPath, test}, null);
                if (cur == null || !cur.moveToFirst()) return test;
            } catch (Throwable t) {
                return test;
            } finally {
                if (cur != null) try { cur.close(); } catch (Throwable t) { Logs.once("DropLibrary.java:uniq", t); }
            }
        }
        return base + "_" + System.currentTimeMillis() + dot;
    }

    /**
     * 共享文件夹里某文件不在本机（是发给别的设备的），用户点「打开」时按需拉回本机：
     * 下载到 Download/余白投送 并登记 fid 映射，之后它就和本机收到的副本一样参与同步删除。
     */
    public static Uri fetchIntoLocal(Context c, String ip, int port, String fid, String name) {
        if (ip == null || ip.isEmpty() || port <= 0 || fid == null || fid.isEmpty()) return null;
        HttpURLConnection conn = null;
        InputStream in = null;
        OutputStream out = null;
        Uri uri = null;
        String rel = Environment.DIRECTORY_DOWNLOADS + "/" + ALBUM_DIR + "/";
        try {
            URL u = new URL("http://" + ip + ":" + port + "/api/library/file?fid=" + enc(fid));
            conn = (HttpURLConnection) u.openConnection();
            conn.setConnectTimeout(3000);
            conn.setReadTimeout(120000);
            if (conn.getResponseCode() != 200) return null;
            in = conn.getInputStream();
            String safe = name == null || name.isEmpty() ? "余白投送文件" : name.replaceAll("[\\\\/:*?\"<>|\\x00-\\x1f]", "_");
            String display = uniqueName(c, rel, safe);
            ContentResolver cr = c.getContentResolver();
            ContentValues v = new ContentValues();
            v.put(MediaStore.MediaColumns.DISPLAY_NAME, display);
            v.put(MediaStore.MediaColumns.MIME_TYPE, mimeOf(safe));
            v.put(MediaStore.MediaColumns.RELATIVE_PATH, rel);
            v.put(MediaStore.MediaColumns.IS_PENDING, 1);
            uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
            if (uri == null) return null;
            out = cr.openOutputStream(uri);
            if (out == null) throw new java.io.IOException("openOutputStream null");
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            out.flush();
            out.close();
            out = null;
            ContentValues done = new ContentValues();
            done.put(MediaStore.MediaColumns.IS_PENDING, 0);
            cr.update(uri, done, null, null);
            recordLocal(c, fid, uri, display);
            return uri;
        } catch (Throwable t) {
            Logs.w(TAG, "fetch into local fail: " + t);
            if (uri != null) try { c.getContentResolver().delete(uri, null, null); } catch (Throwable de) { Logs.once("DropLibrary.java:fetchdel", de); }
            return null;
        } finally {
            if (out != null) try { out.close(); } catch (Throwable t) { Logs.once("DropLibrary.java:fo", t); }
            if (in != null) try { in.close(); } catch (Throwable t) { Logs.once("DropLibrary.java:fi", t); }
            if (conn != null) conn.disconnect();
        }
    }

    /** 文件管理页「发送到电脑」：逐文件上传进度（index 从 1 开始）。 */
    public interface UploadProgress {
        void onProgress(int index, int total, String name, long sent, long totalBytes);
    }

    private static String queryDisplayName(Context c, Uri uri) {
        Cursor cur = null;
        try {
            cur = c.getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null);
            if (cur != null && cur.moveToFirst() && !cur.isNull(0)) {
                String v = cur.getString(0);
                if (v != null && !v.trim().isEmpty()) return v.trim();
            }
        } catch (Throwable t) {
            Logs.once("DropLibrary.java:qname", t);
        } finally {
            if (cur != null) try { cur.close(); } catch (Throwable t) { Logs.once("DropLibrary.java:qnclose", t); }
        }
        String seg = uri.getLastPathSegment();
        if (seg != null && !seg.trim().isEmpty()) {
            int cut = seg.lastIndexOf('/');
            if (cut >= 0) seg = seg.substring(cut + 1);
            if (!seg.trim().isEmpty()) return seg.trim();
        }
        return "余白投送文件";
    }

    private static long querySize(Context c, Uri uri) {
        Cursor cur = null;
        try {
            cur = c.getContentResolver().query(uri, new String[]{OpenableColumns.SIZE}, null, null, null);
            if (cur != null && cur.moveToFirst() && !cur.isNull(0)) {
                long v = cur.getLong(0);
                if (v >= 0) return v;
            }
        } catch (Throwable t) {
            Logs.once("DropLibrary.java:qsize", t);
        } finally {
            if (cur != null) try { cur.close(); } catch (Throwable t) { Logs.once("DropLibrary.java:qsclose", t); }
        }
        return -1;
    }

    /**
     * 文件管理页「发送到电脑」：把本机 Uri 上传到电脑共享库（POST /api/library/upload）。
     * 返回电脑端 JSON（含 fid/name/size）；失败抛 IOException，message 可直接给用户看。
     */
    public static JSONObject uploadToPc(Context c, String ip, int port, Uri uri, String preferredName,
                                        int index, int total, UploadProgress progress) throws Exception {
        if (c == null || uri == null) throw new IOException("没有选择文件");
        if (ip == null || ip.isEmpty() || port <= 0) throw new IOException("电脑不在线");
        String name = preferredName == null ? "" : preferredName.trim();
        if (name.isEmpty()) name = queryDisplayName(c, uri);
        long size = querySize(c, uri);
        File tmp = null;
        InputStream raw = null;
        InputStream in = null;
        OutputStream out = null;
        HttpURLConnection conn = null;
        try {
            raw = c.getContentResolver().openInputStream(uri);
            if (raw == null) throw new IOException("打不开这个文件");
            if (size < 0) {
                // 少数文件选择器不给 SIZE：先拷到 App cache 取得长度，保证电脑端能按 Content-Length 接收
                tmp = File.createTempFile("yh_upload_", ".tmp", c.getCacheDir());
                FileOutputStream fo = new FileOutputStream(tmp);
                try {
                    byte[] buf = new byte[128 * 1024];
                    int n;
                    while ((n = raw.read(buf)) > 0) fo.write(buf, 0, n);
                    fo.flush();
                } finally {
                    try { fo.close(); } catch (Throwable t) { Logs.once("DropLibrary.java:uptmpclose", t); }
                }
                try { raw.close(); } catch (Throwable t) { Logs.once("DropLibrary.java:uprawclose", t); }
                raw = null;
                size = tmp.length();
                in = new BufferedInputStream(new FileInputStream(tmp));
            } else {
                in = new BufferedInputStream(raw);
                raw = null;
            }
            if (size <= 0) throw new IOException("空文件不能发送");
            final String finalName = name;
            final long finalSize = size;
            if (progress != null) {
                try { progress.onProgress(index, total, finalName, 0, finalSize); } catch (Throwable t) { Logs.once("DropLibrary.java:upcb0", t); }
            }
            String url = "http://" + ip + ":" + port + "/api/library/upload?name=" + enc(finalName)
                    + "&from=" + enc(deviceName(c));
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(4000);
            conn.setReadTimeout(120000);
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/octet-stream");
            conn.setFixedLengthStreamingMode(finalSize);
            out = conn.getOutputStream();
            byte[] buf = new byte[256 * 1024];
            long sent = 0;
            long lastAt = 0;
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                sent += n;
                long now = android.os.SystemClock.uptimeMillis();
                if (progress != null && (now - lastAt >= 180 || sent >= finalSize)) {
                    try { progress.onProgress(index, total, finalName, sent, finalSize); } catch (Throwable t) { Logs.once("DropLibrary.java:upcb", t); }
                    lastAt = now;
                }
            }
            out.flush();
            try { out.close(); } catch (Throwable t) { Logs.once("DropLibrary.java:upoutclose", t); }
            out = null;
            int code = conn.getResponseCode();
            InputStream resp = code >= 200 && code < 300 ? conn.getInputStream() : conn.getErrorStream();
            String body = resp == null ? "" : readAll(resp);
            JSONObject o = null;
            try { o = new JSONObject(body); } catch (Throwable t) { Logs.once("DropLibrary.java:upjson", t); }
            if (code != 200 || o == null || !o.optBoolean("ok")) {
                String msg = o == null ? "" : o.optString("error", "");
                if (msg.isEmpty()) msg = "发送失败（HTTP " + code + "）";
                throw new IOException(msg);
            }
            return o;
        } catch (ConnectException ce) {
            throw new IOException("电脑不在线，请确认机场流量管家已打开");
        } catch (SocketTimeoutException ste) {
            throw new IOException("连接电脑超时，请确认和电脑连同一个 Wi-Fi");
        } finally {
            if (out != null) try { out.close(); } catch (Throwable t) { Logs.once("DropLibrary.java:upout", t); }
            if (in != null) try { in.close(); } catch (Throwable t) { Logs.once("DropLibrary.java:upin", t); }
            if (raw != null) try { raw.close(); } catch (Throwable t) { Logs.once("DropLibrary.java:upraw", t); }
            if (conn != null) conn.disconnect();
            if (tmp != null) {
                try { if (!tmp.delete()) tmp.deleteOnExit(); } catch (Throwable t) { Logs.once("DropLibrary.java:updel", t); }
            }
        }
    }
}