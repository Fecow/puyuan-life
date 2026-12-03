package com.fengkao.timetable.data.shower

import org.junit.Assert.assertEquals
import org.junit.Test
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth

/** 用水聚合：补零、范围过滤、汇总口径。 */
class ShowerUsageTest {

    private val today = LocalDate.of(2026, 11, 29)

    private fun bill(id: String, time: LocalDateTime, amount: String) =
        ShowerBill(id, time, BigDecimal(amount), "热水器")

    @Test
    fun recentMonthsStartsFromCurrentMonth() {
        assertEquals(
            listOf(YearMonth.of(2026, 11), YearMonth.of(2026, 10), YearMonth.of(2026, 9)),
            ShowerUsage.recentMonths(today),
        )
    }

    @Test
    fun fillsDaysWithoutUsage() {
        val bills = listOf(
            bill("1", LocalDateTime.of(2026, 11, 25, 21, 7), "0.85"),
            bill("2", LocalDateTime.of(2026, 11, 25, 22, 10), "0.15"),
            bill("3", LocalDateTime.of(2026, 11, 28, 7, 0), "1.20"),
        )
        val summary = ShowerUsage.summarize(bills, UsageRange.LAST_7_DAYS, today)
        // 7 天范围必须有 7 个点，缺的日子补 0，否则折线图横轴间距会失真。
        assertEquals(7, summary.points.size)
        assertEquals(LocalDate.of(2026, 11, 23), summary.points.first().date)
        assertEquals(LocalDate.of(2026, 11, 29), summary.points.last().date)
        assertEquals(3, summary.count)
        assertEquals(0, BigDecimal("2.20").compareTo(summary.total))
        assertEquals(0, BigDecimal("0.733").compareTo(summary.average))
        assertEquals(LocalDate.of(2026, 11, 28), summary.peak?.date)
    }

    @Test
    fun groupsSameDayTogether() {
        val bills = listOf(
            bill("1", LocalDateTime.of(2026, 11, 25, 21, 7), "0.85"),
            bill("2", LocalDateTime.of(2026, 11, 25, 22, 10), "0.15"),
        )
        val summary = ShowerUsage.summarize(bills, UsageRange.LAST_7_DAYS, today)
        val day = summary.points.first { it.date == LocalDate.of(2026, 11, 25) }
        assertEquals(2, day.count)
        assertEquals(0, BigDecimal("1.00").compareTo(day.amount))
    }

    @Test
    fun ignoresBillsOutsideRange() {
        val bills = listOf(
            bill("1", LocalDateTime.of(2026, 11, 20, 21, 7), "9.99"),
            bill("2", LocalDateTime.of(2026, 11, 28, 21, 7), "0.50"),
        )
        val summary = ShowerUsage.summarize(bills, UsageRange.LAST_7_DAYS, today)
        assertEquals(1, summary.count)
        assertEquals(0, BigDecimal("0.50").compareTo(summary.total))
    }

    @Test
    fun thisMonthStartsOnFirstDay() {
        val summary = ShowerUsage.summarize(emptyList(), UsageRange.THIS_MONTH, today)
        assertEquals(LocalDate.of(2026, 11, 1), summary.points.first().date)
        assertEquals(29, summary.points.size)
        assertEquals(0, summary.count)
        assertEquals(0, BigDecimal.ZERO.compareTo(summary.average))
    }

    @Test
    fun thirtyDayRangeCoversPreviousMonth() {
        val bills = listOf(
            bill("1", LocalDateTime.of(2026, 11, 5, 21, 0), "1.00"),
            bill("2", LocalDateTime.of(2026, 10, 31, 21, 0), "2.00"),
        )
        val summary = ShowerUsage.summarize(bills, UsageRange.LAST_30_DAYS, today)
        // 10/31 落在 30 天窗口内，必须被算进来。
        assertEquals(2, summary.count)
        assertEquals(0, BigDecimal("3.00").compareTo(summary.total))
    }

    @Test
    fun groupByDayPutsNewestFirst() {
        val bills = listOf(
            bill("1", LocalDateTime.of(2026, 11, 25, 21, 7), "0.85"),
            bill("2", LocalDateTime.of(2026, 11, 28, 21, 7), "0.60"),
        )
        val grouped = ShowerUsage.groupByDay(bills)
        assertEquals(LocalDate.of(2026, 11, 28), grouped.first().first)
        assertEquals(2, grouped.size)
    }
}
