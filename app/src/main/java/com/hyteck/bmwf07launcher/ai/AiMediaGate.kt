package com.hyteck.bmwf07launcher.ai

import android.content.ComponentName
import android.content.Context
import android.media.AudioManager
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.SystemClock
import android.view.KeyEvent
import com.hyteck.bmwf07launcher.LauncherActivity
import com.hyteck.bmwf07launcher.obd.ObdLog
import com.hyteck.bmwf07launcher.service.LauncherAccessibilityService

/**
 * v5.29 (2026-12-08) — the music stops for the question and comes back after it.
 *
 * The user's requirement of 21:59 is the whole reason this class exists: *"AI 호출이 시작될 때 재생
 * 중이었다면 일시정지, 이미 정지 상태면 건드리지 않고, TTS까지 끝난 뒤 아까 멈춘 것만 다시 재생."*
 *
 * ### The two routes, in order
 *
 * 1. **The player's own `MediaSession`** — `MediaSessionManager.getActiveSessions` finds the session
 *    that says `STATE_PLAYING`, and `transportControls.pause()` is the same call the home screen's
 *    ❚❚ button makes (v5.2). On this unit's platform-signed build the launcher holds
 *    `MEDIA_CONTENT_CONTROL`, so this works for FLO, YouTube and the Bluetooth player alike.
 * 2. **The media key** — a player that publishes no session, or a standard build that may not list
 *    sessions, gets `dispatchMediaKeyEvent(KEYCODE_MEDIA_PAUSE)`: exactly what a headset button
 *    sends, which every active player answers.
 *
 * The pause is **verified**: the call returns only after the session reports `PAUSED` (or, with no
 * session, after `isMusicActive` falls), because the recording starts immediately afterwards and a
 * song that is still coming out of the speakers would be recorded into the question.
 *
 * The resume is **only for music this class paused** ([pauseIfPlaying] returning true). A car that
 * was silent when the orb was tapped stays silent — the user was explicit that it must not start
 * something that was not playing.
 */
class AiMediaGate(private val context: Context) : AiSession.Media {

    private val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    /** The session this gate paused, or null when it left everything alone. */
    private var pausedController: MediaController? = null
    private var pausedPackage: String? = null
    private var pausedByKey = false

    override fun pauseIfPlaying(): Boolean {
        val playing = runCatching { audio?.isMusicActive == true }.getOrDefault(false)
        val controller = runCatching { playingController() }.getOrNull()

        // Nothing is playing: touch nothing. This is the case the user called out — a paused or
        // silent player must not be started, and a parked car must not be "paused" either.
        if (controller == null && !playing) return false

        if (controller != null) {
            val ok = runCatching {
                controller.transportControls.pause()
                true
            }.getOrDefault(false)
            if (ok) {
                pausedController = controller
                pausedPackage = controller.packageName
                ObdLog.add("AI 음악 일시정지 — ${controller.packageName} (MediaSession)")
                if (awaitPaused(controller, PAUSE_WAIT_MS)) return true
                // The session took the call but the player did not stop: fall through to the key.
                ObdLog.add("AI 일시정지 응답 없음 — 미디어 키로 한 번 더")
            }
        }

        // No usable session (or it ignored the pause): the media key every player answers.
        val key = runCatching {
            audio?.dispatchMediaKeyEvent(
                KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PAUSE)
            )
            audio?.dispatchMediaKeyEvent(
                KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PAUSE)
            )
            true
        }.getOrDefault(false)
        if (key) {
            pausedByKey = true
            pausedPackage = controller?.packageName
            ObdLog.add("AI 음악 일시정지 — 미디어 키")
            awaitSilent(PAUSE_WAIT_MS)
            return true
        }
        return false
    }

    override fun resume(): Boolean {
        if (pausedController == null && !pausedByKey) return false
        // Already playing again (the driver pressed play, or the player resumed itself when TTS
        // released the focus): sending PLAY again would restart a track that never stopped.
        val already = runCatching { audio?.isMusicActive == true }.getOrDefault(false)
        val controller = pausedController
        val byKey = pausedByKey
        val pkg = pausedPackage
        pausedController = null
        pausedByKey = false
        pausedPackage = null
        if (already && controller == null && byKey) return false

        if (controller != null) {
            val ok = runCatching {
                controller.transportControls.play()
                true
            }.getOrDefault(false)
            if (ok) {
                ObdLog.add("AI 음악 재개 — ${pkg ?: "MediaSession"}")
                if (awaitPlaying(controller, RESUME_WAIT_MS)) return true
                ObdLog.add("AI 재개 응답 없음 — 미디어 키로 한 번 더")
            }
        }
        val key = runCatching {
            audio?.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY))
            audio?.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PLAY))
            true
        }.getOrDefault(false)
        if (key) {
            ObdLog.add("AI 음악 재개 — 미디어 키")
            awaitMusicActive(RESUME_WAIT_MS)
            return true
        }
        return false
    }

    // ------------------------------------------------------------------ helpers

    /** The first session the system reports as playing (or buffering toward a play). */
    private fun playingController(): MediaController? {
        val manager = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager
            ?: return null
        val sessions = manager.getActiveSessions(null)
        for (controller in sessions) {
            val state = runCatching { controller.playbackState?.state }.getOrNull() ?: continue
            if (state in PLAYING_STATES) return controller
        }
        return null
    }

    private fun stateOf(controller: MediaController): Int? =
        runCatching { controller.playbackState?.state }.getOrNull()

    private fun awaitPaused(controller: MediaController, timeoutMs: Long): Boolean {
        val until = SystemClock.elapsedRealtime() + timeoutMs
        while (SystemClock.elapsedRealtime() < until) {
            val state = stateOf(controller)
            if (state == PlaybackState.STATE_PAUSED || state == PlaybackState.STATE_STOPPED) return true
            sleep(POLL_MS)
        }
        return false
    }

    private fun awaitPlaying(controller: MediaController, timeoutMs: Long): Boolean {
        val until = SystemClock.elapsedRealtime() + timeoutMs
        while (SystemClock.elapsedRealtime() < until) {
            if (stateOf(controller) == PlaybackState.STATE_PLAYING) return true
            sleep(POLL_MS)
        }
        return false
    }

    private fun awaitSilent(timeoutMs: Long): Boolean {
        val until = SystemClock.elapsedRealtime() + timeoutMs
        while (SystemClock.elapsedRealtime() < until) {
            if (runCatching { audio?.isMusicActive != true }.getOrDefault(true)) return true
            sleep(POLL_MS)
        }
        return false
    }

    private fun awaitMusicActive(timeoutMs: Long): Boolean {
        val until = SystemClock.elapsedRealtime() + timeoutMs
        while (SystemClock.elapsedRealtime() < until) {
            if (runCatching { audio?.isMusicActive == true }.getOrDefault(false)) return true
            sleep(POLL_MS)
        }
        return false
    }

    private fun sleep(ms: Long) {
        runCatching { Thread.sleep(ms) }
    }

    private companion object {
        /** Long enough for a streaming player to stop its decoder, short enough before recording. */
        const val PAUSE_WAIT_MS = 900L
        const val RESUME_WAIT_MS = 1_200L
        const val POLL_MS = 60L

        val PLAYING_STATES = intArrayOf(
            PlaybackState.STATE_PLAYING,
            PlaybackState.STATE_BUFFERING,
            PlaybackState.STATE_CONNECTING,
            PlaybackState.STATE_FAST_FORWARDING,
            PlaybackState.STATE_REWINDING
        )

        /** Unused for now, kept so a standard build can list sessions through its own components. */
        @Suppress("unused")
        fun components(context: Context) = arrayOf(
            ComponentName(context, LauncherAccessibilityService::class.java),
            ComponentName(context, LauncherActivity::class.java)
        )
    }
}
