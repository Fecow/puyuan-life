package com.fengkao.timetable.ui.schedule

import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.fengkao.timetable.data.TermCalculator
import com.fengkao.timetable.data.TermSpec
import com.fengkao.timetable.data.grades.GradeRepository
import com.fengkao.timetable.data.model.PeriodTime
import com.fengkao.timetable.data.schedule.ClassCode
import com.fengkao.timetable.data.schedule.ClassDirectory
import com.fengkao.timetable.data.schedule.ClassOption
import com.fengkao.timetable.data.schedule.ClassTimetable
import com.fengkao.timetable.data.schedule.MajorOption
import com.fengkao.timetable.ui.MainViewModel
import com.fengkao.timetable.ui.theme.InkDark
import com.fengkao.timetable.ui.theme.InkGray
import com.fengkao.timetable.ui.theme.paletteMapForCourses
import kotlinx.coroutines.launch
import java.time.LocalDate

/**
 * 班级课表查询面板。
 *
 * 和教务原页面一致的四级级联：学院 → 专业 → 年级 → 班级。
 * 学院列表没有接口（页面服务端渲染），硬编码在 [ClassDirectory]；
 * 专业和班级分别走 `comm_cxZydmList` / `comm_cxBjdmList`。
 *
 * 注意：专业的 `value` 格式不统一（有 UUID 也有短码），但课表查询只认短码，
 * 所以查询参数一律从班号推导（[ClassCode]），不依赖列表里选的 ID。
 */
@Composable
fun ClassTimetablePanel(
    viewModel: MainViewModel,
    term: TermSpec,
    termStart: LocalDate,
    periodTimes: List<PeriodTime>,
    onDismiss: () -> Unit,
) {
    val today = remember { LocalDate.now() }
    val scope = rememberCoroutineScope()
    val currentWeek = remember(termStart) { TermCalculator.weekOf(termStart, today) }

    var collegeId by rememberSaveable { mutableStateOf(ClassDirectory.colleges.first().id) }
    var grade by rememberSaveable { mutableIntStateOf(ClassDirectory.defaultGrade(today)) }
    var majorId by rememberSaveable { mutableStateOf("") }
    var classId by rememberSaveable { mutableStateOf("") }
    var majors by remember { mutableStateOf<List<MajorOption>>(emptyList()) }
    var classes by remember { mutableStateOf<List<ClassOption>>(emptyList()) }
    var loadingMajors by remember { mutableStateOf(false) }
    var loadingClasses by remember { mutableStateOf(false) }

    var manualInput by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var plans by remember { mutableStateOf<List<ClassTimetable>?>(null) }
    var planIndex by remember { mutableIntStateOf(0) }
    var week by rememberSaveable { mutableIntStateOf(0) }

    // 换学院或年级 → 重拉专业，并清空下游选择
    LaunchedEffect(collegeId, grade) {
        loadingMajors = true
        majors = emptyList()
        classes = emptyList()
        majorId = ""
        classId = ""
        when (val r = viewModel.fetchClassMajors(collegeId, grade.toString())) {
            is GradeRepository.ApiResult.Ok -> majors = r.value
            is GradeRepository.ApiResult.Err -> error = r.message
        }
        loadingMajors = false
    }

    // 换专业 → 重拉班级
    LaunchedEffect(collegeId, grade, majorId) {
        if (majorId.isBlank()) return@LaunchedEffect
        loadingClasses = true
        classes = emptyList()
        classId = ""
        error = null
        val majorCode = majors.firstOrNull { it.id == majorId }?.code.orEmpty()
        when (val r = viewModel.fetchClassOptions(collegeId, majorId, grade.toString(), majorCode)) {
            is GradeRepository.ApiResult.Ok -> classes = r.value
            is GradeRepository.ApiResult.Err -> error = r.message
        }
        loadingClasses = false
    }

    fun query(target: String) {
        if (busy || target.isBlank()) return
        // 专业号必须用级联里选中的那个：它的 id 是 `zyh_id`（新专业是 UUID），
        // 班号前四位只是 `zyh` 短码，两者不等，传错了服务端静默返回空课表。
        val selectedMajor = majors.firstOrNull { it.id == majorId }
        val selectedClass = classes.firstOrNull { it.id == target }
        busy = true
        error = null
        scope.launch {
            when (
                val outcome = viewModel.fetchClassTimetables(
                    classId = target,
                    term = term,
                    majorId = majorId,
                    grade = grade.toString(),
                    majorCode = selectedMajor?.code.orEmpty(),
                    majorName = selectedMajor?.name.orEmpty(),
                    className = selectedClass?.name.orEmpty(),
                    collegeId = collegeId,
                )
            ) {
                is GradeRepository.ApiResult.Ok -> {
                    plans = outcome.value
                    planIndex = 0
                    week = currentWeek.coerceIn(1, outcome.value.first().maxWeek.coerceAtLeast(1))
                }
                is GradeRepository.ApiResult.Err -> {
                    error = outcome.message
                    plans = null
                }
            }
            busy = false
        }
    }

    val active = plans?.getOrNull(planIndex)

    Column(
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp)
            .padding(bottom = 28.dp)
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("班级课表", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = InkDark)
            Spacer(Modifier.weight(1f))
            IconButton(onClick = onDismiss) { Icon(Icons.Filled.Close, "关闭", tint = InkGray) }
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PickerField(
                label = "学院",
                value = ClassDirectory.colleges.firstOrNull { it.id == collegeId }?.name.orEmpty(),
                options = ClassDirectory.colleges.map { it.id to it.name },
                modifier = Modifier.weight(1f),
            ) { collegeId = it }
            PickerField(
                label = "年级",
                value = "${grade}级",
                options = ClassDirectory.grades(today).map { it.toString() to "${it}级" },
                modifier = Modifier.weight(1f),
            ) { grade = it.toIntOrNull() ?: grade }
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PickerField(
                label = "专业",
                value = majors.firstOrNull { it.id == majorId }?.name.orEmpty(),
                options = majors.map { it.id to it.name },
                loading = loadingMajors,
                modifier = Modifier.weight(1f),
            ) { majorId = it }
            PickerField(
                label = "班级",
                value = classes.firstOrNull { it.id == classId }?.name.orEmpty(),
                options = classes.map { it.id to it.name },
                loading = loadingClasses,
                enabled = majorId.isNotBlank(),
                modifier = Modifier.weight(1f),
            ) { classId = it }
        }
        Spacer(Modifier.height(10.dp))
        Button(
            onClick = { query(classId) },
            enabled = classId.isNotBlank() && !busy,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth().height(50.dp),
        ) {
            if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp,
                color = MaterialTheme.colorScheme.onPrimary)
            else Text("查看课表")
        }

        Spacer(Modifier.height(16.dp))
        Text("或直接输入 8 位班级号", fontSize = 12.sp, color = InkGray)
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = manualInput,
                onValueChange = { manualInput = it.filter(Char::isDigit).take(8) },
                singleLine = true,
                label = { Text("班级号") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(10.dp))
            TextButton(
                onClick = {
                    val id = ClassCode.parse(manualInput)
                    if (id == null) error = "班级号应为 8 位数字" else query(id)
                },
                enabled = !busy,
            ) { Text("查询") }
        }

        if (busy) {
            Spacer(Modifier.height(8.dp))
            Text("正在读取课表（会依次尝试课表1、2、3）…", fontSize = 12.sp, color = InkGray)
        }
        error?.let {
            Spacer(Modifier.height(10.dp))
            Text(it, fontSize = 13.sp, color = MaterialTheme.colorScheme.error)
        }

        if (active != null && plans != null) {
            Spacer(Modifier.height(18.dp))
            Text(
                active.className.ifBlank { "班级 ${active.classId}" },
                fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = InkDark,
            )
            Text("共 ${active.courses.size} 个课程格子 · 最晚第 ${active.maxWeek} 周",
                fontSize = 12.sp, color = InkGray)

            if (plans!!.size > 1) {
                Spacer(Modifier.height(12.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    plans!!.forEachIndexed { index, plan ->
                        FilterChip(
                            selected = index == planIndex,
                            onClick = {
                                planIndex = index
                                week = week.coerceIn(1, plan.maxWeek.coerceAtLeast(1))
                            },
                            label = { Text(plan.schemeName, fontSize = 12.sp) },
                        )
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
            if (active.maxWeek > 0) {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    (1..active.maxWeek).forEach { w ->
                        FilterChip(
                            selected = w == week,
                            onClick = { week = w },
                            label = { Text("$w", fontSize = 12.sp) },
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
            }
            val weekStart = remember(termStart, week) { TermCalculator.weekStart(termStart, week) }
            val weekEnd = weekStart.plusDays(6)
            ScheduleGrid(
                weekCourses = active.coursesOfWeek(week),
                weekStart = weekStart,
                today = today.takeIf { !it.isBefore(weekStart) && !it.isAfter(weekEnd) },
                periodTimes = periodTimes,
                paletteMap = paletteMapForCourses(active.courses),
                onCourseClick = { },
            )
            Spacer(Modifier.height(12.dp))
            Text("同一门课在不同周由不同老师上时会各占一格；多个课表方案来自教务的原始划分。",
                fontSize = 12.sp, color = InkGray)
        }
    }
}

/** 一级下拉选择。选项为空或加载中时按钮不可点，避免点开一个空菜单。 */
@Composable
private fun PickerField(
    label: String,
    value: String,
    options: List<Pair<String, String>>,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    loading: Boolean = false,
    onSelect: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier) {
        OutlinedButton(
            onClick = { expanded = true },
            enabled = enabled && !loading && options.isNotEmpty(),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth().height(46.dp),
            contentPadding = PaddingValues(horizontal = 12.dp),
        ) {
            Text(
                value.ifBlank { label },
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (loading) CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
            else Icon(Icons.Outlined.ArrowDropDown, null, Modifier.size(16.dp))
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { (id, name) ->
                DropdownMenuItem(
                    text = { Text(name, fontSize = 13.sp) },
                    onClick = {
                        expanded = false
                        onSelect(id)
                    },
                )
            }
        }
    }
}
