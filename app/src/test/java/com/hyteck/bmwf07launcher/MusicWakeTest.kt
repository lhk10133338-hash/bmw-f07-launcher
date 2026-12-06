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
 * v5.12 (2026-12-06) — the boot's music without a screen behind it; v5.13 the order that starts it.
 *
 * The user asked for the player to be woken *"백그라운드에서만"*: the `MediaBrowserService` binding
 * itself is Android's own machinery, so what is pinned here are the rules the launcher decides on its
 * own — whether a session still needs a play request, the steps a cold player is taken through
 * (`prepare` → one root subscription → `play`), when the 3 s check makes a second attempt, how a
 * state is named in the car's log, and exactly what the fallback broadcast looks like (its package,
 * its action and its key event), because that intent is the one thing that must never reach anything
 * but the designated player.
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

    /**
     * v5.13 — a cold player is taken through `prepare`, one root subscription, then `play`.
     *
     * FLO and the Korean players come up with no queue: `play()` on a session that has never been
     * prepared does nothing, which is what the user met on v5.12. The subscription is made once per
     * connection, so the verification attempt prepares and plays but does not subscribe again.
     */
    @Test
    fun aColdPlayerIsPreparedSubscribedAndThenPlayed() {
        assertEquals(
            listOf(MusicWake.STEP_PREPARE, MusicWake.STEP_SUBSCRIBE, MusicWake.STEP_PLAY),
            MusicWake.wakeSteps(rootSubscribed = false)
        )
        assertEquals(
            listOf(MusicWake.STEP_PREPARE, MusicWake.STEP_PLAY),
            MusicWake.wakeSteps(rootSubscribed = true)
        )
        assertEquals("prepare", MusicWake.STEP_PREPARE)
        assertEquals("subscribe", MusicWake.STEP_SUBSCRIBE)
        assertEquals("play", MusicWake.STEP_PLAY)
    }

    /**
     * v5.13 — the 3 s check retries everything that is not already on its way.
     *
     * A player that is `BUFFERING` or `CONNECTING` three seconds in is starting; the retry's media
     * button is a toggle in most players, so it would pause what it meant to start. Only `PLAYING`,
     * `BUFFERING` and `CONNECTING` are left alone.
     */
    @Test
    fun theVerifyStepRetriesOnlyAPlayerThatIsNotStarting() {
        assertFalse(MusicWake.verifyNeedsRetry(PlaybackState.STATE_PLAYING))
        assertFalse(MusicWake.verifyNeedsRetry(PlaybackState.STATE_BUFFERING))
        assertFalse(MusicWake.verifyNeedsRetry(PlaybackState.STATE_CONNECTING))
        assertTrue(MusicWake.verifyNeedsRetry(PlaybackState.STATE_PAUSED))
        assertTrue(MusicWake.verifyNeedsRetry(PlaybackState.STATE_STOPPED))
        assertTrue(MusicWake.verifyNeedsRetry(PlaybackState.STATE_NONE))
        assertTrue(MusicWake.verifyNeedsRetry(PlaybackState.STATE_ERROR))
        assertTrue(MusicWake.verifyNeedsRetry(null))
    }

    /** v5.13 — the log names a state the way it is read in the car, and every line is prefixed. */
    @Test
    fun theLogNamesEachPlaybackState() {
        assertEquals("PLAYING", MusicWake.stateName(PlaybackState.STATE_PLAYING))
        assertEquals("PAUSED", MusicWake.stateName(PlaybackState.STATE_PAUSED))
        assertEquals("BUFFERING", MusicWake.stateName(PlaybackState.STATE_BUFFERING))
        assertEquals("ERROR", MusicWake.stateName(PlaybackState.STATE_ERROR))
        assertEquals("없음", MusicWake.stateName(null))
        assertEquals("음악 기상: ", MusicWake.LOG_PREFIX)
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

    /**
     * v5.16 — the standard media key is `KEYCODE_MEDIA_PLAY`, down before up.
     *
     * This is the route a Korean player that refuses an outside `MediaBrowser` connection still
     * answers, so the code and the order are pinned: the audio service gets DOWN first, then UP.
     */
    @Test
    fun theStandardMediaKeyIsPlayDownThenUp() {
        assertEquals(KeyEvent.KEYCODE_MEDIA_PLAY, MusicWake.MEDIA_KEY_CODE)
        assertEquals(
            listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP),
            MusicWake.mediaKeyActions()
        )
    }

    /**
     * v5.16 — the wake's one summary line names each route and the player's state.
     *
     * It is the line the user reads in the car without a cable: which of the three went out, how far
     * the browser got, and what the player says at that moment. A player that started from the key is
     * reported as `PLAYING`, and a wake that sent nothing says so in the same words.
     */
    @Test
    fun theSummaryLineNamesEveryRouteThatWasSent() {
        assertEquals(
            "com.example.player · 표준키 전송 · 패키지 버튼 전송 · 브라우저 연결됨 · 지금 PLAYING",
            MusicWake.summaryLine(
                pkg = "com.example.player",
                mediaKey = true,
                mediaButton = true,
                browser = "연결됨",
                state = PlaybackState.STATE_PLAYING
            )
        )
        assertEquals(
            "com.example.player · 표준키 안 함 · 패키지 버튼 전송 · 브라우저 거부 · 지금 없음",
            MusicWake.summaryLine(
                pkg = "com.example.player",
                mediaKey = false,
                mediaButton = true,
                browser = "거부",
                state = null
            )
        )
    }
}
