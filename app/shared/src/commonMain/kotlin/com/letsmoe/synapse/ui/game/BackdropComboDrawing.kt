package com.letsmoe.synapse.ui.game

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.sp
import com.letsmoe.synapse.ui.design.SynapseColors
import kotlin.math.ceil

/** Digit height as a share of the screen height. */
private const val DIGIT_SIZE_SHARE = 0.5f
private const val DIGIT_TRACKING_EM = -0.02f

private const val OUTLINE_WIDTH = 1.2f
private const val OUTLINE_ALPHA = 0.2f
private const val SCANLINE_ALPHA = 0.11f

/** The fill is horizontal scan lines: a lit band then a gap, repeated down the screen. */
private const val SCANLINE_PERIOD = 6f
private const val SCANLINE_LIT_SHARE = 0.4f

private const val PULSE_GROWTH = 0.045f
private const val PULSE_ALPHA_BOOST = 0.5f

/** A broken count tears into this many bands that slide apart, drop out and fade to grey. */
private const val BREAK_SLICES = 9
private const val BREAK_SHIFT_SHARE = 0.18f
private const val BREAK_FADE_STEPS = 4
private const val BREAK_ALPHA = 0.32f

/**
 * The combo count drawn huge behind the playfield in hairline-outlined digits
 * filled with scan lines, faint brand violet. It pulses on each hit and tears
 * apart in grey on a miss. Layouts are measured only when the count changes.
 */
internal class BackdropComboPainter(private val textMeasurer: TextMeasurer) {
    private val scanlineBrush = Brush.verticalGradient(
        0f to SynapseColors.brand,
        SCANLINE_LIT_SHARE to SynapseColors.brand,
        SCANLINE_LIT_SHARE to Color.Transparent,
        1f to Color.Transparent,
        startY = 0f,
        endY = SCANLINE_PERIOD,
        tileMode = TileMode.Repeated,
    )
    private val outlineStroke = Stroke(OUTLINE_WIDTH)
    private val shown = CachedNumber()
    private val broken = CachedNumber()

    fun draw(scope: DrawScope, backdrop: ComboBackdrop, layout: PlayfieldLayout) {
        val center = Offset(layout.width / 2, layout.playTop + layout.playHeight / 2)
        val digitSize = layout.height * DIGIT_SIZE_SHARE
        drawBroken(scope, backdrop, center, digitSize)
        drawShown(scope, backdrop, center, digitSize)
    }

    private fun drawShown(scope: DrawScope, backdrop: ComboBackdrop, center: Offset, digitSize: Float) {
        if (backdrop.shownCombo <= 0) {
            return
        }
        val text = shown.layoutFor(backdrop.shownCombo, digitSize, textMeasurer)
        val topLeft = centered(text, center)
        val pulse = backdrop.pulse * backdrop.pulse
        val scale = 1 + PULSE_GROWTH * pulse
        val light = backdrop.appearance * (1 + PULSE_ALPHA_BOOST * pulse)

        scope.withTransform({ scale(scale, scale, center) }) {
            drawText(text, scanlineBrush, topLeft, alpha = (SCANLINE_ALPHA * light).coerceAtMost(1f))
            drawText(text, SynapseColors.brand, topLeft, alpha = (OUTLINE_ALPHA * light).coerceAtMost(1f), drawStyle = outlineStroke)
        }
    }

    /** Bands slide apart on their own seeded headings and drop out one by one, in stepped, unlit grey. */
    private fun drawBroken(scope: DrawScope, backdrop: ComboBackdrop, center: Offset, digitSize: Float) {
        if (backdrop.brokenCombo <= 0) {
            return
        }
        val text = broken.layoutFor(backdrop.brokenCombo, digitSize, textMeasurer)
        val topLeft = centered(text, center)
        val progress = backdrop.breakProgress
        val alpha = BREAK_ALPHA * ceil((1 - progress) * BREAK_FADE_STEPS) / BREAK_FADE_STEPS
        val bandHeight = text.size.height.toFloat() / BREAK_SLICES

        for (slice in 0 until BREAK_SLICES) {
            if (breakJitter(backdrop.brokenCombo, slice) < progress) {
                continue
            }
            val shift = (breakJitter(backdrop.brokenCombo, slice + BREAK_SLICES) * 2 - 1) * text.size.width * BREAK_SHIFT_SHARE * progress
            val bandTop = topLeft.y + slice * bandHeight
            scope.clipRect(left = 0f, top = bandTop, right = scope.size.width, bottom = bandTop + bandHeight) {
                drawText(text, SynapseColors.spent, Offset(topLeft.x + shift, topLeft.y), alpha = alpha, drawStyle = outlineStroke)
            }
        }
    }
}

/** One measured count, kept until the count or its size changes. */
private class CachedNumber {
    private var value = -1
    private var size = -1f
    private var layout: TextLayoutResult? = null

    fun layoutFor(newValue: Int, newSize: Float, textMeasurer: TextMeasurer): TextLayoutResult {
        val cached = layout
        if (cached != null && newValue == value && newSize == size) {
            return cached
        }
        val measured = textMeasurer.measure(newValue.toString(), digitStyle(newSize), density = Density(1f))
        value = newValue
        size = newSize
        layout = measured
        return measured
    }
}

private fun digitStyle(size: Float): TextStyle {
    return TextStyle(
        fontSize = size.sp,
        fontWeight = FontWeight.Bold,
        fontFeatureSettings = "tnum",
        letterSpacing = (size * DIGIT_TRACKING_EM).sp,
    )
}

private fun centered(text: TextLayoutResult, center: Offset): Offset {
    return Offset(center.x - text.size.width / 2f, center.y - text.size.height / 2f)
}

private fun breakJitter(seed: Int, slot: Int): Float {
    val mixed = (seed * 40503) xor (slot * 2246822519.toInt())
    return ((mixed ushr 8) and 0xFFFF) / 65536f
}
