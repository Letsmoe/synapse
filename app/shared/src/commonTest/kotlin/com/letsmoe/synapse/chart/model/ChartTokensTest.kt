package com.letsmoe.synapse.chart.model

import com.letsmoe.synapse.chart.NoteType
import kotlin.test.Test
import kotlin.test.assertEquals

/** Expected token lists were produced by training/src/synapse_model/tokens.py for the same notes. */
class ChartTokensTest {
    private val spec = manifestSpec()
    private val chartTokens = ChartTokens(spec.tokens, spec.windows)
    private val notes = listOf(
        ModelNote(10, NoteType.Tap, 0.03, 0),
        ModelNote(250, NoteType.Hold, 0.5, 37),
        ModelNote(700, NoteType.Chain, 0.9, 120, listOf(0.9, 0.4, 0.1)),
        ModelNote(790, NoteType.Flick, 0.999, 0),
        ModelNote(805, NoteType.Tap, 0.2, 0),
    )

    @Test
    fun promptHoldsThePreviousWindowsNotesAsPastTokens() {
        val prompt = chartTokens.promptTokens(notes, windowStartFrame = 800, starRating = 3.5, budget = 512)

        val expected = listOf(1, 7, 24, 1614, 1618, 264, 1616, 1626, 1640, 714, 1617, 1632, 1657, 1624, 1619, 804, 1615, 1633, 3)
        assertEquals(expected, prompt)
    }

    @Test
    fun promptDropsTheOldestNotesToFitTheBudget() {
        assertEquals(listOf(1, 7, 714, 1617, 1632, 1657, 1624, 1619, 804, 1615, 1633, 3), chartTokens.promptTokens(notes, 800, 3.5, 12))
        assertEquals(listOf(1, 7, 3), chartTokens.promptTokens(notes, 800, 3.5, 4))
    }

    @Test
    fun noteTokensCountFramesFromTheWindowStart() {
        val windowTokens = notesBetween(notes, 0, 800).flatMap { note -> chartTokens.noteTokens(note, note.frame, spec.tokens.timeBase) }

        val expected = listOf(824, 1614, 1618, 1064, 1616, 1626, 1640, 1514, 1617, 1632, 1657, 1624, 1619, 1604, 1615, 1633)
        assertEquals(expected, windowTokens)
    }

    @Test
    fun decodingReadsNotesBackAtBinCentresAndWholeDurationSteps() {
        val sequence = listOf(1, 8, 3, 824, 1614, 1618, 1064, 1616, 1626, 1640, 1514, 1617, 1632, 1657, 1624, 1619, 1604, 1615, 1633, 2)

        val decoded = chartTokens.decodeWindow(sequence, windowStartFrame = 0)

        val expected = listOf(
            ModelNote(10, NoteType.Tap, 0.03125, 0),
            ModelNote(250, NoteType.Hold, 0.53125, 35),
            ModelNote(700, NoteType.Chain, 0.90625, 120, listOf(0.90625, 0.40625, 0.09375)),
            ModelNote(790, NoteType.Flick, 0.96875, 0),
        )
        assertEquals(expected, decoded)
    }

    @Test
    fun decodingDropsAnIncompleteTrailingNote() {
        val sequence = listOf(1, 8, 3, 824, 1614, 1618, 1064, 1616, 1626, 1640, 1514, 1617, 1632, 1657, 1624, 1619, 1604)

        val decoded = chartTokens.decodeWindow(sequence, windowStartFrame = 800)

        assertEquals(listOf(810, 1050, 1500), decoded.map { note -> note.frame })
    }

    @Test
    fun durationsRoundToStepsWithinTheTokenRange() {
        assertEquals(listOf(1, 1, 2, 3, 3, 80), listOf(0, 7, 12, 13, 17, 1000).map(chartTokens::durationToSteps))
    }

    @Test
    fun difficultyTokenBucketsWholeStars() {
        assertEquals(listOf(4, 5, 8, 10, 13), listOf(0.4, 1.5, 4.8, 6.2, 12.0).map(chartTokens::difficultyToken))
    }
}
