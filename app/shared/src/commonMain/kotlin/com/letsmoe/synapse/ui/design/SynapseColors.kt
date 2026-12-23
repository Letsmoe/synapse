package com.letsmoe.synapse.ui.design

import androidx.compose.ui.graphics.Color

/**
 * A cool near-black field lit by white light at various strengths, with two
 * interface hues: cyan for selection and violet for the brand and the primary
 * action. Red marks hold notes on the playfield only. Failure is not a hue but
 * an absence of light: a desaturated grey.
 */
object SynapseColors {
    val background = Color(0xFF05070C)
    val surface = Color(0xFF0D111B)

    /** Fill of translucent glass panels laid over the backdrop. */
    val glassFill = Color(0x8C080B13)
    val glassFillDense = Color(0xF2080B13)

    val textPrimary = Color(0xFFF2F5FF)
    val textSecondary = Color(0x9EF2F5FF)
    val textTertiary = Color(0x61F2F5FF)
    val textOnAccent = Color(0xFF05070C)

    val hairline = Color(0x24F2F5FF)
    val hairlineStrong = Color(0x4DF2F5FF)

    val highlight = Color(0xFF55DFFF)
    val highlightCore = Color(0xFFC8F5FF)
    val brand = Color(0xFF9B7BFF)
    val brandCore = Color(0xFFDCD1FF)
    val brandDim = Color(0xFF3A2A7A)

    /** Hold notes and their tracks. */
    val hold = Color(0xFFFF4D6A)
    val holdCore = Color(0xFFFFC7D0)

    /** Grey for what failed: a miss, a broken hold. */
    val spent = Color(0xFF5D6372)
}
