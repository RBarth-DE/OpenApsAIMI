package app.aaps.plugins.aps.openAPSSimple

import java.util.Locale

/**
 * SimpleManualBolus - log helper. SHADOW ONLY, it never doses.
 *
 * It answers one question for the replay: "did the user give a manual bolus while the glucose was
 * falling, and how low did the glucose go afterwards?"
 * (Two meals on 2026-11-03/04 had a calculator bolus at a falling glucose and a low after it.)
 *
 * It keeps the last cycles in memory to know the glucose at the time of the bolus. After an app
 * restart the memory is empty, so for an older bolus the glucose at bolus time is "NA".
 *
 * Tag: `simpleBolus=<units>,<minutesAgo>,<bgAtBolus>,<deltaAtBolus>,<falling 0/1/NA>,<lowestBgSince>; `
 * or `simpleBolus=NONE; ` when there was no manual bolus in the last [WINDOW_MS].
 *
 * Not thread safe. The caller runs it from the loop cycle only.
 */
class SimpleManualBolus {

    private class Sample(val timeMs: Long, val bg: Double, val delta: Double)

    private val samples = ArrayDeque<Sample>()
    private var trackedBolusMs: Long? = null
    private var lowestBg: Double? = null

    /** The cycle sample at the time of the tracked bolus. Kept, because the memory is cut after [KEEP_MS]. */
    private var atBolus: Sample? = null

    /**
     * Call once per cycle.
     *
     * @param nowMs time of this cycle.
     * @param bg current glucose, mg/dL. Zero or less = no value, the cycle is skipped.
     * @param delta last glucose change per 5 min.
     * @param boluses manual boluses of the last [WINDOW_MS] as (time ms, units). No SMB, no priming.
     * @return the tag text (ends with "; ").
     */
    fun tag(nowMs: Long, bg: Double, delta: Double, boluses: List<Pair<Long, Double>>): String {
        if (!bg.isFinite() || bg <= 0.0) return "simpleBolus=NA; "
        samples.addLast(Sample(nowMs, bg, delta))
        while (samples.isNotEmpty() && nowMs - samples.first().timeMs > KEEP_MS) samples.removeFirst()

        val bolus = boluses
            .filter { (t, u) -> u >= MIN_UNITS && t <= nowMs && nowMs - t <= WINDOW_MS }
            .maxByOrNull { (t, _) -> t }
        if (bolus == null) {
            trackedBolusMs = null
            lowestBg = null
            atBolus = null
            return "simpleBolus=NONE; "
        }
        val (bolusMs, units) = bolus
        if (trackedBolusMs != bolusMs) {
            trackedBolusMs = bolusMs
            atBolus = samples.lastOrNull { s -> s.timeMs <= bolusMs && bolusMs - s.timeMs <= MAX_SAMPLE_AGE_MS }
            // The lowest value from the bolus time until now (in memory), or only now.
            lowestBg = samples.filter { s -> s.timeMs >= bolusMs }.minOfOrNull { s -> s.bg } ?: bg
        }
        lowestBg = minOf(lowestBg ?: bg, bg)

        val at = atBolus
        val minutesAgo = (nowMs - bolusMs) / 60_000L
        val falling = at?.let { s -> if (s.delta <= FALLING_DELTA) "1" else "0" } ?: "NA"
        return String.format(
            Locale.US, "simpleBolus=%.2f,%d,%s,%s,%s,%.0f; ",
            units, minutesAgo,
            at?.let { s -> String.format(Locale.US, "%.0f", s.bg) } ?: "NA",
            at?.let { s -> String.format(Locale.US, "%.1f", s.delta) } ?: "NA",
            falling, lowestBg
        )
    }

    companion object {

        /** Look back this far for a manual bolus. */
        const val WINDOW_MS = 180L * 60_000L

        /** Keep the cycle memory this long. */
        const val KEEP_MS = 30L * 60_000L

        /** Smaller boluses are ignored (small corrections). */
        const val MIN_UNITS = 0.5

        /** A delta (mg/dL per 5 min) at or below this counts as falling. */
        const val FALLING_DELTA = -3.0

        /** The cycle sample for the bolus must be at most this old at bolus time. */
        const val MAX_SAMPLE_AGE_MS = 10L * 60_000L
    }
}
