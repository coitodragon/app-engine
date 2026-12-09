package com.coito.pmspocket;

import android.content.ActivityNotFoundException;
import android.content.ContentValues;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.util.Base64;
import android.webkit.JavascriptInterface;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * PMS Pocket: offline PMS planner fed by the VMA Lover export (pms_jobs.tsv + planner.json).
 * UI is assets/index.html. Bridge:
 *  pickFiles -> system file picker, contents to window.onFilesPicked([{name,b64}]);
 *  saveFile -> Download/PMS Pocket/ (backup), result to window.onFileSaved(ok,name);
 *  setDigests(json, hour, minute) -> morning notification texts per day (DigestReceiver shows them);
 *  askNotify / notifyAllowed -> Android 13+ notification permission.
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
