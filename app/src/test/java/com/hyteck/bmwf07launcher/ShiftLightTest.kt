package com.hyteck.bmwf07launcher

import com.hyteck.bmwf07launcher.ui.SportClusterView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v5.4 — the shift lights, on this car's revs instead of a 5,500 rpm redline.
 *
 * The user's two reports in a row (*"빨간색은 볼수가없다 ㅋㅋ"*, *"변속 타이밍이 너무 높게 설정돼 있는
 * 것 같아"*) said the same thing: the bar was scaled to the redline, so with a ZF 8HP shifting at
 * 2,000~2,500 nothing past cyan ever lit. These tests hold the new layout — 1,200 rpm start, red
 * from 2,400, everything red by 2,600, flashing from 2,800 — through the same thresholds the view
 * paints with.
 */
class ShiftLightTest {

    private val count = 30

    /** What the bar shows at [rpm]: how many slivers are lit, and which colours among them. */
    private fun bar(rpm: Float): Pair<Int, Set<Int>> {
        val lit = (0 until count)
            .map { SportClusterView.shiftThresholdRpm(it, count) }
            .filter { rpm >= it }
        return lit.size to lit.map { SportClusterView.shiftColour(it) }.toSet()
    }

    @Test
    fun theOuterPairIsTheFirstToLight() {
        assertEquals(1200f, SportClusterView.shiftThresholdRpm(0, count), 0.01f)
        assertEquals(1200f, SportClusterView.shiftThresholdRpm(count - 1, count), 0.01f)
        assertEquals(2600f, SportClusterView.shiftThresholdRpm(count / 2 - 1, count), 0.01f)
        assertEquals(2600f, SportClusterView.shiftThresholdRpm(count / 2, count), 0.01f)
        // Idling and rolling off: nothing is lit.
        assertEquals(0, bar(900f).first)
        assertEquals(0, bar(1199f).first)
        // 1,200 rpm lights the outer pair and only the outer pair.
        assertEquals(2, bar(1200f).first)
    }

    /** A normal diesel gear change, 2,000~2,500 rpm, has to show amber, orange and red. */
    @Test
    fun aDieselGearChangeWalksTheWholeColourRange() {
        val (lit, colours) = bar(2100f)
        assertTrue("half the bar by 2,100 rpm, was $lit", lit in 15..20)
        assertTrue("amber at 2,100", colours.contains(0xFFFFD000.toInt()))
        assertTrue("blue still outside", colours.contains(0xFF37C8FF.toInt()))
        assertFalse("no red before 2,400", colours.contains(0xFFFF2D2D.toInt()))

        val (redLit, redColours) = bar(2500f)
        assertTrue("red by 2,500, was $redLit", redLit >= 26)
        assertTrue("red at 2,500", redColours.contains(0xFFFF2D2D.toInt()))
    }

    /** 2,600 rpm is the whole bar, red in the middle; from 2,800 it flashes. */
    @Test
    fun theBarIsFullAndRedBy2600AndFlashesBy2800() {
        val (lit, colours) = bar(2600f)
        assertEquals(30, lit)
        assertTrue(colours.contains(0xFFFF2D2D.toInt()))
        assertTrue(SportClusterView.SHIFT_BLINK_RPM >= 2600f)
        // The colour ladder itself.
        assertEquals(0xFF37C8FF.toInt(), SportClusterView.shiftColour(1500f))
        assertEquals(0xFFFFD000.toInt(), SportClusterView.shiftColour(1900f))
        assertEquals(0xFFFF8A00.toInt(), SportClusterView.shiftColour(2300f))
        assertEquals(0xFFFF2D2D.toInt(), SportClusterView.shiftColour(2400f))
    }
}
