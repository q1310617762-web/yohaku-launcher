package com.yohaku.launcher;

import android.util.Log;

import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Collections;
import java.util.Date;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 轻量日志：写 logcat 的同时保留最近 N 条在内存里。
 * 目的：把"静默失败"变成可回看的证据，又不至于为每个 catch 都加一套文件 IO。
 * 需要现场时用 {@link #dump()}（调试入口 / 反馈页可接）。
 */
public final class Logs {

    private static final String TAG = "Yohaku";
    private static final int MAX = 400;
    private static final ArrayDeque<String> RING = new ArrayDeque<>(MAX);
    private static final SimpleDateFormat TS =
            new SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US);
    /** 静默 catch 站点的首次异常只记录一次，避免预期异常反复触发时刷爆日志。 */
    private static final Set<String> ONCE_SITES =
            Collections.newSetFromMap(new ConcurrentHashMap<String, Boolean>());

    private Logs() {
    }

    public static void d(String tag, String msg) {
        Log.d(TAG, tag + ": " + msg);
        push("D/" + tag, msg);
    }

    public static void w(String tag, String msg) {
        Log.w(TAG, tag + ": " + msg);
        push("W/" + tag, msg);
    }

    public static void w(String tag, String msg, Throwable t) {
        Log.w(TAG, tag + ": " + msg, t);
        push("W/" + tag, msg + " · " + t);
    }

    public static void e(String tag, String msg, Throwable t) {
        Log.e(TAG, tag + ": " + msg, t);
        push("E/" + tag, msg + " · " + t);
    }

    /** 同一个 site 只告警一次：用于历史空 catch 的兜底观测，既不沉默也不刷屏。 */
    public static void once(String site, Throwable t) {
        String key = site == null ? "?" : site;
        if (ONCE_SITES.add(key)) w("Ignored", key, t);
    }

    private static synchronized void push(String level, String msg) {
        if (RING.size() >= MAX) RING.removeFirst();
        RING.addLast(TS.format(new Date()) + " " + level + " " + msg);
    }

    /** 最近日志（新的在后），用于反馈页/调试导出。 */
    public static synchronized String dump() {
        StringBuilder sb = new StringBuilder();
        for (String s : RING) sb.append(s).append('\n');
        return sb.toString();
    }

    public static synchronized void clear() {
        RING.clear();
    }
}