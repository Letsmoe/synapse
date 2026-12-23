package com.letsmoe.synapse.chart.model

import com.letsmoe.synapse.chart.NoteType

/**
 * A note placed by the chart model, timed in mel frames from the song start.
 * A chain's [pathX] is its x at its start, middle and end; other notes leave it empty.
 */
data class ModelNote(
    val frame: Int,
    val type: NoteType,
    val x: Double,
    val durationFrames: Int,
    val pathX: List<Double> = emptyList(),
)
