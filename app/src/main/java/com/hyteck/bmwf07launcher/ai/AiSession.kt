package com.hyteck.bmwf07launcher.ai

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * v5.29 (2026-12-08) — one conversation with "비엠아", from the tap to the music coming back.
 *
 * The whole v5.29 feature is this sequence, and it is written as one blocking function on a worker
 * thread so that every step is in one place and in one order:
 *
 * ```
 *  tap
 *   → 음악이 나오고 있으면 일시정지            (pauseIfPlaying)
 *   → 녹음 (최대 5초 / 무음 1.2초 종료)        (AiRecorder + AiVad)
 *   → 음성이 없으면 "다시 불러줘"하고 끝
 *   → Gemini 에 오디오 + 차량 JSON 전송        (Gemini)
 *   → 한국어 TTS 로 대답                       (AiSpeaker)
 *   → IDLE + 아까 멈춘 음악만 다시 재생         (resume)
 * ```
 *
 * The order is the user's own requirement of 2026-12-08 21:59: the music that was playing when the
 * AI was called is paused, kept paused through the recording and the answer, and played again
 * **only if the AI is what paused it**. A car that was already silent is never made to sing, and a
 * failure at any step still returns to IDLE with the music restored — there is no path out of
 * [run] that leaves the driver without music.
 *
 * Every dependency is an interface ([Recorder], [Llm], [Speaker], [Media]) so the state machine,
 * the pause/resume rule and all six failure paths are unit tests ([AiSessionTest]) rather than
 * something only the car can prove.
 */
class AiSession(
    private val recorder: Recorder,
    private val llm: Llm,
    private val speaker: Speaker,
    private val media: Media,
    val carState: () -> AiCarState,
    private val precheck: String? = null,
    private val log: (String) -> Unit = {},
    /**
     * v5.31 — how long one sentence is waited for. A member so a test can prove that a speaker
     * which never answers still ends the turn (and releases the music) without waiting 40 s.
     */
    private val speakTimeoutMs: Long = SPEAK_TIMEOUT_MS
) {

    enum class Phase { IDLE, LISTENING, THINKING, SPEAKING }

    /** Everything the caller (the launcher's screen and its log) needs to know afterwards. */
    data class Outcome(
        val answer: String? = null,
        val spoken: Boolean = false,
        /** The Korean sentence said when the turn could not be answered; null on success. */
        val failure: String? = null,
        val pausedMusic: Boolean = false,
        val resumedMusic: Boolean = false,
        val captureMs: Int = 0,
        val captureReason: String = ""
    )

    /** The launcher's own state on screen; called on the worker thread that runs [run]. */
    var onPhase: ((Phase, String?) -> Unit)? = null

    /** What one recording produced. [error] is a sentence for the driver, not an exception. */
    data class Capture(
        val pcm: ByteArray = ByteArray(0),
        val heardSpeech: Boolean = false,
        /** Real time the microphone was open (`SystemClock.elapsedRealtime`), v5.30. */
        val ms: Int = 0,
        /** v5.30 — the PCM's own length: the audio Gemini will receive, in milliseconds. */
        val audioMs: Int = 0,
        val reason: String = "",
        val error: String? = null,
        /** v5.30 — the VAD's learned cabin floor and the loudest frame, for the log line. */
        val floorRms: Double = 0.0,
        val peakRms: Double = 0.0
    )

    fun interface Recorder {
        fun record(): Capture
    }

    fun interface Llm {
        fun ask(wav: ByteArray, systemPrompt: String): Gemini.Answer
    }

    fun interface Speaker {
        /** Speaks [text]; [done] is called once with true when it was heard to the end. */
        fun speak(text: String, done: (Boolean) -> Unit)
    }

    interface Media {
        /** Pauses whatever is playing; true when this call is what paused it. */
        fun pauseIfPlaying(): Boolean

        /** Resumes the player paused by [pauseIfPlaying]; true when a resume was sent. */
        fun resume(): Boolean
    }

    /**
     * Runs one turn. Never throws: a fault in any piece becomes a spoken sentence and an
     * [Outcome] that says what happened, because this runs on a thread whose exception ends the
     * launcher (the v5.27 lesson).
     */
    fun run(): Outcome {
        var paused = false
        try {
            // A missing key is answered before the microphone opens: one sentence now instead of
            // five seconds of recording that could not be sent anywhere.
            if (precheck != null) {
                log("AI 준비 안 됨 — $precheck")
                onPhase?.invoke(Phase.SPEAKING, precheck)
                val said = speak(precheck)
                return finish(false, null, Capture(), precheck, said)
            }
            onPhase?.invoke(Phase.LISTENING, null)
            paused = safe { media.pauseIfPlaying() } ?: false
            log(if (paused) "음악 일시정지 — 대화 시작" else "음악 정지 상태 — 그대로 둠")

            val capture = safe { recorder.record() }
                ?: Capture(error = "마이크를 열지 못했어. 설정에서 마이크 권한을 확인해 줘.")
            if (capture.error != null) return finish(paused, null, capture, capture.error)
            log(
                "녹음 끝 — 실제 ${seconds(capture.ms)}초, 오디오 ${seconds(capture.audioMs)}초, " +
                    (if (capture.heardSpeech) "음성 감지" else "음성 없음") +
                    (if (capture.reason.isNotBlank()) " (${capture.reason})" else "") +
                    " · floor ${capture.floorRms.toInt()} peak ${capture.peakRms.toInt()}"
            )
            if (!capture.heardSpeech || capture.pcm.isEmpty()) {
                return finish(paused, null, capture, "잘 못 들었어. 다시 불러 줘.")
            }

            onPhase?.invoke(Phase.THINKING, null)
            val state = safe { carState() } ?: AiCarState()
            val system = AiPrompt.systemPrompt(state)
            log("질문 전송 — ${Gemini.MODELS.first()}, 오디오 ${seconds(capture.audioMs)}초, 차량값 ${state.toJson()}")
            val answer = safe { llm.ask(AiWav.wrap(capture.pcm), system) }
                ?: Gemini.Answer.Failure(Gemini.Answer.Kind.NETWORK, "llm unavailable")

            val text = when (answer) {
                is Gemini.Answer.Text -> answer.text
                is Gemini.Answer.Failure -> {
                    log("Gemini 실패 — ${answer.kind} ${answer.detail}".trim())
                    return finish(paused, null, capture, answer.speech())
                }
            }
            log("응답 — ${text.take(140)}")

            onPhase?.invoke(Phase.SPEAKING, text)
            val spoken = speak(text)
            log(if (spoken) "발화 끝 — TTS" else "TTS 발화 실패 — 화면에만 표시")
            return finish(paused, text, capture, null, spoken)
        } catch (t: Throwable) {
            // Nothing here is expected to throw — every piece is guarded — but the last line of
            // defence must not be the process's crash handler.
            log("AI 처리 실패 — ${t.javaClass.simpleName}")
            return finish(paused, null, Capture(), "잠깐 문제가 생겼어. 다시 불러 줘.")
        }
    }

    /**
     * Says one sentence and waits for it, at most [SPEAK_TIMEOUT_MS].
     *
     * The TTS engine answers `onDone` on its own thread; a turn that hangs there would leave the
     * orb in SPEAKING and the music paused, so the wait is bounded and a timeout is treated as
     * "said as far as we can tell".
     */
    private fun speak(text: String): Boolean {
        val latch = CountDownLatch(1)
        var ok = false
        val delivered = safe {
            speaker.speak(text) { result -> ok = result; latch.countDown() }
            true
        } ?: false
        if (!delivered) return false
        if (!latch.await(speakTimeoutMs, TimeUnit.MILLISECONDS)) {
            log("TTS 응답 없음 — ${speakTimeoutMs / 1000}초 뒤 넘어감")
            return false
        }
        return ok
    }

    /** IDLE, the music the AI paused, and the outcome — in that order, whatever happened. */
    private fun finish(
        paused: Boolean,
        answer: String?,
        capture: Capture,
        failure: String?,
        spokenIn: Boolean = false
    ): Outcome {
        // A failure is said, not only shown: "잘 못 들었어" has to reach the driver while he is
        // looking at the road. The caller's own answer has been spoken already in the success path.
        var spoken = spokenIn
        if (failure != null && !spoken) {
            onPhase?.invoke(Phase.SPEAKING, failure)
            spoken = speak(failure)
        }
        onPhase?.invoke(Phase.IDLE, null)
        var resumed = false
        if (paused) {
            resumed = safe { media.resume() } ?: false
            log(if (resumed) "음악 재개 — 대화 끝" else "음악 재개 실패 — 직접 재생해 줘")
        }
        return Outcome(
            answer = answer,
            spoken = spoken,
            failure = failure,
            pausedMusic = paused,
            resumedMusic = resumed,
            captureMs = capture.ms,
            captureReason = capture.reason
        )
    }

    /** Runs [block], logging rather than propagating: the caller always gets an answer or `null`. */
    private inline fun <T> safe(block: () -> T): T? = try {
        block()
    } catch (t: Throwable) {
        log("AI 단계 오류 — ${t.javaClass.simpleName}: ${t.message ?: ""}".take(160))
        null
    }

    companion object {
        /** `1.8` — a duration for the log, in tenths, never the integer 0 of v5.29's bug. */
        fun seconds(ms: Int): String = "${ms / 1000}.${(ms % 1000) / 100}"

        /** A turn that has not finished speaking by now is abandoned; the orb returns to IDLE. */
        private const val SPEAK_TIMEOUT_MS = 40_000L

        /**
         * The single entry the launcher uses: pauses the music, records, asks, speaks, resumes.
         *
         * A blank key never reaches the microphone: the driver is told what is missing first, which
         * is one second instead of five wasted.
         */
        fun forCar(
            recorder: Recorder,
            llm: Llm,
            speaker: Speaker,
            media: Media,
            carState: () -> AiCarState,
            apiKey: String?,
            log: (String) -> Unit
        ): AiSession = AiSession(
            recorder = recorder,
            llm = llm,
            speaker = speaker,
            media = media,
            carState = carState,
            precheck = if (apiKey.isNullOrBlank()) {
                "제미나이 키가 아직 없어. 설정에서 넣어 줘."
            } else {
                null
            },
            log = log
        )
    }
}
