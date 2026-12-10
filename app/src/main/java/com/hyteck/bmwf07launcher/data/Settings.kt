package com.hyteck.bmwf07launcher.data

import android.content.Context
import com.hyteck.bmwf07launcher.ai.AiVoice
import org.json.JSONArray
import org.json.JSONObject

/**
 * One saved split combination: two app slots plus the ratio they open with.
 * Presets live in the dock (CarCar style) and are created from the running screen.
 */
data class Preset(
    val name: String,
    val left: String?,
    val right: String?,
    val ratio: Int
) {
    fun isEmpty(): Boolean = left == null && right == null
}

/**
 * All persisted launcher state.
 *
 * Every write goes through [commit] instead of [android.content.SharedPreferences.Editor.apply]:
 * a head unit can lose power the instant the ignition goes off, and an asynchronous write may
 * not have reached the disk by then. The data is tiny, so the synchronous write costs nothing.
 */
class Settings(context: Context) {

    private val prefs =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun write(block: (android.content.SharedPreferences.Editor) -> Unit) {
        val editor = prefs.edit()
        block(editor)
        editor.commit()
    }

    private fun putString(key: String, value: String?) {
        write { editor ->
            if (value == null) editor.remove(key) else editor.putString(key, value)
        }
    }

    var engine: String
        get() = prefs.getString(KEY_ENGINE, ENGINE_SYSTEM) ?: ENGINE_SYSTEM
        set(value) = putString(KEY_ENGINE, value)

    /**
     * v3.0 keeps the version of the engine settings that was in use before.
     *
     * An installation that had switched itself to the virtual display engine is moved back to the
     * free-form engine: apps drawn on a virtual display cannot receive touch in this launcher, and
     * v3.0 is about stability with ordinary app permissions only.
     */
    var engineMigratedV3: Boolean
        get() = prefs.getBoolean(KEY_ENGINE_MIGRATED_V3, false)
        set(value) = write { it.putBoolean(KEY_ENGINE_MIGRATED_V3, value) }

    /**
     * v3.4: the user decided on the virtual-display engine (2026-11-24), so an installation is
     * moved to it once. Whether it actually runs is decided at launch: without Shizuku or the
     * accessibility service the launcher stays on the free-form engine (see
     * [com.hyteck.bmwf07launcher.LauncherActivity.effectiveEngine]).
     */
    var engineMigratedV4: Boolean
        get() = prefs.getBoolean(KEY_ENGINE_MIGRATED_V4, false)
        set(value) = write { it.putBoolean(KEY_ENGINE_MIGRATED_V4, value) }

    /** Left pane width percentage, 20..80. */
    var ratio: Int
        get() = prefs.getInt(KEY_RATIO, 50).coerceIn(20, 80)
        set(value) = write { it.putInt(KEY_RATIO, value.coerceIn(20, 80)) }

    var leftDpi: Int
        get() = prefs.getInt(KEY_LEFT_DPI, DEFAULT_DPI).coerceIn(MIN_DPI, MAX_DPI)
        set(value) = write { it.putInt(KEY_LEFT_DPI, value.coerceIn(MIN_DPI, MAX_DPI)) }

    var rightDpi: Int
        get() = prefs.getInt(KEY_RIGHT_DPI, DEFAULT_DPI).coerceIn(MIN_DPI, MAX_DPI)
        set(value) = write { it.putInt(KEY_RIGHT_DPI, value.coerceIn(MIN_DPI, MAX_DPI)) }

    /** Music app opened from the launcher; playback starts automatically when set. */
    var musicPackage: String?
        get() = prefs.getString(KEY_MUSIC_PACKAGE, null)
        set(value) = putString(KEY_MUSIC_PACKAGE, value)

    /**
     * v5.27 (2026-12-08) — the navigation app the home screen's map rectangle runs.
     *
     * The user's *"참 네비게이션 앱은 선택할수있도록 해야해"*: the map pane is no longer tied to Naver
     * Map. `null` means the default, [com.hyteck.bmwf07launcher.engine.HomeMapDisplay.DEFAULT_PACKAGE]
     * (Naver Map), so an installation that never opens this setting behaves exactly as before.
     */
    var naviPackage: String?
        get() = prefs.getString(KEY_NAVI_PACKAGE, null)
        set(value) = putString(KEY_NAVI_PACKAGE, value)

    var autoPlayMusic: Boolean
        get() = prefs.getBoolean(KEY_AUTO_PLAY, true)
        set(value) = write { it.putBoolean(KEY_AUTO_PLAY, value) }

    /**
     * v4.19: the PLAY delay is gone with the PLAY key (see LauncherActivity.scheduleAutoPlay).
     *
     * Until v4.18 the launcher waited a chosen number of seconds and then sent a media key, twice
     * at most. The car unit showed the system's ANR dialog over FLO anyway, while FLO was playing:
     * a boot takes a different time every drive, so there was never a delay that fitted it. The
     * player is now watched until it raises its own `MediaSession` and driven through that, so no
     * delay is asked for any more. `music_auto_play_delay` may still sit in an installed unit's
     * preferences; it is simply not read.
     */

    /**
     * v4.9: hold the play request back until a data connection exists. The unit's LTE link is
     * usually up a few seconds after boot, and streaming players refuse to start without it.
     */
    var autoPlayWaitNetwork: Boolean
        get() = prefs.getBoolean(KEY_AUTO_PLAY_WAIT_NETWORK, true)
        set(value) = write { it.putBoolean(KEY_AUTO_PLAY_WAIT_NETWORK, value) }

    /**
     * Size of the launcher's own UI (settings, app picker, app drawer) in percent.
     * 100 uses the device density; lower values fit more on a 2560×720 screen.
     */
    var uiScale: Int
        get() = prefs.getInt(KEY_UI_SCALE, 100).coerceIn(MIN_UI_SCALE, MAX_UI_SCALE)
        set(value) = write { it.putInt(KEY_UI_SCALE, value.coerceIn(MIN_UI_SCALE, MAX_UI_SCALE)) }

    /** Left/right apps of the running session, restored after a reboot when [rememberSession]. */
    var sessionLeft: String?
        get() = prefs.getString(KEY_SESSION_LEFT, null)
        set(value) = putString(KEY_SESSION_LEFT, value)

    var sessionRight: String?
        get() = prefs.getString(KEY_SESSION_RIGHT, null)
        set(value) = putString(KEY_SESSION_RIGHT, value)

    var rememberSession: Boolean
        get() = prefs.getBoolean(KEY_REMEMBER_SESSION, true)
        set(value) = write { it.putBoolean(KEY_REMEMBER_SESSION, value) }

    var bootAutostart: Boolean
        get() = prefs.getBoolean(KEY_BOOT_AUTOSTART, true)
        set(value) = write { it.putBoolean(KEY_BOOT_AUTOSTART, value) }

    var dockAtLeft: Boolean
        get() = prefs.getBoolean(KEY_DOCK_LEFT, true)
        set(value) = write { it.putBoolean(KEY_DOCK_LEFT, value) }

    var dockAutoHide: Boolean
        get() = prefs.getBoolean(KEY_DOCK_AUTO_HIDE, false)
        set(value) = write { it.putBoolean(KEY_DOCK_AUTO_HIDE, value) }

    var dockHidden: Boolean
        get() = prefs.getBoolean(KEY_DOCK_HIDDEN, false)
        set(value) = write { it.putBoolean(KEY_DOCK_HIDDEN, value) }

    // ---------------------------------------------------------------- OBD (v4.20)

    /**
     * v4.20: connect the Vgate vLinker BM+ at start-up and keep polling while the launcher runs.
     *
     * On by default because the user asked for the upgrade to arrive ready to use; the switch in
     * the settings screen turns the whole engine off, which also stops the retry loop.
     */
    var obdEnabled: Boolean
        get() = prefs.getBoolean(KEY_OBD_ENABLED, true)
        set(value) = write { it.putBoolean(KEY_OBD_ENABLED, value) }

    /** v4.20: show the live voltage / coolant badge beside the top BMW mark. */
    var obdHud: Boolean
        get() = prefs.getBoolean(KEY_OBD_HUD, true)
        set(value) = write { it.putBoolean(KEY_OBD_HUD, value) }

    /** The adapter that last connected, so a reboot goes straight back to it. */
    var obdAddress: String?
        get() = prefs.getString(KEY_OBD_ADDRESS, null)
        set(value) = putString(KEY_OBD_ADDRESS, value)

    var obdAdapterName: String?
        get() = prefs.getString(KEY_OBD_NAME, null)
        set(value) = putString(KEY_OBD_NAME, value)

    /** "BLE" or "Classic SPP" — which route worked last time. */
    var obdTransport: String?
        get() = prefs.getString(KEY_OBD_TRANSPORT, null)
        set(value) = putString(KEY_OBD_TRANSPORT, value)

    /**
     * v5.0: the screen the launcher opens with, and returns to after the app drawer or the
     * settings — `idrive` (the iDrive 8.5 home, the default the user asked for), `split` (the
     * v4.21 split screen) or `sport` (the M Sport cluster).
     *
     * The rail and the dock's `iD`/`M` buttons switch the running screen; this value is only the
     * start choice, so switching to the cluster for a moment does not change where the launcher
     * comes up next time.
     */
    var startMode: String
        get() = prefs.getString(KEY_START_MODE, MODE_IDRIVE_HOME) ?: MODE_IDRIVE_HOME
        set(value) = putString(KEY_START_MODE, value)

    /**
     * v5.32 (2026-12-09) — the button that calls "비엠아".
     *
     * `KeyEvent.KEYCODE_UNKNOWN` (0) means no button has been assigned, which is how an installation
     * that never opens the setting behaves: exactly as before, with the orb and the telemetry card
     * as the only entries. Any other value is the raw `keyCode` the driver pressed in the capture
     * screen; the meaning of the number is [com.hyteck.bmwf07launcher.ai.AiHotkey]'s business (which
     * keys may be assigned, what the button is called).
     */
    var aiKeyCode: Int
        get() = prefs.getInt(KEY_AI_KEY_CODE, 0)
        set(value) = write { it.putInt(KEY_AI_KEY_CODE, value) }

    /**
     * Forgets the assigned button, so no key calls the assistant until one is set again. */
    fun clearAiKey() = write { it.remove(KEY_AI_KEY_CODE) }

    /**
     * v5.34 (2026-12-10) — which of Gemini's voices reads the answer out loud.
     *
     * Stored as the voice name (`Zephyr`), and read back through [AiVoice.of], so a preference typed
     * by hand or left over from another build still resolves to a voice that exists: an installation
     * that never opened the setting speaks with [AiVoice.DEFAULT] (`Zephyr`, 밝고 경쾌), and the
     * v5.33 voice (`Kore`) is one tap away in the settings screen.
     */
    var aiVoice: String
        get() = AiVoice.of(prefs.getString(KEY_AI_VOICE, null)).code
        set(value) = putString(KEY_AI_VOICE, AiVoice.of(value).code)

    /**
     * v5.35 (2026-12-10) — the assistant's master switch.
     *
     * *"설정에서 AI를 껐다 켰다 할 수 있는 기능도 넣어야 될 것 같아"* — one switch at the top of the
     * AI block turns the whole assistant off: the home orb disappears, the assigned call key and the
     * accessibility key are ignored, and the call-word listener is stopped and told to stay closed
     * ([com.hyteck.bmwf07launcher.ai.AiWakeListener.stop]).
     *
     * On by default, because an installation that never opens this setting should behave exactly as
     * it did before this switch existed. Unlike [aiWake] this is not a preference about *how* the
     * assistant is called — it is whether the assistant exists at all on this screen.
     */
    var aiEnabled: Boolean
        get() = prefs.getBoolean(KEY_AI_ENABLED, true)
        set(value) = write { it.putBoolean(KEY_AI_ENABLED, value) }

    /**
     * v5.34 (2026-12-10) — does the launcher listen for the call word *"비엠아"* while it is on screen?
     *
     * v5.35 — **off by default**. The car's v5.34 drive showed why: the system recogniser is not a
     * keyword spotter, so in a cabin with music, road noise and conversation it woke the assistant on
     * its own, and each wake recorded a question, answered it and listened again — the driver's
     * *"무한 반복으로 생각하고 대답하고 생각하고 대답하고"*. A microphone that is open all the time
     * has to be something the driver asks for, not something he has to find and switch off, so this
     * is now the second switch to turn on after the master one ([aiEnabled]). Pressing the orb, the
     * telemetry card or the assigned key never needed it.
     *
     * The listener itself refuses to open the microphone on a unit without a recognition service and
     * says so in the settings screen ([com.hyteck.bmwf07launcher.ai.AiWakeListener.status]), so a
     * build where the feature cannot work is quiet instead of broken.
     */
    var aiWake: Boolean
        get() = prefs.getBoolean(KEY_AI_WAKE, false)
        set(value) = write { it.putBoolean(KEY_AI_WAKE, value) }

    var introEnabled: Boolean
        get() = prefs.getBoolean(KEY_INTRO, true)
        set(value) = write { it.putBoolean(KEY_INTRO, value) }

    var introSkipOnReturn: Boolean
        get() = prefs.getBoolean(KEY_INTRO_SKIP_RETURN, true)
        set(value) = write { it.putBoolean(KEY_INTRO_SKIP_RETURN, value) }

    var introVideoUri: String?
        get() = prefs.getString(KEY_INTRO_URI, null)
        set(value) = putString(KEY_INTRO_URI, value)

    /**
     * v4.0: the built-in M animation is no longer the default boot logo. When no video or picture
     * has been chosen the launcher starts straight into the panes; this flag is only set when the
     * user explicitly picks "기본 M 인트로" again.
     */
    var introBuiltin: Boolean
        get() = prefs.getBoolean(KEY_INTRO_BUILTIN, false)
        set(value) = write { it.putBoolean(KEY_INTRO_BUILTIN, value) }

    /**
     * v4.0 theme. The user asked for `완전블랙 / 완전블랙`: both entries paint the whole launcher
     * `#000000`, the second one without the 1dp seam between the panes.
     */
    var theme: Int
        get() = prefs.getInt(KEY_THEME, THEME_BLACK).coerceIn(THEME_BLACK, THEME_BLACK_LINE)
        set(value) = write { it.putInt(KEY_THEME, value.coerceIn(THEME_BLACK, THEME_BLACK_LINE)) }

    /**
     * MIME type of the intro media picked in the settings (v3.2: a picture is allowed as well as
     * a video). Null for an installation that picked a video before the type was stored; the
     * launcher then falls back to the file's extension.
     */
    var introMediaType: String?
        get() = prefs.getString(KEY_INTRO_MEDIA_TYPE, null)
        set(value) = putString(KEY_INTRO_MEDIA_TYPE, value)

    var lastPreset: Int
        get() = prefs.getInt(KEY_LAST_PRESET, -1)
        set(value) = write { it.putInt(KEY_LAST_PRESET, value) }

    val hiddenPackages: MutableSet<String>
        get() = (prefs.getStringSet(KEY_HIDDEN, null) ?: emptySet()).toMutableSet()

    fun addHidden(pkg: String) {
        val set = hiddenPackages
        set.add(pkg)
        write { it.putStringSet(KEY_HIDDEN, set) }
    }

    fun removeHidden(pkg: String) {
        val set = hiddenPackages
        set.remove(pkg)
        write { it.putStringSet(KEY_HIDDEN, set) }
    }

    /** Apps pinned to the top of the app drawer. */
    val favorites: MutableSet<String>
        get() = (prefs.getStringSet(KEY_FAVORITES, null) ?: emptySet()).toMutableSet()

    fun toggleFavorite(pkg: String): Boolean {
        val set = favorites
        val added = if (set.contains(pkg)) {
            set.remove(pkg)
            false
        } else {
            set.add(pkg)
            true
        }
        write { it.putStringSet(KEY_FAVORITES, set) }
        return added
    }

    // --------------------------------------------------------------- presets

    fun presets(): MutableList<Preset> {
        val raw = prefs.getString(KEY_PRESETS, null) ?: return ArrayList()
        val result = ArrayList<Preset>()
        try {
            val array = JSONArray(raw)
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                result.add(
                    Preset(
                        name = item.optString("name", ""),
                        left = if (item.isNull("left")) null else item.optString("left", null),
                        right = if (item.isNull("right")) null else item.optString("right", null),
                        ratio = item.optInt("ratio", 50).coerceIn(20, 80)
                    )
                )
            }
        } catch (ignored: Exception) {
            return ArrayList()
        }
        return result
    }

    fun savePresets(list: List<Preset>) {
        val array = JSONArray()
        for (preset in list.take(MAX_PRESETS)) {
            val item = JSONObject()
            item.put("name", preset.name)
            item.put("left", preset.left ?: JSONObject.NULL)
            item.put("right", preset.right ?: JSONObject.NULL)
            item.put("ratio", preset.ratio.coerceIn(20, 80))
            array.put(item)
        }
        putString(KEY_PRESETS, array.toString())
    }

    fun addPreset(preset: Preset): Boolean {
        val list = presets()
        if (list.size >= MAX_PRESETS) return false
        if (list.any { it.left == preset.left && it.right == preset.right && it.ratio == preset.ratio }) {
            return false
        }
        list.add(preset)
        savePresets(list)
        return true
    }

    fun removePreset(index: Int) {
        val list = presets()
        if (index in list.indices) {
            list.removeAt(index)
            savePresets(list)
        }
    }

    fun movePreset(from: Int, to: Int) {
        val list = presets()
        if (from !in list.indices || to !in list.indices || from == to) return
        val item = list.removeAt(from)
        list.add(to, item)
        savePresets(list)
    }

    fun updatePreset(index: Int, transform: (Preset) -> Preset) {
        val list = presets()
        if (index !in list.indices) return
        list[index] = transform(list[index])
        savePresets(list)
    }

    fun hasPresets(): Boolean = presets().isNotEmpty()

    companion object {
        const val ENGINE_SYSTEM = "system"
        const val ENGINE_VIRTUAL = "virtual"

        /** v5.0 start screens — the values of [com.hyteck.bmwf07launcher.data.LauncherMode]. */
        const val MODE_SPLIT = "split"
        const val MODE_IDRIVE_HOME = "idrive"
        const val MODE_SPORT = "sport"

        /** 완전블랙: pure `#000000`, rectangular panes, no seam. */
        const val THEME_BLACK = 0

        /** 완전블랙 (테두리): `#000000` with a 1dp seam between the panes. */
        const val THEME_BLACK_LINE = 1

        const val MAX_PRESETS = 12

        const val MIN_DPI = 120
        const val MAX_DPI = 360

        /** Default per-pane app scale: 200 dpi keeps a 2560×720 split readable, not huge. */
        const val DEFAULT_DPI = 200

        /** Launcher UI scale bounds in percent (see [uiScale]). */
        const val MIN_UI_SCALE = 65
        const val MAX_UI_SCALE = 130
        const val UI_SCALE_STEP = 5

        private const val PREFS_NAME = "bmw_launcher_settings"
        private const val KEY_ENGINE = "engine"
        private const val KEY_START_MODE = "start_mode"
        private const val KEY_ENGINE_MIGRATED_V3 = "engine_migrated_v3"
        private const val KEY_ENGINE_MIGRATED_V4 = "engine_migrated_v4"
        private const val KEY_RATIO = "ratio"
        private const val KEY_LEFT_DPI = "left_dpi"
        private const val KEY_RIGHT_DPI = "right_dpi"
        private const val KEY_UI_SCALE = "ui_scale"
        private const val KEY_MUSIC_PACKAGE = "music_package"
        private const val KEY_NAVI_PACKAGE = "navi_package"
        private const val KEY_AUTO_PLAY = "music_auto_play"
        private const val KEY_AUTO_PLAY_WAIT_NETWORK = "music_auto_play_wait_network"
        private const val KEY_DOCK_LEFT = "dock_left"
        private const val KEY_DOCK_AUTO_HIDE = "dock_auto_hide"
        private const val KEY_DOCK_HIDDEN = "dock_hidden"
        private const val KEY_OBD_ENABLED = "obd_enabled"
        private const val KEY_OBD_HUD = "obd_hud_enabled"
        private const val KEY_OBD_ADDRESS = "obd_adapter_address"
        private const val KEY_OBD_NAME = "obd_adapter_name"
        private const val KEY_OBD_TRANSPORT = "obd_transport"
        private const val KEY_AI_KEY_CODE = "ai_key_code"
        private const val KEY_AI_VOICE = "ai_voice"
        private const val KEY_AI_ENABLED = "ai_enabled"
        private const val KEY_AI_WAKE = "ai_wake"
        private const val KEY_INTRO = "intro_enabled"
        private const val KEY_INTRO_SKIP_RETURN = "intro_skip_return"
        private const val KEY_INTRO_URI = "intro_uri"
        private const val KEY_INTRO_BUILTIN = "intro_builtin"
        private const val KEY_THEME = "theme"
        private const val KEY_INTRO_MEDIA_TYPE = "intro_media_type"
        private const val KEY_LAST_PRESET = "last_preset"
        private const val KEY_HIDDEN = "hidden_packages"
        private const val KEY_FAVORITES = "favorite_packages"
        private const val KEY_PRESETS = "split_presets_v2"
        private const val KEY_REMEMBER_SESSION = "remember_session"
        private const val KEY_BOOT_AUTOSTART = "boot_autostart"
        private const val KEY_SESSION_LEFT = "session_left"
        private const val KEY_SESSION_RIGHT = "session_right"

        /**
         * The six combinations the user asked for on 2026-11-24, imported with one tap
         * from the settings screen (the dock starts empty, as in CarCar Launcher).
         * Keys are resolved to installed packages by [AppRepository.resolveKey].
         */
        val BMW_PRESETS = listOf(
            Triple("nmap", "flo", "네이버지도 + FLO"),
            Triple("nmap", "qq", "네이버지도 + QQ MUSIC"),
            Triple("nmap", "revanced", "네이버지도 + ReVanced"),
            Triple("tmap", "flo", "티맵 + FLO"),
            Triple("tmap", "qq", "티맵 + QQ MUSIC"),
            Triple("tmap", "revanced", "티맵 + ReVanced")
        )
    }
}
