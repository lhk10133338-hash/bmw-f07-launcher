package com.hyteck.bmwf07launcher.obd

import android.util.Log
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale

/**
 * v4.20 — the small in-app log the user asked for: *"실차에서 왜 안 붙는지 또는 잘 붙었는지
 * 사용자가 바로 눈으로 확인하고 스크린샷 찍어줄 수 있도록"*.
 *
 * It is a fixed-size ring on the OBD thread (never on the main thread), so the settings screen can
 * print it at any time without a lock held during I/O. The same lines also go to logcat under
 * `MNOBD`, which keeps a full-session record for a `logcat` dump when the box is on the bench.
 */
object ObdLog {

    private const val TAG = "MNOBD"
    private const val MAX_LINES = 120

    private val lines = ArrayDeque<String>(MAX_LINES)
    private val stamp = SimpleDateFormat("HH:mm:ss", Locale.US)

    @Synchronized
    fun add(message: String) {
        val line = "${stamp.format(Date())} $message"
        lines.addLast(line)
        while (lines.size > MAX_LINES) lines.removeFirst()
        // A long message (a full AT response) is split so logcat stays readable.
        Log.i(TAG, message.take(400))
    }

    @Synchronized
    fun snapshot(): List<String> = ArrayList(lines)

    @Synchronized
    fun clear() = lines.clear()
}
