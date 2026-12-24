package app.aaps.plugins.aps.openAPSBoost

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class NightRateLimitTest {

    // Profile basal 1.2 U/h gives a night cap of 2.4 U/h.
    private fun limited(rate: Double?, inNight: Boolean = true, bg: Double = 150.0, basal: Double = 1.2) =
        OpenAPSBoostPlugin.nightRateLimited(rate, inNight, bg, basal)

    @Test
    fun `no limit by day`() {
        assertThat(limited(4.0, inNight = false)).isEqualTo(4.0)
    }

    @Test
    fun `a high rate at night is cut to two times the basal`() {
        assertThat(limited(4.0)).isWithin(1.0e-9).of(2.4)
    }

    @Test
    fun `a rate at or under the cap is not changed`() {
        assertThat(limited(2.4)).isWithin(1.0e-9).of(2.4)
        assertThat(limited(1.0)).isEqualTo(1.0)
        assertThat(limited(0.0)).isEqualTo(0.0)
    }

    @Test
    fun `the limit is off above 250`() {
        assertThat(limited(4.0, bg = 250.1)).isEqualTo(4.0)
        assertThat(limited(4.0, bg = 250.0)).isWithin(1.0e-9).of(2.4)
    }

    @Test
    fun `a missing rate or a bad basal changes nothing`() {
        assertThat(limited(null)).isNull()
        assertThat(limited(Double.NaN)!!.isNaN()).isTrue()
        assertThat(limited(4.0, basal = 0.0)).isEqualTo(4.0)
    }
}
