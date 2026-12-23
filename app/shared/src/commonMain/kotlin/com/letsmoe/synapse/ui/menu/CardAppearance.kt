package com.letsmoe.synapse.ui.menu

import kotlin.math.abs
import kotlin.math.roundToInt

/** Cards this far from the centre are decoration and must not swallow taps meant for those behind them. */
private const val MAX_TAPPABLE_DISTANCE = 2.6
private const val FOCUS_RAMP_SLOPE = 2.0
private const val LABEL_FADE_START = 0.3
private const val LABEL_FADE_SLOPE = 2.5
private const val BASE_Z_INDEX = 30
private const val Z_INDEX_STEP = 5

class CardAppearance(
    /** Offset from the selected song, which decides what a tap on the card does. */
    val offsetFromSelected: Int,
    val scale: Double,
    val opacity: Double,
    val dim: Double,
    val shift: Double,
    /** Strength of the accent frame; only the card holding the centre has it. */
    val focus: Double,
    /** Strength of the name plate; the centre card's name is spelled out below the stage instead. */
    val label: Double,
    val zIndex: Int,
    val isTappable: Boolean,
)

fun cardAppearance(
    index: Int,
    position: Double,
    selectedIndex: Int,
    metrics: CarouselMetrics,
): CardAppearance {
    val offset = index - position
    val distance = abs(offset)

    return CardAppearance(
        offsetFromSelected = index - selectedIndex,
        scale = interpolateStops(distance, metrics.scaleStops),
        opacity = interpolateStops(distance, OPACITY_STOPS),
        dim = interpolateStops(distance, DIM_STOPS),
        shift = cardShift(offset, metrics),
        focus = unitRamp(1 - distance * FOCUS_RAMP_SLOPE),
        label = unitRamp((distance - LABEL_FADE_START) * LABEL_FADE_SLOPE),
        zIndex = BASE_Z_INDEX - distance.roundToInt() * Z_INDEX_STEP,
        isTappable = distance < MAX_TAPPABLE_DISTANCE,
    )
}

private fun unitRamp(value: Double): Double {
    return clamp(value, 0.0, 1.0)
}
