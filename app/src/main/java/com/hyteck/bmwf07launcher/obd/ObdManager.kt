package com.hyteck.bmwf07launcher.obd

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.hyteck.bmwf07launcher.data.Settings
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * v4.20 — one OBD session for the whole launcher.
 *
 * ## Threading
 *
 * A single thread named `MN-OBD` owns the adapter: it scans, pairs, opens the GATT/RFCOMM link,
 * runs the ELM327 handshake and polls the car. Nothing in here is called on the UI thread and no
 * Bluetooth call is made from it, which is what keeps the v4.19 ANR fix intact — the panes, the
 * media session chain and the HUD never wait for a dongle.
 *
 * The UI talks to this class through three one-way doors:
 *
 *  - [requestBle] / [requestClassic] / [requestAuto] — queued commands, taken between polls;
 *  - [disconnect] — the same queue, plus an immediate phase change so the screen answers at once;
 *  - [addListener] — immutable [ObdStatus] snapshots posted to the main thread.
 *
 * ## Which link is tried
 *
 * [requestAuto] (also the boot path) tries **BLE first**: the `vLinker BM-IOS`/`BM+` needs no
 * pairing, so it steps around this unit's `0000`-only pairing firmware. Only when no BLE adapter
 * answers does it fall back to the classic `vLinker BM-Android` with the forced PIN 1234.
 *
 * ## Retry
 *
 * While OBD is enabled the manager keeps trying on its own: 5 s, 10 s, 20 s, then every 30 s. A
 * user who pressed [disconnect] pauses that loop until they ask for a connection again.
 */
class ObdManager private constructor(context: Context) {

    private val app: Context = context.applicationContext
    private val settings = Settings(app)
    private val main = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArrayList<(ObdStatus) -> Unit>()
    private val queue = LinkedBlockingQueue<Cmd>()

    @Volatile
    private var status = ObdStatus()

    @Volatile
    private var running = false

    @Volatile
    private var autoPaused = false

    private var thread: Thread? = null

    private var link: ObdLink? = null
    private var elm: Elm327? = null

    /** Last values, kept across a `NO DATA` cycle so a sleeping bus does not blank the HUD. */
    private var lastVoltage: Double? = null
    private var lastCoolant: Int? = null
    private var lastRpm: Int? = null
    private var lastSpeed: Int? = null
    private var lastIntake: Int? = null
    private var lastIdentity: String? = null

    /** Last time listeners were told anything; a quiet value is re-sent every few seconds. */
    @Volatile
    private var lastPublishAt = 0L

    // ------------------------------------------------------------------ public

    fun start() = startInternal(resumeAuto = true)

    /**
     * A fresh start (boot, or the settings switch) also lifts a previous manual "연결 해제";
     * a [disconnect] command must not, or it would resume the retry loop it just stopped.
     */
    private fun startInternal(resumeAuto: Boolean) {
        if (resumeAuto) autoPaused = false
        if (running) return
        running = true
        ObdLog.add("OBD 관리자 시작")
        thread = Thread({ workerLoop() }, "MN-OBD").apply {
            isDaemon = true
            priority = Thread.NORM_PRIORITY
            start()
        }
    }

    fun stop() {
        if (!running) return
        running = false
        queue.clear()
        // The worker notices within one poll (<= ~400 ms) and closes the link itself.
    }

    fun addListener(listener: (ObdStatus) -> Unit) {
        // The settings screen adds the same lambda on every onResume; never stack duplicates.
        if (!listeners.contains(listener)) listeners.add(listener)
        main.post { if (running) listener(status) }
    }

    fun removeListener(listener: (ObdStatus) -> Unit) {
        listeners.remove(listener)
    }

    fun statusNow(): ObdStatus = status

    fun requestAuto() = request(Cmd.AUTO)

    fun requestBle() = request(Cmd.BLE)

    fun requestClassic() = request(Cmd.CLASSIC)

    fun disconnect() {
        autoPaused = true
        publish(
            status.copy(
                phase = ObdPhase.OFF,
                transport = null,
                message = "연결을 해제했습니다"
            )
        )
        request(Cmd.DISCONNECT)
    }

    private fun request(cmd: Cmd) {
        if (cmd != Cmd.DISCONNECT) autoPaused = false
        startInternal(resumeAuto = false)
        queue.clear()
        queue.offer(cmd)
    }

    // ------------------------------------------------------------------ worker

    private fun workerLoop() {
        var nextAuto = 0L
        var backoff = 5_000L
        while (running) {
            val cmd = try {
                queue.poll(400, TimeUnit.MILLISECONDS)
            } catch (e: InterruptedException) {
                null
            }
            if (cmd != null) {
                when (cmd) {
                    Cmd.DISCONNECT -> {
                        closeLink("연결 해제")
                        nextAuto = 0L
                        backoff = 5_000L
                    }

                    Cmd.BLE -> {
                        closeLink(null)
                        if (attempt(forceBle = true)) backoff = 5_000L
                        nextAuto = SystemClock.elapsedRealtime() + backoff
                    }

                    Cmd.CLASSIC -> {
                        closeLink(null)
                        if (attempt(forceBle = false)) backoff = 5_000L
                        nextAuto = SystemClock.elapsedRealtime() + backoff
                    }

                    Cmd.AUTO -> {
                        closeLink(null)
                        if (attempt(forceBle = null)) backoff = 5_000L
                        nextAuto = SystemClock.elapsedRealtime() + backoff
                    }
                }
                continue
            }

            if (!settings.obdEnabled) {
                if (link != null) {
                    closeLink("설정에서 OBD 연결을 껐습니다")
                } else if (status.phase != ObdPhase.OFF) {
                    publish(ObdStatus(phase = ObdPhase.OFF, message = "설정에서 OBD 연결을 껐습니다"))
                }
                quietSleep(1_000)
                continue
            }

            if (link != null && elm != null) {
                if (!pollOnce()) {
                    closeLink("연결이 끊겨 다시 시도합니다")
                    nextAuto = SystemClock.elapsedRealtime() + backoff
                    backoff = (backoff * 2).coerceAtMost(MAX_BACKOFF_MS)
                }
                continue
            }

            if (autoPaused) {
                quietSleep(1_000)
                continue
            }

            if (SystemClock.elapsedRealtime() >= nextAuto) {
                if (!attempt(forceBle = null)) {
                    nextAuto = SystemClock.elapsedRealtime() + backoff
                    backoff = (backoff * 2).coerceAtMost(MAX_BACKOFF_MS)
                    ObdLog.add("다음 연결 시도까지 ${backoff / 1000}초")
                }
            }
        }
        closeLink("종료")
        ObdLog.add("OBD 관리자 종료")
    }

    /** One connection attempt. Returns true when a session is up and already read once. */
    private fun attempt(forceBle: Boolean?): Boolean {
        val adapter = bluetoothAdapter()
        if (adapter == null) {
            fail("이 기기에서 블루투스를 열 수 없습니다")
            return false
        }
        if (!isEnabled(adapter)) {
            enable(adapter)
        }
        if (!isEnabled(adapter)) {
            fail("블루투스가 꺼져 있습니다")
            return false
        }

        if (forceBle != false) {
            publish(
                status.copy(
                    phase = ObdPhase.SCANNING,
                    message = "BLE vLinker 검색 중",
                    transport = null
                )
            )
            val ble = BleLink(app, adapter)
            publish(status.copy(phase = ObdPhase.CONNECTING, message = "BLE 연결 중"))
            if (ble.open()) {
                if (startSession(ble, "BLE")) return true
                ble.close()
            } else {
                ObdLog.add("BLE 경로 실패")
            }
            if (forceBle == true) {
                fail("BLE 연결에 실패했습니다")
                return false
            }
        }

        publish(
            status.copy(
                phase = ObdPhase.SCANNING,
                message = "Classic vLinker 검색 중",
                transport = null
            )
        )
        val pairing = BluetoothPairing(app, adapter, PAIRING_PIN)
        pairing.open()
        try {
            val device = savedClassicDevice(adapter) ?: pairing.findClassicDevice(20_000)
            if (device == null) {
                fail("vLinker를 찾지 못했습니다 (시동을 켜고 어댑터를 꽂아 주세요)")
                return false
            }
            val name = safeName(device)
            if (device.bondState != BluetoothDevice.BOND_BONDED) {
                publish(
                    status.copy(
                        phase = ObdPhase.PAIRING,
                        adapterName = name,
                        adapterAddress = device.address,
                        message = "PIN $PAIRING_PIN 로 페어링 중"
                    )
                )
                if (!pairing.pair(device, 25_000)) {
                    fail("페어링에 실패했습니다 (PIN $PAIRING_PIN). BLE 연결을 써 보세요")
                    return false
                }
                // The SDP record is published a moment after the bond completes.
                quietSleep(500)
            }
            publish(
                status.copy(
                    phase = ObdPhase.CONNECTING,
                    adapterName = name,
                    adapterAddress = device.address,
                    message = "Classic SPP 연결 중"
                )
            )
            val classic = ClassicLink(adapter, device.address, name)
            if (!classic.open()) {
                fail("Classic 연결에 실패했습니다")
                return false
            }
            if (startSession(classic, "Classic SPP")) return true
            classic.close()
        } finally {
            pairing.close()
        }
        fail("어댑터가 응답하지 않습니다")
        return false
    }

    /** ELM327 handshake, saved adapter, first reading. */
    private fun startSession(candidate: ObdLink, transportLabel: String): Boolean {
        publish(
            status.copy(
                phase = ObdPhase.CONNECTING,
                transport = transportLabel,
                adapterName = candidate.deviceName,
                adapterAddress = candidate.deviceAddress,
                message = "$transportLabel 연결됨 · ELM327 초기화"
            )
        )
        val session = Elm327(candidate)
        val (identity, protocol, battery) = session.handshake { line -> ObdLog.add("ELM $line") }
        if (identity.isBlank() && protocol.isBlank() && battery == null) {
            ObdLog.add("ELM327 응답이 없어 이 연결을 버립니다")
            return false
        }
        link = candidate
        elm = session
        lastIdentity = identity.ifBlank { null }
        lastVoltage = battery
        settings.obdAddress = candidate.deviceAddress
        settings.obdAdapterName = candidate.deviceName
        settings.obdTransport = transportLabel
        publish(
            ObdStatus(
                phase = ObdPhase.READY,
                transport = transportLabel,
                adapterName = candidate.deviceName,
                adapterAddress = candidate.deviceAddress,
                voltage = battery,
                coolant = lastCoolant,
                rpm = lastRpm,
                speed = lastSpeed,
                intakeKpa = lastIntake,
                identity = identity.ifBlank { null },
                message = "연결됨 · ${identity.ifBlank { transportLabel }}"
            )
        )
        ObdLog.add("연결 완료 · $transportLabel · ${identity.ifBlank { "ELM327" }}")
        pollOnce()
        return true
    }

    /**
     * One polling round. Returns false when the link itself is gone; a `NO DATA` PID is not a
     * failure and simply keeps the previous value.
     */
    private fun pollOnce(): Boolean {
        val session = elm ?: return false
        val current = link ?: return false
        if (!current.isOpen()) return false

        val failuresBefore = session.writeFailures
        val voltage = session.voltage()
        if (voltage != null) lastVoltage = voltage
        val rpm = session.rpm()
        if (rpm != null) lastRpm = rpm
        val speed = session.speed()
        if (speed != null) lastSpeed = speed
        val coolant = session.coolant()
        if (coolant != null) lastCoolant = coolant
        val intake = session.intakeKpa()
        if (intake != null) lastIntake = intake

        if (session.writeFailures >= failuresBefore + 3) {
            ObdLog.add("연속 쓰기 실패 — 링크를 닫습니다")
            return false
        }

        publish(
            ObdStatus(
                phase = ObdPhase.READY,
                transport = status.transport,
                adapterName = status.adapterName,
                adapterAddress = status.adapterAddress,
                voltage = lastVoltage,
                coolant = lastCoolant,
                rpm = lastRpm,
                speed = lastSpeed,
                intakeKpa = lastIntake,
                identity = lastIdentity,
                message = status.message,
                updatedAt = SystemClock.elapsedRealtime()
            )
        )
        quietSleep(POLL_GAP_MS)
        return true
    }

    private fun fail(message: String) {
        ObdLog.add("실패 · $message")
        publish(status.copy(phase = ObdPhase.ERROR, transport = null, message = message))
    }

    private fun closeLink(reason: String?) {
        if (reason != null) ObdLog.add(reason)
        try {
            link?.close()
        } catch (e: Exception) {
            // already gone
        }
        link = null
        elm = null
        if (status.phase != ObdPhase.OFF && reason != null) {
            publish(status.copy(phase = ObdPhase.OFF, transport = null, message = reason))
        }
    }

    // ------------------------------------------------------------------ status

    private fun publish(next: ObdStatus) {
        val previous = status
        val stale = SystemClock.elapsedRealtime() - lastPublishAt > REPUBLISH_MS
        status = next
        if (previous.phase == next.phase &&
            previous.message == next.message &&
            previous.transport == next.transport &&
            previous.adapterName == next.adapterName &&
            previous.adapterAddress == next.adapterAddress &&
            previous.voltage == next.voltage &&
            previous.coolant == next.coolant &&
            previous.rpm == next.rpm &&
            previous.speed == next.speed &&
            previous.intakeKpa == next.intakeKpa &&
            previous.identity == next.identity &&
            !stale
        ) {
            return
        }
        lastPublishAt = SystemClock.elapsedRealtime()
        val snapshot = next
        main.post {
            for (listener in listeners) {
                try {
                    listener(snapshot)
                } catch (t: Throwable) {
                    ObdLog.add("HUD 리스너 예외 (${t.javaClass.simpleName})")
                }
            }
        }
    }

    // -------------------------------------------------------------- bluetooth

    private fun bluetoothAdapter(): BluetoothAdapter? = try {
        (app.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
    } catch (e: Exception) {
        ObdLog.add("블루투스 어댑터를 열 수 없습니다 (${e.javaClass.simpleName})")
        null
    }

    private fun isEnabled(adapter: BluetoothAdapter): Boolean = try {
        adapter.isEnabled
    } catch (e: Exception) {
        false
    }

    @Suppress("DEPRECATION")
    private fun enable(adapter: BluetoothAdapter) {
        try {
            ObdLog.add("블루투스가 꺼져 있어 켭니다")
            adapter.enable()
            val deadline = SystemClock.elapsedRealtime() + 4_000
            while (SystemClock.elapsedRealtime() < deadline) {
                if (adapter.isEnabled) break
                quietSleep(200)
            }
        } catch (e: Exception) {
            ObdLog.add("블루투스를 켜지 못했습니다 (${e.javaClass.simpleName})")
        }
    }

    /**
     * The classic adapter this installation paired before. The saved address is reused only when
     * the last session went over classic SPP — a saved BLE address must not send the classic path
     * looking for a device that is not its own.
     */
    private fun savedClassicDevice(adapter: BluetoothAdapter): BluetoothDevice? {
        if (settings.obdTransport != "Classic SPP") return null
        val address = settings.obdAddress ?: return null
        return try {
            adapter.getRemoteDevice(address)
        } catch (e: Exception) {
            null
        }
    }

    private fun safeName(device: BluetoothDevice): String? = try {
        device.name
    } catch (e: Exception) {
        null
    }

    private fun quietSleep(millis: Long) {
        try {
            Thread.sleep(millis)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    private enum class Cmd { AUTO, BLE, CLASSIC, DISCONNECT }

    companion object {
        /** The pairing code printed on the vLinker BM+ start guide. */
        const val PAIRING_PIN = "1234"

        /** Roughly the 1.5–2 s cycle the launcher was asked for, adapter time included. */
        private const val POLL_GAP_MS = 500L

        private const val MAX_BACKOFF_MS = 30_000L

        /** Re-send an unchanged reading this often, so a switch flipped in the settings lands. */
        private const val REPUBLISH_MS = 5_000L

        @Volatile
        private var instance: ObdManager? = null

        fun get(context: Context): ObdManager =
            instance ?: synchronized(this) {
                instance ?: ObdManager(context).also { instance = it }
            }
    }
}
