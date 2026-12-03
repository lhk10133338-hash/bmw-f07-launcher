package com.hyteck.bmwf07launcher.data

/**
 * v5.0 — the three screens one launcher shows (2026-12-04).
 *
 *  - [SPLIT]       — the v4.21 split screen, unchanged: the F1 bar on top, the slim dock and the
 *                    two virtual-display panes below it.
 *  - [IDRIVE_HOME] — BMW iDrive 8.5 "zero layer": the live Naver Map on the right, the glass
 *                    QuickSelect cards on the left and the clock/speed/RPM strip on top.
 *  - [SPORT]       — the M Sport cluster: speed on the left, gear and eight telemetry cards in
 *                    the middle, RPM on the right.
 *
 * The value in [stored] is what [com.hyteck.bmwf07launcher.data.Settings.startMode] keeps; an
 * unknown or missing value always means [IDRIVE_HOME] (the v5.0 default the user asked for).
 */
enum class LauncherMode(val stored: String) {
    SPLIT("split"),
    IDRIVE_HOME("idrive"),
    SPORT("sport");

    companion object {
        fun of(value: String?): LauncherMode =
            entries.firstOrNull { it.stored == value } ?: IDRIVE_HOME
    }
}
