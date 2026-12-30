package com.mahmoud.scanak;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** تسمية ملفات فولدر القرارات: رقم تسلسلي + رقم القرار، وإعادة الترقيم بعد المسح. */
public final class DecNames {

    private DecNames() {}

    public static String serial(int i) {
        return String.format(Locale.US, "%03d", i);
    }

    /** الجزء اللي بعد « - » (رقم القرار أو «محتاج مراجعة»). */
    public static String tail(String name) {
        if (name == null) return "";
        int dash = name.indexOf(" - ");
        if (dash >= 0) return name.substring(dash + 3);
        if (name.startsWith("Scan_")) return "محتاج مراجعة";
        return name;
    }

    public static String named(String name, int serial) {
        return serial(serial) + " - " + tail(name);
    }

    /** إعادة ترقيم قائمة أسماء بالترتيب 001، 002، 003… مع الحفاظ على رقم كل ملف. */
    public static List<String> renumber(List<String> names) {
        List<String> out = new ArrayList<String>();
        for (int i = 0; i < names.size(); i++) out.add(named(names.get(i), i + 1));
        return out;
    }
}
