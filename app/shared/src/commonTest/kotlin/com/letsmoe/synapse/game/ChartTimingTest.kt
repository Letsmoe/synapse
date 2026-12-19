package com.letsmoe.synapse.game

import kotlin.test.Test
import kotlin.test.assertEquals

class ChartTimingTest {
    @Test
    fun ticksConvertThroughTempoAndTimeBase() {
        assertEquals(1.0, tickToSeconds(960, 120.0, 480), 1e-9)
        assertEquals(0.5, tickToSeconds(480, 120.0, 480), 1e-9)
    }

    @Test
    fun scanLineRunsDownOnATopToBottomPage() {
        val timing = chartWith(emptyList(), listOf(singlePage(DIRECTION_TOP_TO_BOTTOM))).timing()

        assertEquals(0.0, timing.scanLineY(0.0), 1e-9)
        assertEquals(0.25, timing.scanLineY(2.5), 1e-9)
        assertEquals(1.0, timing.scanLineY(10.0), 1e-9)
    }

    @Test
    fun scanLineRunsUpOnABottomToTopPage() {
        val timing = chartWith(emptyList(), listOf(singlePage(DIRECTION_BOTTOM_TO_TOP))).timing()

        assertEquals(1.0, timing.scanLineY(0.0), 1e-9)
        assertEquals(0.75, timing.scanLineY(2.5), 1e-9)
    }

    @Test
    fun outsideEveryPageTheScanLineSitsAtTheTopHeadingDown() {
        val timing = chartWith(emptyList(), listOf(singlePage(DIRECTION_BOTTOM_TO_TOP))).timing()

        assertEquals(0.0, timing.scanLineY(11.0), 1e-9)
        assertEquals(DIRECTION_TOP_TO_BOTTOM, timing.pageDirection(11.0))
        assertEquals(DIRECTION_BOTTOM_TO_TOP, timing.pageDirection(5.0))
    }

    @Test
    fun runtimeNotesCarryTimeAndScanPosition() {
        val chart = chartWith(listOf(holdNote(1, 2.0, 1.0)), listOf(singlePage()))
        val note = runtimeNotesOf(chart).single()

        assertEquals(2.0, note.timeSeconds, 1e-9)
        assertEquals(3.0, note.endTimeSeconds, 1e-9)
        assertEquals(0.2, note.positionY, 1e-9)
        assertEquals(0.3, note.endPositionY, 1e-9)
    }

    @Test
    fun scannerTracksPositionAndDirection() {
        val scanner = Scanner(chartWith(emptyList(), listOf(singlePage(DIRECTION_BOTTOM_TO_TOP))).timing())

        scanner.update(5.0)

        assertEquals(0.5, scanner.scanLineY, 1e-9)
        assertEquals(DIRECTION_BOTTOM_TO_TOP, scanner.direction)
    }
}
