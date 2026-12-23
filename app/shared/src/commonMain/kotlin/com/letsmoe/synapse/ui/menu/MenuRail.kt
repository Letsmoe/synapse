package com.letsmoe.synapse.ui.menu

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import com.letsmoe.synapse.resources.Res
import com.letsmoe.synapse.resources.icon_diamond
import com.letsmoe.synapse.resources.icon_lock
import com.letsmoe.synapse.resources.icon_metronome
import com.letsmoe.synapse.resources.icon_sparkle
import com.letsmoe.synapse.resources.icon_stack
import com.letsmoe.synapse.resources.logo
import com.letsmoe.synapse.ui.design.SynapseColors
import com.letsmoe.synapse.ui.design.bloom
import com.letsmoe.synapse.ui.design.frameShape
import com.letsmoe.synapse.ui.design.glowShape
import com.letsmoe.synapse.ui.design.labelStyle
import com.letsmoe.synapse.ui.design.textStyle
import com.letsmoe.synapse.ui.design.titleStyle
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource

private val RAIL_WIDTH = 220.dp
private val NAV_ITEM_HEIGHT = 56.dp
private val INDICATOR_WIDTH = 2.dp
private val INDICATOR_BLOOM_SPREAD = 14.dp
private val RECENT_COVER_SIZE = 40.dp
private const val INDICATOR_BLOOM_ALPHA = 0.8f
private const val WASH_ALPHA = 0.14f
private const val WORDMARK_ALPHA = 0.92f
private const val FADE_MILLIS = 220

/** The mode rail: wordmark, mode tabs, and recently played tracks at the bottom. */
@Composable
fun MenuRail(state: MenuState, modifier: Modifier = Modifier) {
    Column(modifier.width(RAIL_WIDTH).fillMaxHeight()) {
        Wordmark()
        NavItems(state.activeNav, state::selectNav, Modifier.padding(top = 36.dp))
        Box(Modifier.weight(1f))
        RecentlyPlayed(state)
    }
}

/** The wordmark ships as a dark mask on transparency, so it takes its colour from the kit. */
@Composable
private fun Wordmark() {
    Image(
        painter = painterResource(Res.drawable.logo),
        contentDescription = "Synapse: Rhythm Protocol",
        modifier = Modifier.fillMaxWidth().padding(end = 24.dp),
        alignment = Alignment.CenterStart,
        contentScale = ContentScale.Fit,
        colorFilter = ColorFilter.tint(SynapseColors.textPrimary.copy(alpha = WORDMARK_ALPHA)),
    )
}

@Composable
private fun NavItems(active: NavId, onSelect: (NavId) -> Unit, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (nav in NavId.entries) {
            NavItem(nav, isActive = nav == active, onClick = { onSelect(nav) })
        }
    }
}

/** A mode tab: an indicator line that glows when active, and a wash of light fading away from it. */
@Composable
private fun NavItem(nav: NavId, isActive: Boolean, onClick: () -> Unit) {
    val light by animateFloatAsState(activeLight(isActive), tween(FADE_MILLIS))
    val contentColor = navContentColor(nav, light)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(NAV_ITEM_HEIGHT)
            .background(activeWash(light), glowShape())
            .plainClickable(onClick),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Indicator(light)
        MenuIcon(navIcon(nav), contentColor, 22.dp)
        NavLabels(nav, contentColor)
    }
}

@Composable
private fun Indicator(light: Float) {
    Box(
        Modifier
            .width(INDICATOR_WIDTH)
            .fillMaxHeight()
            .padding(vertical = 12.dp)
            .bloom(SynapseColors.highlight.copy(alpha = INDICATOR_BLOOM_ALPHA * light), INDICATOR_BLOOM_SPREAD, cornerRadius = 1.dp)
            .background(lerp(SynapseColors.hairline, SynapseColors.highlightCore, light)),
    )
}

@Composable
private fun NavLabels(nav: NavId, contentColor: Color) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        MenuText(nav.label.uppercase(), labelStyle(contentColor, 16f))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            LockedMark(nav)
            CapsLabel(nav.subLabel)
        }
    }
}

@Composable
private fun LockedMark(nav: NavId) {
    if (!nav.isLocked) {
        return
    }
    MenuIcon(Res.drawable.icon_lock, SynapseColors.textTertiary, 10.dp)
}

private fun activeLight(isActive: Boolean): Float {
    if (isActive) {
        return 1f
    }
    return 0f
}

private fun activeWash(light: Float): Brush {
    return Brush.horizontalGradient(listOf(SynapseColors.highlight.copy(alpha = WASH_ALPHA * light), Color.Transparent))
}

private fun navContentColor(nav: NavId, light: Float): Color {
    if (nav.isLocked) {
        return SynapseColors.textTertiary
    }
    return lerp(SynapseColors.textSecondary, SynapseColors.textPrimary, light)
}

private fun navIcon(nav: NavId): DrawableResource {
    return when (nav) {
        NavId.Solo -> Res.drawable.icon_diamond
        NavId.Practice -> Res.drawable.icon_metronome
        NavId.Course -> Res.drawable.icon_stack
        NavId.Event -> Res.drawable.icon_sparkle
    }
}

@Composable
private fun RecentlyPlayed(state: MenuState) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        CapsLabel("Recently Played")
        RecentTracks(state)
    }
}

@Composable
private fun RecentTracks(state: MenuState) {
    if (state.recentIndexes.isEmpty()) {
        MenuText("No plays yet", textStyle(SynapseColors.textTertiary, 13f))
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        for (songIndex in state.recentIndexes) {
            RecentTrackRow(state.songs[songIndex], onClick = { state.selectSong(songIndex) })
        }
    }
}

@Composable
private fun RecentTrackRow(song: LibrarySong, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().plainClickable(onClick),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SongCoverImage(song.cover, Modifier.size(RECENT_COVER_SIZE).clip(frameShape(4.dp)))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            MenuText(song.title, titleStyle(SynapseColors.textPrimary, 14f))
            MenuText(song.artist.uppercase(), labelStyle(SynapseColors.textTertiary, 10f))
        }
    }
}
