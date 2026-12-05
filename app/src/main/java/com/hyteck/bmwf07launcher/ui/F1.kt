package com.hyteck.bmwf07launcher.ui

import android.graphics.Canvas
import android.graphics.Paint

/**
 * v5.0 — the two shared pieces of the F1 look that the top strip of the iDrive home and the M
 * Sport cluster both use: the neon gradient and its blend, the sport lean, and the centred text
 * both of them draw.
 *
 * v5.4 (2026-12-04): the user asked for the gauges to *show* the difference —
 * *"게이지에서 색깔을 좀더 많이 넣어서 속도가 조금만 올라가도 차이가 느껴지게 바꿔 게이지 모두"* — so
 * the five stops the v4.21 bar used are replaced by an eight-stop spectrum that spends most of its
 * length on the range a car actually drives in: the first five stops (deep blue → sky → cyan →
 * emerald → gold) cover 0 … 56 % of a gauge, which is 0 … 145 km/h and 0 … 3,000 rpm here. A
 * change of 15 km/h is a visible shift of hue instead of a barely moved dot on one long ramp.
 */
internal object F1 {

    /** The gauge spectrum, from the bottom of a scale to its top. */
    val STOPS = intArrayOf(
        0xFF0055FF.toInt(), // 0.00  deep blue
        0xFF00B4FF.toInt(), // 0.14  M sky blue
        0xFF00F0D4.toInt(), // 0.28  cyan
        0xFF44EE55.toInt(), // 0.42  emerald / lime
        0xFFFFD000.toInt(), // 0.56  gold yellow
        0xFFFF6A00.toInt(), // 0.72  orange
        0xFFFF1E38.toInt(), // 0.86  M red
        0xFFD50055.toInt()  // 1.00  hot purple-red
    )

    /** Where each of [STOPS] sits on the scale (0..1) — the stops are not evenly spaced. */
    val STOP_POSITIONS = floatArrayOf(0f, 0.14f, 0.28f, 0.42f, 0.56f, 0.72f, 0.86f, 1f)

    /** Speed ribbon (0..260 km/h): enters orange at 80 km/h (0.31) and red by 117 km/h (0.45). */
    val SPEED_STOP_POSITIONS = floatArrayOf(0f, 0.07f, 0.14f, 0.20f, 0.25f, 0.31f, 0.45f, 1f)

    /** RPM ribbon (0..5500 rpm): enters orange at 2,500 rpm (0.45) and red by 3,300 rpm (0.60). */
    val RPM_STOP_POSITIONS = floatArrayOf(0f, 0.10f, 0.20f, 0.29f, 0.37f, 0.45f, 0.60f, 1f)

    /**
     * The forward lean of every label and number (the user's `textSkewX` request of 2026-12-04):
     * the sport face reads as an M gauge instead of a system font.
     */
    const val SKEW = -0.15f

    /**
     * Colour at [t] (0..1) along the gauge spectrum.
     *
     * The stops sit where [STOP_POSITIONS] puts them, not at a fixed step, so the tint moves with
     * the reading the way the spectrum above was laid out.
     */
    fun gradient(t: Float, positions: FloatArray = STOP_POSITIONS): Int {
        val clamped = t.coerceIn(0f, 1f)
        var index = 0
        while (index < positions.size - 2 && clamped > positions[index + 1]) index++
        val span = positions[index + 1] - positions[index]
        val local = if (span <= 0f) 0f else (clamped - positions[index]) / span
        return blend(STOPS[index], STOPS[index + 1], local)
    }

    fun blend(from: Int, to: Int, t: Float): Int {
        val a = ((from ushr 24 and 0xFF) + ((to ushr 24 and 0xFF) - (from ushr 24 and 0xFF)) * t).toInt()
        val r = ((from shr 16 and 0xFF) + ((to shr 16 and 0xFF) - (from shr 16 and 0xFF)) * t).toInt()
        val g = ((from shr 8 and 0xFF) + ((to shr 8 and 0xFF) - (from shr 8 and 0xFF)) * t).toInt()
        val b = ((from and 0xFF) + ((to and 0xFF) - (from and 0xFF)) * t).toInt()
        return (a shl 24) or (r shl 16) or (g shl 8) or b
    }

    /**
     * Draws [value] so that its optical centre — not its baseline — sits on (cx, cy).
     *
     * Both axes use [Paint.FontMetrics]: vertically the baseline is placed half the text's ink
     * height below the centre, and horizontally the little push a leaned run gets from
     * `textSkewX` (the top of every glyph moves right, so the run is moved back by half of it) is
     * compensated. A rail entry, a quick-bar chip and a telemetry cell therefore all read as
     * exactly centred (the user's 2026-12-04 request).
     */
    fun centeredText(canvas: Canvas, paint: Paint, value: String, cx: Float, cy: Float) {
        val fm = paint.fontMetrics
        val baseline = cy - (fm.ascent + fm.descent) / 2f
        val lean = -paint.textSkewX * (fm.ascent + fm.descent) / 2f
        val align = paint.textAlign
        paint.textAlign = Paint.Align.CENTER
        canvas.drawText(value, cx + lean, baseline, paint)
        paint.textAlign = align
    }

    /** tan(28.3°) = 28 / 52 — the lean of every parallelogram in the F1 language. */
    const val SLANT = 0.5385f
}
