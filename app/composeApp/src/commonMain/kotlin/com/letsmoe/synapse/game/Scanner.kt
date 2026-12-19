package com.letsmoe.synapse.game

/** Scan line position and travel direction for the current song time. */
class Scanner(private val timing: ChartTiming) {
    var scanLineY = 0.0
        private set

    var direction = DIRECTION_TOP_TO_BOTTOM
        private set

    fun update(elapsedSeconds: Double) {
        scanLineY = timing.scanLineY(elapsedSeconds)
        direction = timing.pageDirection(elapsedSeconds)
    }
}
