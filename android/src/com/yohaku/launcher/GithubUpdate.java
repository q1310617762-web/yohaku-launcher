package com.yohaku.launcher;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * GitHub Releases 更新检查。
 *
 * 只读公开仓库的 releases/latest；有比当前 versionName 更高的正式版本且对应 APK 资产已上传时，
 * 回调界面层在桌面弹更新提示。检查失败/无网络静默；手动检查才把失败和「已是最新」反馈给用户。
 */
final class GithubUpdate {
    static final String REPO = "q1310617762-web/yohaku-launcher";
    private static final String API_URL =
            "https://api.github.com/repos/" + REPO + "/releases/latest";
    private static final String PREFS = "yohaku_github_update";
    private static final String KEY_CHECK = "last_check";
    private static final String KEY_PROMPT_VER = "last_prompt_version";
    private static final String KEY_PROMPT_AT = "last_prompt_at";
    private static final long CHECK_INTERVAL_MS = 30L * 60L * 1000L;
    private static final long PROMPT_COOLDOWN_MS = 24L * 60L * 60L * 1000L;
    private static final int MAX_BODY = 1024 * 1024;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Object LOCK = new Object();
    private static boolean checking;

    private GithubUpdate() {
    }

    static final class Release {
        final String version;
        final String tag;
        final String releaseUrl;
        final String apkUrl;

        Release(String version, String tag, String releaseUrl, String apkUrl) {
            this.version = version;
            this.tag = tag;
            this.releaseUrl = releaseUrl;
            this.apkUrl = apkUrl;
        }
    }

    interface Listener {
        void onUpdate(Release release, boolean manual);
        void onUpToDate(boolean manual);
        void onError(boolean manual, String message);
    }

    private static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static String currentVersion(Context context) {
        try {
            PackageInfo pi = context.getPackageManager()
                    .getPackageInfo(context.getPackageName(), 0);
            return pi.versionName == null ? "0" : pi.versionName;
        } catch (Throwable t) {
            return "0";
        }
    }

    /** 自动检查是否到了 30 分钟节流时间；手动检查总是可以绕过。 */
    static boolean dueForAutomaticCheck(Context context) {
        long last = prefs(context).getLong(KEY_CHECK, 0L);
        return last <= 0L || System.currentTimeMillis() - last >= CHECK_INTERVAL_MS;
    }

    /**
     * 后台检查 GitHub。回调都在主线程；manual=true 时无论结果都会回调，
     * 自动检查只在发现应提示的新版本时回调。
     */
    static void check(final Context context, final boolean manual, final Listener listener) {
        if (context == null || listener == null) return;
        final Context app = context.getApplicationContext();
        if (!manual && !dueForAutomaticCheck(app)) return;
        synchronized (LOCK) {
            if (checking) {
                if (manual) {
                    MAIN.post(() -> listener.onError(true, "正在检查更新，请稍后再试"));
                }
                return;
            }
            checking = true;
        }
        Thread t = new Thread(() -> {
            try {
                Release release = fetch(app);
                prefs(app).edit()
                        .putLong(KEY_CHECK, System.currentTimeMillis())
                        .apply();
                if (release == null) {
                    if (manual) MAIN.post(() -> listener.onUpToDate(true));
                    return;
                }
                if (!manual && promptSuppressed(app, release.version)) return;
                Logs.d("GithubUpdate", "new release " + release.tag + " apk=" + release.apkUrl);
                MAIN.post(() -> listener.onUpdate(release, manual));
            } catch (final Throwable e) {
                prefs(app).edit()
                        .putLong(KEY_CHECK, System.currentTimeMillis())
                        .apply();
                Logs.w("GithubUpdate", "check failed: " + e.getMessage());
                if (manual) {
                    final String msg = e.getMessage() == null
                            ? "网络或 GitHub 暂时不可用" : e.getMessage();
                    MAIN.post(() -> listener.onError(true, msg));
                }
            } finally {
                synchronized (LOCK) {
                    checking = false;
                }
            }
        }, "yohaku-github-update");
        t.setDaemon(true);
        t.start();
    }

    /** 新版本提示实际展示后调用；同版本 24 小时内不自动重复弹。 */
    static void markPrompted(Context context, String version) {
        if (version == null) return;
        prefs(context).edit()
                .putString(KEY_PROMPT_VER, version)
                .putLong(KEY_PROMPT_AT, System.currentTimeMillis())
                .apply();
    }

    private static boolean promptSuppressed(Context context, String version) {
        SharedPreferences sp = prefs(context);
        String last = sp.getString(KEY_PROMPT_VER, "");
        long at = sp.getLong(KEY_PROMPT_AT, 0L);
        long now = System.currentTimeMillis();
        return version != null && version.equals(last) && at > 0L
                && now >= at && now - at < PROMPT_COOLDOWN_MS;
    }

    private static Release fetch(Context app) throws Exception {
        final String current = currentVersion(app);
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(API_URL).openConnection();
            conn.setConnectTimeout(7000);
            conn.setReadTimeout(9000);
            conn.setRequestMethod("GET");
            conn.setUseCaches(false);
            conn.setRequestProperty("Accept", "application/vnd.github+json");
            conn.setRequestProperty("X-GitHub-Api-Version", "2022-11-28");
            conn.setRequestProperty("User-Agent", "YohakuLauncher/" + current);
            int code = conn.getResponseCode();
            if (code != 200) throw new IOException("GitHub 返回 " + code);
            String body;
            try (InputStream in = conn.getInputStream()) {
                body = readBody(in);
            }
            JSONObject root = new JSONObject(body);
            String tag = root.optString("tag_name", "").trim();
            String version = UpdateVersion.normalize(tag);
            if (version.isEmpty()) throw new IOException("GitHub 未返回版本号");
            if (UpdateVersion.compare(version, current) <= 0) return null;

            String expected = "YOHAKU_" + version + ".apk";
            String apkUrl = "";
            String releaseUrl = root.optString("html_url",
                    "https://github.com/" + REPO + "/releases/latest");
            JSONArray assets = root.optJSONArray("assets");
            if (assets != null) {
                for (int i = 0; i < assets.length(); i++) {
                    JSONObject a = assets.optJSONObject(i);
                    if (a == null) continue;
                    String name = a.optString("name", "").trim();
                    String url = a.optString("browser_download_url", "").trim();
                    if (name.equalsIgnoreCase(expected) && !url.isEmpty()) {
                        apkUrl = url;
                        break;
                    }
                }
            }
            // Release 刚建好但 APK 尚未上传时不要弹，等下一轮检查。
            if (apkUrl.isEmpty()) throw new IOException("新版本的 APK 还没上传");
            return new Release(version, tag, releaseUrl, apkUrl);
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static String readBody(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        int total = 0;
        while ((n = in.read(buf)) > 0) {
            total += n;
            if (total > MAX_BODY) throw new IOException("GitHub 响应过大");
            out.write(buf, 0, n);
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }
}
