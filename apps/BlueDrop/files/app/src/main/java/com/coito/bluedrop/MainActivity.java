package com.coito.bluedrop;

import android.Manifest;
import android.app.DownloadManager;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothClass;
import android.bluetooth.BluetoothDevice;
import android.content.ClipData;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.webkit.JavascriptInterface;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * BlueDrop: files over Bluetooth between this phone and the user's own PC.
 * UI is assets/index.html; Bluetooth work is in BlueService (foreground, works with the screen off).
 */
public class MainActivity extends EngineActivity {
    private static final int REQ_PICK = 11, REQ_PERMS = 12, REQ_BT_ON = 13;
    private Store store;
    private final List<Uri> sharedLater = new ArrayList<>();

    @Override
    protected EngineBridge createBridge() { return new Bridge(); }

    @Override
    protected void onCreate(Bundle saved) {
        store = new Store(this);
        super.onCreate(saved);
        BlueService.listener = e -> js("window.onBD&&onBD(" + e.toString() + ")");
        takeShare(getIntent());
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        setIntent(i);
        takeShare(i);
    }

    @Override
    protected void onPageReady() {
        if (store.receive() && BlueService.hasBtPermission(this) && BlueService.instance == null && !store.peers().toString().equals("[]")) {
            try { BlueService.start(this, BlueService.A_START); } catch (Exception ignored) { }
        }
        flushShared();
    }

    @Override
    protected void onDestroy() {
        BlueService.listener = null;
        super.onDestroy();
    }

    /* ---------------- "Share -> BlueDrop" from other apps ---------------- */

    @SuppressWarnings("deprecation")
    private void takeShare(Intent i) {
        if (i == null) return;
        String a = i.getAction();
        if (!Intent.ACTION_SEND.equals(a) && !Intent.ACTION_SEND_MULTIPLE.equals(a)) return;
        List<Uri> uris = new ArrayList<>();
        ClipData cd = i.getClipData();
        if (cd != null) for (int k = 0; k < cd.getItemCount(); k++) if (cd.getItemAt(k).getUri() != null) uris.add(cd.getItemAt(k).getUri());
        if (uris.isEmpty()) {
            Uri one = i.getParcelableExtra(Intent.EXTRA_STREAM);
            if (one != null) uris.add(one);
            ArrayList<Uri> many = i.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            if (many != null) uris.addAll(many);
        }
        i.setAction(Intent.ACTION_MAIN);
        if (uris.isEmpty()) return;
        synchronized (sharedLater) { sharedLater.clear(); sharedLater.addAll(uris); }
        if (pageReady) flushShared();
    }

    private void flushShared() {
        List<Uri> u;
        synchronized (sharedLater) { u = new ArrayList<>(sharedLater); sharedLater.clear(); }
        if (u.isEmpty()) return;
        if (store.targetPeer() == null || !BlueService.hasBtPermission(this)) {
            js("window.onBD&&onBD({t:'error',code:'nopeer'})");
            return;
        }
        sendUris(u, "");
    }

    private void sendUris(List<Uri> uris, String peer) {
        Intent s = new Intent(BlueService.A_SEND);
        ClipData cd = ClipData.newRawUri("files", uris.get(0));
        for (int k = 1; k < uris.size(); k++) cd.addItem(new ClipData.Item(uris.get(k)));
        s.setClipData(cd);
        s.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        s.putExtra("peer", peer == null ? "" : peer);
        try { BlueService.start(this, s); } catch (Exception e) { js("window.onBD&&onBD({t:'error',code:'fgs'})"); }
    }

    /* ---------------- results ---------------- */

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_PICK) {
            List<Uri> uris = new ArrayList<>();
            if (res == RESULT_OK && data != null) {
                if (data.getClipData() != null) {
                    for (int k = 0; k < data.getClipData().getItemCount(); k++) uris.add(data.getClipData().getItemAt(k).getUri());
                } else if (data.getData() != null) uris.add(data.getData());
            }
            if (!uris.isEmpty()) sendUris(uris, pickPeer);
            else js("window.onBD&&onBD({t:'state'})");
        } else if (req == REQ_BT_ON) {
            js("window.onBD&&onBD({t:'state'})");
            if (store.receive() && store.targetPeer() != null) try { BlueService.start(this, BlueService.A_START); } catch (Exception ignored) { }
        }
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] res) {
        super.onRequestPermissionsResult(req, perms, res);
        js("window.onBD&&onBD({t:'state'})");
    }

    private String pickPeer = "";

    /* ---------------- bridge ---------------- */

    class Bridge extends EngineBridge {
        @JavascriptInterface
        public String state() {
            JSONObject o = new JSONObject();
            try {
                BluetoothAdapter ad = BlueService.adapter(MainActivity.this);
                boolean perm = BlueService.hasBtPermission(MainActivity.this);
                boolean notif = Build.VERSION.SDK_INT < 33 || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED;
                PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
                o.put("platform", "android");
                o.put("hasBt", ad != null);
                o.put("bt", ad != null && ad.isEnabled());
                o.put("perm", perm);
                o.put("notif", notif);
                o.put("battery", pm != null && pm.isIgnoringBatteryOptimizations(getPackageName()));
                o.put("receive", store.receive());
                o.put("service", BlueService.instance != null);
                o.put("listening", BlueService.instance != null && BlueService.listening);
                o.put("busy", BlueService.busy == null ? JSONObject.NULL : BlueService.busy);
                o.put("devices", store.peersPublic());
                JSONObject t = store.targetPeer();
                o.put("target", t == null ? "" : t.optString("id"));
                o.put("recent", store.recent());
                o.put("folder", BlueService.FOLDER);
                o.put("onboarded", store.onboarded());
                o.put("myId", store.myId());
            } catch (Exception ignored) { }
            return o.toString();
        }

        /** Devices already paired in Android Bluetooth settings (computers first). */
        @JavascriptInterface
        public String bonded() {
            JSONArray a = new JSONArray();
            try {
                BluetoothAdapter ad = BlueService.adapter(MainActivity.this);
                if (ad == null || !BlueService.hasBtPermission(MainActivity.this)) return "[]";
                JSONArray other = new JSONArray();
                for (BluetoothDevice d : ad.getBondedDevices()) {
                    String n = d.getName();
                    boolean pc = false;
                    try { pc = d.getBluetoothClass() != null && d.getBluetoothClass().getMajorDeviceClass() == BluetoothClass.Device.Major.COMPUTER; } catch (Exception ignored) { }
                    JSONObject o = new JSONObject().put("name", n == null ? d.getAddress() : n).put("addr", d.getAddress()).put("pc", pc);
                    if (pc) a.put(o); else other.put(o);
                }
                for (int i = 0; i < other.length(); i++) a.put(other.get(i));
            } catch (Exception ignored) { }
            return a.toString();
        }

        @JavascriptInterface
        public void askPerms() {
            ui.post(() -> {
                List<String> p = new ArrayList<>();
                if (Build.VERSION.SDK_INT >= 31) p.add(Manifest.permission.BLUETOOTH_CONNECT);
                if (Build.VERSION.SDK_INT >= 33) p.add(Manifest.permission.POST_NOTIFICATIONS);
                if (p.isEmpty()) { js("window.onBD&&onBD({t:'state'})"); return; }
                requestPermissions(p.toArray(new String[0]), REQ_PERMS);
            });
        }

        @JavascriptInterface
        public void appSettings() {
            ui.post(() -> {
                try { startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName()))); }
                catch (Exception ignored) { }
            });
        }

        @JavascriptInterface
        @SuppressWarnings("MissingPermission")
        public void btOn() {
            ui.post(() -> {
                try { startActivityForResult(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE), REQ_BT_ON); }
                catch (Exception e) { btSettings(); }
            });
        }

        @JavascriptInterface
        public void btSettings() {
            ui.post(() -> {
                try { startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS)); } catch (Exception ignored) { }
            });
        }

        @JavascriptInterface
        public void pair(final String addr, final String code) {
            Intent i = new Intent(BlueService.A_PAIR).putExtra("addr", addr).putExtra("code", code);
            ui.post(() -> {
                try { BlueService.start(MainActivity.this, i); } catch (Exception e) { js("window.onBD&&onBD({t:'error',code:'fgs'})"); }
            });
        }

        @JavascriptInterface
        public void pick(final String peer) {
            pickPeer = peer == null ? "" : peer;
            ui.post(() -> {
                Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                i.setType("*/*");
                i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                try { startActivityForResult(i, REQ_PICK); }
                catch (Exception e) { js("window.onBD&&onBD({t:'error',code:'picker'})"); }
            });
        }

        @JavascriptInterface
        public void pickPhotos(final String peer) {
            pickPeer = peer == null ? "" : peer;
            ui.post(() -> {
                Intent i = new Intent(Intent.ACTION_GET_CONTENT);
                i.setType("image/*");
                i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"image/*", "video/*"});
                i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                try { startActivityForResult(i, REQ_PICK); }
                catch (Exception e) { pick(peer); }
            });
        }

        @JavascriptInterface
        public void cancel() { ui.post(() -> { if (BlueService.instance != null) try { BlueService.start(MainActivity.this, BlueService.A_CANCEL); } catch (Exception ignored) { } }); }

        @JavascriptInterface
        public void check(final String peer) {
            ui.post(() -> {
                try { BlueService.start(MainActivity.this, new Intent(BlueService.A_CHECK).putExtra("peer", peer)); }
                catch (Exception e) { js("window.onBD&&onBD({t:'error',code:'fgs'})"); }
            });
        }

        @JavascriptInterface
        public void setReceive(final boolean on) {
            store.setReceive(on);
            ui.post(() -> {
                try {
                    if (on) BlueService.start(MainActivity.this, BlueService.A_START);
                    else if (BlueService.instance != null) BlueService.start(MainActivity.this, BlueService.A_STOP);
                } catch (Exception ignored) { }
                js("window.onBD&&onBD({t:'state'})");
            });
        }

        @JavascriptInterface
        public void setTarget(String id) { store.setTarget(id); }

        @JavascriptInterface
        public void forget(String id) { store.forget(id); BlueService.emitState(); }

        @JavascriptInterface
        public void setOnboarded() { store.setOnboarded(); }

        @JavascriptInterface
        public void clearRecent() { store.clearRecent(); }

        @JavascriptInterface
        public void openRecent(final int i) {
            JSONObject r = store.recent().optJSONObject(i);
            if (r == null || r.optString("uri").isEmpty()) return;
            final Uri u = Uri.parse(r.optString("uri"));
            final String mime = BlueService.mime(r.optString("name"));
            ui.post(() -> {
                try {
                    Intent v = new Intent(Intent.ACTION_VIEW).setDataAndType(u, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    startActivity(v);
                } catch (Exception e) {
                    js("window.onBD&&onBD({t:'error',code:'open'})");
                }
            });
        }

        @JavascriptInterface
        public void openFolder() {
            ui.post(() -> {
                try { startActivity(new Intent(DownloadManager.ACTION_VIEW_DOWNLOADS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); }
                catch (Exception e) { js("window.onBD&&onBD({t:'error',code:'open'})"); }
            });
        }

        /** Asks Android to stop putting BlueDrop to sleep (battery optimisation). */
        @JavascriptInterface
        @SuppressWarnings("BatteryLife")
        public void battery() {
            ui.post(() -> {
                try { startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + getPackageName()))); }
                catch (Exception e) {
                    try { startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)); } catch (Exception ignored) { }
                }
            });
        }

        @JavascriptInterface
        public String brand() { return Build.MANUFACTURER == null ? "" : Build.MANUFACTURER.toLowerCase(); }
    }
}
