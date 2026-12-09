package com.hyteck.bmwf07launcher.ai

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.hyteck.bmwf07launcher.obd.ObdLog
import java.util.concurrent.atomic.AtomicInteger

/**
 * v5.29 (2026-12-08) — 16 kHz mono PCM from the unit's microphone, stopped by [AiVad].
 * v5.30 (2026-12-09) — a fresh VAD per recording, the driver's seconds as the clock, `MIC` first.
 * v5.31 (2026-12-09) — the second turn's microphone: the audio route is corrected before every
 * recording, four sources in a fixed order, and one automatic fallback when the first one is dead.
 *
 * The design sends the driver's voice to Gemini as audio, so this is the only place the microphone
 * is read: no speech model, no transcription, just `AudioRecord` at the rate Gemini wants.
 *
 * What it takes care of:
 *
 *  - **the permission** is checked here, and a missing one becomes a sentence ("마이크 권한을 …"),
 *    not an exception — the standard build asks for it on the settings screen;
 *  - **the audio route** is corrected before the microphone opens (v5.31): `AudioManager.mode` must
 *    be `MODE_NORMAL` and the microphone must not be muted. The 올인원's own voice app leaves the
 *    unit in a call-like mode with the mic muted after the first question, and the second turn then
 *    records zeros — both are set back here, and the log says what was changed;
 *  - **the source order** is `MIC`, `VOICE_RECOGNITION`, `DEFAULT`, `CAMCORDER` (v5.31). `MIC` is
 *    first because the Topway `VOICE_RECOGNITION` path is the one that ends a recording after a
 *    tenth of a second (v5.30), and the other two are the routes a HAL that refuses `MIC` on its
 *    second open still answers on;
 *  - **one automatic fallback** (v5.31): if the first source ends with `read <= 0`, or with a
 *    second or more of all-zero frames (`peakRms < 30.0` — a muted microphone, not a quiet cabin),
 *    the record is stopped and released, 120 ms pass, and the next source is tried once. The log
 *    names both sources and the reason, so the car's screenshot says which route worked;
 *  - **the state** is new every time (v5.30): each [record] makes its own [AiVad], so the second
 *    question does not inherit the first one's floor, silence count or "heard" flag;
 *  - **the clock** is `SystemClock.elapsedRealtime()` (v5.30): the stop rule is fed the driver's
 *    real seconds, because on this HAL a frame is not twenty milliseconds (v5.29 ended at 0.1초);
 *  - **the first 250 ms** are the microphone's start pop: the VAD does not judge them and they are
 *    dropped from the PCM, so the hardware's burst never reaches Gemini as the question;
 *  - **the loop is paced** (v5.30): a read that arrives far ahead of the wall clock makes the loop
 *    wait, so a HAL that dumps two seconds of buffer at start cannot compress the 5 s ceiling;
 *  - **the level** is written to the log after every recording (v5.30, one line per turn in
 *    v5.31): turn number, source, floor, peak, frames and the audio length, so the car's screenshot
 *    says whether the microphone gain is enough;
 *  - **nothing leaks**: the record is stopped and released in `finally`, and every read is guarded.
 *
 * It blocks; [AiAssistant] calls it on its own thread.
 */
class AiRecorder(
    private val context: Context
) : AiSession.Recorder {

    /**
     * v5.29 — the microphone's level, 0..1, while a recording runs.
     *
     * The orb's LISTENING ring is drawn from this, so the driver can see the cabin is heard (and
     * see a dead microphone before the answer is a confused \"못 들었어\"). Called on the recording
     * thread about 50 times a second; the launcher posts it to the main thread.
     */
    var onLevel: ((Float) -> Unit)? = null

    /**
     * v5.31 — how many times this process has recorded. The log names the turn (\"2회차\") because
     * the driver's report is about turns: the first one works, the next ones do not.
     */
    private val turns = AtomicInteger(0)

    override fun record(): AiSession.Capture {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return AiSession.Capture(error = "마이크 권한이 없어. 설정에서 마이크를 허용해 줘.")
        }
        val turn = turns.incrementAndGet()
        prepareAudio(turn)

        var from = 0
        var tries = 0
        var result: Attempt? = null
        while (tries < MAX_TRIES) {
            val opened = open(from)
            if (opened == null) break
            val attempt = capture(opened, turn, if (tries == 0) null else result?.source)
            result = attempt
            val next = opened.index + 1
            if (!attempt.dead || next > SOURCES.lastIndex || tries + 1 >= MAX_TRIES) break
            ObdLog.add(
                "AI 마이크 폴백 ${turn}회차 — ${sourceName(opened.source)} " +
                    "${reasonOf(attempt)} → ${sourceName(SOURCES[next])}, " +
                    "${FALLBACK_PAUSE_MS}ms 뒤 재시도"
            )
            runCatching { Thread.sleep(FALLBACK_PAUSE_MS) }
            from = next
            tries++
        }
        return result?.capture ?: AiSession.Capture(error = "마이크를 열지 못했어. 다시 불러 줘.")
    }

    // ------------------------------------------------------------------ audio route

    /**
     * v5.31 — the unit's audio state, set right before every recording.
     *
     * `MODE_IN_COMMUNICATION` (or any mode other than `MODE_NORMAL`) routes the microphone through
     * the call path, and a muted microphone returns zeros; both are what a voice assistant's own
     * app can leave behind on this firmware. Changing them needs `MODIFY_AUDIO_SETTINGS`, which the
     * manifest holds; a refusal is logged rather than thrown, because the recording may still work.
     */
    private fun prepareAudio(turn: Int) {
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        if (audio == null) {
            ObdLog.add("AI 마이크 준비 ${turn}회차 — 오디오 서비스 없음")
            return
        }
        val notes = StringBuilder()
        val mode = runCatching { audio.mode }.getOrDefault(AudioManager.MODE_NORMAL)
        if (mode != AudioManager.MODE_NORMAL) {
            val changed = runCatching {
                audio.mode = AudioManager.MODE_NORMAL
                true
            }.getOrDefault(false)
            notes.append("mode $mode → NORMAL").append(if (changed) "" else " (보정 실패)")
        }
        val mute = runCatching { audio.isMicrophoneMute }.getOrDefault(false)
        if (mute) {
            val cleared = runCatching {
                audio.isMicrophoneMute = false
                true
            }.getOrDefault(false)
            if (notes.isNotEmpty()) notes.append(" · ")
            notes.append("마이크 음소거 해제").append(if (cleared) "" else " (해제 실패)")
        }
        ObdLog.add(
            "AI 마이크 준비 ${turn}회차 — " +
                (if (notes.isEmpty()) "mode NORMAL, 음소거 아님" else notes.toString())
        )
    }

    // ---------------------------------------------------------------------- sources

    /** One open `AudioRecord`: the object, its place in [SOURCES] and its `MediaRecorder` value. */
    private class Opened(val record: AudioRecord, val index: Int, val source: Int)

    /**
     * Opens the first source at or after [from] that reaches `STATE_INITIALIZED`.
     *
     * The walk is what makes `MIC` on a HAL that refuses it cost nothing: the next candidate is
     * tried at once, and the log line names each refusal. `null` means no source opened at all.
     *
     * `RECORD_AUDIO` is checked at the top of [record], before this is ever reached; lint cannot
     * follow the call into here, hence the suppression.
     */
    @SuppressLint("MissingPermission")
    private fun open(from: Int): Opened? {
        val frameSamples = AiWav.SAMPLE_RATE * FRAME_MS / 1000
        for (index in from until SOURCES.size) {
            val candidate = SOURCES[index]
            val min = AudioRecord.getMinBufferSize(
                AiWav.SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            val bufferBytes = maxOf(min, frameSamples * 2 * 8)
            val created = try {
                AudioRecord(
                    candidate, AiWav.SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, bufferBytes
                )
            } catch (t: Throwable) {
                ObdLog.add("AI 마이크 생성 실패 (${sourceName(candidate)}, ${t.javaClass.simpleName})")
                null
            }
            if (created == null) continue
            if (created.state != AudioRecord.STATE_INITIALIZED) {
                ObdLog.add("AI 마이크 초기화 실패 (${sourceName(candidate)})")
                runCatching { created.release() }
                continue
            }
            return Opened(created, index, candidate)
        }
        return null
    }

    // -------------------------------------------------------------------- recording

    /** One recording's worth of PCM, the source it came from, and whether the mic was dead. */
    private class Attempt(
        val capture: AiSession.Capture,
        val source: Int,
        val readFailed: Boolean
    ) {
        /**
         * v5.31 — a second or more of frames that are all (near) zero. A cabin is never that
         * quiet: an idle engine, a fan and the ADC's own noise floor are well above 30. Zeros mean
         * the microphone is muted or the HAL handed over an empty buffer, and another source is
         * worth one try.
         */
        val zeroSilence: Boolean
            get() = capture.audioMs >= MIN_ZERO_MS && capture.peakRms < ZERO_PEAK_RMS

        /** True when this capture says nothing about the cabin: the next source may. */
        val dead: Boolean
            get() = capture.error == null && (readFailed || zeroSilence)
    }

    private fun capture(opened: Opened, turn: Int, fallbackFrom: Int?): Attempt {
        val record = opened.record
        val frameSamples = AiWav.SAMPLE_RATE * FRAME_MS / 1000
        val vad = AiVad()
        val maxBytes = AiWav.SAMPLE_RATE * 2 * vad.maxMs / 1000 + 2
        ObdLog.add(
            "AI 녹음 ${turn}회차 — ${sourceName(opened.source)}, 16kHz mono" +
                (if (fallbackFrom != null) " (폴백: ${sourceName(fallbackFrom)} 무응답)" else "")
        )

        val samples = ShortArray(frameSamples)
        val pcm = ByteArray(maxBytes)
        var written = 0
        var reason = ""
        var readFailed = false
        val startedAt = SystemClock.elapsedRealtime()
        try {
            record.startRecording()
            while (true) {
                val read = record.read(samples, 0, frameSamples)
                if (read <= 0) {
                    readFailed = true
                    reason = "마이크 읽기 실패 ($read)"
                    break
                }
                val now = SystemClock.elapsedRealtime() - startedAt
                val rms = AiWav.rms(samples, read)
                runCatching { onLevel?.invoke((rms / LEVEL_SCALE).toFloat().coerceIn(0f, 1f)) }
                val step = vad.feed(rms * FRAME_GAIN, now)
                // v5.30 — the start pop is dropped, not written: on this unit the first reads are
                // the HAL's own burst, and a second of it in the WAV is not the question.
                if (!step.settling) {
                    written += AiWav.toPcm16le(samples, read, pcm, written)
                }
                if (!step.listen) {
                    reason = step.stopReason.orEmpty()
                    break
                }
                if (written >= pcm.size - 2) {
                    reason = "버퍼 가득 (${AiWav.durationMs(written) / 1000}초)"
                    break
                }
                // v5.30 — pacing: while the buffer we have just read is far ahead of the wall
                // clock, wait for it. A HAL that dumps its whole buffer at start would otherwise
                // fill the 5 s ceiling in half a second.
                val lead = AiWav.durationMs(written) - now
                if (lead > PACE_LEAD_MS) {
                    runCatching { Thread.sleep(minOf(lead, PACE_MAX_MS)) }
                }
            }
        } catch (t: Throwable) {
            ObdLog.add("AI 녹음 오류 — ${t.javaClass.simpleName}")
            reason = "오류 ${t.javaClass.simpleName}"
        } finally {
            runCatching { record.stop() }
            runCatching { record.release() }
        }
        val ms = (SystemClock.elapsedRealtime() - startedAt).toInt()
        val audioMs = AiWav.durationMs(written)
        val heard = vad.speechHeard
        val trimmed = if (written == pcm.size) pcm else pcm.copyOf(written)
        val capture = AiSession.Capture(
            pcm = trimmed,
            heardSpeech = heard && written > 0,
            ms = ms,
            audioMs = audioMs,
            reason = reason,
            floorRms = vad.floor,
            peakRms = vad.peak
        )
        ObdLog.add(
            "AI 녹음 ${turn}회차 결과 — ${sourceName(opened.source)} · 실제 " +
                "${AiSession.seconds(ms)}초 · 오디오 ${AiSession.seconds(audioMs)}초 · " +
                (if (capture.heardSpeech) "음성 감지" else "음성 없음") +
                (if (reason.isNotBlank()) " ($reason)" else "") +
                " · floor ${vad.floor.toInt()} peak ${vad.peak.toInt()}" +
                " · ${vad.frameCount}프레임"
        )
        return Attempt(capture, opened.source, readFailed)
    }

    /** Why a capture is being retried, in the words of the log line. */
    private fun reasonOf(attempt: Attempt): String = when {
        attempt.readFailed -> attempt.capture.reason.ifBlank { "읽기 실패" }
        attempt.zeroSilence -> "무음 ${attempt.capture.audioMs / 1000}초 (peak ${attempt.capture.peakRms.toInt()})"
        else -> attempt.capture.reason
    }

    companion object {
        /** 20 ms frames: short enough for a 1.2 s silence rule to be precise. */
        private const val FRAME_MS = 20

        /**
         * A car cabin mic is quiet: the platform's processing trims the level before an app sees
         * it, and 12 dB of gain puts ordinary speech back over the VAD's floor without amplifying
         * an idle engine to look like a voice.
         */
        private const val FRAME_GAIN = 4.0

        /** Where the orb's ring reaches full: ordinary speech at arm's length in a car. */
        private const val LEVEL_SCALE = 4_000.0

        /** How far a read may run ahead of the wall clock before the loop waits for it. */
        private const val PACE_LEAD_MS = 400

        /** One wait at a time, so a stop is never held back by the pacing. */
        private const val PACE_MAX_MS = 40L

        /** v5.31 — the HAL needs a moment between closing one source and opening the next. */
        private const val FALLBACK_PAUSE_MS = 120L

        /** v5.31 — one fallback, so a dead unit costs two recordings and not four. */
        private const val MAX_TRIES = 2

        /** v5.31 — a peak under this over a second or more means the microphone was muted. */
        private const val ZERO_PEAK_RMS = 30.0

        /** v5.31 — the silence has to be at least this long to be the microphone's fault. */
        private const val MIN_ZERO_MS = 1_000

        /**
         * v5.31 — the four routes, in the order they are tried.
         *
         * `MIC` first: the 올인원's `VOICE_RECOGNITION` path is what v5.29 opened and what the car's
         * log shows stopping after 0.1초, and the plain microphone is the source the hardware is
         * built around. `DEFAULT` and `CAMCORDER` are the two that a HAL which refuses `MIC` on its
         * second open still answers on — the v5.30 log's second turn came back all zeros from the
         * first two.
         */
        private val SOURCES = intArrayOf(
            MediaRecorder.AudioSource.MIC,
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            MediaRecorder.AudioSource.DEFAULT,
            MediaRecorder.AudioSource.CAMCORDER
        )

        private fun sourceName(source: Int): String = when (source) {
            MediaRecorder.AudioSource.MIC -> "MIC"
            MediaRecorder.AudioSource.VOICE_RECOGNITION -> "VOICE_RECOGNITION"
            MediaRecorder.AudioSource.DEFAULT -> "DEFAULT"
            MediaRecorder.AudioSource.CAMCORDER -> "CAMCORDER"
            else -> "source $source"
        }
    }
}
