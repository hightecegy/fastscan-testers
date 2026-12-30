package com.mahmoud.fastscanner;

import android.app.Activity;
import android.content.Intent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;

/**
 * زرار عائم (56dp) بيفتح «المجالس المتخصصة» — بيتسحب على الجنب ومكانه بيتحفظ.
 * بيظهر في الرئيسية وشاشة الملفات بس (مش جوه المتصفح ولا الكاميرا).
 */
final class Fab {

    private Fab() {}

    static void add(final Activity a, final FrameLayout frame) { add(a, frame, false); }

    static void add(final Activity a, final FrameLayout frame, final boolean inBrowser) {
        if (a == null || frame == null) return;
        final int size = Ui.dp(a, 56);
        final TextView fab = new TextView(a);
        fab.setText(inBrowser ? "⬅" : "🌐");
        fab.setTextSize(22);
        fab.setGravity(android.view.Gravity.CENTER);
        fab.setTextColor(Ui.ON_ACCENT);
        android.graphics.drawable.GradientDrawable bg = Ui.bg(Ui.AMBER_ACCENT, 28, a);
        fab.setBackground(bg);
        fab.setElevation(Ui.dp(a, 8));
        final FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(size, size);
        lp.gravity = android.view.Gravity.TOP | android.view.Gravity.START;

        int screenW = a.getResources().getDisplayMetrics().widthPixels;
        int screenH = a.getResources().getDisplayMetrics().heightPixels;
        float fx = Store.prefs(a).getFloat("fabX", -1f);
        float fy = Store.prefs(a).getFloat("fabY", -1f);
        if (fx < 0 || fy < 0) {
            fx = (screenW - size - Ui.dp(a, 16)) / (float) Math.max(1, screenW);
            fy = (screenH - size - Ui.dp(a, 120)) / (float) Math.max(1, screenH);
        }
        lp.leftMargin = Math.round(fx * screenW);
        lp.topMargin = Math.round(fy * screenH);
        frame.addView(fab, lp);

        fab.setOnTouchListener(new View.OnTouchListener() {
            float downX, downY;
            int startLeft, startTop;
            boolean moved;
            @Override public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downX = e.getRawX(); downY = e.getRawY();
                        startLeft = lp.leftMargin; startTop = lp.topMargin;
                        moved = false;
                        return false;
                    case MotionEvent.ACTION_MOVE:
                        float dx = e.getRawX() - downX, dy = e.getRawY() - downY;
                        if (Math.abs(dx) > Ui.dp(a, 4) || Math.abs(dy) > Ui.dp(a, 4)) moved = true;
                        if (!moved) return false;
                        int w = frame.getWidth(), h = frame.getHeight();
                        int nl = Math.max(0, Math.min(w - size, startLeft + Math.round(dx)));
                        int nt = Math.max(0, Math.min(h - size, startTop + Math.round(dy)));
                        lp.leftMargin = nl;
                        lp.topMargin = nt;
                        v.setLayoutParams(lp);
                        return true;
                    case MotionEvent.ACTION_UP:
                        if (moved) {
                            Store.prefs(a).edit()
                                    .putFloat("fabX", lp.leftMargin / (float) Math.max(1, frame.getWidth()))
                                    .putFloat("fabY", lp.topMargin / (float) Math.max(1, frame.getHeight()))
                                    .apply();
                            return true;
                        }
                        return false;
                }
                return false;
            }
        });

        fab.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (inBrowser) {
                    a.moveTaskToBack(true);       // يرجع للتطبيق والصفحة زي ما هي
                } else {
                    try { a.startActivity(new Intent(a, SmcActivity.class)); }
                    catch (Throwable t) {
                        android.widget.Toast.makeText(a, "تعذر فتح المجالس", android.widget.Toast.LENGTH_SHORT).show();
                    }
                }
            }
        });
    }
}
