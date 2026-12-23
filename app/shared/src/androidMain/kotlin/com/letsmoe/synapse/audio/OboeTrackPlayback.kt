package com.letsmoe.synapse.audio

import com.letsmoe.synapse.game.PlayerSettings

private const val CLOCK_VALUE_COUNT = 2
private const val RENDERED_POSITION_INDEX = 0
private const val OUTPUT_LATENCY_INDEX = 1

/**
 * Playback through an Oboe low-latency stream. The stream opens on creation and
 * keeps running, silent, while paused so that resuming has no start-up delay.
 */
internal class OboeTrackPlayback(
    track: DecodedTrack,
    private val settings: PlayerSettings,
) : TrackPlayback {
    private var nativeHandle: Long = NativeAudioBridge.nativeCreate(
        track.interleavedSamples,
        track.channelCount,
        track.sampleRate,
        track.frameCount,
    )
    private val clockValues = DoubleArray(CLOCK_VALUE_COUNT)
    private var segmentStartSeconds = 0.0
    private var isStopped = true

    override val durationSeconds: Double = track.durationSeconds

    override var volume: Double = settings.volume
        set(level) {
            field = level
            NativeAudioBridge.nativeSetVolume(requireHandle(), level.toFloat())
        }

    init {
        NativeAudioBridge.nativeSetVolume(nativeHandle, volume.toFloat())
    }

    override val isPlaying: Boolean
        get() {
            if (nativeHandle == 0L) {
                return false
            }
            return NativeAudioBridge.nativeIsPlaying(nativeHandle)
        }

    override val positionSeconds: Double
        get() {
            if (nativeHandle == 0L || isStopped) {
                return settings.calibrationSeconds
            }
            return composeAudiblePosition(
                sample = readClockSample(),
                isPlaying = isPlaying,
                segmentStartSeconds = segmentStartSeconds,
                calibrationSeconds = settings.calibrationSeconds,
            )
        }

    override fun play() {
        NativeAudioBridge.nativePlay(requireHandle())
        segmentStartSeconds = 0.0
        isStopped = false
    }

    override fun pause() {
        NativeAudioBridge.nativePause(requireHandle())
    }

    override fun resume() {
        if (isStopped) {
            play()
            return
        }
        if (isPlaying) {
            return
        }

        segmentStartSeconds = readClockSample().renderedPositionSeconds
        NativeAudioBridge.nativeResume(requireHandle())
    }

    override fun stop() {
        NativeAudioBridge.nativeStop(requireHandle())
        segmentStartSeconds = 0.0
        isStopped = true
    }

    override fun release() {
        if (nativeHandle == 0L) {
            return
        }

        NativeAudioBridge.nativeRelease(nativeHandle)
        nativeHandle = 0L
    }

    private fun readClockSample(): ClockSample {
        NativeAudioBridge.nativeReadClock(requireHandle(), clockValues)
        return ClockSample(
            renderedPositionSeconds = clockValues[RENDERED_POSITION_INDEX],
            outputLatencySeconds = clockValues[OUTPUT_LATENCY_INDEX],
        )
    }

    private fun requireHandle(): Long {
        check(nativeHandle != 0L) { "Playback was released" }
        return nativeHandle
    }
}
