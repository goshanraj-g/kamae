// SPDX-License-Identifier: GPL-3.0-or-later

package ca.gureet.kitae.database

import ca.gureet.kitae.model.IdleEnding
import ca.gureet.kitae.model.WorkoutProgress
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/**
 * Starting, changing and finishing workouts in the database, as the iPhone's `SessionTests`
 * check them against what Kitae for Android stores.
 */
class WorkoutsTest : DatabaseFileTest() {
    private lateinit var database: KitaeDatabase
    private lateinit var plan: PlanWithDays
    private val workouts get() = database.workouts()
    private val pushA get() = plan.days[0]
    private val pullA get() = plan.days[1]

    @BeforeTest
    fun openDatabase() = runBlocking {
        database = openFollowingStarterPlan()
        plan = assertNotNull(database.plans().plan(assertNotNull(database.plans().currentId())))
    }

    @AfterTest
    fun closeDatabase() {
        database.close()
    }

    private suspend fun start(day: DayWithExercises, on: Long = TODAY): Long = workouts.start(day.day.id, on, NOW)

    private suspend fun sets(workoutId: Long): List<SetRow> =
        database.rows("SELECT id, `order`, routineSetId, isCompleted, rir, exerciseId, weight FROM sets WHERE sessionId = $workoutId ORDER BY `order`, id") {
            SetRow(
                id = it.getLong(0),
                order = it.getInt(1),
                plannedSetId = if (it.isNull(2)) null else it.getLong(2),
                isDone = it.getBoolean(3),
                rir = it.getInt(4),
                exerciseId = it.getLong(5),
                weight = it.getDouble(6),
            )
        }

    private suspend fun exercises(workoutId: Long, day: DayWithExercises): List<WorkoutExercise> =
        workouts.exercises(workoutId, day.day.id)

    private suspend fun plannedSets(day: DayWithExercises): List<DayExerciseWithSets> =
        database.plans().dayExercises(day.day.id)

    @Test
    fun startCopiesTheDaysSets() = runBlocking {
        val id = start(pushA)
        val workout = assertNotNull(workouts.workout(id)).workout
        assertEquals(TODAY, workout.date)
        assertEquals(plan.plan.id, workout.planId)
        assertEquals(pushA.day.id, workout.dayId)
        assertFalse(workout.isFinished)
        assertEquals(NOW, workout.startedAt)
        assertNull(workout.finishedAt)

        val rows = sets(id)
        val planned = pushA.exercises.flatMap { it.sets }
        assertEquals(planned.size, rows.size)
        assertEquals(planned.indices.toList(), rows.map { it.order })
        assertEquals(planned.map { it.id }, rows.map { it.plannedSetId })
        assertTrue(rows.all { !it.isDone && it.rir == 2 })
    }

    @Test
    fun exercisesWithoutWeightGetNone() = runBlocking {
        // A day planned before leg raises stopped using weight, with Kitae for Android's 20 kg.
        database.change(
            "UPDATE routine_sets SET weight = 20 WHERE routineExerciseId IN (SELECT id FROM routine_exercises WHERE exerciseId = 20)",
        )
        val id = start(pushA)
        val legRaises = assertNotNull(exercises(id, pushA).firstOrNull { it.exercise.libraryKey == "lying-leg-raises" })
        assertFalse(legRaises.exercise.usesWeight)
        assertTrue(legRaises.sets.isNotEmpty() && legRaises.sets.all { it.weightKg == 0.0 })

        // Nor do sets added during the workout.
        workouts.addSet(id, 20, SetDraft(reps = 12, weightKg = 20.0))
        assertTrue(sets(id).filter { it.exerciseId == 20L }.all { it.weight == 0.0 })
        // Exercises that use weight keep theirs.
        val bench = assertNotNull(exercises(id, pushA).firstOrNull { it.exercise.usesWeight })
        assertTrue(bench.sets.all { it.weightKg == 20.0 })
    }

    @Test
    fun startingTheSameDayAgainCarriesOn() = runBlocking {
        val first = start(pushA)
        assertEquals(first, start(pushA))
        assertNotEquals(first, start(pushA, on = TODAY + 1))
    }

    @Test
    fun anEmptyWorkoutHasNoDayAndCarriesOn() = runBlocking {
        val id = workouts.startEmpty(TODAY, NOW)
        val started = assertNotNull(workouts.workout(id))
        assertNull(started.workout.planId)
        assertNull(started.workout.dayId)
        assertNull(started.dayName)
        assertFalse(started.workout.isFinished)
        assertEquals(NOW, started.workout.startedAt)
        assertEquals(emptyList(), workouts.exercises(id, null))
        assertEquals(id, workouts.active(TODAY)?.workout?.id)
        assertEquals(id, workouts.startEmpty(TODAY, NOW + 1))
        // A day's workout, or one on another day, is another workout.
        assertNotEquals(id, start(pushA))
        assertNotEquals(id, workouts.startEmpty(TODAY + 1, NOW))
    }

    @Test
    fun anEmptyWorkoutListsItsExercisesAsTheyWereAdded() = runBlocking {
        val id = workouts.startEmpty(TODAY, NOW)
        val bench = pushA.exercises[0].exercise.id
        val fly = pushA.exercises[1].exercise.id
        workouts.addSetLikeLast(id, fly, null, defaultWeightKg = 20.0)
        workouts.addSetLikeLast(id, bench, null, defaultWeightKg = 20.0)
        workouts.addSetLikeLast(id, fly, null, defaultWeightKg = 20.0)
        val exercises = workouts.exercises(id, null)
        assertEquals(listOf(fly, bench), exercises.map { it.exercise.id })
        assertEquals(listOf(2, 1), exercises.map { it.sets.size })
        // Never done before, so 12 reps of the default weight.
        assertEquals(12, exercises[0].sets[0].reps)
        assertEquals(20.0, exercises[0].sets[0].weightKg)
        assertTrue(exercises.flatMap { it.sets }.all { it.isAdded && !it.isDone })
    }

    @Test
    fun anExerciseCanBeTakenOutOfAnEmptyWorkout() = runBlocking {
        val id = workouts.startEmpty(TODAY, NOW)
        val bench = pushA.exercises[0].exercise.id
        val fly = pushA.exercises[1].exercise.id
        workouts.addSetLikeLast(id, bench, null, defaultWeightKg = 20.0)
        workouts.addSetLikeLast(id, fly, null, defaultWeightKg = 20.0)
        workouts.addSetLikeLast(id, bench, null, defaultWeightKg = 20.0)
        assertTrue(workouts.exercises(id, null).none { it.isInDay })
        workouts.removeExercise(id, bench)
        assertEquals(listOf(fly), workouts.exercises(id, null).map { it.exercise.id })
        assertEquals(1, sets(id).size)
    }

    @Test
    fun anAddedExerciseCopiesAllOfLastTimesSets() = runBlocking {
        // Face Pulls in Pull A: a warm-up and a working set done, the third set not.
        val pull = start(pullA)
        val facePulls = exercises(pull, pullA).first { it.exercise.name == "Face Pulls" }
        val (warmup, working) = facePulls.sets
        workouts.update(warmup.id, SetDraft(reps = 15, weightKg = 7.5, type = SetType.Warmup))
        workouts.update(working.id, SetDraft(reps = 12, weightKg = 15.0, restSeconds = 60))
        workouts.setDone(warmup.id, true)
        workouts.setDone(working.id, true)
        workouts.finish(pull, FinishMode.Discard, addNewSets = false, now = NOW)

        // Added to Push A, it starts with both, not done, rather than one set.
        val push = start(pushA)
        assertEquals(2, workouts.addExercise(push, facePulls.exercise.id, pushA.day.id, defaultWeightKg = 20.0).size)
        val added = exercises(push, pushA).last()
        assertEquals(facePulls.exercise.id, added.exercise.id)
        assertEquals(listOf(SetType.Warmup, SetType.Standard), added.sets.map { it.setType })
        assertEquals(listOf(15 to 7.5, 12 to 15.0), added.sets.map { it.reps to it.weightKg })
        assertEquals(listOf(null, 60), added.sets.map { it.restSeconds })
        assertTrue(added.sets.all { it.isAdded && !it.isDone })

        // One never done gets three sets of 12 reps of the default weight.
        val squats = plan.days[2].exercises[0].exercise.id
        workouts.addExercise(push, squats, pushA.day.id, defaultWeightKg = 20.0)
        assertEquals(List(3) { 12 to 20.0 }, exercises(push, pushA).last().sets.map { it.reps to it.weightKg })
    }

    @Test
    fun aDaysExercisesAreMarkedAsItsOwn() = runBlocking {
        val id = start(pushA)
        val dayExercises = pushA.exercises.map { it.exercise.id }
        val other = pullA.exercises.map { it.exercise.id }.first { it !in dayExercises }
        workouts.addSetLikeLast(id, other, pushA.day.id, defaultWeightKg = 20.0)
        val exercises = workouts.exercises(id, pushA.day.id)
        assertEquals(dayExercises + other, exercises.map { it.exercise.id })
        assertEquals(dayExercises.map { true } + false, exercises.map { it.isInDay })
        workouts.removeExercise(id, other)
        assertEquals(dayExercises, workouts.exercises(id, pushA.day.id).map { it.exercise.id })
    }

    @Test
    fun finishingAnEmptyWorkoutLeavesThePlanAlone() = runBlocking {
        val day = start(pushA)
        workouts.setDone(sets(day).first().id, true)
        workouts.finish(day, FinishMode.KeepSkipped, addNewSets = false, now = NOW)
        val before = database.plans().plan(plan.plan.id)

        val id = workouts.startEmpty(TODAY, NOW + 1)
        val squat = pullA.exercises[0].exercise.id
        workouts.setDone(workouts.addSetLikeLast(id, squat, null, defaultWeightKg = 20.0), true)
        workouts.addSetLikeLast(id, squat, null, defaultWeightKg = 20.0)
        // Without a day, Finish has nothing to add the new sets to.
        assertEquals(0, WorkoutProgress(workouts.exercises(id, null), hasDay = false).addedDoneCount)
        workouts.finish(id, FinishMode.Discard, addNewSets = true, now = NOW + 2)

        assertEquals(before, database.plans().plan(plan.plan.id))
        assertTrue(assertNotNull(workouts.workout(id)).workout.isFinished)
        assertEquals(1, sets(id).size)
        // Today still goes on from the last day done.
        assertEquals(pushA.day.id, workouts.lastDoneDayId())
    }

    @Test
    fun aWorkoutFromYesterdayIsStillGoing() = runBlocking {
        val id = start(pushA, on = TODAY - 1)
        val active = workouts.active(TODAY)
        assertEquals(id, active?.workout?.id)
        assertEquals("Push A", active?.dayName)
        assertNull(workouts.active(TODAY + 1))
    }

    @Test
    fun workoutListsTheDaysExercisesInOrder() = runBlocking {
        val id = start(pushA)
        val list = exercises(id, pushA)
        assertEquals(pushA.exercises.map { it.exercise.name }, list.map { it.exercise.name })
        assertTrue(list.all { exercise -> exercise.sets.size == 3 && exercise.sets.all { !it.isDone && !it.isAdded } })
    }

    @Test
    fun addedWarmupsGoFirst() = runBlocking {
        val id = start(pushA)
        val exerciseId = pushA.exercises[0].exercise.id
        val warmup = workouts.addSet(id, exerciseId, SetDraft(reps = 15, weightKg = 10.0, type = SetType.Warmup))
        val first = exercises(id, pushA).first()
        assertEquals(warmup, first.sets.first().id)
        assertEquals(
            listOf(SetType.Warmup, SetType.Standard, SetType.Standard, SetType.Standard),
            first.sets.map { it.setType },
        )
        assertTrue(first.sets.first().isAdded)
    }

    @Test
    fun changingASetToAWarmupMovesIt() = runBlocking {
        val id = start(pushA)
        val last = exercises(id, pushA).first().sets.last()
        workouts.update(last.id, SetDraft(last.reps, last.weightKg, SetType.Warmup, last.restSeconds))
        val sets = exercises(id, pushA).first().sets
        assertEquals(last.id, sets.first().id)
        assertEquals(listOf(SetType.Warmup, SetType.Standard, SetType.Standard), sets.map { it.setType })
    }

    @Test
    fun finishingTakesWhatWasDoneIntoThePlan() = runBlocking {
        val id = start(pushA)
        val set = exercises(id, pushA).first().sets.first()
        workouts.update(set.id, SetDraft(reps = 8, weightKg = 22.5, type = set.setType, restSeconds = 120))
        workouts.setDone(set.id, true)
        workouts.finish(id, FinishMode.KeepSkipped, addNewSets = false, now = NOW + 60_000)

        val planned = plannedSets(pushA).first().sets.first()
        assertEquals(8, planned.reps)
        assertEquals(22.5, planned.weightKg)
        assertEquals(120, planned.restSeconds)

        val workout = assertNotNull(workouts.workout(id)).workout
        assertTrue(workout.isFinished)
        assertEquals(NOW + 60_000, workout.finishedAt)
        // Keep as skipped: the sets that weren't done stay, not done.
        val rows = sets(id)
        assertEquals(15, rows.size)
        assertEquals(1, rows.count { it.isDone })
    }

    @Test
    fun removeFromPlanDropsWhatWasntDone() = runBlocking {
        val id = start(pushA)
        val list = exercises(id, pushA)
        // Everything of the first exercise done, nothing of the others.
        for (set in list[0].sets) workouts.setDone(set.id, true)
        workouts.finish(id, FinishMode.RemoveFromPlan, addNewSets = false, now = NOW)
        assertEquals(listOf("Incline Bench"), plannedSets(pushA).map { it.exercise.name })
        assertEquals(3, sets(id).size)
    }

    @Test
    fun discardModeRemovesAWorkoutWithNothingDone() = runBlocking {
        val id = start(pushA)
        workouts.finish(id, FinishMode.Discard, addNewSets = false, now = NOW)
        assertNull(workouts.workout(id))
        assertEquals(15, plannedSets(pushA).sumOf { it.sets.size })
    }

    @Test
    fun addedSetsCanJoinTheDay() = runBlocking {
        val id = start(pushA)
        val firstExercise = pushA.exercises[0].exercise.id
        // Face Pulls, from Pull A, isn't in Push A yet.
        val facePulls = assertNotNull(pullA.exercises.firstOrNull { it.exercise.name == "Face Pulls" }).exercise.id
        val extra = workouts.addSet(id, firstExercise, SetDraft(reps = 6, weightKg = 25.0, type = SetType.Failure))
        val other = workouts.addSet(id, facePulls, SetDraft(reps = 15, weightKg = 12.5, restSeconds = 60))
        workouts.setDone(extra, true)
        workouts.setDone(other, true)
        workouts.finish(id, FinishMode.KeepSkipped, addNewSets = true, now = NOW)

        val day = plannedSets(pushA)
        assertEquals(4, day[0].sets.size)
        assertEquals(SetType.Failure, day[0].sets.last().setType)
        assertEquals(6, day[0].sets.last().reps)
        assertEquals("Face Pulls", day.last().exercise.name)
        assertEquals(listOf<Int?>(60), day.last().sets.map { it.restSeconds })
        // The added sets now point at the plan's new sets.
        assertEquals(0, sets(id).count { it.isDone && it.plannedSetId == null })
    }

    @Test
    fun onlyThisWorkoutLeavesTheDayAlone() = runBlocking {
        val id = start(pushA)
        val extra = workouts.addSet(id, pushA.exercises[0].exercise.id, SetDraft(reps = 6, weightKg = 25.0))
        workouts.setDone(extra, true)
        workouts.finish(id, FinishMode.KeepSkipped, addNewSets = false, now = NOW)
        assertEquals(3, plannedSets(pushA)[0].sets.size)
    }

    /** Face Pulls done in Pull A, so they have a last time of their own: 12 × 15, 10 × 17.5, 8 × 17.5. */
    private suspend fun facePullsDoneBefore(): Long {
        val pull = start(pullA)
        val facePulls = exercises(pull, pullA).first { it.exercise.name == "Face Pulls" }
        for ((set, values) in facePulls.sets.zip(listOf(12 to 15.0, 10 to 17.5, 8 to 17.5))) {
            workouts.update(set.id, SetDraft(reps = values.first, weightKg = values.second))
            workouts.setDone(set.id, true)
        }
        workouts.finish(pull, FinishMode.Discard, addNewSets = false, now = NOW)
        return facePulls.exercise.id
    }

    @Test
    fun aSwapTakesTheSetsLeftWithItsOwnValues() = runBlocking {
        val facePulls = facePullsDoneBefore()
        val id = start(pushA)
        val bench = exercises(id, pushA).first()
        // Incline Bench: the first set done, the third a set to failure.
        workouts.setDone(bench.sets[0].id, true)
        val third = bench.sets[2]
        workouts.update(third.id, SetDraft(third.reps, third.weightKg, SetType.Failure))

        workouts.replaceExercise(id, bench.exercise.id, facePulls, pushA.day.id, defaultWeightKg = 20.0)
        val list = exercises(id, pushA)
        // The bench keeps its done set, and Face Pulls come right after it with the two left.
        assertEquals(listOf(bench.exercise.id, facePulls), list.take(2).map { it.exercise.id })
        assertEquals(listOf(bench.sets[0].id), list[0].sets.map { it.id })
        val swapped = list[1]
        assertFalse(swapped.isInDay)
        assertEquals(bench.exercise.id, swapped.replaces)
        assertEquals(listOf(SetType.Standard, SetType.Failure), swapped.sets.map { it.setType })
        // Their own last values, not the bench's, in the bench's places and from its planned sets.
        assertEquals(listOf(12 to 15.0, 8 to 17.5), swapped.sets.map { it.reps to it.weightKg })
        assertEquals(bench.sets.drop(1).map { it.order }, swapped.sets.map { it.order })
        assertEquals(bench.sets.drop(1).map { it.plannedSetId }, swapped.sets.map { it.plannedSetId })
        assertTrue(swapped.sets.none { it.isDone })
        assertEquals(15, WorkoutProgress(list).setCount)

        // Their sets done count as added, so Finish asks whether the swap joins the day.
        workouts.setDone(swapped.sets[0].id, true)
        val progress = WorkoutProgress(exercises(id, pushA))
        assertEquals(1, progress.addedDoneCount)
        assertTrue(progress.hasDoneSwaps)
    }

    @Test
    fun aSwapWithNothingLeftOfTheOldOneTakesItsPlace() = runBlocking {
        val facePulls = facePullsDoneBefore()
        val id = start(pushA)
        val bench = exercises(id, pushA).first()
        workouts.replaceExercise(id, bench.exercise.id, facePulls, pushA.day.id, defaultWeightKg = 20.0)
        val list = exercises(id, pushA)
        assertEquals(listOf(facePulls) + pushA.exercises.drop(1).map { it.exercise.id }, list.map { it.exercise.id })
        assertEquals(3, list[0].sets.size)

        // Swapped again, the next one takes the same planned sets; back to the bench, it's the bench's own again.
        val other = pullA.exercises.map { it.exercise.id }.first { it != facePulls && it !in list.map { e -> e.exercise.id } }
        workouts.replaceExercise(id, facePulls, other, pushA.day.id, defaultWeightKg = 20.0)
        val again = exercises(id, pushA)
        assertEquals(other, again[0].exercise.id)
        assertEquals(bench.exercise.id, again[0].replaces)
        assertEquals(bench.sets.map { it.plannedSetId }, again[0].sets.map { it.plannedSetId })
        workouts.replaceExercise(id, other, bench.exercise.id, pushA.day.id, defaultWeightKg = 20.0)
        val back = exercises(id, pushA)
        assertEquals(pushA.exercises.map { it.exercise.id }, back.map { it.exercise.id })
        assertTrue(back[0].isInDay)
        assertNull(back[0].replaces)
    }

    @Test
    fun aSwapForThisWorkoutOnlyLeavesThePlanAlone() = runBlocking {
        val facePulls = facePullsDoneBefore()
        val before = plannedSets(pushA)
        val id = start(pushA)
        val bench = exercises(id, pushA).first()
        workouts.replaceExercise(id, bench.exercise.id, facePulls, pushA.day.id, defaultWeightKg = 20.0)
        val swapped = exercises(id, pushA).first().sets
        workouts.update(swapped[0].id, SetDraft(reps = 15, weightKg = 20.0))
        workouts.setDone(swapped[0].id, true)
        workouts.setDone(swapped[1].id, true)
        workouts.finish(id, FinishMode.KeepSkipped, addNewSets = false, now = NOW)

        // Nothing done with Face Pulls went into the bench's planned sets.
        assertEquals(before, plannedSets(pushA))
        val rows = sets(id).filter { it.exerciseId == facePulls }
        assertEquals(3, rows.size)
        assertTrue(rows.all { it.plannedSetId == null })
    }

    @Test
    fun removingUndoneSetsFromThePlanKeepsTheSwappedOutExercise() = runBlocking {
        val facePulls = facePullsDoneBefore()
        val id = start(pushA)
        val bench = exercises(id, pushA).first()
        workouts.replaceExercise(id, bench.exercise.id, facePulls, pushA.day.id, defaultWeightKg = 20.0)
        workouts.setDone(exercises(id, pushA).first().sets[0].id, true)
        workouts.finish(id, FinishMode.RemoveFromPlan, addNewSets = false, now = NOW)

        // The other exercises had nothing done and leave the plan. The bench's sets were swapped
        // out, not left undone, so it stays as it was.
        val day = plannedSets(pushA)
        assertEquals(listOf(bench.exercise.id), day.map { it.exercise.id })
        assertEquals(pushA.exercises[0].sets, day[0].sets)
        assertEquals(1, sets(id).size)
    }

    @Test
    fun aSwapAddedToTheDayTakesTheOldOnesPlace() = runBlocking {
        val facePulls = facePullsDoneBefore()
        val id = start(pushA)
        val bench = exercises(id, pushA).first()
        workouts.replaceExercise(id, bench.exercise.id, facePulls, pushA.day.id, defaultWeightKg = 20.0)
        val swapped = exercises(id, pushA).first().sets
        workouts.update(swapped[0].id, SetDraft(reps = 15, weightKg = 20.0))
        workouts.setDone(swapped[0].id, true)
        workouts.setDone(swapped[1].id, true)
        workouts.finish(id, FinishMode.KeepSkipped, addNewSets = true, now = NOW)

        // Face Pulls are first in Push A, where the bench was, with what was done of them.
        val day = plannedSets(pushA)
        assertEquals(listOf(facePulls) + pushA.exercises.drop(1).map { it.exercise.id }, day.map { it.exercise.id })
        assertEquals(pushA.exercises[0].dayExercise.id, day[0].dayExercise.id)
        assertEquals(listOf(15 to 20.0, 10 to 17.5), day[0].sets.map { it.reps to it.weightKg })
        assertEquals(pushA.exercises.drop(1).map { it.sets }, day.drop(1).map { it.sets })
        // The done sets point at the new planned sets; the one left undone is kept as skipped.
        val rows = sets(id).filter { it.exerciseId == facePulls }
        assertEquals(day[0].sets.map { it.id }, rows.filter { it.isDone }.map { it.plannedSetId })
        assertEquals(listOf<Long?>(null), rows.filter { !it.isDone }.map { it.plannedSetId })
    }

    @Test
    fun aSwapAddedToTheDayComesAfterWhatWasDoneOfTheOldOne() = runBlocking {
        val facePulls = facePullsDoneBefore()
        val id = start(pushA)
        val bench = exercises(id, pushA).first()
        workouts.setDone(bench.sets[0].id, true)
        workouts.replaceExercise(id, bench.exercise.id, facePulls, pushA.day.id, defaultWeightKg = 20.0)
        workouts.setDone(exercises(id, pushA)[1].sets[0].id, true)
        workouts.finish(id, FinishMode.Discard, addNewSets = true, now = NOW)

        // The bench keeps the set that was done and Face Pulls come right after it with theirs.
        val day = plannedSets(pushA)
        assertEquals(
            listOf(bench.exercise.id, facePulls) + pushA.exercises.drop(1).map { it.exercise.id },
            day.map { it.exercise.id },
        )
        assertEquals(1, day[0].sets.size)
        assertEquals(listOf(12 to 15.0), day[1].sets.map { it.reps to it.weightKg })
    }

    @Test
    fun aSwapWithNothingDoneStaysOutOfTheDay() = runBlocking {
        val facePulls = facePullsDoneBefore()
        val before = plannedSets(pushA)
        val id = start(pushA)
        val bench = exercises(id, pushA).first()
        workouts.replaceExercise(id, bench.exercise.id, facePulls, pushA.day.id, defaultWeightKg = 20.0)
        // Something added elsewhere was done, so Finish asked, and the answer was Add to Push A.
        val extra = workouts.addSet(id, pushA.exercises[1].exercise.id, SetDraft(reps = 6, weightKg = 25.0))
        workouts.setDone(extra, true)
        workouts.finish(id, FinishMode.KeepSkipped, addNewSets = true, now = NOW)

        val day = plannedSets(pushA)
        assertEquals(before[0], day[0])
        assertEquals(4, day[1].sets.size)
        assertTrue(day.none { it.exercise.id == facePulls })
    }

    @Test
    fun discardRemovesTheWorkoutButNotThePlan() = runBlocking {
        val id = start(pushA)
        workouts.setDone(sets(id).first().id, true)
        workouts.discard(id)
        assertTrue(sets(id).isEmpty())
        assertNull(workouts.workout(id))
        assertEquals(15, plannedSets(pushA).sumOf { it.sets.size })
    }

    @Test
    fun theLastDayDoneIsTheLastOneWithASetDone() = runBlocking {
        val id = start(pullA)
        // A workout with nothing done doesn't count.
        assertNull(workouts.lastDoneDayId())
        assertFalse(workouts.hasDoneSets())
        workouts.setDone(sets(id).first().id, true)
        assertEquals(pullA.day.id, workouts.lastDoneDayId())
        assertTrue(workouts.hasDoneSets())
    }

    @Test
    fun newSetsCopyThePlanWhenTheWorkoutHasNone() = runBlocking {
        val exercise = pushA.exercises[1].exercise.id
        val like = workouts.lastKnownSet(exercise, pushA.day.id)
        assertEquals(12, like?.reps)
        assertEquals(20.0, like?.weightKg)
        assertNull(workouts.lastKnownSet(75, pushA.day.id))
    }

    private data class SetRow(
        val id: Long,
        val order: Int,
        val plannedSetId: Long?,
        val isDone: Boolean,
        val rir: Int,
        val exerciseId: Long,
        val weight: Double,
    )

    private companion object {
        const val NOW = 1_791_640_000_000L
    }

    @Test
    fun addingASetCopiesTheLastOne() = runBlocking {
        val id = workouts.start(pushA.day.id, TODAY, TODAY * 86_400_000)
        val exercise = workouts.exercises(id, pushA.day.id).first()
        val last = exercise.sets.last()
        workouts.update(last.id, SetDraft(reps = 7, weightKg = last.weightKg))
        workouts.addSetLikeLast(id, exercise.exercise.id, pushA.day.id, defaultWeightKg = 20.0)
        val sets = workouts.exercises(id, pushA.day.id).first().sets
        assertEquals(4, sets.size)
        assertEquals(7, sets.last().reps)
        assertTrue(sets.last().isAdded)
        assertEquals(0, WorkoutProgress(workouts.exercises(id, pushA.day.id)).addedDoneCount)
        workouts.setDone(sets.last().id, true)
        assertEquals(1, WorkoutProgress(workouts.exercises(id, pushA.day.id)).addedDoneCount)
        // Without a day, Finish has nothing to add to.
        assertEquals(0, WorkoutProgress(workouts.exercises(id, pushA.day.id), hasDay = false).addedDoneCount)

        // An exercise new to the workout copies the last time it was done; a warm-up is followed by a standard set.
        val other = workouts.start(pullA.day.id, TODAY, TODAY * 86_400_000)
        val bench = exercise.exercise.id
        workouts.update(workouts.addSetLikeLast(other, bench, pullA.day.id, defaultWeightKg = 20.0), SetDraft(10, 40.0, SetType.Warmup))
        val added = workouts.exercises(other, pullA.day.id).last { it.exercise.id == bench }.sets
        assertEquals(listOf(SetType.Warmup), added.map { SetType.fromStored(it.type) })
        workouts.addSetLikeLast(other, bench, pullA.day.id, defaultWeightKg = 20.0)
        val copied = workouts.exercises(other, pullA.day.id).last { it.exercise.id == bench }.sets.last()
        assertEquals(SetType.Standard, SetType.fromStored(copied.type))
        assertEquals(40.0, copied.weightKg)
    }

    @Test
    fun theLastSetDoesntStartARest() = runBlocking {
        val id = workouts.start(pushA.day.id, TODAY, TODAY * 86_400_000)
        val exercises = workouts.exercises(id, pushA.day.id)
        val all = exercises.flatMap { it.sets }
        assertEquals(all.first(), WorkoutProgress(exercises).nextSet?.set)

        // A set's rest is its own, else its exercise's, else the default; none when that's off.
        val (first, second) = exercises[0].sets
        workouts.update(first.id, SetDraft(first.reps, first.weightKg, restSeconds = 45))
        database.change("UPDATE exercises SET restSeconds = 120 WHERE id = ${exercises[0].exercise.id}")
        val rests = WorkoutProgress(workouts.exercises(id, pushA.day.id))
        assertEquals(45, rests.restAfterTicking(first.id, defaultRestSeconds = 90))
        assertEquals(120, rests.restAfterTicking(second.id, defaultRestSeconds = 90))
        assertEquals(90, rests.restAfterTicking(exercises[1].sets.first().id, defaultRestSeconds = 90))
        assertNull(rests.restAfterTicking(exercises[1].sets.first().id, defaultRestSeconds = 0))

        for (set in all.dropLast(1)) workouts.setDone(set.id, true)
        val end = WorkoutProgress(workouts.exercises(id, pushA.day.id))
        assertEquals(1, end.notDoneCount)
        assertEquals(all.last().id, end.nextSet?.set?.id)
        assertNull(end.restAfterTicking(all.last().id, defaultRestSeconds = 90))
        // Unticking a done set starts none either.
        assertNull(end.restAfterTicking(all.first().id, defaultRestSeconds = 90))
    }

    @Test
    fun aDeletedSetComesBackAsItWas() = runBlocking {
        val id = workouts.start(pushA.day.id, TODAY, TODAY * 86_400_000)
        val middle = workouts.exercises(id, pushA.day.id).first().sets[1]
        workouts.update(middle.id, SetDraft(reps = 6, weightKg = 27.5, type = SetType.Failure, restSeconds = 75))
        workouts.setDone(middle.id, true)
        val before = workouts.exercises(id, pushA.day.id).first().sets

        val taken = assertNotNull(workouts.takeSet(middle.id))
        assertEquals(before.filter { it.id != middle.id }, workouts.exercises(id, pushA.day.id).first().sets)
        // Undo: the same id, place, values, done state and planned set.
        assertTrue(workouts.restoreSet(taken))
        assertEquals(before, workouts.exercises(id, pushA.day.id).first().sets)
        // Only once.
        assertFalse(workouts.restoreSet(taken))
        assertNull(workouts.takeSet(-1))
    }

    @Test
    fun aDeletedSetComesBackWithoutAPlannedSetThatsGone() = runBlocking {
        val id = workouts.start(pushA.day.id, TODAY, TODAY * 86_400_000)
        val first = workouts.exercises(id, pushA.day.id).first().sets.first()
        val taken = assertNotNull(workouts.takeSet(first.id))
        database.change("DELETE FROM routine_sets WHERE id = ${assertNotNull(first.plannedSetId)}")
        assertTrue(workouts.restoreSet(taken))
        val back = workouts.exercises(id, pushA.day.id).first().sets.first()
        assertEquals(first.id, back.id)
        assertNull(back.plannedSetId)
        assertTrue(back.isAdded)
    }

    @Test
    fun aDeletedSetDoesntComeBackOnceTheWorkoutIsFinished() = runBlocking {
        val id = workouts.start(pushA.day.id, TODAY, TODAY * 86_400_000)
        val sets = workouts.exercises(id, pushA.day.id).first().sets
        workouts.setDone(sets[0].id, true)
        val taken = assertNotNull(workouts.takeSet(sets[1].id))
        workouts.finish(id, FinishMode.KeepSkipped, addNewSets = false, now = NOW)
        assertFalse(workouts.restoreSet(taken))
        assertEquals(14, sets(id).size)
    }

    @Test
    fun allRemainingGivesTheWeightToTheUndoneSetsAfterIt() = runBlocking {
        val id = workouts.start(pushA.day.id, TODAY, TODAY * 86_400_000)
        val exerciseId = workouts.exercises(id, pushA.day.id).first().exercise.id
        val warmup = workouts.addSet(id, exerciseId, SetDraft(reps = 15, weightKg = 10.0, type = SetType.Warmup))
        val drop = workouts.addSet(id, exerciseId, SetDraft(reps = 10, weightKg = 12.5, type = SetType.Drop))
        val (_, first, second, third) = workouts.exercises(id, pushA.day.id).first().sets
        workouts.setDone(second.id, true)
        workouts.update(first.id, SetDraft(first.reps, 30.0, first.setType, first.restSeconds))
        val others = workouts.exercises(id, pushA.day.id).drop(1)

        val progress = WorkoutProgress(workouts.exercises(id, pushA.day.id))
        assertEquals(listOf(third.id), progress.remainingLike(first.id).map { it.id })
        assertEquals(emptyList(), progress.remainingLike(warmup).map { it.id })
        assertEquals(1, workouts.copyWeightToRemaining(first.id))

        // Done sets, warm-ups and other types keep theirs, and so do the other exercises.
        val weights = workouts.exercises(id, pushA.day.id).first().sets.associate { it.id to it.weightKg }
        assertEquals(mapOf(warmup to 10.0, first.id to 30.0, second.id to second.weightKg, third.id to 30.0, drop to 12.5), weights)
        assertEquals(others, workouts.exercises(id, pushA.day.id).drop(1))
        // Nothing left to change, and a warm-up changes none.
        assertEquals(0, workouts.copyWeightToRemaining(first.id))
        assertEquals(0, workouts.copyWeightToRemaining(warmup))
    }

    @Test
    fun untickingTheSetThatStartedTheRestEndsIt() = runBlocking {
        val id = workouts.start(pushA.day.id, TODAY, TODAY * 86_400_000)
        val (first, second) = workouts.exercises(id, pushA.day.id).first().sets
        workouts.setDone(first.id, true)
        val progress = WorkoutProgress(workouts.exercises(id, pushA.day.id))
        assertTrue(progress.untickingEndsRest(first.id, restStartedBy = first.id))
        // Not another set's rest, nor one that wasn't started by a tick.
        assertFalse(progress.untickingEndsRest(first.id, restStartedBy = second.id))
        assertFalse(progress.untickingEndsRest(first.id, restStartedBy = null))
        // Ticking a set that isn't done starts a rest rather than ending one.
        assertFalse(progress.untickingEndsRest(second.id, restStartedBy = second.id))
    }

    @Test
    fun aSkippedExerciseIsLeftForFinish() = runBlocking {
        val id = workouts.start(pushA.day.id, TODAY, NOW)
        val exercises = workouts.exercises(id, pushA.day.id)
        val last = exercises.last()
        // Everything done but the last exercise, which is skipped, and one set before it.
        val before = exercises[exercises.size - 2].sets.last()
        for (set in exercises.dropLast(1).flatMap { it.sets }) if (set != before) workouts.setDone(set.id, true)
        val progress = WorkoutProgress(workouts.exercises(id, pushA.day.id), skipped = setOf(last.exercise.id))

        // Nothing waits for it: the set before is next and the last to do, so it starts no rest.
        assertEquals(before.id, progress.nextSet?.set?.id)
        assertNull(progress.restAfterTicking(before.id, defaultRestSeconds = 90))
        // Its sets are still there, not done, for Finish to keep as skipped.
        assertEquals(last.sets.size + 1, progress.notDoneCount)
        // Not skipped, it would be waited for.
        assertNotNull(WorkoutProgress(workouts.exercises(id, pushA.day.id)).restAfterTicking(before.id, defaultRestSeconds = 90))
        workouts.setDone(before.id, true)
        assertNull(WorkoutProgress(workouts.exercises(id, pushA.day.id), skipped = setOf(last.exercise.id)).nextSet)

        workouts.finish(id, FinishMode.KeepSkipped, addNewSets = false, now = NOW)
        assertEquals(pushA.exercises.last().sets, plannedSets(pushA).last().sets)
        assertEquals(last.sets.size, sets(id).count { !it.isDone })
    }

    @Test
    fun anIdleWorkoutIsFinishedAtItsLastChange() = runBlocking {
        val id = start(pushA)
        val first = sets(id).first()
        workouts.setDone(first.id, true)
        val lastChange = NOW + 40 * 60_000

        assertEquals(IdleEnding.Finished, workouts.finishIdle(id, endsAt = lastChange))

        val workout = assertNotNull(workouts.workout(id)).workout
        assertTrue(workout.isFinished)
        assertEquals(lastChange, workout.finishedAt)
        assertEquals(TODAY, workout.date)
        // As Finish without asking: the sets not done stay as skipped, and the plan stays.
        assertEquals(15, sets(id).size)
        assertEquals(1, sets(id).count { it.isDone })
        assertEquals(15, plannedSets(pushA).sumOf { it.sets.size })
    }

    @Test
    fun anIdleWorkoutKeepsItsAddedSetsToItself() = runBlocking {
        val id = start(pushA)
        val bench = exercises(id, pushA).first()
        val added = workouts.addSetLikeLast(id, bench.exercise.id, pushA.day.id, defaultWeightKg = 20.0)
        workouts.setDone(added, true)
        val before = plannedSets(pushA).first().sets.size

        assertEquals(IdleEnding.Finished, workouts.finishIdle(id, endsAt = NOW + 60_000))
        assertEquals(before, plannedSets(pushA).first().sets.size)
    }

    @Test
    fun anIdleWorkoutWithNothingDoneIsDiscarded() = runBlocking {
        val id = start(pushA)
        assertEquals(IdleEnding.Discarded, workouts.finishIdle(id, endsAt = NOW + 60_000))
        assertNull(workouts.workout(id))
        assertEquals(15, plannedSets(pushA).sumOf { it.sets.size })

        val empty = workouts.startEmpty(TODAY, NOW)
        assertEquals(IdleEnding.Discarded, workouts.finishIdle(empty, endsAt = NOW + 60_000))
        assertNull(workouts.workout(empty))
    }

    @Test
    fun aFinishedOrDeletedWorkoutIsntFinishedAgain() = runBlocking {
        val id = start(pushA)
        workouts.setDone(sets(id).first().id, true)
        workouts.finish(id, FinishMode.KeepSkipped, addNewSets = false, now = NOW + 5_000)

        assertEquals(IdleEnding.Gone, workouts.finishIdle(id, endsAt = NOW + 60_000))
        assertEquals(NOW + 5_000, assertNotNull(workouts.workout(id)).workout.finishedAt)
        assertEquals(IdleEnding.Gone, workouts.finishIdle(id + 100, endsAt = NOW + 60_000))
    }
}
