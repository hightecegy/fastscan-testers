package com.mahmoud.fastscanner;

import android.content.Context;
import android.graphics.Bitmap;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.List;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtSession;

/**
 * قارئ الأرقام العربي (PaddleOCR PP-OCRv5 rec) — نفس موديل UPA بالبايت:
 * ارتفاع 48px بالتناسب، عرض 16..3200، RGB→BGR، تطبيع [-1,1]، CTC decode،
 * ورفض أي ناتج فيه حرف مش رقم.
 */
final class PaddleNum {

    private static final String MODEL_ASSET = "models/arabic_rec.onnx";
    private static final String DICT_ASSET = "models/arabic_rec.dict";
    private static final int H = 48;

    private static OrtEnvironment env;
    private static OrtSession session;
    private static String[] dict;
    private static boolean tried = false;
    /** ثقة آخر قراءة (minConf) — عشان اللي برّا يعرف يثق في القراءة ولا لأ. */
    static float lastConf = 0f;
    private static String lastError = "";

    private PaddleNum() {}

    static String status() {
        return session != null ? "paddle=ready(" + (dict == null ? 0 : dict.length) + ")" : "paddle=off(" + lastError + ")";
    }

    static synchronized boolean ensure(Context ctx) {
        if (session != null) return true;
        if (tried) return false;
        tried = true;
        try {
            env = OrtEnvironment.getEnvironment();
            byte[] model = readAsset(ctx, MODEL_ASSET);
            if (model == null || model.length < 100000) { lastError = "no-model"; return false; }
            byte[] d = readAsset(ctx, DICT_ASSET);
            if (d == null || d.length < 50) { lastError = "no-dict"; return false; }
            String txt = new String(d, "UTF-8");
            String[] lines = txt.split("\n");
            List<String> chars = new ArrayList<String>();
            for (String line : lines) {
                String s = line;
                if (s.endsWith("\r")) s = s.substring(0, s.length() - 1);
                if (s.isEmpty()) continue;
                chars.add(s);
            }
            dict = chars.toArray(new String[0]);
            OrtSession.SessionOptions opts = new OrtSession.SessionOptions();
            opts.setIntraOpNumThreads(2);
            session = env.createSession(model, opts);
            Diag.log("paddle", "ready dict=" + dict.length + " inputs=" + session.getInputNames());
            return true;
        } catch (Throwable t) {
            lastError = t.getClass().getSimpleName() + ":" + t.getMessage();
            Diag.log("paddle", "init fail " + t);
            session = null;
            return false;
        }
    }

    private static byte[] readAsset(Context ctx, String name) {
        try {
            InputStream in = ctx.getAssets().open(name);
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            in.close();
            return bos.toByteArray();
        } catch (Throwable t) {
            return null;
        }
    }

    /** نص خام (من غير أي فلترة) — للمطابقة على الكلمات. */
    static String readRaw(Context ctx, Bitmap strip) {
        return run(ctx, strip);
    }

    /** يقرا شريط أرقام. بيرجع أرقام ASCII أو "" لو فشل/فيه حروف. */
    static String read(Context ctx, Bitmap strip) {
        String raw = run(ctx, strip);
        if (raw == null) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c >= '0' && c <= '9') sb.append(c);
            else if (c >= '\u0660' && c <= '\u0669') sb.append((char) ('0' + (c - '\u0660')));
            else if (c >= '\u06F0' && c <= '\u06F9') sb.append((char) ('0' + (c - '\u06F0')));
        }
        return sb.toString();
    }

    private static String run(Context ctx, Bitmap strip) {
        lastConf = 0f;
        try {
            if (strip == null) return "";
            if (!ensure(ctx)) return "";
            int w0 = strip.getWidth(), h0 = strip.getHeight();
            if (w0 < 8 || h0 < 8) return "";
            int w = Math.max(16, Math.min(3200, Math.round(w0 * (H / (float) h0))));
            Bitmap s = Bitmap.createScaledBitmap(strip, w, H, true);
            int[] px = new int[w * H];
            s.getPixels(px, 0, w, 0, 0, w, H);
            if (s != strip) s.recycle();
            float[] chw = new float[3 * H * w];
            int plane = H * w;
            for (int i = 0; i < plane; i++) {
                int p = px[i];
                // BGR + تطبيع [-1,1]
                chw[i] = ((p & 0xFF) / 127.5f) - 1f;
                chw[plane + i] = (((p >> 8) & 0xFF) / 127.5f) - 1f;
                chw[2 * plane + i] = (((p >> 16) & 0xFF) / 127.5f) - 1f;
            }
            long[] shape = {1, 3, H, w};
            OnnxTensor input = OnnxTensor.createTensor(env, FloatBuffer.wrap(chw), shape);
            OrtSession.Result out = session.run(java.util.Collections.singletonMap(
                    session.getInputNames().iterator().next(), input));
            float[][][] probs = (float[][][]) out.get(0).getValue();
            input.close();
            out.close();
            if (probs == null || probs.length == 0) return "";
            int T = probs[0].length;
            int C = probs[0][0].length;
            StringBuilder sb = new StringBuilder();
            int prev = -1;
            float minConf = 1f;
            for (int t = 0; t < T; t++) {
                int best = 0;
                float bestV = -1f;
                for (int c = 0; c < C; c++) {
                    float v = probs[0][t][c];
                    if (v > bestV) { bestV = v; best = c; }
                }
                if (best != 0 && bestV < minConf) minConf = bestV;
                if (best == 0 || best == prev) { prev = best; continue; }
                prev = best;
                String ch = charAt(best);
                if (ch == null || ch.isEmpty()) continue;
                sb.append(ch);
            }
            String raw = sb.toString();
            lastConf = minConf;
            Diag.log("paddle", "raw=" + raw + " minConf=" + minConf);
            return raw;
        } catch (Throwable t) {
            Diag.log("paddle", "read fail " + t);
            return "";
        }
    }

    /** حرف الموديل → نص (0 = blank، والباقي بترتيب القاموس). */
    private static String charAt(int idx) {
        if (dict == null) return null;
        int i = idx - 1;                     // 0 محجوز للـblank
        if (i >= 0 && i < dict.length) return dict[i];
        if (i == dict.length) return " ";     // المسافة المضافة
        return null;
    }

    /** يحول الأرقام العربية/الفارسية لـASCII، ويرفض أي حرف تاني. */
    static String toAsciiDigits(String raw) {
        if (raw == null) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c >= '0' && c <= '9') { sb.append(c); continue; }
            if (c >= '\u0660' && c <= '\u0669') { sb.append((char) ('0' + (c - '\u0660'))); continue; }
            if (c >= '\u06F0' && c <= '\u06F9') { sb.append((char) ('0' + (c - '\u06F0'))); continue; }
            if (c == ' ' || c == '-' || c == '\u200f' || c == '\u200e') continue;
            return "";                        // فيه حرف مش رقم → ارفض
        }
        return sb.toString();
    }
}
