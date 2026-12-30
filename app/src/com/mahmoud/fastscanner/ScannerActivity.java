package com.mahmoud.fastscanner;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.drawable.GradientDrawable;
import android.graphics.ImageFormat;
import android.graphics.Matrix;
import android.graphics.RectF;
import android.graphics.SurfaceTexture;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.AudioManager;
import android.media.Image;
import android.media.ImageReader;
import android.media.ToneGenerator;
import android.os.Bundle;
import android.view.WindowManager;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.util.Size;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.List;

/**
 * سكانر الحامل العلوي: معاينة Camera2 بإطار A4 ومعايرة، وضع دفعات
 * والتقاط تلقائي عند ثبات الصفحة بعد قلبها (كشف حركة من إطارات YUV صغيرة).
 *
 * عتبات الحركة (متوسط فرق إضاءة 0..255 بين إطارين):
 * حركة واضحة > 7، استقرار < 2.5 لمدة ~0.9 ثانية ثم عد تنازلي قصير.
 * هذه القيم تقديرية وتحتاج ضبطًا بعد التجربة على الحامل الحقيقي وإضاءته.
 */
public class ScannerActivity extends Activity {
    private int themeSeen;
    private static final double MOTION_THRESHOLD = 7.0;
    private static final double STABLE_THRESHOLD = 2.5;
    private static final long STABLE_MS = 280;
    private static final long COUNTDOWN_MS = 350;
    private static final long COOLDOWN_MS = 900;

    // ---- المسح السريع (الافتراضي): تصوير فوري على أول فريم واثق، وقفل لحد قلب الصفحة ----
    private static final double FAST_CONF = 0.47;      // عتبة «شوف الورقة» للتصوير الفوري
    private static final long FAST_LOCK_MIN_MS = 700;  // أقل مدة قفل بعد اللقطة (ضد التكرار)
    private static final long FAST_LOCK_MAX_MS = 9000; // مهلة قصوى لو الكشف اتلخبط
    private static final int FAST_LOST_FRAMES = 2;     // فريمات اختفاء الورقة اللي تعتبر قلب صفحة
    private static final long FAST_WARMUP_MS = 800;    // استنى الكاميرا تسخن قبل أول لقطة
    private static final long FAST_MIN_COOLDOWN_MS = 1500; // أقل مدة بين لقطتين
    private static final int FAST_LOST_TO_UNLOCK = 3;      // اختفاء الورقة ٣ فريمات = قلب صفحة
    private static final double FAST_SHIFT_FRAC = 0.12;    // إزاحة زاوية > 12% = صفحة جديدة
    private static final double FAST_AREA_CHANGE = 0.25;   // تغيّر مساحة > 25% = صفحة جديدة
    private static final long FAST_UNLOCK_MS = 700;       // القفل ما يمنعش التصوير أكتر من كده (700 مللي)
    /** آلة حالات التصوير (WAIT_CHANGE / WAIT_STABLE) وكل عتباتها في CaptureFsm. */
    private final CaptureFsm captureFsm = new CaptureFsm();
    /** نسبة البكسلات المتحركة في الفريم الحالي (إيد عدّاية = حركة). */
    private double lastMotionFrac;
    /** أكبر بقعة جلد في الفريم الحالي (إيد ساكنة = لون جلد). */

    private enum AutoState { OFF, WAIT_FIRST_STABLE, WAIT_MOTION, SETTLING, COUNTDOWN, COOLDOWN,
                             FAST_LOOK, FAST_LOCKED }

    private String docId;
    // ---------- فحص جودة الصفحات (خلفي، مابيوقفش التصوير) ----------
    private String qaDocId;           // الملف اللي الصفحة بتتسجل فيه (null في وضع الجلسات)
    private String qaPage;            // اسم الصفحة الحالية
    private boolean qaCropped = true; // اتقصت على حدود الورق؟
    private double qaResidual;        // الميل المتبقي بعد القص (درجات)
    private Bitmap qaSmall;           // نسخة التحليل 420px — بتستخدم للمصغّرة كمان    private String docId;
    /** لما يتفتح من المتصفح: نصدّر PDF ونرجّعه للموقع. */
    private boolean pdfResult;
    private boolean pdfDelivered;
    private String sessionId;
    private boolean singleShot = false;
    /** وضع الفولدر: اسم الفولدر اللي اللقطات بتتحفظ فيه (فاضي = وضع عادي). */
    private String folderMode = "";
    /** عدد الصفحات في الملف الواحد في وضع الفولدر (1 للصور، 3 للصور — بيقف عند 2 لو المستخدم خلّص). */
    private int pagesPerDoc = 0;
    private int folderShots = 0;
    /** عدّاد اللقطات المعروض — بيزيد لحظة الالتقاط نفسها مش بعد المعالجة. */
    private volatile int shotsShown;
    /** «إعادة تصوير» ملف موجود: مسار منفصل تمامًا — يدوي بالكامل، والصفحات الجديدة تستبدل القديمة. */
    private boolean manualOnly = false;
    private boolean redoMode = false;
    private boolean redoWiped = false;
    /** «خلصت» اتضغط: أي لقطة لسه في الطابور أو نصّها متعالج بتتشال ومش بتتحول مستند. */
    private volatile boolean closing;
    private final Object saveLock = new Object();
    /** عدد اللقطات اللي في الطابور أو بتتعالج دلوقتي. */
    private final java.util.concurrent.atomic.AtomicInteger pendingPages =
            new java.util.concurrent.atomic.AtomicInteger();
    private String replacePage;
    private TextureView textureView;
    private ScanOverlayView overlay;
    private FrameLayout previewBox;
    private LinearLayout filterStrip;
    private LinearLayout magicRow;
    private volatile boolean stripBusy;
    private FrameLayout frameBox;
    private ImageView bgView;
    private Bitmap bgBmp;
    private TextView statusText;
    private TextView countText;
    private TextView badgeView;
    private TextView pageCountText;
    private TextView filterChip;
    private TextView creaseChip;
    private TextView folderLine;
    private ImageView folderIcon;
    private LinearLayout folderRowRef;
    private FrameLayout camRoot;
    private boolean flyBusy = false;
    private TextView zoomButton;
    private float zoomLevel = 1f;
    private android.graphics.Rect activeArray;
    private byte[] yBuf;
    private byte[] yRow;
    private Button pauseButton;
    private ImageView thumbView;
    private HorizontalScrollView stripScrollView;
    private ImageView paramPreview;
    private int previewSeq;
    private boolean stripPending;
    private TextView stripToggle;
    private FrameLayout.LayoutParams magicLp;
    /** إيقاف مؤقت للالتقاط التلقائي (زرار ⏸). */
    private boolean capturePaused;
    private TextView shutterView;
    private LinearLayout manualCaptureBtn;
    /** منطقة المقارنة الافتراضية لما مستطيل الورقة مش متكشف (وسط الكادر). */
    private static final float[] CENTER_RECT = {0.10f, 0.08f, 0.90f, 0.92f};
    /** وقت آخر لقطة (لحارس «مفيش لقطة»). */
    private long lastCaptureAtWall;
    private Button torchButton;
    private LinearLayout calibBar;

    private HandlerThread cameraThread;
    private Handler cameraHandler;
    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private CameraDevice cameraDevice;
    private CameraCaptureSession session;
    private ImageReader jpegReader;
    private ImageReader yuvReader;
    private Size previewSize;
    private int sensorOrientation = 90;
    private boolean flashAvailable;
    private boolean torchOn;
    private boolean autoMode;
    private volatile boolean capturing;
    private volatile AutoState autoState = AutoState.OFF;
    /** المسح السريع: تصوير فوري أول ما الورقة تبان + قفل لحد قلب الصفحة. */
    private volatile boolean fastMode;
    private int fastLostFrames;
    private int fastChangedFrames;
    private int fastGoodFrames;          // فريمات ورق صالحة ورا بعض
    private long lastPageHash;           // dHash آخر صفحة اتصرّفت
    private volatile boolean captureAllowed = true;
    private byte[] lastY;                // آخر إطار Y (لبصمة dHash)
    private int lastYw, lastYh;
    /** الرباعي اللي اتأكد على الشاشة وقت اللقطة — بيكمّل مع الصورة للمعالجة. */
    private volatile float[] quadAtCapture;
    private volatile double quadConfAtCapture;
    private boolean fastMotionSeen;
    private long cameraOpenedAt;
    // وضع المسح السريع (High-speed): التقاط مستمر مع كشف قلب الصفحة
    private volatile boolean highSpeed;
    // طابور معالجة متسلسل: الالتقاط ميتوقفش على المعالجة
    private final java.util.concurrent.ExecutorService processQueue =
            java.util.concurrent.Executors.newSingleThreadExecutor();
    /** عدد الصفحات في الطابور — بيتغيّر على الـmain thread بس. */
    private int procBusy;
    private TextView procText;
    private volatile int[] sigAtCapture;
    private volatile int[] sigNow;
    private volatile double inkAtCapture;
    private volatile double inkNow;
    private volatile boolean similarFlag;
    private volatile String noteOut;
    /** تشخيص: مقاس المدخل → مقاس الناتج + ثقة الكشف */
    private volatile String dimsOut;
    /** لو الكاميرا بطلت تبعت فريمات (خيط مات مثلاً) بنعيد تشغيلها بدل ما الشاشة تقف */
    private final Runnable cameraWatchdog = new Runnable() {
        @Override public void run() {
            try {
                long now = System.currentTimeMillis();
                if (cameraDevice != null && lastFrameAt > 0 && now - lastFrameAt > 4000
                        && !capturing) {
                    if (cameraRestarts < 3) {
                        cameraRestarts++;
                        setStatus("الكاميرا بطلت تستجيب — بعيد تشغيلها…");
                        android.util.Log.e("Scanak", "camera watchdog: restart #" + cameraRestarts);
                        closeCamera();
                        openCamera();
                    } else {
                        setStatus("الكاميرا واقفة — اقفل الشاشة وافتحها تاني");
                    }
                }
            } catch (Throwable ignored) {}
            uiHandler.postDelayed(this, 3000);
        }
    };

    /** بياخد لقطة صغيرة من المعاينة كل ٧٠٠ms ويستخدمها كخلفية مضببة */
    private final Runnable bgUpdater = new Runnable() {
        @Override public void run() {
            try {
                if (bgView != null && textureView != null && textureView.isAvailable()) {
                    Bitmap small = textureView.getBitmap(36, 48);
                    if (small != null) {
                        bgView.setImageBitmap(small);
                        Bitmap old = bgBmp;
                        bgBmp = small;
                        if (old != null && old != small) old.recycle();
                    }
                }
            } catch (Throwable ignored) {}
            uiHandler.postDelayed(this, 700);
        }
    };
    private int captureSeq;
    private volatile boolean pendingCapture;
    private volatile long lastFrameAt;
    private int cameraRestarts;
    /** أرقام صفحات لسه بتتعالج — للمراقبة اللي بتمسك أي تعليق */
    private final java.util.Set<Integer> pendingNumbers =
            java.util.Collections.synchronizedSet(new java.util.HashSet<Integer>());
    private byte[] prevY;
    private int prevYW, prevYH;
    private long stableSince;
    private long stateSince;
    private ToneGenerator tone;
    // تعرّف حي على الورقة (v1.2)
    private volatile float[] smoothedQuad;
    /** مستطيل الورقة في إحداثيات مستوى Y (كسور 0..1) — كشف تغيّر الصفحة بيحصل جواه بس. */
    private volatile float[] paperRect;
    /** عدد الفريمات المتتالية اللي مفيش ورقة فيها (لإعادة التسليح السريع). */
    private int noPaperFrames;
    private long noPaperSince;
    private volatile double paperConfidence;
    private volatile String paperReason = "";
    private volatile boolean quadStable;
    /** الرباعي شكله ورق فعلاً (سطوع + شكل) — غير كده مفيش إطار. */
    private volatile boolean paperLooksReal;
    private long lastDetectAt;
    private long quadStableSince;
    private int consistentDetections;
    private int displayDegrees;
    private String captureNote = "";

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        try {
            Ui.applyTheme(this);
        Ui.lockLtr(this);
        themeSeen = Ui.themeStamp;
            docId = getIntent().getStringExtra("docId");
            pdfResult = getIntent().getBooleanExtra("pdfResult", false);
            sessionId = getIntent().getStringExtra("sessionId");
            singleShot = getIntent().getBooleanExtra("singleShot", false);
            folderMode = getIntent().getStringExtra("folder");
            if (folderMode == null) folderMode = "";
            pagesPerDoc = getIntent().getIntExtra("pagesPerDoc", 0);
            replacePage = getIntent().getStringExtra("replacePage");
            // إعادة تصوير ملف موجود: نفس الملف، من غير فولدر ومن غير تقسيم — والصفحات القديمة تتشال.
            manualOnly = getIntent().getBooleanExtra("manualOnly", false);
            String redo = getIntent().getStringExtra("redoDocId");
            if (redo != null && !redo.isEmpty()) {
                redoMode = true;
                docId = redo;
                folderMode = "";
                pagesPerDoc = 0;
            }
            Store.purgeModePrefs(this);
            // وضع واحد بس: التقاط تلقائي بالثبات، من غير مغناطيس ولا كشف حدود في المعاينة.
            fastMode = true;
            autoMode = true;
            highSpeed = true;
            android.util.Log.i("Scanak", "camera mode=single (auto-capture, no magnet, no detection)");
            torchOn = Store.torchDefault(this);
            buildUi();
            autoState = fastMode ? AutoState.FAST_LOOK
                    : (autoMode ? AutoState.WAIT_FIRST_STABLE : AutoState.OFF);
            updateAutoButton();
            if (fastMode) {
                setStatus("التقاط تلقائي — وجّه الكاميرا على الورقة");
            }
            if (redoMode || manualOnly) {
                // إعادة التصوير / فولدر الصورتين / استبدال صفحة: يدوي بالكامل — مفيش التقاط آلي
                autoMode = false;
                autoState = AutoState.OFF;
                updateAutoButton();
                setStatus(redoMode
                        ? "إعادة تصوير — دوس الزرار لكل ورقة. الالتقاط التلقائي متوقف"
                        : "تصوير يدوي — دوس الزرار لكل ورقة");
                android.util.Log.i("Scanak", "camera mode=redo doc=" + docId);
            }
            if (!folderMode.isEmpty() && folderLine != null) {
                if (folderRowRef != null) folderRowRef.setVisibility(View.VISIBLE);
                updateFolderLine(0);
            }

            updateCountAndThumb();
        } catch (Throwable t) {
            Crash.log(this, "scannerOnCreate", t);
            showFatal(t);
        }
    }

    /** شاشة خطأ واضحة بدل ما التطبيق يقع — بتعرض اسم الاستثناء ورسالته. */
    private void showFatal(Throwable t) {
        try {
            LinearLayout root = Ui.column(this);
            root.setBackgroundColor(0xFF14100C);
            root.setPadding(Ui.dp(this, 20), Ui.dp(this, 20), Ui.dp(this, 20), Ui.dp(this, 20));
            root.addView(Ui.text(this, "خطأ في شاشة الكاميرا", 20, 0xFFFFFFFF, true));
            StringBuilder sb = new StringBuilder();
            sb.append(t.getClass().getName()).append("\n");
            sb.append(String.valueOf(t.getMessage())).append("\n\n");
            StackTraceElement[] st = t.getStackTrace();
            for (int i = 0; i < Math.min(6, st.length); i++) {
                sb.append(st[i].toString()).append("\n");
            }
            TextView tv = Ui.text(this, sb.toString(), 11, 0xFFFFD8D8, false);
            tv.setTextIsSelectable(true);
            Ui.margins(tv, this, 0, 10, 0, 0);
            root.addView(tv);
            Button back = Ui.button(this, "رجوع", true);
            Ui.margins(back, this, 0, 16, 0, 0);
            back.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { finish(); }
            });
            root.addView(back);
            setContentView(Ui.scroll(this, root));
        } catch (Throwable ignored) {
        }
    }


    /** يحفظ الصفحة الثانية من صفحتي الكتاب: رقم جديد في الجلسة، أو صفحة جديدة في المستند. */
    private void saveExtraPage(Bitmap part, boolean sessionMode, int q) {
        try {
            if (sessionMode) {
                int n2 = Sessions.reserveNumber(ScannerActivity.this, sessionId);
                if (n2 <= 0) { part.recycle(); return; }
                java.io.File o2 = Sessions.origFile(ScannerActivity.this, sessionId, n2);
                Img.saveJpeg(part, o2, q);
                Img.saveJpeg(part, Sessions.procFile(ScannerActivity.this, sessionId, n2), q);
                o2.delete();
                Sessions.markReady(ScannerActivity.this, sessionId, n2);
            } else if (docId != null) {
                String pid = "p" + System.currentTimeMillis() + "b";
                java.io.File o3 = Store.origFile(ScannerActivity.this, docId, pid);
                Img.saveJpeg(part, o3, q);
                Img.saveJpeg(part, Store.procFile(ScannerActivity.this, docId, pid), q);
                o3.delete();
                Store.Doc doc = Store.load(ScannerActivity.this, docId);
                if (doc != null) {
                    doc.pages.add(pid);
                    Store.save(ScannerActivity.this, doc);
                }
            }
        } catch (Exception ignored) {
        } finally {
            part.recycle();
        }
    }


    /** المسح السريع: تصوير فوري على أول فريم واثق، وقفل لحد ما الصفحة تتغيّر. */
    /** إيقاف/تشغيل الالتقاط التلقائي (زرار ⏸) — الوضع نفسه ما بيتغيّرش. */
    private void toggleCapture() {
        capturePaused = !capturePaused;
        if (capturePaused) {
            autoState = AutoState.OFF;
            setStatus("الالتقاط التلقائي متوقف — دوس التصوير بنفسك");
        } else {
            autoState = AutoState.FAST_LOOK;
            stateSince = System.currentTimeMillis();
            stableSince = 0;
            fastGoodFrames = 0;
            prevY = null;
            setStatus("التقاط تلقائي — وجّه الكاميرا على الورقة");
        }
        updateAutoButton();
    }

    private void buildUi() {
        // زي أدوبي سكان: شريط علوي أسود + معاينة كبيرة + شريط سفلي أسود
        FrameLayout root = new FrameLayout(this);
        camRoot = root;
        root.setBackgroundColor(Ui.CAMERA_BG);
        root.setClipChildren(true);

        bgView = new ImageView(this);
        bgView.setScaleType(ImageView.ScaleType.CENTER_CROP);
        bgView.setAlpha(0.5f);
        root.addView(bgView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        previewBox = new FrameLayout(this);
        previewBox.setClipChildren(true);
        frameBox = new FrameLayout(this);
        frameBox.setClipChildren(true);
        textureView = new TextureView(this);
        frameBox.addView(textureView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        overlay = new ScanOverlayView(this);
        overlay.magnetEnabled = Store.magnetOn(this);
        overlay.cal = Store.calibration(this);
        frameBox.addView(overlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        previewBox.addView(frameBox, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        FrameLayout.LayoutParams previewLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        previewLp.topMargin = Ui.dp(this, 56);
        previewLp.bottomMargin = Ui.dp(this, 104);
        root.addView(previewBox, previewLp);

        // ---- الشريط العلوي: «خلصت» + عنوان وعدّاد صفحات + فلاش (الـX اتشال) ----
        LinearLayout topBar = Ui.row(this);
        topBar.setBackgroundColor(Ui.CAMERA_BG);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(Ui.dp(this, 10), 0, Ui.dp(this, 10), 0);

        // بدل الـX: «خلصت» — نفس مسار الإنهاء الآمن اللي بيستنى اللقطات المعلّقة تتسجل
        TextView close = Ui.text(this, "خلصت", 12.5f, Ui.ON_ACCENT, true);
        close.setGravity(Gravity.CENTER);
        close.setBackground(Ui.bg(Ui.AMBER_ACCENT, 14, this));
        close.setPadding(Ui.dp(this, 12), Ui.dp(this, 7), Ui.dp(this, 12), Ui.dp(this, 7));
        close.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });
        topBar.addView(close, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout titles = Ui.column(this);
        Ui.margins(titles, this, 12, 0, 0, 0);
        titles.addView(Ui.text(this, "مسح مستند", 15, 0xFFFFFFFF, true));
        pageCountText = Ui.text(this, "0 صفحة", 11, 0xFF9FB0AA, false);
        titles.addView(pageCountText);
        // سطر الفولدر — سطر مستقل تحت العدّاد، مفيش تراكب مع أي زرار
        LinearLayout folderRow = Ui.row(this);
        folderRow.setGravity(Gravity.CENTER_VERTICAL);
        folderRow.setVisibility(View.GONE);
        folderIcon = new ImageView(this);
        folderIcon.setImageDrawable(Icons.of(Icons.FOLDER, 0xFFFDA92E));
        folderRow.addView(folderIcon, new LinearLayout.LayoutParams(Ui.dp(this, 14), Ui.dp(this, 14)));
        folderLine = Ui.text(this, "", 10.5f, 0xFFFDA92E, true);
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        flp.setMargins(Ui.dp(this, 5), 0, 0, 0);
        folderRow.addView(folderLine, flp);
        titles.addView(folderRow);
        folderRowRef = folderRow;
        topBar.addView(titles, Ui.weight(1));

        Button menu = new Button(this);
        menu.setText("⋮");
        menu.setTextSize(18);
        menu.setTextColor(0xFFFFFFFF);
        menu.setBackgroundColor(0x00000000);
        menu.setPadding(0, 0, 0, 0);
        topBar.addView(menu, new LinearLayout.LayoutParams(Ui.dp(this, 36), Ui.dp(this, 40)));

        zoomButton = Ui.text(this, "1×", 12, 0xFFFFFFFF, true);
        zoomButton.setGravity(Gravity.CENTER);
        zoomButton.setBackground(Ui.bg(0x33FFFFFF, 16, this));
        zoomButton.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { cycleZoom(); }
        });
        Ui.margins(zoomButton, this, 6, 0, 6, 0);
        topBar.addView(zoomButton, new LinearLayout.LayoutParams(Ui.dp(this, 42), Ui.dp(this, 40)));

        torchButton = new Button(this);
        torchButton.setText("⚡");
        torchButton.setTextSize(17);
        torchButton.setTextColor(0xFFFFFFFF);
        torchButton.setBackground(Ui.bg(0x33FFFFFF, 16, this));
        torchButton.setPadding(0, 0, 0, 0);
        torchButton.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { toggleTorch(); }
        });
        topBar.addView(torchButton, new LinearLayout.LayoutParams(Ui.dp(this, 40), Ui.dp(this, 40)));
        FrameLayout.LayoutParams topLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 56));
        topLp.gravity = Gravity.TOP;
        root.addView(topBar, topLp);

        // «جارٍ المعالجة N» — المستخدم يعرف إن فيه شغل بيحصل مش التطبيق واقف
        procText = Ui.text(this, "", 11, 0xFFDCE7F7, true);
        procText.setPadding(Ui.dp(this, 8), Ui.dp(this, 3), Ui.dp(this, 8), Ui.dp(this, 3));
        procText.setBackground(Ui.bg(0x99000000, 9, this));
        procText.setVisibility(View.GONE);
        FrameLayout.LayoutParams procLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        procLp.gravity = Gravity.TOP | Gravity.START;
        procLp.topMargin = Ui.dp(this, 58);
        procLp.leftMargin = Ui.dp(this, 10);
        root.addView(procText, procLp);

        // سطر حالة صغير مؤقت تحت الشريط العلوي (بيختفي لوحده)
        statusText = Ui.text(this, "", 11, 0xFFDCE7F7, true);
        statusText.setSingleLine(true);
        statusText.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        statusText.setBackgroundColor(0x99000000);
        statusText.setPadding(Ui.dp(this, 10), Ui.dp(this, 4), Ui.dp(this, 10), Ui.dp(this, 4));
        statusText.setVisibility(View.GONE);
        FrameLayout.LayoutParams stLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        stLp.gravity = Gravity.TOP;
        stLp.topMargin = Ui.dp(this, 56);
        root.addView(statusText, stLp);
        countText = Ui.text(this, "", 1, 0x00000000, false);
        countText.setVisibility(View.GONE);
        root.addView(countText, new FrameLayout.LayoutParams(1, 1));

        // ---- لوحة الخيارات (تظهر من ⋮) ----
        final LinearLayout extraPanel = Ui.column(this);
        extraPanel.setBackground(Ui.bg(0xF20A1120, 18, this));
        extraPanel.setPadding(Ui.dp(this, 10), Ui.dp(this, 10), Ui.dp(this, 10), Ui.dp(this, 10));
        extraPanel.setVisibility(View.GONE);

        Button timer = Ui.button(this, "تصوير بعد ٣ ثوانٍ", false);
        timer.setTextSize(12f);
        timer.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                extraPanel.setVisibility(View.GONE);
                startTimerCapture();
            }
        });
        extraPanel.addView(timer, rowLp());
        Button smartBtn = Ui.button(this, "مسح ذكي (ماسح جوجل)", false);
        smartBtn.setTextSize(12f);
        smartBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                extraPanel.setVisibility(View.GONE);
                SmartScan.launch(ScannerActivity.this, 0, new SmartScan.Fail() {
                    @Override public void onFail(String m) { toast(m); }
                });
            }
        });
        extraPanel.addView(smartBtn, rowLp());
        Button finishBtn = Ui.button(this, "إنهاء الجلسة", false);
        finishBtn.setTextSize(12f);
        finishBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });
        extraPanel.addView(finishBtn, rowLp());
        FrameLayout.LayoutParams panelLp = new FrameLayout.LayoutParams(
                Ui.dp(this, 210), ViewGroup.LayoutParams.WRAP_CONTENT);
        panelLp.gravity = Gravity.TOP | Gravity.END;
        panelLp.topMargin = Ui.dp(this, 58);
        panelLp.rightMargin = Ui.dp(this, 8);
        root.addView(extraPanel, panelLp);
        menu.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                extraPanel.setVisibility(extraPanel.getVisibility() == View.VISIBLE
                        ? View.GONE : View.VISIBLE);
            }
        });

        // شريط المعايرة (بيظهر في وضع المعايرة بس)
        calibBar = Ui.row(this);
        calibBar.setBackgroundColor(0xF20A1120);
        calibBar.setPadding(Ui.dp(this, 10), Ui.dp(this, 8), Ui.dp(this, 10), Ui.dp(this, 8));
        Button saveCal = Ui.button(this, "حفظ", true);
        saveCal.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Store.saveCalibration(ScannerActivity.this, overlay.cal);
                setCalibrationMode(false);
                toast("اتحفظت معايرة منطقة الورقة ✓");
            }
        });
        calibBar.addView(saveCal, Ui.weight(1));
        Button resetCal = Ui.button(this, "إعادة ضبط", false);
        resetCal.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                overlay.cal = new float[]{0.08f, 0.05f, 0.92f, 0.95f};
                overlay.invalidate();
            }
        });
        Ui.margins(resetCal, this, 6, 0, 6, 0);
        calibBar.addView(resetCal, Ui.weight(1));
        Button cancelCal = Ui.button(this, "إلغاء", false);
        cancelCal.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                overlay.cal = Store.calibration(ScannerActivity.this);
                overlay.invalidate();
                setCalibrationMode(false);
            }
        });
        calibBar.addView(cancelCal, Ui.weight(1));
        calibBar.setVisibility(View.GONE);
        FrameLayout.LayoutParams calLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        calLp.gravity = Gravity.BOTTOM;
        calLp.bottomMargin = Ui.dp(this, 112);
        root.addView(calibBar, calLp);

        // ---- الشريط السفلي: مصغّرة وعدّاد + فلتر + شاتر كبير + خلصت + إيقاف ----
        LinearLayout bottom = Ui.row(this);
        bottom.setBackgroundColor(Ui.CAMERA_BG);
        bottom.setGravity(Gravity.CENTER_VERTICAL);
        bottom.setPadding(Ui.dp(this, 12), 0, Ui.dp(this, 12), 0);

        FrameLayout thumbWrap = new FrameLayout(this);
        thumbView = new ImageView(this);
        thumbView.setScaleType(ImageView.ScaleType.CENTER_CROP);
        thumbView.setBackground(Ui.cardBg(this));
        thumbWrap.addView(thumbView, new FrameLayout.LayoutParams(
                Ui.dp(this, 42), Ui.dp(this, 54)));
        badgeView = Ui.text(this, "0", 10, Ui.ON_ACCENT, true);
        badgeView.setGravity(Gravity.CENTER);
        badgeView.setBackground(Ui.bg(Ui.AMBER_ACCENT, 20, this));
        FrameLayout.LayoutParams badgeLp = new FrameLayout.LayoutParams(
                Ui.dp(this, 22), Ui.dp(this, 22));
        badgeLp.gravity = Gravity.BOTTOM | Gravity.END;
        thumbWrap.addView(badgeView, badgeLp);
        thumbWrap.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });
        bottom.addView(thumbWrap, new LinearLayout.LayoutParams(
                Ui.dp(this, 38), Ui.dp(this, 50)));

        View leftSpacer = new View(this);
        bottom.addView(leftSpacer, Ui.weight(1));

        // فلتر الصفحة: «فاتح» (افتراضي) أو «أصلي» — بضغطة، والاختيار محفوظ
        filterChip = Ui.text(this, "", 11, 0xFFFFFFFF, true);
        filterChip.setGravity(Gravity.CENTER);
        filterChip.setBackground(Ui.bg(0x33FFFFFF, 14, this));
        filterChip.setPadding(Ui.dp(this, 9), Ui.dp(this, 6), Ui.dp(this, 9), Ui.dp(this, 6));
        filterChip.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { toggleFilterMode(); }
        });
        Ui.margins(filterChip, this, 0, 0, 8, 0);
        bottom.addView(filterChip);
        renderFilterChip();

        // إزالة الكرمشة: خيار منفصل مقفول افتراضيًا — مفيش أي تغيير في الوضع الافتراضي غير لما يتشغّل
        creaseChip = Ui.text(this, "", 11, 0xFFFFFFFF, true);
        creaseChip.setGravity(Gravity.CENTER);
        creaseChip.setBackground(Ui.bg(0x33FFFFFF, 14, this));
        creaseChip.setPadding(Ui.dp(this, 9), Ui.dp(this, 6), Ui.dp(this, 9), Ui.dp(this, 6));
        creaseChip.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { toggleCreaseFix(); }
        });
        Ui.margins(creaseChip, this, 0, 0, 8, 0);
        bottom.addView(creaseChip);
        renderCreaseChip();

        FrameLayout shutterWrap = new FrameLayout(this);
        FrameLayout.LayoutParams ringLp = new FrameLayout.LayoutParams(
                Ui.dp(this, 72), Ui.dp(this, 72));
        View ring = new View(this);
        GradientDrawable ringBg = Ui.bg(0x00000000, 48, this);
        ringBg.setStroke(Ui.dp(this, 4), 0x40FFFFFF);
        ring.setBackground(ringBg);
        shutterWrap.addView(ring, ringLp);
        final TextView shutter = new TextView(this);
        GradientDrawable dot = Ui.bg(Ui.AMBER_ACCENT, 48, this);
        shutter.setBackground(dot);
        FrameLayout.LayoutParams dotLp = new FrameLayout.LayoutParams(
                Ui.dp(this, 54), Ui.dp(this, 54));
        dotLp.gravity = Gravity.CENTER;
        shutterWrap.addView(shutter, dotLp);
        shutterView = shutter;
        shutter.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { capturePage(); }
        });
        bottom.addView(shutterWrap, new LinearLayout.LayoutParams(
                Ui.dp(this, 72), Ui.dp(this, 72)));

        View rightSpacer = new View(this);
        bottom.addView(rightSpacer, Ui.weight(1));

        TextView done = Ui.text(this, "خلصت", 13, Ui.ON_ACCENT, true);
        done.setGravity(Gravity.CENTER);
        done.setBackground(Ui.bg(Ui.AMBER_ACCENT, 16, this));
        done.setPadding(Ui.dp(this, 11), Ui.dp(this, 9), Ui.dp(this, 11), Ui.dp(this, 9));
        done.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });
        bottom.addView(done, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(this, 38)));

        Button pause = new Button(this);
        pause.setText("⏸");
        pause.setTextSize(15);
        pause.setTextColor(0xFFFFFFFF);
        pause.setBackground(Ui.bg(0x33FFFFFF, 16, this));
        pause.setPadding(0, 0, 0, 0);
        pause.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { toggleCapture(); }
        });
        Ui.margins(pause, this, 6, 0, 0, 0);
        bottom.addView(pause, new LinearLayout.LayoutParams(Ui.dp(this, 36), Ui.dp(this, 38)));
        pauseButton = pause;

        FrameLayout.LayoutParams botLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 104));
        botLp.gravity = Gravity.BOTTOM;
        root.addView(bottom, botLp);

        // ---- زرار التصوير اليدوي: ثابت فوق الشريط، شغال في أي وقت (حتى لو التلقائي بيرفض) ----
        LinearLayout manual = Ui.row(this);
        manual.setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable mBg = Ui.bg(Ui.AMBER_ACCENT, 26, this);
        mBg.setStroke(Ui.dp(this, 2), 0x66FFFFFF);
        manual.setBackground(mBg);
        manual.setPadding(Ui.dp(this, 12), Ui.dp(this, 9), Ui.dp(this, 14), Ui.dp(this, 9));
        manual.setElevation(Ui.dp(this, 8));
        ImageView mIcon = new ImageView(this);
        mIcon.setImageDrawable(Icons.of(Icons.CAMERA, Ui.ON_ACCENT));
        mIcon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        mIcon.setLayoutParams(Ui.lp(Ui.dp(this, 20), Ui.dp(this, 20)));
        manual.addView(mIcon);
        TextView mTxt = Ui.text(this, "تصوير", 13, Ui.ON_ACCENT, true);
        Ui.margins(mTxt, this, 6, 0, 0, 0);
        manual.addView(mTxt);
        manual.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Diag.log("capture", "manual: زرار التصوير اليدوي — state="
                        + (captureFsm.state() == CaptureFsm.WAIT_CHANGE ? "WAIT_CHANGE" : "WAIT_STABLE")
                        + " rejects=" + captureFsm.hashRejects()
                        + " paused=" + capturePaused);
                // نفس مسار الالتقاط بالظبط (قص/فلاتر/قراءة رقم)
                capturePage();
            }
        });
        FrameLayout.LayoutParams mLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mLp.gravity = Gravity.BOTTOM | Gravity.END;
        mLp.setMargins(0, 0, Ui.dp(this, 16), Ui.dp(this, 112));
        root.addView(manual, mLp);
        manualCaptureBtn = manual;

        // ---- شريط الفلاتر: صور حقيقية من الكادر الحالي، والمختار بيتطبق على اللقطات الجاية ----
        filterStrip = Ui.row(this);
        filterStrip.setVisibility(View.GONE);
        filterStrip.setPadding(Ui.dp(this, 8), Ui.dp(this, 6), Ui.dp(this, 8), Ui.dp(this, 6));
        filterStrip.setBackgroundColor(0xCC101614);
        stripScrollView = new HorizontalScrollView(this);
        stripScrollView.setVisibility(View.GONE);
        stripScrollView.setHorizontalScrollBarEnabled(false);
        stripScrollView.addView(filterStrip);
        FrameLayout.LayoutParams stripLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 110));
        stripLp.gravity = Gravity.BOTTOM;
        stripLp.bottomMargin = Ui.dp(this, 104);
        root.addView(stripScrollView, stripLp);

        // صفوف باراميترات الفلتر: القوة والتشبع (− / النسبة / +) — تظهر لـ Magic Pro و«نص/تفتيح»
        magicRow = Ui.column(this);
        magicRow.setBackgroundColor(0xCC101614);
        magicRow.setPadding(Ui.dp(this, 10), Ui.dp(this, 4), Ui.dp(this, 10), Ui.dp(this, 4));
        magicRow.setVisibility(View.GONE);
        magicLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        magicLp.gravity = Gravity.BOTTOM;
        magicLp.bottomMargin = Ui.dp(this, 252);
        root.addView(magicRow, magicLp);

        // سهم فتح/قفل شريط الفلاتر (الحالة بتتحفظ)
        stripToggle = Ui.text(this, "⌄", 16, 0xFFFFFFFF, true);
        stripToggle.setVisibility(View.GONE);
        stripToggle.setGravity(Gravity.CENTER);
        stripToggle.setBackground(Ui.bg(0xCC101614, 12, this));
        stripToggle.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean next = !Store.filtersOpen(ScannerActivity.this);
                Store.setFiltersOpen(ScannerActivity.this, next);
                applyStripState(next, true);
            }
        });
        FrameLayout.LayoutParams toggleLp = new FrameLayout.LayoutParams(
                Ui.dp(this, 44), Ui.dp(this, 30));
        toggleLp.gravity = Gravity.BOTTOM | Gravity.END;
        toggleLp.bottomMargin = Ui.dp(this, 216);
        toggleLp.rightMargin = Ui.dp(this, 8);
        root.addView(stripToggle, toggleLp);
        applyStripState(false, false);

        setContentView(root);
        Crash.install(this);
        updateAutoButton();
        // أول ما المعاينة تظهر، ابني شرائح الفلاتر من الكادر الحقيقي
        root.postDelayed(new Runnable() {
            @Override public void run() { refreshFilterStripFromPreview(); }
        }, 1400);
        previewBox.post(new Runnable() {
            @Override public void run() { fitPreview(); }
        });
        previewBox.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override public void onLayoutChange(View v, int l, int t, int r, int b,
                                                 int ol, int ot, int or_, int ob) {
                fitPreview();
            }
        });
        overlay.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override public void onLayoutChange(View v, int l, int t, int r, int b,
                                                 int ol, int ot, int or_, int ob) {
                fitPreview();
            }
        });

        if (statusText != null) {
            statusText.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    setStatus("بحاول أشغّل الكاميرا تاني…");
                    openCamera();
                }
            });
        }
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    private final Runnable hideStatus = new Runnable() {
        @Override public void run() {
            if (statusText != null) statusText.setVisibility(View.GONE);
        }
    };

    private void setStatus(final String s) {
        setStatus(s, false);
    }

    /** keep=true معناها رسالة مهمة/فشل: تفضل على الشاشة لحد الالتقاط اللي بعده. */
    private void setStatus(final String s, final boolean keep) {
        uiHandler.post(new Runnable() {
            @Override public void run() {
                if (statusText == null) return;
                statusText.setText(s);
                statusText.setVisibility(View.VISIBLE);
                uiHandler.removeCallbacks(hideStatus);
                if (keep) statusText.setBackgroundColor(0xCC7A1E1E);
                else {
                    statusText.setBackgroundColor(0x99000000);
                    uiHandler.postDelayed(hideStatus, 3500);
                }
            }
        });
    }

    /** فتح/قفل شريط الفلاتر بأنيميشن بسيط — صفوف القوة/التشبع بتفضل ظاهرة. */
    private void applyStripState(boolean open, boolean animate) {
        if (stripToggle != null) stripToggle.setText(open ? "⌄" : "⌃");
        if (stripScrollView != null) {
            if (open) {
                stripScrollView.setVisibility(View.VISIBLE);
                stripScrollView.animate().alpha(1f).translationY(0f)
                        .setDuration(animate ? 150 : 0).start();
            } else {
                stripScrollView.animate().alpha(0f).translationY(Ui.dp(this, 24))
                        .setDuration(animate ? 150 : 0)
                        .withEndAction(new Runnable() {
                            @Override public void run() {
                                if (stripScrollView != null && !Store.filtersOpen(ScannerActivity.this)) {
                                    stripScrollView.setVisibility(View.GONE);
                                }
                            }
                        }).start();
                if (!animate) stripScrollView.setVisibility(View.GONE);
            }
        }
        if (magicLp != null) {
            magicLp.bottomMargin = Ui.dp(this, 252);
            if (magicRow != null) magicRow.setLayoutParams(magicLp);
        }
        if (magicRow != null) {
            if (!open) magicRow.setVisibility(View.GONE);
            else paintMagicStrength(null);
        }
    }

    private void updateAutoButton() {
        if (pauseButton != null) {
            pauseButton.setText(capturePaused ? "▶" : "⏸");
            pauseButton.setTextColor(capturePaused ? 0xFFB9C6D8 : 0xFFFFFFFF);
        }
    }

    private interface StepOp { Bitmap run(Bitmap b); }

    /** أي خطوة تفشل، بنكمل بالصورة اللي قبلها بدل ما الصفحة تضيع. */
    /** عدد الصفحات المعالَجة (لتسجيل الذاكرة بالتفصيل في أول صفحة). */
    private int pagesProcessed;

    private Bitmap step(String name, Bitmap input, StepOp op) {
        stageNow = name;
        long t0 = System.currentTimeMillis();
        boolean trace = pagesProcessed <= 1;
        try {
            Bitmap out = op.run(input);
            if (out != null && out != input) {
                try { input.recycle(); } catch (Throwable ignored) { }
            }
            long ms = System.currentTimeMillis() - t0;
            Diag.stage(name, ms);
            if (trace) Diag.heap(name);
            if (ms > 1500) Diag.log("slow", name + " عدّت 1.5 ثانية (" + ms + "ms)");
            return out != null ? out : input;
        } catch (Throwable t) {
            android.util.Log.e("Scanak", "step " + name + " FAILED بعد "
                    + (System.currentTimeMillis() - t0) + "ms", t);
            Diag.error("step " + name, t);
            Crash.log(this, name, t);
            return input;
        }
    }

    private LinearLayout.LayoutParams rowLp() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = Ui.dp(this, 6);
        return lp;
    }

    private void setCalibrationMode(boolean on) {
        overlay.calibrationMode = on;
        calibBar.setVisibility(on ? View.VISIBLE : View.GONE);
        overlay.stability = 0;
        overlay.centerText = null;
        overlay.invalidate();
        if (on) {
            autoState = AutoState.OFF;
            setStatus("معايرة: اسحب الزوايا الحمراء على حواف الورقة A4");
        } else {
            autoState = capturePaused ? AutoState.OFF : AutoState.FAST_LOOK;
            setStatus("التقاط تلقائي — وجّه الكاميرا على الورقة");
        }
    }

    /**
     * إلغاء صريح لكل شغل لسه مكمّلش: طابور المعالجة بيتفضّى، وأي صفحة بتتحفظ دلوقتي
     * مش بتتضاف للمستند، والمستند الفاضي (اللي اتعمل استعدادًا للقطة الجاية) بيتمسح.
     */
    private void cancelPendingPages() {
        int dropped = 0;
        int saved = 0;
        try {
            synchronized (saveLock) {
                closing = true;
                dropped = pendingPages.getAndSet(0);
                try {
                    processQueue.shutdownNow();
                } catch (Throwable ignored) {}
                String id = docId;
                Store.Doc d = id == null ? null : Store.load(this, id);
                if (d != null) saved = d.pages.size();
                boolean anyPageOnDisk = d != null && docHasPageFiles(id);
                if (d != null && d.pages.isEmpty() && !anyPageOnDisk
                        && !FolderKit.srcPdf(this, d).exists()) {
                    Store.deleteDoc(this, id);
                    Diag.log("finish", "finish: deleted empty doc " + id);
                } else if (d != null && d.pages.isEmpty() && anyPageOnDisk) {
                    Diag.log("finish", "finish: kept doc " + id + " — فيه صفحات على القرص");
                }
            }
        } catch (Throwable t) {
            Diag.log("finish", "cancel fail " + t);
        }
        Diag.log("finish", "finish: dropped pending=" + dropped + " savedPages=" + saved);
    }

    /** سقف أمان طويل بس — الأصل إننا نستنى الطابور يفضى بالكامل وإحنا بنعرض «بيسجل N من M». */
    private static final long FINISH_WAIT_MS = 300000;
    private boolean closingWait;
    private boolean forceClosing;
    private int closingTotal;
    private int closingSaved;

    @Override
    public void finish() {
        if (forceClosing) return;
        int pending = pendingPages.get();
        if (closingWait) {
            // الضغطة التانية أثناء الانتظار = إغلاق فوري (مش تجاهل)
            forceClosing = true;
            Diag.log("finish", "finish: forced by second press pending=" + pending);
            closeNow();
            return;
        }
        if (pending > 0 || capturing) {
            // الكاميرا تتقفل فورًا، وبعدها نستنى الطابور يفضى بالكامل مع مؤشر «بيسجل N من M»
            closingWait = true;
            closingTotal = Math.max(1, pending);
            closingSaved = 0;
            capturePaused = true;
            captureAllowed = false;
            try { stopCaptureNow(); } catch (Throwable ignored) {}
            setStatus("بيسجل " + pending + " لقطة — دوس «خلصت» تاني للخروج فورًا");
            showSavingBadge(0);
            Diag.log("finish", "finish: saving pending=" + pending + " capturing=" + capturing);
            awaitPendingThenClose(System.currentTimeMillis());
            return;
        }
        closeNow();
    }

    private void awaitPendingThenClose(final long t0) {
        uiHandler.postDelayed(new Runnable() {
            @Override public void run() {
                int left = pendingPages.get();
                long el = System.currentTimeMillis() - t0;
                closingSaved = Math.max(closingSaved, Math.max(0, closingTotal - left));
                showSavingBadge(closingSaved);
                if ((left > 0 || capturing) && el < FINISH_WAIT_MS) {
                    setStatus((left > 0 ? "بيسجل " + left + " لقطة كمان" : "بيسجل اللقطة الأخيرة")
                            + " — دوس «خلصت» تاني للخروج فورًا");
                    awaitPendingThenClose(t0);
                    return;
                }
                Diag.log("finish", "finish: saving done left=" + left + " ms=" + el
                        + " saved=" + closingSaved + "/" + closingTotal
                        + (el >= FINISH_WAIT_MS ? " (safety cap)" : ""));
                closingWait = false;
                closeNow();
            }
        }, 300);
    }

    /** شارة صغيرة فوق الكاميرا: «بيسجل N من M». */
    private void showSavingBadge(int saved) {
        try {
            if (procText == null) return;
            procText.setText("بيسجل " + saved + " من " + closingTotal);
            procText.setVisibility(View.VISIBLE);
        } catch (Throwable ignored) {}
    }

    private void closeNow() {
        closingWait = false;
        try {
            cancelPendingPages();
        } catch (Throwable ignored) {}
        if (pdfResult && !pdfDelivered) {
            pdfDelivered = true;
            try {
                String id = docId;
                if (id != null) {
                    Store.Doc d = Store.load(this, id);
                    if (d != null && !d.pages.isEmpty()) {
                        java.io.File pdf = Exporter.buildPdf(this, d);
                        if (pdf != null && pdf.exists()) {
                            // ننسخه لمجلد المشاركة عشان الـcontent provider يقراه
                            java.io.File shared = new java.io.File(new java.io.File(getCacheDir(), "shared"), pdf.getName());
                            if (!shared.getParentFile().exists()) shared.getParentFile().mkdirs();
                            copy(pdf, shared);
                            Intent data = new Intent();
                            data.setData(Exporter.sharedUri(shared));
                            setResult(RESULT_OK, data);
                            Diag.log("smc", "scan pdf ready " + shared.getName() + " " + shared.length());
                        }
                    }
                }
            } catch (Throwable t) {
                Diag.log("smc", "scan pdf fail " + t);
            }
        }
        try {
            super.finish();
        } catch (Throwable ignored) {}
    }

    private static void copy(java.io.File from, java.io.File to) throws java.io.IOException {
        java.io.InputStream in = new java.io.FileInputStream(from);
        java.io.OutputStream out = new java.io.FileOutputStream(to);
        byte[] buf = new byte[16384];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        in.close();
        out.close();
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != SmartScan.REQ) return;
        if (res != RESULT_OK || data == null) {
            toast("اتلغى المسح الذكي — الكاميرا شغالة زي ما هي");
            return;
        }
        final com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult r = SmartScan.parse(data);
        if (r == null || r.getPages() == null || r.getPages().isEmpty()) {
            toast("ماسح جوجل رجّع بدون صفحات");
            return;
        }
        toast("جارٍ استيراد " + r.getPages().size() + " صفحة من ماسح جوجل…");
        final String folder = Store.defaultFolder(this);
        SmartImport.run(this, r, Store.nextSerialName(this, folder), folder, new SmartImport.Callback() {
            @Override public void done(String docId, int pages) {
                if (pages > 0) {
                    toast("اتضافت " + pages + " صفحة ✓");
                    finish();
                } else {
                    toast("مفيش صفحات اتضافت — جرّب تاني");
                }
            }
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        // الثيم اتغيّر واحنا في الخلفية؟ نعيد بناء الشاشة عشان الألوان تبقى صح
        if (themeSeen != 0 && themeSeen != Ui.themeStamp) { themeSeen = Ui.themeStamp; recreate(); return; }
        try {
            resumeImpl();
        } catch (Throwable t) {
            Crash.log(this, "scannerOnResume", t);
            showFatal(t);
        }
    }

    private void resumeImpl() {
        applyCaptureSpeed();
        captureAllowed = true;
        if (autoMode) {
            autoState = fastMode ? AutoState.FAST_LOOK
                    : AutoState.WAIT_FIRST_STABLE;
        }
        applyKeepScreenOn();
        uiHandler.removeCallbacks(bgUpdater);
        uiHandler.postDelayed(bgUpdater, 700);
        cameraRestarts = 0;
        lastFrameAt = System.currentTimeMillis();
        uiHandler.removeCallbacks(cameraWatchdog);
        uiHandler.postDelayed(cameraWatchdog, 3000);
        Sessions.listener = new Sessions.Listener() {
            @Override public void onSessionsChanged() {
                uiHandler.post(new Runnable() {
                    @Override public void run() { updateCountAndThumb(); }
                });
            }
        };
        if (sessionId != null) Sessions.resumeAll(this);
        cameraThread = new HandlerThread("scanak-camera");
        cameraThread.start();
        cameraHandler = new Handler(cameraThread.getLooper());
        if (textureView.isAvailable()) {
            textureView.post(new Runnable() {
                @Override public void run() { openCamera(); }
            });
            uiHandler.postDelayed(new Runnable() {
                @Override public void run() {
                    if (session == null && cameraDevice == null) openCamera();
                }
            }, 1200);
        } else {
            textureView.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
                @Override public void onSurfaceTextureAvailable(SurfaceTexture s, int w, int h) {
                    openCamera();
                }
                @Override public void onSurfaceTextureSizeChanged(SurfaceTexture s, int w, int h) {
                    configureTransform(w, h);
                }
                @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture s) { return true; }
                @Override public void onSurfaceTextureUpdated(SurfaceTexture s) {}
            });
        }
    }

    /** يبني شرائح الفلاتر من صورة (كادر المعاينة أو آخر صفحة). */
    private Bitmap lastStripSource;

    private void buildFilterStrip(final Bitmap source) {
        if (source == null || filterStrip == null) return;
        if (stripBusy) {
            stripPending = true;
            return;
        }
        if (true) return;   // شريط الفلاتر اتشال — مفيش فلاتر تانية غير التفتيح
        lastStripSource = source;
        stripBusy = true;
        new Thread(new Runnable() {
            @Override public void run() {
                int max = Math.max(source.getWidth(), source.getHeight());
                float sc = 140f / Math.max(1, max);
                final Bitmap small = Bitmap.createScaledBitmap(source,
                        Math.max(24, Math.round(source.getWidth() * sc)),
                        Math.max(24, Math.round(source.getHeight() * sc)), true);
                final Bitmap[] thumbs = new Bitmap[Img.FILTER_NAMES.length];
                for (int i = 0; i < Img.FILTER_NAMES.length; i++) {
                    try {
                        thumbs[i] = Img.applyFilter(small.copy(Bitmap.Config.ARGB_8888, false), i, 0, 0);
                    } catch (Throwable ignored) {
                        thumbs[i] = null;
                    }
                }
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        stripBusy = false;
                        paintFilterStrip(thumbs);
                        paintMagicStrength(thumbs);
                        if (stripPending) {
                            stripPending = false;
                            buildFilterStrip(lastStripSource);
                        }
                    }
                });
            }
        }).start();
    }

    /**
     * باراميترات الفلتر المختار: القوة والتشبع (− / النسبة / +) — لكل فلتر قيمه المستقلة،
     * بتتحفظ في التخزين فورًا وبتأثر على المعاينة وعلى كل الصفحات الجديدة.
     */
    private void paintMagicStrength(final Bitmap[] thumbs) {
        if (magicRow == null) return;
        int cur = Store.filter(this);
        // القرار: الصفوف جوه الشريط المفتوح بس
        if (!Store.filtersOpen(this) || (cur != 3 && cur != 8)) {
            magicRow.setVisibility(View.GONE);
            return;
        }
        magicRow.setVisibility(View.VISIBLE);
        magicRow.removeAllViews();
        boolean pro = cur == 3;
        // معاينة حقيقية للفلتر الحالي — بتتعاد معالجتها مع أي تغيير في القوة/التشبع
        if (paramPreview == null) {
            paramPreview = new ImageView(this);
            paramPreview.setScaleType(ImageView.ScaleType.FIT_CENTER);
            paramPreview.setBackground(Ui.bg(0xFF0A1120, 10, this));
        }
        if (paramPreview.getParent() != null) {
            ((android.view.ViewGroup) paramPreview.getParent()).removeView(paramPreview);
        }
        LinearLayout.LayoutParams pvLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 92));
        pvLp.bottomMargin = Ui.dp(this, 6);
        magicRow.addView(paramPreview, pvLp);
        magicRow.addView(paramRow("قوة", pro ? Store.proStrength(this) : Store.textStrength(this),
                0.30f, 1.00f, pro, thumbs));
        magicRow.addView(paramRow("تشبع", pro ? Store.proSat(this) : Store.textSat(this),
                0.60f, 1.60f, pro, thumbs));
        refreshParamPreview();
    }

    /** صف باراميتر: − [النسبة] + — بيتحفظ في التخزين وبيأثر على المعاينة فورًا. */
    /** صف باراميتر: [الليبل] [−] [النسبة] [+] — بيتحفظ في التخزين وبيأثر على المعاينة فورًا. */
    private View paramRow(String label, float value, final float min, final float max,
                          final boolean pro, final Bitmap[] thumbs) {
        LinearLayout row = Ui.row(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        row.setPadding(Ui.dp(this, 12), Ui.dp(this, 4), Ui.dp(this, 12), Ui.dp(this, 4));

        TextView name = Ui.text(this, label, 12.5f, 0xFFDCE7F7, true);
        name.setSingleLine(true);
        name.setGravity(Gravity.CENTER);
        row.addView(name, new LinearLayout.LayoutParams(Ui.dp(this, 58), Ui.dp(this, 36)));

        final TextView plus = Ui.text(this, "+", 18, 0xFFFFFFFF, true);
        plus.setGravity(Gravity.CENTER);
        plus.setBackground(Ui.bg(0x33FFFFFF, 12, this));
        LinearLayout.LayoutParams plusLp = new LinearLayout.LayoutParams(Ui.dp(this, 44), Ui.dp(this, 36));
        plusLp.setMarginStart(Ui.dp(this, 8));
        row.addView(plus, plusLp);

        final TextView pct = Ui.text(this, Math.round(value * 100) + "%", 13, 0xFFFFFFFF, true);
        pct.setGravity(Gravity.CENTER);
        row.addView(pct, Ui.weight(1.0f));

        final TextView minus = Ui.text(this, "−", 18, 0xFFFFFFFF, true);
        minus.setGravity(Gravity.CENTER);
        minus.setBackground(Ui.bg(0x33FFFFFF, 12, this));
        LinearLayout.LayoutParams minusLp = new LinearLayout.LayoutParams(Ui.dp(this, 44), Ui.dp(this, 36));
        minusLp.setMarginEnd(Ui.dp(this, 8));
        row.addView(minus, minusLp);

        View.OnClickListener step = new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean up = "+".equals(((TextView) v).getText().toString());
                boolean strength = min < 0.5f;              // 0.30 = القوة، 0.60 = التشبع
                float stepBy = strength ? 0.05f : 0.10f;
                float cur = strength
                        ? (pro ? Store.proStrength(ScannerActivity.this) : Store.textStrength(ScannerActivity.this))
                        : (pro ? Store.proSat(ScannerActivity.this) : Store.textSat(ScannerActivity.this));
                float next = Math.max(min, Math.min(max, cur + (up ? stepBy : -stepBy)));
                if (strength) {
                    if (pro) Store.setProStrength(ScannerActivity.this, next);
                    else Store.setTextStrength(ScannerActivity.this, next);
                } else {
                    if (pro) Store.setProSat(ScannerActivity.this, next);
                    else Store.setTextSat(ScannerActivity.this, next);
                }
                Img.loadPrefs(ScannerActivity.this);
                pct.setText(Math.round(next * 100) + "%");
                // المعاينة بتتعاد معالجتها بالفلتر الحالي بالقيم الجديدة
                refreshParamPreview();
                buildFilterStrip(lastStripSource);
                setStatus((strength ? "قوة " : "تشبع ") + Math.round(next * 100) + "%");
            }
        };
        minus.setOnClickListener(step);
        plus.setOnClickListener(step);
        return row;
    }

    /** يعيد معالجة الفلتر المختار على الكادر الحالي ويعرضه في لوحة المعاينة. */
    private void refreshParamPreview() {
        final Bitmap src = lastStripSource;
        if (src == null || paramPreview == null) return;
        final int cur = Store.filter(this);
        final int seq = ++previewSeq;
        new Thread(new Runnable() {
            @Override public void run() {
                Bitmap out = null;
                try {
                    float sc = 360f / Math.max(1, Math.max(src.getWidth(), src.getHeight()));
                    Bitmap small = Bitmap.createScaledBitmap(src,
                            Math.max(24, Math.round(src.getWidth() * sc)),
                            Math.max(24, Math.round(src.getHeight() * sc)), true);
                    out = Img.applyFilter(small, cur, 0, 0);
                } catch (Throwable ignored) {
                }
                final Bitmap done = out;
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (seq != previewSeq || paramPreview == null || done == null) return;
                        paramPreview.setImageBitmap(done);
                        paramPreview.invalidate();
                    }
                });
            }
        }).start();
    }

    private void paintFilterStrip(Bitmap[] thumbs) {
        if (filterStrip == null) return;
        filterStrip.removeAllViews();
        int current = Store.filter(this);
        for (int i = 0; i < Img.FILTER_NAMES.length; i++) {
            final int idx = i;
            LinearLayout chip = Ui.column(this);
            chip.setGravity(Gravity.CENTER_HORIZONTAL);
            chip.setPadding(Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4));
            boolean on = i == current;
            GradientDrawable cb = Ui.bg(on ? 0x33FFFFFF : 0, 12, this);
            if (on) cb.setStroke(Ui.dp(this, 1.5f), Ui.AMBER_ACCENT);
            chip.setBackground(cb);

            ImageView iv = new ImageView(this);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            if (thumbs != null && i < thumbs.length && thumbs[i] != null) {
                iv.setImageBitmap(thumbs[i]);
            } else {
                iv.setBackgroundColor(0xFF1C2A26);
            }
            chip.addView(iv, new LinearLayout.LayoutParams(Ui.dp(this, 68), Ui.dp(this, 68)));

            TextView lbl = Ui.text(this, Img.FILTER_NAMES[i], 10, on ? Ui.AMBER_ACCENT : 0xFFB9C6C2, on);
            lbl.setSingleLine(true);
            lbl.setGravity(Gravity.CENTER);
            Ui.margins(lbl, this, 0, 4, 0, 0);
            chip.addView(lbl);

            chip.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    Store.prefs(ScannerActivity.this).edit().putInt("filter", idx).apply();
                    paintFilterStrip(thumbs);
                    paintMagicStrength(thumbs);
                    refreshParamPreview();
                    setStatus("الفلتر: " + Img.FILTER_NAMES[idx]);
                }
            });
            Ui.margins(chip, this, 0, 0, 8, 0);
            filterStrip.addView(chip);
        }
    }

    /** يحدّث الشريط من كادر المعاينة الحالي (مرة عند الفتح وبعد كل لقطة). */
    private void refreshFilterStripFromPreview() {
        try {
            if (textureView != null && textureView.isAvailable()) {
                Bitmap b = textureView.getBitmap(360, 480);
                if (b != null) {
                    buildFilterStrip(b);
                    return;
                }
            }
        } catch (Throwable ignored) {
        }
    }

    /** إيقاف كل التقاط: بنقفل البوابة ونرجّع الآلة IDLE ونلغي أي لقطة معلّقة. */
    private void stopCaptureNow() {
        captureAllowed = false;
        capturing = false;
        autoState = AutoState.OFF;
        fastGoodFrames = 0;
        fastLostFrames = 0;
        fastMotionSeen = false;
        uiHandler.removeCallbacksAndMessages(null);
        uiHandler.post(new Runnable() {
            @Override public void run() {
                if (overlay != null) {
                    overlay.centerText = null;
                    overlay.stability = 0;
                    overlay.invalidate();
                }
            }
        });
    }

    @Override
    protected void onStop() {
        stopCaptureNow();
        super.onStop();
    }

    @Override
    public void onBackPressed() {
        stopCaptureNow();
        try {
            int n = pagesProcessed;
            Diag.log("nav", "back in scanner pages=" + n);
            if (n > 0) {
                Ui.dialog(this)
                        .setTitle("تخرج من التصوير؟")
                        .setMessage("فيه " + n + " صورة في الجلسة. لو خرجت هتفضل محفوظة في الفولدر.")
                        .setPositiveButton("أخرج", new android.content.DialogInterface.OnClickListener() {
                            @Override public void onClick(android.content.DialogInterface d, int w) { finish(); }
                        })
                        .setNegativeButton("كمّل تصوير", null)
                        .show();
                return;
            }
        } catch (Throwable ignored) {}
        super.onBackPressed();
    }

    @Override
    protected void onPause() {
        stopCaptureNow();
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        uiHandler.removeCallbacks(cameraWatchdog);
        uiHandler.removeCallbacks(bgUpdater);
        Sessions.listener = null;
        closeCamera();
        if (cameraThread != null) {
            cameraThread.quitSafely();
            try { cameraThread.join(500); } catch (InterruptedException ignored) {}
            cameraThread = null;
        }
        super.onPause();
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        super.onRequestPermissionsResult(code, perms, results);
        if (code == 41 && results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) {
            openCamera();
        } else if (code == 41) {
            setStatus("صلاحية الكاميرا مرفوضة — تقدر تستورد من المعرض من شاشة المستند");
            toast("من غير كاميرا مش هنقدر نمسح، لكن الاستيراد من المعرض متاح");
        }
    }

    private void openCamera() {
        long t0 = System.currentTimeMillis();
        try {
            openCameraImpl();
            Diag.stage("camera_open", System.currentTimeMillis() - t0);
        } catch (Throwable t) {
            Diag.error("openCamera", t);
            Crash.log(this, "openCamera", t);
            showFatal(t);
        }
    }

    private void openCameraImpl() {
        ensureTone();
        long camT0 = System.currentTimeMillis();
        cameraOpenedAt = camT0;
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.CAMERA}, 41);
            setStatus("محتاجين صلاحية الكاميرا للمسح من الحامل");
            return;
        }
        CameraManager cm = (CameraManager) getSystemService(Context.CAMERA_SERVICE);
        try {
            String cameraId = null;
            for (String id : cm.getCameraIdList()) {
                CameraCharacteristics ch = cm.getCameraCharacteristics(id);
                Integer facing = ch.get(CameraCharacteristics.LENS_FACING);
                if (facing != null && facing == CameraCharacteristics.LENS_FACING_BACK) {
                    cameraId = id;
                    break;
                }
                if (cameraId == null) cameraId = id;
            }
            if (cameraId == null) {
                setStatus("لا توجد كاميرا متاحة");
                return;
            }
            CameraCharacteristics ch = cm.getCameraCharacteristics(cameraId);
            Integer so = ch.get(CameraCharacteristics.SENSOR_ORIENTATION);
            sensorOrientation = so == null ? 90 : so;
            activeArray = ch.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE);
            Boolean flash = ch.get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
            flashAvailable = flash != null && flash;
            StreamConfigurationMap map = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            previewSize = choosePreviewSize(map.getOutputSizes(SurfaceTexture.class));
            fitPreview();
            Size jpegSize = chooseJpegSize(map.getOutputSizes(ImageFormat.JPEG));
            Size yuvSize = chooseYuvSize(map.getOutputSizes(ImageFormat.YUV_420_888));

            jpegReader = ImageReader.newInstance(jpegSize.getWidth(), jpegSize.getHeight(),
                    ImageFormat.JPEG, 2);
            jpegReader.setOnImageAvailableListener(new ImageReader.OnImageAvailableListener() {
                @Override public void onImageAvailable(ImageReader reader) { onJpegAvailable(reader); }
            }, cameraHandler);
            yuvReader = ImageReader.newInstance(yuvSize.getWidth(), yuvSize.getHeight(),
                    ImageFormat.YUV_420_888, 2);
            yuvReader.setOnImageAvailableListener(new ImageReader.OnImageAvailableListener() {
                @Override public void onImageAvailable(ImageReader reader) { onYuvFrame(reader); }
            }, cameraHandler);

            cm.openCamera(cameraId, new CameraDevice.StateCallback() {
                @Override public void onOpened(CameraDevice camera) {
                    cameraDevice = camera;
                    createSession();
                }
                @Override public void onDisconnected(CameraDevice camera) {
                    camera.close();
                    cameraDevice = null;
                }
                @Override public void onError(CameraDevice camera, int error) {
                    camera.close();
                    cameraDevice = null;
                    setStatus("خطأ في الكاميرا (" + error + ")");
                }
            }, cameraHandler);
        } catch (Throwable e) {
            android.util.Log.e("Scanak", "openCamera failed", e);
            setStatus("تعذر فتح الكاميرا: " + e.getClass().getSimpleName()
                    + (e.getMessage() == null ? "" : " — " + e.getMessage()));
        }
    }

    private Size choosePreviewSize(Size[] sizes) {
        Size best = sizes[0];
        for (Size s : sizes) {
            if (s.getWidth() <= 1920 && s.getHeight() <= 1920
                    && (long) s.getWidth() * s.getHeight() > (long) best.getWidth() * best.getHeight()
                    && (long) best.getWidth() * best.getHeight() <= 1920L * 1440) {
                best = s;
            }
        }
        // تفضيل مقاس قريب من 4:3 ليناسب ورقة A4
        for (Size s : sizes) {
            float ratio = (float) Math.max(s.getWidth(), s.getHeight())
                    / Math.min(s.getWidth(), s.getHeight());
            if (s.getWidth() >= 1280 && s.getWidth() <= 1920 && ratio > 1.25f && ratio < 1.45f) {
                return s;
            }
        }
        return best;
    }

    /**
     * أعلى دقة تصوير مع تفضيل 4:3 (الأنسب لورقة A4).
     * الأولوية: أكبر مقاس نسبة أبعاده 1.30-1.36، وإلا أكبر مقاس متاح
     * (بسقف 50 ميجابكسل لتفادي مقاسات شاذة).
     */
    private Size chooseJpegSize(Size[] sizes) {
        Size best = sizes[0];
        long bestArea = 0;
        Size bestFourThree = null;
        long best43Area = 0;
        for (Size s : sizes) {
            long area = (long) s.getWidth() * s.getHeight();
            if (area > 50_000_000L) continue;
            float ratio = (float) Math.max(s.getWidth(), s.getHeight())
                    / Math.min(s.getWidth(), s.getHeight());
            if (area > bestArea) {
                bestArea = area;
                best = s;
            }
            if (ratio >= 1.30f && ratio <= 1.36f && area > best43Area) {
                best43Area = area;
                bestFourThree = s;
            }
        }
        return bestFourThree != null ? bestFourThree : best;
    }

    private Size chooseYuvSize(Size[] sizes) {
        // مقاس قريب من نسبة المعاينة حتى تطابق كسور الرباعي المكتشف العرض،
        // وعرض ~480-720 لكشف سريع دقيق
        float targetRatio = previewSize == null ? 1.333f
                : (float) previewSize.getWidth() / previewSize.getHeight();
        Size best = sizes[sizes.length - 1];
        double bestScore = Double.MAX_VALUE;
        for (Size s : sizes) {
            if (s.getWidth() < 320 || s.getWidth() > 960) continue;
            double ratioDiff = Math.abs((double) s.getWidth() / s.getHeight() - targetRatio);
            double sizeDiff = Math.abs(s.getWidth() - 640) / 640.0;
            double score = ratioDiff * 3 + sizeDiff;
            if (score < bestScore) { bestScore = score; best = s; }
        }
        return best;
    }

    private void createSession() {
        try {
            SurfaceTexture st = textureView.getSurfaceTexture();
            if (st == null) {
                setStatus("المعاينة لسه مش جاهزة — اضغط على النص للمحاولة تاني");
                return;
            }
            st.setDefaultBufferSize(previewSize.getWidth(), previewSize.getHeight());
            Surface previewSurface = new Surface(st);
            List<Surface> surfaces = Arrays.asList(previewSurface,
                    jpegReader.getSurface(), yuvReader.getSurface());
            cameraDevice.createCaptureSession(surfaces, new CameraCaptureSession.StateCallback() {
                @Override public void onConfigured(CameraCaptureSession s) {
                    session = s;
                    configureTransform(textureView.getWidth(), textureView.getHeight());
                    updatePreview();
                    if (pendingCapture) { pendingCapture = false; capturePage(); }
                    captureFsm.setStrict(Store.captureSens(ScannerActivity.this) == 1);
                    captureFsm.reset();
                    if (!capturePaused) {
                        autoState = AutoState.FAST_LOOK;
                        setStatus("التقاط تلقائي — وجّه الكاميرا على الورقة");
                    }
                }
                @Override public void onConfigureFailed(CameraCaptureSession s) {
                    setStatus("فشل تجهيز جلسة الكاميرا");
                }
            }, cameraHandler);
        } catch (CameraAccessException e) {
            setStatus("تعذر تجهيز الكاميرا: " + e.getMessage());
        }
    }

    private CaptureRequest.Builder previewBuilder() throws CameraAccessException {
        CaptureRequest.Builder b = cameraDevice.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
        b.addTarget(new Surface(textureView.getSurfaceTexture()));
        b.addTarget(yuvReader.getSurface());
        b.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
        b.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON);
        if (flashAvailable) {
            b.set(CaptureRequest.FLASH_MODE,
                    torchOn ? CaptureRequest.FLASH_MODE_TORCH : CaptureRequest.FLASH_MODE_OFF);
        }
        applyZoom(b);
        return b;
    }

    /** تقريب بصري (crop) — 1× / 1.5× / 2× على منطقة الاستشعار. */
    private void applyZoom(CaptureRequest.Builder b) {
        if (activeArray == null || zoomLevel <= 1.001f) {
            if (activeArray != null) b.set(CaptureRequest.SCALER_CROP_REGION, activeArray);
            return;
        }
        int w = activeArray.width(), h = activeArray.height();
        int cw = Math.round(w / zoomLevel), chh = Math.round(h / zoomLevel);
        int left = activeArray.left + (w - cw) / 2;
        int top = activeArray.top + (h - chh) / 2;
        b.set(CaptureRequest.SCALER_CROP_REGION,
                new android.graphics.Rect(left, top, left + cw, top + chh));
    }

    /** يلف بين مستويات التقريب ويعيد تشغيل المعاينة. */
    private void cycleZoom() {
        if (zoomLevel < 1.4f) zoomLevel = 1.5f;
        else if (zoomLevel < 1.9f) zoomLevel = 2f;
        else zoomLevel = 1f;
        if (zoomButton != null) {
            zoomButton.setText(zoomLevel == 1f ? "1×" : (zoomLevel == 1.5f ? "1.5×" : "2×"));
        }
        updatePreview();
    }

    private void updatePreview() {
        if (cameraDevice == null || session == null) return;
        try {
            session.setRepeatingRequest(previewBuilder().build(), null, cameraHandler);
        } catch (CameraAccessException e) {
            setStatus("تعذر بدء المعاينة");
        }
    }

    /** المعاينة تملأ الشاشة بنسبة الكاميرا (cover) من غير تشويه، والزيادة تتقص. */
    /** الشاشة متطفيش أثناء المسح — فلاج بس، من غير WAKE_LOCK. */
    private void applyKeepScreenOn() {
        if (Store.keepScreenOn(this)) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
    }

    private void fitPreview() {
        if (previewSize == null || previewBox == null || textureView == null) return;
        int vw = previewBox.getWidth(), vh = previewBox.getHeight();
        if (vw == 0 || vh == 0) return;
        // نسبة الإطار زي ما بيتعرض: طولية على شاشة طولية (مستقلة عن ترتيب المقاس اللي الكاميرا بترجعه)
        float longSide = Math.max(previewSize.getWidth(), previewSize.getHeight());
        float shortSide = Math.min(previewSize.getWidth(), previewSize.getHeight());
        float aspect = vh >= vw ? shortSide / longSide : longSide / shortSide;
        // FIT: الإطار كامل يبان (مفيش تزويم) وبأقصى عرض ممكن
        int w = vw, h = Math.round(vw / aspect);
        if (h > vh) { h = vh; w = Math.round(vh * aspect); }
        ViewGroup.LayoutParams cur = frameBox.getLayoutParams();
        if (cur == null || cur.width != w || cur.height != h) {
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(w, h);
            lp.gravity = Gravity.CENTER;
            frameBox.setLayoutParams(lp);
        }
        // الجزء الظاهر من الإطار (بكسور) عشان الطبقة ترسم عليه صح
        float visX = 1f;
        float visY = 1f;
        if (overlay != null) {
            overlay.crop = new float[]{0f, 0f, 1f, 1f};
            overlay.invalidate();
        }
    }

    private void configureTransform(int viewW, int viewH) {
        if (previewSize == null || viewW == 0 || viewH == 0) return;
        fitPreview();
        int rotation = getWindowManager().getDefaultDisplay().getRotation();
        displayDegrees = rotation * 90;
        Matrix matrix = new Matrix();
        RectF viewRect = new RectF(0, 0, viewW, viewH);
        float cx = viewRect.centerX(), cy = viewRect.centerY();
        if (rotation == Surface.ROTATION_90 || rotation == Surface.ROTATION_270) {
            RectF bufferRect = new RectF(0, 0, previewSize.getHeight(), previewSize.getWidth());
            bufferRect.offset(cx - bufferRect.centerX(), cy - bufferRect.centerY());
            matrix.setRectToRect(viewRect, bufferRect, Matrix.ScaleToFit.FILL);
            float scale = Math.max((float) viewH / previewSize.getHeight(),
                    (float) viewW / previewSize.getWidth());
            matrix.postScale(scale, scale, cx, cy);
            matrix.postRotate(90 * (rotation - 2), cx, cy);
        }
        textureView.setTransform(matrix);
    }

    private void closeCamera() {
        if (session != null) { session.close(); session = null; }
        if (cameraDevice != null) { cameraDevice.close(); cameraDevice = null; }
        if (jpegReader != null) { jpegReader.close(); jpegReader = null; }
        if (yuvReader != null) { yuvReader.close(); yuvReader = null; }
    }

    private void toggleTorch() {
        if (!flashAvailable) {
            toast("الكشاف غير متاح في هذه الكاميرا");
            return;
        }
        torchOn = !torchOn;
        Store.prefs(this).edit().putBoolean("torch", torchOn).apply();
        torchButton.setText(torchOn ? "كشاف ✓" : "كشاف");
        torchButton.setTextColor(torchOn ? 0xFF0B1220 : 0xFFDCE7F7);
        torchButton.setBackground(Ui.bg(torchOn ? 0xFFFFD166 : 0x1AFFFFFF, 13, this));
        if (torchOn) toast("الكشاف ثابت شغال — لو عمل انعكاس على الورق اطفيه من نفس الزر");
        updatePreview();
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN
                || keyCode == KeyEvent.KEYCODE_CAMERA) {
            capturePage();
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    private void startTimerCapture() {
        setStatus("مؤقت: التصوير بعد ٣ ثوانٍ…");
        overlay.centerText = "٣";
        overlay.invalidate();
        uiHandler.postDelayed(new Runnable() {
            @Override public void run() { overlay.centerText = "٢"; overlay.invalidate(); }
        }, 1000);
        uiHandler.postDelayed(new Runnable() {
            @Override public void run() { overlay.centerText = "١"; overlay.invalidate(); }
        }, 2000);
        uiHandler.postDelayed(new Runnable() {
            @Override public void run() {
                overlay.centerText = null;
                overlay.invalidate();
                capturePage();
            }
        }, 3000);
    }

    private void capturePage() {
        if (!captureAllowed) return;
        if (cameraDevice == null || session == null) {
            pendingCapture = true;
            setStatus("هصوّر أول ما الكاميرا تجهز…");
            return;
        }
        if (capturing) return;
        // المسح السريع: الكادر الخام زي ما هو — من غير مغناطيس ولا قص
        // مفيش مغناطيس ولا كشف حدود في المعاينة: الكشف بيحصل على الصورة الملتقطة بعدين
        quadAtCapture = null;
        quadConfAtCapture = 0;
        capturing = true;
        setStatus("جارٍ الالتقاط…");
        try {
            CaptureRequest.Builder b = cameraDevice.createCaptureRequest(
                    CameraDevice.TEMPLATE_STILL_CAPTURE);
            b.addTarget(jpegReader.getSurface());
            b.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
            b.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON);
            if (flashAvailable) {
                b.set(CaptureRequest.FLASH_MODE,
                        torchOn ? CaptureRequest.FLASH_MODE_TORCH : CaptureRequest.FLASH_MODE_OFF);
            }
            applyZoom(b);
            b.set(CaptureRequest.JPEG_QUALITY, (byte) 95);
            int rotation = getWindowManager().getDefaultDisplay().getRotation();
            int[] degrees = {0, 90, 180, 270};
            int jpegOrientation = (sensorOrientation - degrees[rotation] + 360) % 360;
            b.set(CaptureRequest.JPEG_ORIENTATION, jpegOrientation);
            final int seq = ++captureSeq;
            uiHandler.postDelayed(new Runnable() {
                @Override public void run() {
                    if (capturing && seq == captureSeq) {
                        capturing = false;
                        setStatus("الكاميرا ماخدتش اللقطة — اضغط تاني");
                    }
                }
            }, 6000);
            session.capture(b.build(), new CameraCaptureSession.CaptureCallback() {
                @Override public void onCaptureStarted(CameraCaptureSession s, CaptureRequest request,
                                                       long timestamp, long frameNumber) {
                    captureFeedback();
                }

                @Override public void onCaptureFailed(CameraCaptureSession s,
                        CaptureRequest request, android.hardware.camera2.CaptureFailure failure) {
                    capturing = false;
                    setStatus("فشل الالتقاط، حاول مرة أخرى");
                }
            }, cameraHandler);
        } catch (CameraAccessException e) {
            capturing = false;
            setStatus("تعذر الالتقاط: " + e.getMessage());
        }
    }

    private void onJpegAvailable(ImageReader reader) {
        Image image = null;
        try {
            image = reader.acquireLatestImage();
            if (image == null) { capturing = false; return; }
            ByteBuffer buffer = image.getPlanes()[0].getBuffer();
            byte[] bytes = new byte[buffer.remaining()];
            buffer.get(bytes);
            // فكّ قفل الالتقاط فورًا عشان نقدر نصوّر الصفحة الجاية أثناء المعالجة
            capturing = false;
            // مفيش أي I/O على خيط الكاميرا: الكتابة على القرص والمعالجة كلها في طابور الخلفية.
            // (قبل كده كانت كتابة الـJPEG 3–5MB على نفس خيط المعاينة → الشاشة تتجمّد في نص المسح.)
            runOnUiThread(new Runnable() {
                @Override public void run() { procBusy++; updateProcUi(); }
            });
            pendingPages.incrementAndGet();
            processQueue.submit(new Runnable() {
                @Override public void run() {
                    long t0 = System.currentTimeMillis();
                    java.io.File tmp = null;
                    try {
                        tmp = new java.io.File(getCacheDir(),
                                "cap_" + System.currentTimeMillis() + ".jpg");
                        long w0 = System.currentTimeMillis();
                        Img.writeBytes(tmp, bytes);
                        Diag.stage("io_write", System.currentTimeMillis() - w0);
                        saveCapturedPage(tmp);
                    } catch (Throwable t) {
                        android.util.Log.e("Scanak", "خطأ غير متوقع في معالجة الصفحة", t);
                        Diag.fail(stageNow, t);
                        Crash.log(ScannerActivity.this, stageNow, t);
                        failPage(-1, userReason(t), t);
                    } finally {
                        long ms = System.currentTimeMillis() - t0;
                        Diag.stage("page_total", ms);
                        android.util.Log.i("Scanak", "page done " + ms + "ms");
                        if (tmp != null && tmp.exists()) tmp.delete();
                        pendingPages.decrementAndGet();
                        runOnUiThread(new Runnable() {
                            @Override public void run() {
                                procBusy = Math.max(0, procBusy - 1);
                                updateProcUi();
                            }
                        });
                    }
                }
            });
        } catch (Throwable e) {
            capturing = false;
            android.util.Log.e("Scanak", "قراءة اللقطة فشلت", e);
            setStatus("تعذر قراءة اللقطة: " + e);
        } finally {
            if (image != null) image.close();
        }
    }

    /** أصل الصفحة الخام على القرص أولًا، بعدين قص/فرد/فلتر — ومفيش صفحة بتضيع بأي حال. */
    /** ميزانية الصفحة الواحدة: بعد كده بنتخطى الخطوات التقيلة (طيات/OCR) ونحفظ بالقص والفلتر. */
    static final long PAGE_BUDGET_MS = 8000;
    /** سقف بكسلات قبل أي خطوة تقيلة: فوق كده بنصغّر بأمان بدل ما نخاطر بالذاكرة. */
    static final long MAX_PIXELS = 10000000L;
    /** كل خطوات الفلتر/التبييض على نسخة ≤1600px (الذاكرة) — القص والفرد على المقاس الكامل مرة واحدة. */
    static final int FILTER_MAX_SIDE = 2200;
    /** المرحلة الحالية — بتظهر في سطر الفشل عشان نعرف بالظبط فين وقف. */
    private volatile String stageNow = "-";
    private long pageDeadline;

    private boolean overBudget() {
        return pageDeadline > 0 && System.currentTimeMillis() > pageDeadline;
    }

    /** رقم القرار المقروء من الصورة الخام قبل الفلتر. */
    private static volatile String rawNumber = "";
    /** وقت قراءة الرقم الخام — الرقم مايتنقلش لصفحة تانية بعد مهلة قصيرة. */
    private static volatile long rawNumberAt = 0;
    /** المستند اللي الرقم الخام اتقرا له — ممنوع يلزق في مستند تاني. */
    private static volatile String rawNumberDoc = "";
    private static final long RAW_NUM_TTL_MS = 4000;

    /** يمسح الرقم الخام المحفوظ (بيتنادى عند حذف أي مستند). */
    static void clearRawNumber() { rawNumber = ""; rawNumberAt = 0; rawNumberDoc = ""; }

    /**
     * يسحب الرقم الخام مرة واحدة — بشرط إنه بتاع نفس المستند ولسه ما انتهاش وقته
     * والمستند لسه موجود. أي رقم معلّق لمستند تاني أو مستند اتحذف بيتشال ومايتاخدش.
     */
    static String takeRawNumberFor(android.content.Context c, String docId) {
        String r = rawNumber;
        String owner = rawNumberDoc;
        long at = rawNumberAt;
        rawNumber = "";
        rawNumberAt = 0;
        rawNumberDoc = "";
        if (r == null || r.isEmpty()) return "";
        if (at > 0 && System.currentTimeMillis() - at > RAW_NUM_TTL_MS) {
            Diag.log("numread", "raw num expired, dropped: " + r);
            return "";
        }
        if (!owner.isEmpty() && docId != null && !docId.isEmpty() && !owner.equals(docId)) {
            Diag.log("numread", "raw num dropped (بتاع مستند تاني) num=" + r + " owner=" + owner + " doc=" + docId);
            return "";
        }
        if (c != null && !owner.isEmpty()) {
            try {
                if (Store.load(c, owner) == null) {
                    Diag.log("numread", "raw num dropped (المستند اتحذف) num=" + r + " owner=" + owner);
                    return "";
                }
            } catch (Throwable ignored) {}
        }
        return r;
    }

    /** للتوافق: سحب بدون ربط بمستند. */
    static String takeRawNumber() { return takeRawNumberFor(null, null); }

    /** فيه أي ملف صفحة على القرص لهذا المستند؟ (حماية: ممنوع يتحذف مستند اتصوّر فيه) */
    private boolean docHasPageFiles(String docId) {
        try {
            java.io.File dir = Store.procFile(this, docId, "x").getParentFile();
            java.io.File[] fs = dir == null ? null : dir.listFiles();
            if (fs == null) return false;
            for (java.io.File f : fs) {
                String n = f.getName().toLowerCase();
                if (n.endsWith(".jpg") || n.endsWith(".png") || n.endsWith(".jpeg")) return true;
            }
        } catch (Throwable ignored) {}
        return false;
    }

    /** عدد الصفحات المحفوظة في المستند الحالي (للتشخيص). */
    private int savedPagesCount() {
        try {
            String id = docId;
            Store.Doc d = id == null ? null : Store.load(this, id);
            return d == null ? 0 : d.pages.size();
        } catch (Throwable t) { return 0; }
    }

    /** الرقم المقروء من الخام — بيستخدمه CaptureRead بدل ما يعيد القراءة من الملف المفلتر. */
    static String rawNumberFor(android.content.Context c) {
        return takeRawNumberFor(c, null);
    }

    private void saveCapturedPage(final java.io.File tmpJpeg) {
        if (closing) {
            Diag.log("finish", "finish: dropped queued page (closing)");
            return;
        }
        noteOut = null;
        pageDeadline = System.currentTimeMillis() + PAGE_BUDGET_MS;
        final float[] quadSnap = quadAtCapture;
        final double quadConfSnap = quadConfAtCapture;
        final boolean sessionMode = sessionId != null && replacePage == null;
        int number = -1;
        String page = null;
        java.io.File origFile;
        java.io.File procFile;
        if (sessionMode) {
            number = Sessions.reserveNumber(this, sessionId);
            if (number < 0) {
                setStatus("تعذر حجز رقم للصفحة — الجلسة غير موجودة");
                return;
            }
            pendingNumbers.add(number);
            final int watch = number;
            uiHandler.postDelayed(new Runnable() {
                @Override public void run() {
                    if (pendingNumbers.contains(watch)) {
                        pendingNumbers.remove(watch);
                        Sessions.markCaptureFailed(ScannerActivity.this, sessionId, watch,
                                "المعالجة وقفت — الصورة الأصلية محفوظة");
                        setStatus("صفحة " + watch + " وقفت في المعالجة — الأصل محفوظ");
                        updateCountAndThumb();
                    }
                }
            }, 60000);
            origFile = Sessions.origFile(this, sessionId, number);
            procFile = Sessions.procFile(this, sessionId, number);
        } else {
            page = replacePage != null ? replacePage : "p" + System.currentTimeMillis();
            origFile = Store.origFile(this, docId, page);
            procFile = Store.procFile(this, docId, page);
        }
        qaDocId = sessionMode ? null : docId;
        qaPage = sessionMode ? null : page;
        qaCropped = true;
        qaResidual = 0;
        // ١) الأصل: بننقل الـJPEG الخام زي ما الكاميرا طلعته (من غير فك ولا إعادة ترميز)
        try {
            if (!tmpJpeg.renameTo(origFile)) {
                Img.copyFile(tmpJpeg, origFile);
            }
        } catch (Throwable t) {
            android.util.Log.e("Scanak", "حفظ الأصل فشل", t);
            failPage(number, "تعذر حفظ الصورة الأصلية: " + t);
            return;
        }
        // ٢) المعالجة: بحد ذاكرة آمن، ولو الذاكرة خلصت بنعيد بمقاس أصغر بدل ما نسيب الصفحة
        final int cq = Store.captureQuality(this);
        byte[] jpegBytes;
        try {
            jpegBytes = Img.readBytes(origFile);
        } catch (Throwable t) {
            failPage(number, "تعذر قراءة الصورة الأصلية: " + t);
            return;
        }
        Runtime rt = Runtime.getRuntime();
        int heapMb = (int) (rt.maxMemory() / (1024 * 1024));
        int usedMb = (int) ((rt.totalMemory() - rt.freeMemory()) / (1024 * 1024));
        int headroomMb = heapMb - usedMb;
        // ملاحظة: freeMemory() مش مقياس صح — الـheap بيكبر لحد maxMemory عند الحاجة.
        // المقياس الصح هو المتاح = max - المستخدم.
        Diag.log("heap", "before page: max=" + heapMb + "MB used=" + usedMb
                + "MB headroom=" + headroomMb + "MB");
        boolean degraded = headroomMb < 60;
        int[] sizes;
        if (heapMb >= 256) {
            sizes = degraded ? new int[]{2400, 1800, 1400} : new int[]{3200, 2400, 1600};
        } else if (heapMb >= 160) {
            sizes = new int[]{2400, 1800, 1400};
        } else {
            sizes = new int[]{1600, 1400, 1200};
        }
        Diag.log("heap", "degraded=" + degraded + " sizes=" + sizes[0] + "/" + sizes[1] + "/" + sizes[2]);
        int jpgQ = cq == 2 ? 92 : cq == 1 ? 85 : 72;
        boolean done = false;
        Throwable last = null;
        for (int i = 0; i < sizes.length && !done; i++) {
            try {
                done = processImage(jpegBytes, procFile, sizes[i], jpgQ, quadSnap, quadConfSnap);
            } catch (Throwable t) {
                last = t;
                android.util.Log.e("Scanak", "معالجة فشلت عند " + sizes[i] + "px", t);
            }
        }
        if (!done) {
            // ٣) مفيش ضياع: الصفحة بتتحفظ كاملة من الأصل وبتتعلّم «بدون قص»
            try {
                Bitmap raw = Img.decodeBytes(jpegBytes, 1600);
                if (raw != null) {
                    raw = Img.applyExifRotation(jpegBytes, raw);
                    Img.saveJpeg(raw, procFile, 88);
                    raw.recycle();
                } else {
                    Img.copyFile(origFile, procFile);
                }
                noteOut = "اتحفظت كاملة بدون قص (تعذرت المعالجة" +
                        (last == null ? "" : ": " + last.getClass().getSimpleName()) + ")";
                done = true;
                android.util.Log.e("Scanak", "رجعت للصفحة الكاملة بدون قص", last);
            } catch (Throwable t) {
                android.util.Log.e("Scanak", "حفظ الصفحة الكاملة فشل", t);
                failPage(number, "تعذر حفظ الصفحة: " + t);
                return;
            }
        }
        // ٤) الأصل مش محتاجينه بعد ما الصفحة اتعملت (بس بعد نجاح المعالجة)
        if (procFile.exists() && procFile.length() > 0) {
            try {
                if (!origFile.delete()) {
                    android.util.Log.w("Scanak", "تعذر حذف الأصل: " + origFile.getName());
                }
            } catch (Throwable t) {
                android.util.Log.w("Scanak", "حذف الأصل فشل", t);
            }
        }
        finishPage(sessionMode, number, page);
    }

    /**
     * كشف احتياطي لأربع زوايا الورقة (من iceScan AutoCrop): رمادي → Otsu → أكبر مكوّن
     * متصل → 4 نقاط متطرفة → توسيع 2%. بيرجع كسور (0..1) أو null لو ملقاش ورقة معقولة.
     */
    private float[] autoCropQuad(Bitmap full) {
        try {
            int w = full.getWidth(), h = full.getHeight();
            int side = 420;
            int[] sz = Resize.fit(w, h, side);
            Bitmap small = Bitmap.createScaledBitmap(full, sz[0], sz[1], true);
            int[] px = new int[sz[0] * sz[1]];
            small.getPixels(px, 0, sz[0], 0, 0, sz[0], sz[1]);
            if (small != full) small.recycle();
            float[] q = AutoCrop.detectNormalized(px, sz[0], sz[1], side);
            if (q == null) return null;
            // لو رجع الصورة كلها يبقى مفيش فايدة منه
            if (q[0] <= 0.02f && q[1] <= 0.02f && q[4] >= 0.98f && q[5] >= 0.98f) return null;
            return q;
        } catch (Throwable t) {
            Crash.log(this, "autoCropQuad", t);
            return null;
        }
    }

    /** نص مختصر للرباعي (للتشخيص). */
    private static String quadStr(float[] q) {
        if (q == null) return "null";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 4; i++) {
            sb.append('(').append(Math.round(q[i * 2] * 1000) / 1000.0).append(',')
              .append(Math.round(q[i * 2 + 1] * 1000) / 1000.0).append(')');
        }
        return sb.toString();
    }

    private int grayW, grayH;

    /** صورة رمادية مصغّرة (لتحليل سريع). */
    private int[] graySmall(Bitmap b, int targetW) {
        try {
            int w = Math.min(targetW, b.getWidth());
            int h = Math.max(1, Math.round(b.getHeight() * (float) w / b.getWidth()));
            Bitmap s = Bitmap.createScaledBitmap(b, w, h, true);
            if (s == null) return null;
            int[] px = new int[w * h];
            s.getPixels(px, 0, w, 0, 0, w, h);
            if (s != b) s.recycle();
            int[] g = new int[w * h];
            for (int i = 0; i < px.length; i++) {
                int c = px[i];
                g[i] = ((((c >> 16) & 255) * 77) + (((c >> 8) & 255) * 150) + ((c & 255) * 29)) >> 8;
            }
            grayW = w;
            grayH = h;
            return g;
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * رُبع معقول؟ مساحة في المدى الطبيعي، مفيش ضلع قصير جدا، والزوايا جوه الكادر.
     * بيسمح بقبول كشف ثقته متوسطة (0.30-0.45) بدل ما نسيب الصورة من غير قص.
     */
    private static boolean plausibleQuad(float[] c) {
        if (c == null) return false;
        for (int i = 0; i < 8; i++) {
            if (Float.isNaN(c[i]) || c[i] < -0.10f || c[i] > 1.10f) return false;
        }
        double area = 0;
        for (int i = 0; i < 4; i++) {
            int j = (i + 1) % 4;
            area += c[i * 2] * c[j * 2 + 1] - c[j * 2] * c[i * 2 + 1];
        }
        area = Math.abs(area) / 2.0;
        if (area < 0.18 || area > 1.25) return false;
        double minEdge = 9;
        for (int i = 0; i < 4; i++) {
            int j = (i + 1) % 4;
            double d = Math.hypot(c[i * 2] - c[j * 2], c[i * 2 + 1] - c[j * 2 + 1]);
            if (d < minEdge) minEdge = d;
        }
        return minEdge >= 0.25;
    }

    /** deskew اتعمل جوه warp القص في الصفحة الحالية؟ */
    private boolean deskewedInWarp;

    /** قص/فرد/فلتر/حفظ صفحة واحدة. بيرجع true لو الملف اتحفظ فعلًا. */
    private boolean processImage(byte[] jpeg, java.io.File procFile, int maxDim, int jpgQ,
                                 float[] quadFromCapture, double quadConfFromCapture)
            throws Exception {
        deskewedInWarp = false;
        stageNow = "decode";
        Bitmap full = Img.decodeBytes(jpeg, maxDim);
        if (full == null) throw new IllegalStateException("فك الصورة فشل");
        full = Img.applyExifRotation(jpeg, full);
        // حارس البكسلات: لو الصورة أكبر من السقف بنصغّرها بأمان قبل أي خطوة تقيلة
        long pxCount = (long) full.getWidth() * full.getHeight();
        if (pxCount > MAX_PIXELS) {
            double f = Math.sqrt(MAX_PIXELS / (double) pxCount);
            int nw = Math.max(1, (int) Math.round(full.getWidth() * f));
            int nh = Math.max(1, (int) Math.round(full.getHeight() * f));
            Bitmap small = Bitmap.createScaledBitmap(full, nw, nh, true);
            Diag.log("heap", "maxPixels " + (pxCount / 1000000) + "MP → " + nw + "x" + nh);
            if (small != null && small != full) {
                full.recycle();
                full = small;
            }
        }
        // المسح السريع: مفيش مغناطيس في المعاينة، بس بنكشف الرباعي على الصورة الملتقطة
        // بعد التصوير ونقص عليه. لو مفيش ورق واضح، بيسيب الكادر كامل زي ما هو.
        // قراءة الرقم من الصورة الخام قبل أي فلتر (الفلتر بيصنع شرايط رمادية بتلخبط القراءة)
        try {
            NumRead.Result rawR = NumRead.stripScan(ScannerActivity.this, full);
            if (rawR != null && rawR.number != null && !rawR.number.isEmpty()) {
                rawNumber = rawR.number;
                rawNumberAt = System.currentTimeMillis();
                rawNumberDoc = (docId == null ? "" : docId);
                Diag.log("numread", "raw strip num=" + rawNumber + " @" + rawR.stripText);
            } else {
                Diag.log("numread", "raw strip: مفيش رقم @" + (rawR == null ? "null" : rawR.stripText));
            }
        } catch (Throwable t) { Diag.log("numread", "raw strip fail " + t); }
        EdgeDetect.Result paper = Img.detectPaper(full);
        Diag.log("crop", "detect conf=" + Math.round(paper.confidence * 1000) / 1000.0
                + " reason=" + paper.reason + " size=" + full.getWidth() + "x" + full.getHeight());
        String gateWhy = CropGate.reason(paper.corners, paper.confidence,
                full.getWidth(), full.getHeight());
        Diag.log("crop", "gate=" + (gateWhy == null ? "accept" : gateWhy));
        float[] detected = (gateWhy == null)
                ? EdgeDetect.expand(paper.corners,
                        Store.cropMarginPct(ScannerActivity.this) / 100.0)
                : null;
        if (detected == null) {
            // محاولة تانية على وسط الصورة: تشويش الحواف (ترابيزة/إيد) بيضلّل الكشف
            Bitmap copy = full.copy(Bitmap.Config.ARGB_8888, false);
            if (copy != null) {
                Bitmap mid = Img.cropFractions(copy, 0.08f, 0.06f, 0.92f, 0.94f);
                if (mid != null) {
                    EdgeDetect.Result r2 = Img.detectPaper(mid);
                    mid.recycle();
                    Diag.log("crop", "re-detect(center) conf="
                            + Math.round(r2.confidence * 1000) / 1000.0 + " reason=" + r2.reason);
                    String gate2 = CropGate.reason(r2.corners, r2.confidence,
                            mid.getWidth(), mid.getHeight());
                    Diag.log("crop", "gate(center)=" + (gate2 == null ? "accept" : gate2));
                    if (gate2 == null && r2.confidence > paper.confidence) {
                        float[] c = r2.corners.clone();
                        for (int i = 0; i < 4; i++) {
                            c[i * 2] = 0.08f + c[i * 2] * 0.84f;
                            c[i * 2 + 1] = 0.06f + c[i * 2 + 1] * 0.88f;
                        }
                        detected = EdgeDetect.expand(c,
                                Store.cropMarginPct(ScannerActivity.this) / 100.0);
                        paper = r2;
                    }
                }
            }
        }
        boolean wasSimilar = similarFlag;
        similarFlag = false;
        boolean savedCal = Store.hasCalibration(this);
        String note = "";
        if (wasSimilar) note = "صفحة مشابهة للي قبلها · ";
        // القص: الأولوية للرباعي اللي اتأكد على الشاشة وقت اللقطة (نفس اللي المستخدم شافه)،
        // وبعده إعادة كشف على الصورة الأصلية، وبعده حدود الورق، وآخر حل الكادر كامل + تنبيه.
        float margin = Store.cropMarginPct(this) / 100f;
        float[] quad = null;
        String how;
        String cropSource;
        String gateCap = CropGate.reason(quadFromCapture, quadConfFromCapture,
                full.getWidth(), full.getHeight());
        if (gateCap == null) {
            quad = EdgeDetect.expand(quadFromCapture, margin);
            how = "اتقصت على حدود الورق اللي اتأكدت وقت التصوير ✓";
            cropSource = "capture-quad(conf=" + Math.round(quadConfFromCapture * 100) / 100.0 + ")";
        } else if (detected != null) {
            quad = detected;
            how = "اتقصت بعد إعادة الكشف على الصورة ✓";
            cropSource = "re-detect(conf=" + Math.round(paper.confidence * 100) / 100.0 + ")";
        } else {
            how = null;
            cropSource = "none(captureQuad=" + (quadFromCapture != null)
                    + ",captureConf=" + Math.round(quadConfFromCapture * 100) / 100.0
                    + ",detectConf=" + Math.round(paper.confidence * 100) / 100.0 + ")";
        }
        Diag.log("crop", "source=" + cropSource + " quad=" + quadStr(quad) + " applied=" + (quad != null));
        Bitmap cropped;
        if (quad != null) {
            // deskew مدموج في القص: بنلف الرباعي بزاوية ميل الكتابة بالنسبة لحواف الورقة،
            // فالـwarp بيطلع الصفحة معدّلة من غير لفة تانية على الصورة الكبيرة.
            double residual = Img.deskewResidual(full, quad);
            qaResidual = residual;
            if (Math.abs(residual) >= 0.8) {
                quad = Img.rotateQuad(quad, residual, full.getWidth(), full.getHeight());
                deskewedInWarp = true;
                Diag.log("crop", "deskew-in-warp deg=" + Math.round(residual * 10) / 10.0);
            }
            float[] px = new float[8];
            for (int i = 0; i < 4; i++) {
                px[i * 2] = quad[i * 2] * full.getWidth();
                px[i * 2 + 1] = quad[i * 2 + 1] * full.getHeight();
            }
            cropped = Img.warpPerspective(full, px);
            if (cropped == null || cropped.getWidth() < 200 || cropped.getHeight() < 200
                    || Img.isBlank(cropped)) {
                // قص طلّع صفحة فاضية (رباعي غلط) → الكادر كامل أحسن من صفحة بيضاء
                Diag.log("crop", "warp blank/bad → full frame");
                if (cropped != null) cropped.recycle();
                cropped = Img.cropFractions(full, 0f, 0f, 1f, 1f);
                how = "محتاجة قص — الكادر كامل (القص طلّع فاضي)";
            }
        } else {
            // خطة احتياطية من iceScan: Otsu + أكبر مكوّن متصل + 4 نقاط متطرفة + توسيع 2%
            float[] auto = autoCropQuad(full);
            if (auto != null) {
                float[] px = new float[8];
                for (int i = 0; i < 4; i++) {
                    px[i * 2] = auto[i * 2] * full.getWidth();
                    px[i * 2 + 1] = auto[i * 2 + 1] * full.getHeight();
                }
                cropped = Img.warpPerspective(full, px);
                how = "اتقصت بالكشف الاحتياطي (AutoCrop) ✓";
                if (cropped == null || cropped.getWidth() < 200 || Img.isBlank(cropped)) {
                    if (cropped != null) cropped.recycle();
                    cropped = Img.cropFractions(full, 0f, 0f, 1f, 1f);
                    how = "محتاجة قص — الكادر كامل";
                }
            } else {
                float[] pb = Img.paperBoundsFractions(full);
                boolean fullFrame = pb[0] <= 0.02f && pb[1] <= 0.02f && pb[2] >= 0.98f && pb[3] >= 0.98f;
                cropped = Img.cropFractions(full, pb[0], pb[1], pb[2], pb[3]);
                how = fullFrame ? "محتاجة قص — الكادر كامل (مفيش تعرف على الورقة)"
                        : "اتقصت على حدود الورق ✓";
            }
        }
        note = note + how;
        qaCropped = how != null && !how.contains("الكادر كامل");
        final String baseDims = full.getWidth() + "×" + full.getHeight()
                + " · ثقة " + String.format(java.util.Locale.US, "%.2f", paper.confidence);
        try {
            return finishCrop(cropped, procFile, jpgQ, note, baseDims);
        } catch (Throwable t) {
            // (ب) مفيش صفحة بتضيع: بنحفظ المقصوصة بدون فلتر وبنتعلّم «معالجة مبسطة»
            Diag.fail(stageNow, t);
            Crash.log(this, "finishCrop", t);
            try {
                Bitmap safe = cropped;
                if (safe == null || safe.isRecycled()) safe = Img.decodeBytes(jpeg, 1600);
                if (safe != null && !safe.isRecycled()
                        && Img.saveJpeg(safe, procFile, Math.max(80, jpgQ))) {
                    noteOut = "معالجة مبسطة — الصفحة اتحفظت بعد القص بدون فلتر"
                            + (note.isEmpty() ? "" : " · " + note);
                    pagesProcessed++;
                    Diag.log("page", "saved cropped fallback " + baseDims);
                    return true;
                }
            } catch (Throwable t2) {
                Diag.fail("fallback-save", t2);
            }
            return false;
        }
    }

    /** متوسط الرمادي — لحارس الصفحة السودة. */
    private static int meanOf(int[] gray) {
        if (gray == null || gray.length == 0) return 128;
        long sum = 0;
        for (int i = 0; i < gray.length; i++) sum += gray[i];
        return (int) (sum / gray.length);
    }

    /**
     * مسار الصفحة النهائي:
     * • «الوضع الافتراضي»: صورة الكاميرا زي ما هي + تفتيح خفيف شرطي لو الورق غامق (مفيش تبييض/despeckle).
     * • «فاتح»: تبييض أقوى + despeckle + تفتيح أهدى.
     */
    private Bitmap applyCleanPipeline(Bitmap src, boolean lightMode) {
        if (src == null) return null;
        int w = src.getWidth(), h = src.getHeight();
        Diag.heap("filter start " + w + "x" + h);
        int[] px = new int[w * h];
        src.getPixels(px, 0, w, 0, 0, w, h);
        int[] out = px;
        if (!lightMode) {
            out = Clean.cameraLook(px, w, h);
        } else {
            Filters.apply(px, w, h, Filters.LIGHTEN, false);
            out = Clean.whiten(px, w, h);
            Diag.heap("filter whiten");
            out = Clean.despeckle(out, w, h);
            out = Clean.smoothPaper(out, w, h, 2);
            out = Clean.toneToTarget(out, w, h, 226);
        }
        Diag.heap("filter done");
        // إزالة الكرمشة: خيار منفصل — مقفول افتراضيًا، وما بيغيّرش أي معامل في الوضع الافتراضي
        if (Store.creaseFix(this)) {
            out = Clean.crease(out, w, h);
            Diag.log("shadow", "gain=" + Math.round(Clean.lastShadowGain * 100) / 100.0
                    + " applied=" + (Clean.lastShadowApplied ? "on" : "off"));
            Diag.heap("crease done");
        }
        if (out == px) {
            return src;                       // مفيش تغيير في البكسلات
        }
        Bitmap b = Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888);
        out = null;
        px = null;
        if (b != null) src.recycle();
        return b == null ? src : b;
    }

    /** نسخة رمادية مصغّرة لفحص الجودة (عرض 420px). */
    private int[] qaGray(Bitmap b, int[] dims) {
        int w = Math.min(420, b.getWidth());
        int h = Math.max(1, Math.round(b.getHeight() * (float) w / b.getWidth()));
        Bitmap s = Bitmap.createScaledBitmap(b, w, h, true);
        qaSmall = s;   // بتتفضى بعد استخدامها في فحص الجودة + المصغّرة
        int[] px = new int[w * h];
        s.getPixels(px, 0, w, 0, 0, w, h);
        int[] g = new int[px.length];
        for (int i = 0; i < px.length; i++) {
            int c = px[i];
            g[i] = ((((c >> 16) & 255) * 77) + (((c >> 8) & 255) * 150) + ((c & 255) * 29)) >> 8;
        }
        dims[0] = w;
        dims[1] = h;
        return g;
    }

    /** اتجاه الصفحة + التنظيف + الفلتر والحفظ — مشترك بين المسار العادي والمسح السريع الخام. */
    private boolean finishCrop(Bitmap cropped, java.io.File procFile, int jpgQ, String note,
                               String baseDims) throws Exception {
        // اتجاه الصفحة = اتجاه الالتقاط بالحرف: مفيش أي لف تلقائي (لا حسب المقاس ولا حسب النص).
        // القص + تصحيح المنظور + الاستقامة بس؛ ولو المستخدم عايز يلف، فيه زرار تدوير في المحرر.
        Diag.log("orient", "keep capture orientation " + cropped.getWidth() + "x" + cropped.getHeight());
        cropped = step("autoTrimBorder", cropped, new StepOp() {
            @Override public Bitmap run(Bitmap b) { return Img.autoTrimBorder(b); }
        });
        cropped = step("trimDarkBorder", cropped, new StepOp() {
            @Override public Bitmap run(Bitmap b) { return Img.trimDarkBorder(b); }
        });
        cropped = step("trimWideDarkBorder", cropped, new StepOp() {
            @Override public Bitmap run(Bitmap b) { return Img.trimWideDarkBorder(b); }
        });
        // تشذيب شرايط الحواف المتبقية بعد الـwarp (خلفية/هامش) — الورقة تاخد الكادر
        try {
            int cw0 = cropped.getWidth(), ch0 = cropped.getHeight();
            int[] pxT = new int[cw0 * ch0];
            cropped.getPixels(pxT, 0, cw0, 0, 0, cw0, ch0);
            float[] tb = Clean.trimBands(pxT, cw0, ch0);
            if (tb[0] > 0.001f || tb[1] > 0.001f || tb[2] < 0.999f || tb[3] < 0.999f) {
                Bitmap cut = Img.cropFractions(cropped, tb[0], tb[1], tb[2], tb[3]);
                if (cut != null && cut != cropped) {
                    cropped.recycle();
                    cropped = cut;
                    Diag.log("crop", "trimBands l=" + Math.round(tb[0] * 1000) / 10.0
                            + "% t=" + Math.round(tb[1] * 1000) / 10.0
                            + "% r=" + Math.round((1 - tb[2]) * 1000) / 10.0
                            + "% b=" + Math.round((1 - tb[3]) * 1000) / 10.0 + "%");
                }
            }
        } catch (Throwable t) {
            Diag.log("crop", "trimBands fail " + t);
        }
        if (!deskewedInWarp) {
            cropped = step("deskew", cropped, new StepOp() {
                @Override public Bitmap run(Bitmap b) { return Img.deskew(b); }
            });
        } else {
            // شبكة أمان: اللفة في الورب مش مضمونة — بنقيس الميل على الناتج،
            // ولو أكبر من حد الفحص بنعمل deskew مرة واحدة بعد القص.
            double sk = Img.skewDeg(cropped);
            boolean need = Math.abs(sk) > PageQa.SKEW_MAX;
            Diag.log("crop", "skew after warp=" + Math.round(sk * 10) / 10.0
                    + "° → deskew " + (need ? "yes" : "no (≤" + (int) PageQa.SKEW_MAX + "°)"));
            if (need) {
                cropped = step("deskew", cropped, new StepOp() {
                    @Override public Bitmap run(Bitmap b) { return Img.deskew(b); }
                });
            }
        }
        if (Store.dewarpBook(this)) {
            cropped = step("dewarp", cropped, new StepOp() {
                @Override public Bitmap run(Bitmap b) { return Img.dewarpBook(b); }
            });
        }
        Bitmap[] spread = null;
        if (Store.splitBook(this)) {
            try {
                spread = Img.splitBookSpread(cropped);
            } catch (Throwable t) {
                Crash.log(this, "splitBookSpread", t);
            }
        }
        if (spread != null) {
            cropped = spread[0];
            saveExtraPage(spread[1], sessionId != null && replacePage == null, jpgQ);
            note = "اتقسمت لصفحتين (كتاب) ✓";
        }
        // حد أدنى للدقة: لو القص صغّر الصفحة، نكبّرها لحد 1600 في الضلع الأكبر
        int maxSide = Math.max(cropped.getWidth(), cropped.getHeight());
        if (maxSide > 0 && maxSide < 1600) {
            float sc = 1600f / maxSide;
            Bitmap up = Bitmap.createScaledBitmap(cropped,
                    Math.round(cropped.getWidth() * sc), Math.round(cropped.getHeight() * sc), true);
            if (up != null) {
                if (up != cropped) cropped.recycle();
                cropped = up;
                note = note + " · كبّرت الدقة لـ1600px";
            }
        }
        dimsOut = cropped.getWidth() + "×" + cropped.getHeight() + " ← " + baseDims;
        Diag.log("crop", "after=" + dimsOut);
        // (أ) الذاكرة: كل خطوات الفلتر على نسخة ≤1600px — الكبيرة بتتحرر على طول
        int bigSide = Math.max(cropped.getWidth(), cropped.getHeight());
        if (bigSide > FILTER_MAX_SIDE) {
            int nw = Math.max(1, Math.round(cropped.getWidth() * (float) FILTER_MAX_SIDE / bigSide));
            int nh = Math.max(1, Math.round(cropped.getHeight() * (float) FILTER_MAX_SIDE / bigSide));
            Bitmap small = Bitmap.createScaledBitmap(cropped, nw, nh, true);
            if (small != null && small != cropped) {
                cropped.recycle();
                cropped = small;
                Diag.log("filter", "filter input " + bigSide + "→" + FILTER_MAX_SIDE + "px " + nw + "x" + nh);
                Diag.heap("after downscale");
            }
        }
        stageNow = "filter";
        Img.loadPrefs(this);
        final boolean lightMode = Store.filterMode(this) == 1;
        Bitmap processed;
        try {
            processed = applyCleanPipeline(cropped, lightMode);
            if (processed == null) throw new IllegalStateException("تجهيز الصفحة فشل");
            Diag.log("filter", "filter: mode=" + (lightMode ? "lighten" : "camera")
                    + " brightness=" + Math.round(Clean.lastBrightness * 100) / 100.0
                    + " despeckle=" + (lightMode ? "on(" + Clean.lastDespeckle + "px)" : "off")
                    + " saturation=" + Math.round(Clean.lastSaturation * 100) / 100.0);
            if (!lightMode) note = note + " · الوضع الافتراضي (صورة الكاميرا)";
            else note = note + " · فلتر فاتح";
        } catch (Throwable t) {
            Crash.log(this, "applyFilter", t);
            processed = cropped.copy(Bitmap.Config.ARGB_8888, false);
            note = note + " · الفلتر فشل (اتحفظت بدون فلتر)";
        }
        if (processed == null) throw new IllegalStateException("تعذر تجهيز الصفحة للفلتر");
        // حارس الصفحة البيضاء: لو الفلتر طلّع صفحة فاضية والقصد فيها حبر → نحفظ المقصوصة بدون فلتر
        if (Img.isBlank(processed) && !Img.isBlank(cropped)) {
            Diag.log("filter", "blank after filter → fallback to unfiltered crop");
            processed.recycle();
            processed = cropped.copy(Bitmap.Config.ARGB_8888, false);
            note = note + " · الفلتر طلّع صفحة فاضية (اتحفظت المقصوصة)";
        }
        if (Img.glareRatio >= 0.01) {
            note = note + " · لمعة " + Math.round(Img.glareRatio * 100) + "%"
                    + (Img.glareNeedsReview ? " (راجعها)" : "");
        }
        // مفيش أي لف أو تدوير: الصورة تفضل زي ما اتلقطت — قص + استقامة (deskew) بس.
        Diag.log("orient", "no rotation by design (crop + deskew only)");
        // نسخة التحليل 420px: مرة واحدة، بتستخدم لحارس الصفحة السودة + فحص الجودة + المصغّرة
        int[] dimsQa = new int[2];
        int[] grayQa = null;
        try {
            grayQa = qaGray(processed, dimsQa);
            int meanQa = meanOf(grayQa);
            int darkLimit = lightMode ? 45 : 15;   // الوضع الافتراضي ممنوع يتغيّر إلا لو الفريم أسود تمامًا
            if (meanQa < darkLimit) {
                // حارس الصفحة السودة: زي مسار الاستيراد — نجرب المقصوصة بدون فلتر، وبعدين نقلبها
                Diag.log("filter", "page too dark mean=" + meanQa + " → unfiltered crop");
                processed.recycle();
                processed = cropped.copy(Bitmap.Config.ARGB_8888, false);
                note = note + " · الصفحة طلعت غامقة (اتحفظت المقصوصة بدون فلتر)";
                grayQa = qaGray(processed, dimsQa);
                meanQa = meanOf(grayQa);
                if (meanQa < 45) {
                    Bitmap inv = NumRead.invert(processed);
                    if (inv != null && inv != processed) {
                        processed.recycle();
                        processed = inv;
                        grayQa = qaGray(processed, dimsQa);
                        note = note + " · الصفحة كانت سودة فاتقلبت";
                        Diag.log("filter", "page inverted mean=" + meanOf(grayQa));
                    }
                }
            }
        } catch (Throwable t) {
            Diag.log("qa", "dark guard fail " + t);
        }
        // فحص الجودة على نفس النسخة — مللي ثانية، جوه خيط المعالجة الخلفي
        String qaWhy = "";
        try {
            long q0 = System.currentTimeMillis();
            if (grayQa == null) grayQa = qaGray(processed, dimsQa);
            PageQa.R qr = PageQa.check(grayQa, dimsQa[0], dimsQa[1], qaCropped, qaResidual);
            Diag.log("qa", "page=" + (qaPage == null ? "-" : qaPage)
                    + " ms=" + (System.currentTimeMillis() - q0) + " " + qr);
            if (qr.bad) {
                qaWhy = qr.reason;
                note = note + " · ⚠ " + qr.reason;
            }
        } catch (Throwable t) {
            Diag.log("qa", "fail " + t);
        }
        boolean ok = Img.saveJpeg(processed, procFile, jpgQ);
        processed.recycle();
        if (!ok) {
            String why = procFile.getAbsolutePath()
                    + " · dir=" + (procFile.getParentFile() != null && procFile.getParentFile().exists())
                    + " · free=" + Img.freeMb(procFile) + "MB"
                    + " · q=" + jpgQ;
            Diag.log("page", "write failed " + why);
            throw new IllegalStateException("كتابة ملف الصفحة فشلت — " + why);
        }
        if (qaDocId != null && Store.fileThumbs(this)) {
            try {
                boolean first = true;
                Store.Doc cur = Store.load(this, qaDocId);
                if (cur != null && !cur.pages.isEmpty()
                        && (qaPage == null || !qaPage.equals(cur.pages.get(0)))) first = false;
                // من صفحة المستند نفسها اللي اتكتبت للتو — مش من صورة مشتركة
                if (first) Thumbs.rebuild(this, qaDocId);
            } catch (Throwable t) {
                Diag.log("thumb", "save fail " + t);
            }
        }
        if (qaSmall != null) {
            qaSmall.recycle();
            qaSmall = null;
        }
        if (qaPage != null && qaDocId != null) Store.setQa(this, qaDocId, qaPage, qaWhy);
        pagesProcessed++;
        pagesProcessed++;
        Diag.heap("after page");
        noteOut = note;
        return true;
    }

    /** أنيميشن: المصغّرة تطير ناحية العدّاد، وبعدين العدّاد ينبض. بيتخطى بهدوء لو مشغول. */
    private void playCaptureFly(final int newCount) {
        try {
            boolean reduceMotion = false;
            try {
                float sc = android.provider.Settings.Global.getFloat(getContentResolver(),
                        android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f);
                reduceMotion = sc == 0f;
            } catch (Throwable ignored) {}
            if (camRoot == null || shutterView == null || pageCountText == null || flyBusy) {
                if (pageCountText != null) pageCountText.setText("اتصور " + newCount);
                pulse(pageCountText);
                pulseFolder();
                return;
            }
            if (reduceMotion) {
                pageCountText.setText("اتصور " + newCount);
                pulse(pageCountText);
                pulseFolder();
                return;
            }
            final ImageView fly = new ImageView(this);
            android.graphics.drawable.Drawable dr = thumbView != null ? thumbView.getDrawable() : null;
            if (dr == null) {
                pageCountText.setText("اتصور " + newCount);
                pulse(pageCountText);
                pulseFolder();
                return;
            }
            fly.setImageDrawable(dr);
            fly.setScaleType(ImageView.ScaleType.CENTER_CROP);
            int size = Ui.dp(this, 46);
            int[] from = new int[2];
            int[] to = new int[2];
            shutterView.getLocationInWindow(from);
            pageCountText.getLocationInWindow(to);
            int[] rootPos = new int[2];
            camRoot.getLocationInWindow(rootPos);
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(size, size);
            lp.leftMargin = from[0] - rootPos[0];
            lp.topMargin = from[1] - rootPos[1];
            fly.setAlpha(0.95f);
            fly.setBackground(Ui.bg(0xFFFFFFFF, 6, this));
            camRoot.addView(fly, lp);
            flyBusy = true;
            float dx = (to[0] - rootPos[0] + Ui.dp(this, 6)) - lp.leftMargin;
            float dy = (to[1] - rootPos[1]) - lp.topMargin;
            fly.animate().translationX(dx).translationY(dy).scaleX(0.28f).scaleY(0.28f)
                    .alpha(0f).setDuration(340)
                    .setInterpolator(new android.view.animation.DecelerateInterpolator())
                    .withEndAction(new Runnable() {
                        @Override public void run() {
                            try { camRoot.removeView(fly); } catch (Throwable ignored) {}
                            flyBusy = false;
                            pageCountText.setText("اتصور " + newCount);
                            pulse(pageCountText);
                            pulseFolder();
                        }
                    }).start();
        } catch (Throwable t) {
            flyBusy = false;
            if (pageCountText != null) pageCountText.setText("اتصور " + newCount);
            Diag.log("anim", "fly fail " + t);
        }
    }

    /** نبضة خفيفة 1 → 1.15 → 1. */
    private void pulse(final View v) {
        if (v == null) return;
        try {
            v.animate().cancel();
            v.setScaleX(1f); v.setScaleY(1f);
            v.animate().scaleX(1.15f).scaleY(1.15f).setDuration(110)
                    .withEndAction(new Runnable() {
                        @Override public void run() {
                            v.animate().scaleX(1f).scaleY(1f).setDuration(140).start();
                        }
                    }).start();
        } catch (Throwable ignored) {}
    }

    private void pulseFolder() {
        if (folderIcon != null) pulse(folderIcon);
    }

    /** سطر الفولدر: الاسم + رقم الصفحة الحالية داخل الملف + عدد اللقطات. */
    private void updateFolderLine(int pagesInDoc) {
        if (folderLine == null) return;
        if (folderMode.isEmpty()) { if (folderRowRef != null) folderRowRef.setVisibility(View.GONE); return; }
        String per = pagesPerDoc > 0 ? String.valueOf(pagesPerDoc) : "?";
        folderLine.setText("فولدر: " + folderMode + " · " + Math.min(pagesInDoc + 1, pagesPerDoc > 0 ? pagesPerDoc : pagesInDoc + 1)
                + "/" + per + " · اتصور " + folderShots);
    }

    private void finishPage(boolean sessionMode, int number, String page) {
        if (closing) {
            // «خلصت» اتضغط والصفحة دي لسه بتخلص → تتشال، مش بتتحول مستند
            try {
                if (page != null && docId != null) Store.deletePageFiles(this, docId, page);
            } catch (Throwable ignored) {}
            Diag.log("finish", "finish: dropped late page " + page);
            return;
        }
        if (sessionMode) {
            Sessions.markReady(this, sessionId, number);
            pendingNumbers.remove(number);
        } else {
            // قفل صريح: مفيش كتابة مستند بالتوازي مع «خلصت»
            synchronized (saveLock) {
                if (closing) {
                    try {
                        if (page != null && docId != null) Store.deletePageFiles(this, docId, page);
                    } catch (Throwable ignored) {}
                    Diag.log("finish", "finish: dropped late page (locked) " + page);
                } else {
                    Store.Doc doc = Store.load(this, docId);
                    if (doc != null) {
                        if (redoMode && !redoWiped && page != null) {
                            // أول صفحة جديدة: الصفحات القديمة تتشال بالكامل — مفيش إضافة على القديم
                            redoWiped = true;
                            int old = doc.pages.size();
                            for (String gone : new java.util.ArrayList<String>(doc.pages)) {
                                try { Store.deletePageFiles(this, docId, gone); } catch (Throwable ignored) {}
                            }
                            doc.pages.clear();
                            doc.capNum = "";
                            doc.capNumPage = "";
                            doc.pairNote = "";
                            doc.num = "";
                            try { Thumbs.invalidate(this, docId); } catch (Throwable ignored) {}
                            Diag.log("redo", "redo: wiped old pages=" + old + " doc=" + docId
                                    + " thumb=invalidated");
                        }
                        if (replacePage == null && page != null) doc.pages.add(page);
                        Store.save(this, doc);
                        // القراءة وقت التصوير من الصورة الأصلية (مش من الملف المحفوظ)
                        // الرقم الخام بيتقرن بالصفحة دي بس (ممنوع يتنقل لصفحة/ملف تاني)
                        if (page != null && replacePage == null) {
                            CaptureRead.run(this, docId, page, takeRawNumberFor(this, docId));
                        }
                        // ---- وضع الفولدر: عدّاد + فصل الملف بعد صفحاته ----
                        if (!folderMode.isEmpty() && replacePage == null && page != null) {
                            folderShots++;
                            Store.Doc cur = Store.load(this, docId);
                            // الخيط الخلفي ممنوع يلمس View: العدّاد والأنيميشن على خيط الواجهة
                            final int pagesInDoc = cur == null ? 0 : cur.pages.size();
                            final int shotsNow = folderShots;
                            uiHandler.post(new Runnable() {
                                @Override public void run() {
                                    updateFolderLine(pagesInDoc);
                                    playCaptureFly(shotsNow);
                                }
                            });
                            if (pagesPerDoc > 0 && doc.pages.size() >= pagesPerDoc) {
                                try {
                                    Store.Doc nd = Store.createDoc(this,
                                            Store.nextSerialName(this, folderMode), folderMode);
                                    docId = nd.id;
                                    Diag.log("camera", "folder new doc " + nd.name);
                                } catch (Throwable t) {
                                    Diag.log("camera", "folder new doc fail " + t);
                                }
                            }
                        }
                    }
                }
            }
        }
        capturing = false;
        if (autoMode) {
            if (fastMode) {
                // في السريع: القفل بيبدأ لحظة الالتقاط ويفتح على تغيّر الصفحة.
                // مش بنلمس الحالة هنا — ممكن تكون الصفحة اتقلبت واتصورت التالية وإحنا لسه بنعالج اللي قبلها.
            } else {
                sigAtCapture = sigNow;
                inkAtCapture = inkNow;
                autoState = AutoState.COOLDOWN;
                stateSince = System.currentTimeMillis();
            }
        }
        final String note = (noteOut == null ? "" : noteOut)
                + (dimsOut == null ? "" : " · " + dimsOut);
        final boolean sess = sessionMode;
        final int num = number;
        uiHandler.post(new Runnable() {
            @Override public void run() {
                overlay.stability = 0;
                overlay.centerText = null;
                overlay.invalidate();
                updateCountAndThumb();
                if (singleShot && replacePage == null) { finish(); return; }
                setStatus(replacePage != null
                        ? "اتعادت تصوير الصفحة ✓"
                        : sess
                        ? "اتصورت ✓ " + num + ".pdf بيتبني في الخلفية — " + note
                        : autoMode
                        ? "اتصورت صفحة ✓ اقلب الصفحة التالية — " + note
                        : "اتصورت صفحة ✓ — " + note);
                if (replacePage != null) finish();
            }
        });
    }

    /** رسالة قصيرة للمستخدم بالعربي — من غير أسماء كلاسات ولا نص مقطوع. */
    static String userReason(Throwable t) {
        if (t == null) return "تعذر تجهيز الصفحة — الصورة الأصلية محفوظة";
        if (t instanceof OutOfMemoryError) return "الذاكرة ممتلئة — الصفحة اتحفظت بدون فلتر";
        String m = t.getMessage() == null ? "" : t.getMessage().trim();
        if (m.startsWith("تعذر") || m.startsWith("اتحفظ") || m.startsWith("فك")
                || m.startsWith("كتابة") || m.startsWith("تجهيز")) return m;
        String cn = t.getClass().getName();
        if (cn.contains("CalledFromWrongThread")) return "خطأ داخلي في الواجهة — الصفحة اتحفظت";
        return "تعذر تجهيز الصفحة — الصورة الأصلية محفوظة";
    }

    private void failPage(int number, String msg) {
        failPage(number, msg, null);
    }

    /** أي فشل بيبان على الشريط وفي عدّاد الجلسة، ومش بيسيب الصفحة في حالة مجهولة. */
    private void failPage(int number, String msg, Throwable t) {
        capturing = false;
        if (fastMode) {
            autoState = AutoState.FAST_LOOK;
            stateSince = System.currentTimeMillis();
            fastLostFrames = 0;
            fastChangedFrames = 0;
            fastMotionSeen = false;
        }
        android.util.Log.e("Scanak", "فشل صفحة: " + msg);
        Diag.fail(stageNow, t);
        if (number >= 0 && sessionId != null) {
            Sessions.markCaptureFailed(this, sessionId, number, msg);
            pendingNumbers.remove(number);
        }
        final String m = msg + (Crash.lastSummary.isEmpty() ? "" : " · " + Crash.lastSummary);
        uiHandler.post(new Runnable() {
            @Override public void run() {
                shotsShown = Math.max(pagesProcessed, shotsShown - 1);
                setStatus(m, true);
                updateCountAndThumb();
            }
        });
    }

    /** شكل زرار الفلتر حسب الاختيار المحفوظ. */
    private void renderFilterChip() {
        if (filterChip == null) return;
        boolean light = Store.filterMode(this) == 1;
        filterChip.setText(light ? "فلتر: فاتح" : "فلتر: الوضع الافتراضي");
        filterChip.setTextColor(light ? 0xFFFFE0A3 : 0xFFFFFFFF);
    }

    /** تبديل الفلتر بضغطة: «فاتح» ⇄ «أصلي بدون فلتر». مفيش خيار أبيض وأسود. */
    private void toggleFilterMode() {
        int mode = Store.filterMode(this) == 1 ? 0 : 1;
        Store.setFilterMode(this, mode);
        renderFilterChip();
        Diag.log("filter", "filter: mode=" + (mode == 1 ? "lighten" : "camera"));
        setStatus(mode == 1 ? "الفلتر: فاتح — تبييض أقوى" : "الفلتر: الوضع الافتراضي — صورة الكاميرا");
    }

    /** شكل زرار إزالة الكرمشة: مقفول افتراضيًا. */
    private void renderCreaseChip() {
        if (creaseChip == null) return;
        boolean on = Store.creaseFix(this);
        creaseChip.setText(on ? "كرمشة: مفعّل" : "كرمشة: متوقف");
        creaseChip.setTextColor(on ? 0xFFFFE0A3 : 0xFFFFFFFF);
    }

    /** تشغيل/قفل إزالة ظل الكرمشة — خيار منفصل، مقفول افتراضيًا. */
    private void toggleCreaseFix() {
        boolean on = !Store.creaseFix(this);
        Store.setCreaseFix(this, on);
        renderCreaseChip();
        Diag.log("shadow", "toggle creaseFix=" + (on ? "on" : "off"));
        setStatus(on ? "إزالة الكرمشة: مفعّلة (تفتيح ظل الورق)" : "إزالة الكرمشة: متوقفة");
    }

    /** تجهيز النغمة قبل التصوير — أول تنبيه ما يستناش تحميل. */
    private void ensureTone() {
        try {
            if (tone == null) tone = new ToneGenerator(AudioManager.STREAM_NOTIFICATION, 80);
        } catch (Throwable ignored) {}
    }

    /**
     * تنبيه الالتقاط: بيتنادى من onCaptureStarted — لحظة تعريض الفريم نفسها،
     * قبل أي فك/كتابة/معالجة. صوت + اهتزاز + نبضة على العدّاد والزرار.
     */
    private void captureFeedback() {
        try {
            if (Store.sound(this)) {
                ensureTone();
                if (tone != null) tone.startTone(ToneGenerator.TONE_PROP_BEEP, 120);
            }
        } catch (Throwable ignored) {}
        try {
            Vibrator vib = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
            if (vib != null) vib.vibrate(VibrationEffect.createOneShot(50, VibrationEffect.DEFAULT_AMPLITUDE));
        } catch (Throwable ignored) {}
        uiHandler.post(new Runnable() {
            @Override public void run() {
                shotsShown++;
                if (pageCountText != null) {
                    pageCountText.setText("اتصور " + shotsShown);
                    pulse(pageCountText);
                }
                pulse(shutterView);
                pulseFolder();
                if (overlay != null) {
                    overlay.centerText = "📸";
                    overlay.invalidate();
                    uiHandler.postDelayed(new Runnable() {
                        @Override public void run() {
                            if (overlay != null && "📸".equals(overlay.centerText)) {
                                overlay.centerText = null;
                                overlay.invalidate();
                            }
                        }
                    }, 300);
                }
            }
        });
    }

    private void updateCountAndThumb() {
        if (sessionId != null) {
            Sessions.Session ses = Sessions.loadSession(this, sessionId);
            if (ses == null) {
                countText.setText("الجلسة غير موجودة");
                return;
            }
            int[] counts = Sessions.statusCounts(this, sessionId);
            StringBuilder sb = new StringBuilder();
            sb.append("جاهز ").append(counts[0]);
            if (counts[1] > 0) sb.append(" • ").append(counts[1]).append(" قيد المعالجة");
            if (counts[2] > 0) sb.append(" • ").append(counts[2]).append(" فشل");
            if (ses.lastNumber > 0) {
                sb.append(" • آخر ").append(Sessions.formatSize(ses.lastSize));
                if (!ses.lastWithin) sb.append(" (أكبر من الهدف)");
            }
            countText.setText(sb.toString());
            if (badgeView != null) {
                badgeView.setText(String.valueOf(counts[0] + counts[1] + counts[2]));
                if (pageCountText != null) {
                    int n = counts[0] + counts[1] + counts[2];
                    pageCountText.setText(n + (n == 1 ? " صفحة" : " صفحات"));
                }
            }
            final int last = ses.nextNumber - 1;
            if (last >= 1) {
                new Thread(new Runnable() {
                    @Override public void run() {
                        final Bitmap thumb = Img.loadScaledLow(
                                Sessions.procFile(ScannerActivity.this, sessionId, last), 120);
                        uiHandler.post(new Runnable() {
                            @Override public void run() {
                                if (thumb != null) thumbView.setImageBitmap(thumb);
                            }
                        });
                    }
                }).start();
            }
            return;
        }
        Store.Doc doc = Store.load(this, docId);
        int count = doc == null ? 0 : doc.pages.size();
        countText.setText("الصفحات: " + count + (doc != null ? "  •  " + doc.name : ""));
        if (badgeView != null) badgeView.setText(String.valueOf(count));
        if (pageCountText != null) {
            int shown = Math.max(count, shotsShown);
            pageCountText.setText(shown + (shown == 1 ? " صفحة" : " صفحات"));
        }
        if (doc != null && !doc.pages.isEmpty()) {
            final String last = doc.pages.get(doc.pages.size() - 1);
            new Thread(new Runnable() {
                @Override public void run() {
                    final Bitmap thumb = Img.loadScaledLow(
                            Store.procFile(ScannerActivity.this, docId, last), 160);
                    uiHandler.post(new Runnable() {
                        @Override public void run() {
                            if (thumb != null) thumbView.setImageBitmap(thumb);
                        }
                    });
                }
            }).start();
        }
    }

    /**
     * إطارات YUV: تعرّف حي على الورقة بمعدل ~4-5 مرات/ثانية لرسم الإطار
     * المغناطيسي، وكشف حركة/استقرار للالتقاط التلقائي.
     */
    private void onYuvFrame(ImageReader reader) {
        Image image = null;
        try {
            image = reader.acquireLatestImage();
            if (image == null) return;
            if (overlay.calibrationMode || capturing) {
                prevY = null;
                return;
            }
            lastFrameAt = System.currentTimeMillis();
            Image.Plane plane = image.getPlanes()[0];
            ByteBuffer buf = plane.getBuffer();
            int w = image.getWidth(), h = image.getHeight();
            int rowStride = plane.getRowStride();
            if (yBuf == null || yBuf.length != w * h) yBuf = new byte[w * h];
            if (yRow == null || yRow.length != rowStride) yRow = new byte[rowStride];
            byte[] cur = yBuf;
            byte[] row = yRow;
            for (int y = 0; y < h; y++) {
                buf.position(y * rowStride);
                int len = Math.min(rowStride, buf.remaining());
                buf.get(row, 0, len);
                System.arraycopy(row, 0, cur, y * w, Math.min(w, len));
            }
            lastY = cur;
            lastYw = w;
            lastYh = h;
            if (highSpeed || fastMode) {
                sigNow = PageSig.fingerprint(cur, w, h);
                inkNow = PageSig.inkRatio(cur, w, h);
            }
            long now = System.currentTimeMillis();
            // فاصل تكيفي: مش أقل من 120ms ولا أقل من ضعف زمن آخر كشف (عشان ميسحبش الفريمات)
            if ((!highSpeed || fastMode) && now - lastDetectAt >= Math.max(120, lastDetectMs * 2)) {
                lastDetectAt = now;
                // مفيش كشف حدود حي في المعاينة: الكشف بيتم على الصورة الملتقطة بعد التصوير
            }
            if (!autoMode) {
                prevY = null;
                return;
            }
            if (prevY == null || prevYW != w || prevYH != h) {
                prevY = cur; prevYW = w; prevYH = h;
                return;
            }
            float[] cal = overlay.cal;
            int x1 = (int) (cal[0] * w), x2 = (int) (cal[2] * w);
            int y1 = (int) (cal[1] * h), y2 = (int) (cal[3] * h);
            long sum = 0;
            int n = 0;
            int moved = 0;
            for (int y = y1; y < y2; y += 4) {
                int base = y * w;
                for (int x = x1; x < x2; x += 4) {
                    int d = Math.abs((cur[base + x] & 0xFF) - (prevY[base + x] & 0xFF));
                    sum += d;
                    if (d > CaptureFsm.MOTION_DELTA) moved++;
                    n++;
                }
            }
            prevY = cur;
            double diff = n == 0 ? 0 : (double) sum / n;
            lastMotionFrac = n == 0 ? 0 : (double) moved / n;
            handleMotion(diff);
        } catch (Throwable t) {
            // مهم: أي خطأ هنا (حتى OutOfMemory) مينفعش يقتل خيط الكاميرا
            android.util.Log.e("Scanak", "إطار المعاينة فشل", t);
        } finally {
            if (image != null) image.close();
        }
    }

    /** كشف ورقة على إطار YUV مصغر + تنعيم زمني للرباعي حتى لا يهتز الإطار. */
    private long lastDetectMs;
    private long lastFsmLogAt;
    private long idleStillSince;
    private long lastIdleWarnAt;

    private void detectLivePaper(byte[] yPlane, int w, int h) {
        long t0 = System.nanoTime();
        int targetW = 240;
        int step = Math.max(1, w / targetW);
        int sw = w / step, sh = h / step;
        int[] gray = new int[sw * sh];
        for (int y = 0; y < sh; y++) {
            for (int x = 0; x < sw; x++) {
                gray[y * sw + x] = yPlane[(y * step) * w + x * step] & 0xFF;
            }
        }
        EdgeDetect.Result r = EdgeDetect.detect(gray, sw, sh, false, 200);
        lastDetectMs = (System.nanoTime() - t0) / 1_000_000;
        paperConfidence = r.confidence;
        paperReason = r.reason;
        if (r.corners == null || r.confidence < 0.45) {
            consistentDetections = 0;
            quadStable = false;
            quadStableSince = 0;
            paperLooksReal = false;
            if (r.confidence < 0.35) smoothedQuad = null;
            postDetectedQuad();
            if (!capturing && autoState != AutoState.COUNTDOWN && autoState != AutoState.FAST_LOCKED) {
                setStatus("قرّب الورقة أو حسّن النور — " + r.reason);
            }
            return;
        }
        float[] display = mapToDisplay(r.corners);
        paperRect = rectOfCorners(r.corners);
        long now = System.currentTimeMillis();
        if (smoothedQuad == null) {
            smoothedQuad = display;
            consistentDetections = 1;
            quadStableSince = now;
        } else {
            double move = 0;
            for (int i = 0; i < 8; i++) move += Math.abs(display[i] - smoothedQuad[i]);
            move /= 8;
            if (move > 0.09) {
                // قفزة كبيرة: صفحة جديدة/تحركت، ابدأ من جديد
                smoothedQuad = display;
                consistentDetections = 1;
                quadStableSince = now;
                quadStable = false;
            } else {
                float alpha = 0.38f;
                for (int i = 0; i < 8; i++) {
                    smoothedQuad[i] += (display[i] - smoothedQuad[i]) * alpha;
                }
                consistentDetections++;
                if (move > 0.010) quadStableSince = now;
            }
        }
        quadStable = consistentDetections >= 3
                && now - quadStableSince >= 450
                && paperConfidence >= 0.55;
        // الورقة لازم تكون أفتح من اللي حواليها، وإلا مفيش إطار خالص
        paperLooksReal = PaperGate.paperOk(display, paperConfidence, 0.15, 0.58, 0.15)
                && PaperGate.brightnessOk(gray, sw, sh, r.corners);
        postDetectedQuad();
        if (!fastMode && !capturing && autoState != AutoState.COUNTDOWN
                && autoState != AutoState.COOLDOWN) {
            setStatus(quadStable
                    ? "تم التعرف على الورقة ✓ الإطار ملتصق بحوافها"
                    : paperConfidence >= 0.55
                    ? "تم التعرف على الورقة… ثبّتها لحظة"
                    : "شايف ورقة بس الثقة متوسطة — حسّن النور أو سطح غامق مطفي");
        }
    }

    /**
     * مستطيل محيط بالرباعي (كسور 0..1 في إحداثيات مستوى Y) مع هامش بسيط للداخل.
     * لو الرباعي مش سليم نرجع null → المقارنة على الكادر كله.
     */
    private static float[] rectOfCorners(float[] c) {
        if (c == null || c.length < 8) return null;
        float x0 = 1f, y0 = 1f, x1 = 0f, y1 = 0f;
        for (int i = 0; i < 4; i++) {
            float x = c[i * 2], y = c[i * 2 + 1];
            if (x < x0) x0 = x;
            if (x > x1) x1 = x;
            if (y < y0) y0 = y;
            if (y > y1) y1 = y;
        }
        // لازم يبقى فيه مساحة معقولة، وإلا نعتبره مش سليم
        if (x1 - x0 < 0.15f || y1 - y0 < 0.15f) return null;
        // هامش 4% للداخل عشان الحواف والظل حوالين الورقة
        float mx = (x1 - x0) * 0.04f, my = (y1 - y0) * 0.04f;
        return new float[]{Math.max(0f, x0 + mx), Math.max(0f, y0 + my),
                Math.min(1f, x1 - mx), Math.min(1f, y1 - my)};
    }

    /** تحويل كسور إطار الحساس إلى كسور العرض حسب دوران JPEG. */
    private float[] mapToDisplay(float[] corners) {
        int orientation = (sensorOrientation - displayDegrees + 360) % 360;
        float[] out = new float[8];
        for (int i = 0; i < 4; i++) {
            float x = corners[i * 2], y = corners[i * 2 + 1];
            float dx, dy;
            switch (orientation) {
                case 90:  dx = 1f - y; dy = x; break;
                case 180: dx = 1f - x; dy = 1f - y; break;
                case 270: dx = y; dy = 1f - x; break;
                default:  dx = x; dy = y; break;
            }
            out[i * 2] = dx;
            out[i * 2 + 1] = dy;
        }
        // إعادة ترتيب TL,TR,BR,BL بعد التدوير
        int start = 0;
        float best = Float.MAX_VALUE;
        for (int i = 0; i < 4; i++) {
            float sum = out[i * 2] + out[i * 2 + 1];
            if (sum < best) { best = sum; start = i; }
        }
        float[] ordered = new float[8];
        for (int i = 0; i < 4; i++) {
            int src = (start + i) % 4;
            ordered[i * 2] = out[src * 2];
            ordered[i * 2 + 1] = out[src * 2 + 1];
        }
        return ordered;
    }

    private void postDetectedQuad() {
        final float[] quad = smoothedQuad == null ? null : smoothedQuad.clone();
        final double conf = paperConfidence;
        final boolean stable = quadStable;
        uiHandler.post(new Runnable() {
            @Override public void run() {
                // في المسح السريع مفيش إطار ولا مغناطيس: ما نرسمش رباعي أصلاً
                boolean real = quad != null && paperLooksReal && !fastMode;
                overlay.detectedQuad = real ? quad : null;
                overlay.detectConfidence = conf;
                overlay.quadStable = stable && real;
                overlay.autoCapture = autoMode && fastMode;
                overlay.invalidate();
            }
        });
    }


    private static final int HS_COOLDOWN_MS = 500;
    private static final long HS_STABLE_MS = 320;

    private void handleMotion(double diff) {
        long now = System.currentTimeMillis();
        if (fastMode) {
            handleFast(diff, now);
            return;
        }
        switch (autoState) {
            case OFF:
                break;
            case WAIT_FIRST_STABLE:
            case SETTLING:
                if (diff > MOTION_THRESHOLD) {
                    stableSince = 0;
                    postOverlay(0f, null);
                    setStatus("في حركة… ثبّت الصفحة");
                } else if (diff < STABLE_THRESHOLD) {
                    if (stableSince == 0) stableSince = now;
                    float progress = Math.min(1f, (now - stableSince) / (float) STABLE_MS);
                    postOverlay(progress, null);
                    setStatus("الصفحة بتثبت…");
                    long stableMs = highSpeed ? HS_STABLE_MS : STABLE_MS;
                    if (now - stableSince >= stableMs) {
                        if (highSpeed || (paperConfidence >= 0.55 && quadStable)) {
                            autoState = AutoState.COUNTDOWN;
                            stateSince = now;
                            postOverlay(1f, "📸");
                            setStatus("تم التعرف على الورقة وثبتت! الالتقاط الآن…");
                        } else {
                            // لا التقاط تلقائي بدون تعرف واثق ورباعي مستقر
                            stableSince = now - STABLE_MS / 2;
                            postOverlay(0.5f, null);
                            setStatus(paperConfidence < 0.55
                                    ? "لسه مش متعرف على الورقة — " + paperReason
                                    : "اتعرفت على الورقة، ثبّتها لحظة…");
                        }
                    }
                } else {
                    stableSince = 0;
                    postOverlay(0.2f, null);
                }
                break;
            case COUNTDOWN:
                if (diff > MOTION_THRESHOLD) {
                    autoState = AutoState.SETTLING;
                    stableSince = 0;
                    postOverlay(0f, null);
                    setStatus("اتحركت الصفحة، هنستنى تثبت تاني");
                } else if (now - stateSince >= COUNTDOWN_MS) {
                    autoState = AutoState.COOLDOWN;
                    stateSince = now;
                    uiHandler.post(new Runnable() {
                        @Override public void run() { capturePage(); }
                    });
                }
                break;
            case COOLDOWN:
                if (highSpeed) {
                    PageSig.Decision d = PageSig.decide(sigAtCapture, sigNow,
                            inkAtCapture, inkNow, Store.hsThreshold(ScannerActivity.this));
                    boolean changed = d.newPage;
                    if (d.similar) similarFlag = true;
                    if (now - stateSince >= HS_COOLDOWN_MS && changed) {
                        autoState = AutoState.SETTLING;
                        stableSince = 0;
                        postOverlay(0f, null);
                        setStatus("صفحة جديدة… استنى تثبت");
                    }
                } else if (now - stateSince >= COOLDOWN_MS) {
                    autoState = AutoState.WAIT_MOTION;
                    postOverlay(0f, null);
                }
                break;
            case WAIT_MOTION:
                if (diff > MOTION_THRESHOLD) {
                    autoState = AutoState.SETTLING;
                    stableSince = 0;
                    setStatus("شفت قلب الصفحة… استنى تثبت");
                }
                break;
        }
    }

    /**
     * المسح السريع: أول فريم واثق → تصوير فوري؛ وبعدها قفل لحد ما الصفحة تتغيّر
     * (اختفاء الورقة أو تغيّر كبير في المحتوى)، وبعدها يلقط اللي بعدها تلقائيًا.
     */
    /**
     * آلة حالات التصوير:
     * WAIT_CHANGE (بعد لقطة) → لازم الفريم يتغيّر ≥ TURN_MAD، وأي فرق أقل = نفس الصفحة ومفيش تصوير.
     * WAIT_STABLE → فريمين متشابهين (< STABLE_MAD) + ثبات ≥ STABLE_MS + مفيش إيد (< 2% حركة).
     * بعد كده CAPTURE وترجع WAIT_CHANGE.
     */
    /** سرعة الالتقاط من الإعدادات: 0 سريع · 1 متوازن (افتراضي) · 2 هادي. */
    private void applyCaptureSpeed() {
        int lvl = 1;
        try { lvl = Store.prefs(this).getInt("captureSpeed", 1); } catch (Throwable ignored) {}
        if (lvl == 0) captureFsm.setProfile(500, 300, 300, 0.12f);
        else if (lvl == 2) captureFsm.setProfile(1500, 700, 600, 0.25f);
        else captureFsm.setProfile(900, 450, 400, 0.18f);
        Diag.log("capture", "speed=" + (lvl == 0 ? "fast" : lvl == 2 ? "calm" : "balanced")
                + " gap=" + captureFsm.gapMs() + " stable=" + captureFsm.stableNextMs()
                + " rearm=" + Math.round(captureFsm.rearmFrac() * 100) + "%");
    }

    private void handleFast(double diff, long now) {
        if (capturePaused) return;
        if (capturing || !captureAllowed) return;
        if (now - cameraOpenedAt < FAST_WARMUP_MS) return;
        // إعادة تسليح سريعة: الورقة اختفت من الكادر فريمين، أو الرباعي اتحرك أكتر من 9% من العرض
        if (paperRect == null) {
            noPaperFrames++;
            if (noPaperSince == 0) noPaperSince = now;
            // احتياطي فقط: لو مفيش ورق 3 ثواني ومفيش تغيير محتوى. (كان بيرجّع الحالة كل ثانية
            // فكان بيمنع أي لقطة جديدة لما الورقة تفضل في الكادر — وده حالته: ورقة مكان ورقة.)
            boolean noChange = captureFsm.lastContentDist < CaptureFsm.CONTENT_TURN;
            if (captureFsm.state() == CaptureFsm.WAIT_CHANGE && noChange
                    && now - noPaperSince >= 3000) {
                captureFsm.rearm("paper-gone-3s");
                Diag.log("capture", "rearm paper-gone-3s " + (now - noPaperSince) + "ms");
            }
        } else {
            noPaperFrames = 0;
            noPaperSince = 0;
            float[] cap = captureFsm.compareRect(null);
            if (cap != null) {
                double move = 0;
                for (int i = 0; i < 4; i++) {
                    move = Math.max(move, Math.abs(paperRect[i * 2] - cap[i * 2]));
                    move = Math.max(move, Math.abs(paperRect[i * 2 + 1] - cap[i * 2 + 1]));
                }
                if (move > captureFsm.rearmFrac() && captureFsm.state() == CaptureFsm.WAIT_CHANGE) {
                    captureFsm.rearm("quad-moved");
                    Diag.log("capture", "rearm quad-moved " + Math.round(move * 1000) / 10.0 + "%");
                }
            }
        }

        // فلتر الحدة: مفيش لقطة لإطار مشوّش (مع مهلة 1200 مللي عشان المسح ما يعلقش)
        double sharp = Sharp.laplacianVar(lastY, lastYw, lastYh, paperRect);
        boolean contentDiffers = captureFsm.lastContentDist >= CaptureFsm.CONTENT_TURN;
        if (!captureFsm.sharpOk(sharp, now) && !contentDiffers) {
            if (now - lastFsmLogAt >= 400) {
                lastFsmLogAt = now;
                Diag.log("fsm", "sharp wait sharp=" + Math.round(sharp * 10) / 10.0
                        + " best=" + captureFsm.bestFrameIndex());
            }
            return;
        }

        // المقارنة جوه منطقة الورقة نفسها (مش الكادر كله): حركة إيد أو ظل بره الورقة ما تتحسبش تغيير
        float[] rect = captureFsm.compareRect(paperRect);
        if (rect == null) rect = CENTER_RECT;   // الورقة مش مكتشفة → نقارن وسط الكادر (مش الخلفية)
        int[] grid = PageDiff.gridFine(lastY, lastYw, lastYh, rect);
        if (grid == null) grid = PageDiff.grid(lastY, lastYw, lastYh, rect);
        double[] profile = PageDiff.inkProfile(lastY, lastYw, lastYh, rect);
        int prevState = captureFsm.state();
        int prevChange = captureFsm.changeFrames();
        int verdict = captureFsm.step(grid, lastMotionFrac, profile, now);
        // تشخيص: قرار الـFSM كل 500 مللي أو عند تغيّر الحالة (مش كل فريم)
        boolean stateChanged = captureFsm.state() != prevState;
        boolean changeFrame = captureFsm.changeFrames() != prevChange;
        if (stateChanged || changeFrame || verdict == CaptureFsm.CAPTURE || now - lastFsmLogAt >= 1000) {
            lastFsmLogAt = now;
            boolean byContent = captureFsm.lastContentDist >= CaptureFsm.CONTENT_TURN;
            boolean newPage = captureFsm.lastMad >= CaptureFsm.TURN_MAD || byContent;
            Diag.log("fsm", "state=" + (captureFsm.state() == CaptureFsm.WAIT_CHANGE ? "WAIT_CHANGE" : "WAIT_STABLE")
                    + " change=" + (newPage ? "yes" : "no")
                    + " mad=" + Math.round(captureFsm.lastMad * 100) / 100.0
                    + " content=" + Math.round(captureFsm.lastContentDist * 1000) / 1000.0
                    + " motion=" + Math.round(lastMotionFrac * 1000) / 1000.0
                    + " area=" + (rect == null ? "full" : "paper")
                    + " changeFrames=" + captureFsm.changeFrames()
                    + " by=" + (byContent ? "content" : "frame")
                    + " reason=" + captureFsm.lastReason
                    + " verdict=" + verdict);
        }
        // حلقة «جاري المسح» بتتحرك على مدة الثبات الفعلية
        if (verdict != CaptureFsm.CAPTURE) {
            postOverlay(captureFsm.stableProgress(now), null);
        }
        // تحذير: مفيش لقطة تلقائية من 5 ثواني والفريم ثابت
        if (verdict != CaptureFsm.CAPTURE) {
            if (lastMotionFrac < CaptureFsm.MOTION_MAX_FRAC && captureFsm.lastMad < CaptureFsm.STABLE_MAD) {
                if (idleStillSince == 0) idleStillSince = now;
                if (now - idleStillSince > 5000 && now - lastIdleWarnAt > 5000) {
                    lastIdleWarnAt = now;
                    Diag.log("idle", "فريم ثابت 5 ثواني بدون لقطة — state="
                            + (captureFsm.state() == CaptureFsm.WAIT_CHANGE ? "WAIT_CHANGE" : "WAIT_STABLE")
                            + " content=" + Math.round(captureFsm.lastContentDist * 1000) / 1000.0
                            + " mad=" + Math.round(captureFsm.lastMad * 100) / 100.0);
                }
            } else {
                idleStillSince = 0;
            }
            return;
        }
        idleStillSince = 0;
        // منع التكرار بالهاش (طبقة تانية فوق SAME_MAD)
        // (الحارس الإجباري تحت بيشتغل قبل الهاش لو المحتوى مختلف من مدة)
        // حارس: صفحة محتواها مختلف عن آخر لقطة ومفيش تصوير من 4 ثواني → التقط فورًا
        if (contentDiffers && lastCaptureAtWall != 0 && now - lastCaptureAtWall >= 4000) {
            Diag.log("capture", "force: مفيش لقطة " + (now - lastCaptureAtWall) + "ms والمحتوى مختلف ("
                    + Math.round(captureFsm.lastContentDist * 100) / 100.0 + ") — تصوير إجباري");
            lastCaptureAtWall = now;
            setStatus("تصوير…");
            uiHandler.post(new Runnable() {
                @Override public void run() { capturePage(); }
            });
            captureFsm.rearm("forced");
            return;
        }
        long hash = Sharp.aHash(lastY, lastYw, lastYh, rect);
        float cx = rect == null ? 0.5f : (rect[0] + rect[2]) / 2f;
        float cy = rect == null ? 0.5f : (rect[1] + rect[3]) / 2f;
        float area = rect == null ? 1f : (rect[2] - rect[0]) * (rect[3] - rect[1]);
        // الهاش بيمنع التكرار، بس ممنوع يمنع صفحة محتواها اتغيّر فعلاً (كان بيقفل الالتقاط تمامًا)
        boolean contentChanged = captureFsm.lastContentDist >= CaptureFsm.CONTENT_TURN;
        // تشخيص كل محاولة لقطة: الفرق والمحتوى والهاش والسبب
        Diag.log("capture", "attempt: mad=" + Math.round(captureFsm.lastMad * 10) / 10.0
                + " (عتبة " + CaptureFsm.TURN_MAD + ")"
                + " content=" + Math.round(captureFsm.lastContentDist * 100) / 100.0
                + " reason=" + captureFsm.lastReason
                + " savedPages=" + savedPagesCount());
        if (contentChanged && captureFsm.duplicate(hash, cx, cy, area)) {
            Diag.log("capture", "hash-ignored: المحتوى اتغيّر (" + Math.round(captureFsm.lastContentDist * 100) / 100.0
                    + ") — لقطة مسموحة، الورقة جديدة");
        } else if (captureFsm.duplicate(hash, cx, cy, area)) {
            int rejects = captureFsm.hashRejects() + 1;
            Diag.log("capture", "hashReject #" + rejects + " ham=" + captureFsm.lastHashHam + " center=" + Math.round(cx * 100) / 100.0
                    + "," + Math.round(cy * 100) / 100.0 + " area=" + Math.round(area * 100) / 100.0
                    + " state=WAIT_CHANGE waiting=page-change savedPages=" + savedPagesCount());
            captureFsm.holdAfterReject();   // مش بيلقط تاني غير لما الورقة تتغيّر فعلاً
            if (rejects == 3) {
                Diag.log("capture", "stall: 3 rejects — الورقة دي متصوّرة قبل كده، مستني تقليب"
                        + " pages=" + savedPagesCount());
                setStatus("الصفحة دي متصوّرة قبل كده — قلّب الورقة أو دوس التصوير");
            }
            return;
        }
        captureFsm.remember(hash, cx, cy, area);
        lastCaptureAtWall = now;
        captureFsm.setCaptureRect(rect);
        Diag.log("capture", "auto# " + (captureFsm.captures())
                + " sharp=" + Math.round(captureFsm.lastSharpness * 10) / 10.0
                + " bestFrame=" + captureFsm.bestFrameIndex()
                + " area=" + (rect == null ? "full" : "paper")
                + " content=" + Math.round(captureFsm.lastContentDist * 1000) / 1000.0);
        postOverlay(1f, "📸");
        setStatus("اتصورت ✓");
        uiHandler.post(new Runnable() {
            @Override public void run() { capturePage(); }
        });
    }

    /** تحديث شيب «جارٍ المعالجة» — بيتنادى على الـmain thread بس. */
    private void updateProcUi() {
        if (procText == null) return;
        // إحنا بنقفل وبنعرض تقدّم التسجيل — الشارة دي تفضل تحت أمر مسار الإغلاق
        if (closingWait) { showSavingBadge(closingSaved); return; }
        if (procBusy <= 0) {
            procText.setText("");
            procText.setVisibility(View.GONE);
        } else {
            procText.setText("جارٍ المعالجة " + procBusy);
            procText.setVisibility(View.VISIBLE);
        }
    }

    private void postOverlay(final float stability, final String center) {
        uiHandler.post(new Runnable() {
            @Override public void run() {
                overlay.stability = stability;
                overlay.centerText = center;
                overlay.invalidate();
            }
        });
    }
}
