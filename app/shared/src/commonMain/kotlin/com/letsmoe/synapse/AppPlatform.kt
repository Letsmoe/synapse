package com.letsmoe.synapse

import androidx.compose.runtime.Composable
import com.letsmoe.synapse.audio.PreviewAudio
import com.letsmoe.synapse.audio.TrackSource
import com.letsmoe.synapse.chart.model.ChartModelPlatform
import com.letsmoe.synapse.game.SettingsStorage
import com.letsmoe.synapse.song.BundledMusic

class PickedTrack(val source: TrackSource, val displayName: String)

/** What each platform supplies to the shared app: persistence, a system file picker and optionally the learned chart model and bundled songs. */
interface AppPlatform {
    val settingsStorage: SettingsStorage

    /** Returns a function that opens the system picker; [onPicked] is not called if the user cancels. */
    @Composable
    fun rememberTrackPicker(onPicked: (PickedTrack) -> Unit): () -> Unit

    /** The encoded front-cover image embedded in [source], or null when it has none. Reads off the calling thread. */
    suspend fun readCoverArt(source: TrackSource): ByteArray?

    /** The learned chart model, or null where the platform does not ship it; songs are then charted procedurally. */
    val chartModel: ChartModelPlatform?
        get() = null

    /** The songs shipped with the app, or null where the platform ships none; the library then starts empty. */
    val bundledMusic: BundledMusic?
        get() = null

    /** [source] streamed and ready to play as a menu preview, or null where the platform has no previews. */
    suspend fun openPreviewAudio(source: TrackSource): PreviewAudio? {
        return null
    }
}
