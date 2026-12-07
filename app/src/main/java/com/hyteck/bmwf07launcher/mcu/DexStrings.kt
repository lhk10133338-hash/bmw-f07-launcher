package com.hyteck.bmwf07launcher.mcu

/**
 * v5.20 (2026-12-07) — the string table of one DEX, read once and ranked.
 *
 * The `올인원 MCU 탐지` press asks `com.ts.MainUI` (and its siblings) what they would broadcast or
 * which class holds the CAN frame, and the cheapest honest answer is the one inside their own APK:
 * the class and action names sit in the DEX string table as plain text. This walks that table —
 * header → `string_ids` → `string_data_item` — with every offset bounds-checked, and keeps only the
 * strings [McuProbeText.dexCandidate] recognises. Nothing is loaded, nothing is executed, and a
 * damaged or unexpected DEX ends the walk instead of throwing.
 *
 * v5.19 stopped after the first 24 matches, which meant table order decided what the box showed,
 * and table order is alphabetical: `ACTION_ARGUMENT_*` came before `ACTION_CAN_LAUNCHER_CMD`, and
 * `com.ts.can.bmw.zmyt.CanBm…` was never reached. v5.20 walks the **whole** table and returns the
 * best 30 by score, so the BMW CAN path and the CAN-data path are in the box whatever position they
 * sit at. The walk's cost is one pass per DEX, which the probe does on its own thread.
 *
 * Kept free of Android so a synthetic DEX in `McuProbeTest` can be walked on the JVM.
 */
internal object DexStrings {

    /** Magic every DEX starts with. */
    private val MAGIC = byteArrayOf(0x64, 0x65, 0x78, 0x0A) // "dex\n"

    /** The DEX header's own size; the string table cannot start before it. */
    private const val HEADER_SIZE = 0x70

    /** Where `string_ids_size` and `string_ids_off` sit in the header. */
    private const val STRING_IDS_SIZE_OFF = 0x38
    private const val STRING_IDS_OFF_OFF = 0x3C

    /** One string is longer than this when it is a message, not a name. */
    private const val MAX_STRING_BYTES = 512

    /**
     * How many candidates are held per score band while the table is walked. A vendor DEX has tens
     * of thousands of strings and only a few hundred could ever be hints; the cap keeps a hostile
     * or merely huge table from growing the probe's memory.
     */
    private const val BAND_CAP = 96

    /** What one walk of a DEX yields: ranked hints and the action names worth asking about. */
    data class Scan(
        /** Class/action/path strings with their score, most useful first. */
        val ranked: List<McuProbeText.DexCandidate> = emptyList(),
        /** Bare CAN command constants (`ACTION_CAN_LAUNCHER_CMD`) the sniff can listen for. */
        val shortActions: List<String> = emptyList(),
        /** Full dotted action names (`com.ts.can.ACTION_CAN_DATA`) for the platform to confirm. */
        val actionCandidates: List<String> = emptyList(),
        /** v5.21: AIDL surfaces named in the DEX (`…ITsCarService$Stub`, `…$Stub$Proxy`, `…ICan`). */
        val aidl: List<String> = emptyList(),
        /** v5.21: the vendor service classes the DEX names (`TsCarService`, `CanDataLogService`). */
        val services: List<String> = emptyList(),
        /** v5.21: vehicle-data methods/fields, most useful first (`getSpeed`, `GearPos`, …). */
        val api: List<String> = emptyList()
    ) {
        /** The hint texts only. */
        val hints: List<String> get() = ranked.map { it.text }
    }

    /**
     * Walks [bytes] once and returns its best [hintLimit] hints, plus up to [actionLimit] of each
     * action form.
     *
     * An empty hint list means either a DEX with nothing worth naming or one that could not be
     * walked; [readable] says which, so the caller can write `읽지 못함` instead of `0개`.
     */
    fun scan(bytes: ByteArray, hintLimit: Int = 30, actionLimit: Int = 40): Scan {
        val high = LinkedHashMap<String, Int>()
        val mid = LinkedHashMap<String, Int>()
        val low = LinkedHashMap<String, Int>()
        val shortActions = LinkedHashSet<String>()
        val actionCandidates = LinkedHashSet<String>()
        // v5.21: the AIDL surface and the vehicle-data API are collected in the same walk, because a
        // second pass over a 20 MB DEX is another second of the user's press.
        val aidl = LinkedHashSet<String>()
        val services = LinkedHashSet<String>()
        val api = LinkedHashMap<String, Int>()
        forEachString(bytes) { raw ->
            McuProbeText.dexCandidate(raw)?.let { candidate ->
                val band = when {
                    candidate.score >= 84 -> high
                    candidate.score >= 60 -> mid
                    else -> low
                }
                val known = band[candidate.text]
                when {
                    known == null -> if (band.size < BAND_CAP) band[candidate.text] = candidate.score
                    candidate.score > known -> band[candidate.text] = candidate.score
                }
            }
            McuProbeText.shortAction(raw)?.let {
                if (shortActions.size < actionLimit) shortActions.add(it)
            }
            McuProbeText.actionCandidate(raw)?.let {
                if (actionCandidates.size < actionLimit) actionCandidates.add(it)
            }
            McuProbeText.aidlName(raw)?.let {
                if (aidl.size < McuProbeText.MAX_AIDL) aidl.add(it)
            }
            McuProbeText.serviceClass(raw)?.let {
                if (services.size < McuProbeText.MAX_AIDL) services.add(it)
            }
            McuProbeText.vehicleApi(raw)?.let { hit ->
                val known = api[hit.text]
                when {
                    known == null -> if (api.size < McuProbeText.MAX_API * 2) api[hit.text] = hit.score
                    hit.score > known -> api[hit.text] = hit.score
                }
            }
            true
        }
        val ranked = ArrayList<Map.Entry<String, Int>>(high.size + mid.size + low.size)
        ranked.addAll(high.entries)
        ranked.addAll(mid.entries)
        ranked.addAll(low.entries)
        ranked.sortWith(compareByDescending { it.value })
        return Scan(
            ranked = ranked.take(hintLimit).map { McuProbeText.DexCandidate(it.key, it.value) },
            shortActions = shortActions.toList(),
            actionCandidates = actionCandidates.toList(),
            aidl = aidl.toList(),
            services = services.toList(),
            api = api.entries.sortedWith(compareByDescending { it.value })
                .take(McuProbeText.MAX_API)
                .map { it.key }
        )
    }

    /** The ranked hints only — the shape the earlier tests and callers use. */
    fun candidates(bytes: ByteArray, limit: Int = 30): List<String> = scan(bytes, limit).hints

    /**
     * The strings that could be a full intent action (`com.ts.can.ACTION_CAN_DATA`), at most
     * [limit]. Each one is still a guess — the caller puts it to the platform
     * (`queryBroadcastReceivers`) before it is used or written down.
     */
    fun actionCandidates(bytes: ByteArray, limit: Int = 20): List<String> =
        scan(bytes, actionLimit = limit).actionCandidates

    /** True when [bytes] carries a DEX magic and a string table inside its own length. */
    fun readable(bytes: ByteArray): Boolean {
        if (bytes.size < HEADER_SIZE) return false
        for (index in MAGIC.indices) {
            if (bytes[index] != MAGIC[index]) return false
        }
        val count = readInt(bytes, STRING_IDS_SIZE_OFF) ?: return false
        val off = readInt(bytes, STRING_IDS_OFF_OFF) ?: return false
        if (count <= 0 || off < HEADER_SIZE) return false
        return off.toLong() + count.toLong() * 4L <= bytes.size.toLong()
    }

    /**
     * Walks the string table and hands each string to [visit]; the walk stops when [visit] returns
     * false or the table ends. A DEX that fails [readable] is walked not at all.
     */
    private inline fun forEachString(bytes: ByteArray, visit: (String) -> Boolean) {
        if (!readable(bytes)) return
        val count = readInt(bytes, STRING_IDS_SIZE_OFF) ?: return
        val off = readInt(bytes, STRING_IDS_OFF_OFF) ?: return
        val text = StringBuilder()
        for (index in 0 until count) {
            val dataOff = readInt(bytes, off + index * 4) ?: return
            if (dataOff <= 0 || dataOff >= bytes.size) continue
            var cursor = dataOff
            // uleb128 utf16_size, which the string itself does not need.
            var steps = 0
            while (cursor < bytes.size && steps < 5) {
                val byte = bytes[cursor].toInt() and 0xFF
                cursor++
                steps++
                if (byte and 0x80 == 0) break
            }
            val start = cursor
            while (cursor < bytes.size && bytes[cursor].toInt() != 0 && cursor - start < MAX_STRING_BYTES) {
                cursor++
            }
            if (cursor >= bytes.size) return
            text.setLength(0)
            for (i in start until cursor) {
                text.append((bytes[i].toInt() and 0xFF).toChar())
            }
            if (!visit(text.toString())) return
        }
    }

    /** Little-endian 32-bit read, or null when it would fall outside the array. */
    private fun readInt(bytes: ByteArray, off: Int): Int? {
        if (off < 0 || off + 4 > bytes.size) return null
        return (bytes[off].toInt() and 0xFF) or
            ((bytes[off + 1].toInt() and 0xFF) shl 8) or
            ((bytes[off + 2].toInt() and 0xFF) shl 16) or
            ((bytes[off + 3].toInt() and 0xFF) shl 24)
    }
}
