package com.golos.roditeley;

import android.Manifest;
import android.app.Activity;
import android.app.PendingIntent;
import android.app.RecoverableSecurityException;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Intent;
import android.content.IntentSender;
import android.content.SharedPreferences;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.media.MediaPlayer;
import android.media.MediaRecorder;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;
import android.provider.Settings;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.Collections;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends EngineActivity {
    static final int REQ_MIC = 1, REQ_DELETE = 2, REQ_PERM = 3;
    static final String ROOT = "Music/Голос Родителей/";
    static final Uri AUD = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);

    SharedPreferences prefs;
    String[] pendingRec;
    Uri pendingDelete;

    MediaRecorder rec;
    ParcelFileDescriptor recPfd;
    Uri recUri;
    long recStart;

    MediaPlayer player;
    String playingId;

    volatile File incomingFile;
    volatile String incomingMime;

    @Override
    protected EngineBridge createBridge() { return new Bridge(); }

    @Override
    protected void configureWebView(WebSettings s) { s.setMediaPlaybackRequiresUserGesture(false); }

    @Override
    protected void onCreate(Bundle saved) {
        prefs = getSharedPreferences("golos", MODE_PRIVATE);
        super.onCreate(saved);
        cleanupPendingRec();

        String perm = Build.VERSION.SDK_INT >= 33 ? "android.permission.READ_MEDIA_AUDIO" : Manifest.permission.READ_EXTERNAL_STORAGE;
        if (checkSelfPermission(perm) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{perm}, REQ_PERM);
        }
        handleIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        handleIntent(intent);
    }

    @Override
    protected void onDestroy() {
        if (rec != null) finishRec(true);
        stopPlay();
        super.onDestroy();
    }

    void handleIntent(Intent intent) {
        if (intent == null) return;
        if (Intent.ACTION_SEND.equals(intent.getAction())) {
            Uri u = intent.getParcelableExtra(Intent.EXTRA_STREAM);
            if (u == null) return;
            String mime = intent.getType();
            try { String t = getContentResolver().getType(u); if (t != null) mime = t; } catch (Exception ignored) { }
            final String fm = mime;
            pool.execute(() -> cacheIncoming(u, fm));
        }
    }

    /* ---------- incoming voice from messengers ---------- */
    void cacheIncoming(Uri u, String mime) {
        try {
            File f = new File(getCacheDir(), "incoming.bin");
            try (InputStream in = getContentResolver().openInputStream(u); OutputStream out = new FileOutputStream(f)) {
                if (in == null) throw new Exception("empty");
                copy(in, out);
            }
            incomingFile = f;
            incomingMime = mime == null ? "audio/ogg" : mime;
            if (pageReady) js("window.onIncoming&&onIncoming()");
        } catch (Exception e) {
            js("window.toast&&toast('Не удалось принять файл')");
        }
    }

    static String extFor(String mime) {
        String m = mime == null ? "" : mime.toLowerCase(Locale.ROOT);
        if (m.contains("ogg") || m.contains("opus")) return "ogg";
        if (m.contains("mpeg") || m.contains("mp3")) return "mp3";
        if (m.contains("wav")) return "wav";
        if (m.contains("amr")) return "amr";
        if (m.contains("aac")) return "aac";
        return "m4a";
    }

    static String mimeFor(String ext) {
        switch (ext) {
            case "ogg": return "audio/ogg";
            case "mp3": return "audio/mpeg";
            case "wav": return "audio/x-wav";
            case "amr": return "audio/amr";
            case "aac": return "audio/aac";
            default: return "audio/mp4";
        }
    }

    void importIncoming(String person, String title) {
        File f = incomingFile;
        incomingFile = null;
        if (f == null || !f.exists()) { js("window.onRecDone&&onRecDone(false,'','Файл не найден')"); return; }
        Uri u = null;
        try {
            String ext = extFor(incomingMime);
            ContentValues v = new ContentValues();
            v.put(MediaStore.Audio.Media.DISPLAY_NAME, fileName(title, ext));
            v.put(MediaStore.Audio.Media.MIME_TYPE, mimeFor(ext));
            v.put(MediaStore.Audio.Media.RELATIVE_PATH, ROOT + safe(person) + "/");
            v.put(MediaStore.Audio.Media.TITLE, title);
            v.put(MediaStore.Audio.Media.IS_PENDING, 1);
            u = getContentResolver().insert(AUD, v);
            if (u == null) throw new Exception("Не удалось создать файл");
            try (InputStream in = new FileInputStream(f); OutputStream out = getContentResolver().openOutputStream(u)) {
                copy(in, out);
            }
            ContentValues done = new ContentValues();
            done.put(MediaStore.Audio.Media.IS_PENDING, 0);
            getContentResolver().update(u, done, null, null);
            f.delete();
            js("window.onRecDone&&onRecDone(true,'" + ContentUris.parseId(u) + "','')");
        } catch (Exception e) {
            if (u != null) deleteQuiet(u);
            js("window.onRecDone&&onRecDone(false,'','" + jsq(e.getMessage()) + "')");
        }
    }

    /* ---------- recording ---------- */
    static String safe(String s) {
        String r = s == null ? "" : s.replaceAll("[\\\\/:*?\"<>|\\n\\r]", " ").trim();
        return r.isEmpty() ? "Запись" : r;
    }

    static String fileName(String title, String ext) {
        String t = safe(title);
        if (t.length() > 60) t = t.substring(0, 60).trim();
        String d = new SimpleDateFormat("yyyy-MM-dd HH-mm-ss", Locale.ROOT).format(new Date());
        return d + " " + t + "." + ext;
    }

    void startRec(String person, String title) {
        if (rec != null) return;
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            pendingRec = new String[]{person, title};
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC);
            return;
        }
        try {
            ContentValues v = new ContentValues();
            v.put(MediaStore.Audio.Media.DISPLAY_NAME, fileName(title, "m4a"));
            v.put(MediaStore.Audio.Media.MIME_TYPE, "audio/mp4");
            v.put(MediaStore.Audio.Media.RELATIVE_PATH, ROOT + safe(person) + "/");
            v.put(MediaStore.Audio.Media.TITLE, title);
            v.put(MediaStore.Audio.Media.IS_PENDING, 1);
            recUri = getContentResolver().insert(AUD, v);
            if (recUri == null) throw new Exception("Не удалось создать файл");
            prefs.edit().putString("recPending", recUri.toString()).commit();
            recPfd = getContentResolver().openFileDescriptor(recUri, "rw");
            rec = Build.VERSION.SDK_INT >= 31 ? new MediaRecorder(this) : new MediaRecorder();
            rec.setAudioSource(MediaRecorder.AudioSource.MIC);
            rec.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
            rec.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
            rec.setAudioChannels(1);
            rec.setAudioSamplingRate(44100);
            rec.setAudioEncodingBitRate(96000);
            rec.setOutputFile(recPfd.getFileDescriptor());
            rec.prepare();
            rec.start();
            recStart = System.currentTimeMillis();
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            stopPlay();
            js("window.onRecState&&onRecState(true)");
        } catch (Exception e) {
            releaseRec();
            if (recUri != null) deleteQuiet(recUri);
            recUri = null;
            prefs.edit().remove("recPending").apply();
            js("window.onRecDone&&onRecDone(false,'','Не удалось начать запись')");
        }
    }

    void releaseRec() {
        if (rec != null) { try { rec.release(); } catch (Exception ignored) { } rec = null; }
        if (recPfd != null) { try { recPfd.close(); } catch (Exception ignored) { } recPfd = null; }
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    void finishRec(boolean keep) {
        if (rec == null) return;
        boolean ok = keep;
        try { rec.stop(); } catch (Exception e) { ok = false; }
        releaseRec();
        Uri u = recUri;
        recUri = null;
        prefs.edit().remove("recPending").apply();
        if (u == null) return;
        if (ok) {
            try {
                ContentValues v = new ContentValues();
                v.put(MediaStore.Audio.Media.IS_PENDING, 0);
                getContentResolver().update(u, v, null, null);
                js("window.onRecDone&&onRecDone(true,'" + ContentUris.parseId(u) + "','')");
                return;
            } catch (Exception ignored) { }
        }
        deleteQuiet(u);
        js("window.onRecDone&&onRecDone(false,'','" + (keep ? "Запись не сохранилась" : "") + "')");
    }

    /** App was killed while recording: the unfinished file cannot be played, remove it. */
    void cleanupPendingRec() {
        String p = prefs.getString("recPending", null);
        if (p == null) return;
        deleteQuiet(Uri.parse(p));
        prefs.edit().remove("recPending").apply();
    }

    /* ---------- playback ---------- */
    final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (player == null || playingId == null) return;
            try { js("window.onPlayPos&&onPlayPos('" + playingId + "'," + player.getCurrentPosition() + "," + player.getDuration() + ")"); } catch (Exception ignored) { }
            ui.postDelayed(this, 300);
        }
    };

    void play(String id) {
        stopPlay();
        try {
            player = new MediaPlayer();
            player.setDataSource(this, ContentUris.withAppendedId(AUD, Long.parseLong(id)));
            player.setOnCompletionListener(mp -> stopPlay());
            player.prepare();
            player.start();
            playingId = id;
            js("window.onPlay&&onPlay('" + id + "',true)");
            ui.post(tick);
        } catch (Exception e) {
            stopPlay();
            js("window.toast&&toast('Не удалось воспроизвести')");
        }
    }

    void stopPlay() {
        ui.removeCallbacks(tick);
        if (player != null) {
            try { player.stop(); } catch (Exception ignored) { }
            try { player.release(); } catch (Exception ignored) { }
            player = null;
        }
        if (playingId != null) {
            String p = playingId;
            playingId = null;
            js("window.onPlay&&onPlay('" + p + "',false)");
        }
    }

    static String jsq(String m) {
        return m == null ? "" : m.replace("\\", "\\\\").replace("'", "\\'").replace("\n", " ").replace("\r", " ");
    }

    static void copy(InputStream in, OutputStream out) throws Exception {
        byte[] buf = new byte[65536];
        int r;
        while ((r = in.read(buf)) > 0) out.write(buf, 0, r);
    }

    static String readAll(InputStream in) throws Exception {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        copy(in, bo);
        return bo.toString("UTF-8");
    }


    @Override
    public void onRequestPermissionsResult(int req, String[] p, int[] r) {
        if (req == REQ_MIC) {
            String[] pr = pendingRec;
            pendingRec = null;
            if (r.length > 0 && r[0] == PackageManager.PERMISSION_GRANTED && pr != null) startRec(pr[0], pr[1]);
            else js("window.onRecDone&&onRecDone(false,'','Нужно разрешение на микрофон')");
        } else {
            js("window.loadRecsAgain&&loadRecsAgain()");
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_DELETE) {
            boolean ok = res == RESULT_OK;
            if (ok && pendingDelete != null) {
                try { ok = getContentResolver().delete(pendingDelete, null, null) > 0; } catch (Exception e) { ok = false; }
            }
            pendingDelete = null;
            js("window.onDeleted&&onDeleted(" + ok + ")");
        }
    }

    void deleteQuiet(Uri u) {
        try { getContentResolver().delete(u, null, null); } catch (Exception ignored) { }
    }

    class Bridge extends EngineBridge {
        @JavascriptInterface
        public void ready() {
            ui.post(() -> {
                pageReady = true;
                if (incomingFile != null) js("window.onIncoming&&onIncoming()");
            });
        }

        @JavascriptInterface
        public void sendText(final String app, final String text) {
            ui.post(() -> {
                Intent i = new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text);
                String[] pkgs = "wa".equals(app) ? new String[]{"com.whatsapp", "com.whatsapp.w4b"} : new String[]{"org.telegram.messenger", "org.telegram.messenger.web", "org.thunderdog.challegram"};
                for (String p : pkgs) {
                    try { i.setPackage(p); startActivity(i); return; } catch (ActivityNotFoundException ignored) { }
                }
                i.setPackage(null);
                try { startActivity(Intent.createChooser(i, "Отправить вопрос")); } catch (Exception e) { js("toast('Нет приложения для отправки')"); }
            });
        }

        @JavascriptInterface
        public void copyText(final String text) {
            ui.post(() -> {
                ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("question", text));
            });
        }

        @JavascriptInterface
        public void startRec(final String person, final String title) { ui.post(() -> MainActivity.this.startRec(person, title)); }

        @JavascriptInterface
        public void stopRec(final boolean keep) { ui.post(() -> finishRec(keep)); }

        @JavascriptInterface
        public String listRecs(final String person) {
            JSONArray arr = new JSONArray();
            String[] proj = {
                MediaStore.Audio.Media._ID,
                MediaStore.Audio.Media.DISPLAY_NAME,
                MediaStore.Audio.Media.DATE_ADDED,
                MediaStore.Audio.Media.DURATION
            };
            try (Cursor c = getContentResolver().query(AUD, proj,
                    MediaStore.Audio.Media.RELATIVE_PATH + "=?", new String[]{ROOT + safe(person) + "/"},
                    MediaStore.Audio.Media.DATE_ADDED + " DESC")) {
                while (c != null && c.moveToNext()) {
                    JSONObject o = new JSONObject();
                    o.put("id", String.valueOf(c.getLong(0)));
                    o.put("name", c.getString(1));
                    o.put("date", c.getLong(2) * 1000L);
                    o.put("dur", c.getLong(3));
                    arr.put(o);
                }
            } catch (Exception ignored) { }
            return arr.toString();
        }

        @JavascriptInterface
        public void play(final String id) { ui.post(() -> MainActivity.this.play(id)); }

        @JavascriptInterface
        public void stopPlay() { ui.post(MainActivity.this::stopPlay); }

        @JavascriptInterface
        public void shareRec(final String id) {
            ui.post(() -> {
                try {
                    Uri u = ContentUris.withAppendedId(AUD, Long.parseLong(id));
                    String type = getContentResolver().getType(u);
                    Intent i = new Intent(Intent.ACTION_SEND);
                    i.setType(type == null ? "audio/*" : type);
                    i.putExtra(Intent.EXTRA_STREAM, u);
                    i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    startActivity(Intent.createChooser(i, "Поделиться записью"));
                } catch (Exception e) { js("toast('Не удалось поделиться')"); }
            });
        }

        @JavascriptInterface
        public void deleteRec(final String id) {
            ui.post(() -> {
                stopPlay();
                Uri u = ContentUris.withAppendedId(AUD, Long.parseLong(id));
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

        @JavascriptInterface
        public void importIncoming(final String person, final String title) { pool.execute(() -> MainActivity.this.importIncoming(person, title)); }

        @JavascriptInterface
        public void cancelIncoming() {
            File f = incomingFile;
            incomingFile = null;
            if (f != null) f.delete();
        }
    }
}
