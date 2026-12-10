package com.hyteck.bmwf07launcher.ai

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import com.hyteck.bmwf07launcher.obd.ObdLog
import java.util.Locale

/**
 * v5.34 (2026-12-10) — *"비엠아"* heard without a finger on the screen.
 *
 * ### Why this engine and not an offline keyword model
 *
 * The first choice was an offline keyword spotter (sherpa-onnx / Vosk / Porcupine): small, silent,
 * no network, no cost. Checked on 2026-12-10 before writing a line of this class:
 *
 *  - **sherpa-onnx** ships keyword-spotting models trained on Chinese (wenetspeech) and English
 *    (gigaspeech) only; a Korean keyword has no model, and training one is not something a build can
 *    do;
 *  - **Porcupine** needs a Picovoice Access Key and a `.ppn` keyword generated in the driver's own
 *    account — that is the driver's console, not this build;
 *  - **Vosk** has a Korean model, but it is ~80 MB to bundle and a speech model, not a keyword
 *    spotter: it would decode every word in the cabin to find three syllables.
 *
 * So the engine here is Android's own [SpeechRecognizer] — present or absent on this unit, and the
 * one thing this class must never do is pretend. [available] is checked before anything starts, and
 * [status] prints what is true, so the settings screen says *"음성인식 서비스 없음"* on a unit that
 * cannot do it instead of the driver wondering why the orb never wakes.
 *
 * ### The one rule that matters: the microphone is never shared
 *
 * The driver's brief is explicit — *"AI 대화가 시작되면 상시 호출어 마이크 리스너를 즉시
 * 중지·해제해서 AiRecorder와 마이크 충돌이 절대 나지 않게"*. Every path honours it:
 *
 * ```
 *  LauncherActivity.onResume  → start()        (switch on, permission, engine available)
 *  orb / key / card           → pause("대화")   ← the recogniser is closed BEFORE the recorder opens
 *  AI turn back to IDLE       → resume()        (a moment later, so the recorder is truly done)
 *  LauncherActivity.onPause   → pause("화면 밖")
 *  LauncherActivity.onDestroy → shutdown()      (recogniser destroyed, not just stopped)
 * ```
 *
 * [pause] does not merely stop listening: it calls `cancel()` and lets the session end, and [resume]
 * waits [RESUME_DELAY_MS] before starting a new one, because the AI's recording thread closes the
 * microphone a few milliseconds after it reports IDLE.
 *
 * ### What the driver may notice
 *
 * The system recogniser is not a keyword spotter: each session listens for a phrase, and many
 * engines play a short beep when one starts. That is why this is a **switch** ([Settings.aiWake],
 * off by default since v5.35) — one tap turns it off — and why the trip through [AiWakeWord]
 * tolerates 비엠아 / BMR / 비엠알 / BM아 alike: a session that hears the call word in any of those
 * spellings wakes the assistant, so the driver rarely has to repeat himself into a session that
 * just beeped.
 *
 * ### v5.35 — the loop this class must never make (2026-12-10)
 *
 * The car's report was *"무한 반복으로 생각하고 대답하고 생각하고 대답하고 무한 반복"*: one wake led to a
 * turn, the turn ended, the listener opened again and heard something (the tail of the answer, the
 * music resuming, the cabin), woke again, and the assistant answered into the next turn without
 * anybody asking. Two things were feeding it, and both are closed here:
 *
 *  1. **The callbacks that arrive after `cancel()`.** `SpeechRecognizer.cancel()` does not stop the
 *     session silently: `onError(ERROR_CLIENT)` and `onResults` are delivered on the main thread a
 *     moment later, and each of them used to call [scheduleRetry] and open a fresh session — after a
 *     wake that had already handed the microphone to [AiRecorder]. [wake] now sets `paused` **before**
 *     it touches the recogniser and drops every queued callback
 *     (`removeCallbacksAndMessages(null)`), and [onResults]/[onError]/[scheduleRetry]/[openSession]
 *     all refuse while `paused` or `!wanted`, so no path can reopen a session between a wake and the
 *     turn's own IDLE.
 *  2. **The answer's own sound.** `resume()` used to reopen the microphone 350 ms after IDLE — while
 *     the TTS tail and the resumed player were still in the cabin. It is [RESUME_DELAY_MS] (2 s) now,
 *     and the matcher only accepts the full call word ([AiWakeWord]), so a song or a sentence that is
 *     not the driver calling cannot start a turn.
 */
class AiWakeListener(
    private val context: Context,
    /** Called on the main thread when the call word was heard; the argument is what was heard. */
    private val onWake: (String) -> Unit,
    private val log: (String) -> Unit = { line -> ObdLog.add(line) }
) {

    private val main = Handler(Looper.getMainLooper())

    /** The driver (or the activity's lifecycle) wants the call word heard. */
    private var wanted = false

    /** A turn is being recorded or answered: the microphone belongs to [AiRecorder]. */
    private var paused = false

    /** A recogniser session is open right now. */
    private var listening = false

    private var recognizer: SpeechRecognizer? = null
    private var errorsInARow = 0
    private var lastStartAt = 0L

    /** One call per session: a partial result and its final one must not start two turns. */
    private var triggered = false

    @Volatile
    private var status: String = STATUS_OFF

    /** A sentence for the settings screen: what this listener is doing, or why it cannot. */
    fun status(): String = status

    /** True while a session is open — the settings screen and the log both read it. */
    fun isListening(): Boolean = listening

    /** Whether this unit has a recogniser at all. False means the switch cannot do anything. */
    fun available(): Boolean =
        runCatching { SpeechRecognizer.isRecognitionAvailable(context.applicationContext) }
            .getOrDefault(false)

    /**
     * Starts listening (or answers why not). True when a session was opened or is already open.
     *
     * Called from the activity's `onResume` and from the settings switch; safe to call twice.
     */
    fun start(): Boolean {
        wanted = true
        paused = false
        if (!available()) {
            status = STATUS_NO_ENGINE
            log("호출어 — 이 기기에 음성인식 서비스가 없어 켤 수 없음")
            return false
        }
        openSession("시작")
        return true
    }

    /** The driver turned the switch off. */
    fun stop() {
        wanted = false
        paused = false
        closeSession("꺼짐")
        status = STATUS_OFF
    }

    /**
     * Yields the microphone until [resume] — the AI's own recording is about to open it.
     *
     * Idempotent and immediate: [recognizer] is cancelled here, on the calling (main) thread, before
     * the AI's worker thread has done anything with the microphone.
     */
    fun pause(reason: String) {
        if (paused) return
        paused = true
        closeSession("잠시 끔 — $reason")
        status = "대화 중 — 잠시 꺼짐"
    }

    /** The turn is over: listen for the call word again, a beat later than the recorder closes. */
    fun resume() {
        if (!wanted || !paused) return
        paused = false
        if (!available()) {
            status = STATUS_NO_ENGINE
            return
        }
        main.postDelayed({ if (wanted && !paused) openSession("다시 시작") }, RESUME_DELAY_MS)
    }

    /** The launcher is going away: nothing of this may outlive it. */
    fun shutdown() {
        wanted = false
        paused = false
        closeSession("종료")
        main.post {
            runCatching { recognizer?.destroy() }
            recognizer = null
            status = STATUS_OFF
        }
    }

    // ------------------------------------------------------------------ sessions

    private fun openSession(reason: String) {
        if (!wanted || paused) return
        main.post {
            if (!wanted || paused || listening) return@post
            if (!available()) {
                status = STATUS_NO_ENGINE
                return@post
            }
            val engine = recognizer ?: create().also { recognizer = it }
            if (engine == null) {
                status = STATUS_NO_ENGINE
                return@post
            }
            lastStartAt = SystemClock.elapsedRealtime()
            listening = true
            triggered = false
            status = STATUS_LISTENING
            runCatching { engine.startListening(intent()) }.onFailure { t ->
                listening = false
                status = "시작하지 못했어 (${t.javaClass.simpleName})"
                log("호출어 — 시작 실패 ${t.javaClass.simpleName} ($reason)")
                scheduleRetry()
            }
        }
    }

    private fun closeSession(reason: String) {
        if (!listening) return
        listening = false
        val engine = recognizer
        main.post {
            runCatching { engine?.cancel() }
        }
        log("호출어 — 듣기 멈춤 ($reason)")
    }

    private fun create(): SpeechRecognizer? {
        val engine = runCatching {
            SpeechRecognizer.createSpeechRecognizer(context.applicationContext)
        }.getOrNull() ?: run {
            log("호출어 — 음성인식기 생성 실패")
            return null
        }
        engine.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: android.os.Bundle?) {
                status = STATUS_LISTENING
                errorsInARow = 0
            }

            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit

            override fun onEndOfSpeech() {
                // The engine has the sentence; the result (or an error) follows on this thread.
                status = "알아듣는 중"
            }

            override fun onPartialResults(partialResults: android.os.Bundle?) {
                // v5.34 — a call word can be spotted before the sentence ends, which is what makes
                // an always-on listener feel instant.
                // v5.35 — but never once this listener has given the microphone away.
                if (!wanted || paused) return
                val heard = transcripts(partialResults)
                if (AiWakeWord.said(heard)) wake(heard)
            }

            override fun onResults(results: android.os.Bundle?) {
                // v5.35 — a result that arrives after `pause()`/`cancel()` is the session we already
                // ended, not a reason to listen again: this is where the car's loop was born.
                if (!wanted || paused) return
                if (!listening) return
                listening = false
                val heard = transcripts(results)
                if (AiWakeWord.said(heard)) {
                    wake(heard)
                } else {
                    // Heard something else (or nothing): open the next session and keep quiet.
                    status = STATUS_LISTENING
                    scheduleRetry(delayMs = RESTART_QUICK_MS)
                }
            }

            override fun onError(error: Int) {
                // v5.35 — `cancel()` reports ERROR_CLIENT through this callback; before this guard
                // each of those errors scheduled the next session, i.e. the loop itself.
                if (!wanted || paused) return
                listening = false
                val name = errorName(error)
                status = "듣기 오류 — $name"
                log("호출어 — 오류 $error ($name)")
                when (error) {
                    // Nothing a restart can fix: the driver has to grant or install something.
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                        status = "마이크 권한이 없어 호출어를 못 들어"
                        wanted = false
                    }
                    SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
                    SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> {
                        status = "한국어 음성인식을 이 기기가 지원하지 않아"
                        wanted = false
                    }
                    else -> scheduleRetry()
                }
            }

            override fun onEvent(eventType: Int, params: android.os.Bundle?) = Unit
        })
        return engine
    }

    private fun wake(heard: String) {
        if (!wanted || paused || triggered) return
        // v5.35 — the microphone changes hands here, and this line is what makes it final: `paused`
        // is set before the recogniser is touched (so the [onError]/[onResults] callbacks that
        // `cancel()` is about to deliver are ignored), and every queued retry is dropped with the
        // messages behind it, so nothing can reopen a session while the AI's recorder owns the mic.
        paused = true
        triggered = true
        listening = false
        main.removeCallbacksAndMessages(null)
        status = "호출어를 들었어 — 대화 시작"
        log(AiWakeWord.heard(heard, matched = true))
        // The recogniser is closed *here*, before the AI's recorder can open its microphone: a
        // partial-result wake happens while the session is still running, and the driver's rule is
        // that the two never hold the microphone at once.
        val engine = recognizer
        runCatching { engine?.cancel() }
        main.post { onWake(heard) }
    }

    /** A pause before the next session; repeated errors back off instead of hammering the engine. */
    private fun scheduleRetry(delayMs: Long = 0L) {
        // v5.35 — the single gate every retry passes: no session is ever scheduled while the driver
        // has turned the listener off or a turn owns the microphone.
        if (!wanted || paused) return
        val delay = if (delayMs > 0L) delayMs else {
            errorsInARow++
            when {
                errorsInARow <= 2 -> RESTART_QUICK_MS
                errorsInARow <= 5 -> 2_000L
                else -> 5_000L
            }
        }
        val sinceStart = SystemClock.elapsedRealtime() - lastStartAt
        // A session that ended almost immediately is an engine refusing, not a quiet cabin.
        if (delayMs <= 0L && sinceStart < 400L) errorsInARow++
        main.postDelayed({ if (wanted && !paused) openSession("다시") }, delay)
    }

    private fun transcripts(bundle: android.os.Bundle?): String {
        val list = bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
        if (list.isNullOrEmpty()) return ""
        // The engine's first guess is the one it is most sure of; the others are kept in the log line.
        return list.joinToString(" / ")
    }

    private fun intent(): Intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        putExtra(RecognizerIntent.EXTRA_LANGUAGE, LOCALE)
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, LOCALE)
        putExtra(RecognizerIntent.EXTRA_ONLY_RETURN_LANGUAGE_PREFERENCE, LOCALE)
        putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
        putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
        // Short sessions: a call word is three syllables, and a long session would hold the mic
        // through every song in the car.
        putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1_200L)
        putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1_200L)
        putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 600L)
    }

    private fun errorName(error: Int): String = when (error) {
        SpeechRecognizer.ERROR_AUDIO -> "AUDIO"
        SpeechRecognizer.ERROR_CLIENT -> "CLIENT"
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "권한 없음"
        SpeechRecognizer.ERROR_NETWORK -> "네트워크"
        SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "네트워크 시간 초과"
        SpeechRecognizer.ERROR_NO_MATCH -> "못 알아들음"
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "인식기 사용 중"
        SpeechRecognizer.ERROR_SERVER -> "서버"
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "말 없음"
        SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED -> "한국어 미지원"
        SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> "한국어 없음"
        else -> "코드 $error"
    }

    private companion object {
        const val LOCALE = "ko-KR"

        /**
         * A beat after the AI reports IDLE, so `AiRecorder`'s microphone is truly closed.
         *
         * v5.35 — 350 ms was measured from the wrong thing: IDLE is posted when the turn ends, but
         * the answer's TTS tail and the player the AI resumed are still audible in the cabin, and the
         * recogniser caught them as a new call. Two seconds is long enough for both to pass.
         */
        const val RESUME_DELAY_MS = 2_000L

        /** The next session after a silent one — long enough not to spin, short enough to feel on. */
        const val RESTART_QUICK_MS = 250L

        const val STATUS_OFF = "꺼짐"
        const val STATUS_LISTENING = "\"비엠아\" 기다리는 중"
        const val STATUS_NO_ENGINE = "음성인식 서비스 없음 — 이 기기에서는 호출어를 쓸 수 없어"
    }
}
