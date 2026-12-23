package com.letsmoe.synapse.chart.model

import com.letsmoe.synapse.chart.Difficulty

/** The chart model's constants, read from the manifest.json written by the training export. */
class ModelSpec(
    /** Identifies the trained weights; charts made by another version are not reused. */
    val modelVersion: String,
    val audio: ModelAudioSpec,
    val windows: ModelWindowSpec,
    val tokens: ModelTokenSpec,
    val onsetPeaks: OnsetPeakSpec,
    val temperature: Double,
    val difficultyStars: Map<Difficulty, Double>,
) {
    fun starRatingOf(difficulty: Difficulty): Double {
        return difficultyStars.getValue(difficulty)
    }
}

class ModelAudioSpec(
    val sampleRate: Int,
    val hopLength: Int,
    val fftSize: Int,
    val melBands: Int,
    val framesPerSecond: Int,
    /** The log-mel value of silence, used for frames before and after the song. */
    val silenceValue: Float,
)

class ModelWindowSpec(
    val windowFrames: Int,
    /** Audio the encoder hears before and after each window; onset probability 0 is this many frames before the window. */
    val marginFrames: Int,
    val encoderInputFrames: Int,
    val maxSequenceTokens: Int,
    val promptBudgetTokens: Int,
)

class ModelTokenSpec(
    val bos: Int,
    val eos: Int,
    val sep: Int,
    val difficultyBase: Int,
    val difficultyBuckets: Int,
    val pastTimeBase: Int,
    val timeBase: Int,
    val tap: Int,
    val flick: Int,
    val hold: Int,
    val chain: Int,
    val xBase: Int,
    val xBins: Int,
    val durationBase: Int,
    val durationStepFrames: Int,
    val maxDurationSteps: Int,
)

/** How a window's note times are picked from its onset peaks: see [playableNoteFrames]. */
class OnsetPeakSpec(
    /** Peaks below this are only taken while a window holds fewer notes than [minNoteRateShare] asks for. */
    val threshold: Float,
    val minGapFrames: Int,
    /** No peak below this becomes a note. */
    val floor: Float,
    /** The share of the human note rate a window is topped up to, while peaks above [floor] remain. */
    val minNoteRateShare: Double,
    /** The share of the human note rate a window may not exceed. */
    val maxNoteRateShare: Double,
    /** Two notes start at least this share of a second, over the human note rate, apart. */
    val noteSpacingShare: Double,
    /** Typical human charts' note rates, by rising star rating. */
    val humanNoteRates: List<NoteRatePoint>,
)

class NoteRatePoint(val starRating: Double, val notesPerSecond: Double)
