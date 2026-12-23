package com.letsmoe.synapse.ui.game

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.sp
import com.letsmoe.synapse.game.JudgmentResult
import com.letsmoe.synapse.ui.design.SynapseColors
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.round
import kotlin.math.sin

/** Reach of the effects, as shares of the note's radius. */
private const val FLASH_REACH = 2.2f
private const val FLASH_GROWTH = 0.8f
private const val CORE_FLASH_GROWTH = 0.5f
private const val CORE_FLASH_SHARE = 0.18f
private const val SNAP_GROWTH = 0.7f
private const val ECHO_GROWTH = 0.7f
private const val ECHO_DELAY = 0.12f
private const val ECHO_ALPHA = 0.7f
private const val MISS_SHRINK = 0.4f
private const val MISS_ALPHA = 0.7f

private const val SNAP_WIDTH = 5f
private const val ECHO_WIDTH = 2f
private const val MISS_WIDTH = 1.5f

/** The note breaks into a square grid of shards; a chain node into a coarser one. */
private const val NOTE_SHATTER_GRID = 9
private const val CHAIN_SHATTER_GRID = 6

/** Radii a shard travels; the random spread adds up to that share again. */
private const val SHATTER_TRAVEL = 2.0f
private const val SHATTER_SPREAD = 0.5f

/** Share of each grid cell kept between neighbouring shards. */
private const val SHARD_GAP = 0.15f

/** Share of shards that are larger, so the burst has some chunks among the grit. */
private const val CHUNK_SHARE = 0.1f
private const val CHUNK_SCALE = 1.6f

/** Shards move, shrink and fade in coarse steps so the burst reads as pixels, not smoke. */
private const val SHARD_POSITION_STEP_CELLS = 0.5f
private const val FADE_STEPS = 5
private const val SHRINK_STEPS = 4

/** Upper bound on shards drawn in one frame, newest bursts first, so a dense stream cannot stall drawing. */
private const val MAX_SHARDS_PER_FRAME = 600

private const val GOOD_SHARD_SHARE = 0.7f
private const val BAD_SHARD_SHARE = 0.4f

private const val POPUP_TRACKING_SHARE = 0.28f
private const val POPUP_HALO_SHARE = 1.4f
private const val POPUP_HALO_ALPHA = 0.3f
private const val GHOST_ALPHA = 0.55f

/** One frame of a shattering note, shared by all of its shards. */
private class ShatterFrame(
    val effect: HitEffect,
    val center: Offset,
    val radius: Float,
    val grid: Int,
) {
    val cell = radius * 2 / grid
    val travel = easeOut(effect.progress)
    val alpha = steppedDown(effect.progress, FADE_STEPS)
    val shardSize = cell * (1 - SHARD_GAP) * steppedDown(effect.progress * effect.progress, SHRINK_STEPS)
    val mix = ShardMix.forResult(effect.result)
}

/** Shares of white and cyan shards for a grade; the rest are violet. */
private class ShardMix(val whiteShare: Float, val cyanShare: Float) {
    companion object {
        private val perfect = ShardMix(0.34f, 0.38f)
        private val good = ShardMix(0.14f, 0.66f)
        private val bad = ShardMix(0.12f, 0.12f)

        fun forResult(result: JudgmentResult): ShardMix {
            if (result == JudgmentResult.Good) {
                return good
            }
            if (result == JudgmentResult.Bad) {
                return bad
            }
            return perfect
        }
    }
}

/**
 * Hit effects: a white-hot flash, the hex frame snapping outward with an echo,
 * and the note shattering into cyan, violet and white pixel shards. Grade words
 * slice in with a scanline glitch. A miss gives off no light.
 */
internal class EffectPainter(
    private val palette: PlayfieldPalette,
    private val textMeasurer: TextMeasurer,
) {
    private var shardsLeft = 0
    private val labels = arrayOfNulls<TextLayoutResult>(JudgmentResult.entries.size)
    private var labelNoteHalf = -1f

    fun drawHitEffects(scope: DrawScope, effects: List<HitEffect>, layout: PlayfieldLayout) {
        shardsLeft = MAX_SHARDS_PER_FRAME
        for (index in effects.indices.reversed()) {
            drawHitEffect(scope, effects[index], layout)
        }
    }

    fun drawPopups(scope: DrawScope, popups: List<JudgmentPopup>, layout: PlayfieldLayout) {
        for (popup in popups) {
            drawPopup(scope, popup, layout)
        }
    }

    private fun drawHitEffect(scope: DrawScope, effect: HitEffect, layout: PlayfieldLayout) {
        val radius = effectRadius(effect, layout)
        val center = Offset(layout.pixelX(effect.x), layout.pixelY(effect.y))
        if (!isLit(effect.result)) {
            drawMiss(scope, center, radius, effect.progress)
            return
        }
        val progress = effect.progress
        val fade = 1 - progress
        val spread = easeOut(progress)
        val sprite = palette.judgmentSprite(effect.result)
        val frameRadius = radius * NoteApproach.FRAME_SCALE

        sprite.drawHalo(scope, center, radius * (FLASH_REACH + FLASH_GROWTH * spread), fade * fade * fade)
        drawCoreFlash(scope, center, radius, progress)
        drawHex(scope, center, frameRadius * (1 + SNAP_GROWTH * spread), 0f, SynapseColors.textPrimary, fade * fade * fade, SNAP_WIDTH * fade + 0.5f)
        drawEcho(scope, center, frameRadius, progress, sprite)
        drawShatter(scope, ShatterFrame(effect, center, radius, shatterGrid(effect)))
    }

    /** A solid white disc that swells and is gone within the first fifth of the effect. */
    private fun drawCoreFlash(scope: DrawScope, center: Offset, radius: Float, progress: Float) {
        val flash = (1 - progress / CORE_FLASH_SHARE).coerceIn(0f, 1f)
        if (flash <= 0f) {
            return
        }
        scope.drawCircle(SynapseColors.textPrimary, radius * (1 + CORE_FLASH_GROWTH * (1 - flash)), center, alpha = flash)
    }

    /** A second hex in the grade's hue, a beat behind the first and turned half a corner, so the two read as a burst. */
    private fun drawEcho(scope: DrawScope, center: Offset, frameRadius: Float, progress: Float, sprite: GlowSprite) {
        val echo = ((progress - ECHO_DELAY) / (1 - ECHO_DELAY)).coerceIn(0f, 1f)
        if (echo <= 0f) {
            return
        }
        drawHex(scope, center, frameRadius * (1 + ECHO_GROWTH * easeOut(echo)), HALF_CORNER_TWIST, sprite.color, (1 - echo) * (1 - echo) * ECHO_ALPHA, ECHO_WIDTH)
    }

    /** Each grid cell inside the note's disc becomes a shard flying straight out from the centre. */
    private fun drawShatter(scope: DrawScope, frame: ShatterFrame) {
        if (frame.alpha <= 0f) {
            return
        }
        for (index in 0 until frame.grid * frame.grid) {
            if (shardsLeft <= 0) {
                return
            }
            drawShard(scope, frame, index)
        }
    }

    /** Shards are seeded by note and cell, so every burst differs but none flickers between frames. */
    private fun drawShard(scope: DrawScope, frame: ShatterFrame, index: Int) {
        val home = shardHome(frame, index)
        if (home.getDistance() > frame.radius || jitter(frame.effect.noteId, index) > shardShare(frame.effect.result)) {
            return
        }
        shardsLeft -= 1
        val reach = frame.radius * SHATTER_TRAVEL * (1 + SHATTER_SPREAD * jitter(frame.effect.noteId, index + SPREAD_SLOT))
        val flown = home + outwardDirection(home, frame.effect.noteId, index) * reach * frame.travel
        val position = frame.center + snapped(flown, frame.cell * SHARD_POSITION_STEP_CELLS)
        val size = frame.shardSize * shardScale(frame.effect.noteId, index)
        val half = size / 2
        scope.drawRect(shardColor(frame, index), Offset(position.x - half, position.y - half), Size(size, size), alpha = frame.alpha)
    }

    /** The centre of grid cell [index], relative to the note's centre. */
    private fun shardHome(frame: ShatterFrame, index: Int): Offset {
        val column = index % frame.grid
        val row = index / frame.grid
        return Offset((column + 0.5f) * frame.cell - frame.radius, (row + 0.5f) * frame.cell - frame.radius)
    }

    private fun shardColor(frame: ShatterFrame, index: Int): Color {
        val pick = jitter(frame.effect.noteId, index + COLOR_SLOT)
        if (pick < frame.mix.whiteShare) {
            return SynapseColors.textPrimary
        }
        if (pick < frame.mix.whiteShare + frame.mix.cyanShare) {
            return SynapseColors.highlight
        }
        return SynapseColors.brand
    }

    private fun shatterGrid(effect: HitEffect): Int {
        if (effect.isChain) {
            return CHAIN_SHATTER_GRID
        }
        return NOTE_SHATTER_GRID
    }

    /** A miss gives off no light: a grey hex sinks inward and fades. */
    private fun drawMiss(scope: DrawScope, center: Offset, radius: Float, progress: Float) {
        val frameRadius = radius * NoteApproach.FRAME_SCALE * (1 - MISS_SHRINK * progress)
        drawHex(scope, center, frameRadius, 0f, SynapseColors.spent, (1 - progress) * MISS_ALPHA, MISS_WIDTH)
    }

    private fun shardShare(result: JudgmentResult): Float {
        if (result == JudgmentResult.Good) {
            return GOOD_SHARD_SHARE
        }
        if (result == JudgmentResult.Bad) {
            return BAD_SHARD_SHARE
        }
        return 1f
    }

    private fun effectRadius(effect: HitEffect, layout: PlayfieldLayout): Float {
        if (effect.isChain) {
            return layout.chainHalf
        }
        return layout.noteHalf
    }

    /** A judgment word in widely spaced caps over a faint halo of its grade's light; lit grades slice in. */
    private fun drawPopup(scope: DrawScope, popup: JudgmentPopup, layout: PlayfieldLayout) {
        val label = label(popup.result, layout.noteHalf)
        val centerX = layout.pixelX(popup.x)
        val centerY = layout.pixelY(popup.y) - popupLift(layout.noteHalf) - popup.rise
        val topLeft = Offset(centerX - label.size.width / 2f, centerY - label.size.height / 2f)

        if (!isLit(popup.result)) {
            scope.drawText(label, judgmentColor(popup.result), topLeft, popup.alpha)
            return
        }
        val haloSize = popupTextSize(popup.result, layout.noteHalf) * POPUP_HALO_SHARE
        palette.judgmentSprite(popup.result).drawHalo(scope, Offset(centerX, centerY), haloSize, popup.alpha * POPUP_HALO_ALPHA)
        if (!GlitchReveal.isRevealing(popup.ageMillis)) {
            scope.drawText(label, judgmentColor(popup.result), topLeft, popup.alpha)
            return
        }
        for (slice in 0 until GlitchReveal.SLICE_COUNT) {
            drawGlitchSlice(scope, popup, label, topLeft, slice)
        }
    }

    /** One band of the word, knocked sideways, with a ghost in the other hue knocked the opposite way. */
    private fun drawGlitchSlice(scope: DrawScope, popup: JudgmentPopup, label: TextLayoutResult, topLeft: Offset, slice: Int) {
        if (!GlitchReveal.isSliceVisible(slice, popup.noteId, popup.ageMillis)) {
            return
        }
        val height = label.size.height.toFloat()
        val bandHeight = height / GlitchReveal.SLICE_COUNT
        val bandTop = topLeft.y + slice * bandHeight
        val shift = GlitchReveal.sliceShift(slice, popup.noteId, popup.ageMillis, height)
        scope.clipRect(left = 0f, top = bandTop, right = scope.size.width, bottom = bandTop + bandHeight) {
            drawText(label, ghostColor(popup.result), Offset(topLeft.x - shift, topLeft.y), popup.alpha * GHOST_ALPHA)
            drawText(label, judgmentColor(popup.result), Offset(topLeft.x + shift, topLeft.y), popup.alpha)
        }
    }

    /** Measured once per grade and note size, at density 1 so the text sizes in the canvas's logical pixels. */
    private fun label(result: JudgmentResult, noteHalf: Float): TextLayoutResult {
        if (noteHalf != labelNoteHalf) {
            labels.fill(null)
            labelNoteHalf = noteHalf
        }
        val cached = labels[result.ordinal]
        if (cached != null) {
            return cached
        }
        val measured = measureLabel(result, popupTextSize(result, noteHalf))
        labels[result.ordinal] = measured
        return measured
    }

    private fun measureLabel(result: JudgmentResult, size: Float): TextLayoutResult {
        val style = TextStyle(
            fontSize = size.sp,
            fontWeight = FontWeight.Medium,
            letterSpacing = (size * POPUP_TRACKING_SHARE).sp,
        )
        return textMeasurer.measure(judgmentLabel(result), style, density = Density(1f))
    }
}

/** The glitch ghost is the hue the grade is not. */
private fun ghostColor(result: JudgmentResult): Color {
    if (result == JudgmentResult.Bad) {
        return SynapseColors.highlight
    }
    return SynapseColors.brand
}

private const val HALF_CORNER_TWIST = (PI / 6).toFloat()

/** Offsets that give each shard independent random draws from [jitter]. */
private const val SPREAD_SLOT = 1000
private const val COLOR_SLOT = 2000
private const val ANGLE_SLOT = 3000
private const val SIZE_SLOT = 4000

private fun shardScale(noteId: Int, index: Int): Float {
    if (jitter(noteId, index + SIZE_SLOT) < CHUNK_SHARE) {
        return CHUNK_SCALE
    }
    return 1f
}

/** Away from the centre; the centre cell itself flies off at a random angle. */
private fun outwardDirection(home: Offset, noteId: Int, index: Int): Offset {
    val distance = home.getDistance()
    if (distance > 0.001f) {
        return home / distance
    }
    val angle = jitter(noteId, index + ANGLE_SLOT) * 2 * PI.toFloat()
    return Offset(cos(angle), sin(angle))
}

private fun snapped(offset: Offset, step: Float): Offset {
    return Offset(round(offset.x / step) * step, round(offset.y / step) * step)
}

/** 1 at the start, falling to 0 in [steps] equal drops. */
private fun steppedDown(progress: Float, steps: Int): Float {
    return ceil((1 - progress.coerceIn(0f, 1f)) * steps) / steps
}

/** A stable pseudo-random share in [0, 1) for a note and a slot. */
private fun jitter(noteId: Int, slot: Int): Float {
    val mixed = (noteId * 73856093) xor (slot * 19349663)
    return ((mixed ushr 8) and 0xFFFF) / 65536f
}

private fun easeOut(progress: Float): Float {
    val remaining = 1 - progress.coerceIn(0f, 1f)
    return 1 - remaining * remaining * remaining
}
