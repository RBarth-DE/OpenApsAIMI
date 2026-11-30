package app.aaps.plugins.aps.openAPSSimple

import app.aaps.plugins.aps.openAPSBoostV5.MealHypothesis
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import java.util.Locale

/**
 * SimpleShadow rules:
 *  1. The tag has a fixed shape, so the Analyzer can parse it.
 *  2. No usable CGM value gives no tag.
 *  3. would-dose = baseline x UAM multiplier / sensitivity multiplier, each applied once.
 *  4. An odd input (NaN dose) does not throw and does not log an error.
 *
 * The "read only" rule is by construction: `runCycle` takes plain values and has no `RT` parameter.
 * The "failure is swallowed" rule is the try/catch in `runCycle`. It has no test, because no plain
 * input makes it throw.
 */
class SimpleShadowTest {

    private val now = 1_000_000_000_000L
    private val errors = mutableListOf<String>()
    private var stored = ""
    private var saves = 0
    private var loadThrows = false
    private var saveThrows = false
    private val shadow = newShadow()

    private fun newShadow() = SimpleShadow(
        loadState = { if (loadThrows) throw RuntimeException("prefs read failed") else stored },
        saveState = {
            if (saveThrows) throw RuntimeException("prefs write failed")
            stored = it
            saves++
        },
        logError = { msg, _ -> errors.add(msg) },
    )

    private fun cycle(
        bg: Double = 180.0,
        delta: Double = 0.0,
        shortAvgDelta: Double = 0.0,
        v5State: MealHypothesis? = MealHypothesis.IDLE,
        baseline: Double? = 0.5,
        predicted30: Double? = null,
        uam: SimpleUamBoost.Inputs? = null,
        meal: SimpleMealPlan.Plan? = null,
        nowMs: Long = now,
    ) = shadow.runCycle(nowMs, bg, delta, shortAvgDelta, v5State, baseline, predicted30, uam, meal)

    private fun uamLift() = SimpleUamBoost.Inputs(
        bg = 180.0, targetMgdl = 100.0, bgAcceleration = 2.0, fitCorrelation = 1.0,
        plateauMinutes = 0.0, plateauAverage = 0.0,
    )

    @Test
    fun `neutral cycle keeps the baseline`() {
        val tag = cycle(v5State = MealHypothesis.CONFIRMED, baseline = 0.45)

        // version, state, baseline, uam, sens, would, accelF, duraF, samples, preset, minutes, due, presetU
        assertThat(tag).isEqualTo("simple=p2,CONFIRMED,0.450,1.000,1.000,0.450,1.000,1.000,0,NONE,NA,NA,NA; ")
    }

    @Test
    fun `UAM lift raises the would-dose once`() {
        val tag = cycle(baseline = 0.5, uam = uamLift())

        // multiplier 1.2: 0.5 x 1.2 = 0.6
        assertThat(tag).isEqualTo("simple=p2,IDLE,0.500,1.200,1.000,0.600,1.200,1.000,0,NONE,NA,NA,NA; ")
    }

    @Test
    fun `missing V5 state and missing dose are written as NONE and NA`() {
        val tag = cycle(bg = 120.0, v5State = null, baseline = null)

        assertThat(tag).isEqualTo("simple=p2,NONE,NA,1.000,1.000,NA,1.000,1.000,0,NONE,NA,NA,NA; ")
    }

    @Test
    fun `numbers use a dot as decimal separator`() {
        // The tag is parsed by a script. A comma from the phone language would break it.
        val default = Locale.getDefault()
        Locale.setDefault(Locale.GERMANY)
        try {
            val tag = cycle(baseline = 1.5)
            assertThat(tag).isEqualTo("simple=p2,IDLE,1.500,1.000,1.000,1.500,1.000,1.000,0,NONE,NA,NA,NA; ")
        } finally {
            Locale.setDefault(default)
        }
    }

    @Test
    fun `no usable glucose gives no tag`() {
        assertThat(cycle(bg = 0.0)).isNull()
        assertThat(cycle(bg = -5.0)).isNull()
    }

    @Test
    fun `a NaN dose does not throw and is not logged as an error`() {
        val tag = cycle(baseline = Double.NaN)

        assertThat(tag).isNotNull()
        assertThat(tag).contains(",NA,")   // would-dose is NA
        assertThat(errors).isEmpty()
    }

    @Test
    fun `the learner moves the sensitivity and the would-dose follows`() {
        // Quiet cycles for 3 hours: real glucose is far above the prediction, so sensitivity goes down
        // and the same baseline gives a bigger would-dose.
        var last: String? = null
        for (i in 0 until 36) {
            last = cycle(bg = 160.0, predicted30 = 100.0, baseline = 0.5, nowMs = now + i * 5L * 60_000L)
        }

        val parts = last!!.removePrefix("simple=").removeSuffix("; ").split(",")
        val sens = parts[4].toDouble()
        val would = parts[5].toDouble()
        assertThat(sens).isLessThan(1.0)
        assertThat(would).isGreaterThan(0.5)
        assertThat(parts[8].toInt()).isGreaterThan(0)
    }

    @Test
    fun `a meal state does not teach the learner`() {
        var last: String? = null
        for (i in 0 until 36) {
            last = cycle(
                bg = 160.0, predicted30 = 100.0, v5State = MealHypothesis.CONFIRMED,
                nowMs = now + i * 5L * 60_000L,
            )
        }

        assertThat(last).contains(",1.000,")
        assertThat(last).contains(",0,NONE,NA,NA,NA; ")   // samples = 0
    }

    @Test
    fun `a fast rise does not teach the learner`() {
        var last: String? = null
        for (i in 0 until 36) {
            last = cycle(
                bg = 160.0, predicted30 = 100.0, delta = 8.0, shortAvgDelta = 7.0,
                nowMs = now + i * 5L * 60_000L,
            )
        }

        assertThat(last).contains(",0,NONE,NA,NA,NA; ")   // samples = 0
    }

    @Test
    fun `an active meal preset is shown and not added to the would-dose`() {
        val announcement = SimpleMealPlan.Announcement(SimpleMealPlan.Preset.MEDIUM, now - 30 * 60_000L)
        val plan = SimpleMealPlan.plan(announcement, now, deliveredU = 1.0, carbRatio = 10.0)

        val tag = cycle(baseline = 0.5, meal = plan)

        // 30 min into a 60 min ramp: due 0.7 x 4.5 U = 3.15 U, minus 1.0 U given = 2.15 U
        assertThat(tag).isEqualTo("simple=p2,IDLE,0.500,1.000,1.000,0.500,1.000,1.000,0,MEDIUM,30,0.700,2.150; ")
    }

    @Test
    fun `final tag shows the dose after the gates and uses a dot`() {
        val default = Locale.getDefault()
        Locale.setDefault(Locale.GERMANY)
        try {
            assertThat(SimpleShadow.finalTag(0.5)).isEqualTo("simpleFinal=0.500; ")
        } finally {
            Locale.setDefault(default)
        }
    }

    @Test
    fun `final tag is NA without a dose`() {
        assertThat(SimpleShadow.finalTag(null)).isEqualTo("simpleFinal=NA; ")
        assertThat(SimpleShadow.finalTag(Double.NaN)).isEqualTo("simpleFinal=NA; ")
    }

    @Test
    fun `the learner state is saved and a new shadow continues from it`() {
        // 3 hours of quiet cycles with real glucose far above the prediction: the learner moves.
        for (i in 0 until 36) {
            cycle(bg = 160.0, predicted30 = 100.0, nowMs = now + i * 5L * 60_000L)
        }
        assertThat(stored).isNotEmpty()
        val before = cycle(bg = 160.0, predicted30 = 100.0, nowMs = now + 36 * 5L * 60_000L)!!

        // The app restarts: a new shadow object reads the saved text.
        val restarted = newShadow()
        val after = restarted.runCycle(
            now + 37 * 5L * 60_000L, 160.0, 0.0, 0.0, MealHypothesis.IDLE, 0.5, 100.0, null, null
        )!!

        val sensBefore = before.removePrefix("simple=").split(",")[4].toDouble()
        val sensAfter = after.removePrefix("simple=").split(",")[4].toDouble()
        assertThat(sensBefore).isLessThan(1.0)
        assertThat(sensAfter).isLessThan(1.0)                       // not back at 1.0
        assertThat(sensAfter).isWithin(0.01).of(sensBefore)
    }

    @Test
    fun `a damaged saved text gives a fresh learner and no error`() {
        stored = "{not json"

        val tag = newShadow().runCycle(now, 160.0, 0.0, 0.0, MealHypothesis.IDLE, 0.5, 100.0, null, null)

        assertThat(tag).contains(",1.000,")
        assertThat(errors).isEmpty()
    }

    @Test
    fun `a failing load or save never breaks the cycle`() {
        loadThrows = true
        saveThrows = true

        val tag = newShadow().runCycle(now, 160.0, 0.0, 0.0, MealHypothesis.IDLE, 0.5, 100.0, null, null)

        assertThat(tag).isNotNull()
        assertThat(errors).hasSize(1)      // the save failure is logged, once
    }

    @Test
    fun `nothing is written when nothing changed`() {
        // Without a prediction the waiting list and the multiplier stay the same.
        cycle(bg = 160.0, predicted30 = null)
        val first = saves
        cycle(bg = 160.0, predicted30 = null)
        cycle(bg = 160.0, predicted30 = null)

        assertThat(saves).isEqualTo(first)
    }

    // ---- would-dose after the gates (R5) ----

    private fun gate(would: Double, maxSmb: Double = 1.0, room: Double = 5.0, blocked: String? = null, step: Double = 0.05) =
        SimpleShadow.gate(would, maxSmb, room, blocked, step)

    @Test
    fun `a small would-dose passes the gates unchanged`() {
        val r = gate(0.30)
        assertThat(r.doseU).isWithin(1e-9).of(0.30)
        assertThat(r.limit).isEqualTo("NONE")
    }

    @Test
    fun `the max SMB cap and the IOB room cut the would-dose`() {
        assertThat(gate(1.5, maxSmb = 1.0)).isEqualTo(SimpleShadow.Companion.Gated(1.0, "MAXSMB"))
        assertThat(gate(1.5, maxSmb = 2.0, room = 0.4)).isEqualTo(SimpleShadow.Companion.Gated(0.4, "IOB"))
    }

    @Test
    fun `no IOB room or a block gives zero`() {
        assertThat(gate(0.5, room = -1.0).doseU).isEqualTo(0.0)
        assertThat(gate(0.5, blocked = "CUMCAP")).isEqualTo(SimpleShadow.Companion.Gated(0.0, "BLOCKED:CUMCAP"))
    }

    @Test
    fun `the gated dose is rounded down to the pump step and never negative`() {
        assertThat(gate(0.38, step = 0.1).doseU).isWithin(1e-9).of(0.3)
        assertThat(gate(Double.NaN).doseU).isEqualTo(0.0)
        assertThat(gate(-1.0).doseU).isEqualTo(0.0)
    }

    @Test
    fun `gated tag follows the would-dose of the same cycle`() {
        cycle(baseline = 0.5, uam = uamLift())          // would = 0.6

        assertThat(shadow.gatedTag(1.0, 5.0, null, 0.05)).isEqualTo("simpleGated=0.600,NONE; ")
        assertThat(shadow.gatedTag(0.4, 5.0, null, 0.05)).isEqualTo("simpleGated=0.400,MAXSMB; ")
    }

    @Test
    fun `isf tag has a fixed shape and writes NA for bad numbers`() {
        assertThat(shadow.isfTag(13.574, 0.0685, 7.174, 60.0, 0.49)).isEqualTo("simpleIsf=13.57,0.06850,7.174,60.0,0.490; ")
        assertThat(shadow.isfTag(null, Double.NaN, 1.0, 60.0)).isEqualTo("simpleIsf=NA,NA,1.000,60.0,NA; ")
    }

    @Test
    fun `context tag lowers the gated dose and shows the factor`() {
        cycle(baseline = 0.5, uam = uamLift())          // would = 0.6
        val notes = listOf<Pair<Long, String?>>(now - 10 * 60_000L to "simple sport medium 60")

        val tag = shadow.contextTag(notes, now, 200.0, 0.0, 1.0)

        assertThat(tag).isEqualTo("simpleCtx=SPORT,MEDIUM,50,0.850,0,0; ")
        assertThat(shadow.gatedTag(1.0, 5.0, null, 0.05)).isEqualTo("simpleGated=0.500,NONE; ")   // 0.6 * 0.85 = 0.51
    }

    @Test
    fun `sport hold halves the gated dose under the floor and the next cycle forgets it`() {
        cycle(baseline = 0.5, uam = uamLift())          // would = 0.6
        val notes = listOf<Pair<Long, String?>>(now - 10 * 60_000L to "simple sport medium 60")

        val tag = shadow.contextTag(notes, now, 140.0, 0.0, 1.0)

        assertThat(tag).isEqualTo("simpleCtx=SPORT,MEDIUM,50,0.850,0,1; ")
        assertThat(shadow.gatedTag(1.0, 5.0, null, 0.05)).isEqualTo("simpleGated=0.250,NONE; ")   // 0.6 * 0.85 * 0.5 = 0.255
        cycle(baseline = 0.5, uam = uamLift())
        shadow.contextTag(emptyList(), now, 140.0, 0.0, 1.0)
        assertThat(shadow.gatedTag(1.0, 5.0, null, 0.05)).isEqualTo("simpleGated=0.600,NONE; ")
    }

    @Test
    fun `sport rule goes from lead-in to exert to tail and the tail lasts until the context ends`() {
        val min = 60_000L
        val notes = listOf<Pair<Long, String?>>(now - 10 * min to "simple sport medium 180")

        shadow.sportPhase(notes, now, exertion = false)
        assertThat(shadow.sportTag(0.6, 4.0, 1.3)).isEqualTo("simpleSport=LEAD_IN,0.60,4.00,1.95; ")

        shadow.sportPhase(notes, now + 5 * min, exertion = true)
        assertThat(shadow.sportTag(0.6, 4.0, 1.3)).isEqualTo("simpleSport=EXERT,0.60,4.00,1.95; ")

        shadow.sportPhase(notes, now + 25 * min, exertion = false)
        assertThat(shadow.sportTag(0.0, null, 1.3)).isEqualTo("simpleSport=TAIL,0.00,NA,1.95; ")

        shadow.sportPhase(notes, now + 40 * min, exertion = false)
        assertThat(shadow.sportTag(0.6, 4.0, 1.3)).isEqualTo("simpleSport=TAIL,0.60,4.00,1.95; ")

        shadow.sportPhase(notes, now + 175 * min, exertion = false)       // the context (180 min from now - 10) is over
        assertThat(shadow.sportTag(0.6, 4.0, 1.3)).isEqualTo("simpleSport=NONE; ")
    }

    @Test
    fun `sport rule without a context ends 30 minutes after the exertion`() {
        val min = 60_000L

        shadow.sportPhase(emptyList(), now, exertion = true)
        assertThat(shadow.sportTag(0.6, 4.0, 1.3)).isEqualTo("simpleSport=EXERT,0.60,4.00,1.95; ")
        shadow.sportPhase(emptyList(), now + 20 * min, exertion = false)
        assertThat(shadow.sportTag(0.6, 4.0, 1.3)).isEqualTo("simpleSport=TAIL,0.60,4.00,1.95; ")
        shadow.sportPhase(emptyList(), now + 40 * min, exertion = false)
        assertThat(shadow.sportTag(0.6, 4.0, 1.3)).isEqualTo("simpleSport=NONE; ")
    }

    @Test
    fun `sport rule ignores a context that is not sport`() {
        shadow.sportPhase(listOf<Pair<Long, String?>>(now - 10 * 60_000L to "simple alcohol high"), now, exertion = false)
        assertThat(shadow.sportTag(0.6, 4.0, 1.3)).isEqualTo("simpleSport=NONE; ")
    }

    @Test
    fun `context tag is NONE without a note and the next cycle forgets the factor`() {
        cycle(baseline = 0.5, uam = uamLift())
        shadow.contextTag(listOf(now to "simple alcohol high"), now, 150.0, 0.0, 1.0)

        cycle(baseline = 0.5, uam = uamLift())           // a new cycle, the context tag is not called

        assertThat(shadow.gatedTag(1.0, 5.0, null, 0.05)).isEqualTo("simpleGated=0.600,NONE; ")
        assertThat(shadow.contextTag(emptyList(), now, 150.0, 0.0, 1.0)).isEqualTo("simpleCtx=NONE; ")
    }

    @Test
    fun `gated tag is NA without a would-dose and does not use an old one`() {
        cycle(baseline = 0.5)
        cycle(bg = 0.0)                                   // no tag this cycle, so no would-dose

        assertThat(shadow.gatedTag(1.0, 5.0, null, 0.05)).isEqualTo("simpleGated=NA,NA; ")
    }

    @Test
    fun `gated tag adds the meal headroom after a confirmed flow`() {
        val ann = SimpleMealPlan.Announcement(SimpleMealPlan.Preset.BIG, now - 10 * 60_000L)
        cycle(baseline = 1.4, uam = uamLift())          // would = 1.68. The cycle comes first, like in the engine.
        shadow.flowTag(
            SimplePresetFlow.Inputs(
                ann, now, 150.0, 5.0, 4.0, 1.0, MealHypothesis.IDLE, 12.9, 0.0, 15.0, 7.5, 2.5, 0.5, 1.0,
                presetRemainingU = 3.0,
            )
        )

        // IOB room 0.1 + headroom 3.0, max SMB 2.0: not cut by either; rounded down to 0.05
        assertThat(shadow.gatedTag(2.0, 0.1, null, 0.05)).isEqualTo("simpleGated=1.650,NONE; ")
    }

    // ---- ACTIVE layer (plugin "Simple") ----

    private fun active(engine: Double, blocked: String? = null, lowGuard: Boolean = false) =
        shadow.activeDecision(engine, 1.0, 5.0, 99.0, 0.05, blocked, lowGuard)

    @Test
    fun `active decision scales the engine dose with uam, sensitivity and context`() {
        cycle(baseline = 0.4, uam = uamLift())            // scale = uam multiplier / learned sensitivity
        shadow.contextTag(listOf(now to "simple sport medium 60"), now, 140.0, 0.0, 1.0)   // factor 0.85

        val (result, tag) = active(0.4)!!

        assertThat(result.doseU).isLessThan(0.4 * 1.5 + 1e-9)
        assertThat(result.doseU).isAtLeast(0.2 - 1e-9)
        assertThat(tag).startsWith("simpleAct=0.400,")
    }

    @Test
    fun `active decision is null without any value of this cycle`() {
        cycle(bg = 0.0)                                   // no tag, so no scale and no flow

        assertThat(active(0.4)).isNull()
    }

    @Test
    fun `active decision does not use the flow of an earlier cycle`() {
        val ann = SimpleMealPlan.Announcement(SimpleMealPlan.Preset.BIG, now - 10 * 60_000L)
        cycle(baseline = 0.0)
        shadow.flowTag(
            SimplePresetFlow.Inputs(
                ann, now, 150.0, 5.0, 4.0, 1.0, MealHypothesis.IDLE, 12.9, 0.0, 15.0, 7.5, 2.5, 0.5, 1.0,
                presetRemainingU = 3.0,
            )
        )
        // The next cycle runs the shadow but the flow tag is not called (for example a failure before it).
        cycle(baseline = 0.0)

        val (result, _) = active(0.0)!!

        assertThat(result.extraU).isEqualTo(0.0)
        assertThat(result.doseU).isEqualTo(0.0)
    }

    @Test
    fun `active decision keeps the engine dose when the engine blocks SMB`() {
        cycle(baseline = 0.4, uam = uamLift())

        val (result, tag) = active(0.4, blocked = "SMBOFF")!!

        assertThat(result.doseU).isWithin(1e-9).of(0.4)
        assertThat(tag).endsWith("BLOCKED:SMBOFF; ")
    }
}
