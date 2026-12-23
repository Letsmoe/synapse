package com.letsmoe.synapse.audio

import kotlin.test.Test
import kotlin.test.assertEquals

class AudibleClockTest {
    private val tolerance = 1e-12

    @Test
    fun playingPositionSubtractsLatencyAndAddsCalibration() {
        val sample = ClockSample(renderedPositionSeconds = 10.0, outputLatencySeconds = 0.04)

        val position = composeAudiblePosition(sample, isPlaying = true, segmentStartSeconds = 0.0, calibrationSeconds = 0.015)

        assertEquals(9.975, position, tolerance)
    }

    @Test
    fun positionHoldsAtTheResumePointWhileTheOutputPipelineFills() {
        val sample = ClockSample(renderedPositionSeconds = 5.01, outputLatencySeconds = 0.04)

        val position = composeAudiblePosition(sample, isPlaying = true, segmentStartSeconds = 5.0, calibrationSeconds = 0.0)

        assertEquals(5.0, position, tolerance)
    }

    @Test
    fun positionFollowsTheAudioOnceTheLatencyHasElapsed() {
        val sample = ClockSample(renderedPositionSeconds = 5.1, outputLatencySeconds = 0.04)

        val position = composeAudiblePosition(sample, isPlaying = true, segmentStartSeconds = 5.0, calibrationSeconds = 0.0)

        assertEquals(5.06, position, tolerance)
    }

    @Test
    fun stoppedPositionIgnoresLatency() {
        val sample = ClockSample(renderedPositionSeconds = 7.0, outputLatencySeconds = 0.04)

        val position = composeAudiblePosition(sample, isPlaying = false, segmentStartSeconds = 0.0, calibrationSeconds = -0.01)

        assertEquals(6.99, position, tolerance)
    }
}
