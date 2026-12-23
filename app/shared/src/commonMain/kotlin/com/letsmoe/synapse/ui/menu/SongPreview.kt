package com.letsmoe.synapse.ui.menu

import com.letsmoe.synapse.audio.PreviewAudio
import com.letsmoe.synapse.audio.TrackSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.min

/** Where in the song the excerpt starts, as a share of its length: past most intros. */
private const val PREVIEW_START_SHARE = 0.35
private const val PREVIEW_LENGTH_MILLIS = 20_000L
private const val FADE_IN_MILLIS = 800L
private const val FADE_OUT_MILLIS = 1_500L
private const val SWITCH_FADE_MILLIS = 250L

/** How long the selection must rest on a song before its preview loads, so scrolling past songs stays quiet. */
private const val SETTLE_MILLIS = 350L
private const val TICK_MILLIS = 30L

/** The looped excerpt of a song, in milliseconds from its start. */
class PreviewWindow(val startMillis: Long, val endMillis: Long)

/** [PREVIEW_LENGTH_MILLIS] from [PREVIEW_START_SHARE] into the song, moved earlier to fit; the whole song when it is shorter. */
fun previewWindow(durationMillis: Long): PreviewWindow {
    if (durationMillis <= PREVIEW_LENGTH_MILLIS) {
        return PreviewWindow(0, durationMillis)
    }
    val preferredStart = (durationMillis * PREVIEW_START_SHARE).toLong()
    val start = min(preferredStart, durationMillis - PREVIEW_LENGTH_MILLIS)
    return PreviewWindow(start, start + PREVIEW_LENGTH_MILLIS)
}

/** Fades in after the window starts and out before it ends; silent outside it. */
fun previewGain(positionMillis: Long, window: PreviewWindow): Float {
    if (positionMillis < window.startMillis || positionMillis >= window.endMillis) {
        return 0f
    }
    val fadeIn = (positionMillis - window.startMillis).toFloat() / FADE_IN_MILLIS
    val fadeOut = (window.endMillis - positionMillis).toFloat() / FADE_OUT_MILLIS
    return minOf(1f, fadeIn, fadeOut)
}

/**
 * Plays the selected song's excerpt in the menu, looping it. [show] replaces the preview: the
 * current one fades out first, and the new one starts once the selection has settled.
 */
class SongPreview(
    private val scope: CoroutineScope,
    private val openAudio: suspend (TrackSource) -> PreviewAudio?,
    private val masterVolume: () -> Double,
) {
    private var job: Job? = null

    /** Previews [source], or stops previewing when it is null. */
    fun show(source: TrackSource?) {
        val previous = job
        job = scope.launch {
            previous?.cancel()
            previous?.join()
            if (source == null) {
                return@launch
            }
            delay(SETTLE_MILLIS)
            val audio = openOrNull(source)
            if (audio != null) {
                playUntilCancelled(audio)
            }
        }
    }

    private suspend fun openOrNull(source: TrackSource): PreviewAudio? {
        try {
            return openAudio(source)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (failure: Exception) {
            return null
        }
    }

    private suspend fun playUntilCancelled(audio: PreviewAudio) {
        val window = previewWindow(audio.durationMillis)
        var gain = 0f
        try {
            audio.setGain(0f)
            audio.seekTo(window.startMillis)
            audio.start()
            while (true) {
                gain = loopTick(audio, window)
                delay(TICK_MILLIS)
            }
        } finally {
            withContext(NonCancellable) { fadeOutAndRelease(audio, gain) }
        }
    }

    /** Sets the gain for the current position, jumping back to the start at the window's end; returns the gain set. */
    private fun loopTick(audio: PreviewAudio, window: PreviewWindow): Float {
        if (audio.positionMillis >= window.endMillis) {
            audio.setGain(0f)
            audio.seekTo(window.startMillis)
            return 0f
        }
        val gain = previewGain(audio.positionMillis, window) * masterVolume().toFloat()
        audio.setGain(gain)
        return gain
    }

    private suspend fun fadeOutAndRelease(audio: PreviewAudio, fromGain: Float) {
        val steps = (SWITCH_FADE_MILLIS / TICK_MILLIS).toInt()
        for (step in steps - 1 downTo 0) {
            audio.setGain(fromGain * step / steps)
            delay(TICK_MILLIS)
        }
        audio.release()
    }
}
