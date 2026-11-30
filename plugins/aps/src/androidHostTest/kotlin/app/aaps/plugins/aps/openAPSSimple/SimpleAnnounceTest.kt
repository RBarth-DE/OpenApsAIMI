package app.aaps.plugins.aps.openAPSSimple

import app.aaps.plugins.aps.openAPSSimple.SimpleAnnounce.Scope
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class SimpleAnnounceTest {

    private val min = 60_000L
    private val now = 1_000_000_000_000L

    @Test
    fun `every meal note of the sheet is read back by the meal parser`() {
        for (preset in SimpleMealPlan.Preset.entries) for (offset in SimpleAnnounce.OFFSETS_MIN) {
            val parsed = SimpleMealPlan.parseAnnouncement(SimpleAnnounce.mealNote(preset, offset))

            assertThat(parsed).isEqualTo(preset to offset)
        }
    }

    @Test
    fun `every context note of the sheet is read back by the context parser`() {
        for (kind in SimpleContext.Kind.entries) for (level in SimpleContext.Level.entries) for (minutes in SimpleAnnounce.DURATIONS_MIN) {
            val a = SimpleContext.parse(SimpleAnnounce.contextNote(kind, level, minutes), now)!!

            assertThat(a.kind).isEqualTo(kind)
            assertThat(a.level).isEqualTo(level)
            assertThat(a.durationMin).isEqualTo(minutes)
        }
    }

    @Test
    fun `sheet notes are never read as the other kind`() {
        assertThat(SimpleContext.parse(SimpleAnnounce.mealNote(SimpleMealPlan.Preset.BIG, 10), now)).isNull()
        assertThat(SimpleMealPlan.parseAnnouncement(SimpleAnnounce.contextNote(SimpleContext.Kind.SPORT, SimpleContext.Level.MEDIUM, 60))).isNull()
        assertThat(SimpleMealPlan.parseAnnouncement(SimpleAnnounce.offNote(null))).isNull()
        assertThat(SimpleContext.parse(SimpleAnnounce.offNote(null), now)).isNull()
    }

    @Test
    fun `off note scopes`() {
        assertThat(SimpleAnnounce.parseOff("simple off")).containsExactly(Scope.MEAL, Scope.CONTEXT)
        assertThat(SimpleAnnounce.parseOff("Simple: OFF meal")).containsExactly(Scope.MEAL)
        assertThat(SimpleAnnounce.parseOff("simple off context")).containsExactly(Scope.CONTEXT)
        assertThat(SimpleAnnounce.parseOff("simple big 10")).isNull()
        assertThat(SimpleAnnounce.parseOff(null)).isNull()
        assertThat(SimpleAnnounce.parseOff("simple offer")).isNull()
    }

    @Test
    fun `off cancels the meal that started before it`() {
        val notes = listOf<Pair<Long, String?>>(now - 30 * min to "simple big 0", now - 10 * min to "simple off")

        assertThat(SimpleMealPlan.pickActive(notes, now)).isNull()
    }

    @Test
    fun `off meal keeps the context and off context keeps the meal`() {
        val withMealOff = listOf<Pair<Long, String?>>(
            now - 30 * min to "simple big 0", now - 29 * min to "simple sport 120", now - 10 * min to "simple off meal"
        )
        val withContextOff = listOf<Pair<Long, String?>>(
            now - 30 * min to "simple big 0", now - 29 * min to "simple sport 120", now - 10 * min to "simple off context"
        )

        assertThat(SimpleAnnounce.summary(withMealOff, now).meal).isNull()
        assertThat(SimpleAnnounce.summary(withMealOff, now).context).isNotNull()
        assertThat(SimpleAnnounce.summary(withContextOff, now).meal).isNotNull()
        assertThat(SimpleAnnounce.summary(withContextOff, now).context).isNull()
    }

    @Test
    fun `a note after the off counts again`() {
        val notes = listOf<Pair<Long, String?>>(
            now - 30 * min to "simple big 0", now - 20 * min to "simple off", now - 5 * min to "simple small 0"
        )

        assertThat(SimpleMealPlan.pickActive(notes, now)!!.preset).isEqualTo(SimpleMealPlan.Preset.SMALL)
    }

    @Test
    fun `an off note in the future is ignored`() {
        val notes = listOf<Pair<Long, String?>>(now - 30 * min to "simple big 0", now + 5 * min to "simple off")

        assertThat(SimpleMealPlan.pickActive(notes, now)).isNotNull()
    }

    @Test
    fun `off cancels the context too`() {
        val notes = listOf<Pair<Long, String?>>(now - 30 * min to "simple alcohol", now - 1 * min to "simple off")

        assertThat(SimpleContext.pickActive(notes, now)).isNull()
    }
}
