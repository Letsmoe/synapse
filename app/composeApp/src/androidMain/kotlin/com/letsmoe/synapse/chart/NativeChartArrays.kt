package com.letsmoe.synapse.chart

private const val INTS_PER_NOTE = 5
private const val INTS_PER_NODE = 2
private const val INTS_PER_PAGE = 3

/**
 * Flat layout produced by the JNI glue. Notes carry (id, type, tick, duration,
 * nodeCount); nodes are packed in note order and carry (tick, duration).
 */
internal class NativeChartArrays(
    val header: DoubleArray,
    val noteInts: IntArray,
    val noteXs: DoubleArray,
    val nodeInts: IntArray,
    val nodeXs: DoubleArray,
    val pageInts: IntArray,
)

internal fun assembleChart(arrays: NativeChartArrays): Chart {
    return Chart(
        bpm = arrays.header[0],
        timeBase = arrays.header[1].toInt(),
        length = arrays.header[2],
        startOffsetTime = arrays.header[3],
        noteList = assembleNotes(arrays),
        pageList = assemblePages(arrays.pageInts),
    )
}

private fun assembleNotes(arrays: NativeChartArrays): List<ChartNote> {
    val notes = ArrayList<ChartNote>(arrays.noteXs.size)
    var nextNodeIndex = 0

    for (noteIndex in arrays.noteXs.indices) {
        val nodeCount = arrays.noteInts[noteIndex * INTS_PER_NOTE + 4]
        val nodes = assembleNodes(arrays, nextNodeIndex, nodeCount)
        notes.add(assembleNote(arrays, noteIndex, nodes))
        nextNodeIndex += nodeCount
    }

    return notes
}

private fun assembleNote(arrays: NativeChartArrays, noteIndex: Int, nodes: List<ChartChainNode>): ChartNote {
    val offset = noteIndex * INTS_PER_NOTE

    return ChartNote(
        id = arrays.noteInts[offset],
        type = NoteType.entries[arrays.noteInts[offset + 1]],
        tick = arrays.noteInts[offset + 2],
        duration = arrays.noteInts[offset + 3],
        x = arrays.noteXs[noteIndex],
        nodes = nodes,
    )
}

private fun assembleNodes(arrays: NativeChartArrays, firstNodeIndex: Int, nodeCount: Int): List<ChartChainNode> {
    val nodes = ArrayList<ChartChainNode>(nodeCount)

    for (nodeIndex in firstNodeIndex until firstNodeIndex + nodeCount) {
        nodes.add(
            ChartChainNode(
                tick = arrays.nodeInts[nodeIndex * INTS_PER_NODE],
                duration = arrays.nodeInts[nodeIndex * INTS_PER_NODE + 1],
                x = arrays.nodeXs[nodeIndex],
            ),
        )
    }

    return nodes
}

private fun assemblePages(pageInts: IntArray): List<PageEntry> {
    val pages = ArrayList<PageEntry>(pageInts.size / INTS_PER_PAGE)

    for (offset in pageInts.indices step INTS_PER_PAGE) {
        pages.add(PageEntry(pageInts[offset], pageInts[offset + 1], pageInts[offset + 2]))
    }

    return pages
}
