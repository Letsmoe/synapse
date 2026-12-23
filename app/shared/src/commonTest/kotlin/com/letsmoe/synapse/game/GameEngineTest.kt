package com.letsmoe.synapse.game

import com.letsmoe.synapse.chart.ChartNote
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GameEngineTest {
    private val listener = RecordingListener()

    private fun GameEngine.yOf(noteId: Int): Double {
        return notes.first { note -> note.id == noteId }.positionY
    }

    private fun GameEngine.nodeY(nodeIndex: Int): Double {
        return notes.single().nodes[nodeIndex].positionY
    }

    private fun startedEngine(vararg notes: ChartNote): GameEngine {
        val engine = GameEngine(chartWith(notes.toList(), listOf(singlePage())), listener)
        engine.start()
        return engine
    }

    @Test
    fun pressingNearATapOnTimeIsPerfect() {
        val engine = startedEngine(tapNote(1, 2.0, x = 0.3))

        engine.update(2.01, 0.016)
        engine.pressPointer(1, 0.3, engine.yOf(1))

        assertEquals(1, engine.state.perfects)
        assertEquals(1, listener.judgments.size)
        assertEquals(0.3, listener.judgments[0].x, 1e-9)
    }

    @Test
    fun theClosestNoteWinsAPress() {
        val engine = startedEngine(tapNote(1, 2.0, x = 0.1), tapNote(2, 2.0, x = 0.9))

        engine.update(2.0, 0.016)
        engine.pressPointer(1, 0.85, engine.yOf(2))

        assertEquals(2, listener.judgments.single().noteId)
    }

    @Test
    fun aPressOutsideEveryTimingWindowIsIgnored() {
        val engine = startedEngine(tapNote(1, 2.0, x = 0.5))

        engine.update(1.7, 0.016)
        engine.pressPointer(1, 0.5, engine.yOf(1))

        assertEquals(0, listener.judgments.size)
    }

    @Test
    fun unhitNotesMissAsTheSongPassesThem() {
        val engine = startedEngine(tapNote(1, 1.0))

        engine.update(1.1, 0.016)
        engine.update(1.4, 0.016)

        assertEquals(1, engine.state.misses)
        assertEquals(JudgmentResult.Miss, listener.judgments.single().result)
    }

    @Test
    fun aHoldCompletesWhenHeldThroughItsTail() {
        val engine = startedEngine(holdNote(1, 2.0, 1.0))

        engine.update(2.0, 0.016)
        engine.pressPointer(1, 0.5, engine.yOf(1))
        engine.update(2.5, 0.016)
        engine.update(3.0, 0.016)
        engine.releasePointer(1)

        assertEquals(1, engine.state.perfects)
        assertEquals(0, engine.state.misses)
        assertEquals(0, listener.brokenHolds.size)
    }

    @Test
    fun releasingAHoldEarlyReportsItBroken() {
        val engine = startedEngine(holdNote(1, 2.0, 1.0))

        engine.update(2.0, 0.016)
        engine.pressPointer(1, 0.5, engine.yOf(1))
        engine.update(2.4, 0.016)
        engine.releasePointer(1)

        assertEquals(1, engine.state.misses)
        assertEquals(1, listener.brokenHolds.size)
    }

    @Test
    fun aHeldFingerNearAChainNodeClaimsItWithoutAFreshPress() {
        val engine = startedEngine(chainNote(1, listOf(2.0, 2.5), listOf(0.3, 0.4)))

        engine.pressPointer(1, 0.3, engine.nodeY(0))
        engine.update(2.0, 0.016)
        engine.movePointer(1, 0.4, engine.nodeY(1))
        engine.update(2.5, 0.016)

        assertEquals(2, listener.judgments.size)
        assertTrue(listener.judgments.all { event -> event.result == JudgmentResult.Perfect })
    }

    @Test
    fun aFingerFarFromAChainNodeDoesNotClaimIt() {
        val engine = startedEngine(chainNote(1, listOf(2.0), listOf(0.1)))

        engine.pressPointer(1, 0.9, engine.nodeY(0))
        engine.update(2.0, 0.016)

        assertEquals(0, listener.judgments.size)
    }

    @Test
    fun aFingerInAChainsColumnButFarFromTheNodeVerticallyDoesNotClaimIt() {
        val engine = startedEngine(chainNote(1, listOf(2.0), listOf(0.3)))

        engine.pressPointer(1, 0.3, engine.nodeY(0) + 0.5)
        engine.update(2.0, 0.016)

        assertEquals(0, listener.judgments.size)
    }

    @Test
    fun notesAreVisibleOnlyInsideTheApproachWindow() {
        val engine = startedEngine(tapNote(1, 5.0))

        engine.update(1.0, 0.016)
        assertTrue(engine.visibleNotes.isEmpty())

        engine.update(3.0, 0.016)
        assertEquals(1, engine.visibleNotes.size)
    }

    @Test
    fun theEngineFinishesHalfASecondAfterTheChartEnds() {
        val engine = GameEngine(chartWith(emptyList(), lengthSeconds = 5.0), listener)
        engine.start()

        engine.update(5.4, 0.016)
        assertFalse(engine.state.finished)

        engine.update(5.5, 0.016)
        assertTrue(engine.state.finished)
        assertEquals(1, listener.finishCount)
    }

    @Test
    fun pausedEnginesDoNotAdvance() {
        val engine = startedEngine(tapNote(1, 1.0))

        engine.pause()
        engine.update(5.0, 0.016)
        assertEquals(0.0, engine.state.elapsedSeconds)

        engine.resume()
        engine.update(5.0, 0.016)
        assertEquals(5.0, engine.state.elapsedSeconds)
    }

    @Test
    fun resetRestoresNotesAndScore() {
        val engine = startedEngine(tapNote(1, 1.0))
        engine.update(1.0, 0.016)
        engine.pressPointer(1, 0.5, engine.yOf(1))

        engine.reset()

        assertEquals(0, engine.state.score)
        assertEquals(100.0, engine.state.throughputPercent)
        assertFalse(engine.state.running)
        assertFalse(engine.notes.single().hit)
    }

    @Test
    fun aMissShakesTheScreenAndTheShakeDecays() {
        val engine = startedEngine(tapNote(1, 1.0))

        engine.update(1.3, 0.016)
        val firstShake = engine.appliedShakeMagnitude
        engine.update(1.8, 0.5)
        engine.update(1.9, 0.5)

        assertEquals(1, engine.state.misses)
        assertEquals(8.0, firstShake, 1e-9)
        assertEquals(0.0, engine.appliedShakeMagnitude)
    }

    @Test
    fun aPerfectHitDoesNotShakeTheScreen() {
        val engine = startedEngine(tapNote(1, 1.0))

        engine.update(1.0, 0.016)
        engine.pressPointer(1, 0.5, engine.yOf(1))
        engine.update(1.01, 0.016)

        assertEquals(1, engine.state.perfects)
        assertEquals(0.0, engine.appliedShakeMagnitude)
    }

    @Test
    fun aTapFarFromEveryNoteInXIsIgnored() {
        val engine = startedEngine(tapNote(1, 2.0, x = 0.2))

        engine.update(2.0, 0.016)
        engine.pressPointer(1, 0.6, engine.yOf(1))

        assertEquals(0, listener.judgments.size)
    }

    @Test
    fun aTapInTheNotesColumnButFarFromItVerticallyIsIgnored() {
        val engine = startedEngine(tapNote(1, 2.0, x = 0.5))

        engine.update(2.0, 0.016)
        engine.pressPointer(1, 0.5, engine.yOf(1) + 0.6)

        assertEquals(0, listener.judgments.size)
    }

    @Test
    fun aTapJustInsideTheTouchReachStillHits() {
        val engine = startedEngine(tapNote(1, 2.0, x = 0.5))
        engine.touchReach = TouchReach(x = 0.1, y = 0.2)

        engine.update(2.0, 0.016)
        engine.pressPointer(1, 0.5, engine.yOf(1) + 0.19)

        assertEquals(1, engine.state.perfects)
    }

    @Test
    fun aFlickScoresOnlyOnceTheFingerSwipes() {
        val engine = startedEngine(flickNote(1, 2.0, x = 0.5))

        engine.update(2.0, 0.016)
        engine.pressPointer(1, 0.5, engine.yOf(1))
        assertEquals(0, listener.judgments.size)

        engine.movePointer(1, 0.5, engine.yOf(1) - 0.05)

        assertEquals(JudgmentResult.Perfect, listener.judgments.single().result)
    }

    @Test
    fun aFlickIsGradedByWhenItWasPressed() {
        val engine = startedEngine(flickNote(1, 2.0, x = 0.5))

        engine.update(2.0, 0.016)
        engine.pressPointer(1, 0.5, engine.yOf(1))
        engine.update(2.2, 0.016)
        engine.movePointer(1, 0.56, engine.yOf(1))

        assertEquals(JudgmentResult.Perfect, listener.judgments.single().result)
    }

    @Test
    fun releasingAFlickWithoutSwipingMissesIt() {
        val engine = startedEngine(flickNote(1, 2.0, x = 0.5))

        engine.update(2.0, 0.016)
        engine.pressPointer(1, 0.5, engine.yOf(1))
        engine.movePointer(1, 0.51, engine.yOf(1))
        engine.releasePointer(1)

        assertEquals(JudgmentResult.Miss, listener.judgments.single().result)
    }

    @Test
    fun aFlickHeldStillMissesAfterTheSwipeWindow() {
        val engine = startedEngine(flickNote(1, 2.0, x = 0.5))

        engine.update(2.0, 0.016)
        engine.pressPointer(1, 0.5, engine.yOf(1))
        engine.update(2.25, 0.016)
        assertEquals(0, listener.judgments.size)

        engine.update(2.35, 0.016)

        assertEquals(JudgmentResult.Miss, listener.judgments.single().result)
    }

    @Test
    fun notesPastTheChartLengthAreStillJudgedBeforeFinishing() {
        val chart = chartWith(listOf(tapNote(1, 5.2)), listOf(singlePage()), lengthSeconds = 5.0)
        val engine = GameEngine(chart, listener)
        engine.start()

        engine.update(5.2, 0.016)
        engine.pressPointer(1, 0.5, engine.yOf(1))
        engine.update(5.9, 0.016)
        assertFalse(engine.state.finished)

        engine.update(5.95, 0.016)

        assertEquals(1, engine.state.perfects)
        assertTrue(engine.state.finished)
    }

    @Test
    fun aVerticalFlickNeedsTheSameFingerTravelAsAHorizontalOne() {
        val engine = startedEngine(flickNote(1, 2.0, x = 0.5))
        engine.playfieldAspectRatio = 3.5

        engine.update(2.0, 0.016)
        engine.pressPointer(1, 0.5, engine.yOf(1))
        engine.movePointer(1, 0.5, engine.yOf(1) - 0.1)
        assertEquals(0, listener.judgments.size)

        engine.movePointer(1, 0.5, engine.yOf(1) - 0.15)

        assertEquals(JudgmentResult.Perfect, listener.judgments.single().result)
    }

    @Test
    fun aRestingFingerHitsATapThatArrivesUnderIt() {
        val engine = startedEngine(tapNote(1, 2.0, x = 0.3))

        engine.update(1.0, 0.016)
        engine.pressPointer(1, 0.3, engine.yOf(1))
        engine.update(1.99, 0.016)
        assertEquals(0, listener.judgments.size)

        engine.update(2.01, 0.016)

        assertEquals(JudgmentResult.Perfect, listener.judgments.single().result)
    }

    @Test
    fun aRestingFingerPlaysEveryNoteThatReachesItWithoutMisses() {
        val engine = startedEngine(tapNote(1, 2.0, x = 0.3), tapNote(2, 2.5, x = 0.3), holdNote(3, 3.0, 0.5, x = 0.3))

        engine.update(1.0, 0.016)
        engine.pressPointer(1, 0.3, engine.yOf(1))
        for (step in 0..30) {
            engine.update(2.0 + step * 0.05, 0.016)
        }

        assertEquals(3, engine.state.perfects)
        assertEquals(0, engine.state.misses)
    }

    @Test
    fun aRestingFingerFarFromATapLetsItMiss() {
        val engine = startedEngine(tapNote(1, 2.0, x = 0.1))

        engine.pressPointer(1, 0.9, engine.yOf(1))
        engine.update(2.01, 0.016)
        engine.update(2.5, 0.016)

        assertEquals(JudgmentResult.Miss, listener.judgments.single().result)
    }

    @Test
    fun aRestingFingerArmsAFlickThatASwipeCompletes() {
        val engine = startedEngine(flickNote(1, 2.0, x = 0.5))

        engine.pressPointer(1, 0.5, engine.yOf(1))
        engine.update(2.01, 0.016)
        assertEquals(0, listener.judgments.size)

        engine.movePointer(1, 0.56, engine.yOf(1))

        assertEquals(JudgmentResult.Perfect, listener.judgments.single().result)
    }
}
