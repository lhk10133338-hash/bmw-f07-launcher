package com.hyteck.bmwf07launcher.util

import android.content.Context
import android.os.Build
import android.util.Log
import com.hyteck.bmwf07launcher.BuildConfig
import com.hyteck.bmwf07launcher.obd.ObdLog
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * v5.26 (2026-12-08) — the launcher's own record of a fatal exception.
 *
 * The user's report of 2026-12-08 was *"계속 중단되"*: on v5.25 the app went down within seconds of
 * the car coming up, on the home screen and on the settings screen alike, and nothing on the screen
 * said which thread or which line. The car has no adb, so the stack trace of a crash was simply lost
 * — the dialog names the app and nothing else.
 *
 * This object installs one handler in front of the platform's, writes what the platform would have
 * thrown away, and hands the crash back to it (the "앱이 중지됨" dialog and the process restart are
 * unchanged: an exception on the main thread leaves the launcher in a state it cannot vouch for, so
 * the app still goes down — it just leaves a note first):
 *
 *  - **where** — the file is `files/last_crash.txt` in the app's own storage, which needs no
 *    permission and survives a restart of the app, so the next version can read it;
 *  - **and on the card** — the same text is copied to
 *    `/storage/emulated/0/Download/bmw_launcher_crash.txt` when that directory can be written (the
 *    platform-signed build on this unit holds MANAGE_EXTERNAL_STORAGE, so it usually can), which is
 *    the file the driver can open, or send, without any tool;
 *  - **with context** — the time, the build's version name and code, the thread, the whole exception
 *    chain with its causes, and the tail of the app's own log ([ObdLog]) from just before it, which
 *    is where the OBD, 올인원 and music lines are.
 *
 * The next start announces it: [announce] puts one line in that same log (so the settings screen's
 * fixed box and log show it) and keeps [summary] for the box's top line.
 */
// The context kept here is the application's own, for the life of the process: the handler that
// writes the record has to work after every activity is gone, which is exactly when it runs.
@android.annotation.SuppressLint("StaticFieldLeak")
object CrashLog {

    private const val TAG = "MNCrash"

    /** The copy inside the app's own storage: always writable, always readable next start. */
    private const val INTERNAL_NAME = "last_crash.txt"

    /** The copy the driver can open or send: Download, when this build may write there. */
    private const val DOWNLOAD_DIR = "/storage/emulated/0/Download"
    private const val DOWNLOAD_NAME = "bmw_launcher_crash.txt"

    /** Frames written: enough for a cause chain to reach the launcher's own code. */
    private const val MAX_FRAMES = 80

    /** Lines of the app's own log that go with the trace. */
    private const val LOG_LINES = 30

    @Volatile
    private var installed = false

    /** True while a crash is being written, so a failure here cannot start a second crash. */
    @Volatile
    private var recording = false

    @Volatile
    private var app: Context? = null

    /**
     * Installs the handler once per process. Safe to call from every entry point.
     *
     * The platform's own handler is kept and called last: it is what shows the dialog and lets the
     * system restart the home app, and this object only adds a record before it.
     */
    fun install(context: Context) {
        app = context.applicationContext
        synchronized(this) {
            if (installed) return
            installed = true
        }
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        val mine = Thread.UncaughtExceptionHandler { thread, error ->
            runCatching { record(thread, error) }
            previous?.uncaughtException(thread, error)
                ?: run {
                    Log.e(TAG, "uncaught on " + thread.name, error)
                    android.os.Process.killProcess(android.os.Process.myPid())
                }
        }
        Thread.setDefaultUncaughtExceptionHandler(mine)
        Log.i(TAG, "crash recorder installed")
    }

    /** The whole record of the last crash, or null when there has not been one. */
    fun text(): String? {
        val context = app ?: return null
        return runCatching {
            val file = File(context.filesDir, INTERNAL_NAME)
            if (!file.exists()) null else file.readText().ifBlank { null }
        }.getOrNull()
    }

    /**
     * One line for the settings screen's fixed box: when it happened and the exception's own name.
     *
     * Empty when there is no record, so the box is the v5.25 one on a build that has not crashed.
     */
    fun summary(): String {
        val text = text() ?: return ""
        val time = text.lineSequence().firstOrNull { it.startsWith(TIME_KEY) }
            ?.removePrefix(TIME_KEY)?.trim()
        val type = text.lineSequence().firstOrNull { it.startsWith(ERROR_KEY) }
            ?.removePrefix(ERROR_KEY)?.trim()
        if (type.isNullOrBlank()) return ""
        val where = text.lineSequence()
            .firstOrNull { it.trimStart().startsWith("at com.hyteck.") }
            ?.trim()
        val whenText = if (time.isNullOrBlank()) "" else " @ " + time
        val head = "최근 크래시: " + type.take(120) + whenText
        return if (where.isNullOrBlank()) head else head + "\n" + where
    }

    /**
     * Puts the last crash into the app's own log once per start, so the settings screen's log (and
     * the copy of it the driver photographs) carries it without any new screen.
     */
    fun announce() {
        val text = text() ?: return
        val summary = summary()
        if (summary.isBlank()) return
        ObdLog.add("⚠ " + summary.replace('\n', ' ').take(300))
        val cause = text.lineSequence()
            .dropWhile { !it.startsWith(ERROR_KEY) }
            .drop(1)
            .dropWhile { it.isBlank() || it.startsWith("caused by") }
            .firstOrNull { it.trimStart().startsWith("at ") }
        if (cause != null) ObdLog.add("   " + cause.trim().take(160))
    }

    // ------------------------------------------------------------------ writing

    private const val TIME_KEY = "time:"
    private const val ERROR_KEY = "error:"

    /**
     * Writes the record. Every step is guarded: this runs while the process is already dying, and a
     * second exception here would replace the user's real cause with a logging one.
     *
     * Internal rather than private so a test can write one without taking the test's process down
     * through the handler chain.
     */
    internal fun record(thread: Thread, error: Throwable) {
        if (recording) return
        recording = true
        try {
            val context = app
            val body = buildString {
                appendLine("==== BMW MN-Launcher crash ====")
                appendLine("$TIME_KEY ${stamp()}")
                appendLine("build: v" + BuildConfig.VERSION_NAME + " (" + BuildConfig.VERSION_CODE + ")" +
                    " · " + BuildConfig.APPLICATION_ID)
                appendLine(
                    "device: " + Build.MANUFACTURER + " " + Build.MODEL +
                        " · Android " + Build.VERSION.RELEASE + " (SDK " + Build.VERSION.SDK_INT + ")"
                )
                appendLine("thread: " + thread.name + " (id " + thread.id + ")")
                val message = error.message?.takeIf { it.isNotBlank() } ?: "(메시지 없음)"
                appendLine(ERROR_KEY + " " + error.javaClass.name + ": " + message.take(400))
                appendLine("trace:")
                for (line in traceOf(error)) appendLine(line)
                appendLine()
                appendLine("--- app log (마지막 " + LOG_LINES + "줄) ---")
                runCatching { ObdLog.snapshot().takeLast(LOG_LINES) }
                    .getOrDefault(emptyList())
                    .forEach { appendLine(it) }
                appendLine("==== end ====")
            }
            Log.e(TAG, "fatal crash recorded:\n$body")
            if (context != null) {
                runCatching {
                    File(context.filesDir, INTERNAL_NAME).writeText(body)
                }
                val download = runCatching {
                    val dir = File(DOWNLOAD_DIR)
                    if (!dir.isDirectory) return@runCatching false
                    File(dir, DOWNLOAD_NAME).writeText(body)
                    true
                }.getOrDefault(false)
                if (!download) {
                    Log.w(TAG, "Download copy not written; internal copy only")
                }
            }
        } catch (t: Throwable) {
            Log.e(TAG, "crash record failed", t)
        } finally {
            recording = false
        }
    }

    private fun traceOf(error: Throwable): List<String> {
        val writer = StringWriter()
        PrintWriter(writer).use { error.printStackTrace(it) }
        return writer.toString().lineSequence()
            .filter { it.isNotBlank() }
            .take(MAX_FRAMES)
            .toList()
    }

    private fun stamp(): String {
        val format = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        format.timeZone = TimeZone.getDefault()
        return format.format(Date())
    }
}
