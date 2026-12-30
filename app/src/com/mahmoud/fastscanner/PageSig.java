package com.mahmoud.fastscanner;

/**
 * بصمة محتوى الصفحة لكشف «صفحة جديدة» فعلاً (مش مجرد حركة في الكادر).
 * جافا نقي — قابل للاختبار على JVM.
 *
 * البصمة: 16×16 متوسط سطوع (256 قيمة) + نسبة الحبر (نسبة البكسلات الأغمق
 * من متوسط الإطار بـ25 مستوى). المقارنة بتتم بعد الثبات فقط.
 */
final class PageSig {

    static final int N = 16;

    private PageSig() {}

    static int[] fingerprint(byte[] y, int w, int h) {
        int[] sig = new int[N * N];
        int bw = Math.max(1, w / N), bh = Math.max(1, h / N);
        for (int by = 0; by < N; by++) {
            for (int bx = 0; bx < N; bx++) {
                long sum = 0; int n = 0;
                int y0 = by * bh, y1 = Math.min(h, y0 + bh);
                int x0 = bx * bw, x1 = Math.min(w, x0 + bw);
                for (int yy = y0; yy < y1; yy += 2) {
                    int base = yy * w;
                    for (int xx = x0; xx < x1; xx += 2) { sum += y[base + xx] & 0xFF; n++; }
                }
                sig[by * N + bx] = n == 0 ? 0 : (int) (sum / n);
            }
        }
        return sig;
    }

    static int diff(int[] a, int[] b) {
        if (a == null || b == null || a.length != b.length) return 999;
        long sum = 0;
        for (int i = 0; i < a.length; i++) sum += Math.abs(a[i] - b[i]);
        return (int) (sum / a.length);
    }

    /** نسبة الحبر: بكسلات أغمق من (متوسط الإطار - 25). */
    static double inkRatio(byte[] y, int w, int h) {
        long sum = 0; int n = 0;
        for (int i = 0; i < w * h; i += 7) { sum += y[i] & 0xFF; n++; }
        if (n == 0) return 0;
        int mean = (int) (sum / n);
        int thr = mean - 25;
        int dark = 0; int total = 0;
        for (int i = 0; i < w * h; i += 7) {
            if ((y[i] & 0xFF) < thr) dark++;
            total++;
        }
        return total == 0 ? 0 : dark / (double) total;
    }

    /** نتيجة القرار: هل دي صفحة جديدة؟ وهل هي «مشابهة» (للمراجعة)؟ */
    static final class Decision {
        boolean newPage;
        boolean similar;
        int diff;
    }

    /**
     * @param thresh عتبة فرق البصمة (سريع 12، متوازن 15، متحفظ 18)
     */
    static Decision decide(int[] prevSig, int[] curSig,
                           double prevInk, double curInk, int thresh) {
        Decision d = new Decision();
        d.diff = diff(prevSig, curSig);
        if (prevSig == null) {
            d.newPage = true;      // أول صفحة في الجلسة
            return d;
        }
        double inkDelta = Math.abs(curInk - prevInk);
        boolean enough = d.diff >= thresh && (inkDelta >= 0.008 || d.diff >= thresh * 1.6);
        // «مشابهة» معناها: الفرق قريب من العتبة **و** كمية الحبر زي الصفحة السابقة
        // (يعني صفحة حقيقية مش إيد عدّت — الإيد بترفع نسبة الحبر بفارق كبير)
        d.similar = !enough && d.diff >= thresh * 0.8 && inkDelta < 0.02;
        d.newPage = enough || d.similar;
        return d;
    }
}
