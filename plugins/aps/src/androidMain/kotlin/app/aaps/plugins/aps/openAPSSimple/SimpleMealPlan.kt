package app.aaps.plugins.aps.openAPSSimple

/**
 * SimpleMealPlan - the announced meal presets of the Simple APS. SHADOW ONLY for now.
 *
 * The user announces a meal with a Care Portal note: `simple small`, `simple medium`, `simple big`
 * or `simple pizza`. The note is an explicit id. It is NOT tied to any button name (the user's
 * `big / Med / Snack` buttons mean insulin sizes, so no logic may depend on a button name).
 *
 * A preset is an assumed meal: an amount of carbs and a speed. From it this class works out:
 *  - total = carbs / carb ratio, the insulin the whole meal needs,
 *  - due = the share of the total that should be given by now (a first part up front, the rest
 *    spread over a ramp; pizza is slow and long),
 *  - remaining = due x total - the insulin already given since the note, never below zero.
 * "Remaining" is what the preset would still give this cycle. It is a size, not an allowed dose:
 * it has NOT passed the Boost safety gates, and the shadow does not add it to the would-dose.
 *
 * ALL NUMBERS BELOW ARE STARTING VALUES, NOT TUNED. The design wants the user to set the carbs of
 * each preset later (a setting needs a new preference key, so it is left out of this shadow step).
 *
 * Pure: no Android, no state, no I/O.
 */
object SimpleMealPlan {

    /**
     * @property carbsG assumed carbs of the meal, grams. Starting value.
     * @property upfrontShare share of the total that is due at once, 0 to 1. Starting value.
     * @property rampMin minutes after the note until the full total is due. Starting value.
     * @property windowMin minutes after the note when the preset ends. Starting value.
     */
    enum class Preset(
        val id: String,
        val carbsG: Double,
        val upfrontShare: Double,
        val rampMin: Double,
        val windowMin: Double,
    ) {

        SMALL("small", carbsG = 20.0, upfrontShare = 0.5, rampMin = 30.0, windowMin = 120.0),
        MEDIUM("medium", carbsG = 45.0, upfrontShare = 0.4, rampMin = 60.0, windowMin = 180.0),
        BIG("big", carbsG = 80.0, upfrontShare = 0.4, rampMin = 90.0, windowMin = 240.0),

        /** Slow and long: a small first part, the rest over 3 hours. */
        PIZZA("pizza", carbsG = 70.0, upfrontShare = 0.3, rampMin = 180.0, windowMin = 360.0),
    }

    /**
     * A preset the user announced, and when.
     * @property offsetMin "I eat in this many minutes", from a note like `simple big 20`. 0 = now.
     */
    data class Announcement(val preset: Preset, val timestampMs: Long, val offsetMin: Int = 0) {

        /** The time the meal starts: the note plus the offset. */
        val eatMs: Long get() = timestampMs + offsetMin * 60_000L
    }

    /** The biggest offset that is read from a note, minutes. A bigger number is ignored (0 is used). */
    const val MAX_OFFSET_MIN = 120

    /**
     * @property minutesSince minutes since the note.
     * @property dueShare share of the total that is due by now, 0 to 1.
     * @property totalU insulin the whole meal needs (carbs / carb ratio), U.
     * @property remainingU what is still due now: due x total - already given, never below zero, U.
     */
    data class Plan(
        val preset: Preset,
        val minutesSince: Double,
        val dueShare: Double,
        val totalU: Double,
        val remainingU: Double,
    )

    private val NOTE_PATTERN = Regex("""(?i)\bsimple\s*[:\-_]?\s*(small|medium|big|pizza)\b(?:\s+(\d{1,3})\b)?""")

    /** The preset named in a note text, or null if the text has no `simple <id>` keyword. */
    fun parseNote(text: String?): Preset? {
        if (text.isNullOrBlank()) return null
        val id = NOTE_PATTERN.find(text)?.groupValues?.get(1)?.lowercase() ?: return null
        return Preset.entries.firstOrNull { it.id == id }
    }

    /** The preset and the offset (minutes, 0 if none or too big) named in a note text, or null. */
    fun parseAnnouncement(text: String?): Pair<Preset, Int>? {
        if (text.isNullOrBlank()) return null
        val m = NOTE_PATTERN.find(text) ?: return null
        val preset = Preset.entries.firstOrNull { it.id == m.groupValues[1].lowercase() } ?: return null
        val offset = m.groupValues[2].toIntOrNull()?.takeIf { it in 0..MAX_OFFSET_MIN } ?: 0
        return preset to offset
    }

    /**
     * The announcement that counts now: the newest note with a preset keyword that is still inside
     * its window. A note in the future (a clock or entry error) is ignored.
     *
     * @param notes pairs of (time in ms, note text), in any order.
     */
    fun pickActive(notes: List<Pair<Long, String?>>, nowMs: Long): Announcement? =
        notes.asSequence()
            .mapNotNull { (time, text) -> parseAnnouncement(text)?.let { (p, off) -> Announcement(p, time, off) } }
            .filter { it.timestampMs <= nowMs }
            .filter { (nowMs - it.eatMs) / 60_000.0 <= it.preset.windowMin }
            .filter { !SimpleAnnounce.isCancelled(notes, SimpleAnnounce.Scope.MEAL, it.timestampMs, nowMs) }
            .maxByOrNull { it.timestampMs }

    /**
     * @param deliveredU insulin given since the note (boluses and SMB), U.
     * @param carbRatio grams of carbs per unit of insulin. Zero, negative or not a number gives null.
     * @return the plan, or null if the preset is over, the meal has not started yet (see the offset),
     *   or the carb ratio is unusable.
     */
    fun plan(announcement: Announcement, nowMs: Long, deliveredU: Double, carbRatio: Double): Plan? {
        if (!carbRatio.isFinite() || carbRatio <= 0.0) return null
        if (!deliveredU.isFinite()) return null
        val minutes = (nowMs - announcement.eatMs) / 60_000.0   // from the start of the meal
        val preset = announcement.preset
        if (minutes < 0.0 || minutes > preset.windowMin) return null

        val rampShare = (minutes / preset.rampMin).coerceIn(0.0, 1.0)
        val due = preset.upfrontShare + (1.0 - preset.upfrontShare) * rampShare
        val total = preset.carbsG / carbRatio
        val remaining = (due * total - deliveredU.coerceAtLeast(0.0)).coerceAtLeast(0.0)
        return Plan(preset, minutes, due, total, remaining)
    }
}
