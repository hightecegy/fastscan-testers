package com.mahmoud.fastscanner;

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
            if (r.length() == 8) continue;                        // رقم فاتورة
            if (r.length() < 9 || r.length() > 14) continue;       // برة نطاق أرقام القرارات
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

    /** سنة الجهاز الحالية (للتحقق من سنة القرار) — مش سنة ثابتة في الكود. */
    public static int deviceYear() {
        try {
            return java.util.Calendar.getInstance().get(java.util.Calendar.YEAR);
        } catch (Throwable t) {
            return 2026;
        }
    }

    /** سنة قرار معقولة: من 2020 لحد سنة الجهاز + 2 (نافذة سنتين قدام عشان قرارات السنة الجاية). */
    public static boolean isPlausibleYear(int y) { return isPlausibleYear(y, deviceYear()); }

    /** نفس الفحص بس بسنة مرجعية محددة (للاختبار). */
    public static boolean isPlausibleYear(int y, int nowYear) {
        return y >= 2020 && y <= nowYear + 2;
    }

    /** السطر فيه لافتة «تاريخ الفاتورة»؟ (الموديل بيرجّعها معكوسة كتير: هروتافلاخيرات) */
    public static boolean isInvoiceDateLine(String t) {
        if (t == null || t.isEmpty()) return false;
        boolean inv = t.contains("فاتور") || t.contains("هروتاف") || t.contains("ةروتاف")
                || t.contains("روتاف") || t.contains("فواتير");
        if (!inv) return false;
        return t.contains("تاريخ") || t.contains("خيرات") || t.contains("خيراتب");
    }

    /** سطر القرار (تاريخ القرار الوزاري) — مش سنة فاتورة. */
    public static boolean isDecisionDateLine(String t) {
        if (t == null || t.isEmpty()) return false;
        if (isInvoiceDateLine(t)) return false;
        return t.contains("قرار") || t.contains("رارق") || t.contains("يرازو") || t.contains("وزاري");
    }

    /**
     * سنة من تاريخ ملزوق برقم زيادة: 202612140 = 2026/12/14 + «0».
     * بناخد أول 8 أرقام بس لو الشهر (5-6) واليوم (7-8) صحيحين — كده رقم قرار 12 رقم
     * (202639205214: شهر 39) مش هيتقري كتاريخ. 0 لو مفيش.
     */
    public static int yearFromLooseDate(String text) {
        if (text == null || text.isEmpty()) return 0;
        String t = normalizeDigits(text);
        try {
            Matcher m = Pattern.compile("(?<![0-9])(20[0-9]{2})([0-9]{2})([0-9]{2})[0-9]{0,4}(?![0-9])").matcher(t);
            while (m.find()) {
                int y = Integer.parseInt(m.group(1));
                int mo = Integer.parseInt(m.group(2));
                int d = Integer.parseInt(m.group(3));
                if (mo >= 1 && mo <= 12 && d >= 1 && d <= 31) return y;
            }
        } catch (Throwable ignored) {}
        return 0;
    }

    /**
     * الخانات المتجاورة على نفس السطر: «202 628078751» رقم واحد مقسوم (11 رقم = مرفوض بالطول).
     * بندمج الأجزاء الرقمية الصافية اللي بينها مسافة بس، وبس لو مجموعهم 12 رقم بالظبط.
     * @param tag لو مش null بيتسجل سطر تشخيص
     */
    public static String mergeSplitCells(String t, String tag) {
        if (t == null || t.isEmpty()) return t == null ? "" : t;
        try {
            Matcher m = Pattern.compile("(?<![0-9])([0-9]{2,10})\\s+([0-9]{2,10})(?![0-9])").matcher(t);
            StringBuffer sb = new StringBuffer();
            boolean any = false;
            while (m.find()) {
                String a = m.group(1), b = m.group(2);
                if (a.length() + b.length() != 12) continue;
                m.appendReplacement(sb, a + b);
                any = true;
                if (tag != null) Diag.log(tag, "merged split cells " + a + "+" + b + "=" + a + b);
            }
            if (!any) return t;
            m.appendTail(sb);
            return sb.toString();
        } catch (Throwable ignored) { return t; }
    }

    /** فيه أثر لرقم قرار على الصفحة؟ (تسلسل 9-13 رقم بيبدأ 20، بعد دمج الخانات المقسومة) */
    public static boolean hasNumberTrace(String normText) {
        if (normText == null || normText.isEmpty()) return false;
        try {
            String t = mergeSplitCells(normalizeDigits(normText), null);
            return Pattern.compile("(?<![0-9])20[0-9]{7,11}(?![0-9])").matcher(t).find();
        } catch (Throwable ignored) { return false; }
    }

    /**
     * سنة فاتورة مستحيلة = قراءة غلط مش حقيقة: نجرّب تبديل رقم واحد بأرقام بتتشابه في الطباعة
     * (3↔2، 6↔5، 8↔0) في آخر رقمين، ونرجّع أول سنة معقولة (وسنة النهاردة أولًا). 0 لو مفيش تصحيح.
     */
    public static int fixImplausibleYear(int y) {
        if (y < 2000 || y > 2099) return 0;
        String s = String.valueOf(y);
        char[][] pairs = {{'3','2'},{'2','3'},{'6','5'},{'5','6'},{'8','0'},{'0','8'}};
        int best = 0;
        for (int i = 2; i < 4; i++) {
            for (char[] p : pairs) {
                if (s.charAt(i) != p[0]) continue;
                char[] c = s.toCharArray();
                c[i] = p[1];
                int cand = Integer.parseInt(new String(c));
                if (!isPlausibleYear(cand)) continue;
                if (cand == deviceYear()) return cand;
                if (best == 0) best = cand;
            }
        }
        return best;
    }

    /**
     * اختيار المرشح الأنسب لما يكون فيه أكتر من سنة معقولة (قراءة غلط محتملة):
     * 1) لو فيه سنة فاتورة مقروءة على نفس الصفحة (pageYear > 0) → الأقرب ليها (والظبط لو موجود)،
     * 2) وإلا → الأقرب لسنة الجهاز. مفيش «أول مرشح يفوز».
     */
    public static String preferByYear(java.util.List<String> cands, int pageYear, int deviceYear) {
        if (cands == null || cands.isEmpty()) return "";
        java.util.List<String> ok = new ArrayList<String>();
        for (String c : cands) {
            if (c == null) continue;
            if (decisionYearOk(c) && !ok.contains(c)) ok.add(c);
        }
        if (ok.isEmpty()) return "";
        if (ok.size() == 1) return ok.get(0);
        int target = pageYear > 0 ? pageYear : deviceYear;
        String best = "";
        int bestDist = Integer.MAX_VALUE;
        for (String c : ok) {
            int y;
            try { y = Integer.parseInt(c.substring(0, 4)); } catch (Throwable t) { continue; }
            int d = Math.abs(y - target);
            if (d < bestDist) { bestDist = d; best = c; }
        }
        return best;
    }

    /** نص كارت الملف اللي رقمه محجوز: «الرقم X مستخدم في الملف Y». */
    public static String blockedMessage(String num, String holderName) {
        if (num == null || num.isEmpty()) return "";
        String h = (holderName == null || holderName.isEmpty()) ? "—" : holderName;
        return "الرقم " + num + " مستخدم في الملف " + h;
    }

    /**
     * سنة من تاريخ في نص: بيفهم التاريخ المفصول (2026/12/02 أو 02/12/2026)
     * والتاريخ المضغوط 8 أرقام (20261202) — بشرط إنه مش جزء من رقم أطول
     * (رقم القرار 12 رقم فمستحيل يتمسك كتاريخ). بيرجع 0 لو مفيش.
     */
    public static int yearFromDates(String text) {
        if (text == null || text.isEmpty()) return 0;
        String t = normalizeDigits(text);
        try {
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("(20[0-9]{2})[/.\\-]([0-9]{1,2})[/.\\-]([0-9]{1,2})")
                    .matcher(t);
            while (m.find()) {
                int y = Integer.parseInt(m.group(1));
                if (y >= 2020 && y <= 2099) return y;
            }
            m = java.util.regex.Pattern
                    .compile("([0-9]{1,2})[/.\\-]([0-9]{1,2})[/.\\-](20[0-9]{2})")
                    .matcher(t);
            while (m.find()) {
                int y = Integer.parseInt(m.group(3));
                if (y >= 2020 && y <= 2099) return y;
            }
            // تاريخ بمسافات أو شرطات: 2026 06 03 · ٢٠٢٦ ٠٦ ٠٣ · 2026-06-03 · 2026/06/03
            // (الـOCR بيسيب مسافات مكان الشرطات كتير، والتاريخ كان بيتوه فيسيب الفحص لتاريخ تاني)
            m = java.util.regex.Pattern
                    .compile("(?<![0-9])(20[0-9]{2})[\\s./\\-]+([0-9]{1,2})[\\s./\\-]+([0-9]{1,2})(?![0-9])")
                    .matcher(t);
            while (m.find()) {
                int y = Integer.parseInt(m.group(1));
                int mo = Integer.parseInt(m.group(2));
                int d = Integer.parseInt(m.group(3));
                if (y >= 2020 && y <= 2099 && mo >= 1 && mo <= 12 && d >= 1 && d <= 31) return y;
            }
            // نفس الحاجة بالترتيب المعاكس: 03 06 2026
            m = java.util.regex.Pattern
                    .compile("(?<![0-9])([0-9]{1,2})[\\s./\\-]+([0-9]{1,2})[\\s./\\-]+(20[0-9]{2})(?![0-9])")
                    .matcher(t);
            while (m.find()) {
                int d = Integer.parseInt(m.group(1));
                int mo = Integer.parseInt(m.group(2));
                int y = Integer.parseInt(m.group(3));
                if (y >= 2020 && y <= 2099 && mo >= 1 && mo <= 12 && d >= 1 && d <= 31) return y;
            }
            // تاريخ مضغوط: 8 أرقام بس، مش جزء من رقم أطول (حماية رقم القرار 12 رقم)
            m = java.util.regex.Pattern
                    .compile("(?<![0-9])(20[0-9]{2})(0[1-9]|1[0-2])(0[1-9]|[12][0-9]|3[01])(?![0-9])")
                    .matcher(t);
            while (m.find()) {
                int y = Integer.parseInt(m.group(1));
                if (y >= 2020 && y <= 2099) return y;
            }
        } catch (Throwable ignored) {}
        return 0;
    }

    /**
     * حكم مقارنة القراءة الكاملة بقراءة السطر:
     * "agree" = نفس الرقم · "no-line-read" = السطر ماردش بقراءة (مفيش دليل، مش خلاف)
     * وثقة القراءة الكاملة ≥ 0.85 → نقبلها · "differ" = خلاف حقيقي أو ثقة ضعيفة.
     */
    public static String recheckVerdict(String full, String line, float conf) {
        if (full == null || full.isEmpty()) return "differ";
        if (line == null || line.isEmpty()) return conf >= 0.85f ? "no-line-read" : "differ";
        if (line.equals(full)) return "agree";
        return "differ";
    }

    /**
     * لو القراءتين متطابقتين في كل حاجة ما عدا سنة القرار (نفس الطول ونفس الأرقام بعد السنة)،
     * وسنة الفاتورة معروفة → بترجع القراءة اللي سنتها مطابقة لسنة الفاتورة (أو الأقرب بفرق ≤1).
     * غير كده بترجع "" (يعني مفيش حكم — يتعامل زي differ).
     */
    public static String yearTiebreak(String full, String line, int invoiceYear) {
        if (full == null || line == null) return "";
        if (full.length() != 12 || line.length() != 12) return "";
        if (!full.substring(4).equals(line.substring(4))) return "";
        if (invoiceYear <= 0) return "";
        int yf, yl;
        try {
            yf = Integer.parseInt(full.substring(0, 4));
            yl = Integer.parseInt(line.substring(0, 4));
        } catch (Throwable t) {
            return "";
        }
        int df = Math.abs(yf - invoiceYear), dl = Math.abs(yl - invoiceYear);
        if (df == 0 && dl != 0) return full;
        if (dl == 0 && df != 0) return line;
        if (df <= 1 && dl > 1) return full;
        if (dl <= 1 && df > 1) return line;
        return "";
    }

    /** رقم قرار صالح من ناحية السنة: 12 رقم، يبدأ 20، وسنته معقولة. */
    public static boolean decisionYearOk(String d) {
        if (d == null) return false;
        String t = normalizeDigits(d).replaceAll("[^0-9]", "");
        if (t.length() != 12 || !t.startsWith("20")) return false;
        try {
            return isPlausibleYear(Integer.parseInt(t.substring(0, 4)));
        } catch (Throwable e) {
            return false;
        }
    }

    /**
     * ثقة رقم مقروء لوحده (شريط الرقم من الكاميرا): 12 رقم بسنة معقولة (2020 → سنة الجهاز+1) = 0.88
     * (الشكل ده ضيّق جدًا فخطأ قراءة رقم واحد بيخرج منه)، 12 رقم بسنة برة المدى = 0.62،
     * وأي طول تاني = 0.4. القرار: ≥0.85 يتقبل من قراءة واحدة.
     */
    public static float confidence(String num) {
        if (num == null) return 0f;
        String d = normalizeDigits(num).replaceAll("[^0-9]", "");
        if (d.length() != 12 || !d.startsWith("20")) return d.isEmpty() ? 0f : 0.4f;
        if (decisionYearOk(d)) return 0.88f;
        return 0.62f;
    }

    /** رقم القرار من نص فيه «قرار وزاري» الأول، وإلا القاعدة العامة. */
    public static String decisionFromText(String text) {
        if (text == null) return "";
        String t = text.replace(" ", "").replace("\u00A0", "");
        Matcher m = Pattern.compile("قرار(?:وزاري|إداري|اداري)?(?:رقم)?[^0-9]{0,20}(?<!\\d)(\\d{12})(?!\\d)").matcher(t);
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
