package com.mahmoud.scanak;

/** قاعدة التسمية: «001 - رقم القرار» أو «001» بس لما مفيش رقم — مفيش Scan_0001 ولا اسم مصدر. */
public class NameTest {
    static int fails = 0;

    static void eq(String got, String want, String what) {
        if (!got.equals(want)) {
            System.out.println("FAIL " + what + " got=" + got + " want=" + want);
            fails++;
        }
    }

    public static void main(String[] a) {
        eq(DecNames.named("Scan_0001", 1), "001", "scan-name");
        eq(DecNames.named("Scan_0015", 2), "002", "scan-name2");
        eq(DecNames.named("001", 1), "001", "serial-only");
        eq(DecNames.named("محتاج مراجعة", 3), "003", "review-only");
        eq(DecNames.named("001 - 202641253703", 1), "001 - 202641253703", "num");
        eq(DecNames.named("202641253703", 4), "004 - 202641253703", "num-bare");
        eq(DecNames.named("001 - Scan_0001", 1), "001", "double-prefix");
        eq(DecNames.named("تقرير-الفاتورة.pdf", 5), "005", "source-file");
        eq(DecNames.named("001 - 202641253703 - 202641253703", 1), "001 - 202641253703", "dup-num");
        System.out.println(fails == 0 ? "== names pass" : "== names FAIL " + fails);
        if (fails > 0) System.exit(1);
    }
}
