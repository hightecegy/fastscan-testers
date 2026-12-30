package com.mahmoud.fastscanner;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/** شاشة افتتاحية 5 ثواني بالظبط — بتظهر مرة واحدة عند فتح التطبيق. */
public class SplashActivity extends Activity {
    private int themeSeen;

    private static final long SPLASH_MS = 5000L;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable go = new Runnable() {
        @Override public void run() {
            if (isFinishing()) return;
            try {
                startActivity(new Intent(SplashActivity.this, MainActivity.class));
            } catch (Throwable t) {
                Crash.log(SplashActivity.this, "splash", t);
            }
            finish();
        }
    };

    @Override protected void onResume() {
        super.onResume();
        // الثيم اتغيّر واحنا في الخلفية؟ نعيد بناء الشاشة عشان الألوان تبقى صح
        if (themeSeen != 0 && themeSeen != Ui.themeStamp) { themeSeen = Ui.themeStamp; recreate(); return; }
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        try { Ui.applyTheme(this); } catch (Throwable ignored) {}
        Ui.lockLtr(this);
        themeSeen = Ui.themeStamp;
        cleanCacheShared();
        FrameLayout frame = new FrameLayout(this);
        // خلفية بيضاء، والصورة الأصلية كاملة في النص — من غير أي تعديل في الصورة
        frame.setBackgroundColor(0xFFFFFFFF);

        LinearLayout col = Ui.column(this);
        col.setGravity(Gravity.CENTER);
        col.addView(Brand.picture(this, 300));

        TextView rights = Ui.muted(this, Brand.RIGHTS, 11.5f);
        rights.setGravity(Gravity.CENTER);
        Ui.margins(rights, this, 0, 18, 0, 0);
        col.addView(rights);

        TextView mail = Ui.text(this, Brand.EMAIL, 12, Ui.MUTED, false);
        mail.setGravity(Gravity.CENTER);
        Ui.margins(mail, this, 0, 4, 0, 0);
        col.addView(mail);

        frame.addView(col, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(frame);
        handler.postDelayed(go, SPLASH_MS);
    }

    @Override protected void onDestroy() {
        handler.removeCallbacks(go);
        super.onDestroy();
    }

    /**
     * تنضيف نسخ الكاش بس (cache/shared) — ممنوع يلمس أي حاجة في مجلد الملفات:
     * لا PDF مجهّز، ولا صفحات، ولا أي ملف لسه ما اترفعش.
     */
    private void cleanCacheShared() {
        try {
            java.io.File dir = new java.io.File(getCacheDir(), "shared");
            java.io.File[] kids = dir.listFiles();
            if (kids == null) return;
            int n = 0;
            long bytes = 0;
            for (java.io.File f : kids) {
                if (f == null || !f.isFile()) continue;
                long len = f.length();
                if (f.delete()) { n++; bytes += len; }
            }
            if (n > 0) Diag.log("clean", "cache/shared deleted=" + n + " bytes=" + bytes);
        } catch (Throwable t) {
            Diag.log("clean", "cache/shared fail " + t);
        }
    }
}
