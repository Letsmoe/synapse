package com.letsmoe.synapse.ui.game

import com.letsmoe.synapse.game.GameState
import kotlin.test.Test
import kotlin.test.assertEquals

class GameFormattingTest {
    @Test
    fun scoresArePaddedToSevenDigits() {
        assertEquals("0000000", formatScore(0))
        assertEquals("0012500", formatScore(12500))
        assertEquals("12345678", formatScore(12345678))
    }

    @Test
    fun throughputShowsTwoDecimals() {
        assertEquals("100.00%", formatThroughput(100.0))
        assertEquals("98.50%", formatThroughput(98.5))
        assertEquals("7.05%", formatThroughput(7.049))
        assertEquals("0.00%", formatThroughput(0.0))
    }

    @Test
    fun progressIsClampedToTheSong() {
        assertEquals(0.25f, songProgress(5.0, 20.0))
        assertEquals(1f, songProgress(25.0, 20.0))
        assertEquals(0f, songProgress(-1.0, 20.0))
        assertEquals(0f, songProgress(5.0, 0.0))
    }

    @Test
    fun theFirstFrameHasNoDuration() {
        assertEquals(0.0, frameSecondsBetween(0L, 5_000_000_000L))
    }

    @Test
    fun frameDurationIsTheTimestampGap() {
        assertEquals(0.016, frameSecondsBetween(1_000_000_000L, 1_016_000_000L), 1e-9)
    }

    @Test
    fun aStalledFrameIsCapped() {
        assertEquals(MAX_FRAME_SECONDS, frameSecondsBetween(1_000_000_000L, 9_000_000_000L))
        assertEquals(0.0, frameSecondsBetween(2_000_000_000L, 1_000_000_000L))
    }

    @Test
    fun shakeOffsetHasTheRequestedMagnitudeAtAnyAngle() {
        val right = shakeOffset(7.0, 0.0)
        val down = shakeOffset(7.0, 0.25)

        assertEquals(7f, right.x, 1e-4f)
        assertEquals(0f, right.y, 1e-4f)
        assertEquals(0f, down.x, 1e-4f)
        assertEquals(7f, down.y, 1e-4f)
    }

    @Test
    fun resultSummaryIsASnapshotOfTheState() {
        val state = GameState()
        state.score = 4200
        state.maxCombo = 9
        state.perfects = 3
        state.misses = 1

        val summary = ResultSummary.from(state)
        state.reset()

        assertEquals(4200, summary.score)
        assertEquals(9, summary.maxCombo)
        assertEquals(3, summary.perfects)
        assertEquals(1, summary.misses)
        assertEquals(100.0, summary.throughputPercent)
    }

    @Test
    fun hudValuesCompareByValue() {
        val state = GameState()
        state.score = 10

        assertEquals(HudValues.from(state), HudValues.from(state))
    }
}
