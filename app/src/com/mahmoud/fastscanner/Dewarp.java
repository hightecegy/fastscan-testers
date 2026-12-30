package com.mahmoud.fastscanner;

/**
 * فرد انحناء صفحة الكتاب (dewarp) — جافا نقي قابل للاختبار على JVM.
 * الفكرة: لكل عمود بنقدّر الإزاحة الرأسية اللي بتخلّي سطور النص متوافقة مع
 * عمود مرجعي (ارتباط متقاطع على ملامح السطور)، ثم ننعّم الحقل ونزيح كل عمود.
 * آمن: لو الارتباط ضعيف أو الإزاحة كبيرة جدًا، بيرجع null (مفيش تدخل).
 */
final class Dewarp {

    private Dewarp() {}

    /** يقدّر إزاحة رأسية لكل عمود (بالبكسل، موجبة = لأسفل). null لو الإشارة ضعيفة. */
    static float[] estimate(int[] gray, int w, int h, int maxShift) {
        if (w < 60 || h < 60) return null;
        double[] col = new double[h];
        double[] off = new double[w];
        boolean[] ok = new boolean[w];
        // مرجع: متوسط الأعمدة في أول 10% (أبعد عن التجليد عادة)
        int refCols = Math.max(4, w / 10);
        double[] ref = new double[h];
        for (int y = 0; y < h; y++) {
            double sum = 0;
            for (int x = 0; x < refCols; x++) sum += 255 - gray[y * w + x];
            ref[y] = sum / refCols;
        }
        double refEnergy = energy(ref, 0, h);
        if (refEnergy < 1e-3) return null;
        for (int x = 0; x < w; x++) {
            for (int y = 0; y < h; y++) col[y] = 255 - gray[y * w + x];
            double bestScore = -1e9, bestOff = 0;
            for (int o = -maxShift; o <= maxShift; o++) {
                double num = 0, den = 0;
                for (int y = Math.max(0, -o); y < Math.min(h, h - o); y++) {
                    double a = col[y + o];
                    num += a * ref[y];
                    den += a * a;
                }
                if (den < 1e-3) continue;
                double score = num / Math.sqrt(den);
                if (score > bestScore) { bestScore = score; bestOff = o; }
            }
            double colEnergy = energy(col, 0, h);
            ok[x] = colEnergy > refEnergy * 0.25;
            off[x] = bestOff;
        }
        int good = 0;
        for (boolean b : ok) if (b) good++;
        if (good < w * 0.5) return null;
        // تنعيم أفقي (متوسط متحرك) وتعبئة الأعمدة الضعيفة
        float[] smooth = new float[w];
        int win = Math.max(4, w / 40);
        for (int x = 0; x < w; x++) {
            double sum = 0;
            int n = 0;
            for (int k = -win; k <= win; k++) {
                int xx = x + k;
                if (xx < 0 || xx >= w || !ok[xx]) continue;
                sum += off[xx];
                n++;
            }
            smooth[x] = n == 0 ? 0f : (float) (sum / n);
        }
        // لو الحقل كله تقريبًا صفر أو الإزاحة أقصى من الحد، مفيش تدخل
        float maxAbs = 0;
        for (float v : smooth) maxAbs = Math.max(maxAbs, Math.abs(v));
        if (maxAbs < 1.5f || maxAbs > maxShift * 0.9f) return null;
        return smooth;
    }

    /** يزيح كل عمود رأسيًا بالحقل المقدر (bilinear رأسي فقط). */
    static void apply(int[] gray, int w, int h, float[] field) {
        int[] out = new int[w * h];
        for (int x = 0; x < w; x++) {
            float s = field[x];
            for (int y = 0; y < h; y++) {
                float sy = y + s;
                int y0 = (int) Math.floor(sy);
                float f = sy - y0;
                int a = gray[clampI(y0, 0, h - 1) * w + x];
                int b = gray[clampI(y0 + 1, 0, h - 1) * w + x];
                out[y * w + x] = Math.round(a * (1 - f) + b * f);
            }
        }
        System.arraycopy(out, 0, gray, 0, gray.length);
    }

    private static double energy(double[] v, int from, int to) {
        double s = 0;
        for (int i = from; i < to; i++) s += v[i] * v[i];
        return s / Math.max(1, to - from);
    }

    private static int clampI(int v, int lo, int hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }
}
