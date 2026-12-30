package com.mahmoud.fastscanner;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.pdf.PdfRenderer;
import android.os.ParcelFileDescriptor;

import java.io.File;

/**
 * مصغّرة أول صفحة لكل ملف: بتتولد من نسخة التحليل الصغيرة (420px) اللي بتتعمل أصلًا وقت المعالجة،
 * بتتحفظ JPEG صغير (~15 كيلو) جنب الملف، وقائمة الفولدر بتقرا الملف المخزّن على طول (مفيش رسم PDF).
 */
final class Thumbs {

    static final int W = 220;   // عرض المصغّرة المحفوظة — ~15-18 كيلو
    static final int Q = 72;

    private Thumbs() {}

    static File file(Context c, String docId) {
        return new File(Store.docDir(c, docId), "thumb.jpg");
    }

    static void invalidate(Context c, String docId) {
        try {
            File f = file(c, docId);
            if (f.exists()) f.delete();
        } catch (Throwable ignored) {}
    }

    /** وقت المعالجة (خيط خلفي): تصغير نسخة التحليل 420px وحفظها. أول صفحة بس. */
    static void saveFrom(Context c, String docId, Bitmap small420) {
        if (c == null || docId == null || small420 == null) return;
        try {
            int w = Math.min(W, small420.getWidth());
            int h = Math.max(1, Math.round(small420.getHeight() * (float) w / small420.getWidth()));
            Bitmap small = Bitmap.createScaledBitmap(small420, w, h, true);
            File f = file(c, docId);
            Img.saveJpeg(small, f, Q);
            if (small != small420) small.recycle();
            Diag.log("thumb", "saved doc=" + docId + " " + w + "x" + h + " " + (f.length() / 1024) + "KB");
        } catch (Throwable t) {
            Diag.log("thumb", "save fail " + t);
        }
    }

    /**
     * ملف من غير مصغّرة (قديم، أو مستورد، أو توليده فشل): تتولد مرة واحدة في الخلفية.
     * المصدر: أول صفحة معالجة → لو مفيش، أول صفحة من PDF المصدر. خيط خلفي بس، ملف واحد في المرة.
     */
    /** يعيد بناء المصغّرة من صفحة المستند نفسها (مش من أي صورة مشتركة). */
    static boolean rebuild(Context c, String docId) {
        try {
            Store.Doc d = Store.load(c, docId);
            if (d == null || d.pages == null || d.pages.isEmpty()) return false;
            File pf = Store.procFile(c, docId, d.pages.get(0));
            if (!pf.exists()) return false;
            Bitmap src = decode(pf, 420);
            if (src == null) return false;
            saveFrom(c, docId, src);
            src.recycle();
            Diag.log("thumb", "rebuild doc=" + docId + " from " + pf.getName());
            return true;
        } catch (Throwable t) {
            Diag.log("thumb", "rebuild fail " + t);
            return false;
        }
    }

    static boolean ensure(Context c, Store.Doc d) {
        if (c == null || d == null) return false;
        File f = file(c, d.id);
        if (f.exists() && f.length() > 0) {
            // قديمة أو مش من نفس الصفحة؟ نعيد بنائها من صفحة المستند
            try {
                if (d.pages != null && !d.pages.isEmpty()) {
                    File pf = Store.procFile(c, d.id, d.pages.get(0));
                    if (pf.exists() && pf.lastModified() > f.lastModified() + 1000) {
                        Diag.log("thumb", "stale doc=" + d.id + " → rebuild");
                        if (rebuild(c, d.id)) return true;
                    }
                }
            } catch (Throwable ignored) {}
            return true;
        }
        synchronized (Thumbs.class) {
            if (f.exists() && f.length() > 0) return true;
            Bitmap src = null;
            for (int i = 0; i < d.pages.size() && src == null; i++) {
                File pf = Store.procFile(c, d.id, d.pages.get(i));
                if (!pf.exists()) continue;
                src = decode(pf, 420);
                if (src != null) Diag.log("thumb", "src=proc doc=" + d.id + " page=" + d.pages.get(i));
            }
            if (src == null) {
                File sp = FolderKit.srcPdf(c, d);
                if (sp.exists() && sp.length() > 1000) {
                    src = pdfFirstPage(sp);
                    if (src != null) Diag.log("thumb", "src=pdf doc=" + d.id + " " + sp.getName());
                }
            }
            if (src == null) {
                Diag.log("thumb", "no source doc=" + d.id + " pages=" + d.pages.size()
                        + " name=" + d.name + " srcPdf=" + FolderKit.srcPdf(c, d).exists());
                return false;
            }
            saveFrom(c, d.id, src);
            src.recycle();
            return f.exists() && f.length() > 0;
        }
    }

    /** أول صفحة من PDF (خلفية بس — مش وقت فتح القائمة على الـUI thread). */
    private static Bitmap pdfFirstPage(File pdf) {
        ParcelFileDescriptor pfd = null;
        PdfRenderer r = null;
        try {
            pfd = ParcelFileDescriptor.open(pdf, ParcelFileDescriptor.MODE_READ_ONLY);
            r = new PdfRenderer(pfd);
            if (r.getPageCount() < 1) return null;
            PdfRenderer.Page pg = r.openPage(0);
            int w = 420;
            int h = Math.max(1, pg.getHeight() * w / Math.max(1, pg.getWidth()));
            Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            bmp.eraseColor(0xFFFFFFFF);
            pg.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
            pg.close();
            return bmp;
        } catch (Throwable t) {
            Diag.log("thumb", "pdf page fail " + t);
            return null;
        } finally {
            try { if (r != null) r.close(); } catch (Throwable ignored) {}
            try { if (pfd != null) pfd.close(); } catch (Throwable ignored) {}
        }
    }

    /** قائمة الفولدر: قراءة الملف المخزّن بس. */
    static Bitmap load(Context c, String docId) {
        try {
            File f = file(c, docId);
            if (!f.exists() || f.length() == 0) return null;
            return decode(f, W);
        } catch (Throwable t) {
            return null;
        }
    }

    private static Bitmap decode(File f, int maxW) {
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(f.getAbsolutePath(), o);
            int sample = 1;
            while (o.outWidth / (sample * 2) >= maxW) sample *= 2;
            BitmapFactory.Options o2 = new BitmapFactory.Options();
            o2.inSampleSize = sample;
            o2.inPreferredConfig = Bitmap.Config.RGB_565;
            return BitmapFactory.decodeFile(f.getAbsolutePath(), o2);
        } catch (Throwable t) {
            return null;
        }
    }
}
