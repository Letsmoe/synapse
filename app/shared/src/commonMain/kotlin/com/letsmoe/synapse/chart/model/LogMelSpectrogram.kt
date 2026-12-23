package com.letsmoe.synapse.chart.model

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

private const val LOWEST_MEL_HERTZ = 30.0
private const val LOG_FLOOR = 1e-6

/** A song's log-mel frames, row-major: frame i's bands start at i * melBands. */
class LogMelFrames(val values: FloatArray, val frameCount: Int, val melBands: Int) {
    /** [spanFrames] frames from [firstFrame], row-major; frames outside the song are [silenceValue]. */
    fun span(firstFrame: Int, spanFrames: Int, silenceValue: Float): FloatArray {
        val span = FloatArray(spanFrames * melBands) { silenceValue }
        val sourceStart = max(0, firstFrame)
        val sourceEnd = min(this.frameCount, firstFrame + spanFrames)
        if (sourceEnd > sourceStart) {
            values.copyInto(span, (sourceStart - firstFrame) * melBands, sourceStart * melBands, sourceEnd * melBands)
        }
        return span
    }
}

/** One triangular mel filter: its weights for FFT bins firstBin until firstBin + weights.size. */
private class MelFilter(val firstBin: Int, val weights: DoubleArray)

/**
 * Log-mel frames matching training/src/synapse_model/audio.py: Hann-windowed FFT power, HTK mel
 * filters from 30 Hz to Nyquist, natural log of mel power + 1e-6. Frame i is centred on sample
 * i * hopLength (the song is zero padded by fftSize / 2 on both sides), and a song of n samples
 * has n / hopLength + 1 frames.
 */
class LogMelSpectrogram(private val audio: ModelAudioSpec) {
    private val window = DoubleArray(audio.fftSize) { index -> 0.5 - 0.5 * cos(2 * PI * index / audio.fftSize) }
    private val filters = melFilters()

    fun frameCount(sampleCount: Int): Int {
        return sampleCount / audio.hopLength + 1
    }

    /** Writes frames [fromFrame] until [toFrame] of [samples] into [output] (frameCount * melBands values). */
    fun computeFrames(samples: FloatArray, output: FloatArray, fromFrame: Int, toFrame: Int) {
        val spectrum = PowerSpectrum(audio.fftSize)
        val frame = DoubleArray(audio.fftSize)
        val power = DoubleArray(audio.fftSize / 2 + 1)
        for (frameIndex in fromFrame until toFrame) {
            fillWindowedFrame(samples, frameIndex, frame)
            spectrum.compute(frame, power)
            writeMelBands(power, output, frameIndex * audio.melBands)
        }
    }

    private fun fillWindowedFrame(samples: FloatArray, frameIndex: Int, frame: DoubleArray) {
        val firstSample = frameIndex * audio.hopLength - audio.fftSize / 2
        for (offset in 0 until audio.fftSize) {
            frame[offset] = sampleOrZero(samples, firstSample + offset) * window[offset]
        }
    }

    private fun writeMelBands(power: DoubleArray, output: FloatArray, outputOffset: Int) {
        for (band in filters.indices) {
            output[outputOffset + band] = ln(filterEnergy(filters[band], power) + LOG_FLOOR).toFloat()
        }
    }

    private fun filterEnergy(filter: MelFilter, power: DoubleArray): Double {
        var energy = 0.0
        for (offset in filter.weights.indices) {
            energy += filter.weights[offset] * power[filter.firstBin + offset]
        }
        return energy
    }

    private fun melFilters(): List<MelFilter> {
        val binCount = audio.fftSize / 2 + 1
        val nyquist = audio.sampleRate / 2.0
        val lowestMel = hertzToMel(LOWEST_MEL_HERTZ)
        val melStep = (hertzToMel(nyquist) - lowestMel) / (audio.melBands + 1)
        val edgeHertz = DoubleArray(audio.melBands + 2) { edge -> melToHertz(lowestMel + edge * melStep) }
        val binHertz = DoubleArray(binCount) { bin -> bin * nyquist / (binCount - 1) }
        return List(audio.melBands) { band -> melFilter(binHertz, edgeHertz[band], edgeHertz[band + 1], edgeHertz[band + 2]) }
    }

    private fun melFilter(binHertz: DoubleArray, lower: Double, center: Double, upper: Double): MelFilter {
        val weights = DoubleArray(binHertz.size) { bin -> triangleWeight(binHertz[bin], lower, center, upper) }
        val firstBin = weights.indexOfFirst { weight -> weight > 0.0 }
        if (firstBin < 0) {
            return MelFilter(0, DoubleArray(0))
        }
        val lastBin = weights.indexOfLast { weight -> weight > 0.0 }
        return MelFilter(firstBin, weights.copyOfRange(firstBin, lastBin + 1))
    }
}

private fun triangleWeight(hertz: Double, lower: Double, center: Double, upper: Double): Double {
    val rising = (hertz - lower) / (center - lower)
    val falling = (upper - hertz) / (upper - center)
    return max(0.0, min(rising, falling))
}

private fun sampleOrZero(samples: FloatArray, index: Int): Double {
    if (index < 0 || index >= samples.size) {
        return 0.0
    }
    return samples[index].toDouble()
}

private fun hertzToMel(hertz: Double): Double {
    return 2595.0 * log10(1.0 + hertz / 700.0)
}

private fun melToHertz(mel: Double): Double {
    return 700.0 * (10.0.pow(mel / 2595.0) - 1.0)
}
