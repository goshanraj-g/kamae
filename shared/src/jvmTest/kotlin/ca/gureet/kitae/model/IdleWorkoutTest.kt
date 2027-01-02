// SPDX-License-Identifier: GPL-3.0-or-later

package ca.gureet.kitae.model

import kotlin.test.Test
import kotlin.test.assertEquals

/** When a workout left open is finished for people, and at what time. */
class IdleWorkoutTest {
    private val start = 1_800_000_000_000L
    private val minute = 60_000L
    private val hours2 = IdleWorkout.IDLE_MILLIS

    @Test
    fun twoHoursIsTwoHours() {
        assertEquals(2 * 60 * minute, hours2)
    }

    @Test
    fun aWorkoutChangedLessThanTwoHoursAgoGoesOn() {
        val kept = WorkoutActivity(7, start + 30 * minute)
        val check = IdleWorkout.check(now = kept.at + hours2 - 1, kept = kept, workoutId = 7, startedAt = start)
        assertEquals(IdleCheck(keep = kept, finishAt = null), check)
    }

    @Test
    fun aWorkoutIdleForTwoHoursEndsAtItsLastChange() {
        val kept = WorkoutActivity(7, start + 45 * minute)
        assertEquals(
            IdleCheck(keep = kept, finishAt = kept.at),
            IdleWorkout.check(now = kept.at + hours2, kept = kept, workoutId = 7, startedAt = start),
        )
        // The next morning, it still ends when the last set was done.
        assertEquals(
            kept.at,
            IdleWorkout.check(now = kept.at + 14 * 60 * minute, kept = kept, workoutId = 7, startedAt = start).finishAt,
        )
    }

    @Test
    fun itNeverEndsBeforeItStarted() {
        val kept = WorkoutActivity(7, start - minute)
        assertEquals(start, IdleWorkout.check(now = start + hours2 * 3, kept = kept, workoutId = 7, startedAt = start).finishAt)
        // Without a start, the last change counts.
        assertEquals(kept.at, IdleWorkout.check(now = start + hours2 * 3, kept = kept, workoutId = 7, startedAt = null).finishAt)
    }

    @Test
    fun aWorkoutWithNoTimeKeptStartsCountingNow() {
        val now = start + 10 * 60 * minute
        assertEquals(
            IdleCheck(keep = WorkoutActivity(7, now), finishAt = null),
            IdleWorkout.check(now = now, kept = null, workoutId = 7, startedAt = start),
        )
    }

    @Test
    fun anotherWorkoutsTimeNeverFinishesThisOne() {
        val kept = WorkoutActivity(6, start)
        val now = start + hours2 * 5
        assertEquals(
            IdleCheck(keep = WorkoutActivity(7, now), finishAt = null),
            IdleWorkout.check(now = now, kept = kept, workoutId = 7, startedAt = start),
        )
    }

    @Test
    fun withNoWorkoutGoingNothingIsKept() {
        val kept = WorkoutActivity(6, start)
        assertEquals(IdleCheck(keep = null, finishAt = null), IdleWorkout.check(now = start + hours2 * 5, kept = kept, workoutId = null, startedAt = null))
        assertEquals(IdleCheck(keep = null, finishAt = null), IdleWorkout.check(now = start, kept = null, workoutId = null, startedAt = null))
    }

    @Test
    fun aClockSetBackDoesntFinishIt() {
        val kept = WorkoutActivity(7, start + hours2)
        assertEquals(null, IdleWorkout.check(now = start, kept = kept, workoutId = 7, startedAt = start).finishAt)
    }
}
