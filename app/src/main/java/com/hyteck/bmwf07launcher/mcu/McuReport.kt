package com.hyteck.bmwf07launcher.mcu

import java.util.Locale

/**
 * v5.20 (2026-12-07) — what the `올인원 MCU 탐지` press read, and how it is written down.
 *
 * The unit is a **Topway** one (`com.ts.MainUI`, `G6BMW.230707(W)`, `YX-BMW-GD-2(TS:176,0)`), and
 * the car's own CAN software inside it names its BMW path `com.ts.can.bmw.zmyt.CanBm…`. The v5.19
 * press proved the unit hands all of that over (16 services, 1 provider, 3 receivers, its
 * `classes.dex`, its logcat), but the pinned box cut the answer into `외 15개` and filled its first
 * lines with AOSP statistics services and Android's touch constants. v5.20 keeps the same read-only
 * probe and fixes only what is written down: noise is filtered where it is matched, DEX strings are
 * ranked (the BMW CAN path first, then `content://` URIs and `Can*` classes, then the rest), and the
 * box is allowed 28 lines of 140 characters so nothing that matters is cut.
 *
 * Nothing here touches Android: the classes are plain data and the formatting is plain Kotlin, so
 * the whole block can be checked without a head unit (see `McuProbeTest`). [McuProbe] beside it is
 * the part that talks to the system.
 */

/** One binder service the system holds whose name looks like a vehicle/CAN/MCU one. */
internal data class McuBinder(
    /** The name the service is registered under: `ts.MainUI`, `canbus`, … */
    val name: String,
    /** Its `IBinder.interfaceDescriptor`, or null when the binder refused to answer. */
    val descriptor: String?
)

/**
 * One content provider declared by the unit's package.
 *
 * [authority] is the half of a `content://` URI the box has to name: `content://com.ts.can/...`
 * only works from the authority up, and the class name alone does not say it.
 */
internal data class McuProvider(
    val name: String,
    val authority: String?
)

/**
 * One installed package whose name looks like the head unit's own software, and everything it
 * declares that could carry vehicle data.
 */
internal data class McuPackage(
    val pkg: String,
    val services: List<String> = emptyList(),
    val providers: List<McuProvider> = emptyList(),
    val receivers: List<String> = emptyList(),
    val actions: List<String> = emptyList()
) {
    /** `서비스 3·제공자 1·리시버 5·액션 12` — one line in the pinned box. */
    val counts: String
        get() = "서비스 ${services.size}·제공자 ${providers.size}·리시버 ${receivers.size}·" +
            "액션 ${actions.size}"

    /** True when the package declared nothing that could carry data — its name alone is enough. */
    val hasComponents: Boolean
        get() = services.isNotEmpty() || providers.isNotEmpty() || receivers.isNotEmpty()
}

/**
 * One broadcast action the temporary receiver heard, and what came with it.
 *
 * [count] matters: a CAN command that arrives three times in three seconds is a live channel; one
 * that arrives once is the battery broadcast every Android sends.
 */
internal data class McuHeard(
    val action: String,
    /** `cmd=1, speed=30` — at most four of the extras, as the sender wrote them. */
    val extras: String = "",
    val count: Int = 1
)

/**
 * One CAN-data file the unit keeps on shared storage, read without being changed.
 *
 * The unit's own DEX names `/storage/emulated/0/TsCarInfo/CanData.txt`, and a text file an MCU
 * writes is a far cheaper channel than a binder call — if it exists, its size and its last lines
 * are the answer to "what else can the MCU hand over".
 */
internal data class McuFile(
    val path: String,
    val exists: Boolean,
    val bytes: Long = 0L,
    /** The last few lines as read, clipped; empty when the file is missing or unreadable. */
    val lastLines: List<String> = emptyList(),
    /** Why it could not be read when it exists, or why the check failed. */
    val note: String? = null
) {
    /** `12,345 B`, `없음`, … */
    val sizeText: String
        get() = when {
            !exists -> note ?: "없음"
            bytes > 1024L * 1024L -> "%,.1f MB".format(bytes / 1024.0 / 1024.0)
            else -> "%,d B".format(bytes)
        }
}

/** Everything one press read. Every list is already capped by the probe. */
internal data class McuReport(
    val binder: List<McuBinder> = emptyList(),
    /** Why the binder list is empty, when it is: a refused hidden API, an exception, … */
    val binderNote: String? = null,
    val packages: List<McuPackage> = emptyList(),
    val packageNote: String? = null,
    /** Package name → the class/action strings found inside its APK's DEX, best first. */
    val dex: Map<String, List<String>> = emptyMap(),
    /** Package name → why its DEX was not read (`APK 읽기 실패`, `classes.dex 없음`, …). */
    val dexNote: Map<String, String> = emptyMap(),
    /** The actions the temporary receiver was registered for. */
    val actions: List<String> = emptyList(),
    /** What arrived on that receiver during the sniff window. */
    val received: List<McuHeard> = emptyList(),
    /** The CAN-data files that were looked for, in the order they were tried. */
    val files: List<McuFile> = emptyList(),
    /** The logcat lines that matched the vehicle/CAN tags. */
    val log: List<String> = emptyList(),
    val logNote: String? = null,
    /** Where the full report was written, when it could be written. */
    val savedTo: String? = null,
    val saveNote: String? = null,
    val seconds: Double = 0.0,
    /** `HH:mm` of the press, so two photographs can be told apart. */
    val at: String = "",
    val notes: List<String> = emptyList()
)

/**
 * The block's own formatting and matching rules, kept out of [McuProbe] so they can be checked on
 * the JVM. The pinned box holds the block; the log holds one item per line.
 */
internal object McuProbeText {

    /** The block's heading, the same words as the button. */
    const val HEAD = "올인원 MCU 탐지"

    /**
     * A summary line is clipped at this many characters, so one long name cannot push the rest out.
     * The box is 2560 px wide at 10 sp monospace, where 140 characters still fit.
     */
    const val MAX_LINE = 140

    /** The pinned box stops growing here; the rest is only in the log and the saved file. */
    const val MAX_SUMMARY_LINES = 28

    /** How many DEX hints one package names in the box (the full list goes to the log/file). */
    const val MAX_HINTS = 30

    /** How many log samples one block quotes. */
    const val MAX_LOG_SAMPLES = 2

    // ------------------------------------------------------------- matching ①

    /**
     * The service names worth looking at: `can|mcu|car|bmw|ts|xy|tw|obd|vehicle|wits|syu|shkj|forfan`.
     *
     * The pattern alone also catches services whose name merely carries the letters — `stats`
     * (`…ts`) and `carrier_config` (`car…`) are in every Android — so [NOISE_SERVICES] drops those
     * first, and the unit's own tokens are checked as name segments, not as substrings (`scan`
     * must not pass for `can`).
     */
    val SERVICE_PATTERN =
        Regex(
            "(^|[._-])(ts|can|mcu|car|bmw|shkj|forfan|xy|tw|wits|syu|obd|vehicle)",
            RegexOption.IGNORE_CASE
        )

    /**
     * AOSP services that carry one of the pattern's letters but are never the unit's software.
     * The v5.19 photograph is why this list exists: `batterystats`, `binder_calls_stats` and
     * `diskstats` took the first line of the box by matching `ts`.
     */
    val NOISE_SERVICES = listOf(
        "stats", "statsd", "batterystats", "batterymanager", "binder_calls_stats", "diskstats",
        "netstats", "procstats", "usagestats", "storagestats", "appops", "content_suggestions",
        "telecom", "telephony", "isub", "iphonesubinfo", "isms", "bluetooth_manager", "trust",
        "input_method", "shortcut", "mount", "print", "webviewupdate", "carrier_config",
        "activity", "activity_task", "package", "package_native", "window", "accessibility",
        "media.audio_flinger", "media.player", "media.camera", "media.sound_trigger_hw",
        "media_session", "media_projection", "audio", "power", "battery", "batteryproperties",
        "sensorservice", "input", "display", "surfaceflinger", "role", "deviceidle", "jobscheduler",
        "connectivity", "netpolicy", "netd", "wifi", "wifip2p", "wificond", "wifi_scan",
        "bluetooth", "location", "alarm", "search", "notification", "vibrator", "clipboard",
        "textservices", "uri_grants", "gfxinfo", "meminfo", "cpuinfo", "tracing", "autofill",
        "launcherapps", "restrictions", "crossprofileapps", "slice", "dropbox", "adbd",
        "dnsresolver", "installd", "storaged", "incident", "settings", "overlay", "permissionmgr",
        "device_policy", "device_identifiers", "recoverysystem", "secure_element", "consumer_ir",
        "country_detector", "ethernet", "iplocator", "ipsec", "network_management",
        "network_score", "network_stats", "nfctool", "otadexopt", "pinner", "radio", "rttmanager",
        "scheduling_policy", "serial", "servicediscovery", "statusbar", "tv_input", "uimode", "usb",
        "voiceinteraction", "servicemanager", "idmap", "hardware", "hid", "oem_lock", "bugreport",
        "looper_stats", "time_detector", "time_zone_detector", "usb_port", "storage_manager",
        "statscompanion", "telephony_ims", "telephony_registry", "thermalservice", "uimode"
    )

    /** Name segments that are the unit's own, whatever else the name contains. */
    private val UNIT_TOKENS = listOf(
        "ts", "can", "canbus", "mcu", "car", "carinfo", "wits", "syu", "shkj", "forfan", "bmw",
        "obd", "vehicle", "xy", "tw"
    )

    /** Segment prefixes that belong to the unit: `canbus`, `can_service`, `mcu_…`. */
    private val UNIT_PREFIXES = listOf(
        "can", "mcu", "carinfo", "car", "wits", "syu", "shkj", "forfan", "bmw", "obd", "vehicle"
    )

    /** The prefixes whose services are the unit's own, so they are listed first. */
    private val STRONG_PREFIXES =
        listOf("ts.", "ts_", "can", "mcu", "forfan", "shkj", "syu", "wits", "bmw", "car", "obd")

    /**
     * The package-name keys of requirement ②: `ts`, `can`, `mcu`, `carinfo`, `shkj`, `forfan`, `bmw`,
     * `xy`, `tw`, `syu`, `wits`.
     *
     * They are matched against the package name's **dot segments**, not the whole string: a bare
     * `ts`/`tw`/`xy` searched as a substring matches half the Play Store (`settings`, `twitch`).
     * A segment equal to the key always matches; a key of three letters or more also matches inside
     * a longer segment (`carinfo`, `bmwf07launcher`).
     */
    val PACKAGE_KEYS =
        listOf("ts", "can", "mcu", "carinfo", "shkj", "forfan", "bmw", "xy", "tw", "syu", "wits")

    /** True when a binder service name belongs in the report (requirement ①). */
    fun matchesService(name: String): Boolean {
        val lower = name.lowercase(Locale.US)
        // AOSP first: `carrier_config` carries `car` and `batterystats` carries `ts`, and neither is
        // the unit. The unit's own names never collide with this list.
        val segments = lower.split('.', '_', '-')
        val noise = NOISE_SERVICES.any { noise ->
            lower == noise || lower.startsWith("$noise.")
        }
        if (noise) return false
        if (segments.any { it in UNIT_TOKENS }) return true
        if (segments.any { segment -> UNIT_PREFIXES.any { segment.startsWith(it) } }) return true
        return SERVICE_PATTERN.containsMatchIn(lower)
    }

    /** Sorts services so the unit's own (`ts.`, `can…`, `mcu…`) come before a stray match. */
    fun serviceOrder(name: String): Int {
        val lower = name.lowercase(Locale.US)
        return if (STRONG_PREFIXES.any { lower.startsWith(it) }) 0 else 1
    }

    // ------------------------------------------------------------- matching ②

    /** True when an installed package name belongs in the report (requirement ②). */
    fun matchesPackage(pkg: String): Boolean {
        val segments = pkg.lowercase(Locale.US).split('.')
        for (key in PACKAGE_KEYS) {
            for (segment in segments) {
                if (segment == key) return true
                if (key.length >= 3 && segment.contains(key)) return true
            }
        }
        return false
    }

    // ------------------------------------------------------------- matching ③

    /** DEX strings whose presence marks a class or an action as a vehicle-data candidate. */
    val DEX_CLASS_KEYS = listOf("com.ts.can.", "CanData", "CanBus")

    /**
     * Short words that name a value. They are matched as capitalised tokens only
     * (`CanOilTemp`, `SpeedKph`, `GearPos`, `FuelLevel`) and case-sensitively, so a lowercase word
     * such as `coil` or `refuel` does not pass, while a compound name still does.
     */
    val DEX_WORD_PATTERN = Regex(
        "(Speed|SPEED|Rpm|RPM|Oil|OIL|Fuel|FUEL|Gear|GEAR|Tpms|TPMS|Door|DOOR|Temp|TEMP)"
    )

    /** Framework namespaces: a hint from one of these is in every Android app, not in this unit. */
    private val FRAMEWORK_PREFIXES = listOf(
        "android.", "java.", "javax.", "kotlin.", "kotlinx.", "androidx.", "dalvik.", "com.google.",
        "com.android.", "org.json.", "org.xml.", "org.w3c.", "sun.", "libcore.", "junit."
    )

    /**
     * The bare `ACTION_*` constants of `View`, `Intent` and accessibility. The v5.19 photograph
     * showed the box filled with `ACTION_ARGUMENT_EXTEND_SELECTION_BOOLEAN`,
     * `ACTION_ACCESSIBILITY_FOCUS` and `ACTION_DOWN` — all of them are in every app, none of them
     * carries a CAN frame.
     */
    private val VIEW_CONSTANTS = setOf(
        "ACTION_DOWN", "ACTION_UP", "ACTION_MOVE", "ACTION_CANCEL", "ACTION_OUTSIDE",
        "ACTION_POINTER_DOWN", "ACTION_POINTER_UP", "ACTION_HOVER_MOVE", "ACTION_HOVER_ENTER",
        "ACTION_HOVER_EXIT", "ACTION_SCROLL", "ACTION_MASK", "ACTION_ACCESSIBILITY_FOCUS",
        "ACTION_CLEAR_ACCESSIBILITY_FOCUS", "ACTION_CLICK", "ACTION_COPY", "ACTION_CUT",
        "ACTION_PASTE", "ACTION_SELECT_ALL", "ACTION_VIEW", "ACTION_EDIT", "ACTION_PICK",
        "ACTION_CHOOSER", "ACTION_MAIN", "ACTION_SEND", "ACTION_CALL", "ACTION_DIAL",
        "ACTION_CLOSE_SYSTEM_DIALOGS", "ACTION_BIND_SIDE_CHANNEL", "ACTION_CALL_CHANGED",
        "ACTION_BLUETOOTH_CALL_LOG", "ACTION_CLEAR_FOCUS", "ACTION_CLEAR_SELECTION",
        "ACTION_SCREEN_ON", "ACTION_SCREEN_OFF", "ACTION_BATTERY_CHANGED", "ACTION_BOOT_COMPLETED",
        "ACTION_TIME_TICK", "ACTION_TIME_CHANGED", "ACTION_PACKAGE_ADDED",
        "ACTION_PACKAGE_REMOVED", "ACTION_USER_PRESENT", "ACTION_CONFIGURATION_CHANGED"
    )

    /**
     * The characters a DEX string may start or end with while still being a name — the vendor's own
     * log tags are padded (`*****Study*****`), and the padding is not part of the name.
     */
    private const val PADDING = "*=#~_|!@$%^&+"

    /** One ranked DEX string: the name as it should be shown, and how much it matters. */
    data class DexCandidate(val text: String, val score: Int)

    /**
     * The DEX string as a report candidate, or null when it is not one.
     *
     * `Lcom/ts/can/CanData;` arrives as a type descriptor and is normalised to `com.ts.can.CanData`;
     * a path or a URI is kept **as written**, because `/storage/emulated/0/TsCarInfo/CanData.txt`
     * and `content://com.ts.can/...` lose their meaning when the slashes become dots (v5.19 wrote
     * that path as `.storage.emulated.0.TsCarInfo.CanData.txt`).
     *
     * [score] is the order the box shows them in: the BMW CAN path (`zmyt`, `CanBm`,
     * `com.ts.can.bmw`) first, then the shared-storage paths and `content://` authorities, then
     * `com.ts.can.*` / `Can*` classes, then other `com.ts.*` names, then value words. 0 keeps it out.
     */
    fun dexCandidate(raw: String): DexCandidate? {
        if (raw.length < 4 || raw.length > 200) return null
        if (raw.any { it < ' ' || it > '~' }) return null
        if (raw.any { it == ' ' || it == '\t' || it == '\u0000' }) return null
        var text = raw.trim { it in PADDING }
        if (text.length < 4) return null
        // A star left inside is a padded tag (`*****Study*****nTpmsType==`), not a name.
        if (text.contains('*')) return null
        if (text.startsWith("[")) return null
        // A type descriptor is `Lcom/ts/can/CanData;`: the `L` and `;` are the DEX's delimiters.
        if (text.startsWith("L") && text.endsWith(";") && text.length > 4) {
            text = text.substring(1, text.length - 1)
        }
        if (text.endsWith(";") || text.endsWith("(")) return null
        val isPath = text.startsWith("/") || text.contains("://")
        if (!isPath) text = text.replace('/', '.')
        text = text.trimEnd('.')
        if (text.length < 4) return null
        // A signature, a tuple or a comparison is not a name.
        if (text.any { it in "(){}<>,;'\"|\\`=" }) return null
        val lower = text.lowercase(Locale.US)
        if (FRAMEWORK_PREFIXES.any { lower.startsWith(it) }) return null
        val bare = text.substringAfterLast('.')
        if (VIEW_CONSTANTS.contains(bare)) return null
        if (bare.startsWith("ACTION_ARGUMENT_")) return null
        if (text == bare && bare.startsWith("ACTION_") && !isCanAction(bare)) return null
        val score = scoreOf(lower, text, bare, isPath)
        return if (score > 0) DexCandidate(text, score) else null
    }

    /** The hint text only — kept for the tests and for callers that do not rank. */
    fun dexHint(raw: String): String? = dexCandidate(raw)?.text

    /**
     * A bare `ACTION_*` string that names a CAN command (`ACTION_CAN_LAUNCHER_CMD`,
     * `ACTION_CAN_SPEECH_CMD`). Another brand's constant (`ACTION_BAIC_YUANBAO_CMD`) is not this
     * car and is dropped with the rest.
     */
    fun isCanAction(constant: String): Boolean {
        if (!constant.startsWith("ACTION_")) return false
        // Whole uppercase segments only: `ACTION_DRAG_CANCEL` carries `CANCEL`, not `CAN`.
        val segments = constant.removePrefix("ACTION_").uppercase(Locale.US).split('_')
        return segments.any {
            it in setOf(
                "CAN", "CANBUS", "MCU", "CAR", "LAUNCHER", "SPEECH", "TPMS", "GEAR", "FUEL",
                "DOOR", "OIL", "TEMP"
            )
        }
    }

    private fun scoreOf(lower: String, text: String, bare: String, isPath: Boolean): Int {
        if (lower.contains("zmyt")) return 100
        if (lower.contains("can.bmw") || lower.contains("canbm")) return 96
        if (isPath) {
            // A path is worth the top of the box only when it names the unit's own data: the
            // vendor's DEX also carries every Android runtime path (`/proc/self/fd/`,
            // `http://schemas.android.com/…`), and those were never the answer.
            return when {
                lower.contains("tscarinfo") || lower.contains("candata") || lower.contains("mcu") ||
                    lower.contains("can") || lower.contains("car") || lower.contains("bmw") -> 90
                else -> 0
            }
        }
        if (lower.startsWith("com.ts.can.")) return 84
        if (lower.contains("canjni") || lower.contains("candata") || lower.contains("caninfo") ||
            lower.contains("canbus") || lower.contains("can_data")
        ) return 80
        if (lower.startsWith("com.ts.main.") || lower.startsWith("com.ts.mcu.")) return 74
        if (CAN_COMMAND_WORD.containsMatchIn(lower)) return 70
        if (lower.startsWith("com.ts.")) return 62
        if (MCU_WORD.containsMatchIn(text)) return 58
        if (bare.startsWith("ACTION_") && isCanAction(bare)) return 55
        if (text.contains('.') && text.contains("ACTION_")) return 50
        if (DEX_WORD_PATTERN.containsMatchIn(text)) return 40
        return 0
    }

    /** `ACTION_CAN…` as a word of its own — `TRANSACTION_cancel` is not one of these. */
    private val CAN_COMMAND_WORD = Regex("(?<![a-z])action_can")

    /** `McuData`, `…mcu…` as a name of its own, not the `MCU` inside another word. */
    private val MCU_WORD = Regex("(?<![A-Za-z])Mcu[A-Z]|(?<![A-Za-z])Mcu$")

    /** True when [raw] is a bare CAN command constant the sniff should listen for. */
    fun shortAction(raw: String): String? {
        if (raw.length < 10 || raw.length > 48) return null
        if (!raw.startsWith("ACTION_")) return null
        if (!raw.all { it == '_' || it in 'A'..'Z' || it in '0'..'9' }) return null
        return if (isCanAction(raw)) raw else null
    }

    /**
     * The log lines that belong in the report: the brief's `Can|MCU|MainUI|Speed|Rpm|CarInfo|YX-BMW`
     * matched as words, because a bare `can` is in every Android log line ("cannot", "scan").
     */
    fun matchesLogLine(line: String): Boolean = LOG_PATTERN.containsMatchIn(line)

    /**
     * A log line's value: one that carries the CAN path (`zmyt`, `CanData`, `TsCarInfo`, `CAN`) is
     * worth more than a `DisplayPolicy` line that merely mentions `com.ts.MainUI` — the v5.19
     * photograph was full of those.
     */
    fun logLineScore(line: String): Int = when {
        line.contains("zmyt", ignoreCase = true) -> 4
        line.contains("CanData", ignoreCase = true) ||
            line.contains("TsCarInfo", ignoreCase = true) -> 3
        LOG_CAN_PATTERN.containsMatchIn(line) -> 2
        else -> 1
    }

    /**
     * A DEX string that could be an intent action, so the platform can be asked whether a receiver
     * of the package really answers it.
     *
     * A `PackageInfo` carries no intent filters on Android (they surface only on a `ResolveInfo`),
     * so the actions have to come from somewhere and be confirmed by the platform. The candidates
     * are the strings that look like `com.ts.can.action.CAN_DATA`, and the confirmation is
     * `queryBroadcastReceivers` — a wrong guess costs one binder call and never reaches the report.
     */
    fun actionCandidate(raw: String): String? {
        if (raw.length < 10 || raw.length > 180) return null
        if (raw.any { it == ' ' || it == ';' || it == '\n' || it == '\t' || it == '/' }) return null
        if (!raw.contains('.')) return null
        val lower = raw.lowercase(Locale.US)
        if (!raw.contains("ACTION") && !lower.contains(".action")) return null
        if (raw.any { it in "()[]," }) return null
        if (raw.endsWith(".java") || raw.endsWith(".kt") || raw.endsWith(".xml")) return null
        if (lower.startsWith("android.") || lower.startsWith("androidx.") ||
            lower.startsWith("java.") || lower.startsWith("kotlin.")
        ) return null
        return raw
    }

    private val LOG_PATTERN = Regex(
        "(?<![A-Za-z])(CAN|Can|canbus|CanBus|MCU|MainUI|Speed|SPEED|Rpm|RPM|CarInfo|YX-BMW|zmyt)" +
            "(?![a-z])"
    )

    private val LOG_CAN_PATTERN = Regex("(?<![A-Za-z])(CAN|Can|CanData|zmyt|MCU)(?![a-z])")

    // ----------------------------------------------------------- formatting

    /** The component name with the package prefix shortened: `com.ts.can.CanService` → `.can.CanService`. */
    fun shortComponent(name: String, pkg: String): String = when {
        name.startsWith("com.ts.") -> name.substring("com.ts".length)
        name == pkg -> name
        name.startsWith("$pkg.") -> "." + name.substring(pkg.length + 1)
        else -> name
    }

    /** The whole block as the pinned box shows it. */
    fun summary(report: McuReport): String {
        val box = Box(MAX_SUMMARY_LINES)

        val head = StringBuilder(HEAD)
        if (report.at.isNotBlank()) head.append(" · ").append(report.at)
        head.append(" · ").append("%.1f초".format(report.seconds))
        box.add(head.toString())
        box.add(
            "수: 바인더 ${report.binder.size} · 패키지 ${report.packages.size} · " +
                "등록 액션 ${report.actions.size} · 방송 ${report.received.size}종 · " +
                "로그 ${report.log.size}"
        )

        // ① binder services, noise already gone
        box.addAll(wrap("바인더: ", binderItems(report), maxLines = 2))

        // ② every package name, not `외 15개`
        if (report.packages.isEmpty()) {
            box.add("패키지: " + (report.packageNote ?: "없음"))
        } else {
            box.addAll(
                wrap(
                    "패키지(${report.packages.size}): ",
                    report.packages.map { it.pkg },
                    maxLines = 3
                )
            )
        }

        // ②b what com.ts.MainUI really declares — services, the provider's authority, receivers
        box.addAll(componentLines(report, 8))

        // ③ the DEX, BMW CAN path first — at least three lines even when the components are many
        val dexBudget = minOf(6, box.remaining - 5).coerceAtLeast(3)
        for (line in dexLines(report, dexBudget)) box.add(line)

        // ④ the CAN-data file the vendor's own DEX names
        for (line in fileLines(report)) box.add(line)

        // ⑤ the three seconds of broadcast, with the extras that came with them
        val heardPrefix = "방송: " + receivedHead(report) +
            (if (report.received.isEmpty()) "" else " · ")
        box.addAll(wrap(heardPrefix, heardItems(report), maxLines = 2))

        // ⑥ the log lines that carry the CAN path
        for (line in logLines(report)) box.add(line)

        report.savedTo?.let { box.add("저장: $it") }
        report.saveNote?.let { box.add("저장 실패: $it") }
        report.notes.forEach { box.add("※ $it") }
        return box.text()
    }

    /** One item per log line — the long form of the block, kept in `ObdLog` and the saved file. */
    fun detail(report: McuReport): List<String> {
        val out = ArrayList<String>()
        out.add("%s 시작 · %.1f초 · 등록 액션 %d".format(HEAD, report.seconds, report.actions.size))
        for (hit in report.binder) {
            out.add("MCU 바인더 ${hit.name} → ${hit.descriptor ?: "(디스크립터 없음)"}")
        }
        report.binderNote?.let { out.add("MCU 바인더 없음: $it") }
        for (pkg in report.packages) {
            out.add("MCU 패키지 ${pkg.pkg} · ${pkg.counts}")
            for (action in pkg.actions) out.add("MCU 액션 ${pkg.pkg} $action")
            for (service in pkg.services) out.add("MCU 서비스 ${pkg.pkg} $service")
            for (provider in pkg.providers) {
                out.add("MCU 제공자 ${pkg.pkg} ${provider.name} authority=${provider.authority ?: "-"}")
            }
            for (receiver in pkg.receivers) out.add("MCU 리시버 ${pkg.pkg} $receiver")
        }
        report.packageNote?.let { out.add("MCU 패키지 없음: $it") }
        for ((pkg, hints) in report.dex) {
            out.add("MCU DEX $pkg · ${hints.size}개 후보")
            for (hint in hints) out.add("MCU DEX $pkg $hint")
        }
        for ((pkg, note) in report.dexNote) out.add("MCU DEX $pkg 읽지 못함: $note")
        for (file in report.files) {
            out.add("MCU 파일 ${file.path} · ${file.sizeText}")
            for (line in file.lastLines) out.add("MCU 파일 ${file.path} | $line")
            file.note?.takeIf { file.exists }?.let { out.add("MCU 파일 ${file.path} 읽기 실패: $it") }
        }
        for (action in report.actions) out.add("MCU 방송 등록 $action")
        for (hit in report.received) {
            out.add("MCU 방송 수신 ${hit.action} ×${hit.count} ${hit.extras}".trimEnd())
        }
        for (line in report.log) out.add("MCU 로그 $line")
        report.logNote?.let { out.add("MCU 로그 없음: $it") }
        report.savedTo?.let { out.add("MCU 저장 $it") }
        return out
    }

    private fun binderItems(report: McuReport): List<String> {
        if (report.binder.isEmpty()) {
            return listOf(report.binderNote?.let { "없음 ($it)" } ?: "없음")
        }
        return report.binder.map { hit ->
            if (hit.descriptor.isNullOrBlank()) hit.name else "${hit.name} (${hit.descriptor})"
        }
    }

    /**
     * The component names of the unit's packages, `com.ts.MainUI` first.
     *
     * The package's own prefix is shortened (`.can.CanService`), the provider keeps its authority
     * because that is the half a `content://` URI needs, and every list is wrapped rather than cut,
     * so a package with sixteen services still shows them.
     */
    private fun componentLines(report: McuReport, budget: Int): List<String> {
        if (budget <= 0) return emptyList()
        val out = ArrayList<String>()
        val packages = report.packages.filter { it.hasComponents || it.actions.isNotEmpty() }
        // One line is kept for the `외 N개` note when not every package fits.
        val limit = if (packages.size > 1) (budget - 1).coerceAtLeast(1) else budget
        for ((index, pkg) in packages.withIndex()) {
            if (out.size >= limit) break
            if (index > 0) {
                // The other packages get one line each: their counts and the first names, because a
                // line each would be eighteen lines and the DEX would never be reached.
                val names = (pkg.services + pkg.receivers).take(4)
                    .map { shortComponent(it, pkg.pkg) }
                out.add(
                    clip(
                        "▫ ${pkg.pkg} · ${pkg.counts}" +
                            if (names.isEmpty()) "" else ": " + names.joinToString(", ")
                    )
                )
                continue
            }
            out.add("▣ ${pkg.pkg} · ${pkg.counts}")
            if (pkg.services.isNotEmpty() && out.size < limit) {
                out.addAll(
                    wrap(
                        "  서비스: ",
                        pkg.services.map { shortComponent(it, pkg.pkg) },
                        maxLines = minOf(3, limit - out.size)
                    )
                )
            }
            if (pkg.providers.isNotEmpty() && out.size < limit) {
                out.addAll(
                    wrap(
                        "  제공자: ",
                        pkg.providers.map { provider ->
                            val authority = provider.authority ?: "-"
                            "${shortComponent(provider.name, pkg.pkg)} → content://$authority"
                        },
                        maxLines = minOf(1, limit - out.size)
                    )
                )
            }
            if (pkg.receivers.isNotEmpty() && out.size < limit) {
                out.addAll(
                    wrap(
                        "  리시버: ",
                        pkg.receivers.map { shortComponent(it, pkg.pkg) },
                        maxLines = minOf(1, limit - out.size)
                    )
                )
            }
            if (pkg.actions.isNotEmpty() && out.size < limit) {
                out.addAll(wrap("  액션: ", pkg.actions, maxLines = minOf(1, limit - out.size)))
            }
        }
        val shown = out.count { it.startsWith("▣") || it.startsWith("▫") }
        val left = packages.size - shown
        if (left > 0) out.add("  … 컴포넌트가 있는 패키지 외 ${left}개 (로그에 전체)")
        return out
    }

    /**
     * The DEX hints, most important first: a `★ BMW CAN` line carries everything from
     * `com.ts.can.bmw.zmyt` / `CanBm` whatever the package called it, and the ranked list below it
     * carries the rest — the CAN-data path, `content://` URIs, `com.ts.can.*` classes and the
     * `ACTION_CAN_*` commands.
     */
    private fun dexLines(report: McuReport, budget: Int): List<String> {
        if (budget <= 0) return emptyList()
        if (report.dex.isEmpty()) {
            if (report.dexNote.isEmpty()) return emptyList()
            return listOf(
                "DEX: " + report.dexNote.entries.joinToString(" · ") { "${it.key} ${it.value}" }
            )
        }
        val out = ArrayList<String>()
        for ((pkg, hints) in report.dex.entries.take(2)) {
            if (out.size >= budget) break
            val bmw = hints.filter { isBmwCan(it) }
            val rest = hints.filterNot { isBmwCan(it) }
            if (bmw.isNotEmpty() && out.size < budget) {
                out.addAll(wrap("★ BMW CAN(zmyt): ", bmw, maxLines = minOf(2, budget - out.size)))
            }
            if (rest.isNotEmpty() && out.size < budget) {
                out.addAll(
                    wrap(
                        "DEX $pkg (${hints.size}개): ",
                        rest,
                        maxLines = minOf(4, budget - out.size)
                    )
                )
            }
        }
        return out
    }

    /** A DEX hint on the car's own CAN path: `com.ts.can.bmw.zmyt.CanBmw…`, `CanBm…`, `…can.bmw…`. */
    fun isBmwCan(hint: String): Boolean {
        val lower = hint.lowercase(Locale.US)
        return lower.contains("zmyt") || lower.contains("canbm") || lower.contains("can.bmw")
    }

    private fun fileLines(report: McuReport): List<String> {
        val first = report.files.firstOrNull() ?: return emptyList()
        val out = ArrayList<String>()
        if (!first.exists) {
            out.add("CanData.txt: ${first.path} · ${first.sizeText}")
            return out
        }
        out.add("CanData.txt: ${first.path} · ${first.sizeText}")
        if (first.lastLines.isNotEmpty()) {
            out.add("  마지막: " + first.lastLines.joinToString(" | "))
        }
        first.note?.let { out.add("  읽기 실패: $it") }
        return out
    }

    private fun receivedHead(report: McuReport): String {
        if (report.actions.isEmpty()) return "등록할 액션 없음"
        if (report.received.isEmpty()) return "등록 ${report.actions.size}개 · 수신 없음"
        return "등록 ${report.actions.size}개 · 수신 ${report.received.size}종"
    }

    private fun heardItems(report: McuReport): List<String> {
        if (report.received.isEmpty()) return emptyList()
        return report.received.map { hit ->
            val times = if (hit.count > 1) " ×${hit.count}" else ""
            val extras = if (hit.extras.isBlank()) "" else " {${hit.extras}}"
            "${hit.action}$times$extras"
        }
    }

    private fun logLines(report: McuReport): List<String> {
        if (report.log.isEmpty()) {
            val note = report.logNote ?: "해당 줄 없음"
            return listOf("로그: $note")
        }
        val best = report.log.sortedByDescending { logLineScore(it) }
            .take(MAX_LOG_SAMPLES)
            .map { "로그: " + clip(it, MAX_LINE - 5) }
        return best
    }

    /** One line, clipped with an ellipsis so the box keeps its shape. */
    fun clip(line: String, max: Int = MAX_LINE): String =
        if (line.length <= max) line else line.take(max - 1) + "…"

    /**
     * Packs [items] into at most [maxLines] lines of [MAX_LINE] characters, comma-separated after
     * [prefix]; what does not fit is counted as `…, 외 N` on the last line rather than vanishing
     * without a trace.
     */
    fun wrap(prefix: String, items: List<String>, maxLines: Int): List<String> {
        if (items.isEmpty() || maxLines <= 0) return emptyList()
        val out = ArrayList<String>()
        val indent = " ".repeat(minOf(prefix.length, 10))
        var index = 0
        while (index < items.size && out.size < maxLines) {
            val head = if (out.isEmpty()) prefix else indent
            val builder = StringBuilder(head)
            while (index < items.size) {
                val piece = if (builder.length == head.length) items[index] else ", " + items[index]
                if (builder.length + piece.length > MAX_LINE) break
                builder.append(piece)
                index++
            }
            if (builder.length == head.length) {
                // One item longer than the whole line: it is shown clipped and counts as shown.
                builder.append(clip(items[index], MAX_LINE - head.length))
                index++
            }
            out.add(clip(builder.toString()))
        }
        val rest = items.size - index
        if (rest > 0) {
            val suffix = " …외 ${rest}개"
            val last = out.last()
            val room = MAX_LINE - suffix.length
            out[out.lastIndex] = (if (last.length > room) last.take(room - 1) + "…" else last) + suffix
        }
        return out
    }

    /** The pinned box's lines, bounded in one place. */
    private class Box(private val max: Int) {
        private val lines = ArrayList<String>()

        val remaining: Int get() = max - lines.size

        fun add(line: String) {
            if (lines.size < max) lines.add(clip(line))
        }

        fun addAll(items: List<String>) {
            for (item in items) add(item)
        }

        fun text(): String = lines.joinToString("\n")
    }
}
