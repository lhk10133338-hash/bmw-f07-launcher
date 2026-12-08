package com.hyteck.bmwf07launcher.ui

import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import com.hyteck.bmwf07launcher.R
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * v4.21 — 화면 맨 위의 F1 HUD 바([HudBarView])와 그 시계를 관리한다.
 *
 * Since v4.21 the top HUD is a **bar of its own height** at the top of the window, not a floating
 * overlay on top of the panes:
 *
 *  - on the launcher the bar is placed in `activity_launcher`'s `topHudHost` slot, which is the
 *    first child of the screen's vertical column. The panes' column (`rootRow`) is therefore laid
 *    out *below* the bar and can never slide under it — the user's request of 2026-12-03:
 *    "상단 HUD 높이만큼 정확히 아래로 내려서 절대 겹치지 않도록";
 *  - on the settings screen and the app drawer (which have no slot) the bar is added on top of the
 *    window and the screen's own root view gets that height as top padding, so its header row
 *    starts below the bar. The bar itself never takes a touch ([HudBarView] is not clickable), so
 *    the screen underneath behaves exactly as before.
 *
 * ### Height
 *
 * The bar is 72 px on the 2560×720 unit — 0.10 of the screen's short side, which is the ratio the
 * user's mockup uses. On a narrower screen (a phone in portrait, LDPlayer) that ratio would leave
 * no room for the eight cells, so the height is also capped at `width / 21.5`, the width the F1
 * layout needs at that height. Everything inside the bar is a ratio of its height, so the result is
 * the same picture, only smaller.
 *
 * ### The clock
 *
 * v4.13's rule is kept: the clock steps aside while a menu is open, the mark does not. Now only the
 * clock's text is hidden — the bar and its live values stay in place, so the screen does not jump
 * when a pane menu opens.
 */
class TopHud private constructor(
    private val activity: Activity,
    private val bar: HudBarView,
    private val host: ViewGroup,
    /** True when the bar lives in the launcher's own slot and keeps its space while hidden. */
    private val inSlot: Boolean
) {

    private val handler = Handler(Looper.getMainLooper())

    /** Orbitron has digits and Latin letters only, so the format is fixed to `PM 9:58`. */
    private val format = SimpleDateFormat("a h:mm", Locale.US)

    /** False while the boot intro owns the screen: the intro is never covered (v4.13). */
    private var showing = true

    /** The clock's own switch; the bar stays regardless of it. */
    private var clockWanted = true

    private val tick = object : Runnable {
        override fun run() {
            renderClock()
            handler.postDelayed(this, TICK_MS)
        }
    }

    fun setVisible(visible: Boolean) {
        if (showing == visible) {
            if (visible) renderClock()
            return
        }
        showing = visible
        applyVisibility()
        if (visible) renderClock()
    }

    /**
     * v5.30 (2026-12-09) — the split screen's form of the bar: transparent, clock + BATT/FUEL/
     * COOLANT/DPF only (see [HudBarView.splitCompact]). The settings screen's own bar is untouched.
     */
    fun setCompact(compact: Boolean) {
        bar.splitCompact = compact
    }

    fun setClockVisible(visible: Boolean) {
        if (clockWanted == visible) return
        clockWanted = visible
        // The clock may have been away across a minute boundary; show the right time at once.
        if (visible) renderClock() else bar.clockText = ""
    }

    /**
     * The live reading (`14.2V 88°C 94°C … D6 118 4200`).
     *
     * Called on the main thread by the launcher whenever [com.hyteck.bmwf07launcher.obd.ObdManager]
     * publishes a snapshot. An empty [HudReading] (OBD off, the HUD switch off, the link dropped)
     * leaves the bar in its `--` state.
     */
    fun setReading(reading: HudReading) {
        bar.reading = reading
    }

    fun release() {
        handler.removeCallbacksAndMessages(null)
        (bar.parent as? ViewGroup)?.removeView(bar)
    }

    private fun install(showClock: Boolean) {
        clockWanted = showClock
        renderClock()
        applyVisibility()
        handler.removeCallbacks(tick)
        handler.post(tick)
    }

    private fun applyVisibility() {
        // In the launcher's column the bar keeps its space while hidden (`INVISIBLE`): a `GONE`
        // bar would move the panes up for the length of the intro and make their displays resize.
        bar.visibility = if (showing) View.VISIBLE else View.INVISIBLE
        if (!showing) bar.clockText = "" else renderClock()
    }

    private fun renderClock() {
        if (!showing || !clockWanted) return
        bar.clockText = format.format(Date())
    }

    companion object {
        private const val TAG = "MNHud"

        /** 72 px of 720 — the user's mockup ratio. */
        private const val HEIGHT_RATIO = 0.10f

        /** The F1 layout is ~20 bar heights wide; below that the cells would have no room. */
        private const val MIN_WIDTH_RATIO = 21.5f

        /** A minute needs no more than this; the text is simply re-read. */
        private const val TICK_MS = 5_000L

        /** The bar's height in pixels for this screen. */
        fun heightFor(activity: Activity): Int {
            val metrics = activity.resources.displayMetrics
            val shortSide = min(metrics.widthPixels, metrics.heightPixels).toFloat()
            val byHeight = shortSide * HEIGHT_RATIO
            val byWidth = metrics.widthPixels / MIN_WIDTH_RATIO
            return min(byHeight, byWidth).roundToInt().coerceAtLeast(36)
        }

        /**
         * Puts the HUD bar on [activity]'s window.
         *
         * The launcher's layout has a `topHudHost` slot: the bar is put there and the panes follow
         * it. Any other screen gets the bar as the top-most child of the content view plus the same
         * height of top padding on its own root, so its header is not hidden under the bar.
         *
         * A screen that cannot be given the bar (no content view, an inflate failure) returns
         * `null` and simply lives without it — the HUD is a convenience, never a reason for a
         * launcher screen to fail.
         */
        fun attach(activity: Activity, showClock: Boolean = true): TopHud? {
            return try {
                val content = activity.findViewById<ViewGroup>(android.R.id.content) ?: return null
                val bar = LayoutInflater.from(activity)
                    .inflate(R.layout.view_top_hud, content, false) as HudBarView
                val height = heightFor(activity)
                val slot = activity.findViewById<ViewGroup>(R.id.topHudHost)
                if (slot != null) {
                    slot.layoutParams = slot.layoutParams.also { it.height = height }
                    slot.addView(
                        bar,
                        FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            height
                        )
                    )
                    TopHud(activity, bar, slot, true).also { it.install(showClock) }
                } else {
                    content.addView(
                        bar,
                        FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            height,
                            Gravity.TOP
                        )
                    )
                    // Reserve the bar's height at the top of this screen, keeping its bottom edge.
                    content.getChildAt(0)?.let { root ->
                        root.setPadding(
                            root.paddingLeft,
                            root.paddingTop + height,
                            root.paddingRight,
                            root.paddingBottom
                        )
                    }
                    TopHud(activity, bar, content, false).also { it.install(showClock) }
                }
            } catch (e: Exception) {
                Log.w(TAG, "top HUD not shown", e)
                null
            }
        }
    }
}
