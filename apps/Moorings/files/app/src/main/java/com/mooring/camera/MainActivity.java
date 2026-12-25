package com.mooring.camera;

import android.app.Activity;
import android.app.RecoverableSecurityException;
import android.content.ActivityNotFoundException;
import android.content.IntentSender;
import android.content.ContentValues;
import android.content.Intent;
import android.content.ContentUris;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.ImageDecoder;
import android.graphics.Matrix;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;
import android.util.Base64;
import android.util.Size;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.util.Collections;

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
    private static final int REQ_DELETE = 2;
    /** Each photo is shrunk to about 200 KB; all of them go to one folder, Pictures/Moorings. */
    static final int TARGET = 200 * 1024;
    static final String FOLDER = "Moorings";
    static final Uri EXT = MediaStore.Images.Media.EXTERNAL_CONTENT_URI;
    private String queuedJs = null;
    private SharedPreferences prefs;
    /** Photo waiting for the user to allow deletion in Android's own dialog. */
    private String delId = null;
    private Uri delUri = null;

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

        /** Deletes one of our photos (only inside Pictures/Moorings…). Answer: window.onPhotoDeleted(id, ok, how). */
        @JavascriptInterface
        public void deletePhoto(final String id, final String uri, final String name, final String folder) {
            pool.execute(() -> removePhoto(id, uri, name, folder));
        }

        /** Review screen: OK. Applies the crop (if any), shrinks to ~200 KB, then window.onPhotoResult(...). */
        @JavascriptInterface
        public void acceptPhoto(final String code, final String name, final String folder, final String uri,
                                final int rot, final double x, final double y, final double w, final double h) {
            pool.execute(() -> {
                Uri u = ours(uri);
                if (u == null) { runOnUiThread(() -> deliver(code, name, false, folder)); return; }
                boolean edit = rot % 360 != 0 || (w > 0 && h > 0 && (x > 0.001 || y > 0.001 || w < 0.999 || h < 0.999));
                if (!edit || !editInPlace(u, rot, x, y, w > 0 ? w : 1, h > 0 ? h : 1)) shrinkInPlace(u);
                final String real = displayName(u, name);
                runOnUiThread(() -> deliver(code, real, true, folder, uri));
            });
        }

        /** Review screen: Retake. Deletes the photo just taken. */
        @JavascriptInterface
        public void discardPhoto(final String uri) {
            pool.execute(() -> {
                Uri u = ours(uri);
                if (u != null) try { getContentResolver().delete(u, null, null); } catch (Exception ignored) { }
                js("window.onPhotoDiscarded&&window.onPhotoDiscarded(" + q(uri) + ")");
            });
        }

        /** Small preview as a data: URL, or "" if the photo is gone. */
        @JavascriptInterface
        public String photoThumb(final String uri) {
            Uri u = ours(uri);
            if (u == null) return "";
            try {
                Bitmap b = getContentResolver().loadThumbnail(u, new Size(160, 160), null);
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                b.compress(Bitmap.CompressFormat.JPEG, 70, bo);
                b.recycle();
                return "data:image/jpeg;base64," + Base64.encodeToString(bo.toByteArray(), Base64.NO_WRAP);
            } catch (Throwable e) { return ""; }
        }

        /** Opens the photo full size in the phone's photo viewer. */
        @JavascriptInterface
        public void openPhoto(final String uri) {
            final Uri u = ours(uri);
            if (u == null) { js("window.toast&&toast('Photo not found on the phone')"); return; }
            runOnUiThread(() -> {
                try {
                    Intent i = new Intent(Intent.ACTION_VIEW);
                    i.setDataAndType(u, "image/jpeg");
                    i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    startActivity(i);
                } catch (Exception e) { js("window.toast&&toast('No photo viewer found')"); }
            });
        }
    }

    /** The uri only if it is a photo in Pictures/Moorings… (the app never touches other pictures). */
    Uri ours(String uri) {
        if (uri == null || !uri.startsWith("content://media/")) return null;
        Uri u = Uri.parse(uri);
        try (Cursor c = getContentResolver().query(u, new String[]{MediaStore.Images.Media.RELATIVE_PATH}, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                String rel = c.getString(0);
                if (rel != null && rel.startsWith(Environment.DIRECTORY_PICTURES + "/Moorings")) return u;
            }
        } catch (Exception ignored) { }
        return null;
    }

    /** Entries from older versions have no uri: newest photo with that name in Pictures/Moorings…. */
    Uri findByName(String name, String folder) {
        if (name == null || name.isEmpty()) return null;
        String rel = Environment.DIRECTORY_PICTURES + "/" + (folder == null || folder.isEmpty() ? "Moorings%" : folder + "/");
        try (Cursor c = getContentResolver().query(EXT, new String[]{MediaStore.Images.Media._ID},
                MediaStore.Images.Media.DISPLAY_NAME + "=? AND " + MediaStore.Images.Media.RELATIVE_PATH + " LIKE ?",
                new String[]{name, rel}, MediaStore.Images.Media.DATE_ADDED + " DESC")) {
            if (c != null && c.moveToFirst()) return ContentUris.withAppendedId(EXT, c.getLong(0));
        } catch (Exception ignored) { }
        return null;
    }

    String displayName(Uri u, String fallback) {
        try (Cursor c = getContentResolver().query(u, new String[]{MediaStore.Images.Media.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst() && c.getString(0) != null) return c.getString(0);
        } catch (Exception ignored) { }
        return fallback;
    }

    private void removePhoto(String id, String uri, String name, String folder) {
        Uri u = ours(uri);
        if (u == null) u = findByName(name, folder);
        if (u == null) { deleted(id, true, "missing"); return; }   // already gone (e.g. deleted in Gallery)
        try {
            int n = getContentResolver().delete(u, null, null);
            deleted(id, n > 0, n > 0 ? "deleted" : "failed");
        } catch (SecurityException e) {
            // Photo made by an earlier install of the app: Android asks the user to allow deleting it
            try {
                IntentSender is;
                if (Build.VERSION.SDK_INT >= 30) {
                    is = MediaStore.createDeleteRequest(getContentResolver(), Collections.singletonList(u)).getIntentSender();
                } else if (e instanceof RecoverableSecurityException) {
                    is = ((RecoverableSecurityException) e).getUserAction().getActionIntent().getIntentSender();
                } else { deleted(id, false, "failed"); return; }
                final IntentSender sender = is;
                final Uri target = u;
                runOnUiThread(() -> {
                    delId = id; delUri = target;
                    try { startIntentSenderForResult(sender, REQ_DELETE, null, 0, 0, 0); }
                    catch (Exception ex) { delId = null; delUri = null; deleted(id, false, "failed"); }
                });
            } catch (Exception ex) { deleted(id, false, "failed"); }
        } catch (Exception e) { deleted(id, false, "failed"); }
    }

    private void deleted(String id, boolean ok, String how) {
        js("window.onPhotoDeleted&&window.onPhotoDeleted(" + q(id) + "," + ok + "," + q(how) + ")");
    }

    private void startCamera(String code, String fileName) {
        ContentValues v = new ContentValues();
        v.put(MediaStore.Images.Media.DISPLAY_NAME, fileName);
        v.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
        String folder = FOLDER;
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

    long fileSize(Uri u) {
        try (ParcelFileDescriptor fd = getContentResolver().openFileDescriptor(u, "r")) {
            return fd == null ? 0 : fd.getStatSize();
        } catch (Exception e) { return 0; }
    }

    /** Rewrites the photo as a JPEG of about 200 KB (EXIF rotation applied). Keeps the original if anything fails. */
    void shrinkInPlace(Uri u) {
        try {
            if (fileSize(u) <= TARGET) return;
            write(u, fit(decode(u, 1600)));
        } catch (Throwable ignored) { }
    }

    /** Decodes with EXIF rotation applied, longest side at most maxSide. */
    Bitmap decode(Uri u, int maxSide) throws java.io.IOException {
        return ImageDecoder.decodeBitmap(ImageDecoder.createSource(getContentResolver(), u), (dec, info, so) -> {
            int w = info.getSize().getWidth(), h = info.getSize().getHeight(), m = Math.max(w, h);
            if (m > maxSide) { float sc = (float) maxSide / m; dec.setTargetSize(Math.max(1, Math.round(w * sc)), Math.max(1, Math.round(h * sc))); }
            dec.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
        });
    }

    /** JPEG of at most ~200 KB: lowers quality, then size. Recycles b. */
    static ByteArrayOutputStream fit(Bitmap b) {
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
        return bo;
    }

    void write(Uri u, ByteArrayOutputStream bo) throws java.io.IOException {
        if (bo.size() == 0) return;
        try (OutputStream os = getContentResolver().openOutputStream(u, "wt")) {
            if (os != null) bo.writeTo(os);
        }
    }

    /**
     * Crop chosen on the review screen, applied to the full camera photo.
     * rot = 0/90/180/270 clockwise; x, y, w, h = crop box as parts (0..1) of the rotated picture.
     */
    boolean editInPlace(Uri u, int rot, double x, double y, double w, double h) {
        try {
            Bitmap b = decode(u, 3200);
            rot = ((rot % 360) + 360) % 360;
            if (rot != 0) {
                Matrix m = new Matrix();
                m.postRotate(rot);
                Bitmap r = Bitmap.createBitmap(b, 0, 0, b.getWidth(), b.getHeight(), m, true);
                if (r != b) b.recycle();
                b = r;
            }
            int W = b.getWidth(), H = b.getHeight();
            int cx = (int) Math.max(0, Math.min(W - 1, Math.round(x * W)));
            int cy = (int) Math.max(0, Math.min(H - 1, Math.round(y * H)));
            int cw = (int) Math.max(1, Math.min(W - cx, Math.round(w * W)));
            int ch = (int) Math.max(1, Math.min(H - cy, Math.round(h * H)));
            if (cx != 0 || cy != 0 || cw != W || ch != H) {
                Bitmap c = Bitmap.createBitmap(b, cx, cy, cw, ch);
                if (c != b) b.recycle();
                b = c;
            }
            int mx = Math.max(b.getWidth(), b.getHeight());
            if (mx > 1600) {
                float sc = 1600f / mx;
                Bitmap s2 = Bitmap.createScaledBitmap(b, Math.max(1, Math.round(b.getWidth() * sc)), Math.max(1, Math.round(b.getHeight() * sc)), true);
                if (s2 != b) b.recycle();
                b = s2;
            }
            write(u, fit(b));
            return true;
        } catch (Throwable e) { return false; }
    }

    /** Picture for the review screen (photo file is not changed). */
    String preview(Uri u) {
        try {
            Bitmap b = decode(u, 1400);
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            b.compress(Bitmap.CompressFormat.JPEG, 82, bo);
            b.recycle();
            return "data:image/jpeg;base64," + Base64.encodeToString(bo.toByteArray(), Base64.NO_WRAP);
        } catch (Throwable e) { return ""; }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_DELETE) {
            final String id = delId; final Uri u = delUri;
            delId = null; delUri = null;
            if (id == null) return;
            if (resultCode != RESULT_OK) { deleted(id, false, "cancelled"); return; }
            if (Build.VERSION.SDK_INT >= 30) { deleted(id, true, "deleted"); return; }
            pool.execute(() -> {   // Android 10: permission given, now delete
                try { deleted(id, getContentResolver().delete(u, null, null) > 0, "deleted"); }
                catch (Exception e) { deleted(id, false, "failed"); }
            });
            return;
        }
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
        // Review screen first (OK / Retake / Crop); the photo is shrunk only after OK
        pool.execute(() -> {
            final String real = displayName(uri, name);   // Android may add " (1)" if the name was taken
            final String pic = preview(uri);
            if (pic.isEmpty()) {   // cannot show it: save as before
                shrinkInPlace(uri);
                runOnUiThread(() -> deliver(code, real, true, folder, uri.toString()));
                return;
            }
            final String js = "window.onPhotoReview ? window.onPhotoReview(" + q(code) + "," + q(real) + "," + q(folder) + ","
                    + q(uri.toString()) + "," + q(pic) + ") : window.onPhotoResult(" + q(code) + "," + q(real) + ",true,"
                    + q(folder) + "," + q(uri.toString()) + ")";
            runOnUiThread(() -> { if (pageReady) web.evaluateJavascript(js, null); else queuedJs = js; });
        });
    }

    private void deliver(String code, String fileName, boolean ok, String folder) { deliver(code, fileName, ok, folder, ""); }

    private void deliver(String code, String fileName, boolean ok, String folder, String uri) {
        String js = "window.onPhotoResult && window.onPhotoResult("
                + JSONObject.quote(code) + "," + JSONObject.quote(fileName) + "," + ok + "," + JSONObject.quote(folder)
                + "," + JSONObject.quote(uri) + ")";
        if (pageReady) web.evaluateJavascript(js, null);
        else queuedJs = js;
    }
}
