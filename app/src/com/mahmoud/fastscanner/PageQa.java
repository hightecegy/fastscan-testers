package com.mahmoud.fastscanner;

/**
 * فحص جودة صفحة واحدة بعد القص/الفلتر — كود نقي على int[] (من غير أندرويد) عشان يتختبر على الديسكتوب.
 * الهدف: نقول للمستخدم الصفحة فيها مشكلة إيه قبل ما تتحول PDF، من غير ما نبطّأ التصوير.
 */
final class PageQa {

    /** حد الوضوح بعد التطبيع بالتباين: أقل من كده الصورة مش واضحة (مهزوزة/بعيدة/مطفية). */
    static final double SHARP_MIN = 0.85;
    /** حد مطلق إضافي: تباين لابلاسيان أقل من كده = صفحة مش واضحة مهما كان التباين. */
    static final double BLUR_STRONG = 2500.0;
    /** نسبة طول الحافة اللي لازم يكون فيها حبر عشان نعتبرها مقطوعة. */
    static final double EDGE_COVER = 0.55;
    /** حد الميل المتبقي بالدرجات. */
    static final double SKEW_MAX = 4.0;
    /** أقل مساحة نص معقولة (نسبة من الصفحة). */
    static final double INKBOX_MIN = 0.10;
    /** أقل نسبة حبر — أقل من كده الصفحة فاضية. */
    static final double INK_MIN = 0.0035;
    /** نسبة الحبر في شريط الحافة اللي تعتبر «الورقة مقطوعة». */
    static final double EDGE_MAX = 0.28;

    static final class R {
        boolean bad;
        String reason = "";   // أسباب مختصرة بالعربي، مفصولة بـ ·
        double blur;
        double sharp;
        double edgeMax;
        double edgeCover;
        double ink;
        double inkBox;
        double skew;
        boolean cut;
        boolean croppedOk = true;

        public String toString() {
            return "blur=" + Math.round(blur * 10) / 10.0 + " sharp=" + Math.round(sharp * 100) / 100.0
                    + " edge=" + Math.round(edgeMax * 1000) / 1000.0
                    + "/" + Math.round(edgeCover * 100) / 100.0 + " ink=" + Math.round(ink * 10000) / 10000.0
                    + " box=" + Math.round(inkBox * 1000) / 1000.0
                    + " skew=" + Math.round(skew * 10) / 10.0 + " cut=" + cut
                    + " crop=" + croppedOk + (bad ? " → " + reason : " → ok");
        }
    }

    private PageQa() {}

    /**
     * @param gray    صورة رمادية (0..255) بمقاس صغير (عرض ~420) — التكلفة تبقى مللي ثانية
     * @param cropped هل اتقصت الصفحة على حدود الورق فعلًا؟
     * @param residualDeg الميل المتبقي اللي اتصلّح في القص (للتشخيص بس)
     */
    static R check(int[] gray, int w, int h, boolean cropped, double residualDeg) {
        R r = new R();
        r.croppedOk = cropped;
        if (gray == null || w < 16 || h < 16) return r;
        r.blur = lapVar(gray, w, h);
        r.sharp = Math.sqrt(Math.max(0, r.blur)) / Math.max(1.0, std(gray));
        int bg = percentile(gray, 0.75);
        if (bg < 40) bg = 40;
        int thr = (int) (bg * 0.72);
        long ink = 0;
        int minX = w, minY = h, maxX = -1, maxY = -1;
        for (int y = 0; y < h; y++) {
            int row = y * w;
            for (int x = 0; x < w; x++) {
                if (gray[row + x] < thr) {
                    ink++;
                    if (x < minX) minX = x;
                    if (x > maxX) maxX = x;
                    if (y < minY) minY = y;
                    if (y > maxY) maxY = y;
                }
            }
        }
        r.ink = ink / (double) (w * h);
        r.inkBox = maxX >= minX ? ((maxX - minX + 1) * (double) (maxY - minY + 1)) / (double) (w * h) : 0;
        r.edgeMax = edgeMax(gray, w, h, thr);
        r.edgeCover = edgeCover(gray, w, h, thr);
        r.cut = r.edgeMax > EDGE_MAX && r.edgeCover > EDGE_COVER;
        try {
            r.skew = Deskew.angleDeg(gray, w, h);
        } catch (Throwable t) {
            r.skew = 0;
        }

        StringBuilder sb = new StringBuilder();
        if (!cropped) add(sb, "القص مش مظبوط (حدود الورقة مش واضحة)");
        if (r.cut) add(sb, "الورقة مقطوعة من الحافة");
        // شرطين مع بعض: التطبيع لوحده ممكن يغلط على صفحة فاتحة، والتباين الخام لوحده على صفحة نصها قليل
        if (r.sharp < SHARP_MIN && r.blur < BLUR_STRONG) add(sb, "الصورة مش واضحة");
        if (Math.abs(r.skew) > SKEW_MAX) add(sb, "الورقة مايلة " + Math.round(Math.abs(r.skew)) + "°");
        if (r.inkBox > 0 && r.inkBox < INKBOX_MIN) add(sb, "مساحة النص صغيرة جدًا");
        if (r.ink < INK_MIN) add(sb, "الصفحة شبه فاضية");
        r.reason = sb.toString();
        r.bad = r.reason.length() > 0;
        return r;
    }

    private static void add(StringBuilder sb, String s) {
        if (sb.length() > 0) sb.append(" · ");
        sb.append(s);
    }

    /** نسبة طول الحافة اللي فيه حبر داخل شريط الحافة (0..1). */
    static double edgeCover(int[] g, int w, int h, int thr) {
        int band = Math.max(2, Math.round(w * 0.012f));
        int bandY = Math.max(2, Math.round(h * 0.012f));
        double best = 0;
        for (int side = 0; side < 2; side++) {
            int hit = 0;
            for (int y = 0; y < h; y++) {
                boolean any = false;
                for (int k = 0; k < band && !any; k++) {
                    int x = side == 0 ? k : w - 1 - k;
                    if (g[y * w + x] < thr) any = true;
                }
                if (any) hit++;
            }
            best = Math.max(best, hit / (double) Math.max(1, h));
        }
        for (int side = 0; side < 2; side++) {
            int hit = 0;
            for (int x = 0; x < w; x++) {
                boolean any = false;
                for (int k = 0; k < bandY && !any; k++) {
                    int y = side == 0 ? k : h - 1 - k;
                    if (g[y * w + x] < thr) any = true;
                }
                if (any) hit++;
            }
            best = Math.max(best, hit / (double) Math.max(1, w));
        }
        return best;
    }

    /** أعلى نسبة حبر في شريط الحافة (0..1) — لو عالية يبقى الورقة اتقصت من نصها. */
    static double edgeMax(int[] g, int w, int h, int thr) {
        int band = Math.max(2, Math.round(w * 0.012f));
        int bandY = Math.max(2, Math.round(h * 0.012f));
        double best = 0;
        for (int side = 0; side < 2; side++) {
            long dark = 0, total = 0;
            for (int y = 0; y < h; y++) {
                int row = y * w;
                for (int k = 0; k < band; k++) {
                    int x = side == 0 ? k : w - 1 - k;
                    total++;
                    if (g[row + x] < thr) dark++;
                }
            }
            if (total > 0) best = Math.max(best, dark / (double) total);
        }
        for (int side = 0; side < 2; side++) {
            long dark = 0, total = 0;
            for (int k = 0; k < bandY; k++) {
                int y = side == 0 ? k : h - 1 - k;
                int row = y * w;
                for (int x = 0; x < w; x++) {
                    total++;
                    if (g[row + x] < thr) dark++;
                }
            }
            if (total > 0) best = Math.max(best, dark / (double) total);
        }
        return best;
    }

    /** الانحراف المعياري للرمادي — لتطبيع مقياس الوضوح. */
    static double std(int[] g) {
        double sum = 0, sum2 = 0;
        for (int i = 0; i < g.length; i++) { sum += g[i]; sum2 += (double) g[i] * g[i]; }
        double n = g.length;
        double mean = sum / n;
        double v = sum2 / n - mean * mean;
        return v <= 0 ? 0 : Math.sqrt(v);
    }

    /** تباين لابلاسيان — مقياس الوضوح/الهزة. */
    static double lapVar(int[] g, int w, int h) {
        if (w < 3 || h < 3) return 0;
        double sum = 0, sum2 = 0;
        long n = 0;
        for (int y = 1; y < h - 1; y++) {
            int row = y * w;
            for (int x = 1; x < w - 1; x++) {
                int i = row + x;
                int v = 4 * g[i] - g[i - 1] - g[i + 1] - g[i - w] - g[i + w];
                sum += v;
                sum2 += (double) v * v;
                n++;
            }
        }
        if (n == 0) return 0;
        double mean = sum / n;
        return sum2 / n - mean * mean;
    }

    /** قيمة عند مئين معيّن (0..1) — تقدير الخلفية بدون ترتيب كامل مكلف. */
    static int percentile(int[] g, double p) {
        int[] hist = new int[256];
        for (int i = 0; i < g.length; i++) hist[g[i] & 255]++;
        long target = (long) (g.length * p);
        long acc = 0;
        for (int v = 0; v < 256; v++) {
            acc += hist[v];
            if (acc >= target) return v;
        }
        return 255;
    }
}
