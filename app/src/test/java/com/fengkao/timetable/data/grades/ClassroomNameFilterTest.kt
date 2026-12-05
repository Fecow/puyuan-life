package com.fengkao.timetable.data.grades

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 空闲教室按场地名兜底过滤（`cdmc` 服务端语义未定，筛成空时走这条路）。
 */
class ClassroomNameFilterTest {

    private val rooms = listOf(
        Classroom(name = "敏学楼215", building = "敏学楼", category = "普通教室", seats = "60"),
        Classroom(name = "敏学楼308", building = "敏学楼", category = "普通教室", seats = "48"),
        Classroom(name = "明德楼208", building = "明德楼", category = "多媒体教室", seats = "80"),
        Classroom(name = "创业基地502", building = "普洱市创业公共实训基地", category = "实训室", seats = "40"),
        Classroom(name = "机房A201", building = "敏学楼", category = "机房", seats = "120"),
    )

    @Test
    fun emptyKeywordKeepsEverything() {
        assertEquals(rooms, matchRoomsByName(rooms, ""))
        assertEquals(rooms, matchRoomsByName(rooms, "   "))
    }

    @Test
    fun matchesRoomNameFragment() {
        val hit = matchRoomsByName(rooms, "敏学楼215")
        assertEquals(listOf("敏学楼215"), hit.map { it.name })
    }

    @Test
    fun matchesBuildingName() {
        // 只输楼名时应把该楼所有教室都带出来
        val hit = matchRoomsByName(rooms, "敏学楼")
        assertEquals(setOf("敏学楼215", "敏学楼308", "机房A201"), hit.map { it.name }.toSet())
    }

    @Test
    fun matchesRoomNumberOnly() {
        val hit = matchRoomsByName(rooms, "308")
        assertEquals(listOf("敏学楼308"), hit.map { it.name })
    }

    @Test
    fun matchesCategoryBuildingWithoutSpaces() {
        // 场地名里没有「创业」二字，是楼栋名命中的
        val hit = matchRoomsByName(rooms, "创业")
        assertEquals(listOf("创业基地502"), hit.map { it.name })
    }

    @Test
    fun isCaseInsensitive() {
        assertTrue(matchRoomsByName(rooms, "a201").any { it.name == "机房A201" })
    }

    @Test
    fun noMatchReturnsEmpty() {
        assertTrue(matchRoomsByName(rooms, "不存在的楼").isEmpty())
    }
}
