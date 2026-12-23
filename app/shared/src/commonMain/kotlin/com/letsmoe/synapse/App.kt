package com.letsmoe.synapse

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.letsmoe.synapse.audio.TrackPlayback
import com.letsmoe.synapse.chart.Chart
import com.letsmoe.synapse.debug.generateTestChart
import com.letsmoe.synapse.debug.showcaseChart
import com.letsmoe.synapse.game.PlayerSettings
import com.letsmoe.synapse.game.levelForDifficulty
import com.letsmoe.synapse.song.TrackDecodeCache
import com.letsmoe.synapse.song.openPlayback
import com.letsmoe.synapse.ui.design.SynapseColors
import com.letsmoe.synapse.ui.design.labelStyle
import com.letsmoe.synapse.ui.design.titleStyle
import com.letsmoe.synapse.ui.game.DifficultyTag
import com.letsmoe.synapse.ui.game.GameScreen
import com.letsmoe.synapse.ui.menu.LibrarySong
import com.letsmoe.synapse.ui.menu.MenuActions
import com.letsmoe.synapse.ui.menu.MenuController
import com.letsmoe.synapse.ui.menu.MenuScreen
import com.letsmoe.synapse.ui.menu.MenuSettings
import com.letsmoe.synapse.ui.menu.MenuState
import com.letsmoe.synapse.ui.menu.SongPreview
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** How long the menu must rest on a song before it is decoded, so scrolling past songs does not decode each. */
private const val PREFETCH_SETTLE_MILLISECONDS = 800L

private sealed interface AppScreen {
    data object Menu : AppScreen

    class Loading(val title: String) : AppScreen

    class Playing(
        val chart: Chart,
        val playback: TrackPlayback?,
        val title: String,
        val subtitle: String,
        val cover: ImageBitmap?,
        val difficultyTag: DifficultyTag?,
    ) : AppScreen
}

@Composable
fun App(platform: AppPlatform) {
    val playerSettings = remember(platform) { PlayerSettings(platform.settingsStorage) }
    val menuSettings = remember(playerSettings) { MenuSettings(playerSettings) }
    val menuState = remember { MenuState() }
    val scope = rememberCoroutineScope()
    val decodes = remember { TrackDecodeCache(scope) }
    val controller = remember(platform) { MenuController(menuState, scope, platform, decodes) }
    val navigator = remember(playerSettings) { AppNavigator(menuState, playerSettings, scope, decodes) }
    DisposableEffect(controller) { onDispose { controller.release() } }
    DisposableEffect(decodes) { onDispose { decodes.release() } }
    LaunchedEffect(controller) { controller.loadBundledLibrary() }
    val preview = remember(platform) { SongPreview(scope, platform::openPreviewAudio, { playerSettings.volume }) }
    SelectedSongPreview(preview, navigator, menuState)
    SelectedSongPrefetch(decodes, navigator, menuState)

    val menuActions = MenuActions(
        pickTrack = platform.rememberTrackPicker(controller::importTrack),
        selectDifficulty = controller::selectDifficulty,
        startSong = navigator::startSelectedSong,
        shuffleSong = menuState::pickRandomSong,
        playShowcase = { navigator.playDebugChart("Showcase chart", ::showcaseChart) },
        playTestChart = { navigator.playDebugChart("Test chart", ::generateTestChart) },
    )
    ScreenContent(navigator, menuState, menuSettings, menuActions)
}

/** Previews the selected song while the menu is showing and the app is in the foreground. */
@Composable
private fun SelectedSongPreview(preview: SongPreview, navigator: AppNavigator, menuState: MenuState) {
    var isResumed by remember { mutableStateOf(false) }
    LifecycleResumeEffect(preview) {
        isResumed = true
        onPauseOrDispose { isResumed = false }
    }
    val previewedSong = previewedSong(navigator.screen, menuState, isResumed)
    LaunchedEffect(previewedSong?.id) { preview.show(previewedSong?.track?.source) }
    DisposableEffect(preview) { onDispose { preview.show(null) } }
}

/** Decodes the song the menu settles on, so starting it does not wait for a decode. */
@Composable
private fun SelectedSongPrefetch(decodes: TrackDecodeCache, navigator: AppNavigator, menuState: MenuState) {
    val selectedSong = selectedMenuSong(navigator.screen, menuState)
    LaunchedEffect(selectedSong?.id) {
        val track = selectedSong?.track
        if (track == null) {
            return@LaunchedEffect
        }
        delay(PREFETCH_SETTLE_MILLISECONDS)
        decodes.prefetch(track)
    }
}

private fun selectedMenuSong(screen: AppScreen, menuState: MenuState): LibrarySong? {
    if (screen !is AppScreen.Menu || menuState.songs.isEmpty()) {
        return null
    }
    return menuState.selectedSong
}

private fun previewedSong(screen: AppScreen, menuState: MenuState, isResumed: Boolean): LibrarySong? {
    if (!isResumed || screen !is AppScreen.Menu || menuState.songs.isEmpty()) {
        return null
    }
    return menuState.selectedSong
}

@Composable
private fun ScreenContent(navigator: AppNavigator, menuState: MenuState, menuSettings: MenuSettings, menuActions: MenuActions) {
    when (val screen = navigator.screen) {
        is AppScreen.Menu -> MenuScreen(menuState, menuSettings, menuActions)
        is AppScreen.Loading -> LoadingScreen(screen.title)
        is AppScreen.Playing -> PlayingScreen(screen, onExit = navigator::exitGame)
    }
}

/** Releases the playback only after [GameScreen] has left composition, since the game session stops it on dispose. */
@Composable
private fun PlayingScreen(playing: AppScreen.Playing, onExit: () -> Unit) {
    DisposableEffect(playing) { onDispose { playing.playback?.release() } }
    GameScreen(
        chart = playing.chart,
        playback = playing.playback,
        onExit = onExit,
        title = playing.title,
        subtitle = playing.subtitle,
        cover = playing.cover,
        difficultyTag = playing.difficultyTag,
    )
}

/** Moves between the menu, the loading screen and a running game. */
private class AppNavigator(
    private val menuState: MenuState,
    private val playerSettings: PlayerSettings,
    private val scope: CoroutineScope,
    private val decodes: TrackDecodeCache,
) {
    var screen by mutableStateOf<AppScreen>(AppScreen.Menu)
        private set

    fun startSelectedSong() {
        val song = menuState.selectedSong
        if (!menuState.canStart || song.track == null || song.chart == null) {
            return
        }
        screen = AppScreen.Loading(song.title)
        scope.launch { screen = openSong(song) }
    }

    fun playDebugChart(title: String, makeChart: () -> Chart) {
        menuState.showPanel(null)
        screen = AppScreen.Loading(title)
        scope.launch {
            val chart = withContext(Dispatchers.Default) { makeChart() }
            screen = AppScreen.Playing(chart, null, title, "No audio", null, null)
        }
    }

    fun exitGame() {
        screen = AppScreen.Menu
    }

    private suspend fun openSong(song: LibrarySong): AppScreen {
        try {
            val playback = openPlayback(song.track!!, playerSettings, decodes)
            menuState.recordPlay()
            val difficultyTag = DifficultyTag(song.difficulty, levelForDifficulty(song.difficulty, song.chart))
            return AppScreen.Playing(song.chart!!, playback, song.title, song.artist, song.cover, difficultyTag)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (failure: Exception) {
            menuState.errorNotice = "Could not start ${song.title}: ${failure.message}"
            return AppScreen.Menu
        }
    }
}

@Composable
private fun LoadingScreen(title: String) {
    Column(
        modifier = Modifier.fillMaxSize().background(SynapseColors.background),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        BasicText(text = "LOADING", style = labelStyle(SynapseColors.textTertiary, 12f))
        BasicText(
            text = title,
            modifier = Modifier.padding(top = 14.dp),
            style = titleStyle(SynapseColors.textPrimary, 30f),
        )
    }
}
