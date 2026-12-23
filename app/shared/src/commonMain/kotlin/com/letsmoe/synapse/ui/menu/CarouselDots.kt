package com.letsmoe.synapse.ui.menu

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.letsmoe.synapse.ui.design.SynapseColors
import com.letsmoe.synapse.ui.design.bloom

private val DOT_TARGET_SIZE = 32.dp
private val DOT_HEIGHT = 2.dp
private val SELECTED_DOT_WIDTH = 28.dp
private val UNSELECTED_DOT_WIDTH = 10.dp
private val DOT_BLOOM_SPREAD = 8.dp
private const val DOT_BLOOM_ALPHA = 0.7f

/** Position marks for the carousel. The mark is small, the tap target around it is not. */
@Composable
fun CarouselDots(count: Int, selectedIndex: Int, onSelect: (Int) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        for (index in 0 until count) {
            CarouselDot(isSelected = index == selectedIndex, onClick = { onSelect(index) })
        }
    }
}

@Composable
private fun CarouselDot(isSelected: Boolean, onClick: () -> Unit) {
    val width by animateDpAsState(dotWidth(isSelected))
    Box(Modifier.size(DOT_TARGET_SIZE).plainClickable(onClick), contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .width(width)
                .height(DOT_HEIGHT)
                .bloom(dotBloomColor(isSelected), DOT_BLOOM_SPREAD, cornerRadius = 1.dp)
                .background(dotColor(isSelected)),
        )
    }
}

private fun dotWidth(isSelected: Boolean): Dp {
    if (isSelected) {
        return SELECTED_DOT_WIDTH
    }
    return UNSELECTED_DOT_WIDTH
}

private fun dotColor(isSelected: Boolean): Color {
    if (isSelected) {
        return SynapseColors.highlightCore
    }
    return SynapseColors.hairlineStrong
}

private fun dotBloomColor(isSelected: Boolean): Color {
    if (isSelected) {
        return SynapseColors.highlight.copy(alpha = DOT_BLOOM_ALPHA)
    }
    return Color.Transparent
}
