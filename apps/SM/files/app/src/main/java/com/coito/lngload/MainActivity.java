package com.coito.lngload;

import android.content.ActivityNotFoundException;
import android.content.ContentValues;
import android.content.Intent;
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
 * LNG Loadicator: offline backup of the ship's ShipManager tank tables.
 * UI is assets/index.html (+ assets/ships.js with the tables).
 * Bridge: saveFile -> Download/LNG Loadicator/, openFile/shareFile for the last saved file,
 * pickFiles -> system file picker, contents returned to window.onFilesPicked(list).
 */
public class MainActivity extends EngineActivity {
    private static final int REQ_PICK = 7;
    private static final long MAX_FILE = 12L * 1024 * 1024;
    private Uri lastFile = null;
    private String lastMime = "application/pdf";

    @Override
    protected EngineBridge createBridge() { return new Bridge(); }

    class Bridge extends EngineBridge {
        @JavascriptInterface
        public void saveFile(final String name, final String mime, final String b64) {
            pool.execute(() -> writeDownload(name, mime, b64));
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
                } catch (ActivityNotFoundException e) {
                    js("window.toast&&toast(" + q("Нет приложения, чтобы открыть файл. Он лежит в Download/LNG Loadicator") + ")");
                }
            });
        }

        @JavascriptInterface
        public void shareFile() {
            ui.post(() -> {
                if (lastFile == null) return;
                try {
                    Intent i = new Intent(Intent.ACTION_SEND);
                    i.setType(lastMime);
                    i.putExtra(Intent.EXTRA_STREAM, lastFile);
                    i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    startActivity(Intent.createChooser(i, "Отправить файл"));
                } catch (Exception e) {
                    js("window.toast&&toast(" + q("Нет приложения, чтобы отправить файл") + ")");
                }
            });
        }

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
    }

    private void writeDownload(String name, String mime, String b64) {
        boolean ok = false;
        Uri out = null;
        try {
            byte[] data = Base64.decode(b64, Base64.DEFAULT);
            ContentValues v = new ContentValues();
            v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
            v.put(MediaStore.MediaColumns.MIME_TYPE, mime);
            v.put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/LNG Loadicator/");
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
        if (ok) { lastFile = out; lastMime = mime; }
        else if (out != null) { try { getContentResolver().delete(out, null, null); } catch (Exception ignored) { } }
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
                    JSONObject o = new JSONObject();
                    o.put("name", displayName(u));
                    byte[] b = readAll(u);
                    if (b == null) continue;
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
