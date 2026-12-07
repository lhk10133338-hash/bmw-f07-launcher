package com.hyteck.bmwf07launcher

import com.hyteck.bmwf07launcher.mcu.DexClasses
import com.hyteck.bmwf07launcher.mcu.McuAidl
import com.hyteck.bmwf07launcher.mcu.McuProbeText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v5.23 (2026-12-07) — the names the unit's own interface uses, read from a **real DEX**.
 *
 * The v5.22 press on the car bound `TsCarService` in 17 ms and read one value out of the interface's
 * twenty-nine methods. The interface is written the way a Windows toolchain writes Java: `GetSpeed`,
 * `GetOilLeftOver`, `GetCarDoorInfo`, `IsCameraMode`, with a lower-case `getLineEps` beside them, and
 * three of its getters answer `int[]`. The filter was a plain `get…`/`is…` with a primitive or
 * `String` return, so twelve values stayed unread.
 *
 * The fixture `app/src/test/resources/aidl/ITsSpeechFunction.dex` is compiled by the SDK's own
 * `aidl` and `d8` from the interface below (its `.aidl` sits beside the DEX), so this is checked
 * against real `class_defs`, real method types and real `TRANSACTION_` values:
 *
 *     package com.ts.tsspeechlib.function;
 *     interface ITsSpeechFunction {
 *         int GetSpeed(); int GetOilLeftOver(); int[] GetCarDoorInfo(); int[] GetCarFrRadar();
 *         int[] GetCarLrRadar(); int GetTotalKilometers(); boolean GetLeftTurnSignal();
 *         boolean IsCameraMode(); int GetMcuPowerState(); void SetCarInfo(int value);
 *         void SendCmd(String cmd); int GetSpeedByWheel(int wheel);
 *     }
 *
 * What a head unit alone can answer — whether those codes really answer on the bound binder — is the
 * local-binder half in `McuAidlCallTest`.
 */
class McuUppercaseAidlTest {

    private val dex: ByteArray by lazy {
        javaClass.classLoader!!.getResourceAsStream("aidl/ITsSpeechFunction.dex")!!.readBytes()
    }

    private val car = "com.ts.tsspeechlib.function.ITsSpeechFunction"

    private val iface by lazy { McuAidl.interfaces(dex, McuProbeText.MAIN_UI).single() }

    // ------------------------------------------------------------ the walk

    @Test
    fun theCapitalisedGettersAreReadWithTheirNumbers() {
        assertEquals(car, iface.name)
        assertTrue("the compiler's Stub was in the same DEX", iface.stub)
        assertTrue("and its Proxy too", iface.proxy)
        assertEquals(12, iface.methods.size)
        assertEquals("every method has its number", 12, iface.numbered.size)
        val codes = iface.methods.associate { it.name to it.transaction }
        assertEquals(1, codes["GetSpeed"])
        assertEquals(2, codes["GetOilLeftOver"])
        assertEquals(3, codes["GetCarDoorInfo"])
        assertEquals(9, codes["GetMcuPowerState"])
        assertEquals(12, codes["GetSpeedByWheel"])
    }

    @Test
    fun theArrayGettersKeepTheirReturnType() {
        val methods = iface.methods.associateBy { it.name }
        for (name in listOf("GetCarDoorInfo", "GetCarFrRadar", "GetCarLrRadar")) {
            assertEquals("\"$name\" answers int[]", "int[]", methods.getValue(name).ret)
        }
        assertEquals("3 GetCarDoorInfo():int[]", methods.getValue("GetCarDoorInfo").display)
        assertEquals("int", methods.getValue("GetSpeed").ret)
        assertEquals("boolean", methods.getValue("IsCameraMode").ret)
        assertEquals(listOf("int"), methods.getValue("GetSpeedByWheel").params)
    }

    /** The DEX descriptors the brief names, as the type names the box prints. */
    @Test
    fun theArrayDescriptorsBecomeTypeNames() {
        assertEquals("int[]", DexClasses.typeName("[I"))
        assertEquals("float[]", DexClasses.typeName("[F"))
        assertEquals("int[]", McuAidl.short(DexClasses.typeName("[I")))
    }

    // ------------------------------------------------------- read-only rule

    @Test
    fun theNineReadOnlyGettersAreCallable() {
        assertEquals(
            listOf(
                "GetSpeed", "GetOilLeftOver", "GetCarDoorInfo", "GetCarFrRadar", "GetCarLrRadar",
                "GetTotalKilometers", "GetLeftTurnSignal", "IsCameraMode", "GetMcuPowerState"
            ),
            iface.readOnly.map { it.name }
        )
        // The setter, the sender and the getter that takes a wheel stay out of the call list.
        for (name in listOf("SetCarInfo", "SendCmd", "GetSpeedByWheel")) {
            assertFalse("\"$name\" must not be called", iface.methods.first { it.name == name }.readOnly)
        }
    }

    @Test
    fun eitherCaseIsAGetterAndAnOrdinaryWordIsNot() {
        for (name in listOf(
            "GetSpeed", "GETSPEED", "GetOilLeftOver", "IsCameraMode", "GetCarDoorInfo",
            "getLineEps", "get_door", "get2"
        )) {
            assertTrue("\"$name\" is a getter", McuAidl.isGetterName(name))
        }
        // Words that begin with the same letters but no new word after the verb.
        for (name in listOf("issue", "island", "getter", "get", "is", "SetSpeed", "get speed")) {
            assertFalse("\"$name\" is not a getter", McuAidl.isGetterName(name))
        }
        // The safety rule holds in either case: a mutating verb in the name still blocks the call.
        assertFalse(McuAidl.isReadOnly("GetAndReset", "int", emptyList()))
        assertFalse(McuAidl.isReadOnly("IsDoorOpenAndClose", "boolean", emptyList()))
        assertFalse(McuAidl.isReadOnly("GetSettings", "int", emptyList()))
        // A simple array is read; a parcelable or a bigger array is not.
        assertTrue(McuAidl.isReadOnly("GetCarDoorInfo", "int[]", emptyList()))
        assertFalse(McuAidl.isReadOnly("GetRawData", "byte[]", emptyList()))
        assertFalse(McuAidl.isReadOnly("GetNames", "java.lang.String[]", emptyList()))
        assertFalse(McuAidl.isReadOnly("GetCarInfo", "com.ts.CarInfo", emptyList()))
        assertFalse(McuAidl.isReadOnly("GetSpeed", "int", listOf("int")))
    }

    // ------------------------------------------------------ vehicle words

    @Test
    fun everyMethodThatNamesAVehicleValueIsFound() {
        val named = iface.methods.filter { McuAidl.isVehicleMethod(it.name) }.map { it.name }
        assertEquals(
            listOf(
                "GetSpeed", "GetOilLeftOver", "GetCarDoorInfo", "GetCarFrRadar", "GetCarLrRadar",
                "GetLeftTurnSignal", "SetCarInfo", "GetSpeedByWheel"
            ),
            named
        )
        // The setter is listed even though it is never called: it names the value the MCU keeps.
        assertFalse(iface.methods.first { it.name == "SetCarInfo" }.readOnly)
        // The words the brief adds beyond this fixture's own names.
        for (name in listOf(
            "GetRpm", "GetGearPos", "GetFuelLevel", "GetCoolantTemp", "GetDoorState", "GetTpms",
            "GetVoltage", "GetBatteryVoltage", "GetEngineTemp", "engine_speed", "SteerAngle",
            "WheelSpeed", "GetRadar", "GetCanSpeed", "canbus", "CanData"
        )) {
            assertTrue("\"$name\" names a vehicle value", McuAidl.isVehicleMethod(name))
        }
    }

    @Test
    fun theVehicleWordsThatHideInOrdinaryWordsAreNotTaken() {
        for (name in listOf(
            "cancel", "Cancel", "candidate", "scan", "ScanBus", "cannot", "care", "IslandMode",
            "Getter", "SetVolume", "playSong", "GetName", "speak"
        )) {
            assertFalse("\"$name\" names no vehicle value", McuAidl.isVehicleMethod(name))
        }
    }

    /** The ③ list is by name; the file's list carries the full signature of each hit. */
    @Test
    fun aVehicleMethodKeepsItsSignatureForTheFile() {
        val method = iface.methods.first { it.name == "GetSpeedByWheel" }
        assertEquals("12 GetSpeedByWheel(int):int", method.display)
        assertTrue(McuAidl.isVehicleMethod(method.name))
        assertFalse("a parameter keeps it out of the call list", method.readOnly)
    }
}
