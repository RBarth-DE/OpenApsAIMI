package app.aaps.plugins.aps.openAPSSimple

import java.util.Locale

/**
 * SimpleSportRule - during sport the dose goes only through the basal rate, never through SMB.
 *
 * The tag is shadow only. The Boost engine also applies the rule with [limited] (a limit only, off above
 * [GATE_MAX_BG_MGDL]), when the Simple shadow runs.
 *
 * One action for the user: set the SPORT context before the sport. No target and no extra setting.
 *  - LEAD_IN: the SPORT context is on and the body is not working yet. The user can reach his start glucose with
 *    carbs. The engine must not answer the rise with SMB.
 *  - EXERT: the body is really working now (heart rate, see [SimpleContext.isExertion]). Works without a context too.
 *  - TAIL: after the exertion. With a SPORT context it lasts until the context ends (the user can end it early).
 *    Without a context it lasts [TAIL_MIN] minutes. The sport still lowers the glucose, and a rise often follows it.
 *  - NONE: the rule is off.
 *
 * In every phase except NONE the rule blocks the SMB and caps the temp basal at [BASAL_CAP_FACTOR] times
 * the profile basal. The tag shows what the engine did before the rule, so the user can compare.
 *
 * It is a pure object and has no state. The caller keeps the time of the last exertion.
 */
object SimpleSportRule {

    /** Minutes after the last exertion in which the rule stays on. */
    const val TAIL_MIN = 30

    /** The temp basal cap, as a multiple of the profile basal. */
    const val BASAL_CAP_FACTOR = 1.5

    /** Above this glucose (mg/dL) the rule is off, so a real high can still be corrected. */
    const val GATE_MAX_BG_MGDL = 250.0

    enum class Phase { NONE, LEAD_IN, EXERT, TAIL }

    /** The SMB (units, or null) and the temp basal rate (U/h, or null) after the rule. */
    data class Limited(val smbU: Double?, val rate: Double?)

    /**
     * The rule as a limit. In a sport phase, and while glucose is not above [GATE_MAX_BG_MGDL], the SMB goes to 0
     * and the temp basal rate goes down to [BASAL_CAP_FACTOR] times [profileBasal]. It never raises a dose or a
     * rate. A missing SMB or rate stays missing.
     *
     * Why: on 2026-12-15 the engine gave 3.7 U of SMB and temp basals up to 3.75 U/h in the lead-in of a run
     * (BG 195 to 250, target 180). Glucose then fell from 287 to 45 in 50 minutes.
     */
    fun limited(phase: Phase, smbU: Double?, rate: Double?, profileBasal: Double, bgMgdl: Double): Limited =
        if (phase == Phase.NONE) Limited(smbU, rate) else limit(smbU, rate, profileBasal, bgMgdl)

    /** The limit itself, without the sport phase. The alcohol limit of the engine uses it too. */
    fun limit(smbU: Double?, rate: Double?, profileBasal: Double, bgMgdl: Double): Limited {
        if (bgMgdl > GATE_MAX_BG_MGDL) return Limited(smbU, rate)
        val newSmb = if (smbU != null && smbU > 0.0) 0.0 else smbU
        val cap = profileBasal * BASAL_CAP_FACTOR
        val newRate = if (rate != null && rate.isFinite() && rate > cap) cap else rate
        return Limited(newSmb, newRate)
    }

    /**
     * @param sportContextStartMs start of the active SPORT context, or null when there is none.
     * @param exertionNow true when the body is really working now.
     * @param lastExertionMs the last time the body was working (including now), or null when never seen.
     */
    fun phase(sportContextStartMs: Long?, exertionNow: Boolean, lastExertionMs: Long?, nowMs: Long): Phase = when {
        exertionNow -> Phase.EXERT
        sportContextStartMs != null ->
            if (lastExertionMs != null && lastExertionMs >= sportContextStartMs) Phase.TAIL else Phase.LEAD_IN
        lastExertionMs != null && nowMs - lastExertionMs in 0..TAIL_MIN * 60_000L -> Phase.TAIL
        else -> Phase.NONE
    }

    /**
     * `simpleSport=<phase>,<smbU>,<rate>,<capRate>; ` or `simpleSport=NONE; `.
     * smbU and rate are what the engine did. A rate of NA means the engine set no temp basal this cycle.
     * The shadow would give smbU 0 and a rate not above capRate.
     */
    fun tag(phase: Phase, engineSmbU: Double?, engineRate: Double?, profileBasal: Double): String {
        if (phase == Phase.NONE) return "simpleSport=NONE; "
        val rate = if (engineRate != null && engineRate.isFinite()) String.format(Locale.US, "%.2f", engineRate) else "NA"
        return String.format(
            Locale.US, "simpleSport=%s,%.2f,%s,%.2f; ",
            phase.name, engineSmbU ?: 0.0, rate, profileBasal * BASAL_CAP_FACTOR
        )
    }
}
