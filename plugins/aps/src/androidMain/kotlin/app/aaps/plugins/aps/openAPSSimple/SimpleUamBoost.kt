package app.aaps.plugins.aps.openAPSSimple

import kotlin.math.max
import kotlin.math.min

/**
 * SimpleUamBoost - the "unannounced meal" part of the Simple APS. SHADOW ONLY for now.
 *
 * The idea comes from AutoISF (`OpenAPSAutoISFPlugin.autoISF()`): two signals that say "the glucose
 * is rising and the normal dose is too small":
 *  - BG acceleration: the rise gets faster (parabola fit, only when the fit is good).
 *  - Plateau: the glucose stayed high for a long time.
 * AutoISF turns them into an ISF lift. Here they become one DOSE multiplier. A lift of f on the ISF
 * means f times more insulin, so the two views are the same number.
 *
 * Differences to AutoISF, on purpose:
 *  - The weights are fixed constants. The user has no setting for them.
 *  - The result is capped: [MIN_MULTIPLIER] to [MAX_MULTIPLIER].
 *  - Below the target (plus [LIFT_ABOVE_TARGET_MGDL]) there is never a lift. Only a brake is allowed.
 *  - The pp factor and the BG-range factor of AutoISF are not used.
 *
 * The weights and caps are STARTING VALUES. AutoISF has no default for them (its default is 0 =
 * off), so there is no proven number to copy. They are not tuned. The shadow log and the Analyzer
 * are the way to tune them. Do not use them for real dosing before that.
 *
 * Pure: no Android, no state, no I/O.
 */
object SimpleUamBoost {

    /** Weight of the acceleration factor. Starting value, not tuned. */
    const val ACCEL_WEIGHT = 0.10

    /** Weight of the brake (the rise slows down or the glucose falls faster). Starting value, not tuned. */
    const val BRAKE_WEIGHT = 0.10

    /** Weight of the plateau factor. Starting value, not tuned. */
    const val DURA_WEIGHT = 0.50

    /** Highest multiplier. Starting value, not tuned. */
    const val MAX_MULTIPLIER = 1.5

    /** Lowest multiplier (the brake). Starting value, not tuned. */
    const val MIN_MULTIPLIER = 0.8

    /** The parabola fit must be at least this good (r squared). Same limit as AutoISF. */
    const val MIN_FIT_CORRELATION = 0.9

    /** A plateau must last at least this long (minutes). Same limit as AutoISF. */
    const val MIN_PLATEAU_MINUTES = 10.0

    /** A lift needs the glucose to be at least this far above the target (mg/dL). */
    const val LIFT_ABOVE_TARGET_MGDL = 10.0

    /**
     * @property bg current glucose, mg/dL.
     * @property targetMgdl the target, mg/dL.
     * @property bgAcceleration parabola acceleration (mg/dL per 5 min squared). Positive = rise gets faster.
     * @property fitCorrelation quality of the parabola fit, 0 to 1.
     * @property plateauMinutes how long the glucose stayed within about 5% of its level.
     * @property plateauAverage the average glucose during that time, mg/dL.
     */
    data class Inputs(
        val bg: Double,
        val targetMgdl: Double,
        val bgAcceleration: Double,
        val fitCorrelation: Double,
        val plateauMinutes: Double,
        val plateauAverage: Double,
    )

    /**
     * @property multiplier the final dose multiplier, inside [MIN_MULTIPLIER]..[MAX_MULTIPLIER].
     * @property accelFactor the acceleration part before the cap, 1.0 = no effect.
     * @property duraFactor the plateau part before the cap, 1.0 = no effect.
     */
    data class Result(
        val multiplier: Double,
        val accelFactor: Double,
        val duraFactor: Double,
    ) {

        companion object {

            val NEUTRAL = Result(multiplier = 1.0, accelFactor = 1.0, duraFactor = 1.0)
        }
    }

    fun compute(input: Inputs): Result {
        if (!input.bg.isFinite() || input.bg <= 0.0 || !input.targetMgdl.isFinite() || input.targetMgdl <= 0.0) {
            return Result.NEUTRAL
        }
        val aboveTarget = input.bg >= input.targetMgdl + LIFT_ABOVE_TARGET_MGDL

        val accelFactor = accelFactor(input, aboveTarget)
        val duraFactor = if (aboveTarget) duraFactor(input) else 1.0

        // As in AutoISF: the strongest lift wins, it is not a sum. A brake then weakens it.
        var multiplier = max(1.0, max(accelFactor, duraFactor))
        if (accelFactor < 1.0) multiplier *= accelFactor
        multiplier = multiplier.coerceIn(MIN_MULTIPLIER, MAX_MULTIPLIER)

        return Result(multiplier = multiplier, accelFactor = accelFactor, duraFactor = duraFactor)
    }

    private fun accelFactor(input: Inputs, aboveTarget: Boolean): Double {
        val corr = input.fitCorrelation
        val acc = input.bgAcceleration
        if (!corr.isFinite() || !acc.isFinite() || corr < MIN_FIT_CORRELATION) return 1.0

        // 0 at correlation 0.9, 1 at correlation 1.0 (same as AutoISF).
        val fitShare = 10.0 * (corr - MIN_FIT_CORRELATION)
        val weight = when {
            acc > 0.0 -> if (aboveTarget) ACCEL_WEIGHT else 0.0   // no lift near or below the target
            acc < 0.0 -> BRAKE_WEIGHT                             // a brake is always allowed
            else -> 0.0
        }
        return 1.0 + acc * weight * fitShare
    }

    private fun duraFactor(input: Inputs): Double {
        val minutes = input.plateauMinutes
        val average = input.plateauAverage
        if (!minutes.isFinite() || !average.isFinite()) return 1.0
        if (minutes < MIN_PLATEAU_MINUTES || average <= input.targetMgdl) return 1.0

        // Same formula as AutoISF: longer and higher above the target = stronger.
        val minutesPart = minutes / 60.0
        val levelPart = DURA_WEIGHT / input.targetMgdl
        return 1.0 + minutesPart * levelPart * (average - input.targetMgdl)
    }
}
