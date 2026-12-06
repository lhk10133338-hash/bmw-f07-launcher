package com.hyteck.bmwf07launcher

import com.hyteck.bmwf07launcher.media.MusicWake
import com.hyteck.bmwf07launcher.obd.PreciseDump
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v5.17 (2026-12-06) — the three rules this version turned into code with no car in front of it.
 *
 * 1. **The precise dump's `7E1` order.** v5.16 asked the ranges block by block, and one press could
 *    not finish even the first block inside its budget, so the gear block was never asked and the
 *    cut moved with the adapter's speed. The plan now starts with the head of every candidate block
 *    and is cut by a count, so the same DIDs are read every press — and the block says how many were
 *    left out instead of just `시간 초과`.
 * 2. **The music wake's first question.** v5.16 sent the play key before it knew whether the player
 *    was already playing; in several Korean players a media button is a toggle, so that paused the
 *    music it was sent to start. A player that is playing must get nothing.
 * 3. The two notes stay one line each, because the user reads them as a photograph.
 */
class WakeAndDumpPlanTest {

    /** Every candidate block's head is in the part one press reads, and nothing is asked twice. */
    @Test
    fun theSevenE1PlanStartsWithEveryBlocksHead() {
        val plan = PreciseDump.route7E1()
        assertEquals(PreciseDump.ROUTE_7E1_MAX, plan.size)
        // `46xx` oil, `43xx`/`4320` gear selector, `4100` status — eight each before any tail.
        val heads = listOf(
            0x4600..0x4607,
            0x4300..0x4307,
            0x4320..0x4327,
            0x4100..0x4107
        ).flatten()
        assertEquals(heads.size, 32)
        assertTrue("every block head must be read on every press", plan.containsAll(heads))
        // The head is the *first* thing read, so a slow adapter cuts the tail, never a block.
        assertEquals(heads, plan.take(heads.size))
        // No repeated DID: one press asks each question once.
        assertEquals(plan.size, plan.toSet().size)
    }

    /** What the press leaves is said in the block, and the count does not drift with the clock. */
    @Test
    fun theSevenE1PlanReportsWhatItLeaves() {
        assertEquals(91, PreciseDump.ROUTE_7E1_DIDS.size)
        assertEquals(PreciseDump.ROUTE_7E1_DIDS.size - PreciseDump.ROUTE_7E1_MAX, PreciseDump.route7E1LeftOver())
        assertEquals(51, PreciseDump.route7E1LeftOver())
        assertEquals("7E1 51개는 이번 예산 밖", PreciseDump.leftOutNote(PreciseDump.ROUTE_7E1, 51))
        // The plan is a prefix of the same list on every call — that is what makes two photographs
        // of two presses comparable line by line.
        assertEquals(PreciseDump.route7E1(), PreciseDump.route7E1())
    }

    /** The plan keeps v5.16's candidates: the oil block, the status block and the selector block. */
    @Test
    fun theSevenE1CandidatesAreTheOnesTheScanAnswered() {
        val all = PreciseDump.ROUTE_7E1_DIDS.toSet()
        assertTrue((0x4600..0x4630).all { it in all })
        assertTrue((0x4100..0x410F).all { it in all })
        assertTrue((0x4300..0x430F).all { it in all })
        assertTrue((0x4320..0x4327).all { it in all })
        assertTrue(listOf(0x41A0, 0x41A1).all { it in all })
        // The fakes v5.14 removed stay out.
        assertFalse(0x4008 in all)
    }

    /** A player that is already playing is left alone; one that is not is asked. */
    @Test
    fun aWakeLeavesAPlayingPlayerAlone() {
        assertFalse(MusicWake.mayWake(appPlaying = true))
        assertTrue(MusicWake.mayWake(appPlaying = false))
    }
}
