package com.yohaku.launcher;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Binder;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileNotFoundException;
import java.util.Arrays;
import java.util.Locale;

/**
 * 余白投送 · 拖放/粘贴中转用的只读文件提供者（不依赖 AndroidX FileProvider）。
 *
 * 背景：投送图片自动保存到 MediaStore.Downloads 后得到的 content://media/external/downloads/… 属于本应用，
 * 微信没有存储/照片权限时无法读取该 URI；即使收到拖放/粘贴也加载不出图片，预览可能空白、点发送也发不出去。
 * 这里把待发送图片在中转前复制到 cacheDir/paste_share/clip_<时间戳>.<ext>，用本应用的非导出 ContentProvider
 * 暴露 content://com.yohaku.launcher.dropfiles/clip_<时间戳>.<ext>，并由 DropFlash 提前对当前前台 App
 * 和常见聊天软件 grantUriPermission(FLAG_GRANT_READ_URI_PERMISSION)（系统拖放还会随 DRAG_FLAG_GLOBAL_URI_READ
 * 再授一次），这样对方无需任何存储权限也能读图。
 * 支持只读 openFile 以及 DISPLAY_NAME/SIZE 元数据 query（聊天软件图片加载器常先查这两个列）；
 * 路径严格限制在 cacheDir/paste_share 内，防目录穿越。
 */
public class DropFileProvider extends ContentProvider {
    public static final String AUTHORITY = "com.yohaku.launcher.dropfiles";
    public static final String DIR_NAME = "paste_share";
    private static final String TAG = "YohakuDropFile";

    @Override public boolean onCreate() { return true; }

    private static String callerLabel(android.content.Context ctx) {
        try {
            int uid = Binder.getCallingUid();
            String[] pkgs = ctx.getPackageManager().getPackagesForUid(uid);
            if (pkgs != null && pkgs.length > 0) return pkgs[0] + "/" + uid;
            return "uid" + uid;
        } catch (Throwable t) {
            return "unknown";
        }
    }

    private File resolve(Uri uri) throws FileNotFoundException {
        if (uri == null) throw new FileNotFoundException("null uri");
        String name = uri.getLastPathSegment();
        if (name == null || name.isEmpty() || name.startsWith(".") || name.indexOf('/') >= 0 || name.indexOf('\\') >= 0) {
            throw new FileNotFoundException("bad name");
        }
        File base = new File(getContext().getCacheDir(), DIR_NAME);
        File f = new File(base, name);
        try {
            String basePath = base.getCanonicalPath();
            String path = f.getCanonicalPath();
            if (!path.startsWith(basePath + File.separator)) throw new FileNotFoundException("outside base");
        } catch (FileNotFoundException e) {
            throw e;
        } catch (Exception e) {
            throw new FileNotFoundException("canonical fail");
        }
        if (!f.isFile()) throw new FileNotFoundException("missing " + name);
        return f;
    }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (mode != null && !mode.startsWith("r")) throw new FileNotFoundException("read only");
        File f = resolve(uri);
        try {
            ParcelFileDescriptor pfd = ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY);
            Logs.d(TAG, "openFile ok uri=" + uri + " size=" + f.length() + " caller=" + callerLabel(getContext()));
            DropDiag.log(getContext(), TAG, "openFile ok uri=" + uri + " size=" + f.length() + " caller=" + callerLabel(getContext()));
            return pfd;
        } catch (FileNotFoundException e) {
            Logs.w(TAG, "openFile fail uri=" + uri + " caller=" + callerLabel(getContext()) + ": " + e);
            DropDiag.log(getContext(), TAG, "openFile FAIL uri=" + uri + " caller=" + callerLabel(getContext()) + ": " + e);
            throw e;
        }
    }

    @Override public Cursor query(Uri uri, String[] projection, String selection,
                                  String[] selectionArgs, String sortOrder) {
        File f;
        try { f = resolve(uri); }
        catch (FileNotFoundException e) {
            Logs.w(TAG, "query miss uri=" + uri + " caller=" + callerLabel(getContext()));
            return null;
        }
        if (projection == null || projection.length == 0) {
            projection = new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
        }
        String[] cols = new String[projection.length];
        Object[] vals = new Object[projection.length];
        for (int i = 0; i < projection.length; i++) {
            String col = projection[i];
            cols[i] = col;
            if (OpenableColumns.DISPLAY_NAME.equals(col)) vals[i] = f.getName();
            else if (OpenableColumns.SIZE.equals(col)) vals[i] = f.length();
            else vals[i] = null;
        }
        MatrixCursor c = new MatrixCursor(cols, 1);
        c.addRow(vals);
        Logs.d(TAG, "query ok uri=" + uri + " proj=" + Arrays.toString(projection)
                + " caller=" + callerLabel(getContext()));
        DropDiag.log(getContext(), TAG, "query ok uri=" + uri + " proj=" + Arrays.toString(projection)
                + " caller=" + callerLabel(getContext()));
        return c;
    }

    @Override public String getType(Uri uri) {
        String n = uri == null ? "" : uri.getLastPathSegment();
        String low = n == null ? "" : n.toLowerCase(Locale.ROOT);
        if (low.endsWith(".png")) return "image/png";
        if (low.endsWith(".webp")) return "image/webp";
        if (low.endsWith(".gif")) return "image/gif";
        if (low.endsWith(".bmp")) return "image/bmp";
        if (low.endsWith(".heic")) return "image/heic";
        if (low.endsWith(".avif")) return "image/avif";
        return "image/jpeg";
    }

    @Override public Uri insert(Uri uri, ContentValues values) { return null; }

    @Override public int delete(Uri uri, String selection, String[] selectionArgs) { return 0; }

    @Override public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) { return 0; }
}