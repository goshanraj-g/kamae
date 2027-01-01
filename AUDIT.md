# Kamae repository audit

Audited on 2027-01-01 against `main` at `c65e244` (iPhone build 1.0 (7), Android 0.9.4). The focus is the iPhone app. Android is covered where the shared module or parity matters. Companion documents:

- [UX_REVIEW.md](UX_REVIEW.md): flows, competitor patterns, and the scenario walk-through
- [EXERCISE_AUDIT.md](EXERCISE_AUDIT.md): the exercise catalog in detail
- [IMPLEMENTATION_PLAN.md](IMPLEMENTATION_PLAN.md): ranked work, phase by phase

Everything here comes from reading the code. Nothing was built or run: this cloud machine has no Xcode, and Android wasn't built either.

## 1. Architecture

| Layer | Where | What it does |
|---|---|---|
| Shared module (`KitaeCore`) | `shared/src/commonMain/kotlin/ca/gureet/kitae/` | Room 3 database (schema v10) on the bundled SQLite driver. Plans, workouts, sets, history, stats, records, the exercise library sync, backups, settings file, muscles, motion figures and energy estimates. |
| iPhone glue | `shared/src/iosMain/.../ios/IPhone*.kt` | `IPhoneDatabase`, dates, motion and settings exposed to Swift |
| iPhone app | `ios/Kitae/` (~13k lines of SwiftUI) | Thin Swift wrappers over the shared module (`ios/Kitae/Database/*.swift`). Observable models (`Model/`), screens (`Today/`, `Workout/`, `Plans/`, `Exercises/`, `History/`, `You/`), Live Activity and widgets (`ios/KitaeWidgets`, `ios/Shared`) |
| Android app | `android/src/main/kotlin/ca/gureet/kitae/` | Jetpack Compose and Material 3, Navigation 3, DataStore for settings |
| Seed data | `ios/Kitae/Database/Seed.json`, `Exercises/Muscles/ExerciseMuscles.json`, `Exercises/Motion/ExerciseMotions.json` | One set of files for both apps. Android copies them in at build time (`android/build.gradle.kts:85-87`). |
| Website | `docs/` | kamae.fromkoyomi.org |

Notes that matter for contributions:

- The iPhone app was moved onto the shared module in Nov 2026 (#30 to #35). Most business rules now live in Kotlin, but some logic is still written twice. **Exercise search is one example:** Swift `exerciseGroups` in `ios/Kitae/Exercises/ExerciseGroups.swift:23` and Kotlin `exerciseGroups` in `android/.../app/Pages.kt:165` do the same thing. New search logic belongs in `shared/`, so both apps rank alike.
- Identifiers still say Kitae (`ca.gureet.kitae`, `Kitae.xcodeproj`, database file `kenko_database`). Don't rename these: backups and the database file depend on them.
- The database file and backup format go back to Kenko. The iPhone lays its file out exactly like Android's, so backups restore across platforms.

## 2. Data model and migrations

- Tables (`shared/.../database/Tables.kt`): `exercises` (with `libraryKey` and `usesWeight`), plans, days, day exercises, planned sets, `sessions` (workouts) and their sets (reps, weight in kg, type, rest, `isDone`, `rir`). Kamae's own tables outside Room's schema: `exercise_library`, exercise notes, and the body log (`BodyTables.kt`, `ExerciseNotes.kt`).
- Migrations: 8→9 adds `libraryKey`, 9→10 adds `usesWeight` (`Migrations.kt:22-55`). Exported schemas 8-10 are committed in `shared/schemas/`, and CI fails if a build changes them.
- `rir` is stored on every set as 2 and never asked for (`Database/Sessions.swift:30`, `Workouts.kt` `DEFAULT_RIR`). That's a free column for optional RIR entry.
- **Weight semantics:** every weight is stored in kg. Dumbbells are logged per hand and one-side exercises per side. This is only written down in a comment (`shared/.../model/ExerciseEnergy.kt:67-71`), and the UI never says "per hand". Assisted exercises store the assistance weight, and charts treat less as better.
- **Catalog updates on existing installs:** `ExerciseLibrary.sync` (`ExerciseLibrary.kt:41-65`) runs on every open. It adds library exercises the database hasn't been given yet and renames the ones in `formerNames`. It never updates an existing row's target, flags or instructions, so those fixes only reach new installs. See EXERCISE_AUDIT.md §1.3.

## 3. Workout lifecycle and persistence

| Question | Answer | Where |
|---|---|---|
| When is a set saved? | Every change is written to SQLite at once, then the workout is read back | `ios/Kitae/Model/Workout.swift:172` `save` |
| What if a write fails? | It's logged, and `assertionFailure` fires in debug builds only. In release the user sees nothing, and the rest timer still starts after a failed tick. | `Workout.swift:172-184`, `122-129` |
| Resume after a crash or dead battery | The unfinished workout is reloaded if it was started today or yesterday, and Today shows Continue | `Workouts.kt:63-77` `active` |
| Older unfinished workouts | Not resumable from Today. They stay in the database unfinished. | same |
| Rest timer across relaunch | Saved to `UserDefaults` with the workout's id and start time, and restored on open if it hasn't run out | `Model/RestTimerStore.swift` |
| Lock Screen and Dynamic Island | Live Activity with the next set, plus App Intents for the buttons | `ios/KitaeWidgets/RestTimerLiveActivity.swift`, `ios/Shared/RestTimerIntents.swift` |
| Finish | Done sets are copied back into the day's plan (`Plans.kt:74` `applyWorkout`), so the plan is always last time's numbers | `Workouts.finish` |
| Transactions | Each change goes through `database.write`. Multi-row steps such as finish run in the shared module. | `Workouts.kt`, `Plans.kt` |

Verdict: persistence is strong. Committed sets survive a kill, a crash or a dead battery. The gaps are silent write failures in release, no undo for deletes, and the two-day resume window.

## 4. Backups and when data can leave the phone

Kamae's own backups are zip files holding the database and a preferences file (`shared/.../backup/Backups.kt`, `PreferencesFile.kt`). They can be made by hand or automatically after each workout. A restore first saves a copy of the current data. Either app restores the other's backups.

When data can leave the phone:

| Path | iPhone | Android |
|---|---|---|
| OS cloud backup | **Yes, if iCloud Backup is on.** The database sits in Application Support and auto-backups in Documents. Neither is marked `isExcludedFromBackup` (no use of it anywhere), so both go into the iCloud backup and into computer backups. | **No.** `allowBackup="false"`, and `data_extraction_rules.xml` and `backup_rules.xml` exclude every domain from cloud backup and device transfer. |
| Files app or Finder | `UIFileSharingEnabled` is on, so Documents shows as On My iPhone › Kamae and in Finder's file sharing | Storage Access Framework folder picked in Settings |
| Chosen backup folder | If the user picks an iCloud Drive folder in Settings, every auto-backup syncs to iCloud | Same with a cloud-backed folder |
| Network | No networking code in the app, no analytics, no ads. `PrivacyInfo.xcprivacy` declares no tracking and only the UserDefaults API. | No INTERNET permission. Permissions are notifications and exact alarms for the rest timer only. |

The iCloud behaviour is a reasonable default, since it saves people who lose a phone. But it differs from Android and from the README's "Your data stays on your phone". It deserves a line in the README and a decision upstream, not a silent change.

Dependencies: ZIPFoundation 0.9.20 on iPhone. Android and shared use only AndroidX, Kotlin and Compose libraries.

## 5. Tests, CI and conventions

- **Tests:** about 155 shared JVM tests (`shared/src/jvmTest`), about 218 iPhone unit tests (`ios/KitaeTests`, including Room schema fixtures 8-10 and backup round trips), iPhone UI tests for swiping sets, and Android Robolectric/Roborazzi screen tests.
- **CI:** `check.yml` runs `./gradlew check :android:assembleDebug` and checks that Room schemas are committed. `iphone.yml` builds the shared framework and runs the Xcode tests on a simulator. Release, TestFlight and screenshot workflows are separate.
- **Conventions, inferred from history (there's no CONTRIBUTING file):**
  - One feature per PR, titled in plain words ("Let workouts lose sets and exercises…").
  - Every user-facing change gets a CHANGELOG line, often "Asked for in issue #N".
  - Both apps change together.
  - Comments are plain English with an SPDX header.
  - Every new exercise needs a seed entry, muscles, a motion, an energy entry and test count updates.
- **Upstream direction:** one open issue, #46 (more exercises). Recent PRs (#47, #48) add exercises in batches, fix set deletion and polish swipes. The maintainer is active, with about weekly PRs through Dec 24.

## 6. What the spec asks for, and where Kamae stands

✓ exists · ◐ partial · ✗ missing. Details and file references are in UX_REVIEW.md.

| Spec area | Status | Notes |
|---|---|---|
| Offline, local only, no accounts, ads or analytics | ✓ | See §4 for iCloud |
| Cross-platform backups, restore, auto-backup | ✓ | |
| Resume active workout in 1 tap | ✓ | Today's Continue or the tab accessory; 2-day window |
| Start next planned day in 1 tap | ✓ | The up-next day is preselected |
| Complete a prefilled set in 1 tap, rest auto-starts | ✓ | |
| Previous performance in the workout | ◐ | Prefilled values are last time's for that day, but unlabelled and per day only |
| Set types: warm-up, drop, failure, rest-pause | ✓ | |
| ± weight and rep steps above the keyboard | ✓ | −5/−2.5/+2.5/+5 and ±1 rep |
| Rest timer: ±15 s, skip, pause, Live Activity, restore | ✓ | |
| Per-exercise and per-set rest | ✓ | |
| Add exercise mid-workout, create exercise from the picker | ✓ | Adds one set only |
| Replace or skip an exercise mid-workout | ✗ | Day exercises can't even be removed from a workout |
| Undo for set delete or mistaken tick | ✗ | Delete is final; untick doesn't stop the rest |
| Forgiving search (aliases, tokens, typos) | ✗ | Substring on the name only |
| Equipment filter, multi-select picker | ✗ | Muscle filter and 5 recents only |
| RPE/RIR | ✗ | Column exists |
| Supersets | ✗ | |
| Edit a finished workout | ✗ | History is read-only |
| Repeat a previous workout | ◐ | Starting the day does it. No "repeat this one" in History. |
| Progress: e1RM, date ranges, rep records, volume | ◐ | Heaviest set over the last 12 workouts, plus Heaviest and Most reps tiles |
| Progression suggestions | ✗ | The self-updating plan is the baseline |
| kg and lb | ✓ | |
| Accurate, consistently named catalog | ◐ | 203 exercises, well cross-checked. Naming is inconsistent and a few targets look wrong. |
| Tracking types | ◐ | Weight+reps, reps only, seconds, weight+seconds; weighted and assisted in the energy model only. No distance. |
| Catalog validation tests | ◐ | Duplicates and cross-file references are tested. No sync of changed fields to existing installs. |
| Dynamic Type, VoiceOver, reduced motion | not audited | Needs a device pass |

## 7. Risks to keep in mind

1. **Parity.** Upstream ships both apps together. An iPhone-only PR is less likely to be merged unless the shared part lands first.
2. **Seed regeneration.** `scripts/make_seed.py` rewrites starter names from Kenko's database unless they're in its `NAMES` table. A rename made only in Seed.json would come undone.
3. **Backup compatibility.** A Room v11 column means a new identity hash on both apps and a newer backup version that older builds refuse. Prefer optional Seed.json fields and Kamae's own side tables, as EXERCISE_AUDIT.md §6 proposes.
4. **Plan = last performance.** Features like "apply to the remaining sets" or progression suggestions change what gets written back to the plan. They need to keep the plan's meaning clear.
