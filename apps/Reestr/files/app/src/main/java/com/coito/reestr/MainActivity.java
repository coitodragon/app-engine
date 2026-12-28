package com.coito.reestr;

import android.Manifest;
import android.content.ClipData;
import android.content.ContentUris;
import android.content.ContentResolver;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorSpace;
import android.graphics.ImageDecoder;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.provider.Settings;
import android.util.Base64;
import android.util.Size;
import android.webkit.JavascriptInterface;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URLConnection;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Реестр: find any file on the phone, and keep the important ones on a board of real folders.
 * "Найти" lists every file from Android's own index (needs "all files access"); files stay where they are.
 * The user picks one folder once (Storage Access Framework, no special permissions);
 * its subfolders are the board's columns, their files are the cards.
 * Files shared from other apps ("Поделиться" → Реестр) are copied into the folder the user chooses.
 * The page is assets/index.html; this class is the bridge to the files.
 */
public class MainActivity extends EngineActivity {
    private static final int REQ_TREE = 1, REQ_ADD = 2, REQ_STORAGE = 3;
    /** Pseudo folder id for the phone's Download folder; its files have ids "f:<absolute path>". */
    private static final String DL = "dl";
    private static final int FLAG_FROM_HISTORY = 0x00100000;
    private static final String[] COLS = {Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME,
            Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED};
    private static final String[] DEFAULT_DIRS = {"Входящие", "Проекты", "Учёба", "Личное", "Архив"};

    private SharedPreferences prefs;
    private volatile Uri tree;
    private final List<Uri> shared = new ArrayList<>();
    private String sharedText;
    private String addTarget;
    private boolean addMove;
    private final List<String> queued = new ArrayList<>();
    private final ExecutorService thumbs = Executors.newFixedThreadPool(3);
    private final AtomicBoolean indexing = new AtomicBoolean();
    private final AtomicBoolean squeezing = new AtomicBoolean();
    private volatile boolean squeezeStop;

    @Override
    protected void onCreate(Bundle saved) {
        prefs = getSharedPreferences("reestr", MODE_PRIVATE);
        String t = prefs.getString("tree", null);
        if (t != null) tree = Uri.parse(t);
        takeShares(getIntent());
        super.onCreate(saved);
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        if (takeShares(i)) call("window.onShare&&onShare()");
    }

    @Override
    protected void onDestroy() {
        thumbs.shutdownNow();
        super.onDestroy();
    }

    @Override
    protected EngineBridge createBridge() { return new Bridge(); }

    @Override
    protected void onPageReady() {
        synchronized (queued) {
            for (String s : queued) web.evaluateJavascript(s, null);
            queued.clear();
        }
    }

    private void call(String code) {
        if (pageReady) { js(code); return; }
        synchronized (queued) { queued.add(code); }
    }

    private void toast(String s) { call("window.Engine&&Engine.toast(" + q(s) + ")"); }

    /* ---------- files shared from other apps ---------- */
    @SuppressWarnings("deprecation")
    private boolean takeShares(Intent i) {
        if (i == null || (i.getFlags() & FLAG_FROM_HISTORY) != 0) return false;
        String a = i.getAction();
        if (!Intent.ACTION_SEND.equals(a) && !Intent.ACTION_SEND_MULTIPLE.equals(a)) return false;
        List<Uri> got = new ArrayList<>();
        ClipData c = i.getClipData();
        if (c != null) {
            for (int k = 0; k < c.getItemCount(); k++) {
                Uri u = c.getItemAt(k).getUri();
                if (u != null) got.add(u);
            }
        }
        if (got.isEmpty()) {
            Uri u = Build.VERSION.SDK_INT >= 33 ? i.getParcelableExtra(Intent.EXTRA_STREAM, Uri.class)
                    : (Uri) i.getParcelableExtra(Intent.EXTRA_STREAM);
            if (u != null) got.add(u);
        }
        String text = i.getStringExtra(Intent.EXTRA_TEXT);
        setIntent(new Intent(Intent.ACTION_MAIN));
        synchronized (shared) {
            shared.clear();
            shared.addAll(got);
            sharedText = got.isEmpty() && text != null && !text.trim().isEmpty() ? text : null;
            return !shared.isEmpty() || sharedText != null;
        }
    }

    /* ---------- documents ---------- */
    private Uri doc(String id) { return DocumentsContract.buildDocumentUriUsingTree(tree, id); }

    private String rootId() { return DocumentsContract.getTreeDocumentId(tree); }

    private JSONArray children(String id) throws Exception {
        JSONArray out = new JSONArray();
        // With "all files access" plain file listing is many times faster than the document provider.
        if (allFiles()) {
            File d = pathOfDoc(id);
            File[] fs = d == null ? null : d.listFiles();
            if (fs != null) {
                for (File f : fs) {
                    String did = docOfPath(f);
                    if (f.getName().startsWith(".") || did == null) continue;
                    boolean dir = f.isDirectory();
                    JSONObject o = new JSONObject();
                    o.put("id", did);
                    o.put("name", f.getName());
                    o.put("dir", dir);
                    o.put("mime", dir ? Document.MIME_TYPE_DIR : mimeOf(f.getName()));
                    o.put("size", dir ? 0 : f.length());
                    o.put("mod", f.lastModified());
                    out.put(o);
                }
                return out;
            }
        }
        Uri u = DocumentsContract.buildChildDocumentsUriUsingTree(tree, id);
        try (Cursor c = getContentResolver().query(u, COLS, null, null, null)) {
            if (c == null) throw new Exception("no access");
            while (c.moveToNext()) {
                String name = c.getString(1);
                if (name == null || name.startsWith(".")) continue;
                JSONObject o = new JSONObject();
                String mime = c.getString(2);
                o.put("id", c.getString(0));
                o.put("name", name);
                o.put("dir", Document.MIME_TYPE_DIR.equals(mime));
                o.put("mime", mime == null ? "" : mime);
                o.put("size", c.isNull(3) ? 0 : c.getLong(3));
                o.put("mod", c.isNull(4) ? 0 : c.getLong(4));
                out.put(o);
            }
        }
        return out;
    }

    private String nameOf(Uri u) {
        try (Cursor c = getContentResolver().query(u, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) return c.getString(0);
        } catch (Exception ignored) { }
        String s = u.getLastPathSegment();
        if (s == null) return "файл";
        int k = s.lastIndexOf('/');
        return k >= 0 ? s.substring(k + 1) : s;
    }

    private long sizeOf(Uri u) {
        try (Cursor c = getContentResolver().query(u, new String[]{OpenableColumns.SIZE}, null, null, null)) {
            if (c != null && c.moveToFirst() && !c.isNull(0)) return c.getLong(0);
        } catch (Exception ignored) { }
        return 0;
    }

    private Set<String> namesIn(String dirId) {
        Set<String> s = new HashSet<>();
        try {
            JSONArray a = children(dirId);
            for (int k = 0; k < a.length(); k++) s.add(a.getJSONObject(k).getString("name").toLowerCase());
        } catch (Exception ignored) { }
        return s;
    }

    /** "план.pdf" → "план (2).pdf" if the name is taken. */
    private static String unique(String name, Set<String> taken) {
        if (!taken.contains(name.toLowerCase())) return name;
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name, ext = dot > 0 ? name.substring(dot) : "";
        for (int n = 2; n < 1000; n++) {
            String s = base + " (" + n + ")" + ext;
            if (!taken.contains(s.toLowerCase())) return s;
        }
        return base + " " + System.currentTimeMillis() + ext;
    }

    private static String clean(String name) {
        String s = name == null ? "" : name.replaceAll("[\\\\/:*?\"<>|\\x00-\\x1f]", "_").trim();
        return s.isEmpty() ? "файл" : s;
    }

    /** Copies a stream into dirId under the given name. Returns the new document id or null. */
    private String copyInto(Uri src, String mime, String dirId, String name, Set<String> taken) {
        ContentResolver r = getContentResolver();
        String n = unique(clean(name), taken);
        Uri dst = null;
        try {
            if (mime == null || mime.isEmpty() || Document.MIME_TYPE_DIR.equals(mime)) mime = "application/octet-stream";
            dst = DocumentsContract.createDocument(r, doc(dirId), mime, n);
            if (dst == null) return null;
            try (InputStream in = r.openInputStream(src); OutputStream out = r.openOutputStream(dst, "w")) {
                if (in == null || out == null) throw new Exception("stream");
                byte[] b = new byte[65536];
                int k;
                while ((k = in.read(b)) > 0) out.write(b, 0, k);
            }
            taken.add(n.toLowerCase());
            return DocumentsContract.getDocumentId(dst);
        } catch (Exception e) {
            if (dst != null) try { DocumentsContract.deleteDocument(r, dst); } catch (Exception ignored) { }
            return null;
        }
    }

    private String writeText(String text, String dirId, String name, Set<String> taken) {
        ContentResolver r = getContentResolver();
        String n = unique(clean(name), taken);
        try {
            Uri dst = DocumentsContract.createDocument(r, doc(dirId), "text/plain", n);
            if (dst == null) return null;
            try (OutputStream out = r.openOutputStream(dst, "w")) {
                if (out == null) return null;
                out.write(text.getBytes("UTF-8"));
            }
            taken.add(n.toLowerCase());
            return DocumentsContract.getDocumentId(dst);
        } catch (Exception e) {
            return null;
        }
    }

    /** Default folders only in a completely empty folder: never inside someone else's folder (DCIM, Telegram...). */
    private void ensureDefaults() {
        try {
            if (children(rootId()).length() > 0) return;
            for (String d : DEFAULT_DIRS)
                DocumentsContract.createDocument(getContentResolver(), doc(rootId()), Document.MIME_TYPE_DIR, d);
        } catch (Exception ignored) { }
    }

    private void scanDir(String id, String path, int depth, JSONArray out) throws Exception {
        if (depth > 8 || out.length() > 5000) return;
        JSONArray a = children(id);
        for (int k = 0; k < a.length(); k++) {
            JSONObject o = a.getJSONObject(k);
            o.put("parent", id);
            o.put("path", path);
            out.put(o);
            if (o.getBoolean("dir"))
                scanDir(o.getString("id"), path.isEmpty() ? o.getString("name") : path + " › " + o.getString("name"), depth + 1, out);
        }
    }

    private void startPicker(Intent i, int req) {
        runOnUiThread(() -> {
            try { startActivityForResult(i, req); } catch (Exception e) { toast("Не удалось открыть выбор файлов"); }
        });
    }

    /* ---------- the phone's Download folder (needs "all files access", switched on by the user) ---------- */
    private boolean allFiles() {
        if (Build.VERSION.SDK_INT >= 30) return Environment.isExternalStorageManager();
        return checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
    }

    private static File dlDir() { return Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS); }

    /** "dl" = Download, "dl:<path>" = any folder of the phone's storage (to put a file back where it came from). */
    private static boolean isDl(String id) { return DL.equals(id) || (id != null && id.startsWith("dl:")); }

    private static File dlTarget(String id) {
        File d = dlDir();
        if (d == null || DL.equals(id)) return d;
        try {
            File t = new File(id.substring(3)).getCanonicalFile();
            return t.getPath().startsWith("/storage/") && t.isDirectory() ? t : null;
        } catch (Exception e) {
            return null;
        }
    }

    private static boolean isF(String id) { return id != null && id.startsWith("f:"); }

    private static File fileOf(String id) { return new File(id.substring(2)); }

    /** "primary:Documents/X" → /storage/emulated/0/Documents/X (main storage only). */
    private static File pathOfDoc(String docId) {
        if (docId == null) return null;
        int k = docId.indexOf(':');
        if (k < 0 || !"primary".equals(docId.substring(0, k))) return null;
        File base = Environment.getExternalStorageDirectory();
        return base == null ? null : new File(base, docId.substring(k + 1));
    }

    private static String docOfPath(File f) {
        File base = Environment.getExternalStorageDirectory();
        if (base == null) return null;
        String b = base.getAbsolutePath(), p = f.getAbsolutePath();
        return p.startsWith(b + "/") ? "primary:" + p.substring(b.length() + 1) : null;
    }

    private static boolean skipName(String n) {
        String l = n.toLowerCase();
        return n.startsWith(".") || l.endsWith(".crdownload") || l.endsWith(".part") || l.endsWith(".tmp") || l.endsWith(".download");
    }

    private static String mimeOf(String name) {
        String m = null;
        try { m = URLConnection.guessContentTypeFromName(name); } catch (Exception ignored) { }
        if (m == null) {
            String l = name.toLowerCase();
            if (l.endsWith(".docx")) m = "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
            else if (l.endsWith(".xlsx")) m = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
            else if (l.endsWith(".pptx")) m = "application/vnd.openxmlformats-officedocument.presentationml.presentation";
            else if (l.endsWith(".apk")) m = "application/vnd.android.package-archive";
            else if (l.endsWith(".heic")) m = "image/heic";
            else if (l.endsWith(".webp")) m = "image/webp";
            else if (l.endsWith(".mp4")) m = "video/mp4";
            else if (l.endsWith(".mov")) m = "video/quicktime";
            else if (l.endsWith(".mkv")) m = "video/x-matroska";
            else if (l.endsWith(".pdf")) m = "application/pdf";
            else if (l.endsWith(".doc")) m = "application/msword";
            else if (l.endsWith(".xls")) m = "application/vnd.ms-excel";
            else if (l.endsWith(".m4a")) m = "audio/mp4";
            else if (l.endsWith(".ogg") || l.endsWith(".opus")) m = "audio/ogg";
        }
        return m == null ? "application/octet-stream" : m;
    }

    private void addFiles(File dir, String sub, JSONArray out) throws Exception {
        File[] fs = dir.listFiles();
        if (fs == null) return;
        for (File f : fs) {
            if (!f.isFile() || skipName(f.getName())) continue;
            JSONObject o = new JSONObject();
            o.put("id", "f:" + f.getAbsolutePath());
            o.put("name", f.getName());
            o.put("dir", false);
            o.put("mime", mimeOf(f.getName()));
            o.put("size", f.length());
            o.put("mod", f.lastModified());
            o.put("sub", sub);
            out.put(o);
        }
    }

    /** Files in Download and its first-level subfolders (Download/Telegram...), newest first, at most 300. */
    private String downloadsJson() {
        JSONArray all = new JSONArray();
        try {
            File d = dlDir();
            if (d == null || !allFiles()) return "[]";
            addFiles(d, "", all);
            File[] subs = d.listFiles();
            if (subs != null) for (File x : subs) if (x.isDirectory() && !x.getName().startsWith(".")) addFiles(x, x.getName(), all);
            List<JSONObject> l = new ArrayList<>();
            for (int k = 0; k < all.length(); k++) l.add(all.getJSONObject(k));
            l.sort((a, b) -> Long.compare(b.optLong("mod"), a.optLong("mod")));
            JSONArray out = new JSONArray();
            for (int k = 0; k < l.size() && k < 300; k++) out.put(l.get(k));
            return out.toString();
        } catch (Exception e) {
            return "[]";
        }
    }

    private Set<String> namesIn(File dir) {
        Set<String> s = new HashSet<>();
        String[] n = dir.list();
        if (n != null) for (String x : n) s.add(x.toLowerCase());
        return s;
    }

    private void rescan(File... files) {
        List<String> p = new ArrayList<>();
        for (File f : files) if (f != null) p.add(f.getAbsolutePath());
        try { MediaScannerConnection.scanFile(this, p.toArray(new String[0]), null, null); } catch (Exception ignored) { }
    }

    /** Moves between the Download folder and the user's folder. Returns the new id or "". */
    private String moveFile(String id, String to, String name, String mime) {
        boolean toDl = isDl(to);
        File src = isF(id) ? fileOf(id) : pathOfDoc(id);
        File dstDir = toDl ? dlTarget(to) : pathOfDoc(to);
        if (toDl && dstDir == null) return "";
        // 1. same storage: a plain rename, instant, keeps the date
        if (allFiles() && src != null && dstDir != null && src.isFile() && dstDir.isDirectory()) {
            File dst = new File(dstDir, unique(clean(src.getName()), namesIn(dstDir)));
            if (src.renameTo(dst)) {
                rescan(src, dst);
                String nid = toDl ? "f:" + dst.getAbsolutePath() : docOfPath(dst);
                if (nid != null) return nid;
            }
        }
        // 2. otherwise copy, then delete the original
        try {
            if (isF(id) && !toDl) {
                File f = fileOf(id);
                String nid = copyInto(Uri.fromFile(f), mime, to, name, namesIn(to));
                if (nid == null) return "";
                if (f.delete()) rescan(f);
                return nid;
            }
            if (!isF(id) && toDl && dstDir != null) {
                File dst = new File(dstDir, unique(clean(name), namesIn(dstDir)));
                try (InputStream in = getContentResolver().openInputStream(doc(id)); OutputStream out = new FileOutputStream(dst)) {
                    if (in == null) return "";
                    byte[] b = new byte[65536];
                    int k;
                    while ((k = in.read(b)) > 0) out.write(b, 0, k);
                }
                DocumentsContract.deleteDocument(getContentResolver(), doc(id));
                rescan(dst);
                return "f:" + dst.getAbsolutePath();
            }
        } catch (Exception ignored) { }
        return "";
    }

    /** A content:// address other apps can open: the user's folder via the tree, Download files via MediaStore. */
    private Uri uriOf(String id) {
        if (!isF(id)) return doc(id);
        File f = fileOf(id);
        Uri base = MediaStore.Files.getContentUri("external");
        try (Cursor c = getContentResolver().query(base, new String[]{"_id"}, "_data=?", new String[]{f.getAbsolutePath()}, null)) {
            if (c != null && c.moveToFirst()) return ContentUris.withAppendedId(base, c.getLong(0));
        } catch (Exception ignored) { }
        rescan(f);
        return null;
    }

    /* ---------- every file on the phone ---------- */
    /**
     * Android's own file index, newest first, as {"base","full","dirs":[..],"rows":[[dir,name,size,seconds,mediaId],..]}.
     * Only names, sizes, dates and folders are read, never the contents.
     */
    private String indexJson(int max) {
        StringBuilder rows = new StringBuilder(1 << 16);
        Map<String, Integer> dirs = new LinkedHashMap<>();
        int n = 0;
        try (Cursor c = getContentResolver().query(MediaStore.Files.getContentUri("external"),
                new String[]{"_id", "_data", "_size", "date_modified", "mime_type"}, null, null, "date_modified DESC, _id DESC")) {
            if (c == null) return null;
            while (n < max && c.moveToNext()) {
                String p = c.getString(1);
                if (p == null || p.contains("/.")) continue;
                int k = p.lastIndexOf('/');
                String name = p.substring(k + 1), dir = k > 0 ? p.substring(0, k) : "/";
                if (name.isEmpty() || skipName(name)) continue;
                if (c.isNull(4) && new File(p).isDirectory()) continue;
                Integer d = dirs.get(dir);
                if (d == null) { d = dirs.size(); dirs.put(dir, d); }
                if (n++ > 0) rows.append(',');
                rows.append('[').append(d).append(',').append(q(name)).append(',').append(c.isNull(2) ? 0 : c.getLong(2))
                        .append(',').append(c.isNull(3) ? 0 : c.getLong(3)).append(',').append(c.getLong(0)).append(']');
            }
        } catch (Exception e) {
            return null;
        }
        StringBuilder ds = new StringBuilder();
        for (String d : dirs.keySet()) { if (ds.length() > 0) ds.append(','); ds.append(q(d)); }
        File base = Environment.getExternalStorageDirectory();
        return "{\"base\":" + q(base == null ? "" : base.getAbsolutePath()) + ",\"full\":" + (n < max || max >= MAX_INDEX)
                + ",\"dirs\":[" + ds + "],\"rows\":[" + rows + "]}";
    }

    private static final int MAX_INDEX = 60000;
    private volatile int lastIndex;

    /* ---------- smaller copies of photos ---------- */
    /** Small enough whether a KB is counted as 1000 or 1024 bytes. */
    private static final int SMALL = 200000;

    /**
     * The photo as a JPEG of at most SMALL bytes: the largest picture that still looks good at that size.
     * Rotation is applied, colours become sRGB; the place and other camera data are not copied.
     */
    private static byte[] squeeze(File f) throws Exception {
        for (int side = 1600; side >= 400; side = side * 4 / 5) {
            final int max = side;
            Bitmap b = ImageDecoder.decodeBitmap(ImageDecoder.createSource(f), (d, info, src) -> {
                int w = info.getSize().getWidth(), h = info.getSize().getHeight();
                float k = Math.min(1f, max / (float) Math.max(w, h));
                d.setTargetSize(Math.max(1, Math.round(w * k)), Math.max(1, Math.round(h * k)));
                d.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                d.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB));
            });
            if (b.hasAlpha()) {
                Bitmap w = Bitmap.createBitmap(b.getWidth(), b.getHeight(), Bitmap.Config.ARGB_8888);
                Canvas c = new Canvas(w);
                c.drawColor(0xFFFFFFFF);
                c.drawBitmap(b, 0, 0, null);
                b.recycle();
                b = w;
            }
            byte[] best = null;
            // Below quality 55 a smaller picture looks better than a blocky one; the last size takes anything.
            int lo = side * 4 / 5 >= 400 ? 55 : 10, hi = 90;
            while (lo <= hi) {
                int q = (lo + hi) / 2;
                ByteArrayOutputStream o = new ByteArrayOutputStream(1 << 18);
                b.compress(Bitmap.CompressFormat.JPEG, q, o);
                if (o.size() <= SMALL) { best = o.toByteArray(); lo = q + 1; } else hi = q - 1;
            }
            b.recycle();
            if (best != null) return best;
        }
        return null;
    }

    private void squeezeAll(JSONArray ids) throws Exception {
        File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "Сжатые");
        dir.mkdirs();
        JSONArray items = new JSONArray();
        List<String> made = new ArrayList<>();
        int bad = 0;
        for (int k = 0; k < ids.length() && !squeezeStop; k++) {
            call("window.onSqueezeStep&&onSqueezeStep(" + (k + 1) + "," + ids.length() + ")");
            File tmp = null;
            try {
                File f = fileOf(ids.getString(k));
                File out = f;
                if (f.length() > SMALL) {
                    String n = f.getName();
                    int dot = n.lastIndexOf('.');
                    if (dot > 0) n = n.substring(0, dot);
                    byte[] data = squeeze(f);
                    if (data == null) { bad++; continue; }
                    out = new File(dir, n + "_200kb.jpg");
                    for (int i = 2; out.exists(); i++) out = new File(dir, n + "_200kb (" + i + ").jpg");
                    tmp = new File(dir, "." + out.getName() + ".tmp");
                    try (OutputStream o = new FileOutputStream(tmp)) { o.write(data); }
                    if (!tmp.renameTo(out)) { bad++; tmp.delete(); continue; }
                    made.add(out.getAbsolutePath());
                }
                JSONObject o = new JSONObject();
                o.put("id", "f:" + out.getAbsolutePath());
                o.put("was", f.length());
                o.put("now", out.length());
                items.put(o);
            } catch (Throwable e) {
                if (tmp != null) tmp.delete();
                bad++;
            }
        }
        // Other apps get the copies through Android's index, so wait until they are in it.
        if (!made.isEmpty()) {
            CountDownLatch left = new CountDownLatch(made.size());
            MediaScannerConnection.scanFile(this, made.toArray(new String[0]), null, (path, uri) -> left.countDown());
            left.await(10, TimeUnit.SECONDS);
        }
        call("window.onSqueezed&&onSqueezed(" + items + "," + bad + "," + made.size() + "," + squeezeStop + ")");
    }

    /* ---------- bridge ---------- */
    class Bridge extends EngineBridge {
        /** {"id","name"} of the chosen folder, or "" if none / access lost. */
        @JavascriptInterface
        public String root() {
            if (tree == null) return "";
            try {
                children(rootId());
                JSONObject o = new JSONObject();
                o.put("id", rootId());
                o.put("name", nameOf(doc(rootId())));
                return o.toString();
            } catch (Exception e) {
                return "";
            }
        }

        @JavascriptInterface
        public void pickRoot() {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
            try {
                i.putExtra(DocumentsContract.EXTRA_INITIAL_URI,
                        DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:Documents"));
            } catch (Exception ignored) { }
            startPicker(i, REQ_TREE);
        }

        @JavascriptInterface
        public boolean allFilesOn() { return allFiles(); }

        /** Opens Android's "all files access" switch for this app (or the old storage permission on Android 10). */
        @JavascriptInterface
        public void askAllFiles() {
            runOnUiThread(() -> {
                if (Build.VERSION.SDK_INT >= 30) {
                    try {
                        startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + getPackageName())));
                    } catch (Exception e) {
                        try { startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)); } catch (Exception e2) { toast("Откройте Настройки → Приложения → Реестр → Доступ ко всем файлам"); }
                    }
                } else {
                    requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, REQ_STORAGE);
                }
            });
        }

        /** The list of all files, async → window.onIndex(obj). quick = first the newest 200, so the screen fills at once. */
        @JavascriptInterface
        public void index(final boolean quick) {
            if (!allFiles() || !indexing.compareAndSet(false, true)) return;
            pool.execute(() -> {
                try {
                    if (quick) { String a = indexJson(200); if (a != null) call("window.onIndex&&onIndex(" + a + ")"); }
                    String b = indexJson(MAX_INDEX);
                    // Nothing new since last time: the page keeps what it has and does no work.
                    if (b == null || b.hashCode() != lastIndex) call("window.onIndex&&onIndex(" + b + ")");
                    lastIndex = b == null ? 0 : b.hashCode();
                } finally {
                    indexing.set(false);
                }
            });
        }

        /** A small picture of a photo or video, async → window.onThumb(key, base64 jpeg or ""). */
        @JavascriptInterface
        public void thumb(final String key, final String mediaId, final boolean video, final int px) {
            try {
                thumbs.execute(() -> {
                    String out = "";
                    try {
                        Uri base = video ? MediaStore.Video.Media.EXTERNAL_CONTENT_URI : MediaStore.Images.Media.EXTERNAL_CONTENT_URI;
                        int s = Math.max(64, Math.min(px, 1280));
                        Bitmap b = getContentResolver().loadThumbnail(ContentUris.withAppendedId(base, Long.parseLong(mediaId)), new Size(s, s), null);
                        ByteArrayOutputStream o = new ByteArrayOutputStream();
                        b.compress(Bitmap.CompressFormat.JPEG, 82, o);
                        b.recycle();
                        out = Base64.encodeToString(o.toByteArray(), Base64.NO_WRAP);
                    } catch (Throwable ignored) { }
                    call("window.onThumb&&onThumb(" + q(key) + "," + q(out) + ")");
                });
            } catch (Exception ignored) { }
        }

        /** Makes copies of photos of at most 200 KB in Pictures/Сжатые, async → onSqueezeStep(k, n), then onSqueezed(items, bad, made, stopped). */
        @JavascriptInterface
        public boolean squeeze(String json) {
            if (!allFiles() || !squeezing.compareAndSet(false, true)) return false;
            squeezeStop = false;
            new Thread(() -> {
                try {
                    squeezeAll(new JSONArray(json));
                } catch (Throwable e) {
                    call("window.onSqueezed&&onSqueezed([],1,0,false)");
                } finally {
                    squeezing.set(false);
                }
            }).start();
            return true;
        }

        @JavascriptInterface
        public void squeezeCancel() { squeezeStop = true; }

        /** Copies a file of another app (a chat) into the user's folder; the original stays. Returns the new id or "". */
        @JavascriptInterface
        public String copy(String id, String to, String name) {
            if (!isF(id) || !allFiles()) return "";
            String nid = copyInto(Uri.fromFile(fileOf(id)), mimeOf(name), to, name, namesIn(to));
            if (nid == null) return "";
            File f = pathOfDoc(nid);
            if (f != null) rescan(f);
            return nid;
        }

        @JavascriptInterface
        public String downloads() { return downloadsJson(); }

        /** Children of a folder as JSON, or "null" on error. */
        @JavascriptInterface
        public String list(String id) {
            try { return children(id).toString(); } catch (Exception e) { return "null"; }
        }

        @JavascriptInterface
        public String mkdir(String parent, String name) {
            try {
                String n = unique(clean(name), namesIn(parent));
                Uri u = DocumentsContract.createDocument(getContentResolver(), doc(parent), Document.MIME_TYPE_DIR, n);
                return u == null ? "" : DocumentsContract.getDocumentId(u);
            } catch (Exception e) {
                return "";
            }
        }

        @JavascriptInterface
        public String rename(String id, String name) {
            if (isF(id)) {
                File f = fileOf(id), d = new File(f.getParentFile(), clean(name));
                if (d.exists() || !f.renameTo(d)) return "";
                rescan(f, d);
                return "f:" + d.getAbsolutePath();
            }
            try {
                Uri u = DocumentsContract.renameDocument(getContentResolver(), doc(id), clean(name));
                return u == null ? id : DocumentsContract.getDocumentId(u);
            } catch (Exception e) {
                return "";
            }
        }

        @JavascriptInterface
        public boolean remove(String id) {
            if (isF(id)) { File f = fileOf(id); boolean ok = f.delete(); if (ok) rescan(f); return ok; }
            try { return DocumentsContract.deleteDocument(getContentResolver(), doc(id)); } catch (Exception e) { return false; }
        }

        /** Moves a file or folder. Returns its new id, or "" on failure. */
        @JavascriptInterface
        public String move(String id, String from, String to, String name, String mime) {
            if (isF(id) || isDl(to)) return moveFile(id, to, name, mime);
            if (allFiles() && pathOfDoc(id) != null && pathOfDoc(id).isFile() && pathOfDoc(to) != null) {
                String quick = moveFile(id, to, name, mime);
                if (!quick.isEmpty()) return quick;
            }
            ContentResolver r = getContentResolver();
            try {
                Uri u = DocumentsContract.moveDocument(r, doc(id), doc(from), doc(to));
                if (u != null) return DocumentsContract.getDocumentId(u);
            } catch (Exception ignored) { }
            // Fallback for files: copy, then delete the original.
            if (Document.MIME_TYPE_DIR.equals(mime)) return "";
            String nid = copyInto(doc(id), mime, to, name, namesIn(to));
            if (nid == null) return "";
            try { DocumentsContract.deleteDocument(r, doc(id)); } catch (Exception ignored) { }
            return nid;
        }

        /** Opens a book in the built-in reader; an empty id opens the reader's library. */
        @JavascriptInterface
        public void read(String id, String name) {
            Intent i = new Intent(MainActivity.this, BookActivity.class);
            if (!id.isEmpty()) {
                File f = isF(id) ? fileOf(id) : allFiles() ? pathOfDoc(id) : null;
                if (f != null && f.canRead()) i.putExtra(BookActivity.PATH, f.getAbsolutePath()); else i.setData(uriOf(id));
                i.putExtra(BookActivity.NAME, name);
            }
            runOnUiThread(() -> {
                try { startActivity(i); } catch (Exception e) { toast("Не удалось открыть книгу"); }
            });
        }

        @JavascriptInterface
        public void open(String id, String mime) {
            if ((mime == null || mime.isEmpty()) && isF(id)) mime = mimeOf(fileOf(id).getName());
            Uri u = uriOf(id);
            if (u == null) { toast("Файл ещё индексируется, попробуйте через пару секунд"); return; }
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(u, mime == null || mime.isEmpty() ? "*/*" : mime);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            runOnUiThread(() -> {
                try { startActivity(Intent.createChooser(i, "Открыть с помощью")); } catch (Exception e) { toast("Нет приложения для этого файла"); }
            });
        }

        @JavascriptInterface
        public void share(String id, String mime) {
            if ((mime == null || mime.isEmpty()) && isF(id)) mime = mimeOf(fileOf(id).getName());
            Uri u = uriOf(id);
            if (u == null) { toast("Файл ещё индексируется, попробуйте через пару секунд"); return; }
            Intent i = new Intent(Intent.ACTION_SEND);
            i.setType(mime == null || mime.isEmpty() ? "*/*" : mime);
            i.putExtra(Intent.EXTRA_STREAM, u);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            runOnUiThread(() -> {
                try { startActivity(Intent.createChooser(i, "Отправить")); } catch (Exception e) { toast("Не удалось отправить"); }
            });
        }

        /** Sends several files at once: [{"id","mime"}]. */
        @JavascriptInterface
        public void shareMany(String json) {
            try {
                JSONArray a = new JSONArray(json);
                if (a.length() == 0) return;
                ArrayList<Uri> uris = new ArrayList<>();
                String type = null;
                for (int k = 0; k < a.length(); k++) {
                    JSONObject o = a.getJSONObject(k);
                    Uri u = uriOf(o.getString("id"));
                    if (u == null) continue;
                    uris.add(u);
                    String m = o.optString("mime", "");
                    if (m.isEmpty()) m = "*/*";
                    if (type == null) type = m;
                    else if (!type.equals(m)) type = type.split("/")[0].equals(m.split("/")[0]) ? type.split("/")[0] + "/*" : "*/*";
                }
                if (uris.isEmpty()) { toast("Файлы ещё индексируются, попробуйте через пару секунд"); return; }
                Intent i = new Intent(Intent.ACTION_SEND_MULTIPLE);
                i.setType(type);
                i.putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris);
                ClipData clip = ClipData.newRawUri("", uris.get(0));
                for (int k = 1; k < uris.size(); k++) clip.addItem(new ClipData.Item(uris.get(k)));
                i.setClipData(clip);
                i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                runOnUiThread(() -> {
                    try { startActivity(Intent.createChooser(i, "Отправить")); } catch (Exception e) { toast("Не удалось отправить"); }
                });
            } catch (Exception e) {
                toast("Не удалось отправить");
            }
        }

        /** Opens the system file picker; picked files are copied (or moved) into target. */
        @JavascriptInterface
        public void addFiles(String target, boolean move) {
            addTarget = target;
            addMove = move;
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            startPicker(i, REQ_ADD);
        }

        /** Files waiting from "Поделиться": [{"i","name","size"}] (a shared text comes as a .txt). */
        @JavascriptInterface
        public String shares() {
            JSONArray a = new JSONArray();
            try {
                synchronized (shared) {
                    for (int k = 0; k < shared.size(); k++) {
                        JSONObject o = new JSONObject();
                        o.put("i", k);
                        o.put("name", nameOf(shared.get(k)));
                        o.put("size", sizeOf(shared.get(k)));
                        a.put(o);
                    }
                    if (sharedText != null) {
                        JSONObject o = new JSONObject();
                        o.put("i", -1);
                        o.put("name", sharedText.startsWith("http") ? "ссылка.txt" : "заметка.txt");
                        o.put("size", sharedText.length());
                        a.put(o);
                    }
                }
            } catch (Exception ignored) { }
            return a.toString();
        }

        @JavascriptInterface
        public void saveShares(String target, String namesJson) {
            final List<Uri> list;
            final String text;
            synchronized (shared) {
                list = new ArrayList<>(shared);
                text = sharedText;
                shared.clear();
                sharedText = null;
            }
            pool.execute(() -> {
                int ok = 0, bad = 0;
                try {
                    JSONObject names = new JSONObject(namesJson);
                    Set<String> taken = namesIn(target);
                    for (int k = 0; k < list.size(); k++) {
                        Uri u = list.get(k);
                        String n = names.optString(String.valueOf(k), nameOf(u));
                        if (copyInto(u, getContentResolver().getType(u), target, n, taken) != null) ok++; else bad++;
                    }
                    if (text != null) {
                        if (writeText(text, target, names.optString("-1", "заметка.txt"), taken) != null) ok++; else bad++;
                    }
                } catch (Exception e) {
                    bad++;
                }
                call("window.onSharesSaved&&onSharesSaved(" + ok + "," + bad + ")");
            });
        }

        @JavascriptInterface
        public void dropShares() {
            synchronized (shared) { shared.clear(); sharedText = null; }
        }

        /** Every file and folder under the root, async → window.onScan(json). */
        @JavascriptInterface
        public void scan() {
            pool.execute(() -> {
                JSONArray out = new JSONArray();
                try { if (tree != null) scanDir(rootId(), "", 0, out); } catch (Exception ignored) { }
                call("window.onScan&&onScan(" + out + ")");
            });
        }
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] p, int[] g) {
        if (req == REQ_STORAGE) call("window.onResumeApp&&onResumeApp()");
    }

    /* ---------- picker results ---------- */
    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_TREE) {
            if (res != RESULT_OK || data == null || data.getData() == null) { call("window.onRoot&&onRoot(false)"); return; }
            Uri u = data.getData();
            try {
                getContentResolver().takePersistableUriPermission(u,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            } catch (Exception ignored) { }
            prefs.edit().putString("tree", u.toString()).apply();
            tree = u;
            pool.execute(() -> { ensureDefaults(); call("window.onRoot&&onRoot(true)"); });
        } else if (req == REQ_ADD) {
            if (res != RESULT_OK || data == null || tree == null) return;
            final List<Uri> got = new ArrayList<>();
            ClipData c = data.getClipData();
            if (c != null) for (int k = 0; k < c.getItemCount(); k++) { Uri u = c.getItemAt(k).getUri(); if (u != null) got.add(u); }
            if (got.isEmpty() && data.getData() != null) got.add(data.getData());
            final String target = addTarget;
            final boolean move = addMove;
            pool.execute(() -> {
                int ok = 0, bad = 0, kept = 0;
                Set<String> taken = namesIn(target);
                for (Uri u : got) {
                    if (copyInto(u, getContentResolver().getType(u), target, nameOf(u), taken) == null) { bad++; continue; }
                    ok++;
                    if (move) {
                        boolean del = false;
                        try { del = DocumentsContract.deleteDocument(getContentResolver(), u); } catch (Exception ignored) { }
                        if (!del) kept++;
                    }
                }
                call("window.onAdded&&onAdded(" + ok + "," + bad + "," + kept + "," + move + ")");
            });
        }
    }
}
