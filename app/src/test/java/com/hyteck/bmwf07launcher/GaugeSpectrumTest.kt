package com.hyteck.bmwf07launcher

import com.hyteck.bmwf07launcher.ui.F1
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v5.4 — the gauge spectrum the user asked for (*"게이지에서 색깔을 좀더 많이 넣어서 속도가 조금만
 * 올라가도 차이가 느껴지게"*).
 *
 * The point of the eight stops is not the number of colours but **where** they sit: the first five
 * are packed into the lower 56 % of a scale, which is the part of a speedo and a rev counter a car
 * lives in. This test holds that layout: each stop is its own colour at its own position, and a
 * small step inside the driving range changes the colour by a visible amount instead of a few
 * units of one ramp.
 */
class GaugeSpectrumTest {

    @Test
    fun everyStopSitsWhereItIsDeclared() {
        assertEquals(8, F1.STOPS.size)
        assertEquals(F1.STOPS.size, F1.STOP_POSITIONS.size)
        for (index in F1.STOPS.indices) {
            assertEquals(
                "stop $index",
                F1.STOPS[index],
                F1.gradient(F1.STOP_POSITIONS[index])
            )
        }
        assertEquals(0xFF0055FF.toInt(), F1.gradient(0f))
        assertEquals(0xFFD50055.toInt(), F1.gradient(1f))
    }

    /** A 10 % step anywhere in the driving half of the scale must move the colour. */
    @Test
    fun aSmallStepChangesTheColourInTheDrivingRange() {
        var t = 0f
        while (t < 0.55f) {
            val here = F1.gradient(t)
            val next = F1.gradient(t + 0.10f)
            val distance = channelDistance(here, next)
            assertTrue(
                "t=$t → ${"%06X".format(here and 0xFFFFFF)} vs " +
                    "${"%06X".format(next and 0xFFFFFF)} is only $distance",
                distance >= 40
            )
            t += 0.05f
        }
    }

    /** The ten-percent step of a 260 km/h speedo — 26 km/h — is a different colour. */
    @Test
    fun twentySixKphIsAVisibleShift() {
        val first = F1.gradient(60f / 260f)
        val second = F1.gradient(86f / 260f)
        assertNotEquals(first, second)
        assertTrue(channelDistance(first, second) >= 40)
    }

    private fun channelDistance(a: Int, b: Int): Int {
        val r = kotlin.math.abs((a shr 16 and 0xFF) - (b shr 16 and 0xFF))
        val g = kotlin.math.abs((a shr 8 and 0xFF) - (b shr 8 and 0xFF))
        val blue = kotlin.math.abs((a and 0xFF) - (b and 0xFF))
        return r + g + blue
    }
}
