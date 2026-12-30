package com.mahmoud.fastscanner;

import android.content.Context;
import android.os.Environment;

import java.io.File;
import java.io.FileOutputStream;
import java.util.List;

/** تصدير نتيجة الملفات كـCSV (UTF-8 + BOM عشان إكسل يقرا العربي). */
public final class CsvOut {

    private CsvOut() {}

    /** يبني CSV ويرجعه كملف في cache/shared باسم واضح، ومسار التنزيلات لو اتحفظ. */
    public static String saveToDownloads(android.app.Activity a, String folder, List<SmcFlow.Item> items) throws Exception {
        StringBuilder sb = new StringBuilder();
        sb.append('\uFEFF');
        sb.append("اسم الملف,رقم القرار,رقم الفاتورة,الحالة,ملف قبل,ملف اتحط,إرسال,حفظ,إقفال,الخطوة بعد الرفع,خطوة الوقف,رسالة الموقع,الخطوات الناجحة,الصف,صفوف فاضية متاحة\n");
        for (SmcFlow.Item it : items) {
            sb.append(csv(it.name)).append(',').append(csv(it.number)).append(',')
              .append(csv(it.invoice)).append(',').append(csv(it.state)).append(',')
              .append(it.hadFile ? "كان موجود" : "لأ").append(',').append(it.fileIn ? "اتحط" : "لأ").append(',')
              .append(it.sent ? "تم" : "لأ").append(',').append(it.saved ? "تم" : "لأ").append(',')
              .append(it.closed ? "تم" : "لأ").append(',')
              .append(csv(it.afterUpload)).append(',')
              .append(csv(it.stopAt)).append(',').append(csv(it.siteMsg)).append(',')
              .append(csv(join(it.okSteps))).append(',')
              .append(it.rowNo > 0 ? String.valueOf(it.rowNo) : "—").append(',')
              .append(it.emptyRows > 0 ? String.valueOf(it.emptyRows) : "—").append('\n');
        }
        String stamp = new java.text.SimpleDateFormat("yyyy-MM-dd - HH-mm", java.util.Locale.US)
                .format(new java.util.Date());
        String fname = "نتيجة الرفع - " + (folder == null || folder.isEmpty() ? "Scanak" : folder)
                + " - " + stamp + ".csv";
        File dir = new File(a.getCacheDir(), "shared");
        if (!dir.exists()) dir.mkdirs();
        File tmp = new File(dir, fname.replaceAll("[^\\p{L}\\p{N}._ -]", "_"));
        byte[] data = sb.toString().getBytes("UTF-8");
        FileOutputStream fos = new FileOutputStream(tmp);
        fos.write(data);
        fos.close();
        Diag.log("csv", "csv: cache=" + tmp.getAbsolutePath() + " bytes=" + data.length);
        String path = "";
        try {
            path = Exporter.saveToDownloads(a, tmp, tmp.getName(), "text/csv", folder);
            Diag.log("csv", "csv: path=" + path + " bytes=" + data.length);
        } catch (Throwable t) {
            Diag.log("csv", "csv: download save fail " + t);
        }
        lastFile = tmp;
        return path;
    }

    /** آخر ملف CSV (للمشاركة). */
    public static File lastFile = null;

    /** توافق قديم: يبني الملف في cache/shared ويرجعه. */
    public static File export(Context c, List<SmcFlow.Item> items) {
        try {
            StringBuilder sb = new StringBuilder();
            sb.append('\uFEFF');
            sb.append("اسم الملف,رقم القرار,رقم الفاتورة,الحالة,ملف قبل,ملف اتحط,إرسال,حفظ,إقفال,الخطوة بعد الرفع,خطوة الوقف,رسالة الموقع,الخطوات الناجحة,الصف,صفوف فاضية متاحة\n");
            for (SmcFlow.Item it : items) {
                sb.append(csv(it.name)).append(',').append(csv(it.number)).append(',')
                  .append(csv(it.invoice)).append(',').append(csv(it.state)).append(',')
                  .append(it.hadFile ? "كان موجود" : "لأ").append(',').append(it.fileIn ? "اتحط" : "لأ").append(',')
              .append(it.sent ? "تم" : "لأ").append(',').append(it.saved ? "تم" : "لأ").append(',')
              .append(it.closed ? "تم" : "لأ").append(',')
              .append(csv(it.afterUpload)).append(',')
                  .append(csv(it.stopAt)).append(',').append(csv(it.siteMsg)).append(',')
                  .append(csv(join(it.okSteps))).append(',')
              .append(it.rowNo > 0 ? String.valueOf(it.rowNo) : "—").append(',')
              .append(it.emptyRows > 0 ? String.valueOf(it.emptyRows) : "—").append('\n');
            }
            String stamp = new java.text.SimpleDateFormat("yyyyMMdd-HHmm", java.util.Locale.US)
                    .format(new java.util.Date());
            File dir = new File(c.getCacheDir(), "shared");
            if (!dir.exists()) dir.mkdirs();
            File out = new File(dir, "Scanak-decisions-" + stamp + ".csv");
            FileOutputStream fos = new FileOutputStream(out);
            fos.write(sb.toString().getBytes("UTF-8"));
            fos.close();
            lastFile = out;
            Diag.log("csv", "csv: path=" + out.getAbsolutePath() + " bytes=" + out.length());
            return out;
        } catch (Throwable t) {
            Diag.log("csv", "csv fail " + t);
            return null;
        }
    }

    private static String join(List<String> parts) {
        if (parts == null) return "";
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            if (sb.length() > 0) sb.append(" | ");
            sb.append(p);
        }
        return sb.toString();
    }

    private static String csv(String v) {
        if (v == null) return "";
        return v.replace("\n", " ").replace(",", "،");
    }
}
