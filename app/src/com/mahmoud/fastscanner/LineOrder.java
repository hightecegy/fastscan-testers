package com.mahmoud.fastscanner;

import java.util.List;

/**
 * ترتيب سطور الصفحة قبل القراءة: السطور اللي فيها مكوّنات رقمية الأول
 * (سطر «قرار وزاري رقم» عادةً)، والباقي مؤجّل لآخر القائمة — بيتأجل مش بيتشال.
 * كله من مصفوفة الرمادي اللي في الذاكرة أصلًا: مفيش OCR ومفيش تخصيص ذاكرة جديدة.
 *
 * جوّه المرشّحين، اللي عنده أطول «سلسلة أرقام متلاصقة» بيتقرا الأول — لأن رقم القرار
 * 12 رقم ملزوقين في سلسلة واحدة، بينما الرقم القومي عادةً مقسوم (9 + 5).
 */
final class LineOrder {

    /** أقل عدد مكوّنات رقمية يخلّي السطر «مرشّح» يتقرا بدري. */
    static final int MIN_BLOBS = 6;
    /** عرض المكوّن الرقمي المتوقع على عرض تحليل 2000px. */
    static final int BLOB_MIN_W = 4;
    static final int BLOB_MAX_W = 40;
    /** أقصى فجوة بين مكوّنين يفضلوا في نفس سلسلة الأرقام. */
    static final int CLUSTER_GAP = 8;

    private LineOrder() {}

    /** عدد المكوّنات الرقمية بس (بدون سلسلة). */
    static int digitBlobs(int[] gray, int W, int H, int thr, int[] line) {
        int[] out = new int[2];
        digitStats(gray, W, H, thr, line, out);
        return out[0];
    }

    /**
     * إحصاء السطر: out[0] = عدد المكوّنات الرقمية، out[1] = أطول سلسلة متلاصقة منهم.
     * عمود بيتعدّ حبر لو فيه سُدس ارتفاع السطر ظلام، الفجوات ≤2px بتتقفل (الأرقام بتتلزق)،
     * والمجموعات اللي عرضها 4–40px هي اللي بتتعدّ.
     */
    static void digitStats(int[] gray, int W, int H, int thr, int[] line, int[] out) {
        out[0] = 0;
        out[1] = 0;
        if (gray == null || line == null || W <= 0) return;
        int y0 = Math.max(0, line[0]);
        int y1 = Math.min(H, line[1]);
        if (y1 - y0 < 4) return;
        int need = Math.max(1, (y1 - y0) / 6);
        int count = 0;
        int run = 0;
        int gap = 0;
        boolean inRun = false;
        int cluster = 0;      // عدد المكوّنات في السلسلة الحالية
        int clusterGap = 0;   // فجوة من آخر مكوّن مقفول
        int best = 0;
        for (int x = 0; x < W; x++) {
            int dark = 0;
            int base = y0 * W + x;
            for (int y = y0; y < y1; y++) {
                if (gray[base] < thr) dark++;
                base += W;
            }
            boolean ink = dark >= need;
            if (ink) {
                if (!inRun) {
                    inRun = true;
                    run = 0;
                    gap = 0;
                }
                run += gap + 1;
                gap = 0;
                if (cluster > 0 && clusterGap > CLUSTER_GAP) { cluster = 0; }
                clusterGap = 0;
            } else if (inRun) {
                gap++;
                if (gap > 2) {
                    if (run >= BLOB_MIN_W && run <= BLOB_MAX_W) {
                        count++;
                        cluster++;
                        if (cluster > best) best = cluster;
                    } else {
                        cluster = 0;
                    }
                    inRun = false;
                    run = 0;
                    gap = 0;
                }
            } else if (count > 0) {
                clusterGap++;
            }
        }
        if (inRun && run >= BLOB_MIN_W && run <= BLOB_MAX_W) {
            count++;
            cluster++;
            if (cluster > best) best = cluster;
        }
        out[0] = count;
        out[1] = best;
    }

    /**
     * ترتيب القراءة: المرشّحون (اللي عندهم ≥ MIN_BLOBS مكوّن) بترتيب أطول سلسلة أرقام،
     * وبعدهم المؤجّلون بترتيبهم الأصلي. بيرجّع كل السطور — مفيش سطر بيتشال.
     * counts: عدد المكوّنات لكل سطر، clusters: أطول سلسلة.
     */
    static int[] order(int[] gray, int W, int H, int thr, List<int[]> lines, int limit,
                       int[] counts, int[] clusters) {
        if (lines == null || limit <= 0) return new int[0];
        int n = Math.min(limit, lines.size());
        int[] blobs = new int[n];
        int[] clus = new int[n];
        int[] stats = new int[2];
        int cand = 0;
        for (int i = 0; i < n; i++) {
            digitStats(gray, W, H, thr, lines.get(i), stats);
            blobs[i] = stats[0];
            clus[i] = stats[1];
            if (blobs[i] >= MIN_BLOBS) cand++;
        }
        int[] out = new int[n];
        boolean[] used = new boolean[n];
        // المرشّحون: أطول سلسلة الأول، وبعدين الأصلي (اختيار بسيط بدون فرز كامل)
        for (int k = 0; k < cand; k++) {
            int pick = -1;
            for (int i = 0; i < n; i++) {
                if (used[i] || blobs[i] < MIN_BLOBS) continue;
                if (pick < 0 || clus[i] > clus[pick]) pick = i;
            }
            if (pick < 0) break;
            used[pick] = true;
            out[k] = pick;
        }
        int b = cand;
        for (int i = 0; i < n; i++) if (!used[i]) out[b++] = i;
        if (counts != null && counts.length >= n) System.arraycopy(blobs, 0, counts, 0, n);
        if (clusters != null && clusters.length >= n) System.arraycopy(clus, 0, clusters, 0, n);
        return out;
    }

    /** وصف مختصر للترتيب في اللوج: المرشّحة | المؤجّلة. */
    static String describe(int[] order, int cand) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < order.length; i++) {
            if (i > 0) sb.append(',');
            if (i == cand) sb.append('|');
            sb.append(order[i]);
        }
        return sb.toString();
    }
}
