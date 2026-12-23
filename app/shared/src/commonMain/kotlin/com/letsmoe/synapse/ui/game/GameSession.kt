package com.letsmoe.synapse.ui.game

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.letsmoe.synapse.audio.TrackPlayback
import com.letsmoe.synapse.chart.Chart
import com.letsmoe.synapse.game.GameEngine
import com.letsmoe.synapse.game.GameEventListener
import com.letsmoe.synapse.game.GameState
import com.letsmoe.synapse.game.JudgmentEvent
import com.letsmoe.synapse.game.RuntimeNote
import kotlin.random.Random

enum class GamePhase { Ready, Playing, Paused, Finished }

private const val MILLIS_PER_SECOND = 1000f

/**
 * One play-through: the rules engine, its audio, and the visuals the engine
 * only reports as events. With no [playback] the engine runs on frame time.
 *
 * Draw code reads [frameTick] first, so a new frame invalidates drawing
 * without recomposing; the rest of the per-frame data is plain fields.
 */
class GameSession(
    private val chart: Chart,
    private val playback: TrackPlayback?,
    layout: PlayfieldLayout,
    private val randomAngleFraction: () -> Double = { Random.nextDouble() },
) : GameEventListener {
    val feedback = FeedbackEffects()
    val comboBackdrop = ComboBackdrop()
    val recentJudgments = RecentJudgments()
    val scoreRoll = ScoreRoll()

    var phase by mutableStateOf(GamePhase.Ready)
        private set

    var hud by mutableStateOf(HudValues.from(GameState()))
        private set

    var results by mutableStateOf<ResultSummary?>(null)
        private set

    private var layoutState by mutableStateOf(layout)

    var layout: PlayfieldLayout
        get() = layoutState
        set(value) {
            layoutState = value
            engine.playfieldAspectRatio = value.aspectRatio
            engine.touchReach = value.touchReach
        }

    var frameTick by mutableLongStateOf(0L)
        private set

    val engine = GameEngine(chart, this)

    init {
        engine.playfieldAspectRatio = layout.aspectRatio
        engine.touchReach = layout.touchReach
    }

    var progress = 0f
        private set

    var shake = ShakeOffset.None
        private set

    private val activePointerIds = mutableSetOf<Long>()

    fun begin() {
        engine.start()
        playback?.play()
        phase = GamePhase.Playing
    }

    fun pause() {
        if (phase != GamePhase.Playing) {
            return
        }
        releaseAllPointers()
        engine.pause()
        playback?.pause()
        phase = GamePhase.Paused
    }

    fun resume() {
        if (phase != GamePhase.Paused) {
            return
        }
        engine.resume()
        playback?.resume()
        phase = GamePhase.Playing
    }

    fun restart() {
        releaseAllPointers()
        playback?.stop()
        engine.reset()
        feedback.clear()
        comboBackdrop.clear()
        recentJudgments.clear()
        scoreRoll.clear()
        results = null
        hud = HudValues.from(engine.state)
        progress = 0f
        shake = ShakeOffset.None
        frameTick += 1
        begin()
    }

    fun dispose() {
        releaseAllPointers()
        playback?.stop()
    }

    fun advanceFrame(frameSeconds: Double) {
        if (phase != GamePhase.Playing) {
            return
        }
        runEngine(frameSeconds)
        if (phase != GamePhase.Playing) {
            return
        }
        advanceMotion(frameSeconds.toFloat() * MILLIS_PER_SECOND)
        progress = songProgress(engine.state.elapsedSeconds, chart.length)
        shake = currentShake()
        frameTick += 1
    }

    fun pressPointer(pointerId: Long, logicalX: Float, logicalY: Float) {
        if (phase != GamePhase.Playing) {
            return
        }
        activePointerIds.add(pointerId)
        engine.pressPointer(pointerId, layout.normalizedX(logicalX), layout.normalizedY(logicalY))
    }

    fun movePointer(pointerId: Long, logicalX: Float, logicalY: Float) {
        if (!activePointerIds.contains(pointerId)) {
            return
        }
        engine.movePointer(pointerId, layout.normalizedX(logicalX), layout.normalizedY(logicalY))
    }

    fun releasePointer(pointerId: Long) {
        if (!activePointerIds.remove(pointerId)) {
            return
        }
        engine.releasePointer(pointerId)
    }

    override fun onJudgment(event: JudgmentEvent) {
        feedback.addJudgment(event)
        recentJudgments.add(event.result)
    }

    override fun onHoldBroken(note: RuntimeNote) {
        feedback.addHoldBreak(note)
    }

    override fun onStateChange() {
        hud = HudValues.from(engine.state)
        comboBackdrop.update(engine.state.combo)
        scoreRoll.setTarget(engine.state.score)
    }

    override fun onFinish() {
        releaseAllPointers()
        playback?.stop()
        results = ResultSummary.from(engine.state)
        phase = GamePhase.Finished
    }

    private fun runEngine(frameSeconds: Double) {
        if (playback == null) {
            engine.advance(frameSeconds)
            return
        }
        engine.update(playback.positionSeconds, frameSeconds)
    }

    private fun advanceMotion(deltaMillis: Float) {
        feedback.advance(deltaMillis)
        comboBackdrop.advance(deltaMillis)
        recentJudgments.advance(deltaMillis)
        scoreRoll.advance(deltaMillis)
    }

    private fun currentShake(): ShakeOffset {
        val magnitude = engine.appliedShakeMagnitude
        if (magnitude <= 0.0) {
            return ShakeOffset.None
        }
        return shakeOffset(magnitude, randomAngleFraction())
    }

    private fun releaseAllPointers() {
        activePointerIds.toList().forEach { pointerId -> releasePointer(pointerId) }
    }
}
