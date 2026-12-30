package com.mahmoud.fastscanner;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;

/**
 * طبقة فوق معاينة الكاميرا: إطار محاذاة A4، زوايا معايرة قابلة للسحب،
 * شريط استقرار وعد تنازلي للالتقاط التلقائي.
 */
public class ScanOverlayView extends View {
    /** منطقة الورقة بكسور: left, top, right, bottom */
    float[] cal = {0.08f, 0.05f, 0.92f, 0.95f};
    boolean calibrationMode;
    float stability;        // 0..1 تقدم الاستقرار
    float paperConf;        // ثقة كشف الورقة (0..1)
    boolean autoCapture;    // التقاط تلقائي شغال؟ (مش مستخدم في الرسم دلوقتي)
    boolean highSpeed;      // الوضع السريع: المؤشر إشارة بس
    String centerText;      // عد تنازلي أو حالة كبيرة
    float[] detectedQuad;   // رباعي الورقة المكتشف بكسور العرض TL,TR,BR,BL
    double detectConfidence;
    boolean quadStable;
    /** الجزء الظاهر من إطار الكاميرا (بكسور): left, top, right, bottom — المعاينة بتملأ الشاشة فبتقص. */
    float[] crop = {0f, 0f, 1f, 1f};
    private int dragCorner = -1;
    private boolean calibMagnet;
    /** مغناطيس المعايرة — مقفول افتراضيًا (إعداد المستخدم). */
    boolean magnetEnabled;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

    public ScanOverlayView(Context c) {
        super(c);
    }

    /** كسر من الإطار → إحداثي X على الشاشة */
    private float vx(float fx) {
        float span = Math.max(0.0001f, crop[2] - crop[0]);
        return (fx - crop[0]) / span * getWidth();
    }

    /** كسر من الإطار → إحداثي Y على الشاشة */
    private float vy(float fy) {
        float span = Math.max(0.0001f, crop[3] - crop[1]);
        return (fy - crop[1]) / span * getHeight();
    }

    /** إحداثي X على الشاشة → كسر من الإطار */
    private float frameX(float px) {
        float span = Math.max(0.0001f, crop[2] - crop[0]);
        return crop[0] + px / Math.max(1, getWidth()) * span;
    }

    /** إحداثي Y على الشاشة → كسر من الإطار */
    private float frameY(float py) {
        float span = Math.max(0.0001f, crop[3] - crop[1]);
        return crop[1] + py / Math.max(1, getHeight()) * span;
    }

    private RectF rect() {
        return new RectF(vx(cal[0]), vy(cal[1]), vx(cal[2]), vy(cal[3]));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        RectF r = rect();
        float d = getResources().getDisplayMetrics().density;
        // تعتيم خارج منطقة الورقة
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0x33000000);
        canvas.drawRect(0, 0, getWidth(), r.top, paint);
        canvas.drawRect(0, r.bottom, getWidth(), getHeight(), paint);
        canvas.drawRect(0, r.top, r.left, r.bottom, paint);
        canvas.drawRect(r.right, r.top, getWidth(), r.bottom, paint);
        // إطار الورقة
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(2.5f * d);
        paint.setColor(calibrationMode ? Ui.RED : 0xFF35D6FF);
        canvas.drawRect(r, paint);
        // علامات زوايا سميكة
        paint.setStrokeWidth(5f * d);
        float len = 26 * d;
        float[][] corners = {{r.left, r.top}, {r.right, r.top}, {r.right, r.bottom}, {r.left, r.bottom}};
        int[][] dirs = {{1, 1}, {-1, 1}, {-1, -1}, {1, -1}};
        for (int i = 0; i < 4; i++) {
            canvas.drawLine(corners[i][0], corners[i][1],
                    corners[i][0] + dirs[i][0] * len, corners[i][1], paint);
            canvas.drawLine(corners[i][0], corners[i][1],
                    corners[i][0], corners[i][1] + dirs[i][1] * len, paint);
            if (calibrationMode) {
                paint.setStyle(Paint.Style.FILL);
                canvas.drawCircle(corners[i][0], corners[i][1], 14 * d, paint);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(5f * d);
            }
        }
        // نص مركزي (عد تنازلي)
        if (centerText != null && !centerText.isEmpty()) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xFFFFFFFF);
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setTextSize(64 * d);
            paint.setFakeBoldText(true);
            canvas.drawText(centerText, getWidth() / 2f, getHeight() / 2f, paint);
            paint.setFakeBoldText(false);
        }
        // وسم A4
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Ui.AMBER);
        paint.setTextAlign(Paint.Align.RIGHT);
        paint.setTextSize(13 * d);
        paint.setFakeBoldText(true);
        if (calibrationMode) {
            canvas.drawText("معايرة: اسحب الزوايا على حواف الورقة",
                    r.right - 6 * d, r.top + 20 * d, paint);
        }
        paint.setFakeBoldText(false);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (!calibrationMode) return false;
        RectF r = rect();
        float d = getResources().getDisplayMetrics().density;
        float[][] corners = {{r.left, r.top}, {r.right, r.top}, {r.right, r.bottom}, {r.left, r.bottom}};
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                float best = 56 * d;
                dragCorner = -1;
                for (int i = 0; i < 4; i++) {
                    float dist = (float) Math.hypot(e.getX() - corners[i][0], e.getY() - corners[i][1]);
                    if (dist < best) { best = dist; dragCorner = i; }
                }
                return dragCorner >= 0;
            }
            case MotionEvent.ACTION_MOVE:
                if (dragCorner < 0) return false;
                float nfx = clamp(frameX(e.getX()), 0.01f, 0.99f);
                float nfy = clamp(frameY(e.getY()), 0.01f, 0.99f);
                // مغناطيس المعايرة: الحرف يلتصق بحدود الورقة المكتشفة لو قرب منها
                if (magnetEnabled && detectedQuad != null) {
                    float qMinX = 1f, qMaxX = 0f, qMinY = 1f, qMaxY = 0f;
                    for (int i = 0; i < 4; i++) {
                        float qx = detectedQuad[i * 2], qy = detectedQuad[i * 2 + 1];
                        if (qx < qMinX) qMinX = qx;
                        if (qx > qMaxX) qMaxX = qx;
                        if (qy < qMinY) qMinY = qy;
                        if (qy > qMaxY) qMaxY = qy;
                    }
                    float tolX = 34 * d / Math.max(1, getWidth()) * Math.max(0.05f, crop[2] - crop[0]);
                    float tolY = 34 * d / Math.max(1, getHeight()) * Math.max(0.05f, crop[3] - crop[1]);
                    boolean hit = false;
                    if (dragCorner == 0 || dragCorner == 3) {
                        if (Math.abs(nfx - qMinX) < tolX) { nfx = qMinX; hit = true; }
                    }
                    if (dragCorner == 1 || dragCorner == 2) {
                        if (Math.abs(nfx - qMaxX) < tolX) { nfx = qMaxX; hit = true; }
                    }
                    if (dragCorner == 0 || dragCorner == 1) {
                        if (Math.abs(nfy - qMinY) < tolY) { nfy = qMinY; hit = true; }
                    }
                    if (dragCorner == 2 || dragCorner == 3) {
                        if (Math.abs(nfy - qMaxY) < tolY) { nfy = qMaxY; hit = true; }
                    }
                    if (hit && !calibMagnet) {
                        performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP);
                    }
                    calibMagnet = hit;
                }
                if (dragCorner == 0 || dragCorner == 3) cal[0] = Math.min(nfx, cal[2] - 0.15f);
                if (dragCorner == 1 || dragCorner == 2) cal[2] = Math.max(nfx, cal[0] + 0.15f);
                if (dragCorner == 0 || dragCorner == 1) cal[1] = Math.min(nfy, cal[3] - 0.15f);
                if (dragCorner == 2 || dragCorner == 3) cal[3] = Math.max(nfy, cal[1] + 0.15f);
                invalidate();
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                dragCorner = -1;
                calibMagnet = false;
                return true;
            default:
                return false;
        }
    }

    private static float clamp(float v, float min, float max) {
        return Math.max(min, Math.min(max, v));
    }
}
