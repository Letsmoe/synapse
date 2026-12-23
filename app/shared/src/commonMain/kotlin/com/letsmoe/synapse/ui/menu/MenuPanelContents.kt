package com.letsmoe.synapse.ui.menu

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.letsmoe.synapse.game.formatCount
import com.letsmoe.synapse.ui.design.GlowButton
import com.letsmoe.synapse.ui.design.HAIRLINE_WIDTH
import com.letsmoe.synapse.ui.design.SynapseColors
import com.letsmoe.synapse.ui.design.bloom
import com.letsmoe.synapse.ui.design.drawHaloRect
import com.letsmoe.synapse.ui.design.glassPanel
import com.letsmoe.synapse.ui.design.labelStyle
import com.letsmoe.synapse.ui.design.shapeAccents
import com.letsmoe.synapse.ui.design.textStyle
import com.letsmoe.synapse.ui.design.titleStyle

private const val NO_OPEN_MESSAGE = -1
private const val VOLUME_MAXIMUM_PERCENT = 100
private const val OFFSET_LIMIT_MILLISECONDS = 200
private const val OFFSET_STEP_MILLISECONDS = 5
private val SLIDER_HEIGHT = 32.dp
private val SLIDER_TRACK_HEIGHT = 2.dp
private val SLIDER_THUMB_RADIUS = 7.dp
private val SLIDER_THUMB_HALO = 20.dp
private val SLIDER_GLOW_SPREAD = 6.dp
private const val SLIDER_GLOW_ALPHA = 0.6f
private val DOT_SIZE = 7.dp
private val DOT_BLOOM_SPREAD = 8.dp
private const val DOT_BLOOM_ALPHA = 0.6f

@Composable
fun MessagesPanel(state: MenuState) {
    var openMessageId by remember { mutableIntStateOf(NO_OPEN_MESSAGE) }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        for (message in state.messages) {
            MessageCard(message, isOpen = openMessageId == message.id, onClick = {
                state.markMessageRead(message.id)
                openMessageId = toggledMessageId(openMessageId, message.id)
            })
        }
    }
}

private fun toggledMessageId(openMessageId: Int, clickedId: Int): Int {
    if (openMessageId == clickedId) {
        return NO_OPEN_MESSAGE
    }
    return clickedId
}

@Composable
private fun MessageCard(message: MenuMessage, isOpen: Boolean, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .shapeAccents(SynapseColors.hairline)
            .glassPanel(fill = messageFill(isOpen))
            .plainClickable(onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            ReadDot(message.isRead)
            CapsLabel(message.from)
        }
        MenuText(message.subject, textStyle(SynapseColors.textPrimary, 16f))
        MessageBody(message.body, isOpen)
    }
}

@Composable
private fun MessageBody(body: String, isOpen: Boolean) {
    if (!isOpen) {
        return
    }
    BasicText(body, style = textStyle(SynapseColors.textSecondary, 14f).copy(lineHeight = 21.sp))
}

private fun messageFill(isOpen: Boolean): Color {
    if (isOpen) {
        return SynapseColors.glassFillDense
    }
    return SynapseColors.glassFill
}

/** Unread messages carry a lit dot; read ones a dim one. */
@Composable
private fun ReadDot(isRead: Boolean) {
    if (isRead) {
        Box(Modifier.size(DOT_SIZE).background(SynapseColors.hairlineStrong, CircleShape))
        return
    }
    Box(
        Modifier
            .size(DOT_SIZE)
            .bloom(SynapseColors.highlight.copy(alpha = DOT_BLOOM_ALPHA), DOT_BLOOM_SPREAD, cornerRadius = DOT_SIZE / 2)
            .background(SynapseColors.highlightCore, CircleShape),
    )
}

@Composable
fun StatsPanel(state: MenuState) {
    val profile = PLACEHOLDER_PROFILE
    Column {
        StatRow("Tracks in library", state.songs.size.toString())
        StatRow("Plays this session", state.playCount.toString())
        StatRow("Best score", formatScore(state.selectedSong.bestScore))
        StatRow("Rating", formatTwoDecimals(profile.rating))
        StatRow("Fragments", formatCount(profile.fragments.toLong()))
        StatRow("Memories", formatCount(profile.memories.toLong()))
        BasicText(
            text = "Progression numbers are placeholders. Only the library and play counts are measured.",
            modifier = Modifier.padding(top = 20.dp),
            style = textStyle(SynapseColors.textTertiary, 12f).copy(lineHeight = 18.sp),
        )
    }
}

@Composable
private fun StatRow(label: String, value: String) {
    Column {
        Row(Modifier.fillMaxWidth().padding(vertical = 14.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            CapsLabel(label, color = SynapseColors.textSecondary)
            MenuText(value, titleStyle(SynapseColors.textPrimary, 20f))
        }
        Box(Modifier.fillMaxWidth().height(HAIRLINE_WIDTH).background(SynapseColors.hairline))
    }
}

@Composable
fun SettingsPanel(settings: MenuSettings, actions: MenuActions, onShowCredits: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(32.dp)) {
        SettingSlider(
            label = "Master volume",
            valueText = "${settings.volumePercent}%",
            hint = "Applies to the next track you start.",
        ) {
            MenuSlider(settings.volumePercent, 0, VOLUME_MAXIMUM_PERCENT, 1, settings::changeVolumePercent)
        }
        SettingSlider(
            label = "Audio offset",
            valueText = "${settings.offsetMilliseconds} ms",
            hint = "Raise it if you consistently hit late. Applied on top of the measured hardware latency.",
        ) {
            MenuSlider(
                settings.offsetMilliseconds,
                -OFFSET_LIMIT_MILLISECONDS,
                OFFSET_LIMIT_MILLISECONDS,
                OFFSET_STEP_MILLISECONDS,
                settings::changeOffsetMilliseconds,
            )
        }
        MusicCredits(onShowCredits)
        DebugCharts(actions)
    }
}

@Composable
private fun MusicCredits(onShowCredits: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        CapsLabel("Music")
        PanelButton("Credits", onShowCredits)
        BasicText("Artists, licences and sources of the bundled songs.", style = textStyle(SynapseColors.textTertiary, 12f).copy(lineHeight = 18.sp))
    }
}

@Composable
private fun SettingSlider(label: String, valueText: String, hint: String, slider: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Bottom) {
            CapsLabel(label, color = SynapseColors.textSecondary)
            MenuText(valueText, titleStyle(SynapseColors.highlightCore, 18f))
        }
        slider()
        BasicText(hint, style = textStyle(SynapseColors.textTertiary, 12f).copy(lineHeight = 18.sp))
    }
}

/** Silent hand-written and generated test charts, for checking the playfield without a track. */
@Composable
private fun DebugCharts(actions: MenuActions) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        CapsLabel("Debug charts")
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            PanelButton("Showcase", actions.playShowcase)
            PanelButton("Test chart", actions.playTestChart)
        }
    }
}

@Composable
private fun PanelButton(label: String, onClick: () -> Unit) {
    GlowButton(onClick = onClick, contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp)) {
        MenuText(label.uppercase(), labelStyle(SynapseColors.textSecondary, 12f))
    }
}

/** A horizontal slider over whole numbers; a tap jumps to the position and a drag follows the finger. */
@Composable
fun MenuSlider(value: Int, minimum: Int, maximum: Int, step: Int, onValueChange: (Int) -> Unit) {
    val currentOnValueChange by rememberUpdatedState(onValueChange)
    val fraction = sliderFraction(value, minimum, maximum)

    Canvas(
        Modifier
            .fillMaxWidth()
            .height(SLIDER_HEIGHT)
            .pointerInput(minimum, maximum, step) {
                awaitEachGesture { followPointer(size.width.toFloat(), minimum, maximum, step) { currentOnValueChange(it) } }
            },
    ) {
        drawSlider(fraction)
    }
}

private suspend fun AwaitPointerEventScope.followPointer(
    widthPixels: Float,
    minimum: Int,
    maximum: Int,
    step: Int,
    onValueChange: (Int) -> Unit,
) {
    val down = awaitFirstDown()
    onValueChange(sliderValueAt(down.position.x, widthPixels, minimum, maximum, step))
    drag(down.id) { change ->
        onValueChange(sliderValueAt(change.position.x, widthPixels, minimum, maximum, step))
        change.consume()
    }
}

private fun DrawScope.drawSlider(fraction: Float) {
    val trackHeight = SLIDER_TRACK_HEIGHT.toPx()
    val trackTop = (size.height - trackHeight) / 2
    val filledWidth = size.width * fraction
    drawRect(SynapseColors.hairlineStrong, Offset(0f, trackTop), Size(size.width, trackHeight))
    drawHaloRect(SynapseColors.highlight.copy(alpha = SLIDER_GLOW_ALPHA), Offset(0f, trackTop), Size(filledWidth, trackHeight), SLIDER_GLOW_SPREAD.toPx())
    drawRect(SynapseColors.highlightCore, Offset(0f, trackTop), Size(filledWidth, trackHeight))
    drawThumb(Offset(filledWidth.coerceIn(0f, size.width), size.height / 2))
}

/** A bright disc inside a soft radial halo. */
private fun DrawScope.drawThumb(center: Offset) {
    val haloRadius = SLIDER_THUMB_HALO.toPx()
    val halo = Brush.radialGradient(
        listOf(SynapseColors.highlight.copy(alpha = SLIDER_GLOW_ALPHA), SynapseColors.highlight.copy(alpha = 0f)),
        center = center,
        radius = haloRadius,
    )
    drawCircle(halo, haloRadius, center)
    drawCircle(SynapseColors.highlightCore, SLIDER_THUMB_RADIUS.toPx(), center)
}
