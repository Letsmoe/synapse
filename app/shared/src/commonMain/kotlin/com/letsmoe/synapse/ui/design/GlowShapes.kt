package com.letsmoe.synapse.ui.design

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.min

/** The silhouette of controls and glass panels. Every style is a convex polygon, so [shapedBloom] can follow it exactly. */
enum class ButtonShapeStyle {
    /** A parallelogram leaning forward: both ends cut on the same shallow slant. */
    Slant,

    /** A rectangle with two small opposite corners notched off, each echoed by a detached tick. */
    Notched,

    /** An elongated hexagon: both ends drawn out to shallow points, like a cut crystal. */
    Prism,
}

/** The kit-wide choice. */
val BUTTON_SHAPE_STYLE = ButtonShapeStyle.Prism

private val SLANT_RUN = 14.dp
private const val SLANT_HEIGHT_SHARE = 0.3f
private val NOTCH_SIZE = 8.dp
private const val NOTCH_HEIGHT_SHARE = 0.22f
private val PRISM_DEPTH = 12.dp
private const val PRISM_HEIGHT_SHARE = 0.26f
private val TICK_GAP = 4.dp

/** A convex polygon, clockwise on screen, grown outward by [radius]; [radius] 0 leaves sharp corners. */
class ConvexOutline(val corners: List<Offset>, val radius: Float)

/** A short line drawn beside a shape as ornament. */
class AccentLine(val start: Offset, val end: Offset)

fun outlineFor(style: ButtonShapeStyle, size: Size, density: Density): ConvexOutline {
    val corners = when (style) {
        ButtonShapeStyle.Slant -> slantCorners(size, cappedInset(size, SLANT_RUN, SLANT_HEIGHT_SHARE, density))
        ButtonShapeStyle.Notched -> notchedCorners(size, cappedInset(size, NOTCH_SIZE, NOTCH_HEIGHT_SHARE, density))
        ButtonShapeStyle.Prism -> prismCorners(size, cappedInset(size, PRISM_DEPTH, PRISM_HEIGHT_SHARE, density))
    }
    return ConvexOutline(corners, 0f)
}

/** A rounded rectangle expressed as its inner rectangle grown by the corner radius. */
fun roundedOutline(size: Size, cornerRadius: Float): ConvexOutline {
    val radius = min(cornerRadius, min(size.width, size.height) / 2)
    val corners = listOf(
        Offset(radius, radius),
        Offset(size.width - radius, radius),
        Offset(size.width - radius, size.height - radius),
        Offset(radius, size.height - radius),
    )
    return ConvexOutline(corners, radius)
}

/** Ornament lines that belong to a style; only [ButtonShapeStyle.Notched] has any. */
fun accentsFor(style: ButtonShapeStyle, size: Size, density: Density): List<AccentLine> {
    if (style != ButtonShapeStyle.Notched) {
        return emptyList()
    }
    val notch = cappedInset(size, NOTCH_SIZE, NOTCH_HEIGHT_SHARE, density)
    val gap = with(density) { TICK_GAP.toPx() }
    return listOf(
        AccentLine(Offset(-gap, notch - gap), Offset(notch - gap, -gap)),
        AccentLine(Offset(size.width - notch + gap, size.height + gap), Offset(size.width + gap, size.height - notch + gap)),
    )
}

/** The shape of controls and glass panels in the kit-wide style. */
fun glowShape(style: ButtonShapeStyle = BUTTON_SHAPE_STYLE): Shape {
    return StyledShape(style)
}

/** Plain softened rectangle for frames around artwork and small marks. */
fun frameShape(cornerRadius: Dp = CORNER_RADIUS): Shape {
    return RoundedCornerShape(cornerRadius)
}

private class StyledShape(private val style: ButtonShapeStyle) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        return Outline.Generic(polygonPath(outlineFor(style, size, density).corners))
    }
}

fun polygonPath(corners: List<Offset>): Path {
    val path = Path()
    path.moveTo(corners[0].x, corners[0].y)
    for (index in 1 until corners.size) {
        path.lineTo(corners[index].x, corners[index].y)
    }
    path.close()
    return path
}

private fun cappedInset(size: Size, cap: Dp, heightShare: Float, density: Density): Float {
    val capPixels = with(density) { cap.toPx() }
    return min(capPixels, size.height * heightShare)
}

private fun slantCorners(size: Size, run: Float): List<Offset> {
    return listOf(
        Offset(run, 0f),
        Offset(size.width, 0f),
        Offset(size.width - run, size.height),
        Offset(0f, size.height),
    )
}

private fun notchedCorners(size: Size, notch: Float): List<Offset> {
    return listOf(
        Offset(notch, 0f),
        Offset(size.width, 0f),
        Offset(size.width, size.height - notch),
        Offset(size.width - notch, size.height),
        Offset(0f, size.height),
        Offset(0f, notch),
    )
}

private fun prismCorners(size: Size, depth: Float): List<Offset> {
    val middle = size.height / 2
    return listOf(
        Offset(depth, 0f),
        Offset(size.width - depth, 0f),
        Offset(size.width, middle),
        Offset(size.width - depth, size.height),
        Offset(depth, size.height),
        Offset(0f, middle),
    )
}
