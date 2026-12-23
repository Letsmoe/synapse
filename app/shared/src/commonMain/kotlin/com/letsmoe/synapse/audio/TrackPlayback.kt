package com.letsmoe.synapse.audio

import com.letsmoe.synapse.game.SongClock

/**
 * Playback of one decoded track. [positionSeconds] is the audible position
 * (latency compensated and calibrated), so the game engine can be driven by it
 * directly.
 */
interface TrackPlayback : SongClock {
    val isPlaying: Boolean

    val durationSeconds: Double

    /** Linear gain, 0..1. */
    var volume: Double

    fun play()

    fun pause()

    fun resume()

    /** Stops and rewinds to the start. */
    fun stop()

    /** Frees native resources; the instance is unusable afterwards. */
    fun release()
}
