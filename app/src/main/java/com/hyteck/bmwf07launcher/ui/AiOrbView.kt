package com.hyteck.bmwf07launcher.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/**
 * v5.27 (2026-12-08) — the "비엠아" AI orb, 1단계: the neon-hologram look and its three states.
 *
 * The user approved the holo style in the 셋톡 room on 2026-12-08 and asked for it as a step of its
 * own: the orb animates and a tap walks it through `IDLE → THINKING → SPEAKING → IDLE`, so the car
 * can show whether the motion is smooth before any microphone, Gemini call or TTS is attached
 * (those are v5.28 … v5.30 in `downloads/BMW-MN-Launcher_AI_설계안.md`).
 *
 * ### Why it is a view of its own
 *
 * The home canvas ([IdriveHomeView]) is cards, a scrim, a live map and a rail; repainting all of
 * it every frame is the GPU cost v5.14 was spent on removing. This view is 168 design px square —
 * the orb's 58 px radius plus its glow — and it is the only thing that invalidates itself. It is
 * placed in the map's bottom-right corner by [IdriveHomeView.onLayout].
 *
 * ### Nothing is allocated per frame
 *
 * The background glow and the core are **baked radial bitmaps** built once; the rings, the radar
 * wedge, the dashes and the voice bars are `drawArc` / `drawCircle` / `drawLine` on three reused
 * paints. No `BlurMaskFilter` and no `RenderEffect` is ever touched while drawing (the v5.14 rule).
 *
 * ### No words
 *
 * There is no Korean text in the orb, by the user's instruction: a state is told by light, shape
 * and motion alone. IDLE breathes, THINKING sweeps a radar, SPEAKING throws a ring of voice bars.
 *
 * ### v5.31 — the aura
 *
 * The driver's approved style sheet is `downloads/BMW-MN-Launcher_AI_Aura_Clean.gif`: a clean ring
 * at rest, and while the orb works, a wide soft aura behind it that brightens and dims as slowly as
 * breathing. Two of his sentences are the specification — *"반짝이는 빼자"* (no sparkles, no stars,
 * no glitter) and *"평상시에는 그냥 가만히 있다가 동작할 때만 … 서서히 뒤에 아우라가 살짝 천천히
 * 깜빡깜빡이는"* (still at rest; only while working, a slow blink behind it).
 *
 *  - **IDLE** — no aura at all and no blink: one still halo at `0.14` alpha, the rim, the core and
 *    the slow 20 s arc. The halo may vary by 4 %, no more.
 *  - **LISTENING / THINKING / SPEAKING** — the halo is replaced by three layers: the baked base
 *    glow, a far aura that reaches the edge of the box, and a near aura that clings to the ring,
 *    plus a soft bloom on the rim itself. Their alpha follows one slow breath, 0.38 Hz (a 2.6 s
 *    period), `0.25 + 0.75 · pulse^1.35`, so the light is off most of the cycle and swells gently
 *    rather than pulsing at the frame rate.
 *
 * The four state drawings below are untouched: a listening orb still walks its rings inward, a
 * thinking one still sweeps its radar, a speaking one still throws its bars outward.
 *
 * ### Nothing new is drawn per frame
 *
 * The two aura layers are radial gradients baked into bitmaps once (like [glow]); a frame only
 * sets an alpha, a rectangle and a few stroke colours on the paints it already had. No
 * `BlurMaskFilter`, no `RenderEffect`, no allocation — the v5.14 rule still holds.
 */
class AiOrbView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    enum class State { IDLE, LISTENING, THINKING, SPEAKING }

    var state: State = State.IDLE
        set(value) {
            if (field == value) return
            field = value
            startedAt = SystemClock.elapsedRealtime()
            invalidate()
        }

    /**
     * v5.29 — the microphone's own level, 0..1, written by [com.hyteck.bmwf07launcher.ai.AiRecorder]'s
     * thread while the orb listens. It is `@Volatile` and clamped on the way in: a reading that
     * arrives a frame late is a frame late, and one that arrives during another state is ignored.
     */
    @Volatile
    var level: Float = 0f
        set(value) {
            field = value.coerceIn(0f, 1f)
        }

    /**
     * v5.29 — a tap that means "call the AI", when the launcher has a microphone behind it.
     *
     * Set, the orb reports the tap instead of walking its own three states: the real turn decides
     * the state (LISTENING → THINKING → SPEAKING → IDLE) and a tap during a turn must not push the
     * orb on by itself. Left null (the preview and the v5.27 hand test) the tap cycles as before.
     */
    var onTap: (() -> Unit)? = null

    /** Told after a tap (or [cycle]) changed the state, for the caller's log. */
    var onStateChanged: ((State) -> Unit)? = null

    /** The clock every animation is a function of — never the frame's delta. */
    private var startedAt = SystemClock.elapsedRealtime()

    private var running = false

    /** Design space of this view: 168 × 168 with the orb's centre at (84, 84). */
    private val cx = SIZE / 2f
    private val cy = SIZE / 2f
    private val radius = 58f

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)

    /** The soft halo around the orb, built once (white light, tinted at draw time). */
    private val glow: Bitmap = buildGlow()

    /** v5.31 — the wide aura: light that reaches the edge of the box, brightest at the ring. */
    private val auraFar: Bitmap = buildAura(far = true)

    /** v5.31 — the near aura: the light that clings to the rim. */
    private val auraNear: Bitmap = buildAura(far = false)

    /** The core's light, built once: bright at the centre, out by its rim. */
    private val core: Bitmap = buildCore()

    /** The disc's own glass: dark at the rim, a little lighter in the middle. */
    private val glass: Bitmap = buildGlass()

    private val box = RectF()
    private val disc = RectF(cx - radius, cy - radius, cx + radius, cy + radius)

    private val frameTick = object : Runnable {
        override fun run() {
            if (!running) return
            invalidate()
            postDelayed(this, if (state == State.IDLE) 33L else 16L)
        }
    }

    init {
        isClickable = true
        isFocusable = false
        contentDescription = "비엠아 AI"
        // v5.28 (2026-12-08) — the listener only advances the state. It must never call
        // `performClick()` back: a finger already arrives *through* `performClick()`, whose base
        // implementation runs this listener, so `onClick → cycle → performClick → onClick` recursed
        // until the stack ran out. That `StackOverflowError` is the "런처 중지됨" of v5.27
        // (*"Ai 불러도 대답없고 런처 중지됨"*, `bmw_launcher_crash.txt` 2026-12-08 19:2x).
        //
        // v5.29: with [onTap] set, a tap is the AI's entry and the turn itself moves the state.
        setOnClickListener {
            val tap = onTap
            if (tap != null) tap() else advance()
        }
    }

    /** A tap on the orb: IDLE → THINKING → SPEAKING → IDLE (v5.27's hand test). */
    fun cycle() {
        performClick()
    }

    /**
     * One step of the tap cycle. Called from the click listener (a finger) and from [cycle] (a
     * programmatic tap, through the same `performClick()`), never back into either.
     */
    private fun advance() {
        state = when (state) {
            State.IDLE -> State.THINKING
            State.LISTENING -> State.THINKING
            State.THINKING -> State.SPEAKING
            State.SPEAKING -> State.IDLE
        }
        onStateChanged?.invoke(state)
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    // ------------------------------------------------------------------ lifecycle

    private fun start() {
        if (running) return
        running = true
        removeCallbacks(frameTick)
        postDelayed(frameTick, 16L)
    }

    private fun stop() {
        running = false
        removeCallbacks(frameTick)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (visibility == VISIBLE) start()
    }

    override fun onDetachedFromWindow() {
        stop()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (changedView !== this) return
        if (visibility == VISIBLE && isAttachedToWindow) start() else stop()
    }

    // ------------------------------------------------------------------- drawing

    override fun onDraw(canvas: Canvas) {
        if (width < 8 || height < 8) return
        try {
            drawFrame(canvas)
        } catch (t: Throwable) {
            // v5.28 — this view repaints up to 60 times a second on the one thread that ends the
            // process if it throws, and v5.27's first crash shows how easily a tap path can reach
            // it. A frame that fails is dropped, the ticker stops, and one line says why.
            failDraw(t)
        }
    }

    private fun drawFrame(canvas: Canvas) {
        canvas.save()
        canvas.scale(width / SIZE, height / SIZE)

        val t = ((SystemClock.elapsedRealtime() - startedAt) / 1000f).coerceAtLeast(0f)
        val breath = 0.55f + 0.45f * (0.5f + 0.5f * sin(2f * PI.toFloat() * 0.55f * t))

        // 1. the light behind the orb
        //    v5.31 — at rest it is one still halo (0.14, ±4 %); while the orb works the aura takes
        //    its place and the breath is the slow one from the approved GIF.
        if (state == State.IDLE) {
            bitmapPaint.alpha = (IDLE_HALO * (0.96f + 0.04f * breath) * 255f).toInt().coerceIn(0, 255)
            box.set(0f, 0f, SIZE, SIZE)
            canvas.drawBitmap(glow, null, box, bitmapPaint)
            bitmapPaint.alpha = 255
        } else {
            drawAura(canvas, t, auraRingRadius())
        }

        // 2. the glass disc
        canvas.drawBitmap(glass, null, disc, bitmapPaint)
        scanlines(canvas)

        when (state) {
            State.IDLE -> drawIdle(canvas, t, breath)
            State.LISTENING -> drawListening(canvas, t, breath)
            State.THINKING -> drawThinking(canvas, t)
            State.SPEAKING -> drawSpeaking(canvas, t)
        }

        canvas.restore()
    }

    /** The radius each working state's own ring is drawn at — the aura's bloom goes around it. */
    private fun auraRingRadius(): Float = when (state) {
        State.IDLE -> radius
        State.LISTENING -> radius
        State.THINKING -> radius * 0.86f
        State.SPEAKING -> radius * 1.02f
    }

    /**
     * v5.31 — the breathing aura, drawn behind the ring while the orb works.
     *
     * Three layers, all baked or stroked (nothing allocated here):
     *
     *  1. the base glow at pulse-driven alpha — the same bitmap IDLE uses, so the light under the
     *     disc is continuous from rest to work;
     *  2. the far aura — a radial gradient reaching the box's edge, dim at the centre line so the
     *     ring is what the eye finds first;
     *  3. the near aura — a tighter gradient whose brightest band sits on the ring, drawn with a
     *     floor of [AURA_NEAR_MIN] so the rim never goes out even at the bottom of the breath.
     *
     * The breath is 0.38 Hz (2.6 s): the driver's *"천천히 깜빡깜빡"*. Its curve
     * `0.25 + 0.75 · pulse^1.35` spends most of the cycle low and swells slowly, which is what makes
     * it read as light breathing rather than a beacon.
     */
    private fun drawAura(canvas: Canvas, t: Float, ring: Float) {
        val pulse = auraPulse(t)

        bitmapPaint.alpha = (AURA_BASE_ALPHA * (0.55f + 0.45f * pulse) * 255f)
            .toInt().coerceIn(0, 255)
        box.set(0f, 0f, SIZE, SIZE)
        canvas.drawBitmap(glow, null, box, bitmapPaint)

        bitmapPaint.alpha = (AURA_FAR_ALPHA * pulse * 255f).toInt().coerceIn(0, 255)
        canvas.drawBitmap(auraFar, null, box, bitmapPaint)

        val near = AURA_NEAR_MIN + (1f - AURA_NEAR_MIN) * pulse
        bitmapPaint.alpha = (AURA_NEAR_ALPHA * near * 255f).toInt().coerceIn(0, 255)
        canvas.drawBitmap(auraNear, null, box, bitmapPaint)
        bitmapPaint.alpha = 255

        // The rim's own bloom: three wide, faint strokes on the state's ring radius, breathing with
        // the aura. The crisp line is still drawn by the state's `rim()` afterwards.
        val glow = 0.30f + 0.70f * pulse
        stroke.color = (((0.07f * glow * 255f).toInt()) shl 24) or 0x9BE9FF
        stroke.strokeWidth = 22f
        canvas.drawCircle(cx, cy, ring, stroke)
        stroke.color = (((0.12f * glow * 255f).toInt()) shl 24) or 0x9BE9FF
        stroke.strokeWidth = 12f
        canvas.drawCircle(cx, cy, ring, stroke)
        stroke.color = (((0.20f * glow * 255f).toInt()) shl 24) or 0x9BE9FF
        stroke.strokeWidth = 5f
        canvas.drawCircle(cx, cy, ring, stroke)
    }

    /** `0.25 + 0.75 · pulse^1.35` — one slow breath of the aura, 0.38 Hz. */
    private fun auraPulse(t: Float): Float {
        val wave = 0.5f + 0.5f * sin(2f * PI.toFloat() * AURA_HZ * t)
        return 0.25f + 0.75f * wave.coerceIn(0f, 1f).pow(1.35f)
    }

    /** One line per failure kind, so a repeating fault does not flood the log. */
    private var drawFailure: String? = null

    private fun failDraw(error: Throwable) {
        stop()
        if (drawFailure != null) return
        drawFailure = error.javaClass.simpleName
        android.util.Log.w("MNAiOrb", "orb draw failed", error)
        com.hyteck.bmwf07launcher.obd.ObdLog.add(
            "AI 오브 그리기 실패 (${error.javaClass.simpleName}: ${error.message ?: ""})".take(180)
        )
    }

    private fun scanlines(canvas: Canvas) {
        stroke.color = 0x0FFFFFFF
        stroke.strokeWidth = 1f
        val spacing = 4.5f
        var y = cy - radius * 0.92f
        while (y < cy + radius * 0.92f) {
            val half = kotlin.math.sqrt(
                (radius * radius - (y - cy) * (y - cy)).coerceAtLeast(0f)
            )
            canvas.drawLine(cx - half, y, cx + half, y, stroke)
            y += spacing
        }
    }

    /**
     * LISTENING (v5.29): the microphone is open.
     *
     * Deliberately different from IDLE at a glance without adding a word: three rings walk *inward*
     * from the rim (sound arriving, where SPEAKING's rings leave), the core breathes faster, and 24
     * short bars around the rim follow [level] — the recorder's own RMS — so the driver can see the
     * cabin is being heard, and can see when it is not.
     */
    private fun drawListening(canvas: Canvas, t: Float, breath: Float) {
        // rings coming in: the opposite direction of SPEAKING's echo
        for (i in 0 until 3) {
            val phase = ((t * 0.9f + i / 3f) % 1f)
            val r = radius * (1.38f - phase * 0.36f)
            stroke.color = (((phase * 110f).toInt()) shl 24) or 0x2ED9FF
            stroke.strokeWidth = 1.6f
            canvas.drawCircle(cx, cy, r, stroke)
        }

        rim(canvas, radius, 2.4f, 0xFFB6F0FF.toInt(), 0x66B6F0FF)

        // the core: larger and quicker than IDLE's, because it is awake now
        val coreSize = radius * 1.52f
        bitmapPaint.alpha = ((0.82f + 0.18f * breath) * 255f).toInt().coerceIn(0, 255)
        box.set(cx - coreSize / 2f, cy - coreSize / 2f, cx + coreSize / 2f, cy + coreSize / 2f)
        canvas.drawBitmap(core, null, box, bitmapPaint)
        bitmapPaint.alpha = 255
        fill.color = 0xFFF5FCFF.toInt()
        canvas.drawCircle(cx, cy, radius * 0.12f, fill)

        // 24 bars *inside* the rim, growing with the microphone's own level — the opposite of
        // SPEAKING's bars outside it, so "listening" and "talking" are never one shape.
        val levelNow = level
        val bars = 24
        val inner = radius * 0.58f
        val reach = radius * 0.40f
        stroke.color = 0xCC9BE9FF.toInt()
        stroke.strokeWidth = 3f
        for (i in 0 until bars) {
            val wobble = 0.75f + 0.25f * sin(i * 0.9f + t * 6f)
            // a floor so a silent cabin still shows a ring of quiet ticks
            val env = (0.06f + 0.94f * levelNow) * wobble
            val angle = Math.toRadians((-90f + 360f * i / bars).toDouble())
            val r0 = inner
            val r1 = inner + reach * env.coerceIn(0f, 1f)
            canvas.drawLine(
                cx + r0 * cos(angle).toFloat(),
                cy + r0 * sin(angle).toFloat(),
                cx + r1 * cos(angle).toFloat(),
                cy + r1 * sin(angle).toFloat(),
                stroke
            )
        }
    }

    /** IDLE: a breathing core, a still rim and one short arc that walks the rim in 20 s. */
    private fun drawIdle(canvas: Canvas, t: Float, breath: Float) {
        // rim, with a soft edge made of three strokes (no mask filter)
        rim(canvas, radius, 1.8f, 0xFF9BE9FF.toInt(), 0x559BE9FF)

        // core
        val coreSize = radius * 1.44f
        bitmapPaint.alpha = ((0.72f + 0.28f * breath) * 255f).toInt().coerceIn(0, 255)
        box.set(cx - coreSize / 2f, cy - coreSize / 2f, cx + coreSize / 2f, cy + coreSize / 2f)
        canvas.drawBitmap(core, null, box, bitmapPaint)
        bitmapPaint.alpha = 255

        stroke.color = 0x379BE9FF
        stroke.strokeWidth = 1.2f
        canvas.drawCircle(cx, cy, radius * 0.58f, stroke)

        fill.color = 0xFFF2FBFF.toInt()
        canvas.drawCircle(cx, cy, radius * 0.15f, fill)

        // the short rim arc: one turn every 20 s
        val start = (t * 18f) % 360f
        stroke.color = 0xBF9BE9FF.toInt()
        stroke.strokeWidth = 2.6f
        canvas.drawArc(disc, start - 62f, 76f, false, stroke)
        stroke.color = 0x209BE9FF
        canvas.drawArc(disc, start + 24f, 42f, false, stroke)
    }

    /** THINKING: a radar wedge (1.2 turns a second), a dashed ring against it, two orbit dots. */
    private fun drawThinking(canvas: Canvas, t: Float) {
        rim(canvas, radius * 0.86f, 3.2f, 0xB0C7E4FF.toInt(), 0x2E76A8FF)

        val sweep = (t * 432f) % 360f
        // the wedge: 18 thin sectors whose alpha falls away from the leading edge
        val sectors = 18
        val step = 8f
        box.set(cx - radius * 0.94f, cy - radius * 0.94f, cx + radius * 0.94f, cy + radius * 0.94f)
        for (i in 0 until sectors) {
            val alpha = (150f * (1f - i / sectors.toFloat())).toInt()
            fill.color = (alpha shl 24) or 0x9BE9FF
            canvas.drawArc(box, sweep - i * step, step + 1f, true, fill)
        }

        // the dashed ring turning the other way
        val dashed = -sweep * 0.5f
        stroke.color = 0x5F9BE9FF.toInt()
        stroke.strokeWidth = 1.6f
        box.set(cx - radius * 0.95f, cy - radius * 0.95f, cx + radius * 0.95f, cy + radius * 0.95f)
        for (i in 0 until 22) {
            canvas.drawArc(box, dashed + i * (360f / 22f), 5f, false, stroke)
        }

        // two orbit dots with their trails
        for (index in 0..1) {
            val base = if (index == 0) -30f else 150f
            val angle = Math.toRadians((base + sweep * 1.4f).toDouble())
            val dist = radius * 0.55f
            val x = cx + dist * cos(angle).toFloat()
            val y = cy + dist * sin(angle).toFloat()
            for (trail in 3 downTo 0) {
                val ta = Math.toRadians((base + sweep * 1.4f - trail * 9f).toDouble())
                val tx = cx + dist * cos(ta).toFloat()
                val ty = cy + dist * sin(ta).toFloat()
                fill.color = if (trail == 0) 0xFAEAF7FF.toInt()
                else (0x3C shl 24) or 0x9BE9FF
                canvas.drawCircle(tx, ty, if (trail == 0) 4.2f else 3f - trail * 0.6f, fill)
            }
            if (index == 1) {
                fill.color = 0x969BE9FF.toInt()
                canvas.drawCircle(x, y, 3f, fill)
            }
        }

        // the core stays small and blue while it thinks
        val coreSize = radius * 0.92f
        bitmapPaint.alpha = 90
        box.set(cx - coreSize / 2f, cy - coreSize / 2f, cx + coreSize / 2f, cy + coreSize / 2f)
        canvas.drawBitmap(core, null, box, bitmapPaint)
        bitmapPaint.alpha = 255
        fill.color = 0xE1769EFF.toInt()
        canvas.drawCircle(cx, cy, radius * 0.085f, fill)
    }

    /** SPEAKING: the core at its largest, three neon rings, 40 voice bars and three echo rings. */
    private fun drawSpeaking(canvas: Canvas, t: Float) {
        // echo rings leaving the orb
        for (i in 0 until 3) {
            val phase = ((t * 0.55f + i / 3f) % 1f)
            stroke.color = ((((1f - phase) * 100f).toInt()) shl 24) or 0x2ED9FF
            stroke.strokeWidth = 1.8f
            canvas.drawCircle(cx, cy, radius * (1.05f + phase * 0.42f), stroke)
        }

        rim(canvas, radius * 1.02f, 2.2f, 0xAA9BE9FF.toInt(), 0x332ED9FF.toInt())

        for (rr in floatArrayOf(0.42f, 0.62f, 0.84f)) {
            stroke.color = 0x969BE9FF.toInt()
            stroke.strokeWidth = 2.0f + rr
            canvas.drawCircle(cx, cy, radius * rr, stroke)
        }

        // the 40 voice bars — the same envelope the concept used, moved by time
        val bars = 40
        val inner = radius * 1.04f
        val maxLen = (SIZE / 2f - inner - 1f)
        fill.color = 0xEBEAF7FF.toInt()
        stroke.color = 0xAA2ED9FF.toInt()
        stroke.strokeWidth = 3.2f
        for (i in 0 until bars) {
            val env = voiceEnvelope(i, t)
            val from = Math.toRadians((-90f + 360f * i / bars).toDouble())
            val r0 = inner
            val r1 = inner + maxLen * env
            val x0 = cx + r0 * cos(from).toFloat()
            val y0 = cy + r0 * sin(from).toFloat()
            val x1 = cx + r1 * cos(from).toFloat()
            val y1 = cy + r1 * sin(from).toFloat()
            canvas.drawLine(x0, y0, x1, y1, stroke)
            fill.alpha = 255
            canvas.drawCircle(x0, y0, 1.6f, fill)
        }

        // the core, largest of the three states
        val coreSize = radius * 1.6f
        bitmapPaint.alpha = 255
        box.set(cx - coreSize / 2f, cy - coreSize / 2f, cx + coreSize / 2f, cy + coreSize / 2f)
        canvas.drawBitmap(core, null, box, bitmapPaint)
        bitmapPaint.alpha = 255
        fill.color = 0xF5FFFFFF.toInt()
        canvas.drawCircle(cx, cy, radius * 0.15f, fill)
    }

    /** A rim: the bright line and two wider, fainter strokes standing in for its bloom. */
    private fun rim(canvas: Canvas, r: Float, width: Float, color: Int, bloom: Int) {
        stroke.color = bloom
        stroke.strokeWidth = width * 3.2f
        canvas.drawCircle(cx, cy, r, stroke)
        stroke.strokeWidth = width * 1.9f
        canvas.drawCircle(cx, cy, r, stroke)
        stroke.color = color
        stroke.strokeWidth = width
        canvas.drawCircle(cx, cy, r, stroke)
    }

    /**
     * The 40-bar envelope as a function of index and time — a sum of two sines plus the bar's own
     * place, so the ring never repeats a single symmetric shape and no array is built per frame.
     */
    private fun voiceEnvelope(index: Int, t: Float): Float {
        val a = index / 40f * 2f * PI.toFloat()
        val raw = 0.45f +
            0.30f * sin(a * 3f + t * 6.2f) +
            0.18f * sin(a * 7f - t * 9.4f) +
            0.10f * sin(a * 11f + t * 13.1f)
        return raw.coerceIn(0.05f, 1f)
    }

    // ----------------------------------------------------------------- baked light

    private fun buildGlow(): Bitmap {
        val size = 256
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.shader = RadialGradient(
            size / 2f, size / 2f, size / 2f,
            intArrayOf(0xFF2ED9FF.toInt(), 0x882ED9FF.toInt(), 0x002ED9FF),
            floatArrayOf(0f, 0.35f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(size / 2f, size / 2f, size / 2f, paint)
        return bitmap
    }

    private fun buildCore(): Bitmap {
        val size = 128
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.shader = RadialGradient(
            size / 2f, size / 2f, size / 2f,
            intArrayOf(0xFFFFFFFF.toInt(), 0xCC9BE9FF.toInt(), 0x442ED9FF, 0x002ED9FF),
            floatArrayOf(0f, 0.25f, 0.6f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(size / 2f, size / 2f, size / 2f, paint)
        return bitmap
    }

    /**
     * v5.31 — one aura layer, baked once at 256 px.
     *
     * The ring sits at 58 of the box's 84 px radius (0.69), so the gradient's bright band is put
     * there: [far] keeps a little light out to the edge of the box, [near] is the band that hugs
     * the rim and fades quickly. Both are transparent in the middle — the glass disc is drawn over
     * that part anyway, and a centre-weighted gradient would light the map under the disc's rim.
     */
    private fun buildAura(far: Boolean): Bitmap {
        val size = 256
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.shader = if (far) {
            RadialGradient(
                size / 2f, size / 2f, size / 2f,
                intArrayOf(
                    0x009BE9FF, 0x1A9BE9FF, 0x4D9BE9FF, 0x269BE9FF, 0x0A9BE9FF, 0x009BE9FF
                ),
                floatArrayOf(0f, 0.30f, 0.66f, 0.82f, 0.94f, 1f),
                Shader.TileMode.CLAMP
            )
        } else {
            RadialGradient(
                size / 2f, size / 2f, size / 2f,
                intArrayOf(0x009BE9FF, 0x009BE9FF, 0x669BE9FF, 0x2E9BE9FF, 0x009BE9FF),
                floatArrayOf(0f, 0.45f, 0.69f, 0.84f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawCircle(size / 2f, size / 2f, size / 2f, paint)
        return bitmap
    }

    private fun buildGlass(): Bitmap {
        val size = 256
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.shader = LinearGradient(
            0f, 0f, size.toFloat(), size.toFloat(),
            0xFA121A24.toInt(), 0xF0090D14.toInt(), Shader.TileMode.CLAMP
        )
        canvas.drawCircle(size / 2f, size / 2f, size / 2f, paint)
        return bitmap
    }

    private companion object {
        const val SIZE = 168f

        /** v5.31 — the still halo at rest: "평상시에는 그냥 가만히". */
        const val IDLE_HALO = 0.14f

        /** v5.31 — one aura breath every 2.6 s. */
        const val AURA_HZ = 0.38f

        /** v5.31 — the base glow under the aura, at the top of the breath. */
        const val AURA_BASE_ALPHA = 0.20f

        /** v5.31 — the far layer at the top of the breath: wide, and faint by design. */
        const val AURA_FAR_ALPHA = 0.55f

        /** v5.31 — the near layer at the top of the breath. */
        const val AURA_NEAR_ALPHA = 0.60f

        /** v5.31 — how much of the near layer stays at the bottom of the breath. */
        const val AURA_NEAR_MIN = 0.45f
    }
}
