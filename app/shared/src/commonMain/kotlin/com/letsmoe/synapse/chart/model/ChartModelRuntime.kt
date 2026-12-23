package com.letsmoe.synapse.chart.model

/**
 * The exported encoder and key/value-cached decoder, run by a platform inference library.
 * [encode] may run on several threads at once.
 */
interface ChartModelRuntime {
    /** [melWindow] holds encoderInputFrames x melBands log-mel values, row-major, starting marginFrames before the window. */
    fun encode(melWindow: FloatArray, starRating: Double): EncodedWindow

    /** Reads [promptTokens] against [window] and returns a cursor positioned after them. The caller closes it. */
    fun startDecoding(window: EncodedWindow, promptTokens: List<Int>): DecoderCursor
}

/**
 * The encoder's output for one window: per input frame onset probabilities, and the decoder's
 * cross-attention keys and values in whatever layout the runtime uses.
 */
class EncodedWindow(
    val onsetProbabilities: FloatArray,
    val crossKeys: FloatArray,
    val crossValues: FloatArray,
)

/** A decoder sequence in progress, holding its key/value cache. */
interface DecoderCursor : AutoCloseable {
    /** Logits over the vocabulary for the token after the ones read so far. */
    val logits: FloatArray

    fun append(token: Int)
}
