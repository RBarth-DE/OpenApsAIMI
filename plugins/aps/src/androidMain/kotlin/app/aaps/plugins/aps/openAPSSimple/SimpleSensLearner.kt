package app.aaps.plugins.aps.openAPSSimple

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

/**
 * SimpleSensLearner - a slow, clamped learner for the sensitivity of the user. SHADOW ONLY for now.
 *
 * The idea comes from AIMI (`autodrive/learning/OnlineLearner`): compare the predicted glucose with
 * the glucose that really came, and move a sensitivity multiplier a small step in the right direction.
 * This class is much smaller and has hard limits.
 *
 * How it works:
 *  1. At a quiet cycle it remembers the prediction for 30 minutes ahead.
 *  2. When the 30 minutes are over it measures the error: real glucose minus predicted glucose.
 *  3. Real glucose higher than predicted = the insulin works less than expected = lower sensitivity.
 *     The multiplier moves a small step down. Real glucose lower = it moves a small step up.
 *
 * Meal data must not teach it. An unannounced meal makes the real glucose higher than predicted and
 * would look like "insulin works less" (the V7 shadow found the same trap). So it only learns from
 * quiet cycles: no meal state, and the glucose is flat at the moment of the prediction.
 * The multiplier leaks back to 1.0 a little every step, so old lessons fade.
 *
 * The limits and step sizes are STARTING VALUES, not tuned.
 *
 * The state can be saved and loaded ([serialize], [deserialize]), so a restart or an app update does
 * not throw away what it learned. The saved text has a version. A text with another version, a
 * damaged text, or numbers outside the limits is NOT used: the learner starts again at 1.0. That is
 * also the reset: change [STATE_VERSION] and every saved state is dropped.
 *
 * Not thread safe. The caller runs it from the loop cycle only.
 */
class SimpleSensLearner {

    private class Pending(val dueMs: Long, val predictedBg: Double)

    private val pending = ArrayDeque<Pending>()

    /** The sensitivity multiplier. Above 1.0 = the user is more sensitive (needs less insulin). */
    var multiplier: Double = 1.0
        private set

    /** How many errors were used so far. For the log. */
    var samples: Int = 0
        private set

    /**
     * Call once per loop cycle.
     *
     * @param nowMs time of this cycle.
     * @param bg current glucose, mg/dL. Zero or less = no usable value, the cycle is skipped.
     * @param predictedBg30 the prediction for 30 minutes ahead, mg/dL, or null if there is none.
     * @param quiet true if no meal state is active and the glucose is flat right now.
     * @return the multiplier after this cycle.
     */
    fun onCycle(nowMs: Long, bg: Double, predictedBg30: Double?, quiet: Boolean): Double {
        if (!bg.isFinite() || bg <= 0.0) return multiplier

        matureDue(nowMs, bg)

        if (quiet && predictedBg30 != null && predictedBg30.isFinite() && predictedBg30 > 0.0) {
            // One prediction per cycle at most. Two calls in the same 5-minute bucket count once.
            val last = pending.lastOrNull()
            if (last == null || nowMs - (last.dueMs - HORIZON_MS) >= MIN_SPACING_MS) {
                pending.addLast(Pending(dueMs = nowMs + HORIZON_MS, predictedBg = predictedBg30))
                while (pending.size > MAX_PENDING) pending.removeFirst()
            }
        }
        return multiplier
    }

    private fun matureDue(nowMs: Long, bg: Double) {
        while (pending.isNotEmpty() && pending.first().dueMs <= nowMs) {
            val item = pending.removeFirst()
            // A very late sample (the phone was off) says nothing about the 30 minute error.
            if (nowMs - item.dueMs > MAX_LATE_MS) continue
            learn(bg - item.predictedBg)
        }
    }

    private fun learn(errorMgdl: Double) {
        // Positive error (real higher than predicted) lowers the multiplier.
        val scaled = (errorMgdl / ERROR_SCALE_MGDL).coerceIn(-1.0, 1.0)
        val leaked = 1.0 + (multiplier - 1.0) * LEAK
        multiplier = (leaked - STEP * scaled).coerceIn(MIN_MULTIPLIER, MAX_MULTIPLIER)
        samples++
    }

    /**
     * The state as text: version, multiplier, sample count and the waiting predictions.
     * The waiting list is saved too, so an app restart does not lose the last 30 minutes.
     */
    fun serialize(): String {
        val waiting = JSONArray()
        pending.forEach { waiting.put(JSONArray().put(it.dueMs).put(it.predictedBg)) }
        return JSONObject()
            .put("v", STATE_VERSION)
            .put("m", multiplier)
            .put("n", samples)
            .put("pend", waiting)
            .toString()
    }

    /** Back to the start. For a user reset and for tests. */
    fun reset() {
        pending.clear()
        multiplier = 1.0
        samples = 0
    }

    /** True if the multiplier sits on one of its limits. A sign that the real cause is something else. */
    fun atLimit(): Boolean = abs(multiplier - MIN_MULTIPLIER) < 1e-9 || abs(multiplier - MAX_MULTIPLIER) < 1e-9

    companion object {

        /** Version of the saved text. Change it to drop every saved state (a reset for all users). */
        const val STATE_VERSION = 2
        // History: 1 -> 2 on 2026-12-23. The learner sat at 0.80-0.87 for weeks, but its real 30 minute errors of
        // the last week were balanced (median -1 mg/dL) and the slow leak could not bring it back to 1.0.

        /**
         * Builds a learner from saved text. Returns a fresh learner (multiplier 1.0) if the text is
         * null, blank, damaged, has another version, or holds a number outside the limits.
         * It never throws.
         */
        fun deserialize(text: String?): SimpleSensLearner {
            val learner = SimpleSensLearner()
            if (text.isNullOrBlank()) return learner
            return runCatching {
                val json = JSONObject(text)
                if (json.getInt("v") != STATE_VERSION) return learner
                val m = json.getDouble("m")
                val n = json.getInt("n")
                if (!m.isFinite() || m < MIN_MULTIPLIER || m > MAX_MULTIPLIER || n < 0) return learner
                val waiting = json.getJSONArray("pend")
                if (waiting.length() > MAX_PENDING) return learner
                val items = ArrayList<Pending>(waiting.length())
                for (i in 0 until waiting.length()) {
                    val pair = waiting.getJSONArray(i)
                    val due = pair.getLong(0)
                    val predicted = pair.getDouble(1)
                    if (!predicted.isFinite() || predicted <= 0.0) return learner
                    items.add(Pending(due, predicted))
                }
                learner.multiplier = m
                learner.samples = n
                items.forEach { learner.pending.addLast(it) }
                learner
            }.getOrElse { SimpleSensLearner() }
        }

        const val HORIZON_MS = 30L * 60_000L

        /** Lowest multiplier. Same range as the V5 sensitivity setting (0.8 to 1.2). Starting value. */
        const val MIN_MULTIPLIER = 0.8

        /** Highest multiplier. Starting value. */
        const val MAX_MULTIPLIER = 1.2

        /** An error of this size (mg/dL) or more gives the full step. Starting value. */
        const val ERROR_SCALE_MGDL = 30.0

        /** The biggest step per sample. At 12 samples per hour the multiplier can move about 0.036 per hour. */
        const val STEP = 0.003

        /** Each sample keeps this share of the distance to 1.0. Makes old lessons fade. Starting value. */
        const val LEAK = 0.998

        /** Two predictions must be at least this far apart (one cycle). */
        const val MIN_SPACING_MS = 4L * 60_000L

        /** Samples later than this after the due time are dropped. */
        const val MAX_LATE_MS = 10L * 60_000L

        /** Upper size of the waiting list (3 hours of cycles). */
        const val MAX_PENDING = 40
    }
}
