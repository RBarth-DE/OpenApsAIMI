package app.aaps.plugins.aps.openAPSSimple

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class SimpleSensLearnerTest {

    private val step = 5L * 60_000L
    private val start = 1_000_000_000_000L

    /**
     * Feeds [cycles] quiet cycles, one every 5 minutes. The prediction is always [predicted].
     * The real glucose is always [real], so the 30-minute error is real - predicted.
     */
    private fun run(learner: SimpleSensLearner, cycles: Int, predicted: Double, real: Double, quiet: Boolean = true) {
        for (i in 0 until cycles) {
            learner.onCycle(nowMs = start + i * step, bg = real, predictedBg30 = predicted, quiet = quiet)
        }
    }

    @Test
    fun `starts at one and learns nothing before the first horizon`() {
        val l = SimpleSensLearner()

        run(l, cycles = 6, predicted = 100.0, real = 160.0)   // 6 cycles = 25 minutes

        assertThat(l.multiplier).isEqualTo(1.0)
        assertThat(l.samples).isEqualTo(0)
    }

    @Test
    fun `real glucose higher than predicted lowers the multiplier`() {
        val l = SimpleSensLearner()

        run(l, cycles = 60, predicted = 100.0, real = 160.0)

        assertThat(l.samples).isGreaterThan(0)
        assertThat(l.multiplier).isLessThan(1.0)
    }

    @Test
    fun `real glucose lower than predicted raises the multiplier`() {
        val l = SimpleSensLearner()

        run(l, cycles = 60, predicted = 160.0, real = 100.0)

        assertThat(l.multiplier).isGreaterThan(1.0)
    }

    @Test
    fun `a perfect prediction learns nothing and stays at one`() {
        val l = SimpleSensLearner()

        run(l, cycles = 60, predicted = 120.0, real = 120.0)

        assertThat(l.multiplier).isWithin(1e-12).of(1.0)
    }

    @Test
    fun `non quiet cycles do not teach`() {
        // A meal makes real glucose higher than predicted. It must not look like low sensitivity.
        val l = SimpleSensLearner()

        run(l, cycles = 60, predicted = 100.0, real = 200.0, quiet = false)

        assertThat(l.samples).isEqualTo(0)
        assertThat(l.multiplier).isEqualTo(1.0)
    }

    @Test
    fun `the multiplier never leaves its limits`() {
        val l = SimpleSensLearner()

        run(l, cycles = 5000, predicted = 100.0, real = 300.0)

        assertThat(l.multiplier).isAtLeast(SimpleSensLearner.MIN_MULTIPLIER)
        assertThat(l.multiplier).isAtMost(SimpleSensLearner.MAX_MULTIPLIER)
        // A constant big error pushes harder than the leak pulls back, so it sits on the limit.
        assertThat(l.multiplier).isEqualTo(SimpleSensLearner.MIN_MULTIPLIER)
        assertThat(l.atLimit()).isTrue()
    }

    @Test
    fun `without errors the multiplier leaks back towards one`() {
        val l = SimpleSensLearner()
        run(l, cycles = 5000, predicted = 100.0, real = 300.0)
        assertThat(l.atLimit()).isTrue()

        // Now the prediction is right every time. Only the leak is left.
        val later = start + 5000 * step
        for (i in 0 until 3000) {
            l.onCycle(nowMs = later + i * step, bg = 120.0, predictedBg30 = 120.0, quiet = true)
        }

        assertThat(l.multiplier).isGreaterThan(SimpleSensLearner.MIN_MULTIPLIER)
        assertThat(l.atLimit()).isFalse()
    }

    @Test
    fun `the step per sample is small`() {
        val l = SimpleSensLearner()

        run(l, cycles = 8, predicted = 100.0, real = 300.0)   // exactly 2 matured samples at most

        assertThat(1.0 - l.multiplier).isAtMost(l.samples * SimpleSensLearner.STEP + 1e-9)
    }

    @Test
    fun `a very late sample is dropped`() {
        val l = SimpleSensLearner()
        l.onCycle(nowMs = start, bg = 100.0, predictedBg30 = 100.0, quiet = true)

        // The phone was off for 2 hours. The next cycle must not use the old prediction.
        l.onCycle(nowMs = start + 2 * 60 * 60_000L, bg = 250.0, predictedBg30 = null, quiet = true)

        assertThat(l.samples).isEqualTo(0)
        assertThat(l.multiplier).isEqualTo(1.0)
    }

    @Test
    fun `the same five minute bucket counts once`() {
        val l = SimpleSensLearner()

        l.onCycle(nowMs = start, bg = 100.0, predictedBg30 = 100.0, quiet = true)
        l.onCycle(nowMs = start + 30_000L, bg = 100.0, predictedBg30 = 100.0, quiet = true)
        l.onCycle(nowMs = start + 60_000L, bg = 100.0, predictedBg30 = 100.0, quiet = true)
        // 30 minutes later: only one sample may mature
        l.onCycle(nowMs = start + 31 * 60_000L, bg = 100.0, predictedBg30 = null, quiet = true)

        assertThat(l.samples).isEqualTo(1)
    }

    @Test
    fun `bad input is skipped`() {
        val l = SimpleSensLearner()

        l.onCycle(nowMs = start, bg = 0.0, predictedBg30 = 100.0, quiet = true)
        l.onCycle(nowMs = start, bg = Double.NaN, predictedBg30 = 100.0, quiet = true)
        l.onCycle(nowMs = start + step, bg = 100.0, predictedBg30 = Double.NaN, quiet = true)
        l.onCycle(nowMs = start + 40 * 60_000L, bg = 150.0, predictedBg30 = null, quiet = true)

        assertThat(l.samples).isEqualTo(0)
        assertThat(l.multiplier).isEqualTo(1.0)
    }

    @Test
    fun `reset goes back to the start`() {
        val l = SimpleSensLearner()
        run(l, cycles = 60, predicted = 100.0, real = 160.0)

        l.reset()

        assertThat(l.multiplier).isEqualTo(1.0)
        assertThat(l.samples).isEqualTo(0)
    }

    // ---- saving and loading ----

    @Test
    fun `a saved state loads back the same`() {
        val l = SimpleSensLearner()
        run(l, cycles = 60, predicted = 100.0, real = 160.0)

        val loaded = SimpleSensLearner.deserialize(l.serialize())

        assertThat(loaded.multiplier).isEqualTo(l.multiplier)
        assertThat(loaded.samples).isEqualTo(l.samples)
        assertThat(loaded.serialize()).isEqualTo(l.serialize())   // waiting predictions kept too
    }

    @Test
    fun `a loaded learner keeps learning from the waiting predictions`() {
        val l = SimpleSensLearner()
        l.onCycle(nowMs = start, bg = 100.0, predictedBg30 = 100.0, quiet = true)   // waits for 30 min
        val loaded = SimpleSensLearner.deserialize(l.serialize())

        loaded.onCycle(nowMs = start + 31 * 60_000L, bg = 160.0, predictedBg30 = null, quiet = true)

        assertThat(loaded.samples).isEqualTo(1)
        assertThat(loaded.multiplier).isLessThan(1.0)
    }

    @Test
    fun `no text, blank text and damaged text give a fresh learner`() {
        for (text in listOf(null, "", "   ", "{", "not json", "[]", "{\"v\":1}")) {
            val l = SimpleSensLearner.deserialize(text)
            assertThat(l.multiplier).isEqualTo(1.0)
            assertThat(l.samples).isEqualTo(0)
        }
    }

    @Test
    fun `another version is dropped`() {
        val other = "{\"v\":999,\"m\":0.9,\"n\":5,\"pend\":[]}"

        assertThat(SimpleSensLearner.deserialize(other).multiplier).isEqualTo(1.0)
    }

    @Test
    fun `numbers outside the limits are dropped`() {
        val tooLow = "{\"v\":1,\"m\":0.1,\"n\":5,\"pend\":[]}"
        val tooHigh = "{\"v\":1,\"m\":9.0,\"n\":5,\"pend\":[]}"
        val negativeCount = "{\"v\":1,\"m\":0.9,\"n\":-3,\"pend\":[]}"
        val badWaiting = "{\"v\":1,\"m\":0.9,\"n\":5,\"pend\":[[1000,-5.0]]}"

        for (text in listOf(tooLow, tooHigh, negativeCount, badWaiting)) {
            assertThat(SimpleSensLearner.deserialize(text).multiplier).isEqualTo(1.0)
        }
    }

    @Test
    fun `too many waiting predictions are dropped`() {
        val items = (0 until SimpleSensLearner.MAX_PENDING + 1).joinToString(",") { "[$it,100.0]" }
        val text = "{\"v\":1,\"m\":0.9,\"n\":5,\"pend\":[$items]}"

        assertThat(SimpleSensLearner.deserialize(text).multiplier).isEqualTo(1.0)
    }
}
