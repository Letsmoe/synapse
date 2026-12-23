package com.letsmoe.synapse.game

/** Tracks the normalised position of every finger currently down. */
class PointerTracker {
    private val pointerPositions = mutableMapOf<Long, PointerPosition>()

    val activePointerCount: Int
        get() = pointerPositions.size

    fun press(pointerId: Long, x: Double, y: Double) {
        pointerPositions[pointerId] = PointerPosition(x, y)
    }

    /** Position only: a moving finger must not re-trigger a press. */
    fun move(pointerId: Long, x: Double, y: Double) {
        if (!pointerPositions.containsKey(pointerId)) {
            return
        }
        pointerPositions[pointerId] = PointerPosition(x, y)
    }

    /** Returns false when the pointer was not down. */
    fun release(pointerId: Long): Boolean {
        return pointerPositions.remove(pointerId) != null
    }

    fun hasPointerNear(x: Double, y: Double, reach: TouchReach): Boolean {
        return pointerPositions.values.any { position -> reach.contains(position.x - x, position.y - y) }
    }

    /** The finger closest to the point within [reach], other than [excludedPointerIds]; null when there is none. */
    fun closestPointerNear(x: Double, y: Double, reach: TouchReach, excludedPointerIds: Set<Long>): TrackedPointer? {
        val candidates = pointerPositions.filterKeys { pointerId -> pointerId !in excludedPointerIds }
        val closest = candidates.minByOrNull { (_, position) -> reach.distanceFraction(position.x - x, position.y - y) }
        if (closest == null || !reach.contains(closest.value.x - x, closest.value.y - y)) {
            return null
        }
        return TrackedPointer(closest.key, closest.value.x, closest.value.y)
    }

    fun clear() {
        pointerPositions.clear()
    }
}

class TrackedPointer(val id: Long, val x: Double, val y: Double)

private class PointerPosition(val x: Double, val y: Double)
