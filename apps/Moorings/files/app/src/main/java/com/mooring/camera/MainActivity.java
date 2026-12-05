package com.mooring.camera;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ContentValues;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONObject;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Offline mooring-fitting camera.
 * The UI is assets/index.html. JS calls Android.takePhoto(code, fileName);
 * the phone camera writes the full-size photo straight to Pictures/Moorings/fileName,
 * then window.onPhotoResult(code, fileName, ok) is called back in the page.
 */
public class MainActivity extends EngineActivity {
    private static final int REQ_CAMERA = 1;
    private String queuedJs = null;
    private SharedPreferences prefs;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        prefs = getSharedPreferences("pending", MODE_PRIVATE);
        super.onCreate(savedInstanceState);
    }

    @Override
    protected EngineBridge createBridge() { return new Bridge(); }

    @Override
    protected void onPageReady() {
        if (queuedJs != null) {
            web.evaluateJavascript(queuedJs, null);
            queuedJs = null;
        }
    }

    class Bridge extends EngineBridge {
        @JavascriptInterface
        public void takePhoto(final String code, final String fileName) {
            runOnUiThread(() -> startCamera(code, fileName));
        }
    }

    private void startCamera(String code, String fileName) {
        ContentValues v = new ContentValues();
        v.put(MediaStore.Images.Media.DISPLAY_NAME, fileName);
        v.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
        v.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Moorings");
        Uri uri;
        try {
            uri = getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v);
        } catch (Exception e) {
            uri = null;
        }
        if (uri == null) {
            deliver(code, fileName, false);
            return;
        }
        // Remember what we are waiting for, in case Android closes the app while the camera is open
        prefs.edit().putString("uri", uri.toString()).putString("code", code)
                .putString("name", fileName).apply();

        Intent i = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
        i.putExtra(MediaStore.EXTRA_OUTPUT, uri);
        i.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivityForResult(i, REQ_CAMERA);
        } catch (ActivityNotFoundException e) {
            getContentResolver().delete(uri, null, null);
            prefs.edit().clear().apply();
            deliver(code, fileName, false);
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_CAMERA) return;
        String u = prefs.getString("uri", null);
        String code = prefs.getString("code", "");
        String name = prefs.getString("name", "");
        prefs.edit().clear().apply();
        if (u == null) return;
        Uri uri = Uri.parse(u);

        boolean ok = false;
        if (resultCode == RESULT_OK) {
            try (ParcelFileDescriptor fd = getContentResolver().openFileDescriptor(uri, "r")) {
                ok = fd != null && fd.getStatSize() > 0;
            } catch (Exception ignored) { }
        }
        if (!ok) {
            try { getContentResolver().delete(uri, null, null); } catch (Exception ignored) { }
        }
        deliver(code, name, ok);
    }

    private void deliver(String code, String fileName, boolean ok) {
        String js = "window.onPhotoResult && window.onPhotoResult("
                + JSONObject.quote(code) + "," + JSONObject.quote(fileName) + "," + ok + ")";
        if (pageReady) web.evaluateJavascript(js, null);
        else queuedJs = js;
    }
}
