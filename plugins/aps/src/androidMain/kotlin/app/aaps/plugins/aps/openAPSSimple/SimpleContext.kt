package app.aaps.plugins.aps.openAPSSimple

import java.util.Locale

/**
 * SimpleContext - things the CGM cannot see: sport, illness, stress, alcohol. The factors are SHADOW ONLY.
 * The one active rule is [alcoholLimitOn], which the Boost engine uses as a limit.
 * (Design section 6b. "Slow carb meal" is not a context, it is the pizza preset - R7.)
 *
 * The user writes a Care Portal note: `simple <context> [low|medium|high] [minutes]`
 * Examples: `simple sport`, `simple sport high 90`, `simple work`, `simple alcohol 480`, `simple ill`.
 * Default level is medium. Default duration depends on the context. The newest active note wins.
 *
 * The result is ONE multiplier on the dose, applied before the safety gates (see `SimpleShadow.gatedTag`).
 * The numbers are the AIMI values (`ContextInfluenceEngine`), simplified. They are STARTING VALUES.
 * Limits: the factor is never below 0.50 and never above 1.10.
 *
 * Hold (design section 30): sport (floor 180) and work (floor 150) also cut the would-dose to half while the
 * glucose is under the floor AND the body is really working (heart rate). This is what the user's high temp
 * target did by hand. Shadow only.
 *
 * Safety rule (design 6b, point 6): a context must not hide a real high. A factor below 1.0 is
 * dropped to 1.0 when the glucose is above [HIGH_BG_MGDL] and still rising. When the note is old
 * (duration over), there is no context at all.
 *
 * It is a pure object. The AIMI context code was not reused, because it needs AIMI's DI and logger.
 */
object SimpleContext {

    /**
     * @param holdBelowMgdl glucose floor (mg/dL) of the "hold" rule, or null for no hold. While the glucose is
     * below it, the would-dose is cut to [HOLD_SCALE]. It replaces the high temp target the user set by hand
     * for sport (180) and for hard physical work (150). SHADOW ONLY for now: the active layer does not use it.
     */
    enum class Kind(val id: String, val defaultMinutes: Int, val holdBelowMgdl: Double? = null) {
        SPORT("sport", 120, 180.0),
        WORK("work", 240, 150.0),
        ILLNESS("ill", 720),
        STRESS("stress", 240),
        ALCOHOL("alcohol", 480),
    }

    enum class Level(val id: String) { LOW("low"), MEDIUM("medium"), HIGH("high") }

    data class Active(val kind: Kind, val level: Level, val startMs: Long, val durationMin: Int) {
        fun minutesLeft(nowMs: Long): Double = durationMin - (nowMs - startMs) / 60_000.0
    }

    data class Result(
        val kind: Kind, val level: Level, val minutesLeft: Double, val factor: Double, val reverted: Boolean,
        val holding: Boolean = false,
    ) {
        fun tag(): String = String.format(
            Locale.US, "simpleCtx=%s,%s,%.0f,%.3f,%d,%d; ",
            kind.name, level.name, minutesLeft, factor, if (reverted) 1 else 0, if (holding) 1 else 0
        )
    }

    const val NONE_TAG = "simpleCtx=NONE; "
    const val MIN_FACTOR = 0.50
    const val MAX_FACTOR = 1.10
    const val MAX_DURATION_MIN = 1440
    const val HIGH_BG_MGDL = 180.0
    const val RISING_DELTA = 3.0

    /** Heart rate reserve (percent) from which the body counts as really working. Zone 4 of the HR calculator. */
    const val EXERTION_MIN_HRR_PERCENT = 60.0

    /** Minutes of heart rate that are averaged for the exertion check. */
    const val EXERTION_WINDOW_MIN = 10

    /**
     * True when the average heart rate is at least [EXERTION_MIN_HRR_PERCENT] of the reserve between rest and max.
     * No heart rate (null) or a bad range gives false: then the hold does not act.
     */
    fun isExertion(avgHrBpm: Double?, hrMaxBpm: Int, hrRestingBpm: Int): Boolean {
        if (avgHrBpm == null || hrMaxBpm <= hrRestingBpm) return false
        val percent = (avgHrBpm - hrRestingBpm) / (hrMaxBpm - hrRestingBpm) * 100.0
        return percent >= EXERTION_MIN_HRR_PERCENT
    }

    /** While a hold is on (glucose under the floor of the kind), the would-dose is cut to this share. */
    const val HOLD_SCALE = 0.5

    private val NOTE_PATTERN = Regex(
        """(?i)\bsimple\s*[:\-_]?\s*(sport|work|ill(?:ness)?|stress|alcohol)\b(?:\s+(low|medium|high)\b)?(?:\s+(\d{1,4})\b)?"""
    )

    /** The context named in a note, or null. A duration of 0 or over [MAX_DURATION_MIN] gives the default. */
    fun parse(text: String?, timeMs: Long): Active? {
        if (text.isNullOrBlank()) return null
        val m = NOTE_PATTERN.find(text) ?: return null
        val word = m.groupValues[1].lowercase().let { w -> if (w.startsWith("ill")) "ill" else w }
        val kind = Kind.entries.firstOrNull { it.id == word } ?: return null
        val level = Level.entries.firstOrNull { it.id == m.groupValues[2].lowercase() } ?: Level.MEDIUM
        val minutes = m.groupValues[3].toIntOrNull()?.takeIf { it in 1..MAX_DURATION_MIN } ?: kind.defaultMinutes
        return Active(kind, level, timeMs, minutes)
    }

    /** The newest note whose time is not in the future and whose duration is not over. */
    fun pickActive(notes: List<Pair<Long, String?>>, nowMs: Long): Active? =
        notes.asSequence()
            .filter { (time, _) -> time <= nowMs }
            .mapNotNull { (time, text) -> parse(text, time) }
            .filter { it.minutesLeft(nowMs) > 0.0 }
            .filter { !SimpleAnnounce.isCancelled(notes, SimpleAnnounce.Scope.CONTEXT, it.startMs, nowMs) }
            .maxByOrNull { it.startMs }

    /** The shortest time the alcohol limit stays on after a press, in minutes. */
    const val ALCOHOL_LIMIT_MIN_MINUTES = 240

    /**
     * True while the alcohol limit of the engine is on: an alcohol note counts for its own duration, but at least
     * [ALCOHOL_LIMIT_MIN_MINUTES]. Every note counts, so a later short one cannot end an earlier long one.
     * A "context off" note after the alcohol note ends it (see [SimpleAnnounce.isCancelled]).
     *
     * Why the minimum: on 2026-12-19 the second note ran out two hours before a low of 48.
     */
    fun alcoholLimitOn(notes: List<Pair<Long, String?>>, nowMs: Long): Boolean =
        notes.any { (time, text) ->
            val active = parse(text, time)
            active != null && active.kind == Kind.ALCOHOL && time <= nowMs &&
                nowMs - time < maxOf(active.durationMin, ALCOHOL_LIMIT_MIN_MINUTES) * 60_000L &&
                !SimpleAnnounce.isCancelled(notes, SimpleAnnounce.Scope.CONTEXT, time, nowMs)
        }

    /**
     * @param bg glucose, mg/dL.
     * @param delta glucose change per 5 minutes.
     * @param iobU insulin on board, U.
     * @param exertion true when the body is really working now (heart rate, see [isExertion]). The hold only
     * acts then. After the sport, or while the person sits, the dose is not cut.
     */
    fun evaluate(active: Active, nowMs: Long, bg: Double, delta: Double, iobU: Double, exertion: Boolean = true): Result {
        val raw = rawFactor(active, bg, iobU).coerceIn(MIN_FACTOR, MAX_FACTOR)
        val rising = bg > HIGH_BG_MGDL && delta >= RISING_DELTA
        val reverted = raw < 1.0 && rising
        val floor = active.kind.holdBelowMgdl
        val holding = floor != null && bg < floor && exertion
        return Result(active.kind, active.level, active.minutesLeft(nowMs), if (reverted) 1.0 else raw, reverted, holding)
    }

    private fun rawFactor(a: Active, bg: Double, iobU: Double): Double = when (a.kind) {
        Kind.SPORT -> {
            val base = when (a.level) { Level.LOW -> 0.92; Level.MEDIUM -> 0.85; Level.HIGH -> 0.75 }
            when {
                bg < 90.0 -> base * 0.85
                bg < 110.0 && iobU > 2.0 -> base * 0.90
                else -> base
            }
        }
        Kind.WORK -> when (a.level) {
            Level.LOW -> 0.97
            Level.MEDIUM -> 0.95
            Level.HIGH -> 0.90
        }
        Kind.ALCOHOL -> {
            val base = when (a.level) { Level.LOW -> 0.85; Level.MEDIUM -> 0.75; Level.HIGH -> 0.65 }
            when {
                iobU > 3.0 -> base * 0.90
                bg < 110.0 -> base * 0.85
                else -> base
            }
        }
        Kind.ILLNESS -> when {
            bg > 160.0 && a.level != Level.LOW -> 1.05
            bg > 130.0 -> 1.0
            else -> 0.95
        }
        Kind.STRESS -> when (a.level) {
            Level.HIGH -> if (bg > 150.0) 1.03 else 0.98
            Level.MEDIUM -> 0.98
            Level.LOW -> 0.99
        }
    }
}
