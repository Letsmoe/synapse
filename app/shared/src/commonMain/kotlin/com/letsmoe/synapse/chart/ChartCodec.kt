package com.letsmoe.synapse.chart

private const val FORMAT_HEADER = "synapse-chart 1"

/**
 * Charts as whitespace-separated text, for the chart cache. Doubles are written in their shortest
 * round-tripping form, so decoding returns an equal chart.
 */
object ChartCodec {
    fun encode(chart: Chart): String {
        val builder = StringBuilder()
        builder.append(FORMAT_HEADER).append('\n')
        builder.append("${chart.bpm} ${chart.timeBase} ${chart.length} ${chart.startOffsetTime}\n")
        builder.append(chart.noteList.size).append('\n')
        for (note in chart.noteList) {
            appendNote(builder, note)
        }
        builder.append(chart.pageList.size).append('\n')
        for (page in chart.pageList) {
            builder.append("${page.startTick} ${page.endTick} ${page.scanLineDirection}\n")
        }
        return builder.toString()
    }

    /** Throws [IllegalArgumentException] when [text] is not an encoded chart. */
    fun decode(text: String): Chart {
        require(text.startsWith(FORMAT_HEADER)) { "Not an encoded chart" }
        val reader = FieldReader(text.substring(FORMAT_HEADER.length))
        val bpm = reader.nextDouble()
        val timeBase = reader.nextInt()
        val length = reader.nextDouble()
        val startOffsetTime = reader.nextDouble()
        val notes = List(reader.nextInt()) { readNote(reader) }
        val pages = List(reader.nextInt()) { PageEntry(reader.nextInt(), reader.nextInt(), reader.nextInt()) }
        return Chart(bpm, timeBase, length, startOffsetTime, notes, pages)
    }

    private fun appendNote(builder: StringBuilder, note: ChartNote) {
        builder.append("${note.id} ${note.type.ordinal} ${note.tick} ${note.duration} ${note.x} ${note.nodes.size}")
        for (node in note.nodes) {
            builder.append(" ${node.tick} ${node.duration} ${node.x}")
        }
        builder.append('\n')
    }

    private fun readNote(reader: FieldReader): ChartNote {
        val id = reader.nextInt()
        val type = NoteType.entries[reader.nextInt()]
        val tick = reader.nextInt()
        val duration = reader.nextInt()
        val x = reader.nextDouble()
        val nodes = List(reader.nextInt()) { ChartChainNode(reader.nextInt(), reader.nextInt(), reader.nextDouble()) }
        return ChartNote(id, type, tick, duration, x, nodes)
    }
}

private class FieldReader(text: String) {
    private val fields = text.split(' ', '\n').filter { field -> field.isNotEmpty() }
    private var nextIndex = 0

    fun nextInt(): Int {
        return nextField().toInt()
    }

    fun nextDouble(): Double {
        return nextField().toDouble()
    }

    private fun nextField(): String {
        require(nextIndex < fields.size) { "Encoded chart ends early" }
        return fields[nextIndex++]
    }
}
