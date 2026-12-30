package com.mahmoud.scanak;

import java.awt.image.BufferedImage;
import java.io.File;
import javax.imageio.ImageIO;

/** اختبار فحص جودة الصفحة: الواضحة تعدّي، المهزوزة تتلقط. بيشتغل على الـJVM من غير أندرويد. */
public class QaTest {

    static int[] grayOf(BufferedImage im, int w, int h) {
        int[] g = new int[w * h];
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++) {
                int c = im.getRGB(x, y);
                int r = (c >> 16) & 255, gg = (c >> 8) & 255, b = c & 255;
                g[y * w + x] = (r * 77 + gg * 150 + b * 29) >> 8;
            }
        return g;
    }

    static int[] load(String path, int targetW, int[] dims) throws Exception {
        BufferedImage src = ImageIO.read(new File(path));
        int w = Math.min(targetW, src.getWidth());
        int h = Math.max(1, Math.round(src.getHeight() * (float) w / src.getWidth()));
        BufferedImage s = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        java.awt.Graphics2D gr = s.createGraphics();
        gr.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION,
                java.awt.RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        gr.drawImage(src, 0, 0, w, h, null);
        gr.dispose();
        dims[0] = w;
        dims[1] = h;
        return grayOf(s, w, h);
    }

    static int[] blur(int[] g, int w, int h, int r) {
        int[] out = new int[w * h];
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++) {
                long sum = 0;
                int n = 0;
                for (int dy = -r; dy <= r; dy++) {
                    int yy = y + dy;
                    if (yy < 0 || yy >= h) continue;
                    for (int dx = -r; dx <= r; dx++) {
                        int xx = x + dx;
                        if (xx < 0 || xx >= w) continue;
                        sum += g[yy * w + xx];
                        n++;
                    }
                }
                out[y * w + x] = (int) (sum / n);
            }
        return out;
    }

    public static void main(String[] a) throws Exception {
        String[] files = {"/downloads/image-e59be019.jpg", "/downloads/image-51343ab0.jpg",
                "/downloads/image-fcaa9cc4.jpg", "/tmp/pg2/a-1.png", "/tmp/pg2/b-1.png"};
        int fails = 0, checked = 0;
        for (String f : files) {
            if (!new File(f).exists()) continue;
            checked++;
            int[] dims = new int[2];
            int[] g = load(f, 420, dims);
            long t0 = System.currentTimeMillis();
            PageQa.R sharp = PageQa.check(g, dims[0], dims[1], true, 0);
            long ms = System.currentTimeMillis() - t0;
            System.out.println("sharp " + f + " (" + ms + "ms) → " + sharp);
            int[] b = blur(g, dims[0], dims[1], 3);
            PageQa.R soft = PageQa.check(b, dims[0], dims[1], true, 0);
            System.out.println("blur  " + f + " → " + soft);
            if (sharp.reason.contains("مش واضحة")) {
                System.out.println("FAIL: clear page flagged unclear — " + f);
                fails++;
            }
            if (!soft.reason.contains("مش واضحة")) {
                System.out.println("FAIL: blurred page not flagged — " + f);
                fails++;
            }
        }
        if (checked > 0) {
            String first = null;
            for (String f : files) if (new File(f).exists()) { first = f; break; }
            int[] dims = new int[2];
            int[] g = load(first, 420, dims);
            PageQa.R nocrop = PageQa.check(g, dims[0], dims[1], false, 0);
            System.out.println("nocrop → " + nocrop);
            if (!nocrop.reason.contains("القص")) {
                System.out.println("FAIL: unreliable crop not flagged");
                fails++;
            }
        } else {
            System.out.println("QA skip — مفيش صور اختبار");
        }
        System.out.println(fails == 0 ? "== QA pass (" + checked + " صور)" : "== QA FAIL " + fails);
        if (fails > 0) System.exit(1);
    }
}
