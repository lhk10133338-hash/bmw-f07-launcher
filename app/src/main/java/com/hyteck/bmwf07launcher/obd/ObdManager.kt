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
    private var lastBaro: Int? = null
    private var lastOil: Int? = null
    private var lastAtf: Int? = null
    private var lastFuel: Int? = null
    private var lastFuelFlow: Double? = null
    private var lastDpfGrams: Int? = null
    private var lastDpfTemp: Int? = null
    private var lastGear: String? = null
    private var lastGearSource: String? = null

    /** When the transmission last answered — after a minute the estimate takes over again. */
    private var lastGearEgsAt = 0L
    private var lastIdentity: String? = null

    /** The rotating index of the slow PIDs — see [pollExtra]. */
    private var extraIndex = 0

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
                // v4.21: one round now asks more questions than v4.20 did (eight values plus the
                // BMW DIDs), so an unexpected throw from a half-dead adapter is caught here instead
                // of taking the whole worker thread — and with it the HUD — down.
                val alive = try {
                    pollOnce()
                } catch (t: Throwable) {
                    ObdLog.add("폴링 예외 (${t.javaClass.simpleName}) — 링크를 닫습니다")
                    false
                }
                if (!alive) {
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
        ObdLog.add("연결 완료 · $transportLabel · ${identity.ifBlank { "ELM327" }}")
        pollOnce()
        return true
    }

    /**
     * One polling round: the three values a driver watches are read every cycle, and two of the
     * slower ones are read from a rotating list ([pollExtra]). Returns false when the link itself
     * is gone; a `NO DATA` PID is not a failure and simply keeps the previous value.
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

        // v4.21: two slow values per round, so the extended block (which needs a few tries before
        // a car answers) never crowds out the speed and the revs.
        pollExtra(session)
        pollExtra(session)

        updateGearEstimate()

        if (session.writeFailures >= failuresBefore + 3) {
            ObdLog.add("연속 쓰기 실패 — 링크를 닫습니다")
            return false
        }

        publish(buildStatus())
        quietSleep(POLL_GAP_MS)
        return true
    }

    /** The complete reading as it stands now — the values are carried across a quiet cycle. */
    private fun buildStatus(): ObdStatus {
        val baro = lastBaro
        val boost = if (lastIntake != null && baro != null) {
            (((lastIntake!! - baro) / 1000.0) * 10).toInt() / 10.0
        } else {
            null
        }
        val econ = if (lastSpeed != null && lastSpeed!! >= 5 && lastFuelFlow != null &&
            lastFuelFlow!! > 0.1
        ) {
            val value = lastSpeed!! / lastFuelFlow!!
            if (value in 0.5..40.0) ((value * 10).toInt() / 10.0) else null
        } else {
            null
        }
        val regen = lastDpfTemp?.let { it >= DPF_REGEN_C } ?: (lastDpfGrams?.let { it >= DPF_SOOT_REGEN_G } ?: false)
        return ObdStatus(
            phase = ObdPhase.READY,
            transport = status.transport,
            adapterName = status.adapterName,
            adapterAddress = status.adapterAddress,
            voltage = lastVoltage,
            coolant = lastCoolant,
            oil = lastOil,
            atf = lastAtf,
            boostBar = boost,
            fuelPct = lastFuel,
            econKmL = econ,
            dpfGrams = lastDpfGrams,
            dpfTempC = lastDpfTemp,
            dpfRegen = regen,
            gear = lastGear,
            gearSource = lastGearSource,
            rpm = lastRpm,
            speed = lastSpeed,
            intakeKpa = lastIntake,
            identity = lastIdentity,
            message = status.message,
            updatedAt = SystemClock.elapsedRealtime()
        )
    }

    /**
     * The slower values, two per round. A full turn of the list takes about five seconds — fast
     * enough for a boost figure or a gear, slow enough that the adapter is never flooded.
     */
    private fun pollExtra(session: Elm327) {
        when (extraIndex % EXTRA_SLOTS) {
            0 -> session.coolant()?.let { lastCoolant = it }
            1 -> session.oilTemp()?.let { lastOil = it }
            2 -> session.intakeKpa()?.let { lastIntake = it }
            3 -> session.fuelLevel()?.let { lastFuel = it }
            4 -> readGear(session)
            5 -> readFuelFlow(session)
            6 -> readAtf(session)
            7 -> session.intakeKpa()?.let { lastIntake = it }
            8 -> readDpf(session)
            9 -> session.baroKpa()?.let { lastBaro = it }
        }
        extraIndex++
    }

    /**
     * BMW UDS `22 5881` — the gear the transmission reports.
     *
     * The value is only taken when it is an unambiguous gear (`1`~`8` → `D1`~`D8`); anything else
     * falls through to [updateGearEstimate], which reads the gear off the speed and the revs. The
     * gear the bar shows always says where it came from (`EGS` or `RPM`) in the settings screen.
     */
    private fun readGear(session: Elm327) {
        val data = session.readDid(DID_GEAR) ?: return
        if (data.isEmpty()) return
        val raw = data[0]
        if (raw in 1..8) {
            lastGear = "D$raw"
            lastGearSource = "EGS"
            lastGearEgsAt = SystemClock.elapsedRealtime()
        }
    }

    /** BMW UDS `22 4650` — transmission oil temperature (`byte * 0.75 - 48`). */
    private fun readAtf(session: Elm327) {
        val data = session.readDid(DID_ATF) ?: return
        if (data.isEmpty()) return
        val value = (data[0] * 0.75 - 48).toInt()
        if (value in -40..180) lastAtf = value
    }

    /** BMW UDS `22 5774` / `22 579B` — soot mass (g) and filter temperature (°C). */
    private fun readDpf(session: Elm327) {
        session.readDid(DID_DPF_SOOT)?.let { data ->
            if (data.size >= 2) {
                val raw = (data[0] shl 8) or data[1]
                val signed = if (raw > 32767) raw - 65536 else raw
                val grams = signed * 0.001
                if (grams in 0.0..60.0) lastDpfGrams = grams.toInt()
            }
        }
        session.readDid(DID_DPF_TEMP)?.let { data ->
            if (data.size >= 2) {
                val raw = (data[0] shl 8) or data[1]
                val signed = if (raw > 32767) raw - 65536 else raw
                val celsius = signed * 0.1 - 273.14
                if (celsius in -60.0..1000.0) lastDpfTemp = celsius.toInt()
            }
        }
    }

    /** `015E` fuel rate, or `0110` air flow turned into litres per hour (diesel AFR ≈ 14.5). */
    private fun readFuelFlow(session: Elm327) {
        val rate = session.fuelRate()
        if (rate != null && rate > 0.05) {
            lastFuelFlow = rate
            return
        }
        val maf = session.maf() ?: return
        if (maf <= 0.5) return
        lastFuelFlow = maf * 3.6 / (DIESEL_AFR * DIESEL_DENSITY)
    }

    /**
     * The gear off the revs when the transmission does not answer (v4.21).
     *
     * `rpm / speed` is the gear ratio times the final drive and the wheel circumference. With the
     * ZF 8HP's ratios and this car's 2.81 final drive the expected figure of each gear is known
     * ([GEAR_RATIOS] × [RPM_PER_KMH_UNIT]); the closest match within [GEAR_MATCH] wins. Below
     * 20 km/h the torque converter slips too much for the maths to mean anything, so no estimate is
     * made there and the bar keeps whatever it last had.
     */
    private fun updateGearEstimate() {
        val egsFresh = lastGearSource == "EGS" &&
            SystemClock.elapsedRealtime() - lastGearEgsAt < GEAR_EGS_TTL_MS
        if (egsFresh) return
        if (lastGearSource == "EGS") {
            // The transmission stopped answering: its last gear is not the current one any more.
            lastGear = null
            lastGearSource = null
        }
        val rpm = lastRpm ?: return
        val speed = lastSpeed ?: return
        if (speed < 1) {
            // Standing still: no ratio to read, and a gear left over from the last drive would be
            // a lie on the bar.
            lastGear = null
            lastGearSource = null
            return
        }
        if (speed < 20 || rpm < 700) return
        val observed = rpm / speed.toDouble()
        var best = -1
        var bestDiff = Double.MAX_VALUE
        for (index in GEAR_RATIOS.indices) {
            val expected = GEAR_RATIOS[index] * RPM_PER_KMH_UNIT
            val diff = kotlin.math.abs(observed - expected) / expected
            if (diff < bestDiff) {
                bestDiff = diff
                best = index
            }
        }
        if (best >= 0 && bestDiff <= GEAR_MATCH) {
            lastGear = "D${best + 1}"
            lastGearSource = "RPM"
        }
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
        if (previous == next && !stale) return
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

        /** BMW UDS DIDs read over the functional broadcast — see [Elm327.readDid]. */
        private const val DID_ATF = 0x4650
        private const val DID_GEAR = 0x5881
        private const val DID_DPF_SOOT = 0x5774
        private const val DID_DPF_TEMP = 0x579B

        /** How many slow values take turns; two are read per round. */
        private const val EXTRA_SLOTS = 10

        /** Above this filter temperature the car is burning soot (active regeneration). */
        private const val DPF_REGEN_C = 500

        /** No filter temperature at all: a full filter is taken as "regenerating". */
        private const val DPF_SOOT_REGEN_G = 24

        /** Diesel stoichiometry and density, for turning MAF into litres per hour. */
        private const val DIESEL_AFR = 14.5
        private const val DIESEL_DENSITY = 832.0

        /** ZF 8HP ratios (1st to 8th) of the 530d. */
        private val GEAR_RATIOS = doubleArrayOf(4.714, 3.143, 2.106, 1.667, 1.285, 1.0, 0.839, 0.667)

        /** rpm per km/h for a gear ratio of 1: 16.667 × 2.81 final drive ÷ 2.13 m wheel. */
        private const val RPM_PER_KMH_UNIT = 22.0

        /** How far `rpm / speed` may sit from a gear's expected figure and still count. */
        private const val GEAR_MATCH = 0.12

        /** A gear the transmission reported is trusted for this long after its last answer. */
        private const val GEAR_EGS_TTL_MS = 60_000L

        /** Roughly the 1.5–2 s cycle the launcher was asked for, adapter time included. */
        private const val POLL_GAP_MS = 350L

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
