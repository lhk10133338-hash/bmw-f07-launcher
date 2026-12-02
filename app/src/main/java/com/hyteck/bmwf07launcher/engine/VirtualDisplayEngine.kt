package com.hyteck.bmwf07launcher.engine

import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.graphics.Point
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import com.hyteck.bmwf07launcher.data.Settings
import com.hyteck.bmwf07launcher.shizuku.ShizukuBridge
import com.hyteck.bmwf07launcher.touch.SystemTouchInjector
import com.hyteck.bmwf07launcher.util.dp
import kotlin.math.abs

/**
 * Renders both apps inside the launcher window: each pane owns a virtual display that is
 * drawn into a SurfaceView, so the two apps really are two windows of this launcher.
 *
 * ## v4.5 — a pane's display is replaced, never re-pointed (2026-11-26)
 *
 * The car unit reported this for every version from v4.0 to v4.4: both panes draw on a fresh start,
 * the moment the split ratio moves the left pane stays black, and going into the launcher's own
 * settings screen and coming back blacks out both — while killing and restarting the launcher puts
 * the picture back, every time.
 *
 * The last part is the whole diagnosis: **a display this firmware has just created draws, and a
 * display that is asked to follow our SurfaceView afterwards does not.** AOSP v4.5's own
 * `VirtualDisplayAdapter` says the same thing at a lower level: `setSurfaceLocked` only records a
 * pending change and `resizeLocked`only records a pending size; both are flushed into one
 * `SurfaceControl.Transaction` on the *display* (`setDisplaySurface` / `setDisplaySize`), and on
 * this head unit's SurfaceFlinger the display that was created against surface A keeps drawing
 * into A' geometry and never picks up a new binding. CarCar Launcher never hits it because it
 * never reuses a surface: for every size change `La8/c0.b()` throws the old Flutter surface into a
 * pending list, makes a **new** one, calls `setSurface(new)` and only then `resize()`.
 *
 * A native `SurfaceView` cannot mint a new surface on demand, so v4.5 does what the user confirmed
 * works — it creates the display again:
 *
 *  1. A pane's rectangle or surface changed → wait until the layout has settled (a divider drag
 *     makes dozens of passes per second, and only the final rectangle is worth a display).
 *  2. Create a **new** display at that rectangle, on the pane's current surface.
 *  3. Move the app's root task onto it with [TaskMover] (`moveRootTaskToDisplay`, the call behind
 *     `am display move-stack`), so a navigation route or a player keeps running; when the platform
 *     refuses, start the app on the new display instead.
 *  4. Release the old display.
 *
 * Nothing is ever detached from a display that stays alive, and no display is resized in place.
 *
 * ## v4.6 — a ratio change no longer takes the whole screen's touch with it (2026-11-26)
 *
 * The car unit tested v4.5 and reported: "전보다는 좋아졌어 그런데 화면비율 변경이 들어가면 화면전체가
 * 터치가 안되는 문제가있어. 물론 껏다키면 다시동작해". A ratio change moves *both* panes, so both
 * displays were replaced at once, each of them while the launcher's main thread was also doing the
 * touch injection of the pane underneath the finger (see
 * [com.hyteck.bmwf07launcher.touch.SystemTouchInjector]). Two display transactions, a task move and
 * a release on top of a binder call that waits for exactly those transactions is what the input
 * dispatcher stalls on, and the launcher's main thread is where the stall landed.
 *
 * v4.6 handles it on both sides of that:
 *
 *  - the touch injection is copied on the main thread and delivered on a thread of its own, so no
 *    platform call in the touch path can ever block the thread a finger arrives on;
 *  - only **one** pane's display is replaced at a time ([swapping]); the other pane waits its turn
 *    (250 ms), so a ratio change no longer puts two display transactions in flight together;
 *  - the old displays are released one at a time, a moment apart ([retire]), instead of both at
 *    the same instant.
 *
 * The extra few hundred milliseconds are invisible (the app is already on its new display); the
 * stall was not.
 *
 * ## v4.8 — a pane comes back after *any* window has taken the screen (2026-11-27)
 *
 * The car unit reported on v4.6: "4.6에서 후진을 넣으면 화면이 카메라로바뀌거든 근데 끝나고 다시 런쳐로
 * 돌아가는데 이때 화면이 모두 까매.계속 반복" — and then, asked which screen: "후진이 문제는 아닌것같고
 * 다른 화면에서 다시 복귀하면 다 그런것같아". It is not the camera: every return from a window in
 * front of this launcher left both panes black.
 *
 * While another window covers this launcher the pane SurfaceViews lose their surface
 * (`surfaceDestroyed`) and get a new one on the way back, but the display a pane created is still
 * bound to the old BufferQueue — the binding this firmware never picks up again (see v4.5) — and
 * nothing on the way back replaced it:
 *
 *  - [resume] — the one call made for a return — *skipped* a pane whose surface had been reported
 *    lost ([surfaceLost]) without looking at it, exactly the pane that needed a new display, and it
 *    never checked the surface at all, so a pane whose surface came back before that call was left
 *    on its dead binding;
 *  - `LauncherActivity.onResume()` only asked for [resume] on a return from the launcher's own
 *    screens (the v3.2 free-form guard), so a return from the camera or any other app never
 *    reached this class at all.
 *
 * v4.8 makes the return a path of its own ([repairPane]):
 *
 *  1. Every return looks at each pane's *current* surface and display instead of trusting a
 *     callback or a flag: a surface the display is not bound to, a reported surface loss, or a
 *     display the platform no longer lists all mean the pane gets a new display.
 *  2. The app is woken on that new display. Moving its root task keeps the app's state, but an
 *     activity that was stopped while it was behind another window draws nothing until it is
 *     resumed, so the activity that is on top of its task is brought to the front
 *     ([wakeOnDisplay]); the app's own main activity is only a fallback, because re-ordering that
 *     one would move a route or a player off the screen.
 *  3. A pane that is already drawing is only checked for its app's task and left alone, and every
 *     step is retried a few times, because a launcher that returns is laid out and shown only
 *     after `onResume` has already run.
 *
 * ## v4.10 — a return from another window takes the same road as a ratio change (2026-11-27)
 *
 * The car unit tested v4.9: "비율 조정은 잘 되는데, 음, 후진 카메라 갔다가 다시 돌아오면 까맣게 변하는 현상은
 * 변함이 없어. 다시 확인해 봐." So v4.7's route is the one that draws — a *new* `SurfaceView` with its own
 * BufferQueue, a display created on it — and the return still did not take it.
 *
 * The reason was the condition that chose that route: `swapDisplay()` only minted a new `SurfaceView`
 * when the pane's record was bound to the *same* `Surface` object (`pane.surface === surface`), which
 * is what a ratio change looks like. A return from the camera is the opposite: `surfaceDestroyed` and
 * then `surfaceCreated` give the SurfaceView a **different** Surface, so the pane went down the
 * re-point path — `host.create(..., surface)` on the SurfaceView that had just lost a surface, the
 * one thing this firmware has never drawn into (v4.5, v4.8).
 *
 * v4.10 therefore treats a reported surface loss exactly like a ratio change:
 *
 *  1. [swapDisplay] mints a new `SurfaceView` when the pane's surface moved **or** the pane reported a
 *     loss, and [replaceDisplayNow] no longer skips a pane whose geometry still matches while a loss
 *     is on record. The count of loss-driven rebuilds per pane is bounded, so a firmware that refuses
 *     every new display cannot turn a return into an endless mint-and-restart loop.
 *  2. The app is woken on its new display with an **explicit component and no `ACTION_MAIN` action**
 *     ([wakeOnDisplay]); an app whose top activity has no MAIN filter is still resumed, and its main
 *     activity is not pulled in front of an open route or player.
 *  3. The first wake can land before the new display and its surface have settled, so one more wake
 *     follows about 200 ms later ([scheduleRewake]) — only for the same display generation and only
 *     while the engine is alive.
 *  4. A committed bounds pass ([applyBounds] with `commit = true`, which `onResume` sends at the same
 *     moment it asks for the repair) is now remembered **per pane**, is consumed by the first pass that
 *     acts on it, and expires after [COMMIT_WINDOW_MS] either way, so it can never make a later divider
 *     drag swap a display mid-gesture. The repair and the committed pass both end in the same
 *     `scheduleSwap` slot per pane, so one replacement goes ahead and the other request simply re-times it.
 *
 * ## v4.11 — the same app can no longer run twice in one pane (2026-11-27)
*
* The car unit asked: "혹시 앱이 두개 실행되니? 왜 네비 소리가 두번씩 들리지?" It did. Until v4.10 every
* launch that was not a plain re-order added `FLAG_ACTIVITY_MULTIPLE_TASK`, so whenever the launcher
* started the app the pane already showed — a preset tapped twice, a pane re-picked, an engine that
* came back after Shizuku appeared, a preset that changed the ratio — the platform opened a **second
* instance** beside the one that was already running. Two instances of a navigation app both speak.
*
* v4.11 leaves that flag off for every launch and adds it only for the one case that needs it: the
* other pane was deliberately given the same app (see [otherPaneShows]). With `NEW_TASK` alone the
* platform reuses the instance that exists — the task already on this display, or one on another
* display, which `setLaunchDisplayId` moves into this pane — so a route or a player is continued
* instead of duplicated.
*
* The same report has two more sources, both closed here:
*
*  - a pane that moves on to a different app left the old app's task on its display, still able to
*    talk from behind the new one ([launch]); the app that is no longer shown is now removed, and
*    "앱 빼기" removes it too ([clear]);
*  - when a display was replaced and the platform refused to move the app, the fallback started the
*    app on the new display while the old one kept the first copy for another 600 ms
*    ([completeSwap]) — the old display is now emptied once more and released almost at once.
*
* Two smaller corrections from the same pass:
*
*  - `setDisplayState(true)` is sent only to a display this engine actually froze ([frozenPanes]);
*    unfreezing a display that was never frozen is what blanked both panes in v4.1 on this firmware.
*  - a touch that arrives while a pane's SurfaceView already has its new size but its display still
*    has the old one is mapped onto the display it is addressed to ([mapToDisplay]) instead of
*    landing at the wrong place in the app.
*
* ## v4.12 — a task laid out at the old size never lands on a display of another size (2026-11-27)
*
* The car unit reported: "비율에 문제가있어. 분할셋팅을 여러개 해놨을때 만약 음악+네비 30:70 저장하고 같은앱을
* 음악+네비 70:30 그리고 같은앱을 비율별로 여러개를 저장하면 독에서 클릭해서 전환하면 저렇게 이상한 현상이
* 나타나서 안잡혀" — and the photo showed the left player at 30 % with Naver Map still drawn at 30 % on its
* left half and the right 40 % of the pane black, after switching to a preset of the same two apps at 30:70.
*
* A preset that changes the apps as well was fine, because the pane's app is started on a display that was
* just made. A preset with the *same* apps and another ratio went through the move path instead: the pane's
* display was replaced at the new size and `moveRootTaskToDisplay` reparented the running task onto it. The
* window that arrives keeps the bounds it was measured with on the old display — a MapView or any GL surface
* keeps drawing into its old buffer — so the app filled the part of the pane it used to occupy and the rest
* stayed black. It is the app-side twin of the display problem v4.5 solved: nothing that was measured for one
* size is trusted with another.
*
* [completeSwap] therefore compares the size the old display was created at with the size the new one was
* made at. **v4.14 replaces the restart below with a move and a resize** — the comparison is still there, and
* is now what decides whether the moved task is resized; see the v4.14 section at the end of this header.
* What v4.12 did, for the record:
*
*  1. the app that was on the old display is ended there ([TaskMover.removeTasks]) — including an app the
*     preset replaced with another one, so two instances can never talk over each other in the meantime;
*  2. the pane's app is started on the new display ([launchOnDisplay]) and therefore laid out from the start
*     at exactly the pane's new rectangle;
*  3. the old display is released at once ([FAST_RELEASE_MS]) because nothing is left on it, and the app's
*     task is looked for once more a moment later ([scheduleRewake]) in case the launch was swallowed by a
*     window manager that had not laid the new display out yet.
*
* The same rule covers every way a pane's size can move: a preset of the same apps with another ratio, the
* ratio menu, and a divider drag (all of them end in one replacement at the rectangle the finger settled on).
*
* **The return path is untouched.** A pane that comes back from the camera, another app or the car's own
* screen (or that changed size) keeps its app running: the task is moved with `moveRootTasks`, resized to the
* pane's rectangle and woken with [wakeOnDisplay] — a route or a player survives. The restart this section
* describes is gone in v4.14 (below).
*
* ## v4.14 — a ratio change no longer ends the apps (2026-11-27)
*
* The car unit tested v4.13: "시계랑 마크는 잘 뜨는 거 확인했고, 문제는 비율 변경할 때마다 앱이 모두 꺼지고
* 재시작한다". That was exactly what v4.12 and v4.13 did on purpose: a display made at another size ended the
* pane's task (and, where the build may, its process) and started the app again, because a task moved onto a
* display of another size kept the bounds it was measured with on the old one — the 30:70 map drawn at its
* old width with the rest of the pane black.
*
* The restart was the wrong half of that fix. What was missing was the platform's own resize:
*
*  - the running task is moved onto the new display with [TaskMover.moveRootTasks], exactly as the return path
*    already did;
*  - [TaskMover.resizeTasksOnDisplay] then sends `IActivityTaskManager.resizeTask(task, Rect(0, 0, w, h), 0)`
*    for the tasks of that display (and `setTaskWindowingMode(FULLSCREEN)` first, where the firmware has it), so
*    the window is laid out at the pane's rectangle without its process going away;
*  - [wakeOnDisplay] and [scheduleRewake] bring the activity back to the front, so a stopped activity redraws
*    and a resized one is measured again.
*
* Navigation keeps its route, a player keeps playing, and the pane fills its new rectangle. A preset that also
* changes the app still takes the old app off the old display and starts the new one on the new display; a pane
* whose move the platform refuses falls back to a launch, as before. When the resize itself is refused (no
* `resizeTask` on the firmware, or no `MANAGE_ACTIVITY_TASKS`) the app keeps running at the old width and the
* log says `resize sent=false` — the fallback launch only happens when the move failed, because ending a
* running app is what the user asked to stop.
*
* ## v4.17 — one launch per pane at the boot (2026-12-01)
*
* The car unit reported: "런처에서 시작하면 음악앱이 자꾸 응답 없음 · 대기 이런게 떠. 아직 부팅전에 뭔가명령이
* 계속나가서 그런가?" — the system's ANR dialog for the music app, every time the launcher brought the
* session up.
*
* Three things met at that moment. The launcher asked for a pane's app from more than one place (the layout
* pass that creates the display starts what `packages` holds — [createDisplay] — and the launcher's own
* `launchApp` asks again a moment later), both panes were cold-started in the same frame, and 3 s later the
* auto-play step began pushing PLAY keys at a player whose main thread was still loading. The second launch of
* an app that is still starting is the expensive one: the platform has to hand a brand-new start request to a
* process that has not finished its first.
*
* v4.17 leaves the launch paths as they are and puts one answer in front of them, where every one of them
* arrives ([launchOnDisplay]):
*
*  - a pane that was given **the same app on the same display** within [LAUNCH_DEDUPE_MS] is not given it
*    again — the launch returns as if it had gone out, so callers keep their flow;
*  - [repairPane] (the 280 ms return check) no longer takes "no task yet" for "the app is gone" while an app it
*    started less than [STARTUP_SETTLE_MS] ago is still coming up on that same display, which is the third place
*    the old code launched the music app again;
*  - a pane that is emptied or given a new intention ([clear], [forget]) forgets its mark, so a swap or a preset
*    right after a boot still starts both apps.
*
* The launcher staggers the two cold starts itself ([LauncherActivity.startSession]): the second pane waits
* 600 ms even in this engine's mode, where the two used to go out together.
*
* ## v4.16 — the same tap that changes the ratio changes the app (2026-11-30)
*
* The car unit tested v4.15: "옆에 독에서 설정해 놓은 비율을 여러 개 설정해 놓고, 독에서 선택해서 바꾸면 처음에
* 한 번 딱 눌렀을 때는 비율은 바뀌는데 앱이 변경이 안 된다. 두 번째 누르면 바뀐다." One tap, half a change.
*
* The launcher halves were both right. `LauncherActivity.applyPreset` takes the quick path whenever the preset
* also changes the ratio: it records the two packages with `preparePackages` (which only states the intention —
* v4.11), changes the ratio, and lets the layout pass replace each pane's display, so the *new* app is started on
* the display the pane is about to have. v4.15 then changed what "replace the display" means: the live display is
* kept and resized in place (CarCar's pattern, see [finishPendingSwap]), which is why the ratio did move. What that
* branch never did was look at [packages]: it resized the display the **old** app was on and left it there.
*
* The second tap worked only by accident of the same condition: the ratio was equal by then, so `applyPreset` fell
* through to the plain `applySide` path, which calls [launch] — and a launch does switch the app.
*
* v4.16 keeps the in-place resize and makes it carry the pane's app with it
* ([applyPackagesOnLiveDisplay]):
*
*  - `packages[side]` is compared with the app the pane is really showing ([occupantOf]); a pane moving on to
*    another app has the old one taken off the display ([TaskMover.removeTasks]) before the new one is started
*    there — the same rule v4.11 gave the launch path, so a navigation app cannot keep talking behind the app that
*    replaced it;
*  - a pane the preset empties is emptied for real (the app on the kept display is ended), instead of being left
*    running behind the empty overlay;
*  - a pane that keeps its app only gets it woken on the display that was resized (and the auto-play step, where
*    the player was recreated), exactly as the move path does for a created display — no app is restarted.
*
* The other half of the same report is on the launcher side: pressing a preset that changes nothing (the ratio and
* both apps already match) no longer re-launches them, because a launch intent carries
* `FLAG_ACTIVITY_RESET_TASK_IF_NEEDED` and can pull an open route or a player back to the app's main activity.
*
* A display this engine never froze is also never sent `setDisplayState(true)` from this path any more (v4.11 — that
* call is what blanked both panes in v4.1); the pane fullscreen hides is resumed by [setPaneVisible] alone.
*
* ## What else is kept from v4.0–v4.4
 *
 *  - The first display of a pane is created exactly the way v4.0 created it and the way CarCar
 *    creates it (`createVirtualDisplay(name, w, h, dpi, null, 0xD09)`, then `dontOverrideDisplayInfo`,
 *    then the rectangle, then the surface — see [SystemDisplayHost]).
 *  - **Nothing is done from inside a SurfaceView callback**: the callbacks only schedule a pass on
 *    the main looper, and the display work happens outside `SurfaceView`'s own update.
 *  - A failed route says so on screen ([showStatus]) and in the `MNLauncher` log, because a black
 *    pane in a car gives nothing else to go on.
 *  - A hidden pane (fullscreen) is frozen with `setDisplayState(false)` instead of being released,
 *    so the app keeps its state.
 *  - A pane whose app died (the platform is free to kill a display's content) is started again when
 *    the launcher comes back in front ([resume]).
 *
 * v3.4 — the display is made where the platform allows it to host apps (see [DisplayHost]),
 * and every touch that lands on a pane is forwarded into that pane's display ([touchSink]).
 */
class VirtualDisplayEngine(
    private val context: Context,
    private val leftSurface: TextureView,
    private val rightSurface: TextureView,
    private val settings: Settings,
    private val onMessage: (String) -> Unit,
    private val onUnavailable: (String) -> Unit,
    /**
     * v3.4: hands one touch received by a pane to the app on that pane's display
     * (`displayId`, event). See [com.hyteck.bmwf07launcher.touch.VirtualTouchRouter].
     */
    private val touchSink: ((Int, MotionEvent) -> Unit)? = null,
    /**
     * v4.12: a pane's app was laid out again on a display that replaced the one it was on (a ratio
     * change). The launcher uses it to send the music key, so a player that the re-layout left
     * paused picks up where it was; a player that is still playing is left alone (the auto-play
     * step asks whether music is already active first).
     *
     * v4.14: the app is no longer restarted for this — it is moved and resized — but a
     * configuration change can still recreate the player's activity, so the same step runs.
     */
    private val onAppRestarted: ((Side, String) -> Unit)? = null
) : SplitEngine {

    override val inline: Boolean = true
    override val supportsDpi: Boolean = true

    /**
     * One pane's live display: which display it is, which surface it was created on and the
     * rectangle it was created at. A display whose record no longer matches the pane is replaced.
     */
    private class Pane(
        val displayId: Int,
        val surface: Surface,
        val width: Int,
        val height: Int,
        val dpi: Int
    )

    private class PendingSwap(
        val host: DisplayHost,
        val oldPane: Pane,
        val oldView: TextureView
    )

    private var leftView: TextureView = leftSurface
    private var rightView: TextureView = rightSurface
    private val surfaces = HashMap<TextureView, Surface>()

    private val displayManager =
        context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
    private val handler = Handler(Looper.getMainLooper())

    /** Who creates the displays: the shell side when Shizuku is bound, else this process. */
    private val hosts = HashMap<Side, DisplayHost>()
    private val panes = HashMap<Side, Pane>()
    private val pendingSwaps = HashMap<Side, PendingSwap>()
    private val pendingTimeouts = HashMap<Side, Runnable>()

    /** A one-line status over a pane, shown only when something actually failed (v4.3). */
    private val statusLabels = HashMap<Side, TextView>()

    private val packages = HashMap<Side, String>()
    private val activePackages = HashMap<Side, String>()

    /**
     * The app last launched into a pane, on which display and when (v4.17).
     *
     * Only used to keep the boot from starting one app two or three times in a second: the layout
     * pass that creates a pane's display starts what [packages] holds, and the launcher's own
     * `launchApp` — or the 280 ms return check — can ask for the same app again while the first
     * start is still being created in its process. See the class header.
     */
    private class LaunchMark(val pkg: String, val displayId: Int, val at: Long)

    private val launchMarks = HashMap<Side, LaunchMark>()

    /**
     * The app last launched into a pane (v4.11). Kept apart from [packages], which is the app the
     * pane is *meant* to show: a preset or a swap changes the intention before anything is
     * launched, and an emptied pane still has to end the app that is really running on its display.
     */
    private val shownPackages = HashMap<Side, String>()
    private val densities = HashMap<Side, Int>()

    /** How often a pane waited for the Shizuku touch service before falling back to itself. */
    private val waits = HashMap<Side, Int>()

    /** Short, bounded retries while a pane's SurfaceView is between two surfaces. */
    private val surfaceWaits = HashMap<Side, Int>()

    /** The one pending display replacement per pane, re-posted while the layout keeps moving. */
    private val swaps = HashMap<Side, Runnable>()

    /** When this pane's display was last replaced, so a jittery layout cannot replace it forever. */
    private val swappedAt = HashMap<Side, Long>()

    /** True while a pane's SurfaceView is between two surfaces (the display work is deferred). */
    private val surfaceLost = HashSet<Side>()

    /** How many displays a pane has been given, for the log. */
    private val generations = HashMap<Side, Int>()

    /**
     * Panes whose display this engine froze with `setDisplayState(false)` (v4.11).
     *
     * Only a display that is in here may be resumed: calling `setDisplayState(true)` on a display
     * that was never frozen is the call v4.1 made on every resume, and on this firmware it left
     * both panes blank (see [SystemDisplayHost]).
     */
    private val frozenPanes = HashSet<Side>()

    /** Displays whose release is scheduled; [retire] lets one go at a time. */
    private val retiring = ArrayDeque<Pair<DisplayHost, Int>>()

    /** When the app of a pane was last looked for in the task list (v4.18). */
    private val appCheckAt = HashMap<Side, Long>()

    /** The one pending follow-up check of a focus-only return (v4.18) — see [checkPanes]. */
    private var fullCheck: Runnable? = null

    /**
     * The display each pane's current gesture was started on (v4.11).
     *
     * A gesture belongs to one display from its finger-down to its finger-up, together with that
     * display's pixel size at the time. Without this, a display that is replaced in the middle of a
     * drag would take the rest of that drag into the new display — one half of a scroll in one
     * window and the other half in the next.
     */
    private class Gesture(val displayId: Int, val width: Int, val height: Int)

    private val gestures = HashMap<Side, Gesture>()

    /** True while [pumpRetire] is waiting to release the next display. */
    private var retiringBusy = false

    /** The pane whose display is being replaced right now; only one replacement at a time (v4.6). */
    private var swapping: Side? = null

    /** When the last pane display was replaced, so the two panes keep a gap between them (v4.6). */
    private var lastSwapEndedAt = 0L

    /** When a committed choice last reached this pane (ratio menu, preset, release), v4.10. */
    private val commitAt = HashMap<Side, Long>()

    /**
     * Loss-driven display rebuilds per pane (v4.10). A return rebuilds a pane on a brand-new
     * SurfaceView; if the platform cannot give that pane a display, the count stops the retries
     * instead of minting a view and restarting the app every second forever.
     */
    private val lossRepairs = HashMap<Side, Int>()

    private var unavailableReported = false
    private var launchErrorReported = false
    private var privilegeReported = false
    private var released = false

    private val syncRunnable = Runnable {
        syncSide(Side.LEFT)
        syncSide(Side.RIGHT)
    }

    init {
        densities[Side.LEFT] = settings.leftDpi
        densities[Side.RIGHT] = settings.rightDpi
        register(Side.LEFT, leftView)
        register(Side.RIGHT, rightView)
    }

    private fun register(side: Side, view: TextureView) {
        // v3.4: the pane's TextureView is the only place the display's app can be touched, so
        // every event that lands on it is forwarded to the display the pane is showing.
        view.isClickable = true
        view.setOnClickListener { /* the touch itself is forwarded in the listener below */ }
        view.setOnTouchListener { touched, event ->
            if (released || viewOf(side) !== touched) return@setOnTouchListener false
            val pane = panes[side]
            val displayId = pane?.displayId ?: -1
            if (displayId >= 0 && pane != null) {
                val action = event.actionMasked
                val gesture = if (action == MotionEvent.ACTION_DOWN) {
                    Gesture(displayId, pane.width, pane.height).also { gestures[side] = it }
                } else {
                    gestures[side]
                }
                val target = gesture?.displayId ?: displayId
                val mapped = mapToDisplay(
                    touched,
                    gesture?.width ?: pane.width,
                    gesture?.height ?: pane.height,
                    event
                )
                try {
                    touchSink?.invoke(target, mapped ?: event)
                } finally {
                    mapped?.recycle()
                    if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                        gestures.remove(side)
                    }
                }
            }
            if (event.actionMasked == MotionEvent.ACTION_UP) touched.performClick()
            true
        }
        view.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
                if (released || viewOf(side) !== view) return
                if (width > 0 && height > 0) st.setDefaultBufferSize(width, height)
                surfaces.remove(view)?.release()
                try {
                    val s = Surface(st)
                    if (s.isValid) surfaces[view] = s
                } catch (_: Throwable) {
                }
                Log.i(TAG, "pane $side texture available (${width}x$height)")
                if (pendingSwaps.containsKey(side)) {
                    handler.post { syncSide(side) }
                } else {
                    scheduleSync()
                }
            }

            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) {
                if (released || viewOf(side) !== view) return
                if (width > 0 && height > 0) st.setDefaultBufferSize(width, height)
                if (pendingSwaps.containsKey(side)) {
                    handler.post { syncSide(side) }
                } else {
                    scheduleSync()
                }
            }

            override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                // v4.18: the display lets go of this surface **before** the surface is gone.
                //
                // Until v4.17 the TextureView's SurfaceTexture and our Surface were released
                // here while the pane's VirtualDisplay still had that Surface attached. The
                // consumer side (the BufferQueue behind it) is destroyed with the TextureView,
                // so the display went on producing into a dead queue: every frame an app on
                // that display drew waited on a buffer that would never come back, its render
                // thread stalled, and the main thread waiting to sync a frame stopped answering
                // its input — the system then shows "…이(가) 응답하지 않음" over a pane that
                // still shows the app's last frame. That is exactly the FLO report of
                // 2026-12-02 (a playing player, its picture drawn, the ANR dialog on top).
                //
                // `setSurface(null)` first, so the display has nothing to draw into while the
                // pane is between two surfaces; the return path ([swapDisplay]) attaches a new
                // one. The display itself is kept, so the app keeps running.
                if (!released && viewOf(side) === view) detachSurface(side)
                surfaces.remove(view)?.release()
                if (released || viewOf(side) !== view) return true
                Log.i(TAG, "pane $side texture destroyed; display ${panes[side]?.displayId} kept")
                surfaceLost.add(side)
                scheduleSync()
                return true
            }

            override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit
        }
        view.addOnLayoutChangeListener { changed, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            if (released || viewOf(side) !== changed) return@addOnLayoutChangeListener
            if (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop) {
                if (right - left > 0 && bottom - top > 0) scheduleSync()
            }
        }
    }

    private fun viewOf(side: Side): TextureView =
        if (side == Side.LEFT) leftView else rightView

    private fun surfaceOf(view: TextureView): Surface? {
        val st = view.surfaceTexture ?: return null
        val existing = surfaces[view]
        if (existing != null && existing.isValid) return existing
        val created = try {
            Surface(st)
        } catch (_: Throwable) {
            null
        }
        if (created != null && created.isValid) {
            surfaces[view] = created
            return created
        }
        return null
    }

    /**
     * A copy of [event] expressed in a display of [displayWidth] × [displayHeight] pixels, or null
     * when the pane's view already has exactly that size (the normal case, which costs nothing).
     */
    private fun mapToDisplay(
        view: TextureView,
        displayWidth: Int,
        displayHeight: Int,
        event: MotionEvent
    ): MotionEvent? {
        val width = view.width
        val height = view.height
        if (width <= 0 || height <= 0 || displayWidth <= 0 || displayHeight <= 0) return null
        if (abs(width - displayWidth) <= SIZE_TOLERANCE &&
            abs(height - displayHeight) <= SIZE_TOLERANCE
        ) {
            return null
        }
        val copy = try {
            MotionEvent.obtain(event)
        } catch (t: Throwable) {
            return null
        }
        try {
            copy.setLocation(
                event.x * displayWidth / width,
                event.y * displayHeight / height
            )
        } catch (t: Throwable) {
            copy.recycle()
            return null
        }
        return copy
    }

    private fun setView(side: Side, view: TextureView) {
        if (side == Side.LEFT) leftView = view else rightView = view
    }

    private fun densityOf(side: Side): Int =
        (densities[side] ?: if (side == Side.LEFT) settings.leftDpi else settings.rightDpi)
            .coerceIn(Settings.MIN_DPI, Settings.MAX_DPI)

    /**
     * The host for [side], or null while the Shizuku touch service is still starting.
     *
     * Waiting matters: a display made here cannot host another app on a stock Android, so a pane
     * that starts a second too early would be stuck on the wrong (local) display. The wait is
     * short and bounded; afterwards the local host is used and a refused launch is reported.
     */
    private fun hostFor(side: Side): DisplayHost? {
        hosts[side]?.let { return it }
        // v4.0: the SystemUID build holds ADD_TRUSTED_DISPLAY itself, so it creates CarCar's
        // trusted display in-process, exactly like the original launcher.
        if (Privileges.canCreateTrustedDisplay(context)) {
            val host = SystemDisplayHost(displayManager)
            hosts[side] = host
            return host
        }
        // v4.3: the SystemUID APK only draws a picture while its process really is the platform
        // UID; on a unit that ended up with a plain app identity, this falls through to a display
        // no other app may be started on, and the pane stays black. Say it once, on screen.
        if (!privilegeReported && context.packageName.endsWith(SYSTEMUID_SUFFIX)) {
            privilegeReported = true
            Log.e(
                TAG,
                "SystemUID build without ADD_TRUSTED_DISPLAY (pkg=${context.packageName}, " +
                    "uid=${android.os.Process.myUid()}) — falling back"
            )
            showStatus(side, "시스템 권한 미인식\n(ADD_TRUSTED_DISPLAY 없음)")
            onMessage("시스템 권한이 인식되지 않았습니다 — 플랫폼 서명으로 설치한 APK인지 확인해 주세요")
        }
        val control = ShizukuBridge.controlOrNull()
        if (control != null) {
            val host = ShizukuDisplayHost(control)
            hosts[side] = host
            return host
        }
        if (ShizukuBridge.awaitingTouchService()) {
            val tries = (waits[side] ?: 0) + 1
            waits[side] = tries
            if (tries < MAX_WAIT_TRIES) return null
        }
        val host = LocalDisplayHost(displayManager)
        hosts[side] = host
        return host
    }

    private fun scheduleSync() {
        handler.removeCallbacks(syncRunnable)
        handler.postDelayed(syncRunnable, SYNC_DELAY_MS)
    }

    override fun applyBounds(left: Rect, right: Rect, commit: Boolean) {
        // The SurfaceViews already have the exact pane size; the pass below compares that size with
        // the size the pane's display was created at and replaces the display if it moved.
        if (commit) markCommitted()
        scheduleSync()
    }

    /**
     * v4.11: a confirmed change settles quickly, a pass in the middle of a divider drag does not.
     *
     * The launcher calls this the moment the user confirms something — before the layout has
     * moved — so the pass that the layout change then starts uses [COMMIT_SETTLE_MS] instead of
     * [GEOMETRY_SETTLE_MS]. Without it the virtual-display engine could only have every pass
     * treated as committed (which took the drag debounce away) or every pass treated as a drag
     * (which made a preset take a third of a second longer to appear).
     */
    override fun markCommitted() {
        val now = System.currentTimeMillis()
        commitAt[Side.LEFT] = now
        commitAt[Side.RIGHT] = now
        scheduleSync()
    }

    /**
     * The launcher came back in front: re-apply both rectangles, and — only for a pane that really
     * went through a surface loss — start its app again when the platform took it away (a released
     * display takes its content with it, and a firmware may reclaim it as well).
     *
     * A plain return from the launcher's own screens is not such a moment any more: those screens
     * are translucent (v4.5), the launcher is never stopped and its surfaces are never destroyed,
     * so [surfaceLost] stays empty and nothing here touches the displays.
     */
    override fun resume(sides: Set<Side>) {
        if (released || sides.isEmpty()) return
        repairSides(HashSet(sides), 0, appCheck = true)
    }

    /**
     * v4.18: the cheap half of [resume], for a return that only handed the window focus back.
     *
     * A volume popup, a toast, a system dialog (an ANR dialog included) and the car's own overlay
     * make the launcher lose and regain the window focus without ever stopping it: the panes keep
     * their surfaces and the apps keep running. Until v4.17 every one of those focus flips ran the
     * full repair over both panes — two `getTasks` binder round trips and, for a pane whose task
     * list the moment did not answer, a launch. That is work on the apps' own displays for no
     * reason, in the middle of whatever the apps are doing.
     *
     * This pass looks only at what can really be lost without a pause: a surface that went away
     * and a display the platform dropped. An app that the platform killed is looked for by the
     * full [resume] the launcher sends on a real resume.
     */
    override fun checkPanes(sides: Set<Side>) {
        if (released || sides.isEmpty()) return
        repairSides(HashSet(sides), 0, appCheck = false)
        // Surfaces and displays only, now. One full look at the apps follows a moment later, so a
        // pane whose app the platform really took away while an overlay was up still comes back —
        // and [repairPane]'s own throttle keeps a burst of focus flips from turning that into a
        // burst of binder calls.
        fullCheck?.let { handler.removeCallbacks(it) }
        val check = Runnable {
            fullCheck = null
            if (!released) repairSides(HashSet(sides), 0, appCheck = true)
        }
        fullCheck = check
        handler.postDelayed(check, FULL_CHECK_AFTER_FOCUS_MS)
    }

    /**
     * One pass of [resume] over [sides], repeated a few times for a pane that is not ready yet.
     *
     * A launcher that just came back from another window is still being laid out and shown when
     * `onResume` runs, so a pane can have no surface or no size for another moment. Returning to it
     * later is what makes the fix reliable; the number of passes is small and bounded (v4.8).
     */
    private fun repairSides(sides: Set<Side>, pass: Int, appCheck: Boolean) {
        if (released) return
        var again = false
        for (side in sides) {
            if (!repairPane(side, appCheck)) again = true
        }
        scheduleSync()
        if (again && pass < MAX_RESUME_PASSES) {
            handler.postDelayed({
                if (!released) repairSides(sides, pass + 1, appCheck)
            }, RESUME_RETRY_MS)
        }
    }

    /**
     * Brings one pane back after a return from another window (v4.8 — see the class header).
     *
     * @return true when this pass left nothing to do for the pane, false to be looked at again.
     */
    private fun repairPane(side: Side, appCheck: Boolean): Boolean {
        val pkg = packages[side] ?: return true
        // A replacement that is already on its way brings the picture and the app back by itself.
        if (pendingSwaps.containsKey(side)) return true
        val view = viewOf(side)
        if (!view.isShown) return false
        val surface = surfaceOf(view)
        if (surface == null || !surface.isValid) return false
        val width = view.width
        val height = view.height
        if (width <= 0 || height <= 0) return false
        val host = hostFor(side) ?: return false

        val pane = panes[side]
        if (pane == null) {
            // There is no display to come back to (a first pass after a restart, or a display the
            // platform dropped): make one now instead of waiting for a callback.
            createDisplay(side, host, width, height, densityOf(side), surface)
            return true
        }

        val surfaceMoved = pane.surface !== surface
        val lost = surfaceLost.contains(side)
        val alive = displayAlive(host, pane.displayId)
        if (surfaceMoved || lost || !alive) {
            if (surfaceMoved) surfaceLost.add(side)
            Log.i(
                TAG,
                "pane $side came back (newSurface=$surfaceMoved, lost=$lost, alive=$alive); " +
                    "replacing display ${pane.displayId}"
            )
            scheduleSwap(side, SURFACE_SWAP_MS)
            return true
        }

        // v4.18: the app itself is only looked for on a full resume. A focus-only return
        // ([checkPanes]) leaves the task list alone: asking is a binder round trip, and the
        // answer can only lead to a launch, which is the one thing a pane that is already
        // drawing must never get from a passing dialog.
        if (!appCheck) return true
        val lastCheck = appCheckAt[side] ?: 0L
        if (System.currentTimeMillis() - lastCheck < APP_CHECK_MIN_INTERVAL_MS) return true
        appCheckAt[side] = System.currentTimeMillis()
        if (!TaskMover.hasTask(pane.displayId, pkg)) {
            // v4.17: "no task yet" is not "gone" for an app this engine started a moment ago —
            // the task of a cold-started player appears several hundred ms after the launch, and
            // starting it a second time is what put the unit in front of an ANR dialog.
            val age = launchAge(side, pkg, pane.displayId)
            if (age in 0..STARTUP_SETTLE_MS) {
                Log.i(
                    TAG,
                    "pane $side $pkg was started ${age}ms ago on display ${pane.displayId}; " +
                        "it is still coming up, not starting it again"
                )
                return true
            }
            Log.w(TAG, "pane $side app $pkg is gone from display ${pane.displayId}; starting it again")
            launchOnDisplay(side, pkg, pane.displayId, reorder = false)
        }
        return true
    }

    /**
     * How long ago this pane was given [pkg] on [displayId], in ms (v4.17); [Long.MAX_VALUE] when
     * it was not. See [LaunchMark].
     */
    private fun launchAge(side: Side, pkg: String, displayId: Int): Long {
        val mark = launchMarks[side] ?: return Long.MAX_VALUE
        if (mark.pkg != pkg || mark.displayId != displayId) return Long.MAX_VALUE
        return System.currentTimeMillis() - mark.at
    }

    /**
     * True when [displayId] is still one the platform lists.
     *
     * Only asked when this process owns the display: a display created by the Shizuku service
     * belongs to another UID and the platform does not report it to this app, so its silence
     * would say nothing. A display that was taken away while this launcher was behind another
     * window leaves a pane that keeps its (now dead) record and never redraws, so a return has to
     * look. Anything that cannot be read is taken as alive: rebuilding a display out of ignorance
     * would restart the app for nothing.
     */
    private fun displayAlive(host: DisplayHost, displayId: Int): Boolean {
        if (host !is SystemDisplayHost) return true
        return try {
            // A platform that cannot even name the main display is not answering about this one.
            displayManager.getDisplay(displayId) != null ||
                displayManager.getDisplay(Display.DEFAULT_DISPLAY) == null
        } catch (t: Throwable) {
            true
        }
    }

    /**
     * v4.18: detaches a pane's display from its surface, keeping the display and its app.
     *
     * Called when the pane's TextureView loses its SurfaceTexture (the launcher was covered by an
     * opaque window, the view was replaced, the engine is going away). A display left attached to
     * a destroyed BufferQueue is the ANR source described in [onSurfaceTextureDestroyed]; a
     * display with no surface simply has nothing to draw into until the return path attaches one.
     */
    private fun detachSurface(side: Side): Boolean {
        val pane = panes[side] ?: return false
        val host = hosts[side] ?: return false
        if (!displayAlive(host, pane.displayId)) return false
        host.setSurface(pane.displayId, null)
        SystemTouchInjector.noteDisplayChange(pane.displayId)
        Log.i(TAG, "pane $side display ${pane.displayId} detached from its surface (texture gone)")
        return true
    }

    private fun syncSide(side: Side) {
        if (released) return
        val view = viewOf(side)
        // v4.0: no display work while this pane (or the whole screen) is not on screen. A pane
        // hidden by fullscreen is frozen, not resized, and its rectangle is re-applied when it
        // becomes visible again.
        if (!view.isShown) return
        val width = view.width
        val height = view.height
        if (width <= 0 || height <= 0) return

        val surface = surfaceOf(view)
        if (surface == null || !surface.isValid) {
            // Between two surfaces. surfaceTextureListener schedules the real pass; these
            // few retries only cover a callback that was missed.
            val tries = (surfaceWaits[side] ?: 0) + 1
            surfaceWaits[side] = tries
            if (tries <= MAX_SURFACE_WAITS) scheduleSync()
            return
        }
        surfaceWaits.remove(side)

        val host = hostFor(side) ?: run {
            // Still waiting for the Shizuku touch service.
            scheduleSync()
            return
        }
        waits.remove(side)

        val pending = pendingSwaps[side]
        if (pending != null) {
            finishPendingSwap(side, pending, view, width, height, densityOf(side), surface)
            return
        }

        val pane = panes[side]
        if (pane == null) {
            createDisplay(side, host, width, height, densityOf(side), surface)
            return
        }

        val dpi = densityOf(side)
        val surfaceReplaced = pane.surface !== surface
        val geometryMoved = abs(pane.width - width) > SIZE_TOLERANCE ||
            abs(pane.height - height) > SIZE_TOLERANCE || pane.dpi != dpi
        // v4.8: a surface the pane reported lost is replaced even when the SurfaceView hands back
        // the same Surface object — a display bound to a BufferQueue that went away does not start
        // drawing into it again, and that is what a return from another window looked like.
        val lossReported = surfaceLost.contains(side)
        if (!surfaceReplaced && !geometryMoved && !lossReported) return

        // v4.10: a committed pass keeps its short settle only for a moment, and only until a pass
        // has acted on it. `onResume` sends one at the same instant it asks for the return repair,
        // and a flag that stayed set would later make a divider drag replace a display in the
        // middle of the gesture (GEOMETRY_SETTLE_MS exists for exactly that).
        val committedAt = commitAt[side] ?: 0L
        val committed = committedAt != 0L &&
            System.currentTimeMillis() - committedAt <= COMMIT_WINDOW_MS
        if (committed) commitAt.remove(side)

        // A drag makes dozens of these passes; only the rectangle it settles on is worth a display.
        val settleMs = when {
            surfaceReplaced || lossReported -> SURFACE_SWAP_MS
            committed -> COMMIT_SETTLE_MS
            else -> GEOMETRY_SETTLE_MS
        }
        scheduleSwap(side, settleMs)
    }

    /** Re-posts the pane's replacement; it runs once the pane has stopped moving. */
    private fun scheduleSwap(side: Side, delayMs: Long) {
        swaps.remove(side)?.let { handler.removeCallbacks(it) }
        // One replacement per pane per moment: a display that keeps being replaced would restart
        // its app again and again, which is worse than a pane that waits a second.
        val since = System.currentTimeMillis() - (swappedAt[side] ?: 0L)
        val wait = maxOf(delayMs, SWAP_COOLDOWN_MS - since)
        val task = Runnable { replaceDisplay(side) }
        swaps[side] = task
        handler.postDelayed(task, wait)
    }

    /** The first display of a pane — the path that has drawn on the unit since v4.0. */
    private fun createDisplay(
        side: Side,
        host: DisplayHost,
        width: Int,
        height: Int,
        dpi: Int,
        surface: Surface
    ) {
        val created = host.create(displayName(side), width, height, dpi, surface)
        if (created < 0) {
            // v4.3: say which route refused, on screen and in the log — a pane that stays black
            // gives nothing else to go on.
            Log.e(
                TAG,
                "pane $side create failed via ${hostName(host)} " +
                    "(trusted=${Privileges.canCreateTrustedDisplay(context)}, " +
                    "systemUid=${Privileges.isSystemUid()})"
            )
            showStatus(side, "가상 화면을 만들 수 없습니다\n${hostName(host)}")
            reportUnavailable()
            return
        }
        panes[side] = Pane(created, surface, width, height, dpi)
        swappedAt[side] = System.currentTimeMillis()
        SystemTouchInjector.noteDisplayChange(created)
        surfaceLost.remove(side)
        lossRepairs.remove(side)
        // A display made for a pane that is hidden right now is frozen as well (fullscreen).
        if (frozenPanes.contains(side)) host.setState(created, false)
        generations[side] = (generations[side] ?: 0) + 1
        hideStatus(side)
        Log.i(
            TAG,
            "pane $side display $created created at ${width}x$height @$dpi " +
                "via ${hostName(host)}, surface ${surface.hashCode()}"
        )
        packages[side]?.let { launchOnDisplay(side, it, created, reorder = true) }
        scheduleReport(side, created)
    }

    /**
     * Gives a pane a new display at its current rectangle and surface, moves the running app onto
     * it and releases the old one (v4.5 — see the class header).
     */
    private fun replaceDisplay(side: Side) {
        if (released) return
        if (pendingSwaps.containsKey(side)) return
        if (swapping != null) {
            // The other pane's display is being replaced right now.
            scheduleSwap(side, RETRY_MS)
            return
        }
        // A ratio change moves both panes, so both replacements come due in the same frame. Two
        // display transactions (a create, a task move, a release) in one moment is exactly what
        // the input dispatcher stalled on; v4.6 does one pane, waits a beat, then the other.
        val gap = System.currentTimeMillis() - lastSwapEndedAt
        if (lastSwapEndedAt != 0L && gap < SWAP_GAP_MS) {
            scheduleSwap(side, SWAP_GAP_MS - gap + 20L)
            return
        }
        val before = panes[side]
        swapping = side
        try {
            replaceDisplayNow(side)
        } finally {
            // If mintSurfaceView() started an async SurfaceView swap, finishPendingSwap() (or its
            // timeout) will release the slot once the new display is created.
            if (!pendingSwaps.containsKey(side)) {
                swapping = null
                if (panes[side] !== before) lastSwapEndedAt = System.currentTimeMillis()
            }
        }
    }

    /** The body of [replaceDisplay]; runs only while this pane holds the one replacement slot. */
    private fun replaceDisplayNow(side: Side) {
        if (released) return
        val view = viewOf(side)
        if (!view.isShown) return
        val width = view.width
        val height = view.height
        val surface = surfaceOf(view)
        val pane = panes[side]
        val host = hosts[side] ?: hostFor(side) ?: run {
            scheduleSwap(side, RETRY_MS)
            return
        }
        if (width <= 0 || height <= 0 || surface == null || !surface.isValid) {
            scheduleSwap(side, RETRY_MS)
            return
        }
        val dpi = densityOf(side)
        if (pane == null) {
            createDisplay(side, host, width, height, dpi, surface)
            return
        }
        // v4.10: a pane whose surface was reported lost is rebuilt even when its rectangle and
        // Surface object still match — otherwise a return from another window would decide there
        // is nothing to do and leave the pane on its dead binding.
        if (pane.surface === surface &&
            abs(pane.width - width) <= SIZE_TOLERANCE &&
            abs(pane.height - height) <= SIZE_TOLERANCE && pane.dpi == dpi &&
            !surfaceLost.contains(side)
        ) {
            return
        }
        swapDisplay(side, host, pane, width, height, dpi, surface)
    }

    private fun swapDisplay(
        side: Side,
        host: DisplayHost,
        pane: Pane,
        width: Int,
        height: Int,
        dpi: Int,
        surface: Surface
    ) {
        // v4.7: never bind a newly created VirtualDisplay onto a Surface that an earlier
        // VirtualDisplay is still holding (the root cause of right-side black margins and
        // intermittent blackouts on ratio change). Mint a fresh SurfaceView so the new display
        // gets a brand-new BufferQueue at the exact new size, while the old display retires on
        // its own old Surface.
        //
        // v4.10: a pane coming back from behind another window takes this same route. Its
        // SurfaceView was destroyed and re-created, so `pane.surface !== surface` — but a display
        // made on a SurfaceView that has already lost one surface never draws here (v4.5, v4.8),
        // which is why the ratio path worked and the return did not.
        val lost = surfaceLost.contains(side)
        if (pane.surface === surface || lost) {
            val oldView = viewOf(side)
            val parent = oldView.parent as? ViewGroup
            if (parent != null) {
                if (!lost) {
                    mintSurfaceView(side, host, pane, oldView, parent)
                    return
                }
                val repairs = (lossRepairs[side] ?: 0) + 1
                lossRepairs[side] = repairs
                if (repairs <= MAX_LOSS_REPAIRS) {
                    Log.i(
                        TAG,
                        "pane $side rebuilding on a fresh SurfaceView after a surface loss " +
                            "($repairs/$MAX_LOSS_REPAIRS)"
                    )
                    mintSurfaceView(side, host, pane, oldView, parent)
                    return
                }
                // Bounded: stop rebuilding on the loss alone and rebind what the pane has now, so
                // a firmware that refuses the new display cannot loop here forever.
                Log.w(
                    TAG,
                    "pane $side gave up rebuilding on a surface loss after $repairs attempts; " +
                        "re-pointing display ${pane.displayId}"
                )
                surfaceLost.remove(side)
            }
        }
        val created = host.create(displayName(side), width, height, dpi, surface)
        if (created < 0) {
            Log.e(
                TAG,
                "pane $side could not create a replacement display via ${hostName(host)}; " +
                    "re-pointing display ${pane.displayId}"
            )
            host.setSurface(pane.displayId, surface)
            host.resize(pane.displayId, width, height, dpi)
            SystemTouchInjector.noteDisplayChange(pane.displayId)
            panes[side] = Pane(pane.displayId, surface, width, height, dpi)
            // The record now matches the surface; a loss left set here would make every later pass
            // try to replace the display again.
            surfaceLost.remove(side)
            showStatus(side, "화면을 다시 만들 수 없습니다\n${hostName(host)}")
            return
        }
        completeSwap(side, host, pane, created, surface, width, height, dpi)
    }

    private fun mintSurfaceView(
        side: Side,
        host: DisplayHost,
        oldPane: Pane,
        oldView: TextureView,
        parent: ViewGroup
    ) {
        val newView = TextureView(context).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            visibility = oldView.visibility
        }
        setView(side, newView)
        register(side, newView)
        pendingSwaps[side] = PendingSwap(host, oldPane, oldView)
        val timeout = Runnable {
            if (released) return@Runnable
            val stale = pendingSwaps.remove(side) ?: return@Runnable
            pendingTimeouts.remove(side)
            Log.w(TAG, "pane $side fresh TextureView timed out; restoring previous view")
            setView(side, stale.oldView)
            (newView.parent as? ViewGroup)?.removeView(newView)
            if (swapping == side) {
                swapping = null
                lastSwapEndedAt = System.currentTimeMillis()
            }
            scheduleSync()
        }
        pendingTimeouts[side] = timeout
        handler.postDelayed(timeout, PENDING_SWAP_TIMEOUT_MS)
        val insertIndex = (parent.indexOfChild(oldView) + 1).coerceIn(0, parent.childCount)
        parent.addView(newView, insertIndex)
    }

    private fun finishPendingSwap(
        side: Side,
        pending: PendingSwap,
        newView: TextureView,
        width: Int,
        height: Int,
        dpi: Int,
        surface: Surface
    ) {
        pendingTimeouts.remove(side)?.let { handler.removeCallbacks(it) }
        pendingSwaps.remove(side)
        val oldId = pending.oldPane.displayId
        val wasLost = surfaceLost.contains(side)
        if (displayAlive(pending.host, oldId)) {
            // v4.15 (CarCar La8/c0 pattern): keep the live virtual display and swap in a fresh
            // TextureView/SurfaceTexture with setDefaultBufferSize + setSurface + resize. The app
            // never restarts and DisplayContent resizes cleanly to the new pane width.
            //
            // v4.16: "show" is no longer sent to this display. A display this engine never froze
            // is left alone (v4.11 — `setDisplayState(true)` on one is what blanked both panes in
            // v4.1), and a display it *did* freeze (fullscreen) is resumed only by
            // [setPaneVisible], so this branch has nothing to say about the state.
            newView.surfaceTexture?.setDefaultBufferSize(width, height)
            pending.host.setSurface(oldId, surface)
            pending.host.resize(oldId, width, height, dpi)
            SystemTouchInjector.noteDisplayChange(oldId)
            panes[side] = Pane(oldId, surface, width, height, dpi)
            swappedAt[side] = System.currentTimeMillis()
            surfaceLost.remove(side)
            lossRepairs.remove(side)
            hideStatus(side)
            val sizeChanged = abs(pending.oldPane.width - width) > SIZE_TOLERANCE ||
                abs(pending.oldPane.height - height) > SIZE_TOLERANCE
            Log.i(
                TAG,
                "pane $side resized display $oldId in place to ${width}x$height @$dpi " +
                    "(wasLost=$wasLost, sizeChanged=$sizeChanged, " +
                    "surface=${surface.hashCode()})"
            )
            // v4.16: the display was kept, so the app it held is still on it — but what the pane
            // is *meant* to show may have moved on in the very same tap (a dock preset changes the
            // ratio and the apps together). Until v4.16 nothing compared the two here, so the
            // first tap resized the display and left the old app, and only a second tap — which
            // found the ratio already equal and took the launch path — switched it.
            applyPackagesOnLiveDisplay(side, oldId, sizeChanged, wasLost)
            handler.postDelayed({
                if (!released) {
                    (pending.oldView.parent as? ViewGroup)?.removeView(pending.oldView)
                    surfaces.remove(pending.oldView)?.release()
                }
            }, 650L)
        } else {
            val created = pending.host.create(displayName(side), width, height, dpi, surface)
            if (created < 0) {
                Log.e(
                    TAG,
                    "pane $side could not create a replacement display via ${hostName(pending.host)}; " +
                        "restoring previous view"
                )
                setView(side, pending.oldView)
                (newView.parent as? ViewGroup)?.removeView(newView)
                pending.host.resize(oldId, width, height, dpi)
                showStatus(side, "화면을 다시 만들 수 없습니다\n${hostName(pending.host)}")
            } else {
                completeSwap(side, pending.host, pending.oldPane, created, surface, width, height, dpi)
                (pending.oldView.parent as? ViewGroup)?.removeView(pending.oldView)
                surfaces.remove(pending.oldView)?.release()
            }
        }
        if (swapping == side) {
            swapping = null
            lastSwapEndedAt = System.currentTimeMillis()
        }
    }

    /**
     * v4.16: makes the app a pane shows agree with the app the launcher asked for, on a display
     * that was **kept** and resized in place (the branch in [finishPendingSwap]).
     *
     * Same rule as the launch path has had since v4.11, applied to the app that is already on the
     * display:
     *
     *  - the pane moves on to another app → the old app is ended on this display before the new
     *    one is started there, so two navigation apps cannot talk over each other in the meantime;
     *  - the pane is meant to be empty → the app it held is ended as well ([LauncherActivity]'s
     *    preset path already asks for that, but a display that was rebuilt after it still has to
     *    be told);
     *  - the pane keeps its app → it is only woken on the display that was resized (the platform
     *    reports the configuration change and an activity that was stopped by it draws nothing
     *    until it is resumed), and the auto-play step runs for a player the re-layout left paused.
     *    **The app is never restarted for this** — that is what v4.14 removed.
     *
     * Nothing here works on a guess about a pane whose app is unknown: an app is only ended when
     * this engine knows which app it is, and a missing task is only taken as "gone" when the
     * platform listed the display's tasks and none of them is the app ([TaskMover.hasTask]).
     */
    private fun applyPackagesOnLiveDisplay(
        side: Side,
        displayId: Int,
        sizeChanged: Boolean,
        wasLost: Boolean
    ) {
        val pkg = packages[side]
        val occupant = occupantOf(side)
        if (pkg == null) {
            if (occupant != null) {
                if (TaskMover.removeTasks(displayId, occupant)) {
                    Log.i(TAG, "pane $side emptied; $occupant removed from display $displayId")
                }
                if (activePackages[side] == occupant) activePackages.remove(side)
                // v4.17: whatever this pane was given last has been taken off the display.
                launchMarks.remove(side)
            }
            return
        }
        if (pkg != occupant) {
            // Another app for this pane, in the same tap that moved the divider. The app that is
            // no longer shown goes first (v4.11), then the new one is started at the rectangle the
            // display was just resized to, so it is measured at the pane's size from the start.
            if (occupant != null) {
                if (TaskMover.removeTasks(displayId, occupant)) {
                    Log.i(TAG, "pane $side removed $occupant from display $displayId before $pkg")
                }
                if (activePackages[side] == occupant) activePackages.remove(side)
                // v4.17: the previous instance is gone, so this is a real start.
                launchMarks.remove(side)
            }
            val started = launchOnDisplay(side, pkg, displayId, reorder = false, fatal = false)
            Log.i(
                TAG,
                "pane $side switched to $pkg on the kept display $displayId " +
                    "(was $occupant, started=$started)"
            )
            if (started) {
                // The display was being resized as this launch went in; one more look a moment
                // later is what made the created-display path reliable (v4.10).
                scheduleRewake(side, pkg, displayId)
            }
            return
        }
        // The same app stays on the display: only its rectangle moved.
        if (!TaskMover.hasTask(displayId, pkg)) {
            Log.w(TAG, "pane $side app $pkg is gone from display $displayId; starting it again")
            launchOnDisplay(side, pkg, displayId, reorder = false, fatal = false)
            return
        }
        if (sizeChanged || wasLost) {
            Log.i(
                TAG,
                "pane $side kept $pkg across the resize of display $displayId; waking it " +
                    "(sizeChanged=$sizeChanged, wasLost=$wasLost)"
            )
            wakeOnDisplay(side, pkg, displayId)
            // v4.18: the second wake (220 ms later, a whole `startActivity` more) is only for a
            // pane that lost its surface — there the display was re-attached underneath the app
            // and the window manager may not have laid it out yet. A pane that was merely resized
            // in place never stopped its activity and was never detached from its display; a
            // second start request there lands in the middle of the app's own relayout (a config
            // change on its main thread) and buys nothing. That was one of the calls made on
            // every ratio change, over and over, for a player that was already playing.
            if (wasLost) scheduleRewake(side, pkg, displayId)
            if (sizeChanged) onAppRestarted?.invoke(side, pkg)
        }
    }

    /** The app this pane is really showing right now (v4.16) — see [applyPackagesOnLiveDisplay]. */
    private fun occupantOf(side: Side): String? = activePackages[side] ?: shownPackages[side]

    private fun completeSwap(
        side: Side,
        host: DisplayHost,
        oldPane: Pane,
        created: Int,
        surface: Surface,
        width: Int,
        height: Int,
        dpi: Int
    ) {
        // v4.8: read the loss before clearing it — a pane that comes back from behind another
        // window needs its app woken on the new display even when moving the task succeeded.
        val wasSurfaceLost = surfaceLost.remove(side)
        // The pane has a working display again; the loss-driven rebuild budget starts over.
        lossRepairs.remove(side)
        panes[side] = Pane(created, surface, width, height, dpi)
        swappedAt[side] = System.currentTimeMillis()
        SystemTouchInjector.noteDisplayChange(created)
        // A pane that fullscreen has hidden keeps its new display frozen, so the app does not draw
        // into a pane nobody sees and does not start making a sound nobody asked for.
        if (frozenPanes.contains(side)) host.setState(created, false)
        val generation = (generations[side] ?: 0) + 1
        generations[side] = generation
        hideStatus(side)
        Log.i(
            TAG,
            "pane $side display ${oldPane.displayId} -> $created (#$generation, " +
                "${width}x$height @$dpi, surface ${surface.hashCode()})"
        )

        val pkg = packages[side]
        // v4.16: the app the pane is really showing, whether the last launch recorded it as active
        // or only as shown (both are kept because a preset states its intention before anything is
        // started — v4.11); the same question [applyPackagesOnLiveDisplay] asks on the kept path.
        val occupant = occupantOf(side)
        val sameApp = pkg != null && pkg == occupant
        // v4.14: a size change no longer divides the paths. The app that is already running in
        // this pane is carried onto the new display and then **resized** to its rectangle by the
        // platform, so a ratio change does not end it (the user's report on v4.13: "비율 변경할
        // 때마다 앱이 모두 꺼지고 재시작한다"). The size is still what the old v4.12 problem was
        // about — see [TaskMover.resizeTasksOnDisplay].
        val sizeChanged = abs(oldPane.width - width) > SIZE_TOLERANCE ||
            abs(oldPane.height - height) > SIZE_TOLERANCE
        var moved = false
        var started = false
        if (pkg != null && sameApp) {
            moved = TaskMover.moveRootTasks(oldPane.displayId, created, pkg)
            if (!moved) {
                // The move was refused: start the desired app directly on the new display.
                started = launchOnDisplay(side, pkg, created, reorder = true, fatal = false)
            } else {
                if (sizeChanged) {
                    // v4.14: the task was carried over with the bounds it had on the old display,
                    // which is what once left the map at its old width with the rest of the pane
                    // black. `resizeTask` lays the running task out at the new rectangle, and the
                    // app relayouts in place — no process, no route, no playback is lost.
                    val resized = TaskMover.resizeTasksOnDisplay(created, width, height)
                    Log.i(
                        TAG,
                        "pane $side moved $pkg ${oldPane.width}x${oldPane.height} -> " +
                            "${width}x$height on display $created without a restart " +
                            "(resize sent=$resized)"
                    )
                }
                if (sizeChanged || wasSurfaceLost) {
                    // A stopped activity draws nothing until it is resumed, and a task that was
                    // just resized still has to be brought back to the front of its own display
                    // so it is measured again (v4.8, v4.14). A route or a player keeps running
                    // across both the return and the ratio change.
                    Log.i(
                        TAG,
                        "pane $side app $pkg came back with the pane; waking it on display " +
                            "$created"
                    )
                    wakeOnDisplay(side, pkg, created)
                    // The display and its surface have just been created, so the first wake can be
                    // swallowed by a window manager that has not laid the new display out yet. One
                    // more wake a moment later is what makes it reliable (v4.10).
                    scheduleRewake(side, pkg, created)
                    if (sizeChanged) {
                        // The app is still running, but the layout it was given is new: a player
                        // whose activity was recreated by the configuration change is started
                        // again if it stayed paused (the step asks first — a player that is still
                        // playing is not touched).
                        onAppRestarted?.invoke(side, pkg)
                    }
                }
            }
        } else if (pkg != null) {
            // The package changed (e.g. a preset with another app): the app that is no longer
            // shown is taken off the old display so it cannot talk from behind the new one, and
            // the desired app is started on the new display at its rectangle.
            if (sizeChanged) {
                if (occupant != null && occupant != pkg) {
                    TaskMover.removeTasks(oldPane.displayId, occupant)
                }
            }
            started = launchOnDisplay(side, pkg, created, reorder = false, fatal = false)
        }
        // The app has left the old display (moved) or a new instance is starting on the new one:
        // its content is not needed any more.
        //
        // v4.11: when the move was refused and the app had to be started again, the old display
        // still holds the old instance for another RELEASE_DELAY_MS. For a navigation app that is
        // a second voice giving the same instruction — the "네비 소리가 두번씩" report. One more
        // move puts whatever is left of the app on the new display, and the old display is then
        // released almost at once instead of 600 ms later.
        //
        // v4.14: the move is the way every size change takes now, so a moved task retires its old
        // display on the normal delay — nothing of the app is left on it, and the extra moment
        // lets the resize land before the display it came from goes away.
        if (pkg != null && !moved && started) {
            handler.postDelayed({
                if (released) return@postDelayed
                if (panes[side]?.displayId != created) return@postDelayed
                if (packages[side] != pkg) return@postDelayed
                TaskMover.moveRootTasks(oldPane.displayId, created, pkg)
            }, FAST_MOVE_RETRY_MS)
            retire(host, oldPane.displayId, FAST_RELEASE_MS)
        } else {
            retire(host, oldPane.displayId)
        }
        scheduleReport(side, created)
    }

    /**
     * Queues [displayId] for release, [delayMs] from now (v4.6).
     *
     * A ratio change replaces both panes, and releasing two displays in the same moment is one of
     * the display transactions the input dispatcher stalled on. [pumpRetire] therefore lets one
     * go, then the next, spacing them by [RELEASE_DELAY_MS]. Only a pane whose app had to be
     * started again on the move's failure passes [FAST_RELEASE_MS] (v4.11): there an old instance
     * would otherwise keep talking for another 600 ms.
     */
    private fun retire(host: DisplayHost, displayId: Int, delayMs: Long = RELEASE_DELAY_MS) {
        retiring.addLast(host to displayId)
        pumpRetire(delayMs)
    }

    private fun pumpRetire(delayMs: Long = RELEASE_DELAY_MS) {
        if (retiringBusy) return
        val next = retiring.removeFirstOrNull() ?: return
        retiringBusy = true
        handler.postDelayed({
            retiringBusy = false
            if (!released) next.first.release(next.second)
            pumpRetire(delayMs)
        }, delayMs)
    }

    /**
     * Reads the display's real rectangle back once, a moment after it was created, and writes a log
     * line — the one thing that tells a later reader whether the display kept the size it was made
     * with. Nothing is detached or rebuilt from here.
     */
    private fun scheduleReport(side: Side, displayId: Int) {
        if (!VERBOSE_REPORT) return
        handler.postDelayed({
            if (released) return@postDelayed
            val display = try {
                displayManager.getDisplay(displayId)
            } catch (t: Throwable) {
                null
            }
            if (display == null) {
                Log.i(TAG, "pane $side display $displayId is not listed by DisplayManager")
                return@postDelayed
            }
            val real = Point()
            val measured = runCatching { display.getRealSize(real) }.isSuccess
            val state = runCatching { display.state }.getOrNull()
            Log.i(
                TAG,
                "pane $side display $displayId reports " +
                    "${if (measured) "${real.x}x${real.y}" else "no size"}, " +
                    "state ${state ?: "?"}"
            )
            val pane = panes[side]
            if (pane != null && pane.displayId == displayId && measured &&
                (abs(real.x - pane.width) > SIZE_TOLERANCE || abs(real.y - pane.height) > SIZE_TOLERANCE)
            ) {
                Log.w(
                    TAG,
                    "pane $side display $displayId kept ${real.x}x${real.y} " +
                        "instead of ${pane.width}x${pane.height}"
                )
            }
        }, REPORT_DELAY_MS)
    }

    private fun hostName(host: DisplayHost): String = when (host) {
        is SystemDisplayHost -> "플랫폼 권한 경로(TRUSTED)"
        is ShizukuDisplayHost -> "Shizuku(shell) 경로"
        else -> "앱 자체 권한 경로"
    }

    /**
     * v4.3: a short status line over a pane, for the cases where the pane cannot show a picture
     * for a reason the log only would keep to itself. A toast is gone before anyone in a car has
     * read it, so the line stays until the pane has a display again ([hideStatus]).
     */
    private fun showStatus(side: Side, text: String) {
        handler.post {
            if (released) return@post
            val view = viewOf(side)
            val parent = view.parent as? ViewGroup ?: return@post
            val label = statusLabels.getOrPut(side) {
                TextView(parent.context).apply {
                    setTextColor(0xFFFFD24A.toInt())
                    textSize = 11f
                    setPadding(context.dp(8), context.dp(4), context.dp(8), context.dp(4))
                    setBackgroundColor(0xCC000000.toInt())
                    maxLines = 3
                    layoutParams = FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        Gravity.TOP or Gravity.CENTER_HORIZONTAL
                    ).apply { topMargin = context.dp(6) }
                }.also { parent.addView(it) }
            }
            label.text = text
            label.visibility = View.VISIBLE
        }
    }

    private fun hideStatus(side: Side) {
        handler.post {
            statusLabels[side]?.visibility = View.GONE
        }
    }

    private fun reportUnavailable() {
        if (unavailableReported) return
        unavailableReported = true
        onUnavailable(
            "이 기기는 가상 화면에 앱을 띄우는 것을 허용하지 않습니다. '자유창 안전 모드'로 전환합니다."
        )
    }

    private fun displayName(side: Side): String =
        "bmw-f07-" + (if (side == Side.LEFT) "left" else "right")

    override fun launch(side: Side, packageName: String) {
        val previous = shownPackages[side]
        packages[side] = packageName
        val displayId = panes[side]?.displayId
        if (displayId == null) {
            scheduleSync()
            return
        }
        // v4.11: a pane that moves on to another app leaves the old one running behind the new
        // one — the task stays on the display and a navigation app in the background keeps
        // talking. The app that is no longer shown is taken off this pane's display first.
        if (previous != null && previous != packageName) {
            if (TaskMover.removeTasks(displayId, previous)) {
                Log.i(TAG, "pane $side removed $previous from display $displayId before $packageName")
            }
            if (activePackages[side] == previous) activePackages.remove(side)
            // v4.17: the app this pane was given last is off the display now, so the launch below
            // is a real start and must not be taken for a repeat (see [launchOnDisplay]).
            launchMarks.remove(side)
        }
        launchOnDisplay(side, packageName, displayId, reorder = false)
    }

    override fun preparePackages(left: String?, right: String?) {
        // Only the intention is recorded: a preset that also changes the ratio has to launch on the
        // display the pane is about to have, so nothing is started on the old one (v4.11). The app
        // that is really on a pane is tracked separately ([shownPackages]) and is only ended when
        // the pane is emptied or given another app.
        if (left != null) packages[Side.LEFT] = left else forget(Side.LEFT)
        if (right != null) packages[Side.RIGHT] = right else forget(Side.RIGHT)
    }

    /** The pane's app is forgotten without being touched — see [preparePackages]. */
    private fun forget(side: Side) {
        packages.remove(side)
        activePackages.remove(side)
        // v4.17: a new intention is a new launch, even when the app is the same one.
        launchMarks.remove(side)
    }

    override fun clear(side: Side) {
        // v4.11: an emptied pane also ends the app that is on it. Until v4.10 the app kept running
        // behind the pane's empty overlay, so "앱 빼기" left a navigation app talking (or a player
        // playing) over a pane that looked empty.
        val pkg = shownPackages.remove(side)
        packages.remove(side)
        activePackages.remove(side)
        // v4.17: an emptied pane starts its next app fresh, even inside the launch-dedupe window.
        launchMarks.remove(side)
        if (pkg != null) {
            val displayId = panes[side]?.displayId ?: return
            if (TaskMover.removeTasks(displayId, pkg)) {
                Log.i(TAG, "pane $side cleared; $pkg removed from display $displayId")
            }
        }
    }

    /**
     * Fullscreen hides the other pane: its display is frozen (`setDisplayState(false)`) instead of
     * being released or left drawing, so the app keeps its state and the GPU is not asked for a
     * picture nobody sees. Coming back unfreezes it and re-attaches the pane's current surface.
     */
    override fun setPaneVisible(side: Side, visible: Boolean) {
        val pane = panes[side] ?: return
        val host = hosts[side] ?: return
        if (visible) {
            // v4.11: only a display this engine actually froze is resumed. `setDisplayState(true)`
            // on a display that was never frozen is what left both panes blank on this firmware in
            // v4.1, so the fullscreen toggle now says "show" only to the pane it hid.
            if (frozenPanes.remove(side)) {
                host.setState(pane.displayId, true)
                val surface = surfaceOf(viewOf(side))
                if (surface != null && surface.isValid) {
                    host.setSurface(pane.displayId, surface)
                    SystemTouchInjector.noteDisplayChange(pane.displayId)
                }
            }
            scheduleSync()
        } else if (frozenPanes.add(side)) {
            host.setState(pane.displayId, false)
        }
    }

    override fun setDensity(side: Side, dpi: Int) {
        densities[side] = dpi.coerceIn(Settings.MIN_DPI, Settings.MAX_DPI)
        scheduleSync()
    }

    /**
     * Gives this pane a brand-new display on demand (the pane menu's "화면 다시 그리기"): the
     * escape hatch for a pane that came back black.
     */
    override fun redraw(side: Side) {
        if (released) return
        val old = panes.remove(side)
        val host = hosts[side]
        if (old != null && host != null) {
            // Give the new display time to take the app before the old one takes it away.
            retire(host, old.displayId, RELEASE_DELAY_MS + 400L)
            Log.i(TAG, "pane $side redraw requested; display ${old.displayId} will be released")
        }
        if (viewOf(side).width > 0 && viewOf(side).height > 0) {
            scheduleSwap(side, 0L)
        } else {
            scheduleSync()
        }
    }

    /**
     * Brings the pane's app back to the front of its own display without changing what it shows
     * (v4.8).
     *
     * The activity on top of the app's task is the one that is re-ordered. A launch intent would
     * re-order the app's *main* activity instead, which moves an open route or player off the
     * screen on every return; that launch intent is only the fallback, for a firmware whose task
     * information cannot be read.
     */
    private fun wakeOnDisplay(side: Side, packageName: String, displayId: Int) {
        val top = TaskMover.topActivityOn(displayId, packageName)
        if (top == null) {
            launchOnDisplay(side, packageName, displayId, reorder = true, fatal = false)
            return
        }
        // v4.10: no ACTION_MAIN any more. It is not needed to start an explicit component, and a
        // top activity that has no MAIN filter in its manifest was the one case the wake could
        // not resume at all.
        val intent = Intent().apply {
            component = top
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
        }
        val options = ActivityOptions.makeBasic()
        options.setLaunchDisplayId(displayId)
        try {
            context.startActivity(intent, options.toBundle())
            activePackages[side] = packageName
            launchErrorReported = false
        } catch (e: Exception) {
            // A component this build may not start (the standard build runs as a plain app): the
            // app's own launch intent is the way that always exists.
            Log.w(TAG, "pane $side wake of ${top.flattenToShortString()} failed (${e.javaClass.simpleName})")
            launchOnDisplay(side, packageName, displayId, reorder = true, fatal = false)
        }
    }

    /**
     * Wakes a pane's app once more, a moment after the display it came back on was created
     * (v4.10).
     *
     * Moving the task and the first wake happen in the same frame that creates the display, and a
     * stopped app on a display the window manager has not laid out yet can miss it. The second
     * wake is skipped when the engine was released or the pane already has another display, so a
     * quick second return cannot be woken twice on the wrong display. The app's top activity is
     * woken again (not its main activity), and only when its task is really gone from the display
     * is the launch intent used.
     */
    private fun scheduleRewake(side: Side, packageName: String, displayId: Int) {
        handler.postDelayed({
            if (released) return@postDelayed
            if (panes[side]?.displayId != displayId) return@postDelayed
            if (packages[side] != packageName) return@postDelayed
            Log.i(TAG, "pane $side re-waking $packageName on display $displayId")
            if (TaskMover.hasTask(displayId, packageName)) {
                wakeOnDisplay(side, packageName, displayId)
            } else {
                launchOnDisplay(side, packageName, displayId, reorder = true, fatal = false)
            }
        }, WAKE_RETRY_MS)
    }

    private fun launchOnDisplay(
        side: Side,
        packageName: String,
        displayId: Int,
        reorder: Boolean,
        /** When false, a refusal only shows on the pane; it does not condemn the whole engine. */
        fatal: Boolean = true
    ): Boolean {
        val intent = context.packageManager.getLaunchIntentForPackage(packageName)
        if (intent == null) {
            onMessage("앱을 찾을 수 없습니다: $packageName")
            return false
        }
        // v4.17: the same app, on the same display, asked for twice in a moment. One of these
        // callers is the layout pass that creates a pane's display ([createDisplay]), another is
        // the launcher's launchApp, a third is the return check ([repairPane]); with a cold-starting
        // player the platform stacks three start requests onto one busy process and the system
        // shows "응답 없음 · 대기". The first one is enough.
        val age = launchAge(side, packageName, displayId)
        if (age in 0..LAUNCH_DEDUPE_MS) {
            Log.i(
                TAG,
                "pane $side was given $packageName on display $displayId ${age}ms ago; " +
                    "not starting it again"
            )
            shownPackages[side] = packageName
            return true
        }
        shownPackages[side] = packageName
        intent.addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
        )
        if (otherPaneShows(side, packageName)) {
            // v4.11: `FLAG_ACTIVITY_MULTIPLE_TASK` is what made the same app run **twice**. It is
            // added only for the one case that needs it — both panes were deliberately given the
            // same app, so this pane needs an instance of its own instead of taking the other
            // pane's task away. For every other launch the flag stays off: with `NEW_TASK` alone
            // the platform re-uses the instance the app already has (the task already on this
            // display, or one on another display, which `setLaunchDisplayId` moves here) instead
            // of opening a second copy that talks over the first one (user report: "왜 네비 소리가
            // 두번씩 들리지?", 2026-11-27).
            intent.addFlags(Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
        } else if (reorder) {
            // Bring the already running activity back without recreating it; the window manager
            // then lays it out into the resized display.
            intent.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
        }
        val options = ActivityOptions.makeBasic()
        options.setLaunchDisplayId(displayId)
        // v4.17: recorded before the call, so a launch the platform refuses is not retried in a
        // tight loop either (the pane names the failure — see below).
        launchMarks[side] = LaunchMark(packageName, displayId, System.currentTimeMillis())
        return try {
            context.startActivity(intent, options.toBundle())
            activePackages[side] = packageName
            launchErrorReported = false
            true
        } catch (e: Exception) {
            // v4.3: the one failure that reads as "a black pane" from the driver's seat — the
            // display never received the app. Name it on the pane and in the log.
            Log.e(TAG, "pane $side launch of $packageName on display $displayId failed", e)
            showStatus(side, "앱을 이 창에서 열 수 없습니다\n${e.javaClass.simpleName}")
            if (fatal && !launchErrorReported) {
                launchErrorReported = true
                reportUnavailable()
            }
            false
        }
    }

    /**
     * True when the **other** pane is really showing [packageName] right now (v4.11).
     *
     * Both the package this pane is meant to show and the one that was last launched are checked,
     * and — because a pane can be cleared while its app keeps running — the tasks actually on the
     * other pane's display are asked as well. Only then may a launch take a second instance of the
     * app; otherwise it must reuse the one that exists.
     */
    private fun otherPaneShows(side: Side, packageName: String): Boolean {
        val other = if (side == Side.LEFT) Side.RIGHT else Side.LEFT
        if (packages[other] == packageName || activePackages[other] == packageName) return true
        val displayId = panes[other]?.displayId ?: return false
        return TaskMover.holdsTask(displayId, packageName)
    }

    override fun release() {
        released = true
        handler.removeCallbacksAndMessages(null)
        for (side in listOf(Side.LEFT, Side.RIGHT)) {
            swaps.remove(side)?.let { handler.removeCallbacks(it) }
            val displayId = panes[side]?.displayId
            if (displayId != null) {
                // v4.18: the app on this display is let go of cleanly before the display is
                // released, so it never draws into a queue that is being torn down.
                hosts[side]?.setSurface(displayId, null)
                hosts[side]?.release(displayId)
            }
        }
        panes.clear()
        hosts.clear()
        // A display whose release was still pending would otherwise outlive the engine.
        retiring.forEach { (owner, displayId) -> owner.release(displayId) }
        retiring.clear()
        retiringBusy = false
        swapping = null
        lastSwapEndedAt = 0L
        statusLabels.values.forEach { label -> (label.parent as? ViewGroup)?.removeView(label) }
        statusLabels.clear()
        pendingTimeouts.values.forEach { handler.removeCallbacks(it) }
        pendingTimeouts.clear()
        pendingSwaps.clear()
        fullCheck = null
        lossRepairs.clear()
        commitAt.clear()
        restoreOriginalSurface(leftView, leftSurface)
        restoreOriginalSurface(rightView, rightSurface)
        leftView = leftSurface
        rightView = rightSurface
        packages.clear()
        activePackages.clear()
        shownPackages.clear()
        waits.clear()
        surfaceWaits.clear()
        swaps.clear()
        swappedAt.clear()
        surfaceLost.clear()
        frozenPanes.clear()
        gestures.clear()
        surfaces.values.forEach { try { it.release() } catch (_: Throwable) {} }
        surfaces.clear()
    }

    private fun restoreOriginalSurface(current: TextureView, original: TextureView) {
        if (current === original) return
        val parent = current.parent as? ViewGroup ?: return
        val index = parent.indexOfChild(current).coerceAtLeast(0)
        parent.removeView(current)
        if (original.parent == null) {
            original.visibility = current.visibility
            parent.addView(original, index.coerceAtMost(parent.childCount))
        }
    }

    companion object {
        private const val TAG = "MNLauncher"
        private const val SYNC_DELAY_MS = 64L

        /** A replacement waits this long after the last pass that still saw a moved rectangle. */
        private const val GEOMETRY_SETTLE_MS = 380L

        /** Committed ratio/preset changes settle quickly without waiting for drag debouncing. */
        private const val COMMIT_SETTLE_MS = 60L

        /** A destroyed-and-recreated surface is replaced quickly; the pane is not visible then. */
        private const val SURFACE_SWAP_MS = 120L

        /** The old display is released once the app has had time to arrive on the new one. */
        private const val RELEASE_DELAY_MS = 600L

        private const val RETRY_MS = 250L
        private const val PENDING_SWAP_TIMEOUT_MS = 1000L

        /** Do not replace the same pane's display more often than this (an app restart each time). */
        private const val SWAP_COOLDOWN_MS = 250L

        /** The two panes' displays are never replaced in the same moment (v4.6). */
        private const val SWAP_GAP_MS = 180L

        /** A read-back of the display's size, only for the log. */
        private const val REPORT_DELAY_MS = 700L
        private const val VERBOSE_REPORT = true

        /** A pixel of rounding between the pane rectangle and the display metrics is normal. */
        private const val SIZE_TOLERANCE = 2

        /**
         * v4.17: the same app is not started twice on one display inside this window — see
         * [launchOnDisplay]. Long enough to cover the layout pass, the launcher's own launch and
         * the 280 ms return check of one boot, short enough that a real "open it again" tap works.
         */
        private const val LAUNCH_DEDUPE_MS = 1_500L

        /**
         * v4.17: how long after a launch a missing task is read as "still starting" rather than
         * "gone" — see [repairPane]. A cold player's task appears well inside this, and the pane
         * is checked again on the next return after it.
         */
        private const val STARTUP_SETTLE_MS = 4_000L

        /** ~2.6 s of waiting for the Shizuku touch service before the local host is used. */
        private const val MAX_WAIT_TRIES = 40

        /** ~0.4 s of retries for a pane surface that is being re-created. */
        private const val MAX_SURFACE_WAITS = 6

        /** A pane that a return found not laid out yet is looked at again a few times (v4.8). */
        private const val MAX_RESUME_PASSES = 6
        private const val RESUME_RETRY_MS = 350L

        /**
         * v4.18: how long a focus-only return waits before it looks for the panes' apps too — see
         * [checkPanes]. Long enough that a dialog which only blinked the focus does not make it
         * fire, short enough that an app killed behind an overlay is back within a second.
         */
        private const val FULL_CHECK_AFTER_FOCUS_MS = 1_200L

        /**
         * v4.18: no pane's task list is asked twice inside this window. `getTasks` is a binder
         * round trip to ActivityTaskManager, and a resume/focus burst used to make it twice per
         * pane per event while the apps on those displays were busy.
         */
        private const val APP_CHECK_MIN_INTERVAL_MS = 2_500L

        /** How many times a pane may be rebuilt on a reported surface loss before giving up (v4.10). */
        private const val MAX_LOSS_REPAIRS = 3

        /** The second wake after a return, once the new display has settled (v4.10). */
        private const val WAKE_RETRY_MS = 220L

        /** A fallback launch leaves the old instance behind; its display goes this soon (v4.11). */
        private const val FAST_RELEASE_MS = 140L

        /** One more move off the old display, before it is released (v4.11). */
        private const val FAST_MOVE_RETRY_MS = 60L

        /** A committed bounds pass settles quickly only this long after it arrived (v4.10). */
        private const val COMMIT_WINDOW_MS = 1200L

        /** The platform-signed build's application id suffix (see app/build.gradle.kts). */
        private const val SYSTEMUID_SUFFIX = ".systemuid"
    }
}
