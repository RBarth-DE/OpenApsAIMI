package app.aaps.plugins.aps.openAPSSimple

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class SimpleUamBoostTest {

    private val target = 100.0

    private fun inputs(
        bg: Double = 180.0,
        acceleration: Double = 0.0,
        correlation: Double = 1.0,
        plateauMinutes: Double = 0.0,
        plateauAverage: Double = 0.0,
    ) = SimpleUamBoost.Inputs(
        bg = bg,
        targetMgdl = target,
        bgAcceleration = acceleration,
        fitCorrelation = correlation,
        plateauMinutes = plateauMinutes,
        plateauAverage = plateauAverage,
    )

    @Test
    fun `no signal gives a neutral result`() {
        val r = SimpleUamBoost.compute(inputs())

        assertThat(r.multiplier).isEqualTo(1.0)
        assertThat(r.accelFactor).isEqualTo(1.0)
        assertThat(r.duraFactor).isEqualTo(1.0)
    }

    @Test
    fun `rising acceleration above target lifts the dose`() {
        // acc 2.0 x weight 0.10 x fit share 1.0 (correlation 1.0) = +0.20
        val r = SimpleUamBoost.compute(inputs(acceleration = 2.0, correlation = 1.0))

        assertThat(r.accelFactor).isWithin(1e-9).of(1.2)
        assertThat(r.multiplier).isWithin(1e-9).of(1.2)
    }

    @Test
    fun `a poor parabola fit is ignored`() {
        val r = SimpleUamBoost.compute(inputs(acceleration = 5.0, correlation = 0.85))

        assertThat(r.multiplier).isEqualTo(1.0)
    }

    @Test
    fun `fit share scales the effect`() {
        // correlation 0.95 gives share 0.5, so +0.10 instead of +0.20
        val r = SimpleUamBoost.compute(inputs(acceleration = 2.0, correlation = 0.95))

        assertThat(r.accelFactor).isWithin(1e-9).of(1.1)
    }

    @Test
    fun `no lift near the target even when the rise accelerates`() {
        val r = SimpleUamBoost.compute(inputs(bg = 105.0, acceleration = 3.0))

        assertThat(r.multiplier).isEqualTo(1.0)
        assertThat(r.accelFactor).isEqualTo(1.0)
    }

    @Test
    fun `a brake is allowed below the target`() {
        // acc -2.0 x weight 0.10 = -0.20 -> 0.8
        val r = SimpleUamBoost.compute(inputs(bg = 80.0, acceleration = -2.0))

        assertThat(r.accelFactor).isWithin(1e-9).of(0.8)
        assertThat(r.multiplier).isWithin(1e-9).of(0.8)
    }

    @Test
    fun `plateau above target lifts the dose`() {
        // 60 min at average 200: 1 + (60/60) x (0.5/100) x (200-100) = 1.5
        val r = SimpleUamBoost.compute(inputs(bg = 200.0, plateauMinutes = 60.0, plateauAverage = 200.0))

        assertThat(r.duraFactor).isWithin(1e-9).of(1.5)
        assertThat(r.multiplier).isWithin(1e-9).of(1.5)
    }

    @Test
    fun `a short plateau or a plateau under the target does nothing`() {
        assertThat(SimpleUamBoost.compute(inputs(plateauMinutes = 9.0, plateauAverage = 200.0)).duraFactor).isEqualTo(1.0)
        assertThat(SimpleUamBoost.compute(inputs(plateauMinutes = 120.0, plateauAverage = 95.0)).duraFactor).isEqualTo(1.0)
    }

    @Test
    fun `the strongest lift wins and is not added`() {
        // accel gives 1.2, plateau gives 1.3: result is 1.3, not 1.5
        val r = SimpleUamBoost.compute(
            inputs(bg = 180.0, acceleration = 2.0, correlation = 1.0, plateauMinutes = 60.0, plateauAverage = 160.0)
        )

        assertThat(r.accelFactor).isWithin(1e-9).of(1.2)
        assertThat(r.duraFactor).isWithin(1e-9).of(1.3)
        assertThat(r.multiplier).isWithin(1e-9).of(1.3)
    }

    @Test
    fun `a brake weakens a plateau lift`() {
        // plateau 1.5, accel -2.0 -> factor 0.8: 1.5 x 0.8 = 1.2
        val r = SimpleUamBoost.compute(
            inputs(bg = 200.0, acceleration = -2.0, correlation = 1.0, plateauMinutes = 60.0, plateauAverage = 200.0)
        )

        assertThat(r.multiplier).isWithin(1e-9).of(1.2)
    }

    @Test
    fun `the result never leaves the caps`() {
        val high = SimpleUamBoost.compute(inputs(bg = 300.0, acceleration = 50.0, plateauMinutes = 600.0, plateauAverage = 300.0))
        val low = SimpleUamBoost.compute(inputs(bg = 80.0, acceleration = -50.0))

        assertThat(high.multiplier).isEqualTo(SimpleUamBoost.MAX_MULTIPLIER)
        assertThat(low.multiplier).isEqualTo(SimpleUamBoost.MIN_MULTIPLIER)
    }

    @Test
    fun `bad numbers give a neutral result`() {
        assertThat(SimpleUamBoost.compute(inputs(bg = Double.NaN, acceleration = 2.0)).multiplier).isEqualTo(1.0)
        assertThat(SimpleUamBoost.compute(inputs(bg = 0.0)).multiplier).isEqualTo(1.0)
        assertThat(SimpleUamBoost.compute(inputs(acceleration = Double.NaN)).multiplier).isEqualTo(1.0)
        assertThat(SimpleUamBoost.compute(inputs(plateauMinutes = Double.NaN, plateauAverage = 200.0)).multiplier).isEqualTo(1.0)
    }
}
