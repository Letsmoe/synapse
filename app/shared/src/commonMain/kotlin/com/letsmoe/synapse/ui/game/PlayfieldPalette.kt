package com.letsmoe.synapse.ui.game

import androidx.compose.ui.graphics.Color
import com.letsmoe.synapse.game.JudgmentResult
import com.letsmoe.synapse.ui.design.SynapseColors

/**
 * The playfield's light. Taps and flicks burn cyan, holds red, chains violet;
 * flicks differ from taps by the arrows at their sides, not their hue. Grades step down in
 * brightness: near-white, cyan, violet, then a grey Miss that gives off no light.
 */
internal class PlayfieldPalette {
    val cyan = GlowSprite(SynapseColors.highlight)
    val violet = GlowSprite(SynapseColors.brand)
    val white = GlowSprite(SynapseColors.highlightCore)
    val grey = GlowSprite(SynapseColors.spent)
    val red = GlowSprite(SynapseColors.hold)

    fun noteSprite(skin: NoteSkin): GlowSprite {
        return when (skin) {
            NoteSkin.Chain -> violet
            NoteSkin.Hold -> red
            NoteSkin.Tap, NoteSkin.Flick -> cyan
        }
    }

    fun judgmentSprite(result: JudgmentResult): GlowSprite {
        return when (result) {
            JudgmentResult.Perfect -> white
            JudgmentResult.Good -> cyan
            JudgmentResult.Bad -> violet
            JudgmentResult.Miss -> grey
        }
    }
}

fun judgmentColor(result: JudgmentResult): Color {
    return when (result) {
        JudgmentResult.Perfect -> SynapseColors.highlightCore
        JudgmentResult.Good -> SynapseColors.highlight
        JudgmentResult.Bad -> SynapseColors.brand
        JudgmentResult.Miss -> SynapseColors.spent
    }
}

/** A miss, or a broken hold, gives off no light. */
fun isLit(result: JudgmentResult): Boolean {
    return result != JudgmentResult.Miss
}
