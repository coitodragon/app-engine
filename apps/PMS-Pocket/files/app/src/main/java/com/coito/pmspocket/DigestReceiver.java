package com.coito.pmspocket;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Locale;

/**
 * Morning digest. The page precomputes one text per day (key yyyy-MM-dd) and stores them
 * with setDigests; this receiver fires once a day in a 15-minute window (no exact alarm needed)
 * and after reboot, shows today's text and schedules the next day.
 */
public class DigestReceiver extends BroadcastReceiver {
    static final String PREFS = "digest";
    static final String CH = "morning";
    static final String ACTION = "com.coito.pmspocket.DIGEST";

    @Override
    public void onReceive(Context c, Intent i) {
        String a = i == null ? null : i.getAction();
        if (ACTION.equals(a)) showToday(c, false);
        schedule(c);
    }

    static void schedule(Context c) {
        SharedPreferences p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        int h = p.getInt("hour", 7), m = p.getInt("minute", 30);
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        Intent i = new Intent(c, DigestReceiver.class).setAction(ACTION);
        PendingIntent pi = PendingIntent.getBroadcast(c, 1, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        am.cancel(pi);
        if (h < 0) return; // digest switched off
        Calendar cal = Calendar.getInstance();
        cal.set(Calendar.HOUR_OF_DAY, h);
        cal.set(Calendar.MINUTE, m);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        if (cal.getTimeInMillis() <= System.currentTimeMillis() + 60000L) cal.add(Calendar.DAY_OF_YEAR, 1);
        am.setWindow(AlarmManager.RTC_WAKEUP, cal.getTimeInMillis(), 15L * 60 * 1000, pi);
    }

    static void showToday(Context c, boolean test) {
        SharedPreferences p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String key = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Calendar.getInstance().getTime());
        String title = null, text = null;
        try {
            JSONObject all = new JSONObject(p.getString("digests", "{}"));
            JSONObject d = all.optJSONObject(key);
            if (d != null) { title = d.optString("t", null); text = d.optString("b", null); }
        } catch (Exception ignored) { }
        if (title == null || title.isEmpty()) {
            if (!test) return; // nothing important today
            title = "PMS Pocket";
            text = "Nothing for today: update the VMA export.";
        }
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        NotificationChannel ch = new NotificationChannel(CH, "Morning PMS summary", NotificationManager.IMPORTANCE_DEFAULT);
        ch.setDescription("One notification in the morning: overdue, ★, enclosed space entries and today's jobs");
        nm.createNotificationChannel(ch);
        Intent open = new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent po = PendingIntent.getActivity(c, 0, open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification n = new Notification.Builder(c, CH)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setContentIntent(po)
                .setAutoCancel(true)
                .build();
        try { nm.notify(1, n); } catch (SecurityException ignored) { }
    }
}
