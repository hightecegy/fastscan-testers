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
 * خدمة أمامية للتجهيز: الشغل يكمّل والتطبيق في الخلفية، أو الشاشة مقفولة، أو في مكالمة جاية.
 * إشعار ثابت فيه التقدم + زرار إلغاء (إجباري من أندرويد عشان النظام ما يقتلش الشغل)،
 * وPARTIAL_WAKE_LOCK وقت التجهيز بس.
 */
public class PrepService extends Service {
    static final String CH = "scanak_prep";
    static final int ID = 4212;
    static final int ID_DONE = 4213;
    static final String ACTION_CANCEL = "com.mahmoud.fastscanner.PREP_CANCEL";

    private static String lastLine = "بيجهّز الملفات";
    private static int lastI = 0, lastN = 0;
    private PowerManager.WakeLock lock;

    /** يبدأ الخدمة (أو يحدّثها لو شغالة). */
    public static void start(Context c, String line) {
        if (c == null) return;
        if (line != null && line.length() > 0) lastLine = line;
        try {
            Intent i = new Intent(c, PrepService.class);
            if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i);
            else c.startService(i);
        } catch (Throwable t) { Diag.log("prep", "service start fail " + t); }
    }

    /** تحديث التقدم في الإشعار. */
    public static void update(Context c, String line, int i, int n) {
        lastLine = line == null ? lastLine : line;
        lastI = i;
        lastN = n;
        if (c == null) return;
        try {
            NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.notify(ID, build(c, lastLine, lastI, lastN, true));
        } catch (Throwable ignored) {}
    }

    /** خلص (أو اتلغى): إشعار نهائي لو مفيش شاشة مفتوحة، وبعدها الخدمة تتقفل. */
    public static void finish(Context c, String line, boolean showFinal) {
        try {
            if (showFinal && c != null) {
                NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
                if (nm != null) nm.notify(ID_DONE, build(c, line, 0, 0, false));
            }
        } catch (Throwable ignored) {}
        try { if (c != null) c.stopService(new Intent(c, PrepService.class)); } catch (Throwable ignored) {}
    }

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        try { startForeground(ID, build(this, lastLine, lastI, lastN, true)); } catch (Throwable t) { Diag.log("prep", "startForeground fail " + t); }
        try {
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            if (pm != null && lock == null) {
                lock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "fastscanner:prep");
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

    private static void channel(Context c) {
        try {
            NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            if (Build.VERSION.SDK_INT >= 26 && nm != null) {
                NotificationChannel ch = new NotificationChannel(CH, "تجهيز الملفات", NotificationManager.IMPORTANCE_LOW);
                ch.setShowBadge(false);
                nm.createNotificationChannel(ch);
            }
        } catch (Throwable ignored) {}
    }

    private static Notification build(Context c, String line, int i, int n, boolean ongoing) {
        channel(c);
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(c, CH) : new Notification.Builder(c);
        b.setContentTitle(ongoing ? Brand.APP_NAME + " — بيجهّز الملفات" : Brand.APP_NAME + " — التجهيز خلص");
        b.setContentText(line);
        b.setSmallIcon(ongoing ? android.R.drawable.stat_sys_download : android.R.drawable.stat_notify_sync);
        b.setOngoing(ongoing);
        b.setOnlyAlertOnce(true);
        if (ongoing && n > 0) {
            b.setProgress(n, Math.min(i, n), false);
            b.setSubText(i + " من " + n);
        }
        try {
            Intent open = new Intent(c, DecFolderActivity.class);
            open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            int pf = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= 23) pf |= PendingIntent.FLAG_IMMUTABLE;
            b.setContentIntent(PendingIntent.getActivity(c, 0, open, pf));
            if (ongoing) {
                Intent cancel = new Intent(c, PrepCancelReceiver.class);
                cancel.setAction(ACTION_CANCEL);
                b.addAction(new Notification.Action.Builder(
                        android.R.drawable.ic_menu_close_clear_cancel, "إلغاء",
                        PendingIntent.getBroadcast(c, 1, cancel, pf)).build());
            }
        } catch (Throwable ignored) {}
        return b.build();
    }
}
