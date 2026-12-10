package com.hyteck.bmwf07launcher.ai

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.hyteck.bmwf07launcher.obd.ObdLog
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/**
 * v5.29 (2026-12-08) — the answer, out loud in Korean.
 * v5.33 (2026-12-10) — the answer is spoken by Gemini itself, and the unit's engine is the net
 * under it.
 * v5.34 (2026-12-10) — and it speaks in the voice the driver chose ([AiVoice], `Zephyr` by default).
 *
 * The unit is a Chinese-firmware head unit, so a Korean voice is not guaranteed, and the Google
 * TTS APK the driver tried to install was refused (system signature / architecture). v5.33
 * therefore asks [AiGeminiTts] for the sentence as audio first — `gemini-3.8-flash-tts`, voice
 * `Kore` — and plays those bytes on an [AudioTrack] on the music stream, which is the stream the
 * AI gate already paused and the one the unit's amplifier is certainly listening to.
 *
 * The order is the driver's: **Gemini first, the unit's engine a moment later**. A missing key, a
 * timeout, a `404`, an answer with no audio or a track that will not open all end the same way —
 * `speakLegacy`, the v5.29 path, which is also the whole behaviour on a unit with no key, and
 * which reports `false` instead of mispronouncing Korean when the engine has no Korean voice.
 *
 * One sentence at a time: a new [speak] cancels the previous Gemini fetch or playback before it
 * starts, and [shutdown] silences both paths. `utteranceId` stays unique per legacy call so a late
 * `onDone` from a cancelled sentence can never finish the wrong turn.
 *
 * v5.38 (2026-12-10) — the fallback stops sounding like a different person.
 *
 * The driver's report of v5.37: *"목소리가 바뀌고 섞인다"*. Two reasons, both fixed here and in
 * [AiGeminiTts]: a `429` on the larger speech model used to drop the sentence onto the unit's
 * engine (that model now hands over to the lite one), and when the unit's engine did speak it used
 * whatever voice, pitch and rate it was left with. The legacy path now picks a Korean voice of its
 * own (an on-device one first), pins [FALLBACK_PITCH] and [FALLBACK_RATE] for every utterance, and
 * writes the engine it really used — `기기 TTS (voice name)` — into [lastEngine] and the log, so the
 * settings screen can say which voice answered instead of a bare "기기 TTS".
 */
class AiSpeaker(
    private val context: Context,
    /**
     * v5.33 — the Gemini key to speak with, read per sentence so a key typed in the settings screen
     * takes effect on the very next answer. Null or blank → the unit's own TTS engine, as in v5.29.
     */
    private val geminiKey: (() -> String?)? = null,
    /**
     * v5.34 — the voice to read with, read per sentence for the same reason as [geminiKey]: the
     * driver picks `Zephyr`/`Leda`/`Aoede`/`Kore` in the settings screen and the very next answer
     * uses it. Unknown or blank → [AiGeminiTts.VOICE] (`Zephyr`).
     */
    private val voice: () -> String = { AiGeminiTts.VOICE }
) : AiSession.Speaker {

    /** The voice this build will ask for now — the settings screen shows it beside the choices. */
    fun voiceName(): String = AiVoice.of(runCatching { voice() }.getOrNull()).code

    // ------------------------------------------------------------- legacy engine

    private var tts: TextToSpeech? = null
    private var initialising = false
    private var ready = false
    private var initFailed = false
    private var koreanVoice: Boolean? = null

    /** Utterances waiting for an engine that is still starting (one at most in practice). */
    private val pending = ArrayList<Pair<String, (Boolean) -> Unit>>()

    private val main = Handler(Looper.getMainLooper())

    /** The legacy utterance currently being spoken, and the guard that ends it if `onDone` never comes. */
    private var currentId: String? = null
    private var currentDone: ((Boolean) -> Unit)? = null
    private var currentGuard: Runnable? = null

    // ------------------------------------------------------------- Gemini speech

    /** One in-flight synthesis+playback, cancelled by the next sentence or by [shutdown]. */
    private class Token {
        @Volatile
        var cancelled = false
    }

    @Volatile
    private var geminiToken: Token? = null

    @Volatile
    private var activeTrack: AudioTrack? = null

    /** What actually said the last sentence, for the settings screen. */
    @Volatile
    private var lastEngine: String = ""

    /** `"Gemini TTS (gemini-3.8-flash-tts, Zephyr)"`, `"기기 TTS"`, or `""` before the first turn. */
    fun lastEngine(): String = lastEngine

    override fun speak(text: String, done: (Boolean) -> Unit) {
        if (text.isBlank()) {
            done(false)
            return
        }
        val key = runCatching { geminiKey?.invoke() }.getOrNull()
        if (!key.isNullOrBlank()) {
            speakGemini(text, key, done)
            return
        }
        speakLegacy(text, done)
    }

    /** Does the unit have an engine that claims Korean? `null` until the engine has started. */
    fun hasKorean(): Boolean? = koreanVoice

    /** True once the engine started successfully — the settings screen shows this. */
    fun isReady(): Boolean = ready

    /**
     * One line for the settings screen: which voice answers now, the engines the unit reports and
     * whether Korean is among their languages. This is the answer to *"이 올인원에 한국어 TTS 엔진이
     * 있는지"*, readable in the car without a log dump.
     */
    fun describe(): String {
        val gemini = if (runCatching { geminiKey?.invoke() }.getOrNull().isNullOrBlank()) {
            "Gemini 키 없음 — 기기 TTS만"
        } else {
            "Gemini 직접 음성 ${AiVoice.of(voiceName()).label()} 사용 (실패하면 기기 TTS)"
        }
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
            false -> "한국어 음성 없음"
            null -> "한국어 음성 확인 중"
        }
        val engineLine = if (names.isBlank()) {
            "TTS 엔진 없음 · $lang"
        } else {
            "TTS 엔진: $names · $lang"
        }
        val said = lastEngine.takeIf { it.isNotBlank() }?.let { " · 마지막 발화: $it" }.orEmpty()
        return "$gemini · $engineLine$said"
    }

    /** Stops anything being said (called when the launcher goes away). */
    fun shutdown() {
        cancelGemini()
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

    // ------------------------------------------------------------- Gemini speech

    /**
     * Fetches the sentence as audio and plays it. The fetch and the playback both run off the main
     * thread (this is called from the AI worker); the caller's [done] is always called once, on the
     * main thread, and `false` means "it did not play — the caller may show it on screen instead".
     */
    private fun speakGemini(text: String, key: String, done: (Boolean) -> Unit) {
        cancelGemini()
        val token = Token()
        geminiToken = token
        val once = AtomicBoolean(false)
        val finish: (Boolean) -> Unit = { ok ->
            if (once.compareAndSet(false, true)) main.post { runCatching { done(ok) } }
        }
        val thread = Thread {
            val started = SystemClock.elapsedRealtime()
            val chosen = voiceName()
            val clip = runCatching { AiGeminiTts(key).synthesize(text, chosen) }.getOrNull()
            if (token.cancelled) {
                finish(false)
                return@Thread
            }
            if (clip == null) {
                // No Gemini voice this time: the unit's own engine answers immediately, as in v5.29.
                ObdLog.add("Gemini TTS 실패 — 기기 TTS로 대체")
                main.post {
                    if (token.cancelled) {
                        finish(false)
                    } else {
                        speakLegacy(text) { ok -> finish(ok) }
                    }
                }
                return@Thread
            }
            val made = SystemClock.elapsedRealtime() - started
            lastEngine = "Gemini TTS (${clip.model}, ${clip.voice})"
            ObdLog.add(
                "AI 발화 — Gemini TTS ${clip.model} · ${clip.voice} · ${clip.pcm.sampleRate}Hz · " +
                    "생성 ${made}ms · ${seconds(clip.durationMs())}초 분량"
            )
            val played = playPcm(clip.pcm, token)
            if (!played) ObdLog.add("Gemini TTS 재생 실패 (AudioTrack) — 기기 TTS로 대체")
            if (!played && !token.cancelled) {
                main.post { speakLegacy(text) { ok -> finish(ok) } }
                return@Thread
            }
            finish(played)
        }
        thread.isDaemon = true
        thread.name = "MN-TTS"
        runCatching { thread.start() }.onFailure {
            ObdLog.add("Gemini TTS 스레드 실패 — ${it.javaClass.simpleName}")
            finish(false)
        }
    }

    /**
     * Writes [pcm] to an [AudioTrack] on the music stream and waits for the queue to drain, so the
     * caller's "done" means the driver actually heard the end of the sentence.
     *
     * The format comes from the audio itself ([AiTtsAudio.Pcm]): Gemini answers 24 kHz mono 16-bit
     * today, but a changed rate plays at the right speed because the rate is read, not assumed.
     */
    private fun playPcm(pcm: AiTtsAudio.Pcm, token: Token): Boolean {
        if (pcm.bytes.isEmpty()) return false
        val channels = if (pcm.channels >= 2) AudioFormat.CHANNEL_OUT_STEREO else AudioFormat.CHANNEL_OUT_MONO
        val encoding = if (pcm.bits <= 8) AudioFormat.ENCODING_PCM_8BIT else AudioFormat.ENCODING_PCM_16BIT
        val minBuffer = runCatching { AudioTrack.getMinBufferSize(pcm.sampleRate, channels, encoding) }
            .getOrDefault(-1)
        val frameBytes = (pcm.channels * pcm.bits / 8).coerceAtLeast(1)
        // 250 ms of audio, or the device's own minimum — whichever the unit needs.
        val bufferSize = maxOf(minBuffer, pcm.sampleRate / 4 * frameBytes)
        val track = runCatching {
            AudioTrack(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
                AudioFormat.Builder()
                    .setEncoding(encoding)
                    .setSampleRate(pcm.sampleRate)
                    .setChannelMask(channels)
                    .build(),
                bufferSize,
                AudioTrack.MODE_STREAM,
                AudioManager.AUDIO_SESSION_ID_GENERATE
            )
        }.getOrNull() ?: return false
        if (track.state != AudioTrack.STATE_INITIALIZED) {
            runCatching { track.release() }
            return false
        }
        activeTrack = track
        var written = 0
        try {
            runCatching { track.play() }.getOrElse {
                runCatching { track.release() }
                activeTrack = null
                return false
            }
            while (written < pcm.bytes.size && !token.cancelled) {
                val chunk = minOf(WRITE_CHUNK, pcm.bytes.size - written)
                val sent = runCatching {
                    track.write(pcm.bytes, written, chunk, AudioTrack.WRITE_BLOCKING)
                }.getOrDefault(-1)
                if (sent <= 0) break
                written += sent
            }
            // The queue is still draining after the last write: wait it out (bounded by the audio's
            // own length) so the music resume does not cut the last syllable.
            val frames = written / frameBytes
            val deadline = SystemClock.elapsedRealtime() + pcm.durationMs() + 1_500L
            while (!token.cancelled &&
                runCatching { track.playbackHeadPosition }.getOrDefault(0) < frames &&
                SystemClock.elapsedRealtime() < deadline
            ) {
                runCatching { Thread.sleep(20) }
            }
            return !token.cancelled && written > 0
        } finally {
            runCatching { track.stop() }
            runCatching { track.release() }
            if (activeTrack === track) activeTrack = null
        }
    }

    /** Cancels a fetch or a playback that is still running; the old caller gets `false`. */
    private fun cancelGemini() {
        val token = geminiToken
        geminiToken = null
        token?.cancelled = true
        activeTrack?.let { track ->
            runCatching { track.pause() }
            runCatching { track.flush() }
        }
    }

    // ------------------------------------------------------------- legacy engine

    private fun speakLegacy(text: String, done: (Boolean) -> Unit) {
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
            // v5.38 — one voice, every sentence: the engine's Korean voice, its pitch and its rate
            // are chosen once and kept, instead of whatever the engine was last left with.
            val chosen = engine?.let { applyFallbackTuning(it) }
            ObdLog.add(
                "TTS 준비 — 한국어 ${if (koreanVoice == true) "가능" else "없음"}" +
                    (if (chosen.isNullOrBlank()) "" else " · 음성 $chosen") +
                    " · 피치 $FALLBACK_PITCH · 속도 $FALLBACK_RATE"
            )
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
                // v5.38 — the log names the engine and the tuning that actually spoke.
                ObdLog.add(
                    "AI 발화 시작 — ${legacyEngineName()} (피치 $FALLBACK_PITCH · 속도 $FALLBACK_RATE)"
                )
            }

            override fun onDone(utteranceId: String?) {
                if (utteranceId != currentId) return
                lastEngine = legacyEngineName()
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

    /**
     * v5.38 — the unit voice the fallback picked (`""` until the engine has answered).
     *
     * Kept so every sentence of a drive goes through the same voice, and so the log and the settings
     * screen can name it ([legacyEngineName]) instead of saying only `기기 TTS`.
     */
    private var fallbackVoiceName: String = ""

    /**
     * v5.38 — one Korean voice, one pitch, one rate for the unit's own engine.
     *
     * The car's report was *"목소리가 바뀌고 섞인다"*. When Gemini cannot speak (no key, both models
     * busy, no audio), the sentence lands here — and the engine's own defaults are not a fixed thing:
     * a unit whose Korean data came with a Chinese firmware may have several voices, and it keeps
     * whatever pitch and rate were last set on it. The Korean voice of the engine is therefore chosen
     * once (an on-device one first — a network voice would fail in a tunnel) and pitch and rate are
     * re-applied before every sentence, so the fallback sounds like one voice for the whole drive.
     *
     * @return the voice name that was chosen, or `""` when the engine lists none.
     */
    private fun applyFallbackTuning(engine: TextToSpeech): String {
        if (fallbackVoiceName.isBlank()) {
            val korean = runCatching {
                val voices = engine.voices
                voices?.firstOrNull {
                    it.locale.language == Locale.KOREAN.language && !it.isNetworkConnectionRequired
                } ?: voices?.firstOrNull { it.locale.language == Locale.KOREAN.language }
            }.getOrNull()
            if (korean != null) {
                runCatching { engine.voice = korean }
                fallbackVoiceName = korean.name.orEmpty()
            }
        }
        runCatching { engine.setPitch(FALLBACK_PITCH) }
        runCatching { engine.setSpeechRate(FALLBACK_RATE) }
        return fallbackVoiceName
    }

    /** `기기 TTS (ko-kr-x-ism…)`, or plain `기기 TTS` when the engine named no voice (v5.38). */
    private fun legacyEngineName(): String =
        fallbackVoiceName.takeIf { it.isNotBlank() }?.let { "기기 TTS ($it)" } ?: "기기 TTS"

    private fun speakNow(text: String, done: (Boolean) -> Unit) {
        val engine = tts
        if (engine == null) {
            done(false)
            return
        }
        finishCurrent(false) // a previous sentence is replaced, and its caller told
        // v5.38 — the tuning is re-applied for every sentence: an engine that reloaded its voice
        // data (or another app that changed it) must not be able to change how the answer sounds.
        applyFallbackTuning(engine)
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

    /** `4.7` — a duration for the log, in seconds with one decimal. */
    private fun seconds(ms: Int): String = "${ms / 1000}.${(ms % 1000) / 100}"

    internal companion object {
        /** 4 KB per write: small enough that a cancel takes effect within a few milliseconds. */
        const val WRITE_CHUNK = 4096

        /**
         * v5.38 — the fallback engine's fixed tuning.
         *
         * A touch above the engine's own 1.0 pitch keeps the unit's voice nearer Gemini's bright
         * `Zephyr` than its flat default, and an unchanged rate keeps Korean at the speed the engine
         * was built for; both are re-applied before every sentence (see [applyFallbackTuning]).
         */
        const val FALLBACK_PITCH = 1.05f
        const val FALLBACK_RATE = 1.0f
    }
}
