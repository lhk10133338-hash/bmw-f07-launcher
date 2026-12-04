package com.hyteck.bmwf07launcher.ui

import com.hyteck.bmwf07launcher.obd.ObdStatus
import com.hyteck.bmwf07launcher.obd.TpmsReading

/**
 * v4.21 — one complete reading for the top HUD.
 *
 * A reading is immutable and every field may be `null`: the bar has to draw a clean `--` for
 * anything the adapter has not answered yet, and it must never hold half of an update.
 */
data class HudReading(
    /** 배터리 전압 (`ATRV`), e.g. 14.2. */
    val battery: Double? = null,
    /** 냉각수 온도 °C (`0105`). */
    val coolant: Int? = null,
    /** 엔진오일 온도 °C (`015C`). */
    val oil: Int? = null,
    /** 미션오일 온도 °C (BMW UDS `22 4650`). */
    val atf: Int? = null,
    /** 부스트압 bar — 흡기압(`010B`) − 대기압(`0133`). 자연흡기 구간에서는 0.0. */
    val boostBar: Double? = null,
    /** DPF 포집량 g (BMW UDS `22 5774`). */
    val dpfGrams: Int? = null,
    /** 재생 중이면 `DPF REGEN` 라벨과 주황색 값. */
    val regen: Boolean = false,
    /** 엔진 토크 Nm (DDE `22 4500`). 값이 없으면 클러스터가 회전수로 추정한다. */
    val torqueNm: Int? = null,
    /** 실시간 연비 km/L (연료 유량 `015E` 또는 `0110` + 차속). */
    val econKmL: Double? = null,
    /** 연료 잔량 % (`012F`). */
    val fuelPct: Int? = null,
    /** 기어 단수 `P`, `R`, `N`, `D1`~`D8`, `S1`~`S8`. */
    val gear: String? = null,
    /** 차속 km/h (`010D`). */
    val speedKph: Int? = null,
    /** 엔진 회전수 (`010C`). */
    val rpm: Int? = null,
    /** v5.5 — 네 바퀴의 RDC 공기압·온도. 미수신이면 빈 값 (카드는 `-- bar`). */
    val tpms: TpmsReading = TpmsReading()
)

/**
 * What the OBD session reports, as the bar wants it.
 *
 * Only a `READY` session with at least one value is passed on; the launcher replaces everything
 * with an empty [HudReading] otherwise, so a dongle that is unplugged, a switch turned off or a
 * sleeping bus leaves the bar in its `--` state instead of a stale one.
 */
fun ObdStatus.toHudReading(): HudReading = HudReading(
    battery = voltage,
    coolant = coolant,
    oil = oil,
    atf = atf,
    boostBar = boostBar,
    dpfGrams = dpfGrams,
    regen = dpfRegen,
    torqueNm = torqueNm,
    econKmL = econKmL,
    fuelPct = fuelPct,
    gear = gear,
    speedKph = speed,
    rpm = rpm,
    tpms = tpms
)
