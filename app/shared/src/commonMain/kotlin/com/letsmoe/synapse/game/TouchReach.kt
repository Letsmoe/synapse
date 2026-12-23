package com.letsmoe.synapse.game

import kotlin.math.hypot

/**
 * How far from a note's centre a touch still counts, in normalised x and y.
 * The two reaches span an ellipse, which is a circle on screen when both come
 * from the same length in pixels.
 */
class TouchReach(val x: Double, val y: Double) {
    /** 0 at the centre, 1 on the edge of the reach, above 1 outside it. */
    fun distanceFraction(distanceX: Double, distanceY: Double): Double {
        return hypot(distanceX / x, distanceY / y)
    }

    fun contains(distanceX: Double, distanceY: Double): Boolean {
        return distanceFraction(distanceX, distanceY) <= 1
    }
}
