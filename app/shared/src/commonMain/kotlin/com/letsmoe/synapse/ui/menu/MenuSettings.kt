package com.letsmoe.synapse.ui.menu

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import com.letsmoe.synapse.game.PlayerSettings
import kotlin.math.floor

private const val PERCENT = 100.0

/**
 * The settings sliders' values, mirrored from [PlayerSettings] so the UI
 * observes them, with every change written straight back.
 */
class MenuSettings(private val playerSettings: PlayerSettings) {
    var volumePercent by mutableIntStateOf(floor(playerSettings.volume * PERCENT + 0.5).toInt())
        private set
    var offsetMilliseconds by mutableIntStateOf(playerSettings.offsetMilliseconds)
        private set

    fun changeVolumePercent(percent: Int) {
        volumePercent = percent
        playerSettings.volume = percent / PERCENT
    }

    fun changeOffsetMilliseconds(milliseconds: Int) {
        offsetMilliseconds = milliseconds
        playerSettings.offsetMilliseconds = milliseconds
    }
}

/** The slider value under a pointer at [positionPixels] along a track [widthPixels] wide, snapped to [step]. */
fun sliderValueAt(positionPixels: Float, widthPixels: Float, minimum: Int, maximum: Int, step: Int): Int {
    if (widthPixels <= 0f) {
        return minimum
    }
    val fraction = (positionPixels / widthPixels).coerceIn(0f, 1f)
    val raw = minimum + fraction * (maximum - minimum)
    val snapped = minimum + floor((raw - minimum) / step + 0.5f).toInt() * step
    return snapped.coerceIn(minimum, maximum)
}

fun sliderFraction(value: Int, minimum: Int, maximum: Int): Float {
    return ((value - minimum).toFloat() / (maximum - minimum)).coerceIn(0f, 1f)
}
