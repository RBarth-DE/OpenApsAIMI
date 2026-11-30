package app.aaps.plugins.aps.openAPSSimple

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class SimpleManualBolusTest {

    private val min = 60_000L
    private val t0 = 1_000_000_000_000L

    @Test
    fun `no bolus gives NONE`() {
        val m = SimpleManualBolus()

        assertThat(m.tag(t0, 100.0, 0.0, emptyList())).isEqualTo("simpleBolus=NONE; ")
    }

    @Test
    fun `a bolus at a falling glucose is marked falling and tracks the lowest value`() {
        val m = SimpleManualBolus()
        m.tag(t0, 96.0, -8.0, emptyList())
        val bolusAt = t0 + 1 * min
        val boluses = listOf(bolusAt to 5.7)

        assertThat(m.tag(t0 + 2 * min, 94.0, -8.0, boluses)).isEqualTo("simpleBolus=5.70,1,96,-8.0,1,94; ")
        assertThat(m.tag(t0 + 25 * min, 69.0, -3.0, boluses)).isEqualTo("simpleBolus=5.70,24,96,-8.0,1,69; ")
        // The lowest value stays when glucose rises again.
        assertThat(m.tag(t0 + 40 * min, 80.0, 6.0, boluses)).isEqualTo("simpleBolus=5.70,39,96,-8.0,1,69; ")
    }

    @Test
    fun `a bolus at a rising glucose is not falling`() {
        val m = SimpleManualBolus()
        m.tag(t0, 120.0, 5.0, emptyList())

        val text = m.tag(t0 + 2 * min, 125.0, 5.0, listOf(t0 + 1 * min to 3.0))

        assertThat(text).contains(",0,")
    }

    @Test
    fun `without a cycle sample the glucose at the bolus is NA`() {
        val m = SimpleManualBolus()   // fresh, like after a restart

        val text = m.tag(t0, 100.0, -5.0, listOf(t0 - 20 * min to 4.0))

        assertThat(text).isEqualTo("simpleBolus=4.00,20,NA,NA,NA,100; ")
    }

    @Test
    fun `small old and future boluses are ignored`() {
        val m = SimpleManualBolus()

        assertThat(m.tag(t0, 100.0, 0.0, listOf(t0 - 5 * min to 0.2))).isEqualTo("simpleBolus=NONE; ")
        assertThat(m.tag(t0, 100.0, 0.0, listOf(t0 - 200 * min to 5.0))).isEqualTo("simpleBolus=NONE; ")
        assertThat(m.tag(t0, 100.0, 0.0, listOf(t0 + 5 * min to 5.0))).isEqualTo("simpleBolus=NONE; ")
    }

    @Test
    fun `the newest bolus wins and resets the lowest value`() {
        val m = SimpleManualBolus()
        m.tag(t0, 60.0, -2.0, emptyList())

        val text = m.tag(t0 + 60 * min, 150.0, 0.0, listOf(t0 to 2.0, t0 + 59 * min to 1.0))

        assertThat(text).startsWith("simpleBolus=1.00,1,")
        assertThat(text).endsWith(",150; ")
    }

    @Test
    fun `no glucose gives NA`() {
        val m = SimpleManualBolus()

        assertThat(m.tag(t0, 0.0, 0.0, listOf(t0 to 5.0))).isEqualTo("simpleBolus=NA; ")
        assertThat(m.tag(t0, Double.NaN, 0.0, emptyList())).isEqualTo("simpleBolus=NA; ")
    }
}
