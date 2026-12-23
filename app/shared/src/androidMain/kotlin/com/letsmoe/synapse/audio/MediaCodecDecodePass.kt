package com.letsmoe.synapse.audio

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.Build
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive

private const val AUDIO_MIME_PREFIX = "audio/"
private const val MP3_MIME = "audio/mpeg"
private const val FIRST_SDK_WITH_SAMPLE_SIZE = Build.VERSION_CODES.P
private const val DEQUEUE_TIMEOUT_MICROSECONDS = 10_000L
private const val MICROSECONDS_PER_SECOND = 1_000_000.0
private const val FALLBACK_CAPACITY_SAMPLES = 1 shl 20
private const val CAPACITY_HEADROOM = 1.05
private const val MINIMUM_PLAUSIBLE_DURATION_RATIO = 0.5

/**
 * The part of a track one pass decodes, in container microseconds. Decoding starts
 * [PRE_ROLL_MICROSECONDS] before [startMicroseconds] so the decoder state has settled, and output
 * timestamped before [startMicroseconds] is dropped; input stops [TAIL_MICROSECONDS] after
 * [endMicroseconds], so the next segment's start is covered even when frames are packed. A null
 * start decodes from the track's start and keeps everything, a null end runs to the track's end.
 */
internal class DecodeRange(val startMicroseconds: Long?, val endMicroseconds: Long?) {
    /** Where to seek before decoding; null to read from the start without seeking. */
    fun seekMicroseconds(): Long? {
        if (startMicroseconds == null) {
            return null
        }
        return maxOf(0L, startMicroseconds - PRE_ROLL_MICROSECONDS)
    }

    fun keepsOutputAt(presentationMicroseconds: Long): Boolean {
        if (startMicroseconds == null) {
            return true
        }
        return presentationMicroseconds >= startMicroseconds
    }

    fun inputPastEnd(sampleMicroseconds: Long): Boolean {
        if (endMicroseconds == null) {
            return false
        }
        return sampleMicroseconds > endMicroseconds + TAIL_MICROSECONDS
    }

    /** Microseconds of audio the pass reads, for sizing its buffer; null when it runs to the end of the track. */
    fun spanMicroseconds(): Long? {
        if (endMicroseconds == null) {
            return null
        }
        var readStart = 0L
        val seekMicroseconds = seekMicroseconds()
        if (seekMicroseconds != null) {
            readStart = seekMicroseconds
        }
        return endMicroseconds + TAIL_MICROSECONDS - readStart
    }

    companion object {
        const val PRE_ROLL_MICROSECONDS = 1_000_000L
        const val TAIL_MICROSECONDS = 2_000_000L
        val WHOLE_TRACK = DecodeRange(null, null)
    }
}

/**
 * One MediaExtractor and MediaCodec run over a track source, producing float PCM.
 *
 * With [packsFrames], several MP3 frames share one codec input buffer. Each
 * queueInputBuffer call blocks for about a millisecond on common hardware, so
 * one call per 26 ms MP3 frame decodes at only ten times real time; packing
 * cuts the call count several fold. A decoder that consumed only the first
 * frame of each buffer would truncate the audio, which [lostPackedFrames]
 * detects so the caller can decode again unpacked.
 *
 * Only [range] of the track is decoded; see [DecodeRange].
 */
internal class MediaCodecDecodePass(
    private val source: TrackSource,
    packsFrames: Boolean,
    private val range: DecodeRange = DecodeRange.WHOLE_TRACK,
) {
    private val extractor = MediaExtractor()
    private val bufferInfo = MediaCodec.BufferInfo()
    private lateinit var codec: MediaCodec

    private var packsFrames = packsFrames
    private var expectedDurationSeconds = 0.0
    private var channelCount = 0
    private var sampleRate = 0
    private var pcmEncoding = AudioFormat.ENCODING_PCM_16BIT
    private var scratchShorts = ShortArray(0)
    private var scratchFloats = FloatArray(0)
    private lateinit var decodedSamples: GrowableFloatBuffer
    private var inputFinished = false

    /** Timestamp of the first output buffer kept; null until one arrives. */
    var firstKeptMicroseconds: Long? = null
        private set

    /** Frame index minus timestamp in frames of the latest output buffer, see [stitchSegments]. */
    var timestampOffsetFrames = 0L
        private set

    suspend fun decode(): DecodedTrack {
        try {
            source.attachTo(extractor)
            startCodec()
            decodeUntilEndOfStream()
        } finally {
            releaseResources()
        }

        return DecodedTrack(
            interleavedSamples = decodedSamples.backingArray(),
            channelCount = channelCount,
            sampleRate = sampleRate,
            frameCount = decodedSamples.size / channelCount,
        )
    }

    /** True if packed input made the decoder return far less audio than the container declares. */
    fun lostPackedFrames(track: DecodedTrack): Boolean {
        if (!packsFrames || expectedDurationSeconds <= 0.0) {
            return false
        }
        return track.durationSeconds < expectedDurationSeconds * MINIMUM_PLAUSIBLE_DURATION_RATIO
    }

    private fun startCodec() {
        val trackIndex = findAudioTrackIndex()
        val inputFormat = extractor.getTrackFormat(trackIndex)
        val mime = inputFormat.getString(MediaFormat.KEY_MIME)!!
        extractor.selectTrack(trackIndex)
        seekToRange()

        packsFrames = packsFrames && canPackFrames(mime)
        codec = MediaCodec.createDecoderByType(mime)
        codec.configure(inputFormat, null, null, 0)
        codec.start()

        readOutputFormat(inputFormat)
        readExpectedDuration(inputFormat)
        decodedSamples = GrowableFloatBuffer(estimateCapacitySamples())
    }

    private fun seekToRange() {
        val seekMicroseconds = range.seekMicroseconds()
        if (seekMicroseconds == null) {
            return
        }
        extractor.seekTo(seekMicroseconds, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
    }

    private fun canPackFrames(mime: String): Boolean {
        return mime == MP3_MIME && Build.VERSION.SDK_INT >= FIRST_SDK_WITH_SAMPLE_SIZE
    }

    private fun findAudioTrackIndex(): Int {
        for (trackIndex in 0 until extractor.trackCount) {
            val mime = extractor.getTrackFormat(trackIndex).getString(MediaFormat.KEY_MIME)
            if (mime != null && mime.startsWith(AUDIO_MIME_PREFIX)) {
                return trackIndex
            }
        }
        throw IllegalArgumentException("No audio track found in $source")
    }

    private fun readExpectedDuration(format: MediaFormat) {
        if (format.containsKey(MediaFormat.KEY_DURATION)) {
            expectedDurationSeconds = format.getLong(MediaFormat.KEY_DURATION) / MICROSECONDS_PER_SECOND
        }
    }

    private fun estimateCapacitySamples(): Int {
        val seconds = expectedDecodedSeconds()
        if (seconds <= 0.0) {
            return FALLBACK_CAPACITY_SAMPLES
        }

        val estimate = seconds * sampleRate * channelCount * CAPACITY_HEADROOM
        return minOf(estimate, Int.MAX_VALUE.toDouble()).toInt()
    }

    private fun expectedDecodedSeconds(): Double {
        val spanMicroseconds = range.spanMicroseconds()
        if (spanMicroseconds == null) {
            return expectedDurationSeconds
        }
        return minOf(expectedDurationSeconds, spanMicroseconds / MICROSECONDS_PER_SECOND)
    }

    private fun readOutputFormat(format: MediaFormat) {
        channelCount = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        pcmEncoding = AudioFormat.ENCODING_PCM_16BIT
        if (format.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
            pcmEncoding = format.getInteger(MediaFormat.KEY_PCM_ENCODING)
        }
    }

    private suspend fun decodeUntilEndOfStream() {
        var outputFinished = false

        while (!outputFinished) {
            coroutineContext.ensureActive()
            feedAvailableInput()
            outputFinished = drainOutput()
        }
    }

    private fun feedAvailableInput() {
        while (!inputFinished) {
            val inputIndex = codec.dequeueInputBuffer(0)
            if (inputIndex < 0) {
                return
            }
            queueNextSamples(inputIndex)
        }
    }

    private fun queueNextSamples(inputIndex: Int) {
        val inputBuffer = codec.getInputBuffer(inputIndex)!!
        val firstSampleTime = extractor.sampleTime
        val filledBytes = fillInputBuffer(inputBuffer)

        if (filledBytes < 0) {
            codec.queueInputBuffer(inputIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            inputFinished = true
            return
        }

        codec.queueInputBuffer(inputIndex, 0, filledBytes, firstSampleTime, 0)
    }

    /** Returns the byte count written, or -1 if the extractor is exhausted. */
    private fun fillInputBuffer(inputBuffer: ByteBuffer): Int {
        if (range.inputPastEnd(extractor.sampleTime)) {
            return -1
        }
        val firstSampleSize = extractor.readSampleData(inputBuffer, 0)
        if (firstSampleSize < 0) {
            return -1
        }
        extractor.advance()

        var filledBytes = firstSampleSize
        while (nextSampleFits(inputBuffer, filledBytes)) {
            filledBytes += extractor.readSampleData(inputBuffer, filledBytes)
            extractor.advance()
        }
        return filledBytes
    }

    private fun nextSampleFits(inputBuffer: ByteBuffer, filledBytes: Int): Boolean {
        if (!packsFrames) {
            return false
        }

        val nextSampleSize = extractor.sampleSize
        return nextSampleSize > 0 && filledBytes + nextSampleSize <= inputBuffer.capacity()
    }

    /**
     * Appends every output buffer that is ready, waiting briefly for the
     * first. Returns true once the end-of-stream marker has been dequeued.
     */
    private fun drainOutput(): Boolean {
        var timeoutMicroseconds = DEQUEUE_TIMEOUT_MICROSECONDS

        while (true) {
            val outputIndex = codec.dequeueOutputBuffer(bufferInfo, timeoutMicroseconds)
            when {
                outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> readOutputFormat(codec.outputFormat)
                outputIndex < 0 -> return false
                consumeOutput(outputIndex) -> return true
            }
            timeoutMicroseconds = 0
        }
    }

    /** Returns true if the buffer carried the end-of-stream marker. */
    private fun consumeOutput(outputIndex: Int): Boolean {
        if (keepsOutput()) {
            recordTimestamp()
            appendOutput(codec.getOutputBuffer(outputIndex)!!)
        }
        codec.releaseOutputBuffer(outputIndex, false)
        return (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
    }

    private fun keepsOutput(): Boolean {
        if (bufferInfo.size == 0) {
            return false
        }
        return range.keepsOutputAt(bufferInfo.presentationTimeUs)
    }

    private fun recordTimestamp() {
        if (firstKeptMicroseconds == null) {
            firstKeptMicroseconds = bufferInfo.presentationTimeUs
        }
        val decodedFrames = decodedSamples.size / channelCount
        timestampOffsetFrames = decodedFrames - framesAt(bufferInfo.presentationTimeUs, sampleRate)
    }

    private fun appendOutput(outputBuffer: ByteBuffer) {
        outputBuffer.order(ByteOrder.nativeOrder())
        outputBuffer.position(bufferInfo.offset)
        outputBuffer.limit(bufferInfo.offset + bufferInfo.size)

        when (pcmEncoding) {
            AudioFormat.ENCODING_PCM_16BIT -> appendPcm16(outputBuffer)
            AudioFormat.ENCODING_PCM_FLOAT -> appendFloat(outputBuffer)
            else -> throw UnsupportedOperationException("Unsupported PCM encoding $pcmEncoding")
        }
    }

    private fun appendPcm16(outputBuffer: ByteBuffer) {
        val sampleCount = outputBuffer.remaining() / Short.SIZE_BYTES
        scratchShorts = ensureShortCapacity(scratchShorts, sampleCount)
        scratchFloats = ensureFloatCapacity(scratchFloats, sampleCount)

        outputBuffer.asShortBuffer().get(scratchShorts, 0, sampleCount)
        convertPcm16ToFloat(scratchShorts, sampleCount, scratchFloats)
        decodedSamples.append(scratchFloats, sampleCount)
    }

    private fun appendFloat(outputBuffer: ByteBuffer) {
        val sampleCount = outputBuffer.remaining() / Float.SIZE_BYTES
        scratchFloats = ensureFloatCapacity(scratchFloats, sampleCount)

        outputBuffer.asFloatBuffer().get(scratchFloats, 0, sampleCount)
        decodedSamples.append(scratchFloats, sampleCount)
    }

    private fun ensureShortCapacity(array: ShortArray, capacity: Int): ShortArray {
        if (array.size >= capacity) {
            return array
        }
        return ShortArray(capacity)
    }

    private fun ensureFloatCapacity(array: FloatArray, capacity: Int): FloatArray {
        if (array.size >= capacity) {
            return array
        }
        return FloatArray(capacity)
    }

    private fun releaseResources() {
        if (::codec.isInitialized) {
            codec.stop()
            codec.release()
        }
        extractor.release()
    }
}
