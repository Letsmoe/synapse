package com.letsmoe.synapse.game

import com.letsmoe.synapse.chart.Chart
import com.letsmoe.synapse.chart.ChartChainNode
import com.letsmoe.synapse.chart.ChartNote
import com.letsmoe.synapse.chart.NoteType
import com.letsmoe.synapse.chart.PageEntry

/** 120 bpm at 480 ticks per beat is 960 ticks per second. */
const val TICKS_PER_SECOND = 960

fun chartWith(
    noteList: List<ChartNote>,
    pageList: List<PageEntry> = emptyList(),
    lengthSeconds: Double = 10.0,
): Chart {
    return Chart(
        bpm = 120.0,
        timeBase = 480,
        length = lengthSeconds,
        startOffsetTime = 0.0,
        noteList = noteList,
        pageList = pageList,
    )
}

fun tapNote(id: Int, seconds: Double, x: Double = 0.5): ChartNote {
    return ChartNote(id, NoteType.Tap, (seconds * TICKS_PER_SECOND).toInt(), 0, x, emptyList())
}

fun flickNote(id: Int, seconds: Double, x: Double = 0.5): ChartNote {
    return ChartNote(id, NoteType.Flick, (seconds * TICKS_PER_SECOND).toInt(), 0, x, emptyList())
}

fun holdNote(id: Int, startSeconds: Double, lengthSeconds: Double, x: Double = 0.5): ChartNote {
    return ChartNote(
        id,
        NoteType.Hold,
        (startSeconds * TICKS_PER_SECOND).toInt(),
        (lengthSeconds * TICKS_PER_SECOND).toInt(),
        x,
        emptyList(),
    )
}

fun chainNote(id: Int, nodeSeconds: List<Double>, nodeX: List<Double>): ChartNote {
    val nodes = nodeSeconds.indices.map { index ->
        ChartChainNode((nodeSeconds[index] * TICKS_PER_SECOND).toInt(), 0, nodeX[index])
    }
    return ChartNote(id, NoteType.Chain, nodes.first().tick, 0, nodeX.first(), nodes)
}

/** One page covering the first ten seconds, travelling top to bottom. */
fun singlePage(direction: Int = DIRECTION_TOP_TO_BOTTOM): PageEntry {
    return PageEntry(0, 10 * TICKS_PER_SECOND, direction)
}

fun runtimeNotesOf(chart: Chart): List<RuntimeNote> {
    return buildRuntimeNotes(chart, chart.timing())
}

class RecordingListener : GameEventListener {
    val judgments = mutableListOf<JudgmentEvent>()
    val brokenHolds = mutableListOf<RuntimeNote>()
    var finishCount = 0

    override fun onJudgment(event: JudgmentEvent) {
        judgments.add(event)
    }

    override fun onHoldBroken(note: RuntimeNote) {
        brokenHolds.add(note)
    }

    override fun onFinish() {
        finishCount++
    }
}
