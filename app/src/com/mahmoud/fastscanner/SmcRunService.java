package com.mahmoud.fastscanner;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

/**
 * خدمة أمامية بتخلّي الرفع/الإرسال/الحفظ يكمّل والتطبيق في الخلفية أو الشاشة مقفولة:
 * إشعار ثابت فيه تقدّم العملية + PARTIAL_WAKE_LOCK عشان المعالج يفضل صاحي.
 */
public class SmcRunService extends Service {
    private static final String CH = "scanak_upload";
    private static final int ID = 4211;
    private static String lastLine = "بيشتغل على الملفات";
    private PowerManager.WakeLock lock;

    public static void start(Context c, String line) {
        if (c == null) return;
        if (line != null && line.length() > 0) lastLine = line;
        try {
            Intent i = new Intent(c, SmcRunService.class);
            if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i);
            else c.startService(i);
        } catch (Throwable ignored) {}
    }

    public static void update(Context c, String line) {
        if (line == null || line.length() == 0) return;
        lastLine = line;
        if (c == null) return;
        try {
            NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.notify(ID, build(c, line));
        } catch (Throwable ignored) {}
    }

    public static void stop(Context c) {
        if (c == null) return;
        try { c.stopService(new Intent(c, SmcRunService.class)); } catch (Throwable ignored) {}
    }

    /** إذن الإشعارات (أندرويد 13+) — من غير إذن الخدمة بتشتغل بس الإشعار مش بيظهر. */
    public static void askPermission(android.app.Activity a) {
        try {
            if (Build.VERSION.SDK_INT >= 33 && a != null
                    && a.checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                    != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                a.requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 7711);
            }
        } catch (Throwable ignored) {}
    }

    /** استثناء من تحسين البطارية (Doze) — بيظهر مربع نظام مرة واحدة. */
    public static void askBatteryExempt(android.app.Activity a) {
        try {
            if (a == null || Build.VERSION.SDK_INT < 23) return;
            PowerManager pm = (PowerManager) a.getSystemService(Context.POWER_SERVICE);
            if (pm == null || pm.isIgnoringBatteryOptimizations(a.getPackageName())) return;
            Intent i = new Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
            i.setData(android.net.Uri.parse("package:" + a.getPackageName()));
            a.startActivity(i);
        } catch (Throwable ignored) {}
    }

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        try { startForeground(ID, build(this, lastLine)); } catch (Throwable ignored) {}
        try {
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            if (pm != null && lock == null) {
                lock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "scanak:upload");
                lock.setReferenceCounted(false);
                lock.acquire(60L * 60L * 1000L);
            }
        } catch (Throwable ignored) {}
        return START_NOT_STICKY;
    }

    @Override public void onDestroy() {
        try { if (lock != null && lock.isHeld()) lock.release(); } catch (Throwable ignored) {}
        lock = null;
        super.onDestroy();
    }

    private static Notification build(Context c, String line) {
        try {
            NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            if (Build.VERSION.SDK_INT >= 26 && nm != null) {
                NotificationChannel ch = new NotificationChannel(CH, "رفع الفواتير", NotificationManager.IMPORTANCE_LOW);
                ch.setShowBadge(false);
                nm.createNotificationChannel(ch);
            }
        } catch (Throwable ignored) {}
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(c, CH) : new Notification.Builder(c);
        b.setContentTitle("Scanak — بترفع الفواتير");
        b.setContentText(line);
        b.setSmallIcon(android.R.drawable.stat_sys_upload);
        b.setOngoing(true);
        b.setOnlyAlertOnce(true);
        try {
            Intent open = new Intent(c, SmcActivity.class);
            open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            int pf = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= 23) pf |= PendingIntent.FLAG_IMMUTABLE;
            b.setContentIntent(PendingIntent.getActivity(c, 0, open, pf));
        } catch (Throwable ignored) {}
        return b.build();
    }
}
