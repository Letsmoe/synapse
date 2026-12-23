package com.letsmoe.synapse.audio

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame

class DecodedTrackTest {
    @Test
    fun stereoDownmixAveragesTheChannelsOfEachFrame() {
        val track = DecodedTrack(floatArrayOf(1f, 0f, 0.5f, -0.5f, -1f, -1f), channelCount = 2, sampleRate = 44100)

        assertContentEquals(floatArrayOf(0.5f, 0f, -1f), track.toMono())
    }

    @Test
    fun downmixAveragesMoreThanTwoChannels() {
        val track = DecodedTrack(floatArrayOf(0.3f, 0.6f, 0.9f, 0f, 0f, 0.3f), channelCount = 3, sampleRate = 8000)

        val mono = track.toMono()

        assertEquals(2, mono.size)
        assertEquals(0.6f, mono[0], 1e-6f)
        assertEquals(0.1f, mono[1], 1e-6f)
    }

    @Test
    fun monoTrackIsReturnedWithoutCopying() {
        val samples = floatArrayOf(0.1f, 0.2f)
        val track = DecodedTrack(samples, channelCount = 1, sampleRate = 44100)

        assertSame(samples, track.toMono())
    }

    @Test
    fun oversizedArraysOnlyExposeTheirDeclaredFrames() {
        val samples = floatArrayOf(1f, 3f, 5f, 7f, 99f, 99f)
        val track = DecodedTrack(samples, channelCount = 2, sampleRate = 44100, frameCount = 2)

        assertContentEquals(floatArrayOf(2f, 6f), track.toMono())
        assertEquals(2, track.frameCount)
    }

    @Test
    fun oversizedMonoArraysAreTrimmedForTheGenerator() {
        val track = DecodedTrack(floatArrayOf(0.1f, 0.2f, 9f), channelCount = 1, sampleRate = 44100, frameCount = 2)

        assertContentEquals(floatArrayOf(0.1f, 0.2f), track.toMono())
    }

    @Test
    fun rejectsAFrameCountBeyondTheArray() {
        assertFailsWith<IllegalArgumentException> {
            DecodedTrack(FloatArray(4), channelCount = 2, sampleRate = 44100, frameCount = 3)
        }
    }

    @Test
    fun durationIsFramesOverSampleRate() {
        val track = DecodedTrack(FloatArray(2 * 22050), channelCount = 2, sampleRate = 44100)

        assertEquals(22050, track.frameCount)
        assertEquals(0.5, track.durationSeconds, 1e-12)
    }

    @Test
    fun rejectsSamplesThatDoNotFormWholeFrames() {
        assertFailsWith<IllegalArgumentException> {
            DecodedTrack(FloatArray(5), channelCount = 2, sampleRate = 44100)
        }
    }

    @Test
    fun rejectsNonPositiveChannelCountAndSampleRate() {
        assertFailsWith<IllegalArgumentException> { DecodedTrack(FloatArray(2), channelCount = 0, sampleRate = 44100) }
        assertFailsWith<IllegalArgumentException> { DecodedTrack(FloatArray(2), channelCount = 2, sampleRate = 0) }
    }
}
