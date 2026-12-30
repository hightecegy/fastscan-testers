package com.mahmoud.fastscanner;

/* loaded from: classes.dex */
final class Filters {
    static final String SCANAK_BUILD_TAG = "wb240-screens";
    static final int BW = 5;
    static final int ECO = 6;
    static final int ENHANCE = 2;
    static final int GRAY = 7;
    static final int LIGHTEN = 1;
    static final int MAGIC = 3;
    static final java.lang.String[] NAMES = {"أصلي", "تفتيح", "تحسين", "Magic Pro", "بدون ظل", "أبيض وأسود", "اقتصادي", "رمادي", "نص/تفتيح", "سكانر ناصع"};
    static final int NOSHADOW = 4;
    static final int ORIGINAL = 0;
    /** «نص/تفتيح»: ماجيك كولور + CLAHE — للأوراق اللي نصها باهت. */
    static final int TEXT = 8;
    /** «سكانر ناصع»: شبكة إضاءة 14×18 + منحنى حبر + unsharp ببوابة ضوضاء. */
    static final int CRISP = 9;

    /** قوة «ماجيك كولور» الحالية — بتتحدد من إعدادات التطبيق قبل كل تطبيق فلتر. */
    static float magicStrength = 0.85f;
    /** تشبع اللون لفلتر Magic Pro (1 = زي ما هو). */
    static float magicSat = 1.00f;
    /** قوة وتشبع «نص/تفتيح» — مستقلة عن Magic Pro. */
    static float textStrength = 0.85f;
    static float textSat = 1.00f;

    private Filters() {
    }

    static int luma(int i) {
        return (((((i >> 16) & 255) * 77) + (((i >> 8) & 255) * 150)) + ((i & 255) * 29)) >> 8;
    }

    /* JADX INFO: Access modifiers changed from: package-private */
    public static void apply(int[] iArr, int i, int i2, int i3, boolean z) {
        if (i3 == 0) {
            return;
        }
        // «تحسين» و«Magic Pro» بقوا بيبيّضوا بنسبة للورق المحلي، وإزالة اللمعة كانت
        // بتنزّل سطوع بقع الورق الفاتحة لدرجة إن الشريط الفاتح بيبقى بقعة بتشيل الكتابة.
        // فللتنين دول اللمعة بتتعالج جوه التبييض نفسه.
        if (i3 != ENHANCE && i3 != MAGIC) {
            com.mahmoud.fastscanner.Glare.removeGlare(iArr, i, i2);
        }
        float[] background = background(iArr, i, i2);
        switch (i3) {
            case 1:
                normalize(iArr, i, i2, background, 232.0f, 0.55f);
                return;
            case 2:
                // «تحسين»: تبييض ألطف على الورق بس، بنفس معامل القنوات الثلاثة
                Whiten.apply(iArr, i, i2, 246, 0.85f, 1.15f);
                return;
            case 3:
                // Magic Pro: تبييض أقوى + نص أغمق شوية، الألوان والجلد زي ما هما
                Whiten.apply(iArr, i, i2, 250, 1.0f, 1.45f);
                return;
            case CRISP: {
                Crisp.apply(iArr, i, i2);
                return;
            }
            case TEXT: {
                int[] o = DocColor.magicColor(iArr, i, i2, textStrength);
                o = DocColor.saturate(o, i, i2, textSat);
                o = DocColor.clahe(o, i, i2, 8, 4f);
                if (o != null && o != iArr) System.arraycopy(o, 0, iArr, 0, iArr.length);
                return;
            }
            case 4: {
                // «بدون ظل»: قسمة على الخلفية (Enhance من iceScan) — بتشيل الظل فعليًا
                int[] enh = Enhance.enhance(iArr, i, i2, Enhance.COLOR);
                if (enh != null && enh != iArr) System.arraycopy(enh, 0, iArr, 0, iArr.length);
                return;
            }
            case 5: {
                // «أبيض وأسود»: عتبة Bradley التكيفية على integral image
                int[] enh = Enhance.enhance(iArr, i, i2, Enhance.BW);
                if (enh != null && enh != iArr) System.arraycopy(enh, 0, iArr, 0, iArr.length);
                return;
            }
            case 6:
                normalize(iArr, i, i2, background, 235.0f, 0.7f);
                toGray(iArr, i, i2, 1.05f);
                return;
            case 7:
                normalize(iArr, i, i2, background, 238.0f, 0.9f);
                toGray(iArr, i, i2, 1.18f);
                return;
            default:
                return;
        }
    }

    private static float[] background(int[] iArr, int i, int i2) {
        int i3 = i2;
        int max = java.lang.Math.max(12, java.lang.Math.min(i, i2) / 40);
        int i4 = ((i + max) - 1) / max;
        int i5 = ((i3 + max) - 1) / max;
        int i6 = i4 * i5;
        float[] fArr = new float[i6];
        int[] iArr2 = new int[i6];
        for (int i7 = 0; i7 < i3; i7++) {
            int i8 = i7 / max;
            for (int i9 = 0; i9 < i; i9++) {
                int i10 = (i8 * i4) + (i9 / max);
                fArr[i10] = fArr[i10] + luma(iArr[(i7 * i) + i9]);
                iArr2[i10] = iArr2[i10] + 1;
            }
        }
        for (int i11 = 0; i11 < i6; i11++) {
            int i12 = iArr2[i11];
            if (i12 > 0) {
                fArr[i11] = fArr[i11] / i12;
            }
        }
        float[] fArr2 = new float[i6];
        for (int i13 = 0; i13 < i5; i13++) {
            for (int i14 = 0; i14 < i4; i14++) {
                float f = 0.0f;
                int i15 = 0;
                for (int i16 = -2; i16 <= 2; i16++) {
                    for (int i17 = -2; i17 <= 2; i17++) {
                        int i18 = i14 + i17;
                        int i19 = i13 + i16;
                        if (i18 >= 0 && i19 >= 0 && i18 < i4 && i19 < i5) {
                            f += fArr[(i19 * i4) + i18];
                            i15++;
                        }
                    }
                }
                fArr2[(i13 * i4) + i14] = i15 == 0 ? 200.0f : f / i15;
            }
        }
        float[] fArr3 = new float[i * i3];
        int i20 = 0;
        while (i20 < i3) {
            int i21 = i5 - 1;
            float f2 = max;
            float min = java.lang.Math.min(i21, i20 / f2);
            int i22 = (int) min;
            int min2 = java.lang.Math.min(i21, i22 + 1);
            float f3 = min - i22;
            for (int i23 = 0; i23 < i; i23++) {
                int i24 = i4 - 1;
                float min3 = java.lang.Math.min(i24, i23 / f2);
                int i25 = (int) min3;
                int min4 = java.lang.Math.min(i24, i25 + 1);
                float f4 = min3 - i25;
                int i26 = i22 * i4;
                int i27 = min2 * i4;
                float f5 = 1.0f - f4;
                fArr3[(i20 * i) + i23] = (((fArr2[i26 + i25] * f5) + (fArr2[i26 + min4] * f4)) * (1.0f - f3)) + (((fArr2[i27 + i25] * f5) + (fArr2[i27 + min4] * f4)) * f3);
            }
            i20++;
            i3 = i2;
        }
        return fArr3;
    }

    private static void normalize(int[] iArr, int i, int i2, float[] fArr, float f, float f2) {
        for (int i3 = 0; i3 < iArr.length; i3++) {
            float max = f / java.lang.Math.max(20.0f, fArr[i3]);
            if (max > 3.2f) {
                max = 3.2f;
            }
            if (max < 0.55f) {
                max = 0.55f;
            }
            float f3 = ((max - 1.0f) * f2) + 1.0f;
            int i4 = iArr[i3];
            // حماية التشبّع: البكسل الملوّن الواضح ما يتفتّحش ولا يتغيّر
            int cr0 = (i4 >> 16) & 255, cg0 = (i4 >> 8) & 255, cb0 = i4 & 255;
            int mx0 = java.lang.Math.max(cr0, java.lang.Math.max(cg0, cb0));
            int mn0 = java.lang.Math.min(cr0, java.lang.Math.min(cg0, cb0));
            if (mx0 > 0 && (mx0 - mn0) / (float) mx0 > 0.30f) continue;
            int round = java.lang.Math.round(((i4 >> 16) & 255) * f3);
            int round2 = java.lang.Math.round(((i4 >> 8) & 255) * f3);
            iArr[i3] = clamp(java.lang.Math.round((i4 & 255) * f3)) | (clamp(round) << 16) | (-16777216) | (clamp(round2) << 8);
        }
    }

    private static void localContrast(int[] iArr, int i, int i2, float f) {
        int max = java.lang.Math.max(8, java.lang.Math.min(i, i2) / 60);
        int i3 = ((i + max) - 1) / max;
        int i4 = ((i2 + max) - 1) / max;
        int i5 = i3 * i4;
        float[] fArr = new float[i5];
        int[] iArr2 = new int[i5];
        for (int i6 = 0; i6 < i2; i6++) {
            int i7 = i6 / max;
            for (int i8 = 0; i8 < i; i8++) {
                int i9 = (i7 * i3) + (i8 / max);
                fArr[i9] = fArr[i9] + luma(iArr[(i6 * i) + i8]);
                iArr2[i9] = iArr2[i9] + 1;
            }
        }
        for (int i10 = 0; i10 < i5; i10++) {
            int i11 = iArr2[i10];
            if (i11 > 0) {
                fArr[i10] = fArr[i10] / i11;
            }
        }
        for (int i12 = 0; i12 < i2; i12++) {
            int min = java.lang.Math.min(i4 - 1, i12 / max);
            for (int i13 = 0; i13 < i; i13++) {
                float f2 = fArr[(min * i3) + java.lang.Math.min(i3 - 1, i13 / max)];
                int i14 = (i12 * i) + i13;
                int luma = luma(iArr[i14]);
                float f3 = luma;
                float f4 = f3 - f2;
                if (java.lang.Math.abs(f4) < 12.0f) {
                    f4 = 0.0f;
                }
                int clamp = clamp(java.lang.Math.round((f4 * f) + f3));
                int i15 = iArr[i14];
                if (luma != 0) {
                    float f5 = clamp / f3;
                    iArr[i14] = clamp(java.lang.Math.round((i15 & 255) * f5)) | (clamp(java.lang.Math.round(((i15 >> 16) & 255) * f5)) << 16) | (-16777216) | (clamp(java.lang.Math.round(((i15 >> 8) & 255) * f5)) << 8);
                }
            }
        }
    }

    private static void whitePoint(int[] iArr, int i, int i2, int i3, int i4) {
        int round;
        for (int i5 = 0; i5 < iArr.length; i5++) {
            int luma = luma(iArr[i5]);
            if (luma >= i4) {
                round = 255;
            } else if (luma <= i3) {
                round = java.lang.Math.max(0, luma - 12);
            } else {
                round = java.lang.Math.round(((luma - i3) * 255.0f) / (i4 - i3));
            }
            int clamp = clamp(round);
            if (luma != 0) {
                float f = clamp / luma;
                int c0 = iArr[i5];
                iArr[i5] = clamp(java.lang.Math.round((c0 & 255) * f)) | (clamp(java.lang.Math.round(((c0 >> 16) & 255) * f)) << 16) | (-16777216) | (clamp(java.lang.Math.round((255 & (c0 >> 8)) * f)) << 8);
            }
        }
    }

    private static void sharpen(int[] iArr, int i, int i2, float f) {
        int[] iArr2 = (int[]) iArr.clone();
        int i3 = 1;
        int i4 = 1;
        while (i4 < i2 - 1) {
            int i5 = i3;
            while (i5 < i - 1) {
                int i6 = (i4 * i) + i5;
                int i7 = iArr2[i6];
                int i8 = (i7 >> 16) & 255;
                int i9 = (i7 >> 8) & 255;
                int i10 = i7 & 255;
                int i11 = 0;
                int i12 = -1;
                int i13 = 0;
                int i14 = 0;
                while (i12 <= i3) {
                    int i15 = -1;
                    while (i15 <= i3) {
                        int i16 = iArr2[((i4 + i12) * i) + i5 + i15];
                        i11 += (i16 >> 16) & 255;
                        i13 += (i16 >> 8) & 255;
                        i14 += i16 & 255;
                        i15++;
                        i3 = 1;
                    }
                    i12++;
                    i3 = 1;
                }
                int i17 = i11 / 9;
                int i18 = i13 / 9;
                int i19 = i14 / 9;
                int clamp = clamp(java.lang.Math.round(i8 + ((i8 - i17) * f * 2.0f)));
                int clamp2 = clamp(java.lang.Math.round(i9 + ((i9 - i18) * f * 2.0f)));
                int clamp3 = clamp(java.lang.Math.round(i10 + ((i10 - i19) * f * 2.0f)));
                if (java.lang.Math.abs(luma(i7) - ((((i17 * 77) + (i18 * 150)) + (i19 * 29)) >> 8)) >= 8) {
                    i8 = clamp;
                    i9 = clamp2;
                    i10 = clamp3;
                }
                iArr[i6] = (-16777216) | (i8 << 16) | (i9 << 8) | i10;
                i5++;
                i3 = 1;
            }
            i4++;
            i3 = 1;
        }
    }

    private static void sauvola(int[] iArr, int i, int i2, int i3, float f) {
        int i4 = i * i2;
        int[] iArr2 = new int[i4];
        for (int i5 = 0; i5 < i4; i5++) {
            iArr2[i5] = luma(iArr[i5]);
        }
        double[] dArr = new double[i4];
        double[] dArr2 = new double[i4];
        int i6 = 0;
        while (true) {
            double d = 0.0d;
            if (i6 >= i2) {
                break;
            }
            double d2 = 0.0d;
            int i7 = 0;
            while (i7 < i) {
                int i8 = (i6 * i) + i7;
                int i9 = iArr2[i8];
                d += i9;
                double[] dArr3 = dArr;
                d2 += i9 * i9;
                if (i6 == 0) {
                    dArr3[i8] = d;
                    dArr2[i8] = d2;
                } else {
                    int i10 = i8 - i;
                    dArr3[i8] = dArr3[i10] + d;
                    dArr2[i8] = dArr2[i10] + d2;
                }
                i7++;
                dArr = dArr3;
            }
            i6++;
        }
        double[] dArr4 = dArr;
        for (int i11 = 0; i11 < i2; i11++) {
            int max = java.lang.Math.max(0, i11 - i3);
            int min = java.lang.Math.min(i2 - 1, i11 + i3);
            int i12 = 0;
            while (i12 < i) {
                int max2 = java.lang.Math.max(0, i12 - i3);
                int min2 = java.lang.Math.min(i - 1, i12 + i3);
                double d3 = ((min - max) + 1) * ((min2 - max2) + 1);
                int i13 = i12;
                double rect = rect(dArr4, i, max2, max, min2, min) / d3;
                int i14 = (i11 * i) + i13;
                int i15 = ((double) iArr2[i14]) <= rect * ((((double) f) * ((java.lang.Math.sqrt(java.lang.Math.max(0.0d, (rect(dArr2, i, max2, max, min2, min) / d3) - (rect * rect))) / 128.0d) - 1.0d)) + 1.0d) ? 0 : 255;
                iArr[i14] = i15 | (i15 << 16) | (-16777216) | (i15 << 8);
                i12 = i13 + 1;
            }
        }
    }

    private static double rect(double[] dArr, int i, int i2, int i3, int i4, int i5) {
        int i6 = i5 * i;
        double d = dArr[i6 + i4];
        double d2 = 0.0d;
        double d3 = i2 > 0 ? dArr[i6 + (i2 - 1)] : 0.0d;
        double d4 = i3 > 0 ? dArr[((i3 - 1) * i) + i4] : 0.0d;
        if (i2 > 0 && i3 > 0) {
            d2 = dArr[((i3 - 1) * i) + (i2 - 1)];
        }
        return ((d - d3) - d4) + d2;
    }

    private static void despeckle(int[] iArr, int i, int i2) {
        int[] iArr2 = (int[]) iArr.clone();
        for (int i3 = 0; i3 < i2; i3++) {
            for (int i4 = 0; i4 < i; i4++) {
                int i5 = (i3 * i) + i4;
                int luma = luma(iArr2[i5]);
                if (luma >= 236) {
                    iArr[i5] = -1;
                } else if (luma <= 110 && i4 != 0 && i3 != 0 && i4 != i - 1 && i3 != i2 - 1) {
                    int i6 = 0;
                    for (int i7 = -1; i7 <= 1; i7++) {
                        for (int i8 = -1; i8 <= 1; i8++) {
                            if ((i8 != 0 || i7 != 0) && luma(iArr2[((i3 + i7) * i) + i4 + i8]) > 200) {
                                i6++;
                            }
                        }
                    }
                    if (i6 >= 7) {
                        iArr[i5] = -1;
                    }
                }
            }
        }
    }

    private static void toGray(int[] iArr, int i, int i2, float f) {
        for (int i3 = 0; i3 < iArr.length; i3++) {
            int clamp = clamp(java.lang.Math.round(((luma(iArr[i3]) - 128) * f) + 128.0f));
            iArr[i3] = clamp | (clamp << 16) | (-16777216) | (clamp << 8);
        }
    }

    private static int clamp(int i) {
        if (i < 0) {
            return 0;
        }
        if (i > 255) {
            return 255;
        }
        return i;
    }

    // ---------- Magic Color (خوارزمية OpenCV القياسية: dilate + blur + قسمة + تمدد L) ----------

    /** أقصى قناة لكل بكسل. */
    private static int[] maxChannel(int[] px, int n) {
        int[] m = new int[n];
        for (int i = 0; i < n; i++) {
            int c = px[i];
            int r = (c >> 16) & 255, g = (c >> 8) & 255, b = c & 255;
            m[i] = Math.max(r, Math.max(g, b));
        }
        return m;
    }

    /** dilate أفقي ثم رأسي (max filter) — تقدير الإضاءة الخشن. */
    private static void dilateMax(int[] v, int w, int h, int r) {
        int[] tmp = new int[v.length];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int mx = 0;
                int x0 = Math.max(0, x - r), x1 = Math.min(w - 1, x + r);
                for (int xx = x0; xx <= x1; xx++) {
                    int val = v[y * w + xx];
                    if (val > mx) mx = val;
                }
                tmp[y * w + x] = mx;
            }
        }
        for (int x = 0; x < w; x++) {
            for (int y = 0; y < h; y++) {
                int mx = 0;
                int y0 = Math.max(0, y - r), y1 = Math.min(h - 1, y + r);
                for (int yy = y0; yy <= y1; yy++) {
                    int val = tmp[yy * w + x];
                    if (val > mx) mx = val;
                }
                v[y * w + x] = mx;
            }
        }
    }

    /** box blur رأسي/أفقي ببادئة مجاميع (سريع) — تقريب لـGaussian. */
    private static void boxBlur(int[] v, int w, int h, int r) {
        int[] tmp = new int[v.length];
        int div = 2 * r + 1;
        for (int y = 0; y < h; y++) {
            long sum = 0;
            for (int x = -r; x <= r; x++) sum += v[y * w + Math.min(w - 1, Math.max(0, x))];
            for (int x = 0; x < w; x++) {
                tmp[y * w + x] = (int) (sum / div);
                int add = Math.min(w - 1, x + r + 1), sub = Math.max(0, x - r);
                sum += v[y * w + add] - v[y * w + sub];
            }
        }
        for (int x = 0; x < w; x++) {
            long sum = 0;
            for (int y = -r; y <= r; y++) sum += tmp[Math.min(h - 1, Math.max(0, y)) * w + x];
            for (int y = 0; y < h; y++) {
                v[y * w + x] = (int) (sum / div);
                int add = Math.min(h - 1, y + r + 1), sub = Math.max(0, y - r);
                sum += tmp[add * w + x] - tmp[sub * w + x];
            }
        }
    }

    /** Magic Color: تبييض نسبي بقسمة على الإضاءة، ثم تمدد خفيف على قناة L. */
    static void magicColor(int[] px, int w, int h) {
        int n = px.length;
        int[] bg = maxChannel(px, n);
        dilateMax(bg, w, h, Math.max(1, (int) (w * 0.01)));
        for (int pass = 0; pass < 3; pass++) boxBlur(bg, w, h, Math.max(2, w / 12));
        // قسمة: كل قناة × 250/إضاءتها المحلية (نفس نسبة القنوات → الهيو محفوظ)
        for (int i = 0; i < n; i++) {
            int c = px[i];
            int g = Math.max(1, bg[i]);
            int r = Math.min(255, ((c >> 16) & 255) * 250 / g);
            int gg = Math.min(255, ((c >> 8) & 255) * 250 / g);
            int b = Math.min(255, (c & 255) * 250 / g);
            px[i] = 0xFF000000 | (r << 16) | (gg << 8) | b;
        }
        // تمدد تباين على L فقط (2% .. 99.5%)
        float[] L = new float[n], A = new float[n], B = new float[n];
        rgbToLabArr(px, L, A, B);
        int[] hist = new int[1001];
        for (int i = 0; i < n; i++) hist[Math.min(1000, Math.max(0, (int) (L[i] * 10)))]++;
        int lo = 0, hi = 1000, acc = 0;
        for (int v = 0; v <= 1000; v++) { acc += hist[v]; if (acc >= n * 0.02) { lo = v; break; } }
        acc = 0;
        for (int v = 1000; v >= 0; v--) { acc += hist[v]; if (acc >= n * 0.005) { hi = v; break; } }
        float loF = lo / 10f, hiF = Math.max(loF + 1f, hi / 10f);
        for (int i = 0; i < n; i++) {
            float v = (L[i] - loF) * 100f / (hiF - loF);
            L[i] = Math.max(0f, Math.min(100f, v));
        }
        labToRgbArr(px, L, A, B);
    }

    // ---------- LAB ----------

    private static double lin(int c) {
        double v = c / 255.0;
        return v <= 0.04045 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4);
    }

    private static int srgb(double v) {
        double s = v <= 0.0031308 ? v * 12.92 : 1.055 * Math.pow(v, 1 / 2.4) - 0.055;
        int i = (int) Math.round(s * 255.0);
        return i < 0 ? 0 : (i > 255 ? 255 : i);
    }

    private static double labF(double t) {
        return t > 0.008856 ? Math.cbrt(t) : (7.787 * t + 16.0 / 116.0);
    }

    private static double labFInv(double t) {
        double t3 = t * t * t;
        return t3 > 0.008856 ? t3 : (t - 16.0 / 116.0) / 7.787;
    }

    static void rgbToLabArr(int[] px, float[] L, float[] A, float[] B) {
        for (int i = 0; i < px.length; i++) {
            int c = px[i];
            double r = lin((c >> 16) & 255), g = lin((c >> 8) & 255), b = lin(c & 255);
            double X = (0.4124 * r + 0.3576 * g + 0.1805 * b) / 0.95047;
            double Y = 0.2126 * r + 0.7152 * g + 0.0722 * b;
            double Z = (0.0193 * r + 0.1192 * g + 0.9505 * b) / 1.08883;
            double fx = labF(X), fy = labF(Y), fz = labF(Z);
            L[i] = (float) (116.0 * fy - 16.0);
            A[i] = (float) (500.0 * (fx - fy));
            B[i] = (float) (200.0 * (fy - fz));
        }
    }

    static void labToRgbArr(int[] px, float[] L, float[] A, float[] B) {
        for (int i = 0; i < px.length; i++) {
            double fy = (L[i] + 16.0) / 116.0;
            double fx = fy + A[i] / 500.0;
            double fz = fy - B[i] / 200.0;
            double X = 0.95047 * labFInv(fx);
            double Yv = labFInv(fy);
            double Z = 1.08883 * labFInv(fz);
            double r = 3.2406 * X - 1.5372 * Yv - 0.4986 * Z;
            double g = -0.9689 * X + 1.8758 * Yv + 0.0415 * Z;
            double b = 0.0557 * X - 0.2040 * Yv + 1.0570 * Z;
            px[i] = 0xFF000000 | (srgb(r) << 16) | (srgb(g) << 8) | srgb(b);
        }
    }

    /** إزالة الظل: قسمة على خريطة إضاءة ناعمة جدًا + تمدد خفيف جدًا (من غير تغميق). */
    static void shadowRemoval(int[] px, int w, int h) {
        int n = px.length;
        int[] bg = maxChannel(px, n);
        dilateMax(bg, w, h, Math.max(1, (int) (w * 0.012)));
        for (int pass = 0; pass < 4; pass++) boxBlur(bg, w, h, Math.max(3, w / 10));
        for (int i = 0; i < n; i++) {
            int c = px[i];
            int g = Math.max(1, bg[i]);
            int r = Math.min(255, ((c >> 16) & 255) * 252 / g);
            int gg = Math.min(255, ((c >> 8) & 255) * 252 / g);
            int b = Math.min(255, (c & 255) * 252 / g);
            px[i] = 0xFF000000 | (r << 16) | (gg << 8) | b;
        }
    }
}
