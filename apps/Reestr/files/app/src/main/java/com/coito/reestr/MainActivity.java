package com.coito.reestr;

import android.content.ClipData;
import android.content.ContentResolver;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import android.provider.OpenableColumns;
import android.webkit.JavascriptInterface;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Реестр: a board of real folders.
 * The user picks one folder once (Storage Access Framework, no special permissions);
 * its subfolders are the board's columns, their files are the cards.
 * Files shared from other apps ("Поделиться" → Реестр) are copied into the folder the user chooses.
 * The page is assets/index.html; this class is the bridge to the files.
 */
public class MainActivity extends EngineActivity {
    private static final int REQ_TREE = 1, REQ_ADD = 2;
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
            try {
                Uri u = DocumentsContract.renameDocument(getContentResolver(), doc(id), clean(name));
                return u == null ? id : DocumentsContract.getDocumentId(u);
            } catch (Exception e) {
                return "";
            }
        }

        @JavascriptInterface
        public boolean remove(String id) {
            try { return DocumentsContract.deleteDocument(getContentResolver(), doc(id)); } catch (Exception e) { return false; }
        }

        /** Moves a file or folder. Returns its new id, or "" on failure. */
        @JavascriptInterface
        public String move(String id, String from, String to, String name, String mime) {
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

        @JavascriptInterface
        public void open(String id, String mime) {
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(doc(id), mime == null || mime.isEmpty() ? "*/*" : mime);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            runOnUiThread(() -> {
                try { startActivity(Intent.createChooser(i, "Открыть с помощью")); } catch (Exception e) { toast("Нет приложения для этого файла"); }
            });
        }

        @JavascriptInterface
        public void share(String id, String mime) {
            Intent i = new Intent(Intent.ACTION_SEND);
            i.setType(mime == null || mime.isEmpty() ? "*/*" : mime);
            i.putExtra(Intent.EXTRA_STREAM, doc(id));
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
                    uris.add(doc(o.getString("id")));
                    String m = o.optString("mime", "");
                    if (m.isEmpty()) m = "*/*";
                    if (type == null) type = m;
                    else if (!type.equals(m)) type = type.split("/")[0].equals(m.split("/")[0]) ? type.split("/")[0] + "/*" : "*/*";
                }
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
