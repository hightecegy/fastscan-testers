package com.mahmoud.fastscanner;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** زرار «إلغاء» اللي في إشعار التجهيز. */
public class PrepCancelReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent i) {
        try {
            Diag.log("prep", "cancel from notification");
            PrepJob.cancel(c);
        } catch (Throwable ignored) {}
    }
}
