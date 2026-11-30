package app.aaps.plugins.aps.openAPSSimple

import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * SimpleActive - the ACTIVE dose of the "Simple" APS plugin (design step 6). Pure rules, no I/O.
 *
 * It runs once per cycle, at the end of the engine, on the dose that the shared Boost engine (with the Boost V6 override)
 * has already decided. It does two things:
 *  1. SCALE the engine SMB by the Simple factor (UAM boost x context / learned sensitivity). The result is held
 *     between [MIN_SCALE_OF_ENGINE] and [MAX_SCALE_OF_ENGINE] times the engine dose, so Simple can only move the dose
 *     by a bounded step. It never makes a dose from nothing: an engine dose of 0 stays 0.
 *  2. ADD the preset flow doses: the mini pre-bolus and the burst ([SimplePresetFlow]). These are the only doses that
 *     Simple can start by itself. The flow gives none when carbs were entered for the meal (ENTERED mode).
 *
 * Limits on the sum, all checked here:
 *  - Any block of the engine (SMB off, cumulative SMB cap, asleep, Boost inactive) or the low guard: the engine dose stays as it is
 *    and Simple adds nothing.
 *  - An increase above the engine dose is held to the max SMB size (`current basal x SMB minutes`), but never below the engine dose.
 *  - The total never goes above the IOB room (`max_iob - IOB`, NO meal headroom in this version) or the room left under the
 *    cumulative 60-minute SMB cap, but the engine dose itself is never cut by these two.
 *  - The result is rounded down to the pump step (not below the engine dose when the dose is raised).
 * A lower dose (factor under 1) is always allowed.
 *
 * Numbers are STARTING VALUES from the user's choice on 2026-11-07. Nothing here has run on a device yet.
 */
object SimpleActive {

    /** Simple may lower the engine dose to this share. */
    const val MIN_SCALE_OF_ENGINE = 0.5

    /** Simple may raise the engine dose to this share. */
    const val MAX_SCALE_OF_ENGINE = 1.5

    data class Inputs(
        /** The dose the engine decided this cycle (after the V6 override), U. */
        val engineDoseU: Double,
        /** UAM boost x context / learned sensitivity. Null = no value this cycle: no scaling. */
        val scale: Double?,
        val miniU: Double,
        val burstU: Double,
        val maxSmbU: Double,
        /** `max_iob - IOB`, U. Can be negative. */
        val iobRoomU: Double,
        /** `cumulative cap - SMB volume of the last 60 min`, U. Use a big number when the cap is off. */
        val cumulativeRoomU: Double,
        val stepU: Double,
        /** Why the engine blocks SMB this cycle (SMBOFF, CUMCAP, ASLEEP, BOOSTOFF), or null. */
        val blockedBy: String?,
        /** True inside the post-rescue window or after a recent low: Simple adds nothing and does not raise. */
        val lowGuard: Boolean,
    )

    data class Result(
        val doseU: Double,
        val scaledU: Double,
        val extraU: Double,
        val limit: String,
    ) {
        /** `simpleAct=<engine>,<scale>,<scaled>,<extra>,<sent>,<limit>; ` */
        fun tag(engineDoseU: Double, scale: Double?): String = String.format(
            Locale.US, "simpleAct=%.3f,%s,%.3f,%.3f,%.3f,%s; ",
            engineDoseU, scale?.let { String.format(Locale.US, "%.3f", it) } ?: "NA", scaledU, extraU, doseU, limit
        )
    }

    fun decide(i: Inputs): Result {
        val engine = if (i.engineDoseU.isFinite() && i.engineDoseU > 0.0) i.engineDoseU else 0.0
        i.blockedBy?.let { return Result(engine, engine, 0.0, "BLOCKED:$it") }

        var limit = "NONE"
        // 1. Scale the engine dose.
        var scaled = engine
        val scale = i.scale
        if (engine > 0.0 && scale != null && scale.isFinite() && scale > 0.0) {
            scaled = (engine * scale).coerceIn(engine * MIN_SCALE_OF_ENGINE, engine * MAX_SCALE_OF_ENGINE)
            if (scaled != engine * scale) limit = "SCALECLAMP"
            if (i.lowGuard && scaled > engine) {
                scaled = engine
                limit = "LOWGUARD"
            }
            if (scaled > engine) {
                val maxSmbCeiling = max(engine, i.maxSmbU)
                if (scaled > maxSmbCeiling) {
                    scaled = maxSmbCeiling
                    limit = "MAXSMB"
                }
            }
        }

        // 2. Add the preset flow doses.
        var extra = 0.0
        if (!i.lowGuard) {
            extra = max(0.0, i.miniU) + max(0.0, i.burstU)
            if (!extra.isFinite()) extra = 0.0
        } else if (i.miniU > 0.0 || i.burstU > 0.0) {
            limit = "LOWGUARD"
        }

        // 3. Room limits on the total. They never cut the engine dose itself.
        var total = scaled + extra
        val ceiling = max(engine, min(i.iobRoomU, i.cumulativeRoomU))
        if (total > ceiling) {
            total = ceiling
            limit = if (i.iobRoomU <= i.cumulativeRoomU) "IOB" else "CUM"
        }
        if (total < scaled && scaled <= engine) total = scaled   // a lower dose is never raised back by a room limit

        // Nothing changed: hand back the engine dose exactly (no rounding of a value the engine already made).
        if (abs(total - engine) < 1e-12) return Result(engine, scaled, 0.0, limit)

        // 4. Pump step.
        val step = if (i.stepU > 0.0) i.stepU else 0.05
        var sent = floor(total / step + 1e-9) * step
        if (total >= engine) sent = max(sent, if (engine > 0.0 && total > engine) engine else 0.0)
        if (sent < 0.0) sent = 0.0
        val extraSent = max(0.0, sent - scaled)
        return Result(Math.round(sent * 1000.0) / 1000.0, scaled, min(extra, extraSent), limit)
    }
}
