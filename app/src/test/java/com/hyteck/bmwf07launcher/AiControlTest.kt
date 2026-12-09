package com.hyteck.bmwf07launcher

import com.hyteck.bmwf07launcher.ai.AiAction
import com.hyteck.bmwf07launcher.ai.AiActionKind
import com.hyteck.bmwf07launcher.ai.AiAppMatch
import com.hyteck.bmwf07launcher.ai.AiCarState
import com.hyteck.bmwf07launcher.ai.AiCommand
import com.hyteck.bmwf07launcher.ai.AiNavi
import com.hyteck.bmwf07launcher.ai.AiPrompt
import com.hyteck.bmwf07launcher.ai.AiScreen
import com.hyteck.bmwf07launcher.ai.AiSession
import com.hyteck.bmwf07launcher.ai.Gemini
import com.hyteck.bmwf07launcher.data.AppInfo
import org.json.JSONObject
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
 * v5.32 (2026-12-09) — "비엠아"가 말로만 답하지 않고 실제로 실행하는 부분의 시험.
 *
 * The car's v5.31 report was that every request other than a telemetry question was refused. The
 * fix has three pieces that must agree, and each is checked here on its own:
 *
 *  - the **prompt** offers exactly the actions the executor implements and no longer contains the
 *    refusal rule;
 *  - the **reply** is read as `say` + `action`, forgivingly (fences, prose, Korean action names);
 *  - the **session** runs a silent action before the sentence and a music action after it, and the
 *    music the AI paused is never resumed behind a driver who asked for it to stop.
 *
 * The Android pieces ([AiNavi]'s URIs, [AiAppMatch]'s name matching, the volume index) are pure
 * functions, so they are asserted without a car or a package manager.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AiControlTest {

    // ------------------------------------------------------------------ parsing

    @Test
    fun aJsonReplyCarriesTheSentenceAndTheAction() {
        val turn = AiAction.parse(
            """{"say":"강남역으로 길 안내할게.","action":"navi_route","params":{"query":"강남역"}}"""
        )
        assertEquals("강남역으로 길 안내할게.", turn.say)
        assertNotNull(turn.command)
        assertEquals(AiActionKind.NAVI_ROUTE, turn.command!!.kind)
        assertEquals("강남역", turn.command!!.query)
    }

    @Test
    fun aFencedReplyIsStillJson() {
        val turn = AiAction.parse(
            "```json\n{\"say\":\"다음 곡으로 넘길게.\",\"action\":\"media_next\"}\n```"
        )
        assertEquals("다음 곡으로 넘길게.", turn.say)
        assertEquals(AiActionKind.MEDIA_NEXT, turn.command?.kind)
    }

    @Test
    fun aSentenceWithNoJsonIsAnAnswerWithoutAnAction() {
        val turn = AiAction.parse("냉각수는 92도야. 정상이야.")
        assertEquals("냉각수는 92도야. 정상이야.", turn.say)
        assertNull(turn.command)
    }

    @Test
    fun anUnknownActionIsNoActionAndTheSentenceSurvives() {
        val turn = AiAction.parse("""{"say":"그건 못 해.","action":"open_the_doors"}""")
        assertEquals("그건 못 해.", turn.say)
        assertNull("an action the executor does not implement is never guessed", turn.command)
    }

    @Test
    fun everyMusicActionIsUnderstoodInEnglishAndKorean() {
        val pairs = mapOf(
            "media_next" to AiActionKind.MEDIA_NEXT,
            "next_song" to AiActionKind.MEDIA_NEXT,
            "다음 곡" to AiActionKind.MEDIA_NEXT,
            "media_prev" to AiActionKind.MEDIA_PREV,
            "이전곡" to AiActionKind.MEDIA_PREV,
            "media_pause" to AiActionKind.MEDIA_PAUSE,
            "media_play" to AiActionKind.MEDIA_PLAY
        )
        for ((name, kind) in pairs) {
            assertEquals(name, kind, AiAction.commandOf(name, null)?.kind)
        }
        assertTrue(AiActionKind.MEDIA_NEXT.isMedia)
        assertFalse(AiActionKind.NAVI_ROUTE.isMedia)
    }

    @Test
    fun theVolumeLevelIsReadFromAnySpelling() {
        assertEquals(50, AiAction.levelOf(JSONObject("""{"value":50}""")))
        assertEquals(50, AiAction.levelOf(JSONObject("""{"level":"50%"}""")))
        assertEquals(30, AiAction.levelOf(JSONObject("""{"percent":30}""")))
        assertEquals(100, AiAction.levelOf(JSONObject("""{"value":"최대"}""")))
        assertNull(AiAction.levelOf(null))
        val command = AiAction.commandOf("volume_set", JSONObject("""{"value":40}"""))
        assertEquals(40, command?.level)
    }

    @Test
    fun theScreenIsUnderstoodInKoreanAndEnglish() {
        assertEquals(AiScreen.SPORT, AiAction.commandOf("switch_mode", JSONObject("""{"mode":"계기판"}"""))?.screen)
        assertEquals(AiScreen.HOME, AiAction.commandOf("switch_mode", JSONObject("""{"mode":"home"}"""))?.screen)
        assertEquals(AiScreen.SPLIT, AiAction.commandOf("switch_mode", JSONObject("""{"mode":"분할화면"}"""))?.screen)
        assertEquals(AiScreen.SETTINGS, AiAction.commandOf("switch_mode", JSONObject("""{"mode":"설정"}"""))?.screen)
    }

    @Test
    fun launchAppKeepsTheSpokenName() {
        val command = AiAction.commandOf("launch_app", JSONObject("""{"app":"유튜브"}"""))
        assertEquals(AiActionKind.LAUNCH_APP, command?.kind)
        assertEquals("유튜브", command?.app)
    }

    // -------------------------------------------------------------------- prompt

    @Test
    fun thePromptOffersEveryActionAndNoLongerRefuses() {
        val prompt = AiPrompt.systemPrompt(AiCarState(coolant = 92), screen = "홈", playing = false)
        for (action in listOf(
            "navi_route", "navi_search", "media_next", "media_prev", "media_pause", "media_play",
            "volume_up", "volume_down", "volume_set", "volume_mute", "brightness_up",
            "brightness_set", "switch_mode", "launch_app"
        )) {
            assertTrue("$action is offered", prompt.contains(action))
        }
        assertFalse(
            "the v5.29 rule that refused everything else is gone",
            prompt.contains("차량 상태와 무관한 요청은 짧게 거절해")
        )
        assertTrue("the reply shape is fixed", prompt.contains("\"action\""))
        assertTrue("the screen is in the prompt", prompt.contains("지금 화면: 홈"))
        assertTrue("the music state is in the prompt", prompt.contains("음악: 정지 상태"))
        // The v5.29 rules the user confirmed stay.
        assertTrue(prompt.contains("반말"))
        assertTrue(prompt.contains("못 읽었어"))
        assertTrue(prompt.contains("위험한 행동을 권하지 마"))
        assertTrue(prompt.contains("92"))
    }

    @Test
    fun theAudioRequestAsksForJsonAndThePingDoesNot() {
        val gemini = Gemini("test-key")
        val wav = com.hyteck.bmwf07launcher.ai.AiWav.wrap(ByteArray(400) { 1 }, com.hyteck.bmwf07launcher.ai.AiWav.SAMPLE_RATE)
        val ask = JSONObject(gemini.buildRequest(wav, "SYSTEM", "USER"))
        assertEquals(
            "application/json",
            ask.getJSONObject("generationConfig").getString("responseMimeType")
        )
        val plain = JSONObject(gemini.buildRequest(wav, "SYSTEM", "USER", Gemini.MODELS.first(), json = false))
        assertFalse(plain.getJSONObject("generationConfig").has("responseMimeType"))
        val ping = JSONObject(gemini.buildTextRequest("SYSTEM", "PING"))
        assertFalse(ping.getJSONObject("generationConfig").has("responseMimeType"))
    }

    // --------------------------------------------------------------------- navi

    @Test
    fun naverGetsItsOwnSchemesAndTheQueryIsEncoded() {
        val route = AiNavi.candidates(AiNavi.NAVER, "강남역", route = true)
        val first = route.first()
        assertEquals(AiNavi.NAVER, first.`package`)
        assertTrue(first.dataString!!.startsWith("nmap://route/car?dname="))
        assertTrue(first.dataString!!.contains("appname=${AiNavi.APP_NAME}"))
        assertTrue(AiNavi.candidates(AiNavi.NAVER, "강남역", route = false).first()
            .dataString!!.startsWith("nmap://search?query="))
        // A space and a slash survive the trip as one encoded value.
        val encoded = AiNavi.candidates(AiNavi.NAVER, "서울 역/2번", route = false).first().dataString
        assertFalse(encoded!!.contains(" "))
        assertTrue(encoded.contains("%20") || encoded.contains("%2F"))
    }

    @Test
    fun everyNaviAppEndsWithTheUniversalGeoFallback() {
        for (pkg in listOf(AiNavi.NAVER, AiNavi.KAKAO_NAVI, AiNavi.TMAP)) {
            val list = AiNavi.candidates(pkg, "강남역", route = true)
            assertTrue("$pkg has candidates", list.size >= 2)
            assertTrue("$pkg ends on geo:", list.last().dataString!!.startsWith("geo:0,0?q="))
            assertNull("the last resort is left to the system", list.last().`package`)
        }
        assertTrue(
            AiNavi.candidates(AiNavi.KAKAO_NAVI, "강남역", route = true).first()
                .dataString!!.startsWith("kakaonavi://navigate?destname=")
        )
        assertTrue(
            AiNavi.candidates(AiNavi.TMAP, "강남역", route = true).first()
                .dataString!!.startsWith("tmap://route?goalname=")
        )
        assertTrue(AiNavi.candidates(null, "강남역", route = true).isNotEmpty())
        assertTrue("nothing to search means no intent", AiNavi.candidates(AiNavi.NAVER, "  ", route = true).isEmpty())
    }

    @Test
    fun theNaviLabelIsTheNameTheDriverSays() {
        assertEquals("네이버 지도", AiNavi.label(AiNavi.NAVER))
        assertEquals("카카오내비", AiNavi.label(AiNavi.KAKAO_NAVI))
        assertEquals("티맵", AiNavi.label(AiNavi.TMAP))
    }

    // --------------------------------------------------------------------- apps

    private val apps = listOf(
        AppInfo("com.nhn.android.nmap", "네이버 지도", null),
        AppInfo("app.revanced.android.youtube", "YouTube ReVanced", null),
        AppInfo("skplanet.musicmate", "FLO", null),
        AppInfo("com.skt.tmap.ku", "T map", null),
        AppInfo("com.kakao.talk", "카카오톡", null)
    )

    @Test
    fun anAppIsFoundByLabelPackageOrNickname() {
        assertEquals("com.nhn.android.nmap", AiAppMatch.match(apps, "네이버 지도")?.packageName)
        assertEquals("com.nhn.android.nmap", AiAppMatch.match(apps, "com.nhn.android.nmap")?.packageName)
        assertEquals("app.revanced.android.youtube", AiAppMatch.match(apps, "유튜브")?.packageName)
        assertEquals("skplanet.musicmate", AiAppMatch.match(apps, "플로")?.packageName)
        assertEquals("com.skt.tmap.ku", AiAppMatch.match(apps, "티맵")?.packageName)
        assertEquals("com.kakao.talk", AiAppMatch.match(apps, "카톡")?.packageName)
        assertNull(AiAppMatch.match(apps, "없는앱이름"))
        assertNull(AiAppMatch.match(apps, ""))
    }

    @Test
    fun theLaunchersOwnSettingsAreNotTheUnitsSettings() {
        assertTrue(AiAppMatch.wantsLauncherSettings("설정"))
        assertTrue(AiAppMatch.wantsLauncherSettings("settings"))
        assertFalse(AiAppMatch.wantsLauncherSettings("유튜브"))
    }

    // ------------------------------------------------------------------- volume

    @Test
    fun theVolumeLevelScalesToTheUnitsOwnRange() {
        assertEquals(0, AiCommandExecutorVolume.index(0, 30))
        assertEquals(15, AiCommandExecutorVolume.index(50, 30))
        assertEquals(30, AiCommandExecutorVolume.index(100, 30))
        assertEquals(30, AiCommandExecutorVolume.index(150, 30))
        assertEquals(0, AiCommandExecutorVolume.index(50, 0))
    }

    /** The companion's pure function, reached through the class the executor publishes. */
    private object AiCommandExecutorVolume {
        fun index(level: Int, max: Int): Int =
            com.hyteck.bmwf07launcher.ai.AiActionExecutor.volumeIndexFor(level, max)
    }

    // ------------------------------------------------------------------ session

    private class SessionRig(
        val reply: String,
        val playing: Boolean = true,
        val actuatorResult: AiSession.ActResult = AiSession.ActResult(true, "ok")
    ) {
        val order = ArrayList<String>()
        val spoken = ArrayList<String>()
        val lastPrompt = arrayOfNulls<String>(1)

        val media = object : AiSession.Media {
            var commands = ArrayList<AiSession.MediaCommand>()
            override fun pauseIfPlaying(): Boolean {
                order.add("pause")
                return playing
            }

            override fun resume(): Boolean {
                order.add("resume")
                return true
            }

            override fun command(kind: AiSession.MediaCommand): Boolean {
                order.add("command:${kind.name}")
                commands.add(kind)
                return true
            }
        }

        val actuator = AiSession.Actuator { command ->
            order.add("act:${command.kind.wire}")
            actuatorResult
        }

        fun run(): AiSession.Outcome {
            val session = AiSession.forCar(
                recorder = AiSession.Recorder {
                    order.add("record")
                    AiSession.Capture(pcm = ByteArray(3200), heardSpeech = true, ms = 1_500)
                },
                llm = AiSession.Llm { _, system ->
                    lastPrompt[0] = system
                    order.add("ask")
                    Gemini.Answer.Text(reply, Gemini.MODELS.first())
                },
                speaker = AiSession.Speaker { text, done ->
                    order.add("speak")
                    spoken.add(text)
                    done(true)
                },
                media = media,
                carState = { AiCarState(coolant = 92) },
                apiKey = "test-key",
                log = {},
                actuator = actuator,
                screen = { "홈" },
                playing = { playing }
            )
            return session.run()
        }
    }

    @Test
    fun aPauseAskedByTheDriverLeavesTheMusicPaused() {
        val rig = SessionRig("""{"say":"음악 멈출게.","action":"media_pause"}""")
        val outcome = rig.run()
        assertEquals(AiActionKind.MEDIA_PAUSE.wire, outcome.action)
        assertTrue("the driver asked for silence", outcome.pausedMusic)
        assertFalse("the session must not resume what it paused", rig.order.contains("resume"))
        assertEquals(listOf("pause", "record", "ask", "speak"), rig.order)
        assertEquals("음악 멈출게.", rig.spoken.last())
    }

    @Test
    fun theNextSongResumesThePlayerFirstAndThenSendsTheKey() {
        val rig = SessionRig("""{"say":"다음 곡으로 넘길게.","action":"media_next"}""")
        rig.run()
        assertEquals(
            listOf("pause", "record", "ask", "speak", "resume", "command:NEXT"),
            rig.order
        )
    }

    @Test
    fun aSilentActionRunsBeforeTheSentenceSoAFailureIsWhatIsSaid() {
        val rig = SessionRig(
            """{"say":"강남역으로 안내할게.","action":"navi_route","params":{"query":"강남역"}}""",
            actuatorResult = AiSession.ActResult(false, "실패", "내비 앱을 못 찾았어.")
        )
        rig.run()
        assertEquals(
            listOf("pause", "record", "ask", "act:navi_route", "speak", "resume"),
            rig.order
        )
        assertEquals("the failure replaces the promise", "내비 앱을 못 찾았어.", rig.spoken.last())
    }

    @Test
    fun aSuccessfulActionKeepsTheModelsSentence() {
        val rig = SessionRig("""{"say":"볼륨 올릴게.","action":"volume_up"}""")
        rig.run()
        assertEquals("볼륨 올릴게.", rig.spoken.last())
        assertEquals("the music the AI paused comes back after a silent action", 1, rig.order.count { it == "resume" })
    }

    @Test
    fun aPlainSentenceStillEndsTheTurnWithTheMusicBack() {
        val rig = SessionRig("냉각수는 92도야.")
        val outcome = rig.run()
        assertNull(outcome.action)
        assertEquals("냉각수는 92도야.", rig.spoken.last())
        assertEquals(listOf("pause", "record", "ask", "speak", "resume"), rig.order)
    }

    @Test
    fun theTurnTellsThePromptWhatTheDriverCanSee() {
        val rig = SessionRig("""{"say":"응.","action":"none"}""", playing = true)
        rig.run()
        val prompt = rig.lastPrompt[0].orEmpty()
        assertTrue(prompt.contains("지금 화면: 홈"))
        assertTrue(prompt.contains("음악: 재생 중"))
    }
}
