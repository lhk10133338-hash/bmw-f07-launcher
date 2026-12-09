package com.hyteck.bmwf07launcher.ai

import android.content.Intent
import android.net.Uri

/**
 * v5.32 (2026-12-09) — "강남역까지 길 안내해줘" as an `Intent`.
 *
 * The brief names the two Naver Map schemes and the common `geo:` fallback, and the unit carries
 * more than Naver: the home screen's map pane is whatever the driver picked in settings (Naver Map,
 * T map, Kakao Navi, Kakao Map). So this file is a pure list of candidates for a chosen package,
 * most specific first:
 *
 *  1. **Naver Map** (`com.nhn.android.nmap`) — `nmap://route/car?dname=…&appname=…` for a route and
 *     `nmap://search?query=…&appname=…` for a search. `appname` is the launcher's own package, which
 *     is what Naver asks for so the map can come back to us.
 *  2. **Kakao Navi** (`com.locnall.KimGiSa`) — `kakaonavi://navigate?destname=…&appname=…`.
 *  3. **T map** (`com.skt.tmap.ku`, legacy `com.skt.tmap`) — `tmap://route?goalname=…&appname=…`.
 *  4. **`geo:0,0?q=…`** — the one address every Korean map answers, aimed at the chosen package
 *     first and then left to the system. This is also the route for Kakao Map, which has no
 *     destination scheme of its own.
 *
 * Each candidate is a whole [Intent] with the package fixed where the scheme belongs to one app, so
 * the caller can ask the [android.content.pm.PackageManager] whether it resolves before starting
 * anything — a scheme the installed version does not register is skipped, never a crash.
 *
 * Nothing here needs a Context, which is why the URI shapes are tested without the car.
 */
object AiNavi {

    const val NAVER = "com.nhn.android.nmap"
    const val KAKAO_NAVI = "com.locnall.KimGiSa"
    const val KAKAO_MAP = "net.daum.android.map"
    const val TMAP = "com.skt.tmap.ku"
    const val TMAP_LEGACY = "com.skt.tmap"

    /** The launcher's package, as Naver's `appname` parameter wants it. */
    const val APP_NAME = "com.hyteck.bmwf07launcher"

    /**
     * Where a destination can be handed to, best first.
     *
     * [route] only changes the order inside Naver Map (a route screen before a search result); every
     * other app has one destination entry point, so both kinds share it.
     */
    fun candidates(packageName: String?, query: String, route: Boolean): List<Intent> {
        val q = Uri.encode(query.trim())
        if (q.isEmpty()) return emptyList()
        val pkg = packageName?.takeIf { it.isNotBlank() } ?: NAVER
        val out = ArrayList<Intent>(4)

        when (pkg) {
            NAVER -> {
                if (route) {
                    out.add(open("nmap://route/car?dname=$q&appname=$APP_NAME", NAVER))
                    out.add(open("nmap://search?query=$q&appname=$APP_NAME", NAVER))
                } else {
                    out.add(open("nmap://search?query=$q&appname=$APP_NAME", NAVER))
                    out.add(open("nmap://route/car?dname=$q&appname=$APP_NAME", NAVER))
                }
            }

            KAKAO_NAVI -> {
                out.add(open("kakaonavi://navigate?destname=$q&appname=$APP_NAME", KAKAO_NAVI))
            }

            TMAP, TMAP_LEGACY -> {
                out.add(open("tmap://route?goalname=$q&appname=$APP_NAME", pkg))
            }
        }

        // The address every map app on the unit answers, aimed at the chosen app first.
        out.add(open("geo:0,0?q=$q", pkg))
        // …and left to whoever the system prefers, for a package with no `geo` handler.
        out.add(open("geo:0,0?q=$q", null))
        return out
    }

    /** The intent the app itself is started with when no scheme could carry the destination. */
    fun appIntent(packageName: String?): Intent? {
        val pkg = packageName?.takeIf { it.isNotBlank() } ?: return null
        return Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LAUNCHER)
            .setPackage(pkg)
    }

    /** The label the driver knows the app by, for the log and the spoken confirmation. */
    fun label(packageName: String?): String = when (packageName) {
        NAVER -> "네이버 지도"
        KAKAO_NAVI -> "카카오내비"
        KAKAO_MAP -> "카카오맵"
        TMAP, TMAP_LEGACY -> "티맵"
        null, "" -> "네이버 지도"
        else -> packageName
    }

    private fun open(uri: String, packageName: String?): Intent {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(uri))
        if (packageName != null) intent.setPackage(packageName)
        return intent
    }
}
