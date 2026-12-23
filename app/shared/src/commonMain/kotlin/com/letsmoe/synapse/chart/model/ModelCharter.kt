package com.letsmoe.synapse.chart.model

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlin.math.min
import kotlin.random.Random
import kotlin.time.Duration
import kotlin.time.TimeSource

/**
 * A charted song and where the time went. Encoding overlaps decoding, so [encoderBusy] (summed
 * over windows, which run in parallel) and [decoderBusy] do not add up to [total].
 */
class ChartedSong(
    val notes: List<ModelNote>,
    val total: Duration,
    val encoderBusy: Duration,
    val decoderBusy: Duration,
    val windowCount: Int,
    val tokenCount: Int,
)

private class TimedEncoding(val window: EncodedWindow, val elapsed: Duration)

private class SongInput(val mel: LogMelFrames, val starRating: Double, val sampler: TokenSampler)

/** Counters for one song, touched only by the coroutine that decodes it. */
private class ChartingProgress {
    val notes = ArrayList<ModelNote>()
    var encoderBusy = Duration.ZERO
    var decoderBusy = Duration.ZERO
    var tokenCount = 0
}

/**
 * Charts a whole song window by window, as training/src/synapse_model/generate.py does: the encoder's
 * onset peaks, thinned and topped up to be playable by touch ([playableNoteFrames]), fix each
 * window's note times, and the decoder, prompted with the previous window's notes, chooses each
 * note's type, x and duration.
 *
 * The encoder does not depend on notes, so up to [encoderLookahead] windows are encoded ahead, in
 * parallel on [encoderDispatcher], while the windows are decoded in order.
 */
class ModelCharter(
    private val spec: ModelSpec,
    private val runtime: ChartModelRuntime,
    private val encoderDispatcher: CoroutineDispatcher,
    private val encoderLookahead: Int,
) {
    private val chartTokens = ChartTokens(spec.tokens, spec.windows)

    suspend fun chartSong(mel: LogMelFrames, starRating: Double, random: Random): ChartedSong {
        val song = SongInput(mel, starRating, TokenSampler(spec.temperature, random))
        val windowStarts = (0 until mel.frameCount step spec.windows.windowFrames).toList()
        val progress = ChartingProgress()
        val started = TimeSource.Monotonic.markNow()

        coroutineScope {
            val encoder = EncoderQueue(this, windowStarts.size) { index -> encodeWindow(mel, windowStarts[index], starRating) }
            for (windowStart in windowStarts) {
                val encoding = encoder.next()
                ensureActive()
                progress.encoderBusy += encoding.elapsed
                val decodeStarted = TimeSource.Monotonic.markNow()
                val windowNotes = chartWindow(encoding.window, progress, windowStart, song)
                progress.decoderBusy += decodeStarted.elapsedNow()
                progress.notes.addAll(windowNotes.filter { note -> note.frame < mel.frameCount })
            }
        }
        return ChartedSong(
            notes = progress.notes,
            total = started.elapsedNow(),
            encoderBusy = progress.encoderBusy,
            decoderBusy = progress.decoderBusy,
            windowCount = windowStarts.size,
            tokenCount = progress.tokenCount,
        )
    }

    private fun encodeWindow(mel: LogMelFrames, windowStart: Int, starRating: Double): TimedEncoding {
        val started = TimeSource.Monotonic.markNow()
        val melWindow = mel.span(windowStart - spec.windows.marginFrames, spec.windows.encoderInputFrames, spec.audio.silenceValue)
        val encoded = runtime.encode(melWindow, starRating)
        return TimedEncoding(encoded, started.elapsedNow())
    }

    private fun chartWindow(
        window: EncodedWindow,
        progress: ChartingProgress,
        windowStart: Int,
        song: SongInput,
    ): List<ModelNote> {
        val noteFrames = playableNoteFrames(window, progress, windowStart, song)
        if (noteFrames.isEmpty()) {
            return emptyList()
        }
        val prompt = chartTokens.promptTokens(progress.notes, windowStart, song.starRating, spec.windows.promptBudgetTokens)
        val sequence = ArrayList(prompt)
        val grammar = NoteGrammar(noteFrames, spec.tokens)
        runtime.startDecoding(window, prompt).use { cursor -> completeSequence(cursor, sequence, grammar, song.sampler) }
        progress.tokenCount += sequence.size
        return chartTokens.decodeWindow(sequence, windowStart)
    }

    private fun playableNoteFrames(window: EncodedWindow, progress: ChartingProgress, windowStart: Int, song: SongInput): List<Int> {
        val peaks = onsetPeaks(window.onsetProbabilities, spec.windows, spec.onsetPeaks.minGapFrames, spec.onsetPeaks.floor)
        val songFrames = min(spec.windows.windowFrames, song.mel.frameCount - windowStart)
        val previousNoteFrame = previousNoteFrame(progress.notes, windowStart)
        return playableNoteFrames(peaks, song.starRating, songFrames, previousNoteFrame, spec.onsetPeaks, spec.audio.framesPerSecond)
    }

    /** The last note's start, from the window start; null before the first note. */
    private fun previousNoteFrame(notes: List<ModelNote>, windowStart: Int): Int? {
        val lastNote = notes.lastOrNull()
        if (lastNote == null) {
            return null
        }
        return lastNote.frame - windowStart
    }

    /** Appends one token per grammar step until EOS or the sequence limit. */
    private fun completeSequence(cursor: DecoderCursor, sequence: MutableList<Int>, grammar: NoteGrammar, sampler: TokenSampler) {
        while (sequence.size < spec.windows.maxSequenceTokens) {
            val token = sampler.sample(cursor.logits, grammar.allowedTokens())
            sequence.add(token)
            grammar.advance(token)
            if (token == spec.tokens.eos || sequence.size >= spec.windows.maxSequenceTokens) {
                return
            }
            cursor.append(token)
        }
    }

    private inner class EncoderQueue(
        private val scope: CoroutineScope,
        private val windowCount: Int,
        private val encode: (windowIndex: Int) -> TimedEncoding,
    ) {
        private val pending = ArrayDeque<Deferred<TimedEncoding>>()
        private var nextWindowIndex = 0

        suspend fun next(): TimedEncoding {
            while (pending.size < encoderLookahead && nextWindowIndex < windowCount) {
                val windowIndex = nextWindowIndex++
                pending.addLast(scope.async(encoderDispatcher) { encode(windowIndex) })
            }
            return pending.removeFirst().await()
        }
    }
}
