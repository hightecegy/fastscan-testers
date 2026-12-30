package com.mahmoud.fastscanner;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentValues;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.drawable.GradientDrawable;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.LruCache;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;
import com.mahmoud.fastscanner.Sessions;
import com.mahmoud.fastscanner.Store;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/* loaded from: classes.dex */
public class MainActivity extends Activity {
    private int themeSeen;
    private static final int REQ_GALLERY = 51;
    private static final int REQ_PDF = 52;
    String galleryTargetDocId;
    String galleryTargetSessionId;
    String openDocId;
    String openSessionId;
    boolean showSettings;
    int settingsGroup = 0;   // الشريحة اللي المستخدم واقف عليها في الإعدادات (بتفضل بعد إعادة الرسم)
    private int suffixCounter;
    String searchQuery = "";
    String activeFolder = "";
    private final LruCache<String, Bitmap> thumbCache = new LruCache<String, Bitmap>(8388608) { // from class: com.mahmoud.fastscanner.MainActivity.1
        /* JADX INFO: Access modifiers changed from: protected */
        @Override // android.util.LruCache
        public int sizeOf(String str, Bitmap bitmap) {
            return bitmap.getByteCount();
        }
    };

    /* JADX INFO: Access modifiers changed from: private */
    /* loaded from: classes.dex */
    public interface CycleListener {
        void onPick(int i);
    }

    @Override // android.app.Activity
    protected void onCreate(Bundle bundle) {
        super.onCreate(bundle);
        MlKitInit.ensure(this);
        Ui.applyTheme(this);
        Ui.lockLtr(this);
        themeSeen = Ui.themeStamp;
        Img.appCtx = getApplicationContext();
        Img.loadPrefs(this);
        Crash.install(this);
        Sessions.resumeAll(this);
        showLibrary();
        try {
            android.content.Intent it = getIntent();
            if (it != null && it.getStringExtra("importFolder") != null) {
                ArrayList<Uri> uris = it.getParcelableArrayListExtra("importUris");
                importUrisIntoFolder(it.getStringExtra("importFolder"), uris);
            }
        } catch (Throwable t) { Diag.log("import", "handoff fail " + t); }
    }

    @Override // android.app.Activity
    protected void onResume() {
        super.onResume();
        Sessions.listener = new Sessions.Listener() { // from class: com.mahmoud.fastscanner.MainActivity.2
            @Override // com.mahmoud.fastscanner.Sessions.Listener
            public void onSessionsChanged() {
                MainActivity.this.runOnUiThread(new Runnable() { // from class: com.mahmoud.fastscanner.MainActivity.2.1
                    @Override // java.lang.Runnable
                    public void run() {
                        if (MainActivity.this.showSettings) {
                            return;
                        }
                        if (MainActivity.this.openSessionId != null) {
                            MainActivity.this.showSession(MainActivity.this.openSessionId);
                        } else if (MainActivity.this.openDocId == null) {
                            MainActivity.this.showLibrary();
                        }
                    }
                });
            }
        };
        if (!this.showSettings) {
            String str = this.openSessionId;
            if (str == null) {
                String str2 = this.openDocId;
                if (str2 == null) {
                    showLibrary();
                    return;
                } else {
                    showDoc(str2);
                    return;
                }
            }
            showSession(str);
            return;
        }
        showSettings();
    }

    @Override // android.app.Activity
    protected void onPause() {
        Sessions.listener = null;
        super.onPause();
    }

    /* JADX INFO: Access modifiers changed from: private */
    public void toast(String str) {
        Toast.makeText(this, str, 1).show();
    }

    /* JADX INFO: Access modifiers changed from: private */
    /** المجلد اللي المسحات الجديدة بتتحفظ فيه: المختار في الشاشة، أو الافتراضي. */
    public String targetFolder() {
        if (activeFolder != null && !activeFolder.isEmpty()) return activeFolder;
        String def = Store.defaultFolder(this);
        return def == null ? "" : def;
    }

    public String autoName() {
        // ترقيم متسلسل داخل المجلد الحالي: Scan_0001، Scan_0002...
        try {
            return Store.nextSerialName(this, activeFolder);
        } catch (Throwable t) {
            return "Scanak " + new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(new Date());
        }
    }

    private String formatDate(long j) {
        return new SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.US).format(new Date(j));
    }

    /* JADX INFO: Access modifiers changed from: private */
    public void showLibrary() {
        try {
            Screens.home(this);
            return;
        } catch (Throwable t) {
            Crash.log(this, "screensHome", t);
        }
        try {
            showLibraryV2();
        } catch (Throwable t) {
            Crash.log(this, "showLibrary", t);
            try {
                showLibraryV1();
            } catch (Throwable t2) {
                Crash.log(this, "showLibraryV1", t2);
                toast("تعذر فتح المكتبة: " + t2);
            }
        }
    }

    /** نسخة آمنة وبسيطة: بتشتغل لو حصل أي خطأ في الواجهة الجديدة. */
    private void showLibraryV1() {
        this.openDocId = null;
        this.openSessionId = null;
        this.showSettings = false;
        FrameLayout frame = new FrameLayout(this);
        frame.setBackgroundColor(Ui.BG);
        LinearLayout root = Ui.column(this);
        root.setPadding(Ui.dp(this, 16), Ui.dp(this, 14), Ui.dp(this, 16), Ui.dp(this, 120));
        root.addView(Ui.title(this, "مسحاتي", 24));
        root.addView(Ui.muted(this, "نسخة آمنة — الواجهة الجديدة اتخطت", 11));
        if (!Crash.lastSummary.isEmpty()) {
            root.addView(Ui.text(this, "السبب: " + Crash.lastSummary, 10, Ui.RED, false));
        }
        LinearLayout list = Ui.column(this);
        root.addView(list);
        try {
            List<Store.Doc> docs = Store.listDocs(this);
            for (final Store.Doc doc : docs) {
                LinearLayout card = Ui.card(this);
                Ui.margins(card, this, 0, 10, 0, 0);
                card.addView(Ui.text(this, doc.name, 16, Ui.TEXT, true));
                card.addView(Ui.text(this, doc.pages.size() + " صفحة  •  "
                        + formatDate(doc.modified), 12, Ui.MUTED, false));
                card.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        try {
                            showDoc(doc.id);
                        } catch (Throwable t) {
                            Crash.log(MainActivity.this, "showDoc", t);
                            toast("تعذر فتح المستند: " + t);
                        }
                    }
                });
                list.addView(card);
            }
            if (docs.isEmpty()) {
                list.addView(Ui.text(this, "لسه مفيش مستندات.", 14, Ui.MUTED, false));
            }
        } catch (Throwable t) {
            Crash.log(this, "fillSimple", t);
            list.addView(Ui.text(this, "تعذر قراءة المستندات: " + t, 12, Ui.RED, false));
        }
        TextView gear = Ui.iconBtn(this, "⚙", Ui.TEXT);
        gear.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                try {
                    showSettings();
                } catch (Throwable t) {
                    Crash.log(MainActivity.this, "settings", t);
                }
            }
        });
        root.addView(gear);
        frame.addView(Ui.scroll(this, root));
        setContentView(frame);
    }

    private void showLibraryV2() {
        this.openDocId = null;
        this.openSessionId = null;
        boolean z = false;
        this.showSettings = false;
        FrameLayout frameLayout = new FrameLayout(this);
        frameLayout.setBackgroundColor(Ui.BG);
        LinearLayout column = Ui.column(this);
        float f = 14.0f;
        column.setPadding(Ui.dp(this, 16.0f), Ui.dp(this, 14.0f), Ui.dp(this, 16.0f), Ui.dp(this, 120.0f));
        float f2 = 1.0f;
        LinearLayout row = Ui.row(this);
        LinearLayout column2 = Ui.column(this);
        column2.addView(Ui.title(this, "مسحاتي", 26.0f));
        column2.addView(Ui.muted(this, "ملفاتك على جهازك — بدون حساب", 11.0f));
        row.addView(column2, Ui.weight(1.0f));
        TextView iconBtn = Ui.iconBtn(this, "⚙", Ui.TEXT);
        iconBtn.setOnClickListener(new View.OnClickListener() { // from class: com.mahmoud.fastscanner.MainActivity.3
            @Override // android.view.View.OnClickListener
            public void onClick(View view) {
                MainActivity.this.showSettings();
            }
        });
        row.addView(iconBtn);
        column.addView(row);
        EditText editText = new EditText(this);
        editText.setHint("ابحث بالاسم أو بالنص داخل المستند…");
        editText.setTextColor(Ui.TEXT);
        editText.setHintTextColor(Ui.MUTED);
        editText.setTypeface(Ui.regular(this));
        editText.setTextSize(13.0f);
        boolean z2 = true;
        editText.setSingleLine(true);
        editText.setBackground(Ui.cardBg(this));
        editText.setPadding(Ui.dp(this, 16.0f), Ui.dp(this, 11.0f), Ui.dp(this, 16.0f), Ui.dp(this, 11.0f));
        editText.setText(this.searchQuery);
        Ui.margins(editText, this, 0, 14, 0, 12);
        column.addView(editText);
        HorizontalScrollView horizontalScrollView = new HorizontalScrollView(this);
        horizontalScrollView.setHorizontalScrollBarEnabled(false);
        LinearLayout row3 = Ui.row(this);
        ArrayList arrayList = new ArrayList();
        arrayList.add("كل الملفات");
        arrayList.addAll(Store.folders(this));
        int i = 0;
        while (i < arrayList.size()) {
            final String str = (String) arrayList.get(i);
            boolean z3 = i == 0 ? z2 : z;
            String str2 = this.activeFolder;
            boolean isEmpty = z3 ? str2.isEmpty() : str.equals(str2);
            TextView text = Ui.text(this, str, 12.0f, isEmpty ? Ui.AMBER : Ui.MUTED, z2);
            GradientDrawable bg = Ui.bg(isEmpty ? Ui.withAlpha(Ui.AMBER, 0.12f) : Ui.CARD, f, this);
            bg.setStroke(Ui.dp(this, f2), isEmpty ? Ui.withAlpha(Ui.AMBER, 0.3f) : Ui.FIELD_STROKE);
            text.setBackground(bg);
            text.setPadding(Ui.dp(this, f), Ui.dp(this, 9.0f), Ui.dp(this, f), Ui.dp(this, 9.0f));
            final boolean z4 = z3;
            Ui.margins(text, this, 0, 0, 8, 0);
            text.setOnClickListener(new View.OnClickListener() { // from class: com.mahmoud.fastscanner.MainActivity.4
                @Override // android.view.View.OnClickListener
                public void onClick(View view) {
                    MainActivity.this.activeFolder = z4 ? "" : str;
                    MainActivity.this.showLibrary();
                }
            });
            if (!z4) {
                text.setOnLongClickListener(new View.OnLongClickListener() {
                    @Override public boolean onLongClick(View view) {
                        MainActivity.this.folderMenu(str);
                        return true;
                    }
                });
            }
            row3.addView(text);
            i++;
            arrayList = arrayList;
            z = false;
            f = 14.0f;
            z2 = true;
            f2 = 1.0f;
        }
        TextView text2 = Ui.text(this, "+ مجلد جديد", 12.0f, Ui.AMBER, true);
        GradientDrawable bg2 = Ui.bg(0, 14.0f, this);
        bg2.setStroke(Ui.dp(this, 1.0f), Ui.withAlpha(Ui.AMBER, 0.45f));
        text2.setBackground(bg2);
        text2.setPadding(Ui.dp(this, 14.0f), Ui.dp(this, 9.0f), Ui.dp(this, 14.0f), Ui.dp(this, 9.0f));
        text2.setOnClickListener(new View.OnClickListener() { // from class: com.mahmoud.fastscanner.MainActivity.5
            @Override // android.view.View.OnClickListener
            public void onClick(View view) {
                MainActivity.this.newFolderDialog();
            }
        });
        row3.addView(text2);
        horizontalScrollView.addView(row3);
        column.addView(horizontalScrollView);

        // ---- كارت الجلسة الجارية (غامق + التالي: N.pdf بالكهرماني) ----
        java.util.List<Sessions.Session> sessList = Sessions.listSessions(this);
        if (sessList != null && !sessList.isEmpty()) {
            final Sessions.Session cur = sessList.get(0);
            LinearLayout card = Ui.column(this);
            card.setBackground(Ui.bg(Ui.CAMERA_BG, 20.0f, this));
            card.setPadding(Ui.dp(this, 16.0f), Ui.dp(this, 14.0f), Ui.dp(this, 16.0f), Ui.dp(this, 14.0f));
            Ui.margins(card, this, 0, 12, 0, 6);

            LinearLayout top = Ui.row(this);
            top.addView(Ui.text(this, cur.name, 15.0f, 0xFFFFFFFF, true), Ui.weight(1.0f));
            TextView open = Ui.text(this, "فتح الجلسة", 11.5f, 0xFFB9C6C2, false);
            open.setPadding(Ui.dp(this, 10.0f), Ui.dp(this, 6.0f), Ui.dp(this, 10.0f), Ui.dp(this, 6.0f));
            GradientDrawable ob = Ui.bg(0, 12.0f, this);
            ob.setStroke(Ui.dp(this, 1.0f), 0x33FFFFFF);
            open.setBackground(ob);
            open.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View view) {
                    MainActivity.this.showSession(cur.id);
                }
            });
            top.addView(open);
            card.addView(top);

            card.addView(Ui.text(this, "ملف PDF جاهز • " + Sessions.formatSize(cur.totalBytes),
                    11.0f, 0xFFB9C6C2, false));

            TextView next = Ui.text(this, "التالي: " + cur.nextNumber + ".pdf", 26.0f,
                    Ui.AMBER_ACCENT, true);
            next.setPadding(0, Ui.dp(this, 6.0f), 0, Ui.dp(this, 2.0f));
            card.addView(next);

            int[] counts = Sessions.statusCounts(this, cur.id);
            String line = (counts != null && counts.length >= 3)
                    ? counts[0] + " جاهز · " + counts[1] + " معالجة · " + counts[2] + " فشل"
                    : cur.doneCount + " ملف";
            card.addView(Ui.text(this, line, 11.0f, 0xFFB9C6C2, false));

            LinearLayout acts = Ui.row(this);
            Ui.margins(acts, this, 0, 10, 0, 0);
            Button cont = Ui.button(this, "استكمال المسح", true);
            cont.setTextSize(13.5f);
            cont.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View view) {
                    MainActivity.this.launchSessionScanner(cur.id);
                }
            });
            acts.addView(cont, Ui.weight(1.0f));
            Button imp = Ui.button(this, "استيراد", false);
            imp.setTextSize(13.0f);
            imp.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View view) {
                    MainActivity.this.galleryTargetSessionId = cur.id;
                    MainActivity.this.galleryTargetDocId = null;
                    MainActivity.this.openGallery();
                }
            });
            Ui.margins(imp, this, 8, 0, 0, 0);
            acts.addView(imp, Ui.weight(1.0f));
            card.addView(acts);
            column.addView(card);
        }
        LinearLayout row4 = Ui.row(this);
        Ui.margins(row4, this, 0, 14, 0, 4);
        Button button = Ui.button(this, "مستند متعدد الصفحات", false);
        button.setTextSize(12.5f);
        button.setOnClickListener(new View.OnClickListener() { // from class: com.mahmoud.fastscanner.MainActivity.6
            @Override // android.view.View.OnClickListener
            public void onClick(View view) {
                MainActivity mainActivity = MainActivity.this;
                MainActivity.this.openScanner(Store.createDoc(mainActivity, mainActivity.autoName(), MainActivity.this.targetFolder()).id, null);
            }
        });
        row4.addView(button, Ui.weight(1.0f));
        Button button2 = Ui.button(this, "استيراد من المعرض", false);
        button2.setTextSize(12.5f);
        button2.setOnClickListener(new View.OnClickListener() { // from class: com.mahmoud.fastscanner.MainActivity.7
            @Override // android.view.View.OnClickListener
            public void onClick(View view) {
                MainActivity mainActivity = MainActivity.this;
                Store.Doc createDoc = Store.createDoc(mainActivity, mainActivity.autoName(), MainActivity.this.targetFolder());
                MainActivity.this.galleryTargetDocId = createDoc.id;
                MainActivity.this.galleryTargetSessionId = null;
                MainActivity.this.openGallery();
            }
        });
        Ui.margins(button2, this, 8, 0, 0, 0);
        row4.addView(button2, Ui.weight(1.0f));
        column.addView(row4);
        View sectionHeader = Ui.sectionHeader(this, "جلسات المسح", "فولدر + PDF مرقم");
        Ui.margins(sectionHeader, this, 0, 16, 0, 6);
        column.addView(sectionHeader);
        LinearLayout column3 = Ui.column(this);
        column.addView(column3);
        fillSessionList(column3);
        View sectionHeader2 = Ui.sectionHeader(this, "أحدث المستندات", null);
        Ui.margins(sectionHeader2, this, 0, 18, 0, 6);
        column.addView(sectionHeader2);
        final LinearLayout column4 = Ui.column(this);
        column.addView(column4);
        fillDocList(column4);
        editText.addTextChangedListener(new TextWatcher() { // from class: com.mahmoud.fastscanner.MainActivity.8
            @Override // android.text.TextWatcher
            public void beforeTextChanged(CharSequence charSequence, int i2, int i3, int i4) {
            }

            @Override // android.text.TextWatcher
            public void onTextChanged(CharSequence charSequence, int i2, int i3, int i4) {
                MainActivity.this.searchQuery = charSequence.toString().trim();
                MainActivity.this.fillDocList(column4);
            }

            @Override // android.text.TextWatcher
            public void afterTextChanged(Editable editable) {
            }
        });
        frameLayout.addView(Ui.scroll(this, column));
        LinearLayout bottomBar = Ui.row(this);
        bottomBar.setBackgroundColor(Ui.BG);
        bottomBar.setPadding(Ui.dp(this, 16.0f), Ui.dp(this, 8.0f), Ui.dp(this, 16.0f), Ui.dp(this, 14.0f));
        Button newSession = Ui.button(this, "جلسة جديدة", false);
        newSession.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View view) {
                MainActivity.this.newSessionDialog();
            }
        });
        bottomBar.addView(newSession, Ui.weight(1.0f));
        Button newScan = Ui.button(this, "مسح جديد", true);
        newScan.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View view) {
                MainActivity.this.openScanner(Store.createDoc(MainActivity.this,
                        MainActivity.this.autoName(), MainActivity.this.targetFolder()).id, null);
            }
        });
        Ui.margins(newScan, this, 8, 0, 0, 0);
        bottomBar.addView(newScan, Ui.weight(1.0f));
        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.gravity = 80;
        frameLayout.addView(bottomBar, blp);
        setContentView(frameLayout);
    }

    /** قائمة المجلد: إعادة تسمية / حذف — كلها جوّه التطبيق (مفيش رسائل نظام). */
    public void folderMenu(final String folder) {
        final android.app.Dialog d = new android.app.Dialog(this);
        LinearLayout box = Ui.column(this);
        box.setBackground(Ui.bg(Ui.CARD, 20, this));
        box.setPadding(Ui.dp(this, 18), Ui.dp(this, 16), Ui.dp(this, 18), Ui.dp(this, 16));
        box.addView(Ui.title(this, folder, 18));
        box.addView(Ui.muted(this, Store.countInFolder(this, folder) + " ملف", 11));
        TextView rename = Ui.text(this, "إعادة تسمية", 15, Ui.TEXT, true);
        rename.setPadding(0, Ui.dp(this, 14), 0, Ui.dp(this, 14));
        rename.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                d.dismiss();
                renameFolderDialog(folder);
            }
        });
        box.addView(rename);
        box.addView(Ui.divider(this));
        TextView del = Ui.text(this, "حذف المجلد", 15, Ui.RED, true);
        del.setPadding(0, Ui.dp(this, 14), 0, Ui.dp(this, 14));
        del.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                d.dismiss();
                deleteFolderDialog(folder);
            }
        });
        box.addView(del);
        Button cancel = Ui.button(this, "إلغاء", false);
        Ui.margins(cancel, this, 0, 12, 0, 0);
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { d.dismiss(); }
        });
        box.addView(cancel);
        d.setContentView(box);
        if (d.getWindow() != null) d.getWindow().setBackgroundDrawableResource(android.R.color.transparent);
        d.show();
    }

    /** إعادة تسمية مجلد بنافذة جوّه التطبيق. */
    public void renameFolderDialog(final String folder) {
        final android.app.Dialog d = new android.app.Dialog(this);
        LinearLayout box = Ui.column(this);
        box.setBackground(Ui.bg(Ui.CARD, 20, this));
        box.setPadding(Ui.dp(this, 18), Ui.dp(this, 16), Ui.dp(this, 18), Ui.dp(this, 16));
        box.addView(Ui.title(this, "إعادة تسمية المجلد", 17));
        final EditText input = new EditText(this);
        input.setText(folder);
        input.setTextColor(Ui.TEXT);
        input.setTypeface(Ui.regular(this));
        input.setTextSize(15f);
        input.setSingleLine(true);
        input.setBackground(Ui.cardBg(this));
        input.setPadding(Ui.dp(this, 14), Ui.dp(this, 10), Ui.dp(this, 14), Ui.dp(this, 10));
        Ui.margins(input, this, 0, 12, 0, 0);
        box.addView(input);
        final TextView err = Ui.text(this, "", 11, Ui.RED, false);
        box.addView(err);
        Button ok = Ui.button(this, "حفظ", true);
        Ui.margins(ok, this, 0, 10, 0, 0);
        ok.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                String name = input.getText().toString().trim();
                if (name.isEmpty()) { err.setText("اكتب اسم للمجلد"); return; }
                if (name.equals(folder)) { d.dismiss(); return; }
                if (!Store.renameFolder(MainActivity.this, folder, name)) {
                    err.setText("الاسم مستخدم بالفعل");
                    return;
                }
                if (activeFolder.equals(folder)) activeFolder = name;
                d.dismiss();
                showLibrary();
            }
        });
        box.addView(ok);
        Button cancel = Ui.button(this, "إلغاء", false);
        Ui.margins(cancel, this, 0, 8, 0, 0);
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { d.dismiss(); }
        });
        box.addView(cancel);
        d.setContentView(box);
        if (d.getWindow() != null) d.getWindow().setBackgroundDrawableResource(android.R.color.transparent);
        d.show();
    }

    /** حذف مجلد: الملفات بترجع للمجلد الرئيسي. */
    public void deleteFolderDialog(final String folder) {
        final android.app.Dialog d = new android.app.Dialog(this);
        LinearLayout box = Ui.column(this);
        box.setBackground(Ui.bg(Ui.CARD, 20, this));
        box.setPadding(Ui.dp(this, 18), Ui.dp(this, 16), Ui.dp(this, 18), Ui.dp(this, 16));
        box.addView(Ui.title(this, "حذف «" + folder + "»؟", 17));
        box.addView(Ui.muted(this, "الملفات (" + Store.countInFolder(this, folder)
                + ") هترجع للمجلد الرئيسي. مفيش ملف هيتحذف.", 12));
        Button ok = Ui.button(this, "احذف المجلد", true);
        Ui.margins(ok, this, 0, 14, 0, 0);
        ok.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Store.deleteFolder(MainActivity.this, folder);
                if (activeFolder.equals(folder)) activeFolder = "";
                d.dismiss();
                showLibrary();
            }
        });
        box.addView(ok);
        Button cancel = Ui.button(this, "إلغاء", false);
        Ui.margins(cancel, this, 0, 8, 0, 0);
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { d.dismiss(); }
        });
        box.addView(cancel);
        d.setContentView(box);
        if (d.getWindow() != null) d.getWindow().setBackgroundDrawableResource(android.R.color.transparent);
        d.show();
    }

    /* JADX INFO: Access modifiers changed from: private */
    public void confirmDeleteSession(final Sessions.Session session) {
        int[] statusCounts = Sessions.statusCounts(this, session.id);
        Ui.dialog(this).setTitle("تأكيد الحذف").setMessage("هتحذف جلسة «" + session.name + "» وكل ملفاتها (" + statusCounts[0] + " ملف PDF" + (statusCounts[1] > 0 ? " + " + statusCounts[1] + " قيد المعالجة" : "") + ") من التنزيلات/FastScanner/" + session.name + ". مفيش رجوع.").setPositiveButton("احذف", new DialogInterface.OnClickListener() { // from class: com.mahmoud.fastscanner.MainActivity.10
            @Override // android.content.DialogInterface.OnClickListener
            public void onClick(DialogInterface dialogInterface, int i) {
                String str;
                int deleteSession = Sessions.deleteSession(MainActivity.this, session.id);
                MainActivity mainActivity = MainActivity.this;
                if (deleteSession > 0) {
                    str = "اتحذفت الجلسة و" + deleteSession + " ملف";
                } else {
                    str = "اتحذف سجل الجلسة (مفيش ملفات كانت في الفولدر)";
                }
                mainActivity.toast(str);
                MainActivity.this.showLibrary();
            }
        }).setNegativeButton("إلغاء", (DialogInterface.OnClickListener) null).show();
    }

    /* JADX INFO: Access modifiers changed from: private */
    public void showTextDialog(final String str, final Store.Doc doc) {
        ScrollView scrollView = new ScrollView(this);
        TextView text = Ui.text(this, str, 14.0f, Ui.TEXT, false);
        text.setTextIsSelectable(true);
        text.setPadding(Ui.dp(this, 16.0f), Ui.dp(this, 12.0f), Ui.dp(this, 16.0f), Ui.dp(this, 12.0f));
        scrollView.addView(text);
        Ui.dialog(this).setTitle("النص المستخرج").setView(scrollView).setPositiveButton("نسخ", new DialogInterface.OnClickListener() { // from class: com.mahmoud.fastscanner.MainActivity.14
            @Override // android.content.DialogInterface.OnClickListener
            public void onClick(DialogInterface dialogInterface, int i) {
                ((ClipboardManager) MainActivity.this.getSystemService("clipboard")).setPrimaryClip(ClipData.newPlainText("Scanak", str));
                MainActivity.this.toast("اتنسخ النص");
            }
        }).setNeutralButton("تسمية ذكية", new DialogInterface.OnClickListener() { // from class: com.mahmoud.fastscanner.MainActivity.13
            @Override // android.content.DialogInterface.OnClickListener
            public void onClick(DialogInterface dialogInterface, int i) {
                MainActivity.this.suggestName(doc, str);
            }
        }).setNegativeButton("حفظ Word", new DialogInterface.OnClickListener() { // from class: com.mahmoud.fastscanner.MainActivity.12
            @Override // android.content.DialogInterface.OnClickListener
            public void onClick(DialogInterface dialogInterface, int i) {
                MainActivity.this.saveDocx(str);
            }
        }).setNegativeButton("إغلاق", (DialogInterface.OnClickListener) null).show();
    }

    /* JADX INFO: Access modifiers changed from: private */
    public void saveDocx(final String str) {
        new Thread(new Runnable() { // from class: com.mahmoud.fastscanner.MainActivity.15
            @Override // java.lang.Runnable
            public void run() {
                String str2 = "Scanak " + new SimpleDateFormat("yyyy-MM-dd HH-mm", Locale.US).format(new Date()) + ".docx";
                File file = new File(MainActivity.this.getCacheDir(), "scanak-export.docx");
                final boolean[] z = {false};
                try {
                    if (Docx.write(file, str2, str)) {
                        ContentValues contentValues = new ContentValues();
                        contentValues.put("_display_name", str2);
                        contentValues.put("mime_type", "application/vnd.openxmlformats-officedocument.wordprocessingml.document");
                        contentValues.put("relative_path", Environment.DIRECTORY_DOWNLOADS + "/FastScanner");
                        Uri insert = MainActivity.this.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, contentValues);
                        if (insert != null) {
                            OutputStream openOutputStream = MainActivity.this.getContentResolver().openOutputStream(insert);
                            FileInputStream fileInputStream = new FileInputStream(file);
                            byte[] bArr = new byte[8192];
                            while (true) {
                                int read = fileInputStream.read(bArr);
                                if (read <= 0) {
                                    break;
                                } else {
                                    openOutputStream.write(bArr, 0, read);
                                }
                            }
                            fileInputStream.close();
                            openOutputStream.close();
                            z[0] = true;
                        }
                    }
                } catch (Exception e) {
                } catch (Throwable th) {
                    file.delete();
                    throw th;
                }
                file.delete();
                MainActivity.this.runOnUiThread(new Runnable() { // from class: com.mahmoud.fastscanner.MainActivity.15.1
                    @Override // java.lang.Runnable
                    public void run() {
                        MainActivity.this.toast(z[0] ? "اتحفظ ملف Word في التنزيلات/FastScanner" : "تعذر حفظ ملف Word");
                    }
                });
            }
        }).start();
    }

    /* JADX INFO: Access modifiers changed from: private */
    public void newFolderDialog() {
        final EditText editText = new EditText(this);
        editText.setHint("اسم المجلد");
        editText.setSingleLine(true);
        Ui.dialog(this).setTitle("مجلد جديد").setView(editText).setPositiveButton("إنشاء", new DialogInterface.OnClickListener() { // from class: com.mahmoud.fastscanner.MainActivity.16
            @Override // android.content.DialogInterface.OnClickListener
            public void onClick(DialogInterface dialogInterface, int i) {
                String trim = editText.getText().toString().trim();
                if (trim.isEmpty()) {
                    return;
                }
                MainActivity.this.activeFolder = trim;
                MainActivity.this.toast("المجلد «" + trim + "» جاهز — أي مستند جديد هيتحفظ فيه");
                MainActivity.this.showLibrary();
            }
        }).setNegativeButton("إلغاء", (DialogInterface.OnClickListener) null).show();
    }

    /* JADX INFO: Access modifiers changed from: private */
    public void moveDocDialog(final Store.Doc doc) {
        List<String> folders = Store.folders(this);
        folders.add(0, "بدون مجلد");
        final String[] strArr = (String[]) folders.toArray(new String[0]);
        Ui.dialog(this).setTitle("نقل «" + doc.name + "» إلى").setItems(strArr, new DialogInterface.OnClickListener() { // from class: com.mahmoud.fastscanner.MainActivity.17
            @Override // android.content.DialogInterface.OnClickListener
            public void onClick(DialogInterface dialogInterface, int i) {
                doc.folder = i == 0 ? "" : strArr[i];
                Store.save(MainActivity.this, doc);
                MainActivity.this.toast(i == 0 ? "اتشال من المجلد" : "اتنقل إلى «" + strArr[i] + "»");
                MainActivity.this.showDoc(doc.id);
            }
        }).show();
    }

    /* JADX INFO: Access modifiers changed from: private */
    public void suggestName(final Store.Doc doc, String str) {
        String str2;
        String[] split = str.split("\n");
        int length = split.length;
        int i = 0;
        while (true) {
            if (i >= length) {
                str2 = "";
                break;
            }
            str2 = split[i].trim();
            if (str2.length() >= 6 && str2.length() <= 60) {
                break;
            } else {
                i++;
            }
        }
        if (str2.isEmpty()) {
            toast("مفيش سطر واضح يصلح كاسم");
            return;
        }
        final EditText editText = new EditText(this);
        editText.setText(str2);
        editText.setSingleLine(true);
        Ui.dialog(this).setTitle("اسم مقترح من النص").setMessage("تقدر تعدّله قبل الحفظ").setView(editText).setPositiveButton("استخدم الاسم", new DialogInterface.OnClickListener() { // from class: com.mahmoud.fastscanner.MainActivity.18
            @Override // android.content.DialogInterface.OnClickListener
            public void onClick(DialogInterface dialogInterface, int i2) {
                String trim = editText.getText().toString().trim();
                if (trim.isEmpty()) {
                    return;
                }
                doc.name = trim;
                Store.save(MainActivity.this, doc);
                MainActivity.this.toast("اتسمّى المستند");
                MainActivity.this.showDoc(doc.id);
            }
        }).setNegativeButton("إلغاء", (DialogInterface.OnClickListener) null).show();
    }

    /* JADX INFO: Access modifiers changed from: private */
    public void newSessionDialog() {
        final EditText editText = new EditText(this);
        String str = "Scanak " + new SimpleDateFormat("yyyy-MM-dd HH-mm", Locale.US).format(new Date());
        editText.setText(str);
        editText.setSelection(str.length());
        editText.setHint("اسم الفولدر");
        Ui.dialog(this).setTitle("جلسة جديدة — سمِّ الفولدر").setMessage("هيتعمل فولدر بالاسم ده داخل التنزيلات/FastScanner، وكل صورة هتتحول فورًا إلى PDF منفصل برقم تسلسلي يبدأ من 1 (1.pdf، 2.pdf…) بهدف حجم " + Sessions.formatTarget(Store.targetKb(this)) + " لكل ملف. تقدر تغيّر هدف الحجم من الإعدادات.").setView(editText).setPositiveButton("ابدأ المسح", new DialogInterface.OnClickListener() { // from class: com.mahmoud.fastscanner.MainActivity.19
            @Override // android.content.DialogInterface.OnClickListener
            public void onClick(DialogInterface dialogInterface, int i) {
                Sessions.Session createSession = Sessions.createSession(MainActivity.this, Sessions.sanitizeFolderName(editText.getText().toString()));
                MainActivity.this.toast("اتعمل فولدر «" + createSession.name + "» في التنزيلات/FastScanner" + (createSession.nextNumber > 1 ? " — هنكمّل الترقيم من " + createSession.nextNumber : ""));
                MainActivity.this.startSessionScanner(createSession.id);
            }
        }).setNegativeButton("إلغاء", (DialogInterface.OnClickListener) null).show();
    }

    /* JADX INFO: Access modifiers changed from: private */
    public void startSessionScanner(final String str) {
        if (checkSelfPermission("android.permission.CAMERA") != 0) {
            Ui.dialog(this).setTitle("صلاحية الكاميرا").setMessage("Scanak بيستخدم الكاميرا لمسح الورق من الحامل العلوي، وكل المعالجة على جهازك من غير إنترنت.").setPositiveButton("متابعة", new DialogInterface.OnClickListener() { // from class: com.mahmoud.fastscanner.MainActivity.20
                @Override // android.content.DialogInterface.OnClickListener
                public void onClick(DialogInterface dialogInterface, int i) {
                    MainActivity.this.launchSessionScanner(str);
                }
            }).setNegativeButton("إلغاء", (DialogInterface.OnClickListener) null).show();
        } else {
            launchSessionScanner(str);
        }
    }

    /* JADX INFO: Access modifiers changed from: private */
    public void launchSessionScanner(String str) {
        Intent intent = new Intent(this, (Class<?>) ScannerActivity.class);
        intent.putExtra("sessionId", str);
        startActivity(intent);
    }

    private void fillSessionList(LinearLayout linearLayout) {
        linearLayout.removeAllViews();
        List<Sessions.Session> listSessions = Sessions.listSessions(this);
        if (listSessions.isEmpty()) {
            View text = Ui.text(this, "لسه مفيش جلسات. دوس «جلسة جديدة»، سمِّ الفولدر، وابدأ قلب الصفحات على الحامل — كل صورة هتطلع PDF مرقم لوحدها.", 14.0f, Ui.MUTED, false);
            Ui.margins(text, this, 0, 8, 0, 0);
            linearLayout.addView(text);
            return;
        }
        for (final Sessions.Session session : listSessions) {
            int[] statusCounts = Sessions.statusCounts(this, session.id);
            LinearLayout card = Ui.card(this);
            Ui.margins(card, this, 0, 8, 0, 0);
            card.addView(Ui.text(this, "📁 " + session.name, 17.0f, Ui.TEXT, true));
            StringBuilder sb = new StringBuilder();
            sb.append(statusCounts[0]).append(" ملف PDF جاهز");
            if (statusCounts[1] > 0) {
                sb.append("  •  قيد المعالجة: ").append(statusCounts[1]);
            }
            if (statusCounts[2] > 0) {
                sb.append("  •  فشل: ").append(statusCounts[2]);
            }
            sb.append("  •  الحجم الكلي: ").append(Sessions.formatSize(session.totalBytes));
            if (statusCounts[0] > 0) {
                sb.append("  •  المتوسط: ").append(Sessions.formatSize(session.totalBytes / statusCounts[0]));
            }
            sb.append("\nالتالي: ").append(session.nextNumber).append(".pdf  •  ").append(formatDate(session.modified)).append("  •  التنزيلات/FastScanner/").append(session.name);
            card.addView(Ui.text(this, sb.toString(), 13.0f, Ui.MUTED, false));
            LinearLayout row = Ui.row(this);
            Ui.margins(row, this, 0, 10, 0, 0);
            Button button = Ui.button(this, "استكمال بالسكانر", true);
            button.setOnClickListener(new View.OnClickListener() { // from class: com.mahmoud.fastscanner.MainActivity.21
                @Override // android.view.View.OnClickListener
                public void onClick(View view) {
                    MainActivity.this.startSessionScanner(session.id);
                }
            });
            row.addView(button, Ui.weight(1.0f));
            Button button2 = Ui.button(this, "فتح الجلسة", false);
            button2.setOnClickListener(new View.OnClickListener() { // from class: com.mahmoud.fastscanner.MainActivity.22
                @Override // android.view.View.OnClickListener
                public void onClick(View view) {
                    MainActivity.this.showSession(session.id);
                }
            });
            Ui.margins(button2, this, 6, 0, 0, 0);
            row.addView(button2, Ui.weight(1.0f));
            Button dangerButton = Ui.dangerButton(this, "حذف");
            dangerButton.setTextSize(12.0f);
            Ui.margins(dangerButton, this, 6, 0, 0, 0);
            dangerButton.setOnClickListener(new View.OnClickListener() { // from class: com.mahmoud.fastscanner.MainActivity.23
                @Override // android.view.View.OnClickListener
                public void onClick(View view) {
                    MainActivity.this.confirmDeleteSession(session);
                }
            });
            row.addView(dangerButton, Ui.weight(1.0f));
            card.addView(row);
            linearLayout.addView(card);
        }
    }

    /* JADX INFO: Access modifiers changed from: private */
    public void showSession(final String str) {
        try {
            showSessionImpl(str);
        } catch (Throwable t) {
            Crash.log(this, "showSession", t);
            toast("تعذر فتح الجلسة: " + t);
            try {
                showLibraryV1();
            } catch (Throwable ignored) {
            }
        }
    }

    public void showSessionImpl(final String str) {
        Sessions.Session s = Sessions.loadSession(this, str);
        if (s == null) {
            showLibrary();
            return;
        }
        this.openSessionId = str;
        this.openDocId = null;
        this.showSettings = false;
        int[] counts = Sessions.statusCounts(this, str);
        int done = counts[0];
        int pending = counts[1];
        int failed = counts[2];
        int total = done + pending + failed;

        LinearLayout column = Ui.column(this);
        column.setBackgroundColor(Ui.BG);
        column.setPadding(Ui.dp(this, 20.0f), Ui.dp(this, 16.0f), Ui.dp(this, 20.0f), Ui.dp(this, 40.0f));

        LinearLayout head = Ui.row(this);
        ImageView back = Icons.button(this, Icons.BACK, Ui.TEXT, new View.OnClickListener() {
            @Override public void onClick(View view) { MainActivity.this.showLibrary(); }
        });
        head.addView(back);
        LinearLayout titles = Ui.column(this);
        titles.addView(Ui.title(this, s.name, 22.0f));
        titles.addView(Ui.muted(this, "التنزيلات/FastScanner/" + s.name, 11.5f));
        head.addView(titles, Ui.weight(1.0f));
        Ui.margins(titles, this, 12, 0, 0, 0);
        column.addView(head);

        LinearLayout card = Ui.column(this);
        card.setBackground(Ui.bg(Ui.CAMERA_BG, 20.0f, this));
        card.setPadding(Ui.dp(this, 18.0f), Ui.dp(this, 16.0f), Ui.dp(this, 18.0f), Ui.dp(this, 16.0f));
        Ui.margins(card, this, 0, 16, 0, 0);

        LinearLayout cardTop = Ui.row(this);
        cardTop.addView(Ui.text(this, "الملف التالي", 12.0f, 0xFFB9C6C2, true), Ui.weight(1.0f));
        TextView totalChip = Ui.text(this, total + " صفحة", 11.0f, 0xFFB9C6C2, false);
        GradientDrawable tc = Ui.bg(0, 12.0f, this);
        tc.setStroke(Math.max(1, Ui.dp(this, 1)), 0x33FFFFFF);
        totalChip.setBackground(tc);
        totalChip.setPadding(Ui.dp(this, 10.0f), Ui.dp(this, 4.0f), Ui.dp(this, 10.0f), Ui.dp(this, 4.0f));
        cardTop.addView(totalChip);
        card.addView(cardTop);

        TextView next = Ui.text(this, s.nextNumber + ".pdf", 34.0f, Ui.AMBER_ACCENT, true);
        next.setPadding(0, Ui.dp(this, 4.0f), 0, 0);
        card.addView(next);

        card.addView(progressBar(total, done, failed, pending));

        StringBuilder line = new StringBuilder();
        line.append(done).append(" جاهز");
        if (pending > 0) {
            line.append("  ·  ").append(pending).append(" في الطابور");
        }
        if (failed > 0) {
            line.append("  ·  ").append(failed).append(" فشل");
        }
        line.append("  ·  ").append(Sessions.formatSize(s.totalBytes));
        if (done > 0) {
            line.append("  ·  المتوسط ").append(Sessions.formatSize(s.totalBytes / done));
        }
        card.addView(Ui.text(this, line.toString(), 11.5f, 0xFFB9C6C2, false));
        TextView hint = Ui.text(this, "هدف كل ملف: " + Sessions.formatTarget(Store.targetKb(this))
                + "  ·  في الطابور دلوقتي: " + Sessions.queueDepth(), 11.0f, 0xFF7E8F8A, false);
        Ui.margins(hint, this, 0, 6, 0, 0);
        card.addView(hint);
        column.addView(card);

        if (failed > 0) {
            LinearLayout alert = Ui.row(this);
            GradientDrawable ag = Ui.bg(Ui.withAlpha(Ui.RED, 0.10f), 16.0f, this);
            ag.setStroke(Math.max(1, Ui.dp(this, 1)), Ui.withAlpha(Ui.RED, 0.35f));
            alert.setBackground(ag);
            alert.setPadding(Ui.dp(this, 14.0f), Ui.dp(this, 12.0f), Ui.dp(this, 14.0f), Ui.dp(this, 12.0f));
            Ui.margins(alert, this, 0, 12, 0, 0);
            alert.addView(Ui.text(this, "⚠", 18.0f, Ui.RED, true));
            TextView at = Ui.text(this, failed + " صفحة فشلت ومحتاجة إعادة محاولة", 12.5f, Ui.RED, false);
            alert.addView(at, Ui.weight(1.0f));
            Ui.margins(at, this, 10, 0, 0, 0);
            column.addView(alert);
        }

        LinearLayout acts = Ui.row(this);
        Ui.margins(acts, this, 0, 14, 0, 0);
        Button scan = Ui.button(this, "استكمال بالسكانر", true);
        scan.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View view) { MainActivity.this.startSessionScanner(str); }
        });
        acts.addView(scan, Ui.weight(1.0f));
        Button imp = Ui.button(this, "استيراد للجلسة", false);
        imp.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View view) {
                MainActivity.this.galleryTargetSessionId = str;
                MainActivity.this.galleryTargetDocId = null;
                MainActivity.this.openGallery();
            }
        });
        acts.addView(imp, Ui.weight(1.0f));
        Ui.margins(imp, this, 10, 0, 0, 0);
        column.addView(acts);

        if (failed > 0) {
            Button retry = Ui.button(this, "↻ إعادة محاولة الفاشل (" + failed + ")", false);
            retry.setTextColor(Ui.RED);
            Ui.margins(retry, this, 0, 10, 0, 0);
            retry.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View view) {
                    Sessions.retryFailed(MainActivity.this, str);
                    MainActivity.this.toast("بدأت إعادة المحاولة في الخلفية");
                }
            });
            column.addView(retry);
        }

        List<Sessions.Job> jobs = Sessions.listJobs(this, str);
        LinearLayout sh = Ui.sectionHeader(this, "ملفات الجلسة", jobs.size() + " ملف");
        Ui.margins(sh, this, 0, 18, 0, 0);
        column.addView(sh);
        if (jobs.isEmpty()) {
            TextView empty = Ui.text(this, "الجلسة فاضية لسه. دوس «استكمال بالسكانر» وابدأ قلب الصفحات.", 14.0f, Ui.MUTED, false);
            Ui.margins(empty, this, 0, 12, 0, 0);
            column.addView(empty);
        }
        for (final Sessions.Job job : jobs) {
            LinearLayout jc = Ui.card(this);
            jc.setPadding(Ui.dp(this, 12.0f), Ui.dp(this, 12.0f), Ui.dp(this, 12.0f), Ui.dp(this, 12.0f));
            Ui.margins(jc, this, 0, 10, 0, 0);
            LinearLayout r = Ui.row(this);
            ImageView iv = new ImageView(this);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            iv.setBackground(Ui.bg(Ui.CARD2, 12.0f, this));
            iv.setClipToOutline(true);
            r.addView(iv, new LinearLayout.LayoutParams(Ui.dp(this, 46.0f), Ui.dp(this, 60.0f)));
            loadThumb(iv, Sessions.procFile(this, str, job.number), 160);
            LinearLayout info = Ui.column(this);
            Ui.margins(info, this, 12, 0, 0, 0);
            LinearLayout numRow = Ui.row(this);
            numRow.addView(Ui.text(this, job.number + ".pdf", 16.0f, Ui.TEXT, true), Ui.weight(1.0f));
            if ("done".equals(job.status)) {
                numRow.addView(Ui.chip(this, "جاهز", Ui.GREEN));
            } else if ("failed".equals(job.status)) {
                numRow.addView(Ui.chip(this, "فشل", Ui.RED));
            } else {
                numRow.addView(Ui.chip(this, "قيد المعالجة", Ui.AMBER));
            }
            info.addView(numRow);
            String sub;
            if ("done".equals(job.status)) {
                sub = Sessions.formatSize(job.size) + "  ·  جودة " + job.quality + "  ·  " + job.width + "x" + job.height
                        + (job.within ? "" : "  ·  أكبر من الهدف");
            } else if ("failed".equals(job.status)) {
                sub = "فشل: " + job.error;
            } else {
                sub = "قيد المعالجة في الخلفية…";
            }
            info.addView(Ui.text(this, sub, 11.5f, "failed".equals(job.status) ? Ui.RED : Ui.MUTED, false));
            r.addView(info, Ui.weight(1.0f));
            jc.addView(r);
            if ("done".equals(job.status) && job.uri != null && !job.uri.isEmpty()) {
                LinearLayout jacts = Ui.row(this);
                Ui.margins(jacts, this, 0, 10, 0, 0);
                jacts.addView(smallBtn("فتح", new View.OnClickListener() {
                    @Override public void onClick(View view) { MainActivity.this.openJobFile(job, false); }
                }), Ui.weight(1.0f));
                Button share = smallBtn("مشاركة", new View.OnClickListener() {
                    @Override public void onClick(View view) { MainActivity.this.openJobFile(job, true); }
                });
                jacts.addView(share, Ui.weight(1.0f));
                Ui.margins(share, this, 8, 0, 0, 0);
                jc.addView(jacts);
            }
            column.addView(jc);
        }
        setContentView(Ui.scroll(this, column));
    }

    /** شريط تقدم رفيع: جاهز (سماوي) + فشل (أحمر) + باقي (باهت). */
    private LinearLayout progressBar(int total, int done, int failed, int pending) {
        LinearLayout track = Ui.row(this);
        track.setBackground(Ui.bg(0x26FFFFFF, 6.0f, this));
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 8.0f));
        tp.setMargins(0, Ui.dp(this, 12.0f), 0, Ui.dp(this, 6.0f));
        track.setLayoutParams(tp);
        if (total > 0) {
            if (done > 0) {
                track.addView(segView(0xFF2FA79B), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, done));
            }
            if (failed > 0) {
                track.addView(segView(Ui.RED), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, failed));
            }
            if (pending > 0) {
                track.addView(segView(0x33FFFFFF), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, pending));
            }
        }
        return track;
    }

    private View segView(int color) {
        View v = new View(this);
        v.setBackground(Ui.bg(color, 6.0f, this));
        return v;
    }

    /** زر أداة مضغوط: أيقونة فوق تسمية صغيرة — لشريط أدوات المستند. */
    private LinearLayout toolBtn(String glyph, String label, boolean primary, View.OnClickListener onClick) {
        LinearLayout box = Ui.column(this);
        box.setGravity(Gravity.CENTER);
        box.setPadding(Ui.dp(this, 4.0f), Ui.dp(this, 9.0f), Ui.dp(this, 4.0f), Ui.dp(this, 9.0f));
        GradientDrawable g = Ui.bg(primary ? Ui.AMBER : Ui.CARD2, 16.0f, this);
        if (!primary) {
            g.setStroke(Math.max(1, Ui.dp(this, 1)), Ui.FIELD_STROKE);
        }
        box.setBackground(g);
        TextView ic = Ui.text(this, glyph, 17.0f, primary ? Ui.ON_BRAND : Ui.AMBER, true);
        ic.setGravity(Gravity.CENTER);
        box.addView(ic);
        TextView lb = Ui.text(this, label, 10.5f, primary ? Ui.ON_BRAND : Ui.TEXT, true);
        lb.setGravity(Gravity.CENTER);
        lb.setMaxLines(2);
        box.addView(lb);
        box.setOnClickListener(onClick);
        return box;
    }

    /* JADX INFO: Access modifiers changed from: private */
    public void openJobFile(Sessions.Job job, boolean z) {
        try {
            Uri parse = Uri.parse(job.uri);
            if (z) {
                Intent intent = new Intent("android.intent.action.SEND");
                intent.setType("application/pdf");
                intent.putExtra("android.intent.extra.STREAM", parse);
                intent.putExtra("android.intent.extra.SUBJECT", job.number + ".pdf");
                intent.addFlags(1);
                startActivity(Intent.createChooser(intent, "مشاركة " + job.number + ".pdf"));
            } else {
                Intent intent2 = new Intent("android.intent.action.VIEW");
                intent2.setDataAndType(parse, "application/pdf");
                intent2.addFlags(1);
                startActivity(intent2);
            }
        } catch (Exception e) {
            toast("تعذر فتح الملف — هتلاقيه في التنزيلات/FastScanner داخل فولدر الجلسة");
        }
    }

    /* JADX INFO: Access modifiers changed from: private */
    /* JADX WARN: Multi-variable type inference failed */
    public void fillDocList(LinearLayout linearLayout) {
        linearLayout.removeAllViews();
        List<Store.Doc> listDocs = Store.listDocs(this);
        ArrayList<Store.Doc> shown = new ArrayList<Store.Doc>();
        for (Store.Doc doc : listDocs) {
            if (!this.activeFolder.isEmpty() && !this.activeFolder.equals(doc.folder)) {
                continue;
            }
            boolean hit = true;
            if (!this.searchQuery.isEmpty()) {
                String q = this.searchQuery.toLowerCase();
                hit = doc.name.toLowerCase().contains(q);
                if (!hit) {
                    String txt = Store.loadText(this, doc.id).toLowerCase();
                    hit = !txt.isEmpty() && txt.contains(q);
                }
            }
            if (hit) {
                shown.add(doc);
            }
        }
        if (shown.isEmpty()) {
            String msg = listDocs.isEmpty()
                    ? "لسه مفيش مستندات.\nركّب الهاتف على الحامل فوق الورقة ودوس «مسح جديد»."
                    : "لا نتائج مطابقة لبحثك.";
            View text = Ui.text(this, msg, 15.0f, Ui.MUTED, false);
            Ui.margins(text, this, 0, 24, 0, 0);
            linearLayout.addView(text);
            return;
        }
        for (int k = 0; k < shown.size(); k += 2) {
            LinearLayout row = Ui.row(this);
            row.setGravity(Gravity.TOP);
            Ui.margins(row, this, 0, 12, 0, 0);
            row.addView(docTile(shown.get(k)), Ui.weight(1.0f));
            if (k + 1 < shown.size()) {
                View gap = new View(this);
                gap.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(this, 12.0f), 1));
                row.addView(gap);
                row.addView(docTile(shown.get(k + 1)), Ui.weight(1.0f));
            } else {
                row.addView(new View(this), Ui.weight(1.0f));
            }
            linearLayout.addView(row);
        }
    }

    /** كارت مستند في شبكة المكتبة: صورة الصفحة الأولى + الاسم + العدّاد + ⋮ */
    private LinearLayout docTile(final Store.Doc doc) {
        LinearLayout tile = Ui.card(this);
        tile.setPadding(Ui.dp(this, 8.0f), Ui.dp(this, 8.0f), Ui.dp(this, 8.0f), Ui.dp(this, 10.0f));
        FrameLayout frame = new FrameLayout(this);
        ImageView thumb = new ImageView(this);
        thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
        thumb.setBackground(Ui.bg(Ui.CARD2, 14.0f, this));
        thumb.setClipToOutline(true);
        frame.addView(thumb, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 168.0f)));
        if (!doc.pages.isEmpty()) {
            loadThumb(thumb, Store.procFile(this, doc.id, doc.pages.get(0)), 360);
        }
        ImageView more = new ImageView(this);
        more.setImageDrawable(Icons.of(Icons.DOTS, Ui.MUTED));
        more.setScaleType(ImageView.ScaleType.FIT_CENTER);
        more.setPadding(Ui.dp(this, 9.0f), Ui.dp(this, 9.0f), Ui.dp(this, 9.0f), Ui.dp(this, 9.0f));
        FrameLayout.LayoutParams mlp = new FrameLayout.LayoutParams(Ui.dp(this, 34.0f), Ui.dp(this, 34.0f));
        mlp.gravity = Gravity.TOP | Gravity.END;
        mlp.setMargins(0, Ui.dp(this, 6.0f), Ui.dp(this, 6.0f), 0);
        more.setLayoutParams(mlp);
        more.setBackground(Ui.bg(Ui.withAlpha(Ui.CARD, 0.92f), 12.0f, this));
        more.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View view) { MainActivity.this.docMenu(view, doc); }
        });
        frame.addView(more);
        tile.addView(frame);
        TextView name = Ui.text(this, doc.name, 13.5f, Ui.TEXT, true);
        name.setMaxLines(2);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        Ui.margins(name, this, 2, 8, 2, 0);
        tile.addView(name);
        long bytes = 0;
        for (String pg : doc.pages) {
            File pf = Store.procFile(this, doc.id, pg);
            if (pf.exists()) {
                bytes += pf.length();
            }
        }
        String size = bytes >= 1048576
                ? String.format(Locale.US, "%.1f م.ب", bytes / 1048576f)
                : Math.max(1, bytes / 1024) + " ك.ب";
        TextView meta = Ui.text(this, doc.pages.size() + " صفحة · " + size, 11.0f, Ui.MUTED, false);
        Ui.margins(meta, this, 2, 2, 2, 0);
        tile.addView(meta);
        tile.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View view) { MainActivity.this.showDoc(doc.id); }
        });
        return tile;
    }

    /** قائمة ⋮ لكارت المستند. */
    private void docMenu(View anchor, final Store.Doc doc) {
        try {
            docMenuImpl(anchor, doc);
        } catch (Throwable t) {
            Crash.log(this, "docMenu", t);
            toast("تعذر فتح القائمة: " + t);
        }
    }

    private void docMenuImpl(View anchor, final Store.Doc doc) {
        PopupMenu pm = new PopupMenu(this, anchor);
        pm.getMenu().add("فتح");
        pm.getMenu().add("حفظ / مشاركة");
        pm.getMenu().add("إعادة تسمية");
        pm.getMenu().add("نقل إلى مجلد");
        pm.getMenu().add("حذف");
        pm.setOnMenuItemClickListener(new PopupMenu.OnMenuItemClickListener() {
            @Override public boolean onMenuItemClick(android.view.MenuItem item) {
                String t = item.getTitle().toString();
                if ("فتح".equals(t)) {
                    showDoc(doc.id);
                } else if ("حفظ / مشاركة".equals(t)) {
                    showSaveSheet(doc);
                } else if ("إعادة تسمية".equals(t)) {
                    renameDoc(doc);
                } else if ("نقل إلى مجلد".equals(t)) {
                    moveDocDialog(doc);
                } else if ("حذف".equals(t)) {
                    confirmDeleteDoc(doc);
                }
                return true;
            }
        });
        pm.show();
    }

    /** شيت الحفظ: الصيغة + اسم الملف + الحجم + مكان الحفظ. */
    private void showSaveSheet(final Store.Doc doc) {
        try {
            showSaveSheetImpl(doc);
        } catch (Throwable t) {
            Crash.log(this, "showSaveSheet", t);
            toast("تعذر فتح الحفظ: " + t);
        }
    }

    private void showSaveSheetImpl(final Store.Doc doc) {
        if (doc.pages.isEmpty()) {
            toast("المستند فاضي، صوّر صفحات الأول");
            return;
        }
        LinearLayout box = Ui.column(this);
        box.setPadding(Ui.dp(this, 18), Ui.dp(this, 16), Ui.dp(this, 18), Ui.dp(this, 10));
        box.addView(Ui.title(this, "حفظ المستند", 19));
        box.addView(Ui.muted(this, doc.pages.size() + " صفحة  •  "
                + (doc.folder.isEmpty() ? "بدون مجلد" : doc.folder), 11));

        box.addView(Ui.text(this, "اسم الملف", 11.5f, Ui.MUTED, true));
        final EditText name = new EditText(this);
        name.setText(doc.name);
        name.setSelection(doc.name.length());
        name.setTextSize(14);
        name.setTextColor(Ui.TEXT);
        name.setTypeface(Ui.regular(this));
        name.setBackground(Ui.cardBg(this));
        name.setPadding(Ui.dp(this, 12), Ui.dp(this, 8), Ui.dp(this, 12), Ui.dp(this, 8));
        Ui.margins(name, this, 0, 4, 0, 10);
        box.addView(name);

        box.addView(Ui.text(this, "الصيغة", 11.5f, Ui.MUTED, true));
        final boolean[] asPdf = {true};
        LinearLayout fmt = Ui.row(this);
        Ui.margins(fmt, this, 0, 4, 0, 8);
        final Button pdfBtn = Ui.button(this, "PDF — ملف واحد", true);
        pdfBtn.setTextSize(12.5f);
        final Button jpgBtn = Ui.button(this, "صور JPG", false);
        jpgBtn.setTextSize(12.5f);
        pdfBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                asPdf[0] = true;
                pdfBtn.setBackground(Ui.btn3d(MainActivity.this, true, 16));
                jpgBtn.setBackground(Ui.btn3d(MainActivity.this, false, 16));
            }
        });
        jpgBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                asPdf[0] = false;
                pdfBtn.setBackground(Ui.btn3d(MainActivity.this, false, 16));
                jpgBtn.setBackground(Ui.btn3d(MainActivity.this, true, 16));
            }
        });
        fmt.addView(pdfBtn, Ui.weight(1));
        Ui.margins(jpgBtn, this, 8, 0, 0, 0);
        fmt.addView(jpgBtn, Ui.weight(1));
        box.addView(fmt);

        // ---- مقاس الورق ----
        box.addView(Ui.text(this, "مقاس الورق", 11.5f, Ui.MUTED, true));
        final int[] paperCodes = {0, 3, 1};               // A4 · A5 · Letter
        final String[] paperNames = {"A4", "A5", "Letter"};
        LinearLayout paperRow = Ui.row(this);
        paperRow.setBackground(Ui.bg(Ui.CARD2, 14, this));
        paperRow.setPadding(Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4));
        Ui.margins(paperRow, this, 0, 4, 0, 10);
        final TextView[] paperChips = new TextView[3];
        int curPaper = Store.paper(this);
        int selPaper = curPaper == 3 ? 1 : (curPaper == 1 ? 2 : 0);
        for (int k = 0; k < 3; k++) {
            final int idx = k;
            TextView c = Ui.text(this, paperNames[k], 12, Ui.MUTED, false);
            c.setGravity(Gravity.CENTER);
            c.setPadding(0, Ui.dp(this, 9), 0, Ui.dp(this, 9));
            paperChips[k] = c;
            c.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    Store.setPaper(MainActivity.this, paperCodes[idx]);
                    for (int j = 0; j < 3; j++) {
                        boolean on = j == idx;
                        paperChips[j].setTextColor(on ? Ui.TEXT : Ui.MUTED);
                        paperChips[j].setTypeface(on ? Ui.bold(MainActivity.this) : Ui.regular(MainActivity.this));
                        paperChips[j].setBackground(on ? Ui.bg(Ui.CARD, 11, MainActivity.this) : null);
                    }
                }
            });
            LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            paperRow.addView(c, plp);
        }
        for (int j = 0; j < 3; j++) {
            boolean on = j == selPaper;
            paperChips[j].setTextColor(on ? Ui.TEXT : Ui.MUTED);
            paperChips[j].setTypeface(on ? Ui.bold(this) : Ui.regular(this));
            paperChips[j].setBackground(on ? Ui.bg(Ui.CARD, 11, this) : null);
        }
        box.addView(paperRow);

        // ---- هدف الحجم ----
        box.addView(Ui.text(this, "هدف حجم الملف (اختياري)", 11.5f, Ui.MUTED, true));
        final int[] targetKbs = {0, 300, 500, 1024};
        final String[] targetNames = {"بدون حد", "300 ك.ب", "500 ك.ب", "1 م.ب"};
        LinearLayout targetRow = Ui.row(this);
        targetRow.setBackground(Ui.bg(Ui.CARD2, 14, this));
        targetRow.setPadding(Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4));
        Ui.margins(targetRow, this, 0, 4, 0, 10);
        final TextView[] targetChips = new TextView[4];
        int curTarget = Store.targetKb(this);
        int selTarget = 2;
        for (int k = 0; k < 4; k++) if (targetKbs[k] == curTarget) selTarget = k;
        for (int k = 0; k < 4; k++) {
            final int idx = k;
            TextView c = Ui.text(this, targetNames[k], 11.5f, Ui.MUTED, false);
            c.setGravity(Gravity.CENTER);
            c.setPadding(0, Ui.dp(this, 9), 0, Ui.dp(this, 9));
            targetChips[k] = c;
            c.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    Store.prefs(MainActivity.this).edit().putInt("targetKb", targetKbs[idx]).apply();
                    for (int j = 0; j < 4; j++) {
                        boolean on = j == idx;
                        targetChips[j].setTextColor(on ? Ui.TEXT : Ui.MUTED);
                        targetChips[j].setTypeface(on ? Ui.bold(MainActivity.this) : Ui.regular(MainActivity.this));
                        targetChips[j].setBackground(on ? Ui.bg(Ui.CARD, 11, MainActivity.this) : null);
                    }
                }
            });
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            targetRow.addView(c, tlp);
        }
        for (int j = 0; j < 4; j++) {
            boolean on = j == selTarget;
            targetChips[j].setTextColor(on ? Ui.TEXT : Ui.MUTED);
            targetChips[j].setTypeface(on ? Ui.bold(this) : Ui.regular(this));
            targetChips[j].setBackground(on ? Ui.bg(Ui.CARD, 11, this) : null);
        }
        box.addView(targetRow);

        long approxKb = (long) doc.pages.size() * (Store.quality(this) == 2 ? 650
                : Store.quality(this) == 1 ? 380 : 200);
        String size = approxKb >= 1024 ? String.format(Locale.US, "%.1f م.ب", approxKb / 1024f)
                : approxKb + " ك.ب";
        box.addView(Ui.muted(this, "الحجم التقريبي: ~" + size + "  •  جودة "
                + (Store.quality(this) == 2 ? "أعلى" : Store.quality(this) == 1 ? "موصى به" : "أصغر")
                + " (من الإعدادات)", 11));
        box.addView(Ui.muted(this, "مكان الحفظ: التنزيلات/FastScanner/"
                + (doc.folder.isEmpty() ? "" : doc.folder + "/"), 11));

        final AlertDialog dlg = Ui.dialog(this).setView(box).create();
        LinearLayout actions = Ui.row(this);
        Ui.margins(actions, this, 0, 12, 0, 0);
        Button save = Ui.button(this, "حفظ", true);
        save.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                String n = name.getText().toString().trim();
                dlg.dismiss();
                doSave(doc, n.isEmpty() ? doc.name : n, asPdf[0], false);
            }
        });
        actions.addView(save, Ui.weight(1));
        Button share = Ui.button(this, "مشاركة", false);
        share.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                String n = name.getText().toString().trim();
                dlg.dismiss();
                doSave(doc, n.isEmpty() ? doc.name : n, asPdf[0], true);
            }
        });
        Ui.margins(share, this, 8, 0, 0, 0);
        actions.addView(share, Ui.weight(1));
        box.addView(actions);

        dlg.show();
    }

    /** ينفّذ الحفظ/المشاركة في الخلفية. */
    private void doSave(final Store.Doc doc, final String name, final boolean asPdf,
                        final boolean share) {
        toast("جارٍ التجهيز…");
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    if (asPdf) {
                        final File pdf = Exporter.buildPdf(MainActivity.this, doc);
                        if (share) {
                            runOnUiThread(new Runnable() {
                                @Override public void run() {
                                    Exporter.shareFile(MainActivity.this, pdf, "application/pdf", name);
                                }
                            });
                        } else {
                            final String where = Exporter.saveToDownloads(MainActivity.this, pdf,
                                    Exporter.safeName(name) + ".pdf", "application/pdf", doc.folder);
                            runOnUiThread(new Runnable() {
                                @Override public void run() {
                                    toast("اتحفظ PDF في " + where);
                                }
                            });
                        }
                    } else {
                        int n = 0;
                        for (String pg : doc.pages) {
                            Exporter.savePageImage(MainActivity.this, doc, pg);
                            n++;
                        }
                        final int count = n;
                        runOnUiThread(new Runnable() {
                            @Override public void run() {
                                toast("اتحفظت " + count + " صورة JPG في التنزيلات/FastScanner");
                            }
                        });
                    }
                } catch (final Exception e) {
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            toast("فشل الحفظ: " + e.getMessage());
                        }
                    });
                }
            }
        }).start();
    }

    private void loadThumb(final ImageView imageView, final File file, final int i) {
        final String str = file.getAbsolutePath() + "@" + file.lastModified();
        Bitmap bitmap = this.thumbCache.get(str);
        if (bitmap != null) {
            imageView.setImageBitmap(bitmap);
        } else {
            new Thread(new Runnable() { // from class: com.mahmoud.fastscanner.MainActivity.33
                @Override // java.lang.Runnable
                public void run() {
                    final Bitmap loadScaled = Img.loadScaled(file, i);
                    if (loadScaled == null) {
                        return;
                    }
                    MainActivity.this.thumbCache.put(str, loadScaled);
                    MainActivity.this.runOnUiThread(new Runnable() { // from class: com.mahmoud.fastscanner.MainActivity.33.1
                        @Override // java.lang.Runnable
                        public void run() {
                            imageView.setImageBitmap(loadScaled);
                        }
                    });
                }
            }).start();
        }
    }

    /* JADX INFO: Access modifiers changed from: private */
    public void renameDoc(final Store.Doc doc) {
        final EditText editText = new EditText(this);
        editText.setText(doc.name);
        editText.setSelection(doc.name.length());
        Ui.dialog(this).setTitle("إعادة تسمية المستند").setView(editText).setPositiveButton("حفظ", new DialogInterface.OnClickListener() { // from class: com.mahmoud.fastscanner.MainActivity.34
            @Override // android.content.DialogInterface.OnClickListener
            public void onClick(DialogInterface dialogInterface, int i) {
                String trim = editText.getText().toString().trim();
                if (!trim.isEmpty()) {
                    doc.name = trim;
                    Store.save(MainActivity.this, doc);
                    MainActivity.this.onResume();
                }
            }
        }).setNegativeButton("إلغاء", (DialogInterface.OnClickListener) null).show();
    }

    /* JADX INFO: Access modifiers changed from: private */
    public void confirmDeleteDoc(final Store.Doc doc) {
        Ui.dialog(this).setTitle("حذف المستند؟").setMessage("هيتحذف «" + doc.name + "» بصفحاته نهائيًا من الجهاز.").setPositiveButton("حذف", new DialogInterface.OnClickListener() { // from class: com.mahmoud.fastscanner.MainActivity.35
            @Override // android.content.DialogInterface.OnClickListener
            public void onClick(DialogInterface dialogInterface, int i) {
                Store.deleteDoc(MainActivity.this, doc.id);
                MainActivity.this.openDocId = null;
                MainActivity.this.showLibrary();
            }
        }).setNegativeButton("إلغاء", (DialogInterface.OnClickListener) null).show();
    }

    /* JADX INFO: Access modifiers changed from: private */
    public void openScanner(final String str, final String str2) {
        if (checkSelfPermission("android.permission.CAMERA") != 0) {
            Ui.dialog(this).setTitle("صلاحية الكاميرا").setMessage("Scanak بيستخدم الكاميرا لمسح الورق من الحامل العلوي، وكل المعالجة على جهازك من غير إنترنت. لو رفضت، تقدر تستورد صور من المعرض بدل التصوير.").setPositiveButton("متابعة", new DialogInterface.OnClickListener() { // from class: com.mahmoud.fastscanner.MainActivity.36
                @Override // android.content.DialogInterface.OnClickListener
                public void onClick(DialogInterface dialogInterface, int i) {
                    MainActivity.this.startScanner(str, str2);
                }
            }).setNegativeButton("إلغاء", (DialogInterface.OnClickListener) null).show();
        } else {
            startScanner(str, str2);
        }
    }

    /* JADX INFO: Access modifiers changed from: private */
    public void startScanner(String str, String str2) {
        Intent intent = new Intent(this, (Class<?>) ScannerActivity.class);
        intent.putExtra("docId", str);
        if (str2 != null) {
            intent.putExtra("replacePage", str2);
        }
        startActivity(intent);
    }

    /* JADX INFO: Access modifiers changed from: private */
    /** قائمة المستند من شاشة المستندات الجديدة. */
    public void docMenuPublic(View anchor, Store.Doc doc) {
        docMenu(anchor, doc);
    }

    /** «مسح ذكي» — ماسح مستندات جوجل (ML Kit Document Scanner). */
    public void smartScan() {
        SmartScan.launch(this, 0, new SmartScan.Fail() {
            @Override public void onFail(String m) { toast(m); }
        });
    }

    private void importSmartResult(Intent data) {
        com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult r = SmartScan.parse(data);
        if (r == null || r.getPages() == null || r.getPages().isEmpty()) {
            toast("ماسح جوجل رجّع بدون صفحات — جرّب تاني أو استخدم المسح العادي");
            return;
        }
        toast("جارٍ استيراد " + r.getPages().size() + " صفحة من ماسح جوجل…");
        SmartImport.run(this, r, autoName(), targetFolder(), new SmartImport.Callback() {
            @Override public void done(String docId, int pages) {
                if (pages > 0) {
                    toast("اتضافت " + pages + " صفحة من ماسح جوجل ✓");
                    showDoc(docId);
                } else {
                    toast("مفيش صفحات اتضافت — جرّب تاني");
                }
            }
        });
    }

    /** استيراد PDF: كل صفحة بتتحول صورة وتدخل مستند جديد. */
    public void importPdf() {
        try {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("application/pdf");
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivityForResult(i, REQ_PDF);
        } catch (Throwable t) {
            toast("تعذر فتح ملفات PDF: " + t);
        }
    }

    private void importPdfUri(final Uri uri) {
        toast("جارٍ استيراد صفحات PDF…");
        final String name = autoName();
        new Thread(new Runnable() {
            @Override public void run() {
                Store.Doc doc = Store.createDoc(MainActivity.this, name, activeFolder);
                int ok = 0;
                android.os.ParcelFileDescriptor pfd = null;
                android.graphics.pdf.PdfRenderer renderer = null;
                try {
                    pfd = getContentResolver().openFileDescriptor(uri, "r");
                    if (pfd != null) {
                        renderer = new android.graphics.pdf.PdfRenderer(pfd);
                        int count = Math.min(renderer.getPageCount(), 200);
                        for (int p = 0; p < count; p++) {
                            android.graphics.pdf.PdfRenderer.Page page = renderer.openPage(p);
                            int w = page.getWidth() * 2;
                            int h = page.getHeight() * 2;
                            if (w < 40 || h < 40) { page.close(); continue; }
                            Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                            bmp.eraseColor(0xFFFFFFFF);
                            page.render(bmp, null, null, android.graphics.pdf.PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                            page.close();
                            Bitmap out = Img.applyFilter(bmp, Store.filter(MainActivity.this), 0, 0);
                            String pid = "p" + System.currentTimeMillis() + "_" + p;
                            Img.saveJpeg(out, Store.procFile(MainActivity.this, doc.id, pid), 92);
                            out.recycle();
                            bmp.recycle();
                            doc.pages.add(pid);
                            ok++;
                        }
                    }
                } catch (Throwable t) {
                    Crash.log(MainActivity.this, "importPdf", t);
                } finally {
                    try { if (renderer != null) renderer.close(); } catch (Throwable ignored) {}
                    try { if (pfd != null) pfd.close(); } catch (Throwable ignored) {}
                }
                doc.modified = System.currentTimeMillis();
                Store.save(MainActivity.this, doc);
                final int done = ok;
                final String docId = doc.id;
                if (done == 0) {
                    Store.deleteDoc(MainActivity.this, docId);
                    runOnUiThread(new Runnable() {
                        @Override public void run() { toast("الملف مفيهوش صفحات قابلة للاستيراد"); }
                    });
                    return;
                }
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        toast("اتضاف " + done + " صفحة من PDF");
                        showDoc(docId);
                    }
                });
            }
        }).start();
    }

    public void openGallery() {
        Intent intent = new Intent("android.intent.action.OPEN_DOCUMENT");
        intent.setType("image/*");
        intent.putExtra("android.intent.extra.ALLOW_MULTIPLE", true);
        intent.addCategory("android.intent.category.OPENABLE");
        startActivityForResult(intent, REQ_GALLERY);
    }

    private static String lastPageOf(android.content.Context c, String docId) {
        try {
            Store.Doc d = Store.load(c, docId);
            if (d != null && !d.pages.isEmpty()) return d.pages.get(d.pages.size() - 1);
        } catch (Throwable ignored) {}
        return "";
    }

    /**
     * طبقة نداء بس: الصور المختارة → نفس محرك «استيراد صور» (importOne).
     * نوع الفولدر هو اللي بيحدد التقسيم: صورتين = مستند لكل صورتين · غير كده = مستند لكل صورة.
     */
    void importUrisIntoFolder(final String folder, final ArrayList<Uri> uris) {
        if (folder == null || uris == null || uris.isEmpty()) return;
        final boolean pairs = FolderKit.KIND_PAIRS.equals(FolderKit.kind(this, folder));
        // «صور»: الملف الواحد بياخد 2 — ولو المستخدم اختار 3 بالظبط يبقوا ملف واحد بـ3 صفحات.
        // أي عدد أكبر من 3 بيفضل يتقسم 2-2 زي الأول.
        final int perDoc = pairs ? (uris.size() == 3 ? 3 : 2) : 1;
        toast("جارٍ استيراد " + uris.size() + " صورة…");
        new Thread(new Runnable() {
            @Override public void run() {
                final int[] ok = {0};
                final int[] docs = {0};
                String docId = null;
                int inDoc = 0;
                for (Uri u : uris) {
                    if (docId == null || inDoc >= perDoc) {
                        docId = Store.createDoc(MainActivity.this, autoName(), folder).id;
                        docs[0]++;
                        inDoc = 0;
                    }
                    inDoc++;
                    if (!MainActivity.this.importOne(docId, u)) continue;
                    // حارس في طبقة النداء: ممنوع صفحة أقل من 200 بكسل تتحسب صفحة
                    int w = 0, h = 0;
                    try {
                        android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
                        o.inJustDecodeBounds = true;
                        android.graphics.BitmapFactory.decodeFile(
                                Store.procFile(MainActivity.this, docId, lastPageOf(MainActivity.this, docId)).getAbsolutePath(), o);
                        w = o.outWidth; h = o.outHeight;
                    } catch (Throwable ignored) {}
                    if (w > 0 && (w < 200 || h < 200)) {
                        Diag.log("import", "page guard " + w + "x" + h + " → skipped");
                        continue;
                    }
                    ok[0]++;
                }
                Diag.log("import", "folder engine folder=" + folder + " images=" + uris.size()
                        + " docs=" + docs[0] + " pages=" + ok[0] + " perDoc=" + perDoc);
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        toast(ok[0] > 0 ? ("اتعمل " + docs[0] + " ملف · " + ok[0] + " صفحة ✓")
                                : "تعذر استيراد الصور");
                        finish();
                    }
                });
            }
        }).start();
    }

    /* JADX INFO: Access modifiers changed from: private */
    public void showDoc(String str) {
        try {
            showDocImpl(str);
        } catch (Throwable t) {
            Crash.log(this, "showDoc", t);
            toast("تعذر فتح المستند: " + t);
            try {
                showLibraryV1();
            } catch (Throwable ignored) {
            }
        }
    }

    public void showDocImpl(String str) {
        final Store.Doc doc = Store.load(this, str);
        if (doc == null) {
            showLibrary();
            return;
        }
        this.openDocId = str;
        this.openSessionId = null;
        this.showSettings = false;
        LinearLayout column = Ui.column(this);
        column.setBackgroundColor(Ui.BG);
        column.setPadding(Ui.dp(this, 20.0f), Ui.dp(this, 16.0f), Ui.dp(this, 20.0f), Ui.dp(this, 40.0f));

        LinearLayout head = Ui.row(this);
        ImageView back = Icons.button(this, Icons.BACK, Ui.TEXT, new View.OnClickListener() {
            @Override public void onClick(View view) { MainActivity.this.showLibrary(); }
        });
        head.addView(back);
        LinearLayout titles = Ui.column(this);
        titles.addView(Ui.title(this, doc.name, 22.0f));
        long bytes = 0;
        for (String pg : doc.pages) {
            File pf = Store.procFile(this, doc.id, pg);
            if (pf.exists()) bytes += pf.length();
        }
        String size = bytes >= 1048576
                ? String.format(Locale.US, "%.1f م.ب", bytes / 1048576f)
                : Math.max(1, bytes / 1024) + " ك.ب";
        titles.addView(Ui.muted(this, doc.pages.size() + " صفحة  ·  " + size + "  ·  " + formatDate(doc.modified), 12.0f));
        head.addView(titles, Ui.weight(1.0f));
        Ui.margins(titles, this, 12, 0, 0, 0);
        ImageView more = Icons.button(this, Icons.DOTS, Ui.MUTED, new View.OnClickListener() {
            @Override public void onClick(View view) { docMoreMenu(view, doc); }
        });
        head.addView(more);
        column.addView(head);

        LinearLayout bar = Ui.row(this);
        Ui.margins(bar, this, 0, 16, 0, 2);
        LinearLayout bMove = toolBtn("📁", "نقل لمجلد", false, new View.OnClickListener() {
            @Override public void onClick(View view) { moveDocDialog(doc); }
        });
        bar.addView(bMove, Ui.weight(1.0f));
        Ui.margins(bMove, this, 8, 0, 0, 0);
        LinearLayout bAdd = toolBtn("📷", "إضافة صفحة", true, new View.OnClickListener() {
            @Override public void onClick(View view) { openScanner(doc.id, null); }
        });
        bar.addView(bAdd, Ui.weight(1.0f));
        Ui.margins(bAdd, this, 8, 0, 0, 0);
        LinearLayout bMore = toolBtn("⋮", "المزيد", false, new View.OnClickListener() {
            @Override public void onClick(View view) { docMoreMenu(view, doc); }
        });
        bar.addView(bMore, Ui.weight(1.0f));
        Ui.margins(bMore, this, 8, 0, 0, 0);
        column.addView(bar);

        if (doc.pages.isEmpty()) {
            TextView empty = Ui.text(this, "المستند فاضي لسه. دوس «إضافة بالسكانر» وابدأ قلب الصفحات على الحامل.", 14.0f, Ui.MUTED, false);
            Ui.margins(empty, this, 0, 24, 0, 0);
            column.addView(empty);
        } else {
            LinearLayout sh = Ui.sectionHeader(this, "الصفحات", doc.pages.size() + " صفحة");
            Ui.margins(sh, this, 0, 18, 0, 0);
            column.addView(sh);
            int k = 0;
            while (k < doc.pages.size()) {
                LinearLayout row = Ui.row(this);
                row.setGravity(Gravity.TOP);
                Ui.margins(row, this, 0, 12, 0, 0);
                row.addView(pageCard(doc, k), Ui.weight(1.0f));
                if (k + 1 < doc.pages.size()) {
                    View gap = new View(this);
                    gap.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(this, 12.0f), 1));
                    row.addView(gap);
                    row.addView(pageCard(doc, k + 1), Ui.weight(1.0f));
                } else {
                    row.addView(new View(this), Ui.weight(1.0f));
                }
                column.addView(row);
                k += 2;
            }
        }
        setContentView(Ui.scroll(this, column));
    }

    /** أدوات المستند اللي مش في شريط الأدوات (من المعرض / حفظ-مشاركة / تسمية / حذف). */
    private void docMoreMenu(View anchor, final Store.Doc doc) {
        PopupMenu pm = new PopupMenu(this, anchor);
        pm.getMenu().add("من المعرض");
        pm.getMenu().add("حفظ / مشاركة");
        pm.getMenu().add("تسمية");
        pm.getMenu().add("حذف المستند");
        pm.setOnMenuItemClickListener(new PopupMenu.OnMenuItemClickListener() {
            @Override public boolean onMenuItemClick(android.view.MenuItem item) {
                String t = item.getTitle().toString();
                if ("من المعرض".equals(t)) {
                    MainActivity.this.galleryTargetDocId = doc.id;
                    MainActivity.this.galleryTargetSessionId = null;
                    MainActivity.this.openGallery();
                } else if ("حفظ / مشاركة".equals(t)) {
                    MainActivity.this.showSaveSheet(doc);
                } else if ("تسمية".equals(t)) {
                    MainActivity.this.renameDoc(doc);
                } else if ("حذف المستند".equals(t)) {
                    MainActivity.this.confirmDeleteDoc(doc);
                }
                return true;
            }
        });
        pm.show();
    }

    /** قائمة ⋮ لصفحة واحدة: تحرير / إعادة تصوير / ترتيب / تكرار / حفظ صورة / حذف. */
    private void pageMenu(View anchor, final Store.Doc doc, final int i, final String page) {
        PopupMenu pm = new PopupMenu(this, anchor);
        pm.getMenu().add("تحرير الصفحة");
        pm.getMenu().add("إعادة تصوير");
        pm.getMenu().add("تحريك لفوق");
        pm.getMenu().add("تحريك لتحت");
        pm.getMenu().add("تكرار الصفحة");
        pm.getMenu().add("حفظ الصورة");
        pm.getMenu().add("حذف الصفحة");
        pm.setOnMenuItemClickListener(new PopupMenu.OnMenuItemClickListener() {
            @Override public boolean onMenuItemClick(android.view.MenuItem item) {
                String t = item.getTitle().toString();
                if ("تحرير الصفحة".equals(t)) {
                    MainActivity.this.openEditor(doc.id, page);
                } else if ("إعادة تصوير".equals(t)) {
                    MainActivity.this.openScanner(doc.id, page);
                } else if ("تحريك لفوق".equals(t)) {
                    MainActivity.this.movePage(doc, i, -1);
                } else if ("تحريك لتحت".equals(t)) {
                    MainActivity.this.movePage(doc, i, 1);
                } else if ("تكرار الصفحة".equals(t)) {
                    MainActivity.this.duplicatePage(doc, i);
                } else if ("حفظ الصورة".equals(t)) {
                    MainActivity.this.savePageImage(doc, page);
                } else if ("حذف الصفحة".equals(t)) {
                    MainActivity.this.confirmDeletePage(doc, i);
                }
                return true;
            }
        });
        pm.show();
    }

    private LinearLayout pageCard(final Store.Doc doc, final int i) {
        final String page = doc.pages.get(i);
        LinearLayout tile = Ui.card(this);
        tile.setPadding(Ui.dp(this, 8.0f), Ui.dp(this, 8.0f), Ui.dp(this, 8.0f), Ui.dp(this, 8.0f));
        ImageView imageView = new ImageView(this);
        imageView.setScaleType(ImageView.ScaleType.CENTER_CROP);
        imageView.setBackground(Ui.bg(Ui.CARD2, 14.0f, this));
        imageView.setClipToOutline(true);
        tile.addView(imageView, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 190.0f)));
        loadThumb(imageView, Store.procFile(this, doc.id, page), 420);
        imageView.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View view) { MainActivity.this.openEditor(doc.id, page); }
        });
        LinearLayout foot = Ui.row(this);
        Ui.margins(foot, this, 2, 8, 0, 0);
        TextView label = Ui.text(this, "صفحة " + (i + 1), 13.0f, Ui.TEXT, true);
        foot.addView(label, Ui.weight(1.0f));
        ImageView more = Icons.button(this, Icons.DOTS, Ui.MUTED, new View.OnClickListener() {
            @Override public void onClick(View view) { MainActivity.this.pageMenu(view, doc, i, page); }
        });
        foot.addView(more);
        tile.addView(foot);
        return tile;
    }

    private Button smallBtn(String str, View.OnClickListener onClickListener) {
        Button button = Ui.button(this, str, false);
        button.setTextSize(12.0f);
        button.setMinHeight(Ui.dp(this, 40.0f));
        button.setPadding(Ui.dp(this, 4.0f), Ui.dp(this, 6.0f), Ui.dp(this, 4.0f), Ui.dp(this, 6.0f));
        button.setOnClickListener(onClickListener);
        return button;
    }

    /* JADX INFO: Access modifiers changed from: private */
    public void openEditor(String str, String str2) {
        Intent intent = new Intent(this, (Class<?>) EditorActivity.class);
        intent.putExtra("docId", str);
        intent.putExtra("page", str2);
        startActivity(intent);
    }

    /* JADX INFO: Access modifiers changed from: private */
    public void movePage(Store.Doc doc, int i, int i2) {
        int i3 = i2 + i;
        if (i3 < 0 || i3 >= doc.pages.size()) {
            return;
        }
        String str = doc.pages.get(i);
        doc.pages.set(i, doc.pages.get(i3));
        doc.pages.set(i3, str);
        Store.save(this, doc);
        showDoc(doc.id);
    }

    /* JADX INFO: Access modifiers changed from: private */
    public void duplicatePage(final Store.Doc doc, final int i) {
        new Thread(new Runnable() { // from class: com.mahmoud.fastscanner.MainActivity.54
            @Override // java.lang.Runnable
            public void run() {
                String str = doc.pages.get(i);
                String str2 = "p" + System.currentTimeMillis();
                MainActivity.copyFile(Store.origFile(MainActivity.this, doc.id, str), Store.origFile(MainActivity.this, doc.id, str2));
                MainActivity.copyFile(Store.procFile(MainActivity.this, doc.id, str), Store.procFile(MainActivity.this, doc.id, str2));
                doc.pages.add(i + 1, str2);
                Store.save(MainActivity.this, doc);
                MainActivity.this.runOnUiThread(new Runnable() { // from class: com.mahmoud.fastscanner.MainActivity.54.1
                    @Override // java.lang.Runnable
                    public void run() {
                        MainActivity.this.showDoc(doc.id);
                    }
                });
            }
        }).start();
    }

    /* JADX INFO: Access modifiers changed from: private */
    public void confirmDeletePage(final Store.Doc doc, final int i) {
        Ui.dialog(this).setTitle("حذف صفحة " + (i + 1) + "؟").setPositiveButton("حذف", new DialogInterface.OnClickListener() { // from class: com.mahmoud.fastscanner.MainActivity.55
            @Override // android.content.DialogInterface.OnClickListener
            public void onClick(DialogInterface dialogInterface, int i2) {
                Store.deletePageFiles(MainActivity.this, doc.id, doc.pages.remove(i));
                Store.save(MainActivity.this, doc);
                MainActivity.this.showDoc(doc.id);
            }
        }).setNegativeButton("إلغاء", (DialogInterface.OnClickListener) null).show();
    }

    /* JADX INFO: Access modifiers changed from: private */
    public void savePageImage(final Store.Doc doc, final String str) {
        new Thread(new Runnable() { // from class: com.mahmoud.fastscanner.MainActivity.56
            @Override // java.lang.Runnable
            public void run() {
                try {
                    final String savePageImage = Exporter.savePageImage(MainActivity.this, doc, str);
                    MainActivity.this.runOnUiThread(new Runnable() { // from class: com.mahmoud.fastscanner.MainActivity.56.1
                        @Override // java.lang.Runnable
                        public void run() {
                            MainActivity.this.toast("اتحفظت الصورة في " + savePageImage);
                        }
                    });
                } catch (Exception e) {
                    MainActivity.this.runOnUiThread(new Runnable() { // from class: com.mahmoud.fastscanner.MainActivity.56.2
                        @Override // java.lang.Runnable
                        public void run() {
                            MainActivity.this.toast("فشل حفظ الصورة: " + e.getMessage());
                        }
                    });
                }
            }
        }).start();
    }

    /* JADX INFO: Access modifiers changed from: private */
    public void exportPdf(final Store.Doc doc, final boolean z) {
        if (doc.pages.isEmpty()) {
            toast("المستند فاضي، صوّر صفحات الأول");
        } else {
            toast("جارٍ تجهيز PDF…");
            new Thread(new Runnable() { // from class: com.mahmoud.fastscanner.MainActivity.57
                @Override // java.lang.Runnable
                public void run() {
                    try {
                        final File buildPdf = Exporter.buildPdf(MainActivity.this, doc);
                        if (z) {
                            MainActivity.this.runOnUiThread(new Runnable() { // from class: com.mahmoud.fastscanner.MainActivity.57.1
                                @Override // java.lang.Runnable
                                public void run() {
                                    Exporter.shareFile(MainActivity.this, buildPdf, "application/pdf", doc.name);
                                }
                            });
                        } else {
                            final String saveToDownloads = Exporter.saveToDownloads(MainActivity.this, buildPdf, Exporter.safeName(doc.name) + ".pdf", "application/pdf", doc.folder);
                            MainActivity.this.runOnUiThread(new Runnable() { // from class: com.mahmoud.fastscanner.MainActivity.57.2
                                @Override // java.lang.Runnable
                                public void run() {
                                    MainActivity.this.toast("اتحفظ PDF في " + saveToDownloads);
                                }
                            });
                        }
                    } catch (Exception e) {
                        MainActivity.this.runOnUiThread(new Runnable() { // from class: com.mahmoud.fastscanner.MainActivity.57.3
                            @Override // java.lang.Runnable
                            public void run() {
                                MainActivity.this.toast("فشل تصدير PDF: " + e.getMessage());
                            }
                        });
                    }
                }
            }).start();
        }
    }

    /* JADX INFO: Access modifiers changed from: private */
    public static void copyFile(File file, File file2) {
        try {
            FileInputStream fileInputStream = new FileInputStream(file);
            try {
                FileOutputStream fileOutputStream = new FileOutputStream(file2);
                try {
                    byte[] bArr = new byte[8192];
                    while (true) {
                        int read = fileInputStream.read(bArr);
                        if (read <= 0) {
                            fileOutputStream.close();
                            fileInputStream.close();
                            return;
                        }
                        fileOutputStream.write(bArr, 0, read);
                    }
                } finally {
                }
            } finally {
            }
        } catch (Exception e) {
        }
    }

    /* JADX INFO: Access modifiers changed from: private */
    private ScrollView settingsScroll;
    private int settingsScrollY = 0;

    boolean showTools = false;

    void showTools() {
        try {
            this.showSettings = false;
            this.showTools = true;
            this.openDocId = null;
            this.openSessionId = null;
            FrameLayout frame = new FrameLayout(this);
            frame.setBackgroundColor(Ui.BG);
            LinearLayout col = Ui.column(this);
            col.setPadding(Ui.dp(this, 16), Ui.dp(this, 16), Ui.dp(this, 16), Ui.dp(this, 24));

            LinearLayout head = Ui.row(this);
            ImageView back = Icons.button(this, Icons.BACK, Ui.TEXT, new View.OnClickListener() {
                @Override public void onClick(View v) { Screens.home(MainActivity.this); }
            });
            head.addView(back);
            LinearLayout titles = Ui.column(this);
            titles.addView(Ui.title(this, "أدوات تانية", 22));
            titles.addView(Ui.muted(this, "كل وظائف Scanak — مفيش حاجة اتشالت", 11.5f));
            Ui.margins(titles, this, 12, 0, 0, 0);
            head.addView(titles, Ui.weight(1f));
            col.addView(head);

            col.addView(toolRow("مسح مستند", "ماسح جوجل — قص تلقائي أنضف", new View.OnClickListener() {
                @Override public void onClick(View v) { smartScan(); }
            }));
            col.addView(toolRow("مسح بكاميرا التطبيق", "كاميرتنا — مسح متعدد سريع", new View.OnClickListener() {
                @Override public void onClick(View v) {
                    openScanner(Store.createDoc(MainActivity.this, autoName(), targetFolder()).id, null);
                }
            }));
            col.addView(toolRow("استيراد صور", "من معرض الجهاز", new View.OnClickListener() {
                @Override public void onClick(View v) {
                    galleryTargetDocId = Store.createDoc(MainActivity.this, autoName(), targetFolder()).id;
                    galleryTargetSessionId = null;
                    openGallery();
                }
            }));
            col.addView(toolRow("استيراد PDF", "من ملفات الجهاز", new View.OnClickListener() {
                @Override public void onClick(View v) { importPdf(); }
            }));
            col.addView(toolRow("المستندات", "كل ملفاتك — بحث · مشاركة · تسمية · حذف", new View.OnClickListener() {
                @Override public void onClick(View v) { showLibrary(); }
            }));

            frame.addView(Ui.scroll(this, col));
            setContentView(frame);
        } catch (Throwable t) {
            Crash.log(this, "showTools", t);
            toast("تعذر فتح الأدوات: " + t);
        }
    }

    private LinearLayout toolRow(String title, String sub, View.OnClickListener click) {
        LinearLayout row = Ui.row(this);
        GradientDrawable bg = Ui.bg(Ui.CARD, 16, this);
        bg.setStroke(Ui.dp(this, 1), 0x140A1424);
        row.setBackground(bg);
        row.setPadding(Ui.dp(this, 14), Ui.dp(this, 12), Ui.dp(this, 14), Ui.dp(this, 12));
        Ui.margins(row, this, 0, 10, 0, 0);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        LinearLayout txt = Ui.column(this);
        txt.addView(Ui.text(this, title, 14, Ui.TEXT, true));
        txt.addView(Ui.muted(this, sub, 11));
        row.addView(txt, Ui.weight(1f));
        row.addView(Ui.text(this, "‹", 16, 0xFF9AA9BE, false));
        row.setOnClickListener(click);
        return row;
    }

    /** إعادة رسم نفس الشاشة اللي المستخدم واقف عليها بألوان الثيم الحالي — من غير أي تنقّل. */
    void repaint() {
        try {
            Ui.applyTheme(this);
            themeSeen = Ui.themeStamp;   // الرئيسية بتعيد رسم نفسها، مش محتاجة recreate
            if (showSettings) showSettings();
            else if (showTools) showTools();
            else if (openDocId != null) showDoc(openDocId);
            else if (openSessionId != null) showSession(openSessionId);
            else Screens.home(this);
        } catch (Throwable t) {
            Crash.log(this, "repaint", t);
        }
    }

    /** شيت اختيار الثيم — بيفتح من ترس الرئيسية على طول. */
    void themeSheet() {
        try {
            final String[] keys = {"light", "dark", "blue", "wood"};
            final String[] names = {"فاتح (كريمي)", "غامق", "أزرق هاي تك", "كهرماني"};
            final String cur = Store.prefs(this).getString("theme", "light");

            final FrameLayout overlay = new FrameLayout(this);
            overlay.setBackgroundColor(0xB3000000);
            overlay.setClickable(true);
            overlay.setFocusable(true);
            overlay.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    try { ((ViewGroup) overlay.getParent()).removeView(overlay); } catch (Throwable ignored) {}
                }
            });

            LinearLayout card = Ui.column(this);
            card.setBackground(Ui.cardBg(this));
            card.setPadding(Ui.dp(this, 18), Ui.dp(this, 16), Ui.dp(this, 18), Ui.dp(this, 14));
            card.setClickable(true);
            card.addView(Ui.title(this, "ثيم التطبيق", 18));
            card.addView(Ui.muted(this, "بيتطبق على كل الشاشات على طول — مش محتاج تقفل التطبيق", 11));

            for (int i = 0; i < keys.length; i++) {
                final int idx = i;
                final boolean sel = keys[i].equals(cur);
                LinearLayout row = Ui.row(this);
                row.setBackground(Ui.bg(sel ? Ui.withAlpha(Ui.AMBER, 0.15f) : Ui.CARD2, 14, this));
                row.setPadding(Ui.dp(this, 14), Ui.dp(this, 12), Ui.dp(this, 14), Ui.dp(this, 12));
                Ui.margins(row, this, 0, 8, 0, 0);
                row.addView(Ui.text(this, names[i], 14, Ui.TEXT, true), Ui.weight(1f));
                // مؤشر اختيار مرسوم (دايرة مليانة لو متحدد، إطار لو لأ) — مش حرف من خط
                View dot = new View(this);
                GradientDrawable dg = new GradientDrawable();
                dg.setShape(GradientDrawable.OVAL);
                if (sel) {
                    dg.setColor(Ui.AMBER);
                } else {
                    dg.setColor(0x00000000);
                    dg.setStroke(Math.max(1, Ui.dp(this, 1.5f)), Ui.MUTED);
                }
                dot.setBackground(dg);
                dot.setLayoutParams(Ui.lp(Ui.dp(this, 16), Ui.dp(this, 16)));
                row.addView(dot);
                row.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        Store.prefs(MainActivity.this).edit().putString("theme", keys[idx]).apply();
                        try { ((ViewGroup) overlay.getParent()).removeView(overlay); } catch (Throwable ignored) {}
                        repaint();        // نفس الشاشة بألوان الثيم الجديد — مفيش تنقّل
                        themeSheet();     // الشيت بيفضل مفتوح والعلامة على الثيم المختار
                        toast("اتطبق الثيم: " + names[idx]);
                    }
                });
                card.addView(row);
            }

            LinearLayout close = Ui.row(this);
            TextView closeBtn = Ui.text(this, "إقفال", 13, Ui.MUTED, true);
            closeBtn.setPadding(0, Ui.dp(this, 12), 0, Ui.dp(this, 4));
            closeBtn.setGravity(Gravity.CENTER);
            close.addView(closeBtn, Ui.weight(1f));
            closeBtn.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    try { ((ViewGroup) overlay.getParent()).removeView(overlay); } catch (Throwable ignored) {}
                }
            });
            card.addView(close);

            FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.gravity = Gravity.CENTER;
            clp.setMargins(Ui.dp(this, 20), 0, Ui.dp(this, 20), 0);
            overlay.addView(card, clp);
            addContentView(overlay, new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        } catch (Throwable t) {
            Crash.log(this, "themeSheet", t);
            showSettings();
        }
    }

    void showSettings() {
        try {
            showSettingsImpl();
        } catch (Throwable t) {
            Crash.log(this, "showSettings", t);
            toast("تعذر فتح الإعدادات: " + t);
        }
    }

    private void showSettingsImpl() {
        // شبكة أمان: لو الشاشة اتبنت من جديد لأي سبب، نرجّع مكان التمرير زي ما كان
        if (settingsScroll != null && settingsScroll.getWindowToken() != null) {
            settingsScrollY = settingsScroll.getScrollY();
        } else {
            settingsScrollY = 0;
        }
        this.showSettings = true;
        this.showTools = false;
        this.openDocId = null;
        this.openSessionId = null;

        LinearLayout root = Ui.column(this);
        root.setBackgroundColor(Ui.BG);

        LinearLayout brandBox = Ui.column(this);
        brandBox.setPadding(Ui.dp(this, 20.0f), Ui.dp(this, 14.0f), Ui.dp(this, 20.0f), 0);
        brandBox.addView(Brand.headerWithLine(this));
        root.addView(brandBox);

        // الهيدر: رجوع + العنوان (ثابت فوق)
        LinearLayout head = Ui.row(this);
        head.setPadding(Ui.dp(this, 20.0f), Ui.dp(this, 16.0f), Ui.dp(this, 20.0f), 0);
        ImageView back = Icons.button(this, Icons.BACK, Ui.TEXT, new View.OnClickListener() {
            @Override public void onClick(View view) { MainActivity.this.showLibrary(); }
        });
        head.addView(back);
        LinearLayout titles = Ui.column(this);
        titles.addView(Ui.title(this, "الإعدادات", 22.0f));
        titles.addView(Ui.muted(this, "كل حاجة تخص المسح والملفات", 11.5f));
        head.addView(titles, Ui.weight(1.0f));
        Ui.margins(titles, this, 12, 0, 0, 0);
        root.addView(head);

        // الشرائح (ثابتة، مش بتتحرك مع السكرول)
        final LinearLayout segBox = Ui.column(this);
        Ui.margins(segBox, this, 20, 14, 20, 0);
        root.addView(segBox);

        // المحتوى: سكرول لوحده
        final LinearLayout body = Ui.column(this);
        body.setPadding(Ui.dp(this, 20.0f), Ui.dp(this, 10.0f), Ui.dp(this, 20.0f), Ui.dp(this, 40.0f));
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(false);
        scroll.addView(body);
        root.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        LinearLayout brandFootSet = Brand.footer(this);
        brandFootSet.setPadding(0, Ui.dp(this, 8.0f), 0, Ui.dp(this, 8.0f));
        root.addView(brandFootSet);
        root.addView(Screens.tabBar(this, 1));   // الإعدادات بقى التاب التاني بعد شيل «المستندات»

        final String[] tabs = {"المسح", "PDF", "عام"};
        final int[] sel = {Math.max(0, Math.min(2, settingsGroup))};
        final Runnable[] paint = new Runnable[1];
        paint[0] = new Runnable() {
            @Override public void run() {
                segBox.removeAllViews();
                segBox.addView(segmented(tabs, sel[0], new CycleListener() {
                    @Override public void onPick(int i) {
                        sel[0] = i;
                        settingsGroup = i;
                        settingsScrollY = 0;
                        scroll.scrollTo(0, 0);
                        paint[0].run();
                        fillSettingsGroup(body, i);
                    }
                }));
            }
        };
        paint[0].run();
        fillSettingsGroup(body, sel[0]);
        setContentView(root);
        settingsScroll = scroll;
        if (settingsScrollY > 0) {
            final int keep = settingsScrollY;
            scroll.post(new Runnable() {
                @Override public void run() { scroll.scrollTo(0, keep); }
            });
        }
    }

    /** شرائح segmented (اختيار واحد). */
    private LinearLayout segmented(final String[] labels, final int sel, final CycleListener cb) {
        LinearLayout seg = Ui.row(this);
        seg.setBackground(Ui.bg(Ui.CARD2, 14.0f, this));
        seg.setPadding(Ui.dp(this, 4.0f), Ui.dp(this, 4.0f), Ui.dp(this, 4.0f), Ui.dp(this, 4.0f));
        for (int i = 0; i < labels.length; i++) {
            final int idx = i;
            TextView chip = Ui.text(this, labels[i], 12.5f, i == sel ? Ui.ON_BRAND : Ui.MUTED, i == sel);
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(0, Ui.dp(this, 9.0f), 0, Ui.dp(this, 9.0f));
            if (i == sel) {
                chip.setBackground(Ui.bg(Ui.AMBER, 11.0f, this));
            }
            chip.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View view) { cb.onPick(idx); }
            });
            seg.addView(chip, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.0f));
        }
        return seg;
    }

    /** محتوى مجموعة إعدادات: المسح (0) / PDF (1) / عام (2). */
    private void fillSettingsGroup(LinearLayout body, int group) {
        body.removeAllViews();
        if (group == 0) {
            body.addView(cycleSetting("جودة التصوير والحفظ", new String[]{"خفيفة — أسرع وحجم أصغر", "متوسطة", "عالية — أوضح وحجم أكبر"}, Store.captureQuality(this), new CycleListener() {
                @Override public void onPick(int i) {
                    Store.prefs(MainActivity.this).edit().putInt("captureQuality", i).apply();
                }
            }));
            body.addView(toggleSetting("الكشاف شغال ثابت في السكانر", "نور ثابت فوق الورق. لو عمل انعكاس/لمعة على الورق اطفيه من زر الكشاف في شاشة السكانر.", Store.torchDefault(this), "torch"));
            body.addView(cycleSetting("Magic Pro — القوة",
                    "قوة فلتر Magic Pro (ماجيك كولور) على كل الصفحات الجديدة.",
                    new String[]{"50%", "70%", "85%", "100%"},
                    strengthIndex(Store.proStrength(this)), new CycleListener() {
                @Override public void onPick(int i) {
                    Store.setProStrength(MainActivity.this, i == 0 ? 0.50f : i == 1 ? 0.70f : i == 2 ? 0.85f : 1.00f);
                    Img.loadPrefs(MainActivity.this);
                }
            }));
            body.addView(cycleSetting("Magic Pro — التشبع",
                    "تشبع اللون في Magic Pro: أقل = أهدى، أكبر = ألوان أقوى.",
                    new String[]{"70%", "85%", "100%", "115%", "130%"},
                    satIndex(Store.proSat(this)), new CycleListener() {
                @Override public void onPick(int i) {
                    Store.setProSat(MainActivity.this, i == 0 ? 0.70f : i == 1 ? 0.85f
                            : i == 2 ? 1.00f : i == 3 ? 1.15f : 1.30f);
                    Img.loadPrefs(MainActivity.this);
                }
            }));
            body.addView(cycleSetting("نص/تفتيح — القوة",
                    "قوة ماجيك كولور في فلتر «نص/تفتيح»، مستقلة عن Magic Pro.",
                    new String[]{"50%", "70%", "85%", "100%"},
                    strengthIndex(Store.textStrength(this)), new CycleListener() {
                @Override public void onPick(int i) {
                    Store.setTextStrength(MainActivity.this, i == 0 ? 0.50f : i == 1 ? 0.70f : i == 2 ? 0.85f : 1.00f);
                    Img.loadPrefs(MainActivity.this);
                }
            }));
            body.addView(cycleSetting("نص/تفتيح — التشبع",
                    "تشبع اللون في فلتر «نص/تفتيح».",
                    new String[]{"70%", "85%", "100%", "115%", "130%"},
                    satIndex(Store.textSat(this)), new CycleListener() {
                @Override public void onPick(int i) {
                    Store.setTextSat(MainActivity.this, i == 0 ? 0.70f : i == 1 ? 0.85f
                            : i == 2 ? 1.00f : i == 3 ? 1.15f : 1.30f);
                    Img.loadPrefs(MainActivity.this);
                }
            }));
            body.addView(saveModeRow());
            body.addView(toggleSetting("مغناطيس الزوايا", "لصق تلقائي لزوايا القص على حواف الورقة أثناء السحب (في المحرر وفي المعايرة). متوقف افتراضيًا عشان المسح السريع ما يلزقش الزوايا لوحده.", Store.magnetOn(this), "magnet"));
            body.addView(cycleSetting("حساسية الالتقاط (المسح السريع)",
                    "متحفظ: لازم ثقة 0.60 ومساحة 15% وفريمين ورا بعض قبل التصوير — أقل لقطات غلط. متوازن: أسرع وأقل تحفظًا.",
                    "captureSens", new String[]{"متوازن", "متحفظ"}));
            body.addView(toggleSetting("صوت عند الالتقاط", "صفارة قصيرة مع اهتزاز عند تصوير كل صفحة.", Store.sound(this), "sound"));
            final float[] fArr = {0.0f, 0.5f, 0.7f, 1.0f, 1.5f, 2.0f};
            int i = 2;
            for (int i2 = 0; i2 < 6; i2++) {
                if (Math.abs(fArr[i2] - Store.cropMarginPct(this)) < 0.01f) {
                    i = i2;
                }
            }
            body.addView(cycleSetting("هامش أمان الاقتصاص حول الورقة", new String[]{"بدون هامش — قص على الحافة بالظبط", "0.5%", "0.7% — موصى به", "1%", "1.5%", "2% — أمان أكبر لحروف الحافة"}, i, new CycleListener() {
                @Override public void onPick(int i3) {
                    Store.prefs(MainActivity.this).edit().putFloat("cropMarginPct", fArr[i3]).apply();
                }
            }));
            body.addView(toggleSetting("منع إطفاء الشاشة", "الشاشة تفضل منورة أثناء المسح والتحرير", Store.keepScreenOn(this), "keepScreenOn"));
            body.addView(toggleSetting("فرد انحناء صفحة الكتاب", "يصحّح تقوّس الصفحة القريبة من التجليد (أبطأ شوية عند الحفظ)", Store.dewarpBook(this), "dewarpBook"));
            body.addView(toggleSetting("تقسيم صفحتي الكتاب", "لو الصفحة عريضة وفيها تجليد واضح، بتتحول لصفحتين تلقائيًا بعد القص", Store.splitBook(this), "splitBook"));
            body.addView(toggleSetting("تحسين قراءة رقم القرار", "فصل صفوف الجدول الملزوقة + ثنائية محلية + تجربة أكتر من مقاس — أبطأ شوية، بيساعد لو الرقم مش بيتقري", Store.enhancedLines(this), "enhancedLines"));
            body.addView(toggleSetting("مصغّرات الملفات", "صورة صغيرة لأول صفحة جنب كل ملف في الفولدر — لو حسّيت ببطء اقفلها", Store.fileThumbs(this), "fileThumbs"));
            body.addView(cycleSetting("سرعة الالتقاط", "سريع / متوازن / هادي — مهلة الالتقاط ومدة الثبات ونسبة إعادة التسليح. الافتراضي متوازن.", "captureSpeed", new String[]{"سريع", "متوازن", "هادي"}));
            body.addView(settingRow("تصدير سجل التشخيص", "أزمنة المراحل والأخطاء ومعلومات الجهاز — من غير أي صور أو محتوى صفحات.", "تصدير ▸", true, new View.OnClickListener() {
                @Override public void onClick(View v) { exportDiag(); }
            }));
            body.addView(toggleSetting("لف الصفحة عند التصدير", "يلف الصفحة ٩٠° لو النص طلع مايل، وقت تصدير الملف لـ PDF (مش ١٨٠°، والكاميرا بتظبط اتجاه التصوير لوحدها). متوقف افتراضيًا — فيه زرار تدوير في المحرر.", Store.autoUpright(this), "autoUpright"));
            return;
        }
        if (group == 1) {
            // نفس قيم ورقة الحفظ بالظبط (A4 / A5 / Letter) — التغيير هنا بيظهر هناك والعكس
            final int[] paperCodes = {0, 3, 1};
            int paperIdx = 0;
            for (int k = 0; k < paperCodes.length; k++) {
                if (paperCodes[k] == Store.paper(this)) paperIdx = k;
            }
            body.addView(cycleSetting("مقاس ورق PDF", new String[]{"A4", "A5", "Letter"}, paperIdx, new CycleListener() {
                @Override public void onPick(int i) {
                    Store.setPaper(MainActivity.this, paperCodes[i]);
                }
            }));
            body.addView(cycleSetting("جودة ودقة PDF", new String[]{"خفيفة — ملف أصغر", "متوسطة", "عالية — طباعة أوضح"}, Store.quality(this), new CycleListener() {
                @Override public void onPick(int i) {
                    Store.prefs(MainActivity.this).edit().putInt("quality", i).apply();
                }
            }));
            body.addView(targetSizeSetting());
            // المجلد الافتراضي للمسحات الجديدة
            {
                java.util.List<String> fs = Store.allFolders(this);
                String cur = Store.defaultFolder(this);
                int idx = 0;
                for (int i = 0; i < fs.size(); i++) if (fs.get(i).equals(cur)) { idx = i + 1; break; }
                String[] labels = new String[fs.size() + 1];
                labels[0] = "بدون (الرئيسي)";
                for (int i = 0; i < fs.size(); i++) labels[i + 1] = fs.get(i);
                final java.util.List<String> fsFinal = fs;
                body.addView(cycleSetting("المجلد الافتراضي", labels, idx, new CycleListener() {
                    @Override public void onPick(int i) {
                        Store.setDefaultFolder(MainActivity.this, i == 0 ? "" : fsFinal.get(i - 1));
                    }
                }));
            }
            body.addView(Ui.muted(this, "الفلتر: تفتيح (ثابت) — بيطبق تلقائيًا على كل لقطة", 12));
            return;
        }
        // ---- ثيم التطبيق: بيفتح نفس شيت الترس، وبيتطبق في نفس الشاشة ----
        body.addView(settingRow("ثيم التطبيق", "فاتح/غامق/أزرق/كهرماني — بيتطبق فورًا في نفس الشاشة، ومش بيأثر على المسح ولا الحفظ.",
                "اختر", true, new View.OnClickListener() {
            @Override public void onClick(View v) { themeSheet(); }
        }));

        LinearLayout about = Ui.card(this);
        Ui.margins(about, this, 0, 10, 0, 0);
        about.addView(Ui.text(this, "عن التطبيق", 15.0f, Ui.TEXT, true));
        about.addView(Ui.text(this, "الإصدار " + appVersion() + " — ماسح مستندات مصمم لحامل الهاتف العلوي فوق ورقة A4: تعرف حي على الورقة بإطار مغناطيسي يلتصق بحوافها، اقتصاص منظورى تلقائي، فلاتر تحسين وتبييض، وجلسات بفولدر تسميه بنفسك كل صورة فيها PDF منفصل مرقم بحجم مستهدف تتحكم فيه، وتصدير PDF متعدد الصفحات.", 12.5f, Ui.MUTED, false));
        body.addView(about);

        LinearLayout brandCard = Ui.card(this);
        Ui.margins(brandCard, this, 0, 10, 0, 0);
        // الصورة الأصلية كاملة (المربع + الاسم + السطر) — زي ما هي
        android.widget.ImageView brandPic = Brand.picture(this, 180);
        brandCard.addView(brandPic);
        TextView brandMail = Ui.text(this, Brand.EMAIL, 11.5f, Ui.AMBER, false);
        Ui.margins(brandMail, this, 0, 8, 0, 0);
        brandCard.addView(brandMail);
        TextView brandRights = Ui.text(this, Brand.RIGHTS, 10.5f, Ui.MUTED, false);
        Ui.margins(brandRights, this, 0, 8, 0, 0);
        brandCard.addView(brandRights);
        body.addView(brandCard);

        LinearLayout privacy = Ui.card(this);
        Ui.margins(privacy, this, 0, 10, 0, 0);
        privacy.addView(Ui.text(this, "الخصوصية", 15.0f, Ui.TEXT, true));
        privacy.addView(Ui.text(this, "كل المعالجة على جهازك — من غير إنترنت ولا حسابات. المستندات بتتحفظ في التنزيلات/FastScanner على الجهاز.", 12.5f, Ui.MUTED, false));
        body.addView(privacy);

        LinearLayout smc = Ui.card(this);
        Ui.margins(smc, this, 0, 10, 0, 0);
        smc.addView(Ui.text(this, "تسجيل دخول الموقع (المجالس)", 15.0f, Ui.TEXT, true));
        final boolean[] saveOn = {Store.prefs(this).getBoolean("smcSaveLogin", true)};
        final TextView saveTgl = Ui.text(this, "", 12.5f, Ui.TEXT, true);
        final Runnable paintTgl = new Runnable() {
            @Override public void run() {
                saveTgl.setText(saveOn[0] ? "حفظ تسجيل الدخول: مفعّل" : "حفظ تسجيل الدخول: متوقف");
                saveTgl.setTextColor(saveOn[0] ? Ui.AMBER : Ui.MUTED);
            }
        };
        paintTgl.run();
        saveTgl.setPadding(0, Ui.dp(this, 6.0f), 0, Ui.dp(this, 6.0f));
        saveTgl.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                saveOn[0] = !saveOn[0];
                Store.prefs(MainActivity.this).edit().putBoolean("smcSaveLogin", saveOn[0]).apply();
                paintTgl.run();
            }
        });
        smc.addView(saveTgl);

        final EditText smcUser = new EditText(this);
        smcUser.setHint("اسم المستخدم");
        smcUser.setText(SecurePrefs.get(this, "smcUser"));
        smcUser.setTextSize(13.0f);
        smc.addView(smcUser);

        final EditText smcPass = new EditText(this);
        smcPass.setHint("كلمة المرور");
        smcPass.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        smcPass.setTextSize(13.0f);
        smc.addView(smcPass);

        LinearLayout smcBtns = Ui.row(this);
        Button saveCreds = Ui.button(this, "حفظ", true);
        saveCreds.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                SecurePrefs.put(MainActivity.this, "smcUser", smcUser.getText().toString().trim());
                SecurePrefs.put(MainActivity.this, "smcPass", smcPass.getText().toString());
                smcPass.setText("");
                toast("اتحفظت مشفّرة بمفتاح الجهاز");
            }
        });
        smcBtns.addView(saveCreds, Ui.weight(1.0f));
        Button logout = Ui.button(this, "تسجيل خروج (امسح الجلسة)", false);
        logout.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                try {
                    android.webkit.CookieManager cm = android.webkit.CookieManager.getInstance();
                    cm.removeAllCookies(null);
                    cm.flush();
                    toast("اتمسحت الجلسة — الباسورد لسه محفوظ");
                } catch (Throwable t) {
                    toast("تعذر مسح الجلسة");
                }
            }
        });
        Ui.margins(logout, this, 8, 0, 0, 0);
        smcBtns.addView(logout, Ui.weight(1.0f));
        smc.addView(smcBtns);

        smc.addView(Ui.text(this, "الكابتشا/OTP بإيدك دائمًا — التطبيق بيملأ الخانتين بس. الباسورد مشفّر بمفتاح الجهاز ومش بيظهر في أي لوج.",
                11.0f, Ui.MUTED, false));
        body.addView(smc);
    }

    private int satIndex(float v) {
        if (v <= 0.77f) return 0;
        if (v <= 0.92f) return 1;
        if (v <= 1.07f) return 2;
        if (v <= 1.22f) return 3;
        return 4;
    }

    private int strengthIndex(float v) {
        if (v <= 0.55f) return 0;
        if (v <= 0.75f) return 1;
        if (v <= 0.92f) return 2;
        return 3;
    }

    /** «حفظ الوضع»: يثبّت الفلتر وقوته وإعدادات المسح الحالية كوضع افتراضي لكل الصفحات والجلسات الجاية. */
    private LinearLayout saveModeRow() {
        LinearLayout card = Ui.card(this);
        Ui.margins(card, this, 0, 12, 0, 0);
        card.setPadding(Ui.dp(this, 14.0f), Ui.dp(this, 11.0f), Ui.dp(this, 14.0f), Ui.dp(this, 11.0f));
        LinearLayout row = Ui.row(this);
        LinearLayout col = Ui.column(this);
        col.addView(Ui.text(this, "حفظ الوضع", 14.5f, Ui.TEXT, true));
        col.addView(Ui.text(this, "يثبّت الفلتر وقوته وإعدادات المسح الحالية كوضع افتراضي لكل الصفحات والجلسات الجاية.",
                11.0f, Ui.MUTED, false));
        row.addView(col, Ui.weight(1.0f));
        Button b = Ui.button(this, "حفظ", true);
        b.setTextSize(13.0f);
        b.setMinHeight(Ui.dp(this, 44.0f));
        b.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                // كل باراميترات كل فلتر بتتكتب في SharedPreferences هنا صريح،
                // فبترجع زي ما هي لما التطبيق يتفتح تاني وبتتطبق على الصفحات والجلسات الجديدة.
                Store.setProStrength(MainActivity.this, Store.proStrength(MainActivity.this));
                Store.setProSat(MainActivity.this, Store.proSat(MainActivity.this));
                Store.setTextStrength(MainActivity.this, Store.textStrength(MainActivity.this));
                Store.setTextSat(MainActivity.this, Store.textSat(MainActivity.this));
                Img.loadPrefs(MainActivity.this);
                toast("تم حفظ الوضع: " + Img.FILTER_NAMES[Store.filter(MainActivity.this)]
                        + " · برو " + Math.round(Store.proStrength(MainActivity.this) * 100) + "%"
                        + "/" + Math.round(Store.proSat(MainActivity.this) * 100) + "%"
                        + " · نص " + Math.round(Store.textStrength(MainActivity.this) * 100) + "%"
                        + "/" + Math.round(Store.textSat(MainActivity.this) * 100) + "%");
            }
        });
        row.addView(b);
        Ui.margins(b, this, 10, 0, 0, 0);
        card.addView(row);
        return card;
    }

    private String appVersion() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Throwable t) {
            return "";
        }
    }

    private LinearLayout targetSizeSetting() {
        Button button;
        int i;
        LinearLayout card = Ui.card(this);
        Ui.margins(card, this, 0, 10, 0, 0);
        card.addView(Ui.text(this, "حجم ملف PDF الطالع (لكل صورة في الجلسة)", 15.0f, Ui.TEXT, true));
        boolean z = false;
        card.addView(Ui.text(this, "التطبيق هيضغط الصورة ويظبط جودتها وأبعادها تلقائيًا عشان كل ملف يطلع قريب من الهدف وأقل منه إن أمكن، من غير ما يبوّظ القراءة.", 12.0f, Ui.MUTED, false));
        final int[] iArr = {Store.targetKb(this)};
        final TextView text = Ui.text(this, "", 16.0f, Ui.AMBER, true);
        Ui.margins(text, this, 0, 8, 0, 0);
        card.addView(text);
        final SeekBar seekBar = new SeekBar(this);
        seekBar.setMax(5020);
        card.addView(seekBar);
        LinearLayout row = Ui.row(this);
        final EditText editText = new EditText(this);
        editText.setInputType(2);
        editText.setHint("الحجم بالكيلوبايت");
        editText.setTextColor(Ui.TEXT);
        editText.setHintTextColor(Ui.MUTED);
        editText.setBackground(Ui.cardBg(this));
        editText.setPadding(Ui.dp(this, 12.0f), Ui.dp(this, 8.0f), Ui.dp(this, 12.0f), Ui.dp(this, 8.0f));
        row.addView(editText, Ui.weight(1.0f));
        Button button2 = Ui.button(this, "حفظ الهدف", true);
        Ui.margins(button2, this, 8, 0, 0, 0);
        row.addView(button2);
        card.addView(row);
        LinearLayout row2 = Ui.row(this);
        Ui.margins(row2, this, 0, 8, 0, 0);
        int[] iArr2 = {200, 500, 1024, 0};
        String[] strArr = {"200 KB", "500 KB", "1 MB", "بدون حد"};
        final Runnable[] runnableArr = new Runnable[1];
        int i2 = 0;
        while (i2 < 4) {
            final int i3 = iArr2[i2];
            Button button3 = Ui.button(this, strArr[i2], z);
            button3.setTextSize(12.0f);
            button3.setOnClickListener(new View.OnClickListener() { // from class: com.mahmoud.fastscanner.MainActivity.64
                @Override // android.view.View.OnClickListener
                public void onClick(View view) {
                    iArr[0] = i3;
                    Store.prefs(MainActivity.this).edit().putInt("targetKb", i3).apply();
                    runnableArr[0].run();
                    MainActivity.this.toast("هدف حجم PDF: " + Sessions.formatTarget(i3));
                }
            });
            if (i2 > 0) {
                button = button3;
                i = i2;
                Ui.margins(button3, this, 6, 0, 0, 0);
            } else {
                button = button3;
                i = i2;
            }
            row2.addView(button, Ui.weight(1.0f));
            i2 = i + 1;
            z = false;
        }
        card.addView(row2);
        runnableArr[0] = new Runnable() { // from class: com.mahmoud.fastscanner.MainActivity.65
            @Override // java.lang.Runnable
            public void run() {
                text.setText("الهدف الحالي: " + Sessions.formatTarget(iArr[0]) + (iArr[0] > 0 ? " لكل ملف" : " — أعلى جودة"));
                if (iArr[0] > 0) {
                    SeekBar seekBar2 = seekBar;
                    seekBar2.setProgress(Math.max(0, Math.min(seekBar2.getMax(), iArr[0] - 100)));
                    editText.setText(String.valueOf(iArr[0]));
                    return;
                }
                editText.setText("");
            }
        };
        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() { // from class: com.mahmoud.fastscanner.MainActivity.66
            @Override // android.widget.SeekBar.OnSeekBarChangeListener
            public void onProgressChanged(SeekBar seekBar2, int i4, boolean z2) {
                if (z2) {
                    iArr[0] = i4 + 100;
                    text.setText("الهدف الحالي: " + Sessions.formatTarget(iArr[0]) + " لكل ملف");
                    editText.setText(String.valueOf(iArr[0]));
                }
            }

            @Override // android.widget.SeekBar.OnSeekBarChangeListener
            public void onStartTrackingTouch(SeekBar seekBar2) {
            }

            @Override // android.widget.SeekBar.OnSeekBarChangeListener
            public void onStopTrackingTouch(SeekBar seekBar2) {
                Store.prefs(MainActivity.this).edit().putInt("targetKb", iArr[0]).apply();
                MainActivity.this.toast("هدف حجم PDF: " + Sessions.formatTarget(iArr[0]));
            }
        });
        button2.setOnClickListener(new View.OnClickListener() { // from class: com.mahmoud.fastscanner.MainActivity.67
            @Override // android.view.View.OnClickListener
            public void onClick(View view) {
                try {
                    int parseInt = Integer.parseInt(editText.getText().toString().trim());
                    if (parseInt >= 50 && parseInt <= 20480) {
                        iArr[0] = parseInt;
                        Store.prefs(MainActivity.this).edit().putInt("targetKb", parseInt).apply();
                        runnableArr[0].run();
                        MainActivity.this.toast("هدف حجم PDF: " + Sessions.formatTarget(parseInt) + " لكل ملف ✓");
                        return;
                    }
                    MainActivity.this.toast("اكتب حجمًا بين 50 و20480 كيلوبايت، أو اختر «بدون حد»");
                } catch (NumberFormatException e) {
                    MainActivity.this.toast("اكتب رقمًا صحيحًا بالكيلوبايت، مثال 300");
                }
            }
        });
        runnableArr[0].run();
        return card;
    }

    /** صف إعداد واحد: عنوان + قيمة (يمين) + وصف تحت — من غير أي قص. */
    private LinearLayout settingRow(String title, String desc, String value, boolean valueOn,
                                    View.OnClickListener onClick) {
        LinearLayout card = Ui.card(this);
        Ui.margins(card, this, 0, 12, 0, 0);
        card.setPadding(Ui.dp(this, 14.0f), Ui.dp(this, 11.0f), Ui.dp(this, 14.0f), Ui.dp(this, 11.0f));
        LinearLayout row = Ui.row(this);
        TextView t = Ui.text(this, title, 14.5f, Ui.TEXT, true);
        t.setMaxLines(2);
        row.addView(t, Ui.weight(1.0f));
        TextView pill = Ui.text(this, value, 12.5f, valueOn ? Ui.ON_BRAND : Ui.MUTED, true);
        pill.setSingleLine(true);
        pill.setPadding(Ui.dp(this, 12.0f), Ui.dp(this, 7.0f), Ui.dp(this, 12.0f), Ui.dp(this, 7.0f));
        GradientDrawable pg = Ui.bg(valueOn ? Ui.AMBER : Ui.CARD2, 12.0f, this);
        if (!valueOn) pg.setStroke(Math.max(1, Ui.dp(this, 1)), Ui.FIELD_STROKE);
        pill.setBackground(pg);
        row.addView(pill);
        Ui.margins(pill, this, 10, 0, 0, 0);
        card.addView(row);
        card.setTag(pill);   // مرجع الحباية: بنحدّثها في مكانها بدل إعادة بناء الشاشة
        if (desc != null && !desc.isEmpty()) {
            TextView d = Ui.text(this, desc, 11.0f, Ui.MUTED, false);
            d.setMaxLines(2);
            d.setLineSpacing(Ui.dp(this, 1.0f), 1f);
            Ui.margins(d, this, 0, 6, 0, 0);
            card.addView(d);
        }
        card.setOnClickListener(onClick);
        return card;
    }

    private LinearLayout cycleSetting(final String str, final String[] strArr, int i,
                                      final CycleListener cycleListener) {
        return cycleSetting(str, null, strArr, i, cycleListener);
    }

    private LinearLayout cycleSetting(String str, String desc, final String[] strArr, int i,
                                      final CycleListener cycleListener) {
        final int[] sel = {Math.max(0, Math.min(strArr.length - 1, i))};
        final LinearLayout[] holder = new LinearLayout[1];
        final View.OnClickListener[] click = new View.OnClickListener[1];
        final Runnable[] paint = new Runnable[1];
        paint[0] = new Runnable() {
            @Override public void run() {
                if (holder[0] != null) holder[0].setBackground(null);
            }
        };
        click[0] = new View.OnClickListener() {
            @Override public void onClick(View view) {
                Ui.dialog(MainActivity.this)
                        .setTitle(str)
                        .setSingleChoiceItems(strArr, sel[0], new DialogInterface.OnClickListener() {
                            @Override public void onClick(DialogInterface dialogInterface, int which) {
                                sel[0] = which;
                                cycleListener.onPick(which);
                                dialogInterface.dismiss();
                                applyPill(holder[0], strArr[which] + "  ▾", true);
                            }
                        }).show();
            }
        };
        holder[0] = settingRow(str, desc, strArr[sel[0]] + "  ▾", true, click[0]);
        return holder[0];
    }

    /** نسخة بتلف على القيم بالضغط وتحفظ في pref (بدون ديالوج). */
    private LinearLayout cycleSetting(String str, String desc, final String str3, final String[] strArr) {
        final int[] sel = {Math.max(0, Math.min(strArr.length - 1,
                Store.prefs(this).getInt(str3, 1)))};
        final LinearLayout[] holder = new LinearLayout[1];
        View.OnClickListener click = new View.OnClickListener() {
            @Override public void onClick(View view) {
                sel[0] = (sel[0] + 1) % strArr.length;
                Store.prefs(MainActivity.this).edit().putInt(str3, sel[0]).apply();
                applyPill(holder[0], strArr[sel[0]] + "  ▾", true);
            }
        };
        holder[0] = settingRow(str, desc, strArr[sel[0]] + "  ▾", true, click);
        return holder[0];
    }

    /** تحديث «حباية» القيمة في مكانها بدون إعادة بناء الشاشة (ومن غير ما القائمة ترجع لفوق). */
    /** تصدير سجل التشخيص في الخلفية ثم عرض المسار + مشاركة. */
    private void exportDiag() {
        toast("بجهّز سجل التشخيص…");
        new Thread(new Runnable() {
            @Override public void run() {
                String path = null;
                String text = null;
                try {
                    path = Diag.export(MainActivity.this);
                    text = Diag.dump(MainActivity.this);
                } catch (Throwable t) {
                    Diag.error("exportDiag", t);
                }
                final String p = path;
                final String body = text;
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (p == null) {
                            toast("تعذر تصدير السجل — جرب تاني");
                            return;
                        }
                        toast("اتحفظ في " + p);
                        if (body == null) return;
                        Ui.dialog(MainActivity.this)
                                .setTitle("سجل التشخيص")
                                .setMessage(p)
                                .setPositiveButton("مشاركة", new DialogInterface.OnClickListener() {
                                    @Override public void onClick(DialogInterface d, int w) {
                                        Intent send = new Intent(Intent.ACTION_SEND);
                                        send.setType("text/plain");
                                        send.putExtra(Intent.EXTRA_SUBJECT, "Scanak diagnostics");
                                        send.putExtra(Intent.EXTRA_TEXT, body);
                                        startActivity(Intent.createChooser(send, "مشاركة السجل"));
                                    }
                                })
                                .setNegativeButton("تم", null)
                                .show();
                    }
                });
            }
        }).start();
    }

    private void applyPill(View card, String value, boolean on) {
        if (card == null) return;
        Object tag = card.getTag();
        if (!(tag instanceof TextView)) return;
        TextView pill = (TextView) tag;
        pill.setText(value);
        pill.setTextColor(on ? Ui.ON_BRAND : Ui.MUTED);
        GradientDrawable bg = Ui.bg(on ? Ui.AMBER : Ui.CARD2, 12.0f, this);
        if (!on) bg.setStroke(Math.max(1, Ui.dp(this, 1)), Ui.FIELD_STROKE);
        pill.setBackground(bg);
    }

    private LinearLayout toggleSetting(String str, String str2, boolean z, final String str3) {
        final boolean[] on = {z};
        final LinearLayout[] holder = new LinearLayout[1];
        View.OnClickListener click = new View.OnClickListener() {
            @Override public void onClick(View view) {
                on[0] = !on[0];
                Store.prefs(MainActivity.this).edit().putBoolean(str3, on[0]).apply();
                applyPill(holder[0], on[0] ? "مفعّل" : "متوقف", on[0]);
            }
        };
        holder[0] = settingRow(str, str2, on[0] ? "مفعّل" : "متوقف", on[0], click);
        return holder[0];
    }

    @Override // android.app.Activity
    protected void onActivityResult(int i, int i2, Intent intent) {
        super.onActivityResult(i, i2, intent);
        if (i == SmartScan.REQ) {
            if (i2 == -1 && intent != null) importSmartResult(intent);
            else toast("اتلغى المسح الذكي — مفيش صفحات");
            return;
        }
        if (i == REQ_PDF) {
            if (i2 == -1 && intent != null && intent.getData() != null) importPdfUri(intent.getData());
            return;
        }
        if (i != REQ_GALLERY || i2 != -1 || intent == null) {
            return;
        }
        final ArrayList<Uri> arrayList = new ArrayList<>();
        if (intent.getClipData() != null) {
            for (int i3 = 0; i3 < intent.getClipData().getItemCount(); i3++) {
                arrayList.add(intent.getClipData().getItemAt(i3).getUri());
            }
        } else if (intent.getData() != null) {
            arrayList.add(intent.getData());
        }
        if (arrayList.isEmpty()) {
            return;
        }
        final String str = this.galleryTargetDocId;
        if (str == null && this.galleryTargetSessionId == null) {
            return;
        }
        final String str2 = this.galleryTargetSessionId;
        toast("جارٍ استيراد " + arrayList.size() + " صورة…");
        new Thread(new Runnable() { // from class: com.mahmoud.fastscanner.MainActivity.71
            @Override // java.lang.Runnable
            public void run() {
                final int[] i4 = {0};
                for (Uri uri : arrayList) {
                    String str3 = str2;
                    if (str3 != null ? MainActivity.this.importOneToSession(str3, uri) : MainActivity.this.importOne(str, uri)) {
                        i4[0]++;
                    }
                }
                MainActivity.this.runOnUiThread(new Runnable() { // from class: com.mahmoud.fastscanner.MainActivity.71.1
                    @Override // java.lang.Runnable
                    public void run() {
                        String str4;
                        MainActivity mainActivity = MainActivity.this;
                        if (i4[0] > 0) {
                            if (str2 != null) {
                                str4 = "اتضافت " + i4[0] + " صورة وبتتحول PDF رقم في الخلفية ✓";
                            } else {
                                str4 = "اتضافت " + i4[0] + " صفحة ✓";
                            }
                        } else {
                            str4 = "تعذر استيراد الصور";
                        }
                        mainActivity.toast(str4);
                        if (str2 != null) {
                            MainActivity.this.showSession(str2);
                        } else {
                            MainActivity.this.showDoc(str);
                        }
                    }
                });
            }
        }).start();
    }

    /* JADX INFO: Access modifiers changed from: private */
    public boolean importOneToSession(String str, Uri uri) {
        int i = -1;
        try {
            Bitmap decodeGalleryImage = decodeGalleryImage(uri);
            if (decodeGalleryImage != null && (i = Sessions.reserveNumber(this, str)) >= 0) {
                Bitmap copy = decodeGalleryImage.copy(Bitmap.Config.ARGB_8888, false);
                Img.saveJpeg(copy, Sessions.origFile(this, str, i), 92);
                copy.recycle();
                float[] detectCorners = Img.detectCorners(decodeGalleryImage, Store.cropMarginPct(this) / 100.0d);
                if (detectCorners != null) {
                    float[] fArr = new float[8];
                    for (int i2 = 0; i2 < 4; i2++) {
                        int i3 = i2 * 2;
                        fArr[i3] = detectCorners[i3] * decodeGalleryImage.getWidth();
                        int i4 = i3 + 1;
                        fArr[i4] = detectCorners[i4] * decodeGalleryImage.getHeight();
                    }
                    decodeGalleryImage = Img.warpPerspective(decodeGalleryImage, fArr);
                }
                Bitmap applyFilter = Img.applyFilter(decodeGalleryImage, Store.filter(this), 0, 0);
                Img.saveJpeg(applyFilter, Sessions.procFile(this, str, i), 90);
                applyFilter.recycle();
                Sessions.markReady(this, str, i);
                return true;
            }
            return false;
        } catch (Exception e) {
            if (i > 0) {
                Sessions.markCaptureFailed(this, str, i, "فشل استيراد الصورة: " + e.getMessage());
            }
            return false;
        }
    }

    private Bitmap decodeGalleryImage(Uri uri) throws Exception {
        int i;
        InputStream openInputStream = null;
        int i2 = 0;
        try {
            openInputStream = getContentResolver().openInputStream(uri);
        } catch (Exception e) {
        }
        try {
            int attributeInt = new ExifInterface(openInputStream).getAttributeInt("Orientation", 1);
            if (attributeInt == 6) {
                i2 = 90;
            } else if (attributeInt == 3) {
                i2 = 180;
            } else if (attributeInt == 8) {
                i2 = 270;
            }
            if (openInputStream != null) {
                openInputStream.close();
            }
            InputStream openInputStream2 = getContentResolver().openInputStream(uri);
            try {
                byte[] readAll = readAll(openInputStream2);
                int captureQuality = Store.captureQuality(this);
                if (captureQuality == 2) {
                    i = 3000;
                } else {
                    i = captureQuality == 1 ? 2200 : 1600;
                }
                Bitmap decodeBytes = Img.decodeBytes(readAll, i);
                if (openInputStream2 != null) {
                    openInputStream2.close();
                }
                return (decodeBytes == null || i2 == 0) ? decodeBytes : Img.rotate(decodeBytes, i2);
            } catch (Throwable th) {
                if (openInputStream2 != null) {
                    try {
                        openInputStream2.close();
                    } catch (Throwable th2) {
                        th.addSuppressed(th2);
                    }
                }
                throw th;
            }
        } finally {
        }
    }

    /* JADX INFO: Access modifiers changed from: private */
    public boolean importOne(String str, Uri uri) {
        int i;
        InputStream openInputStream;
        try {
            openInputStream = getContentResolver().openInputStream(uri);
            try {
                int attributeInt = new ExifInterface(openInputStream).getAttributeInt("Orientation", 1);
                if (attributeInt == 6) {
                    i = 90;
                } else if (attributeInt == 3) {
                    i = 180;
                } else {
                    i = attributeInt == 8 ? 270 : 0;
                }
                if (openInputStream != null) {
                    try {
                        openInputStream.close();
                    } catch (Exception e) {
                    }
                }
            } finally {
            }
        } catch (Exception e2) {
            i = 0;
        }
        try {
            openInputStream = getContentResolver().openInputStream(uri);
            try {
                byte[] readAll = readAll(openInputStream);
                int captureQuality = Store.captureQuality(this);
                Bitmap decodeBytes = Img.decodeBytes(readAll, captureQuality == 2 ? 3000 : captureQuality == 1 ? 2200 : 1600);
                if (openInputStream != null) {
                    openInputStream.close();
                }
                if (decodeBytes == null) {
                    return false;
                }
                if (i != 0) {
                    decodeBytes = Img.rotate(decodeBytes, i);
                }
                String str2 = "p" + System.currentTimeMillis() + addedSuffix();
                Bitmap copy = decodeBytes.copy(Bitmap.Config.ARGB_8888, false);
                Img.saveJpeg(copy, Store.origFile(this, str, str2), 92);
                copy.recycle();
                float[] detectCorners = Img.detectCorners(decodeBytes, Store.cropMarginPct(this) / 100.0d);
                if (detectCorners != null) {
                    float[] fArr = new float[8];
                    for (int i2 = 0; i2 < 4; i2++) {
                        int i3 = i2 * 2;
                        fArr[i3] = detectCorners[i3] * decodeBytes.getWidth();
                        int i4 = i3 + 1;
                        fArr[i4] = detectCorners[i4] * decodeBytes.getHeight();
                    }
                    decodeBytes = Img.warpPerspective(decodeBytes, fArr);
                }
                Bitmap applyFilter = Img.applyFilter(decodeBytes, Store.filter(this), 0, 0);
                Img.saveJpeg(applyFilter, Store.procFile(this, str, str2), 90);
                applyFilter.recycle();
                Store.Doc load = Store.load(this, str);
                if (load == null) {
                    return false;
                }
                load.pages.add(str2);
                Store.save(this, load);
                // رقم القرار من الصفحة المستوردة نفسها (نفس قواعد الكاميرا) — مربوط بالصفحة دي
                try {
                    String num = CaptureRead.readNow(this, str, str2, "");
                    Diag.log("import", "imported page=" + str2 + " num=" + (num == null || num.isEmpty() ? "—" : num));
                } catch (Throwable ignored) {}
                return true;
            } finally {
                if (openInputStream != null) {
                    try {
                        openInputStream.close();
                    } catch (Throwable th) {
                        th.addSuppressed(th);
                    }
                }
            }
        } catch (Exception e3) {
            return false;
        }
    }

    private synchronized String addedSuffix() {
        StringBuilder append;
        int i;
        append = new StringBuilder().append("_");
        i = this.suffixCounter;
        this.suffixCounter = i + 1;
        return append.append(i).toString();
    }

    private static byte[] readAll(InputStream inputStream) throws IOException {
        ByteArrayOutputStream byteArrayOutputStream = new ByteArrayOutputStream();
        byte[] bArr = new byte[8192];
        while (true) {
            int read = inputStream.read(bArr);
            if (read <= 0) {
                return byteArrayOutputStream.toByteArray();
            }
            byteArrayOutputStream.write(bArr, 0, read);
        }
    }

    @Override // android.app.Activity
    public void onBackPressed() {
        if (this.showTools || this.showSettings || this.openDocId != null || this.openSessionId != null) {
            showLibrary();
        } else {
            super.onBackPressed();
        }
    }
}
