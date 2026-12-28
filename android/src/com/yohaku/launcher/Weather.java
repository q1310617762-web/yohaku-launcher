package com.yohaku.launcher;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * 轻量天气：中国天气网气象站实况优先，Open-Meteo 作为境外/失败时的兜底。
 * 位置优先取系统最后已知位置（需要用户授予粗略定位），拿不到才退回宜春。
 * 气象站实况比模式数据更贴近手机系统天气；刷新间隔 2 分钟（用户反馈 10 分钟太久、天气不及时）。
 */
@SuppressWarnings("deprecation")
public final class Weather {

    public static final String DEFAULT_CITY = "宜春";
    private static final double DEFAULT_LAT = 27.81, DEFAULT_LON = 114.39;
    private static final String PREFS = "yohaku_weather";
    private static final String K_TEMP = "temp", K_COND = "cond", K_ICON = "icon", K_AT = "at";
    private static final String K_LAT = "lat", K_LON = "lon", K_CITY = "city", K_VER = "ver";
    private static final String K_CODE = "code", K_CODE_CITY = "code_city";
    private static final String K_HIGH = "high", K_LOW = "low", K_HIGH2 = "high2", K_LOW2 = "low2";
    private static final String K_UPDATED = "updated", K_AIR = "air";
    private static final String K_HUM = "hum", K_WIND = "wind";
    private static final int VERSION_TAG = 22;
    /** 2 分钟：气象站实况约每 15 分钟更新一次，2 分钟一轮能让磁贴/绝区零主页面及时跟上最新观测。
     *  旧值 10 分钟太慢（用户反馈「主页面的天气没有及时更新」）。 */
    private static final long TTL = 2L * 60 * 1000;
    /** 失败后至少隔 2 分钟再试，避免每分钟重试把网络请求打爆。 */
    private static final long RETRY = 2L * 60 * 1000;

    /** 图标类型，TileView 按类型自绘 */
    public static final int WX_SUN = 0, WX_CLOUD = 1, WX_OVERCAST = 2, WX_RAIN = 3,
            WX_SNOW = 4, WX_FOG = 5, WX_THUNDER = 6;

    private static volatile String temp = "";
    private static volatile String cond = "";
    private static volatile int icon = WX_SUN;
    private static volatile long fetchedAt = 0;
    private static volatile long lastAttemptAt = 0;
    private static volatile boolean running = false;
    /** 在途请求期间收到过刷新请求（例如刚授权定位）：结束后补刷一次 */
    private static volatile boolean pendingRefresh = false;
    /** 补刷完成后要通知的回调（在途期间的刷新请求不要把 onDone 丢掉，否则界面拿不到新天气） */
    private static volatile Runnable pendingDone = null;
    private static volatile double lat = DEFAULT_LAT, lon = DEFAULT_LON;
    private static volatile String city = DEFAULT_CITY;
    /** 中国天气网城市代码，例如万载 101240504；换城市后自动失效重查。 */
    private static volatile String stationCode = "";
    private static volatile String stationCodeCity = "";
    /** 地级市名（Geocoder locality，如 宜春市）：区县名查不到气象站时回退用它 */
    private static volatile String cityParent = "";
    /** OSM 补区县名的上次尝试时间：OSM 在国内常连不上（每次 4 秒超时），失败后隔 10 分钟再试 */
    private static volatile long lastCountyTryAt = 0;
    /** 今日/明日预报高低温和观测时间，供天气磁贴背面使用。 */
    private static volatile String todayHigh = "", todayLow = "";
    private static volatile String tomorrowHigh = "", tomorrowLow = "";
    private static volatile String updated = "", air = "";
    /** 时钟背面的湿度 / 风力：气象站有实况就优先用，否则用 Open-Meteo 当前值。 */
    private static volatile String humidity = "", wind = "";

    public static String temp() { return temp; }
    public static String cond() { return cond; }
    public static int icon() { return icon; }
    public static long fetchedAt() { return fetchedAt; }
    public static String city() { return city; }
    public static String todayHigh() { return todayHigh; }
    public static String todayLow() { return todayLow; }
    public static String tomorrowHigh() { return tomorrowHigh; }
    public static String tomorrowLow() { return tomorrowLow; }
    public static String updated() { return updated; }
    public static String air() { return air; }
    public static String humidity() { return humidity; }
    public static String wind() { return wind; }

    /** 权限刚授予时清掉 TTL，让下一次 refresh 立刻按真实位置重取。 */
    public static void invalidate() {
        fetchedAt = 0;
        lastAttemptAt = 0;
        stationCode = "";
        stationCodeCity = "";
        clearForecast();
    }

    private static void clearForecast() {
        todayHigh = todayLow = tomorrowHigh = tomorrowLow = "";
        updated = "";
        air = "";
    }

    /** 从缓存装载一次（onCreate 用，不触网） */
    public static void load(Context c) {
        SharedPreferences sp = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        temp = sp.getString(K_TEMP, "");
        cond = sp.getString(K_COND, "");
        icon = sp.getInt(K_ICON, WX_SUN);
        fetchedAt = sp.getLong(K_AT, 0);
        lat = sp.getFloat(K_LAT, (float) DEFAULT_LAT);
        lon = sp.getFloat(K_LON, (float) DEFAULT_LON);
        city = sp.getString(K_CITY, DEFAULT_CITY);
        stationCode = sp.getString(K_CODE, "");
        stationCodeCity = sp.getString(K_CODE_CITY, "");
        todayHigh = sp.getString(K_HIGH, "");
        todayLow = sp.getString(K_LOW, "");
        tomorrowHigh = sp.getString(K_HIGH2, "");
        tomorrowLow = sp.getString(K_LOW2, "");
        updated = sp.getString(K_UPDATED, "");
        air = sp.getString(K_AIR, "");
        humidity = sp.getString(K_HUM, "");
        wind = sp.getString(K_WIND, "");
        // 版本升级后旧缓存可能是按旧坐标算的，先作废，等真实位置回来。
        if (sp.getInt(K_VER, 0) != VERSION_TAG) {
            fetchedAt = 0;
            lastAttemptAt = 0;
            stationCode = "";
            stationCodeCity = "";
            sp.edit().putInt(K_VER, VERSION_TAG).apply();
        }
    }

    /** 过期才联网；回调在后台线程，调用方自己 post 到 UI */
    public static void refresh(Context c, Runnable onDone) {
        if (running) {
            pendingRefresh = true;      // 在途请求可能按旧坐标/旧城市发的，结束后补刷一次
            if (onDone != null) pendingDone = onDone;   // 补刷完成后也要回调，别把这次的界面刷新吞掉
            return;
        }
        long now = System.currentTimeMillis();
        if (now - fetchedAt < TTL) return;
        if (lastAttemptAt != 0 && now - lastAttemptAt < RETRY) return;   // 只有失败才退避
        running = true;
        final Context app = c.getApplicationContext();
        Thread worker = new Thread(() -> {
            try {
                resolveLocation(app);
                // 先取气象站实况；失败或境外城市再退回 Open-Meteo。
                if (!fetchStation(app)) {
                    android.util.Log.d("YohakuWeather", "station unavailable; fallback to Open-Meteo");
                    fetchOpenMeteo(app);
                }
            } catch (Exception e) {
                Logs.w("Weather", "catch@Weather.java:123", e);
                lastAttemptAt = System.currentTimeMillis();   // 失败才记退避时间，成功不占 TTL
                android.util.Log.w("YohakuWeather", "refresh failed; keeping cached value", e);
            } finally {
                running = false;
            }
            boolean again = pendingRefresh;
            pendingRefresh = false;
            if (again) {
                Runnable done = pendingDone != null ? pendingDone : onDone;
                pendingDone = null;
                fetchedAt = 0;                                // 让补刷不被 TTL 挡住
                lastAttemptAt = 0;                            // 也别被失败退避挡住（用户主动要的这次刷新）
                refresh(app, done);                           // 回调挂在补刷上，补刷结束再通知界面
                return;
            }
            if (onDone != null) onDone.run();
        }, "yohaku-weather");
        try {
            worker.start();
        } catch (Throwable t) {
            running = false;
            android.util.Log.w("YohakuWeather", "cannot start weather thread", t);
        }
    }

    /** 中国天气网天气页：一次请求同时包含实况、今日/明日预报和空气质量。 */
    private static boolean fetchStation(Context app) {
        try {
            String code = stationCodeForCity(app, city);
            if ((code == null || code.isEmpty()) && !cityParent.isEmpty() && !cityParent.equals(city)) {
                // 区县名在天气网查不到站（同名/写法不同）时回退地级市站，别直接掉到模式数据
                code = stationCodeForCity(app, cityParent);
            }
            if (code == null || code.isEmpty()) return false;
            String body = httpGet("https://d1.weather.com.cn/weather_index/" + code + ".html");
            org.json.JSONObject sk = jsonVar(body, "dataSK");
            if (sk == null) return false;
            double t = sk.optDouble("temp", Double.NaN);
            if (Double.isNaN(t)) return false;
            String desc = sk.optString("weather", "").trim();
            if (desc.isEmpty()) desc = "暂无";
            // dataSK 里 sd 是相对湿度，ws 是风力；字段缺失时留空，由背面显示 "--"。
            String sd = sk.optString("sd", "").trim();
            if (sd.isEmpty()) sd = sk.optString("SD", "").trim();
            String ws = sk.optString("ws", "").trim();
            if (ws.isEmpty()) ws = sk.optString("WS", "").trim();
            if (ws.isEmpty()) ws = sk.optString("wse", "").trim();
            humidity = sd.isEmpty() ? "" : (sd.contains("%") ? sd : sd + "%");
            if (ws.isEmpty()) wind = "";
            else if (ws.contains("级")) wind = ws;
            else {
                try { wind = Math.round(Float.parseFloat(ws.replaceAll("[^0-9.]", ""))) + "级"; }
                catch (Exception e) { wind = ws; }
            }
            // 气象站给的是实测小数；系统天气按四舍五入显示整数（2.9 → 3°），这里对齐它。
            String tempStr = String.valueOf(Math.round(t)) + "°";
            int newIcon = iconOfText(desc);
            updated = sk.optString("time", "");
            air = airQuality(sk.optString("aqi", ""));
            todayHigh = todayLow = tomorrowHigh = tomorrowLow = "";
            org.json.JSONObject fcRoot = jsonVar(body, "fc");
            if (fcRoot != null) {
                org.json.JSONArray days = fcRoot.optJSONArray("f");
                if (days != null && days.length() > 0) {
                    org.json.JSONObject d0 = days.optJSONObject(0);
                    if (d0 != null) {
                        todayHigh = cleanNum(d0.optString("fc", ""));
                        todayLow = cleanNum(d0.optString("fd", ""));
                    }
                    if (days.length() > 1) {
                        org.json.JSONObject d1 = days.optJSONObject(1);
                        if (d1 != null) {
                            tomorrowHigh = cleanNum(d1.optString("fc", ""));
                            tomorrowLow = cleanNum(d1.optString("fd", ""));
                        }
                    }
                }
            }
            String stationCity = sk.optString("cityname", "").trim();
            if ((city == null || city.isEmpty() || "当前位置".equals(city)) && !stationCity.isEmpty()) {
                city = stationCity;
            }
            publish(app, tempStr, desc, newIcon,
                    "station " + code + " " + updated + " city=" + city
                            + " forecast=" + todayHigh + "/" + todayLow
                            + "," + tomorrowHigh + "/" + tomorrowLow);
            return true;
        } catch (Exception e) {
            Logs.w("Weather", "catch@Weather.java:190", e);
            android.util.Log.w("YohakuWeather", "station fetch failed", e);
            return false;
        }
    }

    /** 从 weather_index 这种 `var xxx = {...};var ...` 的响应里取出单个 JSON 对象。 */
    private static org.json.JSONObject jsonVar(String body, String name) {
        if (body == null) return null;
        int v = body.indexOf("var " + name);
        if (v < 0) return null;
        int start = body.indexOf('{', v);
        if (start < 0) return null;
        int depth = 0;
        boolean inString = false, escaped = false;
        for (int i = start; i < body.length(); i++) {
            char ch = body.charAt(i);
            if (inString) {
                if (escaped) escaped = false;
                else if (ch == '\\') escaped = true;
                else if (ch == '"') inString = false;
                continue;
            }
            if (ch == '"') inString = true;
            else if (ch == '{') depth++;
            else if (ch == '}') {
                depth--;
                if (depth == 0) {
                    try {
                        return new org.json.JSONObject(body.substring(start, i + 1));
                    } catch (Exception e) {
                        Logs.w("Weather", "catch@Weather.java:220", e);
                        return null;
                    }
                }
            }
        }
        return null;
    }

    private static String cleanNum(String s) {
        if (s == null) return "";
        return s.replace("℃", "").replace("°", "").trim();
    }

    /** Open-Meteo 的 wind_speed_10m 是 km/h，按蒲福风级折成「2级」这种显示。 */
    private static String windLevel(double kmh) {
        int lv;
        if (kmh < 1) lv = 0;
        else if (kmh <= 5) lv = 1;
        else if (kmh <= 11) lv = 2;
        else if (kmh <= 19) lv = 3;
        else if (kmh <= 28) lv = 4;
        else if (kmh <= 38) lv = 5;
        else if (kmh <= 49) lv = 6;
        else if (kmh <= 61) lv = 7;
        else if (kmh <= 74) lv = 8;
        else if (kmh <= 88) lv = 9;
        else if (kmh <= 102) lv = 10;
        else if (kmh <= 117) lv = 11;
        else lv = 12;
        return lv + "级";
    }

    private static String airQuality(String aqi) {
        int n;
        try { n = Integer.parseInt(aqi.trim()); } catch (Exception e) { return ""; }
        if (n <= 50) return "优";
        if (n <= 100) return "良";
        if (n <= 150) return "轻度污染";
        if (n <= 200) return "中度污染";
        if (n <= 300) return "重度污染";
        return "严重污染";
    }

    /** 城市名 → 中国天气网 9 位城市代码；例如万载县 → 101240504。 */
    private static String stationCodeForCity(Context app, String cityName) {
        String key = cityName == null ? "" : cityName.trim();
        if (key.isEmpty()) return null;
        if (key.equals(stationCodeCity) && stationCode != null && !stationCode.isEmpty()) {
            return stationCode;
        }
        try {
            String query = key.replaceAll("(特别行政区|自治州|地区|盟|市|县|区)$", "");
            if (query.isEmpty()) query = key;
            String q = java.net.URLEncoder.encode(query, "UTF-8");
            // 实测 toy1 的 https 直连对部分区县（如 万载）会返回空 ()，带 callback 或走 http 才给结果；
            // 三个变体依次试，直到拿到可解析的 JSON 数组。
            String[] urls = new String[]{
                    "https://toy1.weather.com.cn/search?cityname=" + q + "&callback=yohaku",
                    "http://toy1.weather.com.cn/search?cityname=" + q,
                    "https://toy1.weather.com.cn/search?cityname=" + q
            };
            for (String u : urls) {
                String body;
                try { body = httpGet(u); } catch (Exception e) { continue; }
                int start = body.indexOf('[');
                int end = body.lastIndexOf(']');
                if (start < 0 || end <= start) continue;
                org.json.JSONArray arr;
                try { arr = new org.json.JSONArray(body.substring(start, end + 1)); }
                catch (Exception e) { continue; }
                for (int i = 0; i < arr.length(); i++) {
                    String ref = arr.optJSONObject(i) == null ? "" : arr.optJSONObject(i).optString("ref", "");
                    String[] p = ref.split("~");
                    if (p.length < 3) continue;
                    String code = p[0];
                    if (!code.matches("\\d{9}")) continue;
                    // 只认精确命中：同名区县（朝阳/城关/新城）取第一条会显示外省天气
                    if (query.equals(p[2])) {
                        stationCode = code;
                        stationCodeCity = key;
                        saveCode(app);
                        return code;
                    }
                }
            }
        } catch (Exception e) {
            Logs.w("Weather", "catch@Weather.java:275", e);
            android.util.Log.w("YohakuWeather", "station code lookup failed", e);
        }
        return null;
    }

    /** Open-Meteo 兜底：中国区 JMA 优先，失败再 best_match。 */
    private static void fetchOpenMeteo(Context app) {
        try {
            String json = fetch();
            org.json.JSONObject root = new org.json.JSONObject(json);
            org.json.JSONObject cur = root.optJSONObject("current");
            if (cur == null) {
                android.util.Log.w("YohakuWeather", "response has no current block: "
                        + json.substring(0, Math.min(160, json.length())));
                return;
            }
            double t = cur.optDouble("temperature_2m", Double.NaN);
            int code = cur.optInt("weather_code", 0);
            if (Double.isNaN(t)) {
                android.util.Log.w("YohakuWeather", "current.temperature_2m is missing");
                return;
            }
            // Open-Meteo 是模式值，沿用四舍五入，避免和气象站实况差距过大。
            String tempStr = String.valueOf((int) Math.floor(t + 0.5)) + "°";
            int rh = cur.optInt("relative_humidity_2m", -1);
            double ws = cur.optDouble("wind_speed_10m", Double.NaN);
            humidity = rh >= 0 ? rh + "%" : "";
            wind = Double.isNaN(ws) ? "" : windLevel(ws);
            String ct = cur.optString("time", "");
            updated = ct.length() >= 16 && ct.charAt(10) == 'T' ? ct.substring(11, 16) : ct;
            air = "";
            todayHigh = todayLow = tomorrowHigh = tomorrowLow = "";
            org.json.JSONObject daily = root.optJSONObject("daily");
            if (daily != null) {
                org.json.JSONArray hi = daily.optJSONArray("temperature_2m_max");
                org.json.JSONArray lo = daily.optJSONArray("temperature_2m_min");
                if (hi != null && lo != null && hi.length() > 0 && lo.length() > 0) {
                    todayHigh = String.valueOf(Math.round(hi.optDouble(0)));
                    todayLow = String.valueOf(Math.round(lo.optDouble(0)));
                    if (hi.length() > 1 && lo.length() > 1) {
                        tomorrowHigh = String.valueOf(Math.round(hi.optDouble(1)));
                        tomorrowLow = String.valueOf(Math.round(lo.optDouble(1)));
                    }
                }
            }
            publish(app, tempStr, condOf(code), iconOf(code),
                    "open-meteo code=" + code + " at=" + updated + " city=" + city
                            + " forecast=" + todayHigh + "/" + todayLow
                            + "," + tomorrowHigh + "/" + tomorrowLow);
        } catch (Exception e) {
            Logs.w("Weather", "catch@Weather.java:321", e);
            android.util.Log.w("YohakuWeather", "Open-Meteo fallback failed", e);
        }
    }

    /** 把一次成功结果写进内存与缓存，并顺带保存城市代码。 */
    private static void publish(Context app, String tempStr, String condStr, int iconType, String log) {
        temp = tempStr;
        cond = condStr;
        icon = iconType;
        fetchedAt = System.currentTimeMillis();
        lastAttemptAt = 0;                    // 成功即清掉失败退避，不然 TTL 1 分钟会被 RETRY 2 分钟盖住
        SharedPreferences sp = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        sp.edit().putString(K_TEMP, temp).putString(K_COND, cond)
                .putInt(K_ICON, icon).putLong(K_AT, fetchedAt)
                .putFloat(K_LAT, (float) lat).putFloat(K_LON, (float) lon)
                .putString(K_CITY, city)
                .putString(K_CODE, stationCode).putString(K_CODE_CITY, stationCodeCity)
                .putString(K_HIGH, todayHigh).putString(K_LOW, todayLow)
                .putString(K_HIGH2, tomorrowHigh).putString(K_LOW2, tomorrowLow)
                .putString(K_UPDATED, updated).putString(K_AIR, air)
                .putString(K_HUM, humidity).putString(K_WIND, wind).apply();
        android.util.Log.d("YohakuWeather", "updated " + temp + " " + cond + " " + log
                + " lat=" + lat + " lon=" + lon);
    }

    private static void saveCode(Context app) {
        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(K_CODE, stationCode).putString(K_CODE_CITY, stationCodeCity).apply();
    }

    /**
     * 用系统最后已知位置更新经纬度；没有权限/没有位置时保留上次坐标。
     * 只读 last known，不主动发起定位，避免启动器一直被定位请求唤醒。
     */
    private static void resolveLocation(Context c) {
        try {
            if (c.checkSelfPermission(android.Manifest.permission.ACCESS_COARSE_LOCATION)
                    != android.content.pm.PackageManager.PERMISSION_GRANTED) return;
            android.location.LocationManager lm =
                    (android.location.LocationManager) c.getSystemService(Context.LOCATION_SERVICE);
            if (lm == null) return;
            android.location.Location best = null;
            String[] providers = new String[]{
                    android.location.LocationManager.NETWORK_PROVIDER,
                    android.location.LocationManager.GPS_PROVIDER,
                    android.location.LocationManager.PASSIVE_PROVIDER
            };
            for (String p : providers) {
                try {
                    android.location.Location l = lm.getLastKnownLocation(p);
                    if (l != null && (best == null || l.getTime() > best.getTime())) best = l;
                } catch (Exception ignored) { Logs.once("Weather.java:421", ignored); }
            }
            if (best == null) {
                android.util.Log.d("YohakuWeather", "no last known location; using cached coordinates");
                return;
            }
            double nlat = best.getLatitude(), nlon = best.getLongitude();
            if (Double.isNaN(nlat) || Double.isNaN(nlon)
                    || nlat < -90 || nlat > 90 || nlon < -180 || nlon > 180) return;
            lat = nlat; lon = nlon;
            updateCity(c);
            android.util.Log.d("YohakuWeather", "location city=" + city + " lat=" + lat + " lon=" + lon);
        } catch (Exception e) {
            Logs.w("Weather", "catch@Weather.java:384", e);
            android.util.Log.w("YohakuWeather", "resolveLocation failed; using cached coordinates", e);
        }
    }

    /**
     * 反向地理编码只用于显示城市名；失败时给“当前位置”，不要冒充宜春。
     * 实测系统 Geocoder 的字段：locality=宜春市（地级市）、subLocality=万载县（区县）、
     * subAdminArea=康乐街道、adminArea=江西省 —— 旧代码只读 locality，县城全落到地级市站
     * （宜春站 6°），和系统天气（万载县 3°）对不上。现在区县优先。
     */
    private static void updateCity(Context c) {
        try {
            android.location.Geocoder geocoder =
                    new android.location.Geocoder(c, java.util.Locale.CHINA);
            java.util.List<android.location.Address> list = geocoder.getFromLocation(lat, lon, 1);
            if (list != null && !list.isEmpty()) {
                android.location.Address a = list.get(0);
                String admin = a.getAdminArea() == null ? "" : a.getAdminArea().trim();       // 省：江西省
                String loc = a.getLocality() == null ? "" : a.getLocality().trim();           // 地级市：宜春市
                String sub = a.getSubLocality() == null ? "" : a.getSubLocality().trim();     // 区县：万载县
                String subAdmin = a.getSubAdminArea() == null ? "" : a.getSubAdminArea().trim(); // 街道：康乐街道
                if (!loc.isEmpty()) cityParent = loc;
                // 区县优先：中国天气网有区县站（万载县 101240504），县城/城区温度以区县站为准
                String n = "";
                if (!sub.isEmpty() && !sub.equals(admin)) n = sub;
                if (n.isEmpty()) n = loc;
                if (n.isEmpty()) n = subAdmin;
                if (n.isEmpty()) n = admin;
                if (!n.isEmpty()) {
                    if (!n.equals(city)) {
                        city = n;
                        stationCode = "";
                        stationCodeCity = "";
                        clearForecast();
                    }
                    // 只有兜底到地级市（没拿到区县）时才用 OSM 补区县名；OSM 在国内常连不上（4 秒超时），
                    // 失败后 10 分钟内不再重试，避免每轮刷新都白等 4 秒。
                    if (n.endsWith("市")) {
                        long now = System.currentTimeMillis();
                        if (lastCountyTryAt == 0 || now - lastCountyTryAt > 10L * 60 * 1000) {
                            lastCountyTryAt = now;
                            String county = nominatimCounty();
                            if (county != null && !county.isEmpty() && !county.equals(city)) {
                                city = county;
                                stationCode = "";
                                stationCodeCity = "";
                                clearForecast();
                            }
                        }
                    }
                    return;
                }
            }
        } catch (Exception e) {
            Logs.w("Weather", "catch@Weather.java:420", e);
            android.util.Log.w("YohakuWeather", "reverse geocode failed", e);
        }
        float[] dist = new float[1];
        android.location.Location.distanceBetween(DEFAULT_LAT, DEFAULT_LON, lat, lon, dist);
        if (dist[0] > 15000) {
            if (!"当前位置".equals(city)) {
                city = "当前位置";
                stationCode = "";
                stationCodeCity = "";
                clearForecast();
            }
        }
    }

    /** 用 OSM 反查区县名，补系统 Geocoder 只给地级市的缺口；失败返回 null。 */
    private static String nominatimCounty() {
        java.net.HttpURLConnection conn = null;
        try {
            String u = "https://nominatim.openstreetmap.org/reverse?format=jsonv2&lat=" + lat
                    + "&lon=" + lon + "&accept-language=zh-CN&zoom=10";
            conn = (java.net.HttpURLConnection) new java.net.URL(u).openConnection();
            conn.setConnectTimeout(4000);
            conn.setReadTimeout(4000);
            conn.setRequestProperty("User-Agent", "YohakuLauncher/1.0");
            org.json.JSONObject json = new org.json.JSONObject(
                    readBody(conn.getInputStream()));
            org.json.JSONObject addr = json.optJSONObject("address");
            if (addr == null) return null;
            for (String k : new String[]{"county", "city_district", "town", "village", "municipality"}) {
                String v = addr.optString(k, "");
                if (v != null && !v.isEmpty()) return v;
            }
        } catch (Exception e) {
            Logs.w("Weather", "catch@Weather.java:453", e);
            android.util.Log.w("YohakuWeather", "nominatim county failed", e);
        } finally {
            if (conn != null) conn.disconnect();
        }
        return null;
    }

    private static String httpGet(String u) throws Exception {
        java.net.HttpURLConnection conn = null;
        try {
            conn = (java.net.HttpURLConnection) new java.net.URL(u).openConnection();
            conn.setConnectTimeout(6000);
            conn.setReadTimeout(6000);
            conn.setRequestProperty("Accept", "*/*");
            conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 12) Yohaku/0.3.24");
            conn.setRequestProperty("Referer", "https://www.weather.com.cn/");
            conn.setRequestProperty("Cache-Control", "no-cache");
            int code = conn.getResponseCode();
            if (code != 200) throw new IOExceptionCode(code);
            return readBody(conn.getInputStream());
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static String fetch() throws Exception {
        try {
            return fetch("jma_seamless");
        } catch (Exception e) {
            Logs.w("Weather", "catch@Weather.java:482", e);
            android.util.Log.w("YohakuWeather", "JMA model failed; retry best_match", e);
            return fetch(null);
        }
    }

    private static String fetch(String model) throws Exception {
        String u = "https://api.open-meteo.com/v1/forecast?latitude=" + lat + "&longitude=" + lon
                + "&current=temperature_2m,weather_code,relative_humidity_2m,wind_speed_10m"
                + "&daily=temperature_2m_max,temperature_2m_min,weather_code"
                + "&forecast_days=2&timezone=Asia%2FShanghai";
        if (model != null && !model.isEmpty()) u += "&models=" + model;
        java.net.HttpURLConnection conn = (java.net.HttpURLConnection) new java.net.URL(u).openConnection();
        conn.setConnectTimeout(8000);
        conn.setReadTimeout(8000);
        conn.setRequestProperty("Accept", "application/json");
        conn.setRequestProperty("User-Agent", "Yohaku/0.3.15");
        conn.setRequestProperty("Cache-Control", "no-cache");
        try {
            int code = conn.getResponseCode();
            if (code != 200) throw new IOExceptionCode(code);
            return readBody(conn.getInputStream());
        } finally {
            conn.disconnect();
        }
    }

    private static final class IOExceptionCode extends Exception {
        private static final long serialVersionUID = 1L;
        IOExceptionCode(int code) { super("HTTP " + code); }
    }

    /**
     * 把响应流整体读成字符串（UTF-8）。
     *
     * 原来这段「new BufferedReader + while readLine + close」在 nominatimCounty /
     * httpGet / fetch 里各写了一遍，三份逻辑完全一样。抽出来后三处共用，
     * 并且用 try-with-resources 保证异常路径也会关流（旧代码异常时流是漏的）。
     */
    private static String readBody(java.io.InputStream in) throws java.io.IOException {
        StringBuilder sb = new StringBuilder();
        try (java.io.BufferedReader br = new java.io.BufferedReader(
                new java.io.InputStreamReader(in, "UTF-8"))) {
            String line;
            while ((line = br.readLine()) != null) sb.append(line);
        }
        return sb.toString();
    }

    /** WMO weather code → 图标类型 */
    private static int iconOf(int code) {
        if (code == 0) return WX_SUN;
        if (code <= 2) return WX_CLOUD;
        if (code == 3) return WX_OVERCAST;
        if (code == 45 || code == 48) return WX_FOG;
        if (code >= 51 && code <= 67) return WX_RAIN;
        if (code >= 71 && code <= 77) return WX_SNOW;
        if (code >= 80 && code <= 82) return WX_RAIN;
        if (code >= 85 && code <= 86) return WX_SNOW;
        if (code >= 95) return WX_THUNDER;
        return WX_CLOUD;
    }

    /** 气象站中文天气 → 图标类型 */
    private static int iconOfText(String w) {
        if (w == null) return WX_CLOUD;
        if (w.contains("雷")) return WX_THUNDER;
        if (w.contains("雪")) return WX_SNOW;
        if (w.contains("雨")) return WX_RAIN;
        if (w.contains("雾") || w.contains("霾") || w.contains("沙") || w.contains("尘")) return WX_FOG;
        if (w.contains("阴")) return WX_OVERCAST;
        if (w.contains("云")) return WX_CLOUD;
        if (w.contains("晴")) return WX_SUN;
        return WX_CLOUD;
    }

    /** WMO weather code → 中文 */
    private static String condOf(int code) {
        switch (code) {
            case 0: return "晴";
            case 1: return "晴间多云";
            case 2: return "多云";
            case 3: return "阴";
            case 45: case 48: return "雾";
            case 51: case 53: case 55: return "毛毛雨";
            case 56: case 57: return "冻雨";
            case 61: return "小雨";
            case 63: return "中雨";
            case 65: return "大雨";
            case 66: case 67: return "冻雨";
            case 71: return "小雪";
            case 73: return "中雪";
            case 75: return "大雪";
            case 77: return "雪粒";
            case 80: return "阵雨";
            case 81: return "强阵雨";
            case 82: return "暴雨";
            case 85: case 86: return "阵雪";
            case 95: return "雷阵雨";
            case 96: case 99: return "雷暴";
            default: return "多云";
        }
    }
}
