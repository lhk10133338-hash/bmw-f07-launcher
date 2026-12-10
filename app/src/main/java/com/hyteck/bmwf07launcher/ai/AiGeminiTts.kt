package com.hyteck.bmwf07launcher.ai

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Base64

/**
 * v5.33 (2026-12-10) — the answer in Gemini's own voice.
 *
 * The unit refused to install the Google TTS APK (system-signature / architecture), and the
 * driver's requirement was explicit: *"Gemini API 직접 음성(TTS) 출력"* — no separate TTS app.
 * So the sentence that [Gemini] wrote is sent back to Google as text and comes back as audio.
 *
 * ### The model and voice, measured with the driver's key (2026-12-10 00:16)
 *
 * `GET /v1beta/models` offered four speech models; each was asked for the same Korean sentence
 * with `responseModalities: ["AUDIO"]`:
 *
 *  - `gemini-3.8-flash-tts`          — **2.9–3.3 s**, `audio/wav`, 24 kHz mono 16-bit, 5–7 s of
 *    speech: the one this build asks for;
 *  - `gemini-3.8-flash-lite-tts`     — **2.2 s**, the same 24 kHz WAV: the fallback when a project
 *    does not have the larger one, or when that one is busy (`404`, `429`, `5xx` — v5.38);
 *  - `gemini-2.5-flash-preview-tts`  — 33 s for the same sentence: unusable in a car;
 *  - `gemini-3.1-flash-tts-preview`  — 22 s, and it answers raw `audio/L16;rate=24000`: also out.
 *
 * The voice is **Zephyr** (v5.34), the bright one: v5.33 shipped **Kore**, the Korean-capable
 * prebuilt voice, and the driver's report from the car was *"목소리가 너무 저 톤이라 밝은 목소리로
 * 바꿔줘"*. All four voices in [AiVoice] answered the same Korean sentence with `audio/wav` on
 * 2026-12-10 (Zephyr 2.7 s, Leda 2.6 s, Aoede 2.7 s); the `429`s between them were the free tier's
 * ten-requests-a-day cap on this model, not a blocked voice name. The voice is a parameter of
 * [synthesize] and comes from the driver's choice in the settings screen ([AiVoice]), so
 * `Zephyr`, `Leda`, `Aoede` and `Kore` can all be picked without touching the rest of this class.
 *
 * `audio/wav` is returned whole, header included, and [AiTtsAudio.parse] reads the rate and channel
 * count out of that header instead of assuming them; the raw `audio/L16` shape (the 2.5/preview
 * models, or a generation that stops wrapping it) is wrapped into the same 44-byte container, so
 * the player has one input shape.
 *
 * The key is sent in a header (`x-goog-api-key`), never in the URL, the same rule as [Gemini];
 * a blank key or any failure returns `null` at once so [AiSpeaker] can fall back to the unit's own
 * engine without the driver noticing a wait.
 */
class AiGeminiTts(private val apiKey: String) {

    /** One synthesised sentence: the audio and what made it, for the log line. */
    data class Clip(
        val pcm: AiTtsAudio.Pcm,
        val model: String,
        val voice: String = VOICE
    ) {
        /** Length of the audio in milliseconds — the log line and the playback guard both use it. */
        fun durationMs(): Int = pcm.durationMs()
    }

    /** Why a synthesis produced nothing; `null` from [synthesize] means "fall back". */
    private sealed class Reply {
        data class Audio(val clip: Clip) : Reply()

        /**
         * This model could not answer this time, but the next one may: its name is not in the
         * project's catalogue (`404`), or it is busy (`429` quota, `5xx`). v5.38 — `429` used to end
         * the attempt at once, which is how the driver heard Gemini's voice for a few sentences and
         * then the unit's own engine for the rest of the drive.
         */
        data class HandOver(val detail: String) : Reply()

        /** Nothing to gain from asking another model: report and let the caller fall back. */
        data class Failed(val detail: String) : Reply()
    }

    /**
     * Asks for [text] as speech, walking [MODELS] on a `404`, and returns `null` for every other
     * failure — the caller's fallback is the unit's TTS engine.
     *
     * v5.38 — a model that is busy hands over to the next one instead of giving up. The driver's
     * report was *"목소리가 바뀌고 섞인다"*: the free tier's ten-requests-a-day cap answers `429` on
     * `gemini-3.8-flash-tts` while `gemini-3.8-flash-lite-tts` is a separate quota, so the rest of
     * the drive was spoken by the unit's own engine — a different voice every sentence after the
     * tenth. Both models failing still falls back ([speakLegacy] in [AiSpeaker]), and that path now
     * pins its pitch and rate so the fallback sounds like one voice too.
     */
    fun synthesize(text: String, voice: String = VOICE): Clip? {
        val sentence = text.trim()
        if (apiKey.isBlank() || sentence.isEmpty()) return null
        var lastDetail = ""
        for (model in MODELS) {
            when (val reply = post(model, buildRequest(sentence, voice))) {
                is Reply.Audio -> return reply.clip
                is Reply.HandOver -> {
                    lastDetail = reply.detail
                    // One line per hand-over: the car's log then says which model refused.
                    log("Gemini TTS ${reply.detail} — 다음 모델로")
                    continue
                }
                is Reply.Failed -> {
                    lastDetail = reply.detail
                    break
                }
            }
        }
        if (lastDetail.isNotEmpty()) log("Gemini TTS 실패 — $lastDetail")
        return null
    }

    /** The `generateContent` body speech wants: the sentence, and the audio shape. */
    fun buildRequest(text: String, voice: String = VOICE): String {
        val parts = JSONArray().put(JSONObject().put("text", text))
        return JSONObject().apply {
            put(
                "contents",
                JSONArray().put(
                    JSONObject().apply {
                        put("role", "user")
                        put("parts", parts)
                    }
                )
            )
            put(
                "generationConfig",
                JSONObject().apply {
                    put("responseModalities", JSONArray().put("AUDIO"))
                    put(
                        "speechConfig",
                        JSONObject().put(
                            "voiceConfig",
                            JSONObject().put(
                                "prebuiltVoiceConfig",
                                JSONObject().put("voiceName", voice)
                            )
                        )
                    )
                }
            )
        }.toString()
    }

    // ----------------------------------------------------------------- the wire

    private fun post(model: String, body: String): Reply {
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(endpoint(model)).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("x-goog-api-key", apiKey)
            }
            connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            if (code !in 200..299) {
                val detail = connection.errorStream?.use { readAll(it) }.orEmpty()
                val status = statusOf(detail)
                return if (handOverOn(code)) {
                    Reply.HandOver(
                        ("HTTP $code $model" + if (status.isEmpty()) "" else " ($status)").trim()
                    )
                } else {
                    Reply.Failed("HTTP $code $model $status".trim())
                }
            }
            val json = connection.inputStream?.use { readAll(it) }.orEmpty()
            val audio = inlineAudio(json)
            if (audio == null) {
                Reply.Failed("no audio in response")
            } else {
                val pcm = AiTtsAudio.parse(audio.first, audio.second)
                if (pcm == null) Reply.Failed("unreadable audio ${audio.first}") else Reply.Audio(Clip(pcm, model))
            }
        } catch (e: java.net.SocketTimeoutException) {
            Reply.Failed("timeout")
        } catch (e: java.io.IOException) {
            Reply.Failed(e.javaClass.simpleName)
        } catch (t: Throwable) {
            Reply.Failed(t.javaClass.simpleName)
        } finally {
            runCatching { connection?.disconnect() }
        }
    }

    private fun readAll(input: java.io.InputStream): String {
        val out = ByteArrayOutputStream(4096)
        val buffer = ByteArray(4096)
        while (true) {
            val read = input.read(buffer)
            if (read <= 0) break
            out.write(buffer, 0, read)
        }
        return out.toString("UTF-8")
    }

    /** The first `inlineData` part: its mime type and its decoded bytes. */
    private fun inlineAudio(body: String): Pair<String, ByteArray>? {
        val root = runCatching { JSONObject(body) }.getOrNull() ?: return null
        val candidates = root.optJSONArray("candidates") ?: return null
        for (i in 0 until candidates.length()) {
            val parts = candidates.optJSONObject(i)
                ?.optJSONObject("content")
                ?.optJSONArray("parts")
                ?: continue
            for (p in 0 until parts.length()) {
                val inline = parts.optJSONObject(p)?.optJSONObject("inlineData") ?: continue
                val data = inline.optString("data", "")
                if (data.isBlank()) continue
                val bytes = runCatching { Base64.getDecoder().decode(data) }.getOrNull() ?: continue
                if (bytes.isEmpty()) continue
                return inline.optString("mimeType", AiTtsAudio.MIME_WAV) to bytes
            }
        }
        return null
    }

    private fun statusOf(body: String): String =
        runCatching {
            JSONObject(body).optJSONObject("error")?.optString("status", "").orEmpty()
        }.getOrDefault("")

    /** The log sink; a lambda so a unit test can read the failure without an Android log. */
    private var logger: (String) -> Unit = { line -> com.hyteck.bmwf07launcher.obd.ObdLog.add(line) }

    /** Test seam: 5.33's unit tests never talk to Google, but the failure line is worth checking. */
    internal fun onLog(sink: (String) -> Unit): AiGeminiTts = apply { logger = sink }

    private fun log(line: String) {
        runCatching { logger(line) }
    }

    companion object {
        /**
         * The speech models to try, fastest-and-best first. `gemini-2.5-flash-preview-tts` and
         * `gemini-3.1-flash-tts-preview` are in the live catalogue but took 22–33 s for a
         * five-second sentence on 2026-12-10, so they are deliberately not in this list.
         */
        val MODELS = listOf("gemini-3.8-flash-tts", "gemini-3.8-flash-lite-tts")

        /**
         * The voice a call uses when the driver has not chosen one: [AiVoice.DEFAULT] (`Zephyr`).
         * A caller that reads the settings passes its own name to [synthesize] instead.
         */
        const val VOICE = "Zephyr"

        fun endpoint(model: String): String =
            "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent"

        /**
         * v5.38 — the codes that mean "ask the next model" rather than "give up":
         *
         *  - `404` — this project does not have the model (the v5.33 rule, kept);
         *  - `429` — the free tier's ten-requests-a-day cap on *this* model, while the lite model
         *    keeps its own quota ([MODELS]);
         *  - `500`/`502`/`503`/`504` — the model is busy or the gateway timed out. A car cannot wait
         *    for a retry on the same model, but the next one may answer inside the same budget.
         *
         * Everything else (`400` — a bad voice name, `401`/`403` — a key the project does not know)
         * fails at once: asking a second model would only spend the driver's wait twice.
         */
        fun handOverOn(code: Int): Boolean = when (code) {
            404, 429, 500, 502, 503, 504 -> true
            else -> false
        }

        /** A speech request has to fit inside the driver's patience, not a download. */
        private const val CONNECT_TIMEOUT_MS = 4_000

        /** Measured answers arrive in ~3 s; twice that is already a failure in a car. */
        private const val READ_TIMEOUT_MS = 9_000
    }
}

/**
 * v5.33 — the two audio shapes Gemini's speech models return, as one playable PCM.
 *
 * `gemini-3.8-flash-tts` answers a complete RIFF/WAVE file (24 kHz, mono, 16 bit on 2026-12-10) and
 * `gemini-2.5-flash-preview-tts` answers raw `audio/L16;codec=pcm;rate=24000`. Rather than pin the
 * rate at compile time, [parse] reads it from the header the API sent and only wraps the header-less
 * shape — so a generation that changes its rate still plays at the right speed.
 *
 * Pure Kotlin (no `android.*`), which is what lets [com.hyteck.bmwf07launcher.AiTtsAudioTest] check
 * both shapes byte by byte on the JVM.
 */
object AiTtsAudio {

    const val MIME_WAV = "audio/wav"
    const val DEFAULT_RATE = 24_000

    /** Ready-to-play PCM: [bytes] are payload only (the RIFF header, if any, is stripped). */
    data class Pcm(
        val bytes: ByteArray,
        val sampleRate: Int = DEFAULT_RATE,
        val channels: Int = 1,
        val bits: Int = 16
    ) {
        /** Milliseconds of audio, at the rate the file declares. */
        fun durationMs(): Int {
            val frameBytes = (channels * bits / 8).coerceAtLeast(1)
            return bytes.size / frameBytes * 1000 / sampleRate.coerceAtLeast(1)
        }
    }

    /**
     * [data] as playable PCM, or `null` when it is not audio this build can read.
     *
     * A RIFF header is walked chunk by chunk (`fmt ` gives rate/channels/bits, `data` gives the
     * payload); anything else is treated as raw 16-bit L16 at the rate named in [mimeType].
     */
    fun parse(mimeType: String, data: ByteArray): Pcm? {
        if (data.size < 2) return null
        if (isRiff(data)) return parseWav(data)
        val rate = rateOf(mimeType)
        val channels = channelsOf(mimeType)
        val bits = bitsOf(mimeType)
        return Pcm(data, rate, channels, bits)
    }

    private fun isRiff(data: ByteArray): Boolean =
        data.size >= 12 &&
            ascii(data, 0, 4) == "RIFF" &&
            ascii(data, 8, 4) == "WAVE"

    private fun parseWav(data: ByteArray): Pcm? {
        var rate = DEFAULT_RATE
        var channels = 1
        var bits = 16
        var dataStart = -1
        var dataSize = 0
        var at = 12
        while (at + 8 <= data.size) {
            val id = ascii(data, at, 4)
            val size = le32(data, at + 4)
            val body = at + 8
            when (id) {
                "fmt " -> {
                    if (body + 16 <= data.size) {
                        channels = le16(data, body + 2).coerceAtLeast(1)
                        rate = le32(data, body + 4).takeIf { it > 0 } ?: DEFAULT_RATE
                        bits = le16(data, body + 14).takeIf { it > 0 } ?: 16
                    }
                }
                "data" -> {
                    dataStart = body
                    dataSize = if (size > 0 && body + size <= data.size) size else data.size - body
                    break
                }
            }
            if (size < 0) return null
            // Chunks are word-aligned: an odd size is followed by one pad byte.
            at = body + size + (size and 1)
        }
        if (dataStart < 0 || dataSize <= 0) return null
        return Pcm(data.copyOfRange(dataStart, dataStart + dataSize), rate, channels, bits)
    }

    /** `rate=24000` (or `rate=24000;`) out of `audio/L16;codec=pcm;rate=24000`. */
    private fun rateOf(mimeType: String): Int =
        Regex("rate=(\\d+)").find(mimeType)?.groupValues?.get(1)?.toIntOrNull()
            ?.takeIf { it in 8_000..96_000 } ?: DEFAULT_RATE

    private fun channelsOf(mimeType: String): Int =
        Regex("channels=(\\d+)").find(mimeType)?.groupValues?.get(1)?.toIntOrNull()
            ?.takeIf { it in 1..2 } ?: 1

    private fun bitsOf(mimeType: String): Int =
        if (mimeType.contains("L8", ignoreCase = true)) 8 else 16

    private fun ascii(data: ByteArray, at: Int, length: Int): String =
        String(data, at, length, Charsets.US_ASCII)

    private fun le16(data: ByteArray, at: Int): Int =
        (data[at].toInt() and 0xFF) or ((data[at + 1].toInt() and 0xFF) shl 8)

    private fun le32(data: ByteArray, at: Int): Int =
        (data[at].toInt() and 0xFF) or
            ((data[at + 1].toInt() and 0xFF) shl 8) or
            ((data[at + 2].toInt() and 0xFF) shl 16) or
            ((data[at + 3].toInt() and 0xFF) shl 24)
}
