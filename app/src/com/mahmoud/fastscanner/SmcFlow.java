package com.mahmoud.fastscanner;

import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.webkit.ValueCallback;
import android.webkit.WebView;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * تسلسل الإدخال في smc.smcegy.com لكل ملف PDF في الفولدر.
 * الافتراضي: يقف قبل «حفظ» ويستنى ضغطة «احفظ الكل» مرة واحدة للدفعة.
 * أي خطوة مش موجودة = الملف يتوقف وحالته «محتاج مراجعة» مع السبب.
 */
public class SmcFlow {

    public static final int STEP_COUNT = 15;

    public static final class Item {
        public String docId = "";
        public String name = "";
        public String number = "";
        public String invoice = "";
        public String path = "";
        public String uri = "";
        public String patient = "";
        public String state = "لسه";
        public String stopAt = "";
        public String siteMsg = "";
        public boolean rowMade = false;      // الصف اتعمل على الموقع؟
        public boolean fileIn = false;       // الملف اتحط في الصف؟
        public boolean hadFile = false;      // الصف كان فيه ملف من قبل (من محاولة سابقة)؟
        public int rowNo = 0;                // رقم الصف اللي استخدمناه (1-based)
        public int emptyRows = 0;            // كام صف فاضي كان متاح
        public boolean addClicked = false;   // «اضافة فاتورة» اتدست مرة واحدة في التشغيل ده
        public String afterUpload = "";      // الخطوة اللي بعد الرفع ونتيجتها
        public boolean sent = false;         // إرسال الفواتير اتداس؟
        public boolean saved = false;        // حفظ اتداس؟
        public boolean closed = false;       // القرار اتقفل/اتأكد؟
        public final List<String> okSteps = new ArrayList<String>();
    }

    public interface Ui {
        void log(String line);
        void progress(String line);
        void finished(String summary);
        void saveReady(boolean show);
    }

    private static final SmcFlow I = new SmcFlow();
    public static SmcFlow get() { return I; }

    private final Handler h = new Handler(Looper.getMainLooper());
    private final List<Item> items = new ArrayList<Item>();
    private WebView web;
    private Ui ui;
    private int idx = 0;
    /** نقطة رفع المرفقات في الموقع — نفس اللي صفحة الفواتير بتستخدمها. */
    /** شاشة البحث اللي فيها #decreeID و#searchBtn — بنرجع لها قبل كل ملف. */
    private static final String SEARCH_URL = "https://smc.smcegy.com/smc/Decrees";

    private static final String UPLOAD_URL =
            "https://smc.smcegy.com/smc/HospDecreeReceipts/UploadReceiptsAttachment";

    /** توقيت كل ملف (بداية/نهاية) — للوج. */
    private long itemStartMs = 0;
    private long runStartMs = 0;
    private int step = 0;
    private int tries = 0;
    private int tries2 = 0;
    private boolean tapTried = false;
    private boolean postSubmit = false;   // بعد submit ناجح: نعيد الدخول للشاشة ونتأكد بس
    private int gateStep = -1;
    private int gateTries = 0;
    private boolean running = false;
    private String decisionUrl = "";
    private boolean paused = false;
    private int skippedCount = 0;

    // ---------------- توقيت السرعة: مراقبة الشرط بدل الانتظار الثابت ----------------
    /** فاصل المراقبة بين خطوتين: بنكمّل أول ما الشرط يتحقق (بدل 0.9 ث لكل خطوة). */
    private int pollDelay() { return tries <= 2 ? 90 : (tries <= 6 ? 150 : 250); }
    /** فاصل مراقبة البوابة (شرط الصفحة) — يزيد شوية كل ما الشرط يتأخر. */
    private int gateDelay() {
        return gateTries <= 2 ? 90 : (gateTries <= 6 ? 150 : (gateTries <= 12 ? 300 : 600));
    }
    /** إعادة المحاولة بفواصل متزايدة (100ms وبتتضاعف) بدل 20 محاولة ثابتة كل 0.9 ث. */
    private static int retryDelay(int t) {
        int d = (int) (100 * Math.pow(1.45, Math.max(0, t - 1)));
        return Math.min(1500, Math.max(90, d));
    }
    private android.content.Context appCtx;
    private boolean autoSave = true;
    /** القرار اللي الموقع بيقول عليه منتهي: نجرّب نرفع فيه برضه (افتراضي: لأ). */
    private boolean retryClosed = false;
    /** قفل إضاءة الشاشة أثناء الرفع/الحفظ. */
    private boolean keepAwake = false;
    /** كام مرة دُس «إرسال الفواتير» للملف الحالي. */
    private int sendTries = 0;
    /** أسماء الملفات اللي كانت في الصف قبل الرفع (للمقارنة بعد reload). */
    private String beforeFiles = "";
    private int uploadTries = 0;
    private boolean changeRetried = false;
    /** آخر لحظة حصل فيها تقدم — للمراقب اللي بيمنع وقف الدفعة. */
    private long lastProgress = 0;
    /** آخر لحظة اتغيرت فيها الخطوة — لمراقب الوقوف الساكت (رد الـJS اللي بيضيع وقت التنقل). */
    private long stepAt = 0;
    private int stepAtNo = -1;
    private int stepAtIdx = -1;
    /** كام مرة أعدنا نفس الضغطة لأنها مالهاش أثر. */
    private int clickRetries = 0;
    /** كام مرة رجعنا لشاشة البحث في الملف الحالي. */
    private int navRetries = 0;
    // ---- قياس زمن كل مرحلة في الملف (للمقارنة مع 455) ----
    private long tSearch = 0, tDecree = 0, tInv = 0, tRow = 0, tUp = 0, tSent = 0, tSaved = 0;
    /** الصفحة اتأكد إنها محمّلة قبل أول خطوة. */
    private boolean pageOk = false;
    private int pageTries = 0;
    private boolean pageRetried = false;
    private int nullRetries = 0;
    private boolean nullLogged = false;
    /** رقم الجيل: بيتزوّد مع كل ملف — أي سلسلة انتظار من ملف قديم بتقف لوحدها. */
    private int gen = 0;
    /** الملف اتأكد إنه في الصف — سلسلة الانتظار تقف. */
    /** نسخة تشخيص: تسجيل زيادة بس، من غير أي تغيير في السلوك. */
    private final Runnable watchdog = new Runnable() {
        @Override public void run() {
            if (!running) return;
            try {
                // وقوف ساكت: مفيش أي حركة في الصفحة ولا تغيير في الخطوة → وقفة واضحة مش صمت.
                // السقف 35 ث للخطوات العادية و60 ث لخطوتي الرفع (9 و10) — الرفع بياخد وقت أطول على نت ضعيف.
                if (!paused && stepAt > 0) {
                    final int s0 = step;
                    final Item it0 = cur();
                    final long cap = (s0 == 9 || s0 == 10) ? 60000L : 35000L;
                    if (System.currentTimeMillis() - stepAt > cap) {
                        pageQuiet(new CB() {
                            @Override public void got(String v) {
                                if (!running || paused) return;
                                long quiet = -1;
                                try { quiet = Long.parseLong(v == null ? "" : v.trim()); } catch (Throwable ignored) {}
                                // أي حركة في الصفحة (DOM اتغيّر أو مؤشر تحميل) = فيه تقدم فعلي → نصفر العدّاد
                                if (quiet >= 0 && quiet < 20000) {
                                    stepAt = System.currentTimeMillis();
                                    Diag.log("smcflow", "watchdog: الصفحة بتتحرك quiet=" + quiet
                                            + "ms — العدّاد اتصفّر · step=" + s0);
                                    return;
                                }
                                if (it0 == null || idx >= items.size() || items.get(idx) != it0) return;
                                String why = "وقف من غير استجابة " + (cap / 1000) + " ث عند «" + stepName(s0) + "»";
                                it0.siteMsg = why;
                                stopItem(why + " — اتخطى عشان الدفعة تكمّل");
                            }
                        });
                    }
                }
                if (!paused && lastProgress > 0 && System.currentTimeMillis() - lastProgress > 60000) {
                    Item it = cur();
                    if (it != null) {
                        it.state = "محتاج مراجعة";
                        it.stopAt = "واقف من غير تقدم — اتخطى عشان الدفعة تكمّل";
                        log("الملف " + it.name + " واقف من غير تقدم — بتخطاه وأكمل");
                        lastProgress = System.currentTimeMillis();
                        nextItem();
                    }
                }
            } catch (Throwable ignored) {}
            h.postDelayed(watchdog, 15000);
        }
    };
    /** كام مللي عدّوا من آخر حركة في الصفحة؟ (-1 = مش معروف). بيأرّم المراقب لو مش شغال. */
    private void pageQuiet(final CB cb) {
        if (web == null) { cb.got("-1"); return; }
        try {
            web.evaluateJavascript("(function(){try{if(window.__skArm)window.__skArm();"
                    + "return String(window.__skQuiet?window.__skQuiet():-1);}catch(e){return '-1';}})()",
                new ValueCallback<String>() {
                    @Override public void onReceiveValue(String v) { cb.got(unquote(v)); }
                });
        } catch (Throwable t) { cb.got("-1"); }
    }

    private boolean waitingSave = false;
    /** تحضير ملف الرفع اتعمل للملف الحالي (بيشتغل في ثريد خلفي — مرة واحدة للملف). */
    private boolean prepRan = false;
    private Uri pendingUri = null;
    private boolean fileDelivered = false;
    private String pendingName = "";
    private long pendingSize = 0;
    private byte[] pendingBytes = null;
    private String pendingFilePath = null;

    public void attach(WebView w, Ui u) {
        web = w; ui = u;
        if (keepAwake) applyAwake(true);   // لو التسلسل بدأ قبل ما الويب فيو يتوصل
    }
    public void detach(WebView w) { if (web == w) { web = null; } keepAwake(false); }

    /** الشاشة تفضل صاحية طول الرفع لحد ما الحفظ يرجع (أو العملية تخلص/تتوقف). */
    private void keepAwake(boolean on) {
        if (keepAwake == on) return;
        keepAwake = on;
        applyAwake(on);
        log(on ? "الشاشة مش هتقفل لحد ما العملية تخلص" : "سمحت للشاشة تقفل تاني");
    }

    private void applyAwake(boolean on) {
        try {
            if (web != null) web.setKeepScreenOn(on);
        } catch (Throwable ignored) {}
        try {
            android.content.Context c = web != null ? web.getContext() : null;
            if (c instanceof android.app.Activity) {
                android.view.Window w = ((android.app.Activity) c).getWindow();
                if (w != null) {
                    if (on) w.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                    else w.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                }
            }
        } catch (Throwable ignored) {}
    }
    public void setItems(List<Item> it) {
        items.clear();
        items.addAll(it);
        idx = 0; step = 0; tries = 0;
    }

    public boolean isRunning() { return running; }
    public boolean isPaused() { return paused; }
    public List<Item> items() { return items; }
    public boolean isAutoSave() { return autoSave; }
    public void setAutoSave(boolean v) { autoSave = v; }

    /** عدد الملفات اللي المستخدم مش مختارها (بتتخطى خالص). */
    public void setSkipped(int n) { skippedCount = n; }

    public void setContext(android.content.Context c) { appCtx = c; }

    /** آخر URL اتأكدنا إنه شاشة قرار — بنرجع له قبل كل ملف. */
    public void setDecisionUrl(String u) {
        if (u == null || u.isEmpty()) return;
        decisionUrl = u;
        try { if (appCtx != null) Store.prefs(appCtx).edit().putString("smcDecisionUrl", u).apply(); } catch (Throwable ignored) {}
    }

    public String decisionUrl() {
        if (decisionUrl != null && !decisionUrl.isEmpty()) return decisionUrl;
        try {
            if (appCtx != null) decisionUrl = Store.prefs(appCtx).getString("smcDecisionUrl", "");
        } catch (Throwable ignored) {}
        return decisionUrl == null ? "" : decisionUrl;
    }

    /** سياق آمن — مستحيل يرجع null: الـContext المحقون أولًا، وبعده الـUi. */
    private android.content.Context ctx() {
        if (appCtx != null) return appCtx;
        if (ui instanceof android.content.Context) return (android.content.Context) ui;
        return null;
    }

    /** يشيل ملف من الدفعة الحالية (لو اتحذف من الفولدر) عشان ميفضلش صف يتيم. */
    public void dropDoc(String docId) {
        if (docId == null || docId.isEmpty()) return;
        for (int i = items.size() - 1; i >= 0; i--) {
            if (docId.equals(items.get(i).docId)) items.remove(i);
        }
        if (idx > items.size()) idx = items.size();
    }

    /** مسار الملف الحقيقي اللي بيتسلّم (file://) — أو null لو مش موجود. */
    public String pendingFilePath() { return pendingFilePath; }

    /** يستدعى من onShowFileChooser: بيرجّع الملف المطلوب لو التسلسل شغال. */
    public Uri takePendingUri() {
        if (!running || pendingUri == null) return null;
        Uri u = pendingUri;
        fileDelivered = true;
        String nm = pendingName.isEmpty() ? Uri.decode(shortName(u.toString())) : pendingName;
        log("رفع الملف تلقائيًا: " + nm + " · " + pendingSize + " بايت");
        if (web != null) {
            try {
                web.evaluateJavascript("window.__skFileName=" + jsStr(nm)
                        + ";window.__skFileSize=" + jsStr(pendingSize > 0 ? String.valueOf(pendingSize) : "")
                        + ";window.__skUploadOk=false;", null);
            } catch (Throwable t) { log("تعذر تسجيل اسم الملف في الصفحة: " + t); }
        }
        return u;
    }

    /** رسالة تنبيه من الموقع (alert) — بتوقف الملف برسالة الموقع نفسه. */
    public void onJsAlert(String msg) {
        if (!running || msg == null) return;
        String m = msg.replace("\n", " ").trim();
        log("الموقع قال: " + m);
        Item it = cur();
        it.siteMsg = m;
        if (m.contains("لا يمكن") || m.contains("لابد") || m.contains("يجب") || m.contains("خطأ")
                || m.contains("غير") || m.contains("مسجل")) {
            stopItem("الموقع رفض: " + m);
        }
    }

    public void stop() {
        running = false;
        paused = false;
        waitingSave = false;
        keepAwake(false);
        SmcRunService.stop(appCtx);
        pendingUri = null;
        if (ui != null) ui.saveReady(false);
        log("اتوقف التسلسل بأمر الدكتور");
    }

    /** ضغطة واحدة: احفظ الملف الواقف وكمّل الباقي بالحفظ التلقائي. */
    public void saveAll() {
        if (!running) return;
        autoSave = true;
        if (waitingSave) { waitingSave = false; paused = false; }
        if (ui != null) ui.saveReady(false);
        log("«احفظ الكل» — هحفظ الملف ده والباقي بالترتيب");
        h.postDelayed(stepRunnable, 200);
    }

    public void resume() {
        if (!running) return;
        paused = false;
        log("كمّل من مكانه");
        h.postDelayed(stepRunnable, 200);
    }

    public void start() {
        if (items.isEmpty()) { log("مفيش ملفات"); return; }
        running = true; paused = false; idx = 0; step = 0; tries = 0; gateStep = -1; sendTries = 0;
        try { retryClosed = Store.prefs(appCtx).getBoolean("retryClosed", true); } catch (Throwable ignored) {}
        keepAwake(true);
        try { if (web != null) web.resumeTimers(); } catch (Throwable ignored) {}
        SmcRunService.start(appCtx, "بترفع " + items.size() + " ملف — شغّال في الخلفية");

        preflight();
        try { h.removeCallbacks(watchdog); h.postDelayed(watchdog, 5000); } catch (Throwable ignored) {}
        runStartMs = System.currentTimeMillis();
        itemStartMs = runStartMs;
        log("بدء التسلسل — " + items.size() + " ملف · "
                + (autoSave ? "حفظ تلقائي لكل ملف" : "هيقف قبل «حفظ» لحد ما تدوس «احفظ الكل»")
                + (retryClosed ? " · هيجرّب يرفع في القرار المنتهي" : ""));
        h.postDelayed(stepRunnable, 200);
    }

    // ---------------- الدخول ----------------

    private static final String LOGIN_CHECK =
        "var u=document.getElementById('username');var p=document.getElementById('password');" +
        "if(u&&p&&__vis(u))return 'login';return 'in';";

    /** قبل أي ملف: هل إحنا داخلين؟ ولو لأ، فيه بيانات محفوظة؟ */
    private void preflight() {
        eval(LOGIN_CHECK, new CB() {
            @Override public void got(String v) {
                if (!v.startsWith("login")) { log("الجلسة شغالة — داخل الموقع"); return; }
                if (!SecurePrefs.has(ctx())) {
                    log("صفحة الدخول ظاهرة ومفيش بيانات محفوظة");
                    running = false;
                    if (ui != null) ui.finished("سجّل الدخول في المتصفح مرة واحدة وبعدها ابدأ.\n"
                            + "(لو عايز التطبيق يدخل لوحده: من قائمة المتصفح → بيانات دخول المجالس)");
                    return;
                }
                log("صفحة الدخول ظاهرة — بجرب البيانات المحفوظة");
                String u = SecurePrefs.get(ctx(), "smcUser");
                String p = SecurePrefs.get(ctx(), "smcPass");
                eval(loginJs(u, p), new CB() {
                    @Override public void got(String r) {
                        if (r.startsWith("ok")) { log("دخلت بالبيانات المحفوظة"); h.postDelayed(stepRunnable, 250); }
                        else {
                            log("الدخول فشل: " + r);
                            running = false;
                            if (ui != null) ui.finished("الدخول بالبيانات المحفوظة فشل — سجّل الدخول بنفسك في المتصفح وبعدها ابدأ.");
                        }
                    }
                });
            }
        });
    }

    private static String loginJs(String user, String pass) {
        String u = user.replace("\"", "").replace("'", "");
        String p = pass.replace("\"", "").replace("'", "");
        return "var u=document.getElementById('username');var pw=document.getElementById('password');" +
               "if(!u||!pw)return 'ok::مش محتاج';" +
               "__set(u,'" + u + "');__set(pw,'" + p + "');" +
               "var f=u.form;var b=null;" +
               "if(f){var ins=f.querySelectorAll('input[type=submit],button');for(var i=0;i<ins.length;i++){if(__vis(ins[i])){b=ins[i];break;}}}" +
               "if(!b){b=__findBtn(['دخول','تسجيل الدخول']);}" +
               "if(!b)return 'missing::مفيش زرار دخول';" +
               "__click(b);return 'ok::دخلت';";
    }

    // ---------------- المحرك ----------------

    private final Runnable stepRunnable = new Runnable() {
        @Override public void run() { runStep(); }
    };

    private final Runnable gateRunnable = new Runnable() {
        @Override public void run() { runGate(); }
    };

    private Item cur() { return items.get(idx); }

    private void runStep() {
        if (!running || paused || web == null) return;
        if (idx >= items.size()) { finishAll(); return; }
        if (step != stepAtNo || idx != stepAtIdx) { stepAtNo = step; stepAtIdx = idx; stepAt = System.currentTimeMillis(); }
        lastProgress = System.currentTimeMillis();
        final Item it = cur();
        if (step == 0 && !prepRan) {
            it.okSteps.clear(); it.stopAt = ""; it.state = "شغال"; tapTried = false;
            prepRan = true;
            // تحضير الملف (نسخ + قراءة) في ثريد خلفي: كان بيقفل الثريد الرئيسي فيمنع الـJS
            // من الرد، فيستنى سلم الإعادة 2+4+8 ث (≈15 ث) على كل ملف.
            final Item it0 = it;
            final int gen0 = gen;
            Diag.log("smcflow", "prep start (bg) name=" + it0.name);
            new Thread(new Runnable() {
                @Override public void run() {
                    try { prepareUpload(it0); } catch (Throwable t) { Diag.log("smcflow", "prep fail " + t); }
                    h.post(new Runnable() {
                        @Override public void run() {
                            if (!running || paused || gen != gen0) return;
                            // ممنوع أي بناء PDF جوه الدفعة: الملف اللي محتاج بناء بيتخطى فورًا
                            if (it0.stopAt != null && !it0.stopAt.isEmpty()) {
                                it0.state = "محتاج بناء";
                                log("تخطي: " + it0.name + " — " + it0.stopAt);
                                Diag.log("smcflow", "skip needs-build name=" + it0.name + " path=" + it0.path);
                                nextItem();
                                return;
                            }
                            Diag.log("smcflow", "prep done (bg) name=" + it0.name);
                            runStep();
                        }
                    });
                }
            }, "prep-upload").start();
            return;
        }
        if (step == 13 && !autoSave) {
            // التبديل «اسألني قبل الحفظ» مفتوح: نقف قبل #btn_save لحد «احفظ الكل»
            waitingSave = true;
            paused = true;
            cur().afterUpload = "مستني «احفظ الكل» منك (وضع السؤال)";
            log("واقف قبل «حفظ» النهائي — " + cur().name + " جاهز. دوس «احفظ الكل».");
            if (ui != null) ui.saveReady(true);
            return;
        }
        if (step >= STEP_COUNT) {
            it.state = "تم";
            it.stopAt = "";
            try { DecDup.markUploaded(appCtx, it.docId); } catch (Throwable ignored) {}
            log("خلص: " + it.name + " — تم الحفظ");
            nextItem();
            return;
        }
        final int s = step;
        String body = jsFor(s, it);
        if (body == null) { stopItem("خطوة غير معروفة"); return; }
        // خطوات القراءة/الكتابة: لو الصفحة ما ردتش (رد ضايع وقت التنقل) بتتعاد لوحدها.
        // خطوات الضغط: مفيش إعادة (ممنوع ضغط مكرر) — بتحرسها المهلة القصوى (watchdog).
        evalRetry(body, new CB() {
            @Override public void got(String v) {
                if (!running || paused) return;
                handle(s, v, it);
            }
        }, 0, isClickStep(s) ? 0 : 3);
    }

    /** خطوات الضغط — ممنوع تتكرر لوحدها. */
    private static boolean isClickStep(int s) {
        return s == 1 || s == 4 || s == 7 || s == 11 || s == 13;
    }

    private void handle(int s, String v, Item it) {
        String kind = v;
        String val = "";
        int c = v.indexOf("::");
        if (c >= 0) { kind = v.substring(0, c); val = v.substring(c + 2); }
        boolean retryable = kind.equals("missing") || kind.equals("err");

        if (kind.equals("ok") && s == 0) tSearch = System.currentTimeMillis();
        if (kind.equals("ok") && s == 11) tSent = System.currentTimeMillis();
        if (kind.equals("ok") && s == 13) tSaved = System.currentTimeMillis();
        if (kind.equals("ok") && s == 11) it.sent = true;
        if (kind.equals("ok") && s == 11) log("ضغط «إرسال الفواتير»: " + val);
        if (kind.equals("ok") && s == 13) {
            it.saved = true;
            log("ضغط «حفظ»: " + val);
            h.postDelayed(new Runnable() {
                @Override public void run() {
                    if (web == null) return;
                    eval("var t=(document.title||'');var b=__clean((document.body&&document.body.innerText)||'').slice(0,220);"
                            + "return 'ok::العنوان: '+t+' · الصفحة: '+location.href.slice(-50)+' · الظاهر: '+b;", new CB() {
                        @Override public void got(String after) { log("بعد «حفظ»: " + after); }
                    });
                }
            }, 1800);
        }
        if (kind.equals("ok") && s == 14) it.closed = true;
        if (s >= 11 && s <= 14) {
            it.afterUpload = stepName(s) + ": " + (kind.equals("ok") ? "تمام" : (kind + " " + val));
            Diag.log("smcflow", "AFTER " + it.name + " :: " + it.afterUpload);
        }
        if (kind.equals("ok") && s == 7) {
            it.rowMade = true;
            parseRowInfo(it, val);
            Diag.log("smcflow", "ROW made for " + it.name + " row=" + it.rowNo + "/" + it.emptyRows);
        }
        if (kind.equals("ok") && s == 8) {
            log("القرار " + it.name + ": " + val);
            it.okSteps.add(stepName(s));
            uploadNow(it);   // مفيش خطوات بعد كده — النتيجة من الرد نفسه
            return;
        }

        // «اضافة فاتورة» مسموح تتdس مرة واحدة بس لكل عنصر في نفس التشغيل
        if (kind.equals("addclick")) {
            it.siteMsg = val;
            if (it.addClicked) {
                stopItem("«اضافة فاتورة» اتدست قبل كده في نفس التشغيل — مش هعيد الضغط");
                return;
            }
            it.addClicked = true;
            it.rowMade = true;
            tries++;
            log("«اضافة فاتورة» اتدست مرة واحدة — مستني الصف (" + val + ")");
            if (tries > 3) { stopItem("الصف الجديد مش بيظهر بعد «اضافة فاتورة» — مش هعيد الضغط"); return; }
            h.postDelayed(stepRunnable, pollDelay());
            return;
        }

        if (kind.equals("renav")) {
            if (navRetries >= 2) {
                stopItem("مش لاقي شاشة البحث (#decreeID) — وقفت");
                return;
            }
            navRetries++;
            log("مش على شاشة البحث — رجوع لصفحة القرارات (" + navRetries + "/2) · " + val);
            gotoSearchPage();
            return;
        }
        if (retryable && s == 0 && tries >= 12) {
            log("الصفحة الحالية مش شاشة قرار — #decreeID مش موجود. افتح قرار من الموقع الأول (الشاشة: "
                    + val + ")");
            stopItem("وقفت: مش على شاشة القرار (#decreeID مش موجود)");
            return;
        }
        // خطوة 9 (تأكيد الرفع): قراءة بس، وبعدد محاولات قصير — وممنوع إعادة الرفع بعدها
        int maxTries = (s == 1) ? 16 : 20;
        if (retryable && tries < maxTries) {
            tries++;
            if (tries == 1 || (s == 1 && (tries == 8 || tries == 15)))
                log("خطوة " + (s + 1) + " (" + stepName(s) + "): لسه — بجرب تاني (" + tries + "/" + maxTries + ") " + val);
            h.postDelayed(stepRunnable, retryDelay(tries));
            return;
        }
        if (retryable) {
            it.siteMsg = val;
            if (s == 1) {
                stopItem("القرار " + it.number + " مش ظاهر في نتيجة البحث بعد " + maxTries + " قراءة (~15 ثانية)");
                return;
            }
            stopItem("وقفت عند «" + stepName(s) + "» — العنصر مش موجود (" + val + ")");
            return;
        }
        if (kind.equals("mismatch")) {
            String mv = val == null ? "" : val;
            it.siteMsg = mv;
            if (mv.contains("مغلق") || mv.contains("منتهي") || mv.contains("مش موجود")
                    || mv.contains("مكرر") || mv.contains("الجلسة") || mv.contains("الصفحة الرئيسية")
                    || mv.contains("شاشة القرار") || mv.contains("معطّل")
                    || mv.contains("صف جديد") || mv.contains("صف فيه ملف")
                    || mv.contains("أكتر من صف")) {
                stopItem(mv);
                return;
            }
            String fileNum = normNum(it.number);
            String pageNum = normNum(mv);
            boolean eq = !fileNum.isEmpty() && fileNum.equals(pageNum);
            Diag.log("smcflow", "match: file=\"" + it.number + "\" page=\"" + mv + "\" equal=" + eq);
            if (!eq) {
                // معلومة داخلية بس: نكمل برقم الملف اللي اتأكد
                Diag.log("smcflow", "reread: file=" + fileNum + " page=" + pageNum + " → using file");
            }
            // نكمل عادي — مفيش رسالة للمستخدم عن المقارنة الداخلية
            it.okSteps.add(stepName(s));
            step = s + 1;
            tries = 0;
            h.postDelayed(stepRunnable, pollDelay());
            return;
        }
        if (kind.equals("warn")) log("تحذير: " + val);
        else if (val.length() > 0) log("خطوة " + (s + 1) + " " + stepName(s) + ": " + val);
        else log("خطوة " + (s + 1) + " " + stepName(s) + ": تمام");
        it.okSteps.add(stepName(s));

        // بعد اختيار الصف: نجهّز عدّاد الملف ونكمّل للمسة الحقيقية على حقل الملف
        if (s == 7) {
            fileDelivered = false;
            tries = 0;
        }


        // خطوة 2: الرابط اللي فتحناه في نفس التاب
        if (s == 2 && val.startsWith("/")) {
            final String url = "https://smc.smcegy.com" + val;
            log("فتح صفحة القرار: " + url);
            if (web != null) { try { web.loadUrl(url); } catch (Throwable ignored) {} }
            step = 3; tries = 0; gateStep = -1;
            h.postDelayed(stepRunnable, 120);
            return;
        }
        // خطوة 3: اسم المريض من صفحة القرار
        if (s == 3 && val.indexOf('|') > 0) {
            String nm = val.substring(val.indexOf('|') + 1).trim();
            if (!nm.isEmpty()) it.patient = nm;
        }

        if (gateFor(s, it) != null) {
            gateStep = s;
            gateTries = 0;
            h.postDelayed(gateRunnable, 700);
            return;
        }
        step = s + 1;
        tries = 0;
        // قبل أي ضغطة: 0.9 ث زي 455 بالحرف — الضغطة البدري بتروح على الفاضي
        boolean nextClick = (step == 1 || step == 4 || step == 7 || step == 11 || step == 13);
        h.postDelayed(stepRunnable, nextClick ? 900 : pollDelay());
    }

    /** رجوع لشاشة البحث (#decreeID) وإعادة الخطوة 0 من الأول. */
    private void gotoSearchPage() {
        gateStep = -1;
        step = 0;
        tries = 0;
        clickRetries = 0;
        gateTries = 0;
        try { if (web != null) web.loadUrl(SEARCH_URL); } catch (Throwable ignored) {}
        h.postDelayed(stepRunnable, 1200);
    }

    /** بوابة: الخطوة اللي بعدها مش بتشتغل غير لما الشرط يتحقق فعليًا في الصفحة. */
    private void runGate() {
        if (!running || paused || web == null || gateStep < 0) return;
        final int gs = gateStep;
        String g = gateFor(gs, cur());
        if (g == null) { gateStep = -1; step = gs + 1; tries = 0; h.postDelayed(stepRunnable, pollDelay()); return; }
        evalRetry(g, new CB() {
            @Override public void got(String v) {
                if (!running || paused) return;
                if (v.startsWith("ok")) {
                    String extra = v.length() > 2 ? v.substring(2).replaceFirst("^::", "") : "";
                    log("تأكيد: " + gateName(gs) + (extra.isEmpty() ? "" : " — " + extra));
                    if (gs == 2) tDecree = System.currentTimeMillis();
                    if (gs == 4) tInv = System.currentTimeMillis();
                    if (gs == 7) tRow = System.currentTimeMillis();
                    clickRetries = 0;
                    gateStep = -1;
                    step = gs + 1;
                    tries = 0;
                    h.postDelayed(stepRunnable, pollDelay());
                    return;
                }
                gateTries++;
                if (gs == 11) {
                    if (v != null && v.indexOf("الموقع رد") >= 0) {
                        log("الموقع رفض الإرسال: " + v);
                        stopItem(v.substring(v.indexOf("الموقع رد")));
                        return;
                    }
                    log("الإرسال لسه مش ناقل (محاولة " + gateTries + "): " + v);
                    if (gateTries == 13) {
                        eval("var b=document.getElementById('finishDecTreatProc');if(!b)return 'ok::مفيش زرار';"
                                + "var f=b.form||(b.closest?b.closest('form'):null);"
                                + "if(f){try{f.submit();return 'ok::form.submit';}catch(e){return 'ok::فشل submit';}}"
                                + "return 'ok::مفيش فورم حوالين الزرار';", new CB() {
                            @Override public void got(String r) { log("محاولة إرسال أقوى: " + r); }
                        });
                    } else if (gateTries == 20) {
                        eval("var b=document.getElementById('finishDecTreatProc');if(!b)return 'ok::مفيش زرار';"
                                + "var tg=(b.tagName||'').toLowerCase();"
                                + "if(tg==='a'&&b.getAttribute('href')){location.href=b.href;return 'ok::href';}"
                                + "var oc=b.getAttribute&&b.getAttribute('onclick');"
                                + "if(oc){try{eval(oc);return 'ok::onclick';}catch(e){return 'ok::فشل onclick';}}"
                                + "return 'ok::مفيش href ولا onclick';", new CB() {
                            @Override public void got(String r) { log("محاولة إرسال أقوى (2): " + r); }
                        });
                    } else if (gateTries >= 30) {
                        cur().siteMsg = v;
                        log("«إرسال الفواتير» اتدوس بس الصفحة مااتغيّرتش — الظاهر: " + v);
                        stopItem("«إرسال الفواتير» اتدوس بس مافتحش صفحة الإنهاء · " + v);
                        return;
                    }
                }
                if (gs == 4 && gateTries >= 10 && v != null && v.indexOf("منتهي") >= 0) {
                    cur().siteMsg = "القرار منتهي — مش قابل للرفع";
                    log("القرار منتهي على الموقع (الزرار «عرض الفواتير الشهرية») — شاشة الفواتير مش بتفتح");
                    stopItem("القرار منتهي — مش قابل للرفع");
                    return;
                }
                if (gateTries > 40) {
                    int clickStep = (gs == 1 || gs == 4 || gs == 7 || gs == 11 || gs == 13) ? gs : -1;
                    if (clickStep >= 0 && clickRetries < 2) {
                        clickRetries++;
                        log("الضغطة مالهاش أثر — إعادة الضغط (" + clickRetries + "/2) على «"
                                + stepName(clickStep) + "»");
                        cur().siteMsg = "الضغطة مالهاش أثر — إعادة";
                        gateStep = -1;
                        step = clickStep;
                        tries = 0;
                        gateTries = 0;
                        h.postDelayed(stepRunnable, 900);
                        return;
                    }
                    cur().siteMsg = v;
                    stopItem("وقفت بعد «" + stepName(gs) + "» — الشرط مش اتحقق (" + v + ")");
                    return;
                }
                h.postDelayed(gateRunnable, gateDelay());
            }
        }, 0, 3);
    }

    /** يستخرج رقم الصف وعدد الصفوف الفاضية من رسالة الخطوة 7: «صف 2 من 3». */
    private void parseRowInfo(Item it, String val) {
        try {
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("صف\\s*(\\d+)\\s*من\\s*(\\d+)").matcher(val == null ? "" : val);
            if (m.find()) {
                it.rowNo = Integer.parseInt(m.group(1));
                it.emptyRows = Integer.parseInt(m.group(2));
            }
        } catch (Throwable ignored) {}
    }

    private void stopItem(String reason) {
        Item it = cur();
        boolean closed = reason != null && (reason.contains("مغلق") || reason.contains("مقفول")
                || reason.contains("CloseStatus") || reason.contains("منتهي"));
        boolean hasFile = reason != null && reason.contains("صف فيه ملف");
        it.state = closed ? "اتخطى — القرار مقفول" : (hasFile ? "اتخطى — الصف فيه ملف" : "محتاج مراجعة");
        if (closed) { try { DecDup.markClosed(appCtx, it.docId); } catch (Throwable ignored) {} }
        it.stopAt = reason;
        log("توقف: " + it.name + " — " + reason);
        Diag.log("smcflow", "STOP " + it.name + " :: " + reason);
        if (reason != null && (reason.contains("الجلسة انتهت") || reason.contains("سجّل الدخول"))
                && !SecurePrefs.has(appCtx)) {
            log("وقف الدفعة كلها: مشكلة دخول مش مشكلة ملف");
            for (Item other : items) {
                if (other == it) continue;
                if ("لسه".equals(other.state) || "شغال".equals(other.state)) {
                    other.state = "محتاج مراجعة";
                    other.stopAt = "متوقف لحد ما تسجّل الدخول";
                }
            }
            idx = items.size();
            finishAll();
            return;
        }
        nextItem();
    }

    private void nextItem() {
        if (idx < items.size() && itemStartMs > 0) {
            long el = System.currentTimeMillis() - itemStartMs;
            log("ملف " + (idx + 1) + "/" + items.size() + " خلص بعد " + (el / 1000) + "."
                    + ((el % 1000) / 100) + " ث · الحالة: " + items.get(idx).state);
            log("[timing] " + items.get(idx).name + " · بحث=" + ms(tSearch) + " · قرار=" + ms(tDecree)
                    + " · فواتير=" + ms(tInv) + " · صف=" + ms(tRow) + " · رفع=" + ms(tUp)
                    + " · إرسال=" + ms(tSent) + " · حفظ=" + ms(tSaved) + " · إجمالي=" + el + "ms");
        }
        gateStep = -1;
        nullRetries = 0;
        gen++;
        pageOk = false;
        pageTries = 0;
        pageRetried = false;
        sendTries = 0;
        uploadTries = 0;
        clickRetries = 0;
        navRetries = 0;
        tSearch = 0; tDecree = 0; tInv = 0; tRow = 0; tUp = 0; tSent = 0; tSaved = 0;
        changeRetried = false;
        beforeFiles = "";
        gateTries = 0;
        waitingSave = false;
        idx++;
        step = 0;
        prepRan = false;
        tries = 0;
        pendingUri = null;
        pendingBytes = null;   // مفيش أي صورة/بايتات محفوظة بين الملفات
        pendingUri = null;
        try {
            Runtime rt = Runtime.getRuntime();
            long freeMb = (rt.maxMemory() - (rt.totalMemory() - rt.freeMemory())) / (1024 * 1024);
            Diag.log("smcflow", "item " + (idx + 1) + "/" + items.size() + " free=" + freeMb + "MB");
            if (freeMb < 40) { System.gc(); rt = Runtime.getRuntime();
                long after = (rt.maxMemory() - (rt.totalMemory() - rt.freeMemory())) / (1024 * 1024);
                log("الذاكرة كانت " + freeMb + "MB — نضّفتها لـ" + after + "MB");
                if (after < 25) { cur().state = "محتاج مراجعة";
                    cur().stopAt = "الذاكرة مش كفاية (" + after + "MB) — قفل التطبيق وافتحه تاني";
                    log("توقف: " + cur().name + " — " + cur().stopAt); nextItem(); return; } }
        } catch (Throwable ignored) {}
        if (idx >= items.size()) { finishAll(); return; }
        itemStartMs = System.currentTimeMillis();
        log("ملف " + (idx + 1) + "/" + items.size() + " بدأ " + clock(itemStartMs) + " — " + cur().name);
        if (ui != null) ui.progress("ملف " + (idx + 1) + " من " + items.size());
        SmcRunService.update(appCtx, "بترفع " + (idx + 1) + " من " + items.size());
        h.postDelayed(new Runnable() {
            @Override public void run() {
                if (web != null) {
                    // صفحة القرار اللي فاضلة من الملف السابق مش مكان كتابة رقم القرار —
                    // كل ملف يبدأ من شاشة البحث نفسها
                    try { web.loadUrl(SEARCH_URL); } catch (Throwable ignored) {}
                }
                h.postDelayed(stepRunnable, 1200);
            }
        }, 400);
    }

    private void finishAll() {
        gen++;
        running = false;
        waitingSave = false;
        keepAwake(false);
        SmcRunService.stop(appCtx);
        if (ui != null) ui.saveReady(false);
        int done = 0, rev = 0, skipNow = 0;
        StringBuilder sb = new StringBuilder();
        StringBuilder failed = new StringBuilder();
        for (Item it : items) {
            if ("محتاج مراجعة".equals(it.state)) { rev++; if (failed.length() > 0) failed.append("، "); failed.append(it.name); }
            else if (it.state != null && it.state.startsWith("اتخطى")) skipNow++;
            else done++;
            sb.append(it.name).append(" · ").append(it.number.isEmpty() ? "—" : it.number)
              .append(" · ").append(it.state);
            if (!it.stopAt.isEmpty()) sb.append(" · ").append(it.stopAt);
            sb.append(" · صف=").append(it.rowMade ? "اتعمل" : "لأ")
              .append(" · ملف=").append(it.fileIn ? (it.hadFile ? "كان موجود" : "اتحط") : "لأ")
              .append(" · إرسال=").append(it.sent ? "تم" : "لأ")
              .append(" · حفظ=").append(it.saved ? "تم" : "لأ")
              .append(" · إقفال=").append(it.closed ? "تم" : "لأ");
            if (it.rowNo > 0) {
                sb.append(" · صف رقم=").append(it.rowNo);
                if (it.emptyRows > 1) sb.append(" (من ").append(it.emptyRows).append(" صفوف فاضية)");
            }
            sb.append("\n");
        }
        int uploaded = 0;
        for (Item it : items) if (it.saved || it.fileIn) uploaded++;
        String summary = "اترفع: " + uploaded + " · اتخطى: " + skipNow + " · تم حفظهم فعلاً: " + done + " · وقفوا: " + rev
                + (failed.length() > 0 ? "\nفشلوا: " + failed : "") + "\n" + sb;
        log("خلص التسلسل — تم " + done + " · محتاج مراجعة " + rev);
        if (ui != null) ui.finished(summary);
    }

    // ---------------- الملف المطلوب رفعه ----------------

    /** يدور على ملف بالاسم في التنزيلات/FastScanner (كل الفولدرات الفرعية). */
    private String findByName(String name) {
        if (name == null || name.isEmpty()) return null;
        try {
            java.io.File root = new java.io.File(android.os.Environment.getExternalStoragePublicDirectory(
                    android.os.Environment.DIRECTORY_DOWNLOADS), "Scanak");
            return findIn(root, name, 0);
        } catch (Throwable t) { return null; }
    }

    private static String findIn(java.io.File dir, String name, int depth) {
        if (dir == null || depth > 4 || !dir.isDirectory()) return null;
        java.io.File[] fs = dir.listFiles();
        if (fs == null) return null;
        for (java.io.File f : fs) {
            if (f.isDirectory()) { String r = findIn(f, name, depth + 1); if (r != null) return r; continue; }
            if (name.equals(f.getName())) return f.getAbsolutePath();
        }
        return null;
    }

    private void prepareUpload(Item it) {
        pendingUri = null;
        pendingBytes = null;
        fileDelivered = false;
        log("عنصر الرفع: name=" + it.name + " | path=" + it.path + " | uri=" + it.uri + " | docId=" + it.docId);
        try {
            if (it.uri != null && !it.uri.isEmpty()) { pendingUri = Uri.parse(it.uri);
                pendingName = Uri.decode(shortName(it.uri)); pendingSize = 0; pendingBytes = null;
                try {
                    java.io.InputStream in = ctx().getContentResolver().openInputStream(pendingUri);
                    java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                    byte[] b = new byte[8192]; int rr;
                    while (in != null && (rr = in.read(b)) > 0) bo.write(b, 0, rr);
                    if (in != null) in.close();
                    pendingBytes = bo.toByteArray();
                } catch (Throwable t) { pendingBytes = null; }
                return; }
            if (it.path == null || it.path.isEmpty()) {
                it.state = "محتاج بناء";
                it.stopAt = "محتاج بناء — هيتعمل في الدفعة الجاية";
                log("محتاج بناء: " + it.name + " — مفيش PDF جاهز");
                return;
            }
            File src = new File(it.path);
            if (!src.exists()) {
                // مسار ناقص: ندور بالاسم في مجلدات المسح، وبعدها بالـdocId
                String found = findByName(it.name);
                if (found != null) { src = new File(found); log("اتلقى بالاسم: " + found); }
            }
            if (!src.exists() && it.docId != null && !it.docId.isEmpty()) {
                // آخر محاولة: دور على أي PDF اسمه فيه رقم القرار في مجلدات المسح
                String byNum = findByName(it.number + ".pdf");
                if (byNum != null) { src = new File(byNum); log("اتلقى برقم القرار: " + byNum); }
            }
            if (!src.exists()) {
                // مفيش بناء ولا انتظار: يتخطى ويكمّل الدفعة
                it.state = "محتاج بناء";
                it.stopAt = "محتاج بناء — هيتعمل في الدفعة الجاية";
                log("محتاج بناء: " + it.name + " — الملف مش موجود (" + it.path + ")");
                return;
            }
            android.content.Context c0 = ctx();
            java.io.File base0 = (c0 != null && c0.getCacheDir() != null) ? c0.getCacheDir() : src.getParentFile();
            if (base0 == null) { log("مفيش مكان مؤقت للملف"); return; }
            // مكان ثابت ومقروء: files/upload (الكاش ممكن يتمسح فيبقى الـUri وهمي)
            File dir = new File(c0 != null && c0.getFilesDir() != null ? c0.getFilesDir() : base0, "upload");
            if (!dir.exists()) dir.mkdirs();
            try {   // ننضف أي ملفات قديمة عشان النافذة ما تعرضش عناصر وهمية
                File[] old = dir.listFiles();
                if (old != null) for (File o : old) { if (o.isFile() && o.lastModified() < System.currentTimeMillis() - 60000L) o.delete(); }
            } catch (Throwable ignored) {}
            String base = it.name.replaceAll("[^A-Za-z0-9._-]", "_");
            if (!base.toLowerCase().endsWith(".pdf")) base = base + ".pdf";
            File dst = new File(dir, base);
            if (dst.exists()) dst.delete();
            copy(src, dst);
            // تحقق: الملف موجود، حجمه > 0، ومقروء فعلًا
            boolean readable = false;
            try {
                java.io.FileInputStream vf = new java.io.FileInputStream(dst);
                byte[] head = new byte[8];
                readable = vf.read(head) > 0;
                vf.close();
            } catch (Throwable t) { readable = false; }
            Diag.log("smcflow", "UPLOADFILE path=" + dst.getAbsolutePath() + " size=" + dst.length()
                    + " readable=" + readable + " src=" + src.getAbsolutePath() + " srcSize=" + src.length());
            log("ملف الرفع: " + dst.getAbsolutePath() + " · " + dst.length() + " بايت · قراءة=" + (readable ? "تمام" : "فشلت"));
            if (dst.length() <= 0 || !readable) {
                it.stopAt = "ملف الرفع مش مقروء (حجم=" + dst.length() + ")";
                log("الملف مش مقروء — مش هسلّم Uri وهمي");
                return;
            }
            pendingUri = Uri.parse("content://com.mahmoud.fastscanner.files/upload/" + Uri.encode(dst.getName()));
            pendingFilePath = dst.getAbsolutePath();
            log("الملف جاهز للرفع: " + base + " (" + dst.length() + " بايت)");
            pendingName = dst.getName();
            pendingSize = dst.length();
            try {
                java.io.FileInputStream fin = new java.io.FileInputStream(dst);
                byte[] buf = new byte[(int) dst.length()];
                int off = 0, r;
                while (off < buf.length && (r = fin.read(buf, off, buf.length - off)) > 0) off += r;
                fin.close();
                pendingBytes = (off == buf.length) ? buf : null;
            } catch (Throwable t) { pendingBytes = null; log("تعذر قراءة بايتات الملف: " + t); }
        } catch (Throwable t) {
            log("تعذر تجهيز الملف: " + t);
        }
    }

    private static void copy(File a, File b) throws java.io.IOException {
        FileInputStream in = new FileInputStream(a);
        FileOutputStream out = new FileOutputStream(b);
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        out.close();
        in.close();
    }

    // ---------------- JS ----------------

    private static final String PRE =
        "window.__skArm=function(){try{if(window.__skMO)return 'ok';window.__skMOt=Date.now();" +
        "window.__skMO=new MutationObserver(function(){window.__skMOt=Date.now();});" +
        "var t=document.querySelector('#hospDecreeReceiptTblId')||document.body;" +
        "window.__skMO.observe(t,{childList:true,subtree:true,attributes:true});}catch(e){}return 'ok';};" +
        "window.__skQuiet=function(){return window.__skMO?(Date.now()-(window.__skMOt||0)):99999;};" +
        "window.__skPending=function(){var t=document.querySelector('#hospDecreeReceiptTblId');" +
        "if(!t)return null;var trs=t.querySelectorAll('tbody tr'),i,tr,idEl,stEl,rid,st,rt,reuse=[],wf=[];" +
        "window.__skMultiFile=false;window.__skFileRows='';" +
        "for(i=0;i<trs.length;i++){tr=trs[i];idEl=tr.querySelector('input[name=\"item.ID\"]');" +
        "rid=idEl?(idEl.value||''):'';" +
        "if(!rid){var a=tr.querySelector('a[href*=\"Details/\"]');" +
        "if(a){var m=(a.getAttribute('href')||'').match(/Details\\/(\\d+)/);if(m)rid=m[1];}}" +
        "stEl=tr.querySelector('input[name=\"item.RECEIPTSTATUS\"]');st=stEl?(stEl.value||''):'';" +
        "var hf=!!tr.querySelector('a[href*=ReadFiles]');var hi=!!tr.querySelector('input[type=file]');" +
        "if(hi)wf.push({rid:rid,i:i,status:st,hasFile:hf,viaInput:true});" +
        "rt=(tr.innerText||tr.textContent||'');" +
        "if(rid&&hf&&rt.indexOf('مغلق')<0&&rt.indexOf('منتهي')<0)reuse.push({rid:rid,i:i,status:st,hasFile:true,reuse:true});}" +
        // القاعدة: الصف اللي فيه خانة رفع ملف هو المقصود (حتى لو الجدول فيه صفوف تانية)
        "if(wf.length===1)return wf[0];" +
        "if(wf.length>1){window.__skMultiFile=true;window.__skFileRows=wf.length;return null;}" +
        "return reuse.length===1?reuse[0]:null;};" +
        "window.__skFileField=function(){var f=window.__skFileInput;" +
        "if(f&&f.tagName&&f.type==='file')return f;" +
        "var t=document.querySelector('#hospDecreeReceiptTblId')||document.body;" +
        "var trs=t.querySelectorAll('tbody tr'),i,j,ins,tr;" +
        "for(i=0;i<trs.length;i++){tr=trs[i];" +
        "if(tr.querySelector('a[href*=ReadFiles]'))continue;" +
        "ins=tr.querySelectorAll('input[type=file]');" +
        "for(j=0;j<ins.length;j++)return ins[j];}" +
        "return null;};" +
        "try{if(window.__skRetryClosed===undefined)window.__skRetryClosed=false;}catch(e){}" +
        "try{if(!window.__skAlertHooked){window.__skAlertHooked=true;window.alert=function(m){window.__skAlert=String(m);};}}catch(e){}" +

        "function __vis(e){if(!e)return false;var r=e.getBoundingClientRect();if(r.width<2||r.height<2)return false;" +
        "var s=window.getComputedStyle(e);return s.visibility!=='hidden'&&s.display!=='none';}" +
        "function __all(){return Array.prototype.slice.call(document.querySelectorAll('a,button,input,select,textarea,td,th,label,span,div,li,h1,h2,h3,p'));}" +
        "function __clean(x){return (x||'').replace(/\\s+/g,' ').trim();}" +
        "function __t(e){return __clean(e.innerText||e.textContent||e.value||'');}" +
        "function __byText(t,exact){var a=__all(),best=null,bl=1e9,i,e,x;" +
        "for(i=0;i<a.length;i++){e=a[i];if(!__vis(e))continue;x=__t(e);" +
        "if(exact?x===t:x.indexOf(t)>=0){if(x.length<bl){bl=x.length;best=e;}}}return best;}" +
        "function __click(e){if(!e)return false;try{e.scrollIntoView({block:'center'});}catch(x){}" +
        "var t=e,k=0;while(t&&k<4&&t.tagName!=='A'&&t.tagName!=='BUTTON'&&t.tagName!=='INPUT'){t=t.parentElement;k++;}" +
        "if(!t)t=e;try{t.click();}catch(x){var ev=document.createEvent('MouseEvents');ev.initEvent('click',true,true);t.dispatchEvent(ev);}return true;}" +
        "function __inputs(){var a=document.querySelectorAll('input[type=text],input:not([type]),input[type=search],input[type=tel],textarea'),o=[],i;" +
        "for(i=0;i<a.length;i++){if(__vis(a[i])&&!a[i].readOnly)o.push(a[i]);}return o;}" +
        "function __okInput(e){if(!e)return false;if(e.tagName==='TEXTAREA')return __vis(e)&&!e.readOnly;" +
        "if(e.tagName!=='INPUT')return false;var ty=(e.type||'text').toLowerCase();" +
        "if(ty!=='text'&&ty!=='search'&&ty!=='tel'&&ty!=='')return false;return __vis(e)&&!e.readOnly;}" +
        "function __firstInputIn(root){if(!root||!root.querySelectorAll)return null;var a=root.querySelectorAll('input,textarea'),i;" +
        "for(i=0;i<a.length;i++){if(__okInput(a[i]))return a[i];}return null;}" +
        "function __after(node){var a=document.querySelectorAll('input,textarea'),i;for(i=0;i<a.length;i++){" +
        "if(__okInput(a[i])&&(node.compareDocumentPosition(a[i])&4))return a[i];}return null;}" +
        "function __near(label){var a=__all(),c=[],i,e,x;" +
        "for(i=0;i<a.length;i++){e=a[i];if(!__vis(e))continue;x=__t(e);if(x.indexOf(label)>=0&&x.length<160)c.push(e);}" +
        "c.sort(function(p,q){return __t(p).length-__t(q).length;});" +
        "for(i=0;i<c.length&&i<5;i++){var el=c[i];" +
        "if(el.tagName==='LABEL'&&el.htmlFor){var f=document.getElementById(el.htmlFor);if(__okInput(f))return f;}" +
        "var sib=el,k=0;while(sib&&k<3){sib=sib.nextElementSibling;if(!sib)break;if(__okInput(sib))return sib;var in1=__firstInputIn(sib);if(in1)return in1;k++;}" +
        "var nxt=__after(el);if(nxt)return nxt;" +
        "var p=el,j;for(j=0;j<3&&p;j++){var in2=__firstInputIn(p);if(in2)return in2;p=p.parentElement;}}" +
        "return null;}" +
        "function __findBtn(names){var a=__all(),i,j,e,t;" +
        "for(j=0;j<names.length;j++){for(i=0;i<a.length;i++){e=a[i];if(!__vis(e))continue;t=__t(e);if(t.indexOf(names[j])>=0)return e;}}" +
        "var ins=document.querySelectorAll('button,input[type=submit],input[type=button],a,[role=button]');" +
        "for(j=0;j<names.length;j++){for(i=0;i<ins.length;i++){e=ins[i];if(!__vis(e))continue;" +
        "var at=[e.value,e.getAttribute&&e.getAttribute('aria-label'),e.getAttribute&&e.getAttribute('title'),e.id,e.name,String(e.className||'')];" +
        "for(var k=0;k<at.length;k++){if(at[k]&&String(at[k]).indexOf(names[j])>=0)return e;}}}return null;}" +
        "function __findExact(names){var a=__all(),i,j;for(j=0;j<names.length;j++){for(i=0;i<a.length;i++){" +
        "if(!__vis(a[i]))continue;if(__t(a[i])===names[j])return a[i];}}return null;}" +
        "function __byPlaceholder(names){var a=document.querySelectorAll('input,textarea'),i,j,p;" +
        "for(j=0;j<names.length;j++){for(i=0;i<a.length;i++){p=a[i].getAttribute&&(a[i].getAttribute('placeholder')||a[i].getAttribute('aria-label')||a[i].name||a[i].id||'');" +
        "if(p&&String(p).indexOf(names[j])>=0&&__okInput(a[i]))return a[i];}}return null;}" +
        "function __dump(){var a=document.querySelectorAll('button,input[type=submit],input[type=button],a'),o=[],i,t;" +
        "for(i=0;i<a.length&&o.length<6;i++){if(!__vis(a[i]))continue;t=__t(a[i])||a[i].value||'';if(t)o.push(String(t).slice(0,18));}" +
        "return o.length?('الظاهر: '+o.join(' / ')):'مفيش أزرار ظاهرة في الصفحة';}" +
        "function __set(el,v){if(!el)return false;el.focus();el.value=v;" +
        "el.dispatchEvent(new Event('input',{bubbles:true}));el.dispatchEvent(new Event('change',{bubbles:true}));" +
        "el.dispatchEvent(new KeyboardEvent('keyup',{bubbles:true}));return true;}" +
        "function __txt(){var b=document.body;if(!b)return '';return __clean(b.innerText||b.textContent||'');}" +
        "function __name(){var t=__txt();var m=t.match(/اسم المريض[:\\s]*([^:]{3,40}?)(?:الرقم|رقم|حالة|نوع|تاريخ|$)/);return m?__clean(m[1]):'';}" +
        "function __dec(){var t=__txt();var m=t.match(/رقم القرار[^0-9]{0,25}(\\d{12})/);if(m)return m[1];" +
        "var m2=t.match(/(\\d{12})/);return m2?m2[1]:'';}";

    private static String stepName(int s) {
        switch (s) {
            case 0: return "كتابة رقم القرار في #decreeID";
            case 1: return "دوس #searchBtn";
            case 2: return "افتح القرار من #requestTable";
            case 3: return "صفحة القرار — #monthlyRecieptsBtn";
            case 4: return "دوس «فاتورة شهرية»";
            case 5: return "شاشة الفواتير — #TITLE و#addBtn";
            case 6: return "كتابة عنوان الفاتورة #TITLE";
            case 7: return "دوس #addBtn";
            case 8: return "صف الفاتورة — input[type=file]";
            case 9: return "اختيار الملف (رفع فوري)";
            case 10: return "انتظار رفع الملف";
            case 11: return "دوس #finishDecTreatProc";
            case 12: return "قراءة سبب الإغلاق #CloseStatus";
            case 13: return "حفظ — #btn_save";
            case 14: return "تأكيد إن القرار اتقفل";
            default: return "خطوة " + (s + 1);
        }
    }

    private static String gateName(int s) {
        switch (s) {
            case 1: return "النتيجة ظهرت وفيها رقم القرار بالظبط";
            case 2: return "صفحة القرار فتحت";
            case 4: return "شاشة الفواتير فتحت";
            case 5: return "عنوان الفاتورة متاح وزر الإضافة ظاهر";
            case 7: return "صف الفاتورة ظهر بمكان ملف";
            case 9: return "الملف اترفع والموقع عمل رابطه";
            case 11: return "صفحة EndDecreeProcess فتحت";
            case 13: return "القرار اتقفل (عرض الفواتير + إخفاء الإرسال + مفيش فاتورة معلقة)";
            default: return "الخطوة اللي قبل";
        }
    }

    private String jsFor(int s, Item it) {
        String num = it.number == null ? "" : it.number.replace("\"", "");
        String patient = it.patient == null ? "" : it.patient.replace("\"", "").replace("'", " ");
        switch (s) {
            case 0:
                return "var i=document.getElementById('decreeID');var how='#decreeID';" +
                       "if(!i){var sb=document.getElementById('searchBtn');" +
                       "if(!sb)return 'renav::مش على شاشة البحث (#decreeID مش موجود) · '+__dump();" +
                       "i=__near('رقم القرار');how='قرب «رقم القرار»';}" +
                       "if(!i)return 'renav::مفيش خانة رقم القرار في شاشة البحث · '+__dump();" +
                       "__set(i,'" + num + "');return 'ok::'+how;";
            case 1:
                return "var f=document.getElementById('decreeID');" +
                       "if(!f)return 'renav::مش على شاشة البحث قبل الضغط · '+__dump();" +
                       "if((f.value||'').replace(/\\s+/g,'')!=='" + num + "'){__set(f,'" + num + "');" +
                       "return 'missing::كتبت الرقم تاني قبل البحث';}" +
                       "var b=document.getElementById('searchBtn');var how='#searchBtn';" +
                       "if(!b){b=__findExact(['بحث'])||__findBtn(['بحث']);how='نص بحث';}" +
                       "if(!b)return 'renav::مفيش زر بحث في شاشة البحث · '+__dump();__click(b);return 'ok::'+how;";
            case 2:
                return "var num='" + num + "';var tbl=document.getElementById('requestTable')||document.querySelector('table');" +
                       "if(!tbl)return 'missing::مفيش جدول نتائج · '+__dump();" +
                       "var links=tbl.querySelectorAll('a[href*=DecreeTreatmentProcedure]'),i,t,href='';" +
                       "for(i=0;i<links.length;i++){t=__t(links[i]).replace(/[ ]/g,'');" +
                       "if(t===num){href=links[i].getAttribute('href');break;}}" +
                       "if(!href){for(i=0;i<links.length;i++){t=__t(links[i]).replace(/[ ]/g,'');" +
                       "if(t.indexOf(num)>=0){href=links[i].getAttribute('href');break;}}}" +
                       "if(!href)return 'mismatch::القرار مش موجود في نتيجة البحث ('+num+')';" +
                       "var dup=0;for(i=0;i<links.length;i++){if(__t(links[i]).replace(/[ ]/g,'')===num)dup++;}" +
                       "if(dup>1)return 'mismatch::رقم القرار مكرر — '+dup+' صفوف بنفس الرقم';" +
                       "for(i=0;i<links.length;i++){if(__t(links[i]).replace(/[ ]/g,'')===num){" +
                       "var tr=links[i].closest('tr');var rt=tr?__t(tr):'';" +
                       "if(rt.indexOf('مغلق')>=0||rt.indexOf('منتهي')>=0)window.__skRowClosed=rt.slice(0,140);}}" +
                       "return 'ok::'+href;";
            case 3:
                return "var b=document.getElementById('monthlyRecieptsBtn');" +
                       "if(!b)return 'missing::مفيش #monthlyRecieptsBtn · '+__dump();" +
                       "var t=__t(b);var name='';var cn=document.getElementById('CitizenName');" +
                       "if(cn&&cn.value)name=cn.value;" +
                       "window.__skName=name;" +
                       "if(t.indexOf('عرض')>=0){" +
                       "if(window.__skRetryClosed)return 'ok::'+t+'|'+name+'>منتهي — داخل برضه';" +
                       "return 'mismatch::الموقع بيقول القرار منتهي (الزرار «'+t.slice(0,28)+'») — مش هرفع فيه';}" +
                       "return 'ok::'+t+'|'+name;";
            case 4:
                return "var b=document.getElementById('monthlyRecieptsBtn');" +
                       "if(!b)return 'missing::مفيش #monthlyRecieptsBtn · '+__dump();__click(b);return 'ok';";
            case 5:
                return "var t=document.getElementById('TITLE');var add=document.getElementById('addBtn');" +
                       "if(!t)return 'missing::مفيش #TITLE · '+__dump();" +
                       "if(t.disabled)return 'mismatch::خانة عنوان الفاتورة معطّلة — القرار مقفول/منتهي';" +
                       "if(!add||!__vis(add)){var tb2=document.querySelector('#hospDecreeReceiptTblId tbody');" +
                       "if(tb2&&/[.]pdf/i.test(tb2.innerText||tb2.textContent||''))return 'ok::زر الإضافة مخفي بس فيه صف فيه ملف';" +
                       "return 'mismatch::زر «اضافة فاتورة» مش ظاهر ومفيش صف فيه ملف — القرار مقفول فعلاً';}" +
                       "window.__skAttach=document.querySelectorAll('a[href*=ReadFiles]').length;" +
                       "return 'ok::متاح · TITLE='+t.value;";
            case 6:
                return "var t=document.getElementById('TITLE');if(!t)return 'missing::مفيش #TITLE · '+__dump();" +
                       "if((t.value||'').trim().length>0)return 'ok::سايب العنوان اللي الموقع ملاه: '+t.value;" +
                       "var nm=(window.__skName||'')||'" + patient + "';" +
                       "if(!nm)return 'mismatch::عنوان الفاتورة فاضي ومفيش اسم مريض';" +
                       "__set(t,nm);return 'ok::كتبت '+nm;";
            case 7:
                return "var p=window.__skPending?window.__skPending():null;" +
                       "if(p&&(p.rid||p.viaInput))return 'ok::صف موجود · ReceiptId='+(p.rid||'—')" +
                       "+(p.viaInput?' · فيه خانة رفع ملف':'')+(p.reuse?' · [استبدال]':'')+' — مش هدوس «اضافة فاتورة»';" +
                       "var b=document.getElementById('addBtn')||__byText('اضافة فاتورة');" +
                       "if(b&&__vis(b)){__click(b);return 'ok::دُست «اضافة فاتورة»';}" +
                       "return 'missing::مفيش صف فاتورة معلق ومفيش زر «اضافة فاتورة» · '+__dump();";
            case 8:
                return "var p=window.__skPending?window.__skPending():null;" +
                       "if(!p||!p.rid)return 'missing::مفيش صف فاتورة معلق · '+__dump();" +
                       "window.__skRid=(p.rid||'');return 'ok::صف '+(p.i+1)+' · ReceiptId='+(p.rid||'—')" +
                       "+(p.viaInput?' · فيه خانة رفع ملف':'')" +
                       "+(p.hasFile?' · استبدال (الصف عليه فاتورة بالفعل)':' · جديد')+(p.status?' · حالة '+p.status:'');";
            case 11:
                return "var uh=location.href;" +
                       "if(uh.indexOf('/DecreeTreatmentProcedure/Create/')<0&&uh.indexOf('EndDecreeProcess')<0)" +
                       "return 'missing::صفحة القرار لسه بتفتح · '+uh.slice(-45);" +
                       "var b=document.getElementById('finishDecTreatProc');var how='#finishDecTreatProc';" +
                       "if(!b){var cs=document.querySelectorAll('button,input[type=button],input[type=submit]'),i,tx;" +
                       "for(i=0;i<cs.length;i++){tx=__clean(cs[i].innerText||cs[i].value||'');" +
                       "if(tx.indexOf('إرسال الفواتير')>=0&&__vis(cs[i])){b=cs[i];how='نص «إرسال الفواتير»';break;}}}" +
                       "if(!b)return 'missing::مفيش زر «إرسال الفواتير» في صفحة القرار · '+__dump();" +
                       "if(!__vis(b))return 'mismatch::زر «إرسال الفواتير» موجود بس مخفي — '+how;" +
                       "if(b.disabled)return 'mismatch::زر «إرسال الفواتير» معطّل — '+how;" +
                       "window.__skAlert='';window.__skSentFrom=location.href;" +
                       "try{b.click();}catch(e){}" +
                       "try{var ev3=document.createEvent('MouseEvents');ev3.initEvent('click',true,true);b.dispatchEvent(ev3);}catch(e){}" +
                       "return 'ok::'+__clean(b.innerText||b.value||'إرسال الفواتير')+' · '+how+' · من صفحة القرار';";
            case 12:
                // #CloseStatus مش قائمة اختيارات على الصفحة (تأكيد محمود) — مش شرط للتقدم
                return "var sel=document.getElementById('CloseStatus');" +
                       "if(!sel)return 'ok::مفيش #CloseStatus — غير مطلوب · الصفحة: '+location.href.slice(-45);" +
                       "var tag=(sel.tagName||'').toLowerCase();" +
                       "if(tag!=='select'){return 'ok::#CloseStatus='+tag+' — سايبه زي ما هو';}" +
                       "var n=sel.options?sel.options.length:0,si=sel.selectedIndex;" +
                       "var val=si>=0&&sel.options[si]?sel.options[si].value:'';" +
                       "return 'ok::select options='+n+' value='+(val||'—')+' — مش شرط';";
            case 13:
                // صفحة «إنهاء إجراءات صرف قرار» بس: ندوس «حفظ» الجوّاني (مش حفظ الهيدر/القوائم)
                return "var u=location.href;var ttl=(document.title||'');" +
                       "var nz=((ttl||'')+' '+((document.body&&document.body.innerText)||'').slice(0,400)).replace(/[\u0625\u0623\u0622\u0627]/g,'\u0627').replace(/\\s+/g,'');" +
                       "if(u.indexOf('EndDecreeProcess')<0&&ttl.indexOf('EndDecreeProcess')<0&&nz.indexOf('انهاءاجراءاتصرفقرار')<0)" +
                       "return 'missing::مش في صفحة الإنهاء · '+(ttl||'—')+' · '+u.slice(-55)+' · '+__dump();" +
                       "function __inChrome(el){var p=el;while(p&&p!==document.body){var tg=(p.tagName||'').toLowerCase();" +
                       "var id=(p.id||'').toLowerCase();var cl=(p.className||'').toString().toLowerCase();" +
                       "if(tg==='header'||tg==='nav'||tg==='footer'||id.indexOf('nav')>=0||id.indexOf('menu')>=0||" +
                       "cl.indexOf('navbar')>=0||cl.indexOf('header')>=0||cl.indexOf('menu')>=0)return true;p=p.parentElement;}return false;}" +
                       "var b=document.getElementById('btn_save'),how='#btn_save';" +
                       "if(!b){var cs=document.querySelectorAll('button,input[type=submit],input[type=button],a,div,span'),i,e,tx,best=null;" +
                       "for(i=0;i<cs.length;i++){e=cs[i];tx=__clean(e.innerText||e.value||e.textContent||'');" +
                       "if(!tx||tx.indexOf('حفظ')!==0)continue;if(!__vis(e))continue;if(__inChrome(e))continue;" +
                       "if(e.disabled||e.getAttribute('aria-disabled')==='true')continue;" +
                       "if(!best)best=e;if(tx==='حفظ'){best=e;break;}}" +
                       "b=best;how='نص «حفظ» جوه الصفحة';}" +
                       "if(!b)return 'missing::مفيش زر «حفظ» في صفحة الإنهاء · '+(ttl||'—')+' · '+__dump();" +
                       "if(!__vis(b))return 'mismatch::زر «حفظ» موجود بس مش ظاهر — '+how;" +
                       "if(b.disabled||b.getAttribute('aria-disabled')==='true')return 'mismatch::زر «حفظ» معطّل — '+how;" +
                       "var lbl=__clean(b.innerText||b.value||'حفظ');window.__skSaveAt=u;" +
                       "try{b.click();}catch(x){}" +
                       "try{var ev2=document.createEvent('MouseEvents');ev2.initEvent('click',true,true);b.dispatchEvent(ev2);}catch(x){}" +
                       "return 'ok::'+lbl+' · '+how+' · '+(ttl||'').slice(0,28);";
            case 14:
                return "var u=location.href;var ttl=(document.title||'');" +
                       "var b=document.getElementById('monthlyRecieptsBtn');var t=b?__t(b):'';" +
                       "var fin=document.getElementById('finishDecTreatProc');var finHidden=!fin||!__vis(fin);" +
                       "var pend=__txt().indexOf('توجد فاتورة معلقة')>=0;" +
                       "if(t.indexOf('عرض')>=0&&finHidden&&!pend)return 'ok::القرار اتقفل — «'+t.slice(0,25)+'» · صفحة «'+ttl.slice(0,30)+'»';" +
                       "if(u.indexOf('EndDecreeProcess')>=0)return 'ok::لسه في صفحة الحفظ — «'+ttl.slice(0,30)+'»';" +
                       "return 'missing::الحفظ مش متأكد · زر='+(t||'—')+' · إرسال '+(finHidden?'مخفي':'ظاهر')+' · معلقة '+(pend?'أيوه':'لأ')+' · '+__dump();";
            default:
                return null;
        }
    }

    private String gateFor(int s, Item it) {
        String num = it.number == null ? "" : it.number.replace("\"", "");
        switch (s) {
            case 1:
                return "if(document.getElementById('username'))return 'mismatch::الجلسة انتهت — سجّل الدخول';" +
                       "var num='" + num + "';var tbl=document.getElementById('requestTable');" +
                       "if(!tbl)return 'missing::الجدول لسه · '+__dump();" +
                       "var links=tbl.querySelectorAll('a[href*=DecreeTreatmentProcedure]'),i,t,c=0;" +
                       "for(i=0;i<links.length;i++){t=__t(links[i]).replace(/[ ]/g,'');if(t===num)c++;}" +
                       "var fld=document.getElementById('decreeID');" +
                       "if(fld && !fld.value && links.length===0)return 'mismatch::البحث رجّع الصفحة الرئيسية — القرار مش موجود أو الجلسة انتهت';" +
                       "if(c===0)return 'missing::النتيجة لسه ما ظهرتش · '+__dump();" +
                       "if(c>1)return 'mismatch::رقم القرار مكرر — '+c+' صفوف بنفس الرقم';" +
                       "return 'ok::صف واحد مطابق';";
            case 2:
                return "if(document.getElementById('monthlyRecieptsBtn'))return 'ok';" +
                       "return 'missing::صفحة القرار لسه · '+__dump();";
            case 4:
                return "if(document.getElementById('TITLE'))return 'ok';" +
                       "return 'missing::شاشة الفواتير لسه · '+__dump()+' · نص='+__txt().slice(0,90);";
            case 5:
                return "if(document.getElementById('username'))return 'mismatch::الجلسة انتهت — سجّل الدخول';" +
                       "var t=document.getElementById('TITLE');var a=document.getElementById('addBtn');" +
                       "if(t&&t.disabled)return 'mismatch::عنوان الفاتورة معطّل';" +
                       "if(!t)return 'missing::الشاشة لسه بتجهز · '+__dump();" +
                       "if(!a||!__vis(a)){var tb1=document.querySelector('#hospDecreeReceiptTblId tbody');" +
                       "if(tb1&&/[.]pdf/i.test(tb1.innerText||tb1.textContent||''))return 'ok';" +
                       "return 'missing::مفيش زر «اضافة فاتورة» · '+__dump();}" +
                       "var tb=document.querySelector('#hospDecreeReceiptTblId tbody');" +
                       "if(!tb)return 'missing::مفيش جدول فواتير · '+__dump();" +
                       "var rows=tb.querySelectorAll('tr');" +
                       "if(rows.length<1)return 'missing::جدول الفواتير لسه بيحمّل (AJAX)';" +
                       "var heads=[],ths=document.querySelectorAll('#hospDecreeReceiptTblId thead th'),h;" +
                       "for(h=0;h<ths.length;h++)heads.push(__clean(ths[h].innerText||ths[h].textContent));" +
                       "var out=[],pend=[],i,j;" +
                       "for(i=0;i<rows.length;i++){var r=rows[i],cs=r.querySelectorAll('td'),parts=[];" +
                       "for(j=0;j<cs.length;j++){var cv=__clean(cs[j].innerText||cs[j].textContent);" +
                       "if(cv)parts.push((heads[j]||('عمود'+(j+1)))+'='+cv.slice(0,22));}" +
                       "var ins=r.querySelectorAll('input'),raw=[],k;" +
                       "for(k=0;k<ins.length;k++){var iid=ins[k].id||ins[k].name||'';" +
                       "if(/STATUS/i.test(iid)||/STATUS/i.test(ins[k].name||''))raw.push(iid+'=\"'+(ins[k].value||'')+'\"');}" +
                       "var st=r.querySelector('input[id*=RECEIPTSTATUS]')||r.querySelector('[id*=RECEIPTSTATUS]');" +
                       "var sv=st?__clean(st.value||'').toUpperCase():'';" +
                       "var txt=__clean(r.innerText||r.textContent);" +
                       "var hasNum=/[0-9\u0660-\u0669]{3,}/.test(txt);" +
                       "out.push('صف'+(i+1)+'[حالة='+(sv||'—')+']['+(hasNum?'فيه رقم':'مفيش رقم')+']{'+parts.join(' · ')+'}'+(raw.length?'<'+raw.join(',')+'>':''));" +
                       "if(sv==='P')pend.push((i+1)+(hasNum?'':'(بدون رقم)'));}" +
                       "if(pend.length>0)return 'ok::الصف المعلّق (حالة P) هو اللي بياخد الملف: '+pend.join(',')+' · '+out.join(' | ');" +
                       "return 'ok::صفوف='+rows.length+' · '+out.join(' | ');";
            case 7:
                return "var p=window.__skPending?window.__skPending():null;" +
                       "if(p&&(p.rid||p.viaInput))return 'ok::صف جاهز · ReceiptId='+(p.rid||'—')" +
                       "+(p.viaInput?' · فيه خانة رفع ملف':'')+(p.reuse?' · [استبدال] صف موجود — مش محتاج اضافة فاتورة':'');" +
                       "var tb=document.querySelector('#hospDecreeReceiptTblId tbody');var rws=tb?tb.querySelectorAll('tr'):[];" +
                       "var o=[],ri,r,si,ii;" +
                       "for(ri=0;ri<rws.length;ri++){r=rws[ri];si=r.querySelector('input[name=\"item.RECEIPTSTATUS\"]');" +
                       "ii=r.querySelector('input[name=\"item.ID\"]');" +
                       "o.push('صف'+(ri+1)+'[حالة='+(si?(si.value||'—'):'—')+'][ID='+(ii&&ii.value?ii.value:'—')+']" +
                       "['+(r.querySelector('a[href*=ReadFiles]')?'فيه ملف':'مفيش ملف')+']');}" +
                       "if(window.__skMultiFile)return 'mismatch::أكتر من صف فيه خانة رفع ملف ('+window.__skFileRows+') — وقفت · '+o.join(' | ');" +
                       "return 'missing::لسه مفيش صف فاتورة · صفوف='+rws.length+' · '+o.join(' | ');";
            case 11:
                return "if(window.__skAlert)return 'mismatch::الموقع رد: '+window.__skAlert;" +
                       "var u=location.href;" +
                       "var nm=((document.title||'')+' '+((document.body&&document.body.innerText)||'').slice(0,600)).replace(/[\u0625\u0623\u0622\u0627]/g,'\u0627').replace(/\\s+/g,'');" +
                       "if(nm.indexOf('انهاءاجراءاتصرفقرار')>=0)return 'ok::صفحة «إنهاء إجراءات صرف قرار»';" +
                       "if(u.indexOf('EndDecreeProcess')>=0)return 'ok::EndDecreeProcess';" +
                       "if(document.getElementById('btn_save'))return 'ok::صفحة الحفظ (#btn_save)';" +
                       "return 'missing::لسه · العنوان: '+(document.title||'—')+' · '+__dump();";
            case 13:
                return "var b=document.getElementById('monthlyRecieptsBtn');" +
                       "if(!b)return 'missing::مش راجع لصفحة القرار · العنوان: '+(document.title||'—')+' · '+__dump();" +
                       "var t=__t(b);" +
                       "var fin=document.getElementById('finishDecTreatProc');" +
                       "var finHidden=!fin||!__vis(fin);" +
                       "var pending=__txt().indexOf('توجد فاتورة معلقة')>=0;" +
                       "if(t.indexOf('عرض')>=0&&finHidden&&!pending)return 'ok::'+t.slice(0,25);" +
                       "return 'missing::القرار لسه مفتوح ('+t.slice(0,20)+' · إرسال '+(finHidden?'مخفي':'ظاهر')+' · معلقة '+(pending?'أيوه':'لأ')+')';";
            default:
                return null;
        }
    }

    /** رفع الملف بالكامل من داخل الصفحة (fetch + نفس الجلسة): مفيش نافذة ملف ولا خطوة يدوية. */
    /** الرفع الوحيد: POST مباشر من الكود. مفيش نافذة ملف ومفيش لمسة. */
    private void uploadNow(final Item it) {
        if (web == null) return;
        if (pendingBytes == null || pendingBytes.length == 0) {
            log("مفيش بايتات جاهزة للملف: name=" + it.name + " | path=" + it.path);
            stopItem(it.stopAt != null && !it.stopAt.isEmpty() ? it.stopAt
                    : "مفيش ملف جاهز للرفع");
            return;
        }
        // الأساس: خانة رفع الملف اللي جوه صف الفاتورة نفسها — الموقع هو اللي ينفّذ الاستبدال
        if (pendingFilePath() == null) {
            log("مفيش مسار ملف جاهز للتسليم من الصفحة — هرفع على نقطة الموقع مباشرة");
            directUpload(it);
            return;
        }
        uploadViaInput(it);
    }

    /** الرفع من خانة الملف بتاعة الصف: بنضغط الـinput، والـWebView بيسلّم الملف، والموقع بينفّذ الاستبدال. */
    private void uploadViaInput(final Item it) {
        final int g = gen;
        fileDelivered = false;
        String js = "var p=window.__skPending?window.__skPending():null;" +
                "if(!p)return 'missing::مفيش صف للرفع';" +
                "var t=document.querySelector('#hospDecreeReceiptTblId');" +
                "var trs=t?t.querySelectorAll('tbody tr'):[];var tr=trs[p.i];" +
                "if(!tr)return 'missing::الصف رقم '+(p.i+1)+' مش موجود';" +
                "var ins=tr.querySelectorAll('input[type=file]');" +
                "if(!ins.length)return 'missing::مفيش خانة رفع ملف في الصف '+(p.i+1);" +
                "var lk=tr.querySelector('a[href*=ReadFiles]');" +
                "window.__skFileBefore=lk?(lk.getAttribute('href')||lk.innerText||''):'';" +
                "window.__skFileClickAt=Date.now();window.__skAlert='';" +
                "var f=ins[0];try{f.click();}catch(e){}" +
                "return 'ok::خانة الرفع في الصف '+(p.i+1)+' — '+(window.__skFileBefore?'استبدال ملف موجود':'ملف جديد');";
        eval(js, new CB() {
            @Override public void got(String v) {
                if (!running || g != gen) return;
                if (v != null && v.startsWith("ok")) {
                    log("الرفع من الصف: " + v.substring(2).replaceFirst("^::", ""));
                    waitInputUpload(it, g, 0);
                } else {
                    log("مفيش خانة ملف في الصف (" + v + ") — هرفع على نقطة الموقع مباشرة");
                    directUpload(it);
                }
            }
        });
    }

    /** استنى الموقع يغيّر رابط الملف في الصف (دليل إن الاستبدال اتنفّذ من الصفحة نفسها). */
    private void waitInputUpload(final Item it, final int g, final int n) {
        if (!running || g != gen) return;
        if (n >= 15) {
            log("مفيش تأكيد من رفع الصفحة بعد " + (n * 800 / 1000) + " ث — هرفع على نقطة الموقع مباشرة");
            directUpload(it);
            return;
        }
        eval("var p=window.__skPending?window.__skPending():null;" +
             "var t=document.querySelector('#hospDecreeReceiptTblId');" +
             "var trs=t?t.querySelectorAll('tbody tr'):[];var tr=(p&&trs[p.i])?trs[p.i]:null;" +
             "var lk=tr?tr.querySelector('a[href*=ReadFiles]'):null;" +
             "var now=lk?(lk.getAttribute('href')||lk.innerText||''):'';" +
             "var before=window.__skFileBefore||'';" +
             "if(window.__skAlert)return 'mismatch::الموقع رد: '+String(window.__skAlert).slice(0,120);" +
             "if(now&&now!==before)return 'ok::رابط الملف اتغيّر في الصف ('+__clean(lk.innerText||'').slice(0,40)+')';" +
             "return 'missing::لسه · قبل='+(before?'فيه ملف':'مفيش')+' الآن='+(now?'فيه ملف':'مفيش');",
            new CB() {
                @Override public void got(String v) {
                    if (!running || g != gen) return;
                    if (v != null && v.startsWith("ok")) {
                        log("الرفع من الصف نجح — " + v.substring(2).replaceFirst("^::", ""));
                        tUp = System.currentTimeMillis();
                        it.fileIn = true;
                        it.afterUpload = "رفع من خانة الصف: " + trim(v, 80);
                        log("بعد الرفع (" + it.name + "): هكمّل باقي التسلسل زي أي حالة — «إرسال الفواتير» ثم «حفظ» ثم تأكيد الإقفال");
                        goToDecreeAndSend(it, g);
                    } else if (v != null && v.startsWith("mismatch")) {
                        stopItem(v.substring(2).replaceFirst("^::", ""));
                    } else {
                        h.postDelayed(new Runnable() {
                            @Override public void run() { waitInputUpload(it, g, n + 1); }
                        }, 800);
                    }
                }
            });
    }

    /** الرفع المباشر: multipart ReceiptId + File على نفس نقطة الموقع، بنفس كوكيز الويب فيو. */
    private void directUpload(final Item it) {
        final int g = gen;
        eval("return (window.__skRid||'');", new CB() {
            @Override public void got(String ridv) {
                if (!running || g != gen) return;
                final String rid = ridv == null ? "" : ridv.trim();
                if (rid.isEmpty()) {
                    stopItem("مفيش ReceiptId للصف — مفيش فاتورة معلقة نرفع عليها");
                    return;
                }
                log("الرفع المباشر: ReceiptId=" + rid + " · " + pendingName + " (" + pendingBytes.length + " بايت)");
                new Thread(new Runnable() {
                    @Override public void run() {
                        final String[] res = postUpload(rid);
                        h.post(new Runnable() {
                            @Override public void run() {
                                if (!running || g != gen) return;
                                if (res[0] != null && res[0].contains("Updloaded")) {
                                    log("الرفع المباشر نجح — رد الموقع: " + trim(res[0], 140));
                                    afterDirectUpload(it, res[0]);
                                } else {
                                    log("الرفع المباشر فشل — " + res[1]);
                                    stopItem("الرفع فشل — " + res[1]);
                                }
                            }
                        });
                    }
                }).start();
            }
        });
    }

    /** POST multipart — بيرجع [نص الرد, سبب الفشل]. */
    private String[] postUpload(String rid) {
        java.net.HttpURLConnection c = null;
        try {
            String boundary = "----ScanakBoundary" + System.currentTimeMillis();
            String crlf = "\r\n";
            java.io.ByteArrayOutputStream body =
                    new java.io.ByteArrayOutputStream(pendingBytes.length + 2048);
            body.write(("--" + boundary + crlf
                    + "Content-Disposition: form-data; name=\"ReceiptId\"" + crlf + crlf
                    + rid + crlf).getBytes("UTF-8"));
            body.write(("--" + boundary + crlf
                    + "Content-Disposition: form-data; name=\"File\"; filename=\"" + pendingName + "\"" + crlf
                    + "Content-Type: application/pdf" + crlf + crlf).getBytes("UTF-8"));
            body.write(pendingBytes);
            body.write((crlf + "--" + boundary + "--" + crlf).getBytes("UTF-8"));
            byte[] payload = body.toByteArray();

            c = (java.net.HttpURLConnection) new java.net.URL(UPLOAD_URL).openConnection();
            c.setConnectTimeout(15000);
            c.setReadTimeout(30000);
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);
            c.setRequestProperty("Accept", "application/json, text/javascript, */*; q=0.01");
            c.setRequestProperty("X-Requested-With", "XMLHttpRequest");
            c.setRequestProperty("Origin", "https://smc.smcegy.com");
            try { if (web != null) c.setRequestProperty("Referer", web.getUrl()); } catch (Throwable ignored) {}
            String ck = android.webkit.CookieManager.getInstance().getCookie(UPLOAD_URL);
            if (ck != null && !ck.isEmpty()) c.setRequestProperty("Cookie", ck);
            try {
                if (web != null) {
                    String ua = web.getSettings().getUserAgentString();
                    if (ua != null && !ua.isEmpty()) c.setRequestProperty("User-Agent", ua);
                }
            } catch (Throwable ignored) {}
            c.setFixedLengthStreamingMode(payload.length);
            java.io.OutputStream os = c.getOutputStream();
            os.write(payload);
            os.flush();
            os.close();
            int code = c.getResponseCode();
            java.io.InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
            String resp = in == null ? "" : readAll(in);
            if (code >= 200 && code < 300 && resp.contains("Updloaded")) return new String[]{resp, "ok"};
            return new String[]{resp, "HTTP " + code + " · " + trim(resp, 140)};
        } catch (Throwable t) {
            return new String[]{null, String.valueOf(t)};
        } finally {
            if (c != null) { try { c.disconnect(); } catch (Throwable ignored) {} }
        }
    }

    private static String readAll(java.io.InputStream in) throws java.io.IOException {
        java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
        try { in.close(); } catch (Throwable ignored) {}
        return new String(bo.toByteArray(), "UTF-8");
    }

    /** بعد نجاح الرفع المباشر: تأكيد اسم الملف في الصف بعد reload، وبعدها نكمّل على صفحة القرار. */
    private void afterDirectUpload(final Item it, String resp) {
        tUp = System.currentTimeMillis();
        it.fileIn = true;
        it.afterUpload = "الرفع المباشر: " + trim(resp, 60);
        final int g = gen;
        String fname = extractFName(resp);
        log("الرفع المباشر: الموقع قبل الملف باسم " + (fname.isEmpty() ? "—" : fname)
                + " — رد السيرفر هو التأكيد، بكمّل على «إرسال الفواتير»");
        log("بعد الرفع (" + it.name + "): هكمّل باقي التسلسل زي أي حالة — «إرسال الفواتير» ثم «حفظ» ثم تأكيد الإقفال");
        goToDecreeAndSend(it, g);
    }

    /** زمن مرحلة من بداية الملف بالمللي — أو «—» لو ما وصلتش. */
    private String ms(long t) {
        if (t <= 0 || itemStartMs <= 0) return "—";
        return (t - itemStartMs) + "ms";
    }

    /** الساعة بصيغة HH:mm:ss.SSS لتسجيل وقت كل ملف. */
    private static String clock(long ms) {
        java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("HH:mm:ss.SSS");
        return f.format(new java.util.Date(ms));
    }

    /** اسم الملف اللي الموقع رجّعه في الرد: {"Success":"Updloaded","FName":"..."}. */
    private static String extractFName(String resp) {
        if (resp == null) return "";
        int i = resp.indexOf("\"FName\"");
        if (i < 0) return "";
        int q1 = resp.indexOf('"', resp.indexOf(':', i));
        if (q1 < 0) return "";
        int q2 = resp.indexOf('"', q1 + 1);
        if (q2 < 0) return "";
        return resp.substring(q1 + 1, q2);
    }

    /** نرجع لصفحة القرار وندوس «إرسال الفواتير» (خطوة 11). */
    private void goToDecreeAndSend(Item it, int g) {
        String num = it.number == null ? "" : it.number.trim();
        String url = "https://smc.smcegy.com/smc/DecreeTreatmentProcedure/Create/" + num;
        log("فتح صفحة القرار بعد الرفع: " + url);
        try { if (web != null) web.loadUrl(url); } catch (Throwable ignored) {}
        step = 11;
        tries = 0;
        gateStep = -1;
        h.postDelayed(stepRunnable, 2800);
    }

    private static String trim(String s, int n) {
        if (s == null) return "";
        s = s.replace("\n", " ").replace("\r", " ").trim();
        return s.length() <= n ? s : s.substring(0, n) + "…";
    }

    private static String jsStr(String v) {
        if (v == null) return "''";
        StringBuilder b = new StringBuilder("'");
        for (int i = 0; i < v.length(); i++) {
            char c = v.charAt(i);
            if (c == '\'' || c == '\\') b.append('\\').append(c);
            else if (c == '\n' || c == '\r') b.append(' ');
            else b.append(c);
        }
        return b.append("'").toString();
    }

    /** JS الرفع المباشر بـfetch من داخل الصفحة: نفس الجلسة ونفس التوكن — من غير نافذة ملف. */
    /** JS لاختيار حقل الملف الصح: بيدور على أول صف فاضي في جدول «تسجيل فاتورة شهرية» — مش بالـindex. */
    private interface CB { void got(String v); }

    /** استعلام عادي (من غير إعادة) — الضغط والخطوات بتتنده منه. */
    private void eval(String body, final CB cb) { evalRetry(body, cb, 2, 2); }

    /**
     * استعلام الصفحة. لو الصفحة ما ردتش خلال 1.2 ث (بيحصل وقت التنقل: الرد بيضيع)،
     * بنعيد نفس الاستعلام مرتين — القراءات فقط، مش الضغط.
     */
    private void evalRetry(final String body, final CB cb, final int attempt, final int maxAttempt) {
        if (web == null) return;
        final String js = "(function(){try{window.__skRetryClosed=" + (retryClosed ? "true" : "false")
                + ";" + PRE + body + "}catch(e){return 'err::'+(e&&e.message?e.message:e);}})()";
        final boolean[] answered = {false};
        web.evaluateJavascript(js, new ValueCallback<String>() {
            @Override public void onReceiveValue(String v) {
                answered[0] = true;
                if (v == null && !nullLogged) {
                    nullLogged = true;
                    Diag.log("smcflow", "EVAL NULL len=" + js.length() + " :: " + trim(js, 220));
                }
                try {
                    cb.got(unquote(v));
                } catch (Throwable t) {
                    Diag.log("smcflow", "استثناء في رد الـJS (step=" + step + "): " + t);
                }
            }
        });
        if (attempt < maxAttempt) {
            // شبكة بتتقطع (مكالمة جاية، بيانات ضعيفة): نستنى بتأخير متزايد 2s → 4s → 8s بدل ما نلغي
            final long wait = Math.min(8000L, 2000L * (1L << Math.max(0, attempt)));
            h.postDelayed(new Runnable() {
                @Override public void run() {
                    if (!running || paused || answered[0]) return;
                    Diag.log("smcflow", "الصفحة ما ردتش (" + (attempt + 1) + "/" + maxAttempt
                            + ") — إعادة بعد " + (wait / 1000) + "ث · step=" + step);
                    evalRetry(body, cb, attempt + 1, maxAttempt);
                }
            }, wait);
        }
    }

    private static String unquote(String v) {
        if (v == null || v.equals("null")) return "missing::null";
        String s = v.trim();
        if (s.length() >= 2 && s.charAt(0) == '"' && s.charAt(s.length() - 1) == '"')
            s = s.substring(1, s.length() - 1);
        s = s.replace("\\\"", "\"").replace("\\\\", "\\").replace("\\n", " ").replace("\\r", " ");
        return s;
    }

    private static String shortName(String u) {
        int i = u.lastIndexOf('/');
        return i > 0 ? u.substring(i + 1) : u;
    }

    /** تطبيع رقم للمقارنة: أرقام عربية → ASCII، وشيل أي حاجة مش رقم. */
    static String normNum(String t) {
        if (t == null) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if (c >= '0' && c <= '9') sb.append(c);
            else if (c >= '\u0660' && c <= '\u0669') sb.append((char) ('0' + (c - '\u0660')));
            else if (c >= '\u06F0' && c <= '\u06F9') sb.append((char) ('0' + (c - '\u06F0')));
        }
        String d = sb.toString();
        if (d.length() > 13) d = d.substring(0, 13);
        return d;
    }

    private void log(String s) {
        Diag.log("smcflow", s);
        if (ui != null) ui.log(s);
    }
}
