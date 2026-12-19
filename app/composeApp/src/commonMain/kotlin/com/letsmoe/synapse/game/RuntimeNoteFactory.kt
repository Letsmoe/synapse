package com.letsmoe.synapse.game

import com.letsmoe.synapse.chart.Chart
import com.letsmoe.synapse.chart.ChartChainNode
import com.letsmoe.synapse.chart.ChartNote
import com.letsmoe.synapse.chart.NoteType

fun buildRuntimeNotes(chart: Chart, timing: ChartTiming): List<RuntimeNote> {
    return chart.noteList.map { note -> buildRuntimeNote(note, timing) }
}

private fun buildRuntimeNote(note: ChartNote, timing: ChartTiming): RuntimeNote {
    val timeSeconds = timing.tickToSeconds(note.tick)
    var endTimeSeconds = timeSeconds
    if (note.type == NoteType.Hold) {
        endTimeSeconds = timing.tickToSeconds(note.tick + note.duration)
    }

    return RuntimeNote(
        id = note.id,
        type = note.type,
        tick = note.tick,
        x = note.x,
        duration = note.duration,
        nodes = buildChainNodes(note, timing),
        positionY = timing.scanLineY(timeSeconds),
        endPositionY = timing.scanLineY(endTimeSeconds),
        timeSeconds = timeSeconds,
        endTimeSeconds = endTimeSeconds,
    )
}

private fun buildChainNodes(note: ChartNote, timing: ChartTiming): List<RuntimeChainNode> {
    if (note.type != NoteType.Chain) {
        return emptyList()
    }
    return note.nodes.map { node -> buildChainNode(node, timing) }
}

private fun buildChainNode(node: ChartChainNode, timing: ChartTiming): RuntimeChainNode {
    val timeSeconds = timing.tickToSeconds(node.tick)
    return RuntimeChainNode(
        tick = node.tick,
        x = node.x,
        positionY = timing.scanLineY(timeSeconds),
        timeSeconds = timeSeconds,
    )
}
