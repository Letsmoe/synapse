package com.letsmoe.synapse.chart.model

private enum class NotePart { Type, X, Duration }

/**
 * Tracks where a generated window is inside the note grammar and lists the tokens allowed next.
 * Note times are given (frames from the window start, in order): each note starts with the next
 * of them, and the window ends with EOS once they are used up. Ported from tokens.py.
 */
class NoteGrammar(noteFrames: List<Int>, private val tokens: ModelTokenSpec) {
    private val remainingFrames = ArrayDeque(noteFrames)
    private val pendingParts = ArrayDeque<NotePart>()
    private val typeTokens = listOf(tokens.tap, tokens.flick, tokens.hold, tokens.chain)
    private val xTokens = (tokens.xBase until tokens.xBase + tokens.xBins).toList()
    private val durationTokens = (tokens.durationBase until tokens.durationBase + tokens.maxDurationSteps).toList()

    fun allowedTokens(): List<Int> {
        if (pendingParts.isNotEmpty()) {
            return tokensFor(pendingParts.first())
        }
        if (remainingFrames.isNotEmpty()) {
            return listOf(tokens.timeBase + remainingFrames.first())
        }
        return listOf(tokens.eos)
    }

    fun advance(token: Int) {
        if (token == tokens.eos) {
            return
        }
        if (pendingParts.isEmpty()) {
            remainingFrames.removeFirst()
            pendingParts.addLast(NotePart.Type)
            return
        }

        val part = pendingParts.removeFirst()
        if (part == NotePart.Type) {
            pendingParts.addAll(partsAfterType(token))
        }
    }

    private fun tokensFor(part: NotePart): List<Int> {
        return when (part) {
            NotePart.Type -> typeTokens
            NotePart.X -> xTokens
            NotePart.Duration -> durationTokens
        }
    }

    private fun partsAfterType(typeToken: Int): List<NotePart> {
        return when (typeToken) {
            tokens.hold -> listOf(NotePart.X, NotePart.Duration)
            tokens.chain -> listOf(NotePart.X, NotePart.Duration, NotePart.X, NotePart.X)
            else -> listOf(NotePart.X)
        }
    }
}
