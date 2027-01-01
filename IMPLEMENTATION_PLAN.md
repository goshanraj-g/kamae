# Kamae implementation plan

Built from [AUDIT.md](AUDIT.md), [UX_REVIEW.md](UX_REVIEW.md) and [EXERCISE_AUDIT.md](EXERCISE_AUDIT.md), as of `main` at `c65e244`. The iPhone comes first. Shared rules go in `shared/` so Android can follow in the same PR or the next one, as upstream does.

## Ground rules for every change

- One focused PR per item, with a CHANGELOG line and tests. Both apps where the change is in `shared/`.
- No Room schema bump unless there's no other way. Prefer optional Seed.json fields and Kamae's own side tables (as with `exercise_library` and notes), so backups stay compatible both ways.
- Library keys and ids never change. Renames go through `formerNames` and `make_seed.py` `NAMES`.
- Nothing is claimed as meeting a target in the spec's §15 until it's measured on a device.
- Personal preferences stay behind a setting, or on a fork-only branch.

## Ranking

Impact on daily gym use against effort. "Up" means it fits upstream as is. "Opt-in" means it fits upstream only behind a setting.

| Rank | Item | Impact | Effort | Migration | Fit | Phase |
|---|---|---|---|---|---|---|
| 1 | Search aliases and word-order matching, in `shared/` | High | Low | None | Up | 1 |
| 2 | "Last time" line on each exercise in a workout | High | Low | None | Up | 1 |
| 3 | Catalog names and ambiguous entries fixed, plus a sync for changed fields | High | Medium | None | Up | 1 |
| 4 | Replace or skip an exercise for this workout only | High | Medium | None | Up | 2 |
| 5 | Undo after deleting a set, and untick stops the rest it started | Medium | Low | None | Up | 2 |
| 6 | Apply a weight change to the remaining sets | Medium-high | Low | None | Up | 2 |
| 7 | Owner's missing exercises, P1 batch of 11 | Medium-high | Medium | None | Up (issue #46) | 2 |
| 8 | Add exercise mid-workout copies all of last time's sets | Medium | Low | None | Up | 2 |
| 9 | Progress: e1RM, date ranges, rep records, PR mark on tick | Medium-high | Medium | None | Up | 3 |
| 10 | Edit a finished workout | Medium | Medium | None | Up | 3 |
| 11 | Surface save failures instead of failing silently | Medium | Low | None | Up | 3 |
| 12 | Equipment filter and multi-select picker | Medium | Medium | None (seed field) | Up | 4 |
| 13 | Opt-in progression rule (rep range plus increment) | Medium | Medium-high | Side table | Opt-in | 4 |
| 14 | Opt-in RIR per set | Low-medium | Medium | None (column exists) | Opt-in | 4 |
| 15 | Plate calculator chip in the keyboard bar | Low-medium | Low-medium | Settings only | Up | 4 |
| 16 | README line on iCloud backups | Low | Trivial | None | Up | 1 |
| 17 | Supersets | Low for this owner | High | Likely schema | Up, later | 5 |
| 18 | Distance tracking (carries, sleds) | Low | High | Schema | Up, later | 5 |
| 19 | Accessibility and Dynamic Type pass on the workout screen | Medium | Medium | None | Up | 5 |

The spec's phase order is mostly kept. Two changes: the "last time" line moves up to phase 1 because it's cheap and answers "what did I do last time?" every session, and persistence work shrinks because the audit found it already strong.

## Phase 1: find exercises fast, trust the names, see last time

### 1. Search aliases and word-order matching
- **Current:** `name.localizedStandardContains(query)`, written twice (`ios/Kitae/Exercises/ExerciseGroups.swift:23-27`, `android/.../app/Pages.kt:165`). "rdl", "ohp", "db bench" and "bench incline" find nothing, and the no-results screen offers to create "rdl" as a new exercise.
- **Problem:** Finding a lift takes several tries, and the create offer invites duplicates.
- **Solution:**
  - A shared `ExerciseSearch` in `shared/.../database/` that normalises case, diacritics, hyphens and plurals, splits into words, and matches every word in any order against the name and its aliases.
  - Aliases are an optional `aliases` array on Seed.json entries (both decoders already ignore unknown fields), plus a small equipment synonym table (db→dumbbell, bb→barbell, ez→ez-bar).
  - Rank: exact name, exact alias, word prefixes, then recently and frequently used, then a cheap typo match (edit distance ≤1 on words of 4+ letters).
  - Keep the muscle sections, and put a "Best match" row on top when searching.
  - Show close matches on the no-results screen before the create offer.
- **Expected gain:** The spec's scenario D passes. Common lifts are found in 2-4 keystrokes.
- **Files:** new `shared/.../database/ExerciseSearch.kt`, `Seed.kt` (decode aliases), `Seed.json`, `ExerciseGroups.swift`, `Plans/ExercisePicker.swift`, `Exercises/ExercisesView.swift`, `Pages.kt`, `ExercisePickerScreen.kt`.
- **Complexity:** Low to medium.
- **Migration:** None. Aliases aren't stored. Custom exercises match by name only.
- **Regressions:** Result order changes, and very short queries may match more. Keep the empty-query behaviour (5 recents) identical.
- **Testing:** Shared JVM tests for the spec's example queries (rdl, db incline, ohp, lat pulldown, skullcrusher, pec dec, rear delt machine, bulgarian, tri push, db bench). A timing test over 203 + 100 custom exercises with a budget well under 100 ms on the JVM. iPhone unit test that the Swift wrapper calls the shared ranking.
- **Priority:** P0.

### 2. "Last time" line on each exercise
- **Current:** Sets are prefilled from the day's plan, which holds the last done values *for that day*. Nothing labels them. Once a value is typed over, the old one is gone. Push A and Push B don't see each other's bench.
- **Problem:** "What did I do last time?" needs a trip to the exercise page.
- **Solution:** One quiet caption under each exercise header: "Last · 3 × 8 · 80 kg · Dec 24". It comes from the exercise's own history across every day (`Exercises.history`), the newest finished workout, done working sets only, grouped when the sets match ("80 × 8, 8, 7" when they don't). Tapping it opens the exercise page, as the title does now. No new columns, so the current set rows stay as they are.
- **Expected gain:** Scenario A passes. It's the main thing a lifter looks at between sets.
- **Files:** `ios/Kitae/Workout/WorkoutView.swift` (`exerciseSection`), `Model/Workout.swift` or `Database/Sessions.swift` (read the summary with progress), shared `Exercises.kt` or `Sessions` for a `lastPerformance(exerciseId, beforeWorkout)` query, then Android `TodayScreen.kt` or the workout screen.
- **Complexity:** Low.
- **Migration:** None.
- **Regressions:** One extra query per exercise each time the workout reloads. Read it once on open and after finish rather than on every save.
- **Testing:** Shared tests for the query (skips warm-ups, skips the current workout, crosses days, handles seconds and weightless exercises). A snapshot of the workout screen on iPhone, and Roborazzi on Android.
- **Priority:** P0.

### 3. Clear names, and a sync for changed catalog fields
- **Current:** Some starter names leave out the equipment ("Curls" is dumbbell curls, "Preacher Curls", "Leg Press"), one is misspelled ("Pec Dec"), and a few targets look wrong (Deadlift under UpperBack, Lunges under Glutes). Fixes to target, flags or instructions never reach existing installs.
- **Problem:** People can't tell variants apart, and catalog fixes only help new users.
- **Solution:**
  - (a) A small, reviewed rename batch from EXERCISE_AUDIT.md §5, each through `formerNames` and `make_seed.py` `NAMES`, with the muscles and motion generator names updated.
  - (b) An `ExerciseLibrary` step like `rename()`, with a map of former values per key. It updates `target`, `instructions`, `isIsometric` or `usesWeight` only where the row still holds the old seed value, so a user's own edits win. Changing `usesWeight` or `isIsometric` changes how old sets read, so (b) starts with target and instructions only.
  - (c) Cover the untested sync path where a user's renamed library exercise blocks a new one.
- **Expected gain:** Names say the equipment, and fixes reach everyone.
- **Files:** `ExerciseLibrary.kt`, `LibraryTest.kt`, `Seed.json`, `scripts/make_seed.py`, `scripts/motions/muscles.js`, `scripts/motions/make.js`, the generated JSON, and tests with hard-coded names (about 27 places, listed in EXERCISE_AUDIT.md §5).
- **Complexity:** Medium, mostly breadth.
- **Migration:** No schema change. A data update on open, guarded by old values.
- **Regressions:** A rename colliding with a custom name (the existing guard covers it), and the website's alt text and screenshots.
- **Testing:** `LibraryTest` cases for each guard, a backup round trip from a v10 fixture, and the existing cross-file name tests.
- **Priority:** P1. Agree the naming convention with the maintainer in an issue first, because it touches many names.

### 16. README line on iCloud backups
- State that on iPhone the data is also in the phone's own iCloud or computer backup when those are on, and that Android's OS backups are off. Let the maintainer decide whether to exclude the database. **Priority:** P2, trivial.

## Phase 2: change a workout on the fly

### 4. Replace or skip an exercise for this workout only
- **Current:** No replace. The day's own exercises can't be removed from a workout (`WorkoutView.exerciseSection` shows Remove only for added exercises). The workaround costs about 6 taps and 2 finish dialogs.
- **Solution:**
  - ⋯ on every exercise gets Replace and Skip.
  - Replace opens the picker with the same muscle preselected and a "Similar" row (same target, then same primary muscles from ExerciseMuscles.json).
  - The new exercise takes the same set count and types with its own last weights, so histories stay separate.
  - The skipped or replaced day exercise is marked skipped for this workout, and Finish's existing "Only this workout / Add to {day}" question decides whether the swap joins the plan. It's asked once, not after each edit.
- **Files:** `WorkoutView.swift`, `Model/Workout.swift`, `Database/Sessions.swift`, `Plans/ExercisePicker.swift`, shared `Workouts.kt`, `Plans.kt` (`applyWorkout` must leave the skipped exercise's plan alone), `FinishQuestions.swift`, then Android.
- **Complexity:** Medium. The care is in `applyWorkout`.
- **Migration:** None if "skipped" is expressed as not-done sets (as Keep as skipped already does). Check before adding a flag.
- **Regressions:** Plan write-back, and the finish dialogs' counts.
- **Testing:** Shared `PlansTest` and `WorkoutsTest` for replace-then-finish in both answers, and a UI test for the ⋯ flow.
- **Priority:** P0 for daily use. Scenario C.

### 5. Undo after deleting a set; untick stops the rest
- **Solution:** After a swipe delete, a short undo bar ("Set deleted · Undo") for about 5 s that re-inserts the same row values. Unticking the set whose tick started the running rest cancels that rest.
- **Files:** `Workout/SwipeToDelete.swift`, `WorkoutView.swift`, `Model/Workout.swift`, `Sessions.swift`, `WorkoutProgress.kt` (`restAfterTicking`), Android equivalent.
- **Complexity:** Low. **Migration:** None.
- **Regressions:** The swipe UI tests (`KitaeUITests/SwipeSetTests.swift`) must keep passing.
- **Testing:** Unit test for the restore, the existing swipe UI tests, and a rest-cancel test.
- **Priority:** P1. Scenario F.

### 6. Apply a weight change to the remaining sets
- **Solution:** When a set's weight is edited, the keyboard bar shows "All remaining" once. Tapping it copies the weight to that exercise's undone sets of the same type.
- **Files:** `WorkoutView.swift` (`keyboardBar`), `Model/Workout.swift`. **Complexity:** Low. **Migration:** None.
- **Testing:** Unit test that done sets and warm-ups are untouched. **Priority:** P1.

### 7. The owner's missing exercises (P1 batch)
- Add the 11 from EXERCISE_AUDIT.md §4.1 P1, each with its seed entry, muscles, motion, energy and test counts, in one PR that references issue #46. Keep plate-loaded iso-lateral machines separate from pin-stack ones. **Complexity:** Medium (motions take the time). **Priority:** P1.

### 8. Added exercise copies all of last time's sets
- Reuse `PlanEdits.suggestedSets` in `addSetLikeLast`'s callers when adding an exercise mid-workout. **Complexity:** Low. **Priority:** P2.

## Phase 3: know whether you're getting stronger

### 9. Progress
- **Current:** A chart of the heaviest set's weight over the last 12 workouts (`Exercises.kt:362,385` `MAX_POINTS = 12`), plus Heaviest set and Most reps tiles.
- **Solution:**
  - A metric switch (Heaviest, Estimated 1RM using Epley, capped at 12 reps, working sets only), and a range switch (1M, 3M, 6M, 1Y, All) in place of the 12-point limit.
  - A rep-records table (best weight at each rep count from 1 to 12).
  - A small "New best" mark on a set row when its tick beats a record, with a light haptic and no sheet.
  - Assisted exercises keep "less is better". Seconds-based exercises keep longest hold.
- **Files:** shared `Exercises.kt` (`ExerciseProgress`, `ExerciseRecords`), `Stats.kt`, `ExerciseDetailView.swift`, `SetRow.swift`, Android `ProgressChart.kt`, `ExercisePageScreen.kt`.
- **Complexity:** Medium. **Migration:** None.
- **Regressions:** Records already shown on the finish screen must agree with the new ones.
- **Testing:** Shared `StatsTest` for e1RM, ranges and assisted. Snapshots.
- **Priority:** P1. Scenario I.

### 10. Edit a finished workout
- Open past workouts for editing (reps, weight, type, done, add or delete sets), reusing the workout screen's rows. Don't rewrite the plan from an old workout unless it's the latest of its day. **Complexity:** Medium. **Priority:** P2.

### 11. Surface save failures
- `Workout.save` only logs in release. Show a non-blocking banner ("Couldn't save that change") and don't start rest when the tick didn't save. **Complexity:** Low. **Priority:** P2.

## Phase 4: optional depth

- **12. Equipment filter and multi-select picker.** An optional `equipment` seed field, a second chip row, and multi-select when building a day, with Add (n) pinned above the keyboard. P2.
- **13. Opt-in progression rule.** Per day exercise: a rep range and an increment. When every working set hits the top of the range, next time's prefill goes up by the increment, with a small "+2.5 kg" mark and the reason on tap. It's dismissible. Stored in a Kamae side table, so there's no Room bump, and it's carried in backups as the notes are. Personal first; offer it upstream as opt-in. P2.
- **14. Opt-in RIR.** A setting that adds a RIR chip to the set options sheet and a compact picker after ticking. It uses the existing `rir` column. P3.
- **15. Plate calculator.** A chip in the keyboard bar showing the plates per side for the typed weight, from a bar weight and plate set in Settings. P3.

## Phase 5: later

Supersets (17), distance tracking (18), and an accessibility pass on the workout screen at the largest Dynamic Type sizes with VoiceOver and Reduce Motion (19). The last needs a device. Supersets and distance likely need schema work, so they wait until the earlier phases have landed upstream.

## Measuring the spec's targets

From the code, these already look met: resume (1 tap), start the next planned day (1 tap), complete a prefilled set (1 tap), add a set (1 tap), skip rest (1 tap) and exercise history (1 tap from the title). None is confirmed on a device. Replace (item 4), search in a few keystrokes with under 100 ms (item 1) and undo (item 5) are the gaps. Each PR should add a UI test that counts taps for its flow.

## Next step

Phase 1 is items 1, 2 and 16, with 3 once the naming convention is agreed. Nothing is implemented yet.
