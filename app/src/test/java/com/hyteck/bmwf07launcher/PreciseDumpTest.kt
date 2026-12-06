package com.hyteck.bmwf07launcher

import com.hyteck.bmwf07launcher.obd.PreciseDump
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * v5.16 (2026-12-06) — the `정밀 덤프(기어/오일)` block's shape.
 *
 * The user's press after tomorrow's drive has to leave one screen he can photograph twice: the engine
 * oil temperature, the fuel DID's raw bytes, and the `DID=hex` answers of the gearbox's own blocks.
 * What is pinned here is that shape — the `62 xx xx` frame dropped so only the value is shown, the raw
 * bytes spaced out (`4F 5F 37`), a DID that did not answer kept as `--`, the answers grouped by header
 * in the order they were asked, and a note that says what the run could not finish.
 */
class PreciseDumpTest {

    /** The value is what follows `62 xx xx`, spaced byte by byte. */
    @Test
    fun aValueIsTheBytesAfterTheFrameHeaderSpaced() {
        assertEquals("4F 5F 37", PreciseDump.bytes("62 40 34 4F 5F 37"))
        assertEquals("4F 5F 37", PreciseDump.bytes("6240344F5F37"))
        assertEquals("00 49", PreciseDump.bytes("62 46 00 00 49"))
        // A bare frame with no data keeps what came back rather than inventing a value.
        assertEquals("62 40 34", PreciseDump.bytes("62 40 34"))
        assertEquals("--", PreciseDump.bytes(null))
        assertEquals("--", PreciseDump.bytes(""))
    }

    /** The oil line is the standard PID's byte and its `A - 40` in °C, or plainly nothing. */
    @Test
    fun theOilLineShowsTheByteAndItsTemperature() {
        assertEquals("OIL 015C = 8B → 99°C", PreciseDump.oilLine(intArrayOf(0x8B), 99))
        assertEquals("OIL 015C = 5A → 50°C", PreciseDump.oilLine(intArrayOf(0x5A), 50))
        assertEquals("OIL 015C = -- (응답 없음)", PreciseDump.oilLine(null, null))
        assertEquals("OIL 015C = -- (응답 없음)", PreciseDump.oilLine(intArrayOf(), null))
        // A byte that decodes to nothing is still shown: it is what the car answered.
        assertEquals("OIL 015C = FF", PreciseDump.oilLine(intArrayOf(0xFF), null))
    }

    /** The fuel line keeps the raw bytes beside the percentage, because the two disagreeing matters. */
    @Test
    fun theFuelLineKeepsTheRawBytesBesideThePercentage() {
        assertEquals("FUEL 4034 = 4F 5F 37 (79%)", PreciseDump.fuelLine("4F 5F 37", 79))
        assertEquals("FUEL 4034 = 4F 5F 37", PreciseDump.fuelLine("4F 5F 37", null))
        assertEquals("FUEL 4034 = --", PreciseDump.fuelLine(null, null))
        assertEquals("FUEL 4034 = --", PreciseDump.fuelLine("", 69))
    }

    @Test
    fun aTokenIsTheDidEqualsItsValue() {
        assertEquals(
            "4600=00 49",
            PreciseDump.token(PreciseDump.Answer("7E1", 0x4600, "62 46 00 00 49"))
        )
        assertEquals("F45C=--", PreciseDump.token(PreciseDump.Answer("6F1+12", 0xF45C, null)))
    }

    /** A long route wraps under its own name, and the headers keep the order they were asked in. */
    @Test
    fun aLongRouteWrapsBeneathItsName() {
        val answers = (0..4).map { PreciseDump.Answer("7E1", 0x4600 + it, null) }
        assertEquals(
            listOf("7E1 4600=-- 4601=--", "    4602=-- 4603=--", "    4604=--"),
            PreciseDump.lines("7E1", answers, perLine = 2)
        )
    }

    /**
     * v5.17 — the press asks the head of every block first, and the block still prints in DID order.
     *
     * Two photographs (cold and warm) have to read line for line: the answers arrive interleaved
     * (`46xx`, `43xx`, `41xx`), so the block sorts each route's own values instead of printing the
     * ask order.
     */
    @Test
    fun theBlockPrintsEachRouteInDidOrder() {
        val answers = listOf(
            PreciseDump.Answer("7E1", 0x4600, "62 46 00 01"),
            PreciseDump.Answer("7E1", 0x4300, "62 43 00 02"),
            PreciseDump.Answer("7E1", 0x4100, "62 41 00 03")
        )
        assertEquals(
            listOf(
                "정밀 덤프 · 3개 질의 · 3개 응답 · 1.0초",
                "OIL 015C = -- (응답 없음)",
                "FUEL 4034 = --",
                "7E1 4100=03 4300=02 4600=01"
            ),
            PreciseDump.text(answers, "OIL 015C = -- (응답 없음)", "FUEL 4034 = --", 1.0)
                .lines()
        )
    }

    /** The whole block: heading, oil, fuel, each header's values, then the run's own note. */
    @Test
    fun theBlockReadsHeadingOilFuelThenEachHeader() {
        val answers = listOf(
            PreciseDump.Answer("7E1", 0x4600, "62 46 00 00 49"),
            PreciseDump.Answer("7E1", 0x4601, null),
            PreciseDump.Answer("6F1+12", 0xF45C, null),
            PreciseDump.Answer("6F1+18", 0xF45C, null)
        )
        val lines = PreciseDump.text(
            answers = answers,
            oilLine = PreciseDump.oilLine(intArrayOf(0x8B), 99),
            fuelLine = PreciseDump.fuelLine("4F 5F 37", 79),
            seconds = 8.4,
            note = "일부 생략 · 시간 초과"
        ).lines()
        assertEquals("정밀 덤프 · 4개 질의 · 1개 응답 · 8.4초", lines[0])
        assertEquals("OIL 015C = 8B → 99°C", lines[1])
        assertEquals("FUEL 4034 = 4F 5F 37 (79%)", lines[2])
        assertEquals("7E1 4600=00 49 4601=--", lines[3])
        assertEquals("6F1+12 F45C=--", lines[4])
        assertEquals("6F1+18 F45C=--", lines[5])
        assertEquals("일부 생략 · 시간 초과", lines[6])
        assertEquals(7, lines.size)
    }

    /** A run that read nothing still says so in its heading, with the two single-value lines under it. */
    @Test
    fun anEmptyRunSaysSoAndKeepsTheTwoSingleValues() {
        val text = PreciseDump.text(
            answers = emptyList(),
            oilLine = PreciseDump.oilLine(null, null),
            fuelLine = PreciseDump.fuelLine(null, null),
            seconds = 1.2
        )
        assertEquals(
            listOf(
                "정밀 덤프 · 0개 질의 · 0개 응답 · 1.2초",
                "OIL 015C = -- (응답 없음)",
                "FUEL 4034 = --"
            ),
            text.lines()
        )
    }
}
