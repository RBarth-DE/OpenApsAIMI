package app.aaps.plugins.aps.openAPSSimple

import java.util.Locale

/**
 * SimpleTddNoBolus - SHADOW ONLY. What would the Boost ISF be if the 4 h and 8 h terms of the TDD blend did not
 * count the boluses (manual boluses and SMBs) of those hours? (Design section 31, option (b) of section 27.)
 *
 * Why: a meal given as insulin only (no carbs entered) makes the recent hours look like a high insulin use.
 * Boost reads that as resistance and lowers the ISF, so the engine doses more after a meal. This object only
 * computes the other number. It changes nothing in Boost.
 *
 * Method. Each of the two recent windows keeps its basal part (basal + temp basal, as the TDD calculator
 * reports it). Its bolus part is replaced by the average bolus rate of the last 7 days (7D bolus / 24 h) times the
 * window length. Then the same blend, the same 75 % rule and the same ISF formula as Boost are used.
 * The `TddCalculator` does not tell manual boluses from SMBs, so both are left out together.
 *
 * Pure object: plain numbers in, a tag out. Never throws.
 */
object SimpleTddNoBolus {

    const val WINDOW_HOURS = 4.0
    const val WEIGHT_4H = 1.4
    const val WEIGHT_8TO4H = 0.6
    const val LOW_8H_SHARE = 0.75
    const val NA_TAG = "simpleTdd=NA; "

    data class Inputs(
        val tdd7D: Double,
        val bolus7D: Double,
        val tdd1D: Double,
        val total4H: Double,
        val basal4H: Double,
        val basal8to4H: Double,
        /** The weighted 8 h value Boost used (4H x 1.4 + 8-4H x 0.6) x 3. */
        val boostW8H: Double,
        /** The final TDD Boost used, after the adjustment factor. */
        val boostTdd: Double,
        /** Adjustment factor in percent (100 = none). */
        val adjustPercent: Double,
        /** ln(normal target / insulin divisor + 1). */
        val logTerm: Double,
        /** 100 / profile percent. */
        val globalScale: Double,
        /** 24H/7D sensitivity ratio Boost divided by (1.0 when not used). */
        val ratio: Double,
    )

    data class Result(
        val boostW8H: Double, val w8hNoBolus: Double,
        val boostTdd: Double, val tddNoBolus: Double,
        val boostIsf: Double, val isfNoBolus: Double,
        val bolusShare4H: Double,
    ) {
        fun tag(): String = String.format(
            Locale.US, "simpleTdd=%.1f,%.1f,%.1f,%.1f,%.2f,%.2f,%.2f; ",
            boostW8H, w8hNoBolus, boostTdd, tddNoBolus, boostIsf, isfNoBolus, bolusShare4H
        )
    }

    fun compute(i: Inputs): Result? {
        val all = listOf(i.tdd7D, i.bolus7D, i.tdd1D, i.total4H, i.basal4H, i.basal8to4H, i.boostW8H, i.boostTdd,
                         i.adjustPercent, i.logTerm, i.globalScale, i.ratio)
        if (all.any { it.isNaN() || it.isInfinite() }) return null
        if (i.tdd7D <= 0.0 || i.logTerm <= 0.0 || i.ratio <= 0.0 || i.boostTdd <= 0.0) return null
        val bolusPerHour = (i.bolus7D / 24.0).coerceAtLeast(0.0)
        val window4 = i.basal4H + WINDOW_HOURS * bolusPerHour
        val window84 = i.basal8to4H + WINDOW_HOURS * bolusPerHour
        val w8h = (WEIGHT_4H * window4 + WEIGHT_8TO4H * window84) * 3.0
        val blended = if (w8h < LOW_8H_SHARE * i.tdd7D) {
            val adjusted7D = w8h + (w8h / i.tdd7D) * (i.tdd7D - w8h)
            adjusted7D * 0.34 + i.tdd1D * 0.33 + w8h * 0.33
        } else {
            w8h * 0.33 + i.tdd7D * 0.34 + i.tdd1D * 0.33
        }
        val tddNew = blended * i.adjustPercent / 100.0
        if (tddNew <= 0.0) return null
        fun isf(tdd: Double) = 1800.0 / (tdd * i.logTerm) * i.globalScale / i.ratio
        val share = if (i.total4H > 0.0) (1.0 - i.basal4H / i.total4H).coerceIn(0.0, 1.0) else 0.0
        return Result(i.boostW8H, w8h, i.boostTdd, tddNew, isf(i.boostTdd), isf(tddNew), share)
    }

    /** The tag, or [NA_TAG] when the numbers are not usable. */
    fun tag(i: Inputs): String = try {
        compute(i)?.tag() ?: NA_TAG
    } catch (t: Throwable) {
        NA_TAG
    }
}
