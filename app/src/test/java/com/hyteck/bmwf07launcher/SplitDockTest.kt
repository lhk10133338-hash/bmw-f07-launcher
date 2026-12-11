package com.hyteck.bmwf07launcher

import android.graphics.Rect
import android.view.View
import android.view.ViewGroup
import com.hyteck.bmwf07launcher.ui.SplitDock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * v5.38 (2026-12-10) — the split screen's dock column: the rail, the dock and the strip they own.
 *
 * The car's report of v5.37 was *"스플릿 화면 독이 사라졌다"*: `applyDockSide` rebuilt `rootRow` out
 * of the dock and the panes and dropped the 104 dp `splitRail` that v5.30 had put in the layout, so
 * the rail vanished on the first `onCreate`. What is pinned here is the rule that rebuild follows —
 * the order of the three views for either dock side, the rail's margins (mirrored when the column is
 * on the right), and the rectangle the column covers, which is what a floating pane's keep-out is
 * measured from.
 */
@RunWith(RobolectricTestRunner::class)
class SplitDockTest {

    /** The rail is never left out of the row, and the column keeps its side. */
    @Test
    fun theRowAlwaysHoldsTheRailAndTheDock() {
        assertEquals(
            listOf(SplitDock.Slot.RAIL, SplitDock.Slot.DOCK, SplitDock.Slot.PANES),
            SplitDock.slots(dockAtLeft = true)
        )
        assertEquals(
            listOf(SplitDock.Slot.PANES, SplitDock.Slot.DOCK, SplitDock.Slot.RAIL),
            SplitDock.slots(dockAtLeft = false)
        )
        // The rail is in the row on both sides — the bug was its absence, not its order.
        for (dockAtLeft in listOf(true, false)) {
            assertEquals(true, SplitDock.slots(dockAtLeft).contains(SplitDock.Slot.RAIL))
            assertEquals(true, SplitDock.slots(dockAtLeft).contains(SplitDock.Slot.DOCK))
            assertEquals(true, SplitDock.slots(dockAtLeft).contains(SplitDock.Slot.PANES))
        }
    }

    /** The widths the layout and the keep-out both use: 104 design px rail, 56 dp dock. */
    @Test
    fun theRailAndTheDockKeepTheirWidths() {
        assertEquals(104, SplitDock.RAIL_DESIGN)
        assertEquals(56, SplitDock.DOCK_DP)
    }

    /**
     * v5.39 (2026-12-11) — the rail's 104 design px are converted once, against the screen.
     *
     * The bug the driver reported (*"스플릿 화면 독이 홈과 크기가 다르다"*) was a unit change: the rail
     * was 104 **dp**, and dp is multiplied by the unit's density (> 1.0), so the split screen's rail
     * came out wider than the 104 px the home and the cluster draw. On the 2560 px unit the number
     * must come back unchanged; on a wider screen it scales with the design space, not with the
     * density.
     */
    @Test
    fun theRailIsTheScreensOwnDesignPixels() {
        assertEquals(104, SplitDock.pixels(SplitDock.RAIL_DESIGN, 2560))
        assertEquals(156, SplitDock.pixels(SplitDock.RAIL_DESIGN, 3840))
        // The margins scale with it, so the column keeps its proportions.
        assertEquals(8, SplitDock.pixels(8, 2560))
        assertEquals(12, SplitDock.pixels(12, 2560))
        assertEquals(12, SplitDock.pixels(8, 3840))
    }

    /** 8/8/12/8 dp on the left, mirrored on the right, so the column does not jump apart. */
    @Test
    fun theRailInsetIsMirroredWithTheColumn() {
        val left = SplitDock.railInset(dockAtLeft = true)
        assertEquals(8, left.startDp)
        assertEquals(8, left.topDp)
        assertEquals(12, left.endDp)
        assertEquals(8, left.bottomDp)

        val right = SplitDock.railInset(dockAtLeft = false)
        assertEquals(12, right.startDp)
        assertEquals(8, right.topDp)
        assertEquals(8, right.endDp)
        assertEquals(8, right.bottomDp)
    }

    /**
     * The keep-out is the whole column: measuring the dock alone left the 104 dp rail out of it, so a
     * free-form window could open on top of the rail and swallow its taps.
     */
    @Test
    fun theColumnIsTheRailAndTheDockTogether() {
        // 2560×720 unit: rail at x 8…112 (104 dp), dock at 112…168 (56 dp).
        val rail = Rect(8, 8, 112, 712)
        val dock = Rect(112, 0, 168, 720)
        assertEquals(Rect(8, 0, 168, 720), SplitDock.column(rail, dock))
    }

    /** A column with one side hidden is measured by what is still on screen. */
    @Test
    fun aHiddenHalfIsNotMeasured() {
        val dock = Rect(112, 0, 168, 720)
        assertEquals(dock, SplitDock.column(null, dock))
        val rail = Rect(8, 8, 112, 712)
        assertEquals(rail, SplitDock.column(rail, null))
        assertNull(SplitDock.column(null, null))
    }

    /** The right-hand column: panes | dock | rail, the same union. */
    @Test
    fun theRightHandColumnCoversTheSameStrip() {
        val dock = Rect(2392, 0, 2448, 720)
        val rail = Rect(2448, 8, 2552, 712)
        assertEquals(Rect(2392, 0, 2552, 720), SplitDock.column(rail, dock))
    }

    /**
     * v5.38 — the row a cold start builds actually holds the rail, with its width and its margins.
     *
     * This is the v5.37 bug itself: `applyDockSide` emptied `rootRow` and added the dock and the
     * panes, so a `splitRail` inflated from the layout was left with no parent at all and the split
     * screen showed no rail. The row is rebuilt here the way the activity rebuilds it and then
     * counted.
     */
    @Test
    fun theRebuiltRowHoldsTheRailDockAndPanesInOrder() {
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        val row = android.widget.LinearLayout(context).apply { orientation = android.widget.LinearLayout.HORIZONTAL }
        val rail = View(context)
        val dock = View(context)
        val panes = View(context)
        // A first layout pass: the rail's own place in the row, before any rebuild.
        row.addView(rail, android.widget.LinearLayout.LayoutParams(104, ViewGroup.LayoutParams.MATCH_PARENT))
        row.addView(dock, android.widget.LinearLayout.LayoutParams(56, ViewGroup.LayoutParams.MATCH_PARENT))

        SplitDock.fill(row, rail, dock, panes, dockAtLeft = true) { it }

        assertEquals(3, row.childCount)
        assertEquals(rail, row.getChildAt(0))
        assertEquals(dock, row.getChildAt(1))
        assertEquals(panes, row.getChildAt(2))
        val params = rail.layoutParams as android.widget.LinearLayout.LayoutParams
        assertEquals(104, params.width)
        assertEquals(8, params.marginStart)
        assertEquals(12, params.marginEnd)
        assertEquals(8, params.topMargin)
        assertEquals(8, params.bottomMargin)
        assertEquals(1f, (row.getChildAt(2).layoutParams as android.widget.LinearLayout.LayoutParams).weight)
    }

    /** The same rebuild with the dock on the right: the rail is still there, and mirrored. */
    @Test
    fun theRebuiltRowMirrorsWhenTheDockMovesRight() {
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        val row = android.widget.LinearLayout(context).apply { orientation = android.widget.LinearLayout.HORIZONTAL }
        val rail = View(context)
        val dock = View(context)
        val panes = View(context)

        SplitDock.fill(row, rail, dock, panes, dockAtLeft = false) { it }

        assertEquals(3, row.childCount)
        assertEquals(panes, row.getChildAt(0))
        assertEquals(dock, row.getChildAt(1))
        assertEquals(rail, row.getChildAt(2))
        val params = rail.layoutParams as android.widget.LinearLayout.LayoutParams
        assertEquals(12, params.marginStart)
        assertEquals(8, params.marginEnd)
    }

    /** Rebuilding a row twice does not double the rail — `removeAllViews` is part of the rule. */
    @Test
    fun aSecondRebuildDoesNotDuplicateTheColumn() {
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        val row = android.widget.LinearLayout(context)
        val rail = View(context)
        val dock = View(context)
        val panes = View(context)
        SplitDock.fill(row, rail, dock, panes, dockAtLeft = true) { it }
        SplitDock.fill(row, rail, dock, panes, dockAtLeft = true) { it }
        assertEquals(3, row.childCount)
        assertEquals(rail, row.getChildAt(0))
    }
}
