package com.letsmoe.synapse.ui.game

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GlitchRevealTest {
    @Test
    fun everyBandGetsItsOwnArrivalRank() {
        for (seed in listOf(0, 1, 7, 42, -3)) {
            val ranks = (0 until GlitchReveal.SLICE_COUNT).map { slice -> GlitchReveal.arrivalRank(slice, seed) }.toSet()
            assertEquals((0 until GlitchReveal.SLICE_COUNT).toSet(), ranks)
        }
    }

    @Test
    fun bandsArriveOneByOneAndAreAllInBeforeTheRevealEnds() {
        val seed = 11
        val first = (0 until GlitchReveal.SLICE_COUNT).single { slice -> GlitchReveal.arrivalRank(slice, seed) == 0 }
        val last = (0 until GlitchReveal.SLICE_COUNT).single { slice -> GlitchReveal.arrivalRank(slice, seed) == GlitchReveal.SLICE_COUNT - 1 }

        assertTrue(GlitchReveal.isSliceVisible(first, seed, 0f))
        assertFalse(GlitchReveal.isSliceVisible(last, seed, 0f))
        assertTrue(GlitchReveal.isSliceVisible(last, seed, GlitchReveal.REVEAL_MILLIS * 0.6f))
    }

    @Test
    fun offsetsSettleToZeroWhenTheRevealEnds() {
        assertEquals(0f, GlitchReveal.sliceShift(2, seed = 5, ageMillis = GlitchReveal.REVEAL_MILLIS, height = 40f))
        assertFalse(GlitchReveal.isRevealing(GlitchReveal.REVEAL_MILLIS))
        assertTrue(GlitchReveal.isRevealing(0f))
    }
}
