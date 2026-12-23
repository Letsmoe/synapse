package com.letsmoe.synapse.song

import com.letsmoe.synapse.PickedTrack
import com.letsmoe.synapse.chart.Chart
import com.letsmoe.synapse.chart.Difficulty
import com.letsmoe.synapse.chart.model.ChartModelPlatform
import com.letsmoe.synapse.chart.model.ChartedSong
import com.letsmoe.synapse.chart.model.LogMelFrames
import com.letsmoe.synapse.chart.model.ModelCharter
import com.letsmoe.synapse.chart.model.logMelInParallel
import com.letsmoe.synapse.chart.model.resampleInParallel
import com.letsmoe.synapse.chart.model.trainingLevelMono
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.random.Random
import kotlin.time.TimeSource

/** Part of the chart cache key: bump it when the app's audio front end or note layout changes, so older charts are not reused. */
private const val CHARTING_VERSION = 5

/** The song's log-mel frames, computed once and shared by every difficulty. */
private class SongFeatures(val mel: LogMelFrames, val durationSeconds: Double)

/**
 * Charts a track with the learned model. Charts are cached on disk by the track's content, the
 * difficulty, the model version and [CHARTING_VERSION], so a cached difficulty needs no decoding at all; otherwise the
 * track is decoded and turned into log-mel frames on first use, and those are kept until [release].
 */
class ModelSongAnalysis(
    private val picked: PickedTrack,
    private val contentKey: String,
    private val model: ChartModelPlatform,
    private val decodes: TrackDecodeCache,
) : SongAnalysis {
    private val featuresLock = Mutex()
    private var features: SongFeatures? = null
    private val difficultyLocks = Difficulty.entries.associateWith { Mutex() }

    /** One build per difficulty at a time, so a second request for it waits and then reads the cache. */
    override suspend fun buildChart(difficulty: Difficulty): Chart {
        return difficultyLocks.getValue(difficulty).withLock { cachedOrNewChart(difficulty) }
    }

    override fun release() {
        features = null
    }

    private suspend fun cachedOrNewChart(difficulty: Difficulty): Chart {
        val cacheKey = withContext(Dispatchers.Default) { "$contentKey-${difficulty.name}-${model.spec.modelVersion}-$CHARTING_VERSION" }
        val cached = withContext(Dispatchers.IO) { model.chartCache.read(cacheKey) }
        if (cached != null) {
            model.logTiming("${picked.displayName} ${difficulty.name}: chart read from cache")
            return cached
        }
        val chart = withContext(Dispatchers.Default) { newChart(difficulty) }
        withContext(Dispatchers.IO) { model.chartCache.write(cacheKey, chart) }
        return chart
    }

    private suspend fun newChart(difficulty: Difficulty): Chart {
        val song = loadFeatures()
        val charter = ModelCharter(model.spec, model.runtime, Dispatchers.Default, model.parallelism)
        val charted = charter.chartSong(song.mel, model.spec.starRatingOf(difficulty), Random(contentKey.hashCode() + difficulty.ordinal))
        val layoutStarted = TimeSource.Monotonic.markNow()
        val chart = model.layOutChart(charted.notes, song.durationSeconds)
        logCharting(difficulty, charted, chart, layoutStarted.elapsedNow().inWholeMilliseconds)
        return chart
    }

    private suspend fun loadFeatures(): SongFeatures {
        return featuresLock.withLock { existingOrNewFeatures() }
    }

    private suspend fun existingOrNewFeatures(): SongFeatures {
        val existing = features
        if (existing != null) {
            return existing
        }
        val computed = computeFeatures()
        features = computed
        return computed
    }

    private suspend fun computeFeatures(): SongFeatures {
        val audio = model.spec.audio
        val decodeStarted = TimeSource.Monotonic.markNow()
        val track = decodes.decoded(picked)
        val mono = trainingLevelMono(track)
        val resampleStarted = TimeSource.Monotonic.markNow()
        val samples = resampleInParallel(mono, track.sampleRate, audio.sampleRate, model.parallelism, Dispatchers.Default)
        val melStarted = TimeSource.Monotonic.markNow()
        val mel = logMelInParallel(samples, audio, model.parallelism, Dispatchers.Default)
        model.logTiming(
            "${picked.displayName}: ${track.durationSeconds.toInt()} s of audio, decode ${(resampleStarted - decodeStarted).inWholeMilliseconds} ms, " +
                "resample ${(melStarted - resampleStarted).inWholeMilliseconds} ms, log-mel ${melStarted.elapsedNow().inWholeMilliseconds} ms " +
                "(${mel.frameCount} frames)",
        )
        return SongFeatures(mel, track.durationSeconds)
    }

    private fun logCharting(difficulty: Difficulty, charted: ChartedSong, chart: Chart, layoutMilliseconds: Long) {
        model.logTiming(
            "${picked.displayName} ${difficulty.name}: ${charted.windowCount} windows, model ${charted.total.inWholeMilliseconds} ms " +
                "(encoder ${charted.encoderBusy.inWholeMilliseconds} ms summed over threads, decoder ${charted.decoderBusy.inWholeMilliseconds} ms), " +
                "${charted.tokenCount} tokens, " +
                "${charted.notes.size} notes, chart layout $layoutMilliseconds ms, ${chart.noteList.size} notes in chart",
        )
    }
}
