package com.hyteck.bmwf07launcher.obd

import android.os.SystemClock
import java.util.Locale

/**
 * v4.20 — the ELM327 conversation over an [ObdLink].
 *
 * Everything here blocks on the link and runs on the `MN-OBD` thread. A command that gets no
 * answer is not an error to raise: the car's bus may be asleep, the adapter may still be booting.
 * The caller gets an empty string, the poll skips that value, and the loop goes on. Nothing in this
 * class throws to the UI.
 */
class Elm327(private val link: ObdLink) {

    /**
     * False once the adapter has answered `?` to `ATCEA`: this firmware has no extended
     * addressing, so the routes that need it are skipped and the address byte goes into the
     * payload instead (v5.1).
     */
    @Volatile
    var extendedAddressSupported: Boolean = true
        private set

    /** True once the one post-`ATCEA` check of the standard PIDs has been made (v5.1). */
    private var ceaRestoreChecked = false

    /**
     * Counts frames the link refused to take. The manager treats a burst of them as a dead link
     * (the adapter went to sleep, the car's ignition went off) — a timeout on the car's bus is not
     * counted, because `NO DATA` there is normal.
     */
    @Volatile
    var writeFailures: Int = 0
        private set

    /** `ATZ`-`ATSP0` and version read. False means the adapter never answered. */
    fun handshake(notes: (String) -> Unit): Triple<String, String, Double?> {
        // ATZ reboots the adapter; the first `>` usually arrives after ~1 s.
        val reset = command("ATZ", 4000)
        notes("ATZ → ${tidy(reset).ifBlank { "(응답 없음)" }}")
        pause(500)
        drain()

        for (setup in listOf("ATE0", "ATL0", "ATS0", "ATH0")) {
            val answer = command(setup, 1500)
            notes("$setup → ${tidy(answer).ifBlank { "(응답 없음)" }}")
        }
        val protocol = command("ATSP0", 3000)
        notes("ATSP0 → ${tidy(protocol).ifBlank { "(응답 없음)" }}")
        val identity = command("ATI", 2000)
        notes("ATI → ${tidy(identity).ifBlank { "(응답 없음)" }}")
        val voltage = voltage()
        notes("ATRV → ${voltage?.let { "%.1fV".format(it) } ?: "(응답 없음)"}")
        return Triple(tidy(identity), tidy(protocol), voltage)
    }

    /** Sends one command and collects the answer up to the `>` prompt. */
    fun command(text: String, timeoutMs: Long = 2500): String {
        if (!link.write((text + "\r").toByteArray(Charsets.US_ASCII))) {
            writeFailures++
            return ""
        }
        val buffer = StringBuilder()
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (SystemClock.elapsedRealtime() < deadline) {
            val chunk = link.read(200)
            if (chunk.isEmpty()) continue
            buffer.append(String(chunk, Charsets.US_ASCII))
            if (buffer.indexOf(">") >= 0) break
        }
        return buffer.toString()
    }

    /** Reads and throws away anything the adapter still had queued. */
    fun drain() {
        var guard = 0
        while (guard++ < 8) {
            val chunk = link.read(60)
            if (chunk.isEmpty()) break
        }
    }

    // ------------------------------------------------------------------ PIDs

    fun voltage(): Double? {
        val raw = command("ATRV", 1500)
        return parseVoltage(raw)
    }

    /** `0105` — coolant temperature (`A - 40`). */
    fun coolant(): Int? {
        val data = pid("0105", 0x05, 2500) ?: return null
        if (data.isEmpty()) return null
        return data[0] - 40
    }

    /** `010C` — engine speed in rpm (`((A*256)+B) / 4`). */
    fun rpm(): Int? {
        val data = pid("010C", 0x0C, 2500) ?: return null
        if (data.size < 2) return null
        return ((data[0] shl 8) or data[1]) / 4
    }

    /** `010D` — vehicle speed in km/h (`A`). */
    fun speed(): Int? {
        val data = pid("010D", 0x0D, 2500) ?: return null
        if (data.isEmpty()) return null
        return data[0]
    }

    /** `010B` — intake manifold absolute pressure in kPa (`A`), the boost figure on the N57. */
    fun intakeKpa(): Int? {
        val data = pid("010B", 0x0B, 2500) ?: return null
        if (data.isEmpty()) return null
        return data[0]
    }

    /** `0133` — ambient (barometric) pressure in kPa (`A`). v4.21: the boost figure's zero. */
    fun baroKpa(): Int? {
        val data = pid("0133", 0x33, 2500) ?: return null
        if (data.isEmpty()) return null
        return data[0]
    }

    /** `015C` — engine oil temperature in °C (`A - 40`). v4.21. */
    fun oilTemp(): Int? {
        val data = pid("015C", 0x5C, 2500) ?: return null
        if (data.isEmpty()) return null
        return data[0] - 40
    }

    /** `012F` — fuel tank level in % (`A * 100 / 255`). v4.21. */
    fun fuelLevel(): Int? {
        val data = pid("012F", 0x2F, 2500) ?: return null
        if (data.isEmpty()) return null
        return (data[0] * 100 / 255).coerceIn(0, 100)
    }

    /** `015E` — engine fuel rate in L/h (`((A*256)+B) / 20`). v4.21. */
    fun fuelRate(): Double? {
        val data = pid("015E", 0x5E, 2500) ?: return null
        if (data.size < 2) return null
        return ((data[0] shl 8) or data[1]) / 20.0
    }

    /** `0110` — MAF air flow in g/s (`((A*256)+B) / 100`). v4.21, the fallback for consumption. */
    fun maf(): Double? {
        val data = pid("0110", 0x10, 2500) ?: return null
        if (data.size < 2) return null
        return ((data[0] shl 8) or data[1]) / 100.0
    }

    /**
     * v5.1 — one way of reaching a module on the car's bus.
     *
     * A BMW F-series car is not one plain OBD-II device: the values this launcher wants (engine
     * oil, gearbox oil, the gear, the particle filter) live in the DDE, the EGS and the KOMBI, and
     * those modules only answer a `22 xx xx` read when the request carries their own target
     * address. Three routes exist on this car and the unit's firmware decides which one works:
     *
     *  - [extendedAddress] — D-CAN extended addressing: `ATCEA 12` makes the adapter put `12` in
     *    front of the payload, the way BMW's own tools address the DDE on header `6F1`;
     *  - [framePrefix] — the same address byte written into the request itself (`12 22 58 06`),
     *    for a clone whose `ATCEA` is missing or ignored;
     *  - plain 11-bit (`7E0`, `7E1`) UDS, and the OBD-II broadcast (`7DF`) as the last candidate.
     *
     * The route is picked by probing once per connection (see `ObdManager`), never guessed at.
     */
    data class Route(
        /** What the log and the settings screen call this route. */
        val label: String,
        /** The CAN header the request goes out on (`ATSH`). */
        val header: String,
        /** `ATCEA` extended address, or null for a request without one. */
        val extendedAddress: String? = null,
        /** Address byte written into the payload itself when `ATCEA` is not usable. */
        val framePrefix: String? = null
    )

    /**
     * v5.1 — runs [block] with the adapter pointed at one module and always puts it back.
     *
     * Everything the launcher does afterwards (`010C`, `010D`, the standard PIDs the HUD reads
     * every second) needs the OBD-II broadcast header, so a route is never left in place: the
     * `finally` sends `ATSH 7DF` again, and clears an extended address it set. Nothing here throws:
     * an adapter that answers `?` to `ATCEA` simply sends the request without the address byte, and
     * the caller sees `NO DATA` and moves to the next route.
     */
    fun <T> withHeader(header: String, cea: String? = null, cra: String? = null, block: () -> T): T {
        // The plain broadcast needs no setting up and no restoring — that is the fast path the
        // one-second PID poll takes.
        if (header.equals(BROADCAST_HEADER, true) && cea == null && cra == null) return block()
        var usedCea = false
        try {
            if (cra != null) command("ATCRA $cra", 700)
            if (cea != null) {
                if (!extendedAddressSupported) return block()
                val answer = command("ATCEA $cea", 700)
                if (isRefused(answer)) {
                    extendedAddressSupported = false
                    ObdLog.add("ATCEA 를 지원하지 않는 어댑터 — 주소 바이트를 직접 넣는 경로로 시도합니다")
                    return block()
                }
                usedCea = true
            }
            command("ATSH $header", 700)
            return block()
        } finally {
            command("ATSH $BROADCAST_HEADER", 700)
            if (usedCea) {
                command("ATCEA 00", 700)
                verifyBroadcastHeader()
            }
            if (cra != null) command("ATCRA 7FF", 700)
        }
    }

    /**
     * Confirms, once per session, that clearing the extended address really put the adapter back on
     * the OBD-II broadcast.
     *
     * If a firmware kept the address byte, every standard PID (`010C`, `010D` and the rest of the
     * HUD) would fail from then on — a far worse fault than a missing oil temperature. The check is
     * one `0100`, and when it does not parse, the extended route is dropped for the rest of the
     * session and the protocol is re-detected, so the launcher keeps its speed and revs.
     */
    private fun verifyBroadcastHeader() {
        if (ceaRestoreChecked) return
        ceaRestoreChecked = true
        val answer = command("0100", 1500)
        if (parsePid(answer, 0x00) == null) {
            extendedAddressSupported = false
            ObdLog.add("ATCEA 복구를 확인하지 못했습니다 — 이후 표준 주소만 사용합니다")
            command("ATSP0", 2000)
        }
    }

    /** `?` and `ERROR` are how every ELM327 clone says "I do not know that command". */
    private fun isRefused(answer: String): Boolean {
        val cleaned = tidy(answer)
        return cleaned == "?" || cleaned.contains("?") || cleaned.uppercase().contains("ERROR")
    }

    /**
     * v5.1 — `22 <DID>` asked of one specific module.
     *
     * [timeoutMs] is short here on purpose: the probe tries a handful of candidates before it
     * finds the one a module answers, and each of them must not cost a second and a half.
     */
    fun readDid(route: Route, did: Int, timeoutMs: Long = 1500): IntArray? {
        if (route.extendedAddress != null && !extendedAddressSupported) return null
        val didText = "22%04X".format(did)
        val request = if (route.framePrefix != null) "${route.framePrefix} $didText" else didText
        val raw = withHeader(route.header, route.extendedAddress) { command(request, timeoutMs) }
        if (raw.isBlank()) return null
        return parseDid(raw, did)
    }

    /**
     * BMW UDS `22 <DID>` (ReadDataByIdentifier) — the data bytes of the `62 <DID>` answer.
     *
     * v4.21 reads the enhanced values this way: transmission oil temperature, gear, DPF soot mass
     * and filter temperature. v5.1 asks these of the module that holds them (see [Route]); a module
     * that does not answer, a negative answer (`7F 22 …`) or `NO DATA` all simply return `null`,
     * and the bar keeps `--` for that field.
     */
    fun readDid(did: Int, timeoutMs: Long = 2500): IntArray? {
        val request = "22%04X".format(did)
        val raw = command(request, timeoutMs)
        if (raw.isBlank()) return null
        return parseDid(raw, did)
    }

    /** Returns the data bytes of a mode-01 answer, or null when there is no usable answer. */
    private fun pid(command: String, pid: Int, timeoutMs: Long): IntArray? {
        val raw = command(command, timeoutMs)
        return parsePid(raw, pid)
    }

    // --------------------------------------------------------------- parsing

    companion object {

        /** The OBD-II functional broadcast: where the standard PIDs live. */
        const val BROADCAST_HEADER = "7DF"

        /** `12.6V` / `12.6 V` → 12.6. */
        fun parseVoltage(raw: String): Double? {
            val match = Regex("(\\d{1,2}\\.\\d)\\s*V").find(raw) ?: return null
            return match.groupValues[1].toDoubleOrNull()
        }

        /**
         * Finds the `41 <pid> …` answer among echo, blank lines and the `>` prompt.
         *
         * Accepts both `41 05 7B` and the space-less `41057B`, because clones differ in how they
         * echo; a negative answer (`7F 01 12`), `NO DATA`, `?` or `STOPPED` simply yields null and
         * the poll moves on.
         */
        fun parsePid(raw: String, pid: Int): IntArray? {
            if (raw.isBlank()) return null
            val pidHex = "%02X".format(pid)
            for (line in raw.split('\r', '\n')) {
                val cleaned = line.replace(">", " ").trim()
                if (cleaned.isEmpty()) continue
                val upper = cleaned.uppercase()
                if (upper.contains("NO DATA") || upper.contains("STOPPED") ||
                    upper.contains("UNABLE") || upper.contains("ERROR") || upper == "?"
                ) {
                    continue
                }
                // Spaced form.
                val tokens = cleaned.split(' ', '\t').filter { it.isNotEmpty() }
                var start = -1
                for (index in 0 until tokens.size - 1) {
                    if (tokens[index].equals("41", true) && tokens[index + 1].equals(pidHex, true)) {
                        start = index + 2
                        break
                    }
                }
                if (start >= 0) {
                    val bytes = tokens.drop(start).mapNotNull { hexByte(it) }
                    if (bytes.isNotEmpty()) return bytes.toIntArray()
                }
                // Compact form: 41057B
                val compact = cleaned.replace(" ", "")
                if (compact.length >= 6 && compact.length % 2 == 0 &&
                    compact.startsWith("41$pidHex", true)
                ) {
                    val body = compact.substring(4)
                    val bytes = ArrayList<Int>()
                    var index = 0
                    while (index + 1 < body.length) {
                        val value = body.substring(index, index + 2).toIntOrNull(16) ?: return null
                        bytes.add(value)
                        index += 2
                    }
                    if (bytes.isNotEmpty()) return bytes.toIntArray()
                }
            }
            return null
        }

        private fun hexByte(token: String): Int? {
            if (token.length > 2) return null
            return token.toIntOrNull(16)
        }


        /**
         * Finds the `62 <DID high> <DID low> …` answer of a mode-22 read.
         *
         * v4.21: the adapter runs with headers off (`ATH0`), so the module that answered is not in
         * the text — the service byte and the two DID bytes are what identify the answer. A
         * negative answer (`7F 22 31`), `NO DATA`, `?` or a different DID returns `null`.
         */
        fun parseDid(raw: String, did: Int): IntArray? {
            if (raw.isBlank()) return null
            val high = "%02X".format((did shr 8) and 0xFF)
            val low = "%02X".format(did and 0xFF)
            val marker = "62$high$low"
            for (line in raw.split('\r', '\n')) {
                val cleaned = line.replace(">", " ").trim()
                if (cleaned.isEmpty()) continue
                // One form for every clone: no spaces (the handshake sends `ATS0`), so the answer
                // is read as one hex run and the `62 <DID>` pair is looked for anywhere in it.
                // v5.1: a D-CAN answer can carry the address bytes in front (`F1 12 62 58 06 …`),
                // so the marker is no longer required to start the line.
                val compact = cleaned
                    .replace(" ", "")
                    .replace("\t", "")
                    .uppercase(Locale.US)
                if (compact.contains("NODATA") || compact.contains("STOPPED") ||
                    compact.contains("UNABLE") || compact.contains("ERROR") || compact == "?"
                ) {
                    continue
                }
                if (compact.startsWith("7F")) continue
                val at = compact.indexOf(marker)
                if (at < 0) continue
                val body = compact.substring(at + marker.length)
                if (body.isEmpty() || body.length % 2 != 0) continue
                val bytes = ArrayList<Int>()
                var index = 0
                var good = true
                while (index + 1 < body.length) {
                    val value = body.substring(index, index + 2).toIntOrNull(16)
                    if (value == null) {
                        good = false
                        break
                    }
                    bytes.add(value)
                    index += 2
                }
                if (good && bytes.isNotEmpty()) return bytes.toIntArray()
            }
            return null
        }

        /** Collapses an adapter answer into one log line. */
        fun tidy(raw: String): String {
            if (raw.isBlank()) return ""
            return raw.replace("\r", " ")
                .replace("\n", " ")
                .replace(">", " ")
                .replace(Regex("\\s+"), " ")
                .trim()
                .take(120)
        }

        private fun pause(millis: Long) {
            try {
                Thread.sleep(millis)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
    }
}
