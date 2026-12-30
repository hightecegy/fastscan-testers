package com.mahmoud.fastscanner;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.os.Bundle;
import android.view.WindowManager;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;

/** تحرير صفحة: زوايا قص، تدوير، فلاتر، سطوع/تباين، حفظ فوق النسخة المعالجة. */
public class EditorActivity extends Activity {
    private int themeSeen;
    private String docId;
    private String page;
    private CropView cropView;
    private Bitmap previewBase;      // نسخة معاينة من الأصل بعد التدوير الحالي
    private int rotation;            // درجات متراكمة
    private int filter;
    private int brightness;
    private int contrast;
    private boolean showFiltered;
    /** الفلاتر المعروضة في الشريط بترتيبها، بأسماء عربية واضحة. */
    private static final int[] VISIBLE = {1};   // فلتر واحد بس: تفتيح
    private static final String[] LABELS = {"بدون فلتر", "تفتيح", "تحسين", "ماجيك كولور",
            "إزالة ظل", "أبيض وأسود", "اقتصادي", "رمادي"};
    private final LinearLayout[] filterChips = new LinearLayout[Img.FILTER_NAMES.length];
    private final TextView[] filterLabels = new TextView[Img.FILTER_NAMES.length];
    private final ImageView[] filterThumbs = new ImageView[Img.FILTER_NAMES.length];

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        Ui.applyTheme(this);
        Ui.lockLtr(this);
        themeSeen = Ui.themeStamp;
        Img.loadPrefs(this);
        docId = getIntent().getStringExtra("docId");
        page = getIntent().getStringExtra("page");
        filter = Store.filter(this);
        buildUi();
        loadPreview();
    }

    @Override
    protected void onResume() {
        super.onResume();
        // الثيم اتغيّر واحنا في الخلفية؟ نعيد بناء الشاشة عشان الألوان تبقى صح
        if (themeSeen != 0 && themeSeen != Ui.themeStamp) { themeSeen = Ui.themeStamp; recreate(); return; }
        if (Store.keepScreenOn(this)) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
    }

    @Override
    protected void onPause() {
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        super.onPause();
    }

    private void buildUi() {
        LinearLayout root = Ui.column(this);
        root.setBackgroundColor(Ui.BG);
        root.setPadding(Ui.dp(this, 14), Ui.dp(this, 12), Ui.dp(this, 14), Ui.dp(this, 12));

        LinearLayout header = Ui.row(this);
        LinearLayout ht = Ui.column(this);
        ht.addView(Ui.title(this, "معاينة الصفحة", 19));
        ht.addView(Ui.muted(this, "قص وتصحيح منظور وفلاتر", 10.5f));
        header.addView(ht, Ui.weight(1));
        TextView back = Ui.iconBtn(this, "→", Ui.TEXT);
        back.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });
        header.addView(back);
        root.addView(header);
        root.addView(Ui.text(this, "اسحب الزوايا — بتنجذب لحواف الورقة لوحدها، أو دوس «تلقائي».",
                11.5f, Ui.MUTED, false));

        cropView = new CropView(this);
        LinearLayout.LayoutParams cp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, 0);
        cp.weight = 1;
        Ui.margins(cropView, this, 0, 10, 0, 10);
        root.addView(cropView, cp);

        // أزرار أدوات
        LinearLayout tools = Ui.row(this);
        Button rotate = Ui.button(this, "تدوير", false);
        rotate.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { rotate90(); }
        });
        tools.addView(rotate, Ui.weight(1));
        Button auto = Ui.button(this, "تلقائي", true);
        auto.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { autoDetect(true); }
        });
        Ui.margins(auto, this, 6, 0, 0, 0);
        tools.addView(auto, Ui.weight(1));
        Button reset = Ui.button(this, "إعادة الزوايا", false);
        reset.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                float[] cal = Store.calibration(EditorActivity.this);
                cropView.resetCorners(cal[0], cal[1], cal[2], cal[3]);
            }
        });
        Ui.margins(reset, this, 6, 0, 6, 0);
        tools.addView(reset, Ui.weight(1));
        final Button toggle = Ui.button(this, "معاينة", false);
        toggle.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                showFiltered = !showFiltered;
                toggle.setText(showFiltered ? "إخفاء" : "معاينة");
                refreshPreview();
            }
        });
        tools.addView(toggle, Ui.weight(1));
        for (int i = 0; i < tools.getChildCount(); i++) {
            View c = tools.getChildAt(i);
            if (c instanceof Button) {
                ((Button) c).setTextSize(11.5f);
                ((Button) c).setMinHeight(Ui.dp(this, 42));
                ((Button) c).setPadding(Ui.dp(this, 6), Ui.dp(this, 6), Ui.dp(this, 6), Ui.dp(this, 10));
            }
        }
        root.addView(tools);

        // ---- شريط الفلاتر: شريحة لكل فلتر بصورة مصغرة والاسم العربي ----
        LinearLayout fHead = Ui.row(this);
        fHead.addView(Ui.text(this, "الفلاتر", 14, Ui.TEXT, true), Ui.weight(1));
        fHead.addView(Ui.text(this, "فوق ناتج «بدون فلتر»", 10, Ui.MUTED, false));
        Ui.margins(fHead, this, 2, 10, 2, 6);
        root.addView(fHead);

        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        LinearLayout filterRow = Ui.row(this);
        for (int k = 0; k < VISIBLE.length; k++) {
            final int idx = VISIBLE[k];
            LinearLayout chip = Ui.column(this);
            chip.setGravity(Gravity.CENTER_HORIZONTAL);
            chip.setPadding(Ui.dp(this, 5), Ui.dp(this, 5), Ui.dp(this, 5), Ui.dp(this, 5));
            ImageView iv = new ImageView(this);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            iv.setBackground(Ui.bg(Ui.CARD2, 10, this));
            iv.setClipToOutline(true);
            chip.addView(iv, new LinearLayout.LayoutParams(Ui.dp(this, 68), Ui.dp(this, 68)));
            TextView lbl = Ui.text(this, LABELS[idx], 10, Ui.TEXT, false);
            lbl.setGravity(Gravity.CENTER);
            lbl.setSingleLine(true);
            Ui.margins(lbl, this, 0, 4, 0, 0);
            chip.addView(lbl, new LinearLayout.LayoutParams(Ui.dp(this, 72),
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            View.OnClickListener pick = new View.OnClickListener() {
                @Override public void onClick(View v) {
                    filter = idx;
                    showFiltered = true;
                    updateFilterUi();
                    refreshPreview();
                }
            };
            chip.setOnClickListener(pick);
            iv.setOnClickListener(pick);
            filterChips[idx] = chip;
            filterThumbs[idx] = iv;
            filterLabels[idx] = lbl;
            Ui.margins(chip, this, 0, 0, 8, 0);
            filterRow.addView(chip);
        }
        hs.addView(filterRow);
        // ارتفاع ثابت 110dp: 68dp صورة + 10sp اسم + هوامش — مفيش قص للأسماء
        root.addView(hs, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 110)));

        root.addView(sliderRow("السطوع", new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                brightness = p - 60;
                if (fromUser) refreshPreview();
            }
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) {}
        }));
        root.addView(sliderRow("التباين", new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                contrast = p - 60;
                if (fromUser) refreshPreview();
            }
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) {}
        }));

        Button save = Ui.button(this, "حفظ الصفحة", true);
        save.setTextSize(14);
        Ui.margins(save, this, 0, 12, 0, 4);
        save.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { savePage(); }
        });
        root.addView(save);
        setContentView(root);
        updateFilterUi();
    }

    private LinearLayout sliderRow(String label, SeekBar.OnSeekBarChangeListener listener) {
        LinearLayout row = Ui.row(this);
        TextView t = Ui.text(this, label, 13, Ui.MUTED, false);
        t.setMinWidth(Ui.dp(this, 64));
        row.addView(t);
        SeekBar sb = new SeekBar(this);
        sb.setMax(120);
        sb.setProgress(60);
        sb.setOnSeekBarChangeListener(listener);
        row.addView(sb, Ui.weight(1));
        return row;
    }

    /** خلفية الشريحة: متدرجة بحد براند للمختارة، وكارت عادي لغيرها. */
    private Drawable chipBg(boolean sel) {
        if (!sel) {
            GradientDrawable g = Ui.bg(Ui.CARD, 16, this);
            g.setStroke(Math.max(1, Ui.dp(this, 1)), Ui.FIELD_STROKE);
            return g;
        }
        GradientDrawable outer = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{Ui.BRAND1, Ui.BRAND2, Ui.BRAND3});
        outer.setCornerRadius(Ui.dp(this, 16));
        GradientDrawable inner = Ui.bg(Ui.CARD, 13, this);
        LayerDrawable ld = new LayerDrawable(new Drawable[]{outer, inner});
        int in = Ui.dp(this, 3);
        ld.setLayerInset(1, in, in, in, in);
        return ld;
    }

    private void updateFilterUi() {
        for (int i = 0; i < filterChips.length; i++) {
            if (filterChips[i] == null) continue;
            boolean sel = i == filter;
            filterChips[i].setBackground(chipBg(sel));
            filterLabels[i].setTextColor(sel ? Ui.AMBER : Ui.TEXT);
            filterLabels[i].setTypeface(sel ? Ui.bold(this) : Ui.regular(this));
        }
    }

    private void loadPreview() {
        new Thread(new Runnable() {
            @Override public void run() {
                File orig = Store.origFile(EditorActivity.this, docId, page);
                File src = orig.exists() ? orig : Store.procFile(EditorActivity.this, docId, page);
                final Bitmap bmp = Img.loadScaled(src, 1400);
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (bmp == null) {
                            Toast.makeText(EditorActivity.this, "تعذر قراءة الصفحة", Toast.LENGTH_LONG).show();
                            finish();
                            return;
                        }
                        previewBase = bmp;
                        float[] cal = Store.calibration(EditorActivity.this);
                        cropView.resetCorners(cal[0], cal[1], cal[2], cal[3]);
                        autoDetect(false);
                        refreshPreview();
                        buildFilterThumbs();
                    }
                });
            }
        }).start();
    }

    /** معاينات فلاتر سريعة على مصغرة، في خيط خلفي. */
    private void buildFilterThumbs() {
        if (previewBase == null) return;
        final Bitmap base = previewBase;
        new Thread(new Runnable() {
            @Override public void run() {
                int max = Math.max(base.getWidth(), base.getHeight());
                float sc = 160f / max;
                Bitmap small = Bitmap.createScaledBitmap(base,
                        Math.max(20, Math.round(base.getWidth() * sc)),
                        Math.max(20, Math.round(base.getHeight() * sc)), true);
                for (int i = Img.FILTER_LIGHTEN; i <= Img.FILTER_LIGHTEN; i++) {
                    Bitmap copy = small.copy(Bitmap.Config.ARGB_8888, false);
                    final Bitmap thumb = Img.applyFilter(copy, i, 0, 0);
                    final int idx = i;
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            if (filterThumbs[idx] != null) filterThumbs[idx].setImageBitmap(thumb);
                        }
                    });
                }
                small.recycle();
            }
        }).start();
    }

    /** تعرّف فوري على الورقة: زوايا + نقاط مغناطيس للسحب. */
    private void autoDetect(final boolean announce) {
        if (previewBase == null) return;
        final Bitmap base = previewBase;
        new Thread(new Runnable() {
            @Override public void run() {
                final EdgeDetect.Result r = Img.detectPaper(base);
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (r.corners != null && CropGate.ok(r.corners, r.confidence,
                                base.getWidth(), base.getHeight())) {
                            System.arraycopy(r.corners, 0, cropView.corners, 0, 8);
                            cropView.magnetPoints = r.magnet;
                            cropView.magnetLines = r.magnetLines;
                            cropView.magnetEnabled = Store.magnetOn(EditorActivity.this);
                            cropView.invalidate();
                            if (announce) {
                                Toast.makeText(EditorActivity.this,
                                        "تم التعرف على الورقة ✓ الزوايا على حوافها",
                                        Toast.LENGTH_SHORT).show();
                            }
                        } else {
                            cropView.magnetPoints = r.magnet;
                            cropView.magnetLines = r.magnetLines;
                            cropView.magnetEnabled = Store.magnetOn(EditorActivity.this);
                            if (announce) {
                                Toast.makeText(EditorActivity.this,
                                        "مش متعرف على الورقة: " + r.reason
                                                + " — اسحب الزوايا وهتنجذب للحواف",
                                        Toast.LENGTH_LONG).show();
                            }
                        }
                    }
                });
            }
        }).start();
    }

    private void rotate90() {
        if (previewBase == null) return;
        rotation = (rotation + 90) % 360;
        previewBase = Img.rotate(previewBase, 90);
        cropView.resetCorners(0.04f, 0.04f, 0.96f, 0.96f);
        refreshPreview();
        autoDetect(false);
    }

    private void refreshPreview() {
        if (previewBase == null) return;
        if (!showFiltered) {
            cropView.setBitmap(previewBase);
            return;
        }
        final Bitmap base = previewBase;
        final int f = filter, br = brightness, co = contrast;
        new Thread(new Runnable() {
            @Override public void run() {
                Bitmap small = base;
                int max = Math.max(base.getWidth(), base.getHeight());
                if (max > 900) {
                    float s = 900f / max;
                    small = Bitmap.createScaledBitmap(base,
                            Math.round(base.getWidth() * s), Math.round(base.getHeight() * s), true);
                }
                Bitmap copy = small.copy(Bitmap.Config.ARGB_8888, false);
                if (small != base) small.recycle();
                final Bitmap out = Img.applyFilter(copy, f, br, co);
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (showFiltered) cropView.setBitmap(out);
                    }
                });
            }
        }).start();
    }

    private void savePage() {
        final float[] cornersFrac = cropView.corners.clone();
        final int rot = rotation, f = filter, br = brightness, co = contrast;
        Toast.makeText(this, "جارٍ الحفظ…", Toast.LENGTH_SHORT).show();
        new Thread(new Runnable() {
            @Override public void run() {
                File orig = Store.origFile(EditorActivity.this, docId, page);
                File src = orig.exists() ? orig : Store.procFile(EditorActivity.this, docId, page);
                Bitmap bmp = Img.loadScaled(src, 3000);
                boolean ok = false;
                if (bmp != null) {
                    if (rot != 0) bmp = Img.rotate(bmp, rot);
                    float[] px = new float[8];
                    for (int i = 0; i < 4; i++) {
                        px[i * 2] = cornersFrac[i * 2] * bmp.getWidth();
                        px[i * 2 + 1] = cornersFrac[i * 2 + 1] * bmp.getHeight();
                    }
                    bmp = Img.warpPerspective(bmp, px);
                    bmp = Img.applyFilter(bmp, f, br, co);
                    ok = Img.saveJpeg(bmp, Store.procFile(EditorActivity.this, docId, page), 90);
                    bmp.recycle();
                }
                final boolean done = ok;
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        Toast.makeText(EditorActivity.this,
                                done ? "اتحفظت الصفحة ✓" : "فشل الحفظ",
                                Toast.LENGTH_LONG).show();
                        if (done) finish();
                    }
                });
            }
        }).start();
    }
}
