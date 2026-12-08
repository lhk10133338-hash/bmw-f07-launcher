package com.hyteck.bmwf07launcher.ai

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.hyteck.bmwf07launcher.obd.ObdLog

/**
 * v5.29 (2026-12-08) — 16 kHz mono PCM from the unit's microphone, stopped by [AiVad].
 * v5.30 (2026-12-09) — a fresh VAD per recording, the driver's seconds as the clock, `MIC` first.
 *
 * The design sends the driver's voice to Gemini as audio, so this is the only place the microphone
 * is read: no speech model, no transcription, just `AudioRecord` at the rate Gemini wants.
 *
 * What it takes care of:
 *
 *  - **the permission** is checked here, and a missing one becomes a sentence ("마이크 권한을 …"),
 *    not an exception — the standard build asks for it on the settings screen;
 *  - **the source** is `MIC` first (v5.30): the Topway 올인원's `VOICE_RECOGNITION` path is the one
 *    that ends a recording after a tenth of a second — the platform's voice processing on this HAL
 *    hands out its buffer at once — while the plain microphone is the source every unit's hardware
 *    is built around. `VOICE_RECOGNITION` stays as the fallback for a unit that refuses `MIC`, and
 *    the line in the log names the one that was opened;
 *  - **the state** is new every time (v5.30): each [record] makes its own [AiVad], so the second
 *    question does not inherit the first one's floor, silence count or \"heard\" flag;
 *  - **the clock** is `SystemClock.elapsedRealtime()` (v5.30): the stop rule is fed the driver's
 *    real seconds, because on this HAL a frame is not twenty milliseconds (v5.29 ended at 0.1초);
 *  - **the first 250 ms** are the microphone's start pop: the VAD does not judge them and they are
 *    dropped from the PCM, so the hardware's burst never reaches Gemini as the question;
 *  - **the loop is paced** (v5.30): a read that arrives far ahead of the wall clock makes the loop
 *    wait, so a HAL that dumps two seconds of buffer at start cannot compress the 5 s ceiling;
 *  - **the level** is written to the log after every recording (v5.30): floor, peak, frames and the
 *    audio length, so the car's screenshot says whether the microphone gain is enough;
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

    override fun record(): AiSession.Capture {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return AiSession.Capture(error = "마이크 권한이 없어. 설정에서 마이크를 허용해 줘.")
        }
        // v5.30 — one VAD per recording. Held as a field until v5.29, the second question started
        // with the first one's \"heard\" already true and its silence already counted.
        val vad = AiVad()
        val frameSamples = AiWav.SAMPLE_RATE * FRAME_MS / 1000
        val maxBytes = AiWav.SAMPLE_RATE * 2 * vad.maxMs / 1000 + 2

        var record: AudioRecord? = null
        var source = -1
        for (candidate in SOURCES) {
            val min = AudioRecord.getMinBufferSize(
                AiWav.SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            val bufferBytes = maxOf(min, frameSamples * 2 * 8)
            val created = try {
                AudioRecord(candidate, AiWav.SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, bufferBytes)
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
            record = created
            source = candidate
            break
        }
        if (record == null) return AiSession.Capture(error = "마이크를 열지 못했어. 다시 불러 줘.")

        ObdLog.add("AI 마이크 열기 — ${sourceName(source)}, 16kHz mono")

        val samples = ShortArray(frameSamples)
        val pcm = ByteArray(maxBytes)
        var written = 0
        var reason = ""
        val startedAt = SystemClock.elapsedRealtime()
        try {
            record.startRecording()
            while (true) {
                val read = record.read(samples, 0, frameSamples)
                if (read <= 0) {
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
        return AiSession.Capture(
            pcm = trimmed,
            heardSpeech = heard && written > 0,
            ms = ms,
            audioMs = audioMs,
            reason = reason,
            floorRms = vad.floor,
            peakRms = vad.peak
        )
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

        /**
         * v5.30 — `MIC` first. The 올인원's `VOICE_RECOGNITION` path is what v5.29 opened and what
         * the car's log shows stopping after 0.1초; the plain microphone is the source the hardware
         * is built around, and it is the one a cabin recording is meant to use.
         */
        private val SOURCES = intArrayOf(
            MediaRecorder.AudioSource.MIC,
            MediaRecorder.AudioSource.VOICE_RECOGNITION
        )

        private fun sourceName(source: Int): String = when (source) {
            MediaRecorder.AudioSource.MIC -> "MIC"
            MediaRecorder.AudioSource.VOICE_RECOGNITION -> "VOICE_RECOGNITION"
            else -> "source $source"
        }
    }
}
