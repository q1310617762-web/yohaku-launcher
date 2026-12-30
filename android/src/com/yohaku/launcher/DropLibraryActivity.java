package com.yohaku.launcher;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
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
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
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
    private static final int REQ_PICK_FILES = 0x4C53;
    private static final int REQ_PICK_FILES_PC = 0x4C54;
    private static final Map<String, Bitmap> THUMBS = new ConcurrentHashMap<>();

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final ExecutorService sendIo = Executors.newSingleThreadExecutor();
    private LinearLayout list;
    private TextView hint, emptyTitle, emptySub, refreshBtn;
    private TextView backBtn, titleView, subView, multiBtn, selAllBtn, deleteSelBtn, sendSelBtn;
    private LinearLayout selectBar;
    private ScrollView scroll;
    private View emptyBox;
    private TextView nearbyState, nearbySendBtn;
    private View pcBar;
    private TextView pcState, pcSub, pcSendBtn;
    private SharedPreferences sp;
    private boolean loading = false;
    private boolean resumed = false;
    private String lastSig = "";
    private AlertDialog openDialog;
    private AlertDialog sendDialog;
    private AlertDialog pcDialog;
    private boolean pcOnline = false;
    private boolean pcChecked = false;
    private boolean pcUploading = false;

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

    private final Runnable nearbyPoll = new Runnable() {
        @Override public void run() {
            if (!resumed) return;
            refreshNearbyUi();
            ui.postDelayed(this, 700);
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
        // 附近互传：页面打开时确保服务在跑并立刻广播一次，附近设备 1~2 秒内出现
        try { LocalSend.start(this); LocalSend.scan(this); } catch (Throwable t) { Logs.once("DropLibraryActivity.java:lsStart", t); }
        ui.removeCallbacks(nearbyPoll);
        ui.post(nearbyPoll);
    }

    @Override protected void onPause() {
        resumed = false;
        ui.removeCallbacks(pollTask);
        ui.removeCallbacks(nearbyPoll);
        try { if (openDialog != null && openDialog.isShowing()) openDialog.dismiss(); } catch (Throwable t) { Logs.once("DropLibraryActivity.java:dlg", t); }
        try { if (sendDialog != null && sendDialog.isShowing()) sendDialog.dismiss(); } catch (Throwable t) { Logs.once("DropLibraryActivity.java:sendDlg", t); }
        try { if (pcDialog != null && pcDialog.isShowing()) pcDialog.dismiss(); } catch (Throwable t) { Logs.once("DropLibraryActivity.java:pcDlg", t); }
        super.onPause();
    }

    @Override protected void onDestroy() {
        ui.removeCallbacksAndMessages(null);
        try { io.shutdownNow(); } catch (Throwable t) { Logs.once("DropLibraryActivity.java:io", t); }
        try { sendIo.shutdownNow(); } catch (Throwable t) { Logs.once("DropLibraryActivity.java:sendIo", t); }
        super.onDestroy();
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null) return;
        if (requestCode != REQ_PICK_FILES && requestCode != REQ_PICK_FILES_PC) return;
        final List<Uri> uris = collectPickerUris(data);
        if (uris.isEmpty()) return;
        if (requestCode == REQ_PICK_FILES_PC) {
            uploadUrisToPc(uris, null, false);
            return;
        }
        try { LocalSend.scan(this); } catch (Throwable t) { Logs.once("DropLibraryActivity.java:pickScan", t); }
        chooseDevicePicker(uris, 0);
    }

    private List<Uri> collectPickerUris(Intent data) {
        final List<Uri> uris = new ArrayList<>();
        try {
            ClipData cd = data.getClipData();
            if (cd != null) {
                for (int i = 0; i < cd.getItemCount(); i++) {
                    Uri u = cd.getItemAt(i).getUri();
                    if (u != null) uris.add(u);
                }
            }
            if (uris.isEmpty() && data.getData() != null) uris.add(data.getData());
        } catch (Throwable t) {
            Logs.once("DropLibraryActivity.java:pickResult", t);
        }
        return uris;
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
        subView = tv("电脑 · 手机 · 平板共用一份 · 删除一处，其它设备静默同步 · 支持发送到电脑/附近互传", 11f, SUB, false);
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

        // ---- 电脑入口：共享文件夹页直接选文件/图片发到电脑（不依赖 LocalSend 发现）
        LinearLayout pcCard = new LinearLayout(this);
        pcCard.setOrientation(LinearLayout.HORIZONTAL);
        pcCard.setGravity(Gravity.CENTER_VERTICAL);
        pcCard.setPadding(dp(10), dp(7), dp(10), dp(8));
        pcBar = pcCard;
        LinearLayout.LayoutParams pcp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pcp.leftMargin = dp(12);
        pcp.rightMargin = dp(12);
        pcp.bottomMargin = dp(4);
        TextView pcIco = tv("电", 12f, ACC, true);
        pcIco.setGravity(Gravity.CENTER);
        pcIco.setBackground(bg(0x1F3FBF90, 0x553FBF90, dp(1), 8));
        LinearLayout.LayoutParams pclp = new LinearLayout.LayoutParams(dp(30), dp(30));
        pclp.rightMargin = dp(8);
        pcCard.addView(pcIco, pclp);
        LinearLayout pcCol = new LinearLayout(this);
        pcCol.setOrientation(LinearLayout.VERTICAL);
        pcState = tv("电脑 · 正在连接…", 11.5f, SUB, true);
        pcState.setSingleLine(true);
        pcState.setEllipsize(TextUtils.TruncateAt.END);
        pcSub = tv("图片 / 文件可发送到电脑共享文件夹", 10f, SUB, false);
        pcSub.setSingleLine(true);
        pcSub.setEllipsize(TextUtils.TruncateAt.END);
        pcCol.addView(pcState);
        pcCol.addView(pcSub);
        pcCard.addView(pcCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        pcSendBtn = tv("发送到电脑", 11.5f, 0xFF062016, true);
        pcSendBtn.setGravity(Gravity.CENTER);
        pcSendBtn.setPadding(dp(10), dp(7), dp(10), dp(7));
        pcSendBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { pickFilesForPc(); }
        });
        LinearLayout.LayoutParams pcbp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pcbp.leftMargin = dp(6);
        pcCard.addView(pcSendBtn, pcbp);
        pcCard.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { pickFilesForPc(); }
        });
        root.addView(pcCard, pcp);

        // ---- 附近互传条（LocalSend v2 兼容）：显示已发现设备，右边发送本机文件
        LinearLayout nearbyBar = new LinearLayout(this);
        nearbyBar.setOrientation(LinearLayout.HORIZONTAL);
        nearbyBar.setGravity(Gravity.CENTER_VERTICAL);
        nearbyBar.setPadding(dp(12), dp(4), dp(12), dp(8));
        nearbyBar.setBackground(bg(CARD, STROKE, dp(1), 10));
        LinearLayout.LayoutParams nbp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        nbp.leftMargin = dp(12);
        nbp.rightMargin = dp(12);
        nbp.bottomMargin = dp(4);
        nearbyState = tv("附近互传 · 正在查找附近设备…", 11f, SUB, false);
        nearbyState.setMaxLines(2);
        nearbyState.setEllipsize(TextUtils.TruncateAt.END);
        nearbyState.setPadding(dp(10), dp(8), dp(6), dp(8));
        nearbyState.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showNearbyDialog(); }
        });
        nearbyBar.addView(nearbyState, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        nearbySendBtn = tv("发送文件", 12f, ACC, true);
        nearbySendBtn.setGravity(Gravity.CENTER);
        nearbySendBtn.setPadding(dp(10), dp(7), dp(10), dp(7));
        nearbySendBtn.setBackground(bg(0x1F3FBF90, 0x553FBF90, dp(1), 8));
        nearbySendBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { pickFilesForSend(); }
        });
        nearbyBar.addView(nearbySendBtn, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        nearbyBar.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showNearbyDialog(); }
        });
        root.addView(nearbyBar, nbp);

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
        sendSelBtn = tv("发送到设备", 13.5f, ACC, true);
        sendSelBtn.setGravity(Gravity.CENTER);
        sendSelBtn.setPadding(dp(8), dp(10), dp(8), dp(10));
        sendSelBtn.setBackground(bg(0x1F3FBF90, 0x553FBF90, dp(1), 10));
        sendSelBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { sendSelectedToNearby(); }
        });
        LinearLayout.LayoutParams sblp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        sblp.rightMargin = dp(8);
        selectBar.addView(sendSelBtn, sblp);
        selectBar.addView(deleteSelBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        selectBar.setVisibility(View.GONE);
        root.addView(selectBar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // ---- 底部说明
        TextView foot = tv("原件：手机 / 平板在 Download/余白投送，电脑在「图片」。上方「发送到电脑」可直接把本机图片/文件发到电脑并入共享文件夹；附近互传（LocalSend 兼容）收到的文件也存这里；删除只在本机提醒，其它余白设备无声同步。", 10.5f, SUB, false);
        foot.setPadding(dp(16), dp(7), dp(16), dp(9));
        foot.setSingleLine(false);
        root.addView(foot, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        setContentView(root);
        refreshPcUi();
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
        emptySub = tv("点上方「发送到电脑」把本机图片/文件发给电脑，或把文件拖到电脑屏幕右边缘的「余」拖拽条；附近互传收到的文件也会出现在这里", 11.5f, SUB, false);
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
                // 电脑不在线也显示本机 Download/余白投送 的文件（含附近互传刚收到的），不让手机互传被电脑绑住
                final JSONObject base = live != null ? live : readCache();
                final JSONObject data = DropLibrary.withLocalFiles(DropLibraryActivity.this, base);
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
        pcOnline = online;
        pcChecked = true;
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
            baseHintText = "电脑不在线 · 显示本机与上次同步的列表 · 连上电脑后可发送到电脑，附近互传仍可用";
            baseHintColor = AMBER;
        } else {
            baseHintText = "共 " + count + " 个文件 · 点击打开 · 右上角「多选」或长按可发送/批量删除（电脑 / 附近设备）";
            baseHintColor = SUB;
        }
        refreshPcUi();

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
        final boolean localOnly = DropLibrary.isLocalOnlyFid(fid);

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
                        final Bitmap bm;
                        if (local) {
                            bm = DropLibrary.localThumb(DropLibraryActivity.this, fid);
                        } else {
                            final byte[] jpg = DropLibrary.fetchThumb(DropLibraryActivity.this, ip, port, fid);
                            bm = jpg == null ? null : BitmapFactory.decodeByteArray(jpg, 0, jpg.length);
                        }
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
        String sync = localOnly
                ? "仅本机 · Download/余白投送"
                : (local ? "本机已存 · Download/余白投送" : ("在 " + tgtLabel + " · 点开时拉回本机"));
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
            @Override public void onClick(View v) { confirmDelete(fid, name, local, localOnly, ip, port); }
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
            subView.setText("点击文件勾选 / 取消 · 可发送到电脑或附近设备，也可批量同步删除");
            hint.setText("已选 " + selected.size() + " / " + rowOrder.size() + " 项 · 点「发送到设备」给附近手机/电脑，或「删除所选」同步删除");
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
            sendSelBtn.setEnabled(!selected.isEmpty());
            sendSelBtn.setAlpha(selected.isEmpty() ? 0.45f : 1f);
            sendSelBtn.setText(selected.isEmpty() ? "发送到设备" : "发送到设备（" + selected.size() + "）");
        } else {
            backBtn.setText("‹ 返回");
            titleView.setText("共享文件夹");
            subView.setText("电脑 · 手机 · 平板共用一份 · 删除一处，其它余白设备静默同步 · 支持发送到电脑/附近互传");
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
                + "\n共享库文件会从电脑、手机和平板的共享文件夹里同步删除，只有这台设备显示提醒；"
                + "「仅本机」文件只删本机 Download/余白投送 副本，不影响其它设备。删除后不可恢复。";
        try {
            new AlertDialog.Builder(this)
                    .setTitle("删除 " + ids.size() + " 个文件？")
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
                int synced = 0, failed = 0, localDel = 0;
                boolean offline = false;
                // 先逐个删本机副本并记待同步队列；电脑在线时顺序上报，一旦失败就把剩余留在队列
                for (String fid : fids) {
                    if (DropLibrary.isLocalOnlyFid(fid)) {
                        DropLibrary.deleteLocalOnly(DropLibraryActivity.this, fid);
                        localDel++;
                        continue;
                    }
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
                final int fs = synced, ff = failed, fl = localDel;
                ui.post(new Runnable() {
                    @Override public void run() {
                        if (isFinishing() || isDestroyed()) return;
                        selectionMode = false;
                        selected.clear();
                        if (ff == 0 && fs == 0) toast("已删除 " + fl + " 个本机文件");
                        else if (ff == 0) toast("已删除 " + total + " 个文件 · 其它余白设备已同步静默删除");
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
        if (ApkInstall.isApk(name)) {
            ApkInstall.start(this, uri, name);
            return;
        }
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

    private void confirmDelete(final String fid, final String name, final boolean local, final boolean localOnly, final String ip, final int port) {
        try {
            String msg = localOnly
                    ? "「" + name + "」是仅本机文件，只会删除本机 Download/余白投送 里的副本，不影响其它设备，不可恢复。"
                    : "「" + name + "」会从电脑、手机和平板的共享文件夹里同步删除。\n\n"
                    + "只有这台设备显示提醒，其它设备静默删除；本机 Download/余白投送 里的副本也会删掉，不可恢复。";
            new AlertDialog.Builder(this)
                    .setTitle(localOnly ? "删除本机文件？" : "删除共享文件？")
                    .setMessage(msg)
                    .setNegativeButton("取消", null)
                    .setPositiveButton("删除", new android.content.DialogInterface.OnClickListener() {
                        @Override public void onClick(android.content.DialogInterface d, int which) {
                            doDelete(fid, name, local, localOnly, ip, port);
                        }
                    })
                    .show();
        } catch (Throwable t) {
            Logs.once("DropLibraryActivity.java:confirm", t);
        }
    }

    private void doDelete(final String fid, final String name, final boolean local, final boolean localOnly, final String ip, final int port) {
        io.execute(new Runnable() {
            @Override public void run() {
                if (localOnly) {
                    DropLibrary.deleteLocalOnly(DropLibraryActivity.this, fid);
                    DropFlash.wakePollFromLibrary();
                    ui.post(new Runnable() {
                        @Override public void run() {
                            if (isFinishing() || isDestroyed()) return;
                            toast("已删除本机文件「" + name + "」");
                            lastSig = "";
                            loadLibrary(true);
                        }
                    });
                    return;
                }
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

    // ------------------------------------------------------------------ 发送到电脑（余白投送共享库）

    private String pcDisplayName() {
        String n = sp == null ? "" : sp.getString(DropFlash.K_NAME, "");
        if (n == null || n.trim().isEmpty()) n = "电脑";
        return n.trim();
    }

    private void refreshPcUi() {
        if (pcBar == null || pcState == null || pcSendBtn == null || isFinishing() || isDestroyed()) return;
        boolean online = pcOnline && !DropLibrary.serverIp(this).isEmpty();
        if (!pcChecked) {
            pcState.setText("电脑 · 正在连接…");
            pcState.setTextColor(SUB);
            pcSub.setText("图片 / 文件可发送到电脑共享文件夹");
            pcSub.setTextColor(SUB);
            pcBar.setBackground(bg(CARD, STROKE, dp(1), 10));
            pcSendBtn.setText("发送到电脑");
            pcSendBtn.setTextColor(ACC);
            pcSendBtn.setBackground(bg(CARD_2, STROKE, dp(1), 8));
            return;
        }
        if (!online) {
            pcState.setText("电脑 · 未连接");
            pcState.setTextColor(AMBER);
            pcSub.setText("确认电脑打开机场流量管家并连同一个 Wi-Fi");
            pcSub.setTextColor(SUB);
            pcBar.setBackground(bg(CARD, STROKE, dp(1), 10));
            pcSendBtn.setText("发送到电脑");
            pcSendBtn.setTextColor(ACC);
            pcSendBtn.setBackground(bg(CARD_2, STROKE, dp(1), 8));
            return;
        }
        String nm = pcDisplayName();
        pcState.setText("电脑 · " + ("电脑".equals(nm) ? "电脑在线（余白投送）" : nm + " 在线（余白投送）"));
        pcState.setTextColor(ACC);
        pcSub.setText("图片 / 文件存入电脑「图片」共享文件夹");
        pcSub.setTextColor(SUB);
        pcBar.setBackground(bg(0xFF12201B, 0x553FBF90, dp(1), 10));
        pcSendBtn.setText(pcUploading ? "发送中…" : "发送到电脑");
        pcSendBtn.setTextColor(0xFF062016);
        pcSendBtn.setBackground(bg(ACC, 0, 0, 8));
    }

    private boolean ensurePcForSend() {
        if (pcUploading) {
            toast("正在发送到电脑，请稍候…");
            return false;
        }
        if (!pcOnline || DropLibrary.serverIp(this).isEmpty()) {
            toast("电脑不在线：请确认电脑已打开机场流量管家，并与手机连同一个 Wi-Fi");
            lastSig = "";
            loadLibrary(true);
            refreshPcUi();
            return false;
        }
        return true;
    }

    private void pickFilesForPc() {
        if (!ensurePcForSend()) return;
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        try {
            startActivityForResult(i, REQ_PICK_FILES_PC);
        } catch (Throwable t) {
            Logs.w("DropLibraryActivity", "open pc picker fail: " + t);
            toast("没有可用的文件选择器");
        }
    }

    private String uploadErrorText(Throwable t) {
        String m = t == null ? "" : t.getMessage();
        if (m == null) m = "";
        if (m.contains("Failed to connect") || m.contains("Connection refused") || m.contains("ECONNREFUSED")) {
            return "电脑不在线";
        }
        if (m.contains("timeout") || m.contains("timed out")) return "连接电脑超时";
        if (m.contains("Unable to resolve host")) return "找不到电脑地址";
        if (m.trim().isEmpty()) m = t.getClass().getSimpleName();
        return m;
    }

    /**
     * 把一组 Uri 逐个上传到电脑共享库。names 可为 null（上传时按 Uri 查显示名）；
     * mapLocal=true 时上传成功后把返回 fid 绑回本机原件 Uri（仅用于 Download/余白投送 里的本机文件）。
     */
    private void uploadUrisToPc(final List<Uri> uris, final List<String> names, final boolean mapLocal) {
        if (uris == null || uris.isEmpty() || isFinishing() || isDestroyed()) return;
        if (!ensurePcForSend()) return;
        final String ip = DropLibrary.serverIp(this);
        final int port = DropLibrary.serverPort(this);
        final String targetName = pcDisplayName();
        final int total = uris.size();
        final List<Uri> uriList = new ArrayList<>(uris);
        final List<String> nameList = names == null ? null : new ArrayList<>(names);
        final TextView msgView = tv("正在准备…", 13f, TXT, false);
        msgView.setMaxLines(5);
        msgView.setLineSpacing(dp(2), 1.0f);
        final ProgressBar bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(1000);
        bar.setProgress(0);
        bar.setIndeterminate(true);
        try {
            bar.setProgressTintList(ColorStateList.valueOf(ACC));
            bar.setIndeterminateTintList(ColorStateList.valueOf(ACC));
        } catch (Throwable t) { Logs.once("DropLibraryActivity.java:pcBarTint", t); }
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(20);
        box.setPadding(pad, dp(8), pad, dp(2));
        box.addView(msgView, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.topMargin = dp(10);
        box.addView(bar, blp);
        final AlertDialog dlg;
        try {
            dlg = new AlertDialog.Builder(this)
                    .setTitle("发送到电脑「" + targetName + "」")
                    .setView(box)
                    .setCancelable(false)
                    .create();
            pcDialog = dlg;
            dlg.show();
        } catch (Throwable t) {
            Logs.once("DropLibraryActivity.java:pcDlgShow", t);
            return;
        }
        pcUploading = true;
        refreshPcUi();
        sendIo.execute(new Runnable() {
            @Override public void run() {
                int ok = 0;
                String firstErr = "";
                for (int i = 0; i < uriList.size(); i++) {
                    final int idx = i + 1;
                    final Uri u = uriList.get(i);
                    final String preferred = nameList != null && i < nameList.size() ? nameList.get(i) : null;
                    try {
                        JSONObject res = DropLibrary.uploadToPc(DropLibraryActivity.this, ip, port, u, preferred,
                                idx, total, new DropLibrary.UploadProgress() {
                            @Override public void onProgress(final int index, final int totalCount, final String name,
                                                              final long sent, final long totalBytes) {
                                final int pct = totalBytes <= 0 ? 0 : (int) Math.max(0, Math.min(100, sent * 100 / totalBytes));
                                ui.post(new Runnable() {
                                    @Override public void run() {
                                        if (!dlg.isShowing() || isFinishing() || isDestroyed()) return;
                                        String shown = name == null ? "文件" : name;
                                        if (shown.length() > 34) shown = shown.substring(0, 32) + "…";
                                        msgView.setText("正在发送 " + index + " / " + totalCount + "\n" + shown + "\n"
                                                + fmtSize(sent) + " / " + fmtSize(totalBytes) + " · " + pct + "%");
                                        bar.setIndeterminate(false);
                                        bar.setProgress(pct * 10);
                                    }
                                });
                            }
                        });
                        ok++;
                        if (mapLocal) {
                            String nfid = res == null ? "" : res.optString("fid", "");
                            String savedName = res == null ? "" : res.optString("name", "");
                            if (!nfid.isEmpty()) {
                                String localName = preferred != null && !preferred.trim().isEmpty() ? preferred : savedName;
                                DropLibrary.recordLocal(DropLibraryActivity.this, nfid, u, localName);
                            }
                        }
                    } catch (Throwable t) {
                        if (firstErr.isEmpty()) firstErr = uploadErrorText(t);
                        Logs.w("DropLibraryActivity", "upload pc fail #" + idx + ": " + t);
                    }
                }
                final int okCount = ok;
                final String errText = firstErr;
                ui.post(new Runnable() {
                    @Override public void run() {
                        pcUploading = false;
                        try { if (dlg.isShowing()) dlg.dismiss(); } catch (Throwable t) { Logs.once("DropLibraryActivity.java:pcDlgDismiss", t); }
                        if (isFinishing() || isDestroyed()) return;
                        if (okCount == total) {
                            toast("已发送 " + okCount + " 个文件到电脑「" + targetName + "」");
                        } else if (okCount > 0) {
                            toast("已发送 " + okCount + " 个文件到电脑，另有 " + (total - okCount) + " 个失败：" + errText);
                        } else {
                            toast("发送到电脑失败：" + (errText.isEmpty() ? "请重试" : errText));
                        }
                        if (okCount > 0) {
                            lastSig = "";
                            loadLibrary(true);
                        }
                        refreshPcUi();
                    }
                });
            }
        });
    }

    // ------------------------------------------------------------------ 附近互传（LocalSend v2 兼容）

    private void refreshNearbyUi() {
        if (nearbyState == null || isFinishing() || isDestroyed()) return;
        refreshPcUi();
        try {
            if (!LocalSend.isRunning()) {
                nearbyState.setText("附近互传 · 未开启（先去设置打开「余白投送」）");
                nearbyState.setTextColor(AMBER);
                return;
            }
            List<LocalSend.Peer> ps = LocalSend.peers();
            if (ps.isEmpty()) {
                nearbyState.setText("附近互传 · 正在查找附近手机/平板…（电脑用上方「发送到电脑」）");
                nearbyState.setTextColor(SUB);
                return;
            }
            StringBuilder names = new StringBuilder();
            int max = Math.min(ps.size(), 2);
            for (int i = 0; i < max; i++) {
                if (i > 0) names.append(" · ");
                names.append(ps.get(i).displayName());
            }
            if (ps.size() > max) names.append(" 等");
            nearbyState.setText("附近互传 · " + ps.size() + " 台在线 · " + names);
            nearbyState.setTextColor(ACC);
        } catch (Throwable t) {
            Logs.once("DropLibraryActivity.java:nearbyUi", t);
        }
    }

    private String peersSummary(List<LocalSend.Peer> ps) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < ps.size(); i++) {
            LocalSend.Peer p = ps.get(i);
            if (i > 0) sb.append('\n');
            sb.append(i + 1).append(". ").append(p.displayName());
            String model = p.deviceModel == null ? "" : p.deviceModel.trim();
            if (!model.isEmpty() && !model.equalsIgnoreCase(p.displayName())) sb.append("（").append(model).append("）");
            sb.append("\n   ").append(p.host).append(":").append(p.port).append(" · ").append("https".equalsIgnoreCase(p.protocol) ? "HTTPS" : "HTTP");
        }
        return sb.toString();
    }

    private void showNearbyDialog() {
        try { LocalSend.start(this); LocalSend.scan(this); } catch (Throwable t) { Logs.once("DropLibraryActivity.java:nearbyStart", t); }
        final List<LocalSend.Peer> ps = LocalSend.peers();
        AlertDialog.Builder b = new AlertDialog.Builder(this);
        if (!LocalSend.isRunning()) {
            b.setTitle("附近互传未开启");
            b.setMessage("请先在 设置 → 系统与权限 打开「余白投送」，附近互传服务会一起启动。");
            b.setPositiveButton("知道了", null);
        } else if (ps.isEmpty()) {
            b.setTitle("附近互传");
            b.setMessage("还没有发现附近设备。\n\n请确认：\n· 两台设备连同一个 Wi-Fi（不能是访客隔离/AP 隔离）\n· 对方也打开了余白投送或 LocalSend\n· 手机没有关闭余白的局域网权限\n· 要发给电脑：请直接用页面上的「发送到电脑」（电脑不加入附近互传）\n\n点「重新扫描」再找一次；也会用组播 + 广播双通道查找。");
            b.setPositiveButton("发送文件", new android.content.DialogInterface.OnClickListener() {
                @Override public void onClick(android.content.DialogInterface d, int which) { pickFilesForSend(); }
            });
            b.setNeutralButton("重新扫描", new android.content.DialogInterface.OnClickListener() {
                @Override public void onClick(android.content.DialogInterface d, int which) {
                    try { LocalSend.scan(DropLibraryActivity.this); } catch (Throwable t) { Logs.once("DropLibraryActivity.java:rescan", t); }
                    ui.postDelayed(new Runnable() { @Override public void run() { showNearbyDialog(); } }, 700);
                }
            });
            b.setNegativeButton("关闭", null);
        } else {
            b.setTitle("附近互传 · " + ps.size() + " 台设备");
            b.setMessage(peersSummary(ps) + "\n\n点「发送文件」选文件后再选设备；接收方首次会弹确认，之后自动接收。\n发电脑请直接用页面上的「发送到电脑」。");
            b.setPositiveButton("发送文件", new android.content.DialogInterface.OnClickListener() {
                @Override public void onClick(android.content.DialogInterface d, int which) { pickFilesForSend(); }
            });
            b.setNeutralButton("重新扫描", new android.content.DialogInterface.OnClickListener() {
                @Override public void onClick(android.content.DialogInterface d, int which) {
                    try { LocalSend.scan(DropLibraryActivity.this); } catch (Throwable t) { Logs.once("DropLibraryActivity.java:rescan2", t); }
                    ui.postDelayed(new Runnable() { @Override public void run() { showNearbyDialog(); } }, 700);
                }
            });
            b.setNegativeButton("关闭", null);
        }
        openDialog = b.show();
    }

    private void pickFilesForSend() {
        try {
            LocalSend.start(this);
            LocalSend.scan(this);
        } catch (Throwable t) {
            Logs.once("DropLibraryActivity.java:pickStart", t);
        }
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        try {
            startActivityForResult(i, REQ_PICK_FILES);
        } catch (Throwable t) {
            Logs.w("DropLibraryActivity", "open picker fail: " + t);
            toast("没有可用的文件选择器");
        }
    }

    private String pcTargetLabel() {
        String nm = pcDisplayName();
        return ("电脑".equals(nm) ? "电脑" : "电脑（" + nm + "）") + " · 余白投送（直接进共享文件夹）";
    }

    /** 选好要发的文件后选目标（电脑 + 附近设备）；attempt 用于等扫描结果（0→1→2）。 */
    private void chooseDevicePicker(final List<Uri> uris, final int attempt) {
        if (uris == null || uris.isEmpty() || isFinishing() || isDestroyed()) return;
        final List<LocalSend.Peer> ps = LocalSend.peers();
        final boolean pcOk = pcOnline && !DropLibrary.serverIp(this).isEmpty();
        if (ps.isEmpty() && !pcOk) {
            if (attempt < 2) {
                if (attempt == 0) toast("正在查找附近设备…");
                try { LocalSend.scan(this); } catch (Throwable t) { Logs.once("DropLibraryActivity.java:pickScanWait", t); }
                ui.postDelayed(new Runnable() {
                    @Override public void run() { chooseDevicePicker(uris, attempt + 1); }
                }, 700);
                return;
            }
            AlertDialog.Builder b = new AlertDialog.Builder(this);
            b.setTitle("没有发现可发送的设备");
            b.setMessage("请确认：\n· 电脑已打开机场流量管家并与本机在同一个 Wi-Fi（可直接用页面上的「发送到电脑」）\n· 附近手机 / 平板也开启了余白投送（或装了 LocalSend），并与本机在同一个 Wi-Fi\n\n选中的 " + uris.size() + " 个文件会保留，重新扫描后可直接发送。");
            b.setPositiveButton("重新扫描", new android.content.DialogInterface.OnClickListener() {
                @Override public void onClick(android.content.DialogInterface d, int which) {
                    try { LocalSend.scan(DropLibraryActivity.this); } catch (Throwable t) { Logs.once("DropLibraryActivity.java:pickScan2", t); }
                    ui.postDelayed(new Runnable() {
                        @Override public void run() { chooseDevicePicker(uris, 1); }
                    }, 700);
                }
            });
            b.setNegativeButton("取消", null);
            openDialog = b.show();
            return;
        }
        final int base = pcOk ? 1 : 0;
        final String[] labels = new String[base + ps.size()];
        if (pcOk) labels[0] = pcTargetLabel();
        for (int i = 0; i < ps.size(); i++) {
            LocalSend.Peer p = ps.get(i);
            labels[base + i] = p.displayName() + " · " + p.host + ":" + p.port;
        }
        AlertDialog.Builder b = new AlertDialog.Builder(this);
        b.setTitle("发送 " + uris.size() + " 个文件到…");
        b.setItems(labels, new android.content.DialogInterface.OnClickListener() {
            @Override public void onClick(android.content.DialogInterface d, int which) {
                if (pcOk && which == 0) uploadUrisToPc(uris, null, false);
                else startSend(uris, ps.get(which - base), "");
            }
        });
        b.setNegativeButton("取消", null);
        openDialog = b.show();
    }

    private void sendSelectedToNearby() {
        if (selected.isEmpty()) return;
        if (pcUploading) {
            toast("正在发送到电脑，请稍候…");
            return;
        }
        final List<String> fids = new ArrayList<>(selected);
        try { LocalSend.start(this); LocalSend.scan(this); } catch (Throwable t) { Logs.once("DropLibraryActivity.java:selSendStart", t); }
        chooseSelectedTarget(fids, 0);
    }

    /** 多选发送先选目标：电脑排第一，其次附近互传设备。 */
    private void chooseSelectedTarget(final List<String> fids, final int attempt) {
        if (fids == null || fids.isEmpty() || isFinishing() || isDestroyed()) return;
        final List<LocalSend.Peer> ps = LocalSend.peers();
        final boolean pcOk = pcOnline && !DropLibrary.serverIp(this).isEmpty();
        if (ps.isEmpty() && !pcOk) {
            if (attempt < 2) {
                if (attempt == 0) toast("正在查找附近设备…");
                try { LocalSend.scan(this); } catch (Throwable t) { Logs.once("DropLibraryActivity.java:selScanWait", t); }
                ui.postDelayed(new Runnable() {
                    @Override public void run() { chooseSelectedTarget(fids, attempt + 1); }
                }, 700);
                return;
            }
            AlertDialog.Builder b = new AlertDialog.Builder(this);
            b.setTitle("没有发现可发送的设备");
            b.setMessage("请确认：\n· 电脑已打开机场流量管家并与本机在同一个 Wi-Fi（可直接用页面上的「发送到电脑」）\n· 附近手机 / 平板也开启了余白投送（或装了 LocalSend），并与本机在同一个 Wi-Fi\n\n选中的 " + fids.size() + " 个文件仍保持勾选，可稍后再发。");
            b.setPositiveButton("重新扫描", new android.content.DialogInterface.OnClickListener() {
                @Override public void onClick(android.content.DialogInterface d, int which) {
                    try { LocalSend.scan(DropLibraryActivity.this); } catch (Throwable t) { Logs.once("DropLibraryActivity.java:selScan2", t); }
                    ui.postDelayed(new Runnable() {
                        @Override public void run() { chooseSelectedTarget(fids, 1); }
                    }, 700);
                }
            });
            b.setNegativeButton("取消", null);
            openDialog = b.show();
            return;
        }
        final int base = pcOk ? 1 : 0;
        final String[] labels = new String[base + ps.size()];
        if (pcOk) labels[0] = pcTargetLabel();
        for (int i = 0; i < ps.size(); i++) {
            LocalSend.Peer p = ps.get(i);
            labels[base + i] = p.displayName() + " · " + p.host + ":" + p.port;
        }
        AlertDialog.Builder b = new AlertDialog.Builder(this);
        b.setTitle("发送 " + fids.size() + " 个文件到…");
        b.setItems(labels, new android.content.DialogInterface.OnClickListener() {
            @Override public void onClick(android.content.DialogInterface d, int which) {
                if (pcOk && which == 0) sendSelectedToPc(fids);
                else sendSelectedToPeer(fids, ps.get(which - base));
            }
        });
        b.setNegativeButton("取消", null);
        openDialog = b.show();
    }

    private void sendSelectedToPc(final List<String> fids) {
        if (fids == null || fids.isEmpty()) return;
        if (!ensurePcForSend()) return;
        final List<Uri> uris = new ArrayList<>();
        final List<String> names = new ArrayList<>();
        int already = 0;
        int missing = 0;
        for (String fid : fids) {
            String nm = nameByFid.get(fid);
            if (nm == null || nm.trim().isEmpty()) nm = "文件";
            // 共享库里已有的 fid 原件本来就在电脑，不重复上传；只发本机独有文件
            if (!DropLibrary.isLocalOnlyFid(fid)) {
                already++;
                continue;
            }
            String[] ref = DropLibrary.localRef(this, fid);
            if (ref != null && ref.length > 0 && ref[0] != null && !ref[0].isEmpty()
                    && DropLibrary.uriExists(this, ref[0])) {
                String localName = ref.length > 1 && ref[1] != null && !ref[1].trim().isEmpty() ? ref[1] : nm;
                uris.add(Uri.parse(ref[0]));
                names.add(localName);
            } else {
                missing++;
            }
        }
        if (uris.isEmpty()) {
            if (already > 0 && missing == 0) toast("选中的文件已在电脑共享文件夹里，不需要重复发送");
            else if (already > 0) toast(already + " 个文件已在电脑共享文件夹里，其余不在本机无法发送");
            else toast("选中的文件不在本机，无法发送到电脑");
            return;
        }
        uploadUrisToPc(uris, names, true);
    }

    private void sendSelectedToPeer(final List<String> fids, final LocalSend.Peer peer) {
        if (fids == null || fids.isEmpty() || peer == null) return;
        final Map<String, String> names = new HashMap<>(nameByFid);
        toast("正在准备 " + fids.size() + " 个文件…");
        sendIo.execute(new Runnable() {
            @Override public void run() {
                final List<Uri> uris = new ArrayList<>();
                int skipped = 0;
                final String ip = DropLibrary.serverIp(DropLibraryActivity.this);
                final int port = DropLibrary.serverPort(DropLibraryActivity.this);
                for (String fid : fids) {
                    String[] ref = DropLibrary.localRef(DropLibraryActivity.this, fid);
                    if (ref != null && DropLibrary.uriExists(DropLibraryActivity.this, ref[0])) {
                        uris.add(Uri.parse(ref[0]));
                        continue;
                    }
                    // 共享库里别的设备收到的文件：先按电脑端接口拉回本机再发
                    String nm = names.get(fid);
                    if (nm == null) nm = "文件";
                    Uri fetched = null;
                    if (!DropLibrary.isLocalOnlyFid(fid) && !ip.isEmpty() && port > 0) {
                        fetched = DropLibrary.fetchIntoLocal(DropLibraryActivity.this, ip, port, fid, nm);
                    }
                    if (fetched != null) uris.add(fetched);
                    else skipped++;
                }
                final int sk = skipped;
                ui.post(new Runnable() {
                    @Override public void run() {
                        if (isFinishing() || isDestroyed()) return;
                        if (uris.isEmpty()) {
                            toast("选中的文件不在本机，且电脑不在线，无法发送");
                            return;
                        }
                        if (sk > 0) toast(sk + " 个文件不在本机且电脑离线，已跳过");
                        startSend(uris, peer, "");
                    }
                });
            }
        });
    }

    private void startSend(final List<Uri> uris, final LocalSend.Peer peer, final String pin) {
        if (uris == null || uris.isEmpty() || peer == null) return;
        final AlertDialog dlg;
        try {
            dlg = new AlertDialog.Builder(this)
                    .setTitle("发送到「" + peer.displayName() + "」")
                    .setMessage("正在准备…")
                    .setCancelable(false)
                    .create();
            sendDialog = dlg;
            dlg.show();
        } catch (Throwable t) {
            Logs.once("DropLibraryActivity.java:sendDlgShow", t);
            return;
        }
        sendIo.execute(new Runnable() {
            @Override public void run() {
                try {
                    final int sent = LocalSend.send(DropLibraryActivity.this, peer, uris, pin, new LocalSend.Progress() {
                        @Override public void onProgress(final int index, final int total, final String name, final long done, final long totalBytes) {
                            ui.post(new Runnable() {
                                @Override public void run() {
                                    if (dlg.isShowing() && !isFinishing() && !isDestroyed()) {
                                        dlg.setMessage("正在发送 " + index + " / " + total + "\n" + name + "\n" + fmtSize(done) + " / " + fmtSize(totalBytes));
                                    }
                                }
                            });
                        }
                    });
                    ui.post(new Runnable() {
                        @Override public void run() {
                            try { if (dlg.isShowing()) dlg.dismiss(); } catch (Throwable t) { Logs.once("DropLibraryActivity.java:sendDlgDismiss", t); }
                            if (isFinishing() || isDestroyed()) return;
                            toast(sent <= 0 ? "对方不需要这些文件" : ("已发送 " + sent + " 个文件到「" + peer.displayName() + "」"));
                        }
                    });
                } catch (final LocalSend.PinRequiredException pe) {
                    ui.post(new Runnable() {
                        @Override public void run() {
                            try { if (dlg.isShowing()) dlg.dismiss(); } catch (Throwable t) { Logs.once("DropLibraryActivity.java:sendDlgDismiss2", t); }
                            if (isFinishing() || isDestroyed()) return;
                            promptPin(uris, peer);
                        }
                    });
                } catch (final Throwable t) {
                    ui.post(new Runnable() {
                        @Override public void run() {
                            try { if (dlg.isShowing()) dlg.dismiss(); } catch (Throwable t2) { Logs.once("DropLibraryActivity.java:sendDlgDismiss3", t2); }
                            if (isFinishing() || isDestroyed()) return;
                            String m = t.getMessage();
                            if (m == null || m.isEmpty()) m = t.getClass().getSimpleName();
                            toast("发送失败：" + m);
                        }
                    });
                }
            }
        });
    }

    private void promptPin(final List<Uri> uris, final LocalSend.Peer peer) {
        final EditText et = new EditText(this);
        et.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        et.setHint("对方在设置里设置的附近互传 PIN");
        et.setSingleLine(true);
        int pad = dp(18);
        FrameLayout wrap = new FrameLayout(this);
        wrap.setPadding(pad, dp(6), pad, 0);
        wrap.addView(et, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        try {
            new AlertDialog.Builder(this)
                    .setTitle("对方需要 PIN")
                    .setMessage("「" + peer.displayName() + "」设置了附近互传 PIN，输入后才能接收。")
                    .setView(wrap)
                    .setNegativeButton("取消", null)
                    .setPositiveButton("发送", new android.content.DialogInterface.OnClickListener() {
                        @Override public void onClick(android.content.DialogInterface d, int which) {
                            String pin = et.getText() == null ? "" : et.getText().toString().trim();
                            if (pin.isEmpty()) {
                                toast("PIN 不能为空");
                                return;
                            }
                            startSend(uris, peer, pin);
                        }
                    })
                    .show();
        } catch (Throwable t) {
            Logs.once("DropLibraryActivity.java:pinDlg", t);
        }
    }
}