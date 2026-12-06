package com.hyteck.bmwf07launcher.obd

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothSocket
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Build
import android.os.SystemClock
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * v4.20 — what the ELM327 session needs from a link: bytes in, bytes out.
 *
 * Two links implement it, because the unit's Bluetooth firmware fights the first one:
 *
 *  - [ClassicLink] — `vLinker BM-Android` over RFCOMM/SPP. The device pairs with PIN **1234**, but
 *    this head unit's `BT1731` stack fills `0000` into every pairing prompt by itself. The PIN is
 *    therefore forced from [BluetoothPairing], which aborts the system prompt and answers it.
 *  - [BleLink] — `vLinker BM-IOS` / `vLinker BM+` over BLE GATT. BLE needs **no pairing at all**,
 *    which sidesteps that firmware quirk completely; it is the path the manager tries first.
 *
 * Every call blocks. They are made only from the single `MN-OBD` thread, never from the UI thread.
 */
interface ObdLink {
    /** "BLE" / "Classic SPP", shown in the settings screen. */
    val label: String

    val deviceName: String?

    val deviceAddress: String?

    fun open(): Boolean

    fun close()

    fun isOpen(): Boolean

    /** Writes one frame; false means the link is gone and the caller should drop it. */
    fun write(bytes: ByteArray): Boolean

    /**
     * Blocks up to [timeoutMs] for the first bytes and returns what arrived (empty on timeout).
     * The ELM327 layer keeps calling it until it has read the `>` prompt.
     */
    fun read(timeoutMs: Long): ByteArray
}

// ---------------------------------------------------------------------------------- classic SPP

/**
 * RFCOMM link to an already paired `vLinker BM-Android`.
 *
 * `createRfcommSocketToServiceRecord` is the documented route. Some cheap OBD dongles publish no
 * SDP record at all, so when it fails the hidden `createRfcommSocket(1)` channel-1 socket is tried
 * the way every OBD app does; both live behind try/catch and a failed socket is closed at once.
 *
 * v5.17: the Bluetooth calls are made only after the settings screen asked for the runtime
 * permissions, and each is inside a try/catch — the suppression states that, without changing the
 * permission flow.
 */
@SuppressLint("MissingPermission")
class ClassicLink(
    private val adapter: BluetoothAdapter,
    private val address: String,
    override val deviceName: String?
) : ObdLink {

    override val label = "Classic SPP"

    override val deviceAddress: String = address

    private var socket: BluetoothSocket? = null
    private var input: InputStream? = null
    private var output: OutputStream? = null

    override fun isOpen(): Boolean = socket?.isConnected == true

    @SuppressLint("MissingPermission")
    override fun open(): Boolean {
        val device = try {
            adapter.getRemoteDevice(address)
        } catch (e: IllegalArgumentException) {
            ObdLog.add("Classic: 주소를 읽을 수 없습니다 $address")
            return false
        }
        if (device.bondState != BluetoothDevice.BOND_BONDED) {
            ObdLog.add("Classic: ${device.name ?: address} 가 아직 페어링되지 않았습니다")
            return false
        }
        try {
            adapter.cancelDiscovery()
        } catch (e: Exception) {
            // Discovery was not running.
        }

        val opened = openSocket(device)
        if (opened == null) {
            ObdLog.add("Classic: RFCOMM 연결 실패")
            return false
        }
        return try {
            socket = opened
            input = opened.inputStream
            output = opened.outputStream
            true
        } catch (e: Exception) {
            ObdLog.add("Classic: 스트림을 열 수 없습니다 (${e.javaClass.simpleName})")
            close()
            false
        }
    }

    private fun openSocket(device: BluetoothDevice): BluetoothSocket? {
        return try {
            val standard = device.createRfcommSocketToServiceRecord(SPP_UUID)
            standard.connect()
            ObdLog.add("Classic: SPP(표준 UUID) 연결 성공")
            standard
        } catch (e: Exception) {
            ObdLog.add("Classic: 표준 SPP 실패 (${e.javaClass.simpleName}) — 채널 1로 재시도")
            openChannelOne(device)
        }
    }

    private fun openChannelOne(device: BluetoothDevice): BluetoothSocket? {
        return try {
            val method = device.javaClass.getMethod("createRfcommSocket", Int::class.javaPrimitiveType)
            val socket = method.invoke(device, 1) as BluetoothSocket
            socket.connect()
            ObdLog.add("Classic: 채널 1 소켓으로 연결 성공")
            socket
        } catch (e: Exception) {
            ObdLog.add("Classic: 채널 1도 실패 (${e.javaClass.simpleName})")
            null
        }
    }

    override fun write(bytes: ByteArray): Boolean {
        val stream = output ?: return false
        return try {
            stream.write(bytes)
            stream.flush()
            true
        } catch (e: IOException) {
            ObdLog.add("Classic: 쓰기 실패 (${e.message ?: e.javaClass.simpleName})")
            false
        }
    }

    override fun read(timeoutMs: Long): ByteArray {
        val stream = input ?: return ByteArray(0)
        val out = ByteArrayOutputStream()
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        try {
            while (SystemClock.elapsedRealtime() < deadline) {
                val available = stream.available()
                if (available > 0) {
                    val buffer = ByteArray(available)
                    val read = stream.read(buffer)
                    if (read <= 0) break
                    out.write(buffer, 0, read)
                    // A short pause lets the rest of a line arrive in one go.
                    if (out.size() > 0) {
                        try {
                            Thread.sleep(15)
                        } catch (ignored: InterruptedException) {
                            Thread.currentThread().interrupt()
                            break
                        }
                        if (stream.available() == 0) break
                    }
                } else {
                    Thread.sleep(20)
                }
            }
        } catch (e: Exception) {
            ObdLog.add("Classic: 읽기 실패 (${e.message ?: e.javaClass.simpleName})")
        }
        return out.toByteArray()
    }

    override fun close() {
        try {
            input?.close()
        } catch (e: Exception) {
            // already gone
        }
        try {
            output?.close()
        } catch (e: Exception) {
            // already gone
        }
        try {
            socket?.close()
        } catch (e: Exception) {
            // already gone
        }
        input = null
        output = null
        socket = null
    }

    companion object {
        /** The serial-port profile every ELM327 clone speaks. */
        val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    }
}

// ---------------------------------------------------------------------------------------- BLE

/**
 * BLE GATT link to a `vLinker BM-IOS` / `vLinker BM+`.
 
 * The manual tells Android users not to pair these names in the system settings — the adapter is
 * meant to be opened straight over BLE by the app, and that is exactly what this does: scan by
 * advertised name, connect GATT, discover services, and take the first write/notify pair the
 * adapter exposes.
 *
 * ## Which characteristic
 *
 * vLinker/Vgate adapters normally publish the FFF0 profile (`FFF1` notify, `FFF2` write), with
 * FFE0/FFE1 and the Nordic UART profile as common alternatives. The selection is therefore
 * dynamic, scored by service and characteristic UUID, so a firmware revision that renames them
 * still connects; the chosen UUIDs are logged for the report.
 *
 * v5.17: as with [ClassicLink], the runtime permissions are asked for by the settings screen and
 * every GATT call is guarded; the suppression only tells lint so.
 */
@SuppressLint("MissingPermission")
class BleLink(
    private val context: Context,
    private val adapter: BluetoothAdapter
) : ObdLink {

    override val label = "BLE"

    override var deviceName: String? = null
        private set

    override var deviceAddress: String? = null
        private set

    private var gatt: BluetoothGatt? = null
    private var notifyChar: BluetoothGattCharacteristic? = null
    private var writeChar: BluetoothGattCharacteristic? = null

    @Volatile
    private var connected = false

    @Volatile
    private var opLatch = CountDownLatch(0)

    private var connectLatch = CountDownLatch(1)
    private var servicesLatch = CountDownLatch(1)

    /** A byte queue, so a notification cut in two by the stack is still read in order. */
    private val rx = LinkedBlockingQueue<Byte>(8192)

    override fun isOpen(): Boolean = connected && gatt != null

    @SuppressLint("MissingPermission")
    override fun open(): Boolean {
        val found = scanForAdapter() ?: run {
            ObdLog.add("BLE: vLinker를 찾지 못했습니다")
            return false
        }
        deviceName = found.name
        deviceAddress = found.address
        ObdLog.add("BLE: ${found.name ?: "이름 없음"} (${found.address}) 연결 시도")

        rx.clear()
        connected = false
        connectLatch = CountDownLatch(1)
        servicesLatch = CountDownLatch(1)
        val newGatt = try {
            found.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
        } catch (e: Exception) {
            ObdLog.add("BLE: connectGatt 실패 (${e.javaClass.simpleName})")
            null
        }
        if (newGatt == null) return false
        gatt = newGatt

        if (!connectLatch.await(15, TimeUnit.SECONDS) || !connected) {
            ObdLog.add("BLE: 연결 시간 초과 (15초)")
            close()
            return false
        }
        ObdLog.add("BLE: GATT 연결됨, 서비스 확인 중")
        try {
            newGatt.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH)
            newGatt.requestMtu(185)
        } catch (e: Exception) {
            // Optional; the default MTU is enough for ELM327 lines.
        }
        if (!servicesLatch.await(10, TimeUnit.SECONDS)) {
            ObdLog.add("BLE: 서비스 검색 시간 초과")
            close()
            return false
        }
        if (!enableNotifications(newGatt)) {
            close()
            return false
        }
        // Some adapter firmwares drop the first write sent too soon after discovery.
        try {
            Thread.sleep(300)
        } catch (ignored: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        return true
    }

    // ------------------------------------------------------------------ scan

    @SuppressLint("MissingPermission")
    private fun scanForAdapter(): BluetoothDevice? {
        val scanner = try {
            adapter.bluetoothLeScanner
        } catch (e: Exception) {
            null
        }
        if (scanner == null) {
            ObdLog.add("BLE: 스캐너를 열 수 없습니다 (블루투스 꺼짐?)")
            return null
        }
        val found = LinkedHashMap<String, Pair<BluetoothDevice, String?>>()
        val done = CountDownLatch(1)
        val bestScore = java.util.concurrent.atomic.AtomicInteger(0)

        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val device = result.device ?: return
                val name = result.scanRecord?.deviceName ?: try {
                    device.name
                } catch (e: Exception) {
                    null
                }
                val score = ObdNames.score(name)
                if (score <= 0) return
                found[device.address] = device to name
                if (score > bestScore.get()) {
                    bestScore.set(score)
                    // A vLinker by name is the right one; stop soon after so parking-lot BLE
                    // traffic does not keep the scan running.
                    if (score >= ObdNames.SCORE_VLINKER) {
                        ObdLog.add("BLE: 발견 ${name ?: device.address}")
                        done.countDown()
                    }
                }
            }

            override fun onScanFailed(errorCode: Int) {
                ObdLog.add("BLE: 스캔 실패 code=$errorCode")
                done.countDown()
            }
        }

        return try {
            val settings = ScanSettings.Builder()
                .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                .build()
            scanner.startScan(null, settings, callback)
            ObdLog.add("BLE: vLinker 검색 중…")
            val matched = done.await(12, TimeUnit.SECONDS)
            if (matched) {
                // Give a same-name sibling 1 s to show a better name, then take the best one.
                try {
                    Thread.sleep(700)
                } catch (ignored: InterruptedException) {
                    Thread.currentThread().interrupt()
                }
            }
            try {
                scanner.stopScan(callback)
            } catch (e: Exception) {
                // already stopped
            }
            if (found.isEmpty()) return null
            found.values.maxByOrNull { ObdNames.score(it.second) }?.first
        } catch (e: Exception) {
            ObdLog.add("BLE: 스캔 예외 (${e.javaClass.simpleName})")
            null
        }
    }

    // ------------------------------------------------------------------ GATT

    private val callback = object : BluetoothGattCallback() {

        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            ObdLog.add("BLE: 연결 상태 status=$status state=$newState")
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                connected = true
                connectLatch.countDown()
                try {
                    g.discoverServices()
                } catch (e: Exception) {
                    ObdLog.add("BLE: discoverServices 실패 (${e.javaClass.simpleName})")
                    servicesLatch.countDown()
                }
            } else {
                connected = false
                connectLatch.countDown()
                servicesLatch.countDown()
                opLatch.countDown()
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            // This callback lands on the main thread (BluetoothGatt's default handler): no I/O
            // and no waiting here — only the UUID choice, which is pure computation.
            try {
                chooseCharacteristics(g)
            } catch (e: Exception) {
                ObdLog.add("BLE: 특성 선택 실패 (${e.javaClass.simpleName})")
            }
            servicesLatch.countDown()
        }

        @Deprecated("Superseded by the API 33 overload; kept for the unit's Android 14 and older.")
        @Suppress("DEPRECATION")
        override fun onCharacteristicChanged(
            g: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic
        ) {
            enqueue(characteristic.value)
        }

        override fun onCharacteristicChanged(
            g: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray
        ) {
            enqueue(value)
        }

        override fun onCharacteristicWrite(
            g: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int
        ) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                ObdLog.add("BLE: 쓰기 콜백 status=$status")
            }
            opLatch.countDown()
        }

        override fun onDescriptorWrite(
            g: BluetoothGatt,
            descriptor: BluetoothGattDescriptor,
            status: Int
        ) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                ObdLog.add("BLE: CCCD 쓰기 status=$status")
            }
            opLatch.countDown()
        }

        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) {
            ObdLog.add("BLE: MTU=$mtu")
        }
    }

    private fun enqueue(value: ByteArray?) {
        if (value == null || value.isEmpty()) return
        for (byte in value) rx.offer(byte)
    }

    /**
     * Picks the write/notify pair. The FFF0 profile of the vLinker is preferred; the score then
     * falls back through FFE0, the Nordic UART service and finally any service that carries a
     * writable plus a notifying characteristic.
     */
    private fun chooseCharacteristics(g: BluetoothGatt) {
        val services = g.services ?: run {
            ObdLog.add("BLE: 서비스 목록이 비어 있습니다")
            return
        }
        var bestScore = -1
        var bestNotify: BluetoothGattCharacteristic? = null
        var bestWrite: BluetoothGattCharacteristic? = null
        var bestService = ""

        for (service in services) {
            val chars = service.characteristics ?: continue
            val serviceScore = ObdNames.serviceScore(service.uuid)
            val notifyChars = chars.filter {
                it.properties and (BluetoothGattCharacteristic.PROPERTY_NOTIFY or
                    BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0
            }
            val writeChars = chars.filter {
                it.properties and (BluetoothGattCharacteristic.PROPERTY_WRITE or
                    BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0
            }
            if (notifyChars.isEmpty() || writeChars.isEmpty()) continue
            // A generic service only counts when nothing better is present.
            val score = if (serviceScore > 0) serviceScore else 1
            if (score > bestScore) {
                bestScore = score
                bestService = service.uuid.toString()
                bestNotify = notifyChars.maxByOrNull { ObdNames.characteristicScore(it.uuid) }
                bestWrite = writeChars.maxByOrNull { ObdNames.characteristicScore(it.uuid) }
            }
        }

        val notify = bestNotify ?: run {
            ObdLog.add("BLE: notify 특성이 없습니다")
            return
        }
        val write = bestWrite ?: run {
            ObdLog.add("BLE: write 특성이 없습니다")
            return
        }
        notifyChar = notify
        writeChar = write
        ObdLog.add(
            "BLE: 서비스 ${ObdNames.short(bestService)} · notify ${ObdNames.short(notify.uuid)} · write ${ObdNames.short(write.uuid)}"
        )
    }

    /**
     * Turns notifications on. Runs on the `MN-OBD` thread, never in a GATT callback: the descriptor
     * write waits for its own callback, which would dead-lock the main thread it is delivered on.
     */
    private fun enableNotifications(g: BluetoothGatt): Boolean {
        val notify = notifyChar ?: return false
        if (!g.setCharacteristicNotification(notify, true)) {
            ObdLog.add("BLE: 알림 등록 실패")
            return false
        }
        val cccd = notify.getDescriptor(CCCD_UUID)
        if (cccd == null) {
            ObdLog.add("BLE: CCCD가 없어 알림 등록만 했습니다")
            return true
        }
        val value = if (notify.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0) {
            BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
        } else {
            BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
        }
        val written = writeDescriptor(cccd, value)
        if (!written) ObdLog.add("BLE: CCCD 쓰기 실패 — 알림 없이 계속 시도합니다")
        return true
    }

    // ------------------------------------------------------------------ I/O

    override fun write(bytes: ByteArray): Boolean {
        val g = gatt ?: return false
        val characteristic = writeChar ?: return false
        // The default ATT MTU carries 20 bytes of payload; ELM commands are shorter, but a chunk
        // split keeps a longer line (a firmware AT command) safe.
        var offset = 0
        while (offset < bytes.size) {
            val length = minOf(20, bytes.size - offset)
            val chunk = bytes.copyOfRange(offset, offset + length)
            if (!writeCharacteristic(g, characteristic, chunk)) return false
            offset += length
        }
        return true
    }

    private fun writeCharacteristic(
        g: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic,
        value: ByteArray
    ): Boolean {
        opLatch = CountDownLatch(1)
        val started = try {
            val writeType =
                if (characteristic.properties and BluetoothGattCharacteristic.PROPERTY_WRITE != 0) {
                    BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                } else {
                    BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
                }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                g.writeCharacteristic(characteristic, value, writeType) ==
                    BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                run {
                    characteristic.writeType = writeType
                    characteristic.value = value
                    g.writeCharacteristic(characteristic)
                }
            }
        } catch (e: Exception) {
            ObdLog.add("BLE: writeCharacteristic 예외 (${e.javaClass.simpleName})")
            false
        }
        if (!started) {
            ObdLog.add("BLE: writeCharacteristic 거부됨")
            return false
        }
        val completed = try {
            opLatch.await(1500, TimeUnit.MILLISECONDS)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }
        if (!completed) ObdLog.add("BLE: 쓰기 콜백 없음")
        return completed
    }

    private fun writeDescriptor(descriptor: BluetoothGattDescriptor, value: ByteArray): Boolean {
        val g = gatt ?: return false
        opLatch = CountDownLatch(1)
        val started = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                g.writeDescriptor(descriptor, value) == BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                run {
                    descriptor.value = value
                    g.writeDescriptor(descriptor)
                }
            }
        } catch (e: Exception) {
            ObdLog.add("BLE: writeDescriptor 예외 (${e.javaClass.simpleName})")
            false
        }
        if (!started) return false
        return try {
            opLatch.await(1500, TimeUnit.MILLISECONDS)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }
    }

    override fun read(timeoutMs: Long): ByteArray {
        val out = ByteArrayOutputStream()
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (true) {
            val remaining = deadline - SystemClock.elapsedRealtime()
            if (remaining <= 0) break
            val first = try {
                rx.poll(minOf(remaining, 60), TimeUnit.MILLISECONDS)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                break
            } ?: continue
            out.write(first.toInt())
            // Take whatever else is already queued, then return: the caller looks for `>`.
            while (true) {
                val next = rx.poll() ?: break
                out.write(next.toInt())
            }
            break
        }
        return out.toByteArray()
    }

    override fun close() {
        connected = false
        try {
            gatt?.disconnect()
        } catch (e: Exception) {
            // already gone
        }
        try {
            gatt?.close()
        } catch (e: Exception) {
            // already gone
        }
        gatt = null
        notifyChar = null
        writeChar = null
        rx.clear()
    }

    companion object {
        private val CCCD_UUID: UUID =
            UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }
}

// ------------------------------------------------------------------------------------- names

/**
 * The names a vLinker advertises, and how much each is worth.
 *
 * The manual's own names are `vLinker BM-Android` (classic, PIN 1234), `vLinker BM-IOS` and
 * `vLinker BM+` (BLE, no pairing). "OBD" alone is a weak match — parking lots are full of cheap
 * dongles — so it only counts when nothing better answered, and the settings screen shows exactly
 * which device was taken.
 */
object ObdNames {

    const val SCORE_VLINKER = 300
    private const val SCORE_BM = 200

    fun score(name: String?): Int {
        if (name.isNullOrBlank()) return 0
        val lower = name.lowercase(Locale.US)
        return when {
            lower.contains("vlinker") && (lower.contains("bm-ios") || lower.contains("bm+")) -> SCORE_VLINKER
            lower.contains("vlinker") || lower.contains("v-link") || lower.contains("vlink") -> SCORE_VLINKER
            lower.contains("bm-ios") || lower.contains("bm+") -> SCORE_BM
            lower.contains("obd") -> 50
            else -> 0
        }
    }

    /** True for a classic (SPP) name — the one that pairs with PIN 1234. */
    fun isClassic(name: String?): Boolean {
        if (name.isNullOrBlank()) return false
        val lower = name.lowercase(Locale.US)
        return lower.contains("bm-android") || lower.contains("vlinker bm") ||
            lower.contains("obd")
    }

    fun serviceScore(uuid: UUID): Int {
        return when (short(uuid)) {
            "fff0" -> 100
            "ffe0" -> 90
            "18f0" -> 80
            // The V-Link profile some vLinker/Vgate firmwares publish instead of FFF0.
            "e7810a71" -> 85
            "6e400001" -> 70
            else -> 0
        }
    }

    fun characteristicScore(uuid: UUID): Int {
        return when (short(uuid)) {
            "fff1" -> 100
            "fff2" -> 100
            "ffe1" -> 90
            "ffe2", "ffe3" -> 60
            "2af0", "2af1" -> 50
            "e7810a71" -> 55
            else -> 10
        }
    }

    /** `0000fff0-…` → `fff0`, `6e400001-…` → `6e400001`; only for logging. */
    fun short(uuid: Any): String {
        val text = uuid.toString().lowercase(Locale.US)
        if (text.length >= 8 && text.startsWith("0000") && text.substring(8).startsWith("-")) {
            return text.substring(4, 8)
        }
        return text.substringBefore('-')
    }
}
