package com.hyteck.bmwf07launcher.media

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.Log
import com.hyteck.bmwf07launcher.LauncherActivity
import com.hyteck.bmwf07launcher.data.Settings
import com.hyteck.bmwf07launcher.service.LauncherAccessibilityService

/**
 * v5.0 — the real "now playing" behind the iDrive home's media card.
 *
 * The card shows what is actually playing, not a fixed picture: the active `MediaSession`'s own
 * album art, title and artist, its position on the bar, and the `<<` / `||` / `>>` buttons drive
 * that same session through `MediaController.transportControls`.
 *
 * ### Why a thread of its own
 *
 * `MediaSessionManager.getActiveSessions`, `controller.metadata` and `playbackState` are binder
 * calls into the media service and into the player's process; the player answers when its main
 * thread gets to it — the thread that is busy while it loads a song or the unit boots. Reading
 * them once a second from the launcher's UI thread is exactly the kind of call v4.19 moved off
 * it. Every read and every transport request therefore runs on `MN-Media`, and only the finished
 * [Snapshot] is posted back to the main thread.
 *
 * ### Permission
 *
 * `getActiveSessions(null)` needs `MEDIA_CONTENT_CONTROL` or a notification listener. The
 * platform-signed SystemUID build holds the permission (that is also how the panes' auto-play
 * finds FLO); a build that may not ask tries the launcher's own components as listeners and
 * finally reports [Snapshot.hasSession] = false, which the card draws as "재생 중인 앱 없음"
 * instead of an invented track.
 */
class NowPlaying(private val context: Context) {

    data class Snapshot(
        val app: String = "",
        val packageName: String = "",
        val title: String = "",
        val artist: String = "",
        val art: Bitmap? = null,
        val playing: Boolean = false,
        val positionMs: Long = 0L,
        val durationMs: Long = 0L,
        val hasSession: Boolean = false
    )

    /** Called on the main thread whenever anything on the card would change. */
    var onChanged: ((Snapshot) -> Unit)? = null

    private var snapshot = Snapshot()

    private val main = Handler(Looper.getMainLooper())
    private val thread = HandlerThread("MN-Media").apply { start() }
    private val worker = Handler(thread.looper)

    private var running = false

    /** The track the cached art belongs to, so the bitmap is fetched once per song. */
    private var artKey: String? = null
    private var art: Bitmap? = null

    private val poll = object : Runnable {
        override fun run() {
            if (!running) return
            worker.post { read() }
            main.postDelayed(this, INTERVAL_MS)
        }
    }

    fun start() {
        if (running) return
        running = true
        main.removeCallbacks(poll)
        main.post(poll)
    }

    fun stop() {
        running = false
        main.removeCallbacks(poll)
    }

    /** The last snapshot, for a screen that is being built right now. */
    fun current(): Snapshot = snapshot

    fun toggle() = send { controller ->
        val state = runCatching { controller.playbackState?.state }.getOrNull()
        if (state != null && state in PLAYING_STATES) {
            controller.transportControls.pause()
        } else {
            controller.transportControls.play()
        }
    }

    fun next() = send { it.transportControls.skipToNext() }

    fun previous() = send { it.transportControls.skipToPrevious() }

    /** Reads once now instead of waiting for the next poll (a button was pressed). */
    fun refresh() {
        if (!running) return
        worker.post { read() }
    }

    fun release() {
        stop()
        thread.quitSafely()
    }

    // ------------------------------------------------------------------ reading

    private fun read() {
        val controller = controllerOrNull()
        if (controller == null) {
            publish(Snapshot())
            return
        }
        val metadata = runCatching { controller.metadata }.getOrNull()
        val state = runCatching { controller.playbackState }.getOrNull()
        val pkg = controller.packageName ?: ""
        val title = metadata?.getString(MediaMetadata.METADATA_KEY_TITLE)
            ?: metadata?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
            ?: ""
        val artist = metadata?.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?: metadata?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
            ?: metadata?.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE)
            ?: ""
        val key = "$pkg|$title"
        if (key != artKey) {
            artKey = key
            art = runCatching {
                metadata?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                    ?: metadata?.getBitmap(MediaMetadata.METADATA_KEY_ART)
                    ?: metadata?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
            }.getOrNull()
        }
        val playing = state != null &&
            state.state in PLAYING_STATES &&
            state.state != PlaybackState.STATE_BUFFERING
        val position = state?.position ?: 0L
        val duration = metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L
        publish(
            Snapshot(
                app = appLabel(pkg),
                packageName = pkg,
                title = title.ifBlank { appLabel(pkg) },
                artist = artist,
                art = art,
                playing = playing,
                positionMs = position.coerceAtLeast(0L),
                durationMs = duration.coerceAtLeast(0L),
                hasSession = true
            )
        )
    }

    private fun publish(next: Snapshot) {
        main.post {
            val previous = snapshot
            snapshot = next
            val same = previous.copy(art = null) == next.copy(art = null) &&
                previous.art === next.art
            if (!same) onChanged?.invoke(next)
        }
    }

    private fun send(work: (MediaController) -> Unit) {
        worker.post {
            val controller = controllerOrNull() ?: return@post
            try {
                work(controller)
            } catch (t: Throwable) {
                Log.w(TAG, "transport request refused: ${t.javaClass.simpleName}")
            }
            main.postDelayed({ if (running) worker.post { read() } }, TOGGLE_SETTLE_MS)
        }
    }

    /**
     * The session the card shows: the one playing, else the launcher's chosen music app, else the
     * first session that has something to say. A paused player stays on the card (its title is
     * what the driver expects to see), it simply shows the paused state.
     */
    private fun controllerOrNull(): MediaController? {
        val sessions = activeSessions()
        if (sessions.isEmpty()) return null
        sessions.firstOrNull { controller ->
            val state = runCatching { controller.playbackState?.state }.getOrNull()
            state != null && state in PLAYING_STATES
        }?.let { return it }
        val preferred = Settings(context).musicPackage
        if (preferred != null) {
            sessions.firstOrNull { it.packageName == preferred }?.let { return it }
        }
        return sessions.firstOrNull { controller ->
            runCatching { controller.metadata }.getOrNull() != null
        } ?: sessions.first()
    }

    private fun activeSessions(): List<MediaController> {
        val manager = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager
            ?: return emptyList()
        runCatching { manager.getActiveSessions(null) }.getOrNull()?.let { return it }
        val components = arrayOf(
            ComponentName(context, LauncherAccessibilityService::class.java),
            ComponentName(context, LauncherActivity::class.java)
        )
        for (component in components) {
            runCatching { manager.getActiveSessions(component) }.getOrNull()?.let { return it }
        }
        return emptyList()
    }

    private fun appLabel(pkg: String): String = try {
        val pm = context.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    } catch (t: Throwable) {
        pkg
    }

    companion object {
        private const val TAG = "MNMedia"
        private const val INTERVAL_MS = 1_000L
        private const val TOGGLE_SETTLE_MS = 350L

        private val PLAYING_STATES = intArrayOf(
            PlaybackState.STATE_PLAYING,
            PlaybackState.STATE_BUFFERING,
            PlaybackState.STATE_CONNECTING,
            PlaybackState.STATE_FAST_FORWARDING,
            PlaybackState.STATE_REWINDING
        )
    }
}
