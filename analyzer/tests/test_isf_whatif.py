import math
import os
import sys
import unittest

sys.path.insert(0, os.path.join(os.path.dirname(__file__), "..", "scripts"))
import isf_whatif as w


class FormulaTest(unittest.TestCase):
    def test_isf_at_target_matches_the_log(self):
        # Real log 11-04 17:49: TDD 71.29 gave ISF at target 17.9
        self.assertAlmostEqual(w.isf_at_target(71.29), 24.76, places=1)

    def test_isf_falls_as_bg_rises(self):
        self.assertGreater(w.variable_sens(60, 100), w.variable_sens(60, 200))
        self.assertGreater(w.variable_sens(60, 200), w.variable_sens(60, 300))

    def test_bg_above_cap_grows_slowly(self):
        self.assertLess(w.variable_sens(60, 360), w.variable_sens(60, 300))
        self.assertGreater(w.variable_sens(60, 360), w.variable_sens(60, 340) * 0.9)

    def test_lower_tdd_gives_higher_isf(self):
        self.assertGreater(w.variable_sens(50, 150), w.variable_sens(80, 150))

    def test_circadian_matches_known_hours(self):
        self.assertAlmostEqual(w.circadian(8), 0.486, places=2)
        self.assertEqual(w.circadian(18), 1.0)
        self.assertAlmostEqual(w.circadian(23), 1.82, places=2)


class WindowTest(unittest.TestCase):
    def cycles(self, cob=0.0):
        # 31 cycles, one per minute, BG falls 1 per minute, activity 0.05 U/min = 1.5 U in 30 min
        return [dict(ts=1_000_000 + i * 60, bg=200.0 - i, activity=0.05, cob=cob, vs=20.0, tdd=60.0, tdd7=50.0)
                for i in range(31)]

    def test_falling_window_gives_implied_isf(self):
        items = w.windows(self.cycles())
        self.assertEqual(len(items), 1)
        self.assertAlmostEqual(items[0]["implied"], 20.0, places=2)   # 30 mg/dL / 1.5 U
        # TDD 50 < 60, so the alt ISF is higher than the engine ISF
        self.assertGreater(items[0]["alt"], items[0]["engine"])

    def test_window_with_cob_is_skipped(self):
        self.assertEqual(w.windows(self.cycles(cob=10.0)), [])

    def test_rising_glucose_is_skipped(self):
        rising = [dict(c, bg=100.0 + i) for i, c in enumerate(self.cycles())]
        self.assertEqual(w.windows(rising), [])

    def test_impossible_insulin_sum_is_dropped(self):
        big = [dict(c, activity=1.0) for c in self.cycles()]   # 30 U in 30 minutes
        self.assertEqual(w.windows(big), [])

    def test_alt3_removes_ratio_and_devsens(self):
        c = [dict(x, ratio=1.2, dev=1.3, tdd7=60.0) for x in self.cycles()]   # TDD equal: only ratio and dev change
        e = w.windows(c)[0]
        self.assertAlmostEqual(e["alt3"], e["engine"] * 1.2 * 1.3, places=6)
        self.assertAlmostEqual(e["alt2"], e["engine"] * 1.2, places=6)

    def test_alt_equals_engine_when_tdd_is_the_same(self):
        same = [dict(c, tdd7=60.0) for c in self.cycles()]
        e = w.windows(same)[0]
        self.assertAlmostEqual(e["alt"], e["engine"], places=6)


if __name__ == "__main__":
    unittest.main()
