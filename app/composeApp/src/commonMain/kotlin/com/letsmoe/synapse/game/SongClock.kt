package com.letsmoe.synapse.game

/**
 * The clock the engine is driven by. Implementations report the position of
 * the audio the player is hearing right now, not the decode cursor, so judging
 * tracks what is audible.
 */
interface SongClock {
    val positionSeconds: Double
}

/**
 * Position of the audible audio: the raw playback position minus the output
 * pipeline latency, plus the player's calibration offset.
 */
fun audiblePositionSeconds(
    rawPositionSeconds: Double,
    outputLatencySeconds: Double,
    calibrationSeconds: Double,
): Double {
    return rawPositionSeconds - outputLatencySeconds + calibrationSeconds
}
