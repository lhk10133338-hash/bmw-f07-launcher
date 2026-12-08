package com.hyteck.bmwf07launcher.mcu

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.os.SystemClock
import com.hyteck.bmwf07launcher.obd.ObdLog
import java.util.concurrent.Callable
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.ZipFile

/**
 * v5.24 (2026-12-07) — the 올인원's two services, bound while the launcher runs, polled eight
 * times a second.
 *
 * v5.23 answered *what is behind the binder*: `TsCarService` hands over
 * `ITsSpeechCar` and `TsFunctionService` hands over `ITsSpeechFunction`, and a single press can read
 * the car's speed, the engine oil's life, the odometer, the turn signals, the hazard, the doors, the
 * volume, the mute, the reverse switch and the illumination state. This object keeps that channel
 * open instead of opening it once:
 *
 *  1. on the first connection the vendor APK's DEX is read **once** ([mcuPlans] over
 *     [McuAidl.interfaces]), which is where each method's `TRANSACTION_` number comes from; the
 *     plan is kept for the life of the process, so no poll ever parses a DEX;
 *  2. a worker thread (`MN-MCU-LIVE`) binds both services with `BIND_AUTO_CREATE`, waits up to
 *     [BIND_TIMEOUT_MS], and then transacts only the getters in [McuLiveValue] every [POLL_MS];
 *  3. the result is one immutable [McuLiveState], published to whoever listens. The screens read
 *     it on their own thread; nothing is touched on the main thread, and no call is ever a setter.
 *
 * ## When it cannot read
 *
 * A unit that is not there (`com.ts.MainUI` absent — every phone and emulator), a service that
 * refuses the bind (`SecurityException`: not exported, a signature permission), a binder that has
 * gone away, a DEX without the interface, a getter that never answers: each is one [McuLiveState.note]
 * and a backoff, never a crash and never a blocked screen. The backoff starts at 2 s, doubles to
 * 30 s, and resets as soon as one poll succeeds.
 *
 * ## Lifecycle
 *
 * [start] and [stop] are counted by owner, so the launcher and the settings screen can both hold
 * it: the engine runs while at least one of them is alive and ends when the last one is destroyed.
 * The binding lives only as long as the engine, so the vendor's service is left as it was found.
 */
internal object McuLiveClient {

    /** How often the getters are asked. The brief's 100–150 ms, and the HUD's own pace. */
    private const val POLL_MS = 120L

    /** How long one `bindService` may take before the service is written down as unanswered. */
    private const val BIND_TIMEOUT_MS = 1_200L

    /** How long one whole poll may take: twelve local transacts answer in a few milliseconds. */
    private const val POLL_TIMEOUT_MS = 500L

    private const val FIRST_BACKOFF_MS = 2_000L
    private const val MAX_BACKOFF_MS = 30_000L

    /** How often a unit that is not installed is looked for again (it never appears on a phone). */
    private const val UNIT_RECHECK_MS = 60_000L

    /** How often an APK whose DEX carried no interface is read again. */
    private const val PLAN_RETRY_MS = 300_000L

    /** The one answer every screen reads. Written on the poll thread, read anywhere. */
    @Volatile
    var state: McuLiveState = McuLiveState()
        private set

    private val listeners = CopyOnWriteArrayList<(McuLiveState) -> Unit>()

    /** The owners holding the engine up (the launcher, the settings screen). */
    private val owners = LinkedHashSet<Any>()

    private var engine: Engine? = null

    /** Starts the engine for [owner]; a second call from the same owner changes nothing. */
    fun start(owner: Any, context: Context) {
        synchronized(this) {
            if (!owners.add(owner)) return
            if (engine == null) {
                engine = Engine(context.applicationContext).also { it.start() }
            }
        }
    }

    /** Releases [owner]'s hold; the last one stops the engine and unbinds. */
    fun stop(owner: Any) {
        synchronized(this) {
            if (!owners.remove(owner)) return
            if (owners.isEmpty()) {
                engine?.stop()
                engine = null
            }
        }
    }

    fun addListener(listener: (McuLiveState) -> Unit) {
        listeners.addIfAbsent(listener)
    }

    fun removeListener(listener: (McuLiveState) -> Unit) {
        listeners.remove(listener)
    }

    /**
     * Hands a new state to every listener, but only when a value really changed: the poll runs
     * eight times a second and a parked car answers the same numbers each time.
     */
    internal fun publish(next: McuLiveState) {
        val previous = state
        state = next
        if (previous == next || previous.sameValuesAs(next)) return
        for (listener in listeners) {
            runCatching { listener(next) }
        }
    }

    // ------------------------------------------------------------------ engine

    private class Engine(private val app: Context) {

        private val running = AtomicBoolean(true)
        private var thread: Thread? = null

        fun start() {
            if (thread != null) return
            thread = Thread({ loop() }, "MN-MCU-LIVE").apply { isDaemon = true }.also { it.start() }
        }

        fun stop() {
            running.set(false)
            thread?.interrupt()
            thread = null
        }

        private fun loop() {
            var backoff = FIRST_BACKOFF_MS
            var plans: List<McuLivePlan>? = null
            var planNote = ""
            var plansTried = false
            while (running.get()) {
                // v5.26 — one turn of the engine can never end the thread. Everything below used to
                // be reached only through paths that catch their own failures; a throw from a path
                // that did not (a vendor APK that is unreadable in a new way, a publish into a
                // listener, an OutOfMemory on the DEX walk) would have been an uncaught exception on
                // `MN-MCU-LIVE`, which the platform treats as a crash of the whole launcher.
                val keepGoing = try {
                    if (!unitInstalled()) {
                        // Not the unit: nothing to bind, and saying so once is enough. A phone or an
                        // emulator runs with the OBD adapter alone, exactly as before v5.24.
                        publish(McuLiveState(note = "올인원($MCU_UNIT_PACKAGE) 없음"))
                        sleep(UNIT_RECHECK_MS)
                    } else {
                        if (plans == null && !plansTried) {
                            plansTried = true
                            // Read once per process: which methods exist and by which number they are called.
                            val loaded = loadPlans()
                            plans = loaded.first
                            planNote = loaded.second
                        }
                        val ready = plans.orEmpty()
                        if (ready.isEmpty()) {
                            publish(McuLiveState(note = planNote.ifBlank { "인터페이스를 읽지 못함" }))
                            sleep(PLAN_RETRY_MS)
                        } else {
                            val polled = session(ready)
                            if (!running.get()) return
                            if (polled) backoff = FIRST_BACKOFF_MS
                            if (sleep(backoff)) {
                                backoff = (backoff * 2).coerceAtMost(MAX_BACKOFF_MS)
                                true
                            } else {
                                false
                            }
                        }
                    }
                } catch (error: Throwable) {
                    val note = "채널 예외: " + (
                        error.message?.takeIf { it.isNotBlank() } ?: error.javaClass.simpleName
                        ).take(80)
                    ObdLog.add("MCU 실시간 · $note")
                    runCatching { publish(McuLiveState(note = note)) }
                    if (sleep(backoff)) {
                        backoff = (backoff * 2).coerceAtMost(MAX_BACKOFF_MS)
                        true
                    } else {
                        false
                    }
                }
                if (!keepGoing) return
            }
        }

        /** One bind of both services, polled until the channel dies. True when a value answered. */
        private fun session(plans: List<McuLivePlan>): Boolean {
            val carPlan = plans.firstOrNull { it.interfaceName == MCU_CAR_INTERFACE }
            val functionPlan = plans.firstOrNull { it.interfaceName == MCU_FUNCTION_INTERFACE }
            val car = Conn(app, MCU_UNIT_PACKAGE, MCU_CAR_SERVICE)
                .also { if (carPlan != null) it.open() }
            val function = Conn(app, MCU_UNIT_PACKAGE, MCU_FUNCTION_SERVICE)
                .also { if (functionPlan != null) it.open() }
            val carBinder = car.binder
            val functionBinder = function.binder
            if (carBinder == null && functionBinder == null) {
                val reason = car.reason ?: function.reason ?: "이유 없음"
                publish(McuLiveState(note = "바인딩 실패: $reason"))
                function.close()
                car.close()
                return false
            }
            var note = ""
            var polled = 0
            var tick = 0
            val poller = Poller()
            try {
                while (running.get()) {
                    if (carBinder != null && !carBinder.isBinderAlive) {
                        note = "차 서비스 연결 끊김"
                        break
                    }
                    if (functionBinder != null && !functionBinder.isBinderAlive) {
                        note = "기능 서비스 연결 끊김"
                        break
                    }
                    // v5.25 — the fast values (the speed first of all) are asked on every tick;
                    // the ones that cannot move between two ticks are asked once a second.
                    val wanted = McuLiveValue.valuesForTick(tick++)
                    val answers = poller.poll(carPlan, carBinder, functionPlan, functionBinder, wanted)
                    if (answers == null) {
                        note = "폴링 ${POLL_TIMEOUT_MS}ms 무응답"
                        break
                    }
                    publish(
                        state.merged(
                            answers = answers,
                            carBound = carBinder != null,
                            functionBound = functionBinder != null,
                            updatedAt = SystemClock.elapsedRealtime()
                        )
                    )
                    polled++
                    if (!sleep(POLL_MS)) break
                }
            } catch (error: Throwable) {
                note = "폴링 실패: " + (
                    error.message?.takeIf { it.isNotBlank() } ?: error.javaClass.simpleName
                    ).take(80)
            } finally {
                poller.close()
                function.close()
                car.close()
                // The values go with the connection: a frozen 48 km/h must never outlive the
                // channel that said it. The HUD falls back to the vLinker on the next reading.
                publish(McuLiveState(note = note.ifBlank { "연결 종료" }))
            }
            return polled > 0
        }

        /** True when the unit's own software is installed — the only case worth binding. */
        private fun unitInstalled(): Boolean = runCatching {
            app.packageManager.getApplicationInfo(MCU_UNIT_PACKAGE, 0).enabled
        }.getOrDefault(false)

        /**
         * The two interfaces' read plans, read from the vendor APK's DEX.
         *
         * `com.ts.car.client` is tried first because v5.21 found the compiler's `$Stub` there, then
         * `com.ts.MainUI` — v5.23's press proved both carry the interfaces, and reading stops as
         * soon as both are known. The walk is the same one the settings press uses
         * ([McuAidl.interfaces]); the per-entry size caps are the probe's, so a 60 MB vendor APK
         * cannot stall the launcher's start.
         */
        private fun loadPlans(): Pair<List<McuLivePlan>, String> {
            val found = LinkedHashMap<String, McuAidlInterface>()
            for (pkg in listOf(MCU_CLIENT_PACKAGE, MCU_UNIT_PACKAGE)) {
                runCatching { readInterfaces(pkg, found) }
                if (found.containsKey(MCU_CAR_INTERFACE) &&
                    found.containsKey(MCU_FUNCTION_INTERFACE)
                ) {
                    break
                }
            }
            val plans = mcuPlans(found.values.toList())
            val missing = plans.filter { it.missing.isNotEmpty() }.joinToString(" · ") { plan ->
                shortInterface(plan.interfaceName) + " " +
                    plan.missing.joinToString(",") { it.method } + " 없음"
            }
            val note = when {
                plans.isEmpty() ->
                    "DEX에서 ${shortInterface(MCU_CAR_INTERFACE)}·" +
                        "${shortInterface(MCU_FUNCTION_INTERFACE)} 메서드를 읽지 못함 " +
                        "(인터페이스 ${found.size}개)"
                else -> missing
            }
            val detail = plans.joinToString(" / ") { it.describe() }
            if (detail.isNotBlank()) ObdLog.add("MCU 실시간 계획 $detail")
            return plans to note
        }

        /** One package's every `classes*.dex`, read as classes and merged into [into]. */
        private fun readInterfaces(pkg: String, into: MutableMap<String, McuAidlInterface>) {
            val source = runCatching {
                app.packageManager.getApplicationInfo(pkg, 0).sourceDir
            }.getOrNull()
            if (source.isNullOrBlank()) return
            ZipFile(source).use { zip ->
                var walked = 0L
                var taken = 0
                val entries = zip.entries()
                while (entries.hasMoreElements() && taken < MAX_DEX_ENTRIES && walked < MAX_DEX_BYTES) {
                    val entry = entries.nextElement()
                    if (!DEX_ENTRY.matches(entry.name)) continue
                    if (entry.size < MIN_DEX_BYTES || entry.size > MAX_DEX_BYTES) continue
                    val bytes = runCatching { zip.getInputStream(entry).use { it.readBytes() } }
                        .getOrNull() ?: continue
                    walked += bytes.size
                    taken++
                    for (iface in runCatching { McuAidl.interfaces(bytes, pkg) }
                        .getOrDefault(emptyList())) {
                        into[iface.name] = McuAidl.merge(into[iface.name], iface)
                    }
                }
            }
        }
    }

    // ---------------------------------------------------------------- binding

    /**
     * One `bindService` of one of the unit's services.
     *
     * `BIND_AUTO_CREATE` starts a service that is not running, which is exactly what v5.21's probe
     * already did once per press and v5.23 eight times; keeping the connection open for the session
     * is the same act, held. The connection is always unbound by [close], and a refused bind is
     * kept as [reason] rather than thrown.
     */
    private class Conn(private val app: Context, pkg: String, cls: String) {
        private val intent = Intent().setClassName(pkg, cls)
        private val reference = AtomicReference<IBinder?>(null)
        private val latch = CountDownLatch(1)
        private var bound = false

        /** Why the platform did not hand a binder. */
        @Volatile
        var reason: String? = null
            private set

        private val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                reference.set(binder)
                latch.countDown()
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                // The binder is checked for liveness on every poll; the unbind below is ours.
                reference.set(null)
            }
        }

        /** The binder, if it is still alive. */
        val binder: IBinder?
            get() = reference.get()?.takeIf { runCatching { it.isBinderAlive }.getOrDefault(false) }

        fun open() {
            bound = try {
                app.bindService(intent, connection, Context.BIND_AUTO_CREATE)
            } catch (error: SecurityException) {
                reason = "SecurityException: " + (error.message ?: "사유 없음")
                false
            } catch (error: Throwable) {
                val message = error.message?.takeIf { it.isNotBlank() }
                reason = error.javaClass.simpleName + (if (message == null) "" else ": " + message.take(60))
                false
            }
            if (!bound) return
            try {
                latch.await(BIND_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            } catch (interrupted: InterruptedException) {
                Thread.currentThread().interrupt()
            }
            if (reference.get() == null) {
                reason = reason ?: "${BIND_TIMEOUT_MS}ms 무응답"
            } else if (binder == null) {
                reason = "바인더 종료"
            }
        }

        fun close() {
            if (!bound) return
            bound = false
            runCatching { app.unbindService(connection) }
        }
    }

    // ------------------------------------------------------------------- poll

    /**
     * One poll, run on its own thread so a vendor method that never answers cannot hold the poll
     * loop: a poll that misses [POLL_TIMEOUT_MS] is abandoned with its thread and the loop rebinds.
     */
    private class Poller {
        private var executor = newExecutor()

        fun poll(
            carPlan: McuLivePlan?,
            carBinder: IBinder?,
            functionPlan: McuLivePlan?,
            functionBinder: IBinder?,
            wanted: Set<McuLiveValue> = McuLiveValue.values().toSet()
        ): Map<McuLiveValue, Any?>? {
            if (carPlan == null && functionPlan == null) return emptyMap()
            val future = executor.submit(
                Callable {
                    val out = HashMap<McuLiveValue, Any?>(wanted.size)
                    if (carPlan != null && carBinder != null) {
                        out.putAll(mcuPoll(carBinder, carPlan, wanted))
                    }
                    if (functionPlan != null && functionBinder != null) {
                        out.putAll(mcuPoll(functionBinder, functionPlan, wanted))
                    }
                    out
                }
            )
            return try {
                future.get(POLL_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            } catch (timeout: TimeoutException) {
                // A native `transact` cannot be interrupted; the thread is left behind and a fresh
                // one takes the next connection.
                future.cancel(true)
                reset()
                null
            } catch (error: ExecutionException) {
                throw error.cause ?: error
            } catch (interrupted: InterruptedException) {
                Thread.currentThread().interrupt()
                null
            }
        }

        fun close() {
            runCatching { executor.shutdownNow() }
        }

        private fun reset() {
            close()
            executor = newExecutor()
        }

        private fun newExecutor() = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "MN-MCU-CALL").apply { isDaemon = true }
        }
    }

    private const val MAX_DEX_ENTRIES = 8
    private const val MAX_DEX_BYTES = 24L * 1024L * 1024L
    private const val MIN_DEX_BYTES = 0x70L
    private val DEX_ENTRY = Regex("^classes(\\d*)\\.dex$")

    /** Sleeps [ms], returning false when the engine was stopped (the interrupt ends the loop). */
    private fun sleep(ms: Long): Boolean = try {
        Thread.sleep(ms)
        true
    } catch (interrupted: InterruptedException) {
        Thread.currentThread().interrupt()
        false
    }
}
