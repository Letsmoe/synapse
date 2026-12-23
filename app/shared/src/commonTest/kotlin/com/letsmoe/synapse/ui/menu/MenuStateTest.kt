package com.letsmoe.synapse.ui.menu

import com.letsmoe.synapse.chart.Chart
import com.letsmoe.synapse.chart.ChartNote
import com.letsmoe.synapse.chart.Difficulty
import com.letsmoe.synapse.chart.NoteType
import com.letsmoe.synapse.song.BundledSong
import com.letsmoe.synapse.song.SongCredit
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private fun chartWithNotes(noteCount: Int): Chart {
    val notes = List(noteCount) { index -> ChartNote(index, NoteType.Tap, 0, 0, 0.5, emptyList()) }
    return Chart(bpm = 120.0, timeBase = 480, length = 100.0, startOffsetTime = 0.0, noteList = notes, pageList = emptyList())
}

private fun songWith(songId: Int, chart: Chart? = null): LibrarySong {
    val charts = HashMap<Difficulty, Chart>()
    if (chart != null) {
        charts[Difficulty.Normal] = chart
    }
    return LibrarySong(songId, "Song $songId", "Artist", "C", "", null, null, Difficulty.Normal, 0, charts)
}

private fun stateWithSongs(songCount: Int, random: Random = Random(1)): MenuState {
    val state = MenuState(random)
    repeat(songCount) { state.addSong { songId -> songWith(songId, chartWithNotes(10)) } }
    return state
}

private fun bundledSong(title: String): BundledSong {
    val credit = SongCredit(
        title = title,
        artist = "Artist of $title",
        album = "Album",
        genre = "Genre",
        licenseName = "CC BY 4.0",
        licenseUrl = "https://creativecommons.org/licenses/by/4.0/",
        sourcePageUrl = "https://example.org/$title",
        attributionText = "$title by Artist of $title",
        audioFile = "$title/$title.mp3",
        coverFile = "$title/cover.jpg",
    )
    return BundledSong(credit, Difficulty.entries.associateWith { chartWithNotes(20) })
}

/** Builds library entries the way the app does, minus the platform's track. */
private fun bundledEntry(songId: Int, bundled: BundledSong): LibrarySong {
    return LibrarySong(songId, bundled.credit.title, bundled.credit.artist, "C", "", null, null, Difficulty.Normal, 0, bundled.charts)
}

class MenuStateTest {
    @Test
    fun startsWithOnlyTheUnplayablePlaceholder() {
        val state = MenuState()

        assertEquals(1, state.songs.size)
        assertEquals(0, state.selectedIndex)
        assertNull(state.selectedSong.track)
        assertFalse(state.canStart)
        assertNull(state.selectedStats)
    }

    @Test
    fun addedSongIsSelectedAndGetsAFreshId() {
        val state = stateWithSongs(2)

        assertEquals(3, state.songs.size)
        assertEquals(2, state.selectedIndex)
        assertEquals(listOf(0, 1, 2), state.songs.map { song -> song.id })
    }

    @Test
    fun selectionIsClampedToTheLibrary() {
        val state = stateWithSongs(2)

        state.selectSong(-4)
        assertEquals(0, state.selectedIndex)
        state.selectSong(99)
        assertEquals(2, state.selectedIndex)
        state.selectNeighbour(1)
        assertEquals(2, state.selectedIndex)
        state.selectNeighbour(-1)
        assertEquals(1, state.selectedIndex)
    }

    @Test
    fun shuffleNeverRepeatsTheSelectedSongAndReachesTheOthers() {
        val state = stateWithSongs(3, Random(7))
        val reached = HashSet<Int>()

        repeat(60) {
            val before = state.selectedIndex
            state.pickRandomSong()
            assertTrue(state.selectedIndex != before)
            reached.add(state.selectedIndex)
        }
        assertEquals(setOf(0, 1, 2, 3), reached)
    }

    @Test
    fun shuffleDoesNothingWithASingleSong() {
        val state = MenuState()

        state.pickRandomSong()

        assertEquals(0, state.selectedIndex)
    }

    @Test
    fun recentlyPlayedKeepsMostRecentFirstWithoutDuplicatesUpToFour() {
        val state = stateWithSongs(5)

        for (index in listOf(1, 2, 3, 1, 4, 5)) {
            state.selectSong(index)
            state.recordPlay()
        }

        assertEquals(listOf(5, 4, 1, 3), state.recentIndexes)
        assertEquals(6, state.playCount)
    }

    @Test
    fun chartIsStoredPerDifficultyAndAnswersStats() {
        val state = stateWithSongs(1)
        val songId = state.selectedSong.id

        state.selectDifficulty(Difficulty.Hard)
        assertNull(state.selectedSong.chart)
        state.storeChart(songId, Difficulty.Hard, chartWithNotes(250))

        assertEquals(250, state.selectedStats?.noteCount)
        assertEquals(10, state.selectedSong.charts[Difficulty.Normal]?.noteList?.size)
    }

    @Test
    fun storedChartGoesToItsOwnSongEvenAfterTheSelectionMoved() {
        val state = stateWithSongs(2)
        val firstId = state.songs[1].id

        state.selectSong(2)
        state.storeChart(firstId, Difficulty.Easy, chartWithNotes(3))

        assertNull(state.songs[2].charts[Difficulty.Easy])
        assertEquals(3, state.songs[1].charts[Difficulty.Easy]?.noteList?.size)
    }

    @Test
    fun levelComesFromTheBuiltChartOrTheDifficultyTarget() {
        val state = stateWithSongs(1)

        assertEquals(1, state.levelFor(Difficulty.Normal))
        assertEquals(3, state.levelFor(Difficulty.Easy))
    }

    @Test
    fun startNeedsAChartAndNoGenerationInFlight() {
        val state = stateWithSongs(1)
        assertTrue(state.canStart)

        state.isGenerating = true
        assertFalse(state.canStart)
        state.isGenerating = false
        state.selectDifficulty(Difficulty.Chaos)
        assertFalse(state.canStart)
    }

    @Test
    fun lockedNavTabsCannotBeSelected() {
        val state = MenuState()

        state.selectNav(NavId.Practice)
        assertEquals(NavId.Solo, state.activeNav)
    }

    @Test
    fun unreadBadgeCountsDownAsMessagesAreRead() {
        val state = MenuState()
        assertEquals(2, state.unreadCount)

        state.markMessageRead(1)
        state.markMessageRead(1)
        assertEquals(1, state.unreadCount)
        state.markMessageRead(2)
        assertEquals(0, state.unreadCount)
    }

    @Test
    fun panelOpensAndCloses() {
        val state = MenuState()

        state.showPanel(MenuPanelId.Stats)
        assertEquals(MenuPanelId.Stats, state.openPanel)
        state.showPanel(null)
        assertNull(state.openPanel)
    }

    @Test
    fun bundledSongsReplaceThePlaceholderAndArePlayableAtEveryDifficulty() {
        val state = MenuState()

        val songIds = state.addBundledSongs(listOf(bundledSong("First"), bundledSong("Second")), ::bundledEntry)

        assertEquals(listOf("First", "Second"), state.songs.map { song -> song.title })
        assertEquals(songIds, state.songs.map { song -> song.id })
        assertEquals(0, state.selectedIndex)
        assertEquals(listOf("First", "Second"), state.songCredits.map { credit -> credit.title })
        for (difficulty in Difficulty.entries) {
            state.selectDifficulty(difficulty)
            assertTrue(state.canStart)
        }
    }

    @Test
    fun uploadsStayAfterTheBundledSongsWithTheirSelectionAndPlays() {
        val state = stateWithSongs(1)
        state.recordPlay()

        state.addBundledSongs(listOf(bundledSong("First"), bundledSong("Second")), ::bundledEntry)

        assertEquals(listOf("First", "Second", "Song 1"), state.songs.map { song -> song.title })
        assertEquals(2, state.selectedIndex)
        assertEquals(listOf(2), state.recentIndexes)
        assertEquals(3, state.songs.map { song -> song.id }.toSet().size)
    }

    @Test
    fun anUploadAfterTheBundledSongsGoesToTheEnd() {
        val state = MenuState()
        state.addBundledSongs(listOf(bundledSong("First")), ::bundledEntry)

        state.addSong { songId -> songWith(songId, chartWithNotes(10)) }

        assertEquals(2, state.songs.size)
        assertEquals(1, state.selectedIndex)
        assertEquals(state.songs[1].id, state.selectedSong.id)
    }

    @Test
    fun noBundledSongsKeepsThePlaceholder() {
        val state = MenuState()

        state.addBundledSongs(emptyList(), ::bundledEntry)

        assertEquals(1, state.songs.size)
        assertNull(state.selectedSong.track)
        assertTrue(state.songCredits.isEmpty())
    }
}
