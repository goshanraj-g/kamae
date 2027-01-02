// SPDX-License-Identifier: GPL-3.0-or-later

package ca.gureet.kitae

import ca.gureet.kitae.app.ExerciseDetails
import ca.gureet.kitae.app.ExerciseFold
import ca.gureet.kitae.app.HeadlineRecord
import ca.gureet.kitae.database.Exercise
import ca.gureet.kitae.database.ExerciseSession
import ca.gureet.kitae.database.SetDraft
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What an exercise's page shows under its chart, and which of its rows open by themselves. */
class ExercisePageTest {
    private val lifts = listOf(
        ExerciseSession(2, 2, sets = listOf(SetDraft(5, 90.0), SetDraft(10, 70.0))),
        ExerciseSession(1, 1, sets = listOf(SetDraft(8, 80.0))),
    )
    private val holds = listOf(ExerciseSession(1, 1, sets = listOf(SetDraft(60, 0.0))))
    private val bench = Exercise(name = "Bench Press", target = "Chest", id = 1, libraryKey = "barbell-bench-press")

    @Test
    fun aLiftShowsItsHeaviestSetAndEstimatedMax() {
        val page = ExerciseDetails(bench, lifts)
        assertEquals(listOf(HeadlineRecord.Heaviest, HeadlineRecord.EstimatedMax), page.headlineRecords)
        // 90 kg for 5 is 90 × (1 + 5/30), 105 kg.
        assertEquals(105.0, page.bestEstimatedMax!!, 0.001)
        assertTrue(page.showsRepRecords)
        // Every row is closed until it's tapped.
        assertFalse(ExerciseFold.entries.any(page::opensFolded))
    }

    @Test
    fun anAssistedMachineShowsTheLeastHelpAndTheMostReps() {
        val assisted = Exercise(name = "Assisted Pull-ups", target = "Lats", id = 4, libraryKey = "assisted-pull-ups")
        assertEquals(listOf(HeadlineRecord.LeastHelp, HeadlineRecord.MostReps), ExerciseDetails(assisted, lifts).headlineRecords)
    }

    @Test
    fun holdsAndRepsShowTheirBestAndTheWorkouts() {
        val plank = Exercise(name = "Plank", target = "Abs", isIsometric = true, id = 5, usesWeight = false)
        assertEquals(listOf(HeadlineRecord.LongestHold, HeadlineRecord.Workouts), ExerciseDetails(plank, holds).headlineRecords)
        val pushUps = Exercise(name = "Push-ups", target = "Chest", id = 6, usesWeight = false)
        val reps = ExerciseDetails(pushUps, holds)
        assertEquals(listOf(HeadlineRecord.MostReps, HeadlineRecord.Workouts), reps.headlineRecords)
        assertFalse(reps.showsRepRecords)
    }

    @Test
    fun anExerciseNeverDoneOpensOnHowTo() {
        val page = ExerciseDetails(bench, emptyList())
        assertTrue(page.headlineRecords.isEmpty())
        assertNull(page.bestEstimatedMax)
        assertTrue(page.opensFolded(ExerciseFold.HowTo))
        assertFalse(page.opensFolded(ExerciseFold.Recent))
        assertFalse(page.opensFolded(ExerciseFold.BestByReps))
    }
}
