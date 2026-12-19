package com.letsmoe.synapse.chart

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class NativeChartArraysTest {
    private val arrays = NativeChartArrays(
        header = doubleArrayOf(128.0, 480.0, 30.5, 0.25),
        noteInts = intArrayOf(
            0, 0, 480, 0, 0,
            1, 3, 960, 0, 2,
            2, 2, 1920, 240, 0,
        ),
        noteXs = doubleArrayOf(0.25, 0.0, 0.75),
        nodeInts = intArrayOf(960, 120, 1080, 60),
        nodeXs = doubleArrayOf(0.4, 0.6),
        pageInts = intArrayOf(0, 1920, 1, 1920, 3840, -1),
    )

    @Test
    fun headerFieldsAreMapped() {
        val chart = assembleChart(arrays)

        assertEquals(128.0, chart.bpm)
        assertEquals(480, chart.timeBase)
        assertEquals(30.5, chart.length)
        assertEquals(0.25, chart.startOffsetTime)
    }

    @Test
    fun notesAreMappedWithTheirTypes() {
        val notes = assembleChart(arrays).noteList

        assertEquals(listOf(NoteType.Tap, NoteType.Chain, NoteType.Hold), notes.map { it.type })
        assertEquals(listOf(0, 1, 2), notes.map { it.id })
        assertEquals(0.75, notes[2].x)
        assertEquals(240, notes[2].duration)
        assertTrue(notes[0].nodes.isEmpty())
    }

    @Test
    fun chainNodesAreAssignedToTheirOwnNote() {
        val chain = assembleChart(arrays).noteList[1]

        assertEquals(
            listOf(ChartChainNode(960, 120, 0.4), ChartChainNode(1080, 60, 0.6)),
            chain.nodes,
        )
    }

    @Test
    fun pagesKeepTheirScanLineDirection() {
        val pages = assembleChart(arrays).pageList

        assertEquals(listOf(PageEntry(0, 1920, 1), PageEntry(1920, 3840, -1)), pages)
    }
}
