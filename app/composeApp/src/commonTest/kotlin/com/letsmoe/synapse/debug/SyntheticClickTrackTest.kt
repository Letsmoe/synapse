package com.letsmoe.synapse.debug

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SyntheticClickTrackTest {
    private val sampleRate = 22050
    private val bpm = 120

    @Test
    fun trackLengthMatchesDurationAndSampleRate() {
        val samples = SyntheticClickTrack.generate(durationSeconds = 4, bpm = bpm, sampleRate = sampleRate)

        assertEquals(4 * sampleRate, samples.size)
    }

    @Test
    fun samplesStayWithinUnitRange() {
        val samples = SyntheticClickTrack.generate(durationSeconds = 4, bpm = bpm, sampleRate = sampleRate)

        assertTrue(samples.all { abs(it) <= 1f })
    }

    @Test
    fun kickEnergyRestartsOnEveryBeat() {
        val samples = SyntheticClickTrack.generate(durationSeconds = 4, bpm = bpm, sampleRate = sampleRate)
        val samplesPerBeat = sampleRate * 60 / bpm
        val quarterBeat = samplesPerBeat / 4

        for (beat in 1 until 8) {
            val beatStart = beat * samplesPerBeat
            val energyAfterBeat = peakMagnitude(samples, beatStart, beatStart + quarterBeat)
            val energyBeforeNextBeat = peakMagnitude(samples, beatStart + samplesPerBeat - quarterBeat, beatStart + samplesPerBeat - 1)

            assertTrue(energyAfterBeat > 10 * energyBeforeNextBeat)
        }
    }

    private fun peakMagnitude(samples: FloatArray, fromIndex: Int, toIndex: Int): Float {
        var peak = 0f

        for (index in fromIndex until toIndex) {
            peak = maxOf(peak, abs(samples[index]))
        }

        return peak
    }
}
