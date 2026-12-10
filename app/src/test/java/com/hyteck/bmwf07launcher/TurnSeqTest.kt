package com.hyteck.bmwf07launcher

import com.hyteck.bmwf07launcher.ui.IdriveHomeView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v5.36 (2026-12-10) — the indicator panel's sweep, as a number.
 *
 * The brief: *"turnLeft 켜지면 왼쪽 4칸이 안쪽 → 바깥쪽으로 1→2→3→4 순차 점등(약 100~130ms 스텝으로
 * 1→2→3→4 켜지고 잠깐 유지 후 리셋 반복)"*. [IdriveHomeView.turnLitCount] is the whole of that
 * rule, and the view paints each of the four chevrons lit when this count has reached it, so these
 * tests hold the animation without a screen.
 */
class TurnSeqTest {

    @Test
    fun theSweepLightsOneMoreChevronEveryStep() {
        assertEquals("first step", 1, IdriveHomeView.turnLitCount(0))
        assertEquals("just before the second step", 1, IdriveHomeView.turnLitCount(129))
        assertEquals("second step", 2, IdriveHomeView.turnLitCount(130))
        assertEquals("third step", 3, IdriveHomeView.turnLitCount(260))
        assertEquals("fourth step", 4, IdriveHomeView.turnLitCount(390))
    }

    @Test
    fun allFourHoldAndThenThePanelGoesDark() {
        // The hold is what makes a full sweep readable before it restarts.
        assertEquals(4, IdriveHomeView.turnLitCount(390 + IdriveHomeView.TURN_HOLD_MS - 1))
        assertEquals("the gap", 0, IdriveHomeView.turnLitCount(390 + IdriveHomeView.TURN_HOLD_MS))
        assertEquals(
            "still dark at the end of the gap",
            0,
            IdriveHomeView.turnLitCount(IdriveHomeView.TURN_CYCLE_MS - 1)
        )
    }

    @Test
    fun theBlinkRepeats() {
        assertEquals(1, IdriveHomeView.turnLitCount(IdriveHomeView.TURN_CYCLE_MS))
        assertEquals(4, IdriveHomeView.turnLitCount(IdriveHomeView.TURN_CYCLE_MS + 400))
        // A phase before the signal started (a clock that has not been set) must not throw or go
        // out of range: one millisecond before zero is the dark gap at the end of a cycle.
        assertEquals(0, IdriveHomeView.turnLitCount(-1))
    }

    @Test
    fun oneCycleIsARealBlinkCadence() {
        // BMW's own indicators run near 80 flashes a minute; the panel must not look faster or
        // slower than the car's lamps beside it.
        assertTrue(
            "the cycle is ${IdriveHomeView.TURN_CYCLE_MS}ms",
            IdriveHomeView.TURN_CYCLE_MS in 600..1_000
        )
        assertEquals(130L, IdriveHomeView.TURN_STEP_MS)
    }
}
