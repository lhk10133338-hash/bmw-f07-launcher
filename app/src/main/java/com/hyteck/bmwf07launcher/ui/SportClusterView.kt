package com.hyteck.bmwf07launcher.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.SystemClock
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import androidx.core.content.res.ResourcesCompat
import com.hyteck.bmwf07launcher.R
import com.hyteck.bmwf07launcher.media.NowPlaying
import com.hyteck.bmwf07launcher.obd.TireReading
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * v5.0 — the M Sport cluster, drawn after the user's confirmed concept
 * `downloads/BMW-iDrive9-Concept-MView-v9.png` (2026-12-04).
 *
 *  - the **M View bar**: the genuine `///M` mark, `BMW 530d GT / F07`, twelve slanted shift lights
 *    and the clock;
 *  - two **boomerang gauges** — a `<` on the left and a mirrored `>` on the right, each two straight
 *    runs of 16 cells with a hard mitre at the point, silver inner/outer frame lines, tick numbers
 *    on the inside and a small sub gauge on the outside (`FUEL` left, `TEMP` right);
 *  - `GEAR` and the F07's own photo in the middle, quiet enough to stay behind the numbers;
 *  - `TORQUE` / `POWER` under the speed, the five telemetry chips (`COOLANT`, `ENG OIL`, `ATF`,
 *    `DPF`, `BATT`) along the bottom middle, and `BOOST` / `ECONOMY` under the rev counter;
 *  - the media bar and its three shortcuts.
 *
 * Everything is drawn in the 2560×720 design space and scaled uniformly, so the preview render and
 * the car screen are the same picture, and one [HudReading] (a single `MN-OBD` poll) feeds this
 * screen, the home screen and the split screen's bar.
 */
class SportClusterView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

    companion object {
        const val DESIGN_W = 2560f
        const val DESIGN_H = 720f

        /** The mode rail: 104 design px wide (the user's 2026-12-04 request). */
        private const val RAIL_L = 8f
        private const val RAIL_T = 8f
        private const val RAIL_R = 112f
        private const val RAIL_B = 712f

        /** The M View bar. */
        private const val BAR_L = 130f
        private const val BAR_T = 10f
        private const val BAR_R = 2548f
        private const val BAR_B = 70f

        /** The Live Vehicle card in the middle. */
        private const val GEAR_L = 832f
        private const val GEAR_T = 92f

        /**
         * v5.0 fix (2026-12-04): the card's right edge was at 1876, and with its lean that put the
         * top-right corner at 1959 — under the hero `4200`. It ends at 1840 now, which leaves the
         * rev counter a clear column of its own.
         */
        private const val GEAR_R = 1840f
        private const val GEAR_B = 590f

        /**
         * The rev counter's column: the hero number is centred at [RPM_HERO_X] and is sized to sit
         * 30 px clear of the card on its left and [RPM_HERO_SIZE] never reaches the ribbon on its
         * right (the ribbon's inner edge at the number's own height is ≈ 2200).
         */
        private const val RPM_HERO_X = 2068f
        private const val RPM_HERO_Y = 300f
        private const val RPM_HERO_SIZE = 96f

        /**
         * The SPEED column: the hero number, its label and its unit.
         *
         * v5.1 (2026-12-04): the car's own feedback was "계기판 속도 숫자는 더 커져야겠다", so the
         * hero number goes from 150 to 190 design px. Its three-digit width is checked against the
         * ribbon's inner edge on the left (the narrowest point is at the top of the glyphs) and the
         * Live Vehicle card at 832 on the right.
         */
        private const val SPEED_HERO_X = 568f
        private const val SPEED_HERO_Y = 302f
        private const val SPEED_HERO_SIZE = 206f


        /**
         * The two cards under the gauges.
         *
         * v5.4 (2026-12-04): the user photographed the cluster and the right card was sitting on
         * the rev ribbon's `0`~`1` end — *"요거는 계기판 가리는데..."* — and the left one was doing
         * the same to the speed ribbon's `0`~`30`. Both now live inside the ribbons, in the empty
         * room under the hero digits:
         *
         *  - the speed ribbon's inner edge reaches x=435 at its lower end (y=548), so the left card
         *    starts at 456 — 21 px clear of the band, 1 px of it never touched;
         *  - the rev ribbon's inner edge reaches x=2145 there, so the right card ends at 2108; with
         *    the card's own lean (+20 px at the top) its closest corner is 2133, still 12 px away.
         *
         * [SportClusterViewPreviewTest] walks both bands against these two quads, so a later move
         * of either side cannot quietly put the cards back on the gauges.
         */
        internal const val TORQUE_L = 456f
        internal const val TORQUE_T = 460f
        internal const val TORQUE_R = 800f
        internal const val TORQUE_B = 581f

        internal const val ECON_L = 1856f
        internal const val ECON_T = 460f
        internal const val ECON_R = 2108f
        internal const val ECON_B = 581f

        /** The five telemetry chips between them. */
        private const val CHIP_L = 850f
        private const val CHIP_T = 487f
        private const val CHIP_R = 1825f
        private const val CHIP_B = 581f

        /** The six telemetry cells under the header (v5.1 layout, unchanged in v5.5). */
        private const val CELL_W = 432f
        private const val CELL_H = 82f
        private const val CELL_GAP_X = 32f
        private const val CELL_GAP_Y = 14f

        /** The margin each cell keeps inside the big card's leaned edge — 56 at this width. */
        private val CELL_MARGIN = (GEAR_R - GEAR_L - (CELL_W * 2 + CELL_GAP_X)) / 2f

        /**
         * v5.5 — the two header cards that replaced the one full-width `GEAR` band.
         *
         * The user's 2026-12-04 request: `GEAR / ZF 8HP` on the left, `TPMS / TIRE PRESSURE` on the
         * right, and both exactly over the two columns of cells below them. They are placed with
         * [columnX], the same walk along the big card's lean the six cells use, so the header's
         * left edge and the cells' left edge are one straight line rather than two that nearly
         * meet — and the old `S5` that used to sit in the middle of that band is not drawn here at
         * all any more (the gear lives inside its own small card now).
         */
        internal const val HEADER_T = 104f
        internal const val HEADER_B = 272f

        /**
         * v5.39 — the door card's picture box, in design px: the rendered top view of the car with
         * every opening's own swung-out version in the same frame, so a door, a tailgate or the
         * bonnet is drawn by pasting the picture of it rather than by drawing a shape.
         *
         * The renders are 640 × 396 and this box is that ratio, so nothing is stretched. v5.39b
         * (2026-12-11) — the six names that used to stand outside the body are gone, so the
         * picture no longer has to leave room for them on the sides and takes the card's own
         * height instead: 166 of the card's 168 px, one pixel of border showing all round.
         * An open door swings out to the edge of the render, so the height is what the car can
         * grow to — a wider box would only add empty dark either side of the nose and tail.
         */
        private const val PIC_H = 166f
        private const val PIC_W = PIC_H * 640f / 396f

        /**
         * The four wheels on the x-ray picture, as fractions of its own box: front-left, front-right,
         * rear-left, rear-right in the order the asset draws them (nose at the left of the car).
         */
        private val TPMS_WHEELS = arrayOf(
            PointF(0.115f, 0.560f), // FR (upper-left wheel)
            PointF(0.320f, 0.780f), // FL (lower-left wheel)
            PointF(0.545f, 0.430f), // RR (upper-right wheel)
            PointF(0.895f, 0.570f)  // RL (lower-right wheel)
        )

        /** The media bar and the three shortcuts. */
        private const val MEDIA_L = 130f
        private const val MEDIA_T = 632f
        private const val MEDIA_R = 1240f
        private const val MEDIA_B = 704f

        private const val SLANT = F1.SLANT

        /**
         * The one lean every card uses: 0.1667 of its own height (the small telemetry cards are
         * 14 / 84 = 9.5°), so the big frame, the side cards and the cells are all parallel.
         */
        internal const val SKEW_RATIO = 0.1667f

        /** Cards the entrance staggers. */
        private const val CARD_COUNT = 7

        /** A tick's pulse: 520 ms, 1.0 → 2.05 → 1.0 so passing a tick stands out while driving. */
        private const val PULSE_MS = 520L

        /** How much a tick grows at the peak of its pulse. */
        private const val PULSE_GROW = 1.05f

        /** `Long` value meaning "this tick has never pulsed". 0 cannot be a real uptime stamp. */
        private const val NEVER = 0L

        /** The frame clock's period while the needle or a pulse is moving. */
        private const val FRAME_MS = 16L

        /**
         * v5.12 (2026-12-06) — the needle is a critically damped spring, and its pace comes from
         * the adapter's own interval.
         *
         * The user's report, with a video of the car: the needle moved *"툭툭"*, in steps. v5.10's
         * 0.28 s exponential ease covered most of the distance in its first tenth of a second and
         * then stopped until the next reading (0.4~0.6 s on this unit), and the v5.10 forecast
         * lead pulled the needle back again once its 0.25 s window closed — a rise and a fall,
         * twice a second.
         *
         * A second-order critically damped spring has neither of those: it starts from rest
         * (velocity `0` at every reading), accelerates, and eases onto the new figure in one
         * S-curve with no overshoot and no snap-back. Its pace is set per frame from the interval
         * the adapter actually answers at ([emaSpeedSec] / [emaRpmSec]), so a slow bus gives a
         * longer sweep and a fast one a shorter one. v5.13 shortened that pace to a quarter of the
         * poll (see
         * [POLL_SMOOTH_FACTOR]): the S-curve is unchanged in shape, it is simply over in ~0.34 s
         * instead of ~1.15 s, which is what the user asked for after watching it lag.
         */
        internal const val DEFAULT_POLL_S = 0.45f

        /** The measured poll interval is held inside this range (the vLinker's own answer rate). */
        internal const val MIN_POLL_S = 0.20f
        internal const val MAX_POLL_S = 0.90f

        /**
         * `smoothTime = interval × 0.20` — the spring arrives well inside one poll interval.
         *
         * v5.12 fitted the spring to the whole poll (0.85 × 0.45 s), so a new reading took ~1.15 s
         * to reach 95 % of the change. The user's report of 2026-12-06 — *"너무 느리게 올라갔다
         * 내려옴"* — is exactly that: the car moved, the needle took more than a second to say so.
         * v5.13 brought it to 0.25 (95 % in ~0.27 s); v5.14 takes it to 0.20 — 95 % in ~0.21 s —
         * because the needle still looked a touch behind the car. It is the same spring and the
         * same S-curve, only stiffer: no overshoot, no step, nothing that jumps.
         */
        internal const val POLL_SMOOTH_FACTOR = 0.20f

        /** How much of each new interval the average takes: three tenths, so a few readings set it. */
        private const val POLL_EMA = 0.3f

        /** A gap outside this range is a pause or a burst, not the adapter's interval. */
        private const val POLL_GAP_MIN_S = 0.05f
        private const val POLL_GAP_MAX_S = 2.0f

        /**
         * v5.12 — the spring's stiffness for an adapter that answers every [pollSec] seconds.
         *
         * `omega = 2 / smoothTime`, with `smoothTime = pollSec × [POLL_SMOOTH_FACTOR]`: a
         * critically damped spring reaches ~95 % of a step in about three `smoothTime`s, which at
         * v5.14's 0.20 is ~0.21 s for the 0.45 s poll this car answers at — well inside the
         * interval it is chasing, so the needle is on the value before the next reading lands.
         * Extracted so [NeedleSmoothnessTest] can hold it without a screen.
         */
        internal fun needleOmega(pollSec: Float): Float =
            2f / (pollSec.coerceIn(MIN_POLL_S, MAX_POLL_S) * POLL_SMOOTH_FACTOR)

        private const val SHIFT_COUNT = 30

        /**
         * v5.4 — where the shift lights live, on a diesel's rev range rather than on the redline.
         *
         * The outer pair lights at 1,200 rpm and the centre at 2,600, so every gear change this
         * car makes (2,000~2,500 under normal driving) goes through blue, amber, orange and red.
         */
        internal const val SHIFT_START_RPM = 1200f
        internal const val SHIFT_FULL_RPM = 2600f

        /** Above this the red end flashes, so a held gear cannot be missed. */
        internal const val SHIFT_BLINK_RPM = 2800f

        /** One flash phase; a full on/off cycle is twice this. */
        private const val SHIFT_BLINK_MS = 220L

        /** The colours' own thresholds: blue under 1,800, amber to 2,200, orange to 2,400, then red. */
        internal const val SHIFT_YELLOW_RPM = 1800f
        internal const val SHIFT_ORANGE_RPM = 2200f
        internal const val SHIFT_RED_RPM = 2400f

        /**
         * The revs at which sliver [index] of [count] lights.
         *
         * The slivers are numbered left to right, so the two outermost ones (index 0 and the last)
         * are the first to light and the pair at the centre is the last. The distance is measured
         * from the centre and normalised against the outermost sliver's own distance — without that
         * the first light would come at ~1,250 rpm instead of the 1,200 the bar is drawn for.
         */
        internal fun shiftThresholdRpm(index: Int, count: Int): Float {
            val half = count / 2f
            val distance = kotlin.math.abs(index + 0.5f - half) / half
            val outer = (half - 0.5f) / half
            val inner = 0.5f / half
            val span = (outer - inner).takeIf { it > 0.0001f } ?: 1f
            val towardsOuter = ((distance - inner) / span).coerceIn(0f, 1f)
            return SHIFT_START_RPM + (1f - towardsOuter) * (SHIFT_FULL_RPM - SHIFT_START_RPM)
        }

        /** The colour of one sliver, chosen by the revs it stands for — not by where the needle is. */
        internal fun shiftColour(thresholdRpm: Float): Int = when {
            thresholdRpm < SHIFT_YELLOW_RPM -> 0xFF37C8FF.toInt()
            thresholdRpm < SHIFT_ORANGE_RPM -> 0xFFFFD000.toInt()
            thresholdRpm < SHIFT_RED_RPM -> 0xFFFF8A00.toInt()
            else -> 0xFFFF2D2D.toInt()
        }

        /** v5.4 — the two ribbons' edges, so the preview test can walk the bands themselves. */
        internal val SPEED_OUTER = arrayOf(PointF(335f, 580f), PointF(145f, 345f), PointF(335f, 110f))
        internal val SPEED_INNER = arrayOf(PointF(435f, 548f), PointF(305f, 345f), PointF(435f, 142f))
        internal val RPM_OUTER = arrayOf(PointF(2245f, 580f), PointF(2435f, 345f), PointF(2245f, 110f))
        internal val RPM_INNER = arrayOf(PointF(2145f, 548f), PointF(2275f, 345f), PointF(2145f, 142f))

        private const val SPEED_MAX = 260f
        private val SPEED_TICKS = arrayOf("0", "30", "60", "90", "120", "160", "200", "260")

        private const val RPM_MAX = 5500f
        private val RPM_TICKS = arrayOf("0", "1", "2", "3", "4", "5", "5.5")

        /**
         * The rev-ribbon ticks the eased needle passes between two frames (v5.8).
         *
         * Extracted so a test can hold the ×1000: the labels are `0` … `5.5` and the reading is
         * revs, and the crossing test has to use the same [RPM_TICK_SCALE] the gauge paints with.
         */
        internal fun rpmTicksCrossed(previous: Float, next: Float): List<Int> =
            RPM_TICKS.indices.filter { index ->
                val tick = RPM_TICKS[index].toFloat() * RPM_TICK_SCALE
                previous < tick && next >= tick
            }

        /** The rev ribbon's labels are in thousands; this is what turns them into revs (v5.8). */
        private const val RPM_TICK_SCALE = 1000f

        /**
         * v5.4 — both ribbons fill with the one eight-stop spectrum the user asked for, laid out
         * where [F1.STOP_POSITIONS] puts it: 0 … 56 % of the band (0 … 145 km/h, 0 … 3,000 rpm)
         * runs deep blue → sky → cyan → emerald → gold, so a small change of speed is a change of
         * colour rather than the same blue a little further along.
         */
        private val SPEED_COLORS = F1.STOPS

        private val RPM_COLORS = F1.STOPS

        /** v5.15 — the wash under a lit band: `alpha(w) = 215 (1 - w)^1.65` at five stops. */
        private val WASH_COLORS = intArrayOf(
            0x0005070A,
            0x2805070A,
            0x5305070A,
            0x8C05070A.toInt(),
            0xD705070A.toInt()
        )
        private val WASH_STOPS = floatArrayOf(0f, 0.25f, 0.5f, 0.75f, 1f)

        /** The two ends of a ribbon, where its silver wings run in (v5.15: one array, not one a frame). */
        private val WING_ENDS = floatArrayOf(0f, 1f)

        /** The media bar's three chips, drawn and measured on every frame — the same three. */
        private val SHORTCUT_CHIPS = listOf(
            Shortcut.HOME to "HOME",
            Shortcut.SPLIT to "SPLIT v4.21",
            Shortcut.NAVER to "NAVER MAP"
        )

        /** The media bar's line when nothing is playing. */
        internal const val NO_SONG = "재생 중인 앱 없음"
    }

    /** The three one-touch shortcuts on the media bar's right (v5.3 — they are real buttons). */
    enum class Shortcut { HOME, SPLIT, NAVER }

    val rail = ModeRail(context)

    var onRailPick: ((ModeRail.Item) -> Unit)? = null
    var onShortcut: ((Shortcut) -> Unit)? = null

    /** The pill on the media bar: play / pause, the same as the home card's middle button. */
    var onMediaToggle: (() -> Unit)? = null

    /**
     * Where each drawn shortcut and the media pill sit, in design px. [drawMediaBar] fills these
     * while it paints (the chips are as wide as their measured label), and [onTouchEvent] answers
     * a tap from the same numbers — so a chip that is drawn is a chip that can be pressed.
     */
    private val shortcutRects = HashMap<Shortcut, RectF>()
    private val mediaToggleRect = RectF()

    private var reading: HudReading = HudReading()

    /**
     * v5.39 — the six openings the M View's right header card reports instead of the tires.
     *
     * The reading carries them ([HudReading.doors]): an empty `GetCarDoorInfo` array leaves them
     * unknown (the card draws `--`), and a car that reports fewer slots than this one leaves the
     * rest unknown rather than guessing. There is no second copy to fall out of step with the
     * reading — the card is a picture of exactly what the 올인원 last said.
     */
    private val doors: Doors get() = reading.doors

    private var clockMain = ""
    private var nowPlaying: NowPlaying.Snapshot? = null

    // ------------------------------------------------- v5.15 — text made on the reading
    //
    // Everything on this screen that depends only on the reading (the six cells, the tires, the
    // estimates, the media line) was formatted again on every frame — some twenty `String`s and a
    // `List` per paint on a screen that repaints at 60 fps. They are made when a reading arrives
    // (three or four times a second) instead.

    private var cells: List<Cell> = buildCells(HudReading())
    private var boostText: String? = null
    private var econText: String? = null
    private val tirePsi = arrayOf("--", "--", "--", "--")
    private val tireTemp = arrayOf("--°C", "--°C", "--°C", "--°C")
    private var torqueText: String? = null
    private var powerText: String? = null
    private var songLine: String = NO_SONG


    private var entrance = 1f
    private var entranceAnim: ValueAnimator? = null

    /**
     * The gauge ceremony (the user's 2026-12-04 final): on entering the cluster both needles run
     * from 0 to the **full scale** and then settle on the real reading — so these hold the gauge
     * position (0..1 of its scale) while the ceremony runs, and are negative when the gauges
     * simply follow the car.
     */
    private var speedCeremony = -1f
    private var rpmCeremony = -1f
    private var sweepAnim: ValueAnimator? = null

    /**
     * The tick pulses (the user's 2026-12-04 request, fixed in v5.1 2026-12-04): when the needle
     * passes a number that number grows to 1.75×, turns its neon colour and settles back in about
     * 300 ms.
     *
     * Why it did not show in the car until v5.1: the array of “when did this tick pulse” was filled
     * in by the loop below, but [drawRibbonGauge] never read it — every tick was painted at the
     * same 15 px and the same grey. On top of that the “never” sentinel was `Long.MIN_VALUE`, and
     * `now - Long.MIN_VALUE` overflows to a negative number, so `hasPulseRunning()` was always
     * true and the old 16 ms clock spun forever. The sentinel is 0 now, and the drawing uses it.
     */
    private val speedPulseAt = LongArray(SPEED_TICKS.size) { NEVER }
    private val rpmPulseAt = LongArray(RPM_TICKS.size) { NEVER }

    /** v5.15 — the shift lights' halo picture, made on the first frame and kept (see [Glow.led]). */
    private var shiftGlow: Glow.Led? = null

    private fun ledGlow(cellW: Float, height: Float): Glow.Led {
        shiftGlow?.let { return it }
        return Glow.led(cellW, height).also { shiftGlow = it }
    }

    /**
     * The smoothed readings the needle, the number and the tick pulses all share (v5.1).
     *
     * The adapter polls about once a second, so a reading can jump 20 km/h at a time; the ticks
     * between the old and the new value were simply skipped. These ease towards each new reading
     * (~0.55 s, v5.8), so the needle sweeps through them and every number it passes pulses, whether the
     * car is crawling or the reading arrives in one jump. Null means "no reading" (`--`).
     */
    private var displaySpeed: Float? = null
    private var displayRpm: Float? = null
    private var shownSpeed: Float? = null
    private var shownRpm: Float? = null

    /**
     * v5.12 (2026-12-06) — the needle's springs and the interval they are paced by.
     *
     * Each needle keeps a position and a velocity ([NeedleSpring]); every frame steps it toward
     * the newest reading with the stiffness [needleOmega] gives for the adapter's measured
     * interval. There is no forecast and no ease of its own any more: the spring's own motion
     * between two readings is what makes the needle continuous (the user's *"바늘이 툭툭"* was the
     * 0.28 s ease finishing long before the next reading and the forecast pulling it back).
     *
     * [emaSpeedSec] / [emaRpmSec] are the intervals this unit actually answers the speed and the
     * revs at — 0.45 s until the second arrival, then an exponential average of the real gaps, held
     * inside 0.20~0.90 s. [targetSpeed] /
     * [targetRpm] are the reading itself, kept so [frameNeeded] can tell "the needle has arrived"
     * from "the reading is still far".
     */
    private val speedSpring = NeedleSpring()
    private val rpmSpring = NeedleSpring()

    /**
     * v5.25 — each needle's own pace, measured from its own value's arrivals.
     *
     * v5.24 measured one interval from every reading, and a reading can now come from either
     * source: the 올인원's speed at 120 ms, the vLinker's set a few times a second. The average of
     * that mix is neither cadence, so the spring was fitted to a rhythm the car never answers at.
     * The speed's spring now follows the gaps between two *speed* values and the revs' spring the
     * gaps between two *rev* values — one pace at a time, and a 120 ms source gives a stiffer
     * spring than a 500 ms one.
     */
    private var emaSpeedSec = DEFAULT_POLL_S
    private var emaRpmSec = DEFAULT_POLL_S
    private var lastSpeedAt = 0L
    private var lastRpmAt = 0L

    /** v5.25 — the reading the text chips were last built from (speed and revs excluded). */
    private var textKey: HudReading? = null

    /** v5.25 — the revs and torque the torque/power pair was last built from. */
    private var powerKey: Long = Long.MIN_VALUE
    private var targetSpeed: Float? = null
    private var targetRpm: Float? = null
    private var lastFrameAt = 0L
    private var frameClockRunning = false

    private val frameClock = object : Runnable {
        override fun run() {
            if (!frameNeeded()) {
                frameClockRunning = false
                lastFrameAt = 0L
                return
            }
            invalidate()
            postDelayed(this, FRAME_MS)
        }
    }

    /**
     * v5.4 — the shift lights' flash tick.
     *
     * The red end blinks above 2,800 rpm and nothing else on this screen moves at that moment, so
     * the flash gets its own repaint one phase apart (~9 fps) instead of keeping the whole cluster
     * on a 60 fps software redraw: the cluster draws with a software layer for its neon glows, and a
     * permanent 60 fps redraw at motorway revs is not what a head unit should be doing.
     */
    private val blinkTick = Runnable { invalidate() }

    private var scale = 1f
    private var offX = 0f
    private var offY = 0f

    private val orbitron: Typeface =
        ResourcesCompat.getFont(context, R.font.orbitron) ?: Typeface.SANS_SERIF
    private val orbitronBold: Typeface = Typeface.create(orbitron, Typeface.BOLD)
    private val dseg: Typeface =
        ResourcesCompat.getFont(context, R.font.dseg7_modern_bold_italic) ?: orbitron

    /** The cardinal-stripe watermark behind the vehicle card (user's 2026-12-04 detail). */
    private val centerStripe: Bitmap? by lazy {
        BitmapFactory.decodeResource(resources, R.drawable.bmw_center_stripe_bg)
    }

    private val mLogo: Bitmap? by lazy {
        BitmapFactory.decodeResource(resources, R.drawable.hud_m_only)
    }

    /** v5.7 — transparent x-ray body (neutral wheels) + 4 individual wheel masks for status tinting. */
    private val tpmsXray: Bitmap? by lazy {
        BitmapFactory.decodeResource(resources, R.drawable.bmw_tpms_body)
    }
    private val wheelFr: Bitmap? by lazy {
        BitmapFactory.decodeResource(resources, R.drawable.bmw_tpms_wheel_fr)
    }
    private val wheelFl: Bitmap? by lazy {
        BitmapFactory.decodeResource(resources, R.drawable.bmw_tpms_wheel_fl)
    }
    private val wheelRr: Bitmap? by lazy {
        BitmapFactory.decodeResource(resources, R.drawable.bmw_tpms_wheel_rr)
    }
    private val wheelRl: Bitmap? by lazy {
        BitmapFactory.decodeResource(resources, R.drawable.bmw_tpms_wheel_rl)
    }
    private val wheelGreenFilter by lazy {
        android.graphics.PorterDuffColorFilter(TPMS_GREEN, android.graphics.PorterDuff.Mode.MULTIPLY)
    }
    private val wheelAmberFilter by lazy {
        android.graphics.PorterDuffColorFilter(TPMS_AMBER, android.graphics.PorterDuff.Mode.MULTIPLY)
    }
    private val wheelRedFilter by lazy {
        android.graphics.PorterDuffColorFilter(TPMS_RED, android.graphics.PorterDuff.Mode.MULTIPLY)
    }

    /**
     * v5.39 — the door card's car: the closed render and its six openings' own overlays.
     *
     * v5.38 drew the car as vectors and the driver's answer was *"방향성은 맞는데 그림이 너무
     * 구리다!"*. A top view is a photograph of a car, so the card now uses one: the same body,
     * nose to the right, and — from the same camera — a second render per opening with that door,
     * the tailgate or the bonnet swung out in orange. Each overlay carries only the pixels that
     * changed, so several can be laid over the closed body at once and the car is the car.
     */
    private val doorCar: Bitmap? by lazy {
        BitmapFactory.decodeResource(resources, R.drawable.bmw_door_car)
    }
    private val doorFl: Bitmap? by lazy {
        BitmapFactory.decodeResource(resources, R.drawable.bmw_door_fl)
    }
    private val doorRl: Bitmap? by lazy {
        BitmapFactory.decodeResource(resources, R.drawable.bmw_door_rl)
    }
    private val doorFr: Bitmap? by lazy {
        BitmapFactory.decodeResource(resources, R.drawable.bmw_door_fr)
    }
    private val doorRr: Bitmap? by lazy {
        BitmapFactory.decodeResource(resources, R.drawable.bmw_door_rr)
    }
    private val doorTrunk: Bitmap? by lazy {
        BitmapFactory.decodeResource(resources, R.drawable.bmw_door_trunk)
    }
    private val doorHood: Bitmap? by lazy {
        BitmapFactory.decodeResource(resources, R.drawable.bmw_door_hood)
    }

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        isSubpixelText = true
        textSkewX = F1.SKEW
    }
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)

    /**
     * v5.15 — the paint the pre-rendered glows are drawn with ([Glow]).
     *
     * Its own, because [fill] carries a colour's alpha from one shape to the next, and a bitmap's
     * draw multiplies by the paint's alpha; the glow's own tint already holds the opacity.
     */
    private val glowPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val shape = Path()
    private val rect = RectF()

    // ------------------------------------------------------- v5.15 — no per-frame garbage
    //
    // The cluster repaints at 60 fps while a needle sweeps, so anything `onDraw` builds again on
    // every frame is 60 allocations a second on a car head unit's small heap — and a GC pause
    // there is a dropped frame. The gradients, paths and points below are the ones `onDraw` used to
    // create per call, kept instead: same pixels, nothing to collect.

    /** The two corner washes of the background — the same two gradients on every frame. */
    private val bgWashLeft = LinearGradient(
        120f, 620f, 780f, 60f, 0x332E7BFF, 0x00000000, Shader.TileMode.CLAMP
    )
    private val bgWashRight = LinearGradient(
        DESIGN_W - 60f, 620f, DESIGN_W - 760f, 60f, 0x33FF2D2D, 0x00000000, Shader.TileMode.CLAMP
    )

    /** The ribbon's two paths, refilled each frame instead of reallocated (`reset()` keeps capacity). */
    private val ribbonWhole = Path()
    private val ribbonLit = Path()

    /** Scratch points for the walk along a ribbon edge. */
    private val pointA = PointF()
    private val pointB = PointF()
    private val pointC = PointF()
    private val pointD = PointF()
    private val pointE = PointF()
    private val wingPoint = PointF()

    /** The ribbons' outer frames never change; they are built on the first frame. */
    private val speedOutline = polylineInto(Path(), SPEED_OUTER)
    private val rpmOutline = polylineInto(Path(), RPM_OUTER)

    /**
     * The lit band's colour gradient — it runs along the ribbon's own axis from its two ends, so it
     * is the same gradient whatever the reading; only the wash under it follows the needle.
     */
    private val speedLitShader = LinearGradient(
        SPEED_OUTER[0].x, SPEED_OUTER[0].y, SPEED_OUTER[2].x, SPEED_OUTER[2].y,
        SPEED_COLORS, F1.SPEED_STOP_POSITIONS, Shader.TileMode.CLAMP
    )
    private val rpmLitShader = LinearGradient(
        RPM_OUTER[0].x, RPM_OUTER[0].y, RPM_OUTER[2].x, RPM_OUTER[2].y,
        RPM_COLORS, F1.RPM_STOP_POSITIONS, Shader.TileMode.CLAMP
    )

    /** The numbers the hero digits last drew, so a steady value is not a new `String` per frame. */
    private val digitText = arrayOfNulls<String>(2)
    private val digitValue = intArrayOf(Int.MIN_VALUE, Int.MIN_VALUE)

    init {
        setWillNotDraw(false)
        // v5.14 (2026-12-06) — the view draws on the GPU.
        //
        // v5.13 and earlier forced LAYER_TYPE_SOFTWARE so the needle's BlurMaskFilter glow would
        // survive, because a hardware canvas ignores a mask filter. The cost was the whole
        // 2560×720 cluster rasterised on the car unit's CPU on every frame of a needle sweep or a
        // tick pulse — which is exactly where the frames were being lost, so the layer type stays
        // at the default.
        //
        // v5.15 — the soft lights are not given up for that: each is blurred once into a small
        // picture and drawn as one textured quad ([Glow]), which is what the hardware canvas can
        // keep, and `ClusterRenderingTest` holds the layer type here.
        setBackgroundColor(0xFF05070A.toInt())
        rail.selected = ModeRail.Item.CAR
        rail.onPick = { item -> onRailPick?.invoke(item) }
        addView(rail, LayoutParams(0, 0))
    }

    // ------------------------------------------------------------------ state

    fun setReading(next: HudReading) {
        if (reading == next) return
        val now = SystemClock.elapsedRealtime()
        // v5.25 — one pace per needle, from its own value's arrivals (see [emaSpeedSec]).
        if (next.speedKph != reading.speedKph) {
            emaSpeedSec = paced(emaSpeedSec, now, lastSpeedAt)
            lastSpeedAt = now
        }
        if (next.rpm != reading.rpm) {
            emaRpmSec = paced(emaRpmSec, now, lastRpmAt)
            lastRpmAt = now
        }
        reading = next
        refreshTextIfChanged(next)
        invalidate()
    }

    /**
     * v5.25 — the average interval of a value that just arrived, or the one already known.
     *
     * A gap outside `0.05~2.0 s` is a pause or a burst on this bus rather than its cadence, and the
     * first arrival after a pause has nothing to average against.
     */
    private fun paced(previous: Float, now: Long, lastAt: Long): Float {
        if (lastAt == 0L) return previous
        val dt = (now - lastAt) / 1000f
        if (dt < POLL_GAP_MIN_S || dt > POLL_GAP_MAX_S) return previous
        return (previous * (1f - POLL_EMA) + dt * POLL_EMA).coerceIn(MIN_POLL_S, MAX_POLL_S)
    }

    fun setClock(main: String) {
        if (clockMain == main) return
        clockMain = main
        invalidate()
    }

    fun setNowPlaying(snapshot: NowPlaying.Snapshot?) {
        nowPlaying = snapshot
        // v5.15 — the media line was joined into a `String` (and a `List`) on every frame.
        songLine = when {
            snapshot?.hasSession != true -> NO_SONG
            else -> listOf(snapshot.app, snapshot.title, snapshot.artist)
                .filter { it.isNotBlank() }
                .joinToString(" / ")
        }
        invalidate()
    }

    fun setRailSelected(item: ModeRail.Item?) {
        rail.selected = item
    }

    /**
     * v5.15 — everything a reading writes as text.
     *
     * The values themselves are formatted exactly as the draw used to: the same `$it°C`, `%.1f`,
     * `REGEN …g` and `--` fallbacks, so the screen reads the same.
     *
     * v5.25 — and built only when the values behind them changed. The chips are made from the
     * temperatures, the tank, the tires and the torque; the speed and the revs are drawn from the
     * needles' own animated values, so a reading that only moves those (eight times a second from
     * the 올인원) no longer rebuilds eight cells and a dozen strings for nothing. The torque and
     * power pair does follow the revs, so it is refreshed on its own when those move.
     */
    private fun refreshTextIfChanged(reading: HudReading) {
        val key = reading.copy(speedKph = null, rpm = null)
        if (key != textKey) {
            textKey = key
            refreshText(reading)
        }
        val power = ((reading.rpm ?: -1).toLong() shl 32) or
            ((reading.torqueNm ?: -1).toLong() and 0xFFFFFFFFL)
        if (power != powerKey) {
            powerKey = power
            val (torque, hp) = torqueAndPower(reading)
            torqueText = torque
            powerText = hp
        }
    }

    private fun refreshText(reading: HudReading) {
        cells = buildCells(reading)
        boostText = reading.boostBar?.let { "%.1f".format(it) }
        econText = reading.econKmL?.let { "%.1f".format(it) }
        tirePsi[0] = psiText(reading.tpms.fr.bar)
        tirePsi[1] = psiText(reading.tpms.fl.bar)
        tirePsi[2] = psiText(reading.tpms.rr.bar)
        tirePsi[3] = psiText(reading.tpms.rl.bar)
        tireTemp[0] = reading.tpms.fr.celsius?.let { "$it°C" } ?: "--°C"
        tireTemp[1] = reading.tpms.fl.celsius?.let { "$it°C" } ?: "--°C"
        tireTemp[2] = reading.tpms.rr.celsius?.let { "$it°C" } ?: "--°C"
        tireTemp[3] = reading.tpms.rl.celsius?.let { "$it°C" } ?: "--°C"
    }

    private fun psiText(bar: Float?): String =
        bar?.let { kotlin.math.round(it * 14.5038f).toInt().toString() } ?: "--"

    /** The six telemetry cells of the live vehicle card, from one reading. */
    private fun buildCells(reading: HudReading): List<Cell> = listOf(
        Cell(
            "COOLANT TEMP",
            reading.coolant?.let { "$it°C" },
            reading.coolant?.let { ((it - 40) / 80f).coerceIn(0f, 1f) } ?: 0f,
            VALUE_COOLANT
        ),
        Cell(
            "DPF STATUS",
            reading.dpfGrams?.let { if (reading.regen) "REGEN ${it}g" else "${it}g" },
            reading.dpfGrams?.let { (it / 30f).coerceIn(0f, 1f) } ?: 0f,
            if (reading.regen) VALUE_DPF else VALUE_NEUTRAL
        ),
        Cell(
            "ENGINE OIL",
            reading.oil?.let { "$it°C" },
            reading.oil?.let { ((it - 40) / 80f).coerceIn(0f, 1f) } ?: 0f,
            VALUE_OIL
        ),
        Cell(
            "BATTERY",
            reading.battery?.let { "%.1f V".format(it) },
            reading.battery?.let { ((it - 11) / 4.0).coerceIn(0.0, 1.0).toFloat() } ?: 0f,
            VALUE_NEUTRAL
        ),
        Cell(
            "ATF (8HP)",
            reading.atf?.let { "$it°C" },
            reading.atf?.let { ((it - 30) / 90f).coerceIn(0f, 1f) } ?: 0f,
            VALUE_ATF
        ),
        Cell(
            "FUEL LEVEL",
            reading.fuelPct?.let { "$it%" },
            reading.fuelPct?.let { (it / 100f).coerceIn(0f, 1f) } ?: 0f,
            VALUE_FUEL
        )
    )

    /** Stops every animation and frame clock this screen owns when it leaves the window. */
    override fun onDetachedFromWindow() {
        entranceAnim?.cancel()
        entranceAnim = null
        sweepAnim?.cancel()
        sweepAnim = null
        removeCallbacks(frameClock)
        removeCallbacks(blinkTick)
        frameClockRunning = false
        lastFrameAt = 0L
        // v5.12: a gap taken across the time this screen was away is not the adapter's interval,
        // and the needle starts from rest when the screen comes back.
        emaSpeedSec = DEFAULT_POLL_S
        emaRpmSec = DEFAULT_POLL_S
        lastSpeedAt = 0L
        lastRpmAt = 0L
        textKey = null
        powerKey = Long.MIN_VALUE
        speedSpring.reset(0f)
        rpmSpring.reset(0f)
        displaySpeed = null
        displayRpm = null
        shownSpeed = null
        shownRpm = null
        speedCeremony = -1f
        rpmCeremony = -1f
        super.onDetachedFromWindow()
    }

    /** The staggered card entrance (340 ms, `PathInterpolator(0.22, 1, 0.36, 1)`). */
    fun playEntrance() {
        entranceAnim?.cancel()
        entrance = 0f
        invalidate()
        entranceAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 340L
            interpolator = PathInterpolator(0.22f, 1f, 0.36f, 1f)
            addUpdateListener {
                entrance = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    /**
     * The needle ceremony (the user's 2026-12-04 final): 950 ms, each gauge climbing from 0 to its
     * full scale (260 km/h, 5.5 ×1000 rpm) in the first 55% and sinking back onto the real reading
     * — 0 when the car is standing — in the rest. The two gauges run together, so it reads as one
     * sweep across the cluster.
     */
    fun playGauges() {
        sweepAnim?.cancel()
        val speedTarget = ((reading.speedKph ?: 0) / SPEED_MAX).coerceIn(0f, 1f)
        val rpmTarget = ((reading.rpm ?: 0) / RPM_MAX).coerceIn(0f, 1f)
        speedCeremony = 0f
        rpmCeremony = 0f
        invalidate()
        sweepAnim = ValueAnimator.ofPropertyValuesHolder(
            named("speed", keyframes(speedTarget)),
            named("rpm", keyframes(rpmTarget))
        ).apply {
            duration = 950L
            addUpdateListener {
                speedCeremony = it.getAnimatedValue("speed") as Float
                rpmCeremony = it.getAnimatedValue("rpm") as Float
                invalidate()
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    speedCeremony = -1f
                    rpmCeremony = -1f
                    invalidate()
                }
            })
            start()
        }
    }

    private fun named(name: String, holder: android.animation.PropertyValuesHolder) = holder.also {
        it.propertyName = name
    }

    /** 0 → full scale (at 55% of the run) → [target]. */
    private fun keyframes(target: Float): android.animation.PropertyValuesHolder {
        val keys = arrayOf(
            android.animation.Keyframe.ofFloat(0f, 0f),
            android.animation.Keyframe.ofFloat(0.55f, 1f),
            android.animation.Keyframe.ofFloat(1f, target)
        )
        return android.animation.PropertyValuesHolder.ofKeyframe("value", *keys)
    }

    private inline fun staggered(canvas: Canvas, index: Int, draw: () -> Unit) {
        val p = (entrance * (CARD_COUNT + 1.2f) - index).coerceIn(0f, 1f)
        if (p <= 0.001f) return
        canvas.save()
        canvas.translate((1f - p) * 46f, 0f)
        draw()
        canvas.restore()
    }

    /**
     * Advances the smoothed needle values and records every tick they passed (v5.1).
     *
     * Runs at the top of [onDraw], so the needle, the hero number and the pulses are always drawn
     * from one value. The crossing test is `previous < tick <= now` on the smoothed figure, which is
     * what makes the effect work when the adapter hands over 20 km/h in one second: the needle still
     * sweeps through the numbers in between and each of them pulses as it arrives.
     */
    private fun advanceNeedles() {
        val now = SystemClock.elapsedRealtime()
        // v5.12 — the frame the clock restarts on counts as one frame, not as no time at all. With
        // `dt = 0` the first frame after a rest would have to put the needle straight on the new
        // reading, which is the very jump this version removes: the clock stops as soon as the
        // needle is at rest, so every reading after a steady moment would start with a snap.
        val dt = if (lastFrameAt == 0L) FRAME_MS / 1000f
        else ((now - lastFrameAt) / 1000f).coerceIn(0f, 0.2f)
        lastFrameAt = now

        // v5.12 — the reading itself is the spring's target; the motion between two readings is
        // the spring's own (position + velocity), never a forecast that has to be taken back.
        targetSpeed = reading.speedKph?.let { kph -> kph.toFloat().coerceIn(0f, SPEED_MAX) }
        targetRpm = reading.rpm?.let { revs -> revs.toFloat().coerceIn(0f, RPM_MAX) }

        // The ceremony is already a smooth 950 ms animation — it drives the needle directly, and
        // the spring restarts from wherever the sweep let it go.
        if (speedCeremony >= 0f) {
            displaySpeed = SPEED_MAX * speedCeremony
            speedSpring.reset(displaySpeed!!)
        } else {
            displaySpeed = springNeedle(
                speedSpring, targetSpeed, displaySpeed, dt, SPEED_MAX, needleOmega(emaSpeedSec)
            )
        }
        if (rpmCeremony >= 0f) {
            displayRpm = RPM_MAX * rpmCeremony
            rpmSpring.reset(displayRpm!!)
        } else {
            displayRpm = springNeedle(
                rpmSpring, targetRpm, displayRpm, dt, RPM_MAX, needleOmega(emaRpmSec)
            )
        }

        val speed = displaySpeed
        val previousSpeed = shownSpeed
        if (speed != null) {
            if (previousSpeed != null) {
                for (index in SPEED_TICKS.indices) {
                    val tick = SPEED_TICKS[index].toFloat()
                    if (previousSpeed < tick && speed >= tick) speedPulseAt[index] = now
                }
            }
            shownSpeed = speed
        } else {
            shownSpeed = null
        }

        val rpm = displayRpm
        val previousRpm = shownRpm
        if (rpm != null) {
            if (previousRpm != null) {
                // v5.8: the labels are thousands (`0` … `5.5`), the reading is revs, so the
                // comparison needs the same ×1000 the gauge draws its ticks with — without it only
                // the `0` tick could ever be crossed and no number on the rev ribbon pulsed.
                for (index in rpmTicksCrossed(previousRpm, rpm)) rpmPulseAt[index] = now
            }
            shownRpm = rpm
        } else {
            shownRpm = null
        }

        if (frameNeeded()) ensureFrameClock()
    }

    /**
     * One step of one needle's spring; null stays null (no reading, so `--`).
     *
     * The first reading (or the first after the screen was away) puts the needle straight on the
     * value: there is nothing to sweep from, and starting at `0` would draw a full-scale sweep at
     * every boot. After that every frame steps the same spring, so the reading arriving never
     * restarts the motion — it only moves the target.
     */
    private fun springNeedle(
        spring: NeedleSpring,
        target: Float?,
        previous: Float?,
        dt: Float,
        max: Float,
        omega: Float
    ): Float? {
        if (target == null) return null
        if (previous == null) {
            spring.reset(target)
            return target
        }
        if (dt <= 0f) return previous
        spring.step(target, dt, omega, max)
        return spring.position
    }

    /**
     * True while the needle still has to reach the value it is aiming at, or a tick is pulsing.
     *
     * v5.12: the distance is measured to [targetSpeed]/[targetRpm] — the reading the spring is
     * chasing — and the spring itself clamps onto the value once it is within half a unit, so this
     * is exactly the condition that ends the 60 fps clock.
     */
    private fun frameNeeded(): Boolean {
        if (hasPulseRunning()) return true
        val speed = displaySpeed
        val rpm = displayRpm
        val speedTarget = targetSpeed
        val rpmTarget = targetRpm
        if (speed != null && speedTarget != null &&
            kotlin.math.abs(speed - speedTarget) > 0.5f && speedCeremony < 0f
        ) {
            return true
        }
        if (rpm != null && rpmTarget != null &&
            kotlin.math.abs(rpm - rpmTarget) > 0.5f && rpmCeremony < 0f
        ) {
            return true
        }
        return false
    }

    private fun ensureFrameClock() {
        if (frameClockRunning) return
        frameClockRunning = true
        postDelayed(frameClock, FRAME_MS)
    }

    private fun hasPulseRunning(): Boolean {
        val now = SystemClock.elapsedRealtime()
        return speedPulseAt.any { it != NEVER && now - it < PULSE_MS } ||
            rpmPulseAt.any { it != NEVER && now - it < PULSE_MS }
    }

    /** 0 outside a pulse, 0 → 1 → 0 over its 300 ms: a smooth in-and-out, not a linear ramp. */
    private fun pulseAmount(startedAt: Long): Float {
        if (startedAt == NEVER) return 0f
        val age = SystemClock.elapsedRealtime() - startedAt
        if (age < 0L || age > PULSE_MS) return 0f
        val phase = age / PULSE_MS.toFloat()
        return kotlin.math.sin(Math.PI * phase).toFloat()
    }

    // ------------------------------------------------------------ measure/layout

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        setMeasuredDimension(w, h)
        val s = min(w / DESIGN_W, h / DESIGN_H)
        scale = s
        offX = (w - DESIGN_W * s) / 2f
        offY = (h - DESIGN_H * s) / 2f
        val railW = ((RAIL_R - RAIL_L) * s).roundToInt().coerceAtLeast(1)
        val railH = ((RAIL_B - RAIL_T) * s).roundToInt().coerceAtLeast(1)
        rail.measure(
            MeasureSpec.makeMeasureSpec(railW, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(railH, MeasureSpec.EXACTLY)
        )
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        val s = scale
        rail.layout(
            (offX + RAIL_L * s).roundToInt(),
            (offY + RAIL_T * s).roundToInt(),
            (offX + RAIL_R * s).roundToInt(),
            (offY + RAIL_B * s).roundToInt()
        )
    }

    // ------------------------------------------------------------------ drawing

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width < 8 || height < 8) return
        // v5.26 — a throw inside a draw is a main-thread crash, and this screen is the one that is
        // on the glass while the car moves. The frame is skipped and reported once instead.
        try {
            drawCluster(canvas)
        } catch (t: Throwable) {
            reportDrawFailure(t)
        }
    }

    /** The cluster's picture; the frame clock keeps calling it either way. */
    private fun drawCluster(canvas: Canvas) {
        canvas.save()
        canvas.translate(offX, offY)
        canvas.scale(scale, scale)

        // v5.8: the smoothed readings advance once, here, before anything is painted — the shift
        // lights in the top bar and both ribbons then come from the same frame's needle. Before
        // this the bar drew from the previous frame's value (and on the first frame after a
        // reading arrived it drew nothing at all, because the needle had not moved yet).
        advanceNeedles()

        fill.shader = null
        fill.color = BG
        canvas.drawRect(0f, 0f, DESIGN_W, DESIGN_H, fill)
        // v5.15 — the two corner washes are the same two gradients on every frame, so they are
        // made once (two fewer shaders per frame on the screen that repaints at 60 fps).
        fill.shader = bgWashLeft
        canvas.drawRect(0f, 0f, DESIGN_W, DESIGN_H, fill)
        fill.shader = bgWashRight
        canvas.drawRect(0f, 0f, DESIGN_W, DESIGN_H, fill)
        fill.shader = null

        staggered(canvas, 0) { drawTopBar(canvas) }
        staggered(canvas, 1) { drawSpeedSide(canvas) }
        staggered(canvas, 2) { drawVehicleCard(canvas) }
        staggered(canvas, 3) { drawRpmSide(canvas) }
        staggered(canvas, 4) { drawDisplaysCard(canvas) }
        staggered(canvas, 5) { drawEconomyCard(canvas) }
        staggered(canvas, 6) { drawMediaBar(canvas) }

        canvas.restore()
    }

    /** One line per exception kind, so a repeating draw fault does not flood the log. */
    private val drawFailures = HashSet<String>()

    private fun reportDrawFailure(error: Throwable) {
        if (!drawFailures.add(error.javaClass.simpleName)) return
        android.util.Log.w("MNCluster", "cluster draw failed", error)
        com.hyteck.bmwf07launcher.obd.ObdLog.add(
            "계기판 그리기 실패 (${error.javaClass.simpleName}: ${error.message ?: ""})".take(200)
        )
    }

    // ---------------------------------------------------------------- top bar

    private fun drawTopBar(canvas: Canvas) {
        angledCard(canvas, BAR_L, BAR_T, BAR_R, BAR_B, 0x1FFFFFFF, 0xF00A0D13.toInt())

        mLogo?.let { bitmap ->
            val h = 30f
            val w = h * bitmap.width / bitmap.height
            val left = BAR_L + 22f
            val top = (BAR_T + BAR_B) / 2f - h / 2f
            // v5.17: the scratch RectF instead of a new one on every frame of a needle sweep.
            rect.set(left, top, left + w, top + h)
            canvas.drawBitmap(bitmap, null, rect, bitmapPaint)
        }
        // The model line sits clear of the mark's own width instead of at a guess: the mark is
        // three stripes and an M and is wider than it looks (v5.0 fix, the M and `BMW` touched).
        val modelLeft = BAR_L + 22f + (mLogo?.let { 30f * it.width / it.height } ?: 0f) + 16f

        val barMid = (BAR_T + BAR_B) / 2f
        text.typeface = orbitronBold
        text.textSize = 21f
        text.letterSpacing = 0.16f
        text.textAlign = Paint.Align.LEFT
        text.color = INK
        val metrics = text.fontMetrics
        val baseline = barMid - (metrics.ascent + metrics.descent) / 2f
        canvas.drawText("BMW 530d GT", modelLeft, baseline, text)
        val first = text.measureText("BMW 530d GT")
        text.color = MUTED
        canvas.drawText("  /  F07", modelLeft + first, baseline, text)

        drawShiftLights(canvas, (BAR_L + BAR_R) / 2f, BAR_T + 18f)

        text.typeface = orbitronBold
        text.textSize = 34f
        text.letterSpacing = 0.02f
        text.textAlign = Paint.Align.RIGHT
        text.color = INK
        val clockWidth = text.measureText(clockMain)
        canvas.drawText(clockMain, BAR_R - 24f, baseline, text)

        // v5.24: the unit's volume, in the clear space between the shift lights and the clock.
        drawVolume(canvas, BAR_R - 24f - clockWidth - 34f, barMid)
    }

    /**
     * v5.24 — `VOL 28/30` on the cluster's top bar.
     *
     * The bar has its mark and model on the left, thirty shift lights in the middle and the clock at
     * the right; between the lights and the clock there is empty bar, which is where the volume goes
     * — right-aligned against the clock so a one-digit and a two-digit level share one edge. A unit
     * that has not answered draws nothing, so the bar is the v5.23 one on a phone or without the
     * 올인원.
     */
    private fun drawVolume(canvas: Canvas, right: Float, barMid: Float) {
        if (!reading.mcuLive) return
        val label = reading.volumeText ?: return
        text.typeface = orbitronBold
        text.textSize = 21f
        text.letterSpacing = 0.10f
        text.textAlign = Paint.Align.RIGHT
        text.color = 0xFF2ED9FF.toInt()
        val metrics = text.fontMetrics
        val baseline = barMid - (metrics.ascent + metrics.descent) / 2f
        canvas.drawText(label, right, baseline, text)
    }

    /**
     * The shift lights — one slim dark-metal capsule with thirty LED slivers, fifteen on each side
     * of its centre, inside a ~860 px capsule.
     *
     * v5.4 (2026-12-04): the user's *"기어변속 타이밍도 이상해. 빨간색은 볼수가없다 ㅋㅋ"* and then
     * *"변속 타이밍이 너무 높게 설정돼 있는 것 같아"* were both about the same thing — the bar was
     * scaled to the 5,500 rpm redline, while this 530d's ZF 8HP shifts at 2,000~2,500, so the red
     * half never lit and the colour never passed cyan. The bar is now a **diesel's** bar: each
     * sliver has its own rev threshold ([shiftThresholdRpm]) from 1,200 rpm at the outer pair to
     * 2,600 at the centre, so the lights climb through the gears the car actually uses — blue to
     * 1,800, amber to 2,200, orange to 2,400, red from 2,400, all of it red by 2,600 — and above
     * 2,800 the red end flashes. Nothing here is a fat block, and nothing is scaled to the redline.
     */
    private fun drawShiftLights(canvas: Canvas, cx: Float, top: Float) {
        // Thirty slivers across ~860 px (the user's 2026-12-04 final).
        val gap = 5f
        val height = 14f
        val cellW = (860f - gap * (SHIFT_COUNT - 1)) / SHIFT_COUNT
        val total = SHIFT_COUNT * cellW + (SHIFT_COUNT - 1) * gap
        val left = cx - total / 2f
        val capsulePad = 7f
        rect.set(left - capsulePad, top - 4f, left + total + capsulePad, top + height + 4f)
        fill.shader = null
        fill.color = 0xFF0A0E15.toInt()
        canvas.drawRoundRect(rect, 9f, 9f, fill)
        stroke.color = 0x33FFFFFF
        stroke.strokeWidth = 1f
        canvas.drawRoundRect(rect, 9f, 9f, stroke)

        // v5.8: the bar follows the eased needle, not the raw poll — the slivers then climb with
        // the needle through a gear change instead of jumping a whole band once a second.
        val rpm = displayRpm
        val redLine = rpm != null && rpm >= SHIFT_BLINK_RPM
        // The red end flashes above 2,800 rpm: on for one phase, dimmed for the next. The frame
        // clock keeps running at that reading (see frameNeeded), so the phase really moves.
        val blinkOff = redLine &&
            (SystemClock.elapsedRealtime() / SHIFT_BLINK_MS) % 2L == 1L
        for (index in 0 until SHIFT_COUNT) {
            val x = left + index * (cellW + gap)
            val threshold = shiftThresholdRpm(index, SHIFT_COUNT)
            val lit = rpm != null && rpm >= threshold
            val color = shiftColour(threshold)
            if (lit && !(blinkOff && threshold >= SHIFT_RED_RPM)) {
                // Three layers make the LED look lit: a wide halo that spills out of the capsule,
                // a strong glow around the sliver, and a bright near-white core.
                //
                // v5.15 — the halo is the v5.4 blurred light again, made once and drawn as one
                // picture (see [Glow.led]): v5.14's two translucent rectangles put every lit LED
                // in a visible box, with a striped double glow between neighbours.
                Glow.drawLed(canvas, ledGlow(cellW, height), x, top, cellW, height, color, glowPaint)
                fill.color = color
                canvas.drawRoundRect(x, top, x + cellW, top + height, 2.5f, 2.5f, fill)
                fill.color = F1.blend(color, 0xFFFFFFFF.toInt(), 0.55f)
                canvas.drawRoundRect(
                    x + cellW * 0.22f, top + height * 0.22f,
                    x + cellW * 0.78f, top + height * 0.78f, 2f, 2f, fill
                )
            } else {
                // An unlit sliver is dark steel — and a red one in the flash's dark phase keeps a
                // little of its colour, so the blink reads as a flash and not as a gap.
                fill.color = if (lit) (color and 0x00FFFFFF) or 0x55000000 else 0xFF2D3748.toInt()
                canvas.drawRoundRect(x, top, x + cellW, top + height, 2.5f, 2.5f, fill)
            }
        }
        if (redLine) {
            removeCallbacks(blinkTick)
            postDelayed(blinkTick, SHIFT_BLINK_MS / 2)
        }
    }

    // ------------------------------------------------------------- the gauges

    private fun drawSpeedSide(canvas: Canvas) {
        val ratio = displaySpeed?.let { (it / SPEED_MAX).coerceIn(0f, 1f) } ?: 0f
        val speed = displaySpeed?.roundToInt()
        drawRibbonGauge(
            canvas,
            SPEED_OUTER,
            SPEED_INNER,
            ratio, SPEED_TICKS, SPEED_MAX, speedPulseAt, 1f,
            0xFF6FE8FF.toInt()
        )

        text.typeface = orbitronBold
        text.textSize = 20f
        text.letterSpacing = 0.20f
        text.textSkewX = F1.SKEW
        text.color = 0xFF6FE8FF.toInt()
        F1.centeredText(canvas, text, "SPEED", SPEED_HERO_X, 186f)

        bigDigits(canvas, speed, SPEED_HERO_X, SPEED_HERO_Y, SPEED_HERO_SIZE, SPEED_INK, 0)
        text.typeface = orbitronBold
        text.textSize = 24f
        text.letterSpacing = 0.06f
        text.textSkewX = F1.SKEW
        text.color = MUTED
        F1.centeredText(canvas, text, "km/h", SPEED_HERO_X, 424f)
    }

    private fun drawRpmSide(canvas: Canvas) {
        val ceremony = rpmCeremony >= 0f
        val ratio = if (ceremony) rpmCeremony else
            (displayRpm?.let { (it / RPM_MAX).coerceIn(0f, 1f) } ?: 0f)
        val rpm = if (ceremony) (RPM_MAX * ratio).roundToInt() else displayRpm?.roundToInt()
        drawRibbonGauge(
            canvas,
            RPM_OUTER,
            RPM_INNER,
            ratio, RPM_TICKS, RPM_MAX, rpmPulseAt, RPM_TICK_SCALE,
            0xFFFF6A5A.toInt()
        )

        text.typeface = orbitronBold
        text.textSize = 22f
        text.letterSpacing = 0.20f
        text.textSkewX = F1.SKEW
        text.color = 0xFFFF6A5A.toInt()
        F1.centeredText(canvas, text, "RPM", RPM_HERO_X, 214f)

        bigDigits(canvas, rpm, RPM_HERO_X, RPM_HERO_Y, RPM_HERO_SIZE, 0xFFFF3A2E.toInt(), 1)
        text.typeface = orbitronBold
        text.textSize = 20f
        text.letterSpacing = 0.10f
        text.textSkewX = F1.SKEW
        text.color = 0xFFB0554E.toInt()
        F1.centeredText(canvas, text, "REDLINE 5.500", RPM_HERO_X, 400f)
    }

    /**
     * The big DSEG number, centred on ([cx], [cy]).
     *
     * v5.1 (2026-12-04): the faint ghost segments behind the number are gone — the user asked for
     * the real digits alone ("속도계 뒤 회색 세그먼트는 지워").
     */
    private fun bigDigits(
        canvas: Canvas,
        value: Int?,
        cx: Float,
        cy: Float,
        size: Float,
        color: Int,
        slot: Int
    ) {
        text.letterSpacing = 0f
        text.textSkewX = 0f
        if (value != null) {
            // v5.15 — a speed that has not changed is not a new `String` on every frame.
            if (digitValue[slot] != value) {
                digitValue[slot] = value
                digitText[slot] = value.toString()
            }
            text.typeface = dseg
            text.textSize = size
            text.color = color
            F1.centeredText(canvas, text, digitText[slot]!!, cx, cy)
        } else {
            text.typeface = orbitronBold
            text.textSize = size * 0.55f
            text.textSkewX = F1.SKEW
            text.color = DIM
            F1.centeredText(canvas, text, "--", cx, cy)
        }
    }

    /**
     * The ribbon gauge the user confirmed on 2026-12-04 (`BMW-iDrive9-Concept-MView-v11.png`).
     *
     * It is **one continuous band, not a row of cells**: the outer edge runs [out] (three points —
     * lower end, the point, upper end) and the inner edge runs [inn], so the band is a crystal
     * ribbon with silver border lines along both edges. The part up to the reading is filled with
     * a single multi-colour gradient laid along the ribbon's own axis (cyan → blue → purple → red
     * for speed, cyan → blue → amber → red for revs) and faded towards the inner edge, so the
     * colour climbs the gauge at its own angle. A slanted laser needle sits on the reading, and
     * the tick numbers are placed inside the band by [valueToT] — the same linear mapping the
     * needle uses — so a number and the needle can never disagree.
     *
     * @param tickScale what one tick label counts: 1 km/h for SPEED, 1000 rpm for RPM (its labels
     *   read `1 … 5.5`, while [maxValue] is the same 5500 the needle uses).
     */
    private fun drawRibbonGauge(
        canvas: Canvas,
        out: Array<PointF>,
        inn: Array<PointF>,
        ratio: Float,
        ticks: Array<String>,
        maxValue: Float,
        pulses: LongArray,
        tickScale: Float,
        pulseNeon: Int
    ) {
        val whole = ribbonPathInto(out, inn, 0f, 1f, ribbonWhole)
        fill.shader = null
        fill.color = RIBBON_DARK
        canvas.drawPath(whole, fill)

        if (ratio > 0.001f) {
            val lit = ribbonPathInto(out, inn, 0f, ratio, ribbonLit)
            // v5.15 — the band's colour gradient runs between the ribbon's two ends, which never
            // move, so it is the one made with the view rather than a new shader per frame.
            fill.shader = if (out === SPEED_OUTER) speedLitShader else rpmLitShader
            canvas.drawPath(lit, fill)
            fill.shader = null

            // The inner edge is quieter than the outer one: a wash of the panel colour, clipped to
            // the lit ribbon, runs from transparent outside to nearly opaque inside.
            val midT = ratio * 0.5f
            val outside = pathPointInto(out, midT, pointA)
            val inside = pathPointInto(inn, midT, pointB)
            canvas.save()
            canvas.clipPath(lit)
            // alpha(w) = 215 * (1 - w)^1.65, sampled at five stops: the band dissolves into the
            // dark instead of ending on a drawn inner line (the user's v12 instruction).
            fill.shader = LinearGradient(
                outside.x, outside.y, inside.x, inside.y,
                WASH_COLORS, WASH_STOPS,
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(0f, 0f, DESIGN_W, DESIGN_H, fill)
            fill.shader = null
            canvas.restore()
        }

        // Only the outside is framed — a silver crystal line, with the two wings that run 65% of
        // the way in at the band's ends. No line on the inner edge and none across the point: the
        // ribbon fades into the dark there instead of being outlined.
        stroke.color = 0xFFC9D2DE.toInt()
        stroke.strokeWidth = 2.6f
        canvas.drawPath(if (out === SPEED_OUTER) speedOutline else rpmOutline, stroke)
        stroke.color = 0x55FFFFFF
        stroke.strokeWidth = 1f
        canvas.drawPath(if (out === SPEED_OUTER) speedOutline else rpmOutline, stroke)
        stroke.color = 0xFFC9D2DE.toInt()
        stroke.strokeWidth = 2f
        for (t in WING_ENDS) {
            val a = pathPointInto(out, t, pointA)
            val b = pathPointInto(inn, t, pointB)
            val wing = lerpInto(a, b, 0.65f, wingPoint)
            canvas.drawLine(a.x, a.y, wing.x, wing.y, stroke)
        }

        // Ticks and their numbers, inside the band. v5.1: the numbers now read [pulses] — a tick the
        // needle has just passed grows to 1.75× and takes its gauge's neon colour, then settles back
        // over 300 ms ([pulseAmount]), which is the effect the user asked for and did not see.
        text.typeface = orbitronBold
        text.letterSpacing = 0.02f
        text.textSkewX = F1.SKEW
        text.textAlign = Paint.Align.CENTER
        for (index in ticks.indices) {
            val label = ticks[index]
            val t = valueToT(label.toFloat() * tickScale, maxValue)
            val outer = pathPointInto(out, t, pointA)
            val inner = pathPointInto(inn, t, pointB)
            val tickFrom = lerpInto(outer, inner, 0.20f, pointC)
            val tickTo = lerpInto(outer, inner, 0.30f, pointD)
            stroke.color = 0x88FFFFFF.toInt()
            stroke.strokeWidth = 1.4f
            canvas.drawLine(tickFrom.x, tickFrom.y, tickTo.x, tickTo.y, stroke)
            val amount = pulseAmount(pulses.getOrElse(index) { NEVER })
            if (amount <= 0.01f) {
                val tLabel = t.coerceIn(0.035f, 0.965f)
                val labelAt = lerpInto(
                    pathPointInto(out, tLabel, pointA), pathPointInto(inn, tLabel, pointB),
                    0.45f, pointE
                )
                text.textSize = 22f
                text.color = 0xFFDCE3EC.toInt()
                val metrics = text.fontMetrics
                canvas.drawText(label, labelAt.x, labelAt.y - (metrics.ascent + metrics.descent) / 2f, text)
            }
        }
        text.color = 0xFFDCE3EC.toInt()
        text.textSize = 22f

        // The needle: a soft neon blade clipped to the ribbon, from 3% to 72% of the band. Each
        // layer fades out towards the inner end (a LinearGradient from bright to fully
        // transparent) and is blurred, so it glows instead of being a hard painted line
        // (the user's 2026-12-04 detail).
        if (ratio > 0.001f) {
            val from = pathPointInto(out, ratio, pointA)
            val to = pathPointInto(inn, ratio, pointB)
            canvas.save()
            canvas.clipPath(whole)

            // 1) the wide red neon halo, blooming outwards. v5.5 (2026-12-04): the 8-stop
            //    spectrum v5.4 put under it is far brighter than the v12 ribbon was, and the
            //    lightsabre that read clearly on that darker band drowned in it — so the three
            //    layers keep the v5.0 geometry (same from/to, same clip, same length) and are
            //    strengthened in colour, opacity and width instead.
            blade(canvas, from, to, 0xE6FF001A.toInt(), 52f, 18f)
            // 2) the red-coral light inside it
            blade(canvas, from, to, 0xFFFF3344.toInt(), 24f, 7f)
            // 3) the white core — thin, nearly opaque, so the red never swallows it
            blade(canvas, from, to, 0xFFFFFFFF.toInt(), 9f, 1.5f)

            stroke.shader = null
            stroke.alpha = 255
            fill.shader = null
            fill.color = 0x66FF2238
            canvas.drawCircle(from.x, from.y, 16f, fill)
            canvas.restore()
        }

        // Pulsing tick numbers sit ABOVE the lightsabre blade so the scale-up glow isn't covered.
        text.typeface = orbitronBold
        text.letterSpacing = 0.02f
        text.textSkewX = F1.SKEW
        text.textAlign = Paint.Align.CENTER
        for (index in ticks.indices) {
            val amount = pulseAmount(pulses.getOrElse(index) { NEVER })
            if (amount > 0.01f) {
                val label = ticks[index]
                val t = valueToT(label.toFloat() * tickScale, maxValue)
                val tLabel = t.coerceIn(0.035f, 0.965f)
                val labelAt = lerpInto(
                    pathPointInto(out, tLabel, pointA), pathPointInto(inn, tLabel, pointB),
                    0.45f, pointE
                )
                text.textSize = 22f * (1f + PULSE_GROW * amount)
                text.color = F1.blend(0xFFDCE3EC.toInt(), pulseNeon, amount)
                val metrics = text.fontMetrics
                canvas.drawText(label, labelAt.x, labelAt.y - (metrics.ascent + metrics.descent) / 2f, text)
            }
        }
        text.color = 0xFFDCE3EC.toInt()
        text.textSize = 22f
    }

    /**
     * One layer of the needle — the v5.5 light, drawn as a pre-rendered picture.
     *
     * v5.14 (2026-12-06) took the needle off the software layer and drew its softening as two
     * extra strokes (1.35× at 40 % and 1.9× at 16 %). A stroke is a solid shape, so on the screen
     * the bloom became three red bands with a hard edge along each — visible on the preview. The
     * layer is now the same white capsule v5.5 blurred ([Glow.sabre] draws it once on a software
     * canvas, where a mask filter still exists) and it is tinted and stretched along the line when
     * drawn: one textured quad instead of three strokes, and the soft light the user approved.
     *
     * The geometry is untouched: same three calls, same widths (52 / 24 / 9 px), same blurs
     * (18 / 7 / 1.5 px), same colours, same clip, same from/to — the blade's length, angle and
     * silhouette are v5.0's to the pixel.
     */
    private fun blade(canvas: Canvas, from: PointF, to: PointF, color: Int, width: Float, blur: Float) {
        Glow.drawSabre(
            canvas, Glow.sabre(width, blur), from.x, from.y, to.x, to.y, color, glowPaint
        )
    }

    /** Linear value → position on the gauge (0..1); the ticks and the needle share it. */
    private fun valueToT(value: Float, maxValue: Float): Float =
        (value / maxValue).coerceIn(0f, 1f)

    /**
     * A point at the normalised distance [t] along a three-point polyline, written into [into].
     *
     * v5.15 — this used to return a fresh `PointF` (and `lerp` another), which meant the two
     * ribbons built roughly 350 short-lived objects on every frame of a needle sweep. The caller
     * hands in its own point instead, so a sweep builds none.
     */
    private fun pathPointInto(points: Array<PointF>, t: Float, into: PointF): PointF {
        val first = hypot(points[1].x - points[0].x, points[1].y - points[0].y)
        val second = hypot(points[2].x - points[1].x, points[2].y - points[1].y)
        val total = first + second
        if (total <= 0.0001f) {
            into.set(points[0])
            return into
        }
        val distance = t.coerceIn(0f, 1f) * total
        return if (distance <= first) {
            lerpInto(points[0], points[1], distance / first, into)
        } else {
            lerpInto(points[1], points[2], (distance - first) / second, into)
        }
    }

    /** The band between the two edges from [from] to [to] (both 0..1 along the gauge), into [into]. */
    private fun ribbonPathInto(
        out: Array<PointF>,
        inn: Array<PointF>,
        from: Float,
        to: Float,
        into: Path
    ): Path {
        into.reset()
        val steps = 20
        for (index in 0..steps) {
            val t = from + (to - from) * index / steps
            val point = pathPointInto(out, t, pointE)
            if (index == 0) into.moveTo(point.x, point.y) else into.lineTo(point.x, point.y)
        }
        for (index in steps downTo 0) {
            val t = from + (to - from) * index / steps
            val point = pathPointInto(inn, t, pointE)
            into.lineTo(point.x, point.y)
        }
        into.close()
        return into
    }

    /** The ribbon's outer edge as a path, built once (its three points never move). */
    private fun polylineInto(into: Path, points: Array<PointF>): Path {
        into.reset()
        into.moveTo(points[0].x, points[0].y)
        into.lineTo(points[1].x, points[1].y)
        into.lineTo(points[2].x, points[2].y)
        return into
    }

    private fun lerpInto(from: PointF, to: PointF, t: Float, into: PointF): PointF {
        into.set(from.x + (to.x - from.x) * t, from.y + (to.y - from.y) * t)
        return into
    }

    // ------------------------------------------------------- live vehicle card

    /**
     * The centre card of the v7 concept: `GEAR / ZF 8HP` with the gear in large digits, then the
     * six slanted telemetry cards in two columns — no car picture (the user's 2026-12-04 choice of
     * v7 over v9).
     *
     * v5.5 (2026-12-04): the old header band — one `GEAR / ZF 8HP` line with the gear huge in the
     * middle of the card — is split into two small cards, [drawGearCard] on the left and
     * [drawTpmsCard] on the right, so the card can show the car's tires over the x-ray picture.
     */
    private fun drawVehicleCard(canvas: Canvas) {
        angledCard(canvas, GEAR_L, GEAR_T, GEAR_R, GEAR_B, 0x553B6BC4, 0xF0090D14.toInt())

        // The watermark sits inside the card's own shape, over the dark fill and under the text.
        centerStripe?.let { bitmap ->
            val skew = (GEAR_B - GEAR_T) * SKEW_RATIO
            val cardShape = Path().apply {
                moveTo(GEAR_L, GEAR_B)
                lineTo(GEAR_R, GEAR_B)
                lineTo(GEAR_R + skew, GEAR_T)
                lineTo(GEAR_L + skew, GEAR_T)
                close()
            }
            canvas.save()
            canvas.clipPath(cardShape)
            // v5.8 (2026-12-05): the user's *"v5.4에는 스트라이프가 카드 전체를 채웠는데 지금은 위가
            // 잘려 있다"*. v5.5 had clipped the watermark to the area under the two header cards
            // (`clipRect(GEAR_L, HEADER_B + 2, …)`), which left a bare strip behind `GEAR` and
            // `TPMS`. The card's own shape is the only clip again, so the stripes fill it edge to
            // edge and the two header cards simply sit on top of them.
            rect.set(GEAR_L, GEAR_T, GEAR_R + skew, GEAR_B)
            bitmapPaint.alpha = 210
            canvas.drawBitmap(bitmap, null, rect, bitmapPaint)
            bitmapPaint.alpha = 255
            canvas.restore()
        }

        drawGearCard(canvas)
        drawDoorCard(canvas)

        // v5.1 (2026-12-04): the six cells are laid out from the big box's own slanted edges rather
        // than a guessed 46 px. Each row takes the box's left/right x **at that row's own height**
        // (the box leans 0.1667 right per px, so a row higher up sits further right) and puts the
        // same margin on both sides; the two columns split the rest with one gap. The rows also stop
        // 20 px above the box's lower border — the bottom row used to sit 2 px from it
        // ("하단여백이 좀 좁아").
        val top = GEAR_B - (CELL_H * 3 + CELL_GAP_Y * 2) - 26f
        for ((index, cell) in cells.withIndex()) {
            val col = index % 2
            val row = index / 2
            val y = top + row * (CELL_H + CELL_GAP_Y)
            val x = columnX(y + CELL_H, col)
            drawTelemetry(canvas, x, y, x + CELL_W, y + CELL_H, cell)
        }
    }

    /**
     * The x of a card's leaned lower-left corner, for column [col] of the six cells.
     *
     * The big card's own edge climbs [SKEW_RATIO] right per px, and every cell keeps the same
     * [CELL_MARGIN] inside it — so one line answers for a cell row and for the header cards above
     * them alike. [bottomY] is the card's own lower edge, which is where its lean is measured.
     */
    internal fun columnX(bottomY: Float, col: Int): Float =
        GEAR_L + (GEAR_B - bottomY) * SKEW_RATIO + CELL_MARGIN + col * (CELL_W + CELL_GAP_X)

    /**
     * v5.5 — the left header card: `GEAR / ZF 8HP` and the engaged gear.
     *
     * It is the left cell column's own card, so its edges are the cells' edges ([columnX]); the
     * gear is the same Orbitron bold italic as before (DSEG7 has no `S` or `P`), only sized to the
     * smaller card, and the big `S5` that used to sit in the middle of the old band is gone with
     * the band.
     */
    private fun drawGearCard(canvas: Canvas) {
        val l = columnX(HEADER_B, 0)
        val r = l + CELL_W
        val t = HEADER_T
        val b = HEADER_B
        angledCard(canvas, l, t, r, b, 0x553B6BC4, 0xF00A1019.toInt())

        val cx = (l + r) / 2f
        text.typeface = orbitronBold
        text.textSize = 16f
        text.letterSpacing = 0.20f
        text.textSkewX = F1.SKEW
        text.color = MUTED
        F1.centeredText(canvas, text, "GEAR  /  ZF 8HP", cx, t + 30f)

        val gear = reading.gear
        text.typeface = orbitronBold
        text.textSize = if (gear != null) 92f else 56f
        text.letterSpacing = 0.02f
        text.textSkewX = F1.SKEW
        text.color = when {
            gear == null -> DIM
            gear.startsWith("S") -> 0xFFFF5A2A.toInt()
            gear == "R" -> 0xFFFFE600.toInt()
            gear == "N" || gear == "P" -> INK
            else -> ACCENT
        }
        F1.centeredText(canvas, text, gear ?: "--", cx, t + 118f)
    }

    /**
     * v5.5 — the right header card: the four tires over the x-ray F07.
     *
     * The picture is the transparent `bmw_tpms_xray` asset, fitted to the card's own height and
     * centred, with the four readouts in the free columns either side: `FR`/`FL` on the left (the
     * picture is drawn nose-left, so that is where the front wheels are), `RR`/`RL` on the right.
     * Each block keeps its own three lines — the corner, the pressure in bar, the air temperature —
     * and a hair-thin leader from the block to its wheel, so a number is never guessed at.
     *
     * A tire the car has not reported is `-- bar` in the dim grey of every other missing value; a
     * pressure outside the tire's real range is red, outside the normal 2.1~2.7 bar is amber.
     */
    private fun drawTpmsCard(canvas: Canvas) {
        val l = columnX(HEADER_B, 1)
        val r = l + CELL_W
        val t = HEADER_T
        val b = HEADER_B
        angledCard(canvas, l, t, r, b, 0x5537EB96, 0xF0081013.toInt())

        val headerY = t + 26f
        val headerX = l + (b - headerY) * SKEW_RATIO + 14f
        text.typeface = orbitronBold
        text.textSize = 15f
        text.letterSpacing = 0.16f
        text.textSkewX = F1.SKEW
        text.textAlign = Paint.Align.LEFT
        text.color = TPMS_GREEN
        canvas.drawText("TPMS", headerX, headerY, text)
        val titleWidth = text.measureText("TPMS")
        text.textSize = 10.5f
        text.letterSpacing = 0.10f
        text.color = MUTED
        canvas.drawText(" / TIRE PRESSURE", headerX + titleWidth, headerY, text)

        val imageTop = t + 36f
        val imageBottom = b - 12f
        val image = tpmsXray
        var imageLeft = 0f
        var imageRight = 0f
        if (image != null && image.height > 0) {
            val height = imageBottom - imageTop
            val width = height * image.width / image.height
            val cx = (l + r) / 2f + (b - (imageTop + imageBottom) / 2f) * SKEW_RATIO
            imageLeft = cx - width / 2f
            imageRight = cx + width / 2f
            bitmapPaint.alpha = 225
            bitmapPaint.colorFilter = null
            rect.set(imageLeft, imageTop, imageRight, imageBottom)
            canvas.drawBitmap(image, null, rect, bitmapPaint)
            drawWheelMask(canvas, wheelFr, reading.tpms.fr.bar)
            drawWheelMask(canvas, wheelFl, reading.tpms.fl.bar)
            drawWheelMask(canvas, wheelRr, reading.tpms.rr.bar)
            drawWheelMask(canvas, wheelRl, reading.tpms.rl.bar)
            bitmapPaint.colorFilter = null
            bitmapPaint.alpha = 255
        }

        // The readouts: two on each side, front pair left, rear pair right. The card leans, so
        // each row's padding is taken at that row's own height — the same trick the six cells use.
        val topLabel = t + 46f
        val bottomLabel = t + 112f
        fun edgeX(baseline: Float, left: Boolean): Float {
            // Left column's widest/lowest edge is at baseline+39; right column's top edge is at baseline.
            val refY = if (left) baseline else baseline + 24f
            val lean = (b - refY) * SKEW_RATIO
            return if (left) l + lean + 16f else r + lean - 16f
        }
        tireBlock(canvas, reading.tpms.fr, "FR", true, edgeX(topLabel, true), topLabel, 0)
        tireBlock(canvas, reading.tpms.fl, "FL", true, edgeX(bottomLabel, true), bottomLabel, 1)
        tireBlock(canvas, reading.tpms.rr, "RR", false, edgeX(topLabel, false), topLabel, 2)
        tireBlock(canvas, reading.tpms.rl, "RL", false, edgeX(bottomLabel, false), bottomLabel, 3)

        stroke.strokeWidth = 1f
    }

    /** Tints the actual wheel bitmap mask to match its BMW TPMS status (green/amber/red, dim if unknown). */
    private fun drawWheelMask(canvas: Canvas, wheel: Bitmap?, bar: Float?) {
        if (wheel == null || bar == null) return
        bitmapPaint.colorFilter = when {
            bar < TIRE_DANGER_LOW || bar > TIRE_DANGER_HIGH -> wheelRedFilter
            bar < TIRE_NORMAL_LOW || bar > TIRE_NORMAL_HIGH -> wheelAmberFilter
            else -> wheelGreenFilter
        }
        bitmapPaint.alpha = 255
        canvas.drawBitmap(wheel, null, rect, bitmapPaint)
    }

    /** One wheel's three lines, starting at [x] on the left or ending there on the right. */
    private fun tireBlock(
        canvas: Canvas,
        tire: TireReading,
        name: String,
        left: Boolean,
        x: Float,
        labelBaseline: Float,
        slot: Int
    ) {
        val align = if (left) Paint.Align.LEFT else Paint.Align.RIGHT
        text.typeface = orbitronBold
        text.textSize = 12f
        text.letterSpacing = 0.18f
        text.textSkewX = F1.SKEW
        text.textAlign = align
        text.color = MUTED
        canvas.drawText(name, x, labelBaseline, text)

        val bar = tire.bar
        // v5.15 — the number and its °C are made once per reading ([refreshText]).
        val value = tirePsi[slot]
        val valueBaseline = labelBaseline + 24f
        text.textSize = 22f
        text.letterSpacing = 0f
        text.color = tireColor(bar)
        val valueWidth = text.measureText(value)
        text.textSize = 10f
        val unitWidth = text.measureText("psi")
        // The number and its unit are one block, so the unit always follows the number outwards
        // from the card's edge — `36 psi`, never `psi 36`.
        val block = valueWidth + 3f + unitWidth
        val startX = if (left) x else x - block
        text.textSize = 22f
        text.color = tireColor(bar)
        text.textAlign = Paint.Align.LEFT
        canvas.drawText(value, startX, valueBaseline, text)
        text.textSize = 10f
        text.color = MUTED
        canvas.drawText("psi", startX + valueWidth + 3f, valueBaseline - 1f, text)

        text.textAlign = align
        text.textSize = 10f
        text.color = if (tire.celsius != null) 0xFF8FA0AE.toInt() else DIM
        canvas.drawText(tireTemp[slot], if (left) x else x, valueBaseline + 15f, text)
        text.textAlign = Paint.Align.LEFT
    }

    /**
     * v5.39 — the right header card: the car's six openings, seen from above.
     *
     * v5.39 marked them as dots on the 20° x-ray picture and wrote `열림` / `닫힘` beside each one;
     * the driver's answer said the dots should be the doors themselves, and then, seeing the
     * picture, *"저런 화면이면 굳이 글자를 안 넣어도 될 것 같은데"*. A dot says a door is open — a
     * door shows it. So the card draws the car the way BMW's own door warning does: a top-down
     * sedan, nose to the right, with each opening's own edge of the body lit in its state and an
     * open one drawn swung out of the car in orange. v5.39b took his second answer too: the six
     * names (`FL`, `FR`, `RL`, `RR`, `HOOD`, `TRUNK`) and their ticks are gone, the picture grew to
     * the card's full height, and what a driver reads is the header's `DOORS / DOOR STATUS` and
     * `2곳 열림` against the car that is plainly missing a door.
     *
     * The car is a render, not a shape. [doorCar] is the closed body and each of the six overlays
     * is the same car with that one opening swung out, all from one camera, so a state the car
     * reports is a picture the driver recognises as their own car seen from above.
     */
    private fun drawDoorCard(canvas: Canvas) {
        val l = columnX(HEADER_B, 1)
        val r = l + CELL_W
        val t = HEADER_T
        val b = HEADER_B
        val open = doors.openCount
        angledCard(
            canvas, l, t, r, b,
            if (open > 0) 0x99FF9500.toInt() else 0x5537EB96,
            0xF0081013.toInt()
        )

        val headerY = t + 24f
        val headerX = l + (b - headerY) * SKEW_RATIO + 14f
        text.typeface = orbitronBold
        text.textSize = 14f
        text.letterSpacing = 0.16f
        text.textSkewX = F1.SKEW
        text.textAlign = Paint.Align.LEFT
        text.color = if (open > 0) DOOR_OPEN else TPMS_GREEN
        // v5.39b — ` / DOOR STATUS` is gone with the six names. At the card's full height an open
        // front door swings up across that corner in the all-open state, so the subtitle would be
        // read through an orange door panel; `DOORS` and `2곳 열림` say the same and stay clear.
        canvas.drawText("DOORS", headerX, headerY, text)

        val summaryX = r + (b - headerY) * SKEW_RATIO - 14f
        text.textAlign = Paint.Align.RIGHT
        text.textSize = 12f
        text.letterSpacing = 0.02f
        text.color = when {
            !doors.known -> DIM
            open > 0 -> DOOR_OPEN
            else -> TPMS_GREEN
        }
        canvas.drawText(
            when {
                !doors.known -> "--"
                open == 0 -> "모두 닫힘"
                else -> "${open}곳 열림"
            },
            summaryX, headerY, text
        )
        text.textAlign = Paint.Align.LEFT

        // v5.39b — no names on the car: the picture itself says which opening is open (its own
        // panel swung out in orange) and the header says it in words, so the card is the car and
        // the summary, nothing else. The picture is centred on the card's own middle.
        val cy = (t + b) / 2f
        val cx = (l + r) / 2f + (b - cy) * SKEW_RATIO
        drawDoorPicture(canvas, cx, cy)
    }

    /**
     * The car, and whichever of its six openings are open over it.
     *
     * All seven renders share one camera and one frame, so every overlay's own pixel grid is the
     * closed body's: each is drawn into the same rectangle, in order, and lands where it was
     * rendered. Nothing is rotated, scaled or placed by a number here — the door that swings in
     * the picture is the door the car reports.
     */
    private fun drawDoorPicture(canvas: Canvas, cx: Float, cy: Float) {
        val base = doorCar ?: return
        val left = cx - PIC_W / 2f
        val top = cy - PIC_H / 2f
        // A studio floor: a faint cool pool under the body, so the dark paint has something to sit
        // on and the card does not read as a hole with a car floating in it.
        canvas.save()
        canvas.translate(cx, cy)
        rect.set(-PIC_W * 0.58f, -PIC_H * 0.34f, PIC_W * 0.58f, PIC_H * 0.34f)
        fill.shader = doorFloor
        canvas.drawOval(rect, fill)
        fill.shader = null
        canvas.restore()

        rect.set(left, top, left + PIC_W, top + PIC_H)
        bitmapPaint.alpha = 255
        canvas.drawBitmap(base, null, rect, bitmapPaint)
        if (!doors.known && doors.openCount == 0) return
        if (doors.fl == true) overlay(canvas, doorFl)
        if (doors.fr == true) overlay(canvas, doorFr)
        if (doors.rl == true) overlay(canvas, doorRl)
        if (doors.rr == true) overlay(canvas, doorRr)
        if (doors.trunk == true) overlay(canvas, doorTrunk)
        if (doors.hood == true) overlay(canvas, doorHood)
    }

    /** The faint pool of light the car stands on, built once. */
    private val doorFloor: android.graphics.Shader by lazy {
        android.graphics.RadialGradient(
            0f, 0f, PIC_W * 0.58f,
            intArrayOf(0x4A5FC3E0.toInt(), 0x1C306C86, 0x00000000),
            floatArrayOf(0f, 0.52f, 1f),
            android.graphics.Shader.TileMode.CLAMP
        )
    }

    /** One opening's own render, laid on the closed body in the same rectangle. */
    private fun overlay(canvas: Canvas, panel: Bitmap?) {
        if (panel == null) return
        bitmapPaint.alpha = 255
        canvas.drawBitmap(panel, null, rect, bitmapPaint)
    }

    /** A tire's own colour: dim when unknown, red outside a tire, amber outside the normal band. */
    private fun tireColor(bar: Float?): Int = when {
        bar == null -> DIM
        bar < TIRE_DANGER_LOW || bar > TIRE_DANGER_HIGH -> TPMS_RED
        bar < TIRE_NORMAL_LOW || bar > TIRE_NORMAL_HIGH -> TPMS_AMBER
        else -> TPMS_GREEN
    }

    /** One telemetry cell: label, value and an eleven-segment bar on the right. */
    private fun drawTelemetry(canvas: Canvas, l: Float, t: Float, r: Float, b: Float, cell: Cell) {
        val skew = (b - t) * SKEW_RATIO
        shape.reset()
        shape.moveTo(l, b)
        shape.lineTo(r, b)
        shape.lineTo(r + skew, t)
        shape.lineTo(l + skew, t)
        shape.close()
        fill.shader = null
        fill.color = CELL_FILL
        canvas.drawPath(shape, fill)
        stroke.color = 0x1FFFFFFF
        stroke.strokeWidth = 1.2f
        canvas.drawPath(shape, stroke)

        text.typeface = orbitronBold
        text.textSize = 15f
        text.letterSpacing = 0.14f
        text.textSkewX = F1.SKEW
        text.textAlign = Paint.Align.LEFT
        text.color = MUTED
        canvas.drawText(cell.label, l + 22f, t + 30f, text)

        val shown = cell.value
        // A reading is a number with its unit (`92°C`, `REGEN 22g`, `14.2 V`). DSEG7 cannot draw
        // `°`, `V` or `g` and its `.` has no advance, so the cell is Orbitron and fitted to the
        // room left of its bar instead (the user's 2026-12-04 report).
        var size = 32f
        text.typeface = orbitronBold
        text.textSize = size
        text.letterSpacing = 0f
        val room = r - 190f - (l + 22f) - 12f
        while (size > 18f && text.measureText(shown ?: "--") > room) {
            size -= 1f
            text.textSize = size
        }
        text.textSkewX = F1.SKEW
        text.textAlign = Paint.Align.LEFT
        text.color = if (shown != null) cell.color else DIM
        canvas.drawText(shown ?: "--", l + 22f, t + 70f, text)

        drawSegments(canvas, r - 190f, t + 46f, 160f, 24f, 11, cell.ratio, cell.color)
    }

    /** The eleven-segment bar of a telemetry cell. */
    private fun drawSegments(
        canvas: Canvas,
        left: Float,
        top: Float,
        width: Float,
        height: Float,
        segments: Int,
        ratio: Float,
        color: Int
    ) {
        val pitch = width / segments
        val segW = pitch * 0.72f
        val shift = height * SLANT
        val lit = (ratio * segments).roundToInt().coerceIn(0, segments)
        fill.shader = null
        for (index in 0 until segments) {
            val x = left + index * pitch
            shape.reset()
            shape.moveTo(x, top + height)
            shape.lineTo(x + segW, top + height)
            shape.lineTo(x + segW + shift, top)
            shape.lineTo(x + shift, top)
            shape.close()
            fill.color = if (index < lit) color else SEGMENT_OFF
            canvas.drawPath(shape, fill)
        }
    }

    // ------------------------------------------------------------------ cards

    /** The left card: the estimate, shown as TORQUE (Nm) and POWER (HP). */
    private fun drawDisplaysCard(canvas: Canvas) {
        angledCard(
            canvas, TORQUE_L, TORQUE_T, TORQUE_R, TORQUE_B, 0x553B6BC4, 0xF00A0E15.toInt()
        )
        label(
            canvas,
            if (reading.torqueNm != null) "SPORT DISPLAYS (DDE)" else "SPORT DISPLAYS (EST.)",
            TORQUE_L + 26f,
            TORQUE_T + 32f
        )
        label(canvas, "TORQUE", TORQUE_L + 26f, TORQUE_T + 58f)
        label(canvas, "POWER", TORQUE_L + 196f, TORQUE_T + 58f)

        val torque = torqueText
        val power = powerText
        // The estimates are plain numbers with a unit: Orbitron, never the segment face.
        text.typeface = orbitronBold
        text.textSize = if (torque != null) 38f else 28f
        text.textSkewX = F1.SKEW
        text.letterSpacing = 0f
        text.textAlign = Paint.Align.LEFT
        text.color = if (torque != null) INK else DIM
        canvas.drawText(torque ?: "--", TORQUE_L + 26f, TORQUE_T + 100f, text)
        val torqueWidth = text.measureText(torque ?: "--")
        text.typeface = orbitronBold
        text.textSize = 16f
        text.textSkewX = F1.SKEW
        text.color = MUTED
        canvas.drawText(" Nm", TORQUE_L + 28f + torqueWidth, TORQUE_T + 98f, text)

        text.typeface = orbitronBold
        text.textSize = if (power != null) 38f else 28f
        text.textSkewX = F1.SKEW
        text.color = if (power != null) ACCENT else DIM
        canvas.drawText(power ?: "--", TORQUE_L + 196f, TORQUE_T + 100f, text)
        val powerWidth = text.measureText(power ?: "--")
        text.typeface = orbitronBold
        text.textSize = 16f
        text.textSkewX = F1.SKEW
        text.color = MUTED
        canvas.drawText(" HP", TORQUE_L + 198f + powerWidth, TORQUE_T + 98f, text)
    }

    private fun drawEconomyCard(canvas: Canvas) {
        angledCard(canvas, ECON_L, ECON_T, ECON_R, ECON_B, 0x55FF2D2D, 0xF00A0E15.toInt())
        // v5.4: the card is 252 px wide now instead of 412, so its two columns and their numbers
        // are sized to it — the figures stay the card's own, only a step smaller than the left one.
        label(canvas, "BOOST", ECON_L + 18f, ECON_T + 34f)
        label(canvas, "ECONOMY", ECON_L + 120f, ECON_T + 34f)

        val boost = boostText
        val econ = econText
        value(
            canvas, boost, " bar", ECON_L + 18f, ECON_T + 84f, 0xFF6FE8FF.toInt(),
            size = 32f, unitSize = 13f
        )
        value(
            canvas, econ, " km/L", ECON_L + 120f, ECON_T + 84f, 0xFF6BE36B.toInt(),
            size = 32f, unitSize = 13f
        )
    }

    private fun drawMediaBar(canvas: Canvas) {
        angledCard(canvas, MEDIA_L, MEDIA_T, MEDIA_R, MEDIA_B, 0x1FFFFFFF, 0xF00A0D13.toInt())

        val snapshot = nowPlaying
        val hasSession = snapshot?.hasSession == true
        // v5.15 — joined once in [setNowPlaying]; only the card's own conditions are read here.
        val song = songLine
        text.typeface = orbitronBold
        text.textSize = 21f
        text.letterSpacing = 0.04f
        text.textSkewX = F1.SKEW
        text.textAlign = Paint.Align.LEFT
        text.color = if (hasSession) INK else MUTED
        val metrics = text.fontMetrics
        canvas.drawText(
            song, MEDIA_L + 30f,
            (MEDIA_T + MEDIA_B) / 2f - (metrics.ascent + metrics.descent) / 2f,
            text
        )

        if (hasSession) {
            val pillX = MEDIA_R - 46f
            val pillY = (MEDIA_T + MEDIA_B) / 2f
            // The pill is a button: a tap there plays or pauses the session the card shows.
            mediaToggleRect.set(pillX - 26f, pillY - 26f, pillX + 26f, pillY + 26f)
            fill.shader = null
            fill.color = 0x1FFFFFFF
            canvas.drawCircle(pillX, pillY, 18f, fill)
            fill.color = 0xFFE8EEF5.toInt()
            if (snapshot?.playing == true) {
                canvas.drawRect(pillX - 6f, pillY - 8f, pillX - 1f, pillY + 8f, fill)
                canvas.drawRect(pillX + 2f, pillY - 8f, pillX + 7f, pillY + 8f, fill)
            } else {
                shape.reset()
                shape.moveTo(pillX - 5f, pillY - 8f)
                shape.lineTo(pillX + 8f, pillY)
                shape.lineTo(pillX - 5f, pillY + 8f)
                shape.close()
                canvas.drawPath(shape, fill)
            }
        }

        val shortcuts = SHORTCUT_CHIPS
        var x = 1930f
        text.typeface = orbitronBold
        text.textSize = 17f
        text.letterSpacing = 0.08f
        text.textSkewX = F1.SKEW
        for ((shortcut, chip) in shortcuts) {
            val width = text.measureText(chip) + 44f
            angledCard(canvas, x, MEDIA_T + 8f, x + width, MEDIA_B - 8f, 0x33FFFFFF, 0x00000000)
            text.textAlign = Paint.Align.LEFT
            text.color = 0xFFD6DEE8.toInt()
            F1.centeredText(canvas, text, chip, x + width / 2f, (MEDIA_T + MEDIA_B) / 2f)
            shortcutRects.getOrPut(shortcut) { RectF() }
                .set(x, MEDIA_T + 8f, x + width, MEDIA_B - 8f)
            x += width + 14f
        }
    }

    // -------------------------------------------------------------- estimates

    /**
     * Torque and power, from the revs: the 530d's curve (560 Nm from 1,500 to 3,000 rpm, 258 hp
     * at 4,000), read as an estimate because the launcher has no dyno. Power is the physical
     * `Nm × rpm / 7127`, so the two always agree with each other.
     */
    private fun torqueAndPower(reading: HudReading): Pair<String?, String?> {
        val rpm = reading.rpm
        // v5.3: when the DDE reports its own torque (`22 4500`), the card shows that number and
        // the power that follows from it; the curve below is only the fallback.
        val measured = reading.torqueNm
        if (measured != null) {
            val hp = if (rpm != null) (measured * rpm / 7127f).roundToInt() else null
            return "$measured" to hp?.toString()
        }
        val sweptRpm = rpm ?: return null to null
        val nm = when {
            sweptRpm < 700 -> 0f
            sweptRpm < 1500 -> 560f * (sweptRpm - 700) / 800f
            sweptRpm <= 3000 -> 560f
            else -> (560f - (sweptRpm - 3000) * 0.09f).coerceAtLeast(180f)
        }
        val sweptNm = nm.roundToInt()
        val hp = (sweptNm * sweptRpm / 7127f).roundToInt()
        return "$sweptNm" to "$hp"
    }

    // ------------------------------------------------------------------ pieces

    private fun angledCard(
        canvas: Canvas,
        l: Float,
        t: Float,
        r: Float,
        b: Float,
        edge: Int,
        fillColor: Int
    ) {
        val skew = (b - t) * SKEW_RATIO
        shape.reset()
        shape.moveTo(l, b)
        shape.lineTo(r, b)
        shape.lineTo(r + skew, t)
        shape.lineTo(l + skew, t)
        shape.close()
        fill.shader = null
        if (fillColor != 0) {
            fill.color = fillColor
            canvas.drawPath(shape, fill)
        }
        stroke.color = edge
        stroke.strokeWidth = 1.4f
        canvas.drawPath(shape, stroke)
    }

    private fun label(canvas: Canvas, value: String, x: Float, y: Float) {
        text.typeface = orbitronBold
        text.textSize = 15f
        text.letterSpacing = 0.14f
        text.textSkewX = F1.SKEW
        text.textAlign = Paint.Align.LEFT
        text.color = MUTED
        canvas.drawText(value, x, y, text)
    }

    /** A card's number with its unit — `1.2 bar`, `14.8 km/L` — both in the M face, no segments. */
    private fun value(
        canvas: Canvas,
        shown: String?,
        unit: String,
        x: Float,
        baseline: Float,
        color: Int,
        size: Float = 38f,
        unitSize: Float = 17f
    ) {
        text.typeface = orbitronBold
        text.textSize = if (shown != null) size else size * 0.74f
        text.textSkewX = F1.SKEW
        text.letterSpacing = 0f
        text.textAlign = Paint.Align.LEFT
        text.color = if (shown != null) color else DIM
        canvas.drawText(shown ?: "--", x, baseline, text)
        val width = text.measureText(shown ?: "--")
        text.typeface = orbitronBold
        text.textSize = unitSize
        text.textSkewX = F1.SKEW
        text.color = MUTED
        canvas.drawText(unit, x + width + 4f, baseline - 2f, text)
    }

    private fun unit(from: PointF, to: PointF): PointF {
        val length = hypot(to.x - from.x, to.y - from.y)
        if (length < 0.0001f) return PointF(0f, 1f)
        return PointF((to.x - from.x) / length, (to.y - from.y) / length)
    }

    /** The unit normal of [dir] at [point], flipped to point towards [inside]. */
    private fun inwardNormal(dir: PointF, point: PointF, inside: PointF): PointF {
        var nx = -dir.y
        var ny = dir.x
        if ((inside.x - point.x) * nx + (inside.y - point.y) * ny < 0f) {
            nx = -nx
            ny = -ny
        }
        return PointF(nx, ny)
    }

    private fun gradientAt(colors: IntArray, t: Float): Int {
        if (colors.size == 1) return colors[0]
        val clamped = t.coerceIn(0f, 1f) * (colors.size - 1)
        val index = clamped.toInt().coerceAtMost(colors.size - 2)
        return F1.blend(colors[index], colors[index + 1], clamped - index)
    }

    private class Cell(val label: String, val value: String?, val ratio: Float, val color: Int)

    // ------------------------------------------------------------------- touch

    /**
     * v5.3 — the media bar's pill and its three shortcuts answer a tap.
     *
     * Until v5.2 this returned `true` and did nothing: the chips were drawn but never wired, which
     * is the user's "홈 스플릿 네이버맵 이거 버튼 안되고". The tap is converted back out of the design
     * transform ([offX], [offY], [scale]) and tested against the same rectangles the last frame drew
     * ([shortcutRects], [mediaToggleRect]). The rail is a child view, so its own touches arrive at
     * `ModeRail` first and never reach here.
     */
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked != MotionEvent.ACTION_UP) return true
        if (scale <= 0f) return true
        val x = (event.x - offX) / scale
        val y = (event.y - offY) / scale
        for ((shortcut, rect) in shortcutRects) {
            if (rect.contains(x, y)) {
                onShortcut?.invoke(shortcut)
                return true
            }
        }
        if (mediaToggleRect.contains(x, y)) {
            onMediaToggle?.invoke()
            return true
        }
        return true
    }

    // ------------------------------------------------------------------ colour

    private val BG = 0xFF05070A.toInt()
    private val INK = 0xFFE8EEF5.toInt()
    private val MUTED = 0xFF8A93A0.toInt()
    private val DIM = 0xFF5C646E.toInt()
    private val ACCENT = 0xFF2ED9FF.toInt()
    private val CELL_FILL = 0xF0121620.toInt()
    private val SEGMENT_OFF = 0xFF23262E.toInt()
    private val RIBBON_DARK = 0xFF141922.toInt()
    private val SPEED_INK = 0xFFFFD24A.toInt()

    private val VALUE_COOLANT = 0xFF3FD9F0.toInt()
    private val VALUE_OIL = 0xFFFFB347.toInt()
    private val VALUE_ATF = 0xFF5AA8FF.toInt()
    private val VALUE_DPF = 0xFFFF8A1F.toInt()
    private val VALUE_FUEL = 0xFF6BE36B.toInt()
    private val VALUE_NEUTRAL = 0xFFE8EEF5.toInt()

    /** v5.5 — the TPMS card's own three colours (the user's spec, 2026-12-04). */
    private val TPMS_GREEN = 0xFF37EB96.toInt()

    /** v5.39 — an opening that is open, on the door card: the driver's own `오렌지색`. */
    private val DOOR_OPEN = 0xFFFF9500.toInt()
    private val TPMS_AMBER = 0xFFFFB932.toInt()
    private val TPMS_RED = 0xFFFF3B4E.toInt()

    /** BMW F07 normal tire pressure band (bar): ~30–42 psi — green. */
    private val TIRE_NORMAL_LOW = 2.1f
    private val TIRE_NORMAL_HIGH = 2.9f

    /** Below 1.8 bar (26 psi, puncture/flat) or above 3.2 bar (46 psi) — red danger. */
    private val TIRE_DANGER_LOW = 1.8f
    private val TIRE_DANGER_HIGH = 3.2f
}

/**
 * v5.12 (2026-12-06) — one needle's motion: a critically damped second-order spring.
 *
 * The user's report was *"바늘이 툭툭 계단처럼 오르내린다"*: the first-order ease of v5.8~v5.11 was
 * fast at the start and then flat until the next reading, and the v5.10 forecast pulled the needle
 * back after its window — a step up and a step down, twice a second. A spring has no such shape:
 * from rest it accelerates into one S-curve, never passes the value it is going to, and keeps
 * moving until it is there. Because position **and** velocity are carried between frames, a reading
 * that arrives mid-motion changes only the target — the needle continues, it does not restart.
 *
 * [step] uses the closed-form solution of a critically damped spring rather than an Euler
 * integration, so a long frame (a dropped 60 fps tick) cannot make it overshoot or ring, and the
 * result is identical for one 33 ms step and two 16 ms ones.
 */
internal class NeedleSpring {

    /** Where the needle is now, in the gauge's own units (km/h, rpm). */
    var position = 0f

    /** How fast it is moving, in units per second. */
    var velocity = 0f

    /** Puts the needle on [to] and stops it — a first reading, or a gauge being taken away. */
    fun reset(to: Float) {
        position = to
        velocity = 0f
    }

    /**
     * Advances one frame of [dt] seconds toward [target] with stiffness [omega] (rad/s).
     *
     * `smoothTime` is `2 / omega`; a critically damped spring covers ~95 % of a step in `3 ×`
     * smoothTime, which is what [SportClusterView.needleOmega] fits to the adapter's interval. The
     * position is held inside `0..max`, and once it is within half a unit of the target and barely
     * moving it clamps onto it, so the 60 fps clock can stop instead of chasing the last 0.01.
     */
    fun step(target: Float, dt: Float, omega: Float, max: Float = Float.MAX_VALUE) {
        if (dt <= 0f || omega <= 0f) return
        val offset = position - target
        val slope = velocity + omega * offset
        val decay = kotlin.math.exp((-omega * dt).toDouble()).toFloat()
        position = (target + (offset + slope * dt) * decay).coerceIn(0f, max)
        velocity = (slope - omega * (offset + slope * dt)) * decay
        if (kotlin.math.abs(target - position) <= SNAP_UNITS &&
            kotlin.math.abs(velocity) <= SNAP_RATE
        ) {
            position = target.coerceIn(0f, max)
            velocity = 0f
        }
    }

    companion object {
        /** How close the needle has to be to the target to be put down on it. */
        internal const val SNAP_UNITS = 0.5f

        /** ...and how slow, so a needle still moving through that band is not stopped short. */
        internal const val SNAP_RATE = 20f
    }
}

/**
 * v5.39 — the car's six openings, as the M View's door card shows them.
 *
 * `true` is open, `false` is shut, `null` is "the 올인원 has not said" (it reports an empty array
 * while it is away, and a car that answers with a shorter array leaves the rest unknown rather
 * than guessing). The order of [states] is the one the card draws in:
 * front-left, front-right, rear-left, rear-right, bonnet, tailgate.
 */
data class Doors(
    val fl: Boolean? = null,
    val fr: Boolean? = null,
    val rl: Boolean? = null,
    val rr: Boolean? = null,
    val trunk: Boolean? = null,
    val hood: Boolean? = null
) {
    val states: List<Boolean?> get() = listOf(fl, fr, rl, rr, trunk, hood)
    val known: Boolean get() = states.any { it != null }
    val openCount: Int get() = states.count { it == true }
    val anyOpen: Boolean get() = openCount > 0
}
