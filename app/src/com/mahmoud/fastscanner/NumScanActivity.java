package com.mahmoud.fastscanner;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.ImageFormat;
import android.graphics.SurfaceTexture;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.Image;
import android.media.ImageReader;
import android.media.ToneGenerator;
import android.media.AudioManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Vibrator;
import android.util.Size;
import android.view.Gravity;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.google.android.gms.tasks.OnFailureListener;
import com.google.android.gms.tasks.OnSuccessListener;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.Text;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.latin.TextRecognizerOptions;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.util.List;

/**
 * «امسح رقم القرار» — كاميرا بتقرا الأرقام لايف (زي قارئ UPA).
 * نفس الرقم في 3 إطارات متتالية → هزة + صوت → الرقم يرجع للمكان اللي طلبه.
 */
public class NumScanActivity extends Activity {
    private int themeSeen;

    public static final String EXTRA_NUMBER = "number";

    private TextureView preview;
    private TextView live;
    private TextView bigNum;
    private CameraDevice camera;
    private CameraCaptureSession session;
    private ImageReader reader;
    private HandlerThread bgThread;
    private Handler bg;
    private String cameraId;
    private int sensorOrientation = 90;

    private volatile boolean busy = false;
    private long lastFrameAt = 0;
    private String stable = "";
    private int stableCount = 0;
    private boolean done = false;
    private ToneGenerator tone;

    @Override protected void onResume() {
        super.onResume();
        // الثيم اتغيّر واحنا في الخلفية؟ نعيد بناء الشاشة عشان الألوان تبقى صح
        if (themeSeen != 0 && themeSeen != Ui.themeStamp) { themeSeen = Ui.themeStamp; recreate(); return; }
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        try { Ui.applyTheme(this); } catch (Throwable ignored) {}
        Ui.lockLtr(this);
        themeSeen = Ui.themeStamp;
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.CAMERA}, 7001);
        }
        buildUi();
        try { tone = new ToneGenerator(AudioManager.STREAM_NOTIFICATION, 80); } catch (Throwable ignored) {}
    }

    private void buildUi() {
        LinearLayout root = Ui.column(this);
        root.setBackgroundColor(0xFF000000);

        LinearLayout top = Ui.row(this);
        top.setBackgroundColor(0xCC0A1120);
        top.setPadding(Ui.dp(this, 8), Ui.dp(this, 6), Ui.dp(this, 8), Ui.dp(this, 6));
        ImageView back = Icons.button(this, Icons.CLOSE, 0xFFFFFFFF, new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });
        top.addView(back);
        top.addView(Ui.text(this, "امسح رقم القرار", 15, 0xFFFFFFFF, true), Ui.weight(1f));
        root.addView(top);

        preview = new TextureView(this);
        root.addView(preview, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout readBox = Ui.column(this);
        readBox.setBackgroundColor(0xF00A1120);
        readBox.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 14));
        bigNum = Ui.text(this, "— — —", 30, 0xFFFFFFFF, true);
        bigNum.setGravity(Gravity.CENTER);
        readBox.addView(bigNum);
        live = Ui.muted(this, "وجّه الكاميرا على رقم القرار…", 11);
        live.setGravity(Gravity.CENTER);
        live.setTextColor(0xFFB9C6C2);
        live.setPadding(0, Ui.dp(this, 4), 0, 0);
        readBox.addView(live);
        root.addView(readBox);

        setContentView(root);

        preview.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override public void onSurfaceTextureAvailable(SurfaceTexture st, int w, int h) { openCamera(); }
            @Override public void onSurfaceTextureSizeChanged(SurfaceTexture st, int w, int h) { }
            @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture st) { return true; }
            @Override public void onSurfaceTextureUpdated(SurfaceTexture st) { }
        });
    }

    @Override public void onRequestPermissionsResult(int req, String[] p, int[] r) {
        super.onRequestPermissionsResult(req, p, r);
        if (req == 7001) {
            if (r.length > 0 && r[0] == PackageManager.PERMISSION_GRANTED) openCamera();
            else { toast("من غير صلاحية الكاميرا مش هينفع أقرا"); finish(); }
        }
    }

    private void openCamera() {
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) return;
        if (preview == null || !preview.isAvailable()) return;
        bgThread = new HandlerThread("numscan");
        bgThread.start();
        bg = new Handler(bgThread.getLooper());
        try {
            CameraManager cm = (CameraManager) getSystemService(Context.CAMERA_SERVICE);
            for (String id : cm.getCameraIdList()) {
                CameraCharacteristics ch = cm.getCameraCharacteristics(id);
                Integer face = ch.get(CameraCharacteristics.LENS_FACING);
                if (face != null && face == CameraCharacteristics.LENS_FACING_BACK) { cameraId = id; break; }
            }
            if (cameraId == null) cameraId = cm.getCameraIdList()[0];
            CameraCharacteristics ch = cm.getCameraCharacteristics(cameraId);
            Integer so = ch.get(CameraCharacteristics.SENSOR_ORIENTATION);
            sensorOrientation = so == null ? 90 : so;

            StreamConfigurationMap map = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            Size pick = null;
            if (map != null) {
                for (Size s : map.getOutputSizes(ImageFormat.YUV_420_888)) {
                    if (s.getWidth() <= 1600 && s.getHeight() <= 1200
                            && (pick == null || s.getWidth() * s.getHeight() > pick.getWidth() * pick.getHeight())) pick = s;
                }
            }
            if (pick == null) pick = new Size(1280, 720);

            reader = ImageReader.newInstance(pick.getWidth(), pick.getHeight(), ImageFormat.YUV_420_888, 2);
            reader.setOnImageAvailableListener(new ImageReader.OnImageAvailableListener() {
                @Override public void onImageAvailable(ImageReader r) { onFrame(r); }
            }, bg);

            cm.openCamera(cameraId, new CameraDevice.StateCallback() {
                @Override public void onOpened(CameraDevice dev) { camera = dev; startPreview(); }
                @Override public void onDisconnected(CameraDevice dev) { dev.close(); camera = null; }
                @Override public void onError(CameraDevice dev, int code) {
                    dev.close();
                    camera = null;
                    toast("تعذر فتح الكاميرا (" + code + ")");
                }
            }, bg);
        } catch (Throwable t) {
            Diag.log("numscan", "open fail " + t);
            toast("تعذر فتح الكاميرا");
        }
    }

    private void startPreview() {
        try {
            SurfaceTexture st = preview.getSurfaceTexture();
            if (st == null) return;
            st.setDefaultBufferSize(1280, 720);
            Surface surf = new Surface(st);
            final CaptureRequest.Builder b = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
            b.addTarget(surf);
            b.addTarget(reader.getSurface());
            b.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
            camera.createCaptureSession(java.util.Arrays.asList(surf, reader.getSurface()),
                    new CameraCaptureSession.StateCallback() {
                        @Override public void onConfigured(CameraCaptureSession s) {
                            session = s;
                            try { s.setRepeatingRequest(b.build(), null, bg); } catch (Throwable ignored) {}
                        }
                        @Override public void onConfigureFailed(CameraCaptureSession s) { toast("تعذر تشغيل المعاينة"); }
                    }, bg);
        } catch (Throwable t) {
            Diag.log("numscan", "preview fail " + t);
        }
    }

    // ---------------- قراءة الإطارات ----------------

    private void onFrame(ImageReader r) {
        Image img = null;
        try {
            img = r.acquireLatestImage();
            if (img == null) return;
            long now = System.currentTimeMillis();
            if (busy || done || now - lastFrameAt < 260) { img.close(); return; }
            lastFrameAt = now;
            busy = true;
            byte[] nv21 = toNv21(img);
            int w = img.getWidth(), h = img.getHeight();
            img.close();
            img = null;
            if (nv21 == null) { busy = false; return; }

            android.graphics.YuvImage yuv = new android.graphics.YuvImage(nv21, ImageFormat.NV21, w, h, null);
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            yuv.compressToJpeg(new android.graphics.Rect(0, 0, w, h), 65, bos);
            byte[] jpg = bos.toByteArray();
            Bitmap bmp = BitmapFactory.decodeByteArray(jpg, 0, jpg.length);
            if (bmp == null) { busy = false; return; }

            int rotation = (sensorOrientation - displayRotation() + 360) % 360;
            InputImage in = InputImage.fromBitmap(bmp, rotation);
            TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
                    .process(in)
                    .addOnSuccessListener(new OnSuccessListener<Text>() {
                        @Override public void onSuccess(Text text) { onText(text.getText()); busy = false; }
                    })
                    .addOnFailureListener(new OnFailureListener() {
                        @Override public void onFailure(Exception e) { busy = false; }
                    });
        } catch (Throwable t) {
            busy = false;
            if (img != null) { try { img.close(); } catch (Throwable ignored) {} }
        }
    }

    private int displayRotation() {
        try {
            int rot = getWindowManager().getDefaultDisplay().getRotation();
            switch (rot) {
                case Surface.ROTATION_90: return 90;
                case Surface.ROTATION_180: return 180;
                case Surface.ROTATION_270: return 270;
                default: return 0;
            }
        } catch (Throwable t) { return 0; }
    }

    private static byte[] toNv21(Image img) {
        try {
            int w = img.getWidth(), h = img.getHeight();
            Image.Plane[] planes = img.getPlanes();
            ByteBuffer yb = planes[0].getBuffer();
            int ySize = yb.remaining();
            byte[] out = new byte[ySize + w * h / 2];
            yb.get(out, 0, ySize);
            ByteBuffer u = planes[1].getBuffer();
            ByteBuffer v = planes[2].getBuffer();
            int uvSize = w * h / 4;
            int pos = ySize;
            for (int i = 0; i < uvSize; i++) {
                out[pos++] = v.get(i);
                out[pos++] = u.get(i);
            }
            return out;
        } catch (Throwable t) {
            return null;
        }
    }

    private void onText(String raw) {
        if (done) return;
        String text = NumPick.normalizeDigits(raw);
        String found = NumPick.decisionFromText(text);
        if (found.isEmpty()) {
            List<String> c = NumPick.candidates(text);
            found = c.isEmpty() ? "" : c.get(0);
        }
        if (found.isEmpty()) {
            runOnUiThread(new Runnable() {
                @Override public void run() {
                    live.setText("مش شايف رقم قرار — قرّب الكاميرا على الرقم");
                }
            });
            return;
        }
        final String f = found;
        if (f.equals(stable)) stableCount++;
        else { stable = f; stableCount = 1; }
        final int n = stableCount;
        final float conf = NumPick.confidence(f);
        final boolean enough = conf >= 0.85f && stableCount >= 1;
        runOnUiThread(new Runnable() {
            @Override public void run() {
                bigNum.setText(f);
                live.setText(enough
                        ? "ثقة " + Math.round(conf * 100) + "% — تمام"
                        : Math.min(n, 3) + " من 3 قراءات متطابقة — ثبّت الورقة");
            }
        });
        if (enough || stableCount >= 3) {
            done = true;
            beep();
            Diag.log("numscan", "قرار من الكاميرا: " + f + " conf=" + conf + " frames=" + stableCount);
            Intent out = new Intent();
            out.putExtra(EXTRA_NUMBER, f);
            setResult(RESULT_OK, out);
            finish();
        }
    }

    private void beep() {
        try { if (tone != null) tone.startTone(ToneGenerator.TONE_PROP_BEEP, 120); } catch (Throwable ignored) {}
        try {
            Vibrator v = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
            if (v != null) v.vibrate(60);
        } catch (Throwable ignored) {}
    }

    private void toast(String s) {
        android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_SHORT).show();
    }

    @Override protected void onPause() {
        super.onPause();
        closeCamera();
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        closeCamera();
        try { if (tone != null) tone.release(); } catch (Throwable ignored) {}
        if (bgThread != null) { try { bgThread.quitSafely(); } catch (Throwable ignored) {} }
    }

    private void closeCamera() {
        try { if (session != null) session.close(); } catch (Throwable ignored) {}
        session = null;
        try { if (camera != null) camera.close(); } catch (Throwable ignored) {}
        camera = null;
        try { if (reader != null) reader.close(); } catch (Throwable ignored) {}
        reader = null;
    }
}
