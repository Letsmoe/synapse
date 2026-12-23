package com.letsmoe.synapse.ui.game

import com.letsmoe.synapse.chart.NoteType
import com.letsmoe.synapse.game.JudgmentEvent
import com.letsmoe.synapse.game.JudgmentResult
import com.letsmoe.synapse.game.RuntimeNote
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FeedbackEffectsTest {
    private val feedback = FeedbackEffects()

    private fun event(noteId: Int, result: JudgmentResult = JudgmentResult.Perfect, type: NoteType = NoteType.Tap): JudgmentEvent {
        return JudgmentEvent(noteId, type, result, x = 0.4, y = 0.6)
    }

    @Test
    fun aJudgmentSpawnsAHitEffectAndAPopup() {
        feedback.addJudgment(event(noteId = 1))

        assertEquals(1, feedback.hitEffects.size)
        assertEquals(1, feedback.popups.size)
        assertEquals(0.4, feedback.popups.single().x)
    }

    @Test
    fun aSecondJudgmentOnTheSameNoteReplacesItsHitEffectButKeepsBothPopups() {
        feedback.addJudgment(event(noteId = 1, type = NoteType.Chain))
        feedback.advance(100f)
        feedback.addJudgment(event(noteId = 1, result = JudgmentResult.Good, type = NoteType.Chain))

        assertEquals(1, feedback.hitEffects.size)
        assertEquals(JudgmentResult.Good, feedback.hitEffects.single().result)
        assertEquals(0f, feedback.hitEffects.single().ageMillis)
        assertTrue(feedback.hitEffects.single().isChain)
        assertEquals(2, feedback.popups.size)
    }

    @Test
    fun effectsExpireAfterTheirLifetimes() {
        feedback.addJudgment(event(noteId = 1))

        feedback.advance(HIT_EFFECT_MILLIS - 1)
        assertEquals(1, feedback.hitEffects.size)
        feedback.advance(1f)
        assertEquals(0, feedback.hitEffects.size)
        assertEquals(1, feedback.popups.size)

        feedback.advance(POPUP_MILLIS)
        assertEquals(0, feedback.popups.size)
    }

    @Test
    fun popupsFadeAndRiseWithAge() {
        feedback.addJudgment(event(noteId = 1))
        val popup = feedback.popups.single()

        feedback.advance(POPUP_MILLIS / 2)

        assertEquals(0.5f, popup.alpha, 1e-6f)
        assertEquals(POPUP_MILLIS / 2 * 0.05f, popup.rise, 1e-4f)
    }

    @Test
    fun aBrokenHoldLeavesTheUnfilledLengthOfItsTail() {
        val hold = RuntimeNote(
            id = 3, type = NoteType.Hold, tick = 0, x = 0.7, duration = 0, nodes = emptyList(),
            positionY = 0.2, endPositionY = 0.6, timeSeconds = 1.0, endTimeSeconds = 2.0,
        )
        hold.holdProgress = 0.5

        feedback.addHoldBreak(hold)

        val holdBreak = feedback.holdBreaks.single()
        assertEquals(0.7, holdBreak.x)
        assertEquals(0.4, holdBreak.headY, 1e-9)
        assertEquals(0.6, holdBreak.endY)

        feedback.advance(HOLD_BREAK_MILLIS)
        assertTrue(feedback.holdBreaks.isEmpty())
    }

    @Test
    fun clearDropsEverything() {
        feedback.addJudgment(event(noteId = 1))
        feedback.clear()

        assertTrue(feedback.hitEffects.isEmpty() && feedback.popups.isEmpty())
    }

    @Test
    fun perfectPopupsAreLargerThanTheRest() {
        assertTrue(popupTextSize(JudgmentResult.Perfect, 50f) > popupTextSize(JudgmentResult.Good, 50f))
        assertEquals("MISS", judgmentLabel(JudgmentResult.Miss))
    }
}
