package com.letsmoe.synapse.chart.model

import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/** Zero crossings of the sinc on each side of the kernel centre; more is a steeper low-pass. */
private const val SINC_ZERO_CROSSINGS = 16

/** The low-pass edge as a fraction of the lower Nyquist frequency, leaving room for the transition band. */
private const val CUTOFF_FRACTION = 0.95

/**
 * Polyphase windowed-sinc resampling from [sourceRate] to [targetRate]. The rate ratio is reduced to
 * up / down by the gcd; output sample n sits at input position n * down / up, and each of the up
 * fractional positions has its own Blackman-windowed sinc kernel, low-passed below the lower of the
 * two Nyquist frequencies so downsampling does not alias.
 */
class Resampler(sourceRate: Int, targetRate: Int) {
    private val upFactor: Int
    private val downFactor: Int
    private val halfWidth: Int
    private val phaseKernels: Array<FloatArray>

    init {
        require(sourceRate > 0 && targetRate > 0) { "Sample rates must be positive" }
        val divisor = greatestCommonDivisor(sourceRate, targetRate)
        upFactor = targetRate / divisor
        downFactor = sourceRate / divisor
        val cutoff = min(1.0, upFactor.toDouble() / downFactor) * CUTOFF_FRACTION
        halfWidth = ceil(SINC_ZERO_CROSSINGS / cutoff).toInt()
        phaseKernels = Array(upFactor) { phase -> phaseKernel(phase, cutoff) }
    }

    fun outputLength(inputLength: Int): Int {
        return (inputLength.toLong() * upFactor / downFactor).toInt()
    }

    fun resample(input: FloatArray): FloatArray {
        val output = FloatArray(outputLength(input.size))
        resampleRange(input, output, 0, output.size)
        return output
    }

    /** Fills output[fromIndex until toIndex]; ranges are independent, so callers may split the work across threads. */
    fun resampleRange(input: FloatArray, output: FloatArray, fromIndex: Int, toIndex: Int) {
        if (upFactor == downFactor) {
            input.copyInto(output, fromIndex, fromIndex, toIndex)
            return
        }
        for (outputIndex in fromIndex until toIndex) {
            output[outputIndex] = outputSample(input, outputIndex)
        }
    }

    private fun outputSample(input: FloatArray, outputIndex: Int): Float {
        val position = outputIndex.toLong() * downFactor
        val baseIndex = (position / upFactor).toInt()
        val kernel = phaseKernels[(position % upFactor).toInt()]
        val firstInputIndex = baseIndex - halfWidth + 1
        val firstTap = maxOf(0, -firstInputIndex)
        val lastTap = minOf(kernel.size, input.size - firstInputIndex)
        var sum = 0f

        for (tap in firstTap until lastTap) {
            sum += kernel[tap] * input[firstInputIndex + tap]
        }
        return sum
    }

    /** Taps for input samples baseIndex - halfWidth + 1 .. baseIndex + halfWidth, normalized to unit gain at DC. */
    private fun phaseKernel(phase: Int, cutoff: Double): FloatArray {
        val fraction = phase.toDouble() / upFactor
        val taps = DoubleArray(2 * halfWidth) { tap -> windowedSinc(halfWidth - 1 - tap + fraction, cutoff) }
        val gain = taps.sum()
        return FloatArray(taps.size) { tap -> (taps[tap] / gain).toFloat() }
    }

    private fun windowedSinc(offset: Double, cutoff: Double): Double {
        return cutoff * sinc(cutoff * offset) * blackman(offset / halfWidth)
    }
}

private fun sinc(value: Double): Double {
    if (value == 0.0) {
        return 1.0
    }
    return sin(PI * value) / (PI * value)
}

/** Blackman window over relative positions -1..1, zero outside. */
private fun blackman(relativePosition: Double): Double {
    if (relativePosition <= -1.0 || relativePosition >= 1.0) {
        return 0.0
    }
    return 0.42 + 0.5 * cos(PI * relativePosition) + 0.08 * cos(2 * PI * relativePosition)
}

private fun greatestCommonDivisor(first: Int, second: Int): Int {
    var larger = first
    var smaller = second
    while (smaller != 0) {
        val remainder = larger % smaller
        larger = smaller
        smaller = remainder
    }
    return larger
}
