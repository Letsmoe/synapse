package com.letsmoe.synapse.audio

/** An audio file streamed from its source for a menu preview, without decoding it up front. */
interface PreviewAudio {
    val durationMillis: Long

    val positionMillis: Long

    fun seekTo(millis: Long)

    fun start()

    /** Linear gain, 0..1. */
    fun setGain(gain: Float)

    /** Stops playback and frees the stream; the instance is unusable afterwards. */
    fun release()
}
