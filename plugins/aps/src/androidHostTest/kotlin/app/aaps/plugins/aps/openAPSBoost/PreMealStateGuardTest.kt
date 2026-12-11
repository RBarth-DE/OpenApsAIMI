package app.aaps.plugins.aps.openAPSBoost

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class PreMealStateGuardTest {

    private fun block(
        recentMeal: Boolean = false,
        cob: Double = 0.0,
        iob: Double = 0.0,
        bg: Double = 120.0,
        predicted: Double? = null
    ) = OpenAPSBoostPlugin.preMealStateBlock(recentMeal, cob, iob, bg, predicted, 100.0)

    @Test
    fun `quiet state allows the lowered target`() {
        assertThat(block()).isNull()
        assertThat(block(iob = 2.0, bg = 180.0)).isNull()
    }

    @Test
    fun `carbs or bolus in the last 3 hours block it`() {
        assertThat(block(recentMeal = true)).isEqualTo("recent meal")
    }

    @Test
    fun `COB above zero blocks it`() {
        assertThat(block(cob = 10.0)).isEqualTo("recent meal")
    }

    @Test
    fun `IOB above 2 U blocks it`() {
        assertThat(block(iob = 2.1)).isEqualTo("IOB 2.1U")
    }

    @Test
    fun `BG above 180 blocks it`() {
        assertThat(block(bg = 181.0)).isEqualTo("high BG 181")
    }

    @Test
    fun `BG below 100 blocks it`() {
        assertThat(block(bg = 99.0)).isEqualTo("low BG 99")
        assertThat(block(bg = 100.0)).isNull()
    }

    @Test
    fun `predicted BG below the normal target blocks it`() {
        assertThat(block(predicted = 99.0)).isEqualTo("predicted BG 99")
        assertThat(block(predicted = 100.0)).isNull()
    }

    @Test
    fun `2026-12-11 case, BG 85 and falling, is blocked`() {
        assertThat(block(bg = 85.0, predicted = 61.0)).isNotNull()
    }

    @Test
    fun `2026-12-09 cases are blocked`() {
        // 07:54: breakfast 25 g at 06:52, COB 10, BG 173. 09:30: no COB, IOB 6.4 U, BG 203, meal bolus 2.6 h ago.
        assertThat(block(recentMeal = true, cob = 10.0, iob = 7.5, bg = 173.0)).isNotNull()
        assertThat(block(recentMeal = true, iob = 6.4, bg = 203.0)).isNotNull()
    }
}
