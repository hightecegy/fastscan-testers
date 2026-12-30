package com.mahmoud.fastscanner;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * جلسات مسح بطريقة الناتج المطلوبة: فولدر باسم يختاره المستخدم داخل
 * التنزيلات/FastScanner، وكل صورة تتحول فورًا في الخلفية إلى PDF منفصل
 * برقم تسلسلي (1.pdf، 2.pdf، ...) بحجم مستهدف قابل للتحكم.
 *
 * قوة برمجية: حجز الرقم ذريًا ومحفوظ قبل المعالجة، طابور خلفي متسلسل
 * واحد لا يحجب الكاميرا، حالة كل مهمة محفوظة على القرص، استكمال تلقائي
 * للمهام المعلقة عند فتح التطبيق، إعادة محاولة للفاشل، ولا تُحذف الصورة
 * الأصلية قبل نجاح PDF.
 */
final class Sessions {
    private Sessions() {}

    static final String PENDING = "pending";
    static final String CAPTURING = "capturing";
    static final String PROCESSING = "processing";
    static final String DONE = "done";
    static final String FAILED = "failed";

    interface Listener { void onSessionsChanged(); }
    static volatile Listener listener;

    private static final Object LOCK = new Object();
    private static ExecutorService executor;
    private static final Set<String> queued = new HashSet<>();

    static final class Session {
        String id;
        String name;
        long created;
        long modified;
        int nextNumber = 1;
        int doneCount;
        long totalBytes;
        int lastNumber;
        long lastSize;
        boolean lastWithin = true;
    }

    static final class Job {
        String sessionId;
        int number;
        String status = PENDING;
        int attempts;
        long size;
        int quality;
        int width;
        int height;
        boolean within = true;
        String error = "";
        String uri = "";
        long updated;
    }

    // ---------- مسارات وحفظ حالة ----------
    private static File sessionsDir(Context c) {
        File d = new File(c.getFilesDir(), "sessions");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    private static File sessionDir(Context c, String id) {
        File d = new File(sessionsDir(c), id);
        if (!d.exists()) d.mkdirs();
        return d;
    }

    static File origFile(Context c, String id, int number) {
        File d = new File(sessionDir(c, id), "pages");
        if (!d.exists()) d.mkdirs();
        return new File(d, number + "_orig.jpg");
    }

    static File procFile(Context c, String id, int number) {
        File d = new File(sessionDir(c, id), "pages");
        if (!d.exists()) d.mkdirs();
        return new File(d, number + "_proc.jpg");
    }


    /** يحذف الجلسة بالكامل: سجل الجلسة + الصور المؤقتة + ملفات PDF في التنزيلات/FastScanner/<الاسم>. */
    static int deleteSession(Context c, String id) {
        Session s = loadSession(c, id);
        int removed = 0;
        if (s != null) {
            String rel = relativePath(s.name);
            String relSlash = rel.endsWith("/") ? rel : rel + "/";
            try {
                android.content.ContentResolver cr = c.getContentResolver();
                removed = cr.delete(MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                        MediaStore.Downloads.RELATIVE_PATH + " IN (?,?)",
                        new String[]{rel, relSlash});
            } catch (Exception ignored) {
                // لو MediaStore رفض، بنكمل حذف السجل ونبلّغ المستخدم بالعدد
            }
        }
        deleteTree(new File(sessionsDir(c), id));
        return removed;
    }

    private static void deleteTree(File f) {
        if (f == null || !f.exists()) return;
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) deleteTree(k);
        f.delete();
    }

    private static File jobFile(Context c, String id, int number) {
        File d = new File(sessionDir(c, id), "jobs");
        if (!d.exists()) d.mkdirs();
        return new File(d, number + ".properties");
    }

    private static void storeProps(File f, Properties p) {
        File tmp = new File(f.getParentFile(), f.getName() + ".tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            p.store(out, "Scanak");
            out.getFD().sync();
        } catch (IOException ignored) {
        }
        if (!tmp.renameTo(f)) {
            try (FileOutputStream out = new FileOutputStream(f)) {
                p.store(out, "Scanak");
            } catch (IOException ignored) {
            }
            tmp.delete();
        }
    }

    private static Properties loadProps(File f) {
        if (!f.exists()) return null;
        Properties p = new Properties();
        try (FileInputStream in = new FileInputStream(f)) {
            p.load(in);
            return p;
        } catch (IOException e) {
            return null;
        }
    }

    private static long parseLong(String s, long def) {
        try { return Long.parseLong(s); } catch (Exception e) { return def; }
    }

    private static int parseInt(String s, int def) {
        try { return Integer.parseInt(s); } catch (Exception e) { return def; }
    }

    static String sanitizeFolderName(String name) {
        String s = name == null ? "" : name.trim()
                .replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", " ")
                .replaceAll("\\s+", " ").trim();
        while (s.startsWith(".") || s.startsWith(" ")) s = s.substring(1).trim();
        while (s.endsWith(".") || s.endsWith(" ")) s = s.substring(0, s.length() - 1).trim();
        if (s.length() > 60) s = s.substring(0, 60).trim();
        return s;
    }

    // ---------- جلسات ----------
    static Session createSession(Context c, String rawName) {
        String name = sanitizeFolderName(rawName);
        if (name.isEmpty()) {
            name = "Scanak " + new SimpleDateFormat("yyyy-MM-dd HH-mm", Locale.US)
                    .format(new Date());
        }
        Session s = new Session();
        s.id = "ses" + System.currentTimeMillis();
        s.name = name;
        s.created = System.currentTimeMillis();
        s.modified = s.created;
        // لو الفولدر موجود أصلًا في التنزيلات وفيه ملفات مرقمة، كمّل بعد آخر رقم
        int existingMax = scanExistingMaxNumber(c, name);
        s.nextNumber = existingMax + 1;
        synchronized (LOCK) {
            saveSession(c, s);
        }
        // إنشاء الفولدر فعليًا في التنزيلات عبر ملف سجل الجلسة (في الخلفية)
        final Context app = c.getApplicationContext();
        final String id = s.id;
        executor().submit(new Runnable() {
            @Override public void run() {
                Session cur = loadSession(app, id);
                if (cur != null) writeSessionLog(app, cur);
                notifyListener();
            }
        });
        return s;
    }

    static List<Session> listSessions(Context c) {
        List<Session> out = new ArrayList<>();
        File[] dirs = sessionsDir(c).listFiles();
        if (dirs != null) {
            for (File dir : dirs) {
                if (!dir.isDirectory()) continue;
                Session s = loadSession(c, dir.getName());
                if (s != null) out.add(s);
            }
        }
        Collections.sort(out, new Comparator<Session>() {
            @Override public int compare(Session a, Session b) {
                return Long.compare(b.modified, a.modified);
            }
        });
        return out;
    }

    static Session loadSession(Context c, String id) {
        Properties p = loadProps(new File(sessionDir(c, id), "meta.properties"));
        if (p == null) return null;
        Session s = new Session();
        s.id = id;
        s.name = p.getProperty("name", "جلسة");
        s.created = parseLong(p.getProperty("created"), 0);
        s.modified = parseLong(p.getProperty("modified"), s.created);
        s.nextNumber = Math.max(1, parseInt(p.getProperty("nextNumber"), 1));
        s.doneCount = parseInt(p.getProperty("doneCount"), 0);
        s.totalBytes = parseLong(p.getProperty("totalBytes"), 0);
        s.lastNumber = parseInt(p.getProperty("lastNumber"), 0);
        s.lastSize = parseLong(p.getProperty("lastSize"), 0);
        s.lastWithin = !"0".equals(p.getProperty("lastWithin", "1"));
        return s;
    }

    private static void saveSession(Context c, Session s) {
        s.modified = System.currentTimeMillis();
        Properties p = new Properties();
        p.setProperty("name", s.name);
        p.setProperty("created", String.valueOf(s.created));
        p.setProperty("modified", String.valueOf(s.modified));
        p.setProperty("nextNumber", String.valueOf(s.nextNumber));
        p.setProperty("doneCount", String.valueOf(s.doneCount));
        p.setProperty("totalBytes", String.valueOf(s.totalBytes));
        p.setProperty("lastNumber", String.valueOf(s.lastNumber));
        p.setProperty("lastSize", String.valueOf(s.lastSize));
        p.setProperty("lastWithin", s.lastWithin ? "1" : "0");
        storeProps(new File(sessionDir(c, s.id), "meta.properties"), p);
    }

    // ---------- مهام ----------
    static List<Job> listJobs(Context c, String sessionId) {
        List<Job> out = new ArrayList<>();
        File dir = new File(sessionDir(c, sessionId), "jobs");
        File[] files = dir.listFiles();
        if (files != null) {
            for (File f : files) {
                if (!f.getName().endsWith(".properties")) continue;
                try {
                    int n = Integer.parseInt(
                            f.getName().substring(0, f.getName().length() - 11));
                    Job j = loadJob(c, sessionId, n);
                    if (j != null) out.add(j);
                } catch (NumberFormatException ignored) {
                }
            }
        }
        Collections.sort(out, new Comparator<Job>() {
            @Override public int compare(Job a, Job b) {
                return Integer.compare(a.number, b.number);
            }
        });
        return out;
    }

    private static Job loadJob(Context c, String sessionId, int number) {
        Properties p = loadProps(jobFile(c, sessionId, number));
        if (p == null) return null;
        Job j = new Job();
        j.sessionId = sessionId;
        j.number = number;
        j.status = p.getProperty("status", PENDING);
        j.attempts = parseInt(p.getProperty("attempts"), 0);
        j.size = parseLong(p.getProperty("size"), 0);
        j.quality = parseInt(p.getProperty("quality"), 0);
        j.width = parseInt(p.getProperty("width"), 0);
        j.height = parseInt(p.getProperty("height"), 0);
        j.within = !"0".equals(p.getProperty("within", "1"));
        j.error = p.getProperty("error", "");
        j.uri = p.getProperty("uri", "");
        j.updated = parseLong(p.getProperty("updated"), 0);
        return j;
    }

    private static void saveJob(Context c, Job j) {
        j.updated = System.currentTimeMillis();
        Properties p = new Properties();
        p.setProperty("status", j.status);
        p.setProperty("attempts", String.valueOf(j.attempts));
        p.setProperty("size", String.valueOf(j.size));
        p.setProperty("quality", String.valueOf(j.quality));
        p.setProperty("width", String.valueOf(j.width));
        p.setProperty("height", String.valueOf(j.height));
        p.setProperty("within", j.within ? "1" : "0");
        p.setProperty("error", j.error == null ? "" : j.error);
        p.setProperty("uri", j.uri == null ? "" : j.uri);
        p.setProperty("updated", String.valueOf(j.updated));
        storeProps(jobFile(c, j.sessionId, j.number), p);
    }

    /**
     * حجز الرقم التسلسلي التالي ذريًا وحفظه قبل أي معالجة،
     * حتى لا يتكرر ولا يضيع عند إغلاق التطبيق.
     */
    static int reserveNumber(Context c, String sessionId) {
        synchronized (LOCK) {
            Session s = loadSession(c, sessionId);
            if (s == null) return -1;
            int n = s.nextNumber;
            s.nextNumber = n + 1;
            saveSession(c, s);
            Job j = new Job();
            j.sessionId = sessionId;
            j.number = n;
            j.status = CAPTURING;
            saveJob(c, j);
            return n;
        }
    }

    /** الصورة جاهزة على القرص: حوّل المهمة لمعلقة وادفعها لطابور المعالجة. */
    static void markReady(Context c, String sessionId, int number) {
        synchronized (LOCK) {
            Job j = loadJob(c, sessionId, number);
            if (j == null) return;
            j.status = PENDING;
            j.error = "";
            saveJob(c, j);
        }
        submit(c, sessionId, number);
        notifyListener();
    }

    static void markCaptureFailed(Context c, String sessionId, int number, String error) {
        synchronized (LOCK) {
            Job j = loadJob(c, sessionId, number);
            if (j == null) return;
            j.status = FAILED;
            j.error = error;
            saveJob(c, j);
        }
        notifyListener();
    }

    private static synchronized ExecutorService executor() {
        if (executor == null) {
            executor = Executors.newSingleThreadExecutor();
        }
        return executor;
    }

    /** كام مهمة في الطابور دلوقتي (للتشخيص على الشاشة) */
    static int queueDepth() {
        synchronized (queued) { return queued.size(); }
    }

    private static void submit(Context c, final String sessionId, final int number) {
        final Context app = c.getApplicationContext();
        final String key = sessionId + ":" + number;
        synchronized (queued) {
            if (queued.contains(key)) return;
            queued.add(key);
        }
        executor().submit(new Runnable() {
            @Override public void run() {
                try {
                    processJob(app, sessionId, number);
                } finally {
                    synchronized (queued) {
                        queued.remove(key);
                    }
                }
            }
        });
    }

    /** استكمال المهام المعلقة/المنقطعة عند فتح التطبيق. */
    static void resumeAll(Context c) {
        for (Session s : listSessions(c)) {
            for (Job j : listJobs(c, s.id)) {
                if (DONE.equals(j.status)) continue;
                boolean hasSource = procFile(c, s.id, j.number).exists()
                        || origFile(c, s.id, j.number).exists();
                if (!hasSource) {
                    if (!FAILED.equals(j.status)) {
                        markCaptureFailed(c, s.id, j.number,
                                "انقطع الالتقاط قبل حفظ الصورة — أعد تصوير الصفحة");
                    }
                    continue;
                }
                if (FAILED.equals(j.status) && j.attempts >= 3) continue;
                synchronized (LOCK) {
                    Job cur = loadJob(c, s.id, j.number);
                    if (cur != null && !DONE.equals(cur.status)) {
                        cur.status = PENDING;
                        saveJob(c, cur);
                    }
                }
                submit(c, s.id, j.number);
            }
        }
    }

    static void retryFailed(Context c, String sessionId) {
        for (Job j : listJobs(c, sessionId)) {
            if (!FAILED.equals(j.status)) continue;
            boolean hasSource = procFile(c, sessionId, j.number).exists()
                    || origFile(c, sessionId, j.number).exists();
            if (!hasSource) continue;
            synchronized (LOCK) {
                Job cur = loadJob(c, sessionId, j.number);
                if (cur != null) {
                    cur.status = PENDING;
                    cur.attempts = 0;
                    cur.error = "";
                    saveJob(c, cur);
                }
            }
            submit(c, sessionId, j.number);
        }
        notifyListener();
    }

    static int[] statusCounts(Context c, String sessionId) {
        int done = 0, pending = 0, failed = 0;
        for (Job j : listJobs(c, sessionId)) {
            if (DONE.equals(j.status)) done++;
            else if (FAILED.equals(j.status)) failed++;
            else pending++;
        }
        return new int[]{done, pending, failed};
    }

    private static void notifyListener() {
        Listener l = listener;
        if (l != null) {
            try { l.onSessionsChanged(); } catch (Exception ignored) {}
        }
    }

    // ---------- معالجة صفحة واحدة ----------
    private static void processJob(Context c, String sessionId, int number) {
        Job job;
        Session session;
        synchronized (LOCK) {
            job = loadJob(c, sessionId, number);
            session = loadSession(c, sessionId);
            if (job == null || session == null || DONE.equals(job.status)) return;
            job.status = PROCESSING;
            job.attempts++;
            saveJob(c, job);
        }
        notifyListener();
        File tmpPdf = null;
        long pdfT0 = System.currentTimeMillis();
        try {
            File proc = procFile(c, sessionId, number);
            File orig = origFile(c, sessionId, number);
            if (!proc.exists() && orig.exists()) {
                // استكمال بعد انقطاع: عالج من الأصل (اقتصاص + فلتر افتراضي)
                Bitmap full = Img.loadScaled(orig, 1600);
                if (full == null) throw new IOException("تعذر قراءة الصورة الأصلية");
                float[] detected = Img.detectCorners(full, Store.cropMarginPct(c) / 100.0);
                Bitmap cropped;
                if (detected != null) {
                    float[] px = new float[8];
                    for (int i = 0; i < 4; i++) {
                        px[i * 2] = detected[i * 2] * full.getWidth();
                        px[i * 2 + 1] = detected[i * 2 + 1] * full.getHeight();
                    }
                    cropped = Img.warpPerspective(full, px);
                } else {
                    float[] cal = Store.calibration(c);
                    cropped = Img.cropFractions(full, cal[0], cal[1], cal[2], cal[3]);
                }
                Bitmap processed = Img.applyFilter(cropped, Store.filter(c), 0, 0);
                Img.saveJpeg(processed, proc, 92);
                processed.recycle();
                full.recycle();
            }
            if (!proc.exists()) throw new IOException("الصورة غير موجودة على الجهاز");

            Bitmap bmp = Img.loadScaled(proc, 1600);
            if (bmp == null) throw new IOException("تعذر قراءة الصفحة المعالجة");
            // اتجاه النص بيتظبط دايمًا (مش محتاج إعداد): صفحة مصورة بالعرض لازم ترجع طولية
            Bitmap uprightBmp = Img.upright(bmp);
            if (uprightBmp != null && uprightBmp != bmp) bmp = uprightBmp;
            int targetKb = Store.targetKb(c);
            PdfJpeg.Result result = PdfJpeg.encodeToTarget(
                    PdfJpeg.bitmapEncoder(bmp), targetKb <= 0 ? 0 : targetKb * 1024L);
            bmp.recycle();
            if (result == null || result.pdf == null) throw new IOException("فشل بناء PDF");
            if (!PdfJpeg.verify(result.pdf)) {
                throw new IOException("PDF الناتج غير سليم بنيويًا، لم يُحفظ");
            }

            // ملف مؤقت ثم نقل للتنزيلات، مع تنظيفه دائمًا
            File tmpDir = new File(c.getCacheDir(), "session-pdf");
            if (!tmpDir.exists()) tmpDir.mkdirs();
            tmpPdf = new File(tmpDir, sessionId + "-" + number + ".pdf");
            try (FileOutputStream out = new FileOutputStream(tmpPdf)) {
                out.write(result.pdf);
                out.getFD().sync();
            }
            long pdfMs = System.currentTimeMillis() - pdfT0;
            Diag.stage("pdf_build", pdfMs);
            Diag.log("pdf", "page " + number + " size=" + (result.pdf.length / 1024) + "KB");
            String uri = saveToSessionFolder(c, session.name, number + ".pdf",
                    "application/pdf", result.pdf);

            synchronized (LOCK) {
                job = loadJob(c, sessionId, number);
                job.status = DONE;
                job.size = result.size();
                job.quality = result.quality;
                job.width = result.width;
                job.height = result.height;
                job.within = result.withinTarget;
                job.error = result.withinTarget ? ""
                        : "الحجم أكبر من الهدف رغم أقل جودة/أبعاد مقبولة";
                job.uri = uri;
                saveJob(c, job);
                refreshSessionStats(c, sessionId, number, result);
            }
            // نجاح مؤكد: احذف الأصل الكبير وأبقِ مصغرة للمعاينة
            orig.delete();
            Bitmap thumb = Img.loadScaled(proc, 700);
            if (thumb != null) {
                Img.saveJpeg(thumb, proc, 80);
                thumb.recycle();
            }
            Session cur = loadSession(c, sessionId);
            if (cur != null) writeSessionLog(c, cur);
        } catch (Exception e) {
            synchronized (LOCK) {
                job = loadJob(c, sessionId, number);
                if (job != null) {
                    job.status = FAILED;
                    job.error = arabicError(e);
                    saveJob(c, job);
                }
            }
            Session cur = loadSession(c, sessionId);
            if (cur != null) writeSessionLog(c, cur);
        } finally {
            if (tmpPdf != null) tmpPdf.delete();
            notifyListener();
        }
    }

    private static void refreshSessionStats(Context c, String sessionId,
                                            int lastNumber, PdfJpeg.Result result) {
        Session s = loadSession(c, sessionId);
        if (s == null) return;
        int done = 0;
        long total = 0;
        for (Job j : listJobs(c, sessionId)) {
            if (DONE.equals(j.status)) {
                done++;
                total += j.size;
            }
        }
        s.doneCount = done;
        s.totalBytes = total;
        s.lastNumber = lastNumber;
        s.lastSize = result.size();
        s.lastWithin = result.withinTarget;
        saveSession(c, s);
    }

    private static String arabicError(Exception e) {
        String m = e.getMessage() == null ? "" : e.getMessage();
        String low = m.toLowerCase(Locale.US);
        if (low.contains("no space") || low.contains("enospc")
                || low.contains("quota") || low.contains("insufficient")) {
            return "مساحة التخزين ممتلئة — حرّر مساحة ثم أعد المحاولة";
        }
        if (e instanceof SecurityException || low.contains("permission")) {
            return "رفض النظام الحفظ في التنزيلات — راجع صلاحيات التطبيق ثم أعد المحاولة";
        }
        if (low.contains("mediastore") || low.contains("insert")) {
            return "تعذر إنشاء الملف في التنزيلات — أعد المحاولة";
        }
        return m.isEmpty() ? "فشلت المعالجة لسبب غير معروف — أعد المحاولة" : m;
    }

    // ---------- التنزيلات/FastScanner/<فولدر الجلسة> ----------
    private static String relativePath(String folder) {
        return Environment.DIRECTORY_DOWNLOADS + "/FastScanner/" + folder;
    }

    private static int scanExistingMaxNumber(Context c, String folder) {
        int max = 0;
        if (Build.VERSION.SDK_INT >= 29) {
            String rel = relativePath(folder);
            Cursor cur = null;
            try {
                cur = c.getContentResolver().query(
                        MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                        new String[]{MediaStore.Downloads.DISPLAY_NAME},
                        MediaStore.Downloads.RELATIVE_PATH + " IN (?,?)",
                        new String[]{rel, rel + "/"}, null);
                if (cur != null) {
                    while (cur.moveToNext()) {
                        String name = cur.getString(0);
                        if (name != null && name.matches("\\d+\\.pdf")) {
                            max = Math.max(max, Integer.parseInt(
                                    name.substring(0, name.length() - 4)));
                        }
                    }
                }
            } catch (Exception ignored) {
            } finally {
                if (cur != null) cur.close();
            }
        } else {
            File dir = new File(Environment.getExternalStoragePublicDirectory(
                    Environment.DIRECTORY_DOWNLOADS), "FastScanner/" + folder);
            File[] files = dir.listFiles();
            if (files != null) {
                for (File f : files) {
                    if (f.getName().matches("\\d+\\.pdf")) {
                        max = Math.max(max, Integer.parseInt(
                                f.getName().substring(0, f.getName().length() - 4)));
                    }
                }
            }
        }
        return max;
    }

    /** يحذف أي ملف بنفس الاسم داخل فولدر الجلسة حتى لا يظهر «1 (1).pdf». */
    private static void deleteExistingInFolder(Context c, String folder, String displayName) {
        if (Build.VERSION.SDK_INT < 29) return;
        String rel = relativePath(folder);
        Cursor cur = null;
        try {
            cur = c.getContentResolver().query(
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    new String[]{MediaStore.Downloads._ID},
                    MediaStore.Downloads.RELATIVE_PATH + " IN (?,?) AND "
                            + MediaStore.Downloads.DISPLAY_NAME + "=?",
                    new String[]{rel, rel + "/", displayName}, null);
            if (cur != null) {
                while (cur.moveToNext()) {
                    Uri uri = Uri.withAppendedPath(
                            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                            String.valueOf(cur.getLong(0)));
                    try { c.getContentResolver().delete(uri, null, null); }
                    catch (Exception ignored) {}
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (cur != null) cur.close();
        }
    }

    static String saveToSessionFolder(Context c, String folder, String displayName,
                                      String mime, byte[] bytes) throws IOException {
        if (Build.VERSION.SDK_INT >= 29) {
            deleteExistingInFolder(c, folder, displayName);
            ContentValues cv = new ContentValues();
            cv.put(MediaStore.Downloads.DISPLAY_NAME, displayName);
            cv.put(MediaStore.Downloads.MIME_TYPE, mime);
            cv.put(MediaStore.Downloads.RELATIVE_PATH, relativePath(folder));
            cv.put(MediaStore.Downloads.IS_PENDING, 1);
            Uri uri = c.getContentResolver().insert(
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
            if (uri == null) throw new IOException("MediaStore insert failed");
            try (OutputStream out = c.getContentResolver().openOutputStream(uri)) {
                if (out == null) throw new IOException("تعذر فتح ملف التنزيلات للكتابة");
                out.write(bytes);
                out.flush();
            } catch (IOException e) {
                try { c.getContentResolver().delete(uri, null, null); }
                catch (Exception ignored) {}
                throw e;
            }
            cv.clear();
            cv.put(MediaStore.Downloads.IS_PENDING, 0);
            c.getContentResolver().update(uri, cv, null, null);
            return uri.toString();
        }
        File dir = new File(Environment.getExternalStoragePublicDirectory(
                Environment.DIRECTORY_DOWNLOADS), "FastScanner/" + folder);
        if (!dir.exists() && !dir.mkdirs()) {
            throw new IOException("تعذر إنشاء فولدر الجلسة في التنزيلات");
        }
        File dst = new File(dir, displayName);
        try (FileOutputStream out = new FileOutputStream(dst)) {
            out.write(bytes);
            out.getFD().sync();
        }
        return Uri.fromFile(dst).toString();
    }

    /** سجل جلسة نصي داخل فولدرها؛ وجوده ينشئ الفولدر فعليًا من البداية. */
    static void writeSessionLog(Context c, Session s) {
        try {
            List<Job> jobs = listJobs(c, s.id);
            int[] counts = statusCounts(c, s.id);
            StringBuilder sb = new StringBuilder();
            sb.append("Scanak — سجل جلسة: ").append(s.name).append('\n');
            sb.append("بدأت: ").append(new SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.US)
                    .format(new Date(s.created))).append('\n');
            sb.append("الملفات الجاهزة: ").append(counts[0])
                    .append("  •  قيد المعالجة: ").append(counts[1])
                    .append("  •  فشل: ").append(counts[2]).append('\n');
            sb.append("الحجم الكلي: ").append(formatSize(s.totalBytes));
            if (counts[0] > 0) {
                sb.append("  •  المتوسط: ").append(formatSize(s.totalBytes / counts[0]));
            }
            sb.append("\nالرقم التالي: ").append(s.nextNumber).append("\n\n");
            for (Job j : jobs) {
                sb.append(j.number).append(".pdf — ");
                if (DONE.equals(j.status)) {
                    sb.append(formatSize(j.size)).append("  •  جودة JPEG ")
                            .append(j.quality).append("  •  ")
                            .append(j.width).append('x').append(j.height);
                    if (!j.within) sb.append("  •  أكبر من الهدف");
                } else if (FAILED.equals(j.status)) {
                    sb.append("فشل: ").append(j.error);
                } else {
                    sb.append("قيد المعالجة");
                }
                sb.append('\n');
            }
            saveToSessionFolder(c, s.name, "سجل الجلسة.txt", "text/plain",
                    sb.toString().getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) {
            // السجل مساعد؛ فشله لا يوقف المسح
        }
    }

    static String formatSize(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) {
            return String.format(Locale.US, "%.0f KB", bytes / 1024f);
        }
        return String.format(Locale.US, "%.2f MB", bytes / (1024f * 1024f));
    }

    static String formatTarget(int targetKb) {
        if (targetKb <= 0) return "بدون حد";
        if (targetKb < 1024) return targetKb + " KB";
        return String.format(Locale.US, "%.2f MB", targetKb / 1024f);
    }
}
