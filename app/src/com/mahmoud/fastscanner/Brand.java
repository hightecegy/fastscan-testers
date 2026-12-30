package com.mahmoud.fastscanner;

import android.app.Activity;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * هوية HIGHTEC: العلامة (حرف H بخط نبض) + هيدر وفوتر موحّد على شاشات التطبيق.
 * كل حاجة هنا إضافية — مفيش أي لمس لمسارات المسح/الحفظ/الرفع.
 */
final class Brand {

    static final String APP_NAME = "Mobi FastScan";
    static final String APP_TAG = "فواتير نفقة الدولة";
    static final String NAME = "HIGHTEC";
    static final String ORG_AR = "هاي تك للخدمات الطبية الرقمية";
    static final String EMAIL = "hightecegy@gmail.com";
    static final String RIGHTS = "جميع الحقوق محفوظة · Hightec © 2026";

    private Brand() {}

    /** لوجو التطبيق (المربع الكحلي: موبايل + فاتورة + سهم أخضر + خط سكان) من assets. */
    private static android.graphics.Bitmap logoBmp;

    private static android.graphics.Bitmap logo(Activity a) {
        if (logoBmp != null) return logoBmp;
        java.io.InputStream in = null;
        try {
            in = a.getAssets().open("brand/icon.webp");
            logoBmp = android.graphics.BitmapFactory.decodeStream(in);
        } catch (Throwable t) {
            logoBmp = null;
        } finally {
            try { if (in != null) in.close(); } catch (Throwable ignored) {}
        }
        return logoBmp;
    }

    /** علامة التطبيق: لوجو Mobi FastScan — ولو الصورة مش موجودة، المربع القديم كخط احتياطي. */
    static View mark(Activity a, int sizeDp) {
        final int size = Ui.dp(a, sizeDp);
        View v = new View(a) {
            private final Paint bgP = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint stP = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final RectF rect = new RectF();
            private final Path pulse = new Path();

            @Override protected void onDraw(Canvas c) {
                float w = getWidth(), h = getHeight();
                if (w <= 0 || h <= 0) return;
                android.graphics.Bitmap bm = logo((Activity) getContext());
                if (bm != null) {
                    android.graphics.Paint bp = new android.graphics.Paint(Paint.ANTI_ALIAS_FLAG);
                    bp.setFilterBitmap(true);
                    c.drawBitmap(bm, null, new RectF(0, 0, w, h), bp);
                    return;
                }
                float pad = h * 0.05f;
                rect.set(pad, pad, w - pad, h - pad);
                bgP.setShader(new LinearGradient(rect.left, rect.top, rect.right, rect.bottom,
                        0xFF12275C, 0xFF1FB6B2, Shader.TileMode.CLAMP));
                c.drawRoundRect(rect, h * 0.26f, h * 0.26f, bgP);

                stP.setColor(Color.WHITE);
                stP.setStyle(Paint.Style.STROKE);
                stP.setStrokeCap(Paint.Cap.ROUND);
                stP.setStrokeJoin(Paint.Join.ROUND);

                // عمودا الحرف H — العارضة هي خط النبض نفسه
                stP.setStrokeWidth(h * 0.080f);
                c.drawLine(w * 0.33f, h * 0.24f, w * 0.33f, h * 0.76f, stP);
                c.drawLine(w * 0.67f, h * 0.24f, w * 0.67f, h * 0.76f, stP);

                stP.setStrokeWidth(h * 0.050f);
                pulse.reset();
                pulse.moveTo(w * 0.12f, h * 0.50f);
                pulse.lineTo(w * 0.34f, h * 0.50f);
                pulse.lineTo(w * 0.41f, h * 0.42f);
                pulse.lineTo(w * 0.47f, h * 0.58f);
                pulse.lineTo(w * 0.53f, h * 0.46f);
                pulse.lineTo(w * 0.58f, h * 0.50f);
                pulse.lineTo(w * 0.88f, h * 0.50f);
                c.drawPath(pulse, stP);
            }
        };
        v.setLayoutParams(new LinearLayout.LayoutParams(size, size));
        return v;
    }

    /** الصورة الكاملة (المربع + Mobi FastScan + «فواتير نفقة الدولة») — زي ما هي، من غير تعديل. */
    static android.widget.ImageView picture(Activity a, int sizeDp) {
        android.widget.ImageView iv = new android.widget.ImageView(a);
        try {
            java.io.InputStream in = a.getAssets().open("brand/full.webp");
            android.graphics.Bitmap bm = android.graphics.BitmapFactory.decodeStream(in);
            try { in.close(); } catch (Throwable ignored) {}
            if (bm != null) iv.setImageBitmap(bm);
        } catch (Throwable t) {
            Diag.log("brand", "full image fail " + t);
        }
        iv.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        int size = Ui.dp(a, sizeDp);
        iv.setLayoutParams(new LinearLayout.LayoutParams(size, size));
        return iv;
    }

    /** هيدر موحّد: اللوجو + اسم التطبيق + سطر «فواتير نفقة الدولة». */
    static LinearLayout header(Activity a) {
        LinearLayout row = Ui.row(a);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(mark(a, 26));
        LinearLayout txt = Ui.column(a);
        TextView n = Ui.text(a, APP_NAME, 13f, Ui.TEXT, true);
        try { n.setLetterSpacing(0.02f); } catch (Throwable ignored) {}
        txt.addView(n);
        txt.addView(Ui.text(a, APP_TAG, 9.5f, Ui.MUTED, false));
        Ui.margins(txt, a, 8, 0, 0, 0);
        row.addView(txt, Ui.weight(1f));
        return row;
    }

    /** هيدر + خط فاصل — لشاشة ليها عنوانها الخاص تحته. */
    static LinearLayout headerWithLine(Activity a) {
        LinearLayout col = Ui.column(a);
        col.addView(header(a));
        View line = new View(a);
        LinearLayout.LayoutParams p = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, Ui.dp(a, 1)));
        p.setMargins(0, Ui.dp(a, 10), 0, 0);
        line.setLayoutParams(p);
        line.setBackgroundColor(Ui.LINE);
        col.addView(line);
        return col;
    }

    /** فوتر موحّد: حقوق HIGHTEC. */
    static LinearLayout footer(Activity a) {
        LinearLayout col = Ui.column(a);
        col.setGravity(Gravity.CENTER);
        TextView t = Ui.text(a, RIGHTS, 9.5f, Ui.MUTED, false);
        t.setGravity(Gravity.CENTER);
        col.addView(t);
        return col;
    }
}
