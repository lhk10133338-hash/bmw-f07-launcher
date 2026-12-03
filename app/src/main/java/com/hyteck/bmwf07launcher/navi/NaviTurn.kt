package com.hyteck.bmwf07launcher.navi

import android.graphics.Bitmap

/** What the next manoeuvre is, as far as a Naver Map notification says. */
enum class Turn { NONE, LEFT, RIGHT, STRAIGHT, UTURN, ROUNDABOUT, MERGE, RAMP, DESTINATION }

/** The traffic light the notification mentions, when it mentions one. */
enum class Light { RED, GREEN }

/**
 * v5.0 — one reading of Naver Map's navigation notification (2026-12-04).
 *
 * The home screen's top-centre card is drawn from this: the distance (`350m`), the instruction
 * (`백석로 방면 우회전`), the manoeuvre (for the arrow), and — when the notification carries one —
 * the traffic light and the seconds it said, so the card can count them down itself.
 *
 * @property lightAt `SystemClock.elapsedRealtime()` when [lightSeconds] was read. The countdown is
 *   computed from this instead of a running timer per second, so a notification that is repeated
 *   or a screen that was rebuilt always shows the same number for the same moment.
 */
data class NaviTurnState(
    val active: Boolean = false,
    val distance: String = "",
    val instruction: String = "",
    val turn: Turn = Turn.NONE,
    val icon: Bitmap? = null,
    val light: Light? = null,
    val lightSeconds: Int = 0,
    val lightAt: Long = 0L,
    val raw: String = ""
) {

    /** Seconds left on the light at [now] (`elapsedRealtime`), never below zero. */
    fun lightRemaining(now: Long): Int {
        if (light == null) return 0
        val passed = ((now - lightAt).coerceAtLeast(0L) / 1000L).toInt()
        return (lightSeconds - passed).coerceAtLeast(0)
    }
}

/**
 * The one navigation state the notification listener publishes and the home screen reads.
 *
 * The listener and the launcher live in the same process, so a plain object is enough; it is only
 * written on the main thread (the listener's callbacks arrive there).
 */
object NaviState {

    private var state = NaviTurnState()
    private var listener: ((NaviTurnState) -> Unit)? = null

    fun current(): NaviTurnState = state

    /** Registers the reader and hands it the current state at once. */
    fun observe(reader: ((NaviTurnState) -> Unit)?) {
        listener = reader
        reader?.invoke(state)
    }

    fun publish(next: NaviTurnState) {
        state = next
        listener?.invoke(next)
    }

    fun clear() {
        if (!state.active) return
        publish(NaviTurnState())
    }
}
