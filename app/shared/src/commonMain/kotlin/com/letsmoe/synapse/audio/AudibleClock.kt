package com.letsmoe.synapse.audio

import com.letsmoe.synapse.game.audiblePositionSeconds
import kotlin.math.max

/** Playback head and pipeline latency, measured at the same instant. */
class ClockSample(
    /** Position of the newest audio handed to the output, in track seconds. */
    val renderedPositionSeconds: Double,
    /** Time until that audio is heard. */
    val outputLatencySeconds: Double,
)

/**
 * The position the player is hearing. While playing, the position never falls
 * below [segmentStartSeconds] plus calibration: right after a resume the
 * output pipeline still holds silence, so the raw position minus the latency
 * would otherwise run backwards into audio that was heard before the pause.
 * While not playing, nothing is in flight and the rendered position is final.
 */
fun composeAudiblePosition(
    sample: ClockSample,
    isPlaying: Boolean,
    segmentStartSeconds: Double,
    calibrationSeconds: Double,
): Double {
    if (!isPlaying) {
        return sample.renderedPositionSeconds + calibrationSeconds
    }

    val audiblePosition = audiblePositionSeconds(
        rawPositionSeconds = sample.renderedPositionSeconds,
        outputLatencySeconds = sample.outputLatencySeconds,
        calibrationSeconds = calibrationSeconds,
    )
    return max(audiblePosition, segmentStartSeconds + calibrationSeconds)
}
