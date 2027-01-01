# Kamae exercise catalog audit

Audited on 2027-01-01 against `main` at `c65e244` (iPhone 1.0 (7), Android 0.9.4). `origin/more-exercises` holds two commits (`ecfb690`, `b0c5758`) that are already on `main`, squashed as `b32c304` (#48). Seed history: `9e3457e` moved the seed to `ios/`, `29b47ce` (#47) added 10 weighted exercises, and `b32c304` (#48) added 24 more and renamed Bayesian Curls.

Paths are relative to the repo root. `shared/.../database/` stands for `shared/src/commonMain/kotlin/ca/gureet/kitae/database/`.

The audit itself changes no code. The keys and ids it names are stable identifiers and must never change.

Fork PRs #1 to #9 have since merged into the fork's `main`. Status notes mark the problems they address. Everything else describes `c65e244`.

## The catalog is one seed file plus three files joined by key

### An exercise row has nine fields

| Field | Seed.json | DB column (`exercises`, Room v10) | Notes |
|---|---|---|---|
| `id` | Starters 1-75 only | `id` INTEGER PK autoincrement | Ids match Kitae for Android's `kenko.db`. Later exercises have no id and get the next free one (`Seed.kt:23-27`, `Seed.swift:13-15`). |
| `key` | All 203 | `libraryKey` TEXT, unique index | The permanent identity, "never changed or given to another exercise" (`Tables.kt:67-71`, `make_seed.py:21-22`). Custom exercises have NULL. |
| `name` | All | `name` TEXT | Copied once at insert. Unique case-insensitively at the app level only (`Exercises.kt:130,134`). No DB index. |
| `target` | All | `target` TEXT | One of 12 `MuscleGroup.stored` values (`Exercises.kt:237-256`). No Forearms, LowerBack, Adductors or Abductors group. |
| `isIsometric` | All | `isIsometric` | If true, `reps` stores seconds (`Tables.kt:253-254`). |
| `usesWeight` | All | `usesWeight` DEFAULT 1, added in v10 | If false, `Exercise.weight()` ignores the weight (`Tables.kt:78-79`). |
| `instructions` | All 203 | `instructions` | One step per line (`Tables.kt:87-91`). |
| `reference`, `restSeconds` | Optional, unused in the seed | Same names | |

> Status: fork PR #9 added Forearms, LowerBack, Adductors and Abductors to `MuscleGroup`, and rewrote the instructions of all 214 existing exercises.

Nothing else is stored. Equipment, aliases, unilateral, movement pattern and load meaning don't exist as data. Three files, each indexed by key, carry the rest:

| Data | File | Written by | Joined by |
|---|---|---|---|
| Muscles (primary and secondary) | `ios/Kitae/Exercises/Muscles/ExerciseMuscles.json` (`exercises[]`) | `scripts/motions/muscles.js` (`EXERCISES`, line 166 on) | `key` (`Muscles.kt:111-121`). Custom exercises fall back to their group's muscles. |
| Animation and gear | `ios/Kitae/Exercises/Motion/ExerciseMotions.json` | `scripts/motions/make.js` | `key` (`motion/ExerciseMotion.kt:209-212`). Custom exercises have none. |
| Energy, load factor, sides, assisted | `shared/.../model/ExerciseEnergy.kt:72-317` (`starters` map) | Hand-written | `key` (`ExerciseEnergy.kt:323-338`) |

Each JSON entry repeats the exercise `name` "to make the file easier to read" (`ExerciseMotion.kt:128`). Tests require it to equal the name in Seed.json (see [the tests](#tests-cover-identity-and-sync-not-key-format-or-tracking-rules)).

### One Seed.json seeds both apps

- `ios/Kitae/Database/Seed.json` is the single seed for both apps.
  - `scripts/make_seed.py` generates the starters (ids 1-75) from Kitae for Android's `kenko.db`, which is not in this repo. It applies the `KEYS` (lines 23-99), `WEIGHTLESS` (line 103) and `NAMES` (lines 111-113) overrides.
  - The 128 later exercises are hand-written in Seed.json, and a re-run keeps them (`make_seed.py:175-177`).
- iOS: `KitaeDatabase.swift:60` passes `Seed.bundledText()` (`Seed.swift:72-78`) to the shared `IPhoneDatabase` (`shared/src/iosMain/.../IPhoneDatabase.kt:59-60`). iOS runs the shared KMP Room database code, so both apps run the same sync.
- Android: the Gradle build copies the three JSON files from `ios/` into assets (`android/build.gradle.kts:85-87`), and `AppContainer.kt:36-40` decodes them. Shared tests read them through system properties (`shared/build.gradle.kts:74-76`).
- Both decoders ignore unknown JSON fields (`Seed.kt:132-133`, and Swift `Decodable` does the same by default). So new optional fields don't break older builds.

Re-running `make_seed.py` resets every starter name to Kenko's unless the name is in `NAMES`. Add every starter rename there.

### Existing installs get new exercises and renames, not field fixes

`buildKitaeDatabase` (`KitaeDatabase.kt:66-70`) registers the migrations from 8 to 9 and from 9 to 10, and a `Preparation` callback:

- `onCreate` (lines 80-90) inserts only the exercises that have an `id` (the 75 starters), plus the starter plan (`Seed.kt:96-99`).
- `onOpen` (lines 93-99) runs on every launch, restore and reset. It calls `ExerciseLibrary.create` and then `ExerciseLibrary.sync` (`ExerciseLibrary.kt:26-65`).

Sync works in three steps:

1. The `exercise_library(key)` table, outside Room, records which keys this DB has already been given. Sync never adds a key twice, so deleted exercises stay deleted (`LibraryTest.kt:87-102`).
2. For each seed key not yet given, if no row has that `libraryKey`, sync looks for a row with the same name (NOCASE):
   - No match: sync inserts the exercise (line 53).
   - A custom exercise has that name: sync adopts it. The row gets the key, and with it the animation, muscles and energy (lines 55-59, `LibraryTest.kt:105-116`).
   - A library exercise has that name because the user renamed it: sync inserts nothing but still marks the key as given. The new exercise never appears, and nothing tells the user. No test covers this path.
3. `rename()` (lines 79-92) applies `formerNames` (lines 71-73, currently only Bayesian Curls). It updates `name` only if the row still has the old name and no exercise already has the new name (`LibraryTest.kt:119-155`).

Sync never updates `target`, `isIsometric`, `usesWeight`, `instructions` or `reference` on an existing row. A fix to any of these in Seed.json reaches new installs only. Existing installs need a new mechanism, for example a pass like `rename()` with `formerTargets` that changes a value only where the stored value still equals the old seed value.

> Status: fork PR #7 corrects library exercises on existing installs.

The apps read muscles, motions and energy from the bundled files at runtime by key, so fixes to them do reach existing installs. The migrations (`Migrations.kt:22-55`) only added `libraryKey` (v9) and `usesWeight` (v10). No migration touches catalog content.

### Custom exercises have no key and fall back to their group

`libraryKey IS NULL` marks a custom exercise (`Tables.kt:67-71`). A custom exercise:

- has no animation (`ExerciseMotion.kt:212`).
- gets its group's muscles (`Muscles.kt:119-122`) and its group's energy (`ExerciseEnergy.kt:323-338`).
- can never be assisted (`Tables.kt:84-85`).

## The UI never says what a logged weight means

### The app supports six tracking types

| Type | How it is stored | Examples | Where |
|---|---|---|---|
| Weight × reps | `usesWeight=1, isIsometric=0` | Most exercises | Default |
| Bodyweight reps | `usesWeight=0` | Push-ups, Pull-ups, Dips | `Tables.kt:72-79`. `Seed.kt:100-101` zeroes the starter plan's weights. |
| Timed hold | `isIsometric=1`, and the `reps` column holds seconds | Plank, Wall Sit, L-Sit | `Tables.kt:60-61, 253-254`. The UI shows "Ns" (`ios/Kitae/Model/Weight.swift:132-137,178-183`). |
| Timed hold with weight | `isIsometric=1, usesWeight=1` | Farmer's Carry, Weighted Plank | Energy `carryFactor` (`ExerciseEnergy.kt:219,285`) |
| Weighted bodyweight | `usesWeight=1`. The logged weight is the added load, by convention only. | The 10 `weighted-*` exercises | Only the energy model knows (`bodyShare` 0.95 plus load, `ExerciseEnergy.kt:277-290`) |
| Assisted | The logged weight is the machine's help, so less is progress | Assisted Dips, Assisted Pull-ups | `isAssisted` comes from energy `loadFactor < 0` (`ExerciseEnergy.kt:36-38,197,203`, `Tables.kt:84-85`). Tested in `ios/KitaeTests/ExerciseTests.swift:245`. |

The app doesn't support distance, time with distance (a sled, or a carry measured in metres), separate reps or weight per side within one set, or custom assisted and weighted-bodyweight exercises. Sets also store `rir` (`Tables.kt:264`) and a set type.

### Only the energy model defines the weight

The one definition is a comment in the energy model (`ExerciseEnergy.kt:67-71`): "Dumbbells are counted as a pair at the weight of one, as people log them, and a side at a time as both sides done." In practice:

- Dumbbell pairs (`loadFactor = 2.0`) are logged per hand.
- Cable crossovers and flyes are also ×2, so they are logged per stack.
- Unilateral exercises (`sides = 2.0`) are logged per side, with reps per side.
- Sleds (leg press, hack squat, pendulum) use 0.7, so they are logged as the sled load.

All weights are stored in kg (`Weight.kt:8`). Neither the UI nor the instructions state any of this. It is the main metadata gap for showing per-hand or total weight correctly (see [the missing fields](#five-missing-fields-would-unlock-filters-aliases-and-clearer-weights)).

## The catalog had 203 exercises at the audit

> Status: fork PR #6 added 11 cable and machine exercises. Fork PR #9 added 35 more (249 in total, many of them machines and cables), moved 10 to a better muscle group and changed 59 muscle-map entries. For the current catalog, read `docs/EXERCISES.md`, which `scripts/exercise_reference.py` generates with every exercise's muscles and sources.

The 203 exercises were 75 starters (ids 1-75) and 128 library additions. By target: Core 32, Shoulders 25, Chest 22, Quads 21, Biceps 19, Triceps 17, Glutes 17, UpperBack 15, Lats 14, Hamstrings 10, Calves 6, Traps 5.

A script checked all four data sets and found them consistent:

- No key or name appears twice (names compared case-insensitively).
- Every key has a muscle entry, a motion and an energy entry, and no file has extra keys.
- Every JSON name equals its Seed name.

The equipment column is inferred from the key prefix, the motion's `gear` and the instructions. The flags mean:

- A: ambiguous. The name leaves out the equipment or variant, and a sibling exists.
- N: naming inconsistency.
- T: the target or muscle mapping is questionable (see [the target problems](#some-targets-contradict-their-muscle-map)). T? marks a weaker doubt.

In the "Logged as" column, sets count reps unless it says seconds. "Kg each" is the weight of one dumbbell or one handle. "Added kg" is load on top of bodyweight. "Assist kg" is the machine's help, where less is better.

### Chest (22)

| id | Name | key | Equipment | Logged as | Primary | Secondary | Flags |
|---|---|---|---|---|---|---|---|
| 21 | Bench Press | `barbell-bench-press` | Barbell | kg | chest | frontDelts, triceps | A |
| 22 | Incline Bench | `barbell-incline-bench-press` | Barbell | kg | chest | frontDelts, triceps | A, N (no "Press") |
| 23 | Pec Dec | `pec-deck` | Machine | kg | chest | frontDelts | N (misspelled, while "Reverse Pec Deck" is right) |
| 24 | Chest Fly | `dumbbell-flyes` | Dumbbells | kg each | chest | frontDelts | A, N (singular "Fly" against "Flyes") |
| 36 | Dumbbell Bench Press | `dumbbell-bench-press` | Dumbbells | kg each | chest | frontDelts, triceps | |
| 37 | Incline Dumbbell Press | `incline-dumbbell-press` | Dumbbells | kg each | chest | frontDelts, triceps | |
| 38 | Decline Bench Press | `barbell-decline-bench-press` | Barbell | kg | chest | triceps, frontDelts | A |
| 39 | Cable Crossovers | `cable-crossovers` | Cable (high pulleys) | kg each | chest | frontDelts | A (high-to-low not stated) |
| 40 | Push-ups | `push-ups` | Bodyweight | no weight | chest | frontDelts, triceps, abs | |
| 41 | Machine Chest Press | `machine-chest-press` | Machine | kg | chest | frontDelts, triceps | |
| | Decline Dumbbell Press | `decline-dumbbell-press` | Dumbbells | kg each | chest | triceps, frontDelts | |
| | Smith Machine Bench Press | `smith-machine-bench-press` | Smith machine | kg | chest | frontDelts, triceps | |
| | Smith Machine Incline Press | `smith-machine-incline-press` | Smith machine | kg | chest | frontDelts, triceps | |
| | Incline Machine Press | `incline-machine-press` | Machine | kg | chest | frontDelts, triceps | |
| | Incline Dumbbell Flyes | `incline-dumbbell-flyes` | Dumbbells | kg each | chest | frontDelts | |
| | Low-to-High Cable Flyes | `low-to-high-cable-flyes` | Cable | kg each | chest | frontDelts | |
| | Incline Push-ups | `incline-push-ups` | Bodyweight (bench) | no weight | chest | frontDelts, triceps | |
| | Decline Push-ups | `decline-push-ups` | Bodyweight (bench) | no weight | chest | frontDelts, triceps, abs | |
| | Chest Dips | `chest-dips` | Dip bars | no weight | chest | triceps, frontDelts | |
| | Weighted Push-ups | `weighted-push-ups` | Plate | added kg | chest | frontDelts, triceps, abs | |
| | Floor Press | `barbell-floor-press` | Barbell | kg | chest, triceps | frontDelts | A |
| | Svend Press | `plate-svend-press` | Plate | kg | chest | frontDelts, triceps | |

### Shoulders (25)

| id | Name | key | Equipment | Logged as | Primary | Secondary | Flags |
|---|---|---|---|---|---|---|---|
| 8 | Lateral Raises | `dumbbell-lateral-raises` | Dumbbells | kg each | sideDelts | frontDelts, traps | A |
| 9 | Shoulder Press | `dumbbell-shoulder-press` | Dumbbells | kg each | frontDelts | sideDelts, triceps, traps | A (Machine, Smith and Seated Barbell versions exist) |
| 10 | Face Pulls | `face-pulls` | Cable (rope) | kg | rearDelts | upperBack, traps | |
| 34 | Cable Lateral Raises | `cable-lateral-raises` | Cable | kg, per side | sideDelts | frontDelts, traps | A (single-arm not stated) |
| 35 | Upright Rows | `barbell-upright-rows` | Barbell | kg | sideDelts, traps | frontDelts, biceps | A |
| 48 | Overhead Press | `barbell-overhead-press` | Barbell | kg | frontDelts | sideDelts, triceps, traps | |
| 49 | Arnold Press | `arnold-press` | Dumbbells | kg each | frontDelts | sideDelts, triceps | |
| 50 | Front Raises | `dumbbell-front-raises` | Dumbbells | kg each | frontDelts | sideDelts, chest | A |
| 51 | Rear Delt Flyes | `dumbbell-rear-delt-flyes` | Dumbbells | kg each | rearDelts | upperBack, traps | A |
| | Seated Barbell Shoulder Press | `seated-barbell-shoulder-press` | Barbell | kg | frontDelts | sideDelts, triceps, traps | |
| | Machine Shoulder Press | `machine-shoulder-press` | Machine | kg | frontDelts | sideDelts, triceps, traps | |
| | Smith Machine Shoulder Press | `smith-machine-shoulder-press` | Smith machine | kg | frontDelts | sideDelts, triceps, traps | |
| | Push Press | `barbell-push-press` | Barbell | kg | frontDelts | sideDelts, triceps, traps, quads, glutes | |
| | Landmine Press | `landmine-press` | Landmine | kg, per side | frontDelts | chest, triceps | |
| | Pike Push-ups | `pike-push-ups` | Bodyweight | no weight | frontDelts | triceps, sideDelts, traps | |
| | Machine Lateral Raises | `machine-lateral-raises` | Machine | kg | sideDelts | frontDelts, traps | |
| | Cable Front Raises | `cable-front-raises` | Cable | kg | frontDelts | sideDelts, chest | |
| | Plate Front Raises | `plate-front-raises` | Plate | kg | frontDelts | sideDelts, chest | |
| | Reverse Pec Deck | `reverse-pec-deck` | Machine | kg | rearDelts | upperBack, traps | |
| | Cable Rear Delt Flyes | `cable-rear-delt-flyes` | Cable | kg each | rearDelts | upperBack, traps | |
| | Band Pull-Aparts | `band-pull-aparts` | Band | no weight | rearDelts | upperBack, traps | |
| | Dumbbell Upright Rows | `dumbbell-upright-rows` | Dumbbells | kg each | sideDelts, traps | frontDelts, biceps | |
| | Cable Upright Rows | `cable-upright-rows` | Cable | kg | sideDelts, traps | frontDelts, biceps | |
| | Y-Raises | `dumbbell-y-raises` | Dumbbells | kg each | frontDelts, sideDelts, traps | upperBack, rearDelts | A (incline prone, and no Cable Y-Raise) |
| | Lu Raises | `dumbbell-lu-raises` | Dumbbells | kg each | sideDelts, frontDelts | traps | A |

### Biceps (19)

| id | Name | key | Equipment | Logged as | Primary | Secondary | Flags |
|---|---|---|---|---|---|---|---|
| 1 | Curls | `dumbbell-curls` | Dumbbells | kg each | biceps | forearms | A (no equipment in the name, while Barbell and EZ-Bar Curls exist) |
| 2 | Barbell Curls | `barbell-curls` | Barbell | kg | biceps | forearms | |
| 3 | Preacher Curls | `ez-bar-preacher-curls` | EZ-bar (the text says bar or dumbbells) | kg | biceps | forearms | A (Dumbbell and Machine Preacher Curls exist) |
| 4 | Incline Bicep Curls | `incline-dumbbell-curls` | Dumbbells | kg each | biceps | forearms | N ("Bicep", unlike Curls and Cable Curls) |
| 32 | Bayesian Curls | `behind-the-back-cable-curls` | Cable (single handle) | kg, per side | biceps | forearms | |
| 52 | Hammer Curls | `hammer-curls` | Dumbbells | kg each | biceps, forearms | | A |
| 53 | Cable Curls | `cable-curls` | Cable | kg | biceps | forearms | |
| 54 | Concentration Curls | `concentration-curls` | Dumbbell | kg, per side | biceps | forearms | |
| | EZ-Bar Curls | `ez-bar-curls` | EZ-bar | kg | biceps | forearms | |
| | Dumbbell Preacher Curls | `dumbbell-preacher-curls` | Dumbbells | kg each | biceps | forearms | |
| | Machine Preacher Curls | `machine-preacher-curls` | Machine | kg | biceps | forearms | |
| | Spider Curls | `dumbbell-spider-curls` | Dumbbells | kg each | biceps | forearms | A |
| | Zottman Curls | `dumbbell-zottman-curls` | Dumbbells | kg each | biceps, forearms | | A |
| | Cable Hammer Curls | `cable-hammer-curls` | Cable | kg | biceps, forearms | | |
| | Reverse Curls | `barbell-reverse-curls` | Barbell | kg | forearms | biceps | T (forearm exercise, target Biceps) |
| | Wrist Curls | `dumbbell-wrist-curls` | Dumbbells | kg each | forearms | | T (forearm exercise, target Biceps) |
| | Reverse Wrist Curls | `dumbbell-reverse-wrist-curls` | Dumbbells | kg each | forearms | | T (forearm exercise, target Biceps) |
| | Cross-Body Hammer Curls | `dumbbell-cross-body-hammer-curls` | Dumbbells | kg, per side | biceps, forearms | | |
| | Drag Curls | `barbell-drag-curls` | Barbell | kg | biceps | forearms, rearDelts | A |

### Triceps (17)

| id | Name | key | Equipment | Logged as | Primary | Secondary | Flags |
|---|---|---|---|---|---|---|---|
| 5 | Tricep Push Down | `tricep-pushdowns` | Cable (rope in the animation, bar or rope in the text) | kg | triceps | | A, N (attachment not named, and "Push Down" against "Pushdowns") |
| 6 | Skull-Crushers | `ez-bar-skull-crushers` | EZ-bar (the text says barbell or EZ-bar) | kg | triceps | | A, N (hyphen, and Dumbbell Skull-Crushers exists) |
| 7 | Overhead Extensions | `dumbbell-overhead-tricep-extensions` | Dumbbell (the text also allows a cable rope) | kg | triceps | | A (Cable and EZ-Bar versions exist) |
| 55 | Dips | `dips` | Dip bars | no weight | triceps | chest, frontDelts | A (Chest Dips also exists, and this one targets Triceps) |
| 56 | Close-Grip Bench Press | `close-grip-bench-press` | Barbell | kg | triceps | chest, frontDelts | |
| 57 | Tricep Kickbacks | `dumbbell-tricep-kickbacks` | Dumbbells | kg, per side | triceps | | A |
| | Straight-Bar Pushdowns | `straight-bar-pushdowns` | Cable (straight bar) | kg | triceps | | |
| | Cable Overhead Extensions | `cable-overhead-tricep-extensions` | Cable | kg | triceps | | N (drops "Tricep") |
| | EZ-Bar Overhead Extensions | `ez-bar-overhead-tricep-extensions` | EZ-bar | kg | triceps | | N |
| | Dumbbell Skull-Crushers | `dumbbell-skull-crushers` | Dumbbells | kg each | triceps | | |
| | Cable Tricep Kickbacks | `cable-tricep-kickbacks` | Cable | kg, per side | triceps | | |
| | Bench Dips | `bench-dips` | Bench | no weight | triceps | frontDelts, chest | |
| | Assisted Dips | `assisted-dips` | Assisted machine | assist kg | triceps | chest, frontDelts | |
| | Diamond Push-ups | `diamond-push-ups` | Bodyweight | no weight | triceps | chest, frontDelts | |
| | Weighted Dips | `weighted-dips` | Dip bars and belt | added kg | triceps | chest, frontDelts | |
| | JM Press | `barbell-jm-press` | Barbell | kg | triceps | chest, frontDelts | |
| | Single-Arm Cable Pushdowns | `single-arm-cable-pushdowns` | Cable | kg, per side | triceps | | |

### Lats (14)

| id | Name | key | Equipment | Logged as | Primary | Secondary | Flags |
|---|---|---|---|---|---|---|---|
| 26 | Lat Pull-down | `lat-pulldowns` | Cable (wide bar) | kg | lats | biceps, upperBack, rearDelts | A, N ("Pull-down" against "Pulldowns") |
| 27 | Pull-ups | `pull-ups` | Pull-up bar | no weight | lats | biceps, upperBack, forearms | |
| 28 | Lat Prayers | `lat-prayers` | Cable (rope or bar) | kg | lats | triceps, abs | |
| 42 | Chin-ups | `chin-ups` | Pull-up bar | no weight | lats, biceps | upperBack, forearms | |
| 43 | Straight-Arm Pulldowns | `straight-arm-pulldowns` | Cable (bar) | kg | lats | rearDelts, triceps | |
| | Close-Grip Lat Pull-down | `close-grip-lat-pulldowns` | Cable (V-handle) | kg | lats | biceps, upperBack | N |
| | Single-Arm Lat Pull-down | `single-arm-lat-pulldowns` | Cable (single handle) | kg, per side | lats | biceps, upperBack | N |
| | Assisted Pull-ups | `assisted-pull-ups` | Assisted machine | assist kg | lats | biceps, upperBack | |
| | Neutral-Grip Pull-ups | `neutral-grip-pull-ups` | Pull-up bar | no weight | lats | biceps, forearms, upperBack | |
| | Dumbbell Pullovers | `dumbbell-pullovers` | Dumbbells | kg | lats, chest | triceps | T? (chest or lats, review) |
| | Weighted Pull-ups | `weighted-pull-ups` | Pull-up bar and belt | added kg | lats | biceps, upperBack, forearms | |
| | Weighted Chin-ups | `weighted-chin-ups` | Pull-up bar and belt | added kg | lats, biceps | upperBack, forearms | |
| | Machine Pullovers | `machine-pullovers` | Machine | kg | lats | chest, triceps | |
| | Machine Lat Pull-down | `machine-lat-pulldowns` | Machine | kg | lats | biceps, upperBack, rearDelts | N |

### UpperBack (15)

| id | Name | key | Equipment | Logged as | Primary | Secondary | Flags |
|---|---|---|---|---|---|---|---|
| 29 | Bent-over Rows | `barbell-bent-over-rows` | Barbell | kg | lats, upperBack | traps, rearDelts, biceps, lowerBack | A |
| 30 | Chest-Supported Rows | `chest-supported-dumbbell-rows` | Dumbbells | kg each | upperBack, lats | traps, rearDelts, biceps | A (no equipment in the name) |
| 44 | Seated Cable Rows | `seated-cable-rows` | Cable | kg | upperBack, lats | traps, rearDelts, biceps | |
| 45 | Single-Arm Dumbbell Rows | `single-arm-dumbbell-rows` | Dumbbell | kg, per side | lats | upperBack, rearDelts, biceps | |
| 46 | T-Bar Rows | `t-bar-rows` | T-bar or landmine | kg | upperBack, lats | traps, rearDelts, biceps, lowerBack | |
| 47 | Deadlift | `barbell-deadlift` | Barbell | kg | glutes, hamstrings, lowerBack | quads, traps, lats, forearms | T (target UpperBack) |
| | Rack Pulls | `barbell-rack-pulls` | Barbell | kg | upperBack, traps | glutes, hamstrings, lowerBack, forearms | T? (UpperBack, review) |
| | Dumbbell Bent-over Rows | `dumbbell-bent-over-rows` | Dumbbells | kg each | upperBack, lats | rearDelts, biceps, lowerBack | |
| | Pendlay Rows | `barbell-pendlay-rows` | Barbell | kg | upperBack, lats | rearDelts, biceps, lowerBack | |
| | Seal Rows | `barbell-seal-rows` | Barbell | kg | upperBack, lats | rearDelts, biceps | A (barbell or dumbbells) |
| | Machine Rows | `machine-rows` | Machine | kg | upperBack, lats | rearDelts, biceps | |
| | Single-Arm Cable Rows | `single-arm-cable-rows` | Cable | kg, per side | lats, upperBack | rearDelts, biceps | |
| | Inverted Rows | `inverted-rows` | Bar (rack or Smith) | no weight | upperBack, lats | rearDelts, biceps | |
| | Meadows Rows | `landmine-meadows-rows` | Landmine | kg, per side | upperBack, lats | rearDelts, biceps, forearms | |
| | Machine High Rows | `machine-high-rows` | Machine | kg | upperBack, lats | rearDelts, biceps | |

### Traps (5)

| id | Name | key | Equipment | Logged as | Primary | Secondary | Flags |
|---|---|---|---|---|---|---|---|
| 25 | Shrugs | `dumbbell-shrugs` | Dumbbells (the text also allows a barbell) | kg each | traps | forearms | A (Barbell Shrugs exists) |
| | Barbell Shrugs | `barbell-shrugs` | Barbell | kg | traps | forearms | |
| | Farmer's Carry | `dumbbell-farmers-carry` | Dumbbells | seconds, kg each | traps, forearms | abs, obliques | |
| | Smith Machine Shrugs | `smith-machine-shrugs` | Smith machine | kg | traps | forearms | |
| | Cable Shrugs | `cable-shrugs` | Cable | kg | traps | forearms | |

### Quads (21)

| id | Name | key | Equipment | Logged as | Primary | Secondary | Flags |
|---|---|---|---|---|---|---|---|
| 11 | Squats | `barbell-back-squats` | Barbell | kg | quads, glutes | adductors, hamstrings, lowerBack | A (Dumbbell, Smith, Bodyweight and Box versions exist) |
| 12 | Leg Press | `leg-press` | Machine (sled) | kg | quads | glutes, adductors | A (45-degree or horizontal) |
| 13 | Hack Squats | `hack-squats` | Machine | kg | quads | glutes, adductors | |
| 31 | Leg Extensions | `leg-extensions` | Machine | kg | quads | | |
| 33 | Smith-Squats | `smith-machine-squats` | Smith machine | kg | quads, glutes | adductors, hamstrings | N ("Smith-Squats") |
| 58 | Front Squats | `barbell-front-squats` | Barbell | kg | quads | glutes, adductors, abs | |
| 59 | Bulgarian Split Squats | `dumbbell-bulgarian-split-squats` | Dumbbells | kg each, per side | quads, glutes | adductors, hamstrings | A |
| 60 | Goblet Squats | `goblet-squats` | One dumbbell or kettlebell | kg | quads, glutes | adductors, abs | |
| 61 | Wall Sit | `wall-sit` | Bodyweight | seconds, no weight | quads | glutes | |
| | Trap Bar Deadlift | `trap-bar-deadlift` | Trap bar | kg | quads, glutes | hamstrings, lowerBack, traps, forearms | T? (Quads, defensible) |
| | Barbell Lunges | `barbell-lunges` | Barbell | kg | quads, glutes | hamstrings, adductors | |
| | Walking Lunges | `dumbbell-walking-lunges` | Dumbbells | kg each | quads, glutes | hamstrings, adductors | A |
| | Reverse Lunges | `dumbbell-reverse-lunges` | Dumbbells | kg each | glutes, quads | hamstrings, adductors | A |
| | Split Squats | `dumbbell-split-squats` | Dumbbells | kg each, per side | quads, glutes | adductors | A |
| | Step-ups | `dumbbell-step-ups` | Dumbbells | kg each, per side | quads, glutes | hamstrings | A |
| | Dumbbell Squats | `dumbbell-squats` | Dumbbells | kg each | quads, glutes | adductors | Near-duplicate of Goblet Squats (different hold) |
| | Bodyweight Squats | `bodyweight-squats` | Bodyweight | no weight | quads, glutes | adductors | |
| | Box Squats | `barbell-box-squats` | Barbell | kg | quads, glutes | hamstrings, adductors, lowerBack | A |
| | Pendulum Squats | `pendulum-squats` | Machine | kg | quads | glutes, adductors | |
| | Belt Squats | `belt-squats` | Belt squat (machine or belt) | kg | quads, glutes | adductors, hamstrings | |
| | Sissy Squats | `sissy-squats` | Bodyweight (post) | no weight | quads | abs | |

### Hamstrings (10)

| id | Name | key | Equipment | Logged as | Primary | Secondary | Flags |
|---|---|---|---|---|---|---|---|
| 14 | Stiff Legged Deadlift | `barbell-stiff-legged-deadlift` | Barbell | kg | hamstrings, glutes | lowerBack, forearms | N ("Stiff-Legged"), and a near-duplicate of the Romanian Deadlift |
| 15 | Lying Leg Curls | `lying-leg-curls` | Machine | kg | hamstrings | calves | |
| 62 | Romanian Deadlift | `barbell-romanian-deadlift` | Barbell | kg | hamstrings, glutes | lowerBack, forearms | A (Dumbbell and Single-Leg versions exist) |
| 63 | Seated Leg Curls | `seated-leg-curls` | Machine | kg | hamstrings | calves | |
| 64 | Good Mornings | `good-mornings` | Barbell | kg | hamstrings | glutes, lowerBack | |
| | Dumbbell Romanian Deadlift | `dumbbell-romanian-deadlift` | Dumbbells | kg each | hamstrings, glutes | lowerBack, forearms | |
| | Single-Leg Romanian Deadlift | `dumbbell-single-leg-romanian-deadlift` | Dumbbells | kg, per side | hamstrings, glutes | lowerBack | A |
| | Standing Leg Curls | `standing-leg-curls` | Machine | kg, per side | hamstrings | calves | |
| | Nordic Curls | `nordic-hamstring-curls` | Bodyweight (anchor) | no weight | hamstrings | calves | |
| | Glute-Ham Raises | `glute-ham-raises` | GHD | no weight | hamstrings | glutes, calves, lowerBack | |

### Glutes (17)

| id | Name | key | Equipment | Logged as | Primary | Secondary | Flags |
|---|---|---|---|---|---|---|---|
| 17 | Hip Thrusts | `barbell-hip-thrusts` | Barbell | kg | glutes | hamstrings, quads | A (Machine and Smith versions exist) |
| 18 | Lunges | `dumbbell-lunges` | Dumbbells (optional) | kg each | glutes, quads | hamstrings, adductors | A, T (target Glutes, while the other lunges target Quads) |
| 65 | Glute Bridges | `glute-bridges` | Bodyweight | no weight | glutes | hamstrings | |
| 66 | Cable Kickbacks | `cable-glute-kickbacks` | Cable (ankle strap) | kg, per side | glutes | hamstrings | |
| 67 | Hip Abductions | `machine-hip-abductions` | Machine | kg | abductors | glutes | A (machine not in the name) |
| | Sumo Deadlift | `barbell-sumo-deadlift` | Barbell | kg | glutes, adductors, hamstrings | quads, lowerBack, traps, forearms | |
| | Machine Hip Thrusts | `machine-hip-thrusts` | Machine | kg | glutes | hamstrings | |
| | Single-Leg Hip Thrusts | `single-leg-hip-thrusts` | Bench | no weight, per side | glutes | hamstrings | |
| | Barbell Glute Bridges | `barbell-glute-bridges` | Barbell | kg | glutes | hamstrings | |
| | Cable Pull-throughs | `cable-pull-throughs` | Cable | kg | glutes, hamstrings | lowerBack | |
| | Kettlebell Swings | `kettlebell-swings` | Kettlebell | kg | glutes, hamstrings | lowerBack, abs, frontDelts | |
| | Back Extensions | `back-extensions` | Hyperextension bench | no weight | lowerBack, glutes | hamstrings | T (erector spinae, target Glutes) |
| | Hip Adductions | `machine-hip-adductions` | Machine | kg | adductors | | T (target Glutes) |
| | Cable Hip Abductions | `cable-hip-abductions` | Cable (ankle strap) | kg, per side | abductors | glutes | |
| | Weighted Back Extensions | `weighted-back-extensions` | Hyperextension bench and plate | added kg | lowerBack, glutes | hamstrings | T (same as Back Extensions) |
| | Smith Machine Hip Thrusts | `smith-machine-hip-thrusts` | Smith machine | kg | glutes | hamstrings, quads | |
| | Curtsy Lunges | `dumbbell-curtsy-lunges` | Dumbbells | kg each | glutes, quads | abductors, adductors, hamstrings | A |

### Calves (6)

| id | Name | key | Equipment | Logged as | Primary | Secondary | Flags |
|---|---|---|---|---|---|---|---|
| 16 | Calf Raises | `standing-calf-raises` | Step or machine (unspecified) | kg | calves | | A (step or machine, and `usesWeight` is true) |
| 68 | Seated Calf Raises | `seated-calf-raises` | Machine | kg | calves | | |
| | Leg Press Calf Raises | `leg-press-calf-raises` | Machine (leg press) | kg | calves | | |
| | Single-Leg Calf Raises | `single-leg-calf-raises` | Step | no weight, per side | calves | | |
| | Smith Machine Calf Raises | `smith-machine-calf-raises` | Smith machine | kg | calves | | |
| | Donkey Calf Raises | `donkey-calf-raises` | Machine (or partner) | kg | calves | | |

### Core (32)

| id | Name | key | Equipment | Logged as | Primary | Secondary | Flags |
|---|---|---|---|---|---|---|---|
| 19 | Sit-ups | `sit-ups` | Bodyweight | no weight | abs | obliques | |
| 20 | Leg Raises | `lying-leg-raises` | Bodyweight | no weight | abs | obliques | |
| 69 | Plank | `plank` | Bodyweight | seconds, no weight | abs | obliques, frontDelts | |
| 70 | Side Plank | `side-plank` | Bodyweight | seconds, no weight, per side | obliques | abs, abductors | |
| 71 | Crunches | `crunches` | Bodyweight | no weight | abs | obliques | |
| 72 | Cable Crunches | `cable-crunches` | Cable | kg | abs | obliques | |
| 73 | Russian Twists | `russian-twists` | Plate (optional) | kg | obliques | abs | |
| 74 | Hanging Leg Raises | `hanging-leg-raises` | Pull-up bar | no weight | abs | obliques, forearms | |
| 75 | Ab Wheel Rollouts | `ab-wheel-rollouts` | Ab wheel | no weight | abs | obliques, lats, frontDelts | |
| | Hanging Knee Raises | `hanging-knee-raises` | Pull-up bar | no weight | abs | obliques, forearms | Near-duplicate of Captain's Chair Knee Raises |
| | Captain's Chair Knee Raises | `captains-chair-knee-raises` | Captain's chair | no weight | abs | obliques | |
| | Toes-to-Bar | `toes-to-bar` | Pull-up bar | no weight | abs | obliques, lats, forearms | |
| | Decline Sit-ups | `decline-sit-ups` | Decline bench | no weight | abs | obliques | |
| | V-ups | `v-ups` | Bodyweight | no weight | abs | obliques | |
| | Bicycle Crunches | `bicycle-crunches` | Bodyweight | no weight | abs, obliques | | |
| | Reverse Crunches | `reverse-crunches` | Bodyweight | no weight | abs | obliques | |
| | Machine Crunches | `machine-crunches` | Machine | kg | abs | obliques | |
| | Dead Bugs | `dead-bugs` | Bodyweight | no weight | abs | obliques | |
| | Bird Dogs | `bird-dogs` | Bodyweight | no weight | lowerBack, abs | glutes, obliques | |
| | Hollow Body Hold | `hollow-body-hold` | Bodyweight | seconds, no weight | abs | obliques | |
| | Mountain Climbers | `mountain-climbers` | Bodyweight | no weight | abs | frontDelts, quads, obliques | |
| | Pallof Press | `cable-pallof-press` | Cable | kg, per side | obliques, abs | | |
| | Cable Woodchoppers | `cable-woodchoppers` | Cable | kg, per side | obliques | abs, frontDelts | |
| | Side Bends | `dumbbell-side-bends` | Dumbbells | kg, per side | obliques | abs | A |
| | Weighted Plank | `weighted-plank` | Plate | seconds, added kg | abs | obliques, frontDelts | |
| | Weighted Sit-ups | `weighted-sit-ups` | Plate | added kg | abs | obliques | |
| | Weighted Crunches | `weighted-crunches` | Plate | added kg | abs | obliques | |
| | Weighted Decline Sit-ups | `weighted-decline-sit-ups` | Decline bench and plate | added kg | abs | obliques | |
| | Weighted Hanging Leg Raises | `weighted-hanging-leg-raises` | Pull-up bar and dumbbell | added kg | abs | obliques, forearms | |
| | Dragon Flags | `dragon-flags` | Bench | no weight | abs | obliques, lowerBack | |
| | L-Sit | `l-sit` | Dip bars or parallettes | seconds, no weight | abs | quads, triceps | |
| | Copenhagen Plank | `copenhagen-plank` | Bench | seconds, no weight, per side | adductors, obliques | abs | |

### Seven naming patterns are inconsistent

| Pattern | Examples |
|---|---|
| Starters leave out the equipment that later siblings name | Curls, Barbell Curls and EZ-Bar Curls. Shoulder Press and Machine Shoulder Press. Shrugs and Barbell Shrugs. Squats and Dumbbell Squats. |
| Spelling and hyphens | "Pec Dec" against "Reverse Pec Deck". "Tricep Push Down" against "Straight-Bar Pushdowns". "Lat Pull-down" against "Straight-Arm Pulldowns". "Smith-Squats" against names in the "Smith Machine Squats" style. "Stiff Legged" with no hyphen. "Bent-over" where other names use title case. |
| Singular and plural | "Chest Fly" against "Incline Dumbbell Flyes". Most reps exercises are plural, but Leg Press, Deadlift, Landmine Press and all holds are singular. |
| Movement word dropped | "Incline Bench" has no "Press". "Overhead Extensions" and "Cable Overhead Extensions" have no "Tricep". |
| "Bicep" in one name only | "Incline Bicep Curls", but "Curls" and "Cable Curls". |
| Starter instructions cover more than the name, so they overlap later siblings | Preacher Curls ("bar or dumbbells"), Skull-Crushers ("barbell or EZ-bar"), Overhead Extensions ("or a cable rope"), Tricep Push Down ("bar or rope", though the animation draws a rope), Shrugs ("or a barbell"), Shoulder Press ("sit or stand") |
| Variant implied, not named | Cable Lateral Raises is single-arm, per its instructions. Cable Crossovers is high-to-low. Leg Press is a 45° sled (the animation has a footplate and safeties). |

> Status: fork PR #9 rewrote all 214 existing instructions, so the quotes above are from `c65e244`.

### Some targets contradict their muscle map

These are spot checks.

| Exercise (key) | Target at the audit | Issue | Reference |
|---|---|---|---|
| Deadlift (`barbell-deadlift`) | UpperBack, with primary muscles glutes, hamstrings and lowerBack | The target contradicts its own muscle map. References give the gluteus maximus and erector spinae as targets. It also disagrees with Trap Bar Deadlift (Quads) and Sumo Deadlift (Glutes). | [weighttraining.guide](https://weighttraining.guide/exercises/barbell-deadlift) (targets: gluteus maximus, erector spinae). ExRx files it under ErectorSpinae, seen in the URL path only because the page blocks fetching. |
| Lunges (`dumbbell-lunges`) | Glutes | Every other lunge and split squat targets Quads. | Internal consistency |
| Hip Adductions (`machine-hip-adductions`) | Glutes | It works the adductors, not the glutes. There is no Adductors group, so it is filed under Glutes. | [StrengthLog](https://www.strengthlog.com/hip-adduction-machine/) (primary: adductors) |
| Back Extensions, Weighted Back Extensions | Glutes, with primary muscles lowerBack and glutes | They mainly work the erector spinae. There is no LowerBack group. | [Wikipedia: Hyperextension](https://en.wikipedia.org/wiki/Hyperextension_(exercise)) |
| Reverse Curls, Wrist Curls, Reverse Wrist Curls | Biceps | These are forearm exercises (the reverse curl targets the brachioradialis). There is no Forearms group, though the map has `forearms`. | [weighttraining.guide](https://weighttraining.guide/exercises/barbell-reverse-curl) |
| Dumbbell Pullovers | Lats, with primary muscles lats and chest | A research summary suggests more pec major than lats. Keeping Lats is defensible, but review it. | [Wikipedia: Pullover](https://en.wikipedia.org/wiki/Pullover_(exercise)) |
| Trap Bar Deadlift | Quads | Defensible: a hex bar raises the knee moment and quad activation. | [Swinton et al. 2011](https://pubmed.ncbi.nlm.nih.gov/21659894/), [Stronger by Science](https://www.strongerbyscience.com/trap-bar-deadlift/) |
| Rack Pulls | UpperBack, with primary muscles upperBack and traps | Many sources class it as a hinge (erectors, glutes). Review it. | Internal consistency with Deadlift |

> Status: fork PR #9 added the four missing groups and moved 10 exercises to a better group. `docs/EXERCISES.md` shows current targets.

The muscle map has 19 regions (`Muscles.kt:18-41`) and no rotator cuff, brachialis or tibialis region. So a future entry such as Cable External Rotations has no exact region.

### Six near-duplicates are distinct and worth keeping

Keep both in each pair, and tell them apart with aliases or clearer names.

| Pair | Status |
|---|---|
| Stiff Legged Deadlift and Romanian Deadlift | Distinct (knee bend). Keep both. |
| Goblet Squats and Dumbbell Squats | Distinct (hold position). Keep both. |
| Hanging Knee Raises and Captain's Chair Knee Raises | Distinct (support). Keep both. |
| Dips (Triceps) and Chest Dips (Chest) | Distinct (lean). "Dips" is ambiguous. |
| Tricep Push Down and Straight-Bar Pushdowns | Distinct only if Push Down uses a rope, and its instructions don't say so. |
| Machine Rows and Machine High Rows | Distinct. |

## Ten exercises on the owner's list were missing

> Status: fork PRs #6 and #9 added exercises since. `docs/EXERCISES.md` lists what exists now.

| Wanted | Status at the audit | Existing key or note |
|---|---|---|
| Single-Arm Cable Lateral Raise | Present under another name | `cable-lateral-raises` "Cable Lateral Raises" (the instructions are one arm, and energy has `sides=2`) |
| Behind-the-Back Cable Lateral Raise | Missing | |
| Cable Y-Raise | Missing | Only `dumbbell-y-raises` (prone incline) |
| Cross-Body Cable Tricep Extension | Missing | |
| Rope Tricep Pushdown | Present, ambiguous | `tricep-pushdowns` "Tricep Push Down" (the animation is a rope, the text says bar or rope) |
| V-Bar Tricep Pushdown | Missing | |
| Cable Preacher Curl | Missing | EZ-bar, dumbbell and machine preacher curls exist |
| Chest-Supported T-Bar Row | Missing | `t-bar-rows` is the standing version |
| Iso-Lateral Machine Row | Present, generic | `machine-rows` (no split between plate-loaded and pin) |
| High-to-Low Cable Fly | Present under another name | `cable-crossovers` (high pulleys, hands down) |
| 45-Degree Leg Press | Present, ambiguous | `leg-press` |
| Horizontal Leg Press | Missing | |
| Smith Machine Romanian Deadlift | Missing | Barbell and dumbbell RDL exist |
| Reverse Hack Squat | Missing | |
| Seated Hip Abduction | Present under another name | `machine-hip-abductions` "Hip Abductions" |
| Cable External Rotation | Missing | The map has no rotator-cuff region |
| Machine Chest Press | Present | `machine-chest-press` |
| Pec Deck | Present, misspelled | `pec-deck` "Pec Dec" |
| Reverse Pec Deck | Present | `reverse-pec-deck` |
| Smith incline bench | Present | `smith-machine-incline-press` |
| Hack Squat | Present | `hack-squats` |
| Leg Extension | Present | `leg-extensions` |
| Seated and Lying Leg Curl | Present | `seated-leg-curls`, `lying-leg-curls` (also `standing-leg-curls`) |
| Lat Pull-Down variants | Present: wide, close-grip V-handle, single-arm, machine | Missing: reverse-grip (underhand) |
| Seated Cable Row | Present | `seated-cable-rows`, `single-arm-cable-rows` |
| Hip Thrust | Present | Barbell, machine, Smith, single-leg |
| Bulgarian Split Squat | Present | `dumbbell-bulgarian-split-squats` |
| Assisted Pull-up | Present | `assisted-pull-ups` (assisted meaning) |
| Weighted Pull-up and Dip | Present | `weighted-pull-ups`, `weighted-chin-ups`, `weighted-dips` |
| Farmer's Carry | Present | `dumbbell-farmers-carry` (timed, with weight) |
| Plank | Present | `plank`, `side-plank`, `weighted-plank` |

### Add 31 exercises in three priority tiers

The additions keep the house style: plural names for reps exercises, with the equipment first where siblings differ. Keys follow the existing `equipment-modifier-movement` pattern.

Each addition needs these changes:

- a Seed.json entry with no id
- a `muscles.js` entry, then a regenerated `ExerciseMuscles.json`
- a `make.js` pose, then a regenerated `ExerciseMotions.json`
- an `ExerciseEnergy.kt` entry
- an update to the exercise count (203 at the audit) in `BackupsTest.kt:197,242`
- a CHANGELOG entry

The painters already draw the gear listed (such as cable, handle, pad, post, roller, footplate, tbar and barbell), so no painter change is needed unless a row says so.

P1 is what the owner asked for that was missing.

| # | Name | Key | Target | Primary | Secondary | Logged as | Notes |
|---|---|---|---|---|---|---|---|
| 1 | Behind-the-Back Cable Lateral Raises | `cable-behind-the-back-lateral-raises` | Shoulders | sideDelts | frontDelts, traps | kg, per side | Cable, single handle, behind the body |
| 2 | Cable Y-Raises | `cable-y-raises` | Shoulders | sideDelts, frontDelts, traps | upperBack, rearDelts | kg each | Mirrors `dumbbell-y-raises`, with two low pulleys crossed |
| 3 | Cross-Body Cable Tricep Extensions | `cable-cross-body-tricep-extensions` | Triceps | triceps | | kg each | Two high pulleys, often also done one arm at a time |
| 4 | V-Bar Tricep Pushdowns | `cable-v-bar-pushdowns` | Triceps | triceps | | kg | The cable handle may need a `v` variant |
| 5 | Cable Preacher Curls | `cable-preacher-curls` | Biceps | biceps | forearms | kg | Pad, low cable and bar |
| 6 | Chest-Supported T-Bar Rows | `chest-supported-t-bar-rows` | UpperBack | upperBack, lats | traps, rearDelts, biceps | kg (plates) | Pad and tbar |
| 7 | Iso-Lateral Machine Rows | `machine-iso-lateral-rows` | UpperBack | upperBack, lats | rearDelts, biceps | kg (plates) | Keep it separate from the pin-stack `machine-rows`, because the loads aren't comparable |
| 8 | Horizontal Leg Press | `machine-horizontal-leg-press` | Quads | quads | glutes, adductors | kg (stack) | Energy loadFactor about 1.0, not 0.7 |
| 9 | Smith Machine Romanian Deadlift | `smith-machine-romanian-deadlift` | Hamstrings | hamstrings, glutes | lowerBack, forearms | kg | |
| 10 | Reverse Hack Squats | `machine-reverse-hack-squats` | Quads (review, often filed under Glutes) | glutes, quads | hamstrings, adductors | kg (sled) | See [manual review](#eleven-items-need-manual-review) |
| 11 | Cable External Rotations | `cable-external-rotations` | Shoulders | rearDelts (closest region) | | kg, per side | Works the rotator cuff ([StrengthLog](https://www.strengthlog.com/cable-external-shoulder-rotation/): infraspinatus, supraspinatus, teres minor). A region could be added later. |

Four P1 items need a rename, not an addition: Rope Tricep Pushdowns, Single-Arm Cable Lateral Raises, 45-Degree Leg Press and Machine Hip Abductions (see [the renames](#rename-for-clarity-never-change-the-key)). Keep Cable Crossovers and add the alias "High-to-Low Cable Flyes".

P2 is common gym staples that were missing.

| # | Name | Key | Target | Primary | Secondary | Logged as |
|---|---|---|---|---|---|---|
| 12 | Reverse-Grip Lat Pulldowns | `reverse-grip-lat-pulldowns` | Lats | lats, biceps | upperBack | kg |
| 13 | Machine Tricep Extensions | `machine-tricep-extensions` | Triceps | triceps | | kg |
| 14 | Seated Dip Machine | `machine-seated-dips` | Triceps | triceps | chest, frontDelts | kg |
| 15 | Machine Glute Kickbacks | `machine-glute-kickbacks` | Glutes | glutes | hamstrings | kg, per side |
| 16 | Standing Machine Calf Raises | `machine-standing-calf-raises` | Calves | calves | | kg |
| 17 | Smith Machine Bulgarian Split Squats | `smith-machine-bulgarian-split-squats` | Quads | quads, glutes | adductors, hamstrings | kg, per side |
| 18 | Iso-Lateral Chest Press | `machine-iso-lateral-chest-press` | Chest | chest | frontDelts, triceps | kg (plates) |
| 19 | Mid-Cable Flyes | `cable-mid-flyes` | Chest | chest | frontDelts | kg each |
| 20 | Single-Arm Cable Curls | `single-arm-cable-curls` | Biceps | biceps | forearms | kg, per side |
| 21 | Overhead Cable Curls | `cable-overhead-curls` | Biceps | biceps | | kg each |
| 22 | Seated Dumbbell Shoulder Press | `seated-dumbbell-shoulder-press` | Shoulders | frontDelts | sideDelts, triceps | kg each |

Add item 22 only if `dumbbell-shoulder-press` is narrowed to standing. Otherwise skip it.

P3 is nice to have. Each item needs a map, group or gear decision first.

| # | Name | Key | Target | Blocker or note |
|---|---|---|---|---|
| 23 | Safety Bar Squats | `safety-bar-squats` | Quads | New gear drawing |
| 24 | Cable Hip Adductions | `cable-hip-adductions` | Glutes at the audit | No Adductors group |
| 25 | Reverse Hyperextensions | `machine-reverse-hyperextensions` | Glutes | |
| 26 | Suitcase Carry | `dumbbell-suitcase-carry` | Core | Timed, with weight, per side |
| 27 | Dead Hang | `dead-hang` | Lats? | No Forearms group, and it is a hold |
| 28 | Single-Leg Leg Extensions | `single-leg-extensions` | Quads | Per side, or solve it with a unilateral flag |
| 29 | Single-Leg Leg Press | `single-leg-leg-press` | Quads | Per side |
| 30 | Smith Machine Reverse Lunges | `smith-machine-reverse-lunges` | Quads | |
| 31 | Tibialis Raises | `tibialis-raises` | Calves? | No tibialis region |

> Status: fork PR #9 added the Adductors and Forearms groups, so the group blockers on items 24 and 27 no longer apply.

Don't add technique variants such as paused, tempo, deficit, or grip widths beyond those listed. They belong in exercise notes (`ExerciseNotes.kt`) or set types.

During sync, a new name can collide with user data. A custom exercise with exactly the new name (case-insensitive) is adopted. A near-miss such as "Cable Preacher Curl" (singular) becomes a duplicate. A user-renamed library exercise with the new name blocks the addition, and nothing tells the user (see [how sync reaches existing installs](#existing-installs-get-new-exercises-and-renames-not-field-fixes)).

## Rename for clarity, never change the key

The stable `id` and `key` must not change, because they tie history, plans, notes, muscles, motions and energy together.

Names follow Equipment, then Modifier, then Movement, and keep the catalog's plural style. Making all 203 names singular would churn every name for no functional gain. Priority 1 fixes real ambiguity or misspelling. Priority 2 is for consistency only.

| Pri | Key (unchanged) | Current | Proposed |
|---|---|---|---|
| 1 | `dumbbell-curls` | Curls | Dumbbell Curls |
| 1 | `ez-bar-preacher-curls` | Preacher Curls | EZ-Bar Preacher Curls |
| 1 | `tricep-pushdowns` | Tricep Push Down | Rope Tricep Pushdowns (and tighten the instructions to rope) |
| 1 | `pec-deck` | Pec Dec | Pec Deck |
| 1 | `smith-machine-squats` | Smith-Squats | Smith Machine Squats |
| 1 | `cable-lateral-raises` | Cable Lateral Raises | Single-Arm Cable Lateral Raises |
| 1 | `dumbbell-overhead-tricep-extensions` | Overhead Extensions | Dumbbell Overhead Tricep Extensions |
| 1 | `ez-bar-skull-crushers` | Skull-Crushers | EZ-Bar Skull Crushers |
| 1 | `dumbbell-lateral-raises` | Lateral Raises | Dumbbell Lateral Raises |
| 1 | `dumbbell-shoulder-press` | Shoulder Press | Dumbbell Shoulder Press |
| 1 | `dumbbell-shrugs` | Shrugs | Dumbbell Shrugs |
| 1 | `chest-supported-dumbbell-rows` | Chest-Supported Rows | Chest-Supported Dumbbell Rows |
| 1 | `dumbbell-flyes` | Chest Fly | Dumbbell Flyes |
| 1 | `leg-press` | Leg Press | 45-Degree Leg Press (only together with adding Horizontal Leg Press) |
| 1 | `machine-hip-abductions` | Hip Abductions | Machine Hip Abductions |
| 1 | `machine-hip-adductions` | Hip Adductions | Machine Hip Adductions |
| 2 | `incline-dumbbell-curls` | Incline Bicep Curls | Incline Dumbbell Curls |
| 2 | `barbell-incline-bench-press` | Incline Bench | Incline Barbell Bench Press |
| 2 | `barbell-back-squats` | Squats | Barbell Back Squats |
| 2 | `barbell-bench-press` | Bench Press | Barbell Bench Press |
| 2 | `barbell-decline-bench-press` | Decline Bench Press | Decline Barbell Bench Press |
| 2 | `barbell-stiff-legged-deadlift` | Stiff Legged Deadlift | Stiff-Legged Deadlift |
| 2 | `barbell-hip-thrusts` | Hip Thrusts | Barbell Hip Thrusts |
| 2 | `barbell-romanian-deadlift` | Romanian Deadlift | Barbell Romanian Deadlift |
| 2 | `dumbbell-lunges` | Lunges | Dumbbell Lunges |
| 2 | `barbell-bent-over-rows` | Bent-over Rows | Barbell Bent-Over Rows |
| 2 | `barbell-upright-rows` | Upright Rows | Barbell Upright Rows |
| 2 | `dumbbell-front-raises` | Front Raises | Dumbbell Front Raises |
| 2 | `dumbbell-rear-delt-flyes` | Rear Delt Flyes | Dumbbell Rear Delt Flyes |
| 2 | `hammer-curls` | Hammer Curls | Dumbbell Hammer Curls |
| 2 | `dumbbell-tricep-kickbacks` | Tricep Kickbacks | Dumbbell Tricep Kickbacks |
| 2 | `lat-pulldowns` | Lat Pull-down | Lat Pulldowns |
| 2 | `close-grip-lat-pulldowns` | Close-Grip Lat Pull-down | Close-Grip Lat Pulldowns |
| 2 | `single-arm-lat-pulldowns` | Single-Arm Lat Pull-down | Single-Arm Lat Pulldowns |
| 2 | `machine-lat-pulldowns` | Machine Lat Pull-down | Machine Lat Pulldowns |
| 2 | `cable-overhead-tricep-extensions` | Cable Overhead Extensions | Cable Overhead Tricep Extensions |
| 2 | `ez-bar-overhead-tricep-extensions` | EZ-Bar Overhead Extensions | EZ-Bar Overhead Tricep Extensions |
| 2 | `standing-calf-raises` | Calf Raises | Standing Calf Raises |

Some later names default to dumbbells but have no sibling with other equipment, such as Spider Curls, Zottman Curls, Walking Lunges, Reverse Lunges, Step-ups and Y-Raises. An equipment filter serves them better than renames (see [the missing fields](#five-missing-fields-would-unlock-filters-aliases-and-clearer-weights)).

### What a rename touches

- Existing DBs get the new name only through `ExerciseLibrary.formerNames` (`ExerciseLibrary.kt:71-73,79-92`). Add every old name there.
- User-renamed rows keep their name. Sync also skips the rename if any exercise already has the new name, including a user's custom "Dumbbell Curls". That user then sees both.
- History, plans and notes reference `id`, so a rename doesn't affect them. Backups carry names, and an old backup gets renamed again on open, because `onOpen` runs sync.
- The list is ordered by name (`Exercises.kt:16`). Renames move starters into "Barbell …" and "Dumbbell …" clusters, and users will see the new order. Search still finds "Curls" by substring, but after the fix it no longer finds "Pec Dec". That argues for aliases (see [the missing fields](#five-missing-fields-would-unlock-filters-aliases-and-clearer-weights)).

Mirror every rename in these places:

- Seed.json
- `make_seed.py` `NAMES` (lines 111-113) for ids 1-75, or a regeneration reverts the rename
- `muscles.js` and `ExerciseMuscles.json`
- `make.js` and `ExerciseMotions.json`. `MusclesTest.kt:26-39`, `ExerciseMotionTest.kt:28-38`, `ExerciseMusclesTests.swift:21-31` and `ExerciseMotionTests.swift:26-34` assert that the names match.
- the comments in `ExerciseEnergy.kt`
- about 27 hard-coded starter names in the shared, iOS and Android tests (for example `ExercisesTest.kt:130`)
- the debug launch, which finds exercises by name (`ios/Kitae/Debug/DebugLaunch.swift:139-150`, and `ios/Kitae/Exercises/ExercisesView.swift:118` for "Incline Bench" and "Deadlift")
- the alt text in `docs/index.html:102-153`

The apps have no localization. Android has only `res/values`, and iOS has no string catalog. Exercise names are DB data. If localization is ever added, translate by `libraryKey` at display time instead of renaming rows.

## Five missing fields would unlock filters, aliases and clearer weights

An equipment filter, search aliases, a unilateral flag, a movement pattern and an explicit tracking type each need a field that didn't exist:

| Field | Purpose | At the audit |
|---|---|---|
| `equipment` (enum: barbell, dumbbell, ez-bar, cable, machine, plate-loaded, smith, kettlebell, band, bodyweight, other) | Filter chips beside the muscle filter (`ExerciseGroups.swift:23-28`, Android `app/Pages.kt:165-168`) | Only inferable from the key prefix or the motion gear |
| `aliases` (list of strings) | Let search find "pec dec", "hyperextension", "high to low fly", "RDL" and "skullcrusher" | Search matches `name` only (iOS `localizedStandardContains`, Android `contains(ignoreCase)`) |
| `unilateral` (bool) | Show "per side" and drive energy `sides` | Only `ExerciseEnergy.sides` |
| `pattern` (push-h, push-v, pull-h, pull-v, squat, hinge, lunge, isolation, carry, core) | Grouping and balance stats | None |
| `load` (total, perHand, perSide, added, assist, none) | Label the weight field, and replace `isAssisted` from energy | Implied by `loadFactor`, the `weighted-` prefix and `usesWeight` |

> Status: fork PR #1 ranks exercise search and adds other names for exercises. Fork PR #9 changed 77 aliases.

### Put the fields in Seed.json to skip a Room migration

Add them as optional fields on library entries in Seed.json, and read them at runtime by `libraryKey`, the way muscles and motions already work.

- Both decoders ignore unknown keys (`Seed.kt:132-133`), so old builds are unaffected.
- Add nullable properties to `Seed.Exercise` (`Seed.kt:22-38`, `Seed.swift:12-27`) and a `byKey` lookup.
- Search matches the name or an alias. Change it in `exerciseGroups` in both apps, or better, move it into shared.
- The identity hash and backups stay the same, and existing installs get the data at once.
- Custom exercises get equipment "Other", `unilateral=false`, and a `load` derived from `usesWeight`.

### For custom exercises, use a side table outside Room

If custom exercises must carry these fields, there are two options, and the first is better.

1. A side table outside Room, for example `exercise_details(exerciseId PK, equipment, unilateral, load)`. It follows the existing pattern in `ExerciseNotes.kt` and `BodyTables.kt`. It lives in the same DB file, so backups carry it automatically, and the identity hash doesn't change. Older versions ignore the table.
2. Room v11 columns on `exercises`. The current schema is v10 (`KitaeDatabase.kt:32`, `shared/schemas/ca.gureet.kitae.database.KitaeDatabase/{8,9,10}.json`). This option needs:
   - a new identity hash. `Tables.kt:13-17` warns that changing the entity means "neither app could open the other's database" until both ship.
   - `Migration(10, 11)` in `Migrations.kt`
   - `ios/KitaeTests/RoomSchema11.json` and `RoomSchemaTest`
   - `11 to "<hash>"` added to `Backups.identityHashes` (`backup/Backups.kt:102-106`)

   Older app versions would then refuse new backups with `NewerVersion` (`Backups.kt:216-220`). That is too big for a small upstream PR.

A backup is a zip holding `kenko_database` (the whole SQLite file, including `exercise_library`, `exercise_notes` and the body tables), an optional `kenko_database-wal`, and `settings.preferences_pb` (`Backups.kt:75-89`). Catalog metadata in Seed.json is not in backups and doesn't need to be.

## Tests cover identity and sync, not key format or tracking rules

These tests existed at the audit:

| Check | Where |
|---|---|
| Seed keys are unique, DB keys equal seed keys, and starters have ids 1-75 | `DatabaseTest.kt:36-60`, `ios/KitaeTests/LibraryTests.swift:22-49` |
| Every key has a motion, muscles and energy, with no extras | `LibraryTests.swift:46-48`, `MusclesTest.kt:26-39`, `ExerciseMotionTest.kt:28-38` (which also rejects duplicate motion keys), `BodyTest.kt:169-176` |
| JSON names equal Seed names | `MusclesTest.kt:32`, `ExerciseMotionTest.kt:34`, `ExerciseMusclesTests.swift:21-31`, `ExerciseMotionTests.swift:26-34` |
| Primary muscles are non-empty and don't overlap the secondary ones, and every name is a valid muscle | `MusclesTest.kt:31-37`, and `muscles.js:381-382` at generation |
| `isIsometric` is true exactly when energy has `holdMETs` | `BodyTest.kt:174-175` |
| Every exercise has instructions | `DatabaseTest.kt:31` |
| Weightless keys match `usesWeight=0`, and the starter plan has no weight on them | `DatabaseTest.kt:51-52`, `LibraryTests.swift:36-44` |
| Library sync: an exercise arrives once, a deleted one stays deleted, same-name adoption works, renames apply, and no rename lands on a taken name | `LibraryTest.kt:87-155` |
| Motion sanity (limb lengths, floor, timing) | `ExerciseMotionTest.kt`, `scripts/motions/check.js` |

Add these checks as one test class in shared `jvmTest` that reads the bundled files:

1. Key format: every key matches `^[a-z0-9]+(-[a-z0-9]+)*$`.
2. Keys are append-only. Keep a golden `shipped-keys.txt` and assert that every shipped key is still in Seed.json. At the audit, editing a later exercise's key passed every test but cut existing rows off from their animation, muscles and energy.
3. Names are unique case-insensitively in Seed.json. At the audit, only a count mismatch after sync caught a clash, and only indirectly.
4. No seed name equals another key's `formerNames` entry, and every `formerNames` key exists in the seed.
5. `target` is a valid `MuscleGroup.stored` value. An unknown value lands in the "other" section with no warning.
6. The tracking fields agree:
   - `weighted-*` implies `usesWeight`.
   - Assisted (`loadFactor < 0`) implies `usesWeight && !isIsometric`.
   - `isIsometric && usesWeight` implies `carryFactor > 0`.
   - `!usesWeight` implies `loadFactor == 1`.
7. Starter ids are contiguous and later entries have none. The first half exists (`DatabaseTest.kt:40`). Add the second.
8. `make_seed.py` `NAMES`: assert that every starter whose Seed name differs from its `formerNames` or Kenko original appears in `NAMES`. Or write a Python test that asserts `NAMES` contains every `formerNames` key for ids 1-75.
9. If the metadata fields are added: every value is in its enum, and aliases are unique across exercises and never equal another exercise's name.
10. The silent skip in sync (a user-renamed library exercise whose name equals a new library exercise's name) needs a test, whatever behaviour is chosen.

## Eleven items need manual review

| Item | Why it is uncertain |
|---|---|
| Deadlift target (UpperBack, or Hamstrings or Glutes?) | Needs an owner decision. Fixing it needs a new "former target" sync pass to reach existing installs. |
| Reverse Hack Squat target (Quads or Glutes) | Sources differ, and machine designs differ. |
| Dumbbell Pullovers target (Lats or Chest) | The research summary leans to chest. The answer depends on straight-arm or bent-arm form. |
| Rack Pulls target (UpperBack or a hinge) | Depends on pin height. |
| Back Extensions, Hip Adductions and the forearm curls, filed under Glutes or Biceps | The 12-group `MuscleGroup` lacks LowerBack, Adductors and Forearms. Adding a group is a larger change (UI sections, energy fallback, muscle fallback). |
| Cable External Rotations mapped to rearDelts | The map has no rotator-cuff region. |
| Energy `loadFactor` for new plate-loaded machines (iso-lateral, chest-supported T-bar, reverse hack) | Choosing 0.7 (sled) or 1.0 is a guess without a reference. |
| Whether "Cable Crossovers" should become "High-to-Low Cable Flyes" | Both names are common, and an alias avoids churn. |
| Plural house style against the owner's singular names | An upstream maintainer choice. This audit keeps plural. |
| Per-hand or total weight for cable flyes (`loadFactor 2`) | Gyms vary (one stack each side), and the UI doesn't document it. |
| ExRx classifications | Cited only by URL category. exrx.net blocks automated fetches, so the audit didn't read the target and synergist lists directly. |

> Status: fork PR #9 added the four missing groups and moved 10 exercises to a better group. Fork PR #7 corrects library exercises on existing installs. `docs/EXERCISES.md` shows current targets.
