package com.hyteck.bmwf07launcher.service

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.Icon
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import android.widget.RemoteViews
import com.hyteck.bmwf07launcher.engine.Privileges
import com.hyteck.bmwf07launcher.navi.Light
import com.hyteck.bmwf07launcher.navi.NaviState
import com.hyteck.bmwf07launcher.navi.NaviTurnState
import com.hyteck.bmwf07launcher.navi.Turn

/**
 * v5.0 — listens for Naver Map's navigation notification and publishes what it says (2026-12-04).
 *
 * The home screen's top-centre card is fed from here: while Naver Map is guiding, its ongoing
 * notification carries the distance to the next manoeuvre, the instruction, and — at some
 * junctions — a traffic light with the seconds left. The card shows only while such a notification
 * is active, so the map is wide open when there is nothing to say.
 *
 * ### What is read
 *
 *  - `EXTRA_TITLE`, `EXTRA_TEXT`, `EXTRA_SUB_TEXT`, `EXTRA_BIG_TEXT`, `EXTRA_INFO_TEXT` and
 *    `EXTRA_SUMMARY_TEXT` of the notification itself;
 *  - the texts inside `contentView` / `bigContentView` (`RemoteViews`), through their reflective
 *    `mActions` list — Naver Map puts the turn line there on some versions, and a custom layout
 *    keeps it out of the extras. Every step is guarded: a platform that changes `RemoteViews`'
 *    internals only costs the card those lines, never the service.
 *  - the large icon, used as the manoeuvre picture when the app supplies one.
 *
 * ### What is never done
 *
 * The service reads no other app's notifications, stores nothing, and sends nothing anywhere; a
 * notification that is not Naver Map's is ignored, and the state is cleared when Naver Map's
 * navigation notification goes away.
 */
class NavigationListenerService : NotificationListenerService() {

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        if (sbn.packageName != PACKAGE) return
        try {
            val next = parse(sbn)
            if (next != null) NaviState.publish(next)
        } catch (t: Throwable) {
            Log.w(TAG, "navi notification not read: ${t.javaClass.simpleName}")
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        if (sbn?.packageName == PACKAGE) NaviState.clear()
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        NaviState.clear()
    }

    // ------------------------------------------------------------------ parsing

    private fun parse(sbn: StatusBarNotification): NaviTurnState? {
        val notification = sbn.notification ?: return null
        val extras: Bundle = notification.extras ?: Bundle.EMPTY

        val parts = LinkedHashSet<String>()
        fun add(key: String) {
            val value = extras.getCharSequence(key)?.toString()?.trim()
            if (!value.isNullOrEmpty()) parts.add(value)
        }
        add(Notification.EXTRA_TITLE)
        add(Notification.EXTRA_TEXT)
        add(Notification.EXTRA_SUB_TEXT)
        add(Notification.EXTRA_BIG_TEXT)
        add(Notification.EXTRA_INFO_TEXT)
        add(Notification.EXTRA_SUMMARY_TEXT)
        parts.addAll(remoteTexts(notification.contentView))
        parts.addAll(remoteTexts(notification.bigContentView))

        val all = parts.joinToString("  ")
        if (all.isBlank()) return null

        val distance = findDistance(all)
        val turn = findTurn(all)
        val light = findLight(all)
        val navigating = notification.category == Notification.CATEGORY_NAVIGATION ||
            findDistance(all) != null && (notification.flags and Notification.FLAG_ONGOING_EVENT) != 0 ||
            turn != Turn.NONE && findSeconds(all) != null
        if (!navigating) return null

        val instruction = parts
            .filter { it != distance && it.length > 1 }
            .firstOrNull { part -> TURN_WORDS.any { part.contains(it) } && !part.matches(SECONDS_ONLY) }
            ?: parts.firstOrNull { it.length > (distance?.length ?: 0) + 1 && it != distance }
            ?: ""

        return NaviTurnState(
            active = true,
            distance = distance ?: "",
            instruction = instruction.take(60),
            turn = turn,
            icon = largeIcon(notification),
            light = light.first,
            lightSeconds = light.second,
            lightAt = SystemClock.elapsedRealtime(),
            raw = all.take(240)
        )
    }

    private fun largeIcon(notification: Notification): Bitmap? {
        val extras = notification.extras ?: return null
        val direct = if (android.os.Build.VERSION.SDK_INT >= 33) {
            extras.getParcelable(Notification.EXTRA_LARGE_ICON, Bitmap::class.java)
        } else {
            @Suppress("DEPRECATION")
            extras.getParcelable(Notification.EXTRA_LARGE_ICON)
        }
        if (direct != null) return direct
        // `EXTRA_LARGE_ICON_BIG` carries an `Icon`, whose `getBitmap()` the compile-time SDK
        // stub does not expose; it is read reflectively, and a build without it simply keeps the
        // text-only card.
        val icon = if (android.os.Build.VERSION.SDK_INT >= 33) {
            extras.getParcelable(Notification.EXTRA_LARGE_ICON_BIG, Icon::class.java)
        } else {
            @Suppress("DEPRECATION")
            extras.getParcelable(Notification.EXTRA_LARGE_ICON_BIG)
        } ?: return null
        return runCatching {
            Icon::class.java.getMethod("getBitmap").invoke(icon) as? Bitmap
        }.getOrNull()
    }

    /**
     * The texts of a `RemoteViews` layout. `mActions` holds one action per `setText` call; only
     * the text ones are read, everything else is skipped.
     */
    private fun remoteTexts(views: RemoteViews?): List<String> {
        if (views == null) return emptyList()
        val result = ArrayList<String>()
        try {
            val field = RemoteViews::class.java.getDeclaredField("mActions")
            field.isAccessible = true
            val actions = field.get(views) as? List<*> ?: return result
            for (action in actions) {
                if (action == null) continue
                val name = action.javaClass.name
                if (!name.endsWith("ReflectionAction")) continue
                val methodField = action.javaClass.getDeclaredField("methodName")
                methodField.isAccessible = true
                if (methodField.get(action) != "setText") continue
                val valueField = action.javaClass.getDeclaredField("value")
                valueField.isAccessible = true
                val value = valueField.get(action)
                if (value is CharSequence) {
                    val text = value.toString().trim()
                    if (text.isNotEmpty()) result.add(text)
                }
            }
        } catch (t: Throwable) {
            Log.d(TAG, "RemoteViews not readable: ${t.javaClass.simpleName}")
        }
        return result
    }

    private fun findDistance(text: String): String? {
        val match = DISTANCE.find(text) ?: return null
        val value = match.groupValues[1]
        val unit = match.groupValues[2].lowercase()
        val shown = when {
            unit.startsWith("km") || unit.startsWith("킬로") -> "${value}km"
            else -> "${value}m"
        }
        return shown
    }

    private fun findSeconds(text: String): Int? = SECONDS.find(text)?.groupValues?.get(1)?.toIntOrNull()

    private fun findTurn(text: String): Turn = when {
        text.contains("유턴") || text.contains("유-턴") -> Turn.UTURN
        text.contains("회전교차로") || text.contains("로터리") || text.contains("라운드어바웃") ->
            Turn.ROUNDABOUT
        text.contains("좌회전") || text.contains("좌측") || text.contains("왼쪽") -> Turn.LEFT
        text.contains("우회전") || text.contains("우측") || text.contains("오른쪽") -> Turn.RIGHT
        text.contains("직진") -> Turn.STRAIGHT
        text.contains("합류") || text.contains("진입") -> Turn.MERGE
        text.contains("출구") || text.contains("IC") || text.contains("JC") ||
            text.contains("램프") -> Turn.RAMP
        text.contains("도착") -> Turn.DESTINATION
        else -> Turn.NONE
    }

    /** A light only counts when the notification names a colour or a signal and a number of seconds. */
    private fun findLight(text: String): Pair<Light?, Int> {
        val seconds = findSeconds(text) ?: return null to 0
        val hasSignal = RED_WORDS.any { text.contains(it) } || GREEN_WORDS.any { text.contains(it) } ||
            text.contains("신호등") || text.contains("교차로") || text.contains("신호")
        if (!hasSignal) return null to 0
        val light = when {
            RED_WORDS.any { text.contains(it) } -> Light.RED
            GREEN_WORDS.any { text.contains(it) } -> Light.GREEN
            else -> null
        }
        return light to seconds
    }

    companion object {
        private const val TAG = "MNNavi"

        /** The app whose navigation notification is read. */
        const val PACKAGE = "com.nhn.android.nmap"

        private val DISTANCE = Regex(
            "(\\d{1,4}(?:\\.\\d)?)\\s*(km|KM|Km|킬로미터|m|M|미터)(?![a-zA-Z])"
        )
        private val SECONDS = Regex("(\\d{1,3})\\s*(?:초|s|S|sec)")
        private val SECONDS_ONLY = Regex("^\\d{1,3}\\s*(?:초|s|S|sec)$")

        private val TURN_WORDS = listOf(
            "회전", "직진", "유턴", "좌측", "우측", "방면", "진입", "합류", "출구", "도착", "신호"
        )
        private val RED_WORDS = listOf("적색", "빨간불", "빨간", "빨강", "정지", "멈춤", "red", "RED")
        private val GREEN_WORDS = listOf("녹색", "초록불", "초록", "진행", "green", "GREEN")
    }
}

/**
 * v5.0 — whether this installation may read notifications, and the one attempt it makes to grant
 * itself that on the car unit (2026-12-04).
 *
 * On the platform-signed SystemUID build the launcher **is** the system user, so it can write the
 * secure setting that holds the enabled listener list; the service is then live from the next
 * boot without the driver touching anything. Every other installation keeps the plain Android
 * rule — the user turns it on once in the system screen, which the launcher's settings opens with
 * one button.
 */
object NotificationAccess {

    private const val ENABLED_LISTENERS = "enabled_notification_listeners"

    fun component(context: Context): ComponentName =
        ComponentName(context, NavigationListenerService::class.java)

    fun isEnabled(context: Context): Boolean {
        val flat = runCatching {
            Settings.Secure.getString(context.contentResolver, ENABLED_LISTENERS)
        }.getOrNull() ?: return false
        val me = component(context)
        return flat.split(':').any { entry ->
            ComponentName.unflattenFromString(entry.trim()) == me
        }
    }

    /** True when this build may write the listener list itself (SystemUID, platform-signed). */
    fun canSelfEnable(context: Context): Boolean =
        Privileges.isSystemUid() || Privileges.holds(context, "android.permission.WRITE_SECURE_SETTINGS")

    /**
     * Adds this launcher's listener to the enabled list when the build holds the privilege.
     * Returns true when the service is enabled afterwards. Never throws.
     */
    fun tryEnableSilently(context: Context): Boolean {
        if (isEnabled(context)) return true
        if (!canSelfEnable(context)) return false
        return try {
            val current = Settings.Secure.getString(context.contentResolver, ENABLED_LISTENERS) ?: ""
            val me = component(context).flattenToString()
            if (current.isBlank()) me else "$current:$me"
            Settings.Secure.putString(
                context.contentResolver,
                ENABLED_LISTENERS,
                if (current.isBlank()) me else "$current:$me"
            )
            isEnabled(context)
        } catch (t: Throwable) {
            Log.w("MNNavi", "listener could not be enabled: ${t.javaClass.simpleName}")
            false
        }
    }

    /** The system screen where the driver turns the listener on by hand. */
    fun openSettings(context: Context): Boolean = try {
        context.startActivity(
            android.content.Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        true
    } catch (t: Throwable) {
        false
    }
}
