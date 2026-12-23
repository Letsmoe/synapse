package com.letsmoe.synapse.ui.menu

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import com.letsmoe.synapse.game.formatCount
import com.letsmoe.synapse.resources.Res
import com.letsmoe.synapse.resources.avatar
import com.letsmoe.synapse.resources.icon_chart_bar
import com.letsmoe.synapse.resources.icon_envelope
import com.letsmoe.synapse.resources.icon_gear
import com.letsmoe.synapse.resources.icon_upload
import com.letsmoe.synapse.ui.design.GlowButton
import com.letsmoe.synapse.ui.design.SynapseColors
import com.letsmoe.synapse.ui.design.bloom
import com.letsmoe.synapse.ui.design.frameShape
import com.letsmoe.synapse.ui.design.glassPanel
import com.letsmoe.synapse.ui.design.labelStyle
import com.letsmoe.synapse.ui.design.textStyle
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource

private val RATING_BAR_WIDTH = 88.dp
private val RATING_BAR_HEIGHT = 2.dp
private val RATING_BLOOM_SPREAD = 6.dp
private val UNREAD_BADGE_SIZE = 16.dp
private val UNREAD_BLOOM_SPREAD = 8.dp
private val AVATAR_SIZE = 40.dp
private const val UNREAD_BLOOM_ALPHA = 0.6f
private const val RATING_BLOOM_ALPHA = 0.5f

/** Upload, account summary and the panel buttons, right aligned above the carousel. */
@Composable
fun MenuTopBar(state: MenuState, actions: MenuActions, sizes: MenuSizes, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(20.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically) {
        UploadButton(actions.pickTrack, sizes)
        PlayerSummary(PLACEHOLDER_PROFILE)
        Box(Modifier.width(1.dp).height(32.dp).background(SynapseColors.hairline))
        PanelButtons(state, sizes)
    }
}

@Composable
private fun UploadButton(onClick: () -> Unit, sizes: MenuSizes) {
    GlowButton(onClick, Modifier.height(sizes.iconButton), contentPadding = PaddingValues(horizontal = 18.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            MenuIcon(Res.drawable.icon_upload, SynapseColors.textSecondary, 18.dp)
            MenuText("UPLOAD", labelStyle(SynapseColors.textSecondary, 12f))
        }
    }
}

@Composable
private fun IconButton(icon: DrawableResource, onClick: () -> Unit, sizes: MenuSizes) {
    GlowButton(onClick, Modifier.size(sizes.iconButton), contentPadding = PaddingValues(0.dp)) {
        MenuIcon(icon, SynapseColors.textSecondary, 20.dp)
    }
}

@Composable
private fun PlayerSummary(profile: PlayerProfile) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Avatar()
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            MenuText(profile.username, textStyle(SynapseColors.textPrimary, 15f, trackingEm = 0.04f))
            RatingLine(profile)
        }
    }
}

@Composable
private fun Avatar() {
    Image(
        painter = painterResource(Res.drawable.avatar),
        contentDescription = "avatar",
        modifier = Modifier.size(AVATAR_SIZE).glassPanel(shape = frameShape(), edge = SynapseColors.hairlineStrong),
        alignment = Alignment.TopCenter,
        contentScale = ContentScale.Crop,
    )
}

@Composable
private fun RatingLine(profile: PlayerProfile) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        CapsLabel("Rating")
        MenuText(formatTwoDecimals(profile.rating), textStyle(SynapseColors.highlightCore, 13f))
        RatingBar(profile.ratingFraction)
        val current = formatCount(profile.ratingCurrent.toLong())
        val maximum = formatCount(profile.ratingMax.toLong())
        MenuText("$current / $maximum", textStyle(SynapseColors.textTertiary, 11f))
    }
}

@Composable
private fun RatingBar(fraction: Float) {
    Box(Modifier.width(RATING_BAR_WIDTH).height(RATING_BAR_HEIGHT).background(SynapseColors.hairline)) {
        Box(
            Modifier
                .fillMaxHeight()
                .width(RATING_BAR_WIDTH * fraction)
                .bloom(SynapseColors.highlight.copy(alpha = RATING_BLOOM_ALPHA), RATING_BLOOM_SPREAD, cornerRadius = 1.dp)
                .background(SynapseColors.highlightCore),
        )
    }
}

@Composable
private fun PanelButtons(state: MenuState, sizes: MenuSizes) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        Box {
            IconButton(Res.drawable.icon_envelope, { state.showPanel(MenuPanelId.Messages) }, sizes)
            UnreadBadge(state.unreadCount, Modifier.align(Alignment.TopEnd).offset(5.dp, (-5).dp))
        }
        IconButton(Res.drawable.icon_chart_bar, { state.showPanel(MenuPanelId.Stats) }, sizes)
        IconButton(Res.drawable.icon_gear, { state.showPanel(MenuPanelId.Settings) }, sizes)
    }
}

/** A small lit disc carrying the unread count. */
@Composable
private fun UnreadBadge(count: Int, modifier: Modifier) {
    if (count == 0) {
        return
    }
    Box(
        modifier = modifier
            .size(UNREAD_BADGE_SIZE)
            .bloom(SynapseColors.highlight.copy(alpha = UNREAD_BLOOM_ALPHA), UNREAD_BLOOM_SPREAD, cornerRadius = UNREAD_BADGE_SIZE / 2)
            .background(SynapseColors.highlightCore, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        MenuText(count.toString(), textStyle(SynapseColors.textOnAccent, 10f))
    }
}
