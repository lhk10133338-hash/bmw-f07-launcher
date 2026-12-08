package com.hyteck.bmwf07launcher.ui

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
import android.util.Log
import android.view.View
import androidx.core.content.res.ResourcesCompat
import com.hyteck.bmwf07launcher.R
import com.hyteck.bmwf07launcher.obd.ObdLog
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * v4.21 — 상단 HUD 바. 사용자가 2026-12-03 확정한 F1 스타일 시안(v18)을 그대로 그린다.
 *
 * The bar is one custom view instead of a row of `TextView`s: the F1 layout is a set of
 * parallelograms at one fixed lean (tan θ = 28/52 ≈ 0.5385, 28.3°), a seven-segment font with a
 * faint `888` behind it and segmented gradient gauges. None of that maps onto a `LinearLayout`, and
 * a view that draws its own pixels also keeps the bar's cost to one `invalidate` per reading.
 *
 * ### What is drawn, left to right (all sizes are ratios of the bar height `h`, which is 72 px at
 * 2560×720 — see [TopHud] for how `h` is chosen)
 *
 *  - **8 equal cells** — `BATT | COOLANT | ENG OIL | ATF | BOOST | DPF | ECON | FUEL`, fixed width,
 *    so a value that grows a digit (`7.9` → `18.9`) never pushes its neighbour. A one-pixel
 *    separator is drawn at every cell boundary.
 *  - **clock** — Orbitron, hidden while a menu is open (v4.13's rule; the rest of the bar stays).
 *  - **BMW M 배지** — a wide parallelogram with a 3 px sky-blue border and the roundel + M stripes +
 *    `BMW Motorsport` logo inside it ([R.drawable.hud_badge_bmw], cropped out of the user's
 *    `hud_top_bar.png`, with the roundel's black ring keyed in as opaque so it never turns
 *    transparent).
 *  - **GEAR** — a small parallelogram of the same lean, `P/R/N/D1~D8/S1~S8`.
 *  - **SPEED / RPM** — DSEG7 italic digits with a faint `888` / `8888` ghost behind, and a
 *    segmented digital gauge (28 and 34 segments) in the F1 neon gradient
 *    `#00E5FF → #00FF88 → #FFE600 → #FF5E00 → #FF0038`.
 *
 * ### Touch
 *
 * The view is `clickable=false`, `focusable=false`, `focusableInTouchMode=false` and consumes
 * nothing (`onTouchEvent` is not overridden in a way that returns true), so a tap on the bar reaches
 * whatever launcher pane, handle, dock tile or list row is underneath — exactly the v4.13 contract.
 *
 * ### Missing data
 *
 * Every field of [HudReading] is nullable. A field the adapter has not answered is drawn as `--` in
 * the dim grey, and a gauge with no reading draws its unlit track only, so a car with the dongle
 * unplugged shows the full F1 bar with `--` values and never a collapsed or misaligned layout.
 */
class HudBarView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    /** Everything the bar shows. Immutable, so a redraw always draws one consistent reading. */
    var reading: HudReading = HudReading()
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    /** `PM 9:58` — empty while the clock is hidden by a menu. */
    var clockText: String = ""
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    /**
     * v5.30 (2026-12-09) — the split screen's overlay form: no bar, no logo, no badge/gear/speed.
     *
     * The user's *"위에 로고라인은 삭제하고 … 시계 베터리 연료 냉각수 dpf 만 투명바탕에 글자색은 기존꺼
     * 유지해서 위에 덮자"*: the same view, the same typefaces and the same value colours, drawn over
     * the panes instead of in a bar of its own. The clock gets a dark glass box ([drawCompact]) so it
     * reads at a glance; the four values stay on a transparent background.
     */
    var splitCompact: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    private val orbitron: Typeface =
        ResourcesCompat.getFont(context, R.font.orbitron) ?: Typeface.SANS_SERIF
    private val orbitronBold: Typeface = Typeface.create(orbitron, Typeface.BOLD)
    private val dseg: Typeface =
        ResourcesCompat.getFont(context, R.font.dseg7_modern_bold_italic) ?: orbitron

    private val badgeBitmap: Bitmap? = try {
        BitmapFactory.decodeResource(resources, R.drawable.hud_badge_bmw)
    } catch (e: Exception) {
        Log.w(TAG, "badge bitmap unavailable", e)
        null
    }

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { isSubpixelText = true }
    /** The badge logo is a down-scaled bitmap, so it needs filtering to stay smooth. */
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val logoRect = RectF()

    /** Scratch rectangle for the split overlay's clock box. */
    private val box = RectF()

    /** Set once per height; the paint sizes only change when the bar is re-measured. */
    private var appliedHeight = -1f

    private var labelSize = 10f
    private var valueSize = 28f
    private var unitSize = 15f
    private var unitGap = 3f
    private var clockSize = 40f
    private var digitSize = 46f
    private var gearSize = 30f
    private var gearLabelSize = 10f
    private var labelLong = 110f

    // ------------------------------------------------------------------ drawing

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w < 4f || h < 4f) return
        // v5.26 — the bar stands over every screen (the launcher and the settings screen both attach
        // it), so a throw in here was a crash wherever the driver was. It is reported once and the
        // frame is skipped.
        try {
            drawBar(canvas, w, h)
        } catch (t: Throwable) {
            reportDrawFailure(t)
        }
    }

    private fun drawBar(canvas: Canvas, w: Float, h: Float) {
        if (h != appliedHeight) {
            appliedHeight = h
            applySizes(h)
        }
        val s = h / BASE_HEIGHT

        // v5.30 — the split screen's form: everything the driver asked to keep, nothing else.
        if (splitCompact) {
            drawCompact(canvas, h, s)
            return
        }

        drawBackground(canvas, w, h, s)

        val m = measure(w, h)
        drawCells(canvas, m, h, s)
        drawClockText(canvas, m, h)
        drawBadge(canvas, m, s)
        drawGear(canvas, m, s)
        drawSpeed(canvas, m, h, s)
        drawRpm(canvas, m, h, s)
    }

    /** One line per exception kind, so a repeating draw fault does not flood the log. */
    private val drawFailures = HashSet<String>()

    private fun reportDrawFailure(error: Throwable) {
        if (!drawFailures.add(error.javaClass.simpleName)) return
        Log.w(TAG, "hud draw failed", error)
        ObdLog.add(
            "상단 HUD 그리기 실패 (${error.javaClass.simpleName}: ${error.message ?: ""})".take(200)
        )
    }

    private fun drawBackground(canvas: Canvas, w: Float, h: Float, s: Float) {
        fill.shader = null
        fill.color = BAR_BG
        canvas.drawRect(0f, 0f, w, h, fill)
        // 상단 1px 하이라이트 — the thin light line that makes the bar read as a raised panel.
        fill.color = TOP_HIGHLIGHT
        canvas.drawRect(0f, 0f, w, max(1f, s), fill)
        // 하단 2px 경계선 — sky-blue, the bar's only bright edge.
        fill.color = BOTTOM_EDGE
        canvas.drawRect(0f, h - max(2f, 2f * s), w, h, fill)
    }

    // ------------------------------------------------------------------- cells

    private fun drawCells(canvas: Canvas, m: Metrics, h: Float, s: Float) {
        for (index in 0 until CELL_COUNT) {
            drawCell(canvas, index, (index + 0.5f) * m.cellWidth, h, m.cellWidth)
        }
        // The separators come last so a long value never paints over one.
        fill.shader = null
        fill.color = SEPARATOR
        for (index in 1..CELL_COUNT) {
            val x = index * m.cellWidth
            canvas.drawRect(x, h * SEP_TOP, x + max(1f, s), h * SEP_BOTTOM, fill)
        }
    }

    /** One labelled value, centred on [center] — the bar's cells and the split overlay share it. */
    private fun drawCell(canvas: Canvas, index: Int, center: Float, h: Float, width: Float) {
        val baselineLabel = h * LABEL_BASELINE
        val baselineValue = h * VALUE_BASELINE
        val regen = index == CELL_DPF && reading.regen
        val label = if (regen) "DPF REGEN" else CELL_LABELS[index]
        text.typeface = orbitron
        text.textSize = labelSize * (if (regen && width < labelLong) 0.82f else 1f)
        text.letterSpacing = if (regen) 0.06f else LABEL_TRACKING
        text.textAlign = Paint.Align.CENTER
        text.color = if (regen) REGEN else LABEL
        canvas.drawText(label, center, baselineLabel, text)

        val runs = when (index) {
            CELL_BATT -> runs(reading.battery?.let { "%.1f".format(it) }, "V", VALUE_BATT)
            CELL_COOLANT -> runs(reading.coolant?.toString(), "°C", VALUE_COOLANT)
            CELL_OIL -> runs(reading.oil?.toString(), "°C", VALUE_OIL)
            CELL_ATF -> runs(reading.atf?.toString(), "°C", VALUE_ATF)
            CELL_BOOST -> runs(reading.boostBar?.let { "%.1f".format(it) }, "bar", VALUE_BOOST)
            CELL_DPF -> runs(reading.dpfGrams?.toString(), "g", if (regen) REGEN else VALUE_DPF)
            CELL_ECON -> runs(reading.econKmL?.let { "%.1f".format(it) }, "km/L", VALUE_ECON)
            else -> runs(reading.fuelPct?.toString(), "%", VALUE_FUEL)
        }
        drawRuns(canvas, runs, center, baselineValue)
    }

    /**
     * v5.30 — the split screen's top line: the clock in its own glass box, then `BATT · FUEL ·
     * COOLANT · DPF` on nothing at all.
     *
     * The row starts where the panes start (right of the 104 px rail and its 12 px gap) and is laid
     * out in ratios of the bar height, so it is the F1 bar's own typography at the same size — only
     * the bar, the logo, the badge and the instrument cells are gone.
     */
    private fun drawCompact(canvas: Canvas, h: Float, s: Float) {
        val startX = h * COMPACT_START
        val boxW = h * COMPACT_CLOCK_W
        val boxH = h * COMPACT_CLOCK_H
        val boxTop = (h - boxH) / 2f
        box.set(startX, boxTop, startX + boxW, boxTop + boxH)
        fill.shader = null
        fill.color = COMPACT_CLOCK_FILL
        canvas.drawRoundRect(box, h * COMPACT_CLOCK_R, h * COMPACT_CLOCK_R, fill)
        stroke.color = COMPACT_CLOCK_EDGE
        stroke.strokeWidth = max(1f, 1.3f * s)
        canvas.drawRoundRect(box, h * COMPACT_CLOCK_R, h * COMPACT_CLOCK_R, stroke)

        if (clockText.isNotEmpty()) {
            text.typeface = orbitron
            text.textSize = clockSize
            text.letterSpacing = 0.01f
            text.textAlign = Paint.Align.CENTER
            text.color = CLOCK
            canvas.drawText(
                clockText,
                startX + boxW / 2f,
                h * 0.5f - (text.ascent() + text.descent()) / 2f,
                text
            )
        }

        val cellW = h * COMPACT_CELL_W
        var center = startX + boxW + h * COMPACT_GAP + cellW / 2f
        for (index in COMPACT_CELLS) {
            drawCell(canvas, index, center, h, cellW)
            center += cellW
        }
    }

    /** One value: the number (or `--`) and its unit, drawn together and centred. */
    private fun runs(value: String?, unit: String, color: Int): NumberRuns {
        // A value that has not been read yet is drawn in the dim grey, never in the colour that
        // would make `--` look like a reading.
        val hasValue = value != null
        return NumberRuns(value ?: "--", hasValue, unit, if (hasValue) color else DIM)
    }

    private fun drawRuns(canvas: Canvas, runs: NumberRuns, center: Float, baseline: Float) {
        text.textAlign = Paint.Align.LEFT
        text.letterSpacing = 0f
        // v5.0 fix (2026-12-04): a cell value is a number with a unit (`14.2`, `1.2`, `92`). DSEG7
        // has no advance on `.`, so `1.2` and `14.2` were drawn as `12` and `142`; the cells are
        // Orbitron now. The segment face stays on SPEED and RPM, which are whole numbers.
        text.typeface = orbitronBold
        text.textSize = if (runs.hasValue) valueSize else valueSize * 0.78f
        text.color = runs.color
        val numberWidth = text.measureText(runs.number)
        text.typeface = orbitron
        text.textSize = unitSize
        val unitWidth = text.measureText(runs.unit)
        val gap = if (runs.hasValue) unitGap else valueSize * 0.10f
        val total = numberWidth + gap + unitWidth
        val left = center - total / 2f

        text.typeface = orbitronBold
        text.textSize = if (runs.hasValue) valueSize else valueSize * 0.78f
        text.color = runs.color
        canvas.drawText(runs.number, left, baseline, text)
        text.typeface = orbitron
        text.textSize = unitSize
        text.color = if (runs.hasValue) UNIT else DIM
        canvas.drawText(runs.unit, left + numberWidth + gap, baseline, text)
    }

    // ------------------------------------------------------------------- clock

    private fun drawClockText(canvas: Canvas, m: Metrics, h: Float) {
        if (clockText.isEmpty()) return
        text.typeface = orbitron
        text.textSize = clockSize
        text.letterSpacing = 0.01f
        text.textAlign = Paint.Align.RIGHT
        text.color = CLOCK
        canvas.drawText(clockText, m.clockRight, h * 0.5f - (text.ascent() + text.descent()) / 2f, text)
    }

    // ------------------------------------------------------------------- badge

    private fun drawBadge(canvas: Canvas, m: Metrics, s: Float) {
        val top = m.badgeTop
        val bottom = m.badgeBottom
        val left = m.badgeLeft
        val shift = (bottom - top) * SLANT
        path.reset()
        path.moveTo(left, bottom)
        path.lineTo(left + m.badgeWidth, bottom)
        path.lineTo(left + m.badgeWidth + shift, top)
        path.lineTo(left + shift, top)
        path.close()

        fill.shader = LinearGradient(
            left, 0f, left + m.badgeWidth + shift, 0f,
            BADGE_FILL_LEFT, BADGE_FILL_RIGHT, Shader.TileMode.CLAMP
        )
        canvas.drawPath(path, fill)
        fill.shader = null
        stroke.color = BADGE_EDGE
        stroke.strokeWidth = max(2f, 2.6f * s)
        canvas.drawPath(path, stroke)

        val bitmap = badgeBitmap ?: return
        val logoHeight = (bottom - top) * 0.90f
        val logoWidth = logoHeight * bitmap.width / bitmap.height
        val centerX = left + (m.badgeWidth + shift) / 2f
        // The logo itself stands upright in the slanted frame, as it does on the car's own badge.
        logoRect.set(
            centerX - logoWidth / 2f,
            top + ((bottom - top) - logoHeight) / 2f,
            centerX + logoWidth / 2f,
            top + ((bottom - top) + logoHeight) / 2f
        )
        canvas.drawBitmap(bitmap, null, logoRect, bitmapPaint)
    }

    // -------------------------------------------------------------------- gear

    private fun drawGear(canvas: Canvas, m: Metrics, s: Float) {
        val top = m.gearTop
        val bottom = m.gearBottom
        val shift = (bottom - top) * SLANT
        path.reset()
        path.moveTo(m.gearLeft, bottom)
        path.lineTo(m.gearLeft + m.gearWidth, bottom)
        path.lineTo(m.gearLeft + m.gearWidth + shift, top)
        path.lineTo(m.gearLeft + shift, top)
        path.close()
        fill.shader = LinearGradient(
            m.gearLeft, 0f, m.gearLeft + m.gearWidth + shift, 0f,
            GEAR_FILL_LEFT, GEAR_FILL_RIGHT, Shader.TileMode.CLAMP
        )
        canvas.drawPath(path, fill)
        fill.shader = null
        stroke.color = GEAR_EDGE
        stroke.strokeWidth = max(1.5f, 2f * s)
        canvas.drawPath(path, stroke)

        val gear = reading.gear
        val color = gearColor(gear)
        val centerX = m.gearLeft + (m.gearWidth + shift) / 2f
        text.typeface = orbitron
        text.textSize = gearLabelSize
        text.letterSpacing = 0.10f
        text.textAlign = Paint.Align.CENTER
        text.color = LABEL
        canvas.drawText("GEAR", centerX, top + (bottom - top) * 0.30f, text)

        text.typeface = orbitronBold
        text.textSize = gearSize
        text.letterSpacing = 0.06f
        text.color = color
        canvas.drawText(
            gear ?: "--",
            centerX,
            top + (bottom - top) * 0.875f,
            text
        )
    }

    private fun gearColor(gear: String?): Int = when {
        gear == null -> DIM
        gear.startsWith("S") -> GEAR_SPORT
        gear == "R" -> GEAR_REVERSE
        gear == "N" || gear == "P" -> GEAR_NEUTRAL
        else -> GEAR_DRIVE
    }

    // ------------------------------------------------------------------- speed

    private fun drawSpeed(canvas: Canvas, m: Metrics, h: Float, s: Float) {
        text.typeface = orbitron
        text.textSize = labelSize
        text.letterSpacing = LABEL_TRACKING
        text.textAlign = Paint.Align.LEFT
        text.color = LABEL
        canvas.drawText("SPEED", m.speedDigitsLeft, h * LABEL_BASELINE, text)

        val speed = reading.speedKph
        val ratio = speed?.let { (it / SPEED_FULL).coerceIn(0f, 1f) } ?: 0f
        drawSevenSeg(
            canvas,
            value = speed?.toString(),
            ghost = "888",
            left = m.speedDigitsLeft,
            baseline = m.digitBaseline,
            color = gradient(ratio)
        )

        text.typeface = orbitron
        text.textSize = unitSize
        text.letterSpacing = 0f
        text.textAlign = Paint.Align.LEFT
        text.color = UNIT
        canvas.drawText("km/h", m.kmhLeft, m.digitBaseline - valueSize * 0.06f, text)

        drawSegments(canvas, m.speedBarLeft, m.speedBarTop, m.speedBarBottom, m.speedBarWidth, 28, ratio)
        drawSeparator(canvas, m.speedSeparator, h, s)
    }

    private fun drawRpm(canvas: Canvas, m: Metrics, h: Float, s: Float) {
        text.typeface = orbitron
        text.textSize = labelSize
        text.letterSpacing = LABEL_TRACKING
        text.textAlign = Paint.Align.LEFT
        text.color = LABEL
        canvas.drawText("RPM", m.rpmDigitsLeft, h * LABEL_BASELINE, text)

        val rpm = reading.rpm
        val ratio = rpm?.let { (it / RPM_FULL).coerceIn(0f, 1f) } ?: 0f
        drawSevenSeg(
            canvas,
            value = rpm?.toString(),
            ghost = "8888",
            left = m.rpmDigitsLeft,
            baseline = m.digitBaseline,
            color = gradient(ratio)
        )

        drawSegments(canvas, m.rpmBarLeft, m.rpmBarTop, m.rpmBarBottom, m.rpmBarWidth, 34, ratio)
        drawSeparator(canvas, m.rpmSeparator, h, s)
    }

    /** The faint `888` / `8888` behind the digits, then the reading itself. */
    private fun drawSevenSeg(
        canvas: Canvas,
        value: String?,
        ghost: String,
        left: Float,
        baseline: Float,
        color: Int
    ) {
        text.textAlign = Paint.Align.LEFT
        text.letterSpacing = 0f
        text.typeface = dseg
        text.textSize = digitSize
        text.color = GHOST
        canvas.drawText(ghost, left, baseline, text)
        if (value == null) {
            text.typeface = orbitron
            text.textSize = digitSize * 0.62f
            text.color = DIM
            canvas.drawText("--", left, baseline, text)
            return
        }
        text.typeface = dseg
        text.textSize = digitSize
        text.color = color
        canvas.drawText(value, left, baseline, text)
    }

    /** One segmented gauge: parallelograms leaning at the same 28.3° as the badge. */
    private fun drawSegments(
        canvas: Canvas,
        left: Float,
        top: Float,
        bottom: Float,
        width: Float,
        segments: Int,
        ratio: Float
    ) {
        val shift = (bottom - top) * SLANT
        val pitch = width / segments
        val segmentWidth = pitch * 0.84f
        val lit = (ratio * segments).roundToInt().coerceIn(0, segments)
        fill.shader = null
        for (index in 0 until segments) {
            val x = left + index * pitch
            path.reset()
            path.moveTo(x, bottom)
            path.lineTo(x + segmentWidth, bottom)
            path.lineTo(x + segmentWidth + shift, top)
            path.lineTo(x + shift, top)
            path.close()
            fill.color = if (index < lit) gradient(index / (segments - 1f)) else SEGMENT_OFF
            canvas.drawPath(path, fill)
        }
    }

    private fun drawSeparator(canvas: Canvas, x: Float, h: Float, s: Float) {
        fill.shader = null
        fill.color = SEPARATOR
        canvas.drawRect(x, h * SEP_TOP, x + max(1f, s), h * SEP_BOTTOM, fill)
    }

    // ---------------------------------------------------------------- geometry

    /**
     * Where every element sits, measured from the right edge so the F1 group never moves when a
     * value's digit count changes; the left cells then take whatever is left, in eight equal parts.
     */
    private fun measure(w: Float, h: Float): Metrics {
        val m = Metrics()
        val barTop = h * BAR_TOP
        val barBottom = h * BAR_BOTTOM

        m.badgeTop = h * BADGE_TOP
        m.badgeBottom = h * BADGE_BOTTOM
        m.badgeWidth = h * BADGE_WIDTH
        m.gearTop = (h - h * GEAR_HEIGHT) / 2f
        m.gearBottom = m.gearTop + h * GEAR_HEIGHT
        m.gearWidth = h * GEAR_WIDTH

        m.rpmBarWidth = h * RPM_BAR_WIDTH
        m.rpmBarTop = barTop
        m.rpmBarBottom = barBottom
        m.rpmBarLeft = w - h * RIGHT_MARGIN - m.rpmBarWidth

        text.typeface = dseg
        text.textSize = digitSize
        text.letterSpacing = 0f
        val rpmDigitsWidth = text.measureText("8888")
        m.rpmDigitsLeft = m.rpmBarLeft - h * DIGITS_TO_BAR - rpmDigitsWidth
        m.rpmSeparator = m.rpmDigitsLeft - h * SEPARATOR_GAP

        m.speedBarWidth = h * SPEED_BAR_WIDTH
        val speedBarRight = m.rpmSeparator - h * SEPARATOR_GAP_RIGHT
        m.speedBarLeft = speedBarRight - m.speedBarWidth
        m.speedBarTop = barTop
        m.speedBarBottom = barBottom

        text.typeface = orbitron
        text.textSize = unitSize
        text.letterSpacing = 0f
        val kmhWidth = text.measureText("km/h")
        m.kmhLeft = m.speedBarLeft - h * KMH_TO_BAR - kmhWidth

        text.typeface = dseg
        text.textSize = digitSize
        val speedDigitsWidth = text.measureText("888")
        m.speedDigitsRight = m.kmhLeft - h * DIGITS_TO_KMH
        m.speedDigitsLeft = m.speedDigitsRight - speedDigitsWidth
        m.speedSeparator = m.speedDigitsLeft - h * SEPARATOR_GAP

        m.gearLeft = m.speedSeparator - h * GEAR_TO_SEPARATOR - m.gearWidth -
            (m.gearBottom - m.gearTop) * SLANT
        // The badge's bottom-right corner sits just left of the gear box's bottom-left one; its top
        // edge leans further right by the same shift as everything else.
        m.badgeLeft = m.gearLeft - h * GEAR_TO_BADGE - m.badgeWidth

        text.typeface = orbitron
        text.textSize = clockSize
        text.letterSpacing = 0.01f
        val clockWidth = text.measureText("PM 12:59")
        m.clockRight = m.badgeLeft - h * CLOCK_TO_BADGE
        m.clockLeft = m.clockRight - clockWidth

        val cellsRight = m.clockLeft - h * CELLS_TO_CLOCK
        m.cellWidth = max(1f, cellsRight / CELL_COUNT)
        m.digitBaseline = barBottom - digitSize * DSEG_BASELINE_TUNE
        return m
    }

    private fun applySizes(h: Float) {
        labelSize = h * LABEL_SIZE
        valueSize = h * VALUE_SIZE
        unitSize = h * UNIT_SIZE
        unitGap = h * UNIT_GAP
        clockSize = h * CLOCK_SIZE
        digitSize = h * DIGIT_SIZE
        gearSize = h * GEAR_SIZE
        gearLabelSize = h * GEAR_LABEL_SIZE
        labelLong = h * LABEL_LONG
    }

    private class Metrics {
        var badgeLeft = 0f
        var badgeTop = 0f
        var badgeBottom = 0f
        var badgeWidth = 0f
        var gearLeft = 0f
        var gearTop = 0f
        var gearBottom = 0f
        var gearWidth = 0f
        var clockLeft = 0f
        var clockRight = 0f
        var cellWidth = 0f
        var rpmBarLeft = 0f
        var rpmBarWidth = 0f
        var rpmBarTop = 0f
        var rpmBarBottom = 0f
        var rpmDigitsLeft = 0f
        var rpmSeparator = 0f
        var speedBarLeft = 0f
        var speedBarWidth = 0f
        var speedBarTop = 0f
        var speedBarBottom = 0f
        var kmhLeft = 0f
        var speedDigitsLeft = 0f
        var speedDigitsRight = 0f
        var speedSeparator = 0f
        var digitBaseline = 0f
    }

    private class NumberRuns(
        val number: String,
        val hasValue: Boolean,
        val unit: String,
        val color: Int
    )

    // ------------------------------------------------------------------ colours

    private fun gradient(t: Float): Int {
        val clamped = t.coerceIn(0f, 1f) * (F1_STOPS.size - 1)
        val index = clamped.toInt().coerceAtMost(F1_STOPS.size - 2)
        return blend(F1_STOPS[index], F1_STOPS[index + 1], clamped - index)
    }

    private fun blend(from: Int, to: Int, t: Float): Int {
        val a = ((from ushr 24 and 0xFF) + ((to ushr 24 and 0xFF) - (from ushr 24 and 0xFF)) * t).toInt()
        val r = ((from shr 16 and 0xFF) + ((to shr 16 and 0xFF) - (from shr 16 and 0xFF)) * t).toInt()
        val g = ((from shr 8 and 0xFF) + ((to shr 8 and 0xFF) - (from shr 8 and 0xFF)) * t).toInt()
        val b = ((from and 0xFF) + ((to and 0xFF) - (from and 0xFF)) * t).toInt()
        return (a shl 24) or (r shl 16) or (g shl 8) or b
    }

    companion object {
        private const val TAG = "MNHud"

        /** The mockup's bar height; every constant below is a ratio of it. */
        private const val BASE_HEIGHT = 72f

        /** tan(28.3°) = 28 / 52 — the one lean used by the badge, the gear box and both gauges. */
        const val SLANT = 0.5385f

        private const val CELL_COUNT = 8
        private const val CELL_BATT = 0
        private const val CELL_COOLANT = 1
        private const val CELL_OIL = 2
        private const val CELL_ATF = 3
        private const val CELL_BOOST = 4
        private const val CELL_DPF = 5
        private const val CELL_ECON = 6
        private const val CELL_FUEL = 7

        private val CELL_LABELS = arrayOf(
            "BATT", "COOLANT", "ENG OIL", "ATF", "BOOST", "DPF", "ECON", "FUEL"
        )

        /** 300 km/h and 6500 rpm fill the gauges; the mockup's 118 / 4200 land where it shows them. */
        private const val SPEED_FULL = 300f
        private const val RPM_FULL = 6500f

        private const val BAR_TOP = 0.165f
        private const val BAR_BOTTOM = 0.862f
        private const val BADGE_TOP = 0.040f
        private const val BADGE_BOTTOM = 0.930f
        private const val BADGE_WIDTH = 3.33f
        private const val GEAR_WIDTH = 1.58f
        private const val GEAR_HEIGHT = 0.667f
        private const val RIGHT_MARGIN = 0.75f
        private const val SPEED_BAR_WIDTH = 3.64f
        private const val RPM_BAR_WIDTH = 4.58f
        private const val DIGITS_TO_BAR = 0.42f
        private const val DIGITS_TO_KMH = 0.26f
        private const val KMH_TO_BAR = 0.10f
        private const val SEPARATOR_GAP = 0.55f
        private const val SEPARATOR_GAP_RIGHT = 0.30f
        private const val GEAR_TO_SEPARATOR = 0.26f
        private const val GEAR_TO_BADGE = 0.06f
        private const val CLOCK_TO_BADGE = 0.46f
        private const val CELLS_TO_CLOCK = 0.30f

        private const val LABEL_BASELINE = 0.333f
        private const val VALUE_BASELINE = 0.720f
        private const val LABEL_SIZE = 0.125f
        private const val VALUE_SIZE = 0.265f
        private const val UNIT_SIZE = 0.160f
        private const val UNIT_GAP = 0.035f
        private const val LABEL_TRACKING = 0.10f
        private const val CLOCK_SIZE = 0.420f
        private const val DIGIT_SIZE = 0.460f
        private const val GEAR_SIZE = 0.460f
        private const val GEAR_LABEL_SIZE = 0.125f
        private const val LABEL_LONG = 1.55f
        private const val DSEG_BASELINE_TUNE = 0.020f
        private const val SEP_TOP = 0.20f
        private const val SEP_BOTTOM = 0.80f

        private val F1_STOPS = intArrayOf(
            0xFF00E5FF.toInt(),
            0xFF00FF88.toInt(),
            0xFFFFE600.toInt(),
            0xFFFF5E00.toInt(),
            0xFFFF0038.toInt()
        )

        private val BAR_BG = 0xD740444C.toInt()
        private val TOP_HIGHLIGHT = 0x23FFFFFF
        private val BOTTOM_EDGE = 0x6E78AADC.toInt()
        private val SEPARATOR = 0x37FFFFFF
        private val LABEL = 0xFF9AA1AC.toInt()
        private val UNIT = 0xFFA9B2BD.toInt()
        private val CLOCK = 0xF5FFFFFF.toInt()
        private val GHOST = 0xFF33373D.toInt()
        private val DIM = 0xFF6E7681.toInt()
        private val SEGMENT_OFF = 0xFF33373D.toInt()

        /** v5.30 — the split overlay: where it starts, its clock box and its four cells. */
        private const val COMPACT_START = 1.72f      // 124 px of 2560 at the 72 px bar
        private const val COMPACT_CLOCK_W = 2.55f
        private const val COMPACT_CLOCK_H = 0.80f
        private const val COMPACT_CLOCK_R = 0.17f
        private const val COMPACT_GAP = 0.42f
        private const val COMPACT_CELL_W = 2.95f

        /** The four values the split screen keeps, in the user's own order. */
        private val COMPACT_CELLS = intArrayOf(CELL_BATT, CELL_FUEL, CELL_COOLANT, CELL_DPF)

        private val COMPACT_CLOCK_FILL = 0xB80A0E12.toInt()
        private val COMPACT_CLOCK_EDGE = 0x8054C8E8.toInt()

        private val VALUE_BATT = 0xFFFFFFFF.toInt()
        private val VALUE_COOLANT = 0xFFFFFFFF.toInt()
        private val VALUE_OIL = 0xFFF2C14E.toInt()
        private val VALUE_ATF = 0xFF74C4EF.toInt()
        private val VALUE_BOOST = 0xFF00DFFF.toInt()
        private val VALUE_DPF = 0xFF69E6A4.toInt()
        private val VALUE_ECON = 0xFFC6E86A.toInt()
        private val VALUE_FUEL = 0xFFFFFFFF.toInt()
        private val REGEN = 0xFFFF8A1E.toInt()

        private val BADGE_FILL_LEFT = 0xD25C626E.toInt()
        private val BADGE_FILL_RIGHT = 0xF00E1118.toInt()
        private val BADGE_EDGE = 0xF538AFF0.toInt()
        private val GEAR_FILL_LEFT = 0xE0232831.toInt()
        private val GEAR_FILL_RIGHT = 0xF00E1118.toInt()
        private val GEAR_EDGE = 0xF038AFF0.toInt()
        private val GEAR_DRIVE = 0xFF00E5FF.toInt()
        private val GEAR_SPORT = 0xFFFF5E00.toInt()
        private val GEAR_REVERSE = 0xFFFFE600.toInt()
        private val GEAR_NEUTRAL = 0xFFE6F2F8.toInt()
    }
}
