package com.letsmoe.synapse.chart.model

import kotlin.math.exp
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TokenSamplerTest {
    private fun logits(vararg tokensAndValues: Pair<Int, Float>): FloatArray {
        val values = FloatArray(VOCABULARY_SIZE) { 50f }
        for ((token, value) in tokensAndValues) {
            values[token] = value
        }
        return values
    }

    @Test
    fun aSingleAllowedTokenIsReturnedWhateverItsLogit() {
        val sampler = TokenSampler(0.8, Random(1))

        assertEquals(7, sampler.sample(logits(7 to -100f), listOf(7)))
    }

    @Test
    fun zeroTemperaturePicksTheLargestAllowedLogit() {
        val sampler = TokenSampler(0.0, Random(1))

        assertEquals(11, sampler.sample(logits(10 to 1f, 11 to 3f, 12 to 2f), listOf(10, 11, 12)))
    }

    @Test
    fun samplingOnlyReturnsAllowedTokensInProportionToTheirSoftenedProbability() {
        val temperature = 0.8
        val sampler = TokenSampler(temperature, Random(42))
        val values = logits(20 to 0f, 21 to 1f)
        val draws = 20_000
        var secondCount = 0

        repeat(draws) {
            val token = sampler.sample(values, listOf(20, 21))
            assertTrue(token == 20 || token == 21)
            if (token == 21) {
                secondCount += 1
            }
        }

        val expectedShare = 1.0 / (1.0 + exp(-1.0 / temperature))
        assertEquals(expectedShare, secondCount.toDouble() / draws, 0.015)
    }
}
