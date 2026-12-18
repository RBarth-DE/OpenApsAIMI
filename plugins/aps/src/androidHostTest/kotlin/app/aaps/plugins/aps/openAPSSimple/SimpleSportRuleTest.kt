package app.aaps.plugins.aps.openAPSSimple

import app.aaps.plugins.aps.openAPSSimple.SimpleSportRule.Phase
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/**
 * SimpleSportRule:
 *  1. A SPORT context alone gives LEAD_IN (no SMB while the user builds his start glucose with carbs).
 *  2. Real exertion gives EXERT, with or without a context.
 *  3. After the exertion the rule stays on until the context ends. Without a context it stays on for the short tail.
 *  4. An exertion from before the context start does not count as "seen".
 *  5. The tag has a fixed shape.
 */
class SimpleSportRuleTest {

    private val min = 60_000L
    private val now = 1_000_000_000_000L

    @Test
    fun `no context and no exertion is off`() {
        assertThat(SimpleSportRule.phase(null, false, null, now)).isEqualTo(Phase.NONE)
    }

    @Test
    fun `context without exertion is lead-in`() {
        assertThat(SimpleSportRule.phase(now - 30 * min, false, null, now)).isEqualTo(Phase.LEAD_IN)
    }

    @Test
    fun `exertion is exert with or without a context`() {
        assertThat(SimpleSportRule.phase(null, true, now, now)).isEqualTo(Phase.EXERT)
        assertThat(SimpleSportRule.phase(now - 30 * min, true, now, now)).isEqualTo(Phase.EXERT)
    }

    @Test
    fun `after the exertion the tail runs, then the rule is off`() {
        val last = now - 20 * min
        assertThat(SimpleSportRule.phase(null, false, last, now)).isEqualTo(Phase.TAIL)
        assertThat(SimpleSportRule.phase(null, false, now - 31 * min, now)).isEqualTo(Phase.NONE)
    }

    @Test
    fun `with a context the tail lasts until the context ends`() {
        val contextStart = now - 90 * min
        val lastExertion = now - 45 * min
        assertThat(SimpleSportRule.phase(contextStart, false, lastExertion, now)).isEqualTo(Phase.TAIL)
    }

    @Test
    fun `without a context the tail is short and the rule is off after it`() {
        assertThat(SimpleSportRule.phase(null, false, now - 45 * min, now)).isEqualTo(Phase.NONE)
    }

    @Test
    fun `exertion before the context start does not end the lead-in`() {
        val contextStart = now - 10 * min
        val oldExertion = now - 120 * min
        assertThat(SimpleSportRule.phase(contextStart, false, oldExertion, now)).isEqualTo(Phase.LEAD_IN)
    }

    @Test
    fun `tag shows what the engine did and the cap`() {
        assertThat(SimpleSportRule.tag(Phase.EXERT, 0.6, 4.0, 1.3)).isEqualTo("simpleSport=EXERT,0.60,4.00,1.95; ")
        assertThat(SimpleSportRule.tag(Phase.LEAD_IN, null, null, 1.0)).isEqualTo("simpleSport=LEAD_IN,0.00,NA,1.50; ")
        assertThat(SimpleSportRule.tag(Phase.NONE, 0.6, 4.0, 1.3)).isEqualTo("simpleSport=NONE; ")
    }

    // The rule as a limit. Profile basal 0.75 U/h gives a rate cap of 1.125 U/h.

    @Test
    fun `no sport phase changes nothing`() {
        val r = SimpleSportRule.limited(Phase.NONE, 0.7, 3.75, 0.75, 180.0)
        assertThat(r.smbU).isEqualTo(0.7)
        assertThat(r.rate).isEqualTo(3.75)
    }

    @Test
    fun `in every sport phase the SMB goes to zero and the rate is capped`() {
        for (phase in listOf(Phase.LEAD_IN, Phase.EXERT, Phase.TAIL)) {
            val r = SimpleSportRule.limited(phase, 0.7, 3.75, 0.75, 200.0)
            assertThat(r.smbU).isEqualTo(0.0)
            assertThat(r.rate).isWithin(1.0e-9).of(1.125)
        }
    }

    @Test
    fun `glucose above the limit switches the rule off`() {
        val r = SimpleSportRule.limited(Phase.LEAD_IN, 0.7, 3.75, 0.75, 250.1)
        assertThat(r.smbU).isEqualTo(0.7)
        assertThat(r.rate).isEqualTo(3.75)
        // At exactly 250 the rule is still on.
        assertThat(SimpleSportRule.limited(Phase.LEAD_IN, 0.7, null, 0.75, 250.0).smbU).isEqualTo(0.0)
    }

    @Test
    fun `a low rate is never raised`() {
        val r = SimpleSportRule.limited(Phase.EXERT, 0.0, 0.0, 0.75, 120.0)
        assertThat(r.smbU).isEqualTo(0.0)
        assertThat(r.rate).isEqualTo(0.0)
        assertThat(SimpleSportRule.limited(Phase.EXERT, null, 0.5, 0.75, 120.0).rate).isEqualTo(0.5)
    }

    @Test
    fun `a missing SMB or rate stays missing`() {
        val r = SimpleSportRule.limited(Phase.TAIL, null, null, 0.75, 120.0)
        assertThat(r.smbU).isNull()
        assertThat(r.rate).isNull()
    }
}
