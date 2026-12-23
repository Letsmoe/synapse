package com.letsmoe.synapse.ui.game

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp

private const val CORE_WHITE_SHARE = 0.25f

/**
 * Radial light in one hue. Both gradients are built once around the origin
 * with radius 1 and placed per draw by a translate and scale, so drawing
 * light creates no shader and no layer per frame.
 */
internal class GlowSprite(val color: Color) {
    /** A soft halo, brightest at the centre. */
    private val haloBrush = Brush.radialGradient(
        0f to color,
        0.15f to color.copy(alpha = 0.62f),
        0.35f to color.copy(alpha = 0.27f),
        0.6f to color.copy(alpha = 0.08f),
        1f to color.copy(alpha = 0f),
        center = Offset.Zero,
        radius = 1f,
    )

    /** A solid glowing disc: white-hot middle running out to the hue at the rim. */
    private val coreBrush = Brush.radialGradient(
        0f to Color.White,
        0.45f to lerp(color, Color.White, CORE_WHITE_SHARE * 2),
        1f to lerp(color, Color.White, CORE_WHITE_SHARE),
        center = Offset.Zero,
        radius = 1f,
    )

    fun drawHalo(scope: DrawScope, center: Offset, radius: Float, alpha: Float) {
        drawUnitDisc(scope, center, radius, haloBrush, alpha)
    }

    fun drawCore(scope: DrawScope, center: Offset, radius: Float, alpha: Float) {
        drawUnitDisc(scope, center, radius, coreBrush, alpha)
    }

    private fun drawUnitDisc(scope: DrawScope, center: Offset, radius: Float, brush: Brush, alpha: Float) {
        if (alpha <= 0f || radius <= 0f) {
            return
        }
        scope.withTransform({
            translate(center.x, center.y)
            scale(radius, radius, Offset.Zero)
        }) {
            drawCircle(brush, radius = 1f, center = Offset.Zero, alpha = alpha.coerceAtMost(1f))
        }
    }
}
