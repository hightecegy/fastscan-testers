package com.mahmoud.fastscanner;

import android.content.Context;
import android.content.SharedPreferences;

/** تصحيحات الدكتور لأرقام القرارات — بتتحفظ مربوطة باسم الملف وبصمته (الحجم). */
public final class NumFix {

    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences("numfix", Context.MODE_PRIVATE);
    }

    private static String key(String name, long size) {
        return name + "|" + size;
    }

    /** الرقم اللي الدكتور صحّحه قبل كده لنفس الملف، أو "" . */
    public static String get(Context c, String name, long size) {
        try {
            SharedPreferences p = sp(c);
            String v = p.getString(key(name, size), null);
            if (v != null && v.matches("20\\d{10}")) return v;
            String v2 = p.getString(name, null);
            if (v2 != null && v2.matches("20\\d{10}")) return v2;
        } catch (Throwable ignored) {}
        return "";
    }

    public static void put(Context c, String name, long size, String number) {
        try {
            sp(c).edit().putString(key(name, size), number).putString(name, number).apply();
            Diag.log("numfix", "تصحيح: " + name + " | " + size + " -> " + number);
        } catch (Throwable ignored) {}
    }
}
