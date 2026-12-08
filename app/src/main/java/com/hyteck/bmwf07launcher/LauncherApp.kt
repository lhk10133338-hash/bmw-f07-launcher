package com.hyteck.bmwf07launcher

import android.app.Application
import com.hyteck.bmwf07launcher.util.CrashLog

/**
 * v5.26 (2026-12-08) — the process's own entry point, so a fatal exception anywhere can be recorded.
 *
 * The launcher has several entry points (the activity, the settings screen, the notification
 * listener, the accessibility service, the boot receiver), and the crash of 2026-12-08 happened on
 * more than one screen. Installing the recorder here rather than in an activity means it is in place
 * before any of them, on whichever thread the exception comes from, including the OBD and 올인원
 * threads that keep running while a settings screen is in front.
 */
class LauncherApp : Application() {

    override fun onCreate() {
        super.onCreate()
        CrashLog.install(this)
        // The previous run's crash, if there was one, goes into the app's own log the first time
        // anything reads it — the settings screen's box and log then show it without a new screen.
        runCatching { CrashLog.announce() }
    }
}
