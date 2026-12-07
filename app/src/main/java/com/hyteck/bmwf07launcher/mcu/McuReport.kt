package com.hyteck.bmwf07launcher.mcu

import java.util.Locale

/**
 * v5.19 (2026-12-07) — what the `올인원 MCU 탐지` press read, and how it is written down.
 *
 * The user's unit is not a KSW board but a **Topway** one (`com.ts.MainUI` + `G6BMW.230707(W)` +
 * `YX-BMW-GD-2(TS:176,0)`), and the question he asked is whether the MCU it talks to can also hand
 * over the gear, fuel, doors, outside temperature, TPMS and the iDrive buttons — not only the speed
 * and rpm the OBD adapter already reads. Nothing in this app can answer that from the OBD side: the
 * answer lives in the unit's own processes (the system's binder services and the vendor APKs), so
 * this module only **looks** — it registers for a few seconds, reads names, and writes them down.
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
 * One installed package whose name looks like the head unit's own software, and everything it
 * declares that could carry vehicle data.
 */
internal data class McuPackage(
    val pkg: String,
    val services: List<String> = emptyList(),
    val providers: List<String> = emptyList(),
    val receivers: List<String> = emptyList(),
    val actions: List<String> = emptyList()
) {
    /** `서비스 3·제공자 1·리시버 5·액션 12` — one line in the pinned box. */
    val counts: String
        get() = "서비스 ${services.size}·제공자 ${providers.size}·리시버 ${receivers.size}·" +
            "액션 ${actions.size}"
}

/** Everything one press read. Every list is already capped by the probe. */
internal data class McuReport(
    val binder: List<McuBinder> = emptyList(),
    /** Why the binder list is empty, when it is: a refused hidden API, an exception, … */
    val binderNote: String? = null,
    val packages: List<McuPackage> = emptyList(),
    val packageNote: String? = null,
    /** Package name → the class/action strings found inside its APK's DEX. */
    val dex: Map<String, List<String>> = emptyMap(),
    /** Package name → why its DEX was not read (`APK 읽기 실패`, `classes.dex 없음`, …). */
    val dexNote: Map<String, String> = emptyMap(),
    /** The actions the temporary receiver was registered for. */
    val actions: List<String> = emptyList(),
    /** What arrived on that receiver during the sniff window. */
    val received: List<String> = emptyList(),
    /** The logcat lines that matched the vehicle/CAN tags. */
    val log: List<String> = emptyList(),
    val logNote: String? = null,
    val seconds: Double = 0.0,
    /** `HH:mm` of the press, so two photographs can be told apart. */
    val at: String = "",
    val notes: List<String> = emptyList()
)

/**
 * The block's own formatting and matching rules, kept out of [McuProbe] so they can be checked on
 * the JVM. The pinned box holds the whole block; the log holds one item per line.
 */
internal object McuProbeText {

    /** The block's heading, the same words as the button. */
    const val HEAD = "올인원 MCU 탐지"

    /** A summary line is clipped at this many characters, so one long name cannot push the rest out. */
    const val MAX_LINE = 110

    /** The pinned box stops growing here; the rest is only in the log. */
    const val MAX_SUMMARY_LINES = 13

    /**
     * The service names the brief asks for: `ts|can|mcu|car|bmw|shkj|forfan|xy|wits|syu|obd|vehicle`.
     *
     * The pattern alone also catches services whose name merely carries the letters — `stats`
     * (`…ts`) and `carrier_config` (`car…`) are in every Android — so [NOISE_SERVICES] drops them.
     * A vehicle service wrongly dropped would be a missed answer, so the noise list is only these
     * two names, both of which are AOSP services this app already knows.
     */
    val SERVICE_PATTERN =
        Regex("ts|can|mcu|car|bmw|shkj|forfan|xy|wits|syu|obd|vehicle", RegexOption.IGNORE_CASE)

    /** AOSP services that carry one of the pattern's letters but are not the unit's software. */
    val NOISE_SERVICES = listOf("stats", "carrier")

    /** The prefixes whose services are the unit's own, so they are listed first. */
    private val STRONG_PREFIXES = listOf("ts.", "ts_", "can", "mcu", "forfan", "shkj", "syu", "wits", "bmw")

    /**
     * The package-name keys of requirement ②: `ts`, `can`, `mcu`, `carinfo`, `shkj`, `forfan`, `bmw`,
     * `xy`, `tw`, `syu`, `wits`.
     *
     * They are matched against the package name's **dot segments**, not the whole string: a bare
     * `ts`/`tw`/`xy` searched as a substring matches half the Play Store (`settings`, `twitch`).
     * A segment equal to the key always matches; a key of three letters or more also matches inside
     * a longer segment (`carinfo`, `bmwf07launcher`).
     */
    val PACKAGE_KEYS = listOf("ts", "can", "mcu", "carinfo", "shkj", "forfan", "bmw", "xy", "tw", "syu", "wits")

    /** DEX strings whose presence marks a class or an action as a vehicle-data candidate. */
    val DEX_CLASS_KEYS = listOf("com.ts.can.", "CanData", "CanBus")

    /**
     * Short words that name a value. They are matched as capitalised tokens only
     * (`CanOilTemp`, `SpeedKph`, `GearPos`, `FuelLevel`) and case-sensitively, so a lowercase word
     * such as `coil` or `refuel` does not pass, while a compound name still does.
     */
    val DEX_WORD_PATTERN =
        Regex("(Speed|SPEED|Rpm|RPM|Oil|OIL|Fuel|FUEL|Gear|GEAR|Tpms|TPMS|Action|ACTION_)")

    /** How many binder names, packages and DEX hints one block names. */
    const val MAX_BINDERS = 3
    const val MAX_PACKAGES = 3
    const val MAX_HINTS = 4

    /** How many log samples one block quotes. */
    const val MAX_LOG_SAMPLES = 2

    // ------------------------------------------------------------- matching

    /** True when a binder service name belongs in the report (requirement ①). */
    fun matchesService(name: String): Boolean {
        val lower = name.lowercase(Locale.US)
        if (NOISE_SERVICES.any { lower.startsWith(it) }) return false
        return SERVICE_PATTERN.containsMatchIn(lower)
    }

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

    /**
     * The DEX string as a report hint, or null when it is not one.
     *
     * `com.ts.can.CanData` arrives from the DEX as `Lcom/ts/can/CanData;`, and an intent action as
     * `com.ts.can.ACTION_CAN_DATA`; both are normalised to dots and kept as written otherwise. A
     * string with a space, a newline or an absurd length is a message, not a name, and is dropped.
     */
    fun dexHint(raw: String): String? {
        if (raw.length < 6 || raw.length > 180) return null
        if (raw.any { it == ' ' || it == '\n' || it == '\t' || it == '\u0000' }) return null
        val dotted = raw.replace('/', '.')
        for (key in DEX_CLASS_KEYS) {
            if (dotted.contains(key, ignoreCase = true)) return dotted
        }
        if (dotted.contains("ACTION_") && dotted.contains('.')) return dotted
        if (dotted.contains("broadcast", ignoreCase = true) && dotted.contains('.')) return dotted
        if (DEX_WORD_PATTERN.containsMatchIn(dotted)) return dotted
        return null
    }

    /**
     * The log lines that belong in the report: the brief's `Can|MCU|MainUI|Speed|Rpm|CarInfo|YX-BMW`
     * matched as words, because a bare `can` is in every Android log line ("cannot", "scan").
     */
    fun matchesLogLine(line: String): Boolean = LOG_PATTERN.containsMatchIn(line)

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
        if (!raw.contains("action", ignoreCase = true)) return null
        return raw
    }

    private val LOG_PATTERN = Regex(
        "(?<![A-Za-z])(CAN|Can|canbus|CanBus|MCU|MainUI|Speed|SPEED|Rpm|RPM|CarInfo|YX-BMW)" +
            "(?![a-z])"
    )

    // ----------------------------------------------------------- formatting

    /** The whole block as the pinned box shows it. */
    fun summary(report: McuReport): String {
        val lines = ArrayList<String>()
        val head = StringBuilder(HEAD)
        if (report.at.isNotBlank()) head.append(" · ").append(report.at)
        head.append(" · ").append("%.1f초".format(report.seconds))
        lines.add(head.toString())
        lines.add(
            "수: 바인더 ${report.binder.size} · 패키지 ${report.packages.size} · " +
                "등록 액션 ${report.actions.size} · 방송 수신 ${report.received.size} · " +
                "로그 ${report.log.size}"
        )
        lines.add(clip(packageLine("바인더", binderText(report))))
        for (line in packageLines(report)) lines.add(clip(line))
        for (line in dexLines(report)) lines.add(clip(line))
        lines.add(clip("방송: " + receivedText(report)))
        lines.add(clip("로그: " + logText(report)))
        for (note in report.notes) lines.add(clip("※ " + note))
        return lines.take(MAX_SUMMARY_LINES).joinToString("\n")
    }

    /** One item per log line — the long form of the block, kept in `ObdLog`. */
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
            for (provider in pkg.providers) out.add("MCU 제공자 ${pkg.pkg} $provider")
        }
        report.packageNote?.let { out.add("MCU 패키지 없음: $it") }
        for ((pkg, hints) in report.dex) {
            out.add("MCU DEX $pkg · ${hints.size}개 후보")
            for (hint in hints) out.add("MCU DEX $pkg $hint")
        }
        for ((pkg, note) in report.dexNote) out.add("MCU DEX $pkg 읽지 못함: $note")
        for (action in report.actions) out.add("MCU 방송 등록 $action")
        for (hit in report.received) out.add("MCU 방송 수신 $hit")
        for (line in report.log) out.add("MCU 로그 $line")
        report.logNote?.let { out.add("MCU 로그 없음: $it") }
        return out
    }

    private fun binderText(report: McuReport): String {
        if (report.binder.isEmpty()) {
            return report.binderNote?.let { "없음 ($it)" } ?: "없음"
        }
        val head = report.binder.take(MAX_BINDERS).joinToString(" · ") { hit ->
            if (hit.descriptor.isNullOrBlank()) hit.name else "${hit.name} (${hit.descriptor})"
        }
        val rest = report.binder.size - MAX_BINDERS
        return if (rest > 0) "$head · 외 $rest" else head
    }

    private fun packageLine(label: String, body: String): String = "$label: $body"

    private fun packageLines(report: McuReport): List<String> {
        if (report.packages.isEmpty()) {
            val note = report.packageNote ?: "없음"
            return listOf(packageLine("패키지", note))
        }
        val shown = report.packages.take(MAX_PACKAGES)
        val lines = ArrayList<String>()
        shown.forEachIndexed { index, pkg ->
            val prefix = if (index == 0) "패키지: " else "      "
            lines.add("$prefix${pkg.pkg} [${pkg.counts}]")
        }
        val rest = report.packages.size - shown.size
        if (rest > 0) lines.add("      외 $rest 개")
        return lines
    }

    private fun dexLines(report: McuReport): List<String> {
        if (report.dex.isEmpty()) {
            if (report.dexNote.isEmpty()) return emptyList()
            return listOf("DEX: " + report.dexNote.entries.joinToString(" · ") { "${it.key} ${it.value}" })
        }
        val lines = ArrayList<String>()
        for ((pkg, hints) in report.dex.entries.take(2)) {
            val shown = hints.take(MAX_HINTS).joinToString(", ")
            val rest = hints.size - MAX_HINTS
            val tail = if (rest > 0) ", 외 $rest" else ""
            lines.add("DEX $pkg ${hints.size}개: $shown$tail")
        }
        return lines
    }

    private fun receivedText(report: McuReport): String {
        if (report.received.isEmpty()) {
            return if (report.actions.isEmpty()) "등록할 액션 없음" else "등록 ${report.actions.size}개 · 수신 없음"
        }
        val shown = report.received.take(3).joinToString(" · ")
        val rest = report.received.size - 3
        return "등록 ${report.actions.size}개 · 수신 $shown" + if (rest > 0) " · 외 $rest" else ""
    }

    private fun logText(report: McuReport): String {
        if (report.log.isEmpty()) return report.logNote ?: "해당 줄 없음"
        return report.log.take(MAX_LOG_SAMPLES).joinToString(" / ")
    }

    /** One line, clipped with an ellipsis so the box keeps its shape. */
    fun clip(line: String): String =
        if (line.length <= MAX_LINE) line else line.take(MAX_LINE - 1) + "…"

    /** Sorts services so the unit's own (`ts.`, `can…`, `mcu…`) come before a stray match. */
    fun serviceOrder(name: String): Int {
        val lower = name.lowercase(Locale.US)
        return if (STRONG_PREFIXES.any { lower.startsWith(it) }) 0 else 1
    }
}
