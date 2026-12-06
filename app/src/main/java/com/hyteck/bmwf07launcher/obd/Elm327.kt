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
     * v5.2 — what the last [readDid] got back, so the probe can say *why* a candidate failed:
     * `DATA`, `NO DATA`, `7F 22 31` (the module answered but does not know the DID) or `?`.
     * Blank once a session's route probing has not asked anything yet.
     */
    @Volatile
    var lastDidOutcome: String = ""
        private set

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
        // v5.18: this app only ever reads. Anything that is not an adapter `AT` command or a read
        // request (modes 01/02/03/07/09/0A, UDS `22`, optionally behind one extended-address byte)
        // is refused before it reaches the car's bus, so a bad candidate list or a typo can never
        // send a write, a routine or a DTC clear.
        if (!isReadOnlyRequest(text)) return ""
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

    fun voltage(timeoutMs: Long = 1500): Double? {
        val raw = command("ATRV", timeoutMs)
        return parseVoltage(raw)
    }

    /** `0105` — coolant temperature (`A - 40`). */
    fun coolant(timeoutMs: Long = SLOW_TIMEOUT_MS): Int? {
        val data = pid("0105", 0x05, timeoutMs) ?: return null
        if (data.isEmpty()) return null
        return data[0] - 40
    }

    /**
     * `010C` — engine speed in rpm (`((A*256)+B) / 4`).
     *
     * v5.2: the timeout is the fast one by default. This is read in the tight loop that must never
     * wait on a probe, so a bus that is asleep costs [FAST_TIMEOUT_MS] and not two and a half
     * seconds — the speed and the revs come back on the next round either way.
     */
    fun rpm(timeoutMs: Long = FAST_TIMEOUT_MS): Int? {
        val data = pid("010C", 0x0C, timeoutMs) ?: return null
        if (data.size < 2) return null
        return ((data[0] shl 8) or data[1]) / 4
    }

    /** `010D` — vehicle speed in km/h (`A`). v5.2: fast timeout, like [rpm]. */
    fun speed(timeoutMs: Long = FAST_TIMEOUT_MS): Int? {
        val data = pid("010D", 0x0D, timeoutMs) ?: return null
        if (data.isEmpty()) return null
        return data[0]
    }

    /** `010B` — intake manifold absolute pressure in kPa (`A`), the boost figure on the N57. */
    fun intakeKpa(timeoutMs: Long = SLOW_TIMEOUT_MS): Int? {
        val data = pid("010B", 0x0B, timeoutMs) ?: return null
        if (data.isEmpty()) return null
        return data[0]
    }

    /** `0133` — ambient (barometric) pressure in kPa (`A`). v4.21: the boost figure's zero. */
    fun baroKpa(timeoutMs: Long = SLOW_TIMEOUT_MS): Int? {
        val data = pid("0133", 0x33, timeoutMs) ?: return null
        if (data.isEmpty()) return null
        return data[0]
    }

    /** `015C` — engine oil temperature in °C (`A - 40`). v4.21. v5.2: timeout is the caller's. */
    fun oilTemp(timeoutMs: Long = SLOW_TIMEOUT_MS): Int? {
        val data = pid("015C", 0x5C, timeoutMs) ?: return null
        if (data.isEmpty()) return null
        return data[0] - 40
    }

    /** `012F` — fuel tank level in % (`A * 100 / 255`). v4.21. v5.2: timeout is the caller's. */
    fun fuelLevel(timeoutMs: Long = SLOW_TIMEOUT_MS): Int? {
        val data = pid("012F", 0x2F, timeoutMs) ?: return null
        if (data.isEmpty()) return null
        return (data[0] * 100 / 255).coerceIn(0, 100)
    }

    /** `015E` — engine fuel rate in L/h (`((A*256)+B) / 20`). v4.21. v5.2: timeout is the caller's. */
    fun fuelRate(timeoutMs: Long = SLOW_TIMEOUT_MS): Double? {
        val data = pid("015E", 0x5E, timeoutMs) ?: return null
        if (data.size < 2) return null
        return ((data[0] shl 8) or data[1]) / 20.0
    }

    /** `0110` — MAF air flow in g/s (`((A*256)+B) / 100`). v4.21, the fallback for consumption. */
    fun maf(timeoutMs: Long = SLOW_TIMEOUT_MS): Double? {
        val data = pid("0110", 0x10, timeoutMs) ?: return null
        if (data.size < 2) return null
        return ((data[0] shl 8) or data[1]) / 100.0
    }

    /**
     * v5.4 — `0166` mass air flow sensor A/B, in g/s.
     *
     * The answer carries one status byte per sensor and the two air flows; a DDE that answers the
     * short 2/3-byte form in its place is read with its one status byte. `g/s = raw / 32`, which is
     * the resolution SAE J1979 gives this PID (`0.03125 g/s` per count).
     */
    fun mafSensor(timeoutMs: Long = SLOW_TIMEOUT_MS): Double? {
        val data = pid("0166", 0x66, timeoutMs) ?: return null
        if (data.size < 2) return null
        val raw = when {
            data.size >= 5 -> (data[2] shl 8) or data[3]
            data.size >= 3 -> (data[1] shl 8) or data[2]
            else -> (data[0] shl 8) or data[1]
        }
        val grams = raw / 32.0
        return grams.takeIf { it in 0.0..400.0 }
    }

    /**
     * v5.4 — `0162` actual engine torque as a percentage of the reference torque (`A - 125`).
     *
     * Negative under engine braking, which is why the value is returned as it comes: the caller
     * makes the Nm out of it (`0163`).
     */
    fun torquePercent(timeoutMs: Long = SLOW_TIMEOUT_MS): Int? {
        val data = pid("0162", 0x62, timeoutMs) ?: return null
        if (data.isEmpty()) return null
        return data[0] - 125
    }

    /** v5.4 — `0163` the engine's reference torque in Nm (`(A*256)+B`). */
    fun referenceTorqueNm(timeoutMs: Long = SLOW_TIMEOUT_MS): Int? {
        val data = pid("0163", 0x63, timeoutMs) ?: return null
        if (data.size < 2) return null
        return (data[0] shl 8) or data[1]
    }

    /**
     * v5.4 — `0100`/`0120`/`0140`/`0160`: the four supported-PID bitmaps, 4 bytes each.
     *
     * Bit 7 of the first byte is PID `page+1`, bit 0 of the fourth is PID `page+32`; a page the
     * adapter answers with fewer than four bytes is not a bitmap and is returned as null.
     */
    fun supportedPidBitmap(page: Int, timeoutMs: Long = 1200): IntArray? {
        val data = pid("01%02X".format(page), page, timeoutMs) ?: return null
        if (data.size < 4) return null
        return intArrayOf(data[0], data[1], data[2], data[3])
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
        val framePrefix: String? = null,
        /**
         * v5.2 — the 11-bit id the answer comes back on (`ATCRA 612`, `618`, `660`), so the other
         * modules' chatter on the same bus does not end up in the answer. [null] leaves the
         * adapter receiving everything.
         */
        val filter: String? = null
    )

    /**
     * v5.2 — runs [block] with the adapter pointed at one module and always puts it back.
     *
     * Everything the launcher does afterwards (`010C`, `010D`, the standard PIDs the HUD reads
     * many times a second) needs the OBD-II broadcast header, so a route is never left in place.
     * The `finally` restores in this order, and every one of these is the parameterless form:
     *
     *  1. `ATSH 7DF` — back to the functional broadcast;
     *  2. `ATCRA` with **no argument** — clears the receive filter. (`ATCRA 7FF` is *not* the same
     *     thing: it leaves a filter that only lets `7FF` through, so the `7E8`/`7E9` answers to
     *     `010C`/`010D` would be dropped and the speed and revs would go dead — the exact fault
     *     v5.1 shipped with.);
     *  3. `ATCEA` with **no argument** — clears the extended address. (`ATCEA 00` makes the adapter
     *     prepend a `00` address byte to every later request, which is why every standard PID read
     *     `NO DATA` in the car.)
     *
     * Nothing here throws: an adapter that answers `?` to `ATCEA` simply sends the request without
     * the address byte, and the caller sees `NO DATA` and moves to the next route.
     */
    fun <T> withHeader(header: String, cea: String? = null, cra: String? = null, block: () -> T): T {
        // The plain broadcast needs no setting up and no restoring — that is the fast path the
        // one-second PID poll takes.
        if (header.equals(BROADCAST_HEADER, true) && cea == null && cra == null) return block()
        // A session that already found this firmware cannot do extended addressing goes straight
        // to the request: the caller's route list carries the frame-prefix fallback after it.
        if (cea != null && !extendedAddressSupported) return block()
        var usedCea = false
        var usedCra = false
        try {
            if (cea != null) {
                val answer = command("ATCEA $cea", 700)
                if (isRefused(answer)) {
                    extendedAddressSupported = false
                    ObdLog.add("ATCEA 를 지원하지 않는 어댑터 — 주소 바이트를 직접 넣는 경로로 시도합니다")
                    return block()
                }
                usedCea = true
            }
            if (cra != null) {
                // v5.2: only this module's answer. The filter alone would silence the HUD's own
                // PIDs, which is why it is cleared again in the `finally` below.
                val answer = command("ATCRA $cra", 700)
                usedCra = !isRefused(answer) && tidy(answer).isNotEmpty()
            }
            command("ATSH $header", 700)
            return block()
        } finally {
            command("ATSH $BROADCAST_HEADER", 700)
            if (usedCra) clearReceiveFilter()
            if (usedCea) {
                command("ATCEA", 500)
                verifyBroadcastHeader()
            }
        }
    }

    /**
     * v5.2 — removes the receive filter with the parameterless `ATCRA`.
     *
     * Some clones answer `?` to `ATCRA` alone (their datasheet only documents the set form), so
     * `ATAR` (automatic receive address) is the second try. A filter left in place is the worst
     * outcome here, so the return value is only used for the log line.
     */
    private fun clearReceiveFilter() {
        val answer = command("ATCRA", 600)
        if (isRefused(answer) || tidy(answer).isEmpty()) {
            val auto = command("ATAR", 600)
            ObdLog.add("ATCRA 해제 → ATAR ${tidy(auto).ifBlank { "(응답 없음)" }}")
        }
    }

    /**
     * Confirms, once per session, that clearing the extended address really put the adapter back on
     * the OBD-II broadcast.
     *
     * If a firmware kept the address byte, every standard PID (`010C`, `010D` and the rest of the
     * HUD) would fail from then on — a far worse fault than a missing oil temperature. The check is
     * one `0100`; when it does not parse, `ATCEA` and `ATCRA` are sent once more and the extended
     * route is dropped for the rest of the session, so the launcher keeps its speed and revs.
     */
    private fun verifyBroadcastHeader() {
        if (ceaRestoreChecked) return
        ceaRestoreChecked = true
        if (pid("0100", 0x00, 1500) != null) return
        ObdLog.add("ATCEA 복구를 확인하지 못했습니다 — 다시 풀고 이후 표준 주소만 사용합니다")
        command("ATCEA", 500)
        clearReceiveFilter()
        extendedAddressSupported = false
        if (pid("0100", 0x00, 1500) == null) {
            ObdLog.add("0100 이 여전히 응답하지 않습니다 — 프로토콜을 다시 잡습니다")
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
        val raw = withHeader(route.header, route.extendedAddress, route.filter) { command(request, timeoutMs) }
        val data = if (raw.isBlank()) null else parseDid(raw, did)
        lastDidOutcome = outcomeOf(raw, data)
        return data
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
        val data = if (raw.isBlank()) null else parseDid(raw, did)
        lastDidOutcome = outcomeOf(raw, data)
        return data
    }

    /**
     * v5.4 — one `22 <DID>` for the settings screen's scan, answered as raw hex.
     *
     * The scan exists to find out which DIDs this car holds, so the answer itself is what matters: a
     * positive answer is returned as `62 40 3B 12` (at most [SCAN_MAX_BYTES] bytes), and everything
     * else — `NO DATA`, a negative `7F 22 22`, `?` — is null and is not logged.
     */
    fun scanDid(did: Int, timeoutMs: Long = SCAN_TIMEOUT_MS): String? {
        val raw = command("22%04X".format(did), timeoutMs)
        return parsePositiveDid(raw, did)
    }

    /**
     * v5.5 — the same scan on one module's own header (`7E1`, the ZF 8HP gearbox).
     *
     * The gearbox does not answer this unit's OBD broadcast, so its DIDs can only be found by
     * addressing it: the header is set around the single read and the broadcast put back
     * afterwards, exactly like every other read on a [Route]. The answer comes back as raw hex in
     * the same form [scanDid] gives, so one log line reads the same for either route.
     */
    fun scanDid(route: Route, did: Int, timeoutMs: Long = SCAN_TIMEOUT_MS): String? {
        val request = "22%04X".format(did)
        val raw = withHeader(route.header, route.extendedAddress, route.filter) {
            command(request, timeoutMs)
        }
        return parsePositiveDid(raw, did)
    }

    /**
     * v5.2 — what happened to one `22 <DID>` read, in the words the log uses.
     *
     * `NO DATA` is the adapter/shape of the request (the module never answered); `부정 응답 7F 22 31`
     * is the module answering "I do not have that DID" — the difference tells the car's own log
     * whether a route reaches the module at all, without another session.
     */
    private fun outcomeOf(raw: String, data: IntArray?): String {
        if (data != null) return "DATA"
        if (raw.isBlank()) return "응답 없음"
        for (line in raw.split('\r', '\n')) {
            val cleaned = line.replace(">", " ").trim()
            if (cleaned.isEmpty()) continue
            val compact = cleaned.replace(" ", "").uppercase(Locale.US)
            if (compact.contains("NODATA")) return "NO DATA"
            if (compact.contains("STOPPED")) return "STOPPED"
            if (compact.startsWith("7F")) return "부정 응답 ${tidy(cleaned)}"
            if (compact == "?" || compact.contains("ERROR")) return "?"
            return "해석 불가 (${tidy(cleaned)})"
        }
        return "응답 없음"
    }

    /** Returns the data bytes of a mode-01 answer, or null when there is no usable answer. */
    private fun pid(command: String, pid: Int, timeoutMs: Long): IntArray? {
        val raw = command(command, timeoutMs)
        return parsePid(raw, pid)
    }

    // --------------------------------------------------------------- parsing

    companion object {
        private val READ_REQUEST = Regex(
            "^(01|02|07|09|0A)[0-9A-F]{2,}$|^03$|^([0-9A-F]{2})?22[0-9A-F]{4}$"
        )

        /** True for an ELM `AT…` command or a read-only OBD/UDS request (spaces ignored). */
        internal fun isReadOnlyRequest(text: String): Boolean {
            val t = text.trim().uppercase()
            if (t.startsWith("AT")) return true
            return READ_REQUEST.matches(t.replace(" ", ""))
        }


        /** The OBD-II functional broadcast: where the standard PIDs live. */
        const val BROADCAST_HEADER = "7DF"

        /**
         * v5.2 — how long the tight loop waits for `010C`/`010D`. Two of these plus the gap is the
         * worst case between two speed readings that are both on the road, so a silent bus costs a
         * moment and not the whole thread.
         */
        const val FAST_TIMEOUT_MS = 600L

        /** The unhurried values (voltage, coolant, oil/fuel PIDs) — unchanged from v4.21. */
        const val SLOW_TIMEOUT_MS = 2500L

        /**
         * v5.4 — the scan's own timeout. On the broadcast a module answers in tens of milliseconds
         * or not at all, and the scan asks 1280 DIDs: 120 ms each keeps the worst case bounded.
         */
        const val SCAN_TIMEOUT_MS = 120L

        /** How many bytes of a scan answer the log line shows. */
        const val SCAN_MAX_BYTES = 12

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

        /**
         * v5.4 — the whole `62 <DID> …` answer of a mode-22 read as spaced hex, or null.
         *
         * The same walk [parseDid] does, but the bytes before the data (the service byte and the
         * two DID bytes) are kept, because the scan's log line has to show what actually came back.
         */
        fun parsePositiveDid(raw: String, did: Int): String? {
            if (raw.isBlank()) return null
            val marker = "62" + "%02X%02X".format((did shr 8) and 0xFF, did and 0xFF)
            for (line in raw.split('\r', '\n')) {
                val compact = line.replace(">", " ")
                    .replace(Regex("\\s+"), "")
                    .uppercase(Locale.US)
                if (compact.isEmpty()) continue
                if (compact.contains("NODATA") || compact.contains("STOPPED") ||
                    compact.contains("UNABLE") || compact.contains("ERROR") || compact == "?"
                ) {
                    continue
                }
                if (compact.startsWith("7F")) continue
                val at = compact.indexOf(marker)
                if (at < 0) continue
                val body = compact.substring(at)
                if (body.length % 2 != 0) continue
                return body.chunked(2).take(SCAN_MAX_BYTES).joinToString(" ")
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
