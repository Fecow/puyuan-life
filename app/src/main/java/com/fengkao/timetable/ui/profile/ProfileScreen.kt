package com.fengkao.timetable.ui.profile

import android.app.Activity
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.automirrored.outlined.List
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel as composeViewModel
import com.fengkao.timetable.SyncScheduler
import com.fengkao.timetable.data.TermCalculator
import com.fengkao.timetable.ui.MainViewModel
import com.fengkao.timetable.ui.collectMainPageState

import com.fengkao.timetable.ui.wash.WashViewModel
import com.fengkao.timetable.ui.shower.ShowerViewModel
import com.fengkao.timetable.ui.theme.*
import com.fengkao.timetable.ui.navigation.PageStack

@Composable
fun ProfileScreen(
    viewModel: MainViewModel,
    showerModel: ShowerViewModel,
    washModel: WashViewModel,
) {
    val state = viewModel.collectMainPageState()
    val shower by showerModel.state.collectAsStateWithLifecycle()
    val wash by washModel.state.collectAsStateWithLifecycle()
    val infoModel: ProfileInfoViewModel = composeViewModel()
    val context = LocalContext.current
    val webImportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) viewModel.reloadAfterWebImport()
    }
    val pageStateHolder = rememberSaveableStateHolder()
    var stack by rememberSaveable { mutableStateOf(listOf(ProfilePage.HOME.name)) }
    fun go(next: ProfilePage) { stack = pushProfilePage(stack, next) }
    fun back() { stack = popProfilePage(stack) }
    var editor by rememberSaveable { mutableStateOf<String?>(null) }
    var confirm by rememberSaveable { mutableStateOf<String?>(null) }
    // 「一键清除数据」：不可撤销，单独一个确认框，不和登录 / 退出那套混在一起
    var confirmWipe by remember { mutableStateOf(false) }
    val wipeScope = rememberCoroutineScope()
    val s = state.settings
    val student = state.schedule?.student
    val name = student?.name?.takeIf { it.isNotBlank() } ?: s.account.ifBlank { "当前用户" }
    val studentId = student?.studentId?.takeIf { it.isNotBlank() } ?: s.account
    val term = state.term ?: TermCalculator.autoTerm()
    val start = viewModel.termStartOf(s, term)
    val today = TermCalculator.today()
    val week = TermCalculator.weekOf(start, today)
    val weekText = when {
        today.isBefore(start) -> "尚未开学 · 共 ${s.termWeeks} 周"
        week > s.termWeeks -> "学期已结束 · 共 ${s.termWeeks} 周"
        else -> "当前第 $week 周 · 共 ${s.termWeeks} 周"
    }
    SettingsTheme {
        PageStack(stack, ::back) { key ->
        val page = ProfilePage.valueOf(key)
        pageStateHolder.SaveableStateProvider(page.name) {
        SettingsPage(page.title, if (page == ProfilePage.HOME) null else ::back) {
            when (page) {
                ProfilePage.HOME -> {
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(CardWhite)
                        .clickable { go(ProfilePage.ACCOUNT) }.padding(16.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        StudentAvatar(name)
                        Column(Modifier.weight(1f)) {
                            Text(name, color = InkDark, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            Text("学号 ${studentId.ifBlank { "暂无信息" }}", color = InkGray, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
                        }
                        Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = InkGray)
                    }
                    SettingsSection("课程与同步") {
                        SettingsItem("课程表设置", Icons.Outlined.CalendarMonth, "学期、上课时间、显示设置", divider = true) { go(ProfilePage.SCHEDULE) }
                        SettingsItem("同步与数据", Icons.Outlined.Sync, "教务同步、自动更新") { go(ProfilePage.SYNC) }
                    }
                    SettingsSection("校园服务") { SettingsItem("校园服务账户", Icons.Outlined.Shower, "教务 · 洗澡 · 洗衣") { go(ProfilePage.SERVICES) } }

                    SettingsSection("其他") {
                        SettingsItem("应用设置", Icons.Outlined.Settings, divider = true) { go(ProfilePage.APP) }
                        SettingsItem("关于", Icons.Outlined.Info) { go(ProfilePage.ABOUT) }
                    }
                }
                ProfilePage.ACCOUNT -> {
                    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        StudentAvatar(name, large = true)
                        Text(name, fontSize = 21.sp, fontWeight = FontWeight.Bold, color = InkDark)
                        Text("学号 ${studentId.ifBlank { "暂无信息" }}", color = InkGray, fontSize = 13.sp)
                    }
                    SettingsSection {
                        SettingsItem("个人信息", Icons.Outlined.Person, divider = true) { go(ProfilePage.PERSONAL_INFO) }
                    }
                    SettingsSection(danger = true) {
                        SettingsItem("退出当前用户", Icons.AutoMirrored.Outlined.Logout, danger = true,
                            enabled = !state.syncing && !state.backgroundSyncing) { confirm = "user" }
                    }
                    if (state.syncing || state.backgroundSyncing) SettingsHint("正在同步，完成后可退出当前用户")
                }
                ProfilePage.PERSONAL_INFO -> {
                    SettingsSection {
                        SettingsValue("姓名", student?.name.orEmpty()); SettingsValue("学号", studentId)
                        SettingsValue("专业", student?.major.orEmpty()); SettingsValue("年级", student?.grade.orEmpty())
                        SettingsValue("学院", student?.department.orEmpty()); SettingsValue("班级", student?.className.orEmpty())
                    }
                    SettingsHint(if (student == null) "暂无学生信息，完成教务同步后会自动显示" else "个人信息来自教务课表，本页仅展示当前学生身份")
                }
                ProfilePage.TEACHING_ACCOUNT -> TeachingAccountPage(state, viewModel) {
                    webImportLauncher.launch(Intent(context, com.fengkao.timetable.ui.login.ScheduleWebImportActivity::class.java))
                }
                ProfilePage.SCHEDULE -> {
                    SettingsSection {
                        SettingsItem("学期设置", Icons.Outlined.CalendarMonth, weekText, divider = true) { go(ProfilePage.TERM) }
                        SettingsItem("上课时间", Icons.Outlined.Schedule, divider = true) { go(ProfilePage.PERIODS) }
                        SettingsSwitchItem("显示周末", Icons.Outlined.DateRange, "在课程表中显示周六 / 周日", s.showWeekend, viewModel::setShowWeekend)
                    }
                    SettingsSection { SettingsItem("管理已添加课程", Icons.AutoMirrored.Outlined.List) { go(ProfilePage.COURSES) } }
                }
                ProfilePage.TERM -> {
                    SettingsSection {
                        SettingsValue("当前学期", term.label)
                        SettingsItem("第一周第一天", Icons.Outlined.Event, value = start.toString(), divider = true) { editor = "date" }
                        SettingsItem("学期周数", Icons.Outlined.DateRange, value = "${s.termWeeks} 周") { editor = "weeks" }
                    }
                    SettingsHint(weekText)
                }
                ProfilePage.PERIODS -> {
                    SettingsSection {
                        s.periodTimes().forEach { SettingsValue("第 ${it.period} 节", "${it.startText()} – ${it.endText()}") }
                        SettingsItem("编辑上课时间", Icons.Outlined.Edit) { editor = "periods" }
                    }
                }
                ProfilePage.COURSES -> CourseManagement(state, viewModel)
                ProfilePage.SYNC -> {
                    SyncSummary(state, viewModel::refresh)
                    SettingsSection {
                        SettingsSwitchItem("自动更新课程表", Icons.Outlined.Sync,
                            "每 ${SyncScheduler.PERIOD_MINUTES} 分钟后台自动同步；关闭后只手动同步", s.autoSync, viewModel::setAutoSync, divider = true)
                        SettingsItem("从教务网页导入课表", Icons.Outlined.Language,
                            "普洱学院网页登录 · 不保存密码", divider = true) {
                            webImportLauncher.launch(Intent(context, com.fengkao.timetable.ui.login.ScheduleWebImportActivity::class.java))
                        }
                        SettingsItem("课表同步设置", Icons.Outlined.School, divider = true) { go(ProfilePage.TEACHING_SYNC) }
                    }
                }
                ProfilePage.TEACHING_SYNC -> {
                    SettingsSection {
                        SettingsItem("教务系统地址", Icons.Outlined.Language, value = hostOf(s.baseUrl)) { editor = "url" }
                    }
                    SettingsHint("登录教务后自动同步课表；网页导入仅作为备用，不保存教务密码。")
                    SettingsHint("当前学校适配引擎固定连接普洱学院教务系统 jwxt.peu.edu.cn；地址设置保留原有保存行为，修改不会切换学校适配。")
                }
                ProfilePage.SERVICES -> {
                    SettingsSection {
                        AccountItem("教务系统账户", Icons.Outlined.School, maskAccount(s.account), state.loggedIn,
                            state.loginBusy || state.syncing || state.backgroundSyncing, { go(ProfilePage.TEACHING_ACCOUNT) }, divider = true)
                        AccountItem("洗澡账户", Icons.Outlined.Shower, maskAccount(shower.phone), shower.loggedIn, shower.busy, { go(ProfilePage.SHOWER) }, divider = true)
                        AccountItem("洗衣账户", Icons.Outlined.LocalLaundryService, maskAccount(wash.phone), wash.loggedIn, wash.busy, { go(ProfilePage.LAUNDRY) })
                    }
                    SettingsHint("分别管理教务、校园洗澡与洗衣账户")
                }
                ProfilePage.SHOWER -> ShowerAccountPage(shower, showerModel) { confirm = it }
                ProfilePage.LAUNDRY -> WashAccountPage(wash, washModel) { confirm = it }
                ProfilePage.APP -> {
                    SettingsSection {
                        SettingsItem("外观", Icons.Outlined.DarkMode, value = ThemeMode.of(s.themeMode).label,
                            divider = true) { editor = "theme" }
                        SettingsSwitchItem(
                            "匿名使用统计", Icons.Outlined.Insights,
                            "只统计有多少人在用、哪些版本在用；关闭后不再上报", s.analyticsEnabled,
                            viewModel::setAnalyticsEnabled, divider = true,
                        )
                        SettingsItem("欢迎与初次设置", Icons.Outlined.WavingHand,
                            "账户连接、课表偏好", divider = true, onClick = viewModel::reopenWelcome)
                        SettingsItem("高级设置", Icons.Outlined.Settings) { go(ProfilePage.ADVANCED) }
                    }
                }
                ProfilePage.ADVANCED -> {
                    SettingsSection {
                        SettingsItem("教务连接设置", Icons.Outlined.Language, "地址与数据来源", divider = true) { go(ProfilePage.TEACHING_SYNC) }
                        SettingsSwitchItem("预测性返回手势", Icons.Outlined.Swipe, "返回时随手势预览上一页，可取消返回", s.predictiveBack, viewModel::setPredictiveBack)
                    }
                    SettingsHint("连接设置与同步与数据使用同一份配置")
                    SettingsSection {
                        SettingsItem(
                            "清除所有数据",
                            Icons.Outlined.DeleteForever,
                            "退出全部账户，删除本机课表、成绩、笔记与设置",
                            onClick = { confirmWipe = true },
                        )
                    }
                    SettingsHint("清除后不可恢复，账号需要重新登录，隐私同意状态也会重置。")
                }
                ProfilePage.ABOUT -> AboutPage(
                    openLicenses = { go(ProfilePage.LICENSES) },
                    openDisclaimer = { go(ProfilePage.DISCLAIMER) },
                    state = state,
                    onCheckUpdate = { viewModel.checkUpdate(manual = true) },
                    onOpenUpdate = { com.fengkao.timetable.ui.update.openUpdatePage(context, it) },
                )
                ProfilePage.LICENSES -> LicensesPage(infoModel)
                ProfilePage.DISCLAIMER -> com.fengkao.timetable.ui.privacy.DisclaimerPage()
            }
        }
        }
        }
        ProfileEditors(editor, s, start, viewModel) { editor = null }
        if (confirmWipe) {
            AlertDialog(
                onDismissRequest = { confirmWipe = false },
                title = { Text("清除所有数据？") },
                text = {
                    Text(
                        "将删除本机保存的全部内容：教务、洗澡、洗衣的登录凭据，课表缓存、成绩快照、" +
                            "课程笔记与配图，以及所有设置项。\n\n" +
                            "此操作不可撤销，清除后需要重新登录。"
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        confirmWipe = false
                        wipeScope.launch {
                            runCatching { viewModel.wipeAllData() }
                            // ViewModel 手里还攥着清除前的状态，不重启界面会继续显示旧数据
                            val intent = context.packageManager.getLaunchIntentForPackage(context.packageName)
                            intent?.addFlags(
                                android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP or
                                    android.content.Intent.FLAG_ACTIVITY_NEW_TASK
                            )
                            context.startActivity(intent)
                            (context as? android.app.Activity)?.finishAffinity()
                            android.os.Process.killProcess(android.os.Process.myPid())
                        }
                    }) { Text("立即清除", color = DangerFg) }
                },
                dismissButton = { TextButton(onClick = { confirmWipe = false }) { Text("取消") } },
                containerColor = CardWhite,
            )
        }
        confirm?.let { action ->
            val user = action == "user"
            val showerAction = action.startsWith("shower")
            val relogin = action.endsWith("login")
            val service = if (showerAction) "洗澡" else "洗衣"
            val busy = if (user) state.syncing || state.backgroundSyncing
                else if (showerAction) shower.busy else wash.busy
            AlertDialog(onDismissRequest = { confirm = null }, title = { Text(if (user) "确认退出当前用户？" else if (relogin) "重新登录${service}账户？" else "退出${service}账户？") },
                text = { Text(if (user) "将清除本机保存的教务账号密码与课表缓存，之后需要重新登录。洗澡与洗衣账户不受影响。"
                    else "仅移除${service}服务的登录凭据，保留同一账户的常用设备，其他账户不受影响。") },
                confirmButton = { TextButton(enabled = !busy, onClick = {
                    confirm = null
                    if (user) viewModel.logout() else if (showerAction) showerModel.logout() else washModel.logout()
                }) { Text(if (relogin) "重新登录" else "退出", color = DangerFg) } },
                dismissButton = { TextButton(onClick = { confirm = null }) { Text("取消") } }, containerColor = CardWhite)
        }
    }
}

private fun hostOf(url: String) = runCatching { java.net.URI(url).host ?: url }.getOrDefault(url)
