package com.letsmoe.synapse.audio

import android.media.MediaExtractor
import android.media.MediaFormat
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.io.IOException

private const val LOG_TAG = "SynapseDecode"
private const val AUDIO_MIME_PREFIX = "audio/"

/** Shorter segments spend a larger share of their time on pre-roll and tail. */
private const val MINIMUM_SEGMENT_MICROSECONDS = 20_000_000L

actual suspend fun decodeTrack(source: TrackSource): DecodedTrack {
    return withContext(Dispatchers.IO) {
        decodeWithFallback(source)
    }
}

private class DecodeResult(val track: DecodedTrack, val lostPackedFrames: Boolean)

private suspend fun decodeWithFallback(source: TrackSource): DecodedTrack {
    val packed = decodeInSegments(source, packsFrames = true)
    if (!packed.lostPackedFrames) {
        return packed.track
    }
    return decodeInSegments(source, packsFrames = false).track
}

/**
 * Decodes the track as several segments at once, one codec each, since a single codec spends most
 * of its time waiting on per-buffer round trips. Falls back to one sequential pass if the segments
 * do not join up.
 */
private suspend fun decodeInSegments(source: TrackSource, packsFrames: Boolean): DecodeResult {
    val ranges = segmentRanges(probeDurationMicroseconds(source))
    val passes = ranges.map { range -> MediaCodecDecodePass(source, packsFrames, range) }
    val tracks = coroutineScope {
        passes.map { pass -> async(Dispatchers.IO) { pass.decode() } }.awaitAll()
    }
    val joined = joinSegments(passes, tracks)
    if (joined != null) {
        return DecodeResult(joined, passes.first().lostPackedFrames(joined))
    }
    val sequentialPass = MediaCodecDecodePass(source, packsFrames)
    val sequential = sequentialPass.decode()
    return DecodeResult(sequential, sequentialPass.lostPackedFrames(sequential))
}

private fun joinSegments(passes: List<MediaCodecDecodePass>, tracks: List<DecodedTrack>): DecodedTrack? {
    if (tracks.size == 1) {
        return tracks.first()
    }
    try {
        val laterSegments = laterSegments(passes, tracks)
        return stitchSegments(tracks.first(), laterSegments, passes.first().timestampOffsetFrames)
    } catch (failure: IllegalArgumentException) {
        Log.w(LOG_TAG, "Segments did not join, decoding sequentially", failure)
        return null
    }
}

private fun laterSegments(passes: List<MediaCodecDecodePass>, tracks: List<DecodedTrack>): List<DecodedSegment> {
    return (1 until passes.size).map { index ->
        val startMicroseconds = passes[index].firstKeptMicroseconds
        requireNotNull(startMicroseconds) { "Segment $index decoded no audio" }
        DecodedSegment(tracks[index], startMicroseconds)
    }
}

/** Ranges that split [durationMicroseconds] evenly, one per core; one whole-track range when the duration is unknown or short. */
private fun segmentRanges(durationMicroseconds: Long?): List<DecodeRange> {
    if (durationMicroseconds == null) {
        return listOf(DecodeRange.WHOLE_TRACK)
    }
    val bySegmentLength = (durationMicroseconds / MINIMUM_SEGMENT_MICROSECONDS).toInt()
    val segmentCount = bySegmentLength.coerceIn(1, Runtime.getRuntime().availableProcessors())
    val boundaries = (0..segmentCount).map { index -> durationMicroseconds * index / segmentCount }
    return (0 until segmentCount).map { index ->
        DecodeRange(startOrNull(boundaries, index), endOrNull(boundaries, index, segmentCount))
    }
}

private fun startOrNull(boundaries: List<Long>, index: Int): Long? {
    if (index == 0) {
        return null
    }
    return boundaries[index]
}

private fun endOrNull(boundaries: List<Long>, index: Int, segmentCount: Int): Long? {
    if (index == segmentCount - 1) {
        return null
    }
    return boundaries[index + 1]
}

/** The container's declared audio duration, or null if it declares none or cannot be read. */
private fun probeDurationMicroseconds(source: TrackSource): Long? {
    val extractor = MediaExtractor()
    try {
        source.attachTo(extractor)
        return audioDuration(extractor)
    } catch (failure: IOException) {
        return null
    } finally {
        extractor.release()
    }
}

private fun audioDuration(extractor: MediaExtractor): Long? {
    for (trackIndex in 0 until extractor.trackCount) {
        val format = extractor.getTrackFormat(trackIndex)
        val mime = format.getString(MediaFormat.KEY_MIME)
        if (mime != null && mime.startsWith(AUDIO_MIME_PREFIX) && format.containsKey(MediaFormat.KEY_DURATION)) {
            return format.getLong(MediaFormat.KEY_DURATION)
        }
    }
    return null
}
