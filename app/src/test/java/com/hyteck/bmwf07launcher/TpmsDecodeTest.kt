package com.hyteck.bmwf07launcher

import com.hyteck.bmwf07launcher.obd.TireFrame
import com.hyteck.bmwf07launcher.obd.TireReading
import com.hyteck.bmwf07launcher.obd.TpmsReading
import com.hyteck.bmwf07launcher.obd.decodeFuelLevel4034
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v5.5 — the two decoders the new cluster card and the fuel card rest on.
 *
 * No car and no adapter: these are the byte shapes a BMW module prints, and the point is the same
 * one every other parser in this repository makes — a register that cannot be four tires (or a tank
 * percentage) must come back `null`, so the card keeps `--` instead of showing a plausible-looking
 * wrong number.
 */
class TpmsDecodeTest {

    /** Four pressures in hundredths of a bar, the longer F-series frame (`00 F0` → 2.40). */
    @Test
    fun hundredthsFrameReadsFourPressures() {
        val frame = intArrayOf(0x00, 0xF0, 0x00, 0xE6, 0x01, 0x04, 0x00, 0xFA)
        val tires = TireFrame.decode(frame)!!
        assertEquals(2.40f, tires.fl.bar!!, 0.001f)
        assertEquals(2.30f, tires.fr.bar!!, 0.001f)
        assertEquals(2.60f, tires.rl.bar!!, 0.001f)
        assertEquals(2.50f, tires.rr.bar!!, 0.001f)
        // The corner order is FL, FR, RL, RR — never a guess at the picture's layout.
        assertTrue(tires.hasAny)
    }

    /** The short frame: four bytes in tenths of a bar, and four temperatures after them. */
    @Test
    fun tenthsFrameWithTemperatures() {
        val frame = intArrayOf(25, 24, 26, 25, 38, 36, 41, 35)
        val tires = TireFrame.decode(frame)!!
        assertEquals(2.5f, tires.fl.bar!!, 0.001f)
        assertEquals(2.4f, tires.fr.bar!!, 0.001f)
        assertEquals(2.6f, tires.rl.bar!!, 0.001f)
        assertEquals(38, tires.fl.celsius)
        assertEquals(41, tires.rl.celsius)
    }

    /** A temperature byte in BMW's `A - 40` form is read as such, not as 78 °C. */
    @Test
    fun temperaturesAcceptTheOffsetForm() {
        val frame = intArrayOf(25, 24, 26, 25, 138, 136, 141, 135)
        val tires = TireFrame.decode(frame)!!
        assertEquals(98, tires.fl.celsius)
        assertEquals(101, tires.rl.celsius)
    }

    /**
     * A frame that is not four tires must be refused: one plausible number beside impossible ones
     * is a register, and a pressure outside 1.0 … 4.5 bar is not a tire anybody drives on.
     */
    @Test
    fun implausibleFramesAreNull() {
        assertNull(TireFrame.decode(intArrayOf(0x00, 0xF0, 0x00, 0x01, 0x01, 0x04, 0x00, 0xFA)))
        assertNull(TireFrame.decode(intArrayOf(0, 0, 0, 0)))
        assertNull(TireFrame.decode(intArrayOf(25, 24, 26)))
        assertNull(TireFrame.decode(intArrayOf()))
        // 5.0 bar, 2.4, 2.6, 2.5 — the first is a rail pressure, not a tire.
        assertNull(TireFrame.decode(intArrayOf(0x01, 0xF4, 0x00, 0xF0, 0x01, 0x04, 0x00, 0xFA)))
    }

    /** A frame only replaces a wheel when it moved a believable amount. */
    @Test
    fun mergeKeepsAJumpingWheelAtItsLastValue() {
        val previous = TpmsReading(
            fl = TireReading(2.5f, 38), fr = TireReading(2.4f, 36),
            rl = TireReading(2.6f, 41), rr = TireReading(2.5f, 35)
        )
        val next = TpmsReading(
            fl = TireReading(2.55f, 39), fr = TireReading(1.2f, 36),
            rl = TireReading(2.6f, 41), rr = TireReading(2.5f, 35)
        )
        val merged = TireFrame.merge(previous, next)
        assertEquals(2.55f, merged.fl.bar!!, 0.001f)
        // A 1.2 bar step in one read is a misread of a slow module, not a puncture.
        assertEquals(2.4f, merged.fr.bar!!, 0.001f)
    }

    /** Both reads of a candidate must agree before the DID is trusted. */
    @Test
    fun sameTiresComparesEveryWheel() {
        val a = TpmsReading(
            fl = TireReading(2.5f), fr = TireReading(2.4f),
            rl = TireReading(2.6f), rr = TireReading(2.5f)
        )
        val near = TpmsReading(
            fl = TireReading(2.6f), fr = TireReading(2.4f),
            rl = TireReading(2.6f), rr = TireReading(2.5f)
        )
        val off = TpmsReading(
            fl = TireReading(2.5f), fr = TireReading(1.1f),
            rl = TireReading(2.6f), rr = TireReading(2.5f)
        )
        assertTrue(TireFrame.same(a, near))
        assertFalse(TireFrame.same(a, off))
    }

    /** `22 4034` as this DDE answers it: a percentage byte, or tenths of one. */
    @Test
    fun fuelDidReadsAPercentageWithoutInventingOne() {
        assertEquals(62, decodeFuelLevel4034(intArrayOf(62)))
        assertEquals(48, decodeFuelLevel4034(intArrayOf(0x01, 0xE2)))
        // Outside a tank: the DID next to it must not become a fuel level.
        assertNull(decodeFuelLevel4034(intArrayOf(0xFF)))
        assertNull(decodeFuelLevel4034(intArrayOf()))
    }
}
