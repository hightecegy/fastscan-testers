package com.mahmoud.fastscanner;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;

/** مشاركة السجل بضغطة (share sheet) أو نسخه — من غير أي بيانات مرضى. */
public final class ErrShare {

    private ErrShare() {}

    public static void share(Activity a) {
        try {
            Intent i = new Intent(Intent.ACTION_SEND);
            i.setType("text/plain");
            i.putExtra(Intent.EXTRA_SUBJECT, "Scanak log");
            i.putExtra(Intent.EXTRA_TEXT, Diag.safeDump(a));
            a.startActivity(Intent.createChooser(i, "إرسال السجل"));
        } catch (Throwable t) {
            Diag.log("errshare", "share fail " + t);
        }
    }

    public static void copy(Activity a) {
        try {
            ClipboardManager cm = (ClipboardManager) a.getSystemService(Context.CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText("Scanak log", Diag.safeDump(a)));
            android.widget.Toast.makeText(a, "اتنسخ السجل", android.widget.Toast.LENGTH_SHORT).show();
        } catch (Throwable t) {
            Diag.log("errshare", "copy fail " + t);
        }
    }
}
