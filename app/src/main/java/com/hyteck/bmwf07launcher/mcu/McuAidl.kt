package com.hyteck.bmwf07launcher.mcu

import android.os.IBinder
import android.os.Parcel
import android.os.SystemClock
import java.util.Locale
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * v5.22 (2026-12-07) — the unit's own AIDL, read from its DEX and then **read from**, once.
 *
 * v5.21 proved the wall is not there: `com.ts.MainUI`'s `.tsspeechlib.car.TsCarService` bound in
 * 36 ms and handed over a binder whose descriptor is `com.ts.tsspeechlib.car.ITsSpeechCar`. What is
 * behind that binder was still unknown, because a `bindService` connection says nothing about the
 * methods. This object fills both halves:
 *
 *  1. [interfaces] parses the vendor's DEX as classes ([DexClasses]) and returns the AIDL
 *     interfaces it carries — the interface class's every method with its parameter and return
 *     types, and the numbers of the `TRANSACTION_*` constants in the matching `$Stub`, which is the
 *     code a `transact` call needs.
 *  2. [callGetters] walks that binder once, for the methods that are **strictly read-only**, and
 *     writes down what each one returned. The rule is [isReadOnly]: a name that is `get…`/`is…`, no
 *     parameters, a return type that is a primitive or a `String`, and not one mutating verb
 *     anywhere in the name. Everything else — setters, `open`, `close`, `send`, `cmd`, `write`,
 *     `reset`, `control`, methods that take an argument — is printed but **never called**. That list
 *     is the whole contract of this class: no method that could change the car is reachable from it.
 *
 * No reflection and no `DexClassLoader`: the interface is not loaded, it is spoken to as a binder
 * with a plain [Parcel] transaction — the same call `ITsSpeechCar.Stub.Proxy` would make, without
 * needing the vendor's class on this app's classpath.
 *
 * Every call runs on its own worker thread with a timeout, so a vendor method that never answers
 * costs the press one line (`500ms 무응답`) instead of hanging the settings screen. The binder is
 * unbound by the caller right after, on the probe's thread.
 */
internal object McuAidl {

    /** The one interface the brief names, and the one the bound binder reports. */
    const val PRIMARY = "com.ts.tsspeechlib.car.ITsSpeechCar"

    /** How many read-only calls one press makes. */
    const val CALL_BUDGET = 20

    /** How long one call may take before it is written down as unanswered. */
    const val CALL_TIMEOUT_MS = 500L

    /** The return types whose reply can be read without a parcelable and a class loader. */
    private val SIMPLE_RETURNS = setOf(
        "int", "long", "short", "byte", "char", "boolean", "float", "double",
        "java.lang.String"
    )

    /** A getter's shape: `getSpeed`, `isCarOn` — a verb, a capital, then a name. */
    private val GETTER = Regex("^(get|is)[A-Z][A-Za-z0-9_]{0,60}$")

    /**
     * Verbs that change the unit or the car. A name that carries one is not called even when it
     * starts with `get` — `getAndReset`, `getSettings`, `getCmdState` are all left alone, because a
     * false negative costs one value and a false positive sends a command to the car.
     */
    private val MUTATING = listOf(
        "set", "open", "close", "send", "control", "cmd", "write", "reset", "clear", "delete",
        "remove", "put", "add", "start", "stop", "kill", "reboot", "factory", "update", "install",
        "uninstall", "save", "load", "init", "flush", "force", "sync", "lock", "unlock", "toggle",
        "enable", "disable", "switch", "exec"
    )

    /** A class name that is an AIDL interface: `I` + a capital, no `$`, in a package. */
    private fun isInterfaceName(name: String): Boolean {
        if (!name.contains('.') || name.contains('$')) return false
        val simple = name.substringAfterLast('.')
        return simple.length in 2..64 && simple[0] == 'I' && simple[1].isUpperCase() &&
            simple.all { it.isLetterOrDigit() || it == '_' }
    }

    /**
     * The AIDL interfaces one DEX entry carries, most useful first.
     *
     * Only `com.ts.*` classes are decoded, and only the three shapes the AIDL compiler writes —
     * the interface, its `$Stub` and its `$Stub$Proxy` — so the walk costs one class table and a
     * handful of member tables whatever the APK's size. An interface counts only when its `$Stub`
     * is in the same file: that is the compiler's own signature, and it is what proves the methods
     * were meant to be called across a binder.
     */
    fun interfaces(bytes: ByteArray, pkg: String): List<McuAidlInterface> {
        val classes = DexClasses.classes(bytes) { name ->
            name.startsWith("com.ts.") &&
                (isInterfaceName(name) || name.endsWith("\$Stub") || name.endsWith("\$Proxy"))
        }
        if (classes.isEmpty()) return emptyList()
        val byName = classes.associateBy { it.name }
        val out = ArrayList<McuAidlInterface>()
        for (found in classes) {
            if (!isInterfaceName(found.name)) continue
            val stub = byName[found.name + "\$Stub"]
            if (stub == null) continue
            val proxy = byName[found.name + "\$Stub\$Proxy"] != null
            val codes = transactions(stub)
            val methods = found.methods
                .filter { it.name != "<init>" && it.name != "<clinit>" }
                .map { method ->
                    McuAidlMethod(
                        name = method.name,
                        ret = method.ret,
                        params = method.params,
                        transaction = codes[method.name]
                    )
                }
                // The DEX lists methods by name; the interface's own order is the order of the
                // numbers it calls them by, so that is the order the box shows them in.
                .sortedWith(compareBy({ it.transaction ?: Int.MAX_VALUE }, { it.name }))
            out.add(
                McuAidlInterface(
                    name = found.name,
                    pkg = pkg,
                    methods = methods,
                    stub = true,
                    proxy = proxy,
                    note = if (methods.isEmpty()) "인터페이스에 메서드 없음" else null
                )
            )
        }
        return out.sortedWith(compareBy({ rank(it.name) }, { it.name }))
    }

    /**
     * `ITsSpeechCar` first, then the rest of its own package, then the speech library behind it,
     * then the client's own interfaces, then anything else that is an AIDL under `com.ts.`.
     */
    fun rank(name: String): Int = when {
        name == PRIMARY -> 0
        name.startsWith("com.ts.tsspeechlib.car.") -> 1
        name.startsWith("com.ts.tsspeechlib.") -> 2
        name.startsWith("com.ts.car.") -> 3
        else -> 4
    }

    /** The stub's `TRANSACTION_*` constants by method name; an unknown constant is left out. */
    private fun transactions(stub: DexClasses.Found): Map<String, Int> {
        val out = HashMap<String, Int>()
        for (field in stub.fields) {
            if (!field.name.startsWith("TRANSACTION_")) continue
            val value = field.value ?: continue
            out[field.name.removePrefix("TRANSACTION_")] = value
        }
        return out
    }

    /**
     * Two readings of the same interface (one APK may keep the interface in `classes.dex` and its
     * stub in `classes2.dex`) merged into one: methods by name, each one's transaction number
     * filled in from whichever reading had it, and a method list that is not empty preferred.
     */
    fun merge(first: McuAidlInterface?, second: McuAidlInterface): McuAidlInterface {
        if (first == null) return second
        if (second.name != first.name) return first
        val methods = LinkedHashMap<String, McuAidlMethod>()
        for (method in first.methods) {
            methods[method.name] = method.copy(transaction = method.transaction ?: second.methods
                .firstOrNull { it.name == method.name }?.transaction)
        }
        for (method in second.methods) {
            val known = methods[method.name]
            if (known == null) {
                methods[method.name] = method
            } else if (known.transaction == null && method.transaction != null) {
                methods[method.name] = known.copy(transaction = method.transaction)
            }
        }
        return first.copy(
            methods = methods.values.toList(),
            stub = first.stub || second.stub,
            proxy = first.proxy || second.proxy,
            note = first.note ?: second.note
        )
    }

    /**
     * True only for a method this probe may call: no parameters, a primitive or `String` return,
     * a `get`/`is` name, and no mutating verb anywhere in that name.
     */
    fun isReadOnly(name: String, ret: String, params: List<String>): Boolean {
        if (params.isNotEmpty()) return false
        if (ret !in SIMPLE_RETURNS) return false
        if (!GETTER.matches(name)) return false
        val lower = name.lowercase(Locale.US)
        return MUTATING.none { lower.contains(it) }
    }

    /** The short form of a type for the box: `java.lang.String` → `String`, `int` → `int`. */
    fun short(type: String): String = DexClasses.shortType(type)

    /**
     * Walks [binder] once for [methods] (already filtered to read-only ones), at most [budget]
     * calls, each with [perCallMs] to answer.
     *
     * The calls are made on one worker thread so that a vendor method that never returns cannot
     * hold the probe's thread; on a timeout the worker is abandoned (a native `transact` cannot be
     * interrupted) and **the remaining calls are not attempted**, because every later one would be
     * queued behind the same stuck thread.
     */
    fun callGetters(
        binder: IBinder,
        descriptor: String,
        methods: List<McuAidlMethod>,
        budget: Int = CALL_BUDGET,
        perCallMs: Long = CALL_TIMEOUT_MS
    ): List<McuCall> {
        val out = ArrayList<McuCall>()
        val worker = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "MN-AIDL").apply { isDaemon = true }
        }
        try {
            for (method in methods) {
                if (out.size >= budget) break
                // The caller is meant to pass `readOnly` only; this second check is the one that
                // makes that guarantee hold whatever the caller passes.
                if (!method.readOnly) continue
                val code = method.transaction ?: continue
                val began = SystemClock.elapsedRealtime()
                val future = worker.submit(Callable { readOne(binder, descriptor, method, code) })
                val call = try {
                    future.get(perCallMs, TimeUnit.MILLISECONDS)
                } catch (timeout: TimeoutException) {
                    future.cancel(true)
                    McuCall(
                        method = method.signature,
                        code = code,
                        ok = false,
                        ms = SystemClock.elapsedRealtime() - began,
                        note = "${perCallMs}ms 무응답"
                    )
                } catch (error: Throwable) {
                    McuCall(
                        method = method.signature,
                        code = code,
                        ok = false,
                        ms = SystemClock.elapsedRealtime() - began,
                        note = "호출 실패: " + ((error.cause ?: error).javaClass.simpleName)
                    )
                }
                out.add(call)
                // The worker is stuck on a call that never answered: stop here rather than queue.
                if (!call.ok && call.note?.endsWith("무응답") == true) break
            }
        } finally {
            worker.shutdownNow()
        }
        return out
    }

    /**
     * One `transact`, the way the AIDL compiler's own `Proxy` makes it: an interface token, then
     * the call by its number, then the exception code and the value read back.
     */
    private fun readOne(
        binder: IBinder,
        descriptor: String,
        method: McuAidlMethod,
        code: Int
    ): McuCall {
        val began = SystemClock.elapsedRealtime()
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            data.writeInterfaceToken(descriptor)
            val sent = binder.transact(code, data, reply, 0)
            val ms = SystemClock.elapsedRealtime() - began
            if (!sent) {
                return McuCall(method.signature, code, ok = false, ms = ms, note = "oneway·응답 없음")
            }
            // `onTransact` writes the exception code first; a refusal arrives here as a throw.
            reply.readException()
            if (method.ret != "void" && reply.dataAvail() <= 0) {
                return McuCall(method.signature, code, ok = false, ms = ms, note = "값 없음")
            }
            val value = readValue(reply, method.ret)
            return McuCall(method.signature, code, value = value, ok = true, ms = ms)
        } catch (error: Throwable) {
            return McuCall(
                method = method.signature,
                code = code,
                ok = false,
                ms = SystemClock.elapsedRealtime() - began,
                note = (error.message?.takeIf { it.isNotBlank() } ?: error.javaClass.simpleName)
                    .take(80)
            )
        } finally {
            runCatching { data.recycle() }
            runCatching { reply.recycle() }
        }
    }

    /** The reply's value read as its declared type; the caller only sends simple types here. */
    private fun readValue(reply: Parcel, ret: String): String = when (ret) {
        "int", "short", "byte" -> reply.readInt().toString()
        "long" -> reply.readLong().toString()
        "char" -> reply.readInt().toChar().toString()
        "boolean" -> (reply.readInt() != 0).toString()
        "float" -> "%.1f".format(Locale.US, reply.readFloat())
        "double" -> "%.1f".format(Locale.US, reply.readDouble())
        "java.lang.String" -> reply.readString()?.let { "\"" + it.take(40) + "\"" } ?: "null"
        else -> "(미지원)"
    }
}
