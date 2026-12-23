package com.letsmoe.synapse.audio

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class Pcm16ConversionTest {
    @Test
    fun fullScaleMapsToTheUnitRange() {
        val destination = FloatArray(3)

        convertPcm16ToFloat(shortArrayOf(Short.MIN_VALUE, 0, Short.MAX_VALUE), 3, destination)

        assertEquals(-1f, destination[0])
        assertEquals(0f, destination[1])
        assertEquals(32767f / 32768f, destination[2])
    }

    @Test
    fun midScaleIsHalf() {
        val destination = FloatArray(2)

        convertPcm16ToFloat(shortArrayOf(16384, -16384), 2, destination)

        assertEquals(0.5f, destination[0])
        assertEquals(-0.5f, destination[1])
    }

    @Test
    fun onlyTheRequestedCountIsConverted() {
        val destination = FloatArray(3) { 7f }

        convertPcm16ToFloat(shortArrayOf(16384, 16384, 16384), 2, destination)

        assertEquals(7f, destination[2])
    }

    @Test
    fun rejectsACountBeyondEitherArray() {
        assertFailsWith<IllegalArgumentException> {
            convertPcm16ToFloat(shortArrayOf(1, 2), 3, FloatArray(3))
        }
        assertFailsWith<IllegalArgumentException> {
            convertPcm16ToFloat(shortArrayOf(1, 2, 3), 3, FloatArray(2))
        }
    }
}
