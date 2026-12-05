package com.hyteck.bmwf07launcher

import com.hyteck.bmwf07launcher.ui.SportClusterView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v5.8 (2026-12-05) — the needle's motion between two polls, and the rev ribbon's numbers.
 *
 * The user's *"바늘이 뚝뚝 끊긴다"* and *"RPM 눈금이 안 튄다"* had two causes that both live in
 * `SportClusterView`: the needle settled in 0.22 s while the adapter polls about once a second, so it
 * stood still for the rest of each second, and the tick-crossing test compared the rev reading
 * (1,000 … 5,500) against the ribbon's labels (`0` … `5.5`) without the ×1000 it is scaled by.
 */
class NeedleSmoothnessTest {

    /**
     * The ease has to outlast a poll interval, or the needle reaches each reading early and waits.
     * 0.22 s was the old value; anything at or above half a second keeps the sweep running when the
     * next reading arrives.
     */
    @Test
    fun theNeedleEasesPastOnePollInterval() {
        assertTrue(
            "needle ease ${SportClusterView.NEEDLE_EASE_S} s must be at least 0.5 s",
            SportClusterView.NEEDLE_EASE_S >= 0.5f
        )
    }

    /** A full-scale sweep pulses every rev number from `1` to `5` — not only the `0` at the bottom. */
    @Test
    fun aFullSweepCrossesEveryRevTick() {
        // Index 0 is the `0` label at 0 rpm, already passed at idle.
        assertEquals(listOf(1, 2, 3, 4, 5), SportClusterView.rpmTicksCrossed(800f, 5200f))
        assertEquals(listOf(1, 2, 3, 4, 5, 6), SportClusterView.rpmTicksCrossed(800f, 5500f))
    }

    /** One poll's worth of revs, in the range this diesel actually uses, crosses one number. */
    @Test
    fun onePollStepCrossesTheNumberItPasses() {
        assertEquals(listOf(3), SportClusterView.rpmTicksCrossed(2400f, 3100f))
        assertEquals(emptyList<Int>(), SportClusterView.rpmTicksCrossed(2100f, 2800f))
        // A drop back to idle pulses nothing: the labels are passed on the way up.
        assertEquals(emptyList<Int>(), SportClusterView.rpmTicksCrossed(2600f, 900f))
    }
}
