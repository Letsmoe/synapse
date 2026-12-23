package com.letsmoe.synapse.audio

/**
 * A fully decoded track: interleaved float PCM in [-1, 1].
 *
 * [interleavedSamples] may be longer than the audio it holds, so a decoder can
 * hand over its buffer without a trimming copy; only the first [frameCount]
 * frames are valid. Read samples through [frameCount], never through the
 * array size.
 */
class DecodedTrack(
    val interleavedSamples: FloatArray,
    val channelCount: Int,
    val sampleRate: Int,
    val frameCount: Int = wholeFrameCount(interleavedSamples.size, channelCount),
) {
    init {
        require(channelCount > 0) { "Channel count must be positive" }
        require(sampleRate > 0) { "Sample rate must be positive" }
        require(frameCount >= 0 && frameCount.toLong() * channelCount <= interleavedSamples.size) {
            "$frameCount frames of $channelCount channels do not fit in ${interleavedSamples.size} samples"
        }
    }

    val durationSeconds: Double
        get() = frameCount.toDouble() / sampleRate

    /**
     * The channel average, for the chart generator. A mono track whose array
     * holds exactly its audio returns that array, so the result must be read
     * from, never written to.
     */
    fun toMono(): FloatArray {
        if (channelCount == 1) {
            return interleavedSamples.copyOfExactly(frameCount)
        }

        val mono = FloatArray(frameCount)
        for (frameIndex in mono.indices) {
            mono[frameIndex] = averageFrame(frameIndex)
        }
        return mono
    }

    private fun averageFrame(frameIndex: Int): Float {
        val firstSampleIndex = frameIndex * channelCount
        var sum = 0f
        for (channelIndex in 0 until channelCount) {
            sum += interleavedSamples[firstSampleIndex + channelIndex]
        }
        return sum / channelCount
    }
}

private fun wholeFrameCount(sampleCount: Int, channelCount: Int): Int {
    require(channelCount > 0) { "Channel count must be positive" }
    require(sampleCount % channelCount == 0) {
        "Sample count $sampleCount is not a multiple of $channelCount channels"
    }
    return sampleCount / channelCount
}

private fun FloatArray.copyOfExactly(size: Int): FloatArray {
    if (this.size == size) {
        return this
    }
    return copyOf(size)
}
