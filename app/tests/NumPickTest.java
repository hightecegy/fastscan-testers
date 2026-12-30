import com.mahmoud.scanak.NumPick;
import com.mahmoud.scanak.DecNames;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** حالات ثابتة لقاعدة استخراج رقم القرار وترقيم الفولدر — تتشغّل مع كل بيلد من build4.sh. */
public class NumPickTest {
    static int pass = 0, fail = 0;

    static void eq(String label, String got, String want) {
        boolean ok = got.equals(want);
        System.out.println((ok ? "PASS " : "FAIL ") + label + " -> '" + got + "'" + (ok ? "" : "   (المطلوب '" + want + "')"));
        if (ok) pass++; else fail++;
    }

    public static void main(String[] a) {
        // 1) رقم قرار عادي
        eq("1 رقم قرار عادي", NumPick.decisionFromName("202641308389.pdf"), "202641308389");
        // 2) سنين قديمة
        eq("2a سنة 2025", NumPick.decisionFromName("202541253703.pdf"), "202541253703");
        eq("2b سنة 2019", NumPick.decisionFromName("201941253703.pdf"), "201941253703");
        // 3) قومي 14 + فاتورة 8 + قرار
        eq("3 قومي وفاتورة مع القرار", NumPick.decisionFromText(
                "الرقم القومي 28108062701324 فاتورة 24410105 قرار وزاري رقم 202641308389"), "202641308389");
        eq("3b قومي لوحده", NumPick.decisionFromName("28108062701324.pdf"), "");
        eq("3c فاتورة لوحدها", NumPick.decisionFromName("24410105.pdf"), "");
        // 3d قومي 14 رقم جنب كلمة قرار — ممنوع يتقسم لـ12
        eq("3d قومي 14 جنب قرار", NumPick.decisionFromText(
                "قرار وزارى رقم 29304172700045"), "");
        eq("3e قومي 14 بعد قرار", NumPick.decisionFromText(
                "29304172700045 قرار وزارى رقم"), "");
        // 4) أرقام هندية
        eq("4 أرقام هندية", NumPick.decisionFromName("٢٠٢٦٤١٣٠٨٣٨٩.pdf"), "202641308389");
        // 5) مسافات/شرطات داخل الرقم
        eq("5a مسافات", NumPick.decisionFromText("قرار وزاري رقم 2026 4130 8389"), "202641308389");
        eq("5b شرطات", NumPick.decisionFromText("قرار وزاري رقم 2026-4130-8389"), "202641308389");
        eq("5c 6-6", NumPick.decisionFromText("202641 308389"), "202641308389");
        // 6) أكتر من مرشح
        eq("6 مرشحين متعددين", String.valueOf(NumPick.candidates("202641308389 و 202541253703").size()), "2");
        eq("6b رقم واحد مش مرشحين", String.valueOf(NumPick.candidates("202641308389").size()), "1");
        // 7) مفيش رقم
        eq("7 مفيش رقم", NumPick.decisionFromName("CamScanner 01-10-2026 12.34.pdf"), "");
        // حالات إضافية
        eq("8 تسلسل + رقم", NumPick.decisionFromName("001 - 202641253703.pdf"), "202641253703");
        eq("9 تاريخ 8 أرقام + قرار", NumPick.decisionFromName("CamScanner 20260110 202641253703.pdf"), "202641253703");
        eq("10 تاريخ مضغوط + قرار", NumPick.decisionFromName("202610011234 - 202641253703.pdf"), "202641253703");
        eq("11 تاريخ مضغوط لوحده", NumPick.decisionFromName("202610011234.pdf"), "202610011234");
        eq("12 فاتورة 8 من النص", NumPick.invoice("فاتورة علاج رقم 24410105"), "24410105");

        // 8) ترقيم الفولدر: مسح 002 وإعادة الترقيم
        List<String> names = new ArrayList<String>(Arrays.asList(
                "001 - 202641308389", "002 - 202641253703", "003 - 202541253703"));
        List<String> after = DecNames.renumber(names.subList(0, 1));
        after.addAll(DecNames.renumber(names.subList(2, 3)));
        // محاكاة: بعد مسح 002، الباقي بيترقّم من الأول
        List<String> kept = new ArrayList<String>(Arrays.asList(names.get(0), names.get(2)));
        List<String> renumbered = DecNames.renumber(kept);
        eq("8a أول ملف بعد المسح", renumbered.get(0), "001 - 202641308389");
        eq("8b التاني أخد 002 برقمه هو", renumbered.get(1), "002 - 202541253703");
        eq("8c مش رقم اللي قبله", renumbered.get(1).endsWith("202641308389") ? "غلط" : "صح", "صح");

        System.out.println("== " + pass + " pass, " + fail + " fail");
        if (fail > 0) System.exit(1);
    }
}
