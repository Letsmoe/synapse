package com.letsmoe.synapse.game

import kotlin.math.floor

private const val CALIBRATION_STORAGE_KEY = "synapse.calibrationSeconds"
private const val VOLUME_STORAGE_KEY = "synapse.volume"
private const val DEFAULT_VOLUME = 1.0
private const val DEFAULT_CALIBRATION_SECONDS = 0.0
private const val MILLISECONDS_PER_SECOND = 1000

/** Key-value persistence supplied by the platform. */
interface SettingsStorage {
    fun getString(key: String): String?

    fun putString(key: String, value: String)
}

class InMemorySettingsStorage : SettingsStorage {
    private val values = mutableMapOf<String, String>()

    override fun getString(key: String): String? {
        return values[key]
    }

    override fun putString(key: String, value: String) {
        values[key] = value
    }
}

/** Player-tunable audio settings, persisted through [storage]. */
class PlayerSettings(private val storage: SettingsStorage) {
    /** Master output level, 0 to 1. */
    var volume: Double
        get() = readNumber(VOLUME_STORAGE_KEY, DEFAULT_VOLUME)
        set(level) = storage.putString(VOLUME_STORAGE_KEY, level.toString())

    /**
     * Player-tuned offset applied on top of the measured hardware latency.
     * Positive values advance the clock, which makes the engine judge notes
     * earlier: the correction when a player consistently hits late.
     */
    var calibrationSeconds: Double
        get() = readNumber(CALIBRATION_STORAGE_KEY, DEFAULT_CALIBRATION_SECONDS)
        set(seconds) = storage.putString(CALIBRATION_STORAGE_KEY, seconds.toString())

    var offsetMilliseconds: Int
        get() = floor(calibrationSeconds * MILLISECONDS_PER_SECOND + 0.5).toInt()
        set(milliseconds) {
            calibrationSeconds = milliseconds.toDouble() / MILLISECONDS_PER_SECOND
        }

    private fun readNumber(key: String, fallback: Double): Double {
        val stored = storage.getString(key)
        if (stored == null) {
            return fallback
        }
        val parsed = stored.toDoubleOrNull()
        if (parsed == null || parsed.isNaN()) {
            return fallback
        }
        return parsed
    }
}
