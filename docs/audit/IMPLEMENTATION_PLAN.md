# Kamae implementation plan

Built from [AUDIT.md](AUDIT.md), [UX_REVIEW.md](UX_REVIEW.md) and [EXERCISE_AUDIT.md](EXERCISE_AUDIT.md), as of `main` at `c65e244`. The iPhone comes first. Shared rules go in `shared/` so Android can follow in the same PR or the next one, as upstream does.

Fork PRs #1 to #9 have since merged into the fork's `main`. Items they did are marked done with the PR number. Every other item is open.

## Every change follows five ground rules

- One focused PR per item, with a CHANGELOG line and tests. Both apps change when the change is in `shared/`.
- No Room schema bump unless there's no other way. Optional Seed.json fields and Kamae's own side tables (as with `exercise_library` and notes) keep backups compatible both ways.
- Library keys and ids never change. Renames go through `formerNames` and `make_seed.py` `NAMES`.
- Nothing counts as meeting a target in the spec's §15 until it's measured on a device.
- Personal preferences stay behind a setting, or on a fork-only branch.

## Items are ranked by daily impact against effort

Impact is on daily gym use. "Up" means the item fits upstream as is. "Opt-in" means it fits upstream only behind a setting.

| Rank | Item | Impact | Effort | Migration | Fit | Phase | Status |
|---|---|---|---|---|---|---|---|
| 1 | Search aliases and word-order matching, in `shared/` | High | Low | None | Up | 1 | Done, fork PR #1 |
| 2 | "Last time" line on each exercise in a workout | High | Low | None | Up | 1 | Done, fork PR #2 |
| 3 | Catalog names and ambiguous entries fixed, plus a sync for changed fields | High | Medium | None | Up | 1 | Sync and targets done in fork PRs #7 and #9. Renames open. |
| 4 | Replace or skip an exercise for this workout only | High | Medium | None | Up | 2 | Done, fork PR #3 |
| 5 | Undo after deleting a set, and untick stops the rest it started | Medium | Low | None | Up | 2 | Done, fork PR #4 |
| 6 | Apply a weight change to the remaining sets | Medium-high | Low | None | Up | 2 | Done, fork PR #4 |
| 7 | Owner's missing exercises, P1 batch of 11 | Medium-high | Medium | None | Up (issue #46) | 2 | Done, fork PR #6 |
| 8 | Adding an exercise mid-workout copies all of last time's sets | Medium | Low | None | Up | 2 | Done, fork PR #3 |
| 9 | Progress: e1RM, date ranges, rep records, PR mark on tick | Medium-high | Medium | None | Up | 3 | Done, fork PR #5 |
| 10 | Edit a finished workout | Medium | Medium | None | Up | 3 | Done, fork PR #8 |
| 11 | Surface save failures instead of failing silently | Medium | Low | None | Up | 3 | Done, fork PR #4 |
| 12 | Equipment filter and multi-select picker | Medium | Medium | None (seed field) | Up | 4 | Open |
| 13 | Opt-in progression rule (rep range plus increment) | Medium | Medium-high | Side table | Opt-in | 4 | Open |
| 14 | Opt-in RIR per set | Low-medium | Medium | None (column exists) | Opt-in | 4 | Open |
| 15 | Plate calculator chip in the keyboard bar | Low-medium | Low-medium | Settings only | Up | 4 | Open |
| 16 | README line on iCloud backups | Low | Trivial | None | Up | 1 | Open |
| 17 | Supersets | Low for this owner | High | Likely schema | Up, later | 5 | Open |
| 18 | Distance tracking (carries, sleds) | Low | High | Schema | Up, later | 5 | Open |
| 19 | Accessibility and Dynamic Type pass on the workout screen | Medium | Medium | None | Up | 5 | Open |

The spec's phase order is mostly kept, with two changes. The "last time" line moves up to phase 1, because it's cheap and answers "what did I do last time?" every session. Persistence work shrinks, because the audit found persistence already strong.

## Phase 1: find exercises fast, trust the names, see last time

### 1. Search aliases and word-order matching

> Status: done in fork PR #1, with aliases on 111 exercises. A search shows one ranked list rather than muscle sections under a "Best match" row.

- At the audit: `name.localizedStandardContains(query)`, written twice (`ios/Kitae/Exercises/ExerciseGroups.swift:23-27`, `android/.../app/Pages.kt:165`). "rdl", "ohp", "db bench" and "bench incline" found nothing, and the no-results screen offered to create "rdl" as a new exercise.
- Problem: finding a lift takes several tries, and the create offer invites duplicates.
- Solution:
  - A shared `ExerciseSearch` in `shared/.../database/` normalises case, diacritics, hyphens and plurals, splits the query into words, and matches every word in any order against the name and its aliases.
  - Aliases are an optional `aliases` array on Seed.json entries (both decoders already ignore unknown fields), plus a small equipment synonym table (db→dumbbell, bb→barbell, ez→ez-bar).
  - Rank: exact name, exact alias, word prefixes, then recently and frequently used, then a cheap typo match (edit distance ≤1 on words of 4 or more letters).
  - The muscle sections stay, with a "Best match" row on top when searching.
  - The no-results screen shows close matches before the create offer.
- Expected gain: the spec's scenario D passes. Common lifts are found in 2 to 4 keystrokes.
- Files: new `shared/.../database/ExerciseSearch.kt`, `Seed.kt` (decode aliases), `Seed.json`, `ExerciseGroups.swift`, `Plans/ExercisePicker.swift`, `Exercises/ExercisesView.swift`, `Pages.kt`, `ExercisePickerScreen.kt`.
- Complexity: low to medium.
- Migration: none. Aliases aren't stored. Custom exercises match by name only.
- Regressions: result order changes, and very short queries may match more. The empty-query behaviour (5 recents) stays identical.
- Testing: shared JVM tests for the spec's example queries (rdl, db incline, ohp, lat pulldown, skullcrusher, pec dec, rear delt machine, bulgarian, tri push, db bench). A timing test over 203 exercises plus 100 custom ones, with a budget well under 100 ms on the JVM. An iPhone unit test that the Swift wrapper calls the shared ranking.
- Priority: P0.

### 2. "Last time" line on each exercise

> Status: done in fork PR #2, as `Exercises.lastTimes` (one query for all of a workout's exercises) and `WeightFormatter.setsSummary`.

- At the audit: sets are prefilled from the day's plan, which holds the last done values for that day. Nothing labels them. Once a value is typed over, the old one is gone. Push A and Push B don't see each other's bench.
- Problem: "What did I do last time?" needs a trip to the exercise page.
- Solution: one quiet caption under each exercise header, such as "Last · 3 × 8 · 80 kg · Dec 24". It comes from the exercise's own history across every day (`Exercises.history`): the newest finished workout, done working sets only, grouped when the sets match ("80 × 8, 8, 7" when they don't). Tapping it opens the exercise page, as the title does now. It adds no columns, so the current set rows stay as they are.
- Expected gain: scenario A passes. The caption is the main thing a lifter looks at between sets.
- Files: `ios/Kitae/Workout/WorkoutView.swift` (`exerciseSection`), `Model/Workout.swift` or `Database/Sessions.swift` (read the summary with progress), shared `Exercises.kt` or `Sessions` for a `lastPerformance(exerciseId, beforeWorkout)` query, then Android `TodayScreen.kt` or the workout screen.
- Complexity: low.
- Migration: none.
- Regressions: one extra query per exercise each time the workout reloads. Reading it once on open and after finish avoids a query on every save.
- Testing: shared tests for the query (skips warm-ups, skips the current workout, crosses days, handles seconds and weightless exercises). A snapshot of the workout screen on iPhone, and Roborazzi on Android.
- Priority: P0.

### 3. Clear names, and a sync for changed catalog fields

> Status: parts (b) and (c) are done in fork PR #7. `ExerciseLibrary.correct` applies `formerTargets` and `formerInstructions`, and a library exercise blocked by a renamed one now arrives as "Name (2)". Fork PR #7 also filed Deadlift under Glutes and Lunges under Quads. Fork PR #9 rewrote the instructions of all 214 existing exercises and moved 10 to better groups. The rename batch in (a) is open.

- At the audit: some starter names leave out the equipment ("Curls" is dumbbell curls, "Preacher Curls", "Leg Press"), one is misspelled ("Pec Dec"), and a few targets looked wrong (Deadlift under UpperBack, Lunges under Glutes). Fixes to target, flags or instructions never reached existing installs.
- Problem: people can't tell variants apart, and catalog fixes only help new users.
- Solution:
  - (a) A small, reviewed rename batch from EXERCISE_AUDIT.md ("Rename for clarity, never change the key"), each through `formerNames` and `make_seed.py` `NAMES`, with the muscles and motion generator names updated.
  - (b) An `ExerciseLibrary` step like `rename()`, with a map of former values per key. It updates `target`, `instructions`, `isIsometric` or `usesWeight` only where the row still holds the old seed value, so a user's own edits win. Changing `usesWeight` or `isIsometric` changes how old sets read, so (b) starts with target and instructions only.
  - (c) Test coverage for the untested sync path where a user's renamed library exercise blocks a new one.
- Expected gain: names say the equipment, and fixes reach everyone.
- Files: `ExerciseLibrary.kt`, `LibraryTest.kt`, `Seed.json`, `scripts/make_seed.py`, `scripts/motions/muscles.js`, `scripts/motions/make.js`, the generated JSON, and tests with hard-coded names (about 27 places, listed in EXERCISE_AUDIT.md under "What a rename touches").
- Complexity: medium, mostly breadth.
- Migration: no schema change. A data update on open, guarded by old values.
- Regressions: a rename colliding with a custom name (the existing guard covers it), and the website's alt text and screenshots.
- Testing: `LibraryTest` cases for each guard, a backup round trip from a v10 fixture, and the existing cross-file name tests.
- Priority: P1. The naming convention needs the maintainer's agreement in an issue first, because it touches many names.

### 16. README line on iCloud backups

The README states that on iPhone the data is also in the phone's own iCloud or computer backup when those are on, and that Android's OS backups are off. Whether to exclude the database is the maintainer's decision. Priority: P2, trivial.

## Phase 2: change a workout on the fly

### 4. Replace or skip an exercise for this workout only

> Status: done in fork PR #3. A swap is stored as a set whose `routineSetId` points at another exercise's planned set, so no flag or column was added. The PR's description doesn't mention the "Similar" row, so that part is open.

- At the audit: no replace. The day's own exercises can't be removed from a workout (`WorkoutView.exerciseSection` shows Remove only for added exercises). The workaround costs about 6 taps and 2 finish dialogs.
- Solution:
  - ⋯ on every exercise gets Replace and Skip.
  - Replace opens the picker with the same muscle preselected and a "Similar" row (same target, then the same primary muscles from ExerciseMuscles.json).
  - The new exercise takes the same set count and types with its own last weights, so histories stay separate.
  - The skipped or replaced day exercise is marked skipped for this workout. Finish's existing "Only this workout" or "Add to {day}" question decides whether the swap joins the plan. Finish asks it once, not after each edit.
- Files: `WorkoutView.swift`, `Model/Workout.swift`, `Database/Sessions.swift`, `Plans/ExercisePicker.swift`, shared `Workouts.kt`, `Plans.kt` (`applyWorkout` must leave the skipped exercise's plan alone), `FinishQuestions.swift`, then Android.
- Complexity: medium. The care is in `applyWorkout`.
- Migration: none if "skipped" is expressed as not-done sets, as Keep as skipped already does. A flag needs a check first.
- Regressions: plan write-back, and the counts in the finish dialogs.
- Testing: shared `PlansTest` and `WorkoutsTest` for replace then finish with both answers, and a UI test for the ⋯ flow.
- Priority: P0 for daily use. Scenario C.

### 5. Undo after deleting a set, and untick stops the rest

> Status: done in fork PR #4, as `Workouts.takeSet` and `Workouts.restoreSet`. Android shows the undo as a snackbar.

- Solution: after a swipe delete, a short undo bar ("Set deleted · Undo") shows for about 5 s and re-inserts the same row values. Unticking the set whose tick started the running rest cancels that rest.
- Files: `Workout/SwipeToDelete.swift`, `WorkoutView.swift`, `Model/Workout.swift`, `Sessions.swift`, `WorkoutProgress.kt` (`restAfterTicking`), and the Android equivalent.
- Complexity: low. Migration: none.
- Regressions: the swipe UI tests (`KitaeUITests/SwipeSetTests.swift`) must keep passing.
- Testing: a unit test for the restore, the existing swipe UI tests, and a rest-cancel test.
- Priority: P1. Scenario F.

### 6. Apply a weight change to the remaining sets

> Status: done in fork PR #4, as `Workouts.copyWeightToRemaining`.

When a set's weight is edited, the keyboard bar shows "All remaining" once. Tapping it copies the weight to that exercise's undone sets of the same type. Files: `WorkoutView.swift` (`keyboardBar`), `Model/Workout.swift`. Complexity: low. Migration: none. Testing: a unit test that done sets and warm-ups are untouched. Priority: P1.

### 7. The owner's missing exercises (P1 batch)

> Status: done in fork PR #6, for 214 exercises in all. Fork PR #9 later added 35 more, for 249.

The batch adds the 11 P1 exercises from EXERCISE_AUDIT.md ("Add 31 exercises in three priority tiers"), each with its seed entry, muscles, motion, energy and test counts, in one PR that references issue #46. Plate-loaded iso-lateral machines stay separate from pin-stack ones. Complexity: medium, because motions take the time. Priority: P1.

### 8. An added exercise copies all of last time's sets

> Status: done in fork PR #3.

`PlanEdits.suggestedSets` is reused in `addSetLikeLast`'s callers when an exercise is added mid-workout. Complexity: low. Priority: P2.

## Phase 3: know whether you're getting stronger

### 9. Progress by e1RM, date range and rep records

> Status: done in fork PR #5. The finish screen and the new set mark share `NewBest.find`, so they agree.

- At the audit: a chart of the heaviest set's weight over the last 12 workouts (`Exercises.kt:362,385` `MAX_POINTS = 12`), plus Heaviest set and Most reps tiles.
- Solution:
  - A metric switch (Heaviest, or Estimated 1RM using Epley, capped at 12 reps, working sets only), and a range switch (1M, 3M, 6M, 1Y, All) in place of the 12-point limit.
  - A rep-records table (the best weight at each rep count from 1 to 12).
  - A small "New best" mark on a set row when its tick beats a record, with a light haptic and no sheet.
  - Assisted exercises keep "less is better". Seconds-based exercises keep longest hold.
- Files: shared `Exercises.kt` (`ExerciseProgress`, `ExerciseRecords`), `Stats.kt`, `ExerciseDetailView.swift`, `SetRow.swift`, Android `ProgressChart.kt`, `ExercisePageScreen.kt`.
- Complexity: medium. Migration: none.
- Regressions: records already shown on the finish screen must agree with the new ones.
- Testing: shared `StatsTest` for e1RM, ranges and assisted exercises. Snapshots.
- Priority: P1. Scenario I.

### 10. Edit a finished workout

> Status: done in fork PR #8.

Past workouts open for editing (reps, weight, type, done, and adding or deleting sets), with the workout screen's rows reused. An old workout rewrites the plan only if it's the latest of its day. Complexity: medium. Priority: P2.

### 11. Surface save failures

> Status: done in fork PR #4. Debug builds on iPhone still stop at `assertionFailure`.

At the audit, `Workout.save` only logged in release. The fix shows a non-blocking banner ("Couldn't save that change") and starts no rest when the tick didn't save. Complexity: low. Priority: P2.

## Phase 4: optional depth

### 12. Equipment filter and multi-select picker

An optional `equipment` seed field, a second chip row, and multi-select when building a day, with Add (n) pinned above the keyboard. P2.

### 13. Opt-in progression rule

Each day exercise gets a rep range and an increment. When every working set hits the top of the range, next time's prefill goes up by the increment, with a small "+2.5 kg" mark and the reason on tap. The mark is dismissible. The rule is stored in a Kamae side table, so there's no Room bump, and backups carry it as they carry the notes. It starts as personal and goes upstream as opt-in. P2.

### 14. Opt-in RIR

A setting adds a RIR chip to the set options sheet and a compact picker after ticking. It uses the existing `rir` column. P3.

### 15. Plate calculator

A chip in the keyboard bar shows the plates per side for the typed weight, from a bar weight and plate set in Settings. P3.

## Phase 5: later

Supersets (17), distance tracking (18), and an accessibility pass on the workout screen at the largest Dynamic Type sizes with VoiceOver and Reduce Motion (19). The accessibility pass needs a device. Supersets and distance likely need schema work, so they wait until the earlier phases have landed upstream.

## Six of the spec's targets look met from the code

From the code, these already look met: resume (1 tap), start the next planned day (1 tap), complete a prefilled set (1 tap), add a set (1 tap), skip rest (1 tap) and exercise history (1 tap from the title). None is confirmed on a device. At the audit, the gaps were replace (item 4), search in a few keystrokes under 100 ms (item 1) and undo (item 5). Fork PRs #3, #1 and #4 address them, and fork PR #1 measured about 1 to 2 ms per query on a cold JVM over 203 exercises. The plan asks each PR for a UI test that counts taps for its flow.

## Open work starts with the README line and the renames

Open items: the rename batch in item 3 (once the maintainer agrees the naming convention), the "Similar" row in item 4, item 16, and items 12 to 15 and 17 to 19.
