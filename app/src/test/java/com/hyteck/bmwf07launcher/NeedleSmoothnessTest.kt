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
 *
 * v5.10 (2026-12-05) — the needle now answers quickly instead of being slow enough to bridge a whole
 * poll: 0.55 s had left it behind the car (*"반응이 굼뜨다"*), so the ease is 0.28 s and the space
 * between two readings is covered by the readings' own **rate** — [SportClusterView.predictedNeedle]
 * aims the needle at the last reading plus what its slope promises for the time since it arrived.
 * These tests hold that arithmetic, and the guards that keep a bad frame out of it.
 */
class NeedleSmoothnessTest {

    /**
     * The ease has to follow a reading within one poll, not linger past it: at a 150 ms frame and
     * 0.28 s the needle already covers a good third of the distance, which is what makes the new
     * value visible at once. 0.55 s covered only a fifth and the needle trailed the car.
     */
    @Test
    fun theNeedleAnswersWithinOnePoll() {
        assertTrue(
            "needle ease ${SportClusterView.NEEDLE_EASE_S} s must be short (<= 0.35 s)",
            SportClusterView.NEEDLE_EASE_S <= 0.35f
        )
        val alpha = 1.0 - kotlin.math.exp(-0.15 / SportClusterView.NEEDLE_EASE_S.toDouble())
        assertTrue("the ease covers ${alpha} of the distance in 150 ms", alpha >= 0.35)
        assertTrue("but not the whole of it in one frame ($alpha)", alpha <= 0.55)
    }

    /** Between two readings the needle runs on the reading's slope instead of standing still. */
    @Test
    fun aReadingIsPredictedForwardBetweenPolls() {
        // 100 km/h, climbing 12 km/h per second: 100 ms later the car is at 101.2.
        assertEquals(101.2f, SportClusterView.predictedNeedle(100f, 12f, 0.1f, 260f, 10f), 0.01f)
        // The whole forecast window is honoured…
        assertEquals(103f, SportClusterView.predictedNeedle(100f, 12f, 0.25f, 260f, 10f), 0.01f)
        // …and past it the lead fades back, so a silent adapter leaves the needle on the car.
        assertEquals(101.2f, SportClusterView.predictedNeedle(100f, 12f, 0.4f, 260f, 10f), 0.01f)
        assertEquals(100f, SportClusterView.predictedNeedle(100f, 12f, 0.5f, 260f, 10f), 0.01f)
        // A falling reading forecasts downwards the same way.
        assertEquals(98.8f, SportClusterView.predictedNeedle(100f, -12f, 0.1f, 260f, 10f), 0.01f)
    }

    /** The forecast can never draw a needle outside the gauge, nor overshoot it far. */
    @Test
    fun aForecastStaysOnTheGauge() {
        assertEquals(260f, SportClusterView.predictedNeedle(255f, 60f, 0.25f, 260f, 10f), 0.01f)
        assertEquals(0f, SportClusterView.predictedNeedle(3f, -60f, 0.25f, 260f, 10f), 0.01f)
        // A steep slope is cut at the lead limit: 50 km/h per second would be 12.5 ahead, 10 is drawn.
        assertEquals(110f, SportClusterView.predictedNeedle(100f, 50f, 0.25f, 260f, 10f), 0.01f)
    }

    /** The slope itself: the honest changes pass, a paused session and a wild frame do not. */
    @Test
    fun theRateIgnoresPausesAndAbsurdJumps() {
        assertEquals(10f, SportClusterView.needleRate(100f, 101f, 0.1f, 60f), 0.01f)
        // 100 → 500 in 100 ms is 4,000 km/h per second: the clamp is what the needle may carry.
        assertEquals(60f, SportClusterView.needleRate(100f, 500f, 0.1f, 60f), 0.01f)
        assertEquals(-60f, SportClusterView.needleRate(100f, 90f, 0.1f, 60f), 0.01f)
        // A gap longer than a pause is not a change: no rate is taken across it.
        assertEquals(0f, SportClusterView.needleRate(100f, 140f, 3f, 60f), 0.001f)
        assertEquals(0f, SportClusterView.needleRate(null, 140f, 0.1f, 60f), 0.001f)
        assertEquals(0f, SportClusterView.needleRate(100f, null, 0.1f, 60f), 0.001f)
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
