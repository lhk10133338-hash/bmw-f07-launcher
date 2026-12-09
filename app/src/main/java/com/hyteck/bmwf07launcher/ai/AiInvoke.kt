package com.hyteck.bmwf07launcher.ai

import android.content.Context
import android.content.Intent
import com.hyteck.bmwf07launcher.LauncherActivity
import com.hyteck.bmwf07launcher.obd.ObdLog

/**
 * v5.32 (2026-12-09) — bringing the launcher and the assistant forward from a button.
 *
 * Two places receive the assigned key: the launcher itself while it is in front
 * ([LauncherActivity.dispatchKeyEvent]) and the accessibility service while another app is (navigation,
 * music, the unit's own screens). The second one cannot speak, so it starts this activity with
 * [EXTRA_AI_INVOKE] and [LauncherActivity] begins the turn once it is resumed.
 *
 * `NEW_TASK` is required from a service, and `SINGLE_TOP` keeps a launcher that is already running
 * from being recreated — `onNewIntent` is enough. `RESET_TASK_IF_NEEDED` brings the task forward
 * without pushing a second copy onto the unit's stack.
 */
object AiInvoke {

    /** The boolean extra that means "start a turn when you are in front". */
    const val EXTRA_AI_INVOKE = "com.hyteck.bmwf07launcher.extra.AI_INVOKE"

    fun intent(context: Context): Intent =
        Intent(context, LauncherActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
            )
            putExtra(EXTRA_AI_INVOKE, true)
        }

    /**
     * Starts the launcher for one turn. False when the platform refused (a background start on a
     * build without the overlay permission), which the caller writes into the app's log.
     */
    fun start(context: Context): Boolean = runCatching {
        context.startActivity(intent(context))
        true
    }.getOrElse { error ->
        ObdLog.add("AI 호출 키 — 실행 실패 (${error.javaClass.simpleName})")
        false
    }

    /** Starts it from a service that already holds a context, with one log line either way. */
    fun start(context: Context, label: String): Boolean {
        val ok = start(context)
        ObdLog.add("AI 호출 키 — $label " + if (ok) "(런처 호출)" else "(런처 호출 실패)")
        return ok
    }
}
