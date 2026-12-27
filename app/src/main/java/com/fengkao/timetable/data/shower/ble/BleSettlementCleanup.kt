// Adapted from yehu-imei/linyu (MIT license).
package com.fengkao.timetable.data.shower.ble

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive

/**
 * 蓝牙结算写回后的设备清理确认（对齐上游 linyu v3.2.1 的 BleSettlementCleanup）。
 *
 * 上传成功只代表服务端已记账，不代表水表里的离线消费记录已被清掉：
 * 只有 `0x86` 写回后回读 `0x23` 得到 `state == 0`（空闲），才能确认设备侧清理完成。
 * 否则设备停在 `state=3/6`，下次开阀会被当成「设备正在使用中」或「有遗留数据」。
 *
 * 设计要点：
 * - `writeBack` 抛普通异常（应答丢失）时设备也可能已经执行，仍继续只读回读确认；
 * - 但协程取消（CancellationException）必须原样向上传播，不能把取消当失败重试；
 * - 回读结果 `null`（未响应）或非 0 一律算未确认，绝不伪造成功。
 */
internal object BleSettlementCleanup {

    suspend fun confirm(
        writeBack: suspend () -> Unit,
        readState: suspend () -> Int?,
        maxAttempts: Int = 2,
        retryDelay: suspend () -> Unit = { delay(400L) },
    ): Boolean {
        val attempts = maxOf(1, maxAttempts)
        for (attempt in 0 until attempts) {
            currentCoroutineContext().ensureActive()
            try {
                writeBack()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // 写回应答丢失时设备也可能已执行；仍以只读回读为准，不重复上传消费。
            }
            currentCoroutineContext().ensureActive()
            val state = try {
                readState()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            currentCoroutineContext().ensureActive()
            if (state == 0) return true
            if (attempt + 1 < attempts) retryDelay()
        }
        return false
    }
}
