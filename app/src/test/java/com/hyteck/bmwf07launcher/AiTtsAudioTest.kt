package com.hyteck.bmwf07launcher

import com.hyteck.bmwf07launcher.ai.AiGeminiTts
import com.hyteck.bmwf07launcher.ai.AiTtsAudio
import com.hyteck.bmwf07launcher.ai.AiWav
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * v5.33 (2026-12-10) — the two shapes Gemini's speech models return, and the request that asks for
 * them, checked without a network.
 *
 * The live answers on 2026-12-10 were a 24 kHz mono 16-bit `audio/wav` (3.8-flash-tts) and raw
 * `audio/L16;codec=pcm;rate=24000` (2.5-flash-preview-tts). Both are built here and read back, so a
 * generation that changes its container fails in this test rather than as silence in the car.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AiTtsAudioTest {

    private fun pcm(count: Int): ByteArray = ByteArray(count) { (it % 251).toByte() }

    @Test
    fun `a 24k wav is read at its own rate and its payload is what plays`() {
        val payload = pcm(480 * 2) // 20 ms at 24 kHz, mono, 16 bit
        val wav = AiWav.wrap(payload, 24_000)
        val parsed = AiTtsAudio.parse("audio/wav", wav)!!
        assertEquals(24_000, parsed.sampleRate)
        assertEquals(1, parsed.channels)
        assertEquals(16, parsed.bits)
        assertTrue(parsed.bytes.contentEquals(payload))
        assertEquals(20, parsed.durationMs())
    }

    @Test
    fun `a 16k wav is not played at the wrong speed`() {
        val payload = pcm(1_600 * 2)
        val parsed = AiTtsAudio.parse("audio/wav", AiWav.wrap(payload, 16_000))!!
        assertEquals(16_000, parsed.sampleRate)
        assertEquals(100, parsed.durationMs())
    }

    @Test
    fun `raw L16 takes its rate from the mime type`() {
        val payload = pcm(2_400 * 2)
        val parsed = AiTtsAudio.parse("audio/L16;codec=pcm;rate=24000", payload)!!
        assertEquals(24_000, parsed.sampleRate)
        assertEquals(1, parsed.channels)
        assertEquals(100, parsed.durationMs())
        assertTrue(parsed.bytes.contentEquals(payload))

        val slower = AiTtsAudio.parse("audio/L16; rate=16000; channels=1", payload)!!
        assertEquals(16_000, slower.sampleRate)
        assertEquals(150, slower.durationMs())
    }

    @Test
    fun `a header-less answer with no rate named falls back to 24k`() {
        val parsed = AiTtsAudio.parse("audio/pcm", pcm(48_000))!!
        assertEquals(24_000, parsed.sampleRate)
        assertEquals(1_000, parsed.durationMs())
    }

    @Test
    fun `a broken wav is refused instead of played as noise`() {
        assertNull(AiTtsAudio.parse("audio/wav", ByteArray(0)))
        // A WAV header that declares no samples at all, and a RIFF shell with no chunks.
        assertNull(AiTtsAudio.parse("audio/wav", AiWav.header(0, 24_000)))
        assertNull(
            AiTtsAudio.parse(
                "audio/wav",
                "RIFF\u0000\u0000\u0000\u0000WAVE".toByteArray(Charsets.US_ASCII)
            )
        )
    }

    @Test
    fun `the request asks for audio in the Korean voice`() {
        val body = JSONObject(AiGeminiTts("test-key").buildRequest("냉각수는 92도야."))
        val config = body.getJSONObject("generationConfig")
        assertEquals("AUDIO", config.getJSONArray("responseModalities").getString(0))
        assertEquals(
            AiGeminiTts.VOICE,
            config.getJSONObject("speechConfig")
                .getJSONObject("voiceConfig")
                .getJSONObject("prebuiltVoiceConfig")
                .getString("voiceName")
        )
        val part = body.getJSONArray("contents")
            .getJSONObject(0)
            .getJSONArray("parts")
            .getJSONObject(0)
        assertEquals("냉각수는 92도야.", part.getString("text"))
    }

    @Test
    fun `no key means no request at all`() {
        assertNull(AiGeminiTts("").synthesize("안녕"))
        assertNull(AiGeminiTts("   ").synthesize("안녕"))
    }

    /**
     * v5.38 (2026-12-10) — a busy model hands over to the next one instead of dropping to the
     * unit's engine.
     *
     * The free tier answers `429` on `gemini-3.8-flash-tts` after ten requests in a day, and the
     * driver heard Gemini for a few sentences and then the unit's own voice for the rest of the drive
     * (*"목소리가 바뀌고 섞인다"*). `404` (no such model in the project), `429` (quota) and the `5xx`
     * family are all "ask the next model"; a bad voice name or a key the project does not know stops
     * at once so the driver's wait is not spent twice.
     */
    @Test
    fun `a busy model hands over and a broken request does not`() {
        for (code in listOf(404, 429, 500, 502, 503, 504)) {
            assertTrue("HTTP $code should hand over", AiGeminiTts.handOverOn(code))
        }
        for (code in listOf(400, 401, 403, 408, 200)) {
            assertFalse("HTTP $code should not hand over", AiGeminiTts.handOverOn(code))
        }
        // The first model is the one asked by default, and the lite one is its hand-over.
        assertEquals("gemini-3.8-flash-tts", AiGeminiTts.MODELS.first())
        assertTrue(AiGeminiTts.MODELS.size >= 2)
    }

    /**
     * v5.38 — the unit engine's fallback tuning is fixed, so the fallback voice does not change
     * between sentences: a touch above neutral pitch, the engine's own rate.
     */
    @Test
    fun `the fallback voice keeps one pitch and one rate`() {
        assertEquals(1.05f, com.hyteck.bmwf07launcher.ai.AiSpeaker.FALLBACK_PITCH, 0.0001f)
        assertEquals(1.0f, com.hyteck.bmwf07launcher.ai.AiSpeaker.FALLBACK_RATE, 0.0001f)
    }
}
