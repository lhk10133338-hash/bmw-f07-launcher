package com.hyteck.bmwf07launcher.ui

import com.hyteck.bmwf07launcher.mcu.McuLiveClient
import com.hyteck.bmwf07launcher.mcu.McuLiveState
import com.hyteck.bmwf07launcher.mcu.gearWithReverse
import com.hyteck.bmwf07launcher.mcu.hybridSpeed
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
    val tpms: TpmsReading = TpmsReading(),
    /**
     * v5.24 — true while the 올인원 answered: the home card's own line then prints
     * [volumeText] and the signals beside the OBD badge. When it is false the card is exactly the
     * v5.23 one, so a car without the unit (or a unit that refused the bind) loses nothing.
     */
    val mcuLive: Boolean = false,
    /** `VOL 28/30`, `MUTE`, or null — the unit's own volume (v5.24). */
    val volumeText: String? = null,
    val turnLeft: Boolean = false,
    val turnRight: Boolean = false,
    val hazard: Boolean = false,
    val doorOpen: Boolean = false
) {
    /**
     * True when the vLinker has answered anything at all — the OBD suffix of the telemetry card's
     * line. v5.24 needs it because the reading may now carry the unit's values with no OBD data at
     * all, and `reading == HudReading()` would then claim a connected adapter.
     */
    val hasObdData: Boolean
        get() = battery != null || coolant != null || oil != null || atf != null ||
            boostBar != null || dpfGrams != null || econKmL != null || fuelPct != null ||
            rpm != null || tpms != TpmsReading()
}

/**
 * v5.24 — this reading with the 올인원's live values folded in.
 *
 * The speed is the hybrid the brief asks for: the unit's `GetSpeed` while it moves, the vLinker's
 * while the unit answers `0` (parked, or its CAN link asleep). The gear turns `R` the moment
 * `isBackCar == 1`, so the reverse is on the screen before the adapter has read a single frame.
 * The rest travels beside the OBD values, for the cards that print them.
 */
internal fun HudReading.withMcu(mcu: McuLiveState): HudReading = copy(
    speedKph = hybridSpeed(mcu.speed, speedKph),
    gear = gearWithReverse(gear, mcu.backCar),
    mcuLive = mcu.connected,
    volumeText = mcu.volumeText,
    turnLeft = mcu.leftTurn && mcu.connected,
    turnRight = mcu.rightTurn && mcu.connected,
    hazard = mcu.hazard && mcu.connected,
    doorOpen = mcu.doorOpen && mcu.connected
)

/** The launcher's current reading: the last OBD snapshot with [McuLiveClient]'s state folded in. */
internal fun HudReading.withMcu(): HudReading = withMcu(McuLiveClient.state)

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
