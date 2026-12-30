package com.mahmoud.fastscanner;

/*
 * Ported from iceScan — https://github.com/ice-wocker/iceScan
 * MIT License, Copyright (c) 2026 ice-wocker. See NOTICE-iceScan.txt.
 *
 * تعديلات Scanak: اسم الحزمة، وشرح عربي، وتوصيله بفلترَي «بدون ظل» و«أبيض وأسود».
 */

/**
 * تحسين الصفحة: إزالة ظل، رمادي، أبيض وأسود.
 *
 * الفكرة الأساسية: قسمة على الخلفية — نعمل blur كبير لنطلع إضاءة الخلفية،
 * وبعدها {@code بكسل × متوسط الصورة ÷ الخلفية المحلية}. صفحة نصفها في الظل
 * ونصفها في النور بتطلع بنفس البياض بعد القسمة، وده أرخص وأقوى حل لإزالة الظل.
 *
 * الأبيض والأسود بيستخدم عتبة Bradley التكيفية (متوسط محلي × 0.88) على integral image،
 * فالتكلفة O(عدد البكسلات) والظل ما بيبقاش بيسوّد نص الصفحة زي العتبة العامة.
 */
final class Enhance {

    static final int ORIGINAL = 0;
    /** ألوان مع إزالة الظل. */
    static final int COLOR = 1;
    /** رمادي مع إزالة الظل + تمدد تباين. */
    static final int GRAY = 2;
    /** أبيض وأسود (Bradley) — الأفضل لصفحات النص وأصغر حجم. */
    static final int BW = 3;

    private Enhance() {}

    static int[] enhance(int[] px, int w, int h, int mode) {
        if (px == null || mode == ORIGINAL) return px;
        int n = px.length;
        int[] gray = new int[n];
        for (int i = 0; i < n; i++) gray[i] = luma(px[i]);

        // نافذة تقدير الإضاءة لازم تكون أكبر بكتير من سمك الخط، وإلا «الخلفية» تلمّ النص
        int illumR = Math.max(8, Math.min(w, h) / 8);
        int[] bg = boxBlur(gray, w, h, illumR);
        int mean = mean(gray);

        if (mode == COLOR) return colorNormalizeWhite(px, bg, mean);
        if (mode == GRAY) return toGray(stretch(normalize(gray, bg, mean)));
        if (mode == BW) {
            int thrR = Math.max(8, Math.min(w, h) / 12);
            return binarize(stretch(normalize(gray, bg, mean)), w, h, thrR);
        }
        return px;
    }

    static int luma(int p) {
        return ((p >> 16 & 0xff) * 77 + (p >> 8 & 0xff) * 151 + (p & 0xff) * 28) >> 8;
    }

    static int mean(int[] a) {
        long sum = 0;
        for (int v : a) sum += v;
        return (int) (sum / Math.max(1, a.length));
    }

    /** integral image (prefix sums) — صف وعمود زيادة لتسهيل حساب النافذة. */
    static long[] integral(int[] a, int w, int h) {
        int stride = w + 1;
        long[] s = new long[stride * (h + 1)];
        for (int y = 0; y < h; y++) {
            long rowSum = 0;
            for (int x = 0; x < w; x++) {
                rowSum += a[y * w + x];
                s[(y + 1) * stride + (x + 1)] = s[y * stride + (x + 1)] + rowSum;
            }
        }
        return s;
    }

    /** box blur بالـintegral image: تكلفته ثابتة مهما كان نصف القطر. */
    static int[] boxBlur(int[] a, int w, int h, int r) {
        long[] s = integral(a, w, h);
        int stride = w + 1;
        int[] out = new int[w * h];
        for (int y = 0; y < h; y++) {
            int y0 = Math.max(0, y - r);
            int y1 = Math.min(h - 1, y + r);
            for (int x = 0; x < w; x++) {
                int x0 = Math.max(0, x - r);
                int x1 = Math.min(w - 1, x + r);
                long sum = s[(y1 + 1) * stride + (x1 + 1)]
                        - s[y0 * stride + (x1 + 1)]
                        - s[(y1 + 1) * stride + x0]
                        + s[y0 * stride + x0];
                int count = (x1 - x0 + 1) * (y1 - y0 + 1);
                out[y * w + x] = (int) (sum / count);
            }
        }
        return out;
    }

    /** Otsu: العتبة اللي بتكبّر التباين بين المجموعتين. */
    static int otsu(int[] gray) {
        int[] hist = new int[256];
        long total = 0;
        long sum = 0;
        for (int v : gray) {
            int c = v < 0 ? 0 : (v > 255 ? 255 : v);
            hist[c]++;
            total++;
            sum += c;
        }
        long wB = 0;
        long sumB = 0;
        double best = -1;
        int thr = 127;
        for (int t = 0; t < 256; t++) {
            wB += hist[t];
            if (wB == 0) continue;
            long wF = total - wB;
            if (wF == 0) break;
            sumB += (long) t * hist[t];
            double mB = (double) sumB / wB;
            double mF = (double) (sum - sumB) / wF;
            double between = (double) wB * wF * (mB - mF) * (mB - mF);
            if (between > best) {
                best = between;
                thr = t;
            }
        }
        return thr;
    }

    /** تثبيت الإضاءة: بكسل × متوسط الصورة ÷ الخلفية المحلية. */
    static int[] normalize(int[] gray, int[] bg, int mean) {
        int[] out = new int[gray.length];
        for (int i = 0; i < gray.length; i++) {
            double v = (double) gray[i] * mean / Math.max(1, bg[i]);
            out[i] = clamp(v);
        }
        return out;
    }

    /**
     * ألوان مع إزالة الظل + تبييض الورق: القسمة بتساوي الإضاءة لكنها بتسيب الورق رمادي
     * عند متوسط الصورة، فبنمدد سطوع الصورة (1% من كل طرف) ونحافظ على نسب الألوان.
     */
    static int[] colorNormalizeWhite(int[] px, int[] bg, int mean) {
        // قسمة على الخلفية المحلية بتساوي الإضاءة (الظل يختفي)، وبعدها تمدد
        // بسيط 1% من كل طرف على السطوع مع الحفاظ على نسب الألوان.
        int[] out = colorNormalize(px, bg, mean);
        int n = out.length;
        int[] lum = new int[n];
        for (int i = 0; i < n; i++) lum[i] = luma(out[i]);
        int[] target = stretch(lum);
        if (target == lum) return out;
        for (int i = 0; i < n; i++) {
            int l = lum[i] < 1 ? 1 : lum[i];
            int t = target[i];
            int p = out[i];
            int r = clamp((p >> 16 & 0xff) * (double) t / l);
            int g = clamp((p >> 8 & 0xff) * (double) t / l);
            int b = clamp((p & 0xff) * (double) t / l);
            out[i] = 0xff000000 | r << 16 | g << 8 | b;
        }
        return out;
    }

    /** قيمة السطوع عند نسبة تراكمية معينة (0..1) من الهستوجرام. */
    static int percentile(int[] hist, int total, double frac) {
        long target = (long) (total * frac);
        long acc = 0;
        for (int i = 0; i < 256; i++) {
            acc += hist[i];
            if (acc >= target) return i;
        }
        return 255;
    }

    static int[] colorNormalize(int[] px, int[] bg, int mean) {
        int[] out = new int[px.length];
        for (int i = 0; i < px.length; i++) {
            double f = (double) mean / Math.max(1, bg[i]);
            int p = px[i];
            int r = clamp((p >> 16 & 0xff) * f);
            int g = clamp((p >> 8 & 0xff) * f);
            int b = clamp((p & 0xff) * f);
            out[i] = 0xff000000 | r << 16 | g << 8 | b;
        }
        return out;
    }

    /** نقص 1% من كل طرف وبعدها نمدد للمدى الكامل — أأمن من min/max مع الشواذ. */
    static int[] stretch(int[] a) {
        int[] hist = new int[256];
        for (int v : a) {
            int c = v < 0 ? 0 : (v > 255 ? 255 : v);
            hist[c]++;
        }
        int n = a.length;
        int cut = Math.max(1, n / 100);
        int lo = 0;
        int hi = 255;
        int acc = 0;
        for (int i = 0; i < 256; i++) {
            acc += hist[i];
            if (acc >= cut) {
                lo = i;
                break;
            }
        }
        acc = 0;
        for (int i = 255; i >= 0; i--) {
            acc += hist[i];
            if (acc >= cut) {
                hi = i;
                break;
            }
        }
        if (hi <= lo) return a;
        int[] out = new int[n];
        for (int i = 0; i < n; i++) {
            out[i] = clamp((a[i] - lo) * 255.0 / (hi - lo));
        }
        return out;
    }

    /** عتبة Bradley: أغمق من المتوسط المحلي بـ12% يبقى حبر. */
    static int[] binarize(int[] gray, int w, int h, int radius) {
        int[] local = boxBlur(gray, w, h, Math.max(4, radius / 2));
        int[] out = new int[gray.length];
        for (int i = 0; i < gray.length; i++) {
            out[i] = gray[i] > local[i] * 0.88 ? 0xffffffff : 0xff000000;
        }
        return out;
    }

    static int[] toGray(int[] v) {
        int[] out = new int[v.length];
        for (int i = 0; i < v.length; i++) {
            int g = clamp(v[i]);
            out[i] = 0xff000000 | g << 16 | g << 8 | g;
        }
        return out;
    }

    private static int clamp(double v) {
        if (v <= 0) return 0;
        if (v >= 255) return 255;
        return (int) v;
    }
}
