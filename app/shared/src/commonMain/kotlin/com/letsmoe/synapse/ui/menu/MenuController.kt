package com.letsmoe.synapse.ui.menu

import androidx.compose.ui.graphics.ImageBitmap
import com.letsmoe.synapse.AppPlatform
import com.letsmoe.synapse.PickedTrack
import com.letsmoe.synapse.chart.Chart
import com.letsmoe.synapse.chart.Difficulty
import com.letsmoe.synapse.song.BundledMusic
import com.letsmoe.synapse.song.BundledSong
import com.letsmoe.synapse.song.SongAnalysis
import com.letsmoe.synapse.song.TrackDecodeCache
import com.letsmoe.synapse.song.analyzeSong
import com.letsmoe.synapse.song.loadBundledSongs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.decodeToImageBitmap

/**
 * Loads the bundled songs, imports tracks and builds charts, keeping each track's analysis for as long as it is in the library.
 * After a track's first chart, its other difficulties are built in the background, concurrently, so switching
 * difficulty is usually instant; selecting one that is not built yet builds it on demand.
 */
class MenuController(
    private val state: MenuState,
    private val scope: CoroutineScope,
    private val platform: AppPlatform,
    private val decodes: TrackDecodeCache,
) {
    private val analyses = mutableMapOf<Int, SongAnalysis>()
    private val backgroundBuilds = mutableMapOf<Int, Job>()

    /** Bundled songs bring all their charts, so they need no analysis; their covers load one by one afterwards. */
    fun loadBundledLibrary() {
        val music = platform.bundledMusic
        if (music == null) {
            return
        }
        scope.launch { tryAddBundledSongs(music) }
    }

    fun importTrack(picked: PickedTrack) {
        scope.launch { whileGenerating("Could not load ${picked.displayName}") { addToLibrary(picked) } }
    }

    fun selectDifficulty(difficulty: Difficulty) {
        val song = state.selectedSong
        state.selectDifficulty(difficulty)
        val analysis = analyses[song.id]
        if (analysis == null || song.charts.containsKey(difficulty)) {
            return
        }
        scope.launch {
            whileGenerating("Could not build a ${difficulty.name} chart") { buildAndStore(song.id, analysis, difficulty) }
        }
    }

    fun release() {
        backgroundBuilds.values.forEach(Job::cancel)
        backgroundBuilds.clear()
        analyses.values.forEach(SongAnalysis::release)
        analyses.clear()
    }

    /** Shows the generating state for the duration of [work]; a failure becomes a notice instead of a crash. */
    private suspend fun whileGenerating(failureMessage: String, work: suspend () -> Unit) {
        state.isGenerating = true
        state.errorNotice = null
        try {
            work()
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (failure: Exception) {
            state.errorNotice = "$failureMessage: ${failure.message}"
        } finally {
            state.isGenerating = false
        }
    }

    private suspend fun tryAddBundledSongs(music: BundledMusic) {
        try {
            addBundledSongs(music)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (failure: Exception) {
            state.errorNotice = "Could not load the bundled songs: ${failure.message}"
        }
    }

    private suspend fun addBundledSongs(music: BundledMusic) {
        val bundledSongs = withContext(Dispatchers.Default) { loadBundledSongs(music::readFile) }
        val songIds = state.addBundledSongs(bundledSongs) { songId, bundled -> bundledLibrarySong(songId, bundled, bundledTrack(music, bundled)) }
        scope.launch { loadBundledCovers(music, songIds.zip(bundledSongs)) }
    }

    private fun bundledTrack(music: BundledMusic, bundled: BundledSong): PickedTrack {
        return PickedTrack(music.trackSource(bundled.credit.audioPath), bundled.credit.title)
    }

    private suspend fun loadBundledCovers(music: BundledMusic, bundledSongsWithIds: List<Pair<Int, BundledSong>>) {
        for ((songId, bundled) in bundledSongsWithIds) {
            val cover = loadBundledCover(music, bundled)
            if (cover != null) {
                state.storeCover(songId, cover)
            }
        }
    }

    /** Artwork is decoration: a song without readable art keeps the placeholder cover. */
    private suspend fun loadBundledCover(music: BundledMusic, bundled: BundledSong): ImageBitmap? {
        try {
            return decodeCover(music.readFile(bundled.credit.coverPath))
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (failure: Exception) {
            return null
        }
    }

    private suspend fun addToLibrary(picked: PickedTrack) {
        val analysis = analyzeSong(picked, platform.chartModel, decodes)
        val chart = buildFirstChart(analysis)
        val cover = loadCover(picked)
        val songId = state.addSong { songId -> uploadedSong(songId, picked, cover, chart) }
        analyses[songId] = analysis
        backgroundBuilds[songId] = scope.launch { buildRemainingCharts(songId, analysis) }
    }

    private suspend fun buildFirstChart(analysis: SongAnalysis): Chart {
        try {
            return analysis.buildChart(UPLOAD_DIFFICULTY)
        } catch (failure: Exception) {
            analysis.release()
            throw failure
        }
    }

    private suspend fun buildAndStore(songId: Int, analysis: SongAnalysis, difficulty: Difficulty) {
        state.storeChart(songId, difficulty, analysis.buildChart(difficulty))
    }

    /**
     * Builds the missing difficulties concurrently: a chart's decoding runs on one thread, so one
     * chart at a time leaves most cores idle. A failure here is not shown: selecting that
     * difficulty builds it again and reports the failure then.
     */
    private suspend fun buildRemainingCharts(songId: Int, analysis: SongAnalysis) {
        val missing = Difficulty.entries.filter { difficulty -> !hasChart(songId, difficulty) }
        coroutineScope {
            for (difficulty in missing) {
                launch { tryBuildAndStore(songId, analysis, difficulty) }
            }
        }
    }

    private suspend fun tryBuildAndStore(songId: Int, analysis: SongAnalysis, difficulty: Difficulty) {
        try {
            buildAndStore(songId, analysis, difficulty)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (failure: Exception) {
            return
        }
    }

    private fun hasChart(songId: Int, difficulty: Difficulty): Boolean {
        return state.songs.any { song -> song.id == songId && song.charts.containsKey(difficulty) }
    }

    /** Artwork is decoration: a track without readable art keeps the placeholder cover. */
    private suspend fun loadCover(picked: PickedTrack): ImageBitmap? {
        try {
            return decodeCover(platform.readCoverArt(picked.source))
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (failure: Exception) {
            return null
        }
    }

    private suspend fun decodeCover(bytes: ByteArray?): ImageBitmap? {
        if (bytes == null) {
            return null
        }
        return withContext(Dispatchers.Default) { bytes.decodeToImageBitmap() }
    }
}
