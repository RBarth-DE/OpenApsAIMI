# Simple APS — design (final version, decisions included)

Status: DESIGN ONLY. No code exists for this. Decisions were made by the user on 2026-11-02
(see section 9). Every statement about existing code was checked
in the source on 2026-11-02, and the places where I could not check are marked **(unchecked)**.

## 1. Goal

One new algorithm that is easy to set up, instead of choosing between three:

- AIMI: about 270 keys with "aimi" in the name (many are internal state, but still far too many).
- Boost: about 79 `ApsBoost*` keys (about 64 are not text blobs, and some of those are hidden).
- AutoISF: 18 `ApsAutoIsf*` keys.

What the user wants from it:

- Small snacks are handled by the algorithm alone (UAM).
- Bigger meals are announced with a few presets: small, medium, big, pizza.
- It takes the best idea from each algorithm:
  AIMI = self-learning, Boost = meal-time learning and shadow tools, AutoISF = UAM handling.
- 8 to 10 user settings. A suggestion tool (the offline Analyzer) helps to tune them.
- AIMI, Boost and AutoISF stay as they are. The user can switch back at any time.

## 2. Key finding that changes the plan

The first plan said: "copy Boost V5/V6 into a new folder". The code shows this is not a simple copy.

- `openAPSBoostV5/` is about 3,700 lines. It is a **decision layer** only.
  In `OpenAPSBoostV5Plugin.invoke` it calls `OpenAPSBoostPlugin.runEngine(..., v5Active = true)`.
  The KDoc says: "V5 owns no basal/prediction logic".
- The real engine is `openAPSBoost/` (the "V1" Boost plugin), about 8,600 lines.
  It holds the basal logic, predictions, sensitivity and the ML helpers.
  It also calls V5's `runShadow` on every cycle.
- So "Boost V5" and "Boost" are two faces of one engine. A V5 copy without the engine cannot dose.

This leaves three real options. The user must choose (see section 9):

| Option | What it means | Good | Bad |
|---|---|---|---|
| A. Copy V1 engine + V5 | New folder with about 12,000 lines | Fully separate, V1 and V5 stay untouched | Big copy. Two copies to keep in sync after merges from upstream |
| B. Thin new plugin on the shared engine | New plugin calls `runEngine` like V5 does, with its own small decision layer | Small. No copy of the engine | Not fully separate. A change in the engine changes Boost and Simple together |
| C. New small engine | Write a clean engine, reuse pure helper classes only | Cleanest result | Most work. Most risk (a new dosing engine must be proven from zero) |

My recommendation: **B first**. It is the smallest step, it keeps the user's switch-back safety
for the decision layer, and the shared engine is already proven in daily use. Move to A or C only
if B shows that the engine itself is the problem. The user said "copy into a new folder, so I can
switch back". With B the old plugins are still unchanged and selectable, so switch-back still works.
The only difference is that the engine code is shared.

## 3. What exists today (checked)

### Boost V5/V6 pipeline (`openAPSBoostV5/`)
- `MealSignalScore.kt` — a score from the CGM signal.
- `MealHypothesis.kt` — a state machine: `IDLE, OBSERVING, CONFIRMED, COMMITTED, RECOVERING`.
- `AggressionBudget.kt`, `MealActionMultiplier.kt` — the single dose rule.
- `SafetyGates.kt` — ordered hard and soft gates, then a final clamp (`applyPhase3`).
- `ConfirmTrancheController.kt` — dose in tranches after a meal is confirmed.
- `V5StateStore.kt` — state between cycles.
- `BoostV5AutoConfig.kt` and `BoostV5AutoConfigApply.kt` — on first use, set starting knobs from
  the user's last 14 days of V1 dosing. Suggestion logic: only fills knobs still at factory default.
- Shared by `openAPSBoost/`: `MealTimeLearner` (habit meal times), `BoostMealModel`
  (meal probability, does not dose), `BoostRiskModel`.

### V5 user keys (checked in `DoubleKey.kt` and `BooleanKey.kt`)
Visible knobs: `ApsBoostV5Aggression` (0.7–1.6), `ApsBoostV5HypoCaution` (1.0–2.0),
`ApsBoostV5Sensitivity` (0.8–1.2), `ApsBoostV5CommittedCapU` (0–2.5 U), `ApsBoostV5ConfirmedCapU`
(0–7.5 U), `ApsBoostV6PreMealLeadMin`, `ApsBoostV6PreMealTargetMgdl`, plus switches
(`FastCarbConfirm`, `AggressiveEarlyConfirm`, `VelocityBudgetActive`, `PrimerTbrFallback`,
`PreMealTarget`, `ActiveDosing`). Most switches are `defaultedBySM`, which means the system sets them.

### Announced carbs
I found no use of announced carbs or COB in `MealSignalScore.kt` or `DetermineBasalBoostV5.kt`
(grep for carbs/cob came back empty there). V5 detects meals only from the CGM signal and the learned
meal times. **(unchecked: the V1 engine may use COB in its own logic.)**
So meal presets are NEW work. They are not a rename of something that exists.

### Plugin registration (checked)
`plugins/aps/.../di/ApsForkPluginRegistrations.kt` registers the fork plugins:
AIMI (225), AutoISF (230), Boost (231), Boost V5 (239). A new plugin needs an entry here.
Also check `GraphScopeStabilityTest.kt` (root graph accessor names) and `prefs-schema.txt`
(preference schema). Both hold names as a golden list and fail a test if not updated.

### AutoISF parts useful for UAM
AutoISF has no UAM detector of its own. The useful parts are in `OpenAPSAutoISFPlugin.autoISF()`:
BG acceleration (`bgAccel`, `bgBrake`), post-meal (`pp`) and plateau duration (`dura`).
They scale ISF. They do not detect a meal. The reuse pattern in this repo is AIMI's
`DynIsfTrajectoryTuning`: bounded change per tick, plus a shadow-only switch.

### AIMI self-learning
`autodrive/learning/OnlineLearner` is a gradient-descent learner that adjusts a sensitivity
multiplier from the 30-minute prediction error. It acts automatically. It is the idea to reuse,
as a small bounded class. Not the whole autodrive.

## 4. Proposed settings (target 10)

| # | Setting | Source | Note |
|---|---|---|---|
| 1 | Aggression | V5 `ApsBoostV5Aggression` | main dose strength |
| 2 | Hypo caution | V5 `ApsBoostV5HypoCaution` | main safety brake |
| 3 | Sensitivity | V5 `ApsBoostV5Sensitivity` | small manual trim, 0.8–1.2 |
| 4 | Preset small | new | carbs (g) + speed |
| 5 | Preset medium | new | carbs (g) + speed |
| 6 | Preset big | new | carbs (g) + speed |
| 7 | Preset pizza | new | carbs (g) + slow, long curve |
| 8 | Max SMB | existing AAPS limit | safety cap |
| 9 | Max IOB | existing AAPS limit | safety cap |
| 10 | Pre-meal target on/off | V6 `ApsBoostV6PreMealTarget` | optional |

Each preset has 2 numbers, so 4 presets are 8 numbers. If that is too many, the speed can be
fixed per preset (small = fast, pizza = slow) and the user sets only the carbs. That gives 4 numbers.
Everything else is a fixed default or is learned. No per-meal interval or factor keys (AIMI has about 25).

## 5. Meal presets

- A preset gives the meal hypothesis a start: assumed carbs and absorption speed.
- The decision layer (aggression budget, meal multiplier, safety gates) decides the insulin.
  The preset is not a fixed insulin dose.
- Pizza = slow and long: dose in tranches over a longer window, reusing the idea of
  `ConfirmTrancheController`.
- How the user announces a preset (existing therapy-event buttons or new buttons) is open.
  Important rule from the user: the `big / Med / Snack` buttons mean **insulin size**. Never switch
  logic on a button name. A preset must map from an explicit preset id.
- Auto only (no announce): the existing V5 meal detection plus the AutoISF acceleration and plateau
  factors cover small snacks.

## 6. Parts to bring in (each small, bounded, shadow-first)

1. **UAM boost from AutoISF.** Input: BG acceleration and plateau time. Output: a bounded
   multiplier. Max change per tick and a total cap. Pattern: `DynIsfTrajectoryTuning`.
2. **Bounded sensitivity learner** (idea of AIMI `OnlineLearner`). Clamped (for example to the
   0.8–1.2 range of setting 3), slow, and with a reset.
3. **Keep from Boost:** `MealTimeLearner`, `BoostMealModel`, the shadow framework.
4. **Not taken:** AIMI's LLM Auditor, hormonal and life-stage modules, per-meal intervals,
   autodrive, PKPD governors. They are the source of the setting load.

## 6b. User context ("running", "ill", "stress" ...) — decided: YES, in a smaller form

AIMI has a context feature (`openAPSAIMI/context/`, about 2,760 lines). Checked in the source:

- The user declares a context. The types are `Activity`, `Illness`, `Stress`, `MenstrualCycle`,
  `Travel`, `Alcohol`, `SlowCarbMeal`, `HypoRecovery`, `UnannouncedMealRisk` and `Custom`.
  Each has a start time, a duration, an intensity (low / medium / high) and a confidence.
  They come from UI presets (`ui/ContextActivity`), from offline text parsing (`ContextParser`),
  or from an LLM (`ContextLLMClient`, switched off by default).
- `ContextInfluenceEngine.computeInfluence(...)` turns the active contexts into a small result:
  an SMB factor between 0.50 and 1.10, 0 to 10 extra minutes of SMB interval, "prefer basal", an
  optional SMB ceiling, and an optional "SMB off". The engine can only lower SMB by up to 50% and
  raise it by 10% at most. It has a mode (conservative / balanced / aggressive).
- It was written for AIMI. It needs AIMI's `LoopContext` and the AIMI plugin wiring
  **(unchecked: how deep the coupling goes)**.

Is it a good idea? Yes, with limits, because it fits the goal "easy to set up":

- It is the right way to handle things the CGM cannot see (sport, illness, alcohol). A context
  takes the place of many manual settings.
- It is safe by design: it mostly reduces insulin, and its output is small and bounded.
- A user who runs can say "running" instead of changing aggression by hand.

Design for Simple (small version):

1. Reuse the **pure** parts: the intent types and the bounded result (`ContextInfluence`).
   Do not copy the whole 2,760 lines. The LLM client and the life-stage types
   (menstrual cycle, travel) are not taken at first.
2. Start with 4 contexts: **Running / sport, Illness, Stress, Alcohol**.
   ("Slow carb meal" is dropped: it is the same idea as the pizza preset. Decided in section 12, R7.)
3. The context is applied **in one place only**, as a multiplier on the dose after the V5 decision
   and **before** the safety gates. It may lower the dose. Raising is limited to the +10% AIMI uses.
4. Context needs no new numeric user settings. The user picks a context and a duration from a list.
   There is one mode setting (conservative / balanced / aggressive), default balanced.
5. It runs in shadow mode first, like every other part.
6. Risk to watch: a context can hide a real high. After a context ends, or when BG keeps rising
   during it, the dose must return to normal. This needs a test.
7. A context is also useful for the Analyzer: the Analyzer should know when a context was active,
   so it does not suggest changing aggression because of a sport day. See section 8.

## 7. Safety rules

- All V5 `SafetyGates` stay on and in order. No new part may go around them.
- Every multiplier has one owner and one test. (AIMI once applied the physio factor twice, so
  `sens` and `variable_sens` held different values. Do not repeat this.)
- Every new part starts in shadow mode: it logs what it would have done, and does not dose.
- The learner and the UAM boost are clamped. The cap is checked after all parts are applied.
- Auto-config only fills knobs at factory default. It never overrides a tuned value.
- Nothing is called "working" until the user has tested it on real days and confirmed.

## 8. Offline Analyzer (`analyzer/`)

The Analyzer is the web tool in `analyzer/` (Docker, FastAPI `backend/app.py`, one-page
`frontend/index.html`). It already has three plugins: `aimi`, `boost`, `autoisf`.
Each plugin has the same pieces (checked):

- `scripts/generate_<plugin>_data.py` and `scripts/generate_<plugin>_settings_paths.py`
  (they scan the Kotlin source).
- `data/<plugin>_parameters.json`, `_context_for_ai.json`, `_context_compact.txt`,
  `_param_lookup.json`, `_settings_paths.json`, and a hand-written `_context_for_ai.md`.
- A registry entry in `backend/app.py` (`params_file`, `context_file`, `lookup_file`, `context_json`)
  and a plugin rules block in the AI prompt (see the `elif plugin == "boost"` block).

Adding `simple` as a fourth plugin follows the same pattern and does not change the other three:

1. Two generator scripts, based on the Boost ones. With only about 10 keys, the result can be
   checked by hand.
2. A `simple_context_for_ai.md` that says how the algorithm works, what each setting does, the
   valid ranges and the safety rules. Example rule (as in Boost): percent or factor settings are not
   insulin units.
3. A registry entry and a prompt rules block in `backend/app.py`, and the plugin switch in
   `frontend/index.html`.
4. Shadow data (decided): two sources, both already used by the Analyzer.
   - **Nightscout**: the real results (CGM, treatments) and the shadow decisions, written by the
     plugin as a device status / note field. The exact fields must be defined when the shadow code is
     written **(unchecked: how the existing Boost shadow is published to Nightscout)**.
   - **AAPS settings export**: the settings and the preset values in use.
   Active contexts (section 6b) are also written to Nightscout, so the Analyzer can skip sport,
   illness and alcohol days when it suggests settings.

Suggestion rules: say why, show the data used, make small steps, stay inside the safety caps, and do
not repeat a change that did not help (the AI history feature already supports this).
The in-app advisors (`AutoIsfAdvisorService`, `AimiAdvisorService`) are not used by Simple.

## 9. Decisions

Made by the user (2026-11-02):

1. **Engine option B**: a thin new plugin on the shared Boost engine, with its own small decision
   layer. AIMI, Boost, Boost V5 and AutoISF stay unchanged and stay selectable.
   Note for later: because the engine is shared, a change in the engine changes Boost and Simple
   together. Any engine change must be tested for both.
2. **Shadow data to the Analyzer**: Nightscout plus the AAPS settings export (for now).
3. **Context**: add a reduced version of AIMI's context feature (section 6b).
4. Meal presets map the carbs and speed. The algorithm decides the insulin (decided earlier).
5. Based on the Boost V5/V6 decision layer (decided earlier).

Still open (need the user's data or a later check):

- Plugin id number, and the golden lists: `GraphScopeStabilityTest.kt` and `prefs-schema.txt`.
- Shared `OapsProfileBoost` or a new profile type. For option B the shared one is simplest.
- How the user announces a preset (existing therapy-event buttons or new buttons). Never switch
  logic on a button name: the `big / Med / Snack` buttons mean insulin size for this user.
- Default carbs and speed for each of the four presets.
- Which V5 keys can be fixed to defaults. `BoostV5AutoConfig` shows which ones are derived from history.
- ~~Does the V1 engine use announced carbs / COB?~~ Answered: yes (see section 11, step 3).
- How strongly the AIMI context code is tied to `LoopContext` (section 6b).
- The Nightscout field names for the shadow log. **Now urgent**: needed for the replay (section 12, R6).
- Default values for the preset flow v2 (section 12): floor, confirm thresholds, burst share,
  expiry time, meal IOB headroom. All start values must come from the user's data.

## 10. Order of work (after the user confirms this design)

1. Build the shadow-only plugin shell on the shared engine (option B). It logs and does not dose.
   Register it (see open list) and update the two golden lists in the same change.
2. Add the UAM part and the learner in shadow mode. Compare on the user's own days
   (slow highs, snacks, pizza).
3. Add the meal presets in shadow mode.
4. Add the reduced context feature in shadow mode.
5. Add the `simple` plugin to the Analyzer, with the Nightscout and settings-export data.
6. Only after the user confirms the shadow results: allow active dosing.

**Updated by the review of 2026-11-03 (section 12).** Steps 1–3 are done in shadow. Before step 4,
do these, in this order:

- 3a. Persist the learner state (R3). Without it, the learner cannot be judged at all.
  **Done in code (unit tests pass, not yet run on a device).** `SimpleSensLearner.serialize/deserialize`
  save the multiplier, the sample count and the waiting 30-minute predictions as JSON with a version
  (`STATE_VERSION = 1`) in the new key `StringKey.ApsSimpleLearnerState` (`simple_learner_state`,
  also added to `prefs-schema.txt`). A missing, damaged or other-version text, or a number outside the
  limits, gives a fresh learner (1.0). That is also the reset: change `STATE_VERSION` to drop every
  saved state. `SimpleShadow` loads on first use and saves only when the text changed. A failing
  load or save is logged and never breaks the cycle. There is no user button to reset yet.
- 3b. Log the would-dose also AFTER the Boost safety gates (R5).
  **Done in code (unit tests pass, not yet run on a device).** New tag `simpleGated=<dose>,<limit>; `,
  written after the V5/V6 override, next to `simpleFinal=` (which is the real engine dose).
  `SimpleShadow.gate` runs the Simple would-dose through the gates of the engine seam, in this order:
  blocked (`SMBOFF`, `CUMCAP`, `ASLEEP`, `BOOSTOFF`) = 0 U; cap at max SMB (current basal x the SMB
  minutes limit; the UAM minutes limit in CONFIRMED/COMMITTED); cap at IOB room (max IOB - IOB now);
  round down to the pump step. `<limit>` is `NONE`, `MAXSMB`, `IOB` or `BLOCKED:<why>`.
  **Not included yet:** the other V5 `SafetyGates` (low guard, post-rescue window), the Boost spike
  override that can raise the max SMB, and the loop's own constraints after the plugin. So a gated
  value can still be higher than a dose the loop would give. Read it as "less optimistic", not "safe".
- 3c. Define the Nightscout shadow fields and build the offline replay (R6), with engine golden tests (R8).
- 3d. Preset flow v2 in shadow (section 12.2): arm, mini pre-bolus, fast confirm + burst, expiry,
  optional time offset. Evaluate it with the replay on past meals, not only live.
- 3e. Preset vs. entered carbs (R2) and meal IOB headroom (R1) in shadow.
- Then step 4 (context, without "slow carb meal", R7) and step 5 as planned.

Each step: compile, then the full CI test command from `CLAUDE.md`, one gradle build at a time.
Nothing is called "working" until the user has tested it and confirmed.

## 11. Status log

- **Step 1 (shell)**: done in code, tested by unit tests. Tag `simple=shell0,...`.
- **Step 2 (UAM part + learner, shadow only)**: written, unit tests pass, not run on a device.
  Tag is now `simple=p1,<state>,<baseline>,<uam>,<sens>,<would>,<accelF>,<duraF>,<samples>;`.
  - `SimpleUamBoost`: acceleration and plateau, same formulas as AutoISF, fixed weights, capped 0.8 to 1.5.
  - `SimpleSensLearner`: learns from quiet cycles only, clamped 0.8 to 1.2. (The state was in memory
    only at first; it is saved since step 3a.)
  - **All weights, caps and step sizes are starting values. They are not tuned.** AutoISF has no
    default for its weights (0 = off), so there was no proven number to copy.
  - would-dose = baseline x UAM / sensitivity. It has NOT passed the Boost safety gates.
  - Known gaps before real dosing: (the learner state loss on restart is fixed by 3a); the learner predicts
    from the IOB-only curve, which the V7 shadow found is biased by unannounced carbs (the quiet
    filter reduces this, it does not remove it); the user's manual sensitivity setting (V5) is not
    part of the would-dose.
- **Step 3 (meal presets, shadow only)**: written, unit tests pass, not run on a device.
  Tag is now `simple=p2,...,<samples>,<preset>,<minutesSince>,<dueShare>,<presetRemainingU>;`
  (`NONE,NA,NA,NA` when no preset is active).
  - **Announce (decided by the user):** a Care Portal note with `simple small`, `simple medium`,
    `simple big` or `simple pizza` (any case, a `:` or `-` is fine). Real UI buttons come later.
  - `SimpleMealPlan`: carbs / carb ratio = total insulin; a first share is due at once, the rest
    over a ramp (pizza = slow, 3 h ramp, 6 h window); remaining = due x total - insulin already given
    since the note (boluses and SMB), never below zero.
  - The preset size is shown NEXT TO the would-dose and is not added to it. How the two combine
    is decided later, from real data.
  - **Carbs, shares and ramps per preset are starting values, not tuned.** The design wants the user
    to set the carbs; that needs a preference key and is not done yet.
  - Answer to an open question: the Boost engine DOES use announced carbs and COB (oref logic in
    `DetermineBasalBoost`: `mealCOB`, `meal_data.carbs`). So a preset note does not replace that.
    If the user also enters carbs in AAPS, both act. Keep this in mind when reading the shadow log.
  - **Announce sources (updated):** the keyword is read from two places: a Care Portal note, and the
    Notes field of a carbs entry (carbs dialog and bolus calculator; the field is only visible when
    "Show notes in dialogs" is on). The newest valid keyword from either source counts.
    The Boost engine still uses the entered carbs and COB itself, so both act on the same meal.

## 12. Review of 2026-11-03 (first real meal in shadow)

Source: the "simple big" breakfast on 2026-11-03 (notes at 07:21 and 07:45, rise from 08:14,
CONFIRMED 08:19, peak 217 mg/dL, 5.70 U in 18 SMBs, IOB 7.50 U at the 8.0 U profile limit).
The shadow preset estimate was 12.9 U (80 g, carb ratio 6.2).

### 12.1 Finding

The design is sound: shadow-first, option B, hard caps, one owner per multiplier. But the first
conclusion from this meal ("a pre-bolus at the note would have been too early, so wait for the rise")
is only half right.

- A full pre-bolus at the note would have been unsafe: 5.2 U at 07:45 with BG 104 and an ISF of
  11–24 mg/dL per U means a possible drop of 57–125 mg/dL before the carbs arrive.
- The real gap is AFTER confirmation. At 08:19 the loop knew a big meal was confirmed, but it still
  dosed in small SMBs of 0.35–0.50 U every 3–4 min. The shadow wanted about 7.2 U by 08:19; the loop
  had given 1.0 U.
- So the fix is not "pre-bolus or not". It is: arm early, dose a hypo-safe small amount, confirm
  fast, then give a large share at once.

### 12.2 Preset flow v2 (to build in shadow)

1. **Note = arm, not dose.** On a valid preset note, switch on the pre-meal target or a slightly raised
   TBR at once (reuse V6 `PreMealTarget`). It gives some lead time and can be taken back by a zero temp.
2. **Hypo-safe mini pre-bolus.** Only as much as keeps BG above a floor (start value 90 mg/dL)
   even if no carbs come: `(BG - floor) / ISF - effect of current IOB`, never below 0.
   At BG 104 this is about 0.5–1 U, not 5 U. Only when BG is flat or rising, never when falling.
   Capped by max SMB.
3. **Fast confirm, then one large share.** While a preset is armed, the first clear rise confirms the
   meal (start value: two deltas >= +3 mg/dL per 5 min, or acceleration > 0). On confirm, give ONE
   larger dose: a share of the preset insulin (start value 40 %) minus all insulin given since the
   note, capped by max SMB and the IOB limit (and the meal IOB headroom, R1). The usual
   SMB/tranche logic continues after that.
   For this meal: about 2–3 U at 08:19 instead of 0.6 U. The effect on the peak cannot be stated
   without the replay.
4. **Expiry.** No rise within 60–75 min after the note (or after the announced time): disarm, end the
   pre-meal target, log it.
5. **Optional time offset.** `simple big 20` = "I eat in 20 min". No number = now. The two notes in this
   meal (07:21 and 07:45) show that the timing was not clear. The newest note still counts.

All numbers above are start values. They are not tuned. Each stage logs its own field in the shadow tag,
so the replay can judge each stage alone.

### 12.3 Review items

| # | Item | Problem | Change |
|---|---|---|---|
| R1 | Max IOB 8 U | For "big" this is the bottleneck: preset 12.9 U, stop at 7.5 U IOB. With basal IOB in the background the loop never gets ahead of the meal. | Meal-scoped IOB headroom: only after confirm, hard cap, ends with the preset. Owned by one class, one test. |
| R2 | Preset + entered carbs | The engine (COB, `mealCOB`, `meal_data.carbs`) and the preset both dose for the same meal. | If carbs are entered for the same meal, the preset gives only the absorption shape and no insulin amount of its own. Must be decided before active dosing. |
| R3 | Learner state in memory only | The user runs daily dev builds and restarts the app on purpose. The state is lost every day. "0.99, learned nothing" is an artifact, not a result. | Persist the learner state (with version and reset). Judge the learner only after that. |
| R4 | UAM boost | 1.34 x a 0.4 U SMB = +0.14 U. The bottleneck is SMB size and pace, not this factor. | Keep it, but do not count on it for big meals. |
| R5 | Shadow would-dose | It does not pass the Boost safety gates, so it looks too good. | Log a second value: the would-dose after the gates. |
| R6 | Manual analysis | Each meal is read by hand from logs that rotate (logcat keeps about 20 min). | Offline replay: feed Nightscout data and the AAPS logs through the Simple decision layer; test variants over 30 days. Define the Nightscout shadow fields now. |
| R7 | Context "slow carb meal" | Same idea as the pizza preset. | Drop it. Keep only the pizza preset. |
| R8 | Boost will ship as AAPS v4 | The shared engine will change upstream. | Thin adapter between Simple and `runEngine`, so Simple only knows a small interface. Golden replay tests for the engine: same input, same output; every upstream merge shows at once if dosing changed for Boost and Simple. |

### 12.3a Contradictions found between the documents (checked 2026-11-03)

- The file `SIMPLE_APS_DESIGN_2026_11_03.md` is an older copy of this document (it stops before
  section 12 and still lists the engine/COB question as unchecked). This file is the master.
  The file "Simple APS - Design-Review & Preset-Ablauf v2.md" is the German source of section 12 and
  says the same. Both extra files can be deleted when the user agrees.
- Section 5 (contexts) still listed "Slow carb meal". Fixed above (R7).
- Section 11 said the learner state is only in memory. Fixed above (3a).
- **Open conflict:** the preset windows in `SimpleMealPlan` (small 120, medium 180, big 240, pizza 360
  min) do not match the expiry of section 12.2 step 4 (60-75 min without a rise). In the 2026-11-03
  log the preset was still active 205 minutes after the note. The code keeps the old windows until
  step 3d builds the expiry.
- **Open conflict:** section 12.2 step 2 (mini pre-bolus at the note) and section 12.4 ("the preset
  never doses by the note alone") agree only because 12.4 names the mini pre-bolus as the exception.
  Keep that exception in the wording of the tests.

### 12.3b Same meal, later part of the log (09:00 to 11:09)

The first summary stopped at the 217 mg/dL peak. The glucose did not settle there:

- BG rose again from 09:09 (227) to 330 at 09:54 and stayed at 322 to 334 until 11:09
  (about 2 hours flat), with IOB 6.9 to 7.7 U and the engine at "COB 0" (no carbs were entered).
- SMBs from 07:54 to 09:36: 24 SMBs, 6.50 U. Later, from 10:12: 19 SMBs of 0.05 to 0.20 U (1.30 U).
  The engine reason at 10:44 shows `SMB equals 0.65`, `insulinReq 1.004` and then
  `Waiting 0m 15s to microbolus again`; the V6 override then set 0.0 U ("non-meal-capped").
  A temp basal of 3.0 U/h was running at the same time.
- The Simple shadow kept a preset remainder of 4.4 U at 11:09, 205 min after the note. The UAM
  multiplier sat at the cap 1.5 from 10:24, because the plateau factor (`duraF` 1.96) was above the
  cap for over an hour. It is shadow only and changed no dose.
- Reading: this is the second failure mode. After the first rise the loop ran into the IOB limit
  (7 U of 8 U) and had no meal-scoped headroom (R1), and a flat plateau at 330 mg/dL was handled
  with 0.05 U SMBs. Whether the carbs were still absorbing or the insulin was too weak cannot be
  told from the log. Do not draw a dose rule from one meal.

### 12.4 Safety rules added by this review

- The preset never doses by the note alone, except the hypo-safe mini pre-bolus (12.2, step 2).
- The burst on confirm and the meal IOB headroom pass all V5 `SafetyGates`, like every other dose.
- An armed preset without a rise must expire. A test must show that an unarmed loop doses as before.
- These are design ideas, not therapy advice. Nothing is active until the user has checked the shadow
  and replay results on his own days.

## 13. Step 3c: shadow fields, replay and engine golden tests (2026-11-03)

**Done in code (tests pass, not yet run on a device).**

### 13.1 Nightscout fields (the open point is answered)

AAPS uploads the whole APS result to Nightscout in the devicestatus (`openaps.suggested` and
`openaps.enacted`), and that includes the `reason` text. Every Simple tag is part of the `reason`.
So **no new Nightscout field is needed, and none must be added** (a new `RT` field can crash the app
at start, see `RT.kt`). The tag names are the contract between the plugin and the Analyzer:

| Tag | Content |
|---|---|
| `simple=p2,<state>,<baseline>,<uam>,<sens>,<would>,<accelF>,<duraF>,<samples>,<preset>,<minutesSince>,<dueShare>,<presetRemainingU>;` | the shadow decision before the override and gates |
| `simpleFinal=<U>;` | the dose the engine really gave after override and caps |
| `simpleGated=<U>,<limit>;` | the Simple would-dose after the seam gates (`NONE`, `MAXSMB`, `IOB`, `BLOCKED:<why>`) |

Rules: numbers use a dot; `NA` means no value; a new field is added only at the END and the version
(`p2`) is raised. The settings and preset values come from the AAPS settings export, as decided.

### 13.2 Offline replay

`analyzer/scripts/simple_replay.py` reads the tags from AAPS log files (`--log`) or from the
Nightscout devicestatus (`--ns URL --token T --hours N`), prints one row per cycle and the sums, and
can recompute the would-dose with a variant (`--uam-cap 1.2`, `--no-sens`) from the logged parts.
It is read only. Tests: `analyzer/tests/test_simple_replay.py` (run with
`python3 -I -m unittest discover -s analyzer/tests`).

**Limits, stated plainly:**
- It replays the Simple layer on the logged parts. It does NOT re-run the Boost engine, so a variant
  cannot show how the glucose would have gone. It shows only how the requested dose would differ.
- The sums are sums of per-cycle requests, not a delivery log. Use the treatments for what was given.
- The Nightscout path is written but has not been run against a real server.

### 13.3 Engine golden tests (R8)

`DetermineBasalBoostGoldenTest` runs `DetermineBasalBoost.determine_basal` with a fixed profile on
three inputs (flat in range, fast rise with COB, plateau at 330 with IOB 7) and checks
units, rate, duration, eventual BG and insulin required. The numbers are **frozen from the engine as
it is on 2026-11-03, not proven right**. After an upstream merge, a failing test means the dosing of
Boost and Simple changed: look at the new numbers, decide, then update the expected values.
Not done: the V5/V6 override and the plugin seam are not covered, only the V1 engine.
The "thin adapter" part of R8 is not built; it should come when the active mode needs a stable
interface to `runEngine`.

## 14. Step 3d: preset flow v2 in shadow (2026-11-03)

**Done in code (unit tests pass, not yet run on a device). Nothing is dosed.**

New tag (at the end of the `simple=` block, before the override): 
`simpleFlow=<stage>,<offset>,<miniU>,<confirmNow 0/1>,<burstU>,<expiresInMin>; `
(`NONE` stage when no note is active). The `simple=p2` tag is unchanged. The replay script reads it.

- **Time offset.** `simple big 20` = "I eat in 20 min" (0 to 120; a bigger or odd number is read as 0).
  The preset plan (`simple=` tag, `minutesSince`) now counts from the meal time, not from the note.
- **ARMED.** A valid note arms the flow. The *pre-meal target / raised TBR* part of step 1 is NOT built:
  it would change dosing, so it waits for the active mode. Only the log exists.
- **Mini pre-bolus** (`miniU`): `(bg - 90) / ISF - IOB`, never below 0, capped by max SMB, only if
  delta >= 0 and the short average >= -1. ISF = the profile `variable_sens`.
- **Fast confirm** (`confirmNow`): delta and short average both >= +3 mg/dL per 5 min, or both positive
  and the short average more than 2 above the long average; from 10 min before the meal time on.
  A Boost meal state (CONFIRMED/COMMITTED) after the meal time also confirms the flow, but does not
  fire a burst by itself.
- **Burst** (`burstU`): 40 % of the preset insulin minus all insulin given since the note, capped by the
  Boost bolus cap and the IOB room (max IOB minus IOB). Only in the first 45 min after the confirm.
  The meal-scoped IOB headroom (R1) is NOT part of it yet (step 3e).
- **Expiry.** No confirm 75 min after the meal time = `EXPIRED`, no mini and no burst. The old preset
  window in `SimpleMealPlan` (120 to 360 min) still drives the `simple=` tag; the conflict from 12.3a is
  therefore still there in the log and is resolved when the flow replaces the old window.
- **Memory.** The confirm time is kept in memory only. After an app restart during a meal the flow
  forgets the confirm: no new burst, and `EXPIRED` may show. That is the safe direction.

**Not done, on purpose:** evaluating the flow on past meals with the replay. The tags of the old
meal (2026-11-03) have no `simpleFlow` field, and the replay does not re-run the flow from delta
history. Judge it on the next announced meal, then decide whether a flow replay from Nightscout
glucose is worth building. All numbers are starting values, not tuned.

## 15. Step 3e: preset vs. entered carbs (R2) and meal IOB headroom (R1) (2026-11-03)

**Done in code (unit tests pass, not yet run on a device). Shadow only: nothing is dosed.**

The `simpleFlow=` tag has two more fields at the end:
`simpleFlow=<stage>,<offset>,<miniU>,<confirmNow>,<burstU>,<expiresIn>,<mode>,<headroomU>; `

- **R2, entered carbs.** If the user entered carbs from 30 min before the note until now, the mode is
  `ENTERED`. The Boost engine then already doses for them (COB), so the preset gives only its shape:
  no mini pre-bolus, no burst, no headroom. Without entered carbs the mode is `PRESET`.
  Note: a carbs entry whose Notes field holds the keyword counts as entered carbs, because it is one.
  The Care Portal note is the way to announce a meal without carbs.
- **R1, meal IOB headroom.** Only after the flow has confirmed: extra IOB room above the normal
  limit = the insulin the preset still owes (`presetRemainingU`), at most 3.0 U (start value). It ends
  with the preset: no plan left (window over) = 0, and it is 0 when expired or in `ENTERED` mode.
  - The burst may use it (`room = max IOB - IOB + headroom`, still capped by the Boost bolus cap).
  - `simpleGated=` adds it to the IOB room, so the gated would-dose shows what the meal could get.
  - It is NOT given to the real loop. The real max IOB (8 U) is unchanged. In the 2026-11-03 meal
    the log would show whether a room of up to 3 U would have mattered; that needs the next meal.
- **Open:** the 3.0 U cap and the 30-minute look-back for carbs are guesses. The safety rule from 12.4
  stays: the headroom must pass all V5 `SafetyGates` before any real use.

## 16. First meal with the preset flow in the log: lunch 2026-11-03, 15:07 (medium, carbs entered)

Source: AAPS log of the phone (build with step 3e). The user wrote a Care Portal note (`simple medium`,
the flow shows offset 10) at 15:07, then used the carbs calculator and gave the insulin directly.

- 15:07 `ARMED`, mode `PRESET`, mini pre-bolus 0.000: BG 96 and falling (delta -8), so the rule
  "never when falling" held. 15:11 the mode became `ENTERED` (carbs were entered), as designed in R2.
- BG fell from 96 (15:04) to about 69 (15:29) with IOB 6.9 U after the manual bolus (about 5.7 U, read from
  the IOB jump 1.2 to 6.9), then rose from 15:34 and peaked at about 100 (16:04). No SMB was
  needed after the confirm: IOB was high and the loop gave 0 U at 15:39 despite `insulinReq` 2.27.
- Fast confirm fired at 15:34 (BG 77, delta +8); the Boost state reached CONFIRMED at 15:39. So the flow
  confirmed 5 minutes earlier. In `ENTERED` mode the burst was 0 by rule, so this did not change a dose.
- The 3e rules behaved as written on this meal. What this meal does NOT show: the burst and the headroom
  (they need a `PRESET`-mode meal without entered carbs), and whether the flow would have helped a high
  meal like the breakfast. One meal is not a result.
- Still open from this meal: a manual bolus at a falling BG of 96 led to a value near 69. The shadow does
  not look at manual boluses. If wanted, a log field for "manual bolus while falling" is easy to add.

## 17. Five meals, 2026-11-03 evening to 2026-11-04 (all with the calculator)

Facts from the phone log (build with flow tag, running since 11-03 14:07; restart 11-04 11:13).
All five meals had carbs entered and a calculator bolus. So the flow ran in ENTERED mode every time.
The preset half (mini pre-bolus, burst, headroom) was NOT exercised again.

| Time | Note | Carbs | Bolus | BG at note | Flow confirm | Boost state change |
|---|---|---|---|---|---|---|
| 11-03 21:39 | small 0 | 25 g | 2.05 U | 136, falling | 22:04 (+5) | none (OBSERVING only) |
| 11-03 23:02 | small 0 | 10 g | 0.6 U | 151, falling | (still CONFIRMED from before) | none |
| 11-04 06:59 | big 5 | 68 g | 8.65 U | about 75, falling fast | 07:44 (+8) | COMMITTED 08:49 |
| 11-04 12:06 | big 0 | 55 g | 8.55 U | 103 | 12:28 (+8) | COMMITTED 12:28 (same cycle) |
| 11-04 18:11 | small 5 | 20 g | 1.35 U | 80 | 18:12 (+3) | COMMITTED 18:28 |

Notes (23:02 was not in the user's list; it is in the log as a second `simple small 0`).

- Breakfast: BG fell from about 84 to 53 after the 8.65 U bolus (IOB 9.0). It stayed 53-55 for about
  40 minutes, rose to only 89 at 08:54, then fell to 70. The flow confirm at 07:44 was a rebound from the low, not a
  big meal rise. The loop did nothing (IDLE, 0 U) for the whole time.
- Lunch: IOB was 8.7-9.2 U, above max_iob 8, for the first 40 minutes. BG rose to 278 and stayed 240-278 for
  about 4.5 hours with IOB about 7 U. The engine wanted about 1.0-1.3 U (insulinReq) each cycle but gave 0.05-0.15 U SMBs.
  Then BG fell fast from 16:34 (-8 to -11 per 5 min) to 80 at 18:04. The user changed the cannula at 18:22.
  A bad infusion site is a possible cause. This is a guess, the log cannot prove it.
- Shadow in the lunch plateau: `simpleGated` said 0.45 U (MAXSMB) at 13:54-14:04, the real SMB was 0.05 U.
  The shadow would have dosed more in the plateau. But if the site was the cause, more insulin would have
  made the later fall deeper. So this meal must NOT be used to tune the UAM dose.
- Dinner: the flow confirmed at the first cycle (18:12), because the confirm window starts 10 minutes before the
  meal time (offset 5) and delta was +3. That is a weak confirm (+3 is close to noise). Only 18 minutes of data so far.

What this means:
- With a calculator bolus the loop adds almost nothing, in ENTERED mode by design. Two meals show a risk of the
  calculator bolus at a falling BG: breakfast (8.65 U at about 75) gave BG 53, and the 11-03 lunch (5.7 U at 96) gave 69. A "manual bolus while falling" log field would
  make this visible in the replay. Not built yet (waiting for a yes).
- Fast confirm: 3 good (+5, +8, +8; the breakfast one is a rebound) and 1 weak (+3, dinner). Candidate: do not count the pre-meal window if
  delta < 5. One day of data, so only a note, no change.
- To test the preset half: write only the note (`simple medium 10`) and enter no carbs.

## 18. Log field for a manual bolus at a falling glucose (step 3f, shadow only)

New tag (at the END of the reason text, after `simpleFlow`). The other tags are unchanged.

`simpleBolus=<U>,<minutesAgo>,<bgAtBolus>,<deltaAtBolus>,<falling 0/1/NA>,<lowestBgSince>;`
or `simpleBolus=NONE;` (no manual bolus of 0.5 U or more in the last 3 hours), or `simpleBolus=NA;` (no glucose or a failure).

- Manual bolus = bolus type NORMAL (calculator, bolus dialog). SMB and priming are not counted.
- `falling` = 1 if delta at the bolus time was -3 or lower (mg/dL per 5 min).
- `lowestBgSince` = lowest glucose from the bolus until now.
- Glucose at bolus time comes from a memory of the last cycles. After an app restart it is `NA` for an older bolus.
- Code: `SimpleManualBolus` (pure class, 7 tests), `SimpleShadow.bolusTag`, one block in `OpenAPSBoostPlugin`.
  The replay script prints one line per manual bolus (`analyzer/scripts/simple_replay.py`, 2 new tests).
- Not flashed yet. The user flashes. Old logs have no `simpleBolus` tag.

## 19. Step 4: user context, shadow only

The user writes a Care Portal note: `simple <context> [low|medium|high] [minutes]`.
Contexts: `sport`, `ill` (or `illness`), `stress`, `alcohol`. Examples: `simple sport high 90`, `simple alcohol 480`, `simple ill`.
Default level is medium. Default duration: sport 120, ill 720, stress 240, alcohol 480 minutes. Maximum 1440.
It does not clash with the meal notes (`simple medium 10` is a meal, `simple sport medium 60` is a context).

- Only the newest active note counts (one context at a time). Several at once (sport and alcohol) is NOT supported yet.
- Tag: `simpleCtx=<kind>,<level>,<minutesLeft>,<factor>,<reverted 0/1>;` or `simpleCtx=NONE;` or `simpleCtx=NA;`.
- The factor is applied ONLY in `simpleGated` (before the gates). `simple=...would` and `simpleFinal` stay without it, so the
  effect of the context can be seen by comparing them.
- Factors are the AIMI values, simplified (sport 0.92/0.85/0.75, alcohol 0.85/0.75/0.65, extra caution at a low glucose or high IOB,
  illness 0.95-1.05 by glucose, stress 0.98-1.03). Limits 0.50 to 1.10. Starting values, not tuned.
- Safety rule from 6b point 6: a factor below 1.0 is dropped to 1.0 (`reverted=1`) when glucose is above 180 and delta is 3 or more.
  After the duration, there is no context. Both are tested.
- AIMI's `ContextInfluenceEngine` was NOT reused. It needs AIMI's DI and logger. Only its numbers were copied.
  The "unchecked" point in section 6b is now answered: the coupling is DI, logger and `LoopContext`.
- Not in step 4: SMB interval (+minutes), "prefer basal", the mode setting (conservative/balanced/aggressive), a UI list.
  The note replaces the UI list for now. The mode setting is left out to keep zero new settings.
- Code: `SimpleContext` (pure object), `SimpleShadow.contextTag`, one block in `OpenAPSBoostPlugin`. 17 tests in
  `SimpleContextTest` and 2 in `SimpleShadowTest`. The replay script prints a context summary.
- Not flashed yet. Needs a real day with a context note to be judged.

## 20. Three meals of 2026-11-05, first real PRESET-mode test (build 3f, WITHOUT step 4)

Build had the `simpleBolus` tag but no `simpleCtx` tag (0 context tags in the log). So the context part (step 4) was not tested.
No carbs were entered: the flow ran in PRESET mode for the first time. The user gave the bolus by hand.

| Note | Time | Manual bolus | BG at bolus | Flow confirm | Result |
|---|---|---|---|---|---|
| medium 15 | 05:14 | 4.5 U (05:17) | 134, +10 | 05:21 (+7) | BG 134 -> 246 at 06:34. Boost SMBs 06:00-06:33 about 5 U |
| big 15 | 06:36 | 4.0 U (06:38) | 246, +7 | 06:43 (+7) | IOB 11.8 (above max_iob 8). Peak 286 at 07:34, 232 at 09:29 |
| big 10 | 13:46 | 9.0 U (13:51) | 98, -2 | 13:59 (+4) | BG 98 -> 363 at 16:59. Second bolus 4.0 U at 16:42. 329 and falling at 17:49 |

What the flow did (facts):
- Mini pre-bolus 0 every time: the manual bolus was already given, so IOB was above the mini target. Correct by the rule.
- Burst at the confirm cycle 0 every time: the manual bolus is counted as delivered and is more than 40% of the preset.
  Meal 2 later showed a would-burst of 1.0-1.2 U (07:14-07:27), because the preset total (BIG 12.9 U) was still above delivered.
- Headroom grew to 3.0 U (meal 2) and 2.45 U (meal 3) as the preset became due. It was never needed: the gate was MAXSMB 0.45 U, not IOB.
- Meal 3: Simple would give 0.45 U (MAXSMB) in many cycles; Boost gave 0.05-0.20 U. Boost SMB total 14:25-17:49 was about 3 U while BG was 250-360.
- Open point: the burst is not part of `simpleGated`. It is a separate number in `simpleFlow`. A reader cannot see "burst after gates".

Pattern to check (hypothesis, not proven): three times (11-04 lunch, 11-05 06:00-07:30, 11-05 13:50-17:30) the BG stayed above 250 while IOB was
about 7 U. The IOB may be too high for what the insulin really does (site, insulin action curve, or ISF). Meal 3 had a new cannula from 11-04 18:22,
so a bad site is less likely this time. Do not tune doses from this. First look at ISF and the insulin curve.

Side notes:
- 11-04 21:52 note `fast small 0` is not a `simple` note. The flow did not react (NONE). A calculator bolus of 2.5 U at BG 115 (+13) was followed by a low of 61.
- The replay script showed one bolus twice (1 minute apart). Fixed (same units, start within 2 minutes = one bolus), 1 new test.

## 21. ISF and insulin curve check (2026-11-04 and 11-05 logs)

Question: was the engine ISF or the insulin curve wrong in the three high plateaus (IOB about 7 U, BG above 250)?

Settings seen in the log: profile ISF 60 mg/dL per U, carb ratio 6.2 g/U, max_iob 8, max_basal 4.0, basal 0.75 U/h.
The engine does not use the profile ISF. It uses dynamic ISF (`variable_sens`): about 12-14 at BG 300-360, about 18-25 at BG 100-200,
17.9 at the normal target (TDD 71 U/day, divisor 56, insulin peak 74 min). Check in the code: `insulinPeak = profile.iCfg.peak.coerceIn(30, 75)`,
so a real peak above 75 would be hidden. DIA is not printed in the log (the field `dia` in the profile line is 0.0).

Method (read only, `scratchpad/isf.py`, not in the repo): per 30 minutes, insulin that acted = sum of 5 x `activity` (from the IOB data line).
Implied ISF = -(BG change) / (insulin that acted). It is only valid when no carbs act, so only the falling windows count.

Result:
- Falling windows (carbs gone): implied ISF 13.6, 14.4, 17.2, 22.8 at high or middle BG, and 26-35 at BG 80-220 late on 11-04.
  Engine ISF in the same windows: 12-22. At high BG the engine ISF is right. At middle BG (100-220) the real ISF was about 1.5-2 times
  higher than the engine ISF (insulin works stronger than the engine thinks). Only 3-4 windows, so a hint, not a proof.
- Plateau windows: the BG rose by 10-80 mg/dL per 30 min while insulin that acted should have lowered it by 20-50. That is a carb or liver push
  of about +30 to +120 per 30 min for about 3.5 hours (11-04: sum about +350, 11-05 13:45: sum about +400). The insulin was acting.
- IOB stays near 7 U because the loop gave high temp basals (2.7 U/h while basal is 0.75; `hightempinsulin` 5.2 U) plus small SMBs.
  It is a steady flow of insulin, not stuck insulin. `netbasalinsulin` and `basaliob` are part of the IOB.
- 11-04 lunch: 55 g and 8.55 U (ratio 6.4 g/U) gave a push of about 350 mg/dL. At a real ISF of 25-30 and CR 6.2, 55 g would give about 270.
  So the push was about 30% more than the carb ratio predicts, and it lasted 3.5 h (slow tail).

Conclusion (hypotheses):
1. ISF at high BG is right. The curve is not the cause of the plateaus.
2. The plateaus are a long carb push that the bolus (given at the start) and the capped loop (IOB 8, SMB 0.45 U) do not match.
   The loop was limited by max_iob and by small SMBs while the temp basal ran at 2.7 U/h.
3. At middle BG the engine ISF is probably too low (insulin is stronger than the engine thinks). That fits the lows after meals
   (53, 69, 61): the engine expects the BG to stay higher and keeps dosing into the fall.
4. The insulin curve (peak 74) shows no clear error. DIA could not be checked from the log.

Consequences for Simple (no change made):
- The `SimpleSensLearner` only moves the multiplier within 0.8-1.2 and learns only from quiet cycles. A factor of 1.5-2 at middle BG is far outside, and the error depends on BG level, not on one number.
  Do not widen the range. First collect more falling windows.
- Candidate shadow log: engine ISF and `activity` in a tag, so the replay can compute the implied ISF without the full log. Not built.

## 22. Log field for the ISF check (step 3g, shadow only)

New tag, at the end of the reason text: `simpleIsf=<engineIsf>,<activity>,<iob>,<profileIsf>;`
- `engineIsf` = `variable_sens` of this cycle (mg/dL per U). `activity` = insulin activity in U per minute (first IOB entry).
  `iob` in U. `profileIsf` = plain profile ISF. A bad number is written as `NA`.
- The replay script (`simple_replay.py`) now prints "ISF check per 30 min": glucose change, insulin that acted
  (sum of activity x minutes), implied ISF and engine ISF. Only a falling window with no carbs is a usable sample (marked).
- Code: `SimpleShadow.isfTag`, one block in `OpenAPSBoostPlugin`. 1 Kotlin test, 3 Python tests.
- Not flashed yet. Old logs have no `simpleIsf` tag (for old days the full log can still be used, see section 21).

## 23. Plan: input sheet for meal and context (step 6a, UI only, no dosing change)

Goal: one "Simple" tile in the dashboard quick actions bar. It opens a bottom sheet that writes the SAME Care Portal notes as today
(`simple big 10`, `simple sport high 90`). The parsers, the shadow and Nightscout stay as they are. The user decided: plan first, then build.

Facts found in the code (checked):
- The four tiles (Advisor, Adjust, Meal, Context) are `DashboardQuickActionsBar`. It is used in `DashboardCircleTopCompose` (Compose hero)
  and in `CircleTopDashboardView` (older view). The AIMI "Meal" and "Context" tiles open AIMI activities. They are not reused.
- Actions come from `DashboardHeroCommands`, implemented in `DashboardShellController.createHeroCommands`. The controller has `persistenceLayer` and `activePlugin`.
- `plugins:aps` has no Compose screen (its activities are XML). The dashboard in `plugins:main` is Compose. So the sheet lives in `plugins:main`.
- A note is stored with `persistenceLayer.insertOrUpdateTherapyEvent(TE(type = NOTE, note = ...))` (same as the Garmin mode code).
  NS sync of therapy events is automatic.

Design:
1. Pure logic in `plugins:aps` (`SimpleAnnounce`): builds the note text, parses `simple off [meal|context]`, reads the active meal and context
   for the "Active now" line. Round trip tested: every note that the sheet writes is read back by the existing parsers.
2. Cancel: a note `simple off` cancels the meal and the context that started before it. `simple off meal` and `simple off context` cancel one.
   A newer note after the off counts again. A future off note is ignored. Done in `SimpleMealPlan.pickActive` and `SimpleContext.pickActive`
   (one helper, so both behave the same). Without this, a wrong entry can only be undone by deleting the Care Portal entry.
3. Sheet (`plugins:main`, Compose, theme and spacing from `AapsTheme`/`AapsSpacing`, no hard-coded colors):
   - Meal: none / small / medium / big / pizza (these are insulin sizes, so the labels say sizes, never meal names).
   - Eat in: 0, 5, 10, 15, 20, 30 min. Only shown when a meal is chosen.
   - Context: none / sport / ill / stress / alcohol. Level (low, medium, high) and duration (60, 120, 180, 240 min) only when a context is chosen.
   - "Active now" lines for the meal and the context with the time left, and a Cancel button for each.
   - Send writes up to two notes (meal and context). Nothing is sent when both are "none".
4. Tile: a 5th tile "Simple" in `DashboardQuickActionsBar`, shown only when a callback is given (default none). The Compose hero gives it only if the active APS is
   Boost (the Simple shadow runs inside it). The older `CircleTopDashboardView` does not get the tile in this step (open point).
5. Wiring: `DashboardHeroCommands` gets one member with a default value (`simple: SimpleAnnounceActions? = null`), so other implementers still compile.
   The controller implements it with `persistenceLayer` (suspend calls inside the sheet's coroutine scope).
6. Strings only in the English `values/strings.xml` of `plugins:main`. No string is built by joining pieces in code; the note text is a machine format, not a UI string.
7. Tests: `SimpleAnnounceTest` (round trip, off rules). Compile `:plugins:main` and run the Simple and Boost tests.
   The user flashes and tries the sheet. Nothing is called "working" before the user confirms.

Not in this step: a button inside the bolus calculator (touches a shared screen, later), a tile in the older view, the active dosing (step 6b).

### 23.1 Status of step 6a (built, not tried on a device)

Built as planned: `SimpleAnnounce` (note text, `simple off [meal|context]`, active summary) with 9 tests, cancel rule in `SimpleMealPlan.pickActive` and
`SimpleContext.pickActive`, `DashboardSimpleSheet` (bottom sheet), `SimpleAnnounceActions` (interface, implemented in `DashboardShellController`),
a 5th tile in `DashboardQuickActionsBar` (only with a callback), and English strings in `plugins/main`.
Checked: the Simple and Boost unit tests pass and `:plugins:main` compiles (`bundleAndroidMainClassesToCompileJar`).
NOT checked: the full CI command, the app link step, and the look and behaviour of the sheet on the phone.
Known limits: the tile is only in the Compose hero (not in `CircleTopDashboardView`); "Active now" reads only Care Portal notes
(not the Notes field of a carbs entry); the sheet is not shown for other algorithms than Boost; a note written by the sheet has `enteredBy = "Simple"`.

### 23.2 Step 6a, part 2: Simple in the overview and in the bolus wizard (built, not tried on a device)

Correction: the three AIMI buttons the user means (Advisor, Meal, Context) are `AimiQuickTile` in the shared overview
(`OverviewScreenStacked`, `OverviewScreenSplit` in module `ui`), not in the older dashboard bar of 23.1. Both places now have the Simple control.

- The shared screens cannot see `plugins:main`. So `core:ui` has `SimpleAnnounceHost` + `LocalSimpleAnnounceHost` (same idea as `ScreenOpener`):
  `isAvailable` and a composable `Sheet(onDismiss)`. Default = unavailable, so no control is shown (no dead button).
- `ComposeMainActivity` provides the host (`SimpleAnnounceHostImpl` in `plugins:main`). It is available while Boost is the active APS.
  `SimpleAnnounceActionsImpl` (notes in and out) is now one class, used by the host and by the older dashboard controller.
- Overview: a "Simple" tile under the AIMI tiles (own column in the split layout when AIMI is not active). It opens the sheet.
- Bolus wizard: a "Simple" text button in the top bar, left of the settings icon. It opens the same sheet. Wizard logic and bolus are not touched.
  The sheet writes Care Portal notes; after Send the user goes on with carbs and bolus as before.
- New string `simple_btn` in `core:ui` (English only).

Checked: `:app:compileFullDebugKotlin` passes.
Not clean, and not caused by this change:
- `:ui:compileKotlinIosArm64` fails in `GraphUtils.kt` (`@Volatile` unresolved). The file is unchanged by us.
- `:ui:testAndroidHostTest`: 17 tests fail WITH and WITHOUT our `ui` changes (checked by stashing them): `OverviewScreenVariantsTest`,
  `OverviewGlassChromeTest`, `QuickLaunchResolverTest`, `SearchIndexBuilderTest`, `TreatmentViewModelTest` (timeouts waiting for status items and others).
  A second run showed 18 (one more timing test, `StatusViewModelTest`), so there is some flakiness.
Not checked: the full CI command, the look of the tile and the wizard button on the phone.

### 23.3 Fix: the Simple control was hidden for "Boost V6"

"Boost V6" is `OpenAPSBoostV5Plugin`. It calls the same engine (`OpenAPSBoostPlugin.runEngine(..., v5Active = true)`), so the shadow already ran for it,
but the visibility check only knew `OpenAPSBoostPlugin`. Now `isSimpleShadowHost(aps)` is true for both. `:app:compileFullDebugKotlin` passes. Not tried on a device.

## 24. Open decision: users who want Boost but not Simple

Facts (checked in the code): the Simple shadow runs in `OpenAPSBoostPlugin.runEngine` for EVERY user of Boost and Boost V6.
It never changes the dose. What it does cost: about 600 characters more in the APS `reason` text of every cycle (uploaded to Nightscout),
4 small DB reads per cycle (notes, carbs, boluses), and one saved learner string. There is no switch to turn it off.

Options:
- A. A switch "Simple shadow" (one new BooleanKey, with the schema list updated). Off = no tags, no reads, no tile. Small. Good while it is shadow only.
- B. A separate APS plugin "Simple", a thin class like `OpenAPSBoostV5Plugin` that calls the same engine with its own flag. Needed anyway for step 6
  (active dosing must be a deliberate choice, never silent for Boost users). It needs registration: DI, plugin list, `GraphScopeStabilityTest` golden list, `prefs-schema.txt`.
- Recommendation: A, then B when step 6 starts.
- Decision of the user (2026-11-05): A is NOT needed now. Nothing is committed until the work is finished, so no other user runs this code before then.
  A must be built BEFORE the first commit (default OFF for other users). It is a pre-commit item, not a to-do for now. B waits for step 6.
- 2026-12-03: A is built (setting `simple_shadow_enabled`, default OFF). The Simple plugin runs without it. Not tried on a device yet.

## 25. First day with the sheet, the context tag and the ISF tag (2026-11-05 evening, 11-06 morning)

The user used the sheet (button) for: a meal note 18:57, a context at 21:04 (alcohol, medium, 120 min), a meal note 07:29 on 11-06.
At 18:50 the user changed the APS from "Boost" to "OpenAPS BOOST V6" (log: `PLUGIN_ENABLED`). The tags `simpleCtx` and `simpleIsf` run on both.

What worked (from the log):
- The sheet notes were read by the shadow: `simpleCtx=ALCOHOL,MEDIUM,119,0.675,0` at 21:05, then 110, 95, 80 ... minutes left, and `NONE` at 23:05 (120 min). 
  Factor 0.675 = 0.75 x 0.90 (IOB above 3 U), 0.638 = 0.75 x 0.85 (BG under 110), 0.750 at BG 114 and IOB under 3 U. This is as designed.
- The meal notes started the flow (ARMED 19:00 and 07:34, offset 15 and 10, PRESET mode).
- `simpleIsf` is in every cycle and the replay "ISF check" works on it.

Meal 18:57: BG 249, IOB 7.8. The user gave 6.0 U with the insulin dialog (no carbs, no wizard). IOB went to 13.6 (max_iob is 8).
BG 249 -> 114 in 65 min -> 87 at 21:00 (IOB 3.6). The user ate 10 g at 20:56 (carb dialog), the flow switched to ENTERED.
The flow confirm came late (20:19-20:29, a bounce at BG 114-119), not from a meal rise.
Meal 07:29: 9.0 U (insulin dialog) at BG 102. BG peaked at 173 (09:54), IOB 8.7 -> 3.3. Flow confirmed 07:39 (+10). Mini 0 (IOB high).
Headroom grew to 3.0 U and was not needed (engine request 0 for two hours). A good result; it shows nothing about the shadow.

ISF check with the new tag (implied ISF from the real glucose vs engine ISF), falling windows with no carbs:
| window | BG | insulin that acted | implied ISF | engine ISF |
|---|---|---|---|---|
| 11-05 19:00 | 245 -> 195 | 2.41 U | 20.7 | 9.0 |
| 11-05 19:32 | 195 -> 117 | 2.51 U | 31.1 | 9.6 |
| 11-05 20:32 | 119 -> 87 | 1.84 U | 17.4 | 11.7 |
| 11-05 22:05 | 113 -> 92 | 0.63 U | 33.2 | 18.0 |
Together with section 21 this is now 7 falling windows: the real ISF is 1.5 to 3 times the engine ISF at BG 90-250, and about equal at BG 300+.
In the evening the engine ISF was 8-12, in the morning 25-37 (circadian ISF and TDD). So the engine thought the insulin was weak,
while the glucose fell fast. Hypothesis: the engine over-estimates the need in the evening and in the fall after a manual bolus. The 10 g of carbs at 20:56 likely prevented a low.
Still not proof: the carb activity of the earlier meals is not zero, and basal and temp basal are inside "activity".

Open: look at the circadian ISF and the TDD part of `calculateBoostIsf` (not changed, not Simple code). No dose rule is drawn from this.

## 26. Reading `calculateBoostIsf` and the circadian ISF (Boost code, NOT changed)

How the ISF is built (`OpenAPSBoostPlugin.calculateBoostIsf`, `DetermineBasalBoost`):
1. TDD blend: `W8H = (1.4 x TDD4h + 0.6 x TDD(8h..4h)) x 3`. If `W8H < 0.75 x TDD7d` the 7-day value is pulled down; else
   `TDD = 0.33 x W8H + 0.34 x TDD7d + 0.33 x TDD1d`, then x the shared dyn-ISF factor (100%).
2. `ISF at target = 1800 / (TDD x ln(99/56 + 1))`, then divided by `ratio = clamp(TDD24h / TDD7d)` (autosens limits).
3. `variable_sens = ISF at target x (1 - (1 - scaler) x 0.7)`, with `scaler = ln(target/div + 1) / ln(BG/div + 1)`: the ISF drops as BG rises (BG is capped at 300 and then grows slowly).
4. In `determine_basal` the circadian factor (hour of day, a cubic per time block) multiplies `variable_sens` when `enableCircadianISF` is on.

Finding 1 (TDD counts manual meal boluses as resistance). Every unit given in the last 4 h adds about 1.4 U to the blended TDD
(1.4 x 3 x 0.33), every unit in the 8h..4h window adds about 0.6 U. SMBs count the same. Real log values (11-05 evening):
7D = 56.6, but TDD4h = 24.6 and TDD(8..4h) = 13.2 at 19:01 after the 6 U bolus -> blended TDD 80 -> ISF at target 14.2.
With TDD = 7D the same formula gives 31.2. The implied ISF from the real glucose in the falling windows was 17-31 (section 25), the engine used 8-12.
So the TDD part gives a 2-2.5 times too low ISF just after large meal boluses. This is a feedback: a big bolus -> lower ISF -> a bigger engine dose.
Morning example: TDD4h = 18.2 already at 07:01, ISF at target 33 -> 28.6 within one cycle after the 9 U bolus at 07:29.

Finding 2 (circadian factor by hour, my calculation from the formula): 0h 1.33, 1h 1.16, 2h 0.82, 3-7h 0.61-0.80, 8h 0.49, 9h 0.62, 10h 0.80, 11h 0.67,
12h 0.84, 13h 1.06, 14h 1.34, 15-22h 1.00, 23h 1.82 (it is 1.00 at exactly 22:00 and about 1.7 right after). It is a step per full hour, with big jumps
(7h 0.80 -> 8h 0.49, 22h 1.00 -> 23h 1.82). A factor under 1 means a lower ISF (more insulin). There is no carb-free morning window yet, so the real
morning ISF cannot be compared. The evenings (15-22h) are not touched by it, so the evening gap in Finding 1 is NOT the circadian part.

Log gap found and fixed: `simpleIsf` showed `variable_sens` before the circadian factor. It now has a 5th field, the factor (1.0 when off), and the replay
multiplies the two. Old logs have no 5th field (the replay treats it as 1.0 - wrong for the hours 0-14 and 23).

Possible next steps (all Boost code, user decides, nothing changed): (a) replay what-if: the ISF with TDD = 7D on the past windows, compared with the implied ISF;
(b) leave manual boluses (or the engine's own SMBs) out of the 4h and 8h terms; (c) smooth the circadian curve. Only (a) is read-only.

## 27. Rück­blick-Test "TDD = 7-day value" (read only, `analyzer/scripts/isf_whatif.py`) and a CORRECTION of section 26

Tool: `analyzer/scripts/isf_whatif.py --log <AAPS log files>` (plain AAPS logs, no Simple tag needed, 11 tests in `analyzer/tests/test_isf_whatif.py`).
It takes 30-minute windows with falling glucose, COB 0 and 0.5-6 U of insulin that acted, and compares the implied ISF with the engine ISF (log value x circadian)
and three variants: alt1 = TDD is the 7-day value, alt2 = alt1 and the 24h/7d ratio = 1, alt3 = alt2 and the DeviationSens ratio = 1.
Windows with an impossible insulin sum (17-31 U in 30 min, a stale `activity` value) are dropped. This removed four bad windows from the first run.

Data: 23 windows from 2026-11-03 to 11-06.

| | mean abs ln(model/implied) | engine too low in |
|---|---|---|
| engine (log) | 0.562 | 17 of 23 |
| alt1 TDD = 7D | 0.535 | 15 of 23 |
| alt2 + ratio = 1 | 0.537 | 14 of 23 |
| alt3 + DeviationSens = 1 | 0.495 | 12 of 23 |

Reading it:
- The 7-day TDD alone helps only a little. In the evening of 11-05 the engine ISF was 9-10 and alt1 gives 12.6-14.2, the implied value was 10.8-33.5.
  CORRECTION: section 26 said "the same formula with TDD = 7D gives 31.2". That compared ISF-at-target only, and left out the other two
  divisors. The real change is about 1.4 times, not 2.2 times.
- The engine ISF is lower than the implied ISF in 17 of 23 windows, the median gap is about 1.5 times, but the single windows are noisy (0.4 to 3.7 times).
  Even all three changes together leave it too low in 12 of 23. So no single factor explains the gap. This is a hint, not a proof.
- DeviationSens (`DeviationSensAnalyzer`, limits 0.7 to 1.3): over 3,993 cycles of these days the ratio was 1.3 (the upper limit) in 41%, 1.1-1.2 in 45%, 1.0 in 10%
  and under 1.0 in 4%. So the user is rated "resistant" in 86% of the cycles. Example 11-05 19:19: mean deviation +129.7 mg/dL, 82 of 95 clean entries.
  Likely cause (hypothesis): meals given as insulin only (insulin dialog, no carbs) make the glucose rise above the expected curve, and the analyzer reads that as resistance.
  This also fits the dawn/evening picture from section 25. It is the biggest single bias found so far and it is not Simple code.
- The model check column of the tool (log value / formula) is 0.77-1.67 and not 1.00, so the formula alone does not reproduce the log. The variants therefore scale
  the logged value by the change of each factor. Conclusions about absolute ISF values should not be drawn from this.

Open (Boost code, nothing changed): (1) why DeviationSens sits at its upper limit so often, and whether carbs entered with the meal change it;
(2) a window-level check with more carb-free fall data (the sample is small and noisy).

## 28. Step 5: Analyzer plugin `simple` (built, not run in Docker)

Built in `analyzer/`:
- `scripts/generate_simple_data.py` (scans the constants in `openAPSSimple/*.kt`, 37 found) and `scripts/generate_simple_settings_paths.py` (empty: there are no settings).
  Output in `data/`: `simple_parameters.json`, `simple_param_lookup.json`, `simple_context_compact.txt`, `simple_context_for_ai.json`, `simple_settings_paths.json`.
  Every constant is OFF-SCREEN (`ui_available = false`), so the existing prompt rule stops the AI from proposing to change one.
- Hand-written `data/simple_context_for_ai.md` (what Simple is, the note vocabulary, tags, how to read the shadow data, rules for suggestions).
- `backend/simple_shadow.py` (new, pure functions: tag parsing, summaries, prompt text). The tag code moved here from `scripts/simple_replay.py`, which imports it.
  The Dockerfile copies it.
- `backend/app.py`: registry entry `simple`, a rules block, and `simple_shadow_block`: for plugin `simple` it reads the last 1-3 days of Nightscout
  devicestatus, parses the tags and adds the summary to the AI prompt (cycles, dose sums, gate limits, flow stages, contexts, manual boluses, ISF windows).
- `frontend/index.html`: "Simple" in the plugin list.
- `README.md`: a short section.
- Tests: 34 in `analyzer/tests` (all pass), including: the data files equal a fresh scan of the Kotlin code, the numbers in the md equal the code,
  the plugin is registered in backend, frontend and Dockerfile, the summaries.

Checked: unit tests, `py_compile` of `app.py`, `simple_shadow_block` with a fake Nightscout answer, the replay CLI on a real log.
NOT checked: the Docker image, the real FastAPI app (`fastapi` is not installed here), a real AI call, the Nightscout size/time of a 3-day devicestatus read.
Decision recorded: the Simple plugin gives observations and usage advice, no settings proposals (there are none). Proposals for Boost settings stay in the Boost plugin.

## 29. Step 6: the ACTIVE plugin "Simple" (built, NOT tried on a device)

Decisions of the user (2026-11-07), asked before the build:
1. Scope: scaling of the SMB PLUS the preset mini pre-bolus and burst. NOT the extra IOB headroom (stays shadow only).
2. Activation: a separate APS plugin "Simple" (OpenAPS Simple) in the APS list. Boost and Boost V6 are not changed and never dose through Simple.
3. Extra hard limit: the Simple SMB is held between 0.5x and 1.5x of the engine SMB.

What is built:
- `OpenAPSSimplePlugin` (thin, like Boost V6): calls `OpenAPSBoostPlugin.runEngine(..., v5Active = true, simpleActive = true)`, forwards constraints, lifecycle and the
  glucose/ISF getters to the engine, and shows the Boost V6 settings screen (same preferences). Registered with `@IntKey(241)` (240 is Autotune). Strings in `plugins/aps` `values/strings.xml`.
  The engine knows the plugin through a provider, so `engineActive()` is true while Simple is selected.
- `SimpleActive.decide` (pure rules, 17 tests). Per cycle, on the engine dose AFTER the V6 override:
  - Any engine block (SMBOFF, CUMCAP, ASLEEP, BOOSTOFF): the engine dose stays, nothing is added.
  - Scale = UAM boost x context / learned sensitivity, held to 0.5x..1.5x. An engine dose of 0 stays 0. A raise is held to the max SMB size, but never below the engine dose.
  - Extras = preset mini pre-bolus + burst (the flow gives none in ENTERED mode, i.e. when carbs were entered for the meal).
  - The total is held to the IOB room (`max_iob - IOB`, no meal headroom) and the room under the cumulative 60-minute SMB cap. These two never cut the engine dose itself.
  - Low guard: inside the post-rescue window (recent low under 75) or glucose under 90, no raise and no extras. A lowering factor still works.
  - The result is rounded down to the pump step. An unchanged dose is returned exactly.
- Engine seam in `OpenAPSBoostPlugin.runEngine`: after the shadow tags, `if (simpleActive)` calls `SimpleShadow.activeDecision` and sets `rT.units`. Anything that throws leaves the engine dose.
  The temp basal is never touched by Simple.
- New tag `simpleAct=<engineU>,<scale|NA>,<scaledU>,<extraU>,<sentU>,<limit>;` (only with this plugin). The shadow tags stay as they are. `simpleFinal` is the ENGINE dose, so
  `simpleAct` shows what Simple changed. The Analyzer (`simple_shadow.py`, replay, context text) reads and sums it, with tests.
- The Simple sheet and tiles also show for this plugin (`isSimpleShadowHost`).

Checked: `SimpleActive` unit tests (16), `SimpleShadow` tests (incl. the active decision and stale-flow reset), the whole `plugins:aps` host test suite, `:app:compileFullDebugKotlin`,
`GraphScopeStabilityTest`, `RawPreferenceStoreScanTest`, `PreferenceKeySnapshotTest`, 37 Analyzer tests. A stale flow value could leak extras into the next cycle: found while writing the code, fixed
(reset at the start of each cycle) and tested.

NOT checked, and why this matters:
- No test runs `runEngine` end to end (it needs the whole app). The seam is small and guarded, but the real behaviour on a phone is unproven.
- Not run on a device. Not run: the full CI command of CLAUDE.md (the `ui` module has 17 failing tests that also fail without our changes), the iOS compile (`ui` fails in `GraphUtils.kt`, not ours).
- The pump and the loop still apply their own constraints after the engine (max IOB, max bolus). Simple does not replace them.
- Boost V6 auto-configuration (`maybeAutoConfigure`) runs only in the V6 plugin. With Simple selected it does not run; the existing V6 settings stay as they are.
- Open before the first commit: the shadow off-switch for other users (section 24, option A), because Boost and Boost V6 still run the shadow for everybody.

Suggested first use (a suggestion, not therapy advice): keep Boost V6 selected until the shadow data of several more days looks right; then select Simple for a short, watched period, and read the `simpleAct`
lines with `scripts/simple_replay.py`. The user can switch back to Boost V6 at any time. Nothing is called "working" until the user has tested it.

## 30. Context hold: the context replaces the hand-set temp target (shadow only)

**Why.** On 2026-11-07 the user played table tennis. He set a temp target of 180 for 3 hours and also the sport
context. The temp target turned Boost off (`BOOSTOFF`) and raised the target. The sport context only scaled the
dose by 0.85 (in shadow). The glucose rose from 180 to 309 anyway (effort raises glucose). The user said he would
replace the temp target by the context, if it could do the same job. He sets 180 for sport and 150 for hard
physical work. A factor of 0.85 alone is much weaker than a temp target, so it needs a floor.

**What was built (shadow only).**
- New context `work` (`simple work [low|medium|high] [minutes]`, default 240 min). Factors 0.97 / 0.95 / 0.90.
- Each kind may have a floor (`Kind.holdBelowMgdl`): sport 180, work 150. The others have none.
- While the glucose is under the floor, the context is "holding": the shadow would-dose
  (`simpleGated`) is cut to half (`SimpleContext.HOLD_SCALE = 0.5`), on top of the factor.
  At or over the floor there is no hold. The old rule stays: a lowering factor drops to 1.0 when the glucose is over
  180 and rising (delta 3 or more).
- `simpleCtx` has a 6th field: `simpleCtx=<KIND>,<LEVEL>,<minutesLeft>,<factor>,<reverted>,<hold 0/1>;`.
  The Analyzer reads it (the old 5-field form still parses) and counts the hold cycles per context.
- The input sheet has a "Work" chip. The note text is the same as before (`simple work`).

**What it does NOT do yet.**
- The active layer (plugin Simple) does not use the hold. It uses only the factor. So the temp target is still
  needed there, and with Boost and Boost V6.
- The floor is the same for all levels. The levels only change the factor.
- No limit on the length of a hold. The context ends after its duration (sport 120 min, work 240 min).

**How to check.** Use the context for some sport days WITH the temp target as before. Compare `simpleGated` (shadow,
with hold) with the engine dose. If the hold would have fitted the days, then try Simple active without the temp
target, in a short observed time. Nothing is proven until then.

**Checks done.** Unit tests for the parse, the floors (179/180, 149/150), the other contexts (no hold), the gated dose
under the hold and the next cycle, and the Analyzer parse. `:app:compileFullDebugKotlin` passes.

## 31. Option (b) as a shadow field: Boost ISF without boluses in the 4 h and 8 h terms

**Decision (user, 2026-11-08):** log it first, change nothing in Boost.

**Why.** The Boost TDD blend is `0.33 x W8H + 0.34 x 7D + 0.33 x 1D`, with `W8H = (1.4 x TDD4h + 0.6 x TDD(8h..4h)) x 3`.
A meal given as insulin only (no carbs entered) puts a large bolus into the last hours. Boost reads this as more
insulin use, so the ISF gets lower and the engine doses more after the meal (section 27).

**What the code can do.** `TddCalculator.calculateDaily` gives `basalAmount` and `bolusAmount` per window. It does
NOT tell manual boluses from SMBs: both are in `bolusAmount`. So the two are left out together. (The user's
option (b) asked for both, so this fits.)

**What is logged.** `SimpleTddNoBolus` (pure object) and the tag
`simpleTdd=<W8H>,<W8H no bolus>,<TDD>,<TDD no bolus>,<ISF at target>,<ISF at target no bolus>,<bolus share of the last 4 h>;`
(`simpleTdd=NA;` when a number is missing). Method: each of the two recent windows keeps its basal part (basal and
temp basal). Its bolus part is replaced by the 7 day average bolus rate (7D bolus / 24 h) times 4 h. Then the same blend,
the same 75 % rule, the same adjustment factor and the same ISF formula as Boost. The "ISF at target" is before the
temp target step, the DeviationSens ratio, the scaler and the circadian factor, so the two numbers are directly
comparable and their ratio is the effect of option (b) alone.

**Why replace and not delete.** Using the basal part alone would make W8H much smaller than 7D and 1D, which still
hold boluses. That would cut the TDD for the wrong reason. The 7D average bolus rate keeps the scale.

**Where.** `OpenAPSBoostPlugin.calculateBoostIsf` computes it (read only, inside `runCatching`, after the sens ratio).
The Boost TDD values are used as before. The tag is appended in the Simple shadow block. The Analyzer parses it
(`tdd_stats`: median and max ISF ratio, mean bolus share) and `simple_replay.py` prints it.

**How to read it.** If the median ratio is near 1.0, the boluses of the last hours change the ISF little and (b) is not
worth doing. A ratio of 1.2 to 1.4 right after meals would confirm the effect. Then compare with the implied ISF in the
falling windows (section 27) before any change to Boost. Nothing here is proven yet.

**Checks done.** 7 unit tests (same TDD when the bolus rate is the average, lower TDD and higher ISF after a meal bolus,
the ISF formula with scale and ratio, the 75 % rule, the adjustment factor, NA for bad numbers, the tag shape), the
Analyzer parse and stats, the data files regenerated (44 constants). `:app:compileFullDebugKotlin` passes. Not run on a
device.
