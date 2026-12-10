package com.hyteck.bmwf07launcher.ai

/**
 * v5.34 (2026-12-10) — the call word *"비엠아"*, and every way a recogniser writes it down.
 * v5.35 (2026-12-10) — only the whole call word counts; the badge on the car does not.
 *
 * The driver's own voice input is the evidence this file is built on: his speech is transcribed as
 * **"BMR"** where he said *"비엠아"* (`[Steering] 음성 입력이 "비엠아"를 "BMR"로 오인식한 상태`), so a
 * matcher that only compares with `"비엠아"` would miss half of his calls. Korean has no single
 * spelling for these three syllables — 비엠아 / 비엠알 / 비엠야 / BM아 / BMR / 비엠 아 — and a speech
 * engine that has never seen the word picks whichever it likes. All of them are the same call.
 *
 * ### v5.35 — why the short forms are gone
 *
 * v5.34 also accepted *"비엠"* / *"BMW"* / *"BM"* when they were the whole (short) utterance, on the
 * theory that an engine might drop the last syllable. The car's drive of 2026-12-10 showed what that
 * costs: *"혼자서 갑자기 음악을 다음 곡으로 넘김"* and *"무한 반복으로 생각하고 대답하고 …"* — a song, a
 * station ident or the assistant's own answer saying *"BMW"* is a complete, short utterance, so the
 * listener woke on the car's own badge and every wake became a turn. The call word is the thing the
 * driver says **on purpose**, so only the forms that cannot be anything else are a call now: three
 * syllables, ending on a vowel. A driver who says *"비엠"* alone is simply not heard — and the orb,
 * the telemetry card and the assigned key are still there, needing no voice at all.
 *
 * The rules:
 *
 *  - the comparison is on a folded string: lower-case, **all spaces and punctuation removed**, so
 *    `"비엠 아!"`, `"B.M.R."` and `"bmr"` all become one token;
 *  - [STRONG] forms — the ones that cannot be anything else (비엠아, 비엠알, 비엠야, BMR, BM아, BMA) —
 *    trigger wherever they appear in the sentence, because the driver may go straight on with the
 *    question (*"비엠아 냉각수 온도 알려줘"*);
 *  - nothing else is a call. `"비엠"`, `"BMW"` and `"BM"` are the car's badge and a song's words,
 *    and there is no longer a length test that lets them through.
 *
 * Pure Kotlin (no `android.*`), so [AiVoiceAndWakeTest] fixes the table without a microphone: the
 * car's own mis-transcriptions are strings in a test, not something only the driver can prove.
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
     * Does [text] — a partial or final transcript — contain the call word?
     *
     * `null`, blank, or an engine's noise (`" "`, `"."`) is never a call.
     */
    fun said(text: String?): Boolean {
        val folded = fold(text)
        if (folded.isEmpty()) return false
        return STRONG.any { folded.contains(it) }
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
