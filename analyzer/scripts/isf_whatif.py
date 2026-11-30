#!/usr/bin/env python3
"""
ISF what-if for Boost / Boost V6 logs (read only).

Question: does the engine ISF fit the glucose better when the TDD uses the 7-day value instead of the
blend that counts the last 4 h and 8 h (see docs/SIMPLE_APS_DESIGN.md, section 26)?

It reads plain AAPS log files (no Simple tags needed). Per 30-minute window with FALLING glucose and no COB it prints:
  implied  = -(glucose change) / (insulin that acted)        (insulin = sum of IOB "activity" x minutes)
  engine   = variable_sens of the log x circadian factor      (what the dose math used)
  alt      = the same formula with TDD = 7-day TDD            (all other factors kept as in the log)
and a summary of the error (mean of |ln(model / implied)|, lower is better).

Formula (OpenAPSBoostPlugin.calculateBoostIsf):
  ISF at target = 1800 / (TDD x ln(normalTarget/divisor + 1))
  variable_sens = ISF at target x (1 - (1 - scaler) x velocity),  scaler = ln(normalTarget/divisor + 1) / ln(bg_capped/divisor + 1)
  bg_capped = bg if bg <= 300 else 300 + (bg - 300)/3
Three factors lower the engine ISF, all from the log:
  1. the TDD blend (this is what "alt" changes),
  2. "Sens ratio" = 24h TDD / 7d TDD (clamped, divides the ISF),
  3. "DeviationSens ratio" (observed vs expected glucose over 8 h, divides the ISF).
The model is: formula(TDD, bg) / ratio / devsens. The log value is compared with it (check line). Variants:
  alt1 = TDD = 7-day TDD                       (ratio and devsens as logged)
  alt2 = alt1 and ratio = 1
  alt3 = alt2 and devsens = 1                  (only the 7-day TDD formula)
Windows with an impossible insulin sum (a stale "activity" value) are dropped.
"""
import argparse
import datetime
import glob
import math
import re
import sys

DIVISOR = 56.0
NORMAL_TARGET = 99.0
VELOCITY = 0.7
BG_CAP = 300.0


def isf_at_target(tdd, normal_target=NORMAL_TARGET, divisor=DIVISOR):
    return 1800.0 / (tdd * math.log(normal_target / divisor + 1.0))


def variable_sens(tdd, bg, normal_target=NORMAL_TARGET, divisor=DIVISOR, velocity=VELOCITY, bg_cap=BG_CAP):
    capped = bg if bg <= bg_cap else bg_cap + (bg - bg_cap) / 3.0
    scaler = math.log(normal_target / divisor + 1.0) / math.log(capped / divisor + 1.0)
    return isf_at_target(tdd, normal_target, divisor) * (1.0 - (1.0 - scaler) * velocity)


def circadian(hour):
    """Same cubic blocks as DetermineBasalBoost.getCircadianSensitivity."""
    n = float(hour)
    if 0 <= n < 2:
        k = max(n, 0.5)
        return 0.09130 * k ** 3 - 0.33261 * k ** 2 + 1.4
    if 2 <= n < 3:
        return 0.0869 * n ** 3 - 0.05217 * n ** 2 - 0.23478 * n + 0.8
    if 3 <= n < 8:
        return 0.0007 * n ** 3 - 0.000730 * n ** 2 - 0.0007826 * n + 0.6
    if 8 <= n < 11:
        return 0.001244 * n ** 3 - 0.007619 * n ** 2 - 0.007826 * n + 0.4
    if 11 <= n < 15:
        return 0.00078 * n ** 3 - 0.00272 * n ** 2 - 0.07619 * n + 0.8
    if 15 <= n <= 22:
        return 1.0
    return 0.000125 * n ** 3 - 0.0015 * n ** 2 - 0.0045 * n + 1.2


def read_cycles(paths):
    """One entry per 5-minute bucket: time (epoch s), bg, activity, cob, variable_sens, tdd, tdd7."""
    cycles = {}
    cur = {}
    for path in paths:
        for line in open(path, errors="replace"):
            m = re.search(r"TDD data: 7D=([\d.]+)", line)
            if m:
                cur["tdd7"] = float(m.group(1))
            m = re.search(r"Sens ratio: ([\d.]+) \(24H/7D", line)
            if m:
                cur["ratio"] = float(m.group(1))
            m = re.search(r"DeviationSens: ratio=([\d,.]+)", line)
            if m:
                cur["dev"] = float(m.group(1).replace(",", "."))
            m = re.search(r"IOB data:\s+IobTotal\(time=\d+, iob=[-\d.]+, activity=([-\d.]+)", line)
            if m:
                cur["activity"] = float(m.group(1))
            m = re.search(r"Meal data:\s+MealData\(carbs=([\d.]+), mealCOB=([\d.]+)", line)
            if m:
                cur["cob"] = float(m.group(2))
                cur["carbs"] = float(m.group(1))
            if "Profile:            OapsProfileBoost" in line:
                v = re.search(r"variable_sens=([\d.]+)", line)
                t = re.search(r", TDD=([\d.]+)", line)
                if v and t:
                    cur["vs"] = float(v.group(1))
                    cur["tdd"] = float(t.group(1))
            if "Result: RT(" in line and "runEngine" in line:
                m = re.search(r"timestamp=(\d+).*?, bg=([\d.]+)", line)
                need = ("activity", "vs", "tdd", "tdd7", "cob")
                if m and all(k in cur for k in need):
                    ts = int(m.group(1)) // 1000
                    cycles[ts // 300] = dict(ts=ts, bg=float(m.group(2)), ratio=cur.get("ratio", 1.0),
                                             dev=cur.get("dev", 1.0), **{k: cur[k] for k in need})
    return [cycles[k] for k in sorted(cycles)]


def windows(cycles, tz_hours=1, step_min=30, min_units=0.5, max_units=6.0, min_fall=10.0):
    """Falling windows with no COB. Gaps over 10 minutes end a window."""
    out = []
    i = 0
    while i < len(cycles):
        j = i
        units = 0.0
        ok = True
        while j + 1 < len(cycles):
            dt_min = (cycles[j + 1]["ts"] - cycles[j]["ts"]) / 60.0
            if dt_min <= 0 or dt_min > 10:
                ok = False
                break
            units += cycles[j]["activity"] * dt_min
            j += 1
            if (cycles[j]["ts"] - cycles[i]["ts"]) / 60.0 >= step_min:
                break
        span = (cycles[j]["ts"] - cycles[i]["ts"]) / 60.0
        if ok and span >= step_min - 1:
            seg = cycles[i:j + 1]
            d_bg = seg[-1]["bg"] - seg[0]["bg"]
            if min_units <= units <= max_units and d_bg <= -min_fall and all(c["cob"] == 0 for c in seg):
                eng, alt1, alt2, alt3, chk = [], [], [], [], []
                for c in seg:
                    hour = datetime.datetime.fromtimestamp(c["ts"], datetime.timezone(datetime.timedelta(hours=tz_hours))).hour
                    circ = circadian(hour)
                    ratio = c.get("ratio", 1.0) or 1.0
                    dev = c.get("dev", 1.0) or 1.0
                    model = variable_sens(c["tdd"], c["bg"]) / ratio / dev
                    chk.append(c["vs"] / model if model > 0 else 1.0)
                    # The log value is the truth for the engine. The variants scale it by the change of each factor.
                    base = c["vs"] * circ
                    k_tdd = variable_sens(c["tdd7"], c["bg"]) / variable_sens(c["tdd"], c["bg"])
                    eng.append(base)
                    alt1.append(base * k_tdd)
                    alt2.append(base * k_tdd * ratio)
                    alt3.append(base * k_tdd * ratio * dev)
                out.append(dict(
                    start=datetime.datetime.fromtimestamp(seg[0]["ts"], datetime.timezone(datetime.timedelta(hours=tz_hours))),
                    bg0=seg[0]["bg"], bg1=seg[-1]["bg"], units=units, implied=-d_bg / units,
                    engine=sum(eng) / len(eng), alt=sum(alt1) / len(alt1), alt2=sum(alt2) / len(alt2),
                    alt3=sum(alt3) / len(alt3), check=sum(chk) / len(chk),
                    tdd=seg[0]["tdd"], tdd7=seg[0]["tdd7"], ratio=seg[0].get("ratio", 1.0), dev=seg[0].get("dev", 1.0)))
            i = j if j > i else i + 1
        else:
            i += 1
    return out


def error(items, key):
    return sum(abs(math.log(e[key] / e["implied"])) for e in items) / len(items)


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--log", nargs="+", required=True, help="AAPS log files (any order)")
    ap.add_argument("--tz", type=float, default=1.0, help="hours from UTC for the circadian hour (default 1 = CET)")
    ap.add_argument("--min-fall", type=float, default=10.0, help="smallest fall in mg/dL for a window")
    a = ap.parse_args(argv)
    paths = [p for pattern in a.log for p in (glob.glob(pattern) or [pattern])]
    cycles = read_cycles(paths)
    items = windows(cycles, tz_hours=int(a.tz), min_fall=a.min_fall)
    if not items:
        print("No falling windows with COB 0 found.")
        return 1
    print("start        bg          insulin  TDD   7D  ratio dev | implied  engine  alt1   alt2   alt3  (model check)")
    for e in items:
        print(f"{e['start']:%m-%d %H:%M}  {e['bg0']:4.0f}->{e['bg1']:4.0f}  {e['units']:5.2f}U  {e['tdd']:5.1f} {e['tdd7']:5.1f}  "
              f"{e['ratio']:4.2f} {e['dev']:4.2f} | {e['implied']:6.1f}  {e['engine']:6.1f} {e['alt']:6.1f} {e['alt2']:6.1f} {e['alt3']:6.1f}   ({e['check']:.2f})")
    print(f"\nwindows: {len(items)}   (model check = log value / model, 1.00 = the model reproduces the log)")
    print("mean |ln(model/implied)|, 0 = perfect, 0.69 = factor 2 off:")
    for key, name in (("engine", "engine (log)"), ("alt", "alt1 TDD=7D"), ("alt2", "alt2 + ratio=1"), ("alt3", "alt3 + devsens=1")):
        low = sum(1 for e in items if e[key] < e["implied"])
        print(f"  {name:<18} {error(items, key):.3f}   too low in {low} of {len(items)}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
