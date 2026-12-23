package com.letsmoe.synapse.ui.game

import com.letsmoe.synapse.audio.TrackPlayback
import com.letsmoe.synapse.game.chartWith
import com.letsmoe.synapse.game.holdNote
import com.letsmoe.synapse.game.singlePage
import com.letsmoe.synapse.game.tapNote
import com.letsmoe.synapse.chart.Chart
import com.letsmoe.synapse.game.JudgmentResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

private class FakePlayback : TrackPlayback {
    override var positionSeconds = 0.0
    override var isPlaying = false
    override val durationSeconds = 10.0
    override var volume = 1.0
    val calls = mutableListOf<String>()

    fun advanceIfPlaying(seconds: Double) {
        if (isPlaying) {
            positionSeconds += seconds
        }
    }

    override fun play() {
        isPlaying = true
        calls.add("play")
    }

    override fun pause() {
        isPlaying = false
        calls.add("pause")
    }

    override fun resume() {
        isPlaying = true
        calls.add("resume")
    }

    override fun stop() {
        isPlaying = false
        positionSeconds = 0.0
        calls.add("stop")
    }

    override fun release() {
        calls.add("release")
    }
}

class GameSessionTest {
    private val layout = PlayfieldLayout(width = 1000f, height = 500f, topInset = 0f, bottomInset = 0f)

    /** The clock a playing [FakePlayback] would report: it advances with every frame run. */
    private var drivenPlayback: FakePlayback? = null

    private fun sessionFor(chart: Chart, playback: FakePlayback? = null): GameSession {
        drivenPlayback = playback
        return GameSession(chart, playback, layout, randomAngleFraction = { 0.0 })
    }

    private fun GameSession.runFrames(count: Int, frameSeconds: Double = 0.05) {
        repeat(count) {
            drivenPlayback?.advanceIfPlaying(frameSeconds)
            advanceFrame(frameSeconds)
        }
    }

    private fun noteScreenY(session: GameSession): Float {
        return layout.pixelY(session.engine.notes.single().positionY)
    }

    private fun tapChart(): Chart {
        return chartWith(listOf(tapNote(1, 2.0, x = 0.5)), listOf(singlePage()), lengthSeconds = 3.0)
    }

    @Test
    fun theSessionWaitsForTheFirstTapBeforeRunning() {
        val session = sessionFor(tapChart())

        session.advanceFrame(0.5)

        assertEquals(GamePhase.Ready, session.phase)
        assertEquals(0.0, session.engine.state.elapsedSeconds)
    }

    @Test
    fun beginStartsPlaybackAndTheEngine() {
        val playback = FakePlayback()
        val session = sessionFor(tapChart(), playback)

        session.begin()

        assertEquals(GamePhase.Playing, session.phase)
        assertEquals(listOf("play"), playback.calls)
    }

    @Test
    fun withoutPlaybackTheEngineAdvancesOnFrameTime() {
        val session = sessionFor(tapChart())
        session.begin()

        session.runFrames(10)

        assertEquals(0.5, session.engine.state.elapsedSeconds, 1e-9)
        assertEquals(10L, session.frameTick)
    }

    @Test
    fun withPlaybackTheEngineFollowsTheAudioPosition() {
        val playback = FakePlayback()
        val session = sessionFor(tapChart(), playback)
        session.begin()

        playback.positionSeconds = 1.25
        session.advanceFrame(0.016)

        assertEquals(1.25, session.engine.state.elapsedSeconds, 1e-9)
    }

    @Test
    fun aPressInTimeScoresAndSpawnsFeedback() {
        val session = sessionFor(tapChart())
        session.begin()
        session.runFrames(40)

        session.pressPointer(pointerId = 1, logicalX = 500f, logicalY = noteScreenY(session))

        assertEquals(1, session.engine.state.perfects)
        assertEquals(1000, session.hud.score)
        assertEquals(1, session.feedback.popups.size)
        assertEquals(1, session.feedback.hitEffects.size)
    }

    @Test
    fun aHitFeedsTheAccuracyMeterAndRollsTheScore() {
        val session = sessionFor(tapChart())
        session.begin()
        session.runFrames(40)

        session.pressPointer(1, 500f, noteScreenY(session))

        assertEquals(JudgmentResult.Perfect, session.recentJudgments.resultAt(0))
        assertEquals(1000, session.scoreRoll.toScore)
        session.runFrames(10)
        assertEquals(1f, session.scoreRoll.rollProgress(0))
    }

    @Test
    fun restartingClearsTheHudMotion() {
        val session = sessionFor(tapChart())
        session.begin()
        session.runFrames(40)
        session.pressPointer(1, 500f, noteScreenY(session))

        session.restart()

        assertEquals(0, session.recentJudgments.count)
        assertEquals(0, session.scoreRoll.toScore)
        assertEquals(0, session.comboBackdrop.shownCombo)
    }

    @Test
    fun feedbackAgesWithFrames() {
        val session = sessionFor(tapChart())
        session.begin()
        session.runFrames(40)
        session.pressPointer(1, 500f, noteScreenY(session))

        session.runFrames(5)

        assertEquals(250f, session.feedback.popups.single().ageMillis, 1f)
    }

    @Test
    fun pausingFreezesTheEngineAndPlayback() {
        val playback = FakePlayback()
        val session = sessionFor(tapChart(), playback)
        session.begin()
        session.runFrames(4)

        session.pause()
        session.runFrames(10)

        assertEquals(GamePhase.Paused, session.phase)
        assertEquals(0.2, session.engine.state.elapsedSeconds, 1e-9)
        assertEquals(listOf("play", "pause"), playback.calls)
    }

    @Test
    fun resumingContinuesFromWhereItStopped() {
        val playback = FakePlayback()
        val session = sessionFor(tapChart(), playback)
        session.begin()
        session.runFrames(4)
        session.pause()

        session.resume()
        session.runFrames(4)

        assertEquals(GamePhase.Playing, session.phase)
        assertEquals(0.4, session.engine.state.elapsedSeconds, 1e-9)
        assertEquals(listOf("play", "pause", "resume"), playback.calls)
    }

    @Test
    fun touchesWhilePausedAreIgnored() {
        val session = sessionFor(tapChart())
        session.begin()
        session.runFrames(40)
        session.pause()

        session.pressPointer(1, 500f, noteScreenY(session))

        assertEquals(0, session.engine.state.perfects)
    }

    @Test
    fun pausingLetsGoOfAHeldNote() {
        val chart = chartWith(listOf(holdNote(1, 1.0, 2.0, x = 0.5)), listOf(singlePage()), lengthSeconds = 4.0)
        val session = sessionFor(chart)
        session.begin()
        session.runFrames(20)
        session.pressPointer(1, 500f, noteScreenY(session))
        session.runFrames(10)

        session.pause()

        assertEquals(1, session.feedback.holdBreaks.size)
    }

    @Test
    fun reachingTheEndShowsTheResultsAndStopsAudio() {
        val playback = FakePlayback()
        val session = sessionFor(tapChart(), playback)
        session.begin()

        session.runFrames(80)

        assertEquals(GamePhase.Finished, session.phase)
        val results = assertNotNull(session.results)
        assertEquals(1, results.misses)
        assertEquals("stop", playback.calls.last())
    }

    @Test
    fun restartingResetsScoreAndRunsAgain() {
        val session = sessionFor(tapChart())
        session.begin()
        session.runFrames(80)

        session.restart()

        assertEquals(GamePhase.Playing, session.phase)
        assertEquals(null, session.results)
        assertEquals(0, session.hud.score)
        assertEquals(0, session.engine.state.misses)
        assertEquals(0.0, session.engine.state.elapsedSeconds)
    }

    @Test
    fun shakeFollowsTheEngineMagnitudeAfterAMiss() {
        val session = sessionFor(tapChart())
        session.begin()
        session.runFrames(46)

        session.advanceFrame(0.016)

        assertEquals(1, session.engine.state.misses)
        assertTrue(session.shake.x > 0f)
    }

    @Test
    fun disposingStopsPlayback() {
        val playback = FakePlayback()
        val session = sessionFor(tapChart(), playback)
        session.begin()

        session.dispose()

        assertEquals("stop", playback.calls.last())
    }
}
