package app.aaps.plugins.aps.openAPSSimple

import app.aaps.plugins.aps.openAPSSimple.SimpleMealPlan.Announcement
import app.aaps.plugins.aps.openAPSSimple.SimpleMealPlan.Preset
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class SimpleMealPlanTest {

    private val now = 1_000_000_000_000L
    private fun minAgo(m: Int) = now - m * 60_000L

    // ---- parsing ----

    @Test
    fun `parses all four ids in any case`() {
        assertThat(SimpleMealPlan.parseNote("simple small")).isEqualTo(Preset.SMALL)
        assertThat(SimpleMealPlan.parseNote("Simple Medium")).isEqualTo(Preset.MEDIUM)
        assertThat(SimpleMealPlan.parseNote("SIMPLE BIG")).isEqualTo(Preset.BIG)
        assertThat(SimpleMealPlan.parseNote("simple pizza")).isEqualTo(Preset.PIZZA)
    }

    @Test
    fun `accepts a separator and extra text`() {
        assertThat(SimpleMealPlan.parseNote("simple:pizza")).isEqualTo(Preset.PIZZA)
        assertThat(SimpleMealPlan.parseNote("simple-big")).isEqualTo(Preset.BIG)
        assertThat(SimpleMealPlan.parseNote("lunch, simple medium, with pasta")).isEqualTo(Preset.MEDIUM)
    }

    @Test
    fun `other notes and button names are not presets`() {
        assertThat(SimpleMealPlan.parseNote(null)).isNull()
        assertThat(SimpleMealPlan.parseNote("")).isNull()
        assertThat(SimpleMealPlan.parseNote("small")).isNull()
        assertThat(SimpleMealPlan.parseNote("big")).isNull()
        assertThat(SimpleMealPlan.parseNote("snack")).isNull()
        assertThat(SimpleMealPlan.parseNote("simple tiny")).isNull()
        assertThat(SimpleMealPlan.parseNote("simplesmall")).isNotNull()   // no space is allowed
        assertThat(SimpleMealPlan.parseNote("unsimple small")).isNull()   // must be a word start
    }

    // ---- which note counts ----

    @Test
    fun `the newest valid note wins`() {
        val notes = listOf<Pair<Long, String?>>(
            minAgo(60) to "simple big",
            minAgo(20) to "simple small",
            minAgo(10) to "just a remark",
        )

        val a = SimpleMealPlan.pickActive(notes, now)

        assertThat(a).isEqualTo(Announcement(Preset.SMALL, minAgo(20)))
    }

    @Test
    fun `a note outside its window is ignored`() {
        // small ends after 120 minutes
        assertThat(SimpleMealPlan.pickActive(listOf(minAgo(121) to "simple small"), now)).isNull()
        assertThat(SimpleMealPlan.pickActive(listOf(minAgo(119) to "simple small"), now)).isNotNull()
        // pizza is still active after 3 hours
        assertThat(SimpleMealPlan.pickActive(listOf(minAgo(180) to "simple pizza"), now)).isNotNull()
    }

    @Test
    fun `a note in the future is ignored`() {
        assertThat(SimpleMealPlan.pickActive(listOf((now + 60_000L) to "simple big"), now)).isNull()
    }

    @Test
    fun `an expired older note cannot win over a valid newer one`() {
        val notes = listOf<Pair<Long, String?>>(
            minAgo(300) to "simple small",   // expired
            minAgo(100) to "simple pizza",   // newer and still valid
        )

        assertThat(SimpleMealPlan.pickActive(notes, now)?.preset).isEqualTo(Preset.PIZZA)
    }

    // ---- plan ----

    @Test
    fun `at the start only the upfront share is due`() {
        // medium: 45 g, CR 10 -> total 4.5 U. Upfront 0.4 -> 1.8 U due, none given.
        val plan = SimpleMealPlan.plan(Announcement(Preset.MEDIUM, now), now, deliveredU = 0.0, carbRatio = 10.0)!!

        assertThat(plan.totalU).isWithin(1e-9).of(4.5)
        assertThat(plan.dueShare).isWithin(1e-9).of(0.4)
        assertThat(plan.remainingU).isWithin(1e-9).of(1.8)
    }

    @Test
    fun `the due share grows to one at the end of the ramp`() {
        val a = Announcement(Preset.MEDIUM, minAgo(30))   // half of the 60 min ramp

        val half = SimpleMealPlan.plan(a, now, 0.0, 10.0)!!
        // 0.4 + 0.6 x 0.5 = 0.7
        assertThat(half.dueShare).isWithin(1e-9).of(0.7)

        val full = SimpleMealPlan.plan(Announcement(Preset.MEDIUM, minAgo(60)), now, 0.0, 10.0)!!
        assertThat(full.dueShare).isWithin(1e-9).of(1.0)
        assertThat(full.remainingU).isWithin(1e-9).of(4.5)
    }

    @Test
    fun `insulin already given is subtracted`() {
        val plan = SimpleMealPlan.plan(Announcement(Preset.MEDIUM, minAgo(60)), now, deliveredU = 3.0, carbRatio = 10.0)!!

        assertThat(plan.remainingU).isWithin(1e-9).of(1.5)
    }

    @Test
    fun `remaining is never negative`() {
        val plan = SimpleMealPlan.plan(Announcement(Preset.SMALL, minAgo(10)), now, deliveredU = 9.0, carbRatio = 10.0)!!

        assertThat(plan.remainingU).isEqualTo(0.0)
    }

    @Test
    fun `pizza is slower than a big meal of the same size`() {
        val pizza = SimpleMealPlan.plan(Announcement(Preset.PIZZA, minAgo(60)), now, 0.0, 10.0)!!
        val big = SimpleMealPlan.plan(Announcement(Preset.BIG, minAgo(60)), now, 0.0, 10.0)!!

        // after one hour pizza has given a smaller share of its total than the big meal
        assertThat(pizza.dueShare).isLessThan(big.dueShare)
    }

    @Test
    fun `no plan before the note or after the window`() {
        assertThat(SimpleMealPlan.plan(Announcement(Preset.SMALL, now + 60_000L), now, 0.0, 10.0)).isNull()
        assertThat(SimpleMealPlan.plan(Announcement(Preset.SMALL, minAgo(121)), now, 0.0, 10.0)).isNull()
    }

    @Test
    fun `an unusable carb ratio gives no plan`() {
        val a = Announcement(Preset.MEDIUM, minAgo(10))

        assertThat(SimpleMealPlan.plan(a, now, 0.0, 0.0)).isNull()
        assertThat(SimpleMealPlan.plan(a, now, 0.0, -5.0)).isNull()
        assertThat(SimpleMealPlan.plan(a, now, 0.0, Double.NaN)).isNull()
        assertThat(SimpleMealPlan.plan(a, now, Double.NaN, 10.0)).isNull()
    }

    // ---- time offset: "simple big 20" ----

    @Test
    fun `a note can carry an offset in minutes`() {
        assertThat(SimpleMealPlan.parseAnnouncement("simple big 20")).isEqualTo(SimpleMealPlan.Preset.BIG to 20)
        assertThat(SimpleMealPlan.parseAnnouncement("Simple: pizza 45 min")).isEqualTo(SimpleMealPlan.Preset.PIZZA to 45)
        assertThat(SimpleMealPlan.parseAnnouncement("simple big")).isEqualTo(SimpleMealPlan.Preset.BIG to 0)
    }

    @Test
    fun `a too big or odd offset is read as zero`() {
        assertThat(SimpleMealPlan.parseAnnouncement("simple big 500")).isEqualTo(SimpleMealPlan.Preset.BIG to 0)
        assertThat(SimpleMealPlan.parseAnnouncement("simple big 1234")).isEqualTo(SimpleMealPlan.Preset.BIG to 0)
        assertThat(SimpleMealPlan.parseAnnouncement("simple tiny 20")).isNull()
    }

    @Test
    fun `the plan starts at the meal time, not at the note`() {
        val a = SimpleMealPlan.Announcement(SimpleMealPlan.Preset.MEDIUM, now, offsetMin = 20)

        assertThat(SimpleMealPlan.plan(a, now + 10 * 60_000L, 0.0, 10.0)).isNull()   // still 10 min to the meal
        val plan = SimpleMealPlan.plan(a, now + 50 * 60_000L, 0.0, 10.0)!!
        assertThat(plan.minutesSince).isWithin(1e-9).of(30.0)
    }
}
