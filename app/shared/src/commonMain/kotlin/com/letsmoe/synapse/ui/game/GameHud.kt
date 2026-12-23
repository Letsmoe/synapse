package com.letsmoe.synapse.ui.game

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.letsmoe.synapse.ui.design.GlowButton
import com.letsmoe.synapse.ui.design.SynapseColors
import com.letsmoe.synapse.ui.design.coreColor
import com.letsmoe.synapse.ui.design.glassPanel
import com.letsmoe.synapse.ui.design.labelStyle
import com.letsmoe.synapse.ui.design.shapedBloom

private const val COMBO_POP_SCALE = 1.12f
private const val COMBO_POP_MILLIS = 150
private const val SCORE_SIZE_SP = 26f
private const val COMBO_SIDE_WIDTH_DP = 84
private const val METER_HEIGHT_DP = 30
private const val PROGRESS_HEIGHT_DP = 6
private const val CHIP_GLOW_ALPHA = 0.3f
private const val CHIP_EDGE_ALPHA = 0.85f
private const val CHIP_RULE_ALPHA = 0.5f

/** Progress along the top edge, then pause and song, combo with its accuracy meter, and the rolling score. */
@Composable
fun GameHud(
    session: GameSession,
    title: String,
    subtitle: String,
    onPause: () -> Unit,
    onHeightChanged: (Float) -> Unit,
) {
    val pixelsPerDp = LocalDensity.current.density

    Column(
        Modifier
            .fillMaxWidth()
            .onSizeChanged { size -> onHeightChanged(size.height / pixelsPerDp) },
    ) {
        ProgressLine(session)
        HudTopRow(session, title, subtitle, onPause)
    }
}

@Composable
private fun HudTopRow(session: GameSession, title: String, subtitle: String, onPause: () -> Unit) {
    Box(Modifier.fillMaxWidth().padding(start = 20.dp, end = 24.dp, top = 8.dp, bottom = 6.dp)) {
        PauseAndTitle(title, subtitle, onPause, Modifier.align(Alignment.TopStart))
        ComboCluster(session, Modifier.align(Alignment.TopCenter))
        ScoreReadout(session, Modifier.align(Alignment.TopEnd))
    }
}

@Composable
private fun PauseAndTitle(title: String, subtitle: String, onPause: () -> Unit, modifier: Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
        GlowButton(
            onClick = onPause,
            modifier = Modifier.size(width = 52.dp, height = 44.dp),
            contentPadding = PaddingValues(0.dp),
        ) {
            PauseGlyph()
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            BasicText(title.uppercase(), style = labelStyle(SynapseColors.textPrimary, 12f), maxLines = 1)
            BasicText(subtitle.uppercase(), style = labelStyle(SynapseColors.textTertiary, 10f), maxLines = 1)
        }
    }
}

@Composable
private fun PauseGlyph() {
    Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Box(Modifier.size(width = 2.dp, height = 14.dp).background(SynapseColors.textPrimary))
        Box(Modifier.size(width = 2.dp, height = 14.dp).background(SynapseColors.textPrimary))
    }
}

/** Throughput, combo and the accuracy meter; the two sides share a width so the combo stays centred. */
@Composable
private fun ComboCluster(session: GameSession, modifier: Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
        ThroughputReadout(session.hud.throughputPercent, Modifier.width(COMBO_SIDE_WIDTH_DP.dp))
        ComboReadout(session.hud.combo)
        AccuracyMeter(session, Modifier.size(width = COMBO_SIDE_WIDTH_DP.dp, height = METER_HEIGHT_DP.dp))
    }
}

@Composable
private fun ThroughputReadout(throughputPercent: Double, modifier: Modifier) {
    Column(modifier, horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        BasicText(formatThroughput(throughputPercent), style = numeralStyle(SynapseColors.highlightCore, 14f))
        BasicText("TP", style = captionStyle(SynapseColors.textTertiary))
    }
}

@Composable
private fun ComboReadout(combo: Int) {
    val popScale = remember { Animatable(1f) }
    LaunchedEffect(combo) {
        popScale.snapTo(COMBO_POP_SCALE)
        popScale.animateTo(1f, tween(COMBO_POP_MILLIS))
    }
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        BasicText(
            combo.toString(),
            Modifier.graphicsLayer { scaleX = popScale.value; scaleY = popScale.value },
            style = numeralStyle(comboColor(combo), 34f),
        )
        BasicText("COMBO", style = captionStyle(SynapseColors.textTertiary))
    }
}

private fun comboColor(combo: Int): Color {
    if (combo == 0) {
        return SynapseColors.textTertiary
    }
    return SynapseColors.textPrimary
}

/** Drawn rather than composed: it animates every frame and must not trigger recomposition. */
@Composable
private fun AccuracyMeter(session: GameSession, modifier: Modifier) {
    Canvas(modifier) {
        session.frameTick
        drawAccuracyMeter(session.recentJudgments)
    }
}

@Composable
private fun ScoreReadout(session: GameSession, modifier: Modifier) {
    val textMeasurer = rememberTextMeasurer()
    val glyphs = remember(textMeasurer) { DigitGlyphs.measure(textMeasurer, numeralStyle(Color.White, SCORE_SIZE_SP)) }
    val pixelsPerDp = LocalDensity.current.density
    val width = (glyphs.advance * SCORE_DIGITS / pixelsPerDp).dp
    val height = (glyphs.height / pixelsPerDp).dp

    Column(modifier, horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        BasicText("SCORE", style = captionStyle(SynapseColors.textTertiary))
        Canvas(Modifier.size(width, height)) {
            session.frameTick
            drawOdometer(session.scoreRoll, glyphs)
        }
    }
}

/** Drawn rather than composed: it advances every frame and must not trigger recomposition. */
@Composable
private fun ProgressLine(session: GameSession) {
    val pixelsPerDp = LocalDensity.current.density
    val painter = remember(pixelsPerDp) { ProgressLinePainter(pixelsPerDp) }
    Canvas(Modifier.fillMaxWidth().height(PROGRESS_HEIGHT_DP.dp)) {
        session.frameTick
        painter.draw(this, session.progress)
    }
}

/** A hex tag in the difficulty's colour with the chart's level, in the kit's Prism shape. */
@Composable
fun DifficultyChip(tag: DifficultyTag, modifier: Modifier = Modifier) {
    val color = difficultyColor(tag.difficulty)
    Row(
        modifier
            .shapedBloom(color.copy(alpha = CHIP_GLOW_ALPHA), 16.dp)
            .glassPanel(edge = color.copy(alpha = CHIP_EDGE_ALPHA))
            .padding(horizontal = 20.dp, vertical = 7.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicText(tag.difficulty.name.uppercase(), style = labelStyle(coreColor(color), 11f))
        Box(Modifier.size(width = 1.dp, height = 12.dp).background(color.copy(alpha = CHIP_RULE_ALPHA)))
        BasicText("LV ${tag.level}", style = numeralStyle(SynapseColors.textPrimary, 13f))
    }
}

/** Light figures with fixed-width digits, so counting numbers do not jitter. */
fun numeralStyle(color: Color, sizeSp: Float): TextStyle {
    return TextStyle(
        color = color,
        fontSize = sizeSp.sp,
        fontWeight = FontWeight.Light,
        fontFeatureSettings = "tnum",
        letterSpacing = (sizeSp * 0.04f).sp,
    )
}

fun captionStyle(color: Color): TextStyle {
    return labelStyle(color, 9f)
}
