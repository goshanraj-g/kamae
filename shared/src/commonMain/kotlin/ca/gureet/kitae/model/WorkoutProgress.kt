// SPDX-License-Identifier: GPL-3.0-or-later

package ca.gureet.kitae.model

import ca.gureet.kitae.database.Exercise
import ca.gureet.kitae.database.WorkoutExercise
import ca.gureet.kitae.database.WorkoutSet
import ca.gureet.kitae.database.remainingOfType

/**
 * A workout's sets as its screen counts them, and the rest that ticking one off starts, as the
 * iPhone's `Workout` has them. [hasDay] is false for an empty workout, or when the workout's day
 * has been deleted. [skipped] holds the ids of the day's exercises skipped with their ⋯: their
 * sets stay not done, so Finish treats them as any sets left undone, but nothing waits for them.
 */
class WorkoutProgress(
    val exercises: List<WorkoutExercise>,
    val hasDay: Boolean = true,
    val skipped: Set<Long> = emptySet(),
) {
    val setCount: Int
        get() = exercises.sumOf { it.sets.size }

    val doneCount: Int
        get() = exercises.sumOf { exercise -> exercise.sets.count { it.isDone } }

    val notDoneCount: Int
        get() = setCount - doneCount

    /**
     * Sets added during the workout and done, which Finish offers to add to the day. Those of an
     * exercise swapped in for one of the day's count too: added, the swap takes its place.
     */
    val addedDoneCount: Int
        get() = if (!hasDay) 0 else exercises.sumOf { exercise -> exercise.sets.count { (it.isAdded || exercise.replaces != null) && it.isDone } }

    /** Whether an exercise swapped in for one of the day's has a set done, so Finish can say what adding does. */
    val hasDoneSwaps: Boolean
        get() = hasDay && exercises.any { exercise -> exercise.replaces != null && exercise.sets.any { it.isDone } }

    /** The first set that isn't done yet, in the order of the screen, leaving out skipped exercises. */
    val nextSet: NextSet?
        get() {
            for (exercise in exercises) {
                if (exercise.exercise.id in skipped) continue
                exercise.sets.firstOrNull { !it.isDone }?.let { return NextSet(exercise.exercise, it) }
            }
            return null
        }

    /**
     * The rest that ticking off the set [setId] starts, in seconds: the set's own, the exercise's,
     * or [defaultRestSeconds]. Null when it starts none: when it's done already (ticking it undoes
     * it), when it's the workout's last set to do (skipped exercises' aside), or when rest is off.
     */
    fun restAfterTicking(setId: Long, defaultRestSeconds: Int): Int? {
        val exercise = exercises.firstOrNull { exercise -> exercise.sets.any { it.id == setId } } ?: return null
        val set = exercise.sets.first { it.id == setId }
        val toDo = exercises
            .filter { it === exercise || it.exercise.id !in skipped }
            .sumOf { other -> other.sets.count { !it.isDone } }
        if (set.isDone || toDo <= 1) return null
        val seconds = set.restSeconds ?: exercise.exercise.restSeconds ?: defaultRestSeconds
        return seconds.takeIf { it > 0 }
    }

    /**
     * Whether ticking the set [setId] again ends the rest that's going: it does when ticking that
     * same set started the rest ([restStartedBy]) and the set is still done, so the tick is being
     * taken back. [restStartedBy] is null when no rest is going, or when the one going wasn't
     * started by a tick, as after Kamae was closed.
     */
    fun untickingEndsRest(setId: Long, restStartedBy: Long?): Boolean {
        if (restStartedBy == null || restStartedBy != setId) return false
        return exercises.any { exercise -> exercise.sets.any { it.id == setId && it.isDone } }
    }

    /**
     * The sets that "All remaining" gives the set [setId]'s weight to: those after it of its
     * exercise that aren't done and are of its type. None for a warm-up.
     */
    fun remainingLike(setId: Long): List<WorkoutSet> {
        val sets = exercises.firstOrNull { exercise -> exercise.sets.any { it.id == setId } }?.sets ?: return emptyList()
        return remainingOfType(sets, sets.indexOfFirst { it.id == setId }, { it.setType }, { it.isDone })
    }

    /** A set to do next, with its exercise. */
    data class NextSet(val exercise: Exercise, val set: WorkoutSet)
}
