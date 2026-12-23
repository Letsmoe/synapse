package com.letsmoe.synapse.ui.design

import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlin.math.max
import kotlin.math.roundToInt

private const val MINIATURE_WIDTH = 16
private const val SMOOTHED_WIDTH = 64
private const val SMOOTHING_OFFSET = 2

/**
 * A tiny, softened copy of [image]. Stretched over a whole screen with
 * bilinear filtering it reads as a heavy blur, at the cost of a few small
 * draws done once per image, and it works on every platform.
 */
fun blurredMiniature(image: ImageBitmap): ImageBitmap {
    val miniature = shrunkToWidth(image, MINIATURE_WIDTH)
    val enlarged = resized(miniature, SMOOTHED_WIDTH, heightForWidth(miniature, SMOOTHED_WIDTH))
    return smoothed(enlarged)
}

/** Halves repeatedly before the final step, so every source pixel contributes and nothing aliases. */
private fun shrunkToWidth(image: ImageBitmap, targetWidth: Int): ImageBitmap {
    var current = image
    while (current.width / 2 >= targetWidth) {
        current = resized(current, current.width / 2, max(1, current.height / 2))
    }
    return resized(current, targetWidth, heightForWidth(current, targetWidth))
}

private fun heightForWidth(image: ImageBitmap, width: Int): Int {
    return max(1, (width.toFloat() * image.height / image.width).roundToInt())
}

private fun resized(source: ImageBitmap, width: Int, height: Int): ImageBitmap {
    val target = ImageBitmap(width, height)
    Canvas(target).drawImageRect(
        image = source,
        srcSize = IntSize(source.width, source.height),
        dstSize = IntSize(width, height),
        paint = filteringPaint(1f),
    )
    return target
}

/** A 3×3 box blur: the k-th copy drawn at alpha 1/k leaves every copy weighted equally. */
private fun smoothed(source: ImageBitmap): ImageBitmap {
    val target = ImageBitmap(source.width, source.height)
    val canvas = Canvas(target)
    val offsets = boxOffsets()
    for (index in offsets.indices) {
        val paint = filteringPaint(1f / (index + 1))
        canvas.drawImageRect(source, dstOffset = offsets[index], dstSize = IntSize(source.width, source.height), paint = paint)
    }
    return target
}

private fun boxOffsets(): List<IntOffset> {
    val steps = listOf(-SMOOTHING_OFFSET, 0, SMOOTHING_OFFSET)
    return steps.flatMap { offsetY -> steps.map { offsetX -> IntOffset(offsetX, offsetY) } }
}

private fun filteringPaint(alpha: Float): Paint {
    val paint = Paint()
    paint.filterQuality = FilterQuality.Low
    paint.alpha = alpha
    return paint
}
