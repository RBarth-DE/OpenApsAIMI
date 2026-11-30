# Simple APS - context for the AI (hand-written)

## What it is
Simple is a SHADOW layer on the Boost engine (Boost and Boost V6). It never gives insulin. Each loop cycle it writes tags into the APS
`reason` text that say what Simple would have done. AAPS uploads that text to Nightscout (devicestatus, `openaps.suggested.reason`).
Simple has NO settings of its own. The numbers in the parameter list are constants in the code (starting values, not tuned).
They are marked OFF-SCREEN: never recommend changing one. Boost settings are not part of this plugin; do not propose Boost keys here.

## How the user controls it (Care Portal notes, written by the dashboard "Simple" sheet or by hand)
- Meal size (these are INSULIN SIZES, not meal names): `simple small|medium|big|pizza [minutes until eating, 0-120]`.
  Carbs assumed: small 20 g, medium 45 g, big 80 g, pizza 70 g. A preset gives carbs and an absorption shape. The algorithm decides the insulin.
- Context: `simple sport|work|ill|stress|alcohol [low|medium|high] [minutes]`. One dose factor, never below 0.50 and never above 1.10. Sport (floor 180 mg/dL) and work (floor 150) also have a HOLD: while the glucose is under the floor the would-dose is cut to half. It replaces a hand-set high temp target. The 6th field of `simpleCtx` is the hold flag (shadow only).
  Sport 0.92/0.85/0.75, alcohol 0.85/0.75/0.65 (lower again at low glucose or IOB over 3 U), ill 0.95-1.05 by glucose, stress 0.98-1.03.
  A factor under 1.0 is dropped to 1.0 when glucose is above 180 and rising 3 mg/dL per 5 min or more (a context must not hide a real high).
- Cancel: `simple off`, `simple off meal`, `simple off context`.
- If the user enters carbs (carb dialog or wizard) the flow is in ENTERED mode: Simple only follows, no mini pre-bolus, no burst, no extra IOB room.

## Tags (per cycle)
- `simple=p2,...`: Boost meal state, baseline engine dose, UAM multiplier, learned sensitivity multiplier, would-dose, preset and time since the note.
- `simpleFinal`: the engine dose after override and caps. `simpleGated`: Simple's would-dose after gates and the limit that applied
  (NONE, MAXSMB, IOB, BLOCKED:why). The other V5 safety gates are not modelled.
- `simpleFlow`: preset flow stage (NONE, ARMED, CONFIRMED, EXPIRED), mini pre-bolus U, burst U, mode PRESET or ENTERED, extra IOB room.
- `simpleCtx`: active context, level, minutes left, factor, reverted flag.
- `simpleBolus`: last manual bolus (not SMB), glucose and trend at that time, lowest glucose since.
- `simpleIsf`: engine ISF (before circadian), insulin activity, IOB, profile ISF, circadian factor.

## How to read the shadow data
- Sums are per-cycle dose requests, NOT a delivery log.
- Simple would-dose above the engine dose is not proof that more insulin was needed.
- A manual bolus at a falling glucose followed by a low is a pattern worth stating (the user gives meal boluses by hand).
- The ISF check compares the ISF implied by the real glucose with the ISF the engine used, in falling windows. It is noisy (single windows differ by 0.4 to 3.7
  times), carbs and basal are not separated. Say "hint", not "proof".
- Known observations of this user (Nov 2026): the engine ISF was about 1.5 times lower than the implied ISF in most falling windows; the
  DeviationSens ratio sat at its upper limit 1.3 in 41% of cycles. These are Boost behaviours, not Simple settings.

## Rules for suggestions
- Say why, show the data used, make small steps, do not repeat a change that did not help.
- You may advise on HOW to use the notes (when to announce a meal size, when to enter a context, cancelling a wrong note).
- You may point out patterns in the data and what to look at next. You may NOT propose a setting change for Simple (there are none).
- Never give a dose in units for a user to take. Say what the shadow would have done.

## Two ways to run it
- With **Boost / Boost V6** Simple is a pure shadow. It never changes a dose.
- With the **plugin "Simple"** (the user selects it in the APS list) the engine is the Boost V6 engine plus an ACTIVE layer. At the end of each cycle it
  scales the engine SMB (never below 0.5 or above 1.5 times the engine dose; an engine dose of 0 stays 0) and adds the preset mini pre-bolus and burst.
  It respects the engine blocks (SMB off, cumulative cap, asleep, Boost inactive), the max SMB size for raises, the IOB room (no meal headroom) and
  the cumulative 60-minute SMB cap; it adds nothing after a low (post-rescue window or glucose under 90). Tag `simpleAct=engine,scale,scaled,extra,sent,limit`
  shows exactly what was sent. The temp basal is the engine's. This mode is experimental and untested on real days.
