package com.coito.pmspocket;

import android.content.ActivityNotFoundException;
import android.content.ContentValues;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.os.Environment;
import android.provider.Settings;
import android.util.Base64;
import android.webkit.JavascriptInterface;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * PMS Pocket: offline PMS planner fed by the VMA Lover export (pms_jobs.tsv + planner.json).
 * UI is assets/index.html. Bridge:
 *  pickFiles -> system file picker, contents to window.onFilesPicked([{name,b64}]);
 *  saveFile -> Download/PMS Pocket/ (backup), result to window.onFileSaved(ok,name);
 *  setDigests(json, hour, minute) -> morning notification texts per day (DigestReceiver shows them);
 *  askNotify / notifyAllowed -> Android 13+ notification permission;
 *  trelloTargets / shareTrello(subject, text, cls) -> Trello "Add card" (or the share sheet);
 *  autoAllowed / askAuto / scanDownloads(sinceMs) -> newest pms_jobs*.tsv / planner*.json in Download
 *    (incl. Bluetooth / Quick Share subfolders) newer than sinceMs, to window.onAutoFiles([{name,b64,mtime}]);
 *  a file opened or shared to the app (Bluetooth notification, My Files) goes to window.onFilesPicked.
 */
public class MainActivity extends EngineActivity {
    private static final int REQ_PICK = 7;
    private static final int REQ_NOTIFY = 9;
    private static final long MAX_FILE = 24L * 1024 * 1024;

    @Override
    protected EngineBridge createBridge() { return new Bridge(); }

    class Bridge extends EngineBridge {
        @JavascriptInterface
        public void pickFiles() {
            ui.post(() -> {
                Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                i.setType("*/*");
                i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                try {
                    startActivityForResult(i, REQ_PICK);
                } catch (ActivityNotFoundException e) {
                    js("window.onFilesPicked&&onFilesPicked([])");
                }
            });
        }

        @JavascriptInterface
        public void saveFile(final String name, final String mime, final String b64) {
            pool.execute(() -> writeDownload(name, mime, b64));
        }

        @JavascriptInterface
        public void setDigests(final String json, final int hour, final int minute) {
            SharedPreferences p = getSharedPreferences(DigestReceiver.PREFS, MODE_PRIVATE);
            p.edit().putString("digests", json == null ? "{}" : json)
                    .putInt("hour", hour).putInt("minute", minute).apply();
            DigestReceiver.schedule(MainActivity.this);
        }

        @JavascriptInterface
        public boolean notifyAllowed() {
            if (android.os.Build.VERSION.SDK_INT < 33) return true;
            return checkSelfPermission("android.permission.POST_NOTIFICATIONS") == android.content.pm.PackageManager.PERMISSION_GRANTED;
        }

        @JavascriptInterface
        public void askNotify() {
            ui.post(() -> {
                if (android.os.Build.VERSION.SDK_INT >= 33 && !notifyAllowed())
                    requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, REQ_NOTIFY);
                else js("window.onNotifyResult&&onNotifyResult(true)");
            });
        }

        @JavascriptInterface
        public boolean autoAllowed() {
            return android.os.Build.VERSION.SDK_INT >= 30 && Environment.isExternalStorageManager();
        }

        @JavascriptInterface
        public boolean autoSupported() { return android.os.Build.VERSION.SDK_INT >= 30; }

        @JavascriptInterface
        public void askAuto() {
            if (android.os.Build.VERSION.SDK_INT < 30) return;
            ui.post(() -> {
                try {
                    startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                            Uri.parse("package:" + getPackageName())));
                } catch (Exception e) {
                    try { startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)); }
                    catch (Exception ignored) { js("window.onAutoFiles&&onAutoFiles([])"); }
                }
            });
        }

        @JavascriptInterface
        public void scanDownloads(final String since) {
            pool.execute(() -> scan(since));
        }

        /** Trello's share targets in this phone ("Add card", "Add to card"...): [{cls,label}]. */
        @JavascriptInterface
        public String trelloTargets() {
            JSONArray a = new JSONArray();
            try {
                Intent t = new Intent(Intent.ACTION_SEND);
                t.setType("text/plain");
                t.setPackage("com.trello");
                android.content.pm.PackageManager pm = getPackageManager();
                for (android.content.pm.ResolveInfo r : pm.queryIntentActivities(t, 0)) {
                    JSONObject o = new JSONObject();
                    o.put("cls", r.activityInfo.name);
                    o.put("label", String.valueOf(r.loadLabel(pm)));
                    a.put(o);
                }
            } catch (Exception ignored) { }
            return a.toString();
        }

        /** Opens the chosen Trello target (cls) with the job filled in; Trello saves it offline. No Trello -> share sheet. */
        @JavascriptInterface
        public void shareTrello(final String subject, final String text, final String cls) {
            ui.post(() -> {
                Intent t = new Intent(Intent.ACTION_SEND);
                t.setType("text/plain");
                t.putExtra(Intent.EXTRA_SUBJECT, subject);
                t.putExtra(Intent.EXTRA_TITLE, subject);
                t.putExtra(Intent.EXTRA_TEXT, text);
                if (cls != null && cls.length() > 0) t.setClassName("com.trello", cls);
                else t.setPackage("com.trello");
                try {
                    startActivity(t);
                    js("window.onShared&&onShared(true,true)");
                } catch (Exception e) {
                    Intent i = new Intent(Intent.ACTION_SEND);
                    i.setType("text/plain");
                    i.putExtra(Intent.EXTRA_SUBJECT, subject);
                    i.putExtra(Intent.EXTRA_TEXT, text);
                    try {
                        startActivity(Intent.createChooser(i, "Send job to"));
                        js("window.onShared&&onShared(true,false)");
                    } catch (Exception e2) {
                        js("window.onShared&&onShared(false,false)");
                    }
                }
            });
        }

        @JavascriptInterface
        public void testDigest() {
            DigestReceiver.showToday(MainActivity.this, true);
        }
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] res) {
        if (req == REQ_NOTIFY) {
            boolean ok = res != null && res.length > 0 && res[0] == android.content.pm.PackageManager.PERMISSION_GRANTED;
            js("window.onNotifyResult&&onNotifyResult(" + ok + ")");
        }
    }

    private static final String[] SUBDIRS = {"", "Bluetooth", "Quick Share", "Nearby Share"};

    private void scan(String since) {
        long min = 0;
        try { min = (long) Double.parseDouble(since); } catch (Exception ignored) { }
        JSONArray arr = new JSONArray();
        if (android.os.Build.VERSION.SDK_INT >= 30 && Environment.isExternalStorageManager()) {
            File dl = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
            File root = Environment.getExternalStorageDirectory();
            java.util.List<File> dirs = new java.util.ArrayList<>();
            for (String d : SUBDIRS) dirs.add(d.isEmpty() ? dl : new File(dl, d));
            dirs.add(new File(root, "Bluetooth"));
            File tsv = null, pj = null;
            for (File d : dirs) {
                File[] list = d.listFiles();
                if (list == null) continue;
                for (File f : list) {
                    if (!f.isFile() || f.length() > MAX_FILE || f.lastModified() <= min) continue;
                    String n = f.getName().toLowerCase(java.util.Locale.ROOT);
                    if (n.startsWith("pms_jobs") && n.endsWith(".tsv")) {
                        if (tsv == null || f.lastModified() > tsv.lastModified()) tsv = f;
                    } else if (n.startsWith("planner") && n.endsWith(".json")) {
                        if (pj == null || f.lastModified() > pj.lastModified()) pj = f;
                    }
                }
            }
            for (File f : new File[]{tsv, pj}) {
                if (f == null) continue;
                try (InputStream in = new FileInputStream(f)) {
                    byte[] b = readStream(in);
                    if (b == null) continue;
                    JSONObject o = new JSONObject();
                    o.put("name", f.getName());
                    o.put("mtime", f.lastModified());
                    o.put("b64", Base64.encodeToString(b, Base64.NO_WRAP));
                    arr.put(o);
                } catch (Exception ignored) { }
            }
        }
        js("window.onAutoFiles&&onAutoFiles(" + arr.toString() + ")");
    }

    @Override
    protected void onPageReady() {
        handleOpen(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleOpen(intent);
    }

    /** A file opened from the Bluetooth notification / My Files, or shared to the app. */
    private void handleOpen(Intent in) {
        if (in == null || in.getBooleanExtra("pp_done", false)) return;
        String a = in.getAction();
        final java.util.List<Uri> uris = new java.util.ArrayList<>();
        if (Intent.ACTION_VIEW.equals(a) && in.getData() != null) uris.add(in.getData());
        else if (Intent.ACTION_SEND.equals(a)) {
            Uri u = in.getParcelableExtra(Intent.EXTRA_STREAM);
            if (u != null) uris.add(u);
        } else if (Intent.ACTION_SEND_MULTIPLE.equals(a)) {
            java.util.ArrayList<Uri> l = in.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            if (l != null) uris.addAll(l);
        }
        if (uris.isEmpty()) return;
        in.putExtra("pp_done", true);
        deliver(uris);
    }

    private void writeDownload(String name, String mime, String b64) {
        boolean ok = false;
        Uri out = null;
        try {
            byte[] data = Base64.decode(b64, Base64.DEFAULT);
            ContentValues v = new ContentValues();
            v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
            v.put(MediaStore.MediaColumns.MIME_TYPE, mime);
            v.put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/PMS Pocket/");
            v.put(MediaStore.MediaColumns.IS_PENDING, 1);
            out = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
            if (out != null) {
                try (OutputStream os = getContentResolver().openOutputStream(out)) {
                    if (os != null) { os.write(data); ok = true; }
                }
                ContentValues done = new ContentValues();
                done.put(MediaStore.MediaColumns.IS_PENDING, 0);
                getContentResolver().update(out, done, null, null);
            }
        } catch (Exception e) {
            ok = false;
        }
        if (!ok && out != null) { try { getContentResolver().delete(out, null, null); } catch (Exception ignored) { } }
        js("window.onFileSaved&&onFileSaved(" + ok + "," + q(name) + ")");
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != REQ_PICK) return;
        final java.util.List<Uri> uris = new java.util.ArrayList<>();
        if (res == RESULT_OK && data != null) {
            if (data.getClipData() != null) {
                for (int k = 0; k < data.getClipData().getItemCount(); k++) uris.add(data.getClipData().getItemAt(k).getUri());
            } else if (data.getData() != null) {
                uris.add(data.getData());
            }
        }
        deliver(uris);
    }

    private void deliver(final java.util.List<Uri> uris) {
        pool.execute(() -> {
            JSONArray arr = new JSONArray();
            for (Uri u : uris) {
                try {
                    byte[] b = readAll(u);
                    if (b == null) continue;
                    JSONObject o = new JSONObject();
                    o.put("name", displayName(u));
                    o.put("b64", Base64.encodeToString(b, Base64.NO_WRAP));
                    arr.put(o);
                } catch (Exception ignored) { }
            }
            js("window.onFilesPicked&&onFilesPicked(" + arr.toString() + ")");
        });
    }

    private String displayName(Uri u) {
        try (Cursor c = getContentResolver().query(u, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) return c.getString(0);
        } catch (Exception ignored) { }
        String s = u.getLastPathSegment();
        return s == null ? "file" : s;
    }

    private byte[] readAll(Uri u) {
        try (InputStream in = getContentResolver().openInputStream(u)) {
            if (in == null) return null;
            return readStream(in);
        } catch (Exception e) {
            return null;
        }
    }

    private byte[] readStream(InputStream in) {
        try {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[65536];
            int n;
            long total = 0;
            while ((n = in.read(buf)) > 0) {
                total += n;
                if (total > MAX_FILE) return null;
                bo.write(buf, 0, n);
            }
            return bo.toByteArray();
        } catch (Exception e) {
            return null;
        }
    }
}
