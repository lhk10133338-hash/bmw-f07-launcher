package com.hyteck.bmwf07launcher

import com.hyteck.bmwf07launcher.ai.AiCarState
import com.hyteck.bmwf07launcher.ai.AiSession
import com.hyteck.bmwf07launcher.ai.Gemini
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * v5.29 (2026-12-08) — one conversation, from the tap to the music coming back.
 *
 * The user's requirement of 21:59 is a set of rules about *order*, and each of them is a test here:
 * the music is paused before recording, it is resumed after the last word, a silent player is never
 * touched, and a failure at any step still leaves the driver with music. The pieces that touch the
 * car (microphone, Google, TTS, the audio manager) are fakes, so the state machine is checked
 * without any of them.
 *
 * `Fakes` are deliberately strict: the recorder counts how many times it ran, the speaker answers
 * on the spot, and the gate records the order of pause/resume so a resume before the answer would
 * be visible.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AiSessionTest {

    private class Fakes(
        val capture: AiSession.Capture = AiSession.Capture(
            pcm = ByteArray(3200),
            heardSpeech = true,
            ms = 1_600,
            reason = "무음 1.2초"
        ),
        val answer: Gemini.Answer = Gemini.Answer.Text("냉각수는 92도야.", "gemini-3.5-flash-lite"),
        val playing: Boolean = true,
        val ttsWorks: Boolean = true
    ) {
        var records = 0
        var asked = 0
        var lastWav: ByteArray? = null
        var lastPrompt: String? = null
        var lastSpoken: String? = null
        val order = ArrayList<String>()
        val phases = ArrayList<AiSession.Phase>()

        val recorder = AiSession.Recorder {
            records++
            order.add("record")
            capture
        }

        val llm = AiSession.Llm { wav, system ->
            asked++
            lastWav = wav
            lastPrompt = system
            order.add("ask")
            answer
        }

        val speaker = AiSession.Speaker { text, done ->
            lastSpoken = text
            order.add("speak")
            done(ttsWorks)
        }

        val media = object : AiSession.Media {
            override fun pauseIfPlaying(): Boolean {
                order.add("pause")
                return playing
            }

            override fun resume(): Boolean {
                order.add("resume")
                return true
            }
        }

        fun session(key: String? = "test-key"): AiSession {
            val session = AiSession.forCar(
                recorder = recorder,
                llm = llm,
                speaker = speaker,
                media = media,
                carState = { AiCarState(coolant = 92) },
                apiKey = key,
                log = { }
            )
            session.onPhase = { phase, _ -> phases.add(phase) }
            return session
        }
    }

    @Test
    fun theMusicIsPausedBeforeTheRecordingAndResumedAfterTheAnswer() {
        val fakes = Fakes()
        val outcome = fakes.session().run()

        assertEquals(listOf("pause", "record", "ask", "speak", "resume"), fakes.order)
        assertEquals(listOf(AiSession.Phase.LISTENING, AiSession.Phase.THINKING, AiSession.Phase.SPEAKING, AiSession.Phase.IDLE), fakes.phases)
        assertTrue(outcome.pausedMusic)
        assertTrue(outcome.resumedMusic)
        assertEquals("냉각수는 92도야.", outcome.answer)
        assertTrue(outcome.spoken)
        assertNull(outcome.failure)
    }

    @Test
    fun aSilentCarIsNeverStartedAndNeverResumed() {
        val fakes = Fakes(playing = false)
        val outcome = fakes.session().run()

        // pausedMusic false: the gate was asked, answered "nothing was playing", and resume was
        // never called at all — the requirement in one assertion.
        assertEquals(listOf("pause", "record", "ask", "speak"), fakes.order)
        assertFalse(outcome.pausedMusic)
        assertFalse(outcome.resumedMusic)
    }

    @Test
    fun thePromptCarriesTheCarAndTheAudioIsWrappedAsWav() {
        val fakes = Fakes()
        fakes.session().run()

        val wav = fakes.lastWav!!
        assertEquals("RIFF", String(wav, 0, 4, Charsets.US_ASCII))
        assertEquals("WAVE", String(wav, 8, 4, Charsets.US_ASCII))
        assertEquals(44 + 3200, wav.size)
        assertNotNull(fakes.lastPrompt)
        assertTrue("the telemetry is in the prompt", fakes.lastPrompt!!.contains("\"coolant\":92"))
        assertTrue("the rules are in the prompt", fakes.lastPrompt!!.contains("못 읽었어"))
    }

    @Test
    fun aQuestionNobodyHeardIsNotSentAndIsAnsweredWithOneSentence() {
        val fakes = Fakes(capture = AiSession.Capture(pcm = ByteArray(6400), heardSpeech = false, ms = 5_000, reason = "최대 5초"))
        val outcome = fakes.session().run()

        assertEquals("no API call for silence", 0, fakes.asked)
        assertEquals("잘 못 들었어. 다시 불러 줘.", outcome.failure)
        assertEquals("잘 못 들었어. 다시 불러 줘.", fakes.lastSpoken)
        assertTrue("the music still comes back", outcome.resumedMusic)
    }

    @Test
    fun aMissingKeyIsSaidBeforeTheMicrophoneOpens() {
        val fakes = Fakes()
        val outcome = fakes.session(key = null).run()

        assertEquals("the recorder never ran", 0, fakes.records)
        assertEquals("the API was never asked", 0, fakes.asked)
        assertNotNull(outcome.failure)
        assertTrue(outcome.failure!!.contains("키"))
        // Nothing was playing that this turn paused, so nothing is resumed.
        assertEquals(listOf("speak"), fakes.order)
        assertFalse(outcome.pausedMusic)
    }

    @Test
    fun aRefusedApiCallIsSpokenAndTheMusicComesBack() {
        val fakes = Fakes(answer = Gemini.Answer.Failure(Gemini.Answer.Kind.QUOTA))
        val outcome = fakes.session().run()

        assertEquals("지금은 대답이 어려워. 조금 있다가 다시 불러 줘.", outcome.failure)
        assertEquals("지금은 대답이 어려워. 조금 있다가 다시 불러 줘.", fakes.lastSpoken)
        assertNull(outcome.answer)
        assertTrue(outcome.resumedMusic)
        assertEquals(AiSession.Phase.IDLE, fakes.phases.last())
    }

    @Test
    fun aMicrophoneThatWillNotOpenStillReturnsToIdleWithTheMusic() {
        val fakes = Fakes(capture = AiSession.Capture(error = "마이크를 열지 못했어. 다시 불러 줘."))
        val outcome = fakes.session().run()

        assertEquals("마이크를 열지 못했어. 다시 불러 줘.", outcome.failure)
        assertEquals(0, fakes.asked)
        assertTrue(outcome.resumedMusic)
        assertEquals(AiSession.Phase.IDLE, fakes.phases.last())
    }

    @Test
    fun withoutAKoreanVoiceTheAnswerIsKeptForTheScreen() {
        val fakes = Fakes(ttsWorks = false)
        val outcome = fakes.session().run()

        assertEquals("냉각수는 92도야.", outcome.answer)
        assertFalse("nothing was heard, so the screen must show it", outcome.spoken)
        assertNull(outcome.failure)
        assertTrue(outcome.resumedMusic)
    }

    /**
     * v5.31 — a TTS engine that accepts the sentence and never calls back must not lock the turn:
     * the wait is bounded, the orb returns to IDLE, and the paused music is handed back. The
     * timeout is shortened here so the test proves the rule without waiting the car's 40 s.
     */
    @Test
    fun aSpeakerThatNeverAnswersStillEndsTheTurnAndRestoresTheMusic() {
        val fakes = Fakes()
        val session = AiSession(
            recorder = fakes.recorder,
            llm = fakes.llm,
            speaker = AiSession.Speaker { _, _ -> /* never calls done */ },
            media = fakes.media,
            carState = { AiCarState() },
            speakTimeoutMs = 150L
        )
        val phases = ArrayList<AiSession.Phase>()
        session.onPhase = { phase, _ -> phases.add(phase) }
        val outcome = session.run()

        assertFalse(outcome.spoken)
        assertEquals("the answer is still kept for the screen", "냉각수는 92도야.", outcome.answer)
        assertTrue("음악은 돌아와야 한다", outcome.resumedMusic)
        assertEquals(AiSession.Phase.IDLE, phases.last())
    }

    @Test
    fun aSpeakerThatThrowsStillEndsTheTurn() {
        val fakes = Fakes()
        val speaker = object : AiSession.Speaker {
            override fun speak(text: String, done: (Boolean) -> Unit) {
                throw IllegalStateException("tts died")
            }
        }
        val session = AiSession.forCar(
            recorder = fakes.recorder,
            llm = fakes.llm,
            speaker = speaker,
            media = fakes.media,
            carState = { AiCarState() },
            apiKey = "k",
            log = { }
        )
        val outcome = session.run()
        assertFalse(outcome.spoken)
        assertEquals("냉각수는 92도야.", outcome.answer)
        assertTrue(outcome.resumedMusic)
    }
}
