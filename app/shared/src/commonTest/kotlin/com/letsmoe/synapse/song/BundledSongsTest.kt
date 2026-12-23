package com.letsmoe.synapse.song

import com.letsmoe.synapse.chart.Chart
import com.letsmoe.synapse.chart.ChartChainNode
import com.letsmoe.synapse.chart.ChartCodec
import com.letsmoe.synapse.chart.ChartNote
import com.letsmoe.synapse.chart.Difficulty
import com.letsmoe.synapse.chart.NoteType
import com.letsmoe.synapse.chart.PageEntry
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** A chart exactly as training/src/synapse_model/bundle.py writes it (see tests/model/test_bundle.py). */
private val PYTHON_WRITTEN_CHART = """
    synapse-chart 1
    140.0 480 12.5 0.0
    2
    0 0 0 0 1e-05 0
    1 3 480 480 0.36374999999999996 2 480 0 0.9 960 0 0.1
    1
    0 1920 1
""".trimIndent() + "\n"

private val CREDITS_JSON = """
    [
      {
        "title": "Poison",
        "artist": "Quaro",
        "album": "Poison",
        "genre": "Electronic",
        "durationSeconds": 240.1,
        "licenseName": "CC BY 4.0",
        "licenseUrl": "https://creativecommons.org/licenses/by/4.0/",
        "sourcePageUrl": "https://example.org/quaro/poison",
        "audioFile": "quaro-poison/poison.mp3",
        "coverFile": "quaro-poison/cover.png",
        "attributionText": "\"Poison\" by Quaro, licensed under CC BY 4.0"
      },
      {
        "title": "Hella",
        "artist": "Broke For Free",
        "album": "Petal",
        "genre": "Electronic",
        "durationSeconds": 200.0,
        "licenseName": "CC BY 3.0",
        "licenseUrl": "https://creativecommons.org/licenses/by/3.0/",
        "sourcePageUrl": "https://example.org/broke-for-free/hella",
        "audioFile": "broke-for-free-hella/hella.mp3",
        "coverFile": "broke-for-free-hella/cover.jpg",
        "attributionText": "\"Hella\" by Broke For Free, licensed under CC BY 3.0"
      }
    ]
""".trimIndent()

private fun chartWithBpm(bpm: Double): Chart {
    val notes = listOf(ChartNote(0, NoteType.Tap, 0, 0, 0.5, emptyList()))
    return Chart(bpm, 480, 60.0, 0.0, notes, listOf(PageEntry(0, 1920, 1)))
}

/** Every file `go-task music:app` would ship for [CREDITS_JSON]; each chart's BPM tells the difficulty apart. */
private fun bundledFiles(): MutableMap<String, ByteArray> {
    val files = mutableMapOf("music/credits.json" to CREDITS_JSON.encodeToByteArray())
    for (folder in listOf("quaro-poison", "broke-for-free-hella")) {
        for (difficulty in Difficulty.entries) {
            val chart = chartWithBpm(100.0 + difficulty.ordinal)
            files["music/$folder/${difficulty.name.lowercase()}.chart"] = ChartCodec.encode(chart).encodeToByteArray()
        }
    }
    return files
}

class BundledSongsTest {
    @Test
    fun aChartWrittenByTheBundlingScriptDecodes() {
        val chart = ChartCodec.decode(PYTHON_WRITTEN_CHART)

        assertEquals(140.0, chart.bpm)
        assertEquals(480, chart.timeBase)
        assertEquals(12.5, chart.length)
        assertEquals(ChartNote(0, NoteType.Tap, 0, 0, 1e-05, emptyList()), chart.noteList[0])
        val chain = chart.noteList[1]
        assertEquals(NoteType.Chain, chain.type)
        assertEquals(0.36374999999999996, chain.x)
        assertEquals(listOf(ChartChainNode(480, 0, 0.9), ChartChainNode(960, 0, 0.1)), chain.nodes)
        assertEquals(listOf(PageEntry(0, 1920, 1)), chart.pageList)
    }

    @Test
    fun creditsMapToTitlesArtistsAndAssetPaths() {
        val credits = parseSongCredits(CREDITS_JSON)

        assertEquals(listOf("Poison", "Hella"), credits.map { credit -> credit.title })
        assertEquals(listOf("Quaro", "Broke For Free"), credits.map { credit -> credit.artist })
        val poison = credits[0]
        assertEquals("quaro-poison", poison.folder)
        assertEquals("music/quaro-poison/poison.mp3", poison.audioPath)
        assertEquals("music/quaro-poison/cover.png", poison.coverPath)
        assertEquals("music/quaro-poison/expert.chart", poison.chartPath(Difficulty.Expert))
        assertEquals("\"Poison\" by Quaro, licensed under CC BY 4.0", poison.attributionText)
        assertEquals("https://creativecommons.org/licenses/by/4.0/", poison.licenseUrl)
        assertEquals("https://example.org/quaro/poison", poison.sourcePageUrl)
    }

    @Test
    fun aCreditWithoutAttributionIsRejected() {
        assertFailsWith<IllegalArgumentException> { parseSongCredits("""[{"title": "Poison"}]""") }
    }

    @Test
    fun everyBundledSongHasAllFiveDifficulties() {
        val files = bundledFiles()

        val songs = runBlocking { loadBundledSongs { path -> files[path] } }

        assertEquals(listOf("Poison", "Hella"), songs.map { song -> song.credit.title })
        for (song in songs) {
            assertEquals(Difficulty.entries.toSet(), song.charts.keys)
            for (difficulty in Difficulty.entries) {
                assertEquals(100.0 + difficulty.ordinal, song.charts.getValue(difficulty).bpm)
            }
        }
    }

    @Test
    fun aMissingChartLeavesOnlyThatDifficultyOut() {
        val files = bundledFiles()
        files.remove("music/broke-for-free-hella/chaos.chart")

        val songs = runBlocking { loadBundledSongs { path -> files[path] } }

        assertEquals(Difficulty.entries.toSet(), songs[0].charts.keys)
        assertEquals(Difficulty.entries.toSet() - Difficulty.Chaos, songs[1].charts.keys)
    }

    @Test
    fun noCreditsMeansNoBundledSongs() {
        val songs = runBlocking { loadBundledSongs { _ -> null } }

        assertTrue(songs.isEmpty())
    }
}
