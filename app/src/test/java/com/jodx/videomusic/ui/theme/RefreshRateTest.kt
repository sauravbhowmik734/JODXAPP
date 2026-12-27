package com.jodx.videomusic.ui.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RefreshRateTest {
    private val phone60 = listOf(60f)
    private val phone120 = listOf(120f, 90f, 60f)
    private val phone144 = listOf(144f, 120f, 60f)
    private val phone165 = listOf(165f, 120f, 60f)

    @Test fun autoLeavesItToTheSystem() {
        val r = RefreshRate.resolve(RefreshChoice.AUTO, phone144)
        assertEquals(RefreshOutcome.SYSTEM, r.outcome)
        assertNull(r.appliedHz)
    }

    @Test fun standardIsExactlySixty() {
        val r = RefreshRate.resolve(RefreshChoice.STANDARD, phone144)
        assertEquals(RefreshOutcome.EXACT, r.outcome)
        assertEquals(60f, r.appliedHz)
    }

    @Test fun fastOnSixtyHertzPhoneFallsBack() {
        val r = RefreshRate.resolve(RefreshChoice.FAST, phone60)
        assertEquals(RefreshOutcome.LOWER_USED, r.outcome)
        assertEquals(60f, r.appliedHz)
    }

    @Test fun maxOnHundredTwentyPhoneUsesHundredTwenty() {
        val r = RefreshRate.resolve(RefreshChoice.MAX, phone120)
        assertEquals(RefreshOutcome.LOWER_USED, r.outcome)
        assertEquals(120f, r.appliedHz)
    }

    @Test fun maxOnHundredFortyFourPhoneIsExact() {
        val r = RefreshRate.resolve(RefreshChoice.MAX, phone144)
        assertEquals(RefreshOutcome.EXACT, r.outcome)
        assertEquals(144f, r.appliedHz)
    }

    @Test fun maxOnFasterScreenUsesItsFastest() {
        val r = RefreshRate.resolve(RefreshChoice.MAX, phone165)
        assertEquals(165f, r.appliedHz)
    }

    @Test fun fastBetweenRatesPicksClosestLower() {
        val r = RefreshRate.resolve(RefreshChoice.FAST, listOf(144f, 90f, 60f))
        assertEquals(RefreshOutcome.LOWER_USED, r.outcome)
        assertEquals(90f, r.appliedHz)
    }

    @Test fun standardOnScreenWithNothingThatLowUsesLowest() {
        val r = RefreshRate.resolve(RefreshChoice.STANDARD, listOf(120f, 90f))
        assertEquals(RefreshOutcome.HIGHER_USED, r.outcome)
        assertEquals(90f, r.appliedHz)
    }

    @Test fun nearDuplicateRatesMerge() {
        assertEquals(listOf(60f), RefreshRate.distinctRates(listOf(59.94f, 60f)))
    }

    @Test fun smoothIsNinetyWhereSupported() {
        val r = RefreshRate.resolve(RefreshChoice.SMOOTH, phone120)
        assertEquals(RefreshOutcome.EXACT, r.outcome)
        assertEquals(90f, r.appliedHz)
    }

    @Test fun smoothOnSixtyHertzPhoneFallsBack() {
        val r = RefreshRate.resolve(RefreshChoice.SMOOTH, phone60)
        assertEquals(RefreshOutcome.LOWER_USED, r.outcome)
        assertEquals(60f, r.appliedHz)
    }

    @Test fun forceStandardOnNinetyOnlyScreenGoesNearestUp() {
        val r = RefreshRate.resolve(RefreshChoice.STANDARD, listOf(120f, 90f), true)
        assertEquals(RefreshOutcome.FORCED_NEAR, r.outcome)
        assertEquals(90f, r.appliedHz)
    }

    @Test fun forceFastOnSixtyPhoneHoldsSixty() {
        val r = RefreshRate.resolve(RefreshChoice.FAST, phone60, true)
        assertEquals(RefreshOutcome.FORCED_NEAR, r.outcome)
        assertEquals(60f, r.appliedHz)
    }

    @Test fun forceTieGoesUp() {
        val r = RefreshRate.resolve(RefreshChoice.SMOOTH, listOf(120f, 60f), true)
        assertEquals(120f, r.appliedHz)
    }

    @Test fun forceAutoHoldsFastest() {
        val r = RefreshRate.resolve(RefreshChoice.AUTO, phone144, true)
        assertEquals(RefreshOutcome.FORCED_TOP, r.outcome)
        assertEquals(144f, r.appliedHz)
    }

    @Test fun forceExactStaysExact() {
        val r = RefreshRate.resolve(RefreshChoice.FAST, phone144, true)
        assertEquals(RefreshOutcome.EXACT, r.outcome)
        assertEquals(120f, r.appliedHz)
    }

    @Test fun savedIdsAreFrozen() {
        assertEquals(RefreshChoice.FAST, RefreshChoice.fromId("fast"))
        assertEquals(RefreshChoice.AUTO, RefreshChoice.fromId("nonsense"))
    }
}
