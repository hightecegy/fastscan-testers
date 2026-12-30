package com.mahmoud.fastscanner;

import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Rect;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * قراءة رقم القرار من صورة الفاتورة:
 * 1) Tesseract (ara) بيلاقي كلمة «رقم» في سطر «قرار وزاري رقم» ويحدد مكانها.
 * 2) نقص سطر الرقم اللي على شمالها (RTL) — مش نسبة ثابتة من الصفحة.
 * 3) binarize + تقسيم جليفات + مطابقة قوالب الأرقام المحفوظة (بتتعلم من الإدخال اليدوي).
 * أي شك → بيرجع فاضي و«محتاج مراجعة».
 */
final class NumRead {

    private NumRead() {}

    static final int GRID = 16;
    static final int BITS = GRID * GRID;

    static final class Result {
        String number = "";
        String stripText = "";
        float similarity = 0f;
        int glyphs = 0;
        /** الرقم اتقبل بأغلبية ٢ من ٣ (مش بتطابق قراءتين بالضبط). */
        boolean majority = false;
        /** الصفحة فيها نص بس مفيش «قرار» ولا «وزاري» — للتشخيص في اللوج بس، مفيش أي حكم على الملف. */
        boolean notForm = false;
        /** ثقة القراءة اللي اتقبل بيها الرقم (0–1). */
        float conf = 0f;
        /** القراءات الثلاثة المختلفة (لما مفيش أغلبية) — أقرب 3 أرقام للاختيار. */
        java.util.List<String> cands = new java.util.ArrayList<String>();
    }

    /** مكان سطر الرقم اللي اتقبل — لإعادة قراءته لوحده (تصويت 1.6). */
    static int lastNumY0 = -1, lastNumY1 = -1;
    private static float lastConf = 0f;
    /** سطور آخر قراءة كاملة (بإحداثيات نسخة التحليل) + رقم السطر اللي اتقبل. */
    private static java.util.List<int[]> lastLines = null;
    private static int lastNumLine = -1;
    /** معامل تحويل إحداثيات نسخة التحليل → الصفحة الأصلية (scanPage بتصغّر الصفحة). */
    private static float lastScale = 1f;

    /** آخر شريط اتقرا فيه رقم (للتعلم من الإدخال اليدوي). */
    static Bitmap lastStrip = null;

    // ---------- تقسيم الجليفات ----------

    /** جليفات الأرقام في شريط (مرتبة من الشمال لليمين). */
    static List<int[]> glyphBoxes(Bitmap strip) {
        List<int[]> out = new ArrayList<int[]>();
        try {
            int w = strip.getWidth(), h = strip.getHeight();
            if (w < 20 || h < 8) return out;
            int[] px = new int[w * h];
            strip.getPixels(px, 0, w, 0, 0, w, h);
            int[] gray = new int[px.length];
            for (int i = 0; i < px.length; i++) {
                int c = px[i];
                gray[i] = (299 * ((c >> 16) & 0xFF) + 587 * ((c >> 8) & 0xFF) + 114 * (c & 0xFF)) / 1000;
            }
            int thr = otsu(gray);
            boolean[] dark = new boolean[gray.length];
            for (int i = 0; i < gray.length; i++) dark[i] = gray[i] < thr;
            boolean[] seen = new boolean[gray.length];
            List<int[]> comps = new ArrayList<int[]>();
            for (int x = 0; x < w; x++) {
                for (int y = 0; y < h; y++) {
                    int idx = y * w + x;
                    if (!dark[idx] || seen[idx]) continue;
                    int[] stack = new int[w * h];
                    int sp = 0;
                    stack[sp++] = idx;
                    seen[idx] = true;
                    int minX = x, maxX = x, minY = y, maxY = y, count = 0;
                    while (sp > 0) {
                        int cur = stack[--sp];
                        int cx = cur % w, cy = cur / w;
                        count++;
                        if (cx < minX) minX = cx;
                        if (cx > maxX) maxX = cx;
                        if (cy < minY) minY = cy;
                        if (cy > maxY) maxY = cy;
                        for (int dx = -1; dx <= 1; dx++) {
                            for (int dy = -1; dy <= 1; dy++) {
                                int nx = cx + dx, ny = cy + dy;
                                if (nx < 0 || ny < 0 || nx >= w || ny >= h) continue;
                                int ni = ny * w + nx;
                                if (dark[ni] && !seen[ni]) { seen[ni] = true; stack[sp++] = ni; }
                            }
                        }
                    }
                    if (count >= 12) comps.add(new int[]{minX, minY, maxX, maxY, count});
                }
            }
            if (comps.isEmpty()) return out;
            int maxH = 0;
            for (int[] c : comps) maxH = Math.max(maxH, c[3] - c[1] + 1);
            for (int[] c : comps) {
                int gh = c[3] - c[1] + 1, gw = c[2] - c[0] + 1;
                if (gh < maxH * 0.45) continue;       // نقط/شرطات صغيرة
                if (gw < 2) continue;
                out.add(c);
            }
            java.util.Collections.sort(out, new java.util.Comparator<int[]>() {
                @Override public int compare(int[] a, int[] b) { return a[0] - b[0]; }
            });
            return out;
        } catch (Throwable t) {
            Diag.log("numread", "segment fail " + t);
            return out;
        }
    }

    /** مئين سطوع بسيط (0..255) — للصفحات الغامقة. */
    private static int percentileOf(int[] gray, int pct) {
        int[] hist = new int[256];
        for (int g : gray) hist[g < 0 ? 0 : (g > 255 ? 255 : g)]++;
        int target = gray.length * pct / 100, acc = 0;
        for (int v = 0; v < 256; v++) {
            acc += hist[v];
            if (acc >= target) return v;
        }
        return 255;
    }

    private static int otsu(int[] gray) {
        int[] hist = new int[256];
        for (int g : gray) hist[Math.max(0, Math.min(255, g))]++;
        int total = gray.length;
        double sum = 0;
        for (int i = 0; i < 256; i++) sum += i * hist[i];
        double sumB = 0, max = -1;
        int wB = 0, thr = 128;
        for (int t = 0; t < 256; t++) {
            wB += hist[t];
            if (wB == 0) continue;
            int wF = total - wB;
            if (wF == 0) break;
            sumB += t * hist[t];
            double mB = sumB / wB, mF = (sum - sumB) / wF;
            double between = (double) wB * wF * (mB - mF) * (mB - mF);
            if (between > max) { max = between; thr = t; }
        }
        return thr;
    }

    /** بصمة 16×16 لجليف. */
    static String pattern(Bitmap strip, int[] box) {
        try {
            int gw = box[2] - box[0] + 1, gh = box[3] - box[1] + 1;
            Bitmap g = Bitmap.createBitmap(strip, box[0], box[1], gw, gh);
            Bitmap s = Bitmap.createScaledBitmap(g, GRID, GRID, true);
            if (s != g) g.recycle();
            int[] px = new int[BITS];
            s.getPixels(px, 0, GRID, 0, 0, GRID, GRID);
            s.recycle();
            int[] gray = new int[BITS];
            for (int i = 0; i < BITS; i++) {
                int c = px[i];
                gray[i] = (299 * ((c >> 16) & 0xFF) + 587 * ((c >> 8) & 0xFF) + 114 * (c & 0xFF)) / 1000;
            }
            int thr = otsu(gray);
            StringBuilder sb = new StringBuilder(BITS);
            for (int v : gray) sb.append(v < thr ? '1' : '0');
            return sb.toString();
        } catch (Throwable t) {
            return null;
        }
    }

    // ---------- القوالب ----------

    private static File tplFile(Context a) {
        File dir = new File(a.getFilesDir(), "tess");
        if (!dir.exists()) dir.mkdirs();
        return new File(dir, "templates.txt");
    }

    /** قوالب لكل رقم: 0..9 → قائمة بصمات. */
    static List<List<String>> loadTemplates(Context a) {
        List<List<String>> out = new ArrayList<List<String>>();
        for (int i = 0; i < 10; i++) out.add(new ArrayList<String>());
        try {
            File f = tplFile(a);
            if (!f.exists()) return out;
            java.io.BufferedReader r = new java.io.BufferedReader(new java.io.FileReader(f));
            String line;
            while ((line = r.readLine()) != null) {
                int tab = line.indexOf('\t');
                if (tab < 0) continue;
                int d = Integer.parseInt(line.substring(0, tab));
                String bits = line.substring(tab + 1).trim();
                if (d >= 0 && d < 10 && bits.length() == BITS) out.get(d).add(bits);
            }
            r.close();
        } catch (Throwable t) {
            Diag.log("numread", "templates load fail " + t);
        }
        return out;
    }

    private static void saveTemplates(Context a, List<List<String>> tpl) {
        try {
            FileOutputStream out = new FileOutputStream(tplFile(a));
            for (int d = 0; d < 10; d++) {
                for (String bits : tpl.get(d)) {
                    out.write((d + "\t" + bits + "\n").getBytes("UTF-8"));
                }
            }
            out.close();
        } catch (Throwable t) {
            Diag.log("numread", "templates save fail " + t);
        }
    }

    /** تعلّم: من شريط + الرقم اللي المستخدم كتبه → قوالب لكل جليف. */
    static int learn(Context a, Bitmap strip, String number) {
        try {
            if (strip == null || number == null || number.isEmpty()) return 0;
            List<int[]> boxes = glyphBoxes(strip);
            if (boxes.size() != number.length()) {
                Diag.log("numread", "learn skip glyphs=" + boxes.size() + " digits=" + number.length());
                return 0;
            }
            List<List<String>> tpl = loadTemplates(a);
            int learned = 0;
            for (int i = 0; i < boxes.size(); i++) {
                char ch = number.charAt(i);
                if (ch < '0' || ch > '9') continue;
                String bits = pattern(strip, boxes.get(i));
                if (bits == null) continue;
                int d = ch - '0';
                if (!tpl.get(d).contains(bits)) { tpl.get(d).add(bits); learned++; }
            }
            saveTemplates(a, tpl);
            Diag.log("numread", "learned " + learned + " templates");
            return learned;
        } catch (Throwable t) {
            Diag.log("numread", "learn fail " + t);
            return 0;
        }
    }

    /** قراءة الرقم: مسح نوافذ على سطور الصفحة بموديل Paddle، ثم قوالب كخطة بديلة. */
    static Result read(Context a, Bitmap strip) {
        Result res = new Result();
        try {
            if (strip == null) return res;
            String pd = PaddleNum.read(a, strip);
            if (pd != null && pd.length() >= 9) {
                res.number = pd;
                res.similarity = 1f;
                return res;
            }
            List<int[]> boxes = glyphBoxes(strip);
            res.glyphs = boxes.size();
            List<List<String>> tpl = loadTemplates(a);
            int total = 0;
            for (List<String> l : tpl) total += l.size();
            if (total < 10 || boxes.size() < 9) return res;
            StringBuilder sb = new StringBuilder();
            float minMargin = 1f;
            for (int[] box : boxes) {
                String bits = pattern(strip, box);
                if (bits == null) return res;
                int bestD = -1, bestDist = 999, secondDist = 999;
                for (int d = 0; d < 10; d++) {
                    for (String t : tpl.get(d)) {
                        int dist = hamming(bits, t);
                        if (dist < bestDist) { secondDist = bestDist; bestDist = dist; bestD = d; }
                        else if (dist < secondDist) secondDist = dist;
                    }
                }
                if (bestD < 0) return res;
                float margin = (secondDist - bestDist) / (float) Math.max(1, BITS);
                if (margin < minMargin) minMargin = margin;
                sb.append((char) ('0' + bestD));
            }
            res.number = sb.toString();
            res.similarity = minMargin;
            return res;
        } catch (Throwable t) {
            Diag.log("numread", "read fail " + t);
            return res;
        }
    }

    // ---------- binarization محلي (mean-C) ----------

    /** ثنائي محلي: كل بكسل أسود لو أقل من (متوسط النافذة − k*الانحراف). بيرجع 1=حبر. */
    static byte[] meanC(int[] gray, int W, int H, int win, float k) {
        byte[] out = new byte[W * H];
        int r = Math.max(3, win / 2);
        long[] sum = new long[W * H];
        long[] sq = new long[W * H];
        for (int y = 0; y < H; y++) {
            for (int x = 0; x < W; x++) {
                long v = gray[y * W + x];
                long a = v, b = v * v;
                if (x > 0) { a += sum[y * W + x - 1]; b += sq[y * W + x - 1]; }
                if (y > 0) { a += sum[(y - 1) * W + x]; b += sq[(y - 1) * W + x]; }
                if (x > 0 && y > 0) { a -= sum[(y - 1) * W + x - 1]; b -= sq[(y - 1) * W + x - 1]; }
                sum[y * W + x] = a; sq[y * W + x] = b;
            }
        }
        for (int y = 0; y < H; y++) {
            int y0 = Math.max(0, y - r), y1 = Math.min(H - 1, y + r);
            for (int x = 0; x < W; x++) {
                int x0 = Math.max(0, x - r), x1 = Math.min(W - 1, x + r);
                long a = sum[y1 * W + x1];
                long b = sq[y1 * W + x1];
                if (x0 > 0) { a -= sum[y1 * W + x0 - 1]; b -= sq[y1 * W + x0 - 1]; }
                if (y0 > 0) { a -= sum[(y0 - 1) * W + x1]; b -= sq[(y0 - 1) * W + x1]; }
                if (x0 > 0 && y0 > 0) { a += sum[(y0 - 1) * W + x0 - 1]; b += sq[(y0 - 1) * W + x0 - 1]; }
                int n = (x1 - x0 + 1) * (y1 - y0 + 1);
                double mean = a / (double) n;
                double var = Math.max(0, b / (double) n - mean * mean);
                double sd = Math.sqrt(var);
                out[y * W + x] = (byte) (gray[y * W + x] < mean - k * sd ? 1 : 0);
            }
        }
        return out;
    }

    /** سطور النص من إسقاط أفقي على الصورة الثنائية. */
    static List<int[]> linesFrom(byte[] bin, int W, int H) {
        int[] ink = new int[H];
        for (int y = 0; y < H; y++) {
            int c = 0;
            for (int x = 0; x < W; x++) if (bin[y * W + x] != 0) c++;
            ink[y] = c;
        }
        int[] sm = new int[H];
        for (int y = 0; y < H; y++) {
            int sum = 0, n = 0;
            for (int k = -2; k <= 2; k++) {
                int yy = y + k;
                if (yy < 0 || yy >= H) continue;
                sum += ink[yy]; n++;
            }
            sm[y] = sum / Math.max(1, n);
        }
        int peak = 0;
        for (int v : sm) if (v > peak) peak = v;
        smPeakWidth = peak;
        int rowThr = Math.max(2, (int) (peak * 0.12f));
        List<int[]> lines = new ArrayList<int[]>();
        int runStart = -1;
        for (int y = 0; y < H; y++) {
            boolean textRow = sm[y] > rowThr;
            if (textRow && runStart < 0) runStart = y;
            if (!textRow && runStart >= 0) {
                if (y - runStart >= 8) lines.add(new int[]{runStart, y});
                runStart = -1;
            }
        }
        if (runStart >= 0 && H - runStart >= 8) lines.add(new int[]{runStart, H});
        return (enhanced || splitLines) ? splitMerged(lines, sm, rowThr) : lines;
    }

    /**
     * صفوف الجدول الملزوقة بتطلع بلوك واحد طويل، وسطر «قرار وزاري رقم …» بيتوه جواه.
     * بنفصل البلوك الطويل عند الوديان (صفوف فاضية نسبيًا) بدل ما نسيبه سطر واحد.
     */
    /** أقصى عرض حبر ممكن في صف (لعرض الصفحة) — بيتحسب قبل التقسيم. */
    private static int smPeakWidth = 0;

    private static List<int[]> splitMerged(List<int[]> lines, int[] sm, int rowThr) {
        List<int[]> out = new ArrayList<int[]>();
        for (int[] ln : lines) {
            int y0 = ln[0], y1 = ln[1], hh = y1 - y0;
            if (hh < 30) { out.add(ln); continue; }
            int peak = 0;
            for (int y = y0; y < y1; y++) if (sm[y] > peak) peak = sm[y];
            int cutThr = Math.max(rowThr + 1, (int) (peak * 0.40f));
            // خطوط الجدول: صفوف فيها حبر بعرض الصفحة تقريبًا = فواصل صفوف أكيدة
            int ruleThr = (int) (smPeakWidth * 0.5f);
            if (ruleThr > 0) {
                int startR = y0;
                boolean any = false;
                for (int y = y0 + 3; y < y1 - 3; y++) {
                    if (sm[y] >= ruleThr && y - startR >= 10 && y1 - y >= 10) {
                        out.add(new int[]{startR, y});
                        startR = y + 1;
                        any = true;
                    }
                }
                if (any) {
                    if (y1 - startR >= 8) out.add(new int[]{startR, y1});
                    continue;
                }
            }
            int start = y0;
            for (int y = y0 + 5; y < y1 - 5; y++) {
                if (sm[y] <= cutThr && sm[y] <= sm[y - 1] && sm[y] <= sm[y + 1]) {
                    if (y - start >= 10 && y1 - y >= 10) {
                        out.add(new int[]{start, y});
                        start = y;
                    }
                }
            }
            if (y1 - start >= 10) out.add(new int[]{start, y1});
        }
        return out;
    }

    /** لف الصورة ٩٠/٢٧٠ درجة (صفحات ممسوحة بالعرض). */
    private static Bitmap rotateBitmap(Bitmap src, int deg) {
        try {
            android.graphics.Matrix m = new android.graphics.Matrix();
            m.postRotate(deg);
            return Bitmap.createBitmap(src, 0, 0, src.getWidth(), src.getHeight(), m, true);
        } catch (Throwable t) {
            return null;
        }
    }

    /** يختار مجموعة السطور المعقولة (٨–٤٥ سطر) بدل «الأكتر» اللي ممكن يكون ضجيج. */
    private static List<int[]> pickLines(List<int[]> global, List<int[]> local) {
        int g = global.size(), l = local.size();
        boolean gOk = g >= 8 && g <= 45, lOk = l >= 8 && l <= 45;
        if (gOk && lOk) return l >= g ? local : global;
        if (lOk) return local;
        if (gOk) return global;
        return g <= l ? global : local;
    }

    /** ثنائية محلية خفيفة: متوسط الخلفية على شبكة 32px ناقص هامش. */
    static byte[] adaptiveBin(int[] gray, int W, int H, int cell) {
        int gw = (W + cell - 1) / cell, gh = (H + cell - 1) / cell;
        int[] grid = new int[gw * gh];
        for (int gy = 0; gy < gh; gy++) {
            int y0 = gy * cell, y1 = Math.min(H, y0 + cell);
            for (int gx = 0; gx < gw; gx++) {
                int x0 = gx * cell, x1 = Math.min(W, x0 + cell);
                long sum = 0;
                int cnt = 0;
                for (int y = y0; y < y1; y++) {
                    int row = y * W;
                    for (int x = x0; x < x1; x++) { sum += gray[row + x]; cnt++; }
                }
                grid[gy * gw + gx] = cnt == 0 ? 255 : (int) (sum / cnt);
            }
        }
        byte[] out = new byte[W * H];
        for (int y = 0; y < H; y++) {
            int gy = Math.min(gh - 1, y / cell);
            int row = y * W;
            for (int x = 0; x < W; x++) {
                int gx = Math.min(gw - 1, x / cell);
                out[row + x] = (byte) (gray[row + x] < grid[gy * gw + gx] - 18 ? 1 : 0);
            }
        }
        return out;
    }

    /** تقدير الميل: الزاوية اللي بتدّي أكبر تباين في الإسقاط الأفقي. */
    static float estimateSkew(Bitmap page) {
        try {
            int w = page.getWidth(), h = page.getHeight();
            int sw = 700;
            Bitmap small = Bitmap.createScaledBitmap(page, sw, Math.max(1, h * sw / w), true);
            int W = small.getWidth(), H = small.getHeight();
            int[] px = new int[W * H];
            small.getPixels(px, 0, W, 0, 0, W, H);
            small.recycle();
            int[] gray = new int[px.length];
            for (int i = 0; i < px.length; i++) {
                int c = px[i];
                gray[i] = (299 * ((c >> 16) & 0xFF) + 587 * ((c >> 8) & 0xFF) + 114 * (c & 0xFF)) / 1000;
            }
            float best = 0f;
            double bestScore = -1;
            for (float ang = -12f; ang <= 12f; ang += 0.5f) {
                Bitmap rot = rotate(small0(gray, W, H), ang);
                int[] g2 = new int[rot.getWidth() * rot.getHeight()];
                rot.getPixels(g2, 0, rot.getWidth(), 0, 0, rot.getWidth(), rot.getHeight());
                rot.recycle();
                byte[] b = meanC(g2, rot.getWidth(), rot.getHeight(), 31, 0.2f);
                int[] ink = new int[rot.getHeight()];
                for (int y = 0; y < rot.getHeight(); y++) {
                    int c = 0;
                    for (int x = 0; x < rot.getWidth(); x++) if (b[y * rot.getWidth() + x] != 0) c++;
                    ink[y] = c;
                }
                double sc = 0;
                for (int y = 1; y < ink.length; y++) sc += Math.abs(ink[y] - ink[y - 1]);
                if (sc > bestScore) { bestScore = sc; best = ang; }
            }
            return best;
        } catch (Throwable t) {
            Diag.log("numread", "skew fail " + t);
            return 0f;
        }
    }

    private static Bitmap small0(int[] gray, int W, int H) {
        Bitmap b = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
        int[] px = new int[W * H];
        for (int i = 0; i < px.length; i++) {
            int v = gray[i];
            px[i] = 0xFF000000 | (v << 16) | (v << 8) | v;
        }
        b.setPixels(px, 0, W, 0, 0, W, H);
        return b;
    }

    static Bitmap rotate(Bitmap src, float deg) {
        try {
            if (Math.abs(deg) < 0.01f) return src;
            android.graphics.Matrix m = new android.graphics.Matrix();
            m.postRotate(deg);
            Bitmap out = Bitmap.createBitmap(src, 0, 0, src.getWidth(), src.getHeight(), m, true);
            return out == null ? src : out;
        } catch (Throwable t) {
            return src;
        }
    }

    /** قراءة خانة بمقياسين + تصويت. */
    static String readCellConsensus(Context a, Bitmap page, int[] box, int y0, int y1, int W, int H) {
        try {
            int cw = box[1] - box[0];
            int p2 = Math.max(4, (int) (cw * 0.10f));
            int x0 = Math.max(0, box[0] - p2), x1 = Math.min(W, box[1] + p2);
            Bitmap crop = Bitmap.createBitmap(page, x0, y0, x1 - x0, y1 - y0);
            java.util.Map<String, Integer> votes = new java.util.HashMap<String, Integer>();
            StringBuilder log = new StringBuilder();
            int[] scales = {2, 3};
            for (int sc : scales) {
                Bitmap big = Bitmap.createScaledBitmap(crop, crop.getWidth() * sc, crop.getHeight() * sc, true);
                String raw = PaddleNum.readRaw(a, big);
                big.recycle();
                String d = pickNumber(extractDigits(raw));
                log.append("[").append(sc).append("x:").append(d.isEmpty() ? "—" : d).append("]");
                if (!d.isEmpty()) votes.put(d, (votes.containsKey(d) ? votes.get(d) : 0) + 1);
            }
            crop.recycle();
            String win = "";
            int bestV = 0;
            for (java.util.Map.Entry<String, Integer> en : votes.entrySet()) {
                if (en.getValue() > bestV) { bestV = en.getValue(); win = en.getKey(); }
            }
            Diag.log("numread", "cell reads=" + log + " consensus=" + (bestV >= 2 ? win : "—"));
            return bestV >= 2 ? win : "";
        } catch (Throwable t) {
            return "";
        }
    }

    /** تقدير ميل سريع ورخيص: 11 لفّة على 500px، مقياس حِدّة الإسقاط، من غير أي ثنائية. */
    static float quickSkew(Bitmap page) {
        Bitmap small = null;
        try {
            int w = page.getWidth(), h = page.getHeight();
            int sw = 500;
            small = Bitmap.createScaledBitmap(page, sw, Math.max(1, h * sw / w), true);
            int W = small.getWidth(), H = small.getHeight();
            int[] px = new int[W * H];
            small.getPixels(px, 0, W, 0, 0, W, H);
            int[] gray = new int[px.length];
            for (int i = 0; i < px.length; i++) {
                int c = px[i];
                gray[i] = (299 * ((c >> 16) & 0xFF) + 587 * ((c >> 8) & 0xFF) + 114 * (c & 0xFF)) / 1000;
            }
            px = null;
            Bitmap base = small0(gray, W, H);
            float best = 0f;
            double bestScore = -1;
            for (float ang = -10f; ang <= 10.01f; ang += 2f) {
                Bitmap rot = rotate(base, ang);
                int RW = rot.getWidth(), RH = rot.getHeight();
                int[] g2 = new int[RW * RH];
                rot.getPixels(g2, 0, RW, 0, 0, RW, RH);
                if (rot != base) rot.recycle();
                int[] ink = new int[RH];
                for (int y = 0; y < RH; y++) {
                    int base0 = y * RW, sum = 0;
                    for (int x = 0; x < RW; x++) sum += 255 - ((g2[base0 + x] >> 16) & 0xFF);
                    ink[y] = sum;
                }
                double sc = 0;
                for (int y = 1; y < RH; y++) sc += Math.abs(ink[y] - ink[y - 1]);
                if (sc > bestScore) { bestScore = sc; best = ang; }
            }
            base.recycle();
            return best;
        } catch (Throwable t) {
            Diag.log("numread", "quickSkew fail " + t);
            return 0f;
        } finally {
            try { if (small != null) small.recycle(); } catch (Throwable ignored) {}
        }
    }

    /** نسخة معكوسة (للصفحات الغامقة). */
    static Bitmap invert(Bitmap src) {
        try {
            int W = src.getWidth(), H = src.getHeight();
            int[] px = new int[W * H];
            src.getPixels(px, 0, W, 0, 0, W, H);
            for (int i = 0; i < px.length; i++) {
                int c = px[i];
                int r = 255 - ((c >> 16) & 0xFF), g = 255 - ((c >> 8) & 0xFF), b = 255 - (c & 0xFF);
                px[i] = 0xFF000000 | (r << 16) | (g << 8) | b;
            }
            Bitmap out = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
            out.setPixels(px, 0, W, 0, 0, W, H);
            return out;
        } catch (Throwable t) {
            return src;
        }
    }

    /** نسخة تحليل صغيرة (≤1200px عرض) — الصفحة الكاملة ما تتلمسش غير للقص. */
    /** مقاس التحليل الافتراضي = نفس اللي كان بيقرا في vc265 (837–900px عرض). */
    // سقف عرض التحليل: بنحلل بدقة الصفحة الأصلية (مفيش تصغير لـ900 — التصغير كان بيقتل الأرقام)
    static final int ANALYSIS_W = 2000;
    /** سقف عرض أعلى للصور الطويلة (ارتفاع ≥ 2.5× العرض): السطور بتبقى رفيعة لو صغّرناها لـ2000. */
    static final int TALL_W = 2400;
    /** أقل ارتفاع سطر مقبول (بكسل على عرض 900) — تحته الأرقام أصغر من 14px. */
    static final int MIN_LINE_H = 18;
    /** أقل عرض صفحة أصلي مقبول — تحته الأرقام مش مقروءة بأمان. */
    static final int MIN_SRC_W = 1000;
    /** تحسينات كشف السطور — بتتشغّل من الإعدادات بس (مقفولة افتراضيًا زي vc270). */
    static boolean enhanced = false;
    /** فصل بلوكات الجدول في التمريرة الاحتياطية (المسار الافتراضي). */
    static boolean splitLines = false;
    /** >0: استخدم ثنائية محلية بالخلية دي بدل العتبة العامة (للصفحات اللي تباينها غير متساوي). */
    static int adaptiveCell = 0;
    /** سقف زمن قراءة الصفحة — ممنوع أي محاولة إضافية بعده. */
    static final long PAGE_READ_BUDGET_MS = 12000;
    private static long readDeadline = 0;
    static boolean overReadBudget() {
        return readDeadline > 0 && System.currentTimeMillis() > readDeadline;
    }
    /** مقياس احتياطي: 900px كان بيطلّع 16 سطر وسطر القرار على نفس الورقة (vc265). */
    static final int ANALYSIS_ALT = 900;

    /** قراءة سطر واحد: خانات من الإسقاط، قراءة واحدة لكل خانة، نص ASCII. */
    static String readLine(Context a, Bitmap img, int[] gray, int W, int H, int thr, int y0, int y1, int scale, int li, String tag) {
        lastLineConf = 0f;
        int lh = y1 - y0;
        if (lh < 10) return "";
        int pad = Math.max(2, (int) (lh * 0.2f));
        int yy0 = Math.max(0, y0 - pad), yy1 = Math.min(H, y1 + pad);
        List<int[]> cells = columnCells(gray, W, H, yy0, yy1, thr);
        StringBuilder joined = new StringBuilder();
        float anyConf = 0f, digitConf = 0f;
        for (int[] box : cells) {
            Bitmap c = null;
            try {
                c = Bitmap.createBitmap(img, box[0], yy0, box[1] - box[0], yy1 - yy0);
                if (scale > 1) {
                    Bitmap big = Bitmap.createScaledBitmap(c, c.getWidth() * scale, c.getHeight() * scale, true);
                    c.recycle();
                    c = big;
                }
                String raw = PaddleNum.readRaw(a, c);
                if (raw != null) joined.append(raw).append(' ');
                float cf = PaddleNum.lastConf;
                if (cf > anyConf) anyConf = cf;
                if (raw != null && digitCount(raw) >= 8 && cf > digitConf) digitConf = cf;
            } catch (Throwable ignored) {
            } finally {
                try { if (c != null) c.recycle(); } catch (Throwable ignored) {}
            }
        }
        String rawJoined = normArabic(joined.toString());
        // هل السطر فيه حروف عربية؟ (سطر أرقام صافية معناها كلمة «قرار» مش متقراية)
        String lettersOnly = rawJoined.replaceAll("[0-9\\s\u0660-\u0669\u06F0-\u06F9]", "");
        lastHadLetters = lettersOnly.length() > 0;
        String ascii = digitsToAscii(rawJoined);
        lastLineConf = digitConf > 0f ? digitConf : anyConf;
        if (li < 8) Diag.log("numread", tag + " L" + li + "=" + ascii);
        return ascii;
    }

    /** نفس السطر كخلية واحدة عريضة (من أول عمود حبر لآخره) — بترجّع الكلمة والأرقام مع بعض. */
    static String readLineWide(Context a, Bitmap img, int[] gray, int W, int H, int thr,
                               int y0, int y1, int li, String tag) {
        lastLineConf = 0f;
        int lh = y1 - y0;
        if (lh < 10) return "";
        int pad = Math.max(2, (int) (lh * 0.2f));
        int yy0 = Math.max(0, y0 - pad), yy1 = Math.min(H, y1 + pad);
        int x0 = W, x1 = 0;
        for (int x = 0; x < W; x++) {
            for (int y = yy0; y < yy1; y++) {
                if (gray[y * W + x] < thr) {
                    if (x < x0) x0 = x;
                    if (x > x1) x1 = x;
                    break;
                }
            }
        }
        if (x1 - x0 < 25) return "";
        Bitmap c = null;
        try {
            c = Bitmap.createBitmap(img, x0, yy0, x1 - x0, yy1 - yy0);
            String raw = PaddleNum.readRaw(a, c);
            lastLineConf = PaddleNum.lastConf;
            String joined = raw == null ? "" : raw;
            Diag.log("numread", tag + " W=" + digitsToAscii(normArabic(joined)));
            return digitsToAscii(normArabic(joined));
        } catch (Throwable t) {
            return "";
        } finally {
            try { if (c != null) c.recycle(); } catch (Throwable ignored) {}
        }
    }

    /** مسار واحد: ثنائية Otsu → سطور → خانات → رقم، وبتأكيد بقراءة تانية لنفس السطر قبل القبول. */
    /** آخر عدد حروف اتقرأ في أي محاولة — لتمييز «صورة سيئة» من «رقم مش موجود». */
    static int lastTextLen = 0;
    /** سنة الفاتورة المقروءة من نفس الصفحة (0 = مش معروفة) — بنستخدمها للتحقق المتقاطع. */
    static int pageYear = 0;
    /** ثقة قراءة سنة الفاتورة (0..1) — سنة مقروءة بثقة 0.5 مش حقيقة ترفض رقم بثقة 0.9. */
    static float pageYearConf = 0f;
    /** سنة تاريخ القرار الوزاري (نفس سطر رقم القرار) — الفحص الأساسي. */
    static int decreeYear = 0;
    static float decreeYearConf = 0f;
    /** سنة تاريخ الفاتورة نفسه (السطر اللي فيه «تاريخ الفاتورة») — احتياطي أول. */
    static int invoiceYear = 0;
    static float invoiceYearConf = 0f;
    /** تواريخ تانية على الصفحة (احتياطي بس لما تاريخ الفاتورة مش موجود). */
    private static final int FB_MAX = 6;
    static final int[] fbYears = new int[FB_MAX];
    static final float[] fbConfs = new float[FB_MAX];
    static int fbCount = 0;
    /** محاولة الإضاءة المتظبطة اتعملت خلاص للملف ده؟ (مرة واحدة لكل ملف مش لكل استدعاء) */
    static boolean lightRetryUsed = false;
    /** ثقة آخر سطر اتقرأ = أعلى ثقة بين خلاياه اللي فيها 8 أرقام أو أكتر (خانة الرقم نفسها). */
    static float lastLineConf = 0f;
    /** القراءات المختلفة لما مفيش أغلبية — بتتعرض كاقتراحات على الكارت. */
    static final java.util.List<String> lastCandidates = new java.util.ArrayList<String>();
    /** الرقم الأخير اتقبل بأغلبية ٢/٣ (مش بتطابق تام)؟ */
    static boolean lastMajority = false;
    /** آخر سطر اتقرا: هل كان فيه حروف؟ (لتمييز سطر أرقام صافية زي سطر رقم القرار) */
    static boolean lastHadLetters = false;

    /** كل النص الخام اللي اتقرا في المحاولة الحالية (لاتجاه الصفحة وللتشخيص). */
    static final StringBuilder lastText = new StringBuilder();

    private static final String[] AR_WORDS = {
        "قرار","وزاري","رقم","القومي","وزارة","الصحة","اسم","المريض","تاريخ","فاتورة",
        "اجمالي","رئيس","حسابات","المرضى","محافظة","مديرية","مستشفى","التامين","الصحية",
        "ادارة","طبيب","مبلغ","جنيه","بيانات","الكود","العنوان","الاسم","قيمة","المبلغ",
        "عدد","صفحة","العلاج","الدواء","جرعة","صنف"
    };

    /** كام كلمة عربية سليمة في النص (بعد التطبيع) — مؤشر إن الاتجاه صح. */
    static int arabicWordScore(String t) {
        if (t == null || t.isEmpty()) return 0;
        String n = normArabic(t);
        int hits = 0;
        for (String tok : n.split("[^\u0621-\u064A]+")) {
            if (tok.length() < 3) continue;
            for (String w : AR_WORDS) if (tok.equals(normArabic(w))) { hits++; break; }
        }
        return hits;
    }

    /** عدد الأرقام في نص خام (عربي/فارسي/ASCII). */
    private static int digitCount(String s) {
        if (s == null) return 0;
        int n = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if ((c >= '0' && c <= '9') || (c >= '\u0660' && c <= '\u0669') || (c >= '\u06F0' && c <= '\u06F9')) n++;
        }
        return n;
    }

    /**
     * فحص السنة بياخد تاريخ الفاتورة نفسه بس (السطر اللي فيه «تاريخ الفاتورة»).
     * تاريخ القرار وتواريخ العلاج/الصلاحية ما بيدخلوش الفحص. لو تاريخ الفاتورة مش موجود،
     * بنرجع لتواريخ الصفحة التانية وبنختار الأقرب لسنة الرقم اللي بنفحصه.
     */
    static void noteYear(String text, float conf) {
        if (text == null || text.isEmpty()) return;
        boolean invoice = NumPick.isInvoiceDateLine(text);
        boolean decree = !invoice && NumPick.isDecisionDateLine(text);
        int y = NumPick.yearFromDates(text);
        // التاريخ بيتقرا ساعات برقم زيادة (202612140 = 2026/12/14 + صفر):
        // بنقبله كتاريخ لو أول 8 أرقام منه تاريخ صحيح — على سطر القرار أو الفاتورة بس.
        if (y <= 0 && (invoice || decree)) y = NumPick.yearFromLooseDate(text);
        if (y <= 0) return;
        // سنة مستحيلة = قراءة غلط: نصحّحها (3↔2، 6↔5، 8↔0) أو نتجاهلها خالص
        // (pageYear بيفضل 0 = مفيش فحص سنة، ومش بنسجّل سنة مستحيلة توجّه اختيار المرشح).
        if (!NumPick.isPlausibleYear(y)) {
            int fixed = NumPick.fixImplausibleYear(y);
            Diag.log("numread", "yearcheck: invoice year " + y
                    + (fixed > 0 ? " → " + fixed + " (تصحيح أرقام)" : " مش معقولة — اتجاهلت"));
            if (fixed <= 0) return;
            y = fixed;
        }
        if (decree) {
            // تاريخ القرار ملزوق بالرقم نفسه → أوثق تاريخ على الصفحة، وهو اللي يحكم الفحص
            if (decreeYear == 0 || conf > decreeYearConf) {
                decreeYear = y; decreeYearConf = conf;
                Diag.log("numread", "yearcheck: decree date year=" + y + " conf="
                        + String.format(java.util.Locale.US, "%.2f", conf) + " (سطر القرار)");
            }
        } else if (invoice) {
            // الأعلى ثقة هو اللي يثبّت تاريخ الفاتورة، مش أول قراءة
            if (invoiceYear == 0 || conf > invoiceYearConf) {
                invoiceYear = y; invoiceYearConf = conf;
                Diag.log("numread", "yearcheck: invoice date year=" + y + " conf="
                        + String.format(java.util.Locale.US, "%.2f", conf) + " (سطر «تاريخ الفاتورة»)");
            }
        } else {
            addFallbackYear(y, conf);   // تواريخ العلاج/الصلاحية — مش بتدخل الفحص
        }
        resolveYear();
    }

    private static void addFallbackYear(int y, float conf) {
        for (int i = 0; i < fbCount; i++) {
            if (fbYears[i] == y) { if (conf > fbConfs[i]) fbConfs[i] = conf; return; }
        }
        if (fbCount < FB_MAX) { fbYears[fbCount] = y; fbConfs[fbCount] = conf; fbCount++; }
        else {
            int lo = 0;
            for (int i = 1; i < FB_MAX; i++) if (fbConfs[i] < fbConfs[lo]) lo = i;
            if (conf > fbConfs[lo]) { fbYears[lo] = y; fbConfs[lo] = conf; }
        }
    }

    /** pageYear = تاريخ القرار، وإلا تاريخ الفاتورة، وإلا أعلى ثقة بين التواريخ التانية. */
    private static void resolveYear() {
        if (decreeYear > 0) { pageYear = decreeYear; pageYearConf = decreeYearConf; return; }
        if (invoiceYear > 0) { pageYear = invoiceYear; pageYearConf = invoiceYearConf; return; }
        int by = 0; float bc = 0f;
        for (int i = 0; i < fbCount; i++) if (fbConfs[i] > bc) { bc = fbConfs[i]; by = fbYears[i]; }
        pageYear = by; pageYearConf = bc;
    }

    /**
     * سنة الفحص: تاريخ القرار الوزاري (ملزوق بالرقم) → تاريخ الفاتورة → ولا حاجة.
     * أي تاريخ تالت (علاج/صلاحية) مش بيدخل الفحص خالص: تاريخ مالوش علاقة بالرقم
     * مايقدرش يرفضه (ده اللي كان بيحصل مع 23/08/2036).
     */
    static float checkYearConf = 0f;
    static int yearForCheck(int candYear) {
        if (decreeYear > 0) { checkYearConf = decreeYearConf; return decreeYear; }
        if (invoiceYear > 0) { checkYearConf = invoiceYearConf; return invoiceYear; }
        checkYearConf = 0f;
        return 0;
    }


    /** بادَل بيخلط: كلمات معكوسة وكلمات سليمة في نفس السطر → نصلّح كل كلمة لوحدها. */
    static String unmirror(String t) {
        if (t == null || t.isEmpty()) return "";
        String[] toks = t.split("(?<=[^\u0621-\u064A])|(?=[^\u0621-\u064A])");
        StringBuilder sb = new StringBuilder();
        int words = 0, flipped = 0;
        for (String tok : toks) {
            if (tok == null || tok.isEmpty()) continue;
            if (!tok.matches(".*[\u0621-\u064A].*")) { sb.append(tok); continue; }
            words++;
            String rev = new StringBuilder(tok).reverse().toString();
            if (arabicWordScore(rev) > arabicWordScore(tok)) { sb.append(rev); flipped++; }
            else sb.append(tok);
        }
        String out = sb.toString();
        if (words >= 3 && flipped * 10 >= words * 6) {
            String[] parts = out.split("(?<=[^\u0621-\u064A])|(?=[^\u0621-\u064A])");
            StringBuilder rv = new StringBuilder();
            for (int i = parts.length - 1; i >= 0; i--) rv.append(parts[i]);
            out = rv.toString();
        }
        return out;
    }

    /** الاتجاه الصح: الأصلي ولا المقلوب — اللي فيه كلمات عربية سليمة أكتر. */
    static String bestDirection(String t) {
        if (t == null || t.trim().isEmpty()) return "";
        String rev = unmirror(t);
        return arabicWordScore(rev) > arabicWordScore(t) ? rev : t;
    }

    private static String analyze(Context a, Bitmap img, String tag, boolean strong) {
        lastText.setLength(0);
        int W = img.getWidth(), H = img.getHeight();
        int[] px = new int[W * H];
        img.getPixels(px, 0, W, 0, 0, W, H);
        int[] gray = new int[px.length];
        for (int i = 0; i < px.length; i++) {
            int c = px[i];
            gray[i] = (299 * ((c >> 16) & 0xFF) + 587 * ((c >> 8) & 0xFF) + 114 * (c & 0xFF)) / 1000;
        }
        px = null;
        // الصفحات الغامقة (mean<200): نمدّ التباين قبل الـbinarize عشان الخطوط تتلقط
        // (كانت صفحة mean=177 بتطلع منها سطرين بس). ده على نسخة التحليل بس — الصفحة المحفوظة ما تتلمسش.
        long sum = 0;
        for (int g : gray) sum += g;
        double meanGray = gray.length == 0 ? 0 : sum / (double) gray.length;
        if (meanGray < 200) {
            int paperLum = percentileOf(gray, 90);
            if (paperLum > 40) {
                double k = Math.min(2.4, 238.0 / paperLum);
                if (k > 1.02) {
                    for (int i = 0; i < gray.length; i++) {
                        int v = (int) Math.round(gray[i] * k);
                        gray[i] = v > 255 ? 255 : (v < 0 ? 0 : v);
                    }
                    Diag.log("numread", tag + " contrast stretch x" + Math.round(k * 100) / 100.0
                            + " mean=" + Math.round(meanGray) + " paper=" + paperLum);
                }
            }
        }
        int thr = otsu(gray);
        byte[] bin;
        if (strong) {
            bin = meanC(gray, W, H, 61, 0.12f);
        } else {
            bin = new byte[W * H];
            for (int i = 0; i < gray.length; i++) bin[i] = (byte) (gray[i] < thr ? 1 : 0);
        }
        List<int[]> lines;
        if (enhanced) {
            List<int[]> linesGlobal = linesFrom(bin, W, H);
            bin = null;
            // تمريرة تانية بثنائية محلية (شبكة 32px) — المناطق اللي تباينها أقل بتضيع في العتبة العامة
            List<int[]> linesLocal = linesFrom(adaptiveBin(gray, W, H, 32), W, H);
            lines = pickLines(linesGlobal, linesLocal);
            Diag.log("numread", tag + " lines=" + lines.size() + " (otsu=" + linesGlobal.size()
                    + " local=" + linesLocal.size() + ") thr=" + thr + " " + W + "x" + H);
            StringBuilder rg = new StringBuilder("ranges=");
            for (int i = 0; i < lines.size() && i < 20; i++) {
                if (i > 0) rg.append(',');
                rg.append(lines.get(i)[0]).append('-').append(lines.get(i)[1]);
            }
            Diag.log("numread", tag + " " + rg);
        } else {
            if (adaptiveCell > 0) {
                bin = null;
                lines = linesFrom(adaptiveBin(gray, W, H, adaptiveCell), W, H);
                Diag.log("numread", tag + " lines=" + lines.size() + " (adaptive " + adaptiveCell
                        + ") thr=" + thr + " " + W + "x" + H);
            } else {
                lines = linesFrom(bin, W, H);
                bin = null;
                Diag.log("numread", tag + " lines=" + lines.size() + " thr=" + thr + " " + W + "x" + H);
            }
        }
        String fallback = "";
        int limit = Math.min(lines.size(), 25);
        // ترتيب القراءة: السطور اللي فيها مكوّنات رقمية الأول (سطر الرقم عادةً)،
        // والباقي مؤجّل لآخر القائمة — بيتأجل مش بيتشال، فبيتقرا لو اللي قبله ما جابش رقم.
        int[] blobCounts = new int[limit];
        int[] clusters = new int[limit];
        int[] order = LineOrder.order(gray, W, H, thr, lines, limit, blobCounts, clusters);
        int candCount = 0;
        for (int i = 0; i < limit; i++) if (blobCounts[i] >= LineOrder.MIN_BLOBS) candCount++;
        Diag.log("numread", tag + " order=" + LineOrder.describe(order, candCount)
                + " (cand=" + candCount + "/" + limit + ")");
        for (int oi = 0; oi < order.length; oi++) {
            int li = order[oi];
            if (overReadBudget()) {
                Diag.log("numread", tag + " stop: budget " + PAGE_READ_BUDGET_MS + "ms");
                break;
            }
            int y0 = lines.get(li)[0], y1 = lines.get(li)[1];
            // حارس الدقة: سطر أقصر من 18px (عرض 900) = أرقام < 14px → مستحيل تتقري بأمان
            if (y1 - y0 < MIN_LINE_H) continue;
            String ascii = bestDirection(readLine(a, img, gray, W, H, thr, y0, y1, 1, li, tag));
            if (ascii != null && !ascii.trim().isEmpty()) { lastText.append(ascii).append(' '); noteYear(ascii, lastLineConf); }
            boolean letters1 = lastHadLetters;
            noteLongRuns(ascii);
            lastTextLen += ascii.replaceAll("\\s", "").length();
            String num = regexDecision(ascii);
            // لو السطر مطلعش حروف ولا رقم: بنعيد قراءته كخلية واحدة عريضة.
            // (خانات «قرار وزاري رقم» لما تتقسم أعمدة الكلمة نفسها بتضيع، والقراءة العريضة بترجّعها.)
            // رقم مقصوص (9–11 رقم بيبدأ بـ20 على سطر «قرار/وزاري») = السطر اتقطع → إعادة قراءة عريضة
            boolean truncated = num.isEmpty() && hasDecisionKeyword(ascii) && truncatedCandidate(ascii);
            if (truncated) {
                Diag.log("numread", tag + " truncated candidate on keyword line — إعادة قراءة عريضة");
            }
            if (num.isEmpty() && ((enhanced && !letters1 && ascii.replaceAll("[^0-9]", "").length() >= 4)
                    || truncated)) {
                String wide = bestDirection(readLineWide(a, img, gray, W, H, thr, y0, y1, li, tag + "w"));
                String wideNum = regexDecision(wide);
                if (!wideNum.isEmpty()) {
                    ascii = wide;
                    num = wideNum;
                }
            }
            if (num.isEmpty()) continue;
            // قراءة واحدة + ثقة: لو الثقة ≥ 0.85 نكتفي بالقراءة الأولى (سرعة)،
            // وأقل من كده = نعيد القراءة بمقاس تاني وعتبة تالتة ونصوّت زي الأول.
            int kw1 = kwHit(ascii);
            float conf1 = confidence(num, ascii, kw1);
            if (isCleanRead(num, ascii, kw1)) {
                Diag.log("numread", tag + " single-read conf=" + Math.round(conf1 * 100) / 100.0
                        + " num=" + num + " line=" + li + " (قراءة نضيفة)");
                lastMajority = false;
                lastConf = conf1;
                lastNumY0 = lines.get(li)[0];
                lastNumY1 = lines.get(li)[1];
                lastLines = lines;
                lastNumLine = li;
                return num;
            }
            // مش نضيفة → تصويت 3 قراءات (زي 455): نفس السطر، مقاس 2، وبعتبة تانية
            Diag.log("numread", "vote: first read not clean conf="
                    + String.format(java.util.Locale.US, "%.2f", conf1)
                    + " kw=" + kw1 + " → 3 reads");
            String ascii2 = bestDirection(readLine(a, img, gray, W, H, thr, y0, y1, 2, li, tag + "v2"));
            String num2 = regexDecision(ascii2);
            int thr3 = Math.max(40, Math.min(240, Math.round(thr * 0.88f)));
            String ascii3 = bestDirection(readLine(a, img, gray, W, H, thr3, y0, y1, 1, li, tag + "v3"));
            String num3 = regexDecision(ascii3);
            Diag.log("numread", tag + " verify=" + (num2.isEmpty() ? "—" : num2) + " first=" + num + " line=" + li);
            // الكلمة ممكن تتقري غلط في قراءة وتصح في قراءة تانية من نفس السطر → بنفحص التلاتة
            int kw = kwHit(ascii);
            if (kw == 0) kw = kwHit(ascii2);
            if (kw == 0) kw = kwHit(ascii3);
            String pick = "";
            String agreed = "";
            if (!num.isEmpty() && num.equals(num2) && num.equals(num3)) { pick = num; agreed = "3/3"; }
            else if (!num.isEmpty() && (num.equals(num2) || num.equals(num3))) { pick = num; agreed = "2/3"; }
            else if (!num2.isEmpty() && num2.equals(num3)) { pick = num2; agreed = "2/3"; }
            String votes = num + "," + (num2.isEmpty() ? "—" : num2) + "," + (num3.isEmpty() ? "—" : num3);
            if (!pick.isEmpty() && kw != 0) {
                float confPick = confidence(pick, ascii, kw);
                boolean low = confPick < 0.85f;
                Diag.log("numread", "vote: " + agreed + " agree conf="
                        + String.format(java.util.Locale.US, "%.2f", confPick)
                        + " → accept" + (low ? " (low conf)" : "") + " num=" + pick
                        + " line=" + li + " [قرار]");
                lastMajority = "2/3".equals(agreed);
                lastConf = confPick;
                lastNumY0 = lines.get(li)[0];
                lastNumY1 = lines.get(li)[1];
                lastLines = lines;
                lastNumLine = li;
                lastCandidates.clear();
                return pick;
            }
            if (!pick.isEmpty()) {
                Diag.log("numread", "vote: " + agreed + " agree بس مفيش كلمة قرار → مراجعة num=" + pick);
                if (fallback.isEmpty()) fallback = pick;   // ممكن نلاقي سطر «قرار وزاري رقم» بعده
                continue;
            }
            collectCandidates(num, num2, num3);
            Diag.log("numread", "vote: no majority (" + votes + ") → محتاج مراجعة");
            lastMajority = false;
            break;
        }
        // رقم من غير سطر «قرار/وزاري» = مش بنقبله (رقم غلط أسوأ من «محتاج مراجعة»)
        if (!fallback.isEmpty()) Diag.log("numread", "rejected fallback line number=" + fallback);
        return "";
    }

    /** أقرب 3 أرقام مختلفة من القراءات التلاتة — اللي سنته معقولة الأول. */
    private static void collectCandidates(String a1, String a2, String a3) {
        lastCandidates.clear();
        String[] all = {a1, a2, a3};
        java.util.List<String> ok = new java.util.ArrayList<String>();
        java.util.List<String> rest = new java.util.ArrayList<String>();
        for (String v : all) {
            if (v == null || v.isEmpty()) continue;
            if (ok.contains(v) || rest.contains(v)) continue;
            if (NumPick.decisionYearOk(v)) ok.add(v); else rest.add(v);
        }
        for (String v : ok) { if (lastCandidates.size() < 3) lastCandidates.add(v); }
        for (String v : rest) { if (lastCandidates.size() < 3) lastCandidates.add(v); }
    }

    /**
     * قراءة نضيفة = 12 رقم + سنة معقولة + كلمة «قرار/وزاري» على نفس السطر + مش ملزوقة برقم أطول.
     * دي الحالة الوحيدة اللي بتقبل من قراءة واحدة من غير تصويت.
     */
    static boolean isCleanRead(String num, String line, int kw) {
        if (num == null || num.isEmpty() || kw == 0) return false;
        String d = digitsToAscii(num).replaceAll("[^0-9]", "");
        if (!NumPick.decisionYearOk(d)) return false;
        try {
            if (gluedToLongerRun(digitsToAscii(line), d) || gluedToPageRun(d)) return false;
        } catch (Throwable ignored) { return false; }
        return true;
    }

    /**
     * ثقة قراءة واحدة (0–1). البناء: صرامة الشكل + وجود كلمة «قرار/وزاري» في نفس السطر
     * + إن الرقم مش ملزوق برقم أطول (رقم قومي مقروء ناقص).
     * 12 رقم بسنة معقولة (2020 → سنة الجهاز+1) مع كلمة القرار = 0.94 → تتقبل من قراءة واحدة.
     * من غير كلمة = 0.72 → تعيد وتصوّت. طول تاني = 0.55 أو أقل.
     */
    static float confidence(String num, String line, int kw) {
        if (num == null || num.isEmpty()) return 0f;
        String d = digitsToAscii(num).replaceAll("[^0-9]", "");
        boolean strict = NumPick.decisionYearOk(d);
        boolean loose = acceptable(d) && d.startsWith("20");
        float c;
        if (strict) c = kw != 0 ? 0.94f : 0.72f;
        else if (loose) c = kw != 0 ? 0.80f : 0.55f;
        else c = 0.30f;
        try {
            if (line != null && (gluedToLongerRun(digitsToAscii(line), d) || gluedToPageRun(d))) c -= 0.25f;
        } catch (Throwable ignored) {}
        if (c < 0f) c = 0f;
        if (c > 1f) c = 1f;
        return c;
    }

    /** فيه تسلسل 9–11 رقم بيبدأ بـ20 ومش جزء من رقم أطول؟ (علامة إن الرقم اتقطع) */
    private static boolean truncatedCandidate(String t) {
        if (t == null) return false;
        String a = digitsToAscii(t);
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("(?<![0-9])(20[0-9]{7,9})(?![0-9])").matcher(a);
        return m.find();
    }

    /** السطر فيه «قرار وزاري رقم» (أو المعكوس)؟ */
    private static boolean hasDecisionKeyword(String t) {
        return kwHit(t) != 0;
    }

    /**
     * 0 = الكلمة مش موجودة · 1 = موجودة عادي · 2 = موجودة بس معكوسة.
     * الـOCR بيرجّع العربي مقلوب الحروف أحيانًا («قرار وزاري رقم» → «مقر يرازو رارق»)
     * وكمان بيقسّم الكلمة بمسافة («را رف»)، فبنفحص: النص زي ما هو، والنص من غير مسافات،
     * والنص مقلوب (وكمان مقلوب من غير مسافات). مفيش أي توسيع تاني: نفس الكلمات بس.
     */
    private static int kwHit(String t) {
        if (t == null) return 0;
        if (kwDirect(t)) return 1;
        String r = new StringBuilder(t).reverse().toString();
        if (kwDirect(r)) return 2;
        return 0;
    }

    private static boolean kwDirect(String t) {
        if (t == null) return false;
        String s = t.replace(" ", "").replace("\u00A0", "").replace("\u200F", "").replace("\u200E", "");
        return s.contains("قرار") || s.contains("رارق")
                || s.contains("وزاري") || s.contains("يرازو") || s.contains("وزارى");
    }

    /** المسار الكامل: مسار واحد على نسخة صغيرة، ولو مفيش رقم وميل ≥2° → لفّة واحدة بس للنسخة الصغيرة. */
    /**
     * مسح صفوف سريع: يحدد السطور بنفس كاشف p1 (25 سطر عادة)، يفلترها هندسيًا
     * (سطر فيه 9–16 مكوّن بشكل رقم)، ويقرا السطور المرشحة بس بالدقة الكاملة.
     */
    static Result stripScan(Context a, Bitmap page) {
        Result out = new Result();
        if (page == null) return out;
        // طبقة أمان تانية: نفس حارس المصدر الصغير — أي صفحة أضيق من 1000px ترجع «محتاج مراجعة»
        if (page.getWidth() < MIN_SRC_W) {
            Diag.log("numread", "stripScan: " + page.getWidth() + "px < " + MIN_SRC_W + " → review (too small)");
            out.stripText = "stripScan: المصدر صغير (" + page.getWidth() + "px)";
            return out;
        }
        long t0 = System.currentTimeMillis();
        final long cap = 6000;
        int W = page.getWidth(), H = page.getHeight();
        int[] px = new int[W * H];
        page.getPixels(px, 0, W, 0, 0, W, H);
        int[] gray = new int[px.length];
        for (int i = 0; i < px.length; i++) {
            int c = px[i];
            gray[i] = (299 * ((c >> 16) & 0xFF) + 587 * ((c >> 8) & 0xFF) + 114 * (c & 0xFF)) / 1000;
        }
        px = null;
        long sum = 0;
        for (int g : gray) sum += g;
        int mean = (int) (sum / Math.max(1, gray.length));
        int thr = Math.max(60, Math.min(220, mean - 25));
        // نافذة بارتفاع سطر تقريبي، تتحرك بنص ارتفاعها على منطقة الجدول
        byte[] bin = new byte[W * H];
        for (int i = 0; i < gray.length; i++) bin[i] = (byte) (gray[i] < thr ? 1 : 0);
        List<int[]> lines = linesFrom(bin, W, H);
        java.util.List<Integer> hs = new java.util.ArrayList<Integer>();
        for (int[] L : lines) if (L[1] - L[0] >= 12) hs.add(L[1] - L[0]);
        java.util.Collections.sort(hs);
        int med = hs.isEmpty() ? 34 : hs.get(hs.size() / 2);
        int bandH = Math.max(30, Math.round(med * 1.3f));
        int yFrom = (int) (H * 0.26), yTo = (int) (H * 0.64);
        // النوافذ = السطور المكتشفة جوه المنطقة (مش خطوة ثابتة). الصور الطويلة كانت بتطلع صفر نوافذ
        // لأن band كان بيكبر مع الصورة (5197 → band 3394 > المنطقة كلها).
        int minLineH = Math.max(12, med / 3);
        java.util.List<int[]> winList = new java.util.ArrayList<int[]>();
        for (int[] L : lines) {
            if (L[1] - L[0] < minLineH) continue;
            if (L[0] >= yFrom && L[1] <= yTo) winList.add(L);
        }
        String regionNote = "26-64%";
        if (winList.isEmpty()) {
            // صورة فيها هوامش/خلفية: الصفحة مش على حدود الصورة → نوسّع ونعيد الحساب
            for (int[] L : lines) {
                if (L[1] - L[0] < minLineH) continue;
                if (L[0] >= (int) (H * 0.08) && L[1] <= (int) (H * 0.92)) winList.add(L);
            }
            regionNote = "8-92% (موسّعة)";
        }
        if (winList.size() > 28) winList = winList.subList(0, 28);
        Diag.log("numread", "stripScan: " + W + "x" + H + " lines=" + lines.size() + " med=" + med
                + " band=" + bandH + " wins=" + winList.size() + " region=" + regionNote + " thr=" + thr);
        int wins = 0;
        boolean prevKw = false;
        for (int wi = 0; wi < winList.size(); wi++) {
            if (System.currentTimeMillis() - t0 > cap) { Diag.log("numread", "stripScan: cap"); break; }
            wins++;
            final int y = winList.get(wi)[0];
            final int yEnd = winList.get(wi)[1];
            String txt = readLine(a, page, gray, W, H, thr, y, yEnd, 3, 0, "win");
            if (txt == null || txt.trim().isEmpty()) continue;
            String dir = bestDirection(txt);
            String nrm = normArabic(dir);
            boolean kw = nrm.contains(normArabic("قرار")) || nrm.contains(normArabic("وزار"));
            String num = regexDecision(dir);
            if (!kw && num.isEmpty()) continue;
            Diag.log("numread", "stripScan win y=" + y + "-" + yEnd + " kw=" + kw
                    + " num=" + (num.isEmpty() ? "—" : num) + " txt="
                    + (dir.length() > 60 ? dir.substring(0, 60) : dir));
            boolean acceptKw = kw || prevKw;
            prevKw = kw;
            if (!num.isEmpty() && acceptKw) {
                String wide = readLineWide(a, page, gray, W, H, thr, y, yEnd, 0, "wide");
                String wnum = "";
                if (wide != null && !wide.trim().isEmpty()) {
                    wnum = regexDecision(bestDirection(wide));
                }
                Diag.log("numread", "stripScan wide y=" + y + " num=" + (wnum.isEmpty() ? "—" : wnum));
                String pick = wnum.length() > num.length() ? wnum : num;
                if (wnum.length() == num.length() && !wnum.isEmpty() && !wnum.equals(num)) {
                    Diag.log("numread", "stripScan: تعارض " + num + " ≠ " + wnum + " → مراجعة");
                    continue;
                }
                out.number = pick;
                out.similarity = 1f;
                out.stripText = "stripScan ms=" + (System.currentTimeMillis() - t0);
                return out;
            }
        }
        Diag.log("numread", "stripScan windows=" + wins);
        out.stripText = "stripScan ms=" + (System.currentTimeMillis() - t0) + " (مفيش)";
        return out;
    }

    /** نقل حرفي لـstripScan من 455 (build455/NumRead.java:951) — مسار الـPDF بس. */
    static Result stripScan455(Context a, Bitmap page) {
        Result out = new Result();
        if (page == null) return out;
        // طبقة أمان تانية: نفس حارس المصدر الصغير — أي صفحة أضيق من 1000px ترجع «محتاج مراجعة»
        if (page.getWidth() < MIN_SRC_W) {
            Diag.log("numread", "stripScan: " + page.getWidth() + "px < " + MIN_SRC_W + " → review (too small)");
            out.stripText = "stripScan: المصدر صغير (" + page.getWidth() + "px)";
            return out;
        }
        long t0 = System.currentTimeMillis();
        final long cap = 6000;
        int W = page.getWidth(), H = page.getHeight();
        int[] px = new int[W * H];
        page.getPixels(px, 0, W, 0, 0, W, H);
        int[] gray = new int[px.length];
        for (int i = 0; i < px.length; i++) {
            int c = px[i];
            gray[i] = (299 * ((c >> 16) & 0xFF) + 587 * ((c >> 8) & 0xFF) + 114 * (c & 0xFF)) / 1000;
        }
        px = null;
        long sum = 0;
        for (int g : gray) sum += g;
        int mean = (int) (sum / Math.max(1, gray.length));
        int thr = Math.max(60, Math.min(220, mean - 25));
        // نافذة بارتفاع سطر تقريبي، تتحرك بنص ارتفاعها على منطقة الجدول
        byte[] bin = new byte[W * H];
        for (int i = 0; i < gray.length; i++) bin[i] = (byte) (gray[i] < thr ? 1 : 0);
        List<int[]> lines = linesFrom(bin, W, H);
        java.util.List<Integer> hs = new java.util.ArrayList<Integer>();
        for (int[] L : lines) if (L[1] - L[0] >= 12) hs.add(L[1] - L[0]);
        java.util.Collections.sort(hs);
        int med = hs.isEmpty() ? 34 : hs.get(hs.size() / 2);
        int bandH = Math.max(30, Math.round(med * 1.3f));
        int step = Math.max(10, bandH / 2);
        int yFrom = (int) (H * 0.26), yTo = (int) (H * 0.64);
        Diag.log("numread", "stripScan: " + W + "x" + H + " lines=" + lines.size() + " med=" + med
                + " band=" + bandH + " step=" + step + " y=" + yFrom + "-" + yTo + " thr=" + thr);
        int wins = 0;
        boolean prevKw = false;
        for (int y = yFrom; y + bandH <= yTo; y += step) {
            if (System.currentTimeMillis() - t0 > cap) { Diag.log("numread", "stripScan: cap"); break; }
            wins++;
            String txt = readLine(a, page, gray, W, H, thr, y, y + bandH, 3, 0, "win");
            if (txt == null || txt.trim().isEmpty()) continue;
            String dir = bestDirection(txt);
            String nrm = normArabic(dir);
            boolean kw = nrm.contains(normArabic("قرار")) || nrm.contains(normArabic("وزار"));
            String num = regexDecision(dir);
            if (!kw && num.isEmpty()) continue;
            Diag.log("numread", "stripScan win y=" + y + "-" + (y + bandH) + " kw=" + kw
                    + " num=" + (num.isEmpty() ? "—" : num) + " txt="
                    + (dir.length() > 60 ? dir.substring(0, 60) : dir));
            boolean acceptKw = kw || prevKw;   // الكلمة والنافذة اللي بعدها: الرقم ممكن يكون نضيف في التالية
            prevKw = kw;
            if (!num.isEmpty() && acceptKw) {
                // قراءة عريضة (السطر كله خلية واحدة) — بتلغي أي قطع عند حدود الخلايا
                String wide = readLineWide(a, page, gray, W, H, thr, y, y + bandH, 0, "wide");
                String wnum = "";
                if (wide != null && !wide.trim().isEmpty()) {
                    wnum = regexDecision(bestDirection(wide));
                }
                Diag.log("numread", "stripScan wide y=" + y + " num=" + (wnum.isEmpty() ? "—" : wnum));
                String pick = wnum.length() > num.length() ? wnum : num;
                if (wnum.length() == num.length() && !wnum.isEmpty() && !wnum.equals(num)) {
                    // قراءتين مختلفين بنفس الطول → مش هنخمّن
                    Diag.log("numread", "stripScan: تعارض " + num + " ≠ " + wnum + " → مراجعة");
                    continue;
                }
                out.number = pick;
                out.similarity = 1f;
                out.stripText = "stripScan ms=" + (System.currentTimeMillis() - t0);
                return out;
            }
        }
        Diag.log("numread", "stripScan windows=" + wins);
        out.stripText = "stripScan ms=" + (System.currentTimeMillis() - t0) + " (مفيش)";
        return out;
    }

    static Result scanPage(Context a, Bitmap page) {
        Result best = new Result();
        if (page == null) return best;
        try { enhanced = Store.enhancedLines(a); } catch (Throwable ignored) { enhanced = false; }
        readDeadline = System.currentTimeMillis() + PAGE_READ_BUDGET_MS;
        resetPageRuns();
        // حارس دقة الصفحة: صفحة أصلية أضيق من 1000px = أرقام < 14px → «محتاج مراجعة» فورًا
        if (page.getWidth() < MIN_SRC_W) {
            Diag.log("numread", "page " + page.getWidth() + "px < " + MIN_SRC_W + " → review (too small)");
            return best;
        }
        long t0 = System.currentTimeMillis();
        Bitmap work = null, rot = null;
        try {
            int pw = page.getWidth();
            // الصور الطويلة (إيصالات/قرارات مصورة بالطول): بنسيب عرض أكبر عشان السطور ما ترفّعش
            int capW = (page.getHeight() >= 2.5f * pw) ? TALL_W : ANALYSIS_W;
            // افتراضيًا: بنصغّر بس (زي vc270)؛ التطبيع الكامل (تكبير) مع التحسينات
            // بنصغّر بس لو الصفحة أعرض من السقف — مفيش تصغير لدقة أقل من الأصل
            if (pw > capW) {
                int nh = Math.max(1, Math.round(page.getHeight() * (float) capW / pw));
                work = Bitmap.createScaledBitmap(page, capW, nh, true);
                if (work != null && work != page) {
                    Diag.log("numread", "page: norm " + pw + "x" + page.getHeight()
                            + " → " + capW + "x" + nh);
                } else {
                    work = page;
                }
            } else {
                work = page;
            }
            // 1) فحص جودة الصفحة قبل أي OCR
            int[] g0 = new int[work.getWidth() * work.getHeight()];
            work.getPixels(g0, 0, work.getWidth(), 0, 0, work.getWidth(), work.getHeight());
            long sum = 0, sum2 = 0;
            for (int v : g0) { int l = (299 * ((v >> 16) & 0xFF) + 587 * ((v >> 8) & 0xFF) + 114 * (v & 0xFF)) / 1000; sum += l; sum2 += l * l; }
            int n0 = g0.length;
            double mean = n0 == 0 ? 0 : sum / (double) n0;
            double var = n0 == 0 ? 0 : Math.max(0, sum2 / (double) n0 - mean * mean);
            double sd = Math.sqrt(var);
            g0 = null;
            Diag.log("numread", "page: w=" + work.getWidth() + " h=" + work.getHeight()
                    + " mean=" + Math.round(mean) + " std=" + Math.round(sd));
            Diag.log("numread", "page: raw mean=" + Math.round(mean) + " std=" + Math.round(sd));
            if (mean < 40) {
                // صفحة سودا (PDF بشفافية) → انعكاس بدل الرفض
                Bitmap inv0 = invert(work);
                if (inv0 != work && inv0 != null) {
                    if (work != page) work.recycle();
                    work = inv0;
                    int[] g1 = new int[work.getWidth() * work.getHeight()];
                    work.getPixels(g1, 0, work.getWidth(), 0, 0, work.getWidth(), work.getHeight());
                    long s1 = 0;
                    for (int v : g1) s1 += (299 * ((v >> 16) & 0xFF) + 587 * ((v >> 8) & 0xFF) + 114 * (v & 0xFF)) / 1000;
                    mean = g1.length == 0 ? 0 : s1 / (double) g1.length;
                    g1 = null;
                    Diag.log("numread", "page: after-invert mean=" + Math.round(mean));
                }
            }
            boolean blank = mean > 245 && sd < 25;
            if (blank || sd < 8) {
                best.stripText = "الصورة مش واضحة";
                Diag.log("numread", "page rejected: mean=" + Math.round(mean) + " std=" + Math.round(sd));
                return best;
            }
            lastTextLen = 0;
            lastMajority = false;
            lastConf = 0f;
            lastNumY0 = -1; lastNumY1 = -1;
            lastLines = null; lastNumLine = -1; lastScale = 1f;
            pageYear = 0;
            pageYearConf = 0f;
            lastCandidates.clear();
            decreeYear = 0; decreeYearConf = 0f;
            invoiceYear = 0; invoiceYearConf = 0f;
            fbCount = 0; checkYearConf = 0f;
            // افتراضيًا: تمريرة واحدة زي vc270. التحسينات (تعدد مقاييس) بتشتغل بس لو اتفتحت من الإعدادات.
            // إحداثيات السطور محسوبة على نسخة التحليل (work) — لازم نعرف المقياس للرجوع للصفحة الأصلية
            lastScale = (work == page || work.getWidth() <= 0) ? 1f
                    : (page.getWidth() / (float) work.getWidth());
            int nativeW = enhanced ? Math.min(2000, page.getWidth()) : work.getWidth();
            // لو الصفحة أصلها بدقة كويسة: تمريرة واحدة بالدقة الأصلية وبس
            // (التصغير/التكبير بعدها مابيزودش دقة، بياخد وقت على الفاضي)
            int[] widths = (nativeW >= 1400)
                    ? new int[]{nativeW}
                    : (enhanced ? new int[]{nativeW, 1400, ANALYSIS_W, ANALYSIS_ALT}
                                : new int[]{nativeW});
            splitLines = false;
            String num = "";
            for (int wi = 0; wi < widths.length && num.isEmpty() && !overReadBudget(); wi++) {
                int wTarget = widths[wi];
                boolean dup = false;
                for (int wj = 0; wj < wi; wj++) if (widths[wj] == wTarget) dup = true;
                if (dup) continue;
                Bitmap pass = work;
                boolean temp = false;
                if (pass.getWidth() != wTarget) {
                    int nh = Math.max(1, Math.round(pass.getHeight() * (float) wTarget / pass.getWidth()));
                    Bitmap sc = Bitmap.createScaledBitmap(pass, wTarget, nh, true);
                    if (sc != null) { pass = sc; temp = true; }
                }
                String tag = wi == 0 ? "p1" : (wi == 1 ? "p1b" : "p1c");
                lastTextLen = 0;
                num = analyze(a, pass, tag, false);
                Diag.log("numread", "ocr: attempt=" + tag + "(" + wTarget + "px) textLen=" + lastTextLen
                        + " num=" + (num.isEmpty() ? "—" : num));
                if (temp && pass != work) pass.recycle();
            }
            // تمريرة تانية بفصل بلوكات الجدول (لو الأولى ملقاتش رقم) — بتسيب الصفحات الشغالة زي ما هي
            if (num.isEmpty() && !overReadBudget() && !enhanced) {
                lastTextLen = 0;
                splitLines = true;
                num = analyze(a, work, "p1s", false);
                splitLines = false;
                Diag.log("numread", "ocr: attempt=p1s(split) textLen=" + lastTextLen
                        + " num=" + (num.isEmpty() ? "—" : num));
            }
            // ثنائية محلية (صفحات تباينها غير متساوي أو مصورة بإضاءة وحشة)
            if (num.isEmpty() && !overReadBudget() && !enhanced) {
                lastTextLen = 0;
                adaptiveCell = 48;
                num = analyze(a, work, "p1a", false);
                adaptiveCell = 0;
                Diag.log("numread", "ocr: attempt=p1a(adaptive) textLen=" + lastTextLen
                        + " num=" + (num.isEmpty() ? "—" : num));
            }
            // لفة ٩٠°/١٨٠°/٢٧٠° — صفحات ممسوحة بالعرض، ملفوفة، أو مقلوبة
            if (num.isEmpty() && !overReadBudget() && !enhanced) {
                final int[] turns = new int[]{90, 180, 270};
                for (int ti = 0; ti < turns.length && num.isEmpty() && !overReadBudget(); ti++) {
                    int deg = turns[ti];
                    Bitmap spun = rotateBitmap(work, deg);
                    if (spun == null) continue;
                    // بنحلل الصورة الملفوفة بعرضها الأصلي (مش 900) — التصغير بيقتل السطور
                    Bitmap use = spun;
                    if (spun.getWidth() > 1600) {
                        int nh2 = Math.max(1, Math.round(spun.getHeight() * 1600f / spun.getWidth()));
                        Bitmap sc2 = Bitmap.createScaledBitmap(spun, 1600, nh2, true);
                        if (sc2 != null && sc2 != spun) { spun.recycle(); use = sc2; }
                    }
                    lastTextLen = 0;
                    adaptiveCell = 48;
                    num = analyze(a, use, "p1r" + deg, false);
                    adaptiveCell = 0;
                    Diag.log("numread", "ocr: attempt=p1r" + deg + " textLen=" + lastTextLen
                            + " num=" + (num.isEmpty() ? "—" : num));
                    if (use != work) use.recycle();
                }
            }
            if (num.isEmpty() && lastTextLen == 0) {
                // 2) محاولة معكوسة
                Bitmap inv = invert(work);
                lastTextLen = 0;
                num = analyze(a, inv, "p2inv", false);
                Diag.log("numread", "ocr: attempt=2 textLen=" + lastTextLen);
                if (inv != work && inv != null) inv.recycle();
            }
            if (num.isEmpty() && lastTextLen == 0) {
                // 3) تباين أقوى (mean-C بنافذة أكبر)
                lastTextLen = 0;
                num = analyze(a, work, "p3strong", true);
                Diag.log("numread", "ocr: attempt=3 textLen=" + lastTextLen);
            }
            if (num.isEmpty() && lastTextLen == 0) {
                best.stripText = "مفيش نص بعد 3 محاولات";
                Diag.log("numread", "all attempts empty → no text after 3 attempts");
            }
            if (num.isEmpty()) {
                long el = System.currentTimeMillis() - t0;
                // التحقق لو فشل لازم الـretry يشتغل — بس في حدود ميزانية الصفحة
                if (!overReadBudget()) {
                    float sk = quickSkew(work);
                    Diag.log("numread", "retry skew=" + sk + " el=" + el);
                    if (Math.abs(sk) >= 2f) {
                        rot = rotate(work, sk);
                        num = analyze(a, rot, "p2", false);
                    }
                } else {
                    Diag.log("numread", "skip retry el=" + el);
                }
            }
            // محاولة تانية بإضاءة متظبطة — بعد الفشل بس، وللصور الغامقة بس (mean<190).
            // القراءة الأولى ما اتلمستش: نفس الدقة ونفس العتبة ونفس السلسلة.
            if (num.isEmpty() && mean < 190 && !lightRetryUsed && !overReadBudget()) {
                lightRetryUsed = true;
                Bitmap lit = null;
                try {
                    lit = Img.normalizeLight(work);
                    if (lit != null) {
                        lastTextLen = 0;
                        num = analyze(a, lit, "p1light", false);
                        Diag.log("numread", "retry: normalized brightness mean=" + Math.round(mean)
                                + " → num=" + (num.isEmpty() ? "—" : num));
                    }
                } catch (Throwable lt) {
                    Diag.log("numread", "retry light fail " + lt);
                } finally {
                    try { if (lit != null && lit != work && lit != page) lit.recycle(); } catch (Throwable ignored) {}
                }
            }
            // صور طويلة: شريط 10-60% من الارتفاع بالدقة الأصلية — ده اللي فيه سطر القرار
            if (num.isEmpty() && !overReadBudget() && page.getHeight() >= 2.5f * page.getWidth()) {
                Bitmap band = null;
                try {
                    int ph = page.getHeight(), pwd = page.getWidth();
                    int by0 = (int) (ph * 0.10f);
                    int bh0 = Math.min(ph - by0, (int) (ph * 0.50f));
                    band = Bitmap.createBitmap(page, 0, by0, pwd, bh0);
                    if (band.getWidth() > TALL_W) {
                        int bh = Math.max(1, Math.round(band.getHeight() * (float) TALL_W / band.getWidth()));
                        Bitmap sb = Bitmap.createScaledBitmap(band, TALL_W, bh, true);
                        if (sb != null && sb != band) { band.recycle(); band = sb; }
                    }
                    lastTextLen = 0;
                    num = analyze(a, band, "p1band", false);
                    Diag.log("numread", "ocr: attempt=p1band(10-60%) " + band.getWidth() + "x" + band.getHeight()
                            + " textLen=" + lastTextLen + " num=" + (num.isEmpty() ? "—" : num));
                    if (!num.isEmpty()) {
                        // إحداثيات السطر هنا بالنسبة للشريط مش للصفحة — بنلغي إعادة قراءة السطر
                        lastNumY0 = -1; lastNumY1 = -1; lastLines = null; lastNumLine = -1; lastScale = 1f;
                    }
                } catch (Throwable bt) {
                    Diag.log("numread", "band fail " + bt);
                } finally {
                    try { if (band != null && band != page) band.recycle(); } catch (Throwable ignored) {}
                }
            }
            if (!num.isEmpty()) {
                best.number = num;
                best.similarity = 1f;
                best.majority = lastMajority;
                best.conf = lastConf;
                best.cands = new java.util.ArrayList<String>(lastCandidates);
            }
            if (num.isEmpty()) {
                String all = lastText.toString();
                String nn = normArabic(all);
                boolean hasDecisionWord = nn.contains(normArabic("قرار")) || nn.contains(normArabic("وزاري"))
                        || nn.contains(normArabic("وزار"));
                boolean hasNumTrace = NumPick.hasNumberTrace(nn);
                boolean trace = hasDecisionWord || hasNumTrace;
                best.notForm = all.trim().length() > 400 && !trace;
                if (best.notForm) {
                    Diag.log("numread", "no decision trace: " + (all.length() > 60 ? all.substring(0, 60) : all));
                } else {
                    Diag.log("numread", "decision trace but no number (word=" + hasDecisionWord
                            + " num=" + hasNumTrace + ")");
                }
            }
            best.stripText = "ms=" + (System.currentTimeMillis() - t0);
            Diag.log("numread", "scanPage total ms=" + (System.currentTimeMillis() - t0) + " num=" + (num.isEmpty() ? "—" : num));
        } catch (Throwable t) {
            Diag.log("numread", "scanPage fail " + t);
        } finally {
            try { if (rot != null && rot != work) rot.recycle(); } catch (Throwable ignored) {}
            try { if (work != null && work != page) work.recycle(); } catch (Throwable ignored) {}
        }
        return best;
    }

    /**
     * إعادة قراءة سطر الرقم لوحده (قص السطر من نفس الصفحة + قراءة واحدة) — تصويت 1.6.
     * بترجع الرقم المقروء، أو "" لو السطر مش فيه «قرار/وزاري» أو مفيش رقم.
     */
    static String recheckNumberLine(Context a, Bitmap page) { return recheckNumberLine(a, page, 0); }

    /** نفس القراءة لكن على السطر رقم (lastNumLine + offset) — للتصويت على السطر الصح. */
    static String recheckNumberLine(Context a, Bitmap page, int offset) {
        if (page == null || lastLines == null || lastNumLine < 0) return "";
        int idx = lastNumLine + offset;
        if (idx < 0 || idx >= lastLines.size()) return "";
        int[] ln = lastLines.get(idx);
        Bitmap crop = null;
        try {
            int ly0 = Math.round(ln[0] * lastScale), ly1 = Math.round(ln[1] * lastScale);
            int lh = Math.max(10, ly1 - ly0);
            int pad = Math.max(8, (int) (lh * 0.8f));
            int y0 = Math.max(0, ly0 - pad);
            int y1 = Math.min(page.getHeight(), ly1 + pad);
            int h = Math.max(16, y1 - y0);
            crop = Bitmap.createBitmap(page, 0, y0, page.getWidth(), h);
            int W = crop.getWidth(), H = crop.getHeight();
            int[] px = new int[W * H];
            crop.getPixels(px, 0, W, 0, 0, W, H);
            int[] gray = new int[px.length];
            for (int i = 0; i < px.length; i++) {
                int c = px[i];
                gray[i] = (299 * ((c >> 16) & 0xFF) + 587 * ((c >> 8) & 0xFF) + 114 * (c & 0xFF)) / 1000;
            }
            int thr = otsu(gray);
            String ascii = bestDirection(readLine(a, crop, gray, W, H, thr, 0, H - 1, 1, 0, "recheck"));
            String num = regexDecision(ascii);
            int kw = kwHit(ascii);
            Diag.log("numread", "recheck line" + (offset == 0 ? "" : (offset > 0 ? "+" : "") + offset)
                    + " kw=" + kw + " num=" + (num.isEmpty() ? "—" : num)
                    + " txt=" + (ascii == null ? "" : (ascii.length() > 70 ? ascii.substring(0, 70) : ascii)));
            if (kw == 0) return "";
            return num;
        } catch (Throwable t) {
            Diag.log("numread", "recheck fail " + t);
            return "";
        } finally {
            try { if (crop != null) crop.recycle(); } catch (Throwable ignored) {}
        }
    }

    /** تطبيع عربي للمقارنة: شيل التشكيل والتطويل ووحّد (أ/ا، ى/ي، ة/ه). */
    static String normArabic(String t) {
        if (t == null) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if (c >= '\u064B' && c <= '\u0652') continue;
            if (c == '\u0640') continue;
            if (c == '\u0623' || c == '\u0625' || c == '\u0622') c = '\u0627';
            if (c == '\u0649') c = '\u064A';
            if (c == '\u0629') c = '\u0647';
            if (c == '\u0624') c = '\u0648';
            if (c == '\u0626') c = '\u064A';
            sb.append(c);
        }
        return sb.toString().replaceAll("\\s+", " ").trim();
    }

    static String digitsToAscii(String t) {
        if (t == null) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if (c >= '\u0660' && c <= '\u0669') sb.append((char) ('0' + (c - '\u0660')));
            else if (c >= '\u06F0' && c <= '\u06F9') sb.append((char) ('0' + (c - '\u06F0')));
            else sb.append(c);
        }
        return sb.toString();
    }

    /** يشيل الفواصل جوه الرقم (٢٠٢٦ ٤١٢٥٣ ٧٠٣ → ٢٠٢٦٤١٢٥٣٧٠٣). */
    static String joinDigitGroups(String t) {
        if (t == null) return "";
        // بنوصل المجموعات المفصولة بمسافة/شرطة بس لو الناتج يفضل في مدى رقم قرار (≤13 رقم)،
        // عشان ما نلزقش التاريخ (8) برقم القرار (12) فيطلع رقم واحد وهمي.
        StringBuilder out = new StringBuilder();
        int i = 0, n = t.length();
        while (i < n) {
            char c = t.charAt(i);
            if (c < '0' || c > '9') { out.append(c); i++; continue; }
            StringBuilder grp = new StringBuilder();
            while (i < n && t.charAt(i) >= '0' && t.charAt(i) <= '9') grp.append(t.charAt(i++));
            while (i < n) {
                char d = t.charAt(i);
                boolean sep = d == ' ' || d == '-' || d == '.' || d == '\u2013' || d == '\u2014';
                if (!sep) break;
                int j = i + 1;
                int len = 0;
                while (j < n && t.charAt(j) >= '0' && t.charAt(j) <= '9') { len++; j++; }
                if (len == 0 || grp.length() + len > 13) break;
                for (int k = i + 1; k < j; k++) grp.append(t.charAt(k));
                i = j;
            }
            out.append(grp);
        }
        return out.toString();
    }

    /** مرشح رقم قرار: 9–13 رقم، مش 14 (قومي) ومش 8 (فاتورة). */
    static boolean acceptable(String d) {
        if (d == null) return false;
        int n = d.length();
        // 13–14 رقم = الرقم القومي (بيتقرا ناقص رقم كتير) — مرفوض
        return n >= 11 && n <= 12;
    }

    /** الأفضلية: يبدأ بـ20، وبعدها الأطول. */
    static String prefer(java.util.List<String> cands) {
        if (cands == null || cands.isEmpty()) return "";
        String best = "";
        for (String c : cands) {
            if (!acceptable(c)) continue;
            if (best.isEmpty()) { best = c; continue; }
            boolean b20 = best.startsWith("20"), c20 = c.startsWith("20");
            if (c20 && !b20) best = c;
            else if (b20 == c20 && c.length() > best.length()) best = c;
        }
        return best;
    }

    /** (قرار|وزار) قريب من رقم 9–13، أو العكس. */
    static String regexDecision(String text) {
        try {
            // مفيش لزق مجموعات: الرقم لازم يكون متصل في القراءة نفسها (2606 + 24177633 = رقم وهمي)
            String t = digitsToAscii(text);
            // النقط اللي جوه الرقم (٢.٢٦٣٩٩.٧٨٠٦) بتتكسر قبل أي مطابقة
            t = t.replaceAll("(?<=[0-9])[.,](?=[0-9])", "");
            t = NumPick.mergeSplitCells(t, "numread");
            // سطر «فاتورة علاج رقم» / «فاتورة رقم» مرفوض بالكامل — رقم فاتورة مش رقم قرار
            if (t.contains("فاتورة") || t.contains("فاتوره") || t.contains("هروتاف")
                    || t.contains("ةروتاف") || t.contains("روتاف")) {
                Diag.log("numread", "skip line (invoice row)");
                return "";
            }
            // «الرقم القومي»: بنشيل أرقامه من السطر بس (مش السطر كله) — ممكن يكون
            // ملزوق مع صف «قرار وزاري رقم» في نفس البلوك، فلو رفضنا السطر بنضيّع رقم القرار.
            // (اتشال) كان بيشيل أرقام الرقم القومي من السطر — التطبيق مش بيقرا الرقم القومي خالص
            // الموديل بيرجّع الحروف العربية معكوسة، فترتيب «بعد الكلمة» بيبقى معكوس كمان
            boolean reversed = t.contains("رارق") || t.contains("يرازو") || t.contains("مقر");
            int kw = keywordPos(t);
            java.util.List<String> found = new ArrayList<String>();
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("[0-9]{11,12}").matcher(t);
            while (m.find()) {
                int st = m.start(), en = m.end();
                if (st > 0 && Character.isDigit(t.charAt(st - 1))) continue;
                if (en < t.length() && Character.isDigit(t.charAt(en))) continue;
                String cand = m.group();
                // حماية الرقم القومي: أي مرشح جوه/ملزوق برقم أطول (12+) في نفس السطر يترفض
                if (nearInvoiceLabel(t, st, en)) {
                    Diag.log("numread", "reject " + cand + " (invoice number label)");
                    continue;
                }
                if (gluedToLongerRun(t, cand) || gluedToPageRun(cand)) {
                    Diag.log("numread", "reject " + cand + " (glued to longer number)");
                    continue;
                }
                // صرامة: رقم القرار = 12 رقم بالظبط (أي طول تاني = قراءة مقطوعة/ملزوقة)
                if (cand.length() != 12) {
                    Diag.log("numread", "reject " + cand + " (length " + cand.length() + " ≠ 12)");
                    continue;
                }
                if (!cand.startsWith("20")) continue;
                int yr = 0;
                try { yr = Integer.parseInt(cand.substring(0, 4)); } catch (Throwable ignored) {}
                // سنة القرار لازم تكون سنة معقولة (2020 → سنة الجهاز + 1) — مش قائمة سنين ثابتة
                if (!NumPick.isPlausibleYear(yr)) {
                    Diag.log("numread", "reject " + cand + " (year " + yr + " مش سنة قرار)");
                    continue;
                }
                // تحقق متقاطع مع سنة تاريخ الفاتورة (±سنة) — بس لو سنة الفاتورة موثوقة
                int invY0 = yearForCheck(yr);
                if (invY0 > 0) {
                    int invY = invY0;
                    boolean skip = false;
                    // سنة مستحيلة (أكبر من سنة الجهاز+2 أو أصغر من 2000) = قراءة غلط مش حقيقة
                    if (!NumPick.isPlausibleYear(invY)) {
                        int fixed = NumPick.fixImplausibleYear(invY);
                        if (fixed > 0) {
                            Diag.log("numread", "yearcheck: invoice year " + invY + " → " + fixed + " (تصحيح أرقام)");
                            invY = fixed;
                        } else {
                            skip = true;
                            Diag.log("numread", "yearcheck: skipped (invoice year " + invY + " مش معقولة)");
                        }
                    }
                    // مفيش حقل منخفض الثقة يرفض حقل عالي الثقة
                    if (!skip && lastLineConf >= 0.85f && checkYearConf < 0.65f) {
                        skip = true;
                        Diag.log("numread", "yearcheck: skipped (invoice conf "
                                + String.format(java.util.Locale.US, "%.2f", checkYearConf) + " < 0.65)");
                    }
                    if (!skip && Math.abs(yr - invY) > 1) {
                        Diag.log("numread", "reject " + cand + " (year " + yr + " vs "
                                + (decreeYear > 0 ? "decree date " : "invoice date ") + invY + ")");
                        continue;
                    }
                }
                // حماية من التواريخ: أول ٨ أرقام بتكوّن تاريخ صحيح → مش رقم قرار
                if (looksLikeDate(cand)) {
                    Diag.log("numread", "reject " + cand + " (looks like a date)");
                    continue;
                }
                // الترتيب تفضيل مش رفض: المرشح اللي في اتجاه «بعد الكلمة» بيتقدم،
                // لكن لو مفيش غيره بناخده (الموديل بيعكس اتجاه النص وبيغلط فيه).
                boolean after = kw < 0 || (reversed ? (en <= kw) : (st >= kw));
                found.add((after ? "1" : "0") + cand);
            }
            java.util.List<String> after = new ArrayList<String>();
            java.util.List<String> before = new ArrayList<String>();
            for (String f : found) {
                if (f.startsWith("1")) after.add(f.substring(1));
                else before.add(f.substring(1));
            }
            java.util.List<String> list = after.isEmpty() ? before : after;
            // أكتر من سنة معقولة؟ سنة الفاتورة الأول، وبعدها الأقرب لسنة الجهاز — مش «أول مرشح»
            if (list.size() > 1) {
                String byYear = NumPick.preferByYear(list, pageYear, NumPick.deviceYear());
                Diag.log("numread", "multi-candidate " + list + " pageYear=" + pageYear
                        + " deviceYear=" + NumPick.deviceYear() + " → " + (byYear.isEmpty() ? "—" : byYear));
                if (!byYear.isEmpty()) return byYear;
            }
            return prefer(list);
        } catch (Throwable t) {
            return "";
        }
    }

    /** يشيل أرقام الرقم القومي (حول كلمة «قومي/يموق») ويسيب باقي السطر زي ما هو. */
    private static String maskNationalId(String t) {
        String[] keys = {"قومي", "قومى", "يموق", "مقرلا"};
        StringBuilder sb = new StringBuilder(t);
        for (String k : keys) {
            int i = 0;
            while ((i = t.indexOf(k, i)) >= 0) {
                int from = Math.max(0, i - 25), to = Math.min(sb.length(), i + k.length() + 25);
                for (int j = from; j < to; j++) {
                    char c = sb.charAt(j);
                    if (c >= '0' && c <= '9') sb.setCharAt(j, ' ');
                }
                i += k.length();
            }
        }
        return sb.toString();
    }

    /** المرشح جنبه «فاتورة علاج رقم» / «فاتورة رقم» (أو المعكوسة) → رقم فاتورة، مرفوض. */
    private static boolean nearInvoiceLabel(String t, int st, int en) {
        String[] keys = {"فاتورة", "ةروتاف", "هروتاف", "فاتوره", "ةروتاف"};
        for (String k : keys) {
            int i = 0;
            while ((i = t.indexOf(k, i)) >= 0) {
                if (Math.min(Math.abs(st - i), Math.abs(en - i)) <= 40) return true;
                i += k.length();
            }
        }
        return false;
    }

    /** أول 8 أرقام = تاريخ صحيح (YYYYMMDD)؟ التاريخ مش رقم قرار. */
    static boolean looksLikeDate(String d) {
        if (d == null || d.length() < 8) return false;
        try {
            int y = Integer.parseInt(d.substring(0, 4));
            int m = Integer.parseInt(d.substring(4, 6));
            int day = Integer.parseInt(d.substring(6, 8));
            return y >= 1990 && y <= 2100 && m >= 1 && m <= 12 && day >= 1 && day <= 31;
        } catch (Throwable t) {
            return false;
        }
    }

    /** أول موضع لأي كلمة مفتاحية («قرار» أو المعكوسة). */
    private static int keywordPos(String t) {
        String[] keys = {"قرار", "رارق", "وزاري", "يرازو", "وزارى"};
        int best = -1;
        for (String k : keys) {
            int i = t.indexOf(k);
            if (i >= 0 && (best < 0 || i < best)) best = i;
        }
        return best;
    }

    /** المرشح جزء من رقم أطول (قومي 12+ رقم) أو ملزوق بيه؟ */
    /** أرقام طويلة (13+) اتشافت في أي سطر في الصفحة — أي مرشح ملزوق بيها يترفض. */
    private static final java.util.HashSet<String> pageLongRuns = new java.util.HashSet<String>();

    static void resetPageRuns() {
        pageLongRuns.clear();
    }

    /** يسجّل الأرقام الطويلة اللي في السطر (للحماية على مستوى الصفحة). */
    static void noteLongRuns(String text) {
        if (text == null) return;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("[0-9]{13,}").matcher(text);
        while (m.find()) {
            String r = m.group().replaceFirst("^0+", "");
            if (r.length() >= 13) pageLongRuns.add(r);
        }
    }

    private static boolean gluedToPageRun(String cand) {
        String c = cand.replaceFirst("^0+", "");
        if (c.length() < 9) return false;
        for (String r : pageLongRuns) {
            if (r.length() <= c.length()) continue;
            if (r.contains(c)) return true;
            int n = Math.min(c.length(), r.length());
            int pre = 0;
            while (pre < n && c.charAt(pre) == r.charAt(pre)) pre++;
            if (pre >= 8) return true;
            int suf = 0;
            while (suf < n && c.charAt(c.length() - 1 - suf) == r.charAt(r.length() - 1 - suf)) suf++;
            if (suf >= 8) return true;
        }
        return false;
    }

    private static boolean gluedToLongerRun(String t, String cand) {
        String c = cand.replaceFirst("^0+", "");
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("[0-9]{12,}").matcher(t);
        while (m.find()) {
            if (m.group().length() <= cand.length()) continue;   // مش أطول من المرشح
            String run = m.group().replaceFirst("^0+", "");
            if (run.isEmpty() || c.isEmpty()) continue;
            if (run.contains(c)) return true;
            int n = Math.min(c.length(), run.length());
            int pre = 0;
            while (pre < n && c.charAt(pre) == run.charAt(pre)) pre++;
            if (pre >= 8 && c.length() >= 9) return true;
            int suf = 0;
            while (suf < n && c.charAt(c.length() - 1 - suf) == run.charAt(run.length() - 1 - suf)) suf++;
            if (suf >= 8 && c.length() >= 9) return true;
        }
        return false;
    }

    /** أول رقم 9–13 (مش 14 ومش 8) في النص — fallback أول 8 سطور. */
    static String firstDecision(String text) {
        try {
            String t = joinDigitGroups(text);
            java.util.List<String> found = new ArrayList<String>();
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("[0-9]{9,13}").matcher(t);
            while (m.find()) {
                int start = m.start(), end = m.end();
                boolean partOfLonger = (start > 0 && Character.isDigit(t.charAt(start - 1)))
                        || (end < t.length() && Character.isDigit(t.charAt(end)));
                if (!partOfLonger) found.add(m.group());
            }
            return prefer(found);
        } catch (Throwable t) {
            return "";
        }
    }

    /** أرقام من النص الخام بترتيبها (بعد تحويل ٠-٩ و۰-۹)، مجموعات ≥9. */
    static String extractDigits(String raw) {
        if (raw == null) return "";
        StringBuilder all = new StringBuilder();
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c >= '0' && c <= '9') all.append(c);
            else if (c >= '\u0660' && c <= '\u0669') all.append((char) ('0' + (c - '\u0660')));
            else if (c >= '\u06F0' && c <= '\u06F9') all.append((char) ('0' + (c - '\u06F0')));
            else all.append('|');
        }
        String[] parts = all.toString().split("\\|+");
        String best = "";
        for (String p : parts) {
            if (p.length() < 9) continue;
            if (acceptable(p) && p.startsWith("20")) return p;
            if (acceptable(p) && p.length() > best.length()) best = p;
        }
        return best;
    }

    /** يختار رقم قرار مقبول (9–13) من نص أرقام. */
    static String pickNumber(String digits) {
        if (digits == null || digits.isEmpty()) return "";
        return acceptable(digits) ? digits : "";
    }

    /** تقسيم سطر لأعمدة (خانات) من إسقاط الحبر الرأسي وفجواته. */
    static List<int[]> columnCells(int[] gray, int W, int H, int y0, int y1, int thr) {
        List<int[]> out = new ArrayList<int[]>();
        int h = Math.max(1, y1 - y0);
        int[] col = new int[W];
        for (int x = 0; x < W; x++) {
            int dark = 0;
            for (int y = y0; y < y1; y++) if (gray[y * W + x] < thr) dark++;
            col[x] = dark;
        }
        int emptyThr = Math.max(1, (int) (0.02f * h));
        int minGap = Math.max(6, (int) (W * 0.012f));
        List<Integer> cuts = new ArrayList<Integer>();
        cuts.add(0);
        int run = -1;
        for (int x = 0; x < W; x++) {
            boolean empty = col[x] <= emptyThr;
            if (empty && run < 0) run = x;
            if (!empty && run >= 0) {
                if (x - run >= minGap) cuts.add((run + x) / 2);
                run = -1;
            }
        }
        if (run >= 0 && W - run >= minGap) cuts.add(W);
        cuts.add(W);
        for (int i = 0; i + 1 < cuts.size(); i++) {
            int a = cuts.get(i), b = cuts.get(i + 1);
            if (b - a >= 25) out.add(new int[]{a, b});
        }
        return out;
    }

    private static int hamming(String a, String b) {
        int d = 0;
        for (int i = 0; i < BITS; i++) if (a.charAt(i) != b.charAt(i)) d++;
        return d;
    }
}
