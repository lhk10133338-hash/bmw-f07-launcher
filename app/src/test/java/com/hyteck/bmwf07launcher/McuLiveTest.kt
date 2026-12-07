package com.hyteck.bmwf07launcher

import android.os.Binder
import android.os.Parcel
import android.os.RemoteException
import com.hyteck.bmwf07launcher.mcu.MCU_CAR_INTERFACE
import com.hyteck.bmwf07launcher.mcu.MCU_FUNCTION_INTERFACE
import com.hyteck.bmwf07launcher.mcu.McuAidlInterface
import com.hyteck.bmwf07launcher.mcu.McuAidlMethod
import com.hyteck.bmwf07launcher.mcu.McuLiveState
import com.hyteck.bmwf07launcher.mcu.McuLiveValue
import com.hyteck.bmwf07launcher.mcu.booleanOf
import com.hyteck.bmwf07launcher.mcu.gearWithReverse
import com.hyteck.bmwf07launcher.mcu.hybridSpeed
import com.hyteck.bmwf07launcher.mcu.intArrayOf
import com.hyteck.bmwf07launcher.mcu.intOf
import com.hyteck.bmwf07launcher.mcu.mcuPlans
import com.hyteck.bmwf07launcher.mcu.mcuPoll
import com.hyteck.bmwf07launcher.mcu.merged
import com.hyteck.bmwf07launcher.mcu.volumeText
import com.hyteck.bmwf07launcher.ui.withMcu
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * v5.24 (2026-12-07) — the 올인원's live values: the hybrid, the volume, the reverse gear, and one
 * poll spoken to a binder.
 *
 * The rules are plain Kotlin, so the precedence between the unit's speed and the vLinker's is
 * checked here rather than on a moving car: a `0` from the unit (parked, or a sleeping CAN link)
 * must fall back to the adapter, and a `1` from `isBackCar` must put `R` on the screen before any
 * OBD frame arrives. The poll is checked against a local [Binder] that answers like the unit's own
 * `Stub` — the same `writeNoException`, the same `writeInt` / `writeIntArray` — because a value read
 * as the wrong type would fail in the car and nowhere else.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class McuLiveTest {

    private companion object {
        const val SPEED = 1
        const val OIL = 2
        const val TOTAL = 3
        const val LEFT = 4
        const val RIGHT = 5
        const val EMERGENCY = 6
        const val DOORS = 7
        const val VOLUME = 21
        const val MAX_VOLUME = 22
        const val MUTE = 23
        const val BACK = 24
        const val REFUSED = 99
    }

    // ------------------------------------------------------------------ hybrid

    /** The unit's speed wins while it moves; the adapter's carries the car when it does not. */
    @Test
    fun theUnitsSpeedWinsOnlyWhileItMoves() {
        assertEquals(48, hybridSpeed(48, 47))
        assertEquals(47, hybridSpeed(0, 47))
        assertEquals(0, hybridSpeed(0, null))
        assertEquals(47, hybridSpeed(null, 47))
        assertNull(hybridSpeed(null, null))
        // A negative answer is a decoder's nonsense, not a speed: the adapter still knows.
        assertEquals(47, hybridSpeed(-3, 47))
    }

    /** `isBackCar == 1` is `R`, whatever the transmission has said; otherwise the gear stays. */
    @Test
    fun theReverseSwitchTurnsTheGearBoxToR() {
        assertEquals("R", gearWithReverse("D5", 1))
        assertEquals("D5", gearWithReverse("D5", 0))
        assertNull(gearWithReverse(null, 0))
        assertEquals("S5", gearWithReverse("S5", null))
        assertEquals("R", gearWithReverse(null, 1))
    }

    /** `VOL 28/30`, `MUTE`, or nothing — never a made-up denominator. */
    @Test
    fun theVolumeReadoutKeepsTheUnitsOwnNumbers() {
        assertEquals("VOL 28/30", volumeText(28, 30, false))
        assertEquals("MUTE", volumeText(28, 30, true))
        assertEquals("VOL 28", volumeText(28, null, false))
        assertEquals("VOL 28", volumeText(28, 0, false))
        assertNull(volumeText(null, 30, false))
        // A mute whose value has not arrived is still a mute.
        assertEquals("MUTE", volumeText(null, null, true))
    }

    /** The settings line always carries the four values the brief names. */
    @Test
    fun theSettingsLineNamesAllFourValues() {
        val line = McuLiveState(
            carBound = true,
            functionBound = true,
            speed = 48,
            volume = 28,
            maxVolume = 30,
            mute = false,
            backCar = 0,
            doors = listOf(0, 0, 0, 0),
            updatedAt = 1_000L
        ).statusLine(now = 1_500L)
        assertTrue(line, line.startsWith("올인원 실시간: 연결됨"))
        assertTrue(line, line.contains("속도 48"))
        assertTrue(line, line.contains("볼륨 28/30"))
        assertTrue(line, line.contains("후진 0"))
        assertTrue(line, line.contains("도어 닫힘"))
        assertFalse(line, line.contains("비상"))

        val open = McuLiveState(
            carBound = true,
            speed = 0,
            leftTurn = true,
            doors = listOf(0, 1, 0, 0),
            updatedAt = 1_000L
        ).statusLine(now = 1_200L)
        assertTrue(open, open.contains("도어 열림"))
        assertTrue(open, open.contains("좌깜빡이"))
        assertTrue(open, open.contains("볼륨 --/--"))
    }

    /** A stopped channel says so, and a dead one never decorates the card. */
    @Test
    fun aStaleOrDeadChannelIsSaidOutLoud() {
        val stale = McuLiveState(carBound = true, speed = 48, updatedAt = 1_000L)
            .statusLine(now = 5_000L)
        assertTrue(stale, stale.contains("값 멈춤"))
        assertEquals(emptyList<String>(), McuLiveState(speed = 48).items)
        assertEquals(
            listOf("VOL 28/30", "TURN R", "DOOR"),
            McuLiveState(
                carBound = true,
                volume = 28,
                maxVolume = 30,
                mute = false,
                rightTurn = true,
                doors = listOf(1, 0, 0, 0)
            ).items
        )
        assertEquals(
            listOf("HAZARD"),
            McuLiveState(carBound = true, leftTurn = true, rightTurn = true, hazard = true).items
        )
    }

    // ------------------------------------------------------------------- plans

    /** The unit's two interfaces, with the methods and numbers its DEX carries. */
    private val carInterface = McuAidlInterface(
        name = MCU_CAR_INTERFACE,
        pkg = "com.ts.MainUI",
        methods = listOf(
            McuAidlMethod("GetSpeed", "int", emptyList(), 1),
            McuAidlMethod("GetOilLeftOver", "int", emptyList(), 2),
            McuAidlMethod("GetTotalKilometers", "int", emptyList(), 3),
            McuAidlMethod("GetLeftTurnSignal", "int", emptyList(), 4),
            McuAidlMethod("GetRightTurnSignal", "int", emptyList(), 5),
            McuAidlMethod("GetEmergency", "int", emptyList(), 6),
            McuAidlMethod("GetCarDoorInfo", "int[]", emptyList(), 7),
            // The setters v5.23 listed and never called. They must not reach a plan.
            McuAidlMethod("SetCarInfo", "void", listOf("int"), 14),
            McuAidlMethod("SendCmd", "void", listOf("java.lang.String"), 18),
            // A getter that takes an argument or has no number is not callable either.
            McuAidlMethod("GetWheelSpeed", "int", listOf("int"), 20),
            McuAidlMethod("GetRadar", "int[]", emptyList(), null),
            McuAidlMethod("GetCarName", "java.lang.String", emptyList(), 23)
        ),
        stub = true
    )

    private val functionInterface = McuAidlInterface(
        name = MCU_FUNCTION_INTERFACE,
        pkg = "com.ts.MainUI",
        methods = listOf(
            McuAidlMethod("getCurrentVolume", "int", emptyList(), 21),
            McuAidlMethod("getMaxVolume", "int", emptyList(), 22),
            McuAidlMethod("isVolumeMute", "boolean", emptyList(), 23),
            McuAidlMethod("isBackCar", "int", emptyList(), 24),
            McuAidlMethod("isIllOn", "int", emptyList(), 25),
            McuAidlMethod("setVolume", "void", listOf("int"), 30)
        ),
        stub = true
    )

    /** Every wanted value is resolved to its number, and nothing else is in the plan. */
    @Test
    fun thePlanCarriesEveryWantedValueAndNoSetter() {
        val plans = mcuPlans(listOf(carInterface, functionInterface))
        assertEquals(2, plans.size)
        val car = plans.first { it.interfaceName == MCU_CAR_INTERFACE }
        val function = plans.first { it.interfaceName == MCU_FUNCTION_INTERFACE }

        assertEquals(McuLiveValue.values().count { !it.fromFunction }, car.values.size)
        assertEquals(1, car.transactionOf(McuLiveValue.SPEED))
        assertEquals(7, car.transactionOf(McuLiveValue.CAR_DOOR_INFO))
        assertEquals(21, function.transactionOf(McuLiveValue.CURRENT_VOLUME))
        assertEquals(24, function.transactionOf(McuLiveValue.BACK_CAR))

        val names = car.values.map { it.second.name } + function.values.map { it.second.name }
        assertFalse("a setter reached the plan: $names", names.any { it.startsWith("set") })
        assertFalse("SendCmd reached the plan", names.contains("SendCmd"))
        assertFalse("a parameterised getter reached the plan", names.contains("GetWheelSpeed"))
        assertFalse("a getter without a number reached the plan", names.contains("GetRadar"))
        // Every method in the plan is a getter: this is the contract of the whole client.
        for (name in names) {
            assertTrue(name, name.startsWith("get", ignoreCase = true) ||
                name.startsWith("is", ignoreCase = true))
        }
    }

    /** A method the unit does not declare is reported as missing, not called blind. */
    @Test
    fun aValueTheDexDoesNotCarryIsReportedMissing() {
        val partial = McuAidlInterface(
            name = MCU_CAR_INTERFACE,
            methods = listOf(McuAidlMethod("GetSpeed", "int", emptyList(), 1))
        )
        val plan = mcuPlans(listOf(partial)).single()
        assertEquals(1, plan.values.size)
        assertTrue(plan.missing.contains(McuLiveValue.CAR_DOOR_INFO))
        assertTrue(plan.missing.contains(McuLiveValue.LEFT_TURN_SIGNAL))
        assertEquals(
            emptyList<Any>(),
            // The function service was not in the DEX at all, so it has no plan — the whole
            // interface is missing rather than each of its values.
            mcuPlans(listOf(partial)).filter { it.interfaceName == MCU_FUNCTION_INTERFACE }
        )
    }

    // -------------------------------------------------------------------- poll

    /** A binder that answers the way the unit's own `Stub` would, with the codes the plans carry. */
    private inner class FakeUnitBinder : Binder() {
        val codes = ArrayList<Int>()

        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            codes.add(code)
            if (reply == null) return false
            when (code) {
                SPEED -> {
                    reply.writeNoException()
                    reply.writeInt(48)
                    return true
                }
                OIL -> {
                    reply.writeNoException()
                    reply.writeInt(7_300)
                    return true
                }
                TOTAL -> {
                    reply.writeNoException()
                    reply.writeInt(186_432)
                    return true
                }
                LEFT -> {
                    reply.writeNoException()
                    reply.writeInt(0)
                    return true
                }
                RIGHT -> {
                    reply.writeNoException()
                    reply.writeInt(1)
                    return true
                }
                EMERGENCY -> {
                    reply.writeNoException()
                    reply.writeInt(0)
                    return true
                }
                DOORS -> {
                    reply.writeNoException()
                    reply.writeIntArray(intArrayOf(0, 1, 0, 0))
                    return true
                }
                VOLUME -> {
                    reply.writeNoException()
                    reply.writeInt(28)
                    return true
                }
                MAX_VOLUME -> {
                    reply.writeNoException()
                    reply.writeInt(30)
                    return true
                }
                MUTE -> {
                    reply.writeNoException()
                    reply.writeInt(0)
                    return true
                }
                BACK -> {
                    reply.writeNoException()
                    reply.writeInt(1)
                    return true
                }
                REFUSED -> {
                    reply.writeException(RemoteException("read-only 거부"))
                    return true
                }
            }
            return super.onTransact(code, data, reply, flags)
        }
    }

    /** One poll reads every value, each by its own number, as the type the DEX declared. */
    @Test
    fun onePollReadsEveryValueTheUnitAnswered() {
        val binder = FakeUnitBinder()
        val plans = mcuPlans(listOf(carInterface, functionInterface))
        val answers = HashMap<McuLiveValue, Any?>()
        for (plan in plans) answers.putAll(mcuPoll(binder, plan))

        assertEquals(48, intOf(answers[McuLiveValue.SPEED]))
        assertEquals(7_300, intOf(answers[McuLiveValue.OIL_LEFT_OVER]))
        assertEquals(186_432, intOf(answers[McuLiveValue.TOTAL_KILOMETERS]))
        assertEquals(false, booleanOf(answers[McuLiveValue.LEFT_TURN_SIGNAL]))
        assertEquals(true, booleanOf(answers[McuLiveValue.RIGHT_TURN_SIGNAL]))
        assertEquals(false, booleanOf(answers[McuLiveValue.EMERGENCY]))
        assertEquals(listOf(0, 1, 0, 0), intArrayOf(answers[McuLiveValue.CAR_DOOR_INFO]))
        assertEquals(28, intOf(answers[McuLiveValue.CURRENT_VOLUME]))
        assertEquals(30, intOf(answers[McuLiveValue.MAX_VOLUME]))
        assertEquals(false, booleanOf(answers[McuLiveValue.VOLUME_MUTE]))
        assertEquals(1, intOf(answers[McuLiveValue.BACK_CAR]))

        // The five the function service carries and the seven of the car service, once each.
        assertEquals(12, binder.codes.size)
        assertEquals(binder.codes.size, binder.codes.distinct().size)
    }

    /**
     * v5.25 — one tick asks the fast values and only every eighth one the slow ones.
     *
     * The speed is the value the needle is drawn from, so it is in every tick; the odometer, the
     * tank, the volume ceiling, the door array and the illumination state cannot move between two
     * ticks and are asked once a second instead. Twelve transacts on every 120 ms tick was the load
     * the user's cluster was fighting.
     */
    @Test
    fun aTickAsksEveryFastValueAndTheSlowOnesOnceASecond() {
        val fastTick = McuLiveValue.valuesForTick(1)
        assertTrue(McuLiveValue.SPEED in fastTick && McuLiveValue.BACK_CAR in fastTick)
        assertTrue(McuLiveValue.values().count { it.fast } >= 5)
        assertTrue(McuLiveValue.TOTAL_KILOMETERS !in fastTick)
        assertTrue(McuLiveValue.CAR_DOOR_INFO !in fastTick)
        // Every eighth tick is the slow one, and it asks all twelve.
        val slowTick = McuLiveValue.valuesForTick(McuLiveValue.SLOW_EVERY_TICKS)
        assertTrue(McuLiveValue.TOTAL_KILOMETERS in slowTick)
        assertTrue(McuLiveValue.ILLUMINATION_ON in slowTick)
        assertEquals(McuLiveValue.values().toSet(), slowTick)
        // A poll of a fast tick sends only the fast codes, the slow tick sends the rest too.
        val plan = mcuPlans(
            listOf(
                McuAidlInterface(
                    name = MCU_CAR_INTERFACE,
                    methods = listOf(
                        McuAidlMethod("GetSpeed", "int", emptyList(), 1),
                        McuAidlMethod("GetTotalKilometers", "int", emptyList(), 3)
                    )
                )
            )
        ).single()
        val binder = FakeUnitBinder()
        mcuPoll(binder, plan, fastTick)
        assertEquals(1, binder.codes.size)
        mcuPoll(binder, plan, slowTick)
        assertEquals(3, binder.codes.size)
    }

    /** A refused getter throws, so the poll loop can tell a dead channel from a quiet one. */
    @Test
    fun aRefusedGetterIsNotSwallowed() {
        val plan = mcuPlans(
            listOf(
                McuAidlInterface(
                    name = MCU_FUNCTION_INTERFACE,
                    methods = listOf(McuAidlMethod("getCurrentVolume", "int", emptyList(), REFUSED))
                )
            )
        ).single()
        try {
            mcuPoll(FakeUnitBinder(), plan)
            throw AssertionError("a refused transact must not return a value")
        } catch (error: RemoteException) {
            assertEquals("read-only 거부", error.message)
        }
    }

    // ------------------------------------------------------------------ merged

    /** A poll fills the state; a missed getter keeps the value already on the screen. */
    @Test
    fun aPollFillsTheStateAndAMissedAnswerKeepsTheOldOne() {
        val previous = McuLiveState(carBound = true, speed = 40, volume = 20, updatedAt = 1_000L)
        val merged = previous.merged(
            answers = mapOf(
                McuLiveValue.SPEED to 48,
                McuLiveValue.BACK_CAR to 1,
                McuLiveValue.CAR_DOOR_INFO to intArrayOf(0, 0, 0, 0)
            ),
            carBound = true,
            functionBound = false,
            updatedAt = 2_000L
        )
        assertEquals(48, merged.speed)
        assertEquals(20, merged.volume)          // not read this time: stays as it was
        assertEquals(1, merged.backCar)
        assertEquals(listOf(0, 0, 0, 0), merged.doors)
        assertEquals(2_000L, merged.updatedAt)
        assertFalse(merged.functionBound)
        assertEquals("", merged.note)
        // A state whose only difference is the poll's own clock is not a change to paint.
        assertTrue(merged.sameValuesAs(merged.copy(updatedAt = 9_999L)))
    }

    /** `HudReading` keeps the approved layout: the unit's values ride beside the OBD ones. */
    @Test
    fun theReadingFoldsTheUnitValuesIn() {
        val reading = com.hyteck.bmwf07launcher.ui.HudReading(
            speedKph = 47,
            gear = "D5",
            coolant = 92
        ).withMcu(
            McuLiveState(
                carBound = true,
                functionBound = true,
                speed = 48,
                backCar = 1,
                volume = 28,
                maxVolume = 30,
                mute = false,
                leftTurn = true,
                doors = listOf(0, 0, 0, 1),
                updatedAt = 1_000L
            )
        )
        assertEquals(48, reading.speedKph)
        assertEquals("R", reading.gear)
        assertEquals("VOL 28/30", reading.volumeText)
        assertEquals(true, reading.doorOpen)
        assertTrue(reading.mcuLive)
        assertTrue(reading.hasObdData)
    }
}
