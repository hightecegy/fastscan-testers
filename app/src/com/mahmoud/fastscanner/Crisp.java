package com.mahmoud.fastscanner;

/**
 * فلتر «سكانر ناصع» — نفس منهجية DocuScan Pro بكودنا:
 * شبكة إضاءة 14×18 خلية (متوسط الشريحة 80–93% = لون الورق، رفض الخلايا الغامقة
 * برفعها لـ58% من الوسيط، تنعيم 3×3 مرتين) → قسمة الصورة على الخلفية →
 * نقطة الحبر = الشريحة 1.5% → أسود ≤0.46، أبيض 0.915، gamma 1.48، تشبّع 1.30 →
 * unsharp 5×5 (1-4-6-4-1) ببوابة ضوضاء 3.2.
 *
 * بيعمل على int[] ARGB وبيستخدم صفوف مؤقتة (مفيش تخصيص لكل بكسل).
 */
final class Crisp {

    private Crisp() {}

    private static final int COLS = 14;
    private static final int ROWS = 18;
    private static final float BLACK = 0.46f;
    private static final float WHITE = 0.915f;
    private static final float GAMMA = 1.48f;
    private static final float SAT = 1.30f;
    private static final float NOISE_GATE = 3.2f;

    /** يطبّق الفلتر في مكانه. */
    static void apply(int[] px, int w, int h) {
        if (px == null || w < 16 || h < 16) return;
        byte[] lum = new byte[w * h];
        for (int i = 0; i < px.length; i++) {
            int p = px[i];
            lum[i] = (byte) ((((p >> 16) & 0xFF) * 77 + ((p >> 8) & 0xFF) * 150 + (p & 0xFF) * 29) >> 8);
        }
        float[] bg = illumination(w, h, lum);
        float ink = percentile(lum, 0.015f);
        if (ink < 8f) ink = 8f;
        float range = Math.max(24f, 255f - ink);

        // LUT لمنحنى الحبر (بدل pow لكل بكسل)
        final int[] lut = new int[1024];
        for (int i = 0; i < 1024; i++) {
            float v = i / 1023f;
            float t = (v - BLACK) / Math.max(0.02f, (WHITE - BLACK));
            t = clamp01(t);
            t = (float) Math.pow(t, GAMMA);
            lut[i] = Math.round(255f * t);
        }
        // مقلوب الخلفية في جدول (بدل 3 قسمة لكل بكسل)
        final float[] invLut = new float[256];
        for (int b = 0; b < 256; b++) invLut[b] = 1f / Math.max(1, b);
        final float inkOver = ink;
        final float rangeF = range;
        // قسمة على الخلفية + منحنى الحبر
        for (int i = 0; i < px.length; i++) {
            int b = (int) bg[i];
            if (b < 1) b = 1;
            if (b > 255) b = 255;
            float inv = invLut[b];
            int p = px[i];
            int r = (p >> 16) & 0xFF, g = (p >> 8) & 0xFF, bl = p & 0xFF;
            float rr = r * inv, gg = g * inv, bb = bl * inv;
            // المدى من مستوى ورق الخلية نفسها (مش 255) — عشان الصور الغامقة/الفاتحة تتطبع صح
            float v = (0.299f * rr + 0.587f * gg + 0.114f * bb - inkOver * inv)
                    / Math.max(0.05f, (b - inkOver) * inv);
            v = clamp01(v);
            int outV = lut[(int) (v * 1023f)];
            // تشبّع حول الإضاءة الجديدة
            int nr = clamp255(Math.round(outV + (rr * 255f - v * 255f) * SAT));
            int ng = clamp255(Math.round(outV + (gg * 255f - v * 255f) * SAT));
            int nb = clamp255(Math.round(outV + (bb * 255f - v * 255f) * SAT));
            px[i] = 0xFF000000 | (nr << 16) | (ng << 8) | nb;
        }
        unsharp5(px, w, h);
    }

    /** خلفية الإضاءة على شبكة 14×18 (مقاسة من شريحة الورق 80–93%). */
    private static float[] illumination(int w, int h, byte[] lum) {
        float[] cells = new float[COLS * ROWS];
        float[] med = new float[COLS * ROWS];
        for (int cy = 0; cy < ROWS; cy++) {
            int y0 = cy * h / ROWS, y1 = Math.max(y0 + 1, (cy + 1) * h / ROWS);
            for (int cx = 0; cx < COLS; cx++) {
                int x0 = cx * w / COLS, x1 = Math.max(x0 + 1, (cx + 1) * w / COLS);
                int n = (x1 - x0) * (y1 - y0);
                if (n < 4) { cells[cy * COLS + cx] = 235f; med[cy * COLS + cx] = 235f; continue; }
                int[] hist = new int[256];
                for (int y = y0; y < y1; y++) {
                    int row = y * w;
                    for (int x = x0; x < x1; x++) hist[lum[row + x] & 0xFF]++;
                }
                // الشريحة 80–93%
                int lo = (int) (n * 0.80f), hi = (int) (n * 0.93f);
                int acc = 0, vLo = 0, vHi = 255;
                boolean gotLo = false;
                for (int v = 0; v < 256; v++) {
                    acc += hist[v];
                    if (!gotLo && acc >= lo) { vLo = v; gotLo = true; }
                    if (acc >= hi) { vHi = v; break; }
                }
                float mean = 0;
                int cnt = 0;
                for (int v = vLo; v <= vHi; v++) { mean += v * hist[v]; cnt += hist[v]; }
                cells[cy * COLS + cx] = cnt > 0 ? mean / cnt : 235f;
                med[cy * COLS + cx] = vLo;
            }
        }
        // رفض الخلايا الغامقة: أقل من 58% من الوسيط → ترفع للوسيط
        float[] sorted = cells.clone();
        java.util.Arrays.sort(sorted);
        float median = sorted[sorted.length / 2];
        for (int i = 0; i < cells.length; i++) {
            if (cells[i] < 0.58f * median) cells[i] = 0.58f * median;
            if (cells[i] < 8f) cells[i] = 8f;
        }
        // تنعيم 3×3 مرتين
        cells = smooth3(cells);
        cells = smooth3(cells);
        // ترقية خطية للصورة
        float[] out = new float[w * h];
        for (int y = 0; y < h; y++) {
            float gy = (y + 0.5f) * ROWS / h - 0.5f;
            int y0 = Math.max(0, (int) Math.floor(gy));
            int y1 = Math.min(ROWS - 1, y0 + 1);
            float fy = Math.max(0f, Math.min(1f, gy - y0));
            for (int x = 0; x < w; x++) {
                float gx = (x + 0.5f) * COLS / w - 0.5f;
                int x0 = Math.max(0, (int) Math.floor(gx));
                int x1 = Math.min(COLS - 1, x0 + 1);
                float fx = Math.max(0f, Math.min(1f, gx - x0));
                float c00 = cells[y0 * COLS + x0], c01 = cells[y0 * COLS + x1];
                float c10 = cells[y1 * COLS + x0], c11 = cells[y1 * COLS + x1];
                float top = c00 + (c01 - c00) * fx;
                float bot = c10 + (c11 - c10) * fx;
                out[y * w + x] = top + (bot - top) * fy;
            }
        }
        return out;
    }

    private static float[] smooth3(float[] in) {
        float[] out = new float[COLS * ROWS];
        for (int cy = 0; cy < ROWS; cy++) {
            for (int cx = 0; cx < COLS; cx++) {
                float s = 0;
                int n = 0;
                for (int dy = -1; dy <= 1; dy++) {
                    int yy = cy + dy;
                    if (yy < 0 || yy >= ROWS) continue;
                    for (int dx = -1; dx <= 1; dx++) {
                        int xx = cx + dx;
                        if (xx < 0 || xx >= COLS) continue;
                        s += in[yy * COLS + xx];
                        n++;
                    }
                }
                out[cy * COLS + cx] = s / Math.max(1, n);
            }
        }
        return out;
    }

    /**
     * unsharp 5×5 بنواة 1-4-6-4-1، بصفوف متدفقة: 5 صفوف luma مموّرة أفقيًا في حلقة،
     * بدون تخصيص صورة كاملة للـblur. بوابة ضوضاء: الشدة بتقل لو الفرق المحلي > 3.2.
     */
    private static void unsharp5(int[] px, int w, int h) {
        int[] out = new int[px.length];
        float[] k = {1f, 4f, 6f, 4f, 1f};
        float ksum = 16f;
        float amount = 0.55f;
        // حلقة 5 صفوف: hb[i] = luma المموّر أفقيًا للصف (y-2+i)
        float[][] hb = new float[5][w];
        float[] lumaRow = new float[w];
        for (int i = 0; i < 5; i++) blurRow(px, w, h, clampRow(i - 2, h), k, ksum, hb[i], lumaRow);
        for (int y = 0; y < h; y++) {
            int rowOff = y * w;
            float[] c0 = hb[0], c1 = hb[1], c2 = hb[2], c3 = hb[3], c4 = hb[4];
            for (int x = 0; x < w; x++) {
                float blur = (k[0] * c0[x] + k[1] * c1[x] + k[2] * c2[x] + k[3] * c3[x] + k[4] * c4[x]) / ksum;
                int p = px[rowOff + x];
                float l = 0.299f * ((p >> 16) & 0xFF) + 0.587f * ((p >> 8) & 0xFF) + 0.114f * (p & 0xFF);
                float diff = l - blur;
                float gate = Math.abs(diff) > NOISE_GATE ? 1f : 0.45f;
                float delta = diff * amount * gate;
                int r = clamp255(Math.round(((p >> 16) & 0xFF) + delta));
                int g = clamp255(Math.round(((p >> 8) & 0xFF) + delta));
                int b = clamp255(Math.round((p & 0xFF) + delta));
                out[rowOff + x] = 0xFF000000 | (r << 16) | (g << 8) | b;
            }
            // اسحب صف جديد (y+3) للمكان اللي بقى حر
            if (y + 3 < h) {
                float[] slot = hb[0];
                hb[0] = hb[1]; hb[1] = hb[2]; hb[2] = hb[3]; hb[3] = hb[4]; hb[4] = slot;
                blurRow(px, w, h, y + 3, k, ksum, slot, lumaRow);
            }
        }
        System.arraycopy(out, 0, px, 0, px.length);
    }

    private static int clampRow(int y, int h) { return y < 0 ? 0 : (y >= h ? h - 1 : y); }

    /** تموير أفقي لصف واحد (نواة 1-4-6-4-1) في buf. */
    private static void blurRow(int[] px, int w, int h, int y, float[] k, float ksum,
                                float[] buf, float[] lumaRow) {
        int off = y * w;
        for (int x = 0; x < w; x++) {
            int p = px[off + x];
            lumaRow[x] = 0.299f * ((p >> 16) & 0xFF) + 0.587f * ((p >> 8) & 0xFF) + 0.114f * (p & 0xFF);
        }
        for (int x = 0; x < w; x++) {
            float s = 0;
            for (int t = -2; t <= 2; t++) {
                int xx = x + t;
                if (xx < 0) xx = 0;
                if (xx >= w) xx = w - 1;
                s += k[t + 2] * lumaRow[xx];
            }
            buf[x] = s / ksum;
        }
    }

    private static float percentile(byte[] a, float p) {
        int[] hist = new int[256];
        for (byte v : a) hist[v & 0xFF]++;
        int target = (int) (a.length * p), acc = 0;
        for (int v = 0; v < 256; v++) {
            acc += hist[v];
            if (acc >= target) return v;
        }
        return 0;
    }

    private static float clamp01(float v) { return v < 0f ? 0f : (v > 1f ? 1f : v); }
    private static int clamp255(int v) { return v < 0 ? 0 : (v > 255 ? 255 : v); }
}
