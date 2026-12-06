package com.hyteck.bmwf07launcher.media

import android.content.Intent
import android.media.session.PlaybackState
import android.view.KeyEvent

/**
 * v5.12 (2026-12-06) — starting the car's music without a screen; v5.13 makes it actually start.
 *
 * The user's own words: the boot's music has to come from the background — *"음악 앱을 전체 화면(Activity)으로
 * 띄우지 않고 백그라운드에서만 깨워서 자동재생"* — because a screen that appears for a moment is
 * exactly what he does not want in front of the iDrive home.
 *
 * The wake itself is a `MediaBrowser` bound to the app's own `MediaBrowserService`: binding that
 * service (the one every player publishes for Android Auto and Wear) starts the player's process and
 * registers its `MediaSession` with no activity of its own, and the token the service hands back
 * drives that session through a plain [android.media.session.MediaController]. Nothing here ever
 * starts an `Activity`; an app with no browsable service is asked with one explicit
 * `ACTION_MEDIA_BUTTON` broadcast instead, which reaches a receiver in its own process and nothing
 * else.
 *
 * v5.13 (2026-12-06): the user reported that on v5.12 the boot's music still did not start. A Korean
 * player (FLO and the like) comes up cold with an **empty queue**, so a bare `play()` on a session
 * that has never been prepared does nothing — the answer is `prepare()` first, then one subscription
 * to the browser root (which is what makes the service hand out its queue), and only then `play()`.
 * The steps and the retry rule are here so they can be checked without a car or a player; the
 * lifecycle — the connection, the steps, the second try and the disconnect — is
 * [LauncherActivity.wakeMusicInBackground].
 *
 * v5.16 (2026-12-06): v5.15's car test still left FLO silent with the browser path alone, which is
 * what a Korean player that blocks outside `MediaBrowser` connections looks like. A wake now sends
 * the **standard** `MEDIA_BUTTON` first — `KEYCODE_MEDIA_PLAY` through `AudioManager` — plus the
 * package-scoped `ACTION_MEDIA_BUTTON` broadcast, and only then binds the service. Nothing here
 * starts an activity; the three routes differ in who is asked, not in what appears on screen.
 * [summaryLine] is the one log line that says which were sent and whether the player started.
 */
internal object MusicWake {

    /** Every line this path writes to the launcher's own log starts with this (v5.13). */
    const val LOG_PREFIX = "음악 기상: "

    /** `transportControls.prepare()` — a cold player has to be told to prepare its queue. */
    const val STEP_PREPARE = "prepare"

    /** The one `MediaBrowser.subscribe(root)` of a wake. */
    const val STEP_SUBSCRIBE = "subscribe"

    /** `transportControls.play()`. */
    const val STEP_PLAY = "play"

    /**
     * Playback states in which a play request is meaningless — the player is already on its way.
     *
     * The same set the auto-play chain has always used ([LauncherActivity]'s `PLAYING_STATES`):
     * playing, buffering, connecting, fast-forwarding and rewinding are all "already started". A
     * `null` state (a session that has not reported one yet) is *not* in this set: a freshly
     * registered session usually has no state for a moment, and that is precisely the session a
     * wake should ask.
     */
    private val PLAYING_STATES = intArrayOf(
        PlaybackState.STATE_PLAYING,
        PlaybackState.STATE_BUFFERING,
        PlaybackState.STATE_CONNECTING,
        PlaybackState.STATE_FAST_FORWARDING,
        PlaybackState.STATE_REWINDING
    )

    /** True when a session in [state] still has to be asked to play. */
    fun needsPlay(state: Int?): Boolean = state == null || state !in PLAYING_STATES

    /**
     * v5.17 (2026-12-06) — whether a wake may send anything at all.
     *
     * The user's complaint about v5.16 was the opposite of silence: a player that was already
     * playing got the standard key and the package-scoped media button again, and in several Korean
     * players any media button — `KEYCODE_MEDIA_PLAY` included — is a **toggle**, so the wake paused
     * the very playback it was sent to start. A player the probe already reports as playing is
     * therefore left completely alone: no key, no broadcast, no `MediaBrowser` binding.
     *
     * @param appPlaying the designated player's own session is playing, buffering, connecting,
     *   fast-forwarding or rewinding (the auto-play chain's `PLAYING_STATES`).
     */
    fun mayWake(appPlaying: Boolean): Boolean = !appPlaying

    /**
     * v5.13 — the steps a freshly connected player is taken through, in this order.
     *
     * `prepare` and `play` every time; the root subscription only while the browser has not handed
     * one out yet ([rootSubscribed]), because subscribing twice to the same root is a second binder
     * round trip into the player's process for nothing.
     */
    fun wakeSteps(rootSubscribed: Boolean): List<String> = buildList {
        add(STEP_PREPARE)
        if (!rootSubscribed) add(STEP_SUBSCRIBE)
        add(STEP_PLAY)
    }

    /**
     * v5.13 — whether the [WAKE_VERIFY_MS] check should make one more attempt.
     *
     * The user asked for a second try when the player is "not PLAYING" three seconds in. The rule
     * used here is [needsPlay]: a session that reports `BUFFERING` or `CONNECTING` at that moment is
     * starting, and the second attempt's media-button broadcast is a *toggle* in many players — sent
     * there, it would pause the very playback it was meant to start. `PLAYING`, `BUFFERING` and
     * `CONNECTING` are therefore left alone; `PAUSED`, `STOPPED`, `NONE`, `ERROR` and no state at
     * all are retried.
     */
    fun verifyNeedsRetry(state: Int?): Boolean = needsPlay(state)

    /** A `PlaybackState` as one log word (`PLAYING`, `PAUSED`, `없음`, …), for the car's log. */
    fun stateName(state: Int?): String = when (state) {
        null -> "없음"
        PlaybackState.STATE_NONE -> "NONE"
        PlaybackState.STATE_STOPPED -> "STOPPED"
        PlaybackState.STATE_PAUSED -> "PAUSED"
        PlaybackState.STATE_PLAYING -> "PLAYING"
        PlaybackState.STATE_FAST_FORWARDING -> "FAST_FORWARDING"
        PlaybackState.STATE_REWINDING -> "REWINDING"
        PlaybackState.STATE_BUFFERING -> "BUFFERING"
        PlaybackState.STATE_ERROR -> "ERROR"
        PlaybackState.STATE_CONNECTING -> "CONNECTING"
        PlaybackState.STATE_SKIPPING_TO_PREVIOUS -> "SKIPPING_PREVIOUS"
        PlaybackState.STATE_SKIPPING_TO_NEXT -> "SKIPPING_NEXT"
        PlaybackState.STATE_SKIPPING_TO_QUEUE_ITEM -> "SKIPPING_QUEUE_ITEM"
        else -> "STATE($state)"
    }

    /**
     * v5.16 (2026-12-06) — the standard media key a wake sends before it binds anything.
     *
     * The car's report of v5.13/v5.15 was that the `MediaBrowserService` path alone still left FLO
     * silent — a Korean player that refuses an outside `MediaBrowser` connection. `KEYCODE_MEDIA_PLAY`
     * dispatched through the audio service is the other way the platform itself starts a player, and
     * it needs no service binding at all, so a wake sends it first and lets the browser path be the
     * second chance instead of the only one.
     */
    const val MEDIA_KEY_CODE = KeyEvent.KEYCODE_MEDIA_PLAY

    /** The key events one standard media key carries, down before up. */
    fun mediaKeyActions(): List<Int> = listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)

    /**
     * v5.16 — the one line `ObdLog` keeps of a wake: which of the three routes was sent, whether the
     * browser connected, and what the player reports [WAKE_VERIFY_MS] later.
     *
     * The user reads this from the car without a cable, so it is one line and only facts: the
     * package, `표준키` (the audio service's `KEYCODE_MEDIA_PLAY`), `패키지 버튼` (the `setPackage`
     * broadcast), the browser's state, and the player's own `PlaybackState`.
     */
    fun summaryLine(
        pkg: String,
        mediaKey: Boolean,
        mediaButton: Boolean,
        browser: String,
        state: Int?
    ): String = "$pkg · 표준키 ${if (mediaKey) "전송" else "안 함"} · " +
        "패키지 버튼 ${if (mediaButton) "전송" else "안 함"} · 브라우저 $browser · " +
        "지금 ${stateName(state)}"

    /**
     * The explicit `ACTION_MEDIA_BUTTON` broadcast that stands in for the browsable service.
     *
     * `setPackage` is what keeps it from being a system-wide key: the platform delivers the intent
     * only to receivers inside [pkg], so no other player on the unit can be toggled by it. Both the
     * down and the up event are sent by the caller, because a receiver is free to act on either.
     */
    fun mediaButtonIntent(pkg: String, action: Int): Intent =
        Intent(Intent.ACTION_MEDIA_BUTTON)
            .setPackage(pkg)
            .putExtra(
                Intent.EXTRA_KEY_EVENT,
                KeyEvent(action, KeyEvent.KEYCODE_MEDIA_PLAY)
            )
}
