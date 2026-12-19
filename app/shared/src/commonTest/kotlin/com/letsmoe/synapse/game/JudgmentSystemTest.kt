package com.letsmoe.synapse.game

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class JudgmentSystemTest {
    private val state = GameState()
    private val events = mutableListOf<JudgmentEvent>()
    private val judgment = JudgmentSystem(state) { event -> events.add(event) }

    private fun noteAt(seconds: Double): RuntimeNote {
        return runtimeNotesOf(chartWith(listOf(tapNote(1, seconds)))).single()
    }

    @Test
    fun gradesFollowTheTimingWindows() {
        assertEquals(JudgmentResult.Perfect, judgment.judgeNote(noteAt(2.0), 2.05))
        assertEquals(JudgmentResult.Good, judgment.judgeNote(noteAt(2.0), 2.12))
        assertEquals(JudgmentResult.Bad, judgment.judgeNote(noteAt(2.0), 2.2))
        assertEquals(JudgmentResult.Miss, judgment.judgeNote(noteAt(2.0), 2.3))
    }

    @Test
    fun scoreAndComboFollowTheGrades() {
        judgment.judgeNote(noteAt(2.0), 2.0)
        judgment.judgeNote(noteAt(2.0), 2.12)
        assertEquals(1700, state.score)
        assertEquals(2, state.combo)

        judgment.judgeNote(noteAt(2.0), 2.2)
        assertEquals(0, state.combo)
        assertEquals(2, state.maxCombo)
        assertEquals(2000, state.score)
    }

    @Test
    fun throughputIsTheWeightedShareRoundedToTwoDecimals() {
        judgment.judgeNote(noteAt(2.0), 2.0)
        judgment.judgeNote(noteAt(2.0), 2.12)
        judgment.judgeNote(noteAt(2.0), 2.2)

        assertEquals(66.67, state.throughputPercent)
    }

    @Test
    fun aJudgedNoteIsNotJudgedAgain() {
        val note = noteAt(2.0)

        judgment.judgeNote(note, 2.0)
        judgment.judgeNote(note, 2.0)

        assertEquals(1, events.size)
    }

    @Test
    fun anUnhitTapMissesOnceAfterTheBadWindow() {
        val note = noteAt(2.0)

        judgment.checkMisses(listOf(note), 2.2)
        assertFalse(note.missed)

        judgment.checkMisses(listOf(note), 2.3)
        judgment.checkMisses(listOf(note), 2.4)
        assertTrue(note.missed)
        assertEquals(1, state.misses)
    }

    @Test
    fun chainNodesAdvanceAndFinishTheNote() {
        val chart = chartWith(listOf(chainNote(1, listOf(2.0, 2.5), listOf(0.2, 0.8))))
        val note = runtimeNotesOf(chart).single()

        assertTrue(judgment.judgeChainNode(note, 2.0))
        assertFalse(note.hit)
        assertTrue(judgment.judgeChainNode(note, 2.5))
        assertTrue(note.hit)
        assertEquals(0.8, events.last().x, 1e-9)
        assertFalse(judgment.judgeChainNode(note, 2.5))
    }

    @Test
    fun aChainNodeOutsideTheBadWindowIsNotJudgedByPress() {
        val note = runtimeNotesOf(chartWith(listOf(chainNote(1, listOf(2.0), listOf(0.5))))).single()

        assertFalse(judgment.judgeChainNode(note, 2.4))
        assertEquals(0, events.size)
    }

    @Test
    fun missedChainNodesStillLetTheChainFinish() {
        val chart = chartWith(listOf(chainNote(1, listOf(2.0, 2.5), listOf(0.2, 0.8))))
        val note = runtimeNotesOf(chart).single()

        judgment.checkMisses(listOf(note), 2.3)
        assertEquals(1, note.nextChainNodeIndex)
        judgment.checkMisses(listOf(note), 2.8)

        assertTrue(note.hit)
        assertEquals(2, state.misses)
    }
}
