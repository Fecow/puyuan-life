package com.fengkao.timetable.data.shower.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Build
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ClosedReceiveChannelException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

/** 连接结果。**必须区分「连上了但不是水控设备」**——见 [NoService] */
sealed interface BleConnectResult {
    /** 已就绪，可以发命令 */
    data object Ready : BleConnectResult

    /**
     * 连上了，但设备上**没有 FF00/FF01/FF02 服务**：它根本不是水控表，不要换地址重试。
     */
    data object NoService : BleConnectResult

    /**
     * 连接失败。`retryableAddress` 表示「这次超时/中断可能是地址不对」，可以换下一个候选地址再试；
     * 本机无适配器、蓝牙未开、地址非法等本地错误保持 false，立即终止。
     */
    data class Failed(val reason: String, val retryableAddress: Boolean = false) : BleConnectResult
}

/**
 * 蓝牙水表的 GATT 连接管理（FF00/FF01/FF02）。
 *
 * 合并了上游两处的实现：
 * - youwu 2.0.2：完整线上帧直写、0xFB/0xFA 备选命令字、采集保留原始线上帧；
 * - linyu v3.2.4：连接代次隔离旧回调、每次连接独立帧 Channel、命令互斥、显式 `TRANSPORT_LE`。
 *
 * 协议要点：
 * | 命令 | 用途 | 应答 |
 * |---|---|---|
 * | `0x23` | 查询状态 | payload ≥31B 或 28B 短布局 |
 * | `0x21` | 下发费率包 | `payload[0] == 0x80` 成功 |
 * | `0x22` | 关阀 | `0x80` / `0x81`（本来就已关）成功 |
 * | `0x85`/`0xFB` | 采集消费数据 | payload 为消费数据，原始线上帧供新版上传 |
 * | `0x86`/`0xFA` | 写回设备存储 | `0x80` 成功 |
 */
@SuppressLint("MissingPermission")
class BleController(private val context: Context) {

    companion object {
        val SERVICE_UUID: UUID = UUID.fromString("0000FF00-0000-1000-8000-00805F9B34FB")
        val NOTIFY_UUID: UUID = UUID.fromString("0000FF01-0000-1000-8000-00805F9B34FB")
        val WRITE_UUID: UUID = UUID.fromString("0000FF02-0000-1000-8000-00805F9B34FB")
        val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

        /** 单次写入分片大小。BLE 默认 MTU 23，减去 3 字节头就是 20 */
        private const val CHUNK = 20

        /** 分片之间要留点时间，写太快设备会丢 */
        private const val CHUNK_GAP_MS = 20L

        const val CMD_QUERY = 0x23
        const val CMD_RATE = 0x21
        const val CMD_CLOSE = 0x22
        const val CMD_COLLECT = 0x85
        const val CMD_COLLECT_ALT = 0xFB
        const val CMD_WRITE_BACK = 0x86
        const val CMD_WRITE_BACK_ALT = 0xFA

        /** 应答里表示「成功」的字节 */
        private const val ACK_OK = 0x80

        /** 0x22 关阀应答里表示「阀门本来就已关闭」的字节（真机实测返回 81 01） */
        private const val ACK_ALREADY_CLOSED = 0x81

        const val DEFAULT_TIMEOUT_MS = 8_000L

        /**
         * 判断 `0x22` 关阀应答是否成功（来自 linyu v3.2.1 的兼容修复）。
         * `0x80` 是常规成功；部分水表在阀门本来已关闭时返回 `0x81`，旧逻辑会误报关水失败。
         */
        internal fun valveCloseAccepted(payload: ByteArray): Boolean {
            if (payload.isEmpty()) return false
            val code = payload[0].toInt() and 0xFF
            return code == ACK_OK || code == ACK_ALREADY_CLOSED
        }
    }

    private val adapter: BluetoothAdapter? =
        (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter

    @Volatile private var gatt: BluetoothGatt? = null
    private var writeChar: BluetoothGattCharacteristic? = null

    /**
     * 连接代次（linyu v3.2.4）：每次 connect / disconnect / 断开回调都递增。
     * 每条连接使用自己捕获代次的回调对象，旧连接迟到的回调代次不符直接丢弃，
     * 不会污染新连接的等待者、帧队列与 ready 状态。
     */
    private val connectionGeneration = AtomicLong(0L)

    private data class IncomingFrame(val cmd: Int, val payload: ByteArray, val rawWire: ByteArray)

    /**
     * 收到的帧（cmd + payload + 原始线上帧）。每个连接代次一条 Channel：
     * 断开时关闭旧 Channel，正在等应答的协程立刻被唤醒失败，而不是悬到超时；
     * 重连使用新 Channel，旧连接排队的帧也不会串进新连接。
     */
    @Volatile private var incoming = Channel<IncomingFrame>(Channel.UNLIMITED)

    /** 累积收到的字节，按 `0x0A` 切帧——一帧可能分多次通知到达 */
    private val rxBuf = java.io.ByteArrayOutputStream()

    private var notifySignal: CompletableDeferred<Boolean>? = null
    private var writeSignal: CompletableDeferred<Boolean>? = null

    /**
     * 命令互斥：同一时刻只允许一条命令在等应答。
     * 写回执等待者与帧队列都是单槽的，两条命令并发会互相覆盖等待者、抢对方的应答帧。
     */
    private val commandMutex = Mutex()

    @Volatile private var ready = false

    /** 本次连接是否遇到「连上了但没水控服务」——用于区分设备类型猜错的场景 */
    @Volatile private var sawNoService = false

    val isReady: Boolean get() = ready
    val isBluetoothOn: Boolean get() = adapter?.isEnabled == true

    // ════════════════════════════════════════════
    //  连接
    // ════════════════════════════════════════════

    /**
     * 把各种写法的 MAC 归一化成 `getRemoteDevice` 要求的格式。
     *
     * - 服务端接口（`rateOrder` 的 `macAddress` 参数）要 **无冒号**：`AABBCCDDEEFF`
     * - `BluetoothAdapter.getRemoteDevice()` 要 **带冒号**：`C4:7F:0E:DD:D7:C0`
     *
     * 归一化放在这一层做；上层只管传服务端给的地址或候选地址。
     */
    private fun normalizeMac(raw: String): String? {
        val plain = raw.replace(":", "").replace("-", "").uppercase()
        if (plain.length != 12 || !plain.all { it in "0123456789ABCDEF" }) return null
        return plain.chunked(2).joinToString(":")
    }

    /**
     * 连接到指定 MAC，并等到「服务发现 + 通知开启」全部就绪。
     *
     * linyu v3.2.4：显式指定 `TRANSPORT_LE`，修复部分 CSR 芯片水表（如 `00:15:83`）
     * 被系统按经典蓝牙/双模路径连接时强制改写随机 MAC、最终 15 秒超时的问题。
     */
    suspend fun connect(mac: String, timeoutMs: Long = 15_000L): BleConnectResult {
        val a = adapter ?: return BleConnectResult.Failed("本机没有蓝牙适配器")
        if (!a.isEnabled) return BleConnectResult.Failed("蓝牙未开启")

        val normalized = normalizeMac(mac) ?: return BleConnectResult.Failed("设备地址无效")
        val device = try {
            a.getRemoteDevice(normalized)
        } catch (_: Throwable) {
            return BleConnectResult.Failed("设备地址无效")
        }

        // 先清干净，避免上一次的残留状态影响这一次
        disconnect()
        ready = false
        sawNoService = false
        val generation = connectionGeneration.incrementAndGet()
        incoming = Channel(Channel.UNLIMITED)
        synchronized(rxBuf) { rxBuf.reset() }
        val notifyDone = CompletableDeferred<Boolean>()
        notifySignal = notifyDone

        return try {
            withTimeout(timeoutMs) {
                // 本条连接专属的回调捕获 generation：旧连接迟到回调即使赶在新 gatt 赋值前到达也会被丢弃。
                val newGatt = device.connectGatt(
                    context,
                    false,
                    makeCallback(generation),
                    BluetoothDevice.TRANSPORT_LE
                ) ?: return@withTimeout BleConnectResult.Failed("蓝牙连接异常")
                if (generation == connectionGeneration.get()) gatt = newGatt
                else runCatching { newGatt.close() }
                // 等「通知已开启」——这才是真正可用的时刻
                if (notifyDone.await()) BleConnectResult.Ready
                else if (sawNoService) BleConnectResult.NoService
                else BleConnectResult.Failed("连接中断", retryableAddress = true)
            }
        } catch (_: TimeoutCancellationException) {
            // 超时可能是地址不对（需换候选地址）或设备真的没开/太远
            if (sawNoService) BleConnectResult.NoService
            else BleConnectResult.Failed("连接超时，请靠近设备后重试", retryableAddress = true)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            BleConnectResult.Failed("蓝牙连接异常")
        } finally {
            // 只清自己的等待者，别清掉并发新连接刚挂上的
            if (notifySignal === notifyDone) notifySignal = null
            if (generation == connectionGeneration.get() && (sawNoService || !ready)) disconnect()
        }
    }

    fun disconnect() {
        // 先推进代次：此后旧连接的任何回调都是迟到回调，直接丢弃
        connectionGeneration.incrementAndGet()
        ready = false
        val oldGatt = gatt
        gatt = null
        runCatching { oldGatt?.disconnect() }
        runCatching { oldGatt?.close() }
        writeChar = null
        synchronized(rxBuf) { rxBuf.reset() }
        failWaiters()
    }

    /**
     * 失败全部等待者：通知开启、写回执、等应答帧三处都不能悬着。
     * 关旧帧 Channel 唤醒 `receive()`，再换一条新的给下个代次。
     */
    private fun failWaiters() {
        notifySignal?.takeIf { !it.isCompleted }?.complete(false)
        writeSignal?.takeIf { !it.isCompleted }?.complete(false)
        val stale = incoming
        incoming = Channel(Channel.UNLIMITED)
        stale.close()
    }

    // ════════════════════════════════════════════
    //  收发
    // ════════════════════════════════════════════

    /**
     * 发送已编码好的线上帧，并等待匹配命令字的应答帧。
     *
     * 全程持有命令互斥锁；使用调用时捕获的本代次 Channel。
     * @return 应答帧（含 payload 与原始线上帧）；超时、断开或写入失败返回 null
     */
    private suspend fun sendWireAndAwait(
        wire: ByteArray,
        replyCmds: Set<Int>,
        timeoutMs: Long = DEFAULT_TIMEOUT_MS
    ): IncomingFrame? = commandMutex.withLock {
        if (!ready) return@withLock null
        val generation = connectionGeneration.get()
        val channel = incoming

        // ⚠️ 先清残留、再发命令：设备会主动推上一笔未结算交易的 0x22+0x85，
        // 先写再 drain 会把这些主动帧误当成本次命令的应答。
        drainIncoming(channel)

        if (!write(wire, generation)) return@withLock null
        try {
            withTimeout(timeoutMs) {
                while (true) {
                    val frame = channel.receive()
                    if (frame.cmd in replyCmds) return@withTimeout frame
                }
                @Suppress("UNREACHABLE_CODE") null
            }
        } catch (_: TimeoutCancellationException) {
            null
        } catch (_: ClosedReceiveChannelException) {
            null
        }
    }

    /** 发一条命令并等对应 cmd 的应答 payload。 */
    private suspend fun sendAndAwait(
        cmd: Int,
        data: ByteArray = ByteArray(0),
        replyCmd: Int = cmd,
        timeoutMs: Long = DEFAULT_TIMEOUT_MS
    ): ByteArray? = sendWireAndAwait(BleFrame.cmdToWire(cmd, data), setOf(replyCmd), timeoutMs)?.payload

    /** 查询设备状态（`0x23`）。返回 null 表示无有效应答或不支持该载荷格式。 */
    suspend fun query(timeoutMs: Long = DEFAULT_TIMEOUT_MS): DeviceQueryState? {
        val p = sendAndAwait(CMD_QUERY, data = DeviceQueryParser.requestData(), timeoutMs = timeoutMs)
            ?: return null
        return DeviceQueryParser.parse(p)
    }

    /**
     * 下发费率包（`0x21`）——真正开阀的一步，`downData` 必须来自服务端。
     * 新版正式接口直接返回完整线上帧，此时原样写入；旧版纯载荷则自动封装。
     */
    suspend fun writeRate(downData: ByteArray, timeoutMs: Long = DEFAULT_TIMEOUT_MS): Boolean {
        val p = if (BleFrame.isWireFrame(downData)) {
            val replyCmd = BleFrame.parseWire(downData)?.let(BleFrame::cmdOf) ?: CMD_RATE
            sendWireAndAwait(downData, setOf(replyCmd, CMD_RATE), timeoutMs)?.payload
        } else {
            sendAndAwait(CMD_RATE, downData, timeoutMs = timeoutMs)
        } ?: return false
        return p.isNotEmpty() && (p[0].toInt() and 0xFF) == ACK_OK
    }

    /** 关阀（`0x22`），SDK 使用一个零字节表示无参数；`0x81` 表示本来就已关闭。 */
    suspend fun closeValve(timeoutMs: Long = DEFAULT_TIMEOUT_MS): Boolean {
        val p = sendAndAwait(CMD_CLOSE, data = byteArrayOf(0), timeoutMs = timeoutMs) ?: return false
        return valveCloseAccepted(p)
    }

    /**
     * 采集消费数据（`0x85`），同时兼容 0xFB 应答。
     * 保留载荷与原始线上帧文本（`#...`，不含换行），供新版结算接口上传 `xfData`。
     */
    suspend fun collect(timeoutMs: Long = DEFAULT_TIMEOUT_MS): BleCollectedData? {
        val frame = sendWireAndAwait(
            BleFrame.cmdToWire(CMD_COLLECT, byteArrayOf(0)),
            setOf(CMD_COLLECT, CMD_COLLECT_ALT),
            timeoutMs = timeoutMs
        ) ?: return null
        return BleCollectedData(frame.payload, BleFrame.wireFrameText(frame.rawWire))
    }

    /** 把结算结果写回设备存储（`0x86` / `0xFA`），支持新版完整线上帧直写。 */
    suspend fun writeBack(data: ByteArray, timeoutMs: Long = DEFAULT_TIMEOUT_MS): Boolean {
        val p = if (BleFrame.isWireFrame(data)) {
            val replyCmd = BleFrame.parseWire(data)?.let(BleFrame::cmdOf) ?: CMD_WRITE_BACK
            sendWireAndAwait(data, setOf(replyCmd, CMD_WRITE_BACK, CMD_WRITE_BACK_ALT), timeoutMs)?.payload
        } else {
            sendAndAwait(CMD_WRITE_BACK, data, timeoutMs = timeoutMs)
        } ?: return false
        return p.isNotEmpty() && (p[0].toInt() and 0xFF) == ACK_OK
    }

    /** 丢掉还没被取走的残留帧 */
    private fun drainIncoming(channel: Channel<IncomingFrame>) {
        while (channel.tryReceive().isSuccess) Unit
    }

    // ════════════════════════════════════════════
    //  写入（分片）
    // ════════════════════════════════════════════

    /**
     * 把线上帧分片写入，逐片等待回执；每次循环都确认连接代次未过期。
     */
    private suspend fun write(wire: ByteArray, generation: Long): Boolean {
        val c = writeChar ?: return false
        val g = gatt ?: return false

        var offset = 0
        while (offset < wire.size) {
            // 连接已换代（断开/重连）就别再往旧 gatt 上写分片
            if (generation != connectionGeneration.get() || !ready) return false
            val len = minOf(CHUNK, wire.size - offset)
            val chunk = wire.copyOfRange(offset, offset + len)
            val signal = CompletableDeferred<Boolean>()
            writeSignal = signal

            val accepted = try {
                writeChunk(g, c, chunk)
            } catch (_: Throwable) {
                if (writeSignal === signal) writeSignal = null
                return false
            }
            if (!accepted) {
                if (writeSignal === signal) writeSignal = null
                return false
            }
            // 断开时 failWaiters 会把 signal 完成为 false，立刻醒来失败，不必等满 3 秒
            val ok = try {
                withTimeout(3_000L) { signal.await() }
            } catch (_: TimeoutCancellationException) {
                if (writeSignal === signal) writeSignal = null
                return false
            }
            if (writeSignal === signal) writeSignal = null
            if (!ok) return false

            offset += len
            if (offset < wire.size) kotlinx.coroutines.delay(CHUNK_GAP_MS)
        }
        return true
    }

    /** 兼容各 API 版本的写入调用 */
    private fun writeChunk(
        g: BluetoothGatt,
        c: BluetoothGattCharacteristic,
        chunk: ByteArray
    ): Boolean = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        // Android 13+ 该重载返回 BluetoothStatusCodes，不是 BluetoothGatt.GATT_SUCCESS
        g.writeCharacteristic(c, chunk, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) ==
            android.bluetooth.BluetoothStatusCodes.SUCCESS
    } else {
        @Suppress("DEPRECATION")
        c.value = chunk
        @Suppress("DEPRECATION")
        c.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        @Suppress("DEPRECATION")
        g.writeCharacteristic(c)
    }

    // ════════════════════════════════════════════
    //  GATT 回调
    // ════════════════════════════════════════════

    /**
     * 每条连接专属的回调对象，闭包捕获该连接代次。校验两层：
     * 1. 代次未过期（旧连接的迟到回调直接丢弃）；
     * 2. gatt 实例一致且特征/描述符 UUID 匹配（别的特征不能完成本命令的等待者）。
     */
    private fun makeCallback(generation: Long) = object : BluetoothGattCallback() {

        private fun isCurrent(g: BluetoothGatt): Boolean =
            generation == connectionGeneration.get() && (gatt == null || g === gatt)

        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (!isCurrent(g)) return
            when (newState) {
                BluetoothProfile.STATE_CONNECTED -> {
                    if (gatt == null) gatt = g
                    runCatching { g.discoverServices() }
                }
                BluetoothProfile.STATE_DISCONNECTED -> {
                    // 推进代次并失败全部等待者：等写回执/等应答帧的协程立刻醒来失败
                    connectionGeneration.incrementAndGet()
                    ready = false
                    if (gatt === g) gatt = null
                    writeChar = null
                    synchronized(rxBuf) { rxBuf.reset() }
                    runCatching { g.close() }
                    failWaiters()
                }
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            if (!isCurrent(g)) return
            if (status != BluetoothGatt.GATT_SUCCESS) {
                notifySignal?.takeIf { !it.isCompleted }?.complete(false)
                return
            }
            val svc = g.getService(SERVICE_UUID)
            val notify = svc?.getCharacteristic(NOTIFY_UUID)
            val write = svc?.getCharacteristic(WRITE_UUID)
            if (svc == null || notify == null || write == null) {
                // 连上了但没有水控服务：不是蓝牙水表
                sawNoService = true
                notifySignal?.takeIf { !it.isCompleted }?.complete(false)
                return
            }
            writeChar = write
            runCatching { g.setCharacteristicNotification(notify, true) }

            val cccd = notify.getDescriptor(CCCD_UUID)
            if (cccd == null) {
                notifySignal?.takeIf { !it.isCompleted }?.complete(false)
                return
            }
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    g.writeDescriptor(cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                } else {
                    @Suppress("DEPRECATION")
                    cccd.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                    @Suppress("DEPRECATION")
                    g.writeDescriptor(cccd)
                }
            }.onFailure {
                notifySignal?.takeIf { !it.isCompleted }?.complete(false)
            }
        }

        override fun onDescriptorWrite(
            g: BluetoothGatt,
            descriptor: BluetoothGattDescriptor,
            status: Int
        ) {
            if (!isCurrent(g) || descriptor.uuid != CCCD_UUID) return
            val ok = status == BluetoothGatt.GATT_SUCCESS
            ready = ok
            notifySignal?.takeIf { !it.isCompleted }?.complete(ok)
        }

        override fun onCharacteristicWrite(
            g: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int
        ) {
            if (!isCurrent(g) || characteristic.uuid != WRITE_UUID) return
            writeSignal?.takeIf { !it.isCompleted }?.complete(status == BluetoothGatt.GATT_SUCCESS)
        }

        @Suppress("OVERRIDE_DEPRECATION", "DEPRECATION")
        override fun onCharacteristicChanged(
            g: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic
        ) {
            if (!isCurrent(g) || characteristic.uuid != NOTIFY_UUID) return
            val bytes = characteristic.value ?: return
            appendAndDispatch(bytes, generation)
        }

        override fun onCharacteristicChanged(
            g: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray
        ) {
            if (!isCurrent(g) || characteristic.uuid != NOTIFY_UUID) return
            appendAndDispatch(value, generation)
        }
    }

    /** 累积字节并按 `0x0A` 切出完整帧（限制残余缓存上限 4KB，防止异常噪声导致无限增长） */
    private fun appendAndDispatch(bytes: ByteArray, generation: Long) {
        if (generation != connectionGeneration.get()) return
        val frames = mutableListOf<ByteArray>()
        synchronized(rxBuf) {
            rxBuf.write(bytes)
            val all = rxBuf.toByteArray()
            var start = 0
            for (i in all.indices) {
                if (all[i].toInt() and 0xFF == BleFrame.WIRE_END) {
                    frames += all.copyOfRange(start, i + 1)
                    start = i + 1
                }
            }
            rxBuf.reset()
            val remain = all.size - start
            if (remain in 1..4096) rxBuf.write(all, start, remain)
        }
        val channel = incoming
        for (f in frames) {
            if (generation != connectionGeneration.get()) return
            val frame = BleFrame.parseWire(f) ?: continue
            val cmd = BleFrame.cmdOf(frame)
            val payload = BleFrame.payloadOf(frame) ?: ByteArray(0)
            channel.trySend(IncomingFrame(cmd, payload, f))
        }
    }
}
