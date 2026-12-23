package com.letsmoe.synapse.chart.model

import com.letsmoe.synapse.chart.Difficulty

/** The constants of data/model/onnx/manifest.json, as exported from training/src/synapse_model/config.py. */
internal fun manifestSpec(onsetPeaks: OnsetPeakSpec = manifestOnsetPeaks()): ModelSpec {
    return ModelSpec(
        modelVersion = "test",
        audio = ModelAudioSpec(
            sampleRate = 24000,
            hopLength = 240,
            fftSize = 1024,
            melBands = 80,
            framesPerSecond = 100,
            silenceValue = -13.815510557964274f,
        ),
        windows = ModelWindowSpec(
            windowFrames = 800,
            marginFrames = 100,
            encoderInputFrames = 1000,
            maxSequenceTokens = 1024,
            promptBudgetTokens = 512,
        ),
        tokens = ModelTokenSpec(
            bos = 1,
            eos = 2,
            sep = 3,
            difficultyBase = 4,
            difficultyBuckets = 10,
            pastTimeBase = 14,
            timeBase = 814,
            tap = 1614,
            flick = 1615,
            hold = 1616,
            chain = 1617,
            xBase = 1618,
            xBins = 16,
            durationBase = 1634,
            durationStepFrames = 5,
            maxDurationSteps = 80,
        ),
        onsetPeaks = onsetPeaks,
        temperature = 0.8,
        difficultyStars = mapOf(
            Difficulty.Easy to 1.5,
            Difficulty.Normal to 2.5,
            Difficulty.Hard to 3.5,
            Difficulty.Expert to 4.8,
            Difficulty.Chaos to 6.2,
        ),
    )
}

internal const val VOCABULARY_SIZE = 1714

/** Without arguments, nothing caps or spaces a window's notes beyond the minimum gap. */
internal fun manifestOnsetPeaks(
    minNoteRateShare: Double = 0.7,
    maxNoteRateShare: Double = 100.0,
    noteSpacingShare: Double = 0.0,
    humanNoteRates: List<NoteRatePoint> = listOf(NoteRatePoint(1.25, 0.69), NoteRatePoint(1.75, 1.03), NoteRatePoint(2.25, 1.57)),
): OnsetPeakSpec {
    return OnsetPeakSpec(
        threshold = 0.7f,
        minGapFrames = 5,
        floor = 0.5f,
        minNoteRateShare = minNoteRateShare,
        maxNoteRateShare = maxNoteRateShare,
        noteSpacingShare = noteSpacingShare,
        humanNoteRates = humanNoteRates,
    )
}
