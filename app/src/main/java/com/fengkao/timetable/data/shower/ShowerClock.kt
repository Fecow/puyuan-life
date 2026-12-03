package com.fengkao.timetable.data.shower

import java.time.ZoneId

/** 用水计时。 */
object ShowerClock {

    /** 把已用毫秒格式化成 `12:34`；超过一小时用 `1:02:03`。负值按 0 处理。 */
    fun format(elapsedMillis: Long): String {
        val total = elapsedMillis.coerceAtLeast(0) / 1000
        val hours = total / 3600
        val minutes = (total % 3600) / 60
        val seconds = total % 60
        return if (hours > 0) "$hours:${pad(minutes)}:${pad(seconds)}" else "${pad(minutes)}:${pad(seconds)}"
    }

    private fun pad(value: Long): String = if (value < 10) "0$value" else value.toString()

    /**
     * 从服务端的 `consumeDate` 恢复开始时刻。
     *
     * 蓝牙费率包里的 `consumeDate` 是紧凑格式（`20260918150655`）。用服务端时间比手机时钟可靠：
     * 手机时间被调过也不会算成负数或者凭空多出几个小时。
     * 解析失败返回 0，调用方自行回退。
     */
    fun fromConsumeDate(consumeDate: String, zoneId: ZoneId = ZoneId.systemDefault()): Long =
        ShowerBillTime.parse(consumeDate)?.atZone(zoneId)?.toInstant()?.toEpochMilli() ?: 0L
}
