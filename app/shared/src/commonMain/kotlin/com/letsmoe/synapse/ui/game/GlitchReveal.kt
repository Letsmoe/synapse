package com.letsmoe.synapse.ui.game

/**
 * A word sliced in like a bad signal locking on: it is cut into horizontal
 * bands that appear in a scrambled order, each knocked sideways by an offset
 * that settles to zero by the end of [REVEAL_MILLIS].
 */
object GlitchReveal {
    const val SLICE_COUNT = 6
    const val REVEAL_MILLIS = 150f

    /** All bands are in by this share of the reveal; the rest of it lets the offsets settle. */
    private const val ARRIVAL_SHARE = 0.55f

    /** Widest sideways offset, as a share of the word's height. */
    private const val MAX_SHIFT_SHARE = 0.9f

    fun isRevealing(ageMillis: Float): Boolean {
        return ageMillis < REVEAL_MILLIS
    }

    /** Band [slice] shows from its arrival time on; the order is scrambled per [seed] but stable across frames. */
    fun isSliceVisible(slice: Int, seed: Int, ageMillis: Float): Boolean {
        val arrivalMillis = arrivalRank(slice, seed) * REVEAL_MILLIS * ARRIVAL_SHARE / SLICE_COUNT
        return ageMillis >= arrivalMillis
    }

    /** Sideways offset of band [slice] for a word [height] tall; it shrinks to 0 as the reveal ends. */
    fun sliceShift(slice: Int, seed: Int, ageMillis: Float, height: Float): Float {
        val remaining = (1 - ageMillis / REVEAL_MILLIS).coerceIn(0f, 1f)
        val direction = signedJitter(seed, slice)
        return direction * height * MAX_SHIFT_SHARE * remaining * remaining
    }

    /** Position of [slice] in the arrival order: a rotation of the bands by a seed-chosen stride, so no two share a rank. */
    fun arrivalRank(slice: Int, seed: Int): Int {
        val stride = STRIDES[seed.mod(STRIDES.size)]
        val start = (seed / STRIDES.size).mod(SLICE_COUNT)
        return (start + slice * stride).mod(SLICE_COUNT)
    }

    /** Strides coprime with [SLICE_COUNT], so every one visits every rank once. */
    private val STRIDES = intArrayOf(1, 5)

    private fun signedJitter(seed: Int, slice: Int): Float {
        val mixed = (seed * 83492791) xor (slice * 2654435761.toInt())
        return ((mixed ushr 8) and 0xFFFF) / 32768f - 1f
    }
}
