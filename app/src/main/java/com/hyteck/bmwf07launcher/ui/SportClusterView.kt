package com.hyteck.bmwf07launcher.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.SystemClock
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import androidx.core.content.res.ResourcesCompat
import com.hyteck.bmwf07launcher.R
import com.hyteck.bmwf07launcher.media.NowPlaying
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * v5.0 — the M Sport cluster, drawn after the user's confirmed concept
 * `downloads/BMW-iDrive9-Concept-MView-v9.png` (2026-12-04).
 *
 *  - the **M View bar**: the genuine `///M` mark, `BMW 530d GT / F07`, twelve slanted shift lights
 *    and the clock;
 *  - two **boomerang gauges** — a `<` on the left and a mirrored `>` on the right, each two straight
 *    runs of 16 cells with a hard mitre at the point, silver inner/outer frame lines, tick numbers
 *    on the inside and a small sub gauge on the outside (`FUEL` left, `TEMP` right);
 *  - `GEAR` and the F07's own photo in the middle, quiet enough to stay behind the numbers;
 *  - `TORQUE` / `POWER` under the speed, the five telemetry chips (`COOLANT`, `ENG OIL`, `ATF`,
 *    `DPF`, `BATT`) along the bottom middle, and `BOOST` / `ECONOMY` under the rev counter;
 *  - the media bar and its three shortcuts.
 *
 * Everything is drawn in the 2560×720 design space and scaled uniformly, so the preview render and
 * the car screen are the same picture, and one [HudReading] (a single `MN-OBD` poll) feeds this
 * screen, the home screen and the split screen's bar.
 */
class SportClusterView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

    companion object {
        const val DESIGN_W = 2560f
        const val DESIGN_H = 720f

        /** The mode rail: 104 design px wide (the user's 2026-12-04 request). */
        private const val RAIL_L = 8f
        private const val RAIL_T = 8f
        private const val RAIL_R = 112f
        private const val RAIL_B = 712f

        /** The M View bar. */
        private const val BAR_L = 130f
        private const val BAR_T = 10f
        private const val BAR_R = 2548f
        private const val BAR_B = 70f

        /** The Live Vehicle card in the middle. */
        private const val GEAR_L = 832f
        private const val GEAR_T = 92f

        /**
         * v5.0 fix (2026-12-04): the card's right edge was at 1876, and with its lean that put the
         * top-right corner at 1959 — under the hero `4200`. It ends at 1840 now, which leaves the
         * rev counter a clear column of its own.
         */
        private const val GEAR_R = 1840f
        private const val GEAR_B = 590f

        /**
         * The rev counter's column: the hero number is centred at [RPM_HERO_X] and is sized to sit
         * 30 px clear of the card on its left and [RPM_HERO_SIZE] never reaches the ribbon on its
         * right (the ribbon's inner edge at the number's own height is ≈ 2200).
         */
        private const val RPM_HERO_X = 2070f
        private const val RPM_HERO_Y = 300f
        private const val RPM_HERO_SIZE = 84f

        /** The two cards under the gauges. */
        private const val TORQUE_L = 406f
        private const val TORQUE_T = 460f
        private const val TORQUE_R = 744f
        private const val TORQUE_B = 581f

        private const val ECON_L = 1894f
        private const val ECON_T = 460f
        private const val ECON_R = 2306f
        private const val ECON_B = 581f

        /** The five telemetry chips between them. */
        private const val CHIP_L = 850f
        private const val CHIP_T = 487f
        private const val CHIP_R = 1825f
        private const val CHIP_B = 581f

        /** The media bar and the three shortcuts. */
        private const val MEDIA_L = 130f
        private const val MEDIA_T = 632f
        private const val MEDIA_R = 1240f
        private const val MEDIA_B = 704f

        private const val SLANT = F1.SLANT

        /**
         * The one lean every card uses: 0.1667 of its own height (the small telemetry cards are
         * 14 / 84 = 9.5°), so the big frame, the side cards and the cells are all parallel.
         */
        private const val SKEW_RATIO = 0.1667f

        /** Cards the entrance staggers. */
        private const val CARD_COUNT = 7

        /** A tick's pulse: 260 ms, 1.0 → 1.38 → 1.0 (the user's 2026-12-04 request). */
        private const val PULSE_MS = 260L

        private const val SHIFT_COUNT = 30

        private const val SPEED_MAX = 260f
        private val SPEED_TICKS = arrayOf("0", "30", "60", "90", "120", "160", "200", "260")

        private const val RPM_MAX = 5500f
        private val RPM_TICKS = arrayOf("0", "1", "2", "3", "4", "5", "5.5")

        /** SPEED ribbon: cyan → blue → purple → red. */
        private val SPEED_COLORS = intArrayOf(
            0xFF00E5FF.toInt(), 0xFF2E7BFF.toInt(), 0xFF8A4DFF.toInt(), 0xFFFF2D55.toInt()
        )

        /** RPM ribbon: cyan → blue → amber → red. */
        private val RPM_COLORS = intArrayOf(
            0xFF00E5FF.toInt(), 0xFF2E7BFF.toInt(), 0xFFFFC24D.toInt(), 0xFFFF2D2D.toInt()
        )
    }

    val rail = ModeRail(context)

    var onRailPick: ((ModeRail.Item) -> Unit)? = null

    private var reading: HudReading = HudReading()
    private var clockMain = ""
    private var nowPlaying: NowPlaying.Snapshot? = null

    private var entrance = 1f
    private var entranceAnim: ValueAnimator? = null

    /**
     * The gauge ceremony (the user's 2026-12-04 final): on entering the cluster both needles run
     * from 0 to the **full scale** and then settle on the real reading — so these hold the gauge
     * position (0..1 of its scale) while the ceremony runs, and are negative when the gauges
     * simply follow the car.
     */
    private var speedCeremony = -1f
    private var rpmCeremony = -1f
    private var sweepAnim: ValueAnimator? = null

    /**
     * The tick pulses (the user's 2026-12-04 request): when the needle passes a number — during
     * the sweep ceremony or while driving — that number grows to 1.38×, glows in its own neon
     * colour and settles back in about 260 ms. Only the moment it starts is stored; the shape is
     * computed from the clock, so a slow frame costs nothing.
     */
    private val speedPulseAt = LongArray(SPEED_TICKS.size) { Long.MIN_VALUE }
    private val rpmPulseAt = LongArray(RPM_TICKS.size) { Long.MIN_VALUE }
    private var shownSpeedT = 0f
    private var shownRpmT = 0f
    private var pulseClockRunning = false
    private val pulseClock = object : Runnable {
        override fun run() {
            if (!hasPulseRunning()) {
                pulseClockRunning = false
                invalidate()
                return
            }
            invalidate()
            postDelayed(this, 16L)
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

    /** The cardinal-stripe watermark behind the vehicle card (user's 2026-12-04 detail). */
    private val centerStripe: Bitmap? by lazy {
        BitmapFactory.decodeResource(resources, R.drawable.bmw_center_stripe_bg)
    }

    private val mLogo: Bitmap? by lazy {
        BitmapFactory.decodeResource(resources, R.drawable.hud_m_only)
    }

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        isSubpixelText = true
        textSkewX = F1.SKEW
    }
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val shape = Path()
    private val rect = RectF()

    init {
        setWillNotDraw(false)
        // The needle's glow uses a BlurMaskFilter, which a hardware canvas silently ignores; the
        // cluster is a mostly static screen (it repaints on a reading, a tick pulse or a 340/450 ms
        // animation), so drawing it in software is cheap and the glow is real on the unit.
        setLayerType(LAYER_TYPE_SOFTWARE, null)
        setBackgroundColor(0xFF05070A.toInt())
        rail.selected = ModeRail.Item.CAR
        rail.onPick = { item -> onRailPick?.invoke(item) }
        addView(rail, LayoutParams(0, 0))
    }

    // ------------------------------------------------------------------ state

    fun setReading(next: HudReading) {
        if (reading == next) return
        reading = next
        invalidate()
    }

    fun setClock(main: String) {
        if (clockMain == main) return
        clockMain = main
        invalidate()
    }

    fun setNowPlaying(snapshot: NowPlaying.Snapshot?) {
        nowPlaying = snapshot
        invalidate()
    }

    fun setRailSelected(item: ModeRail.Item?) {
        rail.selected = item
    }

    /** Stops every animation and frame clock this screen owns when it leaves the window. */
    override fun onDetachedFromWindow() {
        entranceAnim?.cancel()
        entranceAnim = null
        sweepAnim?.cancel()
        sweepAnim = null
        removeCallbacks(pulseClock)
        pulseClockRunning = false
        speedCeremony = -1f
        rpmCeremony = -1f
        super.onDetachedFromWindow()
    }

    /** The staggered card entrance (340 ms, `PathInterpolator(0.22, 1, 0.36, 1)`). */
    fun playEntrance() {
        entranceAnim?.cancel()
        entrance = 0f
        invalidate()
        entranceAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 340L
            interpolator = PathInterpolator(0.22f, 1f, 0.36f, 1f)
            addUpdateListener {
                entrance = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    /**
     * The needle ceremony (the user's 2026-12-04 final): 950 ms, each gauge climbing from 0 to its
     * full scale (260 km/h, 5.5 ×1000 rpm) in the first 55% and sinking back onto the real reading
     * — 0 when the car is standing — in the rest. The two gauges run together, so it reads as one
     * sweep across the cluster.
     */
    fun playGauges() {
        sweepAnim?.cancel()
        val speedTarget = ((reading.speedKph ?: 0) / SPEED_MAX).coerceIn(0f, 1f)
        val rpmTarget = ((reading.rpm ?: 0) / RPM_MAX).coerceIn(0f, 1f)
        speedCeremony = 0f
        rpmCeremony = 0f
        invalidate()
        sweepAnim = ValueAnimator.ofPropertyValuesHolder(
            named("speed", keyframes(speedTarget)),
            named("rpm", keyframes(rpmTarget))
        ).apply {
            duration = 950L
            addUpdateListener {
                speedCeremony = it.getAnimatedValue("speed") as Float
                rpmCeremony = it.getAnimatedValue("rpm") as Float
                invalidate()
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    speedCeremony = -1f
                    rpmCeremony = -1f
                    invalidate()
                }
            })
            start()
        }
    }

    private fun named(name: String, holder: android.animation.PropertyValuesHolder) = holder.also {
        it.propertyName = name
    }

    /** 0 → full scale (at 55% of the run) → [target]. */
    private fun keyframes(target: Float): android.animation.PropertyValuesHolder {
        val keys = arrayOf(
            android.animation.Keyframe.ofFloat(0f, 0f),
            android.animation.Keyframe.ofFloat(0.55f, 1f),
            android.animation.Keyframe.ofFloat(1f, target)
        )
        return android.animation.PropertyValuesHolder.ofKeyframe("value", *keys)
    }

    private inline fun staggered(canvas: Canvas, index: Int, draw: () -> Unit) {
        val p = (entrance * (CARD_COUNT + 1.2f) - index).coerceIn(0f, 1f)
        if (p <= 0.001f) return
        canvas.save()
        canvas.translate((1f - p) * 46f, 0f)
        draw()
        canvas.restore()
    }

    /** Records every tick the needle has just passed, and starts the frame clock if needed. */
    private fun updateCrossings() {
        val now = SystemClock.elapsedRealtime()
        val speedT = if (speedCeremony >= 0f) speedCeremony
        else ((reading.speedKph ?: 0) / SPEED_MAX).coerceIn(0f, 1f)
        for (index in SPEED_TICKS.indices) {
            val tick = SPEED_TICKS[index].toFloat() / SPEED_MAX
            if (shownSpeedT < tick && speedT >= tick) speedPulseAt[index] = now
        }
        shownSpeedT = speedT

        val rpmT = if (rpmCeremony >= 0f) rpmCeremony
        else ((reading.rpm ?: 0) / RPM_MAX).coerceIn(0f, 1f)
        for (index in RPM_TICKS.indices) {
            val tick = RPM_TICKS[index].toFloat() / RPM_MAX
            if (shownRpmT < tick && rpmT >= tick) rpmPulseAt[index] = now
        }
        shownRpmT = rpmT

        if (!pulseClockRunning && hasPulseRunning()) {
            pulseClockRunning = true
            postDelayed(pulseClock, 16L)
        }
    }

    private fun hasPulseRunning(): Boolean {
        val now = SystemClock.elapsedRealtime()
        return speedPulseAt.any { now - it < PULSE_MS } || rpmPulseAt.any { now - it < PULSE_MS }
    }

    /** 0 outside a pulse, 0 → 1 → 0 over its 260 ms: a smooth in-and-out, not a linear ramp. */
    private fun pulseAmount(startedAt: Long): Float {
        val age = SystemClock.elapsedRealtime() - startedAt
        if (age < 0L || age > PULSE_MS) return 0f
        val phase = age / PULSE_MS.toFloat()
        return kotlin.math.sin(Math.PI * phase).toFloat()
    }

    // ------------------------------------------------------------ measure/layout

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
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        val s = scale
        rail.layout(
            (offX + RAIL_L * s).roundToInt(),
            (offY + RAIL_T * s).roundToInt(),
            (offX + RAIL_R * s).roundToInt(),
            (offY + RAIL_B * s).roundToInt()
        )
    }

    // ------------------------------------------------------------------ drawing

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width < 8 || height < 8) return
        canvas.save()
        canvas.translate(offX, offY)
        canvas.scale(scale, scale)

        fill.shader = null
        fill.color = BG
        canvas.drawRect(0f, 0f, DESIGN_W, DESIGN_H, fill)
        fill.shader = LinearGradient(
            120f, 620f, 780f, 60f, 0x332E7BFF, 0x00000000, Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, DESIGN_W, DESIGN_H, fill)
        fill.shader = LinearGradient(
            DESIGN_W - 60f, 620f, DESIGN_W - 760f, 60f, 0x33FF2D2D, 0x00000000, Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, DESIGN_W, DESIGN_H, fill)
        fill.shader = null

        staggered(canvas, 0) { drawTopBar(canvas) }
        staggered(canvas, 1) { drawSpeedSide(canvas) }
        staggered(canvas, 2) { drawVehicleCard(canvas) }
        staggered(canvas, 3) { drawRpmSide(canvas) }
        staggered(canvas, 4) { drawDisplaysCard(canvas) }
        staggered(canvas, 5) { drawEconomyCard(canvas) }
        staggered(canvas, 6) { drawMediaBar(canvas) }

        canvas.restore()
    }

    // ---------------------------------------------------------------- top bar

    private fun drawTopBar(canvas: Canvas) {
        angledCard(canvas, BAR_L, BAR_T, BAR_R, BAR_B, 0x1FFFFFFF, 0xF00A0D13.toInt())

        mLogo?.let { bitmap ->
            val h = 30f
            val w = h * bitmap.width / bitmap.height
            val left = BAR_L + 22f
            val top = (BAR_T + BAR_B) / 2f - h / 2f
            canvas.drawBitmap(bitmap, null, RectF(left, top, left + w, top + h), bitmapPaint)
        }
        // The model line sits clear of the mark's own width instead of at a guess: the mark is
        // three stripes and an M and is wider than it looks (v5.0 fix, the M and `BMW` touched).
        val modelLeft = BAR_L + 22f + (mLogo?.let { 30f * it.width / it.height } ?: 0f) + 16f

        val barMid = (BAR_T + BAR_B) / 2f
        text.typeface = orbitronBold
        text.textSize = 21f
        text.letterSpacing = 0.16f
        text.textAlign = Paint.Align.LEFT
        text.color = INK
        val metrics = text.fontMetrics
        val baseline = barMid - (metrics.ascent + metrics.descent) / 2f
        canvas.drawText("BMW 530d GT", modelLeft, baseline, text)
        val first = text.measureText("BMW 530d GT")
        text.color = MUTED
        canvas.drawText("  /  F07", modelLeft + first, baseline, text)

        drawShiftLights(canvas, (BAR_L + BAR_R) / 2f, BAR_T + 18f)

        text.typeface = orbitronBold
        text.textSize = 34f
        text.letterSpacing = 0.02f
        text.textAlign = Paint.Align.RIGHT
        text.color = INK
        canvas.drawText(clockMain, BAR_R - 24f, baseline, text)
    }

    /**
     * The shift lights (the user's 2026-12-04 final): one slim dark-metal capsule with fourteen
     * LED slivers — fifteen on each side of its centre, inside a ~860 px capsule. They light from the outside in as the revs
     * climb: the outer pair is cyan blue, the middle amber and the pair at the centre red, each
     * with a soft neon bloom. Nothing here is a fat block any more.
     */
    private fun drawShiftLights(canvas: Canvas, cx: Float, top: Float) {
        // Thirty slivers across ~860 px (the user's 2026-12-04 final).
        val gap = 5f
        val height = 14f
        val cellW = (860f - gap * (SHIFT_COUNT - 1)) / SHIFT_COUNT
        val total = SHIFT_COUNT * cellW + (SHIFT_COUNT - 1) * gap
        val left = cx - total / 2f
        val capsulePad = 7f
        rect.set(left - capsulePad, top - 4f, left + total + capsulePad, top + height + 4f)
        fill.shader = null
        fill.color = 0xFF0A0E15.toInt()
        canvas.drawRoundRect(rect, 9f, 9f, fill)
        stroke.color = 0x33FFFFFF
        stroke.strokeWidth = 1f
        canvas.drawRoundRect(rect, 9f, 9f, stroke)

        val rpm = reading.rpm
        val ratio = rpm?.let { (it / RPM_MAX).coerceIn(0f, 1f) } ?: 0f
        val half = SHIFT_COUNT / 2f
        for (index in 0 until SHIFT_COUNT) {
            val x = left + index * (cellW + gap)
            // 0 at the centre, 1 at the outer end of either half.
            val distance = kotlin.math.abs(index + 0.5f - half) / half
            val lit = distance >= 1f - ratio
            val color = when {
                distance < 0.25f -> 0xFFFF2D2D.toInt()
                distance < 0.62f -> 0xFFFFB03A.toInt()
                else -> 0xFF37C8FF.toInt()
            }
            if (lit) {
                // Three layers make the LED look lit: a wide halo that spills out of the capsule,
                // a strong glow around the sliver, and a bright near-white core.
                fill.color = color and 0x3FFFFFFF
                fill.maskFilter = BlurMaskFilter(12f, BlurMaskFilter.Blur.NORMAL)
                rect.set(x - 7f, top - 7f, x + cellW + 7f, top + height + 7f)
                canvas.drawRect(rect, fill)
                fill.color = color and 0xAAFFFFFF.toInt()
                fill.maskFilter = BlurMaskFilter(5f, BlurMaskFilter.Blur.NORMAL)
                rect.set(x - 2f, top - 2f, x + cellW + 2f, top + height + 2f)
                canvas.drawRect(rect, fill)
                fill.maskFilter = null
                fill.color = color
                canvas.drawRoundRect(x, top, x + cellW, top + height, 2.5f, 2.5f, fill)
                fill.color = F1.blend(color, 0xFFFFFFFF.toInt(), 0.55f)
                canvas.drawRoundRect(
                    x + cellW * 0.22f, top + height * 0.22f,
                    x + cellW * 0.78f, top + height * 0.78f, 2f, 2f, fill
                )
            } else {
                fill.color = 0xFF2D3748.toInt()
                canvas.drawRoundRect(x, top, x + cellW, top + height, 2.5f, 2.5f, fill)
            }
        }
        fill.maskFilter = null
    }

    // ------------------------------------------------------------- the gauges

    private fun drawSpeedSide(canvas: Canvas) {
        updateCrossings()
        val ceremony = speedCeremony >= 0f
        val ratio = if (ceremony) speedCeremony else
            ((reading.speedKph ?: 0) / SPEED_MAX).coerceIn(0f, 1f)
        val speed = if (ceremony) (SPEED_MAX * ratio).roundToInt() else reading.speedKph
        drawRibbonGauge(
            canvas,
            arrayOf(PointF(335f, 580f), PointF(145f, 345f), PointF(335f, 110f)),
            arrayOf(PointF(435f, 548f), PointF(305f, 345f), PointF(435f, 142f)),
            ratio, SPEED_COLORS, SPEED_TICKS, SPEED_MAX, speedPulseAt, 1f
        )

        text.typeface = orbitronBold
        text.textSize = 22f
        text.letterSpacing = 0.20f
        text.textSkewX = F1.SKEW
        text.color = 0xFF6FE8FF.toInt()
        F1.centeredText(canvas, text, "SPEED", 525f, 214f)

        bigDigits(canvas, speed, 525f, 300f, 150f, SPEED_INK, "888")
        text.typeface = orbitronBold
        text.textSize = 26f
        text.letterSpacing = 0.06f
        text.textSkewX = F1.SKEW
        text.color = MUTED
        F1.centeredText(canvas, text, "km/h", 525f, 400f)
    }

    private fun drawRpmSide(canvas: Canvas) {
        val ceremony = rpmCeremony >= 0f
        val ratio = if (ceremony) rpmCeremony else
            ((reading.rpm ?: 0) / RPM_MAX).coerceIn(0f, 1f)
        val rpm = if (ceremony) (RPM_MAX * ratio).roundToInt() else reading.rpm
        drawRibbonGauge(
            canvas,
            arrayOf(PointF(2245f, 580f), PointF(2435f, 345f), PointF(2245f, 110f)),
            arrayOf(PointF(2145f, 548f), PointF(2275f, 345f), PointF(2145f, 142f)),
            ratio, RPM_COLORS, RPM_TICKS, RPM_MAX, rpmPulseAt, 1000f
        )

        text.typeface = orbitronBold
        text.textSize = 22f
        text.letterSpacing = 0.20f
        text.textSkewX = F1.SKEW
        text.color = 0xFFFF6A5A.toInt()
        F1.centeredText(canvas, text, "RPM", RPM_HERO_X, 214f)

        bigDigits(canvas, rpm, RPM_HERO_X, RPM_HERO_Y, RPM_HERO_SIZE, 0xFFFF3A2E.toInt(), "8888")
        text.typeface = orbitronBold
        text.textSize = 20f
        text.letterSpacing = 0.10f
        text.textSkewX = F1.SKEW
        text.color = 0xFFB0554E.toInt()
        F1.centeredText(canvas, text, "REDLINE 5.500", RPM_HERO_X, 400f)
    }

    /** The big DSEG number with its ghost, centred on ([cx], [cy]). */
    private fun bigDigits(
        canvas: Canvas,
        value: Int?,
        cx: Float,
        cy: Float,
        size: Float,
        color: Int,
        ghost: String
    ) {
        text.typeface = dseg
        text.textSize = size
        text.letterSpacing = 0f
        text.textSkewX = 0f
        text.color = GHOST
        F1.centeredText(canvas, text, ghost, cx, cy)
        if (value != null) {
            text.color = color
            F1.centeredText(canvas, text, value.toString(), cx, cy)
        } else {
            text.typeface = orbitronBold
            text.textSize = size * 0.55f
            text.textSkewX = F1.SKEW
            text.color = DIM
            F1.centeredText(canvas, text, "--", cx, cy)
        }
    }

    /**
     * The ribbon gauge the user confirmed on 2026-12-04 (`BMW-iDrive9-Concept-MView-v11.png`).
     *
     * It is **one continuous band, not a row of cells**: the outer edge runs [out] (three points —
     * lower end, the point, upper end) and the inner edge runs [inn], so the band is a crystal
     * ribbon with silver border lines along both edges. The part up to the reading is filled with
     * a single multi-colour gradient laid along the ribbon's own axis (cyan → blue → purple → red
     * for speed, cyan → blue → amber → red for revs) and faded towards the inner edge, so the
     * colour climbs the gauge at its own angle. A slanted laser needle sits on the reading, and
     * the tick numbers are placed inside the band by [valueToT] — the same linear mapping the
     * needle uses — so a number and the needle can never disagree.
     *
     * @param tickScale what one tick label counts: 1 km/h for SPEED, 1000 rpm for RPM (its labels
     *   read `1 … 5.5`, while [maxValue] is the same 5500 the needle uses).
     */
    private fun drawRibbonGauge(
        canvas: Canvas,
        out: Array<PointF>,
        inn: Array<PointF>,
        ratio: Float,
        colors: IntArray,
        ticks: Array<String>,
        maxValue: Float,
        pulses: LongArray,
        tickScale: Float
    ) {
        val whole = ribbonPath(out, inn, 0f, 1f)
        fill.shader = null
        fill.color = RIBBON_DARK
        canvas.drawPath(whole, fill)

        if (ratio > 0.001f) {
            val lit = ribbonPath(out, inn, 0f, ratio)
            val from = pathPoint(out, 0f)
            val to = pathPoint(out, 1f)
            fill.shader = LinearGradient(
                from.x, from.y, to.x, to.y, colors, null, Shader.TileMode.CLAMP
            )
            canvas.drawPath(lit, fill)
            fill.shader = null

            // The inner edge is quieter than the outer one: a wash of the panel colour, clipped to
            // the lit ribbon, runs from transparent outside to nearly opaque inside.
            val midT = ratio * 0.5f
            val outside = pathPoint(out, midT)
            val inside = pathPoint(inn, midT)
            canvas.save()
            canvas.clipPath(lit)
            // alpha(w) = 215 * (1 - w)^1.65, sampled at five stops: the band dissolves into the
            // dark instead of ending on a drawn inner line (the user's v12 instruction).
            fill.shader = LinearGradient(
                outside.x, outside.y, inside.x, inside.y,
                intArrayOf(
                    0x0005070A,
                    0x2805070A,
                    0x5305070A,
                    0x8C05070A.toInt(),
                    0xD705070A.toInt()
                ),
                floatArrayOf(0f, 0.25f, 0.5f, 0.75f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(0f, 0f, DESIGN_W, DESIGN_H, fill)
            fill.shader = null
            canvas.restore()
        }

        // Only the outside is framed — a silver crystal line, with the two wings that run 65% of
        // the way in at the band's ends. No line on the inner edge and none across the point: the
        // ribbon fades into the dark there instead of being outlined.
        stroke.color = 0xFFC9D2DE.toInt()
        stroke.strokeWidth = 2.6f
        canvas.drawPath(polyline(out), stroke)
        stroke.color = 0x55FFFFFF
        stroke.strokeWidth = 1f
        canvas.drawPath(polyline(out), stroke)
        stroke.color = 0xFFC9D2DE.toInt()
        stroke.strokeWidth = 2f
        for (t in floatArrayOf(0f, 1f)) {
            val a = pathPoint(out, t)
            val b = pathPoint(inn, t)
            val wing = lerp(a, b, 0.65f)
            canvas.drawLine(a.x, a.y, wing.x, wing.y, stroke)
        }

        // Ticks and their numbers, inside the band.
        text.typeface = orbitronBold
        text.textSize = 15f
        text.letterSpacing = 0.02f
        text.textSkewX = F1.SKEW
        text.textAlign = Paint.Align.CENTER
        text.color = 0xFFAAB3BF.toInt()
        for (label in ticks) {
            // v5.0 fix (2026-12-04): the rev labels are written in thousands ("1" … "5.5"); before
            // the scale was applied they were read as 1 … 5.5 rpm and all seven piled up at the
            // bottom end of the band, so the rev counter showed no numbers at all.
            val t = valueToT(label.toFloat() * tickScale, maxValue)
            val outer = pathPoint(out, t)
            val inner = pathPoint(inn, t)
            val tickFrom = lerp(outer, inner, 0.20f)
            val tickTo = lerp(outer, inner, 0.30f)
            stroke.color = 0x88FFFFFF.toInt()
            stroke.strokeWidth = 1.4f
            canvas.drawLine(tickFrom.x, tickFrom.y, tickTo.x, tickTo.y, stroke)
            val labelAt = lerp(outer, inner, 0.42f)
            val metrics = text.fontMetrics
            canvas.drawText(label, labelAt.x, labelAt.y - (metrics.ascent + metrics.descent) / 2f, text)
        }

        // The needle: a soft neon blade clipped to the ribbon, from 3% to 72% of the band. Each
        // layer fades out towards the inner end (a LinearGradient from bright to fully
        // transparent) and is blurred, so it glows instead of being a hard painted line
        // (the user's 2026-12-04 detail).
        if (ratio > 0.001f) {
            val outer = pathPoint(out, ratio)
            val inner = pathPoint(inn, ratio)
            val from = lerp(outer, inner, 0.02f)
            val to = lerp(outer, inner, 0.80f)
            canvas.save()
            canvas.clipPath(whole)

            // 1) the wide red neon halo, blooming outwards
            blade(canvas, from, to, 0x55FF2238, 30f, 15f)
            // 2) the red-coral light inside it
            blade(canvas, from, to, 0x8CFF5566.toInt(), 14f, 7f)
            // 3) the white core — thin, nearly opaque, only a touch of blur, so the red never
            //    swallows it
            blade(canvas, from, to, 0xF0FFFFFF.toInt(), 6f, 1.8f)

            stroke.shader = null
            stroke.maskFilter = null
            fill.shader = null
            fill.color = 0x33FF2238
            canvas.drawCircle(from.x, from.y, 10f, fill)
            canvas.restore()
        }
    }

    /**
     * One layer of the needle: a line from [from] to [to] in [color], fading to nothing at the
     * inner end and softened by a blur of [blur] px.
     */
    private fun blade(canvas: Canvas, from: PointF, to: PointF, color: Int, width: Float, blur: Float) {
        val faded = color and 0x00FFFFFF
        stroke.shader = LinearGradient(
            from.x, from.y, to.x, to.y,
            intArrayOf(color, faded), null, Shader.TileMode.CLAMP
        )
        stroke.strokeWidth = width
        stroke.maskFilter = BlurMaskFilter(blur, BlurMaskFilter.Blur.NORMAL)
        canvas.drawLine(from.x, from.y, to.x, to.y, stroke)
        stroke.maskFilter = null
        stroke.shader = null
    }

    /** Linear value → position on the gauge (0..1); the ticks and the needle share it. */
    private fun valueToT(value: Float, maxValue: Float): Float =
        (value / maxValue).coerceIn(0f, 1f)

    /** A point at the normalised distance [t] along a three-point polyline. */
    private fun pathPoint(points: Array<PointF>, t: Float): PointF {
        val first = hypot(points[1].x - points[0].x, points[1].y - points[0].y)
        val second = hypot(points[2].x - points[1].x, points[2].y - points[1].y)
        val total = first + second
        if (total <= 0.0001f) return points[0]
        val distance = t.coerceIn(0f, 1f) * total
        return if (distance <= first) {
            lerp(points[0], points[1], distance / first)
        } else {
            lerp(points[1], points[2], (distance - first) / second)
        }
    }

    /** The band between the two edges from [from] to [to] (both 0..1 along the gauge). */
    private fun ribbonPath(
        out: Array<PointF>,
        inn: Array<PointF>,
        from: Float,
        to: Float
    ): Path {
        val path = Path()
        val steps = 20
        for (index in 0..steps) {
            val t = from + (to - from) * index / steps
            val point = pathPoint(out, t)
            if (index == 0) path.moveTo(point.x, point.y) else path.lineTo(point.x, point.y)
        }
        for (index in steps downTo 0) {
            val t = from + (to - from) * index / steps
            val point = pathPoint(inn, t)
            path.lineTo(point.x, point.y)
        }
        path.close()
        return path
    }

    private fun polyline(points: Array<PointF>): Path {
        val path = Path()
        path.moveTo(points[0].x, points[0].y)
        path.lineTo(points[1].x, points[1].y)
        path.lineTo(points[2].x, points[2].y)
        return path
    }

    private fun lerp(from: PointF, to: PointF, t: Float): PointF =
        PointF(from.x + (to.x - from.x) * t, from.y + (to.y - from.y) * t)

    // ------------------------------------------------------- live vehicle card

    /**
     * The centre card of the v7 concept: `GEAR / ZF 8HP` with the gear in large DSEG digits, then
     * the six slanted telemetry cards in two columns — no car picture (the user's 2026-12-04
     * choice of v7 over v9).
     */
    private fun drawVehicleCard(canvas: Canvas) {
        angledCard(canvas, GEAR_L, GEAR_T, GEAR_R, GEAR_B, 0x553B6BC4, 0xF0090D14.toInt())

        // The watermark sits inside the card's own shape, over the dark fill and under the text.
        centerStripe?.let { bitmap ->
            val skew = (GEAR_B - GEAR_T) * SKEW_RATIO
            val cardShape = Path().apply {
                moveTo(GEAR_L, GEAR_B)
                lineTo(GEAR_R, GEAR_B)
                lineTo(GEAR_R + skew, GEAR_T)
                lineTo(GEAR_L + skew, GEAR_T)
                close()
            }
            canvas.save()
            canvas.clipPath(cardShape)
            rect.set(GEAR_L, GEAR_T, GEAR_R + skew, GEAR_B)
            bitmapPaint.alpha = 210
            canvas.drawBitmap(bitmap, null, rect, bitmapPaint)
            bitmapPaint.alpha = 255
            canvas.restore()
        }

        val centreX = (GEAR_L + GEAR_R) / 2f
        text.typeface = orbitronBold
        text.textSize = 20f
        text.letterSpacing = 0.20f
        text.textSkewX = F1.SKEW
        text.color = MUTED
        F1.centeredText(canvas, text, "GEAR  /  ZF 8HP", centreX, GEAR_T + 40f)

        val gear = reading.gear
        val gearSize = 96f
        // v5.0 fix (2026-12-04): the gear is a letter and a number (`S5`, `D6`, `P`). DSEG7 has no
        // `S` or `P`, so it drew `S5` as `55`; the gear is Orbitron bold italic like every other
        // label on the cluster.
        text.typeface = orbitronBold
        text.textSize = if (gear != null) gearSize else gearSize * 0.6f
        text.letterSpacing = 0.02f
        text.textSkewX = F1.SKEW
        text.color = when {
            gear == null -> DIM
            gear.startsWith("S") -> 0xFFFF5A2A.toInt()
            gear == "R" -> 0xFFFFE600.toInt()
            gear == "N" || gear == "P" -> INK
            else -> ACCENT
        }
        F1.centeredText(canvas, text, gear ?: "--", centreX, GEAR_T + 130f)

        val cells = listOf(
            Cell(
                "COOLANT TEMP",
                reading.coolant?.let { "$it°C" },
                reading.coolant?.let { ((it - 40) / 80f).coerceIn(0f, 1f) } ?: 0f,
                VALUE_COOLANT
            ),
            Cell(
                "DPF STATUS",
                reading.dpfGrams?.let { if (reading.regen) "REGEN ${it}g" else "${it}g" },
                reading.dpfGrams?.let { (it / 30f).coerceIn(0f, 1f) } ?: 0f,
                if (reading.regen) VALUE_DPF else VALUE_NEUTRAL
            ),
            Cell(
                "ENGINE OIL",
                reading.oil?.let { "$it°C" },
                reading.oil?.let { ((it - 40) / 80f).coerceIn(0f, 1f) } ?: 0f,
                VALUE_OIL
            ),
            Cell(
                "BATTERY",
                reading.battery?.let { "%.1f V".format(it) },
                reading.battery?.let { ((it - 11) / 4.0).coerceIn(0.0, 1.0).toFloat() } ?: 0f,
                VALUE_NEUTRAL
            ),
            Cell(
                "ATF (8HP)",
                reading.atf?.let { "$it°C" },
                reading.atf?.let { ((it - 30) / 90f).coerceIn(0f, 1f) } ?: 0f,
                VALUE_ATF
            ),
            Cell(
                "FUEL LEVEL",
                reading.fuelPct?.let { "$it%" },
                reading.fuelPct?.let { (it / 100f).coerceIn(0f, 1f) } ?: 0f,
                VALUE_FUEL
            )
        )
        val cellW = 432f
        val cellH = 84f
        val gapX = 32f
        val gapY = 18f
        val left = GEAR_L + 46f
        val top = GEAR_T + 208f
        for ((index, cell) in cells.withIndex()) {
            val col = index % 2
            val row = index / 2
            val x = left + col * (cellW + gapX)
            val y = top + row * (cellH + gapY)
            drawTelemetry(canvas, x, y, x + cellW, y + cellH, cell)
        }
    }

    /** One telemetry cell: label, value and an eleven-segment bar on the right. */
    private fun drawTelemetry(canvas: Canvas, l: Float, t: Float, r: Float, b: Float, cell: Cell) {
        val skew = (b - t) * SKEW_RATIO
        shape.reset()
        shape.moveTo(l, b)
        shape.lineTo(r, b)
        shape.lineTo(r + skew, t)
        shape.lineTo(l + skew, t)
        shape.close()
        fill.shader = null
        fill.color = CELL_FILL
        canvas.drawPath(shape, fill)
        stroke.color = 0x1FFFFFFF
        stroke.strokeWidth = 1.2f
        canvas.drawPath(shape, stroke)

        text.typeface = orbitronBold
        text.textSize = 15f
        text.letterSpacing = 0.14f
        text.textSkewX = F1.SKEW
        text.textAlign = Paint.Align.LEFT
        text.color = MUTED
        canvas.drawText(cell.label, l + 22f, t + 30f, text)

        val shown = cell.value
        // A reading is a number with its unit (`92°C`, `REGEN 22g`, `14.2 V`). DSEG7 cannot draw
        // `°`, `V` or `g` and its `.` has no advance, so the cell is Orbitron and fitted to the
        // room left of its bar instead (the user's 2026-12-04 report).
        var size = 32f
        text.typeface = orbitronBold
        text.textSize = size
        text.letterSpacing = 0f
        val room = r - 190f - (l + 22f) - 12f
        while (size > 18f && text.measureText(shown ?: "--") > room) {
            size -= 1f
            text.textSize = size
        }
        text.textSkewX = F1.SKEW
        text.textAlign = Paint.Align.LEFT
        text.color = if (shown != null) cell.color else DIM
        canvas.drawText(shown ?: "--", l + 22f, t + 70f, text)

        drawSegments(canvas, r - 190f, t + 46f, 160f, 24f, 11, cell.ratio, cell.color)
    }

    /** The eleven-segment bar of a telemetry cell. */
    private fun drawSegments(
        canvas: Canvas,
        left: Float,
        top: Float,
        width: Float,
        height: Float,
        segments: Int,
        ratio: Float,
        color: Int
    ) {
        val pitch = width / segments
        val segW = pitch * 0.72f
        val shift = height * SLANT
        val lit = (ratio * segments).roundToInt().coerceIn(0, segments)
        fill.shader = null
        for (index in 0 until segments) {
            val x = left + index * pitch
            shape.reset()
            shape.moveTo(x, top + height)
            shape.lineTo(x + segW, top + height)
            shape.lineTo(x + segW + shift, top)
            shape.lineTo(x + shift, top)
            shape.close()
            fill.color = if (index < lit) color else SEGMENT_OFF
            canvas.drawPath(shape, fill)
        }
    }

    // ------------------------------------------------------------------ cards

    /** The left card: the estimate, shown as TORQUE (Nm) and POWER (HP). */
    private fun drawDisplaysCard(canvas: Canvas) {
        angledCard(
            canvas, TORQUE_L, TORQUE_T, TORQUE_R, TORQUE_B, 0x553B6BC4, 0xF00A0E15.toInt()
        )
        label(canvas, "SPORT DISPLAYS (EST.)", TORQUE_L + 26f, TORQUE_T + 32f)
        label(canvas, "TORQUE", TORQUE_L + 26f, TORQUE_T + 58f)
        label(canvas, "POWER", TORQUE_L + 196f, TORQUE_T + 58f)

        val (torque, power) = torqueAndPower()
        // The estimates are plain numbers with a unit: Orbitron, never the segment face.
        text.typeface = orbitronBold
        text.textSize = if (torque != null) 38f else 28f
        text.textSkewX = F1.SKEW
        text.letterSpacing = 0f
        text.textAlign = Paint.Align.LEFT
        text.color = if (torque != null) INK else DIM
        canvas.drawText(torque ?: "--", TORQUE_L + 26f, TORQUE_T + 100f, text)
        val torqueWidth = text.measureText(torque ?: "--")
        text.typeface = orbitronBold
        text.textSize = 16f
        text.textSkewX = F1.SKEW
        text.color = MUTED
        canvas.drawText(" Nm", TORQUE_L + 28f + torqueWidth, TORQUE_T + 98f, text)

        text.typeface = orbitronBold
        text.textSize = if (power != null) 38f else 28f
        text.textSkewX = F1.SKEW
        text.color = if (power != null) ACCENT else DIM
        canvas.drawText(power ?: "--", TORQUE_L + 196f, TORQUE_T + 100f, text)
        val powerWidth = text.measureText(power ?: "--")
        text.typeface = orbitronBold
        text.textSize = 16f
        text.textSkewX = F1.SKEW
        text.color = MUTED
        canvas.drawText(" HP", TORQUE_L + 198f + powerWidth, TORQUE_T + 98f, text)
    }

    private fun drawEconomyCard(canvas: Canvas) {
        angledCard(canvas, ECON_L, ECON_T, ECON_R, ECON_B, 0x55FF2D2D, 0xF00A0E15.toInt())
        label(canvas, "BOOST", ECON_L + 26f, ECON_T + 34f)
        label(canvas, "ECONOMY", ECON_L + 200f, ECON_T + 34f)

        val boost = reading.boostBar?.let { "%.1f".format(it) }
        val econ = reading.econKmL?.let { "%.1f".format(it) }
        value(canvas, boost, " bar", ECON_L + 26f, ECON_T + 84f, 0xFF6FE8FF.toInt())
        value(canvas, econ, " km/L", ECON_L + 200f, ECON_T + 84f, 0xFF6BE36B.toInt())
    }

    private fun drawMediaBar(canvas: Canvas) {
        angledCard(canvas, MEDIA_L, MEDIA_T, MEDIA_R, MEDIA_B, 0x1FFFFFFF, 0xF00A0D13.toInt())

        val snapshot = nowPlaying
        val hasSession = snapshot?.hasSession == true
        val song = when {
            !hasSession -> "재생 중인 앱 없음"
            else -> listOf(snapshot?.app ?: "", snapshot?.title ?: "", snapshot?.artist ?: "")
                .filter { it.isNotBlank() }
                .joinToString(" / ")
        }
        text.typeface = orbitronBold
        text.textSize = 21f
        text.letterSpacing = 0.04f
        text.textSkewX = F1.SKEW
        text.textAlign = Paint.Align.LEFT
        text.color = if (hasSession) INK else MUTED
        val metrics = text.fontMetrics
        canvas.drawText(
            song, MEDIA_L + 30f,
            (MEDIA_T + MEDIA_B) / 2f - (metrics.ascent + metrics.descent) / 2f,
            text
        )

        if (hasSession) {
            val pillX = MEDIA_R - 46f
            val pillY = (MEDIA_T + MEDIA_B) / 2f
            fill.shader = null
            fill.color = 0x1FFFFFFF
            canvas.drawCircle(pillX, pillY, 18f, fill)
            fill.color = 0xFFE8EEF5.toInt()
            if (snapshot?.playing == true) {
                canvas.drawRect(pillX - 6f, pillY - 8f, pillX - 1f, pillY + 8f, fill)
                canvas.drawRect(pillX + 2f, pillY - 8f, pillX + 7f, pillY + 8f, fill)
            } else {
                shape.reset()
                shape.moveTo(pillX - 5f, pillY - 8f)
                shape.lineTo(pillX + 8f, pillY)
                shape.lineTo(pillX - 5f, pillY + 8f)
                shape.close()
                canvas.drawPath(shape, fill)
            }
        }

        val shortcuts = listOf("HOME", "SPLIT v4.21", "NAVER MAP")
        var x = 1930f
        text.typeface = orbitronBold
        text.textSize = 17f
        text.letterSpacing = 0.08f
        text.textSkewX = F1.SKEW
        for (chip in shortcuts) {
            val width = text.measureText(chip) + 44f
            angledCard(canvas, x, MEDIA_T + 8f, x + width, MEDIA_B - 8f, 0x33FFFFFF, 0x00000000)
            text.textAlign = Paint.Align.LEFT
            text.color = 0xFFD6DEE8.toInt()
            F1.centeredText(canvas, text, chip, x + width / 2f, (MEDIA_T + MEDIA_B) / 2f)
            x += width + 14f
        }
    }

    // -------------------------------------------------------------- estimates

    /**
     * Torque and power, from the revs: the 530d's curve (560 Nm from 1,500 to 3,000 rpm, 258 hp
     * at 4,000), read as an estimate because the launcher has no dyno. Power is the physical
     * `Nm × rpm / 7127`, so the two always agree with each other.
     */
    private fun torqueAndPower(): Pair<String?, String?> {
        val rpm = reading.rpm ?: return null to null
        val nm = when {
            rpm < 700 -> 0f
            rpm < 1500 -> 560f * (rpm - 700) / 800f
            rpm <= 3000 -> 560f
            else -> (560f - (rpm - 3000) * 0.09f).coerceAtLeast(180f)
        }
        val sweptNm = nm.roundToInt()
        val hp = (sweptNm * rpm / 7127f).roundToInt()
        return "$sweptNm" to "$hp"
    }

    // ------------------------------------------------------------------ pieces

    private fun angledCard(
        canvas: Canvas,
        l: Float,
        t: Float,
        r: Float,
        b: Float,
        edge: Int,
        fillColor: Int
    ) {
        val skew = (b - t) * SKEW_RATIO
        shape.reset()
        shape.moveTo(l, b)
        shape.lineTo(r, b)
        shape.lineTo(r + skew, t)
        shape.lineTo(l + skew, t)
        shape.close()
        fill.shader = null
        if (fillColor != 0) {
            fill.color = fillColor
            canvas.drawPath(shape, fill)
        }
        stroke.color = edge
        stroke.strokeWidth = 1.4f
        canvas.drawPath(shape, stroke)
    }

    private fun label(canvas: Canvas, value: String, x: Float, y: Float) {
        text.typeface = orbitronBold
        text.textSize = 15f
        text.letterSpacing = 0.14f
        text.textSkewX = F1.SKEW
        text.textAlign = Paint.Align.LEFT
        text.color = MUTED
        canvas.drawText(value, x, y, text)
    }

    /** A card's number with its unit — `1.2 bar`, `14.8 km/L` — both in the M face, no segments. */
    private fun value(canvas: Canvas, shown: String?, unit: String, x: Float, baseline: Float, color: Int) {
        text.typeface = orbitronBold
        text.textSize = if (shown != null) 38f else 28f
        text.textSkewX = F1.SKEW
        text.letterSpacing = 0f
        text.textAlign = Paint.Align.LEFT
        text.color = if (shown != null) color else DIM
        canvas.drawText(shown ?: "--", x, baseline, text)
        val width = text.measureText(shown ?: "--")
        text.typeface = orbitronBold
        text.textSize = 17f
        text.textSkewX = F1.SKEW
        text.color = MUTED
        canvas.drawText(unit, x + width + 4f, baseline - 2f, text)
    }

    private fun unit(from: PointF, to: PointF): PointF {
        val length = hypot(to.x - from.x, to.y - from.y)
        if (length < 0.0001f) return PointF(0f, 1f)
        return PointF((to.x - from.x) / length, (to.y - from.y) / length)
    }

    /** The unit normal of [dir] at [point], flipped to point towards [inside]. */
    private fun inwardNormal(dir: PointF, point: PointF, inside: PointF): PointF {
        var nx = -dir.y
        var ny = dir.x
        if ((inside.x - point.x) * nx + (inside.y - point.y) * ny < 0f) {
            nx = -nx
            ny = -ny
        }
        return PointF(nx, ny)
    }

    private fun gradientAt(colors: IntArray, t: Float): Int {
        if (colors.size == 1) return colors[0]
        val clamped = t.coerceIn(0f, 1f) * (colors.size - 1)
        val index = clamped.toInt().coerceAtMost(colors.size - 2)
        return F1.blend(colors[index], colors[index + 1], clamped - index)
    }

    private class Cell(val label: String, val value: String?, val ratio: Float, val color: Int)

    // ------------------------------------------------------------------- touch

    override fun onTouchEvent(event: MotionEvent): Boolean {
        // The cluster itself has no buttons; the rail is a child and handles its own touches.
        return true
    }

    // ------------------------------------------------------------------ colour

    private val BG = 0xFF05070A.toInt()
    private val INK = 0xFFE8EEF5.toInt()
    private val MUTED = 0xFF8A93A0.toInt()
    private val DIM = 0xFF5C646E.toInt()
    private val ACCENT = 0xFF2ED9FF.toInt()
    private val CELL_FILL = 0xF0121620.toInt()
    private val GHOST = 0xFF2A2F37.toInt()
    private val SEGMENT_OFF = 0xFF23262E.toInt()
    private val RIBBON_DARK = 0xFF141922.toInt()
    private val SPEED_INK = 0xFFFFD24A.toInt()

    private val VALUE_COOLANT = 0xFF3FD9F0.toInt()
    private val VALUE_OIL = 0xFFFFB347.toInt()
    private val VALUE_ATF = 0xFF5AA8FF.toInt()
    private val VALUE_DPF = 0xFFFF8A1F.toInt()
    private val VALUE_FUEL = 0xFF6BE36B.toInt()
    private val VALUE_NEUTRAL = 0xFFE8EEF5.toInt()
}
