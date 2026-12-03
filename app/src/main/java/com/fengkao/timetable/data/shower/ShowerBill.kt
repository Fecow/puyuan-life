package com.fengkao.timetable.data.shower

import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle

/**
 * 一条消费账单。
 *
 * 金额单位是**元**，和 `consumeOrder/result/query` 里的**厘**不是一回事：
 * 那边 `40` 就是 0.04 元，这边 `"0.04"` 就是 0.04 元。两处同名不同单位，
 * 混用会静默错 1000 倍。
 */
data class ShowerBill(
    val orderId: String,
    val time: LocalDateTime,
    val amount: BigDecimal,
    val description: String,
) {
    val date get() = time.toLocalDate()
}

/**
 * 金额显示。
 *
 * 服务端的精度到**厘**（0.025 元），直接用 `%.2f` 会四舍五入成 0.03，
 * 用户看到账单写着 0.025、提示却说 0.03，会以为多扣了钱。
 * 所以保留三位小数，**末位是 0 时再收敛成两位**——多数学校精度只到分，
 * 硬留三位会多出一个无意义的 0。
 */
object ShowerMoney {
    fun format(value: BigDecimal): String {
        val fixed = value.setScale(3, RoundingMode.HALF_UP).toPlainString()
        return if (fixed.endsWith("0")) fixed.dropLast(1) else fixed
    }

    fun withSymbol(value: BigDecimal): String = "¥${format(value)}"

    fun parse(value: String?): BigDecimal? =
        value?.takeIf { it.isNotBlank() && it != "null" }?.toBigDecimalOrNull()
}

/** 账单时间解析。接口回的是 `yyyy-MM-dd HH:mm:ss`，但服务端历史上出现过 ISO 与带毫秒的变体。 */
object ShowerBillTime {
    private val formatters = listOf(
        DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss").withResolverStyle(ResolverStyle.STRICT),
        DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss").withResolverStyle(ResolverStyle.STRICT),
        DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss.SSS").withResolverStyle(ResolverStyle.STRICT),
        // 蓝牙结算包用的是紧凑格式，账单里偶尔也会混进来。
        DateTimeFormatter.ofPattern("uuuuMMddHHmmss").withResolverStyle(ResolverStyle.STRICT),
    )

    fun parse(value: String?): LocalDateTime? {
        val raw = value?.trim()?.takeIf { it.isNotEmpty() && it != "null" } ?: return null
        return formatters.firstNotNullOfOrNull { formatter ->
            runCatching { LocalDateTime.parse(raw, formatter) }.getOrNull()
        }
    }

    fun epochMillis(value: String?, zoneId: ZoneId = ZoneId.systemDefault()): Long =
        parse(value)?.atZone(zoneId)?.toInstant()?.toEpochMilli() ?: 0L
}

object ShowerBillParser {
    /**
     * 接口的 `data` 是 `[{consumeBillDTO:{...}}]`。
     *
     * 两处必须防御：
     * - **充值 / 退款记录没有 `consumeBillDTO`**，直接取会崩，也会在流水里留下空行。
     * - 支付宝直付的单子 `consumeMoney` 是 0，真实金额在 `thirdTradeMoney`。
     */
    fun parse(data: JSONArray?): List<ShowerBill> {
        if (data == null) return emptyList()
        return (0 until data.length()).mapNotNull { index ->
            val item = data.optJSONObject(index) ?: return@mapNotNull null
            val dto = item.optJSONObject("consumeBillDTO") ?: return@mapNotNull null
            val time = listOf("consumeDate", "dealDate", "createTime")
                .firstNotNullOfOrNull { ShowerBillTime.parse(dto.optString(it)) }
                ?: return@mapNotNull null
            val ordinary = ShowerMoney.parse(dto.optString("consumeMoney"))
            val thirdParty = ShowerMoney.parse(dto.optString("thirdTradeMoney"))
            val amount = when {
                ordinary == null -> thirdParty ?: return@mapNotNull null
                ordinary.signum() == 0 && thirdParty != null && thirdParty.signum() > 0 -> thirdParty
                else -> ordinary
            }.takeIf { it.signum() >= 0 } ?: return@mapNotNull null
            ShowerBill(
                orderId = dto.optString("orderId").ifBlank { dto.optString("orderNo") }.let { if (it == "null") "" else it },
                time = time,
                amount = amount,
                description = dto.optString("description").ifBlank { dto.optString("deviceDescription") }
                    .let { if (it == "null") "" else it },
            )
        }
    }

    /**
     * 合并多个月、多个账户的账单。
     *
     * 同一笔单可能从不同月份或不同项目各返回一次，按订单号去重；
     * 没有订单号的用「时间 + 金额 + 描述」兜底——这比只按 orderId 稳，
     * 因为部分学校不给 orderId。
     */
    fun merge(bills: List<ShowerBill>): List<ShowerBill> {
        val seen = HashSet<String>()
        return bills.filter { bill ->
            val key = if (bill.orderId.isNotBlank()) "no:${bill.orderId}"
            else "ct:${bill.time}|${bill.amount.toPlainString()}|${bill.description}"
            seen.add(key)
        }.sortedByDescending { it.time }
    }

    fun from(json: JSONObject?): List<ShowerBill> = parse(json?.optJSONArray("data"))
}
