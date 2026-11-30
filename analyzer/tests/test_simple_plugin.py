import json
import os
import re
import sys
import unittest

HERE = os.path.dirname(__file__)
ROOT = os.path.join(HERE, "..")
sys.path.insert(0, os.path.join(ROOT, "scripts"))
sys.path.insert(0, os.path.join(ROOT, "backend"))
import generate_simple_data as gen
import simple_shadow as ss

DATA = os.path.join(ROOT, "data")
REASON = ("x simple=p2,IDLE,0.5,1.2,1.0,0.6,1.0,1.0,3,BIG,20,0.4,5.0; simpleFinal=0.100; simpleGated=0.450,MAXSMB; "
          "simpleFlow=CONFIRMED,10,0.000,0,0.000,NA,PRESET,2.0; simpleCtx=ALCOHOL,MEDIUM,100,0.638,0; "
          "simpleBolus=9.00,30,102,0.0,0,95; simpleIsf=25.0,0.05000,5.0,60.0,0.800; ")


def rows(n=3):
    out = []
    for i in range(n):
        r = ss.parse_reason(REASON)
        r["time"] = f"10:{i:02d}"
        r["bg"] = 150.0 - i
        out.append(r)
    return out


class SummaryTest(unittest.TestCase):
    def test_summarize_counts_and_sums(self):
        s = ss.summarize(rows(3))
        self.assertEqual(s["cycles"], 3)
        self.assertAlmostEqual(s["sums"]["would"], 1.8, places=6)
        self.assertAlmostEqual(s["sums"]["gated"], 1.35, places=6)
        self.assertEqual(s["gate_limits"], {"MAXSMB": 3})
        self.assertEqual(s["flow_cycles"], {"CONFIRMED": 3})
        self.assertEqual(s["contexts"]["ALCOHOL"]["cycles"], 3)

    def test_prompt_block_mentions_the_main_facts(self):
        text = ss.prompt_block(ss.summarize(rows(3)))
        self.assertIn("Cycles with Simple tags: 3", text)
        self.assertIn("MAXSMB 3", text)
        self.assertIn("Context ALCOHOL", text)
        self.assertIn("9.00 U", text)
        self.assertIn("NEVER doses", text)

    def test_prompt_block_is_empty_without_tags(self):
        self.assertEqual(ss.prompt_block(ss.summarize([])), "")
        self.assertEqual(ss.prompt_block(None), "")


class ActiveTest(unittest.TestCase):
    ACT = " simpleAct=0.400,1.200,0.480,0.000,0.450,NONE; "

    def test_parse_active_tag(self):
        r = ss.parse_reason(REASON + self.ACT)
        self.assertEqual(r["actEngine"], 0.4)
        self.assertEqual(r["actSent"], 0.45)
        self.assertEqual(r["actLimit"], "NONE")
        self.assertIsNone(ss.parse_reason(REASON)["actSent"])
        self.assertIsNone(ss.parse_reason(REASON + " simpleAct=0.400,NA,0.400,0.000,0.400,BLOCKED:SMBOFF; ")["actScale"])

    def test_active_stats_and_prompt(self):
        rs = []
        for tag in (self.ACT, " simpleAct=0.400,0.800,0.300,0.000,0.300,NONE; ", " simpleAct=0.000,1.000,0.000,1.200,1.200,IOB; ",
                    " simpleAct=0.300,NA,0.300,0.000,0.300,BLOCKED:SMBOFF; "):
            r = ss.parse_reason(REASON + tag)
            r["time"] = "10:00"
            r["bg"] = 120.0
            rs.append(r)
        a = ss.active_stats(rs)
        self.assertEqual((a["cycles"], a["changed"], a["raised"], a["lowered"]), (4, 3, 2, 1))
        self.assertAlmostEqual(a["sent_sum"], 2.25, places=6)
        self.assertAlmostEqual(a["extra_sum"], 1.2, places=6)
        self.assertEqual(a["limits"]["IOB"], 1)
        text = ss.prompt_block(ss.summarize(rs))
        self.assertIn("ACTIVE Simple layer", text)
        self.assertIn("WERE sent", text)

    def test_no_active_line_for_shadow_only_data(self):
        self.assertIsNone(ss.active_stats(rows(3)))
        self.assertNotIn("ACTIVE Simple layer", ss.prompt_block(ss.summarize(rows(3))))


class DataFilesTest(unittest.TestCase):
    def test_files_match_a_fresh_scan(self):
        """If a constant in the Kotlin code changes, the data files must be generated again."""
        fresh = {p["key"]: p["default"] for p in gen.scan()}
        with open(os.path.join(DATA, "simple_parameters.json"), encoding="utf-8") as f:
            stored = {p["key"]: p["default"] for p in json.load(f)["parameters"]}
        self.assertEqual(stored, fresh)

    def test_known_constants_are_read(self):
        fresh = {p["key"]: p["default"] for p in gen.scan()}
        self.assertEqual(fresh["SimpleContext.MIN_FACTOR"], 0.5)
        self.assertEqual(fresh["SimpleContext.MAX_FACTOR"], 1.1)
        self.assertEqual(fresh["SimpleSensLearner.HORIZON_MS"], 30 * 60_000)
        self.assertEqual(fresh["SimplePresetFlow.EXPIRY_MIN"], 75)
        self.assertNotIn("SimpleShadow.VERSION", fresh)

    def test_every_constant_is_off_screen_and_has_no_settings_path(self):
        with open(os.path.join(DATA, "simple_parameters.json"), encoding="utf-8") as f:
            d = json.load(f)
        self.assertGreater(d["total"], 20)
        self.assertEqual(d["with_settings_path"], 0)
        for p in d["parameters"]:
            self.assertFalse(p["ui_available"])
        with open(os.path.join(DATA, "simple_param_lookup.json"), encoding="utf-8") as f:
            lookup = json.load(f)
        self.assertEqual(set(lookup), {p["key"] for p in d["parameters"]})
        self.assertTrue(all(v["ui_available"] is False for v in lookup.values()))

    def test_context_text_claims_match_the_code(self):
        fresh = {p["key"]: p["default"] for p in gen.scan()}
        with open(os.path.join(DATA, "simple_context_for_ai.md"), encoding="utf-8") as f:
            md = f.read()
        self.assertIn(f"never below {fresh['SimpleContext.MIN_FACTOR']:.2f}", md)
        self.assertIn(f"never above {fresh['SimpleContext.MAX_FACTOR']:.2f}", md)
        for text in ("small 20 g", "medium 45 g", "big 80 g", "pizza 70 g"):
            self.assertIn(text, md)

    def test_plugin_is_registered_in_the_backend_and_the_frontend(self):
        with open(os.path.join(ROOT, "backend", "app.py"), encoding="utf-8") as f:
            app = f.read()
        block = re.search(r'"simple": \{(.*?)\n    \}', app, re.S).group(1)
        for key in ("params_file", "context_file", "lookup_file", "context_json"):
            name = re.search(rf'"{key}": "([^"]+)"', block).group(1)
            self.assertTrue(os.path.exists(os.path.join(DATA, name)), name)
        with open(os.path.join(ROOT, "frontend", "index.html"), encoding="utf-8") as f:
            html = f.read()
        self.assertIn('<option value="simple">', html)
        self.assertIn("'simple'", html)
        with open(os.path.join(ROOT, "backend", "Dockerfile"), encoding="utf-8") as f:
            self.assertIn("simple_shadow.py", f.read())


if __name__ == "__main__":
    unittest.main()
