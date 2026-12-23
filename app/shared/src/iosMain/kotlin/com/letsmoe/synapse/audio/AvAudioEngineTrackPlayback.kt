@file:OptIn(ExperimentalForeignApi::class)

package com.letsmoe.synapse.audio

import com.letsmoe.synapse.game.PlayerSettings
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCObjectVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.set
import kotlinx.cinterop.value
import platform.AVFAudio.AVAudioEngine
import platform.AVFAudio.AVAudioEngineConfigurationChangeNotification
import platform.AVFAudio.AVAudioFormat
import platform.AVFAudio.AVAudioPCMBuffer
import platform.AVFAudio.AVAudioPCMFormatFloat32
import platform.AVFAudio.AVAudioPlayerNode
import platform.AVFAudio.AVAudioPlayerNodeBufferInterrupts
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionCategoryPlayback
import platform.AVFAudio.AVAudioTime
import platform.Foundation.NSError
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.darwin.NSObjectProtocol
import platform.darwin.mach_absolute_time
import kotlin.math.max
import kotlin.math.min

private const val PREFERRED_IO_BUFFER_SECONDS = 0.005
private const val MAXIMUM_RENDER_EXTRAPOLATION_SECONDS = 0.05

/**
 * Playback through AVAudioEngine with one AVAudioPlayerNode. The rendered
 * position is the node's player time, extrapolated to now with the host
 * clock; the output latency is the audio session's reported hardware latency
 * plus one I/O buffer.
 */
internal class AvAudioEngineTrackPlayback(
    private val track: DecodedTrack,
    private val settings: PlayerSettings,
) : TrackPlayback {
    private val engine = AVAudioEngine()
    private val playerNode = AVAudioPlayerNode()
    private val audioSession = AVAudioSession.sharedInstance()
    private val playbackFormat = AVAudioFormat(
        commonFormat = AVAudioPCMFormatFloat32,
        sampleRate = track.sampleRate.toDouble(),
        channels = track.channelCount.toUInt(),
        interleaved = false,
    )

    /** Track position of the first frame of the buffer currently scheduled on the node. */
    private var scheduledStartSeconds = 0.0
    private var segmentStartSeconds = 0.0
    private var frozenRenderedSeconds = 0.0
    private var playing = false
    private var isStopped = true
    private var released = false
    private var configurationObserver: NSObjectProtocol? = null

    override val durationSeconds: Double = track.durationSeconds

    override var volume: Double = settings.volume
        set(level) {
            field = level
            playerNode.volume = level.toFloat()
        }

    init {
        configureAudioSession()
        engine.attachNode(playerNode)
        engine.connect(playerNode, to = engine.mainMixerNode, format = playbackFormat)
        playerNode.volume = volume.toFloat()
        startEngine()
        observeConfigurationChanges()
    }

    override val isPlaying: Boolean
        get() = playing && renderedPositionSeconds() < durationSeconds

    override val positionSeconds: Double
        get() {
            if (released || isStopped) {
                return settings.calibrationSeconds
            }

            val renderedSeconds = renderedPositionSeconds()
            return composeAudiblePosition(
                sample = ClockSample(renderedSeconds, outputLatencySeconds()),
                isPlaying = playing && renderedSeconds < durationSeconds,
                segmentStartSeconds = segmentStartSeconds,
                calibrationSeconds = settings.calibrationSeconds,
            )
        }

    override fun play() {
        check(!released) { "Playback was released" }
        scheduleFrom(startSeconds = 0.0)
        segmentStartSeconds = 0.0
        playing = true
        isStopped = false
    }

    override fun pause() {
        if (!playing) {
            return
        }

        frozenRenderedSeconds = renderedPositionSeconds()
        playerNode.pause()
        playing = false
    }

    override fun resume() {
        if (isStopped) {
            play()
            return
        }
        if (playing) {
            return
        }

        segmentStartSeconds = frozenRenderedSeconds
        playerNode.play()
        playing = true
    }

    override fun stop() {
        playerNode.stop()
        playing = false
        isStopped = true
        segmentStartSeconds = 0.0
        frozenRenderedSeconds = 0.0
    }

    override fun release() {
        if (released) {
            return
        }

        released = true
        stop()
        removeConfigurationObserver()
        engine.stop()
        audioSession.setActive(false, error = null)
    }

    private fun configureAudioSession() {
        memScoped {
            val error = alloc<ObjCObjectVar<NSError?>>()
            audioSession.setCategory(AVAudioSessionCategoryPlayback, error = error.ptr)
            audioSession.setPreferredIOBufferDuration(PREFERRED_IO_BUFFER_SECONDS, error = error.ptr)
            audioSession.setActive(true, error = error.ptr)
            throwIfFailed(error.value)
        }
    }

    private fun startEngine() {
        engine.prepare()
        memScoped {
            val error = alloc<ObjCObjectVar<NSError?>>()
            engine.startAndReturnError(error.ptr)
            throwIfFailed(error.value)
        }
    }

    /** Replaces whatever the node has queued with the track from [startSeconds] on. */
    private fun scheduleFrom(startSeconds: Double) {
        playerNode.stop()
        val startFrame = (startSeconds * track.sampleRate).toInt()
        val buffer = createBuffer(startFrame)

        playerNode.scheduleBuffer(buffer, atTime = null, options = AVAudioPlayerNodeBufferInterrupts, completionHandler = null)
        scheduledStartSeconds = startSeconds
        playerNode.play()
    }

    private fun createBuffer(startFrame: Int): AVAudioPCMBuffer {
        val frameCount = track.frameCount - startFrame
        val buffer = AVAudioPCMBuffer(pCMFormat = playbackFormat, frameCapacity = frameCount.toUInt())
        buffer.frameLength = frameCount.toUInt()

        val channelPointers = buffer.floatChannelData!!
        for (channelIndex in 0 until track.channelCount) {
            val channelSamples = channelPointers[channelIndex]!!
            for (frameIndex in 0 until frameCount) {
                val sampleIndex = (startFrame + frameIndex) * track.channelCount + channelIndex
                channelSamples[frameIndex] = track.interleavedSamples[sampleIndex]
            }
        }
        return buffer
    }

    private fun renderedPositionSeconds(): Double {
        if (!playing) {
            return frozenRenderedSeconds
        }

        val renderTime = playerNode.lastRenderTime
        if (renderTime == null) {
            return frozenRenderedSeconds
        }
        val playerTime = playerNode.playerTimeForNodeTime(renderTime)
        if (playerTime == null) {
            return frozenRenderedSeconds
        }

        val playedSeconds = playerTime.sampleTime.toDouble() / playerTime.sampleRate
        val renderedSeconds = scheduledStartSeconds + playedSeconds + secondsSince(renderTime)
        frozenRenderedSeconds = min(renderedSeconds, durationSeconds)
        return frozenRenderedSeconds
    }

    /** The node time only advances once per render quantum; the host clock fills the gap. */
    private fun secondsSince(renderTime: AVAudioTime): Double {
        if (!renderTime.hostTimeValid) {
            return 0.0
        }

        val elapsedSeconds = AVAudioTime.secondsForHostTime(mach_absolute_time()) -
            AVAudioTime.secondsForHostTime(renderTime.hostTime)
        return min(max(elapsedSeconds, 0.0), MAXIMUM_RENDER_EXTRAPOLATION_SECONDS)
    }

    private fun outputLatencySeconds(): Double {
        return audioSession.outputLatency + audioSession.IOBufferDuration
    }

    private fun observeConfigurationChanges() {
        configurationObserver = NSNotificationCenter.defaultCenter.addObserverForName(
            name = AVAudioEngineConfigurationChangeNotification,
            `object` = engine,
            queue = NSOperationQueue.mainQueue,
        ) { _ -> recoverFromConfigurationChange() }
    }

    private fun removeConfigurationObserver() {
        val observer = configurationObserver
        if (observer != null) {
            NSNotificationCenter.defaultCenter.removeObserver(observer)
        }
        configurationObserver = null
    }

    /** A route change stops the engine and drops the node's queue; resume from where it was. */
    private fun recoverFromConfigurationChange() {
        if (released || engine.running) {
            return
        }

        val resumeSeconds = frozenRenderedSeconds
        val wasPlaying = playing
        startEngine()
        if (isStopped) {
            return
        }

        scheduleFrom(startSeconds = resumeSeconds)
        if (!wasPlaying) {
            playerNode.pause()
        }
        segmentStartSeconds = resumeSeconds
    }

    private fun throwIfFailed(error: NSError?) {
        if (error != null) {
            throw IllegalStateException(error.localizedDescription)
        }
    }
}
