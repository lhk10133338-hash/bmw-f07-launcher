package com.hyteck.bmwf07launcher.obd

/**
 * v5.5 — one wheel's RDC (Reifendruckkontrolle) reading.
 *
 * Both fields may be null: the pressure is what the card really needs, and a module that answers
 * only the pressures leaves the temperature at `--` instead of inventing one.
 *
 * @param bar the tire pressure in bar (the unit the cluster's TPMS card prints)
 * @param celsius the tire's air temperature in °C, when the module reports it
 */
data class TireReading(
    val bar: Float? = null,
    val celsius: Int? = null
) {
    /** True when this wheel has anything to show. */
    val known: Boolean get() = bar != null || celsius != null
}

/**
 * v5.5 — the four wheels the cluster's `TPMS / TIRE PRESSURE` card draws.
 *
 * The names are the car's own corners (`FL` front-left, `FR` front-right, `RL` rear-left,
 * `RR` rear-right), not positions on the picture: the card puts `FR`/`FL` on its left because the
 * x-ray car is drawn nose-left, and the two are never confused in the code.
 *
 * An empty instance is the normal state — this launcher's OBD session only fills it when the car's
 * RDC module answered a DID that could really be four pressures (see `ObdManager.decodeTires`), so
 * a car that does not answer leaves the card at `-- bar`, never at a made-up number.
 */
data class TpmsReading(
    val fl: TireReading = TireReading(),
    val fr: TireReading = TireReading(),
    val rl: TireReading = TireReading(),
    val rr: TireReading = TireReading()
) {
    /** True when at least one wheel has a value — the card draws its four blocks either way. */
    val hasAny: Boolean get() = fl.known || fr.known || rl.known || rr.known
}
