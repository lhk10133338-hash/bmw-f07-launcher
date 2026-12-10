package com.hyteck.bmwf07launcher

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.provider.Settings as AndroidSettings
import android.speech.SpeechRecognizer
import android.util.Log
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import com.hyteck.bmwf07launcher.ai.AiDiagnostics
import com.hyteck.bmwf07launcher.ai.AiHotkey
import com.hyteck.bmwf07launcher.ai.AiKey
import com.hyteck.bmwf07launcher.ai.AiSecrets
import com.hyteck.bmwf07launcher.ai.AiVoice
import com.hyteck.bmwf07launcher.data.AppRepository
import com.hyteck.bmwf07launcher.data.Preset
import com.hyteck.bmwf07launcher.data.LauncherMode
import com.hyteck.bmwf07launcher.data.Settings
import com.hyteck.bmwf07launcher.engine.HomeMapDisplay
import com.hyteck.bmwf07launcher.engine.Privileges
import com.hyteck.bmwf07launcher.mcu.McuLiveClient
import com.hyteck.bmwf07launcher.mcu.McuLiveState
import com.hyteck.bmwf07launcher.mcu.McuProbe
import com.hyteck.bmwf07launcher.obd.ObdLog
import com.hyteck.bmwf07launcher.obd.ObdManager
import com.hyteck.bmwf07launcher.obd.ObdStatus
import com.hyteck.bmwf07launcher.util.ScaledActivity
import com.hyteck.bmwf07launcher.databinding.ActivitySettingsBinding
import com.hyteck.bmwf07launcher.databinding.ItemPresetEditBinding
import com.hyteck.bmwf07launcher.service.LauncherAccessibilityService
import com.hyteck.bmwf07launcher.service.NotificationAccess
import com.hyteck.bmwf07launcher.shizuku.ShizukuBridge
import com.hyteck.bmwf07launcher.ui.AppPickerDialog
import com.hyteck.bmwf07launcher.ui.HudReading
import com.hyteck.bmwf07launcher.ui.TopHud
import com.hyteck.bmwf07launcher.ui.toHudReading
import com.hyteck.bmwf07launcher.ui.withMcu
import com.hyteck.bmwf07launcher.util.BootFileBrowser
import com.hyteck.bmwf07launcher.util.BootMediaPicker
import com.hyteck.bmwf07launcher.util.CrashLog
import com.hyteck.bmwf07launcher.util.applyImmersive
import com.hyteck.bmwf07launcher.util.dp
import com.hyteck.bmwf07launcher.util.toast
import rikka.shizuku.Shizuku

class SettingsActivity : ScaledActivity() {

    private lateinit var binding: ActivitySettingsBinding
    private lateinit var settings: Settings
    private lateinit var repo: AppRepository

    /** v4.13: the BMW mark stays over this screen as well; the clock belongs to the launcher. */
    private var hud: TopHud? = null

    /** v3.4: Shizuku's own permission dialog reports back here. */
    private val shizukuPermissionListener =
        Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
            if (requestCode != REQUEST_SHIZUKU) return@OnRequestPermissionResultListener
            val granted = grantResult == PackageManager.PERMISSION_GRANTED
            toast(
                getString(
                    if (granted) R.string.shizuku_granted_toast else R.string.shizuku_denied_toast
                )
            )
            ShizukuBridge.refresh()
            updateShizukuLabel()
        }

    /** The bridge reports every change of state (binder arrived, service connected…). */
    private val shizukuStateListener: (ShizukuBridge.State) -> Unit = {
        runOnUiThread { updateShizukuLabel() }
    }

    private val presetRows = ArrayList<ItemPresetEditBinding>()

    /** UI scale this screen was built with, so the screen knows when it has to be rebuilt. */
    private var appliedScale = 0

    /**
     * v4.2: whatever picker the unit answered with (`OPEN_DOCUMENT`, `GET_CONTENT` or a gallery
     * `PICK`) lands here. The file is copied into app storage right away: the boot logo plays
     * before any URI grant exists, so a `content://` handle alone would be gone by the next boot.
     */
    private val pickIntroMedia =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode != Activity.RESULT_OK) return@registerForActivityResult
            val data = result.data ?: return@registerForActivityResult
            val uri = data.data
                ?: data.clipData?.let { if (it.itemCount > 0) it.getItemAt(0).uri else null }
                ?: return@registerForActivityResult
            importIntroMedia(uri)
        }

    /**
     * Storage access the built-in browser needs to list media. On the SystemUID build these are
     * already granted; on the standard build the answer only decides how much the list can see.
     */
    private val mediaPermission =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            // v4.3: whatever the user answered, the folder browser opens with what it can see.
            pendingAfterPermission?.invoke()
            pendingAfterPermission = null
        }

    /** Work to continue once a storage permission prompt has been answered (v4.3). */
    private var pendingAfterPermission: (() -> Unit)? = null

    // ------------------------------------------------------------- OBD (v4.20)

    private val mainHandler = Handler(Looper.getMainLooper())

    /** Work to continue once the Bluetooth permission prompt has been answered. */
    private var pendingObdAction: (() -> Unit)? = null

    private val obdPermission =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            val action = pendingObdAction
            pendingObdAction = null
            action?.invoke()
        }

    /** v5.29 — the microphone prompt of the AI section. */
    private val micPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            updateAiUi(getString(if (granted) R.string.ai_mic_granted else R.string.ai_mic_needed))
            ObdLog.add(if (granted) "AI 마이크 권한 허용됨" else "AI 마이크 권한 거부됨")
        }

    /** The engine posts on the main thread already; this only paints the row. */
    private val obdListener: (ObdStatus) -> Unit = { status -> updateObdUi(status) }

    /** v5.24 — the last vLinker snapshot, so the 올인원's line can repaint between two of them. */
    private var lastObdStatus: ObdStatus = ObdStatus()

    /** v5.24 — the 올인원's live state, from its poll thread; the row is repainted on this one. */
    private val mcuListener: (McuLiveState) -> Unit = {
        if (::binding.isInitialized) mainHandler.post { updateObdUi(lastObdStatus) }
    }

    /**
     * Keeps the log box fresh while this screen is open (the engine writes off the UI thread).
     *
     * v5.8 (2026-12-05): the user's *"로그를 위로 올려서 보려고 하면 자꾸 밑으로 내려간다"*. The tick
     * used to `fullScroll` to the bottom once a second whether anything had been added or not, so a
     * line further up could never be read. Two things changed: the box is only rewritten when the
     * text really differs, and it only scrolls down when it was already at the bottom ([logPinned]) —
     * a reader who scrolled up stays where they are until they scroll back down themselves.
     */
    private val obdLogTick = object : Runnable {
        override fun run() {
            if (!::binding.isInitialized) return
            // v5.26 — the once-a-second rebuild of the log and the pinned box is guarded. It reads
            // the probe block, the dumps and the app log, all of which are written by other threads;
            // an exception here was a main-thread crash one second after a value the box prints
            // arrived, whatever screen the driver was on.
            try {
                val text = ObdLog.snapshot().takeLast(LOG_LINES).joinToString("\n")
                if (text != lastLogText) {
                    lastLogText = text
                    binding.tvObdLog.text = text
                    if (logPinned) {
                        binding.obdLogScroll.post { binding.obdLogScroll.fullScroll(View.FOCUS_DOWN) }
                    }
                }
                binding.tvDidScanResult.text = didScanResultText()
            } catch (t: Throwable) {
                ObdLog.add("설정 로그 갱신 실패 (${t.javaClass.simpleName})")
                Log.w(TAG, "settings log tick failed", t)
            }
            mainHandler.postDelayed(this, LOG_TICK_MS)
        }
    }

    /** The log text painted last, so an unchanged ring does not touch the view (v5.8). */
    private var lastLogText: String? = null

    /**
     * Whether the log box follows new lines. Set from the box's own scroll events (v5.8): the box is
     * "pinned" while it sits at the bottom, and every scroll that leaves it there keeps that true —
     * including this screen's own `fullScroll`, which is why no user/programmatic flag is needed.
     */
    private var logPinned = true

    /** The DID scan's own box, kept out of the ring so it cannot be pushed away (v5.8). */
    private fun didScanResultText(): String {
        val manager = ObdManager.get(this)
        val summary = manager.lastDidScanSummary.ifBlank { "마지막 DID 스캔 결과: 아직 없음" }
        // v5.11: what this session's probe took, with the DID and the bytes each value came from —
        // the `ATF`/`GEAR` figure beside the answer that produced it, in the same pinned box, so
        // the log does not have to be scrolled at all to see it.
        val probe = manager.probeSummaryText()
        // v5.13: the quick dump's own block — `DID=hex` for every DID this car answers — sits between
        // the scan's result and the probe's, because it is the one the user photographs twice (cold
        // and warm) to find the DID that moves.
        val dump = manager.lastDidDumpSummary
        // v5.16: the precise dump goes first — it is the newest thing pressed and the one he reads
        // after tomorrow's drive (oil temperature, gear, the fuel's raw bytes), so it must not be
        // pushed below the scan's older block.
        val precise = manager.lastPreciseSummary
        // v5.19: the unit's own MCU/CAN probe goes above everything — it is the newest press and the
        // one he photographs to answer whether the MCU can hand over gear/fuel/doors/TPMS at all.
        val mcu = McuProbe.lastSummary
        return buildString {
            // v5.26 — the previous run's crash, at the top of the box: the driver photographs this
            // box anyway, and it is where the version that has to be fixed is named.
            val crash = CrashLog.summary()
            if (crash.isNotBlank()) append(crash).append("\n\n")
            if (mcu.isNotBlank()) append(mcu).append("\n\n")
            if (precise.isNotBlank()) append(precise).append("\n\n")
            append(summary)
            if (dump.isNotBlank()) append("\n\n").append(dump)
            if (probe.isNotBlank()) append("\n\n").append(probe)
        }
    }

    /** Set while the "모든 파일 접근" settings screen is in front, so its return opens the browser. */
    private var waitingStorageReturn = false

    private fun isImageType(type: String?): Boolean = type?.startsWith("image") == true

    /** The bars come back after a dialog or a focus change: hide them again at once (v3.2). */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) applyImmersive()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        applyImmersive()
        hud = TopHud.attach(this, showClock = false)

        settings = Settings(this)
        repo = AppRepository(this)
        appliedScale = settings.uiScale

        ShizukuBridge.init(this)
        ShizukuBridge.addListener(shizukuStateListener)
        try {
            Shizuku.addRequestPermissionResultListener(shizukuPermissionListener)
        } catch (e: Exception) {
            // Shizuku is not installed (or too old): the status row still explains it.
        }

        binding.btnBack.setOnClickListener { finish() }

        setupStart()
        setupMode()
        setupNaviAccess()
        setupTheme()
        setupEngine()
        setupShizuku()
        setupRatio()
        setupDpi()
        setupLauncherScale()
        setupMusic()
        setupNavi()
        setupAi()
        setupPresets()
        setupDock()
        setupObd()
        setupMcuProbe()
        setupPermissions()

        // v5.24: the settings screen holds the live channel too, so its line keeps moving while it
        // is the screen in front (the launcher behind it holds its own count).
        McuLiveClient.start(this, this)

        updateVideoName()
        // v5.8: the footer reads the build's own version instead of the v5.0 it was typed as.
        binding.tvVersion.text =
            "BMW MN-Launcher v${BuildConfig.VERSION_NAME} · 2560×720 / Android 14"
    }

    /** Leaving the drawer must not animate over the launcher's panes. */
    override fun finish() {
        super.finish()
        noTransition()
    }

    override fun onResume() {
        super.onResume()
        applyImmersive()
        ShizukuBridge.refresh()
        updateShizukuLabel()
        if (::binding.isInitialized) {
            ObdManager.get(this).addListener(obdListener)
            McuLiveClient.addListener(mcuListener)
            updateObdUi(ObdManager.get(this).statusNow())
            mainHandler.removeCallbacks(obdLogTick)
            mainHandler.post(obdLogTick)
            // v5.11: this screen opens at the newest line, so the last thing the car said is in
            // view without a drag — the old code only followed new lines and started at the top.
            if (logPinned) {
                binding.obdLogScroll.post { binding.obdLogScroll.fullScroll(View.FOCUS_DOWN) }
            }
        }
        // v4.3: back from the "모든 파일 접근" screen — open the browser the user was after.
        if (waitingStorageReturn) {
            waitingStorageReturn = false
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || Environment.isExternalStorageManager()) {
                showBootFileBrowser()
            }
        }
    }

    override fun onPause() {
        super.onPause()
        // v5.32 — a capture that is left behind must not keep swallowing keys.
        if (capturingAiKey) endAiKeyCapture()
        mainHandler.removeCallbacks(obdLogTick)
        McuLiveClient.removeListener(mcuListener)
    }

    override fun onDestroy() {
        ObdManager.get(this).removeListener(obdListener)
        McuLiveClient.stop(this)
        mainHandler.removeCallbacksAndMessages(null)
        hud?.release()
        hud = null
        ShizukuBridge.removeListener(shizukuStateListener)
        try {
            Shizuku.removeRequestPermissionResultListener(shizukuPermissionListener)
        } catch (e: Exception) {
            // Nothing to remove.
        }
        super.onDestroy()
    }

    @Suppress("DEPRECATION")
    private fun noTransition() {
        overridePendingTransition(0, 0)
    }

    // -------------------------------------------------------- start & restore

    private fun setupStart() {
        binding.switchRememberSession.isChecked = settings.rememberSession
        binding.switchBoot.isChecked = settings.bootAutostart
        binding.switchIntro.isChecked = settings.introEnabled
        binding.switchSkipReturn.isChecked = settings.introSkipOnReturn

        binding.switchRememberSession.setOnCheckedChangeListener { _, checked ->
            settings.rememberSession = checked
        }
        binding.switchBoot.setOnCheckedChangeListener { _, checked ->
            settings.bootAutostart = checked
        }
        binding.switchIntro.setOnCheckedChangeListener { _, checked ->
            settings.introEnabled = checked
        }
        binding.switchSkipReturn.setOnCheckedChangeListener { _, checked ->
            settings.introSkipOnReturn = checked
        }
        binding.btnPickVideo.setOnClickListener {
            // v4.3: a short press opens the launcher's own folder browser. The unit's own picker
            // (the one that shows only LOCAL > Ts) is a secondary button inside it — handing the
            // job to that picker first is what kept the user out of the folder their file is in.
            openBootFileBrowser()
        }
        binding.btnResetVideo.setOnClickListener {
            settings.introVideoUri = null
            settings.introMediaType = null
            settings.introBuiltin = false
            updateVideoName()
            toast("부팅 로고 없이 바로 시작합니다")
        }
        // v4.0: the built-in M animation is only used when the user asks for it; the boot screen
        // has no logo of its own otherwise.
        binding.btnBuiltinIntro.setOnClickListener {
            settings.introVideoUri = null
            settings.introMediaType = null
            settings.introBuiltin = true
            updateVideoName()
            toast("내장 M 인트로를 부팅 로고로 사용합니다")
        }
    }

    /**
     * v5.0 — the screen the launcher opens with: iDrive home (default), the v4.21 split screen, or
     * the M Sport cluster. Written to [Settings.startMode]; the running screen is not changed here,
     * it is the choice for the next start.
     */
    /**
     * v5.0 — the notification listener behind the home screen's turn-by-turn card.
     *
     * The status line says whether Naver Map's notifications may be read; the button opens the
     * system list where the driver turns it on. On the platform-signed SystemUID build the
     * launcher already put itself on that list at start-up, so the line reports it as allowed and
     * the button is only a way back if the firmware reset it.
     */
    private fun setupNaviAccess() {
        fun refresh() {
            val on = NotificationAccess.isEnabled(this)
            binding.naviAccessStatus.setText(
                if (on) R.string.navi_access_on else R.string.navi_access_off
            )
            binding.btnNaviAccess.isEnabled = !on
            binding.btnNaviAccess.alpha = if (on) 0.45f else 1f
        }
        refresh()
        binding.btnNaviAccess.setOnClickListener {
            if (!NotificationAccess.tryEnableSilently(this)) {
                NotificationAccess.openSettings(this)
            }
            binding.root.postDelayed({ refresh() }, 600L)
        }
    }

    private fun setupMode() {
        val mode = LauncherMode.of(settings.startMode)
        binding.rbModeIdrive.isChecked = mode == LauncherMode.IDRIVE_HOME
        binding.rbModeSplit.isChecked = mode == LauncherMode.SPLIT
        binding.rbModeSport.isChecked = mode == LauncherMode.SPORT
        binding.modeGroup.setOnCheckedChangeListener { _, checkedId ->
            settings.startMode = when (checkedId) {
                R.id.rbModeSplit -> Settings.MODE_SPLIT
                R.id.rbModeSport -> Settings.MODE_SPORT
                else -> Settings.MODE_IDRIVE_HOME
            }
        }
    }

    /**
     * v4.0 테마 — 완전블랙 / 완전블랙. Both paint the launcher `#000000`; the second one drops the
     * 1dp pane outline, so the whole screen is one flat black rectangle.
     */
    private fun setupTheme() {
        binding.rbThemeBlack.isChecked = settings.theme == Settings.THEME_BLACK
        binding.rbThemeBlackLine.isChecked = settings.theme == Settings.THEME_BLACK_LINE
        binding.themeGroup.setOnCheckedChangeListener { _, checkedId ->
            settings.theme =
                if (checkedId == R.id.rbThemeBlackLine) Settings.THEME_BLACK_LINE
                else Settings.THEME_BLACK
        }
    }

    private fun updateVideoName() {
        val uri = settings.introVideoUri
        if (uri == null) {
            binding.tvVideoName.text = if (settings.introBuiltin) {
                getString(R.string.intro_builtin)
            } else {
                getString(R.string.intro_video_none)
            }
        } else {
            val name = try {
                Uri.parse(uri).lastPathSegment ?: uri
            } catch (e: Exception) {
                uri
            }
            binding.tvVideoName.text = getString(R.string.intro_video_selected, name)
        }
    }

    /**
     * Copies the picked file into the app's own storage and makes it the boot logo (v4.2).
     *
     * The copy runs off the main thread because a chosen video can be tens of megabytes; the
     * settings are written back on the main thread once the file is there.
     */
    private fun importIntroMedia(uri: Uri) {
        toast("부팅 로고 파일을 복사하고 있습니다…")
        Thread {
            val file = BootMediaPicker.copyIn(this, uri, "boot-logo")
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (file == null) {
                    toast("선택한 파일을 읽을 수 없습니다. 다른 파일을 골라 주세요")
                    return@runOnUiThread
                }
                // v3.2: a picture is a valid intro too, so the MIME type is remembered next to the
                // URI and the launcher knows whether to decode an image or play a video.
                settings.introVideoUri = Uri.fromFile(file).toString()
                settings.introMediaType = BootMediaPicker.mediaTypeOf(file.name)
                settings.introBuiltin = false
                updateVideoName()
                toast(
                    if (isImageType(settings.introMediaType)) "인트로 사진으로 지정했습니다"
                    else "인트로 동영상으로 지정했습니다"
                )
            }
        }.start()
    }

    /** Short press of the pick button: the launcher's own folder browser (v4.3). */
    private fun openBootFileBrowser() {
        // v4.3: the folder browser needs whole-storage access to walk every folder. Without it the
        // list still opens, it just cannot read some of them.
        ensureStorageAccess { showBootFileBrowser() }
    }

    /** The launcher's own tree browser — the primary way to pick a boot video or picture. */
    private fun showBootFileBrowser() {
        BootFileBrowser(
            this,
            onPick = { uri -> importIntroMedia(uri) },
            onSystemPicker = { openSystemPicker() },
            onSearch = { showBuiltInMediaBrowser() }
        ).show()
    }

    /** The unit's own picker, kept as a secondary button in the browser dialog. */
    private fun openSystemPicker() {
        val opened = BootMediaPicker.launch { intent -> pickIntroMedia.launch(intent) }
        if (!opened) toast("이 기기에는 시스템 사진/동영상 선택기가 없습니다")
    }

    /**
     * v4.3: whole-storage access, so the tree browser can show every folder a file could be in.
     * The SystemUID build runs as `android.uid.system` and reads everything already, so it goes
     * straight on. Otherwise "모든 파일 접근" is offered, and declining still opens the browser.
     */
    private fun ensureStorageAccess(then: () -> Unit) {
        if (Privileges.isSystemUid()) {
            then()
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            if (Environment.isExternalStorageManager()) {
                then()
                return
            }
            AlertDialog.Builder(this)
                .setTitle("저장소 전체 접근")
                .setMessage(
                    "부팅 동영상은 어느 폴더에나 있을 수 있습니다.\n" +
                        "'모든 파일 접근'을 허용하면 기기의 모든 폴더를 볼 수 있고, " +
                        "허용하지 않으면 일부 폴더만 보입니다."
                )
                .setPositiveButton("권한 설정 열기") { _, _ -> openAllFilesSettings() }
                .setNeutralButton("그냥 둘러보기") { _, _ -> then() }
                .setNegativeButton("취소", null)
                .show()
            return
        }
        val permission = Manifest.permission.READ_EXTERNAL_STORAGE
        if (ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED) {
            then()
            return
        }
        pendingAfterPermission = then
        mediaPermission.launch(arrayOf(permission))
    }

    private fun openAllFilesSettings() {
        val intents = listOf(
            Intent(
                AndroidSettings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                Uri.parse("package:$packageName")
            ),
            Intent(AndroidSettings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
        )
        for (intent in intents) {
            try {
                waitingStorageReturn = true
                startActivity(intent)
                return
            } catch (e: Exception) {
                // Try the next form (an older firmware only has the global screen).
            }
        }
        waitingStorageReturn = false
        toast("저장소 권한 설정 화면을 열 수 없습니다")
    }

    /**
     * The fallback for a unit without a picker: every video and picture the launcher can reach,
     * from the gallery's MediaStore index and from Download / Movies / Pictures / DCIM, listed in
     * one dialog. The scan runs on a worker thread, so a large DCIM folder cannot freeze the
     * settings screen.
     */
    private fun showBuiltInMediaBrowser() {
        toast("미디어 파일을 찾고 있습니다…")
        Thread {
            val items = BootMediaPicker.scan(this)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (items.isEmpty()) {
                    showNoMediaHint()
                    return@runOnUiThread
                }
                val labels = items.map { it.label() }.toTypedArray()
                AlertDialog.Builder(this)
                    .setTitle(getString(R.string.intro_browser_title))
                    .setItems(labels) { _, which -> importIntroMedia(items[which].uri) }
                    .setNegativeButton(getString(R.string.intro_browser_cancel), null)
                    .show()
            }
        }.start()
    }

    /** Nothing found: says where to put the file, and offers to look again. */
    private fun showNoMediaHint() {
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.intro_browser_title))
            .setMessage(getString(R.string.intro_browser_empty))
            .setPositiveButton(getString(R.string.intro_browser_again)) { _, _ ->
                showBuiltInMediaBrowser()
            }
            .setNegativeButton(getString(R.string.intro_browser_cancel), null)
            .show()
    }

    // ---------------------------------------------------------------- engine

    private fun setupEngine() {
        binding.rbSystem.isChecked = settings.engine == Settings.ENGINE_SYSTEM
        binding.rbVirtual.isChecked = settings.engine == Settings.ENGINE_VIRTUAL
        binding.engineGroup.setOnCheckedChangeListener { _, checkedId ->
            settings.engine =
                if (checkedId == R.id.rbVirtual) Settings.ENGINE_VIRTUAL else Settings.ENGINE_SYSTEM
            updateEngineDescription()
        }
        binding.btnAccessibility.setOnClickListener {
            try {
                startActivity(Intent(AndroidSettings.ACTION_ACCESSIBILITY_SETTINGS))
            } catch (e: Exception) {
                toast("접근성 설정을 열 수 없습니다")
            }
        }
        binding.btnOverlay.setOnClickListener {
            try {
                startActivity(
                    Intent(
                        AndroidSettings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:$packageName")
                    )
                )
            } catch (e: Exception) {
                toast("오버레이 설정을 열 수 없습니다")
            }
        }
        binding.btnHelp.setOnClickListener { showHelp() }
        updateEngineDescription()
    }

    private fun showHelp() {
        val message = """
            1. 기본 런처: '기본 런처로 설정'에서 BMW MN-Launcher를 고릅니다.
               (부팅 시 자동 실행이 켜져 있으면 부팅 완료 후에도 스스로 뜹니다.)

            2. 분할 방식
               · 가상 디스플레이(권장): 런처 안에 두 앱을 직접 그립니다. 제목줄이 없고 비율·배율이 즉시 반영됩니다.
                 표준 APK는 Shizuku 권한으로, SystemUID APK는 플랫폼 권한으로 이 화면을 만듭니다.
                 표준 APK에서 Shizuku가 없으면 접근성 서비스, 그것도 없으면 자유창 안전 모드로 자동 실행됩니다.
               · 자유창 안전 모드: 자유 형식 창이 켜져 있어야 2:8 같은 비율이 적용됩니다.
                 설정 > 개발자 옵션 > '자유 형식 창'을 켜고, 접근성 서비스를 함께 켜 주세요.

            3. 화면 사용법
               · 가운데 얇은 선을 좌우로 끌면 5:5 ~ 2:8로 조절됩니다. 선을 톡 누르면 비율 메뉴.
               · 각 창 아래 하단 가장자리에 비치는 가는 회색 바를 짧게 누르면 앱 변경·전체화면·앱 빼기·화면 배율 메뉴가 열립니다.
                 바는 몇 초 뒤 흐려지며, 앱 화면을 가리지 않도록 투명 오버레이로 그려집니다.
               · 바를 위로 쓰다듬거나 길게 눌러도 같은 메뉴가 열립니다.
               · 독의 + 는 지금 두 앱과 비율을 프리셋으로 저장합니다.
               · 독의 ‹ 를 누르면 독이 숨고, 화면 왼쪽 가장자리의 얇은 선을 누르면 다시 나옵니다.

            4. 시작 화면
               · 부팅 로고는 직접 고른 동영상·사진만 표시합니다. 지정하지 않으면 로고 없이 바로 시작합니다.
                 (설정 > 시작 및 복원 > 부팅 동영상·사진 선택)

            5. 상태 유지
               · '마지막 분할 상태 기억'이 켜져 있으면 재부팅 후에도 마지막 앱·비율·배율로 시작합니다.
               · 모든 설정은 즉시 저장되어 시동이 꺼져도 사라지지 않습니다.
        """.trimIndent()
        AlertDialog.Builder(this, R.style.Theme_BmwLauncher_Dialog)
            .setTitle("설정 안내")
            .setMessage(message)
            .setPositiveButton("확인", null)
            .show()
    }

    private fun updateEngineDescription() {
        val base = if (settings.engine == Settings.ENGINE_VIRTUAL) {
            getString(R.string.engine_virtual_desc)
        } else {
            getString(R.string.engine_system_desc)
        }
        val accessibility = if (LauncherAccessibilityService.isEnabled(this)) {
            "접근성 서비스: 켜짐"
        } else {
            "접근성 서비스: 꺼짐"
        }
        // v4.0: which privileged route this installation can take (SystemUID APK vs. Shizuku).
        val system = if (Privileges.canCreateTrustedDisplay(this)) {
            "시스템 권한: 사용 가능 (SystemUID · 카카런처와 같은 직접 방식)"
        } else {
            "시스템 권한: 없음 (표준 APK · Shizuku 필요)"
        }
        binding.engineDesc.text = "$base\n$system\n$accessibility"
        updateShizukuLabel()
    }

    // --------------------------------------------------------------- shizuku

    /**
     * v3.4: the virtual-display engine needs a way to carry touch into its displays. This row
     * states which of the two helpers is available and asks Shizuku for access in one tap.
     */
    private fun setupShizuku() {
        binding.btnShizuku.setOnClickListener {
            when (ShizukuBridge.state) {
                ShizukuBridge.State.READY -> toast(getString(R.string.shizuku_ready))
                ShizukuBridge.State.CONNECTING -> toast(getString(R.string.shizuku_connecting))
                ShizukuBridge.State.PERMISSION -> {
                    if (!ShizukuBridge.requestPermission(REQUEST_SHIZUKU)) {
                        showShizukuHelp()
                    }
                }

                ShizukuBridge.State.NOT_RUNNING -> showShizukuHelp()
            }
        }
        updateShizukuLabel()
    }

    private fun updateShizukuLabel() {
        if (!::binding.isInitialized) return
        val state = ShizukuBridge.state
        binding.tvShizukuStatus.text = when (state) {
            ShizukuBridge.State.READY -> getString(R.string.shizuku_ready)
            ShizukuBridge.State.CONNECTING -> getString(R.string.shizuku_connecting)
            ShizukuBridge.State.PERMISSION -> getString(R.string.shizuku_permission)
            ShizukuBridge.State.NOT_RUNNING -> getString(R.string.shizuku_not_running)
        }
        binding.btnShizuku.text = if (state == ShizukuBridge.State.PERMISSION) {
            getString(R.string.shizuku_grant)
        } else {
            getString(R.string.perm_shizuku)
        }
    }

    private fun showShizukuHelp() {
        AlertDialog.Builder(this, R.style.Theme_BmwLauncher_Dialog)
            .setTitle(R.string.shizuku_help)
            .setMessage(R.string.shizuku_help_body)
            .setPositiveButton(R.string.close, null)
            .show()
    }

    // ----------------------------------------------------------------- ratio

    private fun setupRatio() {
        binding.ratioSeek.max = 60
        binding.ratioSeek.progress = settings.ratio - 20
        binding.ratioValue.text = ratioLabel(settings.ratio)
        binding.ratioSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val ratio = progress + 20
                binding.ratioValue.text = ratioLabel(ratio)
                if (fromUser) settings.ratio = ratio
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {
                // no-op
            }

            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                // no-op
            }
        })
    }

    private fun ratioLabel(ratio: Int): String = "$ratio : ${100 - ratio}"

    // ------------------------------------------------------------------- dpi

    private fun setupDpi() {
        val maxProgress = (Settings.MAX_DPI - Settings.MIN_DPI) / 10
        binding.leftDpiSeek.max = maxProgress
        binding.rightDpiSeek.max = maxProgress
        binding.leftDpiSeek.progress = (settings.leftDpi - Settings.MIN_DPI) / 10
        binding.rightDpiSeek.progress = (settings.rightDpi - Settings.MIN_DPI) / 10
        binding.leftDpiValue.text = dpiLabel(settings.leftDpi)
        binding.rightDpiValue.text = dpiLabel(settings.rightDpi)

        binding.leftDpiSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val dpi = Settings.MIN_DPI + progress * 10
                binding.leftDpiValue.text = dpiLabel(dpi)
                if (fromUser) settings.leftDpi = dpi
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {
                // no-op
            }

            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                // no-op
            }
        })

        binding.rightDpiSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(
                seekBar: SeekBar?,
                progress: Int,
                fromUser: Boolean
            ) {
                val dpi = Settings.MIN_DPI + progress * 10
                binding.rightDpiValue.text = dpiLabel(dpi)
                if (fromUser) settings.rightDpi = dpi
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {
                // no-op
            }

            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                // no-op
            }
        })
    }

    private fun dpiLabel(dpi: Int): String =
        getString(R.string.dpi_value_percent, dpi, (dpi * 100) / 160)

    // --------------------------------------------------------- launcher scale

    private fun setupLauncherScale() {
        val step = Settings.UI_SCALE_STEP
        binding.launcherScaleSeek.max = (Settings.MAX_UI_SCALE - Settings.MIN_UI_SCALE) / step
        binding.launcherScaleSeek.progress = (settings.uiScale - Settings.MIN_UI_SCALE) / step
        binding.launcherScaleValue.text = getString(R.string.launcher_scale_value, settings.uiScale)
        binding.launcherScaleHint.text = getString(R.string.launcher_scale_hint)
        binding.launcherScaleSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val percent = Settings.MIN_UI_SCALE + progress * step
                binding.launcherScaleValue.text = getString(R.string.launcher_scale_value, percent)
                if (fromUser) settings.uiScale = percent
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {
                // no-op
            }

            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                // Rebuild this screen so the new size is visible immediately.
                if (settings.uiScale != appliedScale) {
                    appliedScale = settings.uiScale
                    recreate()
                }
            }
        })
    }

    // ----------------------------------------------------------------- music

    private fun setupMusic() {
        updateMusicLabel()
        binding.switchAutoPlay.isChecked = settings.autoPlayMusic
        binding.switchAutoPlay.setOnCheckedChangeListener { _, checked ->
            settings.autoPlayMusic = checked
            updateAutoPlayControlsEnabled()
        }
        // v4.19: no delay slider any more — the player is watched until it is ready, so there is
        // no second for the user to pick (see LauncherActivity.scheduleAutoPlay).
        binding.switchAutoPlayNetwork.isChecked = settings.autoPlayWaitNetwork
        binding.switchAutoPlayNetwork.setOnCheckedChangeListener { _, checked ->
            settings.autoPlayWaitNetwork = checked
        }
        updateAutoPlayControlsEnabled()
        binding.btnPickMusic.setOnClickListener {
            AppPickerDialog.show(this, getString(R.string.music_pick), repo.apps) { pkg ->
                settings.musicPackage = pkg
                updateMusicLabel()
            }
        }
        binding.btnClearMusic.setOnClickListener {
            settings.musicPackage = null
            updateMusicLabel()
        }
    }

    // ------------------------------------------------------------------ navi app

    /**
     * v5.27 (2026-12-08) — which app the home screen's map rectangle runs.
     *
     * The user's *"참 네비게이션 앱은 선택할수있도록 해야해"*. The list is the installed navigation
     * apps (Naver Map, T map, Kakao Navi and the like) when it finds any, and every launchable app
     * otherwise, so a unit whose navi app is not on the list can still pick it. Clearing the choice
     * goes back to Naver Map, the app every earlier version ran there.
     */
    private fun setupNavi() {
        updateNaviLabel()
        binding.btnPickNavi.setOnClickListener {
            val navi = repo.apps.filter { isNaviApp(it.packageName, it.label) }
            AppPickerDialog.show(
                this,
                getString(R.string.navi_pick),
                if (navi.isEmpty()) repo.apps else navi
            ) { pkg ->
                settings.naviPackage = pkg
                updateNaviLabel()
            }
        }
        binding.btnClearNavi.setOnClickListener {
            settings.naviPackage = null
            updateNaviLabel()
        }
    }

    private fun updateNaviLabel() {
        val pkg = settings.naviPackage ?: HomeMapDisplay.DEFAULT_PACKAGE
        binding.tvNaviApp.text = getString(R.string.navi_selected, repo.labelOf(pkg))
    }

    /** A navigation app by package or name; the list falls back to every app when none matches. */
    private fun isNaviApp(packageName: String, label: String): Boolean {
        val key = (packageName + " " + label).lowercase()
        return NAVI_WORDS.any { key.contains(it) }
    }

    private fun updateMusicLabel() {
        val pkg = settings.musicPackage
        binding.tvMusicApp.text = if (pkg == null) {
            getString(R.string.music_none)
        } else {
            getString(R.string.music_selected, repo.labelOf(pkg))
        }
    }

    /**
     * v4.19: the delay slider is gone with the PLAY key (see LauncherActivity.scheduleAutoPlay);
     * the network switch still only matters while auto play is on, and is greyed out otherwise.
     */
    private fun updateAutoPlayControlsEnabled() {
        val enabled = settings.autoPlayMusic
        binding.tvAutoPlayModeNote.isEnabled = enabled
        binding.switchAutoPlayNetwork.isEnabled = enabled
    }

    // --------------------------------------------------------------- presets

    // ------------------------------------------------------------ AI (v5.29)

    /**
     * v5.29 (2026-12-08) — the "비엠아" section: the key, the one test button, the microphone, and
     * the wake word that this build does not have yet.
     *
     * The key field is never filled with a key: it starts empty, a typed value is saved with its own
     * button and the field is cleared again, and the line above shows [AiKey.status] (a mask) — so a
     * screenshot of this screen cannot leak the secret, which is exactly how the driver reports a
     * problem in the car.
     */
    private fun setupAi() {
        updateAiUi(null)
        binding.etAiKey.setText("")
        // v5.35 — the master switch is the block's first control and everything else follows it.
        setupAiMaster()
        setupAiVoice()
        setupAiWake()

        binding.btnAiKeySave.setOnClickListener {
            val typed = binding.etAiKey.text?.toString()?.trim().orEmpty()
            if (typed.isEmpty()) {
                AiSecrets.clear(this)
                toast(getString(R.string.ai_key_cleared))
            } else {
                AiSecrets.save(this, typed)
                toast(getString(R.string.ai_key_saved))
            }
            binding.etAiKey.setText("")
            updateAiUi(null)
        }

        binding.btnAiTest.setOnClickListener {
            val typed = binding.etAiKey.text?.toString()?.trim().orEmpty()
            binding.btnAiTest.isEnabled = false
            updateAiUi(getString(R.string.ai_testing))
            AiDiagnostics.run(this, typed.ifBlank { null }) { report ->
                if (isFinishing) return@run
                binding.btnAiTest.isEnabled = true
                binding.etAiKey.setText("")
                updateAiUi(report)
            }
        }

        binding.btnAiMic.setOnClickListener {
            if (micGranted()) {
                updateAiUi(getString(R.string.ai_mic_granted))
            } else {
                runCatching { micPermission.launch(Manifest.permission.RECORD_AUDIO) }
            }
        }

        setupAiKey()
    }

    // ------------------------------------------------ AI 목소리 (v5.34)

    /**
     * v5.34 (2026-12-10) — the four voices, one tap each.
     *
     * *"목소리가 너무 저 톤이라 밝은 목소리로 바꿔줘"* — and the driver asked to choose it *in the
     * car*, so the choice is saved the moment it is tapped and the test button below speaks in it
     * right away. The strings are [AiVoice]'s own words (`Zephyr · 밝고 경쾌`), so the label and the
     * name Google receives cannot drift apart.
     */
    private fun setupAiVoice() {
        binding.voiceGroup.check(
            when (AiVoice.of(settings.aiVoice)) {
                AiVoice.ZEPHYR -> R.id.rbVoiceZephyr
                AiVoice.LEDA -> R.id.rbVoiceLeda
                AiVoice.AOEDE -> R.id.rbVoiceAoede
                AiVoice.KORE -> R.id.rbVoiceKore
            }
        )
        binding.voiceGroup.setOnCheckedChangeListener { _, checkedId ->
            val picked = when (checkedId) {
                R.id.rbVoiceZephyr -> AiVoice.ZEPHYR
                R.id.rbVoiceLeda -> AiVoice.LEDA
                R.id.rbVoiceAoede -> AiVoice.AOEDE
                R.id.rbVoiceKore -> AiVoice.KORE
                else -> null
            } ?: return@setOnCheckedChangeListener
            if (picked.code == settings.aiVoice) return@setOnCheckedChangeListener
            settings.aiVoice = picked.code
            toast(getString(R.string.ai_voice_saved, picked.label()))
            ObdLog.add("AI 목소리 — ${picked.label()} 선택")
        }
    }

    // ------------------------------------------------ AI 마스터 스위치 (v5.35)

    /**
     * v5.35 (2026-12-10) — *"설정에서 AI를 껐다 켰다 할 수 있는 기능도 넣어야 될 것 같아"*.
     *
     * One switch at the top of the AI block. It is saved the moment it is tapped, and the line under
     * it says exactly what is now off (the orb, the card, the assigned key, the call word) so the
     * driver can tell the difference between "the assistant is off" and "the assistant is broken" —
     * the two look identical from the driver's seat otherwise. The call-word switch below is greyed
     * out while the master is off, because listening for a call word for an assistant that cannot
     * answer is only a microphone left open in the cabin.
     */
    private fun setupAiMaster() {
        binding.switchAiMaster.isChecked = settings.aiEnabled
        applyAiMasterUi()
        binding.switchAiMaster.setOnCheckedChangeListener { _, checked ->
            settings.aiEnabled = checked
            applyAiMasterUi()
            toast(getString(if (checked) R.string.ai_master_on else R.string.ai_master_off))
            ObdLog.add("AI 마스터 — ${if (checked) "켬" else "끔"}")
        }
    }

    /** Paints the master switch's own line and what it disables. */
    private fun applyAiMasterUi() {
        val on = settings.aiEnabled
        binding.tvAiMasterStatus.text =
            getString(if (on) R.string.ai_master_status_on else R.string.ai_master_status_off)
        // The call-word switch is the one control whose whole job is to open a microphone.
        binding.switchAiWake.isEnabled = on
        binding.switchAiWake.alpha = if (on) 1f else 0.4f
        binding.tvAiWakeStatus.alpha = if (on) 1f else 0.4f
        binding.tvAiWakeStatus.text = wakeStatusLine()
    }

    /**
     * v5.34 (2026-12-10) — *"이번에 호출어 기능도 넣어줘"*: the switch, and the truth about it.
     *
     * The line under the switch says which of three states this unit is in — no recognition service
     * at all, no microphone permission, or listening — because a wake word that silently does
     * nothing is the one outcome the driver cannot diagnose from the driver's seat.
     */
    private fun setupAiWake() {
        binding.switchAiWake.isChecked = settings.aiWake
        binding.tvAiWakeStatus.text = wakeStatusLine()
        binding.switchAiWake.setOnCheckedChangeListener { _, checked ->
            settings.aiWake = checked
            binding.tvAiWakeStatus.text = wakeStatusLine()
            toast(getString(if (checked) R.string.ai_wake_on else R.string.ai_wake_off))
            ObdLog.add("호출어 상시 듣기 — ${if (checked) "켬" else "끔"}")
        }
    }

    /** What the call-word switch can honestly promise on this unit, right now. */
    private fun wakeStatusLine(): String {
        // v5.35 — with the assistant off there is no listening to describe at all.
        if (!settings.aiEnabled) {
            return "AI가 꺼져 있어 호출어도 멈춰 있어 — 위의 AI 스위치를 먼저 켜 줘"
        }
        val engine = runCatching { SpeechRecognizer.isRecognitionAvailable(this) }.getOrDefault(false)
        val mic = micGranted()
        return when {
            !engine -> getString(R.string.ai_wake_no_engine)
            !mic -> "마이크 권한이 없어 호출어를 못 들어 — 위의 마이크 버튼으로 허용해 줘"
            settings.aiWake -> "켜짐 — 런처 화면에서 \"비엠아\"를 기다려. 대화가 시작되면 마이크를 놓아 줘"
            else -> "꺼짐 — 스위치를 켜면 런처 화면에서 \"비엠아\"를 들어"
        }
    }

    // --------------------------------------------------- AI 호출 키 (v5.32)

    /**
     * v5.32 (2026-12-09) — the button that calls "비엠아".
     *
     * Nothing here guesses which keys the unit has: the driver presses the one he wants and that
     * `keyCode` is saved ([Settings.aiKeyCode]). `BACK` cancels the capture, and the keys that
     * already have a job (volume, power, home, menu, the call keys — [AiHotkey.isReserved]) are
     * refused with a sentence instead of being taken away from the unit.
     */
    private var capturingAiKey = false

    private fun setupAiKey() {
        refreshAiKeyLine()
        binding.btnAiKeyAssign.setOnClickListener { beginAiKeyCapture() }
        binding.btnAiKeyClear.setOnClickListener {
            endAiKeyCapture()
            settings.clearAiKey()
            refreshAiKeyLine()
            toast(getString(R.string.ai_key_hotkey_cleared))
            ObdLog.add("AI 호출 키 — 해제")
        }
        binding.btnAiKeyAccessibility.setOnClickListener {
            val opened = runCatching {
                startActivity(Intent(AndroidSettings.ACTION_ACCESSIBILITY_SETTINGS))
                true
            }.getOrDefault(false)
            if (!opened) toast(getString(R.string.ai_key_accessibility_failed))
        }
    }

    private fun refreshAiKeyLine() {
        if (!::binding.isInitialized) return
        binding.tvAiKeyAssigned.text =
            getString(R.string.ai_key_assigned, AiHotkey.label(settings.aiKeyCode))
    }

    private fun beginAiKeyCapture() {
        capturingAiKey = true
        AiHotkey.capturing = true
        binding.tvAiKeyCapture.visibility = View.VISIBLE
        binding.tvAiKeyCapture.text = getString(R.string.ai_key_capture_wait)
        ObdLog.add("AI 호출 키 — 입력 대기")
    }

    private fun endAiKeyCapture() {
        capturingAiKey = false
        AiHotkey.capturing = false
        if (::binding.isInitialized) binding.tvAiKeyCapture.visibility = View.GONE
    }

    /**
     * A press while the capture is open is the assignment: the activity sees the key before any of
     * its views do, so a button the unit sends to this window (`OK`, `MEDIA_NEXT`, a remote's own
     * code) is captured even when nothing on the screen would focus it.
     */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (!capturingAiKey) return super.dispatchKeyEvent(event)
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            if (event.keyCode == AiHotkey.CANCEL) {
                endAiKeyCapture()
                toast(getString(R.string.ai_key_capture_cancelled))
                return true
            }
            if (!AiHotkey.isAssignable(event.keyCode)) {
                binding.tvAiKeyCapture.text =
                    getString(R.string.ai_key_reserved, AiHotkey.label(event.keyCode))
                return true
            }
            settings.aiKeyCode = event.keyCode
            endAiKeyCapture()
            refreshAiKeyLine()
            toast(getString(R.string.ai_key_hotkey_saved, AiHotkey.label(event.keyCode)))
            ObdLog.add("AI 호출 키 — ${AiHotkey.label(event.keyCode)} 지정")
            return true
        }
        // Down-repeats and key-ups belong to the capture too, so they do not leak to the screen.
        return true
    }

    private fun micGranted(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    /** Repaints the key line (and, when given, the last test report). */
    private fun updateAiUi(message: String?) {
        if (!::binding.isInitialized) return
        try {
            val mic = getString(if (micGranted()) R.string.ai_mic_granted else R.string.ai_mic_needed)
            binding.tvAiKeyStatus.text = AiKey.status(this) + " · " + mic
            if (::binding.isInitialized) binding.tvAiWakeStatus.text = wakeStatusLine()
            if (message != null) binding.tvAiResult.text = message
        } catch (t: Throwable) {
            ObdLog.add("AI 설정 화면 갱신 실패 (${t.javaClass.simpleName})")
        }
    }

    private fun setupPresets() {
        binding.btnImportDefaults.setOnClickListener {
            var added = 0
            for ((leftKey, rightKey, name) in Settings.BMW_PRESETS) {
                val left = repo.resolveKey(leftKey)?.packageName
                val right = repo.resolveKey(rightKey)?.packageName
                if (left == null && right == null) continue
                if (settings.addPreset(Preset(name, left, right, 50))) added++
            }
            refreshPresetRows()
            toast(
                if (added == 0) getString(R.string.presets_exist)
                else getString(R.string.imported, added)
            )
        }
        refreshPresetRows()
    }

    private fun refreshPresetRows() {
        binding.presetList.removeAllViews()
        presetRows.clear()
        val presets = settings.presets()
        if (presets.isEmpty()) {
            val empty = TextView(this).apply {
                text = getString(R.string.empty_presets)
                setTextColor(0xFF6E6E6E.toInt())
                textSize = 11f
                setPadding(0, dp(6), 0, dp(6))
            }
            binding.presetList.addView(empty)
            return
        }
        presets.forEachIndexed { index, preset ->
            val row = ItemPresetEditBinding.inflate(layoutInflater, binding.presetList, false)
            row.presetName.text = preset.name.ifBlank { getString(R.string.preset_name_default, index + 1) }
            row.leftButton.text = "◀ " + labelOf(preset.left)
            row.rightButton.text = labelOf(preset.right) + " ▶"
            row.ratioText.text = "${preset.ratio}:${100 - preset.ratio}"
            row.leftButton.setOnClickListener { pickPresetApp(index, true) }
            row.rightButton.setOnClickListener { pickPresetApp(index, false) }
            row.root.setOnLongClickListener {
                showPresetMenu(index)
                true
            }
            binding.presetList.addView(row.root)
            presetRows.add(row)
        }
    }

    private fun labelOf(pkg: String?): String =
        if (pkg == null) getString(R.string.app_add) else repo.labelOf(pkg)

    private fun pickPresetApp(index: Int, left: Boolean) {
        AppPickerDialog.show(
            this,
            getString(if (left) R.string.preset_menu_left else R.string.preset_menu_right),
            repo.apps
        ) { pkg ->
            settings.updatePreset(index) {
                if (left) it.copy(left = pkg) else it.copy(right = pkg)
            }
            refreshPresetRows()
        }
    }

    private fun showPresetMenu(index: Int) {
        val preset = settings.presets().getOrNull(index) ?: return
        val items = arrayOf(
            getString(R.string.preset_menu_rename),
            getString(R.string.preset_menu_left),
            getString(R.string.preset_menu_right),
            getString(R.string.preset_menu_up),
            getString(R.string.preset_menu_down),
            getString(R.string.preset_menu_delete)
        )
        AlertDialog.Builder(this, R.style.Theme_BmwLauncher_Dialog)
            .setTitle(preset.name.ifBlank { getString(R.string.preset_name_default, index + 1) })
            .setItems(items) { _, which ->
                when (which) {
                    0 -> renamePreset(index)
                    1 -> pickPresetApp(index, true)
                    2 -> pickPresetApp(index, false)
                    3 -> {
                        settings.movePreset(index, index - 1)
                        refreshPresetRows()
                    }

                    4 -> {
                        settings.movePreset(index, index + 1)
                        refreshPresetRows()
                    }

                    else -> {
                        settings.removePreset(index)
                        refreshPresetRows()
                        toast(getString(R.string.preset_deleted))
                    }
                }
            }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    private fun renamePreset(index: Int) {
        val preset = settings.presets().getOrNull(index) ?: return
        val input = EditText(this).apply {
            setText(preset.name)
            setSelection(text.length)
            setTextColor(0xFFEDEDED.toInt())
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        val container = LinearLayout(this).apply {
            setPadding(dp(12), dp(4), dp(12), 0)
            addView(input, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }
        AlertDialog.Builder(this, R.style.Theme_BmwLauncher_Dialog)
            .setTitle(R.string.preset_rename_title)
            .setView(container)
            .setPositiveButton(R.string.done) { _, _ ->
                val name = input.text.toString().trim()
                settings.updatePreset(index) { it.copy(name = name) }
                refreshPresetRows()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    // ------------------------------------------------------------------ dock

    private fun setupDock() {
        binding.rbDockLeft.isChecked = settings.dockAtLeft
        binding.rbDockRight.isChecked = !settings.dockAtLeft
        binding.dockGroup.setOnCheckedChangeListener { _, checkedId ->
            settings.dockAtLeft = checkedId != R.id.rbDockRight
        }
        binding.switchAutoHide.isChecked = settings.dockAutoHide
        binding.switchAutoHide.setOnCheckedChangeListener { _, checked ->
            settings.dockAutoHide = checked
        }
    }

    // --------------------------------------------------------------- OBD (v4.20)

    /**
     * The vLinker section: two switches, the four test buttons and the live log.
     *
     * The buttons go through [withObdPermissions] so an ordinary installation asks for
     * BLUETOOTH_SCAN/CONNECT (or the pre-31 location permission) before touching the adapter; the
     * SystemUID build holds them already and the callback runs at once.
     */
    private fun setupObd() {
        val manager = ObdManager.get(this)

        binding.switchObd.isChecked = settings.obdEnabled
        binding.switchObd.setOnCheckedChangeListener { _, checked ->
            settings.obdEnabled = checked
            if (checked) {
                ObdManager.get(this).requestAuto()
            } else {
                ObdManager.get(this).disconnect()
                ObdManager.get(this).stop()
            }
            updateObdUi(ObdManager.get(this).statusNow())
        }

        binding.switchObdHud.isChecked = settings.obdHud
        binding.switchObdHud.setOnCheckedChangeListener { _, checked ->
            settings.obdHud = checked
        }

        binding.btnObdConnect.setOnClickListener {
            withObdPermissions {
                manager.requestAuto()
                toast("vLinker를 BLE → Classic 순서로 찾습니다")
            }
        }
        binding.btnObdBle.setOnClickListener {
            withObdPermissions {
                manager.requestBle()
                toast("BLE로 vLinker에 연결합니다")
            }
        }
        binding.btnObdPair.setOnClickListener {
            withObdPermissions {
                manager.requestClassic()
                toast("PIN $PAIRING_PIN 로 페어링을 시도합니다")
            }
        }
        binding.btnObdDisconnect.setOnClickListener {
            manager.disconnect()
            toast("OBD 연결을 해제했습니다")
        }

        // v5.4: the DID scan. A second press stops a scan that is still running, so a scan that
        // started by mistake (or a car that keeps answering nothing) is not a minute of waiting.
        binding.btnObdScan.setOnClickListener {
            withObdPermissions {
                if (manager.isDidScanning) {
                    manager.cancelDidScan()
                    toast("DID 스캔을 중지합니다")
                } else {
                    manager.requestDidScan()
                    toast("DID 스캔 시작 · 응답이 온 DID만 로그에 남깁니다")
                }
            }
        }

        // v5.13: the quick dump. Unlike the scan it asks only the 50 DIDs the car is known to
        // answer and prints their current bytes, so a second press stops it the same way.
        binding.btnObdDump.setOnClickListener {
            withObdPermissions {
                if (manager.isDidDumping) {
                    manager.cancelDidDump()
                    toast("DID 값 읽기를 중지합니다")
                } else {
                    manager.requestDidDump()
                    toast("응답 DID 값 읽기 시작 · 현재 값을 고정 박스에 남깁니다")
                }
            }
        }

        // v5.16: the precise dump — the engine oil temperature and the gear, asked on every route
        // this car might answer them on (015C, the gearbox's 41xx/43xx/46xx blocks, BMW's 6F1).
        // Like the other two it runs on the OBD thread and a second press stops it.
        binding.btnObdPrecise.setOnClickListener {
            withObdPermissions {
                if (manager.isPreciseDumping) {
                    manager.cancelPreciseDump()
                    toast("정밀 덤프를 중지합니다")
                } else {
                    manager.requestPreciseDump()
                    toast("정밀 덤프 시작 · 오일·기어 후보를 한 번에 읽습니다 (10~15초)")
                }
            }
        }

        updateObdUi(manager.statusNow())
        lastLogText = ObdLog.snapshot().takeLast(LOG_LINES).joinToString("\n")
        binding.tvObdLog.text = lastLogText
        binding.tvDidScanResult.text = didScanResultText()

        // v5.11: the log window opens at its bottom. The text was laid out at build time, so the
        // scroll is posted — by then the box has a height and the last line is reachable.
        binding.obdLogScroll.post { binding.obdLogScroll.fullScroll(View.FOCUS_DOWN) }

        // v5.11 (2026-12-05): the user's *"로그 창을 위로 못 올린다 / 안 내려간다"*. This screen is
        // one ScrollView, and the log box is another one inside it: every drag inside the box was
        // claimed by the outer scroll, so the inner one never moved. While the finger is in the
        // box the outer scroll is told not to intercept, and the release gives it back.
        binding.obdLogScroll.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE ->
                    view.parent?.requestDisallowInterceptTouchEvent(true)

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                    view.parent?.requestDisallowInterceptTouchEvent(false)
            }
            false
        }

        // v5.8: the log box decides for itself whether to keep following new lines. The child's
        // bottom is the whole text's height, so "at the bottom" is scrollY + height reaching it
        // (with a few px of slack for the box's padding).
        binding.obdLogScroll.setOnScrollChangeListener { view, _, _, _, _ ->
            val child = (view as? ScrollView)?.getChildAt(0) ?: return@setOnScrollChangeListener
            logPinned = view.scrollY + view.height >= child.bottom - LOG_BOTTOM_SLACK_PX
        }
    }

    /**
     * v5.19 — the unit's own MCU/CAN probe. It shares no code with the OBD buttons: no adapter is
     * opened, no Bluetooth permission is asked for, and it runs on its own `MN-MCU` thread. The
     * result is pinned at the very top of the fixed box, because it is the newest press and the one
     * the user photographs right after.
     */
    private fun setupMcuProbe() {
        binding.btnMcuProbe.setOnClickListener {
            if (McuProbe.isRunning) {
                McuProbe.cancel()
                toast("올인원 MCU 탐지를 중지합니다")
            } else {
                McuProbe.start(this)
                toast("올인원 MCU 탐지 시작 · 12~30초 뒤 고정 박스에 남깁니다")
            }
            binding.tvDidScanResult.text = didScanResultText()
        }
    }

    private fun updateObdUi(status: ObdStatus) {
        if (!::binding.isInitialized) return
        lastObdStatus = status
        val name = settings.obdAdapterName
        val address = settings.obdAddress
        binding.tvObdAdapter.text = if (name == null && address == null) {
            "어댑터: 아직 없음 (아래 버튼으로 찾아 주세요)"
        } else {
            "어댑터: ${name ?: "이름 없음"} (${address ?: "-"}) · 경로 ${settings.obdTransport ?: "-"}"
        }
        val lines = ArrayList<String>()
        lines.add("상태: ${status.phaseLabel}")
        status.transport?.let { lines.add("연결: $it · ${status.adapterName ?: "-"}") }
        status.voltage?.let { lines.add("배터리: %.1fV".format(it)) }
        status.coolant?.let { lines.add("냉각수: ${it}°C") }
        status.rpm?.let { lines.add("RPM: $it") }
        status.speed?.let { lines.add("차속: ${it} km/h") }
        status.intakeKpa?.let { lines.add("흡기압: ${it} kPa") }
        status.oil?.let { lines.add("엔진오일: ${it}°C") }
        status.atf?.let { lines.add("미션오일: ${it}°C") }
        status.boostBar?.let { lines.add("부스트: %.1f bar".format(it)) }
        status.fuelPct?.let { lines.add("연료: ${it}%") }
        status.econKmL?.let { lines.add("연비: %.1f km/L".format(it)) }
        status.gear?.let { lines.add("기어: ${it} (${status.gearSource ?: "-"})") }
        status.dpfGrams?.let { lines.add("DPF: ${it} g" + if (status.dpfRegen) " · 재생 중" else "") }
        status.torqueNm?.let { lines.add("토크: ${it} Nm") }
        if (status.message.isNotBlank()) lines.add(status.message)
        // v5.24: the 올인원's own four values, always on one line — the answer the car's drive
        // will be judged by when the vLinker has nothing to say.
        lines.add(McuLiveClient.state.statusLine())
        binding.tvObdStatus.text = lines.joinToString("\n")
        hud?.setReading(
            if (settings.obdHud) lastObdStatus.toHudReading().withMcu(McuLiveClient.state)
            else HudReading()
        )
    }

    /**
     * Asks for what the platform requires for a scan on this release, then runs [then].
     * A refused prompt still runs it — the engine reports the refusal in the log instead of
     * silently doing nothing.
     */
    private fun withObdPermissions(then: () -> Unit) {
        val needed = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        val missing = needed.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) {
            then()
            return
        }
        pendingObdAction = then
        obdPermission.launch(missing.toTypedArray())
    }

    // ------------------------------------------------------------ permissions

    private fun setupPermissions() {
        binding.btnHome.setOnClickListener {
            try {
                startActivity(Intent(AndroidSettings.ACTION_HOME_SETTINGS))
            } catch (e: Exception) {
                toast("홈 설정을 열 수 없습니다")
            }
        }
        binding.btnHidden.setOnClickListener { showHiddenApps() }
    }

    private fun showHiddenApps() {
        val hidden = settings.hiddenPackages.toList()
        if (hidden.isEmpty()) {
            toast("숨긴 앱이 없습니다")
            return
        }
        val labels = hidden.map { repo.labelOf(it) }.toTypedArray()
        AlertDialog.Builder(this, R.style.Theme_BmwLauncher_Dialog)
            .setTitle("숨긴 앱 (누르면 복원)")
            .setItems(labels) { _, which ->
                settings.removeHidden(hidden[which])
                toast(getString(R.string.hidden_restored))
            }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    private companion object {
        /** v5.26: this screen's own logcat tag. */
        const val TAG = "MNSettings"

        /** Request code of Shizuku's permission dialog. */
        const val REQUEST_SHIZUKU = 4201

        /** Lines of OBD log kept on screen (the ring itself holds 120, so this shows all of it). */
        const val LOG_LINES = 160
        const val LOG_TICK_MS = 1_000L

        /** Pixels of slack when asking whether the log box still sits at its bottom (v5.8). */
        const val LOG_BOTTOM_SLACK_PX = 24

        /** The code printed on the vLinker BM+ start guide. */
        const val PAIRING_PIN = ObdManager.PAIRING_PIN

        /** v5.27: the words a navigation app carries in its package or name (see [isNaviApp]). */
        val NAVI_WORDS = listOf(
            "nmap", "tmap", "kakaonavi", "kakaomap", "navi", "navigation",
            "내비", "티맵", "카카오내비", "맵피", "아틀란", "map"
        )
    }
}
