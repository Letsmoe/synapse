package com.letsmoe.synapse.ui.menu

import androidx.compose.ui.graphics.ImageBitmap
import com.letsmoe.synapse.PickedTrack
import com.letsmoe.synapse.chart.Chart
import com.letsmoe.synapse.chart.Difficulty
import com.letsmoe.synapse.song.BundledSong

/** A track in the menu's library. Bundled songs bring every chart; an upload's charts are generated per difficulty on demand and kept. */
data class LibrarySong(
    val id: Int,
    val title: String,
    val artist: String,
    val badge: String,
    val description: String,
    /** The artwork, or null for the placeholder cover until it is loaded or when the track has none. */
    val cover: ImageBitmap?,
    /** Null only for the placeholder entry, which cannot be played. */
    val track: PickedTrack?,
    val difficulty: Difficulty,
    val bestScore: Int,
    val charts: Map<Difficulty, Chart>,
) {
    val chart: Chart?
        get() = charts[difficulty]
}

/** Difficulty of the first chart built for an uploaded track. */
val UPLOAD_DIFFICULTY = Difficulty.Normal

fun uploadedSong(songId: Int, picked: PickedTrack, cover: ImageBitmap?, chart: Chart): LibrarySong {
    return LibrarySong(
        id = songId,
        title = picked.displayName,
        artist = "Unknown",
        badge = "C",
        description = "A newly uploaded song.",
        cover = cover,
        track = picked,
        difficulty = UPLOAD_DIFFICULTY,
        bestScore = 0,
        charts = mapOf(UPLOAD_DIFFICULTY to chart),
    )
}

/** Difficulty a bundled song starts on. */
val BUNDLED_DIFFICULTY = Difficulty.Normal

/** A song shipped with the app; its cover is loaded separately. */
fun bundledLibrarySong(songId: Int, bundled: BundledSong, track: PickedTrack): LibrarySong {
    val credit = bundled.credit
    return LibrarySong(
        id = songId,
        title = credit.title,
        artist = credit.artist,
        badge = "C",
        description = credit.genre,
        cover = null,
        track = track,
        difficulty = BUNDLED_DIFFICULTY,
        bestScore = 0,
        charts = bundled.charts,
    )
}

data class MenuMessage(
    val id: Int,
    val from: String,
    val subject: String,
    val body: String,
    val isRead: Boolean,
)

enum class NavId(val label: String, val subLabel: String, val isLocked: Boolean) {
    Solo("Solo", "Play", false),
    Practice("Practice", "Drill", true),
    Course("Course", "Challenge", true),
    Event("Event", "Limited", true),
}

enum class MenuPanelId(val title: String) {
    Messages("Messages"),
    Stats("Stats"),
    Settings("Settings"),
    Credits("Credits"),
}

/** Account figures the menu shows. There is no account system, so these are fixed placeholders. */
class PlayerProfile(
    val username: String,
    val rating: Double,
    val ratingCurrent: Int,
    val ratingMax: Int,
    val fragments: Int,
    val memories: Int,
) {
    val ratingFraction: Float
        get() = ratingCurrent.toFloat() / ratingMax
}

val PLACEHOLDER_PROFILE = PlayerProfile(
    username = "ink",
    rating = 12.41,
    ratingCurrent = 2430,
    ratingMax = 8000,
    fragments = 8756,
    memories = 315,
)
