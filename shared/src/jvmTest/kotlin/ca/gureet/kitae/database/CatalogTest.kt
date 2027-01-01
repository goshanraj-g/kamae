// SPDX-License-Identifier: GPL-3.0-or-later

package ca.gureet.kitae.database

import ca.gureet.kitae.model.ExerciseEnergy
import ca.gureet.kitae.muscles.ExerciseMuscles
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Kitae's library as it's written in `Seed.json` and beside it: that its keys, ids, names and
 * muscle groups hold together, and that the renames and corrections sync applies
 * ([ExerciseLibrary]) fit it. What every key has (animation, muscles, energy) is checked by
 * `ExerciseMotionTest`, `MusclesTest` and `BodyTest`, and on the iPhone by `LibraryTests`.
 */
class CatalogTest {
    private val exercises = bundledSeed.exercises
    private val byKey = exercises.associateBy { it.key }

    @Test
    fun keysAreLowercaseWordsJoinedByHyphens() {
        val format = Regex("[a-z0-9]+(-[a-z0-9]+)*")
        for (exercise in exercises) assertTrue(format.matches(exercise.key), exercise.key)
    }

    @Test
    fun everyKeyShippedIsStillThereWithItsId() {
        // A key that changed or went away would leave people's exercises without their animation,
        // muscles and energy.
        val shipped = assertNotNull(CatalogTest::class.java.getResource("/shipped-keys.txt")).readText()
            .lines()
            .filter { it.isNotBlank() && !it.startsWith("#") }
        assertTrue(shipped.isNotEmpty())
        for (line in shipped) {
            val parts = line.split(" ")
            val exercise = assertNotNull(byKey[parts.last()], line)
            assertEquals(parts.first().takeIf { parts.size == 2 }?.toLong(), exercise.id, line)
        }
    }

    @Test
    fun onlyTheStartersHaveIdsOneTo75InOrder() {
        // Seed.starterKeys keeps the first of two exercises with the same id, so check each.
        val starters = exercises.takeWhile { it.id != null }
        assertEquals((1L..75L).toList(), starters.map { it.id })
        assertTrue(exercises.drop(starters.size).all { it.id == null })
    }

    @Test
    fun namesAreUniqueWhateverTheirCase() {
        val names = exercises.groupBy { it.name.lowercase() }.filterValues { it.size > 1 }.keys
        assertEquals(emptySet(), names)
    }

    @Test
    fun everyTargetIsAMuscleGroup() {
        // An unknown one would land the exercise outside every group's section.
        for (exercise in exercises) assertNotNull(MuscleGroup.fromStored(exercise.target), exercise.key)
    }

    @Test
    fun howSetsAreLoggedFitsTheirEnergy() {
        for (exercise in exercises) {
            val energy = assertNotNull(ExerciseEnergy.starters[exercise.key], exercise.key)
            if (exercise.key.startsWith("weighted-")) assertTrue(exercise.usesWeight, exercise.key)
            // An assisted machine's help is logged as a weight, over reps.
            if (energy.isAssisted) assertTrue(exercise.usesWeight && !exercise.isIsometric, exercise.key)
            // A hold with weight is a carry, which counts the weight.
            if (exercise.isIsometric && exercise.usesWeight) assertTrue(energy.carryFactor > 0, exercise.key)
            if (!exercise.usesWeight) assertEquals(1.0, energy.loadFactor, exercise.key)
        }
    }

    @Test
    fun theMuscleMapHasEachExerciseOnce() {
        val muscles = ExerciseMuscles.decode(File(System.getProperty("kitae.muscles")).readText())
        val keys = muscles.map.exercises.map { it.key }
        assertEquals(keys.size, keys.toSet().size)
    }

    @Test
    fun renamesAndCorrectionsFitTheLibrary() {
        val names = exercises.map { it.name.lowercase() }.toSet()
        for ((key, formers) in ExerciseLibrary.formerNames) {
            assertNotNull(byKey[key], key)
            // A new exercise with an old name would never arrive where the old one still has it.
            for (former in formers) assertTrue(former.lowercase() !in names, former)
        }
        for ((key, formers) in ExerciseLibrary.formerTargets) {
            val exercise = assertNotNull(byKey[key], key)
            for (former in formers) assertTrue(former != exercise.target, key)
        }
        for ((key, formers) in ExerciseLibrary.formerInstructions) {
            val exercise = assertNotNull(byKey[key], key)
            assertNotNull(exercise.instructions, key)
            for (former in formers) assertTrue(former != exercise.instructions, key)
        }
    }

    @Test
    fun theSeedScriptKeepsTheStartersNewNamesAndGroups() {
        // scripts/make_seed.py writes the starters from Kitae for Android's database again, so a
        // starter renamed or moved here has to be in its NAMES or TARGETS, or a new run undoes it.
        val script = File(System.getProperty("kitae.seedScript")).readText()
        val names = script.pythonDictionary("NAMES")
        val targets = script.pythonDictionary("TARGETS")
        val starters = exercises.filter { it.id != null }.associateBy { it.key }
        for (key in ExerciseLibrary.formerNames.keys.filter { it in starters }) {
            assertEquals(starters.getValue(key).name, names[key], key)
        }
        for (key in ExerciseLibrary.formerTargets.keys.filter { it in starters }) {
            assertEquals(starters.getValue(key).target, targets[key], key)
        }
        for ((key, name) in names) assertEquals(name, starters[key]?.name, key)
        for ((key, target) in targets) assertEquals(target, starters[key]?.target, key)
    }

    /** The string entries of the Python dictionary [name] = { "key": "value", ... } in this script. */
    private fun String.pythonDictionary(name: String): Map<String, String> {
        val body = assertNotNull(Regex("(?m)^$name = \\{(.*?)^\\}", RegexOption.DOT_MATCHES_ALL).find(this), name)
        return Regex("\"([^\"]+)\": \"([^\"]+)\"").findAll(body.groupValues[1])
            .associate { it.groupValues[1] to it.groupValues[2] }
    }
}
