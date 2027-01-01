// SPDX-License-Identifier: GPL-3.0-or-later

package ca.gureet.kitae.database

import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/**
 * Fixing a finished workout from its page, and whether its corrections go back into the day's
 * plan, as the iPhone's `WorkoutEditTests` check them too.
 */
class WorkoutEditsTest : DatabaseFileTest() {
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

    private suspend fun plannedSets(day: DayWithExercises): List<DayExerciseWithSets> =
        database.plans().dayExercises(day.day.id)

    private suspend fun sets(workoutId: Long, day: DayWithExercises?): List<WorkoutSet> =
        workouts.exercises(workoutId, day?.day?.id).flatMap { it.sets }

    @Test
    fun editingTheLatestWorkoutCanUpdateItsDay() = runBlocking {
        val id = database.workout(pushA, on = TODAY - 1, done = 15)
        val first = sets(id, pushA).first()
        workouts.update(first.id, SetDraft(reps = 8, weightKg = 30.0, type = first.setType, restSeconds = first.restSeconds))
        val bench = pushA.exercises[0].exercise.id
        val added = workouts.addDoneSetLikeLast(id, bench, pushA.day.id, defaultWeightKg = 20.0)
        // A set added to a past workout was done.
        assertTrue(assertNotNull(sets(id, pushA).firstOrNull { it.id == added }).isDone)
        // Nothing reaches the plan until it's asked for.
        assertEquals(3, plannedSets(pushA)[0].sets.size)
        assertEquals(12, plannedSets(pushA)[0].sets[0].reps)

        assertTrue(workouts.isLatestOfDay(id))
        assertTrue(workouts.applyEdits(id, listOf(added)))
        val day = plannedSets(pushA)[0].sets
        assertEquals(8, day[0].reps)
        assertEquals(30.0, day[0].weightKg)
        assertEquals(4, day.size)
        // The added set now points at the plan's new set, as Finish's "Add to day" leaves it.
        assertEquals(day.last().id, sets(id, pushA).first { it.id == added }.plannedSetId)
    }

    @Test
    fun anOlderWorkoutNeverRewritesThePlan() = runBlocking {
        val older = database.workout(pushA, on = TODAY - 3, done = 15)
        val newer = database.workout(pushA, on = TODAY - 1, done = 15)
        // The newer workout's values are in the plan.
        val newerFirst = sets(newer, pushA).first()
        workouts.update(newerFirst.id, SetDraft(reps = 10, weightKg = 25.0))
        assertTrue(workouts.applyEdits(newer, emptyList()))
        val before = plannedSets(pushA)

        val olderFirst = sets(older, pushA).first()
        workouts.update(olderFirst.id, SetDraft(reps = 5, weightKg = 40.0))
        val added = workouts.addDoneSetLikeLast(older, pushA.exercises[0].exercise.id, pushA.day.id, defaultWeightKg = 20.0)
        assertFalse(workouts.isLatestOfDay(older))
        assertFalse(workouts.applyEdits(older, listOf(added)))
        assertEquals(before, plannedSets(pushA))
        assertEquals(10, before[0].sets[0].reps)
        // The older workout keeps its corrections all the same.
        assertEquals(5, sets(older, pushA).first().reps)
    }

    @Test
    fun aLaterWorkoutWithNothingDoneDoesntCount() = runBlocking {
        val id = database.workout(pushA, on = TODAY - 3, done = 15)
        database.workout(pushA, on = TODAY - 1, done = 0)
        // Nor does another day's workout.
        database.workout(pullA, on = TODAY, done = 3)
        assertTrue(workouts.isLatestOfDay(id))
    }

    @Test
    fun aLaterWorkoutStillGoingCounts() = runBlocking {
        val id = database.workout(pushA, on = TODAY - 1, done = 15)
        database.workout(pushA, on = TODAY, done = 2, finish = null)
        assertFalse(workouts.isLatestOfDay(id))
    }

    @Test
    fun workoutsWithoutADayAreNeverTheLatest() = runBlocking {
        val empty = workouts.startEmpty(TODAY - 1, NOW)
        val set = workouts.addSetLikeLast(empty, pushA.exercises[0].exercise.id, null, defaultWeightKg = 20.0)
        workouts.setDone(set, true)
        workouts.finish(empty, FinishMode.KeepSkipped, addNewSets = false, now = NOW)
        assertFalse(workouts.isLatestOfDay(empty))
        assertFalse(workouts.applyEdits(empty, listOf(set)))

        // Nor is one whose day was deleted.
        val id = database.workout(pullA, on = TODAY - 1, done = 3)
        database.planEdits().deleteDay(pullA.day.id)
        assertFalse(workouts.isLatestOfDay(id))
        // Nor one that isn't finished.
        val going = database.workout(pushA, on = TODAY, done = 1, finish = null)
        assertFalse(workouts.isLatestOfDay(going))
    }

    @Test
    fun setsKeptToThatWorkoutStayOutOfThePlan() = runBlocking {
        // Finished with an added set, and "Only this workout".
        val start = (TODAY - 1) * 86_400_000
        val id = workouts.start(pushA.day.id, TODAY - 1, start)
        val extra = workouts.addSet(id, pushA.exercises[0].exercise.id, SetDraft(reps = 6, weightKg = 25.0))
        workouts.setDone(extra, true)
        workouts.finish(id, FinishMode.KeepSkipped, addNewSets = false, now = start + 45 * MINUTE)

        assertTrue(workouts.applyEdits(id, emptyList()))
        assertEquals(3, plannedSets(pushA)[0].sets.size)
        assertNull(sets(id, pushA).first { it.id == extra }.plannedSetId)
    }

    @Test
    fun untickedAndDeletedSetsLeaveTheirPlannedSetsAlone() = runBlocking {
        val id = database.workout(pushA, on = TODAY - 1, done = 15)
        val (first, second) = sets(id, pushA)
        // Kept, then unticked and changed: it wasn't done, so it says nothing about next time.
        workouts.update(first.id, SetDraft(reps = 1, weightKg = 99.0))
        workouts.setDone(first.id, false)
        workouts.deleteSet(second.id)
        assertTrue(workouts.applyEdits(id, emptyList()))
        val day = plannedSets(pushA)[0].sets
        assertEquals(3, day.size)
        assertEquals(listOf(12, 12), day.take(2).map { it.reps })
        assertEquals(listOf(20.0, 20.0), day.take(2).map { it.weightKg })
    }

    @Test
    fun aWorkoutLeftWithoutSetsIsRemoved() = runBlocking {
        val id = database.workout(pullA, on = TODAY - 1, done = 3, finish = FinishMode.Discard)
        assertTrue(workouts.endEditing(id))
        for (set in sets(id, null)) workouts.deleteSet(set.id)
        assertFalse(workouts.endEditing(id))
        assertNull(workouts.workout(id))
    }

    private companion object {
        const val NOW = 1_791_640_000_000L
    }
}
