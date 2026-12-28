package com.yohaku.launcher;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * 余白投送 · 拖放诊断日志：写入 app 外部私有目录 files/drop_diag.log。
 * 平板系统的 ZuiStandbyModeService 每秒刷几十条 logcat，普通 logcat 缓冲几秒就被冲掉，
 * 关键拖放链路改记到文件，便于 adb pull /sdcard/Android/data/com.yohaku.launcher/files/drop_diag.log 定位。
 */
final class DropDiag {
    private static final Object LOCK = new Object();

    static void log(Context ctx, String tag, String msg) {
        if (ctx == null) return;
        synchronized (LOCK) {
            FileOutputStream out = null;
            try {
                File dir = ctx.getExternalFilesDir(null);
                if (dir == null) return;
                if (!dir.exists()) dir.mkdirs();
                File f = new File(dir, "drop_diag.log");
                if (f.length() > 128 * 1024) f.delete();
                String line = new SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US).format(new Date())
                        + " " + tag + ": " + msg + "\n";
                out = new FileOutputStream(f, true);
                out.write(line.getBytes("UTF-8"));
            } catch (Throwable t) {
                Logs.once("DropDiag.java:log", t);
            } finally {
                if (out != null) try { out.close(); } catch (Exception e) { Logs.once("DropDiag.java:close", e); }
            }
        }
    }
}