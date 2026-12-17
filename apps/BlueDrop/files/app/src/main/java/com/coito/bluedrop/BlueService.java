package com.coito.bluedrop;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothServerSocket;
import android.bluetooth.BluetoothSocket;
import android.content.ClipData;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.provider.Settings;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Foreground service (type connectedDevice). Keeps a Bluetooth RFCOMM server open, so the PC can send
 * files while the phone screen is off, and does every send/pair job. Only trusted PCs get in:
 * Proto.serverAccept closes unknown devices before any file data.
 */
public class BlueService extends Service {
    static final String A_START = "start", A_STOP = "stop", A_CANCEL = "cancel", A_SEND = "send",
            A_PAIR = "pair", A_CHECK = "check", A_FORGET = "forget";
    static final String CH_SERVICE = "service", CH_TRANSFER = "transfer", CH_DONE = "done";
    private static final int N_SERVICE = 1, N_DONE = 2;
    static final String FOLDER = "Download/BlueDrop/";

    /** The page listens here while the app is open. */
    interface Listener { void onEvent(JSONObject e); }
    static volatile Listener listener;
    static volatile BlueService instance;

    private Store store;
    private final ExecutorService jobs = Executors.newSingleThreadExecutor();
    private final ExecutorService incoming = Executors.newSingleThreadExecutor();
    private Thread server;
    private volatile boolean running;
    private volatile BluetoothServerSocket serverSocket;
    private volatile BluetoothSocket active;
    private volatile boolean cancel;
    private volatile int pending;
    private PowerManager.WakeLock wake;

    /** What is happening now (null = idle). */
    static volatile JSONObject busy;
    static volatile boolean listening;
    private long lastNote;

    /* ---------------- start helpers (from the activity / boot) ---------------- */

    static void start(Context c, Intent i) {
        i.setClass(c, BlueService.class);
        if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i); else c.startService(i);
    }

    static void start(Context c, String action) { start(c, new Intent(action)); }

    static boolean hasBtPermission(Context c) {
        return Build.VERSION.SDK_INT < 31 || c.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED;
    }

    static BluetoothAdapter adapter(Context c) {
        BluetoothManager m = (BluetoothManager) c.getSystemService(Context.BLUETOOTH_SERVICE);
        return m == null ? null : m.getAdapter();
    }

    /* ---------------- lifecycle ---------------- */

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        store = new Store(this);
        channels();
        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "BlueDrop:transfer");
        wake.setReferenceCounted(false);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (!goForeground()) return START_NOT_STICKY;
        String a = intent == null || intent.getAction() == null ? A_START : intent.getAction();
        if (!hasBtPermission(this)) { emitError("perm"); stopIfIdle(); return START_NOT_STICKY; }
        switch (a) {
            case A_STOP:
                store.setReceive(false);
                stopServer();
                stopIfIdle();
                break;
            case A_CANCEL:
                cancel = true;
                closeQuietly(active);
                break;
            case A_PAIR:
                queue(() -> doPair(intent.getStringExtra("addr"), intent.getStringExtra("code")));
                break;
            case A_CHECK:
                queue(() -> doCheck(intent.getStringExtra("peer")));
                break;
            case A_SEND: {
                List<Uri> uris = new ArrayList<>();
                ClipData cd = intent.getClipData();
                if (cd != null) for (int k = 0; k < cd.getItemCount(); k++) if (cd.getItemAt(k).getUri() != null) uris.add(cd.getItemAt(k).getUri());
                String peer = intent.getStringExtra("peer");
                if (!uris.isEmpty()) queue(() -> doSend(peer, uris));
                break;
            }
            default:
                break;
        }
        if (store.receive()) startServer();
        stopIfIdle();
        emitState();
        return store.receive() ? START_STICKY : START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        running = false;
        stopServer();
        jobs.shutdownNow();
        incoming.shutdownNow();
        releaseWake();
        instance = null;
        listening = false;
        busy = null;
        emitState();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent i) { return null; }

    private void queue(Runnable r) {
        synchronized (this) { pending++; }
        jobs.execute(() -> {
            try { r.run(); }
            finally {
                synchronized (BlueService.this) { pending--; }
                stopIfIdle();
            }
        });
    }

    /** Without "receive in background" the service ends when its jobs are done. */
    private void stopIfIdle() {
        synchronized (this) {
            if (store.receive() || pending > 0 || busy != null) return;
        }
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    /* ---------------- notifications ---------------- */

    private void channels() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        NotificationChannel s = new NotificationChannel(CH_SERVICE, "Работа в фоне", NotificationManager.IMPORTANCE_MIN);
        s.setDescription("Постоянное уведомление: BlueDrop ждёт файлы от ПК");
        s.setShowBadge(false);
        NotificationChannel t = new NotificationChannel(CH_TRANSFER, "Передача файлов", NotificationManager.IMPORTANCE_LOW);
        t.setDescription("Прогресс передачи и кнопка «Остановить»");
        t.setShowBadge(false);
        NotificationChannel d = new NotificationChannel(CH_DONE, "Файлы получены", NotificationManager.IMPORTANCE_DEFAULT);
        d.setDescription("Сообщение, когда файлы пришли с ПК");
        nm.createNotificationChannel(s);
        nm.createNotificationChannel(t);
        nm.createNotificationChannel(d);
    }

    private PendingIntent openApp() {
        Intent i = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return PendingIntent.getActivity(this, 0, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private PendingIntent serviceAction(String a, int req) {
        Intent i = new Intent(this, BlueService.class).setAction(a);
        return PendingIntent.getForegroundService(this, req, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    @SuppressWarnings("deprecation")
    private Notification serviceNote() {
        JSONObject b = busy;
        Notification.Builder nb;
        if (b != null) {
            long size = b.optLong("size"), done = b.optLong("done");
            int pct = size > 0 ? (int) (done * 100 / size) : 0;
            boolean in = "in".equals(b.optString("dir"));
            String title = (in ? "Приём с " : "Отправка на ") + b.optString("peer", "ПК");
            String text = b.optString("name") + (b.optInt("of") > 1 ? "  (" + b.optInt("n") + " из " + b.optInt("of") + ")" : "") + " · " + pct + " %";
            if ("connect".equals(b.optString("stage"))) { text = "Подключение…"; }
            nb = new Notification.Builder(this, CH_TRANSFER)
                    .setContentTitle(title).setContentText(text)
                    .setProgress(100, pct, "connect".equals(b.optString("stage")))
                    .addAction(0, "Остановить", serviceAction(A_CANCEL, 1));
        } else {
            JSONObject p = store.targetPeer();
            String text = listening ? "Ждёт файлы" + (p != null ? " от «" + p.optString("name") + "»" : "") + ". Можно гасить экран."
                    : "Bluetooth выключен — включите, чтобы принимать файлы";
            nb = new Notification.Builder(this, CH_SERVICE)
                    .setContentTitle("BlueDrop работает").setContentText(text)
                    .addAction(0, "Выключить приём", serviceAction(A_STOP, 2));
        }
        nb.setSmallIcon(R.drawable.ic_stat).setOngoing(true).setOnlyAlertOnce(true).setShowWhen(false)
                .setContentIntent(openApp()).setCategory(Notification.CATEGORY_SERVICE);
        if (Build.VERSION.SDK_INT >= 31) nb.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
        return nb.build();
    }

    private boolean goForeground() {
        try {
            if (Build.VERSION.SDK_INT >= 29) startForeground(N_SERVICE, serviceNote(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE);
            else startForeground(N_SERVICE, serviceNote());
            return true;
        } catch (Exception e) {
            // Android refused (no Bluetooth permission yet / background start): stop quietly
            emitError("fgs");
            stopSelf();
            return false;
        }
    }

    private void updateNote(boolean force) {
        long now = System.currentTimeMillis();
        if (!force && now - lastNote < 700) return;
        lastNote = now;
        try { getSystemService(NotificationManager.class).notify(N_SERVICE, serviceNote()); } catch (Exception ignored) { }
    }

    private void doneNote(String title, String text, Uri open, String mime) {
        PendingIntent pi = openApp();
        if (open != null) {
            Intent v = new Intent(Intent.ACTION_VIEW).setDataAndType(open, mime == null ? "*/*" : mime)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            pi = PendingIntent.getActivity(this, 3, v, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        }
        Notification n = new Notification.Builder(this, CH_DONE).setSmallIcon(R.drawable.ic_stat)
                .setContentTitle(title).setContentText(text).setAutoCancel(true).setContentIntent(pi).build();
        try { getSystemService(NotificationManager.class).notify(N_DONE, n); } catch (Exception ignored) { }
    }

    /* ---------------- events for the page ---------------- */

    private static void emit(JSONObject e) {
        Listener l = listener;
        if (l != null) l.onEvent(e);
    }

    static void emitState() { try { emit(new JSONObject().put("t", "state")); } catch (Exception ignored) { } }

    private void emitError(String code) { try { emit(new JSONObject().put("t", "error").put("code", code)); } catch (Exception ignored) { } }

    private void setBusy(String dir, String stage, String peer, String name, int n, int of, long done, long size) {
        try {
            busy = new JSONObject().put("dir", dir).put("stage", stage).put("peer", peer).put("name", name)
                    .put("n", n).put("of", of).put("done", done).put("size", size);
        } catch (Exception ignored) { }
        updateNote("connect".equals(stage) || done == 0 || done == size);
        try { emit(new JSONObject().put("t", "progress").put("busy", busy)); } catch (Exception ignored) { }
    }

    private void clearBusy() {
        busy = null;
        updateNote(true);
        emitState();
    }

    private void acquireWake() { try { wake.acquire(60 * 60 * 1000L); } catch (Exception ignored) { } }
    private void releaseWake() { try { if (wake != null && wake.isHeld()) wake.release(); } catch (Exception ignored) { } }

    /* ---------------- device name ---------------- */

    String myName() {
        String n = null;
        try { n = Settings.Global.getString(getContentResolver(), "device_name"); } catch (Exception ignored) { }
        if (n == null || n.trim().isEmpty()) n = Build.MANUFACTURER + " " + Build.MODEL;
        return n.trim();
    }

    /* ---------------- server: PC -> phone ---------------- */

    private synchronized void startServer() {
        if (running) return;
        running = true;
        server = new Thread(this::serverLoop, "BlueDrop-server");
        server.start();
    }

    private synchronized void stopServer() {
        running = false;
        listening = false;
        BluetoothServerSocket s = serverSocket;
        serverSocket = null;
        if (s != null) try { s.close(); } catch (IOException ignored) { }
        if (server != null) server.interrupt();
        server = null;
        updateNote(true);
    }

    private void serverLoop() {
        while (running) {
            BluetoothAdapter ad = adapter(this);
            try {
                if (ad == null || !ad.isEnabled()) throw new IOException("bt off");
                BluetoothServerSocket ss = ad.listenUsingRfcommWithServiceRecord(Proto.NAME, Proto.SERVICE);
                serverSocket = ss;
                if (!listening) { listening = true; updateNote(true); emitState(); }
                while (running) {
                    BluetoothSocket s = ss.accept();
                    incoming.execute(() -> handleIncoming(s));
                }
            } catch (IOException | SecurityException e) {
                if (listening) { listening = false; updateNote(true); emitState(); }
                BluetoothServerSocket ss = serverSocket;
                serverSocket = null;
                if (ss != null) try { ss.close(); } catch (IOException ignored) { }
                try { Thread.sleep(4000); } catch (InterruptedException ie) { return; }
            }
        }
    }

    private void handleIncoming(BluetoothSocket s) {
        String peerName = "ПК";
        int got = 0;
        String err = null;
        final Uri[] last = {null};
        final String[] lastMime = {null};
        boolean authed = false;
        acquireWake();
        try {
            Proto.Channel ch = Proto.serverAccept(s.getInputStream(), s.getOutputStream(), store.myId(), myName(), store::key);
            authed = true;
            String addr = "";
            try { addr = s.getRemoteDevice().getAddress(); } catch (SecurityException ignored) { }
            store.touchPeer(ch.peerId, addr);
            store.setCh(ch.peerId, ch.peerCh);
            JSONObject p = store.peer(ch.peerId);
            peerName = p != null ? p.optString("name") : ch.peerName;
            final String pn = peerName;
            active = s;
            cancel = false;
            final long[] t0 = {0};
            got = Proto.receiveFiles(ch, new MediaSink(pn, last, lastMime), (i, of, name, done, size) -> {
                long now = System.currentTimeMillis();
                if (done == 0 || done == size || now - t0[0] > 250) { t0[0] = now; setBusy("in", "data", pn, name, i + 1, of, done, size); }
                return !cancel;
            });
        } catch (Proto.ProtoException e) {
            err = e.code;
        } catch (Exception e) {
            err = "io";
        } finally {
            active = null;
            closeQuietly(s);
            releaseWake();
            clearBusy();
        }
        if (got > 0) {
            doneNote(got == 1 ? "Получен файл" : "Получено файлов: " + got, "От «" + peerName + "» · папка Download/BlueDrop",
                    got == 1 ? last[0] : null, lastMime[0]);
        }
        // strangers (unknown / wrong key / pairing attempt) are closed silently
        boolean stranger = !authed || "unknown".equals(err) || "nopair".equals(err) || "auth".equals(err) || "version".equals(err) || "proto".equals(err);
        if (!stranger && (err != null || got > 0)) emitDone("in", got, err);
    }

    private void emitDone(String dir, int count, String err) {
        try { emit(new JSONObject().put("t", "done").put("dir", dir).put("count", count).put("err", err == null ? "" : err)); }
        catch (Exception ignored) { }
    }

    /** Writes received files to Download/BlueDrop through MediaStore (no storage permission needed). */
    private class MediaSink implements Proto.Sink {
        final String peer;
        final Uri[] last;
        final String[] lastMime;
        Uri cur;
        String curName, curMime;
        long curSize;

        MediaSink(String peer, Uri[] last, String[] lastMime) { this.peer = peer; this.last = last; this.lastMime = lastMime; }

        @Override
        public OutputStream begin(String name, long size) throws IOException {
            curName = name;
            curSize = size;
            curMime = mime(name);
            ContentValues v = new ContentValues();
            v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
            v.put(MediaStore.MediaColumns.MIME_TYPE, curMime);
            v.put(MediaStore.MediaColumns.RELATIVE_PATH, FOLDER);
            v.put(MediaStore.MediaColumns.IS_PENDING, 1);
            cur = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
            if (cur == null) throw new IOException("insert");
            OutputStream os = getContentResolver().openOutputStream(cur);
            if (os == null) throw new IOException("open");
            return os;
        }

        @Override
        public void end(boolean ok) {
            if (cur == null) return;
            if (ok) {
                ContentValues done = new ContentValues();
                done.put(MediaStore.MediaColumns.IS_PENDING, 0);
                try { getContentResolver().update(cur, done, null, null); } catch (Exception ignored) { }
                String shown = curName;
                try (Cursor c = getContentResolver().query(cur, new String[]{MediaStore.MediaColumns.DISPLAY_NAME}, null, null, null)) {
                    if (c != null && c.moveToFirst() && c.getString(0) != null) shown = c.getString(0);
                } catch (Exception ignored) { }
                store.addRecent("in", shown, curSize, peer, cur.toString());
                last[0] = cur;
                lastMime[0] = curMime;
            } else {
                try { getContentResolver().delete(cur, null, null); } catch (Exception ignored) { }
            }
            cur = null;
        }
    }

    static String mime(String name) {
        String n = name.toLowerCase();
        int d = n.lastIndexOf('.');
        String ext = d >= 0 ? n.substring(d + 1) : "";
        String m = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
        return m == null ? "application/octet-stream" : m;
    }

    /* ---------------- client: phone -> PC ---------------- */

    private BluetoothSocket connect(String addr, int ch) throws IOException {
        BluetoothAdapter ad = adapter(this);
        if (ad == null || !ad.isEnabled()) throw new Proto.ProtoException("btoff");
        if (addr == null || !BluetoothAdapter.checkBluetoothAddress(addr)) throw new Proto.ProtoException("noaddr");
        try { ad.cancelDiscovery(); } catch (Exception ignored) { } // a running scan breaks RFCOMM connects
        BluetoothDevice d = ad.getRemoteDevice(addr);
        // 0: by service UUID (SDP lookup on the PC), secure.
        // 1-2: straight to the channel the PC told us (skips SDP, which some Windows PCs don't answer), secure / insecure.
        // 3: by UUID, insecure (some PC adapters refuse an extra auth request).
        // Our own pair key protects the data either way.
        int[] order = ch > 0 ? new int[]{0, 1, 2, 3} : new int[]{0, 3, 0};
        for (int k = 0; k < order.length; k++) {
            BluetoothSocket s;
            try {
                switch (order[k]) {
                    case 1: s = bySocketChannel(d, "createRfcommSocket", ch); break;
                    case 2: s = bySocketChannel(d, "createInsecureRfcommSocket", ch); break;
                    case 3: s = d.createInsecureRfcommSocketToServiceRecord(Proto.SERVICE); break;
                    default: s = d.createRfcommSocketToServiceRecord(Proto.SERVICE);
                }
            } catch (Exception e) { continue; }
            if (s == null) continue;
            active = s;
            try {
                s.connect();
                return s;
            } catch (IOException e) {
                closeQuietly(s);
                if (cancel) throw new Proto.ProtoException("cancel");
                try { Thread.sleep(800); } catch (InterruptedException ie) { break; }
            }
        }
        throw new Proto.ProtoException("offline");
    }

    /** Our own handshake on a connected socket (session or pairing). */
    private interface Shake<T> { T run(BluetoothSocket s) throws IOException; }

    /** Codes that are real answers from our PC (or a cancel): stop, don't search other channels. */
    private static boolean final_(String code) {
        return "cancel".equals(code) || "unknown".equals(code) || "auth".equals(code) || "version".equals(code)
                || "badcode".equals(code) || "locked".equals(code) || "nopair".equals(code);
    }

    /**
     * Connects to the PC and runs the handshake. If the PC can't be found by service UUID (Windows doesn't
     * always publish it) and its known channel doesn't work, tries channels 1-30 directly; only a channel
     * where our own handshake succeeds is used. found[0] = the channel that worked by direct search, else 0.
     */
    private <T> T reach(String addr, int known, Shake<T> shake, BluetoothSocket[] hold, int[] found) throws IOException {
        found[0] = 0;
        try {
            BluetoothSocket s = connect(addr, known);
            hold[0] = s;
            return guarded(s, 15000, () -> shake.run(s));
        } catch (Proto.ProtoException e) {
            if (final_(e.code)) throw e;
        } catch (IOException e) {
            // connected to something that is not our server (stale channel) - search below
        }
        closeQuietly(hold[0]);
        hold[0] = null;
        BluetoothDevice d = adapter(this).getRemoteDevice(addr);
        for (int c = 1; c <= 30; c++) {
            for (String m : new String[]{"createRfcommSocket", "createInsecureRfcommSocket"}) {
                if (cancel) throw new Proto.ProtoException("cancel");
                BluetoothSocket s;
                try {
                    s = bySocketChannel(d, m, c);
                    active = s;
                    s.connect();
                } catch (Exception e) {
                    closeQuietly(active);
                    continue;
                }
                try {
                    final BluetoothSocket fs = s;
                    T r = guarded(s, 4000, () -> shake.run(fs));
                    hold[0] = s;
                    found[0] = c;
                    return r;
                } catch (Proto.ProtoException e) {
                    closeQuietly(s);
                    if (final_(e.code)) throw e; // our PC answered (e.g. wrong code)
                    break;
                } catch (Exception e) {
                    closeQuietly(s);
                    break; // something answered on this channel but it isn't BlueDrop: next channel
                }
            }
        }
        throw new Proto.ProtoException("offline");
    }

    /** Connects to a trusted PC and opens an authenticated session. */
    private Proto.Channel session(JSONObject p, byte[] key, BluetoothSocket[] hold) throws IOException {
        String id = p.optString("id");
        int[] found = {0};
        Proto.Channel ch = reach(p.optString("addr"), p.optInt("ch", 0),
                s -> Proto.clientSession(s.getInputStream(), s.getOutputStream(), store.myId(), myName(), id, key), hold, found);
        store.setCh(id, found[0] > 0 ? found[0] : ch.peerCh);
        return ch;
    }

    private interface Opener<T> { T open() throws IOException; }

    /** Runs the handshake, closing the socket if the other side stays silent (a wrong service). */
    private static <T> T guarded(BluetoothSocket s, long ms, Opener<T> o) throws IOException {
        final boolean[] done = {false};
        Thread w = new Thread(() -> {
            try { Thread.sleep(ms); } catch (InterruptedException e) { return; }
            synchronized (done) { if (!done[0]) closeQuietly(s); }
        });
        w.setDaemon(true);
        w.start();
        try { return o.open(); }
        finally { synchronized (done) { done[0] = true; } w.interrupt(); }
    }

    private static BluetoothSocket bySocketChannel(BluetoothDevice d, String method, int ch) throws Exception {
        java.lang.reflect.Method m = d.getClass().getMethod(method, int.class);
        return (BluetoothSocket) m.invoke(d, ch);
    }

    private void doPair(String addr, String code) {
        BluetoothSocket s = null;
        cancel = false;
        JSONObject r = new JSONObject();
        acquireWake();
        try {
            setBusy("pair", "connect", "ПК", "", 0, 0, 0, 0);
            BluetoothSocket[] hold = new BluetoothSocket[1];
            int[] found = {0};
            Proto.Paired p;
            try {
                p = reach(addr, 0, x -> Proto.clientPair(x.getInputStream(), x.getOutputStream(), store.myId(), myName(), code), hold, found);
            } finally { s = hold[0]; }
            store.savePeer(p.peerId, p.peerName, addr, p.fp, p.key);
            store.setCh(p.peerId, found[0] > 0 ? found[0] : p.ch);
            r.put("t", "pair").put("ok", true).put("name", p.peerName).put("fp", p.fp);
        } catch (Proto.ProtoException e) {
            try { r.put("t", "pair").put("ok", false).put("code", e.code).put("left", e.left); } catch (Exception ignored) { }
        } catch (Exception e) {
            try { r.put("t", "pair").put("ok", false).put("code", "io"); } catch (Exception ignored) { }
        } finally {
            closeQuietly(s);
            active = null;
            releaseWake();
            clearBusy();
        }
        if (r.optBoolean("ok") && store.receive()) startServer();
        emit(r);
    }

    private void doCheck(String peerId) {
        JSONObject p = peerId == null || peerId.isEmpty() ? store.targetPeer() : store.peer(peerId);
        JSONObject r = new JSONObject();
        BluetoothSocket s = null;
        cancel = false;
        try {
            r.put("t", "check");
            if (p == null) throw new Proto.ProtoException("nopeer");
            setBusy("check", "connect", p.optString("name"), "", 0, 0, 0, 0);
            byte[] key = store.key(p.optString("id"));
            if (key == null) throw new Proto.ProtoException("nokey");
            BluetoothSocket[] hold = new BluetoothSocket[1];
            Proto.Channel ch;
            try { ch = session(p, key, hold); } finally { s = hold[0]; }
            ch.send("t", "bye");
            store.touchPeer(p.optString("id"), null);
            r.put("ok", true).put("name", p.optString("name"));
        } catch (Proto.ProtoException e) {
            try { r.put("ok", false).put("code", e.code); } catch (Exception ignored) { }
        } catch (Exception e) {
            try { r.put("ok", false).put("code", "io"); } catch (Exception ignored) { }
        } finally {
            closeQuietly(s);
            active = null;
            clearBusy();
        }
        emit(r);
    }

    /** A file picked on the phone. Size unknown -> copied to the app cache first. */
    private class UriSource implements Proto.Source {
        final Uri uri;
        String name;
        long size = -1;
        File temp;

        UriSource(Uri u) throws IOException {
            uri = u;
            name = "file";
            try (Cursor c = getContentResolver().query(u, new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE}, null, null, null)) {
                if (c != null && c.moveToFirst()) {
                    if (!c.isNull(0)) name = c.getString(0);
                    if (!c.isNull(1)) size = c.getLong(1);
                }
            } catch (Exception ignored) { }
            if (size < 0) {
                temp = File.createTempFile("send", ".bin", getCacheDir());
                try (InputStream in = getContentResolver().openInputStream(u); OutputStream os = new FileOutputStream(temp)) {
                    if (in == null) throw new IOException("open");
                    byte[] b = new byte[64 * 1024];
                    int r;
                    while ((r = in.read(b)) > 0) os.write(b, 0, r);
                }
                size = temp.length();
            }
            name = Proto.safeName(name);
        }

        public String name() { return name; }
        public long size() { return size; }
        public InputStream open() throws IOException {
            if (temp != null) return new FileInputStream(temp);
            InputStream in = getContentResolver().openInputStream(uri);
            if (in == null) throw new IOException("open");
            return in;
        }
        void cleanup() { if (temp != null) temp.delete(); }
    }

    private void doSend(String peerId, List<Uri> uris) {
        JSONObject p = peerId == null || peerId.isEmpty() ? store.targetPeer() : store.peer(peerId);
        List<UriSource> files = new ArrayList<>();
        String err = null;
        int sent = 0;
        BluetoothSocket s = null;
        cancel = false;
        acquireWake();
        try {
            if (p == null) throw new Proto.ProtoException("nopeer");
            String pn = p.optString("name");
            setBusy("out", "connect", pn, "", 0, uris.size(), 0, 0);
            for (Uri u : uris) files.add(new UriSource(u));
            byte[] key = store.key(p.optString("id"));
            if (key == null) throw new Proto.ProtoException("nokey");
            BluetoothSocket[] hold = new BluetoothSocket[1];
            Proto.Channel ch;
            try { ch = session(p, key, hold); } finally { s = hold[0]; }
            final long[] t0 = {0};
            final int[] doneFiles = {0};
            Proto.sendFiles(ch, files, (i, of, name, done, size) -> {
                long now = System.currentTimeMillis();
                if (done == 0 || done == size || now - t0[0] > 250) { t0[0] = now; setBusy("out", "data", pn, name, i + 1, of, done, size); }
                if (done == size) doneFiles[0] = i + 1;
                return !cancel;
            });
            sent = files.size();
            for (UriSource f : files) store.addRecent("out", f.name, f.size, pn, f.uri.toString());
            store.touchPeer(p.optString("id"), null);
        } catch (Proto.ProtoException e) {
            err = e.code;
        } catch (SecurityException e) {
            err = "perm";
        } catch (Exception e) {
            err = "io";
        } finally {
            for (UriSource f : files) f.cleanup();
            closeQuietly(s);
            active = null;
            releaseWake();
            clearBusy();
        }
        emitDone("out", sent, err);
    }

    private static void closeQuietly(BluetoothSocket s) {
        if (s != null) try { s.close(); } catch (Exception ignored) { }
    }
}
