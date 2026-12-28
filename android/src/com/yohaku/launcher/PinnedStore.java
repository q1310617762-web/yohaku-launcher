package com.yohaku.launcher;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;

/** 布局落盘：显式坐标，改一次写一次；另存命名布局用于多套桌面方案 */
public class PinnedStore {

    private static final String PREF = "yohaku_layout";
    private static final String KEY = "v2";
    /** 当前列数：save() 同时写当前列数槽，冷启动按形态恢复对应布局 */
    private static int activeCols = 6;

    public static void setActiveCols(int cols) {
        activeCols = Math.max(2, cols);
    }

    /** 命名布局库：entries = [{name, tiles:[...]}, ...] */
    private static final String PREF_SAVED = "yohaku_saved_layouts";
    private static final String KEY_SAVED = "entries";

    /** 用户自定义的默认布局（恢复默认 / 新手引导结束后使用） */
    private static final String PREF_DEFAULT = "yohaku_default_layout";
    private static final String KEY_DEFAULT = "tiles";

    /**
     * 临时卸载的应用磁贴：卸载时从桌面移除，但记住原坐标/尺寸；
     * 重新安装后由 MainActivity.restoreMissingTiles() 放回桌面。
     */
    private static final String PREF_MISSING = "yohaku_missing_tiles";
    private static final String KEY_MISSING = "tiles";

    public static ArrayList<TileSpec> load(Context c) {
        try {
            SharedPreferences sp = c.getSharedPreferences(PREF, Context.MODE_PRIVATE);
            return decode(sp.getString(KEY, null));
        } catch (Exception e) {
            Logs.w("PinnedStore", "catch@PinnedStore.java:42", e);
            return new ArrayList<>();
        }
    }

    public static void save(Context c, ArrayList<TileSpec> specs) {
        try {
            SharedPreferences sp = c.getSharedPreferences(PREF, Context.MODE_PRIVATE);
            String encoded = encode(specs);
            // commit 同步落盘：布局是低频写，防 force-stop 时 apply 异步写被杀导致 prefs 损坏/丢失
            sp.edit().putString(KEY, encoded)
                    .putString("v2_" + activeCols, encoded)
                    .commit();
        } catch (Exception e) {
            Logs.w("PinnedStore", "save failed", e);
        }
    }

    /** 折叠屏：按列数各存一套，展开/合上互不覆盖 */
    /** 所有落盘布局里仍然引用的 widgetId，用于清理宿主里已没有磁贴的孤儿实例 */
    public static ArrayList<Integer> allWidgetIds(Context c) {
        ArrayList<Integer> out = new ArrayList<>();
        try {
            SharedPreferences sp = c.getSharedPreferences(PREF, Context.MODE_PRIVATE);
            collectWidgetIds(sp.getString(KEY, null), out);
            collectWidgetIds(sp.getString("v2_4", null), out);
            collectWidgetIds(sp.getString("v2_6", null), out);
            collectWidgetIds(sp.getString("v2_8", null), out);
            collectWidgetIds(sp.getString("v2_" + activeCols, null), out);

            SharedPreferences def = c.getSharedPreferences(PREF_DEFAULT, Context.MODE_PRIVATE);
            collectWidgetIds(def.getString(KEY_DEFAULT, null), out);

            JSONArray named = readSaved(c);
            for (int i = 0; i < named.length(); i++) {
                JSONObject o = named.optJSONObject(i);
                if (o != null) collectWidgetIds(o.optString("tiles", ""), out);
            }
        } catch (Exception e) {
            Logs.w("PinnedStore", "allWidgetIds failed", e);
        }
        return out;
    }

    private static void collectWidgetIds(String json, ArrayList<Integer> out) {
        ArrayList<TileSpec> list = decode(json);
        for (TileSpec t : list) {
            if (t == null) continue;
            if (t.isWidget() && !out.contains(t.widgetId)) out.add(t.widgetId);
            if (t.hasBackWidget() && !out.contains(t.backWidgetId)) out.add(t.backWidgetId);
        }
    }

    public static ArrayList<TileSpec> loadForCols(Context c, int cols) {
        try {
            SharedPreferences sp = c.getSharedPreferences(PREF, Context.MODE_PRIVATE);
            return decode(sp.getString("v2_" + cols, null));
        } catch (Exception e) {
            Logs.w("PinnedStore", "catch@PinnedStore.java:97", e);
            return new ArrayList<>();
        }
    }

    public static void saveForCols(Context c, ArrayList<TileSpec> specs, int cols) {
        try {
            SharedPreferences sp = c.getSharedPreferences(PREF, Context.MODE_PRIVATE);
            sp.edit().putString("v2_" + cols, encode(specs)).commit();
        } catch (Exception e) {
            Logs.w("PinnedStore", "saveForCols failed", e);
        }
    }

    public static void clear(Context c) {
        try {
            SharedPreferences sp = c.getSharedPreferences(PREF, Context.MODE_PRIVATE);
            sp.edit().remove(KEY).apply();
            clearMissing(c);
        } catch (Exception e) {
            Logs.w("PinnedStore", "clear failed", e);
        }
    }

    /** 调试/换机时清空所有形态的旧布局，让 4/6/8 列各自回到新的默认桌面 */
    public static void clearAllCols(Context c) {
        try {
            SharedPreferences sp = c.getSharedPreferences(PREF, Context.MODE_PRIVATE);
            sp.edit().remove(KEY)
                    .remove("v2_4").remove("v2_6").remove("v2_8")
                    .remove("v2_" + activeCols)
                    .commit();
            clearMissing(c);
        } catch (Exception e) {
            Logs.w("PinnedStore", "clearAllCols failed", e);
        }
    }

    // ================= 默认布局 =================

    public static ArrayList<TileSpec> loadDefault(Context c) {
        try {
            SharedPreferences sp = c.getSharedPreferences(PREF_DEFAULT, Context.MODE_PRIVATE);
            return decode(sp.getString(KEY_DEFAULT, null));
        } catch (Exception e) {
            Logs.w("PinnedStore", "catch@PinnedStore.java:138", e);
            return new ArrayList<>();
        }
    }

    public static void saveDefault(Context c, ArrayList<TileSpec> specs) {
        try {
            SharedPreferences sp = c.getSharedPreferences(PREF_DEFAULT, Context.MODE_PRIVATE);
            sp.edit().putString(KEY_DEFAULT, encode(specs)).commit();
        } catch (Exception e) {
            Logs.w("PinnedStore", "saveDefault failed", e);
        }
    }

    public static void clearDefault(Context c) {
        try {
            SharedPreferences sp = c.getSharedPreferences(PREF_DEFAULT, Context.MODE_PRIVATE);
            sp.edit().remove(KEY_DEFAULT).commit();
        } catch (Exception e) {
            Logs.w("PinnedStore", "clearDefault failed", e);
        }
    }

    // ================= 卸载应用的磁贴暂存 =================

    public static ArrayList<TileSpec> loadMissing(Context c) {
        try {
            SharedPreferences sp = c.getSharedPreferences(PREF_MISSING, Context.MODE_PRIVATE);
            return decode(sp.getString(KEY_MISSING, null));
        } catch (Exception e) {
            Logs.w("PinnedStore", "catch@PinnedStore.java:165", e);
            return new ArrayList<>();
        }
    }

    public static void saveMissing(Context c, ArrayList<TileSpec> specs) {
        try {
            SharedPreferences sp = c.getSharedPreferences(PREF_MISSING, Context.MODE_PRIVATE);
            sp.edit().putString(KEY_MISSING, encode(specs)).commit();
        } catch (Exception e) {
            Logs.w("PinnedStore", "saveMissing failed", e);
        }
    }

    /** 记住被卸载应用的原磁贴；同一包只留最后一次的位置，避免重复堆积 */
    public static void rememberMissing(Context c, TileSpec spec) {
        if (spec == null || spec.id == null || spec.id.isEmpty()) return;
        // 暂存区只为「卸载后重装能回原位」服务，所以只收真实应用包名。
        // 系统磁贴 / 图片 / 组件 / VPN / AI 小组件的 id 都不是包名，
        // restoreMissingTiles() 永远匹配不到，写进去只会永久占位。
        if (spec.isSystem() || spec.isPicture() || spec.isWidget()
                || spec.isVpn() || spec.isAi()) return;
        ArrayList<TileSpec> list = loadMissing(c);
        for (int i = list.size() - 1; i >= 0; i--) {
            if (spec.id.equals(list.get(i).id)) list.remove(i);
        }
        TileSpec copy = spec.copy();
        // 背面组件属于旧安装实例，重新安装后不应直接绑回去
        copy.widgetId = -1;
        copy.widgetProvider = "";
        copy.backWidgetId = -1;
        copy.backWidgetProvider = "";
        list.add(copy);
        // 布局记录是低频写，限制数量避免异常时无限增长
        while (list.size() > 64) list.remove(0);
        saveMissing(c, list);
    }

    public static void clearMissing(Context c) {
        try {
            SharedPreferences sp = c.getSharedPreferences(PREF_MISSING, Context.MODE_PRIVATE);
            sp.edit().remove(KEY_MISSING).commit();
        } catch (Exception e) {
            Logs.w("PinnedStore", "clearMissing failed", e);
        }
    }

    // ================= 命名布局 =================

    public static ArrayList<String> names(Context c) {
        ArrayList<String> out = new ArrayList<>();
        JSONArray arr = readSaved(c);
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            String n = o.optString("name", "");
            if (!n.isEmpty()) out.add(n);
        }
        return out;
    }

    public static ArrayList<TileSpec> loadNamed(Context c, String name) {
        JSONArray arr = readSaved(c);
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null || !name.equals(o.optString("name", ""))) continue;
            return decode(o.optString("tiles", ""));
        }
        return new ArrayList<>();
    }

    /** 同名则覆盖，否则追加到末尾；返回是否写入成功 */
    public static boolean saveNamed(Context c, String name, ArrayList<TileSpec> specs) {
        JSONArray arr = readSaved(c);
        boolean replaced = false;
        try {
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o != null && name.equals(o.optString("name", ""))) {
                    o.put("tiles", encode(specs));
                    replaced = true;
                    break;
                }
            }
            if (!replaced) {
                JSONObject o = new JSONObject();
                o.put("name", name);
                o.put("tiles", encode(specs));
                arr.put(o);
            }
            return writeSaved(c, arr);
        } catch (Exception e) {
            Logs.w("PinnedStore", "saveNamed failed", e);
            return false;
        }
    }

    public static boolean renameNamed(Context c, String from, String to) {
        JSONArray arr = readSaved(c);
        boolean exists = false;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o != null && to.equals(o.optString("name", ""))) exists = true;
        }
        if (exists) return false;
        try {
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o != null && from.equals(o.optString("name", ""))) {
                    o.put("name", to);
                    writeSaved(c, arr);
                    return true;
                }
            }
        } catch (Exception e) {
            Logs.w("PinnedStore", "renameNamed failed", e);
        }
        return false;
    }

    public static void deleteNamed(Context c, String name) {
        JSONArray arr = readSaved(c);
        JSONArray out = new JSONArray();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o != null && name.equals(o.optString("name", ""))) continue;
            if (o != null) out.put(o);
        }
        writeSaved(c, out);
    }

    private static JSONArray readSaved(Context c) {
        try {
            SharedPreferences sp = c.getSharedPreferences(PREF_SAVED, Context.MODE_PRIVATE);
            String raw = sp.getString(KEY_SAVED, null);
            if (raw == null || raw.isEmpty()) return new JSONArray();
            return new JSONArray(raw);
        } catch (Exception e) {
            Logs.w("PinnedStore", "catch@PinnedStore.java:298", e);
            return new JSONArray();
        }
    }

    private static boolean writeSaved(Context c, JSONArray arr) {
        try {
            SharedPreferences sp = c.getSharedPreferences(PREF_SAVED, Context.MODE_PRIVATE);
            return sp.edit().putString(KEY_SAVED, arr.toString()).commit();
        } catch (Exception e) {
            Logs.w("PinnedStore", "catch@PinnedStore.java:307", e);
            return false;
        }
    }

    // ================= JSON 编解码 =================

    public static String encode(ArrayList<TileSpec> specs) {
        try {
            JSONArray arr = new JSONArray();
            for (TileSpec t : specs) {
                JSONObject o = new JSONObject();
                o.put("id", t.id);
                o.put("span", t.span);
                o.put("rowSpan", t.rowSpan);
                o.put("row", t.row);
                o.put("col", t.col);
                o.put("locked", t.locked);
                if (t.bgColor != 0) o.put("bgColor", t.bgColor);
                if (t.isWidget()) {
                    o.put("widgetId", t.widgetId);
                    o.put("widgetProvider", t.widgetProvider);
                }
                if (t.hasBackWidget()) {
                    o.put("backWidgetId", t.backWidgetId);
                    o.put("backWidgetProvider", t.backWidgetProvider);
                }
                if (t.isPicture() && !t.pics.isEmpty()) {
                    JSONArray pj = new JSONArray();
                    for (String p : t.pics) pj.put(p);
                    o.put("pics", pj);
                }
                arr.put(o);
            }
            return arr.toString();
        } catch (Exception e) {
            Logs.w("PinnedStore", "catch@PinnedStore.java:342", e);
            return "[]";
        }
    }

    public static ArrayList<TileSpec> decode(String raw) {
        ArrayList<TileSpec> out = new ArrayList<>();
        if (raw == null || raw.isEmpty()) return out;
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                String id = o.optString("id", "");
                if (id.isEmpty()) continue;
                int span = Math.max(1, Math.min(4, o.optInt("span", 1)));
                int rs = Math.max(1, Math.min(4, o.optInt("rowSpan", 1)));
                TileSpec spec = new TileSpec(id, span, rs, o.optInt("row", 0), o.optInt("col", 0));
                spec.locked = o.optBoolean("locked", false);
                spec.bgColor = o.optInt("bgColor", 0);
                spec.widgetId = o.optInt("widgetId", -1);
                spec.widgetProvider = o.optString("widgetProvider", "");
                spec.backWidgetId = o.optInt("backWidgetId", -1);
                spec.backWidgetProvider = o.optString("backWidgetProvider", "");
                JSONArray pj = o.optJSONArray("pics");
                if (pj != null) {
                    for (int k = 0; k < pj.length(); k++) {
                        String path = pj.optString(k, "");
                        if (!path.isEmpty()) spec.pics.add(path);
                    }
                }
                out.add(spec);
            }
        } catch (Exception e) {
            Logs.w("PinnedStore", "decode failed", e);
        }
        return out;
    }
}
