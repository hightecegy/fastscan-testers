package com.mahmoud.fastscanner;

import android.app.Activity;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.List;

/** بيدخل صفحات ماسح جوجل في مستند جديد جوه سكانك (نفس مجلد الترقيم الافتراضي). */
final class SmartImport {

    private SmartImport() {}

    interface Callback { void done(String docId, int pages); }

    static void run(final Activity ctx, final GmsDocumentScanningResult res,
                    final String name, final String folder, final Callback cb) {
        new Thread(new Runnable() {
            @Override public void run() {
                Store.Doc doc = Store.createDoc(ctx, name, folder);
                int ok = 0;
                List<GmsDocumentScanningResult.Page> pages = res == null ? null : res.getPages();
                if (pages != null) {
                    for (int i = 0; i < pages.size(); i++) {
                        Uri u = pages.get(i).getImageUri();
                        Bitmap bmp = null;
                        try {
                            InputStream in = ctx.getContentResolver().openInputStream(u);
                            if (in != null) {
                                byte[] bytes = readAll(in);
                                bmp = Img.decodeBytes(bytes, 3250);
                            }
                        } catch (Throwable t) {
                            Crash.log(ctx, "smartImportRead", t);
                        }
                        if (bmp == null) continue;
                        String pid = "g" + System.currentTimeMillis() + "_" + i;
                        try {
                            Img.saveJpeg(bmp, Store.procFile(ctx, doc.id, pid), 92);
                            doc.pages.add(pid);
                            ok++;
                        } catch (Throwable t) {
                            Crash.log(ctx, "smartImportSave", t);
                        }
                        try { bmp.recycle(); } catch (Throwable ignored) {}
                    }
                }
                doc.modified = System.currentTimeMillis();
                final int done = ok;
                final String docId = doc.id;
                if (done > 0) {
                    Store.save(ctx, doc);
                } else {
                    Store.deleteDoc(ctx, docId);
                }
                new Handler(Looper.getMainLooper()).post(new Runnable() {
                    @Override public void run() { cb.done(docId, done); }
                });
            }
        }).start();
    }

    private static byte[] readAll(InputStream in) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        int n;
        while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
        in.close();
        return bos.toByteArray();
    }
}
