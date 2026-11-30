#!/usr/bin/env python3
"""
Settings paths for the plugin `simple`: there are none.

Simple has no preference screen. It is controlled by Care Portal notes and by the Simple sheet (dashboard tile or bolus wizard),
not by settings. The file is written so that the plugin has the same set of files as the others, and so a future setting
shows up in the same place.

Usage:  python3 scripts/generate_simple_settings_paths.py     ->  data/simple_settings_paths.json
"""
import json
import subprocess
from datetime import datetime, timezone
from pathlib import Path

SCRIPT_DIR = Path(__file__).resolve().parent
OUT = SCRIPT_DIR.parent / "data" / "simple_settings_paths.json"
REPO_ROOT = SCRIPT_DIR.parent.parent


def main():
    try:
        commit = subprocess.run(["git", "rev-parse", "HEAD"], cwd=REPO_ROOT, capture_output=True, text=True, check=True).stdout.strip()
    except Exception:
        commit = "unknown"
    OUT.write_text(json.dumps({"generated_at": datetime.now(timezone.utc).isoformat(), "source_commit": commit}, indent=1), encoding="utf-8")
    print(f"wrote {OUT.name} (no settings paths)")


if __name__ == "__main__":
    main()
