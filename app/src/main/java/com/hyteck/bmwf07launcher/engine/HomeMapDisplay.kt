package com.hyteck.bmwf07launcher.engine

import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.graphics.SurfaceTexture
import android.hardware.display.DisplayManager
import android.util.Log
import android.view.MotionEvent
import android.view.Surface
import android.view.TextureView
import com.hyteck.bmwf07launcher.shizuku.ShizukuBridge

/**
 * v5.0 — the live Naver Map behind the iDrive home screen.
 *
 * The home screen's map is not a picture: Naver Map (`com.nhn.android.nmap`) runs on a virtual
 * display of its own, exactly the way a pane of the split screen runs its app, and the display is
 * drawn into a `TextureView` that sits in the home layout's map rectangle (x 480…2560 on the
 * 2560×720 unit — the area the steering of 2026-12-04 reserved so that the car marker, the
 * turn-by-turn box at the map's top-left and the arrival bar at its bottom are never covered by
 * the QuickSelect cards, the top strip or the quick bar).
 *
 * ### The rules it keeps from the split engine
 *
 *  - The display is made by the same hosts ([SystemDisplayHost] on the platform-signed build,
 *    [ShizukuDisplayHost] when Shizuku runs the shell service, else [LocalDisplayHost]) with the
 *    same `TRUSTED | OWN_DISPLAY_GROUP` flag set, because another app's activity can only be
 *    started on a trusted display.
 *  - A **new surface means a new display**. This unit's SurfaceFlinger keeps a display on the
 *    Surface it was created with (v4.5 in [VirtualDisplayEngine]); re-pointing a live display at a
 *    new `Surface` draws nothing. So every attach/re-attach releases the old display
 *    (`setSurface(null)` first, v4.18 — a dead surface left attached is what made an app draw into
 *    a torn-down queue and ANR) and creates a fresh one on the new surface.
 *  - Nothing is done from inside a `TextureView` callback: the callback only schedules the work on
 *    the main looper, which is the same rule the engine follows for `SurfaceView`.
 *  - One instance only. The display is released when the home screen is left, because an app that
 *    ran on this display and the same app in a split pane would both speak (the user's "왜 네비
 *    소리가 두번씩 들리지?" of 2026-11-27). Coming back to the home screen starts the map again on
 *    the fresh display.
 */
class HomeMapDisplay(
    private val context: Context,
    private val texture: TextureView,
    /** Hands a touch received on the map rectangle to the app on the map's display. */
    private val touchSink: (Int, MotionEvent) -> Unit,
    /** State for the home screen's placeholder text (no map app, no privileged display, ready). */
    private val onState: (State, String) -> Unit,
    /** Called once after each new display has drawn its first frame. */
    private val onFirstFrame: () -> Unit
) {

    /**
     * v5.27 (2026-12-08) — the app this pane runs. The user picks it in the settings screen
     * ([com.hyteck.bmwf07launcher.SettingsActivity] → 홈 화면 내비게이션), so Naver Map, T map,
     * Kakao Navi or anything else installed can sit in the map rectangle. Changing it while the
     * home screen is up releases the old display and starts the new app on a fresh one.
     */
    var packageName: String = DEFAULT_PACKAGE
        set(value) {
            val next = value.ifBlank { DEFAULT_PACKAGE }
            if (field == next) return
            field = next
            // A live display belongs to the app that was started on it: drop it, so the next
            // start makes a new one for the new app.
            if (wanted) {
                releaseDisplay()
                val w = texture.width
                val h = texture.height
                if (w > 0 && h > 0) texture.post { if (wanted) attach(w, h) }
            }
        }

    /** The package the running display was started with, or null when there is none. */
    private var launchedPackage: String? = null

    enum class State { OFF, WAITING, LIVE, NO_APP, NO_DISPLAY }

    private val displayManager =
        context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager

    private var host: DisplayHost? = null
    private var displayId = -1
    private var output: Surface? = null
    private var wanted = false
    private var launchedAt = 0L
    private var relaunches = 0
    private var firstFrame = false

    private val listener = object : TextureView.SurfaceTextureListener {
        override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
            st.setDefaultBufferSize(width, height)
            texture.post { if (wanted) attach(width, height) }
        }

        override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) {
            st.setDefaultBufferSize(width, height)
            texture.post { if (wanted) rebuild(width, height) }
        }

        override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
            // The framework is about to let the SurfaceTexture go: detach and release the display
            // now, outside the callback, so nothing is left drawing into it.
            wanted = false
            texture.post { releaseDisplay() }
            return true
        }

        override fun onSurfaceTextureUpdated(st: SurfaceTexture) {
            if (firstFrame) return
            firstFrame = true
            onFirstFrame()
        }
    }

    /** Turns the map on. Safe to call on every return to the home screen. */
    fun start() {
        if (wanted) {
            ensureRunning()
            return
        }
        wanted = true
        // A new visit gets the full allowance of relaunches again (the counter used to be spent
        // for the whole run of the app, so the third return could no longer reopen a map the user
        // had closed).
        relaunches = 0
        texture.surfaceTextureListener = listener
        val st = texture.surfaceTexture
        if (st != null && texture.width > 0 && texture.height > 0) {
            st.setDefaultBufferSize(texture.width, texture.height)
            attach(texture.width, texture.height)
        } else {
            report(State.WAITING, "지도 연결 중")
        }
    }

    /** Turns the map off and gives its display back (leaving the home screen). */
    fun stop() {
        wanted = false
        texture.surfaceTextureListener = null
        releaseDisplay()
        report(State.OFF, "")
    }

    /**
     * If the user closed Naver Map, the display is still there but empty. Called when the home
     * screen comes back; a bounded number of relaunches keeps a refusing firmware from looping.
     */
    fun ensureRunning() {
        if (!wanted || displayId < 0) return
        if (TaskMover.holdsTask(displayId, packageName)) return
        if (relaunches >= MAX_RELAUNCH) return
        relaunches++
        launchApp(displayId)
    }

    fun release() {
        stop()
    }

    // ------------------------------------------------------------------ display

    private fun attach(width: Int, height: Int) {
        if (!wanted || width <= 0 || height <= 0) return
        if (context.packageManager.getLaunchIntentForPackage(packageName) == null) {
            report(State.NO_APP, "지도 앱이 설치되어 있지 않습니다")
            return
        }
        val made = hostOrNull() ?: run {
            report(State.NO_DISPLAY, "지도를 띄울 화면을 만들 수 없습니다")
            return
        }
        val surface = Surface(texture.surfaceTexture)
        launchedPackage = packageName
        val dpi = MAP_DPI
        val id = made.create("MN-MAP", width, height, dpi, surface)
        if (id < 0) {
            runCatching { surface.release() }
            report(State.NO_DISPLAY, "지도 화면 생성이 거부되었습니다")
            return
        }
        host = made
        displayId = id
        output = surface
        firstFrame = false
        texture.setOnTouchListener { _, event ->
            if (displayId < 0) return@setOnTouchListener false
            touchSink(displayId, mapEvent(event, width, height))
            true
        }
        report(State.WAITING, "지도 불러오는 중")
        launchApp(id)
    }

    private fun rebuild(width: Int, height: Int) {
        releaseDisplay()
        if (wanted) attach(width, height)
    }

    private fun releaseDisplay() {
        texture.setOnTouchListener(null)
        val id = displayId
        val made = host
        displayId = -1
        host = null
        launchedPackage = null
        if (id >= 0 && made != null) {
            // v4.18's order: the surface is detached before the display goes, so the app is not
            // left drawing into a queue that is being torn down.
            made.setSurface(id, null)
            made.release(id)
        }
        output?.let { surface ->
            runCatching { surface.release() }
        }
        output = null
        launchedAt = 0L
    }

    private fun hostOrNull(): DisplayHost? {
        val manager = displayManager ?: return null
        if (Privileges.canCreateTrustedDisplay(context)) return SystemDisplayHost(manager)
        ShizukuBridge.controlOrNull()?.let { return ShizukuDisplayHost(it) }
        // Nothing privileged: a display this process can make is the last option. The app may
        // refuse to be started on it; the state then says so instead of showing a dead rectangle.
        return LocalDisplayHost(manager)
    }

    private fun launchApp(id: Int) {
        if (id < 0) return
        val intent = context.packageManager.getLaunchIntentForPackage(packageName)
        if (intent == null) {
            report(State.NO_APP, "지도 앱이 설치되어 있지 않습니다")
            return
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val options = ActivityOptions.makeBasic()
        options.setLaunchDisplayId(id)
        launchedAt = android.os.SystemClock.elapsedRealtime()
        try {
            context.startActivity(intent, options.toBundle())
            report(State.LIVE, "")
        } catch (e: Exception) {
            Log.w(TAG, "naver map refused display $id", e)
            report(State.NO_DISPLAY, "지도를 이 화면에서 열 수 없습니다")
        }
    }

    /**
     * A touch on the texture, in the display's own pixels. The texture is sized to the display,
     * so this is normally a straight copy; the scale is kept for the pass where a resize has just
     * been applied to one and not yet to the other.
     */
    private fun mapEvent(event: MotionEvent, width: Int, height: Int): MotionEvent {
        val viewW = texture.width.toFloat()
        val viewH = texture.height.toFloat()
        if (viewW <= 0f || viewH <= 0f) return event
        val sx = width / viewW
        val sy = height / viewH
        if (sx == 1f && sy == 1f) return event
        val copy = MotionEvent.obtain(event)
        copy.transform(android.graphics.Matrix().apply { setScale(sx, sy) })
        return copy
    }

    private fun report(state: State, text: String) {
        if (state == lastState && text == lastText) return
        lastState = state
        lastText = text
        Log.i(TAG, "map $state $text")
        onState(state, text)
    }

    private var lastState: State = State.OFF
    private var lastText: String = ""

    companion object {
        private const val TAG = "MNMap"

        /**
         * v5.27 — the app the home screen's map runs when the user has not picked another one.
         * Kept as a constant so the NAVER MAP chip and the settings default name the same app.
         */
        const val DEFAULT_PACKAGE = "com.nhn.android.nmap"

        /** The olall-in-one's own navigation key still means Naver Map in older calls. */
        @Deprecated("use DEFAULT_PACKAGE", ReplaceWith("DEFAULT_PACKAGE"))
        const val PACKAGE = DEFAULT_PACKAGE

        /** Naver Map at 200 dpi reads like a navigation screen on the 1684×624 rectangle. */
        private const val MAP_DPI = 200

        /** How many times a return may start a map the user closed, so a refusal cannot loop. */
        private const val MAX_RELAUNCH = 2
    }
}
