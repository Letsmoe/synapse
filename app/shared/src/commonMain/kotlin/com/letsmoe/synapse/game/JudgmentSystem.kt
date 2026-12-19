package com.letsmoe.synapse.game

import com.letsmoe.synapse.chart.NoteType
import kotlin.math.abs
import kotlin.math.floor

class JudgmentSystem(
    private val state: GameState,
    private val onJudgment: (JudgmentEvent) -> Unit,
) {
    private var throughputSum = 0.0

    fun reset() {
        throughputSum = 0.0
    }

    fun judgeNote(note: RuntimeNote, elapsedSeconds: Double): JudgmentResult {
        if (note.isResolved) {
            return JudgmentResult.Miss
        }
        val result = resultFromOffset(abs(elapsedSeconds - note.timeSeconds))
        note.hit = true
        applyResult(result, note.x, note.positionY, note)
        return result
    }

    fun missNote(note: RuntimeNote) {
        if (note.isResolved) {
            return
        }
        note.missed = true
        applyResult(JudgmentResult.Miss, note.x, note.positionY, note)
    }

    fun judgeChainNode(note: RuntimeNote, elapsedSeconds: Double): Boolean {
        val node = note.nextChainNode
        if (node == null || node.judged) {
            return false
        }
        val result = resultFromOffset(abs(elapsedSeconds - node.timeSeconds))
        if (result == JudgmentResult.Miss) {
            return false
        }
        resolveChainNode(note, node, result)
        return true
    }

    /**
     * Grabbing a hold scores nothing on its own: the head grade is banked and
     * only awarded once the tail has been held all the way out.
     */
    fun judgeHoldStart(note: RuntimeNote, elapsedSeconds: Double) {
        if (note.isResolved || note.holdActive) {
            return
        }
        val result = resultFromOffset(abs(elapsedSeconds - note.timeSeconds))
        if (result == JudgmentResult.Miss) {
            return
        }
        note.holdActive = true
        note.holdProgress = 0.0
        note.holdHeadResult = result
    }

    /** Returns true when the tail ran out this call and the hold was scored. */
    fun updateHold(note: RuntimeNote, elapsedSeconds: Double): Boolean {
        if (!note.holdActive) {
            return false
        }
        note.holdProgress = holdProgressAt(note, elapsedSeconds)
        if (note.holdProgress < 1) {
            return false
        }
        note.holdActive = false
        note.hit = true
        applyResult(bankedHoldResult(note), note.x, note.positionY, note)
        return true
    }

    /** Letting go before the tail runs out drops the whole note. */
    fun judgeHoldEnd(note: RuntimeNote) {
        if (!note.holdActive) {
            return
        }
        note.holdActive = false
        note.missed = true
        note.holdHeadResult = null
        applyResult(JudgmentResult.Miss, note.x, note.positionY, note)
    }

    fun checkMisses(notes: List<RuntimeNote>, elapsedSeconds: Double) {
        for (note in notes) {
            if (note.isResolved) {
                continue
            }
            if (note.type == NoteType.Chain) {
                checkChainMiss(note, elapsedSeconds)
            } else if (note.type == NoteType.Hold) {
                checkHoldMiss(note, elapsedSeconds)
            } else {
                checkTapMiss(note, elapsedSeconds)
            }
        }
    }

    private fun checkChainMiss(note: RuntimeNote, elapsedSeconds: Double) {
        val node = note.nextChainNode
        if (node == null || node.judged) {
            return
        }
        if (elapsedSeconds > node.timeSeconds + JudgmentWindows.BAD_SECONDS) {
            resolveChainNode(note, node, JudgmentResult.Miss)
        }
    }

    private fun checkHoldMiss(note: RuntimeNote, elapsedSeconds: Double) {
        if (note.holdActive) {
            return
        }
        if (elapsedSeconds > note.timeSeconds + JudgmentWindows.BAD_SECONDS) {
            note.missed = true
            applyResult(JudgmentResult.Miss, note.x, note.positionY, note)
        }
    }

    private fun checkTapMiss(note: RuntimeNote, elapsedSeconds: Double) {
        if (note.flickPending) {
            return
        }
        if (elapsedSeconds > note.timeSeconds + JudgmentWindows.BAD_SECONDS) {
            note.missed = true
            applyResult(JudgmentResult.Miss, note.x, note.positionY, note)
        }
    }

    private fun resolveChainNode(note: RuntimeNote, node: RuntimeChainNode, result: JudgmentResult) {
        node.judged = true
        note.nextChainNodeIndex++
        applyResult(result, node.x, node.positionY, note)
        if (note.nextChainNodeIndex >= note.nodes.size) {
            note.hit = true
        }
    }

    private fun holdProgressAt(note: RuntimeNote, elapsedSeconds: Double): Double {
        val duration = note.endTimeSeconds - note.timeSeconds
        if (duration <= 0) {
            return 1.0
        }
        return minOf(1.0, (elapsedSeconds - note.timeSeconds) / duration)
    }

    private fun bankedHoldResult(note: RuntimeNote): JudgmentResult {
        val headResult = note.holdHeadResult
        if (headResult == null) {
            return JudgmentResult.Good
        }
        return headResult
    }

    private fun resultFromOffset(offsetSeconds: Double): JudgmentResult {
        if (offsetSeconds <= JudgmentWindows.PERFECT_SECONDS) {
            return JudgmentResult.Perfect
        }
        if (offsetSeconds <= JudgmentWindows.GOOD_SECONDS) {
            return JudgmentResult.Good
        }
        if (offsetSeconds <= JudgmentWindows.BAD_SECONDS) {
            return JudgmentResult.Bad
        }
        return JudgmentResult.Miss
    }

    private fun applyResult(result: JudgmentResult, x: Double, y: Double, note: RuntimeNote) {
        updateCombo(result)
        state.score += result.score
        countResult(result)
        throughputSum += result.throughputWeight
        state.throughputPercent = roundToTwoDecimals(throughputSum / state.judgedCount * 100)
        onJudgment(JudgmentEvent(note.id, note.type, result, x, y))
    }

    private fun updateCombo(result: JudgmentResult) {
        if (result == JudgmentResult.Miss || result == JudgmentResult.Bad) {
            state.combo = 0
            return
        }
        state.combo++
        if (state.combo > state.maxCombo) {
            state.maxCombo = state.combo
        }
    }

    private fun countResult(result: JudgmentResult) {
        when (result) {
            JudgmentResult.Perfect -> state.perfects++
            JudgmentResult.Good -> state.goods++
            JudgmentResult.Bad -> state.bads++
            JudgmentResult.Miss -> state.misses++
        }
    }

    private fun roundToTwoDecimals(value: Double): Double {
        return floor(value * 100 + 0.5) / 100
    }
}
