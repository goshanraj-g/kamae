# Kamae iOS UX review: logging speed vs. competing apps

Scope: the iOS app (SwiftUI, `ios/Kitae`) at `main` `c65e244`, build 1.0 (7) (2026-12-24). Paths below are relative to `ios/Kitae/` unless they start with `shared/`. I counted taps from the code, not on a device. The focus is the lifter described in the brief: 4–5 sessions a week, one hand, fatigued, no time to read.

Legend: **✓** exists · **◐** partial or workaround · **✗** missing

---

## Part A: How Kamae works today

### A1. Model in one paragraph
A plan has training days. Each day has exercises with planned sets. **When a workout finishes, the done sets' reps, weight and type are copied back into the day's planned sets** (`shared/.../database/Plans.kt` `applyWorkout`, called from `Workouts.finish`). So the next workout of that day starts prefilled with what was actually done last time. Kamae has no separate "target" and no separate "previous" value: the plan *is* the previous session. Every edit during a workout is written to SQLite straight away and then read back (`Model/Workout.swift` `save`).

### A2. Flows

| Flow | Current behaviour | Taps (from code) | Refs |
|---|---|---|---|
| **Start today's planned day** | Today opens on the "up next" day: the day after the last one with a done set. A big **Start** button opens the workout full-screen with every planned set prefilled and not done. | **1** | `Today/TodayView.swift` `startButton`; `App/AppModel.swift` `startWorkout`, `selectedDay`; `shared/.../Workouts.kt` `start` |
| Start another day | Tap a day chip, then Start. If another workout is still going, a Finish dialog comes first. | 2 (+dialog) | `TodayView.dayChips`, `finishQuestions` |
| **Resume** | The workout is on disk all the time. On relaunch, `reload()` picks up an unfinished workout **started today or yesterday**. It doesn't open the workout on its own. A tab-bar accessory shows "Push A · 12:03 · 6/15 sets" and the rest countdown, and Start reads **Continue**. The rest timer is restored too (`RestTimerStore`). | **1** | `AppModel.reload`; `Workouts.active` (`date >= today-1`); `Workout/WorkoutAccessory.swift`; `Model/Workout.swift` init |
| **Repeat a workout** | ◐ There's no "repeat" in History. Starting the same day does the same thing, because the day holds last time's values. An empty workout can't be saved as a day: "Add to day" is only offered when the workout has a day. | — | `Workout/FinishQuestions.swift` (`hasDay`) |
| **Empty workout** | "or start an empty workout" link under Start. Each exercise you add starts with **one** set copied from the last time it was done. | 1 | `TodayView.emptyWorkoutButton`; `Workouts.addSetLikeLast` |
| **Find an exercise** | A searchable list of 203 seeded exercises plus your own, grouped by muscle, with muscle filter chips. The picker shows the **5 most recent** exercises at the top while the search is empty. **Matching is `name.localizedStandardContains(query)`**: a case- and diacritic-insensitive substring match on the name only. There are no aliases, abbreviations or word-order tolerance ("bench incline" ≠ "Incline Bench"), no equipment filter and no fuzzy matching. With no results you get "No 'x'" and an offer to **create an exercise with the typed name**. | 1 to open, then type, then 1 to pick | `Exercises/ExerciseGroups.swift:23-27`, `Plans/ExercisePicker.swift`, `Exercises/ExercisesView.swift` |
| **Create a routine/day** | Today ✎ or Plans ▸ + ▸ name ▸ Create. A new plan offers day-name chips (Push, Upper…). Then "Add exercise to X" ▸ picker ▸ tap. The picker **closes after each pick**, so there's no multi-select. A new exercise's sets are **copied from the last time it was done**, else 3 × 12 @ 20 kg/45 lb. You edit a planned set by tapping its row, which opens a sheet with fields and ± steps. Reordering is drag, or context menu up/down. | New plan ≈ 4 taps + name. Each exercise ≈ 2 taps + search. | `Plans/PlansView.swift`, `Plans/PlanEditView.swift`, `Plans/PlanEditor.swift` `addExercise`; `shared/.../PlanEdits.kt` `suggestedSets` |
| **Log a set** | Reps and weight fields are prefilled from the plan (= last done). The ✓ circle (44 pt) ticks the set with a success haptic. **Rest starts automatically**, except after the workout's last undone set. Editing: tap a field, use the number pad, and a bar above the keyboard with **−5/−2.5/+2.5/+5** (same numbers in kg or lb) and **−1/+1** reps, then tap ✓ (✓ also closes the keyboard). Changing one set's weight **doesn't carry to the sets after it**. | **1** per set as planned. Changed weight ≈ 2 + typing. | `Workout/SetRow.swift`, `Workout/WorkoutView.swift` `keyboardBar`; `Model/Workout.swift` `toggleDone`; `shared/.../WorkoutProgress.kt` `restAfterTicking` |
| **See previous performance in the workout** | ◐ There's no "previous" column or ghost value. The prefilled numbers *are* last time's, **for that day** (Push A's bench, not Push B's), but nothing labels them, and once you type over one the old value is gone from view. Tapping the exercise title pushes the exercise page inside the workout. It shows a chart, best sets and the last 10 workouts with every set. | 1 + scroll + 1 back | `WorkoutView.exerciseSection` (NavigationLink), `Exercises/ExerciseDetailView.swift` `recent` |
| **Rest timer** | A bottom capsule next to Finish (thumb zone) with a countdown, **pause/resume, −15 s, +15 s, skip**. Rest length comes from the set, then the exercise, then the default, and a set can override it in its options sheet. Also shown: the tab accessory while minimised, a Lock Screen/Dynamic Island **Live Activity** with the next exercise and set ("10 × 17.5 kg"), a "Rest over" notification, and a warning haptic in the app. | 1 per control | `Workout/RestTimerBar.swift`, `Workout/LiveRestActivity.swift`, `Workout/RestAlerts.swift`, `Workout/SetOptionsSheet.swift` |
| **Replace an exercise mid-workout** | **✗ Not there.** The day's own exercises can't even be removed from a workout: ⋯ ▸ Remove only appears on exercises added during the workout (`!exercise.isInDay`). | — | `WorkoutView.exerciseSection` |
| **Add an exercise mid-workout** | ✓ "Add exercise" at the end of the list ▸ picker (recents first) ▸ tap. It adds **1 set** like the last time it was done. Use + to add more. At Finish you're asked "Add to {day}" or "Only this workout". | 2 + search | `WorkoutView.addExerciseButton`; `Workout.addExercise` |
| **Set types** | ✓ Warm-up, Standard, Failure, Drop set and Rest-pause, labelled W1 / 01 / F1 / D1 / R1 and numbered per type. Warm-ups always sort first, and they're left out of records and muscle volume. To change a type: tap the set label ▸ sheet ▸ type ▸ Done. | 3 | `Workout/SetOptionsSheet.swift`, `Workout/SetSections.swift`, `Model/Training.swift` `SetType` |
| **RPE/RIR** | ✗ No UI. The database stores `rir = 2` on every set ("Kitae for Android stores with each set but doesn't ask for yet"). | — | `Database/Sessions.swift:30`; `Workouts.kt` `DEFAULT_RIR` |
| **Supersets** | ✗ None. | — | (no match for superset anywhere in the source) |
| **Plate calculator** | ✗ None. | — | — |
| **Undo** | ◐ Tap ✓ again to untick. This doesn't cancel the rest that started. Swipe-left delete is **immediate, with no confirm and no undo** (the gesture is carefully tuned, and it has UI tests). You recover with +, which copies the exercise's last set. Discarding a workout asks for confirmation. | — | `Workout/SwipeToDelete.swift`, `KitaeUITests/SwipeSetTests.swift` |
| **Finish** | Dialogs in order: "N sets aren't done" ▸ **Keep as skipped** (plan unchanged) or **Remove from plan**; then, if you added sets, "Add to {day}" or "Only this workout". Then a summary: time, sets, energy, **new bests**, muscles. | 1–3 | `Workout/FinishQuestions.swift`, `Workout/WorkoutDoneView.swift` |
| **Edit a completed workout** | **✗ Read-only.** History and the workout page offer Delete, plus "Edit {day}", which edits the *plan*, not the workout. | — | `History/WorkoutDetailView.swift`, `History/HistoryView.swift` |
| **Review progress** | Exercise page: a chart of the **heaviest set's weight** (least help on assisted machines, or most reps/seconds without weight) over the **last 12 workouts** (`MAX_POINTS = 12`), labelled "+5.0 kg since September". Tiles for Heaviest set (× body weight) and Most reps. The last 10 workouts. Workout summary: new bests vs. the previous best. You tab: totals, this week, a 7-day muscle map and a 16-week heatmap. **No e1RM, no volume/tonnage, no rep-PRs (best at N reps), no date range, no PR badge during the workout.** | Exercises tab ▸ search ▸ tap | `Exercises/ExerciseDetailView.swift`; `shared/.../Exercises.kt` `ExerciseProgress`, `ExerciseRecords`; `You/YouView.swift` |
| **Exercise info accuracy** | 203 seeded exercises, each with steps, primary and secondary muscle maps, an animated figure and an energy model. You can add your own (muscle group, held or not, uses weight or not, rest, steps, link). Notes, such as seat height, show under the exercise name during workouts. A few names are generic, e.g. seed key `dumbbell-curls` is named "Curls". | — | `Database/Seed.json`, `Exercises/ExerciseEditor.swift`, `CHANGELOG.md` |
| **Persistence & upgrades** | SQLite with exported Room schemas (v8–10) and migrations in `shared/.../Migrations.kt`. The rename from Kitae to Kamae kept all data (CHANGELOG 1.0 (5)). New seed exercises don't duplicate ones you made. Backups work across platforms, with an optional auto-backup after each workout, and a restore saves a copy of the current data first. | — | `Backup/`, `You/BackupRows.swift`, README |

Screenshots checked: `docs/screenshots/today-light.png`, `workout-light.png` and `exercise-progress-light.png`. They match the code: big 56–60 pt set rows, ✓ on the right, the rest capsule and Finish at the bottom, the + add-set button at the top right of each exercise header.

---

## Part B: Competitors

### Strongest patterns
| Pattern | Who | Source |
|---|---|---|
| **PREVIOUS column** showing last session per set, sourced from "any workout" or "same routine" | Hevy | [Hevy help: Previous Workout Values](https://help.hevyapp.com/hc/en-us/articles/34105442929943), [Hevy track workouts](https://www.hevyapp.com/features/track-workouts/) |
| Previous sets pre-loaded, rest starts on its own when a set is finished | Strong | [repreturn comparison](https://repreturn.com/strong-app-vs-hevy/) (third-party) |
| Tap the set number to switch normal, warm-up, drop or failure | Hevy | [Hevy track workouts](https://www.hevyapp.com/features/track-workouts/) |
| ⋯ per exercise: **replace**, reorder, remove, **add to superset** | Hevy | same |
| Replace with a **list of similar exercises** (e.g. machine taken) | Alpha Progression, Boostcamp | [AP guide](https://alphaprogression.com/en/blog/alpha-progression-guide), [BarBend Boostcamp review](https://barbend.com/boostcamp-review/) |
| Per-exercise rest, auto-start on ✓, ±15 s | Hevy, Strong | [Hevy rest timer](https://www.hevyapp.com/features/workout-rest-timer/), [Strong App Store](https://apps.apple.com/za/app/id464254577) |
| **Plate calculator button above the keyboard**, using the bar and the plates you own | Hevy (Strong: Pro) | [Hevy track workouts](https://www.hevyapp.com/features/track-workouts/), [Hevy vs Strong](https://www.hevyapp.com/compare/strong/) |
| **Live PR notification** when a set beats a record (1RM, reps, duration) | Hevy | [Hevy track workouts](https://www.hevyapp.com/features/track-workouts/) |
| Next-set **recommendation bubble** (weight, reps, optional RIR), warm-up calculator | Alpha Progression (Pro) | [AP guide](https://alphaprogression.com/en/blog/alpha-progression-guide) |
| e1RM and volume charts | Strong (Pro), Liftin', openGym | [Strong App Store](https://apps.apple.com/za/app/id464254577), [Liftin' App Store](https://apps.apple.com/app/id1445041669), [openGym README](https://raw.githubusercontent.com/DuarteSantos8/openGym/main/README.md) |
| Post-workout PRs + volume vs. last session + **next-time suggestions** | FitNotes iOS | [FitNotes App Store](https://apps.apple.com/app/id1059245195) |
| Next set's last-time values shown on the rest timer screen | GymBook | [GymBook App Store](https://apps.apple.com/app/id650113307) |
| "Log a set with one tap", progression rules, RPE/RIR in one view | Liftin' | [Liftin' App Store](https://apps.apple.com/app/id1445041669) |
| Offline-first, weights prefilled from last time, supersets, drop and rest-pause sets | openGym (self-hosted, FOSS) | [openGym README](https://raw.githubusercontent.com/DuarteSantos8/openGym/main/README.md) |
| Gym mode with one-tap logging | wger (FOSS) | [F-Droid](https://f-droid.org/en/packages/de.wger.flutter/) |

Not verified: the widely reported Strong/Hevy behaviour where **tapping a previous value copies it into the set**, or ticking an empty set takes the greyed placeholder. I found no official doc stating it in this pass.

### Most common complaints
- **Paywalls**
  - Strong's free tier is capped at 3 routines, and its charts, e1RM and plate calculator are Pro ([Hevy vs Strong](https://www.hevyapp.com/compare/strong/), [Strong App Store](https://apps.apple.com/za/app/id464254577)).
  - Liftin' is free for only 5 workouts a month ([App Store](https://apps.apple.com/app/id1445041669)).
  - Alpha Progression puts progression, RIR and the plate calculator behind Pro ([guide](https://alphaprogression.com/en/blog/alpha-progression-guide)).
  - Boostcamp Pro is needed to swap to any exercise ([BarBend](https://barbend.com/boostcamp-review/)).
- **Clutter and extra steps**
  - JEFIT: "More and more pop up prompts… asking you to make more and more decisions" ([justuseapp](https://justuseapp.com/en/app/449810000/jefit-workout-planner-gym-log/reviews)).
  - Reddit-summary posts say lifters "consistently complain about apps that require too many steps to log a set" and dislike social features and gamification ([Setgraph blog, competitor](https://setgraph.app/ai-blog/best-workout-tracker-app-reddit)).
- **Lost data and sync**
  - JEFIT: unsynced logs gone after a login issue ([justuseapp](https://justuseapp.com/en/app/449810000/jefit-workout-planner-gym-log/reviews)).
  - Hevy: connection and saving errors dominate its problem reports ([justuseapp](https://justuseapp.com/en/app/1458862350/hevy-workout-tracker-gym-log/problems)).
  - FitNotes has no cloud sync ([App Store](https://apps.apple.com/app/id1059245195)).
- **Timers**: users hate rest timers that don't notify or that reset when you switch apps ([Setgraph](https://setgraph.app/ai-blog/best-workout-tracker-app-reddit)). GymBook's full-screen timer is called fragile ([App Store](https://apps.apple.com/app/id650113307)).
- **Can't edit after finishing**: a GymBook reviewer couldn't fix reps after closing a workout ([App Store](https://apps.apple.com/app/id650113307)). FitNotes' "replace exercise" sometimes replaced the wrong one ([App Store](https://apps.apple.com/app/id1059245195)).

---

## Part C: Comparison

| Flow | Kamae today | Best pattern elsewhere | Gap / opportunity |
|---|---|---|---|
| Start planned day | 1 tap, up-next day picked for you | Same (Strong/Hevy routines) | None. This is a strength. |
| Resume | 1 tap via the accessory; data on disk per edit | Same | Only resumable until the next day ends. |
| Log as planned | 1 tap, rest auto-starts | Same | None |
| Previous performance | Implicit (plan = last done, per day); 1 tap to the exercise page | Hevy's PREVIOUS column per set | Unlabelled, and lost once you edit. Push A/B don't share. |
| Change weight across sets | Per set only | — | Add "apply to remaining sets". |
| Progressive overload | Manual: beat the prefilled number | AP/Liftin' suggestion; FitNotes next-time hints | Opt-in rep range + increment, with the suggestion shown inline. |
| Exercise search | Substring on the name | Hevy/Strong large libraries; (aliases not verified) | Aliases (RDL, OHP, DB…) + token matching. |
| Replace exercise | ✗ | Hevy ⋯ Replace; AP/Boostcamp similar-exercise list | Workout-only swap that keeps the set count and pulls the new lift's last weights. |
| Add exercise mid-workout | ✓, 1 set | Hevy prefills all previous sets | Copy the full last-time set list, as the plan editor already does. |
| Set types | ✓, 3 taps | Hevy: tap the number | Context menu on the label: 2 taps. |
| RPE/RIR | ✗ (RIR stored as 2) | Hevy RPE, Liftin'/AP RIR | Opt-in RIR chip; the data column already exists. |
| Supersets | ✗ | Hevy, Strong, openGym | Optional pairing; lower priority. |
| Plate calculator | ✗ | Hevy, above the keyboard | A chip in the existing keyboard bar. |
| Undo | Untick only; delete is final | — | 5 s undo toast. |
| Edit finished workout | ✗ | Most apps allow it | Editable workout page. |
| Progress | Heaviest weight, last 12 workouts | e1RM/volume charts, live PR badge | e1RM line, date range, rep-PRs, ✓-time PR badge. |
| Price/privacy | Free, no account, offline, cross-platform backup | Paywalls, sync failures | Kamae's clearest advantage. |

### What Kamae already does well
- **Fewest taps for the common case.** The up-next day comes preselected, so it's Start (1) then ✓ per set (1), with rest starting itself and skipping after the last set. That matches the praised Strong flow, with no setup.
- **The self-updating plan is a real progressive-overload baseline with no data entry.** Finish separates "this workout" from "the plan" clearly (Keep as skipped / Remove from plan / Only this workout).
- **Reliable persistence.** Every edit is a SQLite write, the rest timer survives relaunch, and backups are cross-platform and automatic. That hits the top complaints about other apps (lost workouts, sync failures) head on.
- **Rest timer everywhere:** bottom bar, tab accessory, Live Activity/Dynamic Island with the next set, notification and haptic.
- **Accurate exercise info:** steps, muscle maps, animated figures, and notes in the workout.
- **Native iOS 26 UI, big targets, calm design.** No social feed, no paywall, no ads.
- **Set types and new-bests summary** are done cleanly, with warm-ups left out of records.

### Where it could improve, ranked by daily impact ÷ effort
| # | Idea | Impact | Effort | Scope |
|---|---|---|---|---|
| 1 | **"Last time" line** under each exercise header ("last · 3 × 8 @ 80 kg · Dec 24", from the exercise's history across all days). Optionally grey per-set ghosts after a value is edited. | High | Low: data is already in `Exercises.history` | Upstream |
| 2 | **Search aliases + token match.** Seed aliases (RDL, SLDL, OHP, DB/BB, "skull crusher"…), match every word in any order. On no results, suggest close matches before "create". | High | Low | Upstream |
| 3 | **Replace exercise (workout-only).** ⋯ on every exercise: Replace ▸ picker filtered to the same muscle ▸ keeps the set count and reps, takes the new lift's last weight. Finish asks whether it joins the plan. Also let day exercises be **skipped** in a workout. | High | Medium: `applyWorkout` linkage | Upstream (fits issue #38's theme) |
| 4 | **Undo toast** after swipe-delete and untick (and cancel the rest started by a mistaken tick). | Medium | Low | Upstream |
| 5 | **Apply weight to the remaining sets** (button in the keyboard bar) | Medium-high | Low | Upstream |
| 6 | **Progress upgrade:** e1RM line option, 3M/6M/1Y/All range, rep-PR table, subtle PR mark when ✓ beats a record | Medium-high | Medium | Upstream |
| 7 | **Opt-in progression rule** per exercise (rep range + increment). When every set hits the top, prefill +2.5 with a small "+2.5" mark. Also an option not to lower the plan after a bad day. | Medium | Medium-high | Upstream as opt-in; the defaults are the owner's preference |
| 8 | **Edit a finished workout** (fix reps or weight; records and plan recalculate) | Medium | Medium | Upstream |
| 9 | Add exercise mid-workout copies **all** of last time's sets | Medium | Low: reuse `suggestedSets` | Upstream |
| 10 | Set-type context menu on the label (2 taps); long-press ✓ to tick all remaining sets of the exercise | Low-medium | Low | Upstream |
| 11 | Plate calculator chip in the keyboard bar | Low-medium | Low-medium | Upstream |
| 12 | Opt-in RIR per set (column exists) | Low-medium | Medium | Personal (hypertrophy focus); upstream opt-in |
| 13 | Supersets | Low for this owner | High | Upstream later |
| 14 | Multi-select in the picker when building a day; "save empty workout as day" | Low | Low-medium | Upstream |

Identity guardrails: keep training-days-first, prefill-from-last-time as the core, and calm visuals. Add information as quiet captions, not columns or badges. No social features, streaks or paywall-style tiers.

---

## Owner scenarios

| # | Scenario | Result | Reason |
|---|---|---|---|
| A | Start Push Day and see last week's bench | **Partial** | 1 tap to start, and the sets are prefilled with last Push Day's done values. But nothing says "last week", and a different day's bench isn't shown. The real history is 1 tap away on the exercise page. |
| B | Three sets matching previous, one tap each | **Pass** | ✓ × 3, prefilled, with rest auto-starting after each (except the workout's final set). |
| C | Swap incline bench for machine press without changing the routine | **Partial** | No replace. Workaround: Add exercise ▸ search ▸ tap (1 set) ▸ + + ▸ log. Leave incline undone. Finish ▸ Keep as skipped ▸ Only this workout. The plan stays intact, but it's about 6 extra taps and 2 dialogs, and incline shows as skipped. |
| D | Search "rdl" finds Romanian Deadlift | **Fail** | Substring on the name only (`ExerciseGroups.swift:27`). The no-results screen offers to create a new exercise called "rdl": a duplicate trap. |
| E | Create a new exercise without leaving the workout | **Pass** | Add exercise ▸ + New exercise (or the no-results prompt) ▸ editor ▸ Save. It's added to the workout on its own (`ExercisePicker.addMadeExercise`). |
| F | Undo an accidental complete or delete | **Partial** | Untick = 1 tap, but the rest keeps running. Swipe-delete is final. Re-add with +, which copies the last set, and re-enter values if they differed. |
| G | Phone dies mid-workout, resume | **Pass** | Every edit is saved as it happens, and the relaunch shows Continue with the rest timer restored. Limit: resumable only until the end of the next day (`Workouts.active`). |
| H | Finish with skipped sets and save actual performance | **Pass** | "Keep as skipped" keeps the plan. Done sets' actual values are saved and copied into the plan. |
| I | Has bench improved over 3 months? | **Partial** | The chart shows only the last 12 workouts (about 6–12 weeks at 1–2 benches a week), heaviest weight only (reps ignored), with no range picker and no e1RM. "+X kg since {month}" and the 10-workout list help. |
| J | Upgrade keeps history and custom exercises | **Pass** | Room migrations (schemas v8–10). The Kitae→Kamae rename kept data. Seed additions don't duplicate custom exercises. Backups and auto-backup work. Caveat (README): sideloaded and TestFlight copies keep separate data. |

---

### Notes
- Competitor claims come from official pages and App Store listings where I could get them. Several comparison and Reddit-summary pages are competitor marketing (Hevy, Setgraph, repreturn) and are marked as such.
- I couldn't open Reddit threads directly, so Reddit sentiment here is second-hand.
- One scraped page (justuseapp) had embedded text addressed to AI tools. I ignored it.
