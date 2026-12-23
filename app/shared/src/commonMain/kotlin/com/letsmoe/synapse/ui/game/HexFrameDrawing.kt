package com.letsmoe.synapse.ui.game

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import com.letsmoe.synapse.ui.design.SynapseColors

private const val FRAME_WIDTH = 2f
private const val PIP_WIDTH = 1.5f
private const val TICK_WIDTH = 2.5f

/** Tick lengths and their gap off the frame, as shares of the note's radius. */
private const val TICK_GAP_SHARE = 0.1f
private const val UNLIT_TICK_SHARE = 0.1f
private const val LIT_TICK_SHARE = 0.22f
private const val UNLIT_TICK_ALPHA = 0.35f

/** The frame whitens as the note arms. */
private const val ARMED_WHITENESS = 0.65f

/** On the beat the frame snaps outward by this share while it flares and fades. */
private const val LOCK_FLASH_GROWTH = 0.3f
private const val LOCK_FLASH_WIDTH = 4f

/** A flick's frame stays open, so its chevrons pass through the gaps. */
private const val FLICK_BRACKET_LIMIT = 0.28f

/** The edge whose tick lights first: the top one. Ticks then light clockwise. */
private const val FIRST_TICK_EDGE = 4

/** A held hold's progress ring, just outside the frame, filling clockwise from the top. */
private const val HOLD_RING_SCALE = 1.3f
private const val HOLD_RING_WIDTH = 6f
private const val HOLD_RING_TRACK_ALPHA = 0.3f
private const val RING_START_DEGREES = -90f

private const val PIP_SCALE = 1.22f
private const val PIP_DORMANT_ALPHA = 0.35f

/** Everything about one note's frame that changes from frame to frame. Reused, so drawing allocates nothing. */
internal class FrameLook {
    var center = Offset.Zero

    /** The note's radius this frame: the frame and its ticks grow with the note. */
    var half = 0f
    var progress = 0f
    var charge = 0f
    var alpha = 0f
    var lockFlash = 0f
    var color = Color.White

    /** How much of a hold has been held, 0..1. */
    var holdProgress = 0f
}

/**
 * The approach frame: a hexagon in the kit's Prism orientation that rides just
 * outside the growing note and twists into place, its corner brackets growing
 * into full edges while ticks around it light one by one; on the beat it locks
 * with a white flare that bursts outward.
 */
internal class HexFramePainter {
    private val holdRingTrack = Stroke(HOLD_RING_WIDTH)
    private val holdRingFill = Stroke(HOLD_RING_WIDTH, cap = StrokeCap.Round)
    private val holdRingCore = Stroke(HOLD_RING_WIDTH / 3, cap = StrokeCap.Round)

    fun drawApproach(scope: DrawScope, look: FrameLook, skin: NoteSkin) {
        val radius = look.half * NoteApproach.FRAME_SCALE
        val twist = NoteApproach.frameTwist(look.progress)
        val alpha = look.alpha * NoteApproach.frameAlpha(look.progress)
        val color = lerp(look.color, SynapseColors.textPrimary, look.charge * ARMED_WHITENESS)

        if (skin == NoteSkin.Flick) {
            val bracket = minOf(NoteApproach.bracketShare(look.progress), FLICK_BRACKET_LIMIT)
            drawBrackets(scope, look.center, radius, twist, bracket, color, alpha, skipsSideCorners = true)
            drawLockFlash(scope, look)
            return
        }
        drawBrackets(scope, look.center, radius, twist, NoteApproach.bracketShare(look.progress), color, alpha, skipsSideCorners = false)
        drawChargeTicks(scope, look, radius, twist, alpha)
        drawLockFlash(scope, look)
    }

    /** A hold being held trades its frame for a ring that fills as the hold goes on. */
    fun drawHoldProgress(scope: DrawScope, look: FrameLook) {
        val radius = look.half * HOLD_RING_SCALE
        val topLeft = Offset(look.center.x - radius, look.center.y - radius)
        val size = Size(radius * 2, radius * 2)
        scope.drawCircle(SynapseColors.hold, radius, look.center, alpha = look.alpha * HOLD_RING_TRACK_ALPHA, style = holdRingTrack)
        val sweep = 360f * look.holdProgress.coerceIn(0f, 1f)
        scope.drawArc(SynapseColors.hold, RING_START_DEGREES, sweep, false, topLeft, size, alpha = look.alpha, style = holdRingFill)
        scope.drawArc(SynapseColors.holdCore, RING_START_DEGREES, sweep, false, topLeft, size, alpha = look.alpha, style = holdRingCore)
    }

    /** Drag nodes are too small and too many for a closing frame: each sits in a fixed hex pip that lights as it arms. */
    fun drawPip(scope: DrawScope, look: FrameLook) {
        val radius = look.half * PIP_SCALE
        val alpha = look.alpha * (PIP_DORMANT_ALPHA + (1 - PIP_DORMANT_ALPHA) * look.charge)
        val color = lerp(look.color, SynapseColors.textPrimary, look.charge * ARMED_WHITENESS)
        drawHex(scope, look.center, radius, 0f, color, alpha, PIP_WIDTH)
        drawLockFlash(scope, look)
    }

    private fun drawBrackets(
        scope: DrawScope,
        center: Offset,
        radius: Float,
        twist: Float,
        bracket: Float,
        color: Color,
        alpha: Float,
        skipsSideCorners: Boolean,
    ) {
        for (corner in 0 until HEX_SIDES) {
            if (skipsSideCorners && isSideCorner(corner)) {
                continue
            }
            val point = center + hexCorner(corner, twist) * radius
            val next = center + hexCorner(corner + 1, twist) * radius
            val previous = center + hexCorner(corner - 1, twist) * radius
            scope.drawLine(color, point, point + (next - point) * bracket, FRAME_WIDTH, StrokeCap.Round, alpha = alpha)
            scope.drawLine(color, point, point + (previous - point) * bracket, FRAME_WIDTH, StrokeCap.Round, alpha = alpha)
        }
    }

    private fun drawChargeTicks(scope: DrawScope, look: FrameLook, radius: Float, twist: Float, alpha: Float) {
        val litCount = NoteApproach.chargedTicks(look.charge)
        for (edge in 0 until NoteApproach.TICK_COUNT) {
            drawTick(scope, look, radius, twist, edge, chargeOrder(edge) < litCount, alpha)
        }
    }

    private fun drawTick(scope: DrawScope, look: FrameLook, radius: Float, twist: Float, edge: Int, isLit: Boolean, alpha: Float) {
        val normal = hexEdgeNormal(edge, twist)
        val start = look.center + normal * (radius * INRADIUS_SHARE + look.half * TICK_GAP_SHARE)
        if (!isLit) {
            scope.drawLine(look.color, start, start + normal * (look.half * UNLIT_TICK_SHARE), TICK_WIDTH, alpha = alpha * UNLIT_TICK_ALPHA)
            return
        }
        scope.drawLine(SynapseColors.textPrimary, start, start + normal * (look.half * LIT_TICK_SHARE), TICK_WIDTH, alpha = alpha)
    }

    private fun drawLockFlash(scope: DrawScope, look: FrameLook) {
        if (look.lockFlash <= 0f) {
            return
        }
        val radius = look.half * NoteApproach.FRAME_SCALE * (1 + LOCK_FLASH_GROWTH * (1 - look.lockFlash))
        drawHex(scope, look.center, radius, 0f, SynapseColors.textPrimary, look.lockFlash * look.alpha, LOCK_FLASH_WIDTH * look.lockFlash + 1f)
    }
}

/** Distance from a regular hexagon's centre to the middle of an edge, as a share of its corner radius. */
const val INRADIUS_SHARE = 0.8660254f

/** A closed hexagon outline drawn as six lines, so it needs no path. */
internal fun drawHex(scope: DrawScope, center: Offset, radius: Float, twist: Float, color: Color, alpha: Float, width: Float) {
    if (alpha <= 0f) {
        return
    }
    for (corner in 0 until HEX_SIDES) {
        val point = center + hexCorner(corner, twist) * radius
        val next = center + hexCorner(corner + 1, twist) * radius
        scope.drawLine(color, point, next, width, StrokeCap.Round, alpha = alpha.coerceAtMost(1f))
    }
}

/** Position of [edge] in the charge sequence: the top edge first, then clockwise. */
fun chargeOrder(edge: Int): Int {
    return (edge - FIRST_TICK_EDGE).mod(NoteApproach.TICK_COUNT)
}

/** The two corners on the horizontal axis, where a flick's side chevrons point. */
private fun isSideCorner(corner: Int): Boolean {
    return corner == 0 || corner == HEX_SIDES / 2
}
