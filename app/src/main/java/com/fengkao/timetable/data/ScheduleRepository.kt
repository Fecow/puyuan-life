package com.fengkao.timetable.data

import android.content.Context
import com.fengkao.timetable.data.local.ScheduleCache
import com.fengkao.timetable.data.local.SettingsStore
import com.fengkao.timetable.data.model.CachedSchedule

/**
 * 兼容层：旧版通过 Chaquopy 调 Python 教务 SDK 的直连同步已移除。
 *
 * 当前课表来源是原生教务同步（金智 CAS）或 WebView 网页导入。
 * 类保留是为了不破坏旧版数据/后台任务的二进制结构。
 */
class ScheduleRepository(
    @Suppress("UNUSED_PARAMETER") context: Context,
    @Suppress("UNUSED_PARAMETER") settings: SettingsStore,
    @Suppress("UNUSED_PARAMETER") cache: ScheduleCache,
) {
    sealed interface SyncOutcome {
        data class Success(val schedule: CachedSchedule) : SyncOutcome
        data class Failure(val message: String) : SyncOutcome
    }

    suspend fun sync(
        requested: TermSpec? = null,
        onLog: (String) -> Unit = {},
    ): SyncOutcome {
        onLog("旧版教务直连同步已停用")
        return SyncOutcome.Failure("请登录教务账号后同步课表")
    }
}
