package com.hyteck.bmwf07launcher.obd

/**
 * v5.5 — the pure decoders behind the cluster's TPMS card and the DDE's own fuel level.
 *
 * They live outside [ObdManager] so they can be checked without a car, an adapter or an Android
 * context: every rule about "can these bytes be four tires" is a plain function of an `IntArray`,
 * and [TpmsDecodeTest] pins each of them. The manager only decides *when* to ask and *how often*
 * to accept an answer.
 */

/** The bytes of one RDC frame, read as four tires. */
internal object TireFrame {

    /** A tire's real pressure range (bar) — a frame's whole scale must land inside it. */
    const val MIN_BAR = 1.0f
    const val MAX_BAR = 4.5f

    /** A plausible tire air temperature range (°C). */
    const val MIN_C = -30
    const val MAX_C = 120

    /** Two confirming reads of one frame may differ by this much per wheel. */
    const val CONFIRM_BAR = 0.3f

    /** A frame that moves one wheel more than this between polls is a misread. */
    const val STEP_BAR = 0.6f

    /** An air temperature that moves more than this between polls is one too. */
    const val STEP_C = 20

    /**
     * Four pressures and, when the frame carries them, four temperatures.
     *
     * The F-series RDC writes the corners as front-left, front-right, rear-left, rear-right, and
     * the unit depends on the build: hundredths of a bar (`00 F0` → 2.40) in the longer frame,
     * tenths (`18` → 2.4) in the shorter one. Both are tried, and **all four** wheels have to land
     * inside a tire's real range — one plausible number next to three impossible ones is a
     * register, not a tire, and the card must keep `--` rather than show it.
     *
     * The temperatures, when four more bytes follow the pressures, are accepted in °C or in the
     * `A - 40` offset BMW uses elsewhere; when neither convention fits all four, they are dropped
     * and the card draws `--°C`.
     */
    fun decode(data: IntArray): TpmsReading? {
        if (data.size >= 8) {
            val raw = IntArray(4) { index ->
                ((data[index * 2] and 0xFF) shl 8) or (data[index * 2 + 1] and 0xFF)
            }
            val hundredths = raw.map { it / 100f }
            if (hundredths.all { it in MIN_BAR..MAX_BAR }) {
                return of(hundredths, temperatures(data, 8))
            }
            val tenths = raw.map { it / 10f }
            if (tenths.all { it in MIN_BAR..MAX_BAR }) {
                return of(tenths, temperatures(data, 8))
            }
        }
        if (data.size >= 4) {
            val tenths = (0 until 4).map { (data[it] and 0xFF) / 10f }
            if (tenths.all { it in MIN_BAR..MAX_BAR }) {
                return of(tenths, temperatures(data, 4))
            }
        }
        return null
    }

    /** The four temperatures after [offset], in °C or as `A - 40` — null when neither fits. */
    private fun temperatures(data: IntArray, offset: Int): List<Int?>? {
        if (data.size < offset + 4) return null
        val bytes = (0 until 4).map { data[offset + it] and 0xFF }
        if (bytes.all { it in MIN_C..MAX_C }) return bytes
        val offset40 = bytes.map { it - 40 }
        if (offset40.all { it in MIN_C..MAX_C }) return offset40
        return null
    }

    private fun of(bars: List<Float>, celsius: List<Int?>?): TpmsReading = TpmsReading(
        fl = TireReading(bars[0], celsius?.getOrNull(0)),
        fr = TireReading(bars[1], celsius?.getOrNull(1)),
        rl = TireReading(bars[2], celsius?.getOrNull(2)),
        rr = TireReading(bars[3], celsius?.getOrNull(3))
    )

    /** True when both frames agree on every wheel's pressure to within [tolerance] bar. */
    fun same(first: TpmsReading, second: TpmsReading, tolerance: Float = CONFIRM_BAR): Boolean {
        val pairs = listOf(
            first.fl to second.fl, first.fr to second.fr,
            first.rl to second.rl, first.rr to second.rr
        )
        return pairs.all { (a, b) ->
            val x = a.bar
            val y = b.bar
            (x == null && y == null) ||
                (x != null && y != null && kotlin.math.abs(x - y) <= tolerance)
        }
    }

    /**
     * Keeps a tire from jumping: a frame that moves one wheel more than [maxStepBar] bar (or one
     * air temperature more than [maxStepC]) between two reads is a misread of a slow module, so
     * that wheel keeps its last value instead of flashing a false alarm.
     */
    fun merge(
        previous: TpmsReading,
        next: TpmsReading,
        maxStepBar: Float = STEP_BAR,
        maxStepC: Int = STEP_C
    ): TpmsReading {
        fun wheel(old: TireReading, new: TireReading): TireReading {
            val bar = when {
                new.bar == null -> old.bar
                old.bar == null -> new.bar
                kotlin.math.abs(old.bar - new.bar) <= maxStepBar -> new.bar
                else -> old.bar
            }
            val celsius = when {
                new.celsius == null -> old.celsius
                old.celsius == null -> new.celsius
                kotlin.math.abs(old.celsius - new.celsius) <= maxStepC -> new.celsius
                else -> old.celsius
            }
            return TireReading(bar, celsius)
        }
        return TpmsReading(
            fl = wheel(previous.fl, next.fl),
            fr = wheel(previous.fr, next.fr),
            rl = wheel(previous.rl, next.rl),
            rr = wheel(previous.rr, next.rr)
        )
    }

    /** One log line's four tires: `FL 2.40 bar 38°C · FR …`. */
    fun text(reading: TpmsReading): String = listOf(
        "FL" to reading.fl, "FR" to reading.fr, "RL" to reading.rl, "RR" to reading.rr
    ).joinToString(" · ") { (name, tire) ->
        val bar = tire.bar?.let { "%.2f bar".format(it) } ?: "-- bar"
        val celsius = tire.celsius?.let { " $it°C" } ?: ""
        "$name $bar$celsius"
    }
}

/**
 * v5.5 — `22 4034`, the fuel level this car's DDE answered (2026-12-04).
 *
 * The DID's scale is not documented anywhere this launcher can read, so it is read twice over: a
 * two-byte answer is tenths of a percent (`01 E2` → 48.2 %), and a one-byte one — or a two-byte
 * answer whose 16-bit value is no tank at all (`3E 00` → 1587 %) — is the percentage itself. Anything
 * outside the tank's range is rejected, so a register next to the real one cannot put `1372 %` on
 * the card — the `012F` PID and the cluster's `5824` stay the fallback until this DID proves itself
 * on the road.
 */
internal fun decodeFuelLevel4034(data: IntArray): Int? {
    if (data.isEmpty()) return null
    if (data.size >= 2) {
        val raw = ((data[0] and 0xFF) shl 8) or (data[1] and 0xFF)
        val percent = raw / 10f
        if (percent in 0f..100f) return Math.round(percent)
    }
    return (data[0] and 0xFF).takeIf { it in 0..100 }
}

/**
 * v5.11 — `22 6000` on the ZF 8HP's own `7E1` header: transmission oil temperature as
 * `data[0] - 40` °C, the offset form every compact BMW temperature byte uses.
 *
 * A `00` is refused. It is what a module answers for a DID it does not hold — and `0 - 40` is a
 * perfectly plausible `-40 °C`, which is how a gearbox that holds no value at that address put a
 * `-40 °C` on the cluster (2026-12-05). The answer itself is not lost: the probe records it in
 * [ProbeFinding] so the settings screen can show `EGS 7E1 6000 × 00`, which is what says whether
 * the DID or the route is the problem.
 */
internal fun decodeAtf6000(data: IntArray): Int? {
    if (data.isEmpty()) return null
    if (data[0] == 0) return null
    return (data[0] - 40).takeIf { it in -40..180 }
}

/**
 * The E-series gearbox oil temperature (`22 4650`, `22 DA12`): `A * 0.75 - 48`, with the plain
 * `A - 40` offset as the fallback for a firmware that answers the same DID with one byte.
 *
 * v5.11: a `00` is refused here too — same reason as [decodeAtf6000], the offset fallback would
 * turn it into a `-40 °C` that no gearbox is at.
 *
 * v5.12 (2026-12-06): this car's ZF 8HP answered `22 DA12` with **two** bytes, `00 49`, and v5.11
 * refused a real reading because its first byte alone is `00` — `0x0049` is `73`, and `73 - 40` is
 * `33 °C` while the coolant read `47 °C` (2026-12-06 10:18, settings screen). A two-byte answer is
 * therefore read as one 16-bit big-endian value on the `A - 40` scale, and only a **one-byte**
 * answer keeps the E-series `0.75x - 48` byte. `00 00` is still no value at all, and a 16-bit
 * value outside a gearbox's range is refused rather than folded back onto its high byte.
 */
/**
 * v5.14 (2026-12-06) — `22 4023`, the first engine oil temperature the car's own dump found.
 *
 * With the coolant at 71 °C and the ATF at 46~47 °C, the `응답 DID 값 읽기` run answered
 * `7DF 4023 = 6A 80 59` and `7DF 4050 = 26 6D 06`. On the `A - 40` scale every compact BMW
 * temperature byte uses, `4023`'s first byte is `0x6A - 40` = 66 °C and `4050`'s second is
 * `0x6D - 40` = 69 °C: two oil-warm figures six degrees apart, right beside the coolant's own,
 * which is what the engine's oil reads a few minutes after a cold start. The byte each DID keeps
 * its value in differs, so each has its own reader; anything outside `-40..160 °C` is refused.
 */
internal fun decodeOil4023(data: IntArray): Int? {
    if (data.isEmpty()) return null
    return ((data[0] and 0xFF) - 40).takeIf { it in -40..160 }
}

/** `22 4050`, the second oil temperature — its second byte, same `A - 40` scale. */
internal fun decodeOil4050(data: IntArray): Int? {
    if (data.size < 2) return null
    return ((data[1] and 0xFF) - 40).takeIf { it in -40..160 }
}

/** `22 4008`'s `BF` — the selector is in D; the DID carries no gear number. */
internal const val GEAR4008_DRIVE = -1

/**
 * v5.14 (2026-12-06) — `22 4008` on the ZF 8HP's own `7E1`: the selector position.
 *
 * It is the one DID that followed the selector in the car's dump: `7E1 4008 = 22 7F 22` in P
 * became `22 BF 22` in D (`4009` moved with it, `01 7F 22` → `01 BF 22`). The second byte is
 * therefore `7F` for P/N (`0`) and `BF` for D ([GEAR4008_DRIVE]); every other value is refused
 * rather than guessed at, and the raw bytes stay in [ProbeSummary] so the next dump on the road can
 * say whether the rest of the byte moves with the gear — which is what would turn this into a real
 * gear figure.
 */
internal fun decodeGear4008(data: IntArray): Int? {
    if (data.size < 2) return null
    return when (data[1] and 0xFF) {
        0x7F -> 0
        0xBF -> GEAR4008_DRIVE
        else -> null
    }
}

internal fun decodeAtfEseries(data: IntArray): Int? {
    if (data.isEmpty()) return null
    if (data.size >= 2) {
        val raw = ((data[0] and 0xFF) shl 8) or (data[1] and 0xFF)
        if (raw == 0) return null
        return (raw - 40).takeIf { it in -40..180 }
    }
    if (data[0] == 0) return null
    val scaled = (data[0] * 0.75 - 48).toInt()
    if (scaled in -40..180) return scaled
    return (data[0] - 40).takeIf { it in -40..180 }
}

/**
 * The engaged gear of a `GEAR` DID (`22 5881`, `22 DA0A`, `22 D031`): `1`~`8` → `D1`~`D8`.
 *
 * A gear outside `1`~`8` is refused — a register next to the gear's own must not be drawn as a
 * gear the gearbox does not have.
 *
 * v5.12 (2026-12-06): the same two-byte answer the gearbox oil DID gave (`00 49`) is handled here
 * too. An answer whose high byte is `00` carries its gear in the low byte (`00 03` → `D3`), and
 * `00 00` — the bytes the `7DF` broadcast answered for a `600C` it does not hold — is refused like
 * any other `0`, so the fake neutral can never take the badge again.
 */
internal fun decodeGear(data: IntArray): Int? {
    if (data.isEmpty()) return null
    if (data.size >= 2 && data[0] == 0) {
        return (data[1] and 0xFF).takeIf { it in 1..8 }
    }
    return (data[0] and 0xFF).takeIf { it in 1..8 }
}
