package com.letsmoe.synapse.ui.game

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.letsmoe.synapse.game.JudgmentResult
import com.letsmoe.synapse.ui.design.GlowButton
import com.letsmoe.synapse.ui.design.HAIRLINE_WIDTH
import com.letsmoe.synapse.ui.design.SynapseColors
import com.letsmoe.synapse.ui.design.bloom
import com.letsmoe.synapse.ui.design.glassPanel
import com.letsmoe.synapse.ui.design.labelStyle
import com.letsmoe.synapse.ui.design.shapedBloom
import com.letsmoe.synapse.ui.design.titleStyle

private val SCORE_CARD_WIDTH = 320.dp
private val JUDGMENT_TABLE_WIDTH = 240.dp
private val CARD_GLOW_SPREAD = 36.dp
private val DOT_SIZE = 6.dp
private val DOT_GLOW_SPREAD = 8.dp
private const val CARD_GLOW_ALPHA = 0.35f
private const val DOT_GLOW_ALPHA = 0.7f
private const val OVERLAY_SCRIM_ALPHA = 0.8f

/** A glass veil over the paused playfield that also keeps touches from reaching it. */
@Composable
private fun OverlayPanel(onTap: (() -> Unit)?, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier
            .fillMaxSize()
            .background(SynapseColors.background.copy(alpha = OVERLAY_SCRIM_ALPHA))
            .pointerInput(Unit) {}
            .tapToContinue(onTap),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        content = content,
    )
}

@Composable
private fun Modifier.tapToContinue(onTap: (() -> Unit)?): Modifier {
    if (onTap == null) {
        return this
    }
    val interactionSource = remember { MutableInteractionSource() }
    return clickable(interactionSource = interactionSource, indication = null, onClick = onTap)
}

@Composable
fun BeginOverlay(songTitle: String, onBegin: () -> Unit) {
    OverlayPanel(onTap = onBegin) {
        BasicText(songTitle, style = titleStyle(SynapseColors.textPrimary, 34f), maxLines = 1)
        GlowButton(
            label = "Tap to begin",
            onClick = onBegin,
            modifier = Modifier.padding(top = 32.dp),
            isLit = true,
            glowColor = SynapseColors.brand,
        )
    }
}

@Composable
fun PauseOverlay(onResume: () -> Unit, onRestart: () -> Unit, onQuit: () -> Unit) {
    OverlayPanel(onTap = null) {
        BasicText("Paused", style = titleStyle(SynapseColors.textPrimary, 44f))
        Row(Modifier.padding(top = 36.dp), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            GlowButton("Resume", onResume, isLit = true, glowColor = SynapseColors.brand)
            GlowButton("Restart", onRestart)
            GlowButton("Quit", onQuit)
        }
    }
}

@Composable
fun ResultsOverlay(summary: ResultSummary, onRetry: () -> Unit, onExit: () -> Unit) {
    OverlayPanel(onTap = null) {
        BasicText("RESULT", style = labelStyle(SynapseColors.textTertiary, 12f))
        Row(Modifier.padding(top = 20.dp), horizontalArrangement = Arrangement.spacedBy(48.dp), verticalAlignment = Alignment.CenterVertically) {
            ScoreCard(summary)
            JudgmentTable(summary)
        }
        Row(Modifier.padding(top = 36.dp), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            GlowButton("Retry", onRetry, isLit = true, glowColor = SynapseColors.brand)
            GlowButton("Exit", onExit)
        }
    }
}

@Composable
private fun ScoreCard(summary: ResultSummary) {
    Column(
        Modifier
            .width(SCORE_CARD_WIDTH)
            .shapedBloom(SynapseColors.highlight.copy(alpha = CARD_GLOW_ALPHA), CARD_GLOW_SPREAD)
            .glassPanel(edge = SynapseColors.highlightCore)
            .padding(horizontal = 32.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        BasicText("SCORE", style = captionStyle(SynapseColors.textTertiary))
        BasicText(formatScore(summary.score), style = numeralStyle(SynapseColors.textPrimary, 40f))
        Box(Modifier.padding(vertical = 6.dp).fillMaxWidth().height(HAIRLINE_WIDTH).background(SynapseColors.hairlineStrong))
        StatLine("MAX COMBO", summary.maxCombo.toString())
        StatLine("TP", formatThroughput(summary.throughputPercent))
    }
}

@Composable
private fun StatLine(label: String, value: String) {
    Row(Modifier.padding(top = 6.dp).fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        BasicText(label, style = captionStyle(SynapseColors.textSecondary))
        BasicText(value, style = numeralStyle(SynapseColors.textPrimary, 16f))
    }
}

@Composable
private fun JudgmentTable(summary: ResultSummary) {
    Column(Modifier.width(JUDGMENT_TABLE_WIDTH)) {
        JudgmentRow(JudgmentResult.Perfect, summary.perfects)
        JudgmentRow(JudgmentResult.Good, summary.goods)
        JudgmentRow(JudgmentResult.Bad, summary.bads)
        JudgmentRow(JudgmentResult.Miss, summary.misses)
    }
}

/** A grade's own light as a dot, its name and count, over a hairline. */
@Composable
private fun JudgmentRow(result: JudgmentResult, count: Int) {
    Column {
        Row(
            Modifier.fillMaxWidth().padding(vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            GradeDot(result)
            BasicText(judgmentLabel(result), Modifier.weight(1f), style = labelStyle(judgmentColor(result), 13f))
            BasicText(count.toString(), style = numeralStyle(SynapseColors.textPrimary, 18f))
        }
        Box(Modifier.fillMaxWidth().height(HAIRLINE_WIDTH).background(SynapseColors.hairline))
    }
}

@Composable
private fun GradeDot(result: JudgmentResult) {
    val color = judgmentColor(result)
    Box(
        Modifier
            .size(DOT_SIZE)
            .bloom(dotGlow(result, color), DOT_GLOW_SPREAD, cornerRadius = DOT_SIZE / 2)
            .background(color, CircleShape),
    )
}

private fun dotGlow(result: JudgmentResult, color: Color): Color {
    if (!isLit(result)) {
        return Color.Transparent
    }
    return color.copy(alpha = DOT_GLOW_ALPHA)
}
