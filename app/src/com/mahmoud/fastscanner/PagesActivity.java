package com.mahmoud.fastscanner;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * «صفحات الملف»: كل صفحة في الملف لوحدها، ومعاها «إعادة» (تصوير يدوي يستبدل الصفحة دي بس)
 * و«حذف». شغالة لكل أنواع الفولدرات — أي ملف في أي فولدر.
 * القاعدة: الملف ما ينزلش تحت صفحتين (لو عايز يشيله كله فيه «حذف» في كارت الملف).
 */
public class PagesActivity extends Activity {
    private int themeSeen;

    static final String EXTRA_DOC = "docId";
    static final String EXTRA_FOLDER = "folder";
    private static final int MIN_PAGES = 2;

    private String docId = "";
    private String folder = "";
    private LinearLayout pagesBox;
    private TextView subView;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        try { Ui.applyTheme(this); } catch (Throwable ignored) {}
        Ui.lockLtr(this);
        themeSeen = Ui.themeStamp;
        docId = getIntent().getStringExtra(EXTRA_DOC);
        if (docId == null) docId = "";
        folder = getIntent().getStringExtra(EXTRA_FOLDER);
        if (folder == null) folder = "";
        buildUi();
    }

    @Override protected void onResume() {
        super.onResume();
        // الثيم اتغيّر واحنا في الخلفية؟ نعيد بناء الشاشة عشان الألوان تبقى صح
        if (themeSeen != 0 && themeSeen != Ui.themeStamp) { themeSeen = Ui.themeStamp; recreate(); return; }
        render();
    }

    private void buildUi() {
        LinearLayout root = Ui.column(this);
        root.setBackgroundColor(Ui.PAGE_BG);

        LinearLayout top = Ui.row(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(Ui.dp(this, 10), Ui.dp(this, 10), Ui.dp(this, 14), Ui.dp(this, 6));
        ImageView back = Icons.button(this, Icons.BACK, Ui.TEXT, new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });
        top.addView(back);
        LinearLayout titles = Ui.column(this);
        Ui.margins(titles, this, 10, 0, 0, 0);
        titles.addView(Ui.text(this, "صفحات الملف", 18, Ui.TEXT, true));
        subView = Ui.muted(this, "", 11.5f);
        titles.addView(subView);
        top.addView(titles, Ui.weight(1f));
        root.addView(top);

        pagesBox = Ui.column(this);
        pagesBox.setPadding(Ui.dp(this, 10), Ui.dp(this, 4), Ui.dp(this, 10), Ui.dp(this, 14));
        // Ui.weight() بيعمل عرض = 0 (لصفوف أفقية) — في عمود رأسي لازم العرض MATCH_PARENT
        root.addView(Ui.scroll(this, pagesBox),
                new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(root);
    }

    private void render() {
        try {
            Store.Doc doc = Store.load(this, docId);
            pagesBox.removeAllViews();
            if (doc == null) {
                pagesBox.addView(Ui.muted(this, "الملف مش موجود", 12));
                return;
            }
            String name = doc.name == null ? doc.id : doc.name;
            String num = doc.num == null ? "" : doc.num;
            subView.setText(name + (num.isEmpty() ? "" : " · " + num) + " · " + doc.pages.size() + " صفحة");
            List<String> pages = new ArrayList<String>(doc.pages);
            for (int i = 0; i < pages.size(); i++) {
                pagesBox.addView(pageCard(doc, pages.get(i), i + 1, pages.size()));
                if (i < pages.size() - 1) {
                    View d = Ui.divider(this);
                    Ui.margins(d, this, 0, 6, 0, 6);
                    pagesBox.addView(d);
                }
            }
            Diag.log("pages", "render doc=" + doc.id + " pages=" + pages.size()
                    + " cards=" + pages.size());
            if (pages.size() <= MIN_PAGES) {
                LinearLayout note = Ui.column(this);
                GradientDrawable g = Ui.bg(Ui.PAGE_TINT, 12, this);
                note.setBackground(g);
                note.setPadding(Ui.dp(this, 12), Ui.dp(this, 9), Ui.dp(this, 12), Ui.dp(this, 9));
                note.addView(Ui.text(this, "الملف لازم يبقى صفحتين على الأقل", 11.5f, Ui.TEXT, true));
                note.addView(Ui.muted(this, "لو عايز تشيل الملف كله استخدم «حذف» في كارت الملف", 10.5f));
                Ui.margins(note, this, 0, 10, 0, 0);
                pagesBox.addView(note);
            }
        } catch (Throwable t) {
            Diag.log("pages", "render fail " + t);
            Crash.log(this, "pages-render", t);
        }
    }

    private View pageCard(final Store.Doc doc, final String page, final int idx, final int total) {
        LinearLayout card = DecUi.card(this);
        Ui.margins(card, this, 0, 0, 0, 0);

        LinearLayout row = Ui.row(this);
        row.setGravity(Gravity.TOP);

        final ImageView thumb = new ImageView(this);
        thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
        GradientDrawable tbg = Ui.bg(Ui.PAGE_BAR, 10, this);
        tbg.setStroke(Ui.dp(this, 1), Ui.CARD_STROKE);
        thumb.setBackground(tbg);
        row.addView(thumb, new LinearLayout.LayoutParams(Ui.dp(this, 96), Ui.dp(this, 128)));

        LinearLayout col = Ui.column(this);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        clp.setMargins(Ui.dp(this, 10), 0, 0, 0);
        row.addView(col, clp);

        col.addView(Ui.text(this, "صفحة " + idx + " من " + total, 13, Ui.TEXT, true));

        String why = "";
        try { why = Store.pageQaNote(this, doc.id, page); } catch (Throwable ignored) {}
        TextView st = why.isEmpty() ? Ui.muted(this, "واضحة", 10.5f) : Ui.text(this, why, 10.5f, DecUi.REVIEW, false);
        Ui.margins(st, this, 0, 3, 0, 0);
        col.addView(st);

        LinearLayout btns = Ui.row(this);
        btns.setGravity(Gravity.CENTER_VERTICAL);
        Ui.margins(btns, this, 0, 8, 0, 0);

        TextView redo = Ui.text(this, "إعادة", 11.5f, Ui.TEXT, true);
        redo.setGravity(Gravity.CENTER);
        GradientDrawable rbg = Ui.bg(Ui.PAGE_CARD, 10, this);
        rbg.setStroke(Ui.dp(this, 1), Ui.CARD_STROKE);
        redo.setBackground(rbg);
        redo.setPadding(Ui.dp(this, 12), Ui.dp(this, 6), Ui.dp(this, 12), Ui.dp(this, 6));
        redo.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { reshoot(page, idx); }
        });
        btns.addView(redo);

        boolean canDelete = total > MIN_PAGES;
        TextView del = Ui.text(this, "حذف", 11.5f, canDelete ? Ui.RED : Ui.MUTED, true);
        del.setGravity(Gravity.CENTER);
        GradientDrawable dbg = Ui.bg(Ui.PAGE_CARD, 10, this);
        dbg.setStroke(Ui.dp(this, 1), canDelete ? Ui.RED : Ui.CARD_STROKE);
        del.setBackground(dbg);
        del.setPadding(Ui.dp(this, 12), Ui.dp(this, 6), Ui.dp(this, 12), Ui.dp(this, 6));
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dlp.setMargins(Ui.dp(this, 8), 0, 0, 0);
        if (canDelete) {
            del.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { confirmDelete(doc, page, idx); }
            });
        } else {
            del.setAlpha(0.45f);
        }
        btns.addView(del, dlp);
        col.addView(btns);

        card.addView(row);
        loadThumb(thumb, page);
        return card;
    }

    private void loadThumb(final ImageView iv, final String page) {
        final String id = docId;
        new Thread(new Runnable() {
            @Override public void run() {
                Bitmap bm = null;
                try {
                    File f = Store.procFile(PagesActivity.this, id, page);
                    if (f.exists()) bm = Img.loadScaled(f, 320);
                } catch (Throwable t) {
                    Diag.log("pages", "thumb fail " + t);
                }
                final Bitmap b = bm;
                if (b == null) return;
                runOnUiThread(new Runnable() {
                    @Override public void run() { iv.setImageBitmap(b); }
                });
            }
        }).start();
    }

    /** تصوير يدوي يستبدل الصفحة دي بس (نفس الملف، نفس عدد الصفحات). */
    private void reshoot(String page, int idx) {
        try {
            Intent i = new Intent(this, ScannerActivity.class);
            i.putExtra("docId", docId);
            i.putExtra("replacePage", page);
            i.putExtra("manualOnly", true);
            startActivity(i);
            Diag.log("pages", "reshoot page=" + page + " idx=" + idx + " doc=" + docId);
        } catch (Throwable t) {
            toast("تعذر فتح الكاميرا: " + t);
        }
    }

    private void confirmDelete(final Store.Doc doc, final String page, final int idx) {
        Ui.dialog(this)
                .setTitle("تحذف صفحة " + idx + "؟")
                .setMessage("الصفحة هتتشال من الملف نهائيًا.")
                .setPositiveButton("احذف", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int w) { deletePage(doc, page); }
                })
                .setNegativeButton("إلغاء", null)
                .show();
    }

    private void deletePage(Store.Doc doc, String page) {
        try {
            Store.Doc fresh = Store.load(this, docId);
            if (fresh == null) return;
            if (fresh.pages.size() <= MIN_PAGES) {
                toast("الملف لازم يبقى صفحتين على الأقل");
                return;
            }
            fresh.pages.remove(page);
            Store.save(this, fresh);
            try { Store.deletePageFiles(this, docId, page); } catch (Throwable ignored) {}
            try { Thumbs.invalidate(this, docId); } catch (Throwable ignored) {}
            Diag.log("pages", "deleted page=" + page + " left=" + fresh.pages.size() + " doc=" + docId);
            render();
        } catch (Throwable t) {
            toast("تعذر الحذف: " + t);
        }
    }

    private void toast(String s) {
        android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_SHORT).show();
    }
}
