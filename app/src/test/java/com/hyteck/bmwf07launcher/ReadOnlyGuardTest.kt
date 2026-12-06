package com.hyteck.bmwf07launcher

import com.hyteck.bmwf07launcher.obd.Elm327
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** v5.18: the adapter session only lets reads and `AT` setup through. */
class ReadOnlyGuardTest {
    @Test fun allowsSetupAndReads() {
        for (ok in listOf("ATZ", "atsh 7E1", "ATCRA 7E9", "010C", "015C", "03", "09 02", "22403B", "12 22 58 06", "0322403B"))
            assertTrue(ok, Elm327.isReadOnlyRequest(ok))
    }

    @Test fun refusesWritesAndControl() {
        for (bad in listOf("2E403B01", "3101F000", "2F1234", "04", "1003", "27 01", "1101", "14FFFFFF", "3E00"))
            assertFalse(bad, Elm327.isReadOnlyRequest(bad))
    }
}
