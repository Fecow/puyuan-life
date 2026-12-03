package com.fengkao.timetable.data.shower

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.math.BigDecimal
import java.time.LocalDateTime

/** 账单解析与金额格式化。重点是「厘」这个精度和充值记录的过滤。 */
class ShowerBillTest {

    @Test
    fun keepsMilliPrecision() {
        // 服务端精度到厘，直接 %.2f 会变成 0.03，用户会以为多扣了钱。
        assertEquals("0.025", ShowerMoney.format(BigDecimal("0.025")))
        assertEquals("¥0.025", ShowerMoney.withSymbol(BigDecimal("0.025")))
    }

    @Test
    fun dropsTrailingZeroWhenPrecisionIsCent() {
        assertEquals("5.00", ShowerMoney.format(BigDecimal("5.000")))
        assertEquals("10.15", ShowerMoney.format(BigDecimal("10.150")))
        assertEquals("0.04", ShowerMoney.format(BigDecimal("0.040")))
    }

    @Test
    fun parsesStandardBill() {
        val bills = ShowerBillParser.parse(JSONArray("""
            [{"consumeBillDTO":{"orderId":"100","consumeDate":"2026-11-25 21:07:00",
              "consumeMoney":"0.85","description":"热水器:1号楼-301"}}]
        """.trimIndent()))
        assertEquals(1, bills.size)
        assertEquals("100", bills[0].orderId)
        assertEquals(LocalDateTime.of(2026, 11, 25, 21, 7, 0), bills[0].time)
        assertEquals(0, BigDecimal("0.85").compareTo(bills[0].amount))
        assertEquals("热水器:1号楼-301", bills[0].description)
    }

    @Test
    fun skipsRecordsWithoutConsumeBillDto() {
        // 充值、退款记录不带 consumeBillDTO，混进流水会变成空行。
        val bills = ShowerBillParser.parse(JSONArray("""
            [{"rechargeInfo":{"amount":"10.00"}},
             {"consumeBillDTO":{"orderId":"101","consumeDate":"2026-11-25 21:07:00",
               "consumeMoney":"0.85","description":"热水器"}}]
        """.trimIndent()))
        assertEquals(1, bills.size)
        assertEquals("101", bills[0].orderId)
    }

    @Test
    fun fallsBackToThirdPartyAmount() {
        // 支付宝直付的单子 consumeMoney 是 0，真实金额在 thirdTradeMoney。
        val bills = ShowerBillParser.parse(JSONArray("""
            [{"consumeBillDTO":{"orderId":"102","consumeDate":"2026-11-26 08:00:00",
              "consumeMoney":"0.0","thirdTradeMoney":"1.52","description":"支付宝直付"}}]
        """.trimIndent()))
        assertEquals(0, BigDecimal("1.52").compareTo(bills[0].amount))
    }

    @Test
    fun parsesCompactTimestamp() {
        val bills = ShowerBillParser.parse(JSONArray("""
            [{"consumeBillDTO":{"orderId":"103","consumeDate":"20261127093015",
              "consumeMoney":"0.5","description":"水表"}}]
        """.trimIndent()))
        assertEquals(LocalDateTime.of(2026, 11, 27, 9, 30, 15), bills[0].time)
    }

    @Test
    fun dropsRecordsWithUnparsableDate() {
        val bills = ShowerBillParser.parse(JSONArray("""
            [{"consumeBillDTO":{"orderId":"104","consumeDate":"","consumeMoney":"0.5"}}]
        """.trimIndent()))
        assertEquals(0, bills.size)
    }

    @Test
    fun mergeDropsDuplicateOrderNumbers() {
        val first = ShowerBill("200", LocalDateTime.of(2026, 11, 25, 21, 7), BigDecimal("0.85"), "热水器")
        val duplicate = first.copy(description = "同单重复返回")
        val merged = ShowerBillParser.merge(listOf(first, duplicate))
        assertEquals(1, merged.size)
        assertEquals("热水器", merged[0].description)
    }

    @Test
    fun mergeSortsNewestFirst() {
        val older = ShowerBill("301", LocalDateTime.of(2026, 11, 20, 21, 0), BigDecimal("0.30"), "旧的")
        val newer = ShowerBill("302", LocalDateTime.of(2026, 11, 28, 21, 0), BigDecimal("0.60"), "新的")
        val merged = ShowerBillParser.merge(listOf(older, newer))
        assertEquals("302", merged.first().orderId)
    }

    @Test
    fun toleratesEmptyPayload() {
        assertNull(ShowerBillParser.parse(null).firstOrNull())
        assertEquals(0, ShowerBillParser.parse(JSONArray("[]")).size)
    }
}
