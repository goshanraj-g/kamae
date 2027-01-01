// SPDX-License-Identifier: GPL-3.0-or-later

package ca.gureet.kitae.model

import ca.gureet.kitae.database.SetDraft
import ca.gureet.kitae.database.SetType
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Weights as they're written and typed, as the iPhone's `WeightFormatterTests` check them. */
class WeightTest {
    private val point = WeightFormatter(decimals = DecimalStyle.Point)

    @Test
    fun showsOneOrTwoDecimals() {
        assertEquals("20.0", point.string(kilograms = 20.0))
        assertEquals("22.5", point.string(kilograms = 22.5))
        assertEquals("18.75", point.string(kilograms = 18.75))
        assertEquals("1.05", point.string(kilograms = 1.05))
        assertEquals("0.0", point.string(kilograms = 0.0))
    }

    @Test
    fun commaStyle() {
        assertEquals("22,5", WeightFormatter(decimals = DecimalStyle.Comma).string(kilograms = 22.5))
    }

    @Test
    fun automaticFollowsTheRegion() {
        assertEquals("22,5", WeightFormatter(decimals = DecimalStyle.Automatic, phoneSeparator = ',').string(kilograms = 22.5))
        assertEquals("22.5", WeightFormatter(decimals = DecimalStyle.Automatic, phoneSeparator = '.').string(kilograms = 22.5))
    }

    @Test
    fun keyboardStepsKeepTheDecimalStyle() {
        assertEquals("−2.5", point.step(-2.5))
        assertEquals("+5", point.step(5.0))
        assertEquals("+2,5", WeightFormatter(decimals = DecimalStyle.Comma).step(2.5))
        assertEquals(listOf(-5.0, -2.5, 2.5, 5.0), WeightUnit.Pounds.steps)
    }

    @Test
    fun readsAPointOrAComma() {
        assertEquals(22.5, point.kilograms("22,5"))
        assertEquals(22.5, point.kilograms("22.5"))
        assertEquals(7.0, point.kilograms(" 7 "))
        assertEquals(22.0, point.kilograms("22."))
    }

    @Test
    fun rejectsWhatIsntAWeight() {
        assertNull(point.kilograms(""))
        assertNull(point.kilograms("-3"))
        assertNull(point.kilograms("abc"))
        assertNull(point.kilograms("22.5f"))
        assertNull(point.kilograms("Infinity"))
    }

    @Test
    fun pounds() {
        val pounds = WeightFormatter(unit = WeightUnit.Pounds, decimals = DecimalStyle.Point)
        assertEquals("45.0", pounds.string(kilograms = 45 * WeightUnit.KILOGRAMS_PER_POUND))
        val kg = assertNotNull(pounds.kilograms("45"))
        assertTrue(abs(kg - 20.411656) < 0.0001)
        assertTrue(abs(WeightUnit.Pounds.defaultWeightKg - kg) < 1e-9)
    }

    @Test
    fun bodyWeightsAndPercentagesToATenth() {
        assertEquals("78.4 kg", point.body(kilograms = 78.38))
        assertEquals("18.5%", point.percent(18.46))
        assertEquals("18%", point.percent(18.04))
        assertEquals("18", point.tenthsOrWhole(18.0))
    }

    @Test
    fun lastTimeGroupsSetsThatAreAllTheSame() {
        val sets = List(3) { SetDraft(reps = 8, weightKg = 80.0) }
        assertEquals("3 × 8 · 80.0 kg", point.setsSummary(sets, isIsometric = false))
        assertEquals("1 × 8 · 80.0 kg", point.setsSummary(sets.take(1), isIsometric = false))
        // Only the reps and weight count, not the sets' types or rests.
        val mixedTypes = listOf(SetDraft(8, 80.0), SetDraft(8, 80.0, SetType.Failure, restSeconds = 60))
        assertEquals("2 × 8 · 80.0 kg", point.setsSummary(mixedTypes, isIsometric = false))
        assertEquals("", point.setsSummary(emptyList(), isIsometric = false))
    }

    @Test
    fun lastTimeListsTheRepsAtOneWeight() {
        val sets = listOf(SetDraft(8, 80.0), SetDraft(8, 80.0), SetDraft(7, 80.0))
        assertEquals("80.0 kg × 8, 8, 7", point.setsSummary(sets, isIsometric = false))
        assertEquals("80,0 kg × 8, 8, 7", WeightFormatter(decimals = DecimalStyle.Comma).setsSummary(sets, isIsometric = false))
        val pounds = WeightFormatter(unit = WeightUnit.Pounds, decimals = DecimalStyle.Point)
        val inPounds = listOf(SetDraft(5, 225 * WeightUnit.KILOGRAMS_PER_POUND), SetDraft(4, 225 * WeightUnit.KILOGRAMS_PER_POUND))
        assertEquals("225.0 lb × 5, 4", pounds.setsSummary(inPounds, isIsometric = false))
    }

    @Test
    fun lastTimeListsEachSetWhenTheWeightChanges() {
        val sets = listOf(SetDraft(8, 80.0), SetDraft(8, 75.0))
        assertEquals("80.0 kg × 8, 75.0 kg × 8", point.setsSummary(sets, isIsometric = false))
        // A drop to no weight at all shows just the reps.
        assertEquals("20.0 kg × 10, 12", point.setsSummary(listOf(SetDraft(10, 20.0), SetDraft(12, 0.0)), isIsometric = false))
        // Weights that are written the same count as the same.
        assertEquals("2 × 8 · 80.0 kg", point.setsSummary(listOf(SetDraft(8, 80.0), SetDraft(8, 80.001)), isIsometric = false))
    }

    @Test
    fun lastTimeWithoutWeightOrHeld() {
        val situps = listOf(SetDraft(12, 0.0), SetDraft(10, 0.0), SetDraft(9, 0.0))
        assertEquals("12, 10, 9", point.setsSummary(situps, isIsometric = false))
        assertEquals("3 × 12", point.setsSummary(List(3) { SetDraft(12, 0.0) }, isIsometric = false))
        // A weight left from before the exercise stopped using weight doesn't show.
        assertEquals("12, 10", point.setsSummary(listOf(SetDraft(12, 20.0), SetDraft(10, 20.0)), isIsometric = false, usesWeight = false))
        assertEquals("3 × 45s", point.setsSummary(List(3) { SetDraft(45, 0.0) }, isIsometric = true))
        assertEquals("60s, 45s", point.setsSummary(listOf(SetDraft(60, 0.0), SetDraft(45, 0.0)), isIsometric = true))
        assertEquals("10.0 kg × 45s, 40s", point.setsSummary(listOf(SetDraft(45, 10.0), SetDraft(40, 10.0)), isIsometric = true))
    }
}
