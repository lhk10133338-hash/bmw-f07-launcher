package com.hyteck.bmwf07launcher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.test.core.app.ApplicationProvider
import com.hyteck.bmwf07launcher.ui.HudReading
import com.hyteck.bmwf07launcher.ui.IdriveHomeView
import com.hyteck.bmwf07launcher.ui.ModeRail
import com.hyteck.bmwf07launcher.ui.SportClusterView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * v5.3 (2026-12-04) — every button the launcher draws answers the tap where it is drawn.
 *
 * The user hit three dead controls in a row on the car screen ("독 두 번째 터치 무반응",
 * "홈 스플릿 네이버맵 이거 버튼 안되고"), so this test presses the real views at the real design
 * coordinates instead of trusting a read of the code: the rail six times, the cluster's three
 * shortcuts and its play pill, the home screen's five quick chips, its three transport buttons and
 * its card body.
 *
 * The views are measured, laid out and drawn at the car's own 2560×720 (so the design scale is 1:1
 * and a design pixel is a pixel), then a DOWN/UP pair is dispatched through `dispatchTouchEvent`,
 * the path the unit's touchscreen takes.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class TouchRoutingTest {

    private val width = 2560
    private val height = 720

    private fun tap(view: View, x: Float, y: Float) {
        val now = SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, x, y, 0)
        val up = MotionEvent.obtain(now, now + 20, MotionEvent.ACTION_UP, x, y, 0)
        view.dispatchTouchEvent(down)
        view.dispatchTouchEvent(up)
        down.recycle()
        up.recycle()
    }

    /** Measures, lays out and draws at the car's size, so the drawn rectangles exist for touch. */
    private fun settle(view: View) {
        view.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY)
        )
        view.layout(0, 0, width, height)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
    }

    /**
     * The rail: a tap on every entry, twice in a row.
     *
     * The second tap is the whole point — v5.2 set the entry as selected and skipped the callback
     * when the entry was already selected, so SET/APPS/NAVI worked once per visit and then
     * swallowed the touch.
     */
    @Test
    fun modeRailAnswersEveryTap() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val rail = ModeRail(context)
        val picked = ArrayList<ModeRail.Item>()
        rail.onPick = { picked.add(it) }
        rail.measure(
            View.MeasureSpec.makeMeasureSpec(104, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(704, View.MeasureSpec.EXACTLY)
        )
        rail.layout(0, 0, 104, 704)

        val slot = 704f / ModeRail.Item.entries.size
        for (round in 0 until 2) {
            for ((index, item) in ModeRail.Item.entries.withIndex()) {
                tap(rail, 52f, slot * index + slot / 2f)
                assertEquals("${item.label} tap ${round + 1}", item, picked.last())
            }
        }
        assertEquals(ModeRail.Item.entries.size * 2, picked.size)
    }

    /** The cluster's three shortcuts: a scan across their row must meet all three, in order. */
    @Test
    fun clusterShortcutsAnswer() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val view = SportClusterView(context)
        val picked = ArrayList<SportClusterView.Shortcut>()
        view.onShortcut = { picked.add(it) }
        settle(view)

        val y = 668f
        var x = 1930f
        while (x < 2550f) {
            tap(view, x, y)
            x += 4f
        }
        assertEquals(
            listOf(
                SportClusterView.Shortcut.HOME,
                SportClusterView.Shortcut.SPLIT,
                SportClusterView.Shortcut.NAVER
            ),
            picked.distinct()
        )
    }

    /** The cluster's play pill toggles the session, and only while a session is on the bar. */
    @Test
    fun clusterPlayPillAnswers() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val view = SportClusterView(context)
        var toggles = 0
        view.onMediaToggle = { toggles++ }
        view.setNowPlaying(
            com.hyteck.bmwf07launcher.media.NowPlaying.Snapshot(
                app = "FLO",
                packageName = "com.musicflo.flow",
                title = "Dynamite",
                artist = "방탄소년단",
                playing = true,
                hasSession = true
            )
        )
        settle(view)

        tap(view, 1194f, 668f)
        assertEquals(1, toggles)
    }

    /** The home screen: five quick chips, three transport buttons and the card body. */
    @Test
    fun homeScreenAnswers() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val view = IdriveHomeView(context)
        view.setReading(HudReading(rpm = 900, speedKph = 30))
        val quick = ArrayList<IdriveHomeView.Quick>()
        var toggles = 0
        var next = 0
        var previous = 0
        var player = 0
        view.onQuickLaunch = { quick.add(it) }
        view.onMediaToggle = { toggles++ }
        view.onMediaNext = { next++ }
        view.onMediaPrevious = { previous++ }
        view.onOpenPlayer = { player++ }
        settle(view)

        tap(view, 246f, 623f)   // NAVER MAP
        tap(view, 498f, 623f)   // FLO
        tap(view, 750f, 623f)   // YOUTUBE
        tap(view, 309f, 680f)   // BIMMERLINK
        tap(view, 687f, 680f)   // CAR DASHBOARD
        assertEquals(
            listOf(
                IdriveHomeView.Quick.NAVER,
                IdriveHomeView.Quick.FLO,
                IdriveHomeView.Quick.YOUTUBE,
                IdriveHomeView.Quick.BIMMERLINK,
                IdriveHomeView.Quick.DASHBOARD
            ),
            quick
        )

        tap(view, 330f, 430f)   // <<
        tap(view, 398f, 430f)   // play / pause
        tap(view, 466f, 430f)   // >>
        assertEquals(1, previous)
        assertEquals(1, toggles)
        assertEquals(1, next)

        tap(view, 650f, 350f)   // the card body, clear of the buttons
        assertEquals(1, player)
        assertTrue("the card body must not launch a quick app", quick.size == 5)
    }
}
