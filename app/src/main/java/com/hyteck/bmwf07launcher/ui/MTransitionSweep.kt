package com.hyteck.bmwf07launcher.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator

/**
 * v5.0 — the BMW M light that runs across the screen when it changes (2026-12-04).
 *
 * Three thick bands in the M colours (cyan blue, dark blue, red), lying at the ///M logo's own
 * ~30° (`skew = height × 0.57`), sweep from the left edge to the right in
 * 1,400 ms as the outgoing screen gives way to the incoming one. Each band fades to nothing at
 * both ends, so it reads as neon light passing over the glass rather than as painted stripes.
 *
 * v5.8 (2026-12-05): the user's *"화면 넘어갈 때 M빛이 안 보인다"*. At 800 ms with the 0.22/1/0.36/1
 * curve almost all of the travel happened in the first ~200 ms — a blink at the edge of sight.
 * The sweep now takes 1,400 ms and eases in and out, so the three bands cross the screen slowly
 * enough to be followed and still land rather than crawl. The screen's own crossfade is still
 * `MODE_FADE_MS` (800 ms) in [com.hyteck.bmwf07launcher.LauncherActivity]; the beam is the
 * longer of the two on purpose, so it is still crossing the finished screen instead of ending
 * with the fade.
 *
 * v5.17 (2026-12-06): the sweep no longer builds its paint objects on every frame. v5.16 made
 * three `LinearGradient`s and an `intArrayOf` per frame (about 250 short-lived objects a
 * transition) on a screen that is also fading. The three gradients are now made once per view
 * height, in the band's own coordinate space, and each band is drawn by translating the canvas
 * under them — the same pixels, with nothing for the collector to do mid-transition.
 *
 * It is a purely decorative overlay: not clickable, not focusable, and it draws nothing at all
 * between transitions.
 */
class MTransitionSweep(context: Context) : View(context) {

    /** 0 while idle; 0..1 while the beam travels. */
    private var progress = -1f
    private var animator: ValueAnimator? = null

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()

    private val bandWidth = 96f
    private val bandGap = 16f
    private val travel = 640f

    /** The three ///M band colours, kept out of `onDraw`. */
    private val bandColors = intArrayOf(
        0xFF00A0C8.toInt(),
        0xFF16588E.toInt(),
        0xFFE4002B.toInt()
    )

    /** The height the cached gradients were built for; the view's height is fixed in practice. */
    private var gradientHeight = -1f
    private var bandShaders: Array<LinearGradient> = emptyArray()

    init {
        setWillNotDraw(false)
        isClickable = false
        isFocusable = false
        isFocusableInTouchMode = false
        alpha = 1f
    }

    /** The three band gradients for a view [height], built once and reused on every frame. */
    private fun bandShaders(height: Float): Array<LinearGradient> {
        if (height == gradientHeight && bandShaders.size == bandColors.size) return bandShaders
        gradientHeight = height
        bandShaders = Array(bandColors.size) { index ->
            val base = bandColors[index]
            LinearGradient(
                0f, 0f, bandWidth + height * LEAN, 0f,
                intArrayOf(base and 0x00FFFFFF, base or 0x55000000, base and 0x00FFFFFF),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        return bandShaders
    }

    /** Runs the sweep once. Safe to call while one is already running. */
    fun play() {
        animator?.cancel()
        progress = 0f
        invalidate()
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1400L
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener {
                progress = it.animatedValue as Float
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    progress = -1f
                    invalidate()
                }
            })
            start()
        }
    }

    override fun onDraw(canvas: Canvas) {
        if (progress < 0f || width < 8 || height < 8) return
        val w = width.toFloat()
        val h = height.toFloat()
        val slant = h * LEAN
        val total = bandWidth * 3 + bandGap * 2
        val head = -travel - total + progress * (w + travel * 2f + total)
        val shaders = bandShaders(h)

        for (index in bandColors.indices) {
            val left = head + index * (bandWidth + bandGap)
            path.reset()
            path.moveTo(0f, h)
            path.lineTo(bandWidth, h)
            path.lineTo(bandWidth + slant, 0f)
            path.lineTo(slant, 0f)
            path.close()
            paint.shader = shaders[index]
            canvas.save()
            canvas.translate(left, 0f)
            canvas.drawPath(path, paint)
            canvas.restore()
        }
        paint.shader = null
    }

    private companion object {
        /** The ///M logo's own lean: about 30°, i.e. 0.57 of the height. */
        const val LEAN = 0.57f
    }
}
