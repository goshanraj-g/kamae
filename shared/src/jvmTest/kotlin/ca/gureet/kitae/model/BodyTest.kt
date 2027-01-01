// SPDX-License-Identifier: GPL-3.0-or-later

package ca.gureet.kitae.model

import ca.gureet.kitae.database.DatabaseFileTest
import ca.gureet.kitae.database.Workout
import ca.gureet.kitae.database.WorkoutSummary
import ca.gureet.kitae.database.number
import ca.gureet.kitae.database.rows
import ca.gureet.kitae.database.texts
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/** Weigh-ins, the profile and the week's workouts, as the iPhone's `BodyTests` check them. */
class BodyTest : DatabaseFileTest() {
    private fun near(expected: Double, actual: Double?) = assertTrue(actual != null && abs(expected - actual) < 1e-9, "$actual isn't $expected")

    @Test
    fun theBodyTablesLeaveRoomsVersionAlone() = runBlocking {
        val database = open()
        assertEquals(10L, database.number("PRAGMA user_version"))
        assertEquals(listOf("a8dd8c0661148678f11cce771546f37e"), database.texts("SELECT identity_hash FROM room_master_table WHERE id = 42"))
        assertEquals(
            listOf("body_measurements", "body_profile"),
            database.texts("SELECT name FROM sqlite_master WHERE type = 'table' AND name LIKE 'body_%' ORDER BY name"),
        )
        database.close()
    }

    @Test
    fun aDayHasOneWeighIn() = runBlocking {
        val database = open()
        val body = database.body
        // Someone following the log sees each change, once it's saved.
        val latest = MutableStateFlow<BodyLog?>(null)
        val watching = launch(Dispatchers.Default) { body.observeLog().collect { latest.value = it } }
        suspend fun follows(dates: List<Long>) = withTimeout(5_000) { latest.first { it?.entries?.map { entry -> entry.date } == dates } }
        follows(emptyList())
        body.save(100, 80.0, null)
        body.save(100, 79.5, 18.0)
        body.save(98, 81.0, null)
        var log = body.log()
        assertEquals(listOf(98L, 100L), log.entries.map { it.date })
        assertEquals(79.5, log.entries.last().weightKg)
        assertEquals(18.0, log.entries.last().bodyFatPercent)
        follows(listOf(98L, 100L))

        // Moving a weigh-in to another day takes it off its old day.
        body.save(99, 81.0, null, replacingId = log.entries.first().id)
        log = body.log()
        assertEquals(listOf(99L, 100L), log.entries.map { it.date })

        // Without a weight or body fat, the day has nothing.
        body.save(100, null, null)
        assertEquals(listOf(99L), body.log().entries.map { it.date })
        body.delete(body.log().entries.single().id)
        assertTrue(body.log().entries.isEmpty())
        follows(emptyList())
        watching.cancel()
        database.close()
    }

    @Test
    fun theProfileIsSavedAsAndroidWouldReadIt() = runBlocking {
        val database = open()
        val profile = BodyProfile(heightCm = 178.0, birthDate = 9630, sex = Sex.Female, activityLevel = ActivityLevel.ModeratelyActive)
        database.body.save(profile)
        assertEquals(profile, database.body.log().profile)
        val row = database.rows("SELECT id, sex, activityLevel FROM body_profile") { Triple(it.getLong(0), it.getText(1), it.getText(2)) }
        assertEquals(listOf(Triple(1L, "Female", "ModeratelyActive")), row)
        database.close()
    }

    @Test
    fun aBackupFromAndroidGetsKitaesOwnTables() = runBlocking {
        // Room's tables only, as Kitae for Android makes them.
        makeDatabase(10)
        val database = open()
        assertTrue(database.body.log().isEmpty)
        database.body.save(101, 79.0, null)
        assertEquals(1, database.body.log().entries.size)
        database.notes.save(21, "Seat on 4")
        assertEquals(mapOf(21L to "Seat on 4"), database.notes.all())
        database.close()
    }

    @Test
    fun aDayUsesTheLastWeightBeforeIt() {
        val log = BodyLog(
            entries = listOf(
                BodyEntry(id = 1, date = 10, weightKg = 80.0, bodyFatPercent = 20.0),
                BodyEntry(id = 2, date = 20, weightKg = null, bodyFatPercent = 19.0),
                BodyEntry(id = 3, date = 30, weightKg = 78.0, bodyFatPercent = null),
            ),
        )
        assertEquals(80.0, log.weightKg(5))
        assertEquals(80.0, log.weightKg(25))
        assertEquals(78.0, log.weightKg(30))
        assertEquals(19.0, log.bodyFatPercent(25))
        assertEquals(3L, log.latestWeight?.id)
        assertEquals(64.0, log.entries[0].leanKg)
        assertNull(BodyLog().weightKg(10))
    }

    @Test
    fun ageCountsWholeYears() {
        val profile = BodyProfile(birthDate = 9630) // 14 May 1996
        assertEquals(29, profile.age(9630L + 365 * 30 + 6)) // 7 May 2026
        assertEquals(30, profile.age(9630L + 365 * 30 + 8)) // 15 May 2026
    }

    private fun workout(minutes: Int?, sets: Int, date: Long = 100, id: Long = 1) = WorkoutSummary(
        workout = Workout(
            date = date,
            planId = null,
            dayId = null,
            startedAt = if (minutes == null) null else 0,
            finishedAt = minutes?.let { it * 60_000L },
            id = id,
        ),
        dayName = "Legs",
        setCount = sets,
        doneCount = sets,
    )

    @Test
    fun theWeekAddsUpItsWorkouts() {
        val first = workout(60, 1)
        val second = workout(30, 1, id = 2)
        // Skipped, with no set done, and without its times, from older Android data.
        val skipped = workout(20, 0, id = 3)
        val untimed = workout(null, 1, id = 4)
        val totals = workoutTotals(listOf(first, second, skipped, untimed))
        assertEquals(3, totals.workouts)
        assertEquals(90, totals.minutes)
        assertEquals(WorkoutTotals(), workoutTotals(emptyList()))
    }

    @Test
    fun weeksStartOnThePhonesFirstDay() {
        // 1 January 1970 was a Thursday.
        assertEquals(-4L, startOfWeek(0, firstWeekday = 1)) // Sunday
        assertEquals(-3L, startOfWeek(0, firstWeekday = 2)) // Monday
        assertEquals(3L, startOfWeek(3, firstWeekday = 1)) // Sunday 4 January
    }

    @Test
    fun bodyWeightsAndPercentagesAreShownToATenth() {
        val kilograms = WeightFormatter(WeightUnit.Kilograms, DecimalStyle.Point)
        assertEquals("78.4 kg", kilograms.body(78.44))
        assertEquals("18%", kilograms.percent(18.0))
        assertEquals("18.3%", kilograms.percent(18.25))
        assertEquals("176,4 lb", WeightFormatter(WeightUnit.Pounds, DecimalStyle.Comma).body(80.0))
        assertEquals("5 ft 11 in", HeightFormatter(WeightUnit.Pounds).string(180.0))
        assertEquals("180 cm", HeightFormatter(WeightUnit.Kilograms).string(179.6))
        assertEquals(Pair(5, 11), HeightFormatter.feetAndInches(180.0))
        near(180.34, HeightFormatter.centimetres(5, 11.0))
    }
}
