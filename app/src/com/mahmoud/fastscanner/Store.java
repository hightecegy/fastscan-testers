package com.mahmoud.fastscanner;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Properties;

/** تخزين محلي: مستندات وصفحات في filesDir/docs وإعدادات ومعايرة في SharedPreferences. */
final class Store {
    static final class Doc {
        String id;
        String name;
        String folder = "";
        String num = "";
        /** الرقم اللي اتقرا وقت التصوير من الصورة الأصلية (قبل أي تصغير). */
        String capNum = "";
        String capNumPage = "";   // الصفحة اللي الرقم ده اتقرا منها (ممنوع يتنقل لمستند تاني)
        boolean capNotForm = false;
        String srcName = "";
        String pairNote = "";
        /** رقم القرار اللي اتحجب لأن ملف تاني في نفس الدفعة شايله. */
        String blockedNum = "";
        /** اسم الملف اللي شايل الرقم ده (للتوضيح على الكارت). */
        String blockedBy = "";
        /** أرقام مقترحة لما القراءات الثلاثة تختلف (فاصلة بينهم) — للاختيار السريع. */
        String cands = "";
        /**
         * بصمة الصفحات اللي الـPDF الجاهز اتبني عليها (أسماء الصفحات بالترتيب).
         * المقارنة بيها بدل وقت التعديل: تغيير الاسم/الرقم مش تغيير محتوى.
         */
        String pdfSig = "";
        long created;
        long modified;
        final List<String> pages = new ArrayList<>(); // أسماء أساسية بدون لاحقة
    }

    private Store() {}

    /** بصمة محتوى المستند: الصفحات بالترتيب. أي إعادة تصوير/حذف/إضافة صفحة بتغيّرها. */
    static String pagesSig(Doc d) {
        if (d == null || d.pages == null) return "";
        StringBuilder sb = new StringBuilder();
        for (String pg : d.pages) {
            if (sb.length() > 0) sb.append(',');
            sb.append(pg == null ? "" : pg);
        }
        return sb.toString();
    }

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("scanak", Context.MODE_PRIVATE);
    }

    static File docsDir(Context c) {
        File d = new File(c.getFilesDir(), "docs");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    static File docDir(Context c, String id) {
        File d = new File(docsDir(c), id);
        if (!d.exists()) d.mkdirs();
        return d;
    }

    static File origFile(Context c, String docId, String page) {
        return new File(docDir(c, docId), page + "_orig.jpg");
    }

    static File procFile(Context c, String docId, String page) {
        return new File(docDir(c, docId), page + "_proc.jpg");
    }

    // ---------- فحص جودة الصفحات ----------

    static File qaFile(Context c, String docId) {
        return new File(docDir(c, docId), "qa.properties");
    }

    /** سبب مشكلة صفحة واحدة — reason فاضي معناه الصفحة سليمة (بيتشال). */
    static void setQa(Context c, String docId, String page, String reason) {
        if (docId == null || page == null) return;
        File f = qaFile(c, docId);
        Properties p = new Properties();
        try (FileInputStream in = new FileInputStream(f)) { p.load(in); } catch (IOException ignored) {}
        if (reason == null || reason.isEmpty()) p.remove(page);
        else p.setProperty(page, reason);
        try (FileOutputStream out = new FileOutputStream(f)) { p.store(out, null); }
        catch (IOException e) { Diag.log("qa", "save fail " + e); }
    }

    /** أول صفحة فيها مشكلة: «صفحة 2: الصورة مش واضحة» — أو "" لو الملف كله تمام. */
    /** سبب مشكلة صفحة واحدة بعينها (فاضي = سليمة). */
    static String pageQaNote(Context c, String docId, String page) {
        try {
            File f = qaFile(c, docId);
            if (!f.exists() || page == null) return "";
            Properties p = new Properties();
            try (FileInputStream in = new FileInputStream(f)) { p.load(in); }
            String r = p.getProperty(page);
            return r == null ? "" : r;
        } catch (Throwable t) {
            return "";
        }
    }

    static String qaNote(Context c, Doc d) {
        if (d == null) return "";
        File f = qaFile(c, d.id);
        if (!f.exists()) return "";
        Properties p = new Properties();
        try (FileInputStream in = new FileInputStream(f)) { p.load(in); } catch (IOException e) { return ""; }
        if (p.isEmpty()) return "";
        for (int i = 0; i < d.pages.size(); i++) {
            String r = p.getProperty(d.pages.get(i));
            if (r != null && !r.isEmpty()) return "صفحة " + (i + 1) + ": " + r;
        }
        return "";
    }

    /** الفولدر اللي لازم نرجّع له بعد «إعادة تصوير» — marker مؤقت بيتشال أول ما يتقرا. */
    static void setRedoReturn(Context c, String folder) {
        try { prefs(c).edit().putString("redoReturn", folder == null ? "" : folder).apply(); } catch (Throwable ignored) {}
    }

    static String redoReturn(Context c) {
        try { return prefs(c).getString("redoReturn", ""); } catch (Throwable t) { return ""; }
    }

    static void clearRedoReturn(Context c) {
        try { prefs(c).edit().remove("redoReturn").apply(); } catch (Throwable ignored) {}
    }

    static Doc createDoc(Context c, String name) {
        return createDoc(c, name, "");
    }

    static Doc createDoc(Context c, String name, String folder) {
        Doc d = new Doc();
        // معرّف فريد: لو حصل تعارض في نفس الميلي ثانية أو الفولدر موجود، نزود لاحقة
        String base = "doc" + System.currentTimeMillis();
        String id = base;
        int n = 1;
        try {
            File dirs = docsDir(c);
            while (new File(dirs, id).exists() || new File(dirs, id + ".properties").exists()) {
                id = base + "_" + (n++);
                if (n > 999) { id = base + "_" + System.nanoTime(); break; }
            }
        } catch (Throwable ignored) {}
        if (!id.equals(base)) Diag.log("doc", "id collision avoided " + base + " → " + id);
        d.id = id;
        d.name = name;
        d.folder = folder == null ? "" : folder;
        d.created = System.currentTimeMillis();
        d.modified = d.created;
        save(c, d);
        return d;
    }

    static List<Doc> listDocs(Context c) {
        List<Doc> out = new ArrayList<>();
        File[] dirs = docsDir(c).listFiles();
        if (dirs != null) {
            for (File dir : dirs) {
                if (!dir.isDirectory()) continue;
                Doc d = load(c, dir.getName());
                if (d != null) out.add(d);
            }
        }
        java.util.Collections.sort(out, new java.util.Comparator<Doc>() {
            @Override public int compare(Doc a, Doc b) { return Long.compare(b.modified, a.modified); }
        });
        return out;
    }

    static Doc load(Context c, String id) {
        File meta = new File(docDir(c, id), "meta.properties");
        if (!meta.exists()) return null;
        Properties p = new Properties();
        try (FileInputStream in = new FileInputStream(meta)) {
            p.load(in);
        } catch (IOException e) {
            return null;
        }
        Doc d = new Doc();
        d.id = id;
        d.name = p.getProperty("name", "مستند");
        d.folder = p.getProperty("folder", "");
        d.num = p.getProperty("num", "");
        d.capNum = p.getProperty("capNum", "");
        d.capNumPage = p.getProperty("capNumPage", "");
        d.capNotForm = "1".equals(p.getProperty("capNotForm", "0"));
        d.srcName = p.getProperty("srcName", "");
        d.pairNote = p.getProperty("pairNote", "");
        d.blockedNum = p.getProperty("blockedNum", "");
        d.blockedBy = p.getProperty("blockedBy", "");
        d.cands = p.getProperty("cands", "");
        d.pdfSig = p.getProperty("pdfSig", "");
        d.created = parseLong(p.getProperty("created"), 0);
        d.modified = parseLong(p.getProperty("modified"), d.created);
        String pages = p.getProperty("pages", "");
        if (!pages.isEmpty()) d.pages.addAll(Arrays.asList(pages.split(",")));
        // تجاهل صفحات فقدت ملفاتها
        for (int i = d.pages.size() - 1; i >= 0; i--) {
            if (!procFile(c, id, d.pages.get(i)).exists()) d.pages.remove(i);
        }
        return d;
    }

    static void save(Context c, Doc d) {
        d.modified = System.currentTimeMillis();
        Properties p = new Properties();
        p.setProperty("name", d.name == null ? "مستند" : d.name);
        p.setProperty("folder", d.folder == null ? "" : d.folder);
        p.setProperty("num", d.num == null ? "" : d.num);
        p.setProperty("capNum", d.capNum == null ? "" : d.capNum);
        p.setProperty("capNumPage", d.capNumPage == null ? "" : d.capNumPage);
        p.setProperty("capNotForm", d.capNotForm ? "1" : "0");
        p.setProperty("srcName", d.srcName == null ? "" : d.srcName);
        p.setProperty("pairNote", d.pairNote == null ? "" : d.pairNote);
        p.setProperty("blockedNum", d.blockedNum == null ? "" : d.blockedNum);
        p.setProperty("blockedBy", d.blockedBy == null ? "" : d.blockedBy);
        p.setProperty("cands", d.cands == null ? "" : d.cands);
        p.setProperty("pdfSig", d.pdfSig == null ? "" : d.pdfSig);
        p.setProperty("created", String.valueOf(d.created));
        p.setProperty("modified", String.valueOf(d.modified));
        StringBuilder sb = new StringBuilder();
        for (String pg : d.pages) {
            if (sb.length() > 0) sb.append(',');
            sb.append(pg);
        }
        p.setProperty("pages", sb.toString());
        File meta = new File(docDir(c, d.id), "meta.properties");
        try (FileOutputStream out = new FileOutputStream(meta)) {
            p.store(out, "Scanak");
        } catch (IOException ignored) {
        }
    }


    /** نص OCR المحفوظ للمستند (للبحث والتسمية الذكية). */
    static File textFile(Context c, String docId) {
        return new File(docDir(c, docId), "text.txt");
    }

    static void saveText(Context c, String docId, String text) {
        try (FileOutputStream out = new FileOutputStream(textFile(c, docId))) {
            out.write(text == null ? new byte[0] : text.getBytes("UTF-8"));
        } catch (IOException ignored) {
        }
    }

    static String loadText(Context c, String docId) {
        File f = textFile(c, docId);
        if (!f.exists()) return "";
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] b = new byte[(int) f.length()];
            int n = in.read(b);
            return n <= 0 ? "" : new String(b, 0, n, "UTF-8");
        } catch (IOException e) {
            return "";
        }
    }

    /** أسماء المجلدات المستخدمة فعليًا (مشتقة من المستندات). */
    /**
     * اسم متسلسل للمستند الجديد داخل مجلد: Scan_0001، Scan_0002...
     * بيكمّل من أعلى رقم موجود في نفس المجلد (مش من عدد الملفات، عشان الحذف
     * ما يعملش تكرار)، والاسم اليدوي بيتحترم لأنه مش بيطابق النمط.
     */
    // ---------- إدارة المجلدات ----------
    private static final String FOLDERS_KEY = "folders_list";

    /** كل المجلدات: المحفوظة صراحة (حتى الفاضي) + اللي فيها مستندات. */
    /** المجلد الافتراضي للمسحات الجديدة ("" = الرئيسي). */
    static String defaultFolder(Context c) {
        return prefs(c).getString("defaultFolder", "");
    }

    static void setDefaultFolder(Context c, String folder) {
        prefs(c).edit().putString("defaultFolder", folder == null ? "" : folder).apply();
    }

    /** عدد الملفات جوّه مجلد (0 = الرئيسي). */
    static int countInFolder(Context c, String folder) {
        int n = 0;
        for (Doc d : listDocs(c)) {
            if (folder.equals(d.folder == null ? "" : d.folder)) n++;
        }
        return n;
    }

    static java.util.List<String> allFolders(Context c) {
        java.util.LinkedHashSet<String> out = new java.util.LinkedHashSet<>();
        for (String f : prefs(c).getString(FOLDERS_KEY, "").split("\n")) {
            if (!f.trim().isEmpty()) out.add(f.trim());
        }
        out.addAll(folders(c));
        return new java.util.ArrayList<>(out);
    }

    private static void saveFolderList(Context c, java.util.Collection<String> list) {
        StringBuilder sb = new StringBuilder();
        for (String f : list) {
            if (f == null) continue;
            String t = f.trim();
            if (t.isEmpty()) continue;
            if (sb.length() > 0) sb.append('\n');
            sb.append(t);
        }
        prefs(c).edit().putString(FOLDERS_KEY, sb.toString()).apply();
    }

    /** إنشاء مجلد. بيرجع false لو الاسم فاضي أو موجود. */
    static boolean createFolder(Context c, String name) {
        String n = name == null ? "" : name.trim();
        if (n.isEmpty()) return false;
        java.util.List<String> all = allFolders(c);
        for (String f : all) if (f.equalsIgnoreCase(n)) return false;
        all.add(n);
        saveFolderList(c, all);
        return true;
    }

    /** إعادة تسمية مجلد ونقل مستنداته معاه. */
    static boolean renameFolder(Context c, String from, String to) {
        String n = to == null ? "" : to.trim();
        if (n.isEmpty() || from == null || from.equals(n)) return false;
        java.util.List<String> all = allFolders(c);
        if (!all.contains(from)) return false;
        for (String f : all) if (f.equalsIgnoreCase(n) && !f.equals(from)) return false;
        java.util.List<String> next = new java.util.ArrayList<>();
        for (String f : all) next.add(f.equals(from) ? n : f);
        saveFolderList(c, next);
        for (Doc d : listDocs(c)) {
            if (from.equals(d.folder)) {
                d.folder = n;
                save(c, d);
            }
        }
        return true;
    }

    /** حذف مجلد: مستنداته بتنزل للمجلد الرئيسي (مفيش مستند بيضيع). */
    static boolean deleteFolder(Context c, String name) {
        if (name == null || name.trim().isEmpty()) return false;
        java.util.List<String> all = allFolders(c);
        if (!all.remove(name)) return false;
        saveFolderList(c, all);
        for (Doc d : listDocs(c)) {
            if (name.equals(d.folder)) {
                d.folder = "";
                save(c, d);
            }
        }
        return true;
    }

    /** حذف فولدر مع كل ملفاته فعليًا (مش نقلها لفولدر تاني). */
    static boolean deleteFolderDeep(Context c, String name) {
        if (name == null || name.trim().isEmpty()) return false;
        java.util.List<Doc> docs = listDocs(c);
        java.util.List<String> kill = new java.util.ArrayList<String>();
        for (Doc d : docs) if (name.equals(d.folder)) kill.add(d.id);
        for (String id : kill) deleteDoc(c, id);
        return deleteFolder(c, name);
    }

    /** نقل مستند لمجلد (فاضي = الرئيسي). */
    static void moveDoc(Context c, Doc d, String folder) {
        if (d == null) return;
        String f = folder == null ? "" : folder.trim();
        if (!f.isEmpty()) {
            java.util.List<String> all = allFolders(c);
            if (!all.contains(f)) {
                all.add(f);
                saveFolderList(c, all);
            }
        }
        d.folder = f;
        save(c, d);
    }

    static String nextSerialName(Context c, String folder) {
        String f = folder == null ? "" : folder;
        int max = 0;
        java.util.regex.Pattern pat = java.util.regex.Pattern.compile("Scan_(\\d{3,})");
        try {
            for (Doc d : listDocs(c)) {
                if (!f.equals(d.folder == null ? "" : d.folder)) continue;
                if (d.name == null) continue;
                java.util.regex.Matcher m = pat.matcher(d.name);
                if (!m.find()) continue;
                try {
                    int n = Integer.parseInt(m.group(1));
                    if (n > max) max = n;
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable ignored) {
        }
        return String.format(java.util.Locale.US, "Scan_%04d", max + 1);
    }

    static java.util.List<String> folders(Context c) {
        java.util.List<String> out = new java.util.ArrayList<>();
        for (Doc d : listDocs(c)) {
            if (d.folder != null && !d.folder.isEmpty() && !out.contains(d.folder)) out.add(d.folder);
        }
        java.util.Collections.sort(out);
        return out;
    }

    static void deleteDoc(Context c, String id) {
        // أي حذف مستند (من أي شاشة) يمسح الرقم الخام المعلّق في الماسح،
        // عشان رقم ملف محذوف ميرحش لصورة/ملف جديد.
        try { ScannerActivity.clearRawNumber(); } catch (Throwable ignored) {}
        deleteTree(new File(docsDir(c), id));
    }

    static void deletePageFiles(Context c, String docId, String page) {
        origFile(c, docId, page).delete();
        procFile(c, docId, page).delete();
    }

    private static void deleteTree(File f) {
        if (f == null || !f.exists()) return;
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) deleteTree(k);
        f.delete();
    }

    private static long parseLong(String s, long def) {
        try { return Long.parseLong(s); } catch (Exception e) { return def; }
    }

    // ---- إعدادات ----

    /** تقسيم صفحتي الكتاب المفتوح تلقائيًا بعد القص (افتراضي: مقفول). */
    static boolean splitBook(Context c) { return prefs(c).getBoolean("splitBook", false); }

    /** حساسية كشف الصفحة الجديدة في المسح السريع: 0 سريع، 1 متوازن، 2 متحفظ. */
    static int hsSensitivity(Context c) { return prefs(c).getInt("hsSensitivity", 1); }

    static int hsThreshold(Context c) {
        int s = hsSensitivity(c);
        return s == 0 ? 12 : (s == 2 ? 18 : 15);
    }

    /** فرد انحناء صفحة الكتاب (dewarp) بعد القص (افتراضي: مقفول). */
    /** مصغّرات الملفات في قائمة الفولدر — شغالة افتراضيًا، وتتقفل من الإعدادات لو حصل بطء. */
    static boolean fileThumbs(Context c) { return prefs(c).getBoolean("fileThumbs", true); }
    static boolean dewarpBook(Context c) { return prefs(c).getBoolean("dewarpBook", false); }
    /** وضع الصفحة: 0 = «الوضع الافتراضي» (صورة الكاميرا + تفتيح شرطي خفيف) · 1 = «فاتح» (تبييض أقوى). */
    static int filterMode(Context c) { return prefs(c).getInt("filterMode", 0); }
    static void setFilterMode(Context c, int mode) {
        prefs(c).edit().putInt("filterMode", mode).apply();
    }
    /** إزالة ظل/كرمشة الورق: خيار منفصل مقفول افتراضيًا — مش بيتطبّق غير لما المستخدم يشغّله. */
    static boolean creaseFix(Context c) { return prefs(c).getBoolean("creaseFix", false); }
    /** تحسينات كشف السطور في قراءة الرقم (فصل البلوكات + ثنائية محلية + مقاييس متعددة) — مقفولة افتراضيًا. */
    static boolean enhancedLines(Context c) { return prefs(c).getBoolean("enhancedLines", true); }
    static void setCreaseFix(Context c, boolean on) {
        prefs(c).edit().putBoolean("creaseFix", on).apply();
    }
    static int filter(Context c) {
        // فلتر واحد بس: تفتيح. الاختيار القديم بيتشال مرة واحدة (filtersV3).
        SharedPreferences p = prefs(c);
        if (!p.getBoolean("filtersV3", false)) {
            p.edit().putInt("filter", Img.FILTER_LIGHTEN).putBoolean("filtersV3", true).apply();
        }
        return Img.FILTER_LIGHTEN;
    }

    static int paper(Context c) { return prefs(c).getInt("paper", 0); } // 0 A4, 1 Letter, 2 أصلي
    static int quality(Context c) { return prefs(c).getInt("quality", 2); } // 0 منخفضة 1 متوسطة 2 عالية
    /**
     * مسح أي مفتاح وضع قديم مرة واحدة — الوضع بقى في {@link CamMode} في الذاكرة،
     * مش في التخزين، عشان الكاميرا تفتح على «سريع» في كل تشغيل.
     */
    static void purgeModePrefs(Context c) {
        try {
            SharedPreferences.Editor e = prefs(c).edit();
            e.remove("fastScan");
            e.remove("auto");
            e.remove("keepOrig");     // الإعداد اتشال نهائيًا — الأصل مش بيتحفظ
            e.remove("skinRemoval");  // فلتر الأصابع اتشال نهائيًا
            e.remove("foldClean");    // فلتر الطيات اتشال نهائيًا
            e.apply();
        } catch (Throwable ignored) {
        }
    }

    /** حساسية الالتقاط في المسح السريع: 0 متوازن، 1 متحفظ (الافتراضي). */
    static int captureSens(Context c) { return prefs(c).getInt("captureSens", 1); }

    /** «قص ذكي» على حدود الورقة (CropGuard) — تجريبي ومقفول افتراضيًا. */

    /** شريط الفلاتر مفتوح في الكاميرا؟ (افتراضي: مفتوح) */
    static boolean filtersOpen(Context c) { return prefs(c).getBoolean("filtersOpen", true); }

    static void setFiltersOpen(Context c, boolean v) {
        prefs(c).edit().putBoolean("filtersOpen", v).apply();
    }

    /** مغناطيس الزوايا (لصق تلقائي للحواف) — مقفول افتراضيًا. */
    static boolean magnetOn(Context c) { return prefs(c).getBoolean("magnet", false); }

    private static float clampf(float v, float lo, float hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    /** قوة Magic Pro 0.30–1.00 (افتراضي 0.85). المفتاح القديم magicStrength بيفضل مقروء. */
    static float proStrength(Context c) {
        return clampf(prefs(c).getFloat("proStr",
                prefs(c).getFloat("magicStrength", 0.85f)), 0.30f, 1f);
    }

    static void setProStrength(Context c, float v) {
        float x = clampf(v, 0.30f, 1f);
        prefs(c).edit().putFloat("proStr", x).putFloat("magicStrength", x).apply();
    }

    /** تشبع Magic Pro 0.60–1.60 (افتراضي 1.00 = زي ما هو). */
    static float proSat(Context c) {
        return clampf(prefs(c).getFloat("proSat", 1.00f), 0.60f, 1.60f);
    }

    static void setProSat(Context c, float v) {
        prefs(c).edit().putFloat("proSat", clampf(v, 0.60f, 1.60f)).apply();
    }

    /** قوة «نص/تفتيح» 0.30–1.00. */
    static float textStrength(Context c) {
        return clampf(prefs(c).getFloat("textStr", 0.85f), 0.30f, 1f);
    }

    static void setTextStrength(Context c, float v) {
        prefs(c).edit().putFloat("textStr", clampf(v, 0.30f, 1f)).apply();
    }

    /** تشبع «نص/تفتيح» 0.60–1.60. */
    static float textSat(Context c) {
        return clampf(prefs(c).getFloat("textSat", 1.00f), 0.60f, 1.60f);
    }

    static void setTextSat(Context c, float v) {
        prefs(c).edit().putFloat("textSat", clampf(v, 0.60f, 1.60f)).apply();
    }

    /** توافق مع الكود القديم: قوة ماجيك = قوة Magic Pro. */
    static float magicStrength(Context c) {
        return proStrength(c);
    }

    static void setMagicStrength(Context c, float v) {
        setProStrength(c, v);
    }
    static boolean sound(Context c) { return prefs(c).getBoolean("sound", true); }
    static int captureQuality(Context c) { return prefs(c).getInt("captureQuality", 2); } // 0 خفيفة 1 متوسطة 2 عالية
    static boolean torchDefault(Context c) { return prefs(c).getBoolean("torch", true); }
    /** هدف حجم كل PDF في جلسة المسح بالكيلوبايت؛ 0 = بدون حد. */
    static int targetKb(Context c) {
        int v = prefs(c).getInt("targetKb", 0);
        // 500 كان الافتراضي القديم — بيضغط الورق الرسمي بلا داعي، فبيتعامل كـ«بدون حد»
        return v == 500 ? 0 : v;
    } // 0 = بدون حد = أعلى جودة

    static void setPaper(Context c, int v) { prefs(c).edit().putInt("paper", v).apply(); }

    /** 0 A4 · 1 Letter · 2 أصلي · 3 A5 */
    static int paperPts(Context c) {
        int p = paper(c);
        if (p == 1) return 792;
        if (p == 3) return 595;
        return 842;
    }
    /** هامش أمان الاقتصاص حول الورقة المكتشفة بالنسبة المئوية 0..2. */
    static float cropMarginPct(Context c) { return prefs(c).getFloat("cropMarginPct", 0.7f); }

    // ---- معايرة منطقة الورقة (كسور من الإطار) ----
    static float[] calibration(Context c) {
        SharedPreferences p = prefs(c);
        return new float[]{
                p.getFloat("cal_l", 0.08f), p.getFloat("cal_t", 0.05f),
                p.getFloat("cal_r", 0.92f), p.getFloat("cal_b", 0.95f)};
    }

    /** لف الصفحة تلقائيًا لو النص مايل (افتراضي: مقفول — اللف اليدوي في المحرر). */
    static boolean autoUpright(Context c) { return prefs(c).getBoolean("autoUpright", false); }

    /** منع إطفاء الشاشة أثناء العمل (افتراضي: مفعّل). */
    static boolean keepScreenOn(Context c) { return prefs(c).getBoolean("keepScreenOn", true); }

    /** هل المستخدم حفظ معايرة بنفسه؟ (لو لأ، إطار القص الاحتياطي = الإطار الكامل) */
    static boolean hasCalibration(Context c) {
        return prefs(c).contains("cal_l");
    }

    static void saveCalibration(Context c, float[] cal) {
        prefs(c).edit()
                .putFloat("cal_l", cal[0]).putFloat("cal_t", cal[1])
                .putFloat("cal_r", cal[2]).putFloat("cal_b", cal[3])
                .apply();
    }
}
