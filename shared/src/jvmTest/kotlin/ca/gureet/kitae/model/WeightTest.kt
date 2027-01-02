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
    fun lastTimeShowsOneSet() {
        assertEquals("80 × 8", point.lastSet(SetDraft(8, 80.0), isIsometric = false, usesWeight = true))
        assertEquals("18.75 × 10", point.lastSet(SetDraft(10, 18.75), isIsometric = false, usesWeight = true))
        assertEquals("82,5 × 8", WeightFormatter(decimals = DecimalStyle.Comma).lastSet(SetDraft(8, 82.5), isIsometric = false, usesWeight = true))
        val pounds = WeightFormatter(unit = WeightUnit.Pounds, decimals = DecimalStyle.Point)
        assertEquals("225 × 5", pounds.lastSet(SetDraft(5, 225 * WeightUnit.KILOGRAMS_PER_POUND), isIsometric = false, usesWeight = true))
        // Its type and rest don't show.
        assertEquals("40 × 12", point.lastSet(SetDraft(12, 40.0, SetType.Warmup, restSeconds = 60), isIsometric = false, usesWeight = true))
        assertEquals("--", point.lastSet(null, isIsometric = false, usesWeight = true))
    }

    @Test
    fun lastTimeWithoutWeightOrHeld() {
        assertEquals("12", point.lastSet(SetDraft(12, 0.0), isIsometric = false, usesWeight = true))
        // A weight left from before the exercise stopped using weight doesn't show.
        assertEquals("12", point.lastSet(SetDraft(12, 20.0), isIsometric = false, usesWeight = false))
        assertEquals("45s", point.lastSet(SetDraft(45, 0.0), isIsometric = true, usesWeight = true))
        assertEquals("10 × 45s", point.lastSet(SetDraft(45, 10.0), isIsometric = true, usesWeight = true))
        assertEquals("--", point.lastSet(null, isIsometric = true, usesWeight = false))
    }

    @Test
    fun weightsSaidAloudDropTrailingZeros() {
        assertEquals("80", point.spoken(kilograms = 80.0))
        assertEquals("82.5", point.spoken(kilograms = 82.5))
        assertEquals("18.75", point.spoken(kilograms = 18.75))
        assertEquals("18,75", WeightFormatter(decimals = DecimalStyle.Comma).spoken(kilograms = 18.75))
        assertEquals("0", point.spoken(kilograms = 0.0))
        val pounds = WeightFormatter(unit = WeightUnit.Pounds, decimals = DecimalStyle.Point)
        assertEquals("225", pounds.spoken(kilograms = 225 * WeightUnit.KILOGRAMS_PER_POUND))
    }
}
