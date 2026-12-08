package com.hyteck.bmwf07launcher.ai

/**
 * v5.29 (2026-12-08) — when the recording stops.
 *
 * The design's rule is *"최대 5초, 무음 1.2초면 조기 종료"*: the driver's question is one breath long,
 * so waiting the full five seconds for every question makes the orb feel slow. This is an energy
 * VAD, not a speech recogniser: it watches the frame RMS against a floor it learns from the first
 * 300 ms of the recording, so a noisy cabin (fan, road, music that was just paused) raises the bar
 * instead of triggering it.
 *
 * Three decisions fall out of it:
 *
 *  - **speech started** — two frames in a row above the threshold, so a door thud or a single click
 *    does not count as the driver speaking;
 *  - **done, silence** — nothing above the threshold for [silenceMs] after speech started;
 *  - **done, limit** — the [maxMs] ceiling was reached, whether anything was heard or not.
 *
 * No Android types, no clock: the caller feeds frames in order, which makes every edge case (empty
 * cabin, one word, speech that starts at 4.9 s) a unit test.
 */
class AiVad(
    private val sampleRate: Int = AiWav.SAMPLE_RATE,
    private val frameMs: Int = 20,
    val maxMs: Int = 5_000,
    val silenceMs: Int = 1_200,
    /** How long the floor is learned before the threshold is trusted (300 ms). */
    private val floorMs: Int = 300,
    /** Below this RMS (of a 16-bit signal) nothing is ever speech. */
    private val minRms: Double = 500.0,
    /** How far above the learned floor speech has to stand. */
    private val floorFactor: Double = 2.4
) {

    /** What the caller does after one frame. */
    data class Step(
        /** False once the recording should end. */
        val listen: Boolean,
        /** True once the driver has been heard at least once. */
        val speechHeard: Boolean,
        /** Set when [listen] just became false: `"무음 1.2초"`, `"5초"` … for the log. */
        val stopReason: String? = null
    )

    private var frames = 0
    private var speechFramesUp = 0
    private var silentFrames = 0
    private var floorSum = 0.0
    private var floorCount = 0
    private var heard = false

    /** The learned floor, for tests and for the log line after a recording. */
    var floor: Double = 0.0
        private set

    /** True once the driver has been heard. */
    val speechHeard: Boolean get() = heard

    /** Feed one frame's RMS in order; the frame width is [frameMs] by construction. */
    fun feed(rms: Double): Step {
        frames++
        // The floor: the first 300 ms, averaged. Before it is complete the minimum alone decides,
        // so the driver who taps and speaks at once is not missed.
        if (frames * frameMs <= floorMs) {
            floorSum += rms
            floorCount++
            floor = floorSum / floorCount
        }
        val threshold = maxOf(minRms, floor * floorFactor)
        val loud = rms >= threshold

        if (loud) {
            speechFramesUp++
            if (speechFramesUp >= 2) heard = true
            if (heard) silentFrames = 0 // speaking again clears the trailing gap
        } else {
            speechFramesUp = 0
            if (heard) silentFrames++
        }

        if (heard && silentFrames * frameMs >= silenceMs) {
            return Step(
                listen = false,
                speechHeard = true,
                stopReason = silenceLabel(silenceMs)
            )
        }
        if (frames * frameMs >= maxMs) {
            return Step(
                listen = false,
                speechHeard = heard,
                stopReason = "최대 ${maxMs / 1000}초"
            )
        }
        return Step(listen = true, speechHeard = heard)
    }

    companion object {
        /** The label used in the settings log when the silence rule ended the recording. */
        fun silenceLabel(ms: Int = 1_200): String {
            val whole = ms / 1000
            val tenth = (ms % 1000) / 100
            return "무음 $whole.${tenth}초"
        }
    }
}
