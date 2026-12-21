package app.aaps.plugins.aps.openAPSSimple

import app.aaps.plugins.aps.openAPSSimple.SimpleContext.Kind
import app.aaps.plugins.aps.openAPSSimple.SimpleContext.Level
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class SimpleContextTest {

    private val min = 60_000L
    private val t0 = 1_000_000_000_000L

    @Test
    fun `parses context, level and minutes`() {
        val a = SimpleContext.parse("simple sport high 90", t0)!!

        assertThat(a.kind).isEqualTo(Kind.SPORT)
        assertThat(a.level).isEqualTo(Level.HIGH)
        assertThat(a.durationMin).isEqualTo(90)
    }

    @Test
    fun `defaults are medium and the context duration`() {
        val a = SimpleContext.parse("Simple: Alcohol", t0)!!

        assertThat(a.level).isEqualTo(Level.MEDIUM)
        assertThat(a.durationMin).isEqualTo(Kind.ALCOHOL.defaultMinutes)
    }

    @Test
    fun `illness can be written in full`() {
        assertThat(SimpleContext.parse("simple illness high", t0)!!.kind).isEqualTo(Kind.ILLNESS)
    }

    @Test
    fun `a number alone is the duration`() {
        assertThat(SimpleContext.parse("simple alcohol 300", t0)!!.durationMin).isEqualTo(300)
    }

    @Test
    fun `bad duration gives the default`() {
        assertThat(SimpleContext.parse("simple sport 0", t0)!!.durationMin).isEqualTo(Kind.SPORT.defaultMinutes)
        assertThat(SimpleContext.parse("simple sport 5000", t0)!!.durationMin).isEqualTo(Kind.SPORT.defaultMinutes)
    }

    @Test
    fun `meal notes and other text are not contexts`() {
        for (text in listOf("simple medium 10", "simple big", "simple pizza", "sport", "simple", "", null, "simple slow")) {
            assertThat(SimpleContext.parse(text, t0)).isNull()
        }
    }

    @Test
    fun `a context note is not a meal note`() {
        assertThat(SimpleMealPlan.parseAnnouncement("simple sport medium 60")).isNull()
        assertThat(SimpleMealPlan.parseAnnouncement("simple alcohol high")).isNull()
    }

    @Test
    fun `expired and future notes are ignored, the newest wins`() {
        val now = t0 + 100 * min
        val notes = listOf<Pair<Long, String?>>(
            t0 to "simple sport 60",              // over since 40 min
            now + 5 * min to "simple alcohol",    // future
            now - 20 * min to "simple stress 60",
            now - 10 * min to "simple ill 60",
        )

        assertThat(SimpleContext.pickActive(notes, now)!!.kind).isEqualTo(Kind.ILLNESS)
        assertThat(SimpleContext.pickActive(notes.take(2), now)).isNull()
    }

    @Test
    fun `sport lowers the dose by level`() {
        fun f(level: String) = SimpleContext.evaluate(SimpleContext.parse("simple sport $level", t0)!!, t0, 140.0, 0.0, 1.0).factor

        assertThat(f("low")).isWithin(1e-9).of(0.92)
        assertThat(f("medium")).isWithin(1e-9).of(0.85)
        assertThat(f("high")).isWithin(1e-9).of(0.75)
    }

    @Test
    fun `sport at a low glucose lowers more`() {
        val a = SimpleContext.parse("simple sport high", t0)!!

        assertThat(SimpleContext.evaluate(a, t0, 80.0, 0.0, 0.0).factor).isWithin(1e-9).of(0.75 * 0.85)
    }

    @Test
    fun `alcohol with high IOB lowers more`() {
        val a = SimpleContext.parse("simple alcohol", t0)!!

        assertThat(SimpleContext.evaluate(a, t0, 150.0, 0.0, 4.0).factor).isWithin(1e-9).of(0.75 * 0.90)
    }

    @Test
    fun `the factor never leaves its limits`() {
        for (kind in Kind.entries) for (level in Level.entries) for (bg in listOf(60.0, 100.0, 140.0, 200.0, 300.0)) for (iob in listOf(0.0, 5.0)) {
            val r = SimpleContext.evaluate(SimpleContext.Active(kind, level, t0, 60), t0, bg, 0.0, iob)
            assertThat(r.factor).isAtLeast(SimpleContext.MIN_FACTOR)
            assertThat(r.factor).isAtMost(SimpleContext.MAX_FACTOR)
        }
    }

    @Test
    fun `work is a context with its own factors and a 150 floor`() {
        val a = SimpleContext.parse("simple work high 90", t0)!!

        assertThat(a.kind).isEqualTo(SimpleContext.Kind.WORK)
        assertThat(a.durationMin).isEqualTo(90)
        assertThat(SimpleContext.parse("simple work", t0)!!.durationMin).isEqualTo(240)
        assertThat(SimpleContext.evaluate(SimpleContext.parse("simple work", t0)!!, t0, 140.0, 0.0, 1.0).factor).isWithin(1e-9).of(0.95)
        assertThat(SimpleContext.Kind.WORK.holdBelowMgdl).isEqualTo(150.0)
    }

    @Test
    fun `sport holds under 180 and work holds under 150`() {
        fun hold(note: String, bg: Double) = SimpleContext.evaluate(SimpleContext.parse(note, t0)!!, t0, bg, 0.0, 1.0).holding

        assertThat(hold("simple sport", 179.0)).isTrue()
        assertThat(hold("simple sport", 180.0)).isFalse()
        assertThat(hold("simple work", 149.0)).isTrue()
        assertThat(hold("simple work", 150.0)).isFalse()
    }

    @Test
    fun `hold needs real exertion`() {
        val sport = SimpleContext.parse("simple sport", t0)!!
        assertThat(SimpleContext.evaluate(sport, t0, 150.0, 0.0, 1.0, exertion = true).holding).isTrue()
        assertThat(SimpleContext.evaluate(sport, t0, 150.0, 0.0, 1.0, exertion = false).holding).isFalse()
        // The factor is not changed by exertion.
        assertThat(SimpleContext.evaluate(sport, t0, 150.0, 0.0, 1.0, exertion = false).factor)
            .isEqualTo(SimpleContext.evaluate(sport, t0, 150.0, 0.0, 1.0, exertion = true).factor)
    }

    @Test
    fun `exertion from heart rate`() {
        // Rest 60, max 180: 60 percent of the reserve is 132 bpm.
        assertThat(SimpleContext.isExertion(150.0, 180, 60)).isTrue()
        assertThat(SimpleContext.isExertion(132.0, 180, 60)).isTrue()
        assertThat(SimpleContext.isExertion(120.0, 180, 60)).isFalse()
        assertThat(SimpleContext.isExertion(null, 180, 60)).isFalse()
        assertThat(SimpleContext.isExertion(150.0, 60, 60)).isFalse()
    }

    @Test
    fun `other contexts never hold`() {
        listOf("simple ill", "simple stress", "simple alcohol").forEach {
            assertThat(SimpleContext.evaluate(SimpleContext.parse(it, t0)!!, t0, 90.0, 0.0, 1.0).holding).isFalse()
        }
    }

    @Test
    fun `a rising high glucose drops the lowering factor to one`() {
        val a = SimpleContext.parse("simple sport high", t0)!!

        val r = SimpleContext.evaluate(a, t0, 220.0, 5.0, 1.0)

        assertThat(r.factor).isEqualTo(1.0)
        assertThat(r.reverted).isTrue()
    }

    @Test
    fun `a high glucose that is not rising keeps the factor`() {
        val a = SimpleContext.parse("simple alcohol", t0)!!

        val r = SimpleContext.evaluate(a, t0, 220.0, 0.0, 1.0)

        assertThat(r.factor).isLessThan(1.0)
        assertThat(r.reverted).isFalse()
    }

    @Test
    fun `illness at a high glucose may raise by five percent but is not marked reverted`() {
        val a = SimpleContext.parse("simple ill", t0)!!

        val r = SimpleContext.evaluate(a, t0, 220.0, 5.0, 1.0)

        assertThat(r.factor).isWithin(1e-9).of(1.05)
        assertThat(r.reverted).isFalse()
    }

    @Test
    fun `the tag has a fixed shape`() {
        val a = SimpleContext.Active(Kind.SPORT, Level.MEDIUM, t0, 90)

        val tag = SimpleContext.evaluate(a, t0 + 30 * min, 200.0, 0.0, 1.0).tag()

        assertThat(tag).isEqualTo("simpleCtx=SPORT,MEDIUM,60,0.850,0,0; ")
    }

    // The alcohol limit of the engine.

    private val hour = 60 * 60_000L
    private val pressMs = 1_000_000_000_000L

    private fun limitOn(afterMs: Long, vararg notes: Pair<Long, String?>) =
        SimpleContext.alcoholLimitOn(notes.toList(), pressMs + afterMs)

    @Test
    fun `a short alcohol note still limits for four hours`() {
        val note = pressMs to "simple alcohol medium 120"
        assertThat(limitOn(0, note)).isTrue()
        assertThat(limitOn(4 * hour - 1, note)).isTrue()
        assertThat(limitOn(4 * hour, note)).isFalse()
    }

    @Test
    fun `a long alcohol note limits for its own time`() {
        val note = pressMs to "simple alcohol high 480"
        assertThat(limitOn(8 * hour - 1, note)).isTrue()
        assertThat(limitOn(8 * hour, note)).isFalse()
    }

    @Test
    fun `a later short note does not end an earlier long one`() {
        assertThat(limitOn(7 * hour, pressMs to "simple alcohol 480", pressMs + hour to "simple alcohol 120")).isTrue()
    }

    @Test
    fun `other contexts, other notes and future notes do not limit`() {
        assertThat(limitOn(0, pressMs to "simple sport medium 180", pressMs to "a beer", pressMs to null)).isFalse()
        assertThat(limitOn(-1, pressMs to "simple alcohol medium 240")).isFalse()
    }

    @Test
    fun `context off ends the limit`() {
        assertThat(limitOn(2 * hour, pressMs to "simple alcohol medium 240", pressMs + hour to "simple off context")).isFalse()
    }
}

