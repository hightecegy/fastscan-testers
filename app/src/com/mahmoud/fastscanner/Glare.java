package com.mahmoud.fastscanner;

/**
 * إزالة اللمعة/الانعكاس: بيكشف المناطق المشبعة الكبيرة (لمعة الفلاش) ويهدّي سطوعها
 * لحد أفتح لون للورق، مع الحفاظ على النص اللي تحتها. مناطق صغيرة (نص أبيض) مبتلمسش.
 * كود نقي (من غير أندرويد) عشان يتقاس بنش ميلي.
 */
final class Glare {
    private Glare() {}

    /** نسبة مساحة الصفحة اللي كانت مشبعة (للتقرير). */
    static double lastRatio;
    /** هل اللمعة كبيرة لدرجة إن الصفحة محتاجة مراجعة؟ */
    static boolean lastNeedsReview;

    private static final int SAT = 245;          // عتبة التشبع
    private static final double MIN_BLOB = 0.004; // ٠٫٤٪ من الصفحة = لمعة كبيرة

    static void removeGlare(int[] px, int w, int h) {
        lastRatio = 0;
        lastNeedsReview = false;
        int n = w * h;
        if (n <= 0) return;
        int[] luma = new int[n];
        long sum = 0;
        int cnt = 0;
        for (int i = 0; i < n; i++) {
            int c = px[i];
            int l = ((c >> 16 & 0xFF) * 77 + (c >> 8 & 0xFF) * 150 + (c & 0xFF) * 29) >> 8;
            luma[i] = l;
            if (l >= 150 && l < SAT) { sum += l; cnt++; }
        }
        int paper = cnt > 0 ? (int) (sum / cnt) : 220;
        if (paper < 180) paper = 180;
        if (paper > 240) paper = 240;

        boolean[] seen = new boolean[n];
        int[] queue = new int[Math.min(n, 1 << 20)];
        long totalSat = 0, keptSat = 0;
        int minBlob = Math.max(24, (int) (n * MIN_BLOB));
        for (int i = 0; i < n; i++) {
            if (seen[i] || luma[i] < SAT) continue;
            // BFS على المكوّن المتصل
            int head = 0, tail = 0;
            queue[tail++] = i;
            seen[i] = true;
            int area = 0;
            while (head < tail) {
                int idx = queue[head++];
                area++;
                int x = idx % w, y = idx / w;
                if (x > 0) { int j = idx - 1; if (!seen[j] && luma[j] >= SAT) { seen[j] = true; if (tail < queue.length) queue[tail++] = j; } }
                if (x < w - 1) { int j = idx + 1; if (!seen[j] && luma[j] >= SAT) { seen[j] = true; if (tail < queue.length) queue[tail++] = j; } }
                if (y > 0) { int j = idx - w; if (!seen[j] && luma[j] >= SAT) { seen[j] = true; if (tail < queue.length) queue[tail++] = j; } }
                if (y < h - 1) { int j = idx + w; if (!seen[j] && luma[j] >= SAT) { seen[j] = true; if (tail < queue.length) queue[tail++] = j; } }
            }
            totalSat += area;
            if (area < minBlob) continue;
            keptSat += area;
            // تخفيف: ننزّل السطوع لحد الورق مع الحفاظ على النسبة بين القنوات
            for (int k = 0; k < tail; k++) {
                int idx = queue[k];
                int c = px[idx];
                int r = c >> 16 & 0xFF, g = c >> 8 & 0xFF, b = c & 0xFF;
                int l = luma[idx];
                if (l <= paper) continue;
                float f = paper / (float) l;
                r = Math.min(255, Math.round(r * f));
                g = Math.min(255, Math.round(g * f));
                b = Math.min(255, Math.round(b * f));
                px[idx] = 0xFF000000 | (r << 16) | (g << 8) | b;
            }
        }
        lastRatio = n == 0 ? 0 : totalSat / (double) n;
        lastNeedsReview = keptSat / (double) n >= 0.02;
    }
}
