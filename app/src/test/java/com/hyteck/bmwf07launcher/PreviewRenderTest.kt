package com.hyteck.bmwf07launcher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import com.hyteck.bmwf07launcher.media.NowPlaying
import com.hyteck.bmwf07launcher.navi.Light
import com.hyteck.bmwf07launcher.navi.NaviTurnState
import com.hyteck.bmwf07launcher.navi.Turn
import com.hyteck.bmwf07launcher.ui.HudReading
import com.hyteck.bmwf07launcher.ui.IdriveHomeView
import com.hyteck.bmwf07launcher.ui.SportClusterView
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * v5.0 — renders the two new screens at the car's own 2560×720 and writes them as PNGs.
 *
 * This is **not** a mock drawing: the views are measured, laid out and drawn by the real Android
 * framework (`IdriveHomeView` / `SportClusterView` over the framework's Skia canvas, with the
 * app's own `orbitron` / `dseg7` fonts and drawables), so the picture is produced by the same code
 * path the MEKEDE unit runs. It runs on the JVM because the workspace has no emulator and no
 * system image.
 *
 *     gradle testSystemuidDebugUnitTest --tests '*PreviewRenderTest*'
 *
 * The files land in `build/previews/`; they are copied to `downloads/` by hand afterwards.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class PreviewRenderTest {

    private val width = 2560
    private val height = 720

    /** A realistic driving state: cruising at 118 km/h in 5th, FLO playing, Naver Map guiding. */
    private val reading = HudReading(
        battery = 14.2,
        coolant = 92,
        oil = 98,
        atf = 81,
        boostBar = 1.2,
        dpfGrams = 6,
        econKmL = 14.8,
        fuelPct = 62,
        gear = "S5",
        speedKph = 118,
        rpm = 4200
    )

    private val media = NowPlaying.Snapshot(
        app = "FLO",
        packageName = "com.musicflo.flow",
        title = "Dynamite",
        artist = "방탄소년단",
        playing = true,
        positionMs = 96_000L,
        durationMs = 199_000L,
        hasSession = true
    )

    private val navi = NaviTurnState(
        active = true,
        distance = "350m",
        instruction = "백석로 방면 우회전",
        turn = Turn.RIGHT,
        light = Light.GREEN,
        lightSeconds = 18,
        lightAt = android.os.SystemClock.elapsedRealtime()
    )

    private fun render(view: android.view.View, name: String) {
        view.measure(
            android.view.View.MeasureSpec.makeMeasureSpec(width, android.view.View.MeasureSpec.EXACTLY),
            android.view.View.MeasureSpec.makeMeasureSpec(height, android.view.View.MeasureSpec.EXACTLY)
        )
        view.layout(0, 0, width, height)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.BLACK)
        view.draw(canvas)
        val dir = File("build/previews").apply { mkdirs() }
        File(dir, name).outputStream().use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
    }

    @Test
    fun iDriveHome() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val view = IdriveHomeView(context)
        view.setReading(reading)
        view.setClock("PM 9:58")
        view.setNowPlaying(media)
        view.setNaviState(navi)
        view.setMapNote("NAVER MAP")
        render(view, "BMW-MN-Launcher-v5.0-iDriveHome.png")
    }

    @Test
    fun sportCluster() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val view = SportClusterView(context)
        view.setReading(reading)
        view.setClock("PM 9:58")
        view.setNowPlaying(media)
        render(view, "BMW-MN-Launcher-v5.0-Sport.png")
    }
}
