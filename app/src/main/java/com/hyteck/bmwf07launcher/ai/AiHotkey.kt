package com.hyteck.bmwf07launcher.ai

import android.view.KeyEvent

/**
 * v5.32 (2026-12-09) — the one button the driver assigns to call "비엠아".
 *
 * The driver's request was *"우리 런처 AI를 부를 수 있는 키를 별도로 설정해서 부를 수 없을까?"* — a
 * steering-wheel button, a Bluetooth remote, or one of the 올인원's own physical keys. There is no
 * Android API that says which of those a unit has, and every unit differs, so the assignment is not
 * a list to choose from: the driver presses the button and **that** `keyCode` is what the launcher
 * listens for ([com.hyteck.bmwf07launcher.SettingsActivity] captures it, [Settings.aiKeyCode] keeps
 * it).
 *
 * ### The keys that cannot be assigned
 *
 * Volume, power, home, back, menu, the app switch and the call keys already have a job on this unit,
 * and taking one of them away would break something the driver needs every drive (the volume rocker
 * above all — v5.32's voice commands change the volume through the same stream). [isReserved] names
 * them; the capture screen refuses them with a sentence instead of silently stealing the key.
 *
 * `BACK` is the **cancel** key of the capture, not an assignable button: while the screen is waiting
 * for a press, `BACK` leaves the assignment as it was.
 *
 * A repeat is not a call: only the first `ACTION_DOWN` (`repeatCount == 0`) triggers the assistant, so
 * a held button does not start a second turn on top of the first.
 *
 * The class is pure over `KeyEvent`, so the matching, the reserved list and the labels are unit
 * tested ([com.hyteck.bmwf07launcher.AiHotkeyTest]) without a car.
 */
object AiHotkey {

    /** `KEYCODE_UNKNOWN` — no button assigned. The value [Settings.aiKeyCode] holds by default. */
    const val NONE: Int = KeyEvent.KEYCODE_UNKNOWN

    /** The capture's own cancel button. Not assignable. */
    const val CANCEL: Int = KeyEvent.KEYCODE_BACK

    /**
     * Keys that keep their own meaning on this unit. The volume rocker is first because the driver
     * uses it constantly (and v5.32 can change the volume by voice through the same stream).
     */
    private val RESERVED: Set<Int> = setOf(
        KeyEvent.KEYCODE_VOLUME_UP,
        KeyEvent.KEYCODE_VOLUME_DOWN,
        KeyEvent.KEYCODE_VOLUME_MUTE,
        KeyEvent.KEYCODE_POWER,
        KeyEvent.KEYCODE_CAMERA,
        KeyEvent.KEYCODE_HOME,
        KeyEvent.KEYCODE_MENU,
        KeyEvent.KEYCODE_APP_SWITCH,
        KeyEvent.KEYCODE_BACK,
        KeyEvent.KEYCODE_CALL,
        KeyEvent.KEYCODE_ENDCALL
    )

    /**
     * True while a settings screen is waiting for the driver to press a button.
     *
     * The accessibility service reads this too: while the capture is open, the key that is already
     * assigned must go to the capture (and be refused or re-assigned), not call the assistant.
     */
    @Volatile
    var capturing: Boolean = false

    /** True for a key the capture screen must refuse. */
    fun isReserved(keyCode: Int): Boolean = keyCode in RESERVED

    /** True when [keyCode] can be saved as the assistant's button. */
    fun isAssignable(keyCode: Int): Boolean =
        keyCode != NONE && keyCode != CANCEL && !isReserved(keyCode)

    /**
     * `VOICE_ASSIST (231)`, `MEDIA_NEXT (87)`, `F1 (131)` — the button in words the driver can read
     * on the settings screen and in the log, with the number kept so a log line says exactly which
     * `keyCode` the unit sent.
     *
     * The table is for the buttons a wheel, a remote or an 올인원 is likely to send; every other code
     * is named by the platform itself (`KeyEvent.keyCodeToString`), and an unknown one keeps its
     * number alone.
     */
    fun label(keyCode: Int): String {
        if (keyCode == NONE || keyCode == 0) return "미지정"
        val name = NAMES[keyCode]
            ?: runCatching { KeyEvent.keyCodeToString(keyCode) }.getOrNull()
                ?.takeIf { it.isNotBlank() && it != "KEYCODE_UNKNOWN" }
                ?.removePrefix("KEYCODE_")
            ?: "KEYCODE_$keyCode"
        return "$name ($keyCode)"
    }

    /** The buttons this unit is likely to have, named as Android's own constants are. */
    private val NAMES: Map<Int, String> = mapOf(
        KeyEvent.KEYCODE_VOICE_ASSIST to "VOICE_ASSIST",
        KeyEvent.KEYCODE_ASSIST to "ASSIST",
        KeyEvent.KEYCODE_MEDIA_NEXT to "MEDIA_NEXT",
        KeyEvent.KEYCODE_MEDIA_PREVIOUS to "MEDIA_PREVIOUS",
        KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE to "MEDIA_PLAY_PAUSE",
        KeyEvent.KEYCODE_MEDIA_PLAY to "MEDIA_PLAY",
        KeyEvent.KEYCODE_MEDIA_PAUSE to "MEDIA_PAUSE",
        KeyEvent.KEYCODE_HEADSETHOOK to "HEADSETHOOK",
        KeyEvent.KEYCODE_SEARCH to "SEARCH",
        KeyEvent.KEYCODE_ENTER to "ENTER",
        KeyEvent.KEYCODE_SPACE to "SPACE",
        KeyEvent.KEYCODE_F1 to "F1",
        KeyEvent.KEYCODE_F2 to "F2",
        KeyEvent.KEYCODE_F3 to "F3",
        KeyEvent.KEYCODE_F4 to "F4",
        KeyEvent.KEYCODE_F5 to "F5",
        KeyEvent.KEYCODE_F6 to "F6",
        KeyEvent.KEYCODE_F7 to "F7",
        KeyEvent.KEYCODE_F8 to "F8",
        KeyEvent.KEYCODE_F9 to "F9",
        KeyEvent.KEYCODE_F10 to "F10",
        KeyEvent.KEYCODE_F11 to "F11",
        KeyEvent.KEYCODE_F12 to "F12",
        KeyEvent.KEYCODE_BUTTON_1 to "BUTTON_1",
        KeyEvent.KEYCODE_BUTTON_2 to "BUTTON_2",
        KeyEvent.KEYCODE_BUTTON_A to "BUTTON_A"
    )

    /**
     * True when [event] is the assigned button being pressed for the first time.
     *
     * `repeatCount == 0` is the whole rule that keeps a held key from starting a second turn; the
     * action is checked so a key-up (which every release sends) never triggers anything.
     */
    fun triggers(event: KeyEvent, assigned: Int): Boolean =
        assigned != NONE && assigned != 0 &&
            event.action == KeyEvent.ACTION_DOWN &&
            event.repeatCount == 0 &&
            event.keyCode == assigned

    /** The same test from the raw fields, for a caller that holds no `KeyEvent` (tests, the service). */
    fun triggers(action: Int, keyCode: Int, repeatCount: Int, assigned: Int): Boolean =
        assigned != NONE && assigned != 0 &&
            action == KeyEvent.ACTION_DOWN &&
            repeatCount == 0 &&
            keyCode == assigned
}
