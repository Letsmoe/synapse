package com.letsmoe.synapse.ui.game

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import com.letsmoe.synapse.chart.NoteType
import com.letsmoe.synapse.game.RuntimeChainNode
import com.letsmoe.synapse.game.RuntimeNote
import com.letsmoe.synapse.ui.design.SynapseColors
import kotlin.math.abs
import kotlin.math.min

/**
 * The hold track is a red band, nearly as wide as the note, edged by rails with a column of
 * segments down its middle: lit from the head up to the hold's progress, dim beyond it.
 */
private const val SEGMENT_LENGTH = 10f
private const val SEGMENT_GAP = 6f
private const val SEGMENT_PERIOD = SEGMENT_LENGTH + SEGMENT_GAP
private const val SEGMENT_WIDTH = 4f
/** Half the track's width, as a share of the note's half size. */
private const val TRACK_HALF_SHARE = 0.75f
private const val TRACK_FILL_ALPHA = 0.16f
private const val RAIL_WIDTH = 2.5f
private const val RAIL_ALPHA = 0.7f
private const val DIM_SEGMENT_ALPHA = 0.35f
private const val LIT_FILL_ALPHA = 0.55f
private const val LIT_EDGE_ALPHA = 0.2f
private const val FRONT_MARK_WIDTH = 3f
private const val MIN_HOLD_LENGTH = 2f

private const val BREAK_ALPHA = 0.75f
private const val BREAK_DRIFT = 18f

private const val CHAIN_DOT_WIDTH = 3f
private const val CHAIN_DOT_SPACING = 11f
private const val CHAIN_TRAIL_ALPHA = 0.6f
private const val TRAIL_LOOKBACK_SECONDS = 0.1
private const val TRAIL_LOOKAHEAD_SECONDS = 0.4

/** Draws what links a note's parts together: hold trails, chain trails and broken holds. */
internal class ConnectorPainter {
    private val dotEffect = PathEffect.dashPathEffect(floatArrayOf(0.01f, CHAIN_DOT_SPACING))

    fun drawConnectors(
        scope: DrawScope,
        notes: List<RuntimeNote>,
        holdBreaks: List<HoldBreakEffect>,
        elapsedSeconds: Double,
        layout: PlayfieldLayout,
    ) {
        for (holdBreak in holdBreaks) {
            drawHoldBreak(scope, holdBreak, layout)
        }
        for (note in notes) {
            drawConnector(scope, note, elapsedSeconds, layout)
        }
    }

    private fun drawConnector(scope: DrawScope, note: RuntimeNote, elapsedSeconds: Double, layout: PlayfieldLayout) {
        if (note.missed) {
            return
        }
        if (note.type == NoteType.Hold) {
            drawHoldTrail(scope, note, elapsedSeconds, layout)
        }
        if (note.type == NoteType.Chain) {
            drawChainTrail(scope, note, elapsedSeconds, layout)
        }
    }

    private fun drawHoldTrail(scope: DrawScope, note: RuntimeNote, elapsedSeconds: Double, layout: PlayfieldLayout) {
        val alpha = noteAlpha(note, elapsedSeconds)
        val headY = layout.pixelY(note.positionY)
        val endY = layout.pixelY(note.endPositionY)
        if (alpha <= 0f || abs(endY - headY) < MIN_HOLD_LENGTH) {
            return
        }
        val x = layout.pixelX(note.x)
        val trackHalf = layout.noteHalf * TRACK_HALF_SHARE
        val frontY = headY + (endY - headY) * note.holdProgress.toFloat()
        drawTrack(scope, x, trackHalf, headY, endY, alpha)
        drawSegments(scope, x, frontY, endY, abs(frontY - headY), SynapseColors.holdCore, alpha * DIM_SEGMENT_ALPHA)
        drawLitTrail(scope, x, trackHalf, headY, frontY, alpha)
    }

    private fun drawTrack(scope: DrawScope, x: Float, trackHalf: Float, headY: Float, endY: Float, alpha: Float) {
        scope.drawRect(SynapseColors.hold, Offset(x - trackHalf, min(headY, endY)), Size(trackHalf * 2, abs(endY - headY)), alpha = alpha * TRACK_FILL_ALPHA)
        for (side in listOf(-trackHalf, trackHalf)) {
            scope.drawLine(SynapseColors.hold, Offset(x + side, headY), Offset(x + side, endY), RAIL_WIDTH, alpha = alpha * RAIL_ALPHA)
        }
    }

    /** The filled stretch: red light brightest down the middle, bright segments, and a bar across the track at the front. */
    private fun drawLitTrail(scope: DrawScope, x: Float, trackHalf: Float, headY: Float, frontY: Float, alpha: Float) {
        val length = abs(frontY - headY)
        if (length < 1f) {
            return
        }
        val glow = Brush.horizontalGradient(
            listOf(SynapseColors.hold.copy(alpha = LIT_EDGE_ALPHA * alpha), SynapseColors.hold.copy(alpha = LIT_FILL_ALPHA * alpha), SynapseColors.hold.copy(alpha = LIT_EDGE_ALPHA * alpha)),
            startX = x - trackHalf,
            endX = x + trackHalf,
        )
        scope.drawRect(glow, Offset(x - trackHalf, min(headY, frontY)), Size(trackHalf * 2, length))
        drawSegments(scope, x, headY, frontY, 0f, SynapseColors.holdCore, alpha)
        scope.drawLine(SynapseColors.holdCore, Offset(x - trackHalf, frontY), Offset(x + trackHalf, frontY), FRONT_MARK_WIDTH, alpha = alpha)
    }

    /** Dashes from [fromY] to [toY]; [phase] keeps them in step with dashes drawn from the head. */
    private fun drawSegments(scope: DrawScope, x: Float, fromY: Float, toY: Float, phase: Float, color: Color, alpha: Float) {
        if (abs(toY - fromY) < 1f) {
            return
        }
        scope.drawLine(
            color = color,
            start = Offset(x, fromY),
            end = Offset(x, toY),
            strokeWidth = SEGMENT_WIDTH,
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(SEGMENT_LENGTH, SEGMENT_GAP), phase % SEGMENT_PERIOD),
            alpha = alpha,
        )
    }

    /** The unfilled stretch of a released hold breaks into grey segments that drift apart and fade. */
    private fun drawHoldBreak(scope: DrawScope, holdBreak: HoldBreakEffect, layout: PlayfieldLayout) {
        val headY = layout.pixelY(holdBreak.headY)
        val endY = layout.pixelY(holdBreak.endY)
        val count = (abs(endY - headY) / SEGMENT_PERIOD).toInt()
        val step = SEGMENT_PERIOD * sign(endY - headY)
        val alpha = (1 - holdBreak.progress) * BREAK_ALPHA
        val x = layout.pixelX(holdBreak.x)
        for (index in 0 until count) {
            val drift = BREAK_DRIFT * holdBreak.progress * breakDirection(index)
            val top = headY + step * index
            scope.drawLine(SynapseColors.spent, Offset(x + drift, top), Offset(x + drift, top + step * SEGMENT_LENGTH / SEGMENT_PERIOD), SEGMENT_WIDTH, alpha = alpha)
        }
    }

    private fun sign(value: Float): Float {
        if (value < 0f) {
            return -1f
        }
        return 1f
    }

    private fun breakDirection(fragmentIndex: Int): Float {
        if (fragmentIndex % 2 == 0) {
            return -1f
        }
        return 1f
    }

    private fun drawChainTrail(scope: DrawScope, note: RuntimeNote, elapsedSeconds: Double, layout: PlayfieldLayout) {
        var previousNode: RuntimeChainNode? = null
        for (node in note.nodes) {
            if (!isTrailNode(node, elapsedSeconds)) {
                continue
            }
            if (previousNode != null) {
                drawDottedSegment(scope, previousNode, node, layout)
            }
            previousNode = node
        }
    }

    private fun isTrailNode(node: RuntimeChainNode, elapsedSeconds: Double): Boolean {
        if (node.judged || node.timeSeconds < elapsedSeconds - TRAIL_LOOKBACK_SECONDS) {
            return false
        }
        return node.timeSeconds < elapsedSeconds + NoteApproach.APPROACH_SECONDS + TRAIL_LOOKAHEAD_SECONDS
    }

    private fun drawDottedSegment(scope: DrawScope, from: RuntimeChainNode, to: RuntimeChainNode, layout: PlayfieldLayout) {
        scope.drawLine(
            color = SynapseColors.brandCore,
            start = Offset(layout.pixelX(from.x), layout.pixelY(from.positionY)),
            end = Offset(layout.pixelX(to.x), layout.pixelY(to.positionY)),
            strokeWidth = CHAIN_DOT_WIDTH,
            cap = StrokeCap.Round,
            pathEffect = dotEffect,
            alpha = CHAIN_TRAIL_ALPHA,
        )
    }
}
