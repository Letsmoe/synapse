package com.letsmoe.synapse.chart

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class ChartCodecTest {
    private val chart = Chart(
        bpm = 174.00000000000003,
        timeBase = 480,
        length = 183.25,
        startOffsetTime = -0.012,
        noteList = listOf(
            ChartNote(id = 0, type = NoteType.Tap, tick = 0, duration = 0, x = 0.1, nodes = emptyList()),
            ChartNote(id = 1, type = NoteType.Hold, tick = 480, duration = 240, x = 1.0 / 3.0, nodes = emptyList()),
            ChartNote(
                id = 2,
                type = NoteType.Chain,
                tick = 960,
                duration = 480,
                x = 0.9,
                nodes = listOf(ChartChainNode(960, 0, 0.9), ChartChainNode(1200, 240, 0.45), ChartChainNode(1440, 0, 0.05)),
            ),
        ),
        pageList = listOf(PageEntry(0, 1920, 1), PageEntry(1920, 3840, -1)),
    )

    @Test
    fun decodingAnEncodedChartGivesTheSameChart() {
        assertEquals(chart, ChartCodec.decode(ChartCodec.encode(chart)))
    }

    @Test
    fun anEmptyChartRoundTrips() {
        val empty = Chart(120.0, 480, 0.5, 0.0, emptyList(), emptyList())

        assertEquals(empty, ChartCodec.decode(ChartCodec.encode(empty)))
    }

    @Test
    fun damagedTextIsRejected() {
        assertFailsWith<IllegalArgumentException> { ChartCodec.decode("not a chart") }
        assertFailsWith<IllegalArgumentException> { ChartCodec.decode(ChartCodec.encode(chart).dropLast(12)) }
    }
}
