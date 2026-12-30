package com.mahmoud.fastscanner;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;

/**
 * أيقونات مرسومة بالكود (Path) — مش خط أيقونات ولا حروف، عشان تظهر على كل الأجهزة.
 */
final class Icons {

    static final int BACK = 1;     // سهم رجوع
    static final int CLOSE = 2;    // ✕
    static final int RELOAD = 3;   // إعادة تحميل
    static final int MENU = 4;     // ثلاث شرطات
    static final int GEAR = 5;     // إعدادات
    static final int DOTS = 6;     // ثلاث نقط
    static final int FOLDER = 7;
    static final int GLOBE = 8;
    static final int DOC = 9;
    static final int MORE = 10;
    static final int HOME = 11;     // بيت
    static final int CAMERA = 12;   // كاميرا (زرار التصوير اليدوي)

    private Icons() {}

    static Drawable of(int kind, int color) {
        return new IconDrawable(kind, color);
    }

    /** أيقونة كزر في شريط: مقاس 38dp، خلفية دائرية شفافة. */
    static ImageView button(Context c, int kind, int color, View.OnClickListener click) {
        ImageView v = new ImageView(c);
        int box = (int) (38 * c.getResources().getDisplayMetrics().density + 0.5f);
        int pad = (int) (8 * c.getResources().getDisplayMetrics().density + 0.5f);
        v.setLayoutParams(new LinearLayout.LayoutParams(box, box));
        v.setPadding(pad, pad, pad, pad);
        v.setImageDrawable(of(kind, color));
        v.setScaleType(ImageView.ScaleType.FIT_CENTER);
        if (click != null) v.setOnClickListener(click);
        return v;
    }

    /** أيقونة + كلمة صغيرة تحتها (زي أزرار شريط المتصفح). */
    static LinearLayout labeledButton(Context c, int kind, String label, int color,
                                      int bgColor, View.OnClickListener click) {
        float d = c.getResources().getDisplayMetrics().density;
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(android.view.Gravity.CENTER);
        box.setPadding((int) (6 * d), (int) (4 * d), (int) (6 * d), (int) (3 * d));
        if (bgColor != 0) {
            android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
            g.setColor(bgColor);
            g.setCornerRadius(10 * d);
            box.setBackground(g);
        }
        ImageView ic = new ImageView(c);
        int size = (int) (22 * d);
        ic.setLayoutParams(new LinearLayout.LayoutParams(size, size));
        ic.setImageDrawable(of(kind, color));
        box.addView(ic);
        android.widget.TextView t = new android.widget.TextView(c);
        t.setText(label);
        t.setTextSize(9.5f);
        t.setTextColor(color);
        t.setGravity(android.view.Gravity.CENTER);
        t.setPadding(0, (int) (2 * d), 0, 0);
        box.addView(t);
        if (click != null) box.setOnClickListener(click);
        return box;
    }

    private static final class IconDrawable extends Drawable {
        private final int kind;
        private final Paint paint;

        IconDrawable(int kind, int color) {
            this.kind = kind;
            paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            paint.setColor(color);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
        }

        @Override public void draw(Canvas canvas) {
            Rect b = getBounds();
            float w = b.width(), h = b.height();
            float cx = b.exactCenterX(), cy = b.exactCenterY();
            float s = Math.min(w, h);
            paint.setStrokeWidth(Math.max(2f, s * 0.10f));
            Path p = new Path();
            switch (kind) {
                case BACK: { // سهم لاتجاه القراءة العربية (يمين)
                    p.moveTo(cx - s * 0.26f, cy - s * 0.30f);
                    p.lineTo(cx + s * 0.20f, cy);
                    p.lineTo(cx - s * 0.26f, cy + s * 0.30f);
                    paint.setStyle(Paint.Style.STROKE);
                    canvas.drawPath(p, paint);
                    break;
                }
                case CLOSE: {
                    canvas.drawLine(cx - s * 0.26f, cy - s * 0.26f, cx + s * 0.26f, cy + s * 0.26f, paint);
                    canvas.drawLine(cx + s * 0.26f, cy - s * 0.26f, cx - s * 0.26f, cy + s * 0.26f, paint);
                    break;
                }
                case RELOAD: {
                    Rect oval = new Rect((int) (cx - s * 0.30f), (int) (cy - s * 0.30f),
                            (int) (cx + s * 0.30f), (int) (cy + s * 0.30f));
                    canvas.drawArc(new android.graphics.RectF(oval), 40, 280, false, paint);
                    p.moveTo(cx + s * 0.30f, cy - s * 0.28f);
                    p.lineTo(cx + s * 0.30f, cy - s * 0.04f);
                    p.lineTo(cx + s * 0.06f, cy - s * 0.16f);
                    canvas.drawPath(p, paint);
                    break;
                }
                case MENU: {
                    canvas.drawLine(cx - s * 0.30f, cy - s * 0.20f, cx + s * 0.30f, cy - s * 0.20f, paint);
                    canvas.drawLine(cx - s * 0.30f, cy, cx + s * 0.30f, cy, paint);
                    canvas.drawLine(cx - s * 0.30f, cy + s * 0.20f, cx + s * 0.30f, cy + s * 0.20f, paint);
                    break;
                }
                case GEAR: {
                    // ترس: حلقة خارجية + قلب صغير + 8 أسنان قصيرة سميكة
                    Rect outer = new Rect((int) (cx - s * 0.26f), (int) (cy - s * 0.26f),
                            (int) (cx + s * 0.26f), (int) (cy + s * 0.26f));
                    canvas.drawArc(new android.graphics.RectF(outer), 0, 360, false, paint);
                    Rect inner = new Rect((int) (cx - s * 0.10f), (int) (cy - s * 0.10f),
                            (int) (cx + s * 0.10f), (int) (cy + s * 0.10f));
                    canvas.drawArc(new android.graphics.RectF(inner), 0, 360, false, paint);
                    float w0 = paint.getStrokeWidth();
                    paint.setStrokeWidth(w0 * 1.9f);
                    for (int i = 0; i < 8; i++) {
                        double a = Math.PI * 2 * i / 8 + Math.PI / 8;
                        float x1 = (float) (cx + Math.cos(a) * s * 0.27f);
                        float y1 = (float) (cy + Math.sin(a) * s * 0.27f);
                        float x2 = (float) (cx + Math.cos(a) * s * 0.40f);
                        float y2 = (float) (cy + Math.sin(a) * s * 0.40f);
                        canvas.drawLine(x1, y1, x2, y2, paint);
                    }
                    paint.setStrokeWidth(w0);
                    break;
                }
                case DOTS: {
                    paint.setStyle(Paint.Style.FILL);
                    float r = Math.max(2f, s * 0.07f);
                    canvas.drawCircle(cx, cy - s * 0.24f, r, paint);
                    canvas.drawCircle(cx, cy, r, paint);
                    canvas.drawCircle(cx, cy + s * 0.24f, r, paint);
                    break;
                }
                case FOLDER: {
                    paint.setStyle(Paint.Style.FILL);
                    android.graphics.RectF f = new android.graphics.RectF(
                            cx - s * 0.34f, cy - s * 0.22f, cx + s * 0.34f, cy + s * 0.28f);
                    canvas.drawRoundRect(f, s * 0.06f, s * 0.06f, paint);
                    android.graphics.RectF tab = new android.graphics.RectF(
                            cx - s * 0.34f, cy - s * 0.32f, cx - s * 0.06f, cy - s * 0.14f);
                    canvas.drawRoundRect(tab, s * 0.05f, s * 0.05f, paint);
                    break;
                }
                case GLOBE: {
                    Rect oval = new Rect((int) (cx - s * 0.30f), (int) (cy - s * 0.30f),
                            (int) (cx + s * 0.30f), (int) (cy + s * 0.30f));
                    canvas.drawArc(new android.graphics.RectF(oval), 0, 360, false, paint);
                    canvas.drawLine(cx - s * 0.30f, cy, cx + s * 0.30f, cy, paint);
                    Rect tall = new Rect((int) (cx - s * 0.14f), (int) (cy - s * 0.30f),
                            (int) (cx + s * 0.14f), (int) (cy + s * 0.30f));
                    canvas.drawArc(new android.graphics.RectF(tall), 0, 360, false, paint);
                    break;
                }
                case DOC: {
                    android.graphics.RectF d = new android.graphics.RectF(
                            cx - s * 0.24f, cy - s * 0.32f, cx + s * 0.24f, cy + s * 0.32f);
                    canvas.drawRoundRect(d, s * 0.05f, s * 0.05f, paint);
                    for (int i = 0; i < 3; i++) {
                        float y = cy - s * 0.12f + i * s * 0.14f;
                        canvas.drawLine(cx - s * 0.13f, y, cx + s * 0.13f, y, paint);
                    }
                    break;
                }
                case CAMERA: {
                    android.graphics.RectF body = new android.graphics.RectF(
                            cx - s * 0.34f, cy - s * 0.22f, cx + s * 0.34f, cy + s * 0.28f);
                    canvas.drawRoundRect(body, s * 0.08f, s * 0.08f, paint);
                    android.graphics.RectF bump = new android.graphics.RectF(
                            cx - s * 0.14f, cy - s * 0.34f, cx + s * 0.10f, cy - s * 0.20f);
                    canvas.drawRoundRect(bump, s * 0.04f, s * 0.04f, paint);
                    Rect lens = new Rect((int) (cx - s * 0.14f), (int) (cy - s * 0.08f),
                            (int) (cx + s * 0.14f), (int) (cy + s * 0.20f));
                    canvas.drawArc(new android.graphics.RectF(lens), 0, 360, false, paint);
                    break;
                }
                case HOME: {
                    p.moveTo(cx - s * 0.34f, cy - s * 0.01f);
                    p.lineTo(cx, cy - s * 0.34f);
                    p.lineTo(cx + s * 0.34f, cy - s * 0.01f);
                    canvas.drawPath(p, paint);
                    android.graphics.RectF body = new android.graphics.RectF(
                            cx - s * 0.24f, cy - s * 0.02f, cx + s * 0.24f, cy + s * 0.32f);
                    canvas.drawRoundRect(body, s * 0.05f, s * 0.05f, paint);
                    break;
                }
                case MORE:
                default: {
                    paint.setStyle(Paint.Style.FILL);
                    float r = Math.max(2f, s * 0.06f);
                    canvas.drawCircle(cx - s * 0.20f, cy, r, paint);
                    canvas.drawCircle(cx, cy, r, paint);
                    canvas.drawCircle(cx + s * 0.20f, cy, r, paint);
                    break;
                }
            }
        }

        @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); }
        @Override public void setColorFilter(ColorFilter cf) { paint.setColorFilter(cf); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
