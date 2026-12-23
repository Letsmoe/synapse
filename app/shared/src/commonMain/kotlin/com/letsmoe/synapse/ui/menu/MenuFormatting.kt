package com.letsmoe.synapse.ui.menu

import com.letsmoe.synapse.chart.Difficulty
import com.letsmoe.synapse.game.TrackStats
import com.letsmoe.synapse.game.formatCount
import com.letsmoe.synapse.game.formatDuration
import kotlin.math.abs
import kotlin.math.floor

private const val STAT_PLACEHOLDER = "———"
private const val SCORE_DIGITS = 7
private const val CARD_INDEX_DIGITS = 2
private const val HUNDRED = 100.0

/** Fixed two-decimal rendering, rounding half away from zero like the web's toFixed. */
fun formatTwoDecimals(value: Double): String {
    val hundredths = floor(abs(value) * HUNDRED + 0.5).toLong()
    return "${signPrefix(value, hundredths)}${hundredths / 100}.${(hundredths % 100).toString().padStart(2, '0')}"
}

private fun signPrefix(value: Double, hundredths: Long): String {
    if (value < 0 && hundredths > 0) {
        return "-"
    }
    return ""
}

fun formatScore(score: Int): String {
    return score.toString().padStart(SCORE_DIGITS, '0')
}

fun formatCardIndex(index: Int): String {
    return index.toString().padStart(CARD_INDEX_DIGITS, '0')
}

/** The in-game HUD badge only has room for a couple of characters. */
fun difficultyBadge(difficulty: Difficulty): String {
    return when (difficulty) {
        Difficulty.Easy -> "EZ"
        Difficulty.Normal -> "NM"
        Difficulty.Hard -> "HD"
        Difficulty.Expert -> "EX"
        Difficulty.Chaos -> "CH"
    }
}

/** One line of chart facts, read left to right: tempo, length, note count. */
fun statParts(stats: TrackStats?): List<String> {
    if (stats == null) {
        return listOf("$STAT_PLACEHOLDER BPM", STAT_PLACEHOLDER, "$STAT_PLACEHOLDER Notes")
    }
    return listOf(
        "${stats.bpm} BPM",
        formatDuration(stats.durationSeconds),
        "${formatCount(stats.noteCount.toLong())} Notes",
    )
}
