package app.aaps.plugins.aps.openAPSBoost

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class PreMealExerciseGuardTest {

    @Test
    fun `step based exercise states block the pre-meal target`() {
        listOf("ACTIVE", "VIGOROUS_AEROBIC", "MODERATE_AEROBIC", "LIGHT_AEROBIC", "RESISTANCE", "STRESS").forEach {
            assertThat(OpenAPSBoostPlugin.exerciseForPreMeal(it, hrElevated = false)).isTrue()
        }
    }

    @Test
    fun `normal state with high HR blocks it, the 2026-12-08 table tennis case`() {
        assertThat(OpenAPSBoostPlugin.exerciseForPreMeal("normal", hrElevated = true)).isTrue()
        assertThat(OpenAPSBoostPlugin.exerciseForPreMeal("none", hrElevated = true)).isTrue()
    }

    @Test
    fun `rest does not block it`() {
        listOf("normal", "none", "INACTIVE", "steps-unknown").forEach {
            assertThat(OpenAPSBoostPlugin.exerciseForPreMeal(it, hrElevated = false)).isFalse()
        }
    }
}
