// SPDX-License-Identifier: GPL-3.0-or-later

package ca.gureet.kitae.database

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Set types and warm-ups first, as the iPhone's `WarmupOrderTests` check them. */
class SetsTest {
    private data class Item(val slot: Int, val isWarmup: Boolean)

    @Test
    fun warmupsMoveToTheFront() {
        val sets = listOf(Item(0, false), Item(1, true), Item(2, false), Item(3, true))
        val moves = warmupsFirst(sets, { it.slot }, { it.isWarmup })
        assertEquals(listOf(1, 3, 0, 2), moves.map { it.first.slot })
        assertEquals(listOf(0, 1, 2, 3), moves.map { it.second })
    }

    @Test
    fun nothingMovesWhenWarmupsAreFirst() {
        val sets = listOf(Item(4, true), Item(7, false), Item(9, false))
        assertTrue(warmupsFirst(sets, { it.slot }, { it.isWarmup }).isEmpty())
    }

    @Test
    fun allRemainingReachesTheUndoneSetsOfTheSameTypeAfterIt() {
        data class Row(val name: String, val type: SetType, val isDone: Boolean = false)
        val sets = listOf(
            Row("w1", SetType.Warmup),
            Row("s1", SetType.Standard, isDone = true),
            Row("s2", SetType.Standard),
            Row("s3", SetType.Standard, isDone = true),
            Row("d1", SetType.Drop),
            Row("s4", SetType.Standard),
        )
        val remaining = { index: Int -> remainingOfType(sets, index, { it.type }, { it.isDone }).map { it.name } }
        // From a done set too, but never to done sets, other types, or sets before it.
        assertEquals(listOf("s2", "s4"), remaining(1))
        assertEquals(listOf("s4"), remaining(2))
        assertEquals(emptyList(), remaining(4))
        assertEquals(emptyList(), remaining(5))
        // A warm-up's weight carries to none.
        assertEquals(emptyList(), remaining(0))
        assertEquals(emptyList(), remaining(-1))
    }

    @Test
    fun unknownTypesReadAsStandard() {
        assertEquals(SetType.RestPause, SetType.fromStored("RestPause"))
        assertEquals(SetType.Standard, SetType.fromStored("Cluster"))
    }

    @Test
    fun setsAreNamedByTypeAndCountedByType() {
        val types = listOf(SetType.Warmup, SetType.Warmup, SetType.Standard, SetType.Standard, SetType.Failure, SetType.Drop, SetType.RestPause)
        assertEquals(
            listOf("Warm-up set 1", "Warm-up set 2", "Set 1", "Set 2", "Failure set 1", "Drop set 1", "Rest-pause set 1"),
            setNames(types),
        )
        assertEquals("Set 10", setNames(List(10) { SetType.Standard }).last())
    }

    @Test
    fun onlyOtherTypesShowALetter() {
        assertEquals(listOf("W", null, "F", "D", "R"), SetType.entries.map { it.letter })
    }

    @Test
    fun aSwappedInExerciseKeepsTheTypesAndTakesItsOwnValues() {
        val lastTime = listOf(
            SetDraft(reps = 10, weightKg = 20.0, type = SetType.Warmup),
            SetDraft(reps = 8, weightKg = 60.0),
            SetDraft(reps = 7, weightKg = 62.5),
        )
        val fallback = SetDraft(reps = 12, weightKg = 20.0)
        val types = listOf(SetType.Warmup, SetType.Standard, SetType.Standard, SetType.Standard, SetType.Failure)
        val sets = setsLike(types, lastTime, fallback)
        assertEquals(types, sets.map { it.type })
        assertEquals(listOf(20.0, 60.0, 62.5, 62.5, 62.5), sets.map { it.weightKg })
        assertEquals(listOf(10, 8, 7, 7, 7), sets.map { it.reps })
    }

    @Test
    fun aSwappedInExerciseWithoutWarmupsWarmsUpWithItsWorkingSet() {
        val lastTime = listOf(SetDraft(reps = 8, weightKg = 60.0, restSeconds = 90))
        val sets = setsLike(listOf(SetType.Warmup, SetType.Standard), lastTime, SetDraft(reps = 12, weightKg = 20.0))
        assertEquals(listOf(SetDraft(8, 60.0, SetType.Warmup, 90), SetDraft(8, 60.0, SetType.Standard, 90)), sets)
        assertEquals(List(2) { SetDraft(12, 20.0) }, setsLike(List(2) { SetType.Standard }, emptyList(), SetDraft(12, 20.0)))
    }
}
