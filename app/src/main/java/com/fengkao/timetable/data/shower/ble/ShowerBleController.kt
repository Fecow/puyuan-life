package com.fengkao.timetable.data.shower.ble

import android.content.Context
import com.fengkao.timetable.data.shower.ShowerApi
import com.fengkao.timetable.data.shower.ShowerAuth
import com.fengkao.timetable.data.shower.ShowerBleRate
import com.fengkao.timetable.data.shower.ShowerBleUpload
import com.fengkao.timetable.data.shower.ShowerDevice
import com.fengkao.timetable.data.shower.ShowerSessionExpired
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Local transaction details are persisted before the command that may open the valve. */
data class BleSession(val sn: String, val mac: String, val consumeDate: String, val orderNo: String, val accountPhone: String = "") {
    fun json() = JSONObject().put("sn", sn).put("mac", mac).put("consumeDate", consumeDate).put("orderNo", orderNo).put("accountPhone", accountPhone)
    companion object { fun from(json: JSONObject) = BleSession(json.getString("sn"), json.getString("mac"),
        json.optString("consumeDate"), json.optString("orderNo"), json.optString("accountPhone")) }
}

sealed interface BleOpenResult {
    data class Opened(val session: BleSession, val settledPrevious: Boolean = false) : BleOpenResult
    data class Resumed(val session: BleSession) : BleOpenResult
    data class Recovered(val message: String) : BleOpenResult
    data class Unconfirmed(val message: String) : BleOpenResult
    data class Failed(val message: String) : BleOpenResult
}

sealed interface BleInspection {
    data object Running : BleInspection
    data object Settled : BleInspection
    data class Pending(val message: String) : BleInspection
}

/** 采集到的消费数据：载荷用于本地校验，原始线上帧文本（`#...`）用于新版结算接口上传（youwu 2.0.2）。 */
data class BleCollectedData(val payload: ByteArray, val rawFrameText: String? = null)

internal interface ShowerBleTransport {
    val isBluetoothOn: Boolean
    suspend fun connect(mac: String): BleConnectResult
    fun disconnect()
    suspend fun query(timeoutMs: Long = BleController.DEFAULT_TIMEOUT_MS): DeviceQueryState?
    suspend fun writeRate(downData: ByteArray): Boolean
    suspend fun closeValve(): Boolean
    suspend fun collect(): BleCollectedData?
    suspend fun writeBack(data: ByteArray): Boolean
}

private class AndroidBleTransport(context: Context) : ShowerBleTransport {
    private val ble = BleController(context)
    override val isBluetoothOn: Boolean get() = ble.isBluetoothOn
    override suspend fun connect(mac: String): BleConnectResult = ble.connect(mac)
    override fun disconnect() = ble.disconnect()
    override suspend fun query(timeoutMs: Long): DeviceQueryState? = ble.query(timeoutMs)
    override suspend fun writeRate(downData: ByteArray): Boolean = ble.writeRate(downData)
    override suspend fun closeValve(): Boolean = ble.closeValve()
    override suspend fun collect(): BleCollectedData? = ble.collect()
    override suspend fun writeBack(data: ByteArray): Boolean = ble.writeBack(data, timeoutMs = 10_000L)
}

/**
 * 蓝牙水表开阀 / 关阀 / 结算编排。
 *
 * 在 linyu 协议实现基础上合并两处上游改进：
 * - linyu v3.2.1：`0x81` 关阀应答兼容、结算写回重试 + 0x23 回读空闲确认、已记账不再误报失败；
 * - youwu 2.0.2：设备 `state=3/6` 遗留账单结清后直接刷新出新的 randomNumber，**同一次点击继续开阀**；
 *   采集/下发/写回同时兼容旧纯载荷与新版完整线上帧（`#...`）格式，以及 0xFB/0xFA 备选命令字。
 *
 * 设备仍在出水（`state=1`）时不擅自关闭他人正在用的水表：仍保持原来的恢复/占用语义。
 */
class ShowerBleController internal constructor(
    private val ble: ShowerBleTransport,
    private val fetchRate: suspend (ShowerAuth, ShowerDevice, DeviceQueryState) -> ShowerBleRate,
    private val uploadBill: suspend (ShowerAuth, DeviceQueryState, BleCollectedData) -> ShowerBleUpload,
    private val reportFail: suspend (ShowerAuth, String) -> Unit,
    private val pauseMs: suspend (Long) -> Unit = { delay(it) },
) {
    constructor(context: Context, api: ShowerApi) : this(
        ble = AndroidBleTransport(context),
        fetchRate = { auth, device, state -> withContext(Dispatchers.IO) { api.bleRate(auth, device, state) } },
        uploadBill = { auth, state, collected ->
            withContext(Dispatchers.IO) { api.bleUpload(auth, state, collected.payload, collected.rawFrameText) }
        },
        reportFail = { auth, consumeDate -> withContext(Dispatchers.IO) { api.bleFail(auth, consumeDate) } },
    )

    private sealed interface Settlement {
        /** 服务端已记账；[recordCleared] 表示回读设备已回到空闲、离线记录已清。 */
        data class Uploaded(val recordCleared: Boolean) : Settlement
        /** 未确认服务端已记账（采集失败 / 上传失败）。只有这种才允许上报失败释放预扣。 */
        data class Failed(val message: String) : Settlement
    }

    fun disconnect() = ble.disconnect()
    val isBluetoothOn get() = ble.isBluetoothOn

    private suspend fun connect(mac: String): String? = when (val result = ble.connect(mac)) {
        BleConnectResult.Ready -> null
        BleConnectResult.NoService -> "设备没有蓝牙水控服务，请检查绑定的设备"
        is BleConnectResult.Failed -> result.reason
    }

    private suspend fun reconnect(mac: String): String? {
        ble.disconnect()
        pauseMs(300L)
        var error = connect(mac)
        if (error != null) {
            pauseMs(500L)
            error = connect(mac)
        }
        return error
    }

    /** 0x22 关阀/过渡态后首次 0x23 可能不回包：同一条连接稍等重发，不立刻拆连接。 */
    private suspend fun queryWithRetry(timeoutMs: Long = 4_000L, attempts: Int = 3): DeviceQueryState? {
        for (attempt in 1..attempts) {
            val q = ble.query(timeoutMs)
            if (q != null) return q
            if (attempt < attempts) pauseMs(600L)
        }
        return null
    }

    /** 结算写回后重新查询表端，拿到全新的 state=0 与 randomNumber 以便继续直接开水。 */
    private suspend fun refreshIdleState(mac: String): DeviceQueryState? {
        pauseMs(250L)
        ble.query()?.takeIf { it.state == 0 }?.let { return it }
        if (reconnect(mac) != null) return null
        return ble.query()?.takeIf { it.state == 0 }
    }

    suspend fun open(device: ShowerDevice, auth: ShowerAuth, previous: BleSession?,
        onPrepared: (BleSession) -> Unit): BleOpenResult {
        require(previous == null || previous.accountPhone.isBlank() || previous.accountPhone == auth.phone) { "请使用开水时的账户" }
        if (!device.controlMac.matches(Regex("[0-9A-F]{12}"))) return BleOpenResult.Failed("设备蓝牙地址无效，请重新绑定")
        connect(device.controlMac)?.let { return BleOpenResult.Failed(it) }
        var state = queryWithRetry() ?: run {
            ble.disconnect()
            return BleOpenResult.Failed("设备未响应，请靠近热水器重试")
        }
        var settledPrevious = false
        if (state.state == 3 || state.state == 6) {
            // 上笔已关阀但设备里残留未结算记录：结清并回读空闲后直接继续本次开阀，不再要求用户点第二次。
            when (val settled = settle(state, auth)) {
                is Settlement.Failed -> {
                    ble.disconnect()
                    return BleOpenResult.Failed(settled.message)
                }
                is Settlement.Uploaded -> if (!settled.recordCleared) {
                    ble.disconnect()
                    return BleOpenResult.Failed("结算已上传，但设备记录尚未确认清除，请靠近后重试")
                }
            }
            settledPrevious = true
            state = refreshIdleState(device.controlMac) ?: run {
                ble.disconnect()
                return BleOpenResult.Recovered("上一笔用水已结算，请靠近后重试开水")
            }
        } else if (state.state != 0) {
            return if (previous?.sn == device.sn) BleOpenResult.Resumed(previous)
            else {
                ble.disconnect()
                BleOpenResult.Failed("设备正在使用中")
            }
        }
        // 设备已确认空闲：即使本地还留着旧的待确认会话（上次其实没开成 / 已自动结束），也允许直接重新开阀。
        val rate = try { fetchRate(auth, device, state) }
            catch (e: CancellationException) { throw e }
            catch (e: ShowerSessionExpired) { throw e }
            catch (e: Exception) {
                ble.disconnect()
                return BleOpenResult.Failed(e.message ?: "获取蓝牙费率失败")
            }
        val session = BleSession(device.sn, device.controlMac, rate.consumeDate, rate.orderNo, auth.phone)
        onPrepared(session)
        // From here on a timeout is unknown, never a safe retry.
        return if (ble.writeRate(rate.data)) BleOpenResult.Opened(session, settledPrevious = settledPrevious)
        else BleOpenResult.Unconfirmed("开水指令已发送，但设备未确认。请核对水流后刷新状态")
    }

    /** Read-only confirmation: do not send another rate or settle a bill while waiting. */
    suspend fun confirmRunning(session: BleSession, auth: ShowerAuth): Boolean {
        require(session.accountPhone.isBlank() || session.accountPhone == auth.phone) { "请使用开水时的账户" }
        if (connect(session.mac) != null) return false
        val state = ble.query(timeoutMs = 1_000) ?: return false
        return state.state != 0 && state.state != 3 && state.state != 6
    }

    suspend fun inspect(session: BleSession, auth: ShowerAuth): BleInspection {
        require(session.accountPhone.isBlank() || session.accountPhone == auth.phone) { "请使用开水时的账户" }
        connect(session.mac)?.let { return BleInspection.Pending(it) }
        val state = queryWithRetry() ?: return BleInspection.Pending("设备未响应，请靠近后重试")
        return when (state.state) {
            0 -> BleInspection.Settled
            3, 6 -> when (val settled = settle(state, auth)) {
                is Settlement.Uploaded -> if (settled.recordCleared) BleInspection.Settled
                    else BleInspection.Pending("结算已上传，但设备记录尚未确认清除，请靠近后重试")
                is Settlement.Failed -> BleInspection.Pending(settled.message)
            }
            else -> BleInspection.Running
        }
    }

    suspend fun close(session: BleSession, auth: ShowerAuth): BleInspection {
        require(session.accountPhone.isBlank() || session.accountPhone == auth.phone) { "请使用开水时的账户" }
        connect(session.mac)?.let { return BleInspection.Pending(it) }
        val before = queryWithRetry() ?: return BleInspection.Pending("设备未响应，未发送关水指令")
        if (before.state == 0) return BleInspection.Settled
        if (before.state == 3 || before.state == 6) {
            return when (val settled = settle(before, auth)) {
                is Settlement.Uploaded -> if (settled.recordCleared) BleInspection.Settled
                    else BleInspection.Pending("结算已上传，但设备记录尚未确认清除，请靠近后重试")
                is Settlement.Failed -> {
                    runCatching { reportFail(auth, session.consumeDate) }
                    BleInspection.Pending(settled.message)
                }
            }
        }
        if (!ble.closeValve()) return BleInspection.Pending("关水未确认，请检查水流并重试")
        // LinYu observed that collecting on the original connection can produce an invalid bill.
        reconnect(session.mac)?.let { return BleInspection.Pending("水已关闭，但结算未完成；靠近设备后点击重试") }
        var after = queryWithRetry() ?: return BleInspection.Pending("水已关闭，但结算状态未确认")
        // 刚发完 0x22 时机械阀可能仍在转动、状态短暂保持 1：同一连接继续轮询等它落稳。
        if (after.state == 1) {
            for (poll in 1..4) {
                pauseMs(600L)
                val again = ble.query(timeoutMs = 4_000L) ?: continue
                after = again
                if (again.state != 1) break
            }
        }
        if (after.state == 0) return BleInspection.Settled
        return when (val settled = settle(after, auth)) {
            is Settlement.Uploaded -> if (settled.recordCleared) BleInspection.Settled
                else BleInspection.Pending("水已关闭，账单已结清，但设备记录尚未确认清除，请靠近后重试")
            is Settlement.Failed -> {
                // 只有确认未记账才上报失败释放预扣；已上传但清理未确认时绝不能报失败。
                runCatching { reportFail(auth, session.consumeDate) }
                BleInspection.Pending("水已关闭，但结算未完成：${settled.message}")
            }
        }
    }

    private suspend fun settle(state: DeviceQueryState, auth: ShowerAuth): Settlement {
        val collected = ble.collect()?.takeIf { it.payload.isNotEmpty() }
            ?: return Settlement.Failed("未能读取设备消费数据")
        // SDK consumption bodies are at least 42 bytes; device errors are not billing data.
        if (collected.payload.size < 42 || collected.payload[0].toInt() and 0xFF != 0x80)
            return Settlement.Failed("设备返回的消费数据无效，请靠近设备后重试")
        val upload = try { uploadBill(auth, state, collected) }
            catch (e: CancellationException) { throw e }
            catch (e: ShowerSessionExpired) { throw e }
            catch (e: Exception) { return Settlement.Failed(e.message ?: "结算上传失败") }
        // 新版 /order/bluetooth/app/upload/data 的 clData 解码后已是完整线上帧（`#...\n`）；
        // 旧版仍是 AES Base64（`<前缀>-<dataHex>`）。两种都兼容。
        val back = BleFrame.fromHex(upload.clData)?.takeIf(BleFrame::isWireFrame)
            ?: KlcxkjCrypto.decryptByAes(upload.clData)
                ?.substringAfter('-', "")
                ?.let(BleFrame::fromHex)
                ?.takeIf { it.isNotEmpty() }
        // linyu v3.2.1：服务端已记账后，以 0x86/0xFA 写回（最多 2 次）+ 0x23 只读回读空闲为准；
        // 写回无应答或数据无效都不再当上传失败重试，更不能触发失败上报。
        val cleared = BleSettlementCleanup.confirm(
            writeBack = {
                if (back != null && back.isNotEmpty()) {
                    ble.writeBack(back)
                } else {
                    pauseMs(400L)
                }
            },
            readState = { ble.query(timeoutMs = 4_000L)?.state },
            retryDelay = { pauseMs(400L) },
        )
        return Settlement.Uploaded(cleared)
    }
}
