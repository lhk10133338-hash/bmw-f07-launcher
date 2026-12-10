package com.hyteck.bmwf07launcher.ai

/**
 * v5.34 (2026-12-10) — the call word *"비엠아"*, and every way a recogniser writes it down.
 *
 * The driver's own voice input is the evidence this file is built on: his speech is transcribed as
 * **"BMR"** where he said *"비엠아"* (`[Steering] 음성 입력이 "비엠아"를 "BMR"로 오인식한 상태`), so a
 * matcher that only compares with `"비엠아"` would miss half of his calls. Korean has no single
 * spelling for these three syllables — 비엠아 / 비엠알 / 비엠야 / BM아 / BMR / 비엠 아 — and a speech
 * engine that has never seen the word picks whichever it likes. All of them are the same call.
 *
 * The rules:
 *
 *  - the comparison is on a folded string: lower-case, **all spaces and punctuation removed**, so
 *    `"비엠 아!"`, `"B.M.R."` and `"bmr"` all become one token;
 *  - [STRONG] forms — the ones that cannot be anything else (비엠아, 비엠알, 비엠야, BMR, BM아, BMA) —
 *    trigger wherever they appear in the sentence;
 *  - [WEAK] forms — 비엠 / BM / BMW, which is how an engine writes the word when it drops the last
 *    syllable, but which is also just the badge on the car — trigger only when the whole utterance is
 *    that short (`"비엠"`, `"BMW"`), never inside `"BMW 서비스센터 어디야"`.
 *
 * Pure Kotlin (no `android.*`), so [AiWakeWordTest] fixes the table without a microphone: the car's
 * own mis-transcriptions are strings in a test, not something only the driver can prove.
 */
object AiWakeWord {

    /** The call word as a person writes it. */
    const val PHRASE = "비엠아"

    /**
     * Forms that are the call word and nothing else. Folded: lower-case, no spaces, no punctuation.
     */
    private val STRONG = listOf(
        "비엠아", // what the driver says
        "비엠알", // "비엠아" with a rolled ending — the engine's favourite
        "비엠야", // the soft ending
        "비엠아야",
        "bmr", // the mis-transcription the driver reported, in every case
        "bm아",
        "bma",
        "비엠어",
        "비엠아아"
    )

    /**
     * Forms that are the call word when the engine dropped a syllable — and the car's own badge when
     * the sentence goes on. Only a whole, short utterance counts ([said]).
     */
    private val WEAK = listOf("비엠", "bmw", "bm")

    /** How short a weak form's utterance may be, in folded characters, to be taken as a call. */
    private const val WEAK_MAX_CHARS = 6

    /**
     * Does [text] — a partial or final transcript — contain the call word?
     *
     * `null`, blank, or an engine's noise (`" "`, `"."`) is never a call.
     */
    fun said(text: String?): Boolean {
        val folded = fold(text)
        if (folded.isEmpty()) return false
        if (STRONG.any { folded.contains(it) }) return true
        return folded.length <= WEAK_MAX_CHARS && WEAK.any { folded.contains(it) }
    }

    /**
     * The folded form used for comparison: lower-case, and **every** character that is not a letter
     * or a digit removed.
     *
     * The engine writes `"비엠 아"` with a space and `"BMR."` with a full stop; removing them is what
     * makes one table cover all of it. `Character.isLetterOrDigit` keeps Hangul (it is a letter).
     */
    fun fold(text: String?): String {
        if (text.isNullOrEmpty()) return ""
        val out = StringBuilder(text.length)
        for (ch in text) {
            if (ch.isLetterOrDigit()) out.append(ch.lowercaseChar())
        }
        return out.toString()
    }

    /** A sentence for the log, so the car's own transcript can be compared with this table. */
    fun heard(text: String?, matched: Boolean): String {
        val folded = fold(text)
        return "호출어 듣기 — \"${text?.trim().orEmpty().take(40)}\" (${if (matched) "일치" else "무시"} · $folded)"
    }
}
