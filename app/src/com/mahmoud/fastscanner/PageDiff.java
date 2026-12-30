package com.mahmoud.fastscanner;

/**
 * كشف «الصفحة اتقلبت؟» بفرق متوسط مطلق على شبكة 8×8 متوسط سطوع.
 * المنطق نقي (بدون أندرويد) عشان يتختبر على JVM.
 *
 * الفكرة: بنقارن متوسط السطوع في 64 خلية بين الفريمين. صفحة جديدة أو قلب ورقة
 * بيغيّر المتوسطات بشكل واضح، بينما ميل بسيط أو اهتزاز إيد بيفضل صغير.
 */
final class PageDiff {

    /** شبكة 16×16 خلية (أدق من 8×8: صفحتين نص مختلفين بيبانوا). */
    static final int N = 16;

    /** عتبة «الفريم اتغيّر»: متوسط الفرق المطلق على 0..255. */
    static final double TURN_THRESHOLD = 3.0;

    /** عتبة «نفس الصفحة بالظبط» — أقل من كده مفيش تصوير تاني لنفس الصفحة. */
    static final double SAME_THRESHOLD = 2.0;

    private PageDiff() {}

    /**
     * شبكة 32×32 — أدق بكتير من 16×16: على معاينة الكاميرا 16×16 بتلخّص الصفحة كلها
     * في متوسطات فبتشوف صفحتين مختلفين متشابهين (فرق 0.2–0.7)، و32×32 بتشوف السطور والأرقام.
     */
    static final int NF = 32;

    /** شبكة 32×32 متوسط سطوع جوه مستطيل الورقة. */
    static int[] gridFine(byte[] y, int w, int h, float[] rect) {
        if (y == null || w < NF || h < NF) return null;
        int x0 = 0, y0 = 0, x1 = w, y1 = h;
        if (rect != null && rect.length == 4) {
            x0 = (int) (rect[0] * w); y0 = (int) (rect[1] * h);
            x1 = (int) (rect[2] * w); y1 = (int) (rect[3] * h);
            x0 = Math.max(0, Math.min(w - 1, x0)); y0 = Math.max(0, Math.min(h - 1, y0));
            x1 = Math.max(x0 + 1, Math.min(w, x1)); y1 = Math.max(y0 + 1, Math.min(h, y1));
        }
        int rw = x1 - x0, rh = y1 - y0;
        if (rw < NF || rh < NF) return null;
        int[] g = new int[NF * NF];
        for (int cy = 0; cy < NF; cy++) {
            int a0 = y0 + cy * rh / NF, a1 = Math.max(a0 + 1, y0 + (cy + 1) * rh / NF);
            for (int cx = 0; cx < NF; cx++) {
                int b0 = x0 + cx * rw / NF, b1 = Math.max(b0 + 1, x0 + (cx + 1) * rw / NF);
                long sum = 0; int n = 0;
                for (int yy = a0; yy < a1; yy++) {
                    int row = yy * w;
                    for (int xx = b0; xx < b1; xx++) { sum += y[row + xx] & 0xFF; n++; }
                }
                g[cy * NF + cx] = n == 0 ? 0 : (int) (sum / n);
            }
        }
        return g;
    }

    /** شبكة 8×8 متوسط سطوع (0..255) من مستوى Y. */
    static int[] grid(byte[] y, int w, int h) {
        if (y == null || w < N || h < N) return null;
        int[] g = new int[N * N];
        for (int cy = 0; cy < N; cy++) {
            int y0 = cy * h / N, y1 = Math.max(y0 + 1, (cy + 1) * h / N);
            for (int cx = 0; cx < N; cx++) {
                int x0 = cx * w / N, x1 = Math.max(x0 + 1, (cx + 1) * w / N);
                long sum = 0;
                int n = 0;
                for (int yy = y0; yy < y1; yy++) {
                    int row = yy * w;
                    for (int xx = x0; xx < x1; xx++) {
                        sum += y[row + xx] & 0xFF;
                        n++;
                    }
                }
                g[cy * N + cx] = n == 0 ? 0 : (int) (sum / n);
            }
        }
        return g;
    }

    /** متوسط الفرق المطلق بين شبكتين (0..255). */
    static double mad(int[] a, int[] b) {
        if (a == null || b == null || a.length != b.length) return 255.0;
        long sum = 0;
        for (int i = 0; i < a.length; i++) sum += Math.abs(a[i] - b[i]);
        return (double) sum / a.length;
    }


    /**
     * ملف الحبر: نسبة البكسلات الغامقة في 16 شريط أفقي (بتجمع 1.0).
     * بيوصف محتوى الصفحة نفسها، فبيفرّق بين صفحة وصفحة تانية مش بين حركة وإيد.
     */
    static double[] inkProfile(byte[] y, int w, int h) {
        if (y == null || w < 16 || h < 16) return null;
        double[] prof = new double[16];
        long sum = 0;
        int n = 0;
        for (int j = 0; j < h; j += 2) {
            int base = j * w;
            for (int i = 0; i < w; i += 2) {
                sum += y[base + i] & 0xFF;
                n++;
            }
        }
        if (n == 0) return null;
        int mean = (int) (sum / n);
        int thr = mean - 25;
        long ink = 0;
        for (int j = 0; j < h; j += 2) {
            int band = j * 16 / h;
            int base = j * w;
            for (int i = 0; i < w; i += 2) {
                if ((y[base + i] & 0xFF) < thr) {
                    prof[band] += 1;
                    ink++;
                }
            }
        }
        if (ink < 20) return null;                 // مفيش حبر كفاية
        for (int i = 0; i < 16; i++) prof[i] /= ink;
        return prof;
    }

    /** مسافة بين ملفين حبر (0..1): مجموع الفروق ÷ 2. */
    static double profileDist(double[] a, double[] b) {
        if (a == null || b == null || a.length != b.length) return 1.0;
        double s = 0;
        for (int i = 0; i < a.length; i++) s += Math.abs(a[i] - b[i]);
        return Math.min(1.0, s / 2.0);
    }

    /** الفريم اتغيّر بشكل يستاهل فتح القفل؟ */
    static boolean turned(int[] a, int[] b) {
        return mad(a, b) >= TURN_THRESHOLD;
    }

    /** نفس الصفحة؟ (بتمنع تصوير نفس الصفحة تاني) */
    static boolean samePage(int[] a, int[] b) {
        return a != null && b != null && mad(a, b) < SAME_THRESHOLD;
    }

    // ---- نسخ محدودة بمنطقة الورقة (rect = {x0,y0,x1,y1} كسور 0..1) ----

    /** شبكة سطوع جوه مستطيل الورقة بس (عشان حركة الإيد/ظل بره الورقة ما تتحسبش). */
    static int[] grid(byte[] y, int w, int h, float[] rect) {
        if (rect == null) return grid(y, w, h);
        int x0 = (int) (rect[0] * w), y0 = (int) (rect[1] * h);
        int x1 = (int) (rect[2] * w), y1 = (int) (rect[3] * h);
        x0 = Math.max(0, Math.min(w - 1, x0)); y0 = Math.max(0, Math.min(h - 1, y0));
        x1 = Math.max(x0 + 1, Math.min(w, x1)); y1 = Math.max(y0 + 1, Math.min(h, y1));
        if (x1 - x0 < N || y1 - y0 < N) return grid(y, w, h);
        int rw = x1 - x0, rh = y1 - y0;
        int[] g = new int[N * N];
        for (int cy = 0; cy < N; cy++) {
            int a0 = y0 + cy * rh / N, a1 = Math.max(a0 + 1, y0 + (cy + 1) * rh / N);
            for (int cx = 0; cx < N; cx++) {
                int b0 = x0 + cx * rw / N, b1 = Math.max(b0 + 1, x0 + (cx + 1) * rw / N);
                long sum = 0; int n = 0;
                for (int yy = a0; yy < a1; yy++) {
                    int row = yy * w;
                    for (int xx = b0; xx < b1; xx++) { sum += y[row + xx] & 0xFF; n++; }
                }
                g[cy * N + cx] = n == 0 ? 0 : (int) (sum / n);
            }
        }
        return g;
    }

    /** ملف الحبر جوه مستطيل الورقة بس. */
    static double[] inkProfile(byte[] y, int w, int h, float[] rect) {
        if (rect == null) return inkProfile(y, w, h);
        int x0 = (int) (rect[0] * w), y0 = (int) (rect[1] * h);
        int x1 = (int) (rect[2] * w), y1 = (int) (rect[3] * h);
        x0 = Math.max(0, Math.min(w - 1, x0)); y0 = Math.max(0, Math.min(h - 1, y0));
        x1 = Math.max(x0 + 1, Math.min(w, x1)); y1 = Math.max(y0 + 1, Math.min(h, y1));
        if (x1 - x0 < 16 || y1 - y0 < 16) return inkProfile(y, w, h);
        int rw = x1 - x0, rh = y1 - y0;
        double[] prof = new double[16];
        long sum = 0; int n = 0;
        for (int j = y0; j < y1; j += 2) {
            int base = j * w;
            for (int i = x0; i < x1; i += 2) { sum += y[base + i] & 0xFF; n++; }
        }
        if (n == 0) return null;
        int mean = (int) (sum / n);
        int thr = mean - 25;
        long ink = 0;
        for (int j = y0; j < y1; j += 2) {
            int band = (j - y0) * 16 / rh;
            if (band > 15) band = 15;
            int base = j * w;
            for (int i = x0; i < x1; i += 2) {
                if ((y[base + i] & 0xFF) < thr) { prof[band] += 1; ink++; }
            }
        }
        if (ink < 20) return null;
        for (int i = 0; i < 16; i++) prof[i] /= ink;
        return prof;
    }
}
