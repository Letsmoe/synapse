package com.letsmoe.synapse.audio

import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** At this rate one frame is exactly 1000 microseconds. */
private const val SAMPLE_RATE = 1000
private const val CHANNEL_COUNT = 2
private const val MICROSECONDS_PER_FRAME = 1000L

class SegmentStitchingTest {
    private val whole = DecodedTrack(signal(frameCount = 6000), CHANNEL_COUNT, SAMPLE_RATE)

    @Test
    fun overlappingSegmentsJoinIntoTheWholeTrack() {
        val first = slice(0, 2500)
        val later = listOf(segmentAt(2000, 4600), segmentAt(4000, 6000))

        val joined = stitchSegments(first, later, timestampOffsetFrames = 0)

        assertEquals(whole.frameCount, joined.frameCount)
        assertContentEquals(whole.interleavedSamples, joined.interleavedSamples.copyOf(joined.frameCount * CHANNEL_COUNT))
    }

    @Test
    fun timestampOffsetShiftsLaterSegments() {
        val delayFrames = 312
        val first = slice(0, 2500)
        val laterStartFrame = 2000
        val timestampMicroseconds = (laterStartFrame + delayFrames) * MICROSECONDS_PER_FRAME
        val later = listOf(DecodedSegment(slice(laterStartFrame, 6000), timestampMicroseconds))

        val joined = stitchSegments(first, later, timestampOffsetFrames = -delayFrames.toLong())

        assertContentEquals(whole.interleavedSamples, joined.interleavedSamples.copyOf(joined.frameCount * CHANNEL_COUNT))
    }

    @Test
    fun aTimestampOffByAFrameIsCorrectedByMatchingSamples() {
        val first = slice(0, 2500)
        val misplacedTimestamp = 2001 * MICROSECONDS_PER_FRAME
        val later = listOf(DecodedSegment(slice(2000, 6000), misplacedTimestamp))

        val joined = stitchSegments(first, later, timestampOffsetFrames = 0)

        assertEquals(whole.frameCount, joined.frameCount)
        assertContentEquals(whole.interleavedSamples, joined.interleavedSamples.copyOf(joined.frameCount * CHANNEL_COUNT))
    }

    @Test
    fun aGapBetweenSegmentsIsRejected() {
        val first = slice(0, 2000)
        val later = listOf(segmentAt(3000, 6000))

        assertFailsWith<IllegalArgumentException> { stitchSegments(first, later, timestampOffsetFrames = 0) }
    }

    @Test
    fun segmentsWithDifferentSampleRatesAreRejected() {
        val first = slice(0, 2500)
        val otherRate = DecodedTrack(slice(2000, 6000).interleavedSamples, CHANNEL_COUNT, SAMPLE_RATE * 2)
        val later = listOf(DecodedSegment(otherRate, 2000 * MICROSECONDS_PER_FRAME))

        assertFailsWith<IllegalArgumentException> { stitchSegments(first, later, timestampOffsetFrames = 0) }
    }

    private fun segmentAt(fromFrame: Int, toFrame: Int): DecodedSegment {
        return DecodedSegment(slice(fromFrame, toFrame), fromFrame * MICROSECONDS_PER_FRAME)
    }

    private fun slice(fromFrame: Int, toFrame: Int): DecodedTrack {
        val samples = whole.interleavedSamples.copyOfRange(fromFrame * CHANNEL_COUNT, toFrame * CHANNEL_COUNT)
        return DecodedTrack(samples, CHANNEL_COUNT, SAMPLE_RATE)
    }
}

/** Two channels of an aperiodic signal, so only the right alignment matches. */
private fun signal(frameCount: Int): FloatArray {
    return FloatArray(frameCount * CHANNEL_COUNT) { index -> sin(index * 0.37f + sin(index * 0.011f) * 5f) * 0.5f }
}
