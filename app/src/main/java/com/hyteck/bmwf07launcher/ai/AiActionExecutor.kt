package com.hyteck.bmwf07launcher.ai

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.provider.Settings as SystemSettings
import com.hyteck.bmwf07launcher.data.AppRepository
import com.hyteck.bmwf07launcher.data.Settings
import com.hyteck.bmwf07launcher.obd.ObdLog
import kotlin.math.roundToInt

/**
 * v5.32 (2026-12-09) — what "비엠아" does with its hands.
 *
 * The model says *what* (a [AiCommand]); this class is the only place that touches Android, and it
 * exists because the unit is a platform-signed `android.uid.system` app: every control the platform
 * has — an app's own intent, the audio manager, the settings provider, the launcher's screens — is
 * open to it, and the driver asked for **all of it** (*"안드로이드에서 지금 할 수 있는 모든 권한을 다
 * 풀어, AI한테"*).
 *
 * | action | how |
 * |---|---|
 * | `navi_route` / `navi_search` | the chosen navi app's own scheme, then `geo:` — [AiNavi] |
 * | `volume_*` | `AudioManager` on `STREAM_MUSIC`, with the unit's own max index |
 * | `brightness_*` | `Settings.System.SCREEN_BRIGHTNESS` (manual mode first) |
 * | `switch_mode` | the running launcher's screens, through [Screens] |
 * | `launch_app` | a name matched against the launcher's installed-app list — [AiAppMatch] |
 * | `media_*` | **not here**: the session runs those after the sentence ([AiSession.runMedia]) |
 *
 * ### Why the result is a sentence
 *
 * An action can fail on the car in ways no test can see — a navi app that does not register the
 * scheme it documents, a brightness write the firmware refuses, an app renamed in Korean. Each of
 * those returns [AiSession.ActResult.speech], and the session says *that* instead of the model's
 * "했어": the driver is never told a thing happened that did not.
 *
 * Nothing here throws: every call is guarded and becomes a result, because this runs on the
 * assistant's worker thread and an exception there ends the launcher.
 */
class AiActionExecutor(
    private val context: Context,
    private val settings: Settings,
    private val repo: AppRepository,
    private val screens: Screens,
    private val log: (String) -> Unit = { ObdLog.add(it) }
) : AiSession.Actuator {

    /**
     * The launcher's half, so the executor does not need the activity: switching the screen and
     * opening navigation both happen on the main thread, inside the running screen.
     */
    interface Screens {
        /** Shows one of the launcher's own screens; false when the screen cannot be changed. */
        fun switchMode(screen: AiScreen): Boolean

        /**
         * Brings a navigation app forward with [intent] (already carrying the destination).
         *
         * The launcher releases its own map pane first: the home screen's map is a second copy of
         * the same app, and two of them would speak the guidance twice (the user's "왜 네비 소리가
         * 두번씩 들리지?" of 2026-11-27).
         */
        fun openNavigation(intent: Intent, label: String): Boolean

        /** The launcher screen in front, for the log ("홈", "계기판", "분할"). */
        fun currentScreen(): String
    }

    override fun run(command: AiCommand): AiSession.ActResult = try {
        when (command.kind) {
            AiActionKind.NAVI_ROUTE, AiActionKind.NAVI_SEARCH -> navigate(command)
            AiActionKind.LAUNCH_APP -> launch(command)
            AiActionKind.SWITCH_MODE -> switchMode(command)
            AiActionKind.VOLUME_UP, AiActionKind.VOLUME_DOWN, AiActionKind.VOLUME_SET,
            AiActionKind.VOLUME_MUTE, AiActionKind.VOLUME_UNMUTE -> volume(command)
            AiActionKind.BRIGHTNESS_UP, AiActionKind.BRIGHTNESS_DOWN,
            AiActionKind.BRIGHTNESS_SET -> brightness(command)
            else -> AiSession.ActResult(false, "실행기가 모르는 액션 — ${command.kind.wire}")
        }
    } catch (t: Throwable) {
        log("AI 액션 실패 — ${command.kind.wire} (${t.javaClass.simpleName})")
        AiSession.ActResult(false, "${command.kind.wire} 오류: ${t.javaClass.simpleName}")
    }

    // ------------------------------------------------------------ navigation

    /**
     * Hands the destination to the navi app the driver chose for the home screen (Naver Map
     * unless they picked another), most specific scheme first, the app alone as the last resort.
     */
    private fun navigate(command: AiCommand): AiSession.ActResult {
        val query = command.query.trim()
        if (query.isEmpty()) {
            return AiSession.ActResult(false, "목적지 없음", "어디로 갈지 다시 말해 줘.")
        }
        val pkg = settings.naviPackage?.takeIf { it.isNotBlank() } ?: AiNavi.NAVER
        val label = navName(pkg)
        val route = command.kind == AiActionKind.NAVI_ROUTE
        var seen = 0
        for (intent in AiNavi.candidates(pkg, query, route)) {
            seen++
            if (!resolves(intent)) continue
            if (screens.openNavigation(intent, label)) {
                log("AI 내비 — $query ($label, ${intent.dataString})")
                return AiSession.ActResult(true, "내비 $query ($label)")
            }
        }
        // No scheme carried it: the app itself still opens, and the driver is told the truth.
        val launch = repo.launchIntent(pkg) ?: AiNavi.appIntent(pkg)
        if (launch != null && screens.openNavigation(launch, label)) {
            log("AI 내비 — 목적지 전달 실패, 앱만 실행 ($label, 후보 $seen)")
            return AiSession.ActResult(
                true,
                "내비 앱만 실행 — $label",
                "지도는 열었는데 목적지까지는 못 넣었어. 직접 검색해 줘."
            )
        }
        log("AI 내비 — 실행 실패 ($label, 후보 $seen)")
        return AiSession.ActResult(
            false,
            "내비 실행 실패 — $label",
            "$label 를 열지 못했어. 설정에서 내비 앱을 확인해 줘."
        )
    }

    /** Only an intent some installed activity answers is started — a dead scheme is skipped. */
    private fun resolves(intent: Intent): Boolean = runCatching {
        val pm = context.packageManager
        intent.resolveActivity(pm) != null || pm.queryIntentActivities(intent, 0).isNotEmpty()
    }.getOrDefault(false)

    // ------------------------------------------------------------------ apps

    /**
     * Opens an app by the name the driver said.
     *
     * "설정" is the launcher's own settings screen, not the unit's Android settings: that is the
     * screen the driver means when he asks the launcher to show its settings, and it is the screen
     * [AiScreen.SETTINGS] addresses as well.
     */
    private fun launch(command: AiCommand): AiSession.ActResult {
        val spoken = command.app.ifBlank { command.query }.trim()
        if (spoken.isEmpty()) {
            return AiSession.ActResult(false, "앱 이름 없음", "어떤 앱을 열지 다시 말해 줘.")
        }
        if (AiAppMatch.wantsLauncherSettings(spoken)) {
            return switchModeName(AiScreen.SETTINGS, spoken)
        }
        val app = AiAppMatch.match(repo.apps, spoken)
        if (app == null) {
            log("AI 앱 실행 — 못 찾음 ($spoken)")
            return AiSession.ActResult(
                false,
                "앱 없음 — $spoken",
                "$spoken 앱을 못 찾았어. 이름을 다시 말해 줘."
            )
        }
        val intent = repo.launchIntent(app.packageName)
        if (intent == null) {
            return AiSession.ActResult(
                false,
                "실행 인텐트 없음 — ${app.packageName}",
                "${app.label} 는 열 수 있는 화면이 없어."
            )
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(intent)
            log("AI 앱 실행 — ${app.label} (${app.packageName})")
            AiSession.ActResult(true, "앱 ${app.label}")
        } catch (t: Throwable) {
            log("AI 앱 실행 실패 — ${app.packageName} (${t.javaClass.simpleName})")
            AiSession.ActResult(
                false,
                "앱 실행 실패 — ${app.packageName}",
                "${app.label} 를 열지 못했어."
            )
        }
    }

    // ---------------------------------------------------------------- screens

    private fun switchMode(command: AiCommand): AiSession.ActResult =
        switchModeName(command.screen ?: AiScreen.HOME, command.screen?.wire ?: "home")

    private fun switchModeName(screen: AiScreen, spoken: String): AiSession.ActResult {
        val ok = screens.switchMode(screen)
        log("AI 화면 전환 — $spoken → ${screen.wire} " + if (ok) "완료" else "실패")
        return AiSession.ActResult(
            ok,
            "화면 ${screen.wire}",
            if (ok) null else "화면을 바꾸지 못했어."
        )
    }

    // ----------------------------------------------------------------- volume

    /**
     * The music stream, on the unit's own index range (`getStreamMaxVolume` — 30 on this 올인원).
     *
     * `FLAG_SHOW_UI` is kept for the two steps because the unit's volume popup is the only place the
     * driver sees a number; a set ("볼륨 50") writes the index that level means on that range.
     */
    private fun volume(command: AiCommand): AiSession.ActResult {
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return AiSession.ActResult(false, "오디오 서비스 없음", "볼륨을 바꾸지 못했어.")
        val stream = AudioManager.STREAM_MUSIC
        val max = runCatching { audio.getStreamMaxVolume(stream) }.getOrDefault(30)
            .coerceAtLeast(1)
        val before = runCatching { audio.getStreamVolume(stream) }.getOrDefault(0)
        val mute: Boolean? = when (command.kind) {
            AiActionKind.VOLUME_MUTE -> true
            AiActionKind.VOLUME_UNMUTE -> false
            else -> null
        }
        if (mute != null) {
            val flag = if (mute) AudioManager.ADJUST_MUTE else AudioManager.ADJUST_UNMUTE
            runCatching { audio.adjustStreamVolume(stream, flag, 0) }
            val muted = runCatching { audio.isStreamMute(stream) }.getOrDefault(mute)
            log("AI 볼륨 — ${if (mute) "음소거" else "음소거 해제"} (지금 ${if (muted) "MUTE" else "해제"})")
            return AiSession.ActResult(true, "볼륨 ${if (mute) "음소거" else "해제"}")
        }
        when (command.kind) {
            AiActionKind.VOLUME_UP ->
                runCatching { audio.adjustStreamVolume(stream, AudioManager.ADJUST_RAISE, FLAG) }

            AiActionKind.VOLUME_DOWN ->
                runCatching { audio.adjustStreamVolume(stream, AudioManager.ADJUST_LOWER, FLAG) }

            AiActionKind.VOLUME_SET -> {
                val index = volumeIndexFor(command.level ?: 50, max)
                runCatching { audio.setStreamVolume(stream, index, FLAG) }
            }

            else -> Unit
        }
        val after = runCatching { audio.getStreamVolume(stream) }.getOrDefault(before)
        val muted = runCatching { audio.isStreamMute(stream) }.getOrDefault(false)
        if (muted && before == after) {
            // A muted stream takes the step invisibly: say so rather than "볼륨 0".
            runCatching { audio.adjustStreamVolume(stream, AudioManager.ADJUST_UNMUTE, FLAG) }
        }
        log("AI 볼륨 — ${command.kind.wire} $before → $after / $max")
        if (after == before && command.kind != AiActionKind.VOLUME_SET) {
            return AiSession.ActResult(false, "볼륨 변화 없음 ($before/$max)", "볼륨을 못 바꿨어.")
        }
        return AiSession.ActResult(true, "볼륨 $after/$max")
    }

    // ------------------------------------------------------------- brightness

    /**
     * The panel's backlight, through `Settings.System` — the path a platform-signed app may write
     * and an ordinary one may not (the manifest declares `WRITE_SETTINGS`).
     *
     * Manual mode is written first, because a unit in auto-brightness ignores the value. The floor is
     * [MIN_BRIGHTNESS] rather than 0: a black screen at night would be worse than the command not
     * working, and the 올인원 keeps its own brightness (`getCurrentBrightness`) for the panel anyway.
     */
    private fun brightness(command: AiCommand): AiSession.ActResult {
        val resolver = context.contentResolver
        val key = SystemSettings.System.SCREEN_BRIGHTNESS
        val current = runCatching { SystemSettings.System.getInt(resolver, key) }.getOrDefault(128)
        val next = when (command.kind) {
            AiActionKind.BRIGHTNESS_UP -> current + BRIGHTNESS_STEP
            AiActionKind.BRIGHTNESS_DOWN -> current - BRIGHTNESS_STEP
            else -> ((command.level ?: 50).coerceIn(0, 100) * BRIGHTNESS_MAX / 100)
        }.coerceIn(MIN_BRIGHTNESS, BRIGHTNESS_MAX)
        runCatching {
            SystemSettings.System.putInt(
                resolver,
                SystemSettings.System.SCREEN_BRIGHTNESS_MODE,
                SystemSettings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
            )
        }
        val ok = runCatching { SystemSettings.System.putInt(resolver, key, next) }.isSuccess
        if (!ok) {
            log("AI 밝기 — 쓰기 거부 (WRITE_SETTINGS)")
            return AiSession.ActResult(
                false,
                "밝기 쓰기 거부",
                "화면 밝기를 바꿀 권한이 없어."
            )
        }
        val saved = runCatching { SystemSettings.System.getInt(resolver, key) }.getOrDefault(next)
        log("AI 밝기 — ${command.kind.wire} $current → $saved / $BRIGHTNESS_MAX")
        return AiSession.ActResult(true, "밝기 $saved/$BRIGHTNESS_MAX")
    }

    private fun navName(pkg: String): String =
        AiNavi.label(pkg).ifBlank { repo.labelOf(pkg) }

    companion object {
        /** The unit's volume steps ask for a visible popup; the two sets do too. */
        private const val FLAG = AudioManager.FLAG_SHOW_UI

        /** 0..255 is the platform's backlight scale. */
        const val BRIGHTNESS_MAX = 255

        /** 15/255 — dark enough for a night drive, never a black screen. */
        const val MIN_BRIGHTNESS = 15

        /** One "밝게" is a step the driver can see. */
        const val BRIGHTNESS_STEP = 40

        /** `50` at max 30 → 15; clamped so a level never leaves the unit's own range. */
        fun volumeIndexFor(level: Int, max: Int): Int {
            if (max <= 0) return 0
            val scaled = (level.coerceIn(0, 100) / 100.0 * max).roundToInt()
            return scaled.coerceIn(0, max)
        }
    }
}
