package com.mahmoud.fastscanner;

import android.app.Activity;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

/** هوية شاشات القرارات: خلفية فاتحة، كروت بحد رقيق وظل خفيف، عنوان كبير وسطر شرح واحد. */
final class DecUi {

    static final int DONE = 0xFF0FA97C;     // أخضر
    static final int REVIEW = 0xFFE8A33D;   // كهرماني
    static final int FAIL = 0xFFE03131;     // أحمر

    private DecUi() {}

    /** كارت: أبيض + حد رقيق + ظل خفيف. */
    static LinearLayout card(Activity a) {
        LinearLayout c = Ui.column(a);
        GradientDrawable g = Ui.bg(Ui.CARD, 18, a);
        g.setStroke(Ui.dp(a, 1), Ui.CARD_STROKE);
        c.setBackground(g);
        try { c.setElevation(Ui.dp(a, 2)); } catch (Throwable ignored) {}
        c.setPadding(Ui.dp(a, 14), Ui.dp(a, 12), Ui.dp(a, 14), Ui.dp(a, 12));
        return c;
    }

    /** عنوان كبير + سطر شرح واحد صغير. */
    static LinearLayout header(Activity a, String title, String subtitle) {
        LinearLayout box = Ui.column(a);
        box.setPadding(Ui.dp(a, 18), Ui.dp(a, 16), Ui.dp(a, 18), Ui.dp(a, 8));
        TextView t = Ui.text(a, title, 22, Ui.TEXT, true);
        box.addView(t);
        if (subtitle != null && subtitle.length() > 0) {
            TextView s = Ui.muted(a, subtitle, 12);
            s.setPadding(0, Ui.dp(a, 4), 0, 0);
            box.addView(s);
        }
        return box;
    }

    static int colorFor(String state) {
        if (state == null) return REVIEW;
        if (state.contains("فشل") || state.contains("مش واضح")) return FAIL;
        if (state.contains("مستخدم")) return 0xFF8A2B2B;   // رقم محجوز بملف تاني — أحمر
        if (state.contains("محتاج") || state.contains("مرشحين") || state.contains("لسه")) return REVIEW;
        return DONE;
    }

    static String labelFor(String state) {
        if (state == null) return "—";
        if (state.contains("فشل") || state.contains("مش واضح")) return "فشل";
        if (state.contains("مستخدم")) return "رقم مستخدم";
        if (state.contains("محتاج") || state.contains("مرشحين") || state.contains("لسه")) return "محتاج مراجعة";
        return "تم";
    }

    /** شارة حالة: نقطة + نص بلون واحد. */
    static TextView pill(Activity a, String state) {
        int c = colorFor(state);
        TextView t = Ui.text(a, "● " + labelFor(state), 11, c, true);
        GradientDrawable g = Ui.bg(Ui.withAlpha(c, 0.10f), 10, a);
        t.setBackground(g);
        t.setPadding(Ui.dp(a, 8), Ui.dp(a, 3), Ui.dp(a, 8), Ui.dp(a, 3));
        return t;
    }

    /** عنوان قسم صغير فوق القائمة. */
    static TextView sectionLabel(Activity a, String label) {
        TextView t = Ui.muted(a, label, 11);
        t.setPadding(Ui.dp(a, 4), Ui.dp(a, 2), Ui.dp(a, 4), Ui.dp(a, 6));
        return t;
    }

    /** صف ملف: سطر أول (الاسم + الحالة) وسطر تاني صغير (رقم القرار + زر امسح). */
    static LinearLayout tableRow(Activity a, int serial, String name, String number, String state,
                                 View.OnClickListener onScan) {
        return tableRow(a, serial, name, number, state, onScan, null, null);
    }

    /** نسخة بمصغّرة أول صفحة قبل الاسم — الضغط على المصغّرة بيفتح الملف. */
    static LinearLayout tableRow(Activity a, int serial, String name, String number, String state,
                                 View.OnClickListener onScan, View thumb,
                                 View.OnClickListener onThumb) {
        return tableRow(a, serial, name, number, state, onScan, thumb, onThumb, null);
    }

    /** نسخة بأزرار الكارت (فتح/حفظ/حذف) جوه العمود اليمين — المصغّرة تاخد مساحة أكبر على الشمال. */
    static LinearLayout tableRow(Activity a, int serial, String name, String number, String state,
                                 View.OnClickListener onScan, View thumb,
                                 View.OnClickListener onThumb, View actions) {
        LinearLayout box = Ui.column(a);
        box.setPadding(Ui.dp(a, 4), Ui.dp(a, 8), Ui.dp(a, 4), Ui.dp(a, 8));

        LinearLayout line1 = Ui.row(a);
        line1.setGravity(Gravity.CENTER_VERTICAL);
        String shown = name == null ? "" : name.trim();
        String serialStr = String.format(java.util.Locale.US, "%03d", serial);
        // الاسم ممكن يكون «001» بس (مفيش رقم قرار) — ما نكررش الرقم مرتين
        if (shown.isEmpty() || shown.equals(serialStr) || shown.equals(String.valueOf(serial))) {
            shown = serialStr;
        } else if (!shown.startsWith(serialStr)) {
            shown = serialStr + " · " + shown;
        }
        TextView nm = Ui.text(a, shown, 12.5f, Ui.TEXT, true);
        nm.setMaxLines(1);
        nm.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        line1.addView(nm, Ui.weight(1f));
        line1.addView(pill(a, state));
        box.addView(line1);

        LinearLayout line2 = Ui.row(a);
        line2.setGravity(Gravity.CENTER_VERTICAL);
        boolean has = number != null && number.length() > 0;
        boolean blocked = state != null && state.contains("مستخدم");
        TextView num = Ui.text(a, blocked ? "رقم القرار مستخدم في ملف تاني — شوف السطر اللي تحته"
                        : (has ? "رقم القرار: " + number : "مفيش رقم قرار — محتاج مراجعة"),
                11, blocked ? 0xFF8A2B2B : (has ? Ui.MUTED : REVIEW), false);
        num.setMaxLines(1);
        line2.addView(num, Ui.weight(1f));
        if (onScan != null) {
            TextView b = Ui.text(a, "امسح", 10.5f, Ui.ON_ACCENT, true);
            GradientDrawable g = Ui.bg(Ui.AMBER_ACCENT, 9, a);
            b.setBackground(g);
            b.setPadding(Ui.dp(a, 9), Ui.dp(a, 4), Ui.dp(a, 9), Ui.dp(a, 4));
            b.setOnClickListener(onScan);
            line2.addView(b);
        }
        Ui.margins(line2, a, 0, 3, 0, 0);
        box.addView(line2);
        if (actions != null) {
            // العرض كامل للعمود عشان أزرار الكارت تتقسم بالتساوي (مفيش عرض ثابت)
            LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            ap.setMargins(0, Ui.dp(a, 5), 0, 0);
            box.addView(actions, ap);
        }
        if (thumb == null) return box;
        LinearLayout wrap = Ui.row(a);
        wrap.setGravity(Gravity.TOP);
        if (onThumb != null) thumb.setOnClickListener(onThumb);
        wrap.addView(thumb);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        bp.setMargins(Ui.dp(a, 8), 0, 0, 0);
        wrap.addView(box, bp);
        fillHeight(wrap, thumb, box, a);
        return wrap;
    }

    /** المصغّرة تاخد طول الكارت بالكامل (مفيش فراغ تحتها) — العرض بنسبة 68:88 عشان الصورة ما تتلخبطش. */
    private static void fillHeight(final LinearLayout wrap, final View thumb, final View box, final Activity a) {
        final int minW = Ui.dp(a, 68);
        wrap.getViewTreeObserver().addOnGlobalLayoutListener(
                new android.view.ViewTreeObserver.OnGlobalLayoutListener() {
            @Override public void onGlobalLayout() {
                int h = box.getHeight();
                if (h <= 0) return;
                ViewGroup.LayoutParams lp = thumb.getLayoutParams();
                int wantW = Math.max(minW, Math.round(h * 68f / 88f));
                if (lp.height != h || lp.width != wantW) {
                    lp.height = h;
                    lp.width = wantW;
                    thumb.setLayoutParams(lp);
                    return; // هيتنادى تاني بعد ما الـlayout الجديد يخلص
                }
                android.view.ViewTreeObserver vto = wrap.getViewTreeObserver();
                if (vto.isAlive()) vto.removeOnGlobalLayoutListener(this);
            }
        });
    }

    private static TextView cell(Activity a, String s, int width, boolean head) {
        TextView t = Ui.text(a, s, head ? 11 : 12, head ? Ui.MUTED : Ui.TEXT, head);
        t.setMaxLines(1);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        return t;
    }

    private static LinearLayout.LayoutParams col(int wDp) {
        return new LinearLayout.LayoutParams(
                wDp > 0 ? Ui.dp2(wDp) : ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    /** كارت الملخص: رقمين كبيرين + قائمة قصيرة + زرارين. */
    static LinearLayout summary(Activity a, int done, int review,
                                View.OnClickListener onCsv, View.OnClickListener onSaveAll) {
        LinearLayout c = card(a);
        LinearLayout nums = Ui.row(a);
        nums.addView(bigNumber(a, done, "جاهز (الفولدر ده)", DONE), Ui.weight(1f));
        nums.addView(bigNumber(a, review, "محتاج مراجعة", REVIEW), Ui.weight(1f));
        c.addView(nums);

        LinearLayout btns = Ui.row(a);
        if (onSaveAll != null) {
            TextView save = Ui.text(a, "احفظ الكل", 13, Ui.ON_ACCENT, true);
            save.setGravity(Gravity.CENTER);
            GradientDrawable g = Ui.bg(Ui.AMBER_ACCENT, 12, a);
            save.setBackground(g);
            save.setPadding(0, Ui.dp(a, 11), 0, Ui.dp(a, 11));
            save.setOnClickListener(onSaveAll);
            btns.addView(save, Ui.weight(1f));
        }
        if (onCsv != null) {
            TextView csv = Ui.text(a, "تصدير CSV", 13, Ui.TEXT, true);
            csv.setGravity(Gravity.CENTER);
            GradientDrawable g = Ui.bg(Ui.CARD2, 12, a);
            g.setStroke(Ui.dp(a, 1), Ui.CARD_STROKE);
            csv.setBackground(g);
            csv.setPadding(0, Ui.dp(a, 11), 0, Ui.dp(a, 11));
            csv.setOnClickListener(onCsv);
            Ui.margins(csv, a, 8, 0, 0, 0);
            btns.addView(csv, Ui.weight(1f));
        }
        Ui.margins(btns, a, 0, 10, 0, 0);
        c.addView(btns);
        return c;
    }

    private static LinearLayout bigNumber(Activity a, int value, String label, int color) {
        LinearLayout b = Ui.column(a);
        b.setGravity(Gravity.CENTER);
        TextView v = Ui.text(a, String.valueOf(value), 28, color, true);
        v.setGravity(Gravity.CENTER);
        b.addView(v);
        TextView l = Ui.muted(a, label, 11.5f);
        l.setGravity(Gravity.CENTER);
        b.addView(l);
        return b;
    }
}
