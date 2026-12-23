package com.letsmoe.synapse.ui.game

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PlayfieldLayoutTest {
    @Test
    fun noteSizeIsBoundedByTheSmallerScreenAxis() {
        assertEquals(93f, noteHalfFor(width = 1920f, height = 1080f))
    }

    @Test
    fun noteSizeNeverDropsBelowTheMinimumOrExceedsTheMaximum() {
        assertEquals(34f, noteHalfFor(width = 400f, height = 300f))
        assertEquals(110f, noteHalfFor(width = 6000f, height = 4000f))
    }

    @Test
    fun onAPortraitScreenTheWidthBindsBeforeTheHeight() {
        assertEquals(78f, noteHalfFor(width = 800f, height = 1280f))
    }

    @Test
    fun clearanceCoversTheNoteAndItsShadow() {
        val half = noteHalfFor(1920f, 1080f)
        assertEquals(half + shadowOffset(half), noteClearance(1920f, 1080f))
    }

    @Test
    fun ruleAndShadowHaveMinimums() {
        assertEquals(2f, ruleWidth(10f))
        assertEquals(3f, shadowOffset(10f))
        assertEquals(7.7f, ruleWidth(70f), 1e-4f)
    }

    @Test
    fun chainNodesAreSmallerThanNotes() {
        assertEquals(43f, chainHalfFor(70f))
    }

    @Test
    fun playBandIsInsetByHudAndClearance() {
        val layout = PlayfieldLayout(width = 1920f, height = 1080f, topInset = 100f, bottomInset = 20f)
        val clearance = noteClearance(1920f, 1080f)

        assertEquals(100f + clearance, layout.playTop, 1e-3f)
        assertEquals(1080f - 100f - clearance - 20f - clearance, layout.playHeight, 1e-3f)
    }

    @Test
    fun scanPositionsMapOntoThePlayBand() {
        val layout = PlayfieldLayout(1000f, 600f, topInset = 50f, bottomInset = 10f)

        assertEquals(layout.playTop, layout.pixelY(0.0), 1e-3f)
        assertEquals(layout.playTop + layout.playHeight, layout.pixelY(1.0), 1e-3f)
        assertEquals(250f, layout.pixelX(0.25), 1e-3f)
    }

    @Test
    fun normalisingInvertsPixelMapping() {
        val layout = PlayfieldLayout(1000f, 600f, topInset = 50f, bottomInset = 10f)

        assertEquals(0.3, layout.normalizedX(layout.pixelX(0.3)), 1e-6)
        assertEquals(0.8, layout.normalizedY(layout.pixelY(0.8)), 1e-6)
    }

    @Test
    fun aTinyScreenKeepsAPositivePlayHeight() {
        val layout = PlayfieldLayout(300f, 100f, topInset = 90f, bottomInset = 50f)

        assertTrue(layout.playHeight > 0f)
    }

    @Test
    fun touchReachIsACircleOfMoreThanTwoNoteHalvesOnScreen() {
        val layout = PlayfieldLayout(1920f, 1080f, topInset = 100f, bottomInset = 20f)
        val reachPixels = layout.noteHalf * 2.4

        assertEquals(reachPixels, layout.touchReach.x * layout.width, 1e-6)
        assertEquals(reachPixels, layout.touchReach.y * layout.playHeight, 1e-6)
    }

    @Test
    fun chainNodesUseTheSmallerHalf() {
        val layout = PlayfieldLayout(1920f, 1080f, 0f, 0f)

        assertEquals(layout.chainHalf, layout.halfFor(NoteSkin.Chain))
        assertEquals(layout.noteHalf, layout.halfFor(NoteSkin.Flick))
    }
}
