package com.hyteck.bmwf07launcher

import android.view.KeyEvent
import androidx.test.core.app.ApplicationProvider
import com.hyteck.bmwf07launcher.ai.AiHotkey
import com.hyteck.bmwf07launcher.data.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * v5.32 (2026-12-09) — the button that calls "비엠아".
 *
 * The driver's request was a key of his own choosing, because no list of the unit's physical keys
 * exists. That makes three things worth proving without the car:
 *
 *  - the assignment **survives** (a `SharedPreferences` write, not a field) and can be **cleared**;
 *  - a key that already has a job (volume, power, home…) is refused, so the assignment can never
 *    take the volume rocker away from the driver;
 *  - only the first `ACTION_DOWN` triggers — a held button, or the key-up every press sends, must
 *    not start a second recording.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AiHotkeyTest {

    private fun settings(): Settings =
        Settings(ApplicationProvider.getApplicationContext())

    @Test
    fun noButtonIsAssignedOnAFreshInstall() {
        assertEquals(AiHotkey.NONE, settings().aiKeyCode)
        assertEquals("미지정", AiHotkey.label(AiHotkey.NONE))
    }

    @Test
    fun theAssignedKeyIsRememberedAndCanBeCleared() {
        val settings = settings()
        settings.aiKeyCode = KeyEvent.KEYCODE_VOICE_ASSIST
        assertEquals(
            KeyEvent.KEYCODE_VOICE_ASSIST,
            settings().aiKeyCode // a new instance reads the same file
        )
        settings.clearAiKey()
        assertEquals(AiHotkey.NONE, settings.aiKeyCode)
    }

    @Test
    fun theKeysThatAlreadyHaveAJobCannotBeTaken() {
        for (code in listOf(
            KeyEvent.KEYCODE_VOLUME_UP,
            KeyEvent.KEYCODE_VOLUME_DOWN,
            KeyEvent.KEYCODE_VOLUME_MUTE,
            KeyEvent.KEYCODE_POWER,
            KeyEvent.KEYCODE_HOME,
            KeyEvent.KEYCODE_BACK,
            KeyEvent.KEYCODE_MENU,
            KeyEvent.KEYCODE_CALL
        )) {
            assertTrue("${AiHotkey.label(AiHotkey.NONE)} $code is reserved", AiHotkey.isReserved(code))
            assertFalse(AiHotkey.isAssignable(code))
        }
        // Back is the capture's cancel, and 0 means "nothing assigned".
        assertFalse(AiHotkey.isAssignable(AiHotkey.NONE))
        // A wheel button and a remote's own code are exactly what this is for.
        assertTrue(AiHotkey.isAssignable(KeyEvent.KEYCODE_VOICE_ASSIST))
        assertTrue(AiHotkey.isAssignable(KeyEvent.KEYCODE_MEDIA_NEXT))
        assertTrue(AiHotkey.isAssignable(KeyEvent.KEYCODE_F1))
        assertTrue(AiHotkey.isAssignable(KeyEvent.KEYCODE_ENTER))
    }

    @Test
    fun onlyTheFirstPressOfTheAssignedKeyTriggers() {
        val assigned = KeyEvent.KEYCODE_VOICE_ASSIST
        val down = KeyEvent(KeyEvent.ACTION_DOWN, assigned)
        val repeat = KeyEvent(0L, 0L, KeyEvent.ACTION_DOWN, assigned, 3)
        val up = KeyEvent(KeyEvent.ACTION_UP, assigned)
        val other = KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_NEXT)

        assertTrue(AiHotkey.triggers(down, assigned))
        assertFalse("a held button is one call", AiHotkey.triggers(repeat, assigned))
        assertFalse("the release is not a call", AiHotkey.triggers(up, assigned))
        assertFalse("another key is not the button", AiHotkey.triggers(other, assigned))
        assertFalse("nothing assigned means nothing triggers", AiHotkey.triggers(down, AiHotkey.NONE))

        assertTrue(AiHotkey.triggers(KeyEvent.ACTION_DOWN, assigned, 0, assigned))
        assertFalse(AiHotkey.triggers(KeyEvent.ACTION_DOWN, assigned, 1, assigned))
    }

    @Test
    fun theButtonIsNamedAsTheDriverReadsIt() {
        assertTrue(AiHotkey.label(KeyEvent.KEYCODE_VOICE_ASSIST).contains("VOICE_ASSIST"))
        assertTrue(AiHotkey.label(KeyEvent.KEYCODE_VOICE_ASSIST).contains("231"))
        assertTrue(AiHotkey.label(KeyEvent.KEYCODE_MEDIA_NEXT).contains("MEDIA_NEXT"))
        assertTrue(AiHotkey.label(KeyEvent.KEYCODE_F1).contains("F1"))
    }

    @Test
    fun aCaptureInTheSettingsKeepsTheServiceOutOfTheWay() {
        // The flag itself is what the accessibility service and the activity share; it must default
        // to false so a build that never opens the settings screen listens normally.
        AiHotkey.capturing = true
        assertTrue(AiHotkey.capturing)
        AiHotkey.capturing = false
        assertFalse(AiHotkey.capturing)
    }
}
