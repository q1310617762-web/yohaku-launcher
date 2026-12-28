package com.yohaku.launcher;

import android.app.Activity;
import android.os.Bundle;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.view.View;
import android.graphics.Color;

/** 预览用：在 WebView 里加载 assets/demo/system-tiles-demo.html（磁贴三尺寸 + 动效 demo）。 */
@SuppressWarnings("deprecation")
public class DemoActivity extends Activity {
    private WebView webView;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(Color.BLACK);

        webView = new WebView(this);
        webView.setBackgroundColor(Color.BLACK);
        WebSettings s = webView.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setLoadWithOverviewMode(true);   // 内容按屏幕宽度自适应居中
        s.setUseWideViewPort(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        webView.setWebViewClient(new WebViewClient() {
            @Override public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                view.post(() -> {
                    view.scrollTo(0, 0);
                    view.evaluateJavascript("window.scrollTo(0,0);document.body.scrollTop=0;document.documentElement.scrollTop=0;", null);
                });
            }
        });
        webView.loadUrl("file:///android_asset/demo/system-tiles-demo.html");
        setContentView(webView);
    }

    @Override protected void onPause() {
        super.onPause();
        if (webView != null) webView.onPause();      // demo 里的动画/媒体别在后台继续跑
    }

    @Override protected void onResume() {
        super.onResume();
        if (webView != null) webView.onResume();
    }

    @Override protected void onDestroy() {
        if (webView != null) {
            // WebView 不 destroy 会一直持有 Activity，并让 JS 定时器继续跑
            try { webView.loadUrl("about:blank"); } catch (Exception ignored) { Logs.once("DemoActivity.java:56", ignored); }
            try { webView.stopLoading(); } catch (Exception ignored) { Logs.once("DemoActivity.java:57", ignored); }
            try { webView.removeAllViews(); } catch (Exception ignored) { Logs.once("DemoActivity.java:58", ignored); }
            try { webView.destroy(); } catch (Exception ignored) { Logs.once("DemoActivity.java:59", ignored); }
            webView = null;
        }
        super.onDestroy();
    }

    @Override public void onBackPressed() {
        finish();
    }
}