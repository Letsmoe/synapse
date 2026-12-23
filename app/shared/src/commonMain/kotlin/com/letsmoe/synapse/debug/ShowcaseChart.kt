package com.letsmoe.synapse.debug

import com.letsmoe.synapse.chart.Chart
import com.letsmoe.synapse.chart.ChartChainNode
import com.letsmoe.synapse.chart.ChartNote
import com.letsmoe.synapse.chart.NoteType
import com.letsmoe.synapse.chart.PageEntry

private const val TIME_BASE = 480
private const val TICKS_PER_SECOND = 960
private const val PAGE_SECONDS = 4
private const val PAGE_COUNT = 5

private fun ticks(seconds: Double): Int {
    return (seconds * TICKS_PER_SECOND).toInt()
}

private fun tap(id: Int, seconds: Double, x: Double): ChartNote {
    return ChartNote(id, NoteType.Tap, ticks(seconds), 0, x, emptyList())
}

private fun flick(id: Int, seconds: Double, x: Double): ChartNote {
    return ChartNote(id, NoteType.Flick, ticks(seconds), 0, x, emptyList())
}

private fun hold(id: Int, seconds: Double, lengthSeconds: Double, x: Double): ChartNote {
    return ChartNote(id, NoteType.Hold, ticks(seconds), ticks(lengthSeconds), x, emptyList())
}

private fun chain(id: Int, startSeconds: Double, stepSeconds: Double, xPositions: List<Double>): ChartNote {
    val nodes = xPositions.mapIndexed { index, x ->
        ChartChainNode(ticks(startSeconds + index * stepSeconds), 0, x)
    }
    return ChartNote(id, NoteType.Chain, nodes.first().tick, 0, xPositions.first(), nodes)
}

/** A silent hand-written chart with every note type, for checking the playfield without audio. */
fun showcaseChart(): Chart {
    val notes = listOf(
        tap(1, 2.5, 0.2),
        flick(2, 3.0, 0.5),
        tap(3, 3.5, 0.8),
        hold(4, 4.5, 1.5, 0.3),
        chain(5, 8.5, 0.5, listOf(0.2, 0.35, 0.5, 0.65, 0.8)),
        flick(6, 12.0, 0.3),
        flick(7, 12.6, 0.7),
        tap(8, 13.2, 0.5),
        hold(9, 14.0, 2.0, 0.7),
    )
    val pages = (0 until PAGE_COUNT).map { index ->
        PageEntry(ticks(index * PAGE_SECONDS.toDouble()), ticks((index + 1) * PAGE_SECONDS.toDouble()), pageDirection(index))
    }
    return Chart(
        bpm = 120.0,
        timeBase = TIME_BASE,
        length = (PAGE_COUNT * PAGE_SECONDS).toDouble(),
        startOffsetTime = 0.0,
        noteList = notes,
        pageList = pages,
    )
}

/** Pages alternate, starting top to bottom. */
private fun pageDirection(pageIndex: Int): Int {
    if (pageIndex % 2 == 0) {
        return -1
    }
    return 1
}
