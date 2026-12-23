package com.letsmoe.synapse.audio

/**
 * Platform reference to an encoded audio file: a content Uri with its Context
 * on Android, a file URL on iOS.
 */
expect class TrackSource

/**
 * Decodes the whole track to float PCM off the calling thread. Cancelling the
 * calling coroutine aborts the decode.
 */
expect suspend fun decodeTrack(source: TrackSource): DecodedTrack
