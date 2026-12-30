package com.mahmoud.fastscanner;

/**
 * حدة الإطار وبصمة الصفحة — نقية (byte[] Y) عشان تتختبر على JVM.
 * الحدة = variance of Laplacian على مساحة الورقة عند ~320px.
 * البصمة = aHash 8×8 (64 بت) على نفس المساحة.
 */
final class Sharp {

    private Sharp() {}

    /** variance of Laplacian على مساحة الورقة (أعلى = أنضف). */
    static double laplacianVar(byte[] y, int w, int h, float[] rect) {
        if (y == null || w < 32 || h < 32) return 0;
        int x0 = 0, y0 = 0, x1 = w, y1 = h;
        if (rect != null && rect.length == 4) {
            x0 = Math.max(0, (int) (rect[0] * w)); y0 = Math.max(0, (int) (rect[1] * h));
            x1 = Math.min(w, (int) (rect[2] * w)); y1 = Math.min(h, (int) (rect[3] * h));
        }
        if (x1 - x0 < 24 || y1 - y0 < 24) return 0;
        int rw = x1 - x0, rh = y1 - y0;
        // نصغّر لـ~320px عشان التكلفة تبقى ثابتة
        int step = Math.max(1, Math.max(rw, rh) / 320);
        int sw = rw / step, sh = rh / step;
        if (sw < 24 || sh < 24) return 0;
        double sum = 0, sum2 = 0;
        int n = 0;
        for (int yy = 1; yy < sh - 1; yy++) {
            int base = (y0 + yy * step) * w + x0;
            for (int xx = 1; xx < sw - 1; xx++) {
                int i = base + xx * step;
                int c = y[i] & 0xFF;
                int lap = 4 * c - (y[i - step] & 0xFF) - (y[i + step] & 0xFF)
                        - (y[i - step * w] & 0xFF) - (y[i + step * w] & 0xFF);
                sum += lap;
                sum2 += (double) lap * lap;
                n++;
            }
        }
        if (n == 0) return 0;
        double mean = sum / n;
        return sum2 / n - mean * mean;
    }

    /** aHash 8×8 على مساحة الورقة. */
    static long aHash(byte[] y, int w, int h, float[] rect) {
        if (y == null || w < 8 || h < 8) return 0L;
        int x0 = 0, y0 = 0, x1 = w, y1 = h;
        if (rect != null && rect.length == 4) {
            x0 = Math.max(0, (int) (rect[0] * w)); y0 = Math.max(0, (int) (rect[1] * h));
            x1 = Math.min(w, (int) (rect[2] * w)); y1 = Math.min(h, (int) (rect[3] * h));
        }
        if (x1 - x0 < 8 || y1 - y0 < 8) return 0L;
        int[] cell = new int[64];
        int rw = x1 - x0, rh = y1 - y0;
        for (int cy = 0; cy < 8; cy++) {
            int ay = y0 + cy * rh / 8, by = Math.max(ay + 1, y0 + (cy + 1) * rh / 8);
            for (int cx = 0; cx < 8; cx++) {
                int ax = x0 + cx * rw / 8, bx = Math.max(ax + 1, x0 + (cx + 1) * rw / 8);
                long s = 0; int n = 0;
                for (int yy = ay; yy < by; yy += 2) {
                    int row = yy * w;
                    for (int xx = ax; xx < bx; xx += 2) { s += y[row + xx] & 0xFF; n++; }
                }
                cell[cy * 8 + cx] = n == 0 ? 0 : (int) (s / n);
            }
        }
        long sum = 0;
        for (int v : cell) sum += v;
        int mean = (int) (sum / 64);
        long hash = 0L;
        for (int i = 0; i < 64; i++) if (cell[i] > mean) hash |= (1L << i);
        return hash;
    }
}
