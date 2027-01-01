// SPDX-License-Identifier: GPL-3.0-or-later

package ca.gureet.kitae.model

import ca.gureet.kitae.database.EpochDay
import ca.gureet.kitae.database.WorkoutSummary

/** What the You tab counts for this week. */
data class WorkoutTotals(
    val workouts: Int = 0,
    val minutes: Int = 0,
)

/** The finished workouts of a stretch of days with a set done, and their minutes. */
fun workoutTotals(workouts: List<WorkoutSummary>): WorkoutTotals {
    val done = workouts.filter { it.workout.isFinished && it.doneCount > 0 }
    return WorkoutTotals(workouts = done.size, minutes = done.mapNotNull { it.minutes }.sum())
}

/** The first day of the week [today] is in, on the phone's first day of the week (1 for Sunday). */
fun startOfWeek(today: Long, firstWeekday: Int): Long = today - (EpochDay.weekday(today) - firstWeekday + 7) % 7
