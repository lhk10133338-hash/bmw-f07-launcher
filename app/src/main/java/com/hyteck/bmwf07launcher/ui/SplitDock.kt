package com.hyteck.bmwf07launcher.ui

import android.graphics.Rect
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout

/**
 * v5.38 (2026-12-10) — where the split screen's mode rail and its dock sit, and the strip of the
 * screen they own.
 *
 * v5.30 put the home screen's 104 dp [ModeRail] on the split screen beside the 56 dp dock, but
 * [com.hyteck.bmwf07launcher.LauncherActivity.applyDockSide] still rebuilt `rootRow` out of the
 * dock and the panes only — so on the very first `onCreate` the rail was thrown out of the row and
 * never put back: *"스플릿 화면 독이 사라졌다"* in the car. The rule lived in a `if (dockAtLeft)`
 * branch inside the activity, where it could not be checked without a unit; it is here now, in one
 * place, and read by both the layout pass and the keep-out calculation.
 *
 * The rail and the dock are **one column**: they stand on the side [Settings.dockAtLeft] chooses,
 * they hide and come back together ([com.hyteck.bmwf07launcher.LauncherActivity.setDockHidden]),
 * and a floating app window may not start on top of either of them. In the column the rail is the
 * outermost view — the dock sits next to the panes — and the rail keeps the 8 dp / 12 dp insets the
 * home screen gives it, mirrored when the column is on the right.
 */
object SplitDock {

    /**
     * v5.39 (2026-12-11) — the rail's width in **design px**, not dp.
     *
     * The home and the cluster draw everything in a 2560×720 design space and scale it by
     * `min(w/2560, h/720)`, so their rail is exactly 104 of the 2560 px at this unit's size. The
     * split screen measured the same number in dp, and dp is multiplied by the unit's density
     * (> 1.0), so the rail there came out wider than the one on the screen it replaced — the
     * driver's *"스플릿 화면 독이 홈과 크기가 다르다"*. The three widths below are design px now and
     * are converted once, by [pixels], against the screen the column is drawn on.
     */
    const val RAIL_DESIGN = 104

    /**
     * The slim preset dock's width (v4.0), in dp.
     *
     * It stays dp: its buttons are 44 dp of XML inside a 56 dp column, so shrinking the column to
     * design px would clip them. The dock exists only on this screen, so nothing else has to match
     * it — the rail, which is the thing under the driver's thumb on all three screens, is the one
     * that is measured in design px.
     */
    const val DOCK_DP = 56

    /** The design space the home and the cluster draw in. */
    const val DESIGN_W = 2560f

    /** One of the widths above, in the pixels of a [screenWidth]-wide screen. */
    fun pixels(designPx: Int, screenWidth: Int): Int =
        Math.round(designPx * screenWidth / DESIGN_W)

    /** What `rootRow` holds, left to right, for one dock side. */
    enum class Slot { RAIL, DOCK, PANES }

    /** The rail's four margins, in dp. */
    data class Inset(val startDp: Int, val topDp: Int, val endDp: Int, val bottomDp: Int)

    private val RAIL_LEFT = Inset(startDp = 8, topDp = 8, endDp = 12, bottomDp = 8)
    private val RAIL_RIGHT = Inset(startDp = 12, topDp = 8, endDp = 8, bottomDp = 8)

    /**
     * The row's children in order.
     *
     * Left dock: `rail · dock · panes` — the rail at the screen's left edge, the dock against the
     * panes (exactly what `activity_launcher.xml` inflates). Right dock: `panes · dock · rail`, the
     * same column mirrored, so the rail never jumps to the other side of the panes than the dock.
     */
    fun slots(dockAtLeft: Boolean): List<Slot> = if (dockAtLeft) {
        listOf(Slot.RAIL, Slot.DOCK, Slot.PANES)
    } else {
        listOf(Slot.PANES, Slot.DOCK, Slot.RAIL)
    }

    /** The rail's margins for one side (8/8/12/8 dp at the left, mirrored on the right). */
    fun railInset(dockAtLeft: Boolean): Inset = if (dockAtLeft) RAIL_LEFT else RAIL_RIGHT

    /**
     * v5.38 — the row itself: empties [row] and puts the rail, the dock and the panes back in
     * [slots] order with the rail's inset applied ([dp] converts the dp values to pixels).
     *
     * This is the one line the v5.37 bug was missing. `applyDockSide` emptied the row and re-added
     * the dock and the panes, and a `splitRail` that was a child of the layout stopped being a child
     * of anything. The row is rebuilt here instead, so "the rail is in the row" is something a unit
     * test can look at ([com.hyteck.bmwf07launcher.SplitDockTest]) rather than something a driver
     * finds missing in the car.
     */
    fun fill(
        row: ViewGroup,
        rail: View,
        dock: View,
        panes: View,
        dockAtLeft: Boolean,
        designPx: ((Int) -> Int)? = null,
        dp: (Int) -> Int
    ) {
        val design = designPx ?: dp
        row.removeAllViews()
        val inset = railInset(dockAtLeft)
        val railParams = LinearLayout.LayoutParams(
            design(RAIL_DESIGN),
            ViewGroup.LayoutParams.MATCH_PARENT
        ).apply {
            marginStart = design(inset.startDp)
            topMargin = design(inset.topDp)
            marginEnd = design(inset.endDp)
            bottomMargin = design(inset.bottomDp)
        }
        val dockParams = LinearLayout.LayoutParams(
            dp(DOCK_DP),
            ViewGroup.LayoutParams.MATCH_PARENT
        )
        val panesParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
        for (slot in slots(dockAtLeft)) {
            when (slot) {
                Slot.RAIL -> row.addView(rail, railParams)
                Slot.DOCK -> row.addView(dock, dockParams)
                Slot.PANES -> row.addView(panes, panesParams)
            }
        }
    }

    /**
     * The rectangle the dock column covers on screen: the rail and the dock together, or only the
     * part of them that is visible ([rail] and [dock] are `null` when a view is hidden or not laid
     * out). `null` when nothing of the column is visible.
     *
     * v5.38 — this is what a free-form pane's keep-out is measured from. Measuring the dock alone
     * left the 104 dp rail out of it, so a floating window could still start on top of the rail.
     */
    fun column(rail: Rect?, dock: Rect?): Rect? {
        val first = rail ?: dock ?: return null
        val second = if (first === rail) dock else rail
        if (second == null) return Rect(first)
        return Rect(
            minOf(first.left, second.left),
            minOf(first.top, second.top),
            maxOf(first.right, second.right),
            maxOf(first.bottom, second.bottom)
        )
    }
}
