package com.hyteck.bmwf07launcher.ai

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Base64

/**
 * v5.29 (2026-12-08) — the one call to Google: audio in, one short Korean answer out.
 *
 * The design's reasoning for sending the voice **as audio** is what this class implements: a 5-second
 * question is ~160 KB of WAV, well inside the inline limit, so there is no speech-to-text model to
 * carry in the APK and no transcription step between the driver and the answer.
 *
 * ### The model, checked against the live API on 2026-12-08
 *
 * The design named `gemini-2.5-flash`, and that name is now answered with `404 … no longer available
 * to new users` — the API's own list (`GET /v1beta/models`) offers `gemini-3.5-flash-lite`,
 * `gemini-flash-lite-latest`, `gemini-3.5-flash` and others. Measured with the driver's key:
 *
 *  - `gemini-3.5-flash-lite` — about **1 s**, answered *"냉각수는 92도, DPF 퇴적량은 54그램이야"*
 *    from the telemetry JSON, no thinking tokens;
 *  - `gemini-3.5-flash` — spent 193 tokens thinking, took **10 s** and was cut off at
 *    `MAX_TOKENS`: wrong shape for a question asked while driving;
 *  - `thinkingConfig.thinkingBudget = 0` is rejected with `400 INVALID_ARGUMENT` on these models, so
 *    no thinking config is sent at all.
 *
 * Hence [MODELS]: the flash-lite model first, and the next names as fallbacks for a key whose
 * project sees a different catalogue (`404` moves on to the next name, and nothing else does).
 *
 * Three more deliberate things:
 *
 *  - **the key travels in a header** (`x-goog-api-key`), never in the URL — a URL ends up in
 *    `HttpURLConnection`'s own exception messages and in the log;
 *  - **one retry on 503** — the live API answered *"high demand … try again later"* twice during
 *    this build's checks, and a second attempt a second later succeeded;
 *  - **no exception escapes**: every failure becomes [Answer.Failure] with a kind the assistant
 *    turns into one short Korean sentence.
 */
class Gemini(private val apiKey: String) : AiSession.Llm {

    /** What came back, or why nothing did. */
    sealed class Answer {
        /** The answer, already trimmed to one short paragraph. */
        data class Text(val text: String, val model: String = MODELS.first()) : Answer()

        data class Failure(val kind: Kind, val detail: String = "") : Answer() {
            /** One sentence the driver can act on, said aloud by [AiSpeaker]. */
            fun speech(): String = when (kind) {
                Kind.NO_KEY -> "제미나이 키가 아직 없어. 설정에서 넣어 줘."
                Kind.NETWORK -> "인터넷이 안 잡혀서 대답을 못 했어."
                Kind.AUTH -> "제미나이 키가 맞지 않아. 설정에서 다시 넣어 줘."
                Kind.QUOTA -> "지금은 대답이 어려워. 조금 있다가 다시 불러 줘."
                Kind.REFUSED -> "그건 내가 답하기 어려운 질문이야."
                Kind.EMPTY -> "대답을 못 받았어. 다시 한 번 말해 줘."
                Kind.BAD_REQUEST -> "요청이 거절됐어. 설정에서 연결을 확인해 줘."
                Kind.MODEL_GONE -> "지금 AI 모델에 연결이 안 돼. 조금 있다가 다시 해 줘."
                Kind.SERVER -> "구글 쪽에 문제가 있는 것 같아. 잠시 뒤에 다시 해 봐."
            }
        }

        enum class Kind { NO_KEY, NETWORK, AUTH, QUOTA, REFUSED, EMPTY, BAD_REQUEST, MODEL_GONE, SERVER }
    }

    /** Asks the model about [wav] (an `audio/wav` file) with [system] as its instruction. */
    override fun ask(wav: ByteArray, systemPrompt: String): Answer =
        ask(wav, systemPrompt, AiPrompt.userText())

    /**
     * The same, with the text part chosen by the caller (the settings ping uses its own).
     *
     * v5.32 — the answer is asked for as JSON (`responseMimeType: application/json`), because the
     * reply now carries the sentence *and* the action. A model or API generation that rejects that
     * config answers `400`, and the body is retried once without it: the prompt asks for the same
     * one-line object either way, and the parser ([AiAction.parse]) reads a plain sentence too.
     */
    fun ask(wav: ByteArray, system: String, userText: String): Answer =
        send(json = true) { model, json -> buildRequest(wav, system, userText, model, json) }

    /** A text-only round trip, used by the settings screen's *"AI 연결 · TTS 테스트"*. */
    fun ping(system: String, text: String = AiPrompt.PING_TEXT): Answer =
        send(json = false) { model, json -> buildTextRequest(system, text, model, json) }

    /**
     * One request, walked down [MODELS] when a name is gone, and retried once on a 503.
     *
     * [build] produces the body for a given model name, so the audio call and the ping share this
     * loop instead of each writing its own fallback logic.
     */
    private fun send(json: Boolean, build: (String, Boolean) -> String): Answer {
        if (apiKey.isBlank()) return Answer.Failure(Answer.Kind.NO_KEY)
        var last: Answer.Failure = Answer.Failure(Answer.Kind.SERVER, "no model tried")
        var tried = 0
        for (model in MODELS) {
            tried++
            var body = build(model, json)
            var first = post(model, body)
            // v5.32 — a `responseMimeType` this model/generation does not accept is a 400 and
            // nothing else: the same request without it is the v5.31 shape, which the model still
            // answers (the prompt itself asks for the JSON object).
            if (json && first is Answer.Failure && first.kind == Answer.Kind.BAD_REQUEST) {
                body = build(model, false)
                first = post(model, body)
            }
            if (first is Answer.Text) return first
            var failure = first as Answer.Failure
            // 503: the model is momentarily over capacity. One more try after a pause.
            if (failure.kind == Answer.Kind.SERVER && failure.detail.contains("503")) {
                sleep(RETRY_PAUSE_MS)
                val again = post(model, body)
                if (again is Answer.Text) return again
                failure = again as Answer.Failure
            }
            last = failure
            if (failure.kind != Answer.Kind.MODEL_GONE) return failure
            // The name itself is not in this project's catalogue: the next name may be.
        }
        if (tried > 1) {
            return Answer.Failure(Answer.Kind.MODEL_GONE, "${last.detail} (${MODELS.joinToString("/")})")
        }
        return last
    }

    // -------------------------------------------------------------- request body

    /**
     * The `generateContent` body: system instruction, the driver's audio inline, the text that says
     * what to do with it, and a low-temperature, short-answer config.
     *
     * `inlineData` is the REST field name the live API accepted on 2026-12-08 (the snake_case form
     * is taken too, camelCase is what Google's own discovery document lists).
     */
    fun buildRequest(
        wav: ByteArray,
        system: String,
        userText: String,
        model: String = MODELS.first(),
        json: Boolean = true
    ): String {
        val base64 = Base64.getEncoder().encodeToString(wav)
        val parts = JSONArray().apply {
            put(JSONObject().put("text", userText))
            put(
                JSONObject().put(
                    "inlineData",
                    JSONObject().apply {
                        put("mimeType", "audio/wav")
                        put("data", base64)
                    }
                )
            )
        }
        return JSONObject().apply {
            put("systemInstruction", instruction(system))
            put("contents", contents(parts))
            put("generationConfig", generationConfig(json))
        }.toString()
    }

    /** The settings screen's ping: one short text in, one short text out. */
    fun buildTextRequest(
        system: String,
        text: String,
        model: String = MODELS.first(),
        json: Boolean = false
    ): String =
        JSONObject().apply {
            put("systemInstruction", instruction(system))
            put("contents", contents(JSONArray().put(JSONObject().put("text", text))))
            put("generationConfig", generationConfig(json))
        }.toString()

    private fun instruction(system: String): JSONObject =
        JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system)))

    private fun contents(parts: JSONArray): JSONArray = JSONArray().put(
        JSONObject().apply {
            put("role", "user")
            put("parts", parts)
        }
    )

    /**
     * Low temperature, 300 tokens — a spoken answer is two sentences, and the ceiling also caps how
     * long the driver waits. No `thinkingConfig`: these models answer it with `400`.
     *
     * v5.32 — [json] adds `responseMimeType: application/json` so the `{"say":…,"action":…}` line
     * comes back as one object rather than as prose around it. The ping leaves it off: it asks for
     * a sentence to be spoken by the TTS check.
     */
    private fun generationConfig(json: Boolean = true): JSONObject = JSONObject().apply {
        put("temperature", 0.4)
        put("maxOutputTokens", 300)
        if (json) put("responseMimeType", "application/json")
    }

    // ----------------------------------------------------------------- the wire

    private fun post(model: String, body: String): Answer {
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
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.use { readAll(it) } ?: ""
            if (code in 200..299) parseAnswer(text, model) else parseFailure(code, text)
        } catch (e: java.net.SocketTimeoutException) {
            Answer.Failure(Answer.Kind.NETWORK, "timeout")
        } catch (e: java.io.IOException) {
            Answer.Failure(Answer.Kind.NETWORK, e.javaClass.simpleName)
        } catch (t: Throwable) {
            Answer.Failure(Answer.Kind.NETWORK, t.javaClass.simpleName)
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

    private fun sleep(ms: Long) {
        runCatching { Thread.sleep(ms) }
    }

    companion object {
        /**
         * The model names to try, best for a car first. The live list of 2026-12-08 has all three;
         * a project whose catalogue differs moves down the list on a `404` only.
         */
        val MODELS = listOf("gemini-3.5-flash-lite", "gemini-flash-lite-latest", "gemini-3.5-flash")

        fun endpoint(model: String): String =
            "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent"

        private const val CONNECT_TIMEOUT_MS = 10_000

        /** A spoken answer is small; a player-side stall is not worth the driver's wait. */
        private const val READ_TIMEOUT_MS = 25_000

        private const val RETRY_PAUSE_MS = 900L

        /**
         * The answer text out of a `generateContent` response.
         *
         * Every part's `text` is joined (a Flash answer is one part today, but the field is an
         * array), a part marked `thought` is skipped, a prompt-level block becomes
         * [Answer.Kind.REFUSED], and a 200 with no text at all is [Answer.Kind.EMPTY] — the driver
         * gets a sentence in every case.
         */
        fun parseAnswer(body: String, model: String = MODELS.first()): Answer {
            val root = try {
                JSONObject(body)
            } catch (t: Throwable) {
                return Answer.Failure(Answer.Kind.SERVER, "unreadable response")
            }
            val blocked = root.optJSONObject("promptFeedback")
                ?.optString("blockReason", "")
                .orEmpty()
            val text = StringBuilder()
            val candidates = root.optJSONArray("candidates")
            if (candidates != null) {
                for (i in 0 until candidates.length()) {
                    val candidate = candidates.optJSONObject(i) ?: continue
                    val parts = candidate.optJSONObject("content")?.optJSONArray("parts") ?: continue
                    for (p in 0 until parts.length()) {
                        val part = parts.optJSONObject(p) ?: continue
                        if (part.optBoolean("thought", false)) continue
                        val chunk = part.optString("text", "")
                        if (chunk.isNotBlank()) {
                            if (text.isNotEmpty()) text.append(' ')
                            text.append(chunk)
                        }
                    }
                }
            }
            if (blocked.isNotBlank() && text.isEmpty()) {
                return Answer.Failure(Answer.Kind.REFUSED, blocked)
            }
            val answer = text.toString().trim()
            if (answer.isEmpty()) return Answer.Failure(Answer.Kind.EMPTY)
            return Answer.Text(clean(answer), model)
        }

        /** `*`, `#`, a leading dash and doubled spaces are markup a spoken answer does not need. */
        fun clean(text: String): String = text
            .replace("*", "")
            .replace("#", "")
            .replace("\n", " ")
            .replace(Regex("\\s+"), " ")
            .trim()

        /** Google's error envelope → the kind the assistant has a sentence for. */
        fun parseFailure(code: Int, body: String): Answer.Failure {
            val status = runCatching {
                JSONObject(body).optJSONObject("error")?.optString("status", "").orEmpty()
            }.getOrDefault("")
            val kind = when {
                code == 401 || code == 403 -> Answer.Kind.AUTH
                code == 404 -> Answer.Kind.MODEL_GONE
                code == 429 || status == "RESOURCE_EXHAUSTED" -> Answer.Kind.QUOTA
                code == 400 -> Answer.Kind.BAD_REQUEST
                code in 500..599 -> Answer.Kind.SERVER
                status == "INVALID_ARGUMENT" -> Answer.Kind.BAD_REQUEST
                else -> Answer.Kind.SERVER
            }
            return Answer.Failure(kind, "HTTP $code ${status}".trim())
        }
    }
}
