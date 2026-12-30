package com.mahmoud.fastscanner;

/**
 * آلة حالات التصوير في الكاميرا — كل العتبات هنا في مكان واحد.
 *
 * WAIT_CHANGE: بعد لقطة، ممنوع أي لقطة لحد ما الفريم يتغيّر فعلاً عن فريم اللقطة.
 * WAIT_STABLE: بعد ما نتأكد إن الصفحة اتغيّرت، بنستنى ثبات (فريمين متشابهين + مدة + مفيش إيد).
 * بعد كده CAPTURE، وبعدها نرجع WAIT_CHANGE.
 */
final class CaptureFsm {

    // ---- العتبات (كلها هنا) ----
    /**
     * فرق متوسط مطلق على شبكة 32×32 عن فريم اللقطة يعتبر «الصفحة اتغيّرت».
     * قياس على صور محمود الحقيقية: صفحتان مختلفتان = 6.7–30 (وسيط 12.5)، ونفس الصفحة
     * باهتزاز 3px = 1.5 → 4.5 بيفصل بينهم بأمان على المعاينة.
     */
    static final double TURN_MAD = 4.5;
    /** فرق متوسط مطلق بين فريمين ورا بعض يعتبر «ثابت» (نفس الصفحة). */
    static final double STABLE_MAD = 2.2;
    /** مدة الثبات المطلوبة قبل اللقطة (مللي) — 250 (كانت 900). */
    static final long STABLE_MS = 250;
    /** عدد الفريمات المتشابهة ورا بعض المطلوبة. */
    static final int STABLE_FRAMES = 2;
    /** عدد الفريمات اللي لازم يتأكد فيها إن الورقة اتغيّرت قبل ما نستنى الثبات (كان 4). */
    static final int CHANGE_FRAMES = 2;
    /** أقل مدة بين لقطتين (مللي) — 400 (كانت 1200). الحماية الحقيقية من التكرار هي SAME_MAD. */
    static final long MIN_GAP_MS = 400;
    /** أقل فرق في ملف الحبر عن آخر صفحة اتصورت عشان نعتبرها صفحة جديدة. */
    static final double CONTENT_DIST = 0.06;
    /** أقل من كده = نفس الورقة بالظبط → ممنوع لقطة تانية (حماية التكرار). */
    static final double SAME_MAD = 2.0;
    /**
     * تغيّر محتوى الورقة (ملف الحبر) اللي يعتبر «صفحة جديدة» — بيتقاس جوه منطقة الورقة بس،
     * فتقليب الورقة بيتكشف حتى لو الإضاءة ووضع الموبايل زي ما هما (الزوم مش شرط).
     */
    static final double CONTENT_TURN = 0.055;

    // ---- فلتر الحدة (variance of Laplacian) ----
    /** الإطار لازم ≥ 75% من أعلى حدة في آخر 6 إطارات. */
    static final double SHARP_REL = 0.75;
    /** أرضية مطلقة — تحت كده الصورة مشوّشة مهما كانت النسبة. */
    static final double SHARP_FLOOR = 10.0;
    /** بعد المهلة نلقط برضه (مفيش تعليق للمسح). */
    static final long SHARP_TIMEOUT_MS = 1200;

    // ---- منع التكرار بالهاش ----
    /** هامنج أقل أو يساوي كده = نفس الصورة. */
    static final int HASH_HAMMING = 6;
    static final float HASH_CENTER_FRAC = 0.08f;
    static final float HASH_AREA_FRAC = 0.15f;
    static final int HASH_KEEP = 20;
    /** مستوى تغيير البكسل اللي بيتحسب حركة. */
    static final int MOTION_DELTA = 40;
    /** أقصى نسبة بكسلات متحركة مسموح بها (إيد عدّاية = حركة). */
    static final double MOTION_MAX_FRAC = 0.02;

    // ---- النتيجة ----
    static final int NONE = 0;
    static final int CAPTURE = 1;

    // ---- الحالات ----
    static final int WAIT_CHANGE = 0;
    static final int WAIT_STABLE = 1;

    private int state = WAIT_STABLE;
    private int[] captureGrid;
    private int[] prevGrid;
    /** شبكة الفريم اللي قبله بالظبط — لقياس ثبات لحظي (فريمين متتاليين). */
    private int[] lastFrameGrid;
    private long stableSince;
    private int stableCount;
    /** عدد الفريمات اللي شافت الورقة الجديدة ورا بعض. */
    private int changeCount;
    /** مستطيل الورقة اللي اتصورت (كسور 0..1) — المقارنة بعد كده بتحصل جواه بس. */
    private float[] captureRect;
    private final double[] sharpRing = new double[6];
    private int sharpIdx, sharpCount;
    private long sharpBadSince;
    private final long[] hashes = new long[HASH_KEEP];
    private final float[] hashCx = new float[HASH_KEEP];
    private final float[] hashCy = new float[HASH_KEEP];
    private final float[] hashArea = new float[HASH_KEEP];
    private int hashCount, hashNext;
    /** آخر قياسات للتشخيص. */
    double lastSharpness;
    int lastBestFrameIndex = -1;
    boolean lastHashReject;
    String lastRearm = "";
    /** متحفظ (افتراضي) = ثبات أطول؛ متوازن = أسرع. */
    private boolean strict = true;
    // ملف السرعة (من الإعدادات): الفاصل بين اللقطات + مدة الثبات + نسبة التسليح
    private long gapMs = 900;
    private long stableFirstMs = 450;
    private long stableNextMs = 400;
    private float rearmFrac = 0.18f;
    private long stableMs = STABLE_MS;
    private int stableFrames = STABLE_FRAMES;
    private int captures;
    private double[] captureProfile;
    private long lastCaptureAt;
    /** كام مرة الالتقاط اترفض لأن الورقة نفسها (هاش) — بعد 3 بنقول للمستخدم. */
    private int hashRejects;
    /** آخر قياسات (للتشخيص في سجل Diag). */
    double lastMad;
    /** سبب القرار في آخر فريم — بيتطبع في التشخيص (مفيش تخمين). */
    String lastReason = "";
    /** هامينج الهاش الحالي مقابل آخر لقطة (للتشخيص). */
    int lastHashHam = -1;
    double lastContentDist;

    /** «حساسية الالتقاط» من الإعدادات: متحفظ = 900 مللي/3 فريمات، متوازن = 600/2. */
    void setStrict(boolean strict) {
        this.strict = strict;
        this.stableMs = strict ? STABLE_MS : 220;
        this.stableFrames = strict ? STABLE_FRAMES : 2;
    }

    boolean strict() { return strict; }

    /** سريع / متوازن / هادي — القيم من إعدادات «سرعة الالتقاط». */
    void setProfile(long gap, long first, long next, float rearm) {
        this.gapMs = gap;
        this.stableFirstMs = first;
        this.stableNextMs = next;
        this.rearmFrac = rearm;
    }

    long gapMs() { return gapMs; }

    long stableNextMs() { return captures == 0 ? stableFirstMs : stableNextMs; }

    float rearmFrac() { return rearmFrac; }

    /** تقدم الثبات 0..1 عشان حلقة «جاري المسح» تتحرك على المدة الفعلية. */
    float stableProgress(long now) {
        if (state != WAIT_STABLE || stableSince == 0) return 0f;
        long need = captures == 0 ? stableFirstMs : stableNextMs;
        float p = (now - stableSince) / (float) Math.max(1, need);
        return p > 1f ? 1f : p;
    }

    int state() { return state; }

    int captures() { return captures; }

    int[] captureGrid() { return captureGrid; }

    int changeFrames() { return changeCount; }

    /**
     * فلتر الحدة: الإطار لازم ≥ 75% من أعلى حدة في آخر 6 إطارات وفوق الأرضية.
     * بعد 1200 مللي من الرفض المتواصل بنسمح باللقطة (مفيش تعليق للمسح).
     */
    boolean sharpOk(double sharp, long now) {
        lastSharpness = sharp;
        double best = 0;
        for (int i = 0; i < sharpCount; i++) if (sharpRing[i] > best) best = sharpRing[i];
        sharpRing[sharpIdx] = sharp;
        sharpIdx = (sharpIdx + 1) % 6;
        if (sharpCount < 6) sharpCount++;
        if (best <= 0) best = sharp;
        boolean ok = sharp >= SHARP_FLOOR && sharp >= best * SHARP_REL;
        if (ok) { sharpBadSince = 0; return true; }
        if (sharpBadSince == 0) sharpBadSince = now;
        if (now - sharpBadSince >= SHARP_TIMEOUT_MS) { sharpBadSince = 0; return true; }
        return false;
    }

    /** مؤشر أفضل إطار في آخر 6 (للتشخيص). */
    int bestFrameIndex() {
        int bi = -1; double best = -1;
        for (int i = 0; i < sharpCount; i++) if (sharpRing[i] > best) { best = sharpRing[i]; bi = i; }
        return bi;
    }

    /** لقطة مكررة؟ هامنج ≤ 6 + مركز قريب (<8%) + مساحة قريبة (<15%) مقابل آخر 3 لقطات. */
    boolean duplicate(long hash, float cx, float cy, float area) {
        int checked = 0;
        int minHam = 64;
        for (int k = 1; k <= 3 && k <= hashCount; k++) {
            int i = (hashNext - k + HASH_KEEP * 2) % HASH_KEEP;
            checked++;
            int ham = Long.bitCount(hashes[i] ^ hash);
            if (ham < minHam) minHam = ham;
            if (ham <= HASH_HAMMING
                    && Math.abs(hashCx[i] - cx) < HASH_CENTER_FRAC
                    && Math.abs(hashCy[i] - cy) < HASH_CENTER_FRAC
                    && Math.abs(hashArea[i] - area) < HASH_AREA_FRAC) {
                lastHashReject = true;
                lastHashHam = ham;
                return true;
            }
        }
        lastHashReject = checked > 0 ? false : lastHashReject;
        lastHashHam = checked == 0 ? -1 : minHam;
        return false;
    }

    void remember(long hash, float cx, float cy, float area) {
        hashRejects = 0;
        hashes[hashNext] = hash;
        hashCx[hashNext] = cx;
        hashCy[hashNext] = cy;
        hashArea[hashNext] = area;
        hashNext = (hashNext + 1) % HASH_KEEP;
        if (hashCount < HASH_KEEP) hashCount++;
        lastHashReject = false;
    }

    /** إعادة تسليح فورية: الورقة اختفت أو الرباعي اتحرك كتير. */
    /**
     * بعد رفض «نفس الورقة»: نرجع لـWAIT_CHANGE ونطلب تغيير حقيقي في الورقة قبل أي لقطة.
     * (قبل كده كنا بنرجع لـWAIT_STABLE فكان بيلقط تاني فورًا ويترفض تاني — حلقة مفرغة.)
     */
    void holdAfterReject() {
        state = WAIT_CHANGE;
        prevGrid = null;
        stableSince = 0;
        stableCount = 0;
        changeCount = 0;
        hashRejects++;
        lastRearm = "hash-reject";
    }

    int hashRejects() { return hashRejects; }

    void rearm(String reason) {
        state = WAIT_STABLE;
        prevGrid = null;
        stableSince = 0;
        stableCount = 0;
        changeCount = 0;
        lastRearm = reason;
    }

    /** المستطيل اللي نقارن بيه دلوقتي: مستطيل آخر لقطة لو موجود، وإلا المستطيل الحالي. */
    float[] compareRect(float[] live) {
        if (state == WAIT_CHANGE && captureRect != null) return captureRect;
        return live;
    }

    void setCaptureRect(float[] r) { captureRect = r == null ? null : r.clone(); }

    /** بداية تشغيل/فتح كاميرا: استنى استقرار أول صفحة. */
    void reset() {
        state = WAIT_STABLE;
        captureGrid = null;
        prevGrid = null;
        stableSince = 0;
        changeCount = 0;
        captureRect = null;
        sharpIdx = 0; sharpCount = 0; sharpBadSince = 0;
        hashCount = 0; hashNext = 0;
        lastSharpness = 0; lastBestFrameIndex = -1; lastHashReject = false; lastRearm = "";
        captures = 0;
        captureProfile = null;
        lastCaptureAt = 0;
        hashRejects = 0;
        lastFrameGrid = null;
    }

    /** فيه إيد: ممنوع تصوير، ونرجع نستنى استقرار من الأول. */
    /**
     * خطوة لكل فريم.
     *
     * @param grid       شبكة سطوع الفريم الحالي (16×16)
     * @param motionFrac نسبة البكسلات اللي اتغيرت أكتر من MOTION_DELTA بين الفريمين
     * @param now        الوقت بالمللي
     * @return CAPTURE لو لازم نلتقط دلوقتي، غير كده NONE
     */
    int step(int[] grid, double motionFrac, long now) {
        return step(grid, motionFrac, null, now);
    }

    /**
     * نفس الخطوة مع ملف الحبر: بيأكد إن المحتوى نفسه اتغيّر (مش حركة أو بلور).
     */
    int step(int[] grid, double motionFrac, double[] profile, long now) {
        if (grid == null) return NONE;
        // ثبات لحظي: فرق الفريم الحالي عن اللي قبله بالظبط (مش عن فريم اللقطة)
        double frameMad = lastFrameGrid == null ? 99 : PageDiff.mad(grid, lastFrameGrid);
        lastFrameGrid = grid;
        if (state == WAIT_CHANGE) {
            lastMad = captureGrid == null ? 99 : PageDiff.mad(grid, captureGrid);
            lastContentDist = (profile != null && captureProfile != null)
                    ? PageDiff.profileDist(profile, captureProfile) : 99;
            // «الورقة اتغيّرت» = فرق واضح جوه منطقة الورقة. المحتوى (ملف الحبر) بيتسجل للتشخيص
            // بس مش شرط إجباري: صفحتين مطبوعتين متشابهتين في التوزيع كانوا بيتقفلوا غلط.
            // «الصفحة اتقلبت» = محتوى الورقة اتغيّر (سطور/حواف/توزيع) أو الفريم اتغيّر كتير.
            // الأول هو المهم: ورقة جديدة بنفس الإضاءة ونفس وضع الموبايل مابتغيّرش الفريم كله.
            boolean contentMoved = profile != null && captureProfile != null
                    && lastContentDist >= CONTENT_TURN;
            boolean moved = captureGrid == null || lastMad >= TURN_MAD || contentMoved;
            lastReason = captureGrid == null ? "first-page"
                    : (lastMad >= TURN_MAD ? "frame-changed(" + Math.round(lastMad * 10) / 10.0 + "≥" + TURN_MAD + ")"
                    : (contentMoved ? "content-changed" : "same-page(mad=" + Math.round(lastMad * 10) / 10.0 + ")"));
            // قرار فوري: المحتوى اتغيّر والفريم ثابت (مفيش إيد ولا اهتزاز) → لقطة على طول،
            // من غير سلسلة WAIT_STABLE ولا انتظار ثبات زيادة.
            boolean stillNow = frameMad < STABLE_MAD && motionFrac < MOTION_MAX_FRAC;
            if (contentMoved && stillNow && (lastCaptureAt == 0 || now - lastCaptureAt >= gapMs)) {
                lastReason = "instant(content, still)";
                captureGrid = grid;
                if (profile != null) captureProfile = profile.clone();
                lastCaptureAt = now;
                changeCount = 0;
                stableSince = 0;
                stableCount = 0;
                captures++;
                return CAPTURE;
            }
            if (moved) {
                changeCount++;
                if (changeCount >= CHANGE_FRAMES) {
                    // الورقة الجديدة اتأكدت: نبدأ عدّ الثبات فورًا (بعد ~2 فريم = ~66 مللي)
                    state = WAIT_STABLE;
                    prevGrid = grid;
                    stableSince = now;
                    stableCount = 1;
                    changeCount = 0;
                }
            } else {
                changeCount = 0;
            }
            return NONE;
        }
        // WAIT_STABLE
        lastMad = prevGrid != null ? PageDiff.mad(grid, prevGrid) : 0;
        lastContentDist = (profile != null && captureProfile != null)
                ? PageDiff.profileDist(profile, captureProfile) : 99;
        boolean still = lastMad < STABLE_MAD;
        boolean noHand = motionFrac < MOTION_MAX_FRAC;
        if (!still || !noHand) {
            lastReason = !still ? "moving(" + Math.round(lastMad * 10) / 10.0 + ")" : "hand";
            // إيد دخلت أو الفريم بيتحرك: نبدأ عدّ الثبات من الأول
            stableSince = 0;
            stableCount = 0;
            prevGrid = grid;
            return NONE;
        }
        if (stableSince == 0) stableSince = now;
        prevGrid = grid;
        stableCount++;
        if (stableCount < stableFrames) { lastReason = "stable-count(" + stableCount + "/" + stableFrames + ")"; return NONE; }
        if (now - stableSince < (captures == 0 ? stableFirstMs : stableNextMs)) {
            lastReason = "stable-time(" + (now - stableSince) + "ms)"; return NONE;
        }
        if (lastCaptureAt != 0 && now - lastCaptureAt < gapMs) {
            lastReason = "gap(" + (now - lastCaptureAt) + "/" + gapMs + "ms)"; return NONE;
        }
        // حماية التكرار: لو الفريم شبه فريم آخر لقطة (فرق < 2) **والمحتوى هو هو** → نفس الورقة.
        // مهم: صفحة جديدة بنفس الإضاءة/الوضع بيدي فرق فريم ~0، فالحكم بيقع على المحتوى.
        boolean sameContent = !(profile != null && captureProfile != null
                && PageDiff.profileDist(profile, captureProfile) >= CONTENT_TURN);
        if (captureGrid != null && PageDiff.mad(grid, captureGrid) < SAME_MAD && sameContent) {
            lastReason = "same-page-gate";
            return NONE;
        }
        captureGrid = grid;
        if (profile != null) captureProfile = profile.clone();
        lastCaptureAt = now;
        state = WAIT_CHANGE;
        stableSince = 0;
        stableCount = 0;
        changeCount = 0;
        captures++;
        lastReason = "capture";
        return CAPTURE;
    }
}
