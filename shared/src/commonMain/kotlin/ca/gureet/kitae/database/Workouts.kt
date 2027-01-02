// SPDX-License-Identifier: GPL-3.0-or-later

package ca.gureet.kitae.database

import androidx.room3.ColumnInfo
import androidx.room3.Dao
import androidx.room3.Embedded
import androidx.room3.Insert
import androidx.room3.Query
import androidx.room3.Transaction

/**
 * Workouts and their sets, read and written as the iPhone does (`Sessions.swift`), which does
 * it the way Kitae for Android does. A workout is a session in the database. Dates are in days
 * since 1970 where the phone is, and times in milliseconds since 1970.
 */
@Dao
abstract class Workouts(private val database: KitaeDatabase) {
    // Starting

    /**
     * Starts a workout of a day, with the day's planned sets not done yet, and returns its id. A
     * workout of the same day that was started [today] and isn't finished carries on instead.
     */
    @Transaction
    open suspend fun start(dayId: Long, today: Long, now: Long): Long {
        unfinished(dayId, today)?.let { return it }
        val planId = planOfDay(dayId) ?: throw IllegalArgumentException("There's no day $dayId.")
        val workoutId = insertWorkout(
            Workout(date = today, planId = planId, dayId = dayId, isFinished = false, startedAt = now),
        )
        plannedSetsToStart(dayId).forEachIndexed { order, planned ->
            insertSet(
                WorkoutSet(
                    reps = planned.set.reps,
                    weightKg = if (planned.usesWeight) planned.set.weightKg else 0.0,
                    type = planned.set.type,
                    order = order,
                    workoutId = workoutId,
                    exerciseId = planned.exerciseId,
                    rir = DEFAULT_RIR,
                    isDone = false,
                    plannedSetId = planned.set.id,
                    restSeconds = planned.set.restSeconds,
                ),
            )
        }
        return workoutId
    }

    /**
     * Starts an empty workout, without a day or plan, for exercises added as it goes, and returns
     * its id. One that was started [today] without a day and isn't finished carries on instead.
     */
    @Transaction
    open suspend fun startEmpty(today: Long, now: Long): Long =
        unfinishedWithoutDay(today)
            ?: insertWorkout(Workout(date = today, planId = null, dayId = null, isFinished = false, startedAt = now))

    // Reading

    /**
     * The newest workout that isn't finished, if it was started [today] or the day before, so a
     * workout that went past midnight still counts.
     */
    @Query(
        """
        SELECT `sessions`.*, `routines`.`name` AS `dayName`
        FROM `sessions`
        LEFT JOIN `routines` ON `routines`.`id` = `sessions`.`routineId`
        WHERE `sessions`.`date` >= :today - 1
        AND `sessions`.`isFinished` = 0
        ORDER BY `sessions`.`date` DESC, `sessions`.`id` DESC
        LIMIT 1
        """,
    )
    abstract suspend fun active(today: Long): WorkoutWithDay?

    @Query(
        """
        SELECT `sessions`.*, `routines`.`name` AS `dayName`
        FROM `sessions`
        LEFT JOIN `routines` ON `routines`.`id` = `sessions`.`routineId`
        WHERE `sessions`.`id` = :id
        """,
    )
    abstract suspend fun workout(id: Long): WorkoutWithDay?

    /** The day of the newest workout that had something done. */
    @Query(
        """
        SELECT `routineId`
        FROM `sessions`
        WHERE `routineId` IS NOT NULL
        AND EXISTS
        (SELECT 1
        FROM `sets`
        WHERE `sets`.`sessionId` = `sessions`.`id`
        AND `sets`.`isCompleted` = 1)
        ORDER BY `date` DESC, `id` DESC
        LIMIT 1
        """,
    )
    abstract suspend fun lastDoneDayId(): Long?

    /** Whether any set was ever done, so Today can tell a first workout apart. */
    @Query("SELECT EXISTS (SELECT 1 FROM `sets` WHERE `isCompleted` = 1)")
    abstract suspend fun hasDoneSets(): Boolean

    /**
     * A workout's exercises and sets. While it's going on, the exercises of its day ([dayId])
     * come first in the plan's order, even ones without sets, then any others in the order
     * they were added. An exercise swapped in for one of the day's ([replaceExercise]) comes
     * right after it, or in its place when the day's has no sets left in the workout.
     */
    @Transaction
    open suspend fun exercises(workoutId: Long, dayId: Long?): List<WorkoutExercise> {
        val withSets = exercisesOfWorkout(workoutId).associateBy { it.id }
        val sets = LinkedHashMap<Long, MutableList<WorkoutSet>>()
        for (set in setsOfWorkout(workoutId)) {
            if (set.exerciseId in withSets) sets.getOrPut(set.exerciseId) { mutableListOf() }.add(set)
        }
        val listed = LinkedHashMap<Long, WorkoutExercise>()
        fun list(exercise: Exercise, isInDay: Boolean, replaces: Long?) {
            if (exercise.id !in listed) {
                listed[exercise.id] = WorkoutExercise(exercise, sets[exercise.id].orEmpty(), isInDay, replaces)
            }
        }
        if (dayId != null) {
            val swaps = standIns(workoutId).groupBy({ it.replacedId }, { it.exerciseId })
            for (exercise in exercisesOfDay(dayId)) {
                val standIns = swaps[exercise.id].orEmpty()
                if (standIns.isEmpty() || exercise.id in sets) list(exercise, isInDay = true, replaces = null)
                for (id in standIns) withSets[id]?.let { list(it, isInDay = false, replaces = exercise.id) }
            }
        }
        for (id in sets.keys) withSets[id]?.let { list(it, isInDay = false, replaces = null) }
        return listed.values.toList()
    }

    /**
     * What a new set of an exercise starts as when there's nothing to copy in the workout: the
     * day's last planned set of it, or the last set of it ever done, or null.
     */
    @Transaction
    open suspend fun lastKnownSet(exerciseId: Long, dayId: Long?): SetDraft? {
        if (dayId != null) {
            lastPlannedSet(dayId, exerciseId)?.let { return SetDraft(it.reps, it.weightKg, it.setType, it.restSeconds) }
        }
        return lastDoneSet(exerciseId)?.let { SetDraft(it.reps, it.weightKg, it.setType, it.restSeconds) }
    }

    // Changing sets

    @Query("UPDATE `sets` SET `isCompleted` = :isDone WHERE `id` = :setId")
    abstract suspend fun setDone(setId: Long, isDone: Boolean)

    /** Saves a set's reps, weight, type and rest, keeping its exercise's warm-ups first. */
    @Transaction
    open suspend fun update(setId: Long, set: SetDraft) {
        updateSet(setId, set.reps, set.weightKg, set.type.stored, set.restSeconds)
        setRow(setId)?.let { groupWarmups(it.workoutId, it.exerciseId) }
    }

    /**
     * Adds a set that isn't done yet after the workout's other sets, without weight if the
     * exercise doesn't use any, and returns its id.
     */
    @Transaction
    open suspend fun addSet(workoutId: Long, exerciseId: Long, set: SetDraft): Long {
        val usesWeight = usesWeight(exerciseId) ?: true
        val setId = insertSetAtEnd(
            workoutId = workoutId,
            exerciseId = exerciseId,
            reps = set.reps,
            weightKg = if (usesWeight) set.weightKg else 0.0,
            type = set.type.stored,
            restSeconds = set.restSeconds,
        )
        groupWarmups(workoutId, exerciseId)
        return setId
    }

    /**
     * Adds a set, not done yet, as an exercise's Add set does, and returns its id. It's of the
     * type of the exercise's last set in the workout, but a warm-up is followed by a standard set.
     * Its reps and weight are those of the set of its type at its place the last time the exercise
     * was done, the set the workout shows beside it ([lastTimePlaces]), so a repeat is one tick.
     * When last time had no such set, it copies the exercise's last set in the workout, and with no
     * set to copy, it's like the day's planned sets or the last time the exercise was done, or 12
     * reps of [defaultWeightKg]. It keeps the rest of the set it copies.
     */
    @Transaction
    open suspend fun addSetLikeLast(workoutId: Long, exerciseId: Long, dayId: Long?, defaultWeightKg: Double): Long =
        addSetLike(workoutId, exerciseId, dayId, defaultWeightKg, fromLastTime = true)

    /**
     * A set like [addSetLikeLast] adds. Without [fromLastTime], as in a finished workout being
     * fixed, it doesn't look at last time, and copies the exercise's last set in the workout.
     */
    private suspend fun addSetLike(
        workoutId: Long,
        exerciseId: Long,
        dayId: Long?,
        defaultWeightKg: Double,
        fromLastTime: Boolean,
    ): Long {
        val sets = setsOfExercise(workoutId, exerciseId)
        val copied = sets.lastOrNull()?.let { SetDraft(it.reps, it.weightKg, it.setType, it.restSeconds) }
            ?: newSetOf(exerciseId, dayId, defaultWeightKg)
        val type = if (copied.type == SetType.Warmup) SetType.Standard else copied.type
        val like = copied.copy(type = type)
        if (!fromLastTime) return addSet(workoutId, exerciseId, like)
        val lastTime = database.exercises().lastTimes(listOf(exerciseId), workoutId)[exerciseId]?.sets.orEmpty()
        val place = lastTimePlaces(sets.map { it.setType } + type, lastTime.map { it.type }).last()
        val match = lastTime.getOrNull(place)
        return addSet(workoutId, exerciseId, match?.let { like.copy(reps = it.reps, weightKg = it.weightKg) } ?: like)
    }

    /** A new set of an exercise with nothing to copy: like [lastKnownSet], or 12 reps of [defaultWeightKg]. */
    private suspend fun newSetOf(exerciseId: Long, dayId: Long?, defaultWeightKg: Double): SetDraft =
        lastKnownSet(exerciseId, dayId) ?: SetDraft(reps = 12, weightKg = defaultWeightKg)

    /**
     * Adds an exercise to a workout with the sets done the last time it was trained, not done yet,
     * as Add exercise does. These are the sets the plan editor starts it with
     * (`PlanEdits.suggestedSets`), so never done, it gets three like the day's planned sets of it,
     * or of 12 reps of [defaultWeightKg]. Returns the new sets' ids.
     */
    @Transaction
    open suspend fun addExercise(workoutId: Long, exerciseId: Long, dayId: Long?, defaultWeightKg: Double): List<Long> =
        database.planEdits().suggestedSets(exerciseId, newSetOf(exerciseId, dayId, defaultWeightKg))
            .map { addSet(workoutId, exerciseId, it) }

    /**
     * Swaps an exercise for [replacementId] in this workout only, as its ⋯ › Replace does. The new
     * one takes the old one's sets that aren't done, in their places and with their types and
     * planned sets, and its own values from the last time it was done ([setsLike] of
     * `PlanEdits.suggestedSets`), so each keeps its own history. The old one's done sets stay. When
     * none is left to do, the new one takes the types of all the old one's sets, or last time's sets
     * if it had none, after the workout's others. Finish asks whether the swap joins the day
     * (`Plans.applyWorkout`).
     */
    @Transaction
    open suspend fun replaceExercise(
        workoutId: Long,
        exerciseId: Long,
        replacementId: Long,
        dayId: Long?,
        defaultWeightKg: Double,
    ) {
        if (replacementId == exerciseId) return
        val old = setsOfExercise(workoutId, exerciseId)
        val toDo = old.filter { !it.isDone }
        val fallback = newSetOf(replacementId, dayId, defaultWeightKg)
        val lastTime = database.planEdits().suggestedSets(replacementId, fallback)
        if (toDo.isEmpty()) {
            val drafts = if (old.isEmpty()) lastTime else setsLike(old.map { it.setType }, lastTime, fallback)
            for (draft in drafts) addSet(workoutId, replacementId, draft)
            return
        }
        val usesWeight = usesWeight(replacementId) ?: true
        for ((set, draft) in toDo.zip(setsLike(toDo.map { it.setType }, lastTime, fallback))) {
            deleteSet(set.id)
            insertSet(
                WorkoutSet(
                    reps = draft.reps,
                    weightKg = if (usesWeight) draft.weightKg else 0.0,
                    type = draft.type.stored,
                    order = set.order,
                    workoutId = workoutId,
                    exerciseId = replacementId,
                    rir = DEFAULT_RIR,
                    isDone = false,
                    plannedSetId = set.plannedSetId,
                    restSeconds = draft.restSeconds,
                ),
            )
        }
        groupWarmups(workoutId, replacementId)
    }

    @Query("DELETE FROM `sets` WHERE `id` = :setId")
    abstract suspend fun deleteSet(setId: Long)

    /**
     * Deletes a set, as swiping it away does, and returns it as it was, so [restoreSet] can put
     * it back if Undo is tapped. Null when there's no such set.
     */
    @Transaction
    open suspend fun takeSet(setId: Long): WorkoutSet? {
        val set = setRow(setId) ?: return null
        deleteSet(setId)
        return set
    }

    /**
     * Puts back a set that [takeSet] deleted, as Undo does: with its id, place, reps, weight,
     * type, rest and done state, still linked to its planned set if that's still there. Returns
     * false and changes nothing once the workout is finished or gone, the exercise is gone, or
     * the set is back already.
     */
    @Transaction
    open suspend fun restoreSet(set: WorkoutSet): Boolean {
        if (!isGoing(set.workoutId) || usesWeight(set.exerciseId) == null || setRow(set.id) != null) return false
        val plannedSetId = set.plannedSetId?.takeIf { plannedSetExists(it) }
        insertSet(set.copy(plannedSetId = plannedSetId))
        groupWarmups(set.workoutId, set.exerciseId)
        return true
    }

    /**
     * Gives the set [setId]'s weight to the sets after it of its exercise that aren't done and are
     * of its type, as "All remaining" does (`WorkoutProgress.remainingLike` lists them), and
     * returns how many changed. Done sets and warm-ups keep theirs.
     */
    @Transaction
    open suspend fun copyWeightToRemaining(setId: Long): Int {
        val set = setRow(setId) ?: return 0
        val sets = setsOfExercise(set.workoutId, set.exerciseId)
        val changing = remainingOfType(sets, sets.indexOfFirst { it.id == setId }, { it.setType }, { it.isDone })
            .filter { it.weightKg != set.weightKg }
        for (other in changing) setWeight(other.id, set.weightKg)
        return changing.size
    }

    /**
     * Takes an exercise out of a workout with all its sets, as an added exercise's ⋯ does. One of
     * the workout's day's would still be listed, without sets, so the apps offer it only for others.
     * For one swapped in, the day's exercise it stood in for shows again, without sets.
     */
    @Query("DELETE FROM `sets` WHERE `sessionId` = :workoutId AND `exerciseId` = :exerciseId")
    abstract suspend fun removeExercise(workoutId: Long, exerciseId: Long)

    // Finishing

    /**
     * Finishes a workout: what was done goes back into the day's plan (with [addNewSets], the
     * sets added during the workout too), and the sets that weren't done are kept or removed as
     * [mode] says. A workout left with no sets is removed.
     */
    @Transaction
    open suspend fun finish(workoutId: Long, mode: FinishMode, addNewSets: Boolean, now: Long) {
        database.plans().applyWorkout(workoutId, addNewSets)
        if (mode != FinishMode.KeepSkipped) {
            if (mode == FinishMode.RemoveFromPlan) {
                val dayExercises = dayExercisesNotDone(workoutId)
                deletePlannedSetsNotDone(workoutId)
                if (dayExercises.isNotEmpty()) deleteEmptyDayExercises(dayExercises)
            }
            deleteSetsNotDone(workoutId)
        }
        markFinished(workoutId, now)
        deleteIfEmpty(workoutId)
    }

    /** Removes a workout and all its sets. The plan stays as it was. */
    @Query("DELETE FROM `sessions` WHERE `id` = :workoutId")
    abstract suspend fun discard(workoutId: Long)

    // Editing a finished workout
    //
    // A past workout's page can fix its sets with the same changes as above (update, setDone,
    // deleteSet), each saved straight away. These are the parts only editing needs.

    /**
     * Adds a set to a finished workout like the exercise's last one in it, as [addSetLikeLast]
     * does without last time, which may be after it, and done, since a set added to a past
     * workout is one that was done. Returns its id.
     */
    @Transaction
    open suspend fun addDoneSetLikeLast(workoutId: Long, exerciseId: Long, dayId: Long?, defaultWeightKg: Double): Long {
        val setId = addSetLike(workoutId, exerciseId, dayId, defaultWeightKg, fromLastTime = false)
        setDone(setId, true)
        return setId
    }

    /**
     * Whether a finished workout is the latest of its day: its day still exists, and no other
     * workout of it, after this one, has a set done, finished or not. The day's plan holds what
     * its latest workout did, so only this one's corrections can go back into it; an older
     * workout's would undo what came after.
     */
    @Query(
        """
        SELECT EXISTS
        (SELECT 1
        FROM `sessions` AS `edited`
        WHERE `edited`.`id` = :workoutId
        AND `edited`.`isFinished` = 1
        AND `edited`.`routineId` IS NOT NULL
        AND NOT EXISTS
        (SELECT 1
        FROM `sessions` AS `later`
        WHERE `later`.`routineId` = `edited`.`routineId`
        AND `later`.`id` != `edited`.`id`
        AND (`later`.`date` > `edited`.`date` OR (`later`.`date` = `edited`.`date` AND `later`.`id` > `edited`.`id`))
        AND EXISTS
        (SELECT 1
        FROM `sets`
        WHERE `sets`.`sessionId` = `later`.`id`
        AND `sets`.`isCompleted` = 1)))
        """,
    )
    abstract suspend fun isLatestOfDay(workoutId: Long): Boolean

    /**
     * Takes a finished workout's corrections into its day's plan (see `Plans.applyEditedWorkout`),
     * with [addedSetIds], the sets added while editing, joining the day if they're done. Only the
     * latest workout of its day can ([isLatestOfDay]); for any other this changes nothing and
     * returns false, so the plan is never rewritten from an older workout.
     */
    @Transaction
    open suspend fun applyEdits(workoutId: Long, addedSetIds: List<Long>): Boolean {
        if (!isLatestOfDay(workoutId)) return false
        database.plans().applyEditedWorkout(workoutId, addedSetIds)
        return true
    }

    /**
     * Ends editing a finished workout: one left with no sets is removed, as Finish removes one.
     * Returns whether it's still there.
     */
    @Transaction
    open suspend fun endEditing(workoutId: Long): Boolean {
        deleteIfEmpty(workoutId)
        return workout(workoutId) != null
    }

    /** Moves an exercise's warm-ups in front of its other sets in a workout. */
    private suspend fun groupWarmups(workoutId: Long, exerciseId: Long) {
        val moves = warmupsFirst(setsOfExercise(workoutId, exerciseId), { it.order }, { it.setType == SetType.Warmup })
        for ((set, order) in moves) setOrder(set.id, order)
    }

    @Query(
        """
        SELECT `id`
        FROM `sessions`
        WHERE `date` = :today
        AND `routineId` = :dayId
        AND `isFinished` = 0
        ORDER BY `id` DESC
        LIMIT 1
        """,
    )
    protected abstract suspend fun unfinished(dayId: Long, today: Long): Long?

    @Query(
        """
        SELECT `id`
        FROM `sessions`
        WHERE `date` = :today
        AND `routineId` IS NULL
        AND `isFinished` = 0
        ORDER BY `id` DESC
        LIMIT 1
        """,
    )
    protected abstract suspend fun unfinishedWithoutDay(today: Long): Long?

    @Query("SELECT `planId` FROM `routines` WHERE `id` = :dayId")
    protected abstract suspend fun planOfDay(dayId: Long): Long?

    @Insert
    protected abstract suspend fun insertWorkout(workout: Workout): Long

    @Insert
    protected abstract suspend fun insertSet(set: WorkoutSet): Long

    @Query(
        """
        SELECT `routine_sets`.*, `routine_exercises`.`exerciseId`, `exercises`.`usesWeight`
        FROM `routine_sets`
        INNER JOIN `routine_exercises` ON `routine_exercises`.`id` = `routine_sets`.`routineExerciseId`
        INNER JOIN `exercises` ON `exercises`.`id` = `routine_exercises`.`exerciseId`
        WHERE `routine_exercises`.`routineId` = :dayId
        ORDER BY `routine_exercises`.`position` ASC, `routine_exercises`.`id` ASC,
        `routine_sets`.`position` ASC, `routine_sets`.`id` ASC
        """,
    )
    protected abstract suspend fun plannedSetsToStart(dayId: Long): List<PlannedSetToStart>

    @Query(
        """
        SELECT `exercises`.*
        FROM `routine_exercises`
        INNER JOIN `exercises` ON `exercises`.`id` = `routine_exercises`.`exerciseId`
        WHERE `routine_exercises`.`routineId` = :dayId
        ORDER BY `routine_exercises`.`position` ASC, `routine_exercises`.`id` ASC
        """,
    )
    protected abstract suspend fun exercisesOfDay(dayId: Long): List<Exercise>

    @Query("SELECT * FROM `exercises` WHERE `id` IN (SELECT `exerciseId` FROM `sets` WHERE `sessionId` = :workoutId)")
    protected abstract suspend fun exercisesOfWorkout(workoutId: Long): List<Exercise>

    @Query("SELECT * FROM `sets` WHERE `sessionId` = :workoutId ORDER BY `order` ASC, `id` ASC")
    protected abstract suspend fun setsOfWorkout(workoutId: Long): List<WorkoutSet>

    /**
     * The exercises swapped in for the day's in a workout: those with sets that come from another
     * exercise's planned sets, in the order of their first set.
     */
    @Query(
        """
        SELECT `routine_exercises`.`exerciseId` AS `replacedId`, `sets`.`exerciseId` AS `exerciseId`
        FROM `sets`
        INNER JOIN `routine_sets` ON `routine_sets`.`id` = `sets`.`routineSetId`
        INNER JOIN `routine_exercises` ON `routine_exercises`.`id` = `routine_sets`.`routineExerciseId`
        WHERE `sets`.`sessionId` = :workoutId
        AND `sets`.`exerciseId` != `routine_exercises`.`exerciseId`
        GROUP BY `routine_exercises`.`exerciseId`, `sets`.`exerciseId`
        ORDER BY MIN(`sets`.`order`) ASC
        """,
    )
    protected abstract suspend fun standIns(workoutId: Long): List<StandIn>

    @Query(
        """
        SELECT `routine_sets`.*
        FROM `routine_sets`
        INNER JOIN `routine_exercises` ON `routine_exercises`.`id` = `routine_sets`.`routineExerciseId`
        WHERE `routine_exercises`.`routineId` = :dayId
        AND `routine_exercises`.`exerciseId` = :exerciseId
        ORDER BY `routine_exercises`.`position` ASC, `routine_exercises`.`id` ASC,
        `routine_sets`.`position` DESC, `routine_sets`.`id` DESC
        LIMIT 1
        """,
    )
    protected abstract suspend fun lastPlannedSet(dayId: Long, exerciseId: Long): PlannedSet?

    @Query(
        """
        SELECT `sets`.*
        FROM `sets`
        INNER JOIN `sessions` ON `sets`.`sessionId` = `sessions`.`id`
        WHERE `sets`.`exerciseId` = :exerciseId
        AND `sets`.`isCompleted` = 1
        ORDER BY `sessions`.`date` DESC, `sessions`.`id` DESC, `sets`.`order` DESC, `sets`.`id` DESC
        LIMIT 1
        """,
    )
    protected abstract suspend fun lastDoneSet(exerciseId: Long): WorkoutSet?

    @Query(
        """
        UPDATE `sets`
        SET `reps` = :reps, `weight` = :weightKg, `type` = :type, `restSeconds` = :restSeconds
        WHERE `id` = :setId
        """,
    )
    protected abstract suspend fun updateSet(setId: Long, reps: Int, weightKg: Double, type: String, restSeconds: Int?)

    @Query("SELECT * FROM `sets` WHERE `id` = :setId")
    protected abstract suspend fun setRow(setId: Long): WorkoutSet?

    @Query("SELECT `usesWeight` FROM `exercises` WHERE `id` = :exerciseId")
    protected abstract suspend fun usesWeight(exerciseId: Long): Boolean?

    @Query("SELECT EXISTS (SELECT 1 FROM `sessions` WHERE `id` = :workoutId AND `isFinished` = 0)")
    protected abstract suspend fun isGoing(workoutId: Long): Boolean

    @Query("SELECT EXISTS (SELECT 1 FROM `routine_sets` WHERE `id` = :plannedSetId)")
    protected abstract suspend fun plannedSetExists(plannedSetId: Long): Boolean

    @Query("UPDATE `sets` SET `weight` = :weightKg WHERE `id` = :setId")
    protected abstract suspend fun setWeight(setId: Long, weightKg: Double)

    @Query(
        """
        INSERT INTO `sets` (`reps`, `weight`, `type`, `order`, `sessionId`, `exerciseId`, `rir`, `isCompleted`, `restSeconds`)
        VALUES (:reps, :weightKg, :type, (SELECT COALESCE(MAX(`order`), -1) + 1 FROM `sets` WHERE `sessionId` = :workoutId),
        :workoutId, :exerciseId, $DEFAULT_RIR, 0, :restSeconds)
        """,
    )
    protected abstract suspend fun insertSetAtEnd(
        workoutId: Long,
        exerciseId: Long,
        reps: Int,
        weightKg: Double,
        type: String,
        restSeconds: Int?,
    ): Long

    @Query(
        """
        SELECT * FROM `sets`
        WHERE `sessionId` = :workoutId
        AND `exerciseId` = :exerciseId
        ORDER BY `order` ASC, `id` ASC
        """,
    )
    protected abstract suspend fun setsOfExercise(workoutId: Long, exerciseId: Long): List<WorkoutSet>

    @Query("UPDATE `sets` SET `order` = :order WHERE `id` = :setId")
    protected abstract suspend fun setOrder(setId: Long, order: Int)

    @Query(
        """
        SELECT DISTINCT `routine_sets`.`routineExerciseId`
        FROM `routine_sets`
        WHERE `routine_sets`.`id` IN
        (SELECT `routineSetId`
        FROM `sets`
        WHERE `sessionId` = :workoutId
        AND `isCompleted` = 0)
        """,
    )
    protected abstract suspend fun dayExercisesNotDone(workoutId: Long): List<Long>

    @Query(
        """
        DELETE FROM `routine_sets`
        WHERE `id` IN
        (SELECT `routineSetId`
        FROM `sets`
        WHERE `sessionId` = :workoutId
        AND `isCompleted` = 0
        AND `routineSetId` IS NOT NULL)
        """,
    )
    protected abstract suspend fun deletePlannedSetsNotDone(workoutId: Long)

    @Query(
        """
        DELETE FROM `routine_exercises`
        WHERE `id` IN (:dayExerciseIds)
        AND NOT EXISTS
        (SELECT 1
        FROM `routine_sets`
        WHERE `routine_sets`.`routineExerciseId` = `routine_exercises`.`id`)
        """,
    )
    protected abstract suspend fun deleteEmptyDayExercises(dayExerciseIds: List<Long>)

    @Query("DELETE FROM `sets` WHERE `sessionId` = :workoutId AND `isCompleted` = 0")
    protected abstract suspend fun deleteSetsNotDone(workoutId: Long)

    @Query(
        """
        UPDATE `sessions`
        SET `isFinished` = 1, `finishedAt` = COALESCE(`finishedAt`, :now)
        WHERE `id` = :workoutId
        """,
    )
    protected abstract suspend fun markFinished(workoutId: Long, now: Long)

    @Query(
        """
        DELETE FROM `sessions`
        WHERE `id` = :workoutId
        AND NOT EXISTS
        (SELECT 1
        FROM `sets`
        WHERE `sets`.`sessionId` = :workoutId)
        """,
    )
    protected abstract suspend fun deleteIfEmpty(workoutId: Long)

    companion object {
        /** Reps in reserve, which Kitae for Android stores with each set but doesn't ask for yet. */
        const val DEFAULT_RIR = 2
    }
}

/** How Finish treats the sets that weren't done. */
enum class FinishMode {
    /** They stay in the workout as not done, and the plan stays the same. */
    KeepSkipped,

    /**
     * They're removed from the workout and from the day's plan, along with exercises that had
     * nothing done.
     */
    RemoveFromPlan,

    /** They're removed from this workout only. */
    Discard,
}

/** A workout with its day's name (the iPhone's `ActiveSession`). */
data class WorkoutWithDay(
    @Embedded val workout: Workout,
    /** Null when the day has been deleted. */
    val dayName: String?,
)

/** An exercise of a workout with its sets in order. */
data class WorkoutExercise(
    val exercise: Exercise,
    val sets: List<WorkoutSet>,
    /** One of the workout's day's, listed even without sets, rather than added during the workout. */
    val isInDay: Boolean = false,
    /**
     * The id of the day's exercise this one was swapped in for ([Workouts.replaceExercise]), until
     * Finish settles whether the swap joins the day. Null for the others.
     */
    val replaces: Long? = null,
)

/** An exercise swapped in for one of a workout's day's ([replacedId]), as [Workouts.exercises] reads it. */
data class StandIn(
    val replacedId: Long,
    val exerciseId: Long,
)

/** A planned set as a workout starts with it. */
data class PlannedSetToStart(
    @Embedded val set: PlannedSet,
    @ColumnInfo(name = "exerciseId") val exerciseId: Long,
    @ColumnInfo(name = "usesWeight") val usesWeight: Boolean,
)
