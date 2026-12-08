package com.hyteck.bmwf07launcher.ai

/**
 * v5.29 (2026-12-08) — what "비엠아" is told before it hears the driver.
 *
 * The user asked for a car assistant that answers from the car's own numbers, in Korean 반말, in one
 * or two sentences, and that says *"못 읽었어"* instead of guessing. Those rules are here, in the
 * system instruction, together with the units of the telemetry JSON so the model cannot mistake
 * `atf: 81` for litres or `dpf: 54` for a percentage.
 *
 * The prompt is a pure function of [AiCarState] so it can be read and tested without the car: the
 * test asserts that the JSON in the prompt is the same string the model is handed and that a
 * missing value appears in no instruction as a number.
 */
object AiPrompt {

    /** Short, and the only thing sent when Gemini is asked to prove the key works. */
    const val PING_TEXT = "연결 확인이야. 한 문장으로 짧게 인사해줘."

    /**
     * The system instruction: who it is, the JSON, the unit table and the rules.
     *
     * Kept in one place because the user's corrections land here — *"숫자는 전달된 값만"*, *"없는
     * 값은 못 읽었어"*, *"주행 중 위험한 조작을 권하지 않기"*. Everything else about the assistant
     * (state machine, audio, TTS) is independent of this text.
     */
    fun systemPrompt(state: AiCarState): String {
        val json = state.toJson()
        val missing = missingFields(state)
        return buildString {
            append("너는 2016년 BMW 530d xDrive 5GT(F07) 안에서 운전자를 돕는 한국어 음성 비서 '비엠아'야. ")
            append("운전자가 말로 물어본 것에 짧게 답한다.\n\n")
            append("지금 차량 센서값(JSON): ").append(json).append('\n')
            if (missing.isNotEmpty()) {
                append("이번에 읽지 못한 항목: ").append(missing.joinToString(", ")).append('\n')
            }
            append("단위: coolant·engOil·atf는 °C, boost는 bar, dpf는 그램(g), battery는 V, ")
            append("speed는 km/h, rpm은 회전수, econ은 km/L, fuel은 %, gear는 기어 단수, ")
            append("regen=true는 DPF 재생 중이야.\n\n")
            append("규칙:\n")
            append("1. 한국어 반말로 1~2문장, 60자 안쪽으로 아주 짧게 말해. 존댓말은 쓰지 마.\n")
            append("2. 숫자와 상태는 위 JSON에 있는 값만 말해. JSON에 없는 항목은 지어내지 말고 ")
            append("'못 읽었어'라고 말해.\n")
            append("3. 유지보수·정비 판단은 짧게 조언만 하고, 확실하지 않으면 정비소 확인을 권해.\n")
            append("4. 주행 중 화면 조작이나 휴대폰 조작 같은 위험한 행동을 권하지 마.\n")
            append("5. 모르는 것은 모른다고 말해. 길게 설명하지 마.\n")
            append("6. 인사나 잡담에는 한 문장으로 답하고, 차량 상태와 무관한 요청은 짧게 거절해.")
        }
    }

    /** The text part of the turn: the driver's voice arrives as audio beside it. */
    fun userText(): String =
        "운전자가 방금 한 말을 듣고 답해줘. 위 규칙대로 짧게."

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
