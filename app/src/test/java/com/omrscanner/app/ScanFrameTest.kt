package com.omrscanner.app

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import com.omrscanner.app.ui.scan.SideColumn
import com.omrscanner.app.ui.scan.bracketsOnSheet
import com.omrscanner.app.ui.scan.frameToScreen
import com.omrscanner.app.ui.scan.guideOnScreen
import com.omrscanner.app.ui.scan.matchOrder
import com.omrscanner.app.ui.scan.squareSide
import com.omrscanner.app.ui.scan.turnBy
import com.omrscanner.app.ui.scan.userDown
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sqrt

/** Where the scan frame's corners go: onto the sheet's corner squares, or to the guide, whichever way the phone is held. */
class ScanFrameTest {
    private val aspect = 1.4f
    private val mid = Offset(550f, 730f)

    /** An upright sheet's corner squares' centres, [unit] pixels a sheet unit, the top-left one at (100, 100). */
    private fun sheet(unit: Float) =
        listOf(Offset(0f, 0f), Offset(900f, 0f), Offset(900f, 900f * aspect), Offset(0f, 900f * aspect)).map { Offset(100f, 100f) + it * unit }

    private fun near(want: Offset, got: Offset, tol: Float = 0.01f) {
        assertEquals("x of $got", want.x, got.x, tol); assertEquals("y of $got", want.y, got.y, tol)
    }

    @Test fun cornersSitJustOutsideTheSquares() {
        val b = bracketsOnSheet(sheet(1f), aspect, 10f, 500f)
        // 30 units out along both edges: past the square (20 units to its edge), on the white round it
        near(Offset(70f, 70f), b[0].at); near(Offset(1030f, 70f), b[1].at)
        near(Offset(1030f, 1390f), b[2].at); near(Offset(70f, 1390f), b[3].at)
        b.forEach { assertEquals(100f, it.arm, 0.01f) }
        assertEquals(40f, squareSide(sheet(1f), aspect), 0.01f)
    }

    @Test fun armsStayBetweenTheirLimits() {
        assertTrue(bracketsOnSheet(sheet(0.05f), aspect, 54f, 168f).all { it.arm == 54f })   // a far-off sheet
        assertTrue(bracketsOnSheet(sheet(3f), aspect, 54f, 168f).all { it.arm == 168f })     // one held close
    }

    @Test fun cornersSitOutsideATurnedSheetsSquaresToo() {
        for (turn in listOf(90, 180, 270)) {
            val c = sheet(1f).map { mid + turnBy(it - mid, turn) }
            val b = bracketsOnSheet(c, aspect, 10f, 500f)
            for (i in 0..3) {
                assertEquals(30f * sqrt(2f), (b[i].at - c[i]).getDistance(), 0.01f)
                assertTrue((b[i].at - mid).getDistance() > (c[i] - mid).getDistance())
            }
        }
    }

    @Test fun cornersLandingOnATurnedSheetDontCrossOver() {
        // waiting at the guide; the sheet turned a quarter clockwise, so its top-left square is at the guide's top-right
        val guide = listOf(Offset(0f, 0f), Offset(100f, 0f), Offset(100f, 140f), Offset(0f, 140f))
        val sheet = listOf(Offset(110f, -5f), Offset(105f, 150f), Offset(-8f, 135f), Offset(4f, 2f))
        val order = matchOrder(guide, sheet) { it }
        // each corner takes the square nearest it: the guide's top-left the sheet's bottom-left, and on round
        assertEquals(listOf(sheet[3], sheet[0], sheet[1], sheet[2]), order)
        // on the sheet already, they stay on the squares they're on as it moves
        val moved = sheet.map { it + Offset(6f, -4f) }
        assertEquals(listOf(moved[3], moved[0], moved[1], moved[2]), matchOrder(order, moved) { it })
        assertEquals(moved, matchOrder(sheet, moved) { it })
    }

    @Test fun guideUprightIsWhereItWasDrawn() {
        // 80% of the width, in the middle across, 20 dp above the middle down
        val g = guideOnScreen(Rect(0f, 0f, 1080f, 2400f), 0, aspect, 3f)
        near(Offset(108f, 1140f - 604.8f), g[0], 0.1f); near(Offset(972f, 1140f + 604.8f), g[2], 0.1f)
        // a short sheet's guide is no taller than 60% of the screen
        val tall = guideOnScreen(Rect(0f, 0f, 1080f, 1600f), 0, aspect, 3f)
        assertEquals(960f, tall[3].y - tall[0].y, 0.1f)
    }

    @Test fun guideTurnsWithThePhone() {
        val area = Rect(0f, 72f, 1080f, 2400f - 48f)
        for (turn in listOf(0, 90, 180, 270)) {
            val g = guideOnScreen(area, turn, aspect, 3f)
            g.forEach { assertTrue("$turn: $it", area.contains(it)) }
            // the sheet's shape the teacher's way up: its top-left to top-right runs along their right
            val across = (g[1] - g[0]).getDistance(); val down = (g[3] - g[0]).getDistance()
            assertEquals(aspect, down / across, 0.001f)
            near(turnBy(Offset(1f, 0f), turn), (g[1] - g[0]) / across, 0.001f)
        }
    }

    @Test fun sidewaysGuideClearsTheTitleAndTheShutter() {
        val area = Rect(0f, 0f, 1080f, 2400f)
        val title = 120f * 3; val shutter = SideColumn.value * 3
        for (turn in listOf(90, 270)) {
            // back into the overlay as it's laid out sideways (2400 × 1080): below the title and status, left of the shutter's column
            val laid = guideOnScreen(area, turn, aspect, 3f).map { turnBy(it - area.center, 360 - turn) + Offset(1200f, 540f) }
            laid.forEach { assertTrue("$turn: $it", it.y > title && it.y <= 1080f - 36f + 0.1f && it.x >= 0f && it.x <= 2400f - shutter + 0.1f) }
        }
    }

    @Test fun cameraFrameFillsTheScreen() {
        // a 1080 × 1920 frame filling a 1080 × 2400 screen: scaled by 1.25, its sides cut off evenly
        val p = frameToScreen(listOf(Offset(0f, 0f), Offset(540f, 960f), Offset(1080f, 1920f)), 1080, 1920, 1080f, 2400f)
        near(Offset(-135f, 0f), p[0]); near(Offset(540f, 1200f), p[1]); near(Offset(1215f, 2400f), p[2])
    }

    @Test fun turnsAreClockwise() {
        near(Offset(0f, 1f), turnBy(Offset(1f, 0f), 90))
        near(Offset(-1f, 0f), turnBy(Offset(1f, 0f), 180))
        near(Offset(0f, -1f), turnBy(Offset(1f, 0f), 270))
        near(Offset(1f, 0f), turnBy(Offset(1f, 0f), 360))
        // the overlay turned a quarter clockwise (the phone a quarter the other way): the teacher's down is the screen's left
        near(Offset(-1f, 0f), userDown(90))
        near(Offset(1f, 0f), userDown(270))
    }
}
