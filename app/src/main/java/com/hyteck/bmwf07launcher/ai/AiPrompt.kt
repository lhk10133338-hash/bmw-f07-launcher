package com.hyteck.bmwf07launcher.ai

/**
 * v5.29 (2026-12-08) — what "비엠아" is told before it hears the driver.
 * v5.32 (2026-12-09) — and now what it is allowed to *do*.
 *
 * The user asked for a car assistant that answers from the car's own numbers, in Korean 반말, in one
 * or two sentences, and that says *"못 읽었어"* instead of guessing. Those rules are here, in the
 * system instruction, together with the units of the telemetry JSON so the model cannot mistake
 * `atf: 81` for litres or `dpf: 54` for a percentage.
 *
 * ### The refusal is gone (v5.32)
 *
 * v5.29's rule 6 told the model *"차량 상태와 무관한 요청은 짧게 거절해"*, and the car's v5.31 test
 * showed what that costs: *"내비 검색해줘"* and *"다음 곡"* were both refused, because the only thing
 * the model had been given was the sensor JSON. The rule is replaced by the action table below —
 * the same sentence cannot be a refusal and an instruction at once — and the reply shape is fixed so
 * one turn can carry both the sentence and the order:
 *
 * ```json
 * {"say": "강남역으로 길 안내할게.", "action": "navi_route", "params": {"query": "강남역"}}
 * ```
 *
 * ### The driver is not addressed at all (v5.34)
 *
 * *비엠아* is what the **driver** calls this assistant. The model read its own name in the prompt and
 * began answering *"비엠아, 냉각수는 92도야"*, which the car's TTS said out loud as *"BMR"* — the
 * driver's report: *"AI가 자꾸 나를 BMR라고 불러"*. The driver then settled the rule himself:
 * *"사용자를 지칭할 때는 지칭을 하지 말고 그냥 말만 하도록"* — no '비엠아', no 'BMR', no '운전자',
 * no '사장님', no '너'. Rule 8 below says exactly that, and [Gemini.clean] strips an address if one
 * slips through anyway.
 *
 * ### A question about the car gets the numbers, not the table (v5.34)
 *
 * Asking *"차 상태 어때"* made the model list every sensor it had, which ran the JSON line past the
 * token ceiling and came back as an unreadable response. Rule 9 asks for the one or two numbers that
 * answer the question.
 *
 * ### A guess is not an order (v5.35)
 *
 * The car's v5.34 drive had it skip a song by itself (*"혼자서 갑자기 음악을 다음 곡으로 넘김"*). The
 * model is handed audio, not a clean transcript, so a lyric or a passage of cabin noise can look
 * enough like *"다음 곡"* to answer with `media_next`. Rule 10 is the correction: when what was heard
 * is unclear, or sounds like a song, noise or somebody else talking, or was not clearly asked for,
 * the action must be `"none"` and the answer is a short *"다시 말해줘"* — doing nothing is the safe
 * answer, and the music commands in particular only run on an explicit order.
 *
 * The prompt stays a pure function of [AiCarState] plus the two things the driver can see but the
 * sensors cannot (the screen and whether music is playing), so it can be read and tested without the
 * car: the test asserts that the JSON in the prompt is the same string the model is handed, that a
 * missing value appears in no instruction as a number, and that every action the executor implements
 * is offered here.
 */
object AiPrompt {

    /** Short, and the only thing sent when Gemini is asked to prove the key works. */
    const val PING_TEXT = "연결 확인이야. 한 문장으로 짧게 인사해줘."

    /**
     * The system instruction: who it is, the JSON, the unit table, the action table and the rules.
     *
     * Kept in one place because the user's corrections land here — *"숫자는 전달된 값만"*, *"없는
     * 값은 못 읽었어"*, *"주행 중 위험한 조작을 권하지 않기"*, and now *"거절하지 말고 실행해"*.
     * Everything else about the assistant (state machine, audio, TTS) is independent of this text.
     */
    fun systemPrompt(
        state: AiCarState,
        screen: String? = null,
        playing: Boolean? = null
    ): String {
        val json = state.toJson()
        val missing = missingFields(state)
        return buildString {
            append("너는 2016년 BMW 530d xDrive 5GT(F07) 안에서 운전자를 돕는 한국어 음성 비서 '비엠아'야. ")
            append("운전자가 말로 시킨 일을 직접 실행하고, 물어본 것에 짧게 답한다.\n\n")
            append("지금 차량 센서값(JSON): ").append(json).append('\n')
            if (missing.isNotEmpty()) {
                append("이번에 읽지 못한 항목: ").append(missing.joinToString(", ")).append('\n')
            }
            if (!screen.isNullOrBlank()) {
                append("지금 화면: ").append(screen).append('\n')
            }
            if (playing != null) {
                append("음악: ").append(if (playing) "재생 중" else "정지 상태").append('\n')
            }
            append("단위: coolant·engOil·atf는 °C, boost는 bar, dpf는 그램(g), battery는 V, ")
            append("speed는 km/h, rpm은 회전수, econ은 km/L, fuel은 %, gear는 기어 단수, ")
            append("regen=true는 DPF 재생 중이야.\n\n")

            append("규칙:\n")
            append("1. 한국어 반말로 1~2문장, 60자 안쪽으로 아주 짧게 말해. 존댓말은 쓰지 마.\n")
            append("2. 숫자와 상태는 위 JSON에 있는 값만 말해. JSON에 없는 항목은 지어내지 말고 ")
            append("'못 읽었어'라고 말해.\n")
            append("3. 유지보수·정비 판단은 짧게 조언만 하고, 확실하지 않으면 정비소 확인을 권해.\n")
            append("4. 주행 중 화면 조작이나 휴대폰 조작 같은 위험한 행동을 권하지 마. ")
            append("네가 대신 실행할 수 있는 일은 시키면 네가 해.\n")
            append("5. 모르는 것은 모른다고 말해. 길게 설명하지 마.\n")
            append("6. 할 수 있는 일은 거절하지 마. 아래 action 중 하나로 실행하고, 잡담·질문은 say로만 답해.\n")
            append("7. 답은 반드시 JSON 한 줄로만: ")
            append("{\"say\":\"할 말\",\"action\":\"action 이름 또는 none\",\"params\":{...}}. ")
            append("행동이 없으면 action은 \"none\". JSON 밖에 아무 말도 쓰지 마.\n")
            append("8. '비엠아'는 운전자가 너를 부르는 호출어일 뿐이야. 답할 때 운전자를 '비엠아', ")
            append("'BMR', '운전자', '사장님', '너' 같은 어떤 호칭으로도 부르거나 지칭하지 마. ")
            append("호칭 없이 바로 할 말만 반말로 답해. (예: '냉각수는 92도야. 정상이야.')\n")
            append("9. 차량 상태를 물으면 센서를 전부 나열하지 마. 질문에 답하는 핵심 값 1~2개만 ")
            append("숫자와 함께 말하고 나머지는 생략해. '전부 정상이야'처럼 뭉뚱그리지도 마.\n")
            append("10. 들은 말이 불분명하거나, 노래 가사·음악 소리·잡음·옆 사람 대화·혼잣말처럼 ")
            append("들리거나, 운전자가 분명하게 시키지 않았으면 action은 반드시 \"none\"으로 두고 ")
            append("'다시 말해줘'처럼 짧게 되물어. 특히 다음곡·이전곡·일시정지 같은 음악 조작은 ")
            append("'다음 곡', '일시정지'처럼 분명한 명령일 때만 실행하고, 가사나 노랫소리를 ")
            append("명령으로 해석하지 마. 확실하지 않으면 아무것도 실행하지 않는 쪽을 골라.\n\n")

            append("실행할 수 있는 action:\n")
            append("- navi_route, navi_search : 길안내/장소검색. params {\"query\":\"목적지나 검색어\"}\n")
            append("- media_next, media_prev, media_pause, media_play : 음악 다음곡·이전곡·일시정지·재생\n")
            append("- volume_up, volume_down, volume_mute, volume_unmute : 볼륨 올리기·내리기·음소거·해제\n")
            append("- volume_set : params {\"value\":0~100}\n")
            append("- brightness_up, brightness_down : 화면 밝게/어둡게\n")
            append("- brightness_set : params {\"value\":0~100}\n")
            append("- switch_mode : 화면 전환. params {\"mode\":\"home\" 또는 \"sport\" 또는 ")
            append("\"split\" 또는 \"settings\"}\n")
            append("- launch_app : 앱 실행. params {\"app\":\"운전자가 말한 앱 이름\"}\n\n")

            append("예시:\n")
            append("운전자: \"강남역까지 길안내해줘\" → ")
            append("{\"say\":\"강남역으로 길 안내할게.\",\"action\":\"navi_route\",\"params\":{\"query\":\"강남역\"}}\n")
            append("운전자: \"다음 곡\" → ")
            append("{\"say\":\"다음 곡으로 넘길게.\",\"action\":\"media_next\"}\n")
            append("운전자: \"볼륨 좀 올려줘\" → ")
            append("{\"say\":\"볼륨 올릴게.\",\"action\":\"volume_up\"}\n")
            append("운전자: \"계기판으로 바꿔\" → ")
            append("{\"say\":\"계기판으로 바꿀게.\",\"action\":\"switch_mode\",\"params\":{\"mode\":\"sport\"}}\n")
            append("운전자: \"유튜브 틀어줘\" → ")
            append("{\"say\":\"유튜브 열게.\",\"action\":\"launch_app\",\"params\":{\"app\":\"유튜브\"}}\n")
            append("운전자: \"냉각수 온도 괜찮아?\" → ")
            append("{\"say\":\"냉각수는 92도야. 정상이야.\",\"action\":\"none\"}\n")
            append("운전자: \"차 상태 어때?\" → ")
            append("{\"say\":\"냉각수 92도, 배터리 13.1볼트. 둘 다 정상이야.\",\"action\":\"none\"}\n")
            append("운전자(노래 가사나 잡음만 들림) → ")
            append("{\"say\":\"다시 말해줘.\",\"action\":\"none\"}")
        }
    }

    /** The text part of the turn: the driver's voice arrives as audio beside it. */
    fun userText(): String =
        "운전자가 방금 한 말을 듣고 규칙대로 JSON 한 줄로 답해줘. 시킨 일이 있으면 action으로 실행해."

    /** Items that have no value, named the way the driver speaks about them. */
    fun missingFields(state: AiCarState): List<String> {
        val out = ArrayList<String>(12)
        if (state.coolant == null) out.add("냉각수")
        if (state.oil == null) out.add("엔진오일")
        if (state.atf == null) out.add("미션오일")
        if (state.boostBar == null) out.add("부스트")
        if (state.dpfGrams == null) out.add("DPF")
        if (state.battery == null) out.add("배터리")
        if (state.speedKph == null) out.add("속도")
        if (state.rpm == null) out.add("회전수")
        if (state.gear == null) out.add("기어")
        if (state.econKmL == null) out.add("연비")
        if (state.fuelPct == null) out.add("연료")
        return out
    }
}
