package com.letsmoe.synapse.game

import com.letsmoe.synapse.chart.Chart
import com.letsmoe.synapse.chart.Difficulty
import kotlin.math.abs
import kotlin.math.floor

/** Levels run 1..15, the span players read as "how hard is this chart". */
private const val MIN_LEVEL = 1
private const val MAX_LEVEL = 15
private const val LEVEL_PER_NOTE_PER_SECOND = 2.1
private const val SECONDS_PER_MINUTE = 60
private const val DIGITS_PER_GROUP = 3

data class TrackStats(
    val bpm: Int,
    val durationSeconds: Double,
    val noteCount: Int,
)

fun statsForChart(chart: Chart): TrackStats {
    return TrackStats(
        bpm = roundHalfUp(chart.bpm),
        durationSeconds = chart.length,
        noteCount = chart.noteList.size,
    )
}

fun formatDuration(seconds: Double): String {
    val wholeSeconds = maxOf(0, roundHalfUp(seconds))
    val minutes = wholeSeconds / SECONDS_PER_MINUTE
    val remainder = wholeSeconds % SECONDS_PER_MINUTE

    return "$minutes:${remainder.toString().padStart(2, '0')}"
}

/** Groups thousands with commas, as en-US does. */
fun formatCount(value: Long): String {
    val digits = abs(value).toString()
    val grouped = digits.reversed().chunked(DIGITS_PER_GROUP).joinToString(",").reversed()
    if (value < 0) {
        return "-$grouped"
    }
    return grouped
}

/**
 * A chart's level is its note density. The generator aims at a notes-per-second
 * target per difficulty, so that target is the estimate until the chart has
 * been built and the chart itself answers for the song afterwards.
 */
fun levelForDifficulty(difficulty: Difficulty, chart: Chart? = null): Int {
    val level = roundHalfUp(notesPerSecond(difficulty, chart) * LEVEL_PER_NOTE_PER_SECOND)

    return level.coerceIn(MIN_LEVEL, MAX_LEVEL)
}

private fun notesPerSecond(difficulty: Difficulty, chart: Chart?): Double {
    if (chart == null || chart.length <= 0) {
        return targetNotesPerSecond(difficulty)
    }

    return chart.noteList.size / chart.length
}

/** The generator's per-difficulty density targets. */
private fun targetNotesPerSecond(difficulty: Difficulty): Double {
    return when (difficulty) {
        Difficulty.Easy -> 1.3
        Difficulty.Normal -> 2.3
        Difficulty.Hard -> 3.5
        Difficulty.Expert -> 5.0
        Difficulty.Chaos -> 6.5
    }
}

private fun roundHalfUp(value: Double): Int {
    return floor(value + 0.5).toInt()
}
