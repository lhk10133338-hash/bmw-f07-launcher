package com.hyteck.bmwf07launcher

import android.content.Context
import android.view.View.MeasureSpec
import androidx.test.core.app.ApplicationProvider
import com.hyteck.bmwf07launcher.ui.AiOrbView
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * v5.28 (2026-12-08) — a finger on the AI orb must change its state, not end the process.
 *
 * The user's report of v5.27 — *"Ai 불러도 대답없고 런처 중지됨"* — is the orb's tap path: the view's
 * own `OnClickListener` called `cycle()`, and `cycle()` called `performClick()`, whose base
 * implementation calls that very listener again, so one touch recursed until the stack ran out
 * (`StackOverflowError`, which is fatal on the main thread and reads as "런처 중지됨").
 *
 * These tests go through `performClick()`, which is exactly what `View.onTouchEvent` does with an
 * `ACTION_UP`, so a regression of that shape fails here instead of in the car.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AiOrbTapTest {

    private fun orb(): AiOrbView {
        val context: Context = ApplicationProvider.getApplicationContext()
        val view = AiOrbView(context)
        view.measure(
            MeasureSpec.makeMeasureSpec(168, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(168, MeasureSpec.EXACTLY)
        )
        view.layout(0, 0, 168, 168)
        return view
    }

    @Test
    fun aTapWalksIdleThinkingSpeakingIdle() {
        val view = orb()
        assertEquals(AiOrbView.State.IDLE, view.state)
        view.performClick()
        assertEquals(AiOrbView.State.THINKING, view.state)
        view.performClick()
        assertEquals(AiOrbView.State.SPEAKING, view.state)
        view.performClick()
        assertEquals(AiOrbView.State.IDLE, view.state)
    }

    @Test
    fun aTapTellsTheCallerOncePerTap() {
        val view = orb()
        val seen = mutableListOf<AiOrbView.State>()
        view.onStateChanged = { seen.add(it) }
        view.performClick()
        view.performClick()
        assertEquals(listOf(AiOrbView.State.THINKING, AiOrbView.State.SPEAKING), seen)
    }

    @Test
    fun cycleIsTheSameOneStepAsATap() {
        val view = orb()
        view.cycle()
        assertEquals(AiOrbView.State.THINKING, view.state)
    }
}
