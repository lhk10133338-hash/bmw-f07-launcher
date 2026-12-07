package com.hyteck.bmwf07launcher.mcu

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.hyteck.bmwf07launcher.obd.ObdLog
import java.io.File
import java.io.RandomAccessFile
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

/**
 * v5.20 (2026-12-07) — the `올인원 MCU 탐지` press: what the unit's own MCU/CAN software exposes.
 *
 * ## Why this exists
 *
 * The user's head unit is a **Topway** board (`com.ts.MainUI`, `G6BMW.230707(W)`,
 * `YX-BMW-GD-2(TS:176,0)`), not the KSW one the earlier notes assumed. Its own BMW CAN software sits
 * at `com.ts.can.bmw.zmyt.CanBm…`, and the MCU already carries the car's CAN frames: speed and rpm
 * reach this launcher through the OBD adapter, but the gear, fuel, doors, outside temperature, TPMS
 * and the iDrive buttons come over that MCU link instead. Whether they can be read from the unit is
 * not something the OBD port can answer; it depends on what the vendor's own processes publish
 * inside the unit. So this probe **looks, and only looks**:
 *
 *  1. the system's binder services whose names look like the unit's (`ts`, `can`, `mcu`, `bmw`,
 *     `forfan`, `syu`, `wits`, …) and their `interfaceDescriptor`;
 *  2. the installed packages with those names, and the services, providers (with authority) and
 *     receivers they declare — plus the broadcast actions each receiver really answers, which the
 *     platform answers through `queryBroadcastReceivers` (a `PackageInfo` carries no filters);
 *  3. the class and action strings inside their APKs' `classes.dex` / `classes2.dex`, ranked so the
 *     BMW CAN path and the CAN-data path come first (v5.19 stopped at 24 in table order and missed
 *     them);
 *  4. three seconds of those actions on a temporary receiver — including the `ACTION_CAN_*`
 *     commands the vendor's DEX names, with the extras they carry — plus the matching lines
 *     `logcat -d` already holds;
 *  5. the CAN-data file the vendor's DEX names (`/storage/emulated/0/TsCarInfo/CanData.txt`), read
 *     without being changed: whether it exists, its size, and its last lines.
 *
 * ## v5.21 — the question "이거 할 수는 있는 거니?"
 *
 * The v5.20 press answered that `MainUI` declares sixteen services, but its DEX walk stopped at the
 * first three packages alphabetically, and `com.ts.car.client` — the unit's own client for its MCU
 * software, the one app that must already be reading the car — was the fourth. So v5.21 reads
 * **`com.ts.car.client` and `com.ts.MainUI`, every `classes*.dex` in both**, and adds two things:
 *
 *  - the AIDL surface and the vehicle-data API those DEX names (`…ITsCarService$Stub`, `getSpeed`,
 *    `GearPos`, `CanData`, …), which say whether an interface exists to compile against;
 *  - three `bindService` attempts — `TsCarService`, `CanDataLogService`, `MainService` — each opened
 *    with `BIND_AUTO_CREATE`, waited on for at most 800 ms, its `interfaceDescriptor` written down,
 *    and unbound at once. A connection means the channel is open to another app; a refusal says it
 *    is `exported=false` or behind a signature permission, which is a different answer.
 *
 * Binding does start the service it binds to (that is what `BIND_AUTO_CREATE` means), which is why
 * it happens once, on the unit's own known services, and is unbound in the same breath. In v5.21 no
 * method was called on the binder: the descriptor was all that was read.
 *
 * ## v5.22 — what is behind the binder
 *
 * The v5.21 press on the car answered its own question: `TsCarService` bound in 36 ms and handed a
 * binder whose descriptor is `com.ts.tsspeechlib.car.ITsSpeechCar`, and `com.ts.car.client` carries
 * the compiler's `$Stub`/`$Stub$Proxy` for it. So this build reads that interface as **classes**
 * ([DexClasses]) — every method with its parameter and return types, and the number each
 * `TRANSACTION_` constant folded to — and then, while `TsCarService` is still bound, calls the ones
 * that are **certainly read-only** ([McuAidl.isReadOnly]: `get…`/`is…`, no parameter, a primitive or
 * `String` return, and no mutating verb anywhere in the name) through a plain `Parcel` transaction.
 *
 * Nothing else is ever called: no `set*`, `open*`, `close*`, `send*`, `cmd*`, `write*`, `control*`,
 * `reset*` or method that takes an argument. A getter that never answers costs one line and stops the
 * rest of the walk, so a stuck vendor method cannot hang the press. `TsSpeechService` and
 * `CarClientService` are bound once as well, their descriptors read and unbound — the brief asks for
 * their `interfaceDescriptor` only, not a value.
 *
 * ## v5.23 — the same press, with the names and arrays the unit really uses
 *
 * The car's v5.22 press bound `TsCarService` again (17 ms) and read a single value from twenty-nine
 * methods: the vendor writes `GetSpeed`, `GetOilLeftOver`, `GetCarDoorInfo` and returns `int[]` from
 * three of them. [McuAidl] now reads either case and `int[]`, so the same walk asks the thirteen
 * read-only getters the interface declares, once each ([McuAidl.CALL_BUDGET] is 30).
 *
 * Two things are added around that walk: the three speech-library services beside the car one
 * (`TsFunctionService`, `TsMusicService`, `TsRadioService`) are bound once like the others, and any
 * service whose descriptor matches an interface in the DEX has that interface's read-only getters
 * read in the same connection — so a bound `ITsSpeechFunction` is asked for its values, not only for
 * its name. And every method of every interface that carries a vehicle word ([McuAidl.isVehicleMethod])
 * is listed under ③ with its interface, whatever it returns and whether or not it may be called.
 *
 * Nothing is written except the report itself, nothing is sent, installed or started. A broadcast
 * receiver only listens, and the actions are the ones the vendor's own receivers answer. Every step
 * is wrapped on its own, so a refused hidden API, a package the platform hides, an unreadable APK,
 * a missing file or a logcat without `READ_LOGS` becomes one line of the report instead of a crash.
 *
 * ## Where the result goes
 *
 * [lastSummary] is what the settings screen pins in its fixed box (the one the user photographs),
 * the same findings go into [ObdLog] under `MCU …`, and the whole report is written once to
 * `/storage/emulated/0/Download/bmw_launcher_mcu_probe.txt` (falling back to the app's own files
 * directory), because a photograph of a 28-line box is a summary, not the record. The probe runs on
 * its own thread (`MN-MCU`), never on the UI thread, and it does not touch Bluetooth or the OBD
 * adapter at all.
 */
object McuProbe {

    /** The pinned block, empty until the first press. */
    @Volatile
    var lastSummary: String = ""
        private set

    /** True while a press is being carried out; a second press cancels it. */
    @Volatile
    var isRunning = false
        private set

    /** Set by a second press; read between the steps and inside the sniff window. */
    @Volatile
    private var cancel = false

    /** How long the temporary receiver listens. */
    private const val SNIFF_MS = 3_000L

    /** How many actions are registered — one IntentFilter cannot take an unbounded list. */
    private const val MAX_ACTIONS = 60

    /** How many APK action candidates are checked against the platform. */
    private const val MAX_CANDIDATES = 40

    /** How many packages get their APK read; the rest are counted, not scanned. */
    private const val MAX_DEX_PACKAGES = 4

    /**
     * v5.21: the two APKs whose **every** `classes*.dex` is read — the unit's own client, and the
     * package that owns the services. They are read first whatever the package list's order is,
     * because that order is alphabetical and v5.20's third-package cut is exactly what hid
     * `com.ts.car.client`.
     */
    private val FOCUS_PACKAGES = listOf(McuProbeText.CAR_CLIENT, McuProbeText.MAIN_UI)

    /** `classes.dex`, `classes2.dex`, … — the entries of one APK that hold code. */
    private val DEX_ENTRY = Regex("^classes(\\d*)\\.dex$")

    /** How many DEX entries one APK may contribute; no vendor app has more, and the press is short. */
    private const val MAX_DEX_ENTRIES = 8

    /**
     * How much code one APK may cost in total. A 40 MB APK would walk for a minute on the unit's CPU
     * and the box only needs the names, so the entries past this are counted and named instead.
     */
    private const val MAX_DEX_BYTES_TOTAL = 64 * 1024 * 1024

    /** A DEX entry is read only to its first line; an entry smaller than this has no string table. */
    private const val MIN_DEX_BYTES = 0x70

    /**
     * The services the brief asks to bind, each with the package that owns it.
     *
     * v5.23 adds the three speech-library services the unit declares beside `TsCarService`
     * (`TsFunctionService`, `TsMusicService`, `TsRadioService`): they are the same vendor library, so
     * they may hold the same kind of channel — and the function service is the one whose interface
     * (`ITsSpeechFunction`) names the car's own values. Every target now has its read-only getters
     * read when its descriptor matches an interface the DEX carries; a service whose interface has
     * nothing safe to call costs its bind and one line saying why ([readValues]).
     */
    private val BIND_TARGETS = listOf(
        BindTarget(McuProbeText.MAIN_UI, "com.ts.tsspeechlib.car.TsCarService", readValues = true),
        BindTarget(McuProbeText.MAIN_UI, "com.ts.tsspeechlib.function.TsFunctionService", readValues = true),
        BindTarget(McuProbeText.MAIN_UI, "com.ts.tsspeechlib.music.TsMusicService", readValues = true),
        BindTarget(McuProbeText.MAIN_UI, "com.ts.tsspeechlib.radio.TsRadioService", readValues = true),
        BindTarget(McuProbeText.MAIN_UI, "com.ts.can.CanDataLogService", readValues = true),
        BindTarget(McuProbeText.MAIN_UI, "com.ts.MainUI.MainService", readValues = true),
        BindTarget(McuProbeText.MAIN_UI, "com.ts.tsspeechlib.TsSpeechService", readValues = true),
        BindTarget(McuProbeText.CAR_CLIENT, "com.ts.car.client.CarClientService", readValues = true)
    )

    /** One `bindService` target: the package, the service class, and whether its getters are read. */
    private data class BindTarget(
        val pkg: String,
        val cls: String,
        val readValues: Boolean
    )

    /** How long one bind may take before it is written down as unanswered. */
    private const val BIND_TIMEOUT_MS = 800L

    /** An APK entry larger than this is not a plausible `classes.dex` for this purpose. */
    private const val MAX_DEX_BYTES = 24 * 1024 * 1024

    /** How many binder names get their descriptor asked (each is a cross-process call). */
    private const val MAX_DESCRIPTORS = 40

    /** How many `MCU …` lines one press leaves in the scrolling log before the summary repeats. */
    private const val MAX_LOG_DETAIL = 70

    /**
     * The CAN command constants the vendor's own logcat and DEX name. They are listened for in every
     * spelling the platform could have registered — a bare string, and prefixed with the packages
     * this unit's software uses — because a receiver registered at runtime is not visible to
     * `queryBroadcastReceivers` and only a real registration can answer.
     */
    private val CAN_COMMANDS = listOf("ACTION_CAN_LAUNCHER_CMD", "ACTION_CAN_SPEECH_CMD")

    /** The prefixes a vendor action may carry, in the order most likely first. */
    private val ACTION_PREFIXES = listOf("com.ts.", "com.ts.can.", "com.ts.MainUI.")

    /**
     * The CAN-data file the vendor's DEX names, in the spellings the platform may resolve.
     * `/sdcard` is the same file as `/storage/emulated/0` through a symlink, and the press checks
     * both spellings on purpose: on this unit either one may be the one that resolves.
     */
    @android.annotation.SuppressLint("SdCardPath")
    private val CAN_DATA_PATHS = listOf(
        "/storage/emulated/0/TsCarInfo/CanData.txt",
        "/sdcard/TsCarInfo/CanData.txt",
        "/storage/emulated/0/TsCarInfo/candata.txt"
    )

    /** The folder the CAN-data file sits in, listed once so a differently named dump is not missed. */
    private const val CAN_DATA_FOLDER = "/storage/emulated/0/TsCarInfo"

    /**
     * Starts a probe. A press while one is running stops it, the way the DID scan's button does —
     * the user's habit on every other button of this screen.
     */
    fun start(context: Context) {
        if (isRunning) {
            cancel = true
            return
        }
        cancel = false
        isRunning = true
        lastSummary = "${McuProbeText.HEAD} · 탐지 중… " +
            "(ITsSpeechCar 메서드·실값·바인딩 ${BIND_TARGETS.size}개·차량 메서드·방송 3초)"
        val app = context.applicationContext
        Thread({ run(app) }, "MN-MCU").apply {
            isDaemon = true
            priority = Thread.NORM_PRIORITY
            start()
        }
    }

    /** Stops the running probe at its next step. */
    fun cancel() {
        cancel = true
    }

    private fun run(app: Context) {
        val began = SystemClock.elapsedRealtime()
        try {
            val notes = ArrayList<String>()
            if (!isSystemUid()) {
                notes.add("표준 UID 설치: 숨은 API·logcat은 막히면 그대로 적힙니다")
            }

            val (binder, binderNote) = runCatching { binderServices() }
                .getOrElse { emptyList<McuBinder>() to "바인더 조회 실패: ${it.javaClass.simpleName}" }

            val (found, packageNote) = runCatching { installedPackages(app) }
                .getOrElse { emptyList<McuPackage>() to "패키지 조회 실패: ${it.javaClass.simpleName}" }

            // ③ the APKs: their class/action strings, the AIDL surface and the vehicle-data API.
            //    The focus packages first — `com.ts.car.client` is the reason for this press and it
            //    is not the first package alphabetically (v5.20's cut at three hid exactly it).
            val dex = LinkedHashMap<String, List<String>>()
            val dexNote = LinkedHashMap<String, String>()
            val profiles = LinkedHashMap<String, McuProfile>()
            val aidl = LinkedHashMap<String, McuAidlInterface>()
            val candidates = LinkedHashSet<String>()
            val canCommands = LinkedHashSet<String>()
            if (!cancel) {
                val targets = found.sortedWith(
                    compareBy(
                        { if (it.pkg in FOCUS_PACKAGES) 0 else 1 },
                        { rankOf(it.pkg) },
                        { it.pkg }
                    )
                ).take(MAX_DEX_PACKAGES)
                for (pkg in targets) {
                    runCatching { readDex(app, pkg.pkg) }
                        .onSuccess { read ->
                            if (read.hints.isNotEmpty()) dex[pkg.pkg] = read.hints
                            if (read.note != null) dexNote[pkg.pkg] = read.note
                            if (!read.profile.isEmpty) profiles[pkg.pkg] = read.profile
                            else read.profile.note?.let { dexNote[pkg.pkg] = it }
                            // v5.22: the same APK read as classes — the interface's methods and
                            // their TRANSACTION numbers. Two DEX entries can carry the interface
                            // and its stub, so a later reading fills in what an earlier one lacked.
                            for (iface in read.aidl) {
                                aidl[iface.name] = McuAidl.merge(aidl[iface.name], iface)
                            }
                            for (action in read.actions) {
                                if (candidates.size < MAX_CANDIDATES) candidates.add(action)
                            }
                            for (command in read.commands) canCommands.add(command)
                        }
                        .onFailure { dexNote[pkg.pkg] = "읽기 실패: ${it.javaClass.simpleName}" }
                    if (cancel) break
                }
                val rest = found.size - targets.size
                if (rest > 0) notes.add("APK를 읽지 않은 패키지 ${rest}개")
                // A package the platform hides from an ordinary install is a different answer from
                // one that is not there at all, so it is said out loud rather than left as a blank.
                if (found.none { it.pkg == McuProbeText.CAR_CLIENT }) {
                    notes.add("${McuProbeText.CAR_CLIENT} 패키지가 목록에 없음 (숨김·미설치)")
                }
            }

            // ③b v5.21/v5.22: can an outside app bind the unit's own services, and if so what do
            //     their read-only getters answer? The binder stays connected only for those calls.
            val interfaces = aidl.values.sortedWith(compareBy({ McuAidl.rank(it.name) }, { it.name }))
            val (binds, calls, callNote) = if (cancel) {
                Triple(emptyList(), emptyList(), "취소됨")
            } else {
                runCatching { bindProbe(app, interfaces) }
                    .getOrElse {
                        notes.add("bindService 시도 실패: ${it.javaClass.simpleName}")
                        Triple(emptyList(), emptyList(), "바인딩 실패: ${it.javaClass.simpleName}")
                    }
            }

            // ②b the receivers' own actions: a PackageInfo carries no filters, so each candidate is
            // put to the platform, which answers only when a receiver of that package really lists it.
            val verified = LinkedHashMap<String, MutableList<String>>()
            var checked = 0
            for (pkg in found) {
                for (action in candidates) {
                    if (cancel || checked >= MAX_CANDIDATES) break
                    checked++
                    if (!resolves(app, pkg.pkg, action)) continue
                    verified.getOrPut(pkg.pkg) { ArrayList() }.add(action)
                }
            }
            val packages = found.map { it.copy(actions = verified[it.pkg].orEmpty()) }
            if (verified.isEmpty() && candidates.isNotEmpty()) {
                notes.add("APK의 액션 후보 ${candidates.size}개 중 리시버가 받는 것 없음")
            }

            // The actions to listen for: the CAN commands the vendor names (every spelling), the
            // verified ones, plus the battery broadcast every Android sends — a receiver that hears
            // nothing at all is then known to be broken, not quiet.
            val actions = LinkedHashSet<String>()
            actions.add(Intent.ACTION_BATTERY_CHANGED)
            val commands = LinkedHashSet<String>().apply {
                addAll(CAN_COMMANDS)
                addAll(canCommands)
            }
            for (command in commands) {
                if (actions.size >= MAX_ACTIONS) break
                actions.add(command)
                for (prefix in ACTION_PREFIXES) {
                    if (actions.size >= MAX_ACTIONS) break
                    actions.add(prefix + command)
                }
            }
            for (list in verified.values) {
                for (action in list) {
                    if (actions.size >= MAX_ACTIONS) break
                    actions.add(action)
                }
            }

            val received = if (cancel) emptyList() else runCatching { sniff(app, actions.toList()) }
                .getOrElse {
                    notes.add("임시 수신기 실패: ${it.javaClass.simpleName}")
                    emptyList()
                }

            // ④b the CAN-data file the vendor's DEX names, and what sits beside it.
            val files = if (cancel) emptyList() else runCatching { canDataFiles() }
                .getOrElse {
                    notes.add("CanData.txt 확인 실패: ${it.javaClass.simpleName}")
                    emptyList()
                }
            if (!cancel) runCatching { folderNote() }.getOrNull()?.let { notes.add(it) }

            val (log, logNote) = if (cancel) {
                emptyList<String>() to "취소됨"
            } else {
                runCatching { readLogcat() }
                    .getOrElse { (emptyList<String>()) to "logcat 읽기 실패: ${it.javaClass.simpleName}" }
            }

            val seconds = (SystemClock.elapsedRealtime() - began) / 1000.0
            val aidlNote = when {
                interfaces.isNotEmpty() -> null
                dex.isEmpty() -> "APK를 읽지 못해 메서드를 알 수 없음"
                else -> "APK의 DEX에 ${McuAidl.PRIMARY} 없음 (\$Stub 있는 com.ts.* 인터페이스 없음)"
            }
            val base = McuReport(
                binder = binder,
                binderNote = binderNote,
                packages = packages,
                packageNote = packageNote,
                dex = dex,
                dexNote = dexNote,
                profiles = profiles,
                aidl = interfaces,
                aidlNote = aidlNote,
                calls = calls,
                callNote = callNote,
                binds = binds,
                actions = actions.toList(),
                received = received,
                files = files,
                log = log,
                logNote = logNote,
                seconds = seconds,
                at = SimpleDateFormat("HH:mm", Locale.US).format(Date()),
                notes = notes
            )
            // The full report is written first, so the box can name where it went.
            val (path, saveNote) = saveReport(app, McuProbeText.detail(base))
            val report = base.copy(savedTo = path, saveNote = saveNote)
            lastSummary = McuProbeText.summary(report)
            val detail = McuProbeText.detail(report)
            for (line in detail.take(MAX_LOG_DETAIL)) ObdLog.add(line)
            // v5.20: the summary is repeated at the end of the log as well, because the OBD probe's
            // own lines arrive right after this press and would push a single block out of the
            // visible tail. One block here is what the user scrolls to.
            ObdLog.add("MCU 요약 (${report.at})")
            for (line in lastSummary.split("\n").drop(1)) ObdLog.add(line)
        } catch (error: Throwable) {
            // A probe must never take the settings screen down; a failed press says so and stops.
            val line = "${McuProbeText.HEAD} 실패: ${error.javaClass.simpleName}: ${error.message ?: ""}"
            lastSummary = McuProbeText.clip(line)
            ObdLog.add(line)
        } finally {
            isRunning = false
            cancel = false
        }
    }

    // ------------------------------------------------------------ ① binder

    /**
     * The system's binder services with a vehicle/CAN-looking name, and their descriptors.
     *
     * `ServiceManager.listServices()` is a hidden API: the platform-signed SystemUID build is exempt
     * from the hidden-API list, the standard build is not, so a refusal is written as the answer
     * (`권한 없음`) instead of being thrown. `getInterfaceDescriptor` is on `IBinder` itself; asking
     * the interface first and the concrete class second covers both binder flavours.
     *
     * The reflection is deliberate: `ServiceManager` is a hidden class (see above), so the access is
     * suppressed here rather than hidden behind a cast that would fail at class-verification time.
     */
    @android.annotation.SuppressLint("PrivateApi")
    private fun binderServices(): Pair<List<McuBinder>, String?> {
        val manager = try {
            Class.forName("android.os.ServiceManager")
        } catch (error: Throwable) {
            return emptyList<McuBinder>() to "ServiceManager 없음 (${error.javaClass.simpleName})"
        }
        val names = try {
            (manager.getMethod("listServices").invoke(null) as? Array<*>)
                ?.mapNotNull { it as? String }
                ?: return emptyList<McuBinder>() to "listServices() 가 목록을 주지 않음"
        } catch (error: Throwable) {
            return emptyList<McuBinder>() to "listServices 거부 (${error.javaClass.simpleName})"
        }
        val getService = try {
            manager.getMethod("getService", String::class.java)
        } catch (error: Throwable) {
            return emptyList<McuBinder>() to "getService 없음 (${error.javaClass.simpleName})"
        }
        val hits = names.filter { McuProbeText.matchesService(it) }
            .sortedWith(compareBy({ McuProbeText.serviceOrder(it) }, { it }))
        val out = ArrayList<McuBinder>()
        var asked = 0
        for (name in hits) {
            if (asked >= MAX_DESCRIPTORS) break
            asked++
            val binder = runCatching { getService.invoke(null, name) as? IBinder }.getOrNull()
            out.add(McuBinder(name, binder?.let { descriptorOf(it) }))
            if (cancel) break
        }
        val note = if (out.isEmpty()) "이름이 맞는 서비스 없음 (전체 ${names.size}개)" else null
        return out to note
    }

    /** `IBinder.getInterfaceDescriptor()`, or null when the binder will not say. */
    private fun descriptorOf(binder: IBinder): String? {
        val fromInterface = runCatching {
            (IBinder::class.java.getMethod("getInterfaceDescriptor").invoke(binder) as? String)
        }.getOrNull()
        val value = fromInterface ?: runCatching {
            (binder.javaClass.getMethod("getInterfaceDescriptor").invoke(binder) as? String)
        }.getOrNull()
        return value?.takeIf { it.isNotBlank() }
    }

    // ----------------------------------------------------------- ② packages

    /**
     * Installed packages whose name looks like the unit's own software, with everything they declare.
     *
     * The flags ask for the component lists — without them `PackageInfo` carries null arrays. On
     * Android 11+ an ordinary app only sees packages it can interact with; `QUERY_ALL_PACKAGES` in
     * the manifest is what makes the vendor's APKs visible at all, and the platform-signed build
     * sees them regardless.
     */
    @Suppress("DEPRECATION")
    private fun installedPackages(context: Context): Pair<List<McuPackage>, String?> {
        val pm = context.packageManager
        val flags = PackageManager.GET_SERVICES or PackageManager.GET_PROVIDERS or
            PackageManager.GET_RECEIVERS or PackageManager.GET_ACTIVITIES
        val all = try {
            pm.getInstalledPackages(flags)
        } catch (error: Throwable) {
            return emptyList<McuPackage>() to "패키지 목록 거부 (${error.javaClass.simpleName})"
        }
        val out = ArrayList<McuPackage>()
        for (info in all) {
            val pkg = info.packageName ?: continue
            if (pkg == context.packageName) continue
            if (!McuProbeText.matchesPackage(pkg)) continue
            out.add(
                McuPackage(
                    pkg = pkg,
                    services = info.services.orEmpty().mapNotNull { it.name }.distinct(),
                    providers = info.providers.orEmpty().map { provider ->
                        McuProvider(provider.name ?: "-", provider.authority)
                    }.distinct(),
                    receivers = info.receivers.orEmpty().mapNotNull { it.name }.distinct(),
                    activities = info.activities.orEmpty().mapNotNull { it.name }.distinct()
                )
            )
        }
        out.sortWith(compareBy({ rankOf(it.pkg) }, { it.pkg }))
        val note = if (out.isEmpty()) "이름이 맞는 패키지 없음 (전체 ${all.size}개)" else null
        return out to note
    }

    /** True when [pkg] really declares a receiver for [action] — the platform's own answer. */
    private fun resolves(context: Context, pkg: String, action: String): Boolean = runCatching {
        context.packageManager.queryBroadcastReceivers(Intent(action).setPackage(pkg), 0).orEmpty()
            .isNotEmpty()
    }.getOrDefault(false)

    /** The vendor's own APKs first, then the rest, so `com.ts.MainUI` is always read. */
    private fun rankOf(pkg: String): Int {
        val lower = pkg.lowercase(Locale.US)
        return when {
            lower.startsWith("com.ts.") -> 0
            lower.startsWith("com.forfan") || lower.startsWith("com.syu") ||
                lower.startsWith("com.wits") || lower.startsWith("com.shkj") -> 1
            else -> 2
        }
    }

    // ---------------------------------------------------------------- ③ DEX

    /**
     * The vehicle-looking strings inside one package's `classes.dex` … `classes3.dex`, ranked, and
     * the action names found beside them.
     *
     * Every entry is walked **in full** (v5.19 stopped at the first 24 matches, so table order — and
     * table order is alphabetical — decided what the box showed), the entry is skipped when its own
     * size is implausible, and each read is capped — a 60 MB APK must not stall a settings button.
     * The candidates from all entries are merged by score, so a class in `classes2.dex` beats a
     * framework constant in `classes.dex`. Returns the hints, the full action names, the bare CAN
     * command constants and, when the APK could not be read at all, why.
     */
    private fun readDex(context: Context, pkg: String): DexRead {
        val sourceDir = try {
            context.packageManager.getApplicationInfo(pkg, 0).sourceDir
        } catch (error: Throwable) {
            return DexRead(note = "APK 경로 없음 (${error.javaClass.simpleName})")
        }
        if (sourceDir.isNullOrBlank()) return DexRead(note = "APK 경로 없음")
        val ranked = LinkedHashMap<String, Int>()
        val actions = LinkedHashSet<String>()
        val commands = LinkedHashSet<String>()
        val aidl = LinkedHashSet<String>()
        val services = LinkedHashSet<String>()
        val api = LinkedHashMap<String, Int>()
        val interfaces = LinkedHashMap<String, McuAidlInterface>()
        var opened = false
        var skipped = 0
        var walked = 0L
        runCatching {
            ZipFile(sourceDir).use { zip ->
                val entries = dexEntries(zip)
                val limit = if (pkg in FOCUS_PACKAGES) MAX_DEX_ENTRIES else 1
                val taken = entries.take(limit)
                skipped += entries.size - taken.size
                for (entry in taken) {
                    if (entry.size < MIN_DEX_BYTES || entry.size > MAX_DEX_BYTES) {
                        skipped++
                        continue
                    }
                    if (walked + entry.size > MAX_DEX_BYTES_TOTAL) {
                        skipped++
                        continue
                    }
                    val bytes = runCatching { zip.getInputStream(entry).use { it.readBytes() } }
                        .getOrNull() ?: continue
                    walked += bytes.size
                    opened = true
                    val scan = DexStrings.scan(bytes, hintLimit = 60, actionLimit = 24)
                    for (candidate in scan.ranked) {
                        val known = ranked[candidate.text]
                        if (known == null || candidate.score > known) {
                            ranked[candidate.text] = candidate.score
                        }
                    }
                    actions.addAll(scan.actionCandidates)
                    commands.addAll(scan.shortActions)
                    for (name in scan.aidl) if (aidl.size < McuProbeText.MAX_AIDL) aidl.add(name)
                    for (name in scan.services) {
                        if (services.size < McuProbeText.MAX_AIDL) services.add(name)
                    }
                    // The scan already ranked these within the entry, so the merge keeps its order.
                    for (name in scan.api) {
                        if (api.size >= McuProbeText.MAX_API * 2) break
                        api[name] = 1
                    }
                    // v5.22: the same bytes read as classes — the interface's methods, their
                    // parameters and return types, and its `TRANSACTION_` numbers.
                    val found = runCatching { McuAidl.interfaces(bytes, pkg) }
                        .getOrDefault(emptyList())
                    for (iface in found) {
                        interfaces[iface.name] = McuAidl.merge(interfaces[iface.name], iface)
                    }
                }
            }
        }
        val hints = ranked.entries
            .sortedWith(compareByDescending { it.value })
            .take(McuProbeText.MAX_HINTS)
            .map { it.key }
        val note = when {
            !opened -> if (skipped > 0) "DEX ${skipped}개 건너뜀 (크기)" else "classes*.dex 없음"
            skipped > 0 -> "후보 문자열 ${hints.size}개 · DEX ${skipped}개 건너뜀"
            hints.isNotEmpty() || actions.isNotEmpty() -> null
            else -> "후보 문자열 없음"
        }
        val emptyProfile = aidl.isEmpty() && services.isEmpty() && api.isEmpty()
        val profile = McuProfile(
            aidl = aidl.toList(),
            services = services.toList(),
            api = api.keys.toList(),
            actions = actions.toList().take(McuProbeText.MAX_PROFILE_ACTIONS),
            note = when {
                !emptyProfile -> null
                !opened -> note
                else -> "AIDL·차량API 후보 없음"
            }
        )
        return DexRead(hints, actions.toList(), commands.toList(), profile, note, interfaces.values.toList())
    }

    /** What one APK's DEX gave: hints, actions, CAN commands, the AIDL/API profile, and why not. */
    private data class DexRead(
        val hints: List<String> = emptyList(),
        val actions: List<String> = emptyList(),
        val commands: List<String> = emptyList(),
        val profile: McuProfile = McuProfile(),
        val note: String? = null,
        /** v5.22: the AIDL interfaces read as classes, with their methods and transaction numbers. */
        val aidl: List<McuAidlInterface> = emptyList()
    )

    /**
     * Every `classes.dex`-shaped entry of one APK, in its own numbering order.
     *
     * v5.20 held a fixed list of three names; a vendor APK may number to `classes9.dex`, and the
     * entry that matters (`com.ts.car.client`'s AIDL) may be in any of them. Reading the zip's own
     * directory costs nothing and cannot miss one.
     */
    private fun dexEntries(zip: ZipFile): List<ZipEntry> {
        val out = ArrayList<ZipEntry>()
        val all = zip.entries()
        while (all.hasMoreElements()) {
            val entry = all.nextElement()
            if (DEX_ENTRY.matches(entry.name)) out.add(entry)
        }
        out.sortWith(compareBy { dexIndex(it.name) })
        return out
    }

    /** `classes.dex` = 1, `classes2.dex` = 2, … */
    private fun dexIndex(name: String): Int {
        val digits = DEX_ENTRY.matchEntire(name)?.groupValues?.get(1).orEmpty()
        return if (digits.isEmpty()) 1 else (digits.toIntOrNull() ?: 999) + 1
    }

    // ------------------------------------------------------- ③b bindService

    /**
     * The bind attempts of the brief, one after another on the probe's own thread.
     *
     * Each one is `bindService(intent, conn, BIND_AUTO_CREATE)` on the application context, waited
     * on for at most [BIND_TIMEOUT_MS], and unbound immediately after — the connection is the
     * evidence, and the service is left as it was found. v5.22 keeps `TsCarService` bound just long
     * enough to read its read-only getters ([McuAidl.callGetters]) and then unbinds it like the rest.
     * A `SecurityException` is the platform's refusal (not exported, or a permission this UID does
     * not hold) and is written down verbatim, because the reason is the answer.
     */
    private fun bindProbe(
        app: Context,
        interfaces: List<McuAidlInterface>
    ): Triple<List<McuBind>, List<McuCall>, String?> {
        val binds = ArrayList<McuBind>()
        val calls = ArrayList<McuCall>()
        var firstNote: String? = null
        for (target in BIND_TARGETS) {
            if (cancel) break
            val outcome = attemptBind(app, target, interfaces)
            binds.add(outcome.bind)
            calls.addAll(outcome.calls)
            if (firstNote == null) firstNote = outcome.callNote
        }
        // v5.23: a note is the answer only when no interface answered. Every bound service whose
        // descriptor is not the car interface would otherwise add "디스크립터가 …" to the ② header,
        // which reads as a problem although its values are in the list.
        val callNote = if (calls.isEmpty()) firstNote else null
        return Triple(binds, calls, callNote)
    }

    /** One bind, the values it gave, and why it gave none. */
    private data class BindOutcome(
        val bind: McuBind,
        val calls: List<McuCall> = emptyList(),
        val callNote: String? = null
    )

    private fun attemptBind(
        app: Context,
        target: BindTarget,
        interfaces: List<McuAidlInterface>
    ): BindOutcome {
        val began = SystemClock.elapsedRealtime()
        val latch = CountDownLatch(1)
        // Written from the main thread in `onServiceConnected`, read on the probe's thread after the
        // latch: the two references are the hand-over, the binder is never touched on the callback.
        val service = AtomicReference<IBinder?>(null)
        val descriptor = AtomicReference<String?>(null)
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                service.set(binder)
                descriptor.set(binder?.let { runCatching { it.interfaceDescriptor }.getOrNull() })
                latch.countDown()
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                // The connection dropping is not part of the answer; the unbind below is ours.
            }
        }
        var refusal: String? = null
        val requested = try {
            app.bindService(
                Intent().setClassName(target.pkg, target.cls), connection, Context.BIND_AUTO_CREATE
            )
        } catch (error: SecurityException) {
            refusal = "SecurityException: " + (error.message ?: "사유 없음")
            false
        } catch (error: Throwable) {
            val message = error.message?.takeIf { it.isNotBlank() }
            refusal = error.javaClass.simpleName + (if (message == null) "" else ": $message")
            false
        }
        if (requested) {
            try {
                latch.await(BIND_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            } catch (interrupted: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
        // v5.22: the getters are read while the connection is still open; the binder goes with the
        // unbind, so this is the only window in which the values exist.
        val values = if (target.readValues) {
            readValues(service.get(), descriptor.get(), interfaces)
        } else {
            emptyList<McuCall>() to null
        }
        if (requested) {
            // Always released: a bind that did not answer still holds the intent's connection.
            runCatching { app.unbindService(connection) }
        }
        val ms = SystemClock.elapsedRealtime() - began
        val bound = latch.count == 0L
        val bind = McuBind(
            cls = target.cls,
            bound = bound,
            descriptor = descriptor.get(),
            reason = when {
                bound -> null
                !requested -> refusal ?: "bindService=false (서비스 없음·비공개)"
                else -> "${BIND_TIMEOUT_MS}ms 무응답"
            },
            ms = ms
        )
        return BindOutcome(bind, values.first, values.second)
    }

    /**
     * The read-only getters of the interface the service declares, called once each.
     *
     * Every reason not to call anything is a line in the box rather than silence: no binder, no
     * descriptor, no matching interface in the DEX (the extraction failed, so neither the method
     * names nor their transaction numbers are known), or nothing in it that is safe to call.
     */
    private fun readValues(
        binder: IBinder?,
        descriptor: String?,
        interfaces: List<McuAidlInterface>
    ): Pair<List<McuCall>, String?> {
        if (binder == null) return emptyList<McuCall>() to "연결된 바인더 없음 → 실값 호출 생략"
        if (descriptor.isNullOrBlank()) {
            return emptyList<McuCall>() to "디스크립터 없음 → 실값 호출 생략"
        }
        val iface = interfaces.firstOrNull { it.name == descriptor }
            ?: return emptyList<McuCall>() to
                "DEX에 $descriptor 메서드 없음 → 실값 호출 생략"
        if (iface.readOnly.isEmpty()) {
            return emptyList<McuCall>() to "${iface.simple}에 읽기전용 getter 없음"
        }
        // v5.23: each value keeps the interface it came from — one press asks four services' getters,
        // and `GetSpeed` can exist on more than one of them.
        val calls = McuAidl.callGetters(binder, descriptor, iface.readOnly)
            .map { it.copy(iface = iface.name) }
        val note = if (iface.name == McuAidl.PRIMARY) null else "디스크립터가 $descriptor"
        return calls to note
    }

    // ------------------------------------------------- ④ broadcast + logcat

    /**
     * Registers the actions for [SNIFF_MS] and keeps what arrives, with the values each one carried
     * and how often it came.
     *
     * `RECEIVER_EXPORTED` is required to hear another app's broadcast on Android 13+; the vendor's
     * APKs are another app, so `NOT_EXPORTED` would hear only this launcher and the battery line.
     * Nothing is sent by this call — a receiver that merely listens cannot change the unit.
     */
    private fun sniff(context: Context, actions: List<String>): List<McuHeard> {
        if (actions.isEmpty()) return emptyList()
        val filter = IntentFilter()
        for (action in actions) {
            if (action.isNotBlank() && !filter.hasAction(action)) filter.addAction(action)
        }
        val heard = LinkedHashMap<String, McuHeard>()
        var events = 0
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(receiverContext: Context?, intent: Intent?) {
                val action = intent?.action ?: return
                if (events >= 200) return
                events++
                val extras = runCatching {
                    intent.extras?.let { bundle ->
                        bundle.keySet().take(4).joinToString(",") { key -> "$key=${bundle.get(key)}" }
                    }
                }.getOrNull().orEmpty()
                val key = action + "|" + extras
                val known = heard[key]
                if (known != null) {
                    heard[key] = known.copy(count = known.count + 1)
                } else if (heard.size < 12) {
                    heard[key] = McuHeard(action, extras.take(80))
                }
            }
        }
        ContextCompat.registerReceiver(
            context, receiver, filter, ContextCompat.RECEIVER_EXPORTED
        )
        try {
            val until = SystemClock.elapsedRealtime() + SNIFF_MS
            while (SystemClock.elapsedRealtime() < until && !cancel) {
                Thread.sleep(100)
            }
        } finally {
            runCatching { context.unregisterReceiver(receiver) }
        }
        return heard.values.toList()
    }

    /**
     * The last few hundred lines `logcat -d` already holds, filtered to the vehicle tags.
     *
     * `READ_LOGS` is a signature permission: the platform-signed build reads other processes' lines,
     * an ordinary installation usually sees only its own and the command may fail outright — that
     * failure is reported, because "the log was not readable" and "the log was quiet" are different
     * answers for the next version. A watchdog destroys the process if it does not finish, so the
     * press cannot hang on a blocked pipe.
     */
    private fun readLogcat(): Pair<List<String>, String?> {
        val process = try {
            ProcessBuilder("logcat", "-d", "-t", "400").redirectErrorStream(true).start()
        } catch (error: Throwable) {
            return emptyList<String>() to "logcat 실행 실패 (${error.javaClass.simpleName})"
        }
        val watchdog = Thread {
            runCatching {
                Thread.sleep(2_500)
                process.destroy()
            }
        }.apply {
            isDaemon = true
            start()
        }
        val matched = ArrayList<String>()
        val refusal = ArrayList<String>()
        try {
            process.inputStream.bufferedReader().forEachLine { line ->
                if (matched.size >= 40) return@forEachLine
                if (McuProbeText.matchesLogLine(line)) {
                    matched.add(McuProbeText.clip(line.trim(), 200))
                } else if (refusal.isEmpty() &&
                    (line.contains("Permission Denial") || line.contains("not allowed"))
                ) {
                    refusal.add(line.trim())
                }
            }
        } catch (error: Throwable) {
            return matched to "logcat 읽기 중단 (${error.javaClass.simpleName})"
        } finally {
            watchdog.interrupt()
            runCatching { process.destroy() }
        }
        // The CAN path first: a line naming `zmyt`/`CanData` is worth more than a DisplayPolicy line
        // that merely mentions `com.ts.MainUI` (v5.19's box quoted the latter).
        val best = matched.sortedByDescending { McuProbeText.logLineScore(it) }.take(12)
        return when {
            best.isNotEmpty() -> best to null
            refusal.isNotEmpty() -> emptyList<String>() to "logcat 권한 없음"
            else -> emptyList<String>() to "해당 줄 없음"
        }
    }

    // ------------------------------------------------------- ⑤ the CAN-data file

    /**
     * The CAN-data file the vendor's own DEX names, read-only.
     *
     * `File.length()` and a tail read of the last 4 KiB are enough to say whether the MCU is writing
     * it and what a line looks like; the file is never created, truncated or opened for writing.
     */
    @android.annotation.SuppressLint("SdCardPath")
    private fun canDataFiles(): List<McuFile> {
        val out = ArrayList<McuFile>()
        val seen = HashSet<String>()
        for (path in CAN_DATA_PATHS) {
            val file = File(path)
            val real = runCatching { file.canonicalPath }.getOrDefault(path)
            if (!seen.add(real)) continue
            val exists = runCatching { file.isFile }.getOrDefault(false)
            if (!exists) {
                out.add(McuFile(path, false))
                continue
            }
            val bytes = runCatching { file.length() }.getOrDefault(0L)
            val tail = runCatching { readTail(file, 4, 4 * 1024) }
                .getOrElse { listOf("읽기 실패: ${it.javaClass.simpleName}") }
            out.add(McuFile(path, true, bytes, tail))
        }
        return out
    }

    /** The last [lines] non-blank lines of [file], from at most [window] bytes. */
    private fun readTail(file: File, lines: Int, window: Int): List<String> {
        val length = file.length()
        val start = (length - window).coerceAtLeast(0L)
        val bytes = ByteArray((length - start).toInt())
        RandomAccessFile(file, "r").use { handle ->
            handle.seek(start)
            handle.readFully(bytes)
        }
        val text = String(bytes, Charsets.UTF_8)
        val tail = text.split('\n', '\r').map { it.trim() }.filter { it.isNotEmpty() }
        return tail.takeLast(lines).map { McuProbeText.clip(it, 100) }
    }

    /** `TsCarInfo 폴더: CanData.txt (12 KB), …` — a differently named dump is not missed. */
    private fun folderNote(): String? {
        val folder = File(CAN_DATA_FOLDER)
        val files = runCatching { folder.listFiles() }.getOrNull() ?: return null
        if (files.isEmpty()) return null
        val names = files.take(8).joinToString(", ") { file ->
            val size = runCatching { file.length() }.getOrDefault(0L)
            "${file.name}(${size})"
        }
        return "TsCarInfo 폴더 ${files.size}개: $names"
    }

    /**
     * Writes the full report once, to the shared Download folder the user can pull off the unit, and
     * to the app's own files directory when scoped storage refuses that. A failed write is a note,
     * not a failure of the press.
     */
    @android.annotation.SuppressLint("SdCardPath")
    private fun saveReport(context: Context, detail: List<String>): Pair<String?, String?> {
        val text = detail.joinToString("\n")
        val targets = listOf(
            File("/storage/emulated/0/Download/bmw_launcher_mcu_probe.txt"),
            File("/sdcard/Download/bmw_launcher_mcu_probe.txt")
        )
        var reason: String? = null
        for (target in targets) {
            val ok = runCatching {
                target.parentFile?.mkdirs()
                target.writeText(text)
                target.isFile
            }.getOrDefault(false)
            if (ok) return target.path to null
            reason = "권한 없음 (${target.path})"
        }
        val fallback = File(context.filesDir, "bmw_launcher_mcu_probe.txt")
        return runCatching {
            fallback.writeText(text)
            fallback.path to null
        }.getOrElse { null to (reason ?: it.javaClass.simpleName) }
    }

    /** Whether this installation runs as the platform UID — the build that is exempt from the above. */
    private fun isSystemUid(): Boolean = runCatching {
        android.os.Process.myUid() == android.os.Process.SYSTEM_UID
    }.getOrDefault(false)
}
