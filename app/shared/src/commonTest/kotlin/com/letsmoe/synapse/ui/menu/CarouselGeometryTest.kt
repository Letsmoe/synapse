package com.letsmoe.synapse.ui.menu

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val TOLERANCE = 1e-9

// A landscape stage on a laptop, and a short one where the cards have to give.
private val WIDE = metricsForStage(1200.0, 500.0)
private val SHORT = metricsForStage(1200.0, 200.0)

class CarouselGeometryTest {
    @Test
    fun centreCardIsSizedToTheStage() {
        assertTrue(WIDE.centerSize > SHORT.centerSize)
    }

    @Test
    fun cardNeverExceedsTheStageInEitherAxis() {
        for (width in listOf(320.0, 800.0, 2400.0)) {
            for (height in listOf(180.0, 400.0, 1200.0)) {
                val metrics = metricsForStage(width, height)
                assertTrue(metrics.centerSize <= height)
                assertTrue(metrics.centerSize <= width)
            }
        }
    }

    @Test
    fun unmeasuredStageStaysUsable() {
        val metrics = metricsForStage(0.0, 0.0)

        assertTrue(metrics.centerSize > 0)
        assertTrue(metrics.stepToAdjacent.isFinite())
    }

    @Test
    fun hugeStageDoesNotProduceAHugeCard() {
        assertEquals(metricsForStage(6000.0, 6000.0).centerSize, metricsForStage(9000.0, 9000.0).centerSize)
    }

    @Test
    fun neighboursStayClearOfTheCentreCard() {
        val halves = WIDE.centerSize / 2 + WIDE.centerSize * WIDE.scaleStops[1] / 2

        assertTrue(WIDE.stepToAdjacent > halves)
    }

    @Test
    fun scaleStopsShrinkWithDistanceAndIgnoreStageSize() {
        assertEquals(1.0, WIDE.scaleStops[0])
        assertTrue(WIDE.scaleStops[1] < 1.0)
        assertTrue(WIDE.scaleStops[2] < WIDE.scaleStops[1])
        assertEquals(WIDE.scaleStops, SHORT.scaleStops)
    }

    @Test
    fun interpolationReturnsTheStopAtWholeDistances() {
        assertEquals(1.0, interpolateStops(0.0, OPACITY_STOPS), TOLERANCE)
        assertEquals(0.85, interpolateStops(1.0, OPACITY_STOPS), TOLERANCE)
        assertEquals(0.45, interpolateStops(2.0, OPACITY_STOPS), TOLERANCE)
    }

    @Test
    fun interpolationBlendsBetweenNeighbouringStops() {
        assertEquals(0.925, interpolateStops(0.5, OPACITY_STOPS), TOLERANCE)
    }

    @Test
    fun interpolationHoldsTheLastStopBeyondTheFinalOne() {
        assertEquals(0.45, interpolateStops(7.0, OPACITY_STOPS), TOLERANCE)
    }

    @Test
    fun interpolationNeverLeavesTheRangeSpannedByTheStops() {
        var distance = 0.0
        while (distance <= 5.0) {
            val value = interpolateStops(distance, OPACITY_STOPS)
            assertTrue(value <= 1.0 && value >= 0.45)
            distance += 0.05
        }
    }

    @Test
    fun centreCardDoesNotShift() {
        assertEquals(0.0, cardShift(0.0, WIDE))
    }

    @Test
    fun wholeOffsetsLandAtTheDesignedSteps() {
        assertEquals(WIDE.stepToAdjacent, cardShift(1.0, WIDE), TOLERANCE)
        assertEquals(WIDE.stepToAdjacent + WIDE.stepToFar, cardShift(2.0, WIDE), TOLERANCE)
    }

    @Test
    fun shiftMirrorsAcrossTheCentre() {
        for (offset in listOf(0.4, 1.0, 1.7, 3.0, 6.2)) {
            assertEquals(-cardShift(offset, WIDE), cardShift(-offset, WIDE), TOLERANCE)
        }
    }

    @Test
    fun shiftIsContinuousAcrossPieceBoundaries() {
        for (boundary in listOf(1.0, 2.0)) {
            val jump = abs(cardShift(boundary + 1e-6, WIDE) - cardShift(boundary - 1e-6, WIDE))
            assertTrue(jump < 1e-3)
        }
    }

    @Test
    fun shiftGrowsMonotonicallyAwayFromTheCentre() {
        var previous = 0.0
        var offset = 0.05
        while (offset <= 8.0) {
            val shift = cardShift(offset, WIDE)
            assertTrue(shift > previous)
            previous = shift
            offset += 0.05
        }
    }

    @Test
    fun shiftIsLargerOnAStageThatFitsBiggerCards() {
        assertTrue(cardShift(1.0, WIDE) > cardShift(1.0, SHORT))
    }

    @Test
    fun edgeResistancePassesPositionsInsideTheListThrough() {
        assertEquals(0.0, withEdgeResistance(0.0, 4, 0.35))
        assertEquals(2.3, withEdgeResistance(2.3, 4, 0.35))
        assertEquals(4.0, withEdgeResistance(4.0, 4, 0.35))
    }

    @Test
    fun edgeResistanceDampsTravelPastEitherEnd() {
        assertEquals(-0.7, withEdgeResistance(-2.0, 4, 0.35), TOLERANCE)
        assertEquals(4.7, withEdgeResistance(6.0, 4, 0.35), TOLERANCE)
    }

    @Test
    fun edgeResistanceIsContinuousAtTheEnds() {
        assertEquals(0.0, withEdgeResistance(-1e-9, 4, 0.35), 1e-6)
        assertEquals(4.0, withEdgeResistance(4.0 + 1e-9, 4, 0.35), 1e-6)
    }

    @Test
    fun singleSongListStaysPinnedNearZero() {
        assertEquals(1.05, withEdgeResistance(3.0, 0, 0.35), TOLERANCE)
        assertEquals(0.0, withEdgeResistance(0.0, 0, 0.35))
    }

    @Test
    fun clampBoundsBothSidesAndPassesTheMiddleThrough() {
        assertEquals(0.0, clamp(-3.0, 0.0, 5.0))
        assertEquals(5.0, clamp(9.0, 0.0, 5.0))
        assertEquals(2.0, clamp(2.0, 0.0, 5.0))
    }
}

class CardAppearanceTest {
    @Test
    fun selectedCardHoldsTheFocusFrameAndHidesItsNamePlate() {
        val appearance = cardAppearance(index = 3, position = 3.0, selectedIndex = 3, metrics = WIDE)

        assertEquals(1.0, appearance.focus)
        assertEquals(0.0, appearance.label)
        assertEquals(1.0, appearance.scale)
        assertEquals(0, appearance.offsetFromSelected)
    }

    @Test
    fun neighbourShowsItsNameAndNoFocusFrame() {
        val appearance = cardAppearance(index = 4, position = 3.0, selectedIndex = 3, metrics = WIDE)

        assertEquals(0.0, appearance.focus)
        assertEquals(1.0, appearance.label)
        assertEquals(1, appearance.offsetFromSelected)
        assertTrue(appearance.shift > 0)
    }

    @Test
    fun nearerCardsStackAboveFartherOnes() {
        val centre = cardAppearance(3, 3.0, 3, WIDE)
        val neighbour = cardAppearance(4, 3.0, 3, WIDE)
        val far = cardAppearance(6, 3.0, 3, WIDE)

        assertTrue(centre.zIndex > neighbour.zIndex)
        assertTrue(neighbour.zIndex > far.zIndex)
    }

    @Test
    fun distantCardsDoNotSwallowTaps() {
        assertTrue(cardAppearance(5, 3.0, 3, WIDE).isTappable)
        assertEquals(false, cardAppearance(6, 3.0, 3, WIDE).isTappable)
    }

    @Test
    fun focusFollowsTheContinuousPositionDuringADrag() {
        val halfway = cardAppearance(index = 3, position = 3.25, selectedIndex = 3, metrics = WIDE)

        assertEquals(0.5, halfway.focus, TOLERANCE)
    }
}
