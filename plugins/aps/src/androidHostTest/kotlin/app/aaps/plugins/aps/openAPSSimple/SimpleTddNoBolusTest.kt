package app.aaps.plugins.aps.openAPSSimple

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class SimpleTddNoBolusTest {

    // 7D: 40 U per day, 20 U of it bolus -> 0.833 U/h of bolus. Recent windows have basal 1.5 U per 4 h.
    private fun inputs(
        total4H: Double = 4.0, basal4H: Double = 1.5, basal8to4H: Double = 1.5,
        w8h: Double = 0.0, tdd: Double = 0.0,
    ): SimpleTddNoBolus.Inputs {
        // Boost numbers computed with the same rules, so the test inputs are consistent.
        val bw = if (w8h > 0.0) w8h else (1.4 * total4H + 0.6 * 3.0) * 3.0
        val bt = if (tdd > 0.0) tdd else (bw * 0.33 + 40.0 * 0.34 + 38.0 * 0.33)
        return SimpleTddNoBolus.Inputs(
            tdd7D = 40.0, bolus7D = 20.0, tdd1D = 38.0, total4H = total4H, basal4H = basal4H, basal8to4H = basal8to4H,
            boostW8H = bw, boostTdd = bt, adjustPercent = 100.0, logTerm = 0.57, globalScale = 1.0, ratio = 1.0,
        )
    }

    @Test
    fun `recent windows with the average bolus rate give the same TDD as boost`() {
        // 7D: 36 U per day, 18 U of it bolus -> 0.75 U/h. Window total = 1.5 + 4 x 0.75 = 4.5 U, so w8h = 27 U
        // is exactly 75 % of 36 U and the standard blend applies.
        val w8h = (1.4 * 4.5 + 0.6 * 4.5) * 3.0
        val i = inputs(total4H = 4.5).copy(
            tdd7D = 36.0, bolus7D = 18.0, boostW8H = w8h, boostTdd = w8h * 0.33 + 36.0 * 0.34 + 38.0 * 0.33
        )

        val r = SimpleTddNoBolus.compute(i)!!

        assertThat(r.tddNoBolus).isWithin(1e-9).of(r.boostTdd)
        assertThat(r.isfNoBolus).isWithin(1e-9).of(r.boostIsf)
    }

    @Test
    fun `a meal bolus in the last hours lowers the boost ISF but not the no-bolus ISF`() {
        // The last 4 h hold a 10 U meal bolus: total 12.5 U, basal 1.5 U.
        val r = SimpleTddNoBolus.compute(inputs(total4H = 12.5))!!

        assertThat(r.bolusShare4H).isWithin(1e-9).of(0.88)
        assertThat(r.tddNoBolus).isLessThan(r.boostTdd)
        assertThat(r.isfNoBolus).isGreaterThan(r.boostIsf)
    }

    @Test
    fun `isf follows 1800 over tdd times the log term, scaled and divided by the ratio`() {
        val i = inputs().copy(globalScale = 1.25, ratio = 1.1)

        val r = SimpleTddNoBolus.compute(i)!!

        assertThat(r.boostIsf).isWithin(1e-9).of(1800.0 / (i.boostTdd * 0.57) * 1.25 / 1.1)
    }

    @Test
    fun `the 75 percent rule pulls the 7D value down like boost`() {
        // basal 0.2 U per window: w8h = (1.4 x 1.0333 + 0.6 x 1.0333) x 3 = 6.2 U, far under 75 % of 40 U.
        val i = inputs(basal4H = 0.2, basal8to4H = 0.2)
        val w = (1.4 * (0.2 + 4.0 * 20.0 / 24.0) + 0.6 * (0.2 + 4.0 * 20.0 / 24.0)) * 3.0
        val adjusted7D = w + (w / 40.0) * (40.0 - w)

        val r = SimpleTddNoBolus.compute(i)!!

        assertThat(r.w8hNoBolus).isWithin(1e-9).of(w)
        assertThat(r.tddNoBolus).isWithin(1e-9).of(adjusted7D * 0.34 + 38.0 * 0.33 + w * 0.33)
    }

    @Test
    fun `the adjustment percent is applied`() {
        val a = SimpleTddNoBolus.compute(inputs())!!
        val b = SimpleTddNoBolus.compute(inputs().copy(adjustPercent = 80.0))!!

        assertThat(b.tddNoBolus).isWithin(1e-9).of(a.tddNoBolus * 0.8)
    }

    @Test
    fun `bad numbers give the NA tag and never throw`() {
        assertThat(SimpleTddNoBolus.tag(inputs().copy(bolus7D = Double.NaN))).isEqualTo(SimpleTddNoBolus.NA_TAG)
        assertThat(SimpleTddNoBolus.tag(inputs().copy(tdd7D = 0.0))).isEqualTo(SimpleTddNoBolus.NA_TAG)
        assertThat(SimpleTddNoBolus.tag(inputs().copy(logTerm = 0.0))).isEqualTo(SimpleTddNoBolus.NA_TAG)
    }

    @Test
    fun `the tag has a fixed shape`() {
        val tag = SimpleTddNoBolus.tag(inputs(total4H = 12.5))

        assertThat(tag).matches("""simpleTdd=\d+\.\d,\d+\.\d,\d+\.\d,\d+\.\d,\d+\.\d\d,\d+\.\d\d,\d\.\d\d; """)
    }
}
