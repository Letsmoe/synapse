package com.letsmoe.synapse.ui.game

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.ImageBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import androidx.compose.ui.text.rememberTextMeasurer
import com.letsmoe.synapse.audio.TrackPlayback
import com.letsmoe.synapse.chart.Chart
import com.letsmoe.synapse.ui.design.BlurredCover
import com.letsmoe.synapse.ui.design.SynapseColors

/** Margin kept free below the play band. */
private const val BOTTOM_PADDING = 16f

/** HUD height assumed until the HUD has been measured. */
private const val INITIAL_HUD_HEIGHT = 96f

private const val TEXT_CACHE_SIZE = 32
private const val COVER_SCRIM_ALPHA = 0.86f
private val CHIP_MARGIN = 14.dp

/**
 * The gameplay screen. With a [playback] the engine follows its audible
 * position; without one it runs on frame time. [onExit] is called from the
 * pause and results screens.
 */
@Composable
fun GameScreen(
    chart: Chart,
    playback: TrackPlayback?,
    onExit: () -> Unit,
    title: String = "",
    subtitle: String = "",
    cover: ImageBitmap? = null,
    difficultyTag: DifficultyTag? = null,
) {
    BoxWithConstraints(Modifier.fillMaxSize().background(SynapseColors.background)) {
        CoverGlow(cover)
        val widthDp = maxWidth.value
        val heightDp = maxHeight.value
        val session = remember(chart, playback, widthDp) {
            GameSession(chart, playback, PlayfieldLayout(widthDp, heightDp, INITIAL_HUD_HEIGHT, BOTTOM_PADDING))
        }
        var hudHeight by remember { mutableFloatStateOf(INITIAL_HUD_HEIGHT) }

        SideEffect { session.layout = PlayfieldLayout(widthDp, heightDp, hudHeight, BOTTOM_PADDING) }
        DisposableEffect(session) { onDispose { session.dispose() } }
        LaunchedEffect(session) { runFrameLoop(session) }
        PauseOnInterruptions(session, onExit)

        GameLayers(session, title, subtitle, difficultyTag, onExit, onHudHeightChanged = { height -> hudHeight = height })
    }
}

/** The song's artwork as a faint coloured fog far behind the playfield, so the notes stay the brightest thing on screen. */
@Composable
private fun CoverGlow(cover: ImageBitmap?) {
    if (cover == null) {
        return
    }
    BlurredCover(cover)
    Box(Modifier.fillMaxSize().background(SynapseColors.background.copy(alpha = COVER_SCRIM_ALPHA)))
}

/** Leaving the app, flipping the device or pressing back must never let the song run on unattended. */
@Composable
private fun PauseOnInterruptions(session: GameSession, onExit: () -> Unit) {
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { session.pause() }
    DisplayRotationEffect { session.pause() }
    NavigationBackHandler(
        state = rememberNavigationEventState(NavigationEventInfo.None),
        onBackCompleted = { handleBack(session, onExit) },
    )
}

private fun handleBack(session: GameSession, onExit: () -> Unit) {
    if (session.phase == GamePhase.Playing) {
        session.pause()
        return
    }
    onExit()
}

@Composable
private fun GameLayers(
    session: GameSession,
    title: String,
    subtitle: String,
    difficultyTag: DifficultyTag?,
    onExit: () -> Unit,
    onHudHeightChanged: (Float) -> Unit,
) {
    PlayfieldCanvas(session)
    GameHud(session, title, subtitle, onPause = session::pause, onHeightChanged = onHudHeightChanged)
    CornerChip(difficultyTag)
    PhaseOverlay(session, title, onExit)
}

/** Sits in the bottom-right corner over the playfield; it takes no input, so touches reach the notes beneath. */
@Composable
private fun CornerChip(difficultyTag: DifficultyTag?) {
    if (difficultyTag == null) {
        return
    }
    Box(Modifier.fillMaxSize().padding(CHIP_MARGIN), contentAlignment = Alignment.BottomEnd) {
        DifficultyChip(difficultyTag)
    }
}

@Composable
private fun PlayfieldCanvas(session: GameSession) {
    val textMeasurer = rememberTextMeasurer(TEXT_CACHE_SIZE)
    val renderer = remember(textMeasurer) { GameRenderer(textMeasurer) }

    Canvas(Modifier.fillMaxSize().gameInput(session)) {
        renderer.render(this, session)
    }
}

@Composable
private fun PhaseOverlay(session: GameSession, title: String, onExit: () -> Unit) {
    when (session.phase) {
        GamePhase.Ready -> BeginOverlay(title, onBegin = session::begin)
        GamePhase.Paused -> PauseOverlay(session::resume, session::restart, onExit)
        GamePhase.Finished -> FinishedOverlay(session, onExit)
        GamePhase.Playing -> Unit
    }
}

@Composable
private fun FinishedOverlay(session: GameSession, onExit: () -> Unit) {
    val results = session.results
    if (results == null) {
        return
    }
    ResultsOverlay(results, session::restart, onExit)
}

private suspend fun runFrameLoop(session: GameSession) {
    var previousFrameNanos = 0L
    while (true) {
        withFrameNanos { frameNanos ->
            session.advanceFrame(frameSecondsBetween(previousFrameNanos, frameNanos))
            previousFrameNanos = frameNanos
        }
    }
}
