package com.mahmoud.fastscanner;

/**
 * محرك كشف حدود الورقة (فكرة DocuScan Pro، كودنا) — Java نقي على int[] ARGB،
 * نفس الكود بيشتغل على الجهاز وعلى JVM في الاختبار.
 *
 * 1) تصغير (220 للمعاينة الحية / 300 للصورة الملتقطة).
 * 2) خريطة اختلاف: تدرّج الإضاءة (وزن 1.15 لو أغمق من الوسيط، 0.75 لو أفتح)
 *    + كروما (warm=r−b ×2.0، tint=g−(r+b)/2 ×1.9) + نسيج ×2.5، إغلاق مورفولوجي
 *    نصف قطره 0.044×min(w,h) ثم blur.
 * 3) بوابة تباين حدود الإطار: أقل من 5.5 → مفيش كشف (إطار كامل).
 *    gain = min(2.4, 16/contrast).
 * 4) لون الخلفية من بقع الأركان الأربعة (k-means) → قناع الخلفية → أكبر مكوّن
 *    متصل هو الورقة → مستطيل أدنى مساحة → تنقيح الأضلاع على خريطة الاختلاف
 *    → مدّ الضلع لو حرفه جوّه الصفحة.
 * 5) التقييم: edgeMean × area^0.24 × rectangularity؛ يُقبل لو ≥8.
 *    البوابات: مساحة 0.15–0.965، كل ضلع ≥0.20، cos ≤0.53، نسبة ≤1.8.
 * 6) لو الورقة مالية الكادر أو مفيش مكوّن واضح: قص الحواف على أقوى خط
 *    داخل 12% من كل حافة (بيشيل كعب الكتاب وشريط الخلفية).
 */
final class LineDetect {

    static final class Result {
        float[] quad;        // TL,TR,BR,BL كسور 0..1 أو null
        float score;
        float confidence;    // score/36 مقيّدة 0.2..1
        float[] magnetLines; // 4 خطوط (x1,y1,x2,y2) كسور
        String reason = "";
        int width;
        int height;
        String path = "";
    }

    private LineDetect() {}

    private static final float MIN_SCORE = 8f;
    private static final float AREA_MIN = 0.15f;
    private static final float AREA_MAX = 0.965f;
    private static final float SIDE_MIN = 0.20f;
    private static final float COS_MAX = 0.53f;
    private static final float ASPECT_MAX = 1.8f;

    static Result detect(int[] argb, int w, int h, int targetMax) {
        Result out = new Result();
        if (argb == null || w < 60 || h < 60 || argb.length < w * h) {
            out.reason = "صورة غير صالحة";
            return out;
        }
        int step = 1;
        while (Math.max(w, h) / (step + 1) >= targetMax) step++;
        int sw = w / step, sh = h / step;
        if (sw < 60 || sh < 60) { out.reason = "صورة صغيرة"; return out; }
        out.width = sw;
        out.height = sh;
        int n = sw * sh;
        float[] L = new float[n];
        float[] CR = new float[n];
        float[] CG = new float[n];
        int[] hist = new int[256];
        for (int y = 0; y < sh; y++) {
            for (int x = 0; x < sw; x++) {
                int r = 0, g = 0, b = 0, cnt = 0;
                int y0 = y * step, x0 = x * step;
                for (int yy = y0; yy < y0 + step && yy < h; yy++) {
                    int row = yy * w;
                    for (int xx = x0; xx < x0 + step && xx < w; xx++) {
                        int p = argb[row + xx];
                        r += (p >> 16) & 0xFF;
                        g += (p >> 8) & 0xFF;
                        b += p & 0xFF;
                        cnt++;
                    }
                }
                if (cnt == 0) cnt = 1;
                r /= cnt; g /= cnt; b /= cnt;
                int i = y * sw + x;
                float lum = 0.299f * r + 0.587f * g + 0.114f * b;
                L[i] = lum;
                CR[i] = (r - b) / 255f;
                CG[i] = (g - (r + b) * 0.5f) / 255f;
                hist[clamp255((int) lum)]++;
            }
        }
        int median = 128, acc = 0;
        for (int v = 0; v < 256; v++) {
            acc += hist[v];
            if (acc * 2 >= n) { median = v; break; }
        }

        float contrast = borderContrast(L, sw, sh);
        if (contrast < 5.5f) {
            out.reason = "تباين الإطار منخفض (" + Math.round(contrast * 10) / 10.0 + ") — إطار كامل";
            return out;
        }
        float gain = Math.min(2.4f, 16f / Math.max(1f, contrast));

        float[] gL = gradMag(L, sw, sh);
        float[] gC = gradMag(CR, sw, sh);
        float[] gT = gradMag(CG, sw, sh);
        float[] tex = texture(L, sw, sh);
        float[] D = new float[n];
        for (int i = 0; i < n; i++) {
            float wIll = L[i] < median ? 1.15f : 0.75f;
            D[i] = gain * (wIll * gL[i] + 2.0f * gC[i] + 1.9f * gT[i] + 2.5f * tex[i]);
        }
        int rad = Math.max(2, Math.round(0.044f * Math.min(sw, sh)));
        D = blur3(close(D, sw, sh, rad), sw, sh);

        float[][] bgCols = cornerBgColors(L, CR, CG, sw, sh);
        // ---- مرشحو الأقنعة: أفتح/أغمق (Otsu) + اختلاف عن الخلفية ----
        int otsu = otsu(L);
        java.util.ArrayList<boolean[]> masks = new java.util.ArrayList<boolean[]>();
        boolean[] bright = new boolean[n];
        boolean[] dark = new boolean[n];
        for (int i = 0; i < n; i++) {
            bright[i] = L[i] >= otsu;
            dark[i] = L[i] < otsu;
        }
        masks.add(bright);
        masks.add(dark);
        boolean[] bgPage = null; // مسار الخلفية متعطّل — Otsu بيلقط الحالتين

        float[] quad = null;
        String path = "";
        String why = "";
        float bestScore = 0f;
        int open = Math.max(1, Math.round(0.012f * Math.min(sw, sh)));
        for (int mi = 0; mi < masks.size(); mi++) {
            boolean[] mask = openMask(masks.get(mi), sw, sh, open);
            int[] comp = largestComponent(mask, sw, sh);
            if (comp == null) continue;
            float areaFrac = comp.length / (float) n;
            if (areaFrac < 0.10f || areaFrac > 0.97f) continue;
            java.util.ArrayList<float[]> pts = new java.util.ArrayList<float[]>();
            for (int idx : comp) {
                int x = idx % sw, y = idx / sw;
                if (x <= 1 || y <= 1 || x >= sw - 2 || y >= sh - 2) continue;
                if (!mask[idx - 1] || !mask[idx + 1] || !mask[idx - sw] || !mask[idx + sw]) {
                    pts.add(new float[]{x, y});
                }
            }
            if (pts.size() < 8) continue;
            float[] rect = minAreaRect(pts);
            if (rect == null) continue;
            rect = snapSides(rect, D, sw, sh);
            rect = expandIfInside(rect, L, CR, CG, bgCols, sw, sh);
            float score = scoreQuad(rect, D, sw, sh);
            if (System.getenv("SCANAK_DBG") != null) {
                System.out.println("  cand " + mi + " area=" + Math.round(areaFrac * 100) + "% score="
                        + Math.round(score * 10) / 10.0 + " quad=" + java.util.Arrays.toString(rect));
            }
            if (score < MIN_SCORE) continue;
            float weighted = score * (0.6f + 0.4f * Math.min(1f, areaFrac));
            if (weighted > bestScore) {
                bestScore = weighted;
                quad = rect;
                path = mi == 0 ? "bright" : (mi == 1 ? "dark" : "bg");
                why = path + " " + Math.round(areaFrac * 100) + "% · " + Math.round(score * 10) / 10.0;
            }
        }
        // لو الرباعي مغطّي أغلب الكادر، جرّب قص شرائط الخلفية واختار الأنضف
        if (quad != null && quadArea(quad, sw, sh) > 0.72f) {
            float[] trimmed = trimBackgroundBorders(L, CR, CG, bgCols, sw, sh);
            float ta = quadArea(trimmed, sw, sh);
            if (ta >= 0.5f && ta < quadArea(quad, sw, sh) - 0.01f) {
                quad = trimmed;
                path = "trim";
                bestScore = Math.max(MIN_SCORE, scoreQuad(quad, D, sw, sh));
                why = "قص شرائط خلفية " + Math.round(ta * 100) + "%";
            }
        }
        float[] ink = inkAnchor(L, sw, sh);
        if (ink != null && quadArea(ink, sw, sh) >= AREA_MIN) {
            float area = quad == null ? 0 : quadArea(quad, sw, sh);
            float tilt = quad == null ? 0 : tiltDeg(quad);
            if (quad == null || tilt > 3f || area > 0.95f) {
                quad = ink;
                path = "ink";
                bestScore = Math.max(MIN_SCORE, scoreQuad(quad, D, sw, sh));
                why = "مرساة النص " + Math.round(quadArea(ink, sw, sh) * 100) + "%";
            }
        }
        if (quad == null) {
            float[] bgTrim = trimBackgroundBorders(L, CR, CG, bgCols, sw, sh);
            float[] lineTrim = expandIfInside(trimEdges(D, sw, sh), L, CR, CG, bgCols, sw, sh);
            // نختار اللي بيشيل خلفية أكتر من غير ما يقطع الصفحة
            quad = quadArea(bgTrim, sw, sh) <= quadArea(lineTrim, sw, sh) ? bgTrim : lineTrim;
            path = "trim";
            bestScore = Math.max(MIN_SCORE, scoreQuad(quad, D, sw, sh));
            why = "قص الحواف";
        }
        out.score = bestScore;
        // بوابة أخيرة: لو الرباعي ما زال غير منطقي → إطار كامل
        float area = quadArea(quad, sw, sh);
        if (area < AREA_MIN) {
            out.reason = why + " · مساحة صغيرة";
            return out;
        }
        out.quad = norm(quad, sw, sh);
        out.confidence = Math.max(0.25f, Math.min(1f, out.score / 36f));
        out.path = path;
        out.reason = why;
        out.magnetLines = new float[]{quad[0] / sw, quad[1] / sh, quad[2] / sw, quad[3] / sh,
                quad[2] / sw, quad[3] / sh, quad[4] / sw, quad[5] / sh,
                quad[4] / sw, quad[5] / sh, quad[6] / sw, quad[7] / sh,
                quad[6] / sw, quad[7] / sh, quad[0] / sw, quad[1] / sh};
        return out;
    }

    // ---------------- الخلفية ----------------
    private static float[][] kmeans(java.util.List<float[]> pts, int k) {
        if (pts.isEmpty()) return new float[][]{{128f, 0f, 0f}};
        float[][] c = new float[k][3];
        for (int i = 0; i < k; i++) c[i] = pts.get(i * pts.size() / k).clone();
        int[] assign = new int[pts.size()];
        for (int iter = 0; iter < 12; iter++) {
            for (int i = 0; i < pts.size(); i++) {
                float[] p = pts.get(i);
                int best = 0;
                float bd = Float.MAX_VALUE;
                for (int j = 0; j < k; j++) {
                    float dl = p[0] - c[j][0], da = p[1] - c[j][1], db = p[2] - c[j][2];
                    float d = dl * dl + da * da + db * db;
                    if (d < bd) { bd = d; best = j; }
                }
                assign[i] = best;
            }
            float[][] sum = new float[k][3];
            int[] cnt = new int[k];
            for (int i = 0; i < pts.size(); i++) {
                float[] p = pts.get(i);
                int j = assign[i];
                sum[j][0] += p[0]; sum[j][1] += p[1]; sum[j][2] += p[2];
                cnt[j]++;
            }
            for (int j = 0; j < k; j++) {
                if (cnt[j] == 0) continue;
                c[j][0] = sum[j][0] / cnt[j];
                c[j][1] = sum[j][1] / cnt[j];
                c[j][2] = sum[j][2] / cnt[j];
            }
        }
        return c;
    }

    /** إغلاق قناع (توسيع ثم تقليص) لسدّ ثقوب الأنماط. */
    private static boolean[] closeMask(boolean[] m, int w, int h, int r) {
        return erode(dilate(m, w, h, r), w, h, r);
    }

    /** قص الحواف: لكل حافة أقوى خط داخل 12% منها. */
    private static float[] trimEdges(float[] D, int w, int h) {
        float[] q = new float[]{0, 0, w - 1, 0, w - 1, h - 1, 0, h - 1};
        float maxIn = 0.12f * Math.min(w, h);
        float top = bestLinePos(D, w, h, true, 0, (int) maxIn, 1);
        float bottom = bestLinePos(D, w, h, true, h - 1, (int) maxIn, -1);
        float left = bestLinePos(D, w, h, false, 0, (int) maxIn, 1);
        float right = bestLinePos(D, w, h, false, w - 1, (int) maxIn, -1);
        if (top > 0) { q[1] = top; q[3] = top; }
        if (bottom > 0) { q[5] = bottom; q[7] = bottom; }
        if (left > 0) { q[0] = left; q[6] = left; }
        if (right > 0) { q[2] = right; q[4] = right; }
        return q;
    }

    private static float bestLinePos(float[] D, int w, int h, boolean horizontal, int from, int maxIn, int dir) {
        int along = horizontal ? w : h;
        int across = horizontal ? h : w;
        float bestScore = 0, bestPos = 0;
        float[] scores = new float[Math.max(1, maxIn)];
        for (int k = 2; k < maxIn; k++) {
            int pos = from + dir * k;
            if (pos <= 1 || pos >= across - 2) break;
            float sum = 0;
            int cnt = 0;
            for (int t = 0; t < along; t += 2) {
                float v = 0;
                for (int d = -2; d <= 2; d++) {
                    int p = pos + d;
                    if (p < 0 || p >= across) continue;
                    float dv = horizontal ? D[p * w + t] : D[t * w + p];
                    if (dv > v) v = dv;
                }
                sum += v;
                cnt++;
            }
            float score = sum / Math.max(1, cnt);
            scores[k] = score;
            if (score > bestScore) { bestScore = score; bestPos = pos; }
        }
        if (bestScore <= 20f) return 0f;
        // نختار الأبعد عن الحافة اللي نتيجته ≥70% من الأقوى (قص الحواف مش الداخل)
        float cut = bestScore * 0.7f;
        for (int k = 2; k < maxIn; k++) {
            if (scores[k] >= cut) return from + dir * k;
        }
        return bestPos;
    }

    /** Otsu على هيستوجرام الإضاءة. */
    private static int otsu(float[] L) {
        int[] hist = new int[256];
        for (float v : L) hist[clamp255((int) v)]++;
        int total = L.length;
        double sum = 0;
        for (int i = 0; i < 256; i++) sum += i * hist[i];
        double sumB = 0;
        int wB = 0;
        double maxVar = -1;
        int best = 128;
        for (int t = 0; t < 256; t++) {
            wB += hist[t];
            if (wB == 0) continue;
            int wF = total - wB;
            if (wF == 0) break;
            sumB += t * hist[t];
            double mB = sumB / wB;
            double mF = (sum - sumB) / wF;
            double var = (double) wB * wF * (mB - mF) * (mB - mF);
            if (var > maxVar) { maxVar = var; best = t; }
        }
        return best;
    }

    /** قناع الصفحة باختلاف لونها عن خلفية الأركان، أو null لو مفيش خلفية متمايزة. */
    private static boolean[] bgDifferenceMask(float[] L, float[] CR, float[] CG, int w, int h) {
        int n = w * h;
        int patch = Math.max(4, Math.round(Math.min(w, h) * 0.06f));
        float[] center = patchColor(L, CR, CG, w, (w - patch) / 2, (h - patch) / 2, patch, patch);
        int[][] corners = {{0, 0}, {w - patch, 0}, {0, h - patch}, {w - patch, h - patch}};
        java.util.ArrayList<float[]> samples = new java.util.ArrayList<float[]>();
        for (int[] c : corners) {
            float[] col = patchColor(L, CR, CG, w, c[0], c[1], patch, patch);
            float dl = col[0] - center[0];
            float da = (col[1] - center[1]) * 255f;
            float db = (col[2] - center[2]) * 255f;
            float d = (float) Math.sqrt(dl * dl + da * da * 0.65f + db * db * 0.65f);
            if (d < 26f) continue;
            for (int y = c[1]; y < c[1] + patch; y += 2)
                for (int x = c[0]; x < c[0] + patch; x += 2) {
                    int i = y * w + x;
                    samples.add(new float[]{L[i], CR[i] * 255f, CG[i] * 255f});
                }
        }
        if (samples.isEmpty()) return null;
        float[][] centers = kmeans(samples, 3);
        boolean[] page = new boolean[n];
        int cnt = 0;
        for (int i = 0; i < n; i++) {
            float l = L[i], a = CR[i] * 255f, b = CG[i] * 255f;
            float best = Float.MAX_VALUE;
            for (float[] c : centers) {
                float dl = l - c[0], da = a - c[1], db = b - c[2];
                float d = (float) Math.sqrt(dl * dl * 0.85f + da * da * 0.65f + db * db * 0.65f);
                if (d < best) best = d;
            }
            page[i] = best >= 40f;
            if (page[i]) cnt++;
        }
        if (cnt < n * 0.1f) return null;
        return page;
    }

    private static boolean[] openMask(boolean[] m, int w, int h, int r) {
        return dilate(erode(m, w, h, r), w, h, r);
    }

    /**
     * قص شرائط الخلفية من الحواف: لكل حافة، طالما الشريط الداخلي (1%) أغلبه لون خلفية،
     * ندخل لجوه. ده اللي بيشيل كعب الكتاب وشريط الترابيزة لما الصفحة مالية الكادر.
     */
    private static float[] trimBackgroundBorders(float[] L, float[] CR, float[] CG,
                                                 float[][] bgCols, int w, int h) {
        float[] q = new float[]{0, 0, w - 1, 0, w - 1, h - 1, 0, h - 1};
        if (bgCols == null || bgCols.length == 0) return q;
        float band = Math.max(2f, Math.min(w, h) * 0.01f);
        int maxSteps = (int) (0.12f * Math.min(w, h) / band);
        // أعلى/أسفل
        float top = 0;
        for (int k = 0; k < maxSteps; k++) {
            float y = top + band * 0.5f;
            if (bgFractionRow(L, CR, CG, bgCols, w, h, Math.round(y), true) < 0.55f) break;
            top += band;
        }
        float bottom = h - 1;
        for (int k = 0; k < maxSteps; k++) {
            float y = bottom - band * 0.5f;
            if (bgFractionRow(L, CR, CG, bgCols, w, h, Math.round(y), true) < 0.55f) break;
            bottom -= band;
        }
        float left = 0;
        for (int k = 0; k < maxSteps; k++) {
            float x = left + band * 0.5f;
            if (bgFractionRow(L, CR, CG, bgCols, w, h, Math.round(x), false) < 0.55f) break;
            left += band;
        }
        float right = w - 1;
        for (int k = 0; k < maxSteps; k++) {
            float x = right - band * 0.5f;
            if (bgFractionRow(L, CR, CG, bgCols, w, h, Math.round(x), false) < 0.55f) break;
            right -= band;
        }
        if (right - left < w * 0.3f || bottom - top < h * 0.3f) return q; // قص زيادة → إطار كامل
        return new float[]{left, top, right, top, right, bottom, left, bottom};
    }

    private static float bgFractionRow(float[] L, float[] CR, float[] CG, float[][] bgCols,
                                       int w, int h, int pos, boolean horizontal) {
        int along = horizontal ? w : h;
        int bg = 0, cnt = 0;
        for (int t = 0; t < along; t += 3) {
            int x = horizontal ? t : pos;
            int y = horizontal ? pos : t;
            if (x < 0 || y < 0 || x >= w || y >= h) continue;
            int i = y * w + x;
            cnt++;
            for (float[] c : bgCols) {
                float dl = L[i] - c[0], da = CR[i] * 255f - c[1], db = CG[i] * 255f - c[2];
                float d = (float) Math.sqrt(dl * dl * 0.85f + da * da * 0.65f + db * db * 0.65f);
                if (d < 38f) { bg++; break; }
            }
        }
        return cnt == 0 ? 0f : bg / (float) cnt;
    }

    /**
     * مرساة النص: أكبر تجمع حبر على الصفحة → صندوقه → توسيع ثابت لكل ضلع
     * لحد ما يقرب من حافة الصفحة. النص دايمًا جوّه الورقة، والكعب/الترابيزة برّه.
     * لو مفيش حبر كافي → null (إطار كامل).
     */
    private static float[] inkAnchor(float[] L, int w, int h) {
        int n = w * h;
        // مستوى الورق = المئين 90
        int[] hist = new int[256];
        for (float v : L) hist[clamp255((int) v)]++;
        int paper = 255, acc = 0, target = (int) (n * 0.90f);
        for (int v = 255; v >= 0; v--) {
            acc += hist[v];
            if (acc >= target) { paper = v; break; }
        }
        float thr = paper * 0.70f;
        // تجميع الحبر: نقاط الحبر المهمة (استبعاد الحواف 3%)
        java.util.ArrayList<Integer> pts = new java.util.ArrayList<Integer>();
        int margin = Math.max(2, Math.round(Math.min(w, h) * 0.03f));
        for (int y = margin; y < h - margin; y++) {
            for (int x = margin; x < w - margin; x++) {
                if (L[y * w + x] < thr) pts.add(y * w + x);
            }
        }
        if (pts.size() < n * 0.004f) return null;
        // صندوق بكمّيات 0.5%..99.5% على إحداثيات الحبر
        int[] xs = new int[pts.size()], ys = new int[pts.size()];
        for (int i = 0; i < pts.size(); i++) { xs[i] = pts.get(i) % w; ys[i] = pts.get(i) / w; }
        java.util.Arrays.sort(xs);
        java.util.Arrays.sort(ys);
        int lo = (int) (xs.length * 0.005f), hi = Math.min(xs.length - 1, (int) (xs.length * 0.995f));
        float x0 = xs[lo], x1 = xs[hi], y0 = ys[lo], y1 = ys[hi];
        // توسيع ثابت 7% من البعد الأصغر لكل ضلع
        float pad = 0.07f * Math.min(w, h);
        x0 -= pad; x1 += pad; y0 -= pad; y1 += pad;
        x0 = Math.max(0, x0); y0 = Math.max(0, y0);
        x1 = Math.min(w - 1, x1); y1 = Math.min(h - 1, y1);
        if (x1 - x0 < w * 0.15f || y1 - y0 < h * 0.15f) return null;
        return new float[]{x0, y0, x1, y0, x1, y1, x0, y1};
    }

    /** ميل الضلع العلوي بالدرجات. */
    private static float tiltDeg(float[] q) {
        float dx = q[2] - q[0], dy = q[3] - q[1];
        return (float) Math.abs(Math.toDegrees(Math.atan2(dy, dx)));
    }

    /** جلد تقريبي: Cr−Cb موجب وسaturation معتدل — بيستبعد الإيد من قناع الصفحة. */
    private static boolean isSkin(float cr, float cg, float l) {
        if (l < 45f) return false;
        float cb = -(0.168736f * 0f) ; // غير مستخدم
        // نستخدم تقريب من chroma: r−b موجب كبير + g−(r+b)/2 موجب
        float warm = cr * 255f;      // r−b
        float tint = cg * 255f;      // g−(r+b)/2
        return warm > 18f && warm < 90f && tint > 4f && tint < 42f && l > 70f;
    }

    // ---------------- هندسة ----------------
    /** مستطيل أدنى مساحة على كمّيات 3%..97% (بيتجاهل الشوائب البعيدة). */
    private static float[] minAreaRect(java.util.List<float[]> pts) {
        float bestArea = Float.MAX_VALUE;
        float[] best = null;
        int m = pts.size();
        float[] us = new float[m], vs = new float[m];
        for (int deg = 0; deg < 180; deg += 1) {
            double a = Math.toRadians(deg);
            float ca = (float) Math.cos(a), sa = (float) Math.sin(a);
            for (int i = 0; i < m; i++) {
                float[] p = pts.get(i);
                us[i] = p[0] * ca + p[1] * sa;
                vs[i] = -p[0] * sa + p[1] * ca;
            }
            java.util.Arrays.sort(us);
            java.util.Arrays.sort(vs);
            int lo = (int) (m * 0.03f), hi = Math.min(m - 1, (int) (m * 0.97f));
            float minU = us[lo], maxU = us[hi], minV = vs[lo], maxV = vs[hi];
            float area = (maxU - minU) * (maxV - minV);
            if (area < bestArea) {
                bestArea = area;
                best = orderCorners(new float[]{
                        minU * ca - minV * sa, minU * sa + minV * ca,
                        maxU * ca - minV * sa, maxU * sa + minV * ca,
                        maxU * ca - maxV * sa, maxU * sa + maxV * ca,
                        minU * ca - maxV * sa, minU * sa + maxV * ca});
            }
        }
        return best;
    }

    /** ترتيب الزوايا TL,TR,BR,BL بزاوية كل نقطة حوالين المركز (بيمنع تقاطع الأضلاع). */
    private static float[] orderCorners(float[] c) {
        float cx = 0, cy = 0;
        for (int i = 0; i < 4; i++) { cx += c[i * 2]; cy += c[i * 2 + 1]; }
        cx /= 4f; cy /= 4f;
        final float fcx = cx, fcy = cy;
        Integer[] idx = {0, 1, 2, 3};
        java.util.Arrays.sort(idx, new java.util.Comparator<Integer>() {
            @Override public int compare(Integer a, Integer b) {
                double aa = Math.atan2(c[a * 2 + 1] - fcy, c[a * 2] - fcx);
                double ab = Math.atan2(c[b * 2 + 1] - fcy, c[b * 2] - fcx);
                return Double.compare(aa, ab);
            }
        });
        int startI = 0;
        float best = Float.MAX_VALUE;
        for (int i = 0; i < 4; i++) {
            int k = idx[i];
            float s = c[k * 2] + c[k * 2 + 1];
            if (s < best) { best = s; startI = i; }
        }
        float[] out = new float[8];
        for (int i = 0; i < 4; i++) {
            int k = idx[(startI + i) % 4];
            out[i * 2] = c[k * 2];
            out[i * 2 + 1] = c[k * 2 + 1];
        }
        return out;
    }

    /** تنقيح كل ضلع على أقوى خط في خريطة الاختلاف داخل ±4% من موضعه. */
    private static float[] snapSides(float[] q, float[] D, int w, int h) {
        float[] out = q.clone();
        for (int side = 0; side < 4; side++) {
            int i = side, j = (side + 1) % 4;
            float x1 = q[i * 2], y1 = q[i * 2 + 1], x2 = q[j * 2], y2 = q[j * 2 + 1];
            float dx = x2 - x1, dy = y2 - y1;
            float len = (float) Math.sqrt(dx * dx + dy * dy);
            if (len < 10) continue;
            float nx = -dy / len, ny = dx / len;
            float maxOff = 0.04f * Math.min(w, h);
            float bestScore = -1, bestOff = 0;
            for (float off = -maxOff; off <= maxOff; off += 1f) {
                float s = 0;
                int steps = Math.max(6, Math.round(len));
                for (int t = 0; t < steps; t++) {
                    float u = t / (float) steps;
                    int x = Math.round(x1 + dx * u + nx * off);
                    int y = Math.round(y1 + dy * u + ny * off);
                    if (x < 0 || y < 0 || x >= w || y >= h) { s -= 4; continue; }
                    s += D[y * w + x];
                }
                s /= steps;
                if (s > bestScore) { bestScore = s; bestOff = off; }
            }
            if (bestOff != 0) {
                out[i * 2] += nx * bestOff;
                out[i * 2 + 1] += ny * bestOff;
                out[j * 2] += nx * bestOff;
                out[j * 2 + 1] += ny * bestOff;
            }
        }
        return out;
    }

    /**
     * مدّ كل ضلع برّه 2% (لحد 8 خطوات) طول ما الشريط اللي برّه شبه الشريط اللي جوّه.
     * يعني إحنا لسه جوّه الصفحة. أول ما يختلف (حد الصفحة/الخلفية) بنقف.
     * ده اللي بيمنع القص جوّه الصفحة (نص مقصوص) من غير ما يمدّ برّه الصفحة.
     */
    private static float[] expandIfInside(float[] q, float[] L, float[] CR, float[] CG,
                                          float[][] bgCols, int w, int h) {
        float[] out = q.clone();
        float stepOff = 0.02f * Math.min(w, h);
        for (int side = 0; side < 4; side++) {
            int i = side, j = (side + 1) % 4;
            for (int it = 0; it < 6; it++) {
                float x1 = out[i * 2], y1 = out[i * 2 + 1], x2 = out[j * 2], y2 = out[j * 2 + 1];
                float dx = x2 - x1, dy = y2 - y1;
                float len = (float) Math.sqrt(dx * dx + dy * dy);
                if (len < 10) break;
                float nx = -dy / len, ny = dx / len;
                float cx = 0, cy = 0;
                for (int k = 0; k < 4; k++) { cx += out[k * 2]; cy += out[k * 2 + 1]; }
                cx /= 4; cy /= 4;
                float mx = (x1 + x2) * 0.5f, my = (y1 + y2) * 0.5f;
                if (nx * (mx - cx) + ny * (my - cy) < 0) { nx = -nx; ny = -ny; }
                float[] inBand = bandColor(L, CR, CG, w, h, x1, y1, dx, dy, nx, ny, -stepOff * 1.2f);
                float[] outBand = bandColor(L, CR, CG, w, h, x1, y1, dx, dy, nx, ny, stepOff * 1.2f);
                if (inBand == null || outBand == null) break;
                float dl = inBand[0] - outBand[0];
                float da = (inBand[1] - outBand[1]) * 255f;
                float db = (inBand[2] - outBand[2]) * 255f;
                float d = (float) Math.sqrt(dl * dl + da * da * 0.7f + db * db * 0.7f);
                if (d > 22f) break;   // الحد ظهر → وقف
                out[i * 2] += nx * stepOff; out[i * 2 + 1] += ny * stepOff;
                out[j * 2] += nx * stepOff; out[j * 2 + 1] += ny * stepOff;
            }
        }
        return out;
    }

    /** متوسط لون شريط موازٍ لضلع على مسافة offset في اتجاه normal. */
    private static float[] bandColor(float[] L, float[] CR, float[] CG, int w, int h,
                                     float x1, float y1, float dx, float dy, float nx, float ny, float offset) {
        float l = 0, a = 0, b = 0;
        int c = 0;
        for (float t = 0.2f; t <= 0.81f; t += 0.1f) {
            int x = Math.round(x1 + dx * t + nx * offset);
            int y = Math.round(y1 + dy * t + ny * offset);
            if (x < 0 || y < 0 || x >= w || y >= h) continue;
            int k = y * w + x;
            l += L[k]; a += CR[k]; b += CG[k];
            c++;
        }
        if (c < 3) return null;
        return new float[]{l / c, a / c, b / c};
    }

    /** ألوان خلفية الأركان (اللي بتختلف عن وسط الكادر). */
    private static float[][] cornerBgColors(float[] L, float[] CR, float[] CG, int w, int h) {
        int patch = Math.max(4, Math.round(Math.min(w, h) * 0.06f));
        float[] center = patchColor(L, CR, CG, w, (w - patch) / 2, (h - patch) / 2, patch, patch);
        int[][] corners = {{0, 0}, {w - patch, 0}, {0, h - patch}, {w - patch, h - patch}};
        java.util.ArrayList<float[]> out = new java.util.ArrayList<float[]>();
        for (int[] c : corners) {
            float[] col = patchColor(L, CR, CG, w, c[0], c[1], patch, patch);
            float dl = col[0] - center[0];
            float da = (col[1] - center[1]) * 255f;
            float db = (col[2] - center[2]) * 255f;
            float d = (float) Math.sqrt(dl * dl + da * da * 0.65f + db * db * 0.65f);
            if (d < 26f) continue;
            out.add(col);
        }
        return out.toArray(new float[0][]);
    }

    private static float[] patchColor(float[] L, float[] CR, float[] CG, int w, int x0, int y0, int pw, int ph) {
        float l = 0, cr = 0, cg = 0;
        int c = 0;
        for (int y = y0; y < y0 + ph; y++) {
            for (int x = x0; x < x0 + pw; x++) {
                int i = y * w + x;
                l += L[i]; cr += CR[i]; cg += CG[i];
                c++;
            }
        }
        if (c == 0) c = 1;
        return new float[]{l / c, cr / c, cg / c};
    }

    private static float scoreQuad(float[] q, float[] D, int w, int h) {
        float[] e = new float[4];
        float area = 0f;
        for (int i = 0; i < 4; i++) {
            int j = (i + 1) % 4;
            float x1 = q[i * 2], y1 = q[i * 2 + 1], x2 = q[j * 2], y2 = q[j * 2 + 1];
            e[i] = edgeMean(D, x1, y1, x2, y2, w, h);
            area += x1 * y2 - x2 * y1;
        }
        area = Math.abs(area) * 0.5f / (w * (float) h);
        if (area < AREA_MIN || area > AREA_MAX) return 0f;
        float minSide = Math.min(Math.min(dist(q, 0), dist(q, 1)), Math.min(dist(q, 2), dist(q, 3)));
        if (minSide < SIDE_MIN * Math.min(w, h)) return 0f;
        float maxCos = 0f;
        for (int i = 0; i < 4; i++) {
            int j = (i + 1) % 4, k = (i + 2) % 4;
            float ax = q[j * 2] - q[i * 2], ay = q[j * 2 + 1] - q[i * 2 + 1];
            float bx = q[k * 2] - q[j * 2], by = q[k * 2 + 1] - q[j * 2 + 1];
            float na = (float) Math.sqrt(ax * ax + ay * ay), nb = (float) Math.sqrt(bx * bx + by * by);
            if (na < 1e-3f || nb < 1e-3f) return 0f;
            maxCos = Math.max(maxCos, Math.abs((ax * bx + ay * by) / (na * nb)));
        }
        if (maxCos > COS_MAX) return 0f;
        float wA = (dist(q, 0) + dist(q, 2)) * 0.5f, hA = (dist(q, 1) + dist(q, 3)) * 0.5f;
        float aspect = Math.max(wA, hA) / Math.max(1f, Math.min(wA, hA));
        if (aspect > ASPECT_MAX) return 0f;
        float rect = 1f - maxCos;
        float edgeMean = (e[0] + e[1] + e[2] + e[3]) * 0.25f;
        return edgeMean * (float) Math.pow(area, 0.24) * rect * 1.6f;
    }

    private static float quadArea(float[] q, int w, int h) {
        float a = 0f;
        for (int i = 0; i < 4; i++) {
            int j = (i + 1) % 4;
            a += q[i * 2] * q[j * 2 + 1] - q[j * 2] * q[i * 2 + 1];
        }
        return Math.abs(a) * 0.5f / (w * (float) h);
    }

    private static float dist(float[] q, int i) {
        int j = (i + 1) % 4;
        float dx = q[j * 2] - q[i * 2], dy = q[j * 2 + 1] - q[i * 2 + 1];
        return (float) Math.sqrt(dx * dx + dy * dy);
    }

    private static float edgeMean(float[] D, float x1, float y1, float x2, float y2, int w, int h) {
        float dx = x2 - x1, dy = y2 - y1;
        float len = (float) Math.sqrt(dx * dx + dy * dy);
        int steps = Math.max(4, Math.round(len));
        float sum = 0f;
        for (int s = 0; s < steps; s++) {
            float t = s / (float) steps;
            int x = Math.round(x1 + dx * t), y = Math.round(y1 + dy * t);
            if (x < 0 || y < 0 || x >= w || y >= h) continue;
            sum += D[y * w + x];
        }
        return sum / steps;
    }

    private static float[] norm(float[] q, int w, int h) {
        float[] o = new float[8];
        for (int i = 0; i < 4; i++) {
            o[i * 2] = q[i * 2] / w;
            o[i * 2 + 1] = q[i * 2 + 1] / h;
        }
        return o;
    }

    // ---------------- أقنعة ----------------
    private static boolean[] dilate(boolean[] m, int w, int h, int r) {
        boolean[] t = new boolean[m.length];
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++) {
                boolean v = false;
                for (int k = Math.max(0, x - r); k <= Math.min(w - 1, x + r) && !v; k++) v = m[y * w + k];
                t[y * w + x] = v;
            }
        boolean[] o = new boolean[m.length];
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++) {
                boolean v = false;
                for (int k = Math.max(0, y - r); k <= Math.min(h - 1, y + r) && !v; k++) v = t[k * w + x];
                o[y * w + x] = v;
            }
        return o;
    }

    private static boolean[] erode(boolean[] m, int w, int h, int r) {
        boolean[] t = new boolean[m.length];
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++) {
                boolean v = true;
                for (int k = Math.max(0, x - r); k <= Math.min(w - 1, x + r) && v; k++) v = m[y * w + k];
                t[y * w + x] = v;
            }
        boolean[] o = new boolean[m.length];
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++) {
                boolean v = true;
                for (int k = Math.max(0, y - r); k <= Math.min(h - 1, y + r) && v; k++) v = t[k * w + x];
                o[y * w + x] = v;
            }
        return o;
    }

    private static int[] largestComponent(boolean[] mask, int w, int h) {
        int n = w * h;
        int[] label = new int[n];
        int bestLabel = 0, bestSize = 0, cur = 0;
        int[] queue = new int[n];
        for (int i = 0; i < n; i++) {
            if (!mask[i] || label[i] != 0) continue;
            cur++;
            int head = 0, tail = 0;
            queue[tail++] = i;
            label[i] = cur;
            while (head < tail) {
                int p = queue[head++];
                int x = p % w, y = p / w;
                if (x > 0 && mask[p - 1] && label[p - 1] == 0) { label[p - 1] = cur; queue[tail++] = p - 1; }
                if (x < w - 1 && mask[p + 1] && label[p + 1] == 0) { label[p + 1] = cur; queue[tail++] = p + 1; }
                if (y > 0 && mask[p - w] && label[p - w] == 0) { label[p - w] = cur; queue[tail++] = p - w; }
                if (y < h - 1 && mask[p + w] && label[p + w] == 0) { label[p + w] = cur; queue[tail++] = p + w; }
            }
            if (tail > bestSize) { bestSize = tail; bestLabel = cur; }
        }
        if (bestLabel == 0) return null;
        int[] out = new int[bestSize];
        int k = 0;
        for (int i = 0; i < n; i++) if (label[i] == bestLabel) out[k++] = i;
        return out;
    }

    // ---------------- أدوات صور ----------------
    private static float[] gradMag(float[] a, int w, int h) {
        float[] out = new float[w * h];
        for (int y = 1; y < h - 1; y++) {
            for (int x = 1; x < w - 1; x++) {
                int i = y * w + x;
                float gx = (a[i - w + 1] + 2 * a[i + 1] + a[i + w + 1])
                        - (a[i - w - 1] + 2 * a[i - 1] + a[i + w - 1]);
                float gy = (a[i + w - 1] + 2 * a[i + w] + a[i + w + 1])
                        - (a[i - w - 1] + 2 * a[i - w] + a[i - w + 1]);
                out[i] = (Math.abs(gx) + Math.abs(gy)) * 0.25f;
            }
        }
        return out;
    }

    private static float[] texture(float[] a, int w, int h) {
        float[] out = new float[w * h];
        for (int y = 1; y < h - 1; y++) {
            for (int x = 1; x < w - 1; x++) {
                int i = y * w + x;
                float m = 0f;
                for (int dy = -1; dy <= 1; dy++) for (int dx = -1; dx <= 1; dx++) m += a[i + dy * w + dx];
                m /= 9f;
                float s = 0f;
                for (int dy = -1; dy <= 1; dy++)
                    for (int dx = -1; dx <= 1; dx++) {
                        float d = a[i + dy * w + dx] - m;
                        s += d * d;
                    }
                out[i] = (float) Math.sqrt(s / 9f);
            }
        }
        return out;
    }

    private static float borderContrast(float[] L, int w, int h) {
        int band = Math.max(2, Math.min(w, h) / 40);
        double sum = 0; int cnt = 0;
        for (int y = 0; y < h; y++) {
            boolean edgeRow = y < band || y >= h - band;
            for (int x = 0; x < w; x++) {
                if (!edgeRow && x >= band && x < w - band) continue;
                sum += L[y * w + x]; cnt++;
            }
        }
        double mean = cnt == 0 ? 0 : sum / cnt;
        double dev = 0;
        for (int y = 0; y < h; y++) {
            boolean edgeRow = y < band || y >= h - band;
            for (int x = 0; x < w; x++) {
                if (!edgeRow && x >= band && x < w - band) continue;
                dev += Math.abs(L[y * w + x] - mean);
            }
        }
        return cnt == 0 ? 0f : (float) (dev / cnt);
    }

    private static float[] close(float[] a, int w, int h, int r) {
        float[] d = a.clone();
        float[] tmp = new float[w * h];
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++) {
                float m = 0f;
                for (int k = Math.max(0, x - r); k <= Math.min(w - 1, x + r); k++) { float v = d[y * w + k]; if (v > m) m = v; }
                tmp[y * w + x] = m;
            }
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++) {
                float m = 0f;
                for (int k = Math.max(0, y - r); k <= Math.min(h - 1, y + r); k++) { float v = tmp[k * w + x]; if (v > m) m = v; }
                d[y * w + x] = m;
            }
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++) {
                float m = Float.MAX_VALUE;
                for (int k = Math.max(0, x - r); k <= Math.min(w - 1, x + r); k++) { float v = d[y * w + k]; if (v < m) m = v; }
                tmp[y * w + x] = m;
            }
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++) {
                float m = Float.MAX_VALUE;
                for (int k = Math.max(0, y - r); k <= Math.min(h - 1, y + r); k++) { float v = tmp[k * w + x]; if (v < m) m = v; }
                d[y * w + x] = m;
            }
        return d;
    }

    private static float[] blur3(float[] a, int w, int h) {
        float[] out = new float[w * h];
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++) {
                float s = 0f; int c = 0;
                for (int dy = -1; dy <= 1; dy++) {
                    int yy = y + dy;
                    if (yy < 0 || yy >= h) continue;
                    for (int dx = -1; dx <= 1; dx++) {
                        int xx = x + dx;
                        if (xx < 0 || xx >= w) continue;
                        s += a[yy * w + xx]; c++;
                    }
                }
                out[y * w + x] = s / Math.max(1, c);
            }
        return out;
    }

    private static int clamp255(int v) { return v < 0 ? 0 : (v > 255 ? 255 : v); }
    private static int clampI(int v, int lo, int hi) { return v < lo ? lo : (v > hi ? hi : v); }
}
