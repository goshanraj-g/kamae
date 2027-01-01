# Kamae repository audit

Audited on 2027-01-01 against `main` at `c65e244` (iPhone build 1.0 (7), Android 0.9.4). The focus is the iPhone app. Android is covered where the shared module or parity matters. Related documents:

- [UX_REVIEW.md](UX_REVIEW.md): flows, competitor patterns and the owner's scenarios
- [EXERCISE_AUDIT.md](EXERCISE_AUDIT.md): the exercise catalog in detail
- [IMPLEMENTATION_PLAN.md](IMPLEMENTATION_PLAN.md): ranked work, phase by phase

Everything here comes from reading the code. Nothing was built or run: this cloud machine has no Xcode, and Android wasn't built either.

Fork PRs #1 to #9 have since merged into the fork's `main`. Status notes mark the findings they fix. Everything else describes `c65e244`.

## One shared module sits under both apps

| Layer | Where | What it does |
|---|---|---|
| Shared module (`KitaeCore`) | `shared/src/commonMain/kotlin/ca/gureet/kitae/` | Room 3 database (schema v10) on the bundled SQLite driver. It holds plans, workouts, sets, history, stats, records, the exercise library sync, backups, the settings file, muscles, motion figures and energy estimates. |
| iPhone glue | `shared/src/iosMain/.../ios/IPhone*.kt` | `IPhoneDatabase`, dates, motion and settings exposed to Swift |
| iPhone app | `ios/Kitae/` (about 13k lines of SwiftUI) | Thin Swift wrappers over the shared module (`ios/Kitae/Database/*.swift`). Observable models (`Model/`), screens (`Today/`, `Workout/`, `Plans/`, `Exercises/`, `History/`, `You/`), and the Live Activity and widgets (`ios/KitaeWidgets`, `ios/Shared`) |
| Android app | `android/src/main/kotlin/ca/gureet/kitae/` | Jetpack Compose and Material 3, Navigation 3, DataStore for settings |
| Seed data | `ios/Kitae/Database/Seed.json`, `Exercises/Muscles/ExerciseMuscles.json`, `Exercises/Motion/ExerciseMotions.json` | One set of files for both apps. Android copies them in at build time (`android/build.gradle.kts:85-87`). |
| Website | `docs/` | kamae.fromkoyomi.org |

Three facts matter for contributions:

- The iPhone app moved onto the shared module in Nov 2026 (upstream #30 to #35). Most business rules now live in Kotlin, but some logic is still written twice. Exercise search was one example: Swift `exerciseGroups` in `ios/Kitae/Exercises/ExerciseGroups.swift:23` and Kotlin `exerciseGroups` in `android/.../app/Pages.kt:165` did the same thing.
  > Status: fork PR #1 moved search ranking into `shared/.../database/ExerciseSearch.kt`, so both apps rank alike.
- Identifiers still say Kitae (`ca.gureet.kitae`, `Kitae.xcodeproj`, database file `kenko_database`). Backups and the database file depend on them, so they stay as they are.
- The database file and backup format go back to Kenko. The iPhone lays out its file exactly like Android's, so backups restore across platforms.

## Data lives in Room tables plus Kamae's own side tables

- Tables (`shared/.../database/Tables.kt`): `exercises` (with `libraryKey` and `usesWeight`), plans, days, day exercises, planned sets, `sessions` (workouts) and their sets (reps, weight in kg, type, rest, `isDone`, `rir`). Kamae's own tables sit outside Room's schema: `exercise_library`, exercise notes, and the body log (`BodyTables.kt`, `ExerciseNotes.kt`).
- Migrations: 8→9 adds `libraryKey`, and 9→10 adds `usesWeight` (`Migrations.kt:22-55`). Exported schemas 8 to 10 are committed in `shared/schemas/`, and CI fails if a build changes them.
- `rir` is stored on every set as 2 and never asked for (`Database/Sessions.swift:30`, `Workouts.kt` `DEFAULT_RIR`). The column is free for optional RIR entry.
- Weight semantics: every weight is stored in kg. Dumbbells are logged per hand and one-side exercises per side. Only a comment says so (`shared/.../model/ExerciseEnergy.kt:67-71`), and the UI never says "per hand". Assisted exercises store the assistance weight, and charts treat less as better.
- Catalog updates on existing installs: at `c65e244`, `ExerciseLibrary.sync` (`ExerciseLibrary.kt:41-65`) runs on every open. It adds library exercises the database hasn't been given yet and renames the ones in `formerNames`. It never updates an existing row's target, flags or instructions, so those fixes reach new installs only. EXERCISE_AUDIT.md covers this under "Existing installs get new exercises and renames, not field fixes".
  > Status: fork PR #7 added `ExerciseLibrary.correct`, which replaces a target or instructions on open where the row still holds a former seed value. It never changes `usesWeight` or `isIsometric`. Fork PR #9 uses it to bring its rewritten instructions and its 10 moved exercises to existing installs.

## Every change to a workout is saved at once

| Question | Answer | Where |
|---|---|---|
| When is a set saved? | Every change is written to SQLite at once, then the workout is read back | `ios/Kitae/Model/Workout.swift:172` `save` |
| What if a write fails? | It's logged, and `assertionFailure` fires in debug builds only. In release the user sees nothing, and the rest timer still starts after a failed tick. | `Workout.swift:172-184`, `122-129` |
| Resume after a crash or dead battery | The unfinished workout is reloaded if it was started today or yesterday, and Today shows Continue | `Workouts.kt:63-77` `active` |
| Older unfinished workouts | Not resumable from Today. They stay in the database unfinished. | same |
| Rest timer across relaunch | Saved to `UserDefaults` with the workout's id and start time, and restored on open if it hasn't run out | `Model/RestTimerStore.swift` |
| Lock Screen and Dynamic Island | A Live Activity with the next set, plus App Intents for the buttons | `ios/KitaeWidgets/RestTimerLiveActivity.swift`, `ios/Shared/RestTimerIntents.swift` |
| Finish | Done sets are copied back into the day's plan (`Plans.kt:74` `applyWorkout`), so the plan always holds last time's numbers | `Workouts.finish` |
| Transactions | Each change goes through `database.write`. Multi-row steps such as finish run in the shared module. | `Workouts.kt`, `Plans.kt` |

Committed sets survive a kill, a crash or a dead battery. At `c65e244` three gaps remained: silent write failures in release, no undo for deletes, and the two-day resume window.

> Status: fork PR #4 fixed the first two. A failed save now shows "Couldn't save that change" and starts no rest, and a deleted set has a 5 s Undo. Debug builds on iPhone still stop at `assertionFailure`. No fork PR changes the resume window.

## On iPhone, data can leave the phone through iCloud backups

Kamae's own backups are zip files that hold the database and a preferences file (`shared/.../backup/Backups.kt`, `PreferencesFile.kt`). The user makes them by hand, or the app makes one after each workout. A restore first saves a copy of the current data. Either app restores the other's backups.

Data can leave the phone by these paths:

| Path | iPhone | Android |
|---|---|---|
| OS cloud backup | Yes, if iCloud Backup is on. The database sits in Application Support and auto-backups in Documents. Neither is marked `isExcludedFromBackup` (nothing uses it), so both go into the iCloud backup and into computer backups. | No. `allowBackup="false"`, and `data_extraction_rules.xml` and `backup_rules.xml` exclude every domain from cloud backup and device transfer. |
| Files app or Finder | `UIFileSharingEnabled` is on, so Documents shows as On My iPhone › Kamae and in Finder's file sharing | A Storage Access Framework folder picked in Settings |
| Chosen backup folder | If the user picks an iCloud Drive folder in Settings, every auto-backup syncs to iCloud | The same with a cloud-backed folder |
| Network | No networking code, no analytics and no ads. `PrivacyInfo.xcprivacy` declares no tracking and only the UserDefaults API. | No INTERNET permission. The only permissions are notifications and exact alarms, for the rest timer. |

The iCloud behaviour protects people who lose a phone. It also differs from Android and from the README's "Your data stays on your phone". Plan item 16 adds a line to the README, and whether to exclude the database is upstream's decision.

Dependencies: ZIPFoundation 0.9.20 on iPhone. Android and shared use only AndroidX, Kotlin and Compose libraries.

## CI tests both apps, and upstream ships one feature per PR

- Tests: about 155 shared JVM tests (`shared/src/jvmTest`), about 218 iPhone unit tests (`ios/KitaeTests`, including Room schema fixtures 8 to 10 and backup round trips), iPhone UI tests for swiping sets, and Android Robolectric and Roborazzi screen tests.
- CI: `check.yml` runs `./gradlew check :android:assembleDebug` and checks that Room schemas are committed. `iphone.yml` builds the shared framework and runs the Xcode tests on a simulator. Release, TestFlight and screenshot workflows are separate.
- Conventions come from history, because there's no CONTRIBUTING file:
  - One feature per PR, titled in plain words ("Let workouts lose sets and exercises…").
  - Every user-facing change gets a CHANGELOG line, often "Asked for in issue #N".
  - Both apps change together.
  - Comments are plain English with an SPDX header.
  - Every new exercise needs a seed entry, muscles, a motion, an energy entry and updated test counts.
- Upstream direction: one open issue, #46 (more exercises). Recent PRs (#47, #48) add exercises in batches, fix set deletion and polish swipes. The maintainer is active, with about one PR a week through Dec 24.

## At the audit, 11 of 25 spec areas were fully there

The marks describe `c65e244`: ✓ exists, ◐ partial, ✗ missing. UX_REVIEW.md has the details and file references. The last column names the fork PR that has changed a row since.

| Spec area | Status | Notes | Since the audit |
|---|---|---|---|
| Offline, local only, no accounts, ads or analytics | ✓ | iCloud backups are covered above | |
| Cross-platform backups, restore, auto-backup | ✓ | | |
| Resume the active workout in 1 tap | ✓ | Today's Continue or the tab accessory, within a 2-day window | |
| Start the next planned day in 1 tap | ✓ | The up-next day is preselected | |
| Complete a prefilled set in 1 tap, with rest starting on its own | ✓ | | |
| Previous performance in the workout | ◐ | Prefilled values are last time's for that day, but unlabelled and per day only | Fork PR #2 adds a "Last" line from any day |
| Set types: warm-up, drop, failure, rest-pause | ✓ | | |
| ± weight and rep steps above the keyboard | ✓ | −5, −2.5, +2.5 and +5, and ±1 rep | |
| Rest timer: ±15 s, skip, pause, Live Activity, restore | ✓ | | |
| Per-exercise and per-set rest | ✓ | | |
| Add an exercise mid-workout, create an exercise from the picker | ✓ | Adds one set only | Fork PR #3 copies all of last time's sets |
| Replace or skip an exercise mid-workout | ✗ | Day exercises can't even be removed from a workout | Fork PR #3 adds Replace and Skip |
| Undo for a set delete or a mistaken tick | ✗ | Delete is final, and untick doesn't stop the rest | Fork PR #4 adds a 5 s Undo, and untick ends its rest |
| Forgiving search (aliases, word order, typos) | ✗ | Substring on the name only | Fork PR #1 |
| Equipment filter, multi-select picker | ✗ | Muscle filter and 5 recents only | |
| RPE and RIR | ✗ | The column exists | |
| Supersets | ✗ | | |
| Edit a finished workout | ✗ | History is read-only | Fork PR #8 |
| Repeat a previous workout | ◐ | Starting the day does it. History has no "repeat this one". | |
| Progress: e1RM, date ranges, rep records, volume | ◐ | Heaviest set over the last 12 workouts, plus Heaviest and Most reps tiles | Fork PR #5 adds e1RM, date ranges and rep records, not volume |
| kg and lb | ✓ | | |
| Accurate, consistently named catalog | ◐ | 203 exercises, well cross-checked. Naming is inconsistent, and a few targets look wrong. | Fork PRs #7 and #9 fix targets and rewrite instructions. The catalog has 249 exercises. |
| Tracking types | ◐ | Weight and reps, reps only, seconds, and weight and seconds. Weighted and assisted exist in the energy model only. No distance. | |
| Catalog validation tests | ◐ | Duplicates and cross-file references are tested. Changed fields don't sync to existing installs. | Fork PR #7 syncs targets and instructions and adds `CatalogTest` |
| Dynamic Type, VoiceOver, reduced motion | Not audited | Needs a device pass | |

## Four constraints apply to any change

1. Parity. Upstream ships both apps together. An iPhone-only PR is less likely to be merged unless the shared part lands first.
2. Seed regeneration. `scripts/make_seed.py` rewrites starter names from Kenko's database unless they're in its `NAMES` table. A rename made only in Seed.json comes undone.
   > Status: fork PRs #1, #7 and #9 made `make_seed.py` keep aliases, targets (through a `TARGETS` override), instructions and former fields on a re-run. Names still go through `NAMES`.
3. Backup compatibility. A Room v11 column means a new identity hash on both apps and a newer backup version that older builds refuse. Optional Seed.json fields and Kamae's own side tables avoid both, as EXERCISE_AUDIT.md proposes under "Put the fields in Seed.json to skip a Room migration".
4. The plan is the last performance. Features like "apply to the remaining sets" or progression suggestions change what gets written back to the plan, so each one has to keep the plan's meaning clear.
