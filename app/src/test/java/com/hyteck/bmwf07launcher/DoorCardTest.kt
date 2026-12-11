package com.hyteck.bmwf07launcher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.test.core.app.ApplicationProvider
import com.hyteck.bmwf07launcher.mcu.McuLiveState
import com.hyteck.bmwf07launcher.ui.Doors
import com.hyteck.bmwf07launcher.ui.HudReading
import com.hyteck.bmwf07launcher.ui.SportClusterView
import com.hyteck.bmwf07launcher.ui.doorsFrom
import com.hyteck.bmwf07launcher.ui.withMcu
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * v5.39 (2026-12-11) — the M View's door card, from the unit's array to the pixels.
 *
 * The driver's spec for this build: *"M View에서 도어카드를 실차 연동하고, 설정에 GetCarDoorInfo
 * 원본 배열을 출력해서 문 하나씩 열어 인덱스 순서를 확인"*. So the two things that must be right are
 * held here by number: `GetCarDoorInfo`'s slots map to the six openings in the order the brief
 * fixes (`[0]=fl … [5]=hood`, anything but `0` is open, a short array leaves the rest unknown), and
 * the card really draws an open opening (orange pixels where a shut car has none).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class DoorCardTest {

    // ------------------------------------------------------------ the mapping

    @Test
    fun theSlotsAreTheOnesTheBriefFixes() {
        // [0]=fl, [1]=fr, [2]=rl, [3]=rr, [4]=trunk, [5]=hood.
        val doors = doorsFrom(listOf(1, 0, 1, 0, 1, 0))
        assertEquals(true, doors.fl)
        assertEquals(false, doors.fr)
        assertEquals(true, doors.rl)
        assertEquals(false, doors.rr)
        assertEquals(true, doors.trunk)
        assertEquals(false, doors.hood)
        assertEquals(3, doors.openCount)
        assertTrue(doors.anyOpen)
    }

    @Test
    fun anyNonZeroIsOpen() {
        // The unit's own value is not always 1: a door that reports 2 is as open as one that
        // reports 1, so the card must count anything but 0.
        val doors = doorsFrom(listOf(2, 0, 0, 0, 3, 0))
        assertEquals(true, doors.fl)
        assertEquals(true, doors.trunk)
        assertEquals(2, doors.openCount)
    }

    @Test
    fun anEmptyArrayIsUnknownNotShut() {
        // While the 올인원 is away it answers nothing at all: the card draws `--`, not "모두 닫힘".
        val doors = doorsFrom(emptyList())
        assertEquals(Doors(), doors)
        assertFalse(doors.known)
        assertFalse(doors.anyOpen)
        assertNull(doors.fl)
    }

    @Test
    fun aShortArrayLeavesTheRestUnknown() {
        // A car that reports only its four doors says nothing about the bonnet or the tailgate, and
        // that must stay unknown rather than becoming "shut".
        val doors = doorsFrom(listOf(0, 0, 0, 0))
        assertTrue(doors.known)
        assertEquals(false, doors.fl)
        assertEquals(false, doors.rr)
        assertNull(doors.trunk)
        assertNull(doors.hood)
        assertEquals(0, doors.openCount)
    }

    @Test
    fun theReadingCarriesTheUnitsArray() {
        val mcu = McuLiveState(carBound = true, doors = listOf(0, 0, 0, 1, 0, 0))
        val reading = HudReading().withMcu(mcu)
        assertEquals(true, reading.doors.rr)
        assertEquals(1, reading.doors.openCount)
        // The home card's single word follows the same array.
        assertTrue(reading.doorOpen)
    }

    @Test
    fun anAbsentUnitLeavesTheCardUnknown() {
        // Not connected: nothing has been said, so nothing is drawn as shut.
        val reading = HudReading().withMcu(McuLiveState(doors = listOf(0, 0, 0, 0, 0, 0)))
        assertEquals(Doors(), reading.doors)
    }

    @Test
    fun theUnitsRawArrayIsPrintedForTheSettingsScreen() {
        // The settings line is what the driver reads while opening one door at a time.
        assertEquals("doors=[0,0,1,0,0,0]", McuLiveState(doors = listOf(0, 0, 1, 0, 0, 0)).doorArrayText)
        assertEquals("doors=--", McuLiveState().doorArrayText)
    }

    // ------------------------------------------------------------ the card

    private fun render(doors: Doors): Bitmap {
        val context: Context = ApplicationProvider.getApplicationContext()
        val view = SportClusterView(context)
        view.setReading(HudReading(speedKph = 0, rpm = 800, doors = doors))
        view.measure(
            android.view.View.MeasureSpec.makeMeasureSpec(2560, android.view.View.MeasureSpec.EXACTLY),
            android.view.View.MeasureSpec.makeMeasureSpec(720, android.view.View.MeasureSpec.EXACTLY)
        )
        view.layout(0, 0, 2560, 720)
        val bitmap = Bitmap.createBitmap(2560, 720, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        return bitmap
    }

    /** Pixels of the card's own attention colour, `#FF9500`, with room for the render's shading. */
    private fun orangePixels(bitmap: Bitmap): Int {
        var count = 0
        for (y in 0 until bitmap.height) {
            for (x in 0 until bitmap.width) {
                val c = bitmap.getPixel(x, y)
                val r = (c shr 16) and 0xFF
                val g = (c shr 8) and 0xFF
                val b = c and 0xFF
                if (r > 190 && g in 90..190 && b < 90) count++
            }
        }
        return count
    }

    @Test
    fun anOpenDoorIsDrawnAndAShutCarIsNot() {
        val shut = Doors(false, false, false, false, false, false)
        val open = Doors(fl = true, fr = false, rl = false, rr = false, trunk = true, hood = false)
        val shutCount = orangePixels(render(shut))
        val openCount = orangePixels(render(open))
        assertTrue(
            "an open door must be drawn in orange: $openCount vs a shut car's $shutCount",
            openCount > shutCount + 500
        )
    }

    @Test
    fun anUnknownCarDrawsNoDoor() {
        // The same card with nothing said: the picture is the car alone.
        val unknown = orangePixels(render(Doors()))
        val shut = orangePixels(render(Doors(false, false, false, false, false, false)))
        assertTrue(
            "an unknown car must not grow an open door: $unknown vs $shut",
            unknown <= shut + 50
        )
    }
}
