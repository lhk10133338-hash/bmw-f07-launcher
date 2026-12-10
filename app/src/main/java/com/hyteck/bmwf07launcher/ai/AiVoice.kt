package com.hyteck.bmwf07launcher.ai

/**
 * v5.34 (2026-12-10) — the four voices the driver can pick between, and the one he gets by default.
 *
 * The car's report was about tone, not about the model: *"제미나이 목소리가 너무 저 톤(Kore)이라
 * 밝은 목소리로 바꿔줘"*. Gemini's speech models take a prebuilt voice name, so the whole feature is
 * a name plus the words the settings screen shows for it:
 *
 *  - `Zephyr` — 밝고 경쾌: the new default, and the reason for this file;
 *  - `Leda`   — 젊고 또렷;
 *  - `Aoede`  — 산뜻·부드러움;
 *  - `Kore`   — 차분한 저톤: what v5.33 shipped, kept for the driver who liked it.
 *
 * All four answered the same Korean sentence with `audio/wav` on 2026-12-10
 * (`gemini-3.8-flash-tts`: Zephyr 2.7 s, Leda 2.6 s, Aoede 2.7 s; the free tier caps that model at
 * ten requests a day, so the `429`s seen between them are the quota window, not a blocked voice).
 *
 * Pure Kotlin, no `android.*`: the settings screen, the speaker, the diagnostics and the unit tests
 * all read the same table, so a name can never be spelled two ways — which for a voice name would
 * be a `400` from Google instead of a sound.
 */
enum class AiVoice(val code: String, val tone: String) {
    ZEPHYR("Zephyr", "밝고 경쾌"),
    LEDA("Leda", "젊고 또렷"),
    AOEDE("Aoede", "산뜻·부드러움"),
    KORE("Kore", "차분한 저톤");

    /** `Zephyr (밝고 경쾌)` — the words the settings screen and the log use. */
    fun label(): String = "$code ($tone)"

    companion object {

        /** What a build that never opened the setting says with: the driver asked for bright. */
        val DEFAULT: AiVoice = ZEPHYR

        /**
         * A saved value (or one typed into a preference by hand) as a [AiVoice].
         *
         * Accepts the code in any case, the tone words, and `Zephyr (밝고 경쾌)` — the exact string
         * [label] writes — because the same screen shows that string. Anything unknown is [DEFAULT]
         * rather than an error: a car must always have a voice to speak with.
         */
        fun of(raw: String?): AiVoice {
            val text = raw.orEmpty().trim()
            if (text.isEmpty()) return DEFAULT
            val lower = text.lowercase()
            entries.firstOrNull { it.code.lowercase() == lower }?.let { return it }
            entries.firstOrNull { it.tone == text }?.let { return it }
            entries.firstOrNull { lower.startsWith(it.code.lowercase()) }?.let { return it }
            entries.firstOrNull { it.tone.isNotEmpty() && text.contains(it.tone) }?.let { return it }
            return DEFAULT
        }

        /** The codes, in the order the settings screen lists them. */
        fun codes(): List<String> = entries.map { it.code }
    }
}
