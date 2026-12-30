package com.mahmoud.fastscanner;

/**
 * بوابة قبول هندسية لرباعي القص.
 *
 * الثقة لوحدها مش معايرة (كواد وحش جاب ٠٫٨٤٩ وكواد كويس ٠٫٨٨٧)، فالقبول بيتحدد
 * بالشكل: ثقة كافية + مساحة معقولة + محدّب + بعيد عن حافة الكادر + نسبة أبعاد
 * شبيهة بالورق. أي رفض معناها «ما تقصّش» — الصفحة تفضل كاملة ومعاها شارة.
 */
final class CropGate {

    private CropGate() {}

    static final double MIN_CONF = 0.65;
    static final double MIN_AREA = 0.12;
    static final double MAX_AREA = 0.97;
    /** أي زاوية أقرب من كده من حافة الكادر = الرباعي لازق في الفريم. */
    static final double MIN_INSET = 0.02;
    static final double MIN_RATIO = 0.30;
    static final double MAX_RATIO = 3.5;

    /** null = مقبول. غير كده سبب الرفض (للتشخيص في اللوج). */
    static String reason(float[] c, double conf, int w, int h) {
        if (c == null || c.length < 8) return "no-quad";
        for (int i = 0; i < 8; i++) {
            if (Float.isNaN(c[i]) || Float.isInfinite(c[i])) return "nan";
        }
        if (conf < MIN_CONF) return "conf<" + MIN_CONF;
        double area = Math.abs(signedArea(c));
        if (area < MIN_AREA) return "area<" + MIN_AREA;
        if (area > MAX_AREA) return "area>" + MAX_AREA;

        double inset = 9;
        for (int i = 0; i < 4; i++) {
            inset = Math.min(inset, Math.min(Math.min(c[i * 2], 1 - c[i * 2]),
                    Math.min(c[i * 2 + 1], 1 - c[i * 2 + 1])));
        }
        if (inset < MIN_INSET) return "inset<" + MIN_INSET + " (" + fmt(inset) + ")";

        int sign = 0;
        for (int i = 0; i < 4; i++) {
            int prev = (i + 3) % 4, next = (i + 1) % 4;
            double v1x = c[i * 2] - c[prev * 2], v1y = c[i * 2 + 1] - c[prev * 2 + 1];
            double v2x = c[next * 2] - c[i * 2], v2y = c[next * 2 + 1] - c[i * 2 + 1];
            double cr = v1x * v2y - v1y * v2x;
            int s = cr > 0 ? 1 : (cr < 0 ? -1 : 0);
            if (s == 0) return "degenerate";
            if (sign == 0) sign = s;
            else if (s != sign) return "not-convex";
        }

        // نسبة الأبعاد في بكسل الصورة نفسها (مش في إحداثيات الكادر المطبّعة)
        double wTop = px(c[0], c[1], c[2], c[3], w, h);
        double wBottom = px(c[6], c[7], c[4], c[5], w, h);
        double hLeft = px(c[0], c[1], c[6], c[7], w, h);
        double hRight = px(c[2], c[3], c[4], c[5], w, h);
        double ow = (wTop + wBottom) / 2.0, oh = (hLeft + hRight) / 2.0;
        if (ow < 1 || oh < 1) return "degenerate";
        double ratio = Math.max(ow, oh) / Math.min(ow, oh);
        if (ratio < MIN_RATIO || ratio > MAX_RATIO) return "ratio=" + fmt(ratio);
        return null;
    }

    static boolean ok(float[] c, double conf, int w, int h) {
        return reason(c, conf, w, h) == null;
    }

    private static double px(float x1, float y1, float x2, float y2, int w, int h) {
        double dx = (x2 - x1) * w, dy = (y2 - y1) * h;
        return Math.hypot(dx, dy);
    }

    static double signedArea(float[] c) {
        double a = 0;
        for (int i = 0; i < 4; i++) {
            int j = (i + 1) % 4;
            a += c[i * 2] * c[j * 2 + 1] - c[j * 2] * c[i * 2 + 1];
        }
        return a / 2.0;
    }

    private static String fmt(double v) {
        return String.format(java.util.Locale.US, "%.3f", v);
    }
}
