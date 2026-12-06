package com.hyteck.bmwf07launcher.obd

import java.util.Locale

/**
 * v5.13 (2026-12-06) — the `응답 DID 값 읽기` dump's shape.
 *
 * The user's own reason for it: the DID scan of 2026-12-05 found 161 DIDs answering on this car, and
 * what he wants now is not another map — it is the **current bytes of the ones that answered**, read
 * in one go and left on one screen, so he can photograph it, drive, and compare: the DID whose value
 * moves with the engine oil temperature or with a gear change is the one worth polling.
 *
 * So one line per value, `DID=hex`, a few to a line and grouped by the route they were asked on
 * (`7DF` broadcast, `7E1` gearbox). A DID that did not answer stays in the list as `DID=--`: it was
 * asked, and the empty answer is itself the result. The formatting lives here rather than in the
 * manager so it can be checked without a car.
 */
internal object DidDump {

    /** The block's heading. */
    const val HEAD = "응답 DID 값"

    /** How many `DID=hex` tokens one line of a route carries. */
    const val PER_LINE = 4

    /** One DID's answer: the route it was asked on and the whole `62 xx xx …` answer, or null. */
    data class Answer(val route: String, val did: Int, val hex: String?)

    /**
     * The data bytes of a scan answer as compact hex (`2F3C`), or `--`.
     *
     * [Elm327.scanDid] returns the positive frame as spaced hex starting at `62` — `62 40 16 2F 3C` —
     * so the three bytes that say which DID answered are dropped and the rest is the value itself.
     * Anything shorter than a bare `62 xx xx` is passed through as it came, because that is what the
     * module actually sent.
     */
    fun value(hex: String?): String {
        if (hex.isNullOrBlank()) return "--"
        val compact = hex.replace(" ", "").uppercase(Locale.US)
        val body = if (compact.length > 6 && compact.startsWith("62")) compact.substring(6) else compact
        return body.ifEmpty { "--" }
    }

    /** One `DID=hex` token. */
    fun token(answer: Answer): String = "%04X=%s".format(answer.did, value(answer.hex))

    /**
     * One route's answers, [perLine] to a line: the route's name opens the first line and the
     * following lines are indented under it, so a wrapped block still reads as one group.
     */
    fun lines(route: String, answers: List<Answer>, perLine: Int = PER_LINE): List<String> {
        if (answers.isEmpty()) return emptyList()
        val indent = " ".repeat(route.length + 1)
        val out = ArrayList<String>()
        answers.chunked(perLine).forEachIndexed { index, chunk ->
            val prefix = if (index == 0) "$route " else indent
            out.add(prefix + chunk.joinToString(" ") { token(it) })
        }
        return out
    }

    /**
     * The whole block: a heading with how many of the asked DIDs answered and how long it took,
     * then each route's values. Empty answers are not left out — `--` says the DID was asked.
     */
    fun text(answers: List<Answer>, seconds: Double): String {
        if (answers.isEmpty()) return "$HEAD · 아직 없음"
        val answered = answers.count { !it.hex.isNullOrBlank() }
        val builder = StringBuilder(
            "%s · %d개 중 %d개 응답 · %.1f초".format(HEAD, answers.size, answered, seconds)
        )
        for ((route, group) in answers.groupBy { it.route }) {
            for (line in lines(route, group)) builder.append('\n').append(line)
        }
        return builder.toString()
    }
}
