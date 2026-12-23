package com.letsmoe.synapse.chart.model

import com.letsmoe.synapse.audio.DecodedTrack
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class SongFeaturesTest {
    @Test
    fun stereoIsMixedLikeFfmpegsMonoDownmix() {
        val track = DecodedTrack(floatArrayOf(0.5f, 0.3f, -0.2f, 0.2f), channelCount = 2, sampleRate = 44100)

        val mono = trainingLevelMono(track)

        assertEquals((0.5f + 0.3f) / sqrt(2f), mono[0], 1e-6f)
        assertEquals(0f, mono[1], 1e-6f)
    }

    @Test
    fun monoKeepsItsLevel() {
        val track = DecodedTrack(floatArrayOf(0.5f, -0.25f), channelCount = 1, sampleRate = 44100)

        assertContentEquals(floatArrayOf(0.5f, -0.25f), trainingLevelMono(track))
    }
}
