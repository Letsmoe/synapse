package com.letsmoe.synapse.game

import com.letsmoe.synapse.chart.NoteType

enum class JudgmentResult(val score: Int, val throughputWeight: Double) {
    Perfect(score = 1000, throughputWeight = 1.0),
    Good(score = 700, throughputWeight = 0.7),
    Bad(score = 300, throughputWeight = 0.3),
    Miss(score = 0, throughputWeight = 0.0),
}

/** Maximum absolute timing offsets, in seconds, for each grade. */
object JudgmentWindows {
    const val PERFECT_SECONDS = 0.10
    const val GOOD_SECONDS = 0.18
    const val BAD_SECONDS = 0.25
}

/** Position is normalised: x across the playfield, y along the play area, both 0..1. */
data class JudgmentEvent(
    val noteId: Int,
    val noteType: NoteType,
    val result: JudgmentResult,
    val x: Double,
    val y: Double,
)
