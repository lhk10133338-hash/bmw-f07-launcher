package com.hyteck.bmwf07launcher.ai

import com.hyteck.bmwf07launcher.ui.HudReading

/**
 * v5.29 (2026-12-08) — the car as the AI is allowed to speak about it.
 *
 * The user's rule from the AI design (*"숫자·상태는 전달된 값만 사용, 없는 값은 '못 읽었어'"*) needs a
 * shape that can say *nothing*: every field is nullable and a field that the adapter has not
 * answered stays `null`, all the way into the prompt. Nothing here invents a value — the JSON the
 * model sees is built from exactly these fields ([AiCarState.toJson]) and the system prompt tells it
 * that a field missing from the JSON was not read.
 *
 * It is a plain data class on purpose: [com.hyteck.bmwf07launcher.ai.AiSession] and the prompt are
 * tested without an Android runtime, and the only Android-aware line is [of].
 */
data class AiCarState(
    /** 냉각수 °C (`0105`). */
    val coolant: Int? = null,
    /** 엔진오일 °C (`015C`). */
    val oil: Int? = null,
    /** 미션오일 °C (`22 4650`). */
    val atf: Int? = null,
    /** 부스트 bar (흡기압 − 대기압). */
    val boostBar: Double? = null,
    /** DPF 포집량 g (`22 5774`). */
    val dpfGrams: Int? = null,
    /** DPF 재생 중인지. */
    val regen: Boolean = false,
    /** 배터리 전압 V (`ATRV`). */
    val battery: Double? = null,
    /** 차속 km/h (`010D`, 없으면 올인원 `GetSpeed`). */
    val speedKph: Int? = null,
    /** 엔진 회전수 (`010C`). */
    val rpm: Int? = null,
    /** 기어 `P`/`R`/`N`/`D1`~`D8`/`S1`~`S8`. */
    val gear: String? = null,
    /** 연비 km/L. */
    val econKmL: Double? = null,
    /** 연료 잔량 %. */
    val fuelPct: Int? = null
) {

    /** True when at least one value is there — an assistant with nothing to say says so. */
    val hasAny: Boolean
        get() = coolant != null || oil != null || atf != null || boostBar != null ||
            dpfGrams != null || battery != null || speedKph != null || rpm != null ||
            gear != null || econKmL != null || fuelPct != null

    /**
     * The telemetry JSON handed to Gemini, with only the values that were actually read.
     *
     * The keys are the short names the design doc fixed (`coolant`, `engOil`, `atf`, `boost`,
     * `dpf`, `battery`, `speed`, `rpm`, `gear`, `econ`, `fuel`) so the prompt's unit table and the
     * model's answers line up. A missing value is **absent**, never `0` and never a guess; the
     * prompt says so in words too.
     */
    fun toJson(): String {
        val parts = ArrayList<String>(12)
        coolant?.let { parts.add("\"coolant\":$it") }
        oil?.let { parts.add("\"engOil\":$it") }
        atf?.let { parts.add("\"atf\":$it") }
        boostBar?.let { parts.add("\"boost\":${num(it)}") }
        dpfGrams?.let { parts.add("\"dpf\":$it") }
        if (regen) parts.add("\"regen\":true")
        battery?.let { parts.add("\"battery\":${num(it)}") }
        speedKph?.let { parts.add("\"speed\":$it") }
        rpm?.let { parts.add("\"rpm\":$it") }
        gear?.let { parts.add("\"gear\":\"${it.replace("\"", "")}\"") }
        econKmL?.let { parts.add("\"econ\":${num(it)}") }
        fuelPct?.let { parts.add("\"fuel\":$it") }
        return "{" + parts.joinToString(",") + "}"
    }

    /** One decimal at most, and a `.` whatever the device locale is. */
    private fun num(value: Double): String = String.format(java.util.Locale.US, "%.1f", value)

    companion object {

        /**
         * The reading the launcher already has on screen.
         *
         * [HudReading] carries the vLinker's values with the 올인원's speed and gear folded in
         * ([com.hyteck.bmwf07launcher.ui.withMcu]), which is exactly what the driver sees in the
         * HUD — the assistant answers from the same numbers, not from a second source.
         */
        fun of(reading: HudReading): AiCarState = AiCarState(
            coolant = reading.coolant,
            oil = reading.oil,
            atf = reading.atf,
            boostBar = reading.boostBar,
            dpfGrams = reading.dpfGrams,
            regen = reading.regen,
            battery = reading.battery,
            speedKph = reading.speedKph,
            rpm = reading.rpm,
            gear = reading.gear,
            econKmL = reading.econKmL,
            fuelPct = reading.fuelPct
        )
    }
}
