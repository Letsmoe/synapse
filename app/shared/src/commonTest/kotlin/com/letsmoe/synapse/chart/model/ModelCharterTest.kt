package com.letsmoe.synapse.chart.model

import com.letsmoe.synapse.chart.NoteType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val PREFERRED_X_BIN = 3
private const val PREFERRED_DURATION_STEP = 2

private const val STRONG_PEAK = 0.9f
private const val WEAK_PEAK = 0.6f

/**
 * A model whose encoder peaks at fixed frames per window, strongly or weakly, and whose decoder
 * always prefers a hold at x bin 3 lasting two duration steps. Every frame of the test song carries
 * its own index in band 0, so the encoder can tell which window it was given.
 */
private class FakeRuntime(
    private val spec: ModelSpec,
    private val peakFramesByWindowStart: Map<Int, List<Int>>,
    private val weakPeakFramesByWindowStart: Map<Int, List<Int>> = emptyMap(),
) : ChartModelRuntime {
    val events = ArrayList<String>()
    val prompts = ArrayList<List<Int>>()
    val openCursors = ArrayList<FakeCursor>()
    val starRatings = ArrayList<Double>()

    override fun encode(melWindow: FloatArray, starRating: Double): EncodedWindow {
        val windowStart = melWindow[spec.windows.marginFrames * spec.audio.melBands].toInt()
        events.add("encode $windowStart")
        starRatings.add(starRating)
        val probabilities = FloatArray(spec.windows.encoderInputFrames)
        for (frame in peakFramesByWindowStart[windowStart].orEmpty()) {
            probabilities[spec.windows.marginFrames + frame] = STRONG_PEAK
        }
        for (frame in weakPeakFramesByWindowStart[windowStart].orEmpty()) {
            probabilities[spec.windows.marginFrames + frame] = WEAK_PEAK
        }
        return EncodedWindow(probabilities, FloatArray(0), FloatArray(0))
    }

    override fun startDecoding(window: EncodedWindow, promptTokens: List<Int>): DecoderCursor {
        events.add("decode")
        prompts.add(promptTokens)
        val cursor = FakeCursor(preferredLogits())
        openCursors.add(cursor)
        return cursor
    }

    private fun preferredLogits(): FloatArray {
        val logits = FloatArray(VOCABULARY_SIZE)
        logits[spec.tokens.hold] = 100f
        logits[spec.tokens.xBase + PREFERRED_X_BIN] = 100f
        logits[spec.tokens.durationBase + PREFERRED_DURATION_STEP - 1] = 100f
        return logits
    }
}

private class FakeCursor(override val logits: FloatArray) : DecoderCursor {
    val appended = ArrayList<Int>()
    var isClosed = false

    override fun append(token: Int) {
        appended.add(token)
    }

    override fun close() {
        isClosed = true
    }
}

class ModelCharterTest {
    /** No minimum note rate: only the confident peaks become notes. */
    private val spec = manifestSpec(manifestOnsetPeaks(minNoteRateShare = 0.0))
    private val songFrames = 2500

    /** Windows start at 0, 800, 1600 and 2400; 1600 has no onset peaks. */
    private val peaks = mapOf(0 to listOf(10, 400), 800 to listOf(300), 2400 to listOf(50, 200))

    private fun songMel(): LogMelFrames {
        val values = FloatArray(songFrames * spec.audio.melBands)
        for (frame in 0 until songFrames) {
            values[frame * spec.audio.melBands] = frame.toFloat()
        }
        return LogMelFrames(values, songFrames, spec.audio.melBands)
    }

    private fun chart(runtime: FakeRuntime, chartSpec: ModelSpec = spec): ChartedSong {
        val charter = ModelCharter(chartSpec, runtime, Dispatchers.Unconfined, encoderLookahead = 2)
        return runBlocking { charter.chartSong(songMel(), starRating = 3.5, random = Random(0)) }
    }

    @Test
    fun notesStartAtOnsetPeaksAndTakeTheDecodersChoices() {
        val charted = chart(FakeRuntime(spec, peaks))

        val x = (PREFERRED_X_BIN + 0.5) / spec.tokens.xBins
        val duration = PREFERRED_DURATION_STEP * spec.tokens.durationStepFrames
        val expected = listOf(10, 400, 1100, 2450).map { frame -> ModelNote(frame, NoteType.Hold, x, duration) }
        assertEquals(expected, charted.notes)
    }

    @Test
    fun eachPromptHoldsThePreviousWindowsNotes() {
        val runtime = FakeRuntime(spec, peaks)

        chart(runtime)

        val tokens = spec.tokens
        val difficulty = tokens.difficultyBase + 3
        fun pastHold(frameInPastWindow: Int): List<Int> {
            return listOf(tokens.pastTimeBase + frameInPastWindow, tokens.hold, tokens.xBase + PREFERRED_X_BIN, tokens.durationBase + 1)
        }
        assertEquals(listOf(tokens.bos, difficulty, tokens.sep), runtime.prompts[0])
        assertEquals(listOf(tokens.bos, difficulty) + pastHold(10) + pastHold(400) + listOf(tokens.sep), runtime.prompts[1])
        assertEquals(listOf(tokens.bos, difficulty, tokens.sep), runtime.prompts[2])
    }

    @Test
    fun encodingRunsAheadOfDecodingByTheLookaheadAndSilentWindowsSkipTheDecoder() {
        val runtime = FakeRuntime(spec, peaks)

        chart(runtime)

        val expected = listOf("encode 0", "encode 800", "decode", "encode 1600", "decode", "encode 2400", "decode")
        assertEquals(expected, runtime.events)
        assertEquals(List(4) { 3.5 }, runtime.starRatings)
    }

    @Test
    fun theDecoderReadsEveryChosenTokenExceptTheLastAndEveryCursorIsClosed() {
        val runtime = FakeRuntime(spec, peaks)

        val charted = chart(runtime)

        val tokens = spec.tokens
        val firstWindowTokens = listOf(
            tokens.timeBase + 10, tokens.hold, tokens.xBase + PREFERRED_X_BIN, tokens.durationBase + 1,
            tokens.timeBase + 400, tokens.hold, tokens.xBase + PREFERRED_X_BIN, tokens.durationBase + 1,
        )
        assertEquals(firstWindowTokens, runtime.openCursors[0].appended)
        assertTrue(runtime.openCursors.all { cursor -> cursor.isClosed })
        // Four tokens per hold plus EOS, for the three decoded windows' 2, 1 and 1 notes: frame 200
        // of the last window lies past the song's end.
        val generatedTokens = (2 * 4 + 1) + (1 * 4 + 1) + (1 * 4 + 1)
        assertEquals(runtime.prompts.sumOf { prompt -> prompt.size } + generatedTokens, charted.tokenCount)
    }

    @Test
    fun aSparseWindowIsToppedUpWithWeakPeaks() {
        // 0.25 notes per second: at least 2 notes per full window, 1 in the last second of the song.
        val sparseSpec = manifestSpec(manifestOnsetPeaks(minNoteRateShare = 1.0, humanNoteRates = listOf(NoteRatePoint(1.0, 0.25))))
        val weakPeaks = mapOf(800 to listOf(200), 1600 to listOf(100, 500), 2400 to listOf(70))
        val runtime = FakeRuntime(sparseSpec, peaks, weakPeaks)

        val charted = chart(runtime, sparseSpec)

        assertEquals(listOf(10, 400, 1000, 1100, 1700, 2100, 2450), charted.notes.map { note -> note.frame })
        assertEquals(4, charted.windowCount)
    }

    @Test
    fun aNoteTooCloseToThePreviousWindowsLastNoteIsDropped() {
        // One second, 100 frames, between notes.
        val spacedSpec = manifestSpec(manifestOnsetPeaks(minNoteRateShare = 0.0, noteSpacingShare = 0.25, humanNoteRates = listOf(NoteRatePoint(1.0, 0.25))))
        val closePeaks = mapOf(0 to listOf(10, 790), 800 to listOf(30, 300))

        val charted = chart(FakeRuntime(spacedSpec, closePeaks), spacedSpec)

        assertEquals(listOf(10, 790, 1100), charted.notes.map { note -> note.frame })
    }
}
