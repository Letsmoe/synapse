package com.letsmoe.synapse.ui.menu

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.letsmoe.synapse.song.SongCredit
import com.letsmoe.synapse.ui.design.SynapseColors
import com.letsmoe.synapse.ui.design.glassPanel
import com.letsmoe.synapse.ui.design.shapeAccents
import com.letsmoe.synapse.ui.design.textStyle

/** Each bundled song's attribution, as its licence asks, with its licence and source links. */
@Composable
fun CreditsPanel(state: MenuState) {
    if (state.songCredits.isEmpty()) {
        BasicText("No songs are bundled with this build.", style = textStyle(SynapseColors.textSecondary, 14f))
        return
    }
    val uriHandler = LocalUriHandler.current
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        for (credit in state.songCredits) {
            CreditCard(credit, uriHandler)
        }
    }
}

@Composable
private fun CreditCard(credit: SongCredit, uriHandler: UriHandler) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .shapeAccents(SynapseColors.hairline)
            .glassPanel(fill = SynapseColors.glassFill)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        CapsLabel(credit.artist)
        MenuText(credit.title, textStyle(SynapseColors.textPrimary, 16f))
        BasicText(credit.attributionText, style = textStyle(SynapseColors.textSecondary, 13f).copy(lineHeight = 19.sp))
        CreditLink("Licence: ${credit.licenseName}", credit.licenseUrl, uriHandler)
        CreditLink("Source", credit.sourcePageUrl, uriHandler)
    }
}

/** A labelled address that opens in the browser when tapped. */
@Composable
private fun CreditLink(label: String, url: String, uriHandler: UriHandler) {
    Column(
        modifier = Modifier.fillMaxWidth().plainClickable { openQuietly(uriHandler, url) }.padding(vertical = 2.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        CapsLabel(label)
        BasicText(url, style = textStyle(SynapseColors.highlightCore, 12f).copy(lineHeight = 17.sp))
    }
}

/** Without a browser the address stays readable on screen, so a failure to open it is ignored. */
private fun openQuietly(uriHandler: UriHandler, url: String) {
    try {
        uriHandler.openUri(url)
    } catch (failure: IllegalArgumentException) {
        return
    }
}
