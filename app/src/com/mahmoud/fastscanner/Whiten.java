package com.mahmoud.fastscanner;

/**
 * تبييض الورق بتطبيع نسبة إلى خلفية محلية.
 *
 * المسار:
 *  1) خلفية أولية = متوسط نافذة نصف قطرها أطول ضلع / 6 (integral image).
 *  2) خلفية الورق = متوسط البكسلات اللي فوق 75% من الخلفية الأولية بس — يعني الحبر
 *     مستثنى من الحساب، فالنص الكثيف ما يغمّقش الخلفية (ده كان عيب المتوسط العادي).
 *  3) تنعيم خريطة الخلفية 3×3 — الخريطة تبقى ناعمة، مفيش حدود بلوكات.
 *  4) لكل بكسل: السطوع بيتحسب نسبة لخلفيته المحلية rel = v / bg، وبعدين
 *     out = target · rel^gamma، والقنوات الثلاثة بتتضرب بنفس النسبة (اللون ما يتغيّرش).
 *     الورق (rel ≈ 1) بيطلع target، والنص (rel 0.4) بيغمّق، والظل بيتشال لأن خلفيته غامقة معاه.
 *  5) الجلد (دافي ومشبع) بيتستثنى بمزج ناعم — لونه ما يتغيّرش.
 *
 * مفيش قناع بعتبة صلبة، فمفيش بلوكات ولا خطوط.
 */
final class Whiten {

    private Whiten() {}

    /** سطوع الحبر الهدف بعد التمدّد المحلي (غامق بس مش أسود صريح). */
    private static final float INK_TARGET = 45f;
    /** فوق التشبّع ده البكسل «ملوّن» — ميتلمسش ولا يتفتّح (ورق الكراسة البيج تحت الحد فبيتبيّض). */
    static final float SAT_SKIP = 0.30f;

    /**
     * @param target سطوع الورق المطلوب (245–252)
     * @param strength قوة التطبيق 0..1
     * @param gamma أكبر من 1 = نص أغمق
     */
    static void apply(int[] px, int w, int h, int target, float strength, float gamma) {
        if (px == null || w < 16 || h < 16) return;
        int[] gray = new int[px.length];
        for (int i = 0; i < gray.length; i++) gray[i] = luma(px[i]);

        int r = Math.max(8, Math.max(w, h) / 6);
        float[] bg = paperBackground(gray, w, h, r);
        float[] ink = inkFloor(gray, bg, w, h, r);

        // مستوى الورق العام = المئين 90 لخريطة الخلفية (عشان الخلفية الغامقة تبقى بره اللعبة)
        float globalPaper = percentile(bg, 0.90f);
        float gateLo = 0.55f * globalPaper, gateHi = 0.85f * globalPaper;

        // توازن أبيض: بنقيس متوسط قنوات الورق نفسه (بكسلات فاتحة وقليلة التشبع) عشان
        // ورق الكراسة الملوّن (بمبي/بيج) يطلع أبيض محايد بدل ما يفضل بلونه.
        double sumR = 0, sumG = 0, sumB = 0;
        long nPaper = 0;
        for (int i = 0; i < px.length; i++) {
            int c = px[i];
            int cr = (c >> 16) & 255, cg = (c >> 8) & 255, cb = c & 255;
            int mx = Math.max(cr, Math.max(cg, cb)), mn = Math.min(cr, Math.min(cg, cb));
            float sat = mx <= 0 ? 0f : (mx - mn) / (float) mx;
            // ورق الكراسة البيج ممكن يبقى تشبعه ٠٫٢-٠٫٣، فالحد هنا أوسع من حد الجلد،
            // وبناخد الورق الفاتح بس (فوق ٨٥٪ من مستوى الورق) عشان الجلد والصور ما يدخلوش.
            if (gray[i] < 0.85f * globalPaper || sat > 0.35f) continue;
            sumR += cr; sumG += cg; sumB += cb; nPaper++;
        }
        float wbR = 1f, wbG = 1f, wbB = 1f;
        if (nPaper > 200) {
            float mr = (float) (sumR / nPaper), mg = (float) (sumG / nPaper), mb = (float) (sumB / nPaper);
            float ma = (mr + mg + mb) / 3f;
            wbR = clampRange(ma / Math.max(1f, mr), 0.80f, 1.25f);
            wbG = clampRange(ma / Math.max(1f, mg), 0.80f, 1.25f);
            wbB = clampRange(ma / Math.max(1f, mb), 0.80f, 1.25f);
        }

        for (int i = 0; i < px.length; i++) {
            int c = px[i];
            int cr = (c >> 16) & 255, cg = (c >> 8) & 255, cb = c & 255;
            int v = gray[i];
            float b = bg[i];
            if (b < 30f || v <= 0) continue;
            // حماية التشبّع: اللون الواضح بيفضل زي ما هو بالحرف
            {
                int mxc = Math.max(cr, Math.max(cg, cb)), mnc = Math.min(cr, Math.min(cg, cb));
                float satc = mxc <= 0 ? 0f : (mxc - mnc) / (float) mxc;
                if (satc > SAT_SKIP) continue;
            }

            float gate = clamp01((b - gateLo) / (gateHi - gateLo));
            float lite = clamp01((v - 0.45f * globalPaper) / (0.20f * globalPaper));
            if (lite < gate) gate = lite;
            if (gate <= 0f) continue;

            // تمدّد محلي بين حبر المنطقة (ink) وورقها (b): النص الباهت جوه بقعة
            // لمعة/انعكاس بيرجع غامق زي باقي الصفحة، والورق بيرجع target.
            float span = b - ink[i];
            if (span < 10f) span = 10f;
            float rel = (v - ink[i]) / span;
            if (rel < 0f) rel = 0f;
            if (rel > 1f) rel = 1f;
            float want = INK_TARGET + (target - INK_TARGET) * (float) Math.pow(rel, gamma);
            if (want > 255f) want = 255f;

            float hueR = cr / (float) v, hueG = cg / (float) v, hueB = cb / (float) v;
            int tr = clamp(Math.round(want * hueR * wbR));
            int tg = clamp(Math.round(want * hueG * wbG));
            int tb = clamp(Math.round(want * hueB * wbB));

            int mx = Math.max(cr, Math.max(cg, cb)), mn = Math.min(cr, Math.min(cg, cb));
            float sat = mx <= 0 ? 0f : (mx - mn) / (float) mx;
            float skin = 0f;
            if (cr > cb + 20) skin = clamp01((sat - 0.18f) / 0.17f);
            float blend = strength * gate * (1f - skin);

            px[i] = 0xFF000000
                    | (clamp(Math.round(cr + (tr - cr) * blend)) << 16)
                    | (clamp(Math.round(cg + (tg - cg) * blend)) << 8)
                    | clamp(Math.round(cb + (tb - cb) * blend));
        }
    }

    /**
     * مستوى الحبر المحلي: متوسط البكسلات الغامقة (أقل من 70% من خلفية الورق) في نافذة
     * نصف قطرها r، متنعّم 3×3. لو مفيش حبر كفاية في النافذة نرجّع 55% من الورق.
     * محصور بين 40% و78% من الورق عشان ما يبقاش عدواني على الورق الفاضي.
     */
    static float[] inkFloor(int[] gray, float[] bg, int w, int h, int r) {
        int[] m = new int[gray.length];
        long[] c = new long[gray.length];
        for (int i = 0; i < gray.length; i++) {
            if (bg[i] > 40f && gray[i] < 0.70f * bg[i]) { m[i] = gray[i]; c[i] = 1; }
        }
        float[] s = boxSum(m, w, h, r);
        float[] cn = boxSum(c, w, h, r);
        float[] ink = new float[gray.length];
        for (int i = 0; i < ink.length; i++) {
            float P = bg[i];
            float v = cn[i] >= 30f ? s[i] / cn[i] : 0.55f * P;
            float lo = 0.40f * P, hi = 0.78f * P;
            if (v < lo) v = lo;
            if (v > hi) v = hi;
            ink[i] = v;
        }
        float[] out = new float[ink.length];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                float acc = 0; int n = 0;
                for (int dy = -1; dy <= 1; dy++) {
                    int yy = y + dy;
                    if (yy < 0 || yy >= h) continue;
                    for (int dx = -1; dx <= 1; dx++) {
                        int xx = x + dx;
                        if (xx < 0 || xx >= w) continue;
                        acc += ink[yy * w + xx]; n++;
                    }
                }
                out[y * w + x] = acc / n;
            }
        }
        return out;
    }

    private static float clampRange(float v, float lo, float hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    /** مئين تقريبي من هيستوجرام 256 (0..1). */
    static float percentile(float[] vals, float p) {
        int[] h = new int[256];
        for (float v : vals) {
            int i = Math.round(v);
            if (i < 0) i = 0; else if (i > 255) i = 255;
            h[i]++;
        }
        int cut = Math.max(1, Math.round(vals.length * p)), acc = 0;
        for (int i = 0; i < 256; i++) {
            acc += h[i];
            if (acc >= cut) return i;
        }
        return 255f;
    }

    private static float clamp01(float v) { return v < 0f ? 0f : (v > 1f ? 1f : v); }
    private static int clamp(int v) { return v < 0 ? 0 : (v > 255 ? 255 : v); }

    static int luma(int c) {
        return (((c >> 16) & 255) * 77 + ((c >> 8) & 255) * 150 + (c & 255) * 29) >> 8;
    }

    /**
     * خلفية الورق: متوسط أولي، وبعدين متوسط تاني للبكسلات اللي فوق 75% من الأول،
     * وبعدين تنعيم 3×3 للخريطة. كل خطوة O(w·h) بـ integral image.
     */
    static float[] paperBackground(int[] gray, int w, int h, int r) {
        float[] m1 = boxMean(gray, w, h, r);
        int[] masked = new int[gray.length];
        long[] cnt = new long[gray.length];
        for (int i = 0; i < gray.length; i++) {
            if (gray[i] >= 0.75f * m1[i]) { masked[i] = gray[i]; cnt[i] = 1; }
        }
        float[] s = boxSum(masked, w, h, r);
        float[] c = boxSum(cnt, w, h, r);
        float[] bg = new float[gray.length];
        for (int i = 0; i < bg.length; i++) bg[i] = c[i] > 0 ? s[i] / c[i] : m1[i];
        float[] out = new float[bg.length];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                float acc = 0; int n = 0;
                for (int dy = -1; dy <= 1; dy++) {
                    int yy = y + dy;
                    if (yy < 0 || yy >= h) continue;
                    for (int dx = -1; dx <= 1; dx++) {
                        int xx = x + dx;
                        if (xx < 0 || xx >= w) continue;
                        acc += bg[yy * w + xx]; n++;
                    }
                }
                out[y * w + x] = acc / n;
            }
        }
        return out;
    }

    private static float[] boxMean(int[] a, int w, int h, int r) {
        float[] s = boxSum(a, w, h, r);
        float[] m = new float[a.length];
        for (int y = 0; y < h; y++) {
            int y0 = Math.max(0, y - r), y1 = Math.min(h, y + r + 1);
            for (int x = 0; x < w; x++) {
                int x0 = Math.max(0, x - r), x1 = Math.min(w, x + r + 1);
                m[y * w + x] = s[y * w + x] / (float) ((x1 - x0) * (y1 - y0));
            }
        }
        return m;
    }

    private static float[] boxSum(int[] a, int w, int h, int r) {
        long[] in = new long[(w + 1) * (h + 1)];
        for (int y = 0; y < h; y++) {
            long row = 0;
            int base = (y + 1) * (w + 1);
            for (int x = 0; x < w; x++) {
                row += a[y * w + x];
                in[base + x + 1] = in[base - (w + 1) + x + 1] + row;
            }
        }
        float[] out = new float[w * h];
        for (int y = 0; y < h; y++) {
            int y0 = Math.max(0, y - r), y1 = Math.min(h, y + r + 1);
            for (int x = 0; x < w; x++) {
                int x0 = Math.max(0, x - r), x1 = Math.min(w, x + r + 1);
                long s = in[y1 * (w + 1) + x1] - in[y0 * (w + 1) + x1]
                        - in[y1 * (w + 1) + x0] + in[y0 * (w + 1) + x0];
                out[y * w + x] = s;
            }
        }
        return out;
    }

    private static float[] boxSum(long[] a, int w, int h, int r) {
        double[] in = new double[(w + 1) * (h + 1)];
        for (int y = 0; y < h; y++) {
            double row = 0;
            int base = (y + 1) * (w + 1);
            for (int x = 0; x < w; x++) {
                row += a[y * w + x];
                in[base + x + 1] = in[base - (w + 1) + x + 1] + row;
            }
        }
        float[] out = new float[w * h];
        for (int y = 0; y < h; y++) {
            int y0 = Math.max(0, y - r), y1 = Math.min(h, y + r + 1);
            for (int x = 0; x < w; x++) {
                int x0 = Math.max(0, x - r), x1 = Math.min(w, x + r + 1);
                double s = in[y1 * (w + 1) + x1] - in[y0 * (w + 1) + x1]
                        - in[y1 * (w + 1) + x0] + in[y0 * (w + 1) + x0];
                out[y * w + x] = (float) s;
            }
        }
        return out;
    }
}
