// SPDX-License-Identifier: GPL-3.0-or-later

package ca.gureet.kitae

import android.content.Context
import ca.gureet.kitae.app.ActivityStore
import ca.gureet.kitae.model.IdleWorkout
import ca.gureet.kitae.model.WorkoutActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The time of the workout's last change, kept beside the rest so Kamae can finish a workout left open. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ActivityStoreTest {
    private fun store() = ActivityStore(RuntimeEnvironment.getApplication().getSharedPreferences("activity-test", Context.MODE_PRIVATE))

    @Test
    fun keepsTheLastChangeWhileKamaeIsClosed() {
        assertNull(store().load())
        store().record(workoutId = 12, at = 1_800_000_000_000)
        assertEquals(WorkoutActivity(12, 1_800_000_000_000), store().load())
        store().record(workoutId = 12, at = 1_800_000_060_000)
        assertEquals(WorkoutActivity(12, 1_800_000_060_000), store().load())
        store().save(null)
        assertNull(store().load())
    }

    @Test
    fun whatsKeptFinishesTheWorkoutAtItsLastChange() {
        val lastSet = 1_800_000_000_000
        store().record(workoutId = 12, at = lastSet)
        val check = IdleWorkout.check(lastSet + IdleWorkout.IDLE_MILLIS, store().load(), workoutId = 12, startedAt = lastSet - 3_600_000)
        assertEquals(lastSet, check.finishAt)
        // Another workout's time doesn't finish this one.
        assertNull(IdleWorkout.check(lastSet + IdleWorkout.IDLE_MILLIS * 4, store().load(), workoutId = 13, startedAt = lastSet).finishAt)
    }
}
