package com.fengkao.timetable.ui.grades

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Assignment
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Badge
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Event
import androidx.compose.material.icons.outlined.Grade
import androidx.compose.material.icons.outlined.MeetingRoom
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fengkao.timetable.data.TermSpec
import com.fengkao.timetable.data.grades.Classroom
import com.fengkao.timetable.data.grades.ExamRecord
import com.fengkao.timetable.data.grades.SelectedCourse
import com.fengkao.timetable.data.model.CachedSchedule
import com.fengkao.timetable.ui.profile.SettingsHint
import com.fengkao.timetable.ui.profile.SettingsItem
import com.fengkao.timetable.ui.profile.SettingsSection
import com.fengkao.timetable.ui.profile.SettingsValue
import com.fengkao.timetable.ui.theme.BrandGreen
import com.fengkao.timetable.ui.theme.BrandGreenSoft
import com.fengkao.timetable.ui.theme.CardWhite
import com.fengkao.timetable.ui.theme.InkDark
import com.fengkao.timetable.ui.theme.InkGray
import com.fengkao.timetable.ui.theme.InkMid

/** 教务工具箱首页只做入口，具体内容在独立页面展示。 */
@Composable
internal fun AcademicToolsScreen(
    loggedIn: Boolean,
    onLogin: () -> Unit,
    onStudent: () -> Unit,
    onExams: () -> Unit,
    onClassrooms: () -> Unit,
    onSelected: () -> Unit,
    onExport: () -> Unit,
) {
    if (!loggedIn) {
        SettingsSection("学习工具") {
            Text(
                "请先在“我的 → 校园服务账户 → 教务系统账户”登录教务系统。登录后课表、成绩、考试和学籍信息都使用同一个会话。",
                color = InkMid,
                fontSize = 13.sp,
                lineHeight = 20.sp,
                modifier = Modifier.padding(16.dp),
            )
            TextButton(
                onClick = onLogin,
                modifier = Modifier.padding(horizontal = 12.dp).padding(bottom = 8.dp),
            ) {
                Text("前往教务登录")
            }
        }
        return
    }
    SettingsSection("学业信息") {
        SettingsItem("学籍信息", Icons.Outlined.Badge, "姓名、班级、专业与学籍状态", divider = true) { onStudent() }
        SettingsItem("考试信息", Icons.Outlined.Event, "考试时间与地点", divider = true) { onExams() }
        SettingsItem("空闲教室", Icons.Outlined.MeetingRoom, "按周次、星期、节次查空教室") { onClassrooms() }
    }
    SettingsSection("选课") {
        SettingsItem("已选课程", Icons.Outlined.Assignment, "查看并退选课程") { onSelected() }
    }
    SettingsSection("导出") {
        SettingsItem("导出 PDF", Icons.Outlined.Description, "课程表与学业成绩单") { onExport() }
    }
    SettingsHint("所有页面共用当前教务登录会话；退课结果以教务系统为准。")
}

// ── 学籍信息 ────────────────────────────────────────────────────────────

@Composable
internal fun AcademicStudentPage(state: AcademicToolsState) {
    ToolStatus(state)
    state.student?.let { profile ->
        SettingsSection("学籍信息") {
            listOf(
                "姓名" to profile.name,
                "学号" to profile.studentId,
                "班级" to profile.className,
                "专业" to profile.major,
                "学院" to profile.college,
                "学籍状态" to listOf(profile.status, profile.registerState)
                    .filter { it.isNotBlank() }.joinToString(" · "),
                "培养层次" to profile.education,
                "入学日期" to profile.enrollDate,
            ).filter { it.second.isNotBlank() }.forEach { (label, value) -> SettingsValue(label, value) }
        }
        SettingsSection("个人信息") {
            listOf(
                "出生日期" to profile.birthday,
                "民族" to profile.nation,
                "政治面貌" to profile.political,
                "生源地" to profile.hometown,
            ).filter { it.second.isNotBlank() }.forEach { (label, value) -> SettingsValue(label, value) }
        }
        SettingsSection("联系方式") {
            listOf(
                "手机号" to profile.phone,
                "身份证号" to profile.idCard,
            ).filter { it.second.isNotBlank() }.forEach { (label, value) -> SettingsValue(label, value) }
        }
        SettingsSection("入学考试") {
            listOf(
                "考生号" to profile.examNo,
                "准考证号" to profile.examTicket,
            ).filter { it.second.isNotBlank() }.forEach { (label, value) -> SettingsValue(label, value) }
        }
    }
    if (state.student == null && state.loading == null) SettingsHint("还没有读取到学籍信息")
}

// ── 空闲教室 ────────────────────────────────────────────────────────────

/** 教务节次里常见的两节一组，第 4-5 节就是抓包里那个 jcd=24。 */
/** 一天最多 13 节，起始与结束都在这条范围里任选 */
private const val MaxSection = 13
private const val WeekCount = 20

@Composable
internal fun AcademicClassroomsPage(
    state: AcademicToolsState,
    defaultWeek: Int,
    defaultWeekday: Int,
    onQuery: (
        week: Int, weekday: Int, sections: Set<Int>,
        place: String, minSeats: Int?, maxSeats: Int?,
    ) -> Unit,
) {
    var week by remember { mutableStateOf(defaultWeek.coerceIn(1, WeekCount)) }
    var weekday by remember { mutableStateOf(defaultWeekday.coerceIn(1, 7)) }
    // 节次可任意组合，不要求连续；空集合表示不限制，等同教务的「清空」
    var sections by remember { mutableStateOf(setOf(1, 2)) }
    // 场地名称与座位数区间交给教务筛（cdmc / qszws / jszws），空串表示不限
    var place by remember { mutableStateOf("") }
    var minSeats by remember { mutableStateOf("") }
    var maxSeats by remember { mutableStateOf("") }
    // 以下两项是本地筛选：空串代表「全部」
    var building by remember { mutableStateOf("") }
    var buildingMenu by remember { mutableStateOf(false) }
    var category by remember { mutableStateOf("") }
    var categoryMenu by remember { mutableStateOf(false) }
    val query = {
        onQuery(week, weekday, sections, place, minSeats.toIntOrNull(), maxSeats.toIntOrNull())
    }

    // 楼栋与类别都从查询结果里累积：换节次后结果集变小，之前见过的选项也不会从列表里消失
    val buildings = remember { mutableStateListOf<String>() }
    val categories = remember { mutableStateListOf<String>() }
    LaunchedEffect(state.classrooms) {
        state.classrooms.map { it.building }.filter { it.isNotBlank() }.distinct()
            .forEach { name -> if (!buildings.contains(name)) buildings.add(name) }
        if (building.isNotBlank() && buildings.none { it == building }) building = ""
        state.classrooms.map { it.category }.filter { it.isNotBlank() }.distinct()
            .forEach { name -> if (!categories.contains(name)) categories.add(name) }
        if (category.isNotBlank() && categories.none { it == category }) category = ""
    }

    LaunchedEffect(Unit) { query() }

    SettingsSection("周次") {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            (1..WeekCount).forEach { w ->
                ChoiceChip("$w", selected = w == week) { week = w }
            }
        }
    }
    SettingsSection("星期") {
        Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("一", "二", "三", "四", "五", "六", "日").forEachIndexed { index, label ->
                ChoiceChip(label, selected = index + 1 == weekday, modifier = Modifier.weight(1f)) {
                    weekday = index + 1
                }
            }
        }
    }
    SettingsSection("场地") {
        Column(Modifier.fillMaxWidth().padding(12.dp)) {
            OutlinedTextField(
                value = place,
                onValueChange = { place = it.take(24) },
                singleLine = true,
                label = { Text("场地名称", fontSize = 12.sp) },
                placeholder = { Text("如 敏学楼、机房、实训室", color = InkGray, fontSize = 12.sp) },
                textStyle = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(10.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = minSeats,
                    onValueChange = { minSeats = it.filter(Char::isDigit).take(4) },
                    singleLine = true,
                    label = { Text("座位下限", fontSize = 12.sp) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f),
                )
                Text("–", color = InkMid, fontSize = 13.sp)
                OutlinedTextField(
                    value = maxSeats,
                    onValueChange = { maxSeats = it.filter(Char::isDigit).take(4) },
                    singleLine = true,
                    label = { Text("座位上限", fontSize = 12.sp) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                "名称与座位数由教务筛；留空表示不限。",
                color = InkGray,
                fontSize = 11.sp,
            )
        }
    }
    SettingsSection("节次") {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            (1..MaxSection).forEach { s ->
                ChoiceChip("$s", selected = sections.contains(s)) {
                    // 可任意组合，再点一次取消
                    sections = if (sections.contains(s)) sections - s else sections + s
                }
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                if (sections.isEmpty()) "未选节次 = 不限时段"
                else "已选 " + sections.sorted().joinToString("、") + " 节",
                color = InkMid,
                fontSize = 11.sp,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = { sections = emptySet() }) {
                Text("清空", color = InkMid, fontSize = 12.sp)
            }
        }
        OutlinedButton(
            onClick = { query() },
            enabled = state.loading == null,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(bottom = 12.dp),
        ) {
            Text(if (state.loading != null) "查询中…" else "查询空闲教室", color = BrandGreen, fontSize = 13.sp)
        }
    }
    if (buildings.isNotEmpty()) {
        SettingsSection("楼栋") {
            Box(Modifier.fillMaxWidth().padding(12.dp)) {
                OutlinedButton(onClick = { buildingMenu = true }) {
                    Text(
                        if (building.isBlank()) "全部楼栋" else building,
                        color = InkDark,
                        fontSize = 13.sp,
                    )
                    Spacer(Modifier.size(6.dp))
                    Icon(
                        Icons.Outlined.KeyboardArrowDown,
                        contentDescription = "选择楼栋",
                        tint = InkMid,
                        modifier = Modifier.size(18.dp),
                    )
                }
                DropdownMenu(
                    expanded = buildingMenu,
                    onDismissRequest = { buildingMenu = false },
                ) {
                    DropdownMenuItem(
                        text = { Text("全部楼栋") },
                        onClick = { building = ""; buildingMenu = false },
                    )
                    buildings.forEach { name ->
                        DropdownMenuItem(
                            text = { Text(name) },
                            onClick = { building = name; buildingMenu = false },
                        )
                    }
                }
            }
        }
    }

    if (categories.isNotEmpty()) {
        SettingsSection("场地类别") {
            Box(Modifier.fillMaxWidth().padding(12.dp)) {
                OutlinedButton(onClick = { categoryMenu = true }) {
                    Text(
                        if (category.isBlank()) "全部类别" else category,
                        color = InkDark,
                        fontSize = 13.sp,
                    )
                    Spacer(Modifier.size(6.dp))
                    Icon(
                        Icons.Outlined.KeyboardArrowDown,
                        contentDescription = "选择场地类别",
                        tint = InkMid,
                        modifier = Modifier.size(18.dp),
                    )
                }
                DropdownMenu(
                    expanded = categoryMenu,
                    onDismissRequest = { categoryMenu = false },
                ) {
                    DropdownMenuItem(
                        text = { Text("全部类别") },
                        onClick = { category = ""; categoryMenu = false },
                    )
                    categories.forEach { name ->
                        DropdownMenuItem(
                            text = { Text(name) },
                            onClick = { category = name; categoryMenu = false },
                        )
                    }
                }
            }
        }
    }

    ToolStatus(state)
    val shown = remember(state.classrooms, building, category) {
        state.classrooms
            .filter { building.isBlank() || it.building == building }
            .filter { category.isBlank() || it.category == category }
    }
    if (shown.isNotEmpty()) {
        // 教务的总数可能与本次取回条数不同（有分页上限），两个数分开显示；
        // 有本地筛选（楼栋 / 类别）时总数只对当前条件有意义，直接用过滤后的条数
        val localFilter = listOf(building, category).filter { it.isNotBlank() }.joinToString(" · ")
        val title = if (localFilter.isNotBlank()) {
            "空闲教室 · $localFilter（${shown.size} 间）"
        } else {
            val total = state.classroomTotal.takeIf { it > 0 } ?: state.classrooms.size
            if (total > state.classrooms.size) {
                "空闲教室（共 $total 间 · 显示前 ${state.classrooms.size} 间）"
            } else {
                "空闲教室（$total 间）"
            }
        }
        SettingsSection(title) {
            shown.forEach { room ->
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Text(room.name, color = InkDark, fontWeight = FontWeight.Medium, fontSize = 14.sp)
                    Text(
                        listOf(room.building, room.category, "${room.seats} 座".takeIf { room.seats.isNotBlank() })
                            .filterNotNull().filter { it.isNotBlank() }.joinToString(" · "),
                        color = InkGray, fontSize = 11.sp,
                    )
                }
            }
        }
    } else if (state.loading == null && state.message == null) {
        if ((building.isNotBlank() || category.isNotBlank()) && state.classrooms.isNotEmpty()) {
            val filter = listOf(building, category).filter { it.isNotBlank() }.joinToString(" · ")
            SettingsHint("这个时段 $filter 没有空闲教室，换个楼栋、类别或节次试试。")
        } else {
            SettingsHint("这个时段没有查询到空闲教室，换个周次、节次或放宽场地条件试试。")
        }
    }
    SettingsHint("数据来自教务空闲教室查询；教室临时借用可能不在此列表内。")
}

@Composable
private fun ChoiceChip(
    text: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = if (selected) BrandGreenSoft else CardWhite,
        border = if (selected) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier,
    ) {
        Text(
            text,
            color = if (selected) BrandGreen else InkMid,
            fontSize = 12.sp,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
        )
    }
}

// ── 考试信息 / 已选课程 / 导出 ──────────────────────────────────────────

/** 25-26-1 这种短标签，够区分学期，又不会把一行撑爆。 */
private fun termChipLabel(term: TermSpec): String =
    "${term.xnm % 100}-${(term.xnm + 1) % 100}-${term.term}"

@Composable
internal fun AcademicExamsPage(
    state: AcademicToolsState,
    terms: List<TermSpec>,
    initialTerm: TermSpec,
    onLoad: (TermSpec) -> Unit,
) {
    var term by remember { mutableStateOf(initialTerm) }
    LaunchedEffect(Unit) { onLoad(term) }

    SettingsSection("学期") {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            terms.forEach { candidate ->
                ChoiceChip(termChipLabel(candidate), selected = candidate == term) {
                    if (candidate != term) {
                        term = candidate
                        onLoad(candidate)
                    }
                }
            }
        }
    }

    ToolStatus(state)
    if (state.exams.isNotEmpty()) {
        ExamCard(state.exams)
    } else if (state.loading == null) {
        SettingsHint("这个学期还没有考试安排，换个学期看看。")
    }
}

@Composable
internal fun AcademicSelectedPage(state: AcademicToolsState, onDrop: (SelectedCourse) -> Unit) {
    ToolStatus(state)
    if (state.selected.isNotEmpty()) SelectedCard(state.selected, onDrop)
    else if (state.loading == null) SettingsHint("还没有已选课程")
}

@Composable
internal fun AcademicExportPage(
    state: AcademicToolsState,
    schedule: CachedSchedule?,
    onExportSchedule: () -> Unit,
    onExportGrades: () -> Unit,
) {
    ToolStatus(state)
    SettingsSection("导出 PDF") {
        SettingsItem("课程表 PDF", Icons.Outlined.CalendarMonth, "保存到下载/普院生活", enabled = schedule != null, divider = true) {
            onExportSchedule()
        }
        SettingsItem("学业成绩 PDF", Icons.Outlined.Description, "保存到下载/普院生活") { onExportGrades() }
    }
    state.pdfPath?.let { SettingsHint("已保存：$it") }
}

@Composable
private fun ToolStatus(state: AcademicToolsState) {
    state.loading?.let {
        LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 6.dp))
        SettingsHint("正在读取$it…")
    }
    state.message?.let { SettingsHint(it, error = state.error) }
}

@Composable
private fun ExamCard(exams: List<ExamRecord>) {
    SettingsSection("考试安排") {
        exams.forEach { exam ->
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                Text(exam.title, color = InkDark, fontWeight = FontWeight.Medium, fontSize = 14.sp)
                // 本校考试现场排座，接口不返回座位号；空值直接跳过，不留连串空格。
                Text(
                    listOf(exam.time, exam.place).filter { it.isNotBlank() }.joinToString("  "),
                    color = InkMid, fontSize = 12.sp,
                )
                Text(listOf(exam.examName, exam.teacher, "${exam.credit} 学分".takeIf { exam.credit.isNotBlank() })
                    .filterNotNull().filter { it.isNotBlank() }.joinToString(" · "),
                    color = InkGray, fontSize = 11.sp)
            }
        }
    }
}

@Composable
private fun SelectedCard(courses: List<SelectedCourse>, onDrop: (SelectedCourse) -> Unit) {
    SettingsSection("已选课程") {
        courses.forEach { course ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(course.title, color = InkDark, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Text(listOf(course.teacher, course.credit + " 学分", course.place).filter { it.isNotBlank() }.joinToString(" · "),
                        color = InkGray, fontSize = 11.sp)
                }
                TextButton(onClick = { onDrop(course) }) { Text("退课", color = MaterialTheme.colorScheme.error, fontSize = 12.sp) }
            }
        }
    }
}
