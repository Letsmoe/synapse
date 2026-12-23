package com.letsmoe.synapse.audio

import com.letsmoe.synapse.game.PlayerSettings

/**
 * Opens the platform's low-latency output for [track]. The initial volume and
 * the clock calibration come from [settings]; calibration is read on every
 * position query, so changes apply immediately.
 */
expect fun createTrackPlayback(track: DecodedTrack, settings: PlayerSettings): TrackPlayback
