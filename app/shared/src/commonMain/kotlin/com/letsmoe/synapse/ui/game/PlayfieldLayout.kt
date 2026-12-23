package com.letsmoe.synapse.ui.game

import com.letsmoe.synapse.game.TouchReach
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * Note half-size against each screen axis; the width bound keeps neighbours from overlapping.
 * The chart generator spaces notes for this size (NOTE_HEIGHT in generator/src/chart/layout.cpp).
 * The width share stays under the generator's NOTE_HALF_WIDTH, the spacing it keeps between neighbours.
 */
private const val NOTE_HEIGHT_SHARE = 0.086f
private const val NOTE_WIDTH_SHARE = 0.098f
private const val MIN_NOTE_HALF = 34f
private const val MAX_NOTE_HALF = 110f

/** A press counts within this many note half-sizes of the centre: the note plus finger slop. */
private const val TOUCH_REACH_HALVES = 2.4

/** Drag nodes stay smaller so a chain reads as one gesture. */
private const val CHAIN_HALF_RATIO = 0.62f

private const val RULE_SHARE = 0.11f
private const val SHADOW_SHARE = 0.16f
private const val MIN_RULE_WIDTH = 2f
private const val MIN_SHADOW_OFFSET = 3f

fun noteHalfFor(width: Float, height: Float): Float {
    val fromScreen = min(height * NOTE_HEIGHT_SHARE, width * NOTE_WIDTH_SHARE)
    return roundHalfUp(fromScreen.coerceIn(MIN_NOTE_HALF, MAX_NOTE_HALF))
}

fun chainHalfFor(noteHalf: Float): Float {
    return roundHalfUp(noteHalf * CHAIN_HALF_RATIO)
}

fun ruleWidth(half: Float): Float {
    return max(MIN_RULE_WIDTH, half * RULE_SHARE)
}

fun shadowOffset(half: Float): Float {
    return max(MIN_SHADOW_OFFSET, half * SHADOW_SHARE)
}

/**
 * How far a note reaches past its scan position. The play band is inset by
 * this so the first row of a page does not ride up over the progress bar.
 */
fun noteClearance(width: Float, height: Float): Float {
    val half = noteHalfFor(width, height)
    return half + shadowOffset(half)
}

private fun roundHalfUp(value: Float): Float {
    return floor(value + 0.5f)
}

/**
 * Maps the engine's normalised coordinates onto the screen. All lengths are
 * logical pixels (dp); [topInset] is the HUD's height and [bottomInset] the
 * margin kept free below the play band.
 */
class PlayfieldLayout(
    val width: Float,
    val height: Float,
    topInset: Float,
    bottomInset: Float,
) {
    val noteHalf = noteHalfFor(width, height)
    val chainHalf = chainHalfFor(noteHalf)

    val playTop = topInset + noteClearance(width, height)
    val playHeight = max(1f, height - playTop - bottomInset - noteClearance(width, height))

    /** A circle around each note, expressed per normalised axis. */
    val touchReach: TouchReach
        get() = TouchReach(touchReachPixels / width, touchReachPixels / playHeight)

    private val touchReachPixels: Double
        get() = noteHalf * TOUCH_REACH_HALVES

    /** Width over play height: the ratio between one normalised unit of x and of y. */
    val aspectRatio: Double
        get() = width.toDouble() / playHeight

    fun pixelX(x: Double): Float {
        return (x * width).toFloat()
    }

    fun pixelY(positionY: Double): Float {
        return playTop + (positionY * playHeight).toFloat()
    }

    fun normalizedX(pixelX: Float): Double {
        return pixelX.toDouble() / width
    }

    fun normalizedY(pixelY: Float): Double {
        return (pixelY - playTop).toDouble() / playHeight
    }

    fun halfFor(skin: NoteSkin): Float {
        if (skin == NoteSkin.Chain) {
            return chainHalf
        }
        return noteHalf
    }
}
