package com.letsmoe.synapse.ui.menu

import kotlin.test.Test
import kotlin.test.assertEquals

class SongPreviewTest {
    @Test
    fun theExcerptStartsAThirdIntoTheSongAndLastsTwentySeconds() {
        val window = previewWindow(durationMillis = 200_000)

        assertEquals(70_000, window.startMillis)
        assertEquals(90_000, window.endMillis)
    }

    @Test
    fun anExcerptThatWouldRunPastTheEndMovesEarlier() {
        val window = previewWindow(durationMillis = 25_000)

        assertEquals(5_000, window.startMillis)
        assertEquals(25_000, window.endMillis)
    }

    @Test
    fun aSongShorterThanTheExcerptPlaysWhole() {
        val window = previewWindow(durationMillis = 12_000)

        assertEquals(0, window.startMillis)
        assertEquals(12_000, window.endMillis)
    }

    @Test
    fun theGainFadesInRestsAtFullAndFadesOutBeforeTheEnd() {
        val window = PreviewWindow(startMillis = 10_000, endMillis = 30_000)

        assertEquals(0f, previewGain(10_000, window))
        assertEquals(0.5f, previewGain(10_400, window))
        assertEquals(1f, previewGain(20_000, window))
        assertEquals(0.5f, previewGain(29_250, window))
    }

    @Test
    fun theGainIsSilentOutsideTheWindow() {
        val window = PreviewWindow(startMillis = 10_000, endMillis = 30_000)

        assertEquals(0f, previewGain(9_000, window))
        assertEquals(0f, previewGain(30_000, window))
    }
}
