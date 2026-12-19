package com.letsmoe.synapse.game

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private const val HOLD_START = 2.0
private const val HOLD_END = 3.0

private class JudgmentHarness {
    val state = GameState()
    val events = mutableListOf<JudgmentEvent>()
    val judgment = JudgmentSystem(state) { event -> events.add(event) }
    val note: RuntimeNote = runtimeNotesOf(chartWith(listOf(holdNote(1, HOLD_START, HOLD_END - HOLD_START)))).single()
}

class HoldJudgmentTest {
    @Test
    fun grabbingAHoldScoresNothingUntilTheTailRunsOut() {
        val harness = JudgmentHarness()

        harness.judgment.judgeHoldStart(harness.note, HOLD_START)
        assertTrue(harness.note.holdActive)
        assertEquals(0, harness.state.score)
        assertEquals(0, harness.state.combo)
        assertEquals(0, harness.events.size)

        harness.judgment.updateHold(harness.note, HOLD_START + 0.5)
        assertEquals(0.5, harness.note.holdProgress, 1e-9)
        assertEquals(0, harness.state.score)
        assertEquals(0, harness.events.size)
    }

    @Test
    fun holdingToTheEndAwardsTheHeadTimingGrade() {
        val harness = JudgmentHarness()

        harness.judgment.judgeHoldStart(harness.note, HOLD_START)
        val completed = harness.judgment.updateHold(harness.note, HOLD_END)

        assertTrue(completed)
        assertTrue(harness.note.hit)
        assertFalse(harness.note.holdActive)
        assertEquals(1, harness.state.perfects)
        assertEquals(1, harness.state.combo)
        assertEquals(1, harness.events.size)
        assertEquals(JudgmentResult.Perfect, harness.events[0].result)
    }

    @Test
    fun aLateButInWindowGrabBanksTheWeakerGrade() {
        val harness = JudgmentHarness()

        harness.judgment.judgeHoldStart(harness.note, HOLD_START + 0.12)
        harness.judgment.updateHold(harness.note, HOLD_END)

        assertEquals(1, harness.state.goods)
        assertEquals(0, harness.state.perfects)
    }

    @Test
    fun releasingEarlyMissesTheNote() {
        val harness = JudgmentHarness()

        harness.judgment.judgeHoldStart(harness.note, HOLD_START)
        harness.judgment.updateHold(harness.note, HOLD_START + 0.4)
        harness.judgment.judgeHoldEnd(harness.note)

        assertTrue(harness.note.missed)
        assertFalse(harness.note.hit)
        assertFalse(harness.note.holdActive)
        assertEquals(1, harness.state.misses)
        assertEquals(0, harness.state.score)
        assertEquals(0, harness.state.combo)
        assertEquals(1, harness.events.size)
        assertEquals(JudgmentResult.Miss, harness.events[0].result)
    }

    @Test
    fun aCompletedHoldIsNotScoredAgainOnRelease() {
        val harness = JudgmentHarness()

        harness.judgment.judgeHoldStart(harness.note, HOLD_START)
        harness.judgment.updateHold(harness.note, HOLD_END)
        harness.judgment.judgeHoldEnd(harness.note)

        assertEquals(0, harness.state.misses)
        assertEquals(1, harness.state.perfects)
    }

    @Test
    fun aHoldThatIsNeverGrabbedMissesOnce() {
        val harness = JudgmentHarness()

        harness.judgment.checkMisses(listOf(harness.note), HOLD_START + 0.4)
        harness.judgment.checkMisses(listOf(harness.note), HOLD_START + 0.6)

        assertEquals(1, harness.state.misses)
    }
}
