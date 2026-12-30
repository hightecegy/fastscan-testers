package com.mahmoud.fastscanner;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.pdf.PdfRenderer;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.ParcelFileDescriptor;
import android.provider.Settings;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.documentfile.provider.DocumentFile;

import com.google.android.gms.tasks.OnFailureListener;
import com.google.android.gms.tasks.OnSuccessListener;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.Text;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.latin.TextRecognizerOptions;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * قرارات من فولدر: يقرا رقم القرار من اسم كل ملف PDF، يعرض قائمة للمراجعة،
 * وبعدها يشغّل تسلسل الإدخال في الموقع (SmcFlow) اللي بيوقف قبل «حفظ».
 */
public class SmcBatchActivity extends Activity {
    private int themeSeen;

    private static final int REQ_TREE = 9201;
    private static final int REQ_PERM = 9202;
    private static final int REQ_NUMCAM = 9203;
    private static final Pattern DECISION = Pattern.compile("(20\\d{10})");

    private LinearLayout list;
    private TextView status;
    private TextView startBtn;
    private final List<Row> rows = new ArrayList<Row>();
    private boolean wantRescan = false;
    private int pendingRow = -1;

    static final class Row {
        String name = "";
        String path = "";   // ملف على الجهاز
        String uri = "";    // أو Uri من المنتقي
        String number = "";
        String invoice = "";
        long size = 0;
        String state = "لسه";
        String scanned = "";
        java.util.List<String> cands = new java.util.ArrayList<String>();
    }

    /** ترتيب الاستخراج: تصحيح محفوظ ← اسم الملف ← (OCR بعدين). */
    private void applyAuto(Row r) {
        String fix = NumFix.get(this, r.name, r.size);
        if (!fix.isEmpty()) { r.number = fix; r.state = "من تصحيحك"; }
        else {
            String fromName = NumPick.decisionFromName(r.name);
            if (!fromName.isEmpty()) { r.number = fromName; r.state = "من الاسم"; }
            else r.state = "محتاج مراجعة";
        }
        r.invoice = NumPick.invoiceFromName(r.name);
        int dot = r.name.lastIndexOf('.');
        r.cands = NumPick.candidates(dot > 0 ? r.name.substring(0, dot) : r.name);
        if (r.cands.size() > 1) {
            // أكتر من مرشح بنفس الطول: مش بنختار — «محتاج مراجعة» والاقتراحات معروضة
            r.number = "";
            r.state = "محتاج مراجعة";
        } else if (r.state.equals("محتاج مراجعة") && r.cands.size() == 1) {
            r.number = r.cands.get(0);
            r.state = "من الاسم";
        }
    }

    /** اختيار من المرشحين — بيتعلم للاسم ده. */
    private void pickCandidate(final Row r) {
        if (r.cands == null || r.cands.isEmpty()) { toast("مفيش اقتراحات للملف ده"); return; }
        final CharSequence[] items = new CharSequence[r.cands.size()];
        for (int i = 0; i < r.cands.size(); i++) items[i] = r.cands.get(i);
        Ui.dialog(this)
                .setTitle("اقتراحات — " + r.name)
                .setItems(items, new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int which) {
                        r.number = r.cands.get(which);
                        r.state = "من تصحيحك";
                        NumFix.put(SmcBatchActivity.this, r.name, r.size, r.number);
                        Diag.log("smc", "pick " + r.name + " -> " + r.number);
                        status.setText(accuracyLine());
                        renderRows();
                    }
                })
                .setNegativeButton("إلغاء", null)
                .show();
    }

    /** رقم القرار من اسم الملف: أطول تسلسل 12 رقم يبدأ بـ20. */
    static String numberFromName(String name) {
        if (name == null) return "";
        String base = name;
        int dot = base.lastIndexOf('.');
        if (dot > 0) base = base.substring(0, dot);
        Matcher m = Pattern.compile("\\d{12}").matcher(base);
        String best = "";
        while (m.find()) {
            String c = m.group();
            if (c.startsWith("20") && c.length() > best.length()) best = c;
        }
        return best;
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        try { Ui.applyTheme(this); } catch (Throwable ignored) {}
        Ui.lockLtr(this);
        themeSeen = Ui.themeStamp;
        buildUi();
    }

    private void buildUi() {
        LinearLayout root = Ui.column(this);
        root.setBackgroundColor(Ui.BG);

        LinearLayout top = Ui.row(this);
        top.setBackgroundColor(0xFF0A1120);
        top.setPadding(Ui.dp(this, 8), Ui.dp(this, 6), Ui.dp(this, 8), Ui.dp(this, 6));
        ImageView back = Icons.button(this, Icons.BACK, 0xFFFFFFFF, new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });
        top.addView(back);
        top.addView(Ui.text(this, "قرارات من فولدر", 15, 0xFFFFFFFF, true), Ui.weight(1f));
        root.addView(top);

        LinearLayout bar = Ui.row(this);
        bar.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 4));
        TextView cam = chip("فولدر CamScanner", Ui.ON_ACCENT, Ui.AMBER_ACCENT);
        cam.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openCamScannerFolder(); }
        });
        bar.addView(cam);
        TextView other = chip("فولدر تاني", 0xFFFFFFFF, 0xFF0A1120);
        other.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { pickFolder(); }
        });
        Ui.margins(other, this, 8, 0, 0, 0);
        bar.addView(other);
        TextView read = chip("اقرا القرارات", 0xFFB9C6C2, 0x22FFFFFF);
        read.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { readAll(); }
        });
        Ui.margins(read, this, 8, 0, 0, 0);
        bar.addView(read);
        root.addView(bar);

        status = Ui.muted(this, "هيقرا رقم القرار من اسم كل ملف PDF", 11.5f);
        status.setPadding(Ui.dp(this, 14), Ui.dp(this, 4), Ui.dp(this, 14), Ui.dp(this, 6));
        root.addView(status);

        LinearLayout tableCard = DecUi.card(this);
        tableCard.setPadding(Ui.dp(this, 10), Ui.dp(this, 8), Ui.dp(this, 10), Ui.dp(this, 8));
        tableCard.addView(DecUi.sectionLabel(this, "الملفات"));
        list = Ui.column(this);
        tableCard.addView(list);
        ScrollView sc = new ScrollView(this);
        sc.addView(tableCard);
        root.addView(sc, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        startBtn = Ui.text(this, "ابدأ الإدخال في الموقع (بيقف قبل «حفظ»)", 13, Ui.ON_ACCENT, true);
        startBtn.setGravity(android.view.Gravity.CENTER);
        startBtn.setBackground(Ui.bg(Ui.AMBER_ACCENT, 14, this));
        startBtn.setPadding(0, Ui.dp(this, 12), 0, Ui.dp(this, 12));
        Ui.margins(startBtn, this, 12, 4, 12, 14);
        startBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { startFlow(); }
        });
        root.addView(startBtn);

        TextView exp = Ui.text(this, "تصدير النتيجة (CSV يفتح في إكسل)", 12, 0xFFB9C6C2, true);
        exp.setGravity(android.view.Gravity.CENTER);
        exp.setBackground(Ui.bg(0x22FFFFFF, 12, this));
        exp.setPadding(0, Ui.dp(this, 10), 0, Ui.dp(this, 10));
        Ui.margins(exp, this, 12, 0, 12, 12);
        exp.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { exportCsv(); }
        });
        root.addView(exp);

        setContentView(root);
        autoOpenCamScanner();
    }

    /** الافتراضي: يقرا فولدر CamScanner على طول من غير ما يطلب اختيار. */
    private void autoOpenCamScanner() {
        try {
            File d = camScannerDir();
            boolean ok;
            if (Build.VERSION.SDK_INT >= 30) ok = Environment.isExternalStorageManager();
            else ok = Build.VERSION.SDK_INT < 23
                    || checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
            if (ok && d != null && d.exists()) scanDir(d);
            else if (ok) status.setText("مفيش فولدر CamScanner في التنزيلات — دوس «فولدر تاني»");
        } catch (Throwable t) {
            Diag.log("smc", "auto scan fail " + t);
        }
    }

    private TextView chip(String label, int textColor, int bg) {
        TextView t = Ui.text(this, label, 12, textColor, true);
        t.setBackground(Ui.bg(bg, 12, this));
        t.setPadding(Ui.dp(this, 12), Ui.dp(this, 8), Ui.dp(this, 12), Ui.dp(this, 8));
        return t;
    }

    // ---------------- الفولدر ----------------

    private File camScannerDir() {
        File d = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "CamScanner");
        if (d.exists()) return d;
        File d2 = new File(Environment.getExternalStorageDirectory(), "CamScanner");
        return d2.exists() ? d2 : d;
    }

    private void openCamScannerFolder() {
        File d = camScannerDir();
        if (Build.VERSION.SDK_INT >= 30) {
            if (!Environment.isExternalStorageManager()) {
                wantRescan = true;
                Ui.dialog(this)
                        .setTitle("صلاحية قراءة الفولدر")
                        .setMessage("Scanak محتاج يشوف ملفات PDF في فولدر CamScanner على الجهاز. الصلاحية دي بتقرا الملفات بس.")
                        .setPositiveButton("افتح الإعدادات", new android.content.DialogInterface.OnClickListener() {
                            @Override public void onClick(android.content.DialogInterface d2, int w) {
                                try {
                                    Intent i = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION);
                                    i.setData(Uri.parse("package:" + getPackageName()));
                                    startActivity(i);
                                } catch (Throwable t) {
                                    try {
                                        startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
                                    } catch (Throwable t2) { toast("تعذر فتح الإعدادات"); }
                                }
                            }
                        })
                        .setNegativeButton("إلغاء", null)
                        .show();
                return;
            }
        } else if (Build.VERSION.SDK_INT >= 23
                && checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            wantRescan = true;
            requestPermissions(new String[]{Manifest.permission.READ_EXTERNAL_STORAGE}, REQ_PERM);
            return;
        }
        scanDir(d);
    }

    @Override protected void onResume() {
        super.onResume();
        // الثيم اتغيّر واحنا في الخلفية؟ نعيد بناء الشاشة عشان الألوان تبقى صح
        if (themeSeen != 0 && themeSeen != Ui.themeStamp) { themeSeen = Ui.themeStamp; recreate(); return; }
        mergeFlowResults();
        if (wantRescan) {
            boolean ok = Build.VERSION.SDK_INT < 30
                    ? checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
                    : Environment.isExternalStorageManager();
            if (ok) { wantRescan = false; scanDir(camScannerDir()); }
        }
    }

    @Override public void onRequestPermissionsResult(int req, String[] p, int[] r) {
        super.onRequestPermissionsResult(req, p, r);
        if (req == REQ_PERM) {
            if (r.length > 0 && r[0] == PackageManager.PERMISSION_GRANTED) { wantRescan = false; scanDir(camScannerDir()); }
            else toast("الصلاحية مرفوضة — استخدم «فولدر تاني»");
        }
    }

    private void scanDir(File dir) {
        rows.clear();
        list.removeAllViews();
        if (dir == null || !dir.exists()) {
            status.setText("مفيش فولدر CamScanner — جرّب «فولدر تاني»");
            renderRows();
            return;
        }
        collect(dir, 0);
        finishScan("CamScanner");
    }

    private void collect(File dir, int depth) {
        if (depth > 3 || dir == null) return;
        File[] fs = dir.listFiles();
        if (fs == null) return;
        for (File f : fs) {
            if (f.isDirectory()) { collect(f, depth + 1); continue; }
            String n = f.getName();
            if (!n.toLowerCase().endsWith(".pdf")) continue;
            Row r = new Row();
            r.name = n;
            r.path = f.getAbsolutePath();
            r.size = f.length();
            applyAuto(r);
            rows.add(r);
        }
    }

    private void pickFolder() {
        try {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
            startActivityForResult(i, REQ_TREE);
        } catch (Throwable t) {
            toast("تعذر فتح الفولدرات");
        }
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_NUMCAM) {
            if (res == RESULT_OK && data != null) {
                String n = data.getStringExtra(NumScanActivity.EXTRA_NUMBER);
                if (n != null && n.matches("20\\d{10}") && pendingRow >= 0 && pendingRow < rows.size()) {
                    Row r = rows.get(pendingRow);
                    r.number = n;
                    r.scanned = n;
                    r.state = "من تصويرك";
                    NumFix.put(this, r.name, r.size, n);
                    Diag.log("smc", "camera number " + r.name + " -> " + n);
                    status.setText(accuracyLine());
                    renderRows();
                }
            }
            pendingRow = -1;
            return;
        }
        if (req != REQ_TREE || res != RESULT_OK || data == null || data.getData() == null) return;
        Uri tree = data.getData();
        try {
            getContentResolver().takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (Throwable ignored) {}
        DocumentFile dir = DocumentFile.fromTreeUri(this, tree);
        if (dir == null) { toast("تعذر قراءة الفولدر"); return; }
        rows.clear();
        list.removeAllViews();
        for (DocumentFile f : dir.listFiles()) {
            String n = f.getName() == null ? "" : f.getName();
            if (!n.toLowerCase().endsWith(".pdf")) continue;
            Row r = new Row();
            r.name = n;
            r.uri = f.getUri().toString();
            r.size = f.length();
            applyAuto(r);
            rows.add(r);
        }
        finishScan("فولدر مختار");
    }

    private void finishScan(String source) {
        status.setText(rows.isEmpty() ? "مفيش ملفات PDF — جرّب فولدر تاني"
                : source + ": " + rows.size() + " ملف\n" + accuracyLine());
        renderRows();
    }

    /** تقرير الدقة: من الاسم / من تصحيحك / OCR / محتاج مراجعة. */
    private String accuracyLine() {
        int byName = 0, byFix = 0, byOcr = 0, byCam = 0, manual = 0, review = 0;
        for (Row r : rows) {
            if (r.state.startsWith("من الاسم")) byName++;
            else if (r.state.startsWith("من تصحيحك")) byFix++;
            else if (r.state.startsWith("OCR")) byOcr++;
            else if (r.state.startsWith("من تصويرك")) byCam++;
            else if (r.state.startsWith("يدوي")) manual++;
            else if (r.state.startsWith("مرشحين")) review++;
            else review++;
        }
        return "من الاسم: " + byName + " · من تصحيحك: " + byFix
                + " · بالكاميرا: " + byCam + " · بالـOCR: " + byOcr + " · يدوي: " + manual
                + " · محتاج مراجعة: " + review;
    }

    // ---------------- القائمة ----------------

    private void renderRows() {
        list.removeAllViews();
        for (int i = 0; i < rows.size(); i++) {
            final Row r = rows.get(i);
            final int index = i;
            String num = r.number == null ? "" : r.number;
            LinearLayout row = DecUi.tableRow(this, i + 1, r.name, num,
                    num.isEmpty() ? "محتاج مراجعة" : (r.state == null || r.state.isEmpty() ? "تم" : r.state),
                    new View.OnClickListener() {
                        @Override public void onClick(View v) { scanRow(index); }
                    });
            list.addView(row);
            if (r.invoice != null && r.invoice.length() > 0) {
                TextView inv = Ui.muted(this, "فاتورة: " + r.invoice, 10.5f);
                inv.setPadding(Ui.dp(this, 44), 0, 0, Ui.dp(this, 4));
                list.addView(inv);
            }
            if (i < rows.size() - 1) list.addView(Ui.divider(this));
        }
    }

    private void scanRow(int index) {
        pendingRow = index;
        try {
            startActivityForResult(new Intent(this, NumScanActivity.class), REQ_NUMCAM);
        } catch (Throwable t) {
            toast("تعذر فتح الكاميرا: " + t.getClass().getSimpleName());
        }
    }

    private void editNumber(final Row r) {
        final android.widget.EditText et = new android.widget.EditText(this);
        et.setText(r.number);
        et.setHint("12 رقم");
        et.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        Ui.dialog(this)
                .setTitle("رقم القرار — " + r.name)
                .setView(et)
                .setPositiveButton("حفظ", new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) {
                        String typed = et.getText().toString().replace(" ", "").trim();
                        r.number = typed;
                        if (typed.matches("20\\d{10}")) {
                            r.state = "من تصحيحك";
                            NumFix.put(SmcBatchActivity.this, r.name, r.size, typed);
                            Diag.log("smc", "manual fix " + r.name + " -> " + typed);
                        } else {
                            r.state = "محتاج مراجعة";
                        }
                        status.setText(accuracyLine());
                        renderRows();
                    }
                })
                .setNegativeButton("إلغاء", null)
                .show();
    }

    // ---------------- OCR fallback ----------------

    private void readAll() {
        if (rows.isEmpty()) { toast("اختار فولدر فيه PDF الأول"); return; }
        status.setText("جارٍ قراءة الملفات اللي اسمها مفيهوش رقم…");
        new Thread(new Runnable() {
            @Override public void run() {
                for (final Row r : rows) {
                    if (!r.number.isEmpty()) continue;
                    String text = ocrFirstPage(r);
                    java.util.List<String> cands = text == null
                            ? new java.util.ArrayList<String>()
                            : NumPick.candidates(NumPick.normalizeDigits(text));
                    if (cands.size() == 1) {
                        r.number = cands.get(0);
                        r.state = "OCR";
                        if (r.invoice == null || r.invoice.isEmpty()) r.invoice = NumPick.invoice(text);
                    } else {
                        r.number = "";
                        r.state = "محتاج مراجعة";
                        r.cands = cands;
                    }
                    Diag.log("smc", "ocr " + r.name + " -> " + r.number);
                    runOnUiThread(new Runnable() { @Override public void run() { renderRows(); } });
                }
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        status.setText("خلص القراءة\n" + accuracyLine());
                    }
                });
            }
        }).start();
    }

    private String ocrFirstPage(Row r) {
        ParcelFileDescriptor pfd = null;
        PdfRenderer renderer = null;
        try {
            if (!r.path.isEmpty()) pfd = ParcelFileDescriptor.open(new File(r.path), ParcelFileDescriptor.MODE_READ_ONLY);
            else pfd = getContentResolver().openFileDescriptor(Uri.parse(r.uri), "r");
            if (pfd == null) return null;
            renderer = new PdfRenderer(pfd);
            if (renderer.getPageCount() < 1) return null;
            PdfRenderer.Page page = renderer.openPage(0);
            int w = Math.min(2000, page.getWidth() * 3);
            int h = Math.max(1, page.getHeight() * w / Math.max(1, page.getWidth()));
            Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            bmp.eraseColor(0xFFFFFFFF);
            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
            page.close();
            final String[] out = new String[1];
            final Object lock = new Object();
            InputImage img = InputImage.fromBitmap(bmp, 0);
            TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
                    .process(img)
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
            bmp.recycle();
            return out[0];
        } catch (Throwable t) {
            Diag.log("smc", "ocr fail " + t);
            return null;
        } finally {
            try { if (renderer != null) renderer.close(); } catch (Throwable ignored) {}
            try { if (pfd != null) pfd.close(); } catch (Throwable ignored) {}
        }
    }

    // ---------------- تشغيل التسلسل ----------------

    private void startFlow() {
        List<SmcFlow.Item> items = new ArrayList<SmcFlow.Item>();
        // العناصر اللي ملفها مش على الجهاز: تتعلّم وتتشال من القائمة قبل ما توقف الدفعة
        List<Row> missing = new ArrayList<Row>();
        for (Row r : rows) {
            boolean has = false;
            try { has = (r.path != null && !r.path.isEmpty() && new java.io.File(r.path).exists()); } catch (Throwable ignored) {}
            if (!has && r.uri != null && !r.uri.isEmpty()) has = true;
            if (!has) { r.state = "ناقص — مفيش ملف"; missing.add(r); }
        }
        if (!missing.isEmpty()) {
            rows.removeAll(missing);
            StringBuilder sb = new StringBuilder();
            for (Row r : missing) { if (sb.length() > 0) sb.append(" · "); sb.append(r.name); }
            Diag.log("smcflow", "MISSING " + sb);
            toast("اتشالوا من القائمة (مفيش ملف): " + sb);
            renderRows();
        }
        for (Row r : rows) {
            if (r.number.isEmpty()) continue;
            SmcFlow.Item it = new SmcFlow.Item();
            it.name = r.name;
            it.number = r.number;
            it.invoice = r.invoice;
            it.path = r.path;
            it.uri = r.uri;
            items.add(it);
        }
        if (items.isEmpty()) { toast("مفيش ملف برقم قرار صالح"); return; }
        int skipped = rows.size() - items.size();
        Ui.dialog(this)
                .setTitle("ابدأ الإدخال في الموقع؟")
                .setMessage(items.size() + " ملف هيتنفذ بالترتيب" +
                        (skipped > 0 ? " · " + skipped + " ملف بدون رقم هيتم تخطيه" : "") +
                        "\n\nالتسلسل بيوقف قبل «حفظ» نهائي. راجع رقم كل ملف الأول.")
                .setPositiveButton("ابدأ", new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) {
                        SmcFlow.get().setItems(items);
                        try { SmcFlow.get().setAutoSave(!Store.prefs(SmcBatchActivity.this).getBoolean("askBeforeSave", false)); } catch (Throwable ignored) {}
                        Intent i = new Intent(SmcBatchActivity.this, SmcActivity.class);
                        i.putExtra("flow", true);
                        startActivity(i);
                    }
                })
                .setNegativeButton("إلغاء", null)
                .show();
    }

    /** لو التسلسل اشتغل، نرجّع حالة كل ملف للقائمة. */
    private void mergeFlowResults() {
        List<SmcFlow.Item> done = SmcFlow.get().items();
        if (done == null || done.isEmpty() || rows.isEmpty()) return;
        int changed = 0;
        for (Row r : rows) {
            for (SmcFlow.Item it : done) {
                if (it.name.equals(r.name)) {
                    if (!it.state.equals("لسه") && !it.state.equals(r.state)) { r.state = it.state; changed++; }
                    break;
                }
            }
        }
        if (changed > 0) { status.setText(accuracyLine()); renderRows(); }
    }

    /** تصدير نتيجة كل ملف كـCSV (بيفتح في إكسل). */
    private void exportCsv() {
        List<SmcFlow.Item> items = SmcFlow.get().items();
        if (items == null || items.isEmpty()) {
            items = new ArrayList<SmcFlow.Item>();
            for (Row r : rows) {
                SmcFlow.Item it = new SmcFlow.Item();
                it.name = r.name;
                it.number = r.number;
                it.invoice = r.invoice;
                it.state = r.state;
                items.add(it);
            }
        }
        if (items.isEmpty()) { toast("مفيش ملفات للتصدير"); return; }
        final java.util.List<SmcFlow.Item> its = items;
        new Thread(new Runnable() {
            @Override public void run() {
                String path = "";
                String err = "";
                try {
                    path = CsvOut.saveToDownloads(SmcBatchActivity.this, "", its);
                } catch (Throwable t) { err = String.valueOf(t); }
                final String p0 = path, e0 = err;
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (!e0.isEmpty()) { toast("تعذر التصدير: " + e0); return; }
                        toast(p0.isEmpty() ? "اتعمل CSV — شاركه من زر المشاركة" : "اتحفظ في: " + p0);
                    }
                });
            }
        }).start();
    }

    private void toast(String s) {
        android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_SHORT).show();
    }
}
