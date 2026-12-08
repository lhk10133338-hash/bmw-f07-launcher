package com.hyteck.bmwf07launcher.ai

/**
 * v5.29 (2026-12-08) — when the recording stops. v5.30 (2026-12-09): the clock, not the frame count.
 *
 * The design's rule is *"최대 5초, 무음 1.2초면 조기 종료"*: the driver's question is one breath long,
 * so waiting the full five seconds for every question makes the orb feel slow. This is an energy
 * VAD, not a speech recogniser: it watches the frame RMS against a floor it learns from the first
 * 300 ms of the recording, so a noisy cabin (fan, road, music that was just paused) raises the bar
 * instead of triggering it.
 *
 * ### v5.30 — why every rule is measured in the driver's seconds
 *
 * The car's log of v5.29 said `녹음 끝 — 0.1초, 음성 검지 (무음 1.2초)`: sixty frames of twenty
 * milliseconds arrived in a tenth of a second. The Topway unit's `AudioRecord` HAL hands out its
 * buffer without waiting for the hardware, so **frames are not time**: counting them ends a
 * recording after a tenth of a second while the driver has not started speaking. Every rule here
 * is therefore measured against [feed]'s `elapsedMs` — the wall clock the recorder read from
 * `SystemClock.elapsedRealtime()` — and the frame count survives only as the fallback for a caller
 * that has no clock at all (the unit tests).
 *
 * The same lesson adds three rules that a frame-counted VAD could not have:
 *
 *  - **the pop window** — the first [warmupMs] is the microphone's own power-on pop and DC offset
 *    settling; frames inside it are not judged at all, and the floor is not learned from them
 *    either (a loud pop would otherwise raise the floor above the driver's own voice);
 *  - **the shortest recording** — nothing ends before [minTotalMs], so a question that starts late
 *    is still captured;
 *  - **the seat belt after speech** — once the driver has been heard the recording lives at least
 *    [minAfterHeardMs] more, because a single short word (\"춥다\") must not be cut off by the
 *    silence rule the moment it ends.
 *
 * Three decisions fall out of it:
 *
 *  - **speech started** — two frames in a row above the threshold, so a door thud or a single click
 *    does not count as the driver speaking;
 *  - **done, silence** — nothing above the threshold for [silenceMs] of real time after speech
 *    started;
 *  - **done, limit** — the [maxMs] ceiling of real time was reached, whether anything was heard or
 *    not.
 *
 * No Android types, no clock of its own: the caller feeds frames with the time it read, which makes
 * every edge case (empty cabin, one word, speech that starts at 4.9 s, a HAL that dumps its buffer
 * at once) a unit test.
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
    private val floorFactor: Double = 2.4,
    /** v5.30 — the microphone's own start pop, ignored for judgement and for the floor. */
    private val warmupMs: Int = 250,
    /** v5.30 — the recording lives at least this long after the driver was first heard. */
    private val minAfterHeardMs: Int = 1_000,
    /** v5.30 — no recording is shorter than this, whatever the frames say. */
    private val minTotalMs: Int = 1_500,
    /**
     * v5.30 — the highest the learned floor may push the threshold.
     *
     * The floor is learned from the first 300 ms, and on this unit a start burst can land in that
     * window; without a ceiling a noisy window would put the bar above the driver's own voice and
     * the recording would end as "음성 없음" instead of the v5.29 "0.1초". A voice above this still
     * counts as speech, and the log line after the recording shows the floor it happened with.
     */
    private val maxFloorRms: Double = 3_000.0
) {

    /** What the caller does after one frame. */
    data class Step(
        /** False once the recording should end. */
        val listen: Boolean,
        /** True once the driver has been heard at least once. */
        val speechHeard: Boolean,
        /** Set when [listen] just became false: `"무음 1.2초"`, `"최대 5초"` … for the log. */
        val stopReason: String? = null,
        /**
         * v5.30 — this frame is inside the microphone's start pop: the recorder drops it from the
         * PCM too, so the hardware's burst of noise never reaches Gemini.
         */
        val settling: Boolean = false
    )

    private var frames = 0
    private var speechFramesUp = 0
    private var heard = false

    /** The real time the driver was first heard at; -1 until then. */
    private var heardAtMs = -1L

    /** The real time of the last frame above the threshold while [heard]. */
    private var lastLoudMs = 0L

    /** Real time the last frame was judged at; only the fallback clock uses it. */
    private var clockMs = 0L

    private var floorCount = 0
    private var floorReady = false

    /** The learned floor (the cabin's quietest frame), for tests and for the log line. */
    var floor: Double = 0.0
        private set

    /** The loudest frame after the pop window — the microphone's gain, in the log. */
    var peak: Double = 0.0
        private set

    /** Frames fed so far, for the log line after a recording. */
    val frameCount: Int get() = frames

    /** True once the driver has been heard. */
    val speechHeard: Boolean get() = heard

    /**
     * Feed one frame's RMS in order.
     *
     * @param elapsedMs real time since `AudioRecord.startRecording()`, from the recorder's
     *   `SystemClock.elapsedRealtime()`. A negative value means "no clock" and uses the frames'
     *   own length, which is what the tests written before v5.30 do.
     */
    fun feed(rms: Double, elapsedMs: Long = -1L): Step {
        frames++
        // The clock: the driver's seconds when the caller has them, the frames' own length when it
        // does not. It never goes backwards, so a stalled read cannot make the rules loop.
        clockMs = if (elapsedMs >= 0) maxOf(elapsedMs, clockMs) else frames.toLong() * frameMs

        // v5.30 — the start pop: not judged, not learned from, and dropped from the PCM by the
        // recorder. A loud pop inside the floor window would lift the bar over the driver's voice,
        // which is exactly how a recording ends as "음성 없음".
        if (clockMs < warmupMs) return Step(listen = true, speechHeard = heard, settling = true)

        // The floor: the quietest of the first 300 ms of judged frames. The quietest, not the
        // average — a voice or a door thud that lands inside the window can only be louder than the
        // cabin, so it must not raise the bar it is being judged against. A fixed count of frames
        // closes the window, so speech that starts at once is still measured against the cabin.
        if (!floorReady) {
            floor = if (floorCount == 0) rms else minOf(floor, rms)
            floorCount++
            if (floorCount * frameMs >= floorMs) floorReady = true
        }

        val threshold = maxOf(minRms, minOf(floor * floorFactor, maxFloorRms))
        val loud = rms >= threshold
        if (rms > peak) peak = rms

        if (loud) {
            speechFramesUp++
            if (speechFramesUp >= 2 && !heard) {
                heard = true
                heardAtMs = clockMs
            }
            if (heard) lastLoudMs = clockMs // speaking again clears the trailing gap
        } else {
            speechFramesUp = 0
        }

        val silenceElapsed = heard && clockMs - lastLoudMs >= silenceMs
        val afterSpeech = heard && clockMs - heardAtMs >= minAfterHeardMs
        if (silenceElapsed && afterSpeech && clockMs >= minTotalMs) {
            return Step(
                listen = false,
                speechHeard = true,
                stopReason = silenceLabel(silenceMs)
            )
        }
        if (clockMs >= maxMs) {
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
