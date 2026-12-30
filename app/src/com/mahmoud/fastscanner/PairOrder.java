package com.mahmoud.fastscanner;

import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;

import java.io.File;

/**
 * ترتيب صفحتي «صورتين — فاتورة واحدة»: رأس الفاتورة (بيانات المريض / فاتورة علاج رقم / قرار وزاري)
 * يبقى الأول، والجدول والتوقيعات تبقى التانية. الترتيب من التطبيق، مش من المستخدم.
 */
final class PairOrder {

    private static final String[] HEADER = {
            "فاتورة علاج", "بيانات المريض", "قرار وزاري", "قرار جمهوري", "وزارة الصحة",
            "اسم المريض", "رقم الفاتورة", "التاريخ"
    };
    private static final String[] BODY = {
            "التوقيع", "توقيعات", "الأصناف", "الاصناف", "الكمية", "الكميه",
            "السعر", "الإجمالي", "الاجمالي", "الخصم", "الصافي"
    };
    private static final String[] CONTINUED = {"تابع", "تتمة", "بقية"};

    /** بيرتّب صفحتين لو المستند فيه بالظبط صفحتين. بيرجع true لو اتعمل تبديل. */
    static boolean reorder(Context a, Store.Doc d) {
        if (d == null || d.pages == null || d.pages.size() != 2) return false;
        String t0 = "", t1 = "";
        try {
            t0 = text(a, d, d.pages.get(0));
            t1 = text(a, d, d.pages.get(1));
        } catch (Throwable t) {
            Diag.log("pair", "pair order=as-is reason=selection (ocr fail " + t + ")");
            return false;
        }
        int h0 = hits(t0, HEADER), h1 = hits(t1, HEADER);
        int b0 = hits(t0, BODY), b1 = hits(t1, BODY);
        int c0 = hits(t0, CONTINUED), c1 = hits(t1, CONTINUED);

        boolean swap;
        String reason;
        if (h0 != h1) {                       // رأس الفاتورة هو الحكم الأول
            swap = h1 > h0;
            reason = "header";
        } else if (c0 != c1) {                // ورقة «تابع» بتيجي بعد الأصل
            swap = c0 > c1;
            reason = "pageno";
        } else if (b0 != b1) {                // ورقة الأصناف/التوقيعات هي التانية
            swap = b0 > b1;
            reason = "header";
        } else {
            swap = false;                     // آخر حل: ترتيب اختيار المستخدم زي ما هو
            reason = "selection";
        }
        if (swap) {
            String x = d.pages.get(0);
            d.pages.set(0, d.pages.get(1));
            d.pages.set(1, x);
            d.modified = System.currentTimeMillis();
            try { Store.save(a, d); } catch (Throwable ignored) {}
        }
        Diag.log("pair", "pair order=" + (swap ? "swapped" : "as-is") + " reason=" + reason
                + " header=" + h0 + "/" + h1 + " body=" + b0 + "/" + b1 + " cont=" + c0 + "/" + c1
                + " file=" + (d.name == null ? d.id : d.name));
        return swap;
    }

    private static String text(Context a, Store.Doc d, String pid) {
        Bitmap b = null;
        try {
            File f = Store.origFile(a, d.id, pid);
            if (f == null || !f.exists() || f.length() < 1000) f = Store.procFile(a, d.id, pid);
            if (f == null || !f.exists() || f.length() < 1000) return "";
            b = FolderKit.decodeCapped(f.getAbsolutePath(), 1400);
            if (b == null) return "";
            String raw = PaddleNum.readRaw(a, b);
            return raw == null ? "" : raw;
        } catch (Throwable t) {
            return "";
        } finally {
            try { if (b != null) b.recycle(); } catch (Throwable ignored) {}
        }
    }

    private static int hits(String text, String[] words) {
        if (text == null || text.isEmpty()) return 0;
        String s = text.replace('أ', 'ا').replace('إ', 'ا').replace('آ', 'ا').replace('ة', 'ه');
        int n = 0;
        for (String w : words) {
            String k = w.replace('أ', 'ا').replace('إ', 'ا').replace('ة', 'ه');
            if (s.contains(k)) n++;
        }
        return n;
    }

    private PairOrder() {}
}
