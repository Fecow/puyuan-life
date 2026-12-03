package com.fengkao.timetable.data.grades

/** 教务工具箱使用的轻量数据模型，字段名称尽量保持与正方接口一致。 */
data class ExamRecord(
    val title: String,
    val time: String,
    val place: String,
    val teacher: String,
    val examName: String,
    val credit: String,
)

data class SelectedCourse(
    val courseId: String,
    val classId: String,
    val doId: String,
    val title: String,
    val teacher: String,
    val credit: String,
    val category: String,
    val place: String,
    val time: String,
)

/**
 * 学籍信息（xsxxxggl/xsxxwh_cxCkDgxsxx.html）。
 * 本校考试为现场排座，接口不返回座位号，因此 ExamRecord 也没有 seat 字段。
 */
data class StudentProfile(
    val name: String = "",
    val studentId: String = "",
    val className: String = "",
    val major: String = "",
    val college: String = "",
    val status: String = "",
    val registerState: String = "",
    val birthday: String = "",
    val nation: String = "",
    val idCard: String = "",
    val phone: String = "",
    val enrollDate: String = "",
    val examNo: String = "",
    val examTicket: String = "",
    val political: String = "",
    val education: String = "",
    val hometown: String = "",
)

/** 空闲教室（cdjy/cdjy_cxKxcdlb.html）。zcd / jcd 都是二进制位掩码。 */
data class Classroom(
    val name: String = "",
    val code: String = "",
    val building: String = "",
    val category: String = "",
    val seats: String = "",
    val campus: String = "",
)

/**
 * 空闲教室查询结果。
 *
 * `total` 是教务返回的总条数，`rooms` 是本次取回的那一页。
 * 之前界面用 `rooms.size` 当总数显示，而请求里写死 showCount=300，
 * 结果只要真实数量超过 300，标题就永远是「300 间」——分页上限被当成了总数。
 */
data class ClassroomPage(
    val rooms: List<Classroom> = emptyList(),
    val total: Int = 0,
) {
    val hasMore: Boolean get() = total > rooms.size
}

/**
 * 一门课的成绩构成分项。
 *
 * 抓包实测（2026-11-29）：`cjcx/cjcx_cxXsXmcjList.html?gnmkdm=N305007`，
 * 每项对应 `xmblmc`（考核环节名称，带权重，如「过程性考核(40%)」）与 `xmcj`（该项成绩）。
 * 同一门课的分项个数不固定：有的课只有「期末考核(100%)」，有的是平时 + 期末 + 总评。
 */
data class CourseGradeItem(
    val label: String = "",
    val score: String = "",
)
