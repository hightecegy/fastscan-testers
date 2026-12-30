package com.mahmoud.fastscanner;

/**
 * تنقيح حواف الورقة بعد الكشف الأول — الهدف إن القص يقرب من جودة ماسح جوجل:
 *  1) «تثبيت الضلع»: لكل ضلع ندوّر على أقوى تدرّج حقيقي جوه شريط ±3% من طول الضلع ونحرّكه عليه.
 *  2) «توسيع على mask الورقة»: بكسلات الورقة = سطوع عالي + تشبّع منخفض، بنوسّع لحد حدودها بهامش صغير.
 *  3) «حماية الحبر»: لو التوسيع هيقرّب من بكسلات غامقة (نص) على الضلع، نرجّع الضلع لمكانه.
 * كل الدوال نقية (int[] ARGB) عشان تتختبر على JVM.
 */
final class CropRefine {

    private CropRefine() {}

    /** نتيجة التنقيح: الرباعي الجديد + عدّاد الأضلاع اللي اترجعت لحماية الحبر. */
    static final class Result {
        float[] quad;
        int edgesSnapped;
        int edgesExpanded;
        int edgesReverted;
        double maskFrac;
        double scoreBefore;
        double scoreAfter;
        boolean rejected;
    }

    static Result refine(int[] argb, int w, int h, float[] quad) { return refine(argb, w, h, quad, 1.0f); }

    static Result refine(int[] argb, int w, int h, float[] quad, float confidence) {
        Result r = new Result();
        r.quad = quad == null ? null : quad.clone();
        if (argb == null || quad == null || quad.length != 8 || w < 40 || h < 40) return r;

        // سطوع + تشبّع مرة واحدة
        int n = w * h;
        int[] lum = new int[n];
        int[] sat = new int[n];
        for (int i = 0; i < n; i++) {
            int p = argb[i];
            int rr = (p >> 16) & 0xFF, gg = (p >> 8) & 0xFF, bb = p & 0xFF;
            lum[i] = (299 * rr + 587 * gg + 114 * bb) / 1000;
            int mx = Math.max(rr, Math.max(gg, bb)), mn = Math.min(rr, Math.min(gg, bb));
            sat[i] = mx - mn;
        }

        // كل الحسابات بالبكسل (الرباعي جاي كسور 0..1) — نرجّعه كسور في الآخر
        float[] q = new float[8];
        for (int i = 0; i < 4; i++) {
            q[i * 2] = quad[i * 2] * w;
            q[i * 2 + 1] = quad[i * 2 + 1] * h;
        }
        int paper = paperLevel(lum, w, h, q);

        // ---- 1) تثبيت كل ضلع على أقوى تدرّج ----
        for (int e = 0; e < 4; e++) {
            float shift = snapEdge(lum, w, h, q, e, 0.03f);
            if (Math.abs(shift) > 0.5f) {
                moveEdge(q, e, shift, w, h);
                r.edgesSnapped++;
            }
        }

        // ---- 2) توسيع على mask الورقة (بس لو الكشف واثق) ----
        double minLum = paper * 0.80;
        int maxSat = 70;
        for (int e = 0; e < 4 && confidence >= 0.5f; e++) {
            float grow = expandToMask(lum, sat, w, h, q, e, minLum, maxSat, 0.05f);
            if (grow > 0.5f) {
                float[] before = q.clone();
                moveEdge(q, e, grow, w, h);
                // ---- 3) حماية الحبر: ممنوع نقص نص على الضلع الجديد ----
                if (edgeCutsInk(lum, w, h, q, e, paper * 0.55)) {
                    q = before;
                    r.edgesReverted++;
                } else {
                    r.edgesExpanded++;
                }
            }
        }

        // هامش أمان صغير للداخل (0.3%) — بعد كل التعديلات
        q = inset(q, 0.003f, w, h);
        r.maskFrac = areaFrac(q) / ((double) w * h);
        if (r.maskFrac < 0.05 || r.maskFrac > 0.995) { r.quad = quad.clone(); return r; }
        // ---- 4) قرار تلقائي: التنقيح يتطبّق بس لو مؤشر الجودة اتحسن فعلاً ----
        double[] oldP = parts(lum, w, h, pxQuad(quad, w, h), paper);
        double[] newP = parts(lum, w, h, q, paper);
        double sOld = oldP[0] + 1.5 * oldP[1], sNew = newP[0] + 1.5 * newP[1];
        r.scoreBefore = sOld;
        r.scoreAfter = sNew;
        // مرفوض لو الجودة ما اتحسنتش، أو لو الحبر على الحدود زاد (ممنوع قص نص)
        if (sNew > sOld - 0.005 || newP[1] > oldP[1] + 0.0005) {
            r.quad = quad.clone(); r.rejected = true; return r;
        }
        float[] out = new float[8];
        for (int i = 0; i < 4; i++) {
            out[i * 2] = Math.max(0f, Math.min(1f, q[i * 2] / w));
            out[i * 2 + 1] = Math.max(0f, Math.min(1f, q[i * 2 + 1] / h));
        }
        r.quad = out;
        return r;
    }

    /** تشخيص: مستويات الورق والتدرّج والتوسيع لكل ضلع (للتجارب على JVM). */
    static String debug(int[] argb, int w, int h, float[] quad) {
        int n = w * h;
        int[] lum = new int[n], sat = new int[n];
        for (int i = 0; i < n; i++) {
            int p = argb[i];
            int rr = (p >> 16) & 0xFF, gg = (p >> 8) & 0xFF, bb = p & 0xFF;
            lum[i] = (299 * rr + 587 * gg + 114 * bb) / 1000;
            sat[i] = Math.max(rr, Math.max(gg, bb)) - Math.min(rr, Math.min(gg, bb));
        }
        float[] qp = new float[8];
        for (int i = 0; i < 4; i++) { qp[i * 2] = quad[i * 2] * w; qp[i * 2 + 1] = quad[i * 2 + 1] * h; }
        int paper = paperLevel(lum, w, h, qp);
        StringBuilder sb = new StringBuilder("paper=" + paper);
        for (int e = 0; e < 4; e++) {
            float sh = snapEdge(lum, w, h, qp, e, 0.03f);
            float gr = expandToMask(lum, sat, w, h, qp, e, paper * 0.80, 70, 0.05f);
            sb.append(" | e").append(e).append(" snap=").append(Math.round(sh * 10) / 10.0)
              .append(" grow=").append(Math.round(gr * 10) / 10.0);
        }
        return sb.toString();
    }

    /** مؤشر جودة القص على الرباعي (أقل = أنضف): تسريب خلفية + حبر ملزوق بالحدود. */
    static double score(int[] lum, int w, int h, float[] q, int paper) {
        return parts(lum, w, h, q, paper)[0] + 1.5 * parts(lum, w, h, q, paper)[1];
    }

    /** [تسريب الخلفية, نسبة الحبر على الحدود] — كل واحدة 0..1. */
    static double[] parts(int[] lum, int w, int h, float[] q, int paper) {
        double leak = 0, ink = 0; int edges = 0;
        for (int e = 0; e < 4; e++) {
            double[] a = edgeStart(q, e), b = edgeEnd(q, e);
            double ex = b[0] - a[0], ey = b[1] - a[1];
            double len = Math.hypot(ex, ey);
            if (len < 20) continue;
            double nx = -ey / len, ny = ex / len;
            double cx = (q[0] + q[2] + q[4] + q[6]) / 4.0, cy = (q[1] + q[3] + q[5] + q[7]) / 4.0;
            double mx = (a[0] + b[0]) / 2, my = (a[1] + b[1]) / 2;
            if ((mx - cx) * nx + (my - cy) * ny > 0) { nx = -nx; ny = -ny; }   // للداخل
            int bad = 0, dark = 0, tot = 0;
            for (int t = 0; t <= 40; t++) {
                double tt = t / 40.0;
                for (int d = 1; d <= 4; d++) {
                    int x = (int) Math.round(a[0] + ex * tt + nx * d);
                    int y = (int) Math.round(a[1] + ey * tt + ny * d);
                    if (!inb(x, y, w, h)) continue;
                    int l = lum[y * w + x];
                    tot++;
                    if (l < paper * 0.85) bad++;
                    if (l < paper * 0.60) dark++;
                }
            }
            if (tot == 0) continue;
            leak += bad / (double) tot;
            ink += dark / (double) tot;
            edges++;
        }
        if (edges == 0) return new double[]{1.0, 1.0};
        return new double[]{leak / edges, ink / edges};
    }

    static float[] pxQuad(float[] q, int w, int h) {
        float[] o = new float[8];
        for (int i = 0; i < 4; i++) { o[i * 2] = q[i * 2] * w; o[i * 2 + 1] = q[i * 2 + 1] * h; }
        return o;
    }

    // ---------- أدوات ----------

    private static int paperLevel(int[] lum, int w, int h, float[] q) {
        int[] hist = new int[256];
        int cnt = 0;
        for (int y = 0; y < h; y += 3) {
            for (int x = 0; x < w; x += 3) {
                if (!insideShrunk(q, x, y, 0.15f)) continue;
                hist[lum[y * w + x]]++;
                cnt++;
            }
        }
        if (cnt < 50) return 200;
        int target = (int) (cnt * 0.70), acc = 0;
        for (int v = 0; v < 256; v++) {
            acc += hist[v];
            if (acc >= target) return Math.max(80, v);
        }
        return 200;
    }

    /** يرجع الإزاحة (بالبكسل) لأقوى تدرّج على طول عمودي الضلع، في حدود ±band من طول الضلع. */
    private static float snapEdge(int[] lum, int w, int h, float[] q, int e, float bandFrac) {
        double[] a = edgeStart(q, e), b = edgeEnd(q, e);
        double ex = b[0] - a[0], ey = b[1] - a[1];
        double len = Math.hypot(ex, ey);
        if (len < 20) return 0;
        double nx = -ey / len, ny = ex / len;          // عمودي على الضلع
        double band = Math.max(2, len * bandFrac);
        int steps = 41;
        double bestOff = 0; double bestScore = -1;
        double[] offs = new double[steps];
        double[] scores = new double[steps];
        int k = 0;
        for (int s = 0; s < steps; s++) {
            double off = -band + 2 * band * s / (steps - 1);
            double sum = 0; int cnt = 0;
            for (int t = 1; t <= 20; t++) {
                double tt = t / 21.0;
                double px = a[0] + ex * tt + nx * off;
                double py = a[1] + ey * tt + ny * off;
                double g = gradAlongNormal(lum, w, h, px, py, nx, ny);
                if (g < 0) continue;
                sum += g; cnt++;
            }
            if (cnt < 10) continue;
            offs[k] = off; scores[k] = sum / cnt; k++;
            if (scores[k - 1] > bestScore) { bestScore = scores[k - 1]; bestOff = off; }
        }
        if (k < 5 || bestScore < 2.5) return 0;
        // الإزاحة = وسيط أفضل إزاحة لكل نقطة على الضلع (مش المتوسط)
        double[] perPoint = new double[21];
        int pc = 0;
        for (int t = 1; t <= 20; t++) {
            double tt = t / 21.0;
            double px0 = a[0] + ex * tt, py0 = a[1] + ey * tt;
            double bo = 0, bs = -1;
            for (int i = 0; i < k; i++) {
                double off = offs[i];
                double g = gradAlongNormal(lum, w, h, px0 + nx * off, py0 + ny * off, nx, ny);
                if (g > bs) { bs = g; bo = off; }
            }
            if (bs >= 0) perPoint[pc++] = bo;
        }
        if (pc < 10) return 0;
        double[] sorted = java.util.Arrays.copyOf(perPoint, pc);
        java.util.Arrays.sort(sorted);
        double med = sorted[pc / 2];
        int consistent = 0;
        for (int i = 0; i < pc; i++) if (Math.abs(perPoint[i] - med) <= Math.max(1.5, band * 0.35)) consistent++;
        if (consistent < pc * 0.7) return 0;                       // لازم تدرّج متسق على 70% من الضلع
        double cap = len * 0.02;                                   // أقصى حركة 2% من طول الضلع
        if (med > cap) med = cap;
        if (med < -cap) med = -cap;
        return (float) med;
    }

    private static double gradAlongNormal(int[] lum, int w, int h, double x, double y, double nx, double ny) {
        int x0 = (int) Math.round(x), y0 = (int) Math.round(y);
        int x1 = (int) Math.round(x + nx * 2), y1 = (int) Math.round(y + ny * 2);
        int x2 = (int) Math.round(x - nx * 2), y2 = (int) Math.round(y - ny * 2);
        if (!inb(x0, y0, w, h) || !inb(x1, y1, w, h) || !inb(x2, y2, w, h)) return -1;
        return Math.abs(lum[y1 * w + x1] - lum[y2 * w + x2]);
    }

    /** أقصى توسيع (بكسل) لحد ما ≥70% من نقاط الضلع تبقى ورق. */
    private static float expandToMask(int[] lum, int[] sat, int w, int h, float[] q, int e,
                                      double minLum, int maxSat, float maxFrac) {
        double[] a = edgeStart(q, e), b = edgeEnd(q, e);
        double ex = b[0] - a[0], ey = b[1] - a[1];
        double len = Math.hypot(ex, ey);
        if (len < 20) return 0;
        double nx = -ey / len, ny = ex / len;
        // اتجاه «لبرّه»: بعيد عن مركز الرباعي
        double cx = (q[0] + q[2] + q[4] + q[6]) / 4.0, cy = (q[1] + q[3] + q[5] + q[7]) / 4.0;
        double mx = (a[0] + b[0]) / 2, my = (a[1] + b[1]) / 2;
        if ((mx - cx) * nx + (my - cy) * ny < 0) { nx = -nx; ny = -ny; }
        double maxPx = len * maxFrac;
        double best = 0;
        for (double off = 2; off <= maxPx; off += 1.0) {
            int good = 0, tot = 0;
            for (int t = 1; t <= 20; t++) {
                double tt = t / 21.0;
                int x = (int) Math.round(a[0] + ex * tt + nx * off);
                int y = (int) Math.round(a[1] + ey * tt + ny * off);
                if (!inb(x, y, w, h)) { tot++; continue; }
                int i = y * w + x;
                tot++;
                if (lum[i] >= minLum && sat[i] <= maxSat) good++;
            }
            if (tot == 0 || good < tot * 0.5) break;
            best = off;
        }
        return (float) best;
    }

    /** هل الضلع الجديد بيمرّ على حبر (نص)؟ لو أي بكسلات غامقة جوه شريط 3px → true. */
    private static boolean edgeCutsInk(int[] lum, int w, int h, float[] q, int e, double inkLevel) {
        double[] a = edgeStart(q, e), b = edgeEnd(q, e);
        double ex = b[0] - a[0], ey = b[1] - a[1];
        double len = Math.hypot(ex, ey);
        if (len < 20) return false;
        double nx = -ey / len, ny = ex / len;
        double cx = (q[0] + q[2] + q[4] + q[6]) / 4.0, cy = (q[1] + q[3] + q[5] + q[7]) / 4.0;
        double mx = (a[0] + b[0]) / 2, my = (a[1] + b[1]) / 2;
        if ((mx - cx) * nx + (my - cy) * ny > 0) { nx = -nx; ny = -ny; }   // للداخل
        int dark = 0, tot = 0;
        for (int t = 0; t <= 30; t++) {
            double tt = t / 30.0;
            for (int d = 1; d <= 3; d++) {
                int x = (int) Math.round(a[0] + ex * tt + nx * d);
                int y = (int) Math.round(a[1] + ey * tt + ny * d);
                if (!inb(x, y, w, h)) continue;
                tot++;
                if (lum[y * w + x] < inkLevel) dark++;
            }
        }
        return tot > 0 && dark > tot * 0.02;
    }

    private static double[] edgeStart(float[] q, int e) {
        switch (e) {
            case 0: return new double[]{q[0], q[1]};   // TL
            case 1: return new double[]{q[2], q[3]};   // TR
            case 2: return new double[]{q[4], q[5]};   // BR
            default: return new double[]{q[6], q[7]};  // BL
        }
    }

    private static double[] edgeEnd(float[] q, int e) {
        switch (e) {
            case 0: return new double[]{q[2], q[3]};
            case 1: return new double[]{q[4], q[5]};
            case 2: return new double[]{q[6], q[7]};
            default: return new double[]{q[0], q[1]};
        }
    }

    /** يحرّك الضلع e بمقدار shift بكسل في اتجاه عموده. */
    private static void moveEdge(float[] q, int e, float shift, int w, int h) {
        double[] a = edgeStart(q, e), b = edgeEnd(q, e);
        double ex = b[0] - a[0], ey = b[1] - a[1];
        double len = Math.hypot(ex, ey);
        if (len < 1) return;
        double nx = -ey / len * shift, ny = ex / len * shift;
        int i1 = e * 2, i2 = ((e + 1) % 4) * 2;
        q[i1] = (float) (q[i1] + nx);
        q[i1 + 1] = (float) (q[i1 + 1] + ny);
        q[i2] = (float) (q[i2] + nx);
        q[i2 + 1] = (float) (q[i2 + 1] + ny);
        for (int i = 0; i < 8; i++) {
            float lim = (i % 2 == 0) ? w : h;
            q[i] = q[i] < 0 ? 0 : (q[i] > lim ? lim : q[i]);
        }
    }

    private static float[] inset(float[] q, float f, int w, int h) {
        float cx = (q[0] + q[2] + q[4] + q[6]) / 4f, cy = (q[1] + q[3] + q[5] + q[7]) / 4f;
        float[] o = new float[8];
        for (int i = 0; i < 4; i++) {
            o[i * 2] = q[i * 2] + (cx - q[i * 2]) * f;
            o[i * 2 + 1] = q[i * 2 + 1] + (cy - q[i * 2 + 1]) * f;
        }
        return o;
    }

    /** مساحة الرباعي بالبكسل. */
    private static double areaFrac(float[] q) {
        double s = 0;
        for (int i = 0; i < 4; i++) {
            int j = (i + 1) % 4;
            s += q[i * 2] * q[j * 2 + 1] - q[j * 2] * q[i * 2 + 1];
        }
        return Math.abs(s) / 2.0;
    }

    private static boolean insideShrunk(float[] q, float x, float y, float f) {
        float cx = (q[0] + q[2] + q[4] + q[6]) / 4f, cy = (q[1] + q[3] + q[5] + q[7]) / 4f;
        float sx = cx + (x - cx) * 0, sy = cy + (y - cy) * 0; // مش مستخدمة
        return insideQuad(q, cx + (x - cx), cy + (y - cy)) && insideQuad(q, cx + (x - cx) * (1 - f), cy + (y - cy) * (1 - f));
    }

    private static boolean insideQuad(float[] q, float x, float y) {
        boolean in = false;
        for (int i = 0, j = 3; i < 4; j = i++) {
            float xi = q[i * 2], yi = q[i * 2 + 1], xj = q[j * 2], yj = q[j * 2 + 1];
            if (((yi > y) != (yj > y)) && (x < (xj - xi) * (y - yi) / (yj - yi + 1e-9f) + xi)) in = !in;
        }
        return in;
    }

    private static boolean inb(int x, int y, int w, int h) {
        return x >= 0 && y >= 0 && x < w && y < h;
    }
}
