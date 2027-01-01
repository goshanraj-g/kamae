// SPDX-License-Identifier: GPL-3.0-or-later

package ca.gureet.kitae.database

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * The other names `Seed.json` gives Kitae's exercises (`"aliases"`), which search matches as well
 * as the name. Each must be a real other name: not blank, not the exercise's own name again, and
 * never another exercise's name, or searching for that exercise would find this one too.
 */
class SeedAliasesTest {
    /** Each exercise in the seed: its key, name and aliases, read from the file as it is. */
    private val exercises: List<Triple<String, String, List<String>>> =
        Json.parseToJsonElement(File(System.getProperty("kitae.seed")).readText())
            .jsonObject.getValue("exercises").jsonArray
            .map { element ->
                val exercise: JsonObject = element.jsonObject
                Triple(
                    exercise.getValue("key").jsonPrimitive.content,
                    exercise.getValue("name").jsonPrimitive.content,
                    exercise["aliases"]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty(),
                )
            }

    /**
     * A name as search compares it, near enough: lowercase, with hyphens, apostrophes and other
     * punctuation as spaces, so "Skull-Crushers" and "skull crushers" count as the same name.
     */
    private fun folded(name: String): String =
        name.lowercase().map { if (it.isLetterOrDigit()) it else ' ' }.joinToString("").split(' ')
            .filter { it.isNotEmpty() }.joinToString(" ")

    @Test
    fun someExercisesHaveAliases() {
        assertTrue(exercises.count { it.third.isNotEmpty() } >= 50)
    }

    @Test
    fun everyAliasIsWrittenCleanly() {
        for ((key, _, aliases) in exercises) {
            for (alias in aliases) {
                assertTrue(alias.isNotBlank(), "$key has a blank alias")
                assertTrue(alias == alias.trim(), "$key: \"$alias\" has spaces at an end")
            }
        }
    }

    @Test
    fun anExercisesAliasesDifferFromEachOtherAndItsName() {
        for ((key, name, aliases) in exercises) {
            val seen = mutableSetOf(folded(name))
            for (alias in aliases) {
                assertTrue(seen.add(folded(alias)), "$key: \"$alias\" repeats its name or another of its aliases")
            }
        }
    }

    @Test
    fun noAliasIsAnotherExercisesName() {
        val names = exercises.associate { folded(it.second) to it.first }
        for ((key, _, aliases) in exercises) {
            for (alias in aliases) {
                val owner = names[folded(alias)]
                assertTrue(owner == null || owner == key, "$key: \"$alias\" is the name of $owner")
            }
        }
    }

    @Test
    fun noAliasBelongsToTwoExercises() {
        val owners = mutableMapOf<String, String>()
        for ((key, _, aliases) in exercises) {
            for (alias in aliases) {
                val other = owners.put(folded(alias), key)
                assertTrue(other == null || other == key, "\"$alias\" is an alias of both $other and $key")
            }
        }
    }
}
