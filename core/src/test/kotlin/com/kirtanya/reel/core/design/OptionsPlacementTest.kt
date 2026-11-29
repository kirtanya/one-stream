package com.kirtanya.reel.core.design

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OptionsPlacementTest {
    private val w = 960.0
    private val h = 540.0
    private fun place(a: Box?, pw: Double = 240.0, ph: Double = 150.0) = OptionsPlacement.placeNear(w, h, a, pw, ph)

    @Test fun aboveWhenThereIsRoom() {
        val p = place(Box(100.0, 300.0, 200.0, 450.0))
        assertEquals(PillSide.Above, p.side)
        assertEquals(300.0 - 14 - 150, p.top, 0.001)
        // Left half: lined up with the card's left edge.
        assertEquals(100.0, p.left, 0.001)
    }

    @Test fun rightHalfCardLinesUpWithItsRightEdge() {
        val p = place(Box(700.0, 300.0, 800.0, 450.0))
        assertEquals(PillSide.Above, p.side)
        assertEquals(800.0 - 240, p.left, 0.001)
    }

    @Test fun belowWhenNoRoomAbove() {
        val p = place(Box(100.0, 40.0, 200.0, 140.0))
        assertEquals(PillSide.Below, p.side)
        assertEquals(140.0 + 14, p.top, 0.001)
    }

    @Test fun clampedInsideTheSafeArea() {
        val p = place(Box(2.0, 300.0, 40.0, 450.0))
        assertEquals(24.0, p.left, 0.001)
        val q = place(Box(930.0, 300.0, 958.0, 450.0))
        assertEquals(w - 24 - 240, q.left, 0.001)
    }

    @Test fun caretPointsAtTheCardAndStaysOnTheStack() {
        // Card centre at x = 150, stack starts at 100: the caret is 50 from the stack's left.
        assertEquals(50.0, place(Box(100.0, 300.0, 200.0, 450.0)).caret!!, 0.001)
        // A card far narrower than the margin: kept 20 from the stack's corner.
        assertEquals(20.0, place(Box(100.0, 300.0, 110.0, 450.0)).caret!!, 0.001)
        // Right-edge card: caret near the right end.
        val p = place(Box(930.0, 300.0, 958.0, 450.0))
        assertEquals(240.0 - 20, p.caret!!, 0.001)
    }

    @Test fun besideTheCardWhenItIsTooTallForAboveAndBelow() {
        val tall = Box(100.0, 20.0, 300.0, 520.0)
        val p = place(tall)
        assertEquals(PillSide.Right, p.side)
        assertEquals(300.0 + 14, p.left, 0.001)
        assertEquals(24.0, p.top, 0.001)
        // The card's middle is 246 below the stack's top; the stack is only 150 tall, so the caret stops 20 short of its end.
        assertEquals(150.0 - 20, p.caret!!, 0.001)
    }

    @Test fun leftWhenNoRoomOnTheRight() {
        val p = place(Box(700.0, 20.0, 900.0, 520.0))
        assertEquals(PillSide.Left, p.side)
        assertEquals(700.0 - 14 - 240, p.left, 0.001)
    }

    @Test fun cardThatFillsTheScreenGetsPillsInsideItsBottomRightCorner() {
        val p = place(Box(0.0, 0.0, 960.0, 540.0))
        assertEquals(PillSide.Inside, p.side)
        assertNull(p.caret)
        assertEquals(960.0 - 24 - 240, p.left, 0.001)
        assertEquals(540.0 - 24 - 150, p.top, 0.001)
    }

    @Test fun insideCornerStaysInsideTheSafeAreaForAnOffsetHugeCard() {
        val p = place(Box(-50.0, -50.0, 1000.0, 600.0))
        assertEquals(PillSide.Inside, p.side)
        assertTrue(p.left + 240 <= w - 24 && p.top + 150 <= h - 24)
    }

    @Test fun unknownCardGivesCentreRightWithNoCaret() {
        val p = place(null)
        assertEquals(PillSide.Inside, p.side)
        assertNull(p.caret)
        assertEquals(w - 24 - 240, p.left, 0.001)
        assertEquals((h - 150) / 2, p.top, 0.001)
        assertNotNull(p)
    }

    @Test fun stackTallerThanTheScreenIsPinnedToTheSafeTop() {
        val p = place(Box(100.0, 200.0, 200.0, 300.0), ph = 600.0)
        assertEquals(24.0, p.top, 0.001)
    }
}
