package com.letsmoe.synapse.ui.menu

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import com.letsmoe.synapse.ui.design.SynapseColors
import com.letsmoe.synapse.ui.design.labelStyle
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource

/** Single-line text that ends in an ellipsis instead of wrapping. */
@Composable
fun MenuText(text: String, style: TextStyle, modifier: Modifier = Modifier) {
    BasicText(text = text, modifier = modifier, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/** The small, widely spaced caps label that sits above or beside a value. */
@Composable
fun CapsLabel(text: String, modifier: Modifier = Modifier, color: Color = SynapseColors.textTertiary) {
    MenuText(text.uppercase(), labelStyle(color, 11f), modifier)
}

@Composable
fun MenuIcon(icon: DrawableResource, tint: Color, size: Dp, modifier: Modifier = Modifier) {
    Image(
        painter = painterResource(icon),
        contentDescription = null,
        modifier = modifier.size(size),
        colorFilter = ColorFilter.tint(tint),
    )
}

/** A tap target without a press indication. */
@Composable
fun Modifier.plainClickable(onClick: () -> Unit): Modifier {
    val interactionSource = remember { MutableInteractionSource() }
    return clickable(interactionSource = interactionSource, indication = null, onClick = onClick)
}
