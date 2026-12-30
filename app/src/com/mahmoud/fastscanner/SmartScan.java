package com.mahmoud.fastscanner;

import android.app.Activity;
import android.content.Intent;

import com.google.android.gms.common.ConnectionResult;
import com.google.android.gms.common.GoogleApiAvailability;
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions;
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning;
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult;

/**
 * «مسح ذكي» — ماسح مستندات جوجل (ML Kit Document Scanner) من خدمات جوجل بلاي.
 * الكود كله محمي: لو Play services مش موجود أو المستخدم رفض، بنرجّع رسالة والتطبيق بيكمل عادي.
 */
final class SmartScan {

    /** كود نتيجة الماسح. */
    static final int REQ = 4731;

    private SmartScan() {}

    interface Fail { void onFail(String msg); }

    /** فيه نت؟ ماسح جوجل بينزّل المكوّن من Play services أول مرة. */
    static boolean online(Activity a) {
        try {
            android.net.ConnectivityManager cm = (android.net.ConnectivityManager)
                    a.getSystemService(Activity.CONNECTIVITY_SERVICE);
            if (cm == null) return true;
            android.net.NetworkInfo ni = cm.getActiveNetworkInfo();
            return ni != null && ni.isConnected();
        } catch (Throwable t) {
            return true;
        }
    }

    static boolean available(Activity a) {
        try {
            return GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(a)
                    == ConnectionResult.SUCCESS;
        } catch (Throwable t) {
            return false;
        }
    }

    /** بيرجّع اسم الوضع اللي اشتغل فعلاً (FULL أو BASE). */
    public interface Mode { void onMode(String mode); }

    /** ماسح جوجل للفولدر: PDF فقط، صفحة واحدة، وضع FULL ولو فشل بيرجع BASE. */
    static void launchFolder(final Activity act, final Mode modeCb, final Fail onFail) {
        tryScan(act, 1, true, GmsDocumentScannerOptions.SCANNER_MODE_FULL, modeCb, onFail);
    }

    private static void tryScan(final Activity act, final int pageLimit, final boolean pdfOnly,
                                final int scannerMode, final Mode modeCb, final Fail onFail) {
        if (act == null || act.isFinishing() || act.isDestroyed()) {
            if (onFail != null) onFail.onFail("الشاشة اتقفلت — افتح الشاشة تاني");
            return;
        }
        MlKitInit.ensure(act.getApplicationContext());
        final String modeName = scannerMode == GmsDocumentScannerOptions.SCANNER_MODE_FULL ? "FULL" : "BASE";
        try {
            GmsDocumentScannerOptions.Builder b = new GmsDocumentScannerOptions.Builder()
                    .setGalleryImportAllowed(true)
                    .setPageLimit(pageLimit > 0 ? pageLimit : 1)
                    .setScannerMode(scannerMode);
            if (pdfOnly) b.setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_PDF);
            else b.setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_JPEG,
                    GmsDocumentScannerOptions.RESULT_FORMAT_PDF);
            GmsDocumentScannerOptions opts = b.build();
            GmsDocumentScanning.getClient(opts).getStartScanIntent(act)
                    .addOnSuccessListener(new com.google.android.gms.tasks.OnSuccessListener<android.content.IntentSender>() {
                        @Override public void onSuccess(android.content.IntentSender sender) {
                            try {
                                if (sender == null) {
                                    onFail.onFail("ماسح جوجل رجّع فاضي — المكوّن مش منزّل. جرّب تاني بعد ما تتأكد من النت");
                                    return;
                                }
                                act.startIntentSenderForResult(sender, REQ, null, 0, 0, 0);
                                if (modeCb != null) modeCb.onMode(modeName);
                            } catch (Throwable t) {
                                Diag.stack("smartscan", t);
                                onFail.onFail("مش قادر أفتح ماسح جوجل: " + detail(t));
                            }
                        }
                    })
                    .addOnFailureListener(new com.google.android.gms.tasks.OnFailureListener() {
                        @Override public void onFailure(Exception e) {
                            Diag.log("smartscan", "mode " + modeName + " fail: " + reason(e));
                            if (scannerMode == GmsDocumentScannerOptions.SCANNER_MODE_FULL) {
                                tryScan(act, pageLimit, pdfOnly, GmsDocumentScannerOptions.SCANNER_MODE_BASE, modeCb, onFail);
                            } else {
                                onFail.onFail(reason(e));
                            }
                        }
                    });
        } catch (Throwable t) {
            Diag.stack("smartscan", t);
            if (scannerMode == GmsDocumentScannerOptions.SCANNER_MODE_FULL) {
                tryScan(act, pageLimit, pdfOnly, GmsDocumentScannerOptions.SCANNER_MODE_BASE, modeCb, onFail);
            } else {
                onFail.onFail("ماسح جوجل مشتغلش: " + detail(t));
            }
        }
    }

    /** بيفتح ماسح جوجل ويرجّع الصفحات في onActivityResult بكود {@link #REQ}. */
    static void launch(final Activity act, final int pageLimit, final Fail onFail) {
        if (act == null) {
            if (onFail != null) onFail.onFail("مفيش شاشة مفتوحة — جرّب تاني من الرئيسية");
            return;
        }
        if (act.isFinishing() || act.isDestroyed()) {
            if (onFail != null) onFail.onFail("الشاشة اتقفلت — افتح «مسح ذكي» تاني");
            return;
        }
        // مفيش فحص مسبق: بنجرّب نفتح الماسح على طول ونعرض كود الخطأ الحقيقي لو فشل
        MlKitInit.ensure(act.getApplicationContext());
        try {
            GmsDocumentScannerOptions opts = new GmsDocumentScannerOptions.Builder()
                    .setGalleryImportAllowed(true)
                    .setPageLimit(pageLimit > 0 ? pageLimit : 30)
                    .setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_JPEG,
                            GmsDocumentScannerOptions.RESULT_FORMAT_PDF)
                    .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL)
                    .build();
            GmsDocumentScanning.getClient(opts).getStartScanIntent(act)
                    .addOnSuccessListener(new com.google.android.gms.tasks.OnSuccessListener<android.content.IntentSender>() {
                        @Override public void onSuccess(android.content.IntentSender sender) {
                            try {
                                if (sender == null) {
                                    Diag.log("smartscan", "getStartScanIntent returned null sender");
                                    onFail.onFail("ماسح جوجل رجّع فاضي — المكوّن مش منزّل. جرّب تاني بعد ما تتأكد من النت");
                                    return;
                                }
                                act.startIntentSenderForResult(sender, REQ, null, 0, 0, 0);
                            } catch (Throwable t) {
                                Diag.stack("smartscan", t);
                                onFail.onFail("مش قادر أفتح ماسح جوجل: " + detail(t)
                                        + (Diag.topFrame(t).isEmpty() ? "" : " @" + Diag.topFrame(t)));
                            }
                        }
                    })
                    .addOnFailureListener(new com.google.android.gms.tasks.OnFailureListener() {
                        @Override public void onFailure(Exception e) {
                            String m = reason(e);
                            try { Diag.stack("smartscan", e); } catch (Throwable ignored) {}
                            onFail.onFail(m);
                        }
                    });
        } catch (Throwable t) {
            Diag.stack("smartscan", t);
            onFail.onFail("ماسح جوجل مشتغلش: " + detail(t)
                    + (Diag.topFrame(t).isEmpty() ? "" : " @" + Diag.topFrame(t)));
        }
    }

    /** تفصيل تقني للخطأ (بيدخل في سجل التشخيص). */
    static String detail(Throwable e) {
        if (e == null) return "null";
        StringBuilder sb = new StringBuilder(e.getClass().getSimpleName());
        if (e.getMessage() != null && !e.getMessage().isEmpty()) sb.append(": ").append(e.getMessage());
        if (e instanceof com.google.android.gms.common.api.ApiException) {
            com.google.android.gms.common.api.ApiException ae = (com.google.android.gms.common.api.ApiException) e;
            sb.append(" status=").append(ae.getStatusCode());
            sb.append(" statusMessage=").append(ae.getStatusMessage());
        }
        if (e.getMessage() != null) sb.append(" msg=").append(e.getMessage());
        if (e.getCause() != null) sb.append(" cause=").append(e.getCause().getClass().getSimpleName());
        return sb.toString();
    }

    /** رسالة واضحة حسب سبب الفشل الحقيقي، ومعاها كود الخطأ. */
    static String reason(Throwable e) {
        if (e instanceof com.google.android.gms.common.api.ApiException) {
            com.google.android.gms.common.api.ApiException ae = (com.google.android.gms.common.api.ApiException) e;
            int code = ae.getStatusCode();
            String why;
            switch (code) {
                case 7:  why = "مشكلة نت"; break;
                case 8:  why = "خطأ داخلي في خدمات جوجل بلاي"; break;
                case 13: why = "خطأ غير معروف من خدمات جوجل بلاي"; break;
                case 17: why = "خدمات جوجل بلاي مش مربوطة/محتاجة تحديث"; break;
                case 2:  why = "نسخة خدمات جوجل بلاي قديمة"; break;
                case 3:  why = "خدمات جوجل بلاي معطّلة على الجهاز"; break;
                case 9:  why = "خدمات جوجل بلاي مش متوافقة"; break;
                default: why = "سبب غير متوقع"; break;
            }
            String sm = ae.getStatusMessage();
            return "ماسح جوجل مشتغلش — خطأ " + code + ": " + why
                    + (sm == null || sm.isEmpty() ? "" : " (" + sm + ")");
        }
        String cls = e == null ? "" : e.getClass().getSimpleName();
        String msg = e == null || e.getMessage() == null ? "" : e.getMessage();
        String all = (cls + " " + msg).toLowerCase();
        if (all.contains("notavailable") || all.contains("unavailable") || all.contains("api_not_available")) {
            return "خدمات جوجل بلاي قديمة أو الماسح مش مدعوم على الجهاز — المسح العادي شغال";
        }
        if (all.contains("network") || all.contains("connect") || all.contains("timeout")
                || all.contains("ioexception") || all.contains("download")) {
            return "مش قادر ينزّل مكوّن ماسح جوجل — اتأكد من النت وجرّب تاني";
        }
        if (all.contains("cancel")) {
            return "اتلغى المسح الذكي";
        }
        return "ماسح جوجل مشتغلش (" + (cls.isEmpty() ? "خطأ" : cls) + ") — المسح العادي شغال";
    }

    /** بيقرا نتيجة الماسح؛ null لو اتلغى أو النتيجة مش سليمة. */
    static GmsDocumentScanningResult parse(Intent data) {
        if (data == null) return null;
        try {
            return GmsDocumentScanningResult.fromActivityResultIntent(data);
        } catch (Throwable t) {
            return null;
        }
    }
}
