package com.mahmoud.fastscanner;

/*
 * DocColor — document colour filters for Scanak.
 * Pure Java (java.util.Arrays only), works on int[] ARGB, no Android/OpenCV calls,
 * so it drops into the existing processing pipeline unchanged.
 *
 * Techniques used (all re-implemented here, no third-party code copied):
 *  - magicColor(): per-channel local background normalisation (integral image),
 *    the same idea as iceScan's Enhance.colorNormalize (MIT) but per channel,
 *    which also removes the colour cast instead of only the shadow.
 *  - autoLevels(): per-channel histogram levels + S-curve + vibrance, the maths of
 *    GPUImage's LevelsFilter / SaturationFilter (cats-oss/android-gpuimage, Apache-2.0).
 *  - clahe(): standard Zuiderveld CLAHE with bilinear tile blending, applied to
 *    luminance so hues are preserved.
 *  - applyLut(): trilinear interpolation over a 33^3 RGB LUT (baked presets).
 *  - unsharp(): luminance-only unsharp mask, keeps colours from fringing.
 */
public final class DocColor {

    private DocColor() {}

    // ---------------------------------------------------------------- magic colour
    /**
     * Per-channel local white balance: divides every pixel by the local paper
     * brightness of its own channel, so shadow and colour cast both go away.
     * @param strength 0..1 blend with the original (1 = full effect)
     */
    public static int[] magicColor(int[] p, int w, int h, float strength) {
        int radius = Math.max(32, Math.max(w, h) / 8);
        long[][] in = integrals(p, w, h);
        float target = 238f;
        int[] o = new int[p.length];
        for (int y = 0; y < h; y++) {
            int y0 = Math.max(0, y - radius), y1 = Math.min(h, y + radius + 1);
            for (int x = 0; x < w; x++) {
                int x0 = Math.max(0, x - radius), x1 = Math.min(w, x + radius + 1);
                int c = p[y * w + x];
                int r = (c >> 16) & 255, g = (c >> 8) & 255, b = c & 255;
                float br = (float) boxMean(in[0], w, x0, y0, x1, y1);
                float bg = (float) boxMean(in[1], w, x0, y0, x1, y1);
                float bb = (float) boxMean(in[2], w, x0, y0, x1, y1);
                if (br < 10f) br = 10f;
                if (bg < 10f) bg = 10f;
                if (bb < 10f) bb = 10f;
                float kr = Math.min(2.8f, target / br);
                float kg = Math.min(2.8f, target / bg);
                float kb = Math.min(2.8f, target / bb);
                int nr = clamp255(Math.round(r * (1 + (kr - 1) * strength)));
                int ng = clamp255(Math.round(g * (1 + (kg - 1) * strength)));
                int nb = clamp255(Math.round(b * (1 + (kb - 1) * strength)));
                o[y * w + x] = 0xff000000 | (nr << 16) | (ng << 8) | nb;
            }
        }
        return o;
    }

    /**
     * تشبع اللون: بندوّر كل قناة حوالين سطوعها. 1.0 = زي ما هو، أكبر = ألوان أقوى،
     * أصغر = أقرب للرمادي.
     */
    public static int[] saturate(int[] p, int w, int h, float s) {
        if (p == null || s == 1f) return p;
        int[] o = new int[p.length];
        for (int i = 0; i < p.length; i++) {
            int c = p[i];
            int r = (c >> 16) & 255, g = (c >> 8) & 255, b = c & 255;
            int l = (r * 77 + g * 150 + b * 29) >> 8;
            int nr = clamp255(Math.round(l + (r - l) * s));
            int ng = clamp255(Math.round(l + (g - l) * s));
            int nb = clamp255(Math.round(l + (b - l) * s));
            o[i] = 0xff000000 | (nr << 16) | (ng << 8) | nb;
        }
        return o;
    }

    // ---------------------------------------------------------------- global WB + levels
    /** Per-channel percentile levels + gentle S-curve + vibrance, then unsharp. */
    public static int[] autoLevels(int[] p, int w, int h, float vibrance, float sharpen) {
        int n = p.length;
        int[] hr = new int[256], hg = new int[256], hb = new int[256];
        for (int i = 0; i < n; i++) {
            int c = p[i];
            hr[(c >> 16) & 255]++; hg[(c >> 8) & 255]++; hb[c & 255]++;
        }
        int[] lr = levelLut(hr, n, 0.30f), lg = levelLut(hg, n, 0.30f), lb = levelLut(hb, n, 0.30f);
        int[] o = new int[n];
        for (int i = 0; i < n; i++) {
            int c = p[i];
            float r = lr[(c >> 16) & 255], g = lg[(c >> 8) & 255], b = lb[c & 255];
            float lum = 0.2126f * r + 0.7152f * g + 0.0722f * b;
            float mx = Math.max(r, Math.max(g, b)), mn = Math.min(r, Math.min(g, b));
            float sat = mx <= 0 ? 0 : (mx - mn) / mx;
            float k = 1f + vibrance * (1f - sat) * (1f - sat);
            o[i] = 0xff000000
                    | (clamp255(Math.round(lum + (r - lum) * k)) << 16)
                    | (clamp255(Math.round(lum + (g - lum) * k)) << 8)
                    | clamp255(Math.round(lum + (b - lum) * k));
        }
        return sharpen > 0 ? unsharp(o, w, h, sharpen) : o;
    }

    static int[] levelLut(int[] hist, int n, float curve) {
        int lo = 0, hi = 255;
        long acc = 0;
        int cut = (int) (n * 0.004);
        for (int i = 0; i < 256; i++) { acc += hist[i]; if (acc >= cut) { lo = i; break; } }
        acc = 0;
        for (int i = 255; i >= 0; i--) { acc += hist[i]; if (acc >= cut) { hi = i; break; } }
        if (hi - lo < 24) hi = Math.min(255, lo + 24);
        int[] l = new int[256];
        for (int i = 0; i < 256; i++) {
            float v = (i - lo) / (float) (hi - lo);
            v = v < 0 ? 0 : (v > 1 ? 1 : v);
            l[i] = clamp255(Math.round((v + curve * v * (1 - v) * (2 * v - 1)) * 255));
        }
        return l;
    }

    // ---------------------------------------------------------------- CLAHE
    public static int[] clahe(int[] p, int w, int h, int tiles, float clip) {
        int[] g = gray(p);
        int tw = (w + tiles - 1) / tiles, th = (h + tiles - 1) / tiles;
        int[][] maps = new int[tiles * tiles][256];
        int[] hist = new int[256];
        int np = tw * th;
        int limit = Math.max(1, Math.round(clip * np / 256f));
        for (int ty = 0; ty < tiles; ty++)
            for (int tx = 0; tx < tiles; tx++) {
                java.util.Arrays.fill(hist, 0);
                int x0 = tx * tw, x1 = Math.min(w, x0 + tw), y0 = ty * th, y1 = Math.min(h, y0 + th);
                for (int y = y0; y < y1; y++) for (int x = x0; x < x1; x++) hist[g[y * w + x]]++;
                int excess = 0;
                for (int i = 0; i < 256; i++) if (hist[i] > limit) { excess += hist[i] - limit; hist[i] = limit; }
                int add = excess / 256;
                int[] map = maps[ty * tiles + tx];
                int acc = 0;
                for (int i = 0; i < 256; i++) { hist[i] += add; acc += hist[i]; map[i] = clamp255(Math.round(acc * 255f / np)); }
            }
        int[] o = new int[p.length];
        for (int y = 0; y < h; y++) {
            float fy = (y + 0.5f) / th - 0.5f;
            int ty0 = Math.max(0, Math.min(tiles - 1, (int) Math.floor(fy)));
            int ty1 = Math.max(0, Math.min(tiles - 1, ty0 + 1));
            float wy = Math.max(0f, Math.min(1f, fy - (int) Math.floor(fy)));
            for (int x = 0; x < w; x++) {
                float fx = (x + 0.5f) / tw - 0.5f;
                int tx0 = Math.max(0, Math.min(tiles - 1, (int) Math.floor(fx)));
                int tx1 = Math.max(0, Math.min(tiles - 1, tx0 + 1));
                float wx = Math.max(0f, Math.min(1f, fx - (int) Math.floor(fx)));
                int v = g[y * w + x];
                float a = maps[ty0 * tiles + tx0][v], b = maps[ty0 * tiles + tx1][v];
                float c = maps[ty1 * tiles + tx0][v], d = maps[ty1 * tiles + tx1][v];
                float top = a + (b - a) * wx, bot = c + (d - c) * wx;
                float nv = top + (bot - top) * wy;
                int col = p[y * w + x];
                int r = (col >> 16) & 255, gg = (col >> 8) & 255, bb = col & 255;
                float ratio = v <= 2 ? 1f : nv / v;
                o[y * w + x] = 0xff000000
                        | (clamp255(Math.round(r * ratio)) << 16)
                        | (clamp255(Math.round(gg * ratio)) << 8)
                        | clamp255(Math.round(bb * ratio));
            }
        }
        return o;
    }

    // ---------------------------------------------------------------- 3D LUT
    /** lut = 3 arrays of size^3 (R,G,B), index ((r*S+g)*S+b). */
    public static int[] applyLut(int[] p, float[][] lut, int S) {
        int[] o = new int[p.length];
        for (int i = 0; i < p.length; i++) {
            int c = p[i];
            float r = ((c >> 16) & 255) * (S - 1) / 255f;
            float g = ((c >> 8) & 255) * (S - 1) / 255f;
            float b = (c & 255) * (S - 1) / 255f;
            int r0 = (int) r, g0 = (int) g, b0 = (int) b;
            int r1 = Math.min(S - 1, r0 + 1), g1 = Math.min(S - 1, g0 + 1), b1 = Math.min(S - 1, b0 + 1);
            float dr = r - r0, dg = g - g0, db = b - b0;
            int outR = 0, outG = 0, outB = 0;
            for (int ch = 0; ch < 3; ch++) {
                float[] a = lut[ch];
                float c000 = a[(r0 * S + g0) * S + b0], c100 = a[(r1 * S + g0) * S + b0];
                float c010 = a[(r0 * S + g1) * S + b0], c110 = a[(r1 * S + g1) * S + b0];
                float c001 = a[(r0 * S + g0) * S + b1], c101 = a[(r1 * S + g0) * S + b1];
                float c011 = a[(r0 * S + g1) * S + b1], c111 = a[(r1 * S + g1) * S + b1];
                float c00 = c000 + (c100 - c000) * dr, c10 = c010 + (c110 - c010) * dr;
                float c01 = c001 + (c101 - c001) * dr, c11 = c011 + (c111 - c011) * dr;
                float cc0 = c00 + (c10 - c00) * dg, cc1 = c01 + (c11 - c01) * dg;
                int v = clamp255(Math.round(cc0 + (cc1 - cc0) * db));
                if (ch == 0) outR = v; else if (ch == 1) outG = v; else outB = v;
            }
            o[i] = 0xff000000 | (outR << 16) | (outG << 8) | outB;
        }
        return o;
    }

    // ---------------------------------------------------------------- helpers
    public static int[] unsharp(int[] p, int w, int h, float amount) {
        int[] g = gray(p);
        int[] b = blur(g, w, h);
        int[] o = new int[p.length];
        for (int i = 0; i < p.length; i++) {
            int c = p[i];
            int add = Math.round((g[i] - b[i]) * amount);
            o[i] = 0xff000000
                    | (clamp255(((c >> 16) & 255) + add) << 16)
                    | (clamp255(((c >> 8) & 255) + add) << 8)
                    | clamp255((c & 255) + add);
        }
        return o;
    }

    static int[] gray(int[] p) {
        int[] g = new int[p.length];
        for (int i = 0; i < p.length; i++) {
            int c = p[i];
            g[i] = (((c >> 16) & 255) * 77 + ((c >> 8) & 255) * 150 + (c & 255) * 29) >> 8;
        }
        return g;
    }

    static int[] blur(int[] a, int w, int h) {
        int[] t = new int[a.length];
        for (int y = 0; y < h; y++) {
            int row = y * w;
            for (int x = 0; x < w; x++) {
                int l = a[row + (x > 0 ? x - 1 : 0)], c = a[row + x], r = a[row + (x < w - 1 ? x + 1 : w - 1)];
                t[row + x] = (l + 2 * c + r) >> 2;
            }
        }
        int[] o = new int[a.length];
        for (int y = 0; y < h; y++) {
            int up = (y > 0 ? y - 1 : 0) * w, dn = (y < h - 1 ? y + 1 : h - 1) * w, row = y * w;
            for (int x = 0; x < w; x++) o[row + x] = (t[up + x] + 2 * t[row + x] + t[dn + x]) >> 2;
        }
        return o;
    }

    static long[][] integrals(int[] p, int w, int h) {
        long[][] in = new long[3][(w + 1) * (h + 1)];
        for (int y = 0; y < h; y++) {
            long rr = 0, gg = 0, bb = 0;
            int row = y * w;
            for (int x = 0; x < w; x++) {
                int c = p[row + x];
                rr += (c >> 16) & 255; gg += (c >> 8) & 255; bb += c & 255;
                int i = (y + 1) * (w + 1) + (x + 1);
                in[0][i] = in[0][i - (w + 1)] + rr;
                in[1][i] = in[1][i - (w + 1)] + gg;
                in[2][i] = in[2][i - (w + 1)] + bb;
            }
        }
        return in;
    }

    static double boxMean(long[] in, int w, int x0, int y0, int x1, int y1) {
        long s = in[y1 * (w + 1) + x1] - in[y0 * (w + 1) + x1] - in[y1 * (w + 1) + x0] + in[y0 * (w + 1) + x0];
        return s / (double) ((x1 - x0) * (y1 - y0));
    }

    static int clamp255(int v) { return v < 0 ? 0 : (v > 255 ? 255 : v); }
}
