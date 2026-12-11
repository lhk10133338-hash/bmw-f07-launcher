package com.hyteck.bmwf07launcher.mcu

import android.os.IBinder
import android.os.Parcel

/**
 * v5.24 (2026-12-07) — the 올인원's own values, kept live.
 *
 * The v5.23 press proved the two services and the exact getters behind them:
 *
 *  - `com.ts.tsspeechlib.car.TsCarService` → `ITsSpeechCar`: `GetSpeed`, `GetOilLeftOver`,
 *    `GetTotalKilometers`, `GetLeftTurnSignal`, `GetRightTurnSignal`, `GetEmergency`,
 *    `GetCarDoorInfo`;
 *  - `com.ts.tsspeechlib.function.TsFunctionService` → `ITsSpeechFunction`: `getCurrentVolume`
 *    (28), `getMaxVolume` (30), `isVolumeMute` (false), `isBackCar` (0), `isIllOn` (0).
 *
 * A press answers once. This file is the part that can be checked without the car: which methods
 * are read, how one poll is spoken to a binder, and what the answers mean for the HUD —
 *
 *  - [hybridSpeed]: the unit's speed when it moves, the vLinker's when it does not ([McuLiveState.speed]
 *    on the parked car is `0`, and a `0` from the unit must never hide a moving vLinker);
 *  - [gearWithReverse]: `R` the moment `isBackCar == 1`, before the OBD adapter has an answer;
 *  - [volumeText]: `VOL 28/30`, `MUTE`, or nothing at all when the unit has not said;
 *  - the turn signals, the hazard and the doors as three words the HUD can print.
 *
 * [McuLiveClient] beside it is the Android half: binding, the poll thread, the DEX read that is
 * done once, and the state the screens read. Nothing here writes to the car — every method in
 * [McuLiveValue] is a getter, and a value that is not in that list is never transacted.
 */

/** The car service's interface, as the unit's own DEX names it (v5.22/v5.23). */
internal const val MCU_CAR_INTERFACE = "com.ts.tsspeechlib.car.ITsSpeechCar"

/** The function service's interface: volume, mute, reverse, illumination. */
internal const val MCU_FUNCTION_INTERFACE = "com.ts.tsspeechlib.function.ITsSpeechFunction"

/** The package that owns both services and the interfaces. */
internal const val MCU_UNIT_PACKAGE = "com.ts.MainUI"

/** The unit's own client, which also carries the interfaces (read when MainUI's APK has neither). */
internal const val MCU_CLIENT_PACKAGE = "com.ts.car.client"

internal const val MCU_CAR_SERVICE = "com.ts.tsspeechlib.car.TsCarService"
internal const val MCU_FUNCTION_SERVICE = "com.ts.tsspeechlib.function.TsFunctionService"

/**
 * The one list of what this client reads: an enum entry is a value, an interface and the method
 * that carries it. Nothing outside it is ever called — no setter, no command, no method with a
 * parameter — because the whole purpose of the client is to look at a moving car.
 */
internal enum class McuLiveValue(val iface: String, val method: String, val fast: Boolean) {
    /** The needle's own value: asked on every tick (v5.25). */
    SPEED(MCU_CAR_INTERFACE, "GetSpeed", fast = true),
    /** Changes with the tank, not with the road: once a second is more than enough (v5.25). */
    OIL_LEFT_OVER(MCU_CAR_INTERFACE, "GetOilLeftOver", fast = false),
    TOTAL_KILOMETERS(MCU_CAR_INTERFACE, "GetTotalKilometers", fast = false),
    LEFT_TURN_SIGNAL(MCU_CAR_INTERFACE, "GetLeftTurnSignal", fast = true),
    RIGHT_TURN_SIGNAL(MCU_CAR_INTERFACE, "GetRightTurnSignal", fast = true),
    EMERGENCY(MCU_CAR_INTERFACE, "GetEmergency", fast = true),
    CAR_DOOR_INFO(MCU_CAR_INTERFACE, "GetCarDoorInfo", fast = false),
    CURRENT_VOLUME(MCU_FUNCTION_INTERFACE, "getCurrentVolume", fast = true),
    MAX_VOLUME(MCU_FUNCTION_INTERFACE, "getMaxVolume", fast = false),
    VOLUME_MUTE(MCU_FUNCTION_INTERFACE, "isVolumeMute", fast = true),
    BACK_CAR(MCU_FUNCTION_INTERFACE, "isBackCar", fast = true),
    ILLUMINATION_ON(MCU_FUNCTION_INTERFACE, "isIllOn", fast = false);

    /** True for the values the function service carries, so a poll asks each binder only its own. */
    val fromFunction: Boolean get() = iface == MCU_FUNCTION_INTERFACE

    companion object {
        /**
         * v5.25 — what one tick asks.
         *
         * The user's report on v5.24 was that the cluster still lagged the car. Twelve `transact`s
         * on every 120 ms tick is twelve binder round trips a tick, and half of them answer values
         * that cannot change between two ticks (the odometer, the tank, the volume ceiling, the
         * illumination state). They are asked on every [SLOW_EVERY_TICKS]th tick instead, so the
         * speed — the one value the needle is drawn from — is asked first and alone in the fast
         * path.
         */
        fun valuesForTick(tick: Int, everySlow: Int = SLOW_EVERY_TICKS): Set<McuLiveValue> {
            val slowDue = everySlow <= 1 || tick % everySlow == 0
            return values().filterTo(LinkedHashSet()) { it.fast || slowDue }
        }

        /** One slow value per second at the client's 120 ms tick. */
        const val SLOW_EVERY_TICKS = 8
    }
}

/**
 * One interface's methods, resolved against its DEX once: the value, the method and the code its
 * `TRANSACTION_` constant folded to. A method the unit does not declare (or one without a number)
 * is in [missing] instead, so the settings line can say what was not available.
 */
internal class McuLivePlan(
    val interfaceName: String,
    val values: List<Pair<McuLiveValue, McuAidlMethod>>,
    val missing: List<McuLiveValue> = emptyList()
) {
    /** The number of the [value]'s method, or null when this plan does not carry it. */
    fun transactionOf(value: McuLiveValue): Int? =
        values.firstOrNull { it.first == value }?.second?.transaction
}

/**
 * One answer of the unit, as the three screens want it. Every field may be unread: the HUD draws
 * `--` for anything the unit has not said yet, and the volume readout is simply absent.
 *
 * [updatedAt] is `SystemClock.elapsedRealtime()` of the poll that filled this state, so a stale
 * answer can be told from a live one.
 */
internal data class McuLiveState(
    val carBound: Boolean = false,
    val functionBound: Boolean = false,
    /** `GetSpeed` — km/h as the unit's own CAN path reports it. */
    val speed: Int? = null,
    /** `GetOilLeftOver` — the oil life the unit keeps, as its own number. */
    val oilLeftOver: Int? = null,
    /** `GetTotalKilometers` — the odometer the unit keeps (km). */
    val totalKilometers: Int? = null,
    val leftTurn: Boolean = false,
    val rightTurn: Boolean = false,
    val hazard: Boolean = false,
    /** `GetCarDoorInfo` as it answered: any non-zero element is an open door. */
    val doors: List<Int> = emptyList(),
    val volume: Int? = null,
    val maxVolume: Int? = null,
    /** `isVolumeMute`; null until it has answered. */
    val mute: Boolean? = null,
    /** `isBackCar` — 1 while the reverse camera is engaged. */
    val backCar: Int? = null,
    /** `isIllOn` — the unit's illumination state, kept for the settings line. */
    val illOn: Int? = null,
    val updatedAt: Long = 0L,
    /** Why nothing is flowing: a refused bind, a dead binder, a DEX without the interface. */
    val note: String = ""
) {
    /** True when at least one of the two services answered. */
    val connected: Boolean get() = carBound || functionBound

    /** A door is open when the unit's array carries any non-zero element. */
    val doorOpen: Boolean get() = doors.any { it != 0 }

    /** `VOL 28/30`, `MUTE`, or null when the unit has not said. */
    val volumeText: String? get() = volumeText(volume, maxVolume, mute)

    /**
     * v5.39 — `GetCarDoorInfo` exactly as it answered, for the settings screen: `doors=[0,0,0,0,0,0]`.
     *
     * The door card maps the array by slot ([com.hyteck.bmwf07launcher.ui.doorsFrom]), and the
     * only way to be sure the unit uses the same order is to open one door at a time in the car
     * and read this line: the slot that turns non-zero is that opening. Nothing is interpreted
     * here — the array is printed as it came.
     */
    val doorArrayText: String
        get() = if (doors.isEmpty()) "doors=--" else "doors=[" + doors.joinToString(",") + "]"

    /**
     * The HUD's own words for this state, in the order the home card prints them: the volume first
     * (it is the value the user changes most), then the road's signals, then the doors.
     *
     * Only [connected] states produce anything: a dead channel must leave the card as it was.
     */
    val items: List<String>
        get() {
            if (!connected) return emptyList()
            val out = ArrayList<String>(4)
            volumeText?.let { out.add(it) }
            when {
                hazard -> out.add("HAZARD")
                else -> {
                    if (leftTurn) out.add("TURN L")
                    if (rightTurn) out.add("TURN R")
                }
            }
            if (doorOpen) out.add("DOOR")
            return out
        }

    /**
     * One line for the settings screen — the four values the brief names, always four, with `--`
     * where the unit has not answered, so the line does not change shape between polls.
     */
    fun statusLine(now: Long = android.os.SystemClock.elapsedRealtime()): String {
        val head = when {
            connected && updatedAt > 0L ->
                if (now - updatedAt > STALE_MS) "연결됨 (값 멈춤)" else "연결됨"
            connected -> "연결됨"
            note.isNotBlank() -> note
            else -> "대기"
        }
        val volume = if (mute == true) "MUTE" else {
            "${this.volume?.toString() ?: "--"}/${maxVolume?.toString() ?: "--"}"
        }
        val reverse = when (backCar) {
            null -> "--"
            else -> if (backCar == 1) "1" else "0"
        }
        val door = if (doors.isEmpty()) "--" else if (doorOpen) "열림" else "닫힘"
        val signals = when {
            hazard -> " · 비상"
            leftTurn && rightTurn -> " · 좌우"
            leftTurn -> " · 좌깜빡이"
            rightTurn -> " · 우깜빡이"
            else -> ""
        }
        return "올인원 실시간: $head · 속도 ${speed?.toString() ?: "--"} · " +
            "볼륨 $volume · 후진 $reverse · 도어 $door$signals"
    }

    /** True when two states carry the same values — [updatedAt] alone does not count. */
    fun sameValuesAs(other: McuLiveState): Boolean = copy(updatedAt = 0L) == other.copy(updatedAt = 0L)

    companion object {
        /** An answer older than this is a stopped channel rather than a live one. */
        const val STALE_MS = 3_000L
    }
}

/**
 * Plans for the two interfaces the brief names, from whatever the DEX walk found.
 *
 * An interface the unit does not declare is left out (with its values in [McuLivePlan.missing]),
 * and a value whose method the DEX declares with a parameter, without a `TRANSACTION_` number or
 * with a return type a plain parcel cannot read is never called — it is listed as missing instead.
 */
internal fun mcuPlans(found: List<McuAidlInterface>): List<McuLivePlan> {
    val out = ArrayList<McuLivePlan>(2)
    for (interfaceName in listOf(MCU_CAR_INTERFACE, MCU_FUNCTION_INTERFACE)) {
        val declared = McuLiveValue.values().filter { it.iface == interfaceName }
        if (declared.isEmpty()) continue
        val iface = found.firstOrNull { it.name == interfaceName }
        val byName = iface?.methods?.associateBy { it.name }.orEmpty()
        val values = ArrayList<Pair<McuLiveValue, McuAidlMethod>>(declared.size)
        val missing = ArrayList<McuLiveValue>()
        for (value in declared) {
            val method = byName[value.method]
            when {
                method == null -> missing.add(value)
                method.transaction == null -> missing.add(value)
                method.params.isNotEmpty() -> missing.add(value)
                method.ret !in READABLE_TYPES -> missing.add(value)
                else -> values.add(value to method)
            }
        }
        if (values.isNotEmpty()) out.add(McuLivePlan(interfaceName, values, missing))
    }
    return out
}

/** The return types one plain `Parcel` reply can be read as, without a class loader. */
private val READABLE_TYPES = setOf("int", "long", "short", "byte", "boolean", "int[]")

/**
 * One poll: every method of [plan] transacted once on [binder], by the number its `$Stub` carries.
 *
 * A value that does not answer is left out of the map; a binder that has gone away throws
 * (`DeadObjectException`), which is how the caller learns to unbind and start again. Nothing is
 * written: the only parcel contents are the interface token and the code.
 */
internal fun mcuPoll(
    binder: IBinder,
    plan: McuLivePlan,
    only: Set<McuLiveValue>? = null
): Map<McuLiveValue, Any?> {
    val out = HashMap<McuLiveValue, Any?>(plan.values.size)
    for ((value, method) in plan.values) {
        if (only != null && value !in only) continue
        val code = method.transaction ?: continue
        out[value] = mcuTransact(binder, plan.interfaceName, method, code)
    }
    return out
}

/** One `transact`, read as the type the DEX declared for it. Null when the method has no value. */
private fun mcuTransact(
    binder: IBinder,
    descriptor: String,
    method: McuAidlMethod,
    code: Int
): Any? {
    val data = Parcel.obtain()
    val reply = Parcel.obtain()
    try {
        data.writeInterfaceToken(descriptor)
        if (!binder.transact(code, data, reply, 0)) return null
        // The unit's own `Stub` writes the exception code first, exactly as the AIDL compiler's
        // generated code does; a refusal arrives here as a throw.
        reply.readException()
        if (reply.dataAvail() <= 0) return null
        return when (method.ret) {
            "int", "short", "byte" -> reply.readInt()
            "long" -> reply.readLong()
            "boolean" -> reply.readInt() != 0
            "int[]" -> reply.createIntArray()
            else -> null
        }
    } finally {
        runCatching { data.recycle() }
        runCatching { reply.recycle() }
    }
}

/**
 * The unit's speed when it moves; the vLinker's when it does not.
 *
 * A parked unit answers `0` and a moving one answers the CAN speed. So the unit is preferred only
 * while it is above zero: `0` with a vLinker value means the OBD adapter is the one that can still
 * see the car (a unit whose CAN link is asleep), and `0` with no vLinker value is simply a parked
 * car — `0`, not `--`.
 */
internal fun hybridSpeed(unit: Int?, vlinker: Int?): Int? = when {
    unit != null && unit > 0 -> unit
    vlinker != null -> vlinker
    else -> unit
}

/**
 * The gear the screens should show: `R` the moment the unit says the reverse camera is engaged,
 * whatever the transmission has reported so far. `isBackCar` is the unit's own switch, so it is
 * true before the OBD adapter has answered a single frame.
 */
internal fun gearWithReverse(gear: String?, backCar: Int?): String? =
    if (backCar == 1) "R" else gear

/**
 * `VOL 28/30` with both numbers the unit reports, `VOL 28` when only the level arrived, `MUTE`
 * when the unit is muted, and null when it has said nothing yet.
 */
internal fun volumeText(volume: Int?, maxVolume: Int?, mute: Boolean?): String? = when {
    mute == true -> "MUTE"
    volume == null -> null
    maxVolume != null && maxVolume > 0 -> "VOL $volume/$maxVolume"
    else -> "VOL $volume"
}

/** The int a value was read as, whatever width the DEX declared for it. */
internal fun intOf(answer: Any?): Int? = when (answer) {
    is Int -> answer
    is Long -> answer.toInt()
    is Short -> answer.toInt()
    is Byte -> answer.toInt()
    is Boolean -> if (answer) 1 else 0
    else -> null
}

/** The boolean a value was read as: the unit mixes `boolean` and `int` for its own flags. */
internal fun booleanOf(answer: Any?): Boolean? = when (answer) {
    is Boolean -> answer
    is Int -> answer != 0
    is Long -> answer != 0L
    else -> null
}

/** The int array a value was read as (`GetCarDoorInfo`). */
internal fun intArrayOf(answer: Any?): List<Int>? = (answer as? IntArray)?.toList()

/**
 * This state with one poll's answers folded in.
 *
 * A value that answered replaces the old one; a value that did not keeps what it had, so one
 * missed getter does not blank a number that was already on the screen. The connection flags come
 * from the bind that is polling, never from the answers.
 */
internal fun McuLiveState.merged(
    answers: Map<McuLiveValue, Any?>,
    carBound: Boolean,
    functionBound: Boolean,
    updatedAt: Long
): McuLiveState {
    fun answer(value: McuLiveValue) = answers[value]

    return copy(
        carBound = carBound,
        functionBound = functionBound,
        speed = intOf(answer(McuLiveValue.SPEED)) ?: speed,
        oilLeftOver = intOf(answer(McuLiveValue.OIL_LEFT_OVER)) ?: oilLeftOver,
        totalKilometers = intOf(answer(McuLiveValue.TOTAL_KILOMETERS)) ?: totalKilometers,
        leftTurn = booleanOf(answer(McuLiveValue.LEFT_TURN_SIGNAL)) ?: leftTurn,
        rightTurn = booleanOf(answer(McuLiveValue.RIGHT_TURN_SIGNAL)) ?: rightTurn,
        hazard = booleanOf(answer(McuLiveValue.EMERGENCY)) ?: hazard,
        doors = intArrayOf(answer(McuLiveValue.CAR_DOOR_INFO)) ?: doors,
        volume = intOf(answer(McuLiveValue.CURRENT_VOLUME)) ?: volume,
        maxVolume = intOf(answer(McuLiveValue.MAX_VOLUME)) ?: maxVolume,
        mute = booleanOf(answer(McuLiveValue.VOLUME_MUTE)) ?: mute,
        backCar = intOf(answer(McuLiveValue.BACK_CAR)) ?: backCar,
        illOn = intOf(answer(McuLiveValue.ILLUMINATION_ON)) ?: illOn,
        updatedAt = updatedAt,
        note = ""
    )
}

/**
 * The interface's own method list as one line, so a saved log can say which codes this build read
 * without the whole DEX report.
 */
internal fun McuLivePlan.describe(): String {
    val items = values.joinToString(", ") { (value, method) ->
        "${value.method}:${McuAidl.short(method.ret)}#${method.transaction}"
    }
    val rest = if (missing.isEmpty()) "" else " · 없음 " +
        missing.joinToString(", ") { it.method }
    return "${interfaceName.substringAfterLast('.')} $items$rest".trim()
}

/** `com.ts.tsspeechlib.car.ITsSpeechCar` → `ITsSpeechCar`. */
internal fun shortInterface(name: String): String = name.substringAfterLast('.')
