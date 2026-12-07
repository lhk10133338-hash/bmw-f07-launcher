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
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.TextureView
import android.view.View
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import androidx.core.content.res.ResourcesCompat
import com.hyteck.bmwf07launcher.R
import com.hyteck.bmwf07launcher.media.NowPlaying
import com.hyteck.bmwf07launcher.navi.Light
import com.hyteck.bmwf07launcher.navi.NaviTurnState
import com.hyteck.bmwf07launcher.navi.Turn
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
        private const val CARD_B_T = 274f
        private const val CARD_B_B = 460f
        private const val CARD_C_T = 472f
        private const val CARD_C_B = 586f

        /**
         * The top-centre turn-by-turn card, at the place the user's concept puts it. Its top and
         * bottom are the telemetry card's and the clock/GEAR/SPEED/RPM card's too (the user's
         * 2026-12-04 request), so the three cards sit on one line.
         */
        private const val TURN_L = 900f
        private const val TURN_T = 10f
        private const val TURN_R = 1365f
        private const val TURN_B = 94f

        /** The clock / GEAR / SPEED / RPM card at the top right. */
        private const val HUD_L = 1480f
        private const val HUD_T = 10f
        private const val HUD_R = 2548f
        private const val HUD_B = 94f

        /**
         * The four columns of that card, fixed so a value never moves its neighbour:
         * clock (`1480 … 1728`), gear box (`1742 … 1848`), SPEED (`1894 … 2044`), RPM
         * (`2226 … 2380`). The gap from the speed unit to its gauge and from the rpm digits to
         * their gauge is left empty on purpose (the user's 2026-12-04 report that `km/h` ran into
         * the speed bar).
         */
        private const val CLOCK_RIGHT = 1712f
        private const val CLOCK_ROOM = 210f
        private const val SPEED_X = 1894f

        /** The clear space between the speed digits and their `km/h` unit (v5.1). */
        private const val KMH_GAP = 15f

        private const val SPEED_GAUGE_L = 2058f
        private const val SPEED_GAUGE_W = 126f
        private const val RPM_X = 2226f
        private const val RPM_GAUGE_L = 2386f
        private const val RPM_GAUGE_W = 134f

        /** The `///M` mark on the telemetry card's top-right corner. */
        private const val M_LOGO_W = 112f

        /** The quick bar: three chips above, two wider ones below. */
        private const val QUICK_W1 = 244f
        private const val QUICK_W2 = 370f
        private const val QUICK_GAP = 8f
        private const val QUICK_T1 = 598f
        private const val QUICK_B1 = 648f
        private const val QUICK_T2 = 654f
        private const val QUICK_B2 = 706f

        /** The map display: the user's final rectangle (2026-12-04). */
        const val MAP_L = 480f
        const val MAP_T = 0f
        const val MAP_W = DESIGN_W - MAP_L
        const val MAP_H = DESIGN_H

        /** Scrim: opaque up to here, then a gradient to fully transparent at [SCRIM_END]. */
        private const val SCRIM_SOLID = 480f
        private const val SCRIM_END = 920f

        private const val SLANT = F1.SLANT

        /** How many cards the entrance staggers (the turn card is not part of it). */
        private const val CARD_COUNT = 5
    }

    /** The rail the caller puts on top of this view (it is this view's child). */
    val rail = ModeRail(context)

    /** Where the live map's picture is drawn. The engine's display is created at this size. */
    val mapTexture = TextureView(context)

    private val content = ContentView(context)

    var onRailPick: ((ModeRail.Item) -> Unit)? = null
    var onQuickLaunch: ((Quick) -> Unit)? = null
    var onDriveMode: (() -> Unit)? = null
    var onMediaToggle: (() -> Unit)? = null
    var onMediaNext: (() -> Unit)? = null
    var onMediaPrevious: (() -> Unit)? = null
    var onOpenPlayer: (() -> Unit)? = null

    // ------------------------------------------------------------------ state

    private var reading: HudReading = HudReading()
    private var clockMain: String = ""
    private var nowPlaying: NowPlaying.Snapshot? = null
    private var navi: NaviTurnState = NaviTurnState()
    private var mapLive = false
    private var mapNote = "지도 연결 중"

    /**
     * v5.0 entrance: 0 while the screen slides in, 1 once it has arrived. The cards are drawn
     * offset by their own share of it (see [staggered]), so they come in one after another.
     * It starts at 1 so a static draw — the preview renderer — shows the settled screen.
     */
    private var entrance = 1f
    private var entranceAnim: ValueAnimator? = null

    /** A one-second repaint while a traffic light is on the card, so its seconds tick down. */
    private val lightTick = object : Runnable {
        override fun run() {
            if (!navi.active || navi.light == null) return
            content.invalidate()
            postDelayed(this, 1_000L)
        }
    }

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
            drawContent(canvas)
        }

        override fun onTouchEvent(event: MotionEvent): Boolean = contentTouch(event)
    }

    fun setReading(next: HudReading) {
        if (reading == next) return
        reading = next
        content.invalidate()
    }

    fun setClock(main: String) {
        if (clockMain == main) return
        clockMain = main
        content.invalidate()
    }

    fun setNowPlaying(snapshot: NowPlaying.Snapshot?) {
        nowPlaying = snapshot
        content.invalidate()
    }

    /**
     * v5.0: Naver Map's live navigation notification — the top-centre card. An inactive state
     * removes the card entirely, so the map is wide open when there is nothing to say.
     */
    fun setNaviState(state: NaviTurnState) {
        navi = state
        removeCallbacks(lightTick)
        val hasLight = state.active && state.light != null
        if (hasLight) postDelayed(lightTick, 1_000L)
        content.invalidate()
    }

    /** True once the map app has drawn its first frame; until then the drawn fallback shows. */
    fun setMapLive(live: Boolean) {
        if (mapLive == live) return
        mapLive = live
        mapTexture.animate().alpha(if (live) 1f else 0f).setDuration(220L).start()
        content.invalidate()
    }

    /** The line under the fallback ("지도 불러오는 중", "네이버 지도가 설치되어 있지 않습니다"). */
    fun setMapNote(note: String) {
        if (mapNote == note) return
        mapNote = note
        content.invalidate()
    }

    fun setRailSelected(item: ModeRail.Item?) {
        rail.selected = item
    }

    /**
     * The one-second light countdown only runs while this screen is the one being shown: the home
     * layer stays attached (hidden) behind the split screen and the cluster, and a tick left
     * running there would wake the CPU every second for a picture nobody sees.
     */
    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (changedView !== this) return
        removeCallbacks(lightTick)
        if (visibility == View.VISIBLE && navi.active && navi.light != null) {
            postDelayed(lightTick, 1_000L)
        }
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(lightTick)
        entranceAnim?.cancel()
        entranceAnim = null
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
        staggered(canvas, 0) { drawTopStrip(canvas) }
        staggered(canvas, 1) { drawTelemetryCard(canvas) }
        staggered(canvas, 2) { drawMediaCard(canvas) }
        staggered(canvas, 3) { drawTripCard(canvas) }
        staggered(canvas, 4) { drawQuickBar(canvas) }
        drawTurnCard(canvas)

        canvas.restore()
    }

    /**
     * The user's fade: opaque `#FF0A0E16` to x 480, then the same colour running to fully
     * transparent at x 920. The cards sit on top of it; the map dissolves under them.
     */
    private fun drawScrim(canvas: Canvas) {
        fill.shader = null
        fill.color = SCRIM
        canvas.drawRect(0f, 0f, SCRIM_SOLID, DESIGN_H, fill)
        fill.shader = LinearGradient(
            SCRIM_SOLID, 0f, SCRIM_END, 0f,
            SCRIM, 0x000A0E16, Shader.TileMode.CLAMP
        )
        canvas.drawRect(SCRIM_SOLID, 0f, SCRIM_END, DESIGN_H, fill)
        fill.shader = null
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

        text.typeface = orbitronBold
        text.textSize = 17f
        text.letterSpacing = 0.12f
        text.textAlign = Paint.Align.LEFT
        text.color = 0xFF6E7681.toInt()
        canvas.drawText(mapNote.ifBlank { "NAVER MAP" }, MAP_L + 28f, MAP_T + 36f, text)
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
        drawMcuStatus(canvas, COL_L + 22f + text.measureText(subtitle))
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
     * v5.24 — the 올인원's own line, on the telemetry card's title row.
     *
     * `VOL 28/30 · TURN L · DOOR` sits right-aligned on the card's subtitle baseline, in the space
     * that line leaves before the card's edge — nothing else on the card moves, and when the unit
     * has said nothing the method returns without drawing a pixel, so the card is the v5.23 one.
     *
     * The room is measured first and the block is clipped to it, so the OBD line can never be
     * overprinted however many words the unit brings (the user's 2026-12-04 rule: an approved
     * element keeps its place and its size, and only a value changes).
     */
    private fun drawMcuStatus(canvas: Canvas, subtitleRight: Float) {
        if (!reading.mcuLive) return
        val items = ArrayList<String>(4)
        reading.volumeText?.let { items.add(it) }
        when {
            reading.hazard -> items.add("HAZARD")
            else -> {
                if (reading.turnLeft) items.add("TURN L")
                if (reading.turnRight) items.add("TURN R")
            }
        }
        if (reading.doorOpen) items.add("DOOR")
        if (items.isEmpty()) return

        val right = COL_R - 18f
        val limit = subtitleRight + 24f
        val room = right - limit
        if (room < 60f) return
        var line = items.joinToString("  ·  ")
        text.typeface = orbitronBold
        // The volume is the value the driver changes most, so the line is a little larger than the
        // OBD badge beside it; it steps down to the badge's own size only when the room runs out.
        text.textSize = 14.5f
        text.letterSpacing = 0.06f
        text.textAlign = Paint.Align.LEFT
        text.color = ACCENT
        if (text.measureText(line) > room) {
            text.textSize = 12.5f
            text.letterSpacing = 0.04f
            if (text.measureText(line) > room) line = ellipsize(line, room, text)
        }
        canvas.drawText(line, right - text.measureText(line), CARD_A_T + 68f, text)
    }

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

    private fun drawMediaCard(canvas: Canvas) {
        glassCard(canvas, COL_L, CARD_B_T, COL_R, CARD_B_B)
        val snapshot = nowPlaying
        val artLeft = COL_L + 18f
        val artTop = CARD_B_T + 22f
        val artSize = 140f
        drawArt(canvas, artLeft, artTop, artSize, snapshot?.art)

        val x = artLeft + artSize + 22f
        val hasSession = snapshot?.hasSession == true
        text.typeface = orbitronBold
        text.textSize = 12.5f
        text.letterSpacing = 0.14f
        text.textAlign = Paint.Align.LEFT
        text.color = if (hasSession) ACCENT else MUTED
        canvas.drawText(
            if (hasSession) "${snapshot?.app?.uppercase() ?: "MEDIA"}  /  NOW PLAYING"
            else "MEDIA  /  NOW PLAYING",
            x, CARD_B_T + 32f, text
        )

        text.typeface = orbitronBold
        text.textSize = 33f
        text.letterSpacing = 0f
        text.color = INK
        val title = if (hasSession) {
            ellipsize(snapshot?.title?.ifBlank { "-" } ?: "-", COL_R - x - 18f, text)
        } else {
            "재생 중인 앱 없음"
        }
        canvas.drawText(title, x, CARD_B_T + 76f, text)

        text.typeface = orbitronBold
        text.textSize = 18f
        text.color = MUTED
        val artist = if (hasSession) {
            ellipsize(snapshot?.artist?.ifBlank { "—" } ?: "—", COL_R - x - 18f, text)
        } else {
            "음악을 재생하면 앨범아트와 곡 정보가 나옵니다"
        }
        canvas.drawText(artist, x, CARD_B_T + 104f, text)

        val trackLeft = x
        val trackRight = COL_R - 18f
        val trackY = CARD_B_T + 126f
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
            canvas.drawCircle(trackLeft + (trackRight - trackLeft) * progress, trackY, 5f, fill)
        }

        val buttonY = CARD_B_T + 156f
        drawTransport(canvas, x + 26f, buttonY, 0)
        drawTransport(canvas, x + 94f, buttonY, 1)
        drawTransport(canvas, x + 162f, buttonY, 2)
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

    /** `which`: 0 previous, 1 play/pause, 2 next. */
    private fun drawTransport(canvas: Canvas, cx: Float, cy: Float, which: Int) {
        val playing = nowPlaying?.playing == true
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
    }

    private fun drawTripCard(canvas: Canvas) {
        glassCard(canvas, COL_L, CARD_C_T, COL_R, CARD_C_B)
        separator(canvas, 373f, CARD_C_T + 18f, CARD_C_T + 96f)
        separator(canvas, 622f, CARD_C_T + 18f, CARD_C_T + 96f)

        label(canvas, "ECON", COL_L + 22f, CARD_C_T + 30f)
        val econ = reading.econKmL?.let { "%.1f".format(it) }
        drawValue(canvas, econ, COL_L + 22f, CARD_C_T + 74f, 34f)
        unit(canvas, "km/L", COL_L + 22f + digitsWidth(econ, 34f) + 8f, CARD_C_T + 72f)

        label(canvas, "FUEL LEVEL", 395f, CARD_C_T + 30f)
        val fuel = reading.fuelPct?.toString()
        drawValue(canvas, fuel, 395f, CARD_C_T + 74f, 34f)
        unit(canvas, "%", 395f + digitsWidth(fuel, 34f) + 8f, CARD_C_T + 72f)

        label(canvas, "DRIVE MODE", 644f, CARD_C_T + 30f)
        val sport = reading.gear?.startsWith("S") == true
        text.typeface = orbitronBold
        text.textSize = 26f
        text.letterSpacing = 0.06f
        text.textAlign = Paint.Align.LEFT
        text.color = if (sport) SPORT_INK else ACCENT
        canvas.drawText(if (sport) "SPORT" else "COMFORT", 644f, CARD_C_T + 74f, text)
    }

    private fun drawQuickBar(canvas: Canvas) {
        val firstRow = listOf(Quick.NAVER, Quick.FLO, Quick.YOUTUBE)
        val secondRow = listOf(Quick.BIMMERLINK, Quick.DASHBOARD)
        for ((index, quick) in firstRow.withIndex()) {
            val l = COL_L + index * (QUICK_W1 + QUICK_GAP)
            drawChip(canvas, l, QUICK_T1, l + QUICK_W1, QUICK_B1, quick)
        }
        for ((index, quick) in secondRow.withIndex()) {
            val l = COL_L + index * (QUICK_W2 + QUICK_GAP)
            drawChip(canvas, l, QUICK_T2, l + QUICK_W2, QUICK_B2, quick)
        }
    }

    private fun drawChip(canvas: Canvas, l: Float, t: Float, r: Float, b: Float, quick: Quick) {
        box.set(l, t, r, b)
        fill.shader = null
        fill.color = 0xF00D1219.toInt()
        canvas.drawRoundRect(box, 12f, 12f, fill)
        stroke.color = 0x2EFFFFFF
        stroke.strokeWidth = 1.2f
        canvas.drawRoundRect(box, 12f, 12f, stroke)

        // The app's colour as a slim bar on the left edge; the label itself is centred on the
        // chip's own centre on both axes, so every button reads the same however long its name is.
        val cy = (t + b) / 2f
        fill.color = quick.dot
        canvas.drawRoundRect(l + 14f, cy - 10f, l + 19f, cy + 10f, 2.5f, 2.5f, fill)

        text.typeface = orbitronBold
        text.textSize = 15f
        text.letterSpacing = 0.06f
        text.textSkewX = F1.SKEW
        text.color = 0xFFD6DEE8.toInt()
        F1.centeredText(canvas, text, quick.label, (l + r) / 2f, cy)
    }

    // --------------------------------------------------------------- top strip

    /**
     * The clock / GEAR / SPEED / RPM card at the top right.
     *
     * It is a glass card of exactly the turn-by-turn card's height (`y 10 … 94`, the user's
     * 2026-12-04 request that the two line up), so the top row reads as one line of cards: the
     * telemetry card on the left, the turn card in the middle, this one on the right. Nothing is
     * drawn as a full-width bar any more — the map keeps its whole top edge in between.
     */
    private fun drawTopStrip(canvas: Canvas) {
        glassCard(canvas, HUD_L, HUD_T, HUD_R, HUD_B)

        // Clock — the sub-line under it was removed on 2026-12-04, so the clock itself is bigger
        // and sits on the card's own centre line instead of above a second row.
        text.typeface = orbitronBold
        text.textSize = 46f
        text.letterSpacing = 0.02f
        text.textAlign = Paint.Align.RIGHT
        text.color = INK
        // A 12-hour clock ("AM 12:59") is the widest this card ever holds; if it would reach the
        // separator the clock is shrunk instead of overprinting it.
        var clockSize = 46f
        text.textSize = clockSize
        while (clockSize > 30f && text.measureText(clockMain) > CLOCK_ROOM) {
            clockSize -= 1f
            text.textSize = clockSize
        }
        val clockMetrics = text.fontMetrics
        val clockBaseline = (HUD_T + HUD_B) / 2f - (clockMetrics.ascent + clockMetrics.descent) / 2f
        canvas.drawText(clockMain, CLOCK_RIGHT, clockBaseline, text)

        separator(canvas, 1728f, 22f, 82f)
        drawGearBox(canvas, 1742f, 18f, 92f, 58f)
        separator(canvas, 1880f, 22f, 82f)

        // SPEED — the only DSEG7 run on this card, and only the digits themselves.
        text.typeface = orbitronBold
        text.textSize = 11.5f
        text.letterSpacing = 0.16f
        text.textAlign = Paint.Align.LEFT
        text.textSkewX = F1.SKEW
        text.color = MUTED
        canvas.drawText("SPEED", SPEED_X, 33f, text)
        val speed = reading.speedKph
        val speedRatio = speed?.let { (it / 300f).coerceIn(0f, 1f) } ?: 0f
        drawDigits(canvas, speed?.toString(), "888", SPEED_X, 80f, 38f, F1.gradient(speedRatio))

        // v5.0 fix (2026-12-04): the unit used to be drawn right after `digitsWidth()`, and that
        // call leaves the paint on DSEG7 at 38 px — so `km/h` came out as giant segment glyphs
        // that ran into the gauge. The width is measured first, the unit's own paint set after.
        // v5.1 (2026-12-04): `7f` left `km/h` almost touching a one-digit reading (the user's
        // `0` in the car photo). The unit keeps a clear gap from the digits whatever their count.
        val speedWidth = dsegWidth(speed?.toString() ?: "888", 38f)
        text.typeface = orbitronBold
        text.textSize = 13f
        text.letterSpacing = 0f
        text.textSkewX = F1.SKEW
        text.color = UNIT
        canvas.drawText("km/h", SPEED_X + speedWidth + KMH_GAP, 79f, text)
        drawGauge(canvas, SPEED_GAUGE_L, 26f, SPEED_GAUGE_W, 46f, 22, speedRatio)

        separator(canvas, 2212f, 22f, 82f)

        // RPM
        text.typeface = orbitronBold
        text.textSize = 11.5f
        text.letterSpacing = 0.16f
        text.textSkewX = F1.SKEW
        text.color = MUTED
        canvas.drawText("RPM", RPM_X, 33f, text)
        val rpm = reading.rpm
        val rpmRatio = rpm?.let { (it / 6500f).coerceIn(0f, 1f) } ?: 0f
        drawDigits(canvas, rpm?.toString(), "8888", RPM_X, 80f, 38f, F1.gradient(rpmRatio))
        drawGauge(canvas, RPM_GAUGE_L, 26f, RPM_GAUGE_W, 46f, 22, rpmRatio)
    }

    // ------------------------------------------------------- turn-by-turn card

    /**
     * v5.0: Naver Map's current guidance, in the top-centre card the user's concept shows
     * (`x 900 … 1365`). It exists only while a navigation notification is active, so the map is
     * not narrowed by an empty frame.
     */
    private fun drawTurnCard(canvas: Canvas) {
        if (!navi.active) return
        box.set(TURN_L, TURN_T, TURN_R, TURN_B)
        fill.shader = LinearGradient(
            TURN_L, TURN_T, TURN_R, TURN_B,
            0xF00C1219.toInt(), 0xEE080C12.toInt(), Shader.TileMode.CLAMP
        )
        canvas.drawRoundRect(box, 14f, 14f, fill)
        fill.shader = null
        stroke.color = 0x6638AFF0.toInt()
        stroke.strokeWidth = 1.6f
        canvas.drawRoundRect(box, 14f, 14f, stroke)

        val iconCx = TURN_L + 44f
        val iconCy = (TURN_T + TURN_B) / 2f
        val bitmap = navi.icon
        if (bitmap != null && !bitmap.isRecycled) {
            val side = 52f
            box.set(iconCx - side / 2f, iconCy - side / 2f, iconCx + side / 2f, iconCy + side / 2f)
            // The bitmap belongs to Naver Map's notification and the app may recycle it while the
            // card still shows it; a recycled bitmap would throw inside onDraw, so the card falls
            // back to its own arrow instead.
            runCatching { canvas.drawBitmap(bitmap, null, box, bitmapPaint) }
        } else {
            drawTurnArrow(canvas, iconCx, iconCy, 25f, navi.turn)
        }

        val textLeft = TURN_L + 82f
        val lightWidth = if (navi.light != null) 104f else 0f
        val textRight = TURN_R - 16f - lightWidth

        text.typeface = orbitronBold
        text.textSize = 31f
        text.letterSpacing = 0.02f
        text.textAlign = Paint.Align.LEFT
        text.color = 0xFFEAF4FF.toInt()
        canvas.drawText(navi.distance.ifBlank { "안내 중" }, textLeft, TURN_T + 44f, text)

        text.typeface = orbitronBold
        text.textSize = 14f
        text.letterSpacing = 0.02f
        text.color = 0xFF9AA3B0.toInt()
        canvas.drawText(
            ellipsize(navi.instruction.ifBlank { "네이버 지도 길안내" }, textRight - textLeft, text),
            textLeft,
            TURN_T + 72f,
            text
        )

        if (navi.light != null) {
            drawLightBadge(canvas, TURN_R - 104f, TURN_T + 12f, TURN_R - 14f, TURN_B - 12f)
        }
    }

    /** The traffic light and its remaining seconds, counting down from the notification. */
    private fun drawLightBadge(canvas: Canvas, l: Float, t: Float, r: Float, b: Float) {
        val light = navi.light ?: return
        box.set(l, t, r, b)
        fill.shader = null
        fill.color = 0x1FFFFFFF
        canvas.drawRoundRect(box, 10f, 10f, fill)
        val cy = (t + b) / 2f
        val color = if (light == Light.RED) 0xFFFF3B30.toInt() else 0xFF35E08A.toInt()
        fill.color = color and 0x33FFFFFF
        canvas.drawCircle(l + 22f, cy, 14f, fill)
        fill.color = color
        canvas.drawCircle(l + 22f, cy, 9f, fill)

        val remaining = navi.lightRemaining(android.os.SystemClock.elapsedRealtime())
        text.typeface = orbitronBold
        text.textSize = 21f
        text.letterSpacing = 0.02f
        text.textAlign = Paint.Align.LEFT
        text.color = color
        canvas.drawText("${remaining}s", l + 42f, cy + 8f, text)
    }

    /** A direction arrow for the manoeuvre, used when the notification brings no icon. */
    private fun drawTurnArrow(canvas: Canvas, cx: Float, cy: Float, size: Float, turn: Turn) {
        val r = size
        stroke.color = 0xFF9BE9FF.toInt()
        stroke.strokeWidth = 5f
        fill.shader = null
        fill.color = 0xFF9BE9FF.toInt()
        when (turn) {
            Turn.LEFT, Turn.RIGHT -> {
                // The head is drawn at `cx - r * dir`, so a right turn needs `dir = -1`.
                val dir = if (turn == Turn.LEFT) 1f else -1f
                canvas.drawLine(cx - r * 0.2f * dir, cy + r, cx - r * 0.2f * dir, cy - r * 0.2f, stroke)
                path.reset()
                path.moveTo(cx - r * 0.2f * dir, cy - r * 0.1f)
                path.lineTo(cx - r * 0.85f * dir, cy - r * 0.1f)
                canvas.drawPath(path, stroke)
                path.reset()
                path.moveTo(cx - r * 1.0f * dir, cy - r * 0.1f)
                path.lineTo(cx - r * 0.62f * dir, cy - r * 0.42f)
                path.lineTo(cx - r * 0.62f * dir, cy + r * 0.22f)
                path.close()
                canvas.drawPath(path, fill)
            }

            Turn.UTURN -> {
                path.reset()
                path.moveTo(cx + r * 0.35f, cy + r)
                path.lineTo(cx + r * 0.35f, cy - r * 0.35f)
                path.quadTo(cx + r * 0.35f, cy - r * 0.8f, cx - r * 0.05f, cy - r * 0.8f)
                path.quadTo(cx - r * 0.45f, cy - r * 0.8f, cx - r * 0.45f, cy - r * 0.35f)
                path.lineTo(cx - r * 0.45f, cy + r * 0.2f)
                canvas.drawPath(path, stroke)
                path.reset()
                path.moveTo(cx - r * 0.45f, cy + r * 0.42f)
                path.lineTo(cx - r * 0.75f, cy + r * 0.05f)
                path.lineTo(cx - r * 0.15f, cy + r * 0.05f)
                path.close()
                canvas.drawPath(path, fill)
            }

            Turn.ROUNDABOUT -> {
                canvas.drawCircle(cx, cy, r * 0.7f, stroke)
                path.reset()
                path.moveTo(cx + r * 0.95f, cy - r * 0.45f)
                path.lineTo(cx + r * 0.45f, cy - r * 0.75f)
                path.lineTo(cx + r * 0.55f, cy - r * 0.15f)
                path.close()
                canvas.drawPath(path, fill)
            }

            Turn.MERGE, Turn.RAMP -> {
                canvas.drawLine(cx - r * 0.65f, cy + r, cx + r * 0.35f, cy - r * 0.4f, stroke)
                path.reset()
                path.moveTo(cx + r * 0.45f, cy - r * 0.95f)
                path.lineTo(cx + r * 0.85f, cy - r * 0.1f)
                path.lineTo(cx - r * 0.05f, cy - r * 0.2f)
                path.close()
                canvas.drawPath(path, fill)
            }

            Turn.DESTINATION -> {
                canvas.drawCircle(cx, cy - r * 0.15f, r * 0.65f, stroke)
                canvas.drawCircle(cx, cy - r * 0.15f, r * 0.22f, fill)
                canvas.drawLine(cx, cy + r * 0.5f, cx, cy + r, stroke)
            }

            Turn.STRAIGHT, Turn.NONE -> {
                canvas.drawLine(cx, cy + r, cx, cy - r * 0.4f, stroke)
                path.reset()
                path.moveTo(cx, cy - r)
                path.lineTo(cx - r * 0.45f, cy - r * 0.4f)
                path.lineTo(cx + r * 0.45f, cy - r * 0.4f)
                path.close()
                canvas.drawPath(path, fill)
            }
        }
    }

    private fun drawGearBox(canvas: Canvas, left: Float, top: Float, width: Float, height: Float) {
        val shift = height * SLANT
        path.reset()
        path.moveTo(left, top + height)
        path.lineTo(left + width, top + height)
        path.lineTo(left + width + shift, top)
        path.lineTo(left + shift, top)
        path.close()
        fill.shader = LinearGradient(
            left, 0f, left + width + shift, 0f,
            0xE0232831.toInt(), 0xF00E1118.toInt(), Shader.TileMode.CLAMP
        )
        canvas.drawPath(path, fill)
        fill.shader = null
        stroke.color = 0xCC38AFF0.toInt()
        stroke.strokeWidth = 1.6f
        canvas.drawPath(path, stroke)

        val gear = reading.gear
        text.typeface = orbitronBold
        text.textSize = 10f
        text.letterSpacing = 0.16f
        text.textSkewX = F1.SKEW
        text.textAlign = Paint.Align.CENTER
        text.color = MUTED
        val cx = left + (width + shift) / 2f
        canvas.drawText("GEAR", cx, top + 20f, text)
        text.typeface = orbitronBold
        text.textSize = 28f
        text.letterSpacing = 0.04f
        text.textSkewX = F1.SKEW
        text.color = when {
            gear == null -> DIM
            gear.startsWith("S") -> SPORT_INK
            gear == "R" -> 0xFFFFE600.toInt()
            gear == "N" || gear == "P" -> INK
            else -> ACCENT
        }
        canvas.drawText(gear ?: "--", cx, top + 58f, text)
    }

    private fun drawGauge(
        canvas: Canvas,
        left: Float,
        top: Float,
        width: Float,
        height: Float,
        segments: Int,
        ratio: Float
    ) {
        val shift = height * SLANT
        val pitch = width / segments
        val segW = pitch * 0.84f
        val lit = (ratio * segments).roundToInt().coerceIn(0, segments)
        fill.shader = null
        for (index in 0 until segments) {
            val x = left + index * pitch
            path.reset()
            path.moveTo(x, top + height)
            path.lineTo(x + segW, top + height)
            path.lineTo(x + segW + shift, top)
            path.lineTo(x + shift, top)
            path.close()
            fill.color = if (index < lit) {
                F1.gradient(index / (segments - 1f))
            } else {
                SEGMENT_OFF
            }
            canvas.drawPath(path, fill)
        }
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

    // ------------------------------------------------------------------- touch

    private fun contentTouch(event: MotionEvent): Boolean {
        if (event.actionMasked != MotionEvent.ACTION_UP) return true
        val x = (event.x - offX) / scale
        val y = (event.y - offY) / scale

        val firstRow = listOf(Quick.NAVER, Quick.FLO, Quick.YOUTUBE)
        for ((index, quick) in firstRow.withIndex()) {
            val l = COL_L + index * (QUICK_W1 + QUICK_GAP)
            if (x in l..(l + QUICK_W1) && y in QUICK_T1..QUICK_B1) {
                onQuickLaunch?.invoke(quick)
                return true
            }
        }
        val secondRow = listOf(Quick.BIMMERLINK, Quick.DASHBOARD)
        for ((index, quick) in secondRow.withIndex()) {
            val l = COL_L + index * (QUICK_W2 + QUICK_GAP)
            if (x in l..(l + QUICK_W2) && y in QUICK_T2..QUICK_B2) {
                onQuickLaunch?.invoke(quick)
                return true
            }
        }
        if (x in 622f..COL_R && y in CARD_C_T..CARD_C_B) {
            onDriveMode?.invoke()
            return true
        }
        if (y in (CARD_B_T + 130f)..(CARD_B_T + 182f)) {
            val x0 = COL_L + 18f + 140f + 22f
            when {
                x in (x0 + 2f)..(x0 + 50f) -> {
                    onMediaPrevious?.invoke(); return true
                }
                x in (x0 + 70f)..(x0 + 118f) -> {
                    onMediaToggle?.invoke(); return true
                }
                x in (x0 + 138f)..(x0 + 186f) -> {
                    onMediaNext?.invoke(); return true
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
    private val SPORT_INK = 0xFFFF7A1A.toInt()
    private val CELL_FILL = 0xF0131720.toInt()
    private val CELL_EDGE = 0x14FFFFFF
    private val TRACK = 0x33FFFFFF
    private val SEGMENT_OFF = 0xFF2C313A.toInt()
    private val UNIT = 0xFF8A93A0.toInt()

    private val VALUE_COOLANT = 0xFFFFFFFF.toInt()
    private val VALUE_OIL = 0xFFF2C14E.toInt()
    private val VALUE_ATF = 0xFF74C4EF.toInt()
    private val VALUE_BOOST = 0xFF00DFFF.toInt()
    private val VALUE_DPF = 0xFF69E6A4.toInt()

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
