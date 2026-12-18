package app.aaps.plugins.aps.openAPSSimple

import app.aaps.plugins.aps.openAPSBoostV5.MealHypothesis
import java.util.Locale
import kotlin.math.abs

/**
 * SimpleShadow - the "Simple" APS. It is SHADOW ONLY.
 *
 * Design: `docs/SIMPLE_APS_DESIGN.md`.
 *
 * Each engine cycle it takes the dose the shared Boost engine would give (the baseline) and shows
 * what the Simple parts would change:
 *  - [SimpleUamBoost]: a multiplier from glucose acceleration and plateau (idea of AutoISF).
 *  - [SimpleSensLearner]: a slow sensitivity multiplier learned from quiet cycles (idea of AIMI).
 *  would-dose = baseline x UAM multiplier / sensitivity multiplier.
 * Each part is applied exactly once, here, and nowhere else.
 *  - [SimpleMealPlan]: an announced meal preset (a Care Portal note). It is shown NEXT TO the
 *    would-dose and is not added to it: how the two combine is decided later, with real data.
 *
 * The `would` value in the `simple=` tag has NOT passed the gates. The baseline is the engine dose
 * before the V6 override. So that number shows the direction and size of the change, not a dose that
 * would be allowed. [gatedTag] gives the second value: the same would-dose after the gates of the
 * engine seam (see [gate]). The full V5 `SafetyGates` still come before any real dosing (design, section 7).
 *
 * Safety rules:
 *  - It reads only plain values. It never gets the `RT` object, so it cannot change a dose.
 *  - The caller appends the returned tag to the reason text. It does NOT add a field to `RT`:
 *    a new `RT` field can crash the app at start (see the note in `RT.kt`, "KAIROS Twin SHADOW").
 *  - It never throws. A failure returns null and the loop cycle goes on as before.
 *
 * Tag: `simple=p2,<state>,<baseline>,<uam>,<sens>,<would>,<accelF>,<duraF>,<samples>,
 *        <preset>,<minutesSince>,<dueShare>,<presetRemainingU>; `
 * With no active preset the last four are `NONE,NA,NA,NA`.
 * `<baseline>` is the engine dose BEFORE the override, caps and gates. [finalTag] gives the dose after them.
 * Second tags after the override: `simpleFinal=<engine dose>; simpleGated=<would after gates>,<limit>; `.
 */
class SimpleShadow(
    private val loadState: () -> String,
    private val saveState: (String) -> Unit,
    private val logError: (String, Throwable) -> Unit,
) {

    /**
     * The learner is loaded from the saved text on first use, so a restart or an app update does
     * not lose what it learned. A damaged or old text gives a fresh learner (see [SimpleSensLearner.deserialize]).
     */
    private val learner: SimpleSensLearner by lazy {
        SimpleSensLearner.deserialize(runCatching { loadState() }.getOrNull())
    }

    /** The would-dose of the last cycle, before the gates. Null if the cycle gave none. For [gatedTag]. */
    private var lastWouldU: Double? = null

    /** UAM boost / learned sensitivity of the last cycle (without the context factor). Null if the cycle gave none. */
    private var lastScale: Double? = null

    /** The preset flow result of the last cycle. Null if there was none or it failed. */
    private var lastFlow: SimplePresetFlow.Result? = null

    /** The last text that was saved. A cycle that changes nothing writes nothing. */
    private var lastSaved: String? = null

    /**
     * @param nowMs time of this cycle.
     * @param bg current glucose in mg/dL. Zero or less means no usable CGM value: no tag.
     * @param delta last glucose change per 5 min.
     * @param shortAvgDelta average change over the short window.
     * @param v5State the meal state of Boost V5 this cycle, or null if V5 gave no decision.
     * @param baselineDoseU the dose the shared Boost engine would give this cycle, in U, or null.
     * @param predictedBg30 the engine prediction for 30 minutes ahead, mg/dL, or null.
     * @param uamInputs glucose acceleration and plateau data, or null if not available this cycle.
     * @param meal the plan of the announced meal preset, or null if none is active.
     * @return the tag to append to the reason text (ends with "; "), or null for no tag.
     */
    fun runCycle(
        nowMs: Long,
        bg: Double,
        delta: Double,
        shortAvgDelta: Double,
        v5State: MealHypothesis?,
        baselineDoseU: Double?,
        predictedBg30: Double?,
        uamInputs: SimpleUamBoost.Inputs?,
        meal: SimpleMealPlan.Plan?,
    ): String? = try {
        lastWouldU = null
        lastScale = null
        lastFlow = null
        lastHeadroomU = 0.0
        lastCtxFactor = 1.0
        lastCtxHold = false
        if (bg <= 0.0) null
        else {
            val quiet = (v5State == null || v5State == MealHypothesis.IDLE) &&
                abs(delta) <= QUIET_DELTA && abs(shortAvgDelta) <= QUIET_DELTA
            val sens = learner.onCycle(nowMs = nowMs, bg = bg, predictedBg30 = predictedBg30, quiet = quiet)
            persistLearner()

            val uam = if (uamInputs != null) SimpleUamBoost.compute(uamInputs) else SimpleUamBoost.Result.NEUTRAL
            val would = baselineDoseU?.takeIf { it.isFinite() }?.let { it * uam.multiplier / sens }
            lastWouldU = would
            lastScale = uam.multiplier / sens

            "simple=$VERSION,${v5State?.name ?: "NONE"},${f(baselineDoseU)},${f(uam.multiplier)}," +
                "${f(sens)},${f(would)},${f(uam.accelFactor)},${f(uam.duraFactor)},${learner.samples}," +
                "${meal?.preset?.name ?: "NONE"},${meal?.let { String.format(Locale.US, "%.0f", it.minutesSince) } ?: "NA"}," +
                "${f(meal?.dueShare)},${f(meal?.remainingU)}; "
        }
    } catch (t: Throwable) {
        logError("Simple shadow cycle failed (swallowed - dosing path untouched)", t)
        null
    }

    private val flow = SimplePresetFlow()

    /** Meal IOB headroom of the last flow result. [gatedTag] adds it to the IOB room (R1). */
    private var lastHeadroomU = 0.0

    /**
     * Tag of the preset flow v2 for this cycle: `simpleFlow=<stage>,<offset>,<miniU>,<confirmNow>,<burstU>,<expiresIn>; `.
     * Shadow only. Never throws: a failure gives `simpleFlow=NA; `.
     */
    fun flowTag(inputs: SimplePresetFlow.Inputs): String = try {
        val r = flow.evaluate(inputs)
        lastHeadroomU = r.headroomU
        lastFlow = r
        r.tag()
    } catch (t: Throwable) {
        lastHeadroomU = 0.0
        lastFlow = null
        logError("Simple preset flow failed (swallowed)", t)
        "simpleFlow=NA; "
    }

    /**
     * Tag with the would-dose of this cycle after the gates: `simpleGated=0.300,MAXSMB; `.
     * Call it after [runCycle] and [flowTag] in the same cycle, when the engine seam is done. `NA,NA` = there was
     * no would-dose this cycle. Never throws.
     */
    fun gatedTag(maxSmbU: Double, iobHeadroomU: Double, blockedBy: String?, stepU: Double): String = try {
        // The meal headroom (R1) is extra IOB room above the normal limit, only after a confirm.
        // Boost off (for example a high temp target) only blocks the engine. The shadow still computes the
        // would-dose, so the context hold can be seen on sport days. The limit then starts with "BOOSTOFF:".
        val boostOff = blockedBy == BOOST_OFF
        val r = lastWouldU?.let {
            gate(it * lastCtxFactor * (if (lastCtxHold) SimpleContext.HOLD_SCALE else 1.0), maxSmbU, iobHeadroomU + lastHeadroomU, if (boostOff) null else blockedBy, stepU)
        }
        val limit = r?.limit?.let { if (boostOff) "$BOOST_OFF:$it" else it } ?: "NA"
        "simpleGated=${f(r?.doseU)},$limit; "
    } catch (t: Throwable) {
        logError("Simple gated tag failed (swallowed)", t)
        "simpleGated=NA,NA; "
    }

    private val manualBolus = SimpleManualBolus()

    /**
     * The ACTIVE Simple dose for this cycle (design step 6). Only the Simple plugin calls it. Call it after [runCycle],
     * [flowTag] and [contextTag] of the same cycle. See [SimpleActive] for the rules.
     *
     * @param engineDoseU the SMB the engine decided this cycle (after the V6 override), U.
     * @return the decision and its tag, or null if the cycle had no usable Simple values (then the engine dose stays).
     */
    fun activeDecision(
        engineDoseU: Double,
        maxSmbU: Double,
        iobRoomU: Double,
        cumulativeRoomU: Double,
        stepU: Double,
        blockedBy: String?,
        lowGuard: Boolean,
    ): Pair<SimpleActive.Result, String>? = try {
        val scale = lastScale?.let { it * lastCtxFactor }
        val flow = lastFlow
        if (scale == null && flow == null) null
        else {
            val result = SimpleActive.decide(
                SimpleActive.Inputs(
                    engineDoseU = engineDoseU, scale = scale,
                    miniU = flow?.miniU ?: 0.0, burstU = flow?.burstU ?: 0.0,
                    maxSmbU = maxSmbU, iobRoomU = iobRoomU, cumulativeRoomU = cumulativeRoomU,
                    stepU = stepU, blockedBy = blockedBy, lowGuard = lowGuard,
                )
            )
            result to result.tag(engineDoseU, scale)
        }
    } catch (t: Throwable) {
        logError("Simple active decision failed (swallowed - engine dose stays)", t)
        null
    }

    /**
     * Tag with the numbers needed to check the ISF later: `simpleIsf=<engineIsf>,<activity>,<iob>,<profileIsf>,<circadian>; `.
     * engineIsf = `variable_sens` of this cycle (mg/dL per U), BEFORE the circadian factor. The ISF the dose math
     * used is engineIsf x circadian (1.0 when the circadian ISF is off). activity = insulin activity (U per minute).
     * profileIsf = the plain profile ISF. A missing or bad number is written as NA. Never throws.
     */
    fun isfTag(
        engineIsf: Double?,
        activityUPerMin: Double?,
        iobU: Double?,
        profileIsf: Double?,
        circadianFactor: Double? = null,
    ): String = try {
        fun n(v: Double?, digits: Int) =
            if (v == null || !v.isFinite()) "NA" else String.format(Locale.US, "%.${digits}f", v)
        "simpleIsf=${n(engineIsf, 2)},${n(activityUPerMin, 5)},${n(iobU, 3)},${n(profileIsf, 1)},${n(circadianFactor, 3)}; "
    } catch (t: Throwable) {
        logError("Simple ISF tag failed (swallowed)", t)
        "simpleIsf=NA; "
    }

    /** The context factor of this cycle (1.0 = none). [gatedTag] applies it before the gates. */
    private var lastCtxFactor = 1.0

    /** True when the context "hold" rule is on this cycle. [gatedTag] then cuts the would-dose to half. */
    private var lastCtxHold = false

    /**
     * Tag of the user context (sport, ill, stress, alcohol) from the Care Portal notes:
     * `simpleCtx=SPORT,MEDIUM,60,0.850,0; ` or `simpleCtx=NONE; `. See [SimpleContext].
     * Call once per cycle after [runCycle] and before [gatedTag]. Never throws: a failure gives
     * `simpleCtx=NA; ` and the factor stays 1.0.
     *
     * @param notes pairs of (time ms, note text).
     */
    fun contextTag(notes: List<Pair<Long, String?>>, nowMs: Long, bg: Double, delta: Double, iobU: Double, exertion: Boolean = true): String = try {
        lastCtxFactor = 1.0
        lastCtxHold = false
        val active = SimpleContext.pickActive(notes, nowMs)
        if (active == null || bg <= 0.0) SimpleContext.NONE_TAG
        else {
            val r = SimpleContext.evaluate(active, nowMs, bg, delta, iobU, exertion)
            lastCtxFactor = r.factor
            lastCtxHold = r.holding
            r.tag()
        }
    } catch (t: Throwable) {
        lastCtxFactor = 1.0
        lastCtxHold = false
        logError("Simple context tag failed (swallowed)", t)
        "simpleCtx=NA; "
    }

    /** Time of the last exertion seen. In memory only: after an app restart the tail of the sport rule starts fresh. */
    private var lastExertionMs: Long? = null

    /** The sport rule phase of the last cycle. For [sportTag]. */
    private var lastSportPhase: SimpleSportRule.Phase = SimpleSportRule.Phase.NONE

    /** The sport rule phase of the last cycle, for the engine. Valid only when the shadow ran in this cycle. */
    fun currentSportPhase(): SimpleSportRule.Phase = lastSportPhase

    /**
     * Works out the sport rule phase of this cycle (see [SimpleSportRule]). Call once per cycle, before [sportTag].
     * Never throws: a failure gives phase NONE.
     *
     * @param notes pairs of (time ms, note text).
     * @param exertion true when the body is really working now.
     */
    fun sportPhase(notes: List<Pair<Long, String?>>, nowMs: Long, exertion: Boolean) {
        try {
            if (exertion) lastExertionMs = nowMs
            val sport = SimpleContext.pickActive(notes, nowMs)?.takeIf { it.kind == SimpleContext.Kind.SPORT }
            lastSportPhase = SimpleSportRule.phase(sport?.startMs, exertion, lastExertionMs, nowMs)
        } catch (t: Throwable) {
            lastSportPhase = SimpleSportRule.Phase.NONE
            logError("Simple sport phase failed (swallowed)", t)
        }
    }

    /**
     * `simpleSport=<phase>,<smbU>,<rate>,<capRate>; ` for the phase of [sportPhase]. Call at the end of the cycle
     * with the dose and rate the engine really chose. Never throws: a failure gives `simpleSport=NA; `.
     */
    fun sportTag(engineSmbU: Double?, engineRate: Double?, profileBasal: Double): String = try {
        SimpleSportRule.tag(lastSportPhase, engineSmbU, engineRate, profileBasal)
    } catch (t: Throwable) {
        logError("Simple sport tag failed (swallowed)", t)
        "simpleSport=NA; "
    }

    /**
     * Tag about the last manual bolus and the glucose around it (see [SimpleManualBolus]):
     * `simpleBolus=<U>,<minutesAgo>,<bgAtBolus>,<deltaAtBolus>,<falling>,<lowestBgSince>; `.
     * Call once per cycle. Never throws: a failure gives `simpleBolus=NA; `.
     */
    fun bolusTag(nowMs: Long, bg: Double, delta: Double, manualBoluses: List<Pair<Long, Double>>): String = try {
        manualBolus.tag(nowMs, bg, delta, manualBoluses)
    } catch (t: Throwable) {
        logError("Simple manual bolus tag failed (swallowed)", t)
        "simpleBolus=NA; "
    }

    /** Saves the learner state. A failure is logged and the cycle goes on (the state stays in memory). */
    private fun persistLearner() {
        try {
            val text = learner.serialize()
            if (text != lastSaved) {
                saveState(text)
                lastSaved = text
            }
        } catch (t: Throwable) {
            logError("Simple learner state could not be saved (kept in memory)", t)
        }
    }

    /** Fixed format with a dot, so a script can parse the tag in any phone language. */
    private fun f(v: Double?): String = if (v == null) "NA" else String.format(Locale.US, "%.3f", v)

    companion object {

        /**
         * Tag with the engine dose after the V5/V6 override, caps and gates: `simpleFinal=0.500; `.
         * The `simple=` tag holds the dose BEFORE them. `NA` = the engine has no dose this cycle.
         * It is still before the loop's own constraints (for example the max IOB check in the loop).
         */
        fun finalTag(finalDoseU: Double?): String {
            val text = finalDoseU?.takeIf { it.isFinite() }?.let { String.format(Locale.US, "%.3f", it) } ?: "NA"
            return "simpleFinal=$text; "
        }

        /** The would-dose after the gates, and the gate that decided: NONE, BLOCKED:<why>, MAXSMB or IOB. */
        data class Gated(val doseU: Double, val limit: String)

        /**
         * Runs a would-dose through the gates of the engine seam, in this order:
         *  1. [blockedBy] not null (SMB not allowed, cumulative SMB cap reached, sleeping, Boost off) = 0 U.
         *  2. Cap at [maxSmbU] (basal minutes limit of the engine).
         *  3. Cap at [iobHeadroomU] (max IOB minus IOB now).
         *  4. Round DOWN to the pump step [stepU]. Never below 0.
         * These are the gates that are cheap to copy. The V5 `SafetyGates` (low guard, post rescue
         * and so on) are NOT included yet, so a gated value can still be higher than a real dose.
         */
        fun gate(wouldU: Double, maxSmbU: Double, iobHeadroomU: Double, blockedBy: String?, stepU: Double): Gated {
            if (!wouldU.isFinite() || wouldU <= 0.0) return Gated(0.0, "NONE")
            if (blockedBy != null) return Gated(0.0, "BLOCKED:$blockedBy")
            var dose = wouldU
            var limit = "NONE"
            if (maxSmbU.isFinite() && dose > maxSmbU) { dose = maxSmbU; limit = "MAXSMB" }
            val room = if (iobHeadroomU.isFinite()) iobHeadroomU.coerceAtLeast(0.0) else 0.0
            if (dose > room) { dose = room; limit = "IOB" }
            if (stepU > 0.0) dose = Math.floor(dose / stepU + 1e-9) * stepU
            return Gated(dose.coerceAtLeast(0.0), limit)
        }

        /** The engine reason when Boost is off. The shadow ignores it. Same text as in the Boost plugin. */
        private const val BOOST_OFF = "BOOSTOFF"

        /** Version. Changes when a part is added, so the Analyzer can tell the logs apart. */
        const val VERSION = "p2"

        /** A cycle is "flat" when the glucose changes by no more than this per 5 minutes. Same as the V7 shadow. */
        const val QUIET_DELTA = 3.0
    }
}
