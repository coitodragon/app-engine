package com.coito.timer;

import android.content.ContentValues;
import android.content.Intent;
import android.database.Cursor;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Bundle;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.provider.Settings;
import android.util.Base64;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;

/** Interval timer: the page is index.html. Java adds the Russian voice (music is turned down while it speaks),
 *  keeps the screen on, hands the workout to TimerService when the app leaves the screen (other app, screen off),
 *  and saves/loads the backup copy (Download/Timer/). */
public class MainActivity extends EngineActivity {
    static final int REQ_PICK = 4;
    static final String OUT_DIR = "Download/Timer/";
    static final long MAX_PICK = 2L * 1024 * 1024;

    Voice voice;

    @Override
    protected EngineBridge createBridge() { return new Bridge(); }

    @Override
    protected void configureWebView(WebSettings s) { s.setMediaPlaybackRequiresUserGesture(false); }

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        setVolumeControlStream(AudioManager.STREAM_MUSIC);
        voice = new Voice(this);
    }

    /* The app leaves the screen: the service counts on, with sounds, voice and the floating circle. */
    @Override
    protected void onPause() {
        if (TimerService.inst != null) {
            if (voice != null) voice.stop();
            TimerService.takeover();
            js("window.toBg&&toBg()");
        }
        super.onPause();
    }

    /* Back on screen: the page continues from where the service is. */
    @Override
    protected void onResume() {
        super.onResume();
        if (TimerService.inst != null || TimerService.lastState != null) {
            String st = TimerService.giveBack();
            if (!st.isEmpty()) js("window.fromBg&&fromBg(" + st + ")");
        }
    }

    @Override
    protected void onDestroy() {
        if (voice != null) voice.shutdown();
        if (isFinishing()) TimerService.stop(this);
        super.onDestroy();
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != REQ_PICK || res != RESULT_OK || data == null || data.getData() == null) return;
        final Uri u = data.getData();
        pool.execute(() -> readPicked(u));
    }

    void readPicked(Uri u) {
        String name = "copy.json";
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
            js("window.onPicked&&onPicked(" + q(name) + "," + q(Base64.encodeToString(bo.toByteArray(), Base64.NO_WRAP)) + ")");
        } catch (Exception e) {
            js("window.onPicked&&onPicked(" + q("Не удалось прочитать файл: " + e.getMessage()) + ",'')");
        }
    }

    void saveCopy(String b64, String fileName) {
        Uri out = null;
        try {
            byte[] bytes = Base64.decode(b64, Base64.DEFAULT);
            String safe = fileName.replaceAll("[\\\\/:*?\"<>|]", "_");
            ContentValues v = new ContentValues();
            v.put(MediaStore.MediaColumns.DISPLAY_NAME, safe);
            v.put(MediaStore.MediaColumns.MIME_TYPE, "application/json");
            v.put(MediaStore.MediaColumns.RELATIVE_PATH, OUT_DIR);
            out = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
            if (out == null) throw new Exception("Cannot create file");
            try (OutputStream os = getContentResolver().openOutputStream(out)) {
                if (os == null) throw new Exception("Cannot write file");
                os.write(bytes);
            }
            String shown = safe;
            try (Cursor c = getContentResolver().query(out, new String[]{MediaStore.MediaColumns.DISPLAY_NAME}, null, null, null)) {
                if (c != null && c.moveToFirst() && c.getString(0) != null) shown = c.getString(0);
            } catch (Exception ignored) { }
            js("window.onSaved&&onSaved(true," + q(shown) + ")");
        } catch (Throwable e) {
            if (out != null) { try { getContentResolver().delete(out, null, null); } catch (Exception ignored) { } }
            js("window.onSaved&&onSaved(false," + q(e.getMessage()) + ")");
        }
    }

    class Bridge extends EngineBridge {
        @JavascriptInterface
        public void speak(final String text, final double rate, final double pitch) {
            if (voice != null) voice.speak(text, (float) rate, (float) pitch);
        }

        @JavascriptInterface
        public void stop() { if (voice != null) voice.stop(); }

        /** Plan + state of the running workout (at start and at every change). */
        @JavascriptInterface
        public void svcSync(final String json) { ui.post(() -> TimerService.sync(MainActivity.this, json)); }

        @JavascriptInterface
        public void svcStop() { ui.post(() -> TimerService.stop(MainActivity.this)); }

        @JavascriptInterface
        public boolean canOverlay() { return Settings.canDrawOverlays(MainActivity.this); }

        @JavascriptInterface
        public void askOverlay() {
            ui.post(() -> {
                try { startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName()))); }
                catch (Exception e) { js("window.Engine&&Engine.toast('Откройте Настройки → Приложения → Таймер → Поверх других приложений')"); }
            });
        }

        @JavascriptInterface
        public void askNotify() {
            ui.post(() -> {
                if (android.os.Build.VERSION.SDK_INT >= 33 && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != android.content.pm.PackageManager.PERMISSION_GRANTED)
                    requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 9);
            });
        }

        @JavascriptInterface
        public void exit() { ui.post(MainActivity.this::finish); }

        @JavascriptInterface
        public void keepScreen(final boolean on) {
            ui.post(() -> {
                if (on) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            });
        }

        @JavascriptInterface
        public void saveFile(final String b64, final String fileName) { pool.execute(() -> saveCopy(b64, fileName)); }

        @JavascriptInterface
        public void pickFile() {
            ui.post(() -> {
                try {
                    Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                    i.addCategory(Intent.CATEGORY_OPENABLE);
                    i.setType("*/*");
                    i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/json", "application/octet-stream", "text/plain"});
                    startActivityForResult(i, REQ_PICK);
                } catch (Exception e) { js("window.Engine&&Engine.toast('Нет программы для выбора файла')"); }
            });
        }
    }
}
