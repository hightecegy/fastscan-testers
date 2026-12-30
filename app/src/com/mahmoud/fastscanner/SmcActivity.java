package com.mahmoud.fastscanner;

import android.app.DownloadManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.DownloadListener;
import android.webkit.URLUtil;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

/**
 * متصفح داخلي لـ«المجالس المتخصصة» (smc.smcegy.com) — WebView كامل مع شريط تقدم،
 * رجوع داخل الموقع، تحميل ملفات بالـDownloadManager، وشاشة خطأ فيها إعادة محاولة.
 */
public class SmcActivity extends android.app.Activity {
    private int themeSeen;

    private static final String HOME = "https://smc.smcegy.com/smc";
    private WebView web;
    private ProgressBar bar;
    private LinearLayout errorView;
    private TextView errorText;
    private boolean desktop = true;
    private TextView pageTitle;
    private long lastDownloadId = -1;
    private ValueCallback<Uri[]> fileCallback;
    private static final int REQ_SCAN = 9101;
    private static final int REQ_PICK = 9102;
    private String lastDownloadName;
    private LinearLayout flowPanel;
    private TextView flowLog;
    private TextView saveAllBtn;
    private TextView errBtn;
    private final java.util.ArrayList<String> flowLines = new java.util.ArrayList<String>();
    /** ضغط المستخدم «ابدأ الكل» — مستنيين الصفحة تبقى شاشة قرار ومسجّل دخول. */
    private boolean pendingFlow = false;
    private boolean dupOk = false;
    private boolean pendingRun = false;
    private int navTries = 0;
    private boolean dupFirstOnly = false;
    private android.app.Dialog dupDialog;

    private final SmcFlow.Ui flowUi = new SmcFlow.Ui() {
        @Override public void log(final String line) {
            runOnUiThread(new Runnable() { @Override public void run() { addFlowLine(line); } });
        }
        @Override public void progress(final String line) {
            runOnUiThread(new Runnable() { @Override public void run() { addFlowLine("— " + line); } });
        }
        @Override public void saveReady(final boolean show) {
            runOnUiThread(new Runnable() { @Override public void run() {
                if (saveAllBtn != null) saveAllBtn.setVisibility(show ? View.VISIBLE : View.GONE);
                if (show) addFlowLine("واقف قبل «حفظ» — دوس «احفظ الكل»");
            } });
        }
        @Override public void finished(final String summary) {
            runOnUiThread(new Runnable() { @Override public void run() {
                addFlowLine("خلص");
                if (flowPanel != null) flowPanel.setVisibility(View.GONE);
                Ui.dialog(SmcActivity.this)
                        .setTitle("ملخص التسلسل")
                        .setMessage(summary)
                        .setPositiveButton("تصدير CSV", new android.content.DialogInterface.OnClickListener() {
                            @Override public void onClick(android.content.DialogInterface d, int w) {
                                exportCsvDialog();
                            }
                        })
                        .setNegativeButton("تمام", null)
                        .show();
            } });
        }
    };

    /** تصدير CSV لمجلد التنزيلات + عرض المسار وزرار مشاركة. */
    private void exportCsvDialog() {
        final String folder = DecBatch.activeFolder(this);
        new Thread(new Runnable() {
            @Override public void run() {
                String path = "";
                String err = "";
                try {
                    path = CsvOut.saveToDownloads(SmcActivity.this, folder, SmcFlow.get().items());
                } catch (Throwable t) {
                    err = String.valueOf(t);
                    Diag.log("csv", "csv fail " + t);
                }
                final String p0 = path;
                final String e0 = err;
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (!e0.isEmpty()) {
                            toast("تعذر التصدير: " + e0);
                            return;
                        }
                        String shown = p0.isEmpty()
                                ? "اتعمل الملف بس مش اتحفظ في التنزيلات — هتشاركه من هنا"
                                : "اتحفظ في: " + p0;
                        Ui.dialog(SmcActivity.this)
                                .setTitle("CSV جاهز")
                                .setMessage(shown)
                                .setPositiveButton("مشاركة", new android.content.DialogInterface.OnClickListener() {
                                    @Override public void onClick(android.content.DialogInterface d, int w) {
                                        try {
                                            java.io.File f = CsvOut.lastFile;
                                            if (f == null || !f.exists()) { toast("الملف مش موجود"); return; }
                                            Exporter.shareFile(SmcActivity.this, f, "text/csv", f.getName());
                                        } catch (Throwable t) { toast("تعذر المشاركة: " + t); }
                                    }
                                })
                                .setNegativeButton("تمام", null)
                                .show();
                    }
                });
            }
        }).start();
    }

    private void addFlowLine(String line) {
        flowLines.add(line);
        while (flowLines.size() > 40) flowLines.remove(0);
        StringBuilder sb = new StringBuilder();
        int from = Math.max(0, flowLines.size() - 6);
        for (int i = from; i < flowLines.size(); i++) sb.append(flowLines.get(i)).append("\n");
        if (flowLog != null) flowLog.setText(sb.toString());
        try {
            String low = line == null ? "" : line;
            if (low.contains("تعذر") || low.contains("فشل") || low.contains("Exception")
                    || low.contains("خطأ") || low.contains("توقف") || low.contains("مش موجود")) {
                if (errBtn != null) errBtn.setVisibility(View.VISIBLE);
                if (flowPanel != null) flowPanel.setVisibility(View.VISIBLE);
            }
        } catch (Throwable ignored) {}
    }

    /** زرار «ابدأ الكل» جوّه صفحة الموقع فوق خانة رقم القرار. */
    private boolean askBeforeSave() {
        try { return Store.prefs(this).getBoolean("askBeforeSave", false); } catch (Throwable t) { return false; }
    }

    private void injectStartAll() {
        if (web == null) return;
        final String js =
            "(function(){try{" +
            "if(document.getElementById('scanak-start-all'))return 'ok';" +
            "var bar=document.createElement('div');bar.id='scanak-start-all';" +
            "bar.style.cssText='position:fixed;bottom:14px;left:14px;z-index:2147483000;';" +
            "var b=document.createElement('button');b.type='button';b.textContent='ابدأ الكل';" +
            "b.style.cssText='font-family:sans-serif;font-size:13px;font-weight:bold;'+" +
            "'padding:7px 14px;border:0;border-radius:20px;background:#FDA92E;color:#3A2600;" +
            "'box-shadow:0 2px 6px rgba(0,0,0,.3);opacity:.92;cursor:pointer;';" +
            "b.onclick=function(){try{window.ScanakBridge.startAll();}catch(e){}};" +
            "bar.appendChild(b);" +
            "if(document.body)document.body.appendChild(bar);return 'ok';" +
            "}catch(e){return 'err::'+(e&&e.message?e.message:e);}})()";
        web.evaluateJavascript(js, null);
    }

    /** بيملأ اسم المستخدم والباسورد لو محفوظين — الكابتشا/OTP بيديه. */
    private void autoFillLogin() {
        try {
            if (!Store.prefs(this).getBoolean("smcSaveLogin", true)) return;
            String u = SecurePrefs.get(this, "smcUser");
            String p = SecurePrefs.get(this, "smcPass");
            if (u == null || u.isEmpty() || p == null || p.isEmpty()) return;
            final String js = "(function(){try{" +
                    "var u=document.getElementById('username'),p=document.getElementById('password');" +
                    "if(!u||!p)return 'no';" +
                    "if(!u.value){u.value=" + jsStr(u) + ";u.dispatchEvent(new Event('input',{bubbles:true}));}" +
                    "if(!p.value){p.value=" + jsStr(p) + ";p.dispatchEvent(new Event('input',{bubbles:true}));}" +
                    "return 'ok';}catch(e){return 'err';}})()";
            web.evaluateJavascript(js, null);
            addFlowLine("مليت بيانات الدخول المحفوظة — اكتب الكابتشا/OTP بإيدك");
        } catch (Throwable ignored) {}
    }

    private static String jsStr(String v) {
        if (v == null) return "''";
        return "'" + v.replace("\\", "\\\\").replace("'", "\\'")
                .replace("\n", "").replace("\r", "") + "'";
    }

    /** يبدأ التسلسل بعد ما نتأكد إن المستخدم مسجل دخول وفاتح شاشة قرار. */
    private void gateThenRun() {
        withDecisionPage(new Runnable() {
            @Override public void run() {
                pendingFlow = false;
                flowPanel.setVisibility(View.VISIBLE);
                SmcFlow.get().setAutoSave(!askBeforeSave());
                SmcFlow.get().setContext(SmcActivity.this);
                addFlowLine("شاشة القرار مفتوحة — ببدأ التسلسل");
                SmcFlow.get().start();
            }
        });
    }

    /** الحالة من إشارة إيجابية: «مرحباً»/«تسجيل خروج»/اسم المستخدم = مسجّل دخول. */
    private void withDecisionPage(final Runnable then) {
        if (web == null) { toast("الموقع لسه بيتحمّل — استنى ثانية"); return; }
        final String js = "(function(){try{" +
                "var t=(document.body&&document.body.innerText)?document.body.innerText:'';" +
                "var head=t.slice(0,3000);" +
                "var onDec=!!document.getElementById('decreeID');" +
                "var li=/مرحب|تسجيل خروج|خروج|logout/i.test(head);" +
                "var reason=li?(/مرحب/.test(head)?'مرحبا':'logout'):(document.querySelectorAll('input[type=password]').length?'passwordForm':'none');" +
                "return (li?'1':'0')+'|'+(onDec?'1':'0')+'|'+reason;}catch(e){return '0|0|err';}})()";
        web.evaluateJavascript(js, new ValueCallback<String>() {
            @Override public void onReceiveValue(String v) {
                String s = v == null ? "" : v.replace("\"", "").trim();
                String[] p = s.split("\\|");
                boolean loggedIn = p.length > 0 && "1".equals(p[0]);
                boolean onDecree = p.length > 1 && "1".equals(p[1]);
                String reason = p.length > 2 ? p[2] : "?";
                Diag.log("smc", "state: loggedIn=" + loggedIn + " onDecree=" + onDecree + " reason=" + reason);
                Diag.log("start", "[start] gate=state loggedIn=" + loggedIn + " onDecree=" + onDecree);
                addFlowLine("state: loggedIn=" + loggedIn + " onDecree=" + onDecree + " reason=" + reason);
                if (loggedIn && !onDecree && navTries < 2) {
                    // مسجّل بس مش على شاشة القرار → ننقله بنفسه
                    navTries++;
                    String du = "";
                    try { du = SmcFlow.get().decisionUrl(); } catch (Throwable ignored) {}
                    Diag.log("start", "[start] click state=loggedIn action=navigate url=" + du);
                    if (!du.isEmpty()) {
                        pendingRun = true;
                        addFlowLine("مسجّل — بنقلك لصفحة القرار…");
                        toast("مسجّل — بنقلك لصفحة القرار");
                        Diag.log("start", "[start] navigate url=" + du);
                        try { web.loadUrl(du); } catch (Throwable ignored) {}
                        return;
                    }
                    // مفيش URL محفوظ: نروح للرئيسية ونطلب منه يفتح القرار مرة واحدة
                    Diag.log("start", "[start] navigate=no-saved-url → openSearch");
                    pendingRun = false;
                    addFlowLine("مفيش صفحة قرار محفوظة — افتح القرار من القائمة مرة واحدة");
                    toast("افتح صفحة القرار مرة واحدة وأنا هحفظها");
                    try { web.loadUrl(HOME); } catch (Throwable ignored) {}
                    return;
                }
                if (loggedIn && !onDecree) {
                    Diag.log("start", "[start] blocked reason=navigate-failed");
                    toast("مش قادر أوصل لصفحة القرار — افتحها بإيدك");
                    addFlowLine("واقف: مش قادر أوصل لصفحة القرار");
                    return;
                }
                if (loggedIn && onDecree) {
                    navTries = 0;
                    Diag.log("start", "[start] proceed");
                    try { SmcFlow.get().setDecisionUrl(web.getUrl()); } catch (Throwable ignored) {}
                    then.run(); return;
                }
                if (loggedIn) {
                    toast("انت مسجّل — افتح صفحة إدخال رقم القرار واضغط ابدأ");
                    addFlowLine("واقف: مسجّل دخول بس مش على شاشة القرار — افتح صفحة إدخال رقم القرار");
                } else {
                    toast("يجب تسجيل الدخول الأول");
                    addFlowLine("واقف: مش مسجّل دخول — سجّل دخولك الأول");
                }
            }
        });
    }

    /** «ابدأ الكل» من جوه صفحة الموقع: كل ملفات فولدر القرارات. */
    private void startAllFromFolder() {
        Diag.log("start", "[start] click (site header)");
        withDecisionPage(new Runnable() {
            @Override public void run() { startAllFromFolderNow(); }
        });
    }

    /** اختيار التكرار inline في الـlayout (مفيش ديالوج خالص). */
    private void showDupInline(final String folder, String msg) {
        addFlowLine("dup-dialog: shown");
        if (flowPanel == null) return;
        flowPanel.removeAllViews();
        flowPanel.setVisibility(View.VISIBLE);
        TextView t = Ui.text(this, msg, 11.5f, 0xFFFFFFFF, true);
        t.setMaxLines(3);
        flowPanel.addView(t);

        android.widget.Button all = Ui.button(this, "كمّل بالكل", true);
        all.setMinHeight(Ui.dp(this, 40));
        Ui.margins(all, this, 0, 6, 0, 0);
        all.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dupChoose("all", folder); }
        });
        flowPanel.addView(all);

        android.widget.Button one = Ui.button(this, "واحد بس", false);
        one.setMinHeight(Ui.dp(this, 40));
        Ui.margins(one, this, 0, 6, 0, 0);
        one.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dupChoose("one", folder); }
        });
        flowPanel.addView(one);

        android.widget.Button cancel = Ui.button(this, "إلغاء", false);
        cancel.setMinHeight(Ui.dp(this, 40));
        Ui.margins(cancel, this, 0, 6, 0, 0);
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dupChoose("cancel", folder); }
        });
        flowPanel.addView(cancel);
    }

    private void dupChoose(String choice, String folder) {
        Diag.log("smc", "dup-dialog: choose=" + choice);
        addFlowLine("dup-dialog: choose=" + choice);
        if (flowPanel != null) { flowPanel.removeAllViews(); flowPanel.setVisibility(View.GONE); }
        Diag.log("smc", "dup-dialog: dismissed");
        if ("cancel".equals(choice)) return;
        dupOk = true;
        dupFirstOnly = "one".equals(choice);
        Store.prefs(this).edit().putBoolean("dupOk_" + folder, true).apply();
        startAllFromFolderNow();
    }

    private void startAllFromFolderNow() {
        if (SmcFlow.get().isRunning()) {
            Diag.log("start", "[start] ignored reason=running");
            toast("التسلسل شغال بالفعل");
            return;
        }
        final String folder = DecBatch.activeFolder(this);
        if (folder.isEmpty()) { toast("مفيش فولدر قرارات — افتحه من الرئيسية الأول"); return; }
        final java.util.Map<String, Integer> dc = DecDup.counts(DecBatch.docsInFolder(this, folder));
        final String dm = DecDup.message(dc);
        if (!dm.isEmpty() && !dupOk && !Store.prefs(this).getBoolean("dupOk_" + folder, false)) {
            addFlowLine("واقف: " + dm);
            showDupInline(folder, dm);
            return;
        }
        addFlowLine("ابدأ الكل: " + folder);
        flowPanel.setVisibility(View.VISIBLE);
        new Thread(new Runnable() {
            @Override public void run() {
                final java.util.List<SmcFlow.Item> items0 = DecBatch.build(SmcActivity.this, folder);
                final java.util.List<SmcFlow.Item> items = new java.util.ArrayList<SmcFlow.Item>();
                java.util.Set<String> upNums = DecDup.uploadedNumbers(SmcActivity.this);
                java.util.Set<String> clNums = DecDup.closedNumbers(SmcActivity.this);
                java.util.Set<String> seenNums = new java.util.HashSet<String>();
                for (SmcFlow.Item it : items0) {
                    String n0 = DecDup.number(it.name);
                    if (!n0.isEmpty() && upNums.contains(n0)) continue;
                    if (!n0.isEmpty() && clNums.contains(n0)) continue;
                    if (!n0.isEmpty()) {
                        if (seenNums.contains(n0)) { if (dupFirstOnly) continue; }
                        else seenNums.add(n0);
                    }
                    items.add(it);
                }
                int ready = 0;
                for (SmcFlow.Item it : items) if (!it.number.isEmpty() && !it.path.isEmpty()) ready++;
                final int readyCount = ready;
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (readyCount == 0) {
                            int total = items0.size();
                            String why = total == 0 ? "الفولدر فاضي"
                                    : (total + " ملف بس كلهم معلّمين «مقفول/مترفعش»");
                            Diag.log("start", "[start] blocked reason=no-uploadable total=" + total);
                            addFlowLine("مفيش ملفات للرفع — " + why);
                            showNothingToUpload(folder, why);
                            return;
                        }
                        SmcFlow.get().setItems(items);
                        SmcFlow.get().setContext(SmcActivity.this);
                        SmcFlow.get().setAutoSave(!askBeforeSave());
                        Diag.log("smcflow", "[smcflow] بدء التسلسل — " + readyCount + " ملف");
                        addFlowLine("بدء التسلسل — " + readyCount + " ملف");
                        SmcFlow.get().start();
                    }
                });
            }
        }).start();
    }

    /** مفيش ملفات قابلة للرفع: رسالة + زر شيل العلامات. */
    private void showNothingToUpload(final String folder, String why) {
        toast("مفيش ملفات للرفع — " + why);
        if (flowPanel == null) return;
        flowPanel.removeAllViews();
        flowPanel.setVisibility(View.VISIBLE);
        flowPanel.addView(Ui.text(this, "مفيش ملفات للرفع — " + why, 11.5f, 0xFFFFFFFF, true));
        android.widget.Button retry = Ui.button(this, "شيل العلامة وارفع تاني", true);
        retry.setMinHeight(Ui.dp(this, 40));
        Ui.margins(retry, this, 0, 6, 0, 0);
        retry.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                DecDup.clearMarks(SmcActivity.this, DecBatch.docsInFolder(SmcActivity.this, folder));
                Store.prefs(SmcActivity.this).edit().remove("dupOk_" + folder).apply();
                dupOk = false;
                dupFirstOnly = false;
                Diag.log("start", "[start] marks cleared → retry");
                if (flowPanel != null) { flowPanel.removeAllViews(); flowPanel.setVisibility(View.GONE); }
                startAllFromFolderNow();
            }
        });
        flowPanel.addView(retry);
    }

    /** أثناء التسلسل بس: زرار إيقاف صغير عائم + «احفظ الكل» لما يلزم. مش فوق محتوى مهم. */
    private void buildFlowPanel(FrameLayout root) {
        flowPanel = Ui.column(this);
        flowPanel.setGravity(Gravity.BOTTOM | Gravity.START);
        flowPanel.setPadding(Ui.dp(this, 10), Ui.dp(this, 10), Ui.dp(this, 10), Ui.dp(this, 12));
        flowPanel.setVisibility(View.GONE);

        saveAllBtn = Ui.text(this, "احفظ الكل", 11.5f, Ui.ON_ACCENT, true);
        saveAllBtn.setPadding(Ui.dp(this, 12), Ui.dp(this, 6), Ui.dp(this, 12), Ui.dp(this, 6));
        saveAllBtn.setBackground(Ui.bg(Ui.AMBER_ACCENT, 18, this));
        saveAllBtn.setVisibility(View.GONE);
        saveAllBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { SmcFlow.get().saveAll(); }
        });
        flowPanel.addView(saveAllBtn);

        TextView stopBtn = Ui.text(this, "إيقاف", 11.5f, 0xFFFFFFFF, true);
        stopBtn.setGravity(Gravity.CENTER);
        stopBtn.setPadding(Ui.dp(this, 12), Ui.dp(this, 7), Ui.dp(this, 12), Ui.dp(this, 7));
        stopBtn.setBackground(Ui.bg(0xCC0A1120, 20, this));
        Ui.margins(stopBtn, this, 0, 6, 0, 0);
        stopBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { SmcFlow.get().stop(); addFlowLine("اتوقف"); }
        });
        stopBtn.setOnLongClickListener(new View.OnLongClickListener() {
            @Override public boolean onLongClick(View v) { showFlowDetails(); return true; }
        });
        flowPanel.addView(stopBtn);

        errBtn = Ui.text(this, "إرسال الخطأ", 11, 0xFFFFFFFF, true);
        errBtn.setPadding(Ui.dp(this, 12), Ui.dp(this, 7), Ui.dp(this, 12), Ui.dp(this, 7));
        errBtn.setBackground(Ui.bg(0xCC8A2B2B, 20, this));
        errBtn.setVisibility(View.GONE);
        Ui.margins(errBtn, this, 0, 6, 0, 0);
        errBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { ErrShare.share(SmcActivity.this); }
        });
        flowPanel.addView(errBtn);

        flowLog = Ui.text(this, "", 10.5f, 0xFFB9C6C2, false);
        flowLog.setVisibility(View.GONE);
        flowPanel.addView(flowLog);

        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.BOTTOM | Gravity.START;
        root.addView(flowPanel, lp);
    }

    /** اللوج التفصيلي وأزرار التسلسل في شاشة منفصلة — مش فوق الموقع. */
    private void showFlowDetails() {
        android.widget.ScrollView sc = new android.widget.ScrollView(this);
        LinearLayout box = Ui.column(this);
        box.setPadding(Ui.dp(this, 12), Ui.dp(this, 8), Ui.dp(this, 12), Ui.dp(this, 8));
        StringBuilder sb = new StringBuilder();
        for (String l : flowLines) sb.append(l).append('\n');
        TextView log = Ui.text(this, sb.length() == 0 ? "مفيش تفاصيل لسه" : sb.toString(), 11.5f, Ui.TEXT, false);
        box.addView(log);
        LinearLayout acts = Ui.row(this);
        TextView send = Ui.text(this, "إرسال الخطأ", 11.5f, 0xFFFFFFFF, true);
        send.setPadding(Ui.dp(this, 12), Ui.dp(this, 6), Ui.dp(this, 12), Ui.dp(this, 6));
        send.setBackground(Ui.bg(0xCC8A2B2B, 12, this));
        send.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { ErrShare.share(SmcActivity.this); }
        });
        acts.addView(send);
        TextView cp = Ui.text(this, "نسخ السجل", 11.5f, 0xFFFFFFFF, true);
        cp.setPadding(Ui.dp(this, 12), Ui.dp(this, 6), Ui.dp(this, 12), Ui.dp(this, 6));
        cp.setBackground(Ui.bg(0x33FFFFFF, 12, this));
        Ui.margins(cp, this, 8, 0, 0, 0);
        cp.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { ErrShare.copy(SmcActivity.this); }
        });
        acts.addView(cp);
        box.addView(acts);
        sc.addView(box);
        Ui.dialog(this)
                .setTitle("تفاصيل التسلسل")
                .setView(sc)
                .setPositiveButton("إغلاق", null)
                .setNeutralButton("ابدأ الكل", new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) { startAllFromFolder(); }
                })
                .setNegativeButton("احفظ الكل", new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) { SmcFlow.get().saveAll(); }
                })
                .show();
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        try { Ui.applyTheme(this); } catch (Throwable ignored) {}
        Ui.lockLtr(this);
        themeSeen = Ui.themeStamp;
        buildUi();
        load(HOME);
        // الرفع يكمّل في الخلفية والشاشة مقفولة: إذن الإشعارات + استثناء البطارية
        try { SmcRunService.askPermission(this); } catch (Throwable ignored) {}
        try { SmcRunService.askBatteryExempt(this); } catch (Throwable ignored) {}
    }

    private void buildUi() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Ui.BG);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);

        // ---- الشريط العلوي ----
        // هيدر رفيع ثابت (48–52dp): رجوع + عنوان + «ابدأ»
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setBackgroundColor(0xFF0A1120);
        top.setMinimumHeight(Ui.dp(this, 48));
        top.setPadding(Ui.dp(this, 4), Ui.dp(this, 1), Ui.dp(this, 8), Ui.dp(this, 1));
        top.addView(Icons.labeledButton(this, Icons.BACK, "", 0xFFFFFFFF, 0,
                new View.OnClickListener() {
                    @Override public void onClick(View v) { finish(); }
                }));
        pageTitle = Ui.text(this, "المجالس المتخصصة", 13.5f, 0xFFFFFFFF, true);
        pageTitle.setSingleLine(true);
        pageTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.setMargins(Ui.dp(this, 6), 0, Ui.dp(this, 6), 0);
        top.addView(pageTitle, tlp);
        TextView startBtn = Ui.text(this, "ابدأ", 12.5f, Ui.ON_ACCENT, true);
        startBtn.setPadding(Ui.dp(this, 14), Ui.dp(this, 5), Ui.dp(this, 14), Ui.dp(this, 5));
        startBtn.setBackground(Ui.bg(Ui.AMBER_ACCENT, 14, this));
        startBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { startAllFromFolder(); }
        });
        top.addView(startBtn);
        col.addView(top);

        // ---- شريط التقدم ----
        bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        bar.setVisibility(View.GONE);
        col.addView(bar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 3)));

        // ---- الويب ----
        web = new WebView(this);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        s.setSupportMultipleWindows(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
        s.setAllowFileAccess(true);          // لازم لتسليم الملف كـfile:// لو الـcontent Uri اتقرا فاضي
        s.setAllowContentAccess(true);
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true);
        web.setWebViewClient(new Inner());
        web.setWebChromeClient(new WebChromeClient() {
            @Override public void onProgressChanged(WebView v, int p) {
                bar.setProgress(p);
                bar.setVisibility(p < 100 ? View.VISIBLE : View.GONE);
            }
            @Override public boolean onJsAlert(WebView v, String url, String message, final android.webkit.JsResult result) {
                result.confirm();
                SmcFlow.get().onJsAlert(message);
                return true;
            }

            @Override public void onReceivedTitle(WebView v, String t) {
                if (pageTitle != null && t != null && t.trim().length() > 0) pageTitle.setText(t);
            }

            @Override public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb,
                                                       FileChooserParams params) {
                if (fileCallback != null) {
                    fileCallback.onReceiveValue(null);
                }
                Uri auto = SmcFlow.get().takePendingUri();
                if (auto != null) {
                    // الأفضل: file:// لملف حقيقي على القرص (الـcontent Uri ممكن الـWebView ما يقدرش يقراه)
                    Uri deliver = auto;
                    long dsz = 0;
                    try {
                        String path = SmcFlow.get().pendingFilePath();
                        if (path != null && new java.io.File(path).length() > 0) {
                            deliver = Uri.fromFile(new java.io.File(path));
                            dsz = new java.io.File(path).length();
                        }
                        grantUriPermission(getPackageName(), auto, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    } catch (Throwable t) { Diag.log("smcflow", "deliver uri fail " + t); }
                    Diag.log("smcflow", "CHOOSER deliver=" + deliver + " size=" + dsz);
                    cb.onReceiveValue(new Uri[]{deliver});
                    fileCallback = null;
                    return true;
                }
                fileCallback = cb;
                showFileChooser(params);
                return true;
            }
        });
        web.setDownloadListener(new DownloadListener() {
            @Override public void onDownloadStart(String url, String ua, String cd, String mime, long len) {
                download(url, ua, cd, mime);
            }
        });
        col.addView(web, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        root.addView(col, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        // ---- شاشة الخطأ ----
        errorView = Ui.column(this);
        errorView.setBackgroundColor(Ui.BG);
        errorView.setPadding(Ui.dp(this, 24), Ui.dp(this, 24), Ui.dp(this, 24), Ui.dp(this, 24));
        errorView.setGravity(Gravity.CENTER);
        errorText = Ui.muted(this, "تعذر فتح الصفحة", 13);
        errorText.setGravity(Gravity.CENTER);
        errorView.addView(errorText);
        TextView retry = Ui.button(this, "إعادة المحاولة", true);
        retry.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { hideError(); load(HOME); }
        });
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.setMargins(0, Ui.dp(this, 14), 0, 0);
        errorView.addView(retry, rlp);
        errorView.setVisibility(View.GONE);
        root.addView(errorView, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        buildFlowPanel(root);

        setContentView(root);

        try {
            web.getSettings().setJavaScriptEnabled(true);
            web.addJavascriptInterface(new Object() {
                @android.webkit.JavascriptInterface public void startAll() {
                    runOnUiThread(new Runnable() {
                        @Override public void run() { startAllFromFolder(); }
                    });
                }
            }, "ScanakBridge");
        } catch (Throwable t) { Diag.log("smc", "bridge fail " + t); }

        SmcFlow.get().attach(web, flowUi);
        if (getIntent() != null && getIntent().getBooleanExtra("flow", false)) {
            // مفيش تشغيل تلقائي: التسلسل بيبدأ بضغطة «ابدأ» بس
            Diag.log("smc", "start: manual only");
            addFlowLine("التسلسل جاهز — اضغط «ابدأ» بعد ما تسجّل دخولك وتفتح القرار");
        }
    }

    /** chooser الملفات: مسح الآن / من ملفات Scanak / من ملفات الجهاز. */
    private void showFileChooser(WebChromeClient.FileChooserParams params) {
        final String[] types = params != null && params.getAcceptTypes() != null
                ? params.getAcceptTypes() : new String[]{"*/*"};
        String accept = types.length > 0 && types[0] != null ? types[0] : "*/*";
        if (accept.contains(",")) accept = accept.split(",")[0].trim();
        final String mime = accept.isEmpty() || accept.equals("*") ? "*/*" : accept;

        final CharSequence[] items = new CharSequence[]{
                "امسح دلوقتي (كاميرا Scanak)",
                "من ملفات Scanak",
                "من ملفات الجهاز"
        };
        Ui.dialog(this)
                .setTitle("اختار ملف للرفع")
                .setItems(items, new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int which) {
                        if (which == 0) {
                            try {
                                Intent i = new Intent(SmcActivity.this, ScannerActivity.class);
                                i.putExtra("pdfResult", true);
                                startActivityForResult(i, REQ_SCAN);
                            } catch (Throwable t) { toast("تعذر فتح الكاميرا"); cancelCallback(); }
                        } else if (which == 1) {
                            pickFromScanak(mime);
                        } else {
                            try {
                                Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                                i.addCategory(Intent.CATEGORY_OPENABLE);
                                i.setType(mime);
                                startActivityForResult(i, REQ_PICK);
                            } catch (Throwable t) { toast("تعذر فتح ملفات الجهاز"); cancelCallback(); }
                        }
                    }
                })
                .setOnCancelListener(new android.content.DialogInterface.OnCancelListener() {
                    @Override public void onCancel(android.content.DialogInterface d) { cancelCallback(); }
                })
                .show();
    }

    /** قائمة مستندات Scanak → PDF → Uri للموقع. */
    private void pickFromScanak(final String mime) {
        final java.util.List<Store.Doc> docs = Store.listDocs(this);
        if (docs == null || docs.isEmpty()) {
            toast("مفيش مستندات في Scanak — امسح واحد الأول");
            cancelCallback();
            return;
        }
        final CharSequence[] names = new CharSequence[docs.size()];
        for (int i = 0; i < docs.size(); i++) {
            Store.Doc d = docs.get(i);
            names[i] = d.name + " (" + d.pages.size() + " صفحة)";
        }
        Ui.dialog(this)
                .setTitle("ملفات Scanak")
                .setItems(names, new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int which) {
                        final Store.Doc doc = docs.get(which);
                        toast("جارٍ تجهيز PDF…");
                        new Thread(new Runnable() {
                            @Override public void run() {
                                Uri uri = null;
                                try {
                                    java.io.File pdf = Exporter.buildPdf(SmcActivity.this, doc);
                                    if (pdf != null && pdf.exists()) uri = Exporter.sharedUri(pdf);
                                } catch (Throwable t) {
                                    Diag.log("smc", "buildPdf fail " + t);
                                }
                                final Uri out = uri;
                                runOnUiThread(new Runnable() {
                                    @Override public void run() {
                                        if (out == null) { toast("تعذر تجهيز الملف"); cancelCallback(); }
                                        else deliver(new Uri[]{out});
                                    }
                                });
                            }
                        }).start();
                    }
                })
                .setOnCancelListener(new android.content.DialogInterface.OnCancelListener() {
                    @Override public void onCancel(android.content.DialogInterface d) { cancelCallback(); }
                })
                .show();
    }

    private void deliver(Uri[] uris) {
        if (fileCallback != null) {
            fileCallback.onReceiveValue(uris);
            fileCallback = null;
        }
    }

    private void cancelCallback() { deliver(null); }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_SCAN || req == REQ_PICK) {
            if (res == RESULT_OK && data != null && data.getData() != null) {
                deliver(new Uri[]{data.getData()});
            } else {
                cancelCallback();
            }
        }
    }

    /** بيانات دخول المجالس — بتتخزن مشفّرة بمفتاح الجهاز (Android Keystore). */
    private void credentialsDialog() {
        LinearLayout box = Ui.column(this);
        box.setPadding(Ui.dp(this, 18), Ui.dp(this, 8), Ui.dp(this, 18), 0);
        final android.widget.EditText user = new android.widget.EditText(this);
        user.setHint("اسم المستخدم");
        user.setText(SecurePrefs.get(this, "smcUser"));
        box.addView(user);
        final android.widget.EditText pass = new android.widget.EditText(this);
        pass.setHint("كلمة السر");
        pass.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        if (!SecurePrefs.get(this, "smcPass").isEmpty()) pass.setText(SecurePrefs.get(this, "smcPass"));
        box.addView(pass);
        TextView note = Ui.muted(this, "بتتحفظ مشفّرة على الجهاز — استخدمها بس لو مفيش حد تاني بيستخدم الموبايل.", 10.5f);
        note.setPadding(0, Ui.dp(this, 6), 0, 0);
        box.addView(note);

        Ui.dialog(this)
                .setTitle("بيانات دخول المجالس")
                .setView(box)
                .setPositiveButton("حفظ", new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) {
                        SecurePrefs.put(SmcActivity.this, "smcUser", user.getText().toString().trim());
                        SecurePrefs.put(SmcActivity.this, "smcPass", pass.getText().toString());
                        toast("اتحفظت مشفّرة");
                    }
                })
                .setNeutralButton("امسح", new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) {
                        SecurePrefs.put(SmcActivity.this, "smcUser", "");
                        SecurePrefs.put(SmcActivity.this, "smcPass", "");
                        toast("اتمسحت");
                    }
                })
                .setNegativeButton("إلغاء", null)
                .show();
    }

    private void showMenu(View anchor) {
        android.widget.PopupMenu pm = new android.widget.PopupMenu(this, anchor);
        pm.getMenu().add(0, 1, 0, desktop ? "عرض الموبايل" : "عرض سطح المكتب");
        pm.getMenu().add(0, 2, 1, "فتح في المتصفح");
        pm.getMenu().add(0, 5, 2, "بيانات دخول المجالس");
        pm.getMenu().add(0, 3, 3, "مسح بيانات الدخول");
        pm.getMenu().add(0, 4, 3, "رجوع للرئيسية");
        pm.setOnMenuItemClickListener(new android.widget.PopupMenu.OnMenuItemClickListener() {
            @Override public boolean onMenuItemClick(android.view.MenuItem item) {
                if (item.getItemId() == 1) {
                    desktop = !desktop;
                    WebSettings s = web.getSettings();
                    s.setUseWideViewPort(desktop);
                    s.setLoadWithOverviewMode(desktop);
                    if (desktop) s.setUserAgentString(s.getUserAgentString().replace("Mobile", ""));
                    load(web.getUrl() == null ? HOME : web.getUrl());
                    return true;
                }
                if (item.getItemId() == 2) {
                    try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(web.getUrl()))); }
                    catch (Throwable t) { toast("مفيش متصفح"); }
                    return true;
                }
                if (item.getItemId() == 3) {
                    try {
                        CookieManager.getInstance().removeAllCookies(null);
                        CookieManager.getInstance().flush();
                        android.webkit.WebStorage.getInstance().deleteAllData();
                        web.clearCache(true);
                        toast("اتمسحت بيانات الدخول");
                        load(HOME);
                    } catch (Throwable t) { toast("تعذر المسح"); }
                    return true;
                }
                if (item.getItemId() == 5) { credentialsDialog(); return true; }
                if (item.getItemId() == 4) { finish(); return true; }
                return false;
            }
        });
        pm.show();
    }

    private void load(String url) {
        hideError();
        try { web.loadUrl(url == null ? HOME : url); } catch (Throwable t) { showError("تعذر التحميل: " + t); }
    }

    private void goBack() {
        try {
            if (web != null && web.canGoBack()) { web.goBack(); return; }
        } catch (Throwable ignored) {}
        // مفيش صفحة قبلها → نرجع للتطبيق مباشرة (مش نقفل ونخرج)
        finish();
    }

    /** مفيش صفحة قبلها: نسأل قبل ما نقفل المتصفح. */
    private void confirmExit() {
        Ui.dialog(this)
                .setTitle("تقفل المتصفح؟")
                .setMessage("مفيش صفحة قبل دي — هل تقفل المجالس وترجع للرئيسية؟")
                .setPositiveButton("اقفل", new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) { finish(); }
                })
                .setNegativeButton("كمّل", null)
                .show();
    }

    @Override public void onBackPressed() { goBack(); }

    private void showError(String msg) {
        errorText.setText(msg);
        errorView.setVisibility(View.VISIBLE);
        bar.setVisibility(View.GONE);
    }

    private void hideError() { errorView.setVisibility(View.GONE); }

    private void toast(String s) { android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_SHORT).show(); }

    /** تحميل بالـDownloadManager لمجلد التنزيلات، بكوكيز الجلسة. */
    private void download(String url, String ua, String cd, String mime) {
        try {
            String name = URLUtil.guessFileName(url, cd, mime);
            DownloadManager.Request r = new DownloadManager.Request(Uri.parse(url));
            r.setMimeType(mime);
            String cookie = CookieManager.getInstance().getCookie(url);
            if (cookie != null) r.addRequestHeader("Cookie", cookie);
            if (ua != null) r.addRequestHeader("User-Agent", ua);
            r.setTitle(name);
            r.setDescription("تنزيل من المجالس المتخصصة");
            r.allowScanningByMediaScanner();
            r.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            // بننزّل في مجلد التطبيق عشان نقدر نستورده في Scanak
            java.io.File dir = new java.io.File(getExternalFilesDir(null), "smc");
            if (!dir.exists()) dir.mkdirs();
            lastDownloadName = name;
            r.setDestinationInExternalFilesDir(SmcActivity.this, null, "smc/" + name);
            DownloadManager dm = (DownloadManager) getSystemService(Context.DOWNLOAD_SERVICE);
            if (dm == null) { toast("مش قادر أنزّل الملف"); return; }
            lastDownloadId = dm.enqueue(r);
            toast("بدأ تنزيل: " + name);
        } catch (Throwable t) {
            toast("تعذر التنزيل: " + t.getClass().getSimpleName());
        }
    }

    private boolean isOwn(Uri u) {
        String h = u == null ? "" : u.getHost();
        return h != null && (h.equals("smcegy.com") || h.endsWith(".smcegy.com"));
    }

    private class Inner extends WebViewClient {
        @Override public void onPageFinished(WebView v, String url) {
            super.onPageFinished(v, url);
            try { CookieManager.getInstance().flush(); } catch (Throwable ignored) {}
            injectStartAll();
            autoFillLogin();
            if (pendingRun) {
                pendingRun = false;
                Diag.log("smc", "[start] resumed after navigate");
                withDecisionPage(new Runnable() {
                    @Override public void run() {
                        Diag.log("start", "[start] proceed");
                        flowPanel.setVisibility(View.VISIBLE);
                        SmcFlow.get().setAutoSave(!askBeforeSave());
                        SmcFlow.get().setContext(SmcActivity.this);
                        SmcFlow.get().start();
                    }
                });
            }
        }

        @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest req) {
            return handle(req.getUrl());
        }
        @Override public boolean shouldOverrideUrlLoading(WebView v, String url) {
            return handle(Uri.parse(url));
        }
        private boolean handle(Uri u) {
            if (u == null) return false;
            String scheme = u.getScheme() == null ? "" : u.getScheme().toLowerCase();
            if (scheme.equals("mailto") || scheme.equals("tel") || scheme.equals("sms")
                    || scheme.equals("whatsapp") || scheme.equals("intent")) {
                try { startActivity(new Intent(Intent.ACTION_VIEW, u)); } catch (Throwable ignored) {}
                return true;
            }
            if (isOwn(u)) return false;
            try { startActivity(new Intent(Intent.ACTION_VIEW, u)); } catch (Throwable ignored) {}
            return true;
        }
        @Override public void onReceivedError(WebView v, WebResourceRequest req, WebResourceError err) {
            if (req != null && req.isForMainFrame()) {
                showError("تعذر فتح الصفحة — اتأكد من النت وجرّب تاني");
            }
        }
        @Override public void onReceivedSslError(WebView v, android.webkit.SslErrorHandler handler,
                                                 android.net.http.SslError error) {
            String host = error == null || error.getUrl() == null ? "" : Uri.parse(error.getUrl()).getHost();
            if (host != null && (host.equals("smcegy.com") || host.endsWith(".smcegy.com"))) {
                handler.proceed();   // نطاق المجالس بس (شهادة UPA الناقصة)
            } else {
                handler.cancel();
            }
        }
    }

    private final android.content.BroadcastReceiver dlDone = new android.content.BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            long id = i.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1);
            if (id != lastDownloadId) return;
            try {
                java.io.File dir = new java.io.File(getExternalFilesDir(null), "smc");
                java.io.File f = new java.io.File(dir, lastDownloadName == null ? "" : lastDownloadName);
                if (!f.exists() || f.length() < 100) { toast("التنزيل فشل"); return; }
                String n = f.getName().toLowerCase();
                if (n.endsWith(".pdf")) {
                    importPdf(f);
                } else {
                    toast("اتنزّل: " + f.getName() + " (في مجلد Scanak)");
                }
            } catch (Throwable t) {
                toast("تعذر استيراد الملف: " + t.getClass().getSimpleName());
            }
        }
    };

    /** استيراد PDF من الموقع كصفحات في مستند جديد جوه Scanak. */
    private void importPdf(final java.io.File f) {
        toast("جارٍ استيراد الملف في Scanak…");
        new Thread(new Runnable() {
            @Override public void run() {
                int ok = 0;
                String docId = null;
                android.graphics.pdf.PdfRenderer renderer = null;
                android.os.ParcelFileDescriptor pfd = null;
                try {
                    String folder = Store.defaultFolder(SmcActivity.this);
                    Store.Doc doc = Store.createDoc(SmcActivity.this,
                            Store.nextSerialName(SmcActivity.this, folder), folder);
                    docId = doc.id;
                    pfd = android.os.ParcelFileDescriptor.open(f, android.os.ParcelFileDescriptor.MODE_READ_ONLY);
                    renderer = new android.graphics.pdf.PdfRenderer(pfd);
                    int count = Math.min(renderer.getPageCount(), 200);
                    for (int p = 0; p < count; p++) {
                        android.graphics.pdf.PdfRenderer.Page page = renderer.openPage(p);
                        int w = page.getWidth() * 2, h = page.getHeight() * 2;
                        if (w < 40 || h < 40) { page.close(); continue; }
                        android.graphics.Bitmap bmp = android.graphics.Bitmap.createBitmap(w, h,
                                android.graphics.Bitmap.Config.ARGB_8888);
                        bmp.eraseColor(0xFFFFFFFF);
                        page.render(bmp, null, null,
                                android.graphics.pdf.PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                        page.close();
                        String pid = "s" + System.currentTimeMillis() + "_" + p;
                        Img.saveJpeg(bmp, Store.procFile(SmcActivity.this, doc.id, pid), 92);
                        bmp.recycle();
                        doc.pages.add(pid);
                        ok++;
                    }
                    doc.modified = System.currentTimeMillis();
                    if (ok > 0) Store.save(SmcActivity.this, doc);
                    else Store.deleteDoc(SmcActivity.this, doc.id);
                } catch (Throwable t) {
                    Diag.log("smc", "importPdf fail " + t);
                } finally {
                    try { if (renderer != null) renderer.close(); } catch (Throwable ignored) {}
                    try { if (pfd != null) pfd.close(); } catch (Throwable ignored) {}
                }
                final int done = ok;
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (done > 0) toast("اتضاف " + done + " صفحة من الملف في Scanak ✓");
                        else toast("الملف مفيهوش صفحات قابلة للاستيراد");
                    }
                });
            }
        }).start();
    }

    @Override protected void onResume() {
        super.onResume();
        // الثيم اتغيّر واحنا في الخلفية؟ نعيد بناء الشاشة عشان الألوان تبقى صح
        if (themeSeen != 0 && themeSeen != Ui.themeStamp) { themeSeen = Ui.themeStamp; recreate(); return; }
        try {
            registerReceiver(dlDone, new android.content.IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE));
        } catch (Throwable ignored) {}
    }

    @Override protected void onPause() {
        try { unregisterReceiver(dlDone); } catch (Throwable ignored) {}
        try { CookieManager.getInstance().flush(); } catch (Throwable ignored) {}
        super.onPause();
    }

    @Override protected void onDestroy() {
        SmcFlow.get().detach(web);
        try { if (web != null) { web.loadUrl("about:blank"); web.destroy(); } } catch (Throwable ignored) {}
        super.onDestroy();
    }
}
