package com.letsmoe.synapse.audio

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaPlayer
import android.net.Uri
import java.io.IOException
import java.io.InputStream

private sealed interface TrackLocation {
    class Content(val uri: Uri) : TrackLocation

    /** A file inside the APK's assets. It must be stored uncompressed, as mp3 is by default, so it can be read in place. */
    class Asset(val path: String) : TrackLocation
}

actual class TrackSource private constructor(private val context: Context, private val location: TrackLocation) {
    constructor(context: Context, uri: Uri) : this(context, TrackLocation.Content(uri))

    /** Opens the encoded file from its start. The caller closes the stream. */
    fun openStream(): InputStream {
        return when (location) {
            is TrackLocation.Content -> openContentStream(location.uri)
            is TrackLocation.Asset -> context.assets.open(location.path)
        }
    }

    fun attachTo(extractor: MediaExtractor) {
        when (location) {
            is TrackLocation.Content -> extractor.setDataSource(context, location.uri, null)
            is TrackLocation.Asset -> context.assets.openFd(location.path).use { descriptor -> extractor.setDataSource(descriptor) }
        }
    }

    fun attachTo(player: MediaPlayer) {
        when (location) {
            is TrackLocation.Content -> player.setDataSource(context, location.uri)
            is TrackLocation.Asset -> context.assets.openFd(location.path).use { descriptor -> player.setDataSource(descriptor) }
        }
    }

    override fun toString(): String {
        return when (location) {
            is TrackLocation.Content -> location.uri.toString()
            is TrackLocation.Asset -> "asset ${location.path}"
        }
    }

    private fun openContentStream(uri: Uri): InputStream {
        val stream = context.contentResolver.openInputStream(uri)
        if (stream == null) {
            throw IOException("Cannot open $uri")
        }
        return stream
    }

    companion object {
        fun asset(context: Context, path: String): TrackSource {
            return TrackSource(context, TrackLocation.Asset(path))
        }
    }
}
