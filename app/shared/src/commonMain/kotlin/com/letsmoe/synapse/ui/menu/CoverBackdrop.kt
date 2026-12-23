package com.letsmoe.synapse.ui.menu

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import com.letsmoe.synapse.resources.Res
import com.letsmoe.synapse.resources.cover_placeholder
import com.letsmoe.synapse.ui.design.BlurredCover
import com.letsmoe.synapse.ui.design.SynapseColors
import org.jetbrains.compose.resources.imageResource

private const val CROSSFADE_MILLIS = 700
private const val BASE_SCRIM_ALPHA = 0.58f
private const val FLOOR_SCRIM_ALPHA = 0.8f
private const val RAIL_SCRIM_ALPHA = 0.55f
private const val RAIL_SCRIM_REACH = 0.4f
private const val VIGNETTE_ALPHA = 0.5f
private const val VIGNETTE_CENTER_HEIGHT = 0.4f
private const val VIGNETTE_REACH = 0.75f

/** The selected song's artwork, blurred and dimmed to a coloured fog behind the menu. */
@Composable
fun CoverBackdrop(cover: ImageBitmap?, modifier: Modifier = Modifier) {
    val placeholder = imageResource(Res.drawable.cover_placeholder)
    Crossfade(targetState = cover, modifier = modifier.fillMaxSize(), animationSpec = tween(CROSSFADE_MILLIS)) { shownCover ->
        BlurredCover(coverOrPlaceholder(shownCover, placeholder), overlay = DrawScope::drawScrim)
    }
}

private fun coverOrPlaceholder(cover: ImageBitmap?, placeholder: ImageBitmap): ImageBitmap {
    if (cover == null) {
        return placeholder
    }
    return cover
}

/** Dims the artwork evenly, then further towards the floor and the rail, where text sits. */
private fun DrawScope.drawScrim() {
    val field = SynapseColors.background
    drawRect(field.copy(alpha = BASE_SCRIM_ALPHA))
    drawRect(Brush.verticalGradient(0.45f to field.copy(alpha = 0f), 1f to field.copy(alpha = FLOOR_SCRIM_ALPHA)))
    drawRect(
        Brush.horizontalGradient(
            0f to field.copy(alpha = RAIL_SCRIM_ALPHA),
            1f to field.copy(alpha = 0f),
            startX = 0f,
            endX = size.width * RAIL_SCRIM_REACH,
        ),
    )
    val vignette = Brush.radialGradient(
        listOf(field.copy(alpha = 0f), field.copy(alpha = VIGNETTE_ALPHA)),
        center = Offset(size.width / 2, size.height * VIGNETTE_CENTER_HEIGHT),
        radius = size.width * VIGNETTE_REACH,
    )
    drawRect(vignette)
}
