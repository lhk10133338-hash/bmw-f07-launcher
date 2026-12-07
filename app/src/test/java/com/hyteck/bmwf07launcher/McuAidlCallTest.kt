package com.hyteck.bmwf07launcher

import android.os.Binder
import android.os.Parcel
import com.hyteck.bmwf07launcher.mcu.McuAidl
import com.hyteck.bmwf07launcher.mcu.McuAidlMethod
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * v5.22 (2026-12-07) — the one binder call path, driven against a local binder.
 *
 * `McuAidl.callGetters` speaks to the unit without the vendor's class on this app's classpath: an
 * interface token, the transaction number, then the reply. That protocol is checked here against a
 * `Binder` that answers like the generated `Stub` — same `writeNoException`, same `writeInt` /
 * `writeString`, same exception reply — because a wrong token or a value read as the wrong type
 * would fail on the car and nowhere else.
 *
 * The safety half is here too: a setter passed in by mistake is not transacted at all, and a method
 * that never answers is written down as `무응답` instead of holding the press.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class McuAidlCallTest {

    private val descriptor = "com.ts.tsspeechlib.car.ITsSpeechCar"

    /** The transaction numbers the fixture's `$Stub` would carry. */
    private companion object {
        const val SPEED = 1
        const val GEAR_NAME = 2
        const val CAR_ON = 3
        const val ATF_TEMP = 4
        const val REFUSED = 5
        const val SILENT = 6
        const val SETTER = 9
    }

    /** A binder that answers the way the unit's own `ITsSpeechCar.Stub` would. */
    private inner class FakeCarBinder : Binder() {
        /** Every code that reached `onTransact`, and the token as it arrived. */
        val codes = ArrayList<Int>()
        var token: String? = null

        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            codes.add(code)
            if (reply == null) return false
            when (code) {
                SPEED -> {
                    reply.writeNoException()
                    reply.writeInt(118)
                    return true
                }
                GEAR_NAME -> {
                    reply.writeNoException()
                    reply.writeString("D5")
                    return true
                }
                CAR_ON -> {
                    reply.writeNoException()
                    reply.writeInt(1)
                    return true
                }
                ATF_TEMP -> {
                    reply.writeNoException()
                    reply.writeInt(81)
                    return true
                }
                REFUSED -> {
                    reply.writeException(android.os.RemoteException("read-only거부"))
                    return true
                }
                SILENT -> {
                    Thread.sleep(3_000)
                    return true
                }
                INTERFACE_TRANSACTION -> {
                    reply.writeString(descriptor)
                    return true
                }
                else -> return super.onTransact(code, data, reply, flags)
            }
        }
    }

    private fun method(name: String, ret: String, code: Int?, vararg params: String) =
        McuAidlMethod(name, ret, params.toList(), code)

    @Test
    fun theGettersAnswerAndTheReplyIsReadAsItsOwnType() {
        val binder = FakeCarBinder()
        val calls = McuAidl.callGetters(
            binder,
            descriptor,
            listOf(
                method("getCarSpeed", "int", SPEED),
                method("getGearName", "java.lang.String", GEAR_NAME),
                method("isCarOn", "boolean", CAR_ON),
                method("getAtfTemp", "int", ATF_TEMP)
            )
        )
        assertEquals(4, calls.size)
        assertTrue(calls.all { it.ok })
        assertEquals("getCarSpeed():int", calls[0].method)
        assertEquals("118", calls[0].value)
        assertEquals("\"D5\"", calls[1].value)
        assertEquals("true", calls[2].value)
        assertEquals("81", calls[3].value)
        assertEquals(listOf(SPEED, GEAR_NAME, CAR_ON, ATF_TEMP), binder.codes)
    }

    @Test
    fun aSetterHandedInByMistakeIsNeverTransacted() {
        val binder = FakeCarBinder()
        val calls = McuAidl.callGetters(
            binder,
            descriptor,
            listOf(
                method("setCarInfo", "void", SETTER, "int"),
                method("openDoor", "void", SETTER),
                method("getCmdState", "int", SETTER),
                method("getCarSpeed", "int", SPEED)
            )
        )
        assertEquals("only the one getter was called", listOf(SPEED), binder.codes)
        assertEquals(1, calls.size)
        assertEquals("getCarSpeed():int", calls[0].method)
    }

    @Test
    fun aRefusalIsOneLineNotACrash() {
        val binder = FakeCarBinder()
        val calls = McuAidl.callGetters(binder, descriptor, listOf(method("getRefused", "int", REFUSED)))
        assertEquals(1, calls.size)
        assertFalse(calls[0].ok)
        assertTrue(
            "the service's own message is the answer: ${calls[0].note}",
            calls[0].note?.contains("read-only거부") == true
        )
        assertEquals("getRefused():int(실패: ${calls[0].note})", calls[0].display)
    }

    @Test
    fun aMethodThatNeverAnswersCostsOneLineAndStopsTheWalk() {
        val binder = FakeCarBinder()
        val began = System.currentTimeMillis()
        val calls = McuAidl.callGetters(
            binder,
            descriptor,
            listOf(
                method("getSilent", "int", SILENT),
                method("getCarSpeed", "int", SPEED)
            ),
            perCallMs = 300L
        )
        val elapsed = System.currentTimeMillis() - began
        assertTrue("the press must not wait for the unit: ${elapsed}ms", elapsed < 2_500)
        assertEquals("the rest is not queued behind a stuck call", 1, calls.size)
        assertFalse(calls[0].ok)
        assertEquals("getSilent():int(실패: 300ms 무응답)", calls[0].display)
        assertEquals(listOf(SILENT), binder.codes)
    }

    @Test
    fun aMethodWithoutATransactionNumberIsNotCalled() {
        val binder = FakeCarBinder()
        val calls = McuAidl.callGetters(
            binder,
            descriptor,
            listOf(
                method("getCarSpeed", "int", null),
                method("getGearName", "java.lang.String", GEAR_NAME)
            )
        )
        assertEquals(listOf(GEAR_NAME), binder.codes)
        assertEquals(1, calls.size)
    }

    @Test
    fun theBudgetBoundsHowManyCallsOnePressMakes() {
        val binder = FakeCarBinder()
        val many = (0 until 30).map { method("getSpeed$it", "int", SPEED) }
        val calls = McuAidl.callGetters(binder, descriptor, many, budget = 5)
        assertEquals(5, calls.size)
        assertEquals(5, binder.codes.size)
    }
}
