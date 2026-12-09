package com.hyteck.bmwf07launcher.ai

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * v5.29 (2026-12-08) — one conversation with "비엠아", from the tap to the music coming back.
 * v5.32 (2026-12-09) — the answer is no longer only a sentence: it can carry an order, and the
 * session is what runs it.
 *
 * The whole v5.29 feature is this sequence, and it is written as one blocking function on a worker
 * thread so that every step is in one place and in one order:
 *
 * ```
 *  tap
 *   → 음악이 나오고 있으면 일시정지            (pauseIfPlaying)
 *   → 녹음 (최대 5초 / 무음 1.2초 종료)        (AiRecorder + AiVad)
 *   → 음성이 없으면 "다시 불러줘"하고 끝
 *   → Gemini 에 오디오 + 차량 JSON 전송        (Gemini)   ← say + action 한 줄
 *   → 즉시 되는 일(내비·볼륨·화면·앱)을 먼저 실행 (Actuator)
 *   → 한국어 TTS 로 대답                       (AiSpeaker)
 *   → 음악 명령(다음곡·정지·재생)을 마지막에    (Media.command)
 *   → IDLE + 아까 멈춘 음악만 다시 재생         (resume)
 * ```
 *
 * The order is the user's own requirement of 2026-12-08 21:59: the music that was playing when the
 * AI was called is paused, kept paused through the recording and the answer, and played again
 * **only if the AI is what paused it**. A car that was already silent is never made to sing, and a
 * failure at any step still returns to IDLE with the music restored — there is no path out of
 * [run] that leaves the driver without music.
 *
 * ### Why the actions are split around the sentence (v5.32)
 *
 * Navigation, volume, brightness, the launcher's screen and app launches are instant and silent, so
 * they run **before** the sentence: if one fails, the driver is told what failed instead of hearing
 * "했어" about something that did not happen. The music commands are the opposite — sending
 * `KEYCODE_MEDIA_NEXT` before the TTS would play the next song *under* the assistant's voice — so
 * they run **after** it, and the resume of the paused player is theirs to decide:
 *
 *  - `media_pause` → the player the AI paused is left paused ([finish] is told not to resume);
 *  - `media_next` / `media_prev` → the player is resumed first, then the next/previous key goes out;
 *  - `media_play` → the paused player is started again.
 *
 * Every dependency is an interface ([Recorder], [Llm], [Speaker], [Media], [Actuator]) so the state
 * machine, the pause/resume rule, the order of the actions and all failure paths are unit tests
 * ([AiSessionTest], [com.hyteck.bmwf07launcher.AiControlTest]) rather than something only the car
 * can prove.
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
    private val speakTimeoutMs: Long = SPEAK_TIMEOUT_MS,
    /** v5.32 — the Android half of the actions; null on a build with no launcher screen. */
    private val actuator: Actuator? = null,
    /** v5.32 — the screen the driver is looking at, for the prompt ("홈", "계기판"). */
    private val screen: () -> String? = { null },
    /** v5.32 — whether music is playing right now, for the prompt. */
    private val playing: () -> Boolean = { false }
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
        val captureReason: String = "",
        /** v5.32 — the action that ran (`navi_route`, `media_next`, …), or null. */
        val action: String? = null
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

    /** The music commands that are not "the state the AI left it in". */
    enum class MediaCommand { NEXT, PREVIOUS, PLAY, PAUSE, TOGGLE }

    interface Media {
        /** Pauses whatever is playing; true when this call is what paused it. */
        fun pauseIfPlaying(): Boolean

        /** Resumes the player paused by [pauseIfPlaying]; true when a resume was sent. */
        fun resume(): Boolean

        /**
         * v5.32 — one transport command from the driver's voice.
         *
         * A default `false` so every fake written for v5.29 (a pause/resume pair and nothing else)
         * still compiles and still means "this build has no media control".
         */
        fun command(kind: MediaCommand): Boolean = false
    }

    /** What an action did. [speech] is said instead of the model's sentence when the action failed. */
    data class ActResult(
        val ok: Boolean,
        val note: String = "",
        val speech: String? = null
    )

    /**
     * v5.32 — the Android-side doer (navigation intents, volume, brightness, screens, apps).
     *
     * A single method: everything the model can ask for that is not the music arrives here, and the
     * result is one short line for the log plus an optional sentence for the driver.
     */
    fun interface Actuator {
        fun run(command: AiCommand): ActResult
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
            val screenName = safe { screen() }
            val musicPlaying = safe { playing() } ?: false
            val system = AiPrompt.systemPrompt(state, screen = screenName, playing = musicPlaying)
            log(
                "질문 전송 — ${Gemini.MODELS.first()}, 오디오 ${seconds(capture.audioMs)}초, " +
                    "차량값 ${state.toJson()}"
            )
            val answer = safe { llm.ask(AiWav.wrap(capture.pcm), system) }
                ?: Gemini.Answer.Failure(Gemini.Answer.Kind.NETWORK, "llm unavailable")

            val text = when (answer) {
                is Gemini.Answer.Text -> answer.text
                is Gemini.Answer.Failure -> {
                    log("Gemini 실패 — ${answer.kind} ${answer.detail}".trim())
                    return finish(paused, null, capture, answer.speech())
                }
            }
            log("응답 — ${text.take(160)}")

            // The reply is one JSON line: the sentence to say, and at most one action to run.
            val turn = AiAction.parse(text)
            val command = turn.command
            val isMedia = command != null && command.kind.isMedia
            // Instant, silent actions run now, so a failure is what the driver hears.
            val acted = if (command != null && !isMedia) {
                runActuator(command)
            } else {
                null
            }
            val say = when {
                acted != null && !acted.ok && !acted.speech.isNullOrBlank() -> acted.speech
                turn.say.isNotBlank() -> turn.say
                acted?.speech != null -> acted.speech
                // A reply with no `say` and no action still has to say something.
                else -> text
            }

            onPhase?.invoke(Phase.SPEAKING, say)
            var spoken = if (say.isBlank()) false else speak(say)
            log(if (spoken) "발화 끝 — TTS" else "TTS 발화 실패 — 화면에만 표시")

            // The music goes last, after the voice: a track must not start under the answer.
            var musicHandled = false
            var mediaResumed = false
            if (command != null && isMedia) {
                val result = runMedia(command, paused)
                musicHandled = result.handled
                mediaResumed = result.resumed
            }
            return finish(
                paused = paused,
                answer = say,
                capture = capture,
                failure = null,
                spokenIn = spoken,
                musicHandled = musicHandled,
                action = command?.kind?.wire,
                alreadyResumed = mediaResumed
            )
        } catch (t: Throwable) {
            // Nothing here is expected to throw — every piece is guarded — but the last line of
            // defence must not be the process's crash handler.
            log("AI 처리 실패 — ${t.javaClass.simpleName}")
            return finish(paused, null, Capture(), "잠깐 문제가 생겼어. 다시 불러 줘.")
        }
    }

    // --------------------------------------------------------------- actions

    /** Runs one non-music action; a throw is a failure line, never an ended turn. */
    private fun runActuator(command: AiCommand): ActResult {
        val executor = actuator
            ?: return ActResult(false, "액션 실행기 없음", speech = "그건 지금 할 수 없어.")
        val result = safe { executor.run(command) }
            ?: ActResult(false, "액션 오류")
        log(
            "AI 액션 — ${command.kind.wire} " +
                (if (result.ok) "완료" else "실패") +
                (if (result.note.isBlank()) "" else ": ${result.note}")
        )
        return result
    }

    /**
     * The music commands, after the sentence.
     *
     * [Music.handled] is true when this turn has already dealt with the music the AI paused, so
     * [finish] must not resume it again: `media_pause` keeps the silence the driver asked for, and
     * `media_next`/`media_prev`/`media_play` restore playback themselves.
     */
    private class Music(val handled: Boolean, val resumed: Boolean = false)

    private fun runMedia(command: AiCommand, paused: Boolean): Music {
        val kind = command.kind
        try {
            when (kind) {
                AiActionKind.MEDIA_PAUSE -> {
                    // Paused by the AI: nothing to send, and the silence stays after the turn.
                    if (paused) {
                        log("AI 음악 — 일시정지 유지 (AI가 멈춘 음악)")
                        return Music(handled = true)
                    }
                    val sent = media.command(MediaCommand.PAUSE)
                    log(if (sent) "AI 음악 — 일시정지" else "AI 음악 — 일시정지 실패")
                    return Music(handled = false)
                }

                AiActionKind.MEDIA_PLAY -> {
                    val ok = if (paused) media.resume() else media.command(MediaCommand.PLAY)
                    log(if (ok) "AI 음악 — 재생" else "AI 음악 — 재생 실패")
                    return Music(handled = true, resumed = ok)
                }

                AiActionKind.MEDIA_NEXT, AiActionKind.MEDIA_PREV -> {
                    // The music comes back first, then the key — the brief's order, so the player
                    // is playing (the new track) when the turn ends.
                    var resumed = false
                    if (paused) {
                        resumed = media.resume()
                        log(if (resumed) "AI 음악 — 재개 후 곡 이동" else "AI 음악 — 재개 실패")
                    }
                    val key = if (kind == AiActionKind.MEDIA_NEXT) {
                        MediaCommand.NEXT
                    } else {
                        MediaCommand.PREVIOUS
                    }
                    val ok = media.command(key)
                    log(if (ok) "AI 음악 — ${kind.wire}" else "AI 음악 — ${kind.wire} 실패")
                    return Music(handled = true, resumed = resumed)
                }

                AiActionKind.MEDIA_TOGGLE -> {
                    if (paused) {
                        val resumed = media.resume()
                        log("AI 음악 — 재개")
                        return Music(handled = true, resumed = resumed)
                    }
                    val ok = media.command(MediaCommand.TOGGLE)
                    log(if (ok) "AI 음악 — 재생/정지" else "AI 음악 — 재생/정지 실패")
                    return Music(handled = true)
                }

                else -> return Music(handled = false)
            }
        } catch (t: Throwable) {
            log("AI 음악 명령 실패 — ${t.javaClass.simpleName}")
            return Music(handled = false)
        }
    }

    // ---------------------------------------------------------------- speech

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
        spokenIn: Boolean = false,
        musicHandled: Boolean = false,
        action: String? = null,
        alreadyResumed: Boolean = false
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
        // v5.32 — a media command has already decided the music's fate this turn.
        if (paused && !musicHandled) {
            resumed = safe { media.resume() } ?: false
            log(if (resumed) "음악 재개 — 대화 끝" else "음악 재개 실패 — 직접 재생해 줘")
        }
        return Outcome(
            answer = answer,
            spoken = spoken,
            failure = failure,
            pausedMusic = paused,
            resumedMusic = resumed || alreadyResumed,
            captureMs = capture.ms,
            captureReason = capture.reason,
            action = action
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
            log: (String) -> Unit,
            actuator: Actuator? = null,
            screen: () -> String? = { null },
            playing: () -> Boolean = { false }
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
            log = log,
            actuator = actuator,
            screen = screen,
            playing = playing
        )
    }
}
