package com.mahmoud.fastscanner;

import android.app.Activity;
import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.FrameLayout;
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
 * الشاشات التلاتة بهوية الموكاب المعتمد (كريمي #F7F5F0 + كهرماني + IBM Plex Sans Arabic):
 * الرئيسية / المستندات / الإعدادات، وتبويبات تحت ثابتة.
 */
final class Screens {

    private Screens() {}

    // ---------------- الرئيسية (مبسّطة: 3 مداخل) ----------------
    static void home(final MainActivity a) {
        a.openDocId = null;
        a.openSessionId = null;
        a.showSettings = false;
        a.showTools = false;
        FrameLayout frame = new FrameLayout(a);
        frame.setBackgroundColor(Ui.BG);

        LinearLayout col = Ui.column(a);
        col.setPadding(Ui.dp(a, 16), Ui.dp(a, 16), Ui.dp(a, 16), Ui.dp(a, 96));

        col.addView(Brand.headerWithLine(a));
        LinearLayout head = Ui.row(a);
        Ui.margins(head, a, 0, 14, 0, 0);
        LinearLayout titles = Ui.column(a);
        titles.addView(Ui.title(a, "Scan.tec", 26));
        titles.addView(Ui.muted(a, "ماسحك الشخصي — الملفات على جهازك", 11));
        head.addView(titles, Ui.weight(1f));
        ImageView gear = Icons.button(a, Icons.GEAR, Ui.TEXT, new View.OnClickListener() {
            @Override public void onClick(View v) { a.themeSheet(); }   // ترس الرئيسية = اختيار الثيم
        });
        head.addView(gear);
        col.addView(head);

        // 1) المدخل الأساسي: فولدر قرارات
        col.addView(homeCard(a, "فولدر قرارات", "صوّر الفواتير ورا بعض — كل لقطة ملف", "📁", true,
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        try { a.startActivity(new android.content.Intent(a, DecFolderActivity.class)); }
                        catch (Throwable t) { a.toast("تعذر فتح الفولدر"); }
                    }
                }));

        // 2) المجالس المتخصصة
        col.addView(homeCard(a, "المجالس المتخصصة", "smc.smcegy.com", "🌐", false,
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        try { a.startActivity(new android.content.Intent(a, SmcActivity.class)); }
                        catch (Throwable t) { a.toast("تعذر فتح المجالس"); }
                    }
                }));

        // استيراد PDF اتشال من الرئيسية بقرار محمود — موجود في «أدوات تانية»

        // سطر «فتح الجلسة» اتشال من الرئيسية بقرار محمود (بقايا نظام الجلسات القديم)

        // أدوات تانية — سطر واضح دايمًا (حتى لو مفيش جلسة)
        col.addView(homeCard(a, "أدوات تانية", "", "⋯", false,
                new View.OnClickListener() {
                    @Override public void onClick(View v) { a.showTools(); }
                }));

        LinearLayout footHome = Brand.footer(a);
        Ui.margins(footHome, a, 0, 18, 0, 0);
        col.addView(footHome);

        frame.addView(Ui.scroll(a, col));
        frame.addView(tabBar(a, 0), bottomParams(a));
        // الزرار العائم اتشال من الرئيسية والملفات بقرار محمود — المجالس من كارت «المجالس المتخصصة»
        a.setContentView(frame);
    }

    /** كارت مدخل في الرئيسية: كبير (primary) أو سطر عادي. */
    private static LinearLayout homeCard(MainActivity a, String title, String sub, String glyph,
                                         boolean primary, View.OnClickListener click) {
        LinearLayout card = Ui.row(a);
        GradientDrawable bg = Ui.bg(Ui.CARD, 18, a);
        bg.setStroke(Ui.dp(a, 1), 0x140A1424);
        card.setBackground(bg);
        try { card.setElevation(Ui.dp(a, primary ? 3 : 1)); } catch (Throwable ignored) {}
        card.setPadding(Ui.dp(a, primary ? 16 : 14), Ui.dp(a, primary ? 16 : 12),
                Ui.dp(a, primary ? 16 : 14), Ui.dp(a, primary ? 16 : 12));
        Ui.margins(card, a, 0, primary ? 14 : 10, 0, 0);
        card.setGravity(Gravity.CENTER_VERTICAL);

        TextView icon = Ui.text(a, glyph, primary ? 22 : 17, primary ? Ui.ON_ACCENT : Ui.TEXT, true);
        icon.setGravity(Gravity.CENTER);
        icon.setBackground(Ui.bg(primary ? Ui.AMBER_ACCENT : Ui.BG, primary ? 16 : 12, a));
        int box = primary ? 52 : 38;
        icon.setLayoutParams(Ui.lp(Ui.dp(a, box), Ui.dp(a, box)));
        card.addView(icon);

        LinearLayout txt = Ui.column(a);
        txt.addView(Ui.text(a, title, primary ? 19 : 14.5f, Ui.TEXT, true));
        if (sub != null && sub.length() > 0) txt.addView(Ui.muted(a, sub, primary ? 11.5f : 11));
        Ui.margins(txt, a, 12, 0, 0, 0);
        card.addView(txt, Ui.weight(1f));

        TextView chev = Ui.text(a, "‹", 16, 0xFF9AA9BE, false);
        card.addView(chev);

        card.setOnClickListener(click);
        return card;
    }

    // ---------------- المستندات ----------------
    static void docs(final MainActivity a) {
        a.openDocId = null;
        a.openSessionId = null;
        a.showSettings = false;
        a.showTools = false;
        FrameLayout frame = new FrameLayout(a);
        frame.setBackgroundColor(Ui.BG);

        final LinearLayout col = Ui.column(a);
        col.setPadding(Ui.dp(a, 16), Ui.dp(a, 14), Ui.dp(a, 16), Ui.dp(a, 96));

        col.addView(Brand.headerWithLine(a));
        LinearLayout head = Ui.row(a);
        Ui.margins(head, a, 0, 14, 0, 0);
        LinearLayout titles = Ui.column(a);
        titles.addView(Ui.title(a, "المستندات", 26));
        titles.addView(Ui.muted(a, "خزنة على جهازك — بدون حساب ولا رفع", 11));
        head.addView(titles, Ui.weight(1f));
        TextView plus = Ui.iconBtn(a, "+", Ui.AMBER);
        plus.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                a.openScanner(Store.createDoc(a, a.autoName(), a.targetFolder()).id, null);
            }
        });
        head.addView(plus);
        col.addView(head);

        final EditText search = new EditText(a);
        search.setHint("ابحث بالاسم أو بالنص جوّه المستند…");
        search.setTextColor(Ui.TEXT);
        search.setHintTextColor(Ui.MUTED);
        search.setTypeface(Ui.regular(a));
        search.setTextSize(13f);
        search.setSingleLine(true);
        search.setBackground(Ui.cardBg(a));
        search.setPadding(Ui.dp(a, 16), Ui.dp(a, 11), Ui.dp(a, 16), Ui.dp(a, 11));
        Ui.margins(search, a, 0, 14, 0, 12);
        col.addView(search);

        final LinearLayout listBox = Ui.column(a);
        final LinearLayout chipBox = Ui.row(a);   // مفيش شرائح فولدرات في الشاشة (قرار محمود) — بتتبني ومش بتتعرض
        a.activeFolder = "";                       // الشاشة بتعرض كل الملفات
        col.addView(listBox);
        rebuildDocs(a, chipBox, listBox, a.activeFolder);
        search.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int st, int c, int af) {}
            @Override public void onTextChanged(CharSequence s, int st, int b, int c) {
                a.searchQuery = s.toString().trim();
                rebuildDocs(a, chipBox, listBox, a.activeFolder);
            }
            @Override public void afterTextChanged(android.text.Editable e) {}
        });

        LinearLayout footDocs = Brand.footer(a);
        Ui.margins(footDocs, a, 0, 18, 0, 0);
        col.addView(footDocs);

        frame.addView(Ui.scroll(a, col));
        frame.addView(tabBar(a, -1), bottomParams(a));   // شاشة «مستنداتي» مش تاب — مفيش تمييز
        // الزرار العائم اتشال من الرئيسية والملفات بقرار محمود — المجالس من كارت «المجالس المتخصصة»
        a.setContentView(frame);
    }

    private static void rebuildDocs(final MainActivity a, LinearLayout chipBox, LinearLayout listBox,
                                    final String activeFolder) {
        chipBox.removeAllViews();
        ArrayList<String> names = new ArrayList<String>();
        names.add("");
        names.addAll(Store.allFolders(a));
        for (int i = 0; i < names.size(); i++) {
            final String f = names.get(i);
            final boolean sel = f.equals(activeFolder);
            String label = f.isEmpty() ? "الكل" : f;
            TextView chip = Ui.text(a, label, 12, sel ? Ui.AMBER : Ui.MUTED, true);
            GradientDrawable bg = Ui.bg(sel ? Ui.withAlpha(Ui.AMBER, 0.13f) : Ui.CARD, 14, a);
            bg.setStroke(Ui.dp(a, 1), sel ? Ui.withAlpha(Ui.AMBER, 0.4f) : Ui.FIELD_STROKE);
            chip.setBackground(bg);
            chip.setPadding(Ui.dp(a, 14), Ui.dp(a, 8), Ui.dp(a, 14), Ui.dp(a, 8));
            Ui.margins(chip, a, 0, 0, 8, 0);
            chip.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    a.activeFolder = f;
                    docs(a);
                }
            });
            chipBox.addView(chip);
        }
        TextView newF = Ui.text(a, "+ مجلد جديد", 12, Ui.AMBER, true);
        GradientDrawable nb = Ui.bg(0, 14, a);
        nb.setStroke(Ui.dp(a, 1), Ui.withAlpha(Ui.AMBER, 0.45f));
        newF.setBackground(nb);
        newF.setPadding(Ui.dp(a, 14), Ui.dp(a, 8), Ui.dp(a, 14), Ui.dp(a, 8));
        newF.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { a.newFolderDialog(); }
        });
        chipBox.addView(newF);

        listBox.removeAllViews();
        String q = a.searchQuery == null ? "" : a.searchQuery.toLowerCase(Locale.ROOT);
        int count = 0;
        long bytes = 0;
        int hidden = 0;
        for (Store.Doc d : Store.listDocs(a)) {
            String folder = d.folder == null ? "" : d.folder;
            // شاشة المستندات = مستندات الأدوات بس؛ ملفات فولدرات القرارات مكانها الفولدر
            if (!folder.isEmpty() && Store.prefs(a).contains("folderKind_" + folder)) { hidden++; continue; }
            if (!activeFolder.isEmpty() && !activeFolder.equals(folder)) continue;
            if (!q.isEmpty() && !d.name.toLowerCase(Locale.ROOT).contains(q)) {
                String text = Store.loadText(a, d.id);
                if (text == null || !text.toLowerCase(Locale.ROOT).contains(q)) continue;
            }
            listBox.addView(docRow(a, d));
            count++;
            for (String p : d.pages) {
                File f = Store.procFile(a, d.id, p);
                if (f.exists()) bytes += f.length();
            }
        }
        Diag.log("docs", "docs screen shown=" + count + " hidden(folders)=" + hidden);
        if (count == 0) {
            listBox.addView(Ui.muted(a, "مفيش مستندات هنا.", 13));
        } else {
            TextView foot = Ui.muted(a, count + " مستند · " + human(bytes), 11);
            foot.setGravity(Gravity.CENTER);
            foot.setPadding(0, Ui.dp(a, 10), 0, 0);
            listBox.addView(foot);
        }
    }

    // ---------------- مكوّنات ----------------
    private static LinearLayout folderStrip(final MainActivity a) {
        android.widget.HorizontalScrollView h = new android.widget.HorizontalScrollView(a);
        h.setHorizontalScrollBarEnabled(false);
        LinearLayout row = Ui.row(a);
        // كارت «+ جديد»
        LinearLayout add = Ui.column(a);
        add.setBackground(Ui.cardBg(a));
        add.setPadding(Ui.dp(a, 14), Ui.dp(a, 12), Ui.dp(a, 14), Ui.dp(a, 12));
        add.setGravity(Gravity.CENTER);
        TextView plus = Ui.text(a, "+", 20, Ui.MUTED, true);
        plus.setGravity(Gravity.CENTER);
        add.addView(plus);
        add.addView(Ui.text(a, "جديد", 12, Ui.TEXT, true));
        add.addView(Ui.text(a, "مجلد", 10, Ui.MUTED, false));
        Ui.margins(add, a, 0, 0, 10, 0);
        add.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { a.newFolderDialog(); }
        });
        row.addView(add);

        List<String> folders = Store.allFolders(a);
        for (final String f : folders) {
            LinearLayout card = Ui.column(a);
            card.setBackground(Ui.cardBg(a));
            card.setPadding(Ui.dp(a, 14), Ui.dp(a, 12), Ui.dp(a, 14), Ui.dp(a, 12));
            card.setGravity(Gravity.CENTER);
            TextView icon = Ui.text(a, "▣", 18, Ui.AMBER, true);
            icon.setBackground(Ui.bg(Ui.withAlpha(Ui.AMBER, 0.13f), 12, a));
            icon.setGravity(Gravity.CENTER);
            icon.setLayoutParams(Ui.lp(Ui.dp(a, 40), Ui.dp(a, 40)));
            card.addView(icon);
            card.addView(Ui.text(a, f, 12, Ui.TEXT, true));
            card.addView(Ui.text(a, Store.countInFolder(a, f) + " ملفات", 10, Ui.MUTED, false));
            Ui.margins(card, a, 0, 0, 10, 0);
            card.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    a.activeFolder = f;
                    docs(a);
                }
            });
            card.setOnLongClickListener(new View.OnLongClickListener() {
                @Override public boolean onLongClick(View v) {
                    a.folderMenu(f);
                    return true;
                }
            });
            row.addView(card);
        }
        h.addView(row);
        return wrap(h, a);
    }

    private static LinearLayout wrap(View v, Activity a) {
        LinearLayout l = Ui.column(a);
        l.addView(v);
        return l;
    }

    private static LinearLayout importCard(Activity a, String label, String glyph, View.OnClickListener l) {
        LinearLayout card = Ui.row(a);
        card.setBackground(Ui.cardBg(a));
        card.setPadding(Ui.dp(a, 16), Ui.dp(a, 16), Ui.dp(a, 16), Ui.dp(a, 16));
        card.addView(Ui.text(a, label, 14, Ui.TEXT, true), Ui.weight(1f));
        TextView icon = Ui.text(a, glyph, 18, Ui.AMBER, true);
        icon.setBackground(Ui.bg(Ui.withAlpha(Ui.AMBER, 0.13f), 12, a));
        icon.setGravity(Gravity.CENTER);
        icon.setLayoutParams(Ui.lp(Ui.dp(a, 38), Ui.dp(a, 38)));
        card.addView(icon);
        card.setOnClickListener(l);
        return card;
    }

    private static LinearLayout docRow(final MainActivity a, final Store.Doc d) {
        LinearLayout row = Ui.row(a);
        row.setBackground(Ui.cardBg(a));
        row.setPadding(Ui.dp(a, 14), Ui.dp(a, 10), Ui.dp(a, 10), Ui.dp(a, 10));
        row.setGravity(Gravity.CENTER_VERTICAL);
        Ui.margins(row, a, 0, 0, 0, 6);

        // اسم الملف في سطر واحد مضغوط
        TextView name = Ui.text(a, d.name, 13.5f, Ui.TEXT, true);
        name.setSingleLine(true);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        row.addView(name, Ui.weight(1f));

        // عدد الصفحات · التاريخ
        TextView meta = Ui.text(a, d.pages.size() + " ص · " + date(d.modified), 10.5f, Ui.MUTED, false);
        meta.setSingleLine(true);
        meta.setPadding(Ui.dp(a, 6), 0, Ui.dp(a, 6), 0);
        row.addView(meta);

        TextView chip = Ui.text(a, "PDF", 9f, Ui.AMBER, true);
        chip.setBackground(Ui.bg(Ui.withAlpha(Ui.AMBER, 0.13f), 9, a));
        chip.setPadding(Ui.dp(a, 7), Ui.dp(a, 2), Ui.dp(a, 7), Ui.dp(a, 2));
        row.addView(chip);

        ImageView more = Icons.button(a, Icons.DOTS, Ui.MUTED, new View.OnClickListener() {
            @Override public void onClick(View v) { a.docMenuPublic(v, d); }
        });
        row.addView(more);

        row.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { a.showDoc(d.id); }
        });
        return row;
    }

    private static GradientDrawable scanCard(Activity a) {
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0xFFDDA84E, 0xFFC98A2E, 0xFFB0741F});
        g.setCornerRadius(Ui.dp(a, 20));
        return g;
    }

    private static FrameLayout.LayoutParams bottomParams(Activity a) {
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.gravity = Gravity.BOTTOM;
        return p;
    }

    static LinearLayout tabBar(final MainActivity a, int active) {
        LinearLayout bar = Ui.row(a);
        bar.setBackgroundColor(Ui.CARD);
        bar.setPadding(Ui.dp(a, 8), Ui.dp(a, 8), Ui.dp(a, 8), Ui.dp(a, 10));
        String[] labels = {"الرئيسية", "الإعدادات"};
        int[] tabIcons = {Icons.HOME, Icons.GEAR};
        for (int i = 0; i < 2; i++) {
            final int idx = i;
            LinearLayout tab = Ui.column(a);
            tab.setGravity(Gravity.CENTER);
            ImageView g = new ImageView(a);
            g.setImageDrawable(Icons.of(tabIcons[i], i == active ? Ui.AMBER : Ui.MUTED));
            g.setScaleType(ImageView.ScaleType.FIT_CENTER);
            g.setLayoutParams(Ui.lp(Ui.dp(a, 22), Ui.dp(a, 22)));
            tab.addView(g);
            TextView t = Ui.text(a, labels[i], 10.5f, i == active ? Ui.AMBER : Ui.MUTED, i == active);
            t.setGravity(Gravity.CENTER);
            tab.addView(t);
            tab.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (idx == 0) home(a);
                    else a.showSettings();
                }
            });
            bar.addView(tab, Ui.weight(1f));
        }
        return bar;
    }

    private static String date(long ts) {
        try {
            return new SimpleDateFormat("d MMM", Locale.forLanguageTag("ar")).format(new Date(ts));
        } catch (Throwable t) {
            return "";
        }
    }

    private static String human(long bytes) {
        if (bytes < 1024) return bytes + " ب";
        if (bytes < 1024 * 1024) return Math.round(bytes / 1024.0) + " ك.ب";
        return String.format(Locale.US, "%.1f م.ب", bytes / (1024.0 * 1024.0));
    }
}
