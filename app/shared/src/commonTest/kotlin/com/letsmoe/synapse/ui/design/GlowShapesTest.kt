package com.letsmoe.synapse.ui.design

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.Density
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GlowShapesTest {
    private val density = Density(1f)

    @Test
    fun everyStyleIsAClockwiseConvexPolygon() {
        for (style in ButtonShapeStyle.entries) {
            val corners = outlineFor(style, Size(200f, 60f), density).corners
            assertTrue(turnsOneWay(corners), "$style must be convex and clockwise")
        }
    }

    @Test
    fun everyStyleStaysInsideItsBounds() {
        for (style in ButtonShapeStyle.entries) {
            val corners = outlineFor(style, Size(200f, 60f), density).corners
            assertTrue(corners.all { corner -> corner.x in 0f..200f && corner.y in 0f..60f }, "$style leaves its bounds")
        }
    }

    @Test
    fun angledEndsAreCappedOnALowControl() {
        val corners = outlineFor(ButtonShapeStyle.Prism, Size(40f, 40f), density).corners

        assertEquals(Offset(40f * 0.26f, 0f), corners.first())
    }

    @Test
    fun onlyTheNotchedStyleHasAccentTicks() {
        val size = Size(200f, 60f)

        assertEquals(2, accentsFor(ButtonShapeStyle.Notched, size, density).size)
        assertEquals(0, accentsFor(ButtonShapeStyle.Slant, size, density).size)
        assertEquals(0, accentsFor(ButtonShapeStyle.Prism, size, density).size)
    }

    @Test
    fun aRoundedOutlineIsItsInnerRectangleGrownByTheRadius() {
        val outline = roundedOutline(Size(100f, 50f), cornerRadius = 8f)

        assertEquals(8f, outline.radius)
        assertEquals(Offset(8f, 8f), outline.corners.first())
        assertEquals(Offset(92f, 42f), outline.corners[2])
    }

    @Test
    fun aRoundedOutlineNeverOverlapsItself() {
        val outline = roundedOutline(Size(30f, 10f), cornerRadius = 20f)

        assertEquals(5f, outline.radius)
    }

    /** On a y-down screen, clockwise means every turn has a positive cross product. */
    private fun turnsOneWay(corners: List<Offset>): Boolean {
        return corners.indices.all { index ->
            val current = corners[index]
            val next = corners[(index + 1) % corners.size]
            val after = corners[(index + 2) % corners.size]
            val first = next - current
            val second = after - next
            first.x * second.y - first.y * second.x > 0f
        }
    }
}
