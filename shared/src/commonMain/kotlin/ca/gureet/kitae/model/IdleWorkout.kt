// SPDX-License-Identifier: GPL-3.0-or-later

package ca.gureet.kitae.model

/**
 * The last time anything changed in the workout in progress: a set ticked, unticked, edited, added
 * or deleted, or the workout started. Each app keeps it beside the rest timer, outside the
 * database, since sets have no times of their own. Times are in milliseconds since 1970.
 */
data class WorkoutActivity(
    val workoutId: Long,
    val at: Long,
)

/**
 * What [IdleWorkout.check] found: what the app keeps from now on ([keep], nothing when null), and
 * when the workout ended if it's to be finished for them ([finishAt]).
 */
data class IdleCheck(
    val keep: WorkoutActivity?,
    val finishAt: Long?,
)

/**
 * People forget to tap Finish, and a workout left open overnight ends up with the wrong length and
 * day. When the app opens or comes back, a workout that had nothing change for [IDLE_MILLIS] is
 * finished for them, as Finish does without asking, at the time of its last change.
 */
object IdleWorkout {
    /** Two hours without a change. */
    const val IDLE_MILLIS: Long = 2 * 60 * 60 * 1000L

    /**
     * Whether the workout in progress, [workoutId] started at [startedAt], is to be finished
     * [now], going by what the app kept ([kept]).
     *
     * With no workout going, nothing is kept. A workout with no time kept, or with another
     * workout's, started on an older version or before the time was kept: its two hours start
     * [now], and it's never finished on another workout's time. One idle for two hours or more
     * ends at its last change, or at its start if that's later.
     */
    fun check(now: Long, kept: WorkoutActivity?, workoutId: Long?, startedAt: Long?): IdleCheck {
        if (workoutId == null) return IdleCheck(keep = null, finishAt = null)
        if (kept == null || kept.workoutId != workoutId) {
            return IdleCheck(keep = WorkoutActivity(workoutId, now), finishAt = null)
        }
        if (now - kept.at < IDLE_MILLIS) return IdleCheck(keep = kept, finishAt = null)
        return IdleCheck(keep = kept, finishAt = maxOf(kept.at, startedAt ?: kept.at))
    }
}

/** What finishing an idle workout did (`Workouts.finishIdle`). */
enum class IdleEnding {
    /** It was finished, as Finish does without asking. */
    Finished,

    /** Nothing was done in it, so it was discarded, as Finish discards one. */
    Discarded,

    /** It was already finished or deleted, so nothing changed. */
    Gone,
}
