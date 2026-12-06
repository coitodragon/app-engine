package com.coito.timer;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.drawable.Icon;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Keeps the workout going when the app is not on screen (other app, Spotify, screen off).
 * The page sends the plan and state (svcSync) at start and at every change; while the app is visible the
 * service is silent and only shows the notification. When the app leaves the screen the service takes over:
 * beeps, voice (music is turned down), vibration, notification with a countdown and a floating circle.
 */
public class TimerService extends Service {
    static final String CH = "timer", A_TOGGLE = "toggle", A_STOP = "stop";
    static final int NID = 7;
    static volatile TimerService inst;
    static volatile String pending;      // state sent before the service was up
    static volatile String lastState;    // what the page gets back when it returns

    final Handler h = new Handler(Looper.getMainLooper());
    String[] type = new String[0], label = new String[0], say = new String[0];
    int[] dur = new int[0], rnd = new int[0], set = new int[0];
    int n, rounds = 1, sets = 1, i, lastSec = -1;
    String title = "Тренировка", doneSay = "", style = "hype";
    boolean snd = true, vib = true, voiceNums = true, phase = true, bubbleOn = true;
    long endAt, pausedRem;
    boolean running, done, active; // active = the service gives the cues (app not on screen)
    Voice voice;
    ToneGenerator tg;
    PowerManager.WakeLock wl;
    WindowManager wm;
    Bubble bubble;
    WindowManager.LayoutParams lp;

    /* ---------- called from the page through MainActivity ---------- */
    static void sync(Context c, String json) {
        TimerService s = inst;
        if (s != null) { s.h.post(() -> s.apply(json)); return; }
        pending = json;
        lastState = null;
        Intent it = new Intent(c, TimerService.class);
        if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(it); else c.startService(it);
    }

    static void stop(Context c) {
        pending = null;
        lastState = null;
        c.stopService(new Intent(c, TimerService.class));
    }

    /** App left the screen. */
    static void takeover() { TimerService s = inst; if (s != null) s.h.post(s::goActive); }

    /** App is back: the service goes quiet and returns where the workout is. */
    static String giveBack() {
        TimerService s = inst;
        if (s == null) return lastState == null ? "" : lastState;
        s.goQuiet();
        return s.state().toString();
    }

    /* ---------- lifecycle ---------- */
    @Override public IBinder onBind(Intent i) { return null; }

    @Override
    public void onCreate() {
        super.onCreate();
        inst = this;
        voice = new Voice(this);
        try { tg = new ToneGenerator(AudioManager.STREAM_MUSIC, 100); } catch (Exception e) { tg = null; }
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        NotificationManager nm = getSystemService(NotificationManager.class);
        NotificationChannel ch = new NotificationChannel(CH, "Таймер", NotificationManager.IMPORTANCE_LOW);
        ch.setShowBadge(false);
        nm.createNotificationChannel(ch);
    }

    @Override
    public int onStartCommand(Intent it, int flags, int id) {
        String a = it == null ? null : it.getAction();
        if (A_TOGGLE.equals(a)) { toggle(); }
        else if (A_STOP.equals(a)) { stopSelf(); return START_NOT_STICKY; }
        else if (pending != null) { apply(pending); pending = null; }
        foreground();
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        h.removeCallbacksAndMessages(null);
        hideBubble();
        if (voice != null) voice.shutdown();
        if (tg != null) tg.release();
        lock(false);
        if (inst == this) inst = null;
        super.onDestroy();
    }

    /* ---------- state ---------- */
    void apply(String json) {
        try {
            JSONObject o = new JSONObject(json);
            JSONArray P = o.getJSONArray("P"), L = o.getJSONArray("L"), S = o.getJSONArray("S");
            n = P.length();
            type = new String[n]; label = new String[n]; say = new String[n];
            dur = new int[n]; rnd = new int[n]; set = new int[n];
            for (int k = 0; k < n; k++) {
                JSONArray p = P.getJSONArray(k);
                type[k] = p.getString(0); dur[k] = p.getInt(1); rnd[k] = p.getInt(2); set[k] = p.getInt(3);
                label[k] = L.optString(k, ""); say[k] = S.optString(k, "");
            }
            i = Math.max(0, Math.min(n - 1, o.getInt("i")));
            long rem = o.getLong("rem");
            running = o.getBoolean("running");
            done = false;
            if (running) endAt = SystemClock.elapsedRealtime() + rem; else pausedRem = rem;
            rounds = o.optInt("rounds", 1); sets = o.optInt("sets", 1);
            title = o.optString("title", "Тренировка"); doneSay = o.optString("doneSay", "");
            JSONObject op = o.optJSONObject("o");
            if (op != null) {
                snd = op.optBoolean("snd", true); vib = op.optBoolean("vib", true); voiceNums = op.optBoolean("voice", true);
                phase = op.optBoolean("phase", true); bubbleOn = op.optBoolean("bubble", true); style = op.optString("style", "hype");
            }
            lastSec = -1;
            foreground();
            if (active) { showBubble(); loop(); }
        } catch (Exception ignored) { }
    }

    JSONObject state() {
        JSONObject o = new JSONObject();
        try {
            o.put("i", i);
            o.put("rem", Math.max(0, remaining()));
            o.put("running", running && !done);
            o.put("done", done);
        } catch (Exception ignored) { }
        return o;
    }

    long remaining() { return running ? endAt - SystemClock.elapsedRealtime() : pausedRem; }

    void goActive() {
        if (n == 0) return;
        active = true;
        lock(true);
        lastSec = (int) Math.ceil(remaining() / 1000.0);
        showBubble();
        loop();
    }

    void goQuiet() {
        active = false;
        h.removeCallbacksAndMessages(null);
        if (voice != null) voice.stop();
        hideBubble();
        lock(false);
        lastState = state().toString();
        if (done) h.post(this::stopSelf);
    }

    void toggle() {
        if (done || n == 0) return;
        if (running) { pausedRem = Math.max(0, endAt - SystemClock.elapsedRealtime()); running = false; if (voice != null) voice.stop(); }
        else { endAt = SystemClock.elapsedRealtime() + pausedRem; running = true; lastSec = (int) Math.ceil(pausedRem / 1000.0); }
        lastState = state().toString();
        foreground();
        if (bubble != null) bubble.invalidate();
        if (active) loop();
    }

    /* ---------- the clock (only while active) ---------- */
    final Runnable tick = this::tick;

    void loop() { h.removeCallbacks(tick); h.post(tick); }

    void tick() {
        if (!active) return;
        if (running && !done) {
            long rem = endAt - SystemClock.elapsedRealtime();
            while (rem <= 0 && !done) {
                long base = endAt;
                i++;
                if (i >= n) { finish(); break; }
                endAt = base + dur[i] * 1000L;
                lastSec = -1;
                enter();
                rem = endAt - SystemClock.elapsedRealtime();
            }
            if (!done) {
                int sec = (int) Math.ceil(rem / 1000.0);
                if (sec != lastSec) {
                    lastSec = sec;
                    if (sec >= 1 && sec <= 3 && dur[i] > 3) {
                        beep(ToneGenerator.TONE_PROP_BEEP, 120);
                        buzz(new long[]{0, 60});
                        if (voiceNums && phase) speakLater(String.valueOf(sec), 0, true);
                    }
                }
            }
        }
        lastState = state().toString();
        if (bubble != null) bubble.invalidate();
        if (!done) h.postDelayed(tick, 100);
    }

    void enter() {
        String t = type[i];
        if ("work".equals(t)) { beep(ToneGenerator.TONE_CDMA_HIGH_L, 600); buzz(new long[]{0, 300}); }
        else if ("setRest".equals(t)) { beep(ToneGenerator.TONE_PROP_BEEP2, 200); h.postDelayed(() -> beep(ToneGenerator.TONE_PROP_BEEP2, 200), 260); buzz(new long[]{0, 100, 60, 100, 60, 200}); }
        else { beep(ToneGenerator.TONE_PROP_BEEP2, 250); h.postDelayed(() -> beep(ToneGenerator.TONE_PROP_BEEP2, 250), 320); buzz(new long[]{0, 150, 80, 150}); }
        if (phase) speakLater(say[i], 380, false);
        foreground();
    }

    void finish() {
        done = true; running = false; i = n - 1; pausedRem = 0;
        beep(ToneGenerator.TONE_CDMA_CALL_SIGNAL_ISDN_PING_RING, 1200);
        buzz(new long[]{0, 200, 100, 200, 100, 500});
        if (phase) speakLater(doneSay, 1300, false);
        lastState = state().toString();
        foreground();
        if (bubble != null) bubble.invalidate();
        h.postDelayed(this::hideBubble, 6000);
    }

    void beep(int tone, int ms) { if (snd && tg != null) try { tg.startTone(tone, ms); } catch (Exception ignored) { } }

    void buzz(long[] p) {
        if (!vib) return;
        try { Vibrator v = getSystemService(Vibrator.class); if (v != null) v.vibrate(VibrationEffect.createWaveform(p, -1)); } catch (Exception ignored) { }
    }

    void speakLater(String text, long delay, boolean number) {
        if (!snd || voice == null || text == null || text.isEmpty()) return;
        boolean hype = "hype".equals(style);
        float rate = number ? 1.25f : (hype ? 1.3f : 1.1f), pitch = hype ? .75f : 1f;
        if (delay <= 0) voice.speak(text, rate, pitch); else h.postDelayed(() -> { if (active) voice.speak(text, rate, pitch); }, delay);
    }

    void lock(boolean on) {
        try {
            if (on && wl == null) {
                wl = ((PowerManager) getSystemService(POWER_SERVICE)).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "timer:workout");
                wl.acquire(4 * 3600 * 1000L);
            } else if (!on && wl != null) { if (wl.isHeld()) wl.release(); wl = null; }
        } catch (Exception ignored) { }
    }

    /* ---------- notification ---------- */
    String phaseName() {
        if (done) return "Готово!";
        if (n == 0) return title;
        String l = label[i];
        return l.isEmpty() ? type[i] : l;
    }

    void foreground() {
        Intent open = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
        PendingIntent pOpen = PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent pToggle = PendingIntent.getService(this, 1, new Intent(this, TimerService.class).setAction(A_TOGGLE), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent pStop = PendingIntent.getService(this, 2, new Intent(this, TimerService.class).setAction(A_STOP), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        String sub = n == 0 ? "" : ("раунд " + rnd[i] + "/" + rounds + (sets > 1 ? " · сет " + set[i] + "/" + sets : ""));
        Notification.Builder b = new Notification.Builder(this, CH)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle(phaseName())
                .setContentIntent(pOpen)
                .setOngoing(!done)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setCategory(Notification.CATEGORY_PROGRESS)
                .setVisibility(Notification.VISIBILITY_PUBLIC);
        if (done) b.setContentText(title + " — тренировка окончена");
        else if (running) {
            b.setContentText(sub).setShowWhen(true).setUsesChronometer(true).setChronometerCountDown(true)
                    .setWhen(System.currentTimeMillis() + Math.max(0, remaining()));
        } else b.setContentText("Пауза · " + fmt(remaining()) + (sub.isEmpty() ? "" : " · " + sub));
        if (!done) {
            b.addAction(new Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_stat), running ? "Пауза" : "Продолжить", pToggle).build());
            b.addAction(new Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_stat), "Стоп", pStop).build());
        }
        Notification nt = b.build();
        try {
            if (Build.VERSION.SDK_INT >= 34) startForeground(NID, nt, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            else startForeground(NID, nt);
        } catch (Exception e) {
            try { getSystemService(NotificationManager.class).notify(NID, nt); } catch (Exception ignored) { }
        }
    }

    static String fmt(long ms) { long s = Math.max(0, (ms + 999) / 1000); return (s / 60) + ":" + (s % 60 < 10 ? "0" : "") + (s % 60); }

    /* ---------- floating circle ---------- */
    void showBubble() {
        if (!bubbleOn || bubble != null || !Settings.canDrawOverlays(this)) return;
        try {
            float d = getResources().getDisplayMetrics().density;
            int size = Math.round(84 * d);
            lp = new WindowManager.LayoutParams(size, size, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS, PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.TOP | Gravity.START;
            SharedPreferences sp = getSharedPreferences("bubble", MODE_PRIVATE);
            lp.x = sp.getInt("x", Math.round(12 * d));
            lp.y = sp.getInt("y", Math.round(140 * d));
            bubble = new Bubble(this);
            wm.addView(bubble, lp);
        } catch (Exception e) { bubble = null; }
    }

    void hideBubble() {
        if (bubble == null) return;
        try { wm.removeView(bubble); } catch (Exception ignored) { }
        bubble = null;
    }

    void openApp() {
        try {
            startActivity(new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT | Intent.FLAG_ACTIVITY_SINGLE_TOP));
        } catch (Exception ignored) { }
    }

    class Bubble extends View {
        final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), ring = new Paint(Paint.ANTI_ALIAS_FLAG),
                big = new Paint(Paint.ANTI_ALIAS_FLAG), small = new Paint(Paint.ANTI_ALIAS_FLAG);
        final RectF oval = new RectF();
        float dx, dy, sx, sy; boolean moved;

        Bubble(Context c) {
            super(c);
            ring.setStyle(Paint.Style.STROKE); ring.setStrokeCap(Paint.Cap.ROUND);
            big.setTextAlign(Paint.Align.CENTER); big.setFakeBoldText(true); big.setColor(Color.parseColor("#111111"));
            small.setTextAlign(Paint.Align.CENTER); small.setColor(Color.parseColor("#111111"));
        }

        int color() {
            if (done) return Color.parseColor("#111111");
            switch (type[i]) {
                case "work": return Color.parseColor("#B6F23A");
                case "rest": return Color.parseColor("#FF5A4E");
                case "setRest": return Color.parseColor("#57B0FF");
                default: return Color.parseColor("#FFD23F");
            }
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), r = w / 2f, st = w * .07f;
            fill.setColor(color());
            c.drawCircle(r, r, r - st / 2, fill);
            ring.setStrokeWidth(st);
            oval.set(st, st, w - st, w - st);
            float frac = done || n == 0 ? 1f : Math.max(0f, Math.min(1f, remaining() / (dur[i] * 1000f)));
            ring.setColor(done ? Color.parseColor("#B6F23A") : Color.argb(60, 0, 0, 0));
            c.drawArc(oval, -90, 360, false, ring);
            ring.setColor(done ? Color.parseColor("#B6F23A") : Color.parseColor("#111111"));
            c.drawArc(oval, -90, 360 * frac, false, ring);
            big.setColor(done ? Color.parseColor("#B6F23A") : Color.parseColor("#111111"));
            big.setTextSize(w * (done ? .4f : .3f));
            String t = done ? "✓" : running ? fmt(remaining()) : "❚❚";
            c.drawText(t, r, r + big.getTextSize() * .35f, big);
            if (!done && n > 0) { small.setTextSize(w * .13f); c.drawText(rnd[i] + "/" + rounds, r, r + w * .3f, small); }
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN: dx = lp.x; dy = lp.y; sx = e.getRawX(); sy = e.getRawY(); moved = false; return true;
                case MotionEvent.ACTION_MOVE:
                    float mx = e.getRawX() - sx, my = e.getRawY() - sy;
                    if (Math.abs(mx) + Math.abs(my) > 12) moved = true;
                    if (moved) { lp.x = Math.round(dx + mx); lp.y = Math.round(dy + my); try { wm.updateViewLayout(this, lp); } catch (Exception ignored) { } }
                    return true;
                case MotionEvent.ACTION_UP:
                    if (moved) getSharedPreferences("bubble", MODE_PRIVATE).edit().putInt("x", lp.x).putInt("y", lp.y).apply();
                    else openApp();
                    return true;
            }
            return false;
        }
    }
}
