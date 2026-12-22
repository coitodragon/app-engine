package com.ship.liftgear;

import android.Manifest;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.ImageDecoder;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.util.Base64;
import android.util.Size;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends EngineActivity {
    static final int REQ_CAMERA = 1, REQ_PERM = 3, REQ_PICK = 4;
    static final String ROOT = "Pictures/LiftingGear/";
    static final String OUT_DIR = "Download/LiftingGear/";
    static final Uri EXT = MediaStore.Images.Media.EXTERNAL_CONTENT_URI;
    static final String DOCX = "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
    static final String PDF = "application/pdf";
    static final long MAX_PICK = 25L * 1024 * 1024;

    SharedPreferences prefs;
    volatile Uri lastFile;
    volatile String lastMime = DOCX;

    @Override
    protected EngineBridge createBridge() { return new Bridge(); }

    @Override
    protected void onCreate(Bundle saved) {
        prefs = getSharedPreferences("lg", MODE_PRIVATE);
        super.onCreate(saved);
        if (saved == null) cleanupPending();

        if (Build.VERSION.SDK_INT < 33 && checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.READ_EXTERNAL_STORAGE}, REQ_PERM);
        }
    }

    long fileSize(Uri u) {
        try (ParcelFileDescriptor pfd = getContentResolver().openFileDescriptor(u, "r")) {
            return pfd == null ? 0 : pfd.getStatSize();
        } catch (Exception e) {
            return 0;
        }
    }

    void deleteQuiet(Uri u) {
        try { getContentResolver().delete(u, null, null); } catch (Exception ignored) { }
    }

    /** App was closed while the camera was open: remove the empty file if nothing was saved. */
    void cleanupPending() {
        String p = prefs.getString("pending", null);
        if (p == null) return;
        Uri u = Uri.parse(p);
        if (fileSize(u) <= 0) deleteQuiet(u);
        prefs.edit().remove("pending").apply();
    }

    void startCapture(String area, String name) {
        Uri u = null;
        try {
            ContentValues v = new ContentValues();
            v.put(MediaStore.Images.Media.DISPLAY_NAME, name);
            v.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
            v.put(MediaStore.Images.Media.RELATIVE_PATH, ROOT + area + "/");
            v.put(MediaStore.Images.Media.DATE_TAKEN, System.currentTimeMillis());
            u = getContentResolver().insert(EXT, v);
            if (u == null) throw new IllegalStateException("insert failed");
            Intent i = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
            i.putExtra(MediaStore.EXTRA_OUTPUT, u);
            i.setClipData(ClipData.newRawUri("photo", u));
            i.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            prefs.edit().putString("pending", u.toString()).commit();
            startActivityForResult(i, REQ_CAMERA);
        } catch (ActivityNotFoundException e) {
            if (u != null) deleteQuiet(u);
            prefs.edit().remove("pending").apply();
            js("window.onPhotoResult&&onPhotoResult(false,'No camera app found')");
        } catch (Exception e) {
            if (u != null) deleteQuiet(u);
            prefs.edit().remove("pending").apply();
            js("window.onPhotoResult&&onPhotoResult(false,'Could not start camera')");
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_CAMERA) {
            String p = prefs.getString("pending", null);
            prefs.edit().remove("pending").apply();
            boolean ok = false;
            if (p != null) {
                Uri u = Uri.parse(p);
                ok = res == RESULT_OK && fileSize(u) > 0;
                if (!ok) deleteQuiet(u);
            }
            js("window.onPhotoResult&&onPhotoResult(" + ok + ")");
        } else if (req == REQ_PICK) {
            if (res != RESULT_OK || data == null || data.getData() == null) return;
            final Uri u = data.getData();
            pool.execute(() -> readPicked(u));
        }
    }

    /** Reads the chosen old form and hands it to the page as base64. Nothing is copied or kept. */
    void readPicked(Uri u) {
        String name = "form.docx";
        try (Cursor c = getContentResolver().query(u, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst() && c.getString(0) != null) name = c.getString(0);
        } catch (Exception ignored) { }
        try (InputStream in = getContentResolver().openInputStream(u)) {
            if (in == null) throw new Exception("Cannot open file");
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[65536];
            int r;
            while ((r = in.read(buf)) > 0) {
                bo.write(buf, 0, r);
                if (bo.size() > MAX_PICK) throw new Exception("File too large");
            }
            String b64 = Base64.encodeToString(bo.toByteArray(), Base64.NO_WRAP);
            js("window.onPicked&&onPicked(" + q(name) + "," + q(b64) + ")");
        } catch (Exception e) {
            js("window.onPicked&&onPicked(" + q("Could not read file: " + e.getMessage()) + ",'')");
        }
    }

    /** Saves the generated report to Download/LiftingGear/ and remembers it for Send / Open. */
    void saveReport(String b64, String fileName) {
        Uri out = null;
        try {
            byte[] data = Base64.decode(b64, Base64.DEFAULT);
            String safe = fileName.replaceAll("[\\\\/:*?\"<>|]", "_");
            ContentValues v = new ContentValues();
            v.put(MediaStore.MediaColumns.DISPLAY_NAME, safe);
            v.put(MediaStore.MediaColumns.MIME_TYPE, safe.toLowerCase().endsWith(".json") ? "application/json" : DOCX);
            v.put(MediaStore.MediaColumns.RELATIVE_PATH, OUT_DIR);
            out = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
            if (out == null) throw new Exception("Cannot create file");
            try (OutputStream os = getContentResolver().openOutputStream(out)) {
                if (os == null) throw new Exception("Cannot write file");
                os.write(data);
            }
            String shown = safe;
            try (Cursor c = getContentResolver().query(out, new String[]{MediaStore.MediaColumns.DISPLAY_NAME}, null, null, null)) {
                if (c != null && c.moveToFirst() && c.getString(0) != null) shown = c.getString(0);
            } catch (Exception ignored) { }
            if (!safe.toLowerCase().endsWith(".json")) { lastFile = out; lastMime = DOCX; }
            js("window.onSaved&&onSaved(true," + q(shown) + ")");
        } catch (Throwable e) {
            if (out != null) deleteQuiet(out);
            js("window.onSaved&&onSaved(false," + q(e.getMessage()) + ")");
        }
    }

    /** "x,y,w,h" as parts of the picture (0..1); null = the whole photo. */
    static float[] cropOf(String s) {
        if (s == null || s.isEmpty()) return null;
        try {
            String[] p = s.split(",");
            float x = Math.max(0f, Math.min(0.98f, Float.parseFloat(p[0]))), y = Math.max(0f, Math.min(0.98f, Float.parseFloat(p[1])));
            return new float[]{x, y, Math.max(0.02f, Math.min(1f - x, Float.parseFloat(p[2]))), Math.max(0.02f, Math.min(1f - y, Float.parseFloat(p[3])))};
        } catch (Exception e) {
            return null;
        }
    }

    /** The photo turned the right way up (EXIF) and cropped, at most max px, as JPEG. The file itself is not changed. Null if it cannot be read. */
    PhotoPdf.Img photoJpeg(String id, String crop, int max) {
        final float[] r = cropOf(crop);
        try {
            Uri u = ContentUris.withAppendedId(EXT, Long.parseLong(id));
            Bitmap b = ImageDecoder.decodeBitmap(ImageDecoder.createSource(getContentResolver(), u), (dec, info, so) -> {
                int w = info.getSize().getWidth(), h = info.getSize().getHeight(), m = Math.max(w, h);
                float part = r == null ? m : Math.max(w * r[2], h * r[3]), sc = Math.min(max / part, 3600f / m);
                if (sc < 1f) { dec.setTargetSize(Math.max(1, Math.round(w * sc)), Math.max(1, Math.round(h * sc))); }
                dec.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
            });
            if (r != null) {
                int bw = b.getWidth(), bh = b.getHeight(), x = Math.min(bw - 1, Math.round(r[0] * bw)), y = Math.min(bh - 1, Math.round(r[1] * bh));
                Bitmap c = Bitmap.createBitmap(b, x, y, Math.max(1, Math.min(bw - x, Math.round(r[2] * bw))), Math.max(1, Math.min(bh - y, Math.round(r[3] * bh))));
                if (c != b) b.recycle();
                b = c;
            }
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            b.compress(Bitmap.CompressFormat.JPEG, 80, bo);
            PhotoPdf.Img im = new PhotoPdf.Img(bo.toByteArray(), b.getWidth(), b.getHeight());
            b.recycle();
            return im;
        } catch (Throwable t) {
            return null;
        }
    }

    /** Photo sheets for the folder: every item of the spec on its own A4 page(s), saved to Download/LiftingGear/. */
    void savePhotoPdf(String spec, String fileName) {
        Uri out = null;
        try {
            JSONObject sp = new JSONObject(spec);
            JSONArray items = sp.getJSONArray("items");
            String safe = fileName.replaceAll("[\\\\/:*?\"<>|]", "_");
            ContentValues v = new ContentValues();
            v.put(MediaStore.MediaColumns.DISPLAY_NAME, safe);
            v.put(MediaStore.MediaColumns.MIME_TYPE, PDF);
            v.put(MediaStore.MediaColumns.RELATIVE_PATH, OUT_DIR);
            v.put(MediaStore.MediaColumns.IS_PENDING, 1);
            out = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
            if (out == null) throw new Exception("Cannot create file");
            int missing = 0;
            try (OutputStream os = getContentResolver().openOutputStream(out)) {
                if (os == null) throw new Exception("Cannot write file");
                PhotoPdf pdf = new PhotoPdf(new BufferedOutputStream(os, 65536));
                for (int i = 0; i < items.length(); i++) {
                    JSONObject it = items.getJSONObject(i);
                    JSONArray ra = it.getJSONArray("rows"), ids = it.getJSONArray("photos"), crops = it.getJSONArray("crops");
                    List<String[]> rows = new ArrayList<>();
                    for (int k = 0; k < ra.length(); k++) rows.add(new String[]{ra.getJSONArray(k).getString(0), ra.getJSONArray(k).getString(1)});
                    int parts = (ids.length() + PhotoPdf.PER_PAGE - 1) / PhotoPdf.PER_PAGE;
                    for (int p = 0; p < parts; p++) {
                        List<PhotoPdf.Img> imgs = new ArrayList<>();
                        for (int k = p * PhotoPdf.PER_PAGE; k < Math.min(ids.length(), (p + 1) * PhotoPdf.PER_PAGE); k++) {
                            PhotoPdf.Img im = photoJpeg(ids.getString(k), crops.getString(k), 1500);
                            if (im == null) missing++; else imgs.add(im);
                        }
                        if (imgs.isEmpty()) continue;
                        pdf.page(sp.getString("vessel"), sp.getString("form"), it.getString("tag"), it.getString("type"), rows, imgs,
                                sp.getString("foot") + (parts > 1 ? "   -   sheet " + (p + 1) + " of " + parts : ""));
                    }
                    js("window.onPdfProgress&&onPdfProgress(" + (i + 1) + "," + items.length() + ")");
                }
                if (pdf.pages.isEmpty()) throw new Exception("Photos cannot be read");
                pdf.close();
            }
            ContentValues done = new ContentValues();
            done.put(MediaStore.MediaColumns.IS_PENDING, 0);
            getContentResolver().update(out, done, null, null);
            String shown = safe;
            try (Cursor c = getContentResolver().query(out, new String[]{MediaStore.MediaColumns.DISPLAY_NAME}, null, null, null)) {
                if (c != null && c.moveToFirst() && c.getString(0) != null) shown = c.getString(0);
            } catch (Exception ignored) { }
            lastFile = out; lastMime = PDF;
            js("window.onSaved&&onSaved(true," + q(shown) + "," + missing + ")");
        } catch (Throwable e) {
            if (out != null) deleteQuiet(out);
            js("window.onSaved&&onSaved(false," + q(e.getMessage()) + ")");
        }
    }

    class Bridge extends EngineBridge {
        @JavascriptInterface
        public void photoPdf(final String spec, final String fileName) { pool.execute(() -> savePhotoPdf(spec, fileName)); }

        @JavascriptInterface
        public void saveFile(final String b64, final String fileName) { pool.execute(() -> saveReport(b64, fileName)); }

        @JavascriptInterface
        public void shareFile() {
            ui.post(() -> {
                if (lastFile == null) return;
                try {
                    Intent i = new Intent(Intent.ACTION_SEND);
                    i.setType(lastMime);
                    i.putExtra(Intent.EXTRA_STREAM, lastFile);
                    i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    startActivity(Intent.createChooser(i, "Send report"));
                } catch (Exception e) { js("toast('No app to send the file')"); }
            });
        }

        @JavascriptInterface
        public void openFile() {
            ui.post(() -> {
                if (lastFile == null) return;
                try {
                    Intent i = new Intent(Intent.ACTION_VIEW);
                    i.setDataAndType(lastFile, lastMime);
                    i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    startActivity(i);
                } catch (Exception e) { js("toast('No app to open this file – use Send')"); }
            });
        }

        @JavascriptInterface
        public void pickFile() {
            ui.post(() -> {
                try {
                    Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                    i.addCategory(Intent.CATEGORY_OPENABLE);
                    i.setType("*/*");
                    i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{DOCX, "application/octet-stream", "application/zip", "application/json", "text/plain"});
                    startActivityForResult(i, REQ_PICK);
                } catch (Exception e) { js("toast('No file picker on this phone')"); }
            });
        }

        @JavascriptInterface
        public void copyText(final String t) {
            ui.post(() -> {
                try {
                    ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                    cm.setPrimaryClip(ClipData.newPlainText("Summary", t));
                } catch (Exception ignored) { }
            });
        }

        @JavascriptInterface
        public String listPhotos() {
            JSONArray arr = new JSONArray();
            String[] proj = {MediaStore.Images.Media._ID, MediaStore.Images.Media.DISPLAY_NAME, MediaStore.Images.Media.RELATIVE_PATH};
            try (Cursor c = getContentResolver().query(EXT, proj,
                    MediaStore.Images.Media.RELATIVE_PATH + " LIKE ?", new String[]{ROOT + "%"}, null)) {
                while (c != null && c.moveToNext()) {
                    JSONObject o = new JSONObject();
                    o.put("id", String.valueOf(c.getLong(0)));
                    o.put("name", c.getString(1));
                    arr.put(o);
                }
            } catch (Exception ignored) { }
            return arr.toString();
        }

        @JavascriptInterface
        public void thumb(final String id) {
            pool.execute(() -> {
                String data = "";
                try {
                    Uri u = ContentUris.withAppendedId(EXT, Long.parseLong(id));
                    Bitmap b = getContentResolver().loadThumbnail(u, new Size(300, 300), null);
                    ByteArrayOutputStream bo = new ByteArrayOutputStream();
                    b.compress(Bitmap.CompressFormat.JPEG, 75, bo);
                    data = "data:image/jpeg;base64," + Base64.encodeToString(bo.toByteArray(), Base64.NO_WRAP);
                } catch (Exception ignored) { }
                js("window.onThumb&&onThumb('" + id.replaceAll("[^0-9]", "") + "','" + data + "')");
            });
        }

        /** Cropped preview for the lists. */
        @JavascriptInterface
        public void thumbCrop(final String id, final String crop) {
            pool.execute(() -> sendPhoto("onThumb", id, crop, 400));
        }

        /** The whole photo for the crop screen. */
        @JavascriptInterface
        public void photoLarge(final String id) {
            pool.execute(() -> sendPhoto("onLarge", id, "", 1200));
        }

        void sendPhoto(String fn, String id, String crop, int max) {
            PhotoPdf.Img im = photoJpeg(id, crop, max);
            js("window." + fn + "&&" + fn + "('" + id.replaceAll("[^0-9]", "") + "','" + (im == null ? "" : "data:image/jpeg;base64," + Base64.encodeToString(im.jpg, Base64.NO_WRAP)) + "')");
        }

        @JavascriptInterface
        public void takePhoto(final String area, final String fileName) {
            final String a = area.replaceAll("[^A-Za-z0-9 _-]", "_");
            final String f = fileName.replaceAll("[^A-Za-z0-9._-]", "_");
            ui.post(() -> startCapture(a, f));
        }

        @JavascriptInterface
        public void openPhoto(final String id) {
            ui.post(() -> {
                try {
                    Intent i = new Intent(Intent.ACTION_VIEW);
                    i.setDataAndType(ContentUris.withAppendedId(EXT, Long.parseLong(id)), "image/*");
                    i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    startActivity(i);
                } catch (Exception e) { js("toast('No gallery app found')"); }
            });
        }
    }
}
