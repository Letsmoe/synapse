package com.letsmoe.synapse.ui.game

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class NoteApproachTest {
    @Test
    fun progressRunsFromZeroToOneAcrossTheApproachWindow() {
        assertEquals(0f, NoteApproach.progress(noteSeconds = 5.0, elapsedSeconds = 3.0))
        assertEquals(0f, NoteApproach.progress(5.0, 3.85), 1e-6f)
        assertEquals(0.5f, NoteApproach.progress(5.0, 5.0 - 1.15 / 2), 1e-6f)
        assertEquals(1f, NoteApproach.progress(5.0, 5.0))
        assertEquals(1f, NoteApproach.progress(5.0, 5.2))
    }

    @Test
    fun alphaIsZeroBeforeTheWindowAndFadesInThenOutAfterTheBeat() {
        assertEquals(0f, NoteApproach.alpha(5.0, 3.0))
        assertEquals(0f, NoteApproach.alpha(5.0, 3.85), 1e-6f)
        assertEquals(1f, NoteApproach.alpha(5.0, 4.55), 1e-6f)
        assertEquals(1f, NoteApproach.alpha(5.0, 5.0))
        assertEquals(0.5f, NoteApproach.alpha(5.0, 5.075), 1e-6f)
        assertEquals(0f, NoteApproach.alpha(5.0, 5.2))
    }

    @Test
    fun chargeArmsInTheLastFractionOfASecond() {
        assertEquals(0f, NoteApproach.charge(5.0, 4.0))
        assertEquals(0f, NoteApproach.charge(5.0, 4.6))
        assertEquals(0.5f, NoteApproach.charge(5.0, 4.8), 1e-6f)
        assertEquals(1f, NoteApproach.charge(5.0, 5.0))
        assertEquals(1f, NoteApproach.charge(5.0, 5.1))
    }

    @Test
    fun dormantNotesSitBackAndArmedNotesAreSolid() {
        assertEquals(0.55f, NoteApproach.groupAlpha(alpha = 1f, charge = 0f), 1e-6f)
        assertEquals(1f, NoteApproach.groupAlpha(alpha = 1f, charge = 1f), 1e-6f)
        assertEquals(0.5f, NoteApproach.groupAlpha(alpha = 0.5f, charge = 1f), 1e-6f)
    }

    @Test
    fun notesAppearSmallAndGrowToFullSizeOnTheBeat() {
        assertEquals(0.45f, NoteApproach.bodyScale(0f), 1e-6f)
        assertEquals(1f, NoteApproach.bodyScale(1f), 1e-6f)
        assertTrue(NoteApproach.bodyScale(0.5f) < 0.45f + 0.55f * 0.5f)
        val earlyGrowth = NoteApproach.bodyScale(0.25f) - NoteApproach.bodyScale(0f)
        val lateGrowth = NoteApproach.bodyScale(1f) - NoteApproach.bodyScale(0.75f)
        assertTrue(lateGrowth > earlyGrowth)
    }

    @Test
    fun theFrameRidesJustOutsideTheNoteAndFadesIn() {
        assertTrue(NoteApproach.FRAME_SCALE > 1f)
        assertEquals(0f, NoteApproach.frameAlpha(0f))
        assertEquals(1f, NoteApproach.frameAlpha(0.4f), 1e-6f)
    }

    @Test
    fun frameUntwistsAndItsBracketsCloseIntoAFullHexOnTheBeat() {
        assertEquals(0f, NoteApproach.frameTwist(1f))
        assertTrue(NoteApproach.frameTwist(0f) > 0f)
        assertEquals(0.5f, NoteApproach.bracketShare(1f), 1e-6f)
        assertTrue(NoteApproach.bracketShare(0f) < 0.25f)
    }

    @Test
    fun ticksLightOneByOneAsTheNoteArms() {
        assertEquals(0, NoteApproach.chargedTicks(0f))
        assertEquals(3, NoteApproach.chargedTicks(0.5f))
        assertEquals(5, NoteApproach.chargedTicks(0.99f))
        assertEquals(NoteApproach.TICK_COUNT, NoteApproach.chargedTicks(1f))
    }

    @Test
    fun lockFlashFiresOnTheBeatAndDiesQuickly() {
        assertEquals(0f, NoteApproach.lockFlash(noteSeconds = 5.0, elapsedSeconds = 4.99))
        assertEquals(1f, NoteApproach.lockFlash(5.0, 5.0))
        assertEquals(0.5f, NoteApproach.lockFlash(5.0, 5.0 + NoteApproach.LOCK_FLASH_SECONDS / 2), 1e-5f)
        assertEquals(0f, NoteApproach.lockFlash(5.0, 5.0 + NoteApproach.LOCK_FLASH_SECONDS))
    }
}
