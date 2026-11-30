package app.aaps.plugins.aps.openAPSBoost

import app.aaps.core.interfaces.aps.AutosensResult
import app.aaps.core.interfaces.aps.CurrentTemp
import app.aaps.core.interfaces.aps.GlucoseStatus
import app.aaps.core.interfaces.aps.IobTotal
import app.aaps.core.interfaces.aps.MealData
import app.aaps.core.interfaces.aps.OapsProfileBoost
import app.aaps.core.interfaces.profile.ProfileUtil
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import org.mockito.kotlin.mock

/**
 * Golden test for the shared Boost engine (`DetermineBasalBoost.determine_basal`), design R8.
 *
 * Same input must give the same dose. The Simple APS and Boost both sit on this engine. When an
 * upstream merge changes the engine, one of these tests fails and shows it at once.
 *
 * The expected numbers were recorded from the engine on 2026-11-03 (they are NOT proven right, they
 * are frozen). If a test fails after a change you meant to make, check the new numbers, then update
 * the expected values here and say so in the commit message.
 */
class DetermineBasalBoostGoldenTest {

    private val now = 1_800_000_000_000L

    private fun status(bg: Double, delta: Double, shortAvg: Double, longAvg: Double) = object : GlucoseStatus {
        override val glucose = bg
        override val noise = 0.0
        override val delta = delta
        override val shortAvgDelta = shortAvg
        override val longAvgDelta = longAvg
        override val date = now
    }

    private fun profile() = OapsProfileBoost(
        dia = 5.0, min_5m_carbimpact = 8.0, max_iob = 8.0, max_daily_basal = 1.2, max_basal = 5.0,
        min_bg = 80.0, max_bg = 80.0, target_bg = 80.0, carb_ratio = 6.2, sens = 20.0,
        autosens_adjust_targets = false, max_daily_safety_multiplier = 3.0, current_basal_safety_multiplier = 4.0,
        high_temptarget_raises_sensitivity = false, low_temptarget_lowers_sensitivity = false,
        sensitivity_raises_target = false, resistance_lowers_target = false, adv_target_adjustments = false,
        exercise_mode = false, half_basal_exercise_target = 160, maxCOB = 120, skip_neutral_temps = false,
        remainingCarbsCap = 90, enableUAM = true, A52_risk_enable = false, SMBInterval = 3,
        enableSMB_with_COB = true, enableSMB_with_temptarget = true, allowSMB_with_high_temptarget = true,
        enableSMB_always = true, enableSMB_after_carbs = true, maxSMBBasalMinutes = 30, maxUAMSMBBasalMinutes = 30,
        bolus_increment = 0.05, carbsReqThreshold = 1, current_basal = 1.0, temptargetSet = false,
        autosens_max = 1.2, out_units = "mg/dl", lgsThreshold = null, variable_sens = 15.0, insulinDivisor = 55,
        TDD = 40.0, dynISFBgCap = 210.0, dynISFBgCapped = 210.0, sensNormalTarget = 20.0, normalTarget = 99.0,
        dynISFvelocity = 0.5, insulinPeak = 55, boostActive = true, profileSwitch = 100, boost_bolus = 2.5,
        boost_maxIOB = 8.0, Boost_InsulinReq = 50.0, boost_scale = 1.0, boost_percent_scale = 200.0,
        enableBoostPercentScale = false, enableCircadianISF = false, allowBoost_with_high_temptarget = true,
        recentSteps5Minutes = 0, recentSteps15Minutes = 0, recentSteps30Minutes = 0, recentSteps60Minutes = 0,
        recentLowBG = 100.0, recentBrakingProduct = 0.0,
    )

    private fun iob(value: Double) = arrayOf(
        IobTotal(
            time = now, iob = value, activity = value * 0.01, basaliob = 0.0,
            iobWithZeroTemp = IobTotal(time = now, iob = value, activity = value * 0.01, basaliob = 0.0),
        )
    )

    private fun run(
        bg: Double, delta: Double, shortAvg: Double, longAvg: Double, iobU: Double, cob: Double,
    ): String {
        // Every text method of ProfileUtil answers "0.0". The engine uses it only for log text.
        val profileUtil = mock<ProfileUtil>(defaultAnswer = { call ->
            if (call.method.returnType == String::class.java) "0.0" else null
        })
        val rt = DetermineBasalBoost(profileUtil).determine_basal(
            glucose_status = status(bg, delta, shortAvg, longAvg),
            currenttemp = CurrentTemp(duration = 0, rate = 0.0, minutesrunning = null),
            iob_data_array = iob(iobU),
            profile = profile(),
            autosens_data = AutosensResult(),
            meal_data = MealData(carbs = cob, mealCOB = cob, lastCarbTime = if (cob > 0) now - 20 * 60_000L else 0L),
            microBolusAllowed = true,
            currentTime = now,
            flatBGsDetected = false,
        )
        return "units=${rt.units},rate=${rt.rate},duration=${rt.duration},eventualBG=${rt.eventualBG},insulinReq=${rt.insulinReq}"
    }

    @Test
    fun `flat in range with no IOB gives the recorded result`() {
        assertThat(run(110.0, 0.0, 0.0, 0.0, iobU = 0.0, cob = 0.0)).isEqualTo("units=0.5,rate=3.5999999999999996,duration=30,eventualBG=110.0,insulinReq=2.22")
    }

    @Test
    fun `fast rise with announced carbs gives the recorded result`() {
        assertThat(run(180.0, 10.0, 9.0, 6.0, iobU = 1.0, cob = 60.0)).isEqualTo("units=3.2,rate=3.5999999999999996,duration=30,eventualBG=224.0,insulinReq=6.48")
    }

    @Test
    fun `high plateau with high IOB gives the recorded result`() {
        assertThat(run(330.0, 0.0, 0.0, 0.5, iobU = 7.0, cob = 0.0)).isEqualTo("units=0.5,rate=3.0,duration=30,eventualBG=324.0,insulinReq=1.0")
    }

    @Test
    fun `the same input twice gives the same result`() {
        val a = run(180.0, 10.0, 9.0, 6.0, iobU = 1.0, cob = 60.0)
        val b = run(180.0, 10.0, 9.0, 6.0, iobU = 1.0, cob = 60.0)
        assertThat(a).isEqualTo(b)
    }
}
