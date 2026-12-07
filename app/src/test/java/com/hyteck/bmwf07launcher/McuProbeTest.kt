package com.hyteck.bmwf07launcher

import com.hyteck.bmwf07launcher.mcu.DexStrings
import com.hyteck.bmwf07launcher.mcu.McuBinder
import com.hyteck.bmwf07launcher.mcu.McuPackage
import com.hyteck.bmwf07launcher.mcu.McuProbeText
import com.hyteck.bmwf07launcher.mcu.McuReport
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v5.19 (2026-12-07) — the `올인원 MCU 탐지` block, checked without a head unit.
 *
 * The probe itself can only be run on the car's own MEKEDE unit (system binder services, the vendor
 * APKs, three seconds of its broadcasts, its logcat), so what is tested here is everything that
 * decides what the block says: which service and package names belong in it, which DEX strings are
 * hints, whether a DEX can be walked at all, and whether the pinned box stays short and every part
 * is named. The block is what the user photographs, so a silent omission is the failure this guards.
 */
class McuProbeTest {

    // ------------------------------------------------------------- ① services

    @Test
    fun theUnitServicesMatchAndAospNoiseDoesNot() {
        for (name in listOf(
            "ts.MainUI", "ts.CanBus", "canbus", "can_service", "mcu", "MCUData",
            "forfan.service", "com.shkj.can", "syu.vehicle", "wits_can", "bmw_diag",
            "vehicle", "OBDService"
        )) {
            assertTrue("\"$name\" is the unit's own service", McuProbeText.matchesService(name))
        }
        // Both are in every Android and carry the pattern's letters by accident.
        for (name in listOf("stats", "statsd", "carrier_config", "package", "activity", "window")) {
            assertFalse("\"$name\" is AOSP noise, not the unit", McuProbeText.matchesService(name))
        }
    }

    @Test
    fun theUnitsOwnServicesAreListedBeforeAStrayMatch() {
        val names = listOf("vendor.car.foo", "ts.MainUI", "canbus", "VehicleHal")
        val sorted = names.sortedWith(compareBy({ McuProbeText.serviceOrder(it) }, { it }))
        assertEquals(
            listOf("canbus", "ts.MainUI", "VehicleHal", "vendor.car.foo"),
            sorted
        )
    }

    // ------------------------------------------------------------- ② packages

    @Test
    fun packageNamesAreMatchedByDotSegment() {
        for (pkg in listOf(
            "com.ts.MainUI", "com.ts.canui", "com.forfan.service", "com.syu.canbus",
            "com.wits.ksw", "com.shkj.car", "com.bmw.connected", "com.carinfo.app"
        )) {
            assertTrue("\"$pkg\" is the unit's software", McuProbeText.matchesPackage(pkg))
        }
        // `ts`/`tw`/`xy` as bare substrings would drag in half the store; only segments count.
        for (pkg in listOf(
            "com.android.settings", "com.google.android.twitch", "com.android.camera",
            "com.spotify.music", "com.android.chrome", "com.hyteck.bmwf07launcher"
        )) {
            if (pkg == "com.hyteck.bmwf07launcher") {
                // The one package that does match — which is why the probe skips its own name.
                assertTrue(McuProbeText.matchesPackage(pkg))
                continue
            }
            assertFalse("\"$pkg\" must not be pulled in", McuProbeText.matchesPackage(pkg))
        }
    }

    // ------------------------------------------------------------------ ③ DEX

    @Test
    fun dexHintsKeepClassesActionsAndValueNames() {
        assertEquals(
            "Lcom.ts.can.CanData;",
            McuProbeText.dexHint("Lcom/ts/can/CanData;")
        )
        assertEquals(
            "com.ts.can.ACTION_CAN_DATA",
            McuProbeText.dexHint("com.ts.can.ACTION_CAN_DATA")
        )
        for (name in listOf("Lcom/ts/canui/SpeedKph;", "CanOilTemp", "GearPos", "FuelLevel", "TpmsData")) {
            assertNotNull("\"$name\" names a value the user wants", McuProbeText.dexHint(name))
        }
        assertNull("a lowercase word is not a class", McuProbeText.dexHint("coilspring"))
        assertNull("a sentence is not a name", McuProbeText.dexHint("speed is too high today"))
        assertNull("an ordinary helper is not a hint", McuProbeText.dexHint("Landroid/app/Activity;"))
    }

    @Test
    fun aSyntheticDexIsWalkedAndGivesItsCandidateStrings() {
        val dex = dexOf(
            listOf(
                "Lcom/ts/can/CanData;",
                "com.ts.can.ACTION_CAN_DATA",
                "hello",
                "Landroid/app/Activity;"
            )
        )
        assertTrue(DexStrings.readable(dex))
        assertEquals(
            listOf("com.ts.can.CanData", "com.ts.can.ACTION_CAN_DATA"),
            DexStrings.candidates(dex)
        )
    }

    @Test
    fun aDamagedDexEndsTheWalkInsteadOfThrowing() {
        assertFalse(DexStrings.readable(ByteArray(16)))
        assertEquals(emptyList<String>(), DexStrings.candidates(ByteArray(16)))
        val truncated = dexOf(listOf("Lcom/ts/can/CanData;")).copyOf(0x70)
        assertFalse(DexStrings.readable(truncated))
        assertEquals(emptyList<String>(), DexStrings.candidates(truncated))
    }

    // ------------------------------------------------------------- the block

    @Test
    fun theBlockNamesEveryPartAndStaysInsideItsBox() {
        val report = McuReport(
            binder = listOf(
                McuBinder("ts.MainUI", "com.ts.can.ICanBus"),
                McuBinder("canbus", null)
            ),
            packages = listOf(
                McuPackage(
                    "com.ts.MainUI",
                    services = listOf("com.ts.can.CanService"),
                    providers = listOf("com.ts.can.CanProvider (com.ts.can)"),
                    receivers = listOf("com.ts.can.CanReceiver"),
                    actions = listOf("com.ts.can.ACTION_CAN_DATA")
                )
            ),
            dex = mapOf("com.ts.MainUI" to listOf("com.ts.can.CanData", "com.ts.can.ACTION_CAN_DATA")),
            actions = listOf("android.intent.action.BATTERY_CHANGED", "com.ts.can.ACTION_CAN_DATA"),
            received = listOf("android.intent.action.BATTERY_CHANGED level=90"),
            log = listOf("12-07 09:21:03.120 812 900 I CanData: speed=30 rpm=800"),
            seconds = 3.4,
            at = "09:21"
        )
        val text = McuProbeText.summary(report)
        val lines = text.split("\n")
        assertTrue("the box must not grow past ${McuProbeText.MAX_SUMMARY_LINES}", lines.size <= McuProbeText.MAX_SUMMARY_LINES)
        for (line in lines) {
            assertTrue(
                "\"$line\" must stay inside ${McuProbeText.MAX_LINE} characters",
                line.length <= McuProbeText.MAX_LINE
            )
        }
        assertTrue(text.startsWith(McuProbeText.HEAD))
        assertTrue("the press time and duration are the first line", text.contains("09:21 · 3.4초"))
        assertTrue("① the binder name and its descriptor", text.contains("바인더: ts.MainUI (com.ts.can.ICanBus)"))
        assertTrue("② the package with its component counts", text.contains("패키지: com.ts.MainUI [서비스 1·제공자 1·리시버 1·액션 1]"))
        assertTrue("③ the DEX candidates", text.contains("DEX com.ts.MainUI 2개: com.ts.can.CanData, com.ts.can.ACTION_CAN_DATA"))
        assertTrue("④ what the receiver heard", text.contains("방송: 등록 2개 · 수신 android.intent.action.BATTERY_CHANGED"))
        assertTrue("④ the log line", text.contains("로그: 12-07 09:21:03.120"))
    }

    @Test
    fun anEmptyBlockSaysWhyInsteadOfGoingBlank() {
        val refused = McuReport(
            binderNote = "listServices 거부 (NoSuchMethodException)",
            packageNote = "이름이 맞는 패키지 없음 (전체 210개)",
            logNote = "logcat 권한 없음",
            notes = listOf("표준 UID 설치: 숨은 API·logcat은 막히면 그대로 적힙니다"),
            seconds = 1.2
        )
        val text = McuProbeText.summary(refused)
        assertTrue(text.contains("바인더: 없음 (listServices 거부"))
        assertTrue(text.contains("패키지: 이름이 맞는 패키지 없음"))
        assertTrue(text.contains("로그: logcat 권한 없음"))
        assertTrue(text.contains("※ 표준 UID 설치"))
        assertTrue("no empty DEX section is invented", !text.contains("DEX"))
    }

    @Test
    fun actionCandidatesAreOnlyStringsThatCouldBeAnAction() {
        assertEquals(
            "com.ts.can.action.CAN_DATA",
            McuProbeText.actionCandidate("com.ts.can.action.CAN_DATA")
        )
        assertEquals(
            "com.ts.ACTION_MCU_SPEED",
            McuProbeText.actionCandidate("com.ts.ACTION_MCU_SPEED")
        )
        assertNull("a class path without an action is not one", McuProbeText.actionCandidate("com.ts.can.CanData"))
        assertNull("a bare word is not one", McuProbeText.actionCandidate("ACTION_DATA"))
        assertNull("a type descriptor is not one", McuProbeText.actionCandidate("Lcom/ts/can/CanAction;"))
    }

    @Test
    fun theLongFormKeepsOneItemPerLine() {
        val report = McuReport(
            binder = listOf(McuBinder("ts.MainUI", "com.ts.can.ICanBus")),
            packages = listOf(
                McuPackage("com.ts.MainUI", actions = listOf("com.ts.can.ACTION_CAN_DATA"))
            ),
            dex = mapOf("com.ts.MainUI" to listOf("com.ts.can.CanData")),
            actions = listOf("com.ts.can.ACTION_CAN_DATA"),
            received = listOf("com.ts.can.ACTION_CAN_DATA speed=30"),
            log = listOf("I CanData: speed=30"),
            seconds = 3.0
        )
        val detail = McuProbeText.detail(report)
        assertTrue(detail.first().startsWith(McuProbeText.HEAD))
        assertTrue(detail.contains("MCU 바인더 ts.MainUI → com.ts.can.ICanBus"))
        assertTrue(detail.contains("MCU 액션 com.ts.MainUI com.ts.can.ACTION_CAN_DATA"))
        assertTrue(detail.contains("MCU DEX com.ts.MainUI com.ts.can.CanData"))
        assertTrue(detail.contains("MCU 방송 수신 com.ts.can.ACTION_CAN_DATA speed=30"))
        assertTrue(detail.contains("MCU 로그 I CanData: speed=30"))
        assertTrue("each item is its own line: ${detail.size}", detail.size == 9)
    }

    @Test
    fun theLogFilterUsesWholeWords() {
        assertTrue(McuProbeText.matchesLogLine("12-07 09:21:03.120 812 900 I CanData: speed=30"))
        assertTrue(McuProbeText.matchesLogLine("12-07 09:21:03.120 812 900 D MainUI: onReceive"))
        assertTrue(McuProbeText.matchesLogLine("12-07 09:21:03.120 812 900 I YX-BMW: can frame"))
        assertFalse(McuProbeText.matchesLogLine("W/ActivityManager: cannot start service"))
        assertFalse(McuProbeText.matchesLogLine("I/Scan: nothing to do"))
        assertFalse(McuProbeText.matchesLogLine("D/OilPaint: brush ready"))
    }

    // --------------------------------------------------------------- helpers

    /**
     * A minimal but real DEX: header, `string_ids` table and `string_data_item`s, which is exactly
     * the three structures [DexStrings] reads.
     */
    private fun dexOf(strings: List<String>): ByteArray {
        val idsOff = 0x70
        val base = idsOff + strings.size * 4
        val data = ByteArrayOutputStream()
        val offsets = ArrayList<Int>()
        for (string in strings) {
            offsets.add(base + data.size())
            val bytes = string.toByteArray(Charsets.UTF_8)
            data.write(bytes.size) // uleb128 length, one byte for these short strings
            data.write(bytes)
            data.write(0)
        }
        val tail = data.toByteArray()
        val bytes = ByteArray(base + tail.size)
        bytes[0] = 'd'.code.toByte()
        bytes[1] = 'e'.code.toByte()
        bytes[2] = 'x'.code.toByte()
        bytes[3] = 0x0A
        putInt(bytes, 0x38, strings.size)
        putInt(bytes, 0x3C, idsOff)
        for (index in offsets.indices) putInt(bytes, idsOff + index * 4, offsets[index])
        System.arraycopy(tail, 0, bytes, base, tail.size)
        return bytes
    }

    private fun putInt(bytes: ByteArray, off: Int, value: Int) {
        bytes[off] = (value and 0xFF).toByte()
        bytes[off + 1] = ((value shr 8) and 0xFF).toByte()
        bytes[off + 2] = ((value shr 16) and 0xFF).toByte()
        bytes[off + 3] = ((value shr 24) and 0xFF).toByte()
    }
}

// v5.19 test file rerun marker
