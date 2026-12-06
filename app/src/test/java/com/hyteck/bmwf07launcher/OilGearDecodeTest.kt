package com.hyteck.bmwf07launcher

import com.hyteck.bmwf07launcher.obd.GEAR4008_DRIVE
import com.hyteck.bmwf07launcher.obd.ProbeFinding
import com.hyteck.bmwf07launcher.obd.ProbeSummary
import com.hyteck.bmwf07launcher.obd.decodeGear4008
import com.hyteck.bmwf07launcher.obd.decodeOil4023
import com.hyteck.bmwf07launcher.obd.decodeOil4050
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * v5.14 (2026-12-06) — the three decoders the car's own `응답 DID 값 읽기` dump produced.
 *
 * The dump was taken with the coolant at 71 °C and the ATF at 46~47 °C and answered
 * `7DF 4023 = 6A 80 59`, `7DF 4050 = 26 6D 06`, and — as the selector went from P to D —
 * `7E1 4008 = 22 7F 22` → `22 BF 22`. These tests pin exactly those bytes, so the next build
 * cannot quietly read a different byte of the same answer, and pin the refusals too: bytes that
 * cannot be an oil temperature or a selector position must leave the field at `--` rather than
 * put a number on the cluster.
 */
class OilGearDecodeTest {

    /** `6A 80 59` — the first byte on the `A - 40` scale, the car's 66 °C. */
    @Test
    fun oil4023ReadsItsFirstByte() {
        assertEquals(66, decodeOil4023(intArrayOf(0x6A, 0x80, 0x59)))
        // The other bytes of the same answer are not this value: 0x80 would be 88 °C and 0x59 49 °C.
        assertEquals(66, decodeOil4023(intArrayOf(0x6A)))
    }

    /** A byte outside a temperature's range is refused, not clamped. */
    @Test
    fun oil4023RefusesAnImpossibleByte() {
        assertNull(decodeOil4023(IntArray(0)))
        // 0x00 → -40 °C is the offset's floor; 0xFF → 215 °C is past any engine oil.
        assertNull(decodeOil4023(intArrayOf(0xFF)))
        assertEquals(-40, decodeOil4023(intArrayOf(0x00)))
        assertEquals(160, decodeOil4023(intArrayOf(200)))
    }

    /** `26 6D 06` — the second byte on the same scale, the car's 69 °C. */
    @Test
    fun oil4050ReadsItsSecondByte() {
        assertEquals(69, decodeOil4050(intArrayOf(0x26, 0x6D, 0x06)))
        // One byte is not this answer at all — 0x26 alone would be a plausible 2 °C, and wrong.
        assertNull(decodeOil4050(intArrayOf(0x26)))
        assertNull(decodeOil4050(IntArray(0)))
        assertNull(decodeOil4050(intArrayOf(0x26, 0xFF, 0x06)))
    }

    /** `22 7F 22` is P/N (0), `22 BF 22` is D ([GEAR4008_DRIVE]); nothing else is a position. */
    @Test
    fun gear4008ReadsTheSelectorPosition() {
        assertEquals(0, decodeGear4008(intArrayOf(0x22, 0x7F, 0x22)))
        assertEquals(GEAR4008_DRIVE, decodeGear4008(intArrayOf(0x22, 0xBF, 0x22)))
        assertNull(decodeGear4008(intArrayOf(0x22, 0x00, 0x22)))
        assertNull(decodeGear4008(intArrayOf(0x22)))
        assertNull(decodeGear4008(IntArray(0)))
    }

    /**
     * The pinned box writes the position as `(D)`, and keeps the bytes it came from — the whole
     * point of the provisional reading is that the next dump can compare them.
     */
    @Test
    fun theProbeBoxWritesThePositionAndItsBytes() {
        val drive = ProbeFinding(
            "GEAR", "EGS 7E1", 0x4008, "22 BF 22", GEAR4008_DRIVE, true, "2회 확인"
        )
        val park = ProbeFinding("GEAR", "EGS 7E1", 0x4008, "22 7F 22", 0, true, "2회 확인")
        assertEquals("GEAR · EGS 7E1 4008 ← 22 BF 22 (D) · 2회 확인", ProbeSummary.line(drive))
        assertEquals("GEAR · EGS 7E1 4008 ← 22 7F 22 (N) · 2회 확인", ProbeSummary.line(park))
        assertEquals("프로빙 결과\n" + ProbeSummary.line(drive), ProbeSummary.text(listOf(drive), null))
    }

    /** The two oil DIDs are written with the °C unit the box gives every other temperature. */
    @Test
    fun theProbeBoxWritesTheOilDids() {
        val oil = ProbeFinding("ENG OIL", "DDE 7DF", 0x4023, "6A 80 59", 66, true, "2회 확인")
        assertEquals("ENG OIL · DDE 7DF 4023 ← 6A 80 59 (66°C) · 2회 확인", ProbeSummary.line(oil))
    }
}
