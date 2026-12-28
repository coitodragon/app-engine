package com.ship.maintcam;

import android.Manifest;
import android.app.Activity;
import android.app.RecoverableSecurityException;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Intent;
import android.content.IntentSender;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.ImageDecoder;
import android.net.Uri;
import android.media.MediaScannerConnection;
import android.os.Build;
import android.os.Environment;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;
import android.provider.Settings;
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
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipFile;
import java.util.Enumeration;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FileInputStream;
import java.util.zip.ZipOutputStream;
import java.io.BufferedInputStream;
import java.util.HashSet;
import java.util.Set;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends EngineActivity {
    static final int REQ_CAMERA = 1, REQ_DELETE = 2, REQ_PERM = 3, REQ_PICK = 4, REQ_WRITE = 5, REQ_DELETE_MANY = 6, REQ_WRITE_EDIT = 7, REQ_BACKUP = 8, REQ_PDF = 9;
    String pdfArea = "";
    static final String ROOT = "Pictures/Maintenance/";
    static final Uri EXT = MediaStore.Images.Media.EXTERNAL_CONTENT_URI;

    SharedPreferences prefs;
    Uri pendingDelete;
    volatile String pendingRename;
    volatile String pendingEditId, pendingEditB64;
    volatile Uri lastReport;
    volatile String lastReportMime = DOCX;
    static final String DOCX = "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
    static final int MAXPX = 1100;
    /** Each photo is shrunk to about 200 KB; one job (VMA attachment) may hold up to 10 MB. */
    static final int TARGET = 200 * 1024;
    static final long JOB_LIMIT = 10L * 1024 * 1024;

    /** Decodes any picture (EXIF rotation applied) and returns a JPEG of at most TARGET bytes (or the smallest tried). */
    byte[] shrink(Uri src) throws Exception {
        Bitmap b = ImageDecoder.decodeBitmap(ImageDecoder.createSource(getContentResolver(), src), (dec, info, so) -> {
            int w = info.getSize().getWidth(), h = info.getSize().getHeight(), m = Math.max(w, h);
            if (m > 1600) { float sc = 1600f / m; dec.setTargetSize(Math.max(1, Math.round(w * sc)), Math.max(1, Math.round(h * sc))); }
            dec.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
        });
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        int[] qs = {80, 70, 60, 50};
        for (int step = 0; step < 8; step++) {
            for (int q : qs) {
                bo.reset();
                b.compress(Bitmap.CompressFormat.JPEG, q, bo);
                if (bo.size() <= TARGET) { b.recycle(); return bo.toByteArray(); }
            }
            if (Math.max(b.getWidth(), b.getHeight()) < 500) break;
            Bitmap s2 = Bitmap.createScaledBitmap(b, Math.max(1, Math.round(b.getWidth() * 0.8f)), Math.max(1, Math.round(b.getHeight() * 0.8f)), true);
            if (s2 != b) b.recycle();
            b = s2;
        }
        b.recycle();
        return bo.toByteArray();
    }

    /** Rewrites a photo this app owns as a ~200 KB JPEG. Keeps the original if anything fails. */
    void shrinkInPlace(Uri u) { shrinkOk(u); }

    /** Same, but says whether the picture could be read. A camera that is still writing the file gives false. */
    boolean shrinkOk(Uri u) {
        try {
            if (fileSize(u) <= TARGET) {   // small already: only check that it decodes completely
                Bitmap b = decodeSmall(u, 64);
                if (b == null) return false;
                b.recycle();
                return true;
            }
            byte[] jpg = shrink(u);   // throws on a half-written JPEG
            if (jpg.length < 100) return false;
            try (OutputStream os = getContentResolver().openOutputStream(u, "wt")) {
                if (os != null) os.write(jpg);
            }
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** Ids of photos being written right now: thumbnails wait for them (else a white half-written picture is shown). */
    final java.util.Set<String> writing = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** After the camera returns: some camera apps still write the file for a moment. Wait until it is complete, then shrink. */
    void finishCapture(Uri u) {
        String id = String.valueOf(ContentUris.parseId(u));
        writing.add(id);
        try {
            long until = System.currentTimeMillis() + 12000;
            while (System.currentTimeMillis() < until) {
                long a = fileSize(u);
                sleep(250);
                long b = fileSize(u);
                if (a <= 0 || a != b) continue;   // still growing
                sleep(250);
                if (fileSize(u) != b) continue;
                if (shrinkOk(u)) break;
                sleep(400);
            }
        } finally {
            writing.remove(id);
        }
        refreshThumb(u);
    }

    static void sleep(long ms) { try { Thread.sleep(ms); } catch (InterruptedException ignored) { } }

    /** Makes Android rebuild its own thumbnail of this photo. */
    void refreshThumb(Uri u) {
        try {
            ContentValues v = new ContentValues();
            v.put(MediaStore.Images.Media.IS_PENDING, 1);
            getContentResolver().update(u, v, null, null);
            v.put(MediaStore.Images.Media.IS_PENDING, 0);
            getContentResolver().update(u, v, null, null);
        } catch (Throwable ignored) { }
    }

    /** Decodes the photo itself (EXIF rotation applied) at most `max` px on the long side; null if it cannot be read. */
    Bitmap decodeSmall(Uri u, int max) {
        try {
            return ImageDecoder.decodeBitmap(ImageDecoder.createSource(getContentResolver(), u), (dec, info, so) -> {
                int w = info.getSize().getWidth(), h = info.getSize().getHeight(), m = Math.max(w, h);
                if (m > max) { float sc = (float) max / m; dec.setTargetSize(Math.max(1, Math.round(w * sc)), Math.max(1, Math.round(h * sc))); }
                dec.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
            });
        } catch (Throwable t) {
            return null;
        }
    }

    /** True when the picture is one flat colour (a white or grey thumbnail of a half-written file). */
    static boolean flat(Bitmap b) {
        int w = b.getWidth(), h = b.getHeight(), lo = 255, hi = 0;
        for (int y = 0; y < 8; y++) for (int x = 0; x < 8; x++) {
            int c = b.getPixel(Math.min(w - 1, (2 * x + 1) * w / 16), Math.min(h - 1, (2 * y + 1) * h / 16));
            int l = (((c >> 16) & 255) * 3 + ((c >> 8) & 255) * 6 + (c & 255)) / 10;
            lo = Math.min(lo, l); hi = Math.max(hi, l);
        }
        return hi - lo < 6;
    }

    /** Photos of one job in Pictures/Maintenance/<area>/ : name -> bytes. */
    long jobBytes(String area, String base, List<String> namesOut) {
        long sum = 0;
        String pre = base + " - ";
        try (Cursor c = getContentResolver().query(EXT, new String[]{MediaStore.Images.Media._ID, MediaStore.Images.Media.DISPLAY_NAME},
                MediaStore.Images.Media.RELATIVE_PATH + "=?", new String[]{ROOT + area + "/"}, null)) {
            while (c != null && c.moveToNext()) {
                String n = c.getString(1);
                if (n == null || !n.startsWith(pre)) continue;
                if (namesOut != null) namesOut.add(n);
                sum += fileSize(ContentUris.withAppendedId(EXT, c.getLong(0)));
            }
        } catch (Exception ignored) { }
        return sum;
    }

    /** "Job part 3" -> root "Job", part 3; "Job" -> part 1. */
    static String partRoot(String base) { return base.replaceFirst("\\s+part \\d+$", ""); }
    static int partNo(String base) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\s+part (\\d+)$").matcher(base);
        return m.find() ? Integer.parseInt(m.group(1)) : 1;
    }
    static String partBase(String root, int k) { return k <= 1 ? root : root + " part " + k; }

    @Override
    protected EngineBridge createBridge() { return new Bridge(); }

    @Override
    protected void onCreate(Bundle saved) {
        prefs = getSharedPreferences("mc", MODE_PRIVATE);
        super.onCreate(saved);
        if (saved == null) cleanupPending();

        String perm = Build.VERSION.SDK_INT >= 33 ? "android.permission.READ_MEDIA_IMAGES" : Manifest.permission.READ_EXTERNAL_STORAGE;
        if (checkSelfPermission(perm) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{perm}, REQ_PERM);
        }
        if (saved == null) handleIncoming(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        handleIncoming(intent);
    }

    /** A backup .zip opened or shared from WhatsApp, Telegram, Files… */
    void handleIncoming(Intent it) {
        if (it == null) return;
        String a = it.getAction();
        Uri u = null;
        try {
            if (Intent.ACTION_VIEW.equals(a)) u = it.getData();
            else if (Intent.ACTION_SEND.equals(a)) u = it.getParcelableExtra(Intent.EXTRA_STREAM);
        } catch (Exception ignored) { }
        if (u == null) return;
        setIntent(new Intent());
        receiveBackup(u);
    }

    static String jsq(String m) {
        return m == null ? "" : m.replace("\\", "\\\\").replace("'", "\\'").replace("\n", " ").replace("\r", " ");
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] p, int[] r) {
        js("window.onResumeApp&&onResumeApp()");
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
                if (res != RESULT_OK) deleteQuiet(u);
                else {
                    pool.execute(() -> {
                        for (int k = 0; k < 20 && fileSize(u) <= 0; k++) sleep(200);   // some camera apps return before they start writing
                        if (fileSize(u) <= 0) { deleteQuiet(u); js("window.onPhotoResult&&onPhotoResult(false,'Photo was not saved – try again')"); return; }
                        finishCapture(u);
                        js("window.onPhotoResult&&onPhotoResult(true,'','" + ContentUris.parseId(u) + "')");
                    });
                    return;
                }
            }
            js("window.onPhotoResult&&onPhotoResult(" + ok + ")");
        } else if (req == REQ_PICK) {
            final String area = prefs.getString("pickArea", null), names = prefs.getString("pickNames", null);
            prefs.edit().remove("pickArea").remove("pickNames").apply();
            final List<Uri> uris = new ArrayList<>();
            if (res == RESULT_OK && data != null) {
                ClipData cd = data.getClipData();
                if (cd != null) { for (int k = 0; k < cd.getItemCount(); k++) if (cd.getItemAt(k).getUri() != null) uris.add(cd.getItemAt(k).getUri()); }
                else if (data.getData() != null) uris.add(data.getData());
            }
            if (area == null || names == null || uris.isEmpty()) { js("window.onImported&&onImported(0,0,'')"); return; }
            pool.execute(() -> importPhotos(area, names, uris));
        } else if (req == REQ_WRITE) {
            final String json = pendingRename;
            pendingRename = null;
            if (res == RESULT_OK && json != null) pool.execute(() -> doRename(json, false));
            else js("window.onRenamed&&onRenamed(false,'permission not given')");
        } else if (req == REQ_WRITE_EDIT) {
            final String id = pendingEditId, b64 = pendingEditB64;
            pendingEditId = null; pendingEditB64 = null;
            if (res == RESULT_OK && id != null) pool.execute(() -> saveEdited(id, b64, false));
            else js("window.onPhotoSaved&&onPhotoSaved(false,'" + (id == null ? "" : id) + "')");
        } else if (req == REQ_BACKUP) {
            final Uri src = (res == RESULT_OK && data != null) ? data.getData() : null;
            if (src != null) receiveBackup(src);
        } else if (req == REQ_PDF) {
            final Uri src = (res == RESULT_OK && data != null) ? data.getData() : null;
            if (src != null) receivePdf(src, pdfArea);
        } else if (req == REQ_DELETE_MANY) {
            js("window.onDeletedMany&&onDeletedMany(" + (res == RESULT_OK) + ")");
        } else if (req == REQ_DELETE) {
            boolean ok = res == RESULT_OK;
            if (ok && pendingDelete != null) {
                try { ok = getContentResolver().delete(pendingDelete, null, null) > 0; } catch (Exception e) { ok = false; }
            }
            pendingDelete = null;
            js("window.onDeleted&&onDeleted(" + ok + ")");
        }
    }

    /* ---------- move photos and rows: the row and column live in the file name ---------- */
    void setName(Uri u, String name) {
        ContentValues v = new ContentValues();
        v.put(MediaStore.Images.Media.DISPLAY_NAME, name);
        if (getContentResolver().update(u, v, null, null) < 1) throw new IllegalStateException("rename failed");
    }

    /** Final name; if a hidden file (half-saved, trashed) already holds it, use "name (1).jpg", "(2)"… — the app reads those as the same box. */
    void setFreeName(Uri u, String name) {
        Throwable last = null;
        int dot = name.lastIndexOf('.');
        String stem = dot > 0 ? name.substring(0, dot) : name, ext = dot > 0 ? name.substring(dot) : "";
        for (int d = 0; d < 10; d++) {
            try { setName(u, d == 0 ? name : stem + " (" + d + ")" + ext); return; }
            catch (SecurityException se) { throw se; }
            catch (Throwable t) { last = t; }
        }
        throw new IllegalStateException("name taken: " + name + (last == null ? "" : " / " + last.getMessage()));
    }

    /** json = [{id, name}]: final names. Two steps (temporary names first), so swaps never collide. */
    void doRename(String json, boolean mayAsk) {
        List<Uri> uris = new ArrayList<>();
        List<String> names = new ArrayList<>(), old = new ArrayList<>();
        int done1 = 0, done2 = 0;
        try {
            JSONArray a = new JSONArray(json);
            boolean foreign = false;
            for (int k = 0; k < a.length(); k++) {
                JSONObject o = a.getJSONObject(k);
                Uri u = ContentUris.withAppendedId(EXT, Long.parseLong(o.getString("id")));
                uris.add(u);
                names.add(o.getString("name"));
                String was = null, owner = null;
                try (Cursor c = getContentResolver().query(u, new String[]{MediaStore.Images.Media.DISPLAY_NAME, MediaStore.Images.Media.OWNER_PACKAGE_NAME}, null, null, null)) {
                    if (c != null && c.moveToFirst()) { was = c.getString(0); owner = c.getString(1); }
                }
                if (was == null) throw new IllegalStateException("photo not found");
                old.add(was);
                if (owner == null || !owner.equals(getPackageName())) foreign = true;   // no owner = copied in / rescanned: not ours to rename without asking
            }
            if (foreign && mayAsk && Build.VERSION.SDK_INT >= 30) {
                pendingRename = json;
                final IntentSender is = MediaStore.createWriteRequest(getContentResolver(), uris).getIntentSender();
                ui.post(() -> {
                    try { startIntentSenderForResult(is, REQ_WRITE, null, 0, 0, 0); }
                    catch (Exception x) { pendingRename = null; js("window.onRenamed&&onRenamed(false,'cannot ask for permission')"); }
                });
                return;
            }
            String tag = Long.toString(System.currentTimeMillis(), 36);
            for (int k = 0; k < uris.size(); k++) {
                try { setName(uris.get(k), "mv-" + tag + "-" + k + ".jpg"); }
                catch (SecurityException se) {
                    // Android says the file is not ours: ask once for all of them (Android 11+)
                    if (k == 0 && mayAsk && Build.VERSION.SDK_INT >= 30) {
                        pendingRename = json;
                        final IntentSender is = MediaStore.createWriteRequest(getContentResolver(), uris).getIntentSender();
                        ui.post(() -> {
                            try { startIntentSenderForResult(is, REQ_WRITE, null, 0, 0, 0); }
                            catch (Exception x) { pendingRename = null; js("window.onRenamed&&onRenamed(false,'cannot ask for permission')"); }
                        });
                        return;
                    }
                    throw se;
                }
                done1++;
            }
            for (int k = 0; k < uris.size(); k++) { setFreeName(uris.get(k), names.get(k)); done2++; }
            js("window.onRenamed&&onRenamed(true)");
        } catch (Throwable t) {
            // put back what was already renamed, so no photo is left with a temporary name
            for (int k = done2; k < done1; k++) { try { setName(uris.get(k), old.get(k)); } catch (Throwable ignored) { } }
            String m = t.getClass().getSimpleName() + (t.getMessage() == null ? "" : ": " + t.getMessage());
            js("window.onRenamed&&onRenamed(false,'" + jsq(m.length() > 120 ? m.substring(0, 120) : m) + "')");
        }
    }

    /* ---------- review / crop after the shot ---------- */
    String photoDataUrl(String id) {
        try {
            Uri u = ContentUris.withAppendedId(EXT, Long.parseLong(id));
            byte[] b;
            if (fileSize(u) > 1500 * 1024) b = shrink(u);
            else {
                try (InputStream in = getContentResolver().openInputStream(u)) {
                    if (in == null) return "";
                    ByteArrayOutputStream bo = new ByteArrayOutputStream();
                    byte[] buf = new byte[65536];
                    int r;
                    while ((r = in.read(buf)) > 0) bo.write(buf, 0, r);
                    b = bo.toByteArray();
                }
            }
            return "data:image/jpeg;base64," + Base64.encodeToString(b, Base64.NO_WRAP);
        } catch (Throwable t) {
            return "";
        }
    }

    /** Writes the cropped / rotated JPEG over the same file (same name, same row and column). */
    void saveEdited(String id, String b64, boolean mayAsk) {
        Uri u = ContentUris.withAppendedId(EXT, Long.parseLong(id));
        try {
            byte[] jpg = Base64.decode(b64, Base64.DEFAULT);
            if (jpg.length < 100) throw new IllegalStateException("empty picture");
            try (OutputStream os = getContentResolver().openOutputStream(u, "wt")) {
                if (os == null) throw new IllegalStateException("cannot write");
                os.write(jpg);
            }
            shrinkInPlace(u);
            refreshThumb(u);
            js("window.onPhotoSaved&&onPhotoSaved(true,'" + id + "')");
        } catch (SecurityException se) {
            if (mayAsk && Build.VERSION.SDK_INT >= 30) {
                pendingEditId = id; pendingEditB64 = b64;
                final IntentSender is = MediaStore.createWriteRequest(getContentResolver(), Collections.singletonList(u)).getIntentSender();
                ui.post(() -> {
                    try { startIntentSenderForResult(is, REQ_WRITE_EDIT, null, 0, 0, 0); }
                    catch (Exception x) { pendingEditId = null; pendingEditB64 = null; js("window.onPhotoSaved&&onPhotoSaved(false,'" + id + "')"); }
                });
                return;
            }
            js("window.onPhotoSaved&&onPhotoSaved(false,'" + id + "')");
        } catch (Throwable t) {
            js("window.onPhotoSaved&&onPhotoSaved(false,'" + id + "')");
        }
    }

    /* ---------- backup: one .zip with the job list and every photo, to move to another phone ---------- */
    void doExportBackup(String stateJson) {
        Uri out = null;
        try {
            List<String[]> list = new ArrayList<>();   // id, area, name
            String[] proj = {MediaStore.Images.Media._ID, MediaStore.Images.Media.DISPLAY_NAME, MediaStore.Images.Media.RELATIVE_PATH};
            try (Cursor c = getContentResolver().query(EXT, proj, MediaStore.Images.Media.RELATIVE_PATH + " LIKE ?", new String[]{ROOT + "%"}, null)) {
                while (c != null && c.moveToNext()) {
                    String rel = c.getString(2), name = c.getString(1);
                    if (rel == null || name == null || rel.length() <= ROOT.length()) continue;
                    String area = rel.substring(ROOT.length());
                    if (area.endsWith("/")) area = area.substring(0, area.length() - 1);
                    if (area.isEmpty() || area.contains("/")) continue;
                    list.add(new String[]{String.valueOf(c.getLong(0)), area, name});
                }
            }
            String fname = "Maintenance-backup-" + new java.text.SimpleDateFormat("yyyy-MM-dd HH-mm", java.util.Locale.US).format(new java.util.Date()) + ".zip";
            ContentValues v = new ContentValues();
            v.put(MediaStore.MediaColumns.DISPLAY_NAME, fname);
            v.put(MediaStore.MediaColumns.MIME_TYPE, "application/zip");
            v.put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/Maintenance/");
            v.put(MediaStore.MediaColumns.IS_PENDING, 1);
            out = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
            if (out == null) throw new IllegalStateException("Cannot create file");
            try (OutputStream os = getContentResolver().openOutputStream(out)) {
                if (os == null) throw new IllegalStateException("Cannot write file");
                ZipOutputStream z = new ZipOutputStream(new BufferedOutputStream(os));
                z.setLevel(1);
                put(z, "backup.json", u8(stateJson));
                byte[] buf = new byte[65536];
                for (int k = 0; k < list.size(); k++) {
                    String[] p = list.get(k);
                    try (InputStream in = getContentResolver().openInputStream(ContentUris.withAppendedId(EXT, Long.parseLong(p[0])))) {
                        if (in == null) continue;
                        z.putNextEntry(new ZipEntry("photos/" + p[1] + "/" + p[2]));
                        int r;
                        while ((r = in.read(buf)) > 0) z.write(buf, 0, r);
                        z.closeEntry();
                    } catch (Throwable skip) { }
                    if (k % 5 == 4 || k == list.size() - 1) js("window.onBackupProgress&&onBackupProgress(" + (k + 1) + "," + list.size() + ")");
                }
                z.finish();
                z.flush();
            }
            ContentValues done = new ContentValues();
            done.put(MediaStore.MediaColumns.IS_PENDING, 0);
            getContentResolver().update(out, done, null, null);
            String shown = fname;
            try (Cursor c = getContentResolver().query(out, new String[]{MediaStore.MediaColumns.DISPLAY_NAME}, null, null, null)) {
                if (c != null && c.moveToFirst() && c.getString(0) != null) shown = c.getString(0);
            } catch (Throwable ignored) { }
            long size = fileSize(out);
            lastReport = out;
            lastReportMime = "application/zip";
            String kb = size >= 1048576 ? String.format(java.util.Locale.US, "%.1f MB", size / 1048576.0) : (size / 1024) + " KB";
            js("window.onBackupDone&&onBackupDone(true,'" + jsq(shown) + "','" + kb + "'," + list.size() + ")");
        } catch (Throwable t) {
            if (out != null) deleteQuiet(out);
            js("window.onBackupDone&&onBackupDone(false,'" + jsq(t.getMessage()) + "','',0)");
        }
    }

    /* ---------- restore photos from a report PDF made by this app ---------- */
    void startImportPdf(String area) {
        pdfArea = area == null ? "" : area;
        try {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("application/pdf");
            startActivityForResult(i, REQ_PDF);
        } catch (Exception e) {
            js("window.toast&&toast('No file app found')");
        }
    }

    static String cleanName(String s) {
        String t = String.valueOf(s).replaceAll("[\\\\/:*?\"<>|#%]+", "-").replaceAll("\\s+", " ").trim();
        return t.replaceAll("[. ]+$", "");
    }

    static class PdfJob { String area = "", caption = ""; List<String[]> rows = new ArrayList<>(); }   // row: [before, work, after, result] image object numbers

    /** Reads a report PDF written by writePdf(): photos are the JPEGs as they are, caption = grey bar text, area = blue bar. */
    static List<PdfJob> parseReportPdf(byte[] b, java.util.Map<String, byte[]> imgs) {
        String all = new String(b, StandardCharsets.ISO_8859_1);
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(\\d+) 0 obj\n<< /Type /XObject /Subtype /Image [^>]*?/Length (\\d+) >>\nstream\n").matcher(all);
        while (m.find()) {
            int st = m.end(), len = Integer.parseInt(m.group(2));
            if (st + len <= b.length) imgs.put(m.group(1), java.util.Arrays.copyOfRange(b, st, st + len));
        }
        java.util.Map<String, String> streams = new java.util.HashMap<>();
        m = java.util.regex.Pattern.compile("(\\d+) 0 obj\n<< /Length (\\d+) >>\nstream\n").matcher(all);
        while (m.find()) {
            int st = m.end(), len = Integer.parseInt(m.group(2));
            if (st + len <= all.length()) streams.put(m.group(1), all.substring(st, st + len));
        }
        java.util.Map<String, String> pageContent = new java.util.HashMap<>();
        m = java.util.regex.Pattern.compile("(\\d+) 0 obj\n<< /Type /Page /Parent [^\\n]*?/Contents (\\d+) 0 R >>").matcher(all);
        while (m.find()) pageContent.put(m.group(1), m.group(2));
        List<String> order = new ArrayList<>();
        m = java.util.regex.Pattern.compile("/Type /Pages /Kids \\[([^\\]]*)\\]").matcher(all);
        if (m.find()) { java.util.regex.Matcher k = java.util.regex.Pattern.compile("(\\d+) 0 R").matcher(m.group(1)); while (k.find()) order.add(k.group(1)); }
        java.util.regex.Pattern IMG = java.util.regex.Pattern.compile("^q ([\\d.]+) 0 0 ([\\d.]+) ([\\d.]+) ([\\d.]+) cm /Im(\\d+) Do Q$");
        java.util.regex.Pattern TXT = java.util.regex.Pattern.compile("^BT /F(\\d) ([\\d.]+) Tf [\\d.]+ [\\d.]+ Td \\((.*)\\) Tj ET$");
        final float M = Pdf.M, CW = Pdf.CW;
        List<PdfJob> jobs = new ArrayList<>();
        PdfJob cur = null;
        String pendingArea = "";
        for (String pg : order) {
            String c = streams.get(pageContent.get(pg));
            if (c == null) continue;
            String[] lines = c.split("\n");
            String prev = "";
            boolean lastCap = false;
            String[] row = null; float rowMid = -1;
            for (String ln : lines) {
                java.util.regex.Matcher t = TXT.matcher(ln);
                java.util.regex.Matcher im = IMG.matcher(ln);
                if (t.matches()) {
                    String txt = unescPdf(t.group(3));
                    boolean bold = "2".equals(t.group(1));
                    float size = Float.parseFloat(t.group(2));
                    if (bold && Math.abs(size - 10) < 0.01 && "1 g".equals(prev)) { pendingArea = txt; lastCap = false; }
                    else if (bold && Math.abs(size - 9) < 0.01) {
                        if (lastCap && cur != null) cur.caption = (cur.caption + " " + txt).trim();
                        else { cur = new PdfJob(); cur.caption = txt.trim(); cur.area = pendingArea; pendingArea = ""; jobs.add(cur); row = null; }
                        lastCap = true;
                    } else lastCap = false;
                } else if (im.matches()) {
                    lastCap = false;
                    if (cur == null) { cur = new PdfJob(); jobs.add(cur); }
                    float dw = Float.parseFloat(im.group(1)), dh = Float.parseFloat(im.group(2)), ix = Float.parseFloat(im.group(3)), iy = Float.parseFloat(im.group(4));
                    String id = im.group(5);
                    if (dw > CW - 6) { cur.rows.add(new String[]{null, null, null, id}); row = null; }
                    else {
                        int col = Math.max(0, Math.min(2, (int) ((ix + dw / 2f - M) / CW)));
                        float mid = iy + dh / 2f;
                        if (row == null || Math.abs(mid - rowMid) > 1.5f || row[col] != null) { row = new String[4]; cur.rows.add(row); rowMid = mid; }
                        row[col] = id;
                    }
                } else if (!ln.isEmpty()) lastCap = false;
                if (!ln.isEmpty()) prev = ln.trim();
            }
        }
        List<PdfJob> out = new ArrayList<>();
        for (PdfJob j : jobs) if (!j.rows.isEmpty()) out.add(j);
        return out;
    }

    static String unescPdf(String s) {
        java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch == '\\' && i + 1 < s.length()) ch = s.charAt(++i);
            o.write(ch & 0xff);
        }
        return new String(o.toByteArray(), java.nio.charset.Charset.forName("windows-1252"));
    }

    /** Turns the PDF into a backup .zip (dated now = this week) and runs the normal backup import on it. */
    void receivePdf(final Uri src, final String area0) {
        if (importing) { js("window.toast&&toast('An import is already running')"); return; }
        importing = true; impK = 0; impN = 0;
        prefs.edit().putString("imp", "{\"running\":true}").commit();
        js("window.onImportStart&&onImportStart()");
        pool.execute(() -> {
            try {
                byte[] b;
                try (InputStream in = getContentResolver().openInputStream(src)) {
                    if (in == null) throw new IllegalStateException("empty file");
                    ByteArrayOutputStream bo = new ByteArrayOutputStream();
                    byte[] buf = new byte[65536]; int r;
                    while ((r = in.read(buf)) > 0) bo.write(buf, 0, r);
                    b = bo.toByteArray();
                }
                java.util.Map<String, byte[]> imgs = new java.util.HashMap<>();
                List<PdfJob> jobs = parseReportPdf(b, imgs);
                if (jobs.isEmpty()) throw new IllegalStateException("No photos found. Use a PDF report made by Maintenance Camera (not one saved again by another app).");
                // rows already used on the phone: imported rows go after them, so nothing on the phone is hidden or skipped
                java.util.Map<String, Integer> maxRow = new java.util.HashMap<>();
                java.util.regex.Pattern RX = java.util.regex.Pattern.compile("^(.*) - (Before|Work|After|Result) (\\d+)(?: ?\\(\\d+\\))?\\.jpe?g$", java.util.regex.Pattern.CASE_INSENSITIVE);
                try (Cursor c = getContentResolver().query(EXT, new String[]{MediaStore.Images.Media.RELATIVE_PATH, MediaStore.Images.Media.DISPLAY_NAME},
                        MediaStore.Images.Media.RELATIVE_PATH + " LIKE ?", new String[]{ROOT + "%"}, null)) {
                    while (c != null && c.moveToNext()) {
                        java.util.regex.Matcher mm = RX.matcher(c.getString(1) == null ? "" : c.getString(1));
                        if (!mm.matches()) continue;
                        String key = (c.getString(0) + mm.group(1)).toLowerCase(java.util.Locale.ROOT);
                        maxRow.put(key, Math.max(maxRow.getOrDefault(key, 0), Integer.parseInt(mm.group(3))));
                    }
                } catch (Throwable ignored) { }
                JSONArray items = new JSONArray(), areas = new JSONArray();
                java.util.Map<String, JSONObject> itemBy = new java.util.HashMap<>();
                long now = System.currentTimeMillis();
                String stages[] = {"Before", "Work", "After", "Result"};
                try (ZipOutputStream zip = new ZipOutputStream(new FileOutputStream(impZip()))) {
                    for (PdfJob j : jobs) {
                        String area = !j.area.isEmpty() ? j.area : (area0.isEmpty() ? "Deck" : area0);
                        String folder = cleanName(area), cap = j.caption.isEmpty() ? "Restored job" : j.caption, base = cleanName(cap);
                        if (folder.isEmpty() || base.isEmpty()) continue;
                        String key = (ROOT + folder + "/" + base).toLowerCase(java.util.Locale.ROOT);
                        int off = maxRow.getOrDefault(key, 0);
                        JSONObject it = itemBy.get(key);
                        if (it == null) {
                            it = new JSONObject(); it.put("area", area); it.put("base", base); it.put("title", cap); it.put("created", now);
                            it.put("wide", new JSONArray()); itemBy.put(key, it); items.put(it);
                            boolean have = false; for (int a = 0; a < areas.length(); a++) if (areas.getString(a).equals(area)) have = true;
                            if (!have) areas.put(area);
                        }
                        for (String[] row : j.rows) {
                            int n = ++off;
                            for (int c = 0; c < 4; c++) {
                                if (row[c] == null || !imgs.containsKey(row[c])) continue;
                                ZipEntry z = new ZipEntry("photos/" + folder + "/" + base + " - " + stages[c] + " " + (n < 10 ? "0" : "") + n + ".jpg");
                                z.setTime(now);
                                zip.putNextEntry(z); zip.write(imgs.get(row[c])); zip.closeEntry();
                                if (c == 3) it.getJSONArray("wide").put(n);
                            }
                        }
                        maxRow.put(key, off);
                        it.put("rows", off);
                    }
                    JSONObject st = new JSONObject(); st.put("items", items); st.put("areas", areas);
                    JSONObject bk = new JSONObject(); bk.put("app", "MaintenanceCamera"); bk.put("v", 1); bk.put("made", now); bk.put("state", st); bk.put("fromPdf", true);
                    zip.putNextEntry(new ZipEntry("backup.json")); zip.write(bk.toString().getBytes(StandardCharsets.UTF_8)); zip.closeEntry();
                }
            } catch (Throwable t) {
                finishImport(false, 0, 0, 0, t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage());
                return;
            }
            runImport();
        });
    }

    void startImportBackup() {
        try {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            startActivityForResult(i, REQ_BACKUP);
        } catch (Exception e) {
            js("window.toast&&toast('No file app found')");
        }
    }

    /* Import runs in steps that survive the screen being rebuilt: the .zip is copied into the app first,
       progress and the result are kept in prefs, and the page asks for them (importStatus) when it opens. */
    static volatile boolean importing;
    static volatile int impK, impN;

    File impZip() { return new File(getCacheDir(), "import.zip"); }
    File impState() { return new File(getCacheDir(), "import-state.json"); }

    void receiveBackup(final Uri src) {
        if (importing) { js("window.toast&&toast('An import is already running')"); return; }
        importing = true; impK = 0; impN = 0;
        prefs.edit().putString("imp", "{\"running\":true}").commit();
        js("window.onImportStart&&onImportStart()");
        pool.execute(() -> {
            try (InputStream in = getContentResolver().openInputStream(src); OutputStream out = new FileOutputStream(impZip())) {
                if (in == null) throw new IllegalStateException("empty file");
                byte[] buf = new byte[65536];
                int r;
                while ((r = in.read(buf)) > 0) out.write(buf, 0, r);
            } catch (Throwable t) {
                finishImport(false, 0, 0, 0, "Cannot read the file (" + (t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage()) + ")");
                return;
            }
            runImport();
        });
    }

    /** Photos already on this phone (same folder and name) are skipped; nothing is deleted or overwritten. */
    void runImport() {
        int added = 0, skipped = 0, failed = 0;
        String err = null, firstFail = null;
        boolean ok = false;
        try (ZipFile zf = new ZipFile(impZip())) {
            List<ZipEntry> list = new ArrayList<>();
            ZipEntry st = null;
            Enumeration<? extends ZipEntry> en = zf.entries();
            while (en.hasMoreElements()) {
                ZipEntry z = en.nextElement();
                if (z.isDirectory()) continue;
                String n = z.getName();
                if ("backup.json".equals(n)) { st = z; continue; }
                if (!n.startsWith("photos/") || n.contains("..") || n.contains("\\")) continue;
                String rest = n.substring(7);
                int sl = rest.indexOf('/');
                if (sl <= 0 || rest.indexOf('/', sl + 1) >= 0) continue;
                String low = rest.toLowerCase(java.util.Locale.ROOT);
                if (low.endsWith(".jpg") || low.endsWith(".jpeg")) list.add(z);
            }
            if (st == null && list.isEmpty()) throw new IllegalStateException("This is not a Maintenance backup .zip");
            if (st != null) {
                try (InputStream in = zf.getInputStream(st); OutputStream out = new FileOutputStream(impState())) {
                    byte[] buf = new byte[65536];
                    int r;
                    while ((r = in.read(buf)) > 0) out.write(buf, 0, r);
                }
            }
            impN = list.size();
            Set<String> have = new HashSet<>();
            try (Cursor c = getContentResolver().query(EXT, new String[]{MediaStore.Images.Media.RELATIVE_PATH, MediaStore.Images.Media.DISPLAY_NAME},
                    MediaStore.Images.Media.RELATIVE_PATH + " LIKE ?", new String[]{ROOT + "%"}, null)) {
                while (c != null && c.moveToNext()) have.add((c.getString(0) + c.getString(1)).toLowerCase(java.util.Locale.ROOT));
            } catch (Throwable ignored) { }
            byte[] buf = new byte[65536];
            for (int k = 0; k < list.size(); k++) {
                ZipEntry z = list.get(k);
                String rest = z.getName().substring(7);
                int sl = rest.indexOf('/');
                String area = rest.substring(0, sl), file = rest.substring(sl + 1), rel = ROOT + area + "/";
                String key = (rel + file).toLowerCase(java.util.Locale.ROOT);
                if (have.contains(key)) skipped++;
                else {
                    Uri dst = null;
                    try {
                        ContentValues v = new ContentValues();
                        v.put(MediaStore.Images.Media.DISPLAY_NAME, file);
                        v.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
                        v.put(MediaStore.Images.Media.RELATIVE_PATH, rel);
                        v.put(MediaStore.Images.Media.DATE_TAKEN, z.getTime() > 0 ? z.getTime() : System.currentTimeMillis());
                        v.put(MediaStore.Images.Media.IS_PENDING, 1);
                        dst = getContentResolver().insert(EXT, v);
                        if (dst == null) throw new IllegalStateException("Android refused to create the photo");
                        try (InputStream in = zf.getInputStream(z); OutputStream os = getContentResolver().openOutputStream(dst)) {
                            if (os == null) throw new IllegalStateException("cannot write");
                            int r;
                            while ((r = in.read(buf)) > 0) os.write(buf, 0, r);
                        }
                        ContentValues done = new ContentValues();
                        done.put(MediaStore.Images.Media.IS_PENDING, 0);
                        getContentResolver().update(dst, done, null, null);
                        have.add(key);
                        added++;
                    } catch (Throwable t) {
                        if (dst != null) deleteQuiet(dst);
                        failed++;
                        if (firstFail == null) firstFail = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
                    }
                }
                impK = k + 1;
                if (k % 3 == 2 || k == list.size() - 1) js("window.onImportProgress2&&onImportProgress2(" + impK + "," + impN + ")");
            }
            ok = true;
        } catch (Throwable t) {
            err = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
        }
        finishImport(ok, added, skipped, failed, err != null ? err : (failed > 0 ? firstFail : ""));
    }

    void finishImport(boolean ok, int added, int skipped, int failed, String msg) {
        try {
            JSONObject o = new JSONObject();
            o.put("done", true); o.put("ok", ok); o.put("added", added); o.put("skipped", skipped); o.put("failed", failed);
            o.put("msg", msg == null ? "" : msg);
            prefs.edit().putString("imp", o.toString()).commit();
        } catch (Throwable ignored) { }
        try { impZip().delete(); } catch (Throwable ignored) { }
        importing = false;
        js("window.onImportDone&&onImportDone()");
    }

    String importStatusJson() {
        String s = prefs.getString("imp", null);
        if (s == null) return "";
        if (s.contains("\"running\"")) {
            if (!importing) {   // the app was closed while importing: carry on from the copied file
                if (impZip().exists() && impZip().length() > 0) { importing = true; pool.execute(this::runImport); }
                else { finishImport(false, 0, 0, 0, "The import was interrupted, please choose the file again"); return prefs.getString("imp", ""); }
            }
            return "{\"running\":true,\"k\":" + impK + ",\"n\":" + impN + "}";
        }
        return s;
    }

    String importStateJson() {
        File f = impState();
        if (!f.exists()) return "";
        try (InputStream in = new FileInputStream(f)) {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[65536];
            int r;
            while ((r = in.read(buf)) > 0) bo.write(buf, 0, r);
            return new String(bo.toByteArray(), StandardCharsets.UTF_8);
        } catch (Throwable t) {
            return "";
        }
    }

    void deleteMany(String json) {
        try {
            JSONArray a = new JSONArray(json);
            List<Uri> denied = new ArrayList<>();
            for (int k = 0; k < a.length(); k++) {
                Uri u = ContentUris.withAppendedId(EXT, Long.parseLong(a.getString(k)));
                try { getContentResolver().delete(u, null, null); } catch (SecurityException se) { denied.add(u); }
            }
            if (!denied.isEmpty() && Build.VERSION.SDK_INT >= 30) {
                startIntentSenderForResult(MediaStore.createDeleteRequest(getContentResolver(), denied).getIntentSender(), REQ_DELETE_MANY, null, 0, 0, 0);
                return;
            }
            js("window.onDeletedMany&&onDeletedMany(" + denied.isEmpty() + ")");
        } catch (Exception e) {
            js("window.onDeletedMany&&onDeletedMany(false)");
        }
    }

    /* ---------- photos from the gallery (taken by someone else) ---------- */
    void startPick(String area, String namesJson, boolean multiple) {
        try {
            prefs.edit().putString("pickArea", area).putString("pickNames", namesJson).commit();
            Intent i = new Intent(Intent.ACTION_GET_CONTENT);
            i.setType("image/*");
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, multiple);
            startActivityForResult(i, REQ_PICK);
        } catch (Exception e) {
            prefs.edit().remove("pickArea").remove("pickNames").apply();
            js("window.onImported&&onImported(0,0,'No gallery app found')");
        }
    }

    /** Copies the chosen pictures into Pictures/Maintenance/<area>/ under the job's names, each shrunk to ~200 KB.
     *  When the job reaches 10 MB the rest go to "<job> part 2" (then part 3…), numbered from the first free row. */
    void importPhotos(String area, String namesJson, List<Uri> uris) {
        int ok = 0, fail = 0, extra = 0;
        String movedTo = "";
        try {
            JSONArray names = new JSONArray(namesJson);
            java.util.regex.Pattern nm = java.util.regex.Pattern.compile("^(.*) - (Before|Work|After|Result) (\\d+)\\.jpg$");
            String base = null, stage = null;
            if (names.length() > 0) {
                java.util.regex.Matcher m = nm.matcher(names.getString(0));
                if (m.find()) { base = m.group(1); stage = m.group(2); }
            }
            long used = base == null ? 0 : jobBytes(area, base, null);
            int nextN = 0;
            for (int k = 0; k < uris.size(); k++) {
                if (k >= names.length()) { extra++; continue; }
                Uri src = uris.get(k), dst = null;
                try {
                    byte[] jpg = shrink(src);
                    if (jpg.length == 0) throw new IllegalStateException("empty");
                    String name = names.getString(k);
                    if (base != null && names.length() > 1 && used + jpg.length > JOB_LIMIT) {
                        // this job is full: continue in the next part that still has room
                        String root = partRoot(base);
                        int p = partNo(base);
                        long u2;
                        List<String> have;
                        do { p++; have = new ArrayList<>(); u2 = jobBytes(area, partBase(root, p), have); } while (u2 + jpg.length > JOB_LIMIT);
                        base = partBase(root, p); used = u2; movedTo = base;
                        nextN = 1;
                        for (String h : have) {
                            java.util.regex.Matcher m = nm.matcher(h);
                            if (m.find() && (m.group(2).equalsIgnoreCase(stage) || "Result".equalsIgnoreCase(m.group(2)) || "Result".equalsIgnoreCase(stage))) nextN = Math.max(nextN, Integer.parseInt(m.group(3)) + 1);
                        }
                    }
                    if (nextN > 0) name = base + " - " + stage + " " + String.format(java.util.Locale.US, "%02d", nextN++) + ".jpg";
                    ContentValues v = new ContentValues();
                    v.put(MediaStore.Images.Media.DISPLAY_NAME, name);
                    v.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
                    v.put(MediaStore.Images.Media.RELATIVE_PATH, ROOT + area + "/");
                    v.put(MediaStore.Images.Media.DATE_TAKEN, System.currentTimeMillis());
                    v.put(MediaStore.Images.Media.IS_PENDING, 1);
                    dst = getContentResolver().insert(EXT, v);
                    if (dst == null) throw new IllegalStateException("insert failed");
                    try (OutputStream os = getContentResolver().openOutputStream(dst)) {
                        if (os == null) throw new IllegalStateException("cannot write");
                        os.write(jpg);
                    }
                    ContentValues done = new ContentValues();
                    done.put(MediaStore.Images.Media.IS_PENDING, 0);
                    getContentResolver().update(dst, done, null, null);
                    used += jpg.length;
                    ok++;
                    js("window.onImportProgress&&onImportProgress(" + (k + 1) + "," + uris.size() + ")");
                } catch (Throwable t) {
                    if (dst != null) deleteQuiet(dst);
                    fail++;
                }
            }
        } catch (Throwable t) {
            fail++;
        }
        String msg = (extra > 0 ? extra + " not added (too many)" : "");
        if (!movedTo.isEmpty()) msg = (msg.isEmpty() ? "" : msg + " · ") + "10 MB reached, rest in \u00ab" + movedTo + "\u00bb";
        js("window.onImported&&onImported(" + ok + "," + fail + ",'" + jsq(msg) + "')");
    }

    /* ---------- report .docx ---------- */
    static String x(String s) {
        if (s == null) return "";
        StringBuilder b = new StringBuilder();
        for (char ch : s.toCharArray()) {
            switch (ch) {
                case '&': b.append("&amp;"); break;
                case '<': b.append("&lt;"); break;
                case '>': b.append("&gt;"); break;
                case '"': b.append("&quot;"); break;
                default: if (ch >= 0x20 || ch == '\t') b.append(ch);
            }
        }
        return b.toString();
    }

    static void put(ZipOutputStream z, String name, byte[] data) throws IOException {
        z.putNextEntry(new ZipEntry(name));
        z.write(data);
        z.closeEntry();
    }

    static byte[] u8(String s) { return s.getBytes(StandardCharsets.UTF_8); }

    /** aspect > 0: cut the middle of the photo to that width/height ratio, so every photo in the report has the same size. */
    byte[] photoJpeg(String id, int[] wh, int maxPx, int q, float aspect) throws Exception {
        Uri u = ContentUris.withAppendedId(EXT, Long.parseLong(id));
        ImageDecoder.Source src = ImageDecoder.createSource(getContentResolver(), u);
        Bitmap b = ImageDecoder.decodeBitmap(src, (dec, info, so) -> {
            int m = Math.max(info.getSize().getWidth(), info.getSize().getHeight());
            dec.setTargetSampleSize(Math.max(1, m / maxPx));
            dec.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
        });
        int w = b.getWidth(), h = b.getHeight();
        if (aspect > 0 && w > 0 && h > 0 && Math.abs((float) w / h - aspect) > 0.01f) {
            int cw = w, ch = h;
            if ((float) w / h > aspect) cw = Math.max(1, Math.round(h * aspect)); else ch = Math.max(1, Math.round(w / aspect));
            Bitmap b2 = Bitmap.createBitmap(b, (w - cw) / 2, (h - ch) / 2, cw, ch);
            if (b2 != b) b.recycle();
            b = b2; w = cw; h = ch;
        }
        float sc = Math.min(1f, (float) maxPx / Math.max(w, h));
        if (sc < 1f) {
            Bitmap b2 = Bitmap.createScaledBitmap(b, Math.max(1, Math.round(w * sc)), Math.max(1, Math.round(h * sc)), true);
            b.recycle();
            b = b2;
        }
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        b.compress(Bitmap.CompressFormat.JPEG, q, bo);
        wh[0] = b.getWidth();
        wh[1] = b.getHeight();
        b.recycle();
        return bo.toByteArray();
    }

    static final int TBL = 10772, COL = 3590;

    static String cellOpen(int w) {
        return "<w:tc><w:tcPr><w:tcW w:w=\"" + w + "\" w:type=\"dxa\"/><w:vAlign w:val=\"center\"/></w:tcPr>";
    }

    static String wideRow(String text, String fill, String color, int sz) {
        return "<w:tr><w:trPr><w:cantSplit/></w:trPr><w:tc><w:tcPr><w:tcW w:w=\"" + TBL + "\" w:type=\"dxa\"/><w:gridSpan w:val=\"3\"/>"
            + "<w:shd w:val=\"clear\" w:color=\"auto\" w:fill=\"" + fill + "\"/></w:tcPr>"
            + "<w:p><w:pPr><w:keepNext/><w:spacing w:before=\"40\" w:after=\"40\"/></w:pPr><w:r><w:rPr><w:b/><w:color w:val=\"" + color + "\"/><w:sz w:val=\"" + sz + "\"/></w:rPr>"
            + "<w:t xml:space=\"preserve\">" + x(text) + "</w:t></w:r></w:p></w:tc></w:tr>";
    }

    int repDone, repTotal, repMaxPx = 640, repQ = 70;
    boolean repSame = true;   // all photos the same size: 3:4 in the three columns, 4:3 for the wide result photo

    byte[] photoFor(String id, int[] wh) throws Exception { return photoJpeg(id, wh, repMaxPx, repQ, repSame ? 0.75f : 0f); }
    byte[] widePhotoFor(String id, int[] wh) throws Exception { return photoJpeg(id, wh, repMaxPx, repQ, repSame ? 4f / 3f : 0f); }

    void tick() {
        repDone++;
        js("window.onReportProgress&&onReportProgress(" + repDone + "," + repTotal + ")");
    }

    void makeReport(String json) {
        Uri out = null;
        try {
            JSONObject spec = new JSONObject(json);
            boolean pdf = "pdf".equals(spec.optString("format", "docx"));
            String quality = spec.optString("quality", "small");
            repSame = !"original".equals(spec.optString("fit", "same"));
            if ("high".equals(quality)) { repMaxPx = 1400; repQ = 80; }
            else if ("medium".equals(quality)) { repMaxPx = 960; repQ = 72; }
            else { repMaxPx = 640; repQ = 70; }
            String fileName = spec.getString("fileName") + (pdf ? ".pdf" : ".docx");
            JSONArray jobs = spec.getJSONArray("jobs");
            repDone = 0; repTotal = 0;
            for (int j = 0; j < jobs.length(); j++) {
                JSONArray rows = jobs.getJSONObject(j).getJSONArray("rows");
                for (int r = 0; r < rows.length(); r++)
                    for (int c = 0; c < 4; c++) if (!rows.getJSONArray(r).optString(c, "").isEmpty()) repTotal++;
            }
            String mime = pdf ? "application/pdf" : DOCX;
            ContentValues v = new ContentValues();
            v.put(MediaStore.MediaColumns.DISPLAY_NAME, fileName);
            v.put(MediaStore.MediaColumns.MIME_TYPE, mime);
            v.put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/Maintenance/");
            v.put(MediaStore.MediaColumns.IS_PENDING, 1);   // size is recorded when pending goes 1 → 0; without it a PC over USB sees 0 bytes and cannot copy
            out = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
            if (out == null) throw new Exception("Cannot create file");
            long size;
            try (OutputStream os = getContentResolver().openOutputStream(out)) {
                if (os == null) throw new Exception("Cannot write file");
                BufferedOutputStream bos = new BufferedOutputStream(os);
                if (pdf) size = writePdf(spec, bos); else size = writeDocx(spec, bos);
                bos.flush();
            }
            ContentValues fin = new ContentValues();
            fin.put(MediaStore.MediaColumns.IS_PENDING, 0);
            getContentResolver().update(out, fin, null, null);
            String shown = fileName;
            try (Cursor c = getContentResolver().query(out, new String[]{MediaStore.MediaColumns.DISPLAY_NAME}, null, null, null)) {
                if (c != null && c.moveToFirst() && c.getString(0) != null) shown = c.getString(0);
            } catch (Exception ignored) { }
            try {   // tell the media scanner too, so a connected PC sees the real size at once
                java.io.File f = new java.io.File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "Maintenance/" + shown);
                MediaScannerConnection.scanFile(this, new String[]{f.getAbsolutePath()}, new String[]{mime}, null);
            } catch (Exception ignored) { }
            lastReport = out;
            lastReportMime = mime;
            String kb = size > 0 ? (size >= 1048576 ? String.format(java.util.Locale.US, "%.1f MB", size / 1048576.0) : (size / 1024) + " KB") : "";
            js("window.onReportDone&&onReportDone(true,'" + jsq(shown) + "','" + kb + "')");
        } catch (Throwable e) {
            if (out != null) deleteQuiet(out);
            js("window.onReportDone&&onReportDone(false,'" + jsq(e.getMessage()) + "')");
        }
    }

    /** Counts bytes written, so the report size can be shown. */
    static class CountOut extends OutputStream {
        final OutputStream o; long n;
        CountOut(OutputStream o) { this.o = o; }
        @Override public void write(int b) throws IOException { o.write(b); n++; }
        @Override public void write(byte[] b, int off, int len) throws IOException { o.write(b, off, len); n += len; }
        @Override public void flush() throws IOException { o.flush(); }
        @Override public void close() throws IOException { o.flush(); }
    }

    /** Puts the JPEG into the .docx and returns the inline picture run. */
    static String docxPic(ZipOutputStream zip, StringBuilder rels, int img, byte[] jpg, long cx, long cy) throws IOException {
        put(zip, "word/media/image" + img + ".jpeg", jpg);
        rels.append("<Relationship Id=\"rIdImg").append(img).append("\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/image\" Target=\"media/image")
            .append(img).append(".jpeg\"/>");
        return "<w:r><w:drawing><wp:inline distT=\"0\" distB=\"0\" distL=\"0\" distR=\"0\"><wp:extent cx=\"" + cx + "\" cy=\"" + cy + "\"/>"
            + "<wp:docPr id=\"" + img + "\" name=\"Picture " + img + "\"/>"
            + "<a:graphic><a:graphicData uri=\"http://schemas.openxmlformats.org/drawingml/2006/picture\"><pic:pic>"
            + "<pic:nvPicPr><pic:cNvPr id=\"" + img + "\" name=\"image" + img + ".jpeg\"/><pic:cNvPicPr/></pic:nvPicPr>"
            + "<pic:blipFill><a:blip r:embed=\"rIdImg" + img + "\"/><a:stretch><a:fillRect/></a:stretch></pic:blipFill>"
            + "<pic:spPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"" + cx + "\" cy=\"" + cy + "\"/></a:xfrm>"
            + "<a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom></pic:spPr></pic:pic></a:graphicData></a:graphic></wp:inline></w:drawing></w:r>";
    }

    long writeDocx(JSONObject spec, OutputStream dst) throws Exception {
        JSONArray jobs = spec.getJSONArray("jobs");
            StringBuilder body = new StringBuilder();
            StringBuilder rels = new StringBuilder();
            int img = 0;
            CountOut cnt = new CountOut(dst);
            ZipOutputStream zip = new ZipOutputStream(cnt);
            {

                String title = spec.optString("title", "");
                if (!title.isEmpty()) {
                    body.append("<w:p><w:pPr><w:spacing w:after=\"0\"/></w:pPr><w:r><w:rPr><w:b/><w:sz w:val=\"28\"/></w:rPr><w:t xml:space=\"preserve\">")
                        .append(x(title)).append("</w:t></w:r></w:p>");
                    String sub = spec.optString("subtitle", "");
                    body.append("<w:p><w:pPr><w:spacing w:after=\"120\"/></w:pPr><w:r><w:rPr><w:color w:val=\"555555\"/><w:sz w:val=\"18\"/></w:rPr><w:t xml:space=\"preserve\">")
                        .append(x(sub)).append("</w:t></w:r></w:p>");
                }
                final StringBuilder body0 = body;
                body = new StringBuilder();   // table start + header row, repeated for every job
                body.append("<w:tbl><w:tblPr><w:tblW w:w=\"").append(TBL).append("\" w:type=\"dxa\"/><w:jc w:val=\"center\"/><w:tblBorders>");
                for (String side : new String[]{"top", "left", "bottom", "right", "insideH", "insideV"})
                    body.append("<w:").append(side).append(" w:val=\"single\" w:sz=\"4\" w:space=\"0\" w:color=\"000000\"/>");
                body.append("</w:tblBorders><w:tblLayout w:type=\"fixed\"/><w:tblCellMar><w:top w:w=\"28\" w:type=\"dxa\"/><w:left w:w=\"57\" w:type=\"dxa\"/>")
                    .append("<w:bottom w:w=\"28\" w:type=\"dxa\"/><w:right w:w=\"57\" w:type=\"dxa\"/></w:tblCellMar></w:tblPr>")
                    .append("<w:tblGrid><w:gridCol w:w=\"").append(COL).append("\"/><w:gridCol w:w=\"").append(COL + 1).append("\"/><w:gridCol w:w=\"").append(COL + 1).append("\"/></w:tblGrid>");

                JSONArray hd = spec.optJSONArray("headers");
                body.append("<w:tr><w:trPr><w:tblHeader/><w:cantSplit/></w:trPr>");
                for (int c = 0; c < 3; c++) {
                    String t = hd != null ? hd.optString(c, "") : "";
                    body.append(cellOpen(c == 0 ? COL : COL + 1))
                        .append("<w:p><w:pPr><w:jc w:val=\"center\"/><w:spacing w:before=\"100\" w:after=\"100\"/></w:pPr><w:r><w:rPr><w:b/><w:sz w:val=\"22\"/></w:rPr><w:t>")
                        .append(x(t)).append("</w:t></w:r></w:p></w:tc>");
                }
                body.append("</w:tr>");
                final String tblOpen = body.toString();
                body = body0;
                body.append(tblOpen);

                for (int j = 0; j < jobs.length(); j++) {
                    JSONObject job = jobs.getJSONObject(j);
                    if (j > 0)   // every job starts on its own page
                        body.append("</w:tbl><w:p><w:pPr><w:spacing w:before=\"0\" w:after=\"0\"/><w:rPr><w:sz w:val=\"2\"/></w:rPr></w:pPr><w:r><w:rPr><w:sz w:val=\"2\"/></w:rPr><w:br w:type=\"page\"/></w:r></w:p>").append(tblOpen);
                    String area = job.optString("area", "");
                    if (!area.isEmpty()) body.append(wideRow(area.toUpperCase(), "1F3864", "FFFFFF", 22));
                    body.append(wideRow(job.optString("caption", ""), "D9D9D9", "000000", 20));
                    JSONArray rows = job.getJSONArray("rows");
                    for (int r = 0; r < rows.length(); r++) {
                        JSONArray row = rows.getJSONArray(r);
                        String wideId = row.optString(3, "");
                        if (!wideId.isEmpty()) {
                            // one photo across the whole row (overall result)
                            body.append("<w:tr><w:trPr><w:cantSplit/></w:trPr><w:tc><w:tcPr><w:tcW w:w=\"").append(TBL).append("\" w:type=\"dxa\"/><w:gridSpan w:val=\"3\"/><w:vAlign w:val=\"center\"/></w:tcPr>")
                                .append("<w:p><w:pPr><w:jc w:val=\"center\"/><w:spacing w:before=\"0\" w:after=\"0\"/></w:pPr>");
                            try {
                                int[] wh = new int[2];
                                byte[] jpg = widePhotoFor(wideId, wh);
                                img++;
                                long cx = 6700000L, cy = cx * wh[1] / Math.max(1, wh[0]);
                                if (cy > 5100000L) { cy = 5100000L; cx = cy * wh[0] / Math.max(1, wh[1]); }
                                body.append(docxPic(zip, rels, img, jpg, cx, cy));
                            } catch (Exception pe) {
                                body.append("<w:r><w:rPr><w:color w:val=\"B23A2B\"/><w:sz w:val=\"16\"/></w:rPr><w:t>photo missing</w:t></w:r>");
                            }
                            tick();
                            body.append("</w:p></w:tc></w:tr>");
                            continue;
                        }
                        body.append("<w:tr><w:trPr><w:cantSplit/></w:trPr>");
                        for (int c = 0; c < 3; c++) {
                            String id = row.optString(c, "");
                            body.append(cellOpen(c == 0 ? COL : COL + 1)).append("<w:p><w:pPr><w:jc w:val=\"center\"/><w:spacing w:before=\"0\" w:after=\"0\"/></w:pPr>");
                            if (!id.isEmpty()) {
                                try {
                                    int[] wh = new int[2];
                                    byte[] jpg = photoFor(id, wh);
                                    img++;
                                    long cx = 2160000L, cy = cx * wh[1] / Math.max(1, wh[0]);
                                    if (cy > 3060000L) { cy = 3060000L; cx = cy * wh[0] / Math.max(1, wh[1]); }
                                    body.append(docxPic(zip, rels, img, jpg, cx, cy));
                                } catch (Exception pe) {
                                    body.append("<w:r><w:rPr><w:color w:val=\"B23A2B\"/><w:sz w:val=\"16\"/></w:rPr><w:t>photo missing</w:t></w:r>");
                                }
                                tick();
                            }
                            body.append("</w:p></w:tc>");
                        }
                        body.append("</w:tr>");
                    }
                }
                body.append("</w:tbl><w:p/>");

                String doc = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                    + "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\""
                    + " xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\""
                    + " xmlns:wp=\"http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing\""
                    + " xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\""
                    + " xmlns:pic=\"http://schemas.openxmlformats.org/drawingml/2006/picture\"><w:body>"
                    + body
                    + "<w:sectPr><w:pgSz w:w=\"11906\" w:h=\"16838\"/><w:pgMar w:top=\"567\" w:right=\"567\" w:bottom=\"567\" w:left=\"567\" w:header=\"284\" w:footer=\"284\" w:gutter=\"0\"/></w:sectPr>"
                    + "</w:body></w:document>";
                put(zip, "word/document.xml", u8(doc));
                put(zip, "word/_rels/document.xml.rels", u8("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                    + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                    + "<Relationship Id=\"rIdStyles\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\" Target=\"styles.xml\"/>"
                    + rels + "</Relationships>"));
                put(zip, "word/styles.xml", u8("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                    + "<w:styles xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:docDefaults>"
                    + "<w:rPrDefault><w:rPr><w:rFonts w:ascii=\"Calibri\" w:hAnsi=\"Calibri\" w:eastAsia=\"Calibri\" w:cs=\"Calibri\"/><w:sz w:val=\"20\"/><w:szCs w:val=\"20\"/><w:lang w:val=\"en-GB\"/></w:rPr></w:rPrDefault>"
                    + "<w:pPrDefault><w:pPr><w:spacing w:after=\"0\" w:line=\"240\" w:lineRule=\"auto\"/></w:pPr></w:pPrDefault></w:docDefaults>"
                    + "<w:style w:type=\"paragraph\" w:default=\"1\" w:styleId=\"Normal\"><w:name w:val=\"Normal\"/></w:style></w:styles>"));
                put(zip, "_rels/.rels", u8("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                    + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                    + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"word/document.xml\"/></Relationships>"));
                put(zip, "[Content_Types].xml", u8("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                    + "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">"
                    + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
                    + "<Default Extension=\"xml\" ContentType=\"application/xml\"/>"
                    + "<Default Extension=\"jpeg\" ContentType=\"image/jpeg\"/>"
                    + "<Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/>"
                    + "<Override PartName=\"/word/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml\"/>"
                    + "</Types>"));
            }
            zip.finish();
            zip.flush();
            return cnt.n;
    }

    /* ---------- PDF writer: JPEGs embedded as they are (DCTDecode), Helvetica text ---------- */
    static final int[] W_REG = {278,278,355,556,556,889,667,221,333,333,389,584,278,333,278,278,556,556,556,556,556,556,556,556,556,556,278,278,584,584,584,556,1015,667,667,722,722,667,611,778,722,278,500,667,556,833,722,778,667,778,722,667,611,722,667,944,667,667,611,278,278,278,469,556,222,556,556,500,556,556,278,556,556,222,222,500,222,833,556,556,556,556,333,500,278,556,500,722,500,500,500,334,260,334,584};
    static final int[] W_BOLD = {278,333,474,556,556,889,722,278,333,333,389,584,278,333,278,278,556,556,556,556,556,556,556,556,556,556,333,333,584,584,584,611,975,722,722,722,722,667,611,778,722,278,556,722,611,833,722,778,667,778,722,667,611,722,667,944,667,667,611,333,278,333,584,556,278,556,611,556,611,556,333,611,611,278,278,556,278,889,611,611,611,611,389,556,333,611,556,778,556,556,500,389,280,389,584};

    static int winAnsi(char ch) {
        if (ch >= 32 && ch <= 126) return ch;
        switch (ch) {
            case '–': return 0x96; case '—': return 0x97; case '‘': return 0x91; case '’': return 0x92;
            case '“': return 0x93; case '”': return 0x94; case '•': return 0x95; case '…': return 0x85; case '€': return 0x80;
            default: return (ch >= 160 && ch <= 255) ? ch : '?';
        }
    }

    static float textW(String t, boolean bold, float size) {
        float w = 0;
        for (char ch : t.toCharArray()) {
            int c = winAnsi(ch);
            int cw = (c >= 32 && c <= 126) ? (bold ? W_BOLD : W_REG)[c - 32] : (c == 0x97 || c == 0x85 ? 1000 : 556);
            w += cw;
        }
        return w * size / 1000f;
    }

    static java.util.List<String> wrap(String text, boolean bold, float size, float maxW) {
        java.util.List<String> lines = new java.util.ArrayList<>();
        StringBuilder cur = new StringBuilder();
        for (String word : text.trim().split("\\s+")) {
            String tryS = cur.length() == 0 ? word : cur + " " + word;
            if (textW(tryS, bold, size) <= maxW || cur.length() == 0) {
                cur.setLength(0); cur.append(tryS);
                while (textW(cur.toString(), bold, size) > maxW && cur.length() > 1) {
                    int k = cur.length() - 1;
                    while (k > 1 && textW(cur.substring(0, k), bold, size) > maxW) k--;
                    lines.add(cur.substring(0, k));
                    cur.delete(0, k);
                }
            } else {
                lines.add(cur.toString());
                cur.setLength(0); cur.append(word);
            }
        }
        if (cur.length() > 0) lines.add(cur.toString());
        if (lines.isEmpty()) lines.add("");
        return lines;
    }

    static class Pdf {
        final CountOut out;
        final java.util.Map<Integer, Long> offs = new java.util.HashMap<>();
        final java.util.List<Integer> pages = new java.util.ArrayList<>();
        int next = 5;
        ByteArrayOutputStream cs;
        java.util.List<Integer> imgs;
        static final float PW = 595.28f, PH = 841.89f, M = 28.35f, TW = PW - 2 * M, CW = TW / 3f;
        float y;

        Pdf(OutputStream o) throws IOException { out = new CountOut(o); raw("%PDF-1.4\n%âãÏÓ\n"); }
        void raw(byte[] b) throws IOException { out.write(b, 0, b.length); }
        void raw(String s) throws IOException { raw(s.getBytes(StandardCharsets.ISO_8859_1)); }
        void begin(int n) throws IOException { offs.put(n, out.n); raw(n + " 0 obj\n"); }
        void end() throws IOException { raw("\nendobj\n"); }
        static String f(float v) { return String.format(java.util.Locale.US, "%.2f", v); }
        void c(String s) { byte[] b = s.getBytes(StandardCharsets.ISO_8859_1); cs.write(b, 0, b.length); }

        int image(byte[] jpg, int w, int h) throws IOException {
            int n = next++;
            begin(n);
            raw("<< /Type /XObject /Subtype /Image /Width " + w + " /Height " + h + " /ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /DCTDecode /Length " + jpg.length + " >>\nstream\n");
            raw(jpg);
            raw("\nendstream");
            end();
            return n;
        }

        void text(float x, float yTop, String t, boolean bold, float size) {
            c("BT /" + (bold ? "F2 " : "F1 ") + f(size) + " Tf " + f(x) + " " + f(PH - yTop) + " Td (");
            for (char ch : t.toCharArray()) {
                int b = winAnsi(ch);
                if (b == '(' || b == ')' || b == '\\') cs.write('\\');
                cs.write(b);
            }
            c(") Tj ET\n");
        }

        void rect(float x, float yTop, float w, float h, String op) { c(f(x) + " " + f(PH - yTop - h) + " " + f(w) + " " + f(h) + " re " + op + "\n"); }

        void finishPage() throws IOException {
            if (cs == null) return;
            byte[] content = cs.toByteArray();
            int cn = next++;
            begin(cn);
            raw("<< /Length " + content.length + " >>\nstream\n");
            raw(content);
            raw("\nendstream");
            end();
            int pn = next++;
            StringBuilder xo = new StringBuilder();
            for (int n : imgs) xo.append("/Im").append(n).append(' ').append(n).append(" 0 R ");
            begin(pn);
            raw("<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595.28 841.89] /Resources << /Font << /F1 3 0 R /F2 4 0 R >> /XObject << " + xo + ">> >> /Contents " + cn + " 0 R >>");
            end();
            pages.add(pn);
            cs = null;
        }

        long close() throws IOException {
            finishPage();
            begin(1); raw("<< /Type /Catalog /Pages 2 0 R >>"); end();
            StringBuilder kids = new StringBuilder();
            for (int pn : pages) kids.append(pn).append(" 0 R ");
            begin(2); raw("<< /Type /Pages /Kids [" + kids + "] /Count " + pages.size() + " >>"); end();
            begin(3); raw("<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>"); end();
            begin(4); raw("<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica-Bold /Encoding /WinAnsiEncoding >>"); end();
            long xref = out.n;
            StringBuilder x = new StringBuilder("xref\n0 " + next + "\n0000000000 65535 f \n");
            for (int i = 1; i < next; i++) x.append(String.format(java.util.Locale.US, "%010d 00000 n \n", offs.get(i)));
            x.append("trailer\n<< /Size ").append(next).append(" /Root 1 0 R >>\nstartxref\n").append(xref).append("\n%%EOF\n");
            raw(x.toString());
            out.flush();
            return out.n;
        }
    }

    long writePdf(JSONObject spec, OutputStream dst) throws Exception {
        final Pdf p = new Pdf(dst);
        final float M = Pdf.M, CW = Pdf.CW, TW = Pdf.TW, PH = Pdf.PH;
        final JSONArray hd = spec.optJSONArray("headers");
        final String title = spec.optString("title", ""), sub = spec.optString("subtitle", "");
        Runnable header = () -> {
            float h = 22;
            for (int c = 0; c < 3; c++) {
                p.rect(M + c * CW, p.y, CW, h, "S");
                String t = hd != null ? hd.optString(c, "") : "";
                p.text(M + c * CW + (CW - textW(t, true, 10)) / 2f, p.y + 15, t, true, 10);
            }
            p.y += h;
        };
        java.util.function.Consumer<Boolean> newPage = first -> {
            try { p.finishPage(); } catch (IOException e) { throw new RuntimeException(e); }
            p.cs = new ByteArrayOutputStream();
            p.imgs = new java.util.ArrayList<>();
            p.y = M;
            p.c("0.5 w 0 G\n");
            if (first && !title.isEmpty()) {
                p.c("0 g\n"); p.text(M, p.y + 14, title, true, 14);
                p.c("0.33 g\n"); p.text(M, p.y + 28, sub, false, 9);
                p.y += 36;
            }
            p.c("0 g\n");
            header.run();
        };
        newPage.accept(true);
        JSONArray jobs = spec.getJSONArray("jobs");
        final float imgMaxW = CW - 8, imgMaxH = 241f, wideMaxH = 400f;
        for (int j = 0; j < jobs.length(); j++) {
            JSONObject job = jobs.getJSONObject(j);
            JSONArray rows = job.getJSONArray("rows");
            if (j > 0) newPage.accept(false);   // every job starts on its own page
            // prepare photos of the first row to know its height (caption stays with it)
            String area = job.optString("area", "");
            java.util.List<String> cap = wrap(job.optString("caption", ""), true, 9, TW - 8);
            float capH = cap.size() * 11 + 6, areaH = area.isEmpty() ? 0 : 20;
            for (int r = 0; r < rows.length(); r++) {
                JSONArray row = rows.getJSONArray(r);
                String wideId = row.optString(3, "");
                if (!wideId.isEmpty()) {
                    // one photo across the whole row (overall result), keeps its own shape
                    byte[] wj = null; int[] ww = new int[2]; float dw = TW - 8, dh = 30;
                    try {
                        wj = widePhotoFor(wideId, ww);
                        dh = dw * ww[1] / Math.max(1, ww[0]);
                        if (dh > wideMaxH) { dw = dw * wideMaxH / dh; dh = wideMaxH; }
                    } catch (Exception e) { wj = null; }
                    tick();
                    float rowH = dh + 6, need = rowH + (r == 0 ? capH + areaH : 0);
                    if (p.y + need > PH - M) newPage.accept(false);
                    if (r == 0) {
                        if (!area.isEmpty()) {
                            p.c("0.122 0.22 0.392 rg\n"); p.rect(M, p.y, TW, areaH, "f"); p.rect(M, p.y, TW, areaH, "S");
                            p.c("1 g\n"); p.text(M + 4, p.y + 14, area.toUpperCase(), true, 10); p.c("0 g\n");
                            p.y += areaH;
                        }
                        p.c("0.85 g\n"); p.rect(M, p.y, TW, capH, "f"); p.c("0 g\n"); p.rect(M, p.y, TW, capH, "S");
                        for (int k = 0; k < cap.size(); k++) p.text(M + 4, p.y + 12 + k * 11, cap.get(k), true, 9);
                        p.y += capH;
                    }
                    p.rect(M, p.y, TW, rowH, "S");
                    if (wj != null) {
                        int n = p.image(wj, ww[0], ww[1]);
                        p.imgs.add(n);
                        float ix = M + (TW - dw) / 2f, iy = p.y + 3;
                        p.c("q " + Pdf.f(dw) + " 0 0 " + Pdf.f(dh) + " " + Pdf.f(ix) + " " + Pdf.f(PH - iy - dh) + " cm /Im" + n + " Do Q\n");
                    } else {
                        p.c("0.7 0.23 0.17 rg\n"); p.text(M + 8, p.y + rowH / 2f, "photo missing", false, 8); p.c("0 g\n");
                    }
                    p.y += rowH;
                    continue;
                }
                byte[][] jp = new byte[3][]; int[][] wh = new int[3][]; float rowH = 30; boolean[] miss = new boolean[3];
                for (int c = 0; c < 3; c++) {
                    String id = row.optString(c, "");
                    if (id.isEmpty()) continue;
                    try {
                        wh[c] = new int[2];
                        jp[c] = photoFor(id, wh[c]);
                        float dw = imgMaxW, dh = dw * wh[c][1] / Math.max(1, wh[c][0]);
                        if (dh > imgMaxH) { dh = imgMaxH; }
                        rowH = Math.max(rowH, dh + 6);
                    } catch (Exception e) { miss[c] = true; jp[c] = null; }
                    tick();
                }
                float need = rowH + (r == 0 ? capH + areaH : 0);
                if (p.y + need > PH - M) newPage.accept(false);
                if (r == 0) {
                    if (!area.isEmpty()) {
                        p.c("0.122 0.22 0.392 rg\n"); p.rect(M, p.y, TW, areaH, "f"); p.rect(M, p.y, TW, areaH, "S");
                        p.c("1 g\n"); p.text(M + 4, p.y + 14, area.toUpperCase(), true, 10); p.c("0 g\n");
                        p.y += areaH;
                    }
                    p.c("0.85 g\n"); p.rect(M, p.y, TW, capH, "f"); p.c("0 g\n"); p.rect(M, p.y, TW, capH, "S");
                    for (int k = 0; k < cap.size(); k++) p.text(M + 4, p.y + 12 + k * 11, cap.get(k), true, 9);
                    p.y += capH;
                }
                for (int c = 0; c < 3; c++) {
                    float x0 = M + c * CW;
                    p.rect(x0, p.y, CW, rowH, "S");
                    if (jp[c] != null) {
                        int n = p.image(jp[c], wh[c][0], wh[c][1]);
                        p.imgs.add(n);
                        float dw = imgMaxW, dh = dw * wh[c][1] / Math.max(1, wh[c][0]);
                        if (dh > imgMaxH) { dw = dw * imgMaxH / dh; dh = imgMaxH; }
                        float ix = x0 + (CW - dw) / 2f, iy = p.y + (rowH - dh) / 2f;
                        p.c("q " + Pdf.f(dw) + " 0 0 " + Pdf.f(dh) + " " + Pdf.f(ix) + " " + Pdf.f(PH - iy - dh) + " cm /Im" + n + " Do Q\n");
                    } else if (miss[c]) {
                        p.c("0.7 0.23 0.17 rg\n"); p.text(x0 + 8, p.y + rowH / 2f, "photo missing", false, 8); p.c("0 g\n");
                    }
                }
                p.y += rowH;
            }
        }
        return p.close();
    }

    class Bridge extends EngineBridge {
        @JavascriptInterface
        public String photoData(String id) { return photoDataUrl(id); }

        @JavascriptInterface
        public void exportBackup(final String stateJson) { pool.execute(() -> doExportBackup(stateJson)); }

        @JavascriptInterface
        public void importBackup() { ui.post(() -> startImportBackup()); }

        @JavascriptInterface
        public void importReportPdf(final String area) { ui.post(() -> startImportPdf(area)); }

        @JavascriptInterface
        public String importStatus() { return importStatusJson(); }

        @JavascriptInterface
        public String importState() { return importStateJson(); }

        @JavascriptInterface
        public void importClear() {
            prefs.edit().remove("imp").apply();
            try { impState().delete(); } catch (Throwable ignored) { }
        }

        @JavascriptInterface
        public void savePhotoData(final String id, final String b64) { pool.execute(() -> saveEdited(id, b64, true)); }

        @JavascriptInterface
        public void renamePhotos(final String json) { pool.execute(() -> doRename(json, true)); }

        @JavascriptInterface
        public void deletePhotos(final String json) { ui.post(() -> deleteMany(json)); }

        /** namesJson: file names to use, in order (free boxes of one stage first, then new rows). */
        @JavascriptInterface
        public void pickPhotos(final String area, final String namesJson, final boolean multiple) {
            ui.post(() -> startPick(area, namesJson, multiple));
        }

        @JavascriptInterface
        public void buildReport(final String json) { pool.execute(() -> makeReport(json)); }

        @JavascriptInterface
        public void shareReport() {
            ui.post(() -> {
                if (lastReport == null) return;
                try {
                    Intent i = new Intent(Intent.ACTION_SEND);
                    i.setType(lastReportMime);
                    i.putExtra(Intent.EXTRA_STREAM, lastReport);
                    i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    startActivity(Intent.createChooser(i, "Send report"));
                } catch (Exception e) { js("toast('No app to send the file')"); }
            });
        }

        @JavascriptInterface
        public void openReport() {
            ui.post(() -> {
                if (lastReport == null) return;
                try {
                    Intent i = new Intent(Intent.ACTION_VIEW);
                    i.setDataAndType(lastReport, lastReportMime);
                    i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    startActivity(i);
                } catch (Exception e) { js("toast('No app to open .docx – use Send or copy it to the PC')"); }
            });
        }

        @JavascriptInterface
        public String listPhotos() {
            JSONArray arr = new JSONArray();
            String[] proj = {
                MediaStore.Images.Media._ID,
                MediaStore.Images.Media.DISPLAY_NAME,
                MediaStore.Images.Media.RELATIVE_PATH,
                MediaStore.Images.Media.DATE_TAKEN,
                MediaStore.Images.Media.DATE_ADDED
            };
            try (Cursor c = getContentResolver().query(EXT, proj,
                    MediaStore.Images.Media.RELATIVE_PATH + " LIKE ?", new String[]{ROOT + "%"}, null)) {
                while (c != null && c.moveToNext()) {
                    String rel = c.getString(2);
                    if (rel == null || rel.length() <= ROOT.length()) continue;
                    String area = rel.substring(ROOT.length());
                    if (area.endsWith("/")) area = area.substring(0, area.length() - 1);
                    if (area.isEmpty() || area.contains("/")) continue;
                    long date = c.getLong(3);
                    if (date == 0) date = c.getLong(4) * 1000L;
                    JSONObject o = new JSONObject();
                    o.put("id", String.valueOf(c.getLong(0)));
                    o.put("name", c.getString(1));
                    o.put("area", area);
                    o.put("date", date);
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
                    for (int k = 0; k < 80 && writing.contains(id); k++) sleep(150);   // camera still writing: wait, never show a half file
                    Bitmap b = null;
                    try { b = getContentResolver().loadThumbnail(u, new Size(400, 400), null); } catch (Exception ignored) { }
                    if (b == null || flat(b)) {   // missing or white: decode the photo itself
                        Bitmap d = decodeSmall(u, 400);
                        if (d != null) b = d;
                    }
                    if (b == null) throw new IllegalStateException("no picture");
                    ByteArrayOutputStream bo = new ByteArrayOutputStream();
                    b.compress(Bitmap.CompressFormat.JPEG, 75, bo);
                    data = "data:image/jpeg;base64," + Base64.encodeToString(bo.toByteArray(), Base64.NO_WRAP);
                } catch (Exception ignored) { }
                js("window.onThumb&&onThumb('" + id.replaceAll("[^0-9]", "") + "','" + data + "')");
            });
        }

        @JavascriptInterface
        public double jobBytes(String area, String base) { return MainActivity.this.jobBytes(area, base, null); }

        @JavascriptInterface
        public void takePhoto(final String area, final String fileName) {
            ui.post(() -> startCapture(area, fileName));
        }

        @JavascriptInterface
        public void openPhoto(final String id) {
            ui.post(() -> {
                try {
                    Intent i = new Intent(Intent.ACTION_VIEW);
                    i.setDataAndType(ContentUris.withAppendedId(EXT, Long.parseLong(id)), "image/*");
                    i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    startActivity(i);
                } catch (Exception e) {
                    js("toast('No gallery app found')");
                }
            });
        }

        @JavascriptInterface
        public void deletePhoto(final String id) {
            ui.post(() -> {
                Uri u = ContentUris.withAppendedId(EXT, Long.parseLong(id));
                try {
                    int n = getContentResolver().delete(u, null, null);
                    js("window.onDeleted&&onDeleted(" + (n > 0) + ")");
                } catch (SecurityException e) {
                    try {
                        IntentSender is;
                        if (Build.VERSION.SDK_INT >= 30) {
                            is = MediaStore.createDeleteRequest(getContentResolver(), Collections.singletonList(u)).getIntentSender();
                        } else if (e instanceof RecoverableSecurityException) {
                            is = ((RecoverableSecurityException) e).getUserAction().getActionIntent().getIntentSender();
                            pendingDelete = u;
                        } else {
                            throw e;
                        }
                        startIntentSenderForResult(is, REQ_DELETE, null, 0, 0, 0);
                    } catch (Exception x) {
                        js("window.onDeleted&&onDeleted(false)");
                    }
                }
            });
        }
    }
}
