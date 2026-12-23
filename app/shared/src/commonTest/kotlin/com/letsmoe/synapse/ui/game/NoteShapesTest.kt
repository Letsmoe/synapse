package com.letsmoe.synapse.ui.game

import androidx.compose.ui.geometry.Offset
import com.letsmoe.synapse.chart.NoteType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class NoteShapesTest {
    @Test
    fun everyNoteTypeHasASkin() {
        assertEquals(NoteSkin.Tap, NoteType.Tap.skin())
        assertEquals(NoteSkin.Hold, NoteType.Hold.skin())
        assertEquals(NoteSkin.Flick, NoteType.Flick.skin())
        assertEquals(NoteSkin.Chain, NoteType.Chain.skin())
    }

    @Test
    fun aChevronPointsOutAlongItsDirection() {
        val points = chevronPoints(Offset(1f, 0f), reach = 10f, arm = 3f)

        assertEquals(listOf(Offset(7f, 3f), Offset(10f, 0f), Offset(7f, -3f)), points)
    }

    @Test
    fun aChevronIsSymmetricAboutItsDirection() {
        val points = chevronPoints(Offset(0f, -1f), reach = 8f, arm = 2f)

        assertEquals(Offset(0f, -8f), points[1])
        assertEquals(points[0].y, points[2].y)
        assertEquals(-points[0].x, points[2].x)
    }

    @Test
    fun hexCornersPointLeftAndRightLikeThePrismControls() {
        assertEquals(1f, hexCorner(0, twist = 0f).x, 1e-6f)
        assertEquals(0f, hexCorner(0, twist = 0f).y, 1e-6f)
        assertEquals(-1f, hexCorner(3, twist = 0f).x, 1e-6f)
        assertEquals(hexCorner(-1, 0f).x, hexCorner(5, 0f).x, 1e-6f)
    }

    @Test
    fun ticksChargeFromTheTopEdgeClockwise() {
        val topEdge = (0 until HEX_SIDES).single { edge -> chargeOrder(edge) == 0 }

        assertEquals(-1f, hexEdgeNormal(topEdge, twist = 0f).y, 1e-6f)
        assertTrue(hexEdgeNormal((topEdge + 1) % HEX_SIDES, 0f).x > 0f)
    }
}
