package com.letsmoe.synapse.chart.model

import kotlin.math.exp
import kotlin.random.Random

/** Picks the next token among the ones the grammar allows, from the decoder's logits softened by [temperature]. */
class TokenSampler(private val temperature: Double, private val random: Random) {
    fun sample(logits: FloatArray, allowedTokens: List<Int>): Int {
        if (allowedTokens.size == 1) {
            return allowedTokens[0]
        }
        if (temperature <= 0.0) {
            return allowedTokens.maxBy { token -> logits[token] }
        }
        return sampleSoftmax(logits, allowedTokens)
    }

    private fun sampleSoftmax(logits: FloatArray, allowedTokens: List<Int>): Int {
        val largestLogit = allowedTokens.maxOf { token -> logits[token] }
        val weights = DoubleArray(allowedTokens.size) { index -> exp((logits[allowedTokens[index]] - largestLogit) / temperature) }
        var remaining = random.nextDouble() * weights.sum()

        for (index in weights.indices) {
            remaining -= weights[index]
            if (remaining < 0.0) {
                return allowedTokens[index]
            }
        }
        return allowedTokens.last()
    }
}
