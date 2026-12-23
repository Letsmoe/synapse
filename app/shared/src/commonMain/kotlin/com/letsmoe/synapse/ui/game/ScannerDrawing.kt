package com.letsmoe.synapse.ui.game

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import com.letsmoe.synapse.game.DIRECTION_TOP_TO_BOTTOM
import com.letsmoe.synapse.ui.design.SynapseColors

private const val BEAM_WIDTH = 1.5f
private const val GLOW_REACH = 22f
private const val GLOW_ALPHA = 0.32f
private const val TICK_COUNT = 28
private const val MINOR_TICK = 3f
private const val MAJOR_TICK = 7f
private const val TICK_ALPHA = 0.55f
private const val CHEVRON_INSET = 24f
private const val CHEVRON_ARM = 6f
private const val CHEVRON_LIFT = 9f

/**
 * The scan line: a thin white beam with a modest glow either side, measured
 * by tick marks, with a chevron at each end showing which way it travels.
 * The glow is built once around y = 0 and moved to the beam, so it costs no shader per frame.
 */
internal class ScannerPainter {
    private val glowAbove = glowBrush(-GLOW_REACH)
    private val glowBelow = glowBrush(GLOW_REACH)
    private val chevronStroke = Stroke(BEAM_WIDTH, cap = StrokeCap.Round, join = StrokeJoin.Round)
    private val chevronPath = Path()

    fun draw(scope: DrawScope, scanY: Float, direction: Int, layout: PlayfieldLayout) {
        scope.translate(0f, scanY) {
            drawGlow(this, layout.width)
            drawRect(SynapseColors.textPrimary, Offset(0f, -BEAM_WIDTH / 2), Size(layout.width, BEAM_WIDTH))
            drawTicks(this, layout.width)
            drawDirectionChevrons(this, direction, layout.width)
        }
    }

    private fun drawGlow(scope: DrawScope, width: Float) {
        scope.drawRect(glowAbove, Offset(0f, -GLOW_REACH), Size(width, GLOW_REACH))
        scope.drawRect(glowBelow, Offset.Zero, Size(width, GLOW_REACH))
    }

    /** Every other tick is long, so the beam reads as a ruler without crowding it. */
    private fun drawTicks(scope: DrawScope, width: Float) {
        val spacing = width / TICK_COUNT
        for (index in 1 until TICK_COUNT) {
            val reach = tickReach(index)
            val x = index * spacing
            scope.drawLine(SynapseColors.textPrimary, Offset(x, -reach), Offset(x, reach), 1f, alpha = TICK_ALPHA)
        }
    }

    private fun tickReach(index: Int): Float {
        if (index % 2 == 0) {
            return MAJOR_TICK
        }
        return MINOR_TICK
    }

    private fun drawDirectionChevrons(scope: DrawScope, direction: Int, width: Float) {
        val travel = travelSign(direction)
        for (edgeX in listOf(CHEVRON_INSET, width - CHEVRON_INSET)) {
            chevronPath.reset()
            chevronPath.moveTo(edgeX - CHEVRON_ARM, travel * (CHEVRON_LIFT - CHEVRON_ARM))
            chevronPath.lineTo(edgeX, travel * CHEVRON_LIFT)
            chevronPath.lineTo(edgeX + CHEVRON_ARM, travel * (CHEVRON_LIFT - CHEVRON_ARM))
            scope.drawPath(chevronPath, SynapseColors.textPrimary, style = chevronStroke)
        }
    }

    private fun travelSign(direction: Int): Float {
        if (direction == DIRECTION_TOP_TO_BOTTOM) {
            return 1f
        }
        return -1f
    }
}

private fun glowBrush(reach: Float): Brush {
    return Brush.verticalGradient(
        0f to SynapseColors.highlight.copy(alpha = GLOW_ALPHA),
        0.3f to SynapseColors.highlight.copy(alpha = GLOW_ALPHA * 0.35f),
        1f to SynapseColors.highlight.copy(alpha = 0f),
        startY = 0f,
        endY = reach,
    )
}
