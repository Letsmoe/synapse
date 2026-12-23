package com.letsmoe.synapse.song

import com.letsmoe.synapse.PickedTrack
import com.letsmoe.synapse.audio.DecodedTrack
import com.letsmoe.synapse.audio.decodeTrack
import kotlinx.coroutines.CoroutineScope

/**
 * The latest requested track's decode, shared by charting, playback and prefetching so a song is
 * decoded once. Only one track is kept, since a decoded song can fill a large part of the heap.
 */
class TrackDecodeCache(parentScope: CoroutineScope) {
    private val cache = LatestOnlyCache<PickedTrack, DecodedTrack>(parentScope) { picked -> decodeTrack(picked.source) }

    suspend fun decoded(picked: PickedTrack): DecodedTrack {
        return cache.get(picked)
    }

    /** Starts decoding [picked] in the background unless it is already decoded or decoding. */
    fun prefetch(picked: PickedTrack) {
        cache.prefetch(picked)
    }

    fun release() {
        cache.release()
    }
}
