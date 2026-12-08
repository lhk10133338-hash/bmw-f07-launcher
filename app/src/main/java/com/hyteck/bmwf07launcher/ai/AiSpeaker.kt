package com.hyteck.bmwf07launcher.ai

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.hyteck.bmwf07launcher.obd.ObdLog
import java.util.Locale
import java.util.UUID

/**
 * v5.29 (2026-12-08) — the answer, out loud in Korean.
 *
 * The unit is a Chinese-firmware head unit, so a Korean voice is not guaranteed: the design says so
 * (*"이 올인원은 중국 펌웨어라 한국어 음성이 없을 수 있으므로"*). This class therefore asks before it
 * promises anything — `isLanguageAvailable(KOREAN)` — and reports `false` rather than speaking
 * something unintelligible; the launcher then shows the same sentence on the screen, and the
 * settings screen lists the engines the unit does have ([describe]).
 *
 * The text-to-speech engine is created once and reused: the first turn pays its start-up, the next
 * ones speak at once. `utteranceId` is unique per call so a late `onDone` from a cancelled sentence
 * can never finish the wrong turn.
 */
class AiSpeaker(private val context: Context) : AiSession.Speaker {

    private var tts: TextToSpeech? = null
    private var initialising = false
    private var ready = false
    private var initFailed = false
    private var koreanVoice: Boolean? = null

    /** Utterances waiting for an engine that is still starting (one at most in practice). */
    private val pending = ArrayList<Pair<String, (Boolean) -> Unit>>()

    private val main = Handler(Looper.getMainLooper())

    /** The utterance currently being spoken, and the guard that ends it if `onDone` never comes. */
    private var currentId: String? = null
    private var currentDone: ((Boolean) -> Unit)? = null
    private var currentGuard: Runnable? = null

    override fun speak(text: String, done: (Boolean) -> Unit) {
        if (text.isBlank()) {
            done(false)
            return
        }
        if (initFailed) {
            done(false)
            return
        }
        if (!ready) {
            pending.add(text to done)
            ensureEngine()
            return
        }
        if (koreanVoice == false) {
            // The engine exists but has no Korean: say nothing rather than mispronounce it. The
            // launcher prints the answer instead (Outcome.spoken == false).
            ObdLog.add("TTS 한국어 음성 없음 — 화면 표시로 대체")
            done(false)
            return
        }
        speakNow(text, done)
    }

    /** Does the unit have an engine that claims Korean? `null` until the engine has started. */
    fun hasKorean(): Boolean? = koreanVoice

    /** True once the engine started successfully — the settings screen shows this. */
    fun isReady(): Boolean = ready

    /**
     * One line for the settings screen: the engines the unit reports and whether Korean is among
     * their languages. This is the answer to *"이 올인원에 한국어 TTS 엔진이 있는지"*, readable in the
     * car without a log dump.
     */
    fun describe(): String {
        val engines = runCatching { tts?.engines }.getOrNull() ?: runCatching {
            TextToSpeech(context, null).let { probe ->
                val list = probe.engines
                runCatching { probe.shutdown() }
                list
            }
        }.getOrNull().orEmpty()
        val names = engines.joinToString(", ") { "${it.label}(${it.name})" }
        val lang = when (koreanVoice) {
            true -> "한국어 음성 사용 가능"
            false -> "한국어 음성 없음 — 대답은 화면에 표시"
            null -> "한국어 음성 확인 중"
        }
        return if (names.isBlank()) {
            "TTS 엔진 없음 · $lang"
        } else {
            "TTS 엔진: $names · $lang"
        }
    }

    /** Stops anything being said (called when the launcher goes away). */
    fun shutdown() {
        runCatching { tts?.stop() }
        runCatching { tts?.shutdown() }
        tts = null
        ready = false
        initialising = false
        val waiting = ArrayList(pending)
        pending.clear()
        for ((_, done) in waiting) runCatching { done(false) }
        finishCurrent(false)
    }

    // ------------------------------------------------------------------ engine

    private fun ensureEngine() {
        if (ready || initialising || initFailed) return
        initialising = true
        val listener = TextToSpeech.OnInitListener { status ->
            initialising = false
            if (status != TextToSpeech.SUCCESS) {
                initFailed = true
                ready = false
                ObdLog.add("TTS 시작 실패 (status $status) — 화면 표시로 대체")
                val waiting = ArrayList(pending)
                pending.clear()
                for ((_, done) in waiting) runCatching { done(false) }
                return@OnInitListener
            }
            ready = true
            val engine = tts
            val result = runCatching { engine?.setLanguage(Locale.KOREAN) }.getOrNull()
            koreanVoice = result != null && result != TextToSpeech.LANG_MISSING_DATA &&
                result != TextToSpeech.LANG_NOT_SUPPORTED
            ObdLog.add("TTS 준비 — 한국어 ${if (koreanVoice == true) "가능" else "없음"}")
            val waiting = ArrayList(pending)
            pending.clear()
            for ((text, done) in waiting) {
                if (koreanVoice == true) speakNow(text, done) else done(false)
            }
        }
        tts = try {
            TextToSpeech(context.applicationContext, listener)
        } catch (t: Throwable) {
            initFailed = true
            initialising = false
            ObdLog.add("TTS 생성 실패 — ${t.javaClass.simpleName}")
            val waiting = ArrayList(pending)
            pending.clear()
            for ((_, done) in waiting) runCatching { done(false) }
            null
        }
        tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                if (utteranceId != currentId) return
                ObdLog.add("AI 발화 시작 — TTS")
            }

            override fun onDone(utteranceId: String?) {
                if (utteranceId != currentId) return
                finishCurrent(true)
            }

            @Deprecated("the framework still calls the int form on older engines")
            override fun onError(utteranceId: String?) {
                if (utteranceId != currentId) return
                finishCurrent(false)
            }

            override fun onError(utteranceId: String?, errorCode: Int) {
                if (utteranceId != currentId) return
                ObdLog.add("TTS 오류 ($errorCode)")
                finishCurrent(false)
            }

            override fun onStop(utteranceId: String?, interrupted: Boolean) {
                if (utteranceId != currentId) return
                finishCurrent(false)
            }
        })
    }

    private fun speakNow(text: String, done: (Boolean) -> Unit) {
        val engine = tts
        if (engine == null) {
            done(false)
            return
        }
        finishCurrent(false) // a previous sentence is replaced, and its caller told
        val id = UUID.randomUUID().toString()
        currentId = id
        currentDone = done
        val params = android.os.Bundle().apply {
            putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1.0f)
        }
        val queued = try {
            engine.speak(text, TextToSpeech.QUEUE_FLUSH, params, id)
        } catch (t: Throwable) {
            ObdLog.add("TTS 발화 실패 — ${t.javaClass.simpleName}")
            TextToSpeech.ERROR
        }
        if (queued != TextToSpeech.SUCCESS) {
            finishCurrent(false)
            return
        }
        // A sentence whose `onDone` never arrives must not leave the orb in SPEAKING: 150 ms per
        // character plus five seconds is generous for Korean at the default rate.
        val guard = Runnable {
            if (currentId == id) {
                ObdLog.add("TTS 완료 신호 없음 — 다음으로")
                finishCurrent(false)
            }
        }
        currentGuard = guard
        main.postDelayed(guard, text.length * 150L + 5_000L)
    }

    private fun finishCurrent(ok: Boolean) {
        currentGuard?.let { main.removeCallbacks(it) }
        currentGuard = null
        currentId = null
        val done = currentDone
        currentDone = null
        if (done != null) runCatching { done(ok) }
    }
}
