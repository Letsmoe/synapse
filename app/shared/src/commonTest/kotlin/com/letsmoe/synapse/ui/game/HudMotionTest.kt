package com.letsmoe.synapse.ui.game

import com.letsmoe.synapse.game.JudgmentResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HudMotionTest {
    @Test
    fun theBackdropComboStaysHiddenBelowTheThreshold() {
        val backdrop = ComboBackdrop()

        backdrop.update(BACKDROP_COMBO_THRESHOLD - 1)

        assertEquals(0, backdrop.shownCombo)
    }

    @Test
    fun theBackdropComboAppearsAtTheThresholdAndPulsesOnEveryHit() {
        val backdrop = ComboBackdrop()
        backdrop.update(BACKDROP_COMBO_THRESHOLD)

        assertEquals(BACKDROP_COMBO_THRESHOLD, backdrop.shownCombo)
        assertEquals(0f, backdrop.appearance)
        assertEquals(1f, backdrop.pulse)

        backdrop.advance(COMBO_PULSE_MILLIS)
        assertEquals(0f, backdrop.pulse)
        backdrop.update(BACKDROP_COMBO_THRESHOLD + 1)
        assertEquals(1f, backdrop.pulse)
    }

    @Test
    fun aMissBreaksTheShownComboApartUntilTheBreakHasPlayed() {
        val backdrop = ComboBackdrop()
        backdrop.update(12)

        backdrop.update(0)

        assertEquals(0, backdrop.shownCombo)
        assertEquals(12, backdrop.brokenCombo)
        assertEquals(0f, backdrop.breakProgress)
        backdrop.advance(COMBO_BREAK_MILLIS)
        assertEquals(0, backdrop.brokenCombo)
    }

    @Test
    fun aMissBeforeTheThresholdHasNothingToBreak() {
        val backdrop = ComboBackdrop()
        backdrop.update(3)

        backdrop.update(0)

        assertEquals(0, backdrop.brokenCombo)
    }

    @Test
    fun recentJudgmentsListNewestFirstAndForgetTheOldest() {
        val recent = RecentJudgments()
        recent.add(JudgmentResult.Bad)
        recent.add(JudgmentResult.Perfect)

        assertEquals(JudgmentResult.Perfect, recent.resultAt(0))
        assertEquals(JudgmentResult.Bad, recent.resultAt(1))
        assertNull(recent.resultAt(2))

        repeat(RECENT_JUDGMENT_CAPACITY) { recent.add(JudgmentResult.Good) }
        assertEquals(RECENT_JUDGMENT_CAPACITY, recent.count)
        assertEquals(JudgmentResult.Good, recent.resultAt(RECENT_JUDGMENT_CAPACITY - 1))
    }

    @Test
    fun theScoreRollsEachDigitFromItsOldFigureToItsNewOneRightToLeft() {
        val roll = ScoreRoll()
        roll.setTarget(1700)

        assertEquals(0, roll.fromDigit(3))
        assertEquals(1, roll.toDigit(3))
        assertEquals(7, roll.toDigit(2))
        assertEquals(0f, roll.rollProgress(0))
        roll.advance(SCORE_ROLL_MILLIS / 2)
        assertTrue(roll.rollProgress(0) > roll.rollProgress(3))
        roll.advance(SCORE_ROLL_MILLIS / 2)
        assertEquals(1f, roll.rollProgress(0))
        assertEquals(1f, roll.rollProgress(SCORE_DIGITS - 1))
    }

    @Test
    fun aNewScoreMidRollStartsFromTheScoreJustReached() {
        val roll = ScoreRoll()
        roll.setTarget(1000)
        roll.advance(SCORE_ROLL_MILLIS / 3)

        roll.setTarget(2000)

        assertEquals(1000, roll.fromScore)
        assertEquals(0f, roll.rollProgress(0))
    }

    @Test
    fun digitsAreCountedFromTheRight() {
        assertEquals(4, digitOf(1234, 0))
        assertEquals(1, digitOf(1234, 3))
        assertEquals(0, digitOf(1234, 5))
    }

    @Test
    fun meterBarsStepDownWithTheGrade() {
        assertEquals(1f, meterBarShare(JudgmentResult.Perfect))
        assertTrue(meterBarShare(JudgmentResult.Good) > meterBarShare(JudgmentResult.Bad))
        assertTrue(meterBarShare(JudgmentResult.Bad) > meterBarShare(JudgmentResult.Miss))
    }
}
