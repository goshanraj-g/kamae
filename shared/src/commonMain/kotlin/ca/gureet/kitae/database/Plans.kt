// SPDX-License-Identifier: GPL-3.0-or-later

package ca.gureet.kitae.database

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.Query
import androidx.room3.Transaction

/**
 * Plans and their days, read and written as the iPhone does (`Plans.swift`), which does it the
 * way Kitae for Android does. A day is a routine in the database.
 */
@Dao
abstract class Plans {
    /** Every plan with how many days and exercises it has, oldest first. */
    @Query(
        """
        SELECT `plans`.`id`, `plans`.`name`,
        (SELECT COUNT(*)
        FROM `routines`
        WHERE `routines`.`planId` = `plans`.`id`) AS `dayCount`,
        (SELECT COUNT(DISTINCT `routine_exercises`.`exerciseId`)
        FROM `routine_exercises`
        INNER JOIN `routines` ON `routines`.`id` = `routine_exercises`.`routineId`
        WHERE `routines`.`planId` = `plans`.`id`) AS `exerciseCount`
        FROM `plans`
        ORDER BY `plans`.`id` ASC
        """,
    )
    abstract suspend fun all(): List<PlanSummary>

    /** The plan being followed: the one whose plan history row hasn't ended. */
    @Query("SELECT `planId` FROM `plan_history` WHERE `end` IS NULL AND `start` IS NOT NULL")
    abstract suspend fun currentId(): Long?

    /** Ends the current plan [today] (in days since 1970) and starts following [planId]. */
    @Transaction
    open suspend fun setCurrent(planId: Long, today: Long) {
        val current = currentHistory()
        if (current != null) {
            if (current.planId == planId) return
            endHistory(current.id, today)
        }
        startHistory(PlanHistory(planId = planId, start = today))
    }

    /** A plan with its days in order, each with its exercises and planned sets. */
    @Transaction
    open suspend fun plan(id: Long): PlanWithDays? {
        val plan = planRow(id) ?: return null
        val days = days(id).map { day -> DayWithExercises(day, dayExercises(day.id)) }
        return PlanWithDays(plan, days)
    }

    /** A day's exercises in order, each with its planned sets in order. */
    @Transaction
    open suspend fun dayExercises(dayId: Long): List<DayExerciseWithSets> {
        val exercises = exercisesOfDay(dayId).associateBy { it.id }
        val sets = plannedSetsOfDay(dayId).groupBy { it.dayExerciseId }
        return dayExerciseRows(dayId).mapNotNull { slot ->
            val exercise = exercises[slot.exerciseId] ?: return@mapNotNull null
            DayExerciseWithSets(slot, exercise, sets[slot.id].orEmpty())
        }
    }

    // Taking a workout back into the plan

    /**
     * Copies what was done in a workout back into its day, so next time starts from there. With
     * [addNewSets], sets added during the workout join the day too, and exercises swapped in for
     * the day's take their places ([settleSwaps]).
     */
    @Transaction
    internal open suspend fun applyWorkout(workoutId: Long, addNewSets: Boolean) {
        settleSwaps(workoutId, joinDay = addNewSets)
        copyDoneSets(workoutId)
        for (dayExerciseId in dayExercisesDone(workoutId)) groupWarmups(dayExerciseId)
        if (addNewSets) addToDay(workoutId, addedSetsDone(workoutId))
    }

    /**
     * Copies a finished workout's corrected sets back into its day, as [applyWorkout] does at
     * Finish: what's done now goes into the planned sets it came from, and of the done sets that
     * came from none, only [addedSetIds] (the ones added while editing) join the day. Sets added
     * during the workout that Finish kept to "Only this workout" stay out of it. Planned sets
     * whose sets were deleted or unticked stay as they are. Callers check first that the workout
     * is the latest of its day (`Workouts.applyEdits`).
     */
    @Transaction
    internal open suspend fun applyEditedWorkout(workoutId: Long, addedSetIds: List<Long>) {
        copyDoneSets(workoutId)
        for (dayExerciseId in dayExercisesDone(workoutId)) groupWarmups(dayExerciseId)
        val added = addedSetIds.toSet()
        addToDay(workoutId, addedSetsDone(workoutId).filter { it.id in added })
    }

    /** Adds done [sets] that came from no planned set to the workout's day, and links them to it. */
    private suspend fun addToDay(workoutId: Long, sets: List<WorkoutSet>) {
        if (sets.isEmpty()) return
        val dayId = dayOfWorkout(workoutId) ?: return
        for ((exerciseId, ofExercise) in sets.groupBy { it.exerciseId }) {
            val dayExerciseId = dayExerciseFor(dayId, exerciseId)
            for (set in ofExercise) {
                val plannedSetId = insertPlannedSetAtEnd(dayExerciseId, set.reps, set.weightKg, set.type, set.restSeconds)
                linkToPlannedSet(set.id, plannedSetId)
            }
            groupWarmups(dayExerciseId)
        }
    }

    /**
     * Settles the exercises swapped in for the day's (`Workouts.replaceExercise`), whose sets
     * still come from the planned sets of the exercise they replaced. With [joinDay], a swap with a
     * set done takes the replaced exercise's place: the planned sets it took over leave the day,
     * and it gets the old one's place, or the one right after when the old one keeps planned sets.
     * Its done sets then join it as any added sets do. Without [joinDay] the plan stays as it was.
     * Either way the sets stop coming from the old exercise's planned sets, so nothing done with the
     * new one is copied into the old one's plan, and nothing left undone removes it.
     */
    private suspend fun settleSwaps(workoutId: Long, joinDay: Boolean) {
        val swapped = swappedSets(workoutId)
        if (swapped.isEmpty()) return
        unlinkSets(swapped.map { it.setId })
        if (!joinDay) return
        for ((place, sets) in swapped.groupBy { it.dayExerciseId to it.exerciseId }) {
            if (sets.none { it.isDone }) continue
            val (dayExerciseId, exerciseId) = place
            deletePlannedSets(sets.map { it.plannedSetId })
            if (plannedSetCount(dayExerciseId) == 0) {
                setDayExerciseExercise(dayExerciseId, exerciseId)
            } else {
                makeRoomAfter(dayExerciseId)
                insertDayExerciseAfter(dayExerciseId, exerciseId)
            }
        }
    }

    /** Moves an exercise's planned warm-ups in front of its other sets. */
    internal suspend fun groupWarmups(dayExerciseId: Long) {
        val moves = warmupsFirst(plannedSetsOf(dayExerciseId), { it.position }, { it.setType == SetType.Warmup })
        for ((set, position) in moves) setPosition(set.id, position)
    }

    /** The exercise's first place in the day, added at the end if it isn't there yet. */
    private suspend fun dayExerciseFor(dayId: Long, exerciseId: Long): Long =
        firstDayExercise(dayId, exerciseId) ?: insertDayExerciseAtEnd(dayId, exerciseId)

    @Query(
        """
        UPDATE `routine_sets` SET
        `reps` =
        (SELECT `sets`.`reps`
        FROM `sets`
        WHERE `sets`.`routineSetId` = `routine_sets`.`id`
        AND `sets`.`sessionId` = :workoutId
        AND `sets`.`isCompleted` = 1),
        `weight` =
        (SELECT `sets`.`weight`
        FROM `sets`
        WHERE `sets`.`routineSetId` = `routine_sets`.`id`
        AND `sets`.`sessionId` = :workoutId
        AND `sets`.`isCompleted` = 1),
        `type` =
        (SELECT `sets`.`type`
        FROM `sets`
        WHERE `sets`.`routineSetId` = `routine_sets`.`id`
        AND `sets`.`sessionId` = :workoutId
        AND `sets`.`isCompleted` = 1),
        `restSeconds` =
        (SELECT `sets`.`restSeconds`
        FROM `sets`
        WHERE `sets`.`routineSetId` = `routine_sets`.`id`
        AND `sets`.`sessionId` = :workoutId
        AND `sets`.`isCompleted` = 1)
        WHERE `id` IN
        (SELECT `routineSetId`
        FROM `sets`
        WHERE `sessionId` = :workoutId
        AND `isCompleted` = 1
        AND `routineSetId` IS NOT NULL)
        """,
    )
    protected abstract suspend fun copyDoneSets(workoutId: Long)

    @Query(
        """
        SELECT DISTINCT `routine_sets`.`routineExerciseId`
        FROM `routine_sets`
        INNER JOIN `sets` ON `sets`.`routineSetId` = `routine_sets`.`id`
        WHERE `sets`.`sessionId` = :workoutId
        AND `sets`.`isCompleted` = 1
        """,
    )
    protected abstract suspend fun dayExercisesDone(workoutId: Long): List<Long>

    @Query("SELECT `routineId` FROM `sessions` WHERE `id` = :workoutId")
    protected abstract suspend fun dayOfWorkout(workoutId: Long): Long?

    /** A workout's sets that come from the planned sets of another exercise than their own. */
    @Query(
        """
        SELECT `sets`.`id` AS `setId`, `sets`.`exerciseId` AS `exerciseId`, `sets`.`isCompleted` AS `isDone`,
        `routine_sets`.`id` AS `plannedSetId`, `routine_sets`.`routineExerciseId` AS `dayExerciseId`
        FROM `sets`
        INNER JOIN `routine_sets` ON `routine_sets`.`id` = `sets`.`routineSetId`
        INNER JOIN `routine_exercises` ON `routine_exercises`.`id` = `routine_sets`.`routineExerciseId`
        WHERE `sets`.`sessionId` = :workoutId
        AND `sets`.`exerciseId` != `routine_exercises`.`exerciseId`
        ORDER BY `sets`.`order` ASC, `sets`.`id` ASC
        """,
    )
    protected abstract suspend fun swappedSets(workoutId: Long): List<SwappedSet>

    @Query("UPDATE `sets` SET `routineSetId` = NULL WHERE `id` IN (:setIds)")
    protected abstract suspend fun unlinkSets(setIds: List<Long>)

    @Query("DELETE FROM `routine_sets` WHERE `id` IN (:plannedSetIds)")
    protected abstract suspend fun deletePlannedSets(plannedSetIds: List<Long>)

    @Query("SELECT COUNT(*) FROM `routine_sets` WHERE `routineExerciseId` = :dayExerciseId")
    protected abstract suspend fun plannedSetCount(dayExerciseId: Long): Int

    @Query("UPDATE `routine_exercises` SET `exerciseId` = :exerciseId WHERE `id` = :dayExerciseId")
    protected abstract suspend fun setDayExerciseExercise(dayExerciseId: Long, exerciseId: Long)

    /** Moves the exercises after [dayExerciseId] in its day one place down. */
    @Query(
        """
        UPDATE `routine_exercises`
        SET `position` = `position` + 1
        WHERE `routineId` = (SELECT `routineId` FROM `routine_exercises` WHERE `id` = :dayExerciseId)
        AND `position` > (SELECT `position` FROM `routine_exercises` WHERE `id` = :dayExerciseId)
        """,
    )
    protected abstract suspend fun makeRoomAfter(dayExerciseId: Long)

    @Query(
        """
        INSERT INTO `routine_exercises` (`routineId`, `exerciseId`, `position`)
        SELECT `routineId`, :exerciseId, `position` + 1 FROM `routine_exercises` WHERE `id` = :dayExerciseId
        """,
    )
    protected abstract suspend fun insertDayExerciseAfter(dayExerciseId: Long, exerciseId: Long)

    @Query(
        """
        SELECT *
        FROM `sets`
        WHERE `sessionId` = :workoutId
        AND `isCompleted` = 1
        AND `routineSetId` IS NULL
        ORDER BY `order` ASC, `id` ASC
        """,
    )
    protected abstract suspend fun addedSetsDone(workoutId: Long): List<WorkoutSet>

    @Query(
        """
        SELECT `id`
        FROM `routine_exercises`
        WHERE `routineId` = :dayId
        AND `exerciseId` = :exerciseId
        ORDER BY `position` ASC, `id` ASC
        LIMIT 1
        """,
    )
    protected abstract suspend fun firstDayExercise(dayId: Long, exerciseId: Long): Long?

    @Query(
        """
        INSERT INTO `routine_exercises` (`routineId`, `exerciseId`, `position`)
        VALUES (:dayId, :exerciseId, (SELECT COALESCE(MAX(`position`), -1) + 1 FROM `routine_exercises` WHERE `routineId` = :dayId))
        """,
    )
    protected abstract suspend fun insertDayExerciseAtEnd(dayId: Long, exerciseId: Long): Long

    @Query(
        """
        INSERT INTO `routine_sets` (`routineExerciseId`, `reps`, `weight`, `type`, `position`, `restSeconds`)
        VALUES (:dayExerciseId, :reps, :weightKg, :type,
        (SELECT COALESCE(MAX(`position`), -1) + 1 FROM `routine_sets` WHERE `routineExerciseId` = :dayExerciseId), :restSeconds)
        """,
    )
    protected abstract suspend fun insertPlannedSetAtEnd(
        dayExerciseId: Long,
        reps: Int,
        weightKg: Double,
        type: String,
        restSeconds: Int?,
    ): Long

    @Query("UPDATE `sets` SET `routineSetId` = :plannedSetId WHERE `id` = :setId")
    protected abstract suspend fun linkToPlannedSet(setId: Long, plannedSetId: Long)

    @Query("SELECT * FROM `routine_sets` WHERE `routineExerciseId` = :dayExerciseId ORDER BY `position` ASC, `id` ASC")
    protected abstract suspend fun plannedSetsOf(dayExerciseId: Long): List<PlannedSet>

    @Query("UPDATE `routine_sets` SET `position` = :position WHERE `id` = :plannedSetId")
    protected abstract suspend fun setPosition(plannedSetId: Long, position: Int)

    @Query("SELECT * FROM `plan_history` WHERE `end` IS NULL AND `start` IS NOT NULL")
    protected abstract suspend fun currentHistory(): PlanHistory?

    @Query("UPDATE `plan_history` SET `end` = :today WHERE `id` = :id")
    protected abstract suspend fun endHistory(id: Long, today: Long)

    @Insert
    protected abstract suspend fun startHistory(row: PlanHistory)

    @Query("SELECT * FROM `plans` WHERE `id` = :id")
    protected abstract suspend fun planRow(id: Long): Plan?

    @Query("SELECT * FROM `routines` WHERE `planId` = :planId ORDER BY `position` ASC, `id` ASC")
    protected abstract suspend fun days(planId: Long): List<TrainingDay>

    @Query("SELECT * FROM `routine_exercises` WHERE `routineId` = :dayId ORDER BY `position` ASC, `id` ASC")
    protected abstract suspend fun dayExerciseRows(dayId: Long): List<DayExercise>

    @Query(
        """
        SELECT `exercises`.*
        FROM `exercises`
        INNER JOIN `routine_exercises` ON `routine_exercises`.`exerciseId` = `exercises`.`id`
        WHERE `routine_exercises`.`routineId` = :dayId
        """,
    )
    protected abstract suspend fun exercisesOfDay(dayId: Long): List<Exercise>

    @Query(
        """
        SELECT `routine_sets`.*
        FROM `routine_sets`
        INNER JOIN `routine_exercises` ON `routine_exercises`.`id` = `routine_sets`.`routineExerciseId`
        WHERE `routine_exercises`.`routineId` = :dayId
        ORDER BY `routine_exercises`.`position` ASC, `routine_exercises`.`id` ASC,
        `routine_sets`.`position` ASC, `routine_sets`.`id` ASC
        """,
    )
    protected abstract suspend fun plannedSetsOfDay(dayId: Long): List<PlannedSet>
}

/** A workout's set that comes from another exercise's planned set, as [Plans.applyWorkout] settles it. */
data class SwappedSet(
    val setId: Long,
    val exerciseId: Long,
    val isDone: Boolean,
    val plannedSetId: Long,
    val dayExerciseId: Long,
)

/** A plan as the list of plans shows it. */
data class PlanSummary(
    val id: Long,
    val name: String,
    val dayCount: Int,
    val exerciseCount: Int,
)

/** A plan with its days in order, as [Plans.plan] reads it (the iPhone's `Plan`). */
data class PlanWithDays(
    val plan: Plan,
    val days: List<DayWithExercises>,
) {
    /** Different exercises across the plan's days. */
    val exerciseCount: Int
        get() = days.flatMap { day -> day.exercises.map { it.exercise.id } }.toSet().size

    /**
     * The day up next: the one after the day done last ([lastDayId]), going back to the first
     * after the last day, or the first when none is known.
     */
    fun dayAfter(lastDayId: Long?): DayWithExercises? {
        if (days.isEmpty()) return null
        val index = days.indexOfFirst { it.day.id == lastDayId }
        if (index < 0) return days.first()
        return days[(index + 1) % days.size]
    }
}

/** A training day with its exercises in order (the iPhone's `TrainingDay`). */
data class DayWithExercises(
    val day: TrainingDay,
    val exercises: List<DayExerciseWithSets>,
) {
    val setCount: Int
        get() = exercises.sumOf { it.sets.size }
}

/** An exercise of a training day, with its planned sets in order (the iPhone's `DayExercise`). */
data class DayExerciseWithSets(
    val dayExercise: DayExercise,
    val exercise: Exercise,
    val sets: List<PlannedSet>,
)
