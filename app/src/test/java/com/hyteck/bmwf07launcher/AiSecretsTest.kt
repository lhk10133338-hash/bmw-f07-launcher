package com.hyteck.bmwf07launcher

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.hyteck.bmwf07launcher.ai.AiKey
import com.hyteck.bmwf07launcher.ai.AiSecrets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * v5.29 (2026-12-08) — the key: stored, read back, cleared, and never shown whole.
 *
 * The driver's key arrived in the middle of this build, so the rules around it are the point of the
 * test as much as the code: a saved key survives a restart (the preference round trip below), the
 * mask is the only form that could end up in a screenshot, and clearing it returns the app to the
 * built-in default instead of leaving it with nothing.
 *
 * Robolectric has no AndroidKeyStore provider, so this also proves the fallback path works: the
 * store is used when it is there, and an app-private preference carries the same key when it is not
 * — the failure mode is "a line in the log", never "the assistant stopped answering".
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AiSecretsTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun aSavedKeyComesBackAndAnEmptyOneClearsIt() {
        AiSecrets.save(context, "  key-1234567890abcdef  ")
        assertEquals("key-1234567890abcdef", AiSecrets.load(context))
        assertTrue(AiSecrets.has(context))

        AiSecrets.save(context, "   ")
        assertNull(AiSecrets.load(context))
        assertFalse(AiSecrets.has(context))
    }

    @Test
    fun theMaskKeepsTheLastFourCharactersAndNothingElse() {
        // A made-up key of the same shape as a real one: 53 characters, mixed case and symbols.
        val sample = "AIzaSyFAKE-only-for-the-mask-test-0123456789abcd"
        val masked = AiSecrets.mask(sample)
        assertTrue(masked.contains("…abcd"))
        assertFalse("the body of the key is not in the mask", masked.contains("FAKE-only-for-the-mask"))
        assertFalse(masked.contains(sample))
        assertEquals("키 없음", AiSecrets.mask(null))
        assertEquals("키 없음", AiSecrets.mask("  "))
    }

    @Test
    fun clearingTheTypedKeyLeavesTheBuiltInDefaultInForce() {
        AiSecrets.clear(context)
        // Whatever the build baked in (a key in this workspace, nothing on CI), the effective key
        // is exactly the built-in one, and the status never prints it.
        assertEquals(AiKey.builtIn().takeIf { it.isNotBlank() }, AiKey.effective(context))
        val status = AiKey.status(context)
        val built = AiKey.builtIn()
        if (built.isNotBlank()) {
            assertTrue(status.contains("기본 키"))
            assertFalse(status.contains(built))
        } else {
            assertTrue(status.contains("키 없음"))
        }
    }

    @Test
    fun aTypedKeyWinsOverTheBuiltInOneWithoutAppearingInTheStatus() {
        AiSecrets.save(context, "typed-key-000000000000wxyz")
        assertEquals("typed-key-000000000000wxyz", AiKey.effective(context))
        assertEquals("설정 키", AiKey.source(context))
        val status = AiKey.status(context)
        assertTrue(status.contains("…wxyz"))
        assertFalse(status.contains("typed-key-000000000000wxyz"))
        AiSecrets.clear(context)
    }
}
