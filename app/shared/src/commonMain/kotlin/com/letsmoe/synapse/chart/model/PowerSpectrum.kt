package com.letsmoe.synapse.chart.model

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Power spectrum |X[k]|^2, k = 0..size / 2, of a real frame by an iterative radix-2 FFT.
 * Holds scratch buffers, so each thread needs its own instance.
 */
class PowerSpectrum(private val size: Int) {
    private val cosines = DoubleArray(size / 2) { index -> cos(2 * PI * index / size) }
    private val sines = DoubleArray(size / 2) { index -> sin(2 * PI * index / size) }
    private val bitReversed = IntArray(size) { index -> reverseBits(index, size) }
    private val real = DoubleArray(size)
    private val imaginary = DoubleArray(size)

    init {
        require(size >= 2 && size and (size - 1) == 0) { "FFT size must be a power of two" }
    }

    /** Writes size / 2 + 1 powers of [frame] (length [size]) into [power]. */
    fun compute(frame: DoubleArray, power: DoubleArray) {
        for (index in 0 until size) {
            real[index] = frame[bitReversed[index]]
            imaginary[index] = 0.0
        }
        var blockSize = 2
        while (blockSize <= size) {
            butterflies(blockSize)
            blockSize *= 2
        }
        for (bin in 0..size / 2) {
            power[bin] = real[bin] * real[bin] + imaginary[bin] * imaginary[bin]
        }
    }

    /** One radix-2 stage: combines pairs of half blocks into blocks of [blockSize], with twiddles e^(-2 pi i k / blockSize). */
    private fun butterflies(blockSize: Int) {
        val halfBlock = blockSize / 2
        val twiddleStride = size / blockSize
        for (pairIndex in 0 until size / 2) {
            val offsetInBlock = pairIndex % halfBlock
            val even = (pairIndex / halfBlock) * blockSize + offsetInBlock
            butterfly(even, even + halfBlock, offsetInBlock * twiddleStride)
        }
    }

    private fun butterfly(even: Int, odd: Int, twiddleIndex: Int) {
        val twiddleReal = cosines[twiddleIndex]
        val twiddleImaginary = -sines[twiddleIndex]
        val oddReal = real[odd] * twiddleReal - imaginary[odd] * twiddleImaginary
        val oddImaginary = real[odd] * twiddleImaginary + imaginary[odd] * twiddleReal
        real[odd] = real[even] - oddReal
        imaginary[odd] = imaginary[even] - oddImaginary
        real[even] += oddReal
        imaginary[even] += oddImaginary
    }
}

private fun reverseBits(index: Int, size: Int): Int {
    var reversed = 0
    var remaining = index
    var bit = size / 2
    while (bit > 0) {
        reversed = reversed or ((remaining and 1) * bit)
        remaining = remaining shr 1
        bit /= 2
    }
    return reversed
}
