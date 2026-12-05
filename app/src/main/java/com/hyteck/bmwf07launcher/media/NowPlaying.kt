package com.hyteck.bmwf07launcher.media

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadata
import android.net.Uri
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
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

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

    /**
     * v5.3 — how many cover-URI fetches this song has already had. A player may publish its cover
     * only as a URI, and a URI that cannot be read must not be fetched on every 500 ms poll.
     */
    private var artUriTries = 0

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
     * Registers [activeListener] for the first listener the system accepts.
     *
     * v5.10 (2026-12-05): the no-component listener is tried **first**. On the platform-signed
     * SystemUID build the app holds `MEDIA_CONTENT_CONTROL`, and that is the registration the
     * media service answers without asking who is listening; it is also the one a player's own
     * session changes reach without an extra hop. Until v5.9 the launcher's own components were
     * tried before it, so on this unit the listener could be held by a component that has no such
     * privilege — the session list then went stale, and a song change was noticed only by the
     * 500 ms poll, which is what the user saw as *"음악정보가 바로 안 바뀐다"*.
     *
     * A build that may not ask falls back to its own components, which is enough for the public
     * API (the accessibility service and the launcher activity are both this app's), and finally
     * keeps the plain poll.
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
        // v5.10: the SystemUID path first — no component, no notification listener needed.
        val privileged = runCatching {
            manager.addOnActiveSessionsChangedListener(listener, null, worker)
        }.isSuccess
        if (privileged) {
            activeListener = listener
            listenerManager = manager
            Log.i(TAG, "active-session listener: no component (MEDIA_CONTENT_CONTROL)")
            return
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
                Log.i(TAG, "active-session listener: ${component.className}")
                return
            }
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
            // A new song: the old cover goes with it, never shown under another title while the
            // new one is still on its way.
            artKey = key
            art = null
            artUriTries = 0
        }
        // v5.3 — the player publishes the metadata first and the cover a moment later, so a song
        // whose art is still null is asked again on every read (a local lookup, cheap); only the
        // URI fetch is counted, so a cover that never arrives is not fetched forever.
        if (art == null) {
            art = bitmapArt(metadata)
            if (art == null && artUriTries < ART_URI_TRIES) {
                artUriTries++
                art = uriArt(metadata)
            }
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

    /**
     * The cover as a bitmap in the metadata — what most players still publish.
     *
     * All three bitmap keys are tried, because which one a player sets is up to the player (FLO
     * sets `ALBUM_ART`, some web-view players only `DISPLAY_ICON`).
     */
    private fun bitmapArt(metadata: MediaMetadata?): Bitmap? {
        if (metadata == null) return null
        return runCatching {
            metadata.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                ?: metadata.getBitmap(MediaMetadata.METADATA_KEY_ART)
                ?: metadata.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
        }.getOrNull()
    }

    /**
     * The cover a player publishes only as a URI (v5.3).
     *
     * `content://` and `file://` are opened through the content resolver; `http(s)://` with a two
     * second timeout. The first network failure ends this attempt — every later key would be the
     * same cover — and [artUriTries] caps the attempts per song, so a player whose URI never
     * resolves costs two tries and then nothing.
     */
    private fun uriArt(metadata: MediaMetadata?): Bitmap? {
        if (metadata == null) return null
        for (key in ART_URI_KEYS) {
            val text = runCatching { metadata.getString(key) }.getOrNull() ?: continue
            if (text.isBlank()) continue
            val network = text.startsWith("http", true)
            val bitmap = decodeArt(text)
            if (bitmap != null) return bitmap
            if (network) return null
        }
        return null
    }

    private fun decodeArt(text: String): Bitmap? = try {
        val uri = Uri.parse(text)
        when (uri.scheme?.lowercase(Locale.US)) {
            "content", "file" ->
                context.contentResolver.openInputStream(uri)?.use { decodeCover(it.readBytes()) }

            "http", "https" -> httpArt(text)
            else -> null
        }
    } catch (t: Throwable) {
        Log.w(TAG, "cover unreadable (${t.javaClass.simpleName})")
        null
    }

    private fun httpArt(text: String): Bitmap? {
        val connection = (URL(text).openConnection() as HttpURLConnection).apply {
            connectTimeout = ART_TIMEOUT_MS
            readTimeout = ART_TIMEOUT_MS
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "BMW-MN-Launcher")
        }
        return try {
            if (connection.responseCode !in 200..299) return null
            connection.inputStream.use { decodeCover(it.readBytes()) }
        } catch (t: Throwable) {
            Log.w(TAG, "cover download failed (${t.javaClass.simpleName})")
            null
        } finally {
            connection.disconnect()
        }
    }

    /** Decodes a cover at a size the card can use, never the full-resolution file. */
    private fun decodeCover(bytes: ByteArray): Bitmap? {
        if (bytes.isEmpty() || bytes.size > ART_MAX_BYTES) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val options = BitmapFactory.Options().apply {
            inSampleSize = coverSample(bounds.outWidth, bounds.outHeight)
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    }

    private fun coverSample(width: Int, height: Int): Int {
        var sample = 1
        var w = width
        var h = height
        while (w / 2 >= ART_MAX_PX && h / 2 >= ART_MAX_PX) {
            w /= 2
            h /= 2
            sample *= 2
        }
        return sample
    }

    /**
     * Hands the finished snapshot to the card.
     *
     * v5.10 (2026-12-05): the delivery is main-thread-explicit. `read` runs on `MN-Media`, and the
     * launcher's screens are plain `View`s whose `setNowPlaying` calls `invalidate()`; calling that
     * from another thread is not a redraw the system promises. The snapshot therefore always
     * reaches `onChanged` on the main thread — directly when the caller already is there (a
     * controller callback delivered on the main looper, a button's own `refresh`), posted when it
     * is not — so `IdriveHomeView` and `SportClusterView` are repainted by the thread that owns
     * them.
     */
    private fun publish(next: Snapshot) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            applySnapshot(next)
        } else {
            main.post { applySnapshot(next) }
        }
    }

    private fun applySnapshot(next: Snapshot) {
        val previous = snapshot
        snapshot = next
        val same = previous.copy(art = null) == next.copy(art = null) &&
            previous.art === next.art
        if (!same) onChanged?.invoke(next)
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

        /** v5.3 — cover URIs a player publishes instead of a bitmap. */
        private val ART_URI_KEYS = arrayOf(
            MediaMetadata.METADATA_KEY_ALBUM_ART_URI,
            MediaMetadata.METADATA_KEY_ART_URI,
            MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI
        )

        /** How many URI fetches one song gets before the card settles for the placeholder. */
        private const val ART_URI_TRIES = 2

        /** A cover that takes longer than this is not worth the card's next update. */
        private const val ART_TIMEOUT_MS = 2000

        /** The card draws its art at 140 design px; a 320 px cover is sharp and small. */
        private const val ART_MAX_PX = 320

        /** Refuse an absurd download rather than hold the media thread on it. */
        private const val ART_MAX_BYTES = 4 * 1024 * 1024

        private val PLAYING_STATES = intArrayOf(
            PlaybackState.STATE_PLAYING,
            PlaybackState.STATE_BUFFERING,
            PlaybackState.STATE_CONNECTING,
            PlaybackState.STATE_FAST_FORWARDING,
            PlaybackState.STATE_REWINDING
        )
    }
}
