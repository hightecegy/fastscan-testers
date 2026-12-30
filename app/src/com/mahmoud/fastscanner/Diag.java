package com.mahmoud.fastscanner;

import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.Locale;

/**
 * سجل تشخيص داخلي: أزمنة المراحل والأخطاء ومعلومات الجهاز — من غير أي بيانات شخصية
 * (مفيش صور، مفيش مسارات ملفات، مفيش محتوى صفحات). بيتكتب في الذاكرة على طول،
 * وبيتصدّر لملف بس لما المستخدم يضغط الزرار.
 */
final class Diag {

    static final int MAX_LINES = 500;
    private static final ArrayDeque<String> RING = new ArrayDeque<>();
    private static final Object LOCK = new Object();
    private static final SimpleDateFormat HMS =
            new SimpleDateFormat("HH:mm:ss.SSS", Locale.US);

    private Diag() {}

    /** علامة نسخة الكود تظهر في أول السجل. */
    static final String BUILD_TAG = "3.00 model=lcnet100 onnx=yes crop=gate0.65+inset0.02 noupscale magnet-lines magic=2.95";

    static void log(String tag, String msg) {
        String line;
        synchronized (LOCK) {
            line = HMS.format(new Date()) + " [" + tag + "] " + msg;
            RING.addLast(line);
            while (RING.size() > MAX_LINES) RING.removeFirst();
        }
    }

    /** زمن مرحلة واحدة. */
    static void stage(String name, long ms) {
        log("stage", name + " = " + ms + "ms");
    }

    /** خطأ مختصر: نوعه + أول ٣ أسطر من الـstack. */
    static void error(String where, Throwable t) {
        if (t == null) return;
        StringBuilder sb = new StringBuilder();
        sb.append(where).append(": ").append(t.getClass().getSimpleName());
        if (t.getMessage() != null) sb.append(" (").append(t.getMessage()).append(")");
        StackTraceElement[] st = t.getStackTrace();
        for (int i = 0; i < st.length && i < 3; i++) {
            sb.append(" @ ").append(st[i].getMethodName())
              .append(":").append(st[i].getLineNumber());
        }
        log("error", sb.toString());
    }

    /** أخطاء المعالجة: بتتحفظ في قائمة منفصلة ما بتتشالش مع دورة السجل (آخر ١٥). */
    private static final ArrayDeque<String> ERRORS = new ArrayDeque<>();

    /**
     * فشل مرحلة معالجة: بيتسجل بمكدس مختصر وبيفضل في السجل حتى لو الـring اتلف.
     * الشكل: page: FAILED stage=… ex=<class>: <msg>
     */
    static void fail(String stage, Throwable t) {
        String head = "page: FAILED stage=" + (stage == null ? "-" : stage);
        if (t != null) {
            head = head + " ex=" + t.getClass().getName();
            if (t.getMessage() != null) head = head + ": " + brief(t.getMessage(), 160);
        }
        log("page", head);
        if (t != null) {
            StringBuilder sb = new StringBuilder("page: stack");
            StackTraceElement[] st = t.getStackTrace();
            for (int i = 0; i < st.length && i < 6; i++) {
                String cn = st[i].getClassName();
                cn = cn.substring(cn.lastIndexOf('.') + 1);
                sb.append(" @ ").append(cn).append('.').append(st[i].getMethodName())
                  .append(':').append(st[i].getLineNumber());
            }
            log("page", sb.toString());
            Throwable c = t.getCause();
            if (c != null && c != t) {
                log("page", "page: cause=" + c.getClass().getName()
                        + (c.getMessage() == null ? "" : ": " + brief(c.getMessage(), 120)));
            }
        }
        synchronized (LOCK) {
            ERRORS.addLast(HMS.format(new Date()) + " " + head);
            while (ERRORS.size() > 15) ERRORS.removeFirst();
        }
    }

    /** الذاكرة الفعلية: المستخدم + المتاح (مش freeMemory اللي بيتخض بالـgarbage). */
    static void heap(String where) {
        Runtime r = Runtime.getRuntime();
        long max = r.maxMemory() / (1024 * 1024);
        long used = (r.totalMemory() - r.freeMemory()) / (1024 * 1024);
        log("heap", where + " used=" + used + "MB avail=" + (max - used) + "MB");
    }

    private static String brief(String s, int max) {
        String one = s.replace('\n', ' ');
        return one.length() <= max ? one : one.substring(0, max) + "…";
    }

    /** رأس السجل: الجهاز + التطبيق + الإعدادات الفعّالة. */
    static String dump(Context c) {
        StringBuilder sb = new StringBuilder();
        sb.append("Scanak diagnostics — ").append(BUILD_TAG).append("\n");
        sb.append("time: ").append(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
                .format(new Date())).append("\n");
        sb.append("device: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append("\n");
        sb.append("android: ").append(Build.VERSION.RELEASE)
          .append(" (sdk ").append(Build.VERSION.SDK_INT).append(")\n");
        try {
            sb.append("app: ").append(c.getPackageManager()
                    .getPackageInfo(c.getPackageName(), 0).versionName)
              .append(" (").append(c.getPackageManager()
                    .getPackageInfo(c.getPackageName(), 0).versionCode).append(")\n");
        } catch (Throwable ignored) {
        }
        Runtime r = Runtime.getRuntime();
        sb.append("heap: max=").append(r.maxMemory() / (1024 * 1024)).append("MB used=")
          .append((r.totalMemory() - r.freeMemory()) / (1024 * 1024)).append("MB avail=")
          .append((r.maxMemory() - (r.totalMemory() - r.freeMemory())) / (1024 * 1024)).append("MB\n");
        try {
            sb.append("settings: quality=").append(Store.quality(c))
              .append(" sens=").append(Store.captureSens(c))
              .append(" filter=").append(Store.filter(c))
              .append(" targetKb=").append(Store.targetKb(c))
              .append(" paper=").append(Store.paper(c))
              .append("\n");
        } catch (Throwable ignored) {
        }
        synchronized (LOCK) {
            if (!ERRORS.isEmpty()) {
                sb.append("---- errors (last ").append(ERRORS.size()).append(") ----\n");
                for (String e : ERRORS) sb.append(e).append('\n');
            }
            sb.append("---- log (last ").append(MAX_LINES).append(") ----\n");
            for (String s : RING) sb.append(s).append('\n');
        }
        return sb.toString();
    }

    /** نسخة آمنة للمشاركة: أرقام واستثناءات بس — أي نص عربي (أسماء/فواتير) بيتشال. */
    static String safeDump(Context c) {
        StringBuilder sb = new StringBuilder();
        sb.append("Scanak log — ").append(BUILD_TAG).append("\n");
        sb.append("time: ").append(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
                .format(new Date())).append("\n");
        sb.append("device: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append("\n");
        sb.append("android: ").append(Build.VERSION.RELEASE).append("\n");
        try {
            sb.append("app: ").append(c.getPackageManager()
                    .getPackageInfo(c.getPackageName(), 0).versionName)
              .append(" (").append(c.getPackageManager()
                    .getPackageInfo(c.getPackageName(), 0).versionCode).append(")\n");
        } catch (Throwable ignored) {}
        Runtime r = Runtime.getRuntime();
        sb.append("heap: max=").append(r.maxMemory() / (1024 * 1024)).append("MB free=")
          .append(r.freeMemory() / (1024 * 1024)).append("MB\n----\n");
        java.util.ArrayList<String> lines = new java.util.ArrayList<String>();
        synchronized (LOCK) {
            for (String l : RING) lines.add(l);
        }
        int from = Math.max(0, lines.size() - 100);
        for (int i = from; i < lines.size(); i++) sb.append(scrub(lines.get(i))).append('\n');
        return sb.toString();
    }

    /** يشيل أي نص عربي (أسماء/تشخيص/نص فاتورة) ويسيب الأرقام والاستثناءات. */
    static String scrub(String line) {
        if (line == null) return "";
        // السطور اللي فيها نص مقروء من الفواتير بس هي اللي تتنقّى
        boolean ocr = line.contains("lineJoined") || line.contains("raw=") || line.contains("paddle")
                || line.contains("numread") || line.contains("prepare") || line.contains("L0=")
                || line.contains("L1=") || line.contains("L2=") || line.contains("L3=")
                || line.contains("L4=") || line.contains("L5=") || line.contains("L6=") || line.contains("L7=");
        if (!ocr) return line;
        String t = line.replaceAll("[\u0600-\u06FF][\u0600-\u06FF\\s]{2,}[\u0600-\u06FF]", "<نص>");
        return t;
    }

    /** يكتب الملف في Downloads/Scanak ويرجع المسار الظاهر للمستخدم. */
    static String export(Context c) throws Exception {
        String name = "diagnostics-" + new SimpleDateFormat("yyyy-MM-dd_HH-mm", Locale.US)
                .format(new Date()) + ".txt";
        byte[] bytes = dump(c).getBytes("UTF-8");
        if (Build.VERSION.SDK_INT >= 29) {
            ContentValues cv = new ContentValues();
            cv.put(MediaStore.Downloads.DISPLAY_NAME, name);
            cv.put(MediaStore.Downloads.MIME_TYPE, "text/plain");
            cv.put(MediaStore.Downloads.RELATIVE_PATH, "Download/FastScanner");
            cv.put(MediaStore.Downloads.IS_PENDING, 1);
            Uri uri = c.getContentResolver().insert(
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
            if (uri == null) throw new Exception("تعذر إنشاء الملف في التنزيلات");
            OutputStream out = c.getContentResolver().openOutputStream(uri);
            if (out == null) throw new Exception("تعذر فتح الملف للكتابة");
            out.write(bytes);
            out.flush();
            out.close();
            cv.clear();
            cv.put(MediaStore.Downloads.IS_PENDING, 0);
            c.getContentResolver().update(uri, cv, null, null);
            return "Downloads/FastScanner/" + name;
        }
        File dir = new File(Environment.getExternalStoragePublicDirectory(
                Environment.DIRECTORY_DOWNLOADS), "FastScanner");
        if (!dir.exists() && !dir.mkdirs()) throw new Exception("تعذر إنشاء فولدر FastScanner");
        File f = new File(dir, name);
        FileOutputStream fos = new FileOutputStream(f);
        fos.write(bytes);
        fos.close();
        return "Downloads/FastScanner/" + name;
    }

    /** الـstack الكامل (كل الإطارات + الأسباب) — بيتقسم لأسطر عشان يبان كله في التصدير. */
    static void stack(String where, Throwable t) {
        if (t == null) return;
        int depth = 0;
        Throwable cur = t;
        while (cur != null && depth < 4) {
            log(where, (depth == 0 ? "" : "cause: ") + cur.getClass().getName()
                    + (cur.getMessage() == null ? "" : ": " + cur.getMessage()));
            StackTraceElement[] st = cur.getStackTrace();
            for (int i = 0; i < st.length && i < 24; i++) {
                log(where, "  at " + st[i].getClassName() + "." + st[i].getMethodName()
                        + "(" + st[i].getFileName() + ":" + st[i].getLineNumber() + ")");
            }
            if (st.length > 24) log(where, "  … " + (st.length - 24) + " more");
            cur = cur.getCause();
            depth++;
        }
    }

    /** أول إطار مفيد في الـstack (اسم الكلاس.الدالة:السطر) — بيتعرض في الرسالة. */
    static String topFrame(Throwable t) {
        if (t == null) return "";
        StackTraceElement[] st = t.getStackTrace();
        for (StackTraceElement e : st) {
            String c = e.getClassName();
            if (c.startsWith("com.mahmoud.fastscanner") || c.startsWith("com.google")) {
                return c + "." + e.getMethodName() + ":" + e.getLineNumber();
            }
        }
        return st.length > 0 ? st[0].getClassName() + "." + st[0].getMethodName() + ":" + st[0].getLineNumber() : "";
    }
}
