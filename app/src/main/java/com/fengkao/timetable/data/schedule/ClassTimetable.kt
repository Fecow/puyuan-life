package com.fengkao.timetable.data.schedule

import com.fengkao.timetable.data.model.CourseBlock

/** 一次班级课表查询的结果。 */
data class ClassTimetable(
    val classId: String,
    val className: String,
    /** 方案序号，对应接口的 `tjkbzxsdm`；一个班可能有课表1、课表2、课表3。 */
    val scheme: Int,
    val courses: List<CourseBlock>,
    val fetchedAt: Long = System.currentTimeMillis(),
) {
    val schemeName: String get() = "课表$scheme"

    /** 第 [week] 周要上的课。 */
    fun coursesOfWeek(week: Int): List<CourseBlock> = courses.filter { it.coversWeek(week) }

    /** 最晚上课的周次；没有课时为 0。 */
    val maxWeek: Int get() = courses.maxOfOrNull { block -> block.weeks.maxOrNull() ?: 0 } ?: 0
}

/**
 * 班级号的构成：`32012501` = 专业短码 `3201` + 年级 `25` + 班序 `01`。
 *
 * 年级能直接从班号推出来（`njdm_id`），但专业不行：班号前四位是 `zyh`（短码），
 * 接口要的是 `zyh_id`（主键）。**这两者只对老专业相等**——咖啡科学与工程这种新专业，
 * `zyh = 3210` 而 `zyh_id = 3756D4CA167E4500E06317FC0EAC46BC`。更要命的是
 * 「25级茶学陆羽班」班号 `32022503` 前缀是 3202，实际专业是 3208（茶学卓越培养）。
 *
 * 所以专业号只能从级联里拿，班号只作候选之一。见 [ClassCode.zyhCandidates]。
 */
object ClassCode {
    private val EIGHT_DIGITS = Regex("\\d{8}")

    /** 从任意输入里抠出 8 位班号，抠不出返回 null。 */
    fun parse(input: String): String? = EIGHT_DIGITS.find(input.trim())?.value

    /** 专业短码（`zyh`），班号前 4 位。**不是** `zyh_id`，见类注释。 */
    fun major(classId: String): String = classId.take(4)

    /** 年级，班号第 5-6 位补上「20」。 */
    fun grade(classId: String): String = "20" + classId.substring(4, 6)

    /**
     * 查询用的 `zyh_id` 候选，按可信度排序、去重。
     *
     * 服务端就是拿 `bh_id + zyh_id` 去匹配的，`zyh_id` 不对会静默返回空 `kbList`
     * （不报错、不抛异常），所以只能逐个试，拿到非空课表为止。
     *
     * @param cascadeMajorId 级联里选中专业的 `zyh_id`，最可靠
     * @param resolvedZyhId  按班号短码从专业表里反查到的 `zyh_id`
     */
    fun zyhCandidates(
        classId: String,
        cascadeMajorId: String = "",
        resolvedZyhId: String = "",
    ): List<String> {
        val prefix = if (EIGHT_DIGITS.matches(classId)) major(classId) else ""
        return buildList {
            if (cascadeMajorId.isNotBlank()) add(cascadeMajorId)
            if (prefix.isNotBlank()) add(prefix)
            if (resolvedZyhId.isNotBlank()) add(resolvedZyhId)
        }.distinct()
    }
}
