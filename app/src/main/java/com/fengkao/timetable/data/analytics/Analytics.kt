package com.fengkao.timetable.data.analytics

import android.content.Context
import com.fengkao.timetable.BuildConfig
import com.umeng.commonsdk.UMConfigure

/**
 * 友盟统计的唯一切口。
 *
 * 合规边界（工信部 + 友盟要求）：
 * - [preInit] 可以在 `Application.onCreate` 里调，它**不采集任何设备信息**，也不上报；
 * - [start] 才是真正初始化、开始采集与上报，**必须等用户同意隐私政策之后**才能调。
 *
 * AppKey 为空时这里全部 no-op，包能正常构建、正常运行，只是没有统计。
 * 这样在拿到 AppKey 之前也不用改代码。
 */
object Analytics {

    private const val CHANNEL = "puyuan"

    val enabled: Boolean get() = BuildConfig.UMENG_APPKEY.isNotBlank()

    /** Application.onCreate 调，仅预初始化，不落盘、不上报 */
    fun preInit(context: Context) {
        if (!enabled) return
        runCatching {
            UMConfigure.setLogEnabled(BuildConfig.DEBUG)
            UMConfigure.preInit(context.applicationContext, BuildConfig.UMENG_APPKEY, CHANNEL)
        }
    }

    /** 用户同意隐私政策后才调；重复调用是安全的（SDK 内部幂等） */
    fun start(context: Context) {
        if (!enabled) return
        runCatching {
            UMConfigure.init(
                context.applicationContext,
                BuildConfig.UMENG_APPKEY,
                CHANNEL,
                UMConfigure.DEVICE_TYPE_PHONE,
                "",
            )
        }
    }
}
