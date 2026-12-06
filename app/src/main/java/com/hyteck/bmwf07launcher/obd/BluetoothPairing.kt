package com.hyteck.bmwf07launcher.obd

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.SystemClock
import androidx.core.content.ContextCompat

/**
 * v4.20 — classic pairing with PIN **1234**, answered by the launcher itself.
 *
 * ## Why this exists
 *
 * The `vLinker BM-Android` pairs with PIN `1234` (its manual says so), but this unit's `BT1731`
 * Bluetooth firmware fills `0000` into every pairing prompt by itself — the prompt the user never
 * gets to see. The attempt then fails with an authentication error and the device disappears from
 * the list, which is exactly what BimmerLink ran into.
 *
 * A platform-signed app can answer the pairing request instead of the system UI:
 *
 *  1. `createBond()` starts the pairing.
 *  2. The system sends `ACTION_PAIRING_REQUEST` as an **ordered** broadcast.
 *  3. This receiver is registered at priority 1000, so it runs before the system's own dialog
 *     handler: it types `1234` into the device ([setPin] / [setPasskey]), confirms, and calls
 *     `abortBroadcast()` so the `0000` default never reaches the adapter.
 *
 * The `setPin`/`setPasskey`/`setPairingConfirmation`/`removeBond` methods are hidden platform API,
 * reached through reflection: the APK is signed with the AOSP platform key and runs as
 * `android.uid.system`, which is exempt from the hidden-API blocklist, and BLUETOOTH_PRIVILEGED is
 * declared in the manifest. Every call still sits in try/catch — a firmware that ignores the
 * request must leave the launcher running, only unpaired.
 *
 * v5.17: every Bluetooth call below is made only after the settings screen asked for
 * `BLUETOOTH_SCAN`/`BLUETOOTH_CONNECT` (or the pre-12 location pair) and each one is wrapped in a
 * try/catch, so a firmware that still refuses degrades to "found nothing" / "pairing failed". The
 * suppression tells lint what the runtime already guarantees; the permission flow itself is
 * unchanged.
 */
@SuppressLint("MissingPermission")
class BluetoothPairing(
    private val context: Context,
    private val adapter: BluetoothAdapter,
    private val pin: String
) {

    private var receiver: BroadcastReceiver? = null

    /** The device the pairing request belongs to, so a stray request is not answered. */
    @Volatile
    private var expecting: String? = null

    /** True once the system let us answer a pairing prompt — used to explain a failed attempt. */
    @Volatile
    var pairingRequestSeen: Boolean = false
        private set

    private val discovered = LinkedHashMap<String, BluetoothDevice>()

    /** Registers the pairing and discovery receivers; [close] must always follow. */
    fun open() {
        if (receiver != null) return
        val filter = IntentFilter().apply {
            addAction(ACTION_PAIRING_REQUEST)
            addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
            addAction(BluetoothDevice.ACTION_FOUND)
            addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED)
            priority = 1000
        }
        val newReceiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                val abort = try {
                    handle(intent)
                } catch (t: Throwable) {
                    ObdLog.add("페어링 수신 처리 실패 (${t.javaClass.simpleName})")
                    false
                }
                if (abort) {
                    try {
                        // Only reaches the ordered receivers; a no-op for a normal broadcast. This
                        // is what stops the system/firmware from typing its own 0000.
                        abortBroadcast()
                    } catch (e: Exception) {
                        ObdLog.add("abortBroadcast 불가 (${e.javaClass.simpleName})")
                    }
                }
            }
        }
        try {
            ContextCompat.registerReceiver(
                context,
                newReceiver,
                filter,
                ContextCompat.RECEIVER_EXPORTED
            )
            receiver = newReceiver
        } catch (e: Exception) {
            ObdLog.add("페어링 수신기를 등록하지 못했습니다 (${e.javaClass.simpleName})")
        }
    }

    fun close() {
        val current = receiver ?: return
        try {
            context.unregisterReceiver(current)
        } catch (e: Exception) {
            // already gone
        }
        receiver = null
        expecting = null
        discovered.clear()
    }

    /** Returns true when the broadcast must be aborted (a pairing request we answered). */
    private fun handle(intent: Intent): Boolean {
        when (intent.action) {
            ACTION_PAIRING_REQUEST -> return onPairingRequest(intent)

            BluetoothDevice.ACTION_BOND_STATE_CHANGED -> {
                val device = deviceOf(intent) ?: return false
                val state = intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, -1)
                val reason = intent.getIntExtra(EXTRA_REASON, -1)
                ObdLog.add(
                    "페어링 상태 ${device.address} → ${bondName(state)} (reason=$reason)"
                )
            }

            BluetoothDevice.ACTION_FOUND -> {
                val device = deviceOf(intent) ?: return false
                val name = try {
                    device.name
                } catch (e: Exception) {
                    null
                }
                if (ObdNames.score(name) > 0 || ObdNames.isClassic(name)) {
                    discovered[device.address] = device
                    ObdLog.add("Classic: 발견 ${name ?: "이름 없음"} (${device.address})")
                }
            }
        }
        return false
    }

    /**
     * Types the PIN and confirms before the system UI does anything.
     *
     * `abortBroadcast()` is what makes the difference: the ordered broadcast never reaches the
     * firmware's own handler, so the hard-coded `0000` is not typed at all.
     */
    private fun onPairingRequest(intent: Intent): Boolean {
        val device = deviceOf(intent) ?: return false
        val variant = intent.getIntExtra(EXTRA_PAIRING_VARIANT, -1)
        val expected = expecting
        if (expected != null && expected != device.address) {
            ObdLog.add("페어링 요청 무시: 다른 기기 ${device.address}")
            return false
        }
        pairingRequestSeen = true
        ObdLog.add("페어링 요청 ${device.address} variant=$variant → PIN $pin")

        val answered = when (variant) {
            PAIRING_VARIANT_PIN -> setPin(device, pin)
            PAIRING_VARIANT_PASSKEY -> setPasskey(device, pin.toIntOrNull() ?: 1234)
            PAIRING_VARIANT_CONSENT, PAIRING_VARIANT_DISPLAY_PASSKEY -> true
            PAIRING_VARIANT_PIN_16_DIGITS -> setPin(device, pin)
            else -> setPin(device, pin)
        }
        val confirmed = confirm(device)
        ObdLog.add("페어링 응답 setPin=$answered confirm=$confirmed")
        return true
    }

    // -------------------------------------------------------------- discovery

    /**
     * Finds the classic adapter: an already paired vLinker first, otherwise a 20 s discovery.
     * Discovery results are collected by the receiver registered in [open].
     */
    fun findClassicDevice(timeoutMs: Long): BluetoothDevice? {
        val bonded = try {
            adapter.bondedDevices.orEmpty()
        } catch (e: Exception) {
            emptySet()
        }
        val bondedMatch = bonded
            .filter { ObdNames.score(safeName(it)) > 0 || ObdNames.isClassic(safeName(it)) }
            .maxByOrNull { ObdNames.score(safeName(it)) }
        if (bondedMatch != null) {
            ObdLog.add("Classic: 저장된 기기 ${safeName(bondedMatch)} (${bondedMatch.address})")
            return bondedMatch
        }

        discovered.clear()
        ObdLog.add("Classic: vLinker 검색 중… (${timeoutMs / 1000}초)")
        val started = try {
            adapter.startDiscovery()
        } catch (e: Exception) {
            ObdLog.add("Classic: 검색을 시작하지 못했습니다 (${e.javaClass.simpleName})")
            false
        }
        if (started) {
            val deadline = SystemClock.elapsedRealtime() + timeoutMs
            while (SystemClock.elapsedRealtime() < deadline) {
                if (discovered.isNotEmpty()) break
                try {
                    Thread.sleep(250)
                } catch (e: InterruptedException) {
                    Thread.currentThread().interrupt()
                    break
                }
            }
            try {
                adapter.cancelDiscovery()
            } catch (e: Exception) {
                // not running
            }
        }
        return discovered.values.maxByOrNull { ObdNames.score(safeName(it)) }
    }

    // ------------------------------------------------------------------ bond

    /**
     * Bonds [device] and waits for the result. The pairing request itself is answered by the
     * receiver; this only starts it and reports what the stack decided.
     */
    fun pair(device: BluetoothDevice, timeoutMs: Long): Boolean {
        if (device.bondState == BluetoothDevice.BOND_BONDED) {
            ObdLog.add("Classic: 이미 페어링된 기기입니다")
            return true
        }
        expecting = device.address
        pairingRequestSeen = false
        ObdLog.add("Classic: ${safeName(device) ?: device.address} 페어링 시작 (PIN $pin)")
        val started = try {
            device.createBond()
        } catch (e: Exception) {
            ObdLog.add("Classic: createBond 실패 (${e.javaClass.simpleName})")
            false
        }
        if (!started) {
            ObdLog.add("Classic: createBond가 시작되지 않았습니다")
            return false
        }
        val began = SystemClock.elapsedRealtime()
        var bondingSeen = false
        while (SystemClock.elapsedRealtime() - began < timeoutMs) {
            when (device.bondState) {
                BluetoothDevice.BOND_BONDED -> {
                    ObdLog.add("Classic: 페어링 성공")
                    return true
                }

                BluetoothDevice.BOND_BONDING -> bondingSeen = true

                BluetoothDevice.BOND_NONE -> {
                    // A failed attempt lands here again. A dongle that never even went to
                    // BOND_BONDING (8 s of nothing) is treated the same way.
                    val silent = SystemClock.elapsedRealtime() - began > 8_000
                    if (bondingSeen || silent) {
                        ObdLog.add(
                            if (pairingRequestSeen) {
                                "Classic: 페어링 실패 — PIN $pin 이 거절되었습니다"
                            } else {
                                "Classic: 페어링 실패 — 페어링 요청이 오지 않았습니다" +
                                    " (이 올인원이 0000을 먼저 넣었을 수 있습니다)"
                            }
                        )
                        return false
                    }
                }
            }
            try {
                Thread.sleep(300)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                return false
            }
        }
        ObdLog.add("Classic: 페어링 시간 초과")
        return false
    }

    /** Removes a half-made bond so the next attempt starts clean. */
    fun forget(device: BluetoothDevice) {
        try {
            val method = device.javaClass.getMethod("removeBond")
            method.invoke(device)
            ObdLog.add("Classic: 기존 페어링을 제거했습니다")
        } catch (t: Throwable) {
            ObdLog.add("Classic: 페어링 제거 실패 (${t.javaClass.simpleName})")
        }
    }

    // ------------------------------------------------------------- reflection

    private fun setPin(device: BluetoothDevice, pin: String): Boolean =
        invoke(device, "setPin", arrayOf(pin.toByteArray(Charsets.UTF_8)), arrayOf(ByteArray::class.java))

    private fun setPasskey(device: BluetoothDevice, key: Int): Boolean =
        invoke(
            device,
            "setPasskey",
            arrayOf(key),
            arrayOf(Int::class.javaPrimitiveType!!)
        )

    private fun confirm(device: BluetoothDevice): Boolean =
        invoke(
            device,
            "setPairingConfirmation",
            arrayOf(true),
            arrayOf(Boolean::class.javaPrimitiveType!!)
        )

    private fun invoke(
        device: BluetoothDevice,
        method: String,
        args: Array<Any>,
        types: Array<Class<*>>
    ): Boolean {
        return try {
            val target = device.javaClass.getMethod(method, *types)
            val result = target.invoke(device, *args)
            result as? Boolean ?: true
        } catch (t: Throwable) {
            ObdLog.add("$method 호출 실패 (${t.javaClass.simpleName})")
            false
        }
    }

    // ------------------------------------------------------------------ misc

    private fun deviceOf(intent: Intent): BluetoothDevice? {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun safeName(device: BluetoothDevice): String? = try {
        device.name
    } catch (e: Exception) {
        null
    }

    private fun bondName(state: Int): String = when (state) {
        BluetoothDevice.BOND_NONE -> "해제"
        BluetoothDevice.BOND_BONDING -> "진행 중"
        BluetoothDevice.BOND_BONDED -> "완료"
        else -> state.toString()
    }

    companion object {
        /** Sent as an ordered broadcast when a device asks for a PIN or passkey. */
        private const val ACTION_PAIRING_REQUEST = "android.bluetooth.device.action.PAIRING_REQUEST"
        private const val EXTRA_PAIRING_VARIANT = "android.bluetooth.device.extra.PAIRING_VARIANT"
        private const val EXTRA_REASON = "android.bluetooth.device.extra.REASON"

        private const val PAIRING_VARIANT_PIN = 0
        private const val PAIRING_VARIANT_PASSKEY = 1
        private const val PAIRING_VARIANT_CONSENT = 2
        private const val PAIRING_VARIANT_DISPLAY_PASSKEY = 3
        private const val PAIRING_VARIANT_PIN_16_DIGITS = 4
    }
}
