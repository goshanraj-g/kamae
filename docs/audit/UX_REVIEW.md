# Kamae iOS UX review: how fast logging is against other apps

This review covers the iOS app (SwiftUI, `ios/Kitae`) at `main` `c65e244`, build 1.0 (7) (2026-12-24). Paths are relative to `ios/Kitae/` unless they start with `shared/`. I counted taps from the code, not on a device. The lifter in mind is the one in the brief: 4 to 5 sessions a week, one hand, tired, and no time to read.

Fork PRs #1 to #9 have since merged into the fork's `main`. Status notes mark the gaps they close. Everything else describes `c65e244`.

Legend: ✓ exists, ◐ partial or a workaround, ✗ missing.

## Kamae today: the plan is the last workout

### The plan always holds last time's numbers

A plan has training days. Each day has exercises with planned sets. When a workout finishes, the done sets' reps, weight and type are copied back into the day's planned sets (`shared/.../database/Plans.kt` `applyWorkout`, called from `Workouts.finish`). So the next workout of that day starts prefilled with what was actually done last time. Kamae has no separate "target" and no separate "previous" value, because the plan is the previous session. Every edit during a workout is written to SQLite straight away and then read back (`Model/Workout.swift` `save`).

### Common flows take one tap, and the gaps are replace, undo and editing

| Flow | Behaviour at the audit | Taps (from code) | Refs |
|---|---|---|---|
| Start today's planned day | Today opens on the up-next day: the day after the last one with a done set. A big Start button opens the workout full-screen with every planned set prefilled and not done. | 1 | `Today/TodayView.swift` `startButton`, `App/AppModel.swift` `startWorkout` and `selectedDay`, `shared/.../Workouts.kt` `start` |
| Start another day | Tap a day chip, then Start. If another workout is still going, a Finish dialog comes first. | 2, plus the dialog | `TodayView.dayChips`, `finishQuestions` |
| Resume | The workout is on disk all the time. On relaunch, `reload()` picks up an unfinished workout started today or yesterday. It doesn't open the workout on its own. A tab-bar accessory shows `Push A · 12:03 · 6/15 sets` and the rest countdown, and Start reads Continue. The rest timer is restored too (`RestTimerStore`). | 1 | `AppModel.reload`, `Workouts.active` (`date >= today-1`), `Workout/WorkoutAccessory.swift`, `Model/Workout.swift` init |
| Repeat a workout | ◐ History has no repeat. Starting the same day does the same thing, because the day holds last time's values. An empty workout can't be saved as a day: "Add to day" appears only when the workout has a day. | None | `Workout/FinishQuestions.swift` (`hasDay`) |
| Empty workout | An "or start an empty workout" link sits under Start. Each exercise you add starts with one set copied from the last time it was done. | 1 | `TodayView.emptyWorkoutButton`, `Workouts.addSetLikeLast` |
| Find an exercise | A searchable list of 203 seeded exercises plus your own, grouped by muscle, with muscle filter chips. While the search is empty, the picker shows the 5 most recent exercises at the top. Matching is `name.localizedStandardContains(query)`: a substring match on the name only, ignoring case and diacritics. There are no aliases, no abbreviations and no word-order tolerance ("bench incline" doesn't find "Incline Bench"). There's no equipment filter and no fuzzy matching. With no results you get "No 'x'" and an offer to create an exercise with the typed name. | 1 to open, then type, then 1 to pick | `Exercises/ExerciseGroups.swift:23-27`, `Plans/ExercisePicker.swift`, `Exercises/ExercisesView.swift` |
| Create a routine or day | Today ✎ or Plans ▸ + ▸ name ▸ Create. A new plan offers day-name chips such as Push and Upper. Then "Add exercise to X" ▸ picker ▸ tap. The picker closes after each pick, so there's no multi-select. A new exercise's sets are copied from the last time it was done, or else 3 × 12 at 20 kg or 45 lb. To edit a planned set, you tap its row, which opens a sheet with fields and ± steps. To reorder, you drag or use the context menu's up and down. | A new plan takes about 4 taps plus the name. Each exercise takes about 2 taps plus search. | `Plans/PlansView.swift`, `Plans/PlanEditView.swift`, `Plans/PlanEditor.swift` `addExercise`, `shared/.../PlanEdits.kt` `suggestedSets` |
| Log a set | Reps and weight fields are prefilled from the plan, which holds the last done values. The ✓ circle (44 pt) ticks the set with a success haptic. Rest starts on its own, except after the workout's last undone set. To edit, you tap a field and use the number pad. A bar above the keyboard has −5, −2.5, +2.5 and +5 (the same numbers in kg or lb), and −1 and +1 reps. Then you tap ✓, which also closes the keyboard. Changing one set's weight doesn't carry to the sets after it. | 1 per set as planned. About 2 plus typing for a changed weight. | `Workout/SetRow.swift`, `Workout/WorkoutView.swift` `keyboardBar`, `Model/Workout.swift` `toggleDone`, `shared/.../WorkoutProgress.kt` `restAfterTicking` |
| See previous performance in the workout | ◐ There's no "previous" column or ghost value. The prefilled numbers are last time's for that day (Push A's bench, not Push B's), but nothing labels them, and once you type over one the old value is gone from view. Tapping the exercise title pushes the exercise page inside the workout. It shows a chart, best sets and the last 10 workouts with every set. | 1, a scroll, then 1 back | `WorkoutView.exerciseSection` (NavigationLink), `Exercises/ExerciseDetailView.swift` `recent` |
| Rest timer | A bottom capsule next to Finish, in the thumb zone, has a countdown, pause and resume, −15 s, +15 s and skip. Rest length comes from the set, then the exercise, then the default, and a set can override it in its options sheet. The timer also shows in the tab accessory while the workout is minimised, in a Lock Screen and Dynamic Island Live Activity with the next exercise and set ("10 × 17.5 kg"), in a "Rest over" notification, and as a warning haptic in the app. | 1 per control | `Workout/RestTimerBar.swift`, `Workout/LiveRestActivity.swift`, `Workout/RestAlerts.swift`, `Workout/SetOptionsSheet.swift` |
| Replace an exercise mid-workout | ✗ Not there. The day's own exercises can't even be removed from a workout: ⋯ ▸ Remove appears only on exercises added during the workout (`!exercise.isInDay`). | None | `WorkoutView.exerciseSection` |
| Add an exercise mid-workout | ✓ "Add exercise" at the end of the list ▸ picker (recents first) ▸ tap. It adds 1 set like the last time it was done, and + adds more. At Finish you're asked "Add to {day}" or "Only this workout". | 2 plus search | `WorkoutView.addExerciseButton`, `Workout.addExercise` |
| Set types | ✓ Warm-up, Standard, Failure, Drop set and Rest-pause, labelled W1, 01, F1, D1 and R1 and numbered per type. Warm-ups always sort first, and records and muscle volume leave them out. To change a type, you tap the set label ▸ sheet ▸ type ▸ Done. | 3 | `Workout/SetOptionsSheet.swift`, `Workout/SetSections.swift`, `Model/Training.swift` `SetType` |
| RPE and RIR | ✗ No UI. The database stores `rir = 2` on every set ("Kitae for Android stores with each set but doesn't ask for yet"). | None | `Database/Sessions.swift:30`, `Workouts.kt` `DEFAULT_RIR` |
| Supersets | ✗ None. | None | No match for "superset" anywhere in the source |
| Plate calculator | ✗ None. | None | None |
| Undo | ◐ Tap ✓ again to untick, but that doesn't cancel the rest that started. Swipe-left delete is immediate, with no confirm and no undo. The gesture is carefully tuned and has UI tests. You recover with +, which copies the exercise's last set. Discarding a workout asks for confirmation. | None | `Workout/SwipeToDelete.swift`, `KitaeUITests/SwipeSetTests.swift` |
| Finish | The dialogs come in order. First, "N sets aren't done" offers Keep as skipped (plan unchanged) or Remove from plan. Then, if you added sets, "Add to {day}" or "Only this workout". Then a summary: time, sets, energy, new bests and muscles. | 1 to 3 | `Workout/FinishQuestions.swift`, `Workout/WorkoutDoneView.swift` |
| Edit a completed workout | ✗ Read-only. History and the workout page offer Delete, plus "Edit {day}", which edits the plan, not the workout. | None | `History/WorkoutDetailView.swift`, `History/HistoryView.swift` |
| Review progress | The exercise page charts the heaviest set's weight over the last 12 workouts (`MAX_POINTS = 12`), labelled "+5.0 kg since September". On assisted machines it charts the least help, and without weight the most reps or seconds. Tiles show Heaviest set (× body weight) and Most reps, then come the last 10 workouts. The workout summary shows new bests against the previous best. The You tab has totals, this week, a 7-day muscle map and a 16-week heatmap. There's no e1RM, no volume or tonnage, no rep records (best at N reps), no date range and no PR badge during the workout. | Exercises tab ▸ search ▸ tap | `Exercises/ExerciseDetailView.swift`, `shared/.../Exercises.kt` `ExerciseProgress` and `ExerciseRecords`, `You/YouView.swift` |
| Exercise info accuracy | 203 seeded exercises, each with steps, primary and secondary muscle maps, an animated figure and an energy model. You can add your own with a muscle group, held or not, uses weight or not, rest, steps and a link. Notes, such as seat height, show under the exercise name during workouts. A few names are generic: seed key `dumbbell-curls` is named "Curls". | None | `Database/Seed.json`, `Exercises/ExerciseEditor.swift`, `CHANGELOG.md` |
| Persistence and upgrades | SQLite with exported Room schemas (v8 to v10) and migrations in `shared/.../Migrations.kt`. The rename from Kitae to Kamae kept all data (CHANGELOG 1.0 (5)). New seed exercises don't duplicate ones you made. Backups work across platforms, with an optional auto-backup after each workout, and a restore saves a copy of the current data first. | None | `Backup/`, `You/BackupRows.swift`, README |

> Status since the audit:
> - Find an exercise: fork PR #1 ranks results by name, aliases, words in any order and typos. "rdl" now finds Romanian Deadlift, and close names show above the create offer.
> - See previous performance: fork PR #2 adds a line under each exercise, such as "Last · Dec 24 · 3 × 8 · 80.0 kg", from the newest finished workout of any day.
> - Replace an exercise mid-workout: fork PR #3 adds Replace to every exercise's ⋯ and Skip to the day's exercises. Finish's existing question decides once whether a swap joins the plan.
> - Add an exercise mid-workout: fork PR #3 copies all of last time's sets.
> - Log a set: fork PR #4 adds "All remaining" to the keyboard bar, which copies a weight to the exercise's later undone sets of the same type.
> - Undo: fork PR #4 adds a 5 s Undo after a delete, and unticking the set that started the rest ends that rest.
> - Edit a completed workout: fork PR #8 adds an Edit mode. It offers to update the day's plan only when the workout is the latest of its day.
> - Review progress: fork PR #5 adds an estimated 1RM line, a date range, a best-by-reps card and a "new best" mark on a set when its tick beats a record.
> - Exercise info accuracy: fork PR #6 added 11 exercises and fork PR #9 added 35, for 249 in all. Fork PR #9 also rewrote the instructions of the 214 that existed before it. `docs/EXERCISES.md` lists the catalog.

I checked three screenshots: `docs/screenshots/today-light.png`, `workout-light.png` and `exercise-progress-light.png`. They match the code: big 56 to 60 pt set rows, ✓ on the right, the rest capsule and Finish at the bottom, and the + add-set button at the top right of each exercise header.

## What other apps do, and what lifters complain about

### Other apps show last time, swap exercises and flag records live

| Pattern | Who | Source |
|---|---|---|
| A PREVIOUS column showing the last session per set, taken from "any workout" or "same routine" | Hevy | [Hevy help: Previous Workout Values](https://help.hevyapp.com/hc/en-us/articles/34105442929943), [Hevy track workouts](https://www.hevyapp.com/features/track-workouts/) |
| Previous sets pre-loaded, and rest starts on its own when a set is finished | Strong | [repreturn comparison](https://repreturn.com/strong-app-vs-hevy/) (third-party) |
| Tap the set number to switch between normal, warm-up, drop and failure | Hevy | [Hevy track workouts](https://www.hevyapp.com/features/track-workouts/) |
| ⋯ per exercise: replace, reorder, remove, add to superset | Hevy | same |
| Replace from a list of similar exercises, for when a machine is taken | Alpha Progression, Boostcamp | [AP guide](https://alphaprogression.com/en/blog/alpha-progression-guide), [BarBend Boostcamp review](https://barbend.com/boostcamp-review/) |
| Per-exercise rest, auto-start on ✓, ±15 s | Hevy, Strong | [Hevy rest timer](https://www.hevyapp.com/features/workout-rest-timer/), [Strong App Store](https://apps.apple.com/za/app/id464254577) |
| A plate calculator button above the keyboard, using the bar and the plates you own | Hevy (Pro only in Strong) | [Hevy track workouts](https://www.hevyapp.com/features/track-workouts/), [Hevy vs Strong](https://www.hevyapp.com/compare/strong/) |
| A live PR notification when a set beats a record (1RM, reps, duration) | Hevy | [Hevy track workouts](https://www.hevyapp.com/features/track-workouts/) |
| A next-set recommendation bubble (weight, reps, optional RIR), and a warm-up calculator | Alpha Progression (Pro) | [AP guide](https://alphaprogression.com/en/blog/alpha-progression-guide) |
| e1RM and volume charts | Strong (Pro), Liftin', openGym | [Strong App Store](https://apps.apple.com/za/app/id464254577), [Liftin' App Store](https://apps.apple.com/app/id1445041669), [openGym README](https://raw.githubusercontent.com/DuarteSantos8/openGym/main/README.md) |
| After a workout: PRs, volume against the last session, and next-time suggestions | FitNotes iOS | [FitNotes App Store](https://apps.apple.com/app/id1059245195) |
| The next set's last-time values on the rest timer screen | GymBook | [GymBook App Store](https://apps.apple.com/app/id650113307) |
| "Log a set with one tap", progression rules, and RPE and RIR in one view | Liftin' | [Liftin' App Store](https://apps.apple.com/app/id1445041669) |
| Offline-first, weights prefilled from last time, supersets, drop and rest-pause sets | openGym (self-hosted, FOSS) | [openGym README](https://raw.githubusercontent.com/DuarteSantos8/openGym/main/README.md) |
| A gym mode with one-tap logging | wger (FOSS) | [F-Droid](https://f-droid.org/en/packages/de.wger.flutter/) |

Not verified: the widely reported Strong and Hevy behaviour where tapping a previous value copies it into the set, or ticking an empty set takes the greyed placeholder. I found no official doc that states it in this pass.

### Lifters complain most about paywalls, extra steps and lost data

The complaints fall into five groups:

- Paywalls:
  - Strong's free tier is capped at 3 routines, and its charts, e1RM and plate calculator are Pro ([Hevy vs Strong](https://www.hevyapp.com/compare/strong/), [Strong App Store](https://apps.apple.com/za/app/id464254577)).
  - Liftin' is free for only 5 workouts a month ([App Store](https://apps.apple.com/app/id1445041669)).
  - Alpha Progression puts progression, RIR and the plate calculator behind Pro ([guide](https://alphaprogression.com/en/blog/alpha-progression-guide)).
  - Boostcamp needs Pro to swap to any exercise ([BarBend](https://barbend.com/boostcamp-review/)).
- Clutter and extra steps:
  - JEFIT: "More and more pop up prompts… asking you to make more and more decisions" ([justuseapp](https://justuseapp.com/en/app/449810000/jefit-workout-planner-gym-log/reviews)).
  - Reddit-summary posts say lifters "consistently complain about apps that require too many steps to log a set" and dislike social features and gamification ([Setgraph blog, competitor](https://setgraph.app/ai-blog/best-workout-tracker-app-reddit)).
- Lost data and sync:
  - JEFIT: unsynced logs were gone after a login issue ([justuseapp](https://justuseapp.com/en/app/449810000/jefit-workout-planner-gym-log/reviews)).
  - Hevy: connection and saving errors dominate its problem reports ([justuseapp](https://justuseapp.com/en/app/1458862350/hevy-workout-tracker-gym-log/problems)).
  - FitNotes has no cloud sync ([App Store](https://apps.apple.com/app/id1059245195)).
- Timers: users hate rest timers that don't notify or that reset when you switch apps ([Setgraph](https://setgraph.app/ai-blog/best-workout-tracker-app-reddit)). GymBook's full-screen timer is called fragile ([App Store](https://apps.apple.com/app/id650113307)).
- Editing after finishing: a GymBook reviewer couldn't fix reps after closing a workout ([App Store](https://apps.apple.com/app/id650113307)). FitNotes' "replace exercise" sometimes replaced the wrong one ([App Store](https://apps.apple.com/app/id1059245195)).

## Kamae matched the best apps on the common case and trailed on changes mid-workout

| Flow | Kamae at the audit | Best pattern elsewhere | Gap or opportunity |
|---|---|---|---|
| Start a planned day | 1 tap, with the up-next day picked for you | The same (Strong and Hevy routines) | None. This is a strength. |
| Resume | 1 tap from the accessory, with every edit on disk | The same | Only resumable until the next day ends |
| Log as planned | 1 tap, and rest starts on its own | The same | None |
| Previous performance | Implicit (the plan is last time, per day), and 1 tap to the exercise page | Hevy's PREVIOUS column per set | Unlabelled and lost once you edit. Push A and Push B don't share. |
| Change weight across sets | Per set only | None found | Add "apply to remaining sets". |
| Progressive overload | Manual: beat the prefilled number | Suggestions in Alpha Progression and Liftin', next-time hints in FitNotes | An opt-in rep range and increment, with the suggestion shown inline |
| Exercise search | Substring on the name | Large libraries in Hevy and Strong (aliases not verified) | Aliases (RDL, OHP, DB and others) and matching words in any order |
| Replace an exercise | ✗ | Hevy's ⋯ Replace, and the similar-exercise lists in Alpha Progression and Boostcamp | A swap for this workout only that keeps the set count and pulls the new lift's last weights |
| Add an exercise mid-workout | ✓, 1 set | Hevy prefills all previous sets | Copy the full list of last time's sets, as the plan editor already does |
| Set types | ✓, 3 taps | Hevy: tap the number | A context menu on the label, for 2 taps |
| RPE and RIR | ✗ (RIR stored as 2) | RPE in Hevy, RIR in Liftin' and Alpha Progression | An opt-in RIR chip. The column already exists. |
| Supersets | ✗ | Hevy, Strong, openGym | Optional pairing, at lower priority |
| Plate calculator | ✗ | Hevy, above the keyboard | A chip in the existing keyboard bar |
| Undo | Untick only. Delete is final. | None found | A 5 s undo toast |
| Edit a finished workout | ✗ | Most apps allow it | An editable workout page |
| Progress | Heaviest weight, last 12 workouts | e1RM and volume charts, a live PR badge | An e1RM line, a date range, rep records, and a PR badge on ✓ |
| Price and privacy | Free, no account, offline, cross-platform backup | Paywalls, sync failures | Kamae's clearest advantage |

> Status: fork PRs #1 to #5 and #8 close the gaps for previous performance, changing weight across sets, exercise search, replacing an exercise, adding an exercise mid-workout, undo, editing a finished workout and progress. No fork PR covers progressive overload, set types, RPE and RIR, supersets or the plate calculator.

### Kamae's strengths are few taps, reliable data and a calm design

- It needs the fewest taps for the common case. The up-next day comes preselected, so a workout is Start (1) then ✓ per set (1), with rest starting on its own and skipped after the last set. That matches the praised Strong flow, with no setup.
- The self-updating plan is a real progressive-overload baseline with no data entry. Finish separates "this workout" from "the plan" clearly, with Keep as skipped, Remove from plan and Only this workout.
- Persistence is reliable. Every edit is a SQLite write, the rest timer survives relaunch, and backups are cross-platform and automatic. That answers the top complaints about other apps, lost workouts and sync failures, directly.
- The rest timer is everywhere: the bottom bar, the tab accessory, the Live Activity and Dynamic Island with the next set, a notification and a haptic.
- Exercise info is accurate: steps, muscle maps, animated figures, and notes in the workout.
- The UI is native iOS 26, with big targets and a calm design. There's no social feed, no paywall and no ads.
- Set types and the new-bests summary are clean, and warm-ups stay out of records.

### The biggest wins were a last-time line, better search and replace

I ranked the ideas by daily impact divided by effort. The last column names the fork PR that has done an idea since.

| # | Idea | Impact | Effort | Scope | Since the audit |
|---|---|---|---|---|---|
| 1 | A "last time" line under each exercise header ("last · 3 × 8 @ 80 kg · Dec 24"), from the exercise's history across all days. Optionally, grey per-set ghosts after a value is edited. | High | Low: the data is already in `Exercises.history` | Upstream | Fork PR #2 adds the line |
| 2 | Search aliases and word matching. Seed aliases (RDL, SLDL, OHP, DB, BB, "skull crusher" and others), and match every word in any order. With no results, suggest close matches before "create". | High | Low | Upstream | Fork PR #1 |
| 3 | Replace an exercise for this workout only. ⋯ on every exercise: Replace ▸ picker filtered to the same muscle. The new lift keeps the set count and reps and takes its own last weight. Finish asks whether it joins the plan. Day exercises can also be skipped in a workout. | High | Medium: the `applyWorkout` linkage | Upstream (fits the theme of issue #38) | Fork PR #3 |
| 4 | An undo toast after swipe-delete and untick, and cancelling the rest a mistaken tick started | Medium | Low | Upstream | Fork PR #4 |
| 5 | Apply a weight to the remaining sets, from a button in the keyboard bar | Medium-high | Low | Upstream | Fork PR #4 |
| 6 | Progress: an e1RM line option, a 3M, 6M, 1Y and All range, a rep-record table, and a subtle PR mark when ✓ beats a record | Medium-high | Medium | Upstream | Fork PR #5 |
| 7 | An opt-in progression rule per exercise (rep range and increment). When every set hits the top, the prefill goes up 2.5 with a small "+2.5" mark. Also an option not to lower the plan after a bad day. | Medium | Medium-high | Upstream as opt-in. The defaults are the owner's preference. | |
| 8 | Edit a finished workout: fix reps or weight, and records and plan recalculate | Medium | Medium | Upstream | Fork PR #8, with the plan updated only from a day's latest workout |
| 9 | Adding an exercise mid-workout copies all of last time's sets | Medium | Low: reuse `suggestedSets` | Upstream | Fork PR #3 |
| 10 | A set-type context menu on the label (2 taps), and long-press ✓ to tick all remaining sets of the exercise | Low-medium | Low | Upstream | |
| 11 | A plate calculator chip in the keyboard bar | Low-medium | Low-medium | Upstream | |
| 12 | Opt-in RIR per set (the column exists) | Low-medium | Medium | Personal (hypertrophy focus), upstream as opt-in | |
| 13 | Supersets | Low for this owner | High | Upstream later | |
| 14 | Multi-select in the picker when building a day, and "save empty workout as day" | Low | Low-medium | Upstream | |

Kamae's identity is worth guarding. Training days come first, prefill from last time stays the core, and the visuals stay calm. New information belongs in quiet captions, not columns or badges. Social features, streaks and paywall-style tiers don't belong at all.

## Five of the owner's ten scenarios passed at the audit

| # | Scenario | Result | Reason | Since the audit |
|---|---|---|---|---|
| A | Start Push Day and see last week's bench | Partial | 1 tap to start, and the sets are prefilled with last Push Day's done values. But nothing says "last week", and a different day's bench isn't shown. The real history is 1 tap away on the exercise page. | Fork PR #2 labels last time, from any day |
| B | Three sets matching the previous ones, one tap each | Pass | ✓ × 3, prefilled, with rest starting after each except the workout's final set. | |
| C | Swap incline bench for machine press without changing the routine | Partial | No replace. The workaround is Add exercise ▸ search ▸ tap (1 set) ▸ + + ▸ log, leave incline undone, then Finish ▸ Keep as skipped ▸ Only this workout. The plan stays intact, but it costs about 6 extra taps and 2 dialogs, and incline shows as skipped. | Fork PR #3 adds Replace |
| D | Search "rdl" finds Romanian Deadlift | Fail | Substring on the name only (`ExerciseGroups.swift:27`). The no-results screen offers to create a new exercise called "rdl", which invites a duplicate. | Fork PR #1: "rdl" finds Romanian Deadlift |
| E | Create a new exercise without leaving the workout | Pass | Add exercise ▸ + New exercise (or the no-results prompt) ▸ editor ▸ Save. It's added to the workout on its own (`ExercisePicker.addMadeExercise`). | |
| F | Undo an accidental complete or delete | Partial | Untick takes 1 tap, but the rest keeps running. Swipe-delete is final. You re-add with +, which copies the last set, and re-enter values if they differed. | Fork PR #4 adds Undo, and untick ends the rest |
| G | Phone dies mid-workout, then resume | Pass | Every edit is saved as it happens, and the relaunch shows Continue with the rest timer restored. The limit: it's resumable only until the end of the next day (`Workouts.active`). | |
| H | Finish with skipped sets and save actual performance | Pass | "Keep as skipped" keeps the plan. Done sets' actual values are saved and copied into the plan. | |
| I | Has bench improved over 3 months? | Partial | The chart shows only the last 12 workouts (about 6 to 12 weeks at 1 to 2 benches a week), heaviest weight only (reps ignored), with no range picker and no e1RM. "+X kg since {month}" and the 10-workout list help. | Fork PR #5 adds date ranges and e1RM |
| J | An upgrade keeps history and custom exercises | Pass | Room migrations (schemas v8 to v10). The Kitae to Kamae rename kept data. Seed additions don't duplicate custom exercises. Backups and auto-backup work. Caveat from the README: sideloaded and TestFlight copies keep separate data. | |

## Several competitor sources are marketing

- Competitor claims come from official pages and App Store listings where I could get them. Several comparison and Reddit-summary pages are competitor marketing (Hevy, Setgraph, repreturn) and are marked as such.
- I couldn't open Reddit threads directly, so Reddit sentiment here is second-hand.
- One scraped page (justuseapp) had embedded text addressed to AI tools. I ignored it.
