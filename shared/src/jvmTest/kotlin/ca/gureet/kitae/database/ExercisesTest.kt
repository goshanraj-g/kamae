// SPDX-License-Identifier: GPL-3.0-or-later

package ca.gureet.kitae.database

import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/** Exercises: their details, making and changing them, and how they've gone, as the iPhone's `ExerciseTests` check them. */
class ExercisesTest : DatabaseFileTest() {
    private lateinit var database: KitaeDatabase
    private lateinit var plan: PlanWithDays
    private val exercises get() = database.exercises()
    private val benchId get() = plan.days[0].exercises[0].exercise.id

    @BeforeTest
    fun openDatabase() = runBlocking {
        database = openFollowingStarterPlan()
        plan = assertNotNull(database.plans().plan(assertNotNull(database.plans().currentId())))
    }

    @AfterTest
    fun closeDatabase() {
        database.close()
    }

    /** Does a workout of Push A on [date] with only bench's first sets changed to [bench] and done, then finishes it. */
    private suspend fun workout(date: Long, bench: List<SetDraft>): Long {
        val day = plan.days[0]
        val workouts = database.workouts()
        val id = workouts.start(day.day.id, date, date * 86_400_000)
        val planned = workouts.exercises(id, day.day.id).first().sets
        for ((set, draft) in planned.zip(bench)) {
            workouts.update(set.id, draft)
            workouts.setDone(set.id, true)
        }
        workouts.finish(id, FinishMode.KeepSkipped, addNewSets = false, now = date * 86_400_000 + 3_600_000)
        return id
    }

    @Test
    fun stepsLeaveOutTypedNumbers() {
        val exercise = Exercise(name = "Bench", target = "Chest", instructions = "1. Lie back\n2) Press it up\n\n   Keep your feet down  \n10. Rack it")
        assertEquals(listOf("Lie back", "Press it up", "Keep your feet down", "Rack it"), exercise.steps)
        assertTrue(Exercise(name = "Plank", target = "Core").steps.isEmpty())
    }

    @Test
    fun referencesHaveToBeWebAddresses() {
        assertEquals("https://youtu.be/abc", Exercises.savedReference("  youtu.be/abc "))
        assertEquals("http://example.com", Exercises.savedReference("http://example.com"))
        assertNull(Exercises.savedReference("   "))
        fun link(reference: String) = Exercise(name = "", target = "", reference = Exercises.savedReference(reference)).referenceLink
        assertEquals("https://youtu.be/abc", link("youtu.be/abc"))
        assertNull(link("not a link"))
        assertNull(link("ftp://example.com"))
        assertNull(link("localhost"))
    }

    @Test
    fun newExercisesNeedANameOfTheirOwn() = runBlocking {
        val id = exercises.create(
            ExerciseDraft(
                name = "  Cable Fly ",
                muscle = MuscleGroup.Chest,
                restSeconds = 60,
                instructions = "Pull the handles together.\n",
                reference = "example.com/fly",
            ),
        )
        val saved = assertNotNull(exercises.exercise(id))
        assertEquals("Cable Fly", saved.name)
        assertEquals(MuscleGroup.Chest, saved.muscle)
        assertTrue(saved.usesWeight)
        assertEquals(60, saved.restSeconds)
        assertEquals("Pull the handles together.", saved.instructions)
        assertEquals("https://example.com/fly", saved.reference)

        assertEquals(NameProblem.ExerciseTaken, assertFailsWith<NameProblemException> { exercises.create(ExerciseDraft(name = "cable fly")) }.problem)
        assertEquals(NameProblem.Empty, assertFailsWith<NameProblemException> { exercises.create(ExerciseDraft(name = "  ")) }.problem)
        assertEquals(
            NameProblem.ExerciseTaken,
            assertFailsWith<NameProblemException> { exercises.update(id, ExerciseDraft(name = "Bench Press")) }.problem,
        )

        val renamed = ExerciseDraft(saved).copy(
            name = "Cable Crossover Fly",
            muscle = MuscleGroup.Shoulders,
            isIsometric = true,
            usesWeight = false,
            reference = "",
        )
        exercises.update(id, renamed)
        val updated = assertNotNull(exercises.exercise(id))
        assertEquals("Cable Crossover Fly", updated.name)
        assertEquals("Shoulders", updated.target)
        assertTrue(updated.isIsometric)
        assertFalse(updated.usesWeight)
        assertFalse(ExerciseDraft(updated).usesWeight)
        assertNull(updated.reference)
        assertEquals(bundledSeed.exercises.size + 1, exercises.all().size)
    }

    @Test
    fun latsAreShownAsBackButStayStoredAsLats() = runBlocking {
        assertEquals(MuscleGroup.UpperBack, MuscleGroup.Lats.shown)
        assertEquals(MuscleGroup.UpperBack, MuscleGroup.UpperBack.shown)
        assertEquals(MuscleGroup.Traps, MuscleGroup.Traps.shown)
        assertEquals(MuscleGroup.LowerBack, MuscleGroup.LowerBack.shown)
        assertEquals(listOf(MuscleGroup.Lats), MuscleGroup.entries.filter { it.shown != it })

        // Editing an exercise stored as Lats without touching its muscle keeps it as it's stored.
        val id = exercises.create(ExerciseDraft(name = "Straight-arm Pulldown", muscle = MuscleGroup.Lats))
        val saved = assertNotNull(exercises.exercise(id))
        assertEquals("Lats", saved.target)
        exercises.update(id, ExerciseDraft(saved).copy(name = "Straight-arm Cable Pulldown"))
        assertEquals("Lats", assertNotNull(exercises.exercise(id)).target)
    }

    @Test
    fun exercisesAreListedByName() = runBlocking {
        val all = exercises.all()
        assertEquals(bundledSeed.exercises.size, all.size)
        // SQLite's NOCASE only folds ASCII letters, like lowercase() does for these names.
        val names = all.map { it.name.lowercase() }
        assertEquals(names.sorted(), names)
    }

    @Test
    fun deletingAnExerciseTakesItOutOfPlansAndWorkouts() = runBlocking {
        val id = workout(TODAY - 2, listOf(SetDraft(reps = 10, weightKg = 22.5)))
        exercises.delete(benchId)
        assertEquals(
            listOf("Chest Fly", "Leg Raises", "Overhead Extensions", "Tricep Push Down"),
            database.plans().dayExercises(plan.days[0].day.id).map { it.exercise.name },
        )
        assertEquals(0, database.number("SELECT COUNT(*) FROM sets WHERE sessionId = $id AND exerciseId = $benchId"))
        assertEquals(bundledSeed.exercises.size - 1, exercises.all().size)
    }

    @Test
    fun deletingAnExerciseDeletesItsNote() = runBlocking {
        database.notes.save(benchId, "Seat on 4")
        exercises.delete(benchId)
        assertEquals(0, database.number("SELECT COUNT(*) FROM exercise_notes"))
        assertTrue(database.notes.all().isEmpty())
    }

    @Test
    fun notesAreTrimmedAndGoWhenEmptied() = runBlocking {
        // Someone following the notes sees each change, once it's saved.
        val latest = MutableStateFlow<Map<Long, String>?>(null)
        val watching = launch(Dispatchers.Default) { database.notes.observeAll().collect { latest.value = it } }
        suspend fun follows(expected: Map<Long, String>) = withTimeout(5_000) { latest.first { it == expected } }
        follows(emptyMap())
        database.notes.save(benchId, "  Seat on 4\n")
        assertEquals(mapOf(benchId to "Seat on 4"), database.notes.all())
        follows(mapOf(benchId to "Seat on 4"))
        database.notes.save(benchId, "Seat on 5")
        assertEquals(mapOf(benchId to "Seat on 5"), database.notes.all())
        follows(mapOf(benchId to "Seat on 5"))
        database.notes.save(benchId, " \n ")
        assertTrue(database.notes.all().isEmpty())
        follows(emptyMap())
        watching.cancel()
    }

    @Test
    fun recentExercisesAreTheNewestDone() = runBlocking {
        workout(TODAY - 7, listOf(SetDraft(reps = 10, weightKg = 20.0)))
        val day = plan.days[1]
        val workouts = database.workouts()
        val date = TODAY - 3
        val id = workouts.start(day.day.id, date, date * 86_400_000)
        val dayExercises = workouts.exercises(id, day.day.id)
        workouts.setDone(dayExercises[1].sets.first().id, true)
        workouts.finish(id, FinishMode.KeepSkipped, addNewSets = false, now = date * 86_400_000 + 3_600_000)
        val done = dayExercises[1].exercise.id
        val recent = exercises.recentIds(5)
        // The day's first exercise had no set done, so it isn't recent.
        assertEquals(listOf(done, benchId), recent)
        assertTrue(dayExercises[0].exercise.id !in recent)
        assertEquals(listOf(done), exercises.recentIds(1))
    }

    @Test
    fun aWorkoutsNewBestsAreReadFromItsSets() = runBlocking {
        val first = workout(TODAY - 7, listOf(SetDraft(reps = 10, weightKg = 20.0)))
        val second = workout(TODAY - 3, listOf(SetDraft(reps = 10, weightKg = 22.5)))
        assertTrue(exercises.newBests(first).isEmpty())
        val bests = exercises.newBests(second)
        assertEquals(listOf(benchId), bests.map { it.exercise.id })
        assertEquals(listOf(NewBest.Record.Heaviest), bests.map { it.record })
        assertEquals(22.5, bests.first().set.weightKg)
        assertEquals(20.0, bests.first().previous.weightKg)
    }

    @Test
    fun newBestsBeatEveryWorkoutBefore() {
        val bench = Exercise(id = 1, name = "Bench Press", target = "Chest")
        val history = listOf(
            ExerciseSession(id = 4, date = 40, sets = listOf(SetDraft(reps = 5, weightKg = 90.0))),
            ExerciseSession(
                id = 3,
                date = 30,
                sets = listOf(
                    SetDraft(reps = 15, weightKg = 40.0, type = SetType.Warmup),
                    SetDraft(reps = 6, weightKg = 100.0),
                    SetDraft(reps = 9, weightKg = 80.0),
                ),
            ),
            ExerciseSession(id = 2, date = 20, sets = listOf(SetDraft(reps = 5, weightKg = 100.0), SetDraft(reps = 8, weightKg = 80.0))),
            ExerciseSession(id = 1, date = 10, sets = listOf(SetDraft(reps = 5, weightKg = 95.0), SetDraft(reps = 8, weightKg = 80.0))),
        )
        fun records(id: Long) = NewBest.find(bench, history, id).map { it.record }
        // The first time there's nothing to beat, and a heavier set with the same reps counts once.
        assertTrue(records(1).isEmpty())
        assertEquals(listOf(NewBest.Record.Heaviest), records(2))
        val third = NewBest.find(bench, history, 3)
        assertEquals(listOf(NewBest.Record.Heaviest, NewBest.Record.MostReps), third.map { it.record })
        assertEquals(SetDraft(reps = 6, weightKg = 100.0), third[0].set)
        assertEquals(SetDraft(reps = 5, weightKg = 100.0), third[0].previous)
        // The warm-up's 15 reps don't count.
        assertEquals(SetDraft(reps = 9, weightKg = 80.0), third[1].set)
        assertEquals(SetDraft(reps = 8, weightKg = 80.0), third[1].previous)
        assertTrue(records(4).isEmpty())
    }

    @Test
    fun newBestsWithoutWeightOrWithHelp() {
        // A weight left from before sit-ups stopped using weight doesn't count.
        val situps = Exercise(id = 2, name = "Sit-ups", target = "Core", usesWeight = false)
        val reps = listOf(
            ExerciseSession(id = 2, date = 20, sets = listOf(SetDraft(reps = 21, weightKg = 0.0))),
            ExerciseSession(id = 1, date = 10, sets = listOf(SetDraft(reps = 20, weightKg = 10.0))),
        )
        assertEquals(listOf(NewBest.Record.MostReps), NewBest.find(situps, reps, 2).map { it.record })
        val plank = Exercise(id = 3, name = "Plank", target = "Core", isIsometric = true, usesWeight = false)
        val holds = listOf(
            ExerciseSession(id = 2, date = 20, sets = listOf(SetDraft(reps = 75, weightKg = 0.0))),
            ExerciseSession(id = 1, date = 10, sets = listOf(SetDraft(reps = 60, weightKg = 0.0))),
        )
        assertEquals(listOf(NewBest.Record.LongestHold), NewBest.find(plank, holds, 2).map { it.record })
        val assisted = Exercise(id = 4, name = "Assisted Pull-ups", target = "Lats", libraryKey = "assisted-pull-ups")
        val help = listOf(
            ExerciseSession(id = 2, date = 20, sets = listOf(SetDraft(reps = 8, weightKg = 25.0))),
            ExerciseSession(id = 1, date = 10, sets = listOf(SetDraft(reps = 8, weightKg = 30.0))),
        )
        val bests = NewBest.find(assisted, help, 2)
        assertEquals(listOf(NewBest.Record.LeastHelp), bests.map { it.record })
        assertEquals(30.0, bests.first().previous.weightKg)
    }

    @Test
    fun historyIsNewestFirstAndLeavesOutSetsNotDone() = runBlocking {
        val older = workout(TODAY - 7, listOf(SetDraft(reps = 12, weightKg = 20.0), SetDraft(reps = 10, weightKg = 20.0)))
        val newer = workout(
            TODAY - 3,
            listOf(
                SetDraft(reps = 15, weightKg = 10.0, type = SetType.Warmup),
                SetDraft(reps = 10, weightKg = 22.5),
                SetDraft(reps = 8, weightKg = 22.5),
            ),
        )
        val history = exercises.history(benchId)
        assertEquals(listOf(newer, older), history.map { it.id })
        assertEquals("Push A", history.first().dayName)
        assertEquals(listOf(15, 10, 8), history.first().sets.map { it.reps })
        // The third set of the older workout wasn't done.
        assertEquals(2, history.last().sets.size)

        val newest = history.first()
        assertEquals(SetDraft(reps = 10, weightKg = 22.5), newest.heaviest)
        assertEquals(10, newest.mostReps)

        val last = exercises.lastSessions()
        assertEquals(newer, last[benchId]?.id)
        assertEquals(3, last[benchId]?.sets?.size)
        assertNull(last[plan.days[1].exercises[0].exercise.id])
    }

    @Test
    fun lastTimeIsTheNewestFinishedWorkoutOfAnyDay() = runBlocking {
        val workouts = database.workouts()
        val pushA = workout(TODAY - 7, listOf(SetDraft(reps = 8, weightKg = 80.0), SetDraft(reps = 8, weightKg = 80.0)))
        // Bench again in an empty workout, as on another day, after a warm-up.
        val dayless = workouts.startEmpty(TODAY - 3, (TODAY - 3) * 86_400_000)
        for (draft in listOf(SetDraft(12, 40.0, SetType.Warmup), SetDraft(8, 82.5), SetDraft(7, 82.5))) {
            workouts.setDone(workouts.addSet(dayless, benchId, draft), true)
        }
        // A set added but not done doesn't count.
        workouts.addSet(dayless, benchId, SetDraft(6, 82.5))
        workouts.finish(dayless, FinishMode.KeepSkipped, addNewSets = false, now = (TODAY - 3) * 86_400_000 + 3_600_000)

        // Today's workout, going, with its first set done: it's the one the line is for.
        val today = workouts.start(plan.days[0].day.id, TODAY, TODAY * 86_400_000)
        workouts.setDone(workouts.exercises(today, plan.days[0].day.id).first().sets.first().id, true)

        val neverDone = plan.days[0].exercises[1].exercise.id
        val last = exercises.lastTimes(listOf(benchId, neverDone), today)
        val bench = assertNotNull(last[benchId])
        assertEquals(dayless, bench.id)
        assertEquals(TODAY - 3, bench.date)
        assertNull(bench.dayName)
        // Without the warm-up, or the set that wasn't done.
        assertEquals(listOf(SetDraft(8, 82.5), SetDraft(7, 82.5)), bench.sets)
        assertNull(last[neverDone])
        assertEquals(setOf(benchId), last.keys)

        // From the empty workout, the one before it is Push A's.
        val before = assertNotNull(exercises.lastTimes(listOf(benchId), dayless)[benchId])
        assertEquals(pushA, before.id)
        assertEquals("Push A", before.dayName)
        assertEquals(listOf(8, 8), before.sets.map { it.reps })
        assertTrue(exercises.lastTimes(emptyList(), today).isEmpty())
    }

    @Test
    fun lastTimeLeavesOutWorkoutsWithOnlyWarmupsOrGoing() = runBlocking {
        val workouts = database.workouts()
        val done = workout(TODAY - 7, listOf(SetDraft(reps = 10, weightKg = 60.0)))
        workout(TODAY - 5, listOf(SetDraft(reps = 15, weightKg = 30.0, type = SetType.Warmup)))
        // A workout left going on another day, with a set done, isn't finished yet.
        val going = workouts.start(plan.days[0].day.id, TODAY - 2, (TODAY - 2) * 86_400_000)
        workouts.setDone(workouts.exercises(going, plan.days[0].day.id).first().sets.first().id, true)

        val last = assertNotNull(exercises.lastTimes(listOf(benchId), workoutId = -1)[benchId])
        assertEquals(done, last.id)
        assertEquals(listOf(SetDraft(reps = 10, weightKg = 60.0)), last.sets)
    }

    @Test
    fun warmupsCountOnlyWhenNothingElseWasDone() {
        val warmups = ExerciseSession(
            id = 1,
            date = 0,
            sets = listOf(
                SetDraft(reps = 15, weightKg = 10.0, type = SetType.Warmup),
                SetDraft(reps = 12, weightKg = 12.5, type = SetType.Warmup),
            ),
        )
        assertEquals(12.5, warmups.heaviest?.weightKg)
        assertEquals(15, warmups.mostReps)
    }

    @Test
    fun progressFollowsTheHeaviestSetOrTheReps() {
        val sessions = (0 until 14).map { index ->
            ExerciseSession(id = index.toLong(), date = 20_000L + index, sets = listOf(SetDraft(reps = 8 + index % 3, weightKg = 20 + index * 2.5)))
        }.reversed()
        val progress = ExerciseProgress(sessions, isIsometric = false)
        assertEquals(ExerciseProgress.Measure.Weight, progress.measure)
        // Every workout, when there's room for them all.
        assertEquals(14, progress.points.size)
        assertEquals(0, progress.points.first().id)
        assertEquals(52.5, progress.points.last().value)
        assertEquals(32.5, progress.change)

        val bodyweight = listOf(
            ExerciseSession(id = 2, date = 2, sets = listOf(SetDraft(reps = 12, weightKg = 0.0))),
            ExerciseSession(id = 1, date = 1, sets = listOf(SetDraft(reps = 9, weightKg = 0.0))),
        )
        val reps = ExerciseProgress(bodyweight, isIsometric = false)
        assertEquals(ExerciseProgress.Measure.Reps, reps.measure)
        assertEquals(listOf(9.0, 12.0), reps.points.map { it.value })
        assertEquals(ExerciseProgress.Measure.Seconds, ExerciseProgress(bodyweight, isIsometric = true).measure)

        // An exercise that doesn't use weight follows its reps, even with weight from before.
        val weightless = ExerciseProgress(sessions, isIsometric = false, usesWeight = false)
        assertEquals(ExerciseProgress.Measure.Reps, weightless.measure)
        assertEquals(9.0, weightless.points.last().value)
        assertEquals(SetDraft(reps = 9, weightKg = 52.5), sessions.first().best(usesWeight = false))

        val records = ExerciseRecords(sessions)
        assertEquals(52.5, records.best?.weightKg)
        assertEquals(SetDraft(reps = 10, weightKg = 47.5), records.mostReps)
        assertEquals(14, records.workoutCount)
    }

    @Test
    fun lessHelpIsProgressOnAnAssistedMachine() {
        // Assisted dips with 30, then 25, then 20 kg of help.
        val sessions = listOf(
            ExerciseSession(id = 3, date = 3, sets = listOf(SetDraft(reps = 8, weightKg = 20.0), SetDraft(reps = 10, weightKg = 25.0))),
            ExerciseSession(id = 2, date = 2, sets = listOf(SetDraft(reps = 8, weightKg = 25.0))),
            ExerciseSession(id = 1, date = 1, sets = listOf(SetDraft(reps = 8, weightKg = 30.0))),
        )
        assertEquals(SetDraft(reps = 8, weightKg = 20.0), sessions.first().best(usesWeight = true, assisted = true))
        val progress = ExerciseProgress(sessions, isIsometric = false, assisted = true)
        assertEquals(ExerciseProgress.Measure.Help, progress.measure)
        assertEquals(listOf(30.0, 25.0, 20.0), progress.points.map { it.value })
        assertEquals(-10.0, progress.change)
        val records = ExerciseRecords(sessions, assisted = true)
        assertEquals(SetDraft(reps = 8, weightKg = 20.0), records.best)
        assertEquals(3, records.bestDate)
        assertEquals(SetDraft(reps = 10, weightKg = 25.0), records.mostReps)
        // Kitae's assisted dips and pull-ups are assisted; its dips and people's own exercises aren't.
        assertTrue(Exercise(id = 1, name = "Assisted Dips", target = "Triceps", libraryKey = "assisted-dips").isAssisted)
        assertTrue(Exercise(id = 4, name = "Assisted Pull-ups", target = "Lats", libraryKey = "assisted-pull-ups").isAssisted)
        assertFalse(Exercise(id = 2, name = "Dips", target = "Triceps", libraryKey = "dips").isAssisted)
        assertFalse(Exercise(id = 3, name = "Assisted Dips", target = "Triceps").isAssisted)
        // Less help is still the line, with no estimated one-rep max.
        val asked = ExerciseProgress(sessions, isIsometric = false, assisted = true, metric = ExerciseProgress.Metric.EstimatedMax)
        assertEquals(listOf(ExerciseProgress.Metric.Best), asked.metrics)
        assertEquals(ExerciseProgress.Measure.Help, asked.measure)
        assertEquals(listOf(30.0, 25.0, 20.0), asked.points.map { it.value })
        assertEquals(listOf(SetDraft(reps = 8, weightKg = 20.0), SetDraft(reps = 10, weightKg = 25.0)), records.byReps)
    }

    @Test
    fun estimatedMaxesFollowEpleyUpToTwelveReps() {
        assertEquals(100.0, estimatedMax(SetDraft(reps = 1, weightKg = 100.0)))
        assertEquals(100.0 * (1 + 5 / 30.0), estimatedMax(SetDraft(reps = 5, weightKg = 100.0)))
        assertEquals(60.0 * 1.4, estimatedMax(SetDraft(reps = 12, weightKg = 60.0)))
        // Twenty reps count as twelve.
        assertEquals(60.0 * 1.4, estimatedMax(SetDraft(reps = 20, weightKg = 60.0)))
        assertNull(estimatedMax(SetDraft(reps = 10, weightKg = 60.0, type = SetType.Warmup)))
        assertNull(estimatedMax(SetDraft(reps = 0, weightKg = 60.0)))
        assertNull(estimatedMax(SetDraft(reps = 10, weightKg = 0.0)))
        assertEquals(
            SetDraft(reps = 10, weightKg = 90.0),
            estimatedMaxSet(listOf(SetDraft(reps = 5, weightKg = 100.0), SetDraft(reps = 10, weightKg = 90.0), SetDraft(reps = 15, weightKg = 95.0, type = SetType.Warmup))),
        )
    }

    @Test
    fun progressCanFollowTheEstimatedMax() {
        val sessions = listOf(
            ExerciseSession(id = 3, date = 30, sets = listOf(SetDraft(reps = 15, weightKg = 110.0, type = SetType.Warmup), SetDraft(reps = 10, weightKg = 90.0))),
            ExerciseSession(id = 2, date = 20, sets = listOf(SetDraft(reps = 20, weightKg = 40.0, type = SetType.Warmup))),
            ExerciseSession(id = 1, date = 10, sets = listOf(SetDraft(reps = 5, weightKg = 100.0), SetDraft(reps = 8, weightKg = 80.0))),
        )
        val best = ExerciseProgress(sessions, isIsometric = false)
        assertEquals(listOf(ExerciseProgress.Metric.Best, ExerciseProgress.Metric.EstimatedMax), best.metrics)
        assertEquals(listOf(100.0, 40.0, 90.0), best.points.map { it.value })
        val estimated = ExerciseProgress(sessions, isIsometric = false, metric = ExerciseProgress.Metric.EstimatedMax)
        assertEquals(ExerciseProgress.Metric.EstimatedMax, estimated.metric)
        assertEquals(ExerciseProgress.Measure.Weight, estimated.measure)
        // The warm-ups don't count, so the workout of only warm-ups has no point.
        assertEquals(listOf(1L, 3L), estimated.points.map { it.id })
        assertEquals(listOf(100.0 * (1 + 5 / 30.0), 90.0 * (1 + 10 / 30.0)), estimated.points.map { it.value })

        // Not for a hold or without weight, where the chart keeps its own measure.
        val held = ExerciseProgress(sessions, isIsometric = true, metric = ExerciseProgress.Metric.EstimatedMax)
        assertEquals(listOf(ExerciseProgress.Metric.Best), held.metrics)
        assertEquals(ExerciseProgress.Metric.Best, held.metric)
        assertEquals(ExerciseProgress.Measure.Weight, held.measure)
        val weightless = ExerciseProgress(sessions, isIsometric = false, usesWeight = false, metric = ExerciseProgress.Metric.EstimatedMax)
        assertEquals(ExerciseProgress.Measure.Reps, weightless.measure)
    }

    @Test
    fun rangesCountBackFromToday() {
        // A workout every four days for two years, the newest yesterday.
        val today = 20_000L
        val sessions = (0 until 183).map { index ->
            ExerciseSession(id = index.toLong(), date = today - 1 - index * 4L, sets = listOf(SetDraft(reps = 5, weightKg = 100.0 - index * 0.25)))
        }
        fun progress(range: ExerciseProgress.Range) = ExerciseProgress(sessions, isIsometric = false, range = range, today = today)
        val month = progress(ExerciseProgress.Range.OneMonth)
        assertEquals(8, month.points.size)
        assertTrue(month.points.all { it.date > today - 30 })
        assertEquals(sessions.first().id, month.points.last().id)
        assertEquals(23, progress(ExerciseProgress.Range.ThreeMonths).points.size)
        // Six months has 46 workouts, more than fit, so each point is the best of a week.
        val half = progress(ExerciseProgress.Range.SixMonths)
        assertEquals(26, half.points.size)
        assertEquals(sessions.first().id, half.points.last().id)
        assertEquals(100.0, half.points.last().value)
        // Two years are thinned to the best of each four weeks.
        val all = progress(ExerciseProgress.Range.All)
        assertEquals(27, all.points.size)
        assertTrue(all.points.first().date < sessions.last().date + 28)
        assertEquals(100.0, all.points.last().value)
        // Oldest first.
        assertEquals(all.points.sortedBy { it.date }, all.points)

        // The chart opens on three months, or further back when that has too few workouts.
        assertEquals(ExerciseProgress.Range.ThreeMonths, ExerciseProgress.openingRange(sessions, today))
        val old = listOf(
            ExerciseSession(id = 2, date = today - 200, sets = listOf(SetDraft(reps = 5, weightKg = 100.0))),
            ExerciseSession(id = 1, date = today - 300, sets = listOf(SetDraft(reps = 5, weightKg = 95.0))),
        )
        assertEquals(ExerciseProgress.Range.OneYear, ExerciseProgress.openingRange(old, today))
        assertEquals(ExerciseProgress.Range.All, ExerciseProgress.openingRange(old.take(1), today))
        assertTrue(ExerciseProgress(old, isIsometric = false, range = ExerciseProgress.Range.ThreeMonths, today = today).points.isEmpty())
    }

    @Test
    fun manyPointsAreThinnedToTheBestOfEachWeek() {
        // Forty workouts over five weeks, twice on some days.
        val points = (0 until 40).map { index -> ExerciseProgress.Point(id = index.toLong(), date = 1_000L + index * 35 / 40, value = (index % 7).toDouble()) }
        val weekly = ExerciseProgress.thinned(points)
        assertEquals(5, weekly.size)
        assertEquals(listOf(6.0, 6.0, 6.0, 6.0, 6.0), weekly.map { it.value })
        // Each point is a workout that was done, the latest of equals.
        assertTrue(weekly.all { it in points })
        assertEquals(listOf(6L, 13L, 20L, 27L, 34L), weekly.map { it.id })
        // On an assisted machine the least help is the best.
        assertEquals(listOf(0.0, 0.0, 0.0, 0.0, 0.0), ExerciseProgress.thinned(points, lowerIsBetter = true).map { it.value })
        // A few are left as they are.
        assertEquals(points.take(ExerciseProgress.MAX_POINTS), ExerciseProgress.thinned(points.take(ExerciseProgress.MAX_POINTS)))
    }

    @Test
    fun repRecordsAreTheHeaviestAtEachCountUpToTwelve() {
        val sessions = listOf(
            ExerciseSession(
                id = 2,
                date = 20,
                sets = listOf(
                    SetDraft(reps = 5, weightKg = 60.0, type = SetType.Warmup),
                    SetDraft(reps = 5, weightKg = 100.0),
                    SetDraft(reps = 8, weightKg = 85.0),
                    SetDraft(reps = 15, weightKg = 60.0),
                ),
            ),
            ExerciseSession(id = 1, date = 10, sets = listOf(SetDraft(reps = 5, weightKg = 95.0), SetDraft(reps = 8, weightKg = 87.5), SetDraft(reps = 1, weightKg = 120.0))),
        )
        assertEquals(
            listOf(SetDraft(reps = 1, weightKg = 120.0), SetDraft(reps = 5, weightKg = 100.0), SetDraft(reps = 8, weightKg = 87.5)),
            ExerciseRecords(sessions).byReps,
        )
        // Warm-ups alone make no records.
        val warmups = listOf(ExerciseSession(id = 1, date = 10, sets = listOf(SetDraft(reps = 10, weightKg = 40.0, type = SetType.Warmup))))
        assertTrue(ExerciseRecords(warmups).byReps.isEmpty())
    }

    @Test
    fun newBestsCountTheEstimatedMaxWhenTheWeightDoesnt() {
        val bench = Exercise(id = 1, name = "Bench Press", target = "Chest")
        val history = listOf(
            // Ten at 92.5 estimates 123.3, over six at 100's 120.
            ExerciseSession(id = 3, date = 30, sets = listOf(SetDraft(reps = 10, weightKg = 92.5))),
            // Six at 100 beats the heaviest and its estimate, which counts once.
            ExerciseSession(id = 2, date = 20, sets = listOf(SetDraft(reps = 20, weightKg = 100.0, type = SetType.Warmup), SetDraft(reps = 6, weightKg = 100.0))),
            ExerciseSession(id = 1, date = 10, sets = listOf(SetDraft(reps = 5, weightKg = 100.0))),
        )
        assertEquals(listOf(NewBest.Record.Heaviest, NewBest.Record.MostReps), NewBest.find(bench, history, 2).map { it.record })
        val third = NewBest.find(bench, history, 3)
        assertEquals(listOf(NewBest.Record.EstimatedMax, NewBest.Record.MostReps), third.map { it.record })
        assertEquals(SetDraft(reps = 10, weightKg = 92.5), third[0].set)
        // The warm-up's twenty reps at 100 don't count.
        assertEquals(SetDraft(reps = 6, weightKg = 100.0), third[0].previous)
        // The same estimate isn't a new one.
        val same = listOf(
            ExerciseSession(id = 2, date = 20, sets = listOf(SetDraft(reps = 10, weightKg = 87.5))),
            ExerciseSession(id = 1, date = 10, sets = listOf(SetDraft(reps = 5, weightKg = 100.0))),
        )
        assertTrue(NewBest.find(bench, same, 2).none { it.record == NewBest.Record.EstimatedMax })
        // Holds and assisted machines have none.
        val held = Exercise(id = 2, name = "Weighted Plank", target = "Core", isIsometric = true)
        assertTrue(NewBest.find(held, history, 3).none { it.record == NewBest.Record.EstimatedMax })
        val assisted = Exercise(id = 4, name = "Assisted Pull-ups", target = "Lats", libraryKey = "assisted-pull-ups")
        assertTrue(NewBest.find(assisted, history, 3).none { it.record == NewBest.Record.EstimatedMax })
    }

    @Test
    fun setsAreMarkedAsTheyBeatTheHeaviestOrTheEstimate() {
        val bench = Exercise(id = 1, name = "Bench Press", target = "Chest")
        val earlier = listOf(ExerciseSession(id = 1, date = 10, sets = listOf(SetDraft(reps = 5, weightKg = 100.0))))
        fun set(id: Long, reps: Int, kg: Double, done: Boolean = true, type: SetType = SetType.Standard) =
            WorkoutSet(reps = reps, weightKg = kg, type = type.stored, order = id.toInt(), workoutId = 2, exerciseId = 1, rir = 0, isDone = done, id = id)
        fun marked(vararg sets: WorkoutSet) = NewBest.bestSetIds(WorkoutExercise(bench, sets.toList()), earlier, workoutId = 2)

        // Nothing ticked, or nothing better.
        assertTrue(marked(set(10, 5, 105.0, done = false)).isEmpty())
        assertTrue(marked(set(10, 5, 100.0), set(11, 5, 97.5)).isEmpty())
        // A heavier set, once ticked, and only it.
        assertEquals(listOf(10L), marked(set(10, 5, 105.0), set(11, 5, 102.5)))
        // A set that beats only the estimate, beside one that beats the heaviest.
        assertEquals(listOf(10L, 12L), marked(set(10, 5, 102.5), set(11, 5, 80.0), set(12, 10, 90.0)))
        // Warm-ups never.
        assertTrue(marked(set(10, 5, 110.0, type = SetType.Warmup)).isEmpty())
        // More reps alone are a new best at Finish, but not marked.
        assertTrue(marked(set(10, 6, 95.0)).isEmpty())
        // The first time, there's nothing to beat.
        assertTrue(NewBest.bestSetIds(WorkoutExercise(bench, listOf(set(10, 5, 105.0))), emptyList(), workoutId = 2).isEmpty())
        // The workout's own sets, as history reads them, are taken as they are now.
        val read = listOf(ExerciseSession(id = 2, date = 20, sets = listOf(SetDraft(reps = 5, weightKg = 90.0)))) + earlier
        assertEquals(listOf(10L), NewBest.bestSetIds(WorkoutExercise(bench, listOf(set(10, 5, 105.0))), read, workoutId = 2))
    }

    @Test
    fun aWorkoutsMarkedSetsAgreeWithItsNewBests() = runBlocking {
        workout(TODAY - 7, listOf(SetDraft(reps = 10, weightKg = 20.0)))
        val day = plan.days[0]
        val workouts = database.workouts()
        val id = workouts.start(day.day.id, TODAY, TODAY * 86_400_000)
        val planned = workouts.exercises(id, day.day.id).first().sets
        workouts.update(planned[0].id, SetDraft(reps = 10, weightKg = 22.5))
        workouts.setDone(planned[0].id, true)
        workouts.update(planned[1].id, SetDraft(reps = 8, weightKg = 20.0))
        workouts.setDone(planned[1].id, true)
        val marked = exercises.bestSetIds(id, workouts.exercises(id, day.day.id))
        assertEquals(listOf(planned[0].id), marked)
        workouts.finish(id, FinishMode.KeepSkipped, addNewSets = false, now = TODAY * 86_400_000 + 3_600_000)
        val bests = exercises.newBests(id).filter { it.exercise.id == benchId }
        assertEquals(listOf(NewBest.Record.Heaviest), bests.map { it.record })
        assertEquals(SetDraft(reps = 10, weightKg = 22.5), bests.single().set)
    }
}
