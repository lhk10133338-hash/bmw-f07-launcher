package com.hyteck.bmwf07launcher.ui

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Shader
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.hypot

/**
 * v5.15 (2026-12-06) — the approved glow, kept as a picture so the GPU can draw it.
 *
 * v5.14 moved the cluster off `LAYER_TYPE_SOFTWARE` (the whole 2560×720 screen was being
 * rasterised on the CPU every frame of a needle sweep) and replaced each `BlurMaskFilter` with
 * stacked translucent strokes and rectangles. A hardware canvas ignores a mask filter, so the two
 * soft lights of the approved look — the lightsabre's bloom and the shift lights' halo — came out
 * as **hard-edged bands**: on the v5.14 preview the needle's glow is three red rectangles with a
 * crisp line along each, and every lit LED sits in a visible box (2026-12-06 verification).
 *
 * The answer is not to go back to the software layer: it is to soften **once**. A software canvas
 * still has `BlurMaskFilter`, so each shape is drawn there into a small `ARGB_8888` picture whose
 * alpha is the blurred light (white, so it can be tinted), and the screen then draws that picture —
 * one textured quad per layer, no blur, no per-frame rasterisation, and the same light v5.9 had.
 *
 *  - [sabre] — one layer of the needle: a white capsule with the v5.5 alpha ramp (bright to 85 %
 *    of its length, then out at the tip) and the layer's own blur. The picture is stretched along
 *    the line when drawn, so its cross-section keeps exactly the blur it was made with whatever
 *    length the ribbon gives.
 *  - [led] — the shift lights' halo: the wide `0x3F` blur of 12 px and the strong `0xAA` blur of
 *    5 px the v5.4 bar drew, composited into one alpha map.
 *
 * Both are tinted per draw by [tint], a `PorterDuffColorFilter(SRC_IN)` — the colour times the
 * picture's alpha, which is the same colour-and-opacity the old blurred draw used.
 */
internal object Glow {

    /**
     * One pre-rendered sabre layer.
     *
     * @property bitmap white light with the ramped alpha, the blur's room included.
     * @property length the line's length in the picture; a draw stretches along it.
     * @property padX horizontal margin before the line starts.
     * @property padY the line's own centre line, from the picture's top.
     */
    class Sabre(
        val bitmap: Bitmap,
        val length: Float,
        val padX: Float,
        val padY: Float
    )

    /** The shift lights' halo: a picture centred on one lit sliver. */
    class Led(val bitmap: Bitmap, val width: Float, val height: Float)

    private val sabres = HashMap<Int, Sabre>()
    private val tints = HashMap<Int, PorterDuffColorFilter>()

    /** [color] at the picture's own alpha — one filter per colour, made once. */
    fun tint(color: Int): PorterDuffColorFilter = tints.getOrPut(color) {
        PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN)
    }

    /**
     * A sabre layer of [width] px softened by [blur] px, the way v5.5 through v5.13 drew it.
     *
     * Its line is [SABRE_LEN] long with the v5.5 three-stop ramp; cached by width, because the
     * three layers of the needle are fixed.
     */
    fun sabre(width: Float, blur: Float): Sabre = sabres.getOrPut(width.toInt()) {
        // The blur has to fall to nothing inside the picture, or its own edge is a line: the pad
        // clears the capsule's own half-width and then leaves the blur its tail (σ ≈ blur/2, spent
        // by about 4 σ). A pad of only `2.2 × blur` cut the tail of the thin 1.5 px core and left a
        // faint rectangle around it on the preview.
        val pad = ceil(blur * 1.8f + 8f + width / 2f)
        val w = (SABRE_LEN + pad * 2f).toInt()
        val h = (width + pad * 2f).toInt()
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeWidth = width
            shader = LinearGradient(
                pad, 0f, pad + SABRE_LEN, 0f,
                intArrayOf(WHITE, WHITE, 0x00FFFFFF),
                floatArrayOf(0f, 0.85f, 1f),
                Shader.TileMode.CLAMP
            )
            maskFilter = BlurMaskFilter(blur, BlurMaskFilter.Blur.NORMAL)
        }
        canvas.drawLine(pad, h / 2f, pad + SABRE_LEN, h / 2f, paint)
        Sabre(bitmap, SABRE_LEN, pad, h / 2f)
    }

    /**
     * The shift lights' halo for a [cellW] × [height] sliver.
     *
     * v5.4 drew two blurred rectangles round the lit sliver — a wide halo spilling out of the
     * capsule and a strong glow hugging it. They are composited here exactly as they were drawn:
     * the wide one at `0x3F` of 12 px, then the strong one at `0xAA` of 5 px over it.
     */
    fun led(cellW: Float, height: Float): Led {
        val pad = ceil(12f * 2.2f + 2f)
        val w = (cellW + 14f + pad * 2f).toInt()
        val h = (height + 14f + pad * 2f).toInt()
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val cx = w / 2f
        val cy = h / 2f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = 0x3FFFFFFF
        paint.maskFilter = BlurMaskFilter(12f, BlurMaskFilter.Blur.NORMAL)
        canvas.drawRect(
            cx - cellW / 2f - 7f, cy - height / 2f - 7f,
            cx + cellW / 2f + 7f, cy + height / 2f + 7f, paint
        )
        paint.color = 0xAAFFFFFF.toInt()
        paint.maskFilter = BlurMaskFilter(5f, BlurMaskFilter.Blur.NORMAL)
        canvas.drawRect(
            cx - cellW / 2f - 2f, cy - height / 2f - 2f,
            cx + cellW / 2f + 2f, cy + height / 2f + 2f, paint
        )
        return Led(bitmap, w.toFloat(), h.toFloat())
    }

    /**
     * Draws one sabre layer from ([fromX], [fromY]) to ([toX], [toY]) in [color].
     *
     * The picture is turned to the line's own angle and stretched along it only, so the light
     * falls off across the blade exactly as it was blurred and the ramped tip stays proportional.
     */
    fun drawSabre(
        canvas: Canvas,
        layer: Sabre,
        fromX: Float,
        fromY: Float,
        toX: Float,
        toY: Float,
        color: Int,
        paint: Paint
    ) {
        val dx = toX - fromX
        val dy = toY - fromY
        val length = hypot(dx, dy)
        if (length <= 0.001f) return
        paint.colorFilter = tint(color)
        canvas.save()
        canvas.translate(fromX, fromY)
        canvas.rotate((atan2(dy, dx) * 180.0 / Math.PI).toFloat())
        canvas.scale(length / layer.length, 1f)
        canvas.translate(-layer.padX, -layer.padY)
        canvas.drawBitmap(layer.bitmap, 0f, 0f, paint)
        canvas.restore()
        paint.colorFilter = null
    }

    /** Draws the halo over the sliver whose top-left corner is ([left], [top]). */
    fun drawLed(
        canvas: Canvas,
        led: Led,
        left: Float,
        top: Float,
        cellW: Float,
        height: Float,
        color: Int,
        paint: Paint
    ) {
        paint.colorFilter = tint(color)
        canvas.drawBitmap(
            led.bitmap,
            left + cellW / 2f - led.width / 2f,
            top + height / 2f - led.height / 2f,
            paint
        )
        paint.colorFilter = null
    }

    private const val WHITE = 0xFFFFFFFF.toInt()

    /** How long the line inside a sabre picture is, in px — longer than any ribbon segment. */
    private const val SABRE_LEN = 200f
}
