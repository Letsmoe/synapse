package com.letsmoe.synapse.song

import com.letsmoe.synapse.audio.TrackSource
import com.letsmoe.synapse.chart.Chart
import com.letsmoe.synapse.chart.ChartCodec
import com.letsmoe.synapse.chart.Difficulty
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** The bundled songs' folder among the app's files, as `go-task music:app` lays it out. */
const val BUNDLED_MUSIC_DIRECTORY = "music"
private const val CREDITS_FILE = "credits.json"
private const val CHART_SUFFIX = ".chart"

/** Songs shipped inside the app, with charts made ahead of time by `go-task music:app`. */
interface BundledMusic {
    /** Bytes of a shipped file, by its path under the app's files, or null when it is absent. Reads off the calling thread. */
    suspend fun readFile(path: String): ByteArray?

    fun trackSource(path: String): TrackSource
}

/** One entry of music/credits.json: a bundled song, who made it and under which licence. Files are relative to music/. */
data class SongCredit(
    val title: String,
    val artist: String,
    val album: String,
    val genre: String,
    val licenseName: String,
    val licenseUrl: String,
    val sourcePageUrl: String,
    val attributionText: String,
    val audioFile: String,
    val coverFile: String,
) {
    /** The song's folder under music/, holding its audio, cover and charts. */
    val folder: String
        get() = audioFile.substringBeforeLast('/')

    val audioPath: String
        get() = "$BUNDLED_MUSIC_DIRECTORY/$audioFile"

    val coverPath: String
        get() = "$BUNDLED_MUSIC_DIRECTORY/$coverFile"

    fun chartPath(difficulty: Difficulty): String {
        return "$BUNDLED_MUSIC_DIRECTORY/$folder/${difficulty.name.lowercase()}$CHART_SUFFIX"
    }
}

class BundledSong(val credit: SongCredit, val charts: Map<Difficulty, Chart>)

/** Throws [IllegalArgumentException] when [text] is not a credits list. */
fun parseSongCredits(text: String): List<SongCredit> {
    return Json.parseToJsonElement(text).jsonArray.map { entry -> songCredit(entry.jsonObject) }
}

private fun songCredit(entry: JsonObject): SongCredit {
    return SongCredit(
        title = stringField(entry, "title"),
        artist = stringField(entry, "artist"),
        album = stringField(entry, "album"),
        genre = stringField(entry, "genre"),
        licenseName = stringField(entry, "licenseName"),
        licenseUrl = stringField(entry, "licenseUrl"),
        sourcePageUrl = stringField(entry, "sourcePageUrl"),
        attributionText = stringField(entry, "attributionText"),
        audioFile = stringField(entry, "audioFile"),
        coverFile = stringField(entry, "coverFile"),
    )
}

private fun stringField(entry: JsonObject, name: String): String {
    val value = entry[name]
    requireNotNull(value) { "Credit entry has no $name" }
    return value.jsonPrimitive.content
}

/**
 * Reads the credits list and every song's charts with [readFile]. No credits file means no bundled
 * songs; a missing chart leaves only that difficulty out.
 */
suspend fun loadBundledSongs(readFile: suspend (String) -> ByteArray?): List<BundledSong> {
    val creditsBytes = readFile("$BUNDLED_MUSIC_DIRECTORY/$CREDITS_FILE")
    if (creditsBytes == null) {
        return emptyList()
    }
    return parseSongCredits(creditsBytes.decodeToString()).map { credit -> BundledSong(credit, loadCharts(credit, readFile)) }
}

private suspend fun loadCharts(credit: SongCredit, readFile: suspend (String) -> ByteArray?): Map<Difficulty, Chart> {
    val charts = mutableMapOf<Difficulty, Chart>()
    for (difficulty in Difficulty.entries) {
        val bytes = readFile(credit.chartPath(difficulty))
        if (bytes != null) {
            charts[difficulty] = ChartCodec.decode(bytes.decodeToString())
        }
    }
    return charts
}
