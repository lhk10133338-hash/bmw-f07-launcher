package com.hyteck.bmwf07launcher

import android.content.Intent
import android.media.session.PlaybackState
import android.view.KeyEvent
import com.hyteck.bmwf07launcher.media.MusicWake
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * v5.12 (2026-12-06) — the boot's music without a screen behind it.
 *
 * The user asked for the player to be woken *"백그라운드에서만"*: the `MediaBrowserService` binding
 * itself is Android's own machinery, so what is pinned here are the two rules the launcher decides
 * on its own — whether a session still needs a play request, and exactly what the fallback
 * broadcast looks like (its package, its action and its key event), because that intent is the one
 * thing that must never reach anything but the designated player.
 */
@RunWith(RobolectricTestRunner::class)
class MusicWakeTest {

    /** A session that is already playing, buffering or connecting is never asked again. */
    @Test
    fun onlyAStoppedOrPausedSessionIsAsked() {
        assertFalse(MusicWake.needsPlay(PlaybackState.STATE_PLAYING))
        assertFalse(MusicWake.needsPlay(PlaybackState.STATE_BUFFERING))
        assertFalse(MusicWake.needsPlay(PlaybackState.STATE_CONNECTING))
        assertTrue(MusicWake.needsPlay(PlaybackState.STATE_PAUSED))
        assertTrue(MusicWake.needsPlay(PlaybackState.STATE_STOPPED))
        // A session that has just registered has not reported a state yet; that is the one a wake
        // exists for, so it must be asked.
        assertTrue(MusicWake.needsPlay(null))
    }

    /** The fallback is one media button **to the app's own package**, never a system-wide key. */
    @Test
    fun theFallbackReachesOnlyTheDesignatedApp() {
        val down = MusicWake.mediaButtonIntent("com.example.player", KeyEvent.ACTION_DOWN)
        assertEquals(Intent.ACTION_MEDIA_BUTTON, down.action)
        assertEquals("com.example.player", down.`package`)
        val key = down.getParcelableExtra<KeyEvent>(Intent.EXTRA_KEY_EVENT)!!
        assertEquals(KeyEvent.ACTION_DOWN, key.action)
        assertEquals(KeyEvent.KEYCODE_MEDIA_PLAY, key.keyCode)

        val up = MusicWake.mediaButtonIntent("com.example.player", KeyEvent.ACTION_UP)
        assertEquals(KeyEvent.ACTION_UP, up.getParcelableExtra<KeyEvent>(Intent.EXTRA_KEY_EVENT)!!.action)
    }
}
