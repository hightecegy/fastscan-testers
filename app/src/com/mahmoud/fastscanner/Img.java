package com.mahmoud.fastscanner;

import android.graphics.Bitmap;
import android.media.ExifInterface;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Matrix;
import android.graphics.Paint;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;

/** معالجة صور على الجهاز: فلاتر مستندات، منظور، تدوير، حفظ. */
final class Img {
    static final int FILTER_NONE = Filters.ORIGINAL;
    static final int FILTER_LIGHTEN = Filters.LIGHTEN;
    static final int FILTER_ENHANCE = Filters.ENHANCE;
    static final int FILTER_MAGIC = Filters.MAGIC;
    static final int FILTER_NOSHADOW = Filters.NOSHADOW;
    static final int FILTER_BW = Filters.BW;
    static final int FILTER_ECO = Filters.ECO;
    static final int FILTER_GRAY = Filters.GRAY;
    static final int FILTER_WHITEN = Filters.MAGIC;
    static final String[] FILTER_NAMES = Filters.NAMES;

    private Img() {}

    /** نسخة خفيفة للمصغرات: RGB_565 = نص الذاكرة. */
    static Bitmap loadScaledLow(File f, int maxDim) {
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(f.getAbsolutePath(), o);
            int sample = 1;
            while (Math.max(o.outWidth, o.outHeight) / (sample * 2) >= maxDim) sample *= 2;
            o.inJustDecodeBounds = false;
            o.inSampleSize = sample;
            o.inPreferredConfig = Bitmap.Config.RGB_565;
            Bitmap b = BitmapFactory.decodeFile(f.getAbsolutePath(), o);
            if (b == null) return null;
            int max = Math.max(b.getWidth(), b.getHeight());
            if (max > maxDim) {
                float s = (float) maxDim / max;
                Bitmap scaled = Bitmap.createScaledBitmap(b,
                        Math.max(1, Math.round(b.getWidth() * s)),
                        Math.max(1, Math.round(b.getHeight() * s)), true);
                if (scaled != b) b.recycle();
                b = scaled;
            }
            return b;
        } catch (Throwable t) {
            return null;
        }
    }

    static Bitmap loadScaled(File f, int maxDim) {
        if (maxDim > 3250) maxDim = 3250;
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(f.getAbsolutePath(), o);
        int sample = 1;
        while (Math.max(o.outWidth, o.outHeight) / (sample * 2) >= maxDim) sample *= 2;
        o.inJustDecodeBounds = false;
        o.inSampleSize = sample;
        Bitmap b = BitmapFactory.decodeFile(f.getAbsolutePath(), o);
        if (b == null) return null;
        int max = Math.max(b.getWidth(), b.getHeight());
        if (max > maxDim) {
            float s = (float) maxDim / max;
            Bitmap scaled = Bitmap.createScaledBitmap(b,
                    Math.max(1, Math.round(b.getWidth() * s)),
                    Math.max(1, Math.round(b.getHeight() * s)), true);
            if (scaled != b) b.recycle();
            b = scaled;
        }
        return b;
    }

    static Bitmap decodeBytes(byte[] data, int maxDim) {
        if (maxDim > 3250) maxDim = 3250;   // سقف 1.25×2600 قبل فك الترميز
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(data, 0, data.length, o);
        int sample = 1;
        while (Math.max(o.outWidth, o.outHeight) / (sample * 2) >= maxDim) sample *= 2;
        o.inJustDecodeBounds = false;
        o.inSampleSize = sample;
        Bitmap b = BitmapFactory.decodeByteArray(data, 0, data.length, o);
        return capSize(b, 3250);
    }

    /**
     * صفحة فاضية؟ عيّنة شبكية 48×48؛ بنعتبرها فاضية لو ≥99.5% من البكسلات
     * قريبة من الأبيض (فرق ≤6). ده حارس ضد تسليم صفحة بيضاء.
     */
    static boolean isBlank(Bitmap b) {
        if (b == null) return true;
        int w = b.getWidth(), h = b.getHeight();
        if (w < 8 || h < 8) return true;
        int stepX = Math.max(1, w / 48), stepY = Math.max(1, h / 48);
        int total = 0, white = 0;
        for (int y = 0; y < h; y += stepY) {
            for (int x = 0; x < w; x += stepX) {
                int p = b.getPixel(x, y);
                int r = (p >> 16) & 0xFF, g = (p >> 8) & 0xFF, bl = p & 0xFF;
                if (r >= 249 && g >= 249 && bl >= 249) white++;
                total++;
            }
        }
        return total > 0 && white >= total * 0.995f;
    }

    /**
     * قص شريط غامق عريض من الحواف (ترابيزة/جسم غامق حوالين الورقة) بعد القص.
     * لكل حافة: ننزل لجوه بخطوات 1% طالما الشريط أغمق من باطن الصفحة بـ35%+
     * وتباينه منخفض جدًا (سطح مصمت مش محتوى). سقف 8% لكل حافة، وبنحافظ على 60% من الصورة.
     */
    static Bitmap trimWideDarkBorder(Bitmap src) {
        if (src == null) return null;
        int w = src.getWidth(), h = src.getHeight();
        if (w < 200 || h < 200) return src;
        int sw = 96, sh = Math.max(24, Math.round(96f * h / w));
        int[] px = new int[sw * sh];
        Bitmap small = Bitmap.createScaledBitmap(src, sw, sh, true);
        if (small == null) return src;
        small.getPixels(px, 0, sw, 0, 0, sw, sh);
        if (small != src) small.recycle();
        int[] lum = new int[sw * sh];
        for (int i = 0; i < px.length; i++) {
            int q = px[i];
            lum[i] = (int) (0.299f * ((q >> 16) & 0xFF) + 0.587f * ((q >> 8) & 0xFF) + 0.114f * (q & 0xFF));
        }
        // باطن الصفحة: وسط 50%
        int ix0 = sw / 4, ix1 = sw - sw / 4, iy0 = sh / 4, iy1 = sh - sh / 4;
        long sum = 0;
        int cnt = 0;
        for (int y = iy0; y < iy1; y++) {
            for (int x = ix0; x < ix1; x++) { sum += lum[y * sw + x]; cnt++; }
        }
        if (cnt == 0) return src;
        int interior = (int) (sum / cnt);
        if (interior < 60) return src;      // صفحة غامقة أصلاً → مفيش قص
        int thr = (int) (interior * 0.65f);
        int maxStep = Math.max(1, Math.round(0.08f * Math.min(sw, sh)));
        int top = 0, bottom = sh - 1, left = 0, right = sw - 1;
        // أعلى/أسفل
        for (int k = 0; k < maxStep; k++) {
            if (!bandDark(lum, sw, sh, top, true)) break;
            top++;
        }
        for (int k = 0; k < maxStep; k++) {
            if (!bandDark(lum, sw, sh, bottom, true)) break;
            bottom--;
        }
        for (int k = 0; k < maxStep; k++) {
            if (!bandDark(lum, sw, sh, left, false)) break;
            left++;
        }
        for (int k = 0; k < maxStep; k++) {
            if (!bandDark(lum, sw, sh, right, false)) break;
            right--;
        }
        if ((right - left) < sw * 0.6f || (bottom - top) < sh * 0.6f) return src;
        if (top == 0 && bottom == sh - 1 && left == 0 && right == sw - 1) return src;
        float fx0 = left / (float) sw, fx1 = (right + 1) / (float) sw;
        float fy0 = top / (float) sh, fy1 = (bottom + 1) / (float) sh;
        return cropFractions(src, fx0, fy0, fx1, fy1);
    }

    /** شريط الحافة غامق ومصمت؟ (متوسط < 65% من الباطن وتباين منخفض) */
    private static boolean bandDark(int[] lum, int sw, int sh, int pos, boolean horizontal) {
        int along = horizontal ? sw : sh;
        long sum = 0, sum2 = 0;
        int n = 0;
        for (int t = 0; t < along; t++) {
            int v = horizontal ? lum[pos * sw + t] : lum[t * sw + pos];
            sum += v;
            sum2 += (long) v * v;
            n++;
        }
        if (n == 0) return false;
        double mean = sum / (double) n;
        double var = Math.max(0, sum2 / (double) n - mean * mean);
        double sd = Math.sqrt(var);
        return sd < 18 && mean < 140;
    }

    /** سقف أبعاد بعد الفك (inSampleSize بينزل لنص القيمة فبيكبر شوية). */
    static Bitmap capSize(Bitmap b, int maxDim) {
        if (b == null) return null;
        int max = Math.max(b.getWidth(), b.getHeight());
        if (max <= maxDim) return b;
        float sc = (float) maxDim / max;
        Bitmap out = Bitmap.createScaledBitmap(b,
                Math.max(1, Math.round(b.getWidth() * sc)),
                Math.max(1, Math.round(b.getHeight() * sc)), true);
        if (out != b) b.recycle();
        return out;
    }

    static void writeBytes(File f, byte[] data) throws IOException {
        File dir = f.getParentFile();
        if (dir != null && !dir.exists()) dir.mkdirs();
        try (FileOutputStream out = new FileOutputStream(f)) {
            out.write(data);
            out.flush();
        }
    }

    static byte[] readBytes(File f) throws IOException {
        long len = f.length();
        if (len <= 0 || len > 40L * 1024 * 1024) throw new IOException("حجم ملف غير متوقع");
        byte[] data = new byte[(int) len];
        try (FileInputStream in = new FileInputStream(f)) {
            int off = 0;
            while (off < data.length) {
                int n = in.read(data, off, data.length - off);
                if (n <= 0) break;
                off += n;
            }
            if (off != data.length) throw new IOException("قراءة ناقصة");
        }
        return data;
    }

    static void copyFile(File src, File dst) throws IOException {
        File dir = dst.getParentFile();
        if (dir != null && !dir.exists()) dir.mkdirs();
        try (FileInputStream in = new FileInputStream(src);
             FileOutputStream out = new FileOutputStream(dst)) {
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        }
    }

    private static final Object SAVE_LOCK = new Object();

    static boolean saveJpeg(Bitmap b, File f, int quality) {
        if (b == null || f == null || b.isRecycled()) {
            Diag.log("img", "save skip: bitmap=" + (b == null ? "null" : (b.isRecycled() ? "recycled" : "ok"))
                    + " file=" + (f == null ? "null" : f.getAbsolutePath()));
            return false;
        }
        // كتابة واحدة في نفس الوقت: التجهيز التلقائي والكاميرا بيكتبوا في نفس الوقت
        synchronized (SAVE_LOCK) {
            for (int attempt = 0; attempt < 2; attempt++) {
                try {
                    File dir = f.getParentFile();
                    if (dir != null && !dir.exists()) dir.mkdirs();
                    try (FileOutputStream out = new FileOutputStream(f)) {
                        boolean ok = b.compress(Bitmap.CompressFormat.JPEG, quality, out);
                        if (!ok) Diag.log("img", "compress=false " + f.getAbsolutePath());
                        return ok;
                    }
                } catch (Throwable t) {
                    Diag.log("img", "save fail#" + (attempt + 1) + " " + f.getAbsolutePath() + " :: " + t);
                    try { Thread.sleep(60); } catch (Throwable ignored) {}
                }
            }
            return false;
        }
    }

    /** مساحة فاضية على المسار ده بالميجا — أو -1 لو مش معروف. */
    static long freeMb(File f) {
        try {
            android.os.StatFs st = new android.os.StatFs(f.getAbsolutePath());
            return st.getAvailableBytes() / (1024L * 1024L);
        } catch (Throwable t) { return -1; }
    }

    static Bitmap rotate(Bitmap src, int degrees) {
        if (degrees % 360 == 0) return src;
        Matrix m = new Matrix();
        m.postRotate(degrees);
        Bitmap out = Bitmap.createBitmap(src, 0, 0, src.getWidth(), src.getHeight(), m, true);
        if (out != src) src.recycle();
        return out;
    }

    /** قص مستطيل بكسور من الصورة. */
    static Bitmap cropFractions(Bitmap src, float l, float t, float r, float b) {
        int x = clamp(Math.round(l * src.getWidth()), 0, src.getWidth() - 2);
        int y = clamp(Math.round(t * src.getHeight()), 0, src.getHeight() - 2);
        int w = clamp(Math.round((r - l) * src.getWidth()), 2, src.getWidth() - x);
        int h = clamp(Math.round((b - t) * src.getHeight()), 2, src.getHeight() - y);
        Bitmap out = Bitmap.createBitmap(src, x, y, w, h);
        if (out != src) src.recycle();
        return out;
    }

    /** تصحيح منظور: corners = 8 قيم (x,y) × 4 بترتيب TL,TR,BR,BL بالبكسل. */

    /** يطبّق زاوية EXIF على صورة مفكوكة (فك الترميز مبيطبقهاش لوحده). */
    static Bitmap applyExifRotation(byte[] jpeg, Bitmap bmp) {
        if (bmp == null) return null;
        int deg = 0;
        try {
            ExifInterface ex = new ExifInterface(new java.io.ByteArrayInputStream(jpeg));
            int o = ex.getAttributeInt(ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL);
            if (o == ExifInterface.ORIENTATION_ROTATE_90) deg = 90;
            else if (o == ExifInterface.ORIENTATION_ROTATE_180) deg = 180;
            else if (o == ExifInterface.ORIENTATION_ROTATE_270) deg = 270;
        } catch (Throwable ignored) {
        }
        if (deg == 0) return bmp;
        Matrix m = new Matrix();
        m.postRotate(deg);
        Bitmap out = Bitmap.createBitmap(bmp, 0, 0, bmp.getWidth(), bmp.getHeight(), m, true);
        if (out != bmp) bmp.recycle();
        return out;
    }


    /**
     * يقصّ شريطًا داكنًا رفيعًا على حواف الصفحة بعد تصحيح المنظور
     * (ظل الورقة أو خلفية الترابيزة). الحد الأقصى 2% من كل جهة،
     * ولا يقصّ إلا لو الحافة أغمق بوضوح من داخل الصفحة.
     */
    /** قص الهوامش الفاضية بعد القص: بيرجع الصفحة للمحتوى + هامش ١٫٥٪. */
    /** حدود الورق كنِسَب من الصورة (0..1) — بتُستخدم للقص الأساسي. */
    static float[] paperBoundsFractions(Bitmap src) {
        try {
            int w = src.getWidth(), h = src.getHeight();
            if (w < 160 || h < 160) return new float[]{0f, 0f, 1f, 1f};
            int step = Math.max(1, Math.max(w, h) / 800);
            int sw = w / step, sh = h / step;
            if (sw < 60 || sh < 60) return new float[]{0f, 0f, 1f, 1f};
            int[] px = new int[sw * sh];
            Bitmap small = Bitmap.createScaledBitmap(src, sw, sh, true);
            small.getPixels(px, 0, sw, 0, 0, sw, sh);
            if (small != src) small.recycle();
            int[] b = Deskew.paperBounds(px, sw, sh);
            return new float[]{b[0] / (float) sw, b[1] / (float) sh,
                    (b[2] + 1) / (float) sw, (b[3] + 1) / (float) sh};
        } catch (Throwable t) {
            return new float[]{0f, 0f, 1f, 1f};
        }
    }

    /** لف 90° مع عقارب الساعة. */
    static Bitmap rotate90(Bitmap src) {
        try {
            Matrix m = new Matrix();
            m.postRotate(90);
            Bitmap out = Bitmap.createBitmap(src, 0, 0, src.getWidth(), src.getHeight(), m, true);
            if (out != src) src.recycle();
            return out;
        } catch (Throwable t) {
            return src;
        }
    }

    /**
     * قص الصفحة على مستطيل الورق المائل (minAreaRect): نلف الصورة بزاوية الورق
     * على لوحة موسّعة، وبعدين نقص على حدود الورق — كده مفيش مثلثات ترابيزة في الأركان.
     */
    static Bitmap cropToPaperRect(Bitmap src) {
        try {
            int w = src.getWidth(), h = src.getHeight();
            if (w < 160 || h < 160) return src;
            int sw = Math.min(700, w), sh = Math.max(60, Math.round(h * sw / (float) w));
            int[] small = new int[sw * sh];
            Bitmap sb = Bitmap.createScaledBitmap(src, sw, sh, true);
            sb.getPixels(small, 0, sw, 0, 0, sw, sh);
            if (sb != src) sb.recycle();
            double ang = Deskew.paperRectAngle(small, sw, sh);
            boolean[] mask = Deskew.paperMask(small, sw, sh);
            int[] dims = new int[2];
            int[] rotImg = small;
            int[] rotDims = new int[]{sw, sh};
            boolean[] rotMask = mask;
            if (Math.abs(ang) >= 0.5) {
                rotImg = Deskew.rotate(small, sw, sh, -ang, dims);
                rotMask = Deskew.rotateMask(mask, sw, sh, -ang, dims);
                rotDims[0] = dims[0];
                rotDims[1] = dims[1];
            }
            int[] b = Deskew.maskBounds(rotMask, rotDims[0], rotDims[1]);
            // لو الورق محاذي خلاص، نقص على الصورة الأصلية مباشرة (من غير إعادة ترميز)
            if (Math.abs(ang) < 0.5) {
                return cropFractions(src, b[0] / (float) sw, b[1] / (float) sh,
                        (b[2] + 1) / (float) sw, (b[3] + 1) / (float) sh);
            }
            // نلف الصورة الكاملة بنفس الزاوية ونقص على نفس النِسَب
            int[] full = new int[w * h];
            src.getPixels(full, 0, w, 0, 0, w, h);
            int[] fd = new int[2];
            int[] rotFull = Deskew.rotate(full, w, h, -ang, fd);
            Bitmap rb = Bitmap.createBitmap(rotFull, fd[0], fd[1], Bitmap.Config.ARGB_8888);
            if (rb != src) src.recycle();
            return cropFractions(rb, b[0] / (float) rotDims[0], b[1] / (float) rotDims[1],
                    (b[2] + 1) / (float) rotDims[0], (b[3] + 1) / (float) rotDims[1]);
        } catch (Throwable t) {
            return src;
        }
    }

    static Bitmap cropToPaper(Bitmap src) {
        try {
            int w = src.getWidth(), h = src.getHeight();
            if (w < 160 || h < 160) return src;
            int step = Math.max(1, Math.max(w, h) / 800);
            int sw = w / step, sh = h / step;
            if (sw < 60 || sh < 60) return src;
            int[] px = new int[sw * sh];
            Bitmap small = Bitmap.createScaledBitmap(src, sw, sh, true);
            small.getPixels(px, 0, sw, 0, 0, sw, sh);
            if (small != src) small.recycle();
            int[] b = Deskew.paperBounds(px, sw, sh);
            if (b[0] == 0 && b[1] == 0 && b[2] == sw - 1 && b[3] == sh - 1) return src;
            return cropFractions(src, b[0] / (float) sw, b[1] / (float) sh,
                    (b[2] + 1) / (float) sw, (b[3] + 1) / (float) sh);
        } catch (Throwable t) {
            return src;
        }
    }

    static Bitmap autoTrimBorder(Bitmap src) {
        try {
            int w = src.getWidth(), h = src.getHeight();
            if (w < 120 || h < 120) return src;
            int step = Math.max(1, Math.max(w, h) / 900);
            int sw = w / step, sh = h / step;
            if (sw < 40 || sh < 40) return src;
            int[] px = new int[sw * sh];
            Bitmap small = Bitmap.createScaledBitmap(src, sw, sh, true);
            small.getPixels(px, 0, sw, 0, 0, sw, sh);
            if (small != src) small.recycle();
            int[] gray = new int[sw * sh];
            for (int i = 0; i < px.length; i++) {
                int c = px[i];
                gray[i] = (299 * ((c >> 16) & 0xFF) + 587 * ((c >> 8) & 0xFF) + 114 * (c & 0xFF)) / 1000;
            }
            int[] b = Deskew.trimBounds(gray, sw, sh);
            if (b[0] == 0 && b[1] == 0 && b[2] == sw - 1 && b[3] == sh - 1) return src;
            return cropFractions(src, b[0] / (float) sw, b[1] / (float) sh,
                    (b[2] + 1) / (float) sw, (b[3] + 1) / (float) sh);
        } catch (Throwable t) {
            return src;
        }
    }

    static Bitmap trimDarkBorder(Bitmap src) {
        int w = src.getWidth(), h = src.getHeight();
        if (w < 160 || h < 160) return src;
        int stepX = Math.max(1, w / 200), stepY = Math.max(1, h / 200);
        int maxY = Math.max(2, (int) (h * 0.02)), maxX = Math.max(2, (int) (w * 0.02));
        long sum = 0; int n = 0;
        for (int y = (int) (h * 0.25); y < h * 0.75; y += Math.max(1, h / 60)) {
            for (int x = (int) (w * 0.15); x < w * 0.85; x += Math.max(1, w / 60)) {
                sum += luma(src.getPixel(x, y)); n++;
            }
        }
        double ref = n == 0 ? 0 : sum / (double) n;
        if (ref < 24) return src;
        int top = 0, bottom = h, left = 0, right = w;
        while (top < maxY && rowMean(src, top, stepX) < ref * 0.72) top++;
        while ((h - bottom) < maxY && rowMean(src, bottom - 1, stepX) < ref * 0.72) bottom--;
        while (left < maxX && colMean(src, left, stepY) < ref * 0.72) left++;
        while ((w - right) < maxX && colMean(src, right - 1, stepY) < ref * 0.72) right--;
        if (top == 0 && left == 0 && bottom == h && right == w) return src;
        int nw = Math.max(1, right - left), nh = Math.max(1, bottom - top);
        Bitmap out = Bitmap.createBitmap(src, left, top, nw, nh);
        if (out != src) src.recycle();
        return out;
    }

    private static int luma(int p) {
        return (299 * ((p >> 16) & 0xFF) + 587 * ((p >> 8) & 0xFF) + 114 * (p & 0xFF)) / 1000;
    }

    private static double rowMean(Bitmap b, int y, int stepX) {
        long s = 0; int n = 0;
        for (int x = 0; x < b.getWidth(); x += stepX) { s += luma(b.getPixel(x, y)); n++; }
        return n == 0 ? 0 : s / (double) n;
    }

    private static double colMean(Bitmap b, int x, int stepY) {
        long s = 0; int n = 0;
        for (int y = 0; y < b.getHeight(); y += stepY) { s += luma(b.getPixel(x, y)); n++; }
        return n == 0 ? 0 : s / (double) n;
    }

    private static double median(double[] v, int from, int to) {
        from = Math.max(0, from); to = Math.min(v.length, Math.max(from + 1, to));
        double[] c = new double[to - from];
        System.arraycopy(v, from, c, 0, c.length);
        java.util.Arrays.sort(c);
        return c[c.length / 2];
    }


    /**
     * تصحيح الميل المتبقي بعد تصحيح المنظور: يقدّر زاوية سطور النص من
     * إسقاط أفقي على نسخة مصغرة (أعلى تركيز = السطور أفقية). يلفّ فقط
     * لو الزاوية واضحة (>= 0.8°) والتحسن ملحوظ، وبحد أقصى ±6°.
     */
    /** زاوية آخر deskew (درجات) وهل اتطبقت — للتشخيص في اللوج بس. */
    static double lastDeskewAngle = 0;
    static boolean lastDeskewApplied = false;

    /** زاوية ميل السطور في الصورة (نفس مقياس Img.deskew) — للقرار بعد القص وللتشخيص. */
    static double skewDeg(Bitmap src) {
        try {
            if (src == null) return 0;
            int w0 = src.getWidth(), h0 = src.getHeight();
            if (w0 < 200 || h0 < 200) return 0;
            int sw = 480, sh = Math.max(60, Math.round(h0 * sw / (float) w0));
            Bitmap small = Bitmap.createScaledBitmap(src, sw, sh, true);
            int[] sp = new int[sw * sh];
            small.getPixels(sp, 0, sw, 0, 0, sw, sh);
            if (small != src) small.recycle();
            int[] gray = new int[sw * sh];
            for (int i = 0; i < sp.length; i++) {
                int c = sp[i];
                gray[i] = (299 * ((c >> 16) & 0xFF) + 587 * ((c >> 8) & 0xFF) + 114 * (c & 0xFF)) / 1000;
            }
            return Deskew.angleDeg(gray, sw, sh);
        } catch (Throwable t) {
            return 0;
        }
    }

    static Bitmap deskew(Bitmap src) {
        lastDeskewAngle = 0; lastDeskewApplied = false;
        try {
            int w0 = src.getWidth(), h0 = src.getHeight();
            if (w0 < 200 || h0 < 200) return src;
            int sw = 480, sh = Math.max(60, Math.round(h0 * sw / (float) w0));
            Bitmap small = Bitmap.createScaledBitmap(src, sw, sh, true);
            int[] sp = new int[sw * sh];
            small.getPixels(sp, 0, sw, 0, 0, sw, sh);
            if (small != src) small.recycle();
            int[] gray = new int[sw * sh];
            for (int i = 0; i < sp.length; i++) {
                int c = sp[i];
                gray[i] = (299 * ((c >> 16) & 0xFF) + 587 * ((c >> 8) & 0xFF) + 114 * (c & 0xFF)) / 1000;
            }
            double ang = Deskew.angleDeg(gray, sw, sh);
            lastDeskewAngle = ang;
            if (Math.abs(ang) < 0.3) return src;
            lastDeskewApplied = true;
            int[] full = new int[w0 * h0];
            src.getPixels(full, 0, w0, 0, 0, w0, h0);
            int[] dims = new int[2];
            int[] rot = Deskew.rotate(full, w0, h0, ang, dims);
            int[] tr = Deskew.trimSyntheticWhite(rot, dims[0], dims[1], dims);
            Bitmap out = Bitmap.createBitmap(tr, dims[0], dims[1], Bitmap.Config.ARGB_8888);
            if (out != src) src.recycle();
            return out;
        } catch (Throwable t) {
            return src;
        }
    }

    /**
     * يفصل صفحتي كتاب مفتوح: لو العرض أكبر من الطول بوضوح وفيه انحناء تجليد
     * أغمق من الصفحتين حول المنتصف، بيرجع صفحتين مقصوصتين على التجليد.
     * لو الشرط مش متحقق بيرجع null (يعني صفحة واحدة عادية).
     */
    static Bitmap[] splitBookSpread(Bitmap src) {
        int w = src.getWidth(), h = src.getHeight();
        if (w < h * 1.12 || w < 400) return null;
        int sw = 360, sh = Math.max(60, Math.round(h * sw / (float) w));
        Bitmap small = Bitmap.createScaledBitmap(src, sw, sh, true);
        int[] px = new int[sw * sh];
        small.getPixels(px, 0, sw, 0, 0, sw, sh);
        if (small != src) small.recycle();
        double[] dark = new double[sw];
        for (int x = 0; x < sw; x++) {
            long sum = 0;
            for (int y = 0; y < sh; y++) {
                int p = px[y * sw + x];
                int g = (299 * ((p >> 16) & 0xFF) + 587 * ((p >> 8) & 0xFF) + 114 * (p & 0xFF)) / 1000;
                sum += 255 - g;
            }
            dark[x] = sum / (double) sh;
        }
        int from = (int) (sw * 0.35), to = (int) (sw * 0.65);
        int bestX = -1;
        double best = -1;
        for (int x = from; x <= to; x++) {
            if (dark[x] > best) { best = dark[x]; bestX = x; }
        }
        double leftAvg = avgRange(dark, (int) (sw * 0.15), (int) (sw * 0.30));
        double rightAvg = avgRange(dark, (int) (sw * 0.70), (int) (sw * 0.85));
        double ref = Math.min(leftAvg, rightAvg);
        if (bestX < 0 || ref <= 0.5 || best < ref * 1.18) return null;
        int cut = Math.round(bestX * (w / (float) sw));
        if (cut < w * 0.30 || cut > w * 0.70) return null;
        Bitmap left = Bitmap.createBitmap(src, 0, 0, cut, h);
        Bitmap right = Bitmap.createBitmap(src, cut, 0, w - cut, h);
        src.recycle();
        return new Bitmap[]{left, right};
    }

    private static double avgRange(double[] v, int from, int to) {
        from = Math.max(0, from);
        to = Math.min(v.length, Math.max(from + 1, to));
        double sum = 0;
        for (int i = from; i < to; i++) sum += v[i];
        return sum / (to - from);
    }


    /**
     * فرد انحناء صفحة كتاب (dewarp) على الصورة الكاملة بعد القص.
     * التقدير على نسخة مصغرة (320px) والتطبيق على الكاملة.
     * لو الإشارة ضعيفة أو الصورة أكبر من 6 ميجابكسل، بترجع زي ما هي.
     */
    static Bitmap dewarpBook(Bitmap src) {
        int w = src.getWidth(), h = src.getHeight();
        if (w < 400 || h < 400 || (long) w * h > 6000000L) return src;
        int sw = 320, sh = Math.max(80, Math.round(h * sw / (float) w));
        Bitmap small = Bitmap.createScaledBitmap(src, sw, sh, true);
        int[] sp = new int[sw * sh];
        small.getPixels(sp, 0, sw, 0, 0, sw, sh);
        if (small != src) small.recycle();
        int[] gray = new int[sw * sh];
        for (int i = 0; i < sp.length; i++) {
            int p = sp[i];
            gray[i] = (299 * ((p >> 16) & 0xFF) + 587 * ((p >> 8) & 0xFF) + 114 * (p & 0xFF)) / 1000;
        }
        int maxShift = Math.max(6, (int) (sh * 0.05));
        float[] field = Dewarp.estimate(gray, sw, sh, maxShift);
        if (field == null) return src;
        int[] full = new int[w * h];
        src.getPixels(full, 0, w, 0, 0, w, h);
        int[] out = new int[w * h];
        float scale = h / (float) sh;
        for (int x = 0; x < w; x++) {
            float fx = x * (sw - 1) / (float) Math.max(1, w - 1);
            int x0 = (int) fx;
            int x1 = Math.min(sw - 1, x0 + 1);
            float tx = fx - x0;
            float shift = (field[x0] * (1 - tx) + field[x1] * tx) * scale;
            for (int y = 0; y < h; y++) {
                float sy = y + shift;
                int y0 = (int) Math.floor(sy);
                float f = sy - y0;
                int a = y0 < 0 ? 0 : (y0 >= h ? h - 1 : y0);
                int b = (y0 + 1) < 0 ? 0 : ((y0 + 1) >= h ? h - 1 : (y0 + 1));
                int pa = full[a * w + x];
                int pb = full[b * w + x];
                int r = (int) (((pa >> 16) & 0xFF) * (1 - f) + ((pb >> 16) & 0xFF) * f);
                int g2 = (int) (((pa >> 8) & 0xFF) * (1 - f) + ((pb >> 8) & 0xFF) * f);
                int bl = (int) ((pa & 0xFF) * (1 - f) + (pb & 0xFF) * f);
                out[y * w + x] = 0xFF000000 | (r << 16) | (g2 << 8) | bl;
            }
        }
        Bitmap res = Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888);
        src.recycle();
        return res;
    }

    /**
     * قص منظورى بالـhomography (من iceScan): كل بكسل في الناتج بيترجع لمكانه في الأصل
     * بت interpolate ثنائي، فمفيش ثقوب ولا حواف مكسّرة زي رسم المصفوفة.
     */
    /**
     * تنضيف صفحة الحفظ: ميل متبقي (deskew) + تبييض وتصحيح إضاءة.
     * بيرجع Bitmap جديد وبيعيد تدوير القديم لو مختلف.
     */
    /** زاوية الميل لصورة ARGB (على 600px). */
    private static double angleOf(int[] px, int w, int h) {
        try {
            int sw = 600, sh = Math.max(60, (int) ((long) h * 600 / w));
            int[] gray = new int[sw * sh];
            for (int y = 0; y < sh; y++) {
                int sy = (int) ((long) y * h / sh);
                for (int x = 0; x < sw; x++) {
                    int p = px[sy * w + (int) ((long) x * w / sw)];
                    gray[y * sw + x] = (299 * ((p >> 16) & 0xFF) + 587 * ((p >> 8) & 0xFF) + 114 * (p & 0xFF)) / 1000;
                }
            }
            return Deskew.angleDeg(gray, sw, sh);
        } catch (Throwable t) {
            return 0;
        }
    }

    static Bitmap cleanPage(Bitmap src) {
        if (src == null) return null;
        int w = src.getWidth(), h = src.getHeight();
        if (w < 32 || h < 32) return src;
        int[] px = new int[w * h];
        src.getPixels(px, 0, w, 0, 0, w, h);
        int[] cur = px; int rw = w, rh = h;
        double ang = 0;
        try {
            int sw = 600, sh = Math.max(60, (int) ((long) h * 600 / w));
            int[] gray = new int[sw * sh];
            for (int y = 0; y < sh; y++) {
                int sy = (int) ((long) y * h / sh);
                for (int x = 0; x < sw; x++) {
                    int p = px[sy * w + (int) ((long) x * w / sw)];
                    gray[y * sw + x] = (299 * ((p >> 16) & 0xFF) + 587 * ((p >> 8) & 0xFF) + 114 * (p & 0xFF)) / 1000;
                }
            }
            ang = Deskew.angleDeg(gray, sw, sh);
            // تمريرتين: تصحيح أولي لحد 15°، وبعدها تصحيح متبقي لو لسه > 0.3°
            for (int pass = 0; pass < 2; pass++) {
                double a2 = pass == 0 ? ang : angleOf(cur, rw, rh);
                if (Math.abs(a2) <= 0.3 || Math.abs(a2) >= 15) { if (pass == 0) ang = 0; break; }
                int[] dims = new int[2];
                int[] rot = Deskew.rotate(cur, rw, rh, a2, dims);
                if (rot == null || dims[0] < 8 || dims[1] < 8) break;
                cur = rot; rw = dims[0]; rh = dims[1];
                if (pass == 0) ang = a2;
            }
        } catch (Throwable t) {
            Diag.log("clean", "deskew fail " + t);
        }
        int[] white;
        try {
            white = Clean.whiten(cur, rw, rh);
        } catch (Throwable t) {
            Diag.log("clean", "whiten fail " + t);
            white = cur;
        }
        Diag.log("clean", "angle=" + Math.round(ang * 100) / 100.0 + " " + rw + "x" + rh);
        // جودة التصوير: ننبه في التشخيص لو الصورة أصلها ضعيفة (عشان إعادة التصوير)
        try {
            int p85 = 0;
            int[] hist = new int[256];
            for (int i = 0; i < px.length; i += 3) {
                int p = px[i];
                hist[(299 * ((p >> 16) & 0xFF) + 587 * ((p >> 8) & 0xFF) + 114 * (p & 0xFF)) / 1000]++;
            }
            int total = (px.length + 2) / 3, acc = 0;
            for (int v = 0; v < 256; v++) { acc += hist[v]; if (acc >= total * 0.85) { p85 = v; break; } }
            if (p85 < 200) Diag.log("quality", "إضاءة ضعيفة — إعادة تصوير أفضل (paper=" + p85 + ")");
            if (Math.abs(ang) > 3) Diag.log("quality", "الميل كبير — إعادة تصوير أفضل (angle=" + Math.round(ang * 10) / 10.0 + ")");
        } catch (Throwable ignored) {}
        try {
            Bitmap out = Bitmap.createBitmap(white, rw, rh, Bitmap.Config.ARGB_8888);
            if (out != null && out != src) src.recycle();
            return out == null ? src : out;
        } catch (Throwable t) {
            return src;
        }
    }

    static Bitmap warpPerspective(Bitmap src, float[] corners) {
        int w = src.getWidth(), h = src.getHeight();
        if (w < 8 || h < 8) return src;
        int[] px = new int[w * h];
        src.getPixels(px, 0, w, 0, 0, w, h);
        int[] size = Perspective.outputSize(corners, Math.max(w, h));
        // ممنوع التكبير: صورة أكبر من المصدر معناها رباعي غلط (زوايا بره الكادر).
        if (size[0] > w) size[0] = w;
        if (size[1] > h) size[1] = h;
        int[] outPx = Perspective.warp(px, w, h, corners, size[0], size[1]);
        Bitmap out = Bitmap.createBitmap(outPx, size[0], size[1], Bitmap.Config.ARGB_8888);
        if (out == null) return src;
        if (out != src) src.recycle();
        return out;
    }

    private static float dist(float x1, float y1, float x2, float y2) {
        return (float) Math.hypot(x2 - x1, y2 - y1);
    }

    /** نسبة اللمعة المكتشفة في آخر فلتر (للتقرير)، وهل محتاجة مراجعة. */
    static double glareRatio;
    static boolean glareNeedsReview;

    /** إزالة اللمعة على نسخة ARGB — بتتخطى في وضع «أصلي» (filter = 0). */
    /** تنضيف واحد: لمعة + أصابع على نفس مصفوفة البكسلات (توفير ذاكرة). */
    static Bitmap clean(Bitmap src, boolean skin) {
        int w = src.getWidth(), h = src.getHeight();
        int[] px = new int[w * h];
        src.getPixels(px, 0, w, 0, 0, w, h);
        Glare.removeGlare(px, w, h);
        glareRatio = Glare.lastRatio;
        glareNeedsReview = Glare.lastNeedsReview;
        Bitmap out = Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888);
        if (out != src) src.recycle();
        return out;
    }

    private static Bitmap removeGlare(Bitmap src) {
        int w = src.getWidth(), h = src.getHeight();
        int[] px = new int[w * h];
        src.getPixels(px, 0, w, 0, 0, w, h);
        Glare.removeGlare(px, w, h);
        glareRatio = Glare.lastRatio;
        glareNeedsReview = Glare.lastNeedsReview;
        Bitmap out = Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888);
        if (out != src) src.recycle();
        return out;
    }

    /** لف الصفحة لو النص مايل ٩٠° (تحليل خطوط النص، مش تخمين). */
    /**
     * نسخة إضاءتها متظبطة (للصور الغامقة، محاولة تانية بس): قسمة على الخلفية المحلية
     * عشان الظل يتشال والإضاءة غير المتساوية تتساوي، وبعدها تبييض الورق.
     * الصورة المحفوظة ما تتلمسش — دي نسخة للتحليل بس.
     */
    static Bitmap normalizeLight(Bitmap src) {
        if (src == null) return null;
        try {
            int W = src.getWidth(), H = src.getHeight();
            if (W < 32 || H < 32) return null;
            int[] px = new int[W * H];
            src.getPixels(px, 0, W, 0, 0, W, H);
            int[] gray = new int[px.length];
            for (int i = 0; i < px.length; i++) gray[i] = Enhance.luma(px[i]);
            int[] bg = Enhance.boxBlur(gray, W, H, Math.max(8, W / 16));
            int[] out = Enhance.colorNormalizeWhite(px, bg, 235);
            Bitmap b = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
            b.setPixels(out, 0, W, 0, 0, W, H);
            return b;
        } catch (Throwable t) {
            return null;
        }
    }

    static Bitmap autoUpright(Bitmap src) {
        return upright(src);
    }

    /**
     * يلف الصفحة للاتجاه الصح حسب اتجاه النص/الكتابة (مطبوع أو بإيد):
     * يقارن تباين إسقاط الحبر على الصفوف مقابل الأعمدة، والأعلى هو اتجاه الأسطر.
     */
    /**
     * اتجاه الصفحة من تحليل الحبر: 90 أو 0، أو -1 لو التحليل مش واضح (صفحة فاضية/حبر قليل).
     * القاعدة القديمة «العرض > الطول» بقت احتياطية بس.
     */
    static int orientDeg(Bitmap src) {
        if (src == null) return -1;
        int w = src.getWidth(), h = src.getHeight();
        if (w < 32 || h < 32) return -1;
        int[] px = new int[w * h];
        src.getPixels(px, 0, w, 0, 0, w, h);
        // ١) دورية السطور (أدق في التخطيطات بعمودين)
        int deg = Orientation.bestPeriodic(px, w, h);
        if (deg >= 0) return deg;
        // ٢) احتياطي: طاقة الحواف
        deg = Orientation.bestEdgeEnergy(px, w, h);
        if (deg >= 0) return deg;
        // ٣) آخر حل: تباين الإسقاط القديم
        double[] s = Orientation.scores(px, w, h);
        if (s == null) return -1;
        if (s[1] > s[0] * 1.06) return 90;
        if (s[0] > s[1] * 1.06) return 0;
        return -1;
    }

    static Bitmap upright(Bitmap src) {
        if (src == null) return null;
        int w = src.getWidth(), h = src.getHeight();
        if (w < 32 || h < 32) return src;
        int[] px = new int[w * h];
        src.getPixels(px, 0, w, 0, 0, w, h);
        int deg = Orientation.best(px, w, h);
        if (deg == 90) {
            Bitmap r = rotate(src, 90);
            if (r != null && r != src) src.recycle();
            return r;
        }
        return src;
    }

    /** [تباين مجاميع الصفوف, تباين مجاميع الأعمدة] — النص الأفقي بيدي تباين صفوف أعلى. */
    private static float[] lineProfile(Bitmap src) {
        int w = src.getWidth(), h = src.getHeight();
        if (w < 8 || h < 8) return new float[]{1f, 0f};
        float sc = 256f / Math.max(w, h);
        int sw = Math.max(8, Math.round(w * sc)), sh = Math.max(8, Math.round(h * sc));
        Bitmap small = Bitmap.createScaledBitmap(src, sw, sh, true);
        int[] px = new int[sw * sh];
        small.getPixels(px, 0, sw, 0, 0, sw, sh);
        if (small != src) small.recycle();
        int[] row = new int[sh], col = new int[sw];
        for (int y = 0; y < sh; y++) {
            int base = y * sw;
            for (int x = 0; x < sw; x++) {
                int c = px[base + x];
                int l = ((c >> 16 & 0xFF) * 77 + (c >> 8 & 0xFF) * 150 + (c & 0xFF) * 29) >> 8;
                if (l < 128) { row[y]++; col[x]++; }
            }
        }
        return new float[]{variance(row), variance(col)};
    }

    private static float variance(int[] v) {
        if (v.length == 0) return 0;
        double m = 0;
        for (int x : v) m += x;
        m /= v.length;
        double s = 0;
        for (int x : v) { double d = x - m; s += d * d; }
        return (float) (s / v.length);
    }

    /** إعداد مسح الأصابع (بيتحدد قبل النداء عشان applyFilter يفضل ثابت التوقيع). */
    static boolean skinPref;
    /** قوة ماجيك كولور (بتتحدد من النشاط قبل أي applyFilter). */
    static float magicPref = 0.85f;
    /** تشبع Magic Pro و«نص/تفتيح» — لكل فلتر قيمته. */
    static float magicSatPref = 1.00f;
    static float textStrPref = 0.85f;
    static float textSatPref = 1.00f;

    /** يقرأ كل باراميترات الفلاتر من التخزين — بتتنادى عند فتح التطبيق وقبل أي فلتر. */
    static void loadPrefs(android.content.Context c) {
        magicPref = Store.proStrength(c);
        magicSatPref = Store.proSat(c);
        textStrPref = Store.textStrength(c);
        textSatPref = Store.textSat(c);
    }

    static Bitmap applyFilter(Bitmap src, int filter, int brightness, int contrast) {
        glareRatio = 0; glareNeedsReview = false;
        if (filter == 0 && brightness == 0 && contrast == 0) {
            Bitmap copy = src.copy(Bitmap.Config.ARGB_8888, false);
            if (copy != src) src.recycle();
            return copy;
        }
        int w = src.getWidth(), h = src.getHeight();
        // حماية زمن: فلاتر DocColor (ماجيك/نص) على صور ضخمة (>12MP) بتنزل لـ1200px
        // قبل الفلتر عشان ميعطّلش الطابور. صفحاتنا العادية (≤3200 في البعد الأطول)
        // بتتفلتر بدقتها الكاملة.
        // سقف ذاكرة/زمن للفلتر: الصور الكبيرة بتنزل قبل الفلتر (CRISP لـ2400، DocColor لـ1200)
        if ((filter == Filters.MAGIC || filter == Filters.TEXT || filter == Filters.CRISP)
                && (long) w * h > (filter == Filters.CRISP ? 4_500_000L : 10_000_000L)) {
            int[] sz = Resize.fit(w, h, filter == Filters.CRISP ? 2400 : 1200);
            Bitmap small = Bitmap.createScaledBitmap(src, sz[0], sz[1], true);
            if (small != null) {
                w = sz[0];
                h = sz[1];
                int[] sp = new int[w * h];
                small.getPixels(sp, 0, w, 0, 0, w, h);
                Filters.magicStrength = magicPref;
        Filters.magicSat = magicSatPref;
        Filters.textStrength = textStrPref;
        Filters.textSat = textSatPref;
                Filters.magicSat = magicSatPref;
                Filters.textStrength = textStrPref;
                Filters.textSat = textSatPref;
                Filters.apply(sp, w, h, filter, skinPref);
                Bitmap outSmall = Bitmap.createBitmap(sp, w, h, Bitmap.Config.ARGB_8888);
                if (small != src) small.recycle();
                if (src != outSmall) src.recycle();
                return outSmall;
            }
        }
        int[] px = new int[w * h];
        src.getPixels(px, 0, w, 0, 0, w, h);
        Filters.magicStrength = magicPref;
        Filters.magicSat = magicSatPref;
        Filters.textStrength = textStrPref;
        Filters.textSat = textSatPref;
        Filters.apply(px, w, h, filter, skinPref);
        glareRatio = Glare.lastRatio; glareNeedsReview = Glare.lastNeedsReview;
        Bitmap out = Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888);
        if (brightness != 0 || contrast != 0) {
            Bitmap tmp = colorMatrix(out, brightnessContrastMatrix(brightness, contrast));
            out = tmp;
        }
        if (out != src) src.recycle();
        return out;
    }

    private static Bitmap colorMatrix(Bitmap src, ColorMatrix cm) {
        Bitmap out = Bitmap.createBitmap(src.getWidth(), src.getHeight(), Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(out);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColorFilter(new ColorMatrixColorFilter(cm));
        canvas.drawBitmap(src, 0, 0, p);
        src.recycle();
        return out;
    }

    private static ColorMatrix enhanceMatrix() {
        ColorMatrix sat = new ColorMatrix();
        sat.setSaturation(1.25f);
        ColorMatrix con = brightnessContrastMatrix(8, 18);
        con.postConcat(sat);
        return con;
    }

    private static ColorMatrix grayMatrix(float contrast) {
        ColorMatrix cm = new ColorMatrix();
        cm.setSaturation(0f);
        ColorMatrix con = new ColorMatrix();
        float t = (1f - contrast) * 127.5f;
        con.set(new float[]{
                contrast, 0, 0, 0, t,
                0, contrast, 0, 0, t,
                0, 0, contrast, 0, t,
                0, 0, 0, 1, 0});
        con.postConcat(cm);
        return con;
    }

    private static ColorMatrix brightnessContrastMatrix(int brightness, int contrast) {
        float c = 1f + contrast / 100f;
        float t = brightness + (1f - c) * 127.5f;
        ColorMatrix cm = new ColorMatrix();
        cm.set(new float[]{
                c, 0, 0, 0, t,
                0, c, 0, 0, t,
                0, 0, c, 0, t,
                0, 0, 0, 1, 0});
        return cm;
    }

    /**
     * تبييض خلفية/إزالة ظل: قسمة كل قناة على نسخة مموهة بقوة من الصورة
     * (تطبيع إضاءة)، فتختفي التدرجات والظلال وتبقى الحروف.
     */
    private static Bitmap whiten(Bitmap src) {
        int w = src.getWidth(), h = src.getHeight();
        int smallW = Math.max(8, w / 24), smallH = Math.max(8, h / 24);
        Bitmap small = Bitmap.createScaledBitmap(src, smallW, smallH, true);
        Bitmap bg = Bitmap.createScaledBitmap(small, w, h, true);
        small.recycle();
        int[] px = new int[w * h];
        int[] bgPx = new int[w * h];
        src.getPixels(px, 0, w, 0, 0, w, h);
        bg.getPixels(bgPx, 0, w, 0, 0, w, h);
        bg.recycle();
        for (int i = 0; i < px.length; i++) {
            int p = px[i], q = bgPx[i];
            int r = norm((p >> 16) & 0xFF, (q >> 16) & 0xFF);
            int g = norm((p >> 8) & 0xFF, (q >> 8) & 0xFF);
            int b = norm(p & 0xFF, q & 0xFF);
            px[i] = 0xFF000000 | (r << 16) | (g << 8) | b;
        }
        Bitmap out = Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888);
        src.recycle();
        return out;
    }

    private static int norm(int v, int bg) {
        if (bg < 12) bg = 12;
        int out = Math.round(v * 255f / bg);
        // دفع الخلفية نحو الأبيض النقي مع إبقاء الحروف الداكنة
        if (out > 205) out = 255;
        return clamp(out, 0, 255);
    }

    /** أبيض وأسود بعتبة تكيفية: مقارنة كل بكسل بمتوسط جواره (صورة تكاملية). */
    private static Bitmap adaptiveThreshold(Bitmap src) {
        Bitmap white = whiten(src); // تطبيع إضاءة أولًا
        int w = white.getWidth(), h = white.getHeight();
        int[] px = new int[w * h];
        white.getPixels(px, 0, w, 0, 0, w, h);
        white.recycle();
        int[] gray = new int[w * h];
        for (int i = 0; i < px.length; i++) {
            int p = px[i];
            gray[i] = (int) (0.299f * ((p >> 16) & 0xFF) + 0.587f * ((p >> 8) & 0xFF) + 0.114f * (p & 0xFF));
        }
        long[] integral = new long[(w + 1) * (h + 1)];
        for (int y = 0; y < h; y++) {
            long rowSum = 0;
            for (int x = 0; x < w; x++) {
                rowSum += gray[y * w + x];
                integral[(y + 1) * (w + 1) + x + 1] = integral[y * (w + 1) + x + 1] + rowSum;
            }
        }
        int radius = Math.max(8, Math.min(w, h) / 40);
        int[] out = new int[w * h];
        for (int y = 0; y < h; y++) {
            int y1 = Math.max(0, y - radius), y2 = Math.min(h, y + radius + 1);
            for (int x = 0; x < w; x++) {
                int x1 = Math.max(0, x - radius), x2 = Math.min(w, x + radius + 1);
                long sum = integral[y2 * (w + 1) + x2] - integral[y1 * (w + 1) + x2]
                        - integral[y2 * (w + 1) + x1] + integral[y1 * (w + 1) + x1];
                long count = (long) (x2 - x1) * (y2 - y1);
                int mean = (int) (sum / count);
                int v = gray[y * w + x] < mean - 12 ? 0 : 255;
                out[y * w + x] = 0xFF000000 | (v << 16) | (v << 8) | v;
            }
        }
        return Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888);
    }

    /** مساحة الرباعي (كسور) — للحكم إن الكشف قص فعلًا ولا سايب الكادر كامل. */
    private static float quadAreaFrac(float[] q) {
        float a = 0f;
        for (int i = 0; i < 4; i++) {
            int j = (i + 1) % 4;
            a += q[i * 2] * q[j * 2 + 1] - q[j * 2] * q[i * 2 + 1];
        }
        return Math.abs(a) * 0.5f;
    }

    /** خطوط الأضلاع الأربعة من الزوايا (للمغناطيس). */
    private static float[] linesOf(float[] c) {
        float[] out = new float[16];
        for (int e = 0; e < 4; e++) {
            int f = (e + 1) % 4;
            float x1 = c[e * 2], y1 = c[e * 2 + 1];
            float x2 = c[f * 2], y2 = c[f * 2 + 1];
            float dx = x2 - x1, dy = y2 - y1;
            out[e * 4] = clamp01(x1 - dx * 0.08f);
            out[e * 4 + 1] = clamp01(y1 - dy * 0.08f);
            out[e * 4 + 2] = clamp01(x2 + dx * 0.08f);
            out[e * 4 + 3] = clamp01(y2 + dy * 0.08f);
        }
        return out;
    }

    static int clamp(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }

    /**
     * تعرّف على الورقة بمحرك EdgeDetect (v1.2): حواف Sobel + غلاف محدب
     * + تنقيح أضلاع + درجة ثقة. يرجع النتيجة كاملة بسببها ونقاط المغناطيس.
     */
    /** سياق التطبيق لتحميل موديل ONNX (بيتظبط من MainActivity). */
    static android.content.Context appCtx;

    /** تنقيح حواف الورقة (CropRefine) على نسخة 600px — القرار تلقائي جوه الكلاس. */
    private static float[] refineCorners(Bitmap src, float[] q, float conf) {
        if (src == null || q == null || q.length != 8) return q;
        try {
            int maxDim = 600;
            int max = Math.max(src.getWidth(), src.getHeight());
            float sc = max > maxDim ? (float) maxDim / max : 1f;
            int w = Math.max(40, Math.round(src.getWidth() * sc));
            int h = Math.max(40, Math.round(src.getHeight() * sc));
            Bitmap small = Bitmap.createScaledBitmap(src, w, h, true);
            int[] px = new int[w * h];
            small.getPixels(px, 0, w, 0, 0, w, h);
            if (small != src) small.recycle();
            CropRefine.Result r = CropRefine.refine(px, w, h, q, conf);
            Diag.log("crop", "refine " + (r.rejected ? "rejected" : "applied")
                    + " score=" + Math.round(r.scoreBefore * 1000) / 1000.0 + "->"
                    + Math.round(r.scoreAfter * 1000) / 1000.0
                    + " snap=" + r.edgesSnapped + " exp=" + r.edgesExpanded + " rev=" + r.edgesReverted);
            return r.quad == null ? q : r.quad;
        } catch (Throwable t) {
            Diag.log("crop", "refine fail " + t);
            return q;
        }
    }

    static EdgeDetect.Result detectPaper(Bitmap src) {
        EdgeDetect.Result empty = new EdgeDetect.Result();
        empty.reason = "تعذر قراءة الصورة للتعرف على الورقة";
        if (src == null) return empty;
        // 1) موديل ONNX (lcnet100 heatmap) — الأقوى على الأغلفة والخلفيات المطبّعة
        if (appCtx != null) {
            float[] m = OnnxPaper.detect(appCtx, src);
            if (m != null && m[8] >= 0.35f) {
                EdgeDetect.Result r = new EdgeDetect.Result();
                r.corners = new float[8];
                System.arraycopy(m, 0, r.corners, 0, 8);
                r.confidence = Math.min(0.99f, m[8]);
                r.support = 1.0;
                r.reason = "تم التعرف على الورقة (موديل)";
                r.magnetLines = linesOf(r.corners);
                Diag.log("crop", "model conf=" + Math.round(r.confidence * 1000) / 1000.0);
                r.corners = refineCorners(src, r.corners, (float) r.confidence);
                return r;
            }
            Diag.log("crop", "model " + OnnxPaper.status() + " conf=" + (m == null ? -1 : m[8]));
        }
        // 2) محرك خريطة الاختلاف (LineDetect)
        try {
            int maxDim = 300;
            int max = Math.max(src.getWidth(), src.getHeight());
            float sc = max > maxDim ? (float) maxDim / max : 1f;
            int lw = Math.max(40, Math.round(src.getWidth() * sc));
            int lh = Math.max(40, Math.round(src.getHeight() * sc));
            Bitmap small = Bitmap.createScaledBitmap(src, lw, lh, true);
            int[] px = new int[lw * lh];
            small.getPixels(px, 0, lw, 0, 0, lw, lh);
            if (small != src) small.recycle();
            LineDetect.Result lr = LineDetect.detect(px, lw, lh, 300);
            Diag.log("crop", "lines " + lr.path + " conf=" + lr.confidence + " " + lr.reason);
            boolean trims = lr.quad != null && lr.quad.length == 8
                    && quadAreaFrac(lr.quad) < 0.94f;
            if (lr.quad != null && ((lr.confidence >= 0.45f && !"trim".equals(lr.path))
                    || ("trim".equals(lr.path) && trims))) {
                EdgeDetect.Result r = new EdgeDetect.Result();
                r.corners = lr.quad.clone();
                r.confidence = lr.confidence;
                r.support = 0.9;
                r.reason = "تم التعرف على الورقة (خطوط)";
                r.magnetLines = lr.magnetLines;
                r.corners = refineCorners(src, r.corners, (float) r.confidence);
                return r;
            }
        } catch (Throwable t) {
            Diag.log("crop", "lines fail " + t);
        }
        // الموديل الأول: بيلقط الأغلفة والخلفيات المطبّعة اللي المحرك التقليدي بيفشل فيها.
        try {
            int maxDim = 560;
            int max = Math.max(src.getWidth(), src.getHeight());
            float scale = max > maxDim ? (float) maxDim / max : 1f;
            int w = Math.max(40, Math.round(src.getWidth() * scale));
            int h = Math.max(40, Math.round(src.getHeight() * scale));
            Bitmap small = Bitmap.createScaledBitmap(src, w, h, true);
            int[] px = new int[w * h];
            small.getPixels(px, 0, w, 0, 0, w, h);
            if (small != src) small.recycle();
            int[] gray = new int[w * h];
            for (int i = 0; i < px.length; i++) {
                int p = px[i];
                gray[i] = (int) (0.299f * ((p >> 16) & 0xFF)
                        + 0.587f * ((p >> 8) & 0xFF) + 0.114f * (p & 0xFF));
            }
            EdgeDetect.Result er = EdgeDetect.detect(gray, w, h, true);
            if (er != null && er.corners != null) er.corners = refineCorners(src, er.corners, (float) er.confidence);
            return er;
        } catch (Exception e) {
            return empty;
        }
    }

    /**
     * زوايا الورقة بكسور TL,TR,BR,BL موسعة بهامش أمان، أو null إن ضعفت
     * الثقة (< 0.58) حتى لا نقص قصًا خاطئًا بصمت.
     */
    static float[] detectCorners(Bitmap src, double marginFrac) {
        EdgeDetect.Result r = detectPaper(src);
        if (r.corners == null || r.confidence < 0.58) return null;
        return EdgeDetect.expand(r.corners, marginFrac);
    }

    static float[] detectCorners(Bitmap src) {
        return detectCorners(src, 0.007);
    }

    private static float clamp01(float v) { return v < 0f ? 0f : (v > 1f ? 1f : v); }

    /**
     * زاوية ميل الكتابة بالنسبة لحدود الورقة (مش بالنسبة للكادر):
     * زاوية سطور النص مقاسة على نسخة 480px ناقص زاوية الضلع العلوي للرباعي.
     * بتُدمج في warp القص، فبنوفّر لفة كاملة على الصورة الكبيرة.
     */
    static double deskewResidual(Bitmap src, float[] quadNorm) {
        try {
            int w0 = src.getWidth(), h0 = src.getHeight();
            if (w0 < 200 || h0 < 200 || quadNorm == null) return 0;
            int sw = 480, sh = Math.max(60, Math.round(h0 * sw / (float) w0));
            Bitmap small = Bitmap.createScaledBitmap(src, sw, sh, true);
            int[] sp = new int[sw * sh];
            small.getPixels(sp, 0, sw, 0, 0, sw, sh);
            if (small != src) small.recycle();
            int[] gray = new int[sw * sh];
            for (int i = 0; i < sp.length; i++) {
                int c = sp[i];
                gray[i] = (299 * ((c >> 16) & 0xFF) + 587 * ((c >> 8) & 0xFF) + 114 * (c & 0xFF)) / 1000;
            }
            double text = Deskew.angleDeg(gray, sw, sh);
            double edge = Math.toDegrees(Math.atan2(
                    (quadNorm[3] - quadNorm[1]) * h0, (quadNorm[2] - quadNorm[0]) * w0));
            // Deskew.angleDeg بيرجّع **سالب** ميل السطور، وedge موجب (atan2 على الحرف).
            // لازم الاتنين بنفس الإشارة: النتيجة = الميل المتبقي اللي الرباعي يتلف بيه.
            double d = -text - edge;
            while (d > 90) d -= 180;
            while (d < -90) d += 180;
            return Math.abs(d) <= 6 ? d : 0;
        } catch (Throwable t) {
            return 0;
        }
    }

    /** لف الرباعي حوالين مركزه بزاوية بالدرجات (إحداثيات مطبّعة، الحساب بالبكسل). */
    static float[] rotateQuad(float[] q, double deg, int w, int h) {
        double rad = Math.toRadians(deg), cos = Math.cos(rad), sin = Math.sin(rad);
        double cx = 0, cy = 0;
        for (int i = 0; i < 4; i++) {
            cx += q[i * 2] * w;
            cy += q[i * 2 + 1] * h;
        }
        cx /= 4;
        cy /= 4;
        float[] out = new float[8];
        for (int i = 0; i < 4; i++) {
            double x = q[i * 2] * w - cx, y = q[i * 2 + 1] * h - cy;
            double rx = x * cos - y * sin, ry = x * sin + y * cos;
            out[i * 2] = (float) ((rx + cx) / w);
            out[i * 2 + 1] = (float) ((ry + cy) / h);
        }
        return out;
    }
}
