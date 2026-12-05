package com.fengkao.timetable.ui.wash

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Alarm
import androidx.compose.material.icons.outlined.LocalLaundryService
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fengkao.timetable.data.ujing.UjingOrderDetail
import com.fengkao.timetable.data.ujing.UjingWashModel
import com.fengkao.timetable.ui.service.LifeCard
import com.fengkao.timetable.ui.service.LifeHeader
import com.fengkao.timetable.ui.service.LifePage
import com.fengkao.timetable.ui.service.LifeTheme
import com.fengkao.timetable.ui.service.ServiceActionButton
import com.fengkao.timetable.ui.service.ServiceKind
import com.fengkao.timetable.ui.theme.InkDark
import com.fengkao.timetable.ui.theme.InkGray
import com.fengkao.timetable.ui.theme.InkMid
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions

@Composable
fun WashScreen(model: WashViewModel, embedded: Boolean = false) {
    LifeTheme(ServiceKind.Laundry) { WashContent(model, embedded) }
}

@Composable
private fun WashContent(model: WashViewModel, embedded: Boolean) {
    val state by model.state.collectAsStateWithLifecycle()
    val context = LocalContext.current

    // 支付链接消费一次就清掉，避免每次重组都去唤起支付宝。
    LaunchedEffect(state.payUrl) {
        val url = state.payUrl ?: return@LaunchedEffect
        runCatching {
            context.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
        model.consumePayUrl()
    }

    // 进页面先拉一次附近洗衣房的空闲情况；登录状态变了也重拉（未登录时接口会 401）。
    LaunchedEffect(state.loggedIn) {
        if (state.loggedIn) model.loadNearby()
    }

    // LifePage 自身已经带了 verticalScroll 和横向内边距，这里不能再套一层滚动容器，
    // 否则会触发「Vertically scrollable component was measured with an infinity
    // maximum height constraints」并直接闪退。
    LifePage(embedded) {
        LifeHeader(
            title = "洗衣",
            subtitle = "扫码选机器 · 支付宝付款 · 洗完自动结束",
            icon = Icons.Outlined.LocalLaundryService,
        )
        if (!state.loggedIn) {
            WashLogin(state, model, showHeading = false)
        } else {
            state.order?.let { OrderCard(it, state, model) }
            if (state.order == null) {
                if (state.hasDevice) DeviceCard(state, model) else ScanCard(state, model)
            }
            NearbyCard(state, model)
        }
        state.message?.let {
            Text(
                it,
                color = if (state.error) MaterialTheme.colorScheme.error else InkMid,
                fontSize = 12.sp,
            )
        }
    }
}

// ── 登录 ────────────────────────────────────────────────────────────────

@Composable
fun WashLogin(
    state: WashUiState,
    model: WashViewModel,
    showHeading: Boolean = true,
    submitLabel: String = "登录洗衣账户",
) {
    LifeCard {
        if (showHeading) {
            Text("登录洗衣账户", color = InkDark, fontSize = 21.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            Text("使用手机号与短信验证码登录，首次登录会自动注册。", color = InkGray, fontSize = 12.sp)
            Spacer(Modifier.height(22.dp))
        } else {
            Text("先登录洗衣账户", color = InkDark, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
            Text("手机号 + 短信验证码，首次登录自动注册。", color = InkGray, fontSize = 12.sp)
            Spacer(Modifier.height(16.dp))
        }
        OutlinedTextField(
            value = state.phone,
            onValueChange = model::phone,
            label = { Text("手机号") },
            singleLine = true,
            enabled = !state.busy,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = state.code,
                onValueChange = model::code,
                label = { Text("短信验证码") },
                singleLine = true,
                enabled = !state.busy,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f),
            )
            TextButton(
                onClick = model::sendSms,
                enabled = !state.busy && state.validPhone && state.smsSeconds == 0,
                modifier = Modifier.width(112.dp),
            ) {
                Text(if (state.smsSeconds > 0) "${state.smsSeconds}s 后重发" else "获取验证码", fontSize = 12.sp)
            }
        }
        Spacer(Modifier.height(16.dp))
        ServiceActionButton(
            label = if (state.busy) "登录中…" else submitLabel,
            icon = Icons.Outlined.LocalLaundryService,
            enabled = !state.busy && state.validPhone && state.code.isNotBlank(),
            busy = state.busy,
            onClick = model::login,
        )
    }
}

// ── 扫码 ────────────────────────────────────────────────────────────────

@Composable
private fun ScanCard(state: WashUiState, model: WashViewModel) {
    val context = LocalContext.current
    var manual by rememberSaveable { mutableStateOf("") }
    var manualOpen by rememberSaveable { mutableStateOf(false) }

    val scanner = rememberLauncherForActivityResult(ScanContract()) { result ->
        result.contents?.let(model::bindQr)
    }
    fun launchScan() {
        scanner.launch(
            ScanOptions()
                .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                .setPrompt("对准洗衣机上的二维码")
                .setBeepEnabled(false)
                .setOrientationLocked(false)
        )
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) launchScan() else model.message("未开启相机权限，可以手动粘贴二维码内容")
    }

    LifeCard {
        Text("选择洗衣机", color = InkDark, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(4.dp))
        Text("扫洗衣机上的二维码，会自动带出这台机器的洗涤模式和价格。", color = InkGray, fontSize = 12.sp)
        Spacer(Modifier.height(16.dp))
        ServiceActionButton(
            label = if (state.busy) "识别中…" else "扫描洗衣机二维码",
            icon = Icons.Outlined.QrCodeScanner,
            enabled = !state.busy,
            busy = state.busy,
            onClick = {
                val granted = context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
                if (granted) launchScan() else permission.launch(Manifest.permission.CAMERA)
            },
        )
        TextButton(onClick = { manualOpen = !manualOpen }) {
            Text(if (manualOpen) "收起手动输入" else "扫码不行？手动粘贴二维码内容", fontSize = 12.sp)
        }
        if (manualOpen) {
            OutlinedTextField(
                value = manual,
                onValueChange = { manual = it },
                label = { Text("二维码内容") },
                minLines = 2,
                enabled = !state.busy,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(10.dp))
            TextButton(
                onClick = { if (manual.isNotBlank()) model.bindQr(manual.trim()) },
                enabled = !state.busy && manual.isNotBlank(),
            ) { Text("识别这台机器", fontSize = 13.sp) }
        }
    }
}

// ── 附近洗衣房 ──────────────────────────────────────────────────────────

/**
 * 附近洗衣房 + 门店级空闲数。
 *
 * 数据是「这家还剩几台能洗」，不是逐台状态（逐台状态要扫码，见 ScanCard）。
 * 默认只列最近的 6 家，其余收在「查看全部」里——普院实测有 92 家，
 * 一次全铺开会把扫码入口顶到很下面。
 */
// ── 附近洗衣房 ──────────────────────────────────────────────────────────

/**
 * 附近洗衣房 + 门店级空闲数。
 *
 * 数据是「这家还剩几台能洗」，不是逐台状态（逐台状态要扫码，见 ScanCard）。
 * 默认只列最近的 6 家，其余收在「查看全部」里——普院实测有 92 家，
 * 一次全铺开会把扫码入口顶到很下面。园区按钮用来把范围缩到自己住的园区。
 */
@Composable
private fun NearbyCard(state: WashUiState, model: WashViewModel) {
    // 换园区就回到收起状态：换成「恒园」只剩几家，没必要还挂着上一轮的展开。
    var expanded by remember(state.nearbyPark) { mutableStateOf(false) }
    var parkMenu by remember { mutableStateOf(false) }
    val shownList = state.nearbyShown

    LifeCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "附近洗衣房",
                color = InkDark, fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = model::loadNearby, enabled = !state.nearbyLoading) {
                Text(if (state.nearbyLoading) "查询中…" else "刷新", fontSize = 12.sp)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                when {
                    state.nearbyLoading && state.nearby.isEmpty() -> "正在查询空闲情况…"
                    state.nearbyError != null -> state.nearbyError
                    state.nearby.isEmpty() -> "暂无附近的洗衣房"
                    else -> "${shownList.size} 家 · 空闲 ${state.nearbyFreeTotal}/${state.nearbyWasherTotal} 台"
                },
                color = if (state.nearbyError != null) MaterialTheme.colorScheme.error else InkGray,
                fontSize = 11.sp,
                modifier = Modifier.weight(1f),
            )
            if (state.nearbyParks.isNotEmpty()) {
                Box {
                    // 园区筛选：92 家按园区收口，点开是一颗下拉菜单
                    Text(
                        "${state.nearbyPark ?: "全部园区"} ▾",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = ServiceKind.Laundry.ink,
                        modifier = Modifier
                            .background(ServiceKind.Laundry.soft, RoundedCornerShape(10.dp))
                            .clickable { parkMenu = true }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                    )
                    DropdownMenu(expanded = parkMenu, onDismissRequest = { parkMenu = false }) {
                        DropdownMenuItem(
                            text = { Text("全部园区", fontSize = 13.sp) },
                            onClick = { model.selectPark(null); parkMenu = false },
                        )
                        state.nearbyParks.forEach { park ->
                            DropdownMenuItem(
                                text = { Text(park, fontSize = 13.sp) },
                                onClick = { model.selectPark(park); parkMenu = false },
                            )
                        }
                    }
                }
            }
        }

        if (shownList.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            val shown = if (expanded) shownList else shownList.take(NEARBY_COLLAPSED_COUNT)
            shown.forEach { item ->
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(item.name, color = InkDark, fontSize = 13.sp)
                        Text(item.distanceText, color = InkGray, fontSize = 10.sp)
                    }
                    Text(
                        if (item.full) "满了" else "空闲 ${item.free}/${item.total}",
                        color = if (item.full) MaterialTheme.colorScheme.error else ServiceKind.Laundry.ink,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
            if (shownList.size > NEARBY_COLLAPSED_COUNT) {
                TextButton(onClick = { expanded = !expanded }) {
                    Text(
                        if (expanded) "收起" else "查看全部 ${shownList.size} 家",
                        fontSize = 12.sp, color = ServiceKind.Laundry.ink,
                    )
                }
            }
        }
    }
}

/** 收起状态下显示几行。 */
private const val NEARBY_COLLAPSED_COUNT = 6

// ── 设备与模式 ──────────────────────────────────────────────────────────

@Composable
private fun DeviceCard(state: WashUiState, model: WashViewModel) {
    val device = state.device ?: return
    LifeCard {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(Icons.Outlined.LocalLaundryService, null, Modifier.size(30.dp), tint = ServiceKind.Laundry.ink)
            Column(Modifier.weight(1f)) {
                Text(
                    device.store?.storeName.orEmpty().ifBlank { "洗衣机" },
                    color = InkDark, fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
                )
                Text(
                    listOf(
                        device.device?.deviceTypeName.orEmpty(),
                        device.device?.no?.takeIf { it.isNotBlank() }?.let { "$it 号机" }.orEmpty(),
                    ).filter { it.isNotBlank() }.joinToString(" · "),
                    color = InkGray, fontSize = 12.sp,
                )
            }
            TextButton(onClick = model::clearDevice, enabled = !state.busy) {
                Text("换一台", fontSize = 12.sp)
            }
        }
    }

    LifeCard {
        Text("洗涤模式", color = InkDark, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(10.dp))
        state.models.forEach { item ->
            ModelRow(item, selected = item.id == state.selectedModelId, enabled = !state.busy) {
                model.selectModel(item.id)
            }
        }
        LiquidSection(state, model)
        Spacer(Modifier.height(12.dp))
        ServiceActionButton(
            label = state.selectedModel?.let { "下单并支付 ¥${money(state.totalPrice)}" } ?: "请选择模式",
            icon = Icons.Outlined.Alarm,
            enabled = !state.busy && state.selectedModel != null,
            busy = state.busy,
            onClick = model::createOrder,
        )
        Spacer(Modifier.height(6.dp))
        Text("下单后请在 3 分钟内完成支付，超时机器会自动释放。", color = InkGray, fontSize = 11.sp)
    }
}

/**
 * 加购：洗衣液 / 除菌液。
 *
 * 只能从 `program/info` 拿到（`devices/{id}` 不返回），而且是**按机型**给的：
 * 单脱水整条为空，普通洗 / 小件洗 / 超强洗各有两个选项。换模式时 ViewModel 会重算勾选。
 */
@Composable
private fun LiquidSection(state: WashUiState, model: WashViewModel) {
    val features = state.liquidFeatures
    if (features.isEmpty()) return

    Spacer(Modifier.height(14.dp))
    Text("加购", color = InkDark, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
    Text(
        "洗衣液 / 除菌液单独计费，不加就不收。",
        color = InkGray, fontSize = 11.sp,
        modifier = Modifier.padding(top = 2.dp),
    )
    features.forEach { feature ->
        Spacer(Modifier.height(10.dp))
        Text(
            feature.name.ifBlank { feature.key },
            color = InkMid, fontSize = 12.sp, fontWeight = FontWeight.Medium,
        )
        Spacer(Modifier.height(4.dp))
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // 门店强制要求的项不给「不加」，否则下单会被服务端拒掉
            if (!state.forced(feature.key)) {
                LiquidChip(
                    label = "不加",
                    selected = state.selectedLiquids[feature.key] == null,
                    enabled = !state.busy,
                    onClick = { model.toggleLiquid(feature.key, 0) },
                )
            }
            feature.chooseableOptions.forEach { option ->
                LiquidChip(
                    label = "${option.name.ifBlank { "标准量" }} ¥${money(option.priceYuan)}",
                    selected = state.selectedLiquids[feature.key] == option.id,
                    enabled = !state.busy,
                    onClick = { model.toggleLiquid(feature.key, option.id) },
                )
            }
        }
    }
    if (state.liquidPrice > 0) {
        Spacer(Modifier.height(8.dp))
        Text(
            "加购合计 ¥${money(state.liquidPrice)}",
            color = ServiceKind.Laundry.ink, fontSize = 12.sp, fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
private fun LiquidChip(label: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Text(
        label,
        fontSize = 12.sp,
        color = if (selected) ServiceKind.Laundry.ink else InkMid,
        fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
        modifier = Modifier
            .background(
                if (selected) ServiceKind.Laundry.soft else MaterialTheme.colorScheme.surface,
                RoundedCornerShape(10.dp),
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
    )
}

@Composable
private fun ModelRow(item: UjingWashModel, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .padding(vertical = 4.dp)
            .background(
                if (selected) ServiceKind.Laundry.soft else MaterialTheme.colorScheme.surface,
                RoundedCornerShape(14.dp),
            )
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                item.workModel.ifBlank { "洗涤" },
                color = InkDark, fontSize = 14.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            )
            Text(
                listOf("¥${money(item.basePrice)}", "${item.time} 分钟", item.description)
                    .filter { it.isNotBlank() }.joinToString(" · "),
                color = InkGray, fontSize = 11.sp,
            )
        }
        TextButton(onClick = onClick, enabled = enabled) {
            Text(if (selected) "已选" else "选择", fontSize = 12.sp, color = ServiceKind.Laundry.ink)
        }
    }
}

// ── 订单 ────────────────────────────────────────────────────────────────

@Composable
private fun OrderCard(order: UjingOrderDetail, state: WashUiState, model: WashViewModel) {
    LifeCard {
        Text(order.title(), color = InkDark, fontSize = 17.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        Text(
            listOf(order.cycle, order.deviceTypeName, order.storeName)
                .filter { it.isNotBlank() }.joinToString(" · "),
            color = InkGray, fontSize = 12.sp,
        )
        Spacer(Modifier.height(12.dp))
        Text(order.statusLine(), color = InkMid, fontSize = 13.sp)
        if (order.remark.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(order.remark, color = InkGray, fontSize = 11.sp)
        }
        // 加购金额不进 payPrice，是单独一张子单（wp_order），这里要把两项合起来显示
        if (order.liquidYuan > 0) {
            Spacer(Modifier.height(6.dp))
            val names = order.wpOrder?.selectedPrograms.orEmpty()
                .map { it.name.substringAfter("-", it.name) }
                .filter { it.isNotBlank() }
                .joinToString(" + ")
            Text(
                listOf(
                    "洗涤 ¥${money(order.payPrice)}",
                    "加购 ${names.ifBlank { "洗涤剂" }} ¥${money(order.liquidYuan)}",
                ).joinToString(" · "),
                color = InkGray, fontSize = 11.sp,
            )
        }
        Spacer(Modifier.height(16.dp))
        if (state.unpaid) {
            ServiceActionButton(
                label = "去支付宝付款 ¥${money(order.totalYuan)}",
                icon = Icons.Outlined.Alarm,
                enabled = !state.busy,
                busy = state.busy,
                onClick = model::reopenPay,
            )
            Spacer(Modifier.height(6.dp))
            TextButton(onClick = model::cancelOrder, enabled = !state.busy) {
                Text("取消订单", fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = model::refreshOrder) { Text("刷新状态", fontSize = 12.sp) }
            }
        }
    }
}

private fun UjingOrderDetail.title(): String = when (status) {
    "10" -> "待支付"
    "17" -> "支付中"
    "20" -> "已支付，准备启动"
    "21" -> "启动中"
    "24" -> "正在投放洗涤剂"
    "30" -> "筒自洁中"
    "40" -> "洗衣中"
    "50" -> "已完成"
    "51" -> "支付超时，机器已释放"
    "52" -> "启动失败"
    "53" -> "已取消"
    else -> statusRemark.ifBlank { "订单状态 $status" }
}

private fun UjingOrderDetail.statusLine(): String {
    val parts = mutableListOf<String>()
    if (remainTime > 0) {
        val minutes = remainTime / 60
        parts += if (minutes <= 0) "剩余不足 1 分钟" else "剩余约 $minutes 分钟"
    }
    if (countDown > 0 && payFlag == 0) parts += "支付倒计时 ${countDown} 秒"
    if (orderNo.isNotBlank()) parts += "单号 $orderNo"
    return parts.joinToString(" · ").ifBlank { title() }
}

/** 价格是 Double，0.1 要显示成 0.1 而不是 0.10。 */
private fun money(value: Double): String =
    if (value % 1.0 == 0.0) value.toInt().toString() else String.format("%.2f", value).trimEnd('0').trimEnd('.')
