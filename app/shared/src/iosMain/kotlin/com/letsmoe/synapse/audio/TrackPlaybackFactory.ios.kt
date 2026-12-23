package com.letsmoe.synapse.audio

import com.letsmoe.synapse.game.PlayerSettings

actual fun createTrackPlayback(track: DecodedTrack, settings: PlayerSettings): TrackPlayback {
    return AvAudioEngineTrackPlayback(track, settings)
}
