package com.letsmoe.synapse.chart.model

import com.letsmoe.synapse.chart.Chart
import com.letsmoe.synapse.chart.NativeChartBridge
import com.letsmoe.synapse.chart.takeNativeChart

/** Lays frame-timed model notes out as a chart with the native generator's synapse_build_chart_from_notes. */
internal fun layOutModelNotes(notes: List<ModelNote>, framesPerSecond: Int, durationSeconds: Double): Chart {
    val chartPointer = NativeChartBridge.nativeBuildChartFromNotes(
        timesSec = DoubleArray(notes.size) { index -> notes[index].frame.toDouble() / framesPerSecond },
        types = IntArray(notes.size) { index -> notes[index].type.ordinal },
        xs = DoubleArray(notes.size) { index -> notes[index].x },
        durationsSec = DoubleArray(notes.size) { index -> notes[index].durationFrames.toDouble() / framesPerSecond },
        pathCounts = IntArray(notes.size) { index -> notes[index].pathX.size },
        pathXs = notes.flatMap { note -> note.pathX }.toDoubleArray(),
        songDurationSec = durationSeconds,
    )
    return takeNativeChart(chartPointer)
}
