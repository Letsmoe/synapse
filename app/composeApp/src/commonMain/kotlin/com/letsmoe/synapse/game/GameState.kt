package com.letsmoe.synapse.game

/** Score and playback state the HUD reads. Mutated in place by the engine. */
class GameState {
    var score = 0
    var combo = 0
    var maxCombo = 0

    /** Throughput percentage, rounded to two decimals. */
    var throughputPercent = INITIAL_THROUGHPUT_PERCENT
    var perfects = 0
    var goods = 0
    var bads = 0
    var misses = 0

    /** Song time in seconds. */
    var elapsedSeconds = 0.0

    /** Normalised scan line position, 0 = top, 1 = bottom. */
    var scanLineY = 0.0
    var running = false
    var paused = false
    var finished = false

    fun reset() {
        score = 0
        combo = 0
        maxCombo = 0
        throughputPercent = INITIAL_THROUGHPUT_PERCENT
        perfects = 0
        goods = 0
        bads = 0
        misses = 0
        elapsedSeconds = 0.0
        scanLineY = 0.0
        running = false
        paused = false
        finished = false
    }

    val judgedCount: Int
        get() = perfects + goods + bads + misses

    private companion object {
        const val INITIAL_THROUGHPUT_PERCENT = 100.0
    }
}
