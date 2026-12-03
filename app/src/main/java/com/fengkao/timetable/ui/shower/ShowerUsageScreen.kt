package com.fengkao.timetable.ui.shower

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.AccountBalanceWallet
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.fengkao.timetable.data.shower.DailySpend
import com.fengkao.timetable.data.shower.ShowerBill
import com.fengkao.timetable.data.shower.ShowerMoney
import com.fengkao.timetable.data.shower.ShowerRecharge
import com.fengkao.timetable.data.shower.ShowerUsage
import com.fengkao.timetable.data.shower.UsageRange
import com.fengkao.timetable.data.shower.UsageSummary
import com.fengkao.timetable.ui.service.DeviceManagementHeader
import com.fengkao.timetable.ui.service.LifeCard
import com.fengkao.timetable.ui.service.LifePage
import com.fengkao.timetable.ui.service.ServiceKind
import com.fengkao.timetable.ui.service.ServiceMessage
import com.fengkao.timetable.ui.theme.CardWhite
import com.fengkao.timetable.ui.theme.InkDark
import com.fengkao.timetable.ui.theme.InkGray
import com.fengkao.timetable.ui.theme.InkMid
import java.math.BigDecimal
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

private val MONTH_DAY: DateTimeFormatter = DateTimeFormatter.ofPattern("M月d日")
private val SHORT_DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("M/d")
private val CLOCK: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
private val WEEKDAYS = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")

/**
 * 主页的余额条。
 *
 * 余额原本只在「账户与设备管理」二级页里显示，开水前想看还剩多少钱要跳两层。
 * 这里提到主页，同时把充值和账单入口放在手边。
 */
@Composable
internal fun ShowerBalanceCard(s: ShowerUiState, model: ShowerViewModel, onOpenUsage: () -> Unit) {
    val context = LocalContext.current
    val balance = s.accountBalances[s.selectedAccountPhone]
    val error = s.accountBalanceErrors[s.selectedAccountPhone]
    var refreshOnReturn by rememberSaveable { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        // 只刷余额：充值不会产生消费记录，账单等下次进统计页时再拉。
        if (refreshOnReturn) {
            refreshOnReturn = false
            model.refreshAccountBalances()
        }
        onPauseOrDispose { }
    }
    LifeCard {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).background(ServiceKind.Shower.soft),
                contentAlignment = Alignment.Center) {
                Icon(Icons.Outlined.AccountBalanceWallet, null, Modifier.size(22.dp), tint = ServiceKind.Shower.ink)
            }
            Column(Modifier.weight(1f).padding(start = 14.dp)) {
                Text(balance?.source ?: "账户余额", color = InkGray, fontSize = 12.sp)
                Spacer(Modifier.height(4.dp))
                Text(
                    balance?.let { "¥ ${it.amount}" } ?: if (s.refreshingAccounts) "读取中…" else "点此获取余额",
                    color = InkDark, fontSize = 25.sp, fontWeight = FontWeight.Bold,
                )
                if (error != null) Text("未更新：$error", color = InkGray, fontSize = 11.sp)
            }
            if (balance == null && !s.refreshingAccounts) {
                IconButton(onClick = { model.refreshAccountBalances() }) {
                    Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, "获取余额", tint = InkGray)
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(
                onClick = {
                    val opened = ShowerRecharge.openAlipay(context)
                    if (opened) refreshOnReturn = true else model.message("未安装支付宝，无法打开充值页")
                },
                modifier = Modifier.weight(1f).height(44.dp),
                shape = RoundedCornerShape(14.dp),
                contentPadding = PaddingValues(0.dp),
                border = BorderStroke(1.dp, ServiceKind.Shower.ink.copy(alpha = 0.35f)),
            ) { Text("支付宝充值", fontSize = 13.sp, color = ServiceKind.Shower.ink, fontWeight = FontWeight.Medium) }
            OutlinedButton(
                onClick = onOpenUsage,
                modifier = Modifier.weight(1f).height(44.dp),
                shape = RoundedCornerShape(14.dp),
                contentPadding = PaddingValues(0.dp),
                border = BorderStroke(1.dp, InkGray.copy(alpha = 0.25f)),
            ) { Text("用水记录", fontSize = 13.sp, color = InkDark, fontWeight = FontWeight.Medium) }
        }
    }
}

/** 用水统计页：范围切换 + 汇总 + 趋势图 + 按天分组的流水。 */
@Composable
internal fun ShowerUsagePage(s: ShowerUiState, model: ShowerViewModel, onBack: () -> Unit, embedded: Boolean = false) {
    val today = remember { LocalDate.now() }
    val summary = remember(s.bills, s.usageRange) { ShowerUsage.summarize(s.bills, s.usageRange, today) }
    LaunchedEffect(s.selectedAccountPhone) { model.loadUsage() }
    LifePage(embedded = embedded) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "返回", tint = InkDark) }
            Text("用水统计", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = InkDark)
            Spacer(Modifier.weight(1f))
            IconButton(onClick = { model.loadUsage(force = true) }, enabled = !s.billsLoading) {
                if (s.billsLoading) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp,
                    color = ServiceKind.Shower.ink)
                else Icon(Icons.Outlined.Refresh, "刷新账单", tint = InkGray)
            }
        }

        if (s.accounts.size > 1) {
            ShowerAccountSelector(s, model::selectAccount)
        }

        s.billsError?.let { ServiceMessage(it, true, true, s.billsLoading) { model.loadUsage(force = true) } }

        LifeCard {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                UsageMetric("总消费", ShowerMoney.withSymbol(summary.total), Modifier.weight(1f))
                UsageMetric("次数", "${summary.count} 次", Modifier.weight(1f))
                UsageMetric("单次平均", ShowerMoney.withSymbol(summary.average), Modifier.weight(1f))
            }
            Spacer(Modifier.height(18.dp))
            UsageRangeControl(s.usageRange, model::setUsageRange)
            Spacer(Modifier.height(14.dp))
            if (s.billsLoading && s.bills.isEmpty()) {
                Box(Modifier.fillMaxWidth().height(150.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp, color = ServiceKind.Shower.ink)
                }
            } else {
                UsageTrend(summary, s.usageRange)
            }
            if (summary.peak != null) {
                Spacer(Modifier.height(10.dp))
                Text("用得最多的一天　${summary.peak.date.format(MONTH_DAY)}　${ShowerMoney.withSymbol(summary.peak.amount)}",
                    color = InkGray, fontSize = 12.sp)
            }
        }

        val filtered = remember(s.bills, s.usageRange, today) {
            val start = ShowerUsage.startOf(s.usageRange, today)
            s.bills.filter { !it.date.isBefore(start) && !it.date.isAfter(today) }
        }
        if (filtered.isEmpty()) {
            LifeCard {
                Text("这段时间还没有消费记录", color = InkGray, fontSize = 14.sp)
                Spacer(Modifier.height(6.dp))
                Text("账单只保留最近三个月，更早的记录需要到趣智校园小程序查看。", color = InkGray, fontSize = 12.sp)
            }
        } else {
            Text("消费记录", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = InkDark)
            ShowerUsage.groupByDay(filtered).forEach { (date, items) ->
                LifeCard {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(date.format(MONTH_DAY), color = InkDark, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.width(6.dp))
                        Text(WEEKDAYS.getOrElse(date.dayOfWeek.value - 1) { "" }, color = InkGray, fontSize = 12.sp)
                        Spacer(Modifier.weight(1f))
                        Text("${items.size} 次 · ${ShowerMoney.withSymbol(items.sumOf { it.amount })}",
                            color = InkGray, fontSize = 12.sp)
                    }
                    items.sortedByDescending { it.time }.forEach { bill -> BillRow(bill) }
                }
            }
        }
    }
}

@Composable
private fun UsageMetric(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(label, color = InkGray, fontSize = 11.sp)
        Spacer(Modifier.height(4.dp))
        Text(value, color = InkDark, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

@Composable
private fun BillRow(bill: ShowerBill) {
    Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(bill.time.format(CLOCK), color = InkGray, fontSize = 12.sp, modifier = Modifier.width(44.dp))
        Text(bill.description.ifBlank { "热水器消费" }, color = InkMid, fontSize = 13.sp,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(horizontal = 8.dp))
        Text(ShowerMoney.withSymbol(bill.amount), color = InkDark, fontSize = 13.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun UsageRangeControl(selected: UsageRange, onSelected: (UsageRange) -> Unit) {
    val kind = ServiceKind.Shower
    Row(Modifier.fillMaxWidth().height(32.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        UsageRange.entries.forEach { range ->
            val active = range == selected
            Box(
                modifier = Modifier
                    .height(32.dp)
                    .weight(1f)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (active) kind.ink.copy(alpha = 0.14f) else Color.Transparent)
                    .clickable(interactionSource = remember { MutableInteractionSource() },
                        indication = null, onClick = { onSelected(range) }),
                contentAlignment = Alignment.Center,
            ) {
                Text(range.label, color = if (active) kind.ink else InkGray, fontSize = 12.sp,
                    fontWeight = if (active) FontWeight.Medium else FontWeight.Normal)
            }
        }
    }
}

@Composable
private fun UsageTrend(summary: UsageSummary, range: UsageRange) {
    if (summary.points.isEmpty()) return
    // 选中状态跟着范围走：换了范围，日期轴变了，旧的索引就没有意义了。
    var selected by remember(range) { mutableIntStateOf(-1) }
    val current = summary.points.getOrNull(selected)
    Row(Modifier.fillMaxWidth().height(24.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            current?.let { "${it.date.format(MONTH_DAY)}  ${ShowerMoney.withSymbol(it.amount)} · ${it.count} 次" }
                ?: "点图表查看某一天",
            color = if (current == null) InkGray else InkDark, fontSize = 12.sp,
            fontWeight = if (current == null) FontWeight.Normal else FontWeight.Medium,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
    Spacer(Modifier.height(6.dp))
    UsageChart(summary.points, selected) { selected = it }
    Spacer(Modifier.height(8.dp))
    UsageAxis(summary.points)
}

@Composable
private fun UsageChart(points: List<DailySpend>, selectedIndex: Int, onSelect: (Int) -> Unit) {
    val accent = ServiceKind.Shower.action
    val backdrop = CardWhite
    Canvas(
        Modifier
            .fillMaxWidth()
            .height(148.dp)
            .pointerInput(points) {
                detectTapGestures { tap ->
                    if (points.isNotEmpty()) {
                        val index = if (points.size == 1) 0
                        else ((tap.x / size.width) * (points.size - 1)).roundToInt()
                        onSelect(index.coerceIn(points.indices))
                    }
                }
            },
    ) {
        if (points.isEmpty()) return@Canvas
        val top = 10.dp.toPx()
        val bottom = size.height - 8.dp.toPx()
        val usable = bottom - top
        // 全是 0 的时候也要有一个非零的量程，否则所有点都压在底线上看不出结构。
        val maxAmount = points.maxOfOrNull { it.amount.toFloat() }?.coerceAtLeast(0.01f) ?: 0.01f
        val inset = 6.dp.toPx()
        val step = if (points.size <= 1) 0f else (size.width - inset * 2f) / (points.size - 1)
        fun pointAt(index: Int): Offset {
            val ratio = (points[index].amount.toFloat() / maxAmount).coerceIn(0f, 1f)
            return Offset(inset + step * index, bottom - usable * ratio)
        }

        val line = Path().apply {
            points.indices.forEach { index ->
                val p = pointAt(index)
                if (index == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y)
            }
        }
        val area = Path().apply {
            moveTo(inset, bottom)
            points.indices.forEach { index -> pointAt(index).let { lineTo(it.x, it.y) } }
            lineTo(inset + step * (points.size - 1), bottom)
            close()
        }
        // 面积托底，让折线在同样颜色的卡片上有"厚度"，不至于只剩一条细线。
        drawPath(area, accent.copy(alpha = 0.10f))
        drawPath(line, accent, style = Stroke(width = 2.2.dp.toPx()))

        val sparse = points.size > 31
        points.indices.forEach { index ->
            // 天数多的时候只画选中点和首尾，否则圆点会糊成一条带子。
            val show = !sparse || index == selectedIndex || index == 0 || index == points.lastIndex
            if (show) {
                val p = pointAt(index)
                val chosen = index == selectedIndex
                drawCircle(accent, radius = if (chosen) 5.dp.toPx() else 3.dp.toPx(), center = p)
                if (chosen) drawCircle(backdrop, radius = 2.dp.toPx(), center = p)
            }
        }
    }
}

@Composable
private fun UsageAxis(points: List<DailySpend>) {
    if (points.size <= 1) {
        Text(points.firstOrNull()?.date?.format(SHORT_DATE).orEmpty(), color = InkGray, fontSize = 10.sp)
        return
    }
    val maxLabels = if (points.size > 20) 5 else points.size
    val indices = if (points.size <= maxLabels) points.indices.toList()
    else (0 until maxLabels).map { (it * (points.size - 1).toDouble() / (maxLabels - 1)).toInt() }.distinct()
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        indices.forEach { index ->
            Text(points[index].date.format(SHORT_DATE), color = InkGray, fontSize = 10.sp)
        }
    }
}
