package com.letsmoe.synapse.chart.model

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ResamplerTest {
    private fun sine(frequency: Double, sampleRate: Int, sampleCount: Int): FloatArray {
        return FloatArray(sampleCount) { index -> sin(2 * PI * frequency * index / sampleRate).toFloat() }
    }

    /** Amplitude of [frequency] in [samples], measured away from the edges by projecting onto a sine and a cosine. */
    private fun amplitudeAt(samples: FloatArray, frequency: Double, sampleRate: Int): Double {
        val edge = samples.size / 10
        var sineSum = 0.0
        var cosineSum = 0.0
        for (index in edge until samples.size - edge) {
            val phase = 2 * PI * frequency * index / sampleRate
            sineSum += samples[index] * sin(phase)
            cosineSum += samples[index] * cos(phase)
        }
        val count = samples.size - 2 * edge
        return 2 * sqrt(sineSum * sineSum + cosineSum * cosineSum) / count
    }

    private fun rootMeanSquare(samples: FloatArray): Double {
        val edge = samples.size / 10
        var sum = 0.0
        for (index in edge until samples.size - edge) {
            sum += samples[index].toDouble() * samples[index]
        }
        return sqrt(sum / (samples.size - 2 * edge))
    }

    @Test
    fun outputLengthScalesByTheRateRatio() {
        assertEquals(24000, Resampler(44100, 24000).outputLength(44100))
        assertEquals(12000, Resampler(48000, 24000).outputLength(24000))
    }

    @Test
    fun aToneBelowTheNewNyquistKeepsItsFrequencyAndLevel() {
        for (sourceRate in listOf(44100, 48000, 22050)) {
            val resampled = Resampler(sourceRate, 24000).resample(sine(1000.0, sourceRate, sourceRate / 2))

            assertEquals(1.0, amplitudeAt(resampled, 1000.0, 24000), 0.01, "from $sourceRate Hz")
            assertEquals(sqrt(0.5), rootMeanSquare(resampled), 0.01, "from $sourceRate Hz")
        }
    }

    @Test
    fun aToneAboveTheNewNyquistIsFilteredOutInsteadOfAliasing() {
        val resampled = Resampler(44100, 24000).resample(sine(18000.0, 44100, 22050))

        // Without the low-pass, 18 kHz would fold to 6 kHz at full level.
        assertTrue(amplitudeAt(resampled, 6000.0, 24000) < 0.003)
        assertTrue(rootMeanSquare(resampled) < 0.003)
    }

    @Test
    fun aToneJustInsideThePassbandSurvives() {
        val resampled = Resampler(48000, 24000).resample(sine(8000.0, 48000, 24000))

        assertEquals(1.0, amplitudeAt(resampled, 8000.0, 24000), 0.01)
    }

    @Test
    fun equalRatesCopyTheSamples() {
        val samples = floatArrayOf(0.1f, -0.2f, 0.3f)

        assertContentEquals(samples, Resampler(24000, 24000).resample(samples))
    }
}
