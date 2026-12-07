package app.aaps.plugins.aps.openAPSBoost

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class NightSmbLimitTest {

    private fun limited(units: Double, inNight: Boolean = true, bg: Double = 140.0, last60: Double = 0.0) =
        OpenAPSBoostPlugin.nightSmbLimited(units, inNight, bg, last60, 0.05)

    @Test
    fun `no limit by day`() {
        assertThat(limited(2.0, inNight = false, last60 = 5.0)).isEqualTo(2.0)
    }

    @Test
    fun `small dose with room is not changed`() {
        assertThat(limited(0.5, last60 = 0.3)).isEqualTo(0.5)
    }

    @Test
    fun `dose is cut to the room that is left`() {
        // 0.5 U already given, cap 1.0 U, the engine wants 0.9 U: only 0.5 U may go.
        assertThat(limited(0.9, last60 = 0.5)).isWithin(1.0e-9).of(0.5)
    }

    @Test
    fun `no room means no SMB`() {
        assertThat(limited(0.4, last60 = 1.0)).isEqualTo(0.0)
        assertThat(limited(0.4, last60 = 2.5)).isEqualTo(0.0)
    }

    @Test
    fun `room is rounded down to the pump step`() {
        // room 0.33 U with step 0.05 U -> 0.30 U
        assertThat(limited(0.9, last60 = 0.67)).isWithin(1.0e-9).of(0.30)
    }

    @Test
    fun `no limit when BG is high`() {
        assertThat(limited(1.5, bg = 251.0, last60 = 3.0)).isEqualTo(1.5)
        assertThat(limited(1.5, bg = 250.0, last60 = 3.0)).isEqualTo(0.0)
    }

    @Test
    fun `a dose of zero stays zero and the limit never raises a dose`() {
        assertThat(limited(0.0, last60 = 0.0)).isEqualTo(0.0)
        assertThat(limited(0.2, last60 = 0.0)).isEqualTo(0.2)
    }

    @Test
    fun `night of 2026-12-07 would have stopped after 1 U`() {
        // The engine gave 0.5, 0.9, 0.55 and 0.05 U at BG 140-147 in 20 minutes.
        var given = 0.0
        val wanted = listOf(0.5, 0.9, 0.55, 0.05)
        val delivered = wanted.map { w -> limited(w, bg = 145.0, last60 = given).also { given += it } }
        assertThat(delivered[0]).isEqualTo(0.5)
        assertThat(delivered[1]).isWithin(1.0e-9).of(0.5)
        assertThat(delivered[2]).isEqualTo(0.0)
        assertThat(delivered[3]).isEqualTo(0.0)
        assertThat(given).isWithin(1.0e-9).of(1.0)
    }
}
