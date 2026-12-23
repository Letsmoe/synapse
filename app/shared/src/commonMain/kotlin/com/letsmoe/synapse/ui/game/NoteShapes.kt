package com.letsmoe.synapse.ui.game

import androidx.compose.ui.geometry.Offset
import com.letsmoe.synapse.chart.NoteType
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** How a note type is drawn: every note is a disc, told apart by hue, trail and ornament. */
enum class NoteSkin { Tap, Hold, Flick, Chain }

fun NoteType.skin(): NoteSkin {
    return when (this) {
        NoteType.Tap -> NoteSkin.Tap
        NoteType.Hold -> NoteSkin.Hold
        NoteType.Flick -> NoteSkin.Flick
        NoteType.Chain -> NoteSkin.Chain
    }
}

private const val HALF_SQRT_TWO = 0.70710677f

/** The four diagonals, as unit vectors. */
val DIAGONAL_DIRECTIONS = listOf(
    Offset(HALF_SQRT_TWO, HALF_SQRT_TWO),
    Offset(-HALF_SQRT_TWO, HALF_SQRT_TWO),
    Offset(-HALF_SQRT_TWO, -HALF_SQRT_TWO),
    Offset(HALF_SQRT_TWO, -HALF_SQRT_TWO),
)

/** Corners, and edges, of the hex motif. */
const val HEX_SIDES = 6
private const val HEX_STEP_RADIANS = (PI / 3).toFloat()

/**
 * Corner [index] of a unit hexagon with points to the left and right, like the
 * kit's Prism controls, turned clockwise by [twist] radians. Indices wrap.
 */
fun hexCorner(index: Int, twist: Float): Offset {
    val angle = index * HEX_STEP_RADIANS + twist
    return Offset(cos(angle), sin(angle))
}

/** Unit direction from the centre to the middle of the edge after corner [index]. */
fun hexEdgeNormal(index: Int, twist: Float): Offset {
    val angle = (index + 0.5f) * HEX_STEP_RADIANS + twist
    return Offset(cos(angle), sin(angle))
}

/**
 * An open chevron pointing along the unit [direction], centred on the origin:
 * its tip lies [reach] out and its arms run [arm] back and to either side.
 */
fun chevronPoints(direction: Offset, reach: Float, arm: Float): List<Offset> {
    val tip = direction * reach
    val back = tip - direction * arm
    val side = Offset(-direction.y, direction.x) * arm
    return listOf(back + side, tip, back - side)
}
