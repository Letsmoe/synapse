package com.letsmoe.synapse.ui.design

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

val HAIRLINE_WIDTH = 1.dp
val LIT_STROKE_WIDTH = 1.5.dp
val CORNER_RADIUS = 6.dp

/** Share of white mixed into an accent for the bright core stroke of a lit element. */
private const val CORE_WHITENESS = 0.45f

/** Shortest edge worth its own bloom band, in pixels. */
private const val MIN_EDGE_LENGTH = 0.5f

/** Bloom brightness against distance past the edge, as (fraction of spread, fraction of peak) pairs. */
private val FALLOFF = listOf(
    0f to 1f,
    0.06f to 0.6f,
    0.18f to 0.32f,
    0.38f to 0.14f,
    0.65f to 0.04f,
    1f to 0f,
)

/** The bright stroke colour of an element lit in [accent]. */
fun coreColor(accent: Color): Color {
    return lerp(accent, Color.White, CORE_WHITENESS)
}

fun Modifier.hairline(color: Color = SynapseColors.hairline, shape: Shape = glowShape(), width: Dp = HAIRLINE_WIDTH): Modifier {
    return border(width, color, shape)
}

/** A translucent dark fill with a hairline edge; content is clipped to it. */
fun Modifier.glassPanel(
    shape: Shape = glowShape(),
    fill: Color = SynapseColors.glassFill,
    edge: Color = SynapseColors.hairline,
    edgeWidth: Dp = HAIRLINE_WIDTH,
): Modifier {
    return background(fill, shape).border(edgeWidth, edge, shape).clip(shape)
}

/**
 * Light spilling [spread] past a rounded rectangle of this size, drawn behind it. [strength] scales
 * it and is read while drawing, so animating it does not rebuild the bloom.
 */
fun Modifier.bloom(color: Color, spread: Dp, cornerRadius: Dp = CORNER_RADIUS, strength: () -> Float = { 1f }): Modifier {
    return bloomAround(color, spread, strength) { size, density -> roundedOutline(size, with(density) { cornerRadius.toPx() }) }
}

/** Light spilling [spread] past a [glowShape] of this size, drawn behind it. */
fun Modifier.shapedBloom(color: Color, spread: Dp, style: ButtonShapeStyle = BUTTON_SHAPE_STYLE): Modifier {
    return bloomAround(color, spread, { 1f }) { size, density -> outlineFor(style, size, density) }
}

/** The detached ornament lines of a [glowShape], if its style has any. */
fun Modifier.shapeAccents(color: Color, style: ButtonShapeStyle = BUTTON_SHAPE_STYLE): Modifier {
    return drawBehind {
        for (accent in accentsFor(style, size, this)) {
            drawLine(color, accent.start, accent.end, strokeWidth = HAIRLINE_WIDTH.toPx())
        }
    }
}

/**
 * Bloom is the outline grown outward with brightness falling off: a gradient
 * band along every edge and a radial wedge at every corner. It needs no offscreen
 * layer and nothing lands inside the shape. It blends normally rather than
 * additively: on Android an additive blend over antialiased edges makes the GPU
 * copy the framebuffer for every piece, and on the dark field the two look alike.
 */
private fun Modifier.bloomAround(color: Color, spread: Dp, strength: () -> Float, outlineOf: (Size, Density) -> ConvexOutline): Modifier {
    if (color.alpha <= 0f) {
        return this
    }
    return drawWithCache {
        val pieces = bloomPieces(outlineOf(size, this), spread.toPx(), color)
        onDrawBehind { drawBloomPieces(pieces, strength()) }
    }
}

private class BloomPiece(val path: Path, val brush: Brush)

private fun DrawScope.drawBloomPieces(pieces: List<BloomPiece>, strength: Float) {
    if (strength <= 0f) {
        return
    }
    for (piece in pieces) {
        drawPath(piece.path, piece.brush, alpha = strength)
    }
}

private fun bloomPieces(outline: ConvexOutline, spread: Float, color: Color): List<BloomPiece> {
    val corners = outline.corners
    val normals = edgeNormals(corners)
    val pieces = mutableListOf<BloomPiece>()
    for (index in corners.indices) {
        val next = (index + 1) % corners.size
        val previous = (index + corners.size - 1) % corners.size
        addEdgeBand(pieces, corners[index], corners[next], normals[index], outline.radius, spread, color)
        addCornerWedge(pieces, corners[index], normals[previous], normals[index], outline.radius, spread, color)
    }
    return pieces
}

/** Outward unit normal of each edge from corner i to corner i + 1; zero for a degenerate edge. */
private fun edgeNormals(corners: List<Offset>): List<Offset> {
    return corners.indices.map { index -> outwardNormal(corners[(index + 1) % corners.size] - corners[index]) }
}

/** For a clockwise outline on a y-down screen, outward is the edge direction turned a quarter anticlockwise. */
private fun outwardNormal(edge: Offset): Offset {
    val length = edge.getDistance()
    if (length < MIN_EDGE_LENGTH) {
        return Offset.Zero
    }
    return Offset(edge.y / length, -edge.x / length)
}

private fun addEdgeBand(
    pieces: MutableList<BloomPiece>,
    start: Offset,
    end: Offset,
    normal: Offset,
    radius: Float,
    spread: Float,
    color: Color,
) {
    if (normal == Offset.Zero) {
        return
    }
    val inner = normal * radius
    val outer = normal * (radius + spread)
    val path = polygonPath(listOf(start + inner, end + inner, end + outer, start + outer))
    val brush = Brush.linearGradient(*falloffStops(color, 0f), start = start + inner, end = start + outer)
    pieces.add(BloomPiece(path, brush))
}

/** Covers the gap between two edge bands with a kite whose radial gradient continues their falloff round the corner. */
private fun addCornerWedge(
    pieces: MutableList<BloomPiece>,
    corner: Offset,
    incomingNormal: Offset,
    outgoingNormal: Offset,
    radius: Float,
    spread: Float,
    color: Color,
) {
    val bisector = incomingNormal + outgoingNormal
    val bisectorLength = bisector.getDistance()
    if (incomingNormal == Offset.Zero || outgoingNormal == Offset.Zero || bisectorLength < MIN_EDGE_LENGTH) {
        return
    }
    val reach = radius + spread
    val halfAngleCosine = bisectorLength / 2
    val tip = corner + bisector * (reach / (bisectorLength * halfAngleCosine))
    val path = polygonPath(listOf(corner, corner + incomingNormal * reach, tip, corner + outgoingNormal * reach))
    val brush = Brush.radialGradient(*falloffStops(color, radius / reach), center = corner, radius = reach)
    pieces.add(BloomPiece(path, brush))
}

/** The falloff mapped onto a gradient whose first [innerFraction] lies inside the shape and stays dark. */
private fun falloffStops(color: Color, innerFraction: Float): Array<Pair<Float, Color>> {
    val stops = mutableListOf<Pair<Float, Color>>()
    if (innerFraction > 0f) {
        stops.add(0f to Color.Transparent)
        stops.add(innerFraction * 0.999f to Color.Transparent)
    }
    for ((distance, strength) in FALLOFF) {
        val position = innerFraction + distance * (1f - innerFraction)
        stops.add(position to color.copy(alpha = color.alpha * strength))
    }
    return stops.toTypedArray()
}
