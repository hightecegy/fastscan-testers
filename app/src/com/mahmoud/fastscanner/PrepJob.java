package com.mahmoud.fastscanner;

import android.content.Context;

import java.util.ArrayList;
import java.util.List;

/**
 * التجهيز كوحدة واحدة عايشة بره الشاشة: الحالة والتقدم والنتايج هنا، مش في الـActivity.
 * الشاشة بتبقى مستمع (Listener)؛ لو اتقفلت الشغل بيكمّل، ولو رجعت بتتعلّق بالحالة الجاهزة.
 */
final class PrepJob {

    interface Listener {
        void progress(int i, int n, String msg);
        void done(List<FolderKit.Prepared> out, String folder, boolean canceled);
    }

    private static volatile boolean running = false;
    private static volatile int index = 0, total = 0;
    private static volatile String current = "", folder = "";
    private static volatile List<FolderKit.Prepared> results = new ArrayList<FolderKit.Prepared>();
    private static volatile Listener listener;
    private static Thread thread;

    private PrepJob() {}

    static boolean isRunning() { return running; }
    static int index() { return index; }
    static int total() { return total; }
    static String current() { return current; }
    static String folder() { return folder; }
    static List<FolderKit.Prepared> results() { return results; }

    static void setListener(Listener l) { listener = l; }
    static void clearListener(Listener l) { if (listener == l) listener = null; }

    /** يبدأ التجهيز في الخلفية. بيرجّع false لو فيه تجهيز شغال بالفعل. */
    static synchronized boolean start(final Context ctx, final String f) {
        if (running) return false;
        running = true;
        index = 0;
        total = 0;
        current = "";
        folder = f;
        results = new ArrayList<FolderKit.Prepared>();
        FolderKit.cancelPrepare = false;
        final Context app = ctx.getApplicationContext() == null ? ctx : ctx.getApplicationContext();
        PrepService.start(app, "جاري التجهيز…");
        thread = new Thread(new Runnable() {
            @Override public void run() {
                List<FolderKit.Prepared> out = new ArrayList<FolderKit.Prepared>();
                boolean canceled = false;
                // أي استثناء جوه الشغل لازم يفكّ العلم — من غير كده زرار «ابدأ» بيفضل واقف
                try {
                try {
                    out = FolderKit.prepare(app, f, new FolderKit.Progress() {
                        @Override public void step(int i, int n, String msg) {
                            index = i;
                            total = n;
                            current = msg == null ? "" : msg;
                            PrepService.update(app, "جاري التجهيز — " + i + " من " + n
                                    + (current.isEmpty() ? "" : " — " + current), i, n);
                            Listener l = listener;
                            if (l != null) {
                                try { l.progress(i, n, current); } catch (Throwable ignored) {}
                            }
                        }
                    });
                } catch (Throwable t) {
                    Diag.log("prep", "prepare fail " + t);
                }
                canceled = FolderKit.cancelPrepare;
                // تنظيف _orig بعد التجهيز (نفس اللي كان في الشاشة)
                try {
                    java.util.Set<String> up = DecDup.uploadedNumbers(app);
                    int gone = FolderKit.cleanOrigAfterUpload(app, f, out, up);
                    if (gone > 0) Diag.log("clean", "orig deleted total=" + gone + " folder=" + f);
                } catch (Throwable t) {
                    Diag.log("clean", "orig cleanup fail " + t);
                }
                int ok = 0, rev = 0;
                for (FolderKit.Prepared p : out) {
                    if ("جاهز".equals(p.state)) ok++; else rev++;
                }
                results = out;
                String summary = (canceled ? "اتلغى التجهيز — " : "خلص التجهيز — ")
                        + ok + " جاهز · " + rev + " محتاج مراجعة (" + out.size() + " ملف)";
                Diag.log("prep", "done canceled=" + canceled + " files=" + out.size());
                Listener l = listener;
                PrepService.finish(app, summary, l == null);
                if (l != null) {
                    try { l.done(out, f, canceled); } catch (Throwable ignored) {}
                }
                } catch (Throwable t) {
                    Diag.log("prep", "job crashed " + t);
                } finally {
                    running = false;
                    FolderKit.cancelPrepare = false;
                    Diag.log("prep", "job thread exit running=false");
                }
            }
        }, "prep-job");
        thread.start();
        return true;
    }

    /** إلغاء التجهيز من الإشعار أو من الشاشة. */
    static void cancel(Context c) {
        FolderKit.cancelPrepare = true;
        try {
            if (c != null) PrepService.update(c, "بيلغي التجهيز…", index, total);
        } catch (Throwable ignored) {}
    }
}
