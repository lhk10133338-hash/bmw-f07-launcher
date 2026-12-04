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
 * v5.2 — the real "now playing" behind the iDrive home's media card.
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
 * them from the launcher's UI thread is exactly the kind of call v4.19 moved off it. Every read and
 * every transport request therefore runs on `MN-Media`, and only the finished [Snapshot] is posted
 * back to the main thread.
 *
 * ### Why a listener on top of the poll (v5.2)
 *
 * v5.1 read the card on a one-second timer only, so a song change or a pause sat on the screen for
 * up to a second after it happened — "음악정보 리딩이 왜이렇게 느려". Now the manager's own
 * `addOnActiveSessionsChangedListener` and each active `MediaController`'s callback are registered:
 * the moment the player changes its metadata or its playback state the card is read again, with no
 * timer in the way. The 500 ms poll stays only for the position on the bar (a metadata callback
 * does not fire while a song plays on) and as the safety net for a player that drops a callback.
 *
 * ### Permission
 *
 * `getActiveSessions(null)` and the listener without a notification-listener component both need
 * `MEDIA_CONTENT_CONTROL`. The platform-signed SystemUID build holds the permission (that is also
 * how the panes' auto-play finds FLO); a build that may not ask tries the launcher's own components
 * as listeners and finally keeps the plain poll, reporting [Snapshot.hasSession] = false, which the
 * card draws as "재생 중인 앱 없음" instead of an invented track.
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

    /** One controller and the callback registered on it; only touched on `MN-Media`. */
    private class Bound(val controller: MediaController, val callback: MediaController.Callback)

    private val bound = ArrayList<Bound>()

    private var activeListener: MediaSessionManager.OnActiveSessionsChangedListener? = null
    private var listenerManager: MediaSessionManager? = null

    /**
     * What a session tells us the moment it changes — delivered on `MN-Media`, so [read] runs on
     * the thread that owns the binder calls.
     */
    private val controllerCallback = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) {
            if (running) read()
        }

        override fun onPlaybackStateChanged(state: PlaybackState?) {
            if (running) read()
        }

        override fun onSessionDestroyed() {
            if (!running) return
            // The player went away: bind the new list and read it at once, or the card keeps the
            // dead session's title until the next poll.
            rebind(activeSessions())
            read()
        }
    }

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
        worker.post {
            attachSessionListener()
            rebind(activeSessions())
            read()
        }
        main.removeCallbacks(poll)
        main.postDelayed(poll, INTERVAL_MS)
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

    /**
     * v5.2: the session listener and every controller callback are unregistered on `MN-Media`
     * before the thread ends — `quitSafely` hands the cleanup that is already queued, so nothing is
     * left registered in the media service after the launcher goes away.
     */
    fun release() {
        stop()
        worker.post {
            detachSessionListener()
            unbindControllers()
            thread.quitSafely()
        }
    }

    // ------------------------------------------------------------- session hooks

    /**
     * Registers [activeListener] for the first component the system accepts.
     *
     * An accessibility service and the launcher activity are both components this app owns, which
     * is enough for the public API; the SystemUID build then also has `MEDIA_CONTENT_CONTROL`, and
     * the listener with no component at all is the one that works there.
     */
    private fun attachSessionListener() {
        if (activeListener != null) return
        val manager = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager
            ?: return
        val listener = MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
            if (!running) return@OnActiveSessionsChangedListener
            val sessions = controllers ?: emptyList()
            rebind(sessions)
            read(sessions)
        }
        val candidates = listOf(
            ComponentName(context, LauncherAccessibilityService::class.java),
            ComponentName(context, LauncherActivity::class.java)
        )
        for (component in candidates) {
            val ok = runCatching {
                manager.addOnActiveSessionsChangedListener(listener, component, worker)
            }.isSuccess
            if (ok) {
                activeListener = listener
                listenerManager = manager
                return
            }
        }
        val ok = runCatching {
            manager.addOnActiveSessionsChangedListener(listener, null, worker)
        }.isSuccess
        if (ok) {
            activeListener = listener
            listenerManager = manager
            return
        }
        Log.w(TAG, "active-session listener unavailable; polling only")
    }

    private fun detachSessionListener() {
        val listener = activeListener ?: return
        val manager = listenerManager ?: return
        runCatching { manager.removeOnActiveSessionsChangedListener(listener) }
        activeListener = null
        listenerManager = null
    }

    /** Drops every callback and registers on the list just handed over. `MN-Media` only. */
    private fun rebind(sessions: List<MediaController>) {
        unbindControllers()
        for (controller in sessions) {
            runCatching { controller.registerCallback(controllerCallback, worker) }
                .onSuccess { bound.add(Bound(controller, controllerCallback)) }
        }
    }

    private fun unbindControllers() {
        for (entry in bound) {
            runCatching { entry.controller.unregisterCallback(entry.callback) }
        }
        bound.clear()
    }

    // ------------------------------------------------------------------ reading

    private fun read(sessions: List<MediaController>? = null) {
        if (!running) return
        val controller = controllerOrNull(sessions ?: activeSessions())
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
            val controller = controllerOrNull(activeSessions()) ?: return@post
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
    private fun controllerOrNull(sessions: List<MediaController>): MediaController? {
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

        /**
         * v5.2 — the poll is the position bar's clock and the callbacks' safety net, not the way a
         * song change is noticed; half a second keeps the bar smooth without hunting the player.
         */
        private const val INTERVAL_MS = 500L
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
