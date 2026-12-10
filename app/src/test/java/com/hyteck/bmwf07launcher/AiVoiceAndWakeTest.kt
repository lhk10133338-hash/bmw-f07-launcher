package com.hyteck.bmwf07launcher

import com.hyteck.bmwf07launcher.ai.AiCarState
import com.hyteck.bmwf07launcher.ai.AiPrompt
import com.hyteck.bmwf07launcher.ai.AiVoice
import com.hyteck.bmwf07launcher.ai.AiWakeWord
import com.hyteck.bmwf07launcher.ai.Gemini
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * v5.34 (2026-12-10) — the three car reports this build answers, as tests.
 *
 *  1. *"AI가 자꾸 나를 BMR라고 불러"* / *"사용자를 지칭하지 말고 그냥 말만"* — the prompt rule and the
 *     [Gemini.clean] filter, checked with the exact strings the model produced.
 *  2. *"차량 정보 물으면 구글 쪽에 문제가 있는 것 같아"* — the room the JSON line needs, and the rule
 *     that keeps the model from listing all eleven sensors.
 *  3. *"목소리가 너무 저 톤"* / *"호출어 '비엠아'를 넣어줘"* — [AiVoice]'s four names and
 *     [AiWakeWord]'s spellings, including the driver's own mis-transcription (`BMR`).
 *
 * Nothing here needs a car, a microphone or Google: the prompt is a pure function, the cleaner is a
 * regular expression, and the wake table is strings. `org.json` comes from Robolectric, which is why
 * the class runs on its runner like [AiControlTest] does.
 *
 * v5.35 adds the two switches ([com.hyteck.bmwf07launcher.data.Settings.aiEnabled] on by default,
 * the call word off), the short forms that are no longer a call, and rule 10 that forbids an action
 * guessed from noise.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AiVoiceAndWakeTest {

    // ------------------------------------------------------------------ the address

    @Test
    fun `a sentence that opens by addressing the driver loses the address`() {
        // The car's own answer, as reported: the TTS said "BMR".
        assertEquals("냉각수는 92도야. 정상이야.", Gemini.clean("비엠아, 냉각수는 92도야. 정상이야."))
        assertEquals("냉각수는 92도야.", Gemini.clean("BMR, 냉각수는 92도야."))
        assertEquals("냉각수는 92도야.", Gemini.clean("bmr! 냉각수는 92도야."))
        assertEquals("냉각수는 92도야.", Gemini.clean("비엠알, 냉각수는 92도야."))
        // v5.34's second instruction: no honorific, no '운전자', no '너'.
        assertEquals("냉각수는 92도야.", Gemini.clean("운전자, 냉각수는 92도야."))
        assertEquals("냉각수는 92도야.", Gemini.clean("사장님, 냉각수는 92도야."))
        assertEquals("냉각수는 92도야.", Gemini.clean("너, 냉각수는 92도야."))
        // The doubled habit is one sentence, not two.
        assertEquals("냉각수는 92도야.", Gemini.clean("비엠아, BMR, 냉각수는 92도야."))
    }

    @Test
    fun `a sentence about something else keeps its subject and its middle`() {
        // No comma after the subject: this is a real sentence, not an address.
        assertEquals("운전자는 안전벨트를 매야 해.", Gemini.clean("운전자는 안전벨트를 매야 해."))
        assertEquals("너는 조심해야 해.", Gemini.clean("너는 조심해야 해."))
        // The name in the middle of a sentence is content, not an address.
        assertEquals(
            "내 이름은 비엠아가 아니야.",
            Gemini.clean("내 이름은 비엠아가 아니야.")
        )
        assertEquals("냉각수는 92도야.", Gemini.clean("**냉각수는 92도야.**"))
    }

    @Test
    fun `the prompt tells the model not to address the driver at all`() {
        val prompt = AiPrompt.systemPrompt(AiCarState(coolant = 92))
        assertTrue("the call word is explained as the driver's", prompt.contains("호출어일 뿐"))
        for (address in listOf("'비엠아'", "'BMR'", "'운전자'", "'사장님'", "'너'")) {
            assertTrue("the prompt names $address as forbidden", prompt.contains(address))
        }
        assertTrue("no address at all, just the answer", prompt.contains("호칭 없이"))
        // Rule 9: a car question gets the numbers, not the table.
        assertTrue(prompt.contains("센서를 전부 나열하지 마"))
        assertTrue(prompt.contains("핵심 값 1~2개"))
    }

    // -------------------------------------------------------------- the budget (503)

    @Test
    fun `the answer has room for the json around it`() {
        val gemini = Gemini("test-key")
        val body = JSONObject(gemini.buildTextRequest("SYSTEM", "차 상태 어때"))
        assertEquals(500, body.getJSONObject("generationConfig").getInt("maxOutputTokens"))
        assertEquals(500, Gemini.MAX_OUTPUT_TOKENS)
        // 503 walked the model list in v5.33; v5.34 keeps three names to walk.
        assertTrue(Gemini.MODELS.size >= 2)
        assertEquals("gemini-3.5-flash-lite", Gemini.MODELS.first())
    }

    // ------------------------------------------------------------------ the voices

    @Test
    fun `the default voice is the bright one and all four names resolve`() {
        assertEquals(AiVoice.ZEPHYR, AiVoice.DEFAULT)
        assertEquals("Zephyr", AiVoice.DEFAULT.code)
        // Saved as anything a person or a preference may hold.
        for (raw in listOf("Zephyr", "zephyr", "ZEPHYR", "밝고 경쾌", "Zephyr (밝고 경쾌)")) {
            assertEquals("$raw resolves to Zephyr", AiVoice.ZEPHYR, AiVoice.of(raw))
        }
        assertEquals(AiVoice.LEDA, AiVoice.of("Leda"))
        assertEquals(AiVoice.LEDA, AiVoice.of("젊고 또렷"))
        assertEquals(AiVoice.AOEDE, AiVoice.of("Aoede"))
        assertEquals(AiVoice.AOEDE, AiVoice.of("산뜻·부드러움"))
        assertEquals(AiVoice.KORE, AiVoice.of("Kore"))
        // Nothing, or nonsense, is the default rather than a crash.
        assertEquals(AiVoice.ZEPHYR, AiVoice.of(null))
        assertEquals(AiVoice.ZEPHYR, AiVoice.of(""))
        assertEquals(AiVoice.ZEPHYR, AiVoice.of("없는목소리"))
        assertEquals(4, AiVoice.codes().size)
        assertEquals("Zephyr (밝고 경쾌)", AiVoice.ZEPHYR.label())
    }

    @Test
    fun `a saved voice reaches the request body and the spoken request`() {
        val body = JSONObject(
            com.hyteck.bmwf07launcher.ai.AiGeminiTts("test-key").buildRequest("냉각수는 92도야.", "Leda")
        )
        assertEquals(
            "Leda",
            body.getJSONObject("generationConfig")
                .getJSONObject("speechConfig")
                .getJSONObject("voiceConfig")
                .getJSONObject("prebuiltVoiceConfig")
                .getString("voiceName")
        )
        // The default is Zephyr, as the settings screen now shows.
        assertEquals("Zephyr", com.hyteck.bmwf07launcher.ai.AiGeminiTts.VOICE)
    }

    // --------------------------------------------------------------- the call word

    @Test
    fun `every way the driver and the engine write the call word is the same call`() {
        for (said in listOf(
            "비엠아", "비엠아!", "비엠 아", "비엠알", "비엠야", "BMR", "bmr.", "BM아", "BMA", "비엠아야",
            "비엠아 냉각수 온도 알려줘", "BMR 차 상태 어때", "어 비엠아"
        )) {
            assertTrue("\"$said\" is a call", AiWakeWord.said(said))
        }
    }

    /**
     * v5.35 — the short forms are gone. The car's *"혼자서 갑자기 음악을 다음 곡으로 넘김"* and the
     * endless think/answer loop began with a session that heard the badge, a lyric or the answer's
     * own tail as *"BMW"* and treated it as a call. Only the full call word may wake the assistant.
     */
    @Test
    fun `the badge alone is not a call any more`() {
        for (said in listOf(
            "비엠", "BMW", "비엠!", "bm", "BMW BMW", "비엠 비엠", "BMW M Performance",
            "Dynamite", "오늘도 좋은 하루", "음악", "다음 곡", "일시정지"
        )) {
            assertFalse("\"$said\" must not wake the assistant", AiWakeWord.said(said))
        }
    }

    @Test
    fun `ordinary cabin talk is not a call`() {
        for (said in listOf(
            "", "   ", null, "음악 틀어줘", "강남역으로 가줘", "BMW 서비스센터 어디야",
            "비엠더블유 정비소", "오늘 날씨 어때"
        )) {
            assertFalse("\"$said\" is not a call", AiWakeWord.said(said))
        }
    }

    // ------------------------------------------------------------------ the switches

    /**
     * v5.35 — the two switches and their defaults, as an installed unit reads them: the assistant is
     * on for everybody (nothing changes for a driver who never opens the settings screen), and the
     * always-open microphone is off for everybody (the v5.34 drive's loop cannot return by default).
     */
    @Test
    fun `the assistant is on by default and the call word is off by default`() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        // Nothing written on this installation yet: these are the two defaults themselves.
        val settings = com.hyteck.bmwf07launcher.data.Settings(context)
        assertTrue("a fresh installation has the assistant", settings.aiEnabled)
        assertFalse("a fresh installation does not hold the microphone", settings.aiWake)
        // A driver who turns the microphone on gets it back after a reboot: the value is persisted.
        settings.aiWake = true
        assertTrue(com.hyteck.bmwf07launcher.data.Settings(context).aiWake)
        settings.aiWake = false
        // And the master switch is persisted the same way.
        settings.aiEnabled = false
        assertFalse(com.hyteck.bmwf07launcher.data.Settings(context).aiEnabled)
        settings.aiEnabled = true
    }

    /**
     * v5.35 — rule 10: an unclear sentence, a lyric or the cabin's noise is answered with a question,
     * never with an action. The car skipped a song by itself; this is the instruction that forbids it.
     */
    @Test
    fun `the prompt forbids guessing an action from noise or a song`() {
        val prompt = AiPrompt.systemPrompt(AiCarState(coolant = 92))
        assertTrue(prompt.contains("노래 가사"))
        assertTrue(prompt.contains("혼잣말"))
        assertTrue(prompt.contains("action은 반드시 \"none\""))
        assertTrue(prompt.contains("분명한 명령일 때만"))
        assertTrue(prompt.contains("가사나 노랫소리를"))
        assertTrue("the answer when it did not understand", prompt.contains("다시 말해줘"))
        // The other rules the driver settled are still there, not overwritten by this one.
        assertTrue(prompt.contains("호칭 없이"))
        assertTrue(prompt.contains("센서를 전부 나열하지 마"))
    }

    @Test
    fun `folding keeps hangul and drops everything that is not a letter`() {
        assertEquals("비엠아", AiWakeWord.fold("비엠 아!"))
        assertEquals("bmr", AiWakeWord.fold("B.M.R."))
        assertEquals("비엠아bmr", AiWakeWord.fold("비엠아, BMR"))
        assertEquals("", AiWakeWord.fold(" ,.!? "))
        assertTrue(AiWakeWord.heard("비엠아", matched = true).contains("일치"))
    }
}
