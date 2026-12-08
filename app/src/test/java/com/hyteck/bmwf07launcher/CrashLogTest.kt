package com.hyteck.bmwf07launcher

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.hyteck.bmwf07launcher.obd.ObdLog
import com.hyteck.bmwf07launcher.util.CrashLog
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * v5.26 (2026-12-08) — the record of a fatal exception, and the line the settings screen shows.
 *
 * The user's *"계속 중단되"* of 2026-12-08 came with no stack trace at all: the car has no adb and
 * the dialog names only the app. These two tests pin what the next crash has to leave behind — the
 * exception's type and message, the thread, the frame, and the app log's tail — and that the
 * settings screen's one-line summary is built from it.
 */
@RunWith(RobolectricTestRunner::class)
class CrashLogTest {

    private fun context(): Context = ApplicationProvider.getApplicationContext()

    @Test
    fun aRecordedCrashIsReadBackWithItsTypeThreadAndFrame() {
        val context = context()
        ObdLog.clear()
        ObdLog.add("연결 완료 · BLE · vLinker BM+")
        CrashLog.install(context)
        CrashLog.record(Thread.currentThread(), IllegalStateException("boom from the car"))

        val text = CrashLog.text()
        assertNotNull("the record has to survive the crash", text)
        assertTrue(text!!.contains("error: java.lang.IllegalStateException: boom from the car"))
        assertTrue(text.contains("thread: " + Thread.currentThread().name))
        assertTrue(text.contains("at com.hyteck."))
        // The app's own log goes with it: that is where the OBD and 올인원 lines are.
        assertTrue(text.contains("연결 완료 · BLE · vLinker BM+"))

        val summary = CrashLog.summary()
        assertTrue(summary, summary.contains("IllegalStateException"))
        assertTrue(summary, summary.contains("boom from the car"))
        // The settings screen's box carries one line and the frame under it, nothing more.
        assertTrue(summary.lines().size <= 2)
    }

    /** An exception whose message carries `%` must not turn the record into a formatter crash. */
    @Test
    fun aPercentInTheMessageIsKeptAsText() {
        val context = context()
        CrashLog.install(context)
        CrashLog.record(Thread.currentThread(), RuntimeException("연료 68% · 47.5L"))
        val text = CrashLog.text() ?: ""
        assertTrue(text.contains("연료 68% · 47.5L"))
    }

    /** No record is no line: the box is the v5.25 one on a build that has not crashed. */
    @Test
    fun withoutARecordTheSummaryIsEmpty() {
        val context = context()
        val file = java.io.File(context.filesDir, "last_crash.txt")
        if (file.exists()) file.delete()
        // install() is what tells the object which directory to read.
        CrashLog.install(context)
        assertTrue(CrashLog.summary().isEmpty())
    }
}
