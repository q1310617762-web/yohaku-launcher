package com.yohaku.launcher;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.widget.Toast;

/**
 * 透明安装中转页：
 *   · 已有「安装未知应用」权限 → 直接调系统安装器（ACTION_VIEW + APK MIME + 读 URI 授权）；
 *   · 没有权限 → 跳系统授权页，用户开启返回后自动继续调起安装器；不开启则退出。
 */
public class ApkInstallActivity extends Activity {
    private Uri uri;
    private String name = "安装包";
    private boolean launched;
    private boolean pending;
    private boolean leftForSettings;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        try {
            if (getWindow() != null) {
                getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            }
        } catch (Throwable t) { Logs.once("ApkInstallActivity.java:bg", t); }
        Intent in = getIntent();
        uri = in == null ? null : in.getData();
        String n = in == null ? null : in.getStringExtra(ApkInstall.EXTRA_NAME);
        if (n != null && !n.trim().isEmpty()) name = n.trim();
        if (uri == null) {
            finish();
            return;
        }
        if (!ApkInstall.canInstall(this)) {
            pending = true;
            Toast.makeText(this, "请先允许余白安装应用，返回后继续安装", Toast.LENGTH_LONG).show();
            ApkInstall.openUnknownSourcesSettings(this);
            return;
        }
        launch();
    }

    @Override protected void onPause() {
        super.onPause();
        if (pending) leftForSettings = true;
    }

    @Override protected void onResume() {
        super.onResume();
        if (pending && leftForSettings && !launched) {
            if (ApkInstall.canInstall(this)) {
                launch();
            } else {
                pending = false;
                Toast.makeText(this, "未允许安装未知应用，已取消安装", Toast.LENGTH_SHORT).show();
                finish();
            }
        }
    }

    private void launch() {
        if (launched) return;
        launched = true;
        Intent i = new Intent(Intent.ACTION_VIEW);
        i.setDataAndType(uri, "application/vnd.android.package-archive");
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startActivity(i);
            Logs.d("YohakuApk", "system installer opened: " + name + " uri=" + uri);
        } catch (ActivityNotFoundException e) {
            Logs.w("YohakuApk", "no system installer: " + e);
            Toast.makeText(this, "没有找到系统安装程序", Toast.LENGTH_SHORT).show();
        } catch (Throwable t) {
            Logs.w("YohakuApk", "open installer fail: " + t);
            Toast.makeText(this, "打开安装器失败：" + t.getMessage(), Toast.LENGTH_SHORT).show();
        }
        finish();
    }
}