package com.hyteck.bmwf07launcher.ai

import android.content.Context
import com.hyteck.bmwf07launcher.BuildConfig

/**
 * v5.29 (2026-12-08) — which Gemini key the app uses, and the only words that may describe it.
 *
 * The driver gave his key while this build was being made, and the rule around it is absolute: it
 * must never sit in a tracked file and never appear in a log, a crash report or a screenshot.
 *
 *  - The key enters the build through `local.properties` (gitignored) →
 *    `BuildConfig.DEFAULT_GEMINI_API_KEY`, so the source tree and the commit contain a *reference*,
 *    never the value.
 *  - A key typed on the settings screen wins over that default; it is kept by [AiSecrets]
 *    (AndroidKeyStore AES-GCM) and can be cleared there.
 *  - What the screen and the log show is [AiSecrets.mask]: `키 저장됨 (…abcd, 53자)`.
 */
object AiKey {

    /** Default from `local.properties`, or blank when the build was made without one. */
    fun builtIn(): String = runCatching { BuildConfig.DEFAULT_GEMINI_API_KEY }.getOrDefault("")

    /** The key a turn is sent with: what the driver typed, else the built-in default. */
    fun effective(context: Context): String? {
        val saved = AiSecrets.load(context)
        if (!saved.isNullOrBlank()) return saved
        val built = builtIn()
        return built.takeIf { it.isNotBlank() }
    }

    /** `"설정 키"`, `"기본 키"` or `"없음"` — which of the two is in force. */
    fun source(context: Context): String {
        val saved = AiSecrets.load(context)
        return when {
            !saved.isNullOrBlank() -> "설정 키"
            builtIn().isNotBlank() -> "기본 키"
            else -> "없음"
        }
    }

    /** One line for the settings screen; never the key itself. */
    fun status(context: Context): String {
        val saved = AiSecrets.load(context)
        if (!saved.isNullOrBlank()) return "설정 키 ${AiSecrets.mask(saved)} — 입력한 키를 지우면 기본 키로 돌아가"
        val built = builtIn()
        if (built.isNotBlank()) return "기본 키 사용 중 ${AiSecrets.mask(built)} — 새 키를 넣으면 그 키로 바뀌어"
        return "키 없음 — 제미나이 키를 넣어야 대답해"
    }
}
