package com.letsmoe.synapse.ui.design

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp

private val BLOOM_SPREAD = 28.dp
private const val BLOOM_ALPHA = 0.62f
private const val LIT_FILL_ALPHA = 0.12f
private const val PRESS_LIGHT = 0.6f

/** A lit control that cannot be used keeps a trace of its light, so a held selection stays readable. */
private const val DISABLED_LIGHT = 0.3f
private const val FADE_MILLIS = 220

/**
 * A glass control. Unlit it is a dim hairline; lit, its edge brightens to the
 * core colour of [glowColor] and light blooms around it. A press lights it briefly.
 */
@Composable
fun GlowButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isLit: Boolean = false,
    isEnabled: Boolean = true,
    glowColor: Color = SynapseColors.highlight,
    contentPadding: PaddingValues = PaddingValues(horizontal = 36.dp, vertical = 14.dp),
    content: @Composable () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val light by animateFloatAsState(lightLevel(isLit, isPressed, isEnabled), tween(FADE_MILLIS))

    val edge = lerp(SynapseColors.hairline, coreColor(glowColor), light.coerceAtMost(1f))
    Box(
        modifier = modifier
            .shapedBloom(glowColor.copy(alpha = BLOOM_ALPHA * light), BLOOM_SPREAD)
            .shapeAccents(edge)
            .glassPanel(
                fill = litFill(glowColor, light),
                edge = edge,
                edgeWidth = lerp(HAIRLINE_WIDTH, LIT_STROKE_WIDTH, light.coerceAtMost(1f)),
            )
            .clickable(interactionSource = interactionSource, indication = null, enabled = isEnabled, onClick = onClick)
            .padding(contentPadding),
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}

/** A captioned [GlowButton]; [isLit] marks the action the screen expects next. */
@Composable
fun GlowButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isLit: Boolean = false,
    glowColor: Color = SynapseColors.highlight,
) {
    GlowButton(onClick = onClick, modifier = modifier, isLit = isLit, glowColor = glowColor) {
        BasicText(text = label.uppercase(), style = labelStyle(glowContentColor(isEnabled = true, isLit = isLit), 16f))
    }
}

/** Colour for text and icons on a [GlowButton]. */
fun glowContentColor(isEnabled: Boolean, isLit: Boolean): Color {
    if (!isEnabled) {
        return SynapseColors.textTertiary
    }
    if (isLit) {
        return SynapseColors.textPrimary
    }
    return SynapseColors.textSecondary
}

private fun lightLevel(isLit: Boolean, isPressed: Boolean, isEnabled: Boolean): Float {
    if (!isEnabled && isLit) {
        return DISABLED_LIGHT
    }
    if (!isEnabled) {
        return 0f
    }
    var level = 0f
    if (isLit) {
        level += 1f
    }
    if (isPressed) {
        level += PRESS_LIGHT
    }
    return level
}

private fun litFill(glowColor: Color, light: Float): Color {
    val tint = glowColor.copy(alpha = LIT_FILL_ALPHA * light.coerceAtMost(1f))
    return tint.compositeOver(SynapseColors.glassFill)
}
