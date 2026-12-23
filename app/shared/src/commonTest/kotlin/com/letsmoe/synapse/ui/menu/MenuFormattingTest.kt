package com.letsmoe.synapse.ui.menu

import com.letsmoe.synapse.chart.Difficulty
import com.letsmoe.synapse.game.InMemorySettingsStorage
import com.letsmoe.synapse.game.PlayerSettings
import com.letsmoe.synapse.game.TrackStats
import kotlin.test.Test
import kotlin.test.assertEquals

class MenuFormattingTest {
    @Test
    fun twoDecimalsPadsAndRoundsLikeToFixed() {
        assertEquals("12.41", formatTwoDecimals(12.41))
        assertEquals("3.00", formatTwoDecimals(3.0))
        assertEquals("0.05", formatTwoDecimals(0.05))
        assertEquals("1.01", formatTwoDecimals(1.005 + 0.0049))
        assertEquals("-2.50", formatTwoDecimals(-2.5))
        assertEquals("0.00", formatTwoDecimals(-0.001))
    }

    @Test
    fun scoreIsPaddedToSevenDigits() {
        assertEquals("0000000", formatScore(0))
        assertEquals("0012345", formatScore(12345))
        assertEquals("1000000", formatScore(1000000))
    }

    @Test
    fun cardIndexIsPaddedToTwoDigits() {
        assertEquals("00", formatCardIndex(0))
        assertEquals("07", formatCardIndex(7))
        assertEquals("12", formatCardIndex(12))
    }

    @Test
    fun everyDifficultyHasAShortBadge() {
        assertEquals(listOf("EZ", "NM", "HD", "EX", "CH"), Difficulty.entries.map(::difficultyBadge))
    }

    @Test
    fun statLineReadsTempoLengthNotes() {
        val stats = TrackStats(bpm = 174, durationSeconds = 238.0, noteCount = 1234)

        assertEquals(listOf("174 BPM", "3:58", "1,234 Notes"), statParts(stats))
    }

    @Test
    fun statLineShowsPlaceholdersBeforeAChartExists() {
        assertEquals(listOf("——— BPM", "———", "——— Notes"), statParts(null))
    }

    @Test
    fun controlHeightsFollowTheViewportBetweenFloorAndCeiling() {
        assertEquals(48f, scaledHeight(400f, 0.06f, 48f, 64f))
        assertEquals(60f, scaledHeight(1000f, 0.06f, 48f, 64f))
        assertEquals(64f, scaledHeight(2000f, 0.06f, 48f, 64f))
    }
}

class MenuSettingsTest {
    @Test
    fun sliderValueFollowsThePointerAndSnapsToTheStep() {
        assertEquals(0, sliderValueAt(0f, 200f, 0, 100, 1))
        assertEquals(50, sliderValueAt(100f, 200f, 0, 100, 1))
        assertEquals(-200, sliderValueAt(0f, 400f, -200, 200, 5))
        assertEquals(0, sliderValueAt(200f, 400f, -200, 200, 5))
        assertEquals(15, sliderValueAt(214f, 400f, -200, 200, 5))
    }

    @Test
    fun sliderValueStaysInRangeWhenThePointerLeavesTheTrack() {
        assertEquals(0, sliderValueAt(-50f, 200f, 0, 100, 1))
        assertEquals(100, sliderValueAt(900f, 200f, 0, 100, 1))
        assertEquals(0, sliderValueAt(10f, 0f, 0, 100, 1))
    }

    @Test
    fun sliderFractionMapsTheValueRangeToUnitInterval() {
        assertEquals(0f, sliderFraction(-200, -200, 200))
        assertEquals(0.5f, sliderFraction(0, -200, 200))
        assertEquals(1f, sliderFraction(200, -200, 200))
    }

    @Test
    fun changesAreWrittenThroughToPersistentSettings() {
        val storage = InMemorySettingsStorage()
        val settings = MenuSettings(PlayerSettings(storage))

        settings.changeVolumePercent(35)
        settings.changeOffsetMilliseconds(-40)

        val reloaded = MenuSettings(PlayerSettings(storage))
        assertEquals(35, reloaded.volumePercent)
        assertEquals(-40, reloaded.offsetMilliseconds)
    }

    @Test
    fun freshSettingsStartAtFullVolumeWithoutOffset() {
        val settings = MenuSettings(PlayerSettings(InMemorySettingsStorage()))

        assertEquals(100, settings.volumePercent)
        assertEquals(0, settings.offsetMilliseconds)
    }
}
