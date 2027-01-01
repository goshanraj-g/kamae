// SPDX-License-Identifier: GPL-3.0-or-later

package ca.gureet.kitae.database

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.measureTime

/**
 * Searching exercises in the picker, as both phones do it (`ExerciseGroups.swift`, `Pages.kt`),
 * with exercises and other names made up here so the tests don't depend on `Seed.json`.
 */
class ExerciseSearchTest {
    /** Some of Kitae's exercises, with their names and keys as in `Seed.json`, and two of someone's own. */
    private val entries = listOf(
        SearchEntry(1, "Curls", "dumbbell-curls"),
        SearchEntry(2, "Hammer Curls", "hammer-curls"),
        SearchEntry(3, "Cable Curls", "cable-curls"),
        SearchEntry(4, "Incline Bicep Curls", "incline-dumbbell-curls"),
        SearchEntry(5, "Tricep Push Down", "tricep-pushdowns"),
        SearchEntry(6, "Single-Arm Cable Pushdowns", "single-arm-cable-pushdowns"),
        SearchEntry(7, "Skull-Crushers", "ez-bar-skull-crushers"),
        SearchEntry(8, "Dumbbell Skull-Crushers", "dumbbell-skull-crushers"),
        SearchEntry(9, "Bench Press", "barbell-bench-press"),
        SearchEntry(10, "Incline Bench", "barbell-incline-bench-press"),
        SearchEntry(11, "Dumbbell Bench Press", "dumbbell-bench-press"),
        SearchEntry(12, "Incline Dumbbell Press", "incline-dumbbell-press"),
        SearchEntry(13, "Incline Dumbbell Flyes", "incline-dumbbell-flyes"),
        SearchEntry(14, "Close-Grip Bench Press", "close-grip-bench-press"),
        SearchEntry(15, "Chest Fly", "dumbbell-flyes"),
        SearchEntry(16, "Pec Dec", "pec-deck"),
        SearchEntry(17, "Reverse Pec Deck", "reverse-pec-deck"),
        SearchEntry(18, "Rear Delt Flyes", "dumbbell-rear-delt-flyes"),
        SearchEntry(19, "Overhead Press", "barbell-overhead-press"),
        SearchEntry(20, "Shoulder Press", "dumbbell-shoulder-press"),
        SearchEntry(21, "Lat Pull-down", "lat-pulldowns"),
        SearchEntry(22, "Close-Grip Lat Pull-down", "close-grip-lat-pulldowns"),
        SearchEntry(23, "Straight-Arm Pulldowns", "straight-arm-pulldowns"),
        SearchEntry(24, "Pull-ups", "pull-ups"),
        SearchEntry(25, "Deadlift", "barbell-deadlift"),
        SearchEntry(26, "Romanian Deadlift", "barbell-romanian-deadlift"),
        SearchEntry(27, "Dumbbell Romanian Deadlift", "dumbbell-romanian-deadlift"),
        SearchEntry(28, "Single-Leg Romanian Deadlift", "dumbbell-single-leg-romanian-deadlift"),
        SearchEntry(29, "Bulgarian Split Squats", "dumbbell-bulgarian-split-squats"),
        SearchEntry(30, "Split Squats", "dumbbell-split-squats"),
        SearchEntry(31, "Squats", "barbell-back-squats"),
        SearchEntry(32, "Farmer's Carry", "dumbbell-farmers-carry"),
        SearchEntry(33, "Bicycle Crunches", "bicycle-crunches"),
        SearchEntry(34, "Kettlebell Swings", "kettlebell-swings"),
        SearchEntry(35, "Smith Machine Bench Press", "smith-machine-bench-press"),
        SearchEntry(36, "EZ-Bar Curls", "ez-bar-curls"),
        SearchEntry(37, "Bodyweight Squats", "bodyweight-squats"),
        SearchEntry(100, "Romanian Deadlift (Deficit)", null),
        SearchEntry(101, "Café Walk", null),
    )

    /** Other names, as `Seed.json` gives them, by library key. */
    private val aliases = mapOf(
        "barbell-romanian-deadlift" to listOf("rdl", "romanian dl"),
        "dumbbell-romanian-deadlift" to listOf("db rdl"),
        "dumbbell-single-leg-romanian-deadlift" to listOf("sl rdl", "single leg rdl"),
        "incline-dumbbell-press" to listOf("incline db press", "db incline bench"),
        "incline-dumbbell-flyes" to listOf("incline db fly"),
        "barbell-overhead-press" to listOf("ohp", "military press"),
        "pec-deck" to listOf("pec deck", "chest fly machine"),
        "reverse-pec-deck" to listOf("rear delt machine", "reverse fly machine"),
        "tricep-pushdowns" to listOf("tricep pushdown", "cable pushdown"),
        "dumbbell-bulgarian-split-squats" to listOf("bss"),
    )

    private val search = ExerciseSearch(aliases)

    private fun names(ids: List<Long>): List<String> = ids.map { id -> entries.single { it.id == id }.name }

    private fun ranked(query: String, recentIds: List<Long> = emptyList()): List<String> =
        names(search.rank(entries, query, recentIds))

    private fun first(query: String): String? = ranked(query).firstOrNull()

    @Test
    fun theContractsExamplesHold() {
        assertEquals("Romanian Deadlift", first("rdl"))
        assertEquals("Incline Dumbbell Press", first("db incline"))
        assertEquals("Overhead Press", first("ohp"))
        assertEquals("Lat Pull-down", first("lat pulldown"))
        assertEquals("Skull-Crushers", first("skullcrusher"))
        assertEquals("Pec Dec", first("pec dec"))
        assertEquals("Reverse Pec Deck", first("rear delt machine"))
        assertEquals("Bulgarian Split Squats", first("bulgarian"))
        assertEquals("Tricep Push Down", first("tri push"))
        assertEquals("Dumbbell Bench Press", first("db bench"))
        assertEquals("Incline Bench", first("bench incline"))
    }

    @Test
    fun aBlankQueryMatchesNothing() {
        assertEquals(emptyList(), search.rank(entries, ""))
        assertEquals(emptyList(), search.rank(entries, "   "))
        assertEquals(emptyList(), search.rank(entries, " - / "))
        assertEquals(emptyList(), search.suggestions(entries, ""))
    }

    @Test
    fun otherNamesFindOnlyKitaesExercises() {
        // Someone's own exercise is found by its name, but not by the other names of Kitae's.
        assertEquals(listOf("Romanian Deadlift (Deficit)"), ranked("deficit"))
        assertTrue("Romanian Deadlift (Deficit)" !in ranked("rdl"))
        assertEquals(listOf("Romanian Deadlift", "Dumbbell Romanian Deadlift", "Single-Leg Romanian Deadlift"), ranked("rdl"))
        // Other names given for someone's own exercise by a key it doesn't have change nothing.
        val own = listOf(SearchEntry(1, "Garage Press", null))
        assertEquals(emptyList(), ExerciseSearch(mapOf("garage-press" to listOf("gp"))).rank(own, "gp"))
    }

    @Test
    fun wordsCanComeInAnyOrder() {
        assertEquals("Bench Press", first("press bench"))
        assertEquals("Romanian Deadlift", first("deadlift romanian"))
        assertEquals("Bulgarian Split Squats", first("squat split bulg"))
        // In the name's order from its start ranks higher.
        assertEquals(listOf("Split Squats", "Bulgarian Split Squats"), ranked("split squat"))
    }

    @Test
    fun pluralsAndSingularsMatch() {
        assertEquals("Chest Fly", first("chest flyes"))
        assertEquals("Chest Fly", first("chest flys"))
        assertEquals("Deadlift", first("deadlifts"))
        assertTrue("Bench Press" in ranked("bench presses"))
        assertEquals("Squats", first("squat"))
    }

    @Test
    fun hyphensSpacesAndRunTogetherWordsMatch() {
        for (query in listOf("lat pulldown", "lat pull down", "lat-pull-down", "latpulldown")) {
            assertEquals("Lat Pull-down", names(ExerciseSearch.none.rank(entries, query)).firstOrNull(), query)
        }
        for (query in listOf("pullup", "pull up", "pull-ups", "Pull-Ups")) {
            assertEquals("Pull-ups", first(query), query)
        }
        assertTrue("Straight-Arm Pulldowns" in ranked("pull down"))
        assertEquals("Skull-Crushers", first("skull crushers"))
        assertEquals("Farmer's Carry", first("farmers carry"))
    }

    @Test
    fun shortFormsStandForTheirWords() {
        assertEquals("EZ-Bar Curls", first("ez curl"))
        assertEquals("Kettlebell Swings", first("kb swing"))
        assertEquals("Smith Machine Bench Press", first("sm bench"))
        assertEquals("Bodyweight Squats", first("bw squat"))
        assertEquals("Incline Bicep Curls", first("bi curl"))
        // A short form still matches as it's written too.
        assertTrue("Bicycle Crunches" in ranked("bi"))
    }

    @Test
    fun accentsAndCaseDontMatter() {
        assertEquals("Café Walk", first("cafe walk"))
        assertEquals("Café Walk", first("CAFÉ"))
        assertEquals("Romanian Deadlift", first("ROMANIAN deadlift"))
    }

    @Test
    fun aTypoStillFindsTheExercise() {
        assertEquals("Romanian Deadlift", first("romainan"))
        assertEquals("Romanian Deadlift", first("romainan deadlift"))
        assertEquals("Bulgarian Split Squats", first("bulgarain"))
        // A typo is the last resort: an exercise whose words match comes before any with a typo.
        assertEquals("Shoulder Press", first("shoulder"))
    }

    @Test
    fun recentExercisesBreakTies() {
        // Both match "curl" as well as each other; the shorter name comes first, unless the other was done recently.
        val both = setOf("Cable Curls", "Hammer Curls")
        assertEquals(listOf("Cable Curls", "Hammer Curls"), ranked("curl").filter { it in both })
        assertEquals(listOf("Hammer Curls", "Cable Curls"), ranked("curl", recentIds = listOf(2)).filter { it in both })
        // But not a better match: Curls is the whole name.
        assertEquals("Curls", ranked("curls", recentIds = listOf(2, 3)).first())
    }

    @Test
    fun suggestionsForAQueryThatFindsNothing() {
        assertEquals(emptyList(), search.rank(entries, "dedlfit"))
        assertEquals(
            listOf("Deadlift", "Romanian Deadlift", "Dumbbell Romanian Deadlift"),
            names(search.suggestions(entries, "dedlfit")),
        )
        assertEquals(listOf("Deadlift"), names(search.suggestions(entries, "dedlfit", limit = 1)))
        // None when search finds something, or nothing is close.
        assertEquals(emptyList(), search.suggestions(entries, "rdl"))
        assertEquals(emptyList(), search.suggestions(entries, "zzzzqqq"))
    }

    @Test
    fun searchIsQuick() {
        val many = (0 until 300).map { index ->
            val entry = entries[index % entries.size]
            SearchEntry(index.toLong(), "${entry.name} $index", entry.libraryKey)
        }
        val queries = listOf("rdl", "db incline", "lat pulldown", "skullcrusher", "romainan", "dedlfit", "tri push", "bench")
        // Once first, so the JVM has compiled it before it's timed.
        for (query in queries) search.rank(many, query)
        val time = measureTime {
            for (index in 0 until 1000) {
                val query = queries[index % queries.size]
                search.rank(many, query)
            }
        }
        assertTrue(time < 10.seconds, "1000 searches of 300 exercises took $time")
    }
}
