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
 *  - **v5.34** — `maxOutputTokens` is 500 (a full-sensor answer was cut at 300 and read as an
 *    unreadable response), and a `SERVER` failure retries twice and then tries the next model name;
 *  - **the key travels in a header** (`x-goog-api-key`), never in the URL — a URL ends up in
 *    `HttpURLConnection`'s own exception messages and in the log;
 *  - **retries on a server error, then the next model name** (v5.34) — the live API answered
 *    *"high demand … try again later"* during this build's checks, and the car's own log showed
 *    `SERVER HTTP 503 UNAVAILABLE` reaching the driver as *"구글 쪽에 문제가 있는 것 같아"*. A
 *    `503` is about one model's capacity, not about the key, so a `SERVER` failure is retried twice
 *    with a second between attempts and then walked down [MODELS] like a `404`; only a failure that
 *    is not about the model ends the turn early;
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
     * One request, walked down [MODELS] when a name is gone **or the model is over capacity**
     * (v5.34), and retried [SERVER_RETRIES] times on a server error first.
     *
     * [build] produces the body for a given model name, so the audio call and the ping share this
     * loop instead of each writing its own fallback logic.
     *
     * Why a `503` walks on: the car's log of 2026-12-10 shows `SERVER HTTP 503 UNAVAILABLE` from
     * `gemini-3.5-flash-lite` reaching the driver as *"구글 쪽에 문제가 있는 것 같아"*, while the
     * same key answered `200` from `gemini-flash-lite-latest` minutes later. A `503` says *this
     * model is busy*, so the next name is tried before the driver is told anything; a `401`/`429`/
     * `400`/network failure would fail the same way on every name and ends the turn at once.
     */
    private fun send(json: Boolean, build: (String, Boolean) -> String): Answer {
        if (apiKey.isBlank()) return Answer.Failure(Answer.Kind.NO_KEY)
        var last: Answer.Failure = Answer.Failure(Answer.Kind.SERVER, "no model tried")
        var tried = 0
        for (model in MODELS) {
            tried++
            var body = build(model, json)
            var result = post(model, body)
            // v5.32 — a `responseMimeType` this model/generation does not accept is a 400 and
            // nothing else: the same request without it is the v5.31 shape, which the model still
            // answers (the prompt itself asks for the JSON object).
            if (json && result is Answer.Failure && result.kind == Answer.Kind.BAD_REQUEST) {
                body = build(model, false)
                result = post(model, body)
            }
            if (result is Answer.Text) return result
            // 503: the model is momentarily over capacity. Two more tries, a second apart.
            var retries = 0
            while (result is Answer.Failure && result.kind == Answer.Kind.SERVER &&
                retries < SERVER_RETRIES
            ) {
                retries++
                sleep(RETRY_PAUSE_MS)
                result = post(model, body)
            }
            if (result is Answer.Text) return result
            var failure = result as Answer.Failure
            if (retries > 0) {
                failure = failure.copy(detail = "${failure.detail} (재시도 ${retries}회)".trim())
            }
            last = failure
            // Gone (404) or over capacity (503): another name may answer. Anything else — a bad
            // key, a quota, a refused prompt, no network — would fail the same way everywhere.
            if (failure.kind != Answer.Kind.MODEL_GONE && failure.kind != Answer.Kind.SERVER) {
                return failure
            }
        }
        // Every name was tried: the detail names them, so the car's log photo says what happened.
        return if (tried > 1) {
            Answer.Failure(last.kind, "${last.detail} (${MODELS.joinToString("→")})".trim())
        } else {
            last
        }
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
     * Low temperature, 500 tokens — a spoken answer is two sentences, and the ceiling also caps how
     * long the driver waits. No `thinkingConfig`: these models answer it with `400`.
     *
     * v5.34 — 300 became 500: a car question that asks about all eleven sensors made the model
     * write a JSON line that ran past 300 tokens and came back cut in half, which [parseAnswer]
     * read as *"unreadable response"* and the driver heard as *"구글 쪽에 문제가 있는 것 같아"*. The
     * sentence is still one line; the room is for the JSON around it.
     *
     * v5.32 — [json] adds `responseMimeType: application/json` so the `{"say":…,"action":…}` line
     * comes back as one object rather than as prose around it. The ping leaves it off: it asks for
     * a sentence to be spoken by the TTS check.
     */
    private fun generationConfig(json: Boolean = true): JSONObject = JSONObject().apply {
        put("temperature", 0.4)
        put("maxOutputTokens", MAX_OUTPUT_TOKENS)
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

        /** A second between attempts: the live API's "try again later" clears in about that long. */
        private const val RETRY_PAUSE_MS = 1_000L

        /** v5.34 — attempts per model after the first one; a still-busy model then yields to the next. */
        private const val SERVER_RETRIES = 2

        /** v5.34 — enough room for the JSON around a two-sentence answer (was 300). */
        const val MAX_OUTPUT_TOKENS = 500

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

        /**
         * `*`, `#`, a leading dash and doubled spaces are markup a spoken answer does not need — and
         * a sentence that begins by addressing the driver loses that address (v5.34).
         *
         * The driver's two corrections of 2026-12-10: *"AI가 자꾸 나를 BMR라고 불러"* and then
         * *"사용자를 지칭할 때는 지칭을 하지 말고 그냥 말만 하도록"*. *비엠아* is what the driver calls
         * the assistant, so a model that opens with *"비엠아, 냉각수는 92도야"* is naming the wrong
         * person, and the TTS says that name out loud. The system prompt now forbids every form of
         * address (rule 8); this is the second line of defence, and it runs on every sentence the
         * assistant is about to speak — both the plain-text answer and the `say` field of the JSON
         * one.
         *
         * Only the **start** of the sentence is touched, and the address words need the comma (or
         * the exclamation, tilde, colon) that follows an address — so *"운전자는 안전벨트를"* keeps
         * its subject, while *"운전자, 밥은 먹었어?"* loses the address. A sentence that talks *about*
         * a name ("비엠아라고 부르면 돼") keeps it.
         */
        fun clean(text: String): String {
            var out = text
                .replace("*", "")
                .replace("#", "")
                .replace("\n", " ")
                .replace(Regex("\\s+"), " ")
                .trim()
            // Twice at most: "비엠아, 비엠아," is one bad habit, not two sentences.
            repeat(2) {
                out = ADDRESS_AT_START.replace(out, "").trim()
                out = CALL_AT_START.replace(out, "").trim()
            }
            return out
        }

        /**
         * The ways the model addresses the driver by the assistant's own name: 비엠아 / 비엠알 /
         * BMR / BMR아. Safe to strip even without a comma, because none of them can start a normal
         * Korean sentence about something else.
         */
        private val CALL_AT_START = Regex(
            "^\\s*(비엠아야|비엠아|비엠알|bmr아|bmr|비엠)\\s*[,!?~.…·:]?\\s*",
            RegexOption.IGNORE_CASE
        )

        /**
         * Every other form of address the driver ruled out — *"'운전자', '사장님', '너' 등 어떠한
         * 호칭으로도"*. These need the punctuation after them, because the same words begin ordinary
         * sentences ("운전자는", "너는").
         */
        private val ADDRESS_AT_START = Regex(
            "^\\s*(운전자|운전자님|사장님|사장|고객님|손님|너|당신|어이)\\s*[,!?~.…·:]\\s*"
        )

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
