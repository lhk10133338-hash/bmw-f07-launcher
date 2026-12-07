package com.hyteck.bmwf07launcher.mcu

import java.util.Locale

/**
 * v5.21–v5.23 (2026-12-07) — what the `올인원 MCU 탐지` press read, and how it is written down.
 *
 * v5.22 answers the question v5.21 opened: the unit's `TsCarService` binds in 36 ms and reports
 * `com.ts.tsspeechlib.car.ITsSpeechCar`, so what is behind that binder? [McuAidl] reads the
 * interface's every method out of the vendor's DEX (with the `TRANSACTION_` number each one is
 * called by) and then calls the strictly read-only ones once. The box therefore leads with that
 * method list and the values it returned — ① and ② — before the v5.21 evidence (the other AIDL
 * surfaces, `com.ts.car.client`'s components, MainUI's own AIDL, the bind results) and the v5.20
 * report below it.
 *
 * ## v5.23 — the values the unit actually answers
 *
 * The car's own press returned one value out of twenty-nine methods: the vendor spells its getters
 * `GetSpeed`, `GetOilLeftOver`, `GetCarDoorInfo` and returns `int[]` from three of them, which the
 * v5.22 filter (lower-case `get`/`is`, primitive or `String`) could not match. [McuAidl] now reads
 * either case and `int[]`, and this file writes what came back — ③ lists the vehicle words of every
 * *other* interface the bound services expose, because the brief's next question is where rpm, gear,
 * fuel, doors and TPMS live outside `ITsSpeechCar`. A call carries its interface ([McuCall.iface])
 * now that one press asks the getters behind four services.
 *
 * The unit is a **Topway** one (`com.ts.MainUI`, `G6BMW.230707(W)`, `YX-BMW-GD-2(TS:176,0)`), and
 * the car's own CAN software inside it names its BMW path `com.ts.can.bmw.zmyt.CanBm…`. The v5.19
 * press proved the unit hands all of that over (16 services, 1 provider, 3 receivers, its
 * `classes.dex`, its logcat), but the pinned box cut the answer into `외 15개` and filled its first
 * lines with AOSP statistics services and Android's touch constants. v5.20 keeps the same read-only
 * probe and fixes only what is written down: noise is filtered where it is matched, DEX strings are
 * ranked (the BMW CAN path first, then `content://` URIs and `Can*` classes, then the rest), and the
 * box is allowed enough lines that nothing that matters is cut.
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
    val actions: List<String> = emptyList(),
    /** v5.21: the screens the package opens — `com.ts.car.client` is a client app, so it has one. */
    val activities: List<String> = emptyList()
) {
    /** `서비스 3·제공자 1·리시버 5·액션 12` — one line in the pinned box. */
    val counts: String
        get() = "서비스 ${services.size}·제공자 ${providers.size}·리시버 ${receivers.size}·" +
            "액션 ${actions.size}" +
            if (activities.isEmpty()) "" else "·액티비티 ${activities.size}"

    /** True when the package declared nothing that could carry data — its name alone is enough. */
    val hasComponents: Boolean
        get() = services.isNotEmpty() || providers.isNotEmpty() || receivers.isNotEmpty() ||
            activities.isNotEmpty()
}

/**
 * v5.21 — one `bindService` attempt against one of the unit's own services.
 *
 * This is the whole answer to *"이거 할 수는 있는 거니?"*: a vendor service a second app may bind is a
 * channel this launcher can use, and one the platform refuses (`not exported from uid …`, a missing
 * signature permission, `bindService=false`) is a wall. Nothing is read from the service and nothing
 * is sent: the connection is opened, its `IBinder.interfaceDescriptor` is written down, and it is
 * unbound in the same breath.
 */
internal data class McuBind(
    /** The service class as the unit declares it: `com.ts.tsspeechlib.car.TsCarService`. */
    val cls: String,
    /** True when the platform connected and handed a binder. */
    val bound: Boolean,
    /** `IBinder.getInterfaceDescriptor()` of the connected binder, when it answered. */
    val descriptor: String? = null,
    /** Why it did not connect: `bindService=false`, a `SecurityException`'s message, `800ms 무응답`. */
    val reason: String? = null,
    /** How long the attempt took. */
    val ms: Long = 0L
) {
    /** `성공 com.ts.car.ICarService` / `거부 not exported from uid 10123` — one line in the box. */
    val verdict: String
        get() = if (bound) {
            "성공 " + (descriptor?.takeIf { it.isNotBlank() } ?: "(디스크립터 없음)")
        } else {
            "거부 " + (reason?.takeIf { it.isNotBlank() } ?: "이유 없음")
        }
}

/**
 * v5.22 — one method of the unit's own AIDL interface, as its DEX declares it.
 *
 * [transaction] is the number the matching `$Stub` keeps in `TRANSACTION_<name>`, which is the code
 * a `transact` call has to carry; without it the method is known by name only.
 */
internal data class McuAidlMethod(
    val name: String,
    val ret: String,
    val params: List<String> = emptyList(),
    val transaction: Int? = null
) {
    /** `getCarSpeed():int`, `isDoorOpen(int):boolean` — parameters and return type as declared. */
    val signature: String
        get() = name + "(" + params.joinToString(",") { McuAidl.short(it) } + "):" +
            McuAidl.short(ret)

    /** True only for a method this probe may call (see [McuAidl.isReadOnly]). */
    val readOnly: Boolean
        get() = McuAidl.isReadOnly(name, ret, params)

    /** `1 getCarSpeed():int` — the transaction number first, `?` when the stub did not say. */
    val display: String
        get() = (transaction?.toString() ?: "?") + " " + signature
}

/**
 * v5.22 — one AIDL interface the unit's APK carries: its methods, and whether the compiler's
 * `$Stub`/`$Stub$Proxy` were in the same DEX (which is what proves it is a real AIDL and not a
 * class that merely starts with `I`).
 */
internal data class McuAidlInterface(
    /** The interface as the DEX names it: `com.ts.tsspeechlib.car.ITsSpeechCar`. */
    val name: String,
    /** The package whose APK it was read from. */
    val pkg: String = "",
    val methods: List<McuAidlMethod> = emptyList(),
    val stub: Boolean = false,
    val proxy: Boolean = false,
    /** Why the interface carries no methods, when it carries none. */
    val note: String? = null
) {
    /** `ITsSpeechCar` — the half the box can afford to print. */
    val simple: String get() = name.substringAfterLast('.')

    /** The methods this probe is allowed to call. */
    val readOnly: List<McuAidlMethod> get() = methods.filter { it.readOnly }

    /** The methods whose `TRANSACTION_` constant the stub carried. */
    val numbered: List<McuAidlMethod> get() = methods.filter { it.transaction != null }
}

/**
 * v5.22 — one read-only binder call and what came back.
 *
 * [method] is the signature, [code] the transaction number it was sent as, [value] the reply as a
 * string. A refused or unanswered call keeps its [note] instead (`값 없음`, `500ms 무응답`, the
 * service's own exception message), because "the unit would not answer" is an answer too.
 */
internal data class McuCall(
    val method: String,
    val code: Int,
    val value: String = "",
    val ok: Boolean = false,
    val ms: Long = 0L,
    val note: String? = null,
    /**
     * v5.23: the interface the value came from (`ITsSpeechFunction`). v5.22 called one interface, so
     * the signature alone identified the call; one press now asks the getters behind four services,
     * and two of them can have a `GetSpeed`.
     */
    val iface: String = ""
) {
    /** `getCarSpeed():int=118` / `getCarSpeed():int(실패: 500ms 무응답)` — one item, no interface. */
    val valueItem: String
        get() = if (ok) "$method=$value" else "$method(실패: ${note ?: "-"})"

    /**
     * `ITsSpeechCar.getCarSpeed():int=0` — one item in the box. The interface prefix appears only
     * when the call carries one, so a value read from a single interface reads as it did before;
     * in a grouped line the interface is named once and [valueItem] is what follows it.
     */
    val display: String
        get() = (if (iface.isNotBlank()) iface.substringAfterLast('.') + "." else "") + valueItem
}

/**
 * v5.21 — what one package's DEX says about its **AIDL surface** and its **vehicle-data API**.
 *
 * `com.ts.car.client` is the unit's own client for the MCU software, so its DEX carries the interface
 * it binds (`…ITsCarService$Stub`) and the methods it calls for speed, gear, fuel and the rest. Where
 * those names exist but the bind is refused, the wall is a permission or `exported` flag — a
 * different answer from "the unit keeps it all inside `MainUI`".
 */
internal data class McuProfile(
    /** AIDL surfaces: `com.ts.tsspeechlib.car.ITsCarService$Stub`, `…$Stub$Proxy`, `…ICan`. */
    val aidl: List<String> = emptyList(),
    /** Vendor service classes the DEX names (`TsCarService`, `CanDataLogService`, …). */
    val services: List<String> = emptyList(),
    /** Vehicle-data method/field names, most useful first (`getSpeed`, `CanData`, `GearPos`, …). */
    val api: List<String> = emptyList(),
    /** Dotted action strings found beside them (`com.ts.can.ACTION_CAN_DATA`). */
    val actions: List<String> = emptyList(),
    /** Why nothing was found, when nothing was. */
    val note: String? = null
) {
    val isEmpty: Boolean
        get() = aidl.isEmpty() && services.isEmpty() && api.isEmpty() && actions.isEmpty()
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
    /** Package name → its AIDL surface and vehicle-data API, from the same DEX walk (v5.21). */
    val profiles: Map<String, McuProfile> = emptyMap(),
    /** v5.22: the unit's AIDL interfaces, read from its DEX as classes — `ITsSpeechCar` first. */
    val aidl: List<McuAidlInterface> = emptyList(),
    /** v5.22: why no AIDL interface was read, when none was. */
    val aidlNote: String? = null,
    /** v5.22: what the read-only getters of the bound interface returned. */
    val calls: List<McuCall> = emptyList(),
    /** v5.22: why no getter was called (no bind, a descriptor mismatch, nothing read-only…). */
    val callNote: String? = null,
    /** The `bindService` attempts, one per service the brief named (v5.21). */
    val binds: List<McuBind> = emptyList(),
    /** Why no bind was attempted, when none was. */
    val bindNote: String? = null,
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
) {
    /**
     * The one-line answer the user asked for: whether an outside app (this launcher, SystemUID
     * included) may bind the unit's own service and read the car's data from it.
     *
     * Three cases, and they are different answers: a connection (possible), a refusal while
     * `com.ts.car.client`'s own DEX carries the AIDL (possible in principle, blocked by a permission
     * or `exported` flag), and a refusal with no AIDL anywhere (the unit keeps it to itself).
     */
    val verdict: String
        get() {
            if (binds.isEmpty()) return bindNote ?: "바인딩 시도 없음"
            val ok = binds.filter { it.bound }
            if (ok.isNotEmpty()) {
                val answered = calls.count { it.ok }
                // v5.23: one press binds eight services, so the sentence names the first two that
                // connected and counts the rest instead of listing every descriptor (the ⑥ section
                // has them all, one per line).
                val named = ok.take(2).joinToString(", ") {
                    "${it.cls.substringAfterLast('.')}(${it.descriptor ?: "-"})"
                } + if (ok.size > 2) " 외 ${ok.size - 2}개" else ""
                return "가능 — $named" + if (calls.isEmpty()) "" else " · 실값 $answered/${calls.size}"
            }
            val aidl = profiles[McuProbeText.CAR_CLIENT]?.aidl.orEmpty()
            return if (aidl.isNotEmpty()) {
                "불가(권한) — car.client에 AIDL 있음, 바인딩 ${binds.size}개 전부 거부"
            } else {
                "불가 — 바인딩 ${binds.size}개 전부 거부, AIDL 흔적도 없음"
            }
        }
}

/**
 * The block's own formatting and matching rules, kept out of [McuProbe] so they can be checked on
 * the JVM. The pinned box holds the block; the log holds one item per line.
 */
internal object McuProbeText {

    /** The block's heading, the same words as the button. */
    const val HEAD = "올인원 MCU 탐지"

    /** v5.21: the unit's own client for its MCU software — the APK whose DEX carries the AIDL. */
    const val CAR_CLIENT = "com.ts.car.client"

    /** The package that owns the MCU/CAN services themselves. */
    const val MAIN_UI = "com.ts.MainUI"

    /**
     * A summary line is clipped at this many characters, so one long name cannot push the rest out.
     * The box is 2560 px wide at 10 sp monospace, where 140 characters still fit.
     */
    const val MAX_LINE = 140

    /**
     * The pinned box stops growing here; the rest is only in the log and the saved file.
     *
     * v5.21 raised it from 28: the three judgement sections (car.client, MainUI AIDL, bind result)
     * sit above everything else and must not be clipped, so the block below them got longer rather
     * than being cut. v5.23 raises it again for two sections that grew with the brief — the vehicle
     * words of every other interface (③) and eight bind attempts instead of three (⑥) — so the
     * `저장:` line and the notes are still the block's last lines rather than the first it drops.
     */
    const val MAX_SUMMARY_LINES = 62

    /** How many DEX hints one package names in the box (the full list goes to the log/file). */
    const val MAX_HINTS = 30

    /**
     * v5.22: how many lines `ITsSpeechCar`'s method list may take. Six lines of 140 characters hold
     * about forty `1 getCarSpeed():int` items, which is every method this unit's interface has;
     * whatever does not fit is counted (`…외 N개`) and all of it is in the saved file.
     */
    const val MAX_AIDL_METHOD_LINES = 6

    /**
     * How many lines the values read from one interface may take in the flat list.
     *
     * v5.23 raised it from 3. When one press reads the getters behind several bound services, the
     * section does not use this cap: it names each of the first two interfaces once and gives it three
     * lines ([callLines]), so the car interface's thirteen values and the function service's both fit.
     * The counts in the section's first line say how many each interface answered, and the file has
     * all of them.
     */
    const val MAX_CALL_LINES = 4

    /** How many AIDL names / vehicle API names / action strings one package keeps (v5.21). */
    const val MAX_AIDL = 40
    const val MAX_API = 40
    const val MAX_PROFILE_ACTIONS = 24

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
        val (text, isPath) = normaliseName(raw) ?: return null
        val lower = text.lowercase(Locale.US)
        if (FRAMEWORK_PREFIXES.any { lower.startsWith(it) }) return null
        val bare = text.substringAfterLast('.')
        if (VIEW_CONSTANTS.contains(bare)) return null
        if (bare.startsWith("ACTION_ARGUMENT_")) return null
        if (text == bare && bare.startsWith("ACTION_") && !isCanAction(bare)) return null
        val score = scoreOf(lower, text, bare, isPath)
        return if (score > 0) DexCandidate(text, score) else null
    }

    /**
     * v5.21 — [raw] as a name, or null when it is not one: a `Lcom/ts/can/CanData;` type descriptor
     * becomes `com.ts.can.CanData`, padding stars are trimmed, a path or URI keeps its slashes, and
     * anything with a space, a signature or a bracket is refused.
     *
     * The second value says whether the name is a path, because a path is shown as written while a
     * class name has its slashes turned into dots.
     */
    fun normaliseName(raw: String): Pair<String, Boolean>? {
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
        return text to isPath
    }

    // ------------------------------------------------ v5.21 AIDL / vehicle API

    /** An AIDL interface name: `I` + a capital, or the `$Stub`/`$Proxy` the AIDL compiler writes. */
    private val INTERFACE_SIMPLE = Regex("^I[A-Z][A-Za-z0-9_]{0,60}$")

    /**
     * The AIDL surface [raw] names, or null.
     *
     * The AIDL compiler turns `interface ITsCarService` into three DEX names — `…ITsCarService`,
     * `…ITsCarService$Stub` and `…ITsCarService$Stub$Proxy` — and finding any of them in
     * `com.ts.car.client` proves there is an interface to compile against, whatever the bind answer
     * turns out to be. A service class is not an interface and is left to [serviceClass].
     */
    fun aidlName(raw: String): String? {
        val (text, isPath) = normaliseName(raw) ?: return null
        if (isPath || !text.contains('.')) return null
        val lower = text.lowercase(Locale.US)
        if (FRAMEWORK_PREFIXES.any { lower.startsWith(it) }) return null
        val simple = text.substringAfterLast('.')
        if (simple.contains('$')) {
            val inner = simple.substringAfter('$')
            return if (inner == "Stub" || inner == "Proxy" || inner == "Stub\$Proxy") text else null
        }
        return if (INTERFACE_SIMPLE.matches(simple)) text else null
    }

    /**
     * A vendor service class the DEX names (`com.ts.tsspeechlib.car.TsCarService`), or null.
     *
     * Only `com.ts.` paths qualify: `…Service` is also the suffix of half of AndroidX, and those
     * names say nothing about the MCU.
     */
    fun serviceClass(raw: String): String? {
        val (text, isPath) = normaliseName(raw) ?: return null
        if (isPath || !text.startsWith("com.ts.")) return null
        val simple = text.substringAfterLast('.')
        if (simple.contains('$')) return null
        if (simple.length <= 7 || !simple.endsWith("Service")) return null
        if (!simple.all { it.isLetterOrDigit() || it == '_' }) return null
        return text
    }

    /** One vehicle-data name and how much it matters; [text] is what the box shows. */
    data class ApiHit(val text: String, val score: Int)

    /** The words the brief names as vehicle data: speed, rpm, gear, fuel, oil, temp, door, tpms, volt. */
    private val API_TOKENS = listOf(
        "speed", "rpm", "gear", "fuel", "oil", "temp", "door", "tpms", "volt", "zmyt"
    )

    /** `getSpeed`, `setGear`, `readFuel` — the method shape that reads one value. */
    private val API_GETTER = Regex("^(get|set|is|read|query)[A-Z][A-Za-z0-9_]*$")

    /**
     * A name that carries vehicle data ([raw]), and how strongly, or null.
     *
     * The brief asks for the identifiers containing `speed`, `rpm`, `gear`, `fuel`, `oil`, `temp`,
     * `door`, `tpms`, `volt`, `bat`, `zmyt` or `can`, and an unfiltered search answers with half the
     * DEX (`Candidate`, `cancel`, `scan`, `temperature`). So the tokens are matched as words — a
     * capital inside a name (`getSpeed`, `GearPos`), or a segment of its own (`engine_speed`) — and
     * `can` only as a word of its own (`CanData`, `.can.`, `canbus`), never inside `candidate`.
     *
     * [score] orders the box: `zmyt` first, then a getter/setter of a vehicle word, then any name
     * with one, then a bare `Can*`/`can` name.
     */
    fun vehicleApi(raw: String): ApiHit? {
        val (name, isPath) = normaliseName(raw) ?: return null
        if (isPath) return null
        val lower = name.lowercase(Locale.US)
        if (FRAMEWORK_PREFIXES.any { lower.startsWith(it) }) return null
        val bare = name.substringAfterLast('.')
        if (VIEW_CONSTANTS.contains(bare)) return null
        if (bare.startsWith("ACTION_")) {
            return if (isCanAction(bare)) ApiHit(name, 3) else null
        }
        // An identifier, not a sentence, a format string or a hash.
        if (bare.length < 4 || !bare.all { it.isLetterOrDigit() || it == '_' || it == '$' }) return null
        val simple = bare.substringAfterLast('$')
        var score = 0
        if (hasToken(name, "zmyt")) score = 6
        for (token in API_TOKENS) if (hasToken(simple, token)) score = maxOf(score, 3)
        if (API_GETTER.matches(simple) && API_TOKENS.any { hasToken(simple, it) }) score = maxOf(score, 5)
        score = maxOf(score, canMention(simple))
        if (name.split('.').any { it.equals("can", ignoreCase = true) }) score = maxOf(score, 4)
        return if (score > 0) ApiHit(name, score) else null
    }

    /** True when [name] carries [token] as a word: `getSpeed`, `GearPos`, `engine_speed`, `RPM`. */
    private fun hasToken(name: String, token: String): Boolean {
        val lower = name.lowercase(Locale.US)
        var from = 0
        while (true) {
            val index = lower.indexOf(token, from)
            if (index < 0) return false
            val before = name.getOrNull(index - 1)
            val after = name.getOrNull(index + token.length)
            // A capital is the camelCase boundary: `getSpeed`, `oilTemp`.
            if (name[index].isUpperCase()) return true
            val startOk = before == null || !before.isLetter() || before.isUpperCase()
            val endOk = after == null || !after.isLetter() || after.isUpperCase()
            if (startOk && endOk) return true
            from = index + 1
        }
    }

    /** `CanData`/`.can.`/`canbus` score 3; `candidate`, `cancel`, `scan` and `cannot` score 0. */
    private fun canMention(name: String): Int {
        val lower = name.lowercase(Locale.US)
        var from = 0
        while (true) {
            val index = lower.indexOf("can", from)
            if (index < 0) return 0
            val before = name.getOrNull(index - 1)
            val after = name.getOrNull(index + 3)
            // The `Can` of a camelCase word: `CanData`, `getCanSpeed`, and `canMessage` where the
            // word starts the name with a lowercase letter.
            if (name[index].isUpperCase() && (after == null || after.isUpperCase() || after.isDigit() || after == '_')) {
                return 3
            }
            if (index == 0 && after != null && after.isUpperCase()) return 3
            // A segment of its own: `can`, `.can.`, `can_bus`, `canbus`.
            val startOk = before == null || before == '.' || before == '_' || before == '$'
            val endOk = after == null || after == '.' || after == '_' || after == '$'
            if (startOk && endOk) return 3
            if (lower.startsWith("canbus", index)) return 3
            from = index + 1
        }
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
                "AIDL ${report.aidl.size} · 바인딩 ${report.binds.size} · " +
                "등록 액션 ${report.actions.size} · 방송 ${report.received.size}종 · 로그 ${report.log.size}"
        )

        // v5.21 — the answer first. "이게 될까?" is answered by the bind attempts, and the verdict
        // line says it in one sentence before any of the evidence below.
        box.addAll(chunk("판정: " + report.verdict, maxLines = 2))

        // v5.22 ① — the interface the user asked for, every method with its return type and the
        // number of its TRANSACTION constant. It sits above everything else: this is the list the
        // next press (and the next version) is built on.
        box.addAll(aidlLines(report))

        // v5.22 ② — what those getters actually answered on the bound binder.
        box.addAll(callLines(report))

        // v5.23 ③ — the vehicle words of every other interface the services expose, and the count
        // of the rest. This is where the next version looks for rpm, gear, fuel, doors and TPMS
        // outside `ITsSpeechCar`, with the interface each method belongs to.
        box.addAll(vehicleLines(report))

        // ④ com.ts.car.client: its components, then what its DEX names — AIDL, actions, the
        //    vehicle-data methods. This is the page the button was pressed for.
        box.addAll(carClientLines(report, 6))

        // ⑤ com.ts.MainUI's own AIDL and Can* classes, which are the interface behind it.
        box.addAll(mainUiLines(report, 2))

        // ⑥ the bind attempts, one line each: success + descriptor, or the refusal's reason.
        box.addAll(bindLines(report))

        // The v5.20 report follows, tightened a little while the three sections above are present so
        // that the file's path and the notes still fit at the bottom.
        val tight = report.profiles.isNotEmpty() || report.binds.isNotEmpty()

        // ④ binder services, noise already gone
        box.addAll(wrap("바인더: ", binderItems(report), maxLines = 2))

        // ⑤ every package name, not `외 15개`
        if (report.packages.isEmpty()) {
            box.add("패키지: " + (report.packageNote ?: "없음"))
        } else {
            box.addAll(
                wrap(
                    "패키지(${report.packages.size}): ",
                    report.packages.map { it.pkg },
                    maxLines = if (tight) 2 else 3
                )
            )
        }

        // ⑤b what com.ts.MainUI really declares — services, the provider's authority, receivers
        box.addAll(componentLines(report, if (tight) 5 else 8))

        // ⑥ the DEX, BMW CAN path first — at least two lines even when the components are many
        val dexBudget = minOf(if (tight) 3 else 6, box.remaining - 7).coerceAtLeast(2)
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
        if (report.binds.isNotEmpty() || report.bindNote != null) {
            out.add("MCU 판정 ${report.verdict}")
        }
        for (iface in report.aidl) {
            out.add(
                "MCU AIDL ${iface.name} · 메서드 ${iface.methods.size} · " +
                    "TRANSACTION ${iface.numbered.size} · ${iface.pkg}" +
                    (if (iface.proxy) " · Stub·Proxy" else if (iface.stub) " · Stub" else "")
            )
            for (method in iface.methods) {
                out.add(
                    "MCU AIDL ${iface.name} " +
                        (method.transaction?.let { "code=$it" } ?: "code=? ") + " " +
                        method.signature + (if (method.readOnly) " 읽기전용" else "")
                )
            }
            iface.note?.let { out.add("MCU AIDL 메모 ${iface.name}: $it") }
        }
        report.aidlNote?.let { out.add("MCU AIDL 없음: $it") }
        // v5.23 ③ in full: every method of every interface that names a vehicle value, with its
        // interface, its number and the type it answers. The box can only show the first two
        // interfaces; this is the list the next version is built from.
        for (iface in report.aidl) {
            for (method in iface.methods) {
                if (!McuAidl.isVehicleMethod(method.name)) continue
                out.add(
                    "MCU 차량메서드 ${iface.name} " + (method.transaction?.let { "code=$it" } ?: "code=?") +
                        " " + method.signature + (if (method.readOnly) " 읽기전용" else "")
                )
            }
        }
        for (call in report.calls) {
            out.add(
                "MCU 실값 " + (if (call.iface.isNotBlank()) call.iface.substringAfterLast('.') + "." else "") +
                    call.method + " = " + (if (call.ok) call.value else "실패(" + (call.note ?: "") + ")") +
                    " · code ${call.code} · ${call.ms}ms"
            )
        }
        report.callNote?.let { out.add("MCU 실값 없음: $it") }
        for (bind in report.binds) {
            out.add("MCU 바인딩 ${bind.cls} · ${bind.verdict} · ${bind.ms}ms")
        }
        report.bindNote?.let { out.add("MCU 바인딩 없음: $it") }
        for ((pkg, profile) in report.profiles) {
            out.add("MCU AIDL $pkg · ${profile.aidl.size}개 · 차량API ${profile.api.size}개")
            for (name in profile.aidl) out.add("MCU AIDL $pkg $name")
            for (name in profile.services) out.add("MCU DEX 서비스 $pkg $name")
            for (name in profile.api) out.add("MCU API $pkg $name")
            for (action in profile.actions) out.add("MCU DEX 액션 $pkg $action")
            profile.note?.let { out.add("MCU DEX 메모 $pkg: $it") }
        }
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
            for (activity in pkg.activities) out.add("MCU 액티비티 ${pkg.pkg} $activity")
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

    /**
     * v5.22 ① — `ITsSpeechCar`'s every method, the transaction number first.
     *
     * This is the list the press exists for: the interface bound in 36 ms, with each method's name,
     * its parameters, its return type and the number its `TRANSACTION_` constant folded to. Six lines
     * hold it all for a 40-method interface; whatever is left over is counted on the last line and
     * written in full to the saved file, so nothing is lost by being shortened here.
     */
    private fun aidlLines(report: McuReport): List<String> {
        val primary = report.aidl.firstOrNull()
        if (primary == null) {
            val why = report.aidlNote ?: "DEX에서 AIDL 인터페이스를 읽지 못함"
            return listOf(clip("① “ITsSpeechCar” 없음: $why"))
        }
        val out = ArrayList<String>()
        out.add(
            clip(
                "① ${primary.simple} · ${primary.name} · 메서드 ${primary.methods.size} · " +
                    "TRANSACTION ${primary.numbered.size} · " +
                    (if (primary.proxy) "Stub·Proxy" else if (primary.stub) "Stub" else "인터페이스만")
            )
        )
        if (primary.name != McuAidl.PRIMARY) {
            out.add(clip("  ※ ${McuAidl.PRIMARY} 는 DEX에 없음"))
        }
        if (primary.methods.isEmpty()) {
            out.add(clip("  " + (primary.note ?: "메서드 없음")))
            return out
        }
        out.addAll(
            wrap("  ", primary.methods.map { it.display }, maxLines = MAX_AIDL_METHOD_LINES)
        )
        val readOnly = primary.readOnly
        if (readOnly.isEmpty()) {
            out.add("  읽기전용 getter 없음 (인자 0·단순 반환형만 호출)")
        } else {
            out.add(
                clip(
                    "  읽기전용 ${readOnly.size}개: " +
                        readOnly.take(6).joinToString(", ") { it.name } +
                        if (readOnly.size > 6) " …" else ""
                )
            )
        }
        return out
    }

    /**
     * v5.22 ② — what the read-only getters answered.
     *
     * A refused or unanswered call keeps its reason here (`500ms 무응답`, the service's own exception
     * message), because that is the next version's question; only the value is elided.
     */
    private fun callLines(report: McuReport): List<String> {
        if (report.calls.isEmpty()) {
            return listOf(clip("② 실값: " + (report.callNote ?: "호출 없음")))
        }
        val ok = report.calls.count { it.ok }
        // v5.23: when more than one interface answered, the first line says how each one did, because
        // the list below names only the first two interfaces' values and counts the rest.
        val byIface = report.calls.filter { it.iface.isNotBlank() }
            .groupBy { it.iface.substringAfterLast('.') }
        val breakdown = if (byIface.size > 1) {
            " (" + byIface.entries.joinToString(", ") { entry ->
                "${entry.key} ${entry.value.count { it.ok }}/${entry.value.size}"
            } + ")"
        } else {
            ""
        }
        val out = ArrayList<String>()
        out.add(
            clip(
                "② 실값 $ok/${report.calls.size}개$breakdown" +
                    (report.callNote?.let { " · $it" } ?: "")
            )
        )
        if (byIface.size <= 1) {
            // One interface (v5.22's press): the flat list, every item whole.
            out.addAll(wrap("  ", report.calls.map { it.display }, maxLines = MAX_CALL_LINES))
            return out
        }
        // Several interfaces: the interface is named once per line group, so the items stay short
        // enough that the car's values and the function service's both fit in the box.
        for ((index, entry) in byIface.entries.withIndex()) {
            if (index >= 2) break
            // Three lines each: the car interface's thirteen values fit whole, and the function
            // service's nine fit beside them without pushing the sections below out of the box.
            out.addAll(
                wrap("  ${entry.key}: ", entry.value.map { it.valueItem }, maxLines = 3)
            )
        }
        if (byIface.size > 2) {
            out.add(clip("  … 나머지 ${byIface.size - 2}개 인터페이스의 값은 로그·파일에"))
        }
        return out
    }

    /**
     * v5.23 ③ — the vehicle words of the interfaces beside `ITsSpeechCar`, and the count of the
     * others.
     *
     * The brief asks for every method whose name carries `rpm`, `speed`, `gear`, `fuel`, `oil`,
     * `temp`, `coolant`, `door`, `tpms`, `volt`, `batt`, `engine`, `car`, `can`, `wheel`, `steer`,
     * `radar` or `signal`, wherever it was found. The primary interface's own methods are already ①,
     * so this section starts after it and names the interface a method belongs to — two of the
     * services can each have a `GetSpeed`. Whatever does not fit under the two interfaces is counted
     * here and written in full to the file ([detail]).
     */
    private fun vehicleLines(report: McuReport): List<String> {
        val rest = report.aidl.drop(1)
        val hits = rest.map { iface ->
            iface to iface.methods.filter { McuAidl.isVehicleMethod(it.name) }
        }.filter { it.second.isNotEmpty() }
        val head = StringBuilder("③ 차량 메서드 ").append(hits.sumOf { it.second.size }).append("개")
        if (rest.isEmpty()) {
            head.append(" · 다른 AIDL 없음")
        } else {
            head.append(" · 다른 AIDL ").append(rest.size).append(": ")
                .append(rest.take(4).joinToString(", ") { "${it.simple}(${it.methods.size})" })
            if (rest.size > 4) head.append(" …")
        }
        val out = ArrayList<String>()
        out.add(clip(head.toString()))
        for ((iface, methods) in hits.take(2)) {
            out.addAll(
                chunk(
                    "  ${iface.simple}: " + methods.joinToString(", ") {
                        it.name + ":" + McuAidl.short(it.ret)
                    },
                    maxLines = 2,
                    indent = "    "
                )
            )
        }
        if (hits.size > 2) out.add(clip("  … 나머지 ${hits.size - 2}개 인터페이스는 로그·파일에"))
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
     * v5.21 ④ — `com.ts.car.client`: its components first (`서비스 2·리시버 1·액티비티 3`), then what
     * its DEX names — the AIDL surface, the vehicle-data methods and the actions it listens for.
     *
     * This is the section the box exists for this time: the package was in the v5.20 list but was the
     * fourth alphabetically, so its APK was never opened. When it is missing or its APK cannot be
     * read, the line says which, because "없음" and "못 읽음" are different answers for the plan.
     */
    private fun carClientLines(report: McuReport, budget: Int): List<String> {
        if (budget <= 0) return emptyList()
        val pkg = report.packages.firstOrNull { it.pkg == CAR_CLIENT }
        val profile = report.profiles[CAR_CLIENT]
        val note = report.dexNote[CAR_CLIENT]
        if (pkg == null && profile == null) {
            val why = note ?: "패키지 목록에 없음 (설치 안 됨·조회 거부)"
            return listOf(clip("④ car.client $CAR_CLIENT · $why"))
        }
        val out = ArrayList<String>()
        out.add(clip("④ $CAR_CLIENT · " + (pkg?.counts ?: "컴포넌트 조회 안 됨")))
        if (pkg != null && pkg.services.isNotEmpty() && out.size < budget) {
            out.addAll(
                wrap(
                    "  서비스: ",
                    pkg.services.map { shortComponent(it, pkg.pkg) },
                    minOf(1, budget - out.size)
                )
            )
        }
        if (pkg != null && pkg.providers.isNotEmpty() && out.size < budget) {
            out.addAll(
                wrap(
                    "  제공자: ",
                    pkg.providers.map { provider ->
                        "${shortComponent(provider.name, pkg.pkg)} → content://${provider.authority ?: "-"}"
                    },
                    minOf(1, budget - out.size)
                )
            )
        }
        if (pkg != null && pkg.receivers.isNotEmpty() && out.size < budget) {
            out.addAll(
                wrap(
                    "  리시버: ",
                    pkg.receivers.map { shortComponent(it, pkg.pkg) },
                    minOf(1, budget - out.size)
                )
            )
        }
        if (pkg != null && pkg.activities.isNotEmpty() && out.size < budget) {
            out.addAll(
                wrap(
                    "  액티비티: ",
                    pkg.activities.map { shortComponent(it, pkg.pkg) },
                    minOf(1, budget - out.size)
                )
            )
        }
        if (profile == null) {
            if (out.size < budget) out.add(clip("  DEX: " + (note ?: "읽지 못함")))
            return out
        }
        if (profile.aidl.isNotEmpty() && out.size < budget) {
            out.addAll(
                wrap("  AIDL(${profile.aidl.size}): ", profile.aidl, minOf(2, budget - out.size))
            )
        }
        if (profile.api.isNotEmpty() && out.size < budget) {
            out.addAll(
                wrap("  차량API(${profile.api.size}): ", profile.api, minOf(2, budget - out.size))
            )
        }
        if (profile.actions.isNotEmpty() && out.size < budget) {
            out.addAll(
                wrap("  액션(${profile.actions.size}): ", profile.actions, minOf(1, budget - out.size))
            )
        }
        if (out.size < budget && profile.isEmpty) {
            out.add(clip("  DEX: " + (profile.note ?: note ?: "AIDL·차량API 흔적 없음")))
        }
        return out
    }

    /**
     * v5.21 ⑤ — `com.ts.MainUI`'s own AIDL and the CAN classes behind its services.
     *
     * The services are declared in its manifest and were already named by v5.20; what was missing is
     * the interface a client would compile against (`…ITsCarService$Stub`) and the CAN class path
     * (`com.ts.can.bmw.zmyt.CanBmw…`). If neither is in the DEX, the section prints nothing rather
     * than an empty heading.
     */
    private fun mainUiLines(report: McuReport, budget: Int): List<String> {
        if (budget <= 0) return emptyList()
        val profile = report.profiles[MAIN_UI]
        val can = report.dex[MAIN_UI].orEmpty().filter { hint ->
            // A class or a package path, not a file path: `/…/TsCarInfo/CanData.txt` carries
            // `TsCar` as a folder name and is not the CAN class the box is asking for.
            val isFile = hint.startsWith("/") || hint.contains("://")
            // A class lives under a package (`com.ts.can.bmw…`) or starts with the vendor's class
            // name; `AudiZmytGetAirInfo` is another brand's method and stays out of this line.
            val isClass = hint.contains('.') || hint.startsWith("CanBmw") || hint.startsWith("CanZmyt")
            !isFile && isClass && (isBmwCan(hint) || hint.contains("CanDataLog") ||
                hint.contains("TsCarService") || hint.contains("CanBmw") || hint.contains("CanZmyt"))
        }
        val aidl = profile?.aidl.orEmpty()
        if (aidl.isEmpty() && can.isEmpty()) return emptyList()
        val out = ArrayList<String>()
        if (aidl.isNotEmpty() && out.size < budget) {
            out.addAll(wrap("⑤ MainUI AIDL(${aidl.size}): ", aidl, minOf(1, budget - out.size)))
        }
        if (can.isNotEmpty() && out.size < budget) {
            out.addAll(wrap("   CAN 클래스: ", can, minOf(1, budget - out.size)))
        }
        return out
    }

    /**
     * v5.21 ⑥ — the bind attempts, one line each: the service, whether it connected, and the
     * binder's descriptor or the reason it did not. This is the line the user reads to get his answer.
     */
    private fun bindLines(report: McuReport): List<String> {
        if (report.binds.isEmpty()) {
            return listOf(clip("⑥ 바인딩: " + (report.bindNote ?: "시도 안 함")))
        }
        val ok = report.binds.count { it.bound }
        val out = ArrayList<String>()
        out.add("⑥ 바인딩 ${report.binds.size}: 성공 $ok · 거부 ${report.binds.size - ok}")
        for (bind in report.binds) {
            out.add(clip("  ${bind.cls.substringAfterLast('.')} · ${bind.verdict} · ${bind.ms}ms"))
        }
        return out
    }

    /**
     * [text] split into at most [maxLines] lines of [MAX_LINE], the continuation lines indented so a
     * wrapped sentence still reads as one; only the last line may end in `…`.
     */
    fun chunk(text: String, maxLines: Int, indent: String = "      "): List<String> {
        if (maxLines <= 0) return emptyList()
        val out = ArrayList<String>()
        var index = 0
        while (index < text.length && out.size < maxLines) {
            val head = if (out.isEmpty()) "" else indent
            val room = (MAX_LINE - head.length).coerceAtLeast(20)
            val last = out.size == maxLines - 1
            when {
                text.length - index <= room -> {
                    out.add(head + text.substring(index))
                    index = text.length
                }
                last -> {
                    out.add(head + text.substring(index, index + room - 1) + "…")
                    index = text.length
                }
                else -> {
                    val slice = text.substring(index, index + room)
                    val cut = slice.lastIndexOf(' ').takeIf { it > room / 2 } ?: slice.length
                    out.add(head + slice.substring(0, cut).trimEnd())
                    index += cut
                    while (index < text.length && text[index] == ' ') index++
                }
            }
        }
        return out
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
        if (left > 0) out.add("  … 나머지 ${left}개 패키지의 컴포넌트는 로그·파일에")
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
