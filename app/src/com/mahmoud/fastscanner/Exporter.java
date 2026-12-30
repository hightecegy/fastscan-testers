package com.mahmoud.fastscanner;

import android.app.Activity;
import android.content.Context;
import android.content.ContentValues;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.pdf.PdfDocument;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;

/** تصدير PDF وصور إلى التنزيلات ومشاركة. */
final class Exporter {
    private Exporter() {}

    /** A4 بالنقاط: 595×842 · والهامش الموحّد حوالين الصورة. */
    static final float A4_W = 595f, A4_H = 842f, PAGE_MARGIN = 1f;   // ورقة من الحافة للحافة

    /**
     * اتجاه الصفحة يتبع اتجاه النص مش اتجاه التصوير: لو الأسطر رأسية في الصورة
     * بنلف الصورة 90° تبقى مقروءة، وبعدها اتجاه الورقة = نسبة أبعاد المحتوى.
     * @param holder الصورة (بتتغيّر لو اتلفّت)
     * @param srcOrientOut اتجاه المصدر قبل التعديل: 0 رأسي · 1 أفقي
     * @return اتجاه الورقة: 0 رأسي · 1 أفقي
     */
    static int uprightAndOrient(Bitmap[] holder, int[] srcOrientOut) {
        Bitmap bmp = holder[0];
        if (bmp == null) return 0;
        // اتجاه الصفحة = اتجاه الالتقاط: مفيش لف للمحتوى هنا خالص
        int orient = bmp.getWidth() > bmp.getHeight() ? 1 : 0;
        if (srcOrientOut != null) srcOrientOut[0] = orient;
        Diag.log("page", "page: src=" + (orient == 1 ? "landscape" : "portrait")
                + " " + bmp.getWidth() + "x" + bmp.getHeight() + " (no rotation)");
        return orient;
    }

    /** مقاس الورقة بالنقاط حسب اتجاه الملف (كل صفحات الملف بنفس المقاس). */
    private static float[] pageSize(int docOrient) {
        return docOrient == 1 ? new float[]{A4_H, A4_W} : new float[]{A4_W, A4_H};
    }

    /**
     * أطول ضلع للصورة الداخلة في PDF:
     * عالية 3508px (A4 عند 300dpi)، متوسطة 2480، خفيفة 1754.
     */
    private static int maxDimForQuality(int q) {
        return q == 2 ? 3508 : q == 1 ? 2480 : 1754;
    }

    private static int jpegQuality(int q) {
        return q == 2 ? 92 : q == 1 ? 85 : 72;
    }

    /** يبني PDF في ملف مؤقت بالكاش ويرجعه. */
    static File buildPdf(Context a, Store.Doc doc) throws IOException {
        int targetKb = Store.targetKb(a);
        if (targetKb > 0 && doc.pages.size() > 0) {
            File targeted = buildTargetedPdf(a, doc, targetKb);
            if (targeted != null) return targeted;
        }
        int paper = Store.paper(a);
        PdfJpeg.paperLongPts = Store.paperPts(a);
        int quality = Store.quality(a);
        int maxDim = maxDimForQuality(quality);
        PdfDocument pdf = new PdfDocument();
        int pageNum = 1;
        int docOrient = -1;
        for (String page : doc.pages) {
            Bitmap bmp = Img.loadScaled(Store.procFile(a, doc.id, page), maxDim);
            if (bmp == null) continue;
            if (Store.autoUpright(a)) bmp = Img.autoUpright(bmp);
            // اتجاه الصفحة يتبع اتجاه النص، والمقاس ورقة معروفة (A4) بـfit وهامش موحّد
            Bitmap[] holder = {bmp};
            int[] src = new int[1];
            int orient = uprightAndOrient(holder, src);
            bmp = holder[0];
            if (docOrient < 0) docOrient = orient;
            float[] ps = pageSize(docOrient);
            float pw = ps[0], ph = ps[1];
            int ipw = Math.round(pw), iph = Math.round(ph);
            Diag.log("page", "page: orient=" + (docOrient == 1 ? "landscape" : "portrait")
                    + " w=" + ipw + " h=" + iph
                    + " src=" + (src[0] == 1 ? "landscape" : "portrait")
                    + " img=" + bmp.getWidth() + "x" + bmp.getHeight()
                    + " fit=margin" + Math.round(PAGE_MARGIN));
            PdfDocument.PageInfo info = new PdfDocument.PageInfo.Builder(ipw, iph, pageNum++).create();
            PdfDocument.Page pg = pdf.startPage(info);
            Canvas canvas = pg.getCanvas();
            canvas.drawColor(Color.WHITE);
            RectF dst = fitRect(bmp.getWidth(), bmp.getHeight(),
                    PAGE_MARGIN, PAGE_MARGIN, pw - PAGE_MARGIN, ph - PAGE_MARGIN);
            Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
            canvas.drawBitmap(bmp, null, dst, paint);
            pdf.finishPage(pg);
            bmp.recycle();
        }
        File dir = new File(a.getCacheDir(), "shared");
        if (!dir.exists()) dir.mkdirs();
        File out = new File(dir, safeName(doc.name) + ".pdf");
        try (FileOutputStream fos = new FileOutputStream(out)) {
            pdf.writeTo(fos);
        } finally {
            pdf.close();
        }
        return out;
    }

    /**
     * PDF بهدف حجم للملف كله: الميزانية بتتقسم على الصفحات، وكل صفحة بتترمّز بجودة
     * أقل لحد ما تدخل في ميزانيتها. البناء بيحصل على خيط الخلفية (المستدعي مسؤول).
     */
    /** PDF بحد أقصى للبايتات (الموقع بيقبل 2 ميجا) — بيقلل الجودة/الأبعاد لحد ما يدخل. */
    /** أقل دقة مقبولة للصفحة المحفوظة (الضلع الأطول) — تحتها الأرقام مستحيل تتقري. */
    static final int MIN_LONG_SIDE = 1500;

    static File buildPdfCapped(Context a, Store.Doc doc, long maxBytes) throws IOException {
        int capKb = (int) Math.max(120, (maxBytes - 60 * 1024) / 1024);
        File f = buildTargetedPdf(a, doc, capKb);
        if (f != null && f.length() <= maxBytes) return f;
        File f2 = buildTargetedPdf(a, doc, Math.max(90, capKb / 2));
        if (f2 != null && (f == null || f2.length() < f.length())) return f2;
        return f;
    }

    static File buildTargetedPdf(Context a, Store.Doc doc, int targetKb) throws IOException {
        int n = doc.pages.size();
        long totalBudget = (long) targetKb * 1024;
        long perPage = Math.max(8000, (long) (totalBudget * 0.90 / n));
        PdfJpeg.paperLongPts = Store.paperPts(a);
        int maxDim = maxDimForQuality(Store.quality(a));
        java.util.List<byte[]> jpgs = new java.util.ArrayList<>();
        java.util.List<int[]> dims = new java.util.ArrayList<>();
        int docOrient = -1;
        for (String page : doc.pages) {
            Bitmap bmp = Img.loadScaled(Store.procFile(a, doc.id, page), maxDim);
            if (bmp == null) continue;
            if (Store.autoUpright(a)) bmp = Img.autoUpright(bmp);
            Bitmap[] holder = {bmp};
            int[] src = new int[1];
            int orient = uprightAndOrient(holder, src);
            bmp = holder[0];
            if (docOrient < 0) docOrient = orient;
            float[] ps = pageSize(docOrient);
            Diag.log("page", "page: orient=" + (docOrient == 1 ? "landscape" : "portrait")
                    + " w=" + Math.round(ps[0]) + " h=" + Math.round(ps[1])
                    + " src=" + (src[0] == 1 ? "landscape" : "portrait")
                    + " img=" + bmp.getWidth() + "x" + bmp.getHeight()
                    + " fit=margin" + Math.round(PAGE_MARGIN));
            // جودة أولًا، وبعدين أبعاد — لحد ما الصفحة تدخل في ميزانيتها
            byte[] best = null;
            int outW = bmp.getWidth(), outH = bmp.getHeight();
            float[] scales = {1f, 0.85f, 0.7f, 0.55f, 0.45f, 0.35f, 0.30f};
            int longSide = Math.max(bmp.getWidth(), bmp.getHeight());
            boolean belowFloor = false;
            for (int si = 0; si < scales.length && (best == null || best.length > perPage); si++) {
                // أرضية دقة (أفضلية مش حاكم): نفضل فوق 1500 بكسل، لكن سقف حجم الملف بيكسب في الآخر
                if (!belowFloor && scales[si] < 1f && longSide * scales[si] < MIN_LONG_SIDE
                        && longSide >= MIN_LONG_SIDE) continue;
                Bitmap cand = bmp;
                if (scales[si] < 1f) {
                    int w = Math.max(1, Math.round(bmp.getWidth() * scales[si]));
                    int h = Math.max(1, Math.round(bmp.getHeight() * scales[si]));
                    cand = Bitmap.createScaledBitmap(bmp, w, h, true);
                }
                for (int q : new int[]{92, 85, 75, 65, 55, 45}) {
                    java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
                    cand.compress(Bitmap.CompressFormat.JPEG, q, bos);
                    byte[] cur = bos.toByteArray();
                    if (best == null || cur.length < best.length) {
                        best = cur;
                        outW = cand.getWidth();
                        outH = cand.getHeight();
                    }
                    if (cur.length <= perPage) {
                        best = cur; outW = cand.getWidth(); outH = cand.getHeight();
                        Diag.log("page", "page: q=" + q + " bytes=" + cur.length + " budget=" + perPage);
                        break;
                    }
                }
                if (cand != bmp) cand.recycle();
            }
            if (best != null && best.length > perPage && longSide >= MIN_LONG_SIDE) {
                // سقف الحجم بيكسب: ننزل تحت الأرضية بس بالجودة الأدنى
                belowFloor = true;
                for (int si = 0; si < scales.length; si++) {
                    if (scales[si] < 1f && longSide * scales[si] >= MIN_LONG_SIDE) continue;
                    Bitmap cand = bmp;
                    if (scales[si] < 1f) {
                        int w = Math.max(1, Math.round(bmp.getWidth() * scales[si]));
                        int h = Math.max(1, Math.round(bmp.getHeight() * scales[si]));
                        cand = Bitmap.createScaledBitmap(bmp, w, h, true);
                    }
                    for (int q : new int[]{65, 55, 45}) {
                        java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
                        cand.compress(Bitmap.CompressFormat.JPEG, q, bos);
                        byte[] cur = bos.toByteArray();
                        if (cur.length < best.length) { best = cur; outW = cand.getWidth(); outH = cand.getHeight(); }
                        if (cur.length <= perPage) break;
                    }
                    if (cand != bmp) cand.recycle();
                    if (best.length <= perPage) break;
                }
                Diag.log("page", "page: cap wins → out=" + outW + "x" + outH + " (" + best.length + "B)");
            }
            dims.add(new int[]{outW, outH});
            Diag.log("page", "page: out=" + outW + "x" + outH + " budget=" + perPage + "B");
            jpgs.add(best);
            bmp.recycle();
        }
        if (jpgs.isEmpty()) return null;
        int k = jpgs.size();
        byte[][] arr = jpgs.toArray(new byte[k][]);
        int[] ws = new int[k], hs = new int[k];
        for (int i = 0; i < k; i++) { ws[i] = dims.get(i)[0]; hs[i] = dims.get(i)[1]; }
        float[] ps = pageSize(docOrient < 0 ? 0 : docOrient);
        byte[] pdf = PdfMulti.multiFixed(arr, ws, hs, ps[0], ps[1], PAGE_MARGIN);
        File dir = new File(a.getCacheDir(), "shared");
        if (!dir.exists()) dir.mkdirs();
        File out = new File(dir, safeName(doc.name) + ".pdf");
        FileOutputStream fos = new FileOutputStream(out);
        fos.write(pdf);
        fos.close();
        return out;
    }

    private static RectF fitRect(int bw, int bh, float l, float t, float r, float b) {
        float scale = Math.min((r - l) / bw, (b - t) / bh);
        float w = bw * scale, h = bh * scale;
        float x = l + ((r - l) - w) / 2f;
        float y = t + ((b - t) - h) / 2f;
        return new RectF(x, y, x + w, y + h);
    }

    static String safeName(String name) {
        String s = name == null ? "Scanak" : name.trim().replaceAll("[\\\\/:*?\"<>|]", "_");
        return s.isEmpty() ? "Scanak" : s;
    }

    /** حفظ ملف في التنزيلات/FastScanner وإرجاع وصفه للمستخدم. */
    static String saveToDownloads(Context a, File src, String displayName, String mime) throws IOException {
        return saveToDownloads(a, src, displayName, mime, "");
    }

    /** نفس الحفظ لكن داخل مجلد فرعي باسم مجلد المستند (التنزيلات/FastScanner/&lt;المجلد&gt;). */
    static String saveToDownloads(Context a, File src, String displayName, String mime,
                                  String subfolder) throws IOException {
        String rel = Environment.DIRECTORY_DOWNLOADS + "/FastScanner";
        String safeSub = subfolder == null ? "" : safeName(subfolder);
        if (!safeSub.isEmpty()) rel = rel + "/" + safeSub;
        if (Build.VERSION.SDK_INT >= 29) {
            ContentValues cv = new ContentValues();
            cv.put(MediaStore.Downloads.DISPLAY_NAME, displayName);
            cv.put(MediaStore.Downloads.MIME_TYPE, mime);
            cv.put(MediaStore.Downloads.RELATIVE_PATH, rel);
            cv.put(MediaStore.Downloads.IS_PENDING, 1);
            Uri uri = a.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
            if (uri == null) throw new IOException("تعذر إنشاء ملف في التنزيلات");
            try (OutputStream out = a.getContentResolver().openOutputStream(uri);
                 java.io.FileInputStream in = new java.io.FileInputStream(src)) {
                copy(in, out);
            }
            cv.clear();
            cv.put(MediaStore.Downloads.IS_PENDING, 0);
            a.getContentResolver().update(uri, cv, null, null);
            return rel + "/" + displayName;
        }
        File dir = new File(Environment.getExternalStoragePublicDirectory(
                Environment.DIRECTORY_DOWNLOADS), "FastScanner" + (safeSub.isEmpty() ? "" : "/" + safeSub));
        if (!dir.exists()) dir.mkdirs();
        File dst = new File(dir, displayName);
        try (java.io.FileInputStream in = new java.io.FileInputStream(src);
             FileOutputStream out = new FileOutputStream(dst)) {
            copy(in, out);
        }
        return dst.getAbsolutePath();
    }

    static String savePageImage(Context a, Store.Doc doc, String page) throws IOException {
        Bitmap bmp = Img.loadScaled(Store.procFile(a, doc.id, page),
                maxDimForQuality(Store.quality(a)));
        if (bmp == null) throw new IOException("تعذر قراءة الصفحة");
        File dir = new File(a.getCacheDir(), "shared");
        if (!dir.exists()) dir.mkdirs();
        String name = safeName(doc.name) + "-" + (doc.pages.indexOf(page) + 1) + ".jpg";
        File tmp = new File(dir, name);
        Img.saveJpeg(bmp, tmp, jpegQuality(Store.quality(a)));
        bmp.recycle();
        return saveToDownloads(a, tmp, name, "image/jpeg", doc.folder);
    }

    /** نسخ الملف لمجلد المشاركة وإرجاع content:// يقرأه أي تطبيق/WebView. */
    static Uri sharedUri(File f) throws java.io.IOException {
        File dir = new File(f.getParentFile() == null ? "/" : f.getParentFile().getAbsolutePath());
        // نضمن إن الملف جوه cache/shared
        return Uri.parse("content://com.mahmoud.fastscanner.files/shared/" + Uri.encode(f.getName()));
    }

    static void shareFile(Context a, File f, String mime, String title) {
        Uri uri = Uri.parse("content://com.mahmoud.fastscanner.files/shared/" + Uri.encode(f.getName()));
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType(mime);
        send.putExtra(Intent.EXTRA_STREAM, uri);
        send.putExtra(Intent.EXTRA_SUBJECT, title);
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        a.startActivity(Intent.createChooser(send, title));
    }

    private static void copy(java.io.InputStream in, OutputStream out) throws IOException {
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
    }
}
