package com.fengkao.timetable.ui.privacy

import android.app.Activity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fengkao.timetable.ui.theme.BrandGreen
import com.fengkao.timetable.ui.theme.InkDark
import com.fengkao.timetable.ui.theme.InkGray
import com.fengkao.timetable.ui.theme.appBackground

/**
 * 首次启动的隐私同意页。
 *
 * 之所以必须有这一页：接了友盟统计之后，法规与友盟都要求「用户同意前不得初始化统计 SDK」。
 * 所以这里挡在最前面——点「同意」才写标记并启动统计；点「不同意」直接退出，不初始化、不上报。
 * 同意状态记在 [com.fengkao.timetable.data.local.SettingsStore]，之后不再弹。
 */
@Composable
fun PrivacyConsentScreen(onAccept: () -> Unit) {
    val context = LocalContext.current
    var showPolicy by remember { mutableStateOf(false) }

    if (showPolicy) {
        PrivacyPolicyPage(onBack = { showPolicy = false })
        return
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(appBackground())
            .systemBarsPadding()
            .padding(horizontal = 22.dp, vertical = 18.dp),
    ) {
        Text("欢迎使用 普院生活", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = InkDark)
        Spacer(Modifier.height(6.dp))
        Text(
            "在开始之前，请读一下我们怎么处理你的数据。只有点「同意并继续」，匿名使用统计才会启动。",
            fontSize = 12.sp,
            color = InkGray,
        )
        Spacer(Modifier.height(16.dp))

        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            SummaryItem(
                "课表、成绩这些数据只存在你手机里",
                "它们来自你登录的学校教务系统，保存在本地，不会上传到我们的服务器。",
            )
            SummaryItem(
                "会采集匿名设备信息，用来看有多少人在用",
                "接入友盟统计 SDK，采集设备型号、系统版本、设备标识符（OAID 等）和应用版本，用于统计使用量与崩溃排查，无法定位到具体个人。",
            )
            SummaryItem(
                "不读通讯录、短信、相册、麦克风",
                "洗澡和洗衣用的是蓝牙，附近设备扫描所需的权限只用于发现设备，不用于定位你。",
            )
            SummaryItem(
                "随时可以关掉统计",
                "同意之后也能在「我的 → 应用设置」里关闭，关闭后不再上报。",
            )
            Spacer(Modifier.height(8.dp))
            TextButton(onClick = { showPolicy = true }) {
                Text("查看完整隐私政策", color = BrandGreen, fontSize = 13.sp)
            }
        }

        Spacer(Modifier.height(8.dp))
        Button(
            onClick = onAccept,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(containerColor = BrandGreen),
        ) { Text("同意并继续", fontSize = 15.sp) }
        Spacer(Modifier.height(4.dp))
        TextButton(
            onClick = { (context as? Activity)?.finishAffinity() },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("不同意并退出", color = InkGray, fontSize = 12.sp)
        }
    }
}

@Composable
private fun SummaryItem(title: String, body: String) {
    Column(Modifier.fillMaxWidth().padding(vertical = 7.dp)) {
        Text(title, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = InkDark)
        Spacer(Modifier.height(3.dp))
        Text(body, fontSize = 12.sp, color = InkGray, lineHeight = 18.sp)
    }
}

@Composable
private fun PrivacyPolicyPage(onBack: () -> Unit) {
    Column(
        Modifier
            .fillMaxSize()
            .background(appBackground())
            .systemBarsPadding()
            .padding(horizontal = 20.dp),
    ) {
        TextButton(onClick = onBack) { Text("返回", color = BrandGreen, fontSize = 13.sp) }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            Text("普院生活 隐私政策", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = InkDark)
            Spacer(Modifier.height(4.dp))
            Text("更新日期：2026-12-05", fontSize = 11.sp, color = InkGray)
            Spacer(Modifier.height(14.dp))
            PolicyText(PRIVACY_POLICY)
            Spacer(Modifier.height(30.dp))
        }
    }
}

@Composable
private fun PolicyText(text: String) {
    text.split("\n\n").forEach { block ->
        val isHeading = block.startsWith("§")
        Text(
            block.removePrefix("§"),
            fontSize = if (isHeading) 14.sp else 12.sp,
            fontWeight = if (isHeading) FontWeight.SemiBold else FontWeight.Normal,
            color = if (isHeading) InkDark else InkGray,
            lineHeight = 19.sp,
            modifier = Modifier.padding(bottom = if (isHeading) 6.dp else 12.dp),
        )
    }
}

/**
 * 政策正文。写实、不夸大：只声明 App 实际做的事。
 * 每段之间用空行分隔，段首带 § 的会按小标题渲染。
 */
private const val PRIVACY_POLICY = """§一、我们处理哪些数据

1. 课表、成绩、考试、学籍、空闲教室等教务数据：由你登录的普洱学院教务系统提供，保存在你的手机本地数据库中。我们不上传、不备份、不查看这些内容。

2. 洗澡与洗衣数据：来自趣智校园和 u净两个第三方服务，仅用于在 App 内显示设备状态、余额、订单与用水/洗衣记录。支付在你自己的支付宝里完成，App 不接触你的支付账户信息。

3. 匿名使用统计：为知道有多少人在用、还有哪些版本在使用、以及定位崩溃，我们接入了友盟统计 SDK。它采集设备型号、操作系统版本、设备标识符（OAID 等）、应用版本号、启动与页面访问事件。这些信息用于生成聚合报表，无法定位到具体某个人。

§二、我们不收集什么

- 不收集你的姓名、学号、手机号的明文，也不会上传；
- 不读取通讯录、短信、相册、麦克风、剪贴板；
- 不采集精确地理位置。洗澡与洗衣功能扫描附近蓝牙设备所需的权限只用于发现设备，不用于定位。

§三、第三方 SDK

友盟统计 SDK（友盟同欣（北京）科技有限公司）
用途：统计分析
收集：设备信息、设备标识符、应用版本、页面访问事件
其隐私政策见 https://www.umeng.com/page/policy

§四、你的选择

- 首次启动时可以选择不同意，那将不启用统计，代价是无法使用本 App；
- 同意之后，也可以在「我的 → 应用设置 → 匿名使用统计」里关闭，关闭后不再上报；
- 卸载 App 即清除本地全部数据。

§五、联系方式

如有疑问，可在 GitHub 仓库 https://github.com/Fecow/puyuan-life 提 Issue。"""
