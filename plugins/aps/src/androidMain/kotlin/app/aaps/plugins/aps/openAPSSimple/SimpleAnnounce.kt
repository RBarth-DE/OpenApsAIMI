package app.aaps.plugins.aps.openAPSSimple

/**
 * SimpleAnnounce - the note text that the dashboard sheet writes, and the cancel note.
 * The text is the same as a user would type in the Care Portal, so the existing parsers read it
 * ([SimpleMealPlan.parseAnnouncement], [SimpleContext.parse]).
 *
 * Cancel: a note `simple off` cancels the meal and the context that started before it.
 * `simple off meal` and `simple off context` cancel only one. A note written after the cancel counts again.
 * A cancel note in the future is ignored (a clock or entry error).
 */
object SimpleAnnounce {

    enum class Scope { MEAL, CONTEXT }

    /** The "eat in" choices of the sheet, minutes. All are inside 0..[SimpleMealPlan.MAX_OFFSET_MIN]. */
    val OFFSETS_MIN = listOf(0, 5, 10, 15, 20, 30)

    /** The context duration choices of the sheet, minutes. All are inside 1..[SimpleContext.MAX_DURATION_MIN]. */
    val DURATIONS_MIN = listOf(60, 120, 180, 240)

    private val OFF_PATTERN = Regex("""(?i)\bsimple\s*[:\-_]?\s*off\b(?:\s+(meal|context))?""")

    fun mealNote(preset: SimpleMealPlan.Preset, offsetMin: Int): String =
        "simple ${preset.id} ${offsetMin.coerceIn(0, SimpleMealPlan.MAX_OFFSET_MIN)}"

    fun contextNote(kind: SimpleContext.Kind, level: SimpleContext.Level, minutes: Int): String =
        "simple ${kind.id} ${level.id} ${minutes.coerceIn(1, SimpleContext.MAX_DURATION_MIN)}"

    fun offNote(scope: Scope?): String = when (scope) {
        Scope.MEAL -> "simple off meal"
        Scope.CONTEXT -> "simple off context"
        null -> "simple off"
    }

    /** The scopes that a note cancels, or null if the text is not a cancel note. */
    fun parseOff(text: String?): Set<Scope>? {
        if (text.isNullOrBlank()) return null
        val m = OFF_PATTERN.find(text) ?: return null
        return when (m.groupValues[1].lowercase()) {
            "meal" -> setOf(Scope.MEAL)
            "context" -> setOf(Scope.CONTEXT)
            else -> Scope.entries.toSet()
        }
    }

    /** True if a cancel note for [scope] was written after [startMs] and is not in the future. */
    fun isCancelled(notes: List<Pair<Long, String?>>, scope: Scope, startMs: Long, nowMs: Long): Boolean =
        notes.any { (time, text) -> time > startMs && time <= nowMs && parseOff(text)?.contains(scope) == true }

    /** What is active now. For the "Active now" lines of the sheet. */
    data class Summary(val meal: SimpleMealPlan.Announcement?, val context: SimpleContext.Active?)

    fun summary(notes: List<Pair<Long, String?>>, nowMs: Long): Summary =
        Summary(SimpleMealPlan.pickActive(notes, nowMs), SimpleContext.pickActive(notes, nowMs))
}
