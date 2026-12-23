package com.letsmoe.synapse.debug

import com.letsmoe.synapse.chart.NoteType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ShowcaseChartTest {
    @Test
    fun containsEveryNoteType() {
        val types = showcaseChart().noteList.map { note -> note.type }.toSet()

        assertEquals(NoteType.entries.toSet(), types)
    }

    @Test
    fun pagesAreContiguousAndCoverTheChart() {
        val chart = showcaseChart()

        assertEquals(0, chart.pageList.first().startTick)
        assertTrue(chart.pageList.zipWithNext().all { (page, next) -> page.endTick == next.startTick })
        assertEquals(chart.length * 960, chart.pageList.last().endTick.toDouble())
    }

    @Test
    fun noteIdsAreUnique() {
        val ids = showcaseChart().noteList.map { note -> note.id }

        assertEquals(ids.size, ids.toSet().size)
    }
}
