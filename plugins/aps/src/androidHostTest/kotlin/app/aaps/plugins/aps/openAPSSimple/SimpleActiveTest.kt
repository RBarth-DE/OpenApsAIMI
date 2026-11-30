package app.aaps.plugins.aps.openAPSSimple

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class SimpleActiveTest {

    private fun inputs(
        engine: Double = 0.4,
        scale: Double? = 1.0,
        mini: Double = 0.0,
        burst: Double = 0.0,
        maxSmb: Double = 1.0,
        room: Double = 5.0,
        cum: Double = 99.0,
        step: Double = 0.05,
        blocked: String? = null,
        lowGuard: Boolean = false,
    ) = SimpleActive.Inputs(engine, scale, mini, burst, maxSmb, room, cum, step, blocked, lowGuard)

    @Test
    fun `scale one and no extras leaves the engine dose`() {
        val r = SimpleActive.decide(inputs())

        assertThat(r.doseU).isWithin(1e-9).of(0.4)
        assertThat(r.limit).isEqualTo("NONE")
    }

    @Test
    fun `the dose is scaled inside the bounds`() {
        assertThat(SimpleActive.decide(inputs(scale = 1.2)).doseU).isWithin(1e-9).of(0.45)   // 0.48 floored to the step
        assertThat(SimpleActive.decide(inputs(scale = 0.8)).doseU).isWithin(1e-9).of(0.30)   // 0.32 floored
    }

    @Test
    fun `scaling is held between half and one and a half of the engine dose`() {
        val up = SimpleActive.decide(inputs(engine = 0.4, scale = 3.0))
        val down = SimpleActive.decide(inputs(engine = 0.4, scale = 0.1))

        assertThat(up.doseU).isWithin(1e-9).of(0.60)
        assertThat(up.limit).isEqualTo("SCALECLAMP")
        assertThat(down.doseU).isWithin(1e-9).of(0.20)
    }

    @Test
    fun `an engine dose of zero stays zero by scaling`() {
        val r = SimpleActive.decide(inputs(engine = 0.0, scale = 1.5))

        assertThat(r.doseU).isEqualTo(0.0)
    }

    @Test
    fun `a raise is held to the max SMB size but the engine dose is never cut by it`() {
        val raised = SimpleActive.decide(inputs(engine = 0.4, scale = 1.5, maxSmb = 0.45))
        val engineAboveMax = SimpleActive.decide(inputs(engine = 0.8, scale = 1.5, maxSmb = 0.45))

        assertThat(raised.doseU).isWithin(1e-9).of(0.45)
        assertThat(raised.limit).isEqualTo("MAXSMB")
        assertThat(engineAboveMax.doseU).isWithin(1e-9).of(0.8)
    }

    @Test
    fun `a lowering factor is never limited by the rooms`() {
        val r = SimpleActive.decide(inputs(engine = 1.0, scale = 0.8, room = 0.1, cum = 0.1))

        assertThat(r.doseU).isWithin(1e-9).of(0.80)
    }

    @Test
    fun `block of the engine keeps the engine dose and adds nothing`() {
        for (why in listOf("SMBOFF", "CUMCAP", "ASLEEP", "BOOSTOFF")) {
            val r = SimpleActive.decide(inputs(engine = 0.3, scale = 1.5, mini = 0.5, burst = 1.0, blocked = why))

            assertThat(r.doseU).isWithin(1e-9).of(0.3)
            assertThat(r.extraU).isEqualTo(0.0)
            assertThat(r.limit).isEqualTo("BLOCKED:$why")
        }
    }

    @Test
    fun `low guard adds nothing and does not raise but still lowers`() {
        val raise = SimpleActive.decide(inputs(engine = 0.4, scale = 1.5, mini = 0.3, burst = 1.0, lowGuard = true))
        val lower = SimpleActive.decide(inputs(engine = 0.4, scale = 0.8, mini = 0.3, lowGuard = true))

        assertThat(raise.doseU).isWithin(1e-9).of(0.4)
        assertThat(raise.limit).isEqualTo("LOWGUARD")
        assertThat(lower.doseU).isWithin(1e-9).of(0.30)
    }

    @Test
    fun `mini and burst are added to the dose`() {
        val r = SimpleActive.decide(inputs(engine = 0.0, scale = 1.0, mini = 0.3, burst = 1.2))

        assertThat(r.doseU).isWithin(1e-9).of(1.5)
        assertThat(r.extraU).isWithin(1e-9).of(1.5)
    }

    @Test
    fun `extras are cut by the IOB room, without meal headroom`() {
        val r = SimpleActive.decide(inputs(engine = 0.0, burst = 2.5, room = 1.0))

        assertThat(r.doseU).isWithin(1e-9).of(1.0)
        assertThat(r.limit).isEqualTo("IOB")
    }

    @Test
    fun `extras are cut by the room under the cumulative SMB cap`() {
        val r = SimpleActive.decide(inputs(engine = 0.0, burst = 2.5, room = 9.0, cum = 0.6))

        assertThat(r.doseU).isWithin(1e-9).of(0.6)
        assertThat(r.limit).isEqualTo("CUM")
    }

    @Test
    fun `engine dose above the room is not cut`() {
        val r = SimpleActive.decide(inputs(engine = 1.2, scale = 1.0, burst = 1.0, room = 0.5))

        assertThat(r.doseU).isWithin(1e-9).of(1.2)
    }

    @Test
    fun `no negative room gives no extras`() {
        val r = SimpleActive.decide(inputs(engine = 0.0, burst = 1.0, room = -2.0))

        assertThat(r.doseU).isEqualTo(0.0)
    }

    @Test
    fun `bad numbers give the engine dose`() {
        val r = SimpleActive.decide(inputs(engine = 0.4, scale = Double.NaN, mini = Double.NaN, burst = 0.0))

        assertThat(r.doseU).isWithin(1e-9).of(0.4)
    }

    @Test
    fun `the result is never above the sum of the bounds`() {
        for (engine in listOf(0.0, 0.1, 0.4, 1.0, 2.0)) for (scale in listOf(0.0, 0.3, 1.0, 2.0, 9.0)) for (burst in listOf(0.0, 1.0, 5.0)) {
            val r = SimpleActive.decide(inputs(engine = engine, scale = scale, burst = burst, room = 3.0, maxSmb = 0.5))

            assertThat(r.doseU).isAtLeast(0.0)
            // never above: scaled raise (1.5x) plus the extras, and never above the room unless the engine itself is
            assertThat(r.doseU).isAtMost(maxOf(engine, 3.0) + 1e-9)
            if (burst == 0.0) assertThat(r.doseU).isAtMost(engine * 1.5 + 1e-9)
        }
    }

    @Test
    fun `an unchanged dose is returned exactly, even if it is not a pump step`() {
        val r = SimpleActive.decide(inputs(engine = 0.123, scale = 1.0))

        assertThat(r.doseU).isEqualTo(0.123)
    }

    @Test
    fun `tag has a fixed shape`() {
        val r = SimpleActive.decide(inputs(engine = 0.4, scale = 1.2))

        assertThat(r.tag(0.4, 1.2)).isEqualTo("simpleAct=0.400,1.200,0.480,0.000,0.450,NONE; ")
        assertThat(r.tag(0.4, null)).startsWith("simpleAct=0.400,NA,")
    }
}
