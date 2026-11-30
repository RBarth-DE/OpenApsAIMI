package app.aaps.plugins.aps.loop

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GlucoseLoopInitiatorTest {

    @Test
    fun `a run from a glucose value is a glucose run`() {
        assertTrue(isGlucoseLoopInitiator("Calculation for InMemoryGlucoseValue(timestamp=1, value=144.0, trendArrow=FLAT)"))
    }

    @Test
    fun `an old text with a cause is still a glucose run`() {
        assertTrue(isGlucoseLoopInitiator("Calculation for something (cause=EventNewBG)"))
    }

    @Test
    fun `the periodic run and other starters are not glucose runs`() {
        assertFalse(isGlucoseLoopInitiator("PeriodicApsMaxSmbFrequency"))
        assertFalse(isGlucoseLoopInitiator("KeepAliveWorker"))
        assertFalse(isGlucoseLoopInitiator(""))
    }
}
