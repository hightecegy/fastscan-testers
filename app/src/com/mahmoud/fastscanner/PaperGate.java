package com.mahmoud.fastscanner;

/**
 * بوّابة «هل ده ورق فعلي؟» وقرار «الصفحة اتقلبت؟» — منطق نقي (بدون أندرويد)
 * عشان يتختبر على JVM، ومستخدم من المسح السريع في ScannerActivity.
 */
final class PaperGate {

    private PaperGate() {}

    /** مساحة مضلّع بأربع نقاط (كسور) — قيمة مطلقة. */
    static double area(float[] q) {
        double a = 0;
        for (int i = 0; i < 4; i++) {
            int j = (i + 1) % 4;
            a += q[i * 2] * q[j * 2 + 1] - q[j * 2] * q[i * 2 + 1];
        }
        return Math.abs(a) / 2.0;
    }

    /** محدّب: كل الضربات الاتجاهية لنفس الإشارة (وبتسمح بتقوّس خفيف). */
    static boolean convex(float[] q) {
        int sign = 0;
        for (int i = 0; i < 4; i++) {
            int j = (i + 1) % 4;
            int k = (i + 2) % 4;
            double ax = q[j * 2] - q[i * 2], ay = q[j * 2 + 1] - q[i * 2 + 1];
            double bx = q[k * 2] - q[j * 2], by = q[k * 2 + 1] - q[j * 2 + 1];
            double cross = ax * by - ay * bx;
            if (Math.abs(cross) < 1e-9) continue;
            int s = cross > 0 ? 1 : -1;
            if (sign == 0) sign = s;
            else if (s != sign) return false;
        }
        return sign != 0;
    }

    /**
     * الورقة عادة أفتح من اللي حواليها. بنقيس متوسط السطوع جوه الرباعي
     * ونقارنه بالكادر كله: لو مش أفتح بشكل واضح، مش ورق (سرير، سجادة، حيطة).
     */
    static boolean brightnessOk(int[] gray, int w, int h, float[] q) {
        if (gray == null || q == null || q.length < 8 || w < 8 || h < 8) return false;
        double sumIn = 0, sumOut = 0;
        int nIn = 0, nOut = 0;
        for (int y = 0; y < h; y += 2) {
            for (int x = 0; x < w; x += 2) {
                int v = gray[y * w + x];
                if (inside(q, (x + 0.5) / w, (y + 0.5) / h)) {
                    sumIn += v;
                    nIn++;
                } else {
                    sumOut += v;
                    nOut++;
                }
            }
        }
        if (nIn < 40 || nOut < 40) return false;
        double in = sumIn / nIn, out = sumOut / nOut;
        if (in < 95) return false;                     // أغمق من كده مش ورقة
        return in >= out * 1.12 || in >= 150;          // أفتح من الخلفية أو فاتح جدًا
    }

    /** النقطة جوه الرباعي؟ */
    static boolean inside(float[] q, double px, double py) {
        int sign = 0;
        for (int i = 0; i < 4; i++) {
            int j = (i + 1) % 4;
            double ax = q[j * 2] - q[i * 2], ay = q[j * 2 + 1] - q[i * 2 + 1];
            double bx = px - q[i * 2], by = py - q[i * 2 + 1];
            double cross = ax * by - ay * bx;
            if (Math.abs(cross) < 1e-12) continue;
            int s = cross > 0 ? 1 : -1;
            if (sign == 0) sign = s;
            else if (s != sign) return false;
        }
        return sign != 0;
    }

    /** نسبة أبعاد الرباعي: متوسط العرض / متوسط الطول. */
    static double aspect(float[] q) {
        double wTop = dist(q[0], q[1], q[2], q[3]);
        double wBot = dist(q[6], q[7], q[4], q[5]);
        double hLeft = dist(q[0], q[1], q[6], q[7]);
        double hRight = dist(q[2], q[3], q[4], q[5]);
        double w = (wTop + wBot) / 2, h = (hLeft + hRight) / 2;
        if (h < 1e-6) return 0;
        return w / h;
    }

    static double dist(double x1, double y1, double x2, double y2) {
        return Math.hypot(x2 - x1, y2 - y1);
    }

    /**
     * هل الرباعي «ورق فعلي» يستاهل لقطة؟
     *
     * @param minAreaFrac  أقل مساحة مقبولة كنسبة من الكادر (مثلاً 0.15)
     * @param minConf      أقل ثقة كشف
     * @param maxOutside   أقصى نسبة من الورقة مسموح تطلع برة الكادر (0.15 = 85% جوه)
     */
    static boolean paperOk(float[] q, double conf, double minAreaFrac, double minConf,
                           double maxOutside) {
        if (q == null || q.length < 8) return false;
        if (conf < minConf) return false;
        if (!convex(q)) return false;
        double a = area(q);
        if (a < minAreaFrac) return false;
        if (a > 0.98) return false;                    // الورقة مش الكادر كله
        double ar = aspect(q);
        if (ar < 0.40 || ar > 2.50) return false;
        // نسبة الورقة اللي جوه الكادر: نقصّ مساحة الرباعي المقطوع على حدود الكادر
        float[] clipped = new float[8];
        for (int i = 0; i < 8; i++) clipped[i] = Math.max(0f, Math.min(1f, q[i]));
        double inside = area(clipped);
        if (inside <= 1e-6) return false;
        double outside = 1.0 - Math.min(1.0, inside / a);
        return outside <= maxOutside;
    }

    /**
     * هل الصفحة اتقلبت؟ (نستخدمها عشان نفتح القفل)
     * يتفتح لو الرباعي الجديد اتحرك بشكل واضح أو مساحته اتغيرت كتير.
     */
    static boolean pageChanged(float[] prev, float[] now, double minShiftFrac, double minAreaChange) {
        if (prev == null || now == null) return false;
        double shift = 0;
        for (int i = 0; i < 4; i++) {
            shift = Math.max(shift, dist(prev[i * 2], prev[i * 2 + 1], now[i * 2], now[i * 2 + 1]));
        }
        if (shift >= minShiftFrac) return true;
        double a1 = area(prev), a2 = area(now);
        if (a1 <= 1e-6) return false;
        return Math.abs(a2 - a1) / a1 >= minAreaChange;
    }

    /** dHash 64-bit لبصمة الصفحة: 8×8 فروق أفقية بعد تصغير الصورة الرمادية. */
    static long dhash(byte[] y, int w, int h) {
        if (y == null || w < 9 || h < 8) return 0;
        int cw = 9, ch = 8;
        int[] cell = new int[cw * ch];
        for (int cy = 0; cy < ch; cy++) {
            int y0 = cy * h / ch, y1 = Math.max(y0 + 1, (cy + 1) * h / ch);
            for (int cx = 0; cx < cw; cx++) {
                int x0 = cx * w / cw, x1 = Math.max(x0 + 1, (cx + 1) * w / cw);
                long sum = 0;
                int n = 0;
                for (int yy = y0; yy < y1; yy++) {
                    int row = yy * w;
                    for (int xx = x0; xx < x1; xx++) {
                        sum += y[row + xx] & 0xFF;
                        n++;
                    }
                }
                cell[cy * cw + cx] = n == 0 ? 0 : (int) (sum / n);
            }
        }
        long hash = 0;
        int bit = 0;
        for (int cy = 0; cy < ch; cy++) {
            for (int cx = 0; cx < cw - 1; cx++) {
                if (cell[cy * cw + cx] > cell[cy * cw + cx + 1]) hash |= (1L << bit);
                bit++;
            }
        }
        return hash;
    }

    static int hamming(long a, long b) {
        return Long.bitCount(a ^ b);
    }
}
