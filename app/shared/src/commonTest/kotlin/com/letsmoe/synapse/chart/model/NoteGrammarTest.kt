package com.letsmoe.synapse.chart.model

import kotlin.test.Test
import kotlin.test.assertEquals

class NoteGrammarTest {
    private val tokens = manifestSpec().tokens
    private val typeTokens = listOf(tokens.tap, tokens.flick, tokens.hold, tokens.chain)
    private val xTokens = (tokens.xBase until tokens.xBase + tokens.xBins).toList()
    private val durationTokens = (tokens.durationBase until tokens.durationBase + tokens.maxDurationSteps).toList()

    @Test
    fun eachNoteStartsAtTheNextGivenFrameThenEndsWithEos() {
        val grammar = NoteGrammar(listOf(40, 90), tokens)

        assertEquals(listOf(tokens.timeBase + 40), grammar.allowedTokens())
        grammar.advance(tokens.timeBase + 40)
        assertEquals(typeTokens, grammar.allowedTokens())
        grammar.advance(tokens.tap)
        assertEquals(xTokens, grammar.allowedTokens())
        grammar.advance(tokens.xBase + 3)
        assertEquals(listOf(tokens.timeBase + 90), grammar.allowedTokens())
        grammar.advance(tokens.timeBase + 90)
        grammar.advance(tokens.flick)
        grammar.advance(tokens.xBase)
        assertEquals(listOf(tokens.eos), grammar.allowedTokens())
    }

    @Test
    fun holdsTakeADurationAndChainsADurationAndTwoMoreX() {
        val grammar = NoteGrammar(listOf(5, 6), tokens)
        val allowedSequence = ArrayList<List<Int>>()
        val chosen = listOf(
            tokens.timeBase + 5, tokens.hold, tokens.xBase, tokens.durationBase,
            tokens.timeBase + 6, tokens.chain, tokens.xBase, tokens.durationBase + 4, tokens.xBase + 1, tokens.xBase + 2,
        )
        for (token in chosen) {
            allowedSequence.add(grammar.allowedTokens())
            grammar.advance(token)
        }

        val expected = listOf(
            listOf(tokens.timeBase + 5), typeTokens, xTokens, durationTokens,
            listOf(tokens.timeBase + 6), typeTokens, xTokens, durationTokens, xTokens, xTokens,
        )
        assertEquals(expected, allowedSequence)
        assertEquals(listOf(tokens.eos), grammar.allowedTokens())
    }

    @Test
    fun aWindowWithoutNotesOnlyAllowsEos() {
        assertEquals(listOf(tokens.eos), NoteGrammar(emptyList(), tokens).allowedTokens())
    }
}
