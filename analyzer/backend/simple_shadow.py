"""
Simple APS shadow tags: parsing and summaries (pure functions, no I/O).

Used by the backend (`/api/ai-analysis` for the plugin `simple`) and by `scripts/simple_replay.py`.
The tag names are the contract, see docs/SIMPLE_APS_DESIGN.md. The plugin writes them into the APS `reason` text,
and AAPS uploads that text to Nightscout (devicestatus `openaps.suggested.reason`), so no extra Nightscout field exists.
"""
import re

TAG = re.compile(r"simple=(p\d+),([^;]*);")
FINAL = re.compile(r"simpleFinal=([^;]*);")
FLOW = re.compile(r"simpleFlow=([A-Z]+),(\d+),([^,]*),([01]),([^,]*),([^,;]*)(?:,([A-Z]+),([^;]*))?;")
BOLUS = re.compile(r"simpleBolus=([\d.]+),(\d+),([^,]*),([^,]*),(0|1|NA),([^;,]*);")
CTX = re.compile(r"simpleCtx=([A-Z]+),([A-Z]+),(-?\d+),([\d.]+),(0|1)(?:,(0|1))?;")
TDD = re.compile(r"simpleTdd=([\d.]+),([\d.]+),([\d.]+),([\d.]+),([\d.]+),([\d.]+),([\d.]+);")
ISF = re.compile(r"simpleIsf=([^,;]*),([^,;]*),([^,;]*),([^,;]*)(?:,([^,;]*))?;")
ACT = re.compile(r"simpleAct=([\d.]+),([^,]*),([\d.]+),([\d.]+),([\d.]+),([^;]*);")
GATED = re.compile(r"simpleGated=([^,;]*),([^;]*);")


def num(text):
    """A tag number: 'NA' or a bad text gives None."""
    try:
        return float(text)
    except (TypeError, ValueError):
        return None


def parse_reason(reason):
    """Returns a dict with the shadow values of one cycle, or None if there is no simple= tag."""
    m = TAG.search(reason or "")
    if not m:
        return None
    f = m.group(2).split(",")
    if len(f) < 12:          # older tag versions have fewer fields
        return None
    row = {
        "version": m.group(1), "state": f[0], "baseline": num(f[1]), "uam": num(f[2]),
        "sens": num(f[3]), "would": num(f[4]), "accelF": num(f[5]), "duraF": num(f[6]),
        "samples": int(num(f[7]) or 0), "preset": f[8], "minutesSince": num(f[9]),
        "dueShare": num(f[10]), "presetRemainingU": num(f[11]),
        "final": None, "gated": None, "gateLimit": None,
        "flowStage": None, "flowOffset": None, "flowMini": None, "flowConfirm": None,
        "flowBurst": None, "flowExpiresIn": None, "flowMode": None, "flowHeadroom": None,
        "bolusU": None, "bolusMinAgo": None, "bolusBg": None, "bolusDelta": None,
        "bolusFalling": None, "bolusLowest": None,
        "isfEngine": None, "isfActivity": None, "isfIob": None, "isfProfile": None, "isfCircadian": None,
        "tddW8h": None, "tddW8hNoBolus": None, "tddBoost": None, "tddNoBolus": None,
        "tddIsfBoost": None, "tddIsfNoBolus": None, "tddBolusShare4h": None,
        "actEngine": None, "actScale": None, "actScaled": None, "actExtra": None, "actSent": None, "actLimit": None,
        "ctxKind": None, "ctxLevel": None, "ctxMinLeft": None, "ctxFactor": None, "ctxReverted": None, "ctxHold": None,
    }
    im = ISF.search(reason)
    if im:
        row.update(isfEngine=num(im.group(1)), isfActivity=num(im.group(2)),
                   isfIob=num(im.group(3)), isfProfile=num(im.group(4)), isfCircadian=num(im.group(5)))
    tm = TDD.search(reason)
    if tm:
        row.update(tddW8h=num(tm.group(1)), tddW8hNoBolus=num(tm.group(2)), tddBoost=num(tm.group(3)),
                   tddNoBolus=num(tm.group(4)), tddIsfBoost=num(tm.group(5)), tddIsfNoBolus=num(tm.group(6)),
                   tddBolusShare4h=num(tm.group(7)))
    am = ACT.search(reason)
    if am:
        row.update(actEngine=num(am.group(1)), actScale=num(am.group(2)), actScaled=num(am.group(3)),
                   actExtra=num(am.group(4)), actSent=num(am.group(5)), actLimit=am.group(6))
    cm = CTX.search(reason)
    if cm:
        row.update(ctxKind=cm.group(1), ctxLevel=cm.group(2), ctxMinLeft=int(cm.group(3)),
                   ctxFactor=num(cm.group(4)), ctxReverted=cm.group(5) == "1",
                   ctxHold=cm.group(6) == "1")
    bm = BOLUS.search(reason)
    if bm:
        row.update(bolusU=num(bm.group(1)), bolusMinAgo=int(bm.group(2)), bolusBg=num(bm.group(3)),
                   bolusDelta=num(bm.group(4)),
                   bolusFalling=None if bm.group(5) == "NA" else bm.group(5) == "1",
                   bolusLowest=num(bm.group(6)))
    fl = FLOW.search(reason)
    if fl:
        row.update(flowStage=fl.group(1), flowOffset=int(fl.group(2)), flowMini=num(fl.group(3)),
                   flowConfirm=fl.group(4) == "1", flowBurst=num(fl.group(5)), flowExpiresIn=num(fl.group(6)),
                   flowMode=fl.group(7), flowHeadroom=num(fl.group(8)))
    fm = FINAL.search(reason)
    if fm:
        row["final"] = num(fm.group(1))
    gm = GATED.search(reason)
    if gm:
        row["gated"] = num(gm.group(1))
        row["gateLimit"] = gm.group(2)
    return row


def variant_would(row, uam_cap=None, use_sens=True):
    """Would-dose again from the logged parts: baseline x UAM / sens, with the variant settings."""
    if row["baseline"] is None:
        return None
    uam = row["uam"] if row["uam"] is not None else 1.0
    if uam_cap is not None:
        uam = min(uam, uam_cap)
    sens = row["sens"] if (use_sens and row["sens"]) else 1.0
    return row["baseline"] * uam / sens


def bolus_summary(rows):
    """One entry per manual bolus: units, glucose at the bolus, falling or not, lowest glucose since.

    The bolus time is rebuilt from the cycle time minus the age (whole minutes), so one bolus can
    show 1 minute apart in two cycles. Entries with the same units and a start within 2 minutes are one bolus.
    """
    items = []
    for r in rows:
        if r.get("bolusU") is None:
            continue
        hh, mm = (int(x) for x in r["time"].split(":")[:2])
        start = hh * 60 + mm - r["bolusMinAgo"]
        entry = next((e for e in items if e["units"] == r["bolusU"] and abs(e["start"] - start) <= 2), None)
        if entry is None:
            entry = {"units": r["bolusU"], "start": start, "at": f"{(start // 60) % 24:02d}:{start % 60:02d}",
                     "bg": r["bolusBg"], "delta": r["bolusDelta"], "falling": r["bolusFalling"],
                     "lowest": r["bolusLowest"]}
            items.append(entry)
        if r["bolusLowest"] is not None and (entry["lowest"] is None or r["bolusLowest"] < entry["lowest"]):
            entry["lowest"] = r["bolusLowest"]
        if entry["bg"] is None and r["bolusBg"] is not None:
            entry.update(bg=r["bolusBg"], delta=r["bolusDelta"], falling=r["bolusFalling"])
    return items


def implied_isf(rows, step_min=30, min_units=0.3):
    """ISF that the real glucose showed, per window: -(glucose change) / (insulin that acted).

    Insulin that acted = sum of activity (U per minute) x minutes between two cycles.
    Valid only when no carbs act. So only a FALLING window (glucose change below 0) is a useful sample.
    Rows are in time order (one day). A gap over 10 minutes is skipped.
    """
    pts = []
    for r in rows:
        if r.get("isfActivity") is None or r.get("bg") is None or r.get("isfEngine") is None:
            continue
        hh, mm = (int(x) for x in r["time"].split(":")[:2])
        pts.append((hh * 60 + mm, r))
    out = []
    i = 0
    while i < len(pts):
        start = pts[i]
        units = 0.0
        engine_sum = 0.0
        count = 0
        j = i
        while j + 1 < len(pts):
            dt = pts[j + 1][0] - pts[j][0]
            if dt < 0 or dt > 10:
                break
            units += pts[j][1]["isfActivity"] * dt
            engine_sum += pts[j][1]["isfEngine"] * (pts[j][1].get("isfCircadian") or 1.0)
            count += 1
            j += 1
            if pts[j][0] - start[0] >= step_min:
                break
        if count and pts[j][0] - start[0] >= step_min - 5:
            d_bg = pts[j][1]["bg"] - start[1]["bg"]
            out.append({"time": start[1]["time"], "bg0": start[1]["bg"], "bg1": pts[j][1]["bg"], "dBg": d_bg,
                        "units": units, "engine": engine_sum / count,
                        "implied": (-d_bg / units) if units >= min_units else None})
        i = max(j, i + 1)
    return out


def context_stats(rows):
    """Per context: cycles, lowest factor, cycles dropped to 1.0 because of a rising high."""
    stats = {}
    for r in rows:
        if r.get("ctxKind") is None:
            continue
        e = stats.setdefault(r["ctxKind"], {"cycles": 0, "lowest": 9.9, "reverted": 0, "hold": 0})
        e["cycles"] += 1
        e["lowest"] = min(e["lowest"], r["ctxFactor"])
        e["reverted"] += 1 if r["ctxReverted"] else 0
        e["hold"] += 1 if r.get("ctxHold") else 0
    return stats


def tdd_stats(rows):
    """Shadow option (b): the Boost ISF if the 4 h and 8 h terms did not count boluses. None without tags."""
    t = [r for r in rows if r.get("tddIsfBoost") and r.get("tddIsfNoBolus")]
    if not t:
        return None
    ratios = sorted(r["tddIsfNoBolus"] / r["tddIsfBoost"] for r in t)
    mean = lambda key: round(sum(r[key] for r in t) / len(t), 2)
    return {
        "cycles": len(t),
        "isf_ratio_median": round(ratios[len(ratios) // 2], 3),
        "isf_ratio_max": round(ratios[-1], 3),
        "bolus_share_4h_mean": mean("tddBolusShare4h"),
        "isf_boost_mean": mean("tddIsfBoost"),
        "isf_no_bolus_mean": mean("tddIsfNoBolus"),
    }


def active_stats(rows):
    """What the ACTIVE layer (plugin Simple) did: cycles with a decision, cycles where the dose changed, sums, limits."""
    act = [r for r in rows if r.get("actSent") is not None]
    if not act:
        return None
    changed = [r for r in act if abs(r["actSent"] - r["actEngine"]) > 1e-9]
    limits = {}
    for r in act:
        limits[r["actLimit"]] = limits.get(r["actLimit"], 0) + 1
    return {
        "cycles": len(act),
        "changed": len(changed),
        "raised": sum(1 for r in changed if r["actSent"] > r["actEngine"]),
        "lowered": sum(1 for r in changed if r["actSent"] < r["actEngine"]),
        "engine_sum": round(sum(r["actEngine"] for r in act), 2),
        "sent_sum": round(sum(r["actSent"] for r in act), 2),
        "extra_sum": round(sum(r["actExtra"] or 0.0 for r in act), 2),
        "limits": limits,
    }


def summarize(rows):
    """One dict for a list of cycle rows (output of parse_reason, each with 'time' and 'bg').

    Sums are per-cycle dose requests, NOT a delivery log (a cycle can repeat the same request).
    """
    def total(key):
        return round(sum(r[key] for r in rows if r.get(key)), 2)

    flow = {}
    for r in rows:
        if r.get("flowStage"):
            flow[r["flowStage"]] = flow.get(r["flowStage"], 0) + 1
    limits = {}
    for r in rows:
        if r.get("gateLimit") not in (None, "NA"):
            limits[r["gateLimit"]] = limits.get(r["gateLimit"], 0) + 1
    usable = [e for e in implied_isf(rows) if e["implied"] is not None and e["dBg"] < 0]
    return {
        "cycles": len(rows),
        "sums": {"baseline": total("baseline"), "would": total("would"), "gated": total("gated"), "final": total("final")},
        "flow_cycles": flow,
        "gate_limits": limits,
        "contexts": context_stats(rows),
        "active": active_stats(rows),
        "tdd": tdd_stats(rows),
        "manual_boluses": bolus_summary(rows),
        "isf_windows": usable,
    }


def prompt_block(summary, max_items=12):
    """Plain text for the AI prompt. Empty string when there were no Simple tags."""
    if not summary or not summary.get("cycles"):
        return ""
    s = summary["sums"]
    lines = [
        "## Simple data (from the tags in the APS reason text; with Boost and Boost V6 the shadow NEVER doses, with the plugin Simple the ACTIVE line below shows what was sent)",
        f"- Cycles with Simple tags: {summary['cycles']}",
        f"- Sum of per-cycle dose requests (U, not a delivery log): engine baseline {s['baseline']}, "
        f"Simple would {s['would']}, Simple after gates {s['gated']}, final engine dose {s['final']}",
    ]
    if summary["gate_limits"]:
        lines.append("- Gate limits hit (cycles): " + ", ".join(f"{k} {v}" for k, v in sorted(summary["gate_limits"].items())))
    if summary["flow_cycles"]:
        lines.append("- Preset flow stages (cycles): " + ", ".join(f"{k} {v}" for k, v in sorted(summary["flow_cycles"].items())))
    for kind, e in summary["contexts"].items():
        lines.append(f"- Context {kind}: {e['cycles']} cycles, lowest factor {e['lowest']:.2f}, dropped to 1.0 in {e['reverted']} cycles (rising high), hold (dose cut to half under the floor) in {e['hold']} cycles")
    t = summary.get("tdd")
    if t:
        lines.append(
            f"- SHADOW ISF without boluses in the 4 h/8 h TDD terms ({t['cycles']} cycles): ISF at target mean {t['isf_boost_mean']} "
            f"(Boost) vs {t['isf_no_bolus_mean']} (without boluses); ratio median {t['isf_ratio_median']}, max {t['isf_ratio_max']}; "
            f"bolus share of the last 4 h on average {t['bolus_share_4h_mean']}. Only a shadow number, Boost does not use it.")
    a = summary.get("active")
    if a:
        lines.append(
            "- ACTIVE Simple layer (plugin Simple; these doses WERE sent): "
            f"{a['cycles']} cycles with a decision, dose changed in {a['changed']} (raised {a['raised']}, lowered {a['lowered']}); "
            f"sum engine {a['engine_sum']} U -> sent {a['sent_sum']} U, of which preset extras (mini + burst) {a['extra_sum']} U; "
            "limits: " + ", ".join(f"{k} {v}" for k, v in sorted(a["limits"].items())))
    boluses = summary["manual_boluses"][:max_items]
    if boluses:
        lines.append("- Manual boluses (U, time, glucose at bolus, falling?, lowest glucose since):")
        for b in boluses:
            fall = "n/a" if b["falling"] is None else ("falling" if b["falling"] else "not falling")
            bg = "n/a" if b["bg"] is None else f"{b['bg']:.0f}"
            low = "n/a" if b["lowest"] is None else f"{b['lowest']:.0f}"
            lines.append(f"    {b['units']:.2f} U at {b['at']}, bg {bg}, {fall}, lowest {low}")
    isf = summary["isf_windows"][:max_items]
    if isf:
        lines.append("- ISF check, falling 30-minute windows (implied ISF from the real glucose vs the engine ISF used; only a hint, "
                     "carbs and basal are not separated):")
        for e in isf:
            lines.append(f"    {e['time']} bg {e['bg0']:.0f}->{e['bg1']:.0f}, insulin {e['units']:.2f} U, "
                         f"implied {e['implied']:.1f}, engine {e['engine']:.1f}")
    return "\n".join(lines) + "\n"
