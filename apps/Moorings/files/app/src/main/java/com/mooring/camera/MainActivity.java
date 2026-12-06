package com.mooring.camera;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ContentValues;
import android.content.Intent;
import android.content.ContentUris;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.ImageDecoder;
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

import java.io.ByteArrayOutputStream;
import java.io.OutputStream;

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
    /** Each photo is shrunk to about 200 KB; one folder (VMA attachment) may hold up to 10 MB, then "Moorings part 2"… */
    static final int TARGET = 200 * 1024;
    static final long FOLDER_LIMIT = 10L * 1024 * 1024 - 220 * 1024;
    static final Uri EXT = MediaStore.Images.Media.EXTERNAL_CONTENT_URI;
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
        String folder = freeFolder();
        v.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/" + folder);
        Uri uri;
        try {
            uri = getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v);
        } catch (Exception e) {
            uri = null;
        }
        if (uri == null) {
            deliver(code, fileName, false, folder);
            return;
        }
        // Remember what we are waiting for, in case Android closes the app while the camera is open
        prefs.edit().putString("uri", uri.toString()).putString("code", code)
                .putString("name", fileName).putString("folder", folder).apply();

        Intent i = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
        i.putExtra(MediaStore.EXTRA_OUTPUT, uri);
        i.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivityForResult(i, REQ_CAMERA);
        } catch (ActivityNotFoundException e) {
            getContentResolver().delete(uri, null, null);
            prefs.edit().clear().apply();
            deliver(code, fileName, false, folder);
        }
    }

    /** First of "Moorings", "Moorings part 2", … that still has room for one more photo. */
    String freeFolder() {
        for (int k = 1; k < 100; k++) {
            String f = k == 1 ? "Moorings" : "Moorings part " + k;
            if (folderBytes(Environment.DIRECTORY_PICTURES + "/" + f + "/") <= FOLDER_LIMIT) return f;
        }
        return "Moorings";
    }

    long fileSize(Uri u) {
        try (ParcelFileDescriptor fd = getContentResolver().openFileDescriptor(u, "r")) {
            return fd == null ? 0 : fd.getStatSize();
        } catch (Exception e) { return 0; }
    }

    long folderBytes(String rel) {
        long sum = 0;
        try (Cursor c = getContentResolver().query(EXT, new String[]{MediaStore.Images.Media._ID},
                MediaStore.Images.Media.RELATIVE_PATH + "=?", new String[]{rel}, null)) {
            while (c != null && c.moveToNext()) sum += fileSize(ContentUris.withAppendedId(EXT, c.getLong(0)));
        } catch (Exception ignored) { }
        return sum;
    }

    /** Rewrites the photo as a JPEG of about 200 KB (EXIF rotation applied). Keeps the original if anything fails. */
    void shrinkInPlace(Uri u) {
        try {
            if (fileSize(u) <= TARGET) return;
            Bitmap b = ImageDecoder.decodeBitmap(ImageDecoder.createSource(getContentResolver(), u), (dec, info, so) -> {
                int w = info.getSize().getWidth(), h = info.getSize().getHeight(), m = Math.max(w, h);
                if (m > 1600) { float sc = 1600f / m; dec.setTargetSize(Math.max(1, Math.round(w * sc)), Math.max(1, Math.round(h * sc))); }
                dec.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
            });
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            int[] qs = {80, 70, 60, 50};
            boolean fits = false;
            for (int step = 0; step < 8 && !fits; step++) {
                for (int q : qs) {
                    bo.reset();
                    b.compress(Bitmap.CompressFormat.JPEG, q, bo);
                    if (bo.size() <= TARGET) { fits = true; break; }
                }
                if (fits || Math.max(b.getWidth(), b.getHeight()) < 500) break;
                Bitmap s2 = Bitmap.createScaledBitmap(b, Math.max(1, Math.round(b.getWidth() * 0.8f)), Math.max(1, Math.round(b.getHeight() * 0.8f)), true);
                if (s2 != b) b.recycle();
                b = s2;
            }
            b.recycle();
            if (bo.size() == 0) return;
            try (OutputStream os = getContentResolver().openOutputStream(u, "wt")) {
                if (os != null) bo.writeTo(os);
            }
        } catch (Throwable ignored) { }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_CAMERA) return;
        String u = prefs.getString("uri", null);
        String code = prefs.getString("code", "");
        String name = prefs.getString("name", "");
        String folder = prefs.getString("folder", "Moorings");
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
            deliver(code, name, false, folder);
            return;
        }
        pool.execute(() -> { shrinkInPlace(uri); runOnUiThread(() -> deliver(code, name, true, folder)); });
    }

    private void deliver(String code, String fileName, boolean ok, String folder) {
        String js = "window.onPhotoResult && window.onPhotoResult("
                + JSONObject.quote(code) + "," + JSONObject.quote(fileName) + "," + ok + "," + JSONObject.quote(folder) + ")";
        if (pageReady) web.evaluateJavascript(js, null);
        else queuedJs = js;
    }
}
