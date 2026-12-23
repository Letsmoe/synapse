package com.letsmoe.synapse.ui.menu

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import com.letsmoe.synapse.chart.Chart
import com.letsmoe.synapse.chart.Difficulty
import com.letsmoe.synapse.game.TrackStats
import com.letsmoe.synapse.game.levelForDifficulty
import com.letsmoe.synapse.game.statsForChart
import com.letsmoe.synapse.song.BundledSong
import com.letsmoe.synapse.song.SongCredit
import kotlin.random.Random

private const val RECENT_LIMIT = 4
private const val PLACEHOLDER_SONG_ID = 0

/** Everything the menu screen shows, and the rules for changing it. Side effects live in [MenuController]. */
class MenuState(private val random: Random = Random.Default) {
    var songs by mutableStateOf(listOf(placeholderSong()))
        private set
    var selectedIndex by mutableIntStateOf(0)
        private set
    var activeNav by mutableStateOf(NavId.Solo)
        private set
    var openPanel by mutableStateOf<MenuPanelId?>(null)
        private set

    /** Song indexes in play order, most recent first. */
    var recentIndexes by mutableStateOf(emptyList<Int>())
        private set
    var playCount by mutableIntStateOf(0)
        private set
    var messages by mutableStateOf(welcomeMessages())
        private set

    /** Who made the bundled songs, for the credits panel. */
    var songCredits by mutableStateOf(emptyList<SongCredit>())
        private set

    /** True while a chart is being generated; difficulty and start are unavailable meanwhile. */
    var isGenerating by mutableStateOf(false)
    var errorNotice by mutableStateOf<String?>(null)

    private var nextSongId = 1

    val selectedSong: LibrarySong
        get() = songs[selectedIndex]

    val selectedStats: TrackStats?
        get() {
            val chart = selectedSong.chart
            if (chart == null) {
                return null
            }
            return statsForChart(chart)
        }

    val unreadCount: Int
        get() = messages.count { message -> !message.isRead }

    val canStart: Boolean
        get() = selectedSong.chart != null && !isGenerating

    fun levelFor(difficulty: Difficulty): Int {
        return levelForDifficulty(difficulty, selectedSong.charts[difficulty])
    }

    fun selectSong(index: Int) {
        selectedIndex = index.coerceIn(0, songs.lastIndex)
    }

    fun selectNeighbour(direction: Int) {
        selectSong(selectedIndex + direction)
    }

    fun pickRandomSong() {
        if (songs.size < 2) {
            return
        }
        val stepsAway = random.nextInt(songs.size - 1) + 1
        selectedIndex = (selectedIndex + stepsAway) % songs.size
    }

    fun selectNav(nav: NavId) {
        if (nav.isLocked) {
            return
        }
        activeNav = nav
    }

    fun showPanel(panel: MenuPanelId?) {
        openPanel = panel
    }

    fun markMessageRead(messageId: Int) {
        messages = messages.map { message -> readCopy(message, messageId) }
    }

    fun recordPlay() {
        val withoutSelected = recentIndexes.filter { index -> index != selectedIndex }
        recentIndexes = (listOf(selectedIndex) + withoutSelected).take(RECENT_LIMIT)
        playCount += 1
    }

    fun selectDifficulty(difficulty: Difficulty) {
        replaceSong(selectedSong.id) { song -> song.copy(difficulty = difficulty) }
    }

    fun storeChart(songId: Int, difficulty: Difficulty, chart: Chart) {
        replaceSong(songId) { song -> song.copy(charts = song.charts + (difficulty to chart)) }
    }

    fun storeCover(songId: Int, cover: ImageBitmap) {
        replaceSong(songId) { song -> song.copy(cover = cover) }
    }

    /**
     * Puts the songs shipped with the app, each built by [createSong] from its new id, in front of
     * any uploads, in place of the placeholder entry. The selected and recently played songs stay the same.
     * Returns the new songs' ids, in [bundledSongs] order.
     */
    fun addBundledSongs(bundledSongs: List<BundledSong>, createSong: (songId: Int, bundled: BundledSong) -> LibrarySong): List<Int> {
        if (bundledSongs.isEmpty()) {
            return emptyList()
        }
        val selectedId = selectedSong.id
        val recentIds = recentIndexes.map { index -> songs[index].id }
        val created = bundledSongs.map { bundled -> createSong(nextSongId++, bundled) }
        songs = created + songs.filter { song -> song.id != PLACEHOLDER_SONG_ID }
        selectedIndex = indexOfSong(selectedId).coerceAtLeast(0)
        recentIndexes = recentIds.map(::indexOfSong)
        songCredits = bundledSongs.map { bundled -> bundled.credit }
        return created.map { song -> song.id }
    }

    /** Adds the song built by [createSong] from its new id, selects it, and returns the id. */
    fun addSong(createSong: (songId: Int) -> LibrarySong): Int {
        val song = createSong(nextSongId++)
        songs = songs + song
        selectedIndex = songs.lastIndex
        return song.id
    }

    private fun indexOfSong(songId: Int): Int {
        return songs.indexOfFirst { song -> song.id == songId }
    }

    private fun replaceSong(songId: Int, change: (LibrarySong) -> LibrarySong) {
        songs = songs.map { song -> changedIfMatching(song, songId, change) }
    }

    private fun changedIfMatching(song: LibrarySong, songId: Int, change: (LibrarySong) -> LibrarySong): LibrarySong {
        if (song.id != songId) {
            return song
        }
        return change(song)
    }

    private fun readCopy(message: MenuMessage, messageId: Int): MenuMessage {
        if (message.id != messageId) {
            return message
        }
        return message.copy(isRead = true)
    }

    private fun placeholderSong(): LibrarySong {
        return LibrarySong(
            id = PLACEHOLDER_SONG_ID,
            title = "Unnamed",
            artist = "Upload",
            badge = "A",
            description = "Upload an mp3 file to get started!",
            cover = null,
            track = null,
            difficulty = Difficulty.Normal,
            bestScore = 0,
            charts = emptyMap(),
        )
    }

    private fun welcomeMessages(): List<MenuMessage> {
        return listOf(
            MenuMessage(
                id = 1,
                from = "Protocol",
                subject = "Welcome to Synapse",
                body = "Every song in the library comes with charts ready to play. Pick a difficulty, then start. " +
                    "To play your own track, press Upload at the top; a chart is generated for it on device.",
                isRead = false,
            ),
            MenuMessage(
                id = 2,
                from = "Protocol",
                subject = "Calibrate your offset",
                body = "Hitting consistently late? Raise the audio offset in settings until the judgment feels centred.",
                isRead = false,
            ),
        )
    }
}
