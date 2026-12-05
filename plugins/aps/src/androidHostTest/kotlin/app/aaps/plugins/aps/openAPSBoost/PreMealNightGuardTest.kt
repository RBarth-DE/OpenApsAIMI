package app.aaps.plugins.aps.openAPSBoost

import app.aaps.plugins.aps.openAPSBoost.SleepStateDetector.SleepState
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class PreMealNightGuardTest {

    private fun at(hour: Int, minute: Int = 0): Long = (hour * 60L + minute) * 60_000L

    @Test
    fun `no lowered target in the night window or while not awake`() {
        assertThat(OpenAPSBoostPlugin.preMealNightBlock(true, SleepState.AWAKE)).isEqualTo("night window")
        assertThat(OpenAPSBoostPlugin.preMealNightBlock(false, SleepState.SLEEPING)).isEqualTo("asleep")
        assertThat(OpenAPSBoostPlugin.preMealNightBlock(false, SleepState.PRE_SLEEP)).isEqualTo("asleep")
        assertThat(OpenAPSBoostPlugin.preMealNightBlock(false, SleepState.AWAKE)).isNull()
    }

    @Test
    fun `sessions are learned only by day and awake`() {
        assertThat(OpenAPSBoostPlugin.mealSessionRecordable(false, SleepState.AWAKE)).isTrue()
        assertThat(OpenAPSBoostPlugin.mealSessionRecordable(true, SleepState.AWAKE)).isFalse()
        assertThat(OpenAPSBoostPlugin.mealSessionRecordable(false, SleepState.SLEEPING)).isFalse()
    }

    @Test
    fun `stored night events are dropped, window across midnight`() {
        val history = MealTimeLearner.History(mutableListOf(at(1, 22), at(4, 10), at(7), at(12, 30), at(21, 59), at(22), at(23, 5)))
        val kept = MealTimeLearner.withoutNightEvents(history, 22 * 60, 7 * 60, 0L)
        assertThat(kept.events).containsExactly(at(7), at(12, 30), at(21, 59)).inOrder()
    }

    @Test
    fun `nothing to drop returns the same history`() {
        val history = MealTimeLearner.History(mutableListOf(at(8), at(13)))
        assertThat(MealTimeLearner.withoutNightEvents(history, 22 * 60, 7 * 60, 0L)).isSameInstanceAs(history)
        assertThat(MealTimeLearner.withoutNightEvents(history, 7 * 60, 7 * 60, 0L)).isSameInstanceAs(history)
    }
}
