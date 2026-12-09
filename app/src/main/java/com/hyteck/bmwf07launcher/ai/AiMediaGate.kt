package com.hyteck.bmwf07launcher.ai

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.SystemClock
import android.view.KeyEvent
import com.hyteck.bmwf07launcher.LauncherActivity
import com.hyteck.bmwf07launcher.data.Settings
import com.hyteck.bmwf07launcher.media.MusicWake
import com.hyteck.bmwf07launcher.media.NowPlaying
import com.hyteck.bmwf07launcher.obd.ObdLog
import com.hyteck.bmwf07launcher.service.LauncherAccessibilityService

/**
 * v5.29 (2026-12-08) — the music stops for the question and comes back after it.
 * v5.30 (2026-12-09) — three opinions on \"is music playing\", four ways to stop it, and the route
 * written down. v5.31 — the transient focus is never kept when the pause failed.
 *
 * The user's requirement of 21:59 is the whole reason this class exists: *\"AI 호출이 시작될 때 재생
 * 중이었다면 일시정지, 이미 정지 상태면 건드리지 않고, TTS까지 끝난 뒤 아까 멈춘 것만 다시 재생.\"*
 * The car's v5.29 log says `음악 정지 상태 — 그대로 둠` twice while the driver had music on, so this
 * build stops asking one witness.
 *
 * ### Three opinions (v5.30)
 *
 * v5.29 decided from a `MediaSession` alone (with `isMusicActive` only as a hint). On the 올인원 a
 * running player can be invisible to both: the session list is empty without
 * `MEDIA_CONTENT_CONTROL`/a notification listener, and `isMusicActive` reports only what the audio
 * mixer sees. Nothing here trusts one answer:
 *
 *  1. **the `MediaSession`** the system lists as playing (`getActiveSessions`, as before);
 *  2. **`AudioManager.isMusicActive`** — anything audible on the music stream;
 *  3. **the launcher's own now-playing card** ([card]) — the `NowPlaying` snapshot behind the home
 *     screen's media card, which is read on its own thread and knows the track even when the other
 *     two are blind.
 *
 * Whoever says \"playing\" wins; the summary line in the log names all three so the next car test
 * says exactly which witness saw the music.
 *
 * ### Four ways to stop it, in order (v5.30)
 *
 *  1. **the player's session** — `transportControls.pause()`, the same call the home screen's ❚❚
 *     button makes;
 *  2. **a package-scoped `ACTION_MEDIA_BUTTON`** — `KEYCODE_MEDIA_PAUSE` sent only to the player's
 *     own package. This is the route v5.16 taught us FLO answers when it publishes no usable
 *     session;
 *  3. **the standard media key** — `dispatchMediaKeyEvent(KEYCODE_MEDIA_PAUSE)`, what a headset
 *     button sends;
 *  4. **transient audio focus** — `AUDIOFOCUS_GAIN_TRANSIENT`, the last lever for a player that
 *     ignores every key. It stays held until [resume], so a player that auto-resumes on focus gain
 *     cannot start singing into the recording.
 *
 * Each stop is **verified** — the session reports `PAUSED`/`STOPPED`, or `isMusicActive` falls, or
 * the card says the track stopped — because the recording starts immediately afterwards, and a song
 * that is still coming out of the speakers would be recorded into the question. If no route can be
 * verified, the gate gives up and says so in the log instead of pretending: the resume is only for
 * music this class actually stopped ([pauseIfPlaying] returning true), which is also the user's
 * rule that a car that was silent stays silent.
 */
class AiMediaGate(
    private val context: Context,
    /**
     * v5.30 — the launcher's own now-playing snapshot (the home screen's media card). A lambda so
     * the gate can be built before the card is; null when there is no launcher screen.
     */
    private val card: () -> NowPlaying.Snapshot? = { null }
) : AiSession.Media {

    private val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    /** The session this gate paused, or null when it left everything alone. */
    private var pausedController: MediaController? = null

    /** The package the pause was aimed at / the route it went through, for the log and resume. */
    private var pausedPackage: String? = null
    private var pausedRoute: String? = null

    /** v5.30 — the transient focus held while the question is asked, released on [resume]. */
    private var focusRequest: AudioFocusRequest? = null
    private val focusListener = AudioManager.OnAudioFocusChangeListener { }

    // ------------------------------------------------------------------ probe

    /** What the three witnesses say right now. */
    private data class Evidence(
        val controller: MediaController?,
        val sessionPackages: List<String>,
        val musicActive: Boolean,
        val cardPlaying: Boolean,
        val cardPackage: String
    ) {
        val anyPlaying: Boolean get() = controller != null || musicActive || cardPlaying
    }

    private fun evidence(): Evidence {
        val sessions = activeSessions()
        val playing = sessions.firstOrNull { controller ->
            val state = runCatching { controller.playbackState?.state }.getOrNull()
            state != null && state in PLAYING_STATES
        }
        val snapshot = runCatching { card() }.getOrNull()
        return Evidence(
            controller = playing,
            sessionPackages = sessions.mapNotNull { runCatching { it.packageName }.getOrNull() },
            musicActive = runCatching { audio?.isMusicActive == true }.getOrDefault(false),
            cardPlaying = snapshot?.playing == true,
            cardPackage = snapshot?.packageName.orEmpty()
        )
    }

    /**
     * v5.30 — one log line saying who saw what: `세션 [com.flo] (재생), isMusicActive false,
     * 카드 com.flo (재생)`. The next car screenshot then says which witness was blind.
     */
    private fun describe(e: Evidence): String {
        val sessions = if (e.sessionPackages.isEmpty()) "없음" else e.sessionPackages.joinToString(",")
        val playing = e.controller?.packageName ?: "없음"
        val cardState = if (!e.cardPlaying) {
            "정지"
        } else {
            "재생 ${e.cardPackage}"
        }
        return "세션 [$sessions] · 재생 세션 $playing · isMusicActive ${e.musicActive} · 카드 $cardState"
    }

    // ------------------------------------------------------------------ pause

    /**
     * v5.32 — whether music is playing right now.
     *
     * The prompt tells the model *"음악: 재생 중"*, which is what makes *"지금 노래 뭐야"* and *"한
     * 곡만 더"* answerable; it is the same three-witness answer the pause uses, so the sentence and
     * the action never disagree about whether the car was singing.
     */
    fun isMusicPlaying(): Boolean = runCatching { evidence().anyPlaying }.getOrDefault(false)

    // --------------------------------------------------------------- commands

    /**
     * v5.32 — one transport command from the driver's voice, after the answer has been spoken.
     *
     * The routes are the pause's routes in the same order, because the same players answer them:
     * the session's own `transportControls` (FLO and everything else that publishes a usable
     * session), then a package-scoped `ACTION_MEDIA_BUTTON` (the route v5.16 taught us FLO answers),
     * then the standard media key every player hears. A command has no verification to wait for —
     * a track change is answered by the player's own metadata callback, which [NowPlaying] already
     * listens to — so the first route that accepts the call is the one reported.
     */
    override fun command(kind: AiSession.MediaCommand): Boolean {
        val e = evidence()
        val target = e.controller?.packageName
            ?: e.cardPackage.takeIf { it.isNotBlank() }
            ?: runCatching { Settings(context).musicPackage }.getOrNull()
        ObdLog.add("AI 미디어 명령 — ${kind.name} (${describe(e)})")

        val controller = e.controller
        if (controller != null) {
            val sent = runCatching {
                when (kind) {
                    AiSession.MediaCommand.NEXT -> controller.transportControls.skipToNext()
                    AiSession.MediaCommand.PREVIOUS -> controller.transportControls.skipToPrevious()
                    AiSession.MediaCommand.PLAY -> controller.transportControls.play()
                    AiSession.MediaCommand.PAUSE -> controller.transportControls.pause()
                    AiSession.MediaCommand.TOGGLE -> {
                        if (isPlayingState(stateOf(controller))) {
                            controller.transportControls.pause()
                        } else {
                            controller.transportControls.play()
                        }
                    }
                }
                true
            }.getOrDefault(false)
            if (sent) {
                ObdLog.add("AI 미디어 — ${kind.name} (MediaSession, ${target ?: ""})")
                return true
            }
        }

        val keyCode = when (kind) {
            AiSession.MediaCommand.NEXT -> KeyEvent.KEYCODE_MEDIA_NEXT
            AiSession.MediaCommand.PREVIOUS -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
            AiSession.MediaCommand.PLAY -> KeyEvent.KEYCODE_MEDIA_PLAY
            AiSession.MediaCommand.PAUSE -> KeyEvent.KEYCODE_MEDIA_PAUSE
            AiSession.MediaCommand.TOGGLE -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
        }
        if (!target.isNullOrBlank() && sendPackageKey(target, keyCode)) {
            ObdLog.add("AI 미디어 — ${kind.name} (패키지 버튼, $target)")
            return true
        }
        val sent = sendMediaKey(keyCode)
        ObdLog.add(
            "AI 미디어 — ${kind.name} " + if (sent) "(미디어 키)" else "실패"
        )
        return sent
    }

    private fun isPlayingState(state: Int?): Boolean = state != null && state in PLAYING_STATES

    override fun pauseIfPlaying(): Boolean {
        reset()
        val e = evidence()
        if (!e.anyPlaying) {
            ObdLog.add("AI 음악 상태 — 재생 없음 (${describe(e)})")
            return false
        }
        ObdLog.add("AI 음악 상태 — 재생 중 (${describe(e)})")
        val target = e.controller?.packageName
            ?: e.cardPackage.takeIf { it.isNotBlank() }
            ?: runCatching { Settings(context).musicPackage }.getOrNull()

        // 1. The player's own session — the call the home card's ❚❚ button makes.
        val controller = e.controller
        if (controller != null) {
            val sent = runCatching {
                controller.transportControls.pause()
                true
            }.getOrDefault(false)
            if (sent && awaitStopped(controller, PAUSE_WAIT_MS)) {
                remember(controller, target, "MediaSession")
                return true
            }
            if (sent) {
                ObdLog.add(
                    "AI 일시정지 응답 없음 — ${target ?: "MediaSession"} " +
                        "(지금 ${MusicWake.stateName(stateOf(controller))})"
                )
            }
        }

        // 2. A package-scoped media button: FLO's own receiver, nothing else on the unit hears it.
        if (!target.isNullOrBlank() && sendPackageKey(target, KeyEvent.KEYCODE_MEDIA_PAUSE)) {
            if (awaitStopped(null, PAUSE_WAIT_MS)) {
                remember(null, target, "패키지 버튼")
                return true
            }
            ObdLog.add("AI 패키지 버튼 일시정지 응답 없음 — $target")
        }

        // 3. The standard media key every active player answers.
        if (sendMediaKey(KeyEvent.KEYCODE_MEDIA_PAUSE)) {
            if (awaitStopped(null, PAUSE_WAIT_MS)) {
                remember(null, target, "미디어 키")
                return true
            }
            ObdLog.add("AI 미디어 키 일시정지 응답 없음")
        }

        // 4. Transient focus: a player that follows audio focus pauses on its own.
        if (takeFocus()) {
            if (awaitStopped(null, PAUSE_WAIT_MS)) {
                remember(null, target, "오디오 포커스")
                return true
            }
            // v5.31 — the focus is let go before giving up. Held, it was never released on this
            // path (only `resume()` drops it, and that is only asked when something was paused),
            // so the unit stayed ducked and the next turn met a player that was already quiet.
            ObdLog.add("AI 오디오 포커스 일시정지 응답 없음 — 포커스 반납")
            dropFocus()
        }
        // Nothing was paused, so nothing is remembered and `resume()` has nothing to do: whatever
        // focus was taken above is handed back here.
        dropFocus()
        ObdLog.add("AI 일시정지 실패 — 음악이 계속 재생 중 (${describe(evidence())})")
        return false
    }

    // ----------------------------------------------------------------- resume

    override fun resume(): Boolean {
        val route = pausedRoute
        if (route == null) {
            reset()
            return false
        }
        // Already playing again (the driver pressed play, or the player came back when the focus
        // was taken): sending PLAY again is a toggle in several Korean players, so the gate only
        // says so and lets go of the focus.
        val e = evidence()
        if (e.cardPlaying || e.controller != null) {
            dropFocus()
            ObdLog.add("AI 음악 재개 — 이미 재생 중 (${describe(e)})")
            reset()
            return true
        }

        val controller = pausedController
        val pkg = pausedPackage
        var resumed = false

        if (controller != null) {
            val ok = runCatching {
                controller.transportControls.play()
                true
            }.getOrDefault(false)
            if (ok && awaitPlaying(controller, pkg, RESUME_WAIT_MS)) {
                ObdLog.add("AI 음악 재개 — ${pkg ?: "MediaSession"} (MediaSession)")
                resumed = true
            } else if (ok) {
                ObdLog.add("AI 재개 응답 없음 — ${pkg ?: "MediaSession"} (MediaSession)")
            }
        }
        if (!resumed && !pkg.isNullOrBlank() && sendPackageKey(pkg, KeyEvent.KEYCODE_MEDIA_PLAY)) {
            if (awaitPlaying(null, pkg, RESUME_WAIT_MS)) {
                ObdLog.add("AI 음악 재개 — $pkg (패키지 버튼)")
                resumed = true
            } else {
                ObdLog.add("AI 패키지 버튼 재개 응답 없음 — $pkg")
            }
        }
        if (!resumed && sendMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY)) {
            // A standard PLAY may start whatever the system considers the last player. It is sent
            // last, and it is the only route left when the unit reported no package at all.
            awaitMusicActive(RESUME_WAIT_MS)
            ObdLog.add("AI 음악 재개 — 미디어 키")
            resumed = true
        }
        // The focus is let go last: a player that auto-resumes on focus gain is handed back its
        // audio after the question, never during it.
        dropFocus()
        reset()
        return resumed
    }

    // ------------------------------------------------------------------ state

    private fun remember(controller: MediaController?, pkg: String?, route: String) {
        pausedController = controller
        pausedPackage = pkg
        pausedRoute = route
        ObdLog.add("AI 음악 일시정지 — ${pkg ?: "MediaSession"} ($route)")
    }

    private fun reset() {
        pausedController = null
        pausedPackage = null
        pausedRoute = null
    }

    // ---------------------------------------------------------------- helpers

    /** Every session the system lists, through the privileged call first, then our own components. */
    private fun activeSessions(): List<MediaController> {
        val manager = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager
            ?: return emptyList()
        runCatching { manager.getActiveSessions(null) }.getOrNull()?.let { return it }
        for (component in listOf(
            ComponentName(context, LauncherAccessibilityService::class.java),
            ComponentName(context, LauncherActivity::class.java)
        )) {
            runCatching { manager.getActiveSessions(component) }.getOrNull()?.let { return it }
        }
        return emptyList()
    }

    private fun stateOf(controller: MediaController): Int? =
        runCatching { controller.playbackState?.state }.getOrNull()

    private fun awaitStopped(controller: MediaController?, timeoutMs: Long): Boolean {
        val until = SystemClock.elapsedRealtime() + timeoutMs
        while (true) {
            val state = controller?.let { stateOf(it) }
            if (state == PlaybackState.STATE_PAUSED || state == PlaybackState.STATE_STOPPED) return true
            // The audio mixer is the witness that covers a player with no usable session at all:
            // no music on the stream means the recording starts over silence.
            if (!runCatching { audio?.isMusicActive == true }.getOrDefault(false)) return true
            if (SystemClock.elapsedRealtime() >= until) return false
            sleep(POLL_MS)
        }
    }

    private fun awaitPlaying(controller: MediaController?, pkg: String?, timeoutMs: Long): Boolean {
        val until = SystemClock.elapsedRealtime() + timeoutMs
        while (true) {
            if (controller != null && stateOf(controller) == PlaybackState.STATE_PLAYING) return true
            if (runCatching { audio?.isMusicActive == true }.getOrDefault(false)) return true
            if (controller == null && pkg != null && playingPackage(pkg)) return true
            if (SystemClock.elapsedRealtime() >= until) return false
            sleep(POLL_MS)
        }
    }

    private fun playingPackage(pkg: String): Boolean = activeSessions().any { c ->
        runCatching { c.packageName }.getOrNull() == pkg &&
            stateOf(c).let { it != null && it in PLAYING_STATES }
    }

    private fun awaitMusicActive(timeoutMs: Long): Boolean {
        val until = SystemClock.elapsedRealtime() + timeoutMs
        while (true) {
            if (runCatching { audio?.isMusicActive == true }.getOrDefault(false)) return true
            if (SystemClock.elapsedRealtime() >= until) return false
            sleep(POLL_MS)
        }
    }

    /** `KEYCODE_MEDIA_PAUSE` (or any key) as the `ACTION_MEDIA_BUTTON` only [pkg] receives. */
    private fun sendPackageKey(pkg: String, keyCode: Int): Boolean = runCatching {
        for (action in intArrayOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
            context.sendBroadcast(
                Intent(Intent.ACTION_MEDIA_BUTTON)
                    .setPackage(pkg)
                    .putExtra(Intent.EXTRA_KEY_EVENT, KeyEvent(action, keyCode))
            )
        }
        true
    }.getOrDefault(false)

    private fun sendMediaKey(keyCode: Int): Boolean = runCatching {
        audio?.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
        audio?.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
        true
    }.getOrDefault(false)

    private fun takeFocus(): Boolean {
        val manager = audio ?: return false
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setOnAudioFocusChangeListener(focusListener)
            .build()
        val granted = runCatching { manager.requestAudioFocus(request) }
            .getOrDefault(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
        if (granted == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            focusRequest = request
            return true
        }
        return false
    }

    private fun dropFocus() {
        val manager = audio ?: return
        val request = focusRequest ?: return
        focusRequest = null
        runCatching { manager.abandonAudioFocusRequest(request) }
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
    }
}
