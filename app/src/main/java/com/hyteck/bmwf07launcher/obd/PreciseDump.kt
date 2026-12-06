package com.hyteck.bmwf07launcher.obd

import java.util.Locale

/**
 * v5.16 (2026-12-06) — the `정밀 덤프(기어/오일)` block's shape.
 *
 * The user's plan for the drive of 2026-12-07 is one press after parking: *"내일 주행 후 한 번에 미해결
 * DID를 찾는 정밀 덤프"* — the engine oil temperature and the real gear (`P/R/N/D/S`) are the two values
 * the launcher still cannot show, and both are found the same way the DID dump found the rest: ask the
 * car, keep the bytes, compare two photographs.
 *
 * So this block is deliberately narrow and put first, above the scan's result and the probe's:
 *
 *  1. `OIL 015C` — the standard OBD-II engine oil temperature PID, one answer, `AA - 40 °C`;
 *  2. `FUEL 4034` — the DDE's fuel DID with its raw bytes, so the 69 %-vs-79 % scale of 2026-12-05
 *     can be settled by the byte instead of a decoded percentage;
 *  3. `7E1 …` — the ZF 8HP blocks the earlier dump of v5.13 did not cover (its `41xx` status block,
 *     `43xx`, and the `46xx` oil block), four `DID=hex` to a line;
 *  4. `6F1+12` / `6F1+18` — the same question put directly to the DDE and the EGS on BMW's own
 *     header, which this car's gateway has so far refused with `NO DATA`. A `--` there is an answer
 *     too: it says the module still cannot be reached that way.
 *
 * The formatting lives here rather than in the manager so the block can be checked without a car,
 * exactly like [DidDump] beside it.
 */
internal object PreciseDump {

    /** The block's heading. */
    const val HEAD = "정밀 덤프"

    /** How many `DID=hex` tokens one line of a route carries. */
    const val PER_LINE = 4

    /** The standard PID's own line: `OIL 015C = 8B → 99°C`. */
    const val OIL = "OIL 015C"

    /** The fuel DID's own line: `FUEL 4034 = 4F 5F 37 (79%)`. */
    const val FUEL = "FUEL 4034"

    /** The gearbox's own header, where the gear and its oil live. */
    const val ROUTE_7E1 = "7E1"

    /** BMW's own header for the engine, with the DDE's extended address (`ATCEA 12`). */
    const val LABEL_DDE = "6F1+12"

    /** BMW's own header for the gearbox, with the EGS's extended address (`ATCEA 18`). */
    const val LABEL_EGS = "6F1+18"

    /** One DID's answer on one route: the whole `62 xx xx …` frame as the adapter sent it, or null. */
    data class Answer(val route: String, val did: Int, val hex: String?)

    /**
     * v5.17 (2026-12-06) — the `7E1` candidates, in the order one press reads them.
     *
     * v5.16 asked the ranges block by block (`46xx` whole, then `41xx`, then `43xx`), and a press
     * could not finish even the first block: 91 DIDs at 150~180 ms each is 14 s on its own, while
     * the run gives this block about 7 s before the `6F1` attempts. The result was that the gear
     * block was **never asked**, and which DID was cut depended on how fast the adapter answered —
     * so two photographs of the same press did not cover the same set.
     *
     * The order is now the head of every candidate block first — `46xx` (gearbox oil), `43xx` and
     * `4320..4327` (where a selector state would sit), `4100..4107` (the status block) — and the
     * oil block's remaining values after them. With [ROUTE_7E1_MAX] the press reads the same leading
     * set every time, so a cold and a warm photograph can be compared line by line.
     */
    val ROUTE_7E1_DIDS: IntArray = buildList {
        addAll(0x4600..0x4607)
        addAll(0x4300..0x4307)
        addAll(0x4320..0x4327)
        addAll(0x4100..0x4107)
        addAll(0x4608..0x460F)
        addAll(0x4308..0x430F)
        addAll(0x4108..0x410F)
        add(0x41A0)
        add(0x41A1)
        addAll(0x4610..0x4630)
    }.toIntArray()

    /**
     * How many of [ROUTE_7E1_DIDS] one press asks.
     *
     * 40 DIDs at the manager's 150 ms each is ~6 s, which leaves the `6F1` block its reserve and
     * the run its 14 s budget. The rest are reported as left out rather than silently cut, and
     * because the cap is a count and not a deadline the same 40 are read on every press.
     */
    const val ROUTE_7E1_MAX = 40

    /** The `7E1` DIDs one press asks, in order. */
    fun route7E1(): List<Int> = ROUTE_7E1_DIDS.take(ROUTE_7E1_MAX)

    /** The `7E1` DIDs this press does not ask, because [ROUTE_7E1_MAX] cuts the list. */
    fun route7E1LeftOver(): Int = (ROUTE_7E1_DIDS.size - ROUTE_7E1_MAX).coerceAtLeast(0)

    /** The last line's word for DIDs the budget did not reach: a count, not a cut. */
    fun leftOutNote(route: String, count: Int): String = "$route ${count}개는 이번 예산 밖"

    /**
     * The data bytes of a mode-22 answer as spaced hex (`4F 5F 37`), or `--`.
     *
     * [Elm327.scanDid] returns the positive frame starting at `62` — `62 40 34 4F 5F 37` — so the
     * three bytes naming the answer are dropped and the value itself is spaced out. Both the spaced
     * and the compact form a clone may echo are accepted. Anything shorter than a bare `62 xx xx` is
     * passed through as it came, because that is what the module actually sent.
     */
    fun bytes(hex: String?): String {
        if (hex.isNullOrBlank()) return "--"
        val compact = hex.replace(" ", "").replace("\t", "").uppercase(Locale.US)
        if (compact.isEmpty()) return "--"
        val body = if (compact.length > 6 && compact.startsWith("62")) compact.substring(6) else compact
        if (body.isEmpty()) return "--"
        val whole = if (body.length % 2 == 0) body else body.dropLast(1)
        return whole.chunked(2).joinToString(" ")
    }

    /**
     * The engine oil temperature PID's line.
     *
     * [data] is what followed `41 5C` (`8B`), [celsius] the same byte minus 40. A PID this car does
     * not hold answers nothing and the line says so — that is one of the two answers the next version
     * is built on, so it must not be left out of the block.
     */
    fun oilLine(data: IntArray?, celsius: Int?): String {
        if (data == null || data.isEmpty()) return "$OIL = -- (응답 없음)"
        val hex = data.joinToString(" ") { "%02X".format(it) }
        return if (celsius != null) "$OIL = $hex → ${celsius}°C" else "$OIL = $hex"
    }

    /**
     * The fuel DID's line: the bytes the DDE sent and, beside them, what the launcher's own scale
     * makes of them ([percent]). The two disagreeing is the whole point of printing both.
     */
    fun fuelLine(rawHex: String?, percent: Int?): String {
        if (rawHex.isNullOrBlank()) return "$FUEL = --"
        return if (percent != null) "$FUEL = $rawHex ($percent%)" else "$FUEL = $rawHex"
    }

    /** One `DID=hex` token. */
    fun token(answer: Answer): String = "%04X=%s".format(answer.did, bytes(answer.hex))

    /**
     * One route's answers, [perLine] to a line: the route's name opens the first line and the
     * following lines are indented under it, so a wrapped block still reads as one group.
     */
    fun lines(route: String, answers: List<Answer>, perLine: Int = PER_LINE): List<String> {
        if (answers.isEmpty()) return emptyList()
        val indent = " ".repeat(route.length + 1)
        return answers.chunked(perLine).mapIndexed { index, chunk ->
            val prefix = if (index == 0) "$route " else indent
            prefix + chunk.joinToString(" ") { token(it) }
        }
    }

    /**
     * The whole block: a heading with how many DIDs answered and how long it took, the oil and fuel
     * lines, then each route's values — in DID order, whichever order the press asked them in (v5.17:
     * the press reads the head of every block first, so the photograph still reads as sorted blocks).
     * [note] carries what the run could not finish (a deadline, a cancel, an adapter without `ATCEA`).
     */
    fun text(
        answers: List<Answer>,
        oilLine: String,
        fuelLine: String,
        seconds: Double,
        note: String? = null
    ): String {
        val answered = answers.count { !it.hex.isNullOrBlank() }
        val builder = StringBuilder(
            "%s · %d개 질의 · %d개 응답 · %.1f초".format(HEAD, answers.size, answered, seconds)
        )
        builder.append('\n').append(oilLine)
        builder.append('\n').append(fuelLine)
        for ((route, group) in answers.groupBy { it.route }) {
            for (line in lines(route, group.sortedBy { it.did })) builder.append('\n').append(line)
        }
        if (!note.isNullOrBlank()) builder.append('\n').append(note)
        return builder.toString()
    }
}
