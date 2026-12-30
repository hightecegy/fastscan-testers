package com.mahmoud.fastscanner;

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
        String s = stripSerial(name);
        if (s.startsWith("Scan_")) return "محتاج مراجعة";
        return s;
    }

    /** يشيل أي بادئة تسلسلية متكررة: «001 - 001 - رقم» → «رقم» (و«001 · رقم» كذلك). */
    public static String stripSerial(String name) {
        if (name == null) return "";
        String s = name.trim();
        while (true) {
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("^\\s*\\d{1,3}\\s*[-\\u2013\\u2014\\u00B7]\\s*").matcher(s);
            if (!m.find()) break;
            s = s.substring(m.end());
        }
        return s.trim();
    }

    /**
     * «001 - رقم القرار» · ولو مفيش رقم قرار صحيح الاسم يبقى «001» بس.
     * ممنوع يظهر «Scan_0001» أو اسم ملف مصدر أو «محتاج مراجعة» جوه اسم المستند.
     */
    public static String named(String name, int serial) {
        String head = serial(serial);
        String t = tail(name);
        if (t.isEmpty() || t.equals(head) || t.equals(String.valueOf(serial))) return head;
        String num = NumPick.decision(t);
        if (num.isEmpty()) {
            // رقم مكتوب يدويًا ممكن يكون 9–11 رقم — لازم يفضل في الاسم
            // (وإلا الاسم والرقم المخزّن يختلفوا بعد أي إعادة ترقيم)
            String rest = t.replaceAll("[0-9\u0660-\u0669\u06F0-\u06F9\\s\\-\u2013\u2014]", "");
            String dg = NumPick.normalizeDigits(t).replaceAll("[^0-9]", "");
            if (rest.isEmpty() && dg.length() >= 9 && dg.length() <= 12) num = dg;
        }
        if (!num.isEmpty()) return head + " - " + num;
        return head;
    }

    /** إعادة ترقيم قائمة أسماء بالترتيب 001، 002، 003… مع الحفاظ على رقم كل ملف. */
    public static List<String> renumber(List<String> names) {
        List<String> out = new ArrayList<String>();
        for (int i = 0; i < names.size(); i++) out.add(named(names.get(i), i + 1));
        return out;
    }
}
