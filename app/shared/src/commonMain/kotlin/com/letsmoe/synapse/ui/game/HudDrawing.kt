package com.letsmoe.synapse.ui.game

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import com.letsmoe.synapse.game.JudgmentResult
import com.letsmoe.synapse.ui.design.SynapseColors

/** Accuracy meter: a bar per recent judgment, tallest for a Perfect, fading with age. */
private const val METER_BAR_WIDTH_DP = 3f
private const val METER_SLIDE_MILLIS = 110f
private const val METER_OLDEST_ALPHA = 0.25f
private const val METER_AXIS_ALPHA = 0.14f

private const val PROGRESS_TRACK_DP = 1f
private const val PROGRESS_FILL_DP = 2f
private const val PROGRESS_TRAIL_DP = 90f
private const val PROGRESS_HEAD_WIDTH_DP = 4f
private const val PROGRESS_HEAD_HEIGHT_DP = 5f
private const val PROGRESS_HALO_DP = 16f
private const val PROGRESS_HALO_ALPHA = 0.9f
private const val PROGRESS_FILL_ALPHA = 0.55f

/** Height of a judgment's bar, as a share of the meter's height. */
fun meterBarShare(result: JudgmentResult): Float {
    return when (result) {
        JudgmentResult.Perfect -> 1f
        JudgmentResult.Good -> 0.62f
        JudgmentResult.Bad -> 0.36f
        JudgmentResult.Miss -> 0.14f
    }
}

/**
 * Bars stand on a shared centre axis, newest against the combo. A new one
 * grows in while the rest step outward and dim, so the meter reads as a pulse
 * running away from the count.
 */
internal fun DrawScope.drawAccuracyMeter(recent: RecentJudgments) {
    val pitch = size.width / RECENT_JUDGMENT_CAPACITY
    val barWidth = METER_BAR_WIDTH_DP * density
    val middle = size.height / 2
    val arrival = (recent.newestAgeMillis / METER_SLIDE_MILLIS).coerceIn(0f, 1f)

    drawRect(SynapseColors.textPrimary, Offset(0f, middle), Size(size.width, density), alpha = METER_AXIS_ALPHA)
    for (age in 0 until recent.count) {
        val result = recent.resultAt(age)
        if (result == null) {
            continue
        }
        val slot = barSlot(age, arrival)
        val growth = barGrowth(age, arrival)
        val barHeight = size.height * meterBarShare(result) * growth
        val alpha = 1 - (1 - METER_OLDEST_ALPHA) * age / RECENT_JUDGMENT_CAPACITY
        drawRect(judgmentColor(result), Offset(slot * pitch, middle - barHeight / 2), Size(barWidth, barHeight), alpha = alpha)
    }
}

/** The newest bar stays in the first slot; older ones slide one slot outward as it arrives. */
private fun barSlot(age: Int, arrival: Float): Float {
    if (age == 0) {
        return 0f
    }
    return age - 1 + arrival
}

private fun barGrowth(age: Int, arrival: Float): Float {
    if (age == 0) {
        return arrival
    }
    return 1f
}

/** The ten figures measured once, drawn by the odometer at a fixed advance. */
internal class DigitGlyphs(private val figures: List<TextLayoutResult>) {
    val advance = figures.maxOf { figure -> figure.size.width }.toFloat()
    val height = figures.maxOf { figure -> figure.size.height }.toFloat()

    fun figure(digit: Int): TextLayoutResult {
        return figures[digit]
    }

    companion object {
        fun measure(textMeasurer: TextMeasurer, style: TextStyle): DigitGlyphs {
            return DigitGlyphs((0..9).map { digit -> textMeasurer.measure(digit.toString(), style) })
        }
    }
}

/** Each place rolls its old figure up and out while the new one rises in; unused leading places stay dim. */
internal fun DrawScope.drawOdometer(roll: ScoreRoll, glyphs: DigitGlyphs) {
    for (position in 0 until SCORE_DIGITS) {
        val left = (SCORE_DIGITS - 1 - position) * glyphs.advance
        val color = odometerColor(roll.toScore, position)
        val progress = easeOutCubic(roll.rollProgress(position))
        val from = roll.fromDigit(position)
        val to = roll.toDigit(position)
        if (from == to || progress >= 1f) {
            drawText(glyphs.figure(to), color, Offset(left, 0f))
            continue
        }
        clipRect(left = left, top = 0f, right = left + glyphs.advance, bottom = glyphs.height) {
            drawText(glyphs.figure(from), color, Offset(left, -progress * glyphs.height))
            drawText(glyphs.figure(to), color, Offset(left, (1 - progress) * glyphs.height))
        }
    }
}

/** Places above the score's highest digit are padding zeros. */
private fun odometerColor(score: Int, position: Int): Color {
    if (position == 0 || score >= powerOfTen(position)) {
        return SynapseColors.textPrimary
    }
    return SynapseColors.textTertiary
}

private fun powerOfTen(exponent: Int): Int {
    var value = 1
    repeat(exponent) { value *= 10 }
    return value
}

/**
 * A hairline track along the top edge, filled cyan up to the song's progress,
 * brightening into a short trail that ends in a white-hot head with a halo.
 * The trail's gradient is built once and moved with the head.
 */
internal class ProgressLinePainter(private val pixelsPerDp: Float) {
    private val headGlow = GlowSprite(SynapseColors.highlight)
    private val trailLength = PROGRESS_TRAIL_DP * pixelsPerDp
    private val trailBrush = Brush.horizontalGradient(listOf(Color.Transparent, SynapseColors.highlightCore), startX = 0f, endX = trailLength)

    fun draw(scope: DrawScope, progress: Float) {
        val middle = scope.size.height / 2
        val headX = scope.size.width * progress
        val fill = PROGRESS_FILL_DP * pixelsPerDp

        scope.drawRect(SynapseColors.hairline, Offset(0f, middle - pixelsPerDp / 2), Size(scope.size.width, PROGRESS_TRACK_DP * pixelsPerDp))
        scope.drawRect(SynapseColors.highlight, Offset(0f, middle - fill / 2), Size(headX, fill), alpha = PROGRESS_FILL_ALPHA)
        if (headX <= 0f) {
            return
        }
        drawTrail(scope, headX, middle, fill)
        drawHead(scope, headX, middle)
    }

    private fun drawTrail(scope: DrawScope, headX: Float, middle: Float, fill: Float) {
        val visibleStart = maxOf(0f, trailLength - headX)
        scope.translate(headX - trailLength, 0f) {
            drawRect(trailBrush, Offset(visibleStart, middle - fill / 2), Size(trailLength - visibleStart, fill))
        }
    }

    private fun drawHead(scope: DrawScope, headX: Float, middle: Float) {
        headGlow.drawHalo(scope, Offset(headX, middle), PROGRESS_HALO_DP * pixelsPerDp, PROGRESS_HALO_ALPHA)
        val headWidth = PROGRESS_HEAD_WIDTH_DP * pixelsPerDp
        val headHeight = PROGRESS_HEAD_HEIGHT_DP * pixelsPerDp
        scope.drawRect(SynapseColors.highlightCore, Offset(headX - headWidth, middle - headHeight / 2), Size(headWidth, headHeight))
    }
}

private fun easeOutCubic(progress: Float): Float {
    val remaining = 1 - progress
    return 1 - remaining * remaining * remaining
}
