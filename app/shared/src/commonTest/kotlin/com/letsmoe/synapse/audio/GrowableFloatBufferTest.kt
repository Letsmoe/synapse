package com.letsmoe.synapse.audio

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertSame

class GrowableFloatBufferTest {
    @Test
    fun appendsBeyondTheInitialCapacityInOrder() {
        val buffer = GrowableFloatBuffer(initialCapacity = 2)

        buffer.append(floatArrayOf(1f, 2f, 3f), 3)
        buffer.append(floatArrayOf(4f, 5f, 6f, 7f), 4)

        assertEquals(7, buffer.size)
        assertContentEquals(floatArrayOf(1f, 2f, 3f, 4f, 5f, 6f, 7f), buffer.backingArray().copyOf(buffer.size))
    }

    @Test
    fun appendsOnlyTheRequestedCount() {
        val buffer = GrowableFloatBuffer(initialCapacity = 4)

        buffer.append(floatArrayOf(1f, 2f, 3f), 2)

        assertEquals(2, buffer.size)
        assertContentEquals(floatArrayOf(1f, 2f), buffer.backingArray().copyOf(buffer.size))
    }

    @Test
    fun backingArrayIsHandedOverWithoutCopying() {
        val buffer = GrowableFloatBuffer(initialCapacity = 8)
        buffer.append(floatArrayOf(1f, 2f), 2)

        assertSame(buffer.backingArray(), buffer.backingArray())
        assertEquals(8, buffer.backingArray().size)
    }

    @Test
    fun zeroInitialCapacityStillGrows() {
        val buffer = GrowableFloatBuffer(initialCapacity = 0)

        buffer.append(floatArrayOf(1f, 2f, 3f), 3)

        assertContentEquals(floatArrayOf(1f, 2f, 3f), buffer.backingArray().copyOf(buffer.size))
    }
}
