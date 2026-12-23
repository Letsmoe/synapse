package com.letsmoe.synapse.ui.menu

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import com.letsmoe.synapse.resources.Res
import com.letsmoe.synapse.resources.icon_close
import com.letsmoe.synapse.ui.design.GlowButton
import com.letsmoe.synapse.ui.design.HAIRLINE_WIDTH
import com.letsmoe.synapse.ui.design.SynapseColors
import com.letsmoe.synapse.ui.design.bloom
import com.letsmoe.synapse.ui.design.titleStyle

private val PANEL_WIDTH = 420.dp
private const val SCRIM_ALPHA = 0.65f
private const val EDGE_BLOOM_ALPHA = 0.35f
private val EDGE_BLOOM_SPREAD = 18.dp
private const val SCRIM_MILLIS = 180
private const val PANEL_MILLIS = 280

/** Remembers the last non-null value, so an exit animation can keep drawing what was just closed. */
private class LastValue<T : Any>(var value: T?)

@Composable
private fun <T : Any> rememberLastNonNull(current: T?): T? {
    val holder = remember { LastValue<T>(null) }
    if (current != null) {
        holder.value = current
    }
    return holder.value
}

/** The side panel layer over the menu: a scrim that closes it, and the panel that slides in. */
@Composable
fun MenuPanelHost(state: MenuState, settings: MenuSettings, actions: MenuActions) {
    val openPanel = state.openPanel
    val shownPanel = rememberLastNonNull(openPanel)
    NavigationBackHandler(
        state = rememberNavigationEventState(NavigationEventInfo.None),
        isBackEnabled = openPanel != null,
        onBackCompleted = { state.showPanel(null) },
    )
    AnimatedVisibility(visible = openPanel != null, enter = fadeIn(tween(SCRIM_MILLIS)), exit = fadeOut(tween(SCRIM_MILLIS))) {
        Scrim(onClose = { state.showPanel(null) })
    }
    AnimatedVisibility(
        visible = openPanel != null,
        enter = slideInHorizontally(tween(PANEL_MILLIS)) { fullWidth -> fullWidth },
        exit = slideOutHorizontally(tween(PANEL_MILLIS)) { fullWidth -> fullWidth },
    ) {
        if (shownPanel != null) {
            PanelSurface(shownPanel, state, settings, actions)
        }
    }
}

@Composable
private fun Scrim(onClose: () -> Unit) {
    Box(Modifier.fillMaxSize().background(SynapseColors.background.copy(alpha = SCRIM_ALPHA)).plainClickable(onClose))
}

@Composable
private fun PanelSurface(panel: MenuPanelId, state: MenuState, settings: MenuSettings, actions: MenuActions) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.CenterEnd) {
        Row(Modifier.width(PANEL_WIDTH).fillMaxHeight().plainClickable {}) {
            PanelEdge()
            Column(Modifier.fillMaxSize().background(SynapseColors.glassFillDense)) {
                PanelHeader(panel.title, panelSubtitle(panel, state), onClose = { state.showPanel(null) })
                PanelContent(panel, state, settings, actions)
            }
        }
    }
}

/** A lit seam down the panel's open side. */
@Composable
private fun PanelEdge() {
    Box(
        Modifier
            .width(HAIRLINE_WIDTH)
            .fillMaxHeight()
            .bloom(SynapseColors.highlight.copy(alpha = EDGE_BLOOM_ALPHA), EDGE_BLOOM_SPREAD, cornerRadius = 0.dp)
            .background(SynapseColors.hairlineStrong),
    )
}

private fun panelSubtitle(panel: MenuPanelId, state: MenuState): String {
    return when (panel) {
        MenuPanelId.Messages -> "${state.unreadCount} unread"
        MenuPanelId.Stats -> "This session"
        MenuPanelId.Settings -> "Audio"
        MenuPanelId.Credits -> "${state.songCredits.size} bundled songs"
    }
}

@Composable
private fun PanelHeader(title: String, subtitle: String, onClose: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 28.dp, vertical = 24.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            MenuText(title, titleStyle(SynapseColors.textPrimary, 28f))
            CapsLabel(subtitle)
        }
        GlowButton(onClick = onClose, modifier = Modifier.size(40.dp), contentPadding = PaddingValues(0.dp)) {
            MenuIcon(Res.drawable.icon_close, SynapseColors.textSecondary, 14.dp)
        }
    }
    Box(Modifier.padding(horizontal = 28.dp).fillMaxWidth().height(HAIRLINE_WIDTH).background(SynapseColors.hairline))
}

@Composable
private fun PanelContent(panel: MenuPanelId, state: MenuState, settings: MenuSettings, actions: MenuActions) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 28.dp, vertical = 24.dp)) {
        when (panel) {
            MenuPanelId.Messages -> MessagesPanel(state)
            MenuPanelId.Stats -> StatsPanel(state)
            MenuPanelId.Settings -> SettingsPanel(settings, actions, onShowCredits = { state.showPanel(MenuPanelId.Credits) })
            MenuPanelId.Credits -> CreditsPanel(state)
        }
    }
}
