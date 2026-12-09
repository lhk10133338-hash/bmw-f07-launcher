package com.hyteck.bmwf07launcher.ai

import com.hyteck.bmwf07launcher.data.AppInfo

/**
 * v5.32 (2026-12-09) — "유튜브 열어" → `app.revanced.android.youtube`.
 *
 * The model is asked for the name the driver said, not a package name: it has no list of the unit's
 * installed apps, and asking it to invent `skplanet.musicmate` for "플로" would be a guess written
 * as fact. This file does the matching on the unit, against the launcher's own app list (the same
 * one the app drawer shows, so what the driver can tap can also be spoken).
 *
 * The order is deliberate: an exact package name, an exact label, a label that contains the words
 * (or is contained by them), a package substring, and finally the Korean nickname table. "유튜브" is
 * the reason for the table — the driver says the brand, the package says `revanced`.
 *
 * Pure over `List<AppInfo>`, so the matching is tested without Android.
 */
object AiAppMatch {

    /**
     * Korean words the driver uses for the apps this unit actually carries, mapped to fragments of
     * a package or label. A word matches when the spoken name contains it.
     */
    private val NICKNAMES: List<Pair<String, List<String>>> = listOf(
        "유튜브뮤직" to listOf("youtubemusic", "music"),
        "유튜브" to listOf("youtube"),
        "네이버지도" to listOf("nmap", "navermap"),
        "지도" to listOf("nmap", "navermap", "map", "tmap"),
        "티맵" to listOf("tmap"),
        "카카오내비" to listOf("kakaonavi", "kimgisa"),
        "카카오맵" to listOf("kakaomap", "daum.android.map"),
        "카카오톡" to listOf("kakaotalk"),
        "카톡" to listOf("kakaotalk"),
        "플로" to listOf("flo", "musicmate"),
        "멜론" to listOf("melon"),
        "지니" to listOf("genie"),
        "벅스" to listOf("bugs"),
        "큐큐" to listOf("qqmusic"),
        "비머링크" to listOf("bimmerlink"),
        "비머코드" to listOf("bimmercode"),
        "전화" to listOf("dialer", "phone", "telecom"),
        "문자" to listOf("message", "mms", "messaging"),
        "설정" to listOf("settings"),
        "카메라" to listOf("camera"),
        "갤러리" to listOf("gallery", "photos"),
        "라디오" to listOf("radio")
    )

    /** The app the spoken name means, or null when nothing on the unit answers to it. */
    fun match(apps: List<AppInfo>, spoken: String): AppInfo? {
        val query = normalize(spoken)
        if (query.isEmpty()) return null

        apps.firstOrNull { it.packageName.equals(spoken.trim(), ignoreCase = true) }
            ?.let { return it }

        apps.firstOrNull { normalize(it.label) == query }?.let { return it }

        // A label the words sit inside, either way round ("유튜브 뮤직" ← "유튜브 뮤직"; "지도" ← "네이버 지도").
        apps.filter { it.label.isNotBlank() && query.length >= 2 }
            .firstOrNull { normalize(it.label).contains(query) || query.contains(normalize(it.label)) }
            ?.let { return it }

        apps.firstOrNull { query.length >= 3 && normalize(it.packageName).contains(query) }
            ?.let { return it }

        for ((word, fragments) in NICKNAMES) {
            // Only the direction the driver speaks: "유튜브 뮤직" contains "유튜브", so the longer
            // nickname is tried first and a shorter one never claims a longer app's name.
            if (!query.contains(word)) continue
            if (query.length < 2) continue
            for (fragment in fragments) {
                apps.firstOrNull { app ->
                    val label = normalize(app.label)
                    val pkg = normalize(app.packageName)
                    pkg.contains(fragment) || label.contains(fragment)
                }?.let { return it }
            }
        }
        return null
    }

    /** True when the driver meant the launcher's own settings screen, not an installed app. */
    fun wantsLauncherSettings(spoken: String): Boolean {
        val query = normalize(spoken)
        return query == "설정" || query == "세팅" || query == "settings" ||
            query == "launcher_settings" || query == "런처설정"
    }

    /** Lower-case, spaces and punctuation removed, so `네이버 지도` and `네이버지도` agree. */
    fun normalize(text: String): String =
        text.lowercase().replace(Regex("[\\s\\-_.·()\\[\\]]+"), "").trim()
}
