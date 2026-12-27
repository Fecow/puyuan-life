package com.fengkao.timetable.demo

import com.fengkao.timetable.data.model.CourseBlock
import com.fengkao.timetable.data.model.CourseNote
import com.fengkao.timetable.data.model.NoteKind
import java.time.LocalDate
import java.util.UUID

/**
 * 演示用虚构数据。
 *
 * 只存在于 .demo 变体：课程名、教师、教室都是编的，但结构照真实教学安排来
 * （同一门课一周两次、实验课连堂 3 节、上午满下午空），否则截图一眼假。
 */
object DemoFixtures {

    private fun course(
        name: String,
        place: String,
        teacher: String,
        day: Int,
        first: Int,
        last: Int,
        weeks: List<Int> = (1..16).toList(),
        weeksText: String = "1-16周",
    ) = CourseBlock(
        name = name,
        place = place,
        teacher = teacher,
        campus = "普洱学院 · 东校区",
        dayOfWeek = day,
        startPeriod = first,
        endPeriod = last,
        weeks = weeks,
        weeksText = weeksText,
        className = "24计算机科学与技术1班",
    )

    /** 计算机科学与技术 大二上：10 门课、19 个课时段，周二/周四各有一次三节连堂实验。 */
    val courses: List<CourseBlock> = listOf(
        course("高等数学（上）", "明理楼 A-201", "陈立群", 1, 1, 2),
        course("大学英语（三）", "明理楼 B-305", "黄晓梅", 1, 3, 4),
        course("数据结构", "明科楼 713（软件室2）", "韦国强", 1, 6, 7),
        course("大学体育（三）", "北校区田径场", "李振华", 1, 8, 9),
        course("线性代数", "明理楼 A-203", "陈立群", 2, 1, 2),
        course("程序设计基础实验", "明科楼 713（软件室2）", "韦国强", 2, 3, 5),
        course("思想道德与法治", "明理楼 C-101", "罗永红", 2, 6, 7),
        course("数据结构", "明科楼 512（计算机室1）", "韦国强", 3, 1, 2),
        course("离散数学", "明理楼 A-305", "覃海燕", 3, 3, 4),
        course("大学物理（下）", "明理楼 B-207", "蒙志远", 3, 6, 7),
        course("数据结构实验", "明科楼 512（计算机室1）", "韦国强", 4, 3, 5),
        course("形势与政策", "明理楼 C-102", "罗永红", 4, 6, 7),
        course("中国传统文化", "图书馆 报告厅", "梁文静", 4, 8, 9, (2..8).toList(), "2-8周"),
        course("大学物理（下）", "明理楼 B-207", "蒙志远", 5, 1, 2),
        course("线性代数", "明理楼 A-203", "陈立群", 5, 3, 4),
        course("大学英语（三）", "明理楼 B-305", "黄晓梅", 5, 6, 7),
        course("创新创业基础", "明理楼 C-201", "杨海波", 5, 10, 11, (3..12).toList(), "3-12周"),
    )

    /** 课程笔记：三种类型各一条，其中一条带明天 8:00 的提醒。 */
    fun notes(today: LocalDate, now: Long): List<CourseNote> {
        val remindAt = today.plusDays(1).atTime(8, 0)
            .atZone(java.time.ZoneId.of("Asia/Shanghai")).toInstant().toEpochMilli()
        return listOf(
            CourseNote(
                id = UUID.randomUUID().toString(), course = "数据结构", kind = NoteKind.HOMEWORK,
                content = "第4章习题 4-1 ~ 4-10，重点：二叉树遍历的非递归写法\n" +
                    "10月27日 23:55 前交给课代表",
                remindAt = remindAt, remindText = "明天 8:00",
                createdAt = now - 2 * 86_400_000L, updatedAt = now - 3_600_000L,
            ),
            CourseNote(
                id = UUID.randomUUID().toString(), course = "数据结构", kind = NoteKind.NOTE,
                content = "AVL 树四种旋转：LL（右旋）、RR（左旋）、LR（先左后右）、RL（先右后左）。\n" +
                    "判断口诀：从失衡点往插入点走两步，方向一致就是单旋，不一致就是双旋。",
                createdAt = now - 4 * 86_400_000L, updatedAt = now - 4 * 86_400_000L,
            ),
            CourseNote(
                id = UUID.randomUUID().toString(), course = "数据结构", kind = NoteKind.POINT,
                content = "考点：\n1. 二叉树前中后序遍历与层序遍历\n2. 哈夫曼树的构造与编码长度计算\n" +
                    "3. B 树与 B+ 树的区别（大题常考）",
                createdAt = now - 86_400_000L, updatedAt = now - 86_400_000L,
            ),
            CourseNote(
                id = UUID.randomUUID().toString(), course = "大学物理（下）", kind = NoteKind.POINT,
                content = "期中测验范围：第 9-12 章（静电场、稳恒磁场、电磁感应、麦克斯韦方程组）\n" +
                    "11月5日 19:00 明理楼 B-207，闭卷，可带计算器",
                remindAt = today.plusDays(1).atTime(19, 30)
                    .atZone(java.time.ZoneId.of("Asia/Shanghai")).toInstant().toEpochMilli(),
                remindText = "明天 19:30",
                createdAt = now - 86_400_000L, updatedAt = now - 86_400_000L,
            ),
        )
    }
}
