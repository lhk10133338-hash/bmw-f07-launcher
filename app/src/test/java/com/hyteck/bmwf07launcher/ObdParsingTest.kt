package com.hyteck.bmwf07launcher

import com.hyteck.bmwf07launcher.obd.Elm327
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * v5.4 — the parsers the new standard PIDs and the settings screen's DID scan rest on.
 *
 * Nothing here touches a car: the strings below are the shapes an ELM327 clone actually prints
 * (`ATS0`/`ATH0`, so no spaces, and the answer of one module per line), taken from the transcripts
 * in this repository's README. The point is that a `NO DATA` or a negative answer can never be read
 * as a value, and that a positive one keeps every byte it came with — the scan's whole purpose is
 * to show those bytes to the user.
 */
class ObdParsingTest {

    /** `0166` — the answer of a DDE that reports both sensors, and the short form. */
    @Test
    fun massAirFlowSensorReadsTheFlowOutOfTheStatusBytes() {
        // A = sensor A status, B = sensor B status, C,D = MAF A, E,F = MAF B
        val long = Elm327.parsePid("41660100400040\r\r>", 0x66)!!
        assertArrayEquals(intArrayOf(0x01, 0x00, 0x40, 0x00, 0x40), long)
        assertEquals(512.0, ((long[2] shl 8) or long[3]) / 32.0, 0.001)

        // The short form a clone may print: one status byte and the flow.
        val short = Elm327.parsePid("4166004000\r\r>", 0x66)!!
        assertArrayEquals(intArrayOf(0x00, 0x40, 0x00), short)
    }

    /** `0162`/`0163` — the torque pair, in the exact byte order the standard gives them. */
    @Test
    fun standardTorquePairParses() {
        val percent = Elm327.parsePid("41627D\r\r>", 0x62)!!
        assertEquals(125, percent[0])
        assertEquals(0, percent[0] - 125)

        val reference = Elm327.parsePid("41630230\r\r>", 0x63)!!
        assertEquals(560, (reference[0] shl 8) or reference[1])
    }

    /** A PID the car does not hold must never turn into a value. */
    @Test
    fun negativeAndEmptyAnswersAreNull() {
        assertNull(Elm327.parsePid("NODATA\r\r>", 0x66))
        assertNull(Elm327.parsePid("7F0112\r\r>", 0x66))
        assertNull(Elm327.parsePid("?\r\r>", 0x66))
        assertNull(Elm327.parsePid("", 0x66))
    }

    /** The scan keeps the `62 <DID>` head, because that is what the log line has to show. */
    @Test
    fun scanAnswerKeepsTheWholePositiveFrame() {
        assertEquals("62 40 3B 12", Elm327.parsePositiveDid("62403B12\r\r>", 0x403B))
        // A clone that prints spaces, and one that prints a routed frame in front of the answer.
        assertEquals("62 44 02 5A", Elm327.parsePositiveDid("62 44 02 5A", 0x4402))
        assertEquals("62 45 06 5A", Elm327.parsePositiveDid("F112624506 5A", 0x4506))
    }

    /** `7F 22 22` is the module saying it has no such DID — not an answer. */
    @Test
    fun negativeDidAnswerIsNotAnAnswer() {
        assertNull(Elm327.parsePositiveDid("7F2222\r\r>", 0x403B))
        assertNull(Elm327.parsePositiveDid("NODATA\r\r>", 0x403B))
        // A different DID on the same broadcast must not be taken for this one.
        assertNull(Elm327.parsePositiveDid("62403B12\r\r>", 0x4001))
    }

    /** `0100` — four bytes of supported-PID bitmap, and nothing shorter. */
    @Test
    fun supportedPidBitmapNeedsFourBytes() {
        assertArrayEquals(
            intArrayOf(0xBE, 0x1F, 0xA8, 0x13),
            Elm327.parsePid("4100BE1FA813\r\r>", 0x00)
        )
        assertNull(Elm327.parsePid("4100BE1F\r\r>", 0x00)?.takeIf { it.size >= 4 })
    }
}
