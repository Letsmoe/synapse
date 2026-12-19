package com.letsmoe.synapse.game

import com.letsmoe.synapse.chart.Chart
import com.letsmoe.synapse.chart.PageEntry

const val DIRECTION_TOP_TO_BOTTOM = -1
const val DIRECTION_BOTTOM_TO_TOP = 1

fun tickToSeconds(tick: Int, bpm: Double, timeBase: Int): Double {
    return tick / (timeBase * (bpm / 60))
}

/** Converts chart ticks and song time into scan line positions for one chart. */
class ChartTiming(
    private val bpm: Double,
    private val timeBase: Int,
    pageList: List<PageEntry>,
) {
    private class Page(
        val startSeconds: Double,
        val endSeconds: Double,
        val direction: Int,
    ) {
        fun contains(timeSeconds: Double): Boolean {
            return timeSeconds >= startSeconds && timeSeconds <= endSeconds
        }
    }

    private val pages = pageList.map { page ->
        Page(
            startSeconds = tickToSeconds(page.startTick),
            endSeconds = tickToSeconds(page.endTick),
            direction = page.scanLineDirection,
        )
    }

    fun tickToSeconds(tick: Int): Double {
        return tickToSeconds(tick, bpm, timeBase)
    }

    /** Normalised scan line position, 0 = top, 1 = bottom; 0 outside every page. */
    fun scanLineY(timeSeconds: Double): Double {
        val page = pageAt(timeSeconds)
        if (page == null) {
            return 0.0
        }
        val progress = (timeSeconds - page.startSeconds) / (page.endSeconds - page.startSeconds)
        if (page.direction == DIRECTION_TOP_TO_BOTTOM) {
            return progress
        }
        return 1 - progress
    }

    /** Travel direction of the page containing [timeSeconds]; top-to-bottom outside every page. */
    fun pageDirection(timeSeconds: Double): Int {
        val page = pageAt(timeSeconds)
        if (page == null) {
            return DIRECTION_TOP_TO_BOTTOM
        }
        return page.direction
    }

    private fun pageAt(timeSeconds: Double): Page? {
        return pages.firstOrNull { page -> page.contains(timeSeconds) }
    }
}

fun Chart.timing(): ChartTiming {
    return ChartTiming(bpm, timeBase, pageList)
}
