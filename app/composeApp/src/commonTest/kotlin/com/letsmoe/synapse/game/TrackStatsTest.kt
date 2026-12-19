package com.letsmoe.synapse.game

import com.letsmoe.synapse.chart.Chart
import com.letsmoe.synapse.chart.ChartNote
import com.letsmoe.synapse.chart.Difficulty
import com.letsmoe.synapse.chart.NoteType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private fun statsChart(noteCount: Int, lengthSeconds: Double): Chart {
    val notes = List(noteCount) { index -> ChartNote(index, NoteType.Tap, 0, 0, 0.5, emptyList()) }
    return Chart(
        bpm = 174.4,
        timeBase = 480,
        length = lengthSeconds,
        startOffsetTime = 0.0,
        noteList = notes,
        pageList = emptyList(),
    )
}

class TrackStatsTest {
    @Test
    fun statsReportTempoLengthAndNoteCountOfTheChart() {
        val stats = statsForChart(statsChart(900, 238.0))

        assertEquals(174, stats.bpm)
        assertEquals(238.0, stats.durationSeconds)
        assertEquals(900, stats.noteCount)
    }

    @Test
    fun durationPadsTheSecondsToTwoDigits() {
        assertEquals("3:58", formatDuration(238.0))
        assertEquals("1:05", formatDuration(65.0))
        assertEquals("0:00", formatDuration(0.0))
    }

    @Test
    fun durationNeverRendersANegativeClock() {
        assertEquals("0:00", formatDuration(-10.0))
    }

    @Test
    fun countGroupsThousands() {
        assertEquals("1,284", formatCount(1284))
        assertEquals("999", formatCount(999))
        assertEquals("1,000,000", formatCount(1000000))
        assertEquals("-12,345", formatCount(-12345))
    }

    @Test
    fun levelRisesWithTheDifficultyWhenNoChartHasBeenBuilt() {
        val levels = Difficulty.entries.map { difficulty -> levelForDifficulty(difficulty) }

        for (index in 1 until levels.size) {
            assertTrue(levels[index] > levels[index - 1])
        }
    }

    @Test
    fun levelReadsTheBuiltChartsDensityRatherThanTheEstimate() {
        val dense = levelForDifficulty(Difficulty.Easy, statsChart(1200, 200.0))
        val sparse = levelForDifficulty(Difficulty.Chaos, statsChart(60, 200.0))

        assertTrue(dense > sparse)
    }

    @Test
    fun levelStaysInsideTheScale() {
        assertEquals(15, levelForDifficulty(Difficulty.Chaos, statsChart(6000, 100.0)))
        assertEquals(1, levelForDifficulty(Difficulty.Easy, statsChart(1, 600.0)))
    }
}
