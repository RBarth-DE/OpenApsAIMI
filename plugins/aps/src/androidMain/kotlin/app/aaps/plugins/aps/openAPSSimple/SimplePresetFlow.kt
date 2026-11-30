package app.aaps.plugins.aps.openAPSSimple

import app.aaps.plugins.aps.openAPSBoostV5.MealHypothesis

/**
 * SimplePresetFlow - preset flow v2 (design section 12.2). SHADOW ONLY: it says what would happen.
 *
 * Stages for one announced meal:
 *  1. ARMED: the note is valid, the meal has not been seen yet. A hypo-safe mini pre-bolus is
 *     suggested: only as much as keeps glucose above [FLOOR_MGDL] even if no carbs come:
 *     `(bg - floor) / isf - iob`, never below 0, and only when glucose is flat or rising.
 *  2. CONFIRMED: the first clear rise (fast confirm) or a Boost meal state after the meal time.
 *     ONE larger dose is suggested: [BURST_SHARE] of the preset insulin minus all insulin given
 *     since the note, capped by the max-burst cap and the IOB room. Only in the first
 *     [BURST_WINDOW_MIN] minutes after the confirm.
 *  3. EXPIRED: no rise [EXPIRY_MIN] minutes after the meal time. Nothing is suggested any more.
 *
 * Two more rules (design R2 and R1):
 *  - ENTERED mode (R2): if the user also entered carbs for this meal, the Boost engine already doses
 *    for them (COB). Then the preset gives only its shape: no mini pre-bolus, no burst, no headroom.
 *  - Meal IOB headroom (R1): after the confirm, the burst may use IOB room above the normal limit.
 *    Extra room = the insulin the preset still owes, at most [MAX_HEADROOM_U]. It ends with the preset
 *    (no plan left = no room) and is zero in ENTERED mode. It is only a number in the log for now.
 *
 * It has a little memory (the confirm time of the current note). It is NOT saved: an app restart
 * during a meal forgets the confirm, so the burst is not suggested again and the expiry may show.
 * That is the safe direction for a shadow.
 *
 * ALL NUMBERS ARE STARTING VALUES, NOT TUNED. The values are not therapy advice.
 * Pure: no Android, no I/O. Not thread safe (loop cycle only).
 */
class SimplePresetFlow {

    enum class Stage { NONE, ARMED, CONFIRMED, EXPIRED }

    /**
     * @property totalU insulin the whole preset needs (carbs / carb ratio), or null if unknown.
     * @property deliveredU insulin given since the note (boluses and SMB).
     * @property isfMgdl insulin sensitivity, mg/dL per U.
     * @property iobU insulin on board now.
     * @property maxBurstU cap for the burst (the Boost bolus cap).
     * @property iobRoomU max IOB minus IOB now.
     * @property maxSmbU cap for the mini pre-bolus.
     * @property enteredCarbsG grams of carbs the user entered for this meal (around the note). 0 = none.
     * @property presetRemainingU what the preset still owes now (from [SimpleMealPlan.Plan]), or null if no plan.
     */
    data class Inputs(
        val announcement: SimpleMealPlan.Announcement?,
        val nowMs: Long,
        val bg: Double,
        val delta: Double,
        val shortAvgDelta: Double,
        val longAvgDelta: Double,
        val v5State: MealHypothesis?,
        val totalU: Double?,
        val deliveredU: Double,
        val isfMgdl: Double,
        val iobU: Double,
        val maxBurstU: Double,
        val iobRoomU: Double,
        val maxSmbU: Double,
        val enteredCarbsG: Double = 0.0,
        val presetRemainingU: Double? = null,
    )

    /**
     * @property offsetMin the meal time offset of the note.
     * @property miniU mini pre-bolus that would be suggested now (0 if none).
     * @property burstU burst that would be suggested now (0 if none).
     * @property confirmNow true if the fast-confirm rule fired in THIS cycle.
     * @property expiresInMin minutes until an armed preset expires, or null.
     * @property entered true if carbs were entered, so the preset gives only its shape (R2).
     * @property headroomU extra IOB room above the normal limit that the meal would get (R1), U.
     */
    data class Result(
        val stage: Stage,
        val offsetMin: Int,
        val miniU: Double,
        val burstU: Double,
        val confirmNow: Boolean,
        val expiresInMin: Double?,
        val entered: Boolean = false,
        val headroomU: Double = 0.0,
    ) {

        /**
         * Tag: `simpleFlow=<stage>,<offset>,<miniU>,<confirmNow 0/1>,<burstU>,<expiresIn>,<mode>,<headroomU>; `.
         * Mode is PRESET or ENTERED. Dot decimals.
         */
        fun tag(): String =
            "simpleFlow=${stage.name},$offsetMin,${n(miniU)},${if (confirmNow) 1 else 0},${n(burstU)}," +
                "${expiresInMin?.let { String.format(java.util.Locale.US, "%.0f", it) } ?: "NA"}," +
                "${if (entered) "ENTERED" else "PRESET"},${n(headroomU)}; "

        private fun n(v: Double) = String.format(java.util.Locale.US, "%.3f", v)

        companion object {

            val NONE = Result(Stage.NONE, 0, 0.0, 0.0, false, null)
        }
    }

    private var confirmedNoteMs: Long? = null
    private var confirmedAtMs: Long = 0L

    fun evaluate(i: Inputs): Result {
        val ann = i.announcement
        if (ann == null) {
            confirmedNoteMs = null
            return Result.NONE
        }
        if (confirmedNoteMs != null && confirmedNoteMs != ann.timestampMs) confirmedNoteMs = null   // a newer note

        val entered = i.enteredCarbsG > 0.0
        val minutesSinceEat = (i.nowMs - ann.eatMs) / 60_000.0
        var confirmNow = false
        if (confirmedNoteMs == null) {
            val rise = fastRise(i) && minutesSinceEat >= -PRE_EAT_RISE_MIN
            val boostMeal = minutesSinceEat >= 0.0 &&
                (i.v5State == MealHypothesis.CONFIRMED || i.v5State == MealHypothesis.COMMITTED)
            if (rise || boostMeal) {
                confirmedNoteMs = ann.timestampMs
                confirmedAtMs = i.nowMs
                confirmNow = rise
            }
        }

        if (confirmedNoteMs == ann.timestampMs) {
            val sinceConfirm = (i.nowMs - confirmedAtMs) / 60_000.0
            val headroom = if (entered) 0.0
            else minOf(MAX_HEADROOM_U, (i.presetRemainingU ?: 0.0).coerceAtLeast(0.0))
            val burst = if (!entered && sinceConfirm <= BURST_WINDOW_MIN && i.totalU != null && i.totalU > 0.0) {
                val raw = BURST_SHARE * i.totalU - i.deliveredU.coerceAtLeast(0.0)
                minOf(raw, i.maxBurstU, i.iobRoomU + headroom).coerceAtLeast(0.0)
            } else 0.0
            return Result(Stage.CONFIRMED, ann.offsetMin, 0.0, burst, confirmNow, null, entered, headroom)
        }
        if (minutesSinceEat > EXPIRY_MIN) return Result(Stage.EXPIRED, ann.offsetMin, 0.0, 0.0, false, null, entered)

        val flatOrRising = i.delta >= 0.0 && i.shortAvgDelta >= -1.0
        val mini = if (!entered && flatOrRising && i.bg > 0.0 && i.isfMgdl > 0.0 && i.isfMgdl.isFinite()) {
            minOf((i.bg - FLOOR_MGDL) / i.isfMgdl - i.iobU, i.maxSmbU).coerceAtLeast(0.0)
        } else 0.0
        return Result(Stage.ARMED, ann.offsetMin, mini, 0.0, false, EXPIRY_MIN - minutesSinceEat, entered)
    }

    /** Two clear rises in a row (delta and short average both up), or a rise that speeds up. */
    private fun fastRise(i: Inputs): Boolean {
        val twoRises = i.delta >= RISE_DELTA && i.shortAvgDelta >= RISE_DELTA
        val speedingUp = i.delta > 0.0 && i.shortAvgDelta > 0.0 && (i.shortAvgDelta - i.longAvgDelta) > ACCEL_MIN
        return twoRises || speedingUp
    }

    companion object {

        /** The mini pre-bolus keeps glucose above this, mg/dL. Starting value. */
        const val FLOOR_MGDL = 90.0

        /** A rise of this size per 5 minutes counts as a clear rise. Starting value. */
        const val RISE_DELTA = 3.0

        /** A rise that speeds up by more than this (short minus long average) counts too. Starting value. */
        const val ACCEL_MIN = 2.0

        /** A rise this many minutes before the meal time still counts (the user may eat early). */
        const val PRE_EAT_RISE_MIN = 10.0

        /** The most extra IOB room a meal can get above the normal limit, U (R1). Starting value. */
        const val MAX_HEADROOM_U = 3.0

        /** The burst is this share of the preset insulin. Starting value. */
        const val BURST_SHARE = 0.4

        /** The burst is only suggested in this time after the confirm, minutes. Starting value. */
        const val BURST_WINDOW_MIN = 45.0

        /** An armed preset without a rise ends this long after the meal time, minutes. Starting value. */
        const val EXPIRY_MIN = 75.0
    }
}
