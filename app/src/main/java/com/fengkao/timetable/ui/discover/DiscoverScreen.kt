package com.fengkao.timetable.ui.discover

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fengkao.timetable.ui.MainViewModel
import com.fengkao.timetable.ui.stats.StatsContent
import com.fengkao.timetable.ui.theme.InkDark
import com.fengkao.timetable.ui.theme.IsDark
import com.fengkao.timetable.ui.theme.appBackground

private val INDIGO = Color(0xFF4E6EF2)
private val TEXT_WEAK: Color get() = if (IsDark) Color(0xFF828A9A) else Color(0xFF9AA3B2)

/**
 * 分析：课表统计（课程门数 / 学分 / 课时分布 / 学费换算）。
 * 入口在课程页的加号旁边。
 */
@Composable
fun DiscoverScreen(viewModel: MainViewModel, onBack: (() -> Unit)? = null) {
    LazyColumn(
        Modifier
            .fillMaxSize()
            .background(appBackground())
            .statusBarsPadding()
    ) {
        item {
            onBack?.let { TextButton(onClick = it) { Text("返回", color = INDIGO) } }
            Spacer(Modifier.height(4.dp))
            Text(
                "分析",
                fontSize = 26.sp,
                fontWeight = FontWeight.Bold,
                color = InkDark,
                modifier = Modifier.padding(horizontal = 20.dp),
            )
            Text(
                "课表统计",
                fontSize = 12.sp,
                color = TEXT_WEAK,
                modifier = Modifier
                    .padding(horizontal = 20.dp)
                    .padding(top = 3.dp),
            )
            Spacer(Modifier.height(14.dp))
        }
        item {
            StatsContent(viewModel)
        }
    }
}
