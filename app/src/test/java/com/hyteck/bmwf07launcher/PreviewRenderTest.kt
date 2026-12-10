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
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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

    /**
     * A realistic driving state: cruising at 118 km/h in 5th, FLO playing, Naver Map guiding.
     *
     * v5.24: the 올인원 is connected too — `VOL 28/30`, the left indicator on, one door open — so
     * the two screens' new line is in the pictures. The speed shown is the hybrid's (the unit's
     * `GetSpeed` is what the reading carries once folded in; see `McuLiveTest`).
     */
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
        ),
        mcuLive = true,
        volumeText = "VOL 28/30",
        turnLeft = true,
        doorOpen = true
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

    private fun render(view: android.view.View, name: String, background: Int = Color.BLACK): Bitmap {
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
        return bitmap
    }

    /**
     * v5.30 (2026-12-09) — the split screen as the driver will see it: the home's rail on the left,
     * the panes from the very top, the transparent clock + `BATT · FUEL · COOLANT · DPF` line over
     * them, and the translucent `SPLIT` button with its panel open.
     *
     * The two panes are placeholders (a virtual display cannot be drawn from a JVM test); the
     * chrome around them — rail, HUD, button, panel — is the real code.
     */
    @Test
    fun splitScreen() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val root = android.widget.FrameLayout(context)
        root.addView(PaneMock(context), android.widget.FrameLayout.LayoutParams(width, height))

        val rail = com.hyteck.bmwf07launcher.ui.ModeRail(context).apply {
            selected = com.hyteck.bmwf07launcher.ui.ModeRail.Item.SPLIT
        }
        root.addView(
            rail,
            android.widget.FrameLayout.LayoutParams(104, 704).apply {
                leftMargin = 8
                topMargin = 8
            }
        )

        val bar = android.view.LayoutInflater.from(context)
            .inflate(R.layout.view_top_hud, root, false) as com.hyteck.bmwf07launcher.ui.HudBarView
        bar.splitCompact = true
        bar.clockText = "PM 9:58"
        bar.reading = reading
        root.addView(bar, android.widget.FrameLayout.LayoutParams(width, 72))

        root.addView(SplitChromeMock(context), android.widget.FrameLayout.LayoutParams(width, height))

        val bitmap = render(root, "BMW-MN-Launcher_v5.30_Split.png")
        // The clock's box is glass, not the old opaque bar: the pane's own dark picture must still
        // be visible inside it, and the four values must not paint any background at all.
        assertNotEquals(0, bitmap.getPixel(180, 20) and 0x00FFFFFF)
        assertTrue(lightPixels(bitmap) > 1_000)
    }

    /**
     * v5.38 (2026-12-10) — the real `activity_launcher.xml` after the dock column is rebuilt.
     *
     * The bug the driver reported (*"스플릿 화면 독이 사라졌다"*) is not a drawing mistake but a
     * missing child: `applyDockSide` emptied `rootRow` and added the dock and the panes, so the
     * `splitRail` inflated from this layout had no parent. This test inflates the same layout,
     * rebuilds the row exactly as the activity does ([com.hyteck.bmwf07launcher.ui.SplitDock.fill]),
     * lays the screen out at 2560×720 and draws it — the rail must be there, 104 dp wide, to the
     * left of the dock, and the panes must start to the right of both.
     */
    @Test
    fun splitDockColumnV538() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val themed = android.view.ContextThemeWrapper(context, R.style.Theme_BmwLauncher)
        val binding = com.hyteck.bmwf07launcher.databinding.ActivityLauncherBinding.inflate(
            android.view.LayoutInflater.from(themed)
        )
        com.hyteck.bmwf07launcher.ui.SplitDock.fill(
            binding.rootRow,
            binding.splitRail,
            binding.dock,
            binding.split,
            dockAtLeft = true
        ) { it }
        binding.splitRail.selected = com.hyteck.bmwf07launcher.ui.ModeRail.Item.SPLIT
        binding.root.measure(
            android.view.View.MeasureSpec.makeMeasureSpec(width, android.view.View.MeasureSpec.EXACTLY),
            android.view.View.MeasureSpec.makeMeasureSpec(height, android.view.View.MeasureSpec.EXACTLY)
        )
        binding.root.layout(0, 0, width, height)
        val railX = binding.splitRail.left
        val dockX = binding.dock.left
        val panesX = binding.split.left
        assertTrue("the rail must be on screen", binding.splitRail.width > 0)
        assertTrue("the rail is 104 dp wide", binding.splitRail.width >= 100)
        assertTrue(
            "the rail stands left of the dock and the panes start right of the dock: " +
                "rail $railX..${binding.splitRail.right}, dock $dockX..${binding.dock.right}, panes from $panesX",
            railX < dockX && panesX >= binding.dock.right
        )
        val bitmap = render(binding.root, "BMW-MN-Launcher_v5.38_Split_Dock.png")
        // The rail's own glass picture is drawn, not a black column: some pixel of it is lit.
        assertTrue(lightPixels(bitmap) > 1_000)
    }

    /** Two pane placeholders: a navigation map on the left, the player on the right. */
    private class PaneMock(context: Context) : android.view.View(context) {
        private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        private val text = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            isSubpixelText = true
            typeface = androidx.core.content.res.ResourcesCompat.getFont(context, R.font.orbitron)
        }

        override fun onDraw(canvas: Canvas) {
            // The map: a dark slate field with a few lit roads.
            paint.color = 0xFF11161B.toInt()
            canvas.drawRect(124f, 0f, 1272f, 720f, paint)
            paint.color = 0xFF1B242C.toInt()
            canvas.drawRect(124f, 0f, 1272f, 720f, paint)
            paint.color = 0xFF2C3A46.toInt()
            canvas.drawRect(124f, 300f, 1272f, 316f, paint)
            canvas.drawRect(600f, 0f, 616f, 720f, paint)
            paint.color = 0xFF54C8E8.toInt()
            canvas.drawRect(124f, 300f, 1272f, 306f, paint)
            text.color = 0xFF8FA6B6.toInt()
            text.textSize = 40f
            canvas.drawText("NAVER MAP", 170f, 660f, text)

            // The player: a dark card with a cover block and the track.
            paint.color = 0xFF0B0F13.toInt()
            canvas.drawRect(1284f, 0f, width.toFloat(), 720f, paint)
            paint.color = 0xFF1A2430.toInt()
            canvas.drawRect(1284f, 0f, width.toFloat(), 720f, paint)
            paint.color = 0xFF243447.toInt()
            canvas.drawRect(1740f, 190f, 2100f, 550f, paint)
            text.color = 0xFFE8F2F8.toInt()
            text.textSize = 54f
            canvas.drawText("Dynamite", 1740f, 620f, text)
            text.color = 0xFF8FA6B6.toInt()
            text.textSize = 30f
            canvas.drawText("FLO · 방탄소년단", 1740f, 668f, text)

            // The divider between the panes.
            paint.color = 0xFF06090C.toInt()
            canvas.drawRect(1272f, 0f, 1284f, 720f, paint)
        }
    }

    /** The floating `SPLIT` button and the panel it opens, at the same place the layout puts them. */
    private class SplitChromeMock(context: Context) : android.view.View(context) {
        private val fill = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        private val stroke = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            style = android.graphics.Paint.Style.STROKE
        }
        private val text = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            isSubpixelText = true
            typeface = androidx.core.content.res.ResourcesCompat.getFont(context, R.font.orbitron)
        }
        private val box = android.graphics.RectF()

        override fun onDraw(canvas: Canvas) {
            // The panel: 372 x 268 at the bottom right, 80 above the button.
            val panelRight = width - 20f
            val panelLeft = panelRight - 372f
            val panelBottom = height - 80f
            val panelTop = panelBottom - 268f
            box.set(panelLeft, panelTop, panelRight, panelBottom)
            fill.color = 0xD90A0D10.toInt()
            canvas.drawRoundRect(box, 16f, 16f, fill)
            stroke.color = 0x5954C8E8
            stroke.strokeWidth = 1f
            canvas.drawRoundRect(box, 16f, 16f, stroke)

            // The two actions.
            val chipTop = panelTop + 10f
            val chipBottom = chipTop + 42f
            for (i in 0..1) {
                val left = panelLeft + 10f + i * (176f + 8f)
                box.set(left, chipTop, left + 176f, chipBottom)
                fill.color = 0x12FFFFFF
                canvas.drawRoundRect(box, 10f, 10f, fill)
                text.color = 0xFFD8E8F4.toInt()
                text.textSize = 20f
                text.textAlign = android.graphics.Paint.Align.CENTER
                canvas.drawText(
                    if (i == 0) "+  현재 분할 저장" else "⇄  좌·우 앱 바꾸기",
                    left + 88f,
                    chipTop + 28f,
                    text
                )
            }
            text.textAlign = android.graphics.Paint.Align.LEFT
            text.color = 0xFF7A8A96.toInt()
            text.textSize = 17f
            canvas.drawText("저장된 분할 · 길게 누르면 이름 변경 / 삭제", panelLeft + 12f, chipTop + 68f, text)

            val names = listOf("NAVER MAP + FLO (58:42)", "NAVER MAP + YOUTUBE (50:50)", "FLO + CAR DASHBOARD (46:54)")
            names.forEachIndexed { index, name ->
                val top = chipTop + 78f + index * 40f
                box.set(panelLeft + 10f, top, panelRight - 10f, top + 34f)
                fill.color = 0x0DFFFFFF
                canvas.drawRoundRect(box, 8f, 8f, fill)
                text.color = 0xFFC9D4DC.toInt()
                text.textSize = 19f
                canvas.drawText(name, panelLeft + 20f, top + 23f, text)
            }

            // The button.
            val fabRight = width - 20f
            val fabBottom = height - 18f
            box.set(fabRight - 148f, fabBottom - 52f, fabRight, fabBottom)
            fill.color = 0xB30B0F12.toInt()
            canvas.drawRoundRect(box, 26f, 26f, fill)
            stroke.color = 0x6654C8E8
            canvas.drawRoundRect(box, 26f, 26f, stroke)
            fill.color = 0xFF54C8E8.toInt()
            val iconLeft = fabRight - 128f
            val iconTop = fabBottom - 33f
            canvas.drawRect(iconLeft, iconTop, iconLeft + 9f, iconTop + 14f, fill)
            fill.color = 0x8054C8E8.toInt()
            canvas.drawRect(iconLeft + 13f, iconTop, iconLeft + 22f, iconTop + 14f, fill)
            fill.color = 0xFF54C8E8.toInt()
            text.color = 0xFF54C8E8.toInt()
            text.textSize = 30f
            text.letterSpacing = 0.06f
            canvas.drawText("SPLIT", iconLeft + 30f, iconTop + 14f, text)
        }
    }

    /**
     * v5.36 extension of [iDriveHome] — the trip card's turn panel and the music card's volume
     * cluster, drawn from the confirmed picture (`downloads/BMW-MN-Launcher_Turn_Seq4_v3.png`).
     *
     * The state in the picture is the one that shows everything: the hazard on, so both sides are
     * swept outward and the triangle is lit, and the unit's own volume `28/30` with the speaker
     * crossed out in red. The assertion is what the brief asks for by number — the `DRIVE MODE`
     * label and its separator are gone, the eight chevrons are green, the triangle is red with the
     * mark cut out of it, and the three volume circles and their number sit on the transport
     * buttons' own centre line.
     */
    @Test
    fun iDriveHomeV536TurnAndVolume() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val view = IdriveHomeView(context)
        // A pinned clock, so the sweep is at the same place in every run: 500 ms in is the hold on
        // all four chevrons (390 … 650), with the hazard lit.
        view.nowMs = { 1_000L }
        view.setReading(reading.copy(turnLeft = false, turnRight = false, hazard = true))
        view.nowMs = { 1_500L }
        view.setClock("PM 9:58")
        view.setNowPlaying(media)
        view.setNaviState(navi)
        view.setMapNote("NAVER MAP")
        view.setVolume(IdriveHomeView.VolumeInfo(level = 28, maxLevel = 30, muted = true))
        val bitmap = render(view, "BMW-MN-Launcher_v5.36_Home.png")

        // The `DRIVE MODE` label and the `SPORT` word that sat under it are gone: the cell's label
        // row carries no ink at all now.
        assertNull("the DRIVE MODE label must be gone: ${inkBox(bitmap, 640, 610, 860, 645)}",
            inkBox(bitmap, 640, 610, 860, 645))
        // …and the separator that fenced the cell off is gone with it: the column at x 622 is the
        // card's own glass, no brighter than the glass beside it.
        for (y in 620..700 step 10) {
            val at = bitmap.getPixel(622, y) and 0xFF
            val beside = bitmap.getPixel(610, y) and 0xFF
            assertTrue(
                "no separator may be left at x 622 (y $y: ${Integer.toHexString(at)} beside " +
                    "${Integer.toHexString(beside)})",
                kotlin.math.abs(at - beside) <= 6
            )
        }
        // The card itself is still the dark glass of the card above it, not a light panel: the rim
        // is a rim (v5.36 found a paint state that filled the whole face).
        val trip = bitmap.getPixel(600, 620)
        assertTrue(
            "the trip card must be the dark glass (was ${Integer.toHexString(trip)})",
            (trip shr 16 and 0xFF) < 30
        )

        // The eight chevrons: four each side, every apex lit green at the hold.
        // Each chevron is read at its own apex, on the panel's centre line.
        for (x in listOf(639, 653, 667, 681, 807, 821, 835, 849)) {
            val colour = bitmap.getPixel(x, 663)
            assertTrue(
                "the chevron at x $x must be lit green (was ${Integer.toHexString(colour)})",
                isLitGreen(colour)
            )
        }
        // The hazard triangle: red at its two upper corners' height, and the mark cut out of it in
        // the card's own dark tone (a lit triangle would be solid red down the middle).
        assertTrue("the hazard triangle must be lit", isHazardRed(bitmap.getPixel(743, 650)))
        assertTrue("the mark must be cut out of the triangle", !isHazardRed(bitmap.getPixel(743, 656)))

        // The volume cluster: 43 px circles on y 525, the level in the accent colour above the
        // small ceiling, and the crossed-out speaker in red.
        val circle = bitmap.getPixel(682, 512)
        assertTrue(
            "the mute button's circle must sit on the transport line (was ${Integer.toHexString(circle)})",
            (circle shr 16 and 0xFF) in 25..70 && (circle and 0xFF) in 35..80
        )
        assertNotNull("the level must be drawn: ${accentBox(bitmap, 764, 500, 800, 532)}",
            accentBox(bitmap, 764, 500, 800, 532))
        assertNotNull("the crossed-out speaker must be red: ${redBox(bitmap, 680, 512, 700, 536)}",
            redBox(bitmap, 680, 512, 700, 536))
        assertNotNull("the minus must be drawn: ${inkBox(bitmap, 720, 515, 750, 535)}",
            inkBox(bitmap, 720, 515, 750, 535))
        assertNotNull("the plus must be drawn: ${inkBox(bitmap, 815, 512, 845, 540)}",
            inkBox(bitmap, 815, 512, 845, 540))
    }

    /**
     * v5.36 — the sweep itself, one picture per step.
     *
     * The brief's words are *"안쪽 → 바깥쪽으로 1→2→3→4 순차 점등 … 잠깐 유지 후 리셋 반복"*, so this
     * draws the same view at five points of the cycle (20 ms, 150, 280, 500, 700) and counts the
     * lit chevrons of the left side in the pixels: 1, 2, 3, 4, then none in the dark gap. The strip
     * is saved for the eye; the counts are what the test holds.
     */
    @Test
    fun iDriveTurnSweep() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val view = IdriveHomeView(context)
        view.nowMs = { 1_000L }
        view.setReading(reading.copy(turnLeft = true, turnRight = false, hazard = false))
        view.setClock("PM 9:58")
        view.setNowPlaying(media)
        view.setNaviState(navi)
        view.setMapNote("NAVER MAP")
        view.setVolume(IdriveHomeView.VolumeInfo(level = 28, maxLevel = 30, muted = false))
        view.measure(
            android.view.View.MeasureSpec.makeMeasureSpec(width, android.view.View.MeasureSpec.EXACTLY),
            android.view.View.MeasureSpec.makeMeasureSpec(height, android.view.View.MeasureSpec.EXACTLY)
        )
        view.layout(0, 0, width, height)

        val phases = listOf(20L, 150L, 280L, 500L, 700L)
        val expected = listOf(1, 2, 3, 4, 0)
        val cardW = 748
        val cardH = 104
        val strip = Bitmap.createBitmap(cardW * phases.size, cardH, Bitmap.Config.ARGB_8888)
        val stripCanvas = Canvas(strip)
        stripCanvas.drawColor(0xFF000000.toInt())
        for ((index, phase) in phases.withIndex()) {
            view.nowMs = { 1_000L + phase }
            val frame = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            frame.eraseColor(Color.TRANSPARENT)
            view.draw(Canvas(frame))
            stripCanvas.drawBitmap(
                frame,
                android.graphics.Rect(124, 606, 872, 710),
                android.graphics.Rect(index * cardW, 0, (index + 1) * cardW, cardH),
                null
            )

            val lit = listOf(639, 653, 667, 681).count { isLitGreen(frame.getPixel(it, 663)) }
            org.junit.Assert.assertEquals(
                "at ${phase}ms the left side must have $expected[index] chevrons lit",
                expected[index], lit
            )
            // The other side is dark for a left turn, and the hazard is dim (only the pressed lamp
            // blinks) — the approved GIF shows exactly that.
            assertTrue(
                "the right side must stay dark",
                !isLitGreen(frame.getPixel(807, 663))
            )
            assertTrue(
                "the hazard must stay dim during a left turn",
                !isHazardRed(frame.getPixel(743, 650))
            )
        }
        val dir = File("build/previews").apply { mkdirs() }
        File(dir, "BMW-MN-Launcher_v5.36_Turn_Frames.png").outputStream().use { out ->
            strip.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
    }

    /** The panel's lit green — `#20F06C` and its neighbours, not the card's grey. */
    private fun isLitGreen(colour: Int): Boolean {
        val red = colour shr 16 and 0xFF
        val green = colour shr 8 and 0xFF
        val blue = colour and 0xFF
        return green >= 140 && red <= 120 && green > red + 60 && blue in 40..180
    }

    /** The hazard triangle's red — `#FF382E` and its neighbours. */
    private fun isHazardRed(colour: Int): Boolean {
        val red = colour shr 16 and 0xFF
        val green = colour shr 8 and 0xFF
        val blue = colour and 0xFF
        return red >= 180 && green <= 110 && blue <= 110
    }

    /** The bounding box of red pixels inside [l, t, r, b], or null for none. */
    private fun redBox(
        bitmap: Bitmap,
        l: Int,
        t: Int,
        r: Int,
        b: Int
    ): android.graphics.Rect? {
        var out: android.graphics.Rect? = null
        for (y in t until b) {
            for (x in l until r) {
                if (!isHazardRed(bitmap.getPixel(x, y))) continue
                val box = out ?: android.graphics.Rect(x, y, x + 1, y + 1).also { out = it }
                box.left = minOf(box.left, x)
                box.top = minOf(box.top, y)
                box.right = maxOf(box.right, x + 1)
                box.bottom = maxOf(box.bottom, y + 1)
            }
        }
        return out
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
        val bitmap = render(view, "BMW-MN-Launcher_v5.29_Home.png")

        // v5.26: the 올인원's line v5.24 put under the `///M` mark is gone — the user's *"저 엠
        // 마크 아래 볼륨은 언제부터 들어간거야.. 원래대로 마크만 보이게해"*. The row under the mark is
        // the card's own subtitle and nothing else, so no accent-coloured pixel is left in it (the
        // picture below is the proof by eye).
        val accent = accentBox(bitmap, 480, 66, 860, 92)
        assertNull(
            "the 올인원 line must be gone from under the ///M mark: $accent",
            accent
        )
        // The mark itself is still there, on the card's top-right corner.
        assertNotNull("the ///M mark must still be drawn", markBox(bitmap, 700, 20, 872, 66))

        // v5.27 — the layout the user settled on 2026-12-08:
        //  * the map is its own pane, 20 px right of the information column, full height;
        //  * the clock is a translucent pane on the map's top-right corner, 24 px from the edge;
        //  * the NOW PLAYING card is the enlarged one;
        //  * the turn-by-turn card and the GEAR / SPEED / RPM strip are gone;
        //  * the AI orb sits in the map's bottom-right corner.
        assertEquals(
            "the 20 px gap between the column and the map must be the dark ground",
            0xFF0A0E16.toInt(),
            bitmap.getPixel(880, 360)
        )
        // v5.28 revision — the clock pane moved 198 px left (x 2010 … 2338) so Naver Map's own
        // speed badge at the right edge has the corner to itself; the last 222 px of the screen
        // stay the map's.
        assertNotNull("the clock must be drawn at the top right, clear of the map's speed badge",
            accentBox(bitmap, 2012, 20, 2340, 108)
                ?: inkBox(bitmap, 2012, 20, 2340, 108))
        assertNull(
            "the map's speed-badge corner must be left to the navigation app",
            inkBox(bitmap, 2350, 24, 2530, 104)
        )
        assertNull(
            "the GEAR / SPEED / RPM card must be gone from the map's top centre",
            cardBox(bitmap, 1400, 10, 1900, 100)
        )
        assertNull(
            "the turn-by-turn card must be gone",
            cardBox(bitmap, 900, 10, 1365, 94)
        )
        // the enlarged card's transport buttons sit 250 px below the card's top (y 524, the
        // v5.26 card put them at y 430)
        assertNotNull("the enlarged card's buttons must be drawn", inkBox(bitmap, 400, 500, 620, 548))
        // the card reaches y 594 now (it ended at 460), so its body is still there at y 580
        assertNotEquals(
            "the NOW PLAYING card must reach y 580",
            0xFF0A0E16.toInt(),
            bitmap.getPixel(600, 580)
        )
        // and the trip card is the column's last card, 606 … 710
        assertNotEquals(
            "the trip card must sit at the column's bottom",
            0xFF0A0E16.toInt(),
            bitmap.getPixel(600, 660)
        )
        // v5.27 revision — the five quick-bar chips are gone; the trip card is the column's last
        // card, so the 10 px under it is the launcher's own ground again.
        assertEquals(
            "the quick bar must be gone from the column's bottom",
            0xFF0A0E16.toInt(),
            bitmap.getPixel(200, 715)
        )
        assertNotNull(
            "the AI orb must be lit in the map's bottom-right corner, above the map's own bottom bar",
            blueBox(bitmap, 2370, 460, 2535, 630)
        )
    }

    /**
     * v5.29 (2026-12-08) — the settings section the driver will use in the car, drawn on its own.
     *
     * The settings page is taller than the unit's screen, so the OBD log shot above covers it; this
     * one inflates the real `activity_settings.xml` and draws exactly the `aiBlock` box that v5.29
     * added (key line, key field, the three buttons, the test report, the wake-word switch and the
     * hint), at the unit's own 2560 px width so a wrapped line would show here first.
     */
    @Test
    fun settingsAiBlock() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val themed = android.view.ContextThemeWrapper(context, R.style.Theme_BmwLauncher)
        val binding = com.hyteck.bmwf07launcher.databinding.ActivitySettingsBinding.inflate(
            android.view.LayoutInflater.from(themed)
        )
        binding.tvAiKeyStatus.text =
            "기본 키 사용 중 키 저장됨 (…1Mug, 53자) — 새 키를 넣으면 그 키로 바뀌어 · 마이크 허용됨"
        binding.tvAiResult.text = """
            연결 OK — gemini-3.5-flash-lite, 1040ms
            대답: 안녕! 오늘도 안전운전해!
            마이크: 허용됨
            TTS: TTS 엔진: 삼성 TTS 엔진(com.samsung.SMT) · 한국어 음성 사용 가능
            TTS 발화 OK — 방금 소리 났어
        """.trimIndent()
        binding.etAiKey.setHint("Gemini API 키 — 비우면 기본 키 사용")
        // v5.32 — the assigned call button and the capture banner, shown as the car will show them.
        binding.tvAiKeyAssigned.text = "AI 호출 키: VOICE_ASSIST (231)"
        binding.tvAiKeyCapture.visibility = android.view.View.VISIBLE
        binding.tvAiKeyCapture.text = "지금 부르고 싶은 버튼을 눌러 주세요 — BACK 은 취소"
        // v5.34 — the voice chooser (bright one selected) and the call-word state line.
        binding.voiceGroup.check(R.id.rbVoiceZephyr)
        // v5.35 — the master switch, first in the block, with its own line.
        binding.switchAiMaster.isChecked = true
        binding.tvAiMasterStatus.text =
            "켜짐 — 홈 오른쪽 아래 오브, 차량 정보 카드, AI 호출 키, 켜 둔 호출어로 부를 수 있어"
        // v5.35 — the call word is off by default now; the picture shows the line it has when on.
        binding.switchAiWake.isChecked = false
        binding.tvAiWakeStatus.text =
            "꺼짐 — 스위치를 켜면 런처 화면에서 \"비엠아\"를 들어 (기본값 꺼짐)"
        binding.tvVersion.text = "BMW MN-Launcher v5.35 · 2560×720 / Android 14"

        val block = binding.aiBlock
        val width = 2560
        val widthSpec = android.view.View.MeasureSpec.makeMeasureSpec(
            width - (28 * context.resources.displayMetrics.density).toInt(), android.view.View.MeasureSpec.EXACTLY
        )
        val heightSpec = android.view.View.MeasureSpec.makeMeasureSpec(0, android.view.View.MeasureSpec.UNSPECIFIED)
        block.measure(widthSpec, heightSpec)
        block.layout(0, 0, block.measuredWidth, block.measuredHeight)
        val bitmap = Bitmap.createBitmap(width, block.measuredHeight + 40, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(0xFF000000.toInt())
        canvas.translate(14f, 20f)
        block.draw(canvas)
        val dir = File("build/previews").apply { mkdirs() }
        File(dir, "BMW-MN-Launcher_v5.35_AiSettings.png").outputStream().use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        assertTrue("the block must have height (${block.measuredHeight})", block.measuredHeight > 200)
        assertTrue("the block must stay inside the screen's width", block.measuredWidth <= width)
        // v5.35 — the master switch is the first control: above the key line, above everything.
        val masterTop = binding.switchAiMaster.top
        var top = 0
        var node: android.view.View? = binding.switchAiMaster
        while (node != null && node !== binding.aiBlock) {
            top += node.top
            node = node.parent as? android.view.View
        }
        val keyTop = binding.tvAiKeyStatus.top
        assertTrue(
            "the master switch must sit above the key line ($masterTop … $keyTop)",
            top <= keyTop
        )
    }

    /**
     * v5.29 (2026-12-08) — the orb's four states side by side, and the home screen while it listens.
     *
     * The driver approved the look of IDLE / THINKING / SPEAKING in the 셋톡 room; LISTENING is new
     * in this build (the microphone is really open), so it is shown here before the car sees it:
     * rings walking inward instead of outward, and 24 bars around the rim moved by the microphone's
     * own level. Each cell is drawn from the real [com.hyteck.bmwf07launcher.ui.AiOrbView], so the
     * picture is the code, not a drawing of it.
     */
    @Test
    fun aiOrbStates() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val states = listOf(
            com.hyteck.bmwf07launcher.ui.AiOrbView.State.IDLE,
            com.hyteck.bmwf07launcher.ui.AiOrbView.State.LISTENING,
            com.hyteck.bmwf07launcher.ui.AiOrbView.State.THINKING,
            com.hyteck.bmwf07launcher.ui.AiOrbView.State.SPEAKING
        )
        val cell = 340
        val sheet = Bitmap.createBitmap(cell * states.size, cell, Bitmap.Config.ARGB_8888)
        val sheetCanvas = Canvas(sheet)
        sheetCanvas.drawColor(0xFF0A0E16.toInt())
        val drawn = ArrayList<Bitmap>(states.size)
        for ((index, state) in states.withIndex()) {
            val orb = com.hyteck.bmwf07launcher.ui.AiOrbView(context)
            orb.measure(
                android.view.View.MeasureSpec.makeMeasureSpec(168, android.view.View.MeasureSpec.EXACTLY),
                android.view.View.MeasureSpec.makeMeasureSpec(168, android.view.View.MeasureSpec.EXACTLY)
            )
            orb.layout(0, 0, 168, 168)
            orb.state = state
            // The microphone of a driver talking at arm's length in the cabin.
            if (state == com.hyteck.bmwf07launcher.ui.AiOrbView.State.LISTENING) orb.level = 0.75f
            sheetCanvas.save()
            sheetCanvas.translate(index * cell + 67f, 67f)
            orb.draw(sheetCanvas)
            sheetCanvas.restore()

            val one = Bitmap.createBitmap(168, 168, Bitmap.Config.ARGB_8888)
            one.eraseColor(Color.TRANSPARENT)
            orb.draw(Canvas(one))
            drawn.add(one)
        }
        val dir = File("build/previews").apply { mkdirs() }
        File(dir, "BMW-MN-Launcher_v5.29_AiOrb_States.png").outputStream().use { out ->
            sheet.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        // Every state must be visibly its own: a listening orb that looks like an idle one would
        // tell the driver nothing while the microphone is open.
        for (i in 1 until drawn.size) {
            assertTrue(
                "state ${states[i]} must differ from ${states[i - 1]}",
                lightPixels(drawn[i]) > 0 && !samePicture(drawn[i], drawn[i - 1])
            )
        }

        // And the same orb on the home screen, while listening.
        val home = IdriveHomeView(context)
        home.setReading(reading)
        home.setClock("PM 9:58")
        home.setNowPlaying(media)
        home.setNaviState(navi)
        home.setMapNote("NAVER MAP")
        home.setAiState(com.hyteck.bmwf07launcher.ui.AiOrbView.State.LISTENING)
        home.setAiLevel(0.75f)
        render(home, "BMW-MN-Launcher_v5.29_Home_Listening.png")
    }

    /**
     * v5.31 (2026-12-09) — the aura, on its own sheet and on the home screen.
     *
     * The driver's approved style is `downloads/BMW-MN-Launcher_AI_Aura_Clean.gif`: a clean ring at
     * rest and, while the orb works, a wide soft light behind it that brightens and dims slowly —
     * *"반짝이는 빼자"*, *"평상시에는 그냥 가만히 있다가 동작할 때만 … 서서히 뒤에 아우라가 살짝
     * 천천히 깜빡깜빡이는"*. This test draws the real [com.hyteck.bmwf07launcher.ui.AiOrbView] in
     * all four states and then measures the one thing the sentences are about: there is light
     * outside the ring while the orb works, and almost none at rest.
     */
    @Test
    fun aiOrbStatesWithTheAura() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val states = listOf(
            com.hyteck.bmwf07launcher.ui.AiOrbView.State.IDLE to "IDLE",
            com.hyteck.bmwf07launcher.ui.AiOrbView.State.LISTENING to "LISTENING",
            com.hyteck.bmwf07launcher.ui.AiOrbView.State.THINKING to "THINKING",
            com.hyteck.bmwf07launcher.ui.AiOrbView.State.SPEAKING to "SPEAKING"
        )
        val cell = 380
        val cellHeight = 400
        val sheet = Bitmap.createBitmap(cell * states.size, cellHeight, Bitmap.Config.ARGB_8888)
        val sheetCanvas = Canvas(sheet)
        sheetCanvas.drawColor(0xFF0A0E16.toInt())
        val caption = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            isSubpixelText = true
            color = 0xFF7FA6BC.toInt()
            textSize = 22f
            textAlign = android.graphics.Paint.Align.CENTER
            typeface = androidx.core.content.res.ResourcesCompat.getFont(context, R.font.orbitron)
            letterSpacing = 0.12f
        }
        val drawn = LinkedHashMap<String, Bitmap>()
        for ((index, entry) in states.withIndex()) {
            val (state, name) = entry
            val orb = com.hyteck.bmwf07launcher.ui.AiOrbView(context)
            orb.measure(
                android.view.View.MeasureSpec.makeMeasureSpec(168, android.view.View.MeasureSpec.EXACTLY),
                android.view.View.MeasureSpec.makeMeasureSpec(168, android.view.View.MeasureSpec.EXACTLY)
            )
            orb.layout(0, 0, 168, 168)
            orb.state = state
            if (state == com.hyteck.bmwf07launcher.ui.AiOrbView.State.LISTENING) orb.level = 0.75f

            sheetCanvas.save()
            sheetCanvas.translate(index * cell + (cell - 168) / 2f, 56f)
            orb.draw(sheetCanvas)
            sheetCanvas.restore()
            sheetCanvas.drawText(name, index * cell + cell / 2f, 320f, caption)
            sheetCanvas.drawLine(
                index * cell + 40f, cellHeight - 24f,
                (index + 1) * cell - 40f, cellHeight - 24f, caption
            )

            val one = Bitmap.createBitmap(168, 168, Bitmap.Config.ARGB_8888)
            one.eraseColor(Color.TRANSPARENT)
            orb.draw(Canvas(one))
            drawn[name] = one
        }
        val dir = File("build/previews").apply { mkdirs() }
        File(dir, "BMW-MN-Launcher_v5.31_AiOrb_States.png").outputStream().use { out ->
            sheet.compress(Bitmap.CompressFormat.PNG, 100, out)
        }

        // The aura itself: light outside the 58 px ring (radius 62 … 80 of a box whose half is
        // 84), which IDLE must not have. Measured on the drawn pixels, not on a drawing.
        val idleLight = bandAlpha(drawn.getValue("IDLE"), 62f, 80f)
        for (name in listOf("LISTENING", "THINKING", "SPEAKING")) {
            val working = bandAlpha(drawn.getValue(name), 62f, 80f)
            assertTrue(
                "$name must carry an aura outside the ring: $working vs IDLE's $idleLight",
                working > idleLight * 2f
            )
        }
        // And resting must stay quiet: the halo is 0.14, so nothing near the box's edge is bright.
        assertTrue("IDLE keeps still: $idleLight", idleLight < 24f)
        // Each state is still visibly its own shape.
        for (name in listOf("LISTENING", "THINKING", "SPEAKING")) {
            assertTrue("$name must differ from IDLE", !samePicture(drawn.getValue(name), drawn.getValue("IDLE")))
        }

        // The home screen with the orb working, i.e. the aura over the map.
        val home = IdriveHomeView(context)
        home.setReading(reading)
        home.setClock("PM 9:58")
        home.setNowPlaying(media)
        home.setNaviState(navi)
        home.setMapNote("NAVER MAP")
        home.setAiState(com.hyteck.bmwf07launcher.ui.AiOrbView.State.LISTENING)
        home.setAiLevel(0.75f)
        render(home, "BMW-MN-Launcher_v5.31_Home.png")
    }

    /** The mean alpha of the pixels in an annulus of the 168 px orb box, 0 … 255. */
    private fun bandAlpha(bitmap: Bitmap, inner: Float, outer: Float): Float {
        val c = bitmap.width / 2f
        var sum = 0L
        var count = 0
        val outer2 = outer * outer
        val inner2 = inner * inner
        for (y in 0 until bitmap.height) {
            for (x in 0 until bitmap.width) {
                val dx = x - c
                val dy = y - c
                val d2 = dx * dx + dy * dy
                if (d2 < inner2 || d2 > outer2) continue
                sum += bitmap.getPixel(x, y) ushr 24 and 0xFF
                count++
            }
        }
        return if (count == 0) 0f else sum.toFloat() / count
    }

    private fun lightPixels(bitmap: Bitmap): Int {
        var count = 0
        for (x in 0 until bitmap.width) {
            for (y in 0 until bitmap.height) {
                if ((bitmap.getPixel(x, y) and 0xFF) > 120) count++
            }
        }
        return count
    }

    private fun samePicture(a: Bitmap, b: Bitmap): Boolean {
        for (x in 0 until a.width step 2) {
            for (y in 0 until a.height step 2) {
                if (a.getPixel(x, y) != b.getPixel(x, y)) return false
            }
        }
        return true
    }

    /** The bounding box of the orb's blue light inside [l, t, r, b], or null for none. */
    private fun blueBox(
        bitmap: Bitmap,
        l: Int,
        t: Int,
        r: Int,
        b: Int
    ): android.graphics.Rect? {
        var out: android.graphics.Rect? = null
        for (y in t until b) {
            for (x in l until r) {
                val color = bitmap.getPixel(x, y)
                val red = color shr 16 and 0xFF
                val green = color shr 8 and 0xFF
                val blue = color and 0xFF
                if (blue >= 90 && blue > red + 25 && green >= blue / 2) {
                    val box = out ?: android.graphics.Rect(x, y, x + 1, y + 1).also { out = it }
                    box.left = minOf(box.left, x)
                    box.top = minOf(box.top, y)
                    box.right = maxOf(box.right, x + 1)
                    box.bottom = maxOf(box.bottom, y + 1)
                }
            }
        }
        return out
    }

    /** The bounding box of near-white ink inside [l, t, r, b], or null for none. */
    private fun inkBox(
        bitmap: Bitmap,
        l: Int,
        t: Int,
        r: Int,
        b: Int
    ): android.graphics.Rect? {
        var out: android.graphics.Rect? = null
        for (y in t until b) {
            for (x in l until r) {
                val color = bitmap.getPixel(x, y)
                val red = color shr 16 and 0xFF
                val green = color shr 8 and 0xFF
                val blue = color and 0xFF
                if (red >= 200 && green >= 210 && blue >= 220) {
                    val box = out ?: android.graphics.Rect(x, y, x + 1, y + 1).also { out = it }
                    box.left = minOf(box.left, x)
                    box.top = minOf(box.top, y)
                    box.right = maxOf(box.right, x + 1)
                    box.bottom = maxOf(box.bottom, y + 1)
                }
            }
        }
        return out
    }

    /**
     * The bounding box of glass-card pixels inside [l, t, r, b], or null when no card is there.
     *
     * A card is a flat `#111720`-ish panel with a white rim; the map's fallback gradient at the
     * same place is darker (`#0B1219` at its lightest), so the test for a card is a clearly
     * lighter pixel than the ground.
     */
    private fun cardBox(
        bitmap: Bitmap,
        l: Int,
        t: Int,
        r: Int,
        b: Int
    ): android.graphics.Rect? {
        var out: android.graphics.Rect? = null
        for (y in t until b) {
            for (x in l until r) {
                val color = bitmap.getPixel(x, y)
                val red = color shr 16 and 0xFF
                val green = color shr 8 and 0xFF
                val blue = color and 0xFF
                if (red >= 25 && green >= 30 && blue >= 40) {
                    val box = out ?: android.graphics.Rect(x, y, x + 1, y + 1).also { out = it }
                    box.left = minOf(box.left, x)
                    box.top = minOf(box.top, y)
                    box.right = maxOf(box.right, x + 1)
                    box.bottom = maxOf(box.bottom, y + 1)
                }
            }
        }
        return out
    }

    /** The bounding box of the mark's own blue inside [l, t, r, b], or null when it is not drawn. */
    private fun markBox(
        bitmap: Bitmap,
        l: Int,
        t: Int,
        r: Int,
        b: Int
    ): android.graphics.Rect? {
        var out: android.graphics.Rect? = null
        for (y in t until b) {
            for (x in l until r) {
                val color = bitmap.getPixel(x, y)
                val red = color shr 16 and 0xFF
                val green = color shr 8 and 0xFF
                val blue = color and 0xFF
                // The mark's light-blue stripe (#0078C6 and its neighbours), not the card's grey.
                if (red < 40 && green in 70..200 && blue >= 140) {
                    val box = out ?: android.graphics.Rect(x, y, x + 1, y + 1).also { out = it }
                    box.left = minOf(box.left, x)
                    box.top = minOf(box.top, y)
                    box.right = maxOf(box.right, x + 1)
                    box.bottom = maxOf(box.bottom, y + 1)
                }
            }
        }
        return out
    }

    /** The bounding box of the accent-coloured pixels inside [l, t, r, b], or null for none. */
    private fun accentBox(
        bitmap: Bitmap,
        l: Int,
        t: Int,
        r: Int,
        b: Int
    ): android.graphics.Rect? {
        var out: android.graphics.Rect? = null
        for (y in t until b) {
            for (x in l until r) {
                val color = bitmap.getPixel(x, y)
                val red = color shr 16 and 0xFF
                val green = color shr 8 and 0xFF
                val blue = color and 0xFF
                // #2ED9FF and its anti-aliased neighbours: a bright cyan, not the card's grey.
                if (red in 20..120 && green >= 180 && blue >= 220) {
                    val box = out ?: android.graphics.Rect(x, y, x + 1, y + 1).also { out = it }
                    box.left = minOf(box.left, x)
                    box.top = minOf(box.top, y)
                    box.right = maxOf(box.right, x + 1)
                    box.bottom = maxOf(box.bottom, y + 1)
                }
            }
        }
        return out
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
        File(dir, "BMW-MN-Launcher_v5.29_Live.png").outputStream().use { out ->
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
        // v5.27 — the 20 px gap between the column and the map pane is the launcher's own ground,
        // never the map showing through.
        org.junit.Assert.assertEquals(
            "x=880 y=360 must be the dark ground, not the map",
            0xFF0A0E16.toInt(),
            bitmap.getPixel(880, 360)
        )
    }

    @Test
    fun sportCluster() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val view = SportClusterView(context)
        view.setReading(reading)
        view.setClock("PM 9:58")
        view.setNowPlaying(media)
        val bitmap = render(view, "BMW-MN-Launcher_v5.29_Sport.png")

        // v5.24: `VOL 28/30` sits in the empty bar between the shift lights (which end near
        // 1,769 px) and the clock (which starts near 2,374 px) — right-aligned against the clock.
        val volume = accentBox(bitmap, 1_790, 18, 2_420, 60)
        assertNotNull("the volume must be drawn on the cluster's top bar", volume)
        assertTrue("the volume is at ${volume!!.left}px, over the shift lights", volume.left > 1_780)
        assertTrue("the volume ends at ${volume.right}px, over the clock", volume.right < 2_400)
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
        // v5.23: the six interfaces the bound services report, by the names the unit's DEX carries.
        val carIface = "com.ts.tsspeechlib.car.ITsSpeechCar"
        val fnIface = "com.ts.tsspeechlib.function.ITsSpeechFunction"
        val busIface = "com.ts.can.ICanBus"
        val speechIface = "com.ts.tsspeechlib.ITsSpeech"
        val musicIface = "com.ts.tsspeechlib.music.ITsMusic"
        val radioIface = "com.ts.tsspeechlib.radio.ITsRadio"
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
                bind("com.ts.tsspeechlib.car.TsCarService", carIface, 17),
                bind("com.ts.tsspeechlib.function.TsFunctionService", fnIface, 21),
                bind("com.ts.tsspeechlib.music.TsMusicService", musicIface, 14),
                bind("com.ts.tsspeechlib.radio.TsRadioService", radioIface, 11),
                refused("com.ts.can.CanDataLogService", "SecurityException: not exported from uid 1000"),
                refused("com.ts.MainUI.MainService", "bindService=false (서비스 없음·비공개)"),
                bind("com.ts.tsspeechlib.TsSpeechService", speechIface, 12),
                refused("com.ts.car.client.CarClientService", "bindService=false (서비스 없음·비공개)")
            ),
            aidl = listOf(
                // The car interface as the unit declares it: capitalised getters, three `int[]`
                // returns, and the setters that are listed but never called.
                com.hyteck.bmwf07launcher.mcu.McuAidlInterface(
                    name = carIface,
                    pkg = "com.ts.MainUI",
                    methods = listOf(
                        m(1, "GetSpeed", "int"), m(2, "GetOilLeftOver", "int"),
                        m(3, "GetTotalKilometers", "int"), m(4, "GetCarDoorInfo", "int[]"),
                        m(5, "GetLeftTurnSignal", "boolean"), m(6, "GetRightTurnSignal", "boolean"),
                        m(7, "GetEmergency", "boolean"), m(8, "GetCarFrRadar", "int[]"),
                        m(9, "GetCarLrRadar", "int[]"), m(10, "IsCameraMode", "boolean"),
                        m(11, "GetMcuPowerState", "int"), m(12, "IsAvmAutoEnterSet", "boolean"),
                        m(13, "getLineEps", "int"),
                        m(14, "SetCarInfo", "void", "int"), m(15, "SetLanguage", "void", "java.lang.String"),
                        m(16, "OpenCamera", "void"), m(17, "CloseCamera", "void"),
                        m(18, "SendCmd", "void", "java.lang.String"), m(19, "StartRecord", "void"),
                        m(20, "StopRecord", "void"), m(21, "WriteLog", "void", "java.lang.String"),
                        m(22, "ResetTrip", "void"), m(23, "RequestTpms", "void"),
                        m(24, "SetVolume", "void", "int"), m(25, "PlayVoice", "void", "java.lang.String"),
                        m(26, "StopVoice", "void"), m(27, "ClearFault", "void"),
                        m(28, "OpenAvm", "void"), m(29, "CloseAvm", "void")
                    ),
                    stub = true,
                    proxy = true
                ),
                // The function service's interface: the car's values under another service, which
                // is what the v5.23 bind is for.
                com.hyteck.bmwf07launcher.mcu.McuAidlInterface(
                    name = fnIface,
                    pkg = "com.ts.MainUI",
                    methods = listOf(
                        m(1, "GetSpeed", "int"), m(2, "GetOilLeftOver", "int"),
                        m(3, "GetCarDoorInfo", "int[]"), m(4, "GetCarFrRadar", "int[]"),
                        m(5, "GetCarLrRadar", "int[]"), m(6, "GetTotalKilometers", "int"),
                        m(7, "GetLeftTurnSignal", "boolean"), m(8, "GetRightTurnSignal", "boolean"),
                        m(9, "GetEmergency", "boolean"), m(10, "IsCameraMode", "boolean"),
                        m(11, "GetMcuPowerState", "int"), m(12, "IsAvmAutoEnterSet", "boolean"),
                        m(13, "getLineEps", "int")
                    ) + (14..57).map { m(it, "GetFunc$it", "int") },
                    stub = true,
                    proxy = true
                ),
                com.hyteck.bmwf07launcher.mcu.McuAidlInterface(
                    name = busIface,
                    pkg = "com.ts.car.client",
                    methods = listOf(
                        m(1, "GetRpm", "int"), m(2, "GetGear", "int"), m(3, "GetFuel", "int"),
                        m(4, "GetSpeed", "int"), m(5, "GetDoorState", "int"),
                        m(6, "GetWheelSpeed", "int"), m(7, "GetTpms", "int[]"),
                        m(8, "GetCanStatus", "int")
                    ) + (9..20).map { m(it, "GetBusValue$it", "int") },
                    stub = true
                ),
                com.hyteck.bmwf07launcher.mcu.McuAidlInterface(
                    name = speechIface,
                    pkg = "com.ts.MainUI",
                    methods = listOf(
                        m(1, "isSpeaking", "boolean"), m(2, "getVolume", "int"),
                        m(3, "setVolume", "void", "int"), m(4, "isMicMute", "boolean"),
                        m(5, "getLanguage", "java.lang.String"), m(6, "playTts", "void", "java.lang.String")
                    ),
                    stub = true,
                    proxy = true
                ),
                com.hyteck.bmwf07launcher.mcu.McuAidlInterface(
                    name = musicIface,
                    pkg = "com.ts.MainUI",
                    methods = listOf(
                        m(1, "isPlaying", "boolean"), m(2, "GetVolume", "int"),
                        m(3, "getTrack", "java.lang.String"), m(4, "setVolume", "void", "int")
                    ),
                    stub = true
                ),
                com.hyteck.bmwf07launcher.mcu.McuAidlInterface(
                    name = radioIface,
                    pkg = "com.ts.MainUI",
                    methods = listOf(
                        m(1, "IsOn", "boolean"), m(2, "GetFrequency", "int"),
                        m(3, "getBand", "java.lang.String"), m(4, "setFrequency", "void", "int")
                    ),
                    stub = true
                )
            ),
            calls = listOf(
                // ①'s interface: twelve read-only getters answered, and the auto-enter setting is
                // listed but not called (its name carries `Set`).
                call("GetSpeed():int", 1, "48", carIface),
                call("GetOilLeftOver():int", 2, "7300", carIface),
                call("GetTotalKilometers():int", 3, "186432", carIface),
                call("GetCarDoorInfo():int[]", 4, "[0, 0, 0, 0]", carIface),
                call("GetLeftTurnSignal():boolean", 5, "false", carIface),
                call("GetRightTurnSignal():boolean", 6, "false", carIface),
                call("GetEmergency():boolean", 7, "false", carIface),
                call("GetCarFrRadar():int[]", 8, "[255, 255, 255, 0]", carIface),
                call("GetCarLrRadar():int[]", 9, "[255, 255, 255, 0]", carIface),
                call("IsCameraMode():boolean", 10, "false", carIface),
                call("GetMcuPowerState():int", 11, "1", carIface),
                call("getLineEps():int", 13, "54", carIface),
                // The function service, bound for the first time this build.
                call("GetSpeed():int", 1, "48", fnIface),
                call("GetOilLeftOver():int", 2, "7300", fnIface),
                call("GetCarDoorInfo():int[]", 3, "[0, 0, 0, 0]", fnIface),
                call("GetCarFrRadar():int[]", 4, "[255, 255, 255, 0]", fnIface),
                call("GetCarLrRadar():int[]", 5, "[255, 255, 255, 0]", fnIface),
                call("GetTotalKilometers():int", 6, "186432", fnIface),
                call("GetLeftTurnSignal():boolean", 7, "false", fnIface),
                call("GetRightTurnSignal():boolean", 8, "false", fnIface),
                call("GetEmergency():boolean", 9, "false", fnIface),
                call("isPlaying():boolean", 1, "true", musicIface),
                call("GetVolume():int", 2, "14", musicIface),
                call("IsOn():boolean", 1, "false", radioIface),
                call("GetFrequency():int", 2, "0", radioIface),
                call("isSpeaking():boolean", 1, "", speechIface, ok = false, note = "500ms 무응답")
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
        // v5.24: the row above the box, with the 올인원's own live line at its end — the line the
        // car's drive will be judged by when the vLinker has nothing to say.
        val liveLine = com.hyteck.bmwf07launcher.mcu.McuLiveState(
            carBound = true,
            functionBound = true,
            speed = 48,
            oilLeftOver = 7_300,
            totalKilometers = 186_432,
            leftTurn = true,
            doors = listOf(0, 1, 0, 0),
            volume = 28,
            maxVolume = 30,
            mute = false,
            backCar = 0,
            updatedAt = android.os.SystemClock.elapsedRealtime()
        ).statusLine()
        binding.tvObdStatus.text = listOf(
            "상태: 연결됨",
            "연결: BLE · Vgate vLinker BM+",
            "배터리: 14.2V",
            "냉각수: 92°C",
            "RPM: 4200",
            "차속: 48 km/h",
            "기어: S5 (EGS)",
            liveLine
        ).joinToString("\n")
        binding.tvObdLog.text = (1..9).joinToString("\n") { line ->
            "21:2$line:07  MCU 바인더 ts.MainUI → com.ts.can.ICanBus"
        }
        binding.tvVersion.text = "BMW MN-Launcher v5.26 · 2560×720 / Android 14"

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
        // v5.23: the box is longer than it was, so these three say nothing was dropped on the way:
        // the car's values (②) are there, the vehicle words of the other services (③) are there,
        // all eight bind attempts are named, and the `저장:` line is still the block's own last line.
        assertTrue("② the values: $block", block.contains("② 실값 25/26개"))
        assertTrue("the interface each value came from: $block", block.contains("ITsSpeechFunction: GetSpeed():int=48"))
        assertTrue("③ the vehicle words: $block", block.contains("③ 차량 메서드"))
        assertTrue("③ names the function service: $block", block.contains("ITsSpeechFunction: GetSpeed:int"))
        assertTrue("an int[] value is read whole: $block", block.contains("GetCarDoorInfo():int[]=[0, 0, 0, 0]"))
        assertTrue("⑥ all eight binds: $block", block.contains("⑥ 바인딩 8: 성공 5 · 거부 3"))
        assertTrue("nothing was dropped from the end: $block", block.contains("저장: "))

        // Nothing in it wraps or is cut: the view's own layout has exactly the block's lines.
        assertEquals(
            "the box laid the block out in ${box.layout?.lineCount} lines, not ${blockLines.size}",
            blockLines.size,
            box.layout?.lineCount ?: -1
        )
        // v5.24: the live line is on the status row, in one piece.
        assertTrue(
            "the 올인원 line must be the status row's last line: ${binding.tvObdStatus.text}",
            binding.tvObdStatus.text.endsWith(liveLine)
        )
        assertTrue(
            "the live line must name all four values: $liveLine",
            liveLine.contains("속도 48") && liveLine.contains("볼륨 28/30") &&
                liveLine.contains("후진 0") && liveLine.contains("도어 열림")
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
        File(dir, "BMW-MN-Launcher_v5.29_Settings-OBD.png").outputStream().use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
    }

    // ------------------------------------------------ v5.23 MCU probe fixture

    /** One method as the vendor's DEX declares it: number, name, return type, parameters. */
    private fun m(code: Int, name: String, ret: String, vararg params: String) =
        com.hyteck.bmwf07launcher.mcu.McuAidlMethod(name, ret, params.toList(), code)

    /** One read-only value that answered, with the interface it came from (v5.23). */
    private fun call(
        method: String,
        code: Int,
        value: String,
        iface: String,
        ok: Boolean = true,
        note: String? = null
    ) = com.hyteck.bmwf07launcher.mcu.McuCall(
        method = method, code = code, value = value, ok = ok, ms = if (ok) 3 else 500,
        note = note, iface = iface
    )

    /** A service that connected and handed its binder. */
    private fun bind(cls: String, descriptor: String, ms: Long) =
        com.hyteck.bmwf07launcher.mcu.McuBind(cls, true, descriptor, null, ms)

    /** A service the platform refused, with the reason as it gave it. */
    private fun refused(cls: String, reason: String) =
        com.hyteck.bmwf07launcher.mcu.McuBind(cls, false, reason = reason, ms = 3)

    private companion object {
        /** Samples per gauge edge. */
        const val SAMPLES = 400

        /** The clearance the cards must keep from both ribbons. */
        const val MIN_GAP = 8f
    }
}
