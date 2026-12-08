package com.hyteck.bmwf07launcher.obd

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.hyteck.bmwf07launcher.data.Settings
import kotlin.math.roundToInt
import java.util.Locale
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
    /** v5.3 — the filter state the DDE reports (`22 4038`/`4039`), 0..3; 1 and above is a burn. */
    private var lastDpfState: Int? = null
    /** v5.3 — engine torque in Nm as the DDE reports it (`22 4500`), when the car answers. */
    private var lastTorqueNm: Int? = null
    private var lastGear: String? = null
    private var lastGearSource: String? = null

    /**
     * v5.5 — the four tires as the RDC module last reported them.
     *
     * A frame is kept across a quiet cycle like every other value, so the card does not blink to
     * `--` between two reads of a slow module; it is emptied when a new connection starts, because
     * the next adapter may not reach the module at all.
     */
    private var lastTpms: TpmsReading = TpmsReading()

    /** When the transmission last answered — after a minute the estimate takes over again. */
    private var lastGearEgsAt = 0L
    private var lastIdentity: String? = null

    /**
     * v5.1 — what answered during this session's probe. Null until a module has confirmed the
     * value twice, and cleared on every new connection (a different adapter may take another
     * route). The poll reads only what is in here, so a probe never runs again while driving.
     */
    private var oilPlan: DidPlan? = null
    private var atfPlan: DidPlan? = null
    private var gearPlan: DidPlan? = null
    private var dpfSootPlan: DidPlan? = null
    private var dpfTempPlan: DidPlan? = null
    private var dpfStatePlan: DidPlan? = null
    private var torquePlan: DidPlan? = null
    private var mafPlan: DidPlan? = null
    private var fuelPlan: DidPlan? = null

    /**
     * v5.10 — whether this session's raw `4034` fuel answer has been written to the log.
     *
     * The user's report of 2026-12-05 (*"연료가 69 %인데 79 %로 나온다"*) cannot be settled from the
     * decoded percentage: the same byte read with another scale gives another plausible figure, and
     * the car's answer is the only thing that says which. See [logFuelRaw].
     */
    private var fuelRawLogged = false

    /** v5.5 — the RDC DID that answered with four plausible pressures, if one did. */
    private var tpmsPlan: TpmsPlan? = null

    /** How far the TPMS candidates have been walked this session (the probe runs after the rest). */
    private var tpmsCursor = 0

    /** True once every TPMS candidate has been tried and none answered — the summary says it once. */
    private var tpmsExhaustedLogged = false

    /** The rotating index of the slow PIDs — see [pollExtra]. */
    private var extraIndex = 0

    /**
     * v5.2 — rounds since the manager started; the extra, voltage and probe cadences are counted
     * on it so the tight loop below always knows how long ago each slow read happened.
     */
    private var round = 0

    /** The first rounds after a connection that answered with both revs and speed. */
    private var warmupGood = 0

    /** By this round probing starts even if the fast PIDs never answered (the bus may be asleep). */
    private var warmupDeadlineRound = 0

    /**
     * v5.2 — a standard PID this car does not have must cost two short reads once, not two and a
     * half seconds on every turn of the slow list (the 015C/012F/015E/0110 timeouts that made the
     * first minute after a connection feel frozen).
     */
    private inner class StdSkip(private val value: String) {
        var usable = true
            private set
        private var misses = 0

        fun answered() { misses = 0 }

        fun missed() {
            if (!usable) return
            if (++misses >= STD_MISS_LIMIT) {
                usable = false
                ObdLog.add("$value 응답 없음 — 이번 세션에서는 건너뜁니다")
            }
        }

        fun reset() {
            usable = true
            misses = 0
        }
    }

    private val stdOil = StdSkip("015C(엔진오일)")
    private val stdFuel = StdSkip("012F(연료량)")
    private val stdFlow = StdSkip("015E/0110/0166(연료유량)")
    private val stdBaro = StdSkip("0133(대기압)")
    private val stdIntake = StdSkip("010B(부스트)")

    /** v5.4 — `0162`/`0163`, the standard pair the torque card falls back on. */
    private val stdTorquePct = StdSkip("0162(토크%)")
    private val stdTorqueRef = StdSkip("0163(기준토크)")

    /** `0163`'s answer, read once per session — the engine's reference torque does not move. */
    private var stdTorqueReferenceNm: Int? = null

    /**
     * v5.4 — the settings screen's DID scan.
     *
     * [scanCancel] is what the button's second press sets. It is read from the `MN-OBD` thread
     * while the scan is running, so it is volatile: a cancel does not have to wait for the queue —
     * it has to stop 1280 reads in a row.
     */
    @Volatile
    private var scanCancel = false

    /** True while the DID scan is running — the settings screen's button reads this. */
    @Volatile
    var isDidScanning = false
        private set

    /**
     * v5.8 (2026-12-05) — the last DID scan's result, kept out of the log ring.
     *
     * The user's *"DID 스캔하면 결과가 금방 사라진다"*: the scan writes every answer and every 64th
     * question into `ObdLog`, a 120-line ring, so by the time it finished the header and the list of
     * answered DIDs had been pushed out. This string is written once per scan (and on each progress
     * step while it runs) and the settings screen paints it in its own box above the log, where no
     * amount of log traffic can move it.
     */
    @Volatile
    var lastDidScanSummary: String = ""
        private set

    /**
     * v5.13 (2026-12-06) — the last `응답 DID 값 읽기` result, kept out of the log ring too.
     *
     * The user's next step after the 2026-12-05 scan is *which value moves*: the DID behind the
     * engine oil temperature, the one behind the gear. That needs the same DIDs read again at another
     * temperature, so the dump's whole output is one fixed block ([DidDump]) — `DID=hex`, a few to a
     * line — that the settings screen paints beside the scan's result and one photograph keeps.
     */
    @Volatile
    var lastDidDumpSummary: String = ""
        private set

    /** True while the DID dump is running — the settings screen's button reads this to cancel it. */
    @Volatile
    var isDidDumping = false
        private set

    /** Set by the dump button's second press; read from the `MN-OBD` thread between two reads. */
    @Volatile
    private var dumpCancel = false

    /**
     * v5.16 (2026-12-06) — the last `정밀 덤프(기어/오일)` result, kept out of the log ring.
     *
     * It is the block the user photographs twice after tomorrow's drive — once with the engine cold
     * and once warm, once in `P` and once in `D` — so it is pinned above everything else in the
     * settings screen's own box ([PreciseDump]).
     */
    @Volatile
    var lastPreciseSummary: String = ""
        private set

    /** True while the precise dump is running — the settings screen's button reads this to cancel it. */
    @Volatile
    var isPreciseDumping = false
        private set

    /** Set by the precise dump button's second press; read from the `MN-OBD` thread. */
    @Volatile
    private var preciseCancel = false

    /**
     * v5.11 (2026-12-05) — what this session's probe has taken, and the answers it refused.
     *
     * The user's *"`ATF -40°C`"* and *"기어가 `N`에서 안 넘어간다"* both came from an answer nobody
     * could see: the decoded number was all the screen showed, so a `00` from a DID that holds no
     * value was indistinguishable from a real reading. Each entry keeps the route, the DID and the
     * bytes it answered with ([ProbeFinding]), and the settings screen pins the block above the
     * log so it can be read without scrolling. Cleared on every new connection.
     */
    @Volatile
    private var probeFindings: List<ProbeFinding> = emptyList()

    /** v5.11 — the `4034` answer exactly as the DDE sent it, for the same fixed box. */
    @Volatile
    private var fuelRawHex: String? = null

    /** The percentage this session's `4034` answer decodes to, beside [fuelRawHex]. */
    @Volatile
    private var fuelRawPct: Int? = null

    /** v5.25 — the litres the same answer carries (byte 1 × 0.5), for the same line. */
    @Volatile
    private var fuelRawLitres: Float? = null

    /** v5.25 — has this session's `4034` stopped moving while the car drove (see [FuelStuckWatch]). */
    @Volatile
    private var fuel4034Stuck = false

    /** When the `4034` answer was last read, so the watch can turn speed into distance. */
    private var fuelWatchAt = 0L
    private var fuelWatch = FuelStuckWatch()

    /**
     * The settings screen's fixed probe block: what this session took, and from which answer.
     *
     * Empty until the probe has something to report, so the screen can leave it out rather than
     * paint a heading with nothing under it.
     */
    fun probeSummaryText(): String {
        // v5.26 — the block is built inside a guard: it is read by the settings screen's one-second
        // tick, and a formatting slip in it used to be a main-thread crash (see
        // [ProbeSummary.fuelText]). Whatever happens here, the screen keeps its last block.
        return try {
            val fuel = fuelRawHex?.let { hex ->
                ProbeSummary.fuelText(hex, fuelRawPct, fuelRawLitres)
            }
            ProbeSummary.text(probeFindings, fuel, fuel4034Stuck)
        } catch (t: Throwable) {
            ObdLog.add("프로빙 박스 표시 실패 (${t.javaClass.simpleName})")
            ""
        }
    }

    /** A probe candidate whose answer has already been written to the log, so each is logged once. */
    private val probeNotesLogged = HashSet<String>()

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

    /**
     * v5.4 — the settings screen's `DID 스캔` button.
     *
     * Nothing like this runs while driving: the poll never asks a DID that was not confirmed by
     * the probe, and the scan itself is only ever started from here. It goes through the same queue
     * as the connect commands, so it runs between two polls on the `MN-OBD` thread.
     */
    fun requestDidScan() {
        scanCancel = false
        request(Cmd.SCAN)
    }

    /** Stops a running scan at the next DID; the poll resumes where the worker loop left it. */
    fun cancelDidScan() {
        scanCancel = true
    }

    /**
     * v5.13 — the settings screen's `응답 DID 값 읽기` button.
     *
     * It asks only the DIDs this car's own scan proved it answers ([DUMP_TARGETS]) and prints their
     * current bytes, which takes 5~10 s rather than the scan's several minutes. Like the scan it runs
     * on the `MN-OBD` thread between two polls and is only ever started from the settings screen.
     */
    fun requestDidDump() {
        dumpCancel = false
        request(Cmd.DUMP)
    }

    /** Stops a running dump at the next DID. */
    fun cancelDidDump() {
        dumpCancel = true
    }

    /**
     * v5.16 (2026-12-06) — the settings screen's `정밀 덤프(기어/오일)` button.
     *
     * The last two values the launcher cannot show — the engine oil temperature and the real gear —
     * are not in the DIDs the car has already been seen to answer, so this button asks the places they
     * can still be: the standard `015C` PID, the ZF 8HP blocks the v5.13 dump skipped (`41xx` status,
     * `43xx`, the `46xx` oil block), and BMW's own `6F1` header for the DDE and the EGS. One press,
     * 10~15 s at most, all of it on the `MN-OBD` thread between two polls like the scan and the dump.
     */
    fun requestPreciseDump() {
        preciseCancel = false
        request(Cmd.PRECISE)
    }

    /** Stops a running precise dump at the next DID. */
    fun cancelPreciseDump() {
        preciseCancel = true
    }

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
                // v5.26 — a command (a scan, a dump, a connect from the settings buttons) runs a
                // long stretch of adapter work on this thread. Its own throw used to end the thread
                // and with it the whole launcher; here it is a failed command and a closed link.
                try {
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

                        Cmd.SCAN -> {
                            // v5.4: the scan owns the worker for as long as it runs, so the poll is
                            // paused by construction and resumes on the next turn of this loop.
                            val session = elm
                            if (session == null || link?.isOpen() != true) {
                                ObdLog.add("DID 스캔 · OBD가 연결되어 있지 않습니다 (먼저 연결해 주세요)")
                                // v5.8: the pinned box says why there is no result, instead of leaving
                                // the previous scan's numbers up as if they were this one's.
                                lastDidScanSummary =
                                    "DID 스캔 안 함 · OBD가 연결되어 있지 않습니다 (먼저 연결해 주세요)"
                            } else {
                                runDidScan(session)
                            }
                            // The fast loop lost a while to the scan; the probe does not get to start
                            // the moment it comes back.
                            warmupDeadlineRound = round + WARMUP_DEADLINE_ROUNDS
                        }

                        Cmd.DUMP -> {
                            // v5.13: a few seconds of reads on the same thread, exactly like the scan —
                            // the poll pauses for them and takes the next round after.
                            val session = elm
                            if (session == null || link?.isOpen() != true) {
                                ObdLog.add("DID 값 읽기 · OBD가 연결되어 있지 않습니다 (먼저 연결해 주세요)")
                                lastDidDumpSummary =
                                    "응답 DID 값 · 읽지 못했습니다 (OBD가 연결되어 있지 않습니다)"
                            } else {
                                runDidDump(session)
                            }
                            warmupDeadlineRound = round + WARMUP_DEADLINE_ROUNDS
                        }

                        Cmd.PRECISE -> {
                            // v5.16: the same treatment for the values the dump does not reach — a
                            // bounded set of reads (its own deadline keeps the whole thing under 15 s).
                            val session = elm
                            if (session == null || link?.isOpen() != true) {
                                ObdLog.add("정밀 덤프 · OBD가 연결되어 있지 않습니다 (먼저 연결해 주세요)")
                                lastPreciseSummary =
                                    "${PreciseDump.HEAD} · 읽지 못했습니다 (OBD가 연결되어 있지 않습니다)"
                            } else {
                                runPreciseDump(session)
                            }
                            warmupDeadlineRound = round + WARMUP_DEADLINE_ROUNDS
                        }
                    }
                } catch (t: Throwable) {
                    ObdLog.add("명령 예외 (${t.javaClass.simpleName}) — 링크를 닫습니다")
                    runCatching { closeLink("명령 처리 중 예외") }
                    nextAuto = SystemClock.elapsedRealtime() + backoff
                    backoff = (backoff * 2).coerceAtMost(MAX_BACKOFF_MS)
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
                // v5.26 — the attempt's own first poll (openSession) is not inside the round guard
                // above, and a throw from it used to end the `MN-OBD` thread — an uncaught
                // exception on a worker thread is a crash of the whole launcher, not just a lost
                // connection. It is a failed attempt here.
                val connected = try {
                    attempt(forceBle = null)
                } catch (t: Throwable) {
                    ObdLog.add("연결 시도 예외 (${t.javaClass.simpleName}) — 링크를 닫습니다")
                    runCatching { closeLink("연결 시도 중 예외") }
                    false
                }
                if (!connected) {
                    nextAuto = SystemClock.elapsedRealtime() + backoff
                    backoff = (backoff * 2).coerceAtMost(MAX_BACKOFF_MS)
                    ObdLog.add("다음 연결 시도까지 ${backoff / 1000}초")
                }
            }
        }
        closeLink("종료")
        ObdLog.add("OBD 관리자 종료")
    }

    /**
     * One connection attempt. Returns true when a session is up and already read once.
     *
     * v5.17: the Bluetooth calls of the attempt (the adapter, the device's bond state and name) run
     * only from the settings screen's buttons or from the boot's own retry, after the runtime
     * permissions were granted, and each is inside a try/catch. The suppression tells lint exactly
     * that; the permission flow itself is untouched.
     */
    @SuppressLint("MissingPermission")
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
        // v5.1: a new link may reach the modules by a different address, so nothing is carried over
        // from the last session — and the probe starts over, a few candidates per poll round.
        // v5.2: the fast loop gets the first rounds to itself, and a standard PID that fails here
        // gets one more chance before the session stops asking for it.
        oilPlan = null
        atfPlan = null
        gearPlan = null
        dpfSootPlan = null
        dpfTempPlan = null
        dpfStatePlan = null
        torquePlan = null
        mafPlan = null
        fuelPlan = null
        fuelRawLogged = false
        fuelRawHex = null
        fuelRawPct = null
        fuelRawLitres = null
        fuel4034Stuck = false
        fuelWatchAt = 0L
        fuelWatch = FuelStuckWatch()
        probeFindings = emptyList()
        tpmsPlan = null
        tpmsCursor = 0
        tpmsExhaustedLogged = false
        lastTpms = TpmsReading()
        lastDpfState = null
        lastTorqueNm = null
        stdOil.reset()
        stdFuel.reset()
        stdFlow.reset()
        stdBaro.reset()
        stdIntake.reset()
        stdTorquePct.reset()
        stdTorqueRef.reset()
        stdTorqueReferenceNm = null
        probeNotesLogged.clear()
        warmupGood = 0
        warmupDeadlineRound = round + WARMUP_DEADLINE_ROUNDS
        logSupportedPids(session)
        armProbe()
        // v5.26 — the very first round of a new link: it runs on the attempt, not in the guarded
        // round of the loop, so its own exception would have taken the OBD thread down with it.
        try {
            pollOnce()
        } catch (t: Throwable) {
            ObdLog.add("첫 폴링 예외 (${t.javaClass.simpleName}) — 링크를 닫습니다")
            return false
        }
        return true
    }

    /**
     * v5.4 — asks the car once, right after the handshake, which standard PIDs it holds.
     *
     * The four bitmaps (`0100`, `0120`, `0140`, `0160`) are what SAE J1979 says to ask first, and
     * the answer is the whole map of what the standard fallbacks can ever use on this unit: a
     * `0166` or `0162` that is not in it costs nothing more, and a PID that is in it tells the log
     * which fallback should have answered. One summary line, never one line per PID.
     */
    private fun logSupportedPids(session: Elm327) {
        val supported = ArrayList<String>()
        val pages = ArrayList<String>()
        for (page in SUPPORTED_PID_PAGES) {
            val bitmap = session.supportedPidBitmap(page, SUPPORTED_PID_TIMEOUT)
            if (bitmap == null) {
                pages.add("%02X:--".format(page))
                continue
            }
            pages.add("%02X:OK".format(page))
            for (index in 0 until 32) {
                val mask = 0x80 shr (index % 8)
                if (bitmap[index / 8] and mask != 0) {
                    supported.add("%02X".format(page + 1 + index))
                }
            }
        }
        if (supported.isEmpty()) {
            ObdLog.add("표준 PID 지원 맵 응답 없음 (페이지 ${pages.joinToString(" ")})")
            return
        }
        val shown = supported.take(SUPPORTED_PIDS_LOGGED).joinToString(",")
        val more = if (supported.size > SUPPORTED_PIDS_LOGGED) " …+${supported.size - SUPPORTED_PIDS_LOGGED}" else ""
        ObdLog.add(
            "표준 PID 지원 ${supported.size}개 (${pages.joinToString(" ")}) · $shown$more"
        )
    }

    /**
     * One polling round (v5.2).
     *
     * The round is the fast loop: revs and speed, nothing queued in front of them, and a gap short
     * enough that the HUD shows a pause as a pause. A slow value or a probe candidate rides along
     * on some rounds only, with short timeouts, so neither can hold the speedo for more than a
     * moment. Returns false only when the link itself is gone; a `NO DATA` PID is not a failure and
     * keeps the previous value.
     */
    private fun pollOnce(): Boolean {
        val session = elm ?: return false
        val current = link ?: return false
        if (!current.isOpen()) return false

        val failuresBefore = session.writeFailures
        round++

        val rpm = session.rpm()
        if (rpm != null) lastRpm = rpm
        val speed = session.speed()
        if (speed != null) lastSpeed = speed
        // v5.25 — the two values the needle is drawn from go out the moment they are read.
        //
        // v5.24 published once at the end of the round, after the slow read of that round (a gear
        // DID, a fuel DID, a probe candidate) — each of which may take its own timeout. The speed
        // itself was already in hand, so the cluster was waiting up to half a second for a value
        // that had arrived. The slow part of the round still publishes again when it is done, and a
        // snapshot that carries the same numbers is dropped by the screens ([HudReading] equality).
        if (rpm != null || speed != null) publish(buildStatus())
        if (round % VOLTAGE_EVERY_ROUNDS == 0) {
            session.voltage(VOLTAGE_TIMEOUT)?.let { lastVoltage = it }
        }
        // v5.3: the cluster's torque card follows the pedal, so it rides the fast loop — but only
        // once a DID has answered, and only every few rounds, so the speedo keeps its pace.
        // v5.4: when no DID answered, the standard `0162`/`0163` pair takes the card's place.
        if (round % TORQUE_EVERY_ROUNDS == 0 && (torquePlan != null || stdTorquePct.usable)) {
            readTorque(session)
        }

        if (!probeReady) {
            // v5.2: coolant once, so the HUD's third number is there; the modules are asked only
            // after the standard PIDs have answered — a probe before this is what made the first
            // half minute after the ignition feel dead.
            session.coolant(COOLANT_TIMEOUT)?.let { lastCoolant = it }
            if (rpm != null && speed != null) warmupGood++
        } else {
            if (round % EXTRA_EVERY_ROUNDS == 0) pollExtra(session)
            if (round % PROBE_EVERY_ROUNDS == 0) probeOnce(session)
        }

        updateGearEstimate()

        if (session.writeFailures >= failuresBefore + 3) {
            ObdLog.add("연속 쓰기 실패 — 링크를 닫습니다")
            return false
        }

        publish(buildStatus())
        quietSleep(POLL_GAP_MS)
        return true
    }

    /** True while the car is standing or crawling — the only time a TPMS candidate may be tried. */
    private fun standingStill(): Boolean = (lastSpeed ?: 0) < TPMS_PROBE_MAX_KPH

    /** True once the fast PIDs have answered twice, or when waiting for them no longer makes sense. */
    private val probeReady: Boolean
        get() = warmupGood >= WARMUP_ROUNDS || round > warmupDeadlineRound

    /** The complete reading as it stands now — the values are carried across a quiet cycle. */
    private fun buildStatus(): ObdStatus {
        // v5.17: the values are copied into locals first. They are written only on this thread, but
        // a `!!` on a field that is read again after the null check is the kind of code a later
        // change to another thread turns into an NPE; a local cannot change under the check.
        val baro = lastBaro
        val intake = lastIntake
        val boost = if (intake != null && baro != null) {
            (((intake - baro) / 1000.0) * 10).toInt() / 10.0
        } else {
            null
        }
        val speed = lastSpeed
        val fuelFlow = lastFuelFlow
        val econ = if (speed != null && speed >= 5 && fuelFlow != null && fuelFlow > 0.1) {
            val value = speed / fuelFlow
            if (value in 0.5..40.0) ((value * 10).toInt() / 10.0) else null
        } else {
            null
        }
        val regen = lastDpfState?.let { it >= DPF_BURN_STATE }
            ?: lastDpfTemp?.let { it >= DPF_REGEN_C }
            ?: (lastDpfGrams?.let { it >= DPF_SOOT_REGEN_G } ?: false)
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
            torqueNm = lastTorqueNm,
            gear = lastGear,
            gearSource = lastGearSource,
            tpms = lastTpms,
            rpm = lastRpm,
            speed = lastSpeed,
            intakeKpa = lastIntake,
            identity = lastIdentity,
            message = status.message,
            updatedAt = SystemClock.elapsedRealtime()
        )
    }

    /**
     * The slower values, one per turn of the list — a boost figure or a gear every three rounds,
     * fast enough for the card and slow enough that the adapter is never flooded.
     *
     * v5.2: the probes no longer ride here ([probeOnce] has its own, stricter budget).
     */
    private fun pollExtra(session: Elm327) {
        when (extraIndex % EXTRA_SLOTS) {
            0 -> session.coolant(COOLANT_TIMEOUT)?.let { lastCoolant = it }
            1 -> readOil(session)
            2 -> readIntake(session)
            3 -> readFuel(session)
            4 -> readGear(session)
            5 -> readFuelFlow(session)
            6 -> readAtf(session)
            7 -> readIntake(session)
            8 -> readDpf(session)
            9 -> readBaro(session)
            10 -> readTpms(session)
        }
        extraIndex++
    }

    /**
     * The DID probe, at most [PROBES_PER_ROUND] candidate per call.
     *
     * Each candidate is one `22 <DID>` on the broadcast with the probe's own short timeout, so a
     * DID the car does not hold costs a third of a second and the fast loop owns the next round.
     * When the queue runs out the one summary line is written.
     */
    private fun probeOnce(session: Elm327) {
        var steps = 0
        while (steps < PROBES_PER_ROUND && probeQueue.isNotEmpty()) {
            runProbeStep(session)
            steps++
        }
        // v5.5 — the tires are asked only after the rest of the probe has finished, so their
        // candidates can never push the oil/gear/DPF reads (and with them the fast loop) back.
        // They are asked one per [TPMS_PROBE_EVERY_ROUNDS] rounds and **only while the car is
        // standing**: at the boot that is every stop, and on the motorway the speedo never waits
        // a third of a second for a DID nobody needs at 100 km/h.
        //
        // v5.14 — [TPMS_CANDIDATES] is empty, so this branch never runs: every route the unit can
        // address came back `NO DATA` / `7F 22 22` (see the list's own note). The code is kept as
        // the one place a working candidate would be tried from.
        if (probeQueue.isEmpty() && tpmsPlan == null &&
            tpmsCursor < TPMS_CANDIDATES.size && !tpmsExhaustedLogged &&
            round % TPMS_PROBE_EVERY_ROUNDS == 0 && standingStill()
        ) {
            runTpmsProbe(session)
        }
        if (probeQueue.isEmpty() && !probeSummaryLogged) {
            probeSummaryLogged = true
            ObdLog.add(
                "프로빙 완료 · 오일=${oilPlan?.tag ?: "--"} · ATF=${atfPlan?.tag ?: "--"} · " +
                    "기어=${gearPlan?.tag ?: "--"} · DPF=${dpfSootPlan?.tag ?: "--"} · " +
                    "연료=${fuelPlan?.tag ?: "--"} · 토크=${torquePlan?.tag ?: "--"}"
            )
        }
    }

    // ----------------------------------------------------- v5.1 extended values

    /**
     * v5.3 — every module is asked on the OBD-II functional broadcast, and on nothing else.
     *
     * The car's own probe log of 2026-12-04 settled the route question: `DDE 6F1+12`, `DDE 6F1 12`
     * and `DDE 7E0` all came back `NO DATA`, while `DDE 7DF 5824` came back `부정 응답 7F 22 22` —
     * the ZGW gateway refuses the routed headers on this unit and passes Mode 22 only on the
     * broadcast, where the module itself answered (it simply does not hold that DID).
     *
     * Keeping the three dead headers cost two things: a `ATCEA`/`ATSH`/`ATCRA` dance around every
     * candidate, and a `NO DATA` wait for each one — the probe took ten seconds to say what one
     * broadcast read says in a third of a second. Only the `7DF` route remains for probing; the
     * extended-address machinery in [Elm327] stays where it is, unused by the default probe.
     */
    private val ddeRoutes = listOf(Elm327.Route("DDE 7DF", Elm327.BROADCAST_HEADER))

    private val egsRoutes = listOf(Elm327.Route("EGS 7DF", Elm327.BROADCAST_HEADER))

    /**
     * v5.10 — the gearbox's own header, asked **before** the broadcast.
     *
     * The user's DID scan on 2026-12-05 found the ZF 8HP answering 131 DIDs of the `41xx`~`46xx`
     * block on `7E1` while the same broadcast asked nothing back, so its `60xx` block — gear and
     * transmission oil temperature — is asked there first. The `7DF` route stays behind it as the
     * fallback for a firmware that does pass the gearbox's answers through.
     */
    private val egsOwnRoute = Elm327.Route("EGS 7E1", "7E1")

    private val kombiRoutes = listOf(Elm327.Route("KOMBI 7DF", Elm327.BROADCAST_HEADER))

    /** One question the probe can ask: a module, a DID, and how its answer is read. */
    private data class DidPlan(
        val route: Elm327.Route,
        val did: Int,
        val decode: (IntArray) -> Int?
    ) {
        /** `DDE 7DF 4402` — what the log line names. */
        val tag: String get() = "${route.label} ${"%04X".format(did)}"
    }

    /**
     * v5.5 — one TPMS candidate. Unlike [DidPlan] its answer is a whole frame (four wheels), so
     * it carries its own reader instead of a `(bytes) -> Int` decoder.
     */
    private data class TpmsPlan(val route: Elm327.Route, val did: Int) {
        val tag: String get() = "${route.label} ${"%04X".format(did)}"
    }

    /**
     * One value to find before the polling can read it: its name and its candidates, in the order
     * they are tried. [tolerance] is how far the two confirming reads may differ (a gear may not
     * differ at all, a temperature may drift a degree); 0 still confirms, [NO_CONFIRM] skips it.
     */
    private class Probe(
        val name: String,
        val candidates: List<DidPlan>,
        val tolerance: Int = 3
    ) {
        var index = 0
    }

    private val probeQueue = ArrayDeque<Probe>()

    /** True once the one summary line of this session's probe has been written. */
    private var probeSummaryLogged = false

    /**
     * Sets up one probe round for a fresh session: every value this car has not answered yet is
     * tried once, in this order. The queue is drained by [pollExtra], a few candidates per poll,
     * and what answered is logged (once) and cached in the `…Plan` fields.
     */
    private fun armProbe() {
        probeQueue.clear()
        probeNotesLogged.clear()
        probeSummaryLogged = false
        probeQueue.addAll(
            listOf(
                Probe("ENG OIL", ddeCandidates(OIL_DIDS), tolerance = 4),
                Probe("ATF", egsCandidates(ATF_DIDS), tolerance = 3),
                Probe("GEAR", egsCandidates(GEAR_DIDS), tolerance = 0),
                Probe("DPF", ddeCandidates(DPF_SOOT_DIDS), tolerance = 2),
                Probe("DPF TEMP", ddeCandidates(DPF_TEMP_DIDS), tolerance = 6),
                Probe("DPF STATE", ddeCandidates(DPF_STATE_DIDS), tolerance = 0),
                Probe("TORQUE", ddeCandidates(TORQUE_DIDS), tolerance = 60),
                Probe("MAF", ddeCandidates(MAF_DIDS), tolerance = 20),
                Probe("FUEL LEVEL", kombiCandidates(FUEL_DIDS), tolerance = 3)
            )
        )
        ObdLog.add("7DF 방송 프로빙 시작 · 후보 ${probeQueue.sumOf { it.candidates.size }}개")
        // v5.14 — said once per session, so the settings log answers why the tire card stays at
        // `-- bar` instead of leaving the user to wonder whether the probe is still trying.
        ObdLog.add("TPMS 프로빙 비활성 · 7DF·6F1 계열 모두 응답 없음 — 타이어 카드는 -- bar 유지")
    }

    private fun ddeCandidates(dids: IntArray): List<DidPlan> =
        ddeRoutes.flatMap { route ->
            dids.map { did -> DidPlan(route, did) { data -> decodeDid(did, data) } }
        }

    private fun egsCandidates(dids: IntArray): List<DidPlan> =
        (listOf(egsOwnRoute) + egsRoutes).flatMap { route ->
            dids.map { did -> DidPlan(route, did) { data -> decodeDid(did, data) } }
        }

    private fun kombiCandidates(dids: IntArray): List<DidPlan> =
        (kombiRoutes + ddeRoutes).flatMap { route ->
            dids.map { did -> DidPlan(route, did) { data -> decodeDid(did, data) } }
        }

    /**
     * Reads one candidate twice and keeps the route when both reads make sense.
     *
     * The second read is the guard against a wrong DID that happens to return a number: a real
     * temperature stays within a few tenths between two reads a second apart, a register that is
     * not a temperature does not. Nothing is ever invented — a value that fails here leaves the
     * field at `--`.
     */
    private fun runProbeStep(session: Elm327) {
        val probe = probeQueue.firstOrNull() ?: return
        if (probe.index >= probe.candidates.size) {
            probeQueue.removeFirst()
            ObdLog.add("${probe.name} · 후보 ${probe.candidates.size}개 모두 응답 없음 — -- 유지")
            return
        }
        val candidate = probe.candidates[probe.index++]
        val data = session.readDid(candidate.route, candidate.did, PROBE_TIMEOUT)
        if (data == null) {
            // v5.2 — one line per route+DID: `NO DATA` means the module never answered on this
            // route, `부정 응답 7F 22 …` means it answered but does not know the DID. From the
            // car's own log that difference says whether the route reaches the ECU at all.
            if (probeNotesLogged.add(candidate.tag)) {
                ObdLog.add("${probe.name} · ${candidate.tag} → ${session.lastDidOutcome}")
            }
            return
        }
        // v5.11 — the fuel DID's own bytes are taken before the decode, so a `4034` that answers
        // something the fuel reader refuses still ends up in the fixed box (`연료 4034 raw: …`).
        if (candidate.did == 0x4034) logFuelRaw(data)
        val first = candidate.decode(data)
        if (first == null) {
            // v5.11 — an answer the decoder refused is a finding of its own: the `00` behind the
            // `-40 °C` ATF and the `N` that never left is exactly this case (see [ProbeFinding]).
            if (data.isNotEmpty() && data[0] == 0 && candidate.did in ATF_DIDS) {
                recordFinding(
                    ProbeFinding(
                        probe.name, candidate.route.label, candidate.did, hexOf(data),
                        null, adopted = false, note = "0x00 → -40°C, 무효"
                    )
                )
                if (probeNotesLogged.add("ZERO ${candidate.tag}")) {
                    ObdLog.add(
                        "${probe.name} · ${candidate.tag} ← ${hexOf(data)} · " +
                            "0x00은 -40°C로 읽히지만 온도가 아니므로 건너뜁니다"
                    )
                }
            } else if (probeFindings.none { it.name == probe.name }) {
                recordFinding(
                    ProbeFinding(
                        probe.name, candidate.route.label, candidate.did, hexOf(data),
                        null, adopted = false, note = "값 해석 불가"
                    )
                )
            }
            return
        }
        var settled = first
        var verdict = ""
        if (probe.tolerance > NO_CONFIRM) {
            val again = session.readDid(candidate.route, candidate.did, PROBE_TIMEOUT) ?: return
            val second = candidate.decode(again) ?: return
            if (kotlin.math.abs(first - second) > probe.tolerance) {
                ObdLog.add("${probe.name} · ${candidate.tag} 값이 흔들립니다 ($first/$second) — 건너뜁니다")
                return
            }
            settled = second
            verdict = "2회 확인"
            ObdLog.add("${probe.name} · ${candidate.tag} = $second (2회 확인)")
        } else {
            ObdLog.add("${probe.name} · ${candidate.tag} = $first")
        }
        recordFinding(
            ProbeFinding(
                probe.name, candidate.route.label, candidate.did, hexOf(data),
                settled, adopted = true, note = verdict
            )
        )
        when (probe.name) {
            "ENG OIL" -> oilPlan = candidate
            "ATF" -> atfPlan = candidate
            "GEAR" -> gearPlan = candidate
            "DPF" -> dpfSootPlan = candidate
            "DPF TEMP" -> dpfTempPlan = candidate
            "DPF STATE" -> dpfStatePlan = candidate
            "TORQUE" -> torquePlan = candidate
            "MAF" -> mafPlan = candidate
            "FUEL LEVEL" -> fuelPlan = candidate
        }
        probeQueue.removeFirst()
    }

    /**
     * v5.5 — one RDC candidate: does this DID answer with four pressures this car could really be
     * running?
     *
     * The F07's tire pressures live in the RDC module, and which DID holds them differs between
     * the F-series builds: the module is asked on the OBD broadcast first and on its own `6F1`
     * header second, and only an answer whose eight (or four) bytes all land inside a tire's own
     * range — 1.0 … 4.5 bar — is accepted. Everything else is logged once and the next candidate
     * is tried, so a car that does not answer costs a few short reads after the rest of the probe
     * and leaves the card at `-- bar`.
     *
     * The second read is the same guard the other values use: a frame that cannot repeat its four
     * pressures 0.3 bar apart is not four tires.
     */
    private fun runTpmsProbe(session: Elm327) {
        val candidate = TPMS_CANDIDATES[tpmsCursor]
        val data = session.readDid(candidate.route, candidate.did, PROBE_TIMEOUT)
        if (data == null) {
            // v5.13: an adapter that answered `?` to `ATCEA` never sent this request at all, which is
            // a different fact from a module that stayed silent — the pinned box has to say which.
            val outcome = when {
                candidate.route.extendedAddress != null && !session.extendedAddressSupported ->
                    "ATCEA 미지원"
                else -> session.lastDidOutcome.ifBlank { "NO DATA" }
            }
            if (probeNotesLogged.add("TPMS ${candidate.tag}")) {
                ObdLog.add("TPMS · ${candidate.tag} → $outcome")
            }
            noteTpmsFinding(
                ProbeFinding(
                    "TPMS", candidate.route.label, candidate.did, "--", null,
                    adopted = false,
                    note = "$outcome · 남은 후보 ${TPMS_CANDIDATES.size - tpmsCursor - 1}개"
                )
            )
            advanceTpmsCursor()
            return
        }
        val hex = data.joinToString(" ") { "%02X".format(it) }
        val first = TireFrame.decode(data)
        if (first == null) {
            if (probeNotesLogged.add("TPMS ${candidate.tag}")) {
                ObdLog.add("TPMS · ${candidate.tag} ← $hex — 네 바퀴 공기압으로 읽을 수 없는 응답입니다")
            }
            noteTpmsFinding(
                ProbeFinding(
                    "TPMS", candidate.route.label, candidate.did, hex, null,
                    adopted = false, note = "네 바퀴로 읽을 수 없음"
                )
            )
            advanceTpmsCursor()
            return
        }
        val again = session.readDid(candidate.route, candidate.did, PROBE_TIMEOUT)
            ?.let { TireFrame.decode(it) }
        if (again == null || !TireFrame.same(first, again)) {
            ObdLog.add("TPMS · ${candidate.tag} 값이 흔들립니다 — 건너뜁니다")
            noteTpmsFinding(
                ProbeFinding(
                    "TPMS", candidate.route.label, candidate.did, hex, null,
                    adopted = false, note = "두 번째 읽기 불일치"
                )
            )
            advanceTpmsCursor()
            return
        }
        tpmsPlan = candidate
        lastTpms = again
        ObdLog.add("TPMS · ${candidate.tag} = ${TireFrame.text(again)} (2회 확인)")
        noteTpmsFinding(
            ProbeFinding(
                "TPMS", candidate.route.label, candidate.did, hex, null,
                adopted = true, note = "${TireFrame.text(again)} · 2회 확인"
            )
        )
    }

    /**
     * v5.13 — the tires as one line in the pinned probe box.
     *
     * A working probe could try up to 40 RDC candidates (v5.14 stopped trying: the list is empty),
     * so keeping one finding per candidate would bury the oil and gear lines the box exists for. Instead the TPMS entry is replaced each time: it shows
     * the candidate being tried and why it failed, or — once one answers — the route, the DID and the
     * four pressures that came back.
     */
    private fun noteTpmsFinding(finding: ProbeFinding) {
        probeFindings = probeFindings.filterNot { it.name == "TPMS" } + finding
    }

    private fun advanceTpmsCursor() {
        tpmsCursor++
        if (tpmsCursor >= TPMS_CANDIDATES.size && !tpmsExhaustedLogged) {
            tpmsExhaustedLogged = true
            ObdLog.add("TPMS · 후보 ${TPMS_CANDIDATES.size}개 모두 응답 없음 — -- bar 유지")
            noteTpmsFinding(
                ProbeFinding(
                    "TPMS", "RDC", 0, "--", null,
                    adopted = false,
                    note = "후보 ${TPMS_CANDIDATES.size}개 모두 응답 없음"
                )
            )
        }
    }

    /**
     * The four tires, read on the slow list once the probe has found the RDC's DID.
     *
     * One read of one DID every [EXTRA_SLOTS] turns is a few seconds between frames — the tires of
     * a moving car do not change faster than that, and the speedo's loop never waits for this.
     */
    private fun readTpms(session: Elm327) {
        val plan = tpmsPlan ?: return
        val data = session.readDid(plan.route, plan.did, EXTENDED_TIMEOUT) ?: return
        val next = TireFrame.decode(data) ?: return
        lastTpms = TireFrame.merge(lastTpms, next)
    }

    /**
     * The decoders, one per DID family. Each returns null unless the bytes can be the value this
     * field claims to be, so a wrong DID is rejected instead of shown.
     */
    private fun decodeDid(did: Int, data: IntArray): Int? = when (did) {
        // v5.3 — the DIDs the F-series modules answer carry their own scale, which is not the
        // E-series one the family readers below were written for; each has its reader.
        0x4402 -> decodeOil4402(data)
        0x4408 -> decodeTenthsCelsius(data)
        0x4001 -> decodeQuarterCelsius(data)
        // v5.4 — the next candidates in the same DDE block; `4002`/`4004` share `4001`'s quarter
        // degrees, and `4506` came back as a plain byte of °C in the F-series logs.
        0x4002, 0x4004 -> decodeQuarterCelsius(data)
        0x4506 -> decodeRawCelsius(data)
        0x403B -> decodeByteGrams(data)
        0x4500 -> decodeTorque(data)
        0x4077 -> decodeMafKgPerHour(data)
        0xDA12 -> decodeAtfEseries(data)
        // v5.10 — the EGS's own `6000` on `7E1`, read before the E-series family readers, because
        // those would take the same byte and scale it another way. v5.12: `600C` is gone from the
        // probe entirely — the car's own `7E1` scan answered nothing in `6000`..`60FF`, and the
        // `7DF` broadcast answered `00 00` for it, which took the gear badge to a false `N`.
        0x6000 -> decodeAtf6000(data)
        0xDA0A, 0xD031 -> decodeGear(data)
        // v5.5 — `4034` is the DDE's fuel level as the car's own DID scan on 2026-12-04 found it;
        // its scale is its own, so it is read before the E-series `5824` reader below.
        0x4034 -> decodeFuelLevel4034(data)
        in OIL_DIDS -> decodeTemperature(data)
        in ATF_DIDS -> decodeAtfEseries(data)
        in GEAR_DIDS -> decodeGear(data)
        in DPF_SOOT_DIDS -> decodeSoot(data)
        in DPF_TEMP_DIDS -> decodeFilterTemperature(data)
        in DPF_STATE_DIDS -> decodeDpfState(data)
        in FUEL_DIDS -> decodeFuel(data)
        else -> null
    }

    /** The 16-bit value of an answer, signed — BMW writes most of these as `s16`, not `u16`. */
    private fun s16(data: IntArray): Int {
        if (data.isEmpty()) return 0
        val raw = ((data[0] and 0xFF) shl 8) or (data.getOrElse(1) { 0 } and 0xFF)
        return if (raw and 0x8000 != 0) raw - 0x10000 else raw
    }

    /**
     * Engine oil, `22 4402` as the F10/F07 DDE answers it: a byte of `A * 0.75 - 48`, and on a
     * two-byte answer the 16-bit value in tenths of a degree (a two-byte answer read as its high
     * byte alone would be a different number altogether).
     */
    private fun decodeOil4402(data: IntArray): Int? {
        if (data.isEmpty()) return null
        if (data.size >= 2) {
            val tenths = s16(data) * 0.1f
            if (tenths in -40f..170f) return tenths.roundToInt()
        }
        val scaled = (data[0] * 0.75 - 48).toInt()
        return scaled.takeIf { it in -40..170 }
    }

    /** `22 4408` — tenths of a degree (`936` → `93.6 °C`), or tenths of a kelvin. */
    private fun decodeTenthsCelsius(data: IntArray): Int? {
        if (data.size < 2) return null
        val tenths = s16(data) * 0.1f
        if (tenths in -40f..170f) return tenths.roundToInt()
        val kelvin = tenths - 273.14f
        if (kelvin in -40f..170f) return kelvin.roundToInt()
        return null
    }

    /** `22 4001` — quarter degrees (`336` → `84 °C`). */
    private fun decodeQuarterCelsius(data: IntArray): Int? {
        if (data.size < 2) return null
        val celsius = s16(data) / 4.0f
        return if (celsius in -40f..170f) celsius.roundToInt() else null
    }

    /**
     * v5.4 — `22 4506`: the byte itself is the temperature (`data[0]` °C), with the two-byte signed
     * form tried when the single byte cannot be a working engine's oil.
     */
    private fun decodeRawCelsius(data: IntArray): Int? {
        if (data.isEmpty()) return null
        data[0].takeIf { it in 0..170 }?.let { return it }
        if (data.size >= 2) {
            val celsius = s16(data)
            if (celsius in -40..170) return celsius
        }
        return null
    }

    /** `22 403B` — soot load as one byte, grams or the 0..3 step the N57 reports. */
    private fun decodeByteGrams(data: IntArray): Int? {
        if (data.isEmpty()) return null
        return data[0].takeIf { it in 0..80 }
    }

    /** `22 4038` / `22 4039` — DPF state, 0 (idle) to 3; 1 and above means it is burning. */
    private fun decodeDpfState(data: IntArray): Int? {
        if (data.isEmpty()) return null
        return data[0].takeIf { it in 0..3 }
    }

    /** `22 4500` — engine torque in hundredths of a Nm (`45000` → `450 Nm`). */
    private fun decodeTorque(data: IntArray): Int? {
        if (data.size < 2) return null
        val nm = s16(data) / 100.0f
        return if (nm in -300f..800f) nm.roundToInt() else null
    }

    /** `22 4077` — MAF in hundredths of a kg/h (`8000` → `80.0 kg/h`). */
    private fun decodeMafKgPerHour(data: IntArray): Int? {
        if (data.size < 2) return null
        val kgPerHour = ((data[0] and 0xFF) shl 8) or (data[1] and 0xFF)
        return (kgPerHour / 100.0f).roundToInt().takeIf { it in 0..600 }
    }

    /**
     * A temperature byte: BMW's DDE writes most of them as `A - 40`, the climate and cluster blocks
     * as tenths of a kelvin. Both conventions are tried, and both must land inside the range of a
     * working engine or gearbox oil.
     */
    private fun decodeTemperature(data: IntArray): Int? {
        if (data.isEmpty()) return null
        val offset = data[0] - 40
        if (offset in -40..170) return offset
        if (data.size >= 2) {
            val kelvin = ((data[0] shl 8) or data[1]) * 0.1 - 273.14
            if (kelvin in -40.0..170.0) return kelvin.toInt()
        }
        return null
    }

    /** Soot mass in grams: an unsigned 16-bit in thousandths of a gram. */
    private fun decodeSoot(data: IntArray): Int? {
        if (data.size < 2) return null
        val raw = (data[0] shl 8) or data[1]
        val grams = raw * 0.001
        return if (grams in 0.0..80.0) grams.toInt() else null
    }

    /** Filter temperature: tenths of a kelvin. */
    private fun decodeFilterTemperature(data: IntArray): Int? {
        if (data.size < 2) return null
        val raw = (data[0] shl 8) or data[1]
        val celsius = raw * 0.1 - 273.14
        return if (celsius in -60.0..1000.0) celsius.toInt() else null
    }

    private fun decodeFuel(data: IntArray): Int? {
        if (data.isEmpty()) return null
        val percent = data[0] * 100 / 255
        return percent.takeIf { it in 0..100 }
    }

    /**
     * v5.10 — one line per session with the `4034` answer exactly as the cluster sent it.
     *
     * `연료 4034 raw: 62 40 34 7F` — the head, the DID and its bytes, so the next report of a
     * percentage that disagrees with the car's gauge can be settled by reading the byte instead of
     * guessing at its scale. It is the first accepted read of the session only: the poll repeats
     * the same answer every few seconds and the log is for the diagnosis, not for the drive.
     */
    private fun logFuelRaw(raw: IntArray) {
        fuelRawHex = hexOf(raw)
        fuelRawPct = decodeFuelLevel4034(raw)
        fuelRawLitres = fuelLiters4034(raw)
        fuel4034Stuck = fuelWatch.stuck
        if (fuelRawLogged) return
        fuelRawLogged = true
        ObdLog.add("연료 4034 raw: " + hexOf(raw))
    }

    /** `5A` / `45 00` — the bytes of one answer, the way every log line prints them. */
    private fun hexOf(data: IntArray): String = data.joinToString(" ") { "%02X".format(it) }

    /**
     * Keeps one finding per value of this session's probe (v5.11): a later candidate that answers
     * replaces the earlier one, and the block keeps the probe's own order when it is printed.
     */
    private fun recordFinding(finding: ProbeFinding) {
        probeFindings = probeFindings.filterNot { it.name == finding.name } + finding
    }

    /** One read through a probed route, or null when the module stops answering (bus asleep). */
    private fun readPlan(session: Elm327, plan: DidPlan): Int? {
        val data = session.readDid(plan.route, plan.did, EXTENDED_TIMEOUT) ?: return null
        return plan.decode(data)
    }

    /** Keeps a temperature from jumping: a wrong byte would show up as a 30 °C step. */
    private fun steady(previous: Int?, next: Int, maxStep: Int): Boolean =
        previous == null || kotlin.math.abs(previous - next) <= maxStep

    /**
     * Engine oil temperature.
     *
     * `015C` is asked first because it costs one PID and a car that answers it needs no probing;
     * when it does not (this DDE), the DID the probe confirmed is read instead.
     */
    private fun readOil(session: Elm327) {
        if (stdOil.usable) {
            val value = session.oilTemp(EXTRA_STD_TIMEOUT)
            if (value != null && value in -40..170) {
                lastOil = value
                stdOil.answered()
                return
            }
            if (value == null) stdOil.missed()
        }
        val plan = oilPlan ?: return
        val value = readPlan(session, plan) ?: return
        if (steady(lastOil, value, TEMP_STEP)) lastOil = value
    }

    /** Fuel level: `012F` first, then the cluster's own DID from the probe. */
    private fun readFuel(session: Elm327) {
        if (stdFuel.usable) {
            val value = session.fuelLevel(EXTRA_STD_TIMEOUT)
            if (value != null) {
                lastFuel = value
                stdFuel.answered()
                return
            }
            stdFuel.missed()
        }
        val plan = fuelPlan ?: return
        // v5.25 — the answer itself is taken before the decode, because the watch below needs the
        // bytes: a `4034` that keeps answering the same three bytes over 25 km is not telling the
        // car where its fuel is, and the next candidates have to be asked instead.
        val data = session.readDid(plan.route, plan.did, EXTENDED_TIMEOUT) ?: return
        if (plan.did == 0x4034) {
            logFuelRaw(data)
            watchFuel4034(data)
            if (fuel4034Stuck) return
        }
        val value = plan.decode(data) ?: return
        if (steady(lastFuel, value, FUEL_STEP)) lastFuel = value
    }

    /**
     * v5.25 — the frozen-`4034` watch, and the fallback it fires.
     *
     * When the same bytes come back after 25 km of driving (see [FuelStuckWatch]), the launcher says
     * so once in its log, asks `012F` again (it was given up on early in the session) and puts the
     * cluster's own `5824` in front of the probe queue. Nothing is thrown away: the last number
     * stays on the card until something better answers, and the settings block marks it (`고정 의심`).
     */
    private fun watchFuel4034(data: IntArray) {
        val now = SystemClock.elapsedRealtime()
        val seconds = if (fuelWatchAt == 0L) 0f else (now - fuelWatchAt) / 1000f
        fuelWatchAt = now
        if (!fuelWatch.observe(hexOf(data), lastSpeed, seconds)) return
        fuel4034Stuck = true
        // v5.26 — the distance is interpolated instead of being handed to `.format`, which applied
        // only to the last part of the concatenation (the `%.1f` was printed as typed).
        val km = "%.1f".format(Locale.US, fuelWatch.km)
        ObdLog.add("연료 4034 고정 — ${km}km 동안 " + hexOf(data) + " 그대로 · 012F·5824로 넘어갑니다")
        stdFuel.reset()
        probeQueue.addFirst(Probe("FUEL LEVEL", kombiCandidates(intArrayOf(0x5824)), tolerance = 3))
    }

    /** `010B` boost, with the same one-session skip as the oil and the fuel. */
    private fun readIntake(session: Elm327) {
        if (!stdIntake.usable) return
        val value = session.intakeKpa(EXTRA_STD_TIMEOUT)
        if (value == null) {
            stdIntake.missed()
            return
        }
        lastIntake = value
        stdIntake.answered()
    }

    /** `0133` ambient pressure — the zero of the boost figure. */
    private fun readBaro(session: Elm327) {
        if (!stdBaro.usable) return
        val value = session.baroKpa(EXTRA_STD_TIMEOUT)
        if (value == null) {
            stdBaro.missed()
            return
        }
        lastBaro = value
        stdBaro.answered()
    }

    /**
     * BMW UDS `22 5881` — the gear the transmission reports.
     *
     * The value is only taken when it is a gear the transmission can be in: `1`~`8` → `D1`~`D8`
     * ([decodeGear]). v5.10 also accepted a `0` from `22 600C` as the gearbox's P/N position;
     * v5.12 dropped that DID — the `7DF` broadcast answered `00 00` for it on every poll and the
     * badge sat at a false `N` while the car was in gear (2026-12-06), so a placeholder is no
     * longer a gear the car reported. Anything else falls through to [updateGearEstimate], which
     * reads the gear off the speed and the revs. The gear the bar shows always says where it came
     * from (`EGS` or `RPM`) in the settings screen.
     */
    private fun readGear(session: Elm327) {
        val plan = gearPlan ?: return
        val raw = readPlan(session, plan) ?: return
        when (raw) {
            0 -> {
                lastGear = "N"
                lastGearSource = "EGS"
                lastGearEgsAt = SystemClock.elapsedRealtime()
            }
            in 1..8 -> {
                lastGear = "D$raw"
                lastGearSource = "EGS"
                lastGearEgsAt = SystemClock.elapsedRealtime()
            }
        }
    }

    /** BMW UDS `22 4650` — transmission oil temperature (`byte * 0.75 - 48`). */
    private fun readAtf(session: Elm327) {
        val plan = atfPlan ?: return
        val value = readPlan(session, plan) ?: return
        if (steady(lastAtf, value, TEMP_STEP)) lastAtf = value
    }

    /** BMW UDS `22 5774` / `22 579B` — soot mass (g) and filter temperature (°C). */
    private fun readDpf(session: Elm327) {
        dpfSootPlan?.let { plan ->
            readPlan(session, plan)?.let { grams ->
                if (steady(lastDpfGrams, grams, DPF_STEP)) lastDpfGrams = grams
            }
        }
        dpfTempPlan?.let { plan ->
            readPlan(session, plan)?.let { celsius ->
                if (steady(lastDpfTemp, celsius, DPF_TEMP_STEP)) lastDpfTemp = celsius
            }
        }
        dpfStatePlan?.let { plan -> readPlan(session, plan)?.let { lastDpfState = it } }
    }

    /**
     * v5.3 — the torque the engine actually delivers, for the cluster's left card.
     *
     * v5.4: the DDE's own `22 4500` when the probe found it, otherwise the standard pair — `0163`
     * the reference torque (read once a session) and `0162` how much of it the engine is making right
     * now. The car's own log left `4500` unanswered, so this pair is what the card can actually use.
     */
    private fun readTorque(session: Elm327) {
        val plan = torquePlan
        if (plan != null) {
            val value = readPlan(session, plan) ?: return
            if (steady(lastTorqueNm, value, TORQUE_STEP)) lastTorqueNm = value
            return
        }
        readStandardTorque(session)
    }

    /** `0162`/`0163` → Nm. Each half is skipped for the rest of the session once it is clear the car
     * does not answer it, so a PID this DDE lacks costs two short reads and never a poll again. */
    private fun readStandardTorque(session: Elm327) {
        if (!stdTorquePct.usable) return
        val percent = session.torquePercent(EXTRA_STD_TIMEOUT)
        if (percent == null) {
            stdTorquePct.missed()
            return
        }
        stdTorquePct.answered()
        val reference = stdTorqueReferenceNm ?: run {
            if (!stdTorqueRef.usable) return
            val nm = session.referenceTorqueNm(EXTRA_STD_TIMEOUT)
            if (nm == null || nm !in REFERENCES_TORQUE_RANGE) {
                stdTorqueRef.missed()
                return
            }
            stdTorqueRef.answered()
            stdTorqueReferenceNm = nm
            ObdLog.add("0163 기준 토크 = $nm Nm")
            nm
        }
        if (probeNotesLogged.add("STD TORQUE")) {
            ObdLog.add("토크 0162/0163 사용 · 기준 ${reference}Nm · 현재 ${percent}%")
        }
        val torque = (reference * percent / 100.0).roundToInt()
        if (torque in -300..1200 && steady(lastTorqueNm, torque, TORQUE_STEP)) {
            lastTorqueNm = torque
        }
    }

    /**
     * `015E` fuel rate, `0110` air flow turned into litres per hour (diesel AFR ≈ 14.5), or the
     * second air-flow PID `0166` when a DDE answers only that one (v5.4).
     *
     * v5.3: when the car answers neither standard PID, the DDE's own `22 4077` MAF is read over the
     * broadcast instead — kg/h straight into the same litres-per-hour figure the bar's ECONOMY
     * cell has always used.
     */
    private fun readFuelFlow(session: Elm327) {
        if (stdFlow.usable) {
            val rate = session.fuelRate(EXTRA_STD_TIMEOUT)
            if (rate != null && rate > 0.05) {
                lastFuelFlow = rate
                stdFlow.answered()
                return
            }
            val maf = session.maf(EXTRA_STD_TIMEOUT)
            if (maf != null && maf > 0.5) {
                lastFuelFlow = maf * 3.6 / (DIESEL_AFR * DIESEL_DENSITY)
                stdFlow.answered()
                return
            }
            // v5.4 — `0166`: the F-series DDE may answer this pair of sensors and not `0110`.
            val sensor = session.mafSensor(EXTRA_STD_TIMEOUT)
            if (sensor != null && sensor > 0.5) {
                lastFuelFlow = sensor * 3.6 / (DIESEL_AFR * DIESEL_DENSITY)
                stdFlow.answered()
                return
            }
            if (rate == null && maf == null && sensor == null) stdFlow.missed()
        }
        val plan = mafPlan ?: return
        val kgPerHour = readPlan(session, plan)?.toDouble() ?: return
        if (kgPerHour > 0.5) lastFuelFlow = kgPerHour / (DIESEL_AFR * DIESEL_DENSITY)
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
        // v5.15 (2026-12-06) — the selector DIDs are gone (`7E1 4008` moved while the car stayed in
        // P, see [GEAR_DIDS]), so every EGS figure here is a real gear again and the estimate has
        // nothing to write over it.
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


    // ------------------------------------------------------- v5.4 DID scan

    /**
     * v5.4 — the `DID 스캔` button: asks every DID of the ranges this car's modules are known to
     * answer in, and writes **only the positive answers** to the log.
     *
     * The car's own log of 2026-12-04 settled what the probe needed: `DDE 7DF 403B` answered while
     * the DIDs next to it came back `7F 22 22` (the module replied, it simply does not hold that
     * DID). Guessing which a value lives in is what has cost every version since v5.1 a car trip,
     * so this is the one tool that answers it from a parked car: press the button, and the log ends
     * up holding the map of this DDE — which DIDs exist and what their bytes look like.
     *
     * v5.5 widens it the way the user asked on 2026-12-04: the `41xx`~`43xx` block the DDE's
     * neighbours answer from, the `50xx` block the RDC writes its wheel frames in, and the ZF 8HP
     * gearbox on its **own `7E1` header** (it never answers the OBD broadcast on this unit).
     *
     * It never runs on its own. The poll still only reads what the probe confirmed, and the scan is
     * reachable only from the settings screen; the worker is busy with it while it runs, so polling
     * pauses (the HUD keeps its last numbers) and resumes on the next turn of the loop.
     */
    private fun runDidScan(session: Elm327) {
        isDidScanning = true
        val startedAt = SystemClock.elapsedRealtime()
        var asked = 0
        var answered = 0
        var stopped = false
        val answeredDids = ArrayList<String>()
        val targets = DID_SCAN_TARGETS.joinToString(" · ") { target ->
            "${target.label} ${target.ranges.joinToString(", ") { range ->
                "%04X~%04X".format(range.first, range.last)
            }}"
        }
        lastDidScanSummary = "DID 스캔 진행 중 · $targets"
        ObdLog.add(
            "DID 스캔 시작 · " + targets + " · 타임아웃 ${Elm327.SCAN_TIMEOUT_MS}ms"
        )
        try {
            for (target in DID_SCAN_TARGETS) for (range in target.ranges) {
                var did = range.first
                while (did <= range.last) {
                    if (scanCancel || !running || queue.isNotEmpty()) {
                        stopped = true
                        break
                    }
                    asked++
                    val answer = if (target.route == null) {
                        session.scanDid(did, Elm327.SCAN_TIMEOUT_MS)
                    } else {
                        session.scanDid(target.route, did, Elm327.SCAN_TIMEOUT_MS)
                    }
                    if (answer != null) {
                        answered++
                        answeredDids.add("${target.label} %04X".format(did))
                        ObdLog.add("DID ${target.label} %04X ← %s".format(did, answer))
                    }
                    if (asked % DID_SCAN_PROGRESS_EVERY == 0) {
                        ObdLog.add(
                            "DID 스캔 진행 ${target.label} %04X · ${asked}개 질의 · 응답 ${answered}개"
                                .format(did)
                        )
                        // v5.8: the pinned box keeps up while the scan runs, so its progress is
                        // visible without reading the moving log.
                        lastDidScanSummary = "DID 스캔 진행 중 · ${target.label} %04X · "
                            .format(did) + "${asked}개 질의 · 응답 ${answered}개"
                    }
                    did++
                }
                if (stopped) break
            }
        } finally {
            isDidScanning = false
        }
        val seconds = (SystemClock.elapsedRealtime() - startedAt) / 1000.0
        val head = if (stopped) "DID 스캔 중지" else "DID 스캔 완료"
        // The settings screen shows only the tail of the log, so the answered DIDs are repeated
        // here as a compact list: whatever scrolled away, this is the line the user photographs.
        if (answeredDids.isNotEmpty()) {
            answeredDids.chunked(DID_SCAN_LIST_PER_LINE).forEachIndexed { index, chunk ->
                ObdLog.add("DID 응답 ${index + 1} · ${chunk.joinToString(",")}")
            }
        }
        ObdLog.add(
            "$head · ${asked}개 질의 · 응답 ${answered}개 · %.1f초".format(seconds)
        )
        // v5.8: the result as one fixed block — the head line and the answered DIDs, in the same
        // compact list the log prints, so the settings screen's own box is the whole outcome.
        lastDidScanSummary = buildString {
            append("%s · %d개 질의 · 응답 %d개 · %.1f초".format(head, asked, answered, seconds))
            if (answeredDids.isEmpty()) {
                append("\n응답한 DID 없음")
            } else {
                answeredDids.chunked(DID_SCAN_LIST_PER_LINE).forEach { chunk ->
                    append("\n응답 · ").append(chunk.joinToString(", "))
                }
            }
        }
    }
    /**
     * v5.13 — the `응답 DID 값 읽기` button: the current bytes of every DID this car is known to
     * answer, read once, in a few seconds.
     *
     * The scan ([runDidScan]) walks 1,280 DIDs to find *which exist*; this walks only the 50 that
     * already answered in the car's own scan of 2026-12-05 and keeps their bytes. Each route's header
     * is set once around its whole block ([Elm327.withHeader]) instead of once per DID, which is what
     * keeps 50 reads inside 5~10 s on this adapter.
     *
     * The result goes to the pinned box ([lastDidDumpSummary], painted by the settings screen) as
     * `DID=hex` and, line by line, to the log. A DID that does not answer this time stays in the list
     * as `DID=--` — it was asked, and that is the result the next version is built on.
     */
    private fun runDidDump(session: Elm327) {
        isDidDumping = true
        val startedAt = SystemClock.elapsedRealtime()
        val answers = ArrayList<DidDump.Answer>()
        val total = DUMP_TARGETS.sumOf { it.dids.size }
        lastDidDumpSummary = "${DidDump.HEAD} · 읽는 중 · 0/$total"
        ObdLog.add(
            "DID 값 읽기 시작 · " + DUMP_TARGETS.joinToString(" · ") { target ->
                "${target.label} ${target.dids.size}개"
            } + " · 타임아웃 ${DUMP_TIMEOUT_MS}ms"
        )
        var stopped = false
        try {
            for (target in DUMP_TARGETS) {
                val route = target.route
                session.withHeader(route.header, route.extendedAddress, route.filter) {
                    for (did in target.dids) {
                        if (dumpCancel || !running) {
                            stopped = true
                            return@withHeader
                        }
                        answers.add(DidDump.Answer(target.label, did, session.scanDid(did, DUMP_TIMEOUT_MS)))
                    }
                }
                if (stopped) break
            }
        } finally {
            isDidDumping = false
        }
        val seconds = (SystemClock.elapsedRealtime() - startedAt) / 1000.0
        lastDidDumpSummary = DidDump.text(answers, seconds).let { text ->
            if (stopped) "$text\n(중지됨 · 읽은 $total 중 ${answers.size}개)" else text
        }
        // One log line per route line, so the same record exists in the ring the user scrolls.
        lastDidDumpSummary.split('\n').drop(1).forEach { line -> ObdLog.add("DID 값 $line") }
        ObdLog.add(
            "DID 값 읽기 %s · ${answers.size}개 질의 · 응답 ${answers.count { !it.hex.isNullOrBlank() }}개 · %.1f초"
                .format(if (stopped) "중지" else "완료", seconds)
        )
    }

    /**
     * v5.16 (2026-12-06) — the `정밀 덤프(기어/오일)` button: the two values the launcher still cannot
     * show, asked every way this car might answer them, in one press.
     *
     * Four blocks, in the order the user needs them after a drive ([PreciseDump]):
     *
     *  1. `015C`, the standard OBD-II engine oil temperature PID — one question, `AA - 40 °C`;
     *  2. `22 4034` at the DDE for the fuel DID's **raw bytes**, so the 69 %-vs-79 % scale can be settled
     *     by the byte and a full/empty tank compared between two drives;
     *  3. `7E1` (the ZF 8HP's own header) over the blocks the v5.13 dump left alone — the `4600` oil
     *     block, the `4100` status block and `43xx` — with the header set once around the whole run,
     *     which is what keeps the reads inside a few seconds;
     *  4. `6F1` with `ATCEA 12` (DDE) and `ATCEA 18` (EGS), BMW's own addressing, a handful of DIDs each.
     *     This car's gateway has refused `6F1` so far; the attempt is printed anyway, because `--`
     *     there is itself the answer that the route is still closed.
     *
     * The fake candidates v5.14 removed (`7DF 4023`, `7DF 4050`, `7E1 4008`) are **not** in any of
     * these lists: each one only ever answered a zero the car does not hold.
     *
     * ## The 15-second rule
     *
     * A DID the module holds answers in tens of milliseconds; one it does not costs its timeout. The
     * whole run is bounded twice: by a count (only the first [PreciseDump.ROUTE_7E1_MAX] of the `7E1`
     * candidates are asked, so every press reads the same set) and by a deadline (the `7E1` block stops
     * [PRECISE_6F1_RESERVE_MS] before the hard one, so the `6F1` attempts always get their turn).
     * Whatever is left unread is said in the block's last line — never silently cut.
     */
    private fun runPreciseDump(session: Elm327) {
        isPreciseDumping = true
        val startedAt = SystemClock.elapsedRealtime()
        val hardDeadline = startedAt + PRECISE_BUDGET_MS
        val egsDeadline = hardDeadline - PRECISE_6F1_RESERVE_MS
        val answers = ArrayList<PreciseDump.Answer>()
        var oilBytes: IntArray? = null
        var oilCelsius: Int? = null
        var fuelHex: String? = null
        var fuelPercent: Int? = null
        var stopped = false
        var truncated = false
        var capped = false
        val notes = ArrayList<String>()
        lastPreciseSummary = "${PreciseDump.HEAD} · 읽는 중 · 015C"
        ObdLog.add(
            "정밀 덤프 시작 · 015C 1회 · 4034 raw · 7E1 ${PreciseDump.route7E1().size}개 · " +
                "6F1+12/+18 각 ${PRECISE_6F1_DIDS.size}개 · 예산 ${PRECISE_BUDGET_MS}ms"
        )
        try {
            // v5.17: a second press that lands before this run began really stops it — otherwise a
            // cancel pressed while the press was still queued would still spend the two reads below.
            if (preciseCancel || !running) {
                stopped = true
            } else {
                // 1) The standard oil temperature PID. It is on the broadcast header the poll already
                //    sits on, so this is one command and no header switch.
                val rawOil = session.command("015C", PRECISE_STD_TIMEOUT_MS)
                oilBytes = if (rawOil.isBlank()) null else Elm327.parsePid(rawOil, 0x5C)
                oilCelsius = oilBytes?.firstOrNull()?.minus(40)

                // 2) The fuel DID as the DDE sends it — the bytes first, the percentage beside them.
                val fuelData = session.readDid(0x4034, PRECISE_TIMEOUT_MS)
                fuelHex = fuelData?.let { hexOf(it) }
                fuelPercent = fuelData?.let { decodeFuelLevel4034(it) }
            }

            // 3) The gearbox's own header: the blocks the order-20 dump did not cover.
            if (preciseCancel || !running) {
                stopped = true
            } else {
                val plan = PreciseDump.route7E1()
                lastPreciseSummary =
                    "${PreciseDump.HEAD} · 읽는 중 · 7E1 0/${plan.size}"
                session.withHeader(PRECISE_EGS_HEADER) {
                    var read = 0
                    for (did in plan) {
                        if (preciseCancel || !running) {
                            stopped = true
                            return@withHeader
                        }
                        if (SystemClock.elapsedRealtime() > egsDeadline) {
                            truncated = true
                            return@withHeader
                        }
                        answers.add(
                            PreciseDump.Answer(
                                PreciseDump.ROUTE_7E1,
                                did,
                                session.scanDid(did, PRECISE_7E1_TIMEOUT_MS)
                            )
                        )
                        read++
                        if (read % PRECISE_PROGRESS_EVERY == 0) {
                            lastPreciseSummary =
                                "${PreciseDump.HEAD} · 읽는 중 · 7E1 $read/${plan.size}"
                        }
                    }
                    // The cap is a count rather than the clock, so the same leading set is read on
                    // every press and two photographs line up. What it leaves the next press is
                    // said in the block, not dropped.
                    capped = read >= plan.size && PreciseDump.route7E1LeftOver() > 0
                }
            }

            // 4) BMW's own addressing, once for the engine and once for the gearbox. A gateway that
            //    keeps refusing it costs one short timeout per DID and says so in the block.
            if (!stopped) {
                for ((label, cea) in PRECISE_6F1_ROUTES) {
                    if (preciseCancel || !running) {
                        stopped = true
                        break
                    }
                    if (SystemClock.elapsedRealtime() > hardDeadline - PRECISE_6F1_TAIL_MS) {
                        truncated = true
                        break
                    }
                    if (!session.extendedAddressSupported) {
                        notes.add("$label 생략 · ATCEA 미지원")
                        continue
                    }
                    session.withHeader(PRECISE_6F1_HEADER, cea) {
                        // withHeader refuses the block itself (and clears the flag) when the
                        // adapter answers `?` to ATCEA — then the reads would go out on the
                        // broadcast header under a 6F1 label, so they are not made at all.
                        if (!session.extendedAddressSupported) {
                            notes.add("$label 생략 · ATCEA 미지원")
                            return@withHeader
                        }
                        for (did in PRECISE_6F1_DIDS) {
                            if (preciseCancel || !running) {
                                stopped = true
                                return@withHeader
                            }
                            if (SystemClock.elapsedRealtime() > hardDeadline) {
                                truncated = true
                                return@withHeader
                            }
                            answers.add(
                                PreciseDump.Answer(
                                    label,
                                    did,
                                    session.scanDid(did, PRECISE_6F1_TIMEOUT_MS)
                                )
                            )
                        }
                    }
                }
            }
        } finally {
            isPreciseDumping = false
        }
        val seconds = (SystemClock.elapsedRealtime() - startedAt) / 1000.0
        if (capped) {
            notes.add(
                PreciseDump.leftOutNote(PreciseDump.ROUTE_7E1, PreciseDump.route7E1LeftOver())
            )
        }
        if (truncated) notes.add("일부 생략 · 시간 초과")
        if (stopped) notes.add("중지됨 · 남은 DID 읽지 않음")
        lastPreciseSummary = PreciseDump.text(
            answers = answers,
            oilLine = PreciseDump.oilLine(oilBytes, oilCelsius),
            fuelLine = PreciseDump.fuelLine(fuelHex, fuelPercent),
            seconds = seconds,
            note = notes.joinToString(" · ").ifBlank { null }
        )
        // One log line per block line, so the same record exists in the ring the user scrolls.
        lastPreciseSummary.split('\n').drop(1).forEach { line -> ObdLog.add("정밀 $line") }
        ObdLog.add(
            "정밀 덤프 %s · ${answers.size}개 질의 · 응답 ${answers.count { !it.hex.isNullOrBlank() }}개 · %.1f초"
                .format(if (stopped) "중지" else if (truncated) "부분" else "완료", seconds)
        )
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

    @SuppressLint("MissingPermission")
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

    @SuppressLint("MissingPermission")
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

    @SuppressLint("MissingPermission")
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

    private enum class Cmd { AUTO, BLE, CLASSIC, DISCONNECT, SCAN, DUMP, PRECISE }

    companion object {
        /** The pairing code printed on the vLinker BM+ start guide. */
        const val PAIRING_PIN = "1234"

        /**
         * v5.1 — the DID candidates the probe tries, per value.
         *
         * These are the DIDs an N57/B57 DDE, EGS and KOMBI are known to answer for these values;
         * the probe asks each of them once and keeps only the one that answers twice with a value
         * that makes sense (see [decodeDid]). A candidate that does not answer costs one short
         * read and leaves the field at `--`.
         */
        /**
         * v5.3 — the car-verified DIDs first, the older guesses after them.
         *
         * `4402`, `4408` and `4001` are the oil temperatures an F10/F07 DDE and an N57 answer;
         * `403B`/`4038`/`4039` its soot load and burn state; `4500` its torque; `4077` its MAF;
         * `DA12` the gearbox oil; `5881`/`DA0A`/`D031` the engaged gear. The E-series DIDs that
         * came before (`5806`, `4600`, `5774`, …) stay in the list as the fallback order.
         */
        internal val OIL_DIDS = intArrayOf(
            // v5.15 (2026-12-06) — `4023` and `4050` are gone again. v5.14 put them first because the
            // car's dump answered `7DF 4023 = 6A 80 59` (66 °C on the `A - 40` scale) and
            // `7DF 4050 = 26 6D 06` (69 °C), right beside a 71 °C coolant. The on-road test of
            // 2026-12-06 then held both at exactly those bytes from a 47 °C coolant to 71 °C: a
            // figure that never moves is a constant, not a temperature, and it pinned `ENGINE OIL`
            // at a false 66 °C. They are out of the probe; the guess list below is what is left.
            0x4402, 0x4408, 0x4001,
            // v5.4 — the rest of the F-series oil block, and the two E-series bytes the older
            // probe never reached. `403B` answering on this car says the whole 40xx block is
            // reachable on 7DF, so these are the first places an oil temperature can hide.
            0x4002, 0x4004, 0x4506, 0x5817, 0x58EB,
            0x5806, 0x4600, 0xD116, 0x5805
        )
        private val ATF_DIDS = intArrayOf(
            // v5.10 — the ZF 8HP's `_GETRIEBEOELTEMPERATUR` on the gearbox's own `7E1` header:
            // one byte, `data[0] - 40` °C. The car's DID scan found the `60xx` block's neighbours
            // answering there (2026-12-05), so this is asked before the E-series guesses.
            0x6000,
            0x4650, 0xDA12
        )
        internal val GEAR_DIDS = intArrayOf(
            // v5.15 (2026-12-06) — `4008` is gone again. v5.14 took it as the selector position
            // because the car's dump saw `7E1 4008 = 22 7F 22` in P become `22 BF 22` in D. The
            // on-road test of 2026-12-06 held the selector in P and watched the same DID walk
            // `22 7F 22` → `22 86 23` → `22 88 23`: it moves with something that is not the gear,
            // so nothing is read from it any more, and the badge is left to the real gear DIDs
            // below — or, when they stay silent, to the rev/speed estimate.
            // v5.10 — `_AKTUELLER_GANG` was `600C` on `7E1`: one byte, `0` = P/N, `1`~`8` = D1~D8.
            // v5.12 (2026-12-06) — it is gone from the probe. The car's own `7E1` DID scan answered
            // nothing in `6000`..`60FF`, and the `7DF` fallback answered `00 00` for `600C` twice a
            // poll, so the first candidate that "answered" was the one DID the gearbox does not
            // hold, and the badge never left `N`. Without it, the real gear DIDs below are reached
            // on the gearbox's own header instead of being hidden behind the fake answer.
            0x5881, 0xDA0A, 0xD031
        )
        private val DPF_SOOT_DIDS = intArrayOf(0x5774, 0x403B, 0x5870)
        private val DPF_TEMP_DIDS = intArrayOf(0x579B, 0xD130)
        private val DPF_STATE_DIDS = intArrayOf(0x4038, 0x4039)
        private val TORQUE_DIDS = intArrayOf(0x4500)
        private val MAF_DIDS = intArrayOf(0x4077)
        private val FUEL_DIDS = intArrayOf(0x4034, 0x5824)

        /** Every how many rounds one TPMS candidate is tried. */
        private const val TPMS_PROBE_EVERY_ROUNDS = 10

        /** Above this speed no TPMS candidate is tried — the speedo owns the bus. */
        private const val TPMS_PROBE_MAX_KPH = 5

        /**
         * v5.14 (2026-12-06) — the tire probe is off, and this list is empty.
         *
         * v5.5 asked the RDC's `50xx` wheel frames on the broadcast and then on the module's own
         * `6F1` header with the three D-CAN extended addresses beside it (`6F1+60`, `6F1+48`,
         * `6F1+10`). The car's probe of 2026-12-05 answered all of them with nothing a frame can be
         * read from: `RDC 7DF` = `7F 22 22` (the module answers the broadcast but does not hold the
         * DID there) and every `6F1` route = `NO DATA`. Each of those was a timeout spent inside
         * the poll loop — forty of them a session — while the card stayed at `-- bar` either way.
         *
         * The list and its reader stay ([TireFrame] and the `50xx` frames are right, it is the
         * route that is not): the day a dump finds the RDC's real address, filling this list in is
         * the only change needed. Until then the tire card draws `-- bar` and the fast loop keeps
         * its time for revs and speed.
         */
        private val TPMS_CANDIDATES: List<TpmsPlan> = emptyList()

        /**
         * v5.13 — the DIDs the `응답 DID 값 읽기` button asks, per route.
         *
         * Every one of these came back positive in the car's own DID scan of 2026-12-05: the thirty
         * `7DF` DIDs around the DDE's oil/DPF/fuel blocks (and the three `41xx` ones that answered),
         * and the ZF 8HP's `7E1` block. Nothing here is a guess — a guessed DID only spends a timeout
         * and prints `--`.
         */
        private class DumpTarget(val label: String, val route: Elm327.Route, val dids: IntArray)

        private val DUMP_7DF_DIDS = intArrayOf(
            0x4016, 0x4017, 0x401C, 0x401D, 0x4021, 0x4022, 0x4023, 0x402B, 0x402D, 0x402E,
            0x4034, 0x4036, 0x4037, 0x4038, 0x403A, 0x403B, 0x4040, 0x4047, 0x404E, 0x404F,
            0x4050, 0x407A, 0x407B, 0x407C, 0x407D, 0x4092, 0x4093,
            0x4106, 0x4150, 0x4156
        )

        private val DUMP_7E1_DIDS = intArrayOf(
            0x4000, 0x4001, 0x4002, 0x4003, 0x4004, 0x4005,
            0x4006, 0x4007, 0x4008, 0x4009, 0x400A, 0x400B,
            0x4020, 0x4021, 0x403C,
            0x4200, 0x4201,
            0x4210, 0x4211, 0x4212
        )

        private val DUMP_TARGETS = listOf(
            DumpTarget("7DF", Elm327.Route("7DF", Elm327.BROADCAST_HEADER), DUMP_7DF_DIDS),
            DumpTarget("7E1", Elm327.Route("EGS 7E1", "7E1"), DUMP_7E1_DIDS)
        )

        /**
         * v5.13 — the dump's own timeout. A DID the module holds answers in tens of milliseconds; one
         * it does not costs this and no more, which is what keeps 50 reads inside 5~10 s.
         */
        private const val DUMP_TIMEOUT_MS = 220L

        /**
         * v5.16 (2026-12-06) — the `정밀 덤프(기어/오일)` block: what is asked, on which header, and
         * how long it is allowed to take in total.
         *
         * The `7E1` candidates live in [PreciseDump.ROUTE_7E1_DIDS] (v5.17), because the order and
         * the count are part of the block the user photographs; what stays here is the header and the
         * two `6F1` routes.
         */
        private const val PRECISE_EGS_HEADER = "7E1"
        private const val PRECISE_6F1_HEADER = "6F1"

        /** The handful of BMW DIDs put to `6F1`: the standard oil temperature DID and status bytes. */
        private val PRECISE_6F1_DIDS = intArrayOf(0xF45C, 0x5800, 0x5806, 0xD000, 0xD001)

        /** `ATCEA` values BMW's own tools use for the DDE and the EGS, with their labels. */
        private val PRECISE_6F1_ROUTES = listOf(
            PreciseDump.LABEL_DDE to "12",
            PreciseDump.LABEL_EGS to "18"
        )

        /** The standard `015C` question gets the slow allowance: one answer, no retry. */
        private const val PRECISE_STD_TIMEOUT_MS = 600L

        /** One `7E1` DID: the scan answered this block at 120 ms, so 150 ms is already generous. */
        private const val PRECISE_7E1_TIMEOUT_MS = 150L

        /** One `6F1` DID: a gateway that refuses the header says nothing at all, so keep it short. */
        private const val PRECISE_6F1_TIMEOUT_MS = 180L

        /** The `4034` read shares the `7E1` allowance — it answers or it does not. */
        private const val PRECISE_TIMEOUT_MS = 220L

        /**
         * The whole run's budget. The user's rule is *"10~15초 내에 끝나고"*: 14 s leaves the closing
         * summary and the log line room to land below 15 s even on a slow adapter.
         */
        private const val PRECISE_BUDGET_MS = 14_000L

        /** Time kept back out of the budget for the two `6F1` attempts, which come last. */
        private const val PRECISE_6F1_RESERVE_MS = 6_000L

        /** A `6F1` header switch costs three commands; this much is left for the restore as well. */
        private const val PRECISE_6F1_TAIL_MS = 1_500L

        /** One progress line per this many `7E1` DIDs, so the pinned box is visibly alive. */
        private const val PRECISE_PROGRESS_EVERY = 16

        /** How many probe candidates a poll call may try — one, so the fast loop keeps the rest. */
        private const val PROBES_PER_ROUND = 1

        /** v5.4 — the four supported-PID bitmap pages, asked once per connection. */
        private val SUPPORTED_PID_PAGES = intArrayOf(0x00, 0x20, 0x40, 0x60)

        /** A bitmap page the adapter cannot answer must cost a moment, not a poll round. */
        private const val SUPPORTED_PID_TIMEOUT = 1200L

        /** How many supported PIDs one log line lists before it counts the rest. */
        private const val SUPPORTED_PIDS_LOGGED = 28

        /**
         * v5.4 — a reference torque outside this range is not an engine's (`0163` in Nm): the N57's
         * own figure is 560 Nm, a small diesel's a few hundred.
         */
        private val REFERENCES_TORQUE_RANGE = 50..1200

        /**
         * v5.5 — the DID blocks the `DID 스캔` button walks, per route.
         *
         * `7DF` is the broadcast every module on this unit answers: the DDE's `40xx` block (the car
         * proved it with `403B`), the `41xx`~`43xx` block next to it, the `44xx`/`45xx` oil and
         * torque blocks, `50xx` where the RDC writes its wheel frames, and the E-series `57xx`/
         * `58xx` the older probe asked. `7E1` is the ZF 8HP gearbox on its own header, which never
         * answers the broadcast here: its `40xx`~`43xx` status block, `46xx` oil and `58xx`.
         */
        private class ScanTarget(
            val label: String,
            val route: Elm327.Route?,
            val ranges: List<IntRange>
        )

        private val DID_SCAN_TARGETS = listOf(
            ScanTarget(
                "7DF",
                null,
                listOf(
                    0x4000..0x40FF,
                    0x4100..0x43FF,
                    0x4400..0x44FF,
                    0x4500..0x45FF,
                    0x5000..0x50FF,
                    0x5700..0x57FF,
                    0x5800..0x58FF
                )
            ),
            ScanTarget(
                "7E1",
                Elm327.Route("EGS 7E1", "7E1"),
                listOf(
                    0x4000..0x43FF,
                    0x4600..0x46FF,
                    // v5.10 — the `60xx` block the gearbox keeps its gear (`600C`) and its oil
                    // temperature (`6000`) in; the user's scan answered all around it on 7E1.
                    // v5.12 — the scan still walks it (it is how the block was proven empty), but
                    // nothing from it is probed any more.
                    0x6000..0x60FF,
                    0x5800..0x58FF
                )
            )
        )

        /** One progress line per this many DIDs, so a long scan is visibly alive. */
        private const val DID_SCAN_PROGRESS_EVERY = 64

        /** How many answered DIDs the closing summary puts on one line. */
        private const val DID_SCAN_LIST_PER_LINE = 20

        /** Every how many rounds a probe candidate is tried — one short 7DF read, no switching. */
        private const val PROBE_EVERY_ROUNDS = 1

        /**
         * Every how many rounds one slow value is read.
         *
         * v5.8 (2026-12-05): the user's *"RPM·속도가 1초에 하나씩밖에 안 움직인다"*. A slow PID
         * costs its own 60~200 ms of adapter time, and at every third round it was taking a third
         * of the fast loop away from revs and speed.
         *
         * v5.10 (2026-12-05): back to every fourth round. v5.8's sixth left the slow values —
         * coolant, fuel, torque — changing too rarely to watch, and it was the fast loop's 25 ms
         * gap that made the rounds cheap enough to pay for them; with the gap restored to 75 ms a
         * fourth round still leaves three quarters of the loop to the fast pair.
         *
         * v5.14 (2026-12-06): every sixth round, with the gap at 40 ms. The rounds are shorter
         * than v5.10's, and the RDC tire probe that used to ride between them is gone, so six
         * rounds now take about the time four did — the slow values keep their pace while the
         * fast pair gets more of the loop.
         */
        private const val EXTRA_EVERY_ROUNDS = 6

        /** Every how many rounds the battery voltage is read. */
        private const val VOLTAGE_EVERY_ROUNDS = 15

        /** Rounds with both revs and speed before the modules are probed. */
        private const val WARMUP_ROUNDS = 2

        /** By this round probing starts anyway — a sleeping bus must not stop the probe forever. */
        private const val WARMUP_DEADLINE_ROUNDS = 12

        /** [StdSkip] trips after this many unanswered reads in one session. */
        private const val STD_MISS_LIMIT = 2

        /** [Probe.tolerance] value that reads a candidate once, without the second confirmation. */
        private const val NO_CONFIRM = -1

        /**
         * The probe's own timeout. On the broadcast a module answers in tens of milliseconds or not
         * at all, so 350 ms is a generous wait and 22 candidates still finish in a few seconds.
         */
        private const val PROBE_TIMEOUT = 350L

        /** A confirmed value's poll timeout — the module is known to answer here. */
        private const val EXTENDED_TIMEOUT = 600L

        /** A standard PID this car may not have: two short tries, then the session skips it. */
        private const val EXTRA_STD_TIMEOUT = 800L

        /** Coolant in the warm-up rounds — the HUD's third number, read before the modules. */
        private const val COOLANT_TIMEOUT = 900L

        /** The battery voltage is read rarely; it may take a little longer. */
        private const val VOLTAGE_TIMEOUT = 800L

        /** Every how many rounds the DDE's torque is read — the cluster's card, not the speedo. */
        private const val TORQUE_EVERY_ROUNDS = 4

        /** How far a temperature may move between two polls before it is taken as a misread. */
        private const val TEMP_STEP = 12
        private const val DPF_STEP = 6
        private const val DPF_TEMP_STEP = 60
        private const val FUEL_STEP = 8

        /** How many slow values take turns; two are read per round. */
        private const val EXTRA_SLOTS = 11

        /** Above this filter temperature the car is burning soot (active regeneration). */
        private const val DPF_REGEN_C = 500

        /** From this `22 4038`/`4039` state on, the filter is being burned. */
        private const val DPF_BURN_STATE = 1

        /** A torque jump larger than this between two reads is taken as a misread byte pair. */
        private const val TORQUE_STEP = 150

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

        /**
         * The gap between fast-loop rounds: two PIDs plus this is one HUD update.
         *
         * v5.8 (2026-12-05): 100 ms was the waiting half of the user's *"바늘이 뚝뚝 끊긴다"* — two
         * PIDs answer in 20~40 ms, so the loop then sat idle for more than twice as long as it
         * worked. 25 ms kept the adapter from being flooded (the next round still starts only
         * after this one's answer) while the cluster got a fresh reading about four times a second.
         *
         * v5.10 (2026-12-05): restored to 75 ms. On the car the vLinker BLE adapter is loaded by
         * the standard PIDs, the UDS DIDs, the probe and the voltage round together, and at 25 ms
         * between rounds its answers started arriving late and then stopping altogether — the HUD
         * froze instead of stuttering. 75 ms gives each answer room to be read before the next
         * request, which is what keeps the adapter alive for a whole drive; the fast pair still
         * lands several times a second.
         *
         * v5.14 (2026-12-06): 40 ms. What flooded the adapter in v5.8 was not the gap alone but the
         * probe and the RDC candidates queued in front of every round; with the tire probe gone and
         * the slow values on every sixth round, 40 ms leaves each `010C`/`010D` pair room to be
         * read and still gives the needle a fresh figure about 12 times a second.
         */
        private const val POLL_GAP_MS = 40L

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
