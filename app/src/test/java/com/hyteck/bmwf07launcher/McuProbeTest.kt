package com.hyteck.bmwf07launcher

import com.hyteck.bmwf07launcher.mcu.DexStrings
import com.hyteck.bmwf07launcher.mcu.McuAidl
import com.hyteck.bmwf07launcher.mcu.McuAidlInterface
import com.hyteck.bmwf07launcher.mcu.McuAidlMethod
import com.hyteck.bmwf07launcher.mcu.McuBind
import com.hyteck.bmwf07launcher.mcu.McuBinder
import com.hyteck.bmwf07launcher.mcu.McuCall
import com.hyteck.bmwf07launcher.mcu.McuFile
import com.hyteck.bmwf07launcher.mcu.McuHeard
import com.hyteck.bmwf07launcher.mcu.McuPackage
import com.hyteck.bmwf07launcher.mcu.McuProbeText
import com.hyteck.bmwf07launcher.mcu.McuProfile
import com.hyteck.bmwf07launcher.mcu.McuProvider
import com.hyteck.bmwf07launcher.mcu.McuReport
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v5.20 (2026-12-07) — the `올인원 MCU 탐지` block, checked without a head unit.
 *
 * The probe itself can only be run on the car's own MEKEDE unit (system binder services, the vendor
 * APKs, three seconds of its broadcasts, its logcat, its `/sdcard`), so what is tested here is
 * everything that decides what the block says: which service and package names belong in it, which
 * DEX strings are hints and in what order, whether a DEX can be walked at all and to its end, and
 * whether the pinned box names every part without cutting it into `외 N개`.
 *
 * Every case below is taken from the two car photographs of v5.19: `batterystats` and `diskstats`
 * taking the binder line, `외 15개` hiding fifteen packages, `*****Study*****` and
 * `ACTION_ARGUMENT_*` taking the DEX lines, and `/storage/emulated/0/TsCarInfo/CanData.txt` written
 * as `.storage.emulated.0.TsCarInfo.CanData.txt`.
 */
class McuProbeTest {

    // ------------------------------------------------------------- ① services

    @Test
    fun theUnitServicesMatchAndAospNoiseDoesNot() {
        for (name in listOf(
            "ts.MainUI", "ts.CanBus", "canbus", "can_service", "mcu", "MCUData",
            "forfan.service", "com.shkj.can", "syu.vehicle", "wits_can", "bmw_diag",
            "vehicle", "OBDService", "vendor.car.foo", "carinfo"
        )) {
            assertTrue("\"$name\" is the unit's own service", McuProbeText.matchesService(name))
        }
        // The v5.19 photograph's first line, plus the rest of AOSP's statistics family.
        for (name in listOf(
            "stats", "statsd", "batterystats", "binder_calls_stats", "diskstats", "netstats",
            "procstats", "usagestats", "appops", "content_suggestions", "telecom", "telephony",
            "bluetooth_manager", "trust", "input_method", "shortcut", "mount", "print",
            "webviewupdate", "carrier_config", "package", "activity", "window", "media.camera"
        )) {
            assertFalse("\"$name\" is AOSP noise, not the unit", McuProbeText.matchesService(name))
        }
        // A `car`/`can` inside another word is not the unit's: `scan` is not `can`.
        for (name in listOf("scan", "camera", "scanner", "vacancy")) {
            assertFalse("\"$name\" merely contains letters", McuProbeText.matchesService(name))
        }
    }

    @Test
    fun theUnitsOwnServicesAreListedBeforeAStrayMatch() {
        val names = listOf("vendor.car.foo", "ts.MainUI", "canbus", "VehicleHal")
        val sorted = names.sortedWith(compareBy({ McuProbeText.serviceOrder(it) }, { it }))
        assertEquals(listOf("canbus", "ts.MainUI", "VehicleHal", "vendor.car.foo"), sorted)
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
            "com.spotify.music", "com.android.chrome"
        )) {
            assertFalse("\"$pkg\" must not be pulled in", McuProbeText.matchesPackage(pkg))
        }
    }

    // ------------------------------------------------------------------ ③ DEX

    @Test
    fun dexHintsKeepClassesActionsPathsAndValueNames() {
        assertEquals("com.ts.can.CanData", McuProbeText.dexHint("Lcom/ts/can/CanData;"))
        assertEquals("com.ts.can.ACTION_CAN_DATA", McuProbeText.dexHint("com.ts.can.ACTION_CAN_DATA"))
        for (name in listOf("Lcom/ts/canui/SpeedKph;", "CanOilTemp", "GearPos", "FuelLevel", "TpmsData")) {
            assertNotNull("\"$name\" names a value the user wants", McuProbeText.dexHint(name))
        }
        // The CAN-data path keeps its slashes: v5.19 wrote it as `.storage.emulated.0…`.
        assertEquals(
            "/storage/emulated/0/TsCarInfo/CanData.txt",
            McuProbeText.dexHint("/storage/emulated/0/TsCarInfo/CanData.txt")
        )
        assertEquals("content://com.ts.can", McuProbeText.dexHint("content://com.ts.can"))
        assertNull("a lowercase word is not a class", McuProbeText.dexHint("coilspring"))
        assertNull("a sentence is not a name", McuProbeText.dexHint("speed is too high today"))
        assertNull("an ordinary helper is not a hint", McuProbeText.dexHint("Landroid/app/Activity;"))
        assertNull("a framework action is in every app", McuProbeText.dexHint("android.intent.action.VIEW"))
    }

    @Test
    fun touchConstantsAndPaddedTagsAreDropped() {
        for (name in listOf(
            "ACTION_DOWN", "ACTION_MOVE", "ACTION_UP", "ACTION_CANCEL", "ACTION_CLICK",
            "ACTION_ACCESSIBILITY_FOCUS", "ACTION_CLEAR_ACCESSIBILITY_FOCUS",
            "ACTION_ARGUMENT_EXTEND_SELECTION_BOOLEAN", "ACTION_ARGUMENT_MOVEMENT_GRANULARITY_INT",
            "*****Study*****", "******************Study**************nTpmsType==",
            "*****ACTION_DOWN*****", "*****ACTION_MOVE_*****"
        )) {
            assertNull("\"$name\" is noise", McuProbeText.dexCandidate(name))
        }
        // The padding is not part of a name: padded, the real one still passes.
        assertEquals("CanData", McuProbeText.dexHint("***CanData***"))
        // Another brand's CAN command is not this car.
        assertNull(McuProbeText.dexCandidate("ACTION_BAIC_YUANBAO_CMD"))
    }

    @Test
    fun theBmwCanPathRanksFirst() {
        val ranked = listOf(
            "com.ts.can.ACTION_CAN_DATA",
            "/storage/emulated/0/TsCarInfo/CanData.txt",
            "com.ts.can.bmw.zmyt.CanBmwActivity",
            "com.ts.can.bmw.zmyt.CanBmwService",
            "CanBmwData"
        ).mapNotNull { McuProbeText.dexCandidate(it) }
            .sortedByDescending { it.score }
            .map { it.text }
        assertEquals(
            listOf(
                "com.ts.can.bmw.zmyt.CanBmwActivity",
                "com.ts.can.bmw.zmyt.CanBmwService",
                "CanBmwData",
                "/storage/emulated/0/TsCarInfo/CanData.txt",
                "com.ts.can.ACTION_CAN_DATA"
            ),
            ranked
        )
    }

    @Test
    fun theWholeTableIsWalkedSoAnEarlyStopCannotHideThePath() {
        // 400 table-order strings that used to fill the 24 slots, then the one that matters.
        val junk = (0 until 400).map { "ACTION_ARGUMENT_FAKE_$it" }
        val dex = dexOf(junk + listOf("Lcom/ts/can/bmw/zmyt/CanBmwData;"))
        val hints = DexStrings.candidates(dex)
        assertTrue("the walk must reach the end of the table: $hints", hints.isNotEmpty())
        assertEquals(
            "the BMW CAN class is first whatever its table position",
            "com.ts.can.bmw.zmyt.CanBmwData",
            hints.first()
        )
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
    fun theDexAlsoYieldsTheCanCommandsToListenFor() {
        val dex = dexOf(
            listOf(
                "ACTION_CAN_LAUNCHER_CMD",
                "ACTION_CAN_SPEECH_CMD",
                "ACTION_BAIC_YUANBAO_CMD",
                "ACTION_DOWN",
                "com.ts.can.ACTION_CAN_DATA"
            )
        )
        val scan = DexStrings.scan(dex)
        assertEquals(listOf("ACTION_CAN_LAUNCHER_CMD", "ACTION_CAN_SPEECH_CMD"), scan.shortActions)
        assertTrue(
            "a dotted action is a candidate for the platform: ${scan.actionCandidates}",
            scan.actionCandidates.contains("com.ts.can.ACTION_CAN_DATA")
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
    fun theBlockNamesEveryPartWithoutCuttingIt() {
        val report = fullReport()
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
        assertTrue("the press time and duration are the first line", text.contains("10:58 · 3.7초"))
        assertTrue("① the binder name and its descriptor", text.contains("바인더: ts.MainUI (com.ts.can.ICanBus)"))
        // ② every one of the eighteen package names, not `외 15개`
        assertTrue(text.contains("패키지(18): "))
        for (pkg in PACKAGES) {
            assertTrue("\"$pkg\" must be named", text.contains(pkg))
        }
        assertFalse("no package may be counted away", text.contains("외 15"))
        // ②b all sixteen services, abbreviated, plus the provider's authority and the receivers
        for (service in SERVICES) {
            val short = McuProbeText.shortComponent(service, "com.ts.MainUI")
            assertTrue("\"$short\" must be named", text.contains(short))
        }
        assertTrue("the provider's authority is the URI", text.contains("content://com.ts.can"))
        assertTrue("the receivers are named", text.contains("BootReceiver"))
        // ③ the BMW CAN path first, then the rest of the DEX
        assertTrue("the BMW CAN line comes first", text.contains("★ BMW CAN(zmyt)"))
        assertTrue(
            "the vendor's own class",
            text.indexOf("com.ts.can.bmw.zmyt.CanBmwActivity") < text.indexOf("DEX com.ts.MainUI")
        )
        assertTrue("the CAN-data path is kept as written", text.contains("/storage/emulated/0/TsCarInfo/CanData.txt"))
        assertTrue("the CAN command is named", text.contains("ACTION_CAN_LAUNCHER_CMD"))
        // ④ the CAN-data file, its size and what it last wrote
        assertTrue(text.contains("CanData.txt: /storage/emulated/0/TsCarInfo/CanData.txt · 1,024 B"))
        assertTrue(text.contains("마지막: 2026-12-07 10:58:27 speed=30 rpm=800"))
        // ⑤ the broadcast that came three times, with its extras
        assertTrue(text.contains("ACTION_CAN_LAUNCHER_CMD ×3 {cmd=1,speed=30}"))
        // ⑥ the log line on the CAN path, not a DisplayPolicy one
        assertTrue(text.contains("zmyt.CanBmwActivity"))
        assertTrue(text.contains("저장: /storage/emulated/0/Download/bmw_launcher_mcu_probe.txt"))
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
        assertTrue(
            "no empty DEX hint section is invented",
            !text.contains("★ BMW CAN") && !text.contains("DEX com.ts")
        )
    }

    @Test
    fun aMissingCanDataFileIsOnePlainLine() {
        val report = McuReport(
            files = listOf(McuFile("/storage/emulated/0/TsCarInfo/CanData.txt", false)),
            seconds = 3.0,
            at = "10:58"
        )
        val text = McuProbeText.summary(report)
        assertTrue(text.contains("CanData.txt: /storage/emulated/0/TsCarInfo/CanData.txt · 없음"))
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
                McuPackage(
                    "com.ts.MainUI",
                    providers = listOf(McuProvider("com.ts.can.CanProvider", "com.ts.can")),
                    actions = listOf("com.ts.can.ACTION_CAN_DATA")
                )
            ),
            dex = mapOf("com.ts.MainUI" to listOf("com.ts.can.CanData")),
            actions = listOf("com.ts.can.ACTION_CAN_DATA"),
            received = listOf(McuHeard("com.ts.can.ACTION_CAN_DATA", "speed=30", 2)),
            files = listOf(McuFile("/storage/emulated/0/TsCarInfo/CanData.txt", true, 512, listOf("speed=30"))),
            log = listOf("I CanData: speed=30"),
            savedTo = "/storage/emulated/0/Download/bmw_launcher_mcu_probe.txt",
            seconds = 3.0
        )
        val detail = McuProbeText.detail(report)
        assertTrue(detail.first().startsWith(McuProbeText.HEAD))
        assertTrue(detail.contains("MCU 바인더 ts.MainUI → com.ts.can.ICanBus"))
        assertTrue(detail.contains("MCU 제공자 com.ts.MainUI com.ts.can.CanProvider authority=com.ts.can"))
        assertTrue(detail.contains("MCU 액션 com.ts.MainUI com.ts.can.ACTION_CAN_DATA"))
        assertTrue(detail.contains("MCU 파일 /storage/emulated/0/TsCarInfo/CanData.txt · 512 B"))
        assertTrue(detail.contains("MCU 파일 /storage/emulated/0/TsCarInfo/CanData.txt | speed=30"))
        assertTrue(detail.contains("MCU 방송 수신 com.ts.can.ACTION_CAN_DATA ×2 speed=30"))
        assertTrue(detail.contains("MCU 로그 I CanData: speed=30"))
        assertTrue(detail.contains("MCU 저장 /storage/emulated/0/Download/bmw_launcher_mcu_probe.txt"))
        assertTrue("each item is its own line: ${detail.size}", detail.size == 13)
    }

    @Test
    fun theLogFilterUsesWholeWordsAndPrefersTheCanPath() {
        assertTrue(McuProbeText.matchesLogLine("12-07 09:21:03.120 812 900 I CanData: speed=30"))
        assertTrue(McuProbeText.matchesLogLine("12-07 09:21:03.120 812 900 D MainUI: onReceive"))
        assertTrue(McuProbeText.matchesLogLine("12-07 09:21:03.120 812 900 I YX-BMW: can frame"))
        assertTrue(McuProbeText.matchesLogLine("Window{7050043 u0 com.ts.MainUI/com.ts.can.bmw.zmyt.CanBm}"))
        assertFalse(McuProbeText.matchesLogLine("W/ActivityManager: cannot start service"))
        assertFalse(McuProbeText.matchesLogLine("I/Scan: nothing to do"))
        assertFalse(McuProbeText.matchesLogLine("D/OilPaint: brush ready"))
        assertTrue(
            "a CAN line beats a DisplayPolicy one",
            McuProbeText.logLineScore("I DisplayPolicy: Win Window{7050043 u0 com.ts.MainUI}") <
                McuProbeText.logLineScore("I CanData: speed=30")
        )
    }

    @Test
    fun wrappingNeverOverflowsAndCountsWhatItLeftOut() {
        val items = (1..40).map { "com.ts.can.bmw.zmyt.CanBmwItem$it" }
        val lines = McuProbeText.wrap("DEX com.ts.MainUI 40개: ", items, maxLines = 3)
        assertEquals(3, lines.size)
        for (line in lines) assertTrue("\"$line\" is too long", line.length <= McuProbeText.MAX_LINE)
        assertTrue("the rest is counted, not lost", lines.last().endsWith("…외 34개") ||
            lines.last().contains("외 "))
        for (line in McuProbeText.wrap("  서비스: ", SERVICES, maxLines = 3)) {
            assertTrue("\"$line\" is too long", line.length <= McuProbeText.MAX_LINE)
        }
    }

    // ------------------------------------------- v5.21 AIDL and vehicle API

    @Test
    fun aidlNamesAreReadFromTheirDescriptors() {
        assertEquals(
            "com.ts.tsspeechlib.car.ITsCarService\$Stub",
            McuProbeText.aidlName("Lcom/ts/tsspeechlib/car/ITsCarService\$Stub;")
        )
        assertEquals(
            "com.ts.can.ICanBus\$Stub\$Proxy",
            McuProbeText.aidlName("Lcom/ts/can/ICanBus\$Stub\$Proxy;")
        )
        // The interface itself, without the compiler's suffix.
        assertEquals("com.ts.car.client.ICarClient", McuProbeText.aidlName("com.ts.car.client.ICarClient"))
        assertNull("an interface needs a package", McuProbeText.aidlName("ICan"))
        assertNull("a class is not an interface", McuProbeText.aidlName("Lcom/ts/car/CarService;"))
        assertNull("a plain word is not an AIDL name", McuProbeText.aidlName("Intent"))
        assertNull("a framework interface is everywhere", McuProbeText.aidlName("android.os.IServiceManager"))
    }

    @Test
    fun vehicleApiKeepsWordsAndDropsLookalikes() {
        // The brief's own words: speed, rpm, gear, fuel, oil, temp, door, tpms, volt, zmyt, can.
        for (name in listOf(
            "getSpeed", "setGear", "rpmValue", "FuelLevel", "engineOilTemp", "DoorState",
            "TpmsData", "getVoltage", "zmytGetCarSta", "CanData", "canMessage",
            "Lcom/ts/canui/GearPos;"
        )) {
            assertNotNull("\"$name\" names vehicle data", McuProbeText.vehicleApi(name))
        }
        // The lookalikes the unfiltered search would drag in, one letter away from a token.
        for (name in listOf(
            "candidate", "cancel", "scan", "cannot", "temperature", "coilspring",
            "speed is too high", "android.intent.action.VIEW", "ACTION_DOWN"
        )) {
            assertNull("\"$name\" is not vehicle data", McuProbeText.vehicleApi(name))
        }
        // A getter of a vehicle word matters more than a bare `Can…` name.
        val getter = McuProbeText.vehicleApi("getSpeed")!!
        val bare = McuProbeText.vehicleApi("CanData")!!
        assertTrue("${getter.score} > ${bare.score}", getter.score > bare.score)
        // `zmyt` is the car's own path and ranks above both.
        assertTrue(McuProbeText.vehicleApi("zmytGetCarSta")!!.score > getter.score)
    }

    @Test
    fun oneWalkYieldsTheAidlTheServicesAndTheApi() {
        val dex = dexOf(
            listOf(
                "Lcom/ts/tsspeechlib/car/ITsCarService\$Stub;",
                "Lcom/ts/can/ICanBus\$Stub\$Proxy;",
                "Lcom/ts/car/client/CarClientService;",
                "Lcom/ts/can/CanDataLogService;",
                "getSpeed", "setGear", "FuelLevel", "candidate", "scan",
                "com.ts.can.ACTION_CAN_DATA"
            )
        )
        val scan = DexStrings.scan(dex)
        assertEquals(
            listOf(
                "com.ts.tsspeechlib.car.ITsCarService\$Stub",
                "com.ts.can.ICanBus\$Stub\$Proxy"
            ),
            scan.aidl
        )
        assertTrue(
            "the vendor services are named: ${scan.services}",
            scan.services.contains("com.ts.car.client.CarClientService") &&
                scan.services.contains("com.ts.can.CanDataLogService")
        )
        assertTrue("the getters are found: ${scan.api}", scan.api.contains("getSpeed"))
        assertFalse("a lookalike is not API: ${scan.api}", scan.api.contains("candidate"))
        assertFalse("a lookalike is not API: ${scan.api}", scan.api.contains("scan"))
    }

    // ------------------------------------------------- the v5.21 block

    /** The v5.22 answer sits above the rest, and none of it is cut. */
    @Test
    fun theAnswerIsTheFirstThingInTheBox() {
        val report = verdictReport()
        val text = McuProbeText.summary(report)
        val lines = text.split("\n")
        assertTrue("the box must not grow past ${McuProbeText.MAX_SUMMARY_LINES}", lines.size <= McuProbeText.MAX_SUMMARY_LINES)
        for (line in lines) {
            assertTrue("\"$line\" must stay inside ${McuProbeText.MAX_LINE} characters", line.length <= McuProbeText.MAX_LINE)
        }
        assertTrue(
            "the verdict is the first sentence",
            text.contains("판정: 가능 — TsCarService(com.ts.tsspeechlib.car.ITsSpeechCar)")
        )
        // v5.22 ① the interface's methods, each with the number it is called by
        assertTrue(
            "the interface heads the box: $text",
            text.contains("① ITsSpeechCar · com.ts.tsspeechlib.car.ITsSpeechCar · 메서드 4 · TRANSACTION 4")
        )
        assertTrue(text.contains("1 getCarSpeed():int"))
        assertTrue(text.contains("4 getGearName():String"))
        // v5.22 ② what those getters answered
        assertTrue(text.contains("② 실값 3/4개"))
        assertTrue(text.contains("getCarSpeed():int=118"))
        assertTrue(text.contains("getGearName():String=\"D5\""))
        assertTrue("a refused call keeps its reason", text.contains("getCarRpm():int(실패: 500ms 무응답)"))
        // v5.23 ③ the other interfaces and their vehicle words (none on this speech one)
        assertTrue(text.contains("③ 차량 메서드 0개 · 다른 AIDL 1: ITsSpeech(3)"))
        // ④ com.ts.car.client, its components and its DEX core
        assertTrue(text.contains("④ com.ts.car.client · 서비스 2·제공자 0·리시버 1·액션 1·액티비티 2"))
        assertTrue(text.contains("액티비티: .car.client.CarMainActivity"))
        assertTrue(text.contains("AIDL(2): com.ts.tsspeechlib.car.ITsCarService\$Stub"))
        assertTrue(text.contains("차량API(") && text.contains("getSpeed"))
        // ⑤ MainUI's AIDL and its CAN class
        assertTrue(text.contains("⑤ MainUI AIDL(1): com.ts.can.ICanBus\$Stub"))
        assertTrue(text.contains("CAN 클래스: ") && text.contains("com.ts.can.bmw.zmyt.CanBmwActivity"))
        // ⑥ one line per bind attempt, with the descriptor or the reason
        assertTrue(text.contains("⑥ 바인딩 3: 성공 1 · 거부 2"))
        assertTrue(text.contains("TsCarService · 성공 com.ts.tsspeechlib.car.ITsSpeechCar"))
        assertTrue(text.contains("CanDataLogService · 거부 SecurityException: not exported from uid 1000"))
        assertTrue(text.contains("MainService · 거부 bindService=false"))
        // The order is the brief's: the interface and its values first, then the rest.
        val roles = listOf(
            "판정:", "① ITsSpeechCar", "② 실값", "③ 차량 메서드", "④ com.ts.car.client",
            "⑤ MainUI AIDL", "⑥ 바인딩", "바인더:"
        )
        for (index in 1 until roles.size) {
            assertTrue(
                "\"${roles[index - 1]}\" must come before \"${roles[index]}\"",
                text.indexOf(roles[index - 1]) < text.indexOf(roles[index])
            )
        }
    }

    /** A twelve-method interface survives the box: the last method is named, not counted away. */
    @Test
    fun everyMethodOfTheInterfaceIsNamedInTheBox() {
        val methods = listOf(
            "getCarSpeed" to "int", "getCarRpm" to "int", "getGearPos" to "int",
            "getGearName" to "java.lang.String", "getFuelLevel" to "int", "getOilTemp" to "int",
            "isCarOn" to "boolean", "isDoorOpen" to "boolean", "setCarInfo" to "void",
            "sendCmd" to "void", "getRawData" to "byte[]", "getSpeed" to "int"
        ).mapIndexed { index, (name, ret) ->
            McuAidlMethod(
                name = name,
                ret = ret,
                params = when (name) {
                    "isDoorOpen", "getSpeed" -> listOf("int")
                    "sendCmd" -> listOf("java.lang.String")
                    else -> emptyList()
                },
                transaction = index + 1
            )
        }
        val text = McuProbeText.summary(
            McuReport(
                aidl = listOf(
                    McuAidlInterface(
                        name = "com.ts.tsspeechlib.car.ITsSpeechCar",
                        pkg = "com.ts.MainUI",
                        methods = methods,
                        stub = true,
                        proxy = true
                    )
                ),
                seconds = 4.0,
                at = "17:05"
            )
        )
        for (method in methods) {
            assertTrue(
                "\"${method.name}\" must be in the box: $text",
                text.contains("${method.transaction} ${method.name}(")
            )
        }
        for (line in text.split("\n")) {
            assertTrue("\"$line\" must stay inside ${McuProbeText.MAX_LINE} characters", line.length <= McuProbeText.MAX_LINE)
        }
    }

    @Test
    fun aMissingInterfaceSaysWhyInsteadOfGoingBlank() {
        val text = McuProbeText.summary(
            McuReport(
                aidlNote = "APK를 읽지 못해 메서드를 알 수 없음",
                callNote = "연결된 바인더 없음 → 실값 호출 생략",
                seconds = 2.0,
                at = "17:05"
            )
        )
        assertTrue(text.contains("① “ITsSpeechCar” 없음: APK를 읽지 못해 메서드를 알 수 없음"))
        assertTrue(text.contains("② 실값: 연결된 바인더 없음 → 실값 호출 생략"))
        assertTrue("③ says the other list is empty instead of going blank", text.contains("③ 차량 메서드 0개 · 다른 AIDL 없음"))
    }

    @Test
    fun theVerdictSeparatesAPermissionWallFromNoChannelAtAll() {
        val refused = listOf(
            McuBind("com.ts.can.CanDataLogService", false, reason = "not exported from uid 1000")
        )
        assertEquals(
            "불가(권한) — car.client에 AIDL 있음, 바인딩 1개 전부 거부",
            McuReport(binds = refused, profiles = mapOf(McuProbeText.CAR_CLIENT to McuProfile(aidl = listOf("com.ts.x.ICar\$Stub")))).verdict
        )
        assertEquals(
            "불가 — 바인딩 1개 전부 거부, AIDL 흔적도 없음",
            McuReport(binds = refused).verdict
        )
        assertEquals(
            "가능 — TsCarService(com.ts.x.ITsCarService)",
            McuReport(
                binds = listOf(
                    McuBind("com.ts.tsspeechlib.car.TsCarService", true, "com.ts.x.ITsCarService")
                )
            ).verdict
        )
    }

    /**
     * v5.23 — the vehicle words of the interfaces beside `ITsSpeechCar`, and the whole list in the
     * saved file.
     *
     * The brief asks for every method whose name carries rpm, speed, gear, fuel, oil, temp, coolant,
     * door, tpms, volt, batt, engine, car, can, wheel, steer, radar or signal. The box names the
     * interface each one belongs to (two services can each have a `GetSpeed`) and the file keeps the
     * signature and number of every one, including a setter that is never called.
     */
    @Test
    fun theVehicleWordsOfTheOtherInterfacesAreListedWithTheirInterface() {
        val function = McuAidlInterface(
            name = "com.ts.tsspeechlib.function.ITsSpeechFunction",
            pkg = McuProbeText.MAIN_UI,
            methods = listOf(
                McuAidlMethod("GetSpeed", "int", transaction = 1),
                McuAidlMethod("GetOilLeftOver", "int", transaction = 2),
                McuAidlMethod("GetCarDoorInfo", "int[]", transaction = 3),
                McuAidlMethod("IsCameraMode", "boolean", transaction = 9),
                McuAidlMethod("SetCarInfo", "void", listOf("int"), 10)
            ),
            stub = true,
            proxy = true
        )
        val canBus = McuAidlInterface(
            name = "com.ts.can.ICanBus",
            pkg = McuProbeText.CAR_CLIENT,
            methods = listOf(
                McuAidlMethod("GetRpm", "int", transaction = 1),
                McuAidlMethod("GetGear", "int", transaction = 2),
                McuAidlMethod("isSpeaking", "boolean", transaction = 3)
            ),
            stub = true
        )
        val report = McuReport(
            aidl = listOf(
                McuAidlInterface(
                    name = McuAidl.PRIMARY,
                    pkg = McuProbeText.MAIN_UI,
                    methods = listOf(McuAidlMethod("getCarSpeed", "int", transaction = 1)),
                    stub = true
                ),
                function,
                canBus
            ),
            seconds = 9.0,
            at = "17:31"
        )
        val text = McuProbeText.summary(report)
        assertTrue(
            text,
            text.contains("③ 차량 메서드 6개 · 다른 AIDL 2: ITsSpeechFunction(5), ICanBus(3)")
        )
        assertTrue(
            text,
            text.contains("ITsSpeechFunction: GetSpeed:int, GetOilLeftOver:int, GetCarDoorInfo:int[], SetCarInfo:void")
        )
        assertTrue(text, text.contains("ICanBus: GetRpm:int, GetGear:int"))
        assertTrue("a method with no vehicle word stays out", !text.contains("IsCameraMode:int"))
        assertTrue("the primary's own methods are ①, not repeated", !text.contains("ITsSpeechCar: getCarSpeed"))

        // The file gets every hit with its number and signature, callable or not.
        val detail = McuProbeText.detail(report)
        for (line in listOf(
            "MCU 차량메서드 com.ts.tsspeechlib.function.ITsSpeechFunction code=1 GetSpeed():int 읽기전용",
            "MCU 차량메서드 com.ts.tsspeechlib.function.ITsSpeechFunction code=3 GetCarDoorInfo():int[] 읽기전용",
            "MCU 차량메서드 com.ts.tsspeechlib.function.ITsSpeechFunction code=10 SetCarInfo(int):void",
            "MCU 차량메서드 com.ts.can.ICanBus code=1 GetRpm():int 읽기전용"
        )) {
            assertTrue("the file must carry \"$line\": $detail", detail.contains(line))
        }
    }

    /** v5.23 — one press binds eight services; the sentence names two and counts the rest. */
    @Test
    fun theVerdictNamesTwoOfEightBindsAndCountsTheRest() {
        val report = McuReport(
            binds = listOf(
                McuBind(
                    "com.ts.tsspeechlib.car.TsCarService", true, McuAidl.PRIMARY, null, 17
                ),
                McuBind(
                    "com.ts.tsspeechlib.function.TsFunctionService", true,
                    "com.ts.tsspeechlib.function.ITsSpeechFunction", null, 21
                ),
                McuBind(
                    "com.ts.tsspeechlib.music.TsMusicService", true,
                    "com.ts.tsspeechlib.music.ITsMusic", null, 12
                ),
                McuBind(
                    "com.ts.can.CanDataLogService", false,
                    reason = "SecurityException: not exported from uid 1000", ms = 4
                )
            ),
            calls = listOf(
                McuCall("GetSpeed():int", 1, "48", ok = true, ms = 3, iface = "com.ts.tsspeechlib.function.ITsSpeechFunction"),
                McuCall("IsCameraMode():boolean", 9, "false", ok = true, ms = 2, iface = "com.ts.tsspeechlib.function.ITsSpeechFunction")
            )
        )
        assertEquals(
            "가능 — TsCarService(com.ts.tsspeechlib.car.ITsSpeechCar), " +
                "TsFunctionService(com.ts.tsspeechlib.function.ITsSpeechFunction) 외 1개 · 실값 2/2",
            report.verdict
        )
    }

    @Test
    fun aMissingCarClientSaysWhyInOneLine() {
        val absent = McuProbeText.summary(McuReport(seconds = 4.0, at = "16:02"))
        assertTrue(
            "a missing package is named, not left blank: $absent",
            absent.contains("④ car.client com.ts.car.client · 패키지 목록에 없음")
        )
        val unreadable = McuProbeText.summary(
            McuReport(
                packages = listOf(McuPackage(McuProbeText.CAR_CLIENT, services = listOf("x.CarService"))),
                dexNote = mapOf(McuProbeText.CAR_CLIENT to "APK 경로 없음 (NameNotFoundException)"),
                seconds = 4.0
            )
        )
        assertTrue(unreadable.contains("DEX: APK 경로 없음 (NameNotFoundException)"))
    }

    // --------------------------------------------------------------- helpers

    private val PACKAGES = listOf(
        "com.ts.MainUI", "com.ts.activate", "com.ts.apk", "com.ts.canui", "com.ts.set",
        "com.ts.bt", "com.ts.radio", "com.ts.video", "com.ts.music", "com.ts.navi",
        "com.ts.dvr", "com.ts.tpms", "com.ts.can", "com.ts.mcu", "com.ts.factory",
        "com.ts.update", "com.ts.mirror", "com.ts.weather"
    )

    private val SERVICES = listOf(
        "com.ts.can.CanService", "com.ts.can.bmw.zmyt.CanBmwService", "com.ts.MainUI.TsService",
        "com.ts.MainUI.McuService", "com.ts.can.CanJniService", "com.ts.can.CanInfoService",
        "com.ts.can.CanDataService", "com.ts.main.MainService", "com.ts.mcu.McuService",
        "com.ts.can.TpmsService", "com.ts.can.DoorService", "com.ts.can.FuelService",
        "com.ts.can.GearService", "com.ts.can.SpeedService", "com.ts.can.RpmService",
        "com.ts.MainUI.BtService"
    )

    /**
     * The v5.21 press as the unit's own answer would look: `com.ts.car.client` read to its DEX, the
     * three services bound once each, and one of them open.
     */
    private fun verdictReport(): McuReport = McuReport(
        binderNote = "이름이 맞는 서비스 없음 (전체 186개)",
        packages = listOf(
            McuPackage(
                pkg = McuProbeText.CAR_CLIENT,
                services = listOf(
                    "com.ts.car.client.CarClientService",
                    "com.ts.car.client.CarDataService"
                ),
                receivers = listOf("com.ts.car.client.BootReceiver"),
                activities = listOf(
                    "com.ts.car.client.CarMainActivity",
                    "com.ts.car.client.CarSettingsActivity"
                ),
                actions = listOf("com.ts.car.ACTION_CAN_DATA")
            ),
            McuPackage(
                pkg = McuProbeText.MAIN_UI,
                services = listOf(
                    "com.ts.tsspeechlib.car.TsCarService",
                    "com.ts.can.CanDataLogService",
                    "com.ts.MainUI.MainService"
                ),
                providers = listOf(McuProvider("com.ts.can.CanProvider", "com.ts.can")),
                receivers = listOf("com.ts.MainUI.BootReceiver")
            )
        ),
        profiles = mapOf(
            McuProbeText.CAR_CLIENT to McuProfile(
                aidl = listOf(
                    "com.ts.tsspeechlib.car.ITsCarService\$Stub",
                    "com.ts.tsspeechlib.car.ITsCarService\$Stub\$Proxy"
                ),
                services = listOf("com.ts.car.client.CarClientService"),
                api = listOf("getSpeed", "getRpm", "getGear", "getFuel", "CanData", "zmytGetCarSta"),
                actions = listOf("com.ts.car.ACTION_CAN_DATA")
            ),
            McuProbeText.MAIN_UI to McuProfile(
                aidl = listOf("com.ts.can.ICanBus\$Stub"),
                api = listOf("getSpeed")
            )
        ),
        binds = listOf(
            McuBind(
                "com.ts.tsspeechlib.car.TsCarService", true,
                McuAidl.PRIMARY, null, 41
            ),
            McuBind(
                "com.ts.can.CanDataLogService", false,
                reason = "SecurityException: not exported from uid 1000", ms = 3
            ),
            McuBind(
                "com.ts.MainUI.MainService", false,
                reason = "bindService=false (서비스 없음·비공개)", ms = 2
            )
        ),
        aidl = listOf(
            McuAidlInterface(
                name = McuAidl.PRIMARY,
                pkg = McuProbeText.MAIN_UI,
                methods = listOf(
                    McuAidlMethod("getCarSpeed", "int", transaction = 1),
                    McuAidlMethod("getCarRpm", "int", transaction = 2),
                    McuAidlMethod("getGearPos", "int", transaction = 3),
                    McuAidlMethod("getGearName", "java.lang.String", transaction = 4)
                ),
                stub = true,
                proxy = true
            ),
            McuAidlInterface(
                name = "com.ts.tsspeechlib.ITsSpeech",
                pkg = McuProbeText.MAIN_UI,
                methods = listOf(
                    McuAidlMethod("isSpeaking", "boolean", transaction = 1),
                    McuAidlMethod("getVolume", "int", transaction = 2),
                    McuAidlMethod("setVolume", "void", listOf("int"), 3)
                ),
                stub = true,
                proxy = true
            )
        ),
        calls = listOf(
            McuCall("getCarSpeed():int", 1, "118", ok = true, ms = 4),
            McuCall("getCarRpm():int", 2, "", ok = false, ms = 500, note = "500ms 무응답"),
            McuCall("getGearPos():int", 3, "3", ok = true, ms = 3),
            McuCall("getGearName():String", 4, "\"D5\"", ok = true, ms = 3)
        ),
        dex = mapOf(McuProbeText.MAIN_UI to listOf("com.ts.can.bmw.zmyt.CanBmwActivity")),
        actions = listOf("ACTION_CAN_LAUNCHER_CMD"),
        files = listOf(McuFile("/storage/emulated/0/TsCarInfo/CanData.txt", false)),
        logNote = "해당 줄 없음",
        savedTo = "/storage/emulated/0/Download/bmw_launcher_mcu_probe.txt",
        seconds = 12.4,
        at = "16:02"
    )

    /** The block exactly as the car's v5.19 press would have produced it, had v5.20 written it. */
    private fun fullReport(): McuReport = McuReport(
        binder = listOf(
            McuBinder("ts.MainUI", "com.ts.can.ICanBus"),
            McuBinder("canbus", null),
            McuBinder("mcu", "com.ts.mcu.IMcu")
        ),
        packages = PACKAGES.map { pkg ->
            if (pkg == "com.ts.MainUI") {
                McuPackage(
                    pkg = pkg,
                    services = SERVICES,
                    providers = listOf(McuProvider("com.ts.can.CanProvider", "com.ts.can")),
                    receivers = listOf(
                        "com.ts.MainUI.BootReceiver", "com.ts.can.CanReceiver",
                        "com.ts.MainUI.CmdReceiver"
                    )
                )
            } else {
                McuPackage(pkg, services = listOf("$pkg.Service"))
            }
        },
        dex = mapOf(
            "com.ts.MainUI" to listOf(
                "com.ts.can.bmw.zmyt.CanBmwActivity",
                "com.ts.can.bmw.zmyt.CanBmwService",
                "CanBmwData",
                "/storage/emulated/0/TsCarInfo/CanData.txt",
                "com.ts.can.CanData",
                "com.ts.can.CanJni",
                "com.ts.can.CanInfo",
                "ACTION_CAN_LAUNCHER_CMD",
                "ACTION_CAN_SPEECH_CMD",
                "com.ts.can.ACTION_CAN_DATA",
                "com.ts.can.ACTION_CAN_SPEED"
            )
        ),
        actions = listOf(
            "android.intent.action.BATTERY_CHANGED", "ACTION_CAN_LAUNCHER_CMD",
            "com.ts.ACTION_CAN_LAUNCHER_CMD", "com.ts.can.ACTION_CAN_LAUNCHER_CMD",
            "com.ts.MainUI.ACTION_CAN_LAUNCHER_CMD", "ACTION_CAN_SPEECH_CMD"
        ),
        received = listOf(
            McuHeard(
                "com.ts.MainUI.ACTION_CAN_LAUNCHER_CMD", "cmd=1,speed=30", 3
            ),
            McuHeard("android.intent.action.BATTERY_CHANGED", "level=90,voltage=14000")
        ),
        files = listOf(
            McuFile(
                path = "/storage/emulated/0/TsCarInfo/CanData.txt",
                exists = true,
                bytes = 1024,
                lastLines = listOf("2026-12-07 10:58:27 speed=30 rpm=800")
            )
        ),
        log = listOf(
            "12-07 10:58:25.910 1152 1173 I DisplayPolicy: Win Window{7050043 u0 com.ts.MainUI}",
            "12-07 10:58:25.911 2084 2084 I com.ts.MainUI/com.ts.can.bmw.zmyt.CanBmwActivity: created"
        ),
        savedTo = "/storage/emulated/0/Download/bmw_launcher_mcu_probe.txt",
        seconds = 3.7,
        at = "10:58"
    )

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
            var value = bytes.size
            while (true) {
                val byte = value and 0x7F
                value = value ushr 7
                data.write(if (value == 0) byte else byte or 0x80)
                if (value == 0) break
            }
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

// v5.20 test file
