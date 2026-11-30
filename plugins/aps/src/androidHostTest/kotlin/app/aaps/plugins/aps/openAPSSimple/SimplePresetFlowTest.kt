package app.aaps.plugins.aps.openAPSSimple

import app.aaps.plugins.aps.openAPSBoostV5.MealHypothesis
import app.aaps.plugins.aps.openAPSSimple.SimplePresetFlow.Stage
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import java.util.Locale

class SimplePresetFlowTest {

    private val now = 1_000_000_000_000L
    private fun minAgo(m: Int) = now - m * 60_000L

    private fun big(minutesAgo: Int = 0, offset: Int = 0) =
        SimpleMealPlan.Announcement(SimpleMealPlan.Preset.BIG, minAgo(minutesAgo), offset)

    private fun inputs(
        ann: SimpleMealPlan.Announcement? = big(),
        nowMs: Long = now,
        bg: Double = 104.0, delta: Double = 0.0, shortAvg: Double = 0.0, longAvg: Double = 0.0,
        v5: MealHypothesis? = MealHypothesis.IDLE,
        totalU: Double? = 12.9, delivered: Double = 0.0,
        isf: Double = 15.0, iob: Double = 0.0,
        maxBurst: Double = 2.5, iobRoom: Double = 8.0, maxSmb: Double = 1.0,
        carbsG: Double = 0.0, remaining: Double? = 5.0,
    ) = SimplePresetFlow.Inputs(
        ann, nowMs, bg, delta, shortAvg, longAvg, v5, totalU, delivered, isf, iob, maxBurst, iobRoom, maxSmb, carbsG, remaining,
    )

    @Test
    fun `no note gives no stage`() {
        assertThat(SimplePresetFlow().evaluate(inputs(ann = null))).isEqualTo(SimplePresetFlow.Result.NONE)
    }

    @Test
    fun `a fresh note arms and suggests a small hypo safe pre-bolus`() {
        val r = SimplePresetFlow().evaluate(inputs(bg = 104.0, isf = 15.0, iob = 0.0))

        assertThat(r.stage).isEqualTo(Stage.ARMED)
        assertThat(r.miniU).isWithin(1e-9).of((104.0 - 90.0) / 15.0)   // 0.93 U, not 5 U
        assertThat(r.burstU).isEqualTo(0.0)
        assertThat(r.expiresInMin).isWithin(1e-9).of(75.0)
    }

    @Test
    fun `the pre-bolus counts the insulin already on board and never goes below zero`() {
        val r = SimplePresetFlow().evaluate(inputs(bg = 104.0, isf = 15.0, iob = 1.5))

        assertThat(r.miniU).isEqualTo(0.0)
    }

    @Test
    fun `the pre-bolus is capped by max SMB`() {
        val r = SimplePresetFlow().evaluate(inputs(bg = 200.0, isf = 15.0, maxSmb = 0.5))

        assertThat(r.miniU).isEqualTo(0.5)
    }

    @Test
    fun `no pre-bolus when glucose is falling or below the floor`() {
        assertThat(SimplePresetFlow().evaluate(inputs(delta = -2.0, shortAvg = -2.0)).miniU).isEqualTo(0.0)
        assertThat(SimplePresetFlow().evaluate(inputs(bg = 85.0)).miniU).isEqualTo(0.0)
    }

    @Test
    fun `two clear rises confirm and give one burst of 40 percent minus what was given`() {
        val flow = SimplePresetFlow()
        val r = flow.evaluate(inputs(ann = big(34), bg = 114.0, delta = 5.0, shortAvg = 4.0, delivered = 1.0))

        assertThat(r.stage).isEqualTo(Stage.CONFIRMED)
        assertThat(r.confirmNow).isTrue()
        assertThat(r.burstU).isEqualTo(2.5)   // 0.4 x 12.9 = 5.16 - 1.0 = 4.16, capped at 2.5
    }

    @Test
    fun `the burst is capped by the IOB room and is zero when enough was given`() {
        val capped = SimplePresetFlow().evaluate(inputs(delta = 5.0, shortAvg = 4.0, iobRoom = 1.2, remaining = 0.0))
        assertThat(capped.burstU).isEqualTo(1.2)

        val enough = SimplePresetFlow().evaluate(inputs(delta = 5.0, shortAvg = 4.0, delivered = 6.0))
        assertThat(enough.burstU).isEqualTo(0.0)
    }

    @Test
    fun `a flat glucose does not confirm`() {
        val r = SimplePresetFlow().evaluate(inputs(delta = 1.0, shortAvg = 1.0))

        assertThat(r.stage).isEqualTo(Stage.ARMED)
        assertThat(r.confirmNow).isFalse()
    }

    @Test
    fun `a rise that speeds up confirms`() {
        val r = SimplePresetFlow().evaluate(inputs(delta = 2.0, shortAvg = 2.0, longAvg = -1.0))

        assertThat(r.stage).isEqualTo(Stage.CONFIRMED)
    }

    @Test
    fun `the confirm is remembered and the burst ends after 45 minutes`() {
        val flow = SimplePresetFlow()
        flow.evaluate(inputs(delta = 5.0, shortAvg = 4.0))
        val later = flow.evaluate(inputs(nowMs = now + 10 * 60_000L, delta = 0.0, shortAvg = 0.0))
        val late = flow.evaluate(inputs(nowMs = now + 50 * 60_000L, delta = 5.0, shortAvg = 4.0))

        assertThat(later.stage).isEqualTo(Stage.CONFIRMED)
        assertThat(later.confirmNow).isFalse()
        assertThat(later.burstU).isGreaterThan(0.0)
        assertThat(late.burstU).isEqualTo(0.0)
    }

    @Test
    fun `an old Boost meal state before the meal time does not confirm`() {
        // The note came while an earlier meal was still COMMITTED.
        val r = SimplePresetFlow().evaluate(inputs(ann = big(0, offset = 20), v5 = MealHypothesis.COMMITTED))

        assertThat(r.stage).isEqualTo(Stage.ARMED)
    }

    @Test
    fun `a Boost meal state after the meal time confirms without a burst`() {
        val r = SimplePresetFlow().evaluate(inputs(ann = big(5), v5 = MealHypothesis.CONFIRMED))

        assertThat(r.stage).isEqualTo(Stage.CONFIRMED)
        assertThat(r.confirmNow).isFalse()
    }

    @Test
    fun `no rise within 75 minutes expires the preset`() {
        val r = SimplePresetFlow().evaluate(inputs(ann = big(76)))

        assertThat(r.stage).isEqualTo(Stage.EXPIRED)
        assertThat(r.miniU).isEqualTo(0.0)
        assertThat(r.burstU).isEqualTo(0.0)
    }

    @Test
    fun `the time offset moves the expiry`() {
        val armed = SimplePresetFlow().evaluate(inputs(ann = big(76, offset = 20)))
        val expired = SimplePresetFlow().evaluate(inputs(ann = big(100, offset = 20)))

        assertThat(armed.stage).isEqualTo(Stage.ARMED)
        assertThat(armed.expiresInMin).isWithin(1e-9).of(19.0)
        assertThat(expired.stage).isEqualTo(Stage.EXPIRED)
    }

    @Test
    fun `a newer note starts again`() {
        val flow = SimplePresetFlow()
        flow.evaluate(inputs(ann = big(30), delta = 5.0, shortAvg = 4.0))

        val r = flow.evaluate(inputs(ann = big(0), delta = 0.0, shortAvg = 0.0))

        assertThat(r.stage).isEqualTo(Stage.ARMED)
    }

    @Test
    fun `unknown carb ratio gives no burst and bad isf gives no pre-bolus`() {
        val noTotal = SimplePresetFlow().evaluate(inputs(delta = 5.0, shortAvg = 4.0, totalU = null))
        assertThat(noTotal.burstU).isEqualTo(0.0)

        val noIsf = SimplePresetFlow().evaluate(inputs(isf = 0.0))
        assertThat(noIsf.miniU).isEqualTo(0.0)
    }

    @Test
    fun `tag has a fixed shape with dots`() {
        val default = Locale.getDefault()
        Locale.setDefault(Locale.GERMANY)
        try {
            val r = SimplePresetFlow().evaluate(inputs(bg = 104.0, isf = 14.0))
            assertThat(r.tag()).isEqualTo("simpleFlow=ARMED,0,1.000,0,0.000,75,PRESET,0.000; ")
            assertThat(SimplePresetFlow.Result.NONE.tag()).isEqualTo("simpleFlow=NONE,0,0.000,0,0.000,NA,PRESET,0.000; ")
        } finally {
            Locale.setDefault(default)
        }
    }

    // ---- R2: entered carbs, R1: meal IOB headroom ----

    @Test
    fun `entered carbs make the preset shape only`() {
        val armed = SimplePresetFlow().evaluate(inputs(carbsG = 60.0))
        assertThat(armed.entered).isTrue()
        assertThat(armed.miniU).isEqualTo(0.0)

        val confirmed = SimplePresetFlow().evaluate(inputs(carbsG = 60.0, delta = 5.0, shortAvg = 4.0))
        assertThat(confirmed.stage).isEqualTo(Stage.CONFIRMED)
        assertThat(confirmed.burstU).isEqualTo(0.0)
        assertThat(confirmed.headroomU).isEqualTo(0.0)
        assertThat(confirmed.tag()).contains(",ENTERED,")
    }

    @Test
    fun `after a confirm the meal gets headroom up to the cap`() {
        val some = SimplePresetFlow().evaluate(inputs(delta = 5.0, shortAvg = 4.0, remaining = 1.8))
        val much = SimplePresetFlow().evaluate(inputs(delta = 5.0, shortAvg = 4.0, remaining = 7.0))

        assertThat(some.headroomU).isWithin(1e-9).of(1.8)
        assertThat(much.headroomU).isEqualTo(SimplePresetFlow.MAX_HEADROOM_U)
    }

    @Test
    fun `no headroom before the confirm, without a plan, or after expiry`() {
        assertThat(SimplePresetFlow().evaluate(inputs()).headroomU).isEqualTo(0.0)
        assertThat(SimplePresetFlow().evaluate(inputs(delta = 5.0, shortAvg = 4.0, remaining = null)).headroomU).isEqualTo(0.0)
        assertThat(SimplePresetFlow().evaluate(inputs(ann = big(80))).headroomU).isEqualTo(0.0)
    }

    @Test
    fun `the headroom lets the burst go past a full IOB room`() {
        val r = SimplePresetFlow().evaluate(inputs(delta = 5.0, shortAvg = 4.0, iobRoom = 0.3, remaining = 3.0))

        assertThat(r.burstU).isWithin(1e-9).of(2.5)   // room 0.3 + headroom 3.0 = 3.3, burst cap 2.5
    }
}
