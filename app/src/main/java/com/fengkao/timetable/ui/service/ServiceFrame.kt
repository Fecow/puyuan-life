package com.fengkao.timetable.ui.service

import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.PowerSettingsNew
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fengkao.timetable.ui.profile.SettingsItem
import com.fengkao.timetable.ui.profile.SettingsSection
import com.fengkao.timetable.ui.theme.CardWhite
import com.fengkao.timetable.ui.theme.InkDark
import com.fengkao.timetable.ui.theme.InkMid
import com.fengkao.timetable.ui.theme.IsDark
import com.fengkao.timetable.ui.theme.SageBg
import com.fengkao.timetable.ui.theme.appBackground

/**
 * 校园服务的页面骨架与通用组件。
 *
 * 原本这部分放在 `ui/water` 包（与饮水页混在一起），洗澡与洗衣两个页面都依赖它。
 * 自用版把饮水页移除后，把它提到 `ui/service` 作为中立基础设施，
 * 包名不再表达任何单一服务。
 */

@Composable
fun LifeTheme(kind: ServiceKind = ServiceKind.Laundry, content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = MaterialTheme.colorScheme.copy(
        primary = kind.ink, onPrimary = if (IsDark) Color(0xFF1C1C20) else Color.White,
        primaryContainer = kind.soft, onPrimaryContainer = kind.ink,
        surface = CardWhite, onSurface = InkDark, onSurfaceVariant = InkMid,
        background = SageBg, onBackground = InkDark,
    ), content = content)
}

@Composable
fun LifePage(embedded: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxSize()
            // 作为服务页的子页（embedded）时不要再铺一层不透明底色：
            // 否则会把外层的整块水彩背景盖掉，只剩标题那一条缝能看见图。
            // 单独成页时才需要自己兜底，避免透出上一层内容。
            .then(if (embedded) Modifier else Modifier.background(appBackground()))
            .then(if (embedded) Modifier else Modifier.statusBarsPadding())
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(top = if (embedded) 10.dp else 12.dp, bottom = 120.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp), content = content)
}

@Composable
fun LifeHeader(title: String, subtitle: String, icon: ImageVector, kind: ServiceKind = ServiceKind.Laundry) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(kind.soft).padding(20.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Icon(icon, null, Modifier.size(44.dp), tint = kind.ink)
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 28.sp, fontWeight = FontWeight.Bold, color = InkDark)
            Spacer(Modifier.height(6.dp))
            Text(subtitle, fontSize = 14.sp, color = InkMid)
        }
    }
}

@Composable
fun LifeCard(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(CardWhite).padding(20.dp), content = content)
}

@Composable
fun ServiceDeviceCard(name: String?, icon: ImageVector, status: String, busy: Boolean,
    action: String, enabled: Boolean, tip: String, onAction: () -> Unit,
    kind: ServiceKind = ServiceKind.Laundry, beforeAction: @Composable ColumnScope.() -> Unit = {}) {
    LifeCard {
        ServiceDeviceSummary(name, icon, kind)
        if (status.isNotBlank()) {
            Spacer(Modifier.height(20.dp))
            Text(status, color = InkMid, fontSize = 14.sp)
        }
        beforeAction()
        Spacer(Modifier.height(22.dp))
        ServiceActionButton(action, Icons.Outlined.PowerSettingsNew, enabled, onAction, kind, busy)
        Spacer(Modifier.height(12.dp))
        Text(tip, color = InkMid, fontSize = 14.sp)
    }
}

@Composable
fun ServiceDeviceSummary(name: String?, icon: ImageVector, kind: ServiceKind = ServiceKind.Laundry) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Box(Modifier.size(64.dp).clip(RoundedCornerShape(20.dp)).background(kind.soft),
            contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(32.dp), tint = kind.ink)
        }
        Column(Modifier.weight(1f)) {
            Text(kind.deviceLabel, color = InkMid, fontSize = 14.sp)
            Spacer(Modifier.height(6.dp))
            Text(
                name ?: kind.emptyHint,
                fontSize = 21.sp, fontWeight = FontWeight.Bold, color = InkDark,
            )
        }
    }
}

@Composable
fun ServiceActionButton(label: String, icon: ImageVector, enabled: Boolean, onClick: () -> Unit,
    kind: ServiceKind = ServiceKind.Laundry, busy: Boolean = false) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    // 颜色只表达「可用/按压」：可用时恒为服务主色（busy 也不变色，只换转圈图标），
    // 按压时同色加深；灰色只留给 Material 默认的禁用态（真的不可用时）。
    Button(onClick = onClick, enabled = enabled, interactionSource = interactionSource,
        modifier = Modifier.fillMaxWidth().height(54.dp),
        shape = RoundedCornerShape(16.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = if (pressed) kind.actionPressed else kind.action,
            contentColor = Color.White)) {
        if (busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = LocalContentColor.current)
        else Icon(icon, null, Modifier.size(22.dp))
        Spacer(Modifier.width(8.dp))
        Text(label, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
fun DeviceManagementEntry(kind: ServiceKind = ServiceKind.Laundry, title: String = "设备管理",
    subtitle: String = "绑定、更换与设备信息", onClick: () -> Unit) {
    SettingsSection { SettingsItem(title, Icons.Outlined.Settings, subtitle, iconTint = kind.ink, onClick = onClick) }
}

@Composable
fun DeviceManagementHeader(title: String = "设备管理", onBack: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "返回", tint = InkDark) }
        Text(title, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = InkDark)
    }
}

@Composable
fun ServiceMessage(message: String?, error: Boolean, retry: Boolean = false, busy: Boolean = false, onRetry: () -> Unit = {}) {
    if (message != null) {
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
            .background(if (error) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.primaryContainer).padding(14.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text(message, color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onPrimaryContainer,
                fontSize = 14.sp, modifier = Modifier.weight(1f))
            if (retry) TextButton(onClick = onRetry, enabled = !busy) { Text("重试", fontSize = 12.sp) }
        }
    }
}
