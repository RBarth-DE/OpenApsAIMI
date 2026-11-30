#!/usr/bin/env python3
"""
Offline replay for the Simple APS shadow tags (design R6, step 3c).

Input (one of):
  --log FILE [FILE ...]   AAPS log files (AndroidAPS.log and the unzipped rotated ones)
  --ns URL [--token T] --hours N   Nightscout devicestatus (reads openaps.suggested.reason)

The plugin writes its shadow result as tags inside the APS `reason` text. AAPS uploads the reason
to Nightscout in the devicestatus (openaps.suggested.reason), so NO extra Nightscout field is needed.
The tag names are the contract (see docs/SIMPLE_APS_DESIGN.md, section 13):

  simple=p2,<state>,<baseline>,<uam>,<sens>,<would>,<accelF>,<duraF>,<samples>,
         <preset>,<minutesSince>,<dueShare>,<presetRemainingU>;
  simpleFinal=<engine dose after override and caps>;
  simpleGated=<would after gates>,<limit>;
  simpleFlow=<stage>,<offset>,<miniU>,<confirmNow 0/1>,<burstU>,<expiresInMin>[,<mode>,<headroomU>];
  simpleCtx=<SPORT|WORK|ILLNESS|STRESS|ALCOHOL>,<LOW|MEDIUM|HIGH>,<minutesLeft>,<factor>,<reverted 0/1>,<hold 0/1>;  (or NONE / NA)
  simpleTdd=<W8H>,<W8H no bolus>,<TDD>,<TDD no bolus>,<ISF at target>,<ISF at target no bolus>,<bolus share of last 4h>;  (or NA)
  simpleIsf=<engineIsf before circadian>,<activityUPerMin>,<iob>,<profileIsf>[,<circadianFactor>];  (or NA parts)
  simpleAct=<engineU>,<scale|NA>,<scaledU>,<extraU>,<sentU>,<limit>;  (ONLY with the plugin Simple: what the active layer sent)
  simpleBolus=<U>,<minutesAgo>,<bgAtBolus>,<deltaAtBolus>,<falling 0/1/NA>,<lowestBgSince>;  (or NONE / NA)

Output: a table per cycle, and a summary. Variants (--uam-cap, --no-sens) recompute the would-dose
from the logged parts, so a change can be judged on past days without a new build.
Read only. It never writes to Nightscout or to the phone.
"""
import argparse
import json
import os
import re
import sys
import urllib.parse
import urllib.request

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "backend"))
from simple_shadow import (TAG, FINAL, FLOW, BOLUS, CTX, ISF, GATED, num, parse_reason, variant_would,  # noqa: E402,F401
                           bolus_summary, implied_isf, context_stats, active_stats, tdd_stats, ACT)



LOG_TIME = re.compile(r"^(\d\d:\d\d:\d\d)")


def rows_from_logs(paths):
    rows = {}
    for path in paths:
        for line in open(path, errors="replace"):
            if "Result: RT(" not in line:
                continue
            row = parse_reason(line)
            t = LOG_TIME.match(line)
            if not row or not t:
                continue
            bg = re.search(r"bg=([\d.]+)", line)
            row["time"] = t.group(1)[:5]
            row["bg"] = float(bg.group(1)) if bg else None
            rows[row["time"]] = row
    return [rows[k] for k in sorted(rows)]


def rows_from_nightscout(url, token, hours):
    import datetime
    since = (datetime.datetime.utcnow() - datetime.timedelta(hours=hours)).strftime("%Y-%m-%dT%H:%M:%SZ")
    q = {"find[created_at][$gte]": since, "count": 100000}
    if token:
        q["token"] = token
    with urllib.request.urlopen(url.rstrip("/") + "/api/v1/devicestatus.json?" + urllib.parse.urlencode(q)) as r:
        data = json.load(r)
    rows = []
    for ds in data:
        sug = (ds.get("openaps") or {}).get("suggested") or {}
        row = parse_reason(sug.get("reason", ""))
        if row:
            row["time"] = ds.get("created_at", "")[11:16]
            row["bg"] = sug.get("bg")
            rows.append(row)
    return sorted(rows, key=lambda r: r["time"])


def fmt(v, spec="{:.2f}"):
    return "NA" if v is None else spec.format(v)


def print_bolus_summary(rows):
    items = bolus_summary(rows)
    if not items:
        return
    print("\nManual boluses (U, time, glucose at bolus, delta, falling?, lowest glucose since):")
    for e in items:
        fall = "NA" if e["falling"] is None else ("FALLING" if e["falling"] else "not falling")
        print(f"  {e['units']:.2f} U at {e['at']}  bg {fmt(e['bg'], '{:.0f}')}  delta {fmt(e['delta'], '{:+.1f}')}  "
              f"{fall}  lowest {fmt(e['lowest'], '{:.0f}')}")


def print_active_summary(rows):
    a = active_stats(rows)
    if not a:
        return
    print("\nACTIVE Simple layer (plugin Simple, these doses were sent):")
    print(f"  {a['cycles']} cycles with a decision, dose changed in {a['changed']} (raised {a['raised']}, lowered {a['lowered']})")
    print(f"  engine {a['engine_sum']} U -> sent {a['sent_sum']} U, preset extras (mini + burst) {a['extra_sum']} U")
    print("  limits: " + ", ".join(f"{k} {v}" for k, v in sorted(a["limits"].items())))


def print_context_summary(rows):
    """How many cycles each context was active, the lowest factor, and how often it was dropped (reverted)."""
    stats = context_stats(rows)
    if not stats:
        return
    print("\nContexts (cycles, lowest factor, cycles dropped to 1.0 because of a rising high):")
    for kind, e in stats.items():
        print(f"  {kind:<8} {e['cycles']:>4} cycles  lowest {e['lowest']:.3f}  dropped {e['reverted']}  hold {e['hold']}")


def print_tdd_summary(rows):
    t = tdd_stats(rows)
    if not t:
        return
    print(f"\nISF if the 4 h/8 h TDD terms had no boluses ({t['cycles']} cycles; shadow, Boost does not use it):")
    print(f"  ISF at target: Boost {t['isf_boost_mean']}  without boluses {t['isf_no_bolus_mean']}  "
          f"ratio median {t['isf_ratio_median']} max {t['isf_ratio_max']}  bolus share of last 4 h {t['bolus_share_4h_mean']}")


def print_isf_check(rows):
    items = implied_isf(rows)
    if not items:
        return
    print("\nISF check per 30 min (implied ISF is valid only when the glucose FALLS and no carbs act):")
    for e in items:
        imp = "NA" if e["implied"] is None else f"{e['implied']:6.1f}"
        mark = "  <- usable" if e["implied"] is not None and e["dBg"] < 0 else ""
        print(f"  {e['time']} bg {e['bg0']:.0f}->{e['bg1']:.0f} ({e['dBg']:+.0f})  insulin {e['units']:.2f} U  "
              f"implied {imp}  engine {e['engine']:.1f}{mark}")


def report(rows, uam_cap, use_sens):
    print("time   bg   state       baseline  would  variant  gated(limit)   final  preset min  flow(mini/burst)")
    tot = {"baseline": 0.0, "would": 0.0, "variant": 0.0, "gated": 0.0, "final": 0.0}
    for r in rows:
        var = variant_would(r, uam_cap, use_sens)
        print(f"{r['time']} {fmt(r.get('bg'), '{:4.0f}'):>4} {r['state']:<11} {fmt(r['baseline']):>7} "
              f"{fmt(r['would']):>6} {fmt(var):>7}  {fmt(r['gated'])+'('+str(r['gateLimit'])+')':<14} "
              f"{fmt(r['final']):>5}  {r['preset']:<6} {fmt(r['minutesSince'], '{:.0f}'):>3}  "
              f"{r['flowStage'] or 'NA'}({fmt(r['flowMini'])}/{fmt(r['flowBurst'])})")
        for key, val in (("baseline", r["baseline"]), ("would", r["would"]), ("variant", var),
                         ("gated", r["gated"]), ("final", r["final"])):
            if val:
                tot[key] += val
    print_bolus_summary(rows)
    print_context_summary(rows)
    print_tdd_summary(rows)
    print_active_summary(rows)
    print_isf_check(rows)
    print("\nSum of doses over all cycles (U). These are per-cycle dose requests, not a delivery log:")
    for k, v in tot.items():
        print(f"  {k:<9} {v:.2f}")


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--log", nargs="+")
    ap.add_argument("--ns")
    ap.add_argument("--token")
    ap.add_argument("--hours", type=int, default=24)
    ap.add_argument("--uam-cap", type=float, help="variant: cap the UAM multiplier at this value")
    ap.add_argument("--no-sens", action="store_true", help="variant: ignore the learned sensitivity")
    a = ap.parse_args(argv)
    if a.log:
        rows = rows_from_logs(a.log)
    elif a.ns:
        rows = rows_from_nightscout(a.ns, a.token, a.hours)
    else:
        ap.error("give --log or --ns")
    if not rows:
        print("No simple= tags found.")
        return 1
    report(rows, a.uam_cap, not a.no_sens)
    return 0


if __name__ == "__main__":
    sys.exit(main())
