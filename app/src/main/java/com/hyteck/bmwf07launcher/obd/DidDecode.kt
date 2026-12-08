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
 *
 * ## v5.25 (2026-12-08) — the three-byte answer, and the 79 % that never moved
 *
 * The user's report — *"연료 잔량은 계속 79야"* — is this DID's answer `4F 5F 37`: byte 0 is `0x4F`,
 * and byte 0 is all v5.24 read, so the card said `79 %` while the cluster's own gauge stood at
 * about 69 %. The other two bytes were thrown away, and one of them is the answer:
 *
 *  - byte 1, `0x5F` = 95, is the tank's contents in **half litres**: 95 × 0.5 = 47.5 L, and 47.5 L of
 *    this car's 70 L tank is **68 %** — which v5.25 took to be the gauge's figure (the v5.28 section
 *    below is where the gauge was actually read, and the reading does not hold). Byte 0's `79 %` is
 *    the raw sender value, which the cluster corrects and this launcher should not print as the
 *    level;
 *  - byte 2, `0x37` = 55, is not a tank of this car either way (55 L would be 79 %, which is byte 0
 *    again), so the half-litre byte is the one read.
 *
 * So a **three-byte** answer is decoded from byte 1; the one- and two-byte answers keep the rules
 * above. The raw bytes stay in the settings block (`연료 4034 raw: 4F 5F 37 (48 % · 33.3 L)`) so the
 * next report can settle this arithmetic against the gauge in one glance.
 *
 * ## v5.28 (2026-12-08) — byte 1 is **half a percent** per unit: 95 → 47.5 %, the 49 % on the cluster
 *
 * v5.25 read byte 1 as half litres of the car's 70 L tank and printed **68 %**; the user then read
 * the car's own gauge beside the card — **49 %** (2026-12-08, corrected from an earlier 59 %) — with
 * the same answer `4F 5F 37` on screen. Neither 68 % nor 59 % is what the cluster shows, so byte 1
 * is not a volume at all: it is the level in **0.5 % steps**.
 *
 *  - byte 1, `0x5F` = 95 → 95 × 0.5 = **47.5 %**, which the card rounds to **48 %** against the
 *    cluster's 49 % — one point, the width of the gauge's own needle;
 *  - the litres beside it are that percentage of this car's tank: 47.5 % of 70 L = **33.3 L**;
 *  - byte 0's `0x4F` = 79 stays what it always was (the sender's raw value, not the level), and
 *    byte 2 (`0x37` = 55) stays unexplained.
 *
 * A full tank is 200 units (`0xC8`), which is why the byte has room to 255 without a real fuel
 * level ever overflow: the guard accepts up to 210 units and leaves anything above it to the older
 * readings. `4F 5F 37` therefore reads **48 % · 33.3 L**, and the raw line keeps both so the next
 * fill-up can check the scale again.
 */

/** The car's own tank: 70 L, the F07 530d's figure. */
internal const val FUEL_TANK_LITERS = 70f

/**
 * v5.28 — what one unit of byte 1 of `4034` means: half a percent. The user's gauge check of
 * 2026-12-08 (95 → 49 %) is what rules out the half-litre reading of v5.25.
 */
internal const val FUEL_SENDER_PERCENT_PER_UNIT = 0.5f

/** The level the three-byte `4034` answer carries, in percent, when byte 1 can be one. */
internal fun fuelPercent4034(data: IntArray): Float? {
    if (data.size < 3) return null
    val units = data[1] and 0xFF
    if (units < 3) return null
    return (units * FUEL_SENDER_PERCENT_PER_UNIT).takeIf { it <= 105f }
}

/** The tank contents the three-byte `4034` answer carries, in litres of this car's tank. */
internal fun fuelLiters4034(data: IntArray): Float? =
    fuelPercent4034(data)?.let { it / 100f * FUEL_TANK_LITERS }

internal fun decodeFuelLevel4034(data: IntArray): Int? {
    if (data.isEmpty()) return null
    fuelPercent4034(data)?.let { level ->
        val percent = Math.round(level)
        if (percent in 1..100) return percent
    }
    if (data.size >= 2) {
        val raw = ((data[0] and 0xFF) shl 8) or (data[1] and 0xFF)
        val percent = raw / 10f
        if (percent in 0f..100f) return Math.round(percent)
    }
    return (data[0] and 0xFF).takeIf { it in 0..100 }
}

/**
 * v5.25 — whether the fuel DID has stopped telling the car anything.
 *
 * A fuel gauge moves slowly, so "the same byte twice" is not evidence of anything; "the same byte
 * after this much driving" is. The watch adds up the kilometres the car has covered since the answer
 * last changed, and only after [triggerKm] of them does it call the value frozen — by then this car
 * has burned roughly two litres, which is three percent, and no working level sender is still saying
 * the old number. It is a pure object so the rule can be checked without a car; the manager writes
 * the one log line and asks the next candidates when it fires.
 */
internal class FuelStuckWatch(
    /** Distance without a change that counts as frozen: ~2 L of diesel at this car's consumption. */
    private val triggerKm: Float = 25f,
    /** At least this many answers, so a single re-read cannot trip it. */
    private val minSamples: Int = 8
) {
    private var lastHex: String? = null
    private var samples = 0
    var km = 0f
        private set

    /** True once more than 25 km have passed with one unchanged answer. */
    var stuck = false
        private set

    /**
     * One reading of the DID. Returns true only on the observation that makes it stuck, so the
     * caller logs once rather than every 16 seconds for the rest of the drive.
     */
    fun observe(hex: String, speedKph: Int?, seconds: Float): Boolean {
        if (stuck) return false
        if (hex != lastHex) {
            lastHex = hex
            km = 0f
            samples = 0
            return false
        }
        samples++
        val speed = speedKph ?: 0
        if (speed > 0 && seconds > 0f) km += speed * seconds.coerceAtMost(60f) / 3600f
        if (samples >= minSamples && km >= triggerKm) {
            stuck = true
            return true
        }
        return false
    }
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
