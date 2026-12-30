package com.mahmoud.fastscanner;

import android.content.Context;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * كشف تكرار رقم القرار في نفس الفولدر، وتتبّع اللي اترفع فعلاً على الموقع.
 *
 * 1.39: سجل «مترفع/مقفول» بقى **بالرقم** مش بالـdocId.
 * السبب: كان بالـdocId، ولما المستند يتشال، العلامة تتشال معاه (forget) فالرقم
 * يبقى «جديد» ويتعرض للرفع تاني على الموقع. الرقم لازم يفضل مسجل بعد الحذف.
 */
public final class DecDup {

    private static final String KEY_UP = "smcUploaded";
    private static final String KEY_CL = "smcClosed";

    private DecDup() {}

    /** رقم القرار المخزّن مع الملف، أو من الاسم لو قديم. */
    public static String number(Store.Doc d) {
        if (d == null) return "";
        if (d.num != null && !d.num.isEmpty()) {
            String t = d.num.replaceAll("[^0-9]", "");
            if (t.length() >= 9) return t;
        }
        return number(d.name);
    }

    /** رقم القرار من اسم الملف (بعد شيل البادئة التسلسلية). */
    public static String number(String name) {
        String t = DecNames.tail(name == null ? "" : name);
        t = t.replaceAll("[^0-9]", "");
        return t.length() >= 9 ? t : "";
    }

    /** رقم → عدد الملفات اللي شايلاه. */
    public static Map<String, Integer> counts(List<Store.Doc> docs) {
        Map<String, Integer> m = new LinkedHashMap<String, Integer>();
        if (docs == null) return m;
        for (Store.Doc d : docs) {
            String n = number(d);
            if (n.isEmpty()) continue;
            m.put(n, (m.containsKey(n) ? m.get(n) : 0) + 1);
        }
        return m;
    }

    public static boolean isDup(Store.Doc d, Map<String, Integer> counts) {
        String n = number(d);
        return !n.isEmpty() && counts.containsKey(n) && counts.get(n) > 1;
    }

    /** أول رسالة تكرار واضحة، أو "" لو مفيش. */
    public static String message(Map<String, Integer> counts) {
        for (Map.Entry<String, Integer> e : counts.entrySet())
            if (e.getValue() > 1) return "الرقم " + e.getKey() + " مكرر في " + e.getValue() + " ملف";
        return "";
    }

    /** نص كارت الملف اللي رقمه محجوز: «الرقم X مستخدم في الملف Y». */
    public static String blockedMessage(String num, String holderName) {
        return NumPick.blockedMessage(num, holderName);
    }

    /** رقم قرار صالح للسجل (9–12 رقم)؟ */
    private static boolean isNumKey(String s) {
        return s != null && s.matches("\\d{9,12}");
    }

    /**
     * يقرا السجل كأرقام. أي مدخل قديم بالـdocId (زي doc1735…) بيتحوّل لرقمه
     * لو المستند لسه موجود، وبعدها السجل بيتبني بالرقم بس.
     */
    private static Set<String> readNums(Context c, String key) {
        String s = Store.prefs(c).getString(key, "");
        Set<String> out = new HashSet<String>();
        Set<String> legacy = new HashSet<String>();
        for (String p : s.split(",")) {
            String v = p.trim();
            if (v.isEmpty()) continue;
            if (isNumKey(v)) out.add(v); else legacy.add(v);
        }
        if (!legacy.isEmpty()) {
            // ترحيل مرة واحدة: docId قديم → رقمه الحالي
            for (Store.Doc d : Store.listDocs(c)) {
                if (d == null || d.id == null || !legacy.contains(d.id)) continue;
                String n = number(d);
                if (!n.isEmpty()) out.add(n);
            }
            writeNums(c, key, out);
            Diag.log("dup", "migrated " + key + " from docIds=" + legacy.size() + " → nums=" + out.size());
        }
        return out;
    }

    private static void writeNums(Context c, String key, Set<String> nums) {
        StringBuilder sb = new StringBuilder();
        for (String v : nums) {
            if (v == null || v.isEmpty()) continue;
            if (sb.length() > 0) sb.append(',');
            sb.append(v);
        }
        Store.prefs(c).edit().putString(key, sb.toString()).apply();
    }

    /** أرقام اتحدد إنها مترفعتش (عشان التكرار). */
    public static Set<String> uploadedNumbers(Context c) {
        return readNums(c, KEY_UP);
    }

    /** السجل زي ما هو (أرقام) — للتوافق. */
    public static Set<String> uploaded(Context c) {
        return readNums(c, KEY_UP);
    }

    /**
     * الحذف مش بيمسح الرقم من سجل الرفع: رقم اترفع على الموقع ممنوع يتعرض للرفع تاني
     * حتى لو المستند اللي كان شايله اتحذف.
     */
    public static void forget(Context c, String docId) {
        Diag.log("dup", "forget ignored (سجل الأرقام مبيتمسحش بالحذف) doc=" + docId);
    }

    /** يشيل علامات «مقفول/مترفعش» لملفات الفولدر (إعادة محاولة). */
    public static void clearMarks(Context c, java.util.List<Store.Doc> docs) {
        if (docs == null || docs.isEmpty()) return;
        Set<String> up = readNums(c, KEY_UP);
        Set<String> cl = readNums(c, KEY_CL);
        boolean ch = false;
        for (Store.Doc d : docs) {
            if (d == null) continue;
            String n = number(d);
            if (n.isEmpty()) continue;
            if (up.remove(n)) ch = true;
            if (cl.remove(n)) ch = true;
        }
        if (!ch) return;
        writeNums(c, KEY_UP, up);
        writeNums(c, KEY_CL, cl);
    }

    public static Set<String> closed(Context c) {
        return readNums(c, KEY_CL);
    }

    public static void markClosed(Context c, String docId) {
        if (docId == null || docId.isEmpty()) return;
        Store.Doc d = Store.load(c, docId);
        String n = number(d);
        if (n.isEmpty()) {
            Diag.log("dup", "closed mark skipped (مفيش رقم) doc=" + docId);
            return;
        }
        Set<String> s = readNums(c, KEY_CL);
        if (!s.add(n)) return;
        writeNums(c, KEY_CL, s);
        Diag.log("dup", "closed num=" + n);
    }

    /** أرقام الملفات المقفولة اللي اترفعت قبل كده (عشان تتخطى). */
    public static Set<String> closedNumbers(Context c) {
        return readNums(c, KEY_CL);
    }

    public static void markUploaded(Context c, String docId) {
        if (docId == null || docId.isEmpty()) return;
        Store.Doc d = Store.load(c, docId);
        String n = number(d);
        if (n.isEmpty()) {
            Diag.log("dup", "upload mark skipped (مفيش رقم) doc=" + docId);
            return;
        }
        Set<String> s = readNums(c, KEY_UP);
        if (!s.add(n)) return;
        writeNums(c, KEY_UP, s);
        Diag.log("dup", "uploaded num=" + n + " total=" + s.size());
    }
}
