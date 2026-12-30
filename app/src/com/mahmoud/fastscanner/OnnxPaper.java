package com.mahmoud.fastscanner;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.FloatBuffer;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtSession;

/**
 * كشف زوايا الورقة بموديل ONNX (lcnet100 heatmap corner regression من docscan، Apache-2.0).
 *
 * الموديل بياخد الصورة 256×256 RGB ويطلع ٤ خرائط حرارة (قناة لكل زاوية)، وكل زاوية
 * بتتحسب كمركز ثقل البقعة اللي فوق العتبة. ده بيلقط الأغلفة والأوراق على خلفيات
 * مطبّعة أو بتباين ضعيف، اللي المحرك التقليدي بيفشل فيها.
 *
 * لو الموديل مش موجود أو حصل خطأ، بيرجع null والمحرك التقليدي بيشتغل زي ما هو.
 */
final class OnnxPaper {

    private static final int INPUT = 256;
    private static final String MODEL_ASSET = "onnx/lcnet100_h_e_bifpn_256_fp32.onnx";
    private static final float HEATMAP_THRESHOLD = 0.30f;

    private static OrtEnvironment env;
    private static OrtSession session;
    private static boolean triedLoad;
    private static String lastError = "";

    private OnnxPaper() {}

    static String status() {
        return session != null ? "onnx=ready" : "onnx=off(" + lastError + ")";
    }

    private static synchronized boolean ensure(Context ctx) {
        if (session != null) return true;
        if (triedLoad) return false;
        triedLoad = true;
        try {
            env = OrtEnvironment.getEnvironment();
            byte[] model = readAsset(ctx, MODEL_ASSET);
            if (model == null || model.length < 1000) {
                lastError = "no-model";
                return false;
            }
            OrtSession.SessionOptions opts = new OrtSession.SessionOptions();
            opts.setIntraOpNumThreads(2);
            session = env.createSession(model, opts);
            return true;
        } catch (Throwable t) {
            lastError = t.getClass().getSimpleName();
            session = null;
            return false;
        }
    }

    private static byte[] readAsset(Context ctx, String name) {
        try {
            InputStream in = ctx.getAssets().open(name);
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            in.close();
            return bos.toByteArray();
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * @return corners (8 كسور TL,TR,BR,BL) + الثقة في آخر عنصر، أو null لو فشل.
     */
    static float[] detect(Context ctx, Bitmap src) {
        if (src == null) return null;
        if (!ensure(ctx)) return null;
        try {
            Bitmap small = Bitmap.createBitmap(INPUT, INPUT, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(small);
            c.drawBitmap(src, new Rect(0, 0, src.getWidth(), src.getHeight()),
                    new Rect(0, 0, INPUT, INPUT), new Paint(Paint.FILTER_BITMAP_FLAG));
            int[] px = new int[INPUT * INPUT];
            small.getPixels(px, 0, INPUT, 0, 0, INPUT, INPUT);
            small.recycle();

            float[] chw = new float[3 * INPUT * INPUT];
            for (int i = 0; i < px.length; i++) {
                int p = px[i];
                chw[i] = ((p >> 16) & 0xFF) / 255f;
                chw[INPUT * INPUT + i] = ((p >> 8) & 0xFF) / 255f;
                chw[2 * INPUT * INPUT + i] = (p & 0xFF) / 255f;
            }
            long[] shape = {1, 3, INPUT, INPUT};
            OnnxTensor input = OnnxTensor.createTensor(env, FloatBuffer.wrap(chw), shape);
            OrtSession.Result out = session.run(java.util.Collections.singletonMap(
                    session.getInputNames().iterator().next(), input));
            float[][][][] heat = (float[][][][]) out.get(0).getValue();
            input.close();
            out.close();

            int hh = heat[0][0].length, ww = heat[0][0][0].length;
            float[] pts = new float[8];
            float minPeak = 1f;
            for (int ch = 0; ch < 4; ch++) {
                double sum = 0, sx = 0, sy = 0;
                float peak = 0;
                for (int y = 0; y < hh; y++) {
                    for (int x = 0; x < ww; x++) {
                        float v = heat[0][ch][y][x];
                        if (v > peak) peak = v;
                        if (v < HEATMAP_THRESHOLD) continue;
                        sum += v;
                        sx += v * x;
                        sy += v * y;
                    }
                }
                if (sum <= 0) return null;
                pts[ch * 2] = (float) (sx / sum / ww);
                pts[ch * 2 + 1] = (float) (sy / sum / hh);
                if (peak < minPeak) minPeak = peak;
            }
            float[] ordered = orderCorners(pts);
            if (ordered == null) return null;
            float[] res = new float[9];
            System.arraycopy(ordered, 0, res, 0, 8);
            res[8] = minPeak;   // الثقة = أضعف قناة (لو قناة واحدة ضعيفة يبقى الكشف مش كامل)
            return res;
        } catch (Throwable t) {
            lastError = t.getClass().getSimpleName();
            return null;
        }
    }

    /** ترتيب الزوايا TL,TR,BR,BL بزاوية كل نقطة حوالين المركز. */
    static float[] orderCorners(float[] p) {
        float cx = (p[0] + p[2] + p[4] + p[6]) / 4f;
        float cy = (p[1] + p[3] + p[5] + p[7]) / 4f;
        Integer[] idx = {0, 1, 2, 3};
        final float fcx = cx, fcy = cy;
        java.util.Arrays.sort(idx, new java.util.Comparator<Integer>() {
            @Override public int compare(Integer a, Integer b) {
                double aa = Math.atan2(p[a * 2 + 1] - fcy, p[a * 2] - fcx);
                double ab = Math.atan2(p[b * 2 + 1] - fcy, p[b * 2] - fcx);
                return Double.compare(aa, ab);
            }
        });
        // atan2 من -π: أول نقطة بعد الترتيب هي اللي في الربع الشمال-غربي تقريبًا؛
        // نلف لحد ما نبدأ بأصغر x+y (أعلى شمال) عشان الترتيب يبقى TL,TR,BR,BL
        int start = 0;
        float best = Float.MAX_VALUE;
        for (int i = 0; i < 4; i++) {
            int k = idx[i];
            float s = p[k * 2] + p[k * 2 + 1];
            if (s < best) { best = s; start = i; }
        }
        float[] out = new float[8];
        for (int i = 0; i < 4; i++) {
            int k = idx[(start + i) % 4];
            out[i * 2] = p[k * 2];
            out[i * 2 + 1] = p[k * 2 + 1];
        }
        return out;
    }
}
