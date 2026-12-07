package com.hyteck.bmwf07launcher

import com.hyteck.bmwf07launcher.mcu.DexClasses
import com.hyteck.bmwf07launcher.mcu.DexStrings
import com.hyteck.bmwf07launcher.mcu.McuAidl
import com.hyteck.bmwf07launcher.mcu.McuAidlInterface
import com.hyteck.bmwf07launcher.mcu.McuAidlMethod
import com.hyteck.bmwf07launcher.mcu.McuProbeText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v5.22 (2026-12-07) — the unit's AIDL read as classes, checked against a **real DEX**.
 *
 * The fixture `app/src/test/resources/aidl/ITsSpeechCar.dex` is not hand-written: it is compiled by
 * the SDK's own `aidl` and `d8` from
 *
 *     package com.ts.tsspeechlib.car;
 *     interface ITsSpeechCar {
 *         int getCarSpeed(); int getCarRpm(); int getGearPos(); String getGearName();
 *         int getFuelLevel(); int getOilTemp(); boolean isCarOn(); boolean isDoorOpen(int index);
 *         void setCarInfo(int value); void sendCmd(String cmd); byte[] getRawData();
 *         int getSpeed(int wheel);
 *     }
 *
 * — the same compiler and the same shape as the vendor's `ITsSpeechCar` on the unit, so the walk is
 * checked against real `class_defs`, a real `class_data_item` and real `static final int
 * TRANSACTION_…` values, not against a fixture invented by the parser it tests.
 *
 * What a head unit alone can answer — whether the bound service really answers those codes — is
 * covered in `McuAidlCallTest`, which drives the same call path against a local binder.
 */
class DexClassesTest {

    private val dex: ByteArray by lazy {
        javaClass.classLoader!!.getResourceAsStream("aidl/ITsSpeechCar.dex")!!.readBytes()
    }

    private val car = "com.ts.tsspeechlib.car.ITsSpeechCar"

    // -------------------------------------------------------------- the walk

    @Test
    fun theInterfaceIsReadWithEveryMethod() {
        val found = DexClasses.classes(dex) { it == car }.single()
        assertTrue("ITsSpeechCar is an interface", found.isInterface)
        // The DEX lists its members by name; the interface's own order comes from the numbers and is
        // checked in `theProxyProvesTheInterfaceIsMeantToBeCalled`.
        assertEquals(
            listOf(
                "getCarRpm", "getCarSpeed", "getFuelLevel", "getGearName", "getGearPos",
                "getOilTemp", "getRawData", "getSpeed", "isCarOn", "isDoorOpen", "sendCmd",
                "setCarInfo"
            ),
            found.methods.map { it.name }
        )
        assertEquals("java.lang.Object", found.superName)
        // The compiler's Stub is the class that extends Binder, not the interface.
        assertEquals(
            "android.os.Binder",
            DexClasses.classes(dex) { it == "$car\$Stub" }.single().superName
        )
    }

    @Test
    fun everyMethodKeepsItsParameterAndReturnTypes() {
        val methods = DexClasses.classes(dex) { it == car }.single().methods.associateBy { it.name }
        assertEquals("int", methods.getValue("getCarSpeed").ret)
        assertEquals(emptyList<String>(), methods.getValue("getCarSpeed").params)
        assertEquals("java.lang.String", methods.getValue("getGearName").ret)
        assertEquals("boolean", methods.getValue("isCarOn").ret)
        assertEquals("boolean", methods.getValue("isDoorOpen").ret)
        assertEquals(listOf("int"), methods.getValue("isDoorOpen").params)
        assertEquals("void", methods.getValue("setCarInfo").ret)
        assertEquals(listOf("int"), methods.getValue("setCarInfo").params)
        assertEquals("void", methods.getValue("sendCmd").ret)
        assertEquals(listOf("java.lang.String"), methods.getValue("sendCmd").params)
        assertEquals("byte[]", methods.getValue("getRawData").ret)
        assertEquals(listOf("int"), methods.getValue("getSpeed").params)
    }

    @Test
    fun theStubCarriesEveryTransactionNumber() {
        val stub = DexClasses.classes(dex) { it == "$car\$Stub" }.single()
        val codes = stub.fields.filter { it.name.startsWith("TRANSACTION_") }
            .associate { it.name.removePrefix("TRANSACTION_") to it.value }
        for ((index, name) in listOf(
            "getCarSpeed", "getCarRpm", "getGearPos", "getGearName", "getFuelLevel", "getOilTemp",
            "isCarOn", "isDoorOpen", "setCarInfo", "sendCmd", "getRawData", "getSpeed"
        ).withIndex()) {
            assertEquals("TRANSACTION_$name is $index + FIRST_CALL_TRANSACTION", index + 1, codes[name])
        }
        assertEquals("nothing but the constants", 12, codes.size)
    }

    @Test
    fun theProxyProvesTheInterfaceIsMeantToBeCalled() {
        val iface = McuAidl.interfaces(dex, McuProbeText.MAIN_UI).first()
        assertEquals(car, iface.name)
        assertTrue("the compiler's Stub was in the same DEX", iface.stub)
        assertTrue("and its Proxy too", iface.proxy)
        assertEquals(12, iface.methods.size)
        assertEquals("every method has its number", 12, iface.numbered.size)
    }

    @Test
    fun theInterfaceListPutsITsSpeechCarFirst() {
        val names = McuAidl.interfaces(dex, McuProbeText.MAIN_UI).map { it.name }
        assertEquals(listOf(car, "com.ts.tsspeechlib.ITsSpeech"), names)
    }

    // ------------------------------------------------------- read-only rule

    @Test
    fun onlyTheStrictlyReadOnlyGettersAreCallable() {
        val methods = McuAidl.interfaces(dex, McuProbeText.MAIN_UI).first().methods
        val callable = methods.filter { it.readOnly }.map { it.name }
        assertEquals(
            listOf(
                "getCarSpeed", "getCarRpm", "getGearPos", "getGearName", "getFuelLevel",
                "getOilTemp", "isCarOn"
            ),
            callable
        )
        // A parameter, an array return, or a mutating verb keeps a method out of the call list.
        for (name in listOf("isDoorOpen", "setCarInfo", "sendCmd", "getRawData", "getSpeed")) {
            assertFalse("\"$name\" must not be called", methods.first { it.name == name }.readOnly)
        }
    }

    @Test
    fun noMutatingVerbSurvivesTheNameFilter() {
        for (name in listOf(
            "setSpeed", "openDoor", "closeDoor", "sendCmd", "cmd", "controlCar", "writeData",
            "reset", "clearFault", "deleteAll", "removeKey", "startEngine", "stopEngine",
            "getAndReset", "getSettings", "getCmdState", "getOpenState", "isDoorOpenAndClose"
        )) {
            assertFalse(
                "\"$name\" could change something",
                McuAidl.isReadOnly(name, "int", emptyList())
            )
        }
        // A plain getter of a vehicle value is called.
        for (name in listOf("getSpeed", "getCarSpeed", "isCarOn", "getGearPos", "getOilTemp")) {
            assertTrue("\"$name\" is a read-only getter", McuAidl.isReadOnly(name, "int", emptyList()))
        }
        // An unsupported return type is not read: a parcelable needs a class loader we do not have.
        assertFalse(McuAidl.isReadOnly("getCarInfo", "com.ts.CarInfo", emptyList()))
        assertFalse(McuAidl.isReadOnly("getRaw", "byte[]", emptyList()))
        assertFalse(McuAidl.isReadOnly("getSpeed", "void", emptyList()))
    }

    @Test
    fun aSignatureIsWrittenAsTheUnitDeclaresIt() {
        val methods = McuAidl.interfaces(dex, McuProbeText.MAIN_UI).first().methods
            .associateBy { it.name }
        assertEquals("1 getCarSpeed():int", methods.getValue("getCarSpeed").display)
        assertEquals("4 getGearName():String", methods.getValue("getGearName").display)
        assertEquals("8 isDoorOpen(int):boolean", methods.getValue("isDoorOpen").display)
        assertEquals("12 getSpeed(int):int", methods.getValue("getSpeed").display)
        // A method whose stub value is missing is still shown, with `?` instead of a number.
        assertEquals(
            "? getCarSpeed():int",
            McuAidlMethod("getCarSpeed", "int").display
        )
    }

    // ------------------------------------------------------------ damaged input

    @Test
    fun aDamagedDexEndsTheWalkInsteadOfThrowing() {
        assertEquals(emptyList<String>(), DexClasses.names(ByteArray(16)))
        assertEquals(
            emptyList<McuAidlInterface>(),
            McuAidl.interfaces(ByteArray(16), McuProbeText.MAIN_UI)
        )
        // Strings intact, class table cut: the header says more classes than the file holds.
        val truncated = dex.copyOf(0x200)
        assertTrue("the string table is still readable", DexStrings.readable(truncated))
        assertEquals(emptyList<String>(), DexClasses.names(truncated))
        // A zeroed class count is a file with no classes, not a crash.
        val noClasses = dex.copyOf()
        for (offset in 0x60..0x63) noClasses[offset] = 0
        assertEquals(emptyList<String>(), DexClasses.names(noClasses))
    }

    @Test
    fun aClassThatOnlyStartsWithICapitalIsNotAnInterfaceEntry() {
        // `ITsSpeechCar$Stub` and `ITsSpeechCar$Default` are classes of the same file, not interfaces.
        val names = DexClasses.names(dex)
        assertTrue(names.contains("$car\$Stub"))
        assertFalse(names.any { it == "com.ts.tsspeechlib.car.I" })
        assertEquals(
            listOf(car, "com.ts.tsspeechlib.ITsSpeech"),
            McuAidl.interfaces(dex, McuProbeText.MAIN_UI).map { it.name }
        )
    }

    // ---------------------------------------------------------------- merging

    @Test
    fun twoReadingsOfOneInterfaceFillEachOthersGaps() {
        val first = McuAidlInterface(
            name = car,
            pkg = McuProbeText.MAIN_UI,
            methods = listOf(
                McuAidlMethod("getCarSpeed", "int", transaction = null),
                McuAidlMethod("getGearPos", "int", transaction = 3)
            ),
            stub = false
        )
        val second = McuAidlInterface(
            name = car,
            pkg = McuProbeText.CAR_CLIENT,
            methods = listOf(
                McuAidlMethod("getCarSpeed", "int", transaction = 1),
                McuAidlMethod("isCarOn", "boolean", transaction = 7)
            ),
            stub = true,
            proxy = true
        )
        val merged = McuAidl.merge(first, second)
        assertEquals(listOf("getCarSpeed", "getGearPos", "isCarOn"), merged.methods.map { it.name })
        assertEquals(1, merged.methods.first { it.name == "getCarSpeed" }.transaction)
        assertEquals(3, merged.methods.first { it.name == "getGearPos" }.transaction)
        assertTrue("a stub seen anywhere counts", merged.stub)
        assertTrue(merged.proxy)
        assertEquals("the package of the first reading is kept", McuProbeText.MAIN_UI, merged.pkg)
        assertEquals(first, McuAidl.merge(first, first.copy(name = "com.ts.Other")))
        assertEquals(second, McuAidl.merge(null, second))
    }

    @Test
    fun theRankIsTheBriefsOwnOrder() {
        assertTrue(McuAidl.rank(car) < McuAidl.rank("com.ts.tsspeechlib.car.ITsCarService"))
        assertTrue(McuAidl.rank("com.ts.tsspeechlib.car.ITsCarService") < McuAidl.rank("com.ts.tsspeechlib.ITsSpeech"))
        assertTrue(McuAidl.rank("com.ts.tsspeechlib.ITsSpeech") < McuAidl.rank("com.ts.car.ICarClient"))
        assertTrue(McuAidl.rank("com.ts.car.ICarClient") < McuAidl.rank("com.ts.can.ICanBus"))
    }

    @Test
    fun descriptorsBecomeTypeNames() {
        assertEquals("int", DexClasses.typeName("I"))
        assertEquals("void", DexClasses.typeName("V"))
        assertEquals("boolean", DexClasses.typeName("Z"))
        assertEquals("java.lang.String", DexClasses.typeName("Ljava/lang/String;"))
        assertEquals("com.ts.tsspeechlib.car.ITsSpeechCar", DexClasses.typeName("Lcom/ts/tsspeechlib/car/ITsSpeechCar;"))
        assertEquals("byte[]", DexClasses.typeName("[B"))
        assertEquals("String[]", DexClasses.shortType("java.lang.String[]"))
        assertEquals("java.lang.String[]", DexClasses.typeName("[Ljava/lang/String;"))
        assertEquals("String", DexClasses.shortType("java.lang.String"))
        assertEquals("int", DexClasses.shortType("int"))
        assertEquals("byte[]", DexClasses.shortType("byte[]"))
        assertNotNull(DexClasses.typeName("[[I"))
    }

    @Test
    fun aClassThatIsNotThereIsNullNotAThrow() {
        assertNull(DexClasses.classes(dex) { it == "com.ts.NoSuchInterface" }.firstOrNull())
        assertEquals(emptyList<McuAidlInterface>(), McuAidl.interfaces(ByteArray(0), McuProbeText.MAIN_UI))
    }
}
