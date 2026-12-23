package com.letsmoe.synapse.ui.menu

import androidx.compose.animation.core.animateIntAsState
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.letsmoe.synapse.chart.Difficulty
import com.letsmoe.synapse.game.TrackStats
import com.letsmoe.synapse.resources.Res
import com.letsmoe.synapse.resources.icon_shuffle
import com.letsmoe.synapse.ui.design.GlowButton
import com.letsmoe.synapse.ui.design.LIT_STROKE_WIDTH
import com.letsmoe.synapse.ui.design.SynapseColors
import com.letsmoe.synapse.ui.design.glowContentColor
import com.letsmoe.synapse.ui.design.labelStyle
import com.letsmoe.synapse.ui.design.textStyle

private const val SCORE_COUNT_MILLIS = 520
private const val MAX_START_WIDTH_DP = 480
private val INFO_SPACING = 14.dp

/** The panel under the carousel: chart facts, score, difficulty choice and the start controls. */
@Composable
fun SongInfo(state: MenuState, actions: MenuActions, sizes: MenuSizes, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(INFO_SPACING)) {
        StatLine(state.selectedStats, Modifier.align(Alignment.CenterHorizontally))
        DescriptionRow(state)
        DifficultyRow(state, actions.selectDifficulty, sizes)
        StartRow(state, actions, sizes)
    }
}

@Composable
private fun StatLine(stats: TrackStats?, modifier: Modifier) {
    val parts = statParts(stats)
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(18.dp), verticalAlignment = Alignment.CenterVertically) {
        for (index in parts.indices) {
            if (index > 0) {
                Divider()
            }
            MenuText(parts[index].uppercase(), labelStyle(SynapseColors.textSecondary, 11f))
        }
    }
}

@Composable
private fun Divider() {
    Box(Modifier.width(1.dp).height(10.dp).background(SynapseColors.hairlineStrong))
}

/** Description, position marks and best score share a line; equal side columns centre the marks. */
@Composable
private fun DescriptionRow(state: MenuState) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(24.dp)) {
        DescriptionText(state, Modifier.weight(1f))
        CarouselDots(state.songs.size, state.selectedIndex, state::selectSong)
        BestScore(state.selectedSong, Modifier.weight(1f))
    }
}

/** A notice outranks the description; it is set in the brand hue, since the menu has no alarm colour. */
@Composable
private fun DescriptionText(state: MenuState, modifier: Modifier) {
    val notice = state.errorNotice
    if (notice != null) {
        MenuText(notice, textStyle(SynapseColors.brandCore, 13f), modifier)
        return
    }
    MenuText(state.selectedSong.description, textStyle(SynapseColors.textSecondary, 13f), modifier)
}

/** The score counts up to the selected song's best rather than swapping, so a change of song reads as a change. */
@Composable
private fun BestScore(song: LibrarySong, modifier: Modifier) {
    val countedScore by animateIntAsState(song.bestScore, tween(SCORE_COUNT_MILLIS))
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically) {
        CapsLabel("Best")
        MenuText(formatScore(countedScore), textStyle(SynapseColors.textPrimary, 20f, FontWeight.Light, 0.08f))
        BadgeMark(song.badge)
    }
}

@Composable
private fun DifficultyRow(state: MenuState, onSelect: (Difficulty) -> Unit, sizes: MenuSizes) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        for (difficulty in Difficulty.entries) {
            DifficultyButton(
                difficulty = difficulty,
                level = state.levelFor(difficulty),
                isSelected = difficulty == state.selectedSong.difficulty,
                isEnabled = !state.isGenerating,
                onClick = { onSelect(difficulty) },
                modifier = Modifier.weight(1f).height(sizes.difficultyButton),
            )
        }
    }
}

@Composable
private fun DifficultyButton(
    difficulty: Difficulty,
    level: Int,
    isSelected: Boolean,
    isEnabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier,
) {
    val textColor = glowContentColor(isEnabled, isSelected)
    GlowButton(
        onClick = onClick,
        modifier = modifier.widthIn(min = 96.dp),
        isLit = isSelected,
        isEnabled = isEnabled,
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            MenuText(difficulty.name.uppercase(), labelStyle(textColor, 13f))
            MenuText("LV $level", textStyle(levelColor(isEnabled, isSelected), 11f, FontWeight.Normal, 0.1f))
        }
    }
}

private fun levelColor(isEnabled: Boolean, isSelected: Boolean): Color {
    if (isEnabled && isSelected) {
        return SynapseColors.highlightCore
    }
    return SynapseColors.textTertiary
}

/** Start, with the reroll beside it: both are ways of choosing what to play next. */
@Composable
private fun StartRow(state: MenuState, actions: MenuActions, sizes: MenuSizes) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterHorizontally)) {
        StartButton(state, actions.startSong, Modifier.weight(1f, fill = false).widthIn(max = MAX_START_WIDTH_DP.dp).fillMaxWidth().height(sizes.startButton))
        GlowButton(
            onClick = actions.shuffleSong,
            modifier = Modifier.size(sizes.startButton),
            contentPadding = PaddingValues(0.dp),
        ) {
            MenuIcon(Res.drawable.icon_shuffle, SynapseColors.textSecondary, 24.dp)
        }
    }
}

/** The one violet control: the action the menu exists for, lit whenever it can be taken. */
@Composable
private fun StartButton(state: MenuState, onStart: () -> Unit, modifier: Modifier) {
    val isEnabled = state.canStart
    val contentColor = glowContentColor(isEnabled, isLit = true)
    GlowButton(
        onClick = onStart,
        modifier = modifier,
        isLit = true,
        isEnabled = isEnabled,
        glowColor = SynapseColors.brand,
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(20.dp), verticalAlignment = Alignment.CenterVertically) {
            MenuText(startLabel(state.isGenerating).uppercase(), textStyle(contentColor, 22f, FontWeight.Light, 0.32f))
            PlayTriangle(contentColor)
        }
    }
}

private fun startLabel(isGenerating: Boolean): String {
    if (isGenerating) {
        return "Generating"
    }
    return "Start"
}

@Composable
private fun PlayTriangle(color: Color) {
    Canvas(Modifier.size(18.dp)) {
        val inset = LIT_STROKE_WIDTH.toPx()
        val triangle = Path()
        triangle.moveTo(inset, inset)
        triangle.lineTo(size.width - inset, size.height / 2)
        triangle.lineTo(inset, size.height - inset)
        triangle.close()
        drawPath(triangle, color, style = Stroke(width = LIT_STROKE_WIDTH.toPx(), join = StrokeJoin.Round))
    }
}
