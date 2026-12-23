package com.letsmoe.synapse.audio

/** JNI entry points implemented in cpp/audio_jni.cpp. A handle is an opaque native address. */
internal object NativeAudioBridge {
    init {
        System.loadLibrary("synapse_native")
    }

    /**
     * Copies the first [frameCount] frames and opens the output stream; throws
     * [IllegalStateException] if the device refuses it.
     */
    external fun nativeCreate(interleavedSamples: FloatArray, channelCount: Int, sampleRate: Int, frameCount: Int): Long

    external fun nativeRelease(handle: Long)

    external fun nativePlay(handle: Long)

    external fun nativePause(handle: Long)

    external fun nativeResume(handle: Long)

    external fun nativeStop(handle: Long)

    external fun nativeSetVolume(handle: Long, volume: Float)

    external fun nativeIsPlaying(handle: Long): Boolean

    /** Fills [clockValues] with the rendered position and the output latency, both in seconds. */
    external fun nativeReadClock(handle: Long, clockValues: DoubleArray)
}
