package com.letsmoe.synapse.audio

import android.media.AudioAttributes
import android.media.MediaPlayer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Streams [source] with the platform's MediaPlayer; prepares off the main thread. */
suspend fun openMediaPlayerPreview(source: TrackSource): PreviewAudio {
    val player = MediaPlayer()
    try {
        withContext(Dispatchers.IO) { prepare(player, source) }
    } catch (failure: Throwable) {
        player.release()
        throw failure
    }
    return MediaPlayerPreviewAudio(player)
}

private fun prepare(player: MediaPlayer, source: TrackSource) {
    val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_GAME)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
        .build()
    player.setAudioAttributes(attributes)
    source.attachTo(player)
    player.prepare()
}

private class MediaPlayerPreviewAudio(private val player: MediaPlayer) : PreviewAudio {
    override val durationMillis: Long = player.duration.toLong()

    override val positionMillis: Long
        get() = player.currentPosition.toLong()

    override fun seekTo(millis: Long) {
        player.seekTo(millis.toInt())
    }

    override fun start() {
        player.start()
    }

    override fun setGain(gain: Float) {
        player.setVolume(gain, gain)
    }

    override fun release() {
        player.release()
    }
}
