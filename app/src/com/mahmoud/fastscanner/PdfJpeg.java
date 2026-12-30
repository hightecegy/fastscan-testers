package com.mahmoud.fastscanner;

import android.graphics.Bitmap;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * بناء PDF يدوي بسيط وصحيح بصورة JPEG مضغوطة (DCTDecode) في صفحة A4،
 * مع بحث تكراري على جودة JPEG وأبعاد الصورة للوصول لحجم ملف مستهدف.
 * منطق البحث وبناء PDF نقي (بدون أندرويد) حتى يمكن اختباره محليًا.
 */
final class PdfJpeg {

    /** طول أطول ضلع بالنقاط: A4=842 · A5=595 · Letter=792 (بيتحدد من إعداد مقاس الورق). */
    static volatile int paperLongPts = 842;
    private PdfJpeg() {}

    interface JpegEncoder {
        /** يرمّز الصورة بمقياس أبعاد scale وجودة quality ويرجع بايتات JPEG. */
        byte[] encode(float scale, int quality) throws IOException;
        int baseWidth();
        int baseHeight();
    }

    static final class Result {
        byte[] pdf;
        int quality;
        int width;
        int height;
        boolean withinTarget;
        long size() { return pdf == null ? 0 : pdf.length; }
    }

    private static final int OVERHEAD = 1400; // هامش بنية PDF تقريبي
    private static final int MIN_QUALITY = 25;
    private static final int MAX_QUALITY = 92;

    /**
     * يبني PDF بحجم قريب من الهدف وأقل منه إن أمكن.
     * targetBytes <= 0 يعني بدون حد (جودة عالية).
     */
    static Result encodeToTarget(JpegEncoder enc, long targetBytes) throws IOException {
        Result best = null;
        if (targetBytes <= 0) {
            byte[] jpg = enc.encode(1f, 90);
            return makeResult(enc, jpg, 1f, 90, true);
        }
        long budget = Math.max(8000, targetBytes - OVERHEAD);
        // بداية ذكية للمقياس حسب الهدف حتى لا نضيع وقتًا في ترميزات ضخمة محكوم عليها بالفشل
        long kb = targetBytes / 1024;
        float start = kb >= 350 ? 1f : kb >= 220 ? 0.85f : kb >= 150 ? 0.72f
                : kb >= 110 ? 0.60f : 0.50f;
        float[] all = {1f, 0.85f, 0.72f, 0.60f, 0.50f, 0.42f, 0.35f};
        int from = 0;
        while (from < all.length - 1 && all[from] > start) from++;
        // أرضية دقة: أطول ضلع ما ينزلش تحت 1600 بكسل مهما كان هدف الحجم.
        // لو الهدف مش ممكن عند الأرضية، الملف يكبر شوية وبيتعلم «أكبر من الهدف» —
        // الوضوح أهم من الحجم.
        int baseLong = Math.max(1, Math.max(enc.baseWidth(), enc.baseHeight()));
        float floorScale = Math.min(1f, 1600f / baseLong);
        int keep = 0;
        float[] kept = new float[all.length];
        for (int i = from; i < all.length; i++) {
            if (all[i] >= floorScale - 0.001f) kept[keep++] = all[i];
        }
        float[] scales;
        if (keep == 0) {
            scales = new float[]{floorScale};
        } else {
            scales = new float[keep];
            System.arraycopy(kept, 0, scales, 0, keep);
        }
        for (float scale : scales) {
            int w = Math.round(enc.baseWidth() * scale);
            int h = Math.round(enc.baseHeight() * scale);
            if (Math.min(w, h) < 500 && scale != scales[scales.length - 1]) {
                // لا ننزل بالأبعاد تحت حد مقروء إلا كملاذ أخير
                if (best != null) break;
            }
            if (scale < floorScale - 0.001f) break;
            // بحث ثنائي على أعلى جودة تدخل في الميزانية عند هذا المقياس
            int lo = MIN_QUALITY, hi = MAX_QUALITY, bestQ = -1;
            byte[] bestJpg = null;
            byte[] minJpg = null;
            while (lo <= hi) {
                int mid = (lo + hi) / 2;
                byte[] jpg = enc.encode(scale, mid);
                if (mid == MIN_QUALITY || minJpg == null || jpg.length < minJpg.length) {
                    if (mid <= MIN_QUALITY + 8) minJpg = jpg;
                }
                if (jpg.length <= budget) {
                    bestQ = mid;
                    bestJpg = jpg;
                    lo = mid + 1;
                } else {
                    hi = mid - 1;
                }
            }
            if (bestJpg != null) {
                Result r = makeResult(enc, bestJpg, scale, bestQ, true);
                if (r.size() <= targetBytes) return r;
                if (best == null || r.size() < best.size()) best = r;
            } else {
                // حتى أقل جودة أكبر من الميزانية: جرّب أبعادًا أصغر، واحتفظ بالأصغر كاحتياطي
                byte[] jpg = minJpg != null ? minJpg : enc.encode(scale, MIN_QUALITY);
                Result r = makeResult(enc, jpg, scale, MIN_QUALITY, false);
                if (best == null || r.size() < best.size()) best = r;
            }
        }
        if (best != null) best.withinTarget = best.size() <= targetBytes;
        return best;
    }

    private static Result makeResult(JpegEncoder enc, byte[] jpg, float scale,
                                     int quality, boolean within) throws IOException {
        Result r = new Result();
        r.width = Math.max(1, Math.round(enc.baseWidth() * scale));
        r.height = Math.max(1, Math.round(enc.baseHeight() * scale));
        r.quality = quality;
        r.withinTarget = within;
        // الصفحة بتاخد نسبة أبعاد الصورة بالظبط (مفيش هوامش بيضا)
        int longPts = paperLongPts;
        float ar = (float) r.width / r.height;
        int pageW, pageH;
        if (r.width >= r.height) { pageW = longPts; pageH = Math.max(1, Math.round(longPts / ar)); }
        else { pageH = longPts; pageW = Math.max(1, Math.round(longPts * ar)); }
        r.pdf = buildPdfBytes(jpg, r.width, r.height, pageW, pageH);
        return r;
    }

    /** PDF من صفحة واحدة: صورة JPEG كاملة الصفحة تقريبًا بهامش صغير. */
    static byte[] buildPdfBytes(byte[] jpeg, int imgW, int imgH,
                                int pageW, int pageH) throws IOException {
        // الصورة بتملأ الصفحة بالكامل — مفيش هوامش
        float dw = pageW, dh = pageH;
        float dx = 0f, dy = 0f;
        String content = String.format(Locale.US,
                "q %.2f 0 0 %.2f %.2f %.2f cm /Im0 Do Q\n", dw, dh, dx, dy);
        byte[] contentBytes = content.getBytes(StandardCharsets.US_ASCII);

        ByteArrayOutputStream out = new ByteArrayOutputStream(jpeg.length + OVERHEAD);
        long[] offsets = new long[6];
        writeAscii(out, "%PDF-1.4\n%\u00e2\u00e3\u00cf\u00d3\n");
        offsets[1] = out.size();
        writeAscii(out, "1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n");
        offsets[2] = out.size();
        writeAscii(out, "2 0 obj\n<< /Type /Pages /Kids [3 0 R] /Count 1 >>\nendobj\n");
        offsets[3] = out.size();
        writeAscii(out, "3 0 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0 0 "
                + pageW + " " + pageH + "] /Resources << /XObject << /Im0 4 0 R >> >>"
                + " /Contents 5 0 R >>\nendobj\n");
        offsets[4] = out.size();
        writeAscii(out, "4 0 obj\n<< /Type /XObject /Subtype /Image /Width " + imgW
                + " /Height " + imgH + " /ColorSpace /DeviceRGB /BitsPerComponent 8"
                + " /Filter /DCTDecode /Length " + jpeg.length + " >>\nstream\n");
        out.write(jpeg);
        writeAscii(out, "\nendstream\nendobj\n");
        offsets[5] = out.size();
        writeAscii(out, "5 0 obj\n<< /Length " + contentBytes.length + " >>\nstream\n");
        out.write(contentBytes);
        writeAscii(out, "endstream\nendobj\n");
        long xref = out.size();
        StringBuilder sb = new StringBuilder();
        sb.append("xref\n0 6\n0000000000 65535 f \n");
        for (int i = 1; i <= 5; i++) {
            sb.append(String.format(Locale.US, "%010d 00000 n \n", offsets[i]));
        }
        sb.append("trailer\n<< /Size 6 /Root 1 0 R >>\nstartxref\n")
                .append(xref).append("\n%%EOF\n");
        writeAscii(out, sb.toString());
        return out.toByteArray();
    }

    /** تحقق بنيوي: الترويسة، إزاحات xref تشير لبداية كل كائن، ونهاية الملف. */
    static boolean verify(byte[] pdf) {
        try {
            if (pdf == null || pdf.length < 200) return false;
            String head = new String(pdf, 0, 8, StandardCharsets.US_ASCII);
            if (!head.startsWith("%PDF-")) return false;
            String tail = new String(pdf, pdf.length - 64, 64, StandardCharsets.US_ASCII);
            if (!tail.contains("%%EOF")) return false;
            int sx = tail.lastIndexOf("startxref");
            if (sx < 0) return false;
            String num = tail.substring(sx + 9).replaceAll("[^0-9]", " ").trim().split("\\s+")[0];
            long xrefPos = Long.parseLong(num);
            if (xrefPos <= 0 || xrefPos >= pdf.length) return false;
            String xrefHead = new String(pdf, (int) xrefPos, 12, StandardCharsets.US_ASCII);
            if (!xrefHead.startsWith("xref")) return false;
            // كل إدخال xref يجب أن يشير إلى "i 0 obj"
            String xrefBlock = new String(pdf, (int) xrefPos,
                    Math.min(220, pdf.length - (int) xrefPos), StandardCharsets.US_ASCII);
            String[] lines = xrefBlock.split("\n");
            // lines[0]=xref lines[1]="0 6" lines[2]=free ثم 5 كائنات
            for (int i = 1; i <= 5; i++) {
                String line = lines[2 + i].trim();
                long off = Long.parseLong(line.substring(0, 10));
                String objHead = new String(pdf, (int) off, 8, StandardCharsets.US_ASCII);
                if (!objHead.startsWith(i + " 0 obj")) return false;
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static void writeAscii(ByteArrayOutputStream out, String s) throws IOException {
        out.write(s.getBytes(StandardCharsets.ISO_8859_1));
    }

    /** محوّل Bitmap إلى JpegEncoder مع كاش للنسخ المصغرة. */
    static JpegEncoder bitmapEncoder(final Bitmap src) {
        return new JpegEncoder() {
            private Bitmap scaled;
            private float scaledAt = -1f;

            @Override public byte[] encode(float scale, int quality) throws IOException {
                Bitmap bmp = src;
                if (scale < 0.999f) {
                    if (scaled == null || Math.abs(scaledAt - scale) > 0.001f) {
                        if (scaled != null) scaled.recycle();
                        int w = Math.max(1, Math.round(src.getWidth() * scale));
                        int h = Math.max(1, Math.round(src.getHeight() * scale));
                        scaled = Bitmap.createScaledBitmap(src, w, h, true);
                        scaledAt = scale;
                    }
                    bmp = scaled;
                }
                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                if (!bmp.compress(Bitmap.CompressFormat.JPEG, quality, baos)) {
                    throw new IOException("فشل ترميز JPEG");
                }
                return baos.toByteArray();
            }

            @Override public int baseWidth() { return src.getWidth(); }
            @Override public int baseHeight() { return src.getHeight(); }
        };
    }
}
