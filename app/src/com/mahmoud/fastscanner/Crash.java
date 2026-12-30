package com.mahmoud.fastscanner;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** يسجّل أي كراش/خطأ في ملف داخل مجلد التطبيق ويحتفظ بأول سطر للعرض. */
final class Crash {
    private Crash() {}

    static volatile String lastSummary = "";

    static void install(final Context c) {
        final Thread.UncaughtExceptionHandler prev = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            @Override public void uncaughtException(Thread t, Throwable e) {
                log(c, "خيط " + t.getName(), e);
                if (prev != null) prev.uncaughtException(t, e);
            }
        });
    }

    static void log(Context c, String where, Throwable e) {
        try {
            StringWriter sw = new StringWriter();
            e.printStackTrace(new PrintWriter(sw));
            String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
            File f = new File(c.getFilesDir(), "crash-" + stamp + ".txt");
            FileOutputStream out = new FileOutputStream(f, true);
            out.write(("== " + where + " ==\n" + sw + "\n").getBytes("UTF-8"));
            out.close();
            String first = String.valueOf(e);
            lastSummary = where + ": " + (first.length() > 120 ? first.substring(0, 120) : first);
        } catch (Throwable ignored) {
        }
    }
}
