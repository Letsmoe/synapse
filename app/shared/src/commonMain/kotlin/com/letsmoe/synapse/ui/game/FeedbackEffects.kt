package com.letsmoe.synapse.ui.game

import com.letsmoe.synapse.chart.NoteType
import com.letsmoe.synapse.game.JudgmentEvent
import com.letsmoe.synapse.game.JudgmentResult
import com.letsmoe.synapse.game.RuntimeNote
import kotlin.math.max

const val HIT_EFFECT_MILLIS = 560f
const val POPUP_MILLIS = 620f
const val HOLD_BREAK_MILLIS = 280f

/** Logical pixels a popup rises per millisecond. */
private const val POPUP_RISE_PER_MILLI = 0.05f

/** Gap between the top of a note and the popup that labels it. */
private const val POPUP_LIFT = 26f

private const val PERFECT_POPUP_SHARE = 0.62f
private const val OTHER_POPUP_SHARE = 0.5f

/** Positions are normalised engine coordinates. */
class HitEffect(
    val noteId: Int,
    val result: JudgmentResult,
    val isChain: Boolean,
    val x: Double,
    val y: Double,
) {
    var ageMillis = 0f

    val progress: Float
        get() = ageMillis / HIT_EFFECT_MILLIS
}

/** [noteId] seeds the word's glitch reveal. */
class JudgmentPopup(val noteId: Int, val result: JudgmentResult, val x: Double, val y: Double) {
    var ageMillis = 0f

    val alpha: Float
        get() = max(0f, 1 - ageMillis / POPUP_MILLIS)

    val rise: Float
        get() = ageMillis * POPUP_RISE_PER_MILLI
}

/** The severed length of a hold that was let go early. */
class HoldBreakEffect(val x: Double, val headY: Double, val endY: Double) {
    var ageMillis = 0f

    val progress: Float
        get() = ageMillis / HOLD_BREAK_MILLIS
}

fun judgmentLabel(result: JudgmentResult): String {
    return when (result) {
        JudgmentResult.Perfect -> "PERFECT"
        JudgmentResult.Good -> "GOOD"
        JudgmentResult.Bad -> "BAD"
        JudgmentResult.Miss -> "MISS"
    }
}

fun popupTextSize(result: JudgmentResult, noteHalf: Float): Float {
    if (result == JudgmentResult.Perfect) {
        return noteHalf * PERFECT_POPUP_SHARE
    }
    return noteHalf * OTHER_POPUP_SHARE
}

/** Vertical distance from a note's centre up to where its popup starts. */
fun popupLift(noteHalf: Float): Float {
    return noteHalf + POPUP_LIFT
}

/** Short-lived visuals spawned by judgments, aged by frame time. */
class FeedbackEffects {
    val hitEffects = mutableListOf<HitEffect>()
    val popups = mutableListOf<JudgmentPopup>()
    val holdBreaks = mutableListOf<HoldBreakEffect>()

    /** A new judgment on the same note replaces its running effect. */
    fun addJudgment(event: JudgmentEvent) {
        hitEffects.removeAll { effect -> effect.noteId == event.noteId }
        hitEffects.add(
            HitEffect(
                noteId = event.noteId,
                result = event.result,
                isChain = event.noteType == NoteType.Chain,
                x = event.x,
                y = event.y,
            ),
        )
        popups.add(JudgmentPopup(event.noteId, event.result, event.x, event.y))
    }

    fun addHoldBreak(note: RuntimeNote) {
        val span = note.endPositionY - note.positionY
        val headY = note.positionY + span * note.holdProgress
        holdBreaks.add(HoldBreakEffect(note.x, headY, note.endPositionY))
    }

    fun advance(deltaMillis: Float) {
        hitEffects.forEach { effect -> effect.ageMillis += deltaMillis }
        popups.forEach { popup -> popup.ageMillis += deltaMillis }
        holdBreaks.forEach { holdBreak -> holdBreak.ageMillis += deltaMillis }

        hitEffects.removeAll { effect -> effect.ageMillis >= HIT_EFFECT_MILLIS }
        popups.removeAll { popup -> popup.ageMillis >= POPUP_MILLIS }
        holdBreaks.removeAll { holdBreak -> holdBreak.ageMillis >= HOLD_BREAK_MILLIS }
    }

    fun clear() {
        hitEffects.clear()
        popups.clear()
        holdBreaks.clear()
    }
}
