package com.letsmoe.synapse.ui.menu

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

private const val ICON_BUTTON_FRACTION = 0.06f
private const val DIFFICULTY_FRACTION = 0.075f
private const val START_FRACTION = 0.10f

/** Control sizes that follow the viewport height, so the menu fills a tablet without overflowing a short screen. */
class MenuSizes(val iconButton: Dp, val difficultyButton: Dp, val startButton: Dp)

fun menuSizesFor(viewportHeight: Dp): MenuSizes {
    return MenuSizes(
        iconButton = scaledHeight(viewportHeight.value, ICON_BUTTON_FRACTION, 48f, 64f).dp,
        difficultyButton = scaledHeight(viewportHeight.value, DIFFICULTY_FRACTION, 52f, 72f).dp,
        startButton = scaledHeight(viewportHeight.value, START_FRACTION, 64f, 104f).dp,
    )
}

/** A control height that follows the viewport between a floor and a ceiling, like a CSS clamp(). */
fun scaledHeight(viewportHeight: Float, fraction: Float, minimum: Float, maximum: Float): Float {
    return (viewportHeight * fraction).coerceIn(minimum, maximum)
}
