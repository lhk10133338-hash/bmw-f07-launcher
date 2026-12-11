package com.hyteck.bmwf07launcher

import android.content.Context
import android.os.SystemClock
import android.view.MotionEvent
import androidx.test.core.app.ApplicationProvider
import com.hyteck.bmwf07launcher.ui.IdriveHomeView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * v5.27 (2026-12-08) — a touch on the map must reach the navigation app.
 *
 * The user's check in the 셋톡 room — *"지도에서 터치 할수있는지 확인해. 기존에는 백그라운드에 깔아서
 * 터치가 안됐었거든 이번에는 고정화면으로 가는대신 네비터치가 되어야해"* — is about the layer that
 * covers the whole screen: [IdriveHomeView]'s content view used to take every `ACTION_DOWN`, so the
 * `TextureView` under it (and the virtual display behind that) never saw a finger.
 *
 * Now the map is its own rectangle (`x 892 … 2560`), the content view answers `false` for a touch
 * that does not start on one of the three cards, and the framework hands the event down to
 * `mapTexture`, whose listener injects it into the map's display. These tests hold both halves of
 * that: the map's rectangle receives the down event, and the cards still take theirs.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HomeTouchTest {

    private fun laidOutHome(): IdriveHomeView {
        val context: Context = ApplicationProvider.getApplicationContext()
        val view = IdriveHomeView(context)
        view.measure(
            android.view.View.MeasureSpec.makeMeasureSpec(2560, android.view.View.MeasureSpec.EXACTLY),
            android.view.View.MeasureSpec.makeMeasureSpec(720, android.view.View.MeasureSpec.EXACTLY)
        )
        view.layout(0, 0, 2560, 720)
        return view
    }

    private fun event(action: Int, x: Float, y: Float, downAt: Long = 0L): MotionEvent {
        val now = SystemClock.uptimeMillis()
        return MotionEvent.obtain(
            if (action == MotionEvent.ACTION_DOWN) now else downAt,
            now,
            action,
            x,
            y,
            0
        )
    }

    @Test
    fun theMapTextureSitsOnTheNewRectangle() {
        val view = laidOutHome()
        // v5.27: the map starts 20 px right of the information column (COL_R 872) and runs to the
        // screen's right edge at full height.
        assertEquals("the map's left edge", 892, view.mapTexture.left)
        assertEquals("the map's right edge", 2560, view.mapTexture.right)
        assertEquals("the map's top edge", 0, view.mapTexture.top)
        assertEquals("the map's bottom edge", 720, view.mapTexture.bottom)
    }

    @Test
    fun aTouchOnTheMapIsNotSwallowedByTheCards() {
        val view = laidOutHome()
        // The content layer covers the whole screen. If it consumed the down event, the framework
        // would report the touch as handled and the map under it would stay still. Inside the map
        // rectangle it must decline, so the dispatch falls through to the map texture.
        for (point in listOf(900 to 360, 1500 to 400, 2400 to 200, 2250 to 500)) {
            val down = event(MotionEvent.ACTION_DOWN, point.first.toFloat(), point.second.toFloat())
            assertFalse(
                "a down event at ${point.first},${point.second} belongs to the map, not the cards",
                view.dispatchTouchEvent(down)
            )
            down.recycle()
        }
    }

    @Test
    fun aTouchOnAMediaCardIsStillTaken() {
        val view = laidOutHome()
        var opened = 0
        view.onOpenPlayer = { opened++ }

        val down = event(MotionEvent.ACTION_DOWN, 400f, 400f)
        assertTrue("the card's own touch must be consumed", view.dispatchTouchEvent(down))
        val up = event(MotionEvent.ACTION_UP, 400f, 400f, down.eventTime)
        view.dispatchTouchEvent(up)
        down.recycle()
        up.recycle()
        assertEquals("a tap on the song opens the player", 1, opened)
    }

    /**
     * v5.39 (2026-12-11) — the map's bottom-right corner is the map's own again.
     *
     * The assistant's orb was a child view over that corner (`x 2368 … 2536`, `y 446 … 614`), so a
     * finger there never reached the map. The orb went with the assistant, and these points must
     * now fall through to the map texture exactly like the rest of the map does.
     */
    @Test
    fun theMapsCornerIsTheMapsOwnAgain() {
        val view = laidOutHome()
        for (point in listOf(2400 to 480, 2500 to 590, 2452 to 530)) {
            val down = event(MotionEvent.ACTION_DOWN, point.first.toFloat(), point.second.toFloat())
            assertFalse(
                "a touch at ${point.first},${point.second} belongs to the map now",
                view.dispatchTouchEvent(down)
            )
            down.recycle()
        }
    }

    /**
     * v5.36 (2026-12-10) — the music card's three new controls take their own touches and do not
     * fall through to the card's tap-to-open-player that lies under them.
     */
    @Test
    fun theVolumeClusterTakesItsOwnTouches() {
        for (tap in listOf(682f to "mute", 734f to "down", 828f to "up")) {
            val view = laidOutHome()
            var opened = 0
            var muted = 0
            var down = 0
            var up = 0
            view.onOpenPlayer = { opened++ }
            view.onVolumeMute = { muted++ }
            view.onVolumeDown = { down++ }
            view.onVolumeUp = { up++ }
            val press = event(MotionEvent.ACTION_DOWN, tap.first, 525f)
            view.dispatchTouchEvent(press)
            val release = event(MotionEvent.ACTION_UP, tap.first, 525f, press.eventTime)
            view.dispatchTouchEvent(release)
            press.recycle()
            release.recycle()
            assertEquals(
                "the ${tap.second} button fires once",
                1,
                if (tap.second == "mute") muted else if (tap.second == "down") down else up
            )
            assertEquals("the ${tap.second} button must not open the player", 0, opened)
        }
    }

    /** v5.36 — the `DRIVE MODE` cell is gone, so its place no longer switches the screen. */
    @Test
    fun theOldDriveModeCellNoLongerSwitchesTheScreen() {
        val view = laidOutHome()
        var switched = 0
        view.onDriveMode = { switched++ }
        val press = event(MotionEvent.ACTION_DOWN, 800f, 660f)
        view.dispatchTouchEvent(press)
        val release = event(MotionEvent.ACTION_UP, 800f, 660f, press.eventTime)
        view.dispatchTouchEvent(release)
        press.recycle()
        release.recycle()
        assertEquals("the indicator panel is a read-out, not a button", 0, switched)
    }

    @Test
    fun theGapBetweenTheColumnAndTheMapBelongsToNoCard() {
        val view = laidOutHome()
        // x 872 … 892 is the 20 px the user asked for; a touch there is map-side ground, so it
        // falls through like the map itself (the navigation app's own edge).
        val down = event(MotionEvent.ACTION_DOWN, 882f, 300f)
        assertFalse(view.dispatchTouchEvent(down))
        down.recycle()
    }
}
