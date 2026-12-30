package com.mahmoud.fastscanner;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/**
 * محرك تعرّف على الورقة (v1.2) — Java نقي بدون مكتبات خارجية، ولا يعتمد
 * على أندرويد حتى يُختبر نفس الكود على JVM بصور اصطناعية.
 *
 * الطريقة: رمادي مصغر (~520px) -> تنعيم غاوسي -> تدرجات Sobel مع كبت
 * غير الأقصى -> نقاط حواف قوية بعدة عتبات + مرشحا منطقة Otsu (ورقة أفتح
 * أو أغمق من السطح، أكبر مكوّن متصل) -> غلاف محدب لكل مرشح -> تقريب
 * رباعي (Douglas-Peucker بعدة قيم + أكبر رباعي مساحة) -> تنقيح كل ضلع
 * بخط مستقيم ملائم (TLS موزون بقوة الحافة) لنقاط الحواف القريبة وتقاطع
 * الخطوط لزوايا دقيقة -> درجة ثقة من دعم الحواف على الأضلاع ومساحة
 * الرباعي ونسبة أبعاده لقرب A4 (1.414) والزوايا والتحدب. يُختار أفضل
 * رباعي بالثقة، وإن ضعفت الثقة يُرجع السبب بدل قص خاطئ صامت.
 */
final class EdgeDetect {
    static final class Result {
        float[] corners;      // 8 كسور TL,TR,BR,BL أو null
        double confidence;    // 0..1
        double support;       // نسبة دعم الحواف على الأضلاع 0..1
        float[] magnet;       // نقاط حواف قوية بكسور للانجذاب المغناطيسي
        float[] magnetLines;  // 4 خطوط (x1,y1,x2,y2) لأضلاع الورقة المكتشفة — مغناطيس الحواف
        String reason = "";
    }

    private EdgeDetect() {}

    /** أقوى ٤ خطوط Hough من آخر كشف (للمغناطيس لما مفيش رباعي مقبول). */
    private static float[] lastHoughLines;

    /** gray قيم 0..255 بطول w*h. */
    static Result detect(int[] grayIn, int wIn, int hIn) {
        return detect(grayIn, wIn, hIn, false);
    }

    /** snap=true يعني تثبيت نهائي على الحواف — للالتقاط فقط، مش للمعاينة الحية. */
    static Result detect(int[] grayIn, int wIn, int hIn, boolean snap) {
        return detect(grayIn, wIn, hIn, snap, 260);
    }

    /** targetMax: أقصى بعد بعد التصغير الداخلي — أصغر = أسرع (للمعاينة الحية). */
    static Result detect(int[] grayIn, int wIn, int hIn, boolean snap, int targetMax) {
        Result result = new Result();
        if (grayIn == null || wIn < 40 || hIn < 40 || grayIn.length < wIn * hIn) {
            result.reason = "الصورة صغيرة أو غير صالحة للتعرف";
            return result;
        }
        // تصغير لحد أقصى ~520 في البعد الأطول بمتوسط صندوقي
        int maxDim = Math.max(wIn, hIn);
        int step = 1;
        while (maxDim / (step + 1) >= targetMax) step++;
        int w = wIn / step, h = hIn / step;
        int[] gray = new int[w * h];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                long sum = 0;
                int n = 0;
                for (int dy = 0; dy < step; dy++) {
                    int row = (y * step + dy) * wIn + x * step;
                    for (int dx = 0; dx < step; dx++) { sum += grayIn[row + dx]; n++; }
                }
                gray[y * w + x] = (int) (sum / n);
            }
        }

        int[] blurred = gaussianBlur(gray, w, h);
        float[] mag = new float[w * h];
        float[] dirX = new float[w * h];
        float[] dirY = new float[w * h];
        sobel(blurred, w, h, mag, dirX, dirY);
        double p99 = percentile(mag, 0.99);
        double p995 = percentile(mag, 0.995);
        double supportThr = Math.max(20.0, p99 * 0.14);

        // نقاط حواف قوية متوسطة العتبة: للتنقيح والمغناطيس
        double midThr = Math.max(26.0, p995 * 0.22);
        List<double[]> strongPts = edgePoints(mag, dirX, dirY, w, h, midThr);
        result.magnet = magnetPoints(strongPts, w, h);

        List<double[]> candidates = new ArrayList<>();
        double[] factors = {0.12, 0.20, 0.32, 0.48};
        for (double f : factors) {
            double thr = Math.max(16.0, p995 * f);
            List<double[]> pts = edgePoints(mag, dirX, dirY, w, h, thr);
            addHullQuads(candidates, pts, w, h);
        }
        // مرشحا منطقة: ورقة أفتح من السطح أو أغمق منه
        // تطبيع إضاءة قبل Otsu: قسمة على متوسط محلي (integral image) عشان الظل
        // والانعكاس ما يقلبوش العتبة على نصف الصفحة.
        int[] flat = flatField(blurred, w, h, Math.max(8, Math.max(w, h) / 6));
        int otsu = otsu(flat);
        addHullQuads(candidates, largestComponentBoundary(flat, w, h, otsu, true), w, h);
        addHullQuads(candidates, largestComponentBoundary(flat, w, h, otsu, false), w, h);
        // خطوط Hough: أقوى الخطوط في الصورة، وأي ٤ خطوط بتعمل رباعي معقول = مرشّح.
        // ده بيلقط حواف الورقة اللي التدرّج بتاعها ضعيف أو متقطّع (ورق أو غلاف على قماش).
        addHoughQuads(candidates, w, h, mag);

        double bestConf = -1;
        double[] bestQuad = null;
        double bestSupport = 0;
        double bestArea = 0;
        List<double[]> seen = new ArrayList<>();
        for (double[] cand : candidates) {
            double[] quad = orderQuad(cand);
            if (quad == null || isDuplicate(seen, quad, w)) continue;
            seen.add(quad);
            // التنقيح قد يفسد رباعيًا سليمًا إن لوثته حواف نصوص؛ قارن واختر الأفضل
            double[] scored = score(quad, mag, blurred, w, h, supportThr);
            double[] refined = refineQuad(quad, strongPts, w, h);
            if (refined != null) {
                double[] refinedOrdered = orderQuad(refined);
                if (refinedOrdered != null) {
                    double[] refinedScored = score(refinedOrdered, mag, blurred, w, h, supportThr);
                    if (refinedScored != null
                            && (scored == null || refinedScored[0] > scored[0] + 0.02)) {
                        quad = refinedOrdered;
                        scored = refinedScored;
                    }
                }
            }
            if (scored == null) continue;
            double areaFrac = Math.abs(signedArea(quad)) / (w * (double) h);
            // لو ربيعين متقاربين: نختار الأكبر مساحة (الورقة مش الورقة اللي تحتها)
            boolean better = scored[0] > bestConf + 0.03
                    || (scored[0] > bestConf - 0.03 && areaFrac > bestArea + 0.02);
            if (bestQuad == null || better) {
                bestConf = Math.max(scored[0], bestConf);
                bestSupport = scored[1];
                bestQuad = quad;
                bestArea = areaFrac;
            }
        }
        if (bestQuad == null) {
            // مفيش رباعي مقبول، بس أقوى الخطوط بتتساب للمغناطيس اليدوي في المحرر
            result.magnetLines = lastHoughLines;
            result.reason = "مش شايف حواف ورقة واضحة — قرّب الورقة أو حسّن النور أو حطها على سطح غامق مطفي";
            return result;
        }
        // ---- تثبيت نهائي على الحواف (magnetic snap) ----
        double[] snapped = snap ? snapEdges(bestQuad, mag, w, h) : null;
        if (snapped != null) {
            double[] sc = score(snapped, mag, blurred, w, h, supportThr);
            if (sc != null && sc[0] >= bestConf - 0.03) {
                bestQuad = snapped;
                bestConf = sc[0];
                bestSupport = sc[1];
            }
        }
        float[] corners = new float[8];
        for (int i = 0; i < 4; i++) {
            corners[i * 2] = (float) clamp(bestQuad[i * 2] / w, 0.0, 1.0);
            corners[i * 2 + 1] = (float) clamp(bestQuad[i * 2 + 1] / h, 0.0, 1.0);
        }
        result.corners = corners;
        result.confidence = bestConf;
        result.support = bestSupport;
        // خطوط الأضلاع (ممتدة ٨٪) — المغناطيس في محرر القص بيتصق بيها بدل النقط المتفرقة
        result.magnetLines = new float[16];
        for (int e = 0; e < 4; e++) {
            int f = (e + 1) % 4;
            double x1 = bestQuad[e * 2], y1 = bestQuad[e * 2 + 1];
            double x2 = bestQuad[f * 2], y2 = bestQuad[f * 2 + 1];
            double dx = x2 - x1, dy = y2 - y1;
            x1 -= dx * 0.08; y1 -= dy * 0.08;
            x2 += dx * 0.08; y2 += dy * 0.08;
            result.magnetLines[e * 4] = (float) clamp(x1 / w, -0.2, 1.2);
            result.magnetLines[e * 4 + 1] = (float) clamp(y1 / h, -0.2, 1.2);
            result.magnetLines[e * 4 + 2] = (float) clamp(x2 / w, -0.2, 1.2);
            result.magnetLines[e * 4 + 3] = (float) clamp(y2 / h, -0.2, 1.2);
        }
        if (bestConf < 0.45) {
            result.reason = "حواف الورقة ضعيفة — حسّن النور أو سطح غامق مطفي تحت الورقة";
        } else if (bestConf < 0.58) {
            result.reason = "التعرف متوسط الثقة — ثبّت الورقة وحسّن النور";
        } else {
            result.reason = "تم التعرف على الورقة";
        }
        return result;
    }


    /**
     * تثبيت كل ضلع على أقوى حافة قريبة: يجرّب إزاحات عمودية صغيرة (±6 بكسل في الصورة المصغرة)
     * ويختار الإزاحة اللي أعلى متوسط تدرّج على طول الضلع، ثم يعيد بناء الزوايا من تقاطع الأضلاع.
     */
    private static double[] snapEdges(double[] quad, float[] mag, int w, int h) {
        double[] q = quad.clone();
        double[] nx = new double[4], ny = new double[4], off = new double[4];
        for (int iter = 0; iter < 2; iter++) {
            for (int e = 0; e < 4; e++) {
                int a = e * 2, b = ((e + 1) % 4) * 2;
                double x1 = q[a], y1 = q[a + 1], x2 = q[b], y2 = q[b + 1];
                double dx = x2 - x1, dy = y2 - y1;
                double len = Math.hypot(dx, dy);
                if (len < 12) return null;
                double ux = dx / len, uy = dy / len;
                double px = -uy, py = ux;
                int samples = 36;
                double bestScore = -1e9, bestO = 0;
                for (double o = -3.0; o <= 3.0; o += 0.5) {
                    double sum = 0;
                    int cnt = 0;
                    for (int i = 2; i <= samples - 2; i++) {
                        double t = i / (double) samples;
                        double x = x1 + dx * t + px * o;
                        double y = y1 + dy * t + py * o;
                        sum += bilinear(mag, w, h, x, y);
                        cnt++;
                    }
                    if (cnt == 0) continue;
                    double sc = sum / cnt - Math.abs(o) * 1.6;   // ميل خفيف للبقاء قريب
                    if (sc > bestScore) { bestScore = sc; bestO = o; }
                }
                off[e] = bestO;
                nx[e] = px;
                ny[e] = py;
            }
            // إزاحة الطرفين وتقاطع الأضلاع لإعادة بناء الزوايا
            double[] moved = new double[8];
            for (int e = 0; e < 4; e++) {
                int a = e * 2, b = ((e + 1) % 4) * 2;
                moved[a] = q[a] + nx[e] * off[e];
                moved[a + 1] = q[a + 1] + ny[e] * off[e];
                moved[b] = q[b] + nx[e] * off[e];
                moved[b + 1] = q[b + 1] + ny[e] * off[e];
            }
            double[] out = new double[8];
            for (int v = 0; v < 4; v++) {
                int e1 = (v + 3) % 4, e2 = v;          // الضلعان المتقابلان عند الرأس v
                int a1 = e1 * 2, b1 = ((e1 + 1) % 4) * 2;
                int a2 = e2 * 2, b2 = ((e2 + 1) % 4) * 2;
                double[] p = lineIntersect(
                        q[a1] + nx[e1] * off[e1], q[a1 + 1] + ny[e1] * off[e1],
                        q[b1] + nx[e1] * off[e1], q[b1 + 1] + ny[e1] * off[e1],
                        q[a2] + nx[e2] * off[e2], q[a2 + 1] + ny[e2] * off[e2],
                        q[b2] + nx[e2] * off[e2], q[b2 + 1] + ny[e2] * off[e2]);
                if (p == null) return null;
                out[v * 2] = p[0];
                out[v * 2 + 1] = p[1];
            }
            q = out;
        }
        return q;
    }

    private static double[] lineIntersect(double x1, double y1, double x2, double y2,
                                          double x3, double y3, double x4, double y4) {
        double d = (x1 - x2) * (y3 - y4) - (y1 - y2) * (x3 - x4);
        if (Math.abs(d) < 1e-6) return null;
        double a = x1 * y2 - y1 * x2, b = x3 * y4 - y3 * x4;
        return new double[]{(a * (x3 - x4) - (x1 - x2) * b) / d,
                (a * (y3 - y4) - (y1 - y2) * b) / d};
    }

    private static double bilinear(float[] m, int w, int h, double x, double y) {
        if (x < 0 || y < 0 || x >= w - 1 || y >= h - 1) return 0;
        int x0 = (int) x, y0 = (int) y;
        double fx = x - x0, fy = y - y0;
        int i = y0 * w + x0;
        double v00 = m[i], v10 = m[i + 1], v01 = m[i + w], v11 = m[i + w + 1];
        return v00 * (1 - fx) * (1 - fy) + v10 * fx * (1 - fy) + v01 * (1 - fx) * fy + v11 * fx * fy;
    }

    /** توسيع الرباعي حول مركزه بهامش أمان (كسور) حتى لا يأكل حروف الحافة. */
    static float[] expand(float[] corners, double marginFrac) {
        if (corners == null || marginFrac == 0) return corners;
        double cx = 0, cy = 0;
        for (int i = 0; i < 4; i++) { cx += corners[i * 2]; cy += corners[i * 2 + 1]; }
        cx /= 4; cy /= 4;
        float[] out = new float[8];
        for (int i = 0; i < 4; i++) {
            double dx = corners[i * 2] - cx, dy = corners[i * 2 + 1] - cy;
            double len = Math.hypot(dx, dy);
            if (len < 1e-6) { out[i * 2] = corners[i * 2]; out[i * 2 + 1] = corners[i * 2 + 1]; continue; }
            out[i * 2] = (float) clamp(corners[i * 2] + dx / len * marginFrac, 0.0, 1.0);
            out[i * 2 + 1] = (float) clamp(corners[i * 2 + 1] + dy / len * marginFrac, 0.0, 1.0);
        }
        return out;
    }

    // ---------- تجهيز الصورة ----------
    private static int[] gaussianBlur(int[] src, int w, int h) {
        // نواة [1,4,6,4,1]/16 قابلة للفصل
        int[] tmp = new int[w * h];
        int[] out = new int[w * h];
        int[] k = {1, 4, 6, 4, 1};
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int sum = 0;
                for (int i = -2; i <= 2; i++) {
                    int xx = clampInt(x + i, 0, w - 1);
                    sum += k[i + 2] * src[y * w + xx];
                }
                tmp[y * w + x] = sum / 16;
            }
        }
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int sum = 0;
                for (int i = -2; i <= 2; i++) {
                    int yy = clampInt(y + i, 0, h - 1);
                    sum += k[i + 2] * tmp[yy * w + x];
                }
                out[y * w + x] = sum / 16;
            }
        }
        return out;
    }

    private static void sobel(int[] g, int w, int h, float[] mag, float[] dirX, float[] dirY) {
        for (int y = 1; y < h - 1; y++) {
            for (int x = 1; x < w - 1; x++) {
                int i = y * w + x;
                int gx = -g[i - w - 1] - 2 * g[i - 1] - g[i + w - 1]
                        + g[i - w + 1] + 2 * g[i + 1] + g[i + w + 1];
                int gy = -g[i - w - 1] - 2 * g[i - w] - g[i - w + 1]
                        + g[i + w - 1] + 2 * g[i + w] + g[i + w + 1];
                double m = Math.hypot(gx, gy) / 4.0; // تقريبًا 0..~360
                mag[i] = (float) m;
                if (m > 1e-6) {
                    dirX[i] = (float) (gx / (m * 4.0));
                    dirY[i] = (float) (gy / (m * 4.0));
                }
            }
        }
    }

    private static double percentile(float[] mag, double q) {
        int[] hist = new int[512];
        int total = 0;
        for (float m : mag) {
            if (m <= 0) continue;
            int b = Math.min(511, (int) m);
            hist[b]++;
            total++;
        }
        if (total == 0) return 0;
        int target = (int) Math.ceil(total * q);
        int acc = 0;
        for (int i = 0; i < hist.length; i++) {
            acc += hist[i];
            if (acc >= target) return i;
        }
        return 511;
    }

    /** نقاط حواف فوق العتبة مع كبت غير الأقصى على اتجاه التدرج. */
    private static List<double[]> edgePoints(float[] mag, float[] dirX, float[] dirY,
                                             int w, int h, double thr) {
        List<double[]> pts = new ArrayList<>();
        for (int y = 1; y < h - 1; y++) {
            for (int x = 1; x < w - 1; x++) {
                int i = y * w + x;
                float m = mag[i];
                if (m < thr) continue;
                int dx = (int) Math.round(dirX[i]);
                int dy = (int) Math.round(dirY[i]);
                if (dx == 0 && dy == 0) dx = 1;
                float m1 = mag[(y + dy) * w + (x + dx)];
                float m2 = mag[(y - dy) * w + (x - dx)];
                if (m < m1 || m < m2) continue;
                pts.add(new double[]{x, y, m, dirX[i], dirY[i]});
            }
        }
        return pts;
    }

    private static float[] magnetPoints(List<double[]> pts, int w, int h) {
        // أقوى نقطة حافة في كل خلية شبكة: تغطية مكانية كاملة (الزوايا مش بتضيع)
        // + كل نقطة هي أقوى ما في خليتها، فالمغناطيس بيلتصق بالحواف الحقيقية.
        int gx = 32, gy = 40;
        double[] best = new double[gx * gy];
        int[] bx = new int[gx * gy], by = new int[gx * gy];
        Arrays.fill(best, -1);
        for (double[] p : pts) {
            int cx = (int) (p[0] / w * gx);
            int cy = (int) (p[1] / h * gy);
            if (cx < 0) cx = 0;
            if (cx >= gx) cx = gx - 1;
            if (cy < 0) cy = 0;
            if (cy >= gy) cy = gy - 1;
            int k = cy * gx + cx;
            if (p[2] > best[k]) {
                best[k] = p[2];
                bx[k] = (int) p[0];
                by[k] = (int) p[1];
            }
        }
        List<Float> out = new ArrayList<>();
        for (int k = 0; k < best.length; k++) {
            if (best[k] < 0) continue;
            out.add((float) (bx[k] / (double) w));
            out.add((float) (by[k] / (double) h));
        }
        float[] arr = new float[out.size()];
        for (int i = 0; i < out.size(); i++) arr[i] = out.get(i);
        return arr;
    }

    private static int otsu(int[] gray) {
        int[] hist = new int[256];
        for (int g : gray) hist[clampInt(g, 0, 255)]++;
        long sum = 0;
        for (int i = 0; i < 256; i++) sum += (long) i * hist[i];
        long sumB = 0;
        int wB = 0, threshold = 127;
        double maxVar = -1;
        for (int i = 0; i < 256; i++) {
            wB += hist[i];
            if (wB == 0) continue;
            int wF = gray.length - wB;
            if (wF == 0) break;
            sumB += (long) i * hist[i];
            double mB = (double) sumB / wB;
            double mF = (double) (sum - sumB) / wF;
            double var = (double) wB * wF * (mB - mF) * (mB - mF);
            if (var > maxVar) { maxVar = var; threshold = i; }
        }
        return threshold;
    }

    /** حدود أكبر مكوّن متصل أفتح/أغمق من عتبة Otsu. */
    private static List<double[]> largestComponentBoundary(int[] gray, int w, int h,
                                                           int threshold, boolean bright) {
        int n = w * h;
        int[] label = new int[n];
        Arrays.fill(label, -1);
        int[] stack = new int[n];
        int bestLabel = -1, bestSize = 0, nextLabel = 0;
        int[] sizes = new int[1024];
        for (int start = 0; start < n; start++) {
            boolean fg = bright ? gray[start] > threshold : gray[start] <= threshold;
            if (!fg || label[start] >= 0) continue;
            int sp = 0, size = 0;
            stack[sp++] = start;
            label[start] = nextLabel;
            while (sp > 0) {
                int cur = stack[--sp];
                size++;
                int cx = cur % w, cy = cur / w;
                if (cx > 0) sp = push(gray, label, stack, sp, cur - 1, threshold, bright, nextLabel);
                if (cx < w - 1) sp = push(gray, label, stack, sp, cur + 1, threshold, bright, nextLabel);
                if (cy > 0) sp = push(gray, label, stack, sp, cur - w, threshold, bright, nextLabel);
                if (cy < h - 1) sp = push(gray, label, stack, sp, cur + w, threshold, bright, nextLabel);
            }
            if (nextLabel >= sizes.length) sizes = Arrays.copyOf(sizes, sizes.length * 2);
            sizes[nextLabel] = size;
            if (size > bestSize) { bestSize = size; bestLabel = nextLabel; }
            nextLabel++;
        }
        List<double[]> boundary = new ArrayList<>();
        if (bestLabel < 0) return boundary;
        double coverage = (double) bestSize / n;
        if (coverage < 0.06 || coverage > 0.985) return boundary;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int i = y * w + x;
                if (label[i] != bestLabel) continue;
                boolean edge = x == 0 || y == 0 || x == w - 1 || y == h - 1
                        || label[i - 1] != bestLabel || label[i + 1] != bestLabel
                        || label[i - w] != bestLabel || label[i + w] != bestLabel;
                if (edge) boundary.add(new double[]{x, y, 60});
            }
        }
        return boundary;
    }

    private static int push(int[] gray, int[] label, int[] stack, int sp, int idx,
                            int threshold, boolean bright, int lbl) {
        boolean fg = bright ? gray[idx] > threshold : gray[idx] <= threshold;
        if (fg && label[idx] < 0) {
            label[idx] = lbl;
            stack[sp++] = idx;
        }
        return sp;
    }

    // ---------- غلاف محدب ورباعيات مرشحة ----------
    private static void addHullQuads(List<double[]> candidates, List<double[]> pts, int w, int h) {
        if (pts == null || pts.size() < 80) return;
        List<double[]> hull = convexHull(pts);
        if (hull.size() < 4) return;
        double perim = perimeter(hull);
        double[] epsFactors = {0.008, 0.015, 0.025, 0.04};
        for (double ef : epsFactors) {
            List<double[]> approx = approxClosed(hull, perim * ef);
            if (approx.size() == 4) {
                candidates.add(flatten(approx));
            } else if (approx.size() > 4 && approx.size() <= 44) {
                double[] quad = maxAreaQuad(approx);
                if (quad != null) candidates.add(quad);
            }
        }
        List<double[]> simplified = approxClosed(hull, perim * 0.006);
        if (simplified.size() > 44) simplified = approxClosed(hull, perim * 0.012);
        if (simplified.size() >= 4 && simplified.size() <= 48) {
            double[] quad = maxAreaQuad(simplified);
            if (quad != null) candidates.add(quad);
        }
    }

    private static List<double[]> convexHull(List<double[]> ptsIn) {
        List<double[]> pts = new ArrayList<>(ptsIn);
        pts.sort(new Comparator<double[]>() {
            @Override public int compare(double[] a, double[] b) {
                int c = Double.compare(a[0], b[0]);
                return c != 0 ? c : Double.compare(a[1], b[1]);
            }
        });
        // إزالة المكرر
        List<double[]> uniq = new ArrayList<>();
        for (double[] p : pts) {
            if (!uniq.isEmpty()) {
                double[] last = uniq.get(uniq.size() - 1);
                if (last[0] == p[0] && last[1] == p[1]) continue;
            }
            uniq.add(p);
        }
        if (uniq.size() < 4) return uniq;
        List<double[]> lower = new ArrayList<>();
        for (double[] p : uniq) {
            while (lower.size() >= 2
                    && cross(lower.get(lower.size() - 2), lower.get(lower.size() - 1), p) <= 0) {
                lower.remove(lower.size() - 1);
            }
            lower.add(p);
        }
        List<double[]> upper = new ArrayList<>();
        for (int i = uniq.size() - 1; i >= 0; i--) {
            double[] p = uniq.get(i);
            while (upper.size() >= 2
                    && cross(upper.get(upper.size() - 2), upper.get(upper.size() - 1), p) <= 0) {
                upper.remove(upper.size() - 1);
            }
            upper.add(p);
        }
        lower.remove(lower.size() - 1);
        upper.remove(upper.size() - 1);
        lower.addAll(upper);
        return lower;
    }

    private static double cross(double[] o, double[] a, double[] b) {
        return (a[0] - o[0]) * (b[1] - o[1]) - (a[1] - o[1]) * (b[0] - o[0]);
    }

    private static double perimeter(List<double[]> poly) {
        double perim = 0;
        for (int i = 0; i < poly.size(); i++) {
            double[] a = poly.get(i), b = poly.get((i + 1) % poly.size());
            perim += Math.hypot(b[0] - a[0], b[1] - a[1]);
        }
        return perim;
    }

    /** Douglas-Peucker لمضلع مغلق: تقسيم عند أبعد نقطتين. */
    private static List<double[]> approxClosed(List<double[]> poly, double eps) {
        int n = poly.size();
        if (n <= 4) return new ArrayList<>(poly);
        int far = 0;
        double best = -1;
        for (int i = 1; i < n; i++) {
            double d = Math.hypot(poly.get(i)[0] - poly.get(0)[0],
                    poly.get(i)[1] - poly.get(0)[1]);
            if (d > best) { best = d; far = i; }
        }
        List<double[]> chain1 = new ArrayList<>(poly.subList(0, far + 1));
        List<double[]> chain2 = new ArrayList<>();
        for (int i = far; i < n; i++) chain2.add(poly.get(i));
        chain2.add(poly.get(0));
        List<double[]> a = rdp(chain1, eps);
        List<double[]> b = rdp(chain2, eps);
        List<double[]> out = new ArrayList<>(a);
        for (int i = 1; i < b.size() - 1; i++) out.add(b.get(i));
        return out;
    }

    private static List<double[]> rdp(List<double[]> pts, double eps) {
        int n = pts.size();
        if (n <= 2) return new ArrayList<>(pts);
        boolean[] keep = new boolean[n];
        keep[0] = keep[n - 1] = true;
        rdpRec(pts, 0, n - 1, eps, keep);
        List<double[]> out = new ArrayList<>();
        for (int i = 0; i < n; i++) if (keep[i]) out.add(pts.get(i));
        return out;
    }

    private static void rdpRec(List<double[]> pts, int first, int last, double eps, boolean[] keep) {
        if (last <= first + 1) return;
        double[] a = pts.get(first), b = pts.get(last);
        double maxDist = -1;
        int idx = -1;
        for (int i = first + 1; i < last; i++) {
            double d = pointLineDist(pts.get(i), a, b);
            if (d > maxDist) { maxDist = d; idx = i; }
        }
        if (maxDist > eps && idx > 0) {
            keep[idx] = true;
            rdpRec(pts, first, idx, eps, keep);
            rdpRec(pts, idx, last, eps, keep);
        }
    }

    private static double pointLineDist(double[] p, double[] a, double[] b) {
        double dx = b[0] - a[0], dy = b[1] - a[1];
        double len = Math.hypot(dx, dy);
        if (len < 1e-9) return Math.hypot(p[0] - a[0], p[1] - a[1]);
        return Math.abs((p[0] - a[0]) * dy - (p[1] - a[1]) * dx) / len;
    }

    private static double[] flatten(List<double[]> quad) {
        double[] out = new double[8];
        for (int i = 0; i < 4; i++) {
            out[i * 2] = quad.get(i)[0];
            out[i * 2 + 1] = quad.get(i)[1];
        }
        return out;
    }

    /** أكبر رباعي مساحة من رؤوس غلاف مرتبة (n صغير بعد التبسيط). */
    private static double[] maxAreaQuad(List<double[]> hull) {
        int n = hull.size();
        if (n < 4) return null;
        double bestArea = -1;
        int[] bestIdx = null;
        for (int i = 0; i < n - 3; i++) {
            for (int j = i + 1; j < n - 2; j++) {
                for (int k = j + 1; k < n - 1; k++) {
                    for (int l = k + 1; l < n; l++) {
                        double[] q = {hull.get(i)[0], hull.get(i)[1],
                                hull.get(j)[0], hull.get(j)[1],
                                hull.get(k)[0], hull.get(k)[1],
                                hull.get(l)[0], hull.get(l)[1]};
                        double area = Math.abs(signedArea(q));
                        if (area > bestArea) {
                            bestArea = area;
                            bestIdx = new int[]{i, j, k, l};
                        }
                    }
                }
            }
        }
        if (bestIdx == null) return null;
        double[] out = new double[8];
        for (int i = 0; i < 4; i++) {
            out[i * 2] = hull.get(bestIdx[i])[0];
            out[i * 2 + 1] = hull.get(bestIdx[i])[1];
        }
        return out;
    }

    private static double signedArea(double[] q) {
        double area = 0;
        for (int i = 0; i < 4; i++) {
            int j = (i + 1) % 4;
            area += q[i * 2] * q[j * 2 + 1] - q[j * 2] * q[i * 2 + 1];
        }
        return area / 2.0;
    }

    /** ترتيب TL,TR,BR,BL واتجاه موجب؛ null إن انحلّ الرباعي. */
    private static double[] orderQuad(double[] q) {
        if (q == null || q.length < 8) return null;
        double[] pts = q.clone();
        if (signedArea(pts) < 0) {
            // عكس الاتجاه مع إبقاء أول نقطة
            double[] rev = new double[8];
            rev[0] = pts[0]; rev[1] = pts[1];
            rev[2] = pts[6]; rev[3] = pts[7];
            rev[4] = pts[4]; rev[5] = pts[5];
            rev[6] = pts[2]; rev[7] = pts[3];
            pts = rev;
        }
        int start = 0;
        double bestSum = Double.MAX_VALUE;
        for (int i = 0; i < 4; i++) {
            double sum = pts[i * 2] + pts[i * 2 + 1];
            if (sum < bestSum) { bestSum = sum; start = i; }
        }
        double[] out = new double[8];
        for (int i = 0; i < 4; i++) {
            int src = (start + i) % 4;
            out[i * 2] = pts[src * 2];
            out[i * 2 + 1] = pts[src * 2 + 1];
        }
        if (Math.abs(signedArea(out)) < 100) return null;
        return out;
    }

    private static boolean isDuplicate(List<double[]> seen, double[] quad, int w) {
        for (double[] s : seen) {
            double maxDiff = 0;
            for (int i = 0; i < 8; i++) maxDiff = Math.max(maxDiff, Math.abs(s[i] - quad[i]));
            if (maxDiff < w * 0.012) return true;
        }
        return false;
    }

    // ---------- تنقيح الأضلاع بخطوط ملائمة ----------
    private static double[] refineQuad(double[] quad, List<double[]> edgePts, int w, int h) {
        double[] current = quad;
        for (int iter = 0; iter < 2; iter++) {
            double maxDist = iter == 0 ? 5.0 : 3.0;
            double[][] lines = new double[4][];
            boolean ok = true;
            for (int side = 0; side < 4; side++) {
                int next = (side + 1) % 4;
                double ax = current[side * 2], ay = current[side * 2 + 1];
                double bx = current[next * 2], by = current[next * 2 + 1];
                double dx = bx - ax, dy = by - ay;
                double len = Math.hypot(dx, dy);
                if (len < 20) { ok = false; break; }
                double ux = dx / len, uy = dy / len;
                double nx = -uy, ny = ux;
                // نقاط حواف قريبة من الضلع وبين طرفيه تقريبًا
                double sw = 0, sx = 0, sy = 0;
                List<double[]> near = new ArrayList<>();
                for (double[] p : edgePts) {
                    double relX = p[0] - ax, relY = p[1] - ay;
                    double along = relX * ux + relY * uy;
                    if (along < -0.04 * len || along > 1.04 * len) continue;
                    double perp = relX * nx + relY * ny;
                    if (Math.abs(perp) > maxDist) continue;
                    // اتجاه التدرج يجب أن يعبر الضلع (يوازي العمودي) لا أن يمشي معه:
                    // يصفّي ضربات النصوص الداخلية من تنقيح حافة الورقة
                    if (p.length > 4 && Math.abs(p[3] * nx + p[4] * ny) < 0.55) continue;
                    double weight = Math.min(p[2], 220.0);
                    near.add(new double[]{p[0], p[1], weight});
                    sw += weight; sx += weight * p[0]; sy += weight * p[1];
                }
                if (near.size() < 12 || sw <= 0) { ok = false; break; }
                double mx = sx / sw, my = sy / sw;
                double sxx = 0, syy = 0, sxy = 0;
                for (double[] p : near) {
                    double ex = p[0] - mx, ey = p[1] - my;
                    sxx += p[2] * ex * ex;
                    syy += p[2] * ey * ey;
                    sxy += p[2] * ex * ey;
                }
                double theta = 0.5 * Math.atan2(2 * sxy, sxx - syy);
                double lx = Math.cos(theta), ly = Math.sin(theta);
                // اتجاه الخط يجب أن يوازي الضلع تقريبًا
                if (Math.abs(lx * ux + ly * uy) < 0.86) { ok = false; break; }
                lines[side] = new double[]{mx, my, lx, ly};
            }
            if (!ok) return iter == 0 ? null : current;
            double[] refined = new double[8];
            for (int i = 0; i < 4; i++) {
                double[] prev = lines[(i + 3) % 4];
                double[] cur = lines[i];
                double[] inter = lineIntersect(prev, cur);
                if (inter == null) return iter == 0 ? null : current;
                // لا تبتعد الزاوية المنقحة كثيرًا عن الأصلية
                if (Math.hypot(inter[0] - current[i * 2], inter[1] - current[i * 2 + 1])
                        > Math.max(w, h) * 0.09) {
                    return iter == 0 ? null : current;
                }
                refined[i * 2] = inter[0];
                refined[i * 2 + 1] = inter[1];
            }
            double[] ordered = orderQuad(refined);
            if (ordered == null) return iter == 0 ? null : current;
            current = ordered;
        }
        return current;
    }

    private static double[] lineIntersect(double[] a, double[] b) {
        double denom = a[2] * b[3] - a[3] * b[2];
        if (Math.abs(denom) < 1e-9) return null;
        double dx = b[0] - a[0], dy = b[1] - a[1];
        double t = (dx * b[3] - dy * b[2]) / denom;
        return new double[]{a[0] + t * a[2], a[1] + t * a[3]};
    }

    // ---------- درجة الثقة ----------
    /** يرجع {confidence, support} أو null لرباعي مرفوض. */
    private static double[] score(double[] q, float[] mag, int[] gray, int w, int h, double supportThr) {
        double areaFrac = Math.abs(signedArea(q)) / (w * (double) h);
        if (areaFrac < 0.07 || areaFrac > 0.985) return null;
        // قاعدة صارمة: الورقة مش بتلمس حافة الكادر. أي زاوية أقرب من ١٫٥٪ من الحافة
        // معناها إن الكشف لزق في الفريم (وبعدها القص بياخد الكادر أو يكبّر الصورة).
        double marginX = w * 0.015, marginY = h * 0.015;
        for (int i = 0; i < 4; i++) {
            if (q[i * 2] < marginX || q[i * 2] > w - marginX) return null;
            if (q[i * 2 + 1] < marginY || q[i * 2 + 1] > h - marginY) return null;
        }
        double[] sides = new double[4];
        for (int i = 0; i < 4; i++) {
            int j = (i + 1) % 4;
            sides[i] = Math.hypot(q[j * 2] - q[i * 2], q[j * 2 + 1] - q[i * 2 + 1]);
            if (sides[i] < Math.min(w, h) * 0.16) return null;
            if (q[i * 2] < -w * 0.03 || q[i * 2] > w * 1.03
                    || q[i * 2 + 1] < -h * 0.03 || q[i * 2 + 1] > h * 1.03) return null;
        }
        // تحدب: إشارات الضرب الاتجاهي واحدة
        int sign = 0;
        double angleScore = 0;
        for (int i = 0; i < 4; i++) {
            int prev = (i + 3) % 4, next = (i + 1) % 4;
            double v1x = q[i * 2] - q[prev * 2], v1y = q[i * 2 + 1] - q[prev * 2 + 1];
            double v2x = q[next * 2] - q[i * 2], v2y = q[next * 2 + 1] - q[i * 2 + 1];
            double cr = v1x * v2y - v1y * v2x;
            int s = cr > 0 ? 1 : cr < 0 ? -1 : 0;
            if (s == 0) return null;
            if (sign == 0) sign = s;
            else if (s != sign) return null;
            double cos = (v1x * v2x + v1y * v2y)
                    / (Math.hypot(v1x, v1y) * Math.hypot(v2x, v2y) + 1e-9);
            angleScore += clamp(1.0 - Math.abs(cos) * 1.15, 0, 1);
        }
        angleScore /= 4.0;

        // دعم الحواف: عينات على كل ضلع تبحث عن قمة تدرج قريبة عموديًا
        double supportSum = 0;
        for (int side = 0; side < 4; side++) {
            int next = (side + 1) % 4;
            double ax = q[side * 2], ay = q[side * 2 + 1];
            double bx = q[next * 2], by = q[next * 2 + 1];
            double dx = bx - ax, dy = by - ay;
            double len = Math.hypot(dx, dy);
            double ux = dx / len, uy = dy / len;
            double nx = -uy, ny = ux;
            int samples = Math.max(12, (int) (len / 4));
            int hit = 0;
            for (int sIdx = 0; sIdx <= samples; sIdx++) {
                double t = 0.04 + 0.92 * sIdx / samples;
                double px = ax + dx * t, py = ay + dy * t;
                double bestMag = 0;
                for (int off = -3; off <= 3; off++) {
                    int xx = (int) Math.round(px + nx * off);
                    int yy = (int) Math.round(py + ny * off);
                    if (xx < 0 || yy < 0 || xx >= w || yy >= h) continue;
                    bestMag = Math.max(bestMag, mag[yy * w + xx]);
                }
                if (bestMag >= supportThr) hit++;
            }
            supportSum += (double) hit / (samples + 1);
        }
        double support = supportSum / 4.0;

        double avgW = (sides[0] + sides[2]) / 2.0;
        double avgH = (sides[1] + sides[3]) / 2.0;
        double ratio = Math.max(avgW, avgH) / Math.min(avgW, avgH);
        double aspectScore = clamp(1.0 - Math.abs(Math.log(ratio / 1.4142)) / Math.log(2.2), 0, 1);
        // تفضيل الرباعي الأكبر: كتلة النص داخل الورقة قد تبدو «ورقة» صغيرة
        double areaScore = areaFrac > 0.92
                ? clamp((0.985 - areaFrac) / 0.065, 0, 1)
                : clamp(0.30 + 0.70 * (areaFrac - 0.08) / 0.72, 0, 1);

        // تجانس ما خارج الرباعي: خارج الورقة سطح شبه منتظم، أما خارج
        // كتلة النص فهو ورقة فيها سطور (تباين عالٍ) فيُعاقَب.
        double outMean = 0, outSq = 0;
        int outN = 0;
        for (int side = 0; side < 4; side++) {
            int next = (side + 1) % 4;
            double ax = q[side * 2], ay = q[side * 2 + 1];
            double dx = q[next * 2] - ax, dy = q[next * 2 + 1] - ay;
            double len = Math.hypot(dx, dy);
            double nx = -dy / len, ny = dx / len;
            // الاتجاه للخارج: بعيدًا عن مركز الرباعي
            double cx = 0, cy = 0;
            for (int i = 0; i < 4; i++) { cx += q[i * 2]; cy += q[i * 2 + 1]; }
            cx /= 4; cy /= 4;
            double midX = ax + dx / 2, midY = ay + dy / 2;
            if ((midX + nx * 8 - cx) * (midX - cx) + (midY + ny * 8 - cy) * (midY - cy) < 0) {
                nx = -nx; ny = -ny;
            }
            int samples = Math.max(10, (int) (len / 6));
            for (int sIdx = 0; sIdx <= samples; sIdx++) {
                double t = 0.06 + 0.88 * sIdx / samples;
                int xx = (int) Math.round(ax + dx * t + nx * 9);
                int yy = (int) Math.round(ay + dy * t + ny * 9);
                if (xx < 0 || yy < 0 || xx >= w || yy >= h) continue;
                double v = gray[yy * w + xx];
                outMean += v; outSq += v * v; outN++;
            }
        }
        double outsidePenalty = 0;
        if (outN > 20) {
            double mean = outMean / outN;
            double std = Math.sqrt(Math.max(0, outSq / outN - mean * mean));
            outsidePenalty = clamp((std - 18.0) / 90.0, 0, 0.30);
        }

        // وزن أكبر لنسبة الأبعاد والمساحة (ورقة A4 حقيقية) وأقل لقوة الحافة وحدها
        // استقامة الجوانب: الورقة الحقيقية جوانبها المتقابلة متقاربة الطول؛
        // الرباعي اللي بيدخل ورقة تانية ورا الورقة بيطلع شبه منحرف واضح
        double t = sides[0], b = sides[2], l = sides[1], rr = sides[3];
        double skew = 0.5 * (Math.abs(t - b) / Math.max(1e-6, Math.max(t, b))
                + Math.abs(l - rr) / Math.max(1e-6, Math.max(l, rr)));
        double sideScore = clamp(1.0 - skew / 0.30, 0, 1);
        double confidence = 0.20 * support + 0.26 * areaScore
                + 0.28 * aspectScore + 0.12 * angleScore + 0.14 * sideScore
                - outsidePenalty;
        return new double[]{confidence, support};
    }

    private static double clamp(double v, double min, double max) {
        return Math.max(min, Math.min(max, v));
    }

    private static int clampInt(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }

    // ---------- كشف بالخطوط (Hough) ----------
    /**
     * بيجمع أصوات Hough على نقاط الحواف القوية، وياخد أقوى الخطوط، وكل ٤ خطوط
     * بتقسّم الزوايا بشكل معقول بتتعمل منها رباعيات مرشّحة. الفلترة والدرجات
     * بتتعمل بعد كده في score() زي باقي المرشّحين.
     */
    private static void addHoughQuads(List<double[]> out, int w, int h, float[] mag) {
        double p99 = percentile(mag, 0.99);
        double thr = Math.max(16.0, p99 * 0.42);
        double diag = Math.hypot(w, h);
        int nTheta = 180;
        int nRho = (int) (diag / 2) + 2;
        double[] cosT = new double[nTheta], sinT = new double[nTheta];
        for (int t = 0; t < nTheta; t++) {
            double th = Math.PI * t / nTheta;
            cosT[t] = Math.cos(th);
            sinT[t] = Math.sin(th);
        }
        double[] acc = new double[nTheta * nRho];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                float m = mag[y * w + x];
                if (m < thr) continue;
                double weight = Math.min(m, 120.0);
                for (int t = 0; t < nTheta; t++) {
                    double rho = x * cosT[t] + y * sinT[t];
                    int r = (int) ((rho + diag) / 2.0);
                    if (r < 0 || r >= nRho) continue;
                    acc[t * nRho + r] += weight;
                }
            }
        }
        List<double[]> peaks = new ArrayList<>();
        int maxPeaks = 10;
        for (int k = 0; k < maxPeaks; k++) {
            double best = 0;
            int bt = -1, br = -1;
            for (int t = 0; t < nTheta; t++) {
                for (int r = 0; r < nRho; r++) {
                    double v = acc[t * nRho + r];
                    if (v > best) { best = v; bt = t; br = r; }
                }
            }
            if (bt < 0 || best <= 0) break;
            double rho = br * 2.0 - diag;
            peaks.add(new double[]{Math.PI * bt / nTheta, rho, best});
            for (int t = Math.max(0, bt - 3); t <= Math.min(nTheta - 1, bt + 3); t++) {
                for (int r = Math.max(0, br - 6); r <= Math.min(nRho - 1, br + 6); r++) {
                    acc[t * nRho + r] = 0;
                }
            }
        }
        if (peaks.size() < 4) return;
        // أقوى ٤ خطوط تتسجّل كمغناطيس احتياطي (بتتساب حتى لو مفيش رباعي مقبول)
        lastHoughLines = new float[16];
        for (int i = 0; i < 4; i++) {
            double th = peaks.get(i)[0], rho = peaks.get(i)[1];
            double cx = rho * Math.cos(th), cy = rho * Math.sin(th);
            double ux = -Math.sin(th), uy = Math.cos(th);
            double L = diag;
            lastHoughLines[i * 4] = (float) clamp((cx - ux * L) / w, -0.3, 1.3);
            lastHoughLines[i * 4 + 1] = (float) clamp((cy - uy * L) / h, -0.3, 1.3);
            lastHoughLines[i * 4 + 2] = (float) clamp((cx + ux * L) / w, -0.3, 1.3);
            lastHoughLines[i * 4 + 3] = (float) clamp((cy + uy * L) / h, -0.3, 1.3);
        }
        int n = peaks.size();
        double[] angles = new double[n], rhos = new double[n];
        for (int i = 0; i < n; i++) {
            angles[i] = peaks.get(i)[0];
            rhos[i] = peaks.get(i)[1];
        }
        for (int a = 0; a < n - 3; a++) {
            for (int b = a + 1; b < n - 2; b++) {
                for (int c = b + 1; c < n - 1; c++) {
                    for (int d = c + 1; d < n; d++) {
                        int[] idx = {a, b, c, d};
                        for (int i = 0; i < 4; i++)
                            for (int j = i + 1; j < 4; j++)
                                if (angles[idx[j]] < angles[idx[i]]) {
                                    int tmp = idx[i]; idx[i] = idx[j]; idx[j] = tmp;
                                }
                        boolean ok = true;
                        for (int i = 0; i < 4 && ok; i++) {
                            double a1 = angles[idx[i]], a2 = angles[idx[(i + 1) % 4]];
                            double gap = Math.toDegrees(Math.abs(a2 - a1));
                            if (i == 3) gap = 180 - gap;
                            if (gap < 8 || gap > 85) ok = false;
                        }
                        if (!ok) continue;
                        double[] quad = new double[8];
                        for (int i = 0; i < 4; i++) {
                            int l1 = idx[i], l2 = idx[(i + 1) % 4];
                            double a1 = angles[l1], a2 = angles[l2];
                            double c1 = Math.cos(a1), s1 = Math.sin(a1);
                            double c2 = Math.cos(a2), s2 = Math.sin(a2);
                            double den = c1 * s2 - c2 * s1;
                            if (Math.abs(den) < 0.08) { ok = false; break; }
                            quad[i * 2] = (rhos[l1] * s2 - rhos[l2] * s1) / den;
                            quad[i * 2 + 1] = (c1 * rhos[l2] - c2 * rhos[l1]) / den;
                        }
                        if (!ok) continue;
                        double[] ordered = orderQuad(quad);
                        if (ordered != null) out.add(ordered);
                    }
                }
            }
        }
    }

    /** قسمة على متوسط محلي (integral image) — تطبيع إضاءة قبل أي عتبة. */
    private static int[] flatField(int[] g, int w, int h, int r) {
        long[] in = new long[(w + 1) * (h + 1)];
        for (int y = 0; y < h; y++) {
            long row = 0;
            int base = (y + 1) * (w + 1);
            for (int x = 0; x < w; x++) {
                row += g[y * w + x];
                in[base + x + 1] = in[base - (w + 1) + x + 1] + row;
            }
        }
        int[] out = new int[w * h];
        for (int y = 0; y < h; y++) {
            int y0 = Math.max(0, y - r), y1 = Math.min(h, y + r + 1);
            for (int x = 0; x < w; x++) {
                int x0 = Math.max(0, x - r), x1 = Math.min(w, x + r + 1);
                long s = in[y1 * (w + 1) + x1] - in[y0 * (w + 1) + x1]
                        - in[y1 * (w + 1) + x0] + in[y0 * (w + 1) + x0];
                long cnt = (long) (x1 - x0) * (y1 - y0);
                double mean = cnt > 0 ? (double) s / cnt : 128;
                int v = mean > 1 ? (int) Math.round(g[y * w + x] * 128.0 / mean) : g[y * w + x];
                out[y * w + x] = clampInt(v, 0, 255);
            }
        }
        return out;
    }
}
