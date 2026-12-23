package com.letsmoe.synapse.chart.model

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.nio.FloatBuffer
import java.nio.LongBuffer

/** The three exported graphs. Inputs and outputs are named as in training/src/synapse_model/export.py. */
internal class ModelSessions(
    val encoder: OrtSession,
    val decoderPrefill: OrtSession,
    val decoderStep: OrtSession,
)

/** [ChartModelRuntime] on ONNX Runtime. Sessions are thread safe, so windows may be encoded concurrently. */
internal class OnnxChartModelRuntime(
    private val environment: OrtEnvironment,
    private val sessions: ModelSessions,
    private val spec: ModelSpec,
    private val crossAttentionShape: CrossAttentionShape,
) : ChartModelRuntime {
    override fun encode(melWindow: FloatArray, starRating: Double): EncodedWindow {
        val melShape = longArrayOf(1, spec.windows.encoderInputFrames.toLong(), spec.audio.melBands.toLong())
        val mel = OnnxTensor.createTensor(environment, FloatBuffer.wrap(melWindow), melShape)
        val star = OnnxTensor.createTensor(environment, FloatBuffer.wrap(floatArrayOf(starRating.toFloat())), longArrayOf(1))
        val result = runClosing(sessions.encoder, mapOf("mel" to mel, "star_rating" to star), listOf(mel, star))
        result.use {
            return EncodedWindow(
                onsetProbabilities = floatsOf(it, 0),
                crossKeys = floatsOf(it, 1),
                crossValues = floatsOf(it, 2),
            )
        }
    }

    override fun startDecoding(window: EncodedWindow, promptTokens: List<Int>): DecoderCursor {
        val crossKeys = crossAttentionTensor(window.crossKeys)
        val crossValues = crossAttentionTensor(window.crossValues)
        val tokenIds = longTensor(LongArray(promptTokens.size) { index -> promptTokens[index].toLong() }, longArrayOf(1, promptTokens.size.toLong()))
        val prefillInputs = mapOf("token_ids" to tokenIds, "cross_keys" to crossKeys, "cross_values" to crossValues)
        try {
            val prefill = runClosing(sessions.decoderPrefill, prefillInputs, listOf(tokenIds))
            return OnnxDecoderCursor(crossKeys, crossValues, prefill, promptTokens.size)
        } catch (failure: Exception) {
            crossKeys.close()
            crossValues.close()
            throw failure
        }
    }

    private fun crossAttentionTensor(values: FloatArray): OnnxTensor {
        return OnnxTensor.createTensor(environment, FloatBuffer.wrap(values), crossAttentionShape.dimensions)
    }

    private fun longTensor(values: LongArray, shape: LongArray): OnnxTensor {
        return OnnxTensor.createTensor(environment, LongBuffer.wrap(values), shape)
    }

    /** Runs [session] and closes [ownedInputs] afterwards; the other inputs outlive the call. */
    private fun runClosing(session: OrtSession, inputs: Map<String, OnnxTensor>, ownedInputs: List<OnnxTensor>): OrtSession.Result {
        try {
            return session.run(inputs)
        } finally {
            ownedInputs.forEach(OnnxTensor::close)
        }
    }

    /**
     * The decoder's key/value cache stays in ONNX Runtime tensors: each step feeds the previous
     * result's keys and values back in, then closes that result.
     */
    private inner class OnnxDecoderCursor(
        private val crossKeys: OnnxTensor,
        private val crossValues: OnnxTensor,
        private var latest: OrtSession.Result,
        private var length: Int,
    ) : DecoderCursor {
        override var logits: FloatArray = floatsOf(latest, 0)
            private set

        override fun append(token: Int) {
            val tokenId = longTensor(longArrayOf(token.toLong()), longArrayOf(1, 1))
            val position = longTensor(longArrayOf(length.toLong()), longArrayOf(1))
            val inputs = mapOf(
                "token_id" to tokenId,
                "position" to position,
                "past_keys" to latest.get(1) as OnnxTensor,
                "past_values" to latest.get(2) as OnnxTensor,
                "cross_keys" to crossKeys,
                "cross_values" to crossValues,
            )
            val next = runClosing(sessions.decoderStep, inputs, listOf(tokenId, position))
            latest.close()
            latest = next
            length += 1
            logits = floatsOf(next, 0)
        }

        override fun close() {
            latest.close()
            crossKeys.close()
            crossValues.close()
        }
    }
}

private fun floatsOf(result: OrtSession.Result, outputIndex: Int): FloatArray {
    val buffer = (result.get(outputIndex) as OnnxTensor).floatBuffer
    val values = FloatArray(buffer.remaining())
    buffer.get(values)
    return values
}
