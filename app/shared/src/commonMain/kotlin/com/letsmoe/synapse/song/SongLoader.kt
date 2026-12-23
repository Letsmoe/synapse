package com.letsmoe.synapse.song

import com.letsmoe.synapse.PickedTrack
import com.letsmoe.synapse.audio.TrackPlayback
import com.letsmoe.synapse.audio.createTrackPlayback
import com.letsmoe.synapse.chart.AnalysisHandle
import com.letsmoe.synapse.chart.Chart
import com.letsmoe.synapse.chart.ChartGenerator
import com.letsmoe.synapse.chart.Difficulty
import com.letsmoe.synapse.chart.createChartGenerator
import com.letsmoe.synapse.chart.model.ChartModelPlatform
import com.letsmoe.synapse.game.PlayerSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * What is kept of a track while it is in the library, so switching difficulty only pays for that
 * difficulty's chart. [buildChart] may run for several difficulties at once. [release] frees it.
 */
interface SongAnalysis {
    suspend fun buildChart(difficulty: Difficulty): Chart

    fun release()
}

/** The procedural generator's difficulty independent analysis, held natively. */
private class ProceduralSongAnalysis(
    private val generator: ChartGenerator,
    private val handle: AnalysisHandle,
) : SongAnalysis {
    override suspend fun buildChart(difficulty: Difficulty): Chart {
        return withContext(Dispatchers.Default) { generator.buildChart(handle, difficulty) }
    }

    override fun release() {
        generator.release(handle)
    }
}

/** Charts [picked] with the learned model when the platform has one, else with the procedural generator. */
suspend fun analyzeSong(picked: PickedTrack, chartModel: ChartModelPlatform?, decodes: TrackDecodeCache): SongAnalysis {
    if (chartModel == null) {
        return analyzeProcedurally(picked, decodes)
    }
    return ModelSongAnalysis(picked, chartModel.contentKey(picked.source), chartModel, decodes)
}

/** Analyzes [picked]; only [decodes] keeps the decoded audio. */
private suspend fun analyzeProcedurally(picked: PickedTrack, decodes: TrackDecodeCache): SongAnalysis {
    val track = decodes.decoded(picked)
    return withContext(Dispatchers.Default) {
        val generator = createChartGenerator()
        ProceduralSongAnalysis(generator, generator.analyze(track.toMono(), track.sampleRate))
    }
}

/** Opens a playback stream for [picked]. The caller must release it. */
suspend fun openPlayback(picked: PickedTrack, settings: PlayerSettings, decodes: TrackDecodeCache): TrackPlayback {
    val track = decodes.decoded(picked)
    return createTrackPlayback(track, settings)
}
