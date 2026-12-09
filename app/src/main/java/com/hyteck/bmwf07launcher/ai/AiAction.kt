package com.hyteck.bmwf07launcher.ai

import org.json.JSONObject

/**
 * v5.32 (2026-12-09) — one turn has two halves: what to say, and what to do.
 *
 * Until v5.31 the model's answer *was* the turn: a sentence, spoken, and nothing else. The driver's
 * report from the car — *"내비 검색, 음악 다음곡 같은 걸 다 안 된다고 거절해"* — is the symptom of
 * a prompt that only knew the telemetry JSON. This build gives the model a small vocabulary of
 * actions and asks for one object back:
 *
 * ```json
 * {"say": "강남역으로 길 안내할게.", "action": "navi_route", "params": {"query": "강남역"}}
 * ```
 *
 * The parse here is deliberately forgiving, because a spoken assistant that answers in prose once
 * must still work: a fenced ```json block, a sentence before the object, an object without
 * `params`, an action name in Korean or with a hyphen — all of them land on [AiTurn]. A reply that
 * carries no JSON at all is a plain answer with no action ([AiTurn.command] is null), which is
 * exactly the v5.31 behaviour.
 *
 * Everything in this file is pure Kotlin + `org.json`, so the whole vocabulary is unit tested
 * without a car, a microphone or Google.
 */

/** What the assistant can do besides talking. The wire name is what the prompt asks for. */
enum class AiActionKind(val wire: String) {
    NAVI_ROUTE("navi_route"),
    NAVI_SEARCH("navi_search"),
    MEDIA_NEXT("media_next"),
    MEDIA_PREV("media_prev"),
    MEDIA_PAUSE("media_pause"),
    MEDIA_PLAY("media_play"),
    MEDIA_TOGGLE("media_toggle"),
    VOLUME_UP("volume_up"),
    VOLUME_DOWN("volume_down"),
    VOLUME_SET("volume_set"),
    VOLUME_MUTE("volume_mute"),
    VOLUME_UNMUTE("volume_unmute"),
    BRIGHTNESS_UP("brightness_up"),
    BRIGHTNESS_DOWN("brightness_down"),
    BRIGHTNESS_SET("brightness_set"),
    SWITCH_MODE("switch_mode"),
    LAUNCH_APP("launch_app");

    /**
     * True for the five the session itself runs, after the sentence has been spoken: the music
     * must stay quiet while the assistant talks, so a pause/next/previous is never sent early.
     */
    val isMedia: Boolean
        get() = this == MEDIA_NEXT || this == MEDIA_PREV || this == MEDIA_PAUSE ||
            this == MEDIA_PLAY || this == MEDIA_TOGGLE
}

/** The launcher's own screens, as the model names them in `switch_mode`. */
enum class AiScreen(val wire: String) {
    HOME("home"),
    SPORT("sport"),
    SPLIT("split"),
    SETTINGS("settings")
}

/**
 * One executable order: the kind and only the parameters that kind uses.
 *
 * A single class instead of one per action keeps the session's dispatch a `when` and the tests a
 * list of strings; [AUTHORIZED] says what each kind reads, so a parameter a kind does not use is
 * simply ignored rather than misread.
 */
data class AiCommand(
    val kind: AiActionKind,
    /** `navi_*` destination / search words. */
    val query: String = "",
    /** `launch_app`'s spoken app name ("유튜브", "FLO", "com.nhn.android.nmap"). */
    val app: String = "",
    /** `switch_mode`'s target screen. */
    val screen: AiScreen? = null,
    /** `volume_set`/`brightness_set` — 0..100. A null level means "the middle". */
    val level: Int? = null
)

/** The model's one reply, split into the sentence and the order. */
data class AiTurn(val say: String, val command: AiCommand? = null) {
    val hasCommand: Boolean get() = command != null
}

object AiAction {

    /**
     * The aliases the model may reach for instead of the canonical wire name: English synonyms,
     * Korean words, and the two names the brief itself uses for navigation
     * (`navi_route`/`navi_search`). Anything not in this table is [AiActionKind] behaviour —
     * *no* action, not a guess, because a wrong action is worse than a spoken answer.
     */
    private val ALIASES: Map<String, AiActionKind> = buildMap {
        fun put(kind: AiActionKind, vararg names: String) {
            for (name in names) put(name, kind)
        }
        put(AiActionKind.NAVI_ROUTE, "navi", "navigate", "navigation", "navi_route", "route",
            "guide", "길안내", "내비", "네비", "경로안내", "안내")
        put(AiActionKind.NAVI_SEARCH, "navi_search", "search_place", "map_search", "find_place",
            "place", "목적지검색", "장소검색", "지도검색", "검색")
        put(AiActionKind.MEDIA_NEXT, "media_next", "next", "next_song", "next_track",
            "다음곡", "다음_곡", "넥스트")
        put(AiActionKind.MEDIA_PREV, "media_prev", "media_previous", "previous", "prev",
            "prev_song", "이전곡", "이전_곡")
        put(AiActionKind.MEDIA_PAUSE, "media_pause", "pause", "stop_music", "일시정지", "멈춰")
        put(AiActionKind.MEDIA_PLAY, "media_play", "play", "resume_music", "재생", "틀어")
        put(AiActionKind.MEDIA_TOGGLE, "media_toggle", "toggle", "play_pause", "재생_일시정지")
        put(AiActionKind.VOLUME_UP, "volume_up", "louder", "volume_raise", "볼륨올려", "소리올려")
        put(AiActionKind.VOLUME_DOWN, "volume_down", "quieter", "volume_lower", "볼륨내려", "소리줄여")
        put(AiActionKind.VOLUME_SET, "volume_set", "set_volume", "volume", "볼륨설정")
        put(AiActionKind.VOLUME_MUTE, "volume_mute", "mute", "silence", "음소거")
        put(AiActionKind.VOLUME_UNMUTE, "volume_unmute", "unmute", "음소거해제")
        put(AiActionKind.BRIGHTNESS_UP, "brightness_up", "brighter", "화면밝게")
        put(AiActionKind.BRIGHTNESS_DOWN, "brightness_down", "dimmer", "화면어둡게")
        put(AiActionKind.BRIGHTNESS_SET, "brightness_set", "set_brightness", "brightness", "밝기설정")
        put(AiActionKind.SWITCH_MODE, "switch_mode", "mode", "change_screen", "screen",
            "화면전환", "모드전환")
        put(AiActionKind.LAUNCH_APP, "launch_app", "open_app", "run_app", "launch", "app",
            "앱실행", "앱열기")
    }

    private val SCREEN_NAMES: Map<String, AiScreen> = mapOf(
        "home" to AiScreen.HOME,
        "홈" to AiScreen.HOME,
        "홈화면" to AiScreen.HOME,
        "idrive" to AiScreen.HOME,
        "idrive_home" to AiScreen.HOME,
        "메인" to AiScreen.HOME,
        "sport" to AiScreen.SPORT,
        "스포트" to AiScreen.SPORT,
        "계기판" to AiScreen.SPORT,
        "클러스터" to AiScreen.SPORT,
        "m" to AiScreen.SPORT,
        "mview" to AiScreen.SPORT,
        "m_view" to AiScreen.SPORT,
        "split" to AiScreen.SPLIT,
        "분할" to AiScreen.SPLIT,
        "분할화면" to AiScreen.SPLIT,
        "2분할" to AiScreen.SPLIT,
        "split_screen" to AiScreen.SPLIT,
        "settings" to AiScreen.SETTINGS,
        "설정" to AiScreen.SETTINGS,
        "세팅" to AiScreen.SETTINGS
    )

    /**
     * The reply, read once.
     *
     * The object is located rather than assumed: the model is asked for one line of JSON, and a
     * model that adds a sentence or a markdown fence around it is answering correctly. When no
     * object can be found the whole text is the answer ([Gemini.clean]'s job, so markup is gone
     * before it is spoken).
     */
    fun parse(raw: String): AiTurn {
        val text = raw.trim()
        if (text.isEmpty()) return AiTurn("")
        val body = objectIn(text) ?: return AiTurn(Gemini.clean(text).trim())
        val json = runCatching { JSONObject(body) }.getOrNull()
            ?: return AiTurn(Gemini.clean(text).trim())
        val say = stringOf(json, "say", "answer", "text", "reply", "message")
        val params = json.optJSONObject("params")
            ?: json.optJSONObject("parameters")
            ?: json.optJSONObject("args")
            ?: json
        val command = commandOf(stringOf(json, "action", "command", "do", "tool"), params)
        return AiTurn(if (say.isBlank()) "" else Gemini.clean(say).trim(), command)
    }

    /** The action name and its parameters, or null when there is nothing to run. */
    fun commandOf(action: String?, params: JSONObject?): AiCommand? {
        val name = normalize(action)
        if (name.isEmpty() || name == "none" || name == "null" || name == "no_action") return null
        val kind = ALIASES[name] ?: return null
        return when (kind) {
            AiActionKind.NAVI_ROUTE, AiActionKind.NAVI_SEARCH -> AiCommand(
                kind = kind,
                query = stringOf(
                    params,
                    "query", "destination", "dest", "dname", "place", "address", "name", "q", "text"
                ).trim()
            )

            AiActionKind.LAUNCH_APP -> AiCommand(
                kind = kind,
                app = stringOf(params, "app", "package", "package_name", "name", "query", "target")
                    .trim()
            )

            AiActionKind.SWITCH_MODE -> AiCommand(
                kind = kind,
                screen = screenOf(stringOf(params, "mode", "screen", "value", "target", "to"))
            )

            AiActionKind.VOLUME_SET, AiActionKind.BRIGHTNESS_SET -> AiCommand(
                kind = kind,
                level = levelOf(params)
            )

            else -> AiCommand(kind = kind)
        }
    }

    /** `50`, `"50"`, `"50%"`, `"절반"` — whatever the model put in a level field. */
    fun levelOf(params: JSONObject?): Int? {
        if (params == null) return null
        for (key in LEVEL_KEYS) {
            if (!params.has(key)) continue
            val value = params.opt(key)
            val number = when (value) {
                is Number -> value.toInt()
                is String -> value.filter { it.isDigit() }.toIntOrNull()
                else -> null
            }
            if (number != null) return number.coerceIn(0, 100)
        }
        for (key in LEVEL_KEYS) {
            val words = params.optString(key, "")
            if (words.isBlank()) continue
            return when {
                words.contains("절반") || words.contains("half") -> 50
                words.contains("최대") || words.contains("max") || words.contains("full") -> 100
                words.contains("최소") || words.contains("min") -> 0
                else -> null
            }
        }
        return null
    }

    /** `계기판`, `sport`, `분할화면` → the launcher's screen; unknown means the home screen. */
    fun screenOf(raw: String?): AiScreen? {
        val name = normalize(raw)
        if (name.isEmpty()) return null
        return SCREEN_NAMES[name]
            ?: SCREEN_NAMES.entries.firstOrNull { (key, _) ->
                key.length >= 2 && (name.contains(key) || key.contains(name))
            }?.value
    }

    /** Lower-case, spaces and punctuation folded to `_`, so `Next Song` and `next-song` agree. */
    fun normalize(raw: String?): String =
        raw.orEmpty().trim().lowercase().replace(Regex("[\\s\\-./]+"), "_").trim('_')

    private fun stringOf(json: JSONObject?, vararg keys: String): String {
        if (json == null) return ""
        for (key in keys) {
            val value = json.opt(key)
            if (value is String && value.isNotBlank()) return value
            if (value is Number) return value.toString()
        }
        return ""
    }

    /** The outermost `{…}` of the text, fences and prose included. */
    private fun objectIn(text: String): String? {
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return text.substring(start, end + 1)
    }

    private val LEVEL_KEYS = listOf("value", "level", "volume", "brightness", "percent", "amount", "to")
}
