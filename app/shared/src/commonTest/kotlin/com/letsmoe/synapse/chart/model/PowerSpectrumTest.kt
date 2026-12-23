package com.letsmoe.synapse.chart.model

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

class PowerSpectrumTest {
    private fun directPower(frame: DoubleArray, bin: Int): Double {
        var real = 0.0
        var imaginary = 0.0
        for (index in frame.indices) {
            val phase = 2 * PI * bin * index / frame.size
            real += frame[index] * cos(phase)
            imaginary -= frame[index] * sin(phase)
        }
        return real * real + imaginary * imaginary
    }

    @Test
    fun matchesADirectDiscreteFourierTransform() {
        val random = Random(7)
        val frame = DoubleArray(64) { random.nextDouble(-1.0, 1.0) }
        val power = DoubleArray(33)

        PowerSpectrum(64).compute(frame, power)

        for (bin in 0..32) {
            assertEquals(directPower(frame, bin), power[bin], 1e-9, "bin $bin")
        }
    }
}
