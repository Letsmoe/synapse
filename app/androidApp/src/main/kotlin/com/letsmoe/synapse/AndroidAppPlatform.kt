package com.letsmoe.synapse

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import com.letsmoe.synapse.audio.PreviewAudio
import com.letsmoe.synapse.audio.SharedPreferencesSettingsStorage
import com.letsmoe.synapse.audio.TrackSource
import com.letsmoe.synapse.audio.openMediaPlayerPreview
import com.letsmoe.synapse.chart.model.AndroidChartModelPlatform
import com.letsmoe.synapse.chart.model.ChartModelPlatform
import com.letsmoe.synapse.game.SettingsStorage
import com.letsmoe.synapse.song.AssetBundledMusic
import com.letsmoe.synapse.song.BundledMusic
import com.letsmoe.synapse.song.extractId3Cover
import com.letsmoe.synapse.song.id3TagLength
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.InputStream

private const val ID3_HEADER_SIZE = 10

class AndroidAppPlatform(private val context: Context) : AppPlatform {
    override val settingsStorage: SettingsStorage = SharedPreferencesSettingsStorage(context)

    override val chartModel: ChartModelPlatform = AndroidChartModelPlatform(context)

    override val bundledMusic: BundledMusic = AssetBundledMusic(context)

    @Composable
    override fun rememberTrackPicker(onPicked: (PickedTrack) -> Unit): () -> Unit {
        val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                onPicked(PickedTrack(TrackSource(context, uri), displayNameOf(uri)))
            }
        }
        return { launcher.launch(arrayOf("audio/*")) }
    }

    override suspend fun openPreviewAudio(source: TrackSource): PreviewAudio {
        return openMediaPlayerPreview(source)
    }

    override suspend fun readCoverArt(source: TrackSource): ByteArray? {
        return withContext(Dispatchers.IO) { readId3Cover(source) }
    }

    private fun readId3Cover(source: TrackSource): ByteArray? {
        source.openStream().use {
            val header = readFully(it, ID3_HEADER_SIZE)
            val tagLength = id3TagLength(header)
            if (tagLength == 0) {
                return null
            }
            return extractId3Cover(header + readFully(it, tagLength - ID3_HEADER_SIZE))
        }
    }

    /** Reads up to [count] bytes; the result is shorter only at the end of the stream. */
    private fun readFully(stream: InputStream, count: Int): ByteArray {
        val buffer = ByteArray(count)
        var filled = 0
        while (filled < count) {
            val read = stream.read(buffer, filled, count - filled)
            if (read < 0) {
                break
            }
            filled += read
        }
        return buffer.copyOf(filled)
    }

    private fun displayNameOf(uri: Uri): String {
        val cursor = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
        if (cursor == null) {
            return uri.lastPathSegment.orEmpty()
        }
        cursor.use {
            if (!it.moveToFirst()) {
                return uri.lastPathSegment.orEmpty()
            }
            return withoutExtension(it.getString(0))
        }
    }

    private fun withoutExtension(fileName: String): String {
        return fileName.substringBeforeLast('.')
    }
}
