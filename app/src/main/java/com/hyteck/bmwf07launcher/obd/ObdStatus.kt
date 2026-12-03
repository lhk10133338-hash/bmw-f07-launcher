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
    /** Engine speed (`010C`). */
    val rpm: Int? = null,
    /** Vehicle speed in km/h (`010D`). */
    val speed: Int? = null,
    /** Intake manifold pressure in kPa (`010B`). */
    val intakeKpa: Int? = null,
    /** `ATI` — which ELM327/STN clone answered. */
    val identity: String? = null,
    /** Korean one-liner shown under the settings buttons. */
    val message: String = "",
    /** Monotonic time of the last successful reading, for the settings screen. */
    val updatedAt: Long = 0L
) {
    /** True when the HUD has something meaningful to show. */
    val hasData: Boolean
        get() = phase == ObdPhase.READY && (voltage != null || coolant != null)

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
