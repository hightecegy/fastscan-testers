package com.mahmoud.fastscanner;

/**
 * تصحيح ميل الصفحة وقص الأطراف — كود نقي على int[] (من غير أندرويد) عشان يتختبر على الديسكتوب.
 * البكسلات ARGB (0xFFRRGGBB).
 */
final class Deskew {

    /** زاوية ميل المحتوى بالدرجات (سالب = الصفحة مايلة عكس عقارب الساعة). */
    static double angleDeg(int[] gray, int w, int h) {
        if (w < 40 || h < 40) return 0;
        long sum = 0;
        for (int g : gray) sum += g;
        int mean = (int) (sum / gray.length);
        int thr = Math.max(40, (int) (mean * 0.80));
        double best = 0, bestScore = -1;
        for (double a = -14; a <= 14.001; a += 0.5) {
            double s = score(gray, w, h, thr, a);
            if (s > bestScore) { bestScore = s; best = a; }
        }
        double fine = best, fineScore = bestScore;
        for (double a = best - 0.45; a <= best + 0.4501; a += 0.1) {
            double s = score(gray, w, h, thr, a);
            if (s > fineScore) { fineScore = s; fine = a; }
        }
        return fine;
    }

    /** حِدّة إسقاط الحبر على المحور الأفقي عند زاوية معيّنة (كل ما أعلى كل ما الخطوط أفقية أكتر). */
    private static double score(int[] gray, int w, int h, int thr, double deg) {
        double rad = Math.toRadians(deg), sin = Math.sin(rad), cos = Math.cos(rad);
        int span = (int) (w * Math.abs(sin)) + 2;
        int[] hist = new int[h + span];
        int total = 0;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                if (gray[y * w + x] >= thr) continue;
                int yy = (int) (x * sin + y * cos) + span / 2;
                if (yy >= 0 && yy < hist.length) { hist[yy]++; total++; }
            }
        }
        if (total == 0) return 0;
        double s = 0;
        for (int v : hist) s += (double) v * v;
        return s / ((double) total * total);
    }

    /** يدوّر الصورة مع توسيع اللوحة (مفيش قص لأي محتوى) ويحط أبيض في الفراغ. */
    static int[] rotate(int[] src, int w, int h, double deg, int[] dimsOut) {
        double rad = Math.toRadians(deg), sin = Math.sin(rad), cos = Math.cos(rad);
        int ow = (int) Math.ceil(Math.abs(w * cos) + Math.abs(h * sin));
        int oh = (int) Math.ceil(Math.abs(h * cos) + Math.abs(w * sin));
        int[] out = new int[ow * oh];
        java.util.Arrays.fill(out, 0xFFFFFFFF);
        double cx = w / 2.0, cy = h / 2.0, ocx = ow / 2.0, ocy = oh / 2.0;
        for (int y = 0; y < oh; y++) {
            double dy = y - ocy;
            // تحويل عكسي بخطوات تراكمية: sx بيزيد cos و sy بيقل sin لكل بكسل —
            // نفس النتيجة بالحرف بس من غير ٤ عمليات ضرب لكل بكسل.
            double sx = (-ocx) * cos + dy * sin + cx;
            double sy = (-ocx) * -sin + dy * cos + cy;
            for (int x = 0; x < ow; x++, sx += cos, sy -= sin) {
                if (sx < 0 || sy < 0 || sx > w - 1.001 || sy > h - 1.001) continue;
                int x0 = (int) sx, y0 = (int) sy;
                int x1 = Math.min(w - 1, x0 + 1), y1 = Math.min(h - 1, y0 + 1);
                double fx = sx - x0, fy = sy - y0;
                int c00 = src[y0 * w + x0], c10 = src[y0 * w + x1];
                int c01 = src[y1 * w + x0], c11 = src[y1 * w + x1];
                int r = (int) (lerp(lerp((c00 >> 16) & 0xFF, (c10 >> 16) & 0xFF, fx),
                        lerp((c01 >> 16) & 0xFF, (c11 >> 16) & 0xFF, fx), fy));
                int g = (int) (lerp(lerp((c00 >> 8) & 0xFF, (c10 >> 8) & 0xFF, fx),
                        lerp((c01 >> 8) & 0xFF, (c11 >> 8) & 0xFF, fx), fy));
                int b = (int) (lerp(lerp(c00 & 0xFF, c10 & 0xFF, fx),
                        lerp(c01 & 0xFF, c11 & 0xFF, fx), fy));
                out[y * ow + x] = 0xFF000000 | (r << 16) | (g << 8) | b;
            }
        }
        dimsOut[0] = ow;
        dimsOut[1] = oh;
        return out;
    }

    private static double lerp(double a, double b, double t) { return a + (b - a) * t; }

    /** يشيل الصفوف/الأعمدة البيضا اللي مولّدها الدوران بس (أبيض خالص ومفيش فيه أي حبر). */
    static int[] trimSyntheticWhite(int[] px, int w, int h, int[] dimsOut) {
        int top = 0, bottom = h - 1, left = 0, right = w - 1;
        while (top < h && rowIsWhite(px, w, top)) top++;
        while (bottom > top && rowIsWhite(px, w, bottom)) bottom--;
        while (left < right && colIsWhite(px, w, h, left)) left++;
        while (right > left && colIsWhite(px, w, h, right)) right--;
        if (top == 0 && left == 0 && bottom == h - 1 && right == w - 1) {
            dimsOut[0] = w; dimsOut[1] = h; return px;
        }
        int nw = right - left + 1, nh = bottom - top + 1;
        int[] out = new int[nw * nh];
        for (int y = 0; y < nh; y++)
            System.arraycopy(px, (top + y) * w + left, out, y * nw, nw);
        dimsOut[0] = nw; dimsOut[1] = nh;
        return out;
    }

    private static boolean rowIsWhite(int[] px, int w, int y) {
        for (int x = 0; x < w; x++) if ((px[y * w + x] & 0xFFFFFF) != 0xFFFFFF) return false;
        return true;
    }

    private static boolean colIsWhite(int[] px, int w, int h, int x) {
        for (int y = 0; y < h; y++) if ((px[y * w + x] & 0xFFFFFF) != 0xFFFFFF) return false;
        return true;
    }

    /**
     * قص الأطراف الآمن: يقص بس الشريط اللي مفيهوش أي حبر خالص (ولا بكسلة واحدة أقل من 120)
     * وبحد أقصى 2% من كل جهة. بيرجع {left, top, right, bottom} بالإحداثيات.
     */
    static int[] trimBounds(int[] gray, int w, int h) {
        int maxY = Math.max(1, (int) (h * 0.02)), maxX = Math.max(1, (int) (w * 0.02));
        int top = 0;
        while (top < maxY && rowClean(gray, w, top)) top++;
        int bottom = h - 1;
        while (bottom > h - 1 - maxY && rowClean(gray, w, bottom)) bottom--;
        int left = 0;
        while (left < maxX && colClean(gray, w, h, left)) left++;
        int right = w - 1;
        while (right > w - 1 - maxX && colClean(gray, w, h, right)) right--;
        return new int[]{left, top, right, bottom};
    }

    private static boolean rowClean(int[] gray, int w, int y) {
        for (int x = 0; x < w; x++) if (gray[y * w + x] < 120) return false;
        return true;
    }

    private static boolean colClean(int[] gray, int w, int h, int x) {
        for (int y = 0; y < h; y++) if (gray[y * w + x] < 120) return false;
        return true;
    }

    /**
     * حدود الورق نفسه: بنشوف البكسلات الفاتحة (الورق) وبنقص على حدودها.
     * ده مش «قص محتوى» — المحتوى كله جوه الورق، فالحدود دي ما بتاكلش أي نص.
     * بيرجع {left, top, right, bottom}.
     */
    static int[] paperBounds(int[] argb, int w, int h) {
        int n = w * h;
        int[] hist = new int[256];
        int[] gray = new int[n];
        for (int i = 0; i < n; i++) {
            int c = argb[i];
            int g = (299 * ((c >> 16) & 0xFF) + 587 * ((c >> 8) & 0xFF) + 114 * (c & 0xFF)) / 1000;
            gray[i] = g;
            hist[g]++;
        }
        int acc = 0, p90 = 255;
        for (int v = 0; v < 256; v++) { acc += hist[v]; if (acc >= n * 0.90) { p90 = v; break; } }
        int thr = (int) (p90 * 0.78);
        if (thr < 40) return new int[]{0, 0, w - 1, h - 1};
        int[] rowPaper = new int[h], colPaper = new int[w];
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++)
                if (gray[y * w + x] > thr) { rowPaper[y]++; colPaper[x]++; }
        int top = 0, bottom = h - 1, left = 0, right = w - 1;
        while (top < h && rowPaper[top] < w * 0.5) top++;
        while (bottom > top && rowPaper[bottom] < w * 0.5) bottom--;
        while (left < w && colPaper[left] < h * 0.5) left++;
        while (right > left && colPaper[right] < h * 0.5) right--;
        if (bottom - top < h * 0.3 || right - left < w * 0.3) return new int[]{0, 0, w - 1, h - 1};
        int mt = (int) (h * 0.01), ml = (int) (w * 0.01);
        return new int[]{Math.max(0, left - ml), Math.max(0, top - mt),
                Math.min(w - 1, right + ml), Math.min(h - 1, bottom + mt)};
    }

    /**
     * زاوية المستطيل المائل (minAreaRect) اللي بيحيط بالورق: بناخد أكبر كتلة ورق،
     * وبندوّر على الزاوية اللي بتقلل مساحة المستطيل الحاد حولها (rotating calipers تقريب).
     * بيرجع الزاوية بالدرجات اللي لو لفّينا الصورة بـ(-الزاوية) الورق يبقى محاذي للمحاور.
     */
    static double paperRectAngle(int[] argb, int w, int h) {
        if (w > 0 && argb.length >= w) h = argb.length / w;
        int n = w * h;
        int[] gray = new int[n];
        int[] hist = new int[256];
        for (int i = 0; i < n; i++) {
            int c = argb[i];
            int g = (299 * ((c >> 16) & 0xFF) + 587 * ((c >> 8) & 0xFF) + 114 * (c & 0xFF)) / 1000;
            gray[i] = g; hist[g]++;
        }
        int acc = 0, p90 = 255;
        for (int v = 0; v < 256; v++) { acc += hist[v]; if (acc >= n * 0.90) { p90 = v; break; } }
        int thr = (int) (p90 * 0.78);
        if (thr < 40) return 0;
        boolean[] mask = new boolean[n];
        for (int i = 0; i < n; i++) mask[i] = gray[i] > thr;
        boolean[] big = largestComponent(mask, w, h);
        // نجمع نقاط أكبر كتلة (بتخفيف) — أقل من كده بيبطّأ من غير فايدة
        int cnt = 0;
        for (boolean b : big) if (b) cnt++;
        if (cnt < n / 40) return 0;
        int stepPix = Math.max(1, cnt / 6000);
        int[] xs = new int[cnt / stepPix + 2], ys = new int[cnt / stepPix + 2];
        int k = 0, seen = 0;
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++)
                if (big[y * w + x] && (seen++ % stepPix == 0) && k < xs.length) { xs[k] = x; ys[k] = y; k++; }
        double bestA = 0, bestArea = Double.MAX_VALUE;
        for (double a = 0; a < 90; a += 1.0) {
            double ar = rectArea(xs, ys, k, a);
            if (ar < bestArea) { bestArea = ar; bestA = a; }
        }
        for (double a = bestA - 1.0; a <= bestA + 1.0001; a += 0.1) {
            double ar = rectArea(xs, ys, k, a);
            if (ar < bestArea) { bestArea = ar; bestA = a; }
        }
        // نطبّع الزاوية على [-45, 45]
        if (bestA > 45) bestA -= 90;
        return bestA;
    }

    private static double rectArea(int[] xs, int[] ys, int n, double deg) {
        double r = Math.toRadians(deg), c = Math.cos(r), s = Math.sin(r);
        double minX = 1e18, maxX = -1e18, minY = 1e18, maxY = -1e18;
        for (int i = 0; i < n; i++) {
            double x = xs[i] * c + ys[i] * s;
            double y = -xs[i] * s + ys[i] * c;
            if (x < minX) minX = x;
            if (x > maxX) maxX = x;
            if (y < minY) minY = y;
            if (y > maxY) maxY = y;
        }
        return (maxX - minX) * (maxY - minY);
    }

    /** أكبر كتلة متصلة في الماسك (4-connectivity، stack بدل recursion). */
    private static boolean[] largestComponent(boolean[] mask, int w, int h) {
        int n = w * h;
        int[] lab = new int[n];
        int best = 0, bestSize = 0, cur = 0;
        int[] stack = new int[Math.max(16, n)];
        for (int start = 0; start < n; start++) {
            if (!mask[start] || lab[start] != 0) continue;
            cur++;
            int sp = 0;
            stack[sp++] = start;
            lab[start] = cur;
            int size = 0;
            while (sp > 0) {
                int p = stack[--sp];
                size++;
                int x = p % w, y = p / w;
                if (x > 0 && mask[p - 1] && lab[p - 1] == 0) { lab[p - 1] = cur; if (sp < stack.length) stack[sp++] = p - 1; }
                if (x < w - 1 && mask[p + 1] && lab[p + 1] == 0) { lab[p + 1] = cur; if (sp < stack.length) stack[sp++] = p + 1; }
                if (y > 0 && mask[p - w] && lab[p - w] == 0) { lab[p - w] = cur; if (sp < stack.length) stack[sp++] = p - w; }
                if (y < h - 1 && mask[p + w] && lab[p + w] == 0) { lab[p + w] = cur; if (sp < stack.length) stack[sp++] = p + w; }
            }
            if (size > bestSize) { bestSize = size; best = cur; }
        }
        boolean[] out = new boolean[n];
        if (best == 0) return out;
        for (int i = 0; i < n; i++) out[i] = lab[i] == best;
        return out;
    }

    /** ماسك الورق: أفتح من 78% من المئين 90 (نسخة 2.34 اللي القص بتاعها كان مظبوط). */
    static boolean[] paperMask(int[] argb, int w, int h) {
        if (w > 0 && argb.length >= w) h = argb.length / w;
        int n = w * h;
        int[] hist = new int[256];
        for (int i = 0; i < n; i++) {
            int c = argb[i];
            hist[(299 * ((c >> 16) & 0xFF) + 587 * ((c >> 8) & 0xFF) + 114 * (c & 0xFF)) / 1000]++;
        }
        int acc = 0, p90 = 255;
        for (int v = 0; v < 256; v++) { acc += hist[v]; if (acc >= n * 0.90) { p90 = v; break; } }
        int thr = (int) (p90 * 0.78);
        boolean[] m = new boolean[n];
        if (thr < 40) return m;
        for (int i = 0; i < n; i++) {
            int c = argb[i];
            m[i] = (299 * ((c >> 16) & 0xFF) + 587 * ((c >> 8) & 0xFF) + 114 * (c & 0xFF)) / 1000 > thr;
        }
        return m;
    }

    /** لف الماسك بنفس زاوية الصورة (nearest). */
    static boolean[] rotateMask(boolean[] m, int w, int h, double deg, int[] dimsOut) {
        double rad = Math.toRadians(deg), sin = Math.sin(rad), cos = Math.cos(rad);
        int ow = (int) Math.ceil(Math.abs(w * cos) + Math.abs(h * sin));
        int oh = (int) Math.ceil(Math.abs(h * cos) + Math.abs(w * sin));
        boolean[] out = new boolean[ow * oh];
        double cx = w / 2.0, cy = h / 2.0, ocx = ow / 2.0, ocy = oh / 2.0;
        for (int y = 0; y < oh; y++) {
            double dy = y - ocy;
            for (int x = 0; x < ow; x++) {
                double dx = x - ocx;
                double sx = dx * cos + dy * sin + cx;
                double sy = -dx * sin + dy * cos + cy;
                int ix = (int) Math.round(sx), iy = (int) Math.round(sy);
                if (ix < 0 || iy < 0 || ix >= w || iy >= h) continue;
                out[y * ow + x] = m[iy * w + ix];
            }
        }
        dimsOut[0] = ow;
        dimsOut[1] = oh;
        return out;
    }

    /** حدود الورق من الماسك: أول/آخر صف وعمود فيهم ≥50% ورق. */
    static int[] maskBounds(boolean[] m, int w, int h) {
        if (m.length < w * h) { h = Math.max(1, m.length / w); }
        int[] rowPaper = new int[h], colPaper = new int[w];
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++)
                if (m[y * w + x]) { rowPaper[y]++; colPaper[x]++; }
        int top = 0, bottom = h - 1, left = 0, right = w - 1;
        while (top < h && rowPaper[top] < w * 0.5) top++;
        while (bottom > top && rowPaper[bottom] < w * 0.5) bottom--;
        while (left < w && colPaper[left] < h * 0.5) left++;
        while (right > left && colPaper[right] < h * 0.5) right--;
        if (bottom - top < h * 0.3 || right - left < w * 0.3) return new int[]{0, 0, w - 1, h - 1};
        int mt = (int) (h * 0.01), ml = (int) (w * 0.01);
        return new int[]{Math.max(0, left - ml), Math.max(0, top - mt),
                Math.min(w - 1, right + ml), Math.min(h - 1, bottom + mt)};
    }

    /** توسيع الماسك (square dilation) لسدّ الفجوات الصغيرة. */
    private static boolean[] dilate(boolean[] m, int w, int h, int r) {
        boolean[] out = new boolean[m.length];
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++) {
                if (!m[y * w + x]) continue;
                for (int dy = -r; dy <= r; dy++) {
                    int ny = y + dy;
                    if (ny < 0 || ny >= h) continue;
                    for (int dx = -r; dx <= r; dx++) {
                        int nx = x + dx;
                        if (nx < 0 || nx >= w) continue;
                        out[ny * w + nx] = true;
                    }
                }
            }
        return out;
    }
}
