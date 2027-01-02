// SPDX-License-Identifier: GPL-3.0-or-later

package ca.gureet.kitae

import ca.gureet.kitae.app.ExerciseList
import ca.gureet.kitae.app.exerciseResults
import ca.gureet.kitae.app.muscleOrder
import ca.gureet.kitae.database.Exercise
import ca.gureet.kitae.database.ExerciseSearch
import ca.gureet.kitae.database.MuscleGroup
import ca.gureet.kitae.exercises.startingMuscle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the exercise list and the picker show for a search and a muscle chip. */
class ExerciseResultsTest {
    private val list = Samples.exerciseList

    @Test
    fun noSearchListsSectionsByMuscle() {
        val results = exerciseResults(list, null, "  ")
        // The lats are in the Back section, with the upper back's exercises.
        assertEquals(listOf(MuscleGroup.Chest, MuscleGroup.UpperBack), results.groups.map { it.muscle })
        assertEquals(listOf(120L, 121L, 122L), results.groups[1].exercises.map { it.id })
        assertTrue(results.matches.isEmpty())
        assertEquals(listOf(MuscleGroup.UpperBack), exerciseResults(list, MuscleGroup.UpperBack, "").groups.map { it.muscle })
    }

    @Test
    fun everyMuscleHasAChip() {
        // A muscle without one would leave its exercises out of every list. Lats have Back's.
        assertEquals(MuscleGroup.entries.map { it.shown }.toSet(), muscleOrder.toSet())
        assertEquals(MuscleGroup.entries.size - 1, muscleOrder.size)
        assertTrue(MuscleGroup.Lats !in muscleOrder)
    }

    @Test
    fun theBackChipStartsANewExerciseAsUpperBack() {
        assertEquals(MuscleGroup.UpperBack, startingMuscle(MuscleGroup.UpperBack))
        assertEquals(MuscleGroup.UpperBack, startingMuscle(MuscleGroup.Lats))
        assertEquals(MuscleGroup.Chest, startingMuscle(null))
    }

    @Test
    fun aSearchListsItsMatchesBestFirstWithoutSections() {
        val results = exerciseResults(list, null, "db bench")
        assertTrue(results.groups.isEmpty())
        assertEquals("Dumbbell Bench Press", results.matches.first().name)
        assertEquals("Lat Pull-down", exerciseResults(list, null, "lat pulldown").matches.first().name)
    }

    @Test
    fun theMuscleChipNarrowsTheMatches() {
        // Back finds the lats' exercises and the upper back's.
        assertEquals(setOf(121L, 122L), exerciseResults(list, MuscleGroup.UpperBack, "pull").matches.map { it.id }.toSet())
        assertTrue(exerciseResults(list, MuscleGroup.Chest, "pull").matches.isEmpty())
    }

    @Test
    fun theLibrarysOtherNamesFindItsExercises() {
        val withAliases = list.copy(exerciseSearch = ExerciseSearch(mapOf("barbell-incline-bench-press" to listOf("Incline BP"))))
        assertEquals("Incline Bench", exerciseResults(withAliases, null, "incline bp").matches.first().name)
    }

    @Test
    fun exercisesDoneLatelyComeFirstAmongEqualMatches() {
        val rows = ExerciseList(listOf(Exercise(name = "Cable Row", target = "UpperBack", id = 1), Exercise(name = "Seated Row", target = "UpperBack", id = 2)))
        assertEquals(listOf(1L, 2L), exerciseResults(rows, null, "row").matches.map { it.id })
        assertEquals(listOf(2L, 1L), exerciseResults(rows.copy(recentIds = listOf(2)), null, "row").matches.map { it.id })
    }

    @Test
    fun aSearchThatFindsNothingCloseOnlyOffersToMakeOne() {
        val results = exerciseResults(list, null, "zzqx")
        assertTrue(results.matches.isEmpty())
        assertTrue(results.suggestions.isEmpty())
        assertTrue(results.isEmpty)
    }
}
