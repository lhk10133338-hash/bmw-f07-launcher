package com.hyteck.bmwf07launcher.mcu

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.IBinder
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.hyteck.bmwf07launcher.obd.ObdLog
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipFile

/**
 * v5.19 (2026-12-07) — the `올인원 MCU 탐지` press: what the unit's own MCU/CAN software exposes.
 *
 * ## Why this exists
 *
 * The user's head unit is a **Topway** board (`com.ts.MainUI`, `G6BMW.230707(W)`,
 * `YX-BMW-GD-2(TS:176,0)`), not the KSW one the earlier notes assumed. Its MCU already carries the
 * car's CAN frames — speed and rpm reach this launcher through the OBD adapter, but the gear, fuel,
 * doors, outside temperature, TPMS and the iDrive buttons come over that MCU link instead. Whether
 * they can be read from the unit is not something the OBD port can answer; it depends on what the
 * vendor's own processes publish inside the unit. So this probe **looks, and only looks**:
 *
 *  1. the system's binder services whose names look like the unit's (`ts`, `can`, `mcu`, `bmw`,
 *     `forfan`, `syu`, `wits`, …) and their `interfaceDescriptor`;
 *  2. the installed packages with those names, and the services, providers (with authority) and
 *     receivers they declare — plus the broadcast actions each receiver really answers, which the
 *     platform answers through `queryBroadcastReceivers` (a `PackageInfo` carries no filters);
 *  3. the class and action strings inside their APKs' `classes.dex` / `classes2.dex`;
 *  4. three seconds of those actions on a temporary receiver, plus the matching lines `logcat -d`
 *     already holds.
 *
 * Nothing is written, sent, installed or started. A broadcast receiver only listens, and the
 * actions are the ones the vendor's own receivers answer. Every step is wrapped on its own, so a
 * refused hidden API, a package the platform hides, an unreadable APK or a logcat without
 * `READ_LOGS` becomes one line of the report instead of a crash.
 *
 * ## Where the result goes
 *
 * [lastSummary] is what the settings screen pins in its fixed box (the one the user photographs),
 * and the same findings go into [ObdLog] under `MCU …` so the scrolling log keeps them too. The
 * probe runs on its own thread (`MN-MCU`), never on the UI thread, and it does not touch Bluetooth
 * or the OBD adapter at all.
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
    private const val MAX_DEX_PACKAGES = 3

    /** An APK entry larger than this is not a plausible `classes.dex` for this purpose. */
    private const val MAX_DEX_BYTES = 24 * 1024 * 1024

    /** How many binder names get their descriptor asked (each is a cross-process call). */
    private const val MAX_DESCRIPTORS = 40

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
        lastSummary = "${McuProbeText.HEAD} · 탐지 중…"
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

            // ③ the APKs: their class/action strings, and the action names worth asking about.
            val dex = LinkedHashMap<String, List<String>>()
            val dexNote = LinkedHashMap<String, String>()
            val candidates = LinkedHashSet<String>()
            if (!cancel) {
                for (pkg in found.take(MAX_DEX_PACKAGES)) {
                    runCatching { readDex(app, pkg.pkg) }
                        .onSuccess { (hints, actions, note) ->
                            if (hints.isNotEmpty()) dex[pkg.pkg] = hints
                            if (note != null) dexNote[pkg.pkg] = note
                            for (action in actions) {
                                if (candidates.size < MAX_CANDIDATES) candidates.add(action)
                            }
                        }
                        .onFailure { dexNote[pkg.pkg] = "읽기 실패: ${it.javaClass.simpleName}" }
                    if (cancel) break
                }
                val rest = found.size - MAX_DEX_PACKAGES
                if (rest > 0) notes.add("APK를 읽지 않은 패키지 ${rest}개")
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

            // The actions to listen for: the verified ones, plus the battery broadcast every Android
            // sends — a receiver that hears nothing at all is then known to be broken, not quiet.
            val actions = LinkedHashSet<String>()
            actions.add(Intent.ACTION_BATTERY_CHANGED)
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

            val (log, logNote) = if (cancel) {
                emptyList<String>() to "취소됨"
            } else {
                runCatching { readLogcat() }
                    .getOrElse { (emptyList<String>()) to "logcat 읽기 실패: ${it.javaClass.simpleName}" }
            }

            val seconds = (SystemClock.elapsedRealtime() - began) / 1000.0
            val report = McuReport(
                binder = binder,
                binderNote = binderNote,
                packages = packages,
                packageNote = packageNote,
                dex = dex,
                dexNote = dexNote,
                actions = actions.toList(),
                received = received,
                log = log,
                logNote = logNote,
                seconds = seconds,
                at = SimpleDateFormat("HH:mm", Locale.US).format(Date()),
                notes = notes
            )
            lastSummary = McuProbeText.summary(report)
            for (line in McuProbeText.detail(report)) ObdLog.add(line)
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
            PackageManager.GET_RECEIVERS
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
            out.add(McuPackage(
                pkg = pkg,
                services = info.services.orEmpty().mapNotNull { it.name }.distinct(),
                providers = info.providers.orEmpty().map { provider ->
                    "${provider.name} (${provider.authority ?: "-"})"
                }.distinct(),
                receivers = info.receivers.orEmpty().mapNotNull { it.name }.distinct()
            ))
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
     * The vehicle-looking strings inside one package's `classes.dex` and `classes2.dex`, and the
     * action names found beside them.
     *
     * Only the two entry names are opened (a vendor APK's `classes3.dex` onwards would double the
     * read for little gain), the entry is skipped when its own size is implausible, and the whole
     * read is capped — a 60 MB APK must not stall a settings button. Returns the hints, the action
     * candidates and, when the APK could not be read at all, why.
     */
    private fun readDex(context: Context, pkg: String): Triple<List<String>, List<String>, String?> {
        val sourceDir = try {
            context.packageManager.getApplicationInfo(pkg, 0).sourceDir
        } catch (error: Throwable) {
            return Triple(emptyList(), emptyList(), "APK 경로 없음 (${error.javaClass.simpleName})")
        }
        if (sourceDir.isNullOrBlank()) return Triple(emptyList(), emptyList(), "APK 경로 없음")
        val hints = LinkedHashSet<String>()
        val actions = LinkedHashSet<String>()
        var opened = false
        ZipFile(sourceDir).use { zip ->
            for (name in listOf("classes.dex", "classes2.dex")) {
                val entry = zip.getEntry(name) ?: continue
                if (entry.size <= 0 || entry.size > MAX_DEX_BYTES) continue
                val bytes = runCatching { zip.getInputStream(entry).use { it.readBytes() } }
                    .getOrNull() ?: continue
                opened = true
                for (hint in DexStrings.candidates(bytes)) {
                    if (hints.size < 24) hints.add(hint)
                }
                for (action in DexStrings.actionCandidates(bytes, 20)) actions.add(action)
                if (hints.size >= 24 && actions.size >= 20) break
            }
        }
        val note = when {
            hints.isNotEmpty() || actions.isNotEmpty() -> null
            opened -> "후보 문자열 없음"
            else -> "classes.dex 없음"
        }
        return Triple(hints.toList(), actions.toList(), note)
    }

    // ------------------------------------------------- ④ broadcast + logcat

    /**
     * Registers the verified actions for [SNIFF_MS] and keeps what arrives.
     *
     * `RECEIVER_EXPORTED` is required to hear another app's broadcast on Android 13+; the vendor's
     * APKs are another app, so `NOT_EXPORTED` would hear only this launcher and the battery line.
     * Nothing is sent by this call — a receiver that merely listens cannot change the unit.
     */
    private fun sniff(context: Context, actions: List<String>): List<String> {
        if (actions.isEmpty()) return emptyList()
        val filter = IntentFilter()
        for (action in actions) {
            if (action.isNotBlank() && !filter.hasAction(action)) filter.addAction(action)
        }
        val heard = ArrayList<String>()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(receiverContext: Context?, intent: Intent?) {
                val action = intent?.action ?: return
                if (heard.size >= 12) return
                val extras = runCatching {
                    intent.extras?.keySet().orEmpty().take(2).joinToString(",") { key ->
                        "$key=${intent.extras?.get(key)}"
                    }
                }.getOrNull().orEmpty()
                heard.add(if (extras.isBlank()) action else "$action $extras")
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
        return heard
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
                if (matched.size >= 12) return@forEachLine
                if (McuProbeText.matchesLogLine(line)) {
                    matched.add(McuProbeText.clip(line.trim()))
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
        return when {
            matched.isNotEmpty() -> matched to null
            refusal.isNotEmpty() -> emptyList<String>() to "logcat 권한 없음"
            else -> emptyList<String>() to "해당 줄 없음"
        }
    }

    /** Whether this installation runs as the platform UID — the build that is exempt from the above. */
    private fun isSystemUid(): Boolean = runCatching {
        android.os.Process.myUid() == android.os.Process.SYSTEM_UID
    }.getOrDefault(false)
}
