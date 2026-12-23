package com.letsmoe.synapse.ui.game

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import com.letsmoe.synapse.chart.NoteType
import com.letsmoe.synapse.game.RuntimeNote
import com.letsmoe.synapse.ui.design.SynapseColors

/** Radii as shares of the note's current radius. */
private const val HALO_REACH = 2.6f
private const val INNER_RING_SHARE = 0.66f
private const val CORE_SHARE = 0.34f
private const val FLICK_CORE_SHARE = 0.22f

/** A flick's arrows: two chevrons on each side pointing outward, past the frame. */
private val FLICK_ARROW_REACHES = listOf(1.55f, 1.95f)
private const val FLICK_ARROW_ARM = 0.32f
private const val FLICK_ARROW_WIDTH = 3.5f
private const val OUTER_ARROW_ALPHA = 0.55f
private val SIDE_DIRECTIONS = listOf(Offset(1f, 0f), Offset(-1f, 0f))

/** A dormant note glows at this share; it reaches full light as it arms. */
private const val DORMANT_HALO = 0.5f
private const val LENS_ALPHA = 0.9f
private const val RING_ALPHA = 0.92f
private const val INNER_RING_ALPHA = 0.75f
private const val FRAME_ALPHA = 0.9f

private const val RING_WIDTH = 2f
private const val THIN_WIDTH = 1.5f

/**
 * Draws note bodies: a halo, a dark lens ringed in white, an inner ring and a
 * glowing core in the note's hue, and the hex frame that locks onto it on the
 * beat ([HexFramePainter]).
 */
internal class NotePainter(private val palette: PlayfieldPalette) {
    private val ringStroke = Stroke(RING_WIDTH)
    private val thinStroke = Stroke(THIN_WIDTH)
    private val chevronStroke = Stroke(FLICK_ARROW_WIDTH, cap = StrokeCap.Round, join = StrokeJoin.Round)
    private val chevronPath = Path()
    private val frames = HexFramePainter()
    private val frameLook = FrameLook()

    fun drawNotes(scope: DrawScope, notes: List<RuntimeNote>, elapsedSeconds: Double, layout: PlayfieldLayout) {
        for (note in notes) {
            drawNote(scope, note, elapsedSeconds, layout)
        }
    }

    private fun drawNote(scope: DrawScope, note: RuntimeNote, elapsedSeconds: Double, layout: PlayfieldLayout) {
        if (note.missed) {
            return
        }
        if (note.type == NoteType.Chain) {
            drawChainNodes(scope, note, elapsedSeconds, layout)
            return
        }
        if (note.hit && note.type != NoteType.Hold) {
            return
        }
        val alpha = noteAlpha(note, elapsedSeconds)
        if (alpha <= 0f) {
            return
        }
        val center = Offset(layout.pixelX(note.x), layout.pixelY(note.positionY))
        val isHeld = note.type == NoteType.Hold && note.holdActive
        frameLook.holdProgress = note.holdProgress.toFloat()
        drawVisual(scope, center, layout.noteHalf, note.type.skin(), isHeld, note.timeSeconds, elapsedSeconds, alpha)
    }

    private fun drawChainNodes(scope: DrawScope, note: RuntimeNote, elapsedSeconds: Double, layout: PlayfieldLayout) {
        for (node in note.nodes) {
            val alpha = NoteApproach.alpha(node.timeSeconds, elapsedSeconds)
            if (node.judged || alpha <= 0f) {
                continue
            }
            val center = Offset(layout.pixelX(node.x), layout.pixelY(node.positionY))
            drawVisual(scope, center, layout.chainHalf, NoteSkin.Chain, false, node.timeSeconds, elapsedSeconds, alpha)
        }
    }

    private fun drawVisual(
        scope: DrawScope,
        center: Offset,
        half: Float,
        skin: NoteSkin,
        isHeld: Boolean,
        timeSeconds: Double,
        elapsedSeconds: Double,
        alpha: Float,
    ) {
        val progress = NoteApproach.progress(timeSeconds, elapsedSeconds)
        val charge = NoteApproach.charge(timeSeconds, elapsedSeconds)
        val groupAlpha = NoteApproach.groupAlpha(alpha, charge)
        val radius = half * NoteApproach.bodyScale(progress)
        val sprite = palette.noteSprite(skin)

        sprite.drawHalo(scope, center, radius * HALO_REACH, groupAlpha * (DORMANT_HALO + (1 - DORMANT_HALO) * charge))
        drawBody(scope, center, radius, sprite, groupAlpha)
        drawCenter(scope, center, radius, skin, sprite, groupAlpha)
        frameLook.center = center
        frameLook.half = radius
        frameLook.progress = progress
        frameLook.charge = charge
        frameLook.alpha = groupAlpha * FRAME_ALPHA
        frameLook.lockFlash = NoteApproach.lockFlash(timeSeconds, elapsedSeconds)
        frameLook.color = sprite.color
        drawFrame(scope, skin, isHeld)
    }

    private fun drawFrame(scope: DrawScope, skin: NoteSkin, isHeld: Boolean) {
        if (skin == NoteSkin.Chain) {
            frames.drawPip(scope, frameLook)
            return
        }
        if (isHeld) {
            frames.drawHoldProgress(scope, frameLook)
            return
        }
        frames.drawApproach(scope, frameLook, skin)
    }

    private fun drawBody(scope: DrawScope, center: Offset, radius: Float, sprite: GlowSprite, groupAlpha: Float) {
        scope.drawCircle(SynapseColors.background, radius, center, alpha = LENS_ALPHA * groupAlpha)
        scope.drawCircle(SynapseColors.textPrimary, radius, center, alpha = RING_ALPHA * groupAlpha, style = ringStroke)
        scope.drawCircle(sprite.color, radius * INNER_RING_SHARE, center, alpha = INNER_RING_ALPHA * groupAlpha, style = thinStroke)
    }

    private fun drawCenter(scope: DrawScope, center: Offset, radius: Float, skin: NoteSkin, sprite: GlowSprite, groupAlpha: Float) {
        if (skin != NoteSkin.Flick) {
            sprite.drawCore(scope, center, radius * CORE_SHARE, groupAlpha)
            return
        }
        sprite.drawCore(scope, center, radius * FLICK_CORE_SHARE, groupAlpha)
        for (direction in SIDE_DIRECTIONS) {
            drawArrow(scope, center, direction, radius, groupAlpha)
        }
    }

    private fun drawArrow(scope: DrawScope, center: Offset, direction: Offset, radius: Float, alpha: Float) {
        for ((index, reach) in FLICK_ARROW_REACHES.withIndex()) {
            drawChevron(scope, center, chevronPoints(direction, radius * reach, radius * FLICK_ARROW_ARM), alpha * arrowShare(index))
        }
    }

    /** The inner chevron is the brighter one. */
    private fun arrowShare(index: Int): Float {
        if (index == 0) {
            return 1f
        }
        return OUTER_ARROW_ALPHA
    }

    private fun drawChevron(scope: DrawScope, center: Offset, points: List<Offset>, alpha: Float) {
        chevronPath.reset()
        chevronPath.moveTo(center.x + points[0].x, center.y + points[0].y)
        chevronPath.lineTo(center.x + points[1].x, center.y + points[1].y)
        chevronPath.lineTo(center.x + points[2].x, center.y + points[2].y)
        scope.drawPath(chevronPath, SynapseColors.textPrimary, alpha = alpha, style = chevronStroke)
    }
}

/** A hold that is being held stays fully lit for its whole tail. */
internal fun noteAlpha(note: RuntimeNote, elapsedSeconds: Double): Float {
    if (note.type == NoteType.Hold && note.holdActive) {
        return 1f
    }
    return NoteApproach.alpha(note.timeSeconds, elapsedSeconds)
}
