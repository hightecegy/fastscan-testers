package com.mahmoud.fastscanner;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** أدوات واجهة مشتركة: هوية هاي-تك (أزرق/سماوي) مع ثيم فاتح وغامق وخط Cairo. */
final class Ui {

    // لوحة الألوان الحالية — تتغير عبر applyTheme
    static int BG = 0xFFF1F4FB;
    static int BG2 = 0xFFE7ECF8;
    static int CARD = 0xFFFFFFFF;
    static int CARD2 = 0xFFEDF2FB;
    static int TEXT = 0xFF0A1424;
    static int MUTED = 0xFF6C7F9D;
    static int LINE = 0x140A1424;
    static int AMBER = 0xFF3B6BFF;      // اللون الأساسي (اسم تاريخي)
    static int AMBER_DARK = 0xFF20389E;
    static int GREEN = 0xFF0FA97C;
    static int RED = 0xFFE03131;
    static int ON_BRAND = 0xFFFFFFFF;

    // ألوان الزرار الأساسي — بتتغيّر مع الثيم في applyTheme (قيم الفاتح زي ما كانت بالحرف)
    static int BRAND1 = 0xFFDDA84E;
    static int BRAND2 = 0xFFC98A2E;
    static int BRAND3 = 0xFFB0741F;
    static final int AMBER_WOOD = 0xFFE8A33D;
    /** لون الزرار الأساسي — بيتغيّر مع الثيم. */
    static int AMBER_ACCENT = 0xFFFDA92E;
    /** لون النص فوق الزرار الأساسي — لازم يتبدّل مع لون الزرار عشان يفضل مقروء. */
    static int ON_ACCENT = 0xFF3A2600;
    /** شاشة الصفحات — كانت ألوانها ثابتة، بقت من اللوحة (قيم الفاتح زي ما كانت بالحرف). */
    static int PAGE_BG = 0xFFEEF2F8;
    static int PAGE_BAR = 0xFFF3F5F9;
    static int PAGE_CARD = 0xFFFFFFFF;
    static int PAGE_TINT = 0x22F2A93B;
    /** خيارات/كروت الاختيار (نوع الفولدر، الكاميرا، قائمة الفولدرات، قائمة الاختيار). */
    static int CHOICE_BG = 0xFFFFFFFF;
    static int CHOICE_SEL_BG = 0xFFFFF7E8;
    static int CHOICE_SEL_FG = 0xFF1C2421;
    static int CHOICE_SEL_MUTED = 0xFF6B7671;
    static int CHOICE_SEL_ICON = 0xFF3B6BFF;
    /** حد كروت الاختيار — الفاتح زي ما كان بالحرف (0x140A1424)، والغامق حد باين على خلفية الثيم. */
    static int CHOICE_STROKE = 0x140A1424;
    /** حد كروت/حاويات شاشات القرارات والصفحات — الفاتح 0x140A1424 زي ما كان بالحرف. */
    static int CARD_STROKE = 0x140A1424;
    /** حد الكروت/الخانات اللي كانت بتستخدم LINE كحد — في الفاتح والأزرق = LINE نفسه (زي ما كان). */
    static int FIELD_STROKE = 0xFFE3DED2;
    /** خلفية الشاشة غامقة؟ (يحدد ثيم النوافذ/الدايلوجات) */
    static boolean darkSurface = false;

    /** Builder للدايلوج بثيم يطابق الشاشة: غامق مع الثيمات الغامقة، وزي ما هو مع الفاتح. */
    static android.app.AlertDialog.Builder dialog(Activity a) {
        try {
            if (darkSurface) {
                return new android.app.AlertDialog.Builder(new android.view.ContextThemeWrapper(
                        a, android.R.style.Theme_Material_Dialog_NoActionBar));
            }
        } catch (Throwable ignored) {}
        return new android.app.AlertDialog.Builder(a);
    }

    /** رقم إصدار اللوحة — بيتغيّر مع كل ثيم، عشان الشاشات القديمة تعرف تعيد بناء نفسها. */
    static int themeStamp = 0;
    static final int CAMERA_BG = 0xFF101614;

    static boolean dark = false;
    private static Typeface tfRegular, tfSemi, tfBold, tfBlack;

    private Ui() {}

    /** يقرأ الثيم المحفوظ ويحدّث اللوحة. light (افتراضي) / dark / wood. */
    static void applyTheme(Activity a) {
        String t = Store.prefs(a).getString("theme", "light");
        dark = "dark".equals(t);
        if (dark) {
            BG = 0xFF101614; BG2 = 0xFF16211E;
            CARD = 0xFF16211E; CARD2 = 0xFF1C2A26;
            TEXT = 0xFFF2F5F3; MUTED = 0xFF9FB0AA;
            LINE = 0x22FFFFFF;
            // تيل مبعّد عن أخضر «تم» (0xFF34D399) وعن كهرماني «محتاج مراجعة»
            AMBER = 0xFF2E9BD6; AMBER_DARK = 0xFF1B6E9B;
            GREEN = 0xFF34D399; RED = 0xFFE2695F;
        } else if ("wood".equals(t)) {
            BG = 0xFF14100C; BG2 = 0xFF1C150E;
            CARD = 0xFF241B12; CARD2 = 0xFF2E2115;
            TEXT = 0xFFF5EBDD; MUTED = 0xFFB9A88F;
            LINE = 0x33FFFFFF;
            // كهرماني الثيم مبعّد عن لون «محتاج مراجعة» (DecUi.REVIEW = 0xFFE8A33D) — كان نفس الرقم
            AMBER = 0xFFD79A2E; AMBER_DARK = 0xFFB3541E;
            GREEN = 0xFF7BC47F; RED = 0xFFE06C5B;
        } else if ("blue".equals(t)) {
            BG = 0xFFF1F5FB; BG2 = 0xFFE6EDF8;
            CARD = 0xFFFFFFFF; CARD2 = 0xFFEDF2FB;
            TEXT = 0xFF0A1424; MUTED = 0xFF5E7492;
            LINE = 0xFFDDE5F1;
            AMBER = 0xFF1B4BB8; AMBER_DARK = 0xFF12306F;
            GREEN = 0xFF0FA97C; RED = 0xFFD64541;
        } else {
            BG = 0xFFF7F5F0; BG2 = 0xFFF1EFE8;
            CARD = 0xFFFFFFFF; CARD2 = 0xFFF4F2EC;
            TEXT = 0xFF1C2421; MUTED = 0xFF6B7671;
            LINE = 0xFFE3DED2;
            AMBER = 0xFFC98A2E; AMBER_DARK = 0xFF9A6418;
            GREEN = 0xFF0FA97C; RED = 0xFFD64541;
        }
        // ---- لون الزرار الأساسي لكل ثيم: الفاتح زي ما هو بالحرف، والباقي لون بيقرا على خلفيته ----
        boolean isLight = !dark && !"wood".equals(t) && !"blue".equals(t);
        if (dark) {
            // التدرّج كله ≥4.5 مع النص الأبيض (الأفتح 4.76) وفي نفس الوقت الزرار باين على الخلفية
            AMBER_ACCENT = 0xFF1C8078;
            BRAND1 = 0xFF1C8078; BRAND2 = 0xFF17695F; BRAND3 = 0xFF0F4A43;
            ON_ACCENT = 0xFFFFFFFF;
        } else if ("wood".equals(t)) {
            // نحاسي محروق — مش لون «محتاج مراجعة»، والتدرّج كله ≥4.5 مع النص الأبيض
            AMBER_ACCENT = 0xFFAD5220;
            BRAND1 = 0xFFAD5220; BRAND2 = 0xFF9A4617; BRAND3 = 0xFF6B2F0D;
            ON_ACCENT = 0xFFFFFFFF;
        } else if ("blue".equals(t)) {
            AMBER_ACCENT = 0xFF1B4BB8;                      // أزرق هاي تك — أبيض عليه مقروء
            BRAND1 = 0xFF3A6BD8; BRAND2 = 0xFF1B4BB8; BRAND3 = 0xFF12306F;
            ON_ACCENT = 0xFFFFFFFF;
        } else {
            AMBER_ACCENT = 0xFFFDA92E;                      // الفاتح: زي 1.15 بالحرف
            BRAND1 = 0xFFDDA84E; BRAND2 = 0xFFC98A2E; BRAND3 = 0xFFB0741F;
            ON_ACCENT = 0xFF3A2600;
        }
        // ---- كروت الاختيار: الفاتح زي ما هو، والباقي أكسنت مع نص متباين ----
        if (isLight) {
            CHOICE_BG = 0xFFFFFFFF; CHOICE_SEL_BG = 0xFFFFF7E8;
            CHOICE_SEL_FG = TEXT; CHOICE_SEL_MUTED = MUTED; CHOICE_SEL_ICON = AMBER;
        } else {
            CHOICE_BG = CARD; CHOICE_SEL_BG = AMBER_ACCENT;
            CHOICE_SEL_FG = ON_ACCENT; CHOICE_SEL_MUTED = ON_ACCENT; CHOICE_SEL_ICON = ON_ACCENT;
        }
        // ---- شاشة الصفحات ----
        if (isLight) {
            PAGE_BG = 0xFFEEF2F8; PAGE_BAR = 0xFFF3F5F9;
            PAGE_CARD = 0xFFFFFFFF; PAGE_TINT = 0x22F2A93B;
        } else {
            PAGE_BG = BG; PAGE_BAR = BG2; PAGE_CARD = CARD;
            PAGE_TINT = withAlpha(AMBER, 0.13f);
        }
        darkSurface = dark || "wood".equals(t);
        // ---- حدود الكروت/الحاويات ----
        // الفاتح والأزرق: نفس قيم ما قبل 1.20 بالحرف (0x140A1424 للقرارات، LINE للباقي).
        // الغامق والكهرماني: الحد القديم (8% كحلي / 13% أبيض) تباينه مع خلفية الصفحة أقل من 2:1،
        // فبقى مشتق من لون الكارت نفسه (أفتح 38%) وبيدّي 3.9:1 مع خلفية الصفحة (والكارت نفسه 3.5:1).
        if (darkSurface) {
            int st = strokeFrom(CARD);
            CARD_STROKE = st; FIELD_STROKE = st; CHOICE_STROKE = st;
        } else {
            CARD_STROKE = 0x140A1424; FIELD_STROKE = LINE; CHOICE_STROKE = 0x140A1424;
        }
        themeStamp = (t == null ? 0 : t.hashCode());
    }

    /** قفل اتجاه الشاشة على LTR — الشكل يبقى واحد على أي جهاز مهما كانت لغة النظام. */
    static void lockLtr(Activity a) {
        try {
            a.getWindow().getDecorView().setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        } catch (Throwable ignored) {}
    }

    static int dp2(float v) {
        return (int) (v * android.content.res.Resources.getSystem().getDisplayMetrics().density + 0.5f);
    }

    static int dp(Activity a, float v) {
        return Math.round(v * a.getResources().getDisplayMetrics().density);
    }

    // ---------- خطوط ----------
    /** تحميل آمن: لو ملف الخط مش موجود نرجع للخط الافتراضي بدل ما التطبيق يقع. */
    private static Typeface load(Activity a, String path, int style) {
        try {
            return Typeface.createFromAsset(a.getAssets(), path);
        } catch (Throwable t) {
            return Typeface.create(Typeface.DEFAULT, style);
        }
    }
    static Typeface regular(Activity a) {
        if (tfRegular == null) tfRegular = load(a, "fonts/IBMPlexSansArabic-Regular.ttf", Typeface.NORMAL);
        return tfRegular;
    }
    static Typeface semi(Activity a) {
        if (tfSemi == null) tfSemi = load(a, "fonts/IBMPlexSansArabic-SemiBold.ttf", Typeface.NORMAL);
        return tfSemi;
    }
    static Typeface bold(Activity a) {
        if (tfBold == null) tfBold = load(a, "fonts/IBMPlexSansArabic-Bold.ttf", Typeface.BOLD);
        return tfBold;
    }
    static Typeface black(Activity a) {
        if (tfBlack == null) tfBlack = load(a, "fonts/IBMPlexSansArabic-Bold.ttf", Typeface.BOLD);
        return tfBlack;
    }

    // ---------- خلفيات ----------
    static GradientDrawable bg(int color, float radiusDp, Activity a) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(a, radiusDp));
        return g;
    }

    static GradientDrawable grad(int c1, int c2, float radiusDp, Activity a) {
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{c1, c2});
        g.setCornerRadius(dp(a, radiusDp));
        return g;
    }

    static GradientDrawable cardBg(Activity a) {
        GradientDrawable g = bg(CARD, 20, a);
        g.setStroke(Math.max(1, dp(a, 1)), FIELD_STROKE);
        return g;
    }

    static Drawable brandFace(Activity a, float radiusDp) {
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{BRAND1, BRAND2, BRAND3});
        g.setCornerRadius(dp(a, radiusDp));
        return g;
    }

    /** زر 3D: وجه متدرج فوق طبقة ظل سفلية. */
    static Drawable btn3d(Activity a, boolean primary, float radiusDp) {
        GradientDrawable shadow = new GradientDrawable();
        shadow.setCornerRadius(dp(a, radiusDp));
        if (primary) {
            shadow.setColor(AMBER_DARK);
        } else {
            shadow.setColor(dark ? 0xFF05090F : 0x1F0A1424);
        }
        Drawable face;
        if (primary) {
            GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{BRAND1, BRAND2, BRAND3});
            g.setCornerRadius(dp(a, radiusDp));
            face = g;
        } else {
            GradientDrawable f = bg(CARD, radiusDp, a);
            f.setStroke(Math.max(1, dp(a, 1)), FIELD_STROKE);
            face = f;
        }
        LayerDrawable ld = new LayerDrawable(new Drawable[]{shadow, face});
        ld.setLayerInset(1, 0, 0, 0, dp(a, 4));
        return ld;
    }

    // ---------- نصوص ----------
    static TextView text(Activity a, String s, float sizeSp, int color, boolean isBold) {
        TextView t = new TextView(a);
        t.setText(s);
        t.setTextSize(sizeSp < 14f ? sizeSp : sizeSp);
        t.setTextColor(color);
        t.setTypeface(isBold ? bold(a) : regular(a));
        t.setLineSpacing(dp(a, 2), 1f);
        return t;
    }

    static TextView title(Activity a, String s, float sizeSp) {
        TextView t = text(a, s, sizeSp, TEXT, true);
        t.setTypeface(black(a));
        return t;
    }

    static TextView muted(Activity a, String s, float sizeSp) {
        return text(a, s, sizeSp, MUTED, false);
    }

    // ---------- أزرار ----------
    static Button button(Activity a, String s, boolean primary) {
        Button b = new Button(a);
        b.setText(s);
        b.setTextSize(16f);
        b.setAllCaps(false);
        b.setTypeface(primary ? bold(a) : semi(a));
        b.setTextColor(primary ? ON_BRAND : TEXT);
        b.setBackground(btn3d(a, primary, 16));
        b.setPadding(dp(a, 20), dp(a, 14), dp(a, 20), dp(a, 14));
        b.setMinHeight(dp(a, 56));
        b.setStateListAnimator(null);
        b.setElevation(0);
        return b;
    }

    static Button dangerButton(Activity a, String s) {
        Button b = button(a, s, false);
        b.setTextColor(RED);
        return b;
    }

    // ---------- تخطيط ----------
    static LinearLayout column(Activity a) {
        LinearLayout l = new LinearLayout(a);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    static LinearLayout row(Activity a) {
        LinearLayout l = new LinearLayout(a);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    static LinearLayout.LayoutParams lp(int w, int h) {
        return new LinearLayout.LayoutParams(w, h);
    }

    static LinearLayout.LayoutParams weight(float w) {
        return new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, w);
    }

    static void margins(View v, Activity a, int l, int t, int r, int b) {
        LinearLayout.LayoutParams p = (LinearLayout.LayoutParams) v.getLayoutParams();
        if (p == null) p = lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.setMargins(dp(a, l), dp(a, t), dp(a, r), dp(a, b));
        v.setLayoutParams(p);
    }

    static ScrollView scroll(Activity a, View content) {
        ScrollView s = new ScrollView(a);
        s.setBackgroundColor(BG);
        s.setFillViewport(true);
        s.addView(content);
        return s;
    }

    static LinearLayout card(Activity a) {
        LinearLayout l = column(a);
        l.setBackground(cardBg(a));
        l.setPadding(dp(a, 20), dp(a, 16), dp(a, 20), dp(a, 16));
        l.setElevation(dp(a, 2));
        return l;
    }

    static TextView chip(Activity a, String s, int color) {
        TextView t = text(a, s, 11.5f, color, true);
        GradientDrawable g = bg(withAlpha(color, 0.13f), 20, a);
        g.setStroke(dp(a, 1), withAlpha(color, 0.3f));
        t.setBackground(g);
        t.setPadding(dp(a, 11), dp(a, 4), dp(a, 11), dp(a, 4));
        return t;
    }

    static View spacer(Activity a, int hDp) {
        View v = new View(a);
        v.setLayoutParams(lp(1, dp(a, hDp)));
        return v;
    }

    // ---------- مساعدات إضافية للشكل الجديد ----------
    /** حد مشتق من لون الكارت: نفس اللون مخلوط بأبيض بنسبة t (بيضمن تباين محسوب مع الخلفية). */
    static int strokeFrom(int card) {
        return strokeFrom(card, 0.38f);
    }

    static int strokeFrom(int card, float t) {
        int r = (int) (((card >> 16) & 0xFF) + (255 - ((card >> 16) & 0xFF)) * t);
        int g = (int) (((card >> 8) & 0xFF) + (255 - ((card >> 8) & 0xFF)) * t);
        int b = (int) ((card & 0xFF) + (255 - (card & 0xFF)) * t);
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    static int withAlpha(int color, float alpha) {
        return Color.argb(Math.round(255 * alpha), Color.red(color), Color.green(color), Color.blue(color));
    }

    static View divider(Activity a) {
        View v = new View(a);
        LinearLayout.LayoutParams p = lp(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(a, 1)));
        p.setMargins(0, dp(a, 10), 0, dp(a, 10));
        v.setLayoutParams(p);
        v.setBackgroundColor(LINE);
        return v;
    }

    /** أيقونة داخل مربع مدوّر (زر ثانوي/أداة). */
    static TextView iconBtn(Activity a, String glyph, int color) {
        TextView t = text(a, glyph, 17, color, true);
        GradientDrawable g = bg(dark ? 0x14FFFFFF : 0xFFFFFFFF, 14, a);
        g.setStroke(Math.max(1, dp(a, 1)), FIELD_STROKE);
        t.setBackground(g);
        t.setGravity(Gravity.CENTER);
        t.setLayoutParams(lp(dp(a, 40), dp(a, 40)));
        return t;
    }

    /** زر دائري كبير (الكاميرا) بتدرج 3D. */
    static TextView fab(Activity a, String glyph) {
        TextView t = text(a, glyph, 26, ON_ACCENT, true);
        t.setBackground(bg(AMBER_ACCENT, 40, a));
        t.setGravity(Gravity.CENTER);
        t.setLayoutParams(lp(dp(a, 70), dp(a, 70)));
        t.setElevation(dp(a, 6));
        return t;
    }

    /** سطر عنوان قسم. */
    static LinearLayout sectionHeader(Activity a, String title, String action) {
        LinearLayout r = row(a);
        TextView t = title(a, title, 15);
        r.addView(t, weight(1));
        if (action != null) {
            TextView b = text(a, action, 12, AMBER, true);
            r.addView(b);
        }
        return r;
    }
}
