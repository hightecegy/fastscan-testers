package com.mahmoud.scanak;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * استخراج أرقام القرارات والفواتير من نص/اسم ملف.
 * رقم القرار: 12 رقم يبدأ 2026 (أو 20). مش 14 (رقم قومي) ومش 8 (رقم فاتورة).
 */
public final class NumPick {

    private static final Pattern RUN = Pattern.compile("\\d{6,}");

    private NumPick() {}

    /** الأرقام الهندية/الفارسية → لاتينية. */
    public static String normalizeDigits(String text) {
        if (text == null) return "";
        StringBuilder b = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c >= '\u0660' && c <= '\u0669') b.append((char) ('0' + (c - '\u0660')));
            else if (c >= '\u06F0' && c <= '\u06F9') b.append((char) ('0' + (c - '\u06F0')));
            else b.append(c);
        }
        return b.toString();
    }

    /** يلزق الرقم لو متقطع بمسافات/شرطات وبطوله الكلي 12 (مثال: 2026 4130 8389). */
    public static String collapseSeparated(String text) {
        if (text == null) return "";
        String t = text;
        t = t.replaceAll("(?<!\\d)(\\d{3})[ \\u00A0-](\\d{3})[ \\u00A0-](\\d{3})[ \\u00A0-](\\d{3})(?!\\d)", "$1$2$3$4");
        t = t.replaceAll("(?<!\\d)(\\d{4})[ \\u00A0-](\\d{4})[ \\u00A0-](\\d{4})(?!\\d)", "$1$2$3");
        t = t.replaceAll("(?<!\\d)(\\d{6})[ \\u00A0-](\\d{6})(?!\\d)", "$1$2");
        return t;
    }

    /** كل تسلسلات الأرقام المستقلة (مش جزء من رقم أطول). */
    public static List<String> runs(String text) {
        List<String> out = new ArrayList<String>();
        if (text == null) return out;
        String t = collapseSeparated(text).replace('\u0660', '0').replace('\u0661', '1').replace('\u0662', '2')
                .replace('\u0663', '3').replace('\u0664', '4').replace('\u0665', '5')
                .replace('\u0666', '6').replace('\u0667', '7').replace('\u0668', '8')
                .replace('\u0669', '9').replace('\u06F0', '0').replace('\u06F1', '1')
                .replace('\u06F2', '2').replace('\u06F3', '3').replace('\u06F4', '4')
                .replace('\u06F5', '5').replace('\u06F6', '6').replace('\u06F7', '7')
                .replace('\u06F8', '8').replace('\u06F9', '9');
        Matcher m = RUN.matcher(t);
        while (m.find()) out.add(m.group());
        return out;
    }

    /** رقم القرار: 12 رقم يبدأ بسنة ميلادية (20xx). مفيش تفضيل لسنة معينة. */
    public static String decision(String text) {
        List<String> c = candidates(text);
        return c.isEmpty() ? "" : c.get(0);
    }

    /** هل التسلسل بيتفسر كتاريخ مضغوط صحيح yyyyMMddHHmm؟ */
    public static boolean looksLikeTimestamp(String r) {
        if (r == null || r.length() != 12) return false;
        try {
            int y = Integer.parseInt(r.substring(0, 4));
            int mo = Integer.parseInt(r.substring(4, 6));
            int d = Integer.parseInt(r.substring(6, 8));
            int hh = Integer.parseInt(r.substring(8, 10));
            int mi = Integer.parseInt(r.substring(10, 12));
            return y >= 2000 && y <= 2099 && mo >= 1 && mo <= 12 && d >= 1 && d <= 31 && hh <= 23 && mi <= 59;
        } catch (Throwable t) {
            return false;
        }
    }

    /** كل المرشحين: 12 رقم بيبدأ 20 الأول، وبعدها أي تسلسل بيبدأ 20 (الأطول الأول). */
    public static List<String> candidates(String text) {
        List<String> twelve = new ArrayList<String>();
        List<String> others = new ArrayList<String>();
        for (String r : runs(text)) {
            if (r.length() == 14 || r.length() == 8) continue;   // قومي / فاتورة
            if (!r.startsWith("20")) continue;
            if (r.length() == 12) { if (!twelve.contains(r)) twelve.add(r); }
            else if (!others.contains(r)) others.add(r);
        }
        // الأطول الأول في الاحتياطي
        java.util.Collections.sort(others, new java.util.Comparator<String>() {
            @Override public int compare(String a, String b) { return b.length() - a.length(); }
        });
        // التاريخ المضغوط يتأخر في الترتيب لو فيه أكتر من مرشح (لو هو الوحيد بيفضل)
        java.util.Collections.sort(twelve, new java.util.Comparator<String>() {
            @Override public int compare(String a, String b) {
                boolean ta = looksLikeTimestamp(a), tb = looksLikeTimestamp(b);
                if (ta == tb) return 0;
                return ta ? 1 : -1;
            }
        });
        List<String> out = new ArrayList<String>(twelve);
        for (String o : others) if (!out.contains(o)) out.add(o);
        return out;
    }

    /** رقم القرار من نص فيه «قرار وزاري» الأول، وإلا القاعدة العامة. */
    public static String decisionFromText(String text) {
        if (text == null) return "";
        String t = text.replace(" ", "").replace("\u00A0", "");
        Matcher m = Pattern.compile("قرار(?:وزاري|إداري|اداري)?(?:رقم)?[^0-9]{0,20}(\\d{12})").matcher(t);
        while (m.find()) {
            String c = m.group(1);
            if (c.startsWith("20")) return c;
        }
        return decision(text);
    }

    /** رقم الفاتورة: 8 أرقام، ويفضّل اللي جنبه كلمة «فاتورة». */
    public static String invoice(String text) {
        if (text == null) return "";
        String t = text.replace(" ", "");
        Matcher m = Pattern.compile("فاتورة[^0-9]{0,25}(\\d{8})").matcher(t);
        if (m.find()) return m.group(1);
        for (String r : runs(text)) if (r.length() == 8) return r;
        return "";
    }

    /** من اسم الملف: من غير الامتداد. */
    public static String decisionFromName(String name) {
        if (name == null) return "";
        int dot = name.lastIndexOf('.');
        return decision(dot > 0 ? name.substring(0, dot) : name);
    }

    public static String invoiceFromName(String name) {
        if (name == null) return "";
        int dot = name.lastIndexOf('.');
        return invoice(dot > 0 ? name.substring(0, dot) : name);
    }
}
