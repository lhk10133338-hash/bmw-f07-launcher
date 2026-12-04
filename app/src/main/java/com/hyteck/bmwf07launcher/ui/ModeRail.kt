package com.hyteck.bmwf07launcher.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import androidx.core.content.res.ResourcesCompat
import com.hyteck.bmwf07launcher.R
import kotlin.math.min

/**
 * v5.0 — the slim mode rail of the iDrive home and the M Sport cluster (2026-12-04).
 *
 * Six one-touch entries, drawn in the glass rail the user's concept shows (104 design px wide,
 * widened from 84 at the user's request of 2026-12-04 so the labels read at a glance from the
 * driver's seat):
 *
 *  - **HOME**  — the iDrive 8.5 zero-layer home (live Naver Map + QuickSelect cards)
 *  - **SPLIT** — the v4.21 split screen, unchanged
 *  - **NAVI**  — bring the live map / navigation forward
 *  - **CAR**   — the M Sport cluster
 *  - **APPS**  — the app drawer
 *  - **SET**   — the launcher settings
 *
 * The rail draws its own icons instead of shipping six bitmaps: they are a dozen primitives each,
 * which keeps the APK small and lets every icon take the selected tint without a second asset.
 * The view works in its own measured pixels, so the caller can lay it out at any size and the
 * picture stays the same proportions.
 */
class ModeRail @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    enum class Item(val label: String) {
        HOME("HOME"),
        SPLIT("SPLIT"),
        NAVI("NAVI"),
        CAR("CAR"),
        APPS("APPS"),
        SET("SET")
    }

    /** Highlighted entry (the screen the user is on). */
    var selected: Item? = Item.HOME
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    var onPick: ((Item) -> Unit)? = null

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { isSubpixelText = true }
    private val path = Path()
    private val box = RectF()

    private val orbitron: Typeface =
        ResourcesCompat.getFont(context, R.font.orbitron) ?: Typeface.SANS_SERIF
    private val orbitronBold: Typeface = Typeface.create(orbitron, Typeface.BOLD)

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w < 4f || h < 4f) return

        // The rail itself: dark glass with one hairline, the same material as the cards.
        box.set(0f, 0f, w, h)
        fill.color = RAIL_FILL
        canvas.drawRoundRect(box, w * 0.20f, w * 0.20f, fill)
        stroke.color = RAIL_EDGE
        stroke.strokeWidth = 1.4f
        canvas.drawRoundRect(box, w * 0.20f, w * 0.20f, stroke)

        val slot = h / Item.entries.size
        val iconSize = min(w * 0.44f, slot * 0.32f)
        for ((index, item) in Item.entries.withIndex()) {
            val centerY = slot * index + slot / 2f
            val on = item == selected
            if (on) {
                box.set(w * 0.09f, centerY - slot * 0.44f, w * 0.91f, centerY + slot * 0.44f)
                fill.color = SELECTED_FILL
                canvas.drawRoundRect(box, w * 0.14f, w * 0.14f, fill)
                fill.color = ACCENT
                canvas.drawRoundRect(
                    w * 0.045f, centerY - slot * 0.24f,
                    w * 0.075f, centerY + slot * 0.24f,
                    w * 0.02f, w * 0.02f, fill
                )
            }
            val ink = if (on) ACCENT else IDLE
            drawIcon(canvas, item, w / 2f, centerY - slot * 0.16f, iconSize, ink)

            // Bold and leaned, and centred on the slot with the font metrics — the label's own
            // ink box, not its baseline, sits on the entry's centre line.
            text.typeface = orbitronBold
            text.textSize = w * 0.165f
            text.letterSpacing = 0.04f
            text.textSkewX = F1.SKEW
            text.color = if (on) ACCENT else LABEL
            F1.centeredText(canvas, text, item.label, w / 2f, centerY + slot * 0.28f)
        }
    }

    private fun drawIcon(canvas: Canvas, item: Item, cx: Float, cy: Float, size: Float, color: Int) {
        val r = size / 2f
        fill.color = color
        fill.style = Paint.Style.FILL
        stroke.color = color
        stroke.strokeWidth = size * 0.09f
        when (item) {
            Item.HOME -> {
                path.reset()
                path.moveTo(cx - r, cy - r * 0.05f)
                path.lineTo(cx, cy - r)
                path.lineTo(cx + r, cy - r * 0.05f)
                path.lineTo(cx + r * 0.74f, cy - r * 0.05f)
                path.lineTo(cx + r * 0.74f, cy + r * 0.92f)
                path.lineTo(cx - r * 0.74f, cy + r * 0.92f)
                path.lineTo(cx - r * 0.74f, cy - r * 0.05f)
                path.close()
                canvas.drawPath(path, stroke)
            }

            Item.SPLIT -> {
                box.set(cx - r, cy - r * 0.85f, cx - r * 0.14f, cy + r * 0.85f)
                canvas.drawRoundRect(box, r * 0.12f, r * 0.12f, fill)
                box.set(cx + r * 0.14f, cy - r * 0.85f, cx + r, cy + r * 0.85f)
                canvas.drawRoundRect(box, r * 0.12f, r * 0.12f, stroke)
            }

            Item.NAVI -> {
                path.reset()
                path.moveTo(cx, cy - r)
                path.lineTo(cx + r * 0.82f, cy + r * 0.92f)
                path.lineTo(cx, cy + r * 0.40f)
                path.lineTo(cx - r * 0.82f, cy + r * 0.92f)
                path.close()
                canvas.drawPath(path, stroke)
            }

            Item.CAR -> {
                box.set(cx - r, cy - r * 0.55f, cx + r, cy + r * 1.05f)
                canvas.drawArc(box, 200f, 140f, false, stroke)
                canvas.drawLine(cx, cy + r * 0.10f, cx + r * 0.58f, cy - r * 0.40f, stroke)
                canvas.drawCircle(cx, cy + r * 0.10f, size * 0.06f, fill)
            }

            Item.APPS -> {
                val d = r * 0.62f
                val dot = r * 0.15f
                for (row in -1..1) {
                    for (col in -1..1) {
                        canvas.drawCircle(cx + col * d, cy + row * d, dot, fill)
                    }
                }
            }

            Item.SET -> {
                canvas.drawCircle(cx, cy, r * 0.62f, stroke)
                canvas.drawCircle(cx, cy, r * 0.20f, fill)
                for (i in 0 until 4) {
                    val a = Math.toRadians((45 + i * 90).toDouble())
                    val from = r * 0.80f
                    val to = r * 1.02f
                    canvas.drawLine(
                        cx + (Math.cos(a) * from).toFloat(),
                        cy + (Math.sin(a) * from).toFloat(),
                        cx + (Math.cos(a) * to).toFloat(),
                        cy + (Math.sin(a) * to).toFloat(),
                        stroke
                    )
                }
            }
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked != MotionEvent.ACTION_UP) return true
        val slot = height.toFloat() / Item.entries.size
        if (slot <= 0f) return true
        val index = (event.y / slot).toInt().coerceIn(0, Item.entries.size - 1)
        val item = Item.entries[index]
        // v5.3 (2026-12-04) — every tap is handed over, even on the entry already highlighted.
        //
        // Until v5.2 this set `selected = item` and skipped the callback when the value did not
        // change. APPS, SET and the full-screen NAVI leave to another screen and come back to this
        // same rail, so the first tap worked and every tap after it was swallowed — the user's
        // report "독 두 번째 터치 무반응". The highlight belongs to the screen the launcher is on
        // ([selected], set from `setRailSelected`), not to the last thing pressed.
        onPick?.invoke(item)
        return true
    }

    // A rail entry is a button: it takes the touch it is given and nothing behind it.
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    companion object {
        private val RAIL_FILL = 0xE60A0D14.toInt()
        private val RAIL_EDGE = 0x1FFFFFFF
        private val SELECTED_FILL = 0x212ED9FF
        private val ACCENT = 0xFF2ED9FF.toInt()
        private val IDLE = 0xFFC8D0DA.toInt()
        private val LABEL = 0xFF8A93A0.toInt()
    }
}
