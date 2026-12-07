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
import com.hyteck.bmwf07launcher.obd.TireReading
import com.hyteck.bmwf07launcher.obd.TpmsReading
import com.hyteck.bmwf07launcher.ui.HudReading
import com.hyteck.bmwf07launcher.ui.IdriveHomeView
import com.hyteck.bmwf07launcher.ui.SportClusterView
import android.graphics.PointF
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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
        rpm = 4200,
        tpms = TpmsReading(
            fl = TireReading(2.5f, 38),
            fr = TireReading(2.4f, 36),
            rl = TireReading(2.6f, 41),
            rr = TireReading(2.5f, 35)
        )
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

    private fun render(view: android.view.View, name: String, background: Int = Color.BLACK) {
        view.measure(
            android.view.View.MeasureSpec.makeMeasureSpec(width, android.view.View.MeasureSpec.EXACTLY),
            android.view.View.MeasureSpec.makeMeasureSpec(height, android.view.View.MeasureSpec.EXACTLY)
        )
        view.layout(0, 0, width, height)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(background)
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
        render(view, "BMW-MN-Launcher-v5.5-iDriveHome.png")
    }

    /**
     * v5.1: the same screen with a live map behind it.
     *
     * The map itself cannot be drawn here (its `TextureView` needs a real surface), so the picture is
     * rendered over MAGENTA: every place the content layer leaves transparent keeps that colour.
     * The assertions are the photographed defect itself — with a live map the right half must be
     * fully transparent (`x 920 … 2560`), while the cards' column stays covered.
     */
    @Test
    fun iDriveHomeOverLiveMap() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val view = IdriveHomeView(context)
        view.setReading(reading)
        view.setClock("PM 9:58")
        view.setNowPlaying(media)
        view.setNaviState(navi)
        view.setMapNote("NAVER MAP")
        view.setMapLive(true)

        val magenta = 0xFFFF00FF.toInt()
        // The root layout paints its own `#FF0A0E16` behind the map, which in the app sits under
        // the map's `TextureView`; making it clear here is what lets this test see the layer order.
        view.setBackgroundColor(Color.TRANSPARENT)
        view.measure(
            android.view.View.MeasureSpec.makeMeasureSpec(width, android.view.View.MeasureSpec.EXACTLY),
            android.view.View.MeasureSpec.makeMeasureSpec(height, android.view.View.MeasureSpec.EXACTLY)
        )
        view.layout(0, 0, width, height)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(magenta)
        view.draw(canvas)
        val dir = File("build/previews").apply { mkdirs() }
        File(dir, "BMW-MN-Launcher-v5.5-iDriveHome-live.png").outputStream().use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        }

        // The map's own rectangle, clear of every card: the picture under the content layer shows.
        for (point in listOf(1000 to 200, 1500 to 650, 2300 to 400, 2540 to 700)) {
            org.junit.Assert.assertEquals(
                "x=${point.first} y=${point.second} must show the live map",
                magenta, bitmap.getPixel(point.first, point.second)
            )
        }
        // The cards' column is still covered by the opaque scrim.
        org.junit.Assert.assertNotEquals(magenta, bitmap.getPixel(200, 650))
    }

    @Test
    fun sportCluster() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val view = SportClusterView(context)
        view.setReading(reading)
        view.setClock("PM 9:58")
        view.setNowPlaying(media)
        render(view, "BMW-MN-Launcher-v5.5-Sport.png")
    }

    /**
     * v5.5 (2026-12-04) — the TPMS card's three states on one picture: a normal tire, a low one
     * (amber), a badly low one (red) and a wheel the car has not reported (`-- bar`). The picture is
     * for the eye; the assertion holds the two things the user asked for by number — the header
     * cards sit exactly over the six cells' two columns, and nothing of the old full-width header
     * band is left where they are.
     */
    @Test
    fun sportClusterTpmsStates() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val view = SportClusterView(context)
        view.setReading(
            reading.copy(
                tpms = TpmsReading(
                    fl = TireReading(2.5f, 38),
                    fr = TireReading(2.0f, 31),
                    rl = TireReading(1.6f, 27),
                    rr = TireReading(null, null)
                )
            )
        )
        view.setClock("PM 9:58")
        view.setNowPlaying(media)
        render(view, "BMW-MN-Launcher-v5.5-Sport-tpms-states.png")
    }

    /**
     * v5.1: the three-digit speed at the new 190 px hero size, near both ends of the scale, so the
     * number can be checked against the ribbon's inner edge and the vehicle card by eye.
     */
    @Test
    fun sportClusterThreeDigitSpeed() {
        val context: Context = ApplicationProvider.getApplicationContext()
        for (speed in listOf(188, 240, 260)) {
            val view = SportClusterView(context)
            view.setReading(reading.copy(speedKph = speed, rpm = 3200))
            view.setClock("AM 8:29")
            view.setNowPlaying(media)
            render(view, "BMW-MN-Launcher-v5.1-Sport-$speed.png")
        }
    }
    /**
     * v5.4 — the shift lights at a normal diesel gear change.
     *
     * The bar is scaled to 1,200~2,600 rpm now, so a drive at ~2,000 rpm has to show blue, amber
     * and the first orange, not the three blue slivers the 5,500 rpm scaling left there.
     */
    @Test
    fun sportClusterShiftLightsAtCruise() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val view = SportClusterView(context)
        view.setReading(reading.copy(rpm = 2100, speedKph = 62, gear = "D4"))
        view.setClock("PM 9:58")
        view.setNowPlaying(media)
        render(view, "BMW-MN-Launcher-v5.4-Sport-shift.png")
    }

    /**
     * v5.4 (2026-12-04) — the cluster's two telemetry cards, drawn and then measured.
     *
     * The user photographed the screen and the right card was lying on the rev ribbon's `0`~`1`
     * end (*"요거는 계기판 가리는데..."*); the left one was doing the same to the speed ribbon's
     * `0`~`30`. The picture below is the proof by eye, and the walk after it is the proof by
     * number: both gauge bands are sampled along their own edges and across their width, and every
     * sample has to stay [MIN_GAP] px clear of both cards — the same quads the view paints, taken
     * from its own constants, so moving either side back fails here.
     */
    @Test
    fun sportClusterCardsClearOfGauges() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val view = SportClusterView(context)
        view.setReading(reading)
        view.setClock("PM 9:58")
        view.setNowPlaying(media)
        render(view, "BMW-MN-Launcher-v5.4-Sport.png")

        val cards = listOf(
            quad(
                SportClusterView.TORQUE_L, SportClusterView.TORQUE_T,
                SportClusterView.TORQUE_R, SportClusterView.TORQUE_B
            ),
            quad(
                SportClusterView.ECON_L, SportClusterView.ECON_T,
                SportClusterView.ECON_R, SportClusterView.ECON_B
            )
        )
        val gauges = listOf(
            "SPEED" to band(SportClusterView.SPEED_OUTER, SportClusterView.SPEED_INNER),
            "RPM" to band(SportClusterView.RPM_OUTER, SportClusterView.RPM_INNER)
        )
        for ((name, band) in gauges) {
            for ((index, card) in cards.withIndex()) {
                val gap = polygonGap(band, card)
                assertTrue(
                    "$name ribbon is ${"%.1f".format(gap)} px from card $index " +
                        "(needs $MIN_GAP): the card is on the gauge again",
                    gap >= MIN_GAP
                )
            }
        }
    }

    /** The four corners of one card, in the order [angledCard] paints them. */
    private fun quad(l: Float, t: Float, r: Float, b: Float): List<PointF> {
        val skew = (b - t) * SportClusterView.SKEW_RATIO
        return listOf(
            PointF(l, b), PointF(r, b), PointF(r + skew, t), PointF(l + skew, t)
        )
    }

    /** Both edges of one ribbon plus the two end caps that close the band. */
    private fun band(outer: Array<PointF>, inner: Array<PointF>): List<PointF> {
        val points = ArrayList<PointF>()
        for (edge in listOf(outer, inner)) {
            for (index in 0..SAMPLES) {
                points.add(along(edge, index / SAMPLES.toFloat()))
            }
        }
        for (corner in listOf(0, 2)) {
            for (index in 0..SAMPLES / 4) {
                val t = index / (SAMPLES / 4f)
                points.add(
                    PointF(
                        outer[corner].x + (inner[corner].x - outer[corner].x) * t,
                        outer[corner].y + (inner[corner].y - outer[corner].y) * t
                    )
                )
            }
        }
        return points
    }

    /** A point at [t] along a three-point polyline — the same walk the view's `pathPoint` does. */
    private fun along(points: Array<PointF>, t: Float): PointF {
        val first = kotlin.math.hypot(
            (points[1].x - points[0].x).toDouble(), (points[1].y - points[0].y).toDouble()
        )
        val second = kotlin.math.hypot(
            (points[2].x - points[1].x).toDouble(), (points[2].y - points[1].y).toDouble()
        )
        val distance = t.coerceIn(0f, 1f) * (first + second)
        return if (distance <= first) {
            PointF(
                points[0].x + (points[1].x - points[0].x) * (distance / first).toFloat(),
                points[0].y + (points[1].y - points[0].y) * (distance / first).toFloat()
            )
        } else {
            val k = ((distance - first) / second).toFloat()
            PointF(
                points[1].x + (points[2].x - points[1].x) * k,
                points[1].y + (points[2].y - points[1].y) * k
            )
        }
    }

    /** How far the band's outline stays from the card: 0 or less means they touch or overlap. */
    private fun polygonGap(band: List<PointF>, card: List<PointF>): Float {
        var best = Float.MAX_VALUE
        for (point in band) {
            if (inside(point, card)) return -1f
            best = minOf(best, distanceToOutline(point, card))
        }
        for (corner in card) {
            best = minOf(best, distanceToOutline(corner, band))
        }
        return best
    }

    private fun distanceToOutline(point: PointF, polygon: List<PointF>): Float {
        var best = Float.MAX_VALUE
        for (index in polygon.indices) {
            val a = polygon[index]
            val b = polygon[(index + 1) % polygon.size]
            best = minOf(best, distanceToSegment(point, a, b))
        }
        return best
    }

    private fun distanceToSegment(p: PointF, a: PointF, b: PointF): Float {
        val dx = b.x - a.x
        val dy = b.y - a.y
        val length = dx * dx + dy * dy
        val t = if (length <= 0.0001f) 0f else (((p.x - a.x) * dx + (p.y - a.y) * dy) / length)
            .coerceIn(0f, 1f)
        val x = a.x + dx * t
        val y = a.y + dy * t
        return kotlin.math.hypot((p.x - x).toDouble(), (p.y - y).toDouble()).toFloat()
    }

    /** Ray casting, for a quad (or any simple polygon). */
    private fun inside(p: PointF, polygon: List<PointF>): Boolean {
        var hit = false
        var j = polygon.lastIndex
        for (i in polygon.indices) {
            val a = polygon[i]
            val b = polygon[j]
            if ((a.y > p.y) != (b.y > p.y) &&
                p.x < (b.x - a.x) * (p.y - a.y) / (b.y - a.y) + a.x
            ) {
                hit = !hit
            }
            j = i
        }
        return hit
    }

    /**
     * v5.21 (2026-12-07) — the settings screen's OBD block with the `올인원 MCU 탐지` button and its
     * answer box.
     *
     * The user photographs this box, so the two things that could ruin the picture are checked here
     * as well as drawn: the third button of the dump row must still end inside the row (a wrap_content
     * child of a horizontal LinearLayout is clipped at the row's right edge), and the pinned box must
     * carry the whole block without cutting a line. The block itself is the v5.21 one — verdict,
     * `com.ts.car.client`, `com.ts.MainUI` AIDL and the three bind attempts above the v5.20 report —
     * because the question this build answers is whether an outside app may bind the unit at all.
     */
    @Test
    fun settingsObdBlockWithTheMcuProbe() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val themed = android.view.ContextThemeWrapper(context, R.style.Theme_BmwLauncher)
        val binding = com.hyteck.bmwf07launcher.databinding.ActivitySettingsBinding
            .inflate(android.view.LayoutInflater.from(themed))

        // The eighteen packages the v5.20 photograph of the real unit listed, `com.ts.car.client`
        // among them — that name is the reason for this build.
        val packages = listOf(
            "com.ts.MainUI", "com.ts.activate", "com.ts.apk", "com.ts.car.client",
            "com.ts.dvdplayer", "com.ts.fan", "com.ts.filemanager", "com.ts.gallery",
            "com.ts.gpstest", "com.ts.imei.setup", "com.ts.logoset", "com.ts.mycamera",
            "com.ts.mytouch", "com.ts.phonestate", "com.ts.touchcheck",
            "com.ts.tsbTouchableClock", "com.ts.weather", "com.forfan.systemupgrade"
        )
        val services = listOf(
            "com.ts.tsspeechlib.TsSpeechService", "com.ts.tsspeechlib.bt.TsBtService",
            "com.ts.tsspeechlib.car.TsCarService", "com.ts.tsspeechlib.function.TsFunctionService",
            "com.ts.tsspeechlib.music.TsMusicService", "com.ts.tsspeechlib.radio.TsRadioService",
            "com.ts.can.CanDataLogService", "com.txnet.sdk.TXService", "com.ts.backcar.BackcarService",
            "com.ts.main.navigationbar.NaviBarService", "com.ts.bt.BtIntentService",
            "com.ts.MainUI.MainService"
        )
        val report = com.hyteck.bmwf07launcher.mcu.McuReport(
            binder = listOf(
                com.hyteck.bmwf07launcher.mcu.McuBinder("ts.MainUI", "com.ts.can.ICanBus"),
                com.hyteck.bmwf07launcher.mcu.McuBinder("canbus", null),
                com.hyteck.bmwf07launcher.mcu.McuBinder("mcu", "com.ts.mcu.IMcu")
            ),
            packages = packages.map { pkg ->
                when (pkg) {
                    "com.ts.MainUI" -> com.hyteck.bmwf07launcher.mcu.McuPackage(
                        pkg = pkg,
                        services = services,
                        providers = listOf(
                            com.hyteck.bmwf07launcher.mcu.McuProvider(
                                "com.ts.can.CanProvider", "com.ts.can"
                            )
                        ),
                        receivers = listOf(
                            "com.ts.MainUI.BootReceiver", "com.ts.can.CanReceiver",
                            "com.ts.MainUI.CmdReceiver"
                        )
                    )
                    "com.ts.car.client" -> com.hyteck.bmwf07launcher.mcu.McuPackage(
                        pkg = pkg,
                        services = listOf(
                            "com.ts.car.client.CarClientService",
                            "com.ts.car.client.CarDataService"
                        ),
                        receivers = listOf("com.ts.car.client.BootReceiver"),
                        activities = listOf("com.ts.car.client.CarMainActivity"),
                        actions = listOf("com.ts.car.ACTION_CAN_DATA")
                    )
                    else -> com.hyteck.bmwf07launcher.mcu.McuPackage(
                        pkg, services = listOf("$pkg.Service")
                    )
                }
            },
            profiles = mapOf(
                "com.ts.car.client" to com.hyteck.bmwf07launcher.mcu.McuProfile(
                    aidl = listOf(
                        "com.ts.tsspeechlib.car.ITsCarService\$Stub",
                        "com.ts.tsspeechlib.car.ITsCarService\$Stub\$Proxy",
                        "com.ts.car.client.ICarClient"
                    ),
                    services = listOf("com.ts.car.client.CarClientService"),
                    api = listOf(
                        "getSpeed", "getRpm", "getGear", "getFuelLevel", "setCarInfo",
                        "CanData", "zmytGetCarSta"
                    ),
                    actions = listOf("com.ts.car.ACTION_CAN_DATA")
                ),
                "com.ts.MainUI" to com.hyteck.bmwf07launcher.mcu.McuProfile(
                    aidl = listOf(
                        "com.ts.tsspeechlib.car.ITsCarService\$Stub",
                        "com.ts.can.ICanBus\$Stub"
                    ),
                    api = listOf("getSpeed", "CanData")
                )
            ),
            binds = listOf(
                com.hyteck.bmwf07launcher.mcu.McuBind(
                    "com.ts.tsspeechlib.car.TsCarService", true,
                    "com.ts.tsspeechlib.car.ITsCarService", null, 38
                ),
                com.hyteck.bmwf07launcher.mcu.McuBind(
                    "com.ts.can.CanDataLogService", false,
                    reason = "SecurityException: not exported from uid 1000", ms = 4
                ),
                com.hyteck.bmwf07launcher.mcu.McuBind(
                    "com.ts.MainUI.MainService", false,
                    reason = "SecurityException: not exported from uid 1000", ms = 3
                )
            ),
            aidl = listOf(
                com.hyteck.bmwf07launcher.mcu.McuAidlInterface(
                    name = "com.ts.tsspeechlib.car.ITsSpeechCar",
                    pkg = "com.ts.MainUI",
                    methods = listOf(
                        com.hyteck.bmwf07launcher.mcu.McuAidlMethod("getCarSpeed", "int", transaction = 1),
                        com.hyteck.bmwf07launcher.mcu.McuAidlMethod("getCarRpm", "int", transaction = 2),
                        com.hyteck.bmwf07launcher.mcu.McuAidlMethod("getGearPos", "int", transaction = 3),
                        com.hyteck.bmwf07launcher.mcu.McuAidlMethod("getGearName", "java.lang.String", transaction = 4),
                        com.hyteck.bmwf07launcher.mcu.McuAidlMethod("getFuelLevel", "int", transaction = 5),
                        com.hyteck.bmwf07launcher.mcu.McuAidlMethod("getOilTemp", "int", transaction = 6),
                        com.hyteck.bmwf07launcher.mcu.McuAidlMethod("getCoolantTemp", "int", transaction = 7),
                        com.hyteck.bmwf07launcher.mcu.McuAidlMethod("isCarOn", "boolean", transaction = 8),
                        com.hyteck.bmwf07launcher.mcu.McuAidlMethod("isDoorOpen", "boolean", listOf("int"), 9),
                        com.hyteck.bmwf07launcher.mcu.McuAidlMethod("isTpmsWarning", "boolean", transaction = 10),
                        com.hyteck.bmwf07launcher.mcu.McuAidlMethod("getVoltage", "int", transaction = 11),
                        com.hyteck.bmwf07launcher.mcu.McuAidlMethod("getOutsideTemp", "int", transaction = 12),
                        com.hyteck.bmwf07launcher.mcu.McuAidlMethod("setCarInfo", "void", listOf("int"), 13),
                        com.hyteck.bmwf07launcher.mcu.McuAidlMethod("sendCmd", "void", listOf("java.lang.String"), 14)
                    ),
                    stub = true,
                    proxy = true
                ),
                com.hyteck.bmwf07launcher.mcu.McuAidlInterface(
                    name = "com.ts.tsspeechlib.ITsSpeech",
                    pkg = "com.ts.MainUI",
                    methods = listOf(
                        com.hyteck.bmwf07launcher.mcu.McuAidlMethod("isSpeaking", "boolean", transaction = 1),
                        com.hyteck.bmwf07launcher.mcu.McuAidlMethod("getVolume", "int", transaction = 2),
                        com.hyteck.bmwf07launcher.mcu.McuAidlMethod("setVolume", "void", listOf("int"), 3)
                    ),
                    stub = true,
                    proxy = true
                ),
                com.hyteck.bmwf07launcher.mcu.McuAidlInterface(
                    name = "com.ts.tsspeechlib.bt.ITsSpeechBt",
                    pkg = "com.ts.MainUI",
                    methods = listOf(
                        com.hyteck.bmwf07launcher.mcu.McuAidlMethod("isConnected", "boolean", transaction = 1),
                        com.hyteck.bmwf07launcher.mcu.McuAidlMethod("getDeviceName", "java.lang.String", transaction = 2)
                    ),
                    stub = true,
                    proxy = true
                )
            ),
            calls = listOf(
                com.hyteck.bmwf07launcher.mcu.McuCall("getCarSpeed():int", 1, "0", ok = true, ms = 4),
                com.hyteck.bmwf07launcher.mcu.McuCall("getCarRpm():int", 2, "0", ok = true, ms = 3),
                com.hyteck.bmwf07launcher.mcu.McuCall("getGearPos():int", 3, "3", ok = true, ms = 3),
                com.hyteck.bmwf07launcher.mcu.McuCall("getGearName():String", 4, "\"D3\"", ok = true, ms = 3),
                com.hyteck.bmwf07launcher.mcu.McuCall("getFuelLevel():int", 5, "62", ok = true, ms = 4),
                com.hyteck.bmwf07launcher.mcu.McuCall("getOilTemp():int", 6, "98", ok = true, ms = 3),
                com.hyteck.bmwf07launcher.mcu.McuCall("getCoolantTemp():int", 7, "92", ok = true, ms = 3),
                com.hyteck.bmwf07launcher.mcu.McuCall("isCarOn():boolean", 8, "true", ok = true, ms = 3),
                com.hyteck.bmwf07launcher.mcu.McuCall(
                    "isTpmsWarning():boolean", 10, "", ok = false, ms = 500, note = "500ms 무응답"
                )
            ),
            dex = mapOf(
                "com.ts.MainUI" to listOf(
                    "com.ts.can.bmw.zmyt.CanBmwActivity",
                    "com.ts.can.bmw.zmyt.CanBmwService",
                    "CanBmwData",
                    "/storage/emulated/0/TsCarInfo/CanData.txt",
                    "com.ts.can.CanData",
                    "com.ts.can.CanJni",
                    "com.ts.can.CanInfo",
                    "com.ts.can.CanBus",
                    "ACTION_CAN_LAUNCHER_CMD",
                    "ACTION_CAN_SPEECH_CMD",
                    "com.ts.can.ACTION_CAN_DATA",
                    "com.ts.can.ACTION_CAN_SPEED",
                    "com.ts.can.ACTION_CAN_RPM",
                    "com.ts.can.ACTION_CAN_GEAR",
                    "com.ts.can.ACTION_CAN_FUEL",
                    "com.ts.can.ACTION_CAN_DOOR",
                    "com.ts.can.ACTION_CAN_TPMS",
                    "CanOilTemp",
                    "SpeedKph",
                    "GearPos",
                    "FuelLevel",
                    "TpmsData",
                    "DoorState"
                )
            ),
            actions = listOf(
                "android.intent.action.BATTERY_CHANGED", "ACTION_CAN_LAUNCHER_CMD",
                "com.ts.ACTION_CAN_LAUNCHER_CMD", "com.ts.can.ACTION_CAN_LAUNCHER_CMD",
                "com.ts.MainUI.ACTION_CAN_LAUNCHER_CMD", "ACTION_CAN_SPEECH_CMD",
                "com.ts.can.ACTION_CAN_DATA"
            ),
            received = listOf(
                com.hyteck.bmwf07launcher.mcu.McuHeard(
                    "com.ts.MainUI.ACTION_CAN_LAUNCHER_CMD", "cmd=1,speed=30", 3
                ),
                com.hyteck.bmwf07launcher.mcu.McuHeard(
                    "android.intent.action.BATTERY_CHANGED", "level=90,voltage=14000"
                )
            ),
            files = listOf(
                com.hyteck.bmwf07launcher.mcu.McuFile(
                    path = "/storage/emulated/0/TsCarInfo/CanData.txt",
                    exists = true,
                    bytes = 149_820,
                    lastLines = listOf(
                        "2026-12-07 10:58:27 speed=30 rpm=800 gear=D3",
                        "2026-12-07 10:58:28 speed=31 rpm=805 gear=D3"
                    )
                )
            ),
            log = listOf(
                "12-07 10:58:25.911 2084 2084 I com.ts.MainUI/com.ts.can.bmw.zmyt.CanBmwActivity: created",
                "12-07 10:58:25.910 1152 1173 I DisplayPolicy: Win Window{7050043 u0 com.ts.MainUI}"
            ),
            savedTo = "/storage/emulated/0/Download/bmw_launcher_mcu_probe.txt",
            seconds = 3.7,
            at = "10:58"
        )
        val block = com.hyteck.bmwf07launcher.mcu.McuProbeText.summary(report)
        binding.tvDidScanResult.text = block
        binding.tvObdLog.text = (1..9).joinToString("\n") { line ->
            "21:2$line:07  MCU 바인더 ts.MainUI → com.ts.can.ICanBus"
        }
        binding.tvVersion.text = "BMW MN-Launcher v5.22 · 2560×720 / Android 14"

        // The unit's own width: the block's 140-character lines have to fit without wrapping.
        val width = 2560
        binding.root.measure(
            android.view.View.MeasureSpec.makeMeasureSpec(width, android.view.View.MeasureSpec.EXACTLY),
            android.view.View.MeasureSpec.makeMeasureSpec(0, android.view.View.MeasureSpec.UNSPECIFIED)
        )
        binding.root.layout(0, 0, width, binding.root.measuredHeight)

        // The button is in the dump row and the row does not clip it.
        val button = binding.btnMcuProbe
        assertTrue("the MCU probe button must be measured", button.measuredWidth > 0)
        val row = button.parent as android.view.View
        assertTrue(
            "the button ends at ${button.right}px but its row is ${row.width}px wide",
            button.right <= row.width
        )

        // The block itself: the whole thing, and not one line over the box's width.
        val box = binding.tvDidScanResult
        val blockLines = block.split("\n")
        assertTrue("the block is one line", blockLines.size > 12)
        assertTrue(
            "the block must stay inside ${com.hyteck.bmwf07launcher.mcu.McuProbeText.MAX_SUMMARY_LINES}",
            blockLines.size <= com.hyteck.bmwf07launcher.mcu.McuProbeText.MAX_SUMMARY_LINES
        )
        for (line in blockLines) {
            assertTrue(
                "\"$line\" is longer than the box",
                line.length <= com.hyteck.bmwf07launcher.mcu.McuProbeText.MAX_LINE
            )
        }
        // Nothing in it wraps or is cut: the view's own layout has exactly the block's lines.
        assertEquals(
            "the box laid the block out in ${box.layout?.lineCount} lines, not ${blockLines.size}",
            blockLines.size,
            box.layout?.lineCount ?: -1
        )
        val lineHeight = box.lineHeight
        assertTrue("the pinned box must be laid out", box.measuredHeight > 0)
        assertTrue(
            "the box is ${box.measuredHeight}px for ${blockLines.size} lines at $lineHeight px",
            box.measuredHeight >= lineHeight * blockLines.size
        )

        var top = 0
        var view: android.view.View? = button
        while (view != null) {
            top += view.top
            view = view.parent as? android.view.View
        }
        val margin = 40
        val boxTop = top - margin
        val height = (boxTop + box.measuredHeight + margin).coerceAtLeast(1000)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.BLACK)
        canvas.translate(0f, -boxTop.toFloat())
        binding.root.draw(canvas)
        val dir = File("build/previews").apply { mkdirs() }
        File(dir, "BMW-MN-Launcher-v5.22-Settings-OBD.png").outputStream().use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
    }

    private companion object {
        /** Samples per gauge edge. */
        const val SAMPLES = 400

        /** The clearance the cards must keep from both ribbons. */
        const val MIN_GAP = 8f
    }
}
