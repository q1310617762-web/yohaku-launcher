package com.yohaku.launcher;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.RenderEffect;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 余白投送 · 共享文件夹（手机 / 平板端，0.3.212）
 *
 * 入口：设置 → 余白投送「共享文件夹」。列表来自电脑端 /api/library：电脑、手机、平板投送的文件
 * 是同一份逻辑共享文件夹；本机有副本（Download/余白投送）的标「本机已存」，别的设备收到的文件
 * 也能在这里看到，点开时按需拉回本机。任意终端删除一处，电脑端记墓碑，其它设备静默删本地副本；
 * 只有发起删除的这台设备弹 Toast。
 */
public class DropLibraryActivity extends Activity {
    private static final int BG = 0xFF0B0E11;
    private static final int CARD = 0xFF14191E;
    private static final int CARD_2 = 0xFF1A2026;
    private static final int STROKE = 0xFF232B33;
    private static final int TXT = 0xFFEDF1F4;
    private static final int SUB = 0xFF8A96A3;
    private static final int ACC = 0xFF3FBF90;
    private static final int AMBER = 0xFFD6A142;
    private static final int RED = 0xFFFF7A7A;
    private static final String K_CACHE = "lib_cache";
    private static final Map<String, Bitmap> THUMBS = new ConcurrentHashMap<>();

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private LinearLayout list;
    private TextView hint, emptyTitle, emptySub, refreshBtn;
    private TextView backBtn, titleView, subView, multiBtn, selAllBtn, deleteSelBtn;
    private LinearLayout selectBar;
    private ScrollView scroll;
    private View emptyBox;
    private SharedPreferences sp;
    private boolean loading = false;
    private boolean resumed = false;
    private String lastSig = "";
    private AlertDialog openDialog;

    // 多选（0.3.213 同版增补）：点右上「多选」或长按任意一行进入；刷新列表时保留仍然存在的选中项
    private boolean selectionMode = false;
    private final LinkedHashSet<String> selected = new LinkedHashSet<>();
    private final List<String> rowOrder = new ArrayList<>();
    private final Map<String, View> rowViews = new HashMap<>();
    private final Map<String, TextView> rowChecks = new HashMap<>();
    private final Map<String, View> rowActs = new HashMap<>();
    private final Map<String, String> nameByFid = new HashMap<>();
    private String baseHintText = "正在同步共享文件夹…";
    private int baseHintColor = SUB;

    private final Runnable pollTask = new Runnable() {
        @Override public void run() {
            if (!resumed) return;
            loadLibrary(false);
            ui.postDelayed(this, 3000);
        }
    };

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        sp = getSharedPreferences(DropFlash.PREFS, Context.MODE_PRIVATE);
        Window w = getWindow();
        try {
            w.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
            w.setStatusBarColor(BG);
            w.setNavigationBarColor(BG);
            w.setBackgroundDrawable(new ColorDrawable(BG));
            View decor = w.getDecorView();
            decor.setSystemUiVisibility(decor.getSystemUiVisibility()
                    & ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR & ~View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        } catch (Throwable t) { Logs.once("DropLibraryActivity.java:win", t); }
        buildUi();
        loadLibrary(true);
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        ui.removeCallbacks(pollTask);
        ui.postDelayed(pollTask, 3000);
    }

    @Override protected void onPause() {
        resumed = false;
        ui.removeCallbacks(pollTask);
        try { if (openDialog != null && openDialog.isShowing()) openDialog.dismiss(); } catch (Throwable t) { Logs.once("DropLibraryActivity.java:dlg", t); }
        super.onPause();
    }

    @Override protected void onDestroy() {
        ui.removeCallbacksAndMessages(null);
        try { io.shutdownNow(); } catch (Throwable t) { Logs.once("DropLibraryActivity.java:io", t); }
        super.onDestroy();
    }

    @Override public void onBackPressed() {
        if (selectionMode) { exitSelectionMode(); return; }
        super.onBackPressed();
    }

    private int dp(float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }

    private GradientDrawable bg(int fill, int stroke, int strokePx, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(radiusDp));
        if (strokePx > 0) g.setStroke(Math.max(1, strokePx), stroke);
        return g;
    }

    private TextView tv(String text, float size, int color, boolean medium) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, size);
        t.setTextColor(color);
        if (medium) t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        t.setIncludeFontPadding(true);
        return t;
    }

    private void buildUi() {
        final LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        root.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            @Override public WindowInsets onApplyWindowInsets(View v, WindowInsets ins) {
                Insets bars = ins.getInsets(WindowInsets.Type.systemBars());
                v.setPadding(0, bars.top, 0, bars.bottom);
                return ins;
            }
        });

        // ---- 顶栏：返回 + 标题 + 多选/全选 + 刷新
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(dp(14), dp(10), dp(14), dp(10));
        backBtn = tv("‹ 返回", 14f, ACC, true);
        backBtn.setPadding(dp(4), dp(8), dp(10), dp(8));
        backBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (selectionMode) exitSelectionMode();
                else finish();
            }
        });
        head.addView(backBtn, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tcp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tcp.leftMargin = dp(4);
        titleView = tv("共享文件夹", 19f, TXT, true);
        subView = tv("电脑 · 手机 · 平板共用一份 · 删除一处，其它设备静默同步", 11f, SUB, false);
        subView.setSingleLine(true);
        subView.setEllipsize(TextUtils.TruncateAt.END);
        titleCol.addView(titleView);
        titleCol.addView(subView, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        head.addView(titleCol, tcp);

        multiBtn = tv("多选", 12.5f, TXT, true);
        multiBtn.setGravity(Gravity.CENTER);
        multiBtn.setPadding(dp(10), dp(7), dp(10), dp(7));
        multiBtn.setBackground(bg(CARD_2, STROKE, dp(1), 8));
        multiBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (rowOrder.isEmpty()) return;
                enterSelectionMode(null);
            }
        });
        LinearLayout.LayoutParams mbp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mbp.rightMargin = dp(6);
        head.addView(multiBtn, mbp);

        selAllBtn = tv("全选", 12.5f, TXT, true);
        selAllBtn.setGravity(Gravity.CENTER);
        selAllBtn.setPadding(dp(10), dp(7), dp(10), dp(7));
        selAllBtn.setBackground(bg(CARD_2, STROKE, dp(1), 8));
        selAllBtn.setVisibility(View.GONE);
        selAllBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (selected.size() >= rowOrder.size()) selected.clear();
                else selected.addAll(rowOrder);
                applySelectionState();
            }
        });
        head.addView(selAllBtn, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        refreshBtn = tv("刷新", 12.5f, TXT, true);
        refreshBtn.setGravity(Gravity.CENTER);
        refreshBtn.setPadding(dp(10), dp(7), dp(10), dp(7));
        refreshBtn.setBackground(bg(CARD_2, STROKE, dp(1), 8));
        refreshBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { loadLibrary(true); }
        });
        head.addView(refreshBtn, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(head, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        View line = new View(this);
        line.setBackgroundColor(STROKE);
        root.addView(line, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(0.7f))));

        hint = tv("正在同步共享文件夹…", 11.5f, SUB, false);
        hint.setPadding(dp(16), dp(8), dp(16), dp(6));
        root.addView(hint, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // ---- 列表
        scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(12), dp(4), dp(12), dp(14));
        scroll.addView(list, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        FrameLayout wrap = new FrameLayout(this);
        wrap.addView(scroll, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        emptyBox = buildEmptyBox();
        emptyBox.setVisibility(View.GONE);
        FrameLayout.LayoutParams elp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        elp.gravity = Gravity.CENTER;
        elp.topMargin = dp(90);
        wrap.addView(emptyBox, elp);
        root.addView(wrap, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // ---- 多选底部操作栏
        selectBar = new LinearLayout(this);
        selectBar.setOrientation(LinearLayout.HORIZONTAL);
        selectBar.setPadding(dp(12), dp(8), dp(12), dp(8));
        selectBar.setBackgroundColor(CARD);
        deleteSelBtn = tv("删除所选", 13.5f, RED, true);
        deleteSelBtn.setGravity(Gravity.CENTER);
        deleteSelBtn.setPadding(dp(8), dp(10), dp(8), dp(10));
        deleteSelBtn.setBackground(bg(0x1CFF5A5A, 0x66FF5A5A, dp(1), 10));
        deleteSelBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { confirmDeleteSelected(); }
        });
        selectBar.addView(deleteSelBtn, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        selectBar.setVisibility(View.GONE);
        root.addView(selectBar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // ---- 底部说明
        TextView foot = tv("原件：手机 / 平板在 Download/余白投送，电脑在「图片」。删除只在本机提醒，其它设备无声同步。", 10.5f, SUB, false);
        foot.setPadding(dp(16), dp(7), dp(16), dp(9));
        foot.setSingleLine(false);
        root.addView(foot, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        setContentView(root);
    }

    private View buildEmptyBox() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setPadding(dp(24), dp(10), dp(24), dp(10));
        TextView mark = tv("余", 24f, ACC, true);
        mark.setGravity(Gravity.CENTER);
        mark.setBackground(bg(0x1F3FBF90, 0x553FBF90, dp(1), 12));
        box.addView(mark, new LinearLayout.LayoutParams(dp(48), dp(48)));
        emptyTitle = tv("共享文件夹还是空的", 14f, TXT, true);
        LinearLayout.LayoutParams p1 = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p1.topMargin = dp(10);
        box.addView(emptyTitle, p1);
        emptySub = tv("电脑端把文件拖到屏幕右边缘的「余」拖拽条，所有设备都会看到", 11.5f, SUB, false);
        emptySub.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams p2 = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p2.topMargin = dp(5);
        box.addView(emptySub, p2);
        return box;
    }

    private JSONObject readCache() {
        String raw = sp.getString(K_CACHE, "");
        if (raw == null || raw.isEmpty()) return null;
        try { return new JSONObject(raw); } catch (Throwable t) { return null; }
    }

    private void loadLibrary(final boolean manual) {
        if (loading) return;
        loading = true;
        if (manual) {
            refreshBtn.setEnabled(false);
            refreshBtn.setText("刷新中…");
        }
        if (list.getChildCount() == 0 && emptyBox.getVisibility() != View.VISIBLE) {
            hint.setText("正在同步共享文件夹…");
            hint.setTextColor(SUB);
        }
        final String ip = DropLibrary.serverIp(this);
        final int port = DropLibrary.serverPort(this);
        io.execute(new Runnable() {
            @Override public void run() {
                final JSONObject live = DropLibrary.fetchLibrary(DropLibraryActivity.this, ip, port);
                if (live != null) {
                    try { sp.edit().putString(K_CACHE, live.toString()).apply(); } catch (Throwable t) { Logs.once("DropLibraryActivity.java:cache", t); }
                }
                final JSONObject data = live != null ? live : readCache();
                ui.post(new Runnable() {
                    @Override public void run() {
                        loading = false;
                        refreshBtn.setEnabled(true);
                        refreshBtn.setText("刷新");
                        if (isFinishing() || isDestroyed()) return;
                        render(data, live != null, ip, port);
                    }
                });
            }
        });
    }

    private String sigOf(JSONObject data) {
        if (data == null) return "null";
        StringBuilder sb = new StringBuilder("offline?:").append(DropLibrary.serverIp(this));
        JSONArray arr = data.optJSONArray("files");
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                JSONObject f = arr.optJSONObject(i);
                if (f == null) continue;
                String fid = f.optString("fid");
                sb.append('|').append(fid).append(',').append(f.optString("name")).append(',')
                        .append(f.optBoolean("sensitive")).append(',').append(f.optBoolean("has_thumb"))
                        .append(',').append(f.optString("target_name")).append(',').append(f.optString("target"))
                        .append(',').append(f.optLong("size")).append(',').append(f.optLong("mtime"));
                String[] ref = DropLibrary.localRef(this, fid);
                sb.append(",L").append(ref != null ? ref[0] : "");
            }
        }
        return sb.toString();
    }

    private void render(JSONObject data, boolean online, final String ip, final int port) {
        final JSONArray files = data == null ? null : data.optJSONArray("files");
        // 本机已发起删除、还没同步到电脑的文件先不显示（离线删除后不会从旧缓存里冒出来）
        final Set<String> pending = new HashSet<>(DropLibrary.pendingList(this));
        final List<JSONObject> items = new ArrayList<>();
        if (files != null) {
            for (int i = 0; i < files.length(); i++) {
                JSONObject f = files.optJSONObject(i);
                if (f == null) continue;
                String fid = f.optString("fid", "");
                if (fid.isEmpty() || pending.contains(fid)) continue;
                items.add(f);
            }
        }
        final int count = items.size();
        // 离线时签名要带 offline 前缀，避免在线/离线切换时状态文案不刷新
        String sig = (online ? "on:" : "off:") + sigOf(data);
        if (sig.equals(lastSig)) return;
        lastSig = sig;

        if (!online) {
            baseHintText = "电脑不在线 · 显示上次同步的列表（删除会先记下，连上电脑后自动同步）";
            baseHintColor = AMBER;
        } else {
            baseHintText = "共 " + count + " 个文件 · 点击打开 · 右上角「多选」或长按可批量删除";
            baseHintColor = SUB;
        }

        list.removeAllViews();
        rowOrder.clear();
        rowViews.clear();
        rowChecks.clear();
        rowActs.clear();
        nameByFid.clear();
        Set<String> alive = new HashSet<>();
        for (JSONObject f : items) {
            String fid = f.optString("fid", "");
            alive.add(fid);
            nameByFid.put(fid, f.optString("name", "未命名文件"));
        }
        // 轮询刷新后去掉已经被别处删掉的选中项，其余选中项保留
        if (selectionMode) selected.retainAll(alive);

        boolean isEmpty = count == 0;
        emptyBox.setVisibility(isEmpty ? View.VISIBLE : View.GONE);
        scroll.setVisibility(isEmpty ? View.GONE : View.VISIBLE);
        if (isEmpty) {
            selectionMode = false;
            selected.clear();
            updateSelectionUi();
            applyRowSelection();
            return;
        }

        for (JSONObject f : items) {
            String fid = f.optString("fid", "");
            View row = buildRow(f, ip, port);
            list.addView(row);
            rowOrder.add(fid);
            rowViews.put(fid, row);
        }
        updateSelectionUi();
        applyRowSelection();
    }

    private String kindLabel(String kind) {
        if ("image".equals(kind)) return "图片";
        if ("video".equals(kind)) return "视频";
        if ("audio".equals(kind)) return "音频";
        if ("archive".equals(kind)) return "压缩包";
        if ("doc".equals(kind)) return "文档";
        return "文件";
    }

    private String fmtSize(long b) {
        if (b < 1024) return b + " B";
        double k = b / 1024.0;
        if (k < 1024) return String.format(Locale.US, k < 100 ? "%.1f KB" : "%.0f KB", k);
        double m = k / 1024.0;
        if (m < 1024) return String.format(Locale.US, m < 100 ? "%.1f MB" : "%.0f MB", m);
        return String.format(Locale.US, "%.2f GB", m / 1024.0);
    }

    private String fmtTime(long sec) {
        if (sec <= 0) return "";
        long ms = sec * 1000L;
        Date d = new Date(ms);
        Date now = new Date();
        SimpleDateFormat sameYear = new SimpleDateFormat("MM-dd HH:mm", Locale.getDefault());
        SimpleDateFormat today = new SimpleDateFormat("HH:mm", Locale.getDefault());
        SimpleDateFormat ymd = new SimpleDateFormat("yyyy-MM-dd", Locale.getDefault());
        if (ymd.format(d).equals(ymd.format(now))) return today.format(d);
        return sameYear.format(d);
    }

    private String mimeOf(String name) {
        String n = name == null ? "" : name.toLowerCase(Locale.ROOT);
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
        return "*/*";
    }

    private View buildRow(final JSONObject f, final String ip, final int port) {
        final String fid = f.optString("fid", "");
        final String name = f.optString("name", "未命名文件");
        final String kind = f.optString("kind", "file");
        final boolean hasThumb = f.optBoolean("has_thumb", false) && "image".equals(kind);
        final boolean sensitive = f.optBoolean("sensitive", false);
        final boolean local = DropLibrary.isLocal(this, fid);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(10), dp(10), dp(9), dp(10));
        row.setBackground(bg(CARD, STROKE, dp(1), 12));
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.bottomMargin = dp(8);
        row.setLayoutParams(rlp);
        row.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (selectionMode) toggleSelected(fid);
                else openFile(fid, name, local, ip, port);
            }
        });
        row.setOnLongClickListener(new View.OnLongClickListener() {
            @Override public boolean onLongClick(View v) {
                if (!selectionMode) {
                    enterSelectionMode(fid);
                } else {
                    toggleSelected(fid);
                }
                return true;
            }
        });

        // ---- 多选勾选圈（仅多选模式显示）
        final TextView check = tv("", 13f, BG, true);
        check.setGravity(Gravity.CENTER);
        check.setBackground(bg(CARD_2, STROKE, dp(1.5f), 11));
        check.setVisibility(View.GONE);
        LinearLayout.LayoutParams ckp = new LinearLayout.LayoutParams(dp(24), dp(24));
        ckp.rightMargin = dp(8);
        row.addView(check, ckp);
        rowChecks.put(fid, check);

        // ---- 缩略图
        FrameLayout thumbWrap = new FrameLayout(this);
        thumbWrap.setBackground(bg(CARD_2, STROKE, dp(1), 9));
        thumbWrap.setClipToOutline(true);
        thumbWrap.setOutlineProvider(ViewOutlineHelper.provider(dp(9)));
        final ImageView iv = new ImageView(this);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        thumbWrap.addView(iv, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        final TextView ph = tv(kindLabel(kind), 11f, SUB, false);
        ph.setGravity(Gravity.CENTER);
        thumbWrap.addView(ph, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        row.addView(thumbWrap, new LinearLayout.LayoutParams(dp(56), dp(56)));
        if (hasThumb) {
            ph.setVisibility(View.GONE);
            final Bitmap cached = THUMBS.get(fid);
            if (cached != null) {
                applyThumb(iv, ph, cached, sensitive);
            } else {
                iv.setTag(fid);
                io.execute(new Runnable() {
                    @Override public void run() {
                        final byte[] jpg = DropLibrary.fetchThumb(DropLibraryActivity.this, ip, port, fid);
                        if (jpg == null) return;
                        final Bitmap bm = BitmapFactory.decodeByteArray(jpg, 0, jpg.length);
                        if (bm == null) return;
                        THUMBS.put(fid, bm);
                        ui.post(new Runnable() {
                            @Override public void run() {
                                if (!fid.equals(iv.getTag())) return;
                                applyThumb(iv, ph, bm, sensitive);
                            }
                        });
                    }
                });
            }
        } else {
            iv.setVisibility(View.GONE);
        }

        // ---- 文字
        LinearLayout mid = new LinearLayout(this);
        mid.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        mlp.leftMargin = dp(10);
        mlp.rightMargin = dp(8);
        TextView nameView = tv(name, 13.5f, TXT, true);
        nameView.setMaxLines(2);
        nameView.setEllipsize(TextUtils.TruncateAt.END);
        mid.addView(nameView, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        StringBuilder meta = new StringBuilder();
        meta.append(kindLabel(kind)).append(" · ").append(fmtSize(f.optLong("size", 0)));
        String tm = fmtTime(f.optLong("mtime", 0));
        if (!tm.isEmpty()) meta.append(" · ").append(tm);
        if (sensitive) meta.append(" · 敏感图片");
        TextView metaView = tv(meta.toString(), 11f, sensitive ? AMBER : SUB, false);
        metaView.setPadding(0, dp(3), 0, 0);
        metaView.setSingleLine(true);
        metaView.setEllipsize(TextUtils.TruncateAt.END);
        mid.addView(metaView);

        String tgt = f.optString("target_name", "");
        String targetIp = f.optString("target", "");
        String tgtLabel = tgt.isEmpty() ? (targetIp.isEmpty() ? "全部设备" : targetIp) : tgt;
        String sync = local ? "本机已存 · Download/余白投送" : ("在 " + tgtLabel + " · 点开时拉回本机");
        TextView syncView = tv(sync, 10.8f, local ? ACC : SUB, false);
        syncView.setPadding(0, dp(2), 0, 0);
        syncView.setSingleLine(true);
        syncView.setEllipsize(TextUtils.TruncateAt.END);
        mid.addView(syncView);
        row.addView(mid, mlp);

        // ---- 右侧按钮：打开 / 删除
        LinearLayout acts = new LinearLayout(this);
        acts.setOrientation(LinearLayout.VERTICAL);
        acts.setGravity(Gravity.CENTER_VERTICAL);
        TextView openBtn = tv("打开", 11.5f, TXT, true);
        openBtn.setGravity(Gravity.CENTER);
        openBtn.setPadding(dp(4), dp(6), dp(4), dp(6));
        openBtn.setBackground(bg(CARD_2, STROKE, dp(1), 7));
        openBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openFile(fid, name, local, ip, port); }
        });
        acts.addView(openBtn, new LinearLayout.LayoutParams(dp(52), ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView delBtn = tv("删除", 11.5f, RED, true);
        delBtn.setGravity(Gravity.CENTER);
        delBtn.setPadding(dp(4), dp(6), dp(4), dp(6));
        delBtn.setBackground(bg(0x12FF5A5A, 0x44FF5A5A, dp(1), 7));
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(52), ViewGroup.LayoutParams.WRAP_CONTENT);
        dlp.topMargin = dp(6);
        delBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { confirmDelete(fid, name, local, ip, port); }
        });
        acts.addView(delBtn, dlp);
        rowActs.put(fid, acts);
        row.addView(acts, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return row;
    }

    // ------------------------------------------------------------------ 多选批量管理

    private void enterSelectionMode(String initialFid) {
        if (rowOrder.isEmpty()) return;
        selectionMode = true;
        selected.clear();
        if (initialFid != null && !initialFid.isEmpty() && rowViews.containsKey(initialFid)) {
            selected.add(initialFid);
        }
        applySelectionState();
    }

    private void exitSelectionMode() {
        selectionMode = false;
        selected.clear();
        applySelectionState();
    }

    private void toggleSelected(String fid) {
        if (!selectionMode || fid == null || fid.isEmpty()) return;
        if (!selected.remove(fid)) selected.add(fid);
        applySelectionState();
    }

    private void applySelectionState() {
        applyRowSelection();
        updateSelectionUi();
    }

    private void applyRowSelection() {
        for (String fid : rowOrder) {
            boolean sel = selected.contains(fid);
            View row = rowViews.get(fid);
            if (row != null) {
                row.setBackground(sel
                        ? bg(0xFF162A22, ACC, dp(1.5f), 12)
                        : bg(CARD, STROKE, dp(1), 12));
            }
            TextView chk = rowChecks.get(fid);
            if (chk != null) {
                chk.setVisibility(selectionMode ? View.VISIBLE : View.GONE);
                chk.setText(sel ? "✓" : "");
                chk.setBackground(sel
                        ? bg(ACC, 0, 0, 11)
                        : bg(CARD_2, STROKE, dp(1.5f), 11));
            }
            View acts = rowActs.get(fid);
            if (acts != null) acts.setVisibility(selectionMode ? View.GONE : View.VISIBLE);
        }
    }

    private void updateSelectionUi() {
        if (selectionMode) {
            backBtn.setText("取消");
            titleView.setText(selected.isEmpty() ? "选择文件" : "已选 " + selected.size() + " 项");
            subView.setText("点击文件勾选 / 取消 · 批量删除会同步到所有设备");
            hint.setText("已选 " + selected.size() + " / " + rowOrder.size() + " 项 · 点「删除所选」批量同步删除");
            hint.setTextColor(selected.isEmpty() ? SUB : TXT);
            multiBtn.setVisibility(View.GONE);
            refreshBtn.setVisibility(View.GONE);
            selAllBtn.setVisibility(rowOrder.isEmpty() ? View.GONE : View.VISIBLE);
            boolean allSel = !rowOrder.isEmpty() && selected.size() >= rowOrder.size();
            selAllBtn.setText(allSel ? "取消全选" : "全选");
            selectBar.setVisibility(View.VISIBLE);
            deleteSelBtn.setEnabled(!selected.isEmpty());
            deleteSelBtn.setAlpha(selected.isEmpty() ? 0.45f : 1f);
            deleteSelBtn.setText(selected.isEmpty() ? "删除所选" : "删除所选（" + selected.size() + "）");
        } else {
            backBtn.setText("‹ 返回");
            titleView.setText("共享文件夹");
            subView.setText("电脑 · 手机 · 平板共用一份 · 删除一处，其它设备静默同步");
            multiBtn.setVisibility(rowOrder.isEmpty() ? View.GONE : View.VISIBLE);
            refreshBtn.setVisibility(View.VISIBLE);
            selAllBtn.setVisibility(View.GONE);
            selectBar.setVisibility(View.GONE);
            hint.setText(baseHintText);
            hint.setTextColor(baseHintColor);
        }
    }

    private void confirmDeleteSelected() {
        final List<String> ids = new ArrayList<>(selected);
        if (ids.isEmpty()) return;
        final String ip = DropLibrary.serverIp(this);
        final int port = DropLibrary.serverPort(this);
        StringBuilder names = new StringBuilder();
        int shown = 0;
        for (String fid : ids) {
            if (shown >= 6) break;
            String nm = nameByFid.get(fid);
            if (nm == null || nm.isEmpty()) nm = "未命名文件";
            if (nm.length() > 26) nm = nm.substring(0, 24) + "…";
            names.append("· ").append(nm).append('\n');
            shown++;
        }
        if (ids.size() > shown) names.append("… 等共 ").append(ids.size()).append(" 个文件\n");
        String msg = "将删除以下 " + ids.size() + " 个文件：\n" + names
                + "\n会从电脑、手机和平板的共享文件夹里同步删除。\n\n"
                + "只有这台设备显示提醒，其它设备静默删除；本机 Download/余白投送 里的副本也会删掉，不可恢复。";
        try {
            new AlertDialog.Builder(this)
                    .setTitle("删除 " + ids.size() + " 个共享文件？")
                    .setMessage(msg)
                    .setNegativeButton("取消", null)
                    .setPositiveButton("删除", new android.content.DialogInterface.OnClickListener() {
                        @Override public void onClick(android.content.DialogInterface d, int which) {
                            doDeleteBatch(ids, ip, port);
                        }
                    })
                    .show();
        } catch (Throwable t) {
            Logs.once("DropLibraryActivity.java:confirmBatch", t);
        }
    }

    private void doDeleteBatch(final List<String> fids, final String ip, final int port) {
        if (fids == null || fids.isEmpty()) return;
        io.execute(new Runnable() {
            @Override public void run() {
                int synced = 0, failed = 0;
                boolean offline = false;
                // 先逐个删本机副本并记待同步队列；电脑在线时顺序上报，一旦失败就把剩余留在队列
                for (String fid : fids) {
                    DropLibrary.deleteLocalAndQueue(DropLibraryActivity.this, fid);
                    if (!offline) {
                        boolean sent = DropLibrary.requestDelete(DropLibraryActivity.this, ip, port, fid);
                        if (sent) {
                            DropLibrary.removePending(DropLibraryActivity.this, fid);
                            synced++;
                        } else {
                            offline = true;
                            failed++;
                        }
                    } else {
                        failed++;
                    }
                }
                DropFlash.wakePollFromLibrary();
                final int total = fids.size();
                final int fs = synced, ff = failed;
                ui.post(new Runnable() {
                    @Override public void run() {
                        if (isFinishing() || isDestroyed()) return;
                        selectionMode = false;
                        selected.clear();
                        if (ff == 0) toast("已删除 " + total + " 个文件 · 其它设备已同步静默删除");
                        else if (fs == 0) toast("已删除 " + total + " 个文件 · 连上电脑后会同步到其它设备");
                        else toast("已删除 " + fs + " 个 · 其余 " + ff + " 个连上电脑后同步");
                        lastSig = "";
                        applyRowSelection();
                        updateSelectionUi();
                        loadLibrary(true);
                    }
                });
            }
        });
    }

    private void applyThumb(ImageView iv, TextView ph, Bitmap bm, boolean sensitive) {
        iv.setImageBitmap(bm);
        iv.setVisibility(View.VISIBLE);
        ph.setVisibility(View.GONE);
        if (sensitive && Build.VERSION.SDK_INT >= 31) {
            try { iv.setRenderEffect(RenderEffect.createBlurEffect(22f, 22f, Shader.TileMode.CLAMP)); }
            catch (Throwable t) { Logs.once("DropLibraryActivity.java:blur", t); }
        } else {
            try { iv.setRenderEffect(null); } catch (Throwable t) { Logs.once("DropLibraryActivity.java:blur0", t); }
        }
    }

    /** 极简圆角轮廓提供者（clipToOutline 用），不依赖 AndroidX。 */
    private static class ViewOutlineHelper {
        static android.view.ViewOutlineProvider provider(final int radiusPx) {
            return new android.view.ViewOutlineProvider() {
                @Override public void getOutline(View view, android.graphics.Outline outline) {
                    outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radiusPx);
                }
            };
        }
    }

    private void toast(String msg) {
        try { Toast.makeText(this, msg, Toast.LENGTH_SHORT).show(); } catch (Throwable t) { Logs.once("DropLibraryActivity.java:toast", t); }
    }

    private void openUri(Uri uri, String name) {
        Intent i = new Intent(Intent.ACTION_VIEW);
        i.setDataAndType(uri, mimeOf(name));
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivity(i);
            return;
        } catch (ActivityNotFoundException e) {
            Logs.w("DropLibraryActivity", "no viewer for " + name + ": " + e);
        } catch (Throwable t) {
            Logs.w("DropLibraryActivity", "open fail " + name + ": " + t);
        }
        try {
            Intent g = new Intent(Intent.ACTION_VIEW);
            g.setDataAndType(uri, "*/*");
            g.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(g);
        } catch (Throwable t2) {
            toast("没有可打开这个文件的应用");
        }
    }

    private void openFile(final String fid, final String name, final boolean localHint, final String ip, final int port) {
        if (localHint) {
            String[] ref = DropLibrary.localRef(this, fid);
            if (ref != null && DropLibrary.uriExists(this, ref[0])) {
                openUri(Uri.parse(ref[0]), ref[1].isEmpty() ? name : ref[1]);
                return;
            }
        }
        toast("正在从电脑拉取「" + name + "」到 Download/余白投送…");
        io.execute(new Runnable() {
            @Override public void run() {
                final Uri uri = DropLibrary.fetchIntoLocal(DropLibraryActivity.this, ip, port, fid, name);
                ui.post(new Runnable() {
                    @Override public void run() {
                        if (isFinishing() || isDestroyed()) return;
                        if (uri != null) {
                            openUri(uri, name);
                            lastSig = "";
                            loadLibrary(true);
                        } else {
                            toast("打开失败：电脑不在线，或文件已被删除");
                            lastSig = "";
                            loadLibrary(false);
                        }
                    }
                });
            }
        });
    }

    private void confirmDelete(final String fid, final String name, final boolean local, final String ip, final int port) {
        try {
            new AlertDialog.Builder(this)
                    .setTitle("删除共享文件？")
                    .setMessage("「" + name + "」会从电脑、手机和平板的共享文件夹里同步删除。\n\n"
                            + "只有这台设备显示提醒，其它设备静默删除；本机 Download/余白投送 里的副本也会删掉，不可恢复。")
                    .setNegativeButton("取消", null)
                    .setPositiveButton("删除", new android.content.DialogInterface.OnClickListener() {
                        @Override public void onClick(android.content.DialogInterface d, int which) {
                            doDelete(fid, name, local, ip, port);
                        }
                    })
                    .show();
        } catch (Throwable t) {
            Logs.once("DropLibraryActivity.java:confirm", t);
        }
    }

    private void doDelete(final String fid, final String name, final boolean local, final String ip, final int port) {
        io.execute(new Runnable() {
            @Override public void run() {
                // 先删本机副本 + 记待同步删除，再立刻上报电脑；电脑不在线时留在队列里，连上就补报
                DropLibrary.deleteLocalAndQueue(DropLibraryActivity.this, fid);
                boolean sent = DropLibrary.requestDelete(DropLibraryActivity.this, ip, port, fid);
                if (sent) DropLibrary.removePending(DropLibraryActivity.this, fid);
                DropFlash.wakePollFromLibrary();
                final boolean synced = sent;
                ui.post(new Runnable() {
                    @Override public void run() {
                        if (isFinishing() || isDestroyed()) return;
                        if (synced) toast("已删除「" + name + "」· 其它设备已同步静默删除");
                        else toast(local ? "已删除本机副本 · 连上电脑后会同步到其它设备"
                                : "已记下删除 · 连上电脑后会同步到其它设备");
                        lastSig = "";
                        loadLibrary(true);
                    }
                });
            }
        });
    }
}