package com.letsmoe.synapse.game

import kotlin.test.Test
import kotlin.test.assertEquals

class PlayerSettingsTest {
    private val storage = InMemorySettingsStorage()
    private val settings = PlayerSettings(storage)

    @Test
    fun volumeDefaultsToFullWhenNothingIsStored() {
        assertEquals(1.0, settings.volume)
    }

    @Test
    fun volumeRoundTripsAStoredLevel() {
        settings.volume = 0.35
        assertEquals(0.35, settings.volume, 1e-9)
    }

    @Test
    fun volumeFallsBackToFullOnACorruptValue() {
        storage.putString("synapse.volume", "not-a-number")
        assertEquals(1.0, settings.volume)
    }

    @Test
    fun calibrationDefaultsToZeroAndRoundTrips() {
        assertEquals(0.0, settings.calibrationSeconds)

        settings.offsetMilliseconds = -45
        assertEquals(-0.045, settings.calibrationSeconds, 1e-9)
        assertEquals(-45, settings.offsetMilliseconds)
    }

    @Test
    fun audiblePositionSubtractsLatencyAndAddsCalibration() {
        assertEquals(9.97, audiblePositionSeconds(10.0, 0.05, 0.02), 1e-9)
    }
}
