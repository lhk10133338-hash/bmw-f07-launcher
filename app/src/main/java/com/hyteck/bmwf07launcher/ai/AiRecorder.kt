package com.hyteck.bmwf07launcher.ai

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.core.content.ContextCompat
import com.hyteck.bmwf07launcher.obd.ObdLog

/**
 * v5.29 (2026-12-08) — 16 kHz mono PCM from the unit's microphone, stopped by [AiVad].
 *
 * The design sends the driver's voice to Gemini as audio, so this is the only place the microphone
 * is read: no speech model, no transcription, just `AudioRecord` at the rate Gemini wants.
 *
 * What it takes care of:
 *
 *  - **the permission** is checked here, and a missing one becomes a sentence ("마이크 권한을 …"),
 *    not an exception — the standard build asks for it on the settings screen;
 *  - **the source** is `VOICE_RECOGNITION` first (the platform's own noise handling for a voice is
 *    what a question needs), and `MIC` when the unit refuses it; a source that fails to initialise
 *    is logged and the next is tried;
 *  - **the stop** is [AiVad]'s: maximum 5 s, or 1.2 s of silence once the driver was heard, so a
 *    one-word question does not wait out the ceiling;
 *  - **nothing leaks**: the record is stopped and released in `finally`, and every read is guarded.
 *
 * It blocks; [AiAssistant] calls it on its own thread.
 */
class AiRecorder(
    private val context: Context,
    private val vad: AiVad = AiVad()
) : AiSession.Recorder {

    /**
     * v5.29 — the microphone's level, 0..1, while a recording runs.
     *
     * The orb's LISTENING ring is drawn from this, so the driver can see the cabin is heard (and
     * see a dead microphone before the answer is a confused "못 들었어"). Called on the recording
     * thread about 50 times a second; the launcher posts it to the main thread.
     */
    var onLevel: ((Float) -> Unit)? = null

    override fun record(): AiSession.Capture {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return AiSession.Capture(error = "마이크 권한이 없어. 설정에서 마이크를 허용해 줘.")
        }
        val format = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(AiWav.SAMPLE_RATE)
            .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
            .build()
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
                ObdLog.add("AI 마이크 생성 실패 (source $candidate, ${t.javaClass.simpleName})")
                null
            }
            if (created == null) continue
            if (created.state != AudioRecord.STATE_INITIALIZED) {
                ObdLog.add("AI 마이크 초기화 실패 (source $candidate)")
                runCatching { created.release() }
                continue
            }
            record = created
            source = candidate
            break
        }
        if (record == null) return AiSession.Capture(error = "마이크를 열지 못했어. 다시 불러 줘.")

        ObdLog.add("AI 마이크 열기 — ${if (source == MediaRecorder.AudioSource.VOICE_RECOGNITION) "VOICE_RECOGNITION" else "MIC"}, 16kHz mono")

        val samples = ShortArray(frameSamples)
        val pcm = ByteArray(maxBytes)
        var written = 0
        var heard = false
        var reason = ""
        val startedAt = android.os.SystemClock.elapsedRealtime()
        try {
            record.startRecording()
            while (true) {
                val read = record.read(samples, 0, frameSamples)
                if (read <= 0) {
                    reason = "마이크 읽기 실패 ($read)"
                    break
                }
                val rms = AiWav.rms(samples, read)
                runCatching { onLevel?.invoke((rms / LEVEL_SCALE).toFloat().coerceIn(0f, 1f)) }
                val step = vad.feed(rms * FRAME_GAIN)
                if (step.speechHeard) heard = true
                written += AiWav.toPcm16le(samples, read, pcm, written)
                if (!step.listen) {
                    reason = step.stopReason.orEmpty()
                    break
                }
                if (written >= pcm.size - 2) {
                    reason = "최대 ${vad.maxMs / 1000}초"
                    break
                }
            }
        } catch (t: Throwable) {
            ObdLog.add("AI 녹음 오류 — ${t.javaClass.simpleName}")
            reason = "오류 ${t.javaClass.simpleName}"
        } finally {
            runCatching { record.stop() }
            runCatching { record.release() }
        }
        val ms = (android.os.SystemClock.elapsedRealtime() - startedAt).toInt()
        val trimmed = if (written == pcm.size) pcm else pcm.copyOf(written)
        return AiSession.Capture(
            pcm = trimmed,
            heardSpeech = heard && written > 0,
            ms = ms,
            reason = reason
        )
    }

    companion object {
        /** 20 ms frames: short enough for a 1.2 s silence rule to be precise. */
        private const val FRAME_MS = 20

        /**
         * A car cabin mic with `VOICE_RECOGNITION` is quiet: the platform's own processing trims
         * the level before an app sees it, and 12 dB of gain puts ordinary speech back over the
         * VAD's floor without amplifying an idle engine to look like a voice.
         */
        private const val FRAME_GAIN = 4.0

        /** Where the orb's ring reaches full: ordinary speech at arm's length in a car. */
        private const val LEVEL_SCALE = 4_000.0

        private val SOURCES = intArrayOf(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            MediaRecorder.AudioSource.MIC
        )
    }
}
