package com.yohaku.launcher;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicReferenceArray;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 绝区零皮肤 · 新闻快讯数据源（CH.01 通告条滚动 + CH.04 绳网推送新闻页共用）。
 *
 *   推送流（多来源聚合，并行抓取，按配额轮流混排 12 条，每路单独缓存、单个源挂掉不影响其它源）：
 *     1) IT之家 RSS（https://www.ithome.com/rss/）              科技 / 数码要闻快讯（4 条）
 *     2) 雷锋网 RSS（https://www.leiphone.com/feed）            AI / 智能产业（2 条）
 *     3) 快科技 RSS（https://rss.mydrivers.com/rss.aspx?Tid=1） 硬件 / 数码 / 汽车（2 条）
 *     4) 机核 RSS（https://www.gcores.com/rss）                游戏 / ACG（2 条）
 *     5) 游研社 RSS（https://www.yystv.cn/rss/feed）           游戏文化 / 独立游戏（2 条）
 *     6) 全部主源都失败时兜底：新浪科技滚动（feed.mix.sina.com.cn ... lid=2515）
 *   情报板独立数据源：Solidot 奇客资讯 RSS（https://www.solidot.org/index.rss），与推送流不是同一批内容
 *   都拿不到就继续用上次缓存（SharedPreferences）；连缓存都没有时页面用内置的新艾利都离线快讯
 * 输出 JSON（页面 ZZZHost.news 消费）：
 *   {"items":[{"t":"标题","u":"原文链接","d":"摘要","s":"来源","i":"首图 URL"},...],
 *    "src":"IT之家 · 雷锋网 · 快科技 · 机核 · 游研社","nsrc":5,"upd":"12:20","at":1798500000000,
 *    "board":[{"t":"标题","u":"原文链接","d":"简介","s":"Solidot"},...],"bsrc":"Solidot","bupd":"12:20"}
 *   （旧缓存里的纯字符串条目页面也兼容，直接当标题用；没有 i 字段时页面用内置 SVG 封面兜底）
 * 刷新节流：成功 TTL 10 分钟；失败退避 90 秒（页面随 updateClock 每 60 秒问一次，过期才真联网）。
 * 只用一个后台线程 + 每源一个守护抓取线程、只写 volatile / 同步块字段，不碰 Activity / View。
 */
public final class ZzzNews {

    private static final String TAG = "YohakuZzzNews";
    private static final String PREFS = "yohaku_zzz_news_v2";
    private static final String K_JSON = "json", K_AT = "at";
    private static final long TTL = 10L * 60 * 1000;
    private static final long RETRY = 90L * 1000;
    private static final int MAX_ITEMS = 12;
    private static final int MAX_BOARD = 12;
    private static final int MAX_SUM = 82;
    private static final int MAX_BDESC = 54;
    private static final int MAX_BODY = 1024 * 1024;
    private static final String UA = "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/126.0 Mobile Safari/537.36";
    private static final String URL_ITHOME = "https://www.ithome.com/rss/";
    private static final String URL_LEIPHONE = "https://www.leiphone.com/feed";
    private static final String URL_MYDRIVERS = "https://rss.mydrivers.com/rss.aspx?Tid=1";
    private static final String URL_GCORES = "https://www.gcores.com/rss";
    private static final String URL_YYSTV = "https://www.yystv.cn/rss/feed";
    private static final String URL_SINA_TECH = "https://feed.mix.sina.com.cn/api/roll/get?pageid=153&lid=2515&num=20&page=1";
    private static final String URL_SOLIDOT = "https://www.solidot.org/index.rss";
    /** 推送流来源槽位：0-4 为主源（并行抓取），5 为新浪科技兜底 */
    private static final int FEED_N = 6;
    private static final int FEED_FETCHERS = 5;
    private static final String[] FEED_NAMES = {"IT之家", "雷锋网", "快科技", "机核", "游研社", "新浪科技"};
    private static final String[] FEED_URLS = {URL_ITHOME, URL_LEIPHONE, URL_MYDRIVERS, URL_GCORES, URL_YYSTV};
    /** 每路配额（混排时的保底条数，合计 12）；其它来源缺货时剩余来源自动补满 */
    private static final int[] FEED_QUOTA = {4, 2, 2, 2, 2, 2};
    private static final Pattern RE_ITEM = Pattern.compile("<item>([\\s\\S]*?)</item>");
    private static final Pattern RE_TITLE = Pattern.compile("<title>([\\s\\S]*?)</title>");
    private static final Pattern RE_LINK = Pattern.compile("<link>([\\s\\S]*?)</link>");
    private static final Pattern RE_DESC = Pattern.compile("<description>([\\s\\S]*?)</description>");
    private static final Pattern RE_TAGS = Pattern.compile("<[^>]+>");
    private static final Pattern RE_ENTITY = Pattern.compile("&#(\\d{2,6});");
    private static final Pattern RE_IMG = Pattern.compile("<img[^>]+src\\s*=\\s*[\"']([^\"']+)[\"']", Pattern.CASE_INSENSITIVE);
    /** 正文里的署名行（雷锋网等）：作者丨 张三 编辑丨 李四 → 摘要里删掉 */
    private static final Pattern RE_BYLINE = Pattern.compile("\\s*(?:作者|编辑|责编|撰文|记者|出品)\\s*[丨|｜]\\s*[^\\s，。；、]{1,10}");

    private static volatile String json = "";
    private static volatile long fetchedAt = 0;
    private static volatile long lastAttemptAt = 0;
    private static volatile boolean running = false;
    /** 在途请求期间又有人要刷新：结束后补刷一次，并把回调挂到补刷上 */
    private static volatile boolean pendingRefresh = false;
    private static volatile Runnable pendingDone = null;

    /** 推送流（5 个主源 + 新浪兜底）每路单独缓存；只由后台线程与 load 访问（同步块内） */
    private static JSONArray[] feedParts = new JSONArray[FEED_N];
    private static JSONArray feedItems = null;
    private static String feedSrc = "", feedUpd = "";
    private static int feedN = 0;
    /** 情报板（Solidot 奇客资讯）独立缓存，一路抓取失败不影响另一路沿用旧值 */
    private static JSONArray boardItems = null;
    private static String boardUpd = "";

    private ZzzNews() { }

    /** 当前可用的新闻 JSON（没网也没缓存时返回空串 → 页面用离线快讯） */
    public static String json() { return json; }

    /** 冷启动：从缓存装载一次（不触网） */
    public static void load(Context c) {
        try {
            SharedPreferences sp = c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            String j = sp.getString(K_JSON, "");
            long at = sp.getLong(K_AT, 0);
            if (j != null && !j.isEmpty() && at > 0 && (json.isEmpty() || at > fetchedAt)) {
                synchronized (ZzzNews.class) {
                    json = j;
                    fetchedAt = at;
                    parseInto(j);
                }
            }
        } catch (Throwable t) {
            Logs.once("ZzzNews.java:load", t);
        }
    }

    /** 把缓存 JSON 拆回各路字段（旧缓存没有 board 字段时 boardItems 保持 null；旧单源条目按来源归槽） */
    private static void parseInto(String j) {
        try {
            JSONObject o = new JSONObject(j);
            JSONArray fi = o.optJSONArray("items");
            if (fi != null && fi.length() > 0) {
                feedItems = fi;
                feedSrc = o.optString("src", "");
                feedUpd = o.optString("upd", "");
                feedN = o.optInt("nsrc", 0);
                if (feedN == 0 && !feedSrc.isEmpty()) {
                    String[] parts = feedSrc.split(" · ");
                    feedN = parts.length;
                }
                JSONArray[] slots = new JSONArray[FEED_N];
                for (int i = 0; i < fi.length(); i++) {
                    JSONObject it = fi.optJSONObject(i);
                    if (it == null) continue;
                    int slot = slotOf(it.optString("s", ""));
                    if (slot < 0) continue;
                    if (slots[slot] == null) slots[slot] = new JSONArray();
                    slots[slot].put(it);
                }
                feedParts = slots;
            }
            JSONArray bi = o.optJSONArray("board");
            if (bi != null && bi.length() > 0) {
                boardItems = bi;
                boardUpd = o.optString("bupd", "");
            }
        } catch (Throwable ignored) {
            Logs.once("ZzzNews.java:parse", ignored);
        }
    }

    private static int slotOf(String name) {
        if (name == null) return -1;
        for (int i = 0; i < FEED_N; i++) {
            if (FEED_NAMES[i].equals(name)) return i;
        }
        return -1;
    }

    /** 过期才联网；拿到新数据后回调 onDone（在后台线程，调用方自己 post 到主线程） */
    public static void refresh(Context c, Runnable onDone) {
        if (running) {
            pendingRefresh = true;
            if (onDone != null) pendingDone = onDone;
            return;
        }
        long now = System.currentTimeMillis();
        if (now - fetchedAt < TTL) return;
        if (lastAttemptAt != 0 && now - lastAttemptAt < RETRY) return;   // 只有失败才退避
        running = true;
        final Context app = c.getApplicationContext();
        Thread worker = new Thread(() -> {
            boolean okFeed = false, okBoard = false;
            boolean ok = false;
            try {
                okFeed = refreshFeed();
            } catch (Throwable t) {
                android.util.Log.d(TAG, "feed failed: " + t);
            }
            try {
                okBoard = fetchSolidot();
            } catch (Throwable t) {
                android.util.Log.d(TAG, "solidot failed: " + t);
            }
            if (okFeed || okBoard) {
                synchronized (ZzzNews.class) {
                    ok = writeJson(app);
                }
            }
            if (ok) lastAttemptAt = 0;                          // 成功即清掉退避，下一轮只受 TTL 管
            else lastAttemptAt = System.currentTimeMillis();    // 失败才记退避时间，旧缓存继续用
            running = false;
            boolean again = pendingRefresh;
            pendingRefresh = false;
            if (again) {
                Runnable done = pendingDone != null ? pendingDone : onDone;
                pendingDone = null;
                fetchedAt = 0;                                  // 别被 TTL / 失败退避挡住补刷
                lastAttemptAt = 0;
                refresh(app, done);
                return;
            }
            pendingDone = null;
            if (ok && onDone != null) {
                try { onDone.run(); } catch (Throwable t) { Logs.once("ZzzNews.java:cb", t); }
            }
        }, "yohaku-zzz-news");
        try {
            worker.start();
        } catch (Throwable t) {
            running = false;
            android.util.Log.w(TAG, "cannot start news thread", t);
        }
    }

    /**
     * 并行抓 5 个主源（每源一个守护线程，最多等 16 秒），谁成功就更新谁那一路；
     * 全部主源都失败才用新浪科技兜底；全部失败返回 false（保留旧缓存 + 退避）。
     */
    private static boolean refreshFeed() {
        final AtomicReferenceArray<JSONArray> got = new AtomicReferenceArray<>(FEED_FETCHERS);
        Thread[] ts = new Thread[FEED_FETCHERS];
        for (int s = 0; s < FEED_FETCHERS; s++) {
            final int slot = s;
            Thread th = new Thread(() -> {
                try {
                    JSONArray arr = rssItems(FEED_URLS[slot], FEED_NAMES[slot]);
                    if (arr != null && arr.length() > 0) got.set(slot, arr);
                } catch (Throwable t) {
                    android.util.Log.d(TAG, FEED_NAMES[slot] + " failed: " + t);
                }
            }, "yohaku-news-" + slot);
            th.setDaemon(true);
            ts[s] = th;
            try {
                th.start();
            } catch (Throwable t) {
                Logs.once("ZzzNews.java:start", t);
            }
        }
        long deadline = System.currentTimeMillis() + 16000;
        for (Thread th : ts) {
            if (th == null) continue;
            long left = deadline - System.currentTimeMillis();
            if (left <= 0) break;
            try {
                th.join(left);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        boolean anyPrimary = false;
        for (int s = 0; s < FEED_FETCHERS; s++) {
            if (got.get(s) != null) { anyPrimary = true; break; }
        }
        JSONArray sina = null;
        if (!anyPrimary) {
            try {
                sina = fetchSinaTech();
            } catch (Throwable t) {
                android.util.Log.d(TAG, "sina tech failed: " + t);
            }
        }
        synchronized (ZzzNews.class) {
            boolean anyNew = false;
            if (anyPrimary) {
                for (int s = 0; s < FEED_FETCHERS; s++) {
                    JSONArray arr = got.get(s);
                    if (arr != null && arr.length() > 0) {
                        feedParts[s] = arr;
                        anyNew = true;
                    }
                }
                feedParts[FEED_FETCHERS] = null;   // 主源有数据时不再混用新浪兜底
            } else if (sina != null && sina.length() > 0) {
                feedParts[FEED_FETCHERS] = sina;
                anyNew = true;
            }
            if (!anyNew) return false;
            feedItems = mergeFeed();
            rebuildFeedMeta();
            feedUpd = hhmm();
            return feedItems != null && feedItems.length() > 0;
        }
    }

    /**
     * 多来源混排：第一轮按 FEED_QUOTA 配额轮流从每个源取一条（IT之家 4、其余 2），
     * 某个源缺货时再放宽配额由其它有货的来源轮流补满 MAX_ITEMS；跨源按标题去重。
     */
    private static JSONArray mergeFeed() {
        JSONArray out = new JSONArray();
        List<String> seen = new ArrayList<>();
        int[] idx = new int[FEED_N];
        int[] used = new int[FEED_N];
        boolean progress = true;
        while (out.length() < MAX_ITEMS && progress) {
            progress = false;
            for (int s = 0; s < FEED_N && out.length() < MAX_ITEMS; s++) {
                if (used[s] >= FEED_QUOTA[s]) continue;
                JSONObject o = takeNext(s, idx, seen);
                if (o != null) {
                    out.put(o);
                    used[s]++;
                    progress = true;
                }
            }
        }
        progress = true;
        while (out.length() < MAX_ITEMS && progress) {
            progress = false;
            for (int s = 0; s < FEED_N && out.length() < MAX_ITEMS; s++) {
                JSONObject o = takeNext(s, idx, seen);
                if (o != null) {
                    out.put(o);
                    progress = true;
                }
            }
        }
        return out;
    }

    /** 从第 s 路取下一个未用过（标题不重复）的条目，游标推进到已消费位置 */
    private static JSONObject takeNext(int s, int[] idx, List<String> seen) {
        JSONArray arr = feedParts[s];
        if (arr == null) return null;
        while (idx[s] < arr.length()) {
            JSONObject o = arr.optJSONObject(idx[s]++);
            if (o == null) continue;
            String t = o.optString("t", "");
            if (t.isEmpty() || seen.contains(t)) continue;
            seen.add(t);
            return o;
        }
        return null;
    }

    /** 按混排结果重算来源串（"IT之家 · 雷锋网 · …"）与来源数 */
    private static void rebuildFeedMeta() {
        StringBuilder sb = new StringBuilder();
        List<String> names = new ArrayList<>();
        if (feedItems != null) {
            for (int i = 0; i < feedItems.length(); i++) {
                JSONObject o = feedItems.optJSONObject(i);
                if (o == null) continue;
                String s = o.optString("s", "");
                if (!s.isEmpty() && !names.contains(s)) names.add(s);
            }
        }
        for (int i = 0; i < names.size(); i++) {
            if (i > 0) sb.append(" · ");
            sb.append(names.get(i));
        }
        feedSrc = sb.toString();
        feedN = names.size();
    }

    /** 通用 RSS 解析：每个 <item> 取标题 / 链接 / 正文首段摘要 + 首图（最多 MAX_ITEMS 条）；只返回数组，不落字段 */
    private static JSONArray rssItems(String url, String name) throws Exception {
        String body = httpGet(url);
        JSONArray items = new JSONArray();
        List<String> seen = new ArrayList<>();
        Matcher im = RE_ITEM.matcher(body);
        while (im.find() && items.length() < MAX_ITEMS) {
            String block = im.group(1);
            Matcher tm = RE_TITLE.matcher(block);
            if (!tm.find()) continue;
            String t = cleanXml(tm.group(1));
            if (t.length() < 4 || seen.contains(t)) continue;
            seen.add(t);
            String link = "";
            Matcher lm = RE_LINK.matcher(block);
            if (lm.find()) link = cleanXml(lm.group(1));
            String sum = "", img = "";
            Matcher dm = RE_DESC.matcher(block);
            if (dm.find()) {
                String h = cleanXml(dm.group(1));
                img = firstImg(h);
                sum = summaryOf(h);
            }
            items.put(item(t, link, sum, name, img));
        }
        return items;
    }

    /** 兜底：新浪科技滚动新闻 result.data[] 的 title / url / intro / media_name（基本无首图，页面用 SVG 封面兜底） */
    private static JSONArray fetchSinaTech() throws Exception {
        JSONObject o = new JSONObject(httpGet(URL_SINA_TECH));
        JSONObject res = o.optJSONObject("result");
        JSONArray arr = res == null ? null : res.optJSONArray("data");
        if (arr == null) return null;
        JSONArray items = new JSONArray();
        List<String> seen = new ArrayList<>();
        for (int i = 0; i < arr.length() && items.length() < MAX_ITEMS; i++) {
            JSONObject it = arr.optJSONObject(i);
            if (it == null) continue;
            String t = clean(it.optString("title", ""));
            if (t.length() < 4 || seen.contains(t)) continue;
            seen.add(t);
            String u = clean(it.optString("url", ""));
            String d = summaryOf(clean(it.optString("intro", "")));
            if (d.isEmpty()) d = summaryOf(clean(it.optString("summary", "")));
            String s = clean(it.optString("media_name", ""));
            if (s.isEmpty() || s.length() > 10) s = "新浪科技";
            String img = clean(it.optString("img", ""));
            if (!(img.startsWith("http://") || img.startsWith("https://"))) img = "";
            items.put(item(t, u, d, s, img));
        }
        return items.length() > 0 ? items : null;
    }

    /** 情报板独立数据源：Solidot 奇客资讯 RSS（科学 / 安全 / 开源 / 技术短讯，标题短、无时政） */
    private static boolean fetchSolidot() throws Exception {
        String body = httpGet(URL_SOLIDOT);
        JSONArray items = new JSONArray();
        List<String> seen = new ArrayList<>();
        Matcher im = RE_ITEM.matcher(body);
        while (im.find() && items.length() < MAX_BOARD) {
            String block = im.group(1);
            Matcher tm = RE_TITLE.matcher(block);
            if (!tm.find()) continue;
            String t = cleanXml(tm.group(1));
            if (t.length() < 4 || seen.contains(t)) continue;
            seen.add(t);
            String link = "";
            Matcher lm = RE_LINK.matcher(block);
            if (lm.find()) link = cleanXml(lm.group(1));
            String sum = "";
            Matcher dm = RE_DESC.matcher(block);
            if (dm.find()) sum = brief(summaryOf(cleanXml(dm.group(1))), MAX_BDESC);
            items.put(item(t, link, sum, "Solidot", ""));
        }
        if (items.length() == 0) return false;
        synchronized (ZzzNews.class) {
            boardItems = items;
            boardUpd = hhmm();
        }
        return true;
    }

    private static JSONObject item(String t, String u, String d, String s, String img) throws Exception {
        JSONObject it = new JSONObject();
        it.put("t", t);
        if (u != null && !u.isEmpty()) it.put("u", u);
        if (d != null && !d.isEmpty()) it.put("d", d);
        it.put("s", s);
        if (img != null && !img.isEmpty()) it.put("i", img);
        return it;
    }

    /** 把当前两路字段合成一份 JSON 写盘（推送流为空时不写，页面继续离线兜底） */
    private static boolean writeJson(Context app) {
        if (feedItems == null || feedItems.length() == 0) return false;
        try {
            long now = System.currentTimeMillis();
            JSONObject o = new JSONObject();
            o.put("items", feedItems);
            o.put("src", feedSrc);
            o.put("nsrc", feedN);
            o.put("at", now);
            o.put("upd", feedUpd);
            if (boardItems != null && boardItems.length() > 0) {
                o.put("board", boardItems);
                o.put("bsrc", "Solidot");
                o.put("bupd", boardUpd);
            }
            String j = o.toString();
            json = j;
            fetchedAt = now;
            try {
                app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                        .putString(K_JSON, j).putLong(K_AT, now).apply();
            } catch (Throwable t) {
                Logs.once("ZzzNews.java:save", t);
            }
            return true;
        } catch (Throwable t) {
            Logs.once("ZzzNews.java:write", t);
            return false;
        }
    }

    private static String hhmm() {
        return new SimpleDateFormat("HH:mm", Locale.US).format(new Date());
    }

    /** RSS 的 description 里第一张正文配图（HTML 已解转义）；过滤图标 / 占位图 / 非 http 链接 */
    private static String firstImg(String html) {
        if (html == null || html.isEmpty()) return "";
        Matcher m = RE_IMG.matcher(html);
        while (m.find()) {
            String u = m.group(1).trim().replace("&amp;", "&").replace(" ", "%20");
            if (u.startsWith("//")) u = "https:" + u;
            if (!(u.startsWith("http://") || u.startsWith("https://")) || u.length() > 500) continue;
            String lu = u.toLowerCase(Locale.US);
            if (lu.endsWith(".gif") || lu.contains("logo") || lu.contains("icon") || lu.contains("avatar")
                    || lu.contains("blank.") || lu.contains("spacer.") || lu.contains("pixel.") || lu.contains("1x1")) continue;
            return u;
        }
        return "";
    }

    /** 二次截断（情报板简介更短）：去掉 summaryOf 已加的省略号再切 */
    private static String brief(String s, int max) {
        if (s == null) return "";
        if (s.length() <= max) return s;
        String t = s.endsWith("…") ? s.substring(0, s.length() - 1) : s;
        if (t.length() > max) t = t.substring(0, max).trim();
        return t.isEmpty() ? "" : t + "…";
    }

    /** RSS 的 description 是转义过的 HTML：去标签、解实体、压空白、删署名行，截出第一段当摘要 */
    private static String summaryOf(String html) {
        if (html == null || html.isEmpty()) return "";
        String s = RE_TAGS.matcher(html).replaceAll(" ");
        s = s.replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
                .replace("&quot;", "\"").replace("&apos;", "'").replace("&#39;", "'");
        Matcher em = RE_ENTITY.matcher(s);
        StringBuffer sb = new StringBuffer();
        while (em.find()) {
            String rep;
            try {
                rep = new String(Character.toChars(Integer.parseInt(em.group(1))));
            } catch (Throwable t) {
                rep = "";
            }
            em.appendReplacement(sb, Matcher.quoteReplacement(rep));
        }
        em.appendTail(sb);
        s = clean(sb.toString());
        s = clean(RE_BYLINE.matcher(s).replaceAll(" "));   // 雷锋网等正文里的「作者丨 xx 编辑丨 xx」不进摘要
        // 开头常见「IT之家 12 月 29 日消息，」之类的电头，保留原样更真实；只做截断
        if (s.length() > MAX_SUM) s = s.substring(0, MAX_SUM).trim() + "…";
        return s;
    }

    private static String httpGet(String u) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(u).openConnection();
        conn.setConnectTimeout(5000);
        conn.setReadTimeout(7000);
        conn.setRequestProperty("Accept", "*/*");
        conn.setRequestProperty("User-Agent", UA);
        conn.setRequestProperty("Cache-Control", "no-cache");
        try {
            int code = conn.getResponseCode();
            if (code != 200) throw new java.io.IOException("HTTP " + code);
            return readBody(conn.getInputStream());
        } finally {
            conn.disconnect();
        }
    }

    private static String readBody(InputStream in) throws java.io.IOException {
        StringBuilder sb = new StringBuilder();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(in, "UTF-8"))) {
            String line;
            while ((line = br.readLine()) != null) {
                sb.append(line);
                if (sb.length() > MAX_BODY) break;
            }
        }
        return sb.toString();
    }

    /** RSS 标题：剥 CDATA、解 XML 实体，再走通用清洗 */
    private static String cleanXml(String s) {
        if (s == null) return "";
        s = s.trim();
        if (s.startsWith("<![CDATA[") && s.endsWith("]]>")) s = s.substring(9, s.length() - 3);
        s = s.replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
                .replace("&quot;", "\"").replace("&apos;", "'").replace("&#39;", "'");
        return clean(s);
    }

    /** 标题清洗：去零宽字符、把换行/全角空格压成半角空格、合并连续空格 */
    private static String clean(String s) {
        if (s == null) return "";
        s = s.replace("\u200b", "").replace("\ufeff", "").replace('\u00a0', ' ').replace('\u3000', ' ')
                .replace('\n', ' ').replace('\r', ' ').replace('\t', ' ').trim();
        while (s.contains("  ")) s = s.replace("  ", " ");
        return s;
    }
}