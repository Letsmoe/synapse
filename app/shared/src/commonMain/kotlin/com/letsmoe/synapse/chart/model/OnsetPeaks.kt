package com.letsmoe.synapse.chart.model

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max

class OnsetPeak(
    /** From the window start. */
    val frame: Int,
    val probability: Float,
)

/**
 * Where [probabilities] (one per encoder input frame, the first [ModelWindowSpec.marginFrames]
 * before the window) peaks at [threshold] or more, by frame. Of peaks closer than the minimum gap
 * the strongest is kept, so the peaks at a higher threshold are exactly these peaks that reach it.
 * Ported from generate.onset_peaks.
 */
fun onsetPeaks(probabilities: FloatArray, windows: ModelWindowSpec, minGapFrames: Int, threshold: Float): List<OnsetPeak> {
    val windowFrames = windows.marginFrames until windows.marginFrames + windows.windowFrames
    val candidates = windowFrames.filter { frame -> isOnsetPeak(probabilities, frame, threshold) }
    val kept = ArrayList<Int>()

    for (frame in candidates.sortedByDescending { candidate -> probabilities[candidate] }) {
        if (kept.all { keptFrame -> abs(frame - keptFrame) >= minGapFrames }) {
            kept.add(frame)
        }
    }
    return kept.sorted().map { frame -> OnsetPeak(frame - windows.marginFrames, probabilities[frame]) }
}

/** At least the threshold, above the frame before and not below the frame after: a plateau counts once, at its start. */
private fun isOnsetPeak(probabilities: FloatArray, frame: Int, threshold: Float): Boolean {
    val value = probabilities[frame]
    return value >= threshold && value > probabilities[frame - 1] && value >= probabilities[frame + 1]
}

/** Notes per second of a typical human chart at [starRating], linear between the points and flat beyond them. */
fun humanNoteRate(starRating: Double, points: List<NoteRatePoint>): Double {
    if (starRating <= points.first().starRating) {
        return points.first().notesPerSecond
    }
    if (starRating >= points.last().starRating) {
        return points.last().notesPerSecond
    }
    val upperIndex = points.indexOfFirst { point -> point.starRating >= starRating }
    val lower = points[upperIndex - 1]
    val upper = points[upperIndex]
    val fraction = (starRating - lower.starRating) / (upper.starRating - lower.starRating)
    return lower.notesPerSecond + fraction * (upper.notesPerSecond - lower.notesPerSecond)
}

/** The least distance between two note starts at [starRating]. Ported from generate.note_spacing_frames. */
fun noteSpacingFrames(starRating: Double, peaks: OnsetPeakSpec, framesPerSecond: Int): Int {
    val spacing = ceil(peaks.noteSpacingShare / humanNoteRate(starRating, peaks.humanNoteRates) * framesPerSecond).toInt()
    return max(peaks.minGapFrames, spacing)
}

/**
 * A window's note frames, playable by touch, from its onset peaks found at [OnsetPeakSpec.floor]:
 * strongest first, at most [OnsetPeakSpec.maxNoteRateShare] of the human note rate over the
 * [songFrames] of the window inside the song, peaks under the threshold only while fewer than
 * [OnsetPeakSpec.minNoteRateShare] of it are kept, and each [noteSpacingFrames] from the others and
 * from [previousNoteFrame] (the last note before the window, from the window start).
 * Ported from generate.playable_note_frames.
 */
fun playableNoteFrames(
    peaks: List<OnsetPeak>,
    starRating: Double,
    songFrames: Int,
    previousNoteFrame: Int?,
    spec: OnsetPeakSpec,
    framesPerSecond: Int,
): List<Int> {
    val expectedNotes = humanNoteRate(starRating, spec.humanNoteRates) * songFrames / framesPerSecond
    val maximum = ceil(spec.maxNoteRateShare * expectedNotes).toInt()
    val minimum = ceil(spec.minNoteRateShare * expectedNotes).toInt()
    val spacing = noteSpacingFrames(starRating, spec, framesPerSecond)
    val taken = listOfNotNull(previousNoteFrame)
    val kept = ArrayList<Int>()

    for (peak in peaks.filter { candidate -> candidate.frame < songFrames }.sortedByDescending { candidate -> candidate.probability }) {
        if (kept.size >= maximum || (peak.probability < spec.threshold && kept.size >= minimum)) {
            break
        }
        if ((kept + taken).all { other -> abs(peak.frame - other) >= spacing }) {
            kept.add(peak.frame)
        }
    }
    return kept.sorted()
}
