package com.letsmoe.synapse.game

/** Tracks the normalised x position of every finger currently down. */
class PointerTracker {
    private val pointerPositionsX = mutableMapOf<Long, Double>()

    val activePointerCount: Int
        get() = pointerPositionsX.size

    fun press(pointerId: Long, x: Double) {
        pointerPositionsX[pointerId] = x
    }

    /** Position only: a moving finger must not re-trigger a press. */
    fun move(pointerId: Long, x: Double) {
        if (!pointerPositionsX.containsKey(pointerId)) {
            return
        }
        pointerPositionsX[pointerId] = x
    }

    /** Returns false when the pointer was not down. */
    fun release(pointerId: Long): Boolean {
        return pointerPositionsX.remove(pointerId) != null
    }

    fun hasPointerNearX(x: Double, radius: Double): Boolean {
        return pointerPositionsX.values.any { pointerX -> kotlin.math.abs(pointerX - x) <= radius }
    }

    fun clear() {
        pointerPositionsX.clear()
    }
}
