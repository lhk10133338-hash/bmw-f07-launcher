package com.hyteck.bmwf07launcher

import com.hyteck.bmwf07launcher.obd.ProbeFinding
import com.hyteck.bmwf07launcher.obd.ProbeSummary
import com.hyteck.bmwf07launcher.obd.decodeAtf6000
import com.hyteck.bmwf07launcher.obd.decodeAtfEseries
import com.hyteck.bmwf07launcher.obd.decodeGear
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v5.11 (2026-12-05) — the settings screen's pinned probe block, and the `00` it had to explain.
 *
 * The user's *"`ATF -40°C`"* and *"기어가 `N`에서 `D`로 바뀌어도 반응이 없다"* both came from a DID
 * answering `00`: read with the offset scale that is a plausible `-40 °C`, so nothing on the screen
 * said the DID held no value. The decoders now refuse it and the block prints the answer itself —
 * route, DID and bytes — so the fake address can be told apart from the real one by looking.
 */
class ProbeSummaryTest {

    @Test
    fun theBlockNamesTheRouteDidAndBytesOfEachValue() {
        val text = ProbeSummary.text(
            listOf(
                ProbeFinding("GEAR", "EGS 7E1", 0x600C, "02", 2, adopted = true, note = "2회 확인"),
                ProbeFinding("ENG OIL", "DDE 7DF", 0x4402, "5A", 90, adopted = true, note = "2회 확인"),
                ProbeFinding("FUEL LEVEL", "DDE 7DF", 0x4034, "45", 69, adopted = true, note = "2회 확인")
            ),
            fuelRaw = "45 (69%)"
        )
        val lines = text.lines()
        assertEquals(ProbeSummary.HEAD, lines[0])
        // The probe's own order, not the order the answers arrived in.
        assertEquals("ENG OIL · DDE 7DF 4402 ← 5A (90°C) · 2회 확인", lines[1])
        assertEquals("GEAR · EGS 7E1 600C ← 02 (D2) · 2회 확인", lines[2])
        assertEquals("FUEL LEVEL · DDE 7DF 4034 ← 45 (69%) · 2회 확인", lines[3])
        assertEquals("연료 4034 raw: 45 (69%)", lines[4])
        assertEquals(5, lines.size)
    }

    /** The refused `00` is kept with its bytes, and is not printed as a temperature. */
    @Test
    fun aRefusedZeroKeepsItsDIDAndBytes() {
        val text = ProbeSummary.text(
            listOf(
                ProbeFinding(
                    "ATF", "EGS 7E1", 0x6000, "00", null,
                    adopted = false, note = "0x00 → -40°C, 무효"
                )
            ),
            fuelRaw = null
        )
        val line = text.lines()[1]
        assertEquals("ATF · EGS 7E1 6000 × 00 · 0x00 → -40°C, 무효", line)
        assertFalse("a refused answer must not be printed as a temperature", line.contains("(-40°C)"))
    }

    /**
     * v5.13 — the tires are one line in the same box: the route, the DID and the four pressures when
     * one answered, and the candidate that failed when none has yet.
     */
    @Test
    fun theTiresAreOneLineInTheProbeBlock() {
        val adopted = ProbeSummary.line(
            ProbeFinding(
                "TPMS", "RDC 6F1+60", 0x5001, "2A 3C 2B 3D 2C 3E 2D 3F", null,
                adopted = true, note = "2.4/2.3/2.5/2.4 bar · 2회 확인"
            )
        )
        assertEquals(
            "TPMS · RDC 6F1+60 5001 ← 2A 3C 2B 3D 2C 3E 2D 3F · 2.4/2.3/2.5/2.4 bar · 2회 확인",
            adopted
        )
        val refused = ProbeSummary.line(
            ProbeFinding(
                "TPMS", "RDC 6F1+48", 0x5001, "--", null,
                adopted = false, note = "NO DATA · 남은 후보 12개"
            )
        )
        assertEquals("TPMS · RDC 6F1+48 5001 × -- · NO DATA · 남은 후보 12개", refused)
    }

    @Test
    fun nothingToReportIsAnEmptyBlock() {
        assertEquals("", ProbeSummary.text(emptyList(), null))
    }

    /** A gear of `0` is the gearbox's P/N position, which the badge shows as `N`. */
    @Test
    fun gearZeroReadsAsNeutral() {
        val line = ProbeSummary.line(ProbeFinding("GEAR", "EGS 7E1", 0x600C, "00", 0, adopted = true))
        assertEquals("GEAR · EGS 7E1 600C ← 00 (N)", line)
    }

    /** `22 6000` on `7E1`: `00` is no temperature, and a real byte keeps its offset scale. */
    @Test
    fun theGearboxOilTemperatureRefusesZero() {
        assertNull(decodeAtf6000(intArrayOf(0)))
        assertNull(decodeAtf6000(intArrayOf()))
        assertEquals(50, decodeAtf6000(intArrayOf(90)))
        assertEquals(-30, decodeAtf6000(intArrayOf(10)))
    }

    /** The E-series gearbox bytes refuse the same `00`, and keep `0.75x - 48`. */
    @Test
    fun theESeriesGearboxOilTemperatureRefusesZero() {
        assertNull(decodeAtfEseries(intArrayOf(0)))
        assertNull(decodeAtfEseries(intArrayOf()))
        // 104 * 0.75 - 48 = 30 °C
        assertEquals(30, decodeAtfEseries(intArrayOf(104)))
        assertTrue(decodeAtfEseries(intArrayOf(200))!! in -40..180)
    }

    /**
     * v5.12 — the car's `EGS 7E1 DA12` answered `00 49` (2026-12-06 10:18).
     *
     * Two bytes are one 16-bit value on the `A - 40` scale: `0x0049` is 73, so 33 °C — the reading
     * v5.11 threw away because its first byte was `00`. `00 00` is still no value, and the one-byte
     * scale is untouched.
     */
    @Test
    fun theESeriesTwoByteAnswerIsReadWhole() {
        assertEquals(33, decodeAtfEseries(intArrayOf(0x00, 0x49)))
        assertNull(decodeAtfEseries(intArrayOf(0x00, 0x00)))
        // Outside a gearbox's range: refused, never folded back onto its high byte.
        assertNull(decodeAtfEseries(intArrayOf(0x01, 0x2C)))
        // A one-byte answer keeps the E-series scale: 104 * 0.75 - 48 = 30 °C
        assertEquals(30, decodeAtfEseries(intArrayOf(104)))
    }

    /**
     * v5.12 — the gear reader, and the `00 00` the `7DF` broadcast kept answering for `600C`.
     *
     * `1`~`8` is a gear; `00 00` (or a `0` in a one-byte answer) is not, so the false `N` that sat
     * on the badge cannot be adopted again. A two-byte answer carries its gear in the low byte.
     */
    @Test
    fun theGearReaderRefusesTheFakeNeutral() {
        assertEquals(3, decodeGear(intArrayOf(3)))
        assertEquals(3, decodeGear(intArrayOf(0x00, 0x03)))
        assertNull(decodeGear(intArrayOf(0)))
        assertNull(decodeGear(intArrayOf(0x00, 0x00)))
        assertNull(decodeGear(intArrayOf(9)))
        assertNull(decodeGear(intArrayOf()))
    }

    /**
     * v5.26 (2026-12-08) — the fuel answer as one line, and the formatter crash that made v5.25
     * stop one second after the fuel DID first answered.
     *
     * v5.25 wrote `"$hex ($pct% · %.1fL)".format(litres)`. That whole string is a **format string**,
     * so the `%` of `68%` was parsed as a conversion whose character is the `·` after it, and the
     * call threw `UnknownFormatConversionException` — on the settings screen's one-second tick, which
     * is a main-thread crash. [ProbeSummary.fuelText] builds the same text without ever handing the
     * percentage to a formatter.
     */
    @Test
    fun theFuelAnswerIsBuiltWithoutAFormatString() {
        assertEquals("4F 5F 37 (68% · 47.5L)", ProbeSummary.fuelText("4F 5F 37", 68, 47.5f))
        assertEquals("45 (69%)", ProbeSummary.fuelText("45", 69, null))
        assertEquals("4F 5F 37 (47.5L)", ProbeSummary.fuelText("4F 5F 37", null, 47.5f))
        assertEquals("45", ProbeSummary.fuelText("45", null, null))
        // The v5.25 form: a three-byte answer with both readings, in the block the settings screen
        // repaints every second.
        val text = ProbeSummary.text(
            listOf(ProbeFinding("FUEL LEVEL", "DDE 7DF", 0x4034, "4F 5F 37", 68, true, "2회 확인")),
            fuelRaw = ProbeSummary.fuelText("4F 5F 37", 68, 47.5f),
            fuelStuck = true
        )
        assertTrue(text, text.contains("연료 4034 raw: 4F 5F 37 (68% · 47.5L) · 주행 중 무변화, 고정 의심"))
    }
}
