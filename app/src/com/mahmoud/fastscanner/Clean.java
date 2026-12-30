package com.mahmoud.fastscanner;

/**
 * تنضيف الصفحة بعد القص: تصحيح إضاءة (قسمة على الخلفية) + مدّ تباين + ميل متبقي.
 * نقية (int[] ARGB) عشان تتختبر على JVM.
 */
final class Clean {

    private Clean() {}

    /** عتبة التشبّع: فوق كده البكسل «ملوّن» وميتلمسش ولا يتفتّح. */
    static final int SAT_T = 77;              // ~30% تشبّع
    /** نسبة تشبّع الصفحة اللي فوقها نستخدم تبييض لطيف. */
    static final double SAT_GENTLE = 0.30;
    /** آخر نسبة تشبّع اتحسبت (للتشخيص). */
    static double lastSaturation = 0;

    /**
     * تصحيح الإضاءة ومدّ التباين: الورق المحايد يبقى ~250 والنص ~25 من غير حرق الرصاص،
     * وأي بكسل ملوّن (تشبّع فوق SAT_T) بيفضل زي ما هو بالحرف.
     */
    static int[] whiten(int[] argb, int w, int h) {
        int n = w * h;
        int[] lum = new int[n];
        boolean[] color = new boolean[n];
        for (int i = 0; i < n; i++) {
            int p = argb[i];
            int r = (p >> 16) & 0xFF, g = (p >> 8) & 0xFF, b = p & 0xFF;
            lum[i] = (299 * r + 587 * g + 114 * b) / 1000;
            int mx = Math.max(r, Math.max(g, b)), mn = Math.min(r, Math.min(g, b));
            int sat = mx <= 0 ? 0 : (mx - mn) * 255 / mx;
            color[i] = sat >= SAT_T;
        }
        int colorCount = 0;
        for (int i = 0; i < n; i++) if (color[i]) colorCount++;
        lastSaturation = n == 0 ? 0 : colorCount / (double) n;
        boolean gentle = lastSaturation > SAT_GENTLE;

        // 1) خلفية محلية من البكسلات المحايدة بس
        int rad = Math.max(8, Math.min(w, h) / 24);
        long[] iL = new long[(w + 1) * (h + 1)];
        long[] iC = new long[(w + 1) * (h + 1)];
        for (int y = 0; y < h; y++) {
            long rowL = 0, rowC = 0;
            for (int x = 0; x < w; x++) {
                int idx = y * w + x;
                if (!color[idx]) { rowL += lum[idx]; rowC++; }
                iL[(y + 1) * (w + 1) + (x + 1)] = iL[y * (w + 1) + (x + 1)] + rowL;
                iC[(y + 1) * (w + 1) + (x + 1)] = iC[y * (w + 1) + (x + 1)] + rowC;
            }
        }
        int paperGlobal = percentileMasked(lum, color, 85);
        int[] corr = new int[n];
        for (int y = 0; y < h; y++) {
            int y0 = Math.max(0, y - rad), y1 = Math.min(h - 1, y + rad);
            for (int x = 0; x < w; x++) {
                int idx = y * w + x;
                if (color[idx]) { corr[idx] = lum[idx]; continue; }
                int x0 = Math.max(0, x - rad), x1 = Math.min(w - 1, x + rad);
                long sL = iL[(y1 + 1) * (w + 1) + (x1 + 1)] - iL[y0 * (w + 1) + (x1 + 1)]
                        - iL[(y1 + 1) * (w + 1) + x0] + iL[y0 * (w + 1) + x0];
                long sC = iC[(y1 + 1) * (w + 1) + (x1 + 1)] - iC[y0 * (w + 1) + (x1 + 1)]
                        - iC[(y1 + 1) * (w + 1) + x0] + iC[y0 * (w + 1) + x0];
                int bg = sC <= 0 ? paperGlobal : (int) (sL / sC);
                if (bg < 25) bg = 25;
                int v = lum[idx] * 255 / bg;
                corr[idx] = v > 255 ? 255 : v;
            }
        }
        // 2) تسطيح إضاءة على مربعات — المحايد بس
        corr = flattenMasked(corr, color, w, h, gentle);
        // 3) مستويات من المحايد بس
        int neutralCount = 0;
        for (int i = 0; i < n; i++) if (!color[i]) neutralCount++;
        int paper, ink;
        if (neutralCount < Math.max(64, n / 100)) {
            paper = 255;
            ink = 55;
        } else {
            paper = percentileMasked(corr, color, 85);
            ink = percentileMasked(corr, color, 3);
            if (paper - ink < 40) {
                if (ink > 200) ink = Math.max(0, paper - 200);
                else paper = Math.min(255, ink + 40);
            }
        }
        double span = Math.max(30, paper - ink);
        final int inkOut = 35;
        final double limit = gentle ? 246.0 : 255.0;
        int[] out = new int[n];
        for (int i = 0; i < n; i++) {
            if (color[i]) { out[i] = argb[i]; continue; }
            int v = clamp((int) (inkOut + (corr[i] - ink) * (limit - inkOut) / span));
            int p = argb[i];
            int rr = (p >> 16) & 0xFF, gg = (p >> 8) & 0xFF, bb = p & 0xFF;
            int l = lum[i] == 0 ? 1 : lum[i];
            rr = clamp((int) ((long) rr * v / l));
            gg = clamp((int) ((long) gg * v / l));
            bb = clamp((int) ((long) bb * v / l));
            out[i] = 0xFF000000 | (rr << 16) | (gg << 8) | bb;
        }
        if (gentle) return out;
        // 4) قطع أبيض محلي + حماية الخطوط + unsharp — على المحايد بس
        int[] outLum = new int[n];
        for (int i = 0; i < n; i++) outLum[i] = out[i] & 0xFF;
        int[] localPaper = tilePaper(out, w, h);
        int[] localMin = new int[n];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int mn = 255;
                for (int dy = -1; dy <= 1; dy++) {
                    int yy = y + dy; if (yy < 0 || yy >= h) continue;
                    for (int dx = -1; dx <= 1; dx++) {
                        int xx = x + dx; if (xx < 0 || xx >= w) continue;
                        int val = outLum[yy * w + xx];
                        if (val < mn) mn = val;
                    }
                }
                localMin[y * w + x] = mn;
            }
        }
        for (int i = 0; i < n; i++) {
            if (color[i]) continue;
            int v0 = outLum[i];
            boolean nearStroke = localMin[i] < localPaper[i] - 40;
            if (!nearStroke) {
                if (localPaper[i] - v0 < 12 && v0 > inkOut + 10) out[i] = 0xFFFFFFFF;
            } else {
                int orig = lum[i];
                if (orig < v0) {
                    int p = out[i];
                    int rr = (p >> 16) & 0xFF, gg = (p >> 8) & 0xFF, bb = p & 0xFF;
                    int l = Math.max(1, v0);
                    rr = clamp((int) ((long) rr * orig / l));
                    gg = clamp((int) ((long) gg * orig / l));
                    bb = clamp((int) ((long) bb * orig / l));
                    out[i] = 0xFF000000 | (rr << 16) | (gg << 8) | bb;
                }
            }
        }
        out = unsharpMasked(out, color, w, h, 0.6);
        return out;
    }

    /**
     * «أصلي»: تصحيح إضاءة خفيف بس — موازنة بياض + قسمة على خلفية محلية بحد أقصى،
     * من غير تبييض ولا مدّ تباين ولا مساس بالألوان (البكسلات الملوّنة زي ما هي).
     */
    static int[] normalizeOnly(int[] argb, int w, int h) {
        int n = w * h;
        int[] lum = new int[n];
        boolean[] color = new boolean[n];
        for (int i = 0; i < n; i++) {
            int p = argb[i];
            int r = (p >> 16) & 0xFF, g = (p >> 8) & 0xFF, b = p & 0xFF;
            lum[i] = (299 * r + 587 * g + 114 * b) / 1000;
            int mx = Math.max(r, Math.max(g, b)), mn = Math.min(r, Math.min(g, b));
            color[i] = mx > 0 && (mx - mn) * 255 / mx >= SAT_T;
        }
        // 1) موازنة بياض من الورق نفسه (بكسلات فاتحة محايدة)
        int paper = percentileMasked(lum, color, 88);
        double sr = 0, sg = 0, sb = 0;
        long cnt = 0;
        for (int i = 0; i < n; i++) {
            if (color[i] || lum[i] < paper * 0.85) continue;
            int p = argb[i];
            sr += (p >> 16) & 0xFF; sg += (p >> 8) & 0xFF; sb += p & 0xFF;
            cnt++;
        }
        double wr = 1, wg = 1, wb = 1;
        if (cnt > 200) {
            double mr = sr / cnt, mg = sg / cnt, mb = sb / cnt;
            double ma = (mr + mg + mb) / 3.0;
            wr = clampD(ma / Math.max(1, mr), 0.85, 1.18);
            wg = clampD(ma / Math.max(1, mg), 0.85, 1.18);
            wb = clampD(ma / Math.max(1, mb), 0.85, 1.18);
        }
        // 2) خلفية محلية (نافذة كبيرة) من المحايد → رفع خفيف بحد أقصى 1.6×
        int rad = Math.max(10, Math.min(w, h) / 14);
        long[] iL = new long[(w + 1) * (h + 1)];
        long[] iC = new long[(w + 1) * (h + 1)];
        for (int y = 0; y < h; y++) {
            long rl = 0, rc = 0;
            for (int x = 0; x < w; x++) {
                int idx = y * w + x;
                if (!color[idx]) { rl += lum[idx]; rc++; }
                iL[(y + 1) * (w + 1) + (x + 1)] = iL[y * (w + 1) + (x + 1)] + rl;
                iC[(y + 1) * (w + 1) + (x + 1)] = iC[y * (w + 1) + (x + 1)] + rc;
            }
        }
        int[] out = new int[n];
        double gainSum = 0;
        long gainCnt = 0;
        for (int y = 0; y < h; y++) {
            int y0 = Math.max(0, y - rad), y1 = Math.min(h - 1, y + rad);
            for (int x = 0; x < w; x++) {
                int idx = y * w + x;
                int p = argb[idx];
                if (color[idx]) { out[idx] = p; continue; }   // اللون ما يتلمسش
                int x0 = Math.max(0, x - rad), x1 = Math.min(w - 1, x + rad);
                long sL = iL[(y1 + 1) * (w + 1) + (x1 + 1)] - iL[y0 * (w + 1) + (x1 + 1)]
                        - iL[(y1 + 1) * (w + 1) + x0] + iL[y0 * (w + 1) + x0];
                long sC = iC[(y1 + 1) * (w + 1) + (x1 + 1)] - iC[y0 * (w + 1) + (x1 + 1)]
                        - iC[(y1 + 1) * (w + 1) + x0] + iC[y0 * (w + 1) + x0];
                double bg = sC <= 0 ? paper : (double) sL / sC;
                if (bg < 25) bg = 25;
                double gain = Math.min(1.6, Math.max(1.0, 235.0 / bg));
                int rr = clamp((int) Math.round(((p >> 16) & 0xFF) * wr * gain));
                int gg = clamp((int) Math.round(((p >> 8) & 0xFF) * wg * gain));
                int bb = clamp((int) Math.round((p & 0xFF) * wb * gain));
                out[idx] = 0xFF000000 | (rr << 16) | (gg << 8) | bb;
                gainSum += gain; gainCnt++;
            }
        }
        lastBrightness = gainCnt == 0 ? 1.0 : gainSum / gainCnt;
        return out;
    }

    /** إزالة التنقيط: مكوّنات صغيرة معزولة في المناطق الفاتحة بتتشال، والنص الرفيع ما يتلمسش. */
    static int[] despeckle(int[] argb, int w, int h) {
        int n = w * h;
        int[] lum = new int[n];
        for (int i = 0; i < n; i++) {
            int p = argb[i];
            lum[i] = (299 * ((p >> 16) & 0xFF) + 587 * ((p >> 8) & 0xFF) + 114 * (p & 0xFF)) / 1000;
        }
        int paper = percentile(lum, 85);
        if (paper < 120) return argb;             // صفحة غامقة: مفيش تنقيط فاتح يتشال
        int thr = (int) (paper * 0.78);
        boolean[] ink = new boolean[n];
        for (int i = 0; i < n; i++) ink[i] = lum[i] < thr;
        // المكوّنات المتصلة على نسخة مصغّرة عشان السرعة
        int maxSide = Math.max(w, h);
        int sc = maxSide > 900 ? 2 : 1;
        int sw = Math.max(1, w / sc), sh = Math.max(1, h / sc);
        boolean[] sm = new boolean[sw * sh];
        for (int y = 0; y < sh; y++) {
            for (int x = 0; x < sw; x++) {
                boolean any = false;
                for (int dy = 0; dy < sc && !any; dy++)
                    for (int dx = 0; dx < sc && !any; dx++) {
                        int yy = y * sc + dy, xx = x * sc + dx;
                        if (yy < h && xx < w && ink[yy * w + xx]) any = true;
                    }
                sm[y * sw + x] = any;
            }
        }
        boolean[] drop = new boolean[sw * sh];
        boolean[] seen = new boolean[sw * sh];
        int[] stack = new int[sw * sh];
        for (int start = 0; start < sm.length; start++) {
            if (!sm[start] || seen[start]) continue;
            int top = 0, size = 0, minX = sw, maxX = -1, minY = sh, maxY = -1;
            stack[top++] = start;
            seen[start] = true;
            while (top > 0) {
                int q = stack[--top];
                int x = q % sw, y = q / sw;
                size++;
                if (x < minX) minX = x;
                if (x > maxX) maxX = x;
                if (y < minY) minY = y;
                if (y > maxY) maxY = y;
                if (x > 0 && sm[q - 1] && !seen[q - 1]) { seen[q - 1] = true; stack[top++] = q - 1; }
                if (x < sw - 1 && sm[q + 1] && !seen[q + 1]) { seen[q + 1] = true; stack[top++] = q + 1; }
                if (y > 0 && sm[q - sw] && !seen[q - sw]) { seen[q - sw] = true; stack[top++] = q - sw; }
                if (y < sh - 1 && sm[q + sw] && !seen[q + sw]) { seen[q + sw] = true; stack[top++] = q + sw; }
            }
            // نقطة معزولة: صغيرة جدًا وفيها أبعاد صغيرة (مش خط رفيع طويل)
            if (size <= 6 && (maxX - minX) <= 3 && (maxY - minY) <= 3) {
                for (int y = minY; y <= maxY; y++)
                    for (int x = minX; x <= maxX; x++)
                        if (sm[y * sw + x]) drop[y * sw + x] = true;
            }
        }
        int removed = 0;
        int[] out = argb.clone();
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int sx = Math.min(sw - 1, x / sc), sy = Math.min(sh - 1, y / sc);
                if (!drop[sy * sw + sx]) continue;
                int i = y * w + x;
                // نمسح بس لو البكسل نفسه غامق (منطقة فاتحة حواليها) — بنحط لون الورق المحلي مش أبيض صريح
                if (lum[i] >= thr) continue;
                int acc = 0, cnt2 = 0;
                for (int dy = -2; dy <= 2; dy++) {
                    int yy = y + dy;
                    if (yy < 0 || yy >= h) continue;
                    for (int dx = -2; dx <= 2; dx++) {
                        int xx = x + dx;
                        if (xx < 0 || xx >= w) continue;
                        int j = yy * w + xx;
                        if (lum[j] >= thr) { acc += lum[j]; cnt2++; }
                    }
                }
                if (cnt2 == 0) continue;
                int fill = acc / cnt2;
                int l2 = Math.max(1, lum[i]);
                int p2c = out[i];
                int rr = clamp((int) ((long) ((p2c >> 16) & 0xFF) * fill / l2));
                int gg = clamp((int) ((long) ((p2c >> 8) & 0xFF) * fill / l2));
                int bb = clamp((int) ((long) (p2c & 0xFF) * fill / l2));
                out[i] = 0xFF000000 | (rr << 16) | (gg << 8) | bb;
                removed++;
            }
        }
        // 2) تنعيم المناطق الفاتحة بوسط 5×5: بيرفع البقع الرمادية للون الورق المحلي
        //    وما بيلمسش أي حاجة فيها تباين (نص/خطوط/حدود)
        int half = 2;
        int[] out2 = out.clone();
        int lifted = 0;
        int[] win = new int[(2 * half + 1) * (2 * half + 1)];
        int paperLow = (int) (paper * 0.80);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int i = y * w + x;
                if (lum[i] < paperLow) continue;
                int mn = 255, mx = 0, k = 0;
                for (int dy = -half; dy <= half; dy++) {
                    int yy = y + dy;
                    if (yy < 0) yy = 0; else if (yy >= h) yy = h - 1;
                    for (int dx = -half; dx <= half; dx++) {
                        int xx = x + dx;
                        if (xx < 0) xx = 0; else if (xx >= w) xx = w - 1;
                        int v = lum[yy * w + xx];
                        win[k++] = v;
                        if (v < mn) mn = v;
                        if (v > mx) mx = v;
                    }
                }
                if (mx - mn > 60) continue;      // فيه حبر أو حد قريب → ما نلمسش
                java.util.Arrays.sort(win, 0, k);
                int med = win[k / 2];
                if (med <= lum[i] + 6) continue;
                int p = out[i];
                int l = Math.max(1, lum[i]);
                int rr = clamp((int) ((long) ((p >> 16) & 0xFF) * med / l));
                int gg = clamp((int) ((long) ((p >> 8) & 0xFF) * med / l));
                int bb = clamp((int) ((long) (p & 0xFF) * med / l));
                out2[i] = 0xFF000000 | (rr << 16) | (gg << 8) | bb;
                lifted++;
            }
        }
        lastDespeckle = removed + lifted;
        return out2;
    }

    /**
     * تنعيم مناطق الورق بس: وسط 3×3 للبكسل اللي جواره كله فاتح ومنخفض التباين.
     * بيقلل ضجيج/تنقيط الخلفية من غير ما يلمس النص أو الخطوط الرفيعة.
     */
    static int[] smoothPaper(int[] argb, int w, int h) {
        return smoothPaper(argb, w, h, 1);
    }

    /** @param half نصف قطر النافذة: 1 = 3×3 · 2 = 5×5 */
    static int[] smoothPaper(int[] argb, int w, int h, int half) {
        int n = w * h;
        int[] lum = new int[n];
        for (int i = 0; i < n; i++) {
            int p = argb[i];
            lum[i] = (299 * ((p >> 16) & 0xFF) + 587 * ((p >> 8) & 0xFF) + 114 * (p & 0xFF)) / 1000;
        }
        int paper = percentile(lum, 85);
        int low = (int) (paper * 0.82);
        int[] out = argb.clone();
        int side = 2 * half + 1;
        int[] win = new int[side * side];
        int changed = 0;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int i = y * w + x;
                if (lum[i] < low) continue;
                int mn = 255, mx = 0, k = 0;
                for (int dy = -half; dy <= half; dy++) {
                    int yy = y + dy;
                    if (yy < 0) yy = 0; else if (yy >= h) yy = h - 1;
                    for (int dx = -half; dx <= half; dx++) {
                        int xx = x + dx;
                        if (xx < 0) xx = 0; else if (xx >= w) xx = w - 1;
                        int v = lum[yy * w + xx];
                        win[k++] = v;
                        if (v < mn) mn = v;
                        if (v > mx) mx = v;
                    }
                }
                if (mx - mn > 40) continue;      // فيه حبر قريب → ما نلمسش
                java.util.Arrays.sort(win, 0, k);
                int med = win[k / 2];
                if (med <= lum[i]) continue;
                int p = argb[i];
                int l = Math.max(1, lum[i]);
                int rr = clamp((int) ((long) ((p >> 16) & 0xFF) * med / l));
                int gg = clamp((int) ((long) ((p >> 8) & 0xFF) * med / l));
                int bb = clamp((int) ((long) (p & 0xFF) * med / l));
                out[i] = 0xFF000000 | (rr << 16) | (gg << 8) | bb;
                changed++;
            }
        }
        lastSmooth = changed;
        return out;
    }

    static int lastSmooth = 0;

    /**
     * إزالة ظل/كرمشة الورق — خيار منفصل، بيشتغل بس لما المستخدم يشغّله.
     * تقدير إضاءة الخلفية على شبكة خشنة من البكسلات المحايدة بس، واستواء السطوع عليها
     * بمعامل محدود: سطوع بس — مفيش عتبة، مفيش أبيض/أسود، والألوان ما تتلمسش.
     */
    static int[] crease(int[] argb, int w, int h) {
        return flattenIllumination(argb, w, h);
    }

    static int[] flattenIllumination(int[] argb, int w, int h) {
        int n = w * h;
        int[] lum = new int[n];
        boolean[] color = new boolean[n];
        for (int i = 0; i < n; i++) {
            int p = argb[i];
            int r = (p >> 16) & 0xFF, g = (p >> 8) & 0xFF, b = p & 0xFF;
            lum[i] = (299 * r + 587 * g + 114 * b) / 1000;
            int mx = Math.max(r, Math.max(g, b)), mn = Math.min(r, Math.min(g, b));
            color[i] = mx > 0 && (mx - mn) * 255 / mx >= SAT_T;
        }
        int paper = percentileMasked(lum, color, 80);
        int cell = Math.max(8, Math.max(w, h) / 64);
        int gw = (w + cell - 1) / cell, gh = (h + cell - 1) / cell;
        int[] grid = new int[gw * gh];
        for (int gy = 0; gy < gh; gy++) {
            int y0 = gy * cell, y1 = Math.min(h, y0 + cell);
            for (int gx = 0; gx < gw; gx++) {
                int x0 = gx * cell, x1 = Math.min(w, x0 + cell);
                long sum = 0; int cnt = 0;
                for (int y = y0; y < y1; y++) {
                    int row = y * w;
                    for (int x = x0; x < x1; x++) {
                        int i = row + x;
                        if (!color[i]) { sum += lum[i]; cnt++; }
                    }
                }
                grid[gy * gw + gx] = cnt == 0 ? paper : (int) (sum / cnt);
            }
        }
        int[] sm = new int[gw * gh];
        for (int gy = 0; gy < gh; gy++) {
            for (int gx = 0; gx < gw; gx++) {
                long sum = 0; int cnt = 0;
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dx = -1; dx <= 1; dx++) {
                        int yy = gy + dy, xx = gx + dx;
                        if (yy < 0 || yy >= gh || xx < 0 || xx >= gw) continue;
                        sum += grid[yy * gw + xx]; cnt++;
                    }
                }
                sm[gy * gw + gx] = (int) (sum / Math.max(1, cnt));
            }
        }
        int p10 = percentile(sm, 10), p90 = percentile(sm, 90);
        double variation = p90 <= 0 ? 0 : (p90 - p10) / (double) p90;
        lastShadowVar = variation;
        lastShadowGain = 1.0;
        lastShadowApplied = false;
        if (variation < 0.04) return argb;          // إضاءة متساوية → مفيش أي تدخل
        int target = percentile(sm, 70);
        if (target < 60) target = p90;
        int[] out = new int[n];
        double gainSum = 0;
        long gainCnt = 0;
        for (int y = 0; y < h; y++) {
            double fy = (y + 0.5) / cell - 0.5;
            int y0 = (int) Math.floor(fy);
            double ty = fy - y0;
            int ya = Math.min(gh - 1, Math.max(0, y0));
            int yb = Math.min(gh - 1, Math.max(0, y0 + 1));
            int row = y * w;
            for (int x = 0; x < w; x++) {
                int i = row + x;
                int p = argb[i];
                if (color[i]) { out[i] = p; continue; }
                double fx = (x + 0.5) / cell - 0.5;
                int x0 = (int) Math.floor(fx);
                double tx = fx - x0;
                int xa = Math.min(gw - 1, Math.max(0, x0));
                int xb = Math.min(gw - 1, Math.max(0, x0 + 1));
                double b = (sm[ya * gw + xa] * (1 - tx) + sm[ya * gw + xb] * tx) * (1 - ty)
                         + (sm[yb * gw + xa] * (1 - tx) + sm[yb * gw + xb] * tx) * ty;
                double gain = target / Math.max(40.0, b);
                if (gain > 1.60) gain = 1.60;
                if (gain < 0.62) gain = 0.62;
                // مزج 85% — يروح الظل وما يعملش هالة حوالين الحبر
                gain = 1.0 + (gain - 1.0) * 0.85;
                int rr = clamp((int) Math.round(((p >> 16) & 0xFF) * gain));
                int gg = clamp((int) Math.round(((p >> 8) & 0xFF) * gain));
                int bb = clamp((int) Math.round((p & 0xFF) * gain));
                out[i] = 0xFF000000 | (rr << 16) | (gg << 8) | bb;
                gainSum += gain;
                gainCnt++;
            }
        }
        lastShadowGain = gainCnt == 0 ? 1.0 : gainSum / gainCnt;
        lastShadowApplied = true;
        return out;
    }

    static double lastShadowGain = 1.0;
    static double lastShadowVar = 0;
    static boolean lastShadowApplied = false;

    /**
     * الوضع الافتراضي «كاميرا»: الصفحة زي ما التقطتها الكاميرا (قص + منظور + استقامة بس)،
     * وتفتيح خفيف شرطي بس لو ورقها غامق (مئين الورق < 200) — وبأقل قدر يوصّله ~210.
     * مفيش تبييض ولا despeckle ولا unsharp، والألوان ما تتلمسش.
     */
    /** زيادة سطوع صغيرة في الوضع الافتراضي (طلب محمود 12:53) — +4.5% كحد أقصى. */
    static final double BRIGHT_BOOST = 1.045;

    static int[] cameraLook(int[] argb, int w, int h) {
        int n = w * h;
        int[] lum = new int[n];
        boolean[] color = new boolean[n];
        for (int i = 0; i < n; i++) {
            int p = argb[i];
            int r = (p >> 16) & 0xFF, g = (p >> 8) & 0xFF, b = p & 0xFF;
            lum[i] = (299 * r + 587 * g + 114 * b) / 1000;
            int mx = Math.max(r, Math.max(g, b)), mn = Math.min(r, Math.min(g, b));
            color[i] = mx > 0 && (mx - mn) * 255 / mx >= SAT_T;
        }
        int paper = percentileMasked(lum, color, 85);
        lastBrightness = 1.0;
        lastMode = "camera";
        if (paper >= 200) return argb;            // فاتحة كفاية — مفيش تفتيح زيادة
        double gain = Math.min(1.6, 230.0 / Math.max(30, paper)) * BRIGHT_BOOST;
        if (gain <= 1.02) return argb;
        // موازنة بياض خفيفة جدًا (ما تلمسش الألوان): من الورق نفسه
        double sr = 0, sg = 0, sb = 0;
        long cnt = 0;
        for (int i = 0; i < n; i++) {
            if (color[i] || lum[i] < paper * 0.9) continue;
            int p = argb[i];
            sr += (p >> 16) & 0xFF; sg += (p >> 8) & 0xFF; sb += p & 0xFF;
            cnt++;
        }
        double wr = 1, wg = 1, wb = 1;
        if (cnt > 300) {
            double mr = sr / cnt, mg = sg / cnt, mb = sb / cnt;
            double ma = (mr + mg + mb) / 3.0;
            wr = clampD(ma / Math.max(1, mr), 0.96, 1.06);
            wg = clampD(ma / Math.max(1, mg), 0.96, 1.06);
            wb = clampD(ma / Math.max(1, mb), 0.96, 1.06);
        }
        int[] out = new int[n];
        for (int i = 0; i < n; i++) {
            int p = argb[i];
            if (color[i]) { out[i] = p; continue; }
            int rr = clamp((int) Math.round(((p >> 16) & 0xFF) * gain * wr));
            int gg = clamp((int) Math.round(((p >> 8) & 0xFF) * gain * wg));
            int bb = clamp((int) Math.round((p & 0xFF) * gain * wb));
            out[i] = 0xFF000000 | (rr << 16) | (gg << 8) | bb;
        }
        lastBrightness = gain;
        return out;
    }

    static String lastMode = "camera";

    /**
     * يظبط مستوى ورق الصفحة على هدف معيّن (205–215) بمعامل واحد على المحايد بس —
     * الألوان ما تتغيّرش (البكسلات الملوّنة بتتنقل زي ما هي).
     */
    static int[] toneToTarget(int[] argb, int w, int h, int paperTarget) {
        int n = w * h;
        int[] lum = new int[n];
        boolean[] color = new boolean[n];
        for (int i = 0; i < n; i++) {
            int p = argb[i];
            int r = (p >> 16) & 0xFF, g = (p >> 8) & 0xFF, b = p & 0xFF;
            lum[i] = (299 * r + 587 * g + 114 * b) / 1000;
            int mx = Math.max(r, Math.max(g, b)), mn = Math.min(r, Math.min(g, b));
            color[i] = mx > 0 && (mx - mn) * 255 / mx >= SAT_T;
        }
        int paper = percentileMasked(lum, color, 90);
        if (paper < 40) return argb;
        double gain = paperTarget / (double) paper;
        if (gain > 1.35) gain = 1.35;
        if (gain < 0.55) gain = 0.55;
        lastBrightness = gain;
        if (Math.abs(gain - 1.0) < 0.01) return argb;
        int[] out = new int[n];
        for (int i = 0; i < n; i++) {
            int p = argb[i];
            if (color[i]) { out[i] = p; continue; }
            int rr = clamp((int) Math.round(((p >> 16) & 0xFF) * gain));
            int gg = clamp((int) Math.round(((p >> 8) & 0xFF) * gain));
            int bb = clamp((int) Math.round((p & 0xFF) * gain));
            out[i] = 0xFF000000 | (rr << 16) | (gg << 8) | bb;
        }
        return out;
    }

    /**
     * حواف غامقة باقية بعد القص (خلفية/ظل): بيرجّع حدود القص {l,t,r,b} بكسور 0..1.
     * الشرط: صف/عمود طرفي أغمق من 55% من مستوى ورق الصفحة، بحد أقصى 12% من كل ناحية.
     */
    static float[] residualTrim(int[] argb, int w, int h) {
        int[] lum = new int[w * h];
        for (int i = 0; i < lum.length; i++) {
            int p = argb[i];
            lum[i] = (299 * ((p >> 16) & 0xFF) + 587 * ((p >> 8) & 0xFF) + 114 * (p & 0xFF)) / 1000;
        }
        int paper = percentile(lum, 80);
        if (paper < 60) return new float[]{0, 0, 1, 1};
        int thr = (int) (paper * 0.55);
        int maxX = Math.max(1, (int) (w * 0.12)), maxY = Math.max(1, (int) (h * 0.12));
        int top = 0, bottom = h - 1, left = 0, right = w - 1;
        while (top < maxY && rowMean(lum, w, h, top, true) < thr) top++;
        while (bottom > h - 1 - maxY && rowMean(lum, w, h, bottom, true) < thr) bottom--;
        while (left < maxX && rowMean(lum, w, h, left, false) < thr) left++;
        while (right > w - 1 - maxX && rowMean(lum, w, h, right, false) < thr) right--;
        if (bottom - top < h * 0.5 || right - left < w * 0.5) return new float[]{0, 0, 1, 1};
        return new float[]{left / (float) w, top / (float) h,
                (right + 1) / (float) w, (bottom + 1) / (float) h};
    }

    /**
     * تشذيب شرايط الحواف المتبقية بعد القص/الـwarp: بيقارن شريط 1% طرفي بالشريط اللي جواه
     * (3–6%)، ولو الفرق كبير (خلفية أو هامش أبيض مختلف) بيقص لحد 8% من كل ناحية.
     * بيرجّع الحدود بكسور {l,t,r,b} — والمحتوى نفسه ما بيتقصش.
     */
    static float[] trimBands(int[] argb, int w, int h) {
        int[] lum = new int[w * h];
        for (int i = 0; i < lum.length; i++) {
            int p = argb[i];
            lum[i] = (299 * ((p >> 16) & 0xFF) + 587 * ((p >> 8) & 0xFF) + 114 * (p & 0xFF)) / 1000;
        }
        // حذر: بنقص شريط فاضي/أبيض بس، وبسقف 3% لكل ناحية — ممنوع نأكل جزء من الورقة نفسها
        int maxX = Math.max(2, (int) (w * 0.03)), maxY = Math.max(2, (int) (h * 0.03));
        int bandY = Math.max(2, (int) (h * 0.010)), bandX = Math.max(2, (int) (w * 0.010));
        int top = 0, bottom = h - 1, left = 0, right = w - 1;
        // فوق
        while (top < maxY) {
            double out = stripMean(lum, w, h, top, bandY, true, true);
            double in = stripMean(lum, w, h, top + bandY * 3, bandY, true, true);
            if (out < 220 || out < in) break;      // الشريط مش أبيض/فاضي → بنوقف
            if (Math.abs(out - in) <= 14) break;
            top += bandY;
        }
        while (bottom > h - 1 - maxY) {
            double out = stripMean(lum, w, h, bottom - bandY + 1, bandY, true, false);
            double in = stripMean(lum, w, h, bottom - bandY * 3, bandY, true, false);
            if (out < 220 || out < in) break;
            if (Math.abs(out - in) <= 14) break;
            bottom -= bandY;
        }
        while (left < maxX) {
            double out = stripMean(lum, w, h, left, bandX, false, true);
            double in = stripMean(lum, w, h, left + bandX * 3, bandX, false, true);
            if (out < 220 || out < in) break;
            if (Math.abs(out - in) <= 14) break;
            left += bandX;
        }
        while (right > w - 1 - maxX) {
            double out = stripMean(lum, w, h, right - bandX + 1, bandX, false, false);
            double in = stripMean(lum, w, h, right - bandX * 3, bandX, false, false);
            if (out < 220 || out < in) break;
            if (Math.abs(out - in) <= 14) break;
            right -= bandX;
        }
        if (bottom - top < h * 0.7 || right - left < w * 0.7) return new float[]{0, 0, 1, 1};
        return new float[]{left / (float) w, top / (float) h, (right + 1) / (float) w, (bottom + 1) / (float) h};
    }

    private static double stripMean(int[] lum, int w, int h, int from, int count, boolean row, boolean unused) {
        long sum = 0;
        long n = 0;
        if (row) {
            for (int y = Math.max(0, from); y < Math.min(h, from + count); y++) {
                for (int x = 0; x < w; x++) { sum += lum[y * w + x]; n++; }
            }
        } else {
            for (int x = Math.max(0, from); x < Math.min(w, from + count); x++) {
                for (int y = 0; y < h; y++) { sum += lum[y * w + x]; n++; }
            }
        }
        return n == 0 ? 0 : (double) sum / n;
    }

    private static double rowMean(int[] lum, int w, int h, int pos, boolean row) {
        long sum = 0;
        int n = row ? w : h;
        for (int i = 0; i < n; i++) sum += row ? lum[pos * w + i] : lum[i * w + pos];
        return n == 0 ? 0 : (double) sum / n;
    }

    static double lastBrightness = 1.0;
    static int lastDespeckle = 0;

    private static double clampD(double v, double lo, double hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    /** مئين على البكسلات المحايدة بس. */
    private static int percentileMasked(int[] v, boolean[] color, int pct) {
        int[] hist = new int[256];
        int total = 0;
        for (int i = 0; i < v.length; i++) {
            if (color[i]) continue;
            int val = v[i] > 255 ? 255 : (v[i] < 0 ? 0 : v[i]);
            hist[val]++;
            total++;
        }
        if (total == 0) return pct >= 50 ? 255 : 35;
        int target = total * pct / 100, acc = 0;
        for (int i = 0; i < 256; i++) { acc += hist[i]; if (acc >= target) return i; }
        return 255;
    }

    /** تسطيح إضاءة على مربعات 8×8 — مستوى الورق من البكسلات المحايدة بس. */
    private static int[] flattenMasked(int[] v, boolean[] color, int w, int h, boolean gentle) {
        int tx = 8, ty = 8;
        double[] avg = new double[tx * ty];
        int[] cnt = new int[tx * ty];
        for (int y = 0; y < h; y++) {
            int tyi = Math.min(ty - 1, y * ty / h);
            for (int x = 0; x < w; x++) {
                int idx = y * w + x;
                if (color[idx]) continue;
                int txi = Math.min(tx - 1, x * tx / w);
                int t = tyi * tx + txi;
                avg[t] += v[idx];
                cnt[t]++;
            }
        }
        double maxAvg = 1;
        for (int i = 0; i < tx * ty; i++) {
            avg[i] = cnt[i] == 0 ? 0 : avg[i] / cnt[i];
            if (avg[i] > maxAvg) maxAvg = avg[i];
        }
        double cap = gentle ? 1.15 : 2.4;
        double[] gain = new double[tx * ty];
        for (int i = 0; i < tx * ty; i++) {
            if (cnt[i] == 0) { gain[i] = 1.0; continue; }
            double g = maxAvg / Math.max(40, avg[i]);
            gain[i] = g > cap ? cap : g;
        }
        int[] out = new int[v.length];
        for (int y = 0; y < h; y++) {
            double fy = (y + 0.5) * ty / h - 0.5;
            int y0 = (int) Math.floor(fy), y1 = Math.min(ty - 1, y0 + 1);
            double wy = fy - y0; if (y0 < 0) { y0 = 0; wy = 0; }
            for (int x = 0; x < w; x++) {
                int idx = y * w + x;
                double fx = (x + 0.5) * tx / w - 0.5;
                int x0 = (int) Math.floor(fx), x1 = Math.min(tx - 1, x0 + 1);
                double wx = fx - x0; if (x0 < 0) { x0 = 0; wx = 0; }
                double g00 = gain[y0 * tx + x0], g01 = gain[y0 * tx + x1];
                double g10 = gain[y1 * tx + x0], g11 = gain[y1 * tx + x1];
                double g = (g00 * (1 - wx) + g01 * wx) * (1 - wy) + (g10 * (1 - wx) + g11 * wx) * wy;
                int val = (int) (v[idx] * g);
                out[idx] = val > 255 ? 255 : val;
            }
        }
        return out;
    }

    /** unsharp على السطوع للمحايد بس (البكسلات الملوّنة بتفضل زي ما هي). */
    private static int[] unsharpMasked(int[] argb, boolean[] color, int w, int h, double amount) {
        int n = w * h;
        int[] lum = new int[n];
        for (int i = 0; i < n; i++) {
            int p = argb[i];
            lum[i] = (299 * ((p >> 16) & 0xFF) + 587 * ((p >> 8) & 0xFF) + 114 * (p & 0xFF)) / 1000;
        }
        int[] out = new int[n];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int i = y * w + x;
                if (color[i]) { out[i] = argb[i]; continue; }
                int sum = 0, c = 0;
                for (int dy = -1; dy <= 1; dy++) {
                    int yy = y + dy; if (yy < 0 || yy >= h) continue;
                    for (int dx = -1; dx <= 1; dx++) {
                        int xx = x + dx; if (xx < 0 || xx >= w) continue;
                        int j = yy * w + xx;
                        if (color[j]) continue;
                        sum += lum[j]; c++;
                    }
                }
                int blur = c == 0 ? lum[i] : sum / c;
                int v = (int) Math.round(lum[i] + amount * (lum[i] - blur));
                if (v < 0) v = 0; if (v > 255) v = 255;
                int p = argb[i];
                int rr = (p >> 16) & 0xFF, gg = (p >> 8) & 0xFF, bb = p & 0xFF;
                int l = Math.max(1, lum[i]);
                rr = clamp((int) ((long) rr * v / l));
                gg = clamp((int) ((long) gg * v / l));
                bb = clamp((int) ((long) bb * v / l));
                out[i] = 0xFF000000 | (rr << 16) | (gg << 8) | bb;
            }
        }
        return out;
    }

    /** تسطيح الإضاءة المتبقية: مستوى ورق كل مربع → 255 بتداخل ثنائي الخطية. */
    private static int[] flatten(int[] v, int w, int h) {
        int tx = 8, ty = 8;
        int[] level = new int[tx * ty];
        int[] cnt = new int[tx * ty];
        for (int y = 0; y < h; y++) {
            int tyi = Math.min(ty - 1, y * ty / h);
            for (int x = 0; x < w; x++) {
                int txi = Math.min(tx - 1, x * tx / w);
                int idx = tyi * tx + txi;
                // أعلى 30% من كل مربع = مستوى الورق فيه
                int val = v[y * w + x];
                if (val > level[idx] || cnt[idx] == 0) { /* تجميع تقريبي */ }
                level[idx] += val;
                cnt[idx]++;
            }
        }
        // متوسط كل مربع، وبعدين ناخد أعلى متوسط كمرجع (ده مستوى الورق)
        double[] avg = new double[tx * ty];
        double maxAvg = 1;
        for (int i = 0; i < tx * ty; i++) {
            avg[i] = cnt[i] == 0 ? 1 : (double) level[i] / cnt[i];
            if (avg[i] > maxAvg) maxAvg = avg[i];
        }
        // خريطة تصحيح لكل مربع: بنرفع المربعات الغامقة لمستوى أفتح مربع (بحد أقصى 1.6×)
        double[] gain = new double[tx * ty];
        for (int i = 0; i < tx * ty; i++) {
            double g = maxAvg / Math.max(40, avg[i]);
            gain[i] = g > 2.4 ? 2.4 : g;
        }
        int[] out = new int[v.length];
        for (int y = 0; y < h; y++) {
            double fy = (y + 0.5) * ty / h - 0.5;
            int y0 = (int) Math.floor(fy), y1 = Math.min(ty - 1, y0 + 1);
            double wy = fy - y0; if (y0 < 0) { y0 = 0; wy = 0; }
            for (int x = 0; x < w; x++) {
                double fx = (x + 0.5) * tx / w - 0.5;
                int x0 = (int) Math.floor(fx), x1 = Math.min(tx - 1, x0 + 1);
                double wx = fx - x0; if (x0 < 0) { x0 = 0; wx = 0; }
                double g00 = gain[y0 * tx + x0], g01 = gain[y0 * tx + x1];
                double g10 = gain[y1 * tx + x0], g11 = gain[y1 * tx + x1];
                double g = (g00 * (1 - wx) + g01 * wx) * (1 - wy) + (g10 * (1 - wx) + g11 * wx) * wy;
                int val = (int) (v[y * w + x] * g);
                out[y * w + x] = val > 255 ? 255 : val;
            }
        }
        return out;
    }

    /** مستوى ورق كل مربع 8×8 (مئين 85) مع تداخل ثنائي الخطية → مستوى لكل بكسل. */
    private static int[] tilePaper(int[] argb, int w, int h) {
        int[] v = new int[argb.length];
        for (int i = 0; i < argb.length; i++) {
            int p = argb[i];
            v[i] = (299 * ((p >> 16) & 0xFF) + 587 * ((p >> 8) & 0xFF) + 114 * (p & 0xFF)) / 1000;
        }
        int tx = 8, ty = 8;
        double[] lvl = new double[tx * ty];
        for (int ty2 = 0; ty2 < ty; ty2++) {
            for (int tx2 = 0; tx2 < tx; tx2++) {
                int[] hist = new int[256];
                int n = 0;
                for (int y = ty2 * h / ty; y < (ty2 + 1) * h / ty; y++) {
                    for (int x = tx2 * w / tx; x < (tx2 + 1) * w / tx; x++) {
                        int val = v[y * w + x];
                        hist[val > 255 ? 255 : val]++; n++;
                    }
                }
                int t = (int) (n * 0.85), acc = 0, val = 255;
                for (int i = 0; i < 256; i++) { acc += hist[i]; if (acc >= t) { val = i; break; } }
                lvl[ty2 * tx + tx2] = val;
            }
        }
        int[] out = new int[w * h];
        for (int y = 0; y < h; y++) {
            double fy = (y + 0.5) * ty / h - 0.5;
            int y0 = (int) Math.floor(fy), y1 = Math.min(ty - 1, y0 + 1);
            double wy = fy - y0; if (y0 < 0) { y0 = 0; wy = 0; }
            for (int x = 0; x < w; x++) {
                double fx = (x + 0.5) * tx / w - 0.5;
                int x0 = (int) Math.floor(fx), x1 = Math.min(tx - 1, x0 + 1);
                double wx = fx - x0; if (x0 < 0) { x0 = 0; wx = 0; }
                double a = lvl[y0 * tx + x0] * (1 - wx) + lvl[y0 * tx + x1] * wx;
                double b = lvl[y1 * tx + x0] * (1 - wx) + lvl[y1 * tx + x1] * wx;
                out[y * w + x] = (int) Math.round(a * (1 - wy) + b * wy);
            }
        }
        return out;
    }

    /** unsharp خفيف على السطوع (بيرجّع سُمك الخط بدون هالة). */
    private static int[] unsharp(int[] argb, int w, int h, double amount) {
        int n = w * h;
        int[] lum = new int[n];
        for (int i = 0; i < n; i++) {
            int p = argb[i];
            lum[i] = (299 * ((p >> 16) & 0xFF) + 587 * ((p >> 8) & 0xFF) + 114 * (p & 0xFF)) / 1000;
        }
        int[] out = new int[n];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int i = y * w + x;
                int sum = 0, cnt = 0;
                for (int dy = -1; dy <= 1; dy++) {
                    int yy = y + dy; if (yy < 0 || yy >= h) continue;
                    for (int dx = -1; dx <= 1; dx++) {
                        int xx = x + dx; if (xx < 0 || xx >= w) continue;
                        sum += lum[yy * w + xx]; cnt++;
                    }
                }
                int blur = sum / Math.max(1, cnt);
                int v = (int) Math.round(lum[i] + amount * (lum[i] - blur));
                if (v < 0) v = 0; if (v > 255) v = 255;
                int p = argb[i];
                int rr = (p >> 16) & 0xFF, gg = (p >> 8) & 0xFF, bb = p & 0xFF;
                int l = Math.max(1, lum[i]);
                rr = clamp((int) ((long) rr * v / l));
                gg = clamp((int) ((long) gg * v / l));
                bb = clamp((int) ((long) bb * v / l));
                out[i] = 0xFF000000 | (rr << 16) | (gg << 8) | bb;
            }
        }
        return out;
    }

    /** مئين السطوع من صورة ARGB. */
    private static int percentileLum(int[] argb, int pct) {
        int[] hist = new int[256];
        for (int p : argb) {
            int l = (299 * ((p >> 16) & 0xFF) + 587 * ((p >> 8) & 0xFF) + 114 * (p & 0xFF)) / 1000;
            hist[l > 255 ? 255 : l]++;
        }
        int target = argb.length * pct / 100, acc = 0;
        for (int v = 0; v < 256; v++) { acc += hist[v]; if (acc >= target) return v; }
        return 255;
    }

    private static int clamp(int v) { return v < 0 ? 0 : (v > 255 ? 255 : v); }

    private static int percentile(int[] a, int pct) {
        int[] hist = new int[256];
        for (int v : a) hist[v > 255 ? 255 : v]++;
        int target = a.length * pct / 100, acc = 0;
        for (int v = 0; v < 256; v++) {
            acc += hist[v];
            if (acc >= target) return v;
        }
        return 255;
    }
}
