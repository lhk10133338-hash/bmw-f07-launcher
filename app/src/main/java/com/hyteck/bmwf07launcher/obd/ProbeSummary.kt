package com.hyteck.bmwf07launcher.obd

/**
 * v5.11 (2026-12-05) — what this session's DID probe took, and the answer it took it from.
 *
 * The user's reports of 2026-12-05 — *"`ATF -40°C`"*, *"기어가 `N`에서 `D`로 바꿔도 반응이 없다"*,
 * and the fuel figure that reads 79 % on a 69 % tank — all needed the same thing: not the decoded
 * number but **which DID on which header answered, and with what bytes**. The log holds that, but
 * it scrolls and it is a 120-line ring; this block is the compact version the settings screen pins
 * above it, so the answer can be read (and photographed) without touching the log at all.
 *
 * A [ProbeFinding] is either a value the probe adopted ([adopted]) or an answer it refused. For the
 * `00` the gearbox's `6000` kept sending, the refusal itself is the finding — `0x00` reads as
 * `-40 °C` under the offset scale, and it was being shown as a real transmission temperature. The
 * number is dropped and the answer is kept here instead.
 */
internal data class ProbeFinding(
    /** The probe's own name for the value: `ENG OIL`, `ATF`, `GEAR`, … */
    val name: String,
    /** The route that answered: `DDE 7DF`, `EGS 7E1`, … */
    val route: String,
    /** The DID that answered. */
    val did: Int,
    /** Its bytes as the module sent them, `"5A"` or `"45 00"`. */
    val raw: String,
    /** The decoded value, or null when the answer could not be read as this value. */
    val value: Int?,
    /** True when this is the plan the poll now uses; false when the answer was refused. */
    val adopted: Boolean,
    /** `2회 확인`, `0x00 → -40°C, 무효`, … — what made the probe take or refuse it. */
    val note: String = ""
) {
    /** `EGS 7E1 6000` — the same tag the log lines print. */
    val tag: String get() = "$route ${"%04X".format(did)}"
}

/** The block's own formatting, kept out of the manager so it can be checked without a car. */
internal object ProbeSummary {

    /** The probe's own order, so the block does not reshuffle as values are adopted. */
    val ORDER = listOf(
        "ENG OIL", "ATF", "GEAR", "TPMS", "DPF", "DPF TEMP", "DPF STATE", "TORQUE", "MAF",
        "FUEL LEVEL"
    )

    /** The block's heading. */
    const val HEAD = "프로빙 결과"

    /** The line that names the fuel DID's own bytes. */
    fun fuelLine(raw: String): String = "연료 4034 raw: $raw"

    /**
     * The whole block: one line per value the probe reached, adopted ones first, then the answers it
     * refused, then the fuel DID's raw bytes.
     *
     * Empty when there is nothing to report yet — no connection, or not one answer so far — so the
     * caller leaves the block out instead of painting an empty heading.
     */
    fun text(findings: List<ProbeFinding>, fuelRaw: String?): String {
        if (findings.isEmpty() && fuelRaw == null) return ""
        val lines = ArrayList<String>()
        lines.add(HEAD)
        val sorted = findings.sortedBy { order(it.name) }
        for (finding in sorted.filter { it.adopted }) lines.add(line(finding))
        for (finding in sorted.filterNot { it.adopted }) lines.add(line(finding))
        if (fuelRaw != null) lines.add(fuelLine(fuelRaw))
        return lines.joinToString("\n")
    }

    /** One value's line: `ATF · EGS 7E1 6000 ← 5A (50°C) · 2회 확인`. */
    fun line(finding: ProbeFinding): String = buildString {
        append(finding.name).append(" · ").append(finding.tag)
        append(if (finding.adopted) " ← " else " × ")
        append(finding.raw.ifBlank { "--" })
        val value = valueText(finding)
        if (value.isNotEmpty()) append(" ").append(value)
        if (finding.note.isNotBlank()) append(" · ").append(finding.note)
    }

    /** The decoded value with the unit its name implies, or an empty string. */
    private fun valueText(finding: ProbeFinding): String {
        val value = finding.value ?: return ""
        return when (finding.name) {
            // v5.13: the tires are four numbers, written whole in the note — a single value here
            // would be a lie about which wheel it is.
            "TPMS" -> ""
            // v5.14 — a `4008` answer is the selector's position only, so it is written `(D)`
            // rather than the `(D-1)` its sentinel value would print.
            "GEAR" -> when {
                value < 0 -> "(D)"
                value == 0 -> "(N)"
                else -> "(D$value)"
            }
            "DPF" -> "($value g)"
            "DPF STATE" -> "($value)"
            "TORQUE" -> "($value Nm)"
            "MAF" -> "($value kg/h)"
            "FUEL LEVEL" -> "($value%)"
            else -> "($value°C)"
        }
    }

    private fun order(name: String): Int =
        ORDER.indexOf(name).let { if (it < 0) ORDER.size else it }
}
