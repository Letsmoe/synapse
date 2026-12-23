package com.letsmoe.synapse.chart.model

import com.letsmoe.synapse.chart.NoteType
import kotlin.math.round

private const val NOTE_HEAD_TOKENS = 3

/**
 * The model's token vocabulary and window encoding, ported from training/src/synapse_model/tokens.py.
 *
 * A window's sequence is `BOS DIFFICULTY (PAST_TIME TYPE X [...])* SEP (TIME TYPE X [...])* EOS`;
 * a hold adds DURATION after X, a chain adds DURATION X_MIDDLE X_END. Times count mel frames from the
 * window start; past notes are those of the [ModelWindowSpec.windowFrames] before the window.
 */
class ChartTokens(private val tokens: ModelTokenSpec, private val windows: ModelWindowSpec) {
    fun difficultyToken(starRating: Double): Int {
        val bucket = starRating.toInt().coerceIn(0, tokens.difficultyBuckets - 1)
        return tokens.difficultyBase + bucket
    }

    fun xToBin(x: Double): Int {
        return (x * tokens.xBins).toInt().coerceIn(0, tokens.xBins - 1)
    }

    fun binToX(xBin: Int): Double {
        return (xBin + 0.5) / tokens.xBins
    }

    /** Rounds half to even, like Python's round. */
    fun durationToSteps(durationFrames: Int): Int {
        val steps = round(durationFrames.toDouble() / tokens.durationStepFrames).toInt()
        return steps.coerceIn(1, tokens.maxDurationSteps)
    }

    fun typeToken(type: NoteType): Int {
        return when (type) {
            NoteType.Tap -> tokens.tap
            NoteType.Flick -> tokens.flick
            NoteType.Hold -> tokens.hold
            NoteType.Chain -> tokens.chain
        }
    }

    fun noteTokens(note: ModelNote, frameInWindow: Int, timeBase: Int): List<Int> {
        val noteTokens = mutableListOf(timeBase + frameInWindow, typeToken(note.type), tokens.xBase + xToBin(note.x))
        if (note.type == NoteType.Hold || note.type == NoteType.Chain) {
            noteTokens.add(tokens.durationBase + durationToSteps(note.durationFrames) - 1)
        }
        if (note.type == NoteType.Chain) {
            noteTokens.add(tokens.xBase + xToBin(note.pathX[1]))
            noteTokens.add(tokens.xBase + xToBin(note.pathX[2]))
        }
        return noteTokens
    }

    fun pastTokens(notes: List<ModelNote>, windowStartFrame: Int): List<Int> {
        val pastStartFrame = windowStartFrame - windows.windowFrames
        val context = ArrayList<Int>()
        for (note in notesBetween(notes, pastStartFrame, windowStartFrame)) {
            context.addAll(noteTokens(note, note.frame - pastStartFrame, tokens.pastTimeBase))
        }
        return context
    }

    /** BOS, difficulty, the past notes and SEP. Past notes are dropped oldest first to fit [budget]. */
    fun promptTokens(notes: List<ModelNote>, windowStartFrame: Int, starRating: Double, budget: Int): List<Int> {
        var context = pastTokens(notes, windowStartFrame)
        while (context.size + 3 > budget) {
            context = dropFirstNote(context)
        }
        return listOf(tokens.bos, difficultyToken(starRating)) + context + listOf(tokens.sep)
    }

    /** The notes after SEP in a generated sequence. An incomplete trailing note is dropped. */
    fun decodeWindow(sequence: List<Int>, windowStartFrame: Int): List<ModelNote> {
        val notes = ArrayList<ModelNote>()
        var position = sequence.indexOf(tokens.sep) + 1

        while (position + 2 < sequence.size && isTime(sequence[position])) {
            val note = readNote(sequence, position, windowStartFrame)
            if (note == null) {
                break
            }
            notes.add(note)
            position += NOTE_HEAD_TOKENS + tailLength(note.type)
        }
        return notes
    }

    fun isTime(token: Int): Boolean {
        return token >= tokens.timeBase && token < tokens.timeBase + windows.windowFrames
    }

    private fun isPastTime(token: Int): Boolean {
        return token >= tokens.pastTimeBase && token < tokens.timeBase
    }

    private fun dropFirstNote(context: List<Int>): List<Int> {
        for (position in 1 until context.size) {
            if (isPastTime(context[position])) {
                return context.subList(position, context.size)
            }
        }
        return emptyList()
    }

    /** The note starting at [position]; null when the sequence ends mid-note or the type token is not a type. */
    private fun readNote(sequence: List<Int>, position: Int, windowStartFrame: Int): ModelNote? {
        val type = typeOfToken(sequence[position + 1])
        if (type == null || position + NOTE_HEAD_TOKENS + tailLength(type) > sequence.size) {
            return null
        }

        val frame = windowStartFrame + sequence[position] - tokens.timeBase
        val x = binToX(sequence[position + 2] - tokens.xBase)
        if (type == NoteType.Tap || type == NoteType.Flick) {
            return ModelNote(frame, type, x, 0)
        }

        val durationFrames = (sequence[position + 3] - tokens.durationBase + 1) * tokens.durationStepFrames
        if (type == NoteType.Hold) {
            return ModelNote(frame, type, x, durationFrames)
        }

        val pathX = listOf(x, binToX(sequence[position + 4] - tokens.xBase), binToX(sequence[position + 5] - tokens.xBase))
        return ModelNote(frame, type, x, durationFrames, pathX)
    }

    private fun typeOfToken(token: Int): NoteType? {
        return when (token) {
            tokens.tap -> NoteType.Tap
            tokens.flick -> NoteType.Flick
            tokens.hold -> NoteType.Hold
            tokens.chain -> NoteType.Chain
            else -> null
        }
    }
}

/** Tokens after a note's TIME TYPE X: a duration for holds, a duration and two more x for chains. */
internal fun tailLength(type: NoteType): Int {
    return when (type) {
        NoteType.Tap, NoteType.Flick -> 0
        NoteType.Hold -> 1
        NoteType.Chain -> 3
    }
}

internal fun notesBetween(notes: List<ModelNote>, startFrame: Int, endFrame: Int): List<ModelNote> {
    return notes.filter { note -> note.frame >= startFrame && note.frame < endFrame }
}
