package com.hyteck.bmwf07launcher

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.Manifest
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Rect
import android.media.AudioManager
import android.media.browse.MediaBrowser
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.service.media.MediaBrowserService
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import android.widget.ImageView
import android.widget.FrameLayout
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import com.hyteck.bmwf07launcher.ai.AiActionExecutor
import com.hyteck.bmwf07launcher.ai.AiAssistant
import com.hyteck.bmwf07launcher.ai.AiCarState
import com.hyteck.bmwf07launcher.ai.AiHotkey
import com.hyteck.bmwf07launcher.ai.AiInvoke
import com.hyteck.bmwf07launcher.ai.AiScreen
import com.hyteck.bmwf07launcher.ai.AiSession
import com.hyteck.bmwf07launcher.ai.AiWakeListener
import com.hyteck.bmwf07launcher.ai.AiKey
import com.hyteck.bmwf07launcher.data.AppInfo
import com.hyteck.bmwf07launcher.data.AppRepository
import com.hyteck.bmwf07launcher.data.LauncherMode
import com.hyteck.bmwf07launcher.data.Preset
import com.hyteck.bmwf07launcher.data.Settings
import com.hyteck.bmwf07launcher.engine.HomeMapDisplay
import com.hyteck.bmwf07launcher.navi.NaviState
import com.hyteck.bmwf07launcher.service.NotificationAccess
import com.hyteck.bmwf07launcher.media.MusicWake
import com.hyteck.bmwf07launcher.media.NowPlaying
import com.hyteck.bmwf07launcher.ui.MTransitionSweep
import com.hyteck.bmwf07launcher.ui.ModeRail
import com.hyteck.bmwf07launcher.util.ScaledActivity
import com.hyteck.bmwf07launcher.databinding.ActivityLauncherBinding
import com.hyteck.bmwf07launcher.databinding.DockPresetBinding
import com.hyteck.bmwf07launcher.engine.Privileges
import com.hyteck.bmwf07launcher.engine.Side
import com.hyteck.bmwf07launcher.engine.SplitEngine
import com.hyteck.bmwf07launcher.engine.SystemSplitEngine
import com.hyteck.bmwf07launcher.engine.VirtualDisplayEngine
import com.hyteck.bmwf07launcher.mcu.McuLiveClient
import com.hyteck.bmwf07launcher.mcu.McuLiveState
import com.hyteck.bmwf07launcher.obd.ObdLog
import com.hyteck.bmwf07launcher.obd.ObdManager
import com.hyteck.bmwf07launcher.obd.ObdStatus
import com.hyteck.bmwf07launcher.service.LauncherAccessibilityService
import com.hyteck.bmwf07launcher.shizuku.ShizukuBridge
import com.hyteck.bmwf07launcher.touch.VirtualTouchRouter
import com.hyteck.bmwf07launcher.ui.AiOrbView
import com.hyteck.bmwf07launcher.ui.HudReading
import com.hyteck.bmwf07launcher.ui.IdriveHomeView
import com.hyteck.bmwf07launcher.ui.PanePanel
import com.hyteck.bmwf07launcher.ui.RatioMenu
import com.hyteck.bmwf07launcher.ui.SplitDock
import com.hyteck.bmwf07launcher.ui.SportClusterView
import com.hyteck.bmwf07launcher.ui.TopHud
import com.hyteck.bmwf07launcher.ui.toHudReading
import com.hyteck.bmwf07launcher.ui.withMcu
import com.hyteck.bmwf07launcher.util.applyImmersive
import com.hyteck.bmwf07launcher.util.dp
import com.hyteck.bmwf07launcher.util.setOnLongPressAction
import com.hyteck.bmwf07launcher.util.toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * CarCar-Launcher style home screen:
 * two full-bleed rectangular panes, a slim left dock (clock, preset tiles, save, drawer,
 * settings) and one-pixel divider. No top bar, no bottom bar.
 */
class LauncherActivity : ScaledActivity() {

    private lateinit var binding: ActivityLauncherBinding
    private lateinit var settings: Settings
    private lateinit var repo: AppRepository
    private var apps: List<AppInfo> = emptyList()

    private var engine: SplitEngine? = null
    private var engineMode: String = ""
    private var leftPkg: String? = null
    private var rightPkg: String? = null
    private var ratio: Int = 50
    private var fullscreen: Side? = null
    private var sessionStarted = false
    private var introShowing = false
    private var dockHidden = false
    private var currentPreset: Int = -1
    private var appliedLeftDpi: Int = 0
    private var appliedRightDpi: Int = 0
    private var appliedDockAtLeft: Boolean? = null

    /** v3.4: puts the touches that land on a pane into that pane's virtual display. */
    private val touchRouter by lazy { VirtualTouchRouter(this) }

    /** The "Shizuku 또는 접근성 서비스가 필요합니다" hint is shown once per launch. */
    private var engineHintShown = false

    /**
     * Set when the firmware refused a virtual display this run. The user's stored choice is kept
     * (a Shizuku permission can still be granted later); only this run falls back.
     */
    private var virtualRefused = false

    /** Fired when Shizuku's binder or the touch service appears: the engine may now be switched. */
    private val shizukuStateListener: (ShizukuBridge.State) -> Unit = { state ->
        handler.post {
            if (state == ShizukuBridge.State.READY) virtualRefused = false
            syncEngineWithShizuku()
        }
    }

    /** Last rectangles handed to the engine, so identical layout passes are not repeated. */
    private var lastBoundsKey: String? = null

    /** Each pane owns an inline menu overlay; neither one is a separate window any more. */
    private lateinit var leftPanel: PanePanel
    private lateinit var rightPanel: PanePanel

    private var appliedUiScale = 0

    /**
     * True only when one of the launcher's own screens (settings / app drawer) is being opened.
     * The two free-form windows are put back only on the way back from such a screen; when the
     * user closed an app window with its own × button, the launcher must leave it closed instead
     * of starting it again (v3.2 reopened it every time, without end).
     */
    private var resumeFromOwnScreen = false

    /**
     * True while the settings screen or the app drawer is being opened: the restore of the two
     * free-form windows must not compete with that screen's transition.
     */
    private var suppressAutoRestore = false

    // ------------------------------------------------------- music auto play (v4.19)

    /**
     * v4.19: the request the auto-play chain is working on — see [scheduleAutoPlay].
     *
     * No media key is sent any more, and nothing waits for a fixed delay: the chain watches the
     * music app until the app itself raises a `MediaSession`, then drives that session with
     * `MediaController.transportControls.play()` — once, twice at most, and never into a player
     * that is already playing or preparing.
     *
     * Every step carries the token of the request it belongs to: a newer request, a settings
     * change or a pane that no longer holds the music app makes the remaining steps drop out, so a
     * late step can never start something the user did not ask for. The media thread reads the
     * token too ([dispatchPlay]), hence `@Volatile`.
     */
    @Volatile
    private var autoPlayToken = 0
    private val autoPlaySteps = ArrayList<Runnable>()

    /** Why the current request was made (v4.19) — see [AutoPlayReason]. */
    private var autoPlayReason = AutoPlayReason.OPEN

    /** When the current request started; the poll gives up [AUTO_PLAY_READY_TIMEOUT_MS] after it. */
    private var autoPlayStartedAt = 0L

    /** Play requests sent for the current request — [MAX_AUTO_PLAY_PLAYS] at most (v4.19). */
    private var autoPlayPlayCount = 0

    /** When a `MediaBrowser` connection was last tried, so a slow player is not bound again (v4.19). */
    private var autoPlayBrowseAt = 0L

    /** How many `MediaBrowser` connections this request may make — [MAX_AUTO_PLAY_BROWSES] (v4.19). */
    private var autoPlayBrowseCount = 0

    /**
     * v5.4 — how many PLAY keys this request has sent.
     *
     * v4.19 removed the key because it was sent *blind* at a player that was still loading, which
     * is what answered with the ANR dialog. This is the other case: the app has raised no session at
     * all within [AUTO_PLAY_READY_TIMEOUT_MS], so there is nothing to drive with a binder call and
     * nothing that could be interrupted mid-load. One key, at that deadline, never while the app is
     * playing, and never more than [MAX_AUTO_PLAY_KEYS].
     */
    private var autoPlayKeyCount = 0

    /** The `MediaBrowser` connection in flight, if any (v4.19 — see [browseForPlayer]). */
    private var autoPlayBrowser: MediaBrowser? = null

    // --------------------------------------------- background music wake (v5.12)

    /**
     * v5.38 — the state the wake has been watching and since when, so a player that has stood in
     * `BUFFERING` since before the wake can be told apart from one that has just started
     * ([MusicWake.isStalled]). Reset at the start of every wake and moved whenever the player's
     * own callback reports a different state.
     */
    @Volatile
    private var wakeStateAt = 0L

    /** The state [wakeStateAt] belongs to (`null` = none reported yet), for [noteWakeState]. */
    @Volatile
    private var wakeStateSeen: Int? = null

    /**
     * v5.12 — the boot's own wake, separate from the auto-play chain above.
     *
     * The chain watches a player that is already up; this binds the player's `MediaBrowserService`
     * so that a player that is *not* up wakes with no screen of its own
     * ([wakeMusicInBackground]). Its token moves on every wake and on `onDestroy`, so a connection
     * that answers late can neither play nor disconnect anything the user has opened since.
     */
    private var wakeToken = 0
    private var wakeBrowser: MediaBrowser? = null
    private var wakeController: MediaController? = null

    /**
     * v5.17 — the playback callback registered on [wakeController], kept so it can be removed.
     *
     * The callback captures this activity; the player's session keeps it until it is unregistered,
     * which [closeWake] now does on every path.
     */
    private var wakeCallback: MediaController.Callback? = null

    /**
     * v5.13 — whether this wake has already subscribed to the browser's root.
     *
     * The subscription is what makes a cold Korean player hand out its queue, so it is made once per
     * connection: the first attempt subscribes, the verification attempt does not repeat it. Written
     * on the media thread, read from there, and cleared with every new wake.
     */
    @Volatile
    private var wakeSubscribed = false

    /**
     * v5.16 — what this wake has already sent, for the one summary line ([MusicWake.summaryLine]).
     *
     * Reset at the start of every wake and written on the media thread; read by the 3 s summary on
     * the main thread, so both are volatile.
     */
    @Volatile
    private var wakeMediaKeySent = false

    @Volatile
    private var wakeMediaButtonSent = false

    /** `연결됨` / `거부` / `토큰 없음` / `없음` — the browser's state in the same summary line. */
    @Volatile
    private var wakeBrowserState = "없음"

    /**
     * v4.19: every query and every request of the auto-play chain runs on this thread of the
     * launcher's own, never on the thread the screen is drawn and touched on.
     *
     * `MediaSessionManager.getActiveSessions`, a controller's `playbackState` and
     * `transportControls.play()` are binder calls into the media service and into the player's own
     * process — and the player answers when its main thread gets to it, which is exactly the
     * thread that is busy while it starts. The launcher's UI thread must not be the one waiting for
     * that answer, and the launcher's layout work must not sit in front of the player's.
     */
    private var controlThread: HandlerThread? = null
    private var controlHandler: Handler? = null

    /**
     * What kind of moment started an auto-play request (v4.19).
     *
     * - [OPEN] — the user picked the music app, or the session started with it: the app is being
     *   brought up, so it is watched until it is ready.
     * - [PRESET] — a dock preset put the app in its pane, the same thing as [OPEN].
     * - [RESIZE] — a pane's display was resized or replaced (a ratio change, a preset of the same
     *   apps). Since v4.14 the app is **not** restarted for this, so a player that was playing is
     *   still playing and one that is paused was paused by the user: no signal is sent at all
     *   (v4.19).
     */
    private enum class AutoPlayReason { OPEN, PRESET, RESIZE }

    /**
     * What the music app says about itself at one moment (v4.19) — see [readPlayer].
     *
     * @property session the app has raised a `MediaSession` the launcher may drive: it is up, and
     *   a play request may be addressed to it.
     * @property appPlaying that session is playing, buffering, connecting, fast-forwarding or
     *   rewinding: it already took a signal, and gets none from here.
     * @property mixerLive something in the audio mixer is started — not necessarily this app (a
     *   navigation prompt, another player). No request is sent while that is so: a player that is
     *   already making sound must never be toggled, and one that is silent while someone else
     *   talks can be asked a moment later.
     * @property state the first state a session reported (`null` when none has yet) — v5.38, so the
     *   wake can tell a player that is really playing from one that is only buffering.
     */
    private data class PlayerProbe(
        val session: Boolean,
        val appPlaying: Boolean,
        val mixerLive: Boolean,
        val state: Int? = null
    ) {
        /**
         * v5.38 — really playing right now ([MusicWake.isPlayingNow]). This is the wake's own
         * guard: `BUFFERING` and `CONNECTING` are a player that has taken a request and has no
         * stream yet, and v5.37 left exactly those silent for a whole drive.
         */
        val playingNow: Boolean get() = MusicWake.isPlayingNow(state)
    }
    private val restoreRunnable = Runnable {
        // v5.0: a return from the settings / drawer only restores the panes while the split
        // screen is the screen in front; the home and the cluster bring it back themselves.
        if (mode != LauncherMode.SPLIT) return@Runnable
        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return@Runnable
        if (suppressAutoRestore) return@Runnable
        if (!sessionStarted) return@Runnable
        if (leftPanel.isOpen || rightPanel.isOpen) return@Runnable
        val current = engine ?: return@Runnable
        val sides = HashSet<Side>()
        val single = fullscreen
        if (single != null) {
            if (pkgOf(single) != null) sides.add(single)
        } else {
            if (leftPkg != null) sides.add(Side.LEFT)
            if (rightPkg != null) sides.add(Side.RIGHT)
        }
        if (sides.isEmpty()) return@Runnable
        // v4.18: a return that only handed the focus back checks surfaces, not the apps.
        if (surfaceOnlyReturn) current.checkPanes(sides) else current.resume(sides)
    }

    /**
     * True while the pending return check is the surface-only one (v4.18).
     *
     * See [scheduleSurfaceCheck]: a window that covers this launcher and leaves again (a volume
     * popup, a toast, the system's "응답하지 않음" dialog, the car's own overlay) never stops this
     * activity, so no pane's app can have gone away — what it can have lost is a surface.
     */
    private var surfaceOnlyReturn = false

    /** When this activity was last resumed, so a focus gain can be told from a return. */
    private var lastResumeAt = 0L

    /** When a return check was last asked for, so one return asks for it once. */
    private var lastReturnRequestAt = 0L

    private val handler = Handler(Looper.getMainLooper())
    private val presetRows = ArrayList<DockPresetBinding>()
    private var cachedPresets: List<Preset> = emptyList()

    // ------------------------------------------------------------ top HUD (v4.13)

    /**
     * The BMW mark that stays over every launcher screen and the Orbitron clock beside it.
     *
     * The clock is hidden — the mark never is — while a menu is in front of the user: a pane's
     * inline menu or app picker, the dock's preset menu, the rename box and the ratio menu. Each
     * of them announces itself with [hudClock] under its own token, so two menus opening one after
     * the other cannot leave the clock hidden after both are gone.
     */
    private var hud: TopHud? = null
    private val hudClockOff = HashSet<String>()

    /** v4.20: the OBD snapshot is already posted on the main thread by [ObdManager]. */
    private val obdListener: (ObdStatus) -> Unit = { status -> onObdStatus(status) }

    /**
     * v5.24 — the last vLinker snapshot, kept because the 올인원's values arrive between two OBD
     * snapshots. The HUD is repainted from this one with [McuLiveClient]'s state folded in
     * ([renderReading]); nothing here waits for the other source.
     */
    private var lastObdStatus: ObdStatus = ObdStatus()

    /**
     * The 올인원's live state, delivered on the poll thread (`MN-MCU-LIVE`); the repaint is posted
     * to this activity's own thread, which is also the thread [onObdStatus] arrives on.
     */
    private val mcuListener: (McuLiveState) -> Unit = { state ->
        if (!isFinishing && !isDestroyed) handler.post { renderReading() }
    }

    /**
     * v5.25 — the reading the screen is already showing.
     *
     * The two sources deliver at different paces (the 올인원 eight times a second, the vLinker
     * several times), and every delivery used to repaint all three screens whether or not a single
     * number had changed. A parked car's identical snapshots eight times a second were pure work
     * on the unit's own CPU — the very frames the cluster needs while the car moves.
     */
    private var lastReading: HudReading? = null

    /**
     * v5.29 — the assistant, and the reading it answers from.
     *
     * The turn runs on its own thread, so it must not read [lastReading]'s mutable field or the
     * 올인원's live state off the main thread: [aiReading] is the immutable copy the last paint made,
     * published through this `@Volatile` field. If nothing has been painted yet the assistant gets
     * an empty state and says "못 읽었어" instead of a number nobody measured.
     */
    @Volatile
    private var aiReading: HudReading = HudReading()

    private var aiAssistant: AiAssistant? = null

    /**
     * v5.34 (2026-12-10) — the call word *"비엠아"* heard on this screen.
     *
     * Owned by the activity because the activity knows when the launcher is really in front
     * ([onResume]/[onPause]) and when an AI turn owns the microphone ([startAiTurn] and the phase
     * callback). Null until [setupModeScreens] has run, which is also when the screens do.
     */
    private var aiWakeListener: AiWakeListener? = null

    /**
     * v5.32 (2026-12-09) — the button the driver assigned to call "비엠아".
     *
     * Read once per resume instead of on every key: `dispatchKeyEvent` sees every press of every
     * button on the unit, and a `SharedPreferences` read there would be a disk lookup in the key
     * path. [AiHotkey.NONE] means no button, which is the state of an installation that never
     * opened the setting.
     */
    @Volatile
    private var aiHotkey: Int = AiHotkey.NONE

    /**
     * v5.35 — the master switch last painted on this screen, so [applyAiEnabled] can log a change
     * once instead of on every resume. `null` until the preferences have been read once.
     */
    private var aiEnabledApplied: Boolean? = null

    /**
     * v5.32 — the launcher's half of the assistant's actions ([AiActionExecutor.Screens]).
     *
     * It is a field rather than a block inside `setupModeScreens` because [AiAssistant] is built
     * there and takes it; every method hops to this activity's own thread, since a turn runs on
     * `MN-AI` and `setMode`/`startActivity` belong to the main one.
     */
    private val aiScreens = object : AiActionExecutor.Screens {

        override fun switchMode(screen: AiScreen): Boolean {
            if (isFinishing || isDestroyed) return false
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                when (screen) {
                    AiScreen.HOME -> setMode(LauncherMode.IDRIVE_HOME)
                    AiScreen.SPORT -> setMode(LauncherMode.SPORT)
                    AiScreen.SPLIT -> setMode(LauncherMode.SPLIT)
                    AiScreen.SETTINGS -> openSettings()
                }
            }
            return true
        }

        override fun openNavigation(intent: Intent, label: String): Boolean {
            if (isFinishing || isDestroyed) return false
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                // One Naver Map only: the home screen's copy is released before the app is brought
                // forward with the destination (the same rule as [openNaverFullScreen]).
                mapDisplay?.stop()
                if (::binding.isInitialized) {
                    binding.homeLayer.setMapLive(false)
                    binding.homeLayer.setMapNote(getString(R.string.map_loading))
                }
                try {
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    startActivity(intent)
                    ObdLog.add("AI 내비 — $label 앞으로")
                } catch (t: Throwable) {
                    ObdLog.add("AI 내비 — $label 실행 실패 (${t.javaClass.simpleName})")
                    toast("$label — ${t.javaClass.simpleName}")
                    // The map pane was released for a start that did not happen: bring it back.
                    handler.postDelayed({ startHomeMap() }, MAP_RETRY_DELAY_MS)
                }
            }
            return true
        }

        override fun currentScreen(): String = when (mode) {
            LauncherMode.SPLIT -> "분할"
            LauncherMode.SPORT -> "계기판"
            LauncherMode.IDRIVE_HOME -> "홈"
        }
    }

    /** The microphone prompt, for the first call on a fresh install (the standard build). */
    private val micPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            ObdLog.add(if (granted) "AI 마이크 권한 허용됨" else "AI 마이크 권한 거부됨")
            if (granted) {
                // v5.34 — the call-word listener needed the same permission; it starts now too.
                startWakeIfWanted()
                runAiTurn()
            } else {
                // The orb was put in LISTENING for the prompt; a refused microphone returns it to
                // its resting state instead of leaving it looking like it is hearing the driver.
                if (::binding.isInitialized) binding.homeLayer.setAiState(AiOrbView.State.IDLE)
                toast("마이크 권한이 없으면 비엠아와 말할 수 없어")
            }
        }

    // ------------------------------------------------------------ modes (v5.0)

    /**
     * v5.0: the screen the launcher is showing right now — the v4.21 split, the iDrive 8.5 home or
     * the M Sport cluster. [Settings.startMode] chooses which one it opens with; the rail and the
     * dock's `iD`/`M` buttons change it while running.
     *
     * v5.32 — `@Volatile`: the assistant's worker thread reads it for the prompt ("지금 화면: 홈")
     * and for `switch_mode`, while the main thread changes it.
     */
    @Volatile
    private var mode: LauncherMode = LauncherMode.IDRIVE_HOME

    /** The live Naver Map on the home screen; null until the home screen first comes up. */
    private var mapDisplay: HomeMapDisplay? = null

    /** The real `MediaSession` behind the home screen's media card and the cluster's media bar. */
    private var nowPlaying: NowPlaying? = null

    /** The M beam that runs along the top edge whenever the screen changes (v5.0). */
    private lateinit var sweep: MTransitionSweep

    /** `AM 1:03` for the two v5.0 screens (the split screen keeps [TopHud]'s own clock). */
    private val modeClockFormat = SimpleDateFormat("a h:mm", Locale.US)

    private val modeClockTick = object : Runnable {
        override fun run() {
            try {
                updateModeClocks()
            } catch (t: Throwable) {
                reportPaintFailure("clock", t)
            }
            handler.postDelayed(this, MODE_CLOCK_MS)
        }
    }

    private fun onObdStatus(status: ObdStatus) {
        if (!::settings.isInitialized) return
        lastObdStatus = status
        renderReading()
    }

    /**
     * v5.24 — one reading, from both sources.
     *
     * The vLinker's snapshot ([com.hyteck.bmwf07launcher.obd.ObdStatus.toHudReading]) is the base;
     * [withMcu] then takes the 올인원's speed while it moves (falling back to the vLinker's), turns
     * the gear to `R` the moment the unit says the reverse is engaged, and carries the volume and
     * the signals to the cards that print them. Without a reading — OBD off, the HUD switch off,
     * the dongle unplugged — the bar is handed an empty reading and draws its own `--` values, so
     * the layout is the same in every state.
     */
    private fun renderReading(force: Boolean = false) {
        if (!::settings.isInitialized) return
        // v5.26 — a paint can never take the launcher down. This runs on the main thread from two
        // hot sources (the vLinker's snapshots and the 올인원's eight-a-second state), on every
        // screen and behind the settings screen too; an unexpected value in one of the three views
        // used to be a process crash with nothing on screen to say where. It is written to the app
        // log instead (and to the crash record if the same frame keeps failing), and the screen
        // keeps the last picture it drew.
        try {
            val base = if (settings.obdHud) lastObdStatus.toHudReading() else HudReading()
            val reading = base.withMcu(McuLiveClient.state)
            // v5.25: nothing changed since the last paint — the same numbers are already on the glass.
            if (!force && reading == lastReading) return
            lastReading = reading
            aiReading = reading
            hud?.setReading(reading)
            if (::binding.isInitialized) {
                // v5.0: one reading, three screens — but only the one in front of the driver is drawn
                // (v5.25). The screens that are not showing are painted once when they come back
                // ([setMode] forces that), so their cards are never older than the switch.
                when (mode) {
                    LauncherMode.SPLIT -> Unit
                    LauncherMode.IDRIVE_HOME -> {
                        binding.homeLayer.setReading(reading)
                        // v5.36 — the volume cluster is not part of the reading (it is the unit's
                        // own number, or the android stream's), so it rides along with every
                        // paint: the row is then never older than the rest of the card.
                        binding.homeLayer.setVolume(volumeInfo())
                    }
                    LauncherMode.SPORT -> binding.sportLayer.setReading(reading)
                }
            }
        } catch (t: Throwable) {
            reportPaintFailure("reading", t)
        }
    }

    /** One line per failing screen and exception kind, so a repeating fault does not flood the log. */
    private val paintFailuresReported = HashSet<String>()

    // ------------------------------------------------------------ volume (v5.36)

    /**
     * The music card's three volume controls (2026-12-10).
     *
     * The card shows the 올인원's own numbers when it has answered them (`getCurrentVolume` 28 /
     * `getMaxVolume` 30 / `isVolumeMute`), and the android `STREAM_MUSIC` volume when it has not —
     * the same 30-step stream the assistant has been turning since v5.32 (`AiActionExecutor`), so
     * the display and the buttons can never be two different scales on this unit.
     *
     * Nothing is written to the unit's AIDL: `McuLiveClient` reads only, by its own design, and the
     * android mixer underneath is the path already proven in the car.
     */
    private fun volumeInfo(): IdriveHomeView.VolumeInfo {
        val stream = AudioManager.STREAM_MUSIC
        val audio = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        val echo = volumeEcho?.takeIf { SystemClock.elapsedRealtime() < volumeEchoUntil }
        if (echo != null) return echo
        // The home screen repaints ~8 times a second while the car moves, and each of these three
        // questions is a call into the audio service: half a second of caching keeps the readout
        // current without putting that on every frame's path.
        val now = SystemClock.elapsedRealtime()
        val cached = volumeCache
        if (cached != null && now - volumeCacheAt < VOLUME_CACHE_MS) return cached
        val mcu = McuLiveClient.state
        val info = IdriveHomeView.VolumeInfo(
            level = mcu.volume ?: runCatching { audio?.getStreamVolume(stream) }.getOrNull(),
            maxLevel = mcu.maxVolume ?: runCatching { audio?.getStreamMaxVolume(stream) }.getOrNull(),
            muted = mcu.mute ?: runCatching { audio?.isStreamMute(stream) }.getOrNull() ?: false
        )
        volumeCache = info
        volumeCacheAt = now
        return info
    }

    /** The last read of the three volume questions, and when it was taken. */
    private var volumeCache: IdriveHomeView.VolumeInfo? = null
    private var volumeCacheAt = 0L

    /** What the driver last did, until the unit's own poll has had time to agree with it. */
    private var volumeEcho: IdriveHomeView.VolumeInfo? = null
    private var volumeEchoUntil = 0L

    private val volumeEchoDrop = Runnable {
        volumeEcho = null
        volumeCache = null
        pushVolume()
    }

    /** One step of `STREAM_MUSIC`; a step on a muted stream lifts the mute first. */
    private fun stepVolume(delta: Int) {
        val audio = getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        val stream = AudioManager.STREAM_MUSIC
        try {
            if (runCatching { audio.isStreamMute(stream) }.getOrDefault(false)) {
                runCatching { audio.adjustStreamVolume(stream, AudioManager.ADJUST_UNMUTE, 0) }
            }
            val direction =
                if (delta > 0) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER
            runCatching { audio.adjustStreamVolume(stream, direction, AudioManager.FLAG_SHOW_UI) }
            val level = runCatching { audio.getStreamVolume(stream) }.getOrNull()
            val max = runCatching { audio.getStreamMaxVolume(stream) }.getOrNull()
            ObdLog.add("홈 볼륨 — ${if (delta > 0) "+" else "-"}1 → ${level ?: "--"}/${max ?: "--"}")
            echoVolume(IdriveHomeView.VolumeInfo(level, max, muted = false))
        } catch (t: Throwable) {
            ObdLog.add("홈 볼륨 — 조절 실패 (${t.javaClass.simpleName})".take(120))
        }
    }

    /** The speaker button: mute ⇄ unmute on the same stream. */
    private fun toggleVolumeMute() {
        val audio = getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        val stream = AudioManager.STREAM_MUSIC
        try {
            val wasMuted = runCatching { audio.isStreamMute(stream) }.getOrDefault(false)
            val flag = if (wasMuted) AudioManager.ADJUST_UNMUTE else AudioManager.ADJUST_MUTE
            runCatching { audio.adjustStreamVolume(stream, flag, 0) }
            val muted = runCatching { audio.isStreamMute(stream) }.getOrDefault(!wasMuted)
            val level = runCatching { audio.getStreamVolume(stream) }.getOrNull()
            val max = runCatching { audio.getStreamMaxVolume(stream) }.getOrNull()
            ObdLog.add("홈 볼륨 — ${if (muted) "음소거" else "음소거 해제"}")
            echoVolume(IdriveHomeView.VolumeInfo(level, max, muted))
        } catch (t: Throwable) {
            ObdLog.add("홈 볼륨 — 음소거 실패 (${t.javaClass.simpleName})".take(120))
        }
    }

    /** Shows [info] now, and the unit's own answer again once it has caught up. */
    private fun echoVolume(info: IdriveHomeView.VolumeInfo) {
        volumeEcho = info
        volumeEchoUntil = SystemClock.elapsedRealtime() + VOLUME_ECHO_MS
        pushVolume()
        handler.removeCallbacks(volumeEchoDrop)
        handler.postDelayed(volumeEchoDrop, VOLUME_ECHO_MS)
    }

    private fun pushVolume() {
        if (!::binding.isInitialized) return
        runCatching { binding.homeLayer.setVolume(volumeInfo()) }
    }
    private fun reportPaintFailure(where: String, error: Throwable) {
        val key = where + ":" + error.javaClass.simpleName
        if (!paintFailuresReported.add(key)) return
        ObdLog.add("화면 갱신 실패 · $where (${error.javaClass.simpleName}: ${error.message ?: ""})".take(200))
        Log.w(TAG, "paint failed: $where", error)
    }

    private val dockHideRunnable = Runnable { setDockHidden(true, persist = false) }

    private val boundsRunnable = Runnable { applyBounds(commit = false) }

    private val commitRunnable = Runnable { applyBounds(commit = true) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityLauncherBinding.inflate(layoutInflater)
        setContentView(binding.root)
        applyImmersive()

        // v4.13: the mark is added as the last child of the content view, so it is drawn over the
        // panes and their inline menus. It starts hidden and is shown at the end of onCreate (or
        // when the boot intro ends), so the intro is never covered. Attaching it can never take
        // the screen down: TopHud.attach returns null instead of throwing.
        // v5.30 — this screen's bar is the split screen's: no bar, no logo, just the clock and the
        // four values the driver asked to keep, floating over the panes.
        hud = TopHud.attach(this, showClock = false)?.also {
            it.setVisible(false)
            it.setCompact(true)
        }

        settings = Settings(this)
        aiHotkey = settings.aiKeyCode
        applyTheme()
        repo = AppRepository(this)
        apps = repo.apps
        ShizukuBridge.init(this)
        ShizukuBridge.addListener(shizukuStateListener)
        migrateEngine()
        leftPanel = PanePanel(this, binding.leftOverlay)
        rightPanel = PanePanel(this, binding.rightOverlay)
        appliedUiScale = settings.uiScale

        // v4.20: the vLinker session. It lives on its own thread inside ObdManager; this activity
        // only receives immutable snapshots and paints the badge, so a missing adapter, a refused
        // permission or a sleeping dongle can never touch the panes.
        val obd = ObdManager.get(this)
        obd.addListener(obdListener)
        // v5.24: the 올인원's own channel, for as long as this activity lives. It never blocks the
        // main thread (its own `MN-MCU-LIVE` thread), and a phone or an emulator simply reports
        // that the unit is not there.
        //
        // v5.25: it starts [MCU_START_DELAY_MS] after the screen is up rather than inside onCreate.
        // Two reasons, both from the user's 2026-12-08 report: the boot's music request is made
        // 1.5 s in, and the vendor APK's DEX (read once, on the engine's own thread) and two
        // `BIND_AUTO_CREATE`s of the unit's services had no business running in that window.
        McuLiveClient.addListener(mcuListener)
        handler.postDelayed({
            // v5.26 — the channel opens on the main thread's own timer; a throw here (a failed
            // thread start, a vendor APK the walker chokes on) used to be a crash a few seconds
            // after boot, on whatever screen the driver had by then.
            try {
                if (!isFinishing && !isDestroyed) McuLiveClient.start(this, this)
            } catch (t: Throwable) {
                reportPaintFailure("mcu start", t)
            }
        }, MCU_START_DELAY_MS)
        if (settings.obdEnabled) obd.start() else onObdStatus(obd.statusNow())

        ratio = settings.ratio
        binding.split.ratio = ratio

        setupDock()
        setupPanes()
        setupDivider()
        setupEngine()
        restoreSession()
        applyDockSide(force = true)
        updatePresetList()
        updateEmptyStates()
        setDockHidden(settings.dockHidden, persist = false)

        // v5.0: which of the three screens this drive starts on. The split screen's apps are
        // only started when it is really shown (see startSessionIfSplit) — a boot that opens on
        // the iDrive home must not also cold-start a navigation app and a player behind it.
        mode = LauncherMode.of(settings.startMode)
        setupModeScreens()
        sweep = MTransitionSweep(this).also { beam ->
            binding.root.addView(
                beam,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            )
        }
        applyModeVisibility(mode, animate = false)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                // v5.0: the cluster steps back to the home screen; the home is a home screen
                // and stays (a car launcher does not leave the screen on back).
                if (mode == LauncherMode.SPORT) {
                    setMode(LauncherMode.IDRIVE_HOME)
                    return
                }
                if (mode != LauncherMode.SPLIT) return
                if (leftPanel.isOpen || rightPanel.isOpen) {
                    closePanePanels()
                    return
                }
                if (fullscreen != null || (engine?.inline == false && (leftPkg != null || rightPkg != null))) {
                    if (fullscreen != null) setFullscreen(null)
                }
                // A car launcher does not leave the screen on back.
            }
        })

        val opened = handleIntent(intent)
        if (!opened) {
            if (settings.introEnabled && savedInstanceState == null) {
                playIntro()
                // v5.18: with no boot video, picture or built-in animation chosen, playIntro()
                // goes straight to the session and shows nothing — and finishIntro(), the only
                // other place that asks for the music, never runs. That was the boot that stayed
                // silent. An intro that is really showing starts the music when it finishes.
                if (!introShowing) startStartupMusic()
            } else {
                startSessionIfSplit()
                // v5.4: the home and the cluster have no panes to cold-start, so the music app has
                // to be asked for its playback here (see startStartupMusic — since v5.10 that is
                // the media-session watch alone, with no activity start).
                startStartupMusic()
            }
        }
        if (!introShowing) showHud()
        scheduleDockHide()
    }

    // ---------------------------------------------------------------- modes (v5.0)

    /**
     * Wires the two new screens and the media watcher once, on the activity's own thread.
     *
     * Nothing here touches a virtual display: the split screen's engine is built as before, and
     * the home screen's map display is only made when the home screen is really shown.
     */
    private fun setupModeScreens() {
        val home = binding.homeLayer
        home.onRailPick = { item -> onRailPick(item) }
        home.onQuickLaunch = { quick -> onQuickLaunch(quick) }
        home.onDriveMode = { setMode(LauncherMode.SPORT) }
        home.onMediaToggle = { nowPlaying?.toggle() }
        home.onMediaNext = { nowPlaying?.next() }
        home.onMediaPrevious = { nowPlaying?.previous() }
        home.onOpenPlayer = { openPlayer() }
        // v5.36 — the music card's volume cluster. The unit's own numbers are what the card shows
        // (28/30), so the same `STREAM_MUSIC` the assistant has been turning since v5.32 is what
        // these three controls move; [refreshVolume] pushes the result back to the card at once and
        // again after the unit's own poll has had time to answer.
        home.onVolumeDown = { stepVolume(-1) }
        home.onVolumeUp = { stepVolume(+1) }
        home.onVolumeMute = { toggleVolumeMute() }
        // The card opens with the unit's own numbers rather than an empty row.
        pushVolume()
        // v5.28 — calling the AI (the orb or the telemetry card) leaves one line in the app's own
        // log until the microphone arrives, so the touch can be proved in the car from the settings
        // screen without a new screen: `AI 호출 — IDLE → THINKING`.
        var lastAiState = home.aiOrb.state
        home.onAiInvoke = { state ->
            ObdLog.add("AI 호출 — $lastAiState → $state")
            lastAiState = state
        }

        // v5.29 — the microphone, Gemini and the TTS are behind that tap now.
        aiAssistant = AiAssistant(
            context = this,
            carState = { AiCarState.of(aiReading) },
            onPhase = { phase, _ ->
                binding.homeLayer.setAiState(
                    when (phase) {
                        AiSession.Phase.IDLE -> AiOrbView.State.IDLE
                        AiSession.Phase.LISTENING -> AiOrbView.State.LISTENING
                        AiSession.Phase.THINKING -> AiOrbView.State.THINKING
                        AiSession.Phase.SPEAKING -> AiOrbView.State.SPEAKING
                    }
                )
                // v5.34 — the call-word listener yields the microphone for the whole turn and takes
                // it back only once the turn is truly over (a beat after IDLE, so `AiRecorder`'s
                // microphone is closed first).
                if (phase == AiSession.Phase.IDLE) aiWakeListener?.resume()
                else aiWakeListener?.pause("AI 대화")
            },
            onOutcome = { outcome ->
                // What was not spoken is shown: a unit without a Korean voice still answers.
                if (!outcome.spoken) {
                    val text = outcome.answer ?: outcome.failure
                    if (!text.isNullOrBlank()) toast(text)
                }
            },
            onLevel = { level -> binding.homeLayer.setAiLevel(level) },
            // v5.30 — the media card is the third witness to "is the music playing" (the session
            // list and `isMusicActive` can both be blind on this unit), so the gate is given it.
            musicCard = { nowPlaying?.current() },
            // v5.32 — the assistant's hands: the screens, the settings screen and the map pane it
            // has to release before a navigation app is handed a destination.
            screens = aiScreens
        )
        home.onAiTap = { startAiTurn() }
        // A finger on the orb itself is the same entry as a finger on the telemetry card.
        home.aiOrb.onTap = { startAiTurn() }

        // v5.34 — *"이번에 호출어 기능도 넣어줘"*: the call word "비엠아" heard while the launcher is on
        // screen. The listener opens the microphone only on this screen, gives it up for every AI
        // turn (above), and reports honestly in the settings screen when this unit has no recogniser
        // at all (see [AiWakeListener]).
        aiWakeListener = AiWakeListener(
            context = this,
            onWake = { heard ->
                ObdLog.add("AI 호출 — 호출어 \"$heard\"")
                startAiTurn()
            }
        )
        // v5.35 — the master switch can already be off on the first screen of this process.
        applyAiEnabled()

        val sport = binding.sportLayer
        sport.onRailPick = { item -> onRailPick(item) }
        // v5.30 — the split screen's rail is the same rail: one handler for all three screens.
        binding.splitRail.onPick = { item -> onRailPick(item) }
        // v5.3 (2026-12-04): the cluster's own three shortcuts and its media pill. Until now the
        // cluster's `onTouchEvent` accepted every touch and wired none of them, so `HOME`,
        // `SPLIT v4.21` and `NAVER MAP` were painted but dead ("이거 버튼 안되고").
        sport.onShortcut = { shortcut ->
            when (shortcut) {
                SportClusterView.Shortcut.HOME -> setMode(LauncherMode.IDRIVE_HOME)
                SportClusterView.Shortcut.SPLIT -> setMode(LauncherMode.SPLIT)
                SportClusterView.Shortcut.NAVER -> openNaverFullScreen()
            }
        }
        sport.onMediaToggle = { nowPlaying?.toggle() }

        nowPlaying = NowPlaying(this).also { source ->
            source.onChanged = { snapshot ->
                binding.homeLayer.setNowPlaying(snapshot)
                binding.sportLayer.setNowPlaying(snapshot)
            }
        }

        home.setReading(HudReading())
        sport.setReading(HudReading())
        updateModeClocks()

        // v5.0: Naver Map's navigation notification is parsed by NavigationListenerService and
        // published here; the home screen's top-centre card is the only reader.
        NaviState.observe { state -> binding.homeLayer.setNaviState(state) }

        // v5.0: on the platform-signed build the launcher may put its own listener on the enabled
        // list; elsewhere the settings screen opens the system list once.
        Thread {
            runCatching { NotificationAccess.tryEnableSilently(this) }
        }.apply { isDaemon = true }.start()
    }

    /**
     * v5.29 — the AI's one entry: a tap on the orb or on the telemetry card.
     *
     * The microphone permission is asked for here, once, and only then does a turn start: a
     * recording that would fail on the permission check is not worth five seconds of the orb
     * saying it is listening.
     */
    private fun startAiTurn() {
        val assistant = aiAssistant ?: return
        // v5.35 — the driver's master switch: with the assistant off there is no microphone, no
        // answer and no orb, from the orb, the card, the key or a call word alike.
        if (!::settings.isInitialized || !settings.aiEnabled) {
            ObdLog.add("AI 호출 — 꺼져 있음 (설정의 AI 마스터)")
            return
        }
        // A second tap during a turn must not paint LISTENING over the answer being spoken.
        if (assistant.isBusy()) {
            toast("아직 대답하는 중이야")
            return
        }
        val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (!granted) {
            ObdLog.add("AI 호출 — 마이크 권한 요청")
            if (::binding.isInitialized) binding.homeLayer.setAiState(AiOrbView.State.LISTENING)
            runCatching { micPermission.launch(Manifest.permission.RECORD_AUDIO) }
            return
        }
        // v5.34 — the microphone changes hands here and nowhere else: the call-word recogniser is
        // closed before the recorder opens, which is the one failure this feature must not cause.
        aiWakeListener?.pause("AI 대화")
        // Immediate feedback: the turn's own LISTENING phase arrives with the first audio frame,
        // and the driver's finger should not wait for it.
        if (::binding.isInitialized) binding.homeLayer.setAiState(AiOrbView.State.LISTENING)
        ObdLog.add("AI 호출 — 비엠아")
        assistant.startTurn()
    }

    /** Starts one turn on the assistant's own thread; the phases come back on the main one. */
    private fun runAiTurn() {
        val assistant = aiAssistant ?: return
        if (assistant.isBusy()) {
            toast("아직 대답하는 중이야")
            return
        }
        startAiTurn()
    }

    /**
     * v5.34 — starts the call-word listener when the driver asked for it and this unit can do it.
     *
     * Called from [onResume] and from the microphone permission's result: a switch that is on but
     * has no permission yet is the one state where the driver would think the feature is broken.
     */
    private fun startWakeIfWanted() {
        val listener = aiWakeListener ?: return
        // The first `onResume` can arrive before the preferences are read (v5.33's guarded
        // `aiHotkey` access above is the same case): nothing to start yet, and nothing to crash.
        if (!::settings.isInitialized) return
        // v5.35 — and the master switch is checked before the call-word switch: with the assistant
        // off the listener is stopped outright, even if the driver had turned listening on.
        if (!settings.aiEnabled) {
            listener.stop()
            return
        }
        if (!settings.aiWake) {
            listener.stop()
            return
        }
        val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (!granted) {
            listener.stop()
            return
        }
        listener.start()
    }

    /**
     * v5.35 — tells the home screen whether the assistant exists, and stops the microphone if not.
     *
     * Called from [onResume] (the settings screen is the only place the switch can change) and from
     * [setupModeScreens] so a launcher that starts with the switch already off never paints the orb.
     */
    private fun applyAiEnabled() {
        if (!::settings.isInitialized) return
        val on = settings.aiEnabled
        if (aiEnabledApplied == on) return
        aiEnabledApplied = on
        if (::binding.isInitialized) binding.homeLayer.setAiEnabled(on)
        if (!on) {
            aiWakeListener?.stop()
            ObdLog.add("AI 마스터 — 꺼짐, 오브·호출 키·호출어 모두 무시")
        } else {
            ObdLog.add("AI 마스터 — 켜짐")
        }
    }

    private fun onRailPick(item: ModeRail.Item) {
        when (item) {
            ModeRail.Item.HOME -> setMode(LauncherMode.IDRIVE_HOME)
            ModeRail.Item.SPLIT -> setMode(LauncherMode.SPLIT)
            ModeRail.Item.NAVI -> {
                // v5.1 (2026-12-04): the home screen's map is a preview in a fixed rectangle, so
                // `NAVI` on the home screen opens the real app full screen. From any other screen
                // it still means "bring the home screen's map forward", which cannot start a
                // second Naver Map and let it speak twice.
                if (mode == LauncherMode.IDRIVE_HOME) {
                    openNaverFullScreen()
                } else {
                    setMode(LauncherMode.IDRIVE_HOME)
                    handler.postDelayed({ mapDisplay?.ensureRunning() }, 350L)
                }
            }
            ModeRail.Item.CAR -> setMode(LauncherMode.SPORT)
            ModeRail.Item.APPS -> openDrawer()
            ModeRail.Item.SET -> openSettings()
        }
    }

    private fun onQuickLaunch(quick: com.hyteck.bmwf07launcher.ui.IdriveHomeView.Quick) {
        if (quick == com.hyteck.bmwf07launcher.ui.IdriveHomeView.Quick.NAVER) {
            // v5.1 (2026-12-04): the chip is the map that is already drawn on the right of the
            // home screen — pressing it opens Naver Map itself, full screen, at the same place
            // and route the preview was showing (see [openNaverFullScreen]).
            openNaverFullScreen()
            return
        }
        val pkg = resolveChip(quick.key)
        if (pkg == null) {
            toast("${quick.label} — ${getString(R.string.app_missing)}")
            return
        }
        val intent = repo.launchIntent(pkg) ?: return
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            startActivity(intent)
        } catch (e: Exception) {
            toast("${quick.label} — ${e.javaClass.simpleName}")
        }
    }

    /** The five quick-bar entries; `bimmerlink` and `dashboard` are found by name. */
    private fun resolveChip(key: String): String? = when (key) {
        "nmap" -> repo.resolveKey("nmap")?.packageName
        "flo" -> repo.resolveKey("flo")?.packageName
        "youtube" -> repo.resolveKey("revanced")?.packageName
        "bimmerlink" -> apps.firstOrNull {
            it.packageName.contains("bimmerlink", true) || it.label.contains("bimmerlink", true)
        }?.packageName
        "dashboard" -> apps.firstOrNull {
            it.packageName.contains("dashboard", true) || it.label.contains("dashboard", true) ||
                it.label.contains("대시보드") || it.packageName.contains("cardash", true)
        }?.packageName
        else -> null
    }

    private fun openPlayer() {
        val pkg = nowPlaying?.current()?.packageName?.takeIf { it.isNotBlank() }
            ?: settings.musicPackage
            ?: return
        val intent = repo.launchIntent(pkg) ?: return
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { startActivity(intent) }
    }

    /**
     * Shows one of the three screens (v5.0).
     *
     * Leaving the split screen freezes both panes instead of letting them draw behind an invisible
     * layer; leaving the home screen releases the map's display, because a second Naver Map would
     * be started in a split pane on the next switch and both would speak (the user's report of
     * 2026-11-27). Coming back rebuilds each of them on its own terms.
     */
    private fun setMode(next: LauncherMode, initial: Boolean = false) {
        val previous = mode
        if (next == previous && !initial) return
        mode = next

        if (previous == LauncherMode.SPLIT && next != LauncherMode.SPLIT) suspendSplitPanes()
        if (previous == LauncherMode.IDRIVE_HOME && next != LauncherMode.IDRIVE_HOME) {
            mapDisplay?.stop()
            nowPlaying?.stop()
            handler.removeCallbacks(modeClockTick)
        }
        if (previous == LauncherMode.SPORT && next != LauncherMode.SPORT) {
            handler.removeCallbacks(modeClockTick)
        }

        applyModeVisibility(next)

        // v5.25: the screen that just came forward is painted once with the current reading —
        // while it was behind another one it was deliberately not repainted.
        if (::settings.isInitialized) renderReading(force = true)

        when (next) {
            LauncherMode.SPLIT -> enterSplit()
            LauncherMode.IDRIVE_HOME -> enterHome()
            LauncherMode.SPORT -> enterSport()
        }
        Log.i(TAG, "mode ${previous.stored} -> ${next.stored}")
    }

    /**
     * Brings one screen in front of the others.
     *
     * v5.0 transition (the user's 2026-12-04 request): the M beam sweeps the top edge, the
     * incoming screen arrives with a 300 ms `PathInterpolator(0.22, 1, 0.36, 1)` fade and a short
     * slide, and the outgoing one crossfades away. The **split screen only ever crossfades** — it
     * is two live virtual displays in `TextureView`s, and this unit's SurfaceFlinger draws only on
     * the surface a display was created against (v4.5), so it is never translated or scaled; its
     * panes are frozen first by [suspendSplitPanes]. Nothing is detached: the split layer stays
     * `INVISIBLE` (not `GONE`) while another screen is in front, so its surfaces survive the
     * switch.
     */
    private fun applyModeVisibility(next: LauncherMode, animate: Boolean = true) {
        // v5.30 — the panel belongs to the split screen; it never floats over another one.
        if (next != LauncherMode.SPLIT) hideSplitMenu()
        binding.dockEdge.visibility =
            if (next == LauncherMode.SPLIT && dockHidden) View.VISIBLE else View.GONE
        binding.homeLayer.setRailSelected(
            if (next == LauncherMode.IDRIVE_HOME) ModeRail.Item.HOME else null
        )
        binding.splitRail.selected = if (next == LauncherMode.SPLIT) ModeRail.Item.SPLIT else null
        binding.sportLayer.setRailSelected(
            if (next == LauncherMode.SPORT) ModeRail.Item.CAR else null
        )

        val incoming: View = when (next) {
            LauncherMode.SPLIT -> binding.splitLayer
            LauncherMode.IDRIVE_HOME -> binding.homeLayer
            LauncherMode.SPORT -> binding.sportLayer
        }
        val layers = listOf(binding.splitLayer, binding.homeLayer, binding.sportLayer)
        val outgoing = layers.filter { it !== incoming && it.visibility == View.VISIBLE }

        val crossfade = PathInterpolator(0.22f, 1f, 0.36f, 1f)
        if (!animate) {
            layers.forEach {
                it.animate().cancel()
                it.alpha = 1f
                it.translationX = 0f
                it.scaleX = 1f
                it.scaleY = 1f
            }
            binding.splitLayer.visibility =
                if (next == LauncherMode.SPLIT) View.VISIBLE else View.INVISIBLE
            binding.homeLayer.visibility =
                if (next == LauncherMode.IDRIVE_HOME) View.VISIBLE else View.GONE
            binding.sportLayer.visibility =
                if (next == LauncherMode.SPORT) View.VISIBLE else View.GONE
            return
        }

        incoming.animate().cancel()
        incoming.visibility = View.VISIBLE
        incoming.alpha = 0f
        val slide = if (incoming === binding.splitLayer) 0f else 46f
        incoming.translationX = slide
        incoming.scaleX = if (slide == 0f) 1f else 0.988f
        incoming.scaleY = incoming.scaleX
        incoming.animate()
            .alpha(1f)
            .translationX(0f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(MODE_FADE_MS)
            .setInterpolator(crossfade)
            .start()

        outgoing.forEach { view ->
            view.animate().cancel()
            view.animate()
                .alpha(0f)
                .setDuration(MODE_FADE_MS - 100L)
                .setInterpolator(crossfade)
                .withEndAction {
                    if (view !== incomingFor(mode)) {
                        // `INVISIBLE`, not `GONE`, for the split screen: a detached `TextureView`
                        // loses its surface (v4.5). The home and the cluster can go.
                        view.visibility =
                            if (view === binding.splitLayer) View.INVISIBLE else View.GONE
                    }
                    view.alpha = 1f
                    view.translationX = 0f
                    view.scaleX = 1f
                    view.scaleY = 1f
                }
                .start()
        }

        sweep.play()
    }

    private fun incomingFor(target: LauncherMode): View = when (target) {
        LauncherMode.SPLIT -> binding.splitLayer
        LauncherMode.IDRIVE_HOME -> binding.homeLayer
        LauncherMode.SPORT -> binding.sportLayer
    }

    private fun suspendSplitPanes() {
        if (leftPanel.isOpen || rightPanel.isOpen) closePanePanels()
        handler.removeCallbacks(restoreRunnable)
        engine?.setPaneVisible(Side.LEFT, false)
        engine?.setPaneVisible(Side.RIGHT, false)
    }

    private fun enterSplit() {
        engine?.setPaneVisible(Side.LEFT, true)
        engine?.setPaneVisible(Side.RIGHT, true)
        showHud()
        if (!sessionStarted) {
            // First visit to the split screen this run: the panes come up now, not at the boot.
            restoreSession()
            updateEmptyStates()
            startSession()
            scheduleBounds(commit = true)
        } else {
            scheduleRestore()
            scheduleBounds(commit = true)
        }
        scheduleDockHide()
    }

    /**
     * v5.1 (2026-12-04) — `NAVER MAP` on the home screen and `NAVI` on the rail while the home
     * screen is up: open **Naver Map itself, full screen**.
     *
     * The picture on the right of the home screen is that app running on a virtual display of its
     * own. Bringing the phone's own copy forward while that one is still alive would put two
     * Naver Maps on the unit and both would speak (the user's "왜 네비 소리가 두번씩 들리지?" of
     * 2026-11-27), so the home copy is released first — [HomeMapDisplay.stop] detaches the surface
     * and releases the display, and the app's task is moved off that display by the platform.
     * The launch intent then resumes that same task on the main display, so a route that was being
     * guided is kept rather than restarted. Coming back to the launcher starts the preview again
     * in the right-hand rectangle ([startHomeMap] from `onResume`).
     */
    private fun openNaverFullScreen() {
        mapDisplay?.stop()
        binding.homeLayer.setMapLive(false)
        binding.homeLayer.setMapNote(getString(R.string.map_loading))
        val intent = repo.launchIntent(settings.naviPackage ?: HomeMapDisplay.DEFAULT_PACKAGE)
        if (intent == null) {
            toast(getString(R.string.mode_navi_missing))
            return
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            startActivity(intent)
        } catch (e: Exception) {
            toast("NAVER MAP — ${e.javaClass.simpleName}")
        }
    }

    /**
     * Starts (or re-points) the live map in the home screen's rectangle. Called when the home
     * screen is entered and on every resume, so a map released by [openNaverFullScreen] or by a
     * trip into another app is back in place when the launcher is in front again.
     */
    private fun startHomeMap() {
        if (mode != LauncherMode.IDRIVE_HOME || isFinishing || isDestroyed) return
        val home = binding.homeLayer
        home.post {
            if (mode != LauncherMode.IDRIVE_HOME || isFinishing || isDestroyed) return@post
            // v5.26 — making the map's display can fail on this firmware (a refused trusted
            // display, a SurfaceTexture that went away between the post and the run). That is a
            // note on the map rectangle, never a crash of the launcher.
            try {
                val display = mapDisplay ?: HomeMapDisplay(
                    this,
                    home.mapTexture,
                    { displayId, event -> touchRouter.handle(displayId, event) },
                    { state, note -> home.setMapNote(note) },
                    { home.setMapLive(true) }
                ).also { mapDisplay = it }
                // v5.27 — the app the user chose in settings (Naver Map unless they picked
                // another one). Setting it on a running display releases the old app's display
                // and starts the new one, so the pane switches as soon as they come back.
                display.packageName = settings.naviPackage ?: HomeMapDisplay.DEFAULT_PACKAGE
                display.start()
            } catch (t: Throwable) {
                home.setMapNote("지도 화면을 만들 수 없습니다 (${t.javaClass.simpleName})")
                reportPaintFailure("map", t)
            }
        }
    }

    private fun enterHome() {
        val home = binding.homeLayer
        home.setRailSelected(ModeRail.Item.HOME)
        home.playEntrance()
        updateModeClocks()
        nowPlaying?.start()
        home.setNowPlaying(nowPlaying?.current())
        startHomeMap()
        handler.removeCallbacks(modeClockTick)
        handler.postDelayed(modeClockTick, MODE_CLOCK_MS)
    }

    private fun enterSport() {
        binding.sportLayer.setRailSelected(ModeRail.Item.CAR)
        binding.sportLayer.playEntrance()
        binding.sportLayer.playGauges()
        updateModeClocks()
        nowPlaying?.start()
        binding.sportLayer.setNowPlaying(nowPlaying?.current())
        handler.removeCallbacks(modeClockTick)
        handler.postDelayed(modeClockTick, MODE_CLOCK_MS)
    }

    /** The split screen's apps start only when the split screen is really shown (v5.0). */
    private fun startSessionIfSplit() {
        if (mode != LauncherMode.SPLIT) return
        startSession()
    }

    /**
     * v5.4 — the boot's music, for the two screens that do not have panes.
     *
     * Until v5.3 the auto-play chain started only from [launchApp], and with the split screen that
     * was enough: the panes were cold-started at the boot and the music app among them. v5.0 made
     * the iDrive home the first screen, and the home starts no pane at all — so the chain was never
     * scheduled and the car booted into silence, which is what the user reported on 2026-12-04
     * (*"음악 자동 재생 기능이 안 먹히는 것 같은데"*).
     *
     * v5.10 (2026-12-05): the v5.5 wake-up is gone — the launcher no longer starts the player's
     * activity at the boot. The user runs the music app himself in a split pane, and the activity
     * that was started only to wake the process put its own screen in front of the home for a
     * moment. What is left is the v4.19 chain and nothing else: the player's own `MediaSession` is
     * watched and then asked to play ([scheduleAutoPlay]). A player that is already up takes the
     * request; one that is dead is left alone instead of being dragged onto the screen.
     *
     * Nothing is started when the split screen is the first one (its panes do it themselves).
     */
    private fun startStartupMusic() {
        // v5.30 (2026-12-09) — the split screen asks for the music too.
        //
        // v5.4 skipped it there on the assumption that the pane's own launch would start the
        // player, and v5.25 kept the skip in the retry. The driver's report (*"이번에 런처바꾸고 나서
        // 자동재생 안되던데"*) is that it does not: a split pane that comes back paused (or a player
        // whose pane was restored empty) left the whole drive silent, and the split screen is the
        // one he boots into. The wake leaves a player that is already playing alone
        // ([MusicWake.mayWake]), so asking here cannot start a second song.
        if (!settings.autoPlayMusic) return
        val pkg = settings.musicPackage
        if (pkg == null) {
            // v5.18: say so in the car's own log instead of staying silent about it.
            wakeLog("음악 앱이 지정되지 않아 자동 재생을 건너뜁니다 (설정에서 음악 앱을 고르세요)")
            return
        }
        if (repo.installedOrNull(pkg) == null) {
            Log.i(TAG, "auto play: the designated music app $pkg is not installed")
            wakeLog("$pkg 이(가) 설치되어 있지 않아 자동 재생을 건너뜁니다")
            return
        }
        handler.postDelayed({
            // v5.26 — the whole boot-music block is guarded: it runs 1.5 s after the screen is up,
            // before any of the values it talks about exist.
            try {
                if (isFinishing || isDestroyed) return@postDelayed
                // v5.12: the background wake goes first — it is the only path that can start a player
                // that is not running yet — and the v4.19 chain runs beside it, so a session that is
                // already up is driven exactly as before.
                wakeMusicInBackground(pkg)
                scheduleAutoPlay(pkg, AutoPlayReason.OPEN)
                // v5.25: and it is looked at again a few seconds later while the player still says it
                // is not playing (see [scheduleStartupMusicRetry]).
                scheduleStartupMusicRetry(pkg, 0)
            } catch (t: Throwable) {
                reportPaintFailure("startup music", t)
            }
        }, STARTUP_AUTO_PLAY_DELAY_MS)
        wakeLog(
            "부팅 음악: ${STARTUP_AUTO_PLAY_DELAY_MS / 1000}초 뒤 요청, " +
                "재시도 ${STARTUP_MUSIC_RETRIES.size}회 예약 ($pkg, 모드 ${mode.stored})"
        )
    }

    /**
     * v5.25 — the boot's music, asked for again while the player is still silent.
     *
     * The user's report of 2026-12-08 was that the auto-play that had worked up to v5.23 stopped
     * working on v5.24, with the coroutine of the boot unchanged: the request is one shot, and a
     * player that was still coming up (a fresh install, a process the system had just stopped, a
     * media service that was not ready for a key) missed it for the whole drive. A second and a
     * third look cost nothing when the first one worked — [MusicWake.mayWake] keeps a playing
     * player from being sent anything at all, which is the v5.17 rule this reuses — and they are
     * what makes the boot self-correcting instead of silent.
     */
    private fun scheduleStartupMusicRetry(pkg: String, attempt: Int) {
        val delay = STARTUP_MUSIC_RETRIES.getOrNull(attempt) ?: return
        handler.postDelayed({
            // v5.26 — the whole retry is inside a guard: it runs on the main thread long after the
            // boot (a player that is still silent), and an exception here used to take the process
            // down while the driver was on another screen entirely.
            try {
                if (isFinishing || isDestroyed) return@postDelayed
                // v5.30 — no mode test: a silent split screen is exactly the boot this retry is
                // for (see [startStartupMusic]).
                if (!settings.autoPlayMusic || settings.musicPackage != pkg) return@postDelayed
                probePlayer(pkg) { probe ->
                    if (isFinishing || isDestroyed) return@probePlayer
                    // v5.38 — `BUFFERING` is not "playing": a player that is still buffering is
                    // given the wake, which asks it through its own session and not with a key.
                    if (!MusicWake.mayWake(probe.playingNow)) {
                        wakeLog("음악 재시도 ${attempt + 1} 생략 — 이미 재생 중")
                        return@probePlayer
                    }
                    wakeLog(
                        "음악 재시도 ${attempt + 1}/${STARTUP_MUSIC_RETRIES.size} — " +
                            "${delay / 1000}초가 지나도 멈춰 있어 한 번 더 요청"
                    )
                    wakeMusicInBackground(pkg)
                    scheduleStartupMusicRetry(pkg, attempt + 1)
                }
            } catch (t: Throwable) {
                reportPaintFailure("music retry", t)
            }
        }, delay)
    }

    /**
     * v5.12 (2026-12-06) — wakes the boot's music app **in the background**, never on screen.
     *
     * The user's report was that the boot's music had to appear as a screen for a moment (v5.5's
     * wake-up started the player's activity, which v5.10 removed because it covered the home):
     * *"음악 앱을 전체 화면(Activity)으로 띄우지 않고 백그라운드에서만 깨워서 자동재생"*. So:
     *
     *  1. the app's `MediaBrowserService` is looked up (`queryIntentServices` on
     *     `android.media.browse.MediaBrowserService` for its package, the same lookup
     *     [browseForPlayer] uses);
     *  2. a `MediaBrowser` is bound to it — a service binding, not an activity start: the player's
     *     process comes up and registers its `MediaSession` with nothing of its own on screen;
     *  3. the token the service hands back is wrapped in a `MediaController` and, on the media
     *     thread, taken through [MusicWake.wakeSteps] — `prepare()` first, then one
     *     `subscribe(root)`, then `play()`. v5.13: a cold player has no queue until it is prepared
     *     and its root is browsed, which is why v5.12's bare `play()` left the boot silent;
     *  4. the request is looked at once more [WAKE_VERIFY_MS] later — a player that is still paused
     *     or stopped because its stream had not connected yet gets the same steps once more, plus
     *     one package-scoped `ACTION_MEDIA_BUTTON` ([MusicWake.verifyNeedsRetry]); a player that is
     *     stuck in `BUFFERING`/`CONNECTING` gets one more `play()` and no button (v5.38);
     *  5. the connection is dropped [WAKE_HOLD_MS] after it was made (or when the controller is
     *     released): long enough for the player's own foreground service to take over, short enough
     *     that nothing of the launcher's is left bound in the player's process.
     *
     * Every step writes one `음악 기상:` line to the launcher's own log ([wakeLog]) — the service
     * was or was not found, the connection took or was refused, what the player's `PlaybackState`
     * did — so the reason a boot stayed silent can be read from the settings screen in the car
     * without a cable.
     *
     * An app that publishes no browsable service is asked with one explicit `ACTION_MEDIA_BUTTON`
     * broadcast to its own package ([sendMediaButton]), and that request is repeated once
     * [WAKE_RETRY_MS] later. **No path in this method starts an activity**, and no activity of
     * another app is started anywhere in the launcher for music.
     *
     * ## v5.16 (2026-12-06) — the standard key goes first
     *
     * The car's test of v5.15 said FLO stays silent with the browser path alone: a Korean player that
     * refuses an outside `MediaBrowser` connection. So the order is now
     *
     *  1. `KEYCODE_MEDIA_PLAY` through `AudioManager.dispatchMediaKeyEvent` ([sendStandardMediaKey]) —
     *     the platform's own media path, no binding, no screen;
     *  2. the package-scoped `ACTION_MEDIA_BUTTON` broadcast ([sendMediaButton], `setPackage`);
     *  3. the `MediaBrowserService` may then be tried as `3.5` above: it sends `prepare`/`play` only
     *     while the player's own `PlaybackState` still says it has not started, which is what keeps a
     *     player the key already started from being toggled back to pause;
     *  4. one summary line ([scheduleWakeSummary], [MusicWake.summaryLine]) lands at 3.2 s saying which
     *     of the three went out, how far the browser got, and what the player reports — the one line
     *     the user reads in the car.
     *
     * ## v5.17 (2026-12-06) — nothing is sent to a player that is already playing
     *
     * v5.16 sent the standard key and the package button before it knew what the player was doing. A
     * media button is a **toggle** in several Korean players even for `KEYCODE_MEDIA_PLAY`, so a wake
     * that arrived while the player was already playing (the unit resumed its own audio, the driver
     * pressed play before the launcher came up, or the launcher was recreated) paused it — the exact
     * opposite of what the wake exists for. The player is now asked first, on the media thread, and a
     * player that is playing gets nothing at all: no key, no button, no binding.
     *
     * ## v5.38 (2026-12-10) — the session goes first, the toggles are the backup
     *
     * The car's report of v5.37 was a boot that stayed silent. At 1.5 s the launcher sent the
     * standard key and a fire-and-forget package broadcast to a player whose process and
     * `MediaSession` did not exist yet — the key went to whatever held the media button and the
     * broadcast went nowhere — and the browser path that followed then believed the player's
     * `BUFFERING` was "already on its way". Now:
     *
     *  1. a `BUFFERING`/`CONNECTING` player is a player that is **not** playing ([MusicWake]'s
     *     `isPlayingNow`), so the wake talks to it instead of leaving it silent;
     *  2. the `MediaBrowserService`/`MediaController` path goes first — the one route that brings a
     *     dead player up and hands back a session — and sends `play()` on it;
     *  3. the standard key and the package button follow [MusicWake.MEDIA_KEY_BACKUP_MS] later
     *     ([scheduleKeyBackup]) and only when the player is still neither playing nor starting;
     *  4. at the 3 s check a player that has stood in `BUFFERING`/`CONNECTING` for 2.5 s is stuck
     *     ([MusicWake.isStalled]) and gets one more `play()` through the session — never a toggle,
     *     which would cancel the stream it is opening ([MusicWake.keysMayBeSent]).
     */
    private fun wakeMusicInBackground(pkg: String) {
        if (!settings.autoPlayMusic || settings.musicPackage != pkg) return
        val token = ++wakeToken
        closeWake()
        wakeMediaKeySent = false
        wakeMediaButtonSent = false
        wakeBrowserState = "없음"
        probePlayer(pkg) { probe ->
            if (token != wakeToken) return@probePlayer
            noteWakeState(probe.state)
            if (probe.playingNow) {
                // The designated player is really playing; anything sent now would toggle it.
                wakeBrowserState = "이미 재생"
                wakeLog(
                    "$pkg 이미 재생 중 (${MusicWake.stateName(probe.state)}) — " +
                        "표준 키·패키지 버튼·브라우저 모두 보내지 않음" +
                        if (probe.mixerLive) " (믹서 사용 중)" else ""
                )
                return@probePlayer
            }
            if (probe.mixerLive) {
                wakeLog(
                    "$pkg 은 ${MusicWake.stateName(probe.state)} 이지만 믹서에 다른 소리가 있습니다 " +
                        "— 그래도 한 번 요청"
                )
            }
            // v5.38 (2026-12-10) — the player's own session goes first.
            //
            // v5.16 sent the standard key and the package button before anything was known about
            // the player, and on a cold boot both were addressed to a player with no process and
            // no session yet: the key went to whatever held the media button and the broadcast was
            // fire-and-forget into nothing. The `MediaBrowserService` binding is the one route that
            // brings a dead player up and hands back its session, so the wake now asks through that
            // controller first and sends the two toggle routes only as its backup
            // ([scheduleKeyBackup]) — and not at all while the player is starting, where a toggle
            // would cancel the request that is opening the stream.
            scheduleWakeSummary(token, pkg)
            startWakeBrowser(token, pkg)
            if (MusicWake.keysMayBeSent(probe.state)) {
                scheduleKeyBackup(token, pkg)
            } else {
                wakeLog(
                    "$pkg ${MusicWake.stateName(probe.state)} — 표준 키·패키지 버튼은 보내지 않고 " +
                        "세션 play로만 확인 (토글 방지)"
                )
            }
        }
    }

    /**
     * v5.38 — the standard key and the package button, sent only as the wake's backup.
     *
     * They go out [MusicWake.MEDIA_KEY_BACKUP_MS] after the session attempt, and only when the
     * player is still neither playing nor starting: a player the controller's `play()` already
     * started must never be handed a key that several Korean players read as a toggle (v5.17), and
     * one that is buffering is starting (a key there cancels the stream). Nothing is sent twice —
     * a route that already went out in [startWakeBrowser]'s failure paths is not repeated here.
     */
    private fun scheduleKeyBackup(token: Int, pkg: String) {
        handler.postDelayed(
            {
                if (token != wakeToken) return@postDelayed
                postToMediaThread {
                    if (token != wakeToken) return@postToMediaThread
                    if (wakeMediaKeySent && wakeMediaButtonSent) return@postToMediaThread
                    val probe = readPlayer(pkg)
                    val unchanged = wakeStateUnchangedMs()
                    if (probe.playingNow) {
                        wakeLog(
                            "$pkg ${MusicWake.stateName(probe.state)} — 표준 키·패키지 버튼 보내지 않음 " +
                                "(세션 play로 시작됨)"
                        )
                        return@postToMediaThread
                    }
                    if (MusicWake.isStarting(probe.state) &&
                        !MusicWake.isStalled(probe.state, unchanged)
                    ) {
                        wakeLog(
                            "$pkg 아직 ${MusicWake.stateName(probe.state)} — 시작 중이라 " +
                                "표준 키를 보내지 않음"
                        )
                        return@postToMediaThread
                    }
                    wakeLog("$pkg 세션 play로 아직 반응 없음 — 표준 키·패키지 버튼 (보조)")
                    sendStandardMediaKey(token, pkg)
                    sendMediaButton(pkg, "보조", force = true)
                }
            },
            MusicWake.MEDIA_KEY_BACKUP_MS
        )
    }

    /** v5.38 — both toggle routes at once, for a player no session of ours could reach. */
    private fun sendKeyFallback(token: Int, pkg: String, reason: String) {
        wakeLog("$pkg $reason — 표준 키·패키지 버튼으로 시도")
        sendStandardMediaKey(token, pkg)
        sendMediaButton(pkg, reason, force = true)
        sendMediaButtonLater(token, pkg)
    }

    /**
     * v5.38 — the state the wake is watching, and the moment it last changed.
     *
     * Written when the probe first answers and on every `PlaybackState` change of the player's own
     * callback, so "unchanged for 2.5 s" means the player stood still, not that the wake is old.
     */
    private fun noteWakeState(state: Int?) {
        if (state == wakeStateSeen && wakeStateAt != 0L) return
        wakeStateSeen = state
        wakeStateAt = SystemClock.elapsedRealtime()
    }

    /** How long the player's state has stood still, in milliseconds (0 before the first look). */
    private fun wakeStateUnchangedMs(): Long {
        val at = wakeStateAt
        return if (at == 0L) 0L else (SystemClock.elapsedRealtime() - at).coerceAtLeast(0L)
    }

    /** `2.7` — a millisecond span as seconds with one decimal, for the wake's log lines. */
    private fun secondsOf(ms: Long): String = "${ms / 1000}.${(ms % 1000) / 100}"

    /**
     * v5.17 — the browser half of a wake, once the player has been asked and has nothing playing.
     *
     * Splitting it out of [wakeMusicInBackground] is what lets the probe come first: a `MediaBrowser`
     * binding is a service start in the player's process, and a player that is already playing must
     * not get one. Everything else is v5.16's path unchanged.
     */
    private fun startWakeBrowser(token: Int, pkg: String) {
        if (token != wakeToken) return
        val component = mediaBrowserComponent(pkg)
        if (component == null) {
            sendKeyFallback(token, pkg, "MediaBrowserService 없음")
            return
        }
        wakeLog("$pkg · MediaBrowserService 발견 ${component.flattenToShortString()}")
        val browser = MediaBrowser(
            this,
            component,
            object : MediaBrowser.ConnectionCallback() {
                override fun onConnected() {
                    if (token != wakeToken) return
                    val sessionToken: MediaSession.Token? = try {
                        wakeBrowser?.sessionToken
                    } catch (t: Throwable) {
                        null
                    }
                    if (sessionToken == null) {
                        wakeBrowserState = "토큰 없음"
                        closeWake()
                        sendKeyFallback(token, pkg, "연결됨 · 세션 토큰 없음")
                        return
                    }
                    val controller = MediaController(this@LauncherActivity, sessionToken)
                    wakeController = controller
                    wakeBrowserState = "연결됨"
                    // v5.17: `wakePlayer` reads the state on the media thread and logs it; reading
                    // it here would put a binder call into a player that is still starting on the
                    // thread the screen is drawn on.
                    wakeLog("$pkg 연결 성공")
                    watchWakePlayback(token, pkg, controller)
                    wakePlayer(token, pkg, controller, "wake")
                    handler.postDelayed(
                        {
                            if (token != wakeToken) return@postDelayed
                            // v5.17: the state is a binder call into the player, which may be busy
                            // starting its stream — read it on the media thread, not the one that
                            // draws and touches the screen.
                            postToMediaThread {
                                if (token != wakeToken || wakeController !== controller) {
                                    return@postToMediaThread
                                }
                                val state = playbackStateOf(controller)
                                noteWakeState(state)
                                val unchanged = wakeStateUnchangedMs()
                                wakeLog(
                                    "$pkg 3초 확인 · ${MusicWake.stateName(state)} " +
                                        "(${secondsOf(unchanged)}초 그대로)"
                                )
                                if (!MusicWake.verifyNeedsRetry(state, unchanged)) {
                                    return@postToMediaThread
                                }
                                if (MusicWake.isStarting(state)) {
                                    // v5.38 — buffering for the whole window is a stuck player, not a
                                    // starting one: one more `play()` through its own session, and
                                    // no toggle key (that would cancel the stream it is opening).
                                    wakeLog(
                                        "$pkg ${MusicWake.stateName(state)} 정체 — 세션 play만 다시 " +
                                            "(표준 키 없음)"
                                    )
                                    wakePlayer(
                                        token, pkg, controller, "wake-stall", force = true
                                    )
                                    return@postToMediaThread
                                }
                                wakeLog("$pkg 아직 ${MusicWake.stateName(state)} — 한 번 더 요청")
                                wakePlayer(
                                    token, pkg, controller, "wake-verify", withMediaButton = true
                                )
                            }
                        },
                        WAKE_VERIFY_MS
                    )
                }

                override fun onConnectionFailed() {
                    if (token != wakeToken) return
                    wakeBrowserState = "거부"
                    closeWake()
                    sendKeyFallback(token, pkg, "${component.flattenToShortString()} 연결 거부")
                }

                override fun onConnectionSuspended() {
                    if (token != wakeToken) return
                    wakeLog("${component.flattenToShortString()} 연결 중단")
                    wakeBrowserState = "중단"
                    closeWake()
                }
            },
            null
        )
        wakeBrowser = browser
        try {
            browser.connect()
        } catch (t: Throwable) {
            wakeBrowserState = "실패"
            closeWake()
            sendKeyFallback(
                token, pkg, "${component.flattenToShortString()} 연결 실패 (${t.javaClass.simpleName})"
            )
            return
        }
        handler.postDelayed({ if (token == wakeToken) closeWake() }, WAKE_HOLD_MS)
    }

    /**
     * v5.13 — one player, on the media thread, taken through [MusicWake.wakeSteps].
     *
     * The state is read immediately before the steps, so a player that started on its own (its
     * remembered queue, the driver's own tap) is never toggled by a wake that was on its way.
     * `prepare()` is what a cold player needs before `play()` means anything; the root subscription
     * is made once and is what makes the service publish its queue; `play()` comes last. With
     * [withMediaButton] the same attempt also sends the package-scoped media button, which is the
     * second try the user asked for when the controller's request was not enough.
     *
     * v5.38 — [force] is the stuck-player attempt: `BUFFERING`/`CONNECTING` would stop the steps at
     * the guard below (they are "on their way" to [MusicWake.needsPlay]), but a player that has sat
     * in one of them for 2.5 s has to be asked again. Only a really playing player is refused.
     */
    private fun wakePlayer(
        token: Int,
        pkg: String,
        controller: MediaController,
        source: String,
        withMediaButton: Boolean = false,
        force: Boolean = false
    ) {
        postToMediaThread {
            if (token != wakeToken || wakeController !== controller) return@postToMediaThread
            val state = playbackStateOf(controller)
            noteWakeState(state)
            val alreadyOnItsWay =
                if (force) MusicWake.isPlayingNow(state) else !MusicWake.needsPlay(state)
            if (alreadyOnItsWay) {
                wakeLog("$pkg 이미 ${MusicWake.stateName(state)} ($source) — 요청 없음")
                return@postToMediaThread
            }
            for (step in MusicWake.wakeSteps(wakeSubscribed)) {
                when (step) {
                    MusicWake.STEP_PREPARE -> {
                        try {
                            controller.transportControls.prepare()
                            wakeLog("$pkg prepare ($source)")
                        } catch (t: Throwable) {
                            wakeLog("$pkg prepare 거부 (${t.javaClass.simpleName})")
                        }
                    }

                    MusicWake.STEP_SUBSCRIBE -> subscribeWakeRoot(pkg, source)

                    MusicWake.STEP_PLAY -> {
                        try {
                            controller.transportControls.play()
                            wakeLog("$pkg play 전송 ($source)")
                        } catch (t: Throwable) {
                            wakeLog("$pkg play 거부 ($source, ${t.javaClass.simpleName})")
                        }
                    }
                }
            }
            if (withMediaButton) {
                wakeLog("$pkg 미디어 버튼도 전송 ($source)")
                sendMediaButton(pkg, source, force = true)
            }
        }
    }

    /**
     * v5.16 — the standard media key, sent before anything is bound.
     *
     * `AudioManager.dispatchMediaKeyEvent` is the platform's own `KEYCODE_MEDIA_PLAY`, delivered to
     * whatever player holds the media button — FLO included, and with no `MediaBrowser` connection
     * of ours in its process. It is a binder call into the media session service, so it is made on
     * the media thread like every other platform call of this chain; a throw is logged and the wake
     * goes on with the package broadcast and the browser path.
     */
    private fun sendStandardMediaKey(token: Int, pkg: String) {
        postToMediaThread {
            if (token != wakeToken) return@postToMediaThread
            val audio = try {
                getSystemService(AudioManager::class.java)
            } catch (t: Throwable) {
                null
            }
            if (audio == null) {
                wakeLog("$pkg 표준 미디어 키 불가 — AudioManager 없음")
                return@postToMediaThread
            }
            for (action in MusicWake.mediaKeyActions()) {
                try {
                    audio.dispatchMediaKeyEvent(KeyEvent(action, MusicWake.MEDIA_KEY_CODE))
                } catch (t: Throwable) {
                    wakeLog("$pkg 표준 미디어 키 거부 (${t.javaClass.simpleName})")
                    return@postToMediaThread
                }
            }
            wakeMediaKeySent = true
            wakeLog("$pkg 표준 미디어 키 PLAY 전송 (audio service)")
        }
    }

    /**
     * v5.16 — the one summary line of a wake, [WAKE_VERIFY_MS] + a moment after it started.
     *
     * The user reads it from the car: whether the standard key and the package button went out, how
     * far the browser got, and what the player says at that moment. One line, in `ObdLog`, prefixed
     * by [MusicWake.LOG_PREFIX] like every other line of the wake. v5.17: the player's state is read
     * on the media thread, so the line never holds up the launcher's own screen.
     */
    private fun scheduleWakeSummary(token: Int, pkg: String) {
        handler.postDelayed(
            {
                if (token != wakeToken) return@postDelayed
                postToMediaThread {
                    if (token != wakeToken) return@postToMediaThread
                    val state = wakeController?.let { playbackStateOf(it) }
                    wakeLog(
                        MusicWake.summaryLine(
                            pkg = pkg,
                            mediaKey = wakeMediaKeySent,
                            mediaButton = wakeMediaButtonSent,
                            browser = wakeBrowserState,
                            state = state
                        )
                    )
                }
            },
            WAKE_VERIFY_MS + WAKE_SUMMARY_DELAY_MS
        )
    }

    /**
     * v5.13 — the one `subscribe(browser.root)` of a wake, on the media thread.
     *
     * `getRoot()` is a blocking binder call into the player, so it is made here and not on the
     * thread the screen is drawn on. The subscription's own callbacks are only logged: the launcher
     * never browses further than the root, it only needs the player to publish its queue.
     */
    private fun subscribeWakeRoot(pkg: String, source: String) {
        if (wakeSubscribed) return
        val browser = wakeBrowser
        if (browser == null) {
            wakeLog("$pkg 루트 구독 건너뜀 — 연결 없음")
            return
        }
        try {
            val root = browser.root
            browser.subscribe(
                root,
                Bundle(),
                object : MediaBrowser.SubscriptionCallback() {
                    override fun onChildrenLoaded(
                        parentId: String,
                        children: MutableList<MediaBrowser.MediaItem>
                    ) {
                        wakeLog("$pkg 루트 구독 $parentId · 항목 ${children.size}")
                    }

                    override fun onError(parentId: String) {
                        wakeLog("$pkg 루트 구독 오류 $parentId")
                    }
                }
            )
            wakeSubscribed = true
            wakeLog("$pkg 루트 구독 요청 $root ($source)")
        } catch (t: Throwable) {
            wakeLog("$pkg 루트 구독 실패 (${t.javaClass.simpleName})")
        }
    }

    /** v5.13 — the player's own state changes, one log line each, until this wake is over. */
    private fun watchWakePlayback(token: Int, pkg: String, controller: MediaController) {
        val callback = object : MediaController.Callback() {
            override fun onPlaybackStateChanged(state: PlaybackState?) {
                if (token != wakeToken) return
                // v5.38 — a change of state restarts the "stuck" window.
                noteWakeState(state?.state)
                wakeLog("$pkg 상태 ${MusicWake.stateName(state?.state)}")
            }
        }
        wakeCallback = callback
        try {
            controller.registerCallback(callback)
        } catch (t: Throwable) {
            wakeCallback = null
            wakeLog("$pkg 상태 감시 실패 (${t.javaClass.simpleName})")
        }
    }

    /** The session's state, or null when the player has not reported one yet. */
    private fun playbackStateOf(controller: MediaController): Int? = try {
        controller.playbackState?.state
    } catch (t: Throwable) {
        null
    }

    /**
     * v5.13 — the fallback's second try, [WAKE_RETRY_MS] after the first.
     *
     * The user's report was that v5.12's wake left the boot silent; an app with no browsable
     * service (or one that refused the binding) is the case the media button exists for, and one
     * broadcast that arrives while its process is still coming up is easy to miss.
     */
    private fun sendMediaButtonLater(token: Int, pkg: String) {
        handler.postDelayed(
            {
                if (token != wakeToken) return@postDelayed
                // v5.16: the broadcast goes out at the start of every wake now, so a retry is a
                // second play on a player that may already have started — and a second play is a
                // pause in most players. The state is read on the media thread (a binder call) and
                // a player that is already on its way is left alone.
                postToMediaThread {
                    if (token != wakeToken) return@postToMediaThread
                    // v5.17: without a browser there is no controller to ask, and a player the
                    // first button already started would be paused by a second one. The player is
                    // therefore asked through its own sessions as well.
                    val probe = readPlayer(pkg)
                    if (!MusicWake.mayWake(probe.playingNow)) {
                        wakeLog("$pkg 미디어 버튼 재시도 생략 — 이미 재생 중")
                        return@postToMediaThread
                    }
                    val controller = wakeController
                    val state = controller?.let { playbackStateOf(it) }
                    if (controller != null && state != null && !MusicWake.keysMayBeSent(state)) {
                        wakeLog("$pkg 미디어 버튼 재시도 생략 — 이미 ${MusicWake.stateName(state)}")
                        return@postToMediaThread
                    }
                    wakeLog("$pkg 미디어 버튼 한 번 더 (재시도)")
                    sendMediaButton(pkg, "재시도", force = true)
                }
            },
            WAKE_RETRY_MS
        )
    }

    /** One `음악 기상:` line, in the settings screen's OBD log and in logcat alike (v5.13). */
    private fun wakeLog(message: String) {
        try {
            ObdLog.add(MusicWake.LOG_PREFIX + message)
        } catch (t: Throwable) {
            // The log is a convenience; a failure to write it must not fail the wake.
        }
        Log.i(TAG, "music wake: $message")
    }

    /**
     * v5.12 — one media button **to the app's own package**.
     *
     * Unlike [sendAutoPlayKey] (the system-wide key the v4.19 chain sends at the end of its watch
     * window) this intent carries `setPackage(pkg)`, so only that app's receivers can see it. Both
     * the down and the up event are sent, because a receiver may act on either. Nothing is started
     * as an activity here either.
     *
     * v5.16: the broadcast now goes out at the start of every wake (beside the standard media key),
     * not only as a fallback, so a wake can arrive here twice — once by design, once because the
     * service was missing. The second one would be a second play on a player that may have started, so
     * it is skipped unless the caller asks for it ([force], which the retry and the 3 s check use).
     */
    private fun sendMediaButton(pkg: String, source: String, force: Boolean = false) {
        if (wakeMediaButtonSent && !force) {
            wakeLog("$pkg MEDIA_BUTTON 이미 전송 — 다시 보내지 않음 ($source)")
            return
        }
        for (action in MEDIA_BUTTON_ACTIONS) {
            try {
                sendBroadcast(MusicWake.mediaButtonIntent(pkg, action))
            } catch (t: Throwable) {
                wakeLog("$pkg 미디어 버튼 거부 (${t.javaClass.simpleName})")
                return
            }
        }
        wakeMediaButtonSent = true
        wakeLog("$pkg 에 MEDIA_BUTTON 전송 ($source)")
    }

    /** Drops the boot wake's connection and controller, if any (v5.12, v5.13). */
    private fun closeWake() {
        // v5.17: the callback is unregistered before the controller is let go. It holds this
        // activity, and the player's session holds the callback until it is removed — a wake that
        // was asked every boot would otherwise leave one of them behind in FLO's process each time.
        val callback = wakeCallback
        val controller = wakeController
        wakeCallback = null
        if (callback != null && controller != null) {
            try {
                controller.unregisterCallback(callback)
            } catch (t: Throwable) {
                // The session is gone; nothing to unregister.
            }
        }
        val browser = wakeBrowser
        wakeBrowser = null
        wakeController = null
        wakeSubscribed = false
        if (browser == null) return
        try {
            browser.disconnect()
        } catch (t: Throwable) {
            // Already gone; nothing to release.
        }
    }

    private fun updateModeClocks() {
        if (!::binding.isInitialized) return
        val clock = modeClockFormat.format(Date())
        binding.homeLayer.setClock(clock)
        binding.sportLayer.setClock(clock)
    }

    // ------------------------------------------------------------------ dock

    /**
     * One-time move back to the free-form engine for installations that v2.1 had switched to the
     * virtual display engine: those panes cannot receive touch, and v3.0 ships without Shizuku or
     * any other privileged helper.
     */
    private fun migrateEngine() {
        if (!settings.engineMigratedV3) {
            if (settings.engine != Settings.ENGINE_SYSTEM) {
                settings.engine = Settings.ENGINE_SYSTEM
            }
            settings.engineMigratedV3 = true
        }
        // v3.4: the user chose the virtual-display engine (2026-11-24). The preference is stored
        // once here; whether it is actually used is decided per launch by [effectiveEngine] —
        // the virtual engine needs Shizuku or the accessibility service to carry the touch.
        if (!settings.engineMigratedV4) {
            settings.engine = Settings.ENGINE_VIRTUAL
            settings.engineMigratedV4 = true
        }
    }

    private fun setupDock() {
        binding.dockDrawer.setOnClickListener { openDrawer() }
        binding.dockSettings.setOnClickListener { openSettings() }
        binding.dockSave.setOnClickListener { saveCurrentPreset() }
        binding.dockHide.setOnClickListener { setDockHidden(true, persist = true) }
        binding.dockEdge.setOnClickListener { setDockHidden(false, persist = true) }
        // v5.0: one touch out of the split screen into either new screen.
        binding.dockModeHome.setOnClickListener { setMode(LauncherMode.IDRIVE_HOME) }
        binding.dockModeSport.setOnClickListener { setMode(LauncherMode.SPORT) }

        // v5.30 — the split screen's floating `SPLIT` button and the panel it opens: save the
        // current combination, swap the two panes, or open a saved one (long press: rename/delete).
        binding.splitFab.setOnClickListener { toggleSplitMenu() }
        binding.splitSaveNow.setOnClickListener { saveCurrentPreset() }
        binding.splitSwap.setOnClickListener { swapPanes() }
    }

    // ------------------------------------------------------- split floating menu

    /** Opens the panel above the `SPLIT` button, or closes it when it is already open. */
    private fun toggleSplitMenu() {
        if (binding.splitMenu.visibility == View.VISIBLE) {
            hideSplitMenu()
            return
        }
        updateSplitMenu()
        binding.splitMenu.visibility = View.VISIBLE
        binding.splitMenu.alpha = 0f
        binding.splitMenu.animate().alpha(1f).setDuration(140L).start()
    }

    private fun hideSplitMenu() {
        if (binding.splitMenu.visibility != View.VISIBLE) return
        binding.splitMenu.animate().cancel()
        binding.splitMenu.visibility = View.GONE
    }

    /**
     * v5.30 — the panel's saved combinations, up to [Settings.MAX_PRESETS].
     *
     * A tap applies the combination (the same call a dock tile makes); a long press opens the same
     * rename/delete menu the dock tile does, so the button opens nothing new the driver has to learn.
     */
    private fun updateSplitMenu() {
        binding.splitPresetList.removeAllViews()
        val presets = settings.presets()
        if (presets.isEmpty()) {
            binding.splitPresetList.addView(
                TextView(this).apply {
                    text = getString(R.string.split_menu_empty)
                    textSize = 9f
                    setTextColor(0xFF6E7681.toInt())
                    gravity = android.view.Gravity.CENTER
                    setPadding(dp(4), dp(10), dp(4), dp(10))
                }
            )
            return
        }
        presets.forEachIndexed { index, preset ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                setBackgroundResource(R.drawable.bg_split_menu_row)
                setPadding(dp(8), dp(6), dp(8), dp(6))
                isClickable = true
                isFocusable = false
            }
            val left = repo.iconOf(preset.left)
            val right = repo.iconOf(preset.right)
            for ((icon, empty) in listOf(left to (preset.left == null), right to (preset.right == null))) {
                row.addView(ImageView(this).apply {
                    setImageDrawable(icon ?: ContextCompat.getDrawable(this@LauncherActivity, R.drawable.ic_plus))
                    alpha = if (empty) 0.35f else 1f
                }, LinearLayout.LayoutParams(dp(16), dp(16)).apply { marginEnd = dp(3) })
            }
            row.addView(TextView(this).apply {
                text = "${preset.name}  ${preset.ratio}:${100 - preset.ratio}"
                textSize = 9f
                setTextColor(0xFFC9D4DC.toInt())
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(6)
            })
            row.setOnClickListener {
                applyPreset(index)
                hideSplitMenu()
            }
            row.setOnLongClickListener {
                hideSplitMenu()
                showPresetMenu(index)
                true
            }
            binding.splitPresetList.addView(
                row,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(4) }
            )
        }
    }

    /**
     * v4.0 테마 — 완전블랙 / 완전블랙.
     *
     * The user asked for "완전블랙 / 완전블랙" in the theme setting. Both entries paint the launcher
     * `#000000`; they differ only in the 1dp seam around the panes, so the choice is visible on an
     * empty screen:
     *  - [Settings.THEME_BLACK] — pure black, no line at all (default).
     *  - [Settings.THEME_BLACK_LINE] — black with the thin #161616 pane outline.
     * Every surface of the launcher is set here, so a screen that was built before the theme was
     * changed is corrected on the next `onResume` as well.
     */
    private fun applyTheme() {
        if (!::binding.isInitialized) return
        binding.root.setBackgroundColor(Color.BLACK)
        binding.rootRow.setBackgroundColor(Color.BLACK)
        binding.split.setBackgroundColor(Color.BLACK)
        binding.introLayer.setBackgroundColor(Color.BLACK)
        binding.leftOverlay.setBackgroundColor(Color.BLACK)
        binding.rightOverlay.setBackgroundColor(Color.BLACK)
        binding.leftEmpty.setBackgroundColor(Color.BLACK)
        binding.rightEmpty.setBackgroundColor(Color.BLACK)
        if (settings.theme == Settings.THEME_BLACK_LINE) {
            binding.leftPane.setBackgroundResource(R.drawable.bg_pane)
            binding.rightPane.setBackgroundResource(R.drawable.bg_pane)
        } else {
            binding.leftPane.setBackgroundColor(Color.BLACK)
            binding.rightPane.setBackgroundColor(Color.BLACK)
        }
    }

    /**
     * Opens a full launcher screen (settings / app drawer).
     *
     * While two free-form windows are running, a restore that fires during the transition would
     * pull those windows back over the new screen and swallow the first tap, so any pending
     * restore is cancelled and autorestored is suppressed until this screen comes back.
     */
    private fun openSettings() {
        suppressAutoRestore = true
        resumeFromOwnScreen = true
        handler.removeCallbacks(restoreRunnable)
        startActivity(Intent(this, SettingsActivity::class.java))
        noTransition()
    }

    private fun openDrawer() {
        suppressAutoRestore = true
        resumeFromOwnScreen = true
        handler.removeCallbacks(restoreRunnable)
        startActivity(Intent(this, AppDrawerActivity::class.java))
        noTransition()
    }

    /** The launcher never animates between its own screens: the panes must not jump. */
    @Suppress("DEPRECATION")
    private fun noTransition() {
        overridePendingTransition(0, 0)
    }

    /**
     * Puts the split screen's dock column back together: the mode rail and the dock on the side
     * [Settings.dockAtLeft] chooses, the panes taking the rest.
     *
     * v5.38 (2026-12-10) — the rail is part of the row again. v5.30 added `splitRail` to
     * `activity_launcher.xml` and this method kept rebuilding `rootRow` from `dock` + `split` only,
     * so `removeAllViews()` took the rail off the screen on the first `onCreate` and every
     * `onResume` had nothing to put back: the car's *"스플릿 화면 독이 사라졌다"*. The order and the
     * rail's margins are [SplitDock]'s, and the column's own visibility follows the dock's — a
     * hidden dock hides its rail with it (see [setDockHidden], which is why the two are one
     * column).
     */
    private fun applyDockSide(force: Boolean = false) {
        // A row that has lost the rail (an older layout, a force=false pass after a recreate) is
        // rebuilt even when the side itself did not change.
        val railAttached = binding.splitRail.parent === binding.rootRow
        if (!force && appliedDockAtLeft == settings.dockAtLeft && railAttached) {
            if (!dockHidden) binding.dock.visibility = View.VISIBLE
            return
        }
        appliedDockAtLeft = settings.dockAtLeft
        val dock = binding.dock
        val rail = binding.splitRail
        val split = binding.split
        SplitDock.fill(binding.rootRow, rail, dock, split, settings.dockAtLeft) { value -> dp(value) }
        binding.dock.animate().cancel()
        binding.dock.translationX = 0f
        binding.dock.translationY = 0f
        val visibility = if (dockHidden) View.INVISIBLE else View.VISIBLE
        binding.dock.visibility = visibility
        binding.splitRail.visibility = visibility
        scheduleBounds(commit = true)
    }

    private fun setDockHidden(hidden: Boolean, persist: Boolean) {
        if (dockHidden == hidden) {
            if (persist) settings.dockHidden = hidden
            return
        }
        dockHidden = hidden
        if (persist) settings.dockHidden = hidden
        binding.dock.animate().cancel()
        // v4.5: the dock is hidden, not removed from the layout. `GONE` used to move both panes by
        // 56dp, and on the virtual-display engine a pane that changes rectangle has to be given a
        // new display (this firmware never re-binds an existing one) — which would restart both
        // apps every time the dock slid away, including on the 6 s auto-hide. `INVISIBLE` keeps the
        // column reserved, so hiding the dock costs a black strip on the left and nothing else.
        binding.dock.visibility = if (hidden) View.INVISIBLE else View.VISIBLE
        // v5.30 — the split screen's rail goes with it: `INVISIBLE`, not `GONE`, for the same
        // reason (a pane whose rectangle changes has to be given a new display).
        binding.splitRail.visibility = if (hidden) View.INVISIBLE else View.VISIBLE
        binding.dockEdge.visibility = if (hidden) View.VISIBLE else View.GONE
        handler.removeCallbacks(dockHideRunnable)
        if (!hidden) scheduleDockHide()
        scheduleBounds(commit = true)
    }

    private fun scheduleDockHide() {
        handler.removeCallbacks(dockHideRunnable)
        if (settings.dockAutoHide && !dockHidden) {
            handler.postDelayed(dockHideRunnable, 6000L)
        }
    }

    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        if (::settings.isInitialized && ev.actionMasked == android.view.MotionEvent.ACTION_DOWN) {
            if (settings.dockAutoHide) scheduleDockHide()
        }
        return super.dispatchTouchEvent(ev)
    }

    /**
     * v5.32 (2026-12-09) — the assigned button, wherever this screen is.
     *
     * The key arrives here before any view sees it, which is what makes it work on all three
     * screens (the orb lives on the home screen only) and on top of the dock, a pane menu or the
     * settings sheet's parent. Only the first `ACTION_DOWN` counts ([AiHotkey.triggers]), so a held
     * button does not start a second turn, and the event is consumed: nothing else on the unit gets
     * the key the driver gave to the assistant.
     *
     * While another app is in front the accessibility service does the same job and starts this
     * activity ([com.hyteck.bmwf07launcher.service.LauncherAccessibilityService.onKeyEvent]); it
     * stays out of the way while this screen is visible ([isVisible]).
     */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (AiHotkey.triggers(event, aiHotkey)) {
            ObdLog.add("AI 호출 키 — ${AiHotkey.label(aiHotkey)}")
            triggerAiAssistant()
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    /**
     * Starts one turn from anywhere in the launcher — the orb, the telemetry card, the assigned key
     * or the voice-command intent.
     *
     * A turn that is already running is left alone with one sentence instead of a second recording:
     * a driver pressing the button twice must not talk into two microphones.
     */
    private fun triggerAiAssistant() {
        if (isFinishing || isDestroyed) return
        // v5.35 — the master switch is the first thing every entry checks, so a key the driver gave
        // to the assistant (here or through the accessibility service) does nothing while it is off.
        if (!::settings.isInitialized || !settings.aiEnabled) return
        if (aiAssistant?.isBusy() == true) {
            toast(getString(R.string.ai_busy))
            return
        }
        startAiTurn()
    }

    // ------------------------------------------------------------------- top HUD

    /**
     * Puts the mark up and lets the clock decide for itself whether it may be seen. Called when a
     * screen that covered the launcher comes back and when the boot intro ends.
     */
    private fun showHud() {
        hud?.setVisible(true)
        updateHudClock()
    }

    /**
     * Turns the clock on or off under [reason]. The mark itself never leaves: only the boot intro
     * hides it (through [TopHud.setVisible]).
     */
    private fun hudClock(reason: String, off: Boolean) {
        if (off) hudClockOff.add(reason) else hudClockOff.remove(reason)
        updateHudClock()
    }

    private fun updateHudClock() {
        hud?.setClockVisible(hudClockOff.isEmpty() && !introShowing)
    }

    // --------------------------------------------------------------- presets

    private fun updatePresetList() {
        binding.presetList.removeAllViews()
        presetRows.clear()
        val presets = settings.presets()
        cachedPresets = presets
        if (presets.isEmpty()) {
            val hint = TextView(this).apply {
                text = getString(R.string.preset_empty_hint)
                textSize = 7f
                setTextColor(0xFF5A5A5A.toInt())
                gravity = android.view.Gravity.CENTER
                setPadding(dp(2), dp(8), dp(2), dp(8))
            }
            binding.presetList.addView(hint)
            return
        }
        presets.forEachIndexed { index, preset ->
            val row = DockPresetBinding.inflate(layoutInflater, binding.presetList, false)
            val leftIcon = repo.iconOf(preset.left)
            val rightIcon = repo.iconOf(preset.right)
            row.leftIcon.setImageDrawable(leftIcon ?: ContextCompat.getDrawable(this, R.drawable.ic_plus))
            row.rightIcon.setImageDrawable(rightIcon ?: ContextCompat.getDrawable(this, R.drawable.ic_plus))
            row.leftIcon.alpha = if (preset.left == null) 0.35f else 1f
            row.rightIcon.alpha = if (preset.right == null) 0.35f else 1f
            row.ratioText.text = "${preset.ratio}:${100 - preset.ratio}"
            row.root.setOnClickListener { applyPreset(index) }
            row.root.setOnLongClickListener {
                showPresetMenu(index)
                true
            }
            val params = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(48)
            )
            params.bottomMargin = dp(3)
            row.root.isFocusable = false
            binding.presetList.addView(row.root, params)
            presetRows.add(row)
        }
        updatePresetHighlight()
    }

    private fun updatePresetHighlight() {
        val presets = cachedPresets
        currentPreset = presets.indexOfFirst {
            it.left == leftPkg && it.right == rightPkg && it.ratio == ratio
        }
        presetRows.forEachIndexed { index, row ->
            row.root.setBackgroundResource(
                if (index == currentPreset) R.drawable.bg_dock_preset_on else R.drawable.bg_dock_preset
            )
        }
    }

    private fun saveCurrentPreset() {
        if (leftPkg == null && rightPkg == null) {
            toast(getString(R.string.preset_empty))
            return
        }
        val presets = cachedPresets
        // v4.12: the ratio is part of the default name as well as of the dock row, so two presets
        // of the same two apps (30:70 and 70:30) can be told apart in the long-press menu too.
        val name = "${repo.labelOf(leftPkg)} + ${repo.labelOf(rightPkg)} " +
            "(${ratio}:${100 - ratio})"
        val added = settings.addPreset(Preset(name, leftPkg, rightPkg, ratio))
        if (!added) {
            toast(
                if (presets.size >= Settings.MAX_PRESETS) {
                    getString(R.string.preset_full, Settings.MAX_PRESETS)
                } else {
                    getString(R.string.preset_duplicate)
                }
            )
            return
        }
        updatePresetList()
        toast(getString(R.string.preset_saved))
    }

    private fun applyPreset(index: Int) {
        val preset = cachedPresets.getOrNull(index) ?: return
        // v4.16: a preset that would change nothing is not applied again. Its apps are already in
        // their panes at that ratio, and the launch path below would start them a second time —
        // with `FLAG_ACTIVITY_RESET_TASK_IF_NEEDED` on the launch intent, which pops an open
        // navigation route or a player back to the app's main activity. (Until v4.16 the second
        // tap of a preset was what switched the apps, so this is also the tap a driver may still
        // make out of habit.)
        if (preset.ratio == ratio && preset.left == leftPkg && preset.right == rightPkg &&
            fullscreen == null
        ) {
            currentPreset = index
            updatePresetHighlight()
            // The press is not wasted: the panes are checked the way a return checks them, so a
            // pane whose app the platform took away is started again (and one that is drawing is
            // left alone — no launch intent, so no route is reset).
            val sides = HashSet<Side>()
            if (leftPkg != null) sides.add(Side.LEFT)
            if (rightPkg != null) sides.add(Side.RIGHT)
            engine?.resume(sides)
            return
        }
        val inlineRatioChanges = engine?.inline == true && (preset.ratio != ratio || fullscreen != null)
        if (inlineRatioChanges) {
            leftPkg = preset.left
            rightPkg = preset.right
            settings.sessionLeft = leftPkg
            settings.sessionRight = rightPkg
            engine?.preparePackages(preset.left, preset.right)
            // v4.11: a pane the preset leaves empty is emptied for real, not just covered.
            if (preset.left == null) engine?.clear(Side.LEFT)
            if (preset.right == null) engine?.clear(Side.RIGHT)
            setFullscreen(null)
            // v4.16: the engine keeps each pane's display and resizes it, so it also has to carry
            // the preset's apps onto it — the ratio and the apps change in this one tap (see
            // VirtualDisplayEngine.applyPackagesOnLiveDisplay).
            setRatio(preset.ratio, persist = true, commit = true)
            updateEmptyStates()
            currentPreset = index
            updatePresetHighlight()
            preset.left?.let { scheduleAutoPlay(it, AutoPlayReason.PRESET) }
            preset.right?.let { scheduleAutoPlay(it, AutoPlayReason.PRESET) }
            return
        }
        // Ratio first, then the apps (the order CarCar users found reliable).
        setFullscreen(null)
        setRatio(preset.ratio, persist = true, commit = false)
        applySide(Side.LEFT, preset.left)
        applySide(Side.RIGHT, preset.right)
        currentPreset = index
        updatePresetHighlight()
        scheduleBounds(commit = true)
    }

    private fun showPresetMenu(index: Int) {
        val preset = cachedPresets.getOrNull(index) ?: return
        // v4.13: a menu is being read → the clock steps aside, the mark does not.
        hudClock(HUD_MENU, true)
        val items = arrayOf(
            getString(R.string.preset_menu_run),
            getString(R.string.preset_menu_rename),
            getString(R.string.preset_menu_left),
            getString(R.string.preset_menu_right),
            getString(R.string.preset_menu_up),
            getString(R.string.preset_menu_down),
            getString(R.string.preset_menu_delete)
        )
        AlertDialog.Builder(this, R.style.Theme_BmwLauncher_Dialog)
            .setTitle(preset.name.ifBlank { getString(R.string.preset_name_default, index + 1) })
            .setItems(items) { _, which ->
                when (which) {
                    0 -> applyPreset(index)
                    1 -> renamePreset(index)
                    2 -> openPanePicker(Side.LEFT) { pkg ->
                        settings.updatePreset(index) { it.copy(left = pkg) }
                        updatePresetList()
                    }

                    3 -> openPanePicker(Side.RIGHT) { pkg ->
                        settings.updatePreset(index) { it.copy(right = pkg) }
                        updatePresetList()
                    }

                    4 -> {
                        settings.movePreset(index, index - 1)
                        updatePresetList()
                    }

                    5 -> {
                        settings.movePreset(index, index + 1)
                        updatePresetList()
                    }

                    else -> {
                        settings.removePreset(index)
                        updatePresetList()
                        toast(getString(R.string.preset_deleted))
                    }
                }
            }
            .setNegativeButton(R.string.close, null)
            .setOnDismissListener { hudClock(HUD_MENU, false) }
            .show()
    }

    private fun renamePreset(index: Int) {
        val preset = cachedPresets.getOrNull(index) ?: return
        val input = EditText(this).apply {
            setText(preset.name)
            setSelection(text.length)
            setTextColor(0xFFEDEDED.toInt())
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        val container = LinearLayout(this).apply {
            setPadding(dp(12), dp(4), dp(12), 0)
            addView(input, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        hudClock(HUD_MENU, true)
        AlertDialog.Builder(this, R.style.Theme_BmwLauncher_Dialog)
            .setTitle(R.string.preset_rename_title)
            .setView(container)
            .setPositiveButton(R.string.done) { _, _ ->
                val name = input.text.toString().trim()
                settings.updatePreset(index) { it.copy(name = name) }
                updatePresetList()
            }
            .setNegativeButton(R.string.cancel, null)
            .setOnDismissListener { hudClock(HUD_MENU, false) }
            .show()
    }

    // ------------------------------------------------------------ split panes

    private fun setupPanes() {
        binding.leftEmpty.setOnClickListener { pickApp(Side.LEFT) }
        binding.rightEmpty.setOnClickListener { pickApp(Side.RIGHT) }
        // A long press anywhere on the pane (its empty area or its handle) opens that pane's own
        // inline menu: 앱 변경·선택 · 전체화면 · 앱 빼기. v3.2 fires it after ~0.8 s for both, so the
        // menu appears while the finger is still down instead of only when the platform's own
        // (shorter, easily missed) long-click happens to come through.
        binding.leftEmpty.setOnLongPressAction { openPaneMenu(Side.LEFT) }
        binding.rightEmpty.setOnLongPressAction { openPaneMenu(Side.RIGHT) }

        binding.leftHandle.onTap = { openPaneMenu(Side.LEFT) }
        binding.leftHandle.onLongPress = { openPaneMenu(Side.LEFT) }
        binding.leftHandle.onSwipeUp = { openPaneMenu(Side.LEFT) }

        binding.rightHandle.onTap = { openPaneMenu(Side.RIGHT) }
        binding.rightHandle.onLongPress = { openPaneMenu(Side.RIGHT) }
        binding.rightHandle.onSwipeUp = { openPaneMenu(Side.RIGHT) }

        binding.leftFullExit.setOnClickListener { setFullscreen(null) }
        binding.rightFullExit.setOnClickListener { setFullscreen(null) }

        val layoutListener = View.OnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            if (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop) {
                scheduleBounds(commit = false)
            }
        }
        binding.leftPane.addOnLayoutChangeListener(layoutListener)
        binding.rightPane.addOnLayoutChangeListener(layoutListener)
    }

    private fun setupDivider() {
        binding.divider.onRatioChange = { value, commit ->
            setRatio(value, persist = commit, commit = commit)
        }
        binding.divider.onOpenRatioMenu = {
            hudClock(HUD_MENU, true)
            RatioMenu.show(
                this,
                ratio,
                { picked -> setRatio(picked, persist = true, commit = true) },
                { swapPanes() },
                onDismiss = { hudClock(HUD_MENU, false) }
            )
        }
    }

    private fun setRatio(value: Int, persist: Boolean, commit: Boolean) {
        ratio = value.coerceIn(20, 80)
        binding.split.ratio = ratio
        if (persist) settings.ratio = ratio
        if (commit) updatePresetHighlight()
        scheduleBounds(commit)
    }

    private fun setFullscreen(side: Side?) {
        closePanePanels()
        val previous = fullscreen
        fullscreen = side
        binding.split.fullscreen = side
        // v4.0: the pane that fullscreen left behind is frozen instead of being left to draw.
        //
        // v4.11: only the pane whose visibility really changes is told. The pane that becomes the
        // fullscreen one was visible all along, and `setDisplayState(true)` on a display that was
        // never frozen is the call that left both panes blank on this firmware in v4.1, so it is
        // no longer sent to it. Going fullscreen freezes the other pane; leaving fullscreen
        // resumes exactly that pane.
        if (previous != side && engine?.inline == true) {
            // The pane that fullscreen had hidden comes back, and the pane the fullscreen one is
            // now covering is frozen. The engine itself ignores "show" for a pane it never froze,
            // so the fullscreen pane is never sent `setDisplayState(true)`.
            if (previous != null) engine?.setPaneVisible(opposite(previous), true)
            if (side != null) engine?.setPaneVisible(opposite(side), false)
        }
        binding.leftFullExit.visibility = if (side == Side.LEFT) View.VISIBLE else View.GONE
        binding.rightFullExit.visibility = if (side == Side.RIGHT) View.VISIBLE else View.GONE
        binding.leftEmpty.isClickable = side != Side.RIGHT
        binding.rightEmpty.isClickable = side != Side.LEFT
        scheduleBounds(commit = true)
    }

    /**
     * Hands the pane rectangles to the engine.
     *
     * While the divider is being dragged only an engine that draws the apps *inside* the launcher
     * (virtual display) is told about it. A free-form engine is only asked once, when the gesture
     * ends, so dragging can never restart another app.
     */
    private fun scheduleBounds(commit: Boolean) {
        // v4.11: a confirmed change is announced the moment it happens. The layout pass that
        // follows it, a frame or two later, then replaces the pane's display without the settle a
        // divider drag needs (see VirtualDisplayEngine.markCommitted).
        if (commit) engine?.markCommitted()
        handler.removeCallbacks(boundsRunnable)
        if (commit || engine?.inline == true) {
            handler.postDelayed(boundsRunnable, if (commit) 0L else 80L)
        }
        if (commit) {
            handler.removeCallbacks(commitRunnable)
            handler.postDelayed(commitRunnable, if (engine?.inline == true) 240L else 320L)
        }
    }

    /**
     * Hands the measured pane rectangles to the engine. Called from every layout change and
     * after the divider is released; the engines resize live (virtual display) or re-place the
     * running windows (system split).
     */
    private fun applyBounds(commit: Boolean) {
        val current = engine ?: return
        if (binding.split.width <= 0) return
        val left = binding.split.screenRectOf(Side.LEFT)
        val right = binding.split.screenRectOf(Side.RIGHT)
        if (left.width() <= 0 || right.width() <= 0) return
        // A floating app window must never start on top of the dock: the dock's own buttons
        // would lose their first tap to the window above them. v3.0 used 2dp, which was not
        // enough — a free-form window carries its border/shadow a few pixels outside the
        // rectangle it was handed, so its left edge still sat on the dock and swallowed taps.
        val dock = dockColumnRectOnScreen()
        val gap = dp(DOCK_GAP_DP)
        var minLeft = 0
        var maxRight = 0
        if (dock != null) {
            if (settings.dockAtLeft) {
                // Never closer than the dock's own right edge plus the gap (or its width + gap).
                minLeft = maxOf(dock.right, dock.width()) + gap
                if (left.left < minLeft) left.left = minLeft
            } else {
                maxRight = dock.left - gap
                if (right.right > maxRight) right.right = maxRight
            }
        }
        current.setDockKeepOut(minLeft, maxRight)
        // v4.0: a virtual-display pane is the whole pane rectangle — no bottom strip is taken
        // out of it, so the app reaches the very bottom edge of the screen. The launcher's handle
        // is a transparent overlay drawn on top of the pane instead. Only the free-form engine,
        // whose window would otherwise cover that overlay, keeps a slim strip free.
        val strip = if (current.inline) 0 else dp(OVERLAY_HANDLE_DP)
        if (left.bottom - strip > left.top + dp(MIN_PANE_DP)) left.bottom -= strip
        if (right.bottom - strip > right.top + dp(MIN_PANE_DP)) right.bottom -= strip
        // Layout callbacks, the divider and onResume all report the same rectangles; hand them
        // to the engine once so the windows are not re-placed (and the screen does not jump).
        val key = "$commit|${left.toShortString()}|${right.toShortString()}|$minLeft|$maxRight"
        if (key == lastBoundsKey) return
        lastBoundsKey = key
        // v4.11: the engine is told whether this pass is a *committed* change (a preset, the ratio
        // menu, a fullscreen toggle, a resume) or a pass in the middle of a drag. An inline engine
        // uses it to choose how long it waits before replacing a pane's display; always sending
        // "committed" took the drag debounce away and could replace a display while the finger was
        // still moving.
        current.applyBounds(left, right, commit)
    }

    /**
     * Area of the visible dock column in screen pixels (null when it is hidden).
     *
     * v5.38 — the column is the mode rail **and** the dock ([SplitDock.column]), because the rail
     * stands in front of the panes too: a free-form window measured against the dock alone could
     * still open on top of the 104 dp rail and swallow its taps.
     */
    private fun dockColumnRectOnScreen(): Rect? = SplitDock.column(
        railVisibleRect(binding.splitRail),
        railVisibleRect(binding.dock)
    )

    /** One view's rectangle on screen, or `null` when it is hidden or not laid out (v5.38). */
    private fun railVisibleRect(view: View): Rect? {
        if (view.visibility != View.VISIBLE || view.width <= 0 || view.height <= 0) return null
        if (!view.isAttachedToWindow) return null
        val location = IntArray(2)
        view.getLocationOnScreen(location)
        return Rect(
            location[0],
            location[1],
            location[0] + view.width,
            location[1] + view.height
        )
    }

    // ------------------------------------------------------------- pane menus

    private fun panelOf(side: Side): PanePanel = if (side == Side.LEFT) leftPanel else rightPanel

    private fun closePanePanels() {
        leftPanel.close()
        rightPanel.close()
        // v4.13: a menu is gone → the clock may come back (the mark never left).
        hudClock(HUD_MENU, false)
    }

    private fun paneTitle(side: Side): String =
        getString(if (side == Side.LEFT) R.string.pane_left else R.string.pane_right)

    /** The handle menu of one pane, drawn inside that pane only. */
    private fun openPaneMenu(side: Side) {
        closePanePanels()
        // v4.13: "메뉴 들어가면 시계는 안 나오게끔, 마크는 계속" — the mark stays in place.
        hudClock(HUD_MENU, true)
        val pkg = pkgOf(side)
        val virtual = engine?.supportsDpi == true
        val subtitle = if (pkg == null) getString(R.string.pane_empty) else repo.labelOf(pkg)
        panelOf(side).showMenu(
            title = paneTitle(side),
            subtitle = subtitle,
            hasApp = pkg != null,
            dpi = if (virtual) dpiOf(side) else null,
            isFullscreen = fullscreen == side,
            onPickApp = { openPanePicker(side) },
            onFullscreen = {
                closePanePanels()
                setFullscreen(if (fullscreen == side) null else side)
            },
            onClear = {
                closePanePanels()
                applySide(side, null)
                toast(getString(R.string.pane_cleared))
            },
            onScale = if (virtual) {
                {
                    panelOf(side).showScale(
                        title = paneTitle(side),
                        subtitle = subtitle,
                        initialDpi = dpiOf(side),
                        requiresVirtual = false
                    ) { dpi -> applyDpi(side, dpi) }
                }
            } else {
                null
            },
            // v4.5: a pane that came back black is rebuilt (new display + app) on request.
            onRedraw = if (virtual && pkg != null) {
                {
                    closePanePanels()
                    engine?.redraw(side)
                    toast(getString(R.string.pane_redraw))
                }
            } else {
                null
            }
        )
    }

    /**
     * Installed-app list of one pane, inside that pane only. [onPicked] overrides what happens
     * with the choice (used when editing a preset's app from the dock).
     */
    private fun openPanePicker(side: Side, onPicked: ((String?) -> Unit)? = null) {
        closePanePanels()
        hudClock(HUD_MENU, true)
        val pkg = pkgOf(side)
        panelOf(side).showPicker(
            title = paneTitle(side),
            subtitle = if (pkg == null) getString(R.string.app_add_hint)
            else getString(R.string.pane_pick_hint),
            apps = apps,
            current = pkg,
            allowClear = onPicked != null || pkg != null
        ) { picked ->
            if (onPicked != null) onPicked(picked) else applySide(side, picked)
        }
    }

    private fun pickApp(side: Side) {
        val pkg = pkgOf(side)
        if (pkg != null && engine?.inline == false) {
            // In system mode the pane is only a placeholder: tapping it re-opens the app.
            launchApp(side, pkg)
            return
        }
        openPanePicker(side)
    }

    private fun pkgOf(side: Side): String? = if (side == Side.LEFT) leftPkg else rightPkg

    private fun opposite(side: Side): Side = if (side == Side.LEFT) Side.RIGHT else Side.LEFT

    private fun dpiOf(side: Side): Int =
        if (side == Side.LEFT) settings.leftDpi else settings.rightDpi

    /**
     * Launches [pkg] into [side] and, when it is the music app the user designated in the
     * settings, starts playback a moment later.
     */
    private fun launchApp(side: Side, pkg: String) {
        engine?.launch(side, pkg)
        scheduleAutoPlay(pkg)
    }

    /**
     * v5.4 — the last resort: one PLAY key when the app has raised no session at all.
     *
     * The key goes through the media session service exactly like a steering-wheel button, so it
     * only reaches a player the system already knows (a receiver or a session). It is sent at the
     * end of the watch window rather than at the start, because the version that sent it into a
     * player that was still loading is the version that got the ANR dialog (v4.18). What follows is
     * one look for the session it started ([watchAfterKey]), never a second key.
     */
    private fun sendAutoPlayKey(token: Int, pkg: String) {
        if (!autoPlayWanted(token, pkg)) return
        val audio = getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        autoPlayKeyCount++
        Log.i(
            TAG,
            "auto play: $pkg raised no session; sending one PLAY key " +
                "($autoPlayKeyCount/$MAX_AUTO_PLAY_KEYS, reason=$autoPlayReason)"
        )
        try {
            audio.dispatchMediaKeyEvent(
                KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY)
            )
            audio.dispatchMediaKeyEvent(
                KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PLAY)
            )
        } catch (t: Throwable) {
            Log.w(TAG, "auto play: the media key was refused (${t.javaClass.simpleName})")
            return
        }
        postAutoPlayStep(AUTO_PLAY_KEY_WATCH_MS) { watchAfterKey(token, pkg) }
    }

    /** v5.4 — one look after the key: did it bring a session up? Then drive that, as usual. */
    private fun watchAfterKey(token: Int, pkg: String) {
        if (!autoPlayWanted(token, pkg)) return
        probePlayer(pkg) { probe ->
            if (!autoPlayWanted(token, pkg)) return@probePlayer
            if (probe.appPlaying) {
                Log.i(TAG, "auto play: the key started $pkg")
                return@probePlayer
            }
            if (probe.session) {
                if (probe.mixerLive) {
                    Log.i(TAG, "auto play: $pkg is up after the key, but the unit is playing something")
                    return@probePlayer
                }
                sendTransportPlay(token, pkg)
                return@probePlayer
            }
            Log.w(TAG, "auto play: the key brought no session of $pkg; leaving it to the user")
        }
    }

    /**
     * Starts the music app the user designated, without ever sending a media key (v4.19).
     *
     * ## Why the key is gone
     *
     * Until v4.18 the player was started with
     * `AudioManager.dispatchMediaKeyEvent(KEYCODE_MEDIA_PLAY)`. That call travels through the
     * media session service as a system-wide media button (`ACTION_MEDIA_BUTTON`) and is delivered
     * inside the player's **own main thread**, in the middle of whatever it is already doing. At
     * the boot the player is loading its splash, its database and its stream at exactly that
     * moment, and the unit answered with the system's ANR dialog over FLO (2026-12-01, 2026-12-02
     * — the last time with FLO playing behind the dialog). No delay fixes that: the boot takes a
     * different time every drive (2026-12-03, the user's own words: "딜레이를 주는 건 부팅 시간이
     * 그때그때 달라서 의미가 없는 것 같고, 다른 방식으로 재생 방식을 바꿔봐"), so the moment the
     * player is ready cannot be guessed at all.
     *
     * ## What replaces it
     *
     * The launcher watches the player instead of guessing at it:
     *
     *  1. it **polls once a second, up to [AUTO_PLAY_READY_TIMEOUT_MS]**, asking
     *     `MediaSessionManager.getActiveSessions` whether the app has raised a `MediaSession` of
     *     its own ([probePlayer]). A player that has not come up yet is never touched — and that is
     *     the whole point: the signal goes out only after the app itself says it is there;
     *  2. the session is then driven **directly**, with `MediaController.transportControls.play()`
     *     — one binder request to the app's own session, no key event, no broadcast, nothing the
     *     system has to route ([sendTransportPlay]);
     *  3. nothing is sent when the player is already playing, buffering or connecting, or when the
     *     unit's audio mixer already has a player started ([PlayerProbe]): that player took the
     *     signal already, and a second one would only toggle it;
     *  4. after a request the app is looked at once more, [AUTO_PLAY_VERIFY_MS] later, and asked a
     *     second time only when its session is still paused or stopped —
     *     [MAX_AUTO_PLAY_PLAYS] requests per request, never more ([verifyAutoPlay]);
     *  5. a pane that was only **resized** ([AutoPlayReason.RESIZE]) gets no signal at all
     *     ([onPaneRelayout]).
     *
     * If `getActiveSessions` cannot be answered at all (no `MEDIA_CONTENT_CONTROL`, no
     * notification listener), or a startable app has raised no session after
     * [AUTO_PLAY_BROWSE_AFTER_MS], the app's `MediaBrowserService` is asked for its session token
     * instead ([browseForPlayer]) — the other way a player publishes a `MediaSession`.
     *
     * The launcher's UI thread only schedules the next look; every query and every request runs on
     * the media thread ([postToMediaThread]), so nothing here can hold up the launcher's own
     * screen while a player is busy. Each step carries the token of the request it belongs to, so
     * a request that was cancelled (another app, another preset, auto play turned off) is never
     * carried out by a step that was already in flight.
     */
    private fun scheduleAutoPlay(pkg: String, reason: AutoPlayReason = AutoPlayReason.OPEN) {
        if (!settings.autoPlayMusic) {
            cancelAutoPlay()
            return
        }
        if (settings.musicPackage != pkg) return
        cancelAutoPlay()
        autoPlayReason = reason
        if (reason == AutoPlayReason.RESIZE) {
            // v4.19: since v4.14 a ratio change keeps the app running, so a player that was
            // playing is still playing and one that is paused was paused by the user. A key used
            // to be sent here "in case the re-layout left it paused"; that is exactly the kind of
            // guess this version removed.
            Log.i(TAG, "auto play: $pkg was only relaid out; no play signal is sent")
            return
        }
        autoPlayPlayCount = 0
        autoPlayBrowseAt = 0L
        autoPlayBrowseCount = 0
        autoPlayKeyCount = 0
        closeBrowser()
        autoPlayStartedAt = SystemClock.elapsedRealtime()
        val token = autoPlayToken
        Log.i(
            TAG,
            "auto play: watching $pkg for its MediaSession (reason=$reason, " +
                "waitNetwork=${settings.autoPlayWaitNetwork})"
        )
        postAutoPlayStep(AUTO_PLAY_POLL_MS) { pollAutoPlay(token, pkg) }
    }

    /**
     * v4.19: a pane's display was resized or replaced and its app may have been laid out again.
     *
     * Nothing is sent, by design. A player whose activity was re-created by the configuration
     * change keeps its `MediaSession` and its playback; one that was paused is paused because the
     * user paused it. A signal here would be the launcher starting a song nobody asked for.
     */
    private fun onPaneRelayout(side: Side, pkg: String) {
        if (!settings.autoPlayMusic || settings.musicPackage != pkg) return
        Log.i(TAG, "auto play: $pkg was relaid out in $side; leaving playback alone (v4.19)")
    }

    /**
     * Drops every waiting auto-play step and the browser connection, if any (v4.19).
     *
     * The token moves on, so a step that is already running on the media thread — a probe on its
     * way back to this thread, a play request — sees that it is no longer wanted and stops
     * ([autoPlayWanted], [dispatchPlay]).
     */
    private fun cancelAutoPlay() {
        autoPlayToken++
        for (step in autoPlaySteps) handler.removeCallbacks(step)
        autoPlaySteps.clear()
        closeBrowser()
    }

    /**
     * Posts one step of the auto-play chain, remembered so [cancelAutoPlay] can drop it, and
     * forgotten as soon as it runs.
     */
    private fun postAutoPlayStep(delayMs: Long, step: () -> Unit) {
        val runnable = object : Runnable {
            override fun run() {
                autoPlaySteps.remove(this)
                // v5.26 — every step of the auto-play chain lands here on the main thread, long
                // after the screen that scheduled it; a throw used to be a crash of the launcher.
                try {
                    step()
                } catch (t: Throwable) {
                    reportPaintFailure("auto play", t)
                }
            }
        }
        autoPlaySteps.add(runnable)
        handler.postDelayed(runnable, delayMs)
    }

    /**
     * v4.19: one look at the player, then either a request or the next look a second later.
     *
     * The order of the questions is the whole mechanism:
     *
     *  1. is the app's own session playing or preparing? → done, nothing is sent;
     *  2. has it raised a session? → the app is up, so one [sendTransportPlay] — unless something
     *     else in the mixer is playing, in which case it is asked a second later instead. The
     *     network wait only delays that request, it never replaces it;
     *  3. not yet → look again in [AUTO_PLAY_POLL_MS], for at most
     *     [AUTO_PLAY_READY_TIMEOUT_MS] from the request. Nothing is sent into an app that has not
     *     said it is there.
     */
    private fun pollAutoPlay(token: Int, pkg: String) {
        if (!autoPlayWanted(token, pkg)) return
        val waited = SystemClock.elapsedRealtime() - autoPlayStartedAt
        probePlayer(pkg) { probe ->
            if (!autoPlayWanted(token, pkg)) return@probePlayer
            if (probe.appPlaying) {
                Log.i(
                    TAG,
                    "auto play: $pkg is already playing or preparing; not sending anything"
                )
                return@probePlayer
            }
            val online = !settings.autoPlayWaitNetwork || hasDataConnection()
            if (probe.session) {
                if (!online && waited < AUTO_PLAY_READY_TIMEOUT_MS) {
                    // The player is up but its stream has no link yet: the request would only be
                    // answered with an error. Wait for the LTE link inside the same window.
                    Log.i(TAG, "auto play: $pkg is ready but the unit is offline; waiting")
                    postAutoPlayStep(AUTO_PLAY_POLL_MS) { pollAutoPlay(token, pkg) }
                    return@probePlayer
                }
                if (probe.mixerLive) {
                    // Something else on the unit has the audio right now (a navigation prompt,
                    // another player). A request would be made while that is audible, so the
                    // player is asked a moment later instead — and never at the deadline.
                    if (waited < AUTO_PLAY_READY_TIMEOUT_MS) {
                        Log.i(TAG, "auto play: $pkg is paused but the unit is playing something; waiting")
                        postAutoPlayStep(AUTO_PLAY_POLL_MS) { pollAutoPlay(token, pkg) }
                    } else {
                        Log.i(
                            TAG,
                            "auto play: the unit is still playing something after ${waited}ms; " +
                                "leaving $pkg alone"
                        )
                    }
                    return@probePlayer
                }
                sendTransportPlay(token, pkg)
                return@probePlayer
            }
            if (waited >= AUTO_PLAY_READY_TIMEOUT_MS) {
                // v5.4 — nothing to address: the app never raised a session. The browsable service
                // was already tried above; the last resort is the media key, and only here, once
                // the app has had its whole window to come up.
                if (autoPlayKeyCount < MAX_AUTO_PLAY_KEYS && online) {
                    sendAutoPlayKey(token, pkg)
                    return@probePlayer
                }
                Log.w(
                    TAG,
                    "auto play: $pkg raised no MediaSession in ${waited}ms; leaving it alone"
                )
                return@probePlayer
            }
            // No session yet. A player that only ever publishes a browsable service (or a build
            // that may not list sessions) is reached through its MediaBrowserService; that is
            // tried once the session has had a fair chance to appear.
            if (online && waited >= AUTO_PLAY_BROWSE_AFTER_MS) browseForPlayer(token, pkg)
            postAutoPlayStep(AUTO_PLAY_POLL_MS) { pollAutoPlay(token, pkg) }
        }
    }

    /**
     * v4.19: asks the app's own player what it is doing, on the media thread.
     *
     * [readPlayer] is a few binder calls (`getActiveSessions`, each controller's `playbackState`,
     * the mixer's player list); they run away from the launcher's UI thread and the answer comes
     * back to it.
     */
    private fun probePlayer(pkg: String, onResult: (PlayerProbe) -> Unit) {
        postToMediaThread {
            val probe = readPlayer(pkg)
            handler.post { onResult(probe) }
        }
    }

    /**
     * v4.19: what the player says about itself right now — on the media thread.
     *
     * `session` is true when the app has a `MediaSession` the launcher may drive (playing,
     * buffering, connecting, paused, stopped, or one that has not reported a state yet); `playing`
     * is true when that session — or anything in the audio mixer — is really playing or preparing.
     * A player that is playing is never sent anything, whatever its session says.
     */
    private fun readPlayer(pkg: String): PlayerProbe {
        var session = false
        var playing = false
        var firstState: Int? = null
        for (controller in sessionsOf(pkg)) {
            val state = try {
                controller.playbackState?.state
            } catch (t: Throwable) {
                null
            }
            // v5.38: the first state any session reports, so a wake can tell PLAYING from BUFFERING.
            if (firstState == null) firstState = state
            when {
                state != null && state in PLAYING_STATES -> playing = true
                // A live session is a player the launcher may ask to play: paused, stopped,
                // "none", an error, or one that has not reported a state yet.
                else -> session = true
            }
        }
        return PlayerProbe(session, playing, mixerHasStartedPlayer(), firstState)
    }

    /**
     * v4.19: the app's own `MediaSession`s, or an empty list when the platform will not say.
     *
     * `getActiveSessions` needs `MEDIA_CONTENT_CONTROL` or a notification listener; with the
     * permission (the platform-signed SystemUID build holds it) the listener argument is ignored,
     * so `null` is passed first. A build that may not ask gets a `SecurityException` and the
     * components are tried as notification listeners instead; if every answer is refused the
     * caller simply sees no session and the [browseForPlayer] path takes over.
     */
    private fun sessionsOf(pkg: String): List<MediaController> {
        val manager = getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager
            ?: return emptyList()
        try {
            return manager.getActiveSessions(null).filter { it.packageName == pkg }
        } catch (t: Throwable) {
            // No MEDIA_CONTENT_CONTROL: ask as a notification listener instead.
        }
        val components = arrayOf(
            ComponentName(this, LauncherAccessibilityService::class.java),
            ComponentName(this, LauncherActivity::class.java)
        )
        for (component in components) {
            try {
                return manager.getActiveSessions(component).filter { it.packageName == pkg }
            } catch (t: Throwable) {
                // This component is not a notification listener either.
            }
        }
        return emptyList()
    }

    /**
     * v4.19: one play request through the app's own session.
     *
     * The session is resolved again on the media thread (the player may have come up or gone away
     * since the poll) and played only when it is still there and not already playing
     * ([dispatchPlay]). When there is no session to talk to, the app's `MediaBrowserService` is
     * tried once ([browseForPlayer]) instead of falling back to a media key — a key is what this
     * version removed.
     */
    private fun sendTransportPlay(token: Int, pkg: String) {
        if (!autoPlayWanted(token, pkg)) return
        if (autoPlayPlayCount >= MAX_AUTO_PLAY_PLAYS) {
            Log.w(
                TAG,
                "auto play: $pkg still has not started after $autoPlayPlayCount requests; " +
                    "leaving it to the user"
            )
            return
        }
        Log.i(
            TAG,
            "auto play: asking $pkg to play (${autoPlayPlayCount + 1}/$MAX_AUTO_PLAY_PLAYS, " +
                "reason=$autoPlayReason)"
        )
        postToMediaThread {
            val controller = sessionsOf(pkg).firstOrNull()
            if (controller != null) {
                dispatchPlay(token, pkg, controller, "session")
                return@postToMediaThread
            }
            // No session to drive: the browsable service is the other way in (once the poll has
            // given the session its chance). Played from the UI thread because a MediaBrowser
            // connects through a service binding whose callbacks arrive there.
            handler.post {
                if (autoPlayWanted(token, pkg) && autoPlayPlayCount < MAX_AUTO_PLAY_PLAYS) {
                    browseForPlayer(token, pkg)
                }
            }
        }
    }

    /**
     * v4.19: asks [controller] to play — on the media thread, and only when it has to.
     *
     * The state is read once more right before the request: a player that started on its own
     * between the poll and this line (a user tap, a remembered queue) is left alone. `play()`
     * itself is a single binder request into the app's session; the app's own main thread decides
     * when to act on it, which is exactly what the old key could not promise. The retry budget is
     * counted on the UI thread, together with the verification step.
     */
    private fun dispatchPlay(
        token: Int,
        pkg: String,
        controller: MediaController,
        source: String
    ) {
        if (token != autoPlayToken) return
        val state = try {
            controller.playbackState?.state
        } catch (t: Throwable) {
            null
        }
        if (state != null && state in PLAYING_STATES) {
            Log.i(TAG, "auto play: $pkg is already $state ($source); no request sent")
            return
        }
        val sent = try {
            controller.transportControls.play()
            true
        } catch (t: Throwable) {
            Log.w(
                TAG,
                "auto play: $pkg refused the request ($source): ${t.javaClass.simpleName}"
            )
            false
        }
        Log.i(TAG, "auto play: play via $source for $pkg (state=$state, sent=$sent)")
        if (!sent) return
        handler.post {
            if (!autoPlayWanted(token, pkg)) return@post
            autoPlayPlayCount++
            postAutoPlayStep(AUTO_PLAY_VERIFY_MS) { verifyAutoPlay(token, pkg) }
        }
    }

    /**
     * v4.19: the other way to a player's session — its `MediaBrowserService`.
     *
     * A `MediaBrowser` binds to the service the app publishes for Android Auto and Wear, and the
     * service hands back the token of the very `MediaSession` the player uses. That token is then
     * driven exactly like one found through `getActiveSessions`.
     *
     * Only one connection is open at a time and a new one is attempted no sooner than
     * [AUTO_PLAY_BROWSE_RETRY_MS], because a binding is a service start in the player's process —
     * on a unit whose player is already loading, a storm of them is the last thing it needs.
     */
    private fun browseForPlayer(token: Int, pkg: String) {
        if (!autoPlayWanted(token, pkg)) return
        if (autoPlayBrowser != null) return
        if (autoPlayBrowseCount >= MAX_AUTO_PLAY_BROWSES) return
        val now = SystemClock.elapsedRealtime()
        if (autoPlayBrowseAt != 0L && now - autoPlayBrowseAt < AUTO_PLAY_BROWSE_RETRY_MS) return
        autoPlayBrowseAt = now
        autoPlayBrowseCount++
        val component = mediaBrowserComponent(pkg)
        if (component == null) {
            Log.i(TAG, "auto play: $pkg publishes no MediaBrowserService; only its session can start it")
            return
        }
        Log.i(
            TAG,
            "auto play: asking ${component.flattenToShortString()} for $pkg's session"
        )
        val browser = MediaBrowser(
            this,
            component,
            object : MediaBrowser.ConnectionCallback() {
                override fun onConnected() {
                    val sessionToken: MediaSession.Token? = try {
                        autoPlayBrowser?.sessionToken
                    } catch (t: Throwable) {
                        null
                    }
                    if (sessionToken == null) {
                        Log.w(
                            TAG,
                            "auto play: ${component.flattenToShortString()} connected " +
                                "without a session token"
                        )
                        closeBrowser()
                        return
                    }
                    val controller = MediaController(this@LauncherActivity, sessionToken)
                    closeBrowser()
                    postToMediaThread { dispatchPlay(token, pkg, controller, "browse") }
                }

                override fun onConnectionFailed() {
                    Log.w(TAG, "auto play: ${component.flattenToShortString()} refused the connection")
                    closeBrowser()
                }

                override fun onConnectionSuspended() {
                    Log.w(TAG, "auto play: ${component.flattenToShortString()} suspended the connection")
                    closeBrowser()
                }
            },
            null
        )
        autoPlayBrowser = browser
        try {
            browser.connect()
        } catch (t: Throwable) {
            Log.w(
                TAG,
                "auto play: could not connect to ${component.flattenToShortString()}: " +
                    t.javaClass.simpleName
            )
            closeBrowser()
        }
    }

    /** The component through which [pkg] publishes its `MediaBrowserService`, if it has one. */
    private fun mediaBrowserComponent(pkg: String): ComponentName? {
        val intent = Intent(MediaBrowserService.SERVICE_INTERFACE).setPackage(pkg)
        val services = try {
            packageManager.queryIntentServices(intent, 0)
        } catch (t: Throwable) {
            return null
        }
        val service = services.firstOrNull()?.serviceInfo ?: return null
        return ComponentName(service.packageName, service.name)
    }

    /** Drops the open `MediaBrowser`, if any (v4.19). */
    private fun closeBrowser() {
        val browser = autoPlayBrowser ?: return
        autoPlayBrowser = null
        try {
            browser.disconnect()
        } catch (t: Throwable) {
            // Already gone; nothing to release.
        }
    }

    /**
     * v4.19: one look [AUTO_PLAY_VERIFY_MS] after a play request.
     *
     * Started, buffering or preparing → done. Still paused or stopped, and the request budget is
     * not spent → exactly one more request ([MAX_AUTO_PLAY_PLAYS] in all). Anything else (the app
     * went away, no session left) ends the chain: a player that is not there cannot be asked.
     */
    private fun verifyAutoPlay(token: Int, pkg: String) {
        if (!autoPlayWanted(token, pkg)) return
        probePlayer(pkg) { probe ->
            if (!autoPlayWanted(token, pkg)) return@probePlayer
            if (probe.appPlaying) {
                Log.i(TAG, "auto play: $pkg took the request and is playing or preparing")
                return@probePlayer
            }
            if (!probe.session) {
                Log.i(TAG, "auto play: $pkg has no session any more; nothing more to ask")
                return@probePlayer
            }
            if (probe.mixerLive) {
                // The player is paused but the unit is playing something else; a second request
                // here would only be made over someone else's sound.
                Log.i(TAG, "auto play: $pkg is paused, but the unit is playing something; leaving it")
                return@probePlayer
            }
            if (autoPlayPlayCount >= MAX_AUTO_PLAY_PLAYS) {
                Log.w(
                    TAG,
                    "auto play: $pkg is still paused after $autoPlayPlayCount requests; " +
                        "leaving it to the user"
                )
                return@probePlayer
            }
            Log.i(TAG, "auto play: $pkg is still paused after the request; asking once more")
            sendTransportPlay(token, pkg)
        }
    }

    /**
     * v4.19: true when the audio mixer already has a player started — anything at all, not only
     * the music app.
     *
     * `isMusicActive` answers the usual case; the mixer's own player list catches a stream that is
     * open but not audible in the music stream (a ducked or rerouted player), the same query v4.18
     * added. `AudioPlaybackConfiguration` is not in the public SDK of this compile target, so its
     * `PLAYER_STATE_STARTED` (2) is read through the class itself.
     */
    private fun mixerHasStartedPlayer(): Boolean {
        val audio = getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return false
        try {
            if (audio.isMusicActive) return true
            val list = audio.javaClass
                .getMethod("getActivePlaybackConfigurations")
                .invoke(audio) as? List<*>
            return list?.any { configuration ->
                if (configuration == null) return@any false
                (configuration.javaClass.getMethod("getPlayerState").invoke(configuration) as? Int) ==
                    PLAYER_STATE_STARTED
            } == true
        } catch (t: Throwable) {
            return false
        }
    }

    /**
     * v4.19: runs [work] on the launcher's media thread.
     *
     * Everything the auto-play chain asks of the platform — the session list, a controller's
     * state, the play request, a `MediaBrowser` connection — is a binder call into the media
     * service, the audio service or the player's own process. None of it is done on the thread
     * this launcher's screen is drawn and touched on: a slow or busy player must never be able to
     * hold up the launcher, and the launcher's own layout work must never sit in front of the
     * player's answer.
     */
    private fun postToMediaThread(work: () -> Unit) {
        val handler = mediaControlHandler()
        if (handler == null) {
            // The thread could not be started (never seen on a device): the request still has to
            // be made, so it is made here and the failure is logged.
            Log.w(TAG, "auto play: no media thread; running the media work on the UI thread")
            try {
                work()
            } catch (t: Throwable) {
                Log.w(TAG, "auto play: media work failed: ${t.javaClass.simpleName}")
            }
            return
        }
        handler.post {
            try {
                work()
            } catch (t: Throwable) {
                Log.w(TAG, "auto play: media work failed: ${t.javaClass.simpleName}")
            }
        }
    }

    /** The media thread's handler, created on first use (v4.19). */
    private fun mediaControlHandler(): Handler? {
        controlHandler?.let { return it }
        return try {
            val thread = HandlerThread("MN-MediaCtl").apply { start() }
            controlThread = thread
            Handler(thread.looper).also { controlHandler = it }
        } catch (t: Throwable) {
            null
        }
    }

    /**
     * True while this request is still the one the user wants: same request, auto play still on,
     * same music app, and that app still placed in one of the panes (closing it stops the chain).
     */
    private fun autoPlayWanted(token: Int, pkg: String): Boolean {
        if (token != autoPlayToken) return false
        if (!settings.autoPlayMusic) return false
        if (settings.musicPackage != pkg) return false
        // v5.4 — the iDrive home and the cluster have no panes: the player is not placed anywhere
        // on those screens, so a pane is not what the request is about. There it is the app the
        // user picked in the settings, and that is the whole condition.
        if (mode != LauncherMode.SPLIT) return true
        val single = fullscreen
        return leftPkg == pkg || rightPkg == pkg || (single != null && pkgOf(single) == pkg)
    }

    /**
     * True when Android reports a network that can carry internet traffic. The unit's LTE link
     * takes seconds to appear and `NET_CAPABILITY_VALIDATED` arrives later still, so INTERNET on
     * an existing network is what is asked for here — no captive-portal check.
     */
    private fun hasDataConnection(): Boolean {
        val manager = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return true
        return try {
            val network = manager.activeNetwork ?: return false
            val caps = manager.getNetworkCapabilities(network) ?: return false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        } catch (ignored: Exception) {
            // No ACCESS_NETWORK_STATE (an install from before v4.9): never block the player.
            true
        }
    }

    /** Sets (or clears) one pane and remembers it immediately for the next boot. */
    private fun applySide(side: Side, pkg: String?) {
        if (side == Side.LEFT) leftPkg = pkg else rightPkg = pkg
        settings.sessionLeft = leftPkg
        settings.sessionRight = rightPkg
        val current = engine
        if (pkg == null) {
            // v4.11: an emptied pane also ends the app that is on it (see the engine's clear), so a
            // navigation app cannot keep talking from a pane that looks empty. A pane that was in
            // fullscreen leaves it: an empty pane covering the other one is a dead end.
            if (fullscreen == side) setFullscreen(null)
            current?.clear(side)
        } else {
            launchApp(side, pkg)
        }
        updateEmptyStates()
        updatePresetHighlight()
        scheduleBounds(commit = true)
    }

    private fun applyDpi(side: Side, dpi: Int) {
        val value = dpi.coerceIn(Settings.MIN_DPI, Settings.MAX_DPI)
        if (side == Side.LEFT) settings.leftDpi = value else settings.rightDpi = value
        val current = engine
        if (current == null || !current.supportsDpi) {
            // A free-form window draws with the display's own density.
            toast(getString(R.string.pane_scale_system))
            return
        }
        current.setDensity(side, value)
        if (side == Side.LEFT) appliedLeftDpi = value else appliedRightDpi = value
        scheduleBounds(commit = true)
    }

    private fun swapPanes() {
        val oldLeft = leftPkg
        leftPkg = rightPkg
        rightPkg = oldLeft
        settings.sessionLeft = leftPkg
        settings.sessionRight = rightPkg
        updateEmptyStates()
        updatePresetHighlight()
        // v4.11: both panes are emptied before anything is launched again. Without that, the app
        // that leaves a pane stays on that pane's display behind the new one — a second navigation
        // voice — and the launch of the app that arrives would either duplicate it or take it away
        // from the pane it is still shown in. A swap therefore starts both apps again; what it
        // never does is run one of them twice (see the engine's launch/clear).
        engine?.clear(Side.LEFT)
        engine?.clear(Side.RIGHT)
        leftPkg?.let { launchApp(Side.LEFT, it) }
        val right = rightPkg
        if (right != null) {
            if (engine?.inline == true) {
                launchApp(Side.RIGHT, right)
            } else {
                handler.postDelayed({ launchApp(Side.RIGHT, right) }, PANE_GAP_MS)
            }
        }
        scheduleBounds(commit = true)
    }

    private fun updateEmptyStates() {
        updatePaneEmpty(
            binding.leftEmpty,
            binding.leftEmptyIcon,
            binding.leftEmptyTitle,
            binding.leftEmptyHint,
            leftPkg
        )
        updatePaneEmpty(
            binding.rightEmpty,
            binding.rightEmptyIcon,
            binding.rightEmptyTitle,
            binding.rightEmptyHint,
            rightPkg
        )
    }

    private fun updatePaneEmpty(
        container: View,
        icon: View,
        title: TextView,
        hint: TextView,
        pkg: String?
    ) {
        val inline = engine?.inline == true
        container.visibility = if (inline && pkg != null) View.GONE else View.VISIBLE
        // No "touch to open again" line any more: an empty pane shows one + 버튼, and a pane
        // that already has an app just names it (a long press opens its menu).
        hint.visibility = View.GONE
        if (pkg == null) {
            icon.visibility = View.VISIBLE
            title.text = getString(R.string.app_add)
            hint.text = ""
        } else {
            icon.visibility = View.GONE
            title.text = repo.labelOf(pkg)
            hint.text = ""
        }
    }

    // ----------------------------------------------------------------- engine

    private fun setupEngine() {
        engine?.release()
        lastBoundsKey = null
        engineMode = effectiveEngine()
        appliedLeftDpi = settings.leftDpi
        appliedRightDpi = settings.rightDpi
        engine = if (engineMode == Settings.ENGINE_VIRTUAL) {
            binding.leftSurface.visibility = View.VISIBLE
            binding.rightSurface.visibility = View.VISIBLE
            VirtualDisplayEngine(
                this,
                binding.leftSurface,
                binding.rightSurface,
                settings,
                onMessage = { message -> toast(message) },
                onUnavailable = { message -> handleEngineUnavailable(message) },
                touchSink = { displayId, event -> touchRouter.handle(displayId, event) },
                // v4.12: a ratio change lays a pane's app out on a new display; a music app the
                // user designated is started playing again if that left it paused. v4.14 keeps the
                // app running across the change (move + resize instead of a restart), but an
                // activity recreated by the configuration change can still come back paused.
                onAppRestarted = { side, pkg -> onPaneRelayout(side, pkg) }
            )
        } else {
            binding.leftSurface.visibility = View.GONE
            binding.rightSurface.visibility = View.GONE
            SystemSplitEngine(this) { message -> toast(message) }
        }
        warnIfVirtualNeedsTouch()
        scheduleBounds(commit = true)
    }

    /**
     * The engine the launcher may actually run right now.
     *
     * v3.4: the virtual-display engine is the one the user chose, but its panes can only be used
     * when the touches have a way into the displays — Shizuku (instant, multi-touch) or the
     * accessibility service (gesture replay, Android 11+). With neither, the free-form engine is
     * the safe fallback: those windows receive touch by themselves.
     */
    private fun effectiveEngine(): String {
        if (settings.engine != Settings.ENGINE_VIRTUAL) return Settings.ENGINE_SYSTEM
        if (virtualRefused) return Settings.ENGINE_SYSTEM
        return if (virtualTouchAvailable()) Settings.ENGINE_VIRTUAL else Settings.ENGINE_SYSTEM
    }

    private fun virtualTouchAvailable(): Boolean {
        // v4.0: the SystemUID build holds INJECT_EVENTS itself, so the panes are touchable with no
        // helper at all — CarCar Launcher's own situation.
        if (Privileges.canInjectInput(this)) return true
        if (LauncherAccessibilityService.isEnabled(this)) return true
        if (ShizukuBridge.isReady()) return true
        // Shizuku is running and this app is allowed: the shell-side touch service is still
        // binding, which takes a moment. Choosing the virtual engine now avoids starting every
        // pane twice (system first, virtual a second later).
        return ShizukuBridge.isRunning() && ShizukuBridge.isGranted()
    }

    private fun warnIfVirtualNeedsTouch() {
        if (engineHintShown) return
        if (settings.engine != Settings.ENGINE_VIRTUAL) return
        if (engineMode == Settings.ENGINE_VIRTUAL) return
        engineHintShown = true
        toast(getString(R.string.engine_virtual_needs_touch))
    }

    /**
     * Shizuku's binder can arrive after the screen is already up (or be granted in the settings
     * screen). When that happens the stored choice may now be runnable, so the engine is swapped
     * the same way a change made in the settings screen would be.
     */
    private fun syncEngineWithShizuku() {
        if (!::binding.isInitialized || isFinishing || isDestroyed) return
        if (leftPanel.isOpen || rightPanel.isOpen) return
        if (effectiveEngine() == engineMode) return
        val left = leftPkg
        val right = rightPkg
        setupEngine()
        updateEmptyStates()
        left?.let { launchApp(Side.LEFT, it) }
        if (right != null) {
            if (engine?.inline == true) {
                launchApp(Side.RIGHT, right)
            } else {
                handler.postDelayed({ launchApp(Side.RIGHT, right) }, PANE_GAP_MS)
            }
        }
    }

    private fun handleEngineUnavailable(message: String) {
        toast(message)
        if (settings.engine != Settings.ENGINE_VIRTUAL) return
        // The stored choice stays: a display that is refused now may be allowed once Shizuku is
        // set up, so only this run is put on the free-form engine.
        virtualRefused = true
        val left = leftPkg
        val right = rightPkg
        setupEngine()
        updateEmptyStates()
        left?.let { launchApp(Side.LEFT, it) }
        if (right != null) {
            handler.postDelayed({ launchApp(Side.RIGHT, right) }, 300L)
        }
    }
    // ------------------------------------------------------------------ state

    private fun restoreSession() {
        if (settings.rememberSession) {
            leftPkg = repo.installedOrNull(settings.sessionLeft)
            rightPkg = repo.installedOrNull(settings.sessionRight)
        }
        updateEmptyStates()
    }

    /** After the intro (or immediately on a warm start): put the saved apps back. */
    private fun startSession() {
        if (sessionStarted) return
        sessionStarted = true
        if (settings.rememberSession) {
            if (leftPkg == null) leftPkg = repo.installedOrNull(settings.sessionLeft)
            if (rightPkg == null) rightPkg = repo.installedOrNull(settings.sessionRight)
        }
        // The panes only have their final size after the first layout pass; launching earlier put
        // the windows on screen once at their old size and made the start-up look unstable.
        handler.postDelayed({
            if (isFinishing || isDestroyed) return@postDelayed
            applyBounds(commit = false)
            leftPkg?.let { launchApp(Side.LEFT, it) }
            val right = rightPkg
            if (right != null) {
                // v4.17: the two panes used to start in the same frame here even in the virtual
                // display mode. A navigation app and a player cold-starting together is what the
                // unit cannot take (the player answered with "응답 없음 · 대기"), so the second
                // pane waits [COLD_START_PANE_GAP_MS]. The engine also refuses to start the same
                // app twice on one display in that window (see VirtualDisplayEngine).
                handler.postDelayed({
                    if (!isFinishing && !isDestroyed) launchApp(Side.RIGHT, right)
                }, COLD_START_PANE_GAP_MS)
            }
        }, SESSION_START_DELAY_MS)
        updateEmptyStates()
    }
    private fun handleIntent(intent: Intent?): Boolean {
        // v5.32 — the assigned key reached us while another app was in front: the accessibility
        // service started this activity, and the turn begins once the screen is really up (the
        // surface, the audio focus and the microphone prompt all need a resumed activity).
        if (intent?.getBooleanExtra(AiInvoke.EXTRA_AI_INVOKE, false) == true) {
            intent.removeExtra(AiInvoke.EXTRA_AI_INVOKE)
            handler.postDelayed({
                if (!isFinishing && !isDestroyed) triggerAiAssistant()
            }, AI_INVOKE_DELAY_MS)
            return true
        }
        // v5.32 — a voice key the unit sends as an intent (핸들 음성 버튼, 리모컨): the launcher is
        // the app it chose, so the same turn starts here.
        if (intent != null && intent.action in VOICE_ACTIONS) {
            ObdLog.add("AI 호출 — 음성 인텐트 (${intent.action})")
            handler.postDelayed({
                if (!isFinishing && !isDestroyed) triggerAiAssistant()
            }, AI_INVOKE_DELAY_MS)
            return true
        }
        val pkg = intent?.getStringExtra(EXTRA_PACKAGE) ?: return false
        val side = if (intent.getStringExtra(EXTRA_SIDE) == "right") Side.RIGHT else Side.LEFT
        val coldStart = !sessionStarted
        if (coldStart) {
            sessionStarted = true
            // v4.11: a launcher that was killed while the app drawer was open comes back from the
            // drawer's intent alone. The pane the drawer did not name comes back from the
            // remembered session instead of staying empty for the rest of the drive.
            if (settings.rememberSession && pkgOf(opposite(side)) == null) {
                val other = if (side == Side.LEFT) repo.installedOrNull(settings.sessionRight)
                else repo.installedOrNull(settings.sessionLeft)
                if (side == Side.LEFT) rightPkg = other else leftPkg = other
            }
        }
        if (repo.installedOrNull(pkg) == null) {
            toast(getString(R.string.app_missing))
        } else {
            // v5.0: an app addressed to a pane (the app drawer's pick) means the split screen is
            // the one that has to be in front.
            if (mode != LauncherMode.SPLIT) setMode(LauncherMode.SPLIT)
            applySide(side, pkg)
        }
        intent.removeExtra(EXTRA_PACKAGE)
        intent.removeExtra(EXTRA_SIDE)
        if (coldStart) {
            updateEmptyStates()
            val otherSide = opposite(side)
            val other = pkgOf(otherSide)
            handler.postDelayed({
                if (isFinishing || isDestroyed) return@postDelayed
                applyBounds(commit = false)
                if (other != null) {
                    // v4.17: one cold start at a time — see startSession().
                    if (engine?.inline == true) {
                        handler.postDelayed({
                            if (!isFinishing && !isDestroyed) launchApp(otherSide, other)
                        }, COLD_START_PANE_GAP_MS)
                    } else {
                        handler.postDelayed({ launchApp(otherSide, other) }, PANE_GAP_MS)
                    }
                }
            }, SESSION_START_DELAY_MS)
        }
        return true
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (dockHidden) setDockHidden(false, persist = false)
        if (!handleIntent(intent)) {
            updatePresetList()
            updateEmptyStates()
            if (settings.introEnabled && !settings.introSkipOnReturn && !introShowing) {
                playIntro()
            }
        }
        // v4.8: the home key brings the launcher back as a new intent as often as it resumes it.
        if (engine?.inline == true) scheduleRestore()
    }

    /**
     * A dialog, the keyboard or a focus change gives the system bars back: hide them again the
     * moment this screen owns the focus, so no status or navigation bar stays over the panes.
     */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) return
        applyImmersive()
        if (!sessionStarted || engine?.inline != true) return
        val now = SystemClock.elapsedRealtime()
        // A return that also resumed this screen (the camera, another app, the home key) has
        // already asked for the full check in [onResume]; asking again here was one of the two
        // repairs v4.8 ran for every single return.
        if (now - lastResumeAt < FOCUS_AFTER_RESUME_MS) return
        // v4.8: a covering window that leaves without stopping this activity (an overlay, a
        // dialog of the car's own UI, the system's ANR dialog) only hands the focus back — that
        // is still a return, and the panes are checked for it.
        //
        // v4.18: checked for what such a return can really have lost. The activity was not
        // stopped, so the app on a pane cannot have been taken away; the surfaces can. A full
        // look at both apps still follows a moment later inside the engine, so a pane that is
        // genuinely empty is not left that way.
        scheduleSurfaceCheck()
    }

    override fun onResume() {
        super.onResume()
        visible = true
        // v5.32 — a button assigned in the settings screen takes effect on the way back.
        if (::settings.isInitialized) aiHotkey = settings.aiKeyCode
        lastResumeAt = SystemClock.elapsedRealtime()
        // v5.35 — the master switch read on every return, so turning the assistant off in the
        // settings screen hides the orb (and stops the call-word listener) the moment the launcher
        // is back in front.
        applyAiEnabled()
        // v5.34 — back on screen: listen for the call word again if the driver wants it.
        startWakeIfWanted()
        applyImmersive()
        // v4.13: coming back from the drawer, the settings screen or another window (the reverse
        // camera) leaves the mark where it was; only the clock's menu rule is re-evaluated.
        if (!introShowing) showHud()
        applyTheme()
        ShizukuBridge.refresh()
        if (appliedUiScale != 0 && appliedUiScale != settings.uiScale) {
            // The launcher UI size changed in the settings screen: rebuild this screen with the
            // new density so every pane keeps its exact rectangle.
            appliedUiScale = settings.uiScale
            recreate()
            return
        }

        if (engineMode.isNotEmpty() && engineMode != effectiveEngine()) {
            val left = leftPkg
            val right = rightPkg
            setupEngine()
            updateEmptyStates()
            left?.let { launchApp(Side.LEFT, it) }
            if (right != null) handler.postDelayed({ launchApp(Side.RIGHT, right) }, PANE_GAP_MS)
        } else {
            val current = engine
            if (current != null && current.supportsDpi) {
                if (appliedLeftDpi != settings.leftDpi) {
                    appliedLeftDpi = settings.leftDpi
                    current.setDensity(Side.LEFT, settings.leftDpi)
                }
                if (appliedRightDpi != settings.rightDpi) {
                    appliedRightDpi = settings.rightDpi
                    current.setDensity(Side.RIGHT, settings.rightDpi)
                }
            }
        }

        if (fullscreen == null && settings.ratio != ratio) {
            binding.split.ratio = settings.ratio
            ratio = settings.ratio
        }
        if (!settings.dockAutoHide && dockHidden && !settings.dockHidden) {
            setDockHidden(false, persist = false)
        }
        applyDockSide()
        updatePresetList()
        updateEmptyStates()
        scheduleBounds(commit = true)

        // Only a return from the settings screen or the app drawer puts the two apps back into
        // their panes (the opaque launcher window was covering them). Any other resume — most of
        // all the user closing a floating window with its × button — must not start that app
        // again, or closing it would reopen it forever (v3.2).
        //
        // v4.8: that guard only makes sense for the free-form engine. The inline (virtual display)
        // engine has no window to close: when another window — the reverse camera, any app, the
        // car's own menu, the home screen — covers this one, the panes lose their surfaces and
        // come back black ("다른 화면에서 다시 복귀하면 다 그런것같아"), so every resume asks the
        // engine to look at the panes. It is the engine's own task check that decides whether an
        // app is started again, so a pane that is still drawing is left alone.
        suppressAutoRestore = false
        val inline = engine?.inline == true
        if (resumeFromOwnScreen || inline) {
            resumeFromOwnScreen = false
            scheduleRestore()
        } else {
            handler.removeCallbacks(restoreRunnable)
        }

        // v5.1 (2026-12-04): the home screen's map is released whenever the launcher leaves the
        // front (another app, the reverse camera, the full-screen Naver Map the NAVER MAP chip
        // opens). Coming back puts it in its rectangle again — [HomeMapDisplay.start] is a no-op
        // while it is already running.
        startHomeMap()

        // v5.10 (2026-12-05): the two screens without panes keep their media card alive on every
        // return. A player can be started by the user (or by a split pane) while the launcher is
        // behind another window, and its session — and its new track — is raised only then. The
        // watch is started again (a no-op while it is already running) and read once at once, so
        // the card is current the moment the screen comes back instead of waiting for the next
        // poll or the next resume.
        if (mode == LauncherMode.IDRIVE_HOME || mode == LauncherMode.SPORT) {
            nowPlaying?.start()
            nowPlaying?.refresh()
        }
    }

    /**
     * Posts [restoreRunnable] once the window is really back in front (v4.8).
     *
     * Every way a return from another window can arrive on this firmware goes through here:
     * `onResume`, a new launch intent (`onNewIntent` — the home key) and a regained window focus
     * (`onWindowFocusChanged`). Whichever of them the unit delivers, the panes are re-checked.
     */
    private fun scheduleRestore(delayMs: Long = RESTORE_DELAY_MS) {
        scheduleReturn(delayMs, full = true)
    }

    /**
     * v4.18: the check for a return that only handed the window focus back — see
     * [surfaceOnlyReturn].
     */
    private fun scheduleSurfaceCheck(delayMs: Long = RESTORE_DELAY_MS) {
        scheduleReturn(delayMs, full = false)
    }

    /**
     * Posts one return check, whichever path asked for it (v4.18).
     *
     * A real return reaches this from `onResume`, `onNewIntent` and `onWindowFocusChanged` in the
     * same second. Until v4.17 each of them re-posted the runnable, so the panes were looked at
     * once per path; now a check that was asked for a moment ago is not asked for again. The full
     * check always wins over the surface-only one, so a real resume is never downgraded by the
     * focus gain that follows it.
     */
    private fun scheduleReturn(delayMs: Long, full: Boolean) {
        if (!sessionStarted) return
        val now = SystemClock.elapsedRealtime()
        val since = now - lastReturnRequestAt
        if (since < RETURN_MIN_GAP_MS) {
            // One return, one check: another path of the same return is ignored, unless it is the
            // full check that has to replace a surface-only one.
            if (!(full && surfaceOnlyReturn)) return
        }
        lastReturnRequestAt = now
        surfaceOnlyReturn = !full
        handler.removeCallbacks(restoreRunnable)
        handler.postDelayed(restoreRunnable, delayMs)
    }

    override fun onPause() {
        super.onPause()
        visible = false
        // v5.34 — off screen (navi, music, settings): the microphone is not ours to hold.
        aiWakeListener?.pause("화면 밖")
        closePanePanels()
        handler.removeCallbacks(restoreRunnable)
    }

    override fun onDestroy() {
        cancelAutoPlay()
        closeBrowser()
        // v5.29 — the assistant's thread and any sentence being spoken end with the launcher.
        aiAssistant?.shutdown()
        aiAssistant = null
        aiWakeListener?.shutdown()
        aiWakeListener = null
        wakeToken++
        closeWake()
        handler.removeCallbacks(modeClockTick)
        NaviState.observe(null)
        mapDisplay?.release()
        mapDisplay = null
        nowPlaying?.release()
        nowPlaying = null
        try {
            controlThread?.quitSafely()
        } catch (t: Throwable) {
            // The thread was never started or is already gone.
        }
        controlThread = null
        controlHandler = null
        handler.removeCallbacksAndMessages(null)
        hud?.release()
        hud = null
        hudClockOff.clear()
        ObdManager.get(this).removeListener(obdListener)
        ObdManager.get(this).stop()
        McuLiveClient.removeListener(mcuListener)
        McuLiveClient.stop(this)
        ShizukuBridge.removeListener(shizukuStateListener)
        binding.introView.onFinished = null
        binding.introView.stop()
        binding.introVideo.release()
        binding.introImage.setImageDrawable(null)
        engine?.release()
        engine = null
        super.onDestroy()
    }

    // ------------------------------------------------------------------ intro

    private fun playIntro() {
        if (introShowing) return
        // v4.0: no logo of our own on the boot screen. A video or picture the user chose is the
        // boot logo; without one (and without the explicit built-in M animation) the launcher
        // goes straight to the panes — the eagle-like splash screen of the original launcher is
        // not reproduced anywhere.
        val uriValue = settings.introVideoUri?.let {
            try {
                Uri.parse(it)
            } catch (e: Exception) {
                null
            }
        }
        if (uriValue == null && !settings.introBuiltin) {
            startSession()
            return
        }
        introShowing = true
        // v4.13: the boot intro is the one screen the mark must not cover; it comes back in
        // finishIntro, once the intro layer has faded out.
        hud?.setVisible(false)
        binding.introLayer.visibility = View.VISIBLE
        binding.introLayer.alpha = 1f
        binding.introLayer.setBackgroundColor(Color.BLACK)
        binding.introLayer.setOnClickListener { finishIntro() }
        binding.introLayer.setOnLongClickListener { finishIntro(); true }

        when {
            uriValue != null && isImageIntro(uriValue) -> playImageIntro(uriValue)
            uriValue != null -> playVideoIntro(uriValue.toString())
            else -> playAnimatedIntro()
        }
    }

    /**
     * True when the chosen intro file is a picture. The MIME type stored at pick time is used
     * first; an installation that chose a video before v3.2 has none, so the file name decides.
     */
    private fun isImageIntro(uri: Uri): Boolean {
        val stored = settings.introMediaType
        if (stored != null) return stored.startsWith("image")
        val type = try {
            contentResolver.getType(uri)
        } catch (e: Exception) {
            null
        }
        if (type != null) return type.startsWith("image")
        val name = (uri.lastPathSegment ?: uri.toString()).lowercase()
        return IMAGE_SUFFIXES.any { name.endsWith(".$it") }
    }

    private fun playAnimatedIntro() {
        binding.introImage.visibility = View.GONE
        binding.introImage.setImageDrawable(null)
        binding.introVideo.visibility = View.GONE
        binding.introView.visibility = View.VISIBLE
        binding.introView.onFinished = { finishIntro() }
        binding.introView.start()
    }

    /**
     * A picture intro: shown whole in the middle of the black screen (no cropping) and finished by
     * itself after about 2.5 s. A touch anywhere skips it at once, and no hint is drawn.
     */
    private fun playImageIntro(uri: Uri) {
        binding.introView.onFinished = null
        binding.introView.stop()
        binding.introView.visibility = View.GONE
        binding.introVideo.stopPlayback()
        binding.introVideo.release()
        binding.introVideo.visibility = View.GONE
        binding.introImage.setImageDrawable(null)
        binding.introImage.visibility = View.VISIBLE
        loadIntroImage(uri)
        handler.removeCallbacks(introImageFinishRunnable)
        handler.postDelayed(introImageFinishRunnable, INTRO_IMAGE_MS)
    }

    /**
     * Decodes the chosen picture in the background at the size of the screen, so a full-size phone
     * photo neither blocks the first frame nor exhausts the heap of a head unit. A file that
     * cannot be decoded falls back to the built-in M animation instead of leaving a black screen.
     */
    private fun loadIntroImage(uri: Uri) {
        val targetW = binding.introImage.width.takeIf { it > 0 }
            ?: resources.displayMetrics.widthPixels
        val targetH = binding.introImage.height.takeIf { it > 0 }
            ?: resources.displayMetrics.heightPixels
        Thread {
            val bitmap = try {
                decodeScaled(uri, targetW, targetH)
            } catch (e: Exception) {
                null
            } catch (o: OutOfMemoryError) {
                null
            }
            handler.post {
                if (!introShowing || isFinishing || isDestroyed) {
                    bitmap?.recycle()
                    return@post
                }
                if (bitmap == null) {
                    handler.removeCallbacks(introImageFinishRunnable)
                    // v4.0: a broken picture is not replaced by a logo of the launcher; the
                    // boot screen simply ends and the panes come up.
                    if (settings.introBuiltin) restartAnimatedIntro() else finishIntro()
                } else {
                    binding.introImage.setImageBitmap(bitmap)
                }
            }
        }.start()
    }

    private fun decodeScaled(uri: Uri, maxWidth: Int, maxHeight: Int): Bitmap? {
        val resolver = contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= maxWidth ||
            bounds.outHeight / (sample * 2) >= maxHeight
        ) {
            sample *= 2
        }
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        return resolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, options)
        }
    }

    private val introImageFinishRunnable = Runnable { finishIntro() }

    private fun playVideoIntro(uri: String) {
        binding.introView.stop()
        binding.introView.visibility = View.GONE
        val video = binding.introVideo
        video.visibility = View.VISIBLE
        video.onFinished = { finishIntro() }
        // v4.0: a clip that cannot be played ends the boot screen instead of flashing a logo.
        video.onFailed = { if (settings.introBuiltin) restartAnimatedIntro() else finishIntro() }
        try {
            video.play(Uri.parse(uri))
        } catch (e: Exception) {
            if (settings.introBuiltin) restartAnimatedIntro() else finishIntro()
        }
    }

    private fun restartAnimatedIntro() {
        binding.introVideo.visibility = View.GONE
        binding.introVideo.release()
        binding.introImage.visibility = View.GONE
        binding.introImage.setImageDrawable(null)
        binding.introView.visibility = View.VISIBLE
        binding.introView.onFinished = { finishIntro() }
        binding.introView.start()
    }

    private fun finishIntro() {
        if (!introShowing) return
        introShowing = false
        handler.removeCallbacks(introImageFinishRunnable)
        binding.introView.onFinished = null
        binding.introView.stop()
        binding.introVideo.stopPlayback()
        binding.introVideo.release()
        binding.introVideo.visibility = View.GONE
        binding.introImage.visibility = View.GONE
        binding.introImage.setImageDrawable(null)
        binding.introLayer.animate()
            .alpha(0f)
            .setDuration(260L)
            .withEndAction {
                binding.introLayer.visibility = View.GONE
                binding.introLayer.alpha = 1f
                if (!isFinishing && !isDestroyed) {
                    showHud()
                    startSessionIfSplit()
                    startStartupMusic()
                    scheduleBounds(commit = true)
                }
            }
            .start()
    }

    companion object {
        const val EXTRA_PACKAGE = "extra_package"
        const val EXTRA_SIDE = "extra_side"
        private const val TAG = "MNLauncher"

        /**
         * v5.32 — true while this screen is in front.
         *
         * The accessibility service reads it: while the launcher is visible its own
         * [dispatchKeyEvent] handles the assigned key, and a second handling from the service would
         * be a second turn.
         */
        @Volatile
        private var visible = false

        fun isVisible(): Boolean = visible

        /** v5.32 — a key that starts the assistant while the launcher comes back from another app. */
        private const val AI_INVOKE_DELAY_MS = 420L

        /** v5.32 — enough for the home screen's map pane to come back after a failed navi start. */
        private const val MAP_RETRY_DELAY_MS = 600L

        /**
         * v5.32 — the voice intents a unit's own voice key sends when the launcher is the app it
         * hands them to (see the manifest's filters on this activity).
         */
        private val VOICE_ACTIONS = setOf(
            "android.intent.action.VOICE_COMMAND",
            "android.speech.action.VOICE_SEARCH_HANDS_FREE"
        )

        /** v4.13: token of "a menu is in front of the user" — the top HUD hides its clock for it. */
        private const val HUD_MENU = "menu"
        private const val RESTORE_DELAY_MS = 280L

        /** v4.18: a focus gain this soon after a resume belongs to the same return. */
        private const val FOCUS_AFTER_RESUME_MS = 500L

        /** v4.18: one return asks for one check — see [scheduleReturn]. */
        private const val RETURN_MIN_GAP_MS = 700L

        private const val SESSION_START_DELAY_MS = 140L

        /** v5.0: how often the two new screens re-read the clock (same pace as [TopHud]). */
        private const val MODE_CLOCK_MS = 5_000L

        /**
         * v5.36 — how long the music card shows what the driver just did with the volume before the
         * 올인원's own poll has the last word: two of its 120 ms ticks with room to spare.
         */
        private const val VOLUME_ECHO_MS = 1_500L

        /** v5.36 — how long a volume read is reused before the audio service is asked again. */
        private const val VOLUME_CACHE_MS = 500L

        /** v5.0: the screen-change fade and slide — 0.8 s, with the M light crossing it. */
        private const val MODE_FADE_MS = 800L

        /**
         * v4.19 auto play: the player is watched, not timed.
         *
         * One look a second, for at most 35 s from the moment the app was given to its pane — a
         * boot on this unit is different every drive, so there is no delay to pick. The watch ends
         * as soon as the app has raised a `MediaSession`: that is the moment it is really up, and
         * the only moment a play request cannot land in the middle of its start.
         */
        private const val AUTO_PLAY_POLL_MS = 1_000L
        private const val AUTO_PLAY_READY_TIMEOUT_MS = 35_000L

        /** v4.19: a request that the session has not answered gets this long before a second one. */
        private const val AUTO_PLAY_VERIFY_MS = 4_000L

        /** v4.19: two play requests per pane at most — a third is a player being made slower. */
        private const val MAX_AUTO_PLAY_PLAYS = 2

        /**
         * v4.19: how long a player that raises no session is given before its
         * `MediaBrowserService` is asked for a token, the least time between two such bindings, and
         * how many bindings one request may make (a binding is a service start in the player).
         */
        private const val AUTO_PLAY_BROWSE_AFTER_MS = 6_000L
        private const val AUTO_PLAY_BROWSE_RETRY_MS = 6_000L
        private const val MAX_AUTO_PLAY_BROWSES = 2

        /** v5.4 — how long after the screen is up the boot's music request is made. */
        private const val STARTUP_AUTO_PLAY_DELAY_MS = 1_500L

        /**
         * v5.25 — the moments the boot's music is asked for again while the player is still silent.
         *
         * The first lands after the 올인원 channel has been up for a few seconds ([MCU_START_DELAY_MS]
         * + the binding), the second well after it: a player whose process had to come up twice, or
         * a unit that took its time with the audio source, still ends the boot playing.
         */
        private val STARTUP_MUSIC_RETRIES = longArrayOf(10_000L, 15_000L)

        /**
         * v5.25 — how long after the screen is up the 올인원 channel is opened.
         *
         * Long enough that the boot's music request has gone out on a quiet unit, short enough that
         * the volume and the reverse are live before the driver leaves the drive.
         */
        private const val MCU_START_DELAY_MS = 5_000L

        /** v5.4 — PLAY keys one request may send, and how long the session it starts is awaited. */
        private const val MAX_AUTO_PLAY_KEYS = 1
        private const val AUTO_PLAY_KEY_WATCH_MS = 5_000L

        /**
         * v5.12 — the background wake: when its play request is looked at once more, and how long
         * the `MediaBrowserService` binding is held before it is dropped.
         *
         * The hold outlasts the verification so the second request is made while the connection is
         * still there; after it, the player's own foreground service owns playback and the
         * launcher keeps nothing bound in its process.
         */
        private const val WAKE_VERIFY_MS = 3_000L
        private const val WAKE_HOLD_MS = 8_000L

        /**
         * v5.13 — when the fallback media button is sent a second time after a refused or missing
         * `MediaBrowserService`. The player's process is still starting at the first broadcast, so
         * the second one is given a moment rather than being sent back to back.
         */
        private const val WAKE_RETRY_MS = 1_500L

        /**
         * v5.16 — how long after the 3 s check the wake's one summary line is written, so it carries
         * the state the check itself has just read rather than one from before it.
         */
        private const val WAKE_SUMMARY_DELAY_MS = 200L

        /** v5.12 — the two key events a fallback media-button broadcast carries. */
        private val MEDIA_BUTTON_ACTIONS = intArrayOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)

        /** v4.19: playback states that mean the player is already on its way (`PlaybackState`). */
        private val PLAYING_STATES = intArrayOf(
            PlaybackState.STATE_PLAYING,
            PlaybackState.STATE_BUFFERING,
            PlaybackState.STATE_CONNECTING,
            PlaybackState.STATE_FAST_FORWARDING,
            PlaybackState.STATE_REWINDING
        )

        /** v4.18: `AudioPlaybackConfiguration.PLAYER_STATE_STARTED`. */
        private const val PLAYER_STATE_STARTED = 2

        /** A picture intro stays about this long unless it is touched (v3.2). */
        private const val INTRO_IMAGE_MS = 2500L

        private val IMAGE_SUFFIXES = listOf(
            "jpg", "jpeg", "png", "webp", "bmp", "gif", "heic", "heif"
        )

        /** Gap between the dock and a floating window, for its border/shadow (v3.1). */
        private const val DOCK_GAP_DP = 8

        /** v4.0: height kept free below a free-form window so the pane handle stays reachable. */
        private const val OVERLAY_HANDLE_DP = 16

        /** A window smaller than this is not placed at all. */
        private const val MIN_PANE_DP = 48

        /** Gap between starting the two panes: one launch each, never in the same frame. */
        private const val PANE_GAP_MS = 350L

        /**
         * v4.17: the gap between the two panes of a cold start, in the virtual-display mode too.
         * The unit's CPU and storage cannot bring a navigation app and a player up together — the
         * player ended up with the system's ANR dialog (2026-12-01).
         */
        private const val COLD_START_PANE_GAP_MS = 600L
    }
}
