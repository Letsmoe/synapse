package com.letsmoe.synapse.ui.design

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/** Small caps labels read as light when spaced wide; titles stay tight. */
const val LABEL_TRACKING_EM = 0.2f
const val TITLE_TRACKING_EM = 0.01f

fun textStyle(
    color: Color,
    sizeSp: Float,
    weight: FontWeight = FontWeight.Normal,
    trackingEm: Float = 0f,
): TextStyle {
    return TextStyle(color = color, fontSize = sizeSp.sp, fontWeight = weight, letterSpacing = (sizeSp * trackingEm).sp)
}

/** Widely tracked text for uppercase labels and button captions. */
fun labelStyle(color: Color, sizeSp: Float): TextStyle {
    return textStyle(color, sizeSp, FontWeight.Normal, LABEL_TRACKING_EM)
}

/** Large, light display text. */
fun titleStyle(color: Color, sizeSp: Float): TextStyle {
    return textStyle(color, sizeSp, FontWeight.Light, TITLE_TRACKING_EM)
}
