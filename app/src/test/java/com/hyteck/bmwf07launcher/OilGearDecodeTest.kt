package com.hyteck.bmwf07launcher

import com.hyteck.bmwf07launcher.obd.ProbeFinding
import com.hyteck.bmwf07launcher.obd.ProbeSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * v5.15 (2026-12-06) — the fake DIDs stay out of the probe.
 *
 * v5.14 read `7DF 4023`/`4050` as the engine oil (66 °C and 69 °C) and `7E1 4008` as the selector.
 * The car's own drive of 2026-12-06 showed all three to be constants that move with something
 * other than the value they were read as: `4023`/`4050` held their exact bytes from a 47 °C
 * coolant to 71 °C, and `4008` walked `22 7F 22` → `22 86 23` → `22 88 23` with the selector held
 * in P. `ENGINE OIL` therefore sat at a false `66 °C` and the gear badge at a false `D`.
 *
 * A guessed DID that answers a plausible byte is worse than no DID at all — this car has cost
 * every version since v5.1 a drive for exactly that — so the three are out of the probe, and these
 * tests hold them out (and hold the probe box printing an ordinary gear and temperature properly,
 * which is what the removed `(D-1)` sentinel touched).
 */
class OilGearDecodeTest {

    /** The probe must not ask the two constants again. */
    @Test
    fun theFixedOilBytesAreNotProbed() {
        assertFalse("7DF 4023 answered a constant, not a temperature", OIL_DIDS.contains(0x4023))
        assertFalse("7DF 4050 answered a constant, not a temperature", OIL_DIDS.contains(0x4050))
        // The real candidates this car's older logs found are still there.
        assertEquals(true, OIL_DIDS.contains(0x4402))
    }

    /** Nor the DID that moved with the selector held in P. */
    @Test
    fun theMovingSelectorDidIsNotProbed() {
        assertFalse("7E1 4008 moved in P — it is not the gear", GEAR_DIDS.contains(0x4008))
        // The gear DIDs the car's own scan found stay.
        assertEquals(true, GEAR_DIDS.contains(0x5881))
    }

    /** A gear in the pinned box still reads `(D5)`, and a neutral `(N)` — no sentinel any more. */
    @Test
    fun theProbeBoxWritesAGearAndANeutral() {
        val gear = ProbeFinding("GEAR", "EGS 7E1", 0x5881, "05", 5, adopted = true, note = "2회 확인")
        val neutral = ProbeFinding("GEAR", "EGS 7E1", 0x5881, "00", 0, adopted = true, note = "2회 확인")
        assertEquals("GEAR · EGS 7E1 5881 ← 05 (D5) · 2회 확인", ProbeSummary.line(gear))
        assertEquals("GEAR · EGS 7E1 5881 ← 00 (N) · 2회 확인", ProbeSummary.line(neutral))
    }

    /** And a real oil DID still prints with its °C unit. */
    @Test
    fun theProbeBoxWritesTheOilDid() {
        val oil = ProbeFinding("ENG OIL", "DDE 7DF", 0x4402, "5A", 90, adopted = true, note = "2회 확인")
        assertEquals("ENG OIL · DDE 7DF 4402 ← 5A (90°C) · 2회 확인", ProbeSummary.line(oil))
    }

    private companion object {
        /**
         * The probe's own candidate lists. They are `private` in `ObdManager`; a test that pins a
         * DID **out** of them only needs to read them, so the visibility is `internal` there.
         */
        val OIL_DIDS: IntArray get() = com.hyteck.bmwf07launcher.obd.ObdManager.OIL_DIDS
        val GEAR_DIDS: IntArray get() = com.hyteck.bmwf07launcher.obd.ObdManager.GEAR_DIDS
    }
}
