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

    /**
     * v5.37 (2026-12-10) — the room's second reviewer's finding: v5.36 asked for a frame every
     * 43 ms (`TURN_STEP_MS / 3`), so two frames painted the chevrons that were already on the
     * glass. The next frame now waits for the step the picture is about to take.
     */
    @Test
    fun aFrameWaitsForTheNextStepNotAFixed43ms() {
        assertEquals("the whole first step", 130L, IdriveHomeView.turnNextFrameMs(0))
        assertEquals("mid step", 83L, IdriveHomeView.turnNextFrameMs(47))
        assertEquals("just before the step", 1L, IdriveHomeView.turnNextFrameMs(129))
        assertEquals("a draw that landed on the edge waits a full step", 130L, IdriveHomeView.turnNextFrameMs(130))
    }

    @Test
    fun theHoldIsCoveredByOneFrameAndTheGapByTheNextStep() {
        // The four-chevron hold is 260 ms in which nothing changes: one frame is asked for at its
        // start and the picture is left alone until it ends.
        assertEquals(250L, IdriveHomeView.turnNextFrameMs(400))
        assertEquals(130L, IdriveHomeView.turnNextFrameMs(390 + IdriveHomeView.TURN_HOLD_MS))
        assertEquals(1L, IdriveHomeView.turnNextFrameMs(IdriveHomeView.TURN_CYCLE_MS - 1))
        assertEquals("the cycle wraps", 130L, IdriveHomeView.turnNextFrameMs(IdriveHomeView.TURN_CYCLE_MS))
    }

    @Test
    fun walkingTheDelayLandsOnEveryStepExactly() {
        var phase = 0L
        val litAtEachFrame = mutableListOf<Int>()
        repeat(5) {
            litAtEachFrame += IdriveHomeView.turnLitCount(phase)
            phase += IdriveHomeView.turnNextFrameMs(phase)
        }
        assertEquals("1→2→3→4→꺼짐", listOf(1, 2, 3, 4, 0), litAtEachFrame)
        assertEquals("one full cycle in five frames", IdriveHomeView.TURN_CYCLE_MS, phase)
    }

    @Test
    fun aCycleCostsFiveFramesInsteadOfTheEighteenA43msTickAskedFor() {
        var phase = 0L
        var frames = 0
        while (phase < IdriveHomeView.TURN_CYCLE_MS) {
            phase += IdriveHomeView.turnNextFrameMs(phase)
            frames++
        }
        // 780 / 43 was 18 repaints of which 13 showed exactly what the last one did.
        assertEquals(5, frames)
        assertEquals(18, (IdriveHomeView.TURN_CYCLE_MS / 43L).toInt())
    }

    @Test
    fun anotherAnimationDrawingMidStepKeepsTheSweepOnItsOwnSchedule() {
        // The music card's progress repaints whenever a now-playing snapshot arrives — at any
        // phase. That frame must ask for the coming step and nothing sooner, so the picture at the
        // landing phase is always a different one from the frame that asked for it.
        for (phase in 0L until IdriveHomeView.TURN_CYCLE_MS) {
            val delay = IdriveHomeView.turnNextFrameMs(phase)
            assertTrue("phase $phase waited $delay ms", delay in 1L..IdriveHomeView.TURN_HOLD_MS)
            val landing = (phase + delay) % IdriveHomeView.TURN_CYCLE_MS
            assertTrue(
                "phase $phase + $delay = $landing changed nothing",
                IdriveHomeView.turnLitCount(phase + delay) != IdriveHomeView.turnLitCount(phase)
            )
        }
    }
}
