package dev.kindly.assistant.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LaneTest {
    @Test
    fun eachWayOfAnsweringHasItsLabel() {
        assertEquals(Lane.INSTANT, Lane.of(listOf(Lane.INSTANT_STEP)))
        assertEquals(Lane.INSTANT, Lane.of(listOf(Lane.SHOPPING_STEP)))
        assertEquals(Lane.FAST, Lane.of(listOf("${Lane.FAST_STEP} (some-model)", "use answers search")))
        assertEquals(Lane.FAST_THEN_TASK, Lane.of(listOf("${Lane.FAST_STEP} (some-model)", Lane.HANDED_STEP, "open Amazon")))
        assertEquals(Lane.TASK, Lane.of(listOf("open Amazon", "tap \"Search\"")))
    }

    @Test
    fun aRequestWithNoStepsHasNoLabel() {
        assertNull(Lane.of(emptyList()))
    }
}
