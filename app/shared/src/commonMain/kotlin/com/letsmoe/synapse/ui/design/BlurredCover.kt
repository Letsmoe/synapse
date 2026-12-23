package com.letsmoe.synapse.ui.design

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.CacheDrawScope
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlin.math.max
import kotlin.math.roundToInt

/** Size of the baked fog against the area it fills: it is a blur, so stretching it back up hides nothing. */
private const val BAKE_SCALE = 0.25f

/**
 * [image] as a soft coloured fog filling the whole area, with [overlay] drawn over it; dimming is
 * left to the caller's overlay. Both are drawn once per size into a small bitmap, so a frame costs
 * one stretched image rather than a full-screen layer per piece.
 */
@Composable
fun BlurredCover(image: ImageBitmap, modifier: Modifier = Modifier, overlay: DrawScope.() -> Unit = {}) {
    val miniature = remember(image) { blurredMiniature(image) }
    Spacer(
        modifier.fillMaxSize().drawWithCache {
            val baked = bakedFog(miniature, overlay)
            val areaSize = IntSize(size.width.roundToInt(), size.height.roundToInt())
            onDrawBehind {
                drawImage(baked, srcSize = IntSize(baked.width, baked.height), dstSize = areaSize, filterQuality = FilterQuality.Low)
            }
        },
    )
}

private fun CacheDrawScope.bakedFog(miniature: ImageBitmap, overlay: DrawScope.() -> Unit): ImageBitmap {
    val bakedWidth = max(1, (size.width * BAKE_SCALE).roundToInt())
    val bakedHeight = max(1, (size.height * BAKE_SCALE).roundToInt())
    val baked = ImageBitmap(bakedWidth, bakedHeight)
    val bakedSize = Size(bakedWidth.toFloat(), bakedHeight.toFloat())
    CanvasDrawScope().draw(this, layoutDirection, Canvas(baked), bakedSize) {
        drawCropped(miniature)
        overlay()
    }
    return baked
}

/** Stretches the centre of [image] over the whole area at the area's aspect ratio, filtered so its pixels melt together. */
private fun DrawScope.drawCropped(image: ImageBitmap) {
    val areaAspect = size.width / size.height
    var sourceWidth = image.width.toFloat()
    var sourceHeight = sourceWidth / areaAspect
    if (sourceHeight > image.height) {
        sourceHeight = image.height.toFloat()
        sourceWidth = sourceHeight * areaAspect
    }
    val sourceSize = IntSize(max(1, sourceWidth.roundToInt()), max(1, sourceHeight.roundToInt()))
    val sourceOffset = IntOffset((image.width - sourceSize.width) / 2, (image.height - sourceSize.height) / 2)
    drawImage(
        image = image,
        srcOffset = sourceOffset,
        srcSize = sourceSize,
        dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()),
        filterQuality = FilterQuality.Low,
    )
}
