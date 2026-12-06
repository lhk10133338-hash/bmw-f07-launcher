package com.hyteck.bmwf07launcher

import com.hyteck.bmwf07launcher.obd.DidDump
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * v5.13 (2026-12-06) — the `응답 DID 값 읽기` block's shape.
 *
 * The user asked for the current values of the DIDs the car already answers, on one screen and in
 * `DID=hex` form, to find the DID that moves with the oil temperature or with a gear change. What is
 * pinned here is exactly that shape: the `62 xx xx` frame header dropped so only the value is shown,
 * a DID that did not answer kept in the list as `--`, the answers grouped by their route, and a
 * route's list wrapped under its own name.
 */
class DidDumpTest {

    /** The value is what follows `62 xx xx`; a DID that answered nothing is `--`. */
    @Test
    fun aValueIsTheBytesAfterTheFrameHeader() {
        assertEquals("2F3C", DidDump.value("62 40 16 2F 3C"))
        assertEquals("0102", DidDump.value("62 40 00 01 02"))
        // A bare `62 xx xx` with no data keeps what came back rather than inventing a value.
        assertEquals("624016", DidDump.value("62 40 16"))
        assertEquals("--", DidDump.value(null))
        assertEquals("--", DidDump.value(""))
    }

    @Test
    fun aTokenIsTheDidEqualsItsValue() {
        assertEquals("4016=2F3C", DidDump.token(DidDump.Answer("7DF", 0x4016, "62 40 16 2F 3C")))
        assertEquals("4156=--", DidDump.token(DidDump.Answer("7DF", 0x4156, null)))
    }

    /** The heading counts what answered, then each route's values — missing ones included. */
    @Test
    fun theBlockGroupsByRouteAndKeepsTheMissingOnes() {
        val answers = listOf(
            DidDump.Answer("7DF", 0x4016, "62 40 16 2F"),
            DidDump.Answer("7DF", 0x4017, null),
            DidDump.Answer("7E1", 0x4000, "62 40 00 01 02"),
            DidDump.Answer("7E1", 0x4001, null)
        )
        val lines = DidDump.text(answers, 4.2).lines()
        assertEquals("응답 DID 값 · 4개 중 2개 응답 · 4.2초", lines[0])
        assertEquals("7DF 4016=2F 4017=--", lines[1])
        assertEquals("7E1 4000=0102 4001=--", lines[2])
        assertEquals(3, lines.size)
    }

    /** A route with more DIDs than a line holds wraps under the route's own name. */
    @Test
    fun aLongRouteWrapsBeneathItsName() {
        val answers = (0..4).map { DidDump.Answer("7E1", 0x4000 + it, null) }
        assertEquals(
            listOf("7E1 4000=-- 4001=--", "    4002=-- 4003=--", "    4004=--"),
            DidDump.lines("7E1", answers, perLine = 2)
        )
    }

    /** Nothing read yet is said in one line, not an empty heading. */
    @Test
    fun anEmptyDumpSaysSo() {
        assertEquals("응답 DID 값 · 아직 없음", DidDump.text(emptyList(), 0.0))
    }
}
