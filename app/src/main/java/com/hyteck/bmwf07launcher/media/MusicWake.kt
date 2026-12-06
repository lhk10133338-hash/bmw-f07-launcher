package com.hyteck.bmwf07launcher.media

import android.content.Intent
import android.media.session.PlaybackState
import android.view.KeyEvent

/**
 * v5.12 (2026-12-06) — starting the car's music without a screen.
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
 * This object holds the two rules that can be checked without a car or a player: whether a session
 * in a given state still needs a play request, and the exact fallback broadcast that is sent when
 * there is no service to bind. [LauncherActivity.wakeMusicInBackground] owns the lifecycle — the
 * connection, the request, and the disconnect once playback has been confirmed or the hold is over.
 */
internal object MusicWake {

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
