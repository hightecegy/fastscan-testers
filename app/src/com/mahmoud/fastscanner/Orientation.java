package com.mahmoud.fastscanner;

/**
 * كشف اتجاه الصفحة من النص/الحبر (مطبوع أو مكتوب بإيد).
 *
 * الفكرة: النص بيتكتب في أسطر، فلو جمعنا الحبر في اتجاه الأسطر بتطلع صفوف مليانة
 * وصفوف فاضية (تباين عالي)، ولو جمعناه في الاتجاه العمودي بيتوزع بانتظام (تباين أقل).
 * بنقارن معامل التباين للصفوف وللأعمدة ونختار الأعلى.
 *
 * منطق نقي (int[] ARGB) عشان يتختبر على JVM.
 */
final class Orientation {

    private Orientation() {}

    /**
     * درجات اللف المقترحة: 0 أو 90.
     * لو الأسطر رأسية (تباين الأعمدة أعلى) الصفحة محتاجة لف 90° مع عقارب الساعة.
     * ملاحظة: التمييز بين 90 و270 (وكذلك 0 و180) مش ممكن من إسقاط الحبر — التباين
     * واحد في الحالتين — فبناخد 90 كافتراضي (الحالة الغالبة: تلفّ الموبايل يمين
     * وانت بتصوّر صفحة طولية)، والزائد بيتظبط بزر «تدوير» في المحرر.
     */
    static int best(int[] argb, int w, int h) {
        double[] s = scores(argb, w, h);
        if (s == null) return 0;
        if (s[1] > s[0] * 1.06) return 90;
        return 0;
    }


    /**
     * قياس دورية السطور: بنجيب إسقاط الحبر على المحورين، ونحسب autocorrelation
     * لكل واحد ونشوف أوضح قمة في مدى 8–60 بكسل. السطور بتدي دورية واضحة في
     * اتجاهها، فالمحور اللي دوريته أوضح هو اتجاه السطور.
     *
     * بيدّي {وضوح الصفوف, وضوح الأعمدة, طاقة حواف أفقية, طاقة حواف رأسية}
     * أو null لو مفيش حبر كفاية.
     */
    static double[] periodicity(int[] argb, int w, int h) {
        if (argb == null || w < 32 || h < 32) return null;
        int[] sz = Resize.fit(w, h, 700);
        int[] small = Resize.downscale(argb, w, h, sz[0], sz[1]);
        int sw = sz[0], sh = sz[1];
        int[] gray = new int[sw * sh];
        for (int i = 0; i < gray.length; i++) gray[i] = Enhance.luma(small[i]);
        int thr = Enhance.otsu(gray);
        double[] row = new double[sh];
        double[] col = new double[sw];
        long total = 0;
        long gx = 0, gy = 0;
        for (int y = 0; y < sh; y++) {
            int base = y * sw;
            for (int x = 0; x < sw; x++) {
                int v = gray[base + x];
                if (v <= thr) {
                    row[y] += 1;
                    col[x] += 1;
                    total++;
                }
                if (x > 0) gx += Math.abs(v - gray[base + x - 1]);
                if (y > 0) gy += Math.abs(v - gray[base - sw + x]);
            }
        }
        if (total < (long) sw * sh * 0.002) return null;
        double rc = peakClarity(row);
        double cc = peakClarity(col);
        return new double[]{rc, cc, gx / (double) (sw * sh), gy / (double) (sw * sh)};
    }

    /** وضوح أقوى قمة autocorrelation في مدى 8–60 بكسل (منسوب للتباين). */
    static double peakClarity(double[] v) {
        if (v == null || v.length < 20) return 0;
        double mean = 0;
        for (double x : v) mean += x;
        mean /= v.length;
        double var = 0;
        for (double x : v) var += (x - mean) * (x - mean);
        var /= v.length;
        if (var <= 1e-12) return 0;
        double best = 0;
        int maxLag = Math.min(60, v.length / 3);
        for (int lag = 8; lag <= maxLag; lag++) {
            double ac = 0;
            int n = 0;
            for (int i = 0; i + lag < v.length; i++) {
                ac += (v[i] - mean) * (v[i + lag] - mean);
                n++;
            }
            if (n == 0) continue;
            ac /= n;
            if (ac > best) best = ac;
        }
        return best / var;
    }

    /**
     * الاتجاه من الدورية: 90 لو دورية الأعمدة أوضح، 0 لو دورية الصفوف أوضح،
     * -1 لو الاتنين ضعيفين أو متقاربين.
     */
    static int bestPeriodic(int[] argb, int w, int h) {
        double[] m = periodicity(argb, w, h);
        if (m == null) return -1;
        double rowC = m[0], colC = m[1];
        boolean rowStrong = rowC >= 0.10, colStrong = colC >= 0.10;
        if (rowStrong && colStrong) {
            if (colC > rowC * 1.15) return 90;
            if (rowC > colC * 1.15) return 0;
            return -1;
        }
        if (colStrong && !rowStrong) return 90;
        if (rowStrong && !colStrong) return 0;
        return -1;
    }

    /** احتياطي: طاقة الحواف — النص الأفقي بيدي حواف أفقية أكتر. */
    static int bestEdgeEnergy(int[] argb, int w, int h) {
        double[] m = periodicity(argb, w, h);
        if (m == null) return -1;
        double hx = m[2], hy = m[3];
        if (hy > hx * 1.12) return 0;        // حواف أفقية أكتر = سطور أفقية
        if (hx > hy * 1.12) return 90;
        return -1;
    }

    /** [معامل تباين الصفوف، معامل تباين الأعمدة] — الأعلى هو اتجاه الأسطر. */
    static double[] scores(int[] argb, int w, int h) {
        if (argb == null || w < 32 || h < 32) return null;
        int[] sz = Resize.fit(w, h, 700);
        int[] small = Resize.downscale(argb, w, h, sz[0], sz[1]);
        int sw = sz[0], sh = sz[1];
        int[] gray = new int[sw * sh];
        for (int i = 0; i < gray.length; i++) gray[i] = Enhance.luma(small[i]);
        int thr = Enhance.otsu(gray);
        // الحبر أغمق من العتبة (الورق فاتح)
        double[] row = new double[sh];
        double[] col = new double[sw];
        long total = 0;
        for (int y = 0; y < sh; y++) {
            int base = y * sw;
            for (int x = 0; x < sw; x++) {
                if (gray[base + x] <= thr) {
                    row[y] += 1;
                    col[x] += 1;
                    total++;
                }
            }
        }
        if (total < (long) sw * sh * 0.002) return null;   // صفحة فاضية تقريبًا
        // متوسط الحبر لكل بكسل في الصف/العمود (عشان المقارنة تبقى على نفس المقياس)
        for (int y = 0; y < sh; y++) row[y] /= sw;
        for (int x = 0; x < sw; x++) col[x] /= sh;
        return new double[]{cv(row), cv(col)};
    }

    /** معامل التباين: الانحراف المعياري ÷ المتوسط. */
    static double cv(double[] v) {
        if (v.length == 0) return 0;
        double m = 0;
        for (double x : v) m += x;
        m /= v.length;
        if (m <= 1e-9) return 0;
        double s = 0;
        for (double x : v) s += (x - m) * (x - m);
        s = Math.sqrt(s / v.length);
        return s / m;
    }
}
