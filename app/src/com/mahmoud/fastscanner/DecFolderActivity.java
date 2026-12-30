package com.mahmoud.fastscanner;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * فولدرات القرارات: قائمة الفولدرات من التخزين + 3 أنواع (PDF / صور / صورتين)،
 * «تجهيز الملفات» لـPDF صفحة واحدة، تصوير بكاميرا التطبيق أو جوجل، وترقيم متسلسل.
 * كل النوافذ داخل التطبيق (مفيش نوافذ نظام)، وأي خطأ بيظهر على الشاشة مش بيختفي.
 */
public class DecFolderActivity extends Activity {
    private int themeSeen;

    private static final int REQ_PICK_PDF = 9401;
    private static final int REQ_PICK_IMG = 9402;
    private static final int REQ_NUMCAM = 9403;
    private static final int REQ_PICK_DRIVE = 9404;

    private final java.util.concurrent.ExecutorService thumbExec =
            java.util.concurrent.Executors.newSingleThreadExecutor();

    private FrameLayout rootFrame;
    private LinearLayout foldersBox;
    private LinearLayout filesBox;
    private TextView titleView;
    private TextView kindView;
    private TextView status;
    private TextView logView;
    private TextView emptyView;
    private LinearLayout summaryHolder;
    private TextView askLabel;
    private TextView askState;
    private Toggle askSwitch;
    private TextView closedLabel;
    private TextView closedState;
    private Toggle closedSwitch;
    private String folder = "";
    private String pendingDocId = "";
    private boolean drivePending = false;
    private boolean listMode = true;
    private boolean preparing = false;
    private PrepJob.Listener prepListener;
    private LinearLayout importRow = null;
    private TextView shootBtn = null;
    private LinearLayout actions2 = null;
    private boolean autoPrepared = false;
    private boolean pendingStart = false;
    private String preparedFolder = null;
    private LinearLayout pairRow;
    private String lastPairSig = "";
    private TextView prepBtn = null;
    private final java.util.Set<String> selected = new java.util.HashSet<String>();
    private LinearLayout selRow = null;
    private LinearLayout mainCol = null;
    private TextView selSave = null, selDel = null;
    private LinearLayout actionsHolder;
    private LinearLayout filesCard;
    private LinearLayout foldersCard;
    private FrameLayout pickOverlay;
    private LinearLayout pickList;
    private TextView pickCounter;
    private java.util.Set<String> pickSkip = new java.util.HashSet<String>();
    private final List<FolderKit.Prepared> prepared = new ArrayList<FolderKit.Prepared>();

    private int d(float v) { return Ui.dp(this, v); }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        try { Ui.applyTheme(this); } catch (Throwable ignored) {}
        Ui.lockLtr(this);
        themeSeen = Ui.themeStamp;
        preparing = PrepJob.isRunning();   // لو رجعنا والتجهيز شغال، نبقى عارفين من الأول
        rootFrame = new FrameLayout(this);
        rootFrame.setBackgroundColor(Ui.BG);
        setContentView(rootFrame);
        try {
            buildUi();
        } catch (Throwable t) {
            Crash.log(this, "decfolder-ui", t);
            fatal("خطأ في بناء الشاشة", t);
            return;
        }
        try {
            String f = DecBatch.activeFolder(this);
            List<String> all = Store.allFolders(this);
            if (f == null || f.isEmpty() || !all.contains(f)) f = all.isEmpty() ? "" : all.get(0);
            folder = f;
            applyRedoReturn();
            Diag.log("nav", "dec folders create recreate=" + (b != null) + " listMode=" + listMode
                    + " folder=" + folder);
            refresh();
        } catch (Throwable t) {
            Crash.log(this, "decfolder-load", t);
            fatal("خطأ في قراءة الفولدرات", t);
        }
    }

    /** شاشة خطأ واضحة بدل الشاشة البيضا. */
    private void fatal(String what, Throwable t) {
        try {
            LinearLayout box = Ui.column(this);
            box.setPadding(d(16), d(40), d(16), d(16));
            TextView h = Ui.text(this, what, 15, Ui.RED, true);
            box.addView(h);
            TextView m = Ui.muted(this, String.valueOf(t), 11.5f);
            box.addView(m);
            TextView again = primary("رجوع");
            Ui.margins(again, this, 0, 14, 0, 0);
            again.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { finish(); }
            });
            box.addView(again);
            rootFrame.addView(box);
        } catch (Throwable ignored) {}
    }

    private void buildUi() {
        LinearLayout root = Ui.column(this);
        rootFrame.addView(root, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // ---------- هوية HIGHTEC (هيدر) ----------
        LinearLayout brandTop = Ui.column(this);
        brandTop.setPadding(d(14), d(10), d(14), 0);
        brandTop.addView(Brand.headerWithLine(this));
        root.addView(brandTop);

        // ---------- شريط علوي ----------
        LinearLayout top = Ui.row(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(d(10), d(8), d(10), d(2));
        ImageView back = Icons.button(this, Icons.BACK, Ui.TEXT, new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (!listMode) { listMode = true; refresh(); }
                else finish();
            }
        });
        top.addView(back);
        LinearLayout titles = Ui.column(this);
        titleView = Ui.title(this, "فولدرات القرارات", 18);
        kindView = Ui.muted(this, "", 11);
        titles.addView(titleView);
        titles.addView(kindView);
        Ui.margins(titles, this, 8, 0, 8, 0);
        top.addView(titles, Ui.weight(1f));
        TextView nf = primary("+ فولدر جديد");
        nf.setMinHeight(d(44));
        nf.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                logAction("دست «+ فولدر جديد»");
                openNewFolderSheet();
            }
        });
        top.addView(nf);
        root.addView(top);

        // ---------- المحتوى ----------
        ScrollView sc = new ScrollView(this);
        LinearLayout col = Ui.column(this);
        col.setPadding(d(14), d(6), d(14), d(16));
        sc.addView(col);
        root.addView(sc, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        actionsHolder = Ui.column(this);
        col.addView(actionsHolder);

        LinearLayout actions = Ui.row(this);
        final TextView prep = primary("تجهيز الملفات");
        prepBtn = prep;
        prep.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { guard("تجهيز", new Runnable() { public void run() { prepareAll(); } }); }
        });
        actions.addView(prep, Ui.weight(1f));
        LinearLayout.LayoutParams sp = Ui.weight(1f);
        sp.setMargins(d(8), 0, 0, 0);
        shootBtn = secondary("صوّر فاتورة");
        TextView shoot = shootBtn;
        shoot.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { guard("تصوير", new Runnable() { public void run() { cameraSheet(); } }); }
        });
        actions.addView(shoot, sp);
        Ui.margins(actions, this, 0, 6, 0, 0);
        actionsHolder.addView(actions);

        actions2 = Ui.row(this);
        TextView imp = secondary("استيراد ملفات");
        imp.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { guard("استيراد", new Runnable() { public void run() { importFiles(); } }); }
        });
        actions2.addView(imp, Ui.weight(1f));

        importRow = Ui.row(this);
        TextView impImg = secondary("استيراد صور من الجاليري");
        impImg.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { guard("صور الجاليري", new Runnable() { public void run() { pickGalleryImages(); } }); }
        });
        importRow.addView(impImg, Ui.weight(1f));
        LinearLayout.LayoutParams spI = Ui.weight(1f);
        spI.setMargins(d(8), 0, 0, 0);
        TextView impDir = secondary("استيراد فولدر");
        impDir.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { guard("فولدر صور", new Runnable() { public void run() { pickImageFolder(); } }); }
        });
        importRow.addView(impDir, spI);
        Ui.margins(importRow, this, 0, 6, 0, 0);
        actionsHolder.addView(importRow);
        LinearLayout.LayoutParams sp2 = Ui.weight(1f);
        sp2.setMargins(d(8), 0, 0, 0);
        // زرار «صورتين من الجهاز» — بيتحكم في ظهوره refresh() حسب نوع الفولدر
        TextView twoImg = secondary("3 صور من الجهاز");
        twoImg.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                guard("3 صور", new Runnable() { public void run() { pickPairImages(); } });
            }
        });
        pairRow = Ui.row(this);
        pairRow.addView(twoImg, Ui.weight(1f));
        Ui.margins(pairRow, this, 0, 6, 0, 0);
        pairRow.setVisibility(View.GONE);
        actionsHolder.addView(pairRow);
        // «بدء جلسة» اتشال — «صوّر فاتورة» بيعمل نفس الحاجة
        TextView drive2 = secondary("استيراد من درايف");
        drive2.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { guard("درايف", new Runnable() { public void run() { pickFromDrive(); } }); }
        });
        actions2.addView(drive2, sp2);
        Ui.margins(actions2, this, 0, 8, 0, 0);
        actionsHolder.addView(actions2);

        // «اسألني قبل الحفظ» — تبديل بسهمين: ◀ مقفول/مفتوح ▶
        LinearLayout askRow = switchRow("وضع الحفظ", 0);
        actionsHolder.addView(askRow);
        // «ارفع في القرار المنتهي» — نفس شكل التبديل
        LinearLayout closedRow = switchRow("ارفع في القرار المنتهي", 1);
        actionsHolder.addView(closedRow);

        // زرار «ابدأ الكل» ثابت وواضح في شاشة الفولدر
        LinearLayout startBar = Ui.row(this);
        TextView startAllBtn = primary("ابدأ الكل");
        startAllBtn.setMinHeight(d(46));
        startAllBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { startAll(!askBeforeSave()); }
        });
        startBar.addView(startAllBtn, Ui.weight(1f));
        Ui.margins(startBar, this, 0, d(10), 0, 0);
        col.addView(startBar);

        status = Ui.muted(this, "", 11.5f);
        status.setPadding(0, d(8), 0, 0);
        col.addView(status);
        logView = Ui.muted(this, "", 10.5f);
        logView.setPadding(0, d(2), 0, 0);
        col.addView(logView);

        // ---------- الفولدرات ----------
        LinearLayout fCard = DecUi.card(this);
        fCard.addView(DecUi.sectionLabel(this, "الفولدرات"));
        foldersBox = Ui.column(this);
        fCard.addView(foldersBox);
        emptyView = Ui.text(this, "مفيش فولدرات — اضغط «+ فولدر جديد» فوق", 12.5f, Ui.MUTED, false);
        emptyView.setPadding(0, d(10), 0, d(10));
        fCard.addView(emptyView);
        Ui.margins(fCard, this, 0, 10, 0, 0);
        foldersCard = fCard;
        col.addView(fCard);

        // ---------- ملفات الفولدر ----------
        LinearLayout dCard = DecUi.card(this);
        dCard.addView(DecUi.sectionLabel(this, "ملفات الفولدر"));
        filesBox = Ui.column(this);
        dCard.addView(filesBox);
        Ui.margins(dCard, this, 0, 10, 0, 0);
        filesCard = dCard;
        col.addView(dCard);

        summaryHolder = Ui.column(this);
        Ui.margins(summaryHolder, this, 0, 10, 0, 0);
        col.addView(summaryHolder);

        LinearLayout brandFoot = Brand.footer(this);
        Ui.margins(brandFoot, this, 0, 16, 0, 4);
        col.addView(brandFoot);
    }

    private void guard(String what, Runnable r) {
        try { r.run(); }
        catch (Throwable t) {
            Crash.log(this, "decfolder-" + what, t);
            status.setText("خطأ في " + what + ": " + t);
        }
    }

    private void logAction(final String s) {
        Runnable r = new Runnable() {
            @Override public void run() {
                try {
                    String stamp = new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date());
                    logView.setText("آخر خطوة " + stamp + ": " + s);
                } catch (Throwable ignored) {}
            }
        };
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) r.run();
        else runOnUiThread(r);
    }

    // ---------- أزرار ----------

    private TextView primary(String label) {
        TextView t = Ui.text(this, label, 13, Ui.ON_ACCENT, true);
        t.setGravity(Gravity.CENTER);
        t.setBackground(Ui.bg(Ui.AMBER_ACCENT, 12, this));
        t.setPadding(d(12), d(11), d(12), d(11));
        return t;
    }

    private TextView secondary(String label) {
        TextView t = Ui.text(this, label, 13, Ui.TEXT, true);
        t.setGravity(Gravity.CENTER);
        GradientDrawable g = Ui.bg(Ui.CARD, 12, this);
        g.setStroke(d(1), Ui.CARD_STROKE);
        t.setBackground(g);
        t.setPadding(d(12), d(11), d(12), d(11));
        return t;
    }

    // ---------- نافذة داخل التطبيق ----------

    private void sheet(String title, View body, String okText, final Runnable onOk) {
        final FrameLayout overlay = new FrameLayout(this);
        overlay.setBackgroundColor(0xB3000000);
        overlay.setClickable(true);
        overlay.setFocusable(true);
        LinearLayout card = Ui.column(this);
        card.setBackground(Ui.bg(Ui.CARD, 18, this));
        card.setPadding(d(16), d(14), d(16), d(12));
        card.setClickable(true);
        card.addView(Ui.text(this, title, 15, Ui.TEXT, true));
        if (body != null) {
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            bp.setMargins(0, d(10), 0, 0);
            card.addView(body, bp);
        }
        LinearLayout btns = Ui.row(this);
        LinearLayout.LayoutParams rowp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rowp.setMargins(0, d(14), 0, 0);
        final Runnable close = new Runnable() {
            @Override public void run() {
                try { rootFrame.removeView(overlay); } catch (Throwable ignored) {}
            }
        };
        TextView cancel = secondary("إلغاء");
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { close.run(); logAction("قفلت النافذة"); }
        });
        btns.addView(cancel, Ui.weight(1f));
        LinearLayout.LayoutParams okp = Ui.weight(1f);
        okp.setMargins(d(8), 0, 0, 0);
        TextView ok = primary(okText);
        ok.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                try { if (onOk != null) onOk.run(); }
                catch (Throwable t) {
                    Crash.log(DecFolderActivity.this, "decfolder-sheet", t);
                    status.setText("خطأ: " + t);
                }
                close.run();
            }
        });
        btns.addView(ok, okp);
        card.addView(btns, rowp);

        ScrollView wrap = new ScrollView(this);
        wrap.addView(card);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        lp.setMargins(d(18), d(30), d(18), d(30));
        overlay.addView(wrap, lp);
        rootFrame.addView(overlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        logAction("فتحت نافذة «" + title + "»");
    }

    // ---------- فولدر جديد ----------

    private void openNewFolderSheet() {
        LinearLayout body = Ui.column(this);
        final EditText name = new EditText(this);
        name.setHint("اسم الفولدر");
        name.setText(defaultName());
        name.setHintTextColor(Ui.MUTED);
        name.setTextColor(Ui.TEXT);
        name.setTextSize(15f);
        name.setSingleLine(true);
        name.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        GradientDrawable fieldBg = Ui.bg(Ui.CARD, 12, this);
        fieldBg.setStroke(d(1), Ui.CARD_STROKE);
        name.setBackground(fieldBg);
        name.setPadding(d(12), d(12), d(12), d(12));
        LinearLayout.LayoutParams nameLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, d(52));
        nameLp.setMargins(0, d(8), 0, 0);
        body.addView(name, nameLp);
        final TextView nameErr = Ui.text(this, "", 11, Ui.RED, false);
        nameErr.setVisibility(View.GONE);
        body.addView(nameErr);

        final String[] kinds = {FolderKit.KIND_PDF, FolderKit.KIND_IMAGES, FolderKit.KIND_PAIRS};
        String[] labels = {"PDF — ملفات جاهزة من الجهاز",
                "صور — كل صورة فاتورة",
                "صورتين — كل صورتين فاتورة واحدة"};
        final int[] chosen = {1};
        final TextView[] rows = new TextView[3];
        for (int i = 0; i < 3; i++) {
            final int idx = i;
            final TextView t = Ui.text(this, labels[i], 12.5f, Ui.TEXT, i == 1);
            t.setPadding(d(12), d(11), d(12), d(11));
            GradientDrawable g = Ui.bg(i == 1 ? Ui.CHOICE_SEL_BG : Ui.CHOICE_BG, 12, this);
            g.setStroke(d(1), i == 1 ? Ui.AMBER_ACCENT : Ui.CHOICE_STROKE);
            t.setBackground(g);
            LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tp.setMargins(0, d(8), 0, 0);
            t.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    chosen[0] = idx;
                    for (int k = 0; k < rows.length; k++) {
                        boolean sel = k == idx;
                        GradientDrawable gg = Ui.bg(sel ? Ui.CHOICE_SEL_BG : Ui.CHOICE_BG, 12, DecFolderActivity.this);
                        gg.setStroke(d(1), sel ? Ui.AMBER_ACCENT : Ui.CHOICE_STROKE);
                        rows[k].setBackground(gg);
                        rows[k].setTextColor(sel ? Ui.CHOICE_SEL_FG : Ui.TEXT);
                        rows[k].setTypeface(sel ? Ui.bold(DecFolderActivity.this) : Ui.regular(DecFolderActivity.this));
                    }
                }
            });
            rows[i] = t;
            body.addView(t, tp);
        }
        name.requestFocus();
        sheet("فولدر جديد", body, "إنشاء", new Runnable() {
            @Override public void run() {
                String n = name.getText().toString().trim();
                if (n.isEmpty()) {
                    nameErr.setText("اكتب اسم الفولدر");
                    nameErr.setVisibility(View.VISIBLE);
                    name.requestFocus();
                    return;
                }
                Store.createFolder(DecFolderActivity.this, n);
                FolderKit.setKind(DecFolderActivity.this, n, kinds[chosen[0]]);
                DecBatch.setActiveFolder(DecFolderActivity.this, n);
                folder = n;
                listMode = false;
                logAction("اتعمل فولدر «" + n + "» — " + FolderKit.kindLabel(kinds[chosen[0]]));
                refresh();
            }
        });
    }

    /** اسم مبدئي: «قرارات 25-12 10:07 ص» — يوم-شهر + ساعة 12 بص/م، أرقام لاتينية. */
    private String defaultName() {
        try {
            java.util.Calendar c = java.util.Calendar.getInstance();
            int day = c.get(java.util.Calendar.DAY_OF_MONTH);
            int mon = c.get(java.util.Calendar.MONTH) + 1;
            int hr24 = c.get(java.util.Calendar.HOUR_OF_DAY);
            int min = c.get(java.util.Calendar.MINUTE);
            int hr12 = hr24 % 12;
            if (hr12 == 0) hr12 = 12;
            String ap = hr24 < 12 ? "ص" : "م";
            String name = String.format(java.util.Locale.US, "قرارات %02d-%02d %d:%02d %s",
                    day, mon, hr12, min, ap);
            Diag.log("folder", "new-folder default name=" + name);
            return name;
        } catch (Throwable t) {
            return "قرارات";
        }
    }

    // ---------- عرض ----------

    /** شريط «احفظ المحدد / احذف المحدد» — بيظهر بس لما فيه تحديد. */
    private void updateSelRow() {
        try {
            if (selRow == null) return;
            boolean any = !selected.isEmpty();
            selRow.setVisibility(any ? View.VISIBLE : View.GONE);
            if (selSave != null) selSave.setEnabled(any);
            if (selDel != null) selDel.setEnabled(any);
        } catch (Throwable ignored) {}
    }

    private void saveSelected() {
        java.util.List<Store.Doc> docs = new ArrayList<Store.Doc>();
        for (Store.Doc d : DecBatch.docsInFolder(this, folder)) if (selected.contains(d.id)) docs.add(d);
        if (docs.isEmpty()) { toast("مفيش ملفات محددة"); return; }
        shareDocs(docs);
    }

    private void deleteSelected() {
        final java.util.List<Store.Doc> docs = new ArrayList<Store.Doc>();
        for (Store.Doc d : DecBatch.docsInFolder(this, folder)) if (selected.contains(d.id)) docs.add(d);
        if (docs.isEmpty()) { toast("مفيش ملفات محددة"); return; }
        sheet("تحذف " + docs.size() + " ملف محدد؟",
                Ui.muted(this, "هيتشالوا من الفولدر ومن الدفعة، ويتم إعادة ترقيم الباقي.", 12),
                "احذف المحدد", new Runnable() {
            @Override public void run() {
                for (Store.Doc d : docs) { try { deleteDocNow(d, false); } catch (Throwable ignored) {} }
                selected.clear();
                renumber();
                logAction("اتحذف " + docs.size() + " ملف محدد");
                refresh();
            }
        });
    }

    private void refresh() {
        if (preparedFolder != null && !preparedFolder.equals(folder)) prepared.clear();
        preparedFolder = folder;
        List<String> all = Store.allFolders(this);
        // جوه الفولدر: مفيش كارت فولدرات — الملفات بس
        if (actionsHolder != null) actionsHolder.setVisibility(listMode ? View.GONE : View.VISIBLE);
        if (importRow != null) importRow.setVisibility(listMode ? View.GONE : View.VISIBLE);   // جوه الفولدر بس
        // أنواع الفولدر: ١ ملفات جاهزة = استيراد بس · ٢ صور = تصوير بس · ٣ صورتين = الاتنين
        if (!listMode) {
            String k = FolderKit.kind(this, folder);
            boolean canCamera = FolderKit.KIND_IMAGES.equals(k) || FolderKit.KIND_PAIRS.equals(k);
            boolean canImport = FolderKit.KIND_PDF.equals(k) || FolderKit.KIND_PAIRS.equals(k);
            if (shootBtn != null) shootBtn.setVisibility(canCamera ? View.VISIBLE : View.GONE);
            if (actions2 != null) actions2.setVisibility(canImport ? View.VISIBLE : View.GONE);
            if (importRow != null) importRow.setVisibility(canImport ? View.VISIBLE : View.GONE);
            Diag.log("folderkind", "kind=" + k + " camera=" + canCamera + " import=" + canImport);
        }
        if (selRow == null) {
            selRow = Ui.row(this);
            selSave = Ui.text(this, "احفظ المحدد", 11.5f, Ui.ON_ACCENT, true);
            selSave.setGravity(Gravity.CENTER);
            GradientDrawable sbg = Ui.bg(Ui.AMBER_ACCENT, 10, this);
            selSave.setBackground(sbg);
            selSave.setPadding(d(12), d(7), d(12), d(7));
            selSave.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { saveSelected(); }
            });
            selDel = Ui.text(this, "احذف المحدد", 11.5f, Ui.RED, true);
            selDel.setGravity(Gravity.CENTER);
            GradientDrawable dbg2 = Ui.bg(Ui.CARD, 10, this);
            dbg2.setStroke(d(1), Ui.RED);
            selDel.setBackground(dbg2);
            selDel.setPadding(d(12), d(7), d(12), d(7));
            selDel.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { deleteSelected(); }
            });
            LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp2.setMargins(0, d(6), d(8), d(6));
            selRow.addView(selSave, lp2);
            selRow.addView(selDel);
            if (mainCol != null) mainCol.addView(selRow);
            selRow.setVisibility(View.GONE);
        }
        updateSelRow();
        if (filesCard != null) filesCard.setVisibility(listMode ? View.GONE : View.VISIBLE);
        if (foldersCard != null) foldersCard.setVisibility(listMode ? View.VISIBLE : View.GONE);
        if (pairRow != null) {
            boolean pairs = !listMode && !folder.isEmpty() && FolderKit.KIND_PAIRS.equals(FolderKit.kind(this, folder));
            pairRow.setVisibility(pairs ? View.VISIBLE : View.GONE);
            // سطر واحد بس عند التغيّر — السجل كان بيتلف من التكرار
            String pairSig = pairs + "|" + folder + "|" + FolderKit.kind(this, folder);
            if (!pairSig.equals(lastPairSig)) {
                lastPairSig = pairSig;
                Diag.log("pair", "pair: button visible=" + pairs + " folder=" + folder
                        + " kind=" + FolderKit.kind(this, folder));
            }
        }
        if (summaryHolder != null) summaryHolder.setVisibility(listMode ? View.GONE : View.VISIBLE);
        foldersBox.removeAllViews();
        if (all.isEmpty()) {
            emptyView.setVisibility(View.VISIBLE);
            folder = "";
        } else {
            emptyView.setVisibility(View.GONE);
            if (folder == null || folder.isEmpty() || !all.contains(folder)) folder = all.get(0);
            for (int i = 0; i < all.size(); i++) {
                final String f = all.get(i);
                boolean sel = f.equals(folder);
                LinearLayout row = Ui.row(this);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(d(12), d(10), d(12), d(10));
                GradientDrawable bg = Ui.bg(sel ? Ui.CHOICE_SEL_BG : Ui.CHOICE_BG, 12, this);
                bg.setStroke(d(1), sel ? Ui.AMBER_ACCENT : Ui.CHOICE_STROKE);
                row.setBackground(bg);
                LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                rp.setMargins(0, d(6), 0, 0);
                TextView nm = Ui.text(this, f, 13, sel ? Ui.CHOICE_SEL_FG : Ui.TEXT, sel);
                row.addView(nm, Ui.weight(1f));
                TextView meta = Ui.muted(this, FolderKit.kindLabel(FolderKit.kind(this, f))
                        + " · " + DecBatch.docsInFolder(this, f).size() + " ملف", 10.5f);
                if (sel) meta.setTextColor(Ui.CHOICE_SEL_MUTED);
                row.addView(meta);
                TextView exp = Ui.text(this, "⤴", 15, sel ? Ui.CHOICE_SEL_FG : Ui.TEXT, true);
                exp.setPadding(d(6), d(2), d(6), d(2));
                exp.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) { shareOrSaveFolder(f); }
                });
                row.addView(exp);
                ImageView del = Icons.button(this, Icons.CLOSE, Ui.RED, new View.OnClickListener() {
                    @Override public void onClick(View v) { confirmDeleteFolder(f); }
                });
                row.addView(del);
                row.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        folder = f;
                        listMode = false;
                        DecBatch.setActiveFolder(DecFolderActivity.this, f);
                        logAction("فتحت فولدر «" + f + "»");
                        refresh();
                    }
                });
                foldersBox.addView(row, rp);
            }
        }
        renderFiles();
    }

    /**
     * المصغّرة: قراءة الملف المخزّن (مفيش رسم PDF هنا). اللي مالوش مصغّرة بيتولد مرة في الخلفية.
     * طابور واحد بالترتيب → اللي ظاهر فوق بيتحمّل الأول والباقي وراه.
     */
    private void loadThumb(final ImageView iv, final ImageView placeholder, final Store.Doc doc) {
        final String id = doc.id;
        try {
            thumbExec.submit(new Runnable() {
                @Override public void run() {
                    try {
                        // ensure بيفحص بنفسه: لو المصغّرة أقدم من أول صفحة حالية بيعيد بناءها
                        Thumbs.ensure(DecFolderActivity.this, doc);
                        final android.graphics.Bitmap bm = Thumbs.load(DecFolderActivity.this, doc.id);
                        if (bm == null) {
                            Diag.log("thumb", "no image doc=" + id);
                            return;
                        }
                        runOnUiThread(new Runnable() {
                            @Override public void run() {
                                View cell = (View) iv.getParent();
                                if (cell == null || cell.getTag() == null
                                        || !cell.getTag().equals(id)) return;   // الصف اتغيّر
                                iv.setImageBitmap(bm);
                                iv.setVisibility(View.VISIBLE);
                                if (placeholder != null) placeholder.setVisibility(View.GONE);
                            }
                        });
                    } catch (Throwable t) {
                        Diag.log("thumb", "load fail " + t);
                    }
                }
            });
        } catch (Throwable t) {
            Diag.log("thumb", "submit fail " + t);
        }
    }

    private void renderFiles() {
        long perfT0 = System.currentTimeMillis();
        boolean thumbsOn = Store.fileThumbs(this);
        filesBox.removeAllViews();
        List<Store.Doc> docs = folder.isEmpty() ? new ArrayList<Store.Doc>() : DecBatch.docsInFolder(this, folder);
        // مستند فاضي (لقطة اتلغت) ميتحفظش وميبانش في الفولدر
        List<Store.Doc> keep = new ArrayList<Store.Doc>();
        for (Store.Doc d0 : docs) {
            if (d0.pages.isEmpty() && !FolderKit.srcPdf(this, d0).exists()) {
                Diag.log("finish", "folder: deleting empty doc " + d0.id);
                try { Store.deleteDoc(this, d0.id); } catch (Throwable ignored) {}
            } else {
                keep.add(d0);
            }
        }
        docs = keep;
        titleView.setText(listMode ? "الفولدرات" : (folder.isEmpty() ? "الفولدرات" : folder));
        kindView.setText(listMode
                ? (Store.allFolders(this).isEmpty() ? "مفيش فولدرات — اضغط «+ فولدر جديد»"
                    : Store.allFolders(this).size() + " فولدر · اضغط فولدر تفتحه")
                : (folder.isEmpty() ? "اعمل فولدر جديد وابدأ" :
                    FolderKit.kindLabel(FolderKit.kind(this, folder)) + " · " + docs.size() + " ملف"));
        java.util.Map<String, Integer> dupCounts = DecDup.counts(docs);
        java.util.Set<String> uploadedNums = DecDup.uploadedNumbers(this);
        String dupMsg0 = DecDup.message(dupCounts);
        if (!dupMsg0.isEmpty()) {
            LinearLayout dupBox = Ui.column(this);
            dupBox.setPadding(d(10), d(8), d(10), d(8));
            dupBox.setBackground(Ui.bg(0x22FF6B6B, 10, this));
            dupBox.addView(Ui.text(this, "⚠ " + dupMsg0, 12.5f, 0xFF8A2B2B, true));
            LinearLayout dupRow = Ui.row(this);
            dupRow.setGravity(Gravity.CENTER_VERTICAL);
            TextView bAll = primary("كمّل بالكل");
            bAll.setMinHeight(d(42));
            bAll.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    Diag.log("dup", "dup-choice=all");
                    dupConfirmed = true; dupFirstOnly = false;
                    startAll(!askBeforeSave());
                }
            });
            dupRow.addView(bAll, Ui.weight(1f));
            TextView bOne = secondary("واحد بس");
            bOne.setMinHeight(d(42));
            bOne.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    Diag.log("dup", "dup-choice=one");
                    dupConfirmed = true; dupFirstOnly = true;
                    startAll(!askBeforeSave());
                }
            });
            LinearLayout.LayoutParams lp2 = Ui.weight(1f);
            lp2.setMargins(d(8), 0, 0, 0);
            dupRow.addView(bOne, lp2);
            dupBox.addView(dupRow);
            filesBox.addView(dupBox);
        }
        int ready = 0, review = 0;
        for (int i = 0; i < docs.size(); i++) {
            final Store.Doc doc = docs.get(i);
            String num = DecBatch.numberFromName(doc.name == null ? "" : doc.name);
            String state = num.isEmpty() ? "محتاج مراجعة" : "صور — مش مجهّز";
            String sub = "";
            for (FolderKit.Prepared p : prepared) {
                if (p.docId.equals(doc.id)) { state = p.state; sub = p.reason; break; }
            }
            // محجوز برقم ملف تاني: يفضل ظاهر بالأحمر حتى بعد إعادة فتح الفولدر (محفوظ على الملف)
            if (doc.blockedNum != null && !doc.blockedNum.isEmpty()
                    && (state.isEmpty() || state.equals("صور — مش مجهّز") || state.equals("محتاج مراجعة"))) {
                state = "رقم مستخدم";
                sub = DecDup.blockedMessage(doc.blockedNum, doc.blockedBy);
            }
            // فحص الجودة: أي صفحة فيها مشكلة → الملف «محتاج مراجعة» والسبب على الكارت
            String qaWhy = Store.qaNote(this, doc);
            if (!qaWhy.isEmpty()) {
                if (state.isEmpty() || state.equals("صور — مش مجهّز")) state = "محتاج مراجعة";
                if (sub == null || sub.isEmpty()) sub = qaWhy;
            }
            if (!num.isEmpty() && DecDup.closedNumbers(this).contains(num)) state = "مقفول — مترفعش";
            else if (!num.isEmpty() && uploadedNums.contains(num)) state = "مكرر — مترفعش";
            else if (DecDup.isDup(doc, dupCounts)) state = "مكرر";
            // العدّاد: مرة واحدة لكل ملف، ومن ملفات الفولدر المفتوح بس
            if ("جاهز".equals(state)) ready++;
            else review++;
            final int openSerial = i + 1;
            FrameLayout thumb = null;
            if (thumbsOn) {
                thumb = new FrameLayout(this);
                thumb.setLayoutParams(new LinearLayout.LayoutParams(d(68), d(88)));
                GradientDrawable tbg = Ui.bg(Ui.CARD2, 9, this);
                tbg.setStroke(d(1), Ui.CARD_STROKE);
                thumb.setBackground(tbg);
                // أيقونة صفحة لحد ما المصغّرة تجهز — ممنوع مربع فاضي
                ImageView ph = new ImageView(this);
                ph.setImageDrawable(Icons.of(Icons.DOC, 0xFF9A8F7E));
                ph.setPadding(d(11), d(13), d(11), d(13));
                ph.setScaleType(ImageView.ScaleType.FIT_CENTER);
                thumb.addView(ph, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                ImageView img = new ImageView(this);
                img.setScaleType(ImageView.ScaleType.CENTER_CROP);
                img.setVisibility(View.INVISIBLE);
                thumb.addView(img, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                thumb.setTag(doc.id);
                loadThumb(img, ph, doc);
            }
            // الزر البرتقالي «امسح» اتشال: ما كان بيعملش مسح أصلًا — كان بيفتح الملف زي الضغط على الصف.
            // اللي فاضل للحالة اللي مفيش رقم: «اكتب الرقم».
            TextView delBtn = Ui.text(this, "حذف", 11.5f, Ui.RED, true);
            delBtn.setGravity(Gravity.CENTER);
            GradientDrawable dbg = Ui.bg(Ui.CARD, 10, this);
            dbg.setStroke(d(1), Ui.RED);
            delBtn.setBackground(dbg);
            delBtn.setPadding(d(10), d(5), d(10), d(5));
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            dlp.setMargins(0, 0, 0, 0);
            delBtn.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { confirmDeleteDoc(doc); }
            });
            TextView openBtn = Ui.text(this, "فتح", 11.5f, Ui.TEXT, true);
            openBtn.setGravity(Gravity.CENTER);
            GradientDrawable obg = Ui.bg(Ui.CARD, 10, this);
            obg.setStroke(d(1), Ui.CARD_STROKE);
            openBtn.setBackground(obg);
            openBtn.setPadding(d(10), d(5), d(10), d(5));
            LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            olp.setMargins(0, 0, 0, 0);
            openBtn.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { openDoc(doc, openSerial); }
            });
            // «إعادة»: يفتح الكاميرا على الملف ده بس — تصوير يدوي، والصفحات الجديدة تستبدل القديمة
            TextView redoBtn = Ui.text(this, "إعادة", 11.5f, Ui.TEXT, true);
            redoBtn.setGravity(Gravity.CENTER);
            GradientDrawable rbg = Ui.bg(Ui.CARD, 10, this);
            rbg.setStroke(d(1), Ui.CARD_STROKE);
            redoBtn.setBackground(rbg);
            redoBtn.setPadding(d(10), d(5), d(10), d(5));
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.setMargins(d(6), 0, 0, 0);
            redoBtn.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { redoDoc(doc, openSerial); }
            });
            TextView saveBtn = Ui.text(this, "حفظ", 11.5f, Ui.TEXT, true);
            saveBtn.setGravity(Gravity.CENTER);
            GradientDrawable svbg = Ui.bg(Ui.CARD, 10, this);
            svbg.setStroke(d(1), Ui.CARD_STROKE);
            saveBtn.setBackground(svbg);
            saveBtn.setPadding(d(10), d(5), d(10), d(5));
            LinearLayout.LayoutParams svlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            svlp.setMargins(d(6), 0, 0, 0);
            saveBtn.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { saveDoc(doc, openSerial); }
            });
            // «مسح الرقم» اتشال من صف الملف بقرار محمود — الرقم بيتقرا أوتوماتيك وقت المسح/الاستيراد
            LinearLayout btnRow = Ui.row(this);
            btnRow.setGravity(Gravity.CENTER_VERTICAL);
            android.widget.CheckBox cb = new android.widget.CheckBox(this);
            cb.setChecked(selected.contains(doc.id));
            cb.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
                @Override public void onCheckedChanged(android.widget.CompoundButton b, boolean on) {
                    if (on) selected.add(doc.id); else selected.remove(doc.id);
                    updateSelRow();
                }
            });
            btnRow.addView(cb);
            // أزرار الكارت بتتقسم العرض المتاح بالتساوي (مفيش عرض ثابت) عشان ما تتاكلش على أي جهاز
            btnRow.addView(actionBox(new TextView[]{openBtn, redoBtn, saveBtn, delBtn}), Ui.weight(1f));
            // الأزرار جوّه الكارت في العمود اليمين، والمصغّرة واخدة الشمال — حجم الكارت زي ما هو
            LinearLayout row = DecUi.tableRow(this, i + 1, doc.name == null ? doc.id : doc.name, num, state,
                    null, thumb, new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            // «صفحات الملف» في فولدر الصورتين بس — باقي الفولدرات تفتح الملف زي ما هو
                            boolean cam = doc.srcName != null && doc.srcName.equals("camera");
                            if (cam && FolderKit.KIND_PAIRS.equals(FolderKit.kind(DecFolderActivity.this, folder))) {
                                openPages(doc);
                            } else {
                                openDoc(doc, openSerial);
                            }
                        }
                    }, btnRow);
            row.setOnLongClickListener(new View.OnLongClickListener() {
                @Override public boolean onLongClick(View v) { confirmDeleteDoc(doc); return true; }
            });
            filesBox.addView(row);
            if (sub != null && !sub.isEmpty()) {
                TextView r = Ui.muted(this, sub, 10.5f);
                if (state != null && state.contains("مستخدم")) r.setTextColor(0xFF8A2B2B);
                else if (sub.contains("ثقة منخفضة")) { r.setTextColor(0xFFE8A33D); r.setTypeface(Ui.bold(this)); }
                r.setPadding(d(40), 0, 0, d(4));
                filesBox.addView(r);
            }
            // «اكتب الرقم» بيظهر لأي ملف من غير رقم — مش مربوط بنص الحالة
            // (كان مربوط بكلمة «مراجعة» فكان بيختفي عن الملفات الجاية من المعرض)
            boolean blockedState = state != null && state.contains("مستخدم");
            // اقتراحات القراءات الثلاثة لما مفيش أغلبية: دوسة واحدة تحط الرقم
            if (num != null && num.isEmpty() && !blockedState && doc.cands != null && !doc.cands.isEmpty()) {
                LinearLayout chips = Ui.row(this);
                for (String c : doc.cands.split(",")) {
                    final String cc = c == null ? "" : c.trim();
                    if (cc.isEmpty()) continue;
                    TextView chip = Ui.text(this, cc, 11.5f, Ui.TEXT, true);
                    GradientDrawable cg = Ui.bg(Ui.CARD2, 9, this);
                    cg.setStroke(d(1), Ui.CARD_STROKE);
                    chip.setBackground(cg);
                    chip.setPadding(d(9), d(5), d(9), d(5));
                    final int serialIdx2 = i + 1;
                    chip.setOnClickListener(new View.OnClickListener() {
                        @Override public void onClick(View v) { typeNumberDialog(doc, serialIdx2, cc); }
                    });
                    LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    cp.setMargins(0, 0, d(6), d(6));
                    chips.addView(chip, cp);
                }
                LinearLayout.LayoutParams chp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                chp.setMargins(d(40), 0, 0, 0);
                filesBox.addView(chips, chp);
            }
            if (num != null && num.isEmpty() && !blockedState) {
                TextView typeNum = Ui.text(this, "اكتب الرقم", 12, Ui.ON_ACCENT, true);
                typeNum.setGravity(Gravity.CENTER);
                typeNum.setBackground(Ui.bg(Ui.AMBER_ACCENT, 10, this));
                typeNum.setPadding(d(10), d(7), d(10), d(7));
                LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                tp.setMargins(d(40), 0, 0, d(6));
                final int serialIdx = i + 1;
                typeNum.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) { typeNumberDialog(doc, serialIdx); }
                });
                filesBox.addView(typeNum, tp);
            }
            if (i < docs.size() - 1) filesBox.addView(Ui.divider(this));
            if (i == docs.size() - 1) {
                Diag.log("perf", "folder open ms=" + (System.currentTimeMillis() - perfT0)
                        + " files=" + docs.size() + " thumbs=" + thumbsOn
                        + " prepared=" + prepared.size());
            }
        }
        if (docs.isEmpty()) {
            TextView none = Ui.muted(this, folder.isEmpty() ? "مفيش فولدر مختار" :
                    "الفولدر فاضي — «استيراد ملفات» أو «صوّر فاتورة»", 11.5f);
            none.setPadding(0, d(8), 0, d(8));
            filesBox.addView(none);
        }
        // العدّاد من الفهرس الحقيقي كل مرة — مفيش قيمة محفوظة قديمة
        if (listMode) {
            int total = Store.listDocs(this).size();
            status.setText(total == 0 ? "" : "إجمالي الملفات على الجهاز: " + total);
        } else {
            status.setText(docs.isEmpty() ? "" : "الملفات: " + docs.size());
        }
        summaryHolder.removeAllViews();
        summaryHolder.addView(DecUi.summary(this, ready, review,
                new View.OnClickListener() {
                    @Override public void onClick(View v) { guard("CSV", new Runnable() { public void run() { exportCsv(); } }); }
                },
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        guard("اختيار الملفات", new Runnable() { public void run() { openPicker(); } });
                    }
                }));
    }

    // ---------- سؤال قبل الحفظ ----------

    /** صف فيه العنوان على الشمال وزرار سلايدر على اليمين. */
    private LinearLayout switchRow(String title, final int which) {
        LinearLayout row = Ui.row(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        Ui.margins(row, this, 2, which == 0 ? 12 : 6, 2, 0);

        Toggle tg = new Toggle(this);
        View.OnClickListener tap = new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (which == 0) toggleAsk(); else toggleRetryClosed();
            }
        };
        tg.setOnClickListener(tap);
        row.addView(tg);

        TextView state = Ui.text(this, "", 11.5f, Ui.MUTED, true);
        state.setPadding(d(8), 0, d(10), 0);
        row.addView(state);

        TextView lbl = Ui.text(this, title, 12, Ui.TEXT, false);
        lbl.setGravity(Gravity.END);
        row.addView(lbl, Ui.weight(1f));

        if (which == 0) { askLabel = lbl; askState = state; askSwitch = tg; }
        else { closedLabel = lbl; closedState = state; closedSwitch = tg; }
        return row;
    }

    /** زرار سلايدر: مسار مدوّر + دايرة بتتحرك، أزرق لما شغّال ورمادي لما مقفول. */
    private class Toggle extends View {
        private final android.graphics.Paint tp = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Paint kp = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.RectF rf = new android.graphics.RectF();
        private boolean on;
        private float pos;
        private android.animation.ValueAnimator anim;

        Toggle(android.content.Context c) {
            super(c);
            setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
            kp.setColor(0xFFFFFFFF);
            kp.setShadowLayer(d(2.5f), 0, d(1f), 0x40000000);
            setLayerType(LAYER_TYPE_SOFTWARE, null);
        }

        void setOnState(boolean v, boolean animate) {
            boolean changed = (on != v);
            on = v;
            float target = v ? 1f : 0f;
            if (!animate || !changed) { pos = target; invalidate(); return; }
            if (anim != null) anim.cancel();
            anim = android.animation.ValueAnimator.ofFloat(pos, target);
            anim.setDuration(170);
            anim.addUpdateListener(new android.animation.ValueAnimator.AnimatorUpdateListener() {
                @Override public void onAnimationUpdate(android.animation.ValueAnimator a) {
                    pos = (Float) a.getAnimatedValue();
                    invalidate();
                }
            });
            anim.start();
        }

        @Override protected void onMeasure(int w, int h) {
            setMeasuredDimension(d(52), d(30));
        }

        @Override protected void onDraw(android.graphics.Canvas c) {
            float w = getWidth(), h = getHeight(), r = h / 2f;
            tp.setColor(blend(0xFFD5DAE3, 0xFF2F6FED, pos));
            rf.set(0, 0, w, h);
            c.drawRoundRect(rf, r, r, tp);
            float pad = d(3f);
            float kr = (h - pad * 2) / 2f;
            float x = pad + kr + (w - pad * 2 - kr * 2) * pos;
            c.drawCircle(x, h / 2f, kr, kp);
        }

        private int blend(int a, int b, float t) {
            int ar = (a >> 16) & 0xff, ag = (a >> 8) & 0xff, ab = a & 0xff;
            int br = (b >> 16) & 0xff, bg = (b >> 8) & 0xff, bb = b & 0xff;
            int rr = (int) (ar + (br - ar) * t), gg = (int) (ag + (bg - ag) * t), bl = (int) (ab + (bb - ab) * t);
            return 0xff000000 | (rr << 16) | (gg << 8) | bl;
        }
    }

    private boolean askBeforeSave() {
        try { return Store.prefs(this).getBoolean("askBeforeSave", false); } catch (Throwable t) { return false; }
    }

    private void toggleAsk() {
        try {
            Store.prefs(this).edit().putBoolean("askBeforeSave", !askBeforeSave()).apply();
            renderAsk();
            logAction("اسألني قبل الحفظ: " + (askBeforeSave() ? "مفعّل" : "متوقف"));
        } catch (Throwable ignored) {}
    }

    private boolean retryClosed() {
        try { return Store.prefs(this).getBoolean("retryClosed", true); } catch (Throwable t) { return false; }
    }

    private void toggleRetryClosed() {
        try {
            Store.prefs(this).edit().putBoolean("retryClosed", !retryClosed()).apply();
            renderClosed();
            logAction("ارفع في القرار المنتهي: " + (retryClosed() ? "مفعّل" : "متوقف"));
        } catch (Throwable ignored) {}
    }

    private void renderClosed() {
        boolean on = retryClosed();
        closedLabel.setText("ارفع في القرار المنتهي");
        if (closedSwitch != null) { closedSwitch.setOnState(on, true); closedState.setText(on ? "ارفع" : "اتخطّاه"); }
    }

    private void renderAsk() {
        boolean ask = askBeforeSave();
        askLabel.setText("وضع الحفظ");
        if (askSwitch != null) { askSwitch.setOnState(!ask, true); askState.setText(ask ? "اسألني قبل الحفظ" : "احفظ لوحدك"); }
        renderClosed();
    }

    // ---------- صورتين من الجهاز (وضع الصورتين) ----------

    private static final int REQ_PICK_PAIR = 9410;
    /** أقصى عدد صور في الملف الواحد للنوع «صور» — 2 أو 3. */
    private static final int MAX_PAIR_ITEMS = 3;
    private static final int REQ_PICK_GALLERY = 9411;
    private static final int REQ_PICK_FOLDER = 9412;

    private void pickPairImages() {
        try {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/pdf", "image/*"});
            i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            Diag.log("pair", "pair: picker=pdf+images");
            startActivityForResult(i, REQ_PICK_PAIR);
        } catch (Throwable t) {
            toast("تعذر فتح الصور: " + t);
        }
    }

    /** يدمج عنصرين (صور أو PDF أو خليط) في ملف واحد بصفحاتهم بالترتيب. */
    private int importPairImages(final List<android.net.Uri> uris) {
        int n = 0;
        try {
            List<android.net.Uri> use = new ArrayList<android.net.Uri>();
            for (android.net.Uri u : uris) { use.add(u); if (use.size() == MAX_PAIR_ITEMS) break; }
            if (use.size() < 2) {
                toast("اختار صورتين أو 3 صور");
                Diag.log("pair", "pair: need 2-" + MAX_PAIR_ITEMS + " items got=" + use.size());
                return 0;
            }
            Store.Doc d = Store.createDoc(this, Store.nextSerialName(this, folder), folder);
            // نبني صفحات كل عنصر لوحده، وبعدين نرتب: اللي فيه رقم القرار يبقى الأول
            List<List<String>> groups = new ArrayList<List<String>>();
            for (android.net.Uri u : use) {
                String mime = "";
                try { mime = String.valueOf(getContentResolver().getType(u)); } catch (Throwable ignored) {}
                String name = "";
                try { name = FolderKit.displayName(this, u, ""); } catch (Throwable ignored) {}
                boolean isPdf = mime.contains("pdf") || name.toLowerCase().endsWith(".pdf");
                int before = d.pages.size();
                if (isPdf) addPdfPagesToDoc(d, u); else addImagePageToDoc(d, u);
                List<String> mine = new ArrayList<String>();
                for (int k = before; k < d.pages.size(); k++) mine.add(d.pages.get(k));
                groups.add(mine);
            }
            // مين فيهم فيه رقم القرار؟ واحد بس → يبقى الأول. أكتر من واحد أو ولا واحد → ترتيب الاختيار + مراجعة
            // قراءة الرقم لأول صورة بس — الباقي وقت «تجهيز الملفات».
            // قبل كده كانت بتقرا كل صورة (3 محاولات × 3–14 ثانية) فاستيراد 3 صور ياخد ~30 ثانية.
            // قراءة واحدة على أول ورقة بس — مفيش محاولة على صفحة تانية ولا إعادة.
            // الباقي وقت «تجهيز الملفات»، ولو الرقم مش واضح الملف يروح «محتاج مراجعة» ويكتبه بـ«اكتب الرقم».
            int numIdx = -1, numCount = 0;
            String firstNum = pairNumber(d.id, groups.get(0));
            if (!firstNum.isEmpty()) { numIdx = 0; numCount = 1; }
            Diag.log("pair", "pair: order-check first=" + (firstNum.isEmpty() ? "—" : firstNum)
                    + " groups=" + groups.size() + " (قراءة أول ورقة بس)");
            List<String> ordered = new ArrayList<String>();
            if (numCount == 1) {
                ordered.addAll(groups.get(numIdx));
                for (int g = 0; g < groups.size(); g++) if (g != numIdx) ordered.addAll(groups.get(g));
                Diag.log("pair", "pair: order=number-first idx=" + numIdx);
            } else {
                for (List<String> g : groups) ordered.addAll(g);
                if (numCount > 1) {
                    d.pairNote = "الرقم موجود في أكتر من صورة — محتاج مراجعة";
                    Diag.log("pair", "pair: many numbers (" + numCount + ") → review");
                } else {
                    d.pairNote = "الرقم مش واضح في أي صورة";
                    Diag.log("pair", "pair: no number in any → review");
                }
            }
            d.pages.clear();
            d.pages.addAll(ordered);
            d.modified = System.currentTimeMillis();
            Store.save(this, d);
            n = 1;
            Diag.log("pair", "pair: docs=1 items=" + use.size() + " pages=" + d.pages.size() + " name=" + d.name);
            logAction("دمج " + use.size() + " صور → ملف واحد (" + d.pages.size() + " صفحات)");
        } catch (Throwable t) {
            Diag.log("pair", "pair import fail " + t);
        }
        return n;
    }

    /** رقم القرار من أول صفحة في مجموعة صفحات (نفس منطق القراءة). */
    private String pairNumber(String docId, List<String> pages) {
        if (pages == null || pages.isEmpty()) return "";
        android.graphics.Bitmap bmp = null;
        try {
            java.io.File f = Store.procFile(this, docId, pages.get(0));
            bmp = FolderKit.decodeCapped(f.getAbsolutePath(), 1600);
            if (bmp == null) return "";
            NumRead.Result r = NumRead.scanPage(this, bmp);
            return r == null ? "" : r.number;
        } catch (Throwable t) {
            Diag.log("pair", "pair number fail " + t);
            return "";
        } finally {
            try { if (bmp != null) bmp.recycle(); } catch (Throwable ignored) {}
        }
    }

    /** صفحات PDF تتنقل زي ما هي (من غير تدوير/أبيض وأسود). */
    private void addPdfPagesToDoc(Store.Doc d, android.net.Uri u) {
        android.os.ParcelFileDescriptor pfd = null;
        android.graphics.pdf.PdfRenderer r = null;
        try {
            pfd = getContentResolver().openFileDescriptor(u, "r");
            if (pfd == null) return;
            r = new android.graphics.pdf.PdfRenderer(pfd);
            int count = Math.min(r.getPageCount(), 20);
            Diag.log("pair", "pair: pdf pages=" + count);
            for (int p = 0; p < count; p++) {
                android.graphics.pdf.PdfRenderer.Page pg = r.openPage(p);
                int w = 1600;
                int h = Math.max(1, pg.getHeight() * w / Math.max(1, pg.getWidth()));
                android.graphics.Bitmap bmp = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888);
                bmp.eraseColor(0xFFFFFFFF);
                pg.render(bmp, null, null, android.graphics.pdf.PdfRenderer.Page.RENDER_MODE_FOR_PRINT);
                pg.close();
                String pid = "p" + (d.pages.size() + 1);
                Img.saveJpeg(bmp, Store.procFile(this, d.id, pid), 92);
                Img.saveJpeg(bmp, Store.origFile(this, d.id, pid), 92);
                bmp.recycle();
                d.pages.add(pid);
            }
        } catch (Throwable t) {
            Diag.log("pair", "pair pdf fail " + t);
        } finally {
            try { if (r != null) r.close(); } catch (Throwable ignored) {}
            try { if (pfd != null) pfd.close(); } catch (Throwable ignored) {}
        }
    }

    /** صورة تتغذى زي الكاميرا (فلتر الصفحة). */
    private void addImagePageToDoc(Store.Doc d, android.net.Uri u) {
        // كان بيفك الصورة بحجمها الكامل (BitmapFactory.decodeStream) → مع 3 صور من كاميرا
        // الموبايل الذاكرة بتخلص فتسقط الصور التانية وبيتسجل ملف بصفحة واحدة.
        // دلوقتي بنستخدم نفس مسار الاستيراد المحدود الذاكرة (فك بمقاس أقصى + تدوير EXIF + قص + فلتر).
        if (!importImagePage(d, u)) Diag.log("pair", "pair: image page fail");
    }

    // ---------- استيراد ----------

    /** صور من الجاليري (غير جاهزة): قص + فلتر بلون المستخدم + اتجاه، وبعدها PDF وتجهيز. */
    private void pickGalleryImages() {
        if (folder.isEmpty()) { status.setText("افتح فولدر الأول"); return; }
        try {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            i.setType("image/*");
            i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"image/*"});
            Diag.log("import", "import: picker=gallery images");
            startActivityForResult(i, REQ_PICK_GALLERY);
            logAction("فتحت صور الجاليري");
        } catch (Throwable t) { status.setText("تعذر فتح الصور: " + t); }
    }

    /** فولدر صور جاهزة: تحويل PDF بس — بدون أي فلتر أو معالجة. */
    private void pickImageFolder() {
        if (folder.isEmpty()) { status.setText("افتح فولدر الأول"); return; }
        try {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
            Diag.log("import", "import: picker=folder tree");
            startActivityForResult(i, REQ_PICK_FOLDER);
            logAction("فتحت اختيار فولدر");
        } catch (Throwable t) { status.setText("تعذر فتح الفولدر: " + t); }
    }

    private void importFiles() {
        if (folder.isEmpty()) { status.setText("اعمل فولدر جديد الأول"); return; }
        String kind = FolderKit.kind(this, folder);
        try {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            // الاستيراد = PDF بس دايمًا (الصور ممنوعة)
            i.setType("application/pdf");
            i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/pdf"});
            Diag.log("import", "import: picker=pdf");
            startActivityForResult(i, REQ_PICK_PDF);
            logAction("فتحت اختيار الملفات (PDF)");
        } catch (Throwable t) {
            status.setText("تعذر فتح الملفات: " + t);
        }
    }

    /** منتقي ملفات من درايف عبر SAF — درايف بيظهر كمزوّد من غير OAuth ولا صلاحيات زيادة. */
    private void pickFromDrive() {
        if (folder.isEmpty()) { status.setText("اعمل فولدر جديد الأول"); return; }
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        i.setType("application/pdf");
        i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/pdf"});
        Diag.log("import", "import: picker=pdf (drive)");
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        android.net.Uri driveRoot = driveRootUri();
        if (driveRoot != null) i.putExtra("android.provider.extra.INITIAL_URI", driveRoot);
        try {
            startActivityForResult(i, REQ_PICK_DRIVE);
            logAction("فتحت منتقي الملفات (درايف فوق القائمة)");
        } catch (Throwable t) {
            try {
                i.removeExtra("android.provider.extra.INITIAL_URI");
                startActivityForResult(i, REQ_PICK_DRIVE);
                logAction("فتحت منتقي الملفات");
            } catch (Throwable t2) {
                status.setText("تعذر فتح منتقي الملفات: " + t2);
            }
        }
    }

    /** جذر درايف جوه منتقي النظام (لو درايف متثبت). */
    private android.net.Uri driveRootUri() {
        try {
            if (getPackageManager().getLaunchIntentForPackage("com.google.android.apps.docs") == null) return null;
            return android.net.Uri.parse("content://com.google.android.apps.docs.storage/root");
        } catch (Throwable t) {
            return null;
        }
    }

    private List<android.net.Uri> urisFrom(Intent data) {
        List<android.net.Uri> out = new ArrayList<android.net.Uri>();
        if (data == null) return out;
        if (data.getClipData() != null) {
            for (int i = 0; i < data.getClipData().getItemCount(); i++)
                out.add(data.getClipData().getItemAt(i).getUri());
        } else if (data.getData() != null) out.add(data.getData());
        return out;
    }

    private String importMixed(List<android.net.Uri> uris) {
        int n = 0, multi = 0;
        for (android.net.Uri u : uris) {
            try {
                getContentResolver().takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (Throwable ignored) {}
            String t = "";
            try { t = String.valueOf(getContentResolver().getType(u)); } catch (Throwable ignored) {}
            List<android.net.Uri> one = new ArrayList<android.net.Uri>();
            one.add(u);
            if (t.contains("pdf")) {
                int before = DecBatch.docsInFolder(this, folder).size();
                n += FolderKit.importPdfs(this, folder, one);
                List<Store.Doc> after = DecBatch.docsInFolder(this, folder);
                if (after.size() > before) {
                    Store.Doc nd = after.get(after.size() - 1);
                    if (FolderKit.pdfPages(FolderKit.srcPdf(this, nd)) > 1) multi++;
                }
            } else {
                Diag.log("import", "import: skipped non-pdf (" + t + ")");
            }
        }
        String msg = "اتضاف " + n + " ملف";
        if (multi > 0) msg += " — " + multi + " مستند متعدد الصفحات، هيتاخد أول صفحة بس";
        return msg;
    }

    // ---------- تصوير ----------

    private void cameraSheet() {
        if (folder.isEmpty()) { status.setText("اعمل فولدر جديد الأول"); return; }
        LinearLayout body = Ui.column(this);
        final String[] opts = {"كاميرا التطبيق — صفحة واحدة", "سكان جوجل السريع — ماسح ML Kit"};
        final int[] picked = {0};
        final TextView[] rows = new TextView[2];
        for (int i = 0; i < 2; i++) {
            final int idx = i;
            TextView t = Ui.text(this, opts[i], 12.5f, Ui.TEXT, i == 0);
            t.setPadding(d(12), d(12), d(12), d(12));
            GradientDrawable g = Ui.bg(i == 0 ? Ui.CHOICE_SEL_BG : Ui.CHOICE_BG, 12, this);
            g.setStroke(d(1), i == 0 ? Ui.AMBER_ACCENT : Ui.CHOICE_STROKE);
            t.setBackground(g);
            LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tp.setMargins(0, d(8), 0, 0);
            t.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    picked[0] = idx;
                    for (int k = 0; k < rows.length; k++) {
                        boolean sel = k == idx;
                        GradientDrawable gg = Ui.bg(sel ? Ui.CHOICE_SEL_BG : Ui.CHOICE_BG, 12, DecFolderActivity.this);
                        gg.setStroke(d(1), sel ? Ui.AMBER_ACCENT : Ui.CHOICE_STROKE);
                        rows[k].setBackground(gg);
                        rows[k].setTextColor(sel ? Ui.CHOICE_SEL_FG : Ui.TEXT);
                        rows[k].setTypeface(sel ? Ui.bold(DecFolderActivity.this) : Ui.regular(DecFolderActivity.this));
                    }
                }
            });
            rows[i] = t;
            body.addView(t, tp);
        }
        TextView hint = Ui.muted(this, "سكان جوجل بيشتغل من خدمات جوجل بلاي — أول مرة ممكن ينزّل نماذج المسح (يحتاج نت).", 10.5f);
        hint.setPadding(0, d(10), 0, 0);
        body.addView(hint);
        sheet("تصوير الفاتورة", body, "يلا", new Runnable() {
            @Override public void run() {
                if (picked[0] == 0) { FolderKit.setCamera(DecFolderActivity.this, folder, "app"); capture(true); }
                else { FolderKit.setCamera(DecFolderActivity.this, folder, "google"); capture(false); }
            }
        });
    }

    private boolean driveInstalled() {
        try {
            return getPackageManager().getLaunchIntentForPackage("com.google.android.apps.docs") != null;
        } catch (Throwable t) {
            return false;
        }
    }

    /** يفتح درايف يعمل مسح، ولما يرجع بنفتح اختيار الملف من درايف تلقائيًا. */
    private void driveScan() {
        if (!driveInstalled()) {
            status.setText("درايف مش متثبت على الجهاز");
            logAction("درايف مش متثبت — الاختيار مش متاح");
            return;
        }
        try {
            Intent i = getPackageManager().getLaunchIntentForPackage("com.google.android.apps.docs");
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            drivePending = true;
            startActivity(i);
            status.setText("افتح المسح في درايف، وبعد ما تحفظ ارجع للتطبيق — هيطلب منك تختار الملف");
            logAction("فتحت درايف للمسح");
        } catch (Throwable t) {
            drivePending = false;
            status.setText("تعذر فتح درايف: " + t);
        }
    }

    private void capture(boolean appCamera) {
        try {
            Store.createFolder(this, folder);
            String kind = FolderKit.kind(this, folder);
            boolean pairs = FolderKit.KIND_PAIRS.equals(kind);
            // «صورتين»: لو آخر ملف لسه فيه صفحة واحدة نكمّل عليه بدل ما نعمل ملف جديد
            Store.Doc doc = null;
            if (pairs) {
                List<Store.Doc> docs = DecBatch.docsInFolder(this, folder);
                Store.Doc last = docs.isEmpty() ? null : docs.get(docs.size() - 1);
                if (last != null && last.pages.size() < 2) doc = last;
            }
            if (doc == null) {
                String name = Store.nextSerialName(this, folder);
                doc = Store.createDoc(this, name, folder);
            }
            // وسم المصدر: شاشة «صفحات الملف» بتتفعّل لملفات الكاميرا بس في فولدر الصورتين
            try {
                doc.srcName = appCamera ? "camera" : "google";
                Store.save(this, doc);
            } catch (Throwable ignored) {}
            logAction("فتحت " + (appCamera ? "كاميرا التطبيق (التقاط تلقائي متتابع)" : "ماسح جوجل"));
            if (appCamera) {
                Intent i = new Intent(this, ScannerActivity.class);
                i.putExtra("docId", doc.id);
                i.putExtra("folder", folder);
                i.putExtra("pagesPerDoc", pairs ? 3 : 1);
                // فولدر الصورتين: تصوير يدوي بالكامل — هو اللي يدوس على كل ورقة
                if (pairs) i.putExtra("manualOnly", true);
                startActivity(i);
            } else {
                status.setText("بفتح ماسح جوجل (وضع FULL، PDF صفحة واحدة)…");
                SmartScan.launchFolder(this, new SmartScan.Mode() {
                    @Override public void onMode(String mode) {
                        status.setText("ماسح جوجل اشتغل — وضع " + mode + " · PDF صفحة واحدة");
                        logAction("ماسح جوجل: وضع " + mode);
                    }
                }, new SmartScan.Fail() {
                    @Override public void onFail(String msg) { status.setText(msg); logAction("ماسح جوجل: " + msg); }
                });
            }
        } catch (Throwable t) {
            status.setText("تعذر فتح الكاميرا: " + t);
        }
    }

    private void scanDoc(Store.Doc doc) {
        pendingDocId = doc.id;
        try {
            startActivityForResult(new Intent(this, NumScanActivity.class), REQ_NUMCAM);
            logAction("فتحت ماسح الرقم");
        } catch (Throwable t) {
            status.setText("تعذر فتح ماسح الرقم: " + t);
        }
    }

    @Override protected void onPause() {
        super.onPause();
        // واحنا بره الشاشة مفيش مستمع — عشان الإشعار النهائي يظهر في الإشعارات
        try { PrepJob.clearListener(prepListener); } catch (Throwable ignored) {}
    }

    @Override protected void onResume() {
        super.onResume();
        // الثيم اتغيّر واحنا في الخلفية؟ نعيد بناء الشاشة عشان الألوان تبقى صح
        if (themeSeen != 0 && themeSeen != Ui.themeStamp) { themeSeen = Ui.themeStamp; recreate(); return; }
        // فلاج عالق من جلسة قديمة: الجوب مش شغال يبقى مفيش تجهيز شغال — نرجّع العلم والزرار
        if (preparing && !PrepJob.isRunning()) {
            preparing = false;
            if (prepBtn != null) { prepBtn.setEnabled(true); prepBtn.setAlpha(1f); }
            Diag.log("prep", "resume: cleared stale preparing");
        }
        try { attachPrep(); } catch (Throwable ignored) {}
        // رجعنا من «إعادة تصوير»؟ نفضل في نفس الفولدر مش قائمة الفولدرات
        applyRedoReturn();
        maybeAutoPrepare();
        try {
            renderAsk();
            refresh();
        } catch (Throwable t) {
            Crash.log(this, "decfolder-resume", t);
            status.setText("خطأ: " + t);
        }
        if (drivePending) {
            drivePending = false;
            new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(new Runnable() {
                @Override public void run() { pickFromDrive(); }
            }, 400);
        }
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == SmartScan.REQ) {
            if (res == RESULT_OK && data != null) {
                try {
                    com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult r =
                            com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult.fromActivityResultIntent(data);
                    boolean done = false;
                    if (r != null && r.getPdf() != null && r.getPdf().getUri() != null) {
                        List<android.net.Uri> one = new ArrayList<android.net.Uri>();
                        one.add(r.getPdf().getUri());
                        int n = FolderKit.importPdfs(this, folder, one);
                        if (n > 0) {
                            status.setText("ماسح جوجل: PDF اتضاف — هيتاخد صفحة واحدة");
                            logAction("ماسح جوجل: PDF (" + r.getPdf().getPageCount() + " صفحة)");
                            done = true;
                            refresh();
                        }
                    }
                    if (!done) {
                        Diag.log("import", "import: scanner returned no pdf — images skipped");
                        status.setText("ماسح جوجل مارجّعش PDF — مفيش حاجة اتضافت");
                    }
                } catch (Throwable t) { status.setText("كاميرا جوجل: " + t); }
            }
            return;
        }
        if (req == REQ_PICK_PAIR) {
            try {
            if (res == RESULT_OK && data != null) {
                List<android.net.Uri> uris = urisFrom(data);
                // قاعدة محمود: النوع ده بياخد صورتين أو 3 — أكتر أو أقل يترفض
                if (uris.size() < 2 || uris.size() > MAX_PAIR_ITEMS) {
                    String msg = uris.size() > MAX_PAIR_ITEMS ? "3 صور بالكتير" : "اختار صورتين على الأقل";
                    status.setText(msg + " — الملف الواحد بياخد صورتين أو 3");
                    toast(msg);
                    Diag.log("pair", "pair: rejected picked=" + uris.size());
                    return;
                }
                importAsync(uris, true);
            }
            } catch (Throwable t) {
                Diag.log("import", "fail pair result " + t.getClass().getSimpleName() + ": " + t.getMessage());
                toast("تعذر الاستيراد: " + t);
            }
            return;
        }
        if (req == REQ_PICK_GALLERY) {
            try {
            if (res == RESULT_OK) {
                java.util.List<Uri> uris = urisFrom(data);
                Diag.log("import", "gallery picked=" + uris.size());
                // النوع ٣: صورتين أو 3 → ملف واحد
                if (FolderKit.KIND_PAIRS.equals(FolderKit.kind(this, folder))
                        && (uris.size() < 2 || uris.size() > MAX_PAIR_ITEMS)) {
                    String msg = uris.size() > MAX_PAIR_ITEMS ? "3 صور بالكتير" : "اختار صورتين على الأقل";
                    status.setText(msg + " — الملف الواحد بياخد صورتين أو 3");
                    toast(msg);
                    Diag.log("import", "pairs: gallery rejected picked=" + uris.size());
                    return;
                }
                importAsync(uris, false);
            }
            } catch (Throwable t) {
                Diag.log("import", "fail result " + t.getClass().getSimpleName() + ": " + t.getMessage());
                toast("تعذر الاستيراد: " + t);
            }
            return;
        }
        if (req == REQ_PICK_FOLDER) {
            if (res == RESULT_OK && data != null && data.getData() != null) {
                importTree(data.getData());
            }
            return;
        }
        if (req == REQ_PICK_PDF || req == REQ_PICK_IMG) {
            if (res == RESULT_OK) {
                int n;
                if (req == REQ_PICK_PDF) n = FolderKit.importPdfs(this, folder, urisFrom(data));
                else {
                    Diag.log("import", "import: skipped=[" + data.getClipData() + "] (not pdf)");
                    n = 0;
                }
                status.setText("اتضاف " + n + " ملف");
                logAction("استيراد: " + n + " ملف");
                refresh();
            }
            return;
        }
        if (req == REQ_PICK_DRIVE) {
            if (res == RESULT_OK) {
                String msg = importMixed(urisFrom(data));
                status.setText(msg);
                logAction(msg);
                refresh();
            } else {
                status.setText("مفيش ملف اتختار");
            }
            return;
        }
        if (req == REQ_NUMCAM) {
            if (res == RESULT_OK && data != null) {
                String n = data.getStringExtra(NumScanActivity.EXTRA_NUMBER);
                if (n != null && n.matches("20\\d{10}") && !pendingDocId.isEmpty()) {
                    List<Store.Doc> docs = DecBatch.docsInFolder(this, folder);
                    for (int i = 0; i < docs.size(); i++) {
                        Store.Doc doc = docs.get(i);
                        if (!doc.id.equals(pendingDocId)) continue;
                        doc.name = DecNames.named(n, i + 1);
                        doc.num = n;
                        doc.modified = System.currentTimeMillis();
                        Store.save(this, doc);
                        break;
                    }
                }
            }
            pendingDocId = "";
            refresh();
        }
    }

    // ---------- تجهيز الملفات ----------

    /** أول ما جلسة التصوير تخلص (نرجع للشاشة) — يجهّز الملفات أوتوماتيك. */
    private void maybeAutoPrepare() {
        try {
            if (listMode || folder.isEmpty() || autoPrepared || preparing) return;
            List<Store.Doc> docs = DecBatch.docsInFolder(this, folder);
            if (docs.isEmpty()) { Diag.log("autoprepare", "autoprepare: skip (empty)"); return; }
            autoPrepared = true;
            Diag.log("autoprepare", "autoprepare: start files=" + docs.size());
            logAction("تجهيز تلقائي بعد التصوير (" + docs.size() + " ملف)");
            prepareAll();
        } catch (Throwable t) {
            Diag.log("autoprepare", "autoprepare fail " + t);
        }
    }

    /** استيراد صور: كل الصور المختارة في مستند واحد (PDF واحد) وكل صورة صفحة — بترتيب الاختيار. */
    /** في وضع قائمة الفولدرات: نعمل فولدر (تصنيف) جديد بالاسم الافتراضي وبعدين نستورد جواه. */
    private void ensureFolderForImport() {
        if (folder != null && !folder.isEmpty()) return;   // جوّه فولدر: نضيف عليه
        String name = defaultName();
        try {
            Store.createFolder(this, name);
            FolderKit.setKind(this, name, FolderKit.KIND_PDF);
            DecBatch.setActiveFolder(this, name);
            folder = name;
            listMode = false;
            Diag.log("import", "new folder for import: " + name);
            logAction("فولدر جديد للاستيراد: «" + name + "»");
        } catch (Throwable t) { Diag.log("import", "folder create fail " + t); }
    }

    /**
     * مفيش استيراد جديد هنا: الصور المختارة بتروح لمحرك «استيراد صور» الموجود
     * (MainActivity.importOne) في مستند جوه نفس الفولدر.
     */
    /** فولدر كامل من SAF: صوره تروح لمحرك الاستيراد الموجود. */
    private void importTree(Uri tree) {
        try {
            androidx.documentfile.provider.DocumentFile dir =
                    androidx.documentfile.provider.DocumentFile.fromTreeUri(this, tree);
            if (dir == null) { status.setText("مش قادر أفتح الفولدر"); return; }
            java.util.List<Uri> uris = new java.util.ArrayList<Uri>();
            for (androidx.documentfile.provider.DocumentFile f : dir.listFiles()) {
                String nm = f.getName() == null ? "" : f.getName().toLowerCase();
                if (nm.endsWith(".jpg") || nm.endsWith(".jpeg") || nm.endsWith(".png") || nm.endsWith(".webp")) {
                    uris.add(f.getUri());
                }
            }
            Diag.log("import", "tree folder images=" + uris.size());
            if (uris.isEmpty()) { status.setText("الفولدر مفيهوش صور"); return; }
            importAsync(uris, false);
        } catch (Throwable t) {
            status.setText("تعذر قراءة الفولدر: " + t);
            Diag.log("import", "tree fail " + t);
        }
    }

    private void handToEngine(final java.util.List<Uri> uris) {
        if (uris == null || uris.isEmpty()) { status.setText("مفيش صور مختارة"); return; }
        try {
            java.util.ArrayList<Uri> list = new java.util.ArrayList<Uri>(uris);
            android.content.Intent i = new android.content.Intent(this, MainActivity.class);
            i.putExtra("importFolder", folder);
            i.putParcelableArrayListExtra("importUris", list);
            i.addFlags(android.content.Intent.FLAG_ACTIVITY_NO_ANIMATION);
            Diag.log("import", "handoff to engine folder=" + folder + " images=" + list.size());
            logAction("استيراد " + list.size() + " صورة بمحرك التطبيق");
            startActivity(i);
        } catch (Throwable t) {
            status.setText("تعذر بدء الاستيراد: " + t);
            Diag.log("import", "handoff fail " + t);
        }
    }

    private void prepareAll() {
        if (PrepJob.isRunning()) { attachPrep(); status.setText("التجهيز شغال بالفعل…"); return; }
        if (folder.isEmpty()) { status.setText("اعمل فولدر جديد الأول"); return; }
        if (DecBatch.docsInFolder(this, folder).isEmpty()) { status.setText("الفولدر فاضي"); return; }
        // الشغل بيجرى في خدمة أمامية: لازم إذن الإشعارات (13+) واستثناء البطارية عشان يكمّل
        try { SmcRunService.askPermission(this); } catch (Throwable ignored) {}
        try { SmcRunService.askBatteryExempt(this); } catch (Throwable ignored) {}
        preparing = true;
        if (prepBtn != null) { prepBtn.setEnabled(false); prepBtn.setAlpha(0.45f); }
        status.setText("بيجهّز الملفات…");
        logAction("بدأ تجهيز الملفات");
        prepListener = prepListener();
        PrepJob.setListener(prepListener);
        if (!PrepJob.start(this, folder)) {
            preparing = PrepJob.isRunning();
            if (!preparing) {
                if (prepBtn != null) { prepBtn.setEnabled(true); prepBtn.setAlpha(1f); }
                status.setText("التجهيز ماشتغلش — دوس تاني");
                Diag.log("prep", "start returned false and job not running — flag cleared");
            } else {
                status.setText("التجهيز شغال بالفعل…");
            }
        }
    }

    /** مستمع التجهيز: التقدم والنتيجة. الحالة نفسها في PrepJob مش هنا. */
    private PrepJob.Listener prepListener() {
        return new PrepJob.Listener() {
            @Override public void progress(final int i, final int n, final String msg) {
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (status != null) status.setText("بيجهّز " + i + " من " + n
                                + (msg == null || msg.isEmpty() ? "" : " — " + msg));
                    }
                });
            }
            @Override public void done(final List<FolderKit.Prepared> out, final String f, final boolean canceled) {
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        prepared.clear();
                        prepared.addAll(out);
                        preparedFolder = f;
                        int ok = 0, rev = 0;
                        for (FolderKit.Prepared p : out) {
                            if ("جاهز".equals(p.state)) ok++; else rev++;
                        }
                        preparing = false;
                        if (prepBtn != null) { prepBtn.setEnabled(true); prepBtn.setAlpha(1f); }
                        if (status != null) {
                            status.setText((canceled ? "اتلغى التجهيز — " : "اتجهّز: ")
                                    + ok + " جاهز · " + rev + " محتاج مراجعة (" + out.size() + " ملف)");
                        }
                        Diag.log("autoprepare", "autoprepare: done files=" + out.size() + " canceled=" + canceled);
                        logAction("خلص التجهيز: " + ok + " جاهز · " + rev + " مراجعة");
                        refresh();
                        if (pendingStart && !canceled) {
                            pendingStart = false;
                            Diag.log("start", "[start] resume after prepare");
                            startAll(!askBeforeSave());
                        } else {
                            pendingStart = false;
                        }
                    }
                });
            }
        };
    }

    /** الشاشة اتفتحت والتجهيز لسه شغال (اتقفلت وفتحت، أو رجع من الخلفية): نتعلّق بالحالة الحقيقية. */
    private void attachPrep() {
        if (!PrepJob.isRunning()) {
            // الجوب مش شغال: العلم لازم يتفكّ مهما كان — ده اللي كان بيعلّق زرار «ابدأ»
            if (preparing) Diag.log("prep", "stale preparing cleared (job not running)");
            preparing = false;
            if (prepBtn != null) { prepBtn.setEnabled(true); prepBtn.setAlpha(1f); }
            // خلص واحنا بره التطبيق: نعرض النتيجة المحفوظة بدل ما تفضل الشاشة فاضية
            List<FolderKit.Prepared> res = PrepJob.results();
            if (res != null && !res.isEmpty() && prepared.isEmpty()) {
                prepared.clear();
                prepared.addAll(res);
                preparedFolder = PrepJob.folder();
                int ok = 0, rev = 0;
                for (FolderKit.Prepared p : res) if ("جاهز".equals(p.state)) ok++; else rev++;
                if (status != null) status.setText("اتجهّز: " + ok + " جاهز · " + rev
                        + " محتاج مراجعة (" + res.size() + " ملف)");
                refresh();
            }
            return;
        }
        preparing = true;
        if (prepBtn != null) { prepBtn.setEnabled(false); prepBtn.setAlpha(0.45f); }
        if (status != null) {
            status.setText(PrepJob.total() > 0
                    ? "بيجهّز " + PrepJob.index() + " من " + PrepJob.total() + "…"
                    : "بيجهّز الملفات…");
        }
        prepListener = prepListener();
        PrepJob.setListener(prepListener);
        Diag.log("prep", "attach to running job folder=" + PrepJob.folder());
    }

    /** إدخال رقم القرار يدويًا (أرقام عربية أو إنجليزية أو لصق). */
    private void typeNumberDialog(final Store.Doc doc, final int serialNo) {
        typeNumberDialog(doc, serialNo, "");
    }

    private void typeNumberDialog(final Store.Doc doc, final int serialNo, String prefill) {
        LinearLayout body = Ui.column(this);
        final EditText in = new EditText(this);
        in.setHint("مثال: 202641253703");
        in.setHintTextColor(Ui.MUTED);
        in.setTextColor(Ui.TEXT);
        in.setTextSize(16f);
        in.setSingleLine(true);
        in.setInputType(android.text.InputType.TYPE_CLASS_NUMBER | android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL);
        if (prefill != null && !prefill.isEmpty()) in.setText(prefill);
        GradientDrawable bg = Ui.bg(Ui.CARD, 12, this);
        bg.setStroke(d(1), Ui.CARD_STROKE);
        in.setBackground(bg);
        in.setPadding(d(12), d(12), d(12), d(12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, d(52));
        lp.setMargins(0, d(8), 0, 0);
        body.addView(in, lp);
        final TextView err = Ui.text(this, "", 11, Ui.RED, false);
        err.setVisibility(View.GONE);
        body.addView(err);
        body.addView(Ui.muted(this, "بيتقبل أرقام عربية (٢٠٢٦…) أو إنجليزية، وأي مسافات أو شرطات بتتشال.", 10.5f));
        in.requestFocus();
        sheet("اكتب رقم القرار", body, "احفظ", new Runnable() {
            @Override public void run() {
                String raw = in.getText().toString();
                String num = NumPick.normalizeDigits(raw).replaceAll("[^0-9]", "");
                if (num.length() < 9) {
                    err.setText("الرقم قصير — لازم 9 أرقام على الأقل");
                    err.setVisibility(View.VISIBLE);
                    return;
                }
                doc.name = DecNames.named(num, serialNo);
                doc.num = num;
                doc.modified = System.currentTimeMillis();
                Store.save(DecFolderActivity.this, doc);
                logAction("رقم مكتوب يدوي: " + num);
                final Store.Doc d0 = doc;
                final String num0 = num;
                status.setText("بیتعلم قوالب الأرقام من الصفحة…");
                new Thread(new Runnable() {
                    @Override public void run() {
                        final int learned = FolderKit.learnFromTyped(DecFolderActivity.this, d0, num0);
                        runOnUiThread(new Runnable() {
                            @Override public void run() {
                                status.setText(learned > 0
                                        ? "اتعلم " + learned + " شكل رقم جديد — الملفات الجاية هتتقرا لوحدها"
                                        : "اتحفظ الرقم — الجليفات مش واضحة كفاية للتعلم");
                                refresh();
                            }
                        });
                    }
                }).start();
                refresh();
            }
        });
    }

    // ---------- مسح ----------

    private void confirmDeleteDoc(final Store.Doc doc) {
        sheet("تحذف " + (doc.name == null ? doc.id : doc.name) + "؟",
                Ui.muted(this, "هيتشال من الفولدر ومن الدفعة الحالية، ويتم إعادة ترقيم الباقي (001، 002…).", 12),
                "احذف", new Runnable() {
            @Override public void run() {
                deleteDocNow(doc, true);
            }
        });
    }

    /** حذف ملف واحد فعليًا (نفس المسار القديم) — بيتنادى من الحذف الفردي والجماعي. */
    private void deleteDocNow(final Store.Doc doc, boolean renumberNow) {
        {
            {
                String removedNum = DecDup.number(doc);
                // 1) الملف نفسه (meta + صور مصدر)
                Store.deleteDoc(DecFolderActivity.this, doc.id);
                // 2) الـPDF المجهّز بتاعه (بالمستند نفسه مش بالسيريال)
                try {
                    java.io.File pdf = FolderKit.preparedPdfFor(DecFolderActivity.this, folder, doc.id);
                    if (pdf != null && pdf.exists()) pdf.delete();
                } catch (Throwable ignored) {}
                // 3) سجلات الدفعة والرفع
                try { SmcFlow.get().dropDoc(doc.id); } catch (Throwable ignored) {}
                // الحذف يمسح أي رقم محفوظ — ممنوع رقم ملف محذوف يتنقل لملف تاني
                try { ScannerActivity.clearRawNumber(); } catch (Throwable ignored) {}
                DecDup.forget(DecFolderActivity.this, doc.id);
                // إعادة الترقيم مرة واحدة بعد الحذف (في الحذف الجماعي بتتعمل بعد كل الملفات)
                if (renumberNow) renumber();
                List<Store.Doc> left = DecBatch.docsInFolder(DecFolderActivity.this, folder);
                StringBuilder nums = new StringBuilder();
                for (Store.Doc d : left) {
                    String n = DecDup.number(d);
                    if (nums.length() > 0) nums.append(',');
                    nums.append(n.isEmpty() ? "—" : n);
                }
                Diag.log("del", "[del] file=" + (doc.name == null ? doc.id : doc.name)
                        + " removed num=" + (removedNum.isEmpty() ? "—" : removedNum) + " left=" + left.size());
                Diag.log("folder", "[folder] files=" + left.size() + " nums=[" + nums + "]");
                logAction("اتحذف ملف من الفولدر + إعادة ترقيم");
                if (renumberNow) refresh();
            }
        }
    }

    private void confirmDeleteFolder(final String f) {
        sheet("تحذف الفولدر وكل ملفاته؟", Ui.muted(this, f + "\nهيتشال الفولدر وكل ملفاته من التطبيق.", 12), "احذف", new Runnable() {
            @Override public void run() {
                Store.deleteFolderDeep(DecFolderActivity.this, f);
                deleteFolderFiles(f);
                if (f.equals(folder)) folder = "";
                listMode = true;
                logAction("اتمسح فولدر «" + f + "» وكل ملفاته");
                refresh();
            }
        });
    }

    /** يحذف مجلد ملفات الفولدر الجاهزة من filesDir. */
    private void deleteFolderFiles(String f) {
        try {
            File dir = new File(new File(getFilesDir(), "dec"), FolderKit.safe(f));
            deleteRec(dir);
        } catch (Throwable t) {
            Diag.log("decfolder", "delete files fail " + t);
        }
    }

    private void deleteRec(File f) {
        if (f == null || !f.exists()) return;
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) deleteRec(k);
        f.delete();
    }

    private void renumber() {
        List<Store.Doc> docs = DecBatch.docsInFolder(this, folder);
        List<String> names = new ArrayList<String>();
        for (Store.Doc doc : docs) names.add(doc.name == null ? "" : doc.name);
        List<String> fixed = DecNames.renumber(names);
        for (int i = 0; i < docs.size(); i++) {
            Store.Doc doc = docs.get(i);
            doc.name = fixed.get(i);
            // الرقم المخزّن يتطابق مع الاسم دايماً (الاسم هو المصدر)
            doc.num = DecBatch.numberFromName(doc.name);
            doc.modified = System.currentTimeMillis();
            Store.save(this, doc);
        }
    }

    private void exportCsv() {
        List<Store.Doc> docs = DecBatch.docsInFolder(this, folder);
        if (docs.isEmpty()) { status.setText("مفيش ملفات"); return; }
        List<SmcFlow.Item> items = new ArrayList<SmcFlow.Item>();
        for (Store.Doc doc : docs) {
            SmcFlow.Item it = new SmcFlow.Item();
            it.name = doc.name == null ? doc.id : doc.name;
            it.number = DecBatch.numberFromName(it.name);
            it.invoice = NumPick.invoiceFromName(it.name);
            it.state = it.number.isEmpty() ? "محتاج مراجعة" : "تم";
            for (FolderKit.Prepared p : prepared) {
                if (p.docId.equals(doc.id)) { it.state = p.state; it.stopAt = p.reason; }
            }
            items.add(it);
        }
        final List<SmcFlow.Item> its = items;
        new Thread(new Runnable() {
            @Override public void run() {
                String path = "";
                String err = "";
                try {
                    path = CsvOut.saveToDownloads(DecFolderActivity.this, folder, its);
                } catch (Throwable t) { err = String.valueOf(t); }
                final String p0 = path, e0 = err;
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (!e0.isEmpty()) { status.setText("تعذر التصدير: " + e0); return; }
                        status.setText(p0.isEmpty() ? "اتعمل CSV بس مش اتحفظ في التنزيلات" : "اتحفظ في: " + p0);
                        Ui.dialog(DecFolderActivity.this)
                                .setTitle("CSV جاهز")
                                .setMessage(p0.isEmpty() ? "الملف في الكاش — شاركه من هنا" : "اتحفظ في: " + p0)
                                .setPositiveButton("مشاركة", new android.content.DialogInterface.OnClickListener() {
                                    @Override public void onClick(android.content.DialogInterface d, int w) {
                                        java.io.File f = CsvOut.lastFile;
                                        if (f == null || !f.exists()) { toast("الملف مش موجود"); return; }
                                        Exporter.shareFile(DecFolderActivity.this, f, "text/csv", f.getName());
                                    }
                                })
                                .setNegativeButton("تمام", null)
                                .show();
                    }
                });
            }
        }).start();
        logAction("تصدير CSV");
    }

    private void sessionStart() {
        if (folder.isEmpty()) { openNewFolderSheet(); return; }
        status.setText("جلسة على «" + folder + "» — الترقيم بيكمل من "
                + (DecBatch.docsInFolder(this, folder).size() + 1));
        logAction("بدأ جلسة");
        cameraSheet();
    }

    // ---------- ملقاط قبل الرفع: اختيار الملفات ----------

    private java.util.Set<String> loadSkip() {
        java.util.Set<String> out = new java.util.HashSet<String>();
        try {
            String raw = Store.prefs(this).getString("decSkip_" + folder, "");
            if (raw != null && !raw.isEmpty()) {
                for (String id : raw.split("\n")) if (!id.trim().isEmpty()) out.add(id.trim());
            }
        } catch (Throwable ignored) {}
        return out;
    }

    private void saveSkip() {
        try {
            StringBuilder sb = new StringBuilder();
            for (String id : pickSkip) sb.append(id).append("\n");
            Store.prefs(this).edit().putString("decSkip_" + folder, sb.toString()).apply();
        } catch (Throwable ignored) {}
    }

    private void openPicker() {
        if (folder.isEmpty()) { status.setText("اعمل فولدر جديد الأول"); return; }
        final List<Store.Doc> docs = DecBatch.docsInFolder(this, folder);
        if (docs.isEmpty()) { status.setText("الفولدر فاضي"); return; }
        pickSkip = loadSkip();

        pickOverlay = new FrameLayout(this);
        pickOverlay.setBackgroundColor(Ui.BG);
        LinearLayout col = Ui.column(this);
        pickOverlay.addView(col, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // هيدر رفيع (52dp): رجوع صغير + عنوان سطر واحد + العدد
        LinearLayout top = Ui.row(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(d(8), d(4), d(10), d(4));
        top.setMinimumHeight(d(52));
        ImageView back = Icons.button(this, Icons.BACK, Ui.TEXT, new View.OnClickListener() {
            @Override public void onClick(View v) { closePicker(); }
        });
        top.addView(back);
        pickCounter = Ui.muted(this, "", 11.5f);
        TextView pickTitle = Ui.text(this, "اختار الملفات اللي تترفع", 15, Ui.TEXT, true);
        LinearLayout tt = Ui.column(this);
        tt.addView(pickTitle);
        tt.addView(pickCounter);
        Ui.margins(tt, this, 8, 0, 0, 0);
        top.addView(tt, Ui.weight(1f));
        col.addView(top);

        LinearLayout tools = Ui.row(this);
        tools.setPadding(d(12), 0, d(12), d(4));
        TextView allBtn = secondary("تحديد الكل");
        allBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { pickSkip.clear(); saveSkip(); renderPick(docs); }
        });
        tools.addView(allBtn, Ui.weight(1f));
        LinearLayout.LayoutParams np = Ui.weight(1f);
        np.setMargins(d(8), 0, 0, 0);
        TextView noneBtn = secondary("إلغاء الكل");
        noneBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                for (Store.Doc doc : docs) pickSkip.add(doc.id);
                saveSkip();
                renderPick(docs);
            }
        });
        tools.addView(noneBtn, np);
        col.addView(tools);

        ScrollView sc = new ScrollView(this);
        pickList = Ui.column(this);
        pickList.setPadding(d(12), d(6), d(12), d(12));
        sc.addView(pickList);
        col.addView(sc, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        TextView go = primary("ابدأ الكل");
        go.setMinHeight(d(50));
        go.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                int chosen = docs.size() - pickSkip.size();
                if (chosen <= 0) { status.setText("مفيش ملف مختار — علّم على الأقل ملف"); return; }
                closePicker();
                startAll(!askBeforeSave());
            }
        });
        Ui.margins(go, this, 12, 6, 12, 14);
        col.addView(go);

        rootFrame.addView(pickOverlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        renderPick(docs);
        logAction("فتحت اختيار الملفات قبل الرفع");
    }

    /** صف أزرار الكارت: يقسم العرض بالتساوي، ويصغّر الخط لو ضاق، ويلفّ لصفّين على الشاشات الضيقة. */
    private LinearLayout actionBox(TextView[] btns) {
        float density = getResources().getDisplayMetrics().density;
        int screenDp = (int) (getResources().getDisplayMetrics().widthPixels / density);
        boolean twoLines = screenDp < 340;
        LinearLayout col = Ui.column(this);
        col.setGravity(Gravity.CENTER_VERTICAL);
        int perRow = twoLines ? 2 : btns.length;
        for (int start = 0; start < btns.length; start += perRow) {
            LinearLayout r = Ui.row(this);
            r.setGravity(Gravity.CENTER_VERTICAL);
            for (int i = start; i < Math.min(start + perRow, btns.length); i++) {
                fitAction(btns[i]);
                LinearLayout.LayoutParams lp = Ui.weight(1f);
                if (i > start) lp.setMargins(d(4), 0, 0, 0);
                r.addView(btns[i], lp);
            }
            if (start > 0) {
                LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                cl.setMargins(0, d(4), 0, 0);
                col.addView(r, cl);
            } else {
                col.addView(r);
            }
        }
        return col;
    }

    /** زرار: سطر واحد، تصغير تلقائي 9–11sp، وارتفاع لمس 48dp. */
    private void fitAction(TextView b) {
        b.setSingleLine(true);
        b.setGravity(Gravity.CENTER);
        b.setMinHeight(d(48));
        b.setPadding(d(4), d(6), d(4), d(6));
        try {
            b.setAutoSizeTextTypeUniformWithConfiguration(9, 11, 1,
                    android.util.TypedValue.COMPLEX_UNIT_SP);
        } catch (Throwable ignored) {}
    }

    private void closePicker() {
        try { if (pickOverlay != null) rootFrame.removeView(pickOverlay); } catch (Throwable ignored) {}
        pickOverlay = null;
    }

    private void renderPick(final List<Store.Doc> docs) {
        if (pickList == null) return;
        pickList.removeAllViews();
        java.util.Map<String, Integer> dc = DecDup.counts(docs);
        String dm = DecDup.message(dc);
        if (!dm.isEmpty()) {
            LinearLayout pb = Ui.column(this);
            pb.setPadding(d(10), d(6), d(10), d(6));
            pb.setBackground(Ui.bg(0x22FF6B6B, 10, this));
            pb.addView(Ui.text(this, "⚠ " + dm, 11.5f, 0xFF8A2B2B, true));
            LinearLayout pr = Ui.row(this);
            pr.setGravity(Gravity.CENTER_VERTICAL);
            TextView pa = primary("كمّل بالكل");
            pa.setMinHeight(d(40));
            pa.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    Diag.log("dup", "dup-choice=all");
                    dupConfirmed = true; dupFirstOnly = false;
                    closePicker();
                    startAll(!askBeforeSave());
                }
            });
            pr.addView(pa, Ui.weight(1f));
            TextView po = secondary("واحد بس");
            po.setMinHeight(d(40));
            po.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    Diag.log("dup", "dup-choice=one");
                    dupConfirmed = true; dupFirstOnly = true;
                    closePicker();
                    startAll(!askBeforeSave());
                }
            });
            LinearLayout.LayoutParams plp = Ui.weight(1f);
            plp.setMargins(d(8), 0, 0, 0);
            pr.addView(po, plp);
            pb.addView(pr);
            pickList.addView(pb);
        }
        for (int i = 0; i < docs.size(); i++) {
            final Store.Doc doc = docs.get(i);
            boolean on = !pickSkip.contains(doc.id);
            String num = DecBatch.numberFromName(doc.name == null ? "" : doc.name);
            LinearLayout row = Ui.row(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(d(10), d(12), d(10), d(12));
            GradientDrawable bg = Ui.bg(on ? Ui.CHOICE_SEL_BG : Ui.CHOICE_BG, 12, this);
            bg.setStroke(d(1), on ? Ui.AMBER_ACCENT : Ui.CHOICE_STROKE);
            row.setBackground(bg);
            LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rp.setMargins(0, d(6), 0, 0);
            TextView mark = Ui.text(this, on ? "☑" : "☐", 16, on ? Ui.CHOICE_SEL_ICON : Ui.MUTED, true);
            row.addView(mark);
            TextView nm = Ui.text(this, DecNames.named(doc.name == null ? doc.id : doc.name, i + 1),
                    12.5f, on ? Ui.CHOICE_SEL_FG : Ui.TEXT, on);
            nm.setPadding(d(8), 0, d(8), 0);
            row.addView(nm, Ui.weight(1f));
            TextView meta = Ui.muted(this, num.isEmpty() ? "محتاج مراجعة"
                    : (DecDup.isDup(doc, dc) ? num + " · مكرر" : num), 10.5f);
            if (DecDup.isDup(doc, dc)) meta.setTextColor(0xFF8A2B2B);
            else if (on) meta.setTextColor(Ui.CHOICE_SEL_MUTED);
            row.addView(meta);
            row.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (pickSkip.contains(doc.id)) pickSkip.remove(doc.id); else pickSkip.add(doc.id);
                    saveSkip();
                    renderPick(docs);
                }
            });
            pickList.addView(row, rp);
        }
        int chosen = docs.size() - pickSkip.size();
        if (pickCounter != null) pickCounter.setText("مختار " + chosen + " من " + docs.size());
    }

    private boolean dupConfirmed = false;
    private boolean dupFirstOnly = false;

    private void startAll(final boolean saveAll) {
        Diag.log("start", "[start] click");
        if (folder.isEmpty()) { Diag.log("start", "[start] blocked reason=empty-folder"); status.setText("اعمل فولدر جديد الأول"); return; }
        if (preparing) {
            if (!PrepJob.isRunning()) {
                preparing = false;
                pendingStart = false;
                if (prepBtn != null) { prepBtn.setEnabled(true); prepBtn.setAlpha(1f); }
                Diag.log("start", "[start] stale preparing cleared");
            } else {
                Diag.log("start", "[start] blocked reason=preparing");
                pendingStart = true;
                status.setText("مستني التجهيز يخلص وبعدها هبدأ");
                return;
            }
        }
        if (DecBatch.docsInFolder(this, folder).isEmpty()) { status.setText("الفولدر فاضي"); return; }
        // أول ضغطة: نفتح الموقع بس عشان المستخدم يسجّل دخوله بإيده — مفيش أتمتة
        Diag.log("start", "[start] click state=from-folder action=openSite");
        // مفيش armed: الضغطة بتفتح صفحة الموقع والتسلسل بيبدأ من «ابدأ» هناك بعد فحص الحالة
        Store.prefs(this).edit().putBoolean("smcArmed", true).apply();
        final java.util.Map<String, Integer> dupCounts = DecDup.counts(DecBatch.docsInFolder(this, folder));
        final String dupMsg = DecDup.message(dupCounts);
        if (!dupMsg.isEmpty() && !dupConfirmed) {
            Diag.log("start", "[start] blocked reason=dup-waiting-choice");
            status.setText(dupMsg + " — اختار «كمّل بالكل» أو «واحد بس» فوق القائمة");
            logAction("واقف: " + dupMsg);
            return;
        }
        Diag.log("start", "[start] proceed files=" + DecBatch.docsInFolder(this, folder).size());
        status.setText("بيجهّز قائمة المتصفح…");
        final String f = folder;
        new Thread(new Runnable() {
            @Override public void run() {
                // (0) مرحلة تحضير: كل PDF ناقص أو محتاجه إعادة بناء يتبني دلوقتي — قبل بداية الدفعة.
                // ممنوع أي بناء بين أول ملف وآخر ملف (كان بيقفل المسار 35 ث وبيغيّر الملف اللي بيتقرأ).
                int rebuilt = 0, buildFail = 0;
                java.util.List<Store.Doc> docs = DecBatch.docsInFolder(DecFolderActivity.this, f);
                for (int i = 0; i < docs.size(); i++) {
                    Store.Doc d = docs.get(i);
                    if (d == null) continue;
                    int serial = i + 1;
                    java.io.File pdf = FolderKit.preparedPdfFor(DecFolderActivity.this, f, d.id);
                    if (!pdfStale(pdf, d)) continue;
                    String nm = d.name == null ? d.id : d.name;
                    Diag.log("preflow", "[preflow] build " + nm + " serial=" + serial);
                    if (buildPdfFor(d, serial, "preflow") == null) { buildFail++; Diag.log("preflow", "[preflow] fail " + nm); }
                    else rebuilt++;
                }
                Diag.log("preflow", "[preflow] rebuild " + rebuilt + " files" + (buildFail > 0 ? " · fail " + buildFail : ""));
                List<SmcFlow.Item> all = DecBatch.build(DecFolderActivity.this, f);
                java.util.Set<String> skip = loadSkip();
                // المترفع قبل كده + التكرار: يتخطى (بالرقم — الرقم بيفضل مسجل بعد الحذف)
                java.util.Set<String> upNums = DecDup.uploadedNumbers(DecFolderActivity.this);
                java.util.Set<String> seenNums = new java.util.HashSet<String>();
                for (SmcFlow.Item it : all) {
                    String n = DecDup.number(it.name);
                    if (!n.isEmpty() && upNums.contains(n)) { skip.add(it.docId); continue; }
                    if (!n.isEmpty()) {
                        if (seenNums.contains(n)) {
                            if (dupFirstOnly) skip.add(it.docId);
                        } else seenNums.add(n);
                    }
                }
                final List<SmcFlow.Item> items = new ArrayList<SmcFlow.Item>();
                for (SmcFlow.Item it : all) if (it.docId.isEmpty() || !skip.contains(it.docId)) items.add(it);
                final int skipped = all.size() - items.size();

                int ready = 0;
                for (SmcFlow.Item it : items) if (!it.number.isEmpty() && !it.path.isEmpty()) ready++;
                final int readyCount = ready;
                final int total = items.size();
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (readyCount == 0) {
                            status.setText("مفيش ملفات جاهزة — دوس «تجهيز الملفات» الأول");
                            return;
                        }
                        SmcFlow.get().setItems(items);
                        SmcFlow.get().setSkipped(skipped);
                        SmcFlow.get().setAutoSave(saveAll);
                        Intent i = new Intent(DecFolderActivity.this, SmcActivity.class);
                        i.putExtra("flow", true);
                        startActivity(i);
                        status.setText("بدأ " + readyCount + " من " + total
                                + (skipped > 0 ? " · متخطّى " + skipped : ""));
                        logAction("بدأ رفع " + readyCount + " ملف (متخطّى " + skipped + ")");
                    }
                });
            }
        }).start();
    }

    /** التسلسل شغال دلوقتي؟ ممنوع أي بناء PDF وهو شغال. */
    private boolean flowBusy() {
        try { return SmcFlow.get().isRunning(); } catch (Throwable t) { return false; }
    }

    /** يبني PDF للملف من صوره ويحطه في مسار التجهيز. */
    private java.io.File buildPdfFor(Store.Doc doc, int serialNo) { return buildPdfFor(doc, serialNo, "open"); }

    private java.io.File buildPdfFor(Store.Doc doc, int serialNo, String tag) {
        try {
            java.io.File dst = FolderKit.preparedPdfFor(this, folder, doc.id);
            java.io.File built = null;
            java.io.File src = FolderKit.srcPdf(this, doc);
            if (src != null && src.exists()) built = src;
            if (built == null || built.length() < 1000) built = Exporter.buildPdfCapped(this, doc, FolderKit.MAX_BYTES);
            if (built == null || !built.exists() || built.length() < 1000) return null;
            if (!built.getAbsolutePath().equals(dst.getAbsolutePath())) copyFile(built, dst);
            Diag.log(tag, "built pdf=" + dst.getName() + " bytes=" + dst.length());
            return dst;
        } catch (Throwable t) {
            Diag.log("open", "build pdf fail " + t);
            return null;
        }
    }

    /**
     * الـPDF المجهّز قديم لو الملف اتعدّل بعده (إعادة تصوير أو حذف صفحة)، أو عدد صفحاته
     * مش مطابق لصفحات الملف دلوقتي — في الحالتين بنعيد بناءه من الصفحات الحالية.
     */
    private boolean pdfStale(java.io.File pdf, Store.Doc doc) {
        try {
            if (!pdf.exists() || pdf.length() < 1000) return true;
            if (doc == null) return false;
            // القرار بالبصمة مش بوقت التعديل: تغيير الاسم/الرقم مش تغيير محتوى،
            // وكان بيخلي كل ملف «قديم» بعد التجهيز وبيعيد بناء الـPDF في نص الدفعة.
            String sig = Store.pagesSig(doc);
            if (doc.pdfSig != null && !doc.pdfSig.isEmpty()) {
                if (!doc.pdfSig.equals(sig)) {
                    Diag.log("open", "prepared stale=pages-changed doc=" + doc.id + " pdf=" + pdf.getName()
                            + " sig=" + doc.pdfSig + " now=" + sig);
                    return true;
                }
                return false;
            }
            // ملفات قديمة (قبل 1.33) ملهاش بصمة: نرجع لوقت التعديل
            if (pdf.lastModified() < doc.modified) {
                Diag.log("open", "prepared stale=older-than-doc doc=" + doc.id + " pdf=" + pdf.getName());
                return true;
            }
            // لو المستند أصله PDF مستورد، عدد صفحات المصدر مش مرتبط بعدد صفحات الملف
            if (FolderKit.srcPdf(this, doc).exists()) return false;
            int pages = FolderKit.pdfPages(pdf);
            if (pages > 0 && doc.pages != null && !doc.pages.isEmpty() && pages != doc.pages.size()) {
                Diag.log("open", "prepared stale=pages " + pages + "≠" + doc.pages.size() + " doc=" + doc.id);
                return true;
            }
        } catch (Throwable t) {
            Diag.log("open", "prepared check fail " + t);
        }
        return false;
    }

    /**
     * بعد «إعادة تصوير» لازم نرجع على نفس الفولدر — حتى لو الشاشة اتعملت من جديد والشاشة
     * كانت هتبدأ على قائمة الفولدرات. بيرجع true لو رجّعنا فعلاً.
     */
    private boolean applyRedoReturn() {
        try {
            String rr = Store.redoReturn(this);
            if (rr == null || rr.isEmpty()) return false;
            Store.clearRedoReturn(this);
            if (!Store.allFolders(this).contains(rr)) return false;
            folder = rr;
            listMode = false;
            try { DecBatch.setActiveFolder(this, rr); } catch (Throwable ignored) {}
            Diag.log("redo", "return to folder=" + rr);
            return true;
        } catch (Throwable t) {
            Diag.log("redo", "return fail " + t);
            return false;
        }
    }

    /**
     * استيراد على خيط خلفي واحد: كل صورة تتعالج وتتحفظ، والقايمة تتحدث على الـmain بعد كل صورة
     * مع مؤشر «جاري الاستيراد N من M». مفيش أي شغل تقيل على الـmain thread.
     */
    private void importAsync(final java.util.List<Uri> picked, final boolean pairMode) {
        if (picked == null || picked.isEmpty()) { toast("مفيش صور مختارة"); return; }
        final int total = picked.size();
        status.setText("جاري الاستيراد 0 من " + total + "…");
        new Thread(new Runnable() {
            @Override public void run() {
                long t0 = System.currentTimeMillis();
                if (pairMode) {
                    int n = 0;
                    try {
                        n = importPairImages(picked);
                    } catch (OutOfMemoryError oom) {
                        Diag.log("import", "fail OOM pair");
                    } catch (Throwable t) {
                        Diag.log("import", "fail " + t.getClass().getSimpleName() + ": " + t.getMessage());
                        Crash.log(DecFolderActivity.this, "import", t);
                    }
                    final int ok = n;
                    Diag.log("import", "pair import done ok=" + ok + " ms=" + (System.currentTimeMillis() - t0));
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            status.setText(ok > 0 ? ("اتضاف ملف واحد من " + total + " صور") : "تعذر استيراد الصور");
                            // مفيش تجهيز تلقائي بعد الاستيراد — التجهيز لما يدوس «تجهيز الملفات»
                            if (ok > 0) refresh();
                        }
                    });
                    return;
                }
                int done = 0, ok = 0;
                // نوع الفولدر هو اللي بيحدد التقسيم: «صورتين» = ملف كل صورتين، غير كده ملف لكل صورة
                final int perDoc = FolderKit.KIND_PAIRS.equals(FolderKit.kind(DecFolderActivity.this, folder)) ? 2 : 1;
                Store.Doc cur = null;
                for (Uri u : picked) {
                    long s0 = System.currentTimeMillis();
                    boolean good = false;
                    String newId = null;
                    try {
                        if (cur == null || cur.pages.size() >= perDoc) {
                            cur = Store.createDoc(DecFolderActivity.this,
                                    Store.nextSerialName(DecFolderActivity.this, folder), folder);
                        }
                        Store.Doc d = cur;
                        newId = d.id;
                        good = importImagePage(d, u);
                        if (!good) {
                            Diag.log("import", "fail page uri=" + u);
                            try { Store.deleteDoc(DecFolderActivity.this, d.id); } catch (Throwable ignored) {}
                        }
                    } catch (OutOfMemoryError oom) {
                        Diag.log("import", "fail OOM page " + (done + 1));
                        if (newId != null) { try { Store.deleteDoc(DecFolderActivity.this, newId); } catch (Throwable ignored) {} }
                    } catch (Throwable t) {
                        Diag.log("import", "fail " + t.getClass().getSimpleName() + ": " + t.getMessage());
                        if (newId != null) { try { Store.deleteDoc(DecFolderActivity.this, newId); } catch (Throwable ignored) {} }
                    }
                    done++;
                    if (good) ok++;
                    Diag.log("import", "page " + done + "/" + total + " ms="
                            + (System.currentTimeMillis() - s0) + " ok=" + good);
                    final int fd = done, fok = ok;
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            status.setText("جاري الاستيراد " + fd + " من " + total + "…");
                            refresh();
                        }
                    });
                }
                final int fok = ok;
                Diag.log("import", "gallery done total=" + total + " ok=" + fok
                        + " ms=" + (System.currentTimeMillis() - t0));
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        status.setText(fok > 0 ? ("اتضاف " + fok + " ملف من " + total + " صورة ✓")
                                : "تعذر استيراد الصور — شوف السجل");
                        logAction("استيراد من الجاليري: " + fok + " ملف من " + total + " صورة");
                        // مفيش تجهيز تلقائي بعد الاستيراد — التجهيز لما يدوس «تجهيز الملفات»
                        if (fok > 0) refresh();
                    }
                });
            }
        }).start();
    }

    /** صورة واحدة → صفحة في الملف: EXIF + قص على الورقة + فلتر، ونحفظ الأصل والمعالج. */
    private boolean importImagePage(Store.Doc d, Uri u) {
        android.graphics.Bitmap bmp = null;
        try {
            int orient = 1;
            try (java.io.InputStream in = getContentResolver().openInputStream(u)) {
                if (in != null) orient = new android.media.ExifInterface(in)
                        .getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1);
            } catch (Throwable ignored) {}
            byte[] bytes = null;
            try (java.io.InputStream in = getContentResolver().openInputStream(u)) {
                if (in == null) return false;
                java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int r;
                while ((r = in.read(buf)) > 0) bo.write(buf, 0, r);
                bytes = bo.toByteArray();
            }
            if (bytes == null || bytes.length == 0) return false;
            int q = Store.captureQuality(this);
            // سقف 2200px للاستيراد: 3000px = ~48 ميجا للصورة الواحدة، ومع 3 صور الذاكرة بتخلص
            int cap = Math.min(2200, q == 2 ? 3000 : q == 1 ? 2200 : 1600);
            Diag.log("import", "local page decode bytes=" + (bytes.length / 1024) + "KB cap=" + cap);
            bmp = Img.decodeBytes(bytes, cap);
            if (bmp == null) { Diag.log("import", "fail decode null"); return false; }
            Diag.log("import", "local page decoded " + bmp.getWidth() + "x" + bmp.getHeight());
            int deg = orient == 6 ? 90 : orient == 3 ? 180 : orient == 8 ? 270 : 0;
            if (deg != 0) {
                android.graphics.Bitmap rot = Img.rotate(bmp, deg);
                if (rot != null && rot != bmp) { bmp.recycle(); bmp = rot; }
            }
            String pid = "p" + System.currentTimeMillis();
            while (d.pages.contains(pid)) pid = pid + "x";
            Img.saveJpeg(bmp, Store.origFile(this, d.id, pid), 92);
            try {
                float[] c = Img.detectCorners(bmp, Store.cropMarginPct(this) / 100.0);
                if (c != null) {
                    float[] pts = new float[8];
                    for (int i = 0; i < 4; i++) {
                        pts[i * 2] = c[i * 2] * bmp.getWidth();
                        pts[i * 2 + 1] = c[i * 2 + 1] * bmp.getHeight();
                    }
                    android.graphics.Bitmap w = Img.warpPerspective(bmp, pts);
                    if (w != null && w != bmp) { bmp.recycle(); bmp = w; }
                }
            } catch (Throwable ignored) {}
            android.graphics.Bitmap out = Img.applyFilter(bmp, Store.filter(this), 0, 0);
            if (out == null) { Diag.log("import", "fail filter null"); return false; }
            Img.saveJpeg(out, Store.procFile(this, d.id, pid), 90);
            if (out != bmp && !out.isRecycled()) out.recycle();
            if (!bmp.isRecycled()) bmp.recycle();
            d.pages.add(pid);
            Store.save(this, d);
            Diag.log("import", "local page=" + pid + " doc=" + d.id + " pages=" + d.pages.size());
            return true;
        } catch (OutOfMemoryError oom) {
            Diag.log("import", "fail OOM doc=" + (d == null ? "-" : d.id));
            return false;
        } catch (Throwable t) {
            Diag.log("import", "fail " + t.getClass().getSimpleName() + ": " + t.getMessage());
            return false;
        } finally {
            try { if (bmp != null && !bmp.isRecycled()) bmp.recycle(); } catch (Throwable ignored) {}
        }
    }

    /** «صفحات الملف»: كل صفحة لوحدها مع «إعادة»/«حذف» — فولدر الصورتين بس. */
    private void openPages(Store.Doc doc) {
        if (doc == null) return;
        try {
            Intent i = new Intent(this, PagesActivity.class);
            i.putExtra(PagesActivity.EXTRA_DOC, doc.id);
            i.putExtra(PagesActivity.EXTRA_FOLDER, folder);
            startActivity(i);
            Diag.log("pages", "open pages doc=" + doc.id + " folder=" + folder);
        } catch (Throwable t) {
            toast("تعذر فتح الصفحات: " + t);
        }
    }

    /** «إعادة»: كاميرا على الملف ده بس في وضع إعادة (يدوي + استبدال الصفحات). مفيش ملف جديد. */
    private void redoDoc(Store.Doc doc, int serial) {
        if (doc == null) return;
        try {
            Store.setRedoReturn(this, folder);
            Intent i = new Intent(this, ScannerActivity.class);
            i.putExtra("redoDocId", doc.id);
            startActivity(i);
            Diag.log("redo", "redo open doc=" + doc.id + " serial=" + serial);
            logAction("إعادة تصوير " + (doc.name == null ? doc.id : doc.name));
        } catch (Throwable t) {
            toast("تعذر فتح الكاميرا: " + t);
            Diag.log("redo", "redo fail " + t);
        }
    }

    private void openDoc(final Store.Doc doc, final int serialNo) {
        final java.io.File pdf = FolderKit.preparedPdfFor(this, folder, doc.id);
        final boolean stale = pdfStale(pdf, doc);
        final boolean busy = flowBusy();
        final boolean needBuild = stale && !busy;
        final String display = DecNames.named(doc.name == null ? doc.id : doc.name, serialNo);
        if (stale && busy) {
            Diag.log("open", "build skipped — flow running pdf=" + pdf.getName());
            if (!pdf.exists()) { toast("الدفعة شغالة — مش هبني PDF دلوقتي"); return; }
        }
        if (needBuild) Diag.log("open", "open: prepared=no → building pdf");
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    if (needBuild) {
                        java.io.File built = buildPdfFor(doc, serialNo);
                        if (built == null) {
                            runOnUiThread(new Runnable() {
                                @Override public void run() { toast("مش قادر أعمل PDF — الصور ناقصة"); }
                            });
                            return;
                        }
                    }
                    java.io.File dir = new java.io.File(getCacheDir(), "shared");
                    if (!dir.exists()) dir.mkdirs();
                    java.io.File dst = new java.io.File(dir, display + ".pdf");
                    copyFile(pdf, dst);
                    final Intent view = new Intent(Intent.ACTION_VIEW);
                    view.setDataAndType(android.net.Uri.parse(
                            "content://com.mahmoud.fastscanner.files/shared/" + android.net.Uri.encode(dst.getName())),
                            "application/pdf");
                    view.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            try {
                                startActivity(view);
                            } catch (android.content.ActivityNotFoundException e) {
                                toast("مفيش عارض PDF على الجهاز");
                            } catch (Throwable t) {
                                toast("تعذر الفتح: " + t);
                            }
                        }
                    });
                } catch (final Throwable t) {
                    runOnUiThread(new Runnable() {
                        @Override public void run() { toast("تعذر الفتح: " + t); }
                    });
                }
            }
        }).start();
    }

    /** حفظ PDF الملف في Download/FastScanner/<الفولدر>/. */
    private void saveDoc(final Store.Doc doc, final int serialNo) {
        final java.io.File pdf = FolderKit.preparedPdfFor(this, folder, doc.id);
        final boolean stale = pdfStale(pdf, doc);
        final boolean busy = flowBusy();
        final boolean needBuild = stale && !busy;
        final String display = DecNames.named(doc.name == null ? doc.id : doc.name, serialNo);
        if (stale && busy) {
            Diag.log("save", "build skipped — flow running pdf=" + pdf.getName());
            if (!pdf.exists()) { toast("الدفعة شغالة — مش هبني PDF دلوقتي"); return; }
        }
        if (needBuild) Diag.log("save", "save: prepared=no → building pdf");
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    if (needBuild) {
                        java.io.File built = buildPdfFor(doc, serialNo);
                        if (built == null) {
                            runOnUiThread(new Runnable() {
                                @Override public void run() { toast("مش قادر أعمل PDF — الصور ناقصة"); }
                            });
                            return;
                        }
                    }
                    final String path = Exporter.saveToDownloads(DecFolderActivity.this, pdf,
                            display + ".pdf", "application/pdf", folder);
                    runOnUiThread(new Runnable() {
                        @Override public void run() { toast("اتحفظ في " + path); }
                    });
                } catch (final Throwable t) {
                    runOnUiThread(new Runnable() {
                        @Override public void run() { toast("تعذر الحفظ: " + t); }
                    });
                }
            }
        }).start();
    }

    /** مشاركة/حفظ كل ملفات الفولدر مرة واحدة. */
    private void shareOrSaveFolder(final String f) {
        final List<Store.Doc> docs = DecBatch.docsInFolder(this, f);
        if (docs.isEmpty()) { toast("الفولدر فاضي"); return; }
        shareDocs(docs);
    }

    /** مشاركة/حفظ مجموعة ملفات من الفولدر (كلها أو المحدد بس). */
    private void shareDocs(final List<Store.Doc> docs) {
        final String f = folder;
        if (docs == null || docs.isEmpty()) { toast("مفيش ملفات"); return; }
        final List<Store.Doc> all = DecBatch.docsInFolder(this, f);
        final List<java.io.File> pdfs = new ArrayList<java.io.File>();
        final List<String> names = new ArrayList<String>();
        for (Store.Doc d : docs) {
            int i = all.indexOf(d);
            if (i < 0) continue;
            java.io.File p = FolderKit.preparedPdfFor(this, f, d.id);
            if (p.exists() && p.length() > 1000) {
                pdfs.add(p);
                names.add(DecNames.named(d.name == null ? d.id : d.name, i + 1));
            }
        }
        if (pdfs.isEmpty()) { toast("مفيش ملفات متجهزة — دوس «تجهيز الملفات» الأول"); return; }
        Ui.dialog(this)
                .setTitle(f + " · " + pdfs.size() + " ملف")
                .setPositiveButton("مشاركة كل الملفات", new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) {
                        new Thread(new Runnable() {
                            @Override public void run() {
                                try {
                                    java.io.File dir = new java.io.File(getCacheDir(), "shared");
                                    if (!dir.exists()) dir.mkdirs();
                                    ArrayList<android.net.Uri> uris = new ArrayList<android.net.Uri>();
                                    for (int i = 0; i < pdfs.size(); i++) {
                                        java.io.File dst = new java.io.File(dir, names.get(i) + ".pdf");
                                        copyFile(pdfs.get(i), dst);
                                        uris.add(android.net.Uri.parse("content://com.mahmoud.fastscanner.files/shared/"
                                                + android.net.Uri.encode(dst.getName())));
                                    }
                                    Intent send = new Intent(Intent.ACTION_SEND_MULTIPLE);
                                    send.setType("application/pdf");
                                    send.putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris);
                                    send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                                    startActivity(Intent.createChooser(send, f));
                                } catch (final Throwable t) {
                                    runOnUiThread(new Runnable() {
                                        @Override public void run() { toast("تعذر المشاركة: " + t); }
                                    });
                                }
                            }
                        }).start();
                    }
                })
                .setNeutralButton("مشاركة كـzip", new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) {
                        new Thread(new Runnable() {
                            @Override public void run() {
                                try {
                                    java.io.File dir = new java.io.File(getCacheDir(), "shared");
                                    if (!dir.exists()) dir.mkdirs();
                                    java.io.File zip = new java.io.File(dir, FolderKit.safe(f) + ".zip");
                                    java.util.zip.ZipOutputStream zos =
                                            new java.util.zip.ZipOutputStream(new java.io.FileOutputStream(zip));
                                    try {
                                        for (int i = 0; i < pdfs.size(); i++) {
                                            zos.putNextEntry(new java.util.zip.ZipEntry(names.get(i) + ".pdf"));
                                            java.io.FileInputStream in = new java.io.FileInputStream(pdfs.get(i));
                                            byte[] buf = new byte[8192];
                                            int n;
                                            while ((n = in.read(buf)) > 0) zos.write(buf, 0, n);
                                            in.close();
                                            zos.closeEntry();
                                        }
                                    } finally {
                                        zos.close();
                                    }
                                    final java.io.File z0 = zip;
                                    runOnUiThread(new Runnable() {
                                        @Override public void run() {
                                            Exporter.shareFile(DecFolderActivity.this, z0, "application/zip", f);
                                        }
                                    });
                                } catch (final Throwable t) {
                                    runOnUiThread(new Runnable() {
                                        @Override public void run() { toast("تعذر الـzip: " + t); }
                                    });
                                }
                            }
                        }).start();
                    }
                })
                .setNegativeButton("حفظ في التنزيلات", new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) {
                        new Thread(new Runnable() {
                            @Override public void run() {
                                int ok = 0;
                                String last = "";
                                for (int i = 0; i < pdfs.size(); i++) {
                                    try {
                                        last = Exporter.saveToDownloads(DecFolderActivity.this, pdfs.get(i),
                                                names.get(i) + ".pdf", "application/pdf", f);
                                        ok++;
                                    } catch (Throwable ignored) {}
                                }
                                final int ok0 = ok;
                                final String last0 = last;
                                runOnUiThread(new Runnable() {
                                    @Override public void run() {
                                        toast(ok0 == 0 ? "تعذر الحفظ"
                                                : "اتحفظ " + ok0 + " ملف في Download/FastScanner/" + f + "/");
                                    }
                                });
                            }
                        }).start();
                    }
                })
                .show();
    }

    private static void copyFile(java.io.File src, java.io.File dst) throws java.io.IOException {
        java.io.FileInputStream in = new java.io.FileInputStream(src);
        java.io.FileOutputStream out = new java.io.FileOutputStream(dst);
        try {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        } finally {
            try { in.close(); } catch (Throwable ignored) {}
            try { out.close(); } catch (Throwable ignored) {}
        }
    }

    @Override protected void onDestroy() {
        try { PrepJob.clearListener(prepListener); } catch (Throwable ignored) {}
        // خيط المصغّرات كان بيفضل عايش بعد ما الشاشة تقفل (تسريب خيط + الشاشة نفسها)
        try { thumbExec.shutdownNow(); } catch (Throwable ignored) {}
        super.onDestroy();
    }

    /** زرار رجوع النظام: يقفل الاختيار، بعدين يرجع للفولدرات، بعدين يقفل التطبيق. */
    @Override public void onBackPressed() {
        try {
            if (pickOverlay != null) { closePicker(); Diag.log("nav", "back: closed picker"); return; }
            if (!listMode) { listMode = true; folder = ""; refresh(); Diag.log("nav", "back: folders list"); return; }
        } catch (Throwable ignored) {}
        Diag.log("nav", "back: finish dec folders");
        finish();
    }

    private void toast(final String s) {
        Runnable r = new Runnable() {
            @Override public void run() {
                android.widget.Toast.makeText(DecFolderActivity.this, s, android.widget.Toast.LENGTH_SHORT).show();
            }
        };
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) r.run();
        else runOnUiThread(r);
    }
}
