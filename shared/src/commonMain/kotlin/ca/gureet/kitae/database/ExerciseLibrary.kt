// SPDX-License-Identifier: GPL-3.0-or-later

package ca.gureet.kitae.database

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL

/**
 * Kitae's own exercises: the ones a database starts with and the ones later versions bring, as
 * on the iPhone (`ExerciseLibrary.swift`). Each has a library key ([Exercise.libraryKey], like
 * "barbell-bench-press") that never changes, by which Kitae finds its animation, muscles and
 * energy. Exercises people make have none.
 *
 * Which keys a database has been given is kept in Kitae's own table `exercise_library`, outside
 * Room's schema like [BodyTables], so a new version adds the exercises it brings once and never
 * brings back one people deleted. It's laid out as Room would make it for this entity:
 *
 *     @Entity(tableName = "exercise_library")
 *     data class LibraryEntity(@PrimaryKey val key: String)
 */
internal object ExerciseLibrary {
    /**
     * Makes the table if it isn't there yet. Every Kitae database started with the starter
     * exercises, so one without the table has been given those, deleted or not.
     */
    fun create(connection: SQLiteConnection, seed: Seed) {
        if (connection.hasRow("SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = 'exercise_library'")) return
        connection.execSQL("CREATE TABLE IF NOT EXISTS `exercise_library` (`key` TEXT NOT NULL, PRIMARY KEY(`key`))")
        for (exercise in seed.exercises) {
            if (exercise.id != null) {
                connection.execute("INSERT OR IGNORE INTO `exercise_library` (`key`) VALUES (?)", exercise.key)
            }
        }
    }

    /**
     * Adds the library's exercises the database hasn't been given yet, with the next free ids.
     * An exercise people made with the same name becomes Kitae's (it gets the key, and so the
     * animation) instead of being added twice. If people gave one of Kitae's other exercises
     * that name, the new one comes as "Name (2)", so no two exercises share a name. Then gives
     * Kitae's exercises their new names and corrected details ([rename], [correct]).
     */
    fun sync(connection: SQLiteConnection, library: List<Seed.Exercise>) {
        val given = connection.texts("SELECT `key` FROM `exercise_library`").toSet()
        for (exercise in library) {
            if (exercise.key in given) continue
            if (!connection.hasRow("SELECT 1 FROM `exercises` WHERE `libraryKey` = ?", exercise.key)) {
                val sameName = connection.prepare(
                    "SELECT `id`, `libraryKey` FROM `exercises` WHERE `name` = ? COLLATE NOCASE",
                ).use { statement ->
                    statement.bindText(1, exercise.name)
                    if (statement.step()) SameName(statement.getLong(0), !statement.isNull(1)) else null
                }
                when {
                    sameName == null -> exercise.insert(connection)
                    // Someone's own exercise becomes Kitae's.
                    !sameName.hasKey -> connection.execute(
                        "UPDATE `exercises` SET `libraryKey` = ? WHERE `id` = ?",
                        exercise.key,
                        sameName.id,
                    )
                    // One of Kitae's own that people renamed to this name keeps its key and their
                    // name, and this one still comes, with a number after its name.
                    else -> exercise.insert(connection, freeName(connection, exercise.name))
                }
            }
            connection.execute("INSERT OR IGNORE INTO `exercise_library` (`key`) VALUES (?)", exercise.key)
        }
        rename(connection, library)
        correct(connection, library)
    }

    /**
     * Kitae's exercises that have had another name, by library key: the names they had before.
     * Bayesian Curls were called Behind-the-Back Bicep Curls until 1.0 (7) and Android 0.9.4.
     */
    val formerNames: Map<String, List<String>> = mapOf(
        "behind-the-back-cable-curls" to listOf("Behind-the-Back Bicep Curls"),
    )

    /**
     * Gives Kitae's renamed exercises their new names, where they still have a former one. One
     * people renamed keeps their name, and none is renamed to a name another exercise has.
     */
    private fun rename(connection: SQLiteConnection, library: List<Seed.Exercise>) {
        for (exercise in library) {
            for (former in formerNames[exercise.key].orEmpty()) {
                connection.execute(
                    "UPDATE `exercises` SET `name` = ? WHERE `libraryKey` = ? AND `name` = ? " +
                        "AND NOT EXISTS (SELECT 1 FROM `exercises` WHERE `name` = ? COLLATE NOCASE)",
                    exercise.name,
                    exercise.key,
                    former,
                    exercise.name,
                )
            }
        }
    }

    /**
     * Kitae's exercises that were filed under another muscle group, by library key: the groups
     * ([Exercise.target]) they had before. Up to 1.0 (7) and Android 0.9.4, Deadlift was under
     * UpperBack, though it mainly works the glutes and lower back, and Lunges were under Glutes,
     * where every other lunge and split squat is under Quads.
     */
    val formerTargets: Map<String, List<String>> = mapOf(
        "barbell-deadlift" to listOf("UpperBack"),
        "dumbbell-lunges" to listOf("Glutes"),
    )

    /** Kitae's exercises whose instructions were corrected, by library key: the ones they had before. None yet. */
    val formerInstructions: Map<String, List<String>> = emptyMap()

    /**
     * Gives Kitae's exercises their corrected muscle group and instructions, as [rename] does
     * their names: only where the exercise still has a former one, so what people changed
     * themselves stays theirs. Whether an exercise uses weight or is held is never corrected
     * this way, as that would change how the sets already done with it read.
     */
    internal fun correct(
        connection: SQLiteConnection,
        library: List<Seed.Exercise>,
        targets: Map<String, List<String>> = formerTargets,
        instructions: Map<String, List<String>> = formerInstructions,
    ) {
        for (exercise in library) {
            for (former in targets[exercise.key].orEmpty()) {
                connection.execute(
                    "UPDATE `exercises` SET `target` = ? WHERE `libraryKey` = ? AND `target` = ?",
                    exercise.target,
                    exercise.key,
                    former,
                )
            }
            val steps = exercise.instructions ?: continue
            for (former in instructions[exercise.key].orEmpty()) {
                connection.execute(
                    "UPDATE `exercises` SET `instructions` = ? WHERE `libraryKey` = ? AND `instructions` = ?",
                    steps,
                    exercise.key,
                    former,
                )
            }
        }
    }

    /** [name] followed by the first number from 2 that makes a name no exercise has, like "Name (2)". */
    private fun freeName(connection: SQLiteConnection, name: String): String =
        generateSequence(2) { it + 1 }
            .map { "$name ($it)" }
            .first { !connection.hasRow("SELECT 1 FROM `exercises` WHERE `name` = ? COLLATE NOCASE", it) }

    private class SameName(val id: Long, val hasKey: Boolean)
}
