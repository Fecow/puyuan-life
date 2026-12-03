package com.fengkao.timetable.data.schedule

import java.time.LocalDate

/** 学院。`id` 就是接口里的 `jg_id`，格式不统一：茶叶咖啡学院是 UUID，其余是两位数字。 */
data class College(val id: String, val name: String)

/**
 * 专业。
 *
 * 教务返回两个不同的字段，**不能混用**（2026-12-03 抓包核对）：
 * - `id` ← `zyh_id`，接口真正认的主键。老专业是四位数字（`3201`），
 *   新专业 / 特色专业 / 专升本专业是 32 位 UUID（咖啡 `3756D4CA167E4500E06317FC0EAC46BC`）。
 * - `code` ← `zyh`，四位短码，也是班号前四位。
 *
 * 课表查询要 `zyh_id`；班号只能推出 `zyh`。两者在 UUID 专业上完全不相等，
 * 拿班号前四位当 `zyh_id` 发过去，服务端查不到就返回空 `kbList`，界面表现为「查不到课表」。
 */
data class MajorOption(val id: String, val name: String, val code: String = "")

/** 班级。`id` 是 `bh_id`（八位数字，前四位专业、中间两位年级、末两位班序）。 */
data class ClassOption(val id: String, val name: String)

/**
 * 级联第一级的数据。
 *
 * 学院下拉是教务页面服务端渲染出来的 `<option>`，**没有对应接口**，
 * 所以这份列表是从页面源码里抄下来的（2026-12-02）。学校新增学院时要手动补一行。
 */
object ClassDirectory {
    val colleges: List<College> = listOf(
        College("F4FA4F3B36F92CA9E055000000000001", "茶叶咖啡学院"),
        College("17", "教师教育学院"),
        College("31", "经济管理学院"),
        College("06", "理工学院"),
        College("11", "马克思主义学院"),
        College("01", "人文学院"),
        College("05", "生物与化学学院"),
        College("03", "数学与统计学院"),
        College("07", "体育学院"),
        College("04", "外国语学院"),
        College("08", "艺术学院"),
        College("02", "政法学院"),
    )

    /** 年级候选：往前推四届到今年，够覆盖在校本科生。 */
    fun grades(today: LocalDate = LocalDate.now()): List<Int> =
        ((today.year - 4)..today.year).toList().reversed()

    /** 默认年级：今年往前一年。抓包那次教务页默认落在 2025（2026 年）。 */
    fun defaultGrade(today: LocalDate = LocalDate.now()): Int = today.year - 1
}
