package com.mahmoud.fastscanner;

import android.app.Activity;
import android.content.Context;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/** فولدر قرارات جوه التطبيق: ترتيب، تسمية، وبناء قائمة الملفات للتسلسل. */
final class DecBatch {

    private DecBatch() {}

    static String activeFolder(Context c) {
        return Store.prefs(c).getString("decFolder", "");
    }

    static void setActiveFolder(Context c, String folder) {
        Store.prefs(c).edit().putString("decFolder", folder == null ? "" : folder).apply();
    }

    /** مستندات الفولدر بترتيب التصوير (الأقدم الأول). */
    static List<Store.Doc> docsInFolder(Context c, String folder) {
        List<Store.Doc> out = new ArrayList<Store.Doc>();
        String f = folder == null ? "" : folder;
        for (Store.Doc d : Store.listDocs(c)) {
            if (!f.equals(d.folder == null ? "" : d.folder)) continue;
            if (d.num == null || d.num.isEmpty()) {
                String n0 = numberFromName(d.name == null ? "" : d.name);
                if (!n0.isEmpty()) { d.num = n0; Store.save(c, d); }
            }
            out.add(d);
        }
        Collections.sort(out, new Comparator<Store.Doc>() {
            @Override public int compare(Store.Doc a, Store.Doc b) {
                // ترتيب ثابت: وقت الإنشاء، وأي تعادل يتفصل بالمعرّف.
                // (كان التعادل بيتحل بترتيب "آخر تعديل" فكان بيتقلب بين جولة وجولة)
                int c0 = Long.compare(a.created, b.created);
                if (c0 != 0) return c0;
                String ia = a.id == null ? "" : a.id;
                String ib = b.id == null ? "" : b.id;
                return ia.compareTo(ib);
            }
        });
        return out;
    }

    /** رقم القرار من اسم المستند (لو اتسمّى قبل كده). */
    static String numberFromName(String name) {
        return NumPick.decisionFromName(name == null ? "" : name);
    }

    /** يبني قائمة الملفات للتسلسل: كل مستند → PDF + رقم قرار. */
    static List<SmcFlow.Item> build(Activity a, String folder) {
        List<SmcFlow.Item> items = new ArrayList<SmcFlow.Item>();
        for (Store.Doc d : docsInFolder(a, folder)) {
            String num = numberFromName(d.name);
            // مفيش OCR هنا: الرقم بيتحدد مرة واحدة في «تجهيز الملفات» (مسار Paddle)
            SmcFlow.Item it = new SmcFlow.Item();
            it.docId = d.id;
            it.name = d.name == null ? d.id : d.name;
            it.number = num;
            it.invoice = NumPick.invoiceFromName(it.name);
            try {
                // لو الفولدر اتجهّز، بنستخدم ملف PDF الجاهز (نفس الترتيب ونفس الأرقام)
                File ready = FolderKit.preparedPdfFor(a, folder, d.id);
                if (ready.exists() && ready.length() > 0 && ready.length() <= FolderKit.HARD_BYTES) {
                    it.path = ready.getAbsolutePath();
                    items.add(it);
                    continue;
                }
                File pdf = Exporter.buildPdfCapped(a, d, 1900L * 1024);
                if (pdf != null && pdf.exists()) {
                    if (pdf.length() > 2L * 1024 * 1024) {
                        it.state = "محتاج مراجعة";
                        it.stopAt = "الملف أكبر من 2 ميجا (" + (pdf.length() / 1024) + " ك.ب)";
                        Diag.log("decbatch", "too big " + d.name + " " + pdf.length());
                    } else {
                        it.path = pdf.getAbsolutePath();
                        Diag.log("decbatch", "pdf " + d.name + " " + (pdf.length() / 1024) + " KB");
                    }
                }
            } catch (Throwable t) {
                Diag.log("decbatch", "pdf fail " + t);
            }
            items.add(it);
        }
        return items;
    }
}
