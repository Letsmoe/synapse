package com.letsmoe.synapse.chart.model

import kotlin.math.PI
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class LogMelSpectrogramTest {
    private val audio = manifestSpec().audio

    /** Three tones, dropping to a quarter of their level halfway through 0.5 s at 24 kHz. */
    private fun testSignal(): FloatArray {
        return FloatArray(12000) { index -> (tonesAt(index / 24000.0) * levelAt(index)).toFloat() }
    }

    private fun tonesAt(time: Double): Double {
        return 0.5 * sin(2 * PI * 440 * time) + 0.3 * sin(2 * PI * 3100 * time) + 0.1 * sin(2 * PI * 9500 * time)
    }

    private fun levelAt(index: Int): Double {
        if (index < 6000) {
            return 1.0
        }
        return 0.25
    }

    @Test
    fun matchesThePythonLogMelOfTheTrainingPipeline() {
        val samples = testSignal()
        val spectrogram = LogMelSpectrogram(audio)
        val frameCount = spectrogram.frameCount(samples.size)
        val values = FloatArray(frameCount * audio.melBands)
        spectrogram.computeFrames(samples, values, 0, frameCount)

        // compute_log_mel(signal, cpu) of training/src/synapse_model/audio.py for the same signal, at these bands.
        val bands = listOf(0, 5, 12, 20, 40, 46, 60, 74, 79)
        val expectedByFrame = mapOf(
            0 to floatArrayOf(3.2483f, 3.7763f, 8.5260f, 1.3660f, 1.0146f, 8.0357f, -1.0986f, 5.9216f, -0.0053f),
            10 to floatArrayOf(-11.1603f, -7.1711f, 9.5716f, -9.3780f, -12.7235f, 8.8385f, -13.8112f, 6.6428f, -13.8144f),
            25 to floatArrayOf(2.6729f, 3.2009f, 8.7680f, 0.7907f, 0.4393f, 8.1494f, -1.6740f, 5.9955f, -0.5807f),
            50 to floatArrayOf(0.4757f, 1.0037f, 5.7534f, -1.4066f, -1.7580f, 5.2631f, -3.8711f, 3.1490f, -2.7779f),
        )
        assertEquals(51, frameCount)
        for ((frame, expected) in expectedByFrame) {
            val actual = bands.map { band -> values[frame * audio.melBands + band] }
            // The Python reference runs in float32, which alone differs from float64 by up to 1e-3 here.
            expected.forEachIndexed { index, value -> assertEquals(value, actual[index], 2e-3f, "frame $frame band ${bands[index]}") }
        }
    }

    @Test
    fun framesComputedInPiecesEqualOnePass() {
        val samples = testSignal()
        val spectrogram = LogMelSpectrogram(audio)
        val frameCount = spectrogram.frameCount(samples.size)
        val onePass = FloatArray(frameCount * audio.melBands)
        val pieces = FloatArray(frameCount * audio.melBands)

        spectrogram.computeFrames(samples, onePass, 0, frameCount)
        spectrogram.computeFrames(samples, pieces, 0, 20)
        spectrogram.computeFrames(samples, pieces, 20, frameCount)

        assertContentEquals(onePass, pieces)
    }

    @Test
    fun spansOutsideTheSongAreSilence() {
        val frames = LogMelFrames(FloatArray(3 * 2) { index -> index.toFloat() }, frameCount = 3, melBands = 2)

        val span = frames.span(firstFrame = -1, spanFrames = 5, silenceValue = -9f)

        assertContentEquals(floatArrayOf(-9f, -9f, 0f, 1f, 2f, 3f, 4f, 5f, -9f, -9f), span)
    }
}
