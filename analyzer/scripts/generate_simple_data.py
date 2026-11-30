#!/usr/bin/env python3
"""
Generate the Analyzer data files for the plugin `simple` from the Kotlin source.

Simple has NO settings of its own (it is a shadow on the Boost engine), so its "parameters" are the constants in
plugins/aps/.../openAPSSimple/*.kt: starting values that live in code. They are listed as OFF-SCREEN, so the AI knows
them but never proposes to change them.

Usage (from the repo root or from analyzer/scripts):
    python3 scripts/generate_simple_data.py

Output (analyzer/data/):
    simple_parameters.json, simple_param_lookup.json, simple_context_compact.txt, simple_context_for_ai.json
Input by hand: analyzer/data/simple_context_for_ai.md
"""
import json
import re
import subprocess
import sys
from datetime import datetime, timezone
from pathlib import Path

SCRIPT_DIR = Path(__file__).resolve().parent
DATA_DIR = SCRIPT_DIR.parent / "data"
REPO_ROOT = SCRIPT_DIR.parent.parent
SRC_DIR = REPO_ROOT / "plugins" / "aps" / "src" / "androidMain" / "kotlin" / "app" / "aaps" / "plugins" / "aps" / "openAPSSimple"

CONST = re.compile(
    r"^[ \t]*(?:private |internal )?const val (?P<name>[A-Z][A-Z0-9_]*)(?:: *\w+)? *= *(?P<expr>[-+\d_.L]+(?: *\* *[-+\d_.L]+)*)[ \t]*$",
    re.M,
)

# Feature groups: file -> group. The text is short on purpose.
GROUPS = {
    "SimpleSensLearner": ("learner", "Sensitivity learner",
                          "A slow, clamped multiplier (0.8-1.2) learned from the 30-minute prediction error in quiet cycles. Shadow only."),
    "SimpleUamBoost": ("uam", "UAM boost",
                       "Bounded dose multiplier from glucose acceleration and plateau time (taken from AutoISF ideas). Shadow only."),
    "SimpleMealPlan": ("meal_plan", "Meal presets",
                       "Care Portal note 'simple small|medium|big|pizza [minutes]'. A preset gives carbs and absorption shape, not insulin."),
    "SimplePresetFlow": ("preset_flow", "Preset flow v2",
                         "Arm, mini pre-bolus, fast confirm + burst, expiry. In ENTERED mode (carbs entered) it only follows. Shadow only."),
    "SimpleContext": ("context", "User context",
                      "Care Portal note 'simple sport|ill|stress|alcohol [low|medium|high] [minutes]' gives one bounded dose factor (0.50-1.10)."),
    "SimpleManualBolus": ("manual_bolus", "Manual bolus watch",
                          "Log helper: manual bolus at a falling glucose and the lowest glucose afterwards."),
    "SimpleShadow": ("gates", "Gates and tags",
                     "Max SMB, IOB room, pump step, and the tags written into the APS reason text."),
    "SimpleAnnounce": ("announce", "Input sheet notes", "Note text written by the dashboard sheet, and the cancel note 'simple off'."),
}


def eval_expr(expr):
    """Evaluate '30L * 60_000L' style constants. Only numbers and '*' are allowed by the regex."""
    value = 1.0
    for part in expr.split("*"):
        value *= float(part.strip().replace("_", "").rstrip("Ll"))
    return int(value) if float(value).is_integer() and "." not in expr else value


def unit_of(name):
    for suffix, unit in (("_MS", "ms"), ("_MIN", "min"), ("_MGDL", "mg/dL"), ("_U", "U"), ("_SHARE", "share (0-1)")):
        if name.endswith(suffix):
            return unit
    return ""


def doc_before(text, pos):
    """The KDoc or // comment right above a constant, as one line."""
    head = text[:pos].rstrip("\n")
    lines = head.split("\n")
    out = []
    i = len(lines) - 1
    if i >= 0 and lines[i].strip().endswith("*/"):
        while i >= 0:
            out.append(lines[i])
            if lines[i].strip().startswith("/**") or lines[i].strip().startswith("/*"):
                break
            i -= 1
    else:
        while i >= 0 and lines[i].strip().startswith("//"):
            out.append(lines[i])
            i -= 1
    cleaned = []
    for line in reversed(out):
        line = line.strip().lstrip("/").lstrip("*").strip().rstrip("*/").strip()
        if line:
            cleaned.append(line)
    return " ".join(cleaned)


def scan():
    params = []
    for path in sorted(SRC_DIR.glob("*.kt")):
        text = path.read_text(encoding="utf-8")
        cls = path.stem
        group = GROUPS.get(cls, ("other", cls, ""))[0]
        for m in CONST.finditer(text):
            name = m.group("name")
            if name in ("VERSION", "STATE_VERSION", "NONE_TAG"):
                continue
            value = eval_expr(m.group("expr"))
            doc = doc_before(text, m.start())
            params.append({
                "key": f"{cls}.{name}",
                "name": name,
                "type": "Int" if isinstance(value, int) else "Double",
                "default": value,
                "unit": unit_of(name),
                "min": None,
                "max": None,
                "used_in": [{"file": path.name, "function": cls}],
                "orphaned": False,
                "negative_gate_key": None,
                "negative_gate_note": None,
                "logic_summary": doc or f"Constant {name} in {cls}.",
                "impact": "low",
                "group_id": group,
                "ui_available": False,
            })
    return params


def commit():
    try:
        return subprocess.run(["git", "rev-parse", "HEAD"], cwd=REPO_ROOT, capture_output=True, text=True, check=True).stdout.strip()
    except Exception:
        return "unknown"


def main():
    if not SRC_DIR.exists():
        print(f"Source folder not found: {SRC_DIR}", file=sys.stderr)
        return 1
    params = scan()
    now = datetime.now(timezone.utc).isoformat()
    by_group = {}
    for p in params:
        by_group.setdefault(p["group_id"], []).append(p["key"])
    feature_groups = []
    for cls, (gid, name, desc) in GROUPS.items():
        keys = by_group.get(gid, [])
        feature_groups.append({
            "id": gid, "name": name, "description": desc, "gate_key": None,
            "param_count": len(keys), "key_params": keys[:8],
        })
    md = (DATA_DIR / "simple_context_for_ai.md")
    overview = md.read_text(encoding="utf-8") if md.exists() else ""

    (DATA_DIR / "simple_parameters.json").write_text(json.dumps({
        "version": 1, "plugin": "simple", "source_commit": commit(), "generated_at": now,
        "total": len(params), "active": len(params), "orphaned": 0, "with_used_in": len(params),
        "with_negative_gate": 0, "with_settings_path": 0,
        "parameters": params, "feature_groups": feature_groups,
    }, indent=1, ensure_ascii=False), encoding="utf-8")

    (DATA_DIR / "simple_param_lookup.json").write_text(json.dumps({
        p["key"]: {"summary": p["logic_summary"], "effect_high": "", "effect_low": "", "ui_available": False}
        for p in params
    }, indent=1, ensure_ascii=False), encoding="utf-8")

    compact = ["SIMPLE Plugin Algorithm Context", "=" * 40, "", overview.strip(), "", "## Feature Groups", ""]
    for fg in feature_groups:
        compact.append(f"### {fg['name']}")
        compact.append(fg["description"])
        if fg["key_params"]:
            compact.append("Constants (in code, NOT user settings): " + ", ".join(k.split(".", 1)[1] for k in fg["key_params"]))
        compact.append("")
    (DATA_DIR / "simple_context_compact.txt").write_text("\n".join(compact), encoding="utf-8")

    (DATA_DIR / "simple_context_for_ai.json").write_text(json.dumps({
        "plugin": "simple",
        "algorithm_overview": overview,
        "feature_groups": feature_groups,
        "parameter_summaries": {p["key"]: p["logic_summary"] for p in params},
        "tuning_guidelines": [
            "Simple has no settings. Do not propose to change a Simple constant.",
            "Use the shadow data to describe what Simple would have done and to point at patterns (manual bolus at a falling glucose, ISF gap).",
        ],
    }, indent=1, ensure_ascii=False), encoding="utf-8")
    print(f"simple: {len(params)} constants, {len(feature_groups)} groups")
    return 0


if __name__ == "__main__":
    sys.exit(main())
