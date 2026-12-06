package com.hyteck.bmwf07launcher

import com.hyteck.bmwf07launcher.ui.NeedleSpring
import com.hyteck.bmwf07launcher.ui.SportClusterView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v5.12 (2026-12-06) — the needle's motion between two polls; v5.13 and v5.14 its pace.
 *
 * The user's video of the car showed the needle moving *"툭툭"*, in steps. Two things made that
 * shape: the v5.10 ease (0.28 s) covered most of a new reading in its first tenth of a second and
 * then stood still until the next one arrived 0.4~0.6 s later, and the forecast lead pulled the
 * needle back once its 0.25 s window closed — a step up and a step down, twice a second.
 *
 * The needle is a critically damped spring ([NeedleSpring]) whose stiffness is fitted to the
 * interval the adapter actually answers at ([SportClusterView.needleOmega]). v5.13 shortened that
 * fit from the whole poll (0.85) to a quarter of it (0.25) because the user then reported the
 * motion itself as too slow — *"너무 느리게 올라갔다 내려옴"* — and v5.14 takes it to a fifth
 * (0.20), a 95 % arrival in ~0.21 s. These tests hold the properties that make the motion right
 * in every sense: one S-curve from rest, never past the value, a real arrival inside the poll, and
 * that arrival now a fifth of a second rather than most of one.
 */
class NeedleSmoothnessTest {

    /** Steps [spring] for [seconds] at 60 fps and returns every position it passed through. */
    private fun run(spring: NeedleSpring, target: Float, seconds: Float, max: Float = 260f): List<Float> {
        val frames = (seconds / 0.016f).toInt()
        val path = ArrayList<Float>(frames)
        repeat(frames) {
            spring.step(target, 0.016f, SportClusterView.needleOmega(0.45f), max)
            path.add(spring.position)
        }
        return path
    }

    /**
     * A new reading is one S-curve: it starts gently (not with the 45 % jump the old ease had in
     * 150 ms), rises monotonically, and never goes past the value it is going to.
     */
    @Test
    fun aNewReadingIsOneCurveWithoutOvershoot() {
        val spring = NeedleSpring()
        spring.reset(0f)
        val path = run(spring, 100f, 1.2f)

        assertTrue("the needle never passes the reading (max ${path.maxOrNull()})", (path.maxOrNull() ?: 0f) <= 100f)
        for (index in 1 until path.size) {
            assertTrue(
                "the needle must not fall back on its way up (${path[index - 1]} → ${path[index]})",
                path[index] >= path[index - 1] - 0.001f
            )
        }
        // One 150 ms of the v5.10 ease would have been ~45 % of the step at 0.28 s; the spring's
        // own start is gentler, so the first tenth of a second is not a visible jerk. The shorter
        // smoothTime makes that tenth of a second bigger — v5.13's 0.25 gave 53 % at 100 ms and
        // 75 % at 150 ms, v5.14's 0.20 gives 71 % and 87 % — still a curve, still monotone, and
        // still short of the value at a third of the old ease's time.
        val at100 = path.getOrNull((0.10f / 0.016f).toInt()) ?: 0f
        assertTrue("100 ms of a 100 unit step was $at100", at100 in 64f..78f)
        val at150 = path.getOrNull((0.15f / 0.016f).toInt()) ?: 0f
        assertTrue("150 ms of a 100 unit step was $at150", at150 in 81f..93f)
        assertTrue("the needle must not have arrived inside 150 ms", at150 < 95f)
    }

    /**
     * v5.13/v5.14 — the needle is on the new figure well inside one poll, not at the end of it.
     *
     * The user's *"너무 느리게 올라갔다 내려옴"* was the v5.12 spring taking ~1.15 s to reach 95 %
     * of a step. At `smoothTime = poll × 0.25` that became ~0.27 s, and at v5.14's 0.20 it is
     * ~0.21 s: the sweep is over before the driver can watch it lag — and it is still a sweep, not
     * a jump (the 150 ms check above holds that).
     */
    @Test
    fun theNewReadingIsSettledWellInsideOnePoll() {
        val spring = NeedleSpring()
        spring.reset(0f)
        val path = run(spring, 100f, 1.2f)
        val frames = path.size
        var ninetyFiveAt = -1
        for (index in path.indices) {
            if (path[index] >= 95f) {
                ninetyFiveAt = index
                break
            }
        }
        assertTrue("the needle never reached 95 of 100", ninetyFiveAt >= 0)
        val seconds = ninetyFiveAt * 0.016f
        assertTrue("95 % took ${seconds}s (${frames} frames)", seconds in 0.15f..0.27f)
    }

    /** The needle really arrives inside one poll — it does not trail the car. */
    @Test
    fun theNeedleArrivesInsideOnePoll() {
        val spring = NeedleSpring()
        spring.reset(0f)
        val path = run(spring, 100f, 0.45f)
        val atPoll = path.last()
        assertTrue("after one 0.45 s poll the needle was at $atPoll of 100", atPoll >= 95f)
        assertTrue("but it must not have jumped there at once", atPoll <= 100f)
    }

    /**
     * The pace comes from the adapter, not from a constant: a 0.2 s bus gives a stiffer spring than
     * a 0.9 s one, an interval outside 0.20~0.90 s is held at the edge, and the default (0.45 s)
     * is the one the car's own readings produced.
     */
    @Test
    fun theSpringIsPacedByTheMeasuredPollInterval() {
        val fast = SportClusterView.needleOmega(0.20f)
        val normal = SportClusterView.needleOmega(0.45f)
        val slow = SportClusterView.needleOmega(0.90f)
        assertTrue("fast ($fast) must be stiffer than normal ($normal)", fast > normal)
        assertTrue("normal ($normal) must be stiffer than slow ($slow)", normal > slow)
        assertEquals(normal, SportClusterView.needleOmega(0.45f), 0.0001f)
        // 2 / (0.45 × 0.20)
        assertEquals(22.2222f, normal, 0.01f)
        // Outside the range the measured interval is clamped, not extrapolated.
        assertEquals(fast, SportClusterView.needleOmega(0.05f), 0.0001f)
        assertEquals(slow, SportClusterView.needleOmega(5f), 0.0001f)
    }

    /** A falling reading settles the same way — down without a bounce. */
    @Test
    fun aFallingReadingSettlesWithoutABounce() {
        val spring = NeedleSpring()
        spring.reset(120f)
        val path = run(spring, 40f, 2.0f)
        assertEquals(40f, path.last(), 0.001f)
        for (index in 1 until path.size) {
            assertTrue("the needle rose on its way down", path[index] <= path[index - 1] + 0.001f)
        }
    }

    /** Once it is there, it stays there and stops moving — the 60 fps clock can end. */
    @Test
    fun theNeedleClampsOntoTheValueAndStops() {
        val spring = NeedleSpring()
        spring.reset(0f)
        run(spring, 60f, 2.0f)
        assertEquals(60f, spring.position, 0.001f)
        assertEquals(0f, spring.velocity, 0.001f)
    }

    /** A dropped frame (33 ms) leaves the needle exactly where two 16 ms frames would. */
    @Test
    fun aLongFrameDoesNotChangeTheCurve() {
        val oneStep = NeedleSpring().apply { reset(0f) }
        val twoSteps = NeedleSpring().apply { reset(0f) }
        val omega = SportClusterView.needleOmega(0.45f)
        oneStep.step(100f, 0.032f, omega, 260f)
        twoSteps.step(100f, 0.016f, omega, 260f)
        twoSteps.step(100f, 0.016f, omega, 260f)
        assertEquals(oneStep.position, twoSteps.position, 0.001f)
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
