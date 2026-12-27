package com.fengkao.timetable.ui.privacy

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fengkao.timetable.ui.theme.InkDark
import com.fengkao.timetable.ui.theme.InkGray

/**
 * 免责声明正文。挂在「我的 → 关于 → 免责声明」，由 SettingsPage 提供滚动与边距。
 *
 * 和隐私政策的取向不同：隐私政策说明「怎么处理数据」，
 * 这里说明「谁做的、数据靠不靠谱、出问题谁负责」。
 */
@Composable
fun DisclaimerPage() {
    Text("更新日期：2026-12-05", fontSize = 11.sp, color = InkGray)
    Spacer(Modifier.height(12.dp))
    DISCLAIMER.split("\n\n").forEach { block ->
        val heading = block.startsWith("§")
        Text(
            block.removePrefix("§"),
            fontSize = if (heading) 14.sp else 12.sp,
            fontWeight = if (heading) FontWeight.SemiBold else FontWeight.Normal,
            color = if (heading) InkDark else InkGray,
            lineHeight = 19.sp,
            modifier = Modifier.padding(bottom = if (heading) 6.dp else 14.dp),
        )
    }
    Spacer(Modifier.height(24.dp))
}

private const val DISCLAIMER = """§一、非官方出品

本应用由个人独立开发维护，与普洱学院及其任何部门、学院、教务处、后勤集团均无隶属或合作关系，不代表学校官方立场。应用中出现的校名、院系名、楼栋名仅用于说明数据来源与适用场景。

§二、数据来源与准确性

课表、成绩、考试、学籍、已选课程、空闲教室数据来自普洱学院教务系统；洗澡数据来自趣智校园，洗衣数据来自 u净。这些数据由第三方系统提供，开发者无法保证其完整、准确与实时。因数据延迟、错误或接口变更造成的影响，开发者不承担责任。

§三、使用风险

本应用为个人学习与生活便利而开发，按「现状」提供，不作任何明示或暗示的担保。学校系统升级、接口调整或服务下线，可能导致本应用部分或全部功能失效。

§四、账号与凭据

登录教务、洗澡、洗衣的账号密码只保存在你本机（加密存储），不会上传到任何开发者服务器。请使用你自己的账号，不要用本应用登录他人账号。

§五、使用范围

请勿将本应用用于商业用途、批量抓取数据、转售服务，或任何损害学校、服务商及他人利益的行为。

§六、责任限制

在法律允许的最大范围内，开发者不对使用或无法使用本应用所造成的任何直接或间接损失承担责任。

§七、条款变更

本声明可能随版本更新而调整，调整后的内容随新版本一并发布。继续使用即视为接受更新后的声明。"""
