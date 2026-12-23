package com.letsmoe.synapse.song

import android.content.Context
import com.letsmoe.synapse.audio.TrackSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.FileNotFoundException

/** The bundled songs as APK assets, copied there by `go-task music:app`. Audio plays from the APK in place. */
class AssetBundledMusic(private val context: Context) : BundledMusic {
    override suspend fun readFile(path: String): ByteArray? {
        return withContext(Dispatchers.IO) { readAsset(path) }
    }

    override fun trackSource(path: String): TrackSource {
        return TrackSource.asset(context, path)
    }

    private fun readAsset(path: String): ByteArray? {
        try {
            return context.assets.open(path).use { stream -> stream.readBytes() }
        } catch (missing: FileNotFoundException) {
            return null
        }
    }
}
