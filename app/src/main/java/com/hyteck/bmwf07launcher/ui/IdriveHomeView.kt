package com.hyteck.bmwf07launcher.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.SystemClock
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.TextureView
import android.view.View
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import androidx.core.content.res.ResourcesCompat
import com.hyteck.bmwf07launcher.R
import com.hyteck.bmwf07launcher.media.NowPlaying
import com.hyteck.bmwf07launcher.navi.NaviTurnState
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * v5.0 — BMW iDrive 8.5 "zero layer" home (2026-12-04).
 *
 * Three layers in one `FrameLayout`, bottom to top:
 *
 *  1. the **live Naver Map** (`TextureView`, its virtual display is created at this rectangle);
 *  2. the **content layer** — the left scrim that fades the map out under the cards, the
 *     QuickSelect cards, the clock/GEAR/SPEED/RPM strip and the quick bar;
 *  3. the **mode rail** ([ModeRail]).
 *
 * ### Geometry (the user's final instruction of 2026-12-04)
 *
 *  - The map display is `x 480 … 2560`, **full height 720** (2080×720). Its centre — where Naver
 *    Map draws the car marker — is `x ≈ 1520`, so no card can ever cover the marker.
 *  - A scrim fades the map's left edge instead of cutting it: `x 0 … 480` is opaque `#FF0A0E16`,
 *    and `x 480 … 920` runs a horizontal gradient from `#FF0A0E16` to fully transparent, so the
 *    map melts away behind the cards rather than stopping at a hard line.
 *  - The cards keep their `x 124 … 872` column; the right half of the cards therefore sits over
 *    the map, which is what the scrim dissolves.
 *  - The top row is three cards on one line: the telemetry card, the turn-by-turn card
 *    (`x 900 … 1365`) and the clock / GEAR / SPEED / RPM card (`x 1480 … 2548`), all at
 *    `y 10 … 94`. Nothing is drawn as a full-width bar, so the map keeps its top edge.
 *  - The rail is 104 px wide (widened from 84 on 2026-12-04 so its labels read at a glance).
 *  - The telemetry card's top-right corner carries the genuine `///M` mark (`hud_m_only.png`,
 *    cropped out of `hud_top_bar.png`: the three stripes and the M letter, no roundel).
 *
 * ### Drawing
 *
 * Everything is painted in a 2560×720 design space scaled uniformly to the real view (letterboxed
 * on another aspect ratio), so the 2560×720 preview and the car screen are the same picture. A
 * missing OBD value draws `--`; a missing media session draws "재생 중인 앱 없음" rather than an
 * invented track.
 */
class IdriveHomeView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

    enum class Quick(val label: String, val key: String, val dot: Int) {
        NAVER("NAVER MAP", "nmap", 0xFF2ED9FF.toInt()),
        FLO("FLO", "flo", 0xFFB06BFF.toInt()),
        YOUTUBE("YOUTUBE", "youtube", 0xFFFF4D4D.toInt()),
        BIMMERLINK("BIMMERLINK", "bimmerlink", 0xFFFFB020.toInt()),
        DASHBOARD("CAR DASHBOARD", "dashboard", 0xFF35E08A.toInt())
    }

    companion object {
        const val DESIGN_W = 2560f
        const val DESIGN_H = 720f

        /** The rail: 104 design px wide (the user's 2026-12-04 request). */
        private const val RAIL_L = 8f
        private const val RAIL_T = 8f
        private const val RAIL_R = 112f
        private const val RAIL_B = 712f

        private const val COL_L = 124f
        private const val COL_R = 872f

        private const val CARD_A_T = 10f
        private const val CARD_A_B = 262f

        /**
         * v5.27 (2026-12-08) — the NOW PLAYING card takes the room the turn-by-turn card and the
         * GEAR / SPEED / RPM strip freed: 232 px tall instead of 186, a 180 px album cover, a
         * 44 px title and bigger transport buttons (the user's *"음악 정보 카드 확대"*).
         */
        private const val CARD_B_T = 274f
        private const val CARD_B_B = 594f
        private const val CARD_C_T = 606f
        private const val CARD_C_B = 710f

        /**
         * v5.27 — the clock alone, as a translucent pane on the map's top-right corner, so the map
         * shows faintly through it. The GEAR / SPEED / RPM card it used to share is gone.
         */
        private const val CLOCK_T = 24f
        /**
         * v5.28 revision (2026-12-08) — the clock steps 198 px left of the screen's edge.
         *
         * The user's photo with Naver Map running — *"시계도 조금 겹, 내비게이션이랑 겹치니까 살짝
         * 왼쪽으로 옮겨 줘"* — shows the map's own speed-limit badge (`0` / `50`, the rightmost
         * ~190 px) under this pane while it sat 24 px from the edge. 222 px of margin keeps the
         * pane's 328 px width and its centred clock, and leaves the badge alone.
         */
        private const val CLOCK_R = DESIGN_W - 222f
        private const val CLOCK_L = CLOCK_R - 328f
        private const val CLOCK_B = 104f
        private const val CLOCK_PAD = 26f

        /** The `///M` mark on the telemetry card's top-right corner. */
        private const val M_LOGO_W = 112f

        /**
         * v5.27 (2026-12-08) — the map is its own full-height rectangle, not a backdrop behind
         * the cards: it starts 20 px right of the information column (`x 892 … 2560`), the gap the
         * user asked for (*"왼쪽 정보창 오른쪽 끝에서 2~3mm 띄운"*).
         */
        const val MAP_L = 892f
        const val MAP_T = 0f
        const val MAP_W = DESIGN_W - MAP_L
        const val MAP_H = DESIGN_H

        /**
         * The AI orb: a 168 px box centred on (2452, 530) — the map's bottom-right corner, lifted
         * 88 px by the user's 2026-12-08 photo (*"이거 살짝 겹치니까 위로 올려줘"*) so its rim
         * (`y 446 … 614`) clears Naver Map's own bottom bar (`≡`) instead of touching it.
         */
        private const val ORB_SIZE = 168f
        private const val ORB_CX = 2452f
        private const val ORB_CY = 530f


        /** How many cards the entrance staggers (the turn card is not part of it). */
        private const val CARD_COUNT = 5

        // ---------------------------------------------------------------- v5.36
        // The turn panel that took the trip card's `DRIVE MODE` cell (2026-12-10). The geometry is
        // the approved picture (`downloads/BMW-MN-Launcher_Turn_Seq4_v3.png`): four chevrons each
        // side of a red hazard triangle, all on the trip card's own centre line, drawn without any
        // box or label around them.

        /** The hazard triangle's centre, and the two lines the whole panel sits between. */
        private const val TURN_CX = 744f
        private const val TURN_TOP = 641f
        private const val TURN_BOTTOM = 685f

        /** One chevron: its apex reaches [TURN_APEX_DX] px towards its arms, arms are that tall. */
        private const val TURN_APEX_DX = 15f

        /** Apex-to-apex across the four chevrons of one side. */
        private const val TURN_PITCH = 14f

        /** The innermost chevron's apex, measured from the triangle's centre. */
        private const val TURN_NEAR_APEX = 63f
        private const val TURN_STROKE = 6.6f

        /** The hazard triangle: 52 px wide at its base, 44 px tall. */
        private const val HAZ_HALF_W = 26f

        /**
         * One step of the sweep: innermost 1 → 2 → 3 → 4 outward, a short hold on all four, then
         * the dark gap that makes the panel read as blinking (the user's 2026-12-10 brief: *"약
         * 100~130ms 스텝으로 1→2→3→4 켜지고 잠깐 유지 후 리셋 반복"*).
         */
        const val TURN_STEP_MS = 130L
        const val TURN_HOLD_MS = 260L
        const val TURN_GAP_MS = 130L
        const val TURN_CYCLE_MS = TURN_STEP_MS * 3 + TURN_HOLD_MS + TURN_GAP_MS

        /**
         * How many of the four chevrons are lit at [phaseMs] into the cycle: 0 is the dark gap,
         * 1…4 the sweep. Pure, so the sequence can be tested without a screen — the picture is
         * only this number read four times.
         */
        fun turnLitCount(phaseMs: Long): Int {
            val t = ((phaseMs % TURN_CYCLE_MS) + TURN_CYCLE_MS) % TURN_CYCLE_MS
            return when {
                t < TURN_STEP_MS -> 1
                t < TURN_STEP_MS * 2 -> 2
                t < TURN_STEP_MS * 3 -> 3
                t < TURN_STEP_MS * 3 + TURN_HOLD_MS -> 4
                else -> 0
            }
        }

        /**
         * v5.37 — the moments a cycle's picture can change, ms from the signal coming on: the three
         * steps, the end of the hold, and the end of the dark gap (which is the next cycle's 0).
         */
        private val TURN_EDGES_MS = longArrayOf(
            TURN_STEP_MS,
            TURN_STEP_MS * 2,
            TURN_STEP_MS * 3,
            TURN_STEP_MS * 3 + TURN_HOLD_MS,
            TURN_CYCLE_MS
        )

        /**
         * v5.37 (2026-12-10) — how long the frame drawn at [phaseMs] may wait before the next one.
         *
         * v5.36 asked for a frame every 43 ms (`TURN_STEP_MS / 3`) whether or not anything had
         * moved, and the room's second reviewer caught it: [turnLitCount] only ever changes at the
         * edges above, so the two frames between them repainted the same chevrons. This returns the
         * distance to the next edge instead — one frame per step, five per 780 ms cycle instead of
         * eighteen — and a draw that lands a hair past an edge waits for the following one, so a
         * clock that reads slightly behind cannot turn into a burst of 1 ms frames.
         */
        fun turnNextFrameMs(phaseMs: Long): Long {
            val t = ((phaseMs % TURN_CYCLE_MS) + TURN_CYCLE_MS) % TURN_CYCLE_MS
            val next = TURN_EDGES_MS.firstOrNull { it > t } ?: TURN_CYCLE_MS
            return (next - t).coerceAtLeast(1L)
        }
    }

    /**
     * v5.36 — what the music card's volume cluster shows.
     *
     * [level] and [maxLevel] are the 올인원's own numbers when it has answered (`McuLiveState`: 28
     * and 30 on this unit), the android `STREAM_MUSIC` volume when it has not; [muted] turns the
     * speaker into the red crossed-out one.
     */
    data class VolumeInfo(
        val level: Int? = null,
        val maxLevel: Int? = null,
        val muted: Boolean = false
    )

    /** The rail the caller puts on top of this view (it is this view's child). */
    val rail = ModeRail(context)

    /** Where the live map's picture is drawn. The engine's display is created at this size. */
    val mapTexture = TextureView(context)

    /**
     * v5.27 — the "비엠아" AI orb. It is a child view of its own so its animation repaints 168 px
     * and not the whole home canvas (the v5.14 lesson: a per-frame full-screen redraw is what
     * cost the GPU).
     */
    val aiOrb = AiOrbView(context)

    private val content = ContentView(context)

    /**
     * v5.36 — one more frame while a turn signal is sweeping. v5.37 — one frame per step edge, so
     * this is what wakes the panel when the sweep is the only thing on screen that moves.
     */
    private val turnFrame = object : Runnable {
        override fun run() {
            turnFrameScheduled = false
            if (turnActive()) content.invalidate()
        }
    }

    var onRailPick: ((ModeRail.Item) -> Unit)? = null
    var onQuickLaunch: ((Quick) -> Unit)? = null
    var onDriveMode: (() -> Unit)? = null
    var onMediaToggle: (() -> Unit)? = null
    var onMediaNext: (() -> Unit)? = null
    var onMediaPrevious: (() -> Unit)? = null
    var onOpenPlayer: (() -> Unit)? = null

    /**
     * v5.36 — the three new music-card controls: one step down, the mute toggle, one step up. The
     * caller does the audio work (`AudioManager` on `STREAM_MUSIC`); this screen only reports the
     * touch, exactly as the transport buttons do.
     */
    var onVolumeDown: (() -> Unit)? = null
    var onVolumeMute: (() -> Unit)? = null
    var onVolumeUp: (() -> Unit)? = null

    /**
     * v5.28 — the AI was called (the orb itself, or the telemetry card). The caller can log it; the
     * microphone and the answer are the next step of `BMW-MN-Launcher_AI_설계안.md`.
     */
    var onAiInvoke: ((AiOrbView.State) -> Unit)? = null

    /**
     * v5.29 — the real call: the launcher starts a turn (microphone → Gemini → TTS). Set, both the
     * orb and the telemetry card report through here and the turn itself moves the orb's state; the
     * v5.28 state cycle stays as the fallback when nothing is attached (the preview, the hand test).
     */
    var onAiTap: (() -> Unit)? = null

    /**
     * v5.35 (2026-12-10) — the assistant's master switch ([Settings.aiEnabled]).
     *
     * Off means the home screen does not offer the assistant at all: the orb is `GONE` (so it is
     * neither drawn nor touchable, and the map underneath gets those pixels) and the telemetry card
     * is a card again instead of a call button. The switch itself lives in the settings screen; this
     * screen only obeys it.
     */
    private var aiEnabled = true

    // ------------------------------------------------------------------ state

    private var reading: HudReading = HudReading()
    private var clockMain: String = ""
    private var nowPlaying: NowPlaying.Snapshot? = null
    private var navi: NaviTurnState = NaviTurnState()
    private var mapLive = false
    private var mapNote = "지도 연결 중"

    /** v5.36 — the volume cluster's values (the caller reads them from the unit / AudioManager). */
    private var volume = VolumeInfo()

    /**
     * v5.36 — the indicator's sweep. [turnKey] is the trio the panel is drawn from; whenever it
     * changes to an active one the sweep starts again from the innermost chevron.
     */
    private var turnKey = Triple(false, false, false)
    private var turnStart = 0L
    private var turnFrameScheduled = false

    /**
     * The clock the sweep and the previews read. The car's own `elapsedRealtime` unless a caller
     * (the preview renderer) pins it, so a still picture is reproducible.
     */
    var nowMs: () -> Long = { SystemClock.elapsedRealtime() }

    /**
     * v5.0 entrance: 0 while the screen slides in, 1 once it has arrived. The cards are drawn
     * offset by their own share of it (see [staggered]), so they come in one after another.
     * It starts at 1 so a static draw — the preview renderer — shows the settled screen.
     */
    private var entrance = 1f
    private var entranceAnim: ValueAnimator? = null

    private var scale = 1f
    private var offX = 0f
    private var offY = 0f

    private val orbitron: Typeface =
        ResourcesCompat.getFont(context, R.font.orbitron) ?: Typeface.SANS_SERIF
    private val orbitronBold: Typeface = Typeface.create(orbitron, Typeface.BOLD)
    private val dseg: Typeface =
        ResourcesCompat.getFont(context, R.font.dseg7_modern_bold_italic) ?: orbitron

    /**
     * The genuine `///M` mark — the three stripes and the M letter, cropped out of
     * `hud_top_bar.png` with only the black background made transparent (the roundel and the
     * `BMW Motorsport` line are left out, as the user asked on 2026-12-04).
     */
    private val mLogo: Bitmap? by lazy {
        BitmapFactory.decodeResource(resources, R.drawable.hud_m_only)
    }

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    /**
     * All text takes the sport lean the user asked for on 2026-12-04 (`textSkewX`); the DSEG7
     * digits are italic already, so [drawDigits] and its siblings set them back upright for their
     * own run and restore the lean afterwards.
     */
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        isSubpixelText = true
        textSkewX = F1.SKEW
    }
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val box = RectF()
    private val clip = Path()

    init {
        setWillNotDraw(false)
        setBackgroundColor(0xFF0A0E16.toInt())
        addView(mapTexture, LayoutParams(0, 0))
        addView(content, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(aiOrb, LayoutParams(0, 0))
        rail.onPick = { item -> onRailPick?.invoke(item) }
        addView(rail, LayoutParams(0, 0))
        mapTexture.alpha = 0f
    }

    /** The whole drawing of the content layer; the map and the rail are children of their own. */
    private inner class ContentView(context: Context) : View(context) {
        init {
            setWillNotDraw(false)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            // v5.26 — the home layer stays attached (and keeps painting) even while the settings
            // screen is in front of it, so a throw in here went down on whatever screen the driver
            // was using. A skipped frame and one log line are the cost of never crashing here.
            try {
                drawContent(canvas)
                // v5.36 — the turn panel is the only thing here that moves on its own: while a
                // signal is on it asks for the next frame, and the moment both turn off the
                // screen goes back to being painted only when a value changes.
                // v5.37 — that next frame is the coming step, not a fixed 43 ms tick (the music
                // progress and every other animation keep their own reasons to repaint; this loop
                // only adds the frame the sweep itself needs).
                if (turnActive() && !turnFrameScheduled) {
                    turnFrameScheduled = true
                    postDelayed(turnFrame, turnNextFrameMs(turnPhaseMs()))
                }
            } catch (t: Throwable) {
                reportDrawFailure(t)
            }
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            // v5.28 — a touch runs the caller's own code (`onOpenPlayer`, `onDriveMode`, …) which
            // starts activities and players; v5.27 gave that path the map's fall-through as well.
            // Whatever it does, a finger must not be able to end the process from here.
            try {
                return routeTouch(event)
            } catch (t: Throwable) {
                reportTouchFailure(t)
                return true
            }
        }

        private fun routeTouch(event: MotionEvent): Boolean {
            val x = (event.x - offX) / scale
            val y = (event.y - offY) / scale
            // v5.27 — the map is its own pane now, so a touch that does not start on one of the
            // three cards belongs to the navigation app under it. Returning false from ACTION_DOWN
            // is what lets the event fall through this full-screen layer to `mapTexture`, whose
            // own listener hands it to the virtual display. Before v5.27 this layer swallowed the
            // down event whole, and the map could not be panned, zoomed or tapped at all.
            if (event.actionMasked == MotionEvent.ACTION_DOWN) return onCard(x, y)
            return contentTouch(event)
        }
    }

    /** One line per failure kind, so a repeating touch fault does not flood the log. */
    private val touchFailures = HashSet<String>()

    private fun reportTouchFailure(error: Throwable) {
        if (!touchFailures.add(error.javaClass.simpleName)) return
        android.util.Log.w("MNHome", "home touch failed", error)
        com.hyteck.bmwf07launcher.obd.ObdLog.add(
            "홈 화면 터치 처리 실패 (${error.javaClass.simpleName}: ${error.message ?: ""})".take(200)
        )
    }

    fun setReading(next: HudReading) {
        if (reading == next) return
        reading = next
        // v5.36 — a signal that has just come on starts its sweep at the innermost chevron;
        // a signal that was already on keeps its place in the blink.
        val key = Triple(next.turnLeft, next.turnRight, next.hazard)
        if (key != turnKey) {
            if (key.first || key.second || key.third) turnStart = nowMs()
            turnKey = key
        }
        content.invalidate()
    }

    /** v5.36 — the music card's volume cluster: the unit's values when it has them. */
    fun setVolume(next: VolumeInfo) {
        if (volume == next) return
        volume = next
        content.invalidate()
    }

    /** Is any indicator on? While it is, the panel asks for its own next frame. */
    private fun turnActive(): Boolean = turnKey.first || turnKey.second || turnKey.third

    /** How far into the blink this frame is, ms since the signal came on. */
    private fun turnPhaseMs(): Long = nowMs() - turnStart

    fun setClock(main: String) {
        if (clockMain == main) return
        clockMain = main
        content.invalidate()
    }

    /** One line per exception kind, so a repeating draw fault does not flood the log. */
    private val drawFailures = HashSet<String>()

    private fun reportDrawFailure(error: Throwable) {
        if (!drawFailures.add(error.javaClass.simpleName)) return
        android.util.Log.w("MNHome", "home draw failed", error)
        com.hyteck.bmwf07launcher.obd.ObdLog.add(
            "홈 화면 그리기 실패 (${error.javaClass.simpleName}: ${error.message ?: ""})".take(200)
        )
    }

    fun setNowPlaying(snapshot: NowPlaying.Snapshot?) {
        nowPlaying = snapshot
        content.invalidate()
    }

    /**
     * v5.27 (2026-12-08) — the turn-by-turn card is gone from the home screen (the user's
     * *"상단 턴바이턴 카드 제거"*), so the state is kept for later use and nothing is drawn for it.
     * The navigation notification itself is still parsed; the full-screen map and the cluster are
     * unaffected.
     */
    fun setNaviState(state: NaviTurnState) {
        navi = state
    }

    /** True once the map app has drawn its first frame; until then the drawn fallback shows. */
    fun setMapLive(live: Boolean) {
        if (mapLive == live) return
        mapLive = live
        mapTexture.animate().alpha(if (live) 1f else 0f).setDuration(220L).start()
        content.invalidate()
    }

    /**
     * v5.27 revision: the map pane no longer prints a state line — the user asked for the map
     * alone. The engine's reports are still accepted (and logged by it) so nothing else changes.
     */
    fun setMapNote(note: String) {
        mapNote = note
    }

    fun setRailSelected(item: ModeRail.Item?) {
        rail.selected = item
    }

    /**
     * The one-second light countdown only runs while this screen is the one being shown: the home
     * layer stays attached (hidden) behind the split screen and the cluster, and a tick left
     * running there would wake the CPU every second for a picture nobody sees.
     */
    override fun onDetachedFromWindow() {
        entranceAnim?.cancel()
        entranceAnim = null
        content.removeCallbacks(turnFrame)
        turnFrameScheduled = false
        super.onDetachedFromWindow()
    }

    // ------------------------------------------------------------- measure/layout

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        setMeasuredDimension(w, h)
        val s = min(w / DESIGN_W, h / DESIGN_H)
        scale = s
        offX = (w - DESIGN_W * s) / 2f
        offY = (h - DESIGN_H * s) / 2f

        val railW = ((RAIL_R - RAIL_L) * s).roundToInt().coerceAtLeast(1)
        val railH = ((RAIL_B - RAIL_T) * s).roundToInt().coerceAtLeast(1)
        rail.measure(
            MeasureSpec.makeMeasureSpec(railW, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(railH, MeasureSpec.EXACTLY)
        )
        val mapW = (MAP_W * s).roundToInt().coerceAtLeast(1)
        val mapH = (MAP_H * s).roundToInt().coerceAtLeast(1)
        mapTexture.measure(
            MeasureSpec.makeMeasureSpec(mapW, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(mapH, MeasureSpec.EXACTLY)
        )
        val orbSize = (ORB_SIZE * s).roundToInt().coerceAtLeast(1)
        aiOrb.measure(
            MeasureSpec.makeMeasureSpec(orbSize, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(orbSize, MeasureSpec.EXACTLY)
        )
        content.measure(
            MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY)
        )
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        val s = scale
        rail.layout(
            (offX + RAIL_L * s).roundToInt(),
            (offY + RAIL_T * s).roundToInt(),
            (offX + RAIL_R * s).roundToInt(),
            (offY + RAIL_B * s).roundToInt()
        )
        mapTexture.layout(
            (offX + MAP_L * s).roundToInt(),
            (offY + MAP_T * s).roundToInt(),
            (offX + DESIGN_W * s).roundToInt(),
            (offY + (MAP_T + MAP_H) * s).roundToInt()
        )
        aiOrb.layout(
            (offX + (ORB_CX - ORB_SIZE / 2f) * s).roundToInt(),
            (offY + (ORB_CY - ORB_SIZE / 2f) * s).roundToInt(),
            (offX + (ORB_CX + ORB_SIZE / 2f) * s).roundToInt(),
            (offY + (ORB_CY + ORB_SIZE / 2f) * s).roundToInt()
        )
        content.layout(0, 0, right - left, bottom - top)
    }

    // ------------------------------------------------------------------ drawing

    private fun drawContent(canvas: Canvas) {
        if (width < 8 || height < 8) return
        canvas.save()
        canvas.translate(offX, offY)
        canvas.scale(scale, scale)

        // v5.1 fix (2026-12-04): this rectangle used to be painted over the whole 2560 px row on
        // every frame, so once `mapLive` became true the drawn fallback left but the opaque
        // `#FF0A0E16` stayed — and the live Naver Map underneath the content layer was covered by
        // it, which is exactly the black right half the user photographed in the car. The opaque
        // base now belongs to the fallback alone: with a live map the content layer paints only
        // the scrim (solid to x 480, a fade to transparent by x 920), and everything right of it
        // is transparent, so the map shows through.
        fill.shader = null
        if (!mapLive) {
            fill.color = BG
            canvas.drawRect(0f, 0f, DESIGN_W, MAP_T + MAP_H, fill)
            drawMapFallback(canvas)
        }
        drawScrim(canvas)
        drawMapEdge(canvas)
        staggered(canvas, 0) { drawClock(canvas) }
        staggered(canvas, 1) { drawTelemetryCard(canvas) }
        staggered(canvas, 2) { drawMediaCard(canvas) }
        staggered(canvas, 3) { drawTripCard(canvas) }

        canvas.restore()
    }

    /**
     * v5.27 — the information column's own dark ground. It ends where the map begins, so the map
     * is an independent rectangle with a clear 20 px gap instead of a picture dissolving under the
     * cards (the user's 2026-12-08 layout).
     */
    private fun drawScrim(canvas: Canvas) {
        fill.shader = null
        fill.color = SCRIM
        canvas.drawRect(0f, 0f, MAP_L, DESIGN_H, fill)
    }

    /** The map panel's rim: one faint line on the gap side, so the rectangle reads as its own pane. */
    private fun drawMapEdge(canvas: Canvas) {
        fill.shader = null
        fill.color = 0x1FFFFFFF
        canvas.drawRect(MAP_L, 0f, MAP_L + 1.5f, DESIGN_H, fill)
        fill.color = 0x1AFFFFFF
        canvas.drawRect(MAP_L, 0f, DESIGN_W, 1.5f, fill)
    }

    /**
     * The dark 3D map the screen shows before (or instead of) Naver Map: a grid running to a
     * vanishing point, a lit route and the car marker — the picture of the concept, not a spinner,
     * so the home screen is never a black hole while the app starts.
     */
    private fun drawMapFallback(canvas: Canvas) {
        canvas.save()
        canvas.clipRect(MAP_L, MAP_T, DESIGN_W, MAP_T + MAP_H)
        fill.shader = LinearGradient(
            0f, 0f, DESIGN_W, DESIGN_H,
            0xFF0B1219.toInt(), 0xFF05070B.toInt(), Shader.TileMode.CLAMP
        )
        canvas.drawRect(MAP_L, MAP_T, DESIGN_W, MAP_T + MAP_H, fill)
        fill.shader = null

        val vanishX = 1520f
        val vanishY = 250f
        stroke.color = 0x14FFFFFF
        stroke.strokeWidth = 1f
        for (i in -6..14) {
            canvas.drawLine(vanishX, vanishY, MAP_L + i * 200f, DESIGN_H + 40f, stroke)
        }
        for (i in 0..7) {
            val y = vanishY + (DESIGN_H - vanishY) * (i / 7f) * (i / 7f)
            canvas.drawLine(MAP_L, y, DESIGN_W, y, stroke)
        }
        fill.color = 0x0EFFFFFF
        for (block in BLOCKS) {
            canvas.drawRoundRect(
                MAP_L + block[0], block[1], MAP_L + block[2], block[3], 14f, 14f, fill
            )
        }

        path.reset()
        path.moveTo(1700f, DESIGN_H)
        path.cubicTo(1660f, 600f, 1900f, 470f, 1960f, 360f)
        path.cubicTo(2000f, 270f, 1900f, 190f, 1980f, 0f)
        stroke.color = 0x2A2ED9FF
        stroke.strokeWidth = 34f
        canvas.drawPath(path, stroke)
        stroke.color = 0x552ED9FF
        stroke.strokeWidth = 16f
        canvas.drawPath(path, stroke)
        stroke.color = 0xFF9BE9FF.toInt()
        stroke.strokeWidth = 5f
        canvas.drawPath(path, stroke)

        canvas.save()
        canvas.translate(1700f, 580f)
        fill.color = 0x332ED9FF
        canvas.drawCircle(0f, 0f, 46f, fill)
        fill.color = 0xFFEAF7FF.toInt()
        path.reset()
        path.moveTo(0f, -26f)
        path.lineTo(17f, 20f)
        path.lineTo(0f, 10f)
        path.lineTo(-17f, 20f)
        path.close()
        canvas.drawPath(path, fill)
        canvas.restore()

        // v5.27 revision (2026-12-08) — no `NAVER MAP` label and no state line on the map: the
        // pane is the chosen navigation app's own picture, whoever it is (the user's *"네비 앱
        // 선택 기능도 추가됐으니 어떤 내비 앱이든 깔끔하게 지도만"*).
        canvas.restore()
    }

    /**
     * v5.0 — one card of the entrance: it starts a little lower and a touch transparent, and is
     * brought to its place by [playEntrance]'s 340 ms run (the user's M-feel request of
     * 2026-12-04). [index] staggers the cards left-to-right and top-to-bottom.
     */
    private inline fun staggered(canvas: Canvas, index: Int, draw: () -> Unit) {
        val p = (entrance * (CARD_COUNT + 1.5f) - index).coerceIn(0f, 1f)
        if (p <= 0.001f) return
        canvas.save()
        canvas.translate((1f - p) * 34f, 0f)
        draw()
        canvas.restore()
    }

    /** Runs the staggered card entrance once (on arriving at the home screen). */
    fun playEntrance() {
        entranceAnim?.cancel()
        entrance = 0f
        content.invalidate()
        entranceAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 340L
            interpolator = PathInterpolator(0.22f, 1f, 0.36f, 1f)
            addUpdateListener {
                entrance = it.animatedValue as Float
                content.invalidate()
            }
            start()
        }
    }

    // ------------------------------------------------------------ public cards

    private fun drawTelemetryCard(canvas: Canvas) {
        glassCard(canvas, COL_L, CARD_A_T, COL_R, CARD_A_B)

        text.typeface = orbitronBold
        text.textSize = 27f
        text.letterSpacing = 0.02f
        text.textAlign = Paint.Align.LEFT
        text.color = INK
        canvas.drawText("BMW 530d xDrive  |  F07", COL_L + 22f, CARD_A_T + 44f, text)

        text.typeface = orbitronBold
        text.textSize = 12.5f
        text.letterSpacing = 0.14f
        text.color = MUTED
        val subtitle = if (reading.hasObdData) {
            "LIVE OBD TELEMETRY  /  VLINKER BM+ CONNECTED"
        } else {
            "LIVE OBD TELEMETRY  /  VLINKER BM+ 대기 중"
        }
        canvas.drawText(subtitle, COL_L + 22f, CARD_A_T + 68f, text)
        // v5.26 — the `VOL 28/30` line v5.24 put under the mark is gone: the user asked for the mark
        // alone again (2026-12-08, *"저 엠마크 아래 볼륨은 언제부터 들어간거야.. 원래대로 마크만
        // 보이게 해"*). The unit's values are still read and still on the settings screen's live line
        // and in the cluster's own places; the card's top-right corner belongs to the `///M` again.
        drawMLogo(canvas, COL_R - 18f, CARD_A_T + 18f)

        val cells = listOf(
            Cell("COOLANT", reading.coolant?.toString(), "°C", VALUE_COOLANT),
            Cell("ENG OIL", reading.oil?.toString(), "°C", VALUE_OIL),
            Cell("ATF", reading.atf?.toString(), "°C", VALUE_ATF),
            Cell("BOOST", reading.boostBar?.let { "%.1f".format(it) }, "bar", VALUE_BOOST),
            Cell("DPF SOOT", reading.dpfGrams?.toString(), "g", VALUE_DPF),
            Cell("BATTERY", reading.battery?.let { "%.1f".format(it) }, "V", INK)
        )
        val left = COL_L + 18f
        val cellW = 229f
        val gap = 12f
        val top = CARD_A_T + 80f
        for ((index, cell) in cells.withIndex()) {
            val col = index % 3
            val row = index / 3
            val x = left + col * (cellW + gap)
            val y = top + row * 78f
            drawCell(canvas, x, y, x + cellW, y + 70f, cell)
        }
    }

    /**
     * v5.24 drew the 올인원's `VOL 28/30 · TURN L · DOOR` line right here; **v5.26 removed it**.
     *
     * The user's report of 2026-12-08 — *"저 엠마크 아래 볼륨은 언제부터 들어간거야.. 원래대로 마크만
     * 보이게 해"* — is about exactly this corner: the line sat on the telemetry card's subtitle row,
     * directly under the `///M` mark, and the mark no longer read as the mark. The card is the v5.23
     * one again: the subtitle, the six cells and the `///M` alone. Nothing else on any screen moves
     * — the volume is still on the settings screen's live line, the OBD log and the cluster.
     */
    private fun drawCell(canvas: Canvas, l: Float, t: Float, r: Float, b: Float, cell: Cell) {
        box.set(l, t, r, b)
        fill.shader = null
        fill.color = CELL_FILL
        canvas.drawRoundRect(box, 10f, 10f, fill)
        stroke.color = CELL_EDGE
        stroke.strokeWidth = 1f
        canvas.drawRoundRect(box, 10f, 10f, stroke)

        text.typeface = orbitronBold
        text.textSize = 12f
        text.letterSpacing = 0.10f
        text.textSkewX = F1.SKEW
        text.textAlign = Paint.Align.LEFT
        text.color = MUTED
        canvas.drawText(cell.label, l + 14f, t + 24f, text)

        // v5.0 fix (2026-12-04): no DSEG7 here. A reading is a number with a unit, and DSEG7 has
        // no `°`, `V`, `g` or `bar` — it drew `92°C / 6g / 14.2V` as `92°c / 6G / 14.2U`, and its
        // `.` has no advance at all, so `1.2` came out as `12`. Numbers and units are Orbitron;
        // the seven-segment face is kept for SPEED and RPM alone.
        val hasValue = cell.value != null
        text.typeface = orbitronBold
        text.textSize = if (hasValue) 32f else 24f
        text.textSkewX = F1.SKEW
        text.letterSpacing = 0f
        text.color = if (hasValue) cell.color else DIM
        val shown = cell.value ?: "--"
        canvas.drawText(shown, l + 14f, t + 60f, text)
        val numberWidth = text.measureText(shown)

        text.textSize = 13f
        text.color = if (hasValue) UNIT else DIM
        canvas.drawText(cell.unit, l + 19f + numberWidth, t + 58f, text)
    }

    /**
     * v5.27 — the NOW PLAYING card, enlarged into the room the smaller top row freed: a 180 px
     * cover, a 44 px title, a 21 px artist line, a wider track and 52 px transport buttons.
     */
    private fun drawMediaCard(canvas: Canvas) {
        glassCard(canvas, COL_L, CARD_B_T, COL_R, CARD_B_B)
        val snapshot = nowPlaying
        val artLeft = COL_L + 18f
        val artTop = CARD_B_T + 24f
        val artSize = 240f
        drawArt(canvas, artLeft, artTop, artSize, snapshot?.art)

        val x = artLeft + artSize + 28f
        val hasSession = snapshot?.hasSession == true
        text.typeface = orbitronBold
        text.textSize = 13f
        text.letterSpacing = 0.14f
        text.textAlign = Paint.Align.LEFT
        text.color = if (hasSession) ACCENT else MUTED
        canvas.drawText(
            if (hasSession) "${snapshot?.app?.uppercase() ?: "MEDIA"}  /  NOW PLAYING"
            else "MEDIA  /  NOW PLAYING",
            x, CARD_B_T + 50f, text
        )

        text.typeface = orbitronBold
        text.textSize = 46f
        text.letterSpacing = 0f
        text.color = INK
        val title = if (hasSession) {
            ellipsize(snapshot?.title?.ifBlank { "-" } ?: "-", COL_R - x - 22f, text)
        } else {
            "재생 중인 앱 없음"
        }
        canvas.drawText(title, x, CARD_B_T + 116f, text)

        text.typeface = orbitronBold
        text.textSize = 22f
        text.color = MUTED
        val artist = if (hasSession) {
            ellipsize(snapshot?.artist?.ifBlank { "—" } ?: "—", COL_R - x - 22f, text)
        } else {
            "음악을 재생하면 앨범아트와 곡 정보가 나옵니다"
        }
        canvas.drawText(artist, x, CARD_B_T + 156f, text)

        val trackLeft = x
        val trackRight = COL_R - 22f
        val trackY = CARD_B_T + 192f
        fill.shader = null
        fill.color = TRACK
        canvas.drawRoundRect(trackLeft, trackY - 2f, trackRight, trackY + 2f, 2f, 2f, fill)
        val duration = snapshot?.durationMs ?: 0L
        val progress = if (hasSession && duration > 0L) {
            ((snapshot?.positionMs ?: 0L).toFloat() / duration).coerceIn(0f, 1f)
        } else {
            0f
        }
        if (progress > 0f) {
            fill.color = ACCENT
            canvas.drawRoundRect(
                trackLeft, trackY - 2f,
                trackLeft + (trackRight - trackLeft) * progress, trackY + 2f,
                2f, 2f, fill
            )
            canvas.drawCircle(trackLeft + (trackRight - trackLeft) * progress, trackY, 7f, fill)
        }

        val buttonY = CARD_B_T + 250f
        drawTransport(canvas, x + 34f, buttonY, 0, 28f)
        drawTransport(canvas, x + 124f, buttonY, 1, 28f)
        drawTransport(canvas, x + 214f, buttonY, 2, 28f)
        drawVolumeCluster(canvas)
    }

    private fun drawArt(canvas: Canvas, l: Float, t: Float, size: Float, art: Bitmap?) {
        box.set(l, t, l + size, t + size)
        clip.reset()
        clip.addRoundRect(box, 14f, 14f, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(clip)
        if (art != null) {
            canvas.drawBitmap(art, null, box, bitmapPaint)
        } else {
            fill.shader = LinearGradient(
                l, t, l + size, t + size,
                0xFF3A2A6E.toInt(), 0xFF1D2A54.toInt(), Shader.TileMode.CLAMP
            )
            canvas.drawRect(box, fill)
            fill.shader = null
            stroke.color = 0x55FFFFFF
            stroke.strokeWidth = 3f
            canvas.drawCircle(l + size / 2f, t + size / 2f, size * 0.30f, stroke)
            stroke.color = 0x22FFFFFF
            stroke.strokeWidth = 1.5f
            canvas.drawCircle(l + size / 2f, t + size / 2f, size * 0.21f, stroke)
            fill.color = 0xFF5A4AA0.toInt()
            canvas.drawCircle(l + size / 2f, t + size / 2f, size * 0.075f, fill)
        }
        canvas.restore()
    }

    /** `which`: 0 previous, 1 play/pause, 2 next. [radius] is the button's own circle. */
    private fun drawTransport(canvas: Canvas, cx: Float, cy: Float, which: Int, radius: Float = 22f) {
        val playing = nowPlaying?.playing == true
        if (radius != 22f) {
            val k = radius / 22f
            canvas.save()
            canvas.translate(cx, cy)
            canvas.scale(k, k)
            canvas.translate(-cx, -cy)
        }
        fill.shader = null
        fill.color = 0x1FFFFFFF
        canvas.drawCircle(cx, cy, 22f, fill)
        stroke.color = 0xFFCBD5E0.toInt()
        stroke.strokeWidth = 2.6f
        if (which == 1) {
            fill.color = 0xFFE8EEF5.toInt()
            if (playing) {
                canvas.drawRect(cx - 7f, cy - 9f, cx - 2f, cy + 9f, fill)
                canvas.drawRect(cx + 2f, cy - 9f, cx + 7f, cy + 9f, fill)
            } else {
                path.reset()
                path.moveTo(cx - 6f, cy - 10f)
                path.lineTo(cx + 9f, cy)
                path.lineTo(cx - 6f, cy + 10f)
                path.close()
                canvas.drawPath(path, fill)
            }
        } else {
            val dir = if (which == 0) -1f else 1f
            for (i in 0 until 2) {
                val off = (-6f + i * 7f) * dir
                path.reset()
                path.moveTo(cx + off - 2f * dir, cy - 7f)
                path.lineTo(cx + off + 4f * dir, cy)
                path.lineTo(cx + off - 2f * dir, cy + 7f)
                canvas.drawPath(path, stroke)
            }
        }
        if (radius != 22f) canvas.restore()
    }

    /**
     * v5.36 (2026-12-10) — the bottom card: economy, fuel and — where `DRIVE MODE` used to be —
     * the car's own indicators.
     *
     * The `DRIVE MODE` label and its `SPORT`/`COMFORT` word are gone, and so is the separator that
     * fenced the cell off (the user's brief: *"기존 DRIVE MODE (SPORT) 라벨 및 네모 테두리 박스를
     * 제거하고, 그 빈 자리에 테두리 없이 4칸 동일 크기 쉐브론 화살표"*). The sport cluster is still
     * one tap away on the rail's `CAR`.
     */
    private fun drawTripCard(canvas: Canvas) {
        glassCard(canvas, COL_L, CARD_C_T, COL_R, CARD_C_B)
        separator(canvas, 373f, CARD_C_T + 12f, CARD_C_T + 92f)

        label(canvas, "ECON", COL_L + 22f, CARD_C_T + 28f)
        val econ = reading.econKmL?.let { "%.1f".format(it) }
        drawValue(canvas, econ, COL_L + 22f, CARD_C_T + 78f, 34f)
        unit(canvas, "km/L", COL_L + 22f + digitsWidth(econ, 34f) + 8f, CARD_C_T + 76f)

        label(canvas, "FUEL LEVEL", 395f, CARD_C_T + 28f)
        val fuel = reading.fuelPct?.toString()
        drawValue(canvas, fuel, 395f, CARD_C_T + 78f, 34f)
        unit(canvas, "%", 395f + digitsWidth(fuel, 34f) + 8f, CARD_C_T + 76f)

        drawTurnPanel(canvas)
    }

    /**
     * v5.36 — the four chevrons each side and the hazard triangle between them, from
     * `HudReading.turnLeft` / `turnRight` / `hazard`.
     *
     * Off means the dark state, not an empty place: a dim slate chevron and a dim maroon triangle
     * sit there exactly where the lit ones are, so the panel has the same shape whether the car is
     * indicating or not. The lit side sweeps from its innermost chevron outward — the way a BMW's
     * sequential indicator runs — and the hazard lights both sides and blinks the triangle.
     */
    private fun drawTurnPanel(canvas: Canvas) {
        val lit = turnLitCount(turnPhaseMs())
        val hazard = turnKey.third
        val leftOn = turnKey.first || hazard
        val rightOn = turnKey.second || hazard
        val mid = (TURN_TOP + TURN_BOTTOM) / 2f

        stroke.style = Paint.Style.STROKE
        stroke.strokeJoin = Paint.Join.ROUND
        stroke.strokeCap = Paint.Cap.BUTT
        stroke.strokeWidth = TURN_STROKE
        for (i in 0 until 4) {
            val offset = TURN_NEAR_APEX + i * TURN_PITCH
            // Left side: apex left of the triangle, arms reaching back towards it.
            stroke.color = if (leftOn && lit > i) TURN_LIT else TURN_DIM
            chevron(canvas, TURN_CX - offset, mid, -1f)
            // Right side: the same chevron mirrored.
            stroke.color = if (rightOn && lit > i) TURN_LIT else TURN_DIM
            chevron(canvas, TURN_CX + offset, mid, 1f)
        }
        stroke.style = Paint.Style.FILL
        stroke.strokeJoin = Paint.Join.MITER

        val on = hazard && lit > 0
        drawHazard(canvas, TURN_CX, TURN_TOP, TURN_BOTTOM, if (on) HAZ_LIT else HAZ_DIM)
    }

    /** One `«` (`dir` -1) or `»` (`dir` +1) with its apex on ([ax], [mid]). */
    private fun chevron(canvas: Canvas, ax: Float, mid: Float, dir: Float) {
        path.reset()
        path.moveTo(ax - dir * TURN_APEX_DX, TURN_TOP)
        path.lineTo(ax, mid)
        path.lineTo(ax - dir * TURN_APEX_DX, TURN_BOTTOM)
        canvas.drawPath(path, stroke)
    }

    /**
     * The hazard triangle, with the driver's `!` cut out of it in the card's own dark tone.
     *
     * The exclamation is drawn in the card's background rather than in another colour because that
     * is what the approved picture shows: a red triangle with the mark punched through it.
     */
    private fun drawHazard(canvas: Canvas, cx: Float, top: Float, bottom: Float, color: Int) {
        fill.shader = null
        fill.color = color
        path.reset()
        path.moveTo(cx, top)
        path.lineTo(cx + HAZ_HALF_W, bottom)
        path.lineTo(cx - HAZ_HALF_W, bottom)
        path.close()
        canvas.drawPath(path, fill)
        if (color == HAZ_DIM) return

        fill.color = HAZ_CUT
        val barTop = top + 12f
        val barBottom = top + 27.5f
        canvas.drawRoundRect(cx - 2.45f, barTop, cx + 2.45f, barBottom, 2.45f, 2.45f, fill)
        canvas.drawCircle(cx, bottom - 13.5f, 2.5f, fill)
    }

    /**
     * v5.36 — the volume cluster right of the transport buttons: a hairline, the mute toggle, one
     * step down, the level, one step up.
     *
     * Everything here is on the transport buttons' own centre line and uses their own circle tone
     * (`0x1FFFFFFF` over the card), so the row reads as one set of controls; the 43 px circles are
     * the smaller ones the mock showed. The level is the unit's (`28/30`), printed as the big number
     * over the small ceiling, and a muted unit shows the crossed-out red speaker instead of the
     * waves.
     */
    private fun drawVolumeCluster(canvas: Canvas) {
        val cy = CARD_B_T + 250f
        val radius = 21.5f
        val muted = volume.muted

        fill.shader = null
        fill.color = 0x33FFFFFF
        canvas.drawRect(652f, cy - 17f, 653.5f, cy + 17f, fill)

        volumeButton(canvas, 682f, cy, radius, 0, muted)
        volumeButton(canvas, 734f, cy, radius, 1, muted)
        volumeButton(canvas, 828f, cy, radius, 2, muted)

        text.typeface = orbitronBold
        text.textSkewX = F1.SKEW
        text.textAlign = Paint.Align.CENTER
        text.letterSpacing = 0f
        // Orbitron is wider than the mock's condensed face, so the level is set a touch smaller to
        // keep the cluster's block the same size as the approved picture's (22 px over «28»).
        text.textSize = 20f
        text.color = ACCENT
        canvas.drawText(volume.level?.toString() ?: "--", 781f, cy + 2f, text)
        text.textSize = 11f
        text.color = MUTED
        canvas.drawText("/${volume.maxLevel?.toString() ?: "--"}", 781f, cy + 17f, text)
        text.textAlign = Paint.Align.LEFT
    }

    /** One of the cluster's three circles; [kind] 0 mute, 1 down, 2 up. */
    private fun volumeButton(canvas: Canvas, cx: Float, cy: Float, radius: Float, kind: Int, muted: Boolean) {
        fill.shader = null
        fill.color = 0x1FFFFFFF
        canvas.drawCircle(cx, cy, radius, fill)
        if (kind == 0) {
            fill.color = INK
            path.reset()
            path.moveTo(cx - 8.5f, cy - 3.8f)
            path.lineTo(cx - 4f, cy - 3.8f)
            path.lineTo(cx + 1.8f, cy - 9.5f)
            path.lineTo(cx + 1.8f, cy + 9.5f)
            path.lineTo(cx - 4f, cy + 3.8f)
            path.lineTo(cx - 8.5f, cy + 3.8f)
            path.close()
            canvas.drawPath(path, fill)
            if (muted) {
                stroke.style = Paint.Style.STROKE
                stroke.strokeCap = Paint.Cap.ROUND
                stroke.strokeWidth = 2.2f
                stroke.color = MUTE_RED
                canvas.drawLine(cx + 4.8f, cy - 4f, cx + 11f, cy + 5.5f, stroke)
                canvas.drawLine(cx + 11f, cy - 4f, cx + 4.8f, cy + 5.5f, stroke)
            } else {
                stroke.style = Paint.Style.STROKE
                stroke.strokeCap = Paint.Cap.ROUND
                stroke.strokeWidth = 1.9f
                stroke.color = 0xFFCBD5E0.toInt()
                box.set(cx - 1f, cy - 5f, cx + 7f, cy + 5f)
                canvas.drawArc(box, -50f, 100f, false, stroke)
                box.set(cx - 1f, cy - 9f, cx + 13f, cy + 9f)
                canvas.drawArc(box, -50f, 100f, false, stroke)
            }
            // `stroke` is the class's outline paint: every card's rim is drawn with it and
            // `glassCard` never sets the style itself, so the circles must leave it as they found
            // it (a leaked FILL here painted the trip card's rim over its whole face).
            stroke.style = Paint.Style.STROKE
            stroke.strokeCap = Paint.Cap.BUTT
            stroke.strokeWidth = 1f
            return
        }
        fill.color = INK
        if (kind == 1) {
            canvas.drawRoundRect(cx - 7.6f, cy - 1.6f, cx + 7.6f, cy + 1.6f, 1.6f, 1.6f, fill)
        } else {
            canvas.drawRoundRect(cx - 7.6f, cy - 1.6f, cx + 7.6f, cy + 1.6f, 1.6f, 1.6f, fill)
            canvas.drawRoundRect(cx - 1.6f, cy - 7.6f, cx + 1.6f, cy + 7.6f, 1.6f, 1.6f, fill)
        }
    }

    // --------------------------------------------------------------- top strip

    /**
     * v5.27 (2026-12-08) — the clock alone.
     *
     * The GEAR / SPEED / RPM strip that shared this card is gone (it lives on the M Sport cluster,
     * where it has a whole screen), and what is left is a translucent dark pane on the map's
     * top-right corner: the map's own picture shows faintly through it instead of being covered by
     * an opaque card (the user's *"반투명 시계"*).
     */
    private fun drawClock(canvas: Canvas) {
        val room = CLOCK_R - CLOCK_L - CLOCK_PAD * 2f
        box.set(CLOCK_L, CLOCK_T, CLOCK_R, CLOCK_B)
        fill.shader = null
        fill.color = CLOCK_FILL
        canvas.drawRoundRect(box, 14f, 14f, fill)
        stroke.color = CLOCK_EDGE
        stroke.strokeWidth = 1f
        canvas.drawRoundRect(box, 14f, 14f, stroke)
        fill.shader = null
        fill.color = 0x1CFFFFFF
        canvas.drawRect(CLOCK_L + 18f, CLOCK_T + 2f, CLOCK_R - 18f, CLOCK_T + 3f, fill)

        text.typeface = orbitronBold
        text.textSize = 42f
        text.letterSpacing = 0.02f
        text.textSkewX = F1.SKEW
        // v5.27 revision — the clock sits in the middle of its pane on both axes, not against
        // the right edge (the user's *"시계 박스 중앙 정렬"*).
        text.textAlign = Paint.Align.CENTER
        text.color = INK
        // A 12-hour clock ("AM 12:59") is the widest this pane ever holds; if it would reach the
        // rim the clock is shrunk instead of overprinting it.
        var clockSize = 42f
        while (clockSize > 26f && text.measureText(clockMain) > room) {
            clockSize -= 1f
            text.textSize = clockSize
        }
        val metrics = text.fontMetrics
        val baseline = (CLOCK_T + CLOCK_B) / 2f - (metrics.ascent + metrics.descent) / 2f + 1f
        canvas.drawText(clockMain, (CLOCK_L + CLOCK_R) / 2f, baseline, text)
    }

    // ------------------------------------------------------------------ pieces

    private fun glassCard(canvas: Canvas, l: Float, t: Float, r: Float, b: Float) {
        box.set(l, t, r, b)
        fill.shader = LinearGradient(
            l, t, r, b,
            0xF4111720.toInt(), 0xEE0A0E15.toInt(), Shader.TileMode.CLAMP
        )
        canvas.drawRoundRect(box, 16f, 16f, fill)
        fill.shader = null
        // v5.36 — stated rather than assumed: this rim is an outline, and a filled `stroke` here
        // would paint the card's whole face a flat 12 % white.
        stroke.style = Paint.Style.STROKE
        stroke.color = 0x1FFFFFFF
        stroke.strokeWidth = 1.2f
        canvas.drawRoundRect(box, 16f, 16f, stroke)
        fill.color = 0x14FFFFFF
        canvas.drawRect(l + 18f, t + 1f, r - 18f, t + 2f, fill)
    }

    private fun separator(canvas: Canvas, x: Float, top: Float, bottom: Float) {
        fill.shader = null
        fill.color = 0x33FFFFFF
        canvas.drawRect(x, top, x + 1f, bottom, fill)
    }

    /** The genuine `///M` mark, its bottom-right corner on ([right], [top]). */
    private fun drawMLogo(canvas: Canvas, right: Float, top: Float) {
        val bitmap = mLogo ?: return
        val width = M_LOGO_W
        val height = width * bitmap.height / bitmap.width
        box.set(right - width, top, right, top + height)
        canvas.drawBitmap(bitmap, null, box, bitmapPaint)
    }

    private fun label(canvas: Canvas, value: String, x: Float, y: Float) {
        text.typeface = orbitronBold
        text.textSize = 12f
        text.letterSpacing = 0.14f
        text.textSkewX = F1.SKEW
        text.textAlign = Paint.Align.LEFT
        text.color = MUTED
        canvas.drawText(value, x, y, text)
    }

    private fun unit(canvas: Canvas, value: String, x: Float, y: Float) {
        text.typeface = orbitronBold
        text.textSize = 14f
        text.letterSpacing = 0f
        text.textSkewX = F1.SKEW
        text.textAlign = Paint.Align.LEFT
        text.color = MUTED
        canvas.drawText(value, x, y, text)
    }

    private fun drawValue(canvas: Canvas, shown: String?, x: Float, baseline: Float, size: Float) {
        // Fuel and economy are decimals: DSEG7's `.` has no advance, so `14.8` would read `148`.
        val hasValue = shown != null
        text.typeface = orbitronBold
        text.textSize = if (hasValue) size else size * 0.72f
        text.textSkewX = F1.SKEW
        text.letterSpacing = 0f
        text.textAlign = Paint.Align.LEFT
        text.color = if (hasValue) INK else DIM
        canvas.drawText(shown ?: "--", x, baseline, text)
    }

    /**
     * The speed and rev digits.
     *
     * v5.1 (2026-12-04): the faint `888` / `8888` ghost that used to be painted behind the reading
     * is gone — the user asked for the real digits alone ("속도계 뒤 회색 세그먼트는 지워"). [ghost]
     * stays as the width reference the card reserves for the number, so the unit and the gauge
     * never jump when the value goes from one digit to three.
     */
    @Suppress("UNUSED_PARAMETER")
    private fun drawDigits(
        canvas: Canvas,
        shown: String?,
        ghost: String,
        left: Float,
        baseline: Float,
        size: Float,
        color: Int
    ) {
        text.letterSpacing = 0f
        text.textAlign = Paint.Align.LEFT
        if (shown == null) {
            text.typeface = orbitronBold
            text.textSize = size * 0.7f
            text.textSkewX = F1.SKEW
            text.color = DIM
            canvas.drawText("--", left, baseline, text)
            return
        }
        text.typeface = dseg
        text.textSize = size
        // The DSEG7 face is italic already; the sport lean would double it.
        text.textSkewX = 0f
        text.color = color
        canvas.drawText(shown, left, baseline, text)
        text.textSkewX = F1.SKEW
    }

    /** The width of a value drawn in Orbitron at [size] — the face every number but SPEED/RPM uses. */
    private fun digitsWidth(shown: String?, size: Float): Float {
        text.typeface = orbitronBold
        text.textSize = size
        text.letterSpacing = 0f
        return text.measureText(shown ?: "--")
    }

    /** The width of a run drawn in DSEG7 at [size] (the speed and rpm digits). */
    private fun dsegWidth(shown: String, size: Float): Float {
        text.typeface = dseg
        text.textSize = size
        text.letterSpacing = 0f
        return text.measureText(shown)
    }

    private fun ellipsize(value: String, maxWidth: Float, paint: Paint): String {
        if (paint.measureText(value) <= maxWidth) return value
        var end = value.length
        while (end > 1 && paint.measureText(value.substring(0, end) + "…") > maxWidth) {
            end--
        }
        return value.substring(0, end) + "…"
    }

    private class Cell(
        val label: String,
        val value: String?,
        val unit: String,
        val color: Int
    )

    // ------------------------------------------------------------------ ai call

    /**
     * v5.28 (2026-12-08) — one way to call the AI, for both the orb and the telemetry card.
     *
     * v5.29: when [onAiTap] is set (the launcher has the microphone behind it) the tap goes there
     * and this screen only reports it; the turn decides the orb's state. Without it the v5.28 cycle
     * still runs, which is what the preview and the touch test exercise.
     */
    fun invokeAi() {
        // v5.35 — with the master switch off the card and the orb are not AI entries.
        if (!aiEnabled) return
        val tap = onAiTap
        if (tap != null) {
            tap()
            onAiInvoke?.invoke(aiOrb.state)
            return
        }
        aiOrb.cycle()
        onAiInvoke?.invoke(aiOrb.state)
    }

    /** v5.29 — the turn's phase, painted on the orb (the launcher's worker thread posts this). */
    fun setAiState(state: AiOrbView.State) {
        aiOrb.state = state
        if (state == AiOrbView.State.IDLE) aiOrb.level = 0f
    }

    /**
     * v5.35 — the driver's master switch. `GONE` rather than `INVISIBLE`: a hidden orb must not keep
     * a 168 px patch of the map from receiving its own touches.
     */
    fun setAiEnabled(enabled: Boolean) {
        if (aiEnabled == enabled) return
        aiEnabled = enabled
        aiOrb.visibility = if (enabled) android.view.View.VISIBLE else android.view.View.GONE
        if (!enabled) {
            aiOrb.state = AiOrbView.State.IDLE
            aiOrb.level = 0f
        }
        invalidate()
    }

    /** True while the master switch lets the assistant be called from this screen. */
    fun isAiEnabled(): Boolean = aiEnabled

    /** v5.29 — the microphone level while LISTENING, 0..1. */
    fun setAiLevel(level: Float) {
        aiOrb.level = level
    }

    // ------------------------------------------------------------------- touch

    /** Is (x, y) on one of the three cards of the information column? */
    private fun onCard(x: Float, y: Float): Boolean {
        if (x < COL_L || x > COL_R) return false
        return y in CARD_A_T..CARD_A_B || y in CARD_B_T..CARD_B_B || y in CARD_C_T..CARD_C_B
    }

    private fun contentTouch(event: MotionEvent): Boolean {
        if (event.actionMasked != MotionEvent.ACTION_UP) return true
        val x = (event.x - offX) / scale
        val y = (event.y - offY) / scale

        // v5.28 — the user's *"AI 부를 때 … 오른쪽 정보바 … 그쪽 아무 데나 터치하면 그 호출할 수 있게"*:
        // the telemetry card is the AI's own button now, all of it, beside the orb in the map's
        // corner. Both go through [invokeAi], so the next step (the microphone) has one entry.
        if (x in COL_L..COL_R && y in CARD_A_T..CARD_A_B) {
            invokeAi()
            return true
        }

        if (x in 622f..COL_R && y in CARD_C_T..CARD_C_B) {
            // v5.36 — the `DRIVE MODE` cell is gone from the card, so nothing there answers a tap
            // any more; the sport cluster is on the rail's CAR. The place now holds the car's own
            // indicators, which are a read-out and are not touched.
            return true
        }
        // v5.27 — the enlarged card's 52 px transport buttons (centres 30 / 108 / 186 px right of
        // the text column, 196 px below the card's top).
        if (y in (CARD_B_T + 212f)..(CARD_B_T + 288f)) {
            val x0 = COL_L + 18f + 240f + 28f
            when {
                x in (x0 + 34f - 34f)..(x0 + 34f + 34f) -> {
                    onMediaPrevious?.invoke(); return true
                }
                x in (x0 + 124f - 34f)..(x0 + 124f + 34f) -> {
                    onMediaToggle?.invoke(); return true
                }
                x in (x0 + 214f - 34f)..(x0 + 214f + 34f) -> {
                    onMediaNext?.invoke(); return true
                }
                // v5.36 — the volume cluster's three 43 px circles (centres 682 / 734 / 828 on the
                // transport buttons' own line). Their 26 px reach is their own; the card's
                // tap-to-open-player below therefore starts after them.
                x in 656f..708f -> {
                    onVolumeMute?.invoke(); return true
                }
                x in 708f..760f -> {
                    onVolumeDown?.invoke(); return true
                }
                x in 802f..854f -> {
                    onVolumeUp?.invoke(); return true
                }
            }
        }
        // v5.3: the whole card body opens the player, not only the album art — the user's habit
        // is to tap the song, and the three buttons above have already returned by here.
        if (x in COL_L..COL_R && y in CARD_B_T..CARD_B_B) {
            onOpenPlayer?.invoke()
            return true
        }
        return false
    }

    // ------------------------------------------------------------------ colour

    private val BG = 0xFF0A0E16.toInt()
    private val SCRIM = 0xFF0A0E16.toInt()
    private val INK = 0xFFE8EEF5.toInt()
    private val MUTED = 0xFF8A93A0.toInt()
    private val DIM = 0xFF5C646E.toInt()
    private val ACCENT = 0xFF2ED9FF.toInt()
    private val CELL_FILL = 0xF0131720.toInt()
    private val CELL_EDGE = 0x14FFFFFF
    private val TRACK = 0x33FFFFFF
    private val CLOCK_FILL = 0x2E090C13
    private val CLOCK_EDGE = 0x2EFFFFFF
    private val UNIT = 0xFF8A93A0.toInt()

    private val VALUE_COOLANT = 0xFFFFFFFF.toInt()
    private val VALUE_OIL = 0xFFF2C14E.toInt()
    private val VALUE_ATF = 0xFF74C4EF.toInt()
    private val VALUE_BOOST = 0xFF00DFFF.toInt()
    private val VALUE_DPF = 0xFF69E6A4.toInt()

    /** v5.36 — the indicator panel's five tones, taken from the approved picture. */
    private val TURN_LIT = 0xFF20F06C.toInt()
    private val TURN_DIM = 0xFF223342.toInt()
    private val HAZ_LIT = 0xFFFF382E.toInt()
    private val HAZ_DIM = 0xFF50343B.toInt()
    private val HAZ_CUT = 0xFF0A0E16.toInt()
    private val MUTE_RED = 0xFFF5595A.toInt()

    private val BLOCKS = arrayOf(
        floatArrayOf(120f, 170f, 430f, 280f),
        floatArrayOf(470f, 330f, 780f, 420f),
        floatArrayOf(250f, 460f, 560f, 570f),
        floatArrayOf(640f, 500f, 980f, 610f),
        floatArrayOf(60f, 620f, 330f, 710f),
        floatArrayOf(1060f, 360f, 1330f, 460f),
        floatArrayOf(1240f, 550f, 1560f, 650f)
    )
}
