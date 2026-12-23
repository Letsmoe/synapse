package com.letsmoe.synapse.ui.menu

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.letsmoe.synapse.resources.Res
import com.letsmoe.synapse.resources.cover_placeholder
import com.letsmoe.synapse.ui.design.LIT_STROKE_WIDTH
import com.letsmoe.synapse.ui.design.SynapseColors
import com.letsmoe.synapse.ui.design.bloom
import com.letsmoe.synapse.ui.design.frameShape
import com.letsmoe.synapse.ui.design.glassPanel
import com.letsmoe.synapse.ui.design.labelStyle
import com.letsmoe.synapse.ui.design.textStyle
import com.letsmoe.synapse.ui.design.titleStyle
import org.jetbrains.compose.resources.painterResource
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sign

private const val EDGE_RESISTANCE = 0.35
private const val PRESSED_SCALE = 0.96f
private const val VISIBLE_DISTANCE = 4.0
private const val SPRING_DAMPING = 0.75f
private const val SPRING_STIFFNESS = 220f
private const val FOCUS_BLOOM_ALPHA = 0.7f
private const val CARD_SHADE_ALPHA = 0.55f
private const val NAME_SHADE_ALPHA = 0.85f
private val FOCUS_BLOOM_SPREAD = 44.dp
private val STAGE_BLOOM_ROOM = 24.dp
private val CARD_SHADE_HEIGHT = 56.dp
private val BADGE_SIZE = 28.dp

/** Continuous carousel position in song indexes; a drag follows the finger, a release springs to the selection. */
private class CarouselMotion(initialIndex: Int) {
    private val settled = Animatable(initialIndex.toFloat())
    private var dragPosition by mutableFloatStateOf(initialIndex.toFloat())
    private var unresistedPosition = initialIndex.toDouble()
    var isDragging by mutableStateOf(false)
        private set

    val current: Double
        get() {
            if (isDragging) {
                return dragPosition.toDouble()
            }
            return settled.value.toDouble()
        }

    fun beginDrag() {
        unresistedPosition = current
        dragPosition = settled.value
        isDragging = true
    }

    /** Moves the position by a finger travel of [deltaPixels]; returns the song index now nearest. */
    fun dragBy(deltaPixels: Float, pixelsPerStep: Double, lastIndex: Int): Int {
        unresistedPosition -= deltaPixels / pixelsPerStep
        dragPosition = withEdgeResistance(unresistedPosition, lastIndex, EDGE_RESISTANCE).toFloat()
        return unresistedPosition.roundToInt().coerceIn(0, lastIndex)
    }

    suspend fun endDrag() {
        settled.snapTo(dragPosition)
        isDragging = false
    }

    suspend fun settleOn(index: Int) {
        settled.animateTo(index.toFloat(), spring(SPRING_DAMPING, SPRING_STIFFNESS))
    }
}

@Composable
fun SongCarousel(
    songs: List<LibrarySong>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        CarouselStage(songs, selectedIndex, onSelect, Modifier.weight(1f).fillMaxWidth())
        SelectedSongTitle(songs[selectedIndex])
    }
}

@Composable
private fun CarouselStage(
    songs: List<LibrarySong>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier,
) {
    val density = LocalDensity.current.density
    val motion = remember { CarouselMotion(selectedIndex) }
    var stageSize by remember { mutableStateOf(IntSize.Zero) }
    val metrics = metricsForStage(stageSize.width / density.toDouble(), stageSize.height / density.toDouble())

    LaunchedEffect(selectedIndex, motion.isDragging) {
        if (!motion.isDragging) {
            motion.settleOn(selectedIndex)
        }
    }
    val dragState = rememberDraggableState { deltaPixels ->
        onSelect(motion.dragBy(deltaPixels, metrics.stepToAdjacent * density, songs.lastIndex))
    }

    Box(
        modifier = modifier
            .clipToBounds()
            .padding(vertical = STAGE_BLOOM_ROOM)
            .onSizeChanged { size -> stageSize = size }
            .draggable(
                state = dragState,
                orientation = Orientation.Horizontal,
                onDragStarted = { motion.beginDrag() },
                onDragStopped = { motion.endDrag() },
            ),
        contentAlignment = Alignment.Center,
    ) {
        val visibleIndexes by remember(songs.size) { derivedStateOf { visibleIndexesAround(motion.current, songs.lastIndex) } }
        for (index in visibleIndexes) {
            val appearance = { cardAppearance(index, motion.current, selectedIndex, metrics) }
            CarouselCard(songs[index], index, appearance, metrics, onTap = { onSelect(selectedIndex + (index - selectedIndex).sign) })
        }
    }
}

/** Indexes of the cards close enough to [position] to be drawn. */
private fun visibleIndexesAround(position: Double, lastIndex: Int): IntRange {
    val first = ceil(position - VISIBLE_DISTANCE).toInt().coerceAtLeast(0)
    val last = floor(position + VISIBLE_DISTANCE).toInt().coerceAtMost(lastIndex)
    return first..last
}

/**
 * A card whose [appearance] follows the carousel position. It is read while drawing, so the
 * position animating does not recompose the card; only its stacking and tappability, which change
 * in steps, recompose it.
 */
@Composable
private fun CarouselCard(
    song: LibrarySong,
    index: Int,
    appearance: () -> CardAppearance,
    metrics: CarouselMetrics,
    onTap: () -> Unit,
) {
    val density = LocalDensity.current.density
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val pressScale by animateFloatAsState(pressScaleFor(isPressed))
    val zIndex by remember(appearance) { derivedStateOf { appearance().zIndex } }
    val isTappable by remember(appearance) { derivedStateOf { appearance().isTappable } }

    Box(
        modifier = Modifier
            .size(metrics.centerSize.dp)
            .zIndex(zIndex.toFloat())
            .graphicsLayer {
                val current = appearance()
                translationX = (current.shift * density).toFloat()
                scaleX = current.scale.toFloat()
                scaleY = current.scale.toFloat()
                alpha = current.opacity.toFloat()
                compositingStrategy = CompositingStrategy.ModulateAlpha
            }
            .clickable(interactionSource = interactionSource, indication = null, enabled = isTappable, onClick = onTap),
    ) {
        CardBody(song, index, appearance, Modifier.graphicsLayer { scaleX = pressScale; scaleY = pressScale })
    }
}

private fun pressScaleFor(isPressed: Boolean): Float {
    if (isPressed) {
        return PRESSED_SCALE
    }
    return 1f
}

@Composable
private fun CardBody(song: LibrarySong, index: Int, appearance: () -> CardAppearance, modifier: Modifier) {
    val focus = { appearance().focus.toFloat() }
    Box(
        modifier
            .fillMaxSize()
            .bloom(SynapseColors.highlight.copy(alpha = FOCUS_BLOOM_ALPHA), FOCUS_BLOOM_SPREAD, strength = focus)
            .glassPanel(shape = frameShape(), fill = SynapseColors.surface, edge = SynapseColors.hairlineStrong),
    ) {
        SongCoverImage(song.cover, Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().drawBehind { drawRect(SynapseColors.background.copy(alpha = appearance().dim.toFloat())) })
        Box(Modifier.fillMaxWidth().height(CARD_SHADE_HEIGHT).background(topShade()))
        IndexMark(index, Modifier.align(Alignment.TopStart))
        BadgeMark(song.badge, Modifier.align(Alignment.TopEnd).padding(10.dp))
        NamePlate(song, { appearance().label.toFloat() }, Modifier.align(Alignment.BottomStart))
        LitEdge(focus)
    }
}

/** The accent frame of the centre card, laid over its hairline and faded in with [strength]. */
@Composable
private fun LitEdge(strength: () -> Float) {
    Box(
        Modifier
            .fillMaxSize()
            .graphicsLayer {
                alpha = strength()
                compositingStrategy = CompositingStrategy.ModulateAlpha
            }
            .border(LIT_STROKE_WIDTH, SynapseColors.highlightCore, frameShape()),
    )
}

private fun topShade(): Brush {
    return Brush.verticalGradient(listOf(SynapseColors.background.copy(alpha = CARD_SHADE_ALPHA), SynapseColors.background.copy(alpha = 0f)))
}

private fun bottomShade(): Brush {
    return Brush.verticalGradient(listOf(SynapseColors.background.copy(alpha = 0f), SynapseColors.background.copy(alpha = NAME_SHADE_ALPHA)))
}

@Composable
private fun IndexMark(index: Int, modifier: Modifier) {
    MenuText(formatCardIndex(index), labelStyle(SynapseColors.textSecondary, 12f), modifier.padding(horizontal = 14.dp, vertical = 12.dp))
}

/** The grade letter, framed by a hairline square. */
@Composable
fun BadgeMark(badge: String, modifier: Modifier = Modifier) {
    Box(
        modifier
            .size(BADGE_SIZE)
            .glassPanel(shape = frameShape(4.dp), edge = SynapseColors.hairlineStrong),
        contentAlignment = Alignment.Center,
    ) {
        MenuText(badge, textStyle(SynapseColors.textPrimary, 13f, FontWeight.Normal))
    }
}

@Composable
private fun NamePlate(song: LibrarySong, strength: () -> Float, modifier: Modifier) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer { alpha = strength() }
            .background(bottomShade())
            .padding(start = 16.dp, end = 16.dp, top = 36.dp, bottom = 14.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        MenuText(song.title, titleStyle(SynapseColors.textPrimary, 18f))
        MenuText(song.artist.uppercase(), labelStyle(SynapseColors.textSecondary, 11f))
    }
}

/** The selected song's name, set large and light under the stage. */
@Composable
private fun SelectedSongTitle(song: LibrarySong) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        MenuText(song.title, titleStyle(SynapseColors.textPrimary, 34f))
        MenuText(song.artist.uppercase(), labelStyle(SynapseColors.textSecondary, 12f))
    }
}

/** A song's embedded artwork, or the bundled placeholder. */
@Composable
fun SongCoverImage(cover: ImageBitmap?, modifier: Modifier = Modifier) {
    if (cover == null) {
        Image(painterResource(Res.drawable.cover_placeholder), null, modifier, contentScale = ContentScale.Crop)
        return
    }
    Image(cover, null, modifier, contentScale = ContentScale.Crop)
}
