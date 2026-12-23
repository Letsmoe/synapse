package com.letsmoe.synapse.audio

import kotlin.math.abs

private const val MICROSECONDS_PER_SECOND = 1_000_000L

/** Timestamps are whole microseconds, so the frame they name can be off by one or two. */
private const val ALIGNMENT_SEARCH_FRAMES = 8
private const val ALIGNMENT_COMPARE_FRAMES = 1024
private const val ALIGNMENT_MINIMUM_FRAMES = 64

/**
 * A stretch of a track decoded on its own. [startMicroseconds] is the container timestamp of its
 * first frame.
 */
class DecodedSegment(val track: DecodedTrack, val startMicroseconds: Long)

/**
 * Joins [laterSegments], decoded in parallel, onto [firstSegment], which was decoded from the
 * track's start and so defines every sample position. [timestampOffsetFrames] is the first
 * segment's frame index minus its timestamp in frames, which absorbs decoder delay such as Opus
 * pre-skip; a later segment lands where one sequential decode would have put it. That estimate is
 * refined to the nearby frame where the segment's opening samples best match the previous
 * segment's overlapping tail. Where segments overlap, the earlier one is cut.
 *
 * Throws [IllegalArgumentException] when the segments disagree on format, are out of order or
 * leave a gap, so the caller can decode sequentially instead.
 */
fun stitchSegments(firstSegment: DecodedTrack, laterSegments: List<DecodedSegment>, timestampOffsetFrames: Long): DecodedTrack {
    val starts = segmentStartFrames(firstSegment, laterSegments, timestampOffsetFrames)
    val tracks = listOf(firstSegment) + laterSegments.map { segment -> segment.track }
    val frameCount = starts.last() + tracks.last().frameCount
    val channelCount = firstSegment.channelCount
    val samples = FloatArray(frameCount * channelCount)
    for (index in tracks.indices) {
        val endFrame = segmentEndFrame(starts, index, frameCount)
        copyFrames(tracks[index], samples, starts[index], endFrame)
    }
    return DecodedTrack(samples, channelCount, firstSegment.sampleRate, frameCount)
}

private fun segmentStartFrames(firstSegment: DecodedTrack, laterSegments: List<DecodedSegment>, timestampOffsetFrames: Long): List<Int> {
    val starts = ArrayList<Int>()
    starts.add(0)
    var previousTrack = firstSegment
    for (segment in laterSegments) {
        requireSameFormat(firstSegment, segment.track)
        val previousStart = starts.last()
        val estimatedStart = framesAt(segment.startMicroseconds, firstSegment.sampleRate) + timestampOffsetFrames
        val start = alignedStart(previousTrack, previousStart, segment.track, estimatedStart)
        require(start > previousStart) { "Segment at frame $start does not follow the one at $previousStart" }
        require(start <= previousStart + previousTrack.frameCount) { "Gap before the segment at frame $start" }
        starts.add(start.toInt())
        previousTrack = segment.track
    }
    return starts
}

/** Among the frames near [estimatedStart], the one where [segment] best matches [previousTrack]; the nearest wins a tie. */
private fun alignedStart(previousTrack: DecodedTrack, previousStart: Int, segment: DecodedTrack, estimatedStart: Long): Long {
    var bestStart = estimatedStart
    var bestMismatch = Double.MAX_VALUE
    for (candidate in candidatesNearestFirst(estimatedStart)) {
        val mismatch = overlapMismatch(previousTrack, candidate - previousStart, segment)
        if (mismatch != null && mismatch < bestMismatch) {
            bestStart = candidate
            bestMismatch = mismatch
        }
    }
    return bestStart
}

private fun candidatesNearestFirst(estimatedStart: Long): List<Long> {
    val candidates = arrayListOf(estimatedStart)
    for (distance in 1..ALIGNMENT_SEARCH_FRAMES) {
        candidates.add(estimatedStart - distance)
        candidates.add(estimatedStart + distance)
    }
    return candidates
}

/** Mean absolute difference between [segment]'s first frames and [previousTrack] from [previousFrame]; null if they overlap too little to tell. */
private fun overlapMismatch(previousTrack: DecodedTrack, previousFrame: Long, segment: DecodedTrack): Double? {
    if (previousFrame < 0) {
        return null
    }
    val overlapFrames = previousTrack.frameCount - previousFrame
    val compareFrames = minOf(ALIGNMENT_COMPARE_FRAMES.toLong(), segment.frameCount.toLong(), overlapFrames).toInt()
    if (compareFrames < ALIGNMENT_MINIMUM_FRAMES) {
        return null
    }
    val channelCount = segment.channelCount
    val previousOffset = previousFrame.toInt() * channelCount
    val sampleCount = compareFrames * channelCount
    var mismatch = 0.0
    for (index in 0 until sampleCount) {
        mismatch += abs(previousTrack.interleavedSamples[previousOffset + index] - segment.interleavedSamples[index])
    }
    return mismatch / sampleCount
}

private fun requireSameFormat(firstSegment: DecodedTrack, segment: DecodedTrack) {
    require(segment.channelCount == firstSegment.channelCount) { "Segments disagree on channel count" }
    require(segment.sampleRate == firstSegment.sampleRate) { "Segments disagree on sample rate" }
}

private fun segmentEndFrame(starts: List<Int>, index: Int, frameCount: Int): Int {
    if (index + 1 < starts.size) {
        return starts[index + 1]
    }
    return frameCount
}

private fun copyFrames(track: DecodedTrack, destination: FloatArray, startFrame: Int, endFrame: Int) {
    val channelCount = track.channelCount
    track.interleavedSamples.copyInto(
        destination,
        destinationOffset = startFrame * channelCount,
        startIndex = 0,
        endIndex = (endFrame - startFrame) * channelCount,
    )
}

/** The frame index of [microseconds] at [sampleRate], rounded to the nearest frame. */
fun framesAt(microseconds: Long, sampleRate: Int): Long {
    return (microseconds * sampleRate + MICROSECONDS_PER_SECOND / 2) / MICROSECONDS_PER_SECOND
}
