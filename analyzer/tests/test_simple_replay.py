import os
import sys
import unittest

sys.path.insert(0, os.path.join(os.path.dirname(__file__), "..", "scripts"))
import simple_replay as sr

# A real reason text from the phone (2026-11-03 10:44), cut to the relevant tags.
REASON = ("Dosing sensitivity: 11.9; ... simple=p2,IDLE,NA,1.500,0.997,NA,1.000,1.956,1,BIG,179,1.000,5.103; "
          "twin=295.7; V6-ACTIVE drove SMB 0.0U; simpleFinal=0.000; simpleGated=0.300,MAXSMB; plateau=0")


class ParseTest(unittest.TestCase):
    def test_all_parts(self):
        r = sr.parse_reason(REASON)
        self.assertEqual(r["state"], "IDLE")
        self.assertIsNone(r["baseline"])
        self.assertEqual(r["uam"], 1.5)
        self.assertEqual(r["preset"], "BIG")
        self.assertEqual(r["minutesSince"], 179.0)
        self.assertEqual(r["presetRemainingU"], 5.103)
        self.assertEqual(r["final"], 0.0)
        self.assertEqual(r["gated"], 0.3)
        self.assertEqual(r["gateLimit"], "MAXSMB")

    def test_flow_tag(self):
        r = sr.parse_reason(REASON + " simpleFlow=CONFIRMED,20,0.000,1,2.500,NA; ")
        self.assertEqual(r["flowStage"], "CONFIRMED")
        self.assertEqual(r["flowOffset"], 20)
        self.assertTrue(r["flowConfirm"])
        self.assertEqual(r["flowBurst"], 2.5)
        self.assertIsNone(r["flowExpiresIn"])
        self.assertIsNone(r["flowMode"])
        r2 = sr.parse_reason(REASON + " simpleFlow=CONFIRMED,0,0.000,0,1.200,NA,PRESET,2.500; ")
        self.assertEqual(r2["flowMode"], "PRESET")
        self.assertEqual(r2["flowHeadroom"], 2.5)
        self.assertEqual(r2["flowBurst"], 1.2)
        self.assertIsNone(sr.parse_reason(REASON)["flowStage"])

    def test_bolus_tag(self):
        r = sr.parse_reason(REASON + " simpleBolus=5.70,24,96,-8.0,1,69; ")
        self.assertEqual(r["bolusU"], 5.7)
        self.assertEqual(r["bolusMinAgo"], 24)
        self.assertEqual(r["bolusBg"], 96.0)
        self.assertTrue(r["bolusFalling"])
        self.assertEqual(r["bolusLowest"], 69.0)
        self.assertIsNone(sr.parse_reason(REASON + " simpleBolus=NONE; ")["bolusU"])
        self.assertIsNone(sr.parse_reason(REASON + " simpleBolus=4.00,20,NA,NA,NA,100; ")["bolusFalling"])

    def test_bolus_summary_one_entry_per_bolus(self):
        rows = []
        for t, ago, low in (("15:12", 5, 90), ("15:30", 23, 69), ("15:50", 43, 69)):
            r = sr.parse_reason(REASON + f" simpleBolus=5.70,{ago},96,-8.0,1,{low}; ")
            r["time"] = t
            rows.append(r)
        items = sr.bolus_summary(rows)
        self.assertEqual(len(items), 1)
        self.assertEqual(items[0]["at"], "15:07")
        self.assertEqual(items[0]["lowest"], 69.0)

    def test_context_tag(self):
        r = sr.parse_reason(REASON + " simpleCtx=SPORT,MEDIUM,50,0.850,0; ")
        self.assertEqual(r["ctxKind"], "SPORT")
        self.assertEqual(r["ctxLevel"], "MEDIUM")
        self.assertEqual(r["ctxMinLeft"], 50)
        self.assertEqual(r["ctxFactor"], 0.85)
        self.assertFalse(r["ctxReverted"])
        self.assertTrue(sr.parse_reason(REASON + " simpleCtx=ALCOHOL,HIGH,10,1.000,1; ")["ctxReverted"])
        self.assertIsNone(sr.parse_reason(REASON + " simpleCtx=NONE; ")["ctxKind"])

    def test_tdd_tag_and_stats(self):
        r = sr.parse_reason(REASON + " simpleTdd=30.1,12.0,33.0,28.0,11.50,13.60,0.88; ")
        self.assertEqual(r["tddIsfBoost"], 11.5)
        self.assertEqual(r["tddIsfNoBolus"], 13.6)
        self.assertEqual(r["tddBolusShare4h"], 0.88)
        t = sr.tdd_stats([r])
        self.assertEqual(t["cycles"], 1)
        self.assertAlmostEqual(t["isf_ratio_median"], 1.183, places=3)
        self.assertIsNone(sr.parse_reason(REASON + " simpleTdd=NA; ")["tddIsfBoost"])
        self.assertIsNone(sr.tdd_stats([sr.parse_reason(REASON)]))

    def test_context_hold_field(self):
        self.assertIsNone(sr.parse_reason(REASON + " simpleCtx=SPORT,MEDIUM,50,0.850,0; ")["ctxHold"] or None)
        self.assertTrue(sr.parse_reason(REASON + " simpleCtx=WORK,MEDIUM,50,0.950,0,1; ")["ctxHold"])
        self.assertFalse(sr.parse_reason(REASON + " simpleCtx=SPORT,LOW,50,0.920,0,0; ")["ctxHold"])

    def test_bolus_summary_merges_the_same_bolus_one_minute_apart(self):
        rows = []
        for t, ago in (("05:20", 3), ("05:25", 7)):   # starts 05:17 and 05:18
            r = sr.parse_reason(REASON + f" simpleBolus=4.50,{ago},134,10.0,0,134; ")
            r["time"] = t
            rows.append(r)
        self.assertEqual(len(sr.bolus_summary(rows)), 1)

    def test_isf_tag(self):
        r = sr.parse_reason(REASON + " simpleIsf=13.57,0.06850,7.174,60.0; ")
        self.assertEqual(r["isfEngine"], 13.57)
        self.assertEqual(r["isfActivity"], 0.0685)
        self.assertEqual(r["isfIob"], 7.174)
        self.assertEqual(r["isfProfile"], 60.0)
        r2 = sr.parse_reason(REASON + " simpleIsf=NA,NA,NA,60.0; ")
        self.assertIsNone(r2["isfEngine"])
        self.assertIsNone(r2["isfActivity"])

    def test_implied_isf_from_falling_glucose(self):
        # 31 cycles, one per minute. Activity 0.05 U/min = 1.5 U in 30 min. Glucose falls 30 mg/dL: implied ISF 20.
        rows = []
        for m in range(0, 31):
            r = sr.parse_reason(REASON + " simpleIsf=15.0,0.05000,5.0,60.0; ")
            r["time"] = f"10:{m:02d}"
            r["bg"] = 200.0 - m
            rows.append(r)
        items = sr.implied_isf(rows)
        self.assertEqual(len(items), 1)
        self.assertAlmostEqual(items[0]["implied"], 20.0, places=3)
        self.assertAlmostEqual(items[0]["engine"], 15.0, places=3)

    def test_isf_tag_with_circadian_factor_is_used_for_the_engine_isf(self):
        r = sr.parse_reason(REASON + " simpleIsf=20.0,0.05000,5.0,60.0,0.500; ")
        self.assertEqual(r["isfCircadian"], 0.5)
        rows = []
        for m in range(0, 31):
            x = sr.parse_reason(REASON + " simpleIsf=20.0,0.05000,5.0,60.0,0.500; ")
            x["time"] = f"08:{m:02d}"
            x["bg"] = 200.0 - m
            rows.append(x)
        self.assertAlmostEqual(sr.implied_isf(rows)[0]["engine"], 10.0, places=3)

    def test_implied_isf_skips_a_gap(self):
        rows = []
        for t in ("10:00", "10:20"):
            r = sr.parse_reason(REASON + " simpleIsf=15.0,0.05000,5.0,60.0; ")
            r["time"] = t
            r["bg"] = 200.0
            rows.append(r)
        self.assertEqual(sr.implied_isf(rows), [])

    def test_old_tag_without_final_and_gated(self):
        r = sr.parse_reason("simple=p2,CONFIRMED,0.450,1.000,1.000,0.450,1.000,1.000,0,NONE,NA,NA,NA; ")
        self.assertEqual(r["baseline"], 0.45)
        self.assertIsNone(r["final"])
        self.assertIsNone(r["gated"])
        self.assertIsNone(r["minutesSince"])

    def test_no_tag_or_short_tag(self):
        self.assertIsNone(sr.parse_reason("nothing here"))
        self.assertIsNone(sr.parse_reason(""))
        self.assertIsNone(sr.parse_reason(None))
        self.assertIsNone(sr.parse_reason("simple=shell0,IDLE,0.5; "))


class VariantTest(unittest.TestCase):
    def row(self):
        return sr.parse_reason("simple=p2,CONFIRMED,0.500,1.500,0.900,0.833,1.0,1.9,5,NONE,NA,NA,NA; ")

    def test_same_as_logged_without_variant(self):
        self.assertAlmostEqual(sr.variant_would(self.row()), 0.5 * 1.5 / 0.9)

    def test_uam_cap_and_no_sens(self):
        self.assertAlmostEqual(sr.variant_would(self.row(), uam_cap=1.2), 0.5 * 1.2 / 0.9)
        self.assertAlmostEqual(sr.variant_would(self.row(), use_sens=False), 0.5 * 1.5)

    def test_no_baseline_gives_none(self):
        r = sr.parse_reason(REASON)
        self.assertIsNone(sr.variant_would(r))


if __name__ == "__main__":
    unittest.main()
