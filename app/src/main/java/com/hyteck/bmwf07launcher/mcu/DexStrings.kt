package com.hyteck.bmwf07launcher.mcu

/**
 * v5.19 (2026-12-07) — the string table of one DEX, read only far enough to name vehicle classes.
 *
 * The `올인원 MCU 탐지` press asks `com.ts.MainUI` (and its siblings) what they would broadcast or
 * which class holds the CAN frame, and the cheapest honest answer is the one inside their own APK:
 * the class and action names sit in the DEX string table as plain text. This walks that table —
 * header → `string_ids` → `string_data_item` — with every offset bounds-checked, and keeps only the
 * strings [McuProbeText.dexHint] recognises. Nothing is loaded, nothing is executed, and a damaged
 * or unexpected DEX ends the walk instead of throwing.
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
     * The candidate hints in [bytes], in table order, at most [limit], without duplicates.
     *
     * An empty list means either a DEX with nothing worth naming or one that could not be walked;
     * [readable] says which, so the caller can write `읽지 못함` instead of `0개`.
     */
    fun candidates(bytes: ByteArray, limit: Int = 24): List<String> {
        val hints = LinkedHashSet<String>()
        forEachString(bytes) { raw ->
            val hint = McuProbeText.dexHint(raw) ?: return@forEachString true
            // A type descriptor is `Lcom/ts/can/CanData;` and a reader wants `com.ts.can.CanData`:
            // the `L` and the `;` are the DEX's own delimiters, not part of the name.
            val name = if (hint.startsWith("L") && hint.endsWith(";")) {
                hint.substring(1, hint.length - 1)
            } else {
                hint
            }
            hints.add(name)
            hints.size < limit
        }
        return hints.toList()
    }

    /**
     * The strings that could be an intent action, at most [limit], without duplicates. Each one is
     * still a guess — the caller puts it to the platform (`queryBroadcastReceivers`) before it is
     * used or written down.
     */
    fun actionCandidates(bytes: ByteArray, limit: Int = 20): List<String> {
        val out = LinkedHashSet<String>()
        forEachString(bytes) { raw ->
            McuProbeText.actionCandidate(raw)?.let { out.add(it) }
            out.size < limit
        }
        return out.toList()
    }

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
