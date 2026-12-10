package com.hyteck.bmwf07launcher.ai

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import com.hyteck.bmwf07launcher.data.AppRepository
import com.hyteck.bmwf07launcher.data.Settings
import java.util.concurrent.atomic.AtomicBoolean

/**
 * v5.29 (2026-12-08) — the launcher's half of the AI: one thread, one turn at a time.
 *
 * Everything that can block lives on `MN-AI` — the TTS engine's start-up, the recording, the HTTP
 * call to Google, the ±1 s waits while a player pauses — so the home screen's 60 fps orb is never
 * asked to wait for any of it. The screen is told about phases and the outcome on the main thread.
 *
 * One turn at a time ([busy]): a second tap while the first question is being recorded or answered
 * is logged and ignored, instead of two recordings fighting over one microphone.
 */
class AiAssistant(
    context: Context,
    private val carState: () -> AiCarState,
    private val onPhase: (AiSession.Phase, String?) -> Unit,
    private val onLevel: (Float) -> Unit,
    private val onOutcome: (AiSession.Outcome) -> Unit,
    /**
     * v5.30 — the launcher's media card, the third opinion on whether music is playing before the
     * orb asks its question (see [AiMediaGate]). Null when there is no launcher screen.
     */
    musicCard: () -> com.hyteck.bmwf07launcher.media.NowPlaying.Snapshot? = { null },
    /**
     * v5.32 — the launcher's own screens and map pane, so the assistant can change the screen and
     * hand a destination to the navigation app. Null when there is no running launcher screen, and
     * then the actions that need one answer "그건 지금 할 수 없어".
     */
    private val screens: AiActionExecutor.Screens? = null
) {

    private val appContext = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val thread = HandlerThread("MN-AI").apply { start() }
    private val worker = Handler(thread.looper)

    private val recorder = AiRecorder(appContext)
    /**
     * v5.33 — the sentence is spoken by Gemini itself; the key is read per answer so one typed in
     * the settings screen is used on the next turn. v5.34 — the voice is read the same way, so the
     * driver can switch `Zephyr`/`Leda`/`Aoede`/`Kore` in the car and hear it on the next answer.
     */
    private val speaker = AiSpeaker(
        appContext,
        geminiKey = { AiKey.effective(appContext) },
        voice = { Settings(appContext).aiVoice }
    )
    private val media = AiMediaGate(appContext, musicCard)

    /**
     * v5.32 — the Android half of the assistant's actions. Built once: it reads the settings (the
     * navi app), the launcher's app list and the screens, all of which are already in this process.
     */
    private val actuator: AiActionExecutor? = screens?.let { sink ->
        AiActionExecutor(
            context = appContext,
            settings = Settings(appContext),
            repo = AppRepository(appContext),
            screens = sink
        )
    }

    private val busy = AtomicBoolean(false)

    init {
        // The orb's listening ring follows the microphone, not a sine wave.
        recorder.onLevel = { level -> main.post { onLevel(level) } }
    }

    /** Starts one turn with the key the settings screen holds (or the built-in default). */
    fun startTurn() {
        if (!busy.compareAndSet(false, true)) {
            com.hyteck.bmwf07launcher.obd.ObdLog.add("AI 이미 진행 중 — 이번 호출 무시")
            return
        }
        val key = AiKey.effective(appContext)
        // v5.31 — a post to a looper that is already quitting is dropped, and the `finally` inside
        // it would never run: `busy` stayed true for the rest of the process and every later tap
        // was ignored ("계속 똑같이 안 들리는 것 같아" is one way that reads from the driver's seat).
        val posted = worker.post {
            try {
                val session = AiSession.forCar(
                    recorder = recorder,
                    llm = Gemini(key.orEmpty()),
                    speaker = speaker,
                    media = media,
                    carState = carState,
                    apiKey = key,
                    log = { line -> com.hyteck.bmwf07launcher.obd.ObdLog.add(line) },
                    actuator = actuator,
                    screen = { screens?.currentScreen() },
                    playing = { screens != null && media.isMusicPlaying() }
                )
                session.onPhase = { phase, text -> main.post { onPhase(phase, text) } }
                val outcome = session.run()
                main.post { onOutcome(outcome) }
            } catch (t: Throwable) {
                com.hyteck.bmwf07launcher.obd.ObdLog.add("AI 실행 실패 — ${t.javaClass.simpleName}")
                main.post { onPhase(AiSession.Phase.IDLE, null) }
            } finally {
                busy.set(false)
            }
        }
        if (!posted) {
            busy.set(false)
            com.hyteck.bmwf07launcher.obd.ObdLog.add("AI 스레드 종료됨 — 이번 호출 무시")
        }
    }

    /** True while a question is being listened to, answered or spoken. */
    fun isBusy(): Boolean = busy.get()

    /** The TTS line for the settings screen (engines the unit reports, Korean available or not). */
    fun ttsLine(): String = speaker.describe()

    /** Stops the speech and the thread — called from the activity's `onDestroy`. */
    fun shutdown() {
        main.post { speaker.shutdown() }
        thread.quitSafely()
    }
}
