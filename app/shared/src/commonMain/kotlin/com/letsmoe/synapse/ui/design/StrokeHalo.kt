package com.letsmoe.synapse.ui.design

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke

/**
 * A halo around arbitrary paths and text: a stack of progressively narrower
 * translucent strokes, so it needs no offscreen layer. Rectangles in chrome
 * use [bloom] instead.
 */
const val HALO_LAYER_COUNT = 4
private const val HALO_LAYER_ALPHA = 0.09f

/** Stroke of one halo layer; layer 0 is the widest and reaches [spread] past the outline. */
fun haloStroke(spread: Float, layer: Int): Stroke {
    val width = 2f * spread * (HALO_LAYER_COUNT - layer) / HALO_LAYER_COUNT
    return Stroke(width = width, join = StrokeJoin.Round)
}

fun haloLayerColor(color: Color): Color {
    return color.copy(alpha = color.alpha * HALO_LAYER_ALPHA)
}

fun DrawScope.drawHaloRect(color: Color, topLeft: Offset, size: Size, spread: Float) {
    for (layer in 0 until HALO_LAYER_COUNT) {
        drawRect(haloLayerColor(color), topLeft, size, style = haloStroke(spread, layer))
    }
}
