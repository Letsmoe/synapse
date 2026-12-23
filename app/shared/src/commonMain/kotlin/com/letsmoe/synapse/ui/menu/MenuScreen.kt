package com.letsmoe.synapse.ui.menu

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.letsmoe.synapse.chart.Difficulty
import com.letsmoe.synapse.ui.design.SynapseColors

private val MAX_INFO_WIDTH = 720.dp

/** What the menu can ask of the app; each is a side effect the menu itself does not own. */
class MenuActions(
    val pickTrack: () -> Unit,
    val selectDifficulty: (Difficulty) -> Unit,
    val startSong: () -> Unit,
    val shuffleSong: () -> Unit,
    val playShowcase: () -> Unit,
    val playTestChart: () -> Unit,
)

@Composable
fun MenuScreen(state: MenuState, settings: MenuSettings, actions: MenuActions) {
    BoxWithConstraints(Modifier.fillMaxSize().background(SynapseColors.background)) {
        val sizes = menuSizesFor(maxHeight)
        CoverBackdrop(state.selectedSong.cover)
        Row(Modifier.fillMaxSize().padding(horizontal = 32.dp, vertical = 24.dp), horizontalArrangement = Arrangement.spacedBy(32.dp)) {
            MenuRail(state)
            MainColumn(state, actions, sizes, Modifier.weight(1f))
        }
        MenuPanelHost(state, settings, actions)
    }
}

/** The carousel column. The rail beside it runs the full height, so carousel and song info share one centre line. */
@Composable
private fun MainColumn(state: MenuState, actions: MenuActions, sizes: MenuSizes, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        MenuTopBar(state, actions, sizes)
        SongCarousel(state.songs, state.selectedIndex, state::selectSong, Modifier.weight(1f))
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            SongInfo(state, actions, sizes, Modifier.widthIn(max = MAX_INFO_WIDTH))
        }
    }
}
