package __PKG__;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;

import org.json.JSONObject;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * app-engine: shared base for every WebView app.
 * - Protected WebView: local page only, no file/content access, web links open in the browser.
 * - Edge-to-edge for targetSdk 35+ (system bars and keyboard become padding).
 * - Back key for targetSdk 36 (OnBackInvokedCallback) and older Android (onBackPressed).
 * - Self-update through Updater (GitHub build only; the Google Play build has it switched off).
 * - Bridge "Android": appVersion, appInfo, checkUpdate, installUpdate, openUrl + the app's own methods.
 * The app's MainActivity only adds what is special for it (camera, files, microphone...).
 */
public abstract class EngineActivity extends Activity {
    protected static final String ASSET = "file:///android_asset/";

    protected WebView web;
    protected FrameLayout root;
    protected final Handler ui = new Handler(Looper.getMainLooper());
    protected final ExecutorService pool = Executors.newFixedThreadPool(3);
    protected Updater updater;
    protected volatile boolean pageReady;
    private OnBackInvokedCallback backCallback;

    /** The app's JavaScript bridge. Make it extend {@link EngineBridge}. */
    protected abstract EngineBridge createBridge();

    /** Optional extra WebView settings for the app. */
    protected void configureWebView(WebSettings s) { }

    /** Called once the page has loaded. */
    protected void onPageReady() { }

    protected boolean updatesEnabled() { return getResources().getBoolean(R.bool.updates_enabled); }

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        int bar = getColor(R.color.bar_color);
        setupWindow(bar);

        web = new WebView(this);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        // Protection: the page is local only. No file/content access, no navigation to other pages.
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setGeolocationEnabled(false);
        s.setSaveFormData(false);
        configureWebView(s);
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                Uri u = r.getUrl();
                if (u.toString().startsWith(ASSET)) return false;
                openExternal(u.toString());
                return true;
            }

            @Override
            public void onPageFinished(WebView v, String url) {
                if (pageReady) return;
                pageReady = true;
                onPageReady();
            }
        });
        web.setWebChromeClient(new WebChromeClient());
        updater = new Updater(this, getString(R.string.apk_name), this::js, pool);
        web.addJavascriptInterface(createBridge(), "Android");

        root = new FrameLayout(this);
        root.setBackgroundColor(bar);
        root.addView(web, new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);
        applyInsets();
        setupBack();
        web.loadUrl(ASSET + "index.html");
    }

    /* ---------- window: edge-to-edge ---------- */
    @SuppressWarnings("deprecation")
    private void setupWindow(int bar) {
        Window w = getWindow();
        if (Build.VERSION.SDK_INT >= 30) {
            w.setDecorFitsSystemWindows(false);
            w.setStatusBarColor(Color.TRANSPARENT);
            w.setNavigationBarColor(Color.TRANSPARENT);
        } else {
            w.setStatusBarColor(bar);
            w.setNavigationBarColor(bar);
        }
    }

    /** Android 11+: system bars, screen cutout and keyboard become padding, the bar color shows behind them. */
    private void applyInsets() {
        if (Build.VERSION.SDK_INT < 30) return;
        root.setOnApplyWindowInsetsListener((v, in) -> {
            android.graphics.Insets b = in.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            android.graphics.Insets k = in.getInsets(WindowInsets.Type.ime());
            v.setPadding(b.left, b.top, b.right, Math.max(b.bottom, k.bottom));
            return WindowInsets.CONSUMED;
        });
        WindowInsetsController c = getWindow().getInsetsController();
        if (c != null) c.setSystemBarsAppearance(0,
                WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS);
        root.requestApplyInsets();
    }

    /* ---------- back key ---------- */
    private void setupBack() {
        if (Build.VERSION.SDK_INT >= 33) {
            backCallback = this::onBackKey;
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, backCallback);
        }
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() { onBackKey(); }

    /** The page decides first: Engine (About screen), then the app's handleBack(). Otherwise close. */
    protected void onBackKey() {
        if (web == null) { finish(); return; }
        web.evaluateJavascript("(window.Engine&&Engine.back())||(window.handleBack?!!handleBack():false)", v -> {
            if (!"true".equals(v)) finish();
        });
    }

    /* ---------- lifecycle ---------- */
    @Override
    protected void onResume() {
        super.onResume();
        if (pageReady) js("window.Engine&&Engine.resume();window.onResumeApp&&onResumeApp()");
        updater.onResume();
    }

    @Override
    protected void onPause() {
        updater.onPause();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        if (Build.VERSION.SDK_INT >= 33 && backCallback != null) {
            getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(backCallback);
        }
        pool.shutdown();
        super.onDestroy();
    }

    /* ---------- helpers ---------- */
    protected void js(final String code) {
        ui.post(() -> { if (web != null) web.evaluateJavascript(code, null); });
    }

    protected static String q(String s) { return JSONObject.quote(s == null ? "" : s); }

    /** Opens https links (and mailto) outside the app. Everything else is ignored. */
    protected void openExternal(String url) {
        if (url == null) return;
        String l = url.toLowerCase();
        if (!l.startsWith("https://") && !l.startsWith("mailto:")) return;
        ui.post(() -> {
            try {
                Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
                i.addCategory(Intent.CATEGORY_BROWSABLE);
                startActivity(i);
            } catch (Exception e) {
                js("window.Engine&&Engine.toast(" + q("No browser found") + ")");
            }
        });
    }

    /** Methods every app has. The app's Bridge extends this class and adds its own @JavascriptInterface methods. */
    public class EngineBridge {
        @JavascriptInterface
        public String appVersion() { return String.valueOf(updater.myVersion()); }

        @JavascriptInterface
        public void checkUpdate(final boolean manual) { if (updatesEnabled()) updater.check(manual); }

        @JavascriptInterface
        public void installUpdate(final String n) { if (updatesEnabled()) updater.install(n); }

        @JavascriptInterface
        public void openUrl(final String url) { openExternal(url); }

        @JavascriptInterface
        public String appInfo() {
            JSONObject o = new JSONObject();
            try {
                o.put("build", updater.myVersion());
                o.put("version", getPackageManager().getPackageInfo(getPackageName(), 0).versionName);
                o.put("package", getPackageName());
                o.put("repo", updater.repo());
                o.put("updates", updatesEnabled());
                o.put("channel", getString(R.string.channel));
                o.put("android", Build.VERSION.SDK_INT);
            } catch (Exception ignored) { }
            return o.toString();
        }
    }
}
