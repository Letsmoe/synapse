package com.letsmoe.synapse.chart.model

import kotlin.test.Test
import kotlin.test.assertEquals

class OnsetPeaksTest {
    private val spec = manifestSpec()

    private fun probabilities(vararg framesAndValues: Pair<Int, Float>): FloatArray {
        val values = FloatArray(spec.windows.encoderInputFrames)
        for ((frame, value) in framesAndValues) {
            values[frame] = value
        }
        return values
    }

    private fun peaks(values: FloatArray): List<Int> {
        return onsetPeaks(values, spec.windows, spec.onsetPeaks.minGapFrames, spec.onsetPeaks.threshold).map { peak -> peak.frame }
    }

    @Test
    fun peaksAtOrAboveTheThresholdCountFromTheWindowStart() {
        val values = probabilities(150 to 0.9f, 300 to 0.7f, 400 to 0.69f)

        assertEquals(listOf(50, 200), peaks(values))
    }

    @Test
    fun peaksInTheMarginsAreIgnored() {
        val values = probabilities(98 to 0.95f, 100 to 0.8f, 899 to 0.8f, 901 to 0.95f)

        assertEquals(listOf(0, 799), peaks(values))
    }

    @Test
    fun aPlateauCountsOnceAtItsStart() {
        val values = probabilities(200 to 0.8f, 201 to 0.8f, 202 to 0.8f)

        assertEquals(listOf(100), peaks(values))
    }

    @Test
    fun ofClosePeaksTheStrongestIsKept() {
        val values = probabilities(200 to 0.8f, 204 to 0.9f, 209 to 0.75f, 220 to 0.71f)

        assertEquals(listOf(104, 109, 120), peaks(values))
    }

    @Test
    fun aRisingSlopeOnlyPeaksAtItsTop() {
        val values = probabilities(300 to 0.75f, 301 to 0.85f, 302 to 0.95f, 303 to 0.5f)

        assertEquals(listOf(202), peaks(values))
    }

    @Test
    fun peaksAtAHigherThresholdAreTheFloorsPeaksThatReachIt() {
        val values = probabilities(200 to 0.6f, 203 to 0.55f, 400 to 0.8f, 402 to 0.95f, 600 to 0.52f)

        val floorPeaks = onsetPeaks(values, spec.windows, spec.onsetPeaks.minGapFrames, spec.onsetPeaks.floor)

        assertEquals(listOf(100, 302, 500), floorPeaks.map { peak -> peak.frame })
        assertEquals(peaks(values), floorPeaks.filter { peak -> peak.probability >= spec.onsetPeaks.threshold }.map { peak -> peak.frame })
    }

    @Test
    fun theHumanNoteRateIsLinearBetweenPointsAndFlatBeyondThem() {
        val points = spec.onsetPeaks.humanNoteRates

        assertEquals(0.69, humanNoteRate(0.5, points), 1e-9)
        assertEquals((0.69 + 1.03) / 2, humanNoteRate(1.5, points), 1e-9)
        assertEquals(1.03, humanNoteRate(1.75, points), 1e-9)
        assertEquals(1.57, humanNoteRate(9.0, points), 1e-9)
    }

    /** At 1.75 stars, 1.03 notes per second: an 8 s window expects 8.24 notes. */
    private fun playable(
        peaks: List<OnsetPeak>,
        onsetPeaks: OnsetPeakSpec,
        songFrames: Int = 800,
        previousNoteFrame: Int? = null,
    ): List<Int> {
        return playableNoteFrames(peaks, starRating = 1.75, songFrames, previousNoteFrame, onsetPeaks, framesPerSecond = 100)
    }

    private fun evenlySpaced(values: List<Float>): List<OnsetPeak> {
        return values.mapIndexed { index, value -> OnsetPeak(index * 20, value) }
    }

    @Test
    fun theSpacingWidensAsTheStarRatingFalls() {
        val onsetPeaks = manifestOnsetPeaks(noteSpacingShare = 0.5)

        assertEquals(73, noteSpacingFrames(1.0, onsetPeaks, framesPerSecond = 100))
        assertEquals(39, noteSpacingFrames(2.0, onsetPeaks, framesPerSecond = 100))
        assertEquals(5, noteSpacingFrames(2.0, manifestOnsetPeaks(), framesPerSecond = 100))
    }

    @Test
    fun aDenseWindowKeepsItsStrongestPeaksUpToTheMaximumRate() {
        // At most ceil(1.0 * 8.24) = 9 notes.
        val peaks = evenlySpaced(List(10) { 0.8f } + List(3) { 0.9f })

        val frames = playable(peaks, manifestOnsetPeaks(maxNoteRateShare = 1.0))

        assertEquals(listOf(0, 20, 40, 60, 80, 100, 200, 220, 240), frames)
    }

    @Test
    fun aSparseWindowIsToppedUpWithWeakerPeaksToTheMinimumRate() {
        // At least ceil(0.5 * 8.24) = 5 notes; peaks under the threshold beyond that stay out.
        val peaks = evenlySpaced(listOf(0.9f, 0.6f, 0.55f, 0.6f, 0.52f, 0.51f, 0.9f, 0.6f))

        val frames = playable(peaks, manifestOnsetPeaks(minNoteRateShare = 0.5))

        assertEquals(listOf(0, 20, 60, 120, 140), frames)
    }

    @Test
    fun ofTwoPeaksCloserThanTheSpacingTheStrongerIsKept() {
        val peaks = listOf(OnsetPeak(100, 0.8f), OnsetPeak(160, 0.9f), OnsetPeak(300, 0.8f))

        assertEquals(listOf(160, 300), playable(peaks, manifestOnsetPeaks(noteSpacingShare = 1.0)))
    }

    @Test
    fun aPeakTooCloseToThePreviousWindowsLastNoteIsDropped() {
        val peaks = listOf(OnsetPeak(20, 0.9f), OnsetPeak(200, 0.9f))

        assertEquals(listOf(200), playable(peaks, manifestOnsetPeaks(noteSpacingShare = 1.0), previousNoteFrame = -50))
    }

    @Test
    fun peaksAfterTheSongEndsAreIgnored() {
        val peaks = listOf(OnsetPeak(10, 0.9f), OnsetPeak(150, 0.9f))

        assertEquals(listOf(10), playable(peaks, manifestOnsetPeaks(), songFrames = 100))
    }
}
