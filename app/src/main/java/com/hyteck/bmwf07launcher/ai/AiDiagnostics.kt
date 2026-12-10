package com.hyteck.bmwf07launcher.ai

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.hyteck.bmwf07launcher.data.Settings
import com.hyteck.bmwf07launcher.obd.ObdLog
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * v5.29 (2026-12-08) — the settings screen's *"AI 연결 · TTS 테스트"* button.
 *
 * One press answers the three questions the driver would otherwise have to drive to find out:
 *
 *  1. **Is the key good?** — one short text round trip to Gemini, with the model name and the
 *     milliseconds it took (the answer is proof, not a guess).
 *  2. **Does this unit speak Korean?** — the TTS engines it reports and whether a Korean voice is
 *     among them, then a spoken sentence, so the driver hears it in the car.
 *  3. **Is the microphone allowed?** — the permission state, since a denied microphone makes every
 *     call fail with a sentence that is easy to mistake for a broken key.
 *
 * The result is a short multi-line report for the settings screen and the app log. The key itself
 * never appears — [AiKey.status] prints a mask.
 */
object AiDiagnostics {

    /** Runs the checks on a thread of its own; [onDone] is called on the main thread. */
    fun run(context: Context, typedKey: String?, onDone: (String) -> Unit) {
        val app = context.applicationContext
        val main = Handler(Looper.getMainLooper())
        Thread {
            val report = StringBuilder()
            try {
                if (!typedKey.isNullOrBlank()) {
                    AiSecrets.save(app, typedKey)
                    report.append("키 저장 — ").append(AiSecrets.mask(typedKey)).append('\n')
                }
                val key = AiKey.effective(app)
                report.append("Gemini: ").append(if (key.isNullOrBlank()) "키 없음" else AiKey.status(app))
                    .append('\n')

                val speaker = AiSpeaker(
                    app,
                    geminiKey = { AiKey.effective(app) },
                    voice = { Settings(app).aiVoice }
                )
                // v5.34 — which of the four voices this test is about to use in the car.
                report.append("목소리: ").append(AiVoice.of(speaker.voiceName()).label()).append('\n')
                try {
                    val answer = if (key.isNullOrBlank()) {
                        null
                    } else {
                        val started = SystemClock.elapsedRealtime()
                        val result = Gemini(key).ping(AiPrompt.systemPrompt(AiCarState()))
                        val ms = SystemClock.elapsedRealtime() - started
                        when (result) {
                            is Gemini.Answer.Text -> {
                                // v5.32 — the reply is one JSON line (say + action); the report and
                                // the TTS check want the sentence inside it.
                                val said = AiAction.parse(result.text).say.ifBlank { result.text }
                                report.append("연결 OK — ").append(result.model)
                                    .append(", ").append(ms).append("ms\n")
                                    .append("대답: ").append(said).append('\n')
                                ObdLog.add("AI 테스트 — 연결 OK (${result.model}, ${ms}ms)")
                            }
                            is Gemini.Answer.Failure -> {
                                report.append("연결 실패 — ").append(result.kind)
                                    .append(if (result.detail.isNotBlank()) " (${result.detail})" else "")
                                    .append('\n')
                                ObdLog.add("AI 테스트 — 연결 실패 ${result.kind} ${result.detail}".trim())
                            }
                        }
                        result
                    }

                    val microphone = ContextCompat.checkSelfPermission(app, Manifest.permission.RECORD_AUDIO) ==
                        PackageManager.PERMISSION_GRANTED
                    report.append("마이크: ").append(if (microphone) "허용됨" else "권한 없음 — 설정의 버튼으로 허용")
                        .append('\n')

                    val text = (answer as? Gemini.Answer.Text)
                        ?.let { AiAction.parse(it.text).say.ifBlank { it.text } }
                        ?: "음성 테스트야. 잘 들려?"
                    val latch = CountDownLatch(1)
                    var spoken = false
                    val delivered = runCatching {
                        speaker.speak(text) { ok -> spoken = ok; latch.countDown() }
                    }.isSuccess
                    if (delivered) latch.await(15, TimeUnit.SECONDS)
                    report.append("TTS: ").append(speaker.describe()).append('\n')
                    report.append(
                        if (spoken) "TTS 발화 OK — 방금 소리 났어 (${speaker.lastEngine().ifBlank { "?" }})"
                        else "TTS 발화 실패 — 방금 소리가 안 났어 (대답은 화면에 표시돼)"
                    )
                    if (!spoken) ObdLog.add("AI 테스트 — TTS 발화 실패")
                } finally {
                    speaker.shutdown()
                }
            } catch (t: Throwable) {
                report.append("테스트 실패 — ").append(t.javaClass.simpleName)
                ObdLog.add("AI 테스트 실패 — ${t.javaClass.simpleName}")
            }
            val text = report.toString().trim()
            main.post { onDone(text) }
        }.apply { isDaemon = true }.start()
    }
}
