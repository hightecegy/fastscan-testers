package com.mahmoud.scanak;

/** اختبار آلة التصوير: صفحة جديدة بنفس الإضاءة ونفس الوضع لازم تتكشف من المحتوى مش من الزوم. */
public class CaptureFsmTest {
    static int fail = 0;

    static void check(String name, boolean ok) {
        System.out.println((ok ? "PASS " : "FAIL ") + name);
        if (!ok) fail++;
    }

    /** شبكة سطوع 16×16 «إضاءة واحدة» — نفس الوضع ونفس النور. */
    static int[] grid(int seed, int jitter) {
        int[] g = new int[256];
        for (int i = 0; i < 256; i++) {
            g[i] = 190 - (i % 7) * 2 + ((i * seed) % 5) + ((i % 3) * jitter);
        }
        return g;
    }

    /** ملف حبر مختلف لكل صفحة (سطور في أماكن مختلفة). */
    static double[] profile(int page) {
        double[] p = new double[16];
        double s = 0;
        for (int i = 0; i < 16; i++) {
            p[i] = ((i + page * 3) % 5 == 0) ? 0.22 : 0.02;
            s += p[i];
        }
        for (int i = 0; i < 16; i++) p[i] = p[i] / s;   // مجموع 1
        return p;
    }

    public static void main(String[] a) {
        CaptureFsm f = new CaptureFsm();
        f.reset();
        f.setProfile(400, 250, 250, 0.18f);
        int[] gA = grid(1, 0);
        double[] pA = profile(1);
        long t = 1000;

        // 1) أول صفحة: ثبات قصير → لقطة
        int v = 0;
        for (int i = 0; i < 6 && v != CaptureFsm.CAPTURE; i++) {
            v = f.step(gA, 0.0, pA, t);
            t += 130;
        }
        check("الصفحة الأولى اتلقطت", v == CaptureFsm.CAPTURE);

        // 2) نفس الصفحة (نفس الإضاءة، اهتزاز بسيط): ممنوع لقطة تانية
        int[] gA2 = grid(1, 1);
        int caps = 0;
        for (int i = 0; i < 12; i++) {
            if (f.step(gA2, 0.0, pA, t) == CaptureFsm.CAPTURE) caps++;
            t += 130;
        }
        check("نفس الصفحة ما اتلقطتش تاني", caps == 0);

        // 3) صفحة جديدة بنفس الإضاءة ونفس الوضع (الفريم شبه ثابت، المحتوى مختلف)
        int[] gB = grid(1, 0);          // نفس الشبكة تقريبًا → mad صغير
        double[] pB = profile(4);       // محتوى مختلف
        double mad = PageDiff.mad(gB, gA);
        check("الفريم شبه ثابت (mad=" + Math.round(mad * 10) / 10.0 + " < 3.5)", mad < 3.5);
        check("المحتوى اتغيّر (dist=" + Math.round(PageDiff.profileDist(pB, pA) * 100) / 100.0 + ")",
                PageDiff.profileDist(pB, pA) >= CaptureFsm.CONTENT_TURN);
        // فريم واحد قبل التغيير (ثبات)، وبعده فريم الصفحة الجديدة → لازم يلتقط في نفس الفريم
        f.step(gA2, 0.0, pA, t);
        t += 130;
        v = f.step(gB, 0.0, pB, t);
        check("الصفحة الجديدة اتلقطت من غير زوم وفي نفس الفريم", v == CaptureFsm.CAPTURE);

        // 4) نفس الصفحة الجديدة بعد كده: ممنوع تكرار
        caps = 0;
        for (int i = 0; i < 12; i++) {
            if (f.step(grid(1, 1), 0.0, pB, t) == CaptureFsm.CAPTURE) caps++;
            t += 130;
        }
        check("مفيش لقطة مكررة للصفحة الجديدة", caps == 0);

        System.out.println(fail == 0 ? "== capture fsm pass" : "== capture fsm FAIL " + fail);
        if (fail > 0) System.exit(1);
    }
}
