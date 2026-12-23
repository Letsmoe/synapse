package com.letsmoe.synapse.chart.model

import com.letsmoe.synapse.audio.DecodedTrack
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlin.math.sqrt

/**
 * Mono at the level the model was trained on. The training audio was downmixed by ffmpeg's `-ac 1`,
 * which mixes stereo as (left + right) / sqrt(2), 3 dB louder than the channel average; the onset
 * threshold is sensitive to that. Other channel layouts get the plain average.
 */
fun trainingLevelMono(track: DecodedTrack): FloatArray {
    val average = track.toMono()
    if (track.channelCount != 2) {
        return average
    }
    val stereoGain = sqrt(2f)
    return FloatArray(average.size) { index -> average[index] * stereoGain }
}

/** Resamples [mono] to [targetRate], splitting the output into [chunkCount] ranges computed on [dispatcher]. */
suspend fun resampleInParallel(
    mono: FloatArray,
    sourceRate: Int,
    targetRate: Int,
    chunkCount: Int,
    dispatcher: CoroutineDispatcher,
): FloatArray {
    val resampler = Resampler(sourceRate, targetRate)
    val output = FloatArray(resampler.outputLength(mono.size))
    forEachRangeInParallel(output.size, chunkCount, dispatcher) { fromIndex, toIndex ->
        resampler.resampleRange(mono, output, fromIndex, toIndex)
    }
    return output
}

/** Log-mel frames of [samples] (at the model's sample rate), split into [chunkCount] frame ranges computed on [dispatcher]. */
suspend fun logMelInParallel(
    samples: FloatArray,
    audio: ModelAudioSpec,
    chunkCount: Int,
    dispatcher: CoroutineDispatcher,
): LogMelFrames {
    val spectrogram = LogMelSpectrogram(audio)
    val frameCount = spectrogram.frameCount(samples.size)
    val values = FloatArray(frameCount * audio.melBands)
    forEachRangeInParallel(frameCount, chunkCount, dispatcher) { fromFrame, toFrame ->
        spectrogram.computeFrames(samples, values, fromFrame, toFrame)
    }
    return LogMelFrames(values, frameCount, audio.melBands)
}

private suspend fun forEachRangeInParallel(
    totalCount: Int,
    chunkCount: Int,
    dispatcher: CoroutineDispatcher,
    work: (fromIndex: Int, toIndex: Int) -> Unit,
) {
    val chunkSize = (totalCount + chunkCount - 1) / chunkCount
    coroutineScope {
        val chunks = (0 until totalCount step maxOf(1, chunkSize)).map { fromIndex ->
            async(dispatcher) { work(fromIndex, minOf(totalCount, fromIndex + chunkSize)) }
        }
        chunks.awaitAll()
    }
}
