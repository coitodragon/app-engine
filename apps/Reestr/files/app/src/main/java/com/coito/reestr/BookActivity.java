package com.coito.reestr;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;

/**
 * The user's own reader "Мои книги" (assets/books, copied from the Bookies repository by books-sync.py).
 * The page lives at a private https address that is answered only from the app's assets, so the library
 * (IndexedDB) and places in books are kept. It can read one file: the book that was tapped. No network.
 */
public class BookActivity extends Activity {
    /** File path, or a document of the user's folder in the intent data; without both the library opens. */
    static final String PATH = "path", NAME = "name";
    /** The host Google reserves for pages served from inside an app; requests never leave the phone. */
    private static final String HOST = "appassets.androidplatform.net", BASE = "https://" + HOST + "/books/";
    private static final String CSP = "default-src 'none'; script-src 'self' 'wasm-unsafe-eval'; worker-src 'self' blob:; "
            + "style-src 'self' 'unsafe-inline' blob:; img-src 'self' data: blob:; font-src 'self' data: blob:; connect-src 'self' data: blob:; media-src data: blob:";

    private WebView web;
    private FrameLayout root;
    private OnBackInvokedCallback back;
    private boolean full;

    @Override
    @SuppressWarnings("deprecation")
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        Window w = getWindow();
        if (Build.VERSION.SDK_INT >= 30) {
            w.setDecorFitsSystemWindows(false);
            w.setStatusBarColor(Color.TRANSPARENT);
            w.setNavigationBarColor(Color.TRANSPARENT);
        }
        web = new WebView(this);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setGeolocationEnabled(false);
        s.setSaveFormData(false);
        s.setTextZoom(100);
        web.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) { return answer(r.getUrl()); }

            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                String u = r.getUrl().toString();
                if (u.startsWith(BASE)) return false;
                if (u.startsWith("https://") || u.startsWith("http://")) {
                    try { startActivity(new Intent(Intent.ACTION_VIEW, r.getUrl())); } catch (Exception ignored) { }
                }
                return true;
            }
        });
        web.addJavascriptInterface(new Bridge(), "Book");
        root = new FrameLayout(this);
        root.setBackgroundColor(0xFFFBFAF7);
        root.addView(web, new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);
        if (Build.VERSION.SDK_INT >= 30) {
            root.setOnApplyWindowInsetsListener((v, in) -> {
                android.graphics.Insets b = in.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                android.graphics.Insets k = in.getInsets(WindowInsets.Type.ime());
                v.setPadding(b.left, b.top, b.right, Math.max(b.bottom, k.bottom));
                return WindowInsets.CONSUMED;
            });
            root.requestApplyInsets();
        }
        if (Build.VERSION.SDK_INT >= 33) {
            back = this::onBackKey;
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, back);
        }
        String name = getIntent().getStringExtra(NAME);
        web.loadUrl(BASE + "index.html" + (name == null ? "" : "?name=" + Uri.encode(name)));
    }

    /** Only the reader's own files and the one chosen book; everything else is refused. */
    private WebResourceResponse answer(Uri u) {
        Map<String, String> h = new HashMap<>();
        try {
            String p = u.getPath();
            if (HOST.equals(u.getHost()) && p != null && p.startsWith("/books/") && !p.contains("..")) {
                h.put("Cache-Control", "no-store");
                if (p.equals("/books/open-book")) {
                    return new WebResourceResponse("application/octet-stream", null, 200, "OK", h, book());
                }
                if (p.endsWith(".html")) h.put("Content-Security-Policy", CSP);
                return new WebResourceResponse(type(p), p.endsWith(".html") ? "utf-8" : null, 200, "OK", h, getAssets().open(p.substring(1)));
            }
        } catch (Exception ignored) { }
        return new WebResourceResponse("text/plain", "utf-8", 404, "Not found", h, new ByteArrayInputStream(new byte[0]));
    }

    private InputStream book() throws Exception {
        String path = getIntent().getStringExtra(PATH);
        return path != null ? new FileInputStream(new File(path)) : getContentResolver().openInputStream(getIntent().getData());
    }

    private static String type(String p) {
        if (p.endsWith(".html")) return "text/html";
        if (p.endsWith(".js") || p.endsWith(".mjs")) return "text/javascript";
        if (p.endsWith(".css")) return "text/css";
        if (p.endsWith(".wasm")) return "application/wasm";
        if (p.endsWith(".png")) return "image/png";
        if (p.endsWith(".ttf")) return "font/ttf";
        return "application/octet-stream";
    }

    /* ---------- back key ---------- */
    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() { onBackKey(); }

    /** The page closes its panel or saves the place in the book first. */
    private void onBackKey() {
        web.evaluateJavascript("window.__back?__back():false", v -> { if (!"true".equals(v)) finish(); });
    }

    @Override
    protected void onDestroy() {
        if (Build.VERSION.SDK_INT >= 33 && back != null) getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(back);
        root.removeView(web);
        web.destroy();
        super.onDestroy();
    }

    /** Nothing here gives the page access to files. */
    private class Bridge {
        @JavascriptInterface
        public void close() { runOnUiThread(BookActivity.this::finish); }

        @JavascriptInterface
        public void awake(boolean on) {
            runOnUiThread(() -> {
                if (on) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            });
        }

        @JavascriptInterface
        public void fullscreen() {
            runOnUiThread(() -> {
                WindowInsetsController c = Build.VERSION.SDK_INT >= 30 ? getWindow().getInsetsController() : null;
                if (c == null) return;
                full = !full;
                c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                if (full) c.hide(WindowInsets.Type.systemBars()); else c.show(WindowInsets.Type.systemBars());
            });
        }

        @JavascriptInterface
        @SuppressWarnings("deprecation")
        public void theme(String color, boolean dark) {
            runOnUiThread(() -> {
                int c;
                try { c = Color.parseColor(color); } catch (Exception e) { return; }
                root.setBackgroundColor(c);
                web.setBackgroundColor(c);
                if (Build.VERSION.SDK_INT < 30) return; // older Android keeps its dark bars
                WindowInsetsController k = getWindow().getInsetsController();
                int light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                if (k != null) k.setSystemBarsAppearance(dark ? 0 : light, light);
            });
        }
    }
}
