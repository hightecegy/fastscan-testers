package com.mahmoud.fastscanner;

import java.io.ByteArrayOutputStream;
import java.util.Locale;

/**
 * كاتب PDF مكتوب باليد: صفحات متعددة، كل صفحة صورة JPEG مدموجة بالبايت من غير إعادة ترميز.
 * مقاس كل صفحة بنسبة أبعاد صورتها، والطول الأطول 842 نقطة (A4).
 * مفيش مكتبات — Java خالص عشان يتختبر على الكمبيوتر بنفس كود الموبايل.
 */
final class PdfMulti {

    private PdfMulti() {}

    static byte[] single(byte[] jpeg, int pxW, int pxH) {
        return multi(new byte[][]{jpeg}, new int[]{pxW}, new int[]{pxH});
    }

    static byte[] multi(byte[][] jpeg, int[] pxW, int[] pxH) {
        return multi(jpeg, pxW, pxH, 842);
    }

    /**
     * صفحات بمقاس ورقة ثابت (A4 مثلاً) والصور بتتحط جوّاها بـfit مع الحفاظ على النسبة
     * وهامش موحّد — مفيش قص ولا تمديد، وكل الصفحات بنفس المقاس.
     */
    static byte[] multiFixed(byte[][] jpeg, int[] pxW, int[] pxH,
                             float pageW, float pageH, float margin) {
        int n = jpeg.length;
        if (n == 0) throw new IllegalArgumentException("مفيش صفحات");
        ByteArrayOutputStream out = new ByteArrayOutputStream(1024);
        int objects = 2 + n * 3;
        int[] off = new int[objects + 1];
        ascii(out, "%PDF-1.4\n");
        off[1] = out.size();
        ascii(out, "1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n");
        StringBuilder kids = new StringBuilder();
        for (int i = 0; i < n; i++) kids.append(3 + i * 3).append(" 0 R ");
        off[2] = out.size();
        ascii(out, "2 0 obj\n<< /Type /Pages /Kids [" + kids.toString().trim() + "] /Count " + n + " >>\nendobj\n");
        for (int i = 0; i < n; i++) {
            int pageObj = 3 + i * 3, imgObj = 4 + i * 3, cntObj = 5 + i * 3;
            float availW = Math.max(1f, pageW - 2f * margin);
            float availH = Math.max(1f, pageH - 2f * margin);
            float scale = Math.min(availW / Math.max(1, pxW[i]), availH / Math.max(1, pxH[i]));
            float w = pxW[i] * scale, h = pxH[i] * scale;
            float x = (pageW - w) / 2f, y = (pageH - h) / 2f;
            off[pageObj] = out.size();
            ascii(out, pageObj + " 0 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0 0 "
                    + f(pageW) + " " + f(pageH) + "]"
                    + " /Resources << /XObject << /Im0 " + imgObj + " 0 R >> /ProcSet [/PDF /ImageC] >>"
                    + " /Contents " + cntObj + " 0 R >>\nendobj\n");
            int comps = components(jpeg[i]);
            off[imgObj] = out.size();
            ascii(out, imgObj + " 0 obj\n<< /Type /XObject /Subtype /Image /Width " + pxW[i]
                    + " /Height " + pxH[i]
                    + " /ColorSpace " + (comps == 1 ? "/DeviceGray" : "/DeviceRGB")
                    + " /BitsPerComponent 8 /Filter /DCTDecode /Length " + jpeg[i].length + " >>\nstream\n");
            out.write(jpeg[i], 0, jpeg[i].length);
            ascii(out, "\nendstream\nendobj\n");
            byte[] content = ("q\n" + f(w) + " 0 0 " + f(h) + " " + f(x) + " " + f(y) + " cm\n/Im0 Do\nQ\n").getBytes();
            off[cntObj] = out.size();
            ascii(out, cntObj + " 0 obj\n<< /Length " + content.length + " >>\nstream\n");
            out.write(content, 0, content.length);
            ascii(out, "endstream\nendobj\n");
        }
        int xref = out.size();
        ascii(out, "xref\n0 " + (objects + 1) + "\n0000000000 65535 f \n");
        for (int i = 1; i <= objects; i++) ascii(out, String.format(Locale.US, "%010d 00000 n \n", off[i]));
        ascii(out, "trailer\n<< /Size " + (objects + 1) + " /Root 1 0 R >>\nstartxref\n" + xref + "\n%%EOF\n");
        return out.toByteArray();
    }

    /** @param longPt طول أطول ضلع بالنقاط: A4=842 · A5=595 · Letter=792 */
    static byte[] multi(byte[][] jpeg, int[] pxW, int[] pxH, int longPt) {
        int n = jpeg.length;
        if (n == 0) throw new IllegalArgumentException("مفيش صفحات");

        ByteArrayOutputStream out = new ByteArrayOutputStream(1024);
        int objects = 2 + n * 3;
        int[] off = new int[objects + 1];
        ascii(out, "%PDF-1.4\n");

        off[1] = out.size();
        ascii(out, "1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n");

        StringBuilder kids = new StringBuilder();
        for (int i = 0; i < n; i++) kids.append(3 + i * 3).append(" 0 R ");
        off[2] = out.size();
        ascii(out, "2 0 obj\n<< /Type /Pages /Kids [" + kids.toString().trim() + "] /Count " + n + " >>\nendobj\n");

        for (int i = 0; i < n; i++) {
            int pageObj = 3 + i * 3, imgObj = 4 + i * 3, cntObj = 5 + i * 3;
            float pw, ph;
            float ar = (float) pxW[i] / Math.max(1, pxH[i]);
            if (pxW[i] >= pxH[i]) { pw = longPt; ph = longPt / ar; } else { ph = longPt; pw = longPt * ar; }

            off[pageObj] = out.size();
            ascii(out, pageObj + " 0 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0 0 "
                    + f(pw) + " " + f(ph) + "]"
                    + " /Resources << /XObject << /Im0 " + imgObj + " 0 R >> /ProcSet [/PDF /ImageC] >>"
                    + " /Contents " + cntObj + " 0 R >>\nendobj\n");

            int comps = components(jpeg[i]);
            off[imgObj] = out.size();
            ascii(out, imgObj + " 0 obj\n<< /Type /XObject /Subtype /Image /Width " + pxW[i]
                    + " /Height " + pxH[i]
                    + " /ColorSpace " + (comps == 1 ? "/DeviceGray" : "/DeviceRGB")
                    + " /BitsPerComponent 8 /Filter /DCTDecode /Length " + jpeg[i].length + " >>\nstream\n");
            out.write(jpeg[i], 0, jpeg[i].length);
            ascii(out, "\nendstream\nendobj\n");

            byte[] content = ("q\n" + f(pw) + " 0 0 " + f(ph) + " 0 0 cm\n/Im0 Do\nQ\n").getBytes();
            off[cntObj] = out.size();
            ascii(out, cntObj + " 0 obj\n<< /Length " + content.length + " >>\nstream\n");
            out.write(content, 0, content.length);
            ascii(out, "endstream\nendobj\n");
        }

        int xref = out.size();
        ascii(out, "xref\n0 " + (objects + 1) + "\n0000000000 65535 f \n");
        for (int i = 1; i <= objects; i++) {
            ascii(out, String.format(Locale.US, "%010d 00000 n \n", off[i]));
        }
        ascii(out, "trailer\n<< /Size " + (objects + 1) + " /Root 1 0 R >>\nstartxref\n" + xref + "\n%%EOF\n");
        return out.toByteArray();
    }

    /** عدد مكونات اللون من رأس JPEG (1 رمادي، 3 ملون). */
    static int components(byte[] j) {
        int i = 2;
        while (i + 9 < j.length) {
            if ((j[i] & 0xFF) != 0xFF) { i++; continue; }
            int m = j[i + 1] & 0xFF;
            if (m == 0xD8 || m == 0x01 || (m >= 0xD0 && m <= 0xD7)) { i += 2; continue; }
            int len = ((j[i + 2] & 0xFF) << 8) | (j[i + 3] & 0xFF);
            if (m >= 0xC0 && m <= 0xCF && m != 0xC4 && m != 0xC8 && m != 0xCC) {
                int c = j[i + 9] & 0xFF;
                return c == 1 ? 1 : 3;
            }
            if (len <= 0) break;
            i += 2 + len;
        }
        return 3;
    }

    private static void ascii(ByteArrayOutputStream o, String s) {
        byte[] b = s.getBytes();
        o.write(b, 0, b.length);
    }

    private static String f(float v) {
        return String.format(Locale.US, "%.2f", v);
    }
}
