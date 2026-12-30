package com.mahmoud.fastscanner;

import android.app.Activity;
import android.graphics.Bitmap;

/**
 * قراءة رقم القرار وقت التصوير من الصورة الأصلية (قبل أي تصغير أو ضغط).
 * الرقم بيتخزن في المستند (capNum) ويبقى هو المصدر الأول وقت التجهيز؛
 * القراءة من الملف المحفوظ تبقى خطة بديلة بس.
 */
final class CaptureRead {

    private CaptureRead() {}

    /**
     * قراءة متزامنة (بتتنادى من خيط الاستيراد نفسه): بتقرا الصورة الأصلية لو موجودة،
     * وبتحفظ الرقم في المستند مربوط بالصفحة. بترجع الرقم أو "".
     */
    static String readNow(Activity a, String docId, String page, String rawIn) {
        if (a == null || docId == null || page == null || page.isEmpty()) return "";
        Bitmap bmp = null;
        try {
            java.io.File orig = Store.origFile(a, docId, page);
            java.io.File f = (orig != null && orig.exists() && orig.length() > 1000)
                    ? orig : Store.procFile(a, docId, page);
            if (f == null || !f.exists()) return "";
            String raw = rawIn == null ? "" : rawIn;
            if (!raw.isEmpty()) {
                Store.Doc d0 = Store.load(a, docId);
                if (d0 != null) {
                    d0.capNum = raw;
                    d0.capNumPage = page;
                    d0.capNotForm = false;
                    Store.save(a, d0);
                }
                Diag.log("capread", "capture read (raw) doc=" + docId + " page=" + page + " num=" + raw);
                return raw;
            }
            bmp = Img.loadScaled(f, 2400);
            if (bmp == null) return "";
            int w = bmp.getWidth(), h = bmp.getHeight();
            NumRead.Result r = NumRead.scanPage(a, bmp);
            Store.Doc d = Store.load(a, docId);
            if (d == null || r == null) return "";
            if (r.number != null && !r.number.isEmpty()) {
                d.capNum = r.number;
                d.capNumPage = page;
                d.capNotForm = false;
            } else if (r.notForm) {
                d.capNum = "";
                d.capNumPage = page;
                d.capNotForm = true;
            }
            Store.save(a, d);
            Diag.log("capread", "import read doc=" + docId + " page=" + page + " src=" + f.getName()
                    + " w=" + w + "x" + h + " num=" + (d.capNum.isEmpty() ? "—" : d.capNum));
            return d.capNum == null ? "" : d.capNum;
        } catch (Throwable t) {
            Diag.log("capread", "import read fail " + t);
            return "";
        } finally {
            try { if (bmp != null) bmp.recycle(); } catch (Throwable ignored) {}
        }
    }

    /** بيشتغل على خيط خلفي: يقرا الصفحة الأخيرة ويحفظ الرقم في المستند. */
    static void run(final Activity a, final String docId, final String page, final String rawIn) {
        if (a == null || docId == null || page == null || page.isEmpty()) return;
        new Thread(new Runnable() {
            @Override public void run() {
                Bitmap bmp = null;
                try {
                    java.io.File f = Store.procFile(a, docId, page);
                    if (f == null || !f.exists()) return;
                    // الرقم الخام لازم يكون مقروء من نفس الصفحة دي — مفيش أي مصدر تاني
                    String raw = rawIn == null ? "" : rawIn;
                    if (raw != null && !raw.isEmpty()) {
                        Store.Doc d0 = Store.load(a, docId);
                        if (d0 != null) {
                            d0.capNum = raw;
                            d0.capNumPage = page;   // مربوط بالصفحة دي بس
                            d0.capNotForm = false;
                            Store.save(a, d0);
                        }
                        Diag.log("capread", "capture read (raw) doc=" + docId + " num=" + raw);
                        return;
                    }
                    bmp = Img.loadScaled(f, 2400);
                    if (bmp == null) return;
                    NumRead.Result r = NumRead.scanPage(a, bmp);
                    if (r == null) return;
                    Store.Doc d = Store.load(a, docId);
                    if (d == null) return;
                    if (r.number != null && !r.number.isEmpty()) {
                        d.capNum = r.number;
                        d.capNumPage = page;   // قراءة الصفحة دي نفسها
                        d.capNotForm = false;
                    } else if (r.notForm) {
                        d.capNum = "";
                        d.capNumPage = page;
                        d.capNotForm = true;
                    }
                    Store.save(a, d);
                    Diag.log("capread", "capture read doc=" + docId + " page=" + page
                            + " num=" + (d.capNum.isEmpty() ? "—" : d.capNum)
                            + " notForm=" + d.capNotForm);
                } catch (Throwable t) {
                    Diag.log("capread", "capture read fail " + t);
                } finally {
                    try { if (bmp != null) bmp.recycle(); } catch (Throwable ignored) {}
                }
            }
        }, "capread").start();
    }
}
