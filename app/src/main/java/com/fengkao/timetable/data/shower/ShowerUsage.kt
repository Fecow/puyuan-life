package com.fengkao.timetable.data.shower

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.YearMonth

/** 统计的时间范围。账单按月拉取，跨月范围会自动补齐所需要的月份。 */
enum class UsageRange(val label: String) {
    LAST_7_DAYS("7天"),
    LAST_30_DAYS("30天"),
    THIS_MONTH("本月"),
}

data class DailySpend(val date: LocalDate, val amount: BigDecimal, val count: Int)

data class UsageSummary(
    val points: List<DailySpend>,
    val total: BigDecimal,
    val count: Int,
    val average: BigDecimal,
    val peak: DailySpend?,
)

object ShowerUsage {
    fun startOf(range: UsageRange, today: LocalDate): LocalDate = when (range) {
        UsageRange.LAST_7_DAYS -> today.minusDays(6)
        UsageRange.LAST_30_DAYS -> today.minusDays(29)
        UsageRange.THIS_MONTH -> today.withDayOfMonth(1)
    }

    /**
     * 需要拉取的月份，新的在前。
     *
     * 服务端只保留最近三个月的账单，所以一次把三个月拉齐：切换「7 天 / 30 天 / 本月」
     * 只是换本地聚合口径，不用再等一次网络。只拉当前月会在跨月范围里丢掉上个月那几天，
     * 折线图开头凭空断掉。
     */
    fun recentMonths(today: LocalDate, count: Int = 3): List<YearMonth> {
        val end = YearMonth.from(today)
        return (0 until count.coerceIn(1, 4)).map { end.minusMonths(it.toLong()) }
    }

    /**
     * 按天聚合，**区间内没有消费的日期也要补 0**——
     * 折线图靠连续的点画线，缺日期会让横轴间距失真。
     */
    fun summarize(bills: List<ShowerBill>, range: UsageRange, today: LocalDate): UsageSummary {
        val start = startOf(range, today)
        val byDate = bills
            .filter { !it.date.isBefore(start) && !it.date.isAfter(today) }
            .groupBy { it.date }
        val points = generateSequence(start) { date ->
            date.plusDays(1).takeIf { it <= today }
        }.map { date ->
            val items = byDate[date].orEmpty()
            DailySpend(date, items.sumOf { it.amount }, items.size)
        }.toList()
        val total = points.sumOf { it.amount }
        val count = points.sumOf { it.count }
        val average = if (count == 0) BigDecimal.ZERO
        else total.divide(BigDecimal(count), 3, RoundingMode.HALF_UP)
        return UsageSummary(
            points = points,
            total = total,
            count = count,
            average = average,
            peak = points.filter { it.amount.signum() > 0 }.maxByOrNull { it.amount },
        )
    }

    /** 把账单按自然日分组，新的在前，用于流水列表。 */
    fun groupByDay(bills: List<ShowerBill>): List<Pair<LocalDate, List<ShowerBill>>> =
        bills.groupBy { it.date }.entries.sortedByDescending { it.key }.map { it.key to it.value }
}
