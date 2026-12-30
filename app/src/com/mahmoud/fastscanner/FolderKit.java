package com.mahmoud.fastscanner;

import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.pdf.PdfRenderer;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import com.google.android.gms.tasks.OnFailureListener;
import com.google.android.gms.tasks.OnSuccessListener;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.Text;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.latin.TextRecognizerOptions;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** أنواع فولدرات القرارات + استيراد + تجهيز ملفات PDF صفحة واحدة. */
final class FolderKit {

    static final String KIND_PDF = "pdf";
    static final String KIND_IMAGES = "images";
    static final String KIND_PAIRS = "pairs";

    static final long MAX_BYTES = 1900L * 1024;   // هامش تحت 2 ميجا
    static final long HARD_BYTES = 2L * 1024 * 1024;

    private FolderKit() {}

    // ---------- النوع ----------

    static String kind(Context c, String folder) {
        return Store.prefs(c).getString("folderKind_" + folder, KIND_IMAGES);
    }

    static void setKind(Context c, String folder, String kind) {
        Store.prefs(c).edit().putString("folderKind_" + folder, kind).apply();
    }

    static String kindLabel(String kind) {
        if (KIND_PDF.equals(kind)) return "فولدر PDF";
        if (KIND_PAIRS.equals(kind)) return "فولدر صورتين";
        return "فولدر صور";
    }

    /** كاميرا الفولدر: app أو google. */
    static String camera(Context c, String folder) {
        return Store.prefs(c).getString("folderCam_" + folder, "app");
    }

    static void setCamera(Context c, String folder, String cam) {
        Store.prefs(c).edit().putString("folderCam_" + folder, cam).apply();
    }

    /** مجلد ملفات PDF الجاهزة (filesDir مش cache — عشان متتمسحش). */
    static File outDir(Context c, String folder) {
        File d = new File(new File(c.getFilesDir(), "dec"), safe(folder));
        if (!d.exists()) d.mkdirs();
        return d;
    }

    /**
     * PDF التجهيز مربوط بالمستند نفسه (docId) — مش بالـserial.
     * السبب: الـserial بيتحسب من الترتيب وبيتغيّر بعد أي حذف/إعادة ترقيم،
     * فكان PDF مستند يبقى باسم سيريال ملف تاني ويتقرا مكانه.
     */
    static File preparedPdfFor(Context c, String folder, String docId) {
        String base = (docId == null || docId.isEmpty()) ? "none" : docId;
        return new File(outDir(c, folder), base + ".pdf");
    }

    static String safe(String s) {
        return s == null ? "folder" : s.replaceAll("[^\\p{L}\\p{N}._-]", "_");
    }

    static File srcPdf(Context c, Store.Doc d) {
        return new File(Store.docDir(c, d.id), "src.pdf");
    }

    // ---------- الاستيراد ----------

    /** استيراد PDF بس: تجاهل الصور/غير المدعوم، تجاهل الفاضي، ومنع نفس الملف مرتين. */
    static int importPdfs(Context a, String folder, List<Uri> uris) {
        int n = 0;
        StringBuilder accepted = new StringBuilder(), skipped = new StringBuilder();
        java.util.Set<String> seen = new java.util.HashSet<String>();
        for (Uri u : uris) {
            try {
                String name = displayName(a, u, "invoice.pdf");
                String mime = "";
                try { mime = String.valueOf(a.getContentResolver().getType(u)); } catch (Throwable ignored) {}
                boolean isPdf = name.toLowerCase().endsWith(".pdf") || mime.contains("pdf");
                if (!isPdf) { if (skipped.length() > 0) skipped.append(','); skipped.append(name); continue; }
                long size = -1;
                try {
                    android.content.res.AssetFileDescriptor afd = a.getContentResolver().openAssetFileDescriptor(u, "r");
                    if (afd != null) { size = afd.getLength(); afd.close(); }
                } catch (Throwable ignored) {}
                if (size >= 0 && size < 5000) { if (skipped.length() > 0) skipped.append(','); skipped.append(name + "(small)"); continue; }
                String key = name.toLowerCase() + "|" + size;
                if (!seen.add(key)) { if (skipped.length() > 0) skipped.append(','); skipped.append(name + "(dup)"); continue; }
                int idx = DecBatch.docsInFolder(a, folder).size() + 1;
                Store.Doc d = Store.createDoc(a, DecNames.serial(idx), folder);
                d.srcName = name;
                if (KIND_PAIRS.equals(kind(a, folder)) && addPdfPageAsImage(a, d, u)) {
                    // وضع «صورتين»: كل PDF بيتحول لصفحة، والملف اللي بعده يكمّل عليه
                } else {
                    copy(a, u, srcPdf(a, d));
                }
                d.modified = System.currentTimeMillis();
                Store.save(a, d);
                n++;
                if (accepted.length() > 0) accepted.append(',');
                accepted.append(name);
            } catch (Throwable t) { Diag.log("folderkit", "import pdf fail " + t); }
        }
        Diag.log("import", "import: got=" + uris.size() + " accepted=[" + accepted + "] skipped=[" + skipped + "]");
        return n;
    }

    /** وضع «صورتين»: أول صفحة من الـPDF تتحول صورة صفحة، ولو آخر مستند ناقصه ورقة نكمّل عليه. */
    static boolean addPdfPageAsImage(Context a, Store.Doc d, Uri u) {
        android.os.ParcelFileDescriptor pfd = null;
        PdfRenderer r = null;
        try {
            List<Store.Doc> docs = DecBatch.docsInFolder(a, d.folder);
            Store.Doc target = d;
            Store.Doc last = docs.isEmpty() ? null : docs.get(docs.size() - 1);
            if (last != null && last.pages.size() == 1 && !last.id.equals(d.id)) {
                target = last;
                Store.deleteDoc(a, d.id);
            }
            pfd = a.getContentResolver().openFileDescriptor(u, "r");
            if (pfd == null) return false;
            r = new PdfRenderer(pfd);
            if (r.getPageCount() < 1) return false;
            PdfRenderer.Page pg = r.openPage(0);
            int w = 1600;
            int h = Math.max(1, pg.getHeight() * w / Math.max(1, pg.getWidth()));
            Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            bmp.eraseColor(0xFFFFFFFF);
            pg.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT);
            pg.close();
            String pid = "p" + (target.pages.size() + 1);
            Img.saveJpeg(bmp, Store.procFile(a, target.id, pid), 92);
            Img.saveJpeg(bmp, Store.origFile(a, target.id, pid), 92);
            bmp.recycle();
            target.pages.add(pid);
            target.modified = System.currentTimeMillis();
            Store.save(a, target);
            Diag.log("pair", "pair: added page " + pid + " to " + target.name + " pages=" + target.pages.size());
            return true;
        } catch (Throwable t) {
            Diag.log("pair", "pair add fail " + t);
            return false;
        } finally {
            try { if (r != null) r.close(); } catch (Throwable ignored) {}
            try { if (pfd != null) pfd.close(); } catch (Throwable ignored) {}
        }
    }

    static int importImages(Context a, String folder, List<Uri> uris, boolean pairs) {
        int n = 0;
        Store.Doc cur = null;
        for (int i = 0; i < uris.size(); i++) {
            Uri u = uris.get(i);
            try {
                boolean startNew = !pairs || cur == null || cur.pages.size() >= 2;
                if (startNew) {
                    cur = Store.createDoc(a, "Scan_" + String.format(Locale.US, "%04d", 9000 + i), folder);
                    cur.pages.clear();
                }
                String page = "p" + (cur.pages.size() + 1);
                File orig = Store.origFile(a, cur.id, page);
                copy(a, u, orig);
                File proc = Store.procFile(a, cur.id, page);
                if (!proc.exists()) copy(a, u, proc);
                cur.pages.add(page);
                cur.modified = System.currentTimeMillis();
                Store.save(a, cur);
                if (startNew) n++;
            } catch (Throwable t) { Diag.log("folderkit", "import img fail " + t); }
        }
        return n;
    }

    static String displayName(Context c, Uri u, String def) {
        try {
            android.database.Cursor cur = c.getContentResolver()
                    .query(u, new String[]{android.provider.OpenableColumns.DISPLAY_NAME}, null, null, null);
            if (cur != null) {
                try {
                    if (cur.moveToFirst()) {
                        String s = cur.getString(0);
                        if (s != null && !s.isEmpty()) return s;
                    }
                } finally { cur.close(); }
            }
        } catch (Throwable ignored) {}
        String last = u.getLastPathSegment();
        return last == null ? def : last;
    }

    private static void copy(Context c, Uri u, File dst) throws Exception {
        InputStream in = c.getContentResolver().openInputStream(u);
        if (in == null) throw new Exception("مفيش قراءة للملف");
        FileOutputStream out = new FileOutputStream(dst);
        byte[] buf = new byte[16384];
        int r;
        while ((r = in.read(buf)) > 0) out.write(buf, 0, r);
        out.close();
        in.close();
    }

    // ---------- التجهيز ----------

    static final class Prepared {
        String docId = "";
        String name = "";
        String number = "";
        String state = "جاهز";
        String reason = "";
        File pdf;
    }

    interface Progress { void step(int i, int n, String msg); }

    /** إلغاء التجهيز من الإشعار أو من الشاشة — بيتفحص عند كل ملف. */
    static volatile boolean cancelPrepare = false;

    /** يمشي على كل ملف: رقم القرار → ترقيم → PDF صفحة واحدة ≤2 ميجا. */
    static List<Prepared> prepare(Context a, String folder, Progress p) {
        List<Store.Doc> docs = DecBatch.docsInFolder(a, folder);
        List<Prepared> out = new ArrayList<Prepared>();
        String kind = kind(a, folder);
        // قبل التجهيز: امسح بس الـPDF اليتيم اللي الـserial بتاعه مش موجود في ملفات الفولدر الحالية
        cleanOrphanPrepared(a, folder, docs);
        int i = 0;
        java.util.HashSet<String> usedNums = new java.util.HashSet<String>();
        // مين شايل كل رقم في الدفعة (للتوضيح على كارت الملف المحجوب)
        java.util.HashMap<String, String> holders = new java.util.HashMap<String, String>();
        for (Store.Doc d : docs) {
            i++;
            if (cancelPrepare) {
                Diag.log("prep", "cancel at " + i + "/" + docs.size());
                break;
            }
            if (p != null) p.step(i, docs.size(), d.name == null ? d.id : d.name);
            // تحرير الذاكرة بين الملفات — الـheap ما ينزلش تحت 40MB
            try {
                Runtime rt = Runtime.getRuntime();
                long freeMb = (rt.maxMemory() - (rt.totalMemory() - rt.freeMemory())) / (1024 * 1024);
                if (freeMb < 60) System.gc();
                rt = Runtime.getRuntime();
                Diag.log("mem", "after file " + i + " free="
                        + ((rt.maxMemory() - (rt.totalMemory() - rt.freeMemory())) / (1024 * 1024)) + "MB");
            } catch (Throwable ignored) {}
            Prepared pr = new Prepared();
            pr.docId = d.id;
            // النوع ٣: التطبيق هو اللي يرتب الصفحتين قبل أي قراءة أو PDF
            if (KIND_PAIRS.equals(kind) && d.pages.size() == 2) {
                try { PairOrder.reorder(a, d); } catch (Throwable ignored) {}
            }
            String num = DecBatch.numberFromName(d.name == null ? "" : d.name);
            String stripSeen = "";
            boolean byMajority = false;
            boolean notForm = d.capNotForm;
            if (num.isEmpty() && d.capNum != null && !d.capNum.isEmpty()) {
                // ممنوع نستخدم رقم اتقرأ من غير صفحة معروفة — ده اللي كان بينسب رقم ورقة لملف تاني
                boolean own = d.capNumPage != null && !d.capNumPage.isEmpty()
                        && d.pages != null && d.pages.contains(d.capNumPage);
                if (own) {
                    num = d.capNum;
                    Diag.log("prepare", "use captured num=" + num + " page=" + d.capNumPage
                            + " for " + (d.name == null ? d.id : d.name));
                } else {
                    Diag.log("prepare", "captured num rejected (page " + d.capNumPage
                            + " مش من صفحات " + (d.name == null ? d.id : d.name) + ")");
                }
            }
            String cands = "";
            if (num.isEmpty()) {
                NumRead.Result nr = readDecision(a, d);
                stripSeen = nr.stripText;
                notForm = nr.notForm;
                if (!nr.number.isEmpty()) {
                    num = nr.number;
                    byMajority = nr.majority;
                } else if (nr.cands != null && !nr.cands.isEmpty()) {
                    StringBuilder cb = new StringBuilder();
                    for (String c : nr.cands) {
                        if (c == null || c.isEmpty()) continue;
                        if (cb.length() > 0) cb.append(',');
                        cb.append(c);
                    }
                    cands = cb.toString();
                    Diag.log("prepare", "no-majority candidates=" + cands);
                }
            }
            // حارس: رقم واحد ممنوع يتكرر على أكتر من ملف في نفس الدفعة
            String blockedNum = "";
            String blockedBy = "";
            if (!num.isEmpty() && usedNums.contains(num)) {
                blockedNum = num;
                blockedBy = holders.containsKey(num) ? holders.get(num) : "";
                Diag.log("prepare", "num reuse blocked=" + num + " for " + (d.name == null ? d.id : d.name)
                        + " · holder=" + blockedBy);
                num = "";
                notForm = false;
            }
            if (!num.isEmpty()) { usedNums.add(num); holders.put(num, d.name == null ? d.id : d.name); }
            // الحجب بيتسجل على الملف ويتشال أول ما الرقم يبقى متاح (بعد حذف اللي شايله)
            d.blockedNum = blockedNum;
            d.blockedBy = blockedBy;
            pr.number = num;
            boolean oddPair = KIND_PAIRS.equals(kind) && d.pages.size() == 1;
            if (oddPair) Diag.log("pair", "pair: odd leftover file=" + (d.name == null ? d.id : d.name));
            Diag.log("prepare", "file=" + (d.name == null ? d.id : d.name) + " num=" + (num.isEmpty() ? "—" : num));
            String serial = DecNames.serial(i);
            d.num = num;
            d.cands = num.isEmpty() ? cands : "";
            String newName = DecNames.named(num.isEmpty() ? "محتاج مراجعة" : num, i);
            if (!newName.equals(d.name)) {
                d.name = newName;
                d.modified = System.currentTimeMillis();
                Store.save(a, d);
            } else {
                Store.save(a, d);
            }
            pr.name = newName;
            if (d.pairNote != null && !d.pairNote.isEmpty()) {
                pr.state = "محتاج مراجعة";
                pr.reason = d.pairNote;
                out.add(pr);
                continue;
            }
            String qaWhy = Store.qaNote(a, d);
            if (!qaWhy.isEmpty()) {
                pr.state = "محتاج مراجعة";
                pr.reason = qaWhy;
                Diag.log("qa", "prepare file=" + (d.name == null ? d.id : d.name) + " → " + qaWhy);
                out.add(pr);
                continue;
            }
            if (oddPair) {
                pr.state = "ناقصها ورقة";
                pr.reason = "الورقة التانية مش متصورة";
            }
            if (!num.isEmpty() && byMajority) {
                // اتقبل بأغلبية ٢/٣ — ملاحظة صغيرة، مش مراجعة
                pr.reason = "ثقة منخفضة — الرقم اتقرا بأغلبية 2/3";
                Diag.log("prepare", "majority-accepted num=" + num);
            }
            if (num.isEmpty() && !blockedNum.isEmpty()) {
                // الرقم اتقرا فعلاً بس ملف تاني شايله — مش «مفيش رقم قرار»
                pr.state = "رقم مستخدم";
                pr.reason = DecDup.blockedMessage(blockedNum, blockedBy);
                Diag.log("prepare", "blocked card=" + pr.reason);
                out.add(pr);
                continue;
            }
            if (num.isEmpty()) {
                // أي ملف من غير رقم = «محتاج مراجعة» — مفيش حالة تانية من غير زر كتابة رقم
                pr.state = "محتاج مراجعة";
                String seen = stripSeen == null ? "" : stripSeen;
                if (seen.length() > 90) seen = seen.substring(0, 90) + "…";
                if (cands != null && !cands.isEmpty()) {
                    pr.reason = cands.indexOf(",") < 0
                            ? "راجع الرقم — قراءة واحدة من غير تأكيد: " + cands
                            : "راجع الرقم — قراءتين مختلفتين: " + cands.replace(",", " / ");
                } else {
                    pr.reason = !notForm ? "مقدرتش أقرا رقم القرار — اكتبه"
                            : (seen.isEmpty() ? "مفيش رقم قرار واضح (مفيش نص مقروء)"
                                              : "مفيش رقم قرار واضح — المقروء: " + seen);
                }
                out.add(pr);
                continue;
            }

            File pdf = null;
            try {
                if (srcPdf(a, d).exists()) {
                    File src = srcPdf(a, d);
                    int pages = pdfPages(src);
                    if (pages > 1) {
                        pdf = firstPagePdf(src, preparedPdfFor(a, folder, d.id), MAX_BYTES);
                        pr.reason = "اتاخدت أول صفحة من مستند " + pages + " صفحات";
                    } else if (src.length() <= HARD_BYTES) {
                        pdf = copyTo(preparedPdfFor(a, folder, d.id), src);
                    } else {
                        pdf = firstPagePdf(src, preparedPdfFor(a, folder, d.id), MAX_BYTES);
                        if (pdf != null) pr.reason = "الأصل أكبر من 2 ميجا — اتصغّر";
                    }
                }
                if (pdf == null && d.pages.size() >= 2) {
                    // صورتين = صفحتين في PDF واحد (مش فوق بعض) — نفس قواعد الورقة والهامش
                    File built = Exporter.buildPdfCapped(a, d, MAX_BYTES);
                    if (built != null && built.exists() && built.length() <= HARD_BYTES)
                        pdf = copyTo(preparedPdfFor(a, folder, d.id), built);
                    Diag.log("folderkit", "pair pdf pages=" + d.pages.size()
                            + " bytes=" + (pdf == null ? -1 : pdf.length()));
                }
                if (pdf == null && d.pages.size() == 1) {
                    File built = Exporter.buildPdfCapped(a, d, MAX_BYTES);
                    if (built != null && built.exists() && built.length() <= HARD_BYTES)
                        pdf = copyTo(preparedPdfFor(a, folder, d.id), built);
                }
            } catch (Throwable t) {
                Diag.log("folderkit", "prepare pdf fail " + t);
            }
            if (pdf == null || !pdf.exists() || pdf.length() == 0) {
                pr.state = "محتاج مراجعة";
                if (pr.reason.isEmpty()) pr.reason = "تعذر تجهيز PDF";
            } else if (pdf.length() > HARD_BYTES) {
                pr.state = "محتاج مراجعة";
                pr.reason = "أكبر من 2 ميجا (" + (pdf.length() / 1024) + " ك.ب)";
            } else {
                pr.pdf = pdf;
                // بصمة الصفحات اللي الـPDF اتبني عليها — البصمة دي هي اللي تحدد «قديم» بعد كده
                try {
                    d.pdfSig = Store.pagesSig(d);
                    Store.save(a, d);
                } catch (Throwable t) {
                    Diag.log("prepare", "pdf sig save fail " + t);
                }
            }
            out.add(pr);
        }
        return out;
    }

    private static File copyTo(File dst, File src) throws Exception {
        FileInputStream in = new FileInputStream(src);
        FileOutputStream out = new FileOutputStream(dst);
        byte[] buf = new byte[16384];
        int r;
        while ((r = in.read(buf)) > 0) out.write(buf, 0, r);
        out.close();
        in.close();
        return dst;
    }

    /** صورتين فوق بعض في صفحة واحدة → PDF صفحة واحدة. */
    static File buildPairPdf(Context a, Store.Doc d, File out, long maxBytes) {
        try {
            Bitmap b1 = BitmapFactory.decodeFile(Store.procFile(a, d.id, d.pages.get(0)).getAbsolutePath());
            Bitmap b2 = BitmapFactory.decodeFile(Store.procFile(a, d.id, d.pages.get(1)).getAbsolutePath());
            if (b1 == null || b2 == null) return null;
            int w = Math.max(b1.getWidth(), b2.getWidth());
            int gap = Math.max(8, w / 200);
            int h = b1.getHeight() + gap + b2.getHeight();
            Bitmap page = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            Canvas cv = new Canvas(page);
            cv.drawColor(Color.WHITE);
            Paint p = new Paint(Paint.FILTER_BITMAP_FLAG);
            cv.drawBitmap(b1, (w - b1.getWidth()) / 2f, 0, p);
            cv.drawBitmap(b2, (w - b2.getWidth()) / 2f, b1.getHeight() + gap, p);
            b1.recycle();
            b2.recycle();

            byte[] best = null;
            float[] scales = {1f, 0.85f, 0.7f, 0.55f, 0.45f};
            for (int si = 0; si < scales.length && best == null; si++) {
                Bitmap cand = page;
                if (scales[si] < 1f) {
                    cand = Bitmap.createScaledBitmap(page,
                            Math.max(1, Math.round(page.getWidth() * scales[si])),
                            Math.max(1, Math.round(page.getHeight() * scales[si])), true);
                }
                for (int q : new int[]{85, 75, 65, 55}) {
                    ByteArrayOutputStream bos = new ByteArrayOutputStream();
                    cand.compress(Bitmap.CompressFormat.JPEG, q, bos);
                    byte[] jpg = bos.toByteArray();
                    if (jpg.length <= maxBytes) { best = jpg; break; }
                }
                if (cand != page) cand.recycle();
            }
            if (best == null) {
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                page.compress(Bitmap.CompressFormat.JPEG, 45, bos);
                best = bos.toByteArray();
            }
            int outW = page.getWidth(), outH = page.getHeight();
            page.recycle();
            byte[] pdf = PdfMulti.single(best, outW, outH);
            FileOutputStream fos = new FileOutputStream(out);
            fos.write(pdf);
            fos.close();
            return out;
        } catch (Throwable t) {
            Diag.log("folderkit", "pair pdf fail " + t);
            return null;
        }
    }

    /** عدد صفحات PDF (0 لو مش PDF). */
    static int pdfPages(File src) {
        ParcelFileDescriptor pfd = null;
        PdfRenderer r = null;
        try {
            pfd = ParcelFileDescriptor.open(src, ParcelFileDescriptor.MODE_READ_ONLY);
            r = new PdfRenderer(pfd);
            return r.getPageCount();
        } catch (Throwable t) {
            return 0;
        } finally {
            try { if (r != null) r.close(); } catch (Throwable ignored) {}
            try { if (pfd != null) pfd.close(); } catch (Throwable ignored) {}
        }
    }

    /** PDF صفحة واحدة: صفحة واحدة بينسخ، ومتعدد بياخد أول صفحة بس (وبيصغّر لحد maxBytes). */
    static File firstPagePdf(File src, File out, long maxBytes) {
        int pages = pdfPages(src);
        if (pages == 1 && src.length() <= HARD_BYTES) {
            try { return copyTo(out, src); } catch (Throwable t) { return null; }
        }
        if (pages < 1) return null;
        ParcelFileDescriptor pfd = null;
        PdfRenderer r = null;
        Bitmap bmp = null;
        try {
            pfd = ParcelFileDescriptor.open(src, ParcelFileDescriptor.MODE_READ_ONLY);
            r = new PdfRenderer(pfd);
            PdfRenderer.Page page = r.openPage(0);
            int w = 1700;
            int h = Math.max(1, page.getHeight() * w / Math.max(1, page.getWidth()));
            bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            bmp.eraseColor(0xFFFFFFFF);
            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT);
            page.close();
            int[] qualities = {90, 80, 70, 60, 45};
            for (int pass = 0; pass < 2; pass++) {
                for (int q : qualities) {
                    ByteArrayOutputStream bo = new ByteArrayOutputStream();
                    bmp.compress(Bitmap.CompressFormat.JPEG, q, bo);
                    byte[] jpg = bo.toByteArray();
                    byte[] pdf = PdfMulti.single(jpg, bmp.getWidth(), bmp.getHeight());
                    if (pdf == null) continue;
                    if (pdf.length <= maxBytes) {
                        FileOutputStream fo = new FileOutputStream(out);
                        fo.write(pdf);
                        fo.close();
                        return out;
                    }
                }
                // لسه كبير → نصغّر الأبعاد ونعيد المحاولة
                Bitmap small = Bitmap.createScaledBitmap(bmp, Math.max(400, bmp.getWidth() * 3 / 4),
                        Math.max(400, bmp.getHeight() * 3 / 4), true);
                bmp.recycle();
                bmp = small;
            }
            return null;
        } catch (Throwable t) {
            Diag.log("folderkit", "firstPagePdf fail " + t);
            return null;
        } finally {
            try { if (bmp != null) bmp.recycle(); } catch (Throwable ignored) {}
            try { if (r != null) r.close(); } catch (Throwable ignored) {}
            try { if (pfd != null) pfd.close(); } catch (Throwable ignored) {}
        }
    }

    /** صورة صفحة المستند (PDF أو صورة) بعرض مناسب للتحليل. */
    /** فك صورة بمقاس محدود (inSampleSize) — عشان ما نفكّش 12MP في الذاكرة. */
    static Bitmap decodeCapped(String path, int maxW) {
        try {
            android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            android.graphics.BitmapFactory.decodeFile(path, o);
            // inSampleSize بيقسم على ٢: لو وقفنا عنده كانت الصفحة بتوصل 837px بدل 1600
            // ودقة القراءة تنزل (الرقم كان بيتقرا غلط من الكاميرا). بنفك بأعلى دقة معقولة
            // وبعدين نصغّر بالضبط للحد المطلوب.
            int s = 1;
            while (o.outWidth > 0 && o.outWidth / (s * 2) >= maxW) s *= 2;
            o.inJustDecodeBounds = false;
            o.inSampleSize = s;
            o.inPreferredConfig = android.graphics.Bitmap.Config.ARGB_8888;
            android.graphics.Bitmap b = android.graphics.BitmapFactory.decodeFile(path, o);
            if (b == null) return null;
            if (b.getWidth() > maxW) {
                float f = (float) maxW / b.getWidth();
                android.graphics.Bitmap sc = android.graphics.Bitmap.createScaledBitmap(b, maxW,
                        Math.max(1, Math.round(b.getHeight() * f)), true);
                if (sc != null && sc != b) {
                    b.recycle();
                    b = sc;
                }
            }
            Diag.log("import", "decodeCapped " + path.replaceAll(".*/", "")
                    + " sample=" + s + " → " + b.getWidth() + "x" + b.getHeight());
            return b;
        } catch (Throwable t) {
            return null;
        }
    }

    /** متوسط/انحراف سطوع الصفحة — للتشخيص واختيار صفحة فيها حبر. */
    static int[] stats(Bitmap b) {
        try {
            int W = b.getWidth(), H = b.getHeight();
            int stepX = Math.max(1, W / 200), stepY = Math.max(1, H / 200);
            long sum = 0, sum2 = 0; int n = 0;
            for (int y = 0; y < H; y += stepY) {
                for (int x = 0; x < W; x += stepX) {
                    int c = b.getPixel(x, y);
                    int l = (299 * ((c >> 16) & 0xFF) + 587 * ((c >> 8) & 0xFF) + 114 * (c & 0xFF)) / 1000;
                    sum += l; sum2 += l * l; n++;
                }
            }
            double mean = n == 0 ? 0 : sum / (double) n;
            double sd = Math.sqrt(Math.max(0, sum2 / (double) n - mean * mean));
            return new int[]{(int) mean, (int) sd};
        } catch (Throwable t) {
            return new int[]{0, 0};
        }
    }

    static Bitmap pageBitmap(Context a, Store.Doc d) {
        ParcelFileDescriptor pfd = null;
        PdfRenderer r = null;
        try {
            try {
                if (!d.pages.isEmpty()) {
                    File orig = Store.origFile(a, d.id, d.pages.get(0));
                    if (orig.exists() && orig.length() > 1000) {
                        Bitmap o = decodeCapped(orig.getAbsolutePath(), 2400);
                        if (o != null) {
                            int[] st = stats(o);
                            Diag.log("import", "import: type=image src=" + orig.getName()
                                    + " w=" + o.getWidth() + " h=" + o.getHeight()
                                    + " mean=" + st[0] + " std=" + st[1]);
                            if (st[1] >= 12) return o;
                            o.recycle();
                        }
                    }
                }
            } catch (Throwable ignored) {}
            File src = srcPdf(a, d);
            if (src.exists()) {
                Diag.log("import", "textLayer=" + hasTextLayer(src));
                pfd = ParcelFileDescriptor.open(src, ParcelFileDescriptor.MODE_READ_ONLY);
                r = new PdfRenderer(pfd);
                int pages = r.getPageCount();
                Diag.log("import", "import: type=pdf pages=" + pages);
                if (pages < 1) return null;
                Bitmap best = null; int bestStd = -1;
                int lim = Math.min(pages, 3);
                for (int pi = 0; pi < lim; pi++) {
                    PdfRenderer.Page pg = r.openPage(pi);
                    // دقة الرسم: من مقاس الصفحة بالنقاط (≈ ٢.٢ بكسل/نقطة) وبحد أقصى 2400 — مفيش تصغير صناعي
                    int w = Math.round(pg.getWidth() * 2.2f);
                    w = Math.max(1000, Math.min(2400, w));
                    int h = Math.max(1, pg.getHeight() * w / Math.max(1, pg.getWidth()));
                    Diag.log("import", "render: page=" + pi + " pts=" + pg.getWidth() + "x" + pg.getHeight()
                            + " → " + w + "x" + h);
                    Bitmap page = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                    page.eraseColor(0xFFFFFFFF);
                    pg.render(page, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT);
                    pg.close();
                    int[] st = stats(page);
                    Diag.log("import", "page[" + pi + "]: w=" + w + " h=" + h + " mean=" + st[0] + " std=" + st[1]);
                    if (st[1] > bestStd) {
                        if (best != null) best.recycle();
                        best = page; bestStd = st[1];
                    } else {
                        page.recycle();
                    }
                    if (st[1] >= 12 && st[0] >= 40 && st[0] <= 245) break;
                }
                if (best != null) {
                    int[] bst = stats(best);
                    if (bst[0] < 40) {
                        Bitmap inv = NumRead.invert(best);
                        if (inv != best) { best.recycle(); best = inv; }
                        int[] st2 = stats(best);
                        Diag.log("import", "page inverted: mean=" + st2[0] + " std=" + st2[1]);
                    }
                }
                return best;
            }
            if (!d.pages.isEmpty()) {
                File pf = Store.procFile(a, d.id, d.pages.get(0));
                Bitmap b = decodeCapped(pf.getAbsolutePath(), 1600);
                if (b != null) {
                    int[] st = stats(b);
                    Diag.log("import", "import: type=image src=" + pf.getName()
                            + " w=" + b.getWidth() + " h=" + b.getHeight()
                            + " mean=" + st[0] + " std=" + st[1]);
                } else {
                    Diag.log("import", "image decode null: " + pf.getAbsolutePath());
                }
                return b;
            }
            Diag.log("import", "no source at all for doc " + d.id);
            return null;
        } catch (Throwable t) {
            Diag.log("folderkit", "page fail " + t);
            return null;
        } finally {
            try { if (r != null) r.close(); } catch (Throwable ignored) {}
            try { if (pfd != null) pfd.close(); } catch (Throwable ignored) {}
        }
    }


    /** هل الـPDF فيه طبقة نص؟ (فحص خام لوجود خطوط/مشغّلات نص) — للتشخيص. */
    static boolean hasTextLayer(File pdf) {
        try {
            java.io.FileInputStream in = new java.io.FileInputStream(pdf);
            byte[] buf = new byte[(int) Math.min(pdf.length(), 400000)];
            int n = in.read(buf);
            in.close();
            String s = new String(buf, 0, Math.max(0, n), "ISO-8859-1");
            return s.contains("/Font") || s.contains("BT") && s.contains("Tj");
        } catch (Throwable t) { return false; }
    }

    /**
     * قراءة رقم القرار من صفحة مستوردة.
     * الترتيب: (١) أعلى دقة متاحة للصفحة — نفس دقة الكاميرا تقريبًا، (٢) الدقة القديمة (1600/1309)
     * لو الأولى فشلت، (٣) شريط «قرار وزاري رقم» مكبّر 2.5× كخط أخير. أي تعارض بين قراءتين = مراجعة.
     */
    static NumRead.Result readDecision(Context a, Store.Doc d) {
        NumRead.Result res = new NumRead.Result();
        NumRead.lightRetryUsed = false;      // محاولة إضاءة واحدة لكل ملف
        Bitmap page = null;
        Bitmap alt = null;
        try {
            boolean isPdfDoc = srcPdf(a, d).exists();
            Bitmap srcImg = isPdfDoc ? sourceImage(a, d, 2000) : null;
            if (srcImg != null) {
                page = srcImg;
                Diag.log("import", "read src=source-image in=" + page.getWidth() + "x" + page.getHeight());
            } else {
                page = hiResPage(a, d);
                if (page == null) page = pageBitmap(a, d);
            }
            if (page == null) return res;
            if (page.getWidth() < 1000) {
                Diag.log("import", "small source " + page.getWidth() + "px → review");
                res.stripText = "المصدر صغير (" + page.getWidth() + "px)";
                return res;
            }
            Diag.log("import", "ocr page " + page.getWidth() + "x" + page.getHeight());
            // تصحيح الميل — نفس اللي بيحصل في الكاميرا (ScannerActivity)؛ الاستيراد كان بيقرا الورقة مايلة
            int wBefore = page.getWidth();
            int hBefore = page.getHeight();
            Bitmap dsk = null;
            try {
                dsk = Img.deskew(page);
            } catch (OutOfMemoryError oom) {
                // ذاكرة ضاقت: منكملش بالـdeskew بدل ما التطبيق يقع
                Diag.log("import", "deskew OOM at " + wBefore + "px — كمّلت من غير لف");
                dsk = null;
            }
            if (dsk != null && dsk != page) page = dsk;
            Diag.log("import", "deskew done w=" + wBefore + "→" + page.getWidth());
            // مسار 455 للـPDF المستورد: stripScan الأول (هو اللي أثبت نفسه على ملفات القرارات).
            // مسار الصور (كاميرا/جوال) ما اتلمسش: صفحة + سطر، والخلاف → مراجعة.
            boolean isPdf = isPdfDoc;
            if (isPdf) {
                // 1.38: صفحة+سطر الأول (ثقة عالية) → stripScan455 → مراجعة. مفيش شرط سنة: 12 رقم وخلاص.
                Diag.log("import", "pdf path order=page-first read src=" + (srcImg != null ? "source-image" : "pdf-page")
                        + " in=" + wBefore + "x" + hBefore
                        + " deskew angle=" + String.format(java.util.Locale.US, "%.2f", Img.lastDeskewAngle)
                        + "° applied=" + (Img.lastDeskewApplied ? "yes" : "no")
                        + " out=" + page.getWidth() + "x" + page.getHeight());
                long t1 = System.currentTimeMillis();
                NumRead.Result pf = readOn(a, page);
                Diag.log("import", "page-first num=" + (pf.number == null || pf.number.isEmpty() ? "—" : pf.number)
                        + " conf=" + String.format(java.util.Locale.US, "%.2f", pf.conf)
                        + " cands=" + (pf.cands == null ? 0 : pf.cands.size())
                        + " ms=" + (System.currentTimeMillis() - t1));
                if (pf.number != null && pf.number.length() == 12 && pf.conf >= 0.85f) {
                    Diag.log("import", "pdf accept page-first num=" + pf.number + " conf="
                            + String.format(java.util.Locale.US, "%.2f", pf.conf));
                    return pf;
                }
                long t2 = System.currentTimeMillis();
                NumRead.Result s455 = null;
                try {
                    s455 = NumRead.stripScan455(a, page);
                } catch (OutOfMemoryError oom) {
                    Diag.log("import", "stripScan OOM at " + page.getWidth() + "px → 2000 fallback");
                    Bitmap small = hiResPage(a, d, 2000);
                    if (small != null && small != page) {
                        try { page.recycle(); } catch (Throwable ignored) {}
                        page = small;
                        s455 = NumRead.stripScan455(a, page);
                    } else {
                        s455 = new NumRead.Result();
                    }
                }
                Diag.log("import", "stripScan455 num=" + (s455.number == null || s455.number.isEmpty() ? "—" : s455.number)
                        + " @" + s455.stripText + " ms=" + (System.currentTimeMillis() - t2));
                if (s455.number != null && !s455.number.isEmpty()) {
                    Diag.log("import", "pdf accept stripScan num=" + s455.number);
                    return s455;
                }
                Diag.log("import", "pdf review (page-first=— stripScan=—)");
                if (pf.cands != null && !pf.cands.isEmpty()) return pf;
                return res;
            } else {
                Diag.log("import", "photo path → page+line");
            }
            res = readOn(a, page);
            if (!res.number.isEmpty()) return res;
            // خلاف صفحة/سطر → مراجعة خلاص: ممنوع أي مسار أعمى بعدها يكتب رقم من نفسه
            if (res.cands != null && !res.cands.isEmpty()) {
                Diag.log("import", "review pending — bands skipped");
                return res;
            }

            // (٢) اتشالت: كانت بتعيد السلسلة كلها على دقة تانية.
            // المقروض بقى: إعادة قراءة واحدة بنفس الدقة (2000px) — جوه readOn، ومفيش stripScan في الاستيراد.
            Diag.log("import", "second pass skipped — capped chain (one re-read, no stripScan)");

            // (٣) خط أخير: قص شريط «قرار وزاري رقم» وتكبيره
            String[] bands = decisionFromBands(a, d);
            String bn = bands == null || bands.length == 0 ? "" : bands[0];
            if (validDecision(bn)) {
                // شريط «قرار وزاري رقم» لوحده مفيش حاجة تأكده → مراجعة، مش كتابة على طول
                res = new NumRead.Result();
                res.stripText = "bands:" + (bands.length > 1 ? bands[1] : "");
                res.cands.add(bn);
                Diag.log("import", "bands → review (num=" + bn + ") — قراءة واحدة من غير تأكيد");
            }
            return res;
        } catch (Throwable t) {
            Diag.log("numread", "readDecision fail " + t);
            return res;
        } finally {
            try { if (page != null) page.recycle(); } catch (Throwable ignored) {}
            try { if (alt != null && alt != page) alt.recycle(); } catch (Throwable ignored) {}
        }
    }

    /**
     * قراءة واحدة: الصفحة كاملة الأول (scanPage — القراءة الواحدة بثقة)،
     * ولو الرقم ما طلعش من الصفحة ولا من السطر: stripScan (شبكة أمان للفشل الكامل)، وبعدها إعادة قراءة واحدة.
     */
    private static NumRead.Result readOn(Context a, Bitmap page) {
        long t0 = System.currentTimeMillis();
        String line0 = "";      // قراءة سطر الرقم ("" = مفيش)
        boolean differ = false;  // الصفحة والسطر اختلفوا
        NumRead.Result res = NumRead.scanPage(a, page);
        long msPage = System.currentTimeMillis() - t0;
        boolean ok = res != null && res.number != null && !res.number.isEmpty();
        Diag.log("import", "page-first ms=" + msPage + " num=" + (ok ? res.number : "—")
                + " conf=" + (res == null ? 0 : Math.round(res.conf * 100) / 100f));
        if (ok) {
            // تصويت: إعادة قراءة سطر الرقم لوحده. لو اختلف، بنجرب السطر اللي فوق واللي تحت
            // (السطر اللي فوق سطر القرار مشكلة معروفة في الصور غير المقصوصة).
            long t2 = System.currentTimeMillis();
            String line = NumRead.recheckNumberLine(a, page, 0);
            line0 = line;      // قراءة السطر نفسها (قبل أي إنقاذ من ±1)
            int usedOffset = 0;
            String tie = "";
            if (!line.equals(res.number)) {
                // الاختلاف في سنة القرار بس؟ سنة الفاتورة بتحسم — من غير ما نروح للإنقاذ
                tie = NumPick.yearTiebreak(res.number, line, NumRead.pageYear);
                if (!tie.isEmpty()) {
                    Diag.log("import", "year-tiebreak=" + (tie.equals(res.number) ? "full" : "line")
                            + " · full=" + res.number + " · line=" + line + " · invoiceYear=" + NumRead.pageYear);
                    line = tie;
                }
            }
            if (!line.equals(res.number) && tie.isEmpty()) {
                String up = NumRead.recheckNumberLine(a, page, -1);
                if (up.equals(res.number)) { line = up; usedOffset = -1; }
                else {
                    String dn = NumRead.recheckNumberLine(a, page, 1);
                    if (dn.equals(res.number)) { line = dn; usedOffset = 1; }
                    else if (!up.isEmpty()) line = line + " / فوق=" + up;
                    else if (!dn.isEmpty()) line = line + " / تحت=" + dn;
                }
            }
            long msLine = System.currentTimeMillis() - t2;
            String verdict = NumPick.recheckVerdict(res.number, line, res.conf);
            Diag.log("import", "number-line recheck=" + verdict
                    + " · line=" + (usedOffset == 0 ? "N" : (usedOffset > 0 ? "N+1" : "N-1"))
                    + " · full=" + res.number + " · lineRead=" + (line.isEmpty() ? "—" : line)
                    + " · ms=" + msLine + " · conf=" + (Math.round(res.conf * 100) / 100f));
            if ("no-line-read".equals(verdict)) {
                Diag.log("import", "no line read → accept full (conf " + (Math.round(res.conf * 100) / 100f) + ")");
            }
            if ("differ".equals(verdict)) {
                differ = true;
                // مفيش «السطر يكسب» ومفيش تصويت: لو الصفحة والسطر مختلفين مفيش دليل مين الصح،
                // فالتطبيق ما يخمّنش رقم قرار — الرقم بيتصفّر والاتنين يروحوا مراجعة بضغطة واحدة.
                String pageNum = res.number == null ? "" : res.number;
                java.util.List<String> cs = new java.util.ArrayList<String>();
                for (String v : new String[]{pageNum, line0}) {
                    if (v == null || v.isEmpty() || v.contains(" ") || cs.contains(v)) continue;
                    cs.add(v);
                }
                Diag.log("import", "differ → review (page=" + (pageNum.isEmpty() ? "—" : pageNum)
                        + " line=" + (line0.isEmpty() ? "—" : line0) + ")");
                res.number = "";
                res.cands = cs;
                ok = false;
            }
        }
        if (!ok) {
            // stripScan بقى شبكة أمان للفشل الكامل بس: الصفحة مفيش و السطر مفيش.
            // أي رقم من أي منهم، أو حالة اختلاف (differ) → يتخطى.
            boolean pageEmpty = res.number == null || res.number.isEmpty();
            boolean lineEmpty = line0 == null || line0.isEmpty();
            if (!differ && pageEmpty && lineEmpty) {
                Diag.log("import", "stripScan: conditional run (page=— line=—)");
                long t1 = System.currentTimeMillis();
                NumRead.Result s2 = NumRead.stripScan(a, page);
                Diag.log("import", "stripScan=" + (s2.number.isEmpty() ? "—" : s2.number)
                        + " ms=" + (System.currentTimeMillis() - t1) + " @" + s2.stripText);
                if (s2.number != null && !s2.number.isEmpty()) { res = s2; ok = true; }
            } else {
                Diag.log("import", "stripScan: skipped (" + (differ ? "differ" : "had number") + ")");
            }
        }
        if (!ok && res.cands != null && !res.cands.isEmpty()) {
            // خلاف صفحة/سطر: مفيش إعادة قراءة ولا قراءة زيادة — القرار رايح مراجعة
            Diag.log("import", "re-read skipped (differ → review)");
        } else if (!ok) {
            // إعادة قراءة واحدة بس، بنفس الدقة (2000px) — مفيش سلسلة محاولات
            Bitmap again = page;
            boolean tempAgain = false;
            try {
                if (page.getWidth() > 2000) {
                    int nh = Math.max(1, Math.round(page.getHeight() * 2000f / page.getWidth()));
                    Bitmap sc = Bitmap.createScaledBitmap(page, 2000, nh, true);
                    if (sc != null && sc != page) { again = sc; tempAgain = true; }
                }
            } catch (Throwable ignored) {}
            long t3 = System.currentTimeMillis();
            NumRead.Result r3 = NumRead.scanPage(a, again);
            Diag.log("import", "re-read once " + again.getWidth() + "px ms="
                    + (System.currentTimeMillis() - t3) + " num="
                    + (r3 == null || r3.number == null || r3.number.isEmpty() ? "—" : r3.number));
            if (tempAgain && again != page) { try { again.recycle(); } catch (Throwable ignored) {} }
            if (r3 != null && r3.number != null && !r3.number.isEmpty()) res = r3;
        }
        Diag.log("numread", "read=" + (res.number == null || res.number.isEmpty() ? "—" : res.number)
                + " @" + res.stripText + " · total=" + (System.currentTimeMillis() - t0) + "ms");
        return res;
    }

    /** رقم قرار صالح: ١٢ رقم ويبدأ بـ20 وسنته معقولة (2020 → سنة الجهاز + 1). */
    static boolean validDecision(String n) {
        if (n == null) return false;
        return NumPick.decisionYearOk(normDigits(n).replace(" ", ""));
    }

    /** أرقام عربية/فارسية → لاتينية. */
    static String normDigits(String s) {
        if (s == null) return "";
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= '\u0660' && c <= '\u0669') b.append((char) ('0' + (c - '\u0660')));
            else if (c >= '\u06F0' && c <= '\u06F9') b.append((char) ('0' + (c - '\u06F0')));
            else b.append(c);
        }
        return b.toString();
    }

    /**
     * أعلى دقة متاحة لصفحة المستند: رسم صفحة الـPDF المصدر بـ4 بكسل/نقطة (A4 ≈ 2380px)،
     * وإلا صورة الصفحة المحفوظة مكبّرة لحد 2400. ده نفس مستوى دقة الكاميرا (2400).
     */
    /**
     * صورة المصدر لصفحة الملف (مسار الـPDF): `_orig` الأول وبعدها `_proc` — نفس الصورة
     * اللي الـPDF بيتبني منها، مش صفحة الـPDF المبني. بترجع null لو مفيش صور صفحات.
     */
    static Bitmap sourceImage(Context a, Store.Doc d, int wantW) {
        try {
            if (d == null || d.pages == null || d.pages.isEmpty()) return null;
            String pg = d.pages.get(0);
            File orig = Store.origFile(a, d.id, pg);
            File proc = Store.procFile(a, d.id, pg);
            File pick = (orig.exists() && orig.length() > 1000) ? orig
                    : ((proc.exists() && proc.length() > 1000) ? proc : null);
            if (pick == null) return null;
            Bitmap o = decodeCapped(pick.getAbsolutePath(), Math.max(2400, wantW));
            if (o == null) return null;
            if (o.getWidth() > wantW) {
                float f = wantW / (float) o.getWidth();
                Bitmap sc = Bitmap.createScaledBitmap(o, wantW, Math.max(1, Math.round(o.getHeight() * f)), true);
                if (sc != null && sc != o) { o.recycle(); o = sc; }
            }
            Diag.log("import", "source image=" + pick.getName() + " " + o.getWidth() + "x" + o.getHeight());
            return o;
        } catch (Throwable t) {
            Diag.log("import", "source image fail " + t);
            return null;
        }
    }

    static Bitmap hiResPage(Context a, Store.Doc d) { return hiResPage(a, d, 2000); }

    /** نفس الرندر بعرض محدَّد — مسار الـPDF بيستخدم 3000، والاحتياطي عند ضيق الذاكرة 2000. */
    static Bitmap hiResPage(Context a, Store.Doc d, int wantW) {
        ParcelFileDescriptor pfd = null;
        PdfRenderer r = null;
        try {
            File src = srcPdf(a, d);
            if (src != null && src.exists() && src.length() > 1000) {
                pfd = ParcelFileDescriptor.open(src, ParcelFileDescriptor.MODE_READ_ONLY);
                r = new PdfRenderer(pfd);
                if (r.getPageCount() >= 1) {
                    PdfRenderer.Page pg = r.openPage(0);
                    // 1.37: صفر رفع في الدقة — رندر 2000px زي 455، والقراءة على الصورة دي قبل أي قص/تركيب
                    int w = Math.max(1200, Math.min(2000, wantW));
                    int h = Math.max(1, pg.getHeight() * w / Math.max(1, pg.getWidth()));
                    Bitmap page = null;
                    try {
                        page = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                    } catch (OutOfMemoryError oom) {
                        Diag.log("import", "render 3000 OOM → 2000");
                        w = 2000;
                        h = Math.max(1, pg.getHeight() * w / Math.max(1, pg.getWidth()));
                        page = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                    }
                    page.eraseColor(0xFFFFFFFF);
                    pg.render(page, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT);
                    pg.close();
                    Diag.log("import", "hiRes render pts=" + pg.getWidth() + " → " + w + "x" + h);
                    return page;
                }
            }
        } catch (Throwable t) {
            Diag.log("import", "hiRes fail " + t);
        } finally {
            try { if (r != null) r.close(); } catch (Throwable ignored) {}
            try { if (pfd != null) pfd.close(); } catch (Throwable ignored) {}
        }
        try {
            if (!d.pages.isEmpty()) {
                File orig = Store.origFile(a, d.id, d.pages.get(0));
                if (orig.exists() && orig.length() > 1000) {
                    Bitmap o = decodeCapped(orig.getAbsolutePath(), 2400);
                    if (o != null) {
                        if (o.getWidth() < 2400) {
                            float f = 2400f / o.getWidth();
                            Bitmap sc = Bitmap.createScaledBitmap(o, 2400,
                                    Math.max(1, Math.round(o.getHeight() * f)), true);
                            if (sc != null && sc != o) { o.recycle(); o = sc; }
                        }
                        Diag.log("import", "hiRes image " + o.getWidth() + "x" + o.getHeight());
                        return o;
                    }
                }
            }
        } catch (Throwable t) {
            Diag.log("import", "hiRes image fail " + t);
        }
        return null;
    }

    /** تعلّم القوالب من رقم كتبه المستخدم (نفس الصفحة، نفس السطر). */
    static int learnFromTyped(Context a, Store.Doc d, String number) {
        Bitmap page = null;
        try {
            page = pageBitmap(a, d);
            if (page == null) return 0;
            NumRead.Result r = NumRead.scanPage(a, page);
            if (r.number.isEmpty()) return 0;
            Bitmap strip = NumRead.lastStrip;
            if (strip == null) return 0;
            return NumRead.learn(a, strip, number);
        } catch (Throwable t) {
            Diag.log("numread", "learnFromTyped fail " + t);
            return 0;
        } finally {
            try { if (page != null) page.recycle(); } catch (Throwable ignored) {}
        }
    }

    /** يقرا رقم القرار من شريط بلوك المريض: قص شرائط + تكبير 2.5× + OCR + تفضيل السطر اللي جنبه الرقم القومي. */
    static String[] decisionFromBands(Context a, Store.Doc d) {
        String[] out = new String[]{"", ""};
        Bitmap page = null;
        ParcelFileDescriptor pfd = null;
        PdfRenderer r = null;
        try {
            File src = srcPdf(a, d);
            if (src.exists()) {
                pfd = ParcelFileDescriptor.open(src, ParcelFileDescriptor.MODE_READ_ONLY);
                r = new PdfRenderer(pfd);
                if (r.getPageCount() < 1) return out;
                PdfRenderer.Page pg = r.openPage(0);
                int w = 1600;
                int h = Math.max(1, pg.getHeight() * w / Math.max(1, pg.getWidth()));
                page = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                page.eraseColor(0xFFFFFFFF);
                pg.render(page, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT);
                pg.close();
            } else if (!d.pages.isEmpty()) {
                page = android.graphics.BitmapFactory.decodeFile(Store.procFile(a, d.id, d.pages.get(0)).getAbsolutePath());
            }
            if (page == null) return out;
            double[][] bands = {{0.10, 0.30}, {0.26, 0.42}, {0.36, 0.52}, {0.48, 0.64}};
            String best = "";
            StringBuilder seen = new StringBuilder();
            for (double[] band : bands) {
                int y0 = (int) (page.getHeight() * band[0]);
                int y1 = Math.min(page.getHeight(), (int) (page.getHeight() * band[1]));
                if (y1 - y0 < 40) continue;
                Bitmap crop = Bitmap.createBitmap(page, 0, y0, page.getWidth(), y1 - y0);
                int sw = Math.min(2600, (int) (crop.getWidth() * 2.5));
                int sh = Math.max(60, crop.getHeight() * sw / Math.max(1, crop.getWidth()));
                Bitmap big = Bitmap.createScaledBitmap(crop, sw, sh, true);
                if (big != crop) crop.recycle();
                String txt = ocrBitmap(a, big);
                big.recycle();
                if (txt == null || txt.trim().isEmpty()) continue;
                String norm = NumPick.normalizeDigits(txt);
                if (seen.length() < 200) seen.append(norm.replaceAll("\\s+", " ")).append(" | ");
                java.util.List<String> cands = NumPick.candidates(norm);
                // الرقم القومي مش بيتقرا ولا بيتستخدم كعلامة — رقم القرار بس
                String pick = "";
                for (String c : cands) if (c.length() == 12 && c.startsWith("20")) { pick = c; break; }
                if (!pick.isEmpty()) { best = pick; break; }
            }
            out[0] = best;
            out[1] = seen.toString().trim();
            Diag.log("numstrip", "decision=" + best + " seen=" + out[1]);
            return out;
        } catch (Throwable t) {
            Diag.log("numstrip", "fail " + t);
            return out;
        } finally {
            try { if (page != null) page.recycle(); } catch (Throwable ignored) {}
            try { if (r != null) r.close(); } catch (Throwable ignored) {}
            try { if (pfd != null) pfd.close(); } catch (Throwable ignored) {}
        }
    }

    /** OCR على صورة جاهزة (متزامن على خيط المعالجة). */
    static String ocrBitmap(Context a, Bitmap bmp) {
        try {
            final String[] out = new String[1];
            final Object lock = new Object();
            final boolean[] done = new boolean[]{false};
            TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
                    .process(InputImage.fromBitmap(bmp, 0))
                    .addOnSuccessListener(new OnSuccessListener<Text>() {
                        @Override public void onSuccess(Text text) {
                            out[0] = text.getText();
                            synchronized (lock) { done[0] = true; lock.notifyAll(); }
                        }
                    })
                    .addOnFailureListener(new OnFailureListener() {
                        @Override public void onFailure(Exception e) {
                            synchronized (lock) { done[0] = true; lock.notifyAll(); }
                        }
                    });
            synchronized (lock) { if (!done[0]) lock.wait(12000); }
            return out[0];
        } catch (Throwable t) {
            Diag.log("numstrip", "ocr fail " + t);
            return null;
        }
    }

    /** نص أول صفحة (PDF أو صورة). */
    static String ocrText(Context a, Store.Doc d) {
        Bitmap bmp = null;
        ParcelFileDescriptor pfd = null;
        PdfRenderer r = null;
        try {
            File src = srcPdf(a, d);
            if (src.exists()) {
                pfd = ParcelFileDescriptor.open(src, ParcelFileDescriptor.MODE_READ_ONLY);
                r = new PdfRenderer(pfd);
                if (r.getPageCount() < 1) return null;
                PdfRenderer.Page page = r.openPage(0);
                int w = Math.min(2600, page.getWidth() * 4);
                int h = Math.max(1, page.getHeight() * w / Math.max(1, page.getWidth()));
                bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                bmp.eraseColor(0xFFFFFFFF);
                page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                page.close();
            } else if (!d.pages.isEmpty()) {
                bmp = BitmapFactory.decodeFile(Store.procFile(a, d.id, d.pages.get(0)).getAbsolutePath());
            }
            if (bmp == null) return null;
            final String[] out = new String[1];
            final Object lock = new Object();
            TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
                    .process(InputImage.fromBitmap(bmp, 0))
                    .addOnSuccessListener(new OnSuccessListener<Text>() {
                        @Override public void onSuccess(Text text) {
                            out[0] = text.getText();
                            synchronized (lock) { lock.notifyAll(); }
                        }
                    })
                    .addOnFailureListener(new OnFailureListener() {
                        @Override public void onFailure(Exception e) { synchronized (lock) { lock.notifyAll(); } }
                    });
            synchronized (lock) { lock.wait(15000); }
            return out[0];
        } catch (Throwable t) {
            Diag.log("folderkit", "ocr fail " + t);
            return null;
        } finally {
            if (bmp != null) bmp.recycle();
            try { if (r != null) r.close(); } catch (Throwable ignored) {}
            try { if (pfd != null) pfd.close(); } catch (Throwable ignored) {}
        }
    }

    /**
     * مسح PDF المجهّز اليتيم فقط: أي ملف في مجلد التجهيز اسمه <serial>.pdf والـserial ده
     * مش موجود في ملفات الفولدر الحالية. أي ملف مطابق لملف موجود **مش بيتلمس** (ده اللي بيترفع).
     */
    static int cleanOrphanPrepared(Context c, String folder, List<Store.Doc> docs) {
        int n = 0;
        try {
            if (docs == null) return 0;
            // المطابقة بالمستند نفسه (docId) — مش بمجرد وجود سيريال
            java.util.HashSet<String> valid = new java.util.HashSet<String>();
            for (Store.Doc d : docs) if (d != null && d.id != null && !d.id.isEmpty()) valid.add(d.id);
            File dir = outDir(c, folder);
            File[] kids = dir.listFiles();
            if (kids == null) return 0;
            for (File f : kids) {
                if (f == null || !f.isFile()) continue;
                String name = f.getName();
                if (!name.toLowerCase().endsWith(".pdf")) continue;
                String base = name.substring(0, name.length() - 4);
                if (valid.contains(base)) continue;                // المستند ده موجود → ممنوع يتلمس
                if (f.delete()) {
                    n++;
                    Diag.log("clean", "orphan prepared deleted path=" + f.getAbsolutePath()
                            + " doc=" + base + " (مفيش مستند بالمعرّف ده)");
                }
            }
            if (n > 0) Diag.log("clean", "orphan prepared total=" + n + " folder=" + folder);
        } catch (Throwable t) {
            Diag.log("clean", "orphan prepared fail " + t);
        }
        return n;
    }

    /**
     * مسح _orig بعد ما الملف يتجهّز **ويكون اترفع فعلاً** (رقمه في قائمة المرفوع).
     * قبل كده ممنوع: الـ_orig ممكن يكون مصدر إعادة التصوير/المراجعة.
     */
    static int cleanOrigAfterUpload(Context c, String folder, List<Prepared> prepared, java.util.Set<String> uploadedNums) {
        int n = 0;
        try {
            if (prepared == null || uploadedNums == null || uploadedNums.isEmpty()) return 0;
            for (Prepared pr : prepared) {
                if (pr == null || pr.pdf == null || !pr.pdf.exists()) continue;   // التجهيز مش ناجح
                String num = pr.number == null ? "" : pr.number;
                if (num.isEmpty() || !uploadedNums.contains(num)) continue;        // لسه ما اترفعش
                Store.Doc d = Store.load(c, pr.docId);
                if (d == null || d.pages == null) continue;
                for (String pg : d.pages) {
                    File o = Store.origFile(c, d.id, pg);
                    if (o.exists() && o.delete()) {
                        n++;
                        Diag.log("clean", "orig deleted path=" + o.getAbsolutePath()
                                + " doc=" + d.id + " num=" + num + " (اتجهّز واترفع)");
                    }
                }
            }
        } catch (Throwable t) {
            Diag.log("clean", "orig cleanup fail " + t);
        }
        return n;
    }
}
