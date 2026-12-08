package com.hyteck.bmwf07launcher

import com.hyteck.bmwf07launcher.ai.AiCarState
import com.hyteck.bmwf07launcher.ai.AiPrompt
import com.hyteck.bmwf07launcher.ai.AiVad
import com.hyteck.bmwf07launcher.ai.AiWav
import com.hyteck.bmwf07launcher.ai.Gemini
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Base64

/**
 * v5.29 (2026-12-08) — the pieces of the AI that can be proved without a car: the recording's WAV,
 * the stop rule, the request Google receives, and what its answers are parsed into.
 *
 * The request shape here is the one the **live API** accepted while this build was made (checked
 * with the driver's own key on 2026-12-08): `inlineData` with `mimeType: audio/wav`, a
 * `systemInstruction`, and no `thinkingConfig` (that field answers `400` on the flash-lite models).
 * A test that pins the shape is what catches a "cleanup" that quietly breaks the one call the car
 * makes.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AiAudioTest {

    // ------------------------------------------------------------------ WAV

    @Test
    fun theWavHeaderIsTheCanonicalOne() {
        val header = AiWav.header(dataSize = 32_000)
        assertEquals(44, header.size)
        assertEquals("RIFF", String(header, 0, 4, Charsets.US_ASCII))
        assertEquals("WAVE", String(header, 8, 4, Charsets.US_ASCII))
        assertEquals("fmt ", String(header, 12, 4, Charsets.US_ASCII))
        assertEquals("data", String(header, 36, 4, Charsets.US_ASCII))
        assertEquals(36 + 32_000, le32(header, 4))
        assertEquals(1, le16(header, 20))          // PCM
        assertEquals(1, le16(header, 22))          // mono
        assertEquals(16_000, le32(header, 24))     // 16 kHz
        assertEquals(32_000, le32(header, 28))     // byte rate
        assertEquals(2, le16(header, 32))          // block align
        assertEquals(16, le16(header, 34))         // bits
    }

    @Test
    fun pcmIsWrittenLittleEndianAndTheDurationFollowsTheBytes() {
        val samples = shortArrayOf(1, -2, 258)
        val out = ByteArray(6)
        val written = AiWav.toPcm16le(samples, 3, out, 0)
        assertEquals(6, written)
        assertEquals(1, out[0].toInt())
        assertEquals(0, out[1].toInt())
        assertEquals(0xFE.toByte(), out[2])
        assertEquals(0xFF.toByte(), out[3])
        assertEquals(0x02.toByte(), out[4])
        assertEquals(0x01.toByte(), out[5])
        assertEquals(1_000, AiWav.durationMs(32_000))
    }

    @Test
    fun rmsIsZeroForSilenceAndGrowsWithLevel() {
        assertEquals(0.0, AiWav.rms(ShortArray(320), 320), 0.001)
        val loud = ShortArray(320) { 1_000 }
        assertEquals(1_000.0, AiWav.rms(loud, 320), 0.001)
    }

    // ------------------------------------------------------------------ VAD

    @Test
    fun aSilentCabinStopsAtTheCeilingWithoutClaimingSpeech() {
        val vad = AiVad()
        var steps = 0
        var last: AiVad.Step
        do {
            last = vad.feed(80.0)
            steps++
        } while (last.listen && steps < 400)
        assertFalse(last.listen)
        assertFalse(last.speechHeard)
        assertEquals("최대 5초", last.stopReason)
        assertEquals(5_000, steps * 20)
    }

    @Test
    fun theRecordingEndsAfterOnePointTwoSecondsOfSilence() {
        val vad = AiVad()
        // 300 ms of cabin floor, 500 ms of speech, then quiet.
        var step = AiVad.Step(true, false)
        repeat(15) { step = vad.feed(90.0) }
        repeat(25) { step = vad.feed(2_800.0) }
        assertTrue("speech was heard", step.speechHeard)
        var silentFrames = 0
        while (step.listen && silentFrames < 200) {
            step = vad.feed(90.0)
            silentFrames++
        }
        assertFalse(step.listen)
        assertEquals("1.2 s of silence ends it", 60, silentFrames)
        assertEquals("무음 1.2초", step.stopReason)
    }

    @Test
    fun oneClickIsNotTheDriverAndANoisyCabinRaisesTheBar() {
        val vad = AiVad()
        // A loud fan (floor 700) for the first 300 ms.
        repeat(15) { vad.feed(700.0) }
        // A single frame at 1,500 — below max(500, 700 × 2.4 = 1,680): not speech.
        var step = vad.feed(1_500.0)
        assertFalse(step.speechHeard)
        // A voice at 2,400 clears the raised bar.
        step = vad.feed(2_400.0)
        repeat(1) { step = vad.feed(2_400.0) }
        assertTrue(step.speechHeard)
    }

    // -------------------------------------------------------------- AiCarState

    @Test
    fun theTelemetryJsonCarriesOnlyWhatWasRead() {
        val json = AiCarState(coolant = 92, battery = 14.2, gear = "S5").toJson()
        assertTrue(json.contains("\"coolant\":92"))
        assertTrue(json.contains("\"battery\":14.1") || json.contains("\"battery\":14.2"))
        assertTrue(json.contains("\"gear\":\"S5\""))
        assertFalse("an unread value is absent, never zero", json.contains("\"atf\""))
        assertFalse(json.contains("\"dpf\""))
        assertFalse(json.contains("\"regen\""))
    }

    @Test
    fun anEmptyCarSaysSoAndThePromptNamesWhatIsMissing() {
        val empty = AiCarState()
        assertEquals("{}", empty.toJson())
        assertFalse(empty.hasAny)
        val prompt = AiPrompt.systemPrompt(empty)
        assertTrue(prompt.contains("{}"))
        assertTrue(prompt.contains("읽지 못한 항목"))
        assertTrue(prompt.contains("냉각수"))
        assertEquals(11, AiPrompt.missingFields(empty).size)
        assertTrue(AiPrompt.missingFields(AiCarState(coolant = 90)).none { it == "냉각수" })
    }

    @Test
    fun thePromptIsKoreanBanmalWithTheUnitTable() {
        val prompt = AiPrompt.systemPrompt(AiCarState(coolant = 92, dpfGrams = 54))
        assertTrue(prompt.contains("반말"))
        assertTrue(prompt.contains("°C"))
        assertTrue(prompt.contains("km/h"))
        assertTrue(prompt.contains("못 읽었어"))
        assertTrue(prompt.contains("위험한 행동을 권하지 마"))
    }

    // ------------------------------------------------------------------ Gemini

    @Test
    fun theRequestSendsTheAudioInlineUnderTheModelsNameWithTheKeyHeader() {
        val gemini = Gemini("test-key")
        val wav = AiWav.wrap(ByteArray(400) { 1 }, AiWav.SAMPLE_RATE)
        val body = JSONObject(gemini.buildRequest(wav, "SYSTEM", "USER", Gemini.MODELS.first()))

        val parts = body.getJSONArray("contents").getJSONObject(0).getJSONArray("parts")
        assertEquals("USER", parts.getJSONObject(0).getString("text"))
        val inline = parts.getJSONObject(1).getJSONObject("inlineData")
        assertEquals("audio/wav", inline.getString("mimeType"))
        assertEquals(
            Base64.getEncoder().encodeToString(wav),
            inline.getString("data")
        )
        assertEquals(
            "SYSTEM",
            body.getJSONObject("systemInstruction").getJSONArray("parts").getJSONObject(0).getString("text")
        )
        val config = body.getJSONObject("generationConfig")
        assertEquals(0.4, config.getDouble("temperature"), 0.0001)
        assertFalse("thinkingConfig answers 400 on these models", config.has("thinkingConfig"))
        assertTrue(Gemini.endpoint(Gemini.MODELS.first()).endsWith(":generateContent"))
        assertTrue(Gemini.endpoint(Gemini.MODELS.first()).contains("generativelanguage.googleapis.com"))
        assertFalse("the key never goes in the URL", Gemini.endpoint(Gemini.MODELS.first()).contains("test-key"))
    }

    @Test
    fun theAnswerIsThePartsJoinedAndAThoughtPartIsNotSpoken() {
        val body = """
            {"candidates":[{"content":{"parts":[
              {"text":"생각중","thought":true},
              {"text":"냉각수는 92도야."},
              {"text":"천천히 가."}
            ]},"finishReason":"STOP"}]}
        """.trimIndent()
        val answer = Gemini.parseAnswer(body)
        assertTrue(answer is Gemini.Answer.Text)
        assertEquals("냉각수는 92도야. 천천히 가.", (answer as Gemini.Answer.Text).text)
    }

    @Test
    fun markupIsStrippedBeforeItIsSpoken() {
        assertEquals("냉각수는 92도야", Gemini.clean("**냉각수는 92도야**"))
        assertEquals("a b", Gemini.clean("a\n\n  b"))
    }

    @Test
    fun anEmptyCandidateIsAFailureTheDriverHears() {
        val empty = Gemini.parseAnswer("""{"candidates":[{"content":{}}]}""")
        assertTrue(empty is Gemini.Answer.Failure)
        assertEquals(Gemini.Answer.Kind.EMPTY, (empty as Gemini.Answer.Failure).kind)
        assertEquals(
            "대답을 못 받았어. 다시 한 번 말해 줘.",
            empty.speech()
        )
    }

    @Test
    fun aBlockedPromptIsRefusedAndNotReadAloud() {
        val blocked = Gemini.parseAnswer("""{"promptFeedback":{"blockReason":"SAFETY"},"candidates":[]}""")
        assertTrue(blocked is Gemini.Answer.Failure)
        assertEquals(Gemini.Answer.Kind.REFUSED, (blocked as Gemini.Answer.Failure).kind)
    }

    @Test
    fun everyHttpFailureMapsToASentence() {
        assertEquals(Gemini.Answer.Kind.AUTH, Gemini.parseFailure(403, "{}").kind)
        assertEquals(Gemini.Answer.Kind.AUTH, Gemini.parseFailure(401, "{}").kind)
        assertEquals(Gemini.Answer.Kind.QUOTA, Gemini.parseFailure(429, "{}").kind)
        assertEquals(Gemini.Answer.Kind.MODEL_GONE, Gemini.parseFailure(404, "{}").kind)
        assertEquals(Gemini.Answer.Kind.BAD_REQUEST, Gemini.parseFailure(400, "{}").kind)
        assertEquals(Gemini.Answer.Kind.SERVER, Gemini.parseFailure(503, "{}").kind)
        for (kind in Gemini.Answer.Kind.values()) {
            val sentence = Gemini.Answer.Failure(kind).speech()
            assertTrue("$kind has a sentence", sentence.isNotBlank())
            assertTrue("$kind speaks Korean", sentence.any { it in '가'..'힣' })
        }
    }

    @Test
    fun theModelListPutsTheCarModelFirstAndNeverNamesTheRetiredOne() {
        assertEquals("gemini-3.5-flash-lite", Gemini.MODELS.first())
        assertFalse("gemini-2.5-flash is closed to new keys (404)", Gemini.MODELS.contains("gemini-2.5-flash"))
        assertTrue(Gemini.MODELS.size >= 2)
    }

    private fun le16(bytes: ByteArray, at: Int): Int =
        (bytes[at].toInt() and 0xFF) or ((bytes[at + 1].toInt() and 0xFF) shl 8)

    private fun le32(bytes: ByteArray, at: Int): Int =
        (bytes[at].toInt() and 0xFF) or
            ((bytes[at + 1].toInt() and 0xFF) shl 8) or
            ((bytes[at + 2].toInt() and 0xFF) shl 16) or
            ((bytes[at + 3].toInt() and 0xFF) shl 24)
}
