package com.letsmoe.synapse.audio

private const val GROWTH_FACTOR = 1.25

/** Append-only float storage for decoders that do not know the final length up front. */
class GrowableFloatBuffer(initialCapacity: Int) {
    private var storage = FloatArray(maxOf(initialCapacity, 1))

    var size = 0
        private set

    fun append(source: FloatArray, count: Int) {
        require(count <= source.size) { "Count $count exceeds the source size ${source.size}" }
        ensureCapacity(size + count)
        source.copyInto(storage, destinationOffset = size, startIndex = 0, endIndex = count)
        size += count
    }

    /**
     * The backing array, whose first [size] values are valid. Handing it over
     * avoids a trimming copy of a buffer that can fill most of the heap.
     */
    fun backingArray(): FloatArray {
        return storage
    }

    private fun ensureCapacity(requiredCapacity: Int) {
        if (requiredCapacity <= storage.size) {
            return
        }

        val grownCapacity = (storage.size * GROWTH_FACTOR).toInt()
        storage = storage.copyOf(maxOf(requiredCapacity, grownCapacity))
    }
}
