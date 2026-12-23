package com.letsmoe.synapse.ui.game

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import com.letsmoe.synapse.chart.Difficulty
import com.letsmoe.synapse.ui.design.SynapseColors

/** What the HUD's difficulty chip shows for the chart being played. */
class DifficultyTag(val difficulty: Difficulty, val level: Int)

private const val NORMAL_VIOLET_SHARE = 0.33f
private const val HARD_VIOLET_SHARE = 0.66f

/**
 * The kit has two hues, so difficulty walks from cyan to violet and then
 * whitens: the hardest chart burns hottest rather than turning a third colour.
 */
fun difficultyColor(difficulty: Difficulty): Color {
    return when (difficulty) {
        Difficulty.Easy -> SynapseColors.highlight
        Difficulty.Normal -> lerp(SynapseColors.highlight, SynapseColors.brand, NORMAL_VIOLET_SHARE)
        Difficulty.Hard -> lerp(SynapseColors.highlight, SynapseColors.brand, HARD_VIOLET_SHARE)
        Difficulty.Expert -> SynapseColors.brand
        Difficulty.Chaos -> SynapseColors.brandCore
    }
}
