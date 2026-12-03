package com.hyteck.bmwf07launcher.ui

import android.graphics.Canvas
import android.graphics.Paint

/**
 * v5.0 — the two shared pieces of the F1 look that the top strip of the iDrive home and the M
 * Sport cluster both use: the neon gradient and its blend, the sport lean, and the centred text
 * both of them draw.
 *
 * The stops are the ones the user confirmed in the v4.21 HUD (`#00E5FF → #00FF88 → #FFE600 →
 * #FF5E00 → #FF0038`), so a gauge on the home screen fills with exactly the colour it fills with
 * on the split screen's bar.
 */
internal object F1 {

    val STOPS = intArrayOf(
        0xFF00E5FF.toInt(),
        0xFF00FF88.toInt(),
        0xFFFFE600.toInt(),
        0xFFFF5E00.toInt(),
        0xFFFF0038.toInt()
    )

    /**
     * The forward lean of every label and number (the user's `textSkewX` request of 2026-12-04):
     * the sport face reads as an M gauge instead of a system font.
     */
    const val SKEW = -0.15f

    /** Colour at [t] (0..1) along the neon gradient. */
    fun gradient(t: Float): Int {
        val clamped = t.coerceIn(0f, 1f) * (STOPS.size - 1)
        val index = clamped.toInt().coerceAtMost(STOPS.size - 2)
        return blend(STOPS[index], STOPS[index + 1], clamped - index)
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
