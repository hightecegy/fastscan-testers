package com.mahmoud.fastscanner;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;

/** عرض صورة مع أربع زوايا قابلة للسحب لقص/تصحيح منظور المستند. */
public class CropView extends View {
    private Bitmap bitmap;
    /** زوايا بكسور من أبعاد الصورة: TL,TR,BR,BL */
    final float[] corners = {0.04f, 0.04f, 0.96f, 0.04f, 0.96f, 0.96f, 0.04f, 0.96f};
    private int dragIndex = -1;
    private float dragX, dragY;
    /** نقاط حواف قوية بكسور الصورة تنجذب إليها الزاوية أثناء السحب. */
    float[] magnetPoints;
    /** خطوط أضلاع الورقة المكتشفة (x1,y1,x2,y2 لكل ضلع) — المغناطيس بيتصق بيها. */
    float[] magnetLines;
    /** مغناطيس الزوايا — مقفول افتراضيًا (إعداد المستخدم). */
    boolean magnetEnabled;
    private boolean snapped;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF imageRect = new RectF();

    public CropView(Context c) {
        super(c);
        setBackgroundColor(0xFF0D0A07);
    }

    public void setBitmap(Bitmap b) {
        bitmap = b;
        invalidate();
    }

    public Bitmap getBitmap() { return bitmap; }

    public void resetCorners(float l, float t, float r, float b) {
        corners[0] = l; corners[1] = t;
        corners[2] = r; corners[3] = t;
        corners[4] = r; corners[5] = b;
        corners[6] = l; corners[7] = b;
        invalidate();
    }

    /** الزوايا بالبكسل نسبة لأبعاد صورة معطاة. */
    public float[] cornersPixels(int w, int h) {
        float[] out = new float[8];
        for (int i = 0; i < 4; i++) {
            out[i * 2] = corners[i * 2] * w;
            out[i * 2 + 1] = corners[i * 2 + 1] * h;
        }
        return out;
    }

    private void computeRect() {
        if (bitmap == null) return;
        float vw = getWidth(), vh = getHeight();
        float scale = Math.min(vw / bitmap.getWidth(), vh / bitmap.getHeight());
        float w = bitmap.getWidth() * scale, h = bitmap.getHeight() * scale;
        imageRect.set((vw - w) / 2f, (vh - h) / 2f, (vw + w) / 2f, (vh + h) / 2f);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (bitmap == null) return;
        computeRect();
        paint.setStyle(Paint.Style.FILL);
        canvas.drawBitmap(bitmap, null, imageRect, paint);
        float[] pts = new float[8];
        for (int i = 0; i < 4; i++) {
            pts[i * 2] = imageRect.left + corners[i * 2] * imageRect.width();
            pts[i * 2 + 1] = imageRect.top + corners[i * 2 + 1] * imageRect.height();
        }
        // تعتيم خارج الرباعي
        Path quad = new Path();
        quad.moveTo(pts[0], pts[1]);
        quad.lineTo(pts[2], pts[3]);
        quad.lineTo(pts[4], pts[5]);
        quad.lineTo(pts[6], pts[7]);
        quad.close();
        canvas.save();
        canvas.clipPath(quad, android.graphics.Region.Op.DIFFERENCE);
        paint.setColor(0x99000000);
        canvas.drawRect(imageRect, paint);
        canvas.restore();
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(3f);
        paint.setColor(Ui.AMBER);
        canvas.drawPath(quad, paint);
        drawMagnifier(canvas, pts);
        paint.setStyle(Paint.Style.FILL);
        float density = getResources().getDisplayMetrics().density;
        for (int i = 0; i < 4; i++) {
            paint.setColor(i == dragIndex && snapped ? Ui.GREEN : Ui.AMBER);
            canvas.drawCircle(pts[i * 2], pts[i * 2 + 1], 13 * density, paint);
            paint.setColor(0xFF0B1220);
            canvas.drawCircle(pts[i * 2], pts[i * 2 + 1], 5 * density, paint);
        }
    }

    /** عدسة مكبرة فوق إصبع السحب لدقة وضع الزاوية. */
    private void drawMagnifier(Canvas canvas, float[] pts) {
        if (dragIndex < 0 || bitmap == null) return;
        float d = getResources().getDisplayMetrics().density;
        float radius = 56 * d;
        float cx = dragX;
        float cy = dragY - radius - 36 * d;
        if (cy - radius < 0) cy = dragY + radius + 36 * d;
        cx = Math.max(radius + 4, Math.min(getWidth() - radius - 4, cx));
        canvas.save();
        Path circle = new Path();
        circle.addCircle(cx, cy, radius, Path.Direction.CW);
        canvas.clipPath(circle);
        canvas.drawColor(0xFF000000);
        float zoom = 2.2f;
        float srcCx = pts[dragIndex * 2], srcCy = pts[dragIndex * 2 + 1];
        RectF dst = new RectF(
                cx - (srcCx - imageRect.left) * zoom,
                cy - (srcCy - imageRect.top) * zoom,
                cx + (imageRect.right - srcCx) * zoom,
                cy + (imageRect.bottom - srcCy) * zoom);
        paint.setStyle(Paint.Style.FILL);
        canvas.drawBitmap(bitmap, null, dst, paint);
        canvas.restore();
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(2.5f * d);
        paint.setColor(Ui.AMBER);
        canvas.drawCircle(cx, cy, radius, paint);
        canvas.drawLine(cx - 12 * d, cy, cx + 12 * d, cy, paint);
        canvas.drawLine(cx, cy - 12 * d, cx, cy + 12 * d, paint);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (bitmap == null) return false;
        computeRect();
        float density = getResources().getDisplayMetrics().density;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                float best = 48 * density;
                dragIndex = -1;
                for (int i = 0; i < 4; i++) {
                    float px = imageRect.left + corners[i * 2] * imageRect.width();
                    float py = imageRect.top + corners[i * 2 + 1] * imageRect.height();
                    float d = (float) Math.hypot(e.getX() - px, e.getY() - py);
                    if (d < best) { best = d; dragIndex = i; }
                }
                if (dragIndex >= 0) {
                    dragX = e.getX(); dragY = e.getY();
                    getParent().requestDisallowInterceptTouchEvent(true);
                    invalidate();
                    return true;
                }
                return false;
            }
            case MotionEvent.ACTION_MOVE:
                if (dragIndex >= 0) {
                    dragX = e.getX(); dragY = e.getY();
                    float fx = clamp01((e.getX() - imageRect.left) / imageRect.width());
                    float fy = clamp01((e.getY() - imageRect.top) / imageRect.height());
                    // المغناطيس: الزاوية بتتصق بخط حافة الورقة المكتشف وتتحرك عليه،
                    // ولو في خط تاني قريب بتروح لتقاطع الخطين (زاوية الورقة الحقيقية).
                    // الفك سهل: بمجرد ما المسافة عن الخط تعدّي نصف القطر ترجع تتبع الصباع.
                    boolean nowSnapped = false;
                    if (magnetEnabled && magnetLines != null && magnetLines.length >= 16) {
                        float radiusPx = 34 * density;
                        double bestD = Double.MAX_VALUE, secondD = Double.MAX_VALUE;
                        int bestLine = -1, secondLine = -1;
                        double bx = 0, by = 0;
                        for (int l = 0; l < 4; l++) {
                            float x1 = imageRect.left + magnetLines[l * 4] * imageRect.width();
                            float y1 = imageRect.top + magnetLines[l * 4 + 1] * imageRect.height();
                            float x2 = imageRect.left + magnetLines[l * 4 + 2] * imageRect.width();
                            float y2 = imageRect.top + magnetLines[l * 4 + 3] * imageRect.height();
                            double vx = x2 - x1, vy = y2 - y1;
                            double len2 = vx * vx + vy * vy;
                            if (len2 < 1e-3) continue;
                            double t = ((e.getX() - x1) * vx + (e.getY() - y1) * vy) / len2;
                            if (t < -0.2) t = -0.2;
                            if (t > 1.2) t = 1.2;
                            double qx = x1 + vx * t, qy = y1 + vy * t;
                            double d = Math.hypot(e.getX() - qx, e.getY() - qy);
                            if (d < bestD) {
                                secondD = bestD;
                                secondLine = bestLine;
                                bestD = d;
                                bestLine = l;
                                bx = qx;
                                by = qy;
                            } else if (d < secondD) {
                                secondD = d;
                                secondLine = l;
                            }
                        }
                        if (bestLine >= 0 && bestD <= radiusPx) {
                            if (secondLine >= 0 && secondD <= radiusPx * 1.4) {
                                double ax1 = imageRect.left + magnetLines[bestLine * 4] * imageRect.width();
                                double ay1 = imageRect.top + magnetLines[bestLine * 4 + 1] * imageRect.height();
                                double ax2 = imageRect.left + magnetLines[bestLine * 4 + 2] * imageRect.width();
                                double ay2 = imageRect.top + magnetLines[bestLine * 4 + 3] * imageRect.height();
                                double cx1 = imageRect.left + magnetLines[secondLine * 4] * imageRect.width();
                                double cy1 = imageRect.top + magnetLines[secondLine * 4 + 1] * imageRect.height();
                                double cx2 = imageRect.left + magnetLines[secondLine * 4 + 2] * imageRect.width();
                                double cy2 = imageRect.top + magnetLines[secondLine * 4 + 3] * imageRect.height();
                                double d1x = ax2 - ax1, d1y = ay2 - ay1;
                                double d2x = cx2 - cx1, d2y = cy2 - cy1;
                                double den = d1x * d2y - d1y * d2x;
                                if (Math.abs(den) > 1e-3) {
                                    double t1 = ((cx1 - ax1) * d2y - (cy1 - ay1) * d2x) / den;
                                    double ix = ax1 + d1x * t1, iy = ay1 + d1y * t1;
                                    if (Math.hypot(ix - e.getX(), iy - e.getY()) <= radiusPx * 1.4) {
                                        bx = ix;
                                        by = iy;
                                    }
                                }
                            }
                            fx = clamp01((float) (bx - imageRect.left) / imageRect.width());
                            fy = clamp01((float) (by - imageRect.top) / imageRect.height());
                            nowSnapped = true;
                        }
                    }
                    if (!nowSnapped && magnetEnabled && magnetPoints != null) {
                        float radiusPx = 42 * density;
                        float bestDist = radiusPx;
                        int bestIdx = -1;
                        for (int i = 0; i + 1 < magnetPoints.length; i += 2) {
                            float mx = imageRect.left + magnetPoints[i] * imageRect.width();
                            float my = imageRect.top + magnetPoints[i + 1] * imageRect.height();
                            float dist = (float) Math.hypot(e.getX() - mx, e.getY() - my);
                            if (dist < bestDist) {
                                bestDist = dist;
                                bestIdx = i;
                            }
                        }
                        if (bestIdx >= 0) {
                            fx = clamp01(magnetPoints[bestIdx]);
                            fy = clamp01(magnetPoints[bestIdx + 1]);
                            nowSnapped = true;
                        }
                    }
                    if (nowSnapped && !snapped) {
                        performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP);
                    }
                    snapped = nowSnapped;
                    corners[dragIndex * 2] = fx;
                    corners[dragIndex * 2 + 1] = fy;
                    invalidate();
                    return true;
                }
                return false;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                dragIndex = -1;
                snapped = false;
                return true;
            default:
                return false;
        }
    }

    private static float clamp01(float v) {
        return Math.max(0f, Math.min(1f, v));
    }
}
