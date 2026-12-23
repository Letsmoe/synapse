package com.letsmoe.synapse.audio

private const val PCM16_SCALE = 32768f

/** Converts signed 16-bit PCM to floats in [-1, 1). */
fun convertPcm16ToFloat(
    source: ShortArray,
    sampleCount: Int,
    destination: FloatArray,
) {
    require(sampleCount <= source.size && sampleCount <= destination.size) {
        "Sample count $sampleCount exceeds the source or destination size"
    }

    for (sampleIndex in 0 until sampleCount) {
        destination[sampleIndex] = source[sampleIndex] / PCM16_SCALE
    }
}
