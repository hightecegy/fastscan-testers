package com.mahmoud.fastscanner;

import android.content.Context;

/**
 * تهيئة ML Kit يدويًا.
 * سبب وجودها: بيلدنا بيكتب المانيفست بإيده ومش بيدمج مانيفستات الـAAR، فالـcontent provider
 * (com.google.mlkit.common.internal.MlKitInitProvider) اللي بيشغّل التهيئة تلقائيًا لازم يتسجل،
 * وبرضه بننادي MlKit.initialize() صراحةً كضمان — من غيرها أي استخدام بيرمي
 * IllegalStateException: MlKitContext has not been initialized.
 */
final class MlKitInit {

    private static boolean done;

    private MlKitInit() {}

    static synchronized void ensure(Context ctx) {
        if (done || ctx == null) return;
        try {
            com.google.mlkit.common.MlKit.initialize(ctx.getApplicationContext());
            done = true;
            Diag.log("mlkit", "init ok");
        } catch (Throwable t) {
            String m = t.getMessage() == null ? "" : t.getMessage();
            // «already initialized» = الـprovider سبقنا ونجح — دي مش فشل
            if (m.toLowerCase().contains("already initialized")) {
                done = true;
                Diag.log("mlkit", "init ok (provider)");
            } else {
                Diag.log("mlkit", "init failed: " + t.getClass().getSimpleName()
                        + (m.isEmpty() ? "" : ": " + m));
            }
        }
    }
}
