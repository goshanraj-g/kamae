// SPDX-License-Identifier: GPL-3.0-or-later

package ca.gureet.kitae.database

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking

/**
 * Kitae's own exercises: how databases from before library keys get them, and how the exercises
 * a later version brings arrive, as the iPhone's `LibraryTests` check them.
 */
class LibraryTest : DatabaseFileTest() {
    private val seed = bundledSeed

    /** An exercise a later version could bring, made up so it's never one of Kitae's own. */
    private val examplePress = Seed.Exercise(
        key = "example-press",
        name = "Example Press",
        target = "Shoulders",
        isIsometric = false,
        usesWeight = true,
        instructions = "Hold the handle at your shoulder.\nPress it up and forward.",
        formerTargets = listOf("Chest"),
        formerInstructions = listOf("Hold the handle.\nPress it."),
    )

    /** The seed of a later version that brings [examplePress]. */
    private val laterSeed = Seed(seed.exercises + examplePress, seed.plans)

    /** [examplePress] as an earlier version brought it: filed under Chest, with other instructions. */
    private val earlierPress = Seed.Exercise(
        key = "example-press",
        name = "Example Press",
        target = "Chest",
        isIsometric = false,
        usesWeight = true,
        instructions = "Hold the handle.\nPress it.",
    )

    /** Corrects the database file's exercises as opening it with [laterSeed] does. */
    private fun correct() {
        BundledSQLiteDriver().open(file.toString()).use { connection ->
            ExerciseLibrary.correct(connection, laterSeed.exercises)
        }
    }

    /** The target and instructions of the exercise named [name]. */
    private suspend fun KitaeDatabase.details(name: String): Pair<String, String?> =
        rows("SELECT target, instructions FROM exercises WHERE name = '$name'") {
            it.getText(0) to (if (it.isNull(1)) null else it.getText(1))
        }.single()

    @Test
    fun aVersion8DatabaseIsBroughtUpToDate() = runBlocking {
        makeDatabase(version = 8) { connection ->
            // Leg Press was deleted, Curls renamed, and someone made an exercise of their own.
            connection.execSQL("DELETE FROM exercises WHERE id = 12")
            connection.execSQL("UPDATE exercises SET name = 'Dumbbell Curls' WHERE id = 1")
            connection.execSQL("INSERT INTO exercises (name, target, isIsometric) VALUES ('Example Press', 'Shoulders', 0)")
        }
        val database = open()
        assertEquals(10, database.number("PRAGMA user_version"))
        assertEquals(VERSION_10_HASH, database.texts("SELECT identity_hash FROM room_master_table WHERE id = 42").single())
        assertEquals(1, database.number("SELECT COUNT(*) FROM sqlite_master WHERE name = 'index_exercises_libraryKey'"))
        // Curls keeps its key, Leg Press stays deleted, and the library's later exercises arrive.
        val keys = database.keys()
        assertEquals("dumbbell-curls", keys[1])
        assertEquals(null, keys[12])
        assertEquals(seed.exercises.size - 1, keys.size)
        assertEquals(seed.weightlessKeys.size.toLong(), database.number("SELECT COUNT(*) FROM exercises WHERE usesWeight = 0"))
        assertEquals(seed.exercises.size.toLong(), database.number("SELECT COUNT(*) FROM exercises"))
        assertEquals(seed.exercises.size.toLong(), database.number("SELECT COUNT(*) FROM exercise_library"))
        // The exercise people made stays theirs.
        assertEquals(
            1,
            database.number("SELECT COUNT(*) FROM exercises WHERE name = 'Example Press' AND libraryKey IS NULL"),
        )
        database.close()

        // Opening it again changes nothing.
        val again = open()
        assertEquals(keys, again.keys())
        assertEquals(seed.exercises.size.toLong(), again.number("SELECT COUNT(*) FROM exercises"))
        again.close()
    }

    @Test
    fun aVersion9DatabaseLearnsWhichExercisesUseWeight() = runBlocking {
        makeDatabase(version = 9) { connection ->
            // Leg raises done with the 20 kg of Kitae for Android's starter plan, and someone's
            // own exercise.
            connection.execSQL("INSERT INTO sessions (date, isFinished) VALUES (20000, 1)")
            connection.execSQL(
                "INSERT INTO sets (reps, weight, type, `order`, sessionId, exerciseId, rir) " +
                    "VALUES (12, 20, 'Standard', 0, last_insert_rowid(), 20, 2)",
            )
            connection.execSQL("INSERT INTO exercises (name, target, isIsometric) VALUES ('Weighted Dips', 'Triceps', 0)")
        }
        val database = open()
        assertEquals(10, database.number("PRAGMA user_version"))
        assertEquals(VERSION_10_HASH, database.texts("SELECT identity_hash FROM room_master_table WHERE id = 42").single())
        assertEquals(seed.weightlessKeys, database.weightless())
        assertEquals(1, database.number("SELECT COUNT(*) FROM exercises WHERE name = 'Weighted Dips' AND usesWeight = 1"))
        // The set keeps its 20 kg, which Kitae leaves out while leg raises don't use weight.
        assertEquals(1, database.number("SELECT COUNT(*) FROM sets WHERE exerciseId = 20 AND weight = 20"))
        database.close()
    }

    @Test
    fun exercisesALaterVersionBringsArriveOnce() = runBlocking {
        open().close()
        val database = open(laterSeed)
        val (id, name, steps) = database.rows("SELECT id, name, instructions FROM exercises WHERE libraryKey = 'example-press'") {
            Triple(it.getLong(0), it.getText(1), it.getText(2).lines().size)
        }.single()
        assertEquals(seed.exercises.size + 1L, id)
        assertEquals("Example Press", name)
        assertEquals(2, steps)
        // Once deleted, it doesn't come back.
        database.change("DELETE FROM exercises WHERE id = $id")
        database.close()
        val again = open(laterSeed)
        assertEquals(0, again.number("SELECT COUNT(*) FROM exercises WHERE name = 'Example Press'"))
        again.close()
    }

    @Test
    fun anExerciseWithItsNameBecomesKitaes() = runBlocking {
        val database = open()
        database.change("INSERT INTO exercises (name, target, isIsometric) VALUES ('example press', 'Shoulders', 0)")
        database.close()
        val again = open(laterSeed)
        assertEquals(
            listOf("example press"),
            again.texts("SELECT name FROM exercises WHERE libraryKey = 'example-press'"),
        )
        assertEquals(seed.exercises.size + 1L, again.number("SELECT COUNT(*) FROM exercises"))
        again.close()
    }

    @Test
    fun anExercisePeopleGaveItsNameKeepsItAndItComesNumbered() = runBlocking {
        val database = open()
        // Someone renamed Curls to the name a later version gives a new exercise, and made an
        // "Example Press (2)" of their own.
        database.change("UPDATE exercises SET name = 'Example Press' WHERE libraryKey = 'dumbbell-curls'")
        database.change("INSERT INTO exercises (name, target, isIsometric) VALUES ('example press (2)', 'Shoulders', 0)")
        database.close()
        val again = open(laterSeed)
        assertEquals(listOf("Example Press"), again.texts("SELECT name FROM exercises WHERE libraryKey = 'dumbbell-curls'"))
        assertEquals(listOf("Example Press (3)"), again.texts("SELECT name FROM exercises WHERE libraryKey = 'example-press'"))
        assertEquals(1, again.number("SELECT COUNT(*) FROM exercises WHERE name = 'example press (2)' AND libraryKey IS NULL"))
        assertEquals(seed.exercises.size + 2L, again.number("SELECT COUNT(*) FROM exercises"))
        again.close()

        // Opening it again changes nothing.
        val third = open(laterSeed)
        assertEquals(seed.exercises.size + 2L, third.number("SELECT COUNT(*) FROM exercises"))
        third.close()
    }

    @Test
    fun renamedExercisesTakeTheirNewNames() = runBlocking {
        val database = open()
        // A database from before the rename, and an exercise someone renamed themselves.
        database.change("UPDATE exercises SET name = 'Behind-the-Back Bicep Curls' WHERE libraryKey = 'behind-the-back-cable-curls'")
        database.change("UPDATE exercises SET name = 'My Curls' WHERE libraryKey = 'dumbbell-curls'")
        database.close()
        val again = open()
        assertEquals(
            listOf("Bayesian Curls"),
            again.texts("SELECT name FROM exercises WHERE libraryKey = 'behind-the-back-cable-curls'"),
        )
        assertEquals(listOf("My Curls"), again.texts("SELECT name FROM exercises WHERE libraryKey = 'dumbbell-curls'"))
        // Someone's own name stays theirs, even a former one.
        again.change("UPDATE exercises SET name = 'Cable Curls Behind' WHERE libraryKey = 'behind-the-back-cable-curls'")
        again.close()
        val third = open()
        assertEquals(
            listOf("Cable Curls Behind"),
            third.texts("SELECT name FROM exercises WHERE libraryKey = 'behind-the-back-cable-curls'"),
        )
        third.close()
    }

    @Test
    fun aRenameDoesNotTakeAnotherExercisesName() = runBlocking {
        val database = open()
        database.change("UPDATE exercises SET name = 'Behind-the-Back Bicep Curls' WHERE libraryKey = 'behind-the-back-cable-curls'")
        database.change("INSERT INTO exercises (name, target, isIsometric) VALUES ('bayesian curls', 'Biceps', 0)")
        database.close()
        val again = open()
        assertEquals(
            listOf("Behind-the-Back Bicep Curls"),
            again.texts("SELECT name FROM exercises WHERE libraryKey = 'behind-the-back-cable-curls'"),
        )
        again.close()
    }

    @Test
    fun correctedDetailsReachExercisesThatStillHaveTheFormerOnes() = runBlocking {
        // Room opens lazily, so read from it once to have the earlier version make the file.
        val earlier = open(Seed(seed.exercises + earlierPress, seed.plans))
        assertEquals("Chest" to earlierPress.instructions, earlier.details("Example Press"))
        earlier.close()
        correct()
        val database = open(laterSeed)
        assertEquals("Shoulders" to examplePress.instructions, database.details("Example Press"))
        database.close()

        // Correcting again changes nothing.
        correct()
        val again = open(laterSeed)
        assertEquals("Shoulders" to examplePress.instructions, again.details("Example Press"))
        assertEquals(seed.exercises.size + 1L, again.number("SELECT COUNT(*) FROM exercises"))
        again.close()
    }

    @Test
    fun detailsPeopleChangedStayTheirs() = runBlocking {
        val database = open(Seed(seed.exercises + earlierPress, seed.plans))
        // They gave it their own instructions, but left its muscle group as it was.
        database.change("UPDATE exercises SET instructions = 'My own steps' WHERE libraryKey = 'example-press'")
        database.close()
        correct()
        val again = open(laterSeed)
        assertEquals("Shoulders" to "My own steps", again.details("Example Press"))
        // Then they filed it under another group.
        again.change("UPDATE exercises SET target = 'Triceps' WHERE libraryKey = 'example-press'")
        again.close()
        correct()
        val third = open(laterSeed)
        assertEquals("Triceps" to "My own steps", third.details("Example Press"))
        third.close()
    }

    @Test
    fun correctionsLeavePeoplesOwnAndOtherExercisesAlone() = runBlocking {
        val database = open(Seed(seed.exercises + earlierPress, seed.plans))
        database.change(
            "INSERT INTO exercises (name, target, isIsometric, instructions) " +
                "VALUES ('My Press', 'Chest', 0, 'Hold the handle.' || char(10) || 'Press it.')",
        )
        val bench = database.details("Bench Press")
        database.close()
        correct()
        val again = open(laterSeed)
        assertEquals("Chest" to "Hold the handle.\nPress it.", again.details("My Press"))
        assertEquals(bench, again.details("Bench Press"))
        assertEquals("Shoulders" to examplePress.instructions, again.details("Example Press"))
        again.close()
    }

    @Test
    fun deadliftAndLungesMoveToTheirMuscleGroups() = runBlocking {
        val database = open()
        assertEquals("Glutes", database.details("Deadlift").first)
        assertEquals("Quads", database.details("Lunges").first)
        // A database from before the move, where someone filed Lunges under Hamstrings themselves.
        database.change("UPDATE exercises SET target = 'UpperBack' WHERE libraryKey = 'barbell-deadlift'")
        database.change("UPDATE exercises SET target = 'Hamstrings' WHERE libraryKey = 'dumbbell-lunges'")
        database.close()
        val again = open()
        assertEquals("Glutes", again.details("Deadlift").first)
        assertEquals("Hamstrings", again.details("Lunges").first)
        again.close()
    }

    @Test
    fun movedAndRewrittenExercisesReachDatabasesThatStillHaveTheFormerDetails() = runBlocking {
        val database = open()
        val abductions = seed.exercises.single { it.key == "machine-hip-abductions" }
        val wristCurls = seed.exercises.single { it.key == "dumbbell-wrist-curls" }
        val squats = seed.exercises.single { it.key == "barbell-back-squats" }
        assertEquals("Abductors" to abductions.instructions, database.detailsOf(abductions.key))
        assertEquals("Forearms", database.detailsOf(wristCurls.key).first)
        // A database from before: a starter and a later exercise under their former groups, with
        // their former instructions, and Squats with instructions someone wrote themselves.
        database.change(
            "UPDATE exercises SET target = 'Glutes', instructions = '${abductions.formerInstructions.single().sql}' " +
                "WHERE libraryKey = '${abductions.key}'",
        )
        database.change(
            "UPDATE exercises SET target = 'Biceps', instructions = '${wristCurls.formerInstructions.single().sql}' " +
                "WHERE libraryKey = '${wristCurls.key}'",
        )
        database.change("UPDATE exercises SET instructions = 'My squats' WHERE libraryKey = '${squats.key}'")
        database.close()
        val again = open()
        assertEquals("Abductors" to abductions.instructions, again.detailsOf(abductions.key))
        assertEquals("Forearms" to wristCurls.instructions, again.detailsOf(wristCurls.key))
        assertEquals("Quads" to "My squats", again.detailsOf(squats.key))
        // Filed somewhere else by hand, it stays there.
        again.change("UPDATE exercises SET target = 'Core' WHERE libraryKey = '${abductions.key}'")
        again.close()
        val third = open()
        assertEquals("Core", third.detailsOf(abductions.key).first)
        third.close()
    }

    /** The target and instructions of the exercise with the library key [key]. */
    private suspend fun KitaeDatabase.detailsOf(key: String): Pair<String, String?> =
        rows("SELECT target, instructions FROM exercises WHERE libraryKey = '$key'") {
            it.getText(0) to (if (it.isNull(1)) null else it.getText(1))
        }.single()

    /** Text as it goes between quotes in SQL. */
    private val String.sql: String
        get() = replace("'", "''")

    private companion object {
        const val VERSION_10_HASH = "a8dd8c0661148678f11cce771546f37e"
    }
}
