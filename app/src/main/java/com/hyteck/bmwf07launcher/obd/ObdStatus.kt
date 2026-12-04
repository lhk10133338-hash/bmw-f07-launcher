package com.hyteck.bmwf07launcher.obd

/**
 * v4.20 — 어댑터 연결 상태와 마지막으로 읽은 차량 값.
 *
 * Everything in here is written on the OBD worker thread and read anywhere (the HUD polls it
 * between callbacks), so the field is handed out as one immutable snapshot: a reading is either
 * the old set or the new one, never half of each.
 */
enum class ObdPhase {
    /** OBD is switched off in the settings (or the manager has not been started). */
    OFF,

    /** Looking for an adapter (BLE scan or classic discovery). */
    SCANNING,

    /** A GATT/socket connection is being opened. */
    CONNECTING,

    /** Classic path: the system pairing dialog is answered by us with PIN 1234. */
    PAIRING,

    /** Connected and the adapter answered the ELM327 handshake. */
    READY,

    /** Last attempt failed; the manager retries on its own while OBD is enabled. */
    ERROR
}

data class ObdStatus(
    val phase: ObdPhase = ObdPhase.OFF,
    /** "BLE" or "Classic SPP" once a link is up. */
    val transport: String? = null,
    val adapterName: String? = null,
    val adapterAddress: String? = null,
    /** Battery voltage read with `ATRV`, e.g. 14.2. */
    val voltage: Double? = null,
    /** Engine coolant temperature in °C (`0105`). */
    val coolant: Int? = null,
    /** Engine oil temperature in °C (`015C`, v4.21). */
    val oil: Int? = null,
    /** Transmission oil temperature in °C (BMW UDS `22 4650`, v4.21). */
    val atf: Int? = null,
    /** Boost in bar — manifold pressure (`010B`) minus ambient (`0133`), v4.21. */
    val boostBar: Double? = null,
    /** Fuel level in % (`012F`), v4.21. */
    val fuelPct: Int? = null,
    /** Live consumption in km/L (`015E` or `0110` with the speed), v4.21. */
    val econKmL: Double? = null,
    /** Soot mass in the particle filter in g (BMW UDS `22 5774`), v4.21. */
    val dpfGrams: Int? = null,
    /** Particle-filter temperature in °C (BMW UDS `22 579B`), v4.21. */
    val dpfTempC: Int? = null,
    /** True while the filter is regenerating — `DPF REGEN` on the bar (v4.21). */
    val dpfRegen: Boolean = false,
    /** Engine torque in Nm as the DDE reports it (`22 4500`, v5.3), or null when it does not. */
    val torqueNm: Int? = null,
    /** Gear as `P`, `R`, `N`, `D1`~`D8`, `S1`~`S8` (v4.21). */
    val gear: String? = null,
    /** Where [gear] came from: `EGS` (the transmission answered) or `RPM` (estimated). */
    val gearSource: String? = null,
    /** Engine speed (`010C`). */
    val rpm: Int? = null,
    /** Vehicle speed in km/h (`010D`). */
    val speed: Int? = null,
    /** Intake manifold pressure in kPa (`010B`). */
    val intakeKpa: Int? = null,
    /**
     * v5.5 — the four tires as the RDC module reports them (`22 50xx` on the broadcast). Empty
     * when nothing answered; the cluster's `TPMS / TIRE PRESSURE` card then draws `-- bar`.
     */
    val tpms: TpmsReading = TpmsReading(),
    /** `ATI` — which ELM327/STN clone answered. */
    val identity: String? = null,
    /** Korean one-liner shown under the settings buttons. */
    val message: String = "",
    /** Monotonic time of the last successful reading, for the settings screen. */
    val updatedAt: Long = 0L
) {
    /** True when the HUD has something meaningful to show. */
    val hasData: Boolean
        get() = phase == ObdPhase.READY && (
            voltage != null || coolant != null || oil != null || atf != null ||
                boostBar != null || fuelPct != null || econKmL != null || dpfGrams != null ||
                gear != null || rpm != null || speed != null || torqueNm != null
            )

    val phaseLabel: String
        get() = when (phase) {
            ObdPhase.OFF -> "꺼짐"
            ObdPhase.SCANNING -> "검색 중"
            ObdPhase.CONNECTING -> "연결 중"
            ObdPhase.PAIRING -> "페어링 중"
            ObdPhase.READY -> "연결됨"
            ObdPhase.ERROR -> "오류"
        }
}
