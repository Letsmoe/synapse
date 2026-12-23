package com.letsmoe.synapse.ui.menu

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sign

/*
 * Geometry of the song carousel.
 *
 * Sizes derive from the stage the carousel was given. Every card occupies a
 * centerSize box and is scaled down to its apparent size, so the stage only
 * animates transforms. All of it is a function of one continuous position in
 * song indexes, which lets a drag pass through the same states the spring
 * settles into.
 */

/** Apparent size of a card, as a fraction of the centre card. */
private const val ADJACENT_RATIO = 0.71
private const val FAR_RATIO = 0.47

/** Gap between neighbouring cards, as a fraction of the centre card. */
private const val ADJACENT_GAP_RATIO = 0.09
private const val FAR_GAP_RATIO = 0.07

/** Share of the stage a centre card may claim in each axis. */
private const val HEIGHT_SHARE = 0.96
private const val WIDTH_SHARE = 0.34

private const val MIN_CENTER_SIZE = 140.0
private const val MAX_CENTER_SIZE = 560.0

class CarouselMetrics(
    val centerSize: Double,
    val stepToAdjacent: Double,
    val stepToFar: Double,
    val scaleStops: List<Double>,
)

val OPACITY_STOPS = listOf(1.0, 0.85, 0.45)
val DIM_STOPS = listOf(0.0, 0.45, 0.62)

/** Sizes the cards to the stage; width matters as well as height, so a wide short stage does not over-promise room. */
fun metricsForStage(stageWidth: Double, stageHeight: Double): CarouselMetrics {
    val centerSize = clamp(
        min(stageHeight * HEIGHT_SHARE, stageWidth * WIDTH_SHARE),
        MIN_CENTER_SIZE,
        MAX_CENTER_SIZE,
    )
    val adjacentSize = centerSize * ADJACENT_RATIO
    val farSize = centerSize * FAR_RATIO

    return CarouselMetrics(
        centerSize = centerSize,
        stepToAdjacent = centerSize / 2 + adjacentSize / 2 + centerSize * ADJACENT_GAP_RATIO,
        stepToFar = adjacentSize / 2 + farSize / 2 + centerSize * FAR_GAP_RATIO,
        scaleStops = listOf(1.0, ADJACENT_RATIO, FAR_RATIO),
    )
}

/** Reads [stops] as values at whole-card distances, interpolating between them and holding the last one beyond. */
fun interpolateStops(distance: Double, stops: List<Double>): Double {
    val top = stops.size - 1
    if (distance >= top) {
        return stops[top]
    }
    val lower = distance.toInt()
    val fraction = distance - lower
    return stops[lower] + (stops[lower + 1] - stops[lower]) * fraction
}

/** Horizontal displacement of a card [offset] songs from the centre; odd and continuous. */
fun cardShift(offset: Double, metrics: CarouselMetrics): Double {
    val distance = abs(offset)
    val direction = sign(offset)
    if (distance <= 1) {
        return direction * distance * metrics.stepToAdjacent
    }
    if (distance <= 2) {
        return direction * (metrics.stepToAdjacent + (distance - 1) * metrics.stepToFar)
    }
    val farSize = metrics.centerSize * FAR_RATIO
    return direction * (metrics.stepToAdjacent + metrics.stepToFar + (distance - 2) * farSize)
}

/** Lets the stage follow a drag past the first or last song at a fraction of the travel, so the ends push back. */
fun withEdgeResistance(index: Double, lastIndex: Int, resistance: Double): Double {
    if (index < 0) {
        return index * resistance
    }
    if (index > lastIndex) {
        return lastIndex + (index - lastIndex) * resistance
    }
    return index
}

fun clamp(value: Double, low: Double, high: Double): Double {
    return min(max(value, low), high)
}
