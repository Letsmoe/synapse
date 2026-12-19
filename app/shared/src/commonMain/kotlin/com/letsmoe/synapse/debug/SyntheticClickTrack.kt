package com.letsmoe.synapse.debug

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/** A decaying 60 Hz kick on every beat; enough for the beat tracker to lock onto. */
object SyntheticClickTrack {
    private const val KICK_FREQUENCY_HERTZ = 60.0
    private const val KICK_DECAY_PER_SECOND = 40.0
    private const val KICK_AMPLITUDE = 0.8

    fun generate(durationSeconds: Int, bpm: Int, sampleRate: Int): FloatArray {
        val beatPeriodSeconds = 60.0 / bpm
        val samples = FloatArray(durationSeconds * sampleRate)

        for (index in samples.indices) {
            val timeSeconds = index.toDouble() / sampleRate
            val secondsSinceBeat = timeSeconds % beatPeriodSeconds
            samples[index] = kickSample(secondsSinceBeat)
        }

        return samples
    }

    private fun kickSample(secondsSinceBeat: Double): Float {
        val envelope = exp(-secondsSinceBeat * KICK_DECAY_PER_SECOND)
        val oscillation = sin(2.0 * PI * KICK_FREQUENCY_HERTZ * secondsSinceBeat)
        return (KICK_AMPLITUDE * envelope * oscillation).toFloat()
    }
}
