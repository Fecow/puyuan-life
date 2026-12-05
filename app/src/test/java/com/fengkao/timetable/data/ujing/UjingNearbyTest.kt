package com.fengkao.timetable.data.ujing

import com.fengkao.timetable.ui.wash.WashUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 「附近洗衣房」的映射规则。
 *
 * 真实响应取自 2026-12-05 普院（92 家门店，storeInfo 形如
 * `[{"access":1,"category":1,"name":"洗","num":2},{"access":1,"category":3,"name":"鞋","num":1}]`）。
 */
class UjingNearbyTest {

    private fun store(
        name: String,
        distance: Double,
        washers: Pair<Int, Int>?,     // access to num
        shoes: Pair<Int, Int>? = null,
    ) = UjingNearbyStore(
        id = name,
        name = name,
        distance = distance,
        storeInfo = buildList {
            washers?.let { (access, num) -> add(UjingStoreCategory(1, "洗", num, access)) }
            shoes?.let { (access, num) -> add(UjingStoreCategory(3, "鞋", num, access)) }
        },
    )

    @Test
    fun `只统计洗衣机，洗鞋机不计入空闲与总数`() {
        val list = listOf(store("恒园A栋-1楼", 0.12, washers = 1 to 2, shoes = 1 to 1))
            .toNearbyLaundries()
        assertEquals(1, list.size)
        assertEquals(1, list[0].free)
        assertEquals(2, list[0].total)
    }

    @Test
    fun `没有洗衣机的门店不进入列表`() {
        val list = listOf(
            store("只有烘干机", 0.1, washers = null),
            store("静园-5楼", 0.1, washers = 2 to 2),
        ).toNearbyLaundries()
        assertEquals(listOf("静园-5楼"), list.map { it.name })
    }

    @Test
    fun `洗衣机总台数为 0 的门店也过滤掉`() {
        val list = listOf(store("空壳店", 0.1, washers = 0 to 0)).toNearbyLaundries()
        assertTrue(list.isEmpty())
    }

    @Test
    fun `按距离从近到远排序，同距离按名称`() {
        val list = listOf(
            store("丙", 0.12, 1 to 2),
            store("甲", 0.10, 1 to 2),
            store("乙", 0.10, 0 to 2),
        ).toNearbyLaundries()
        assertEquals(listOf("乙", "甲", "丙"), list.map { it.name })
    }

    @Test
    fun `空闲为 0 判定为满了`() {
        val full = listOf(store("秀园B栋-4楼", 0.12, 0 to 2)).toNearbyLaundries().first()
        assertTrue(full.full)

        val free = listOf(store("秀园B栋-5楼", 0.12, 1 to 2)).toNearbyLaundries().first()
        assertFalse(free.full)
    }

    @Test
    fun `距离文案：百米内、米、公里`() {
        fun textOf(km: Double) =
            listOf(store("x", km, 1 to 1)).toNearbyLaundries().first().distanceText
        assertEquals("100m 内", textOf(0.08))
        assertEquals("120m", textOf(0.12))
        assertEquals("1.5km", textOf(1.5))
    }

    @Test
    fun `名称缺失时兜底为洗衣房`() {
        val s = UjingNearbyStore(
            id = "x", name = "", distance = 0.1,
            storeInfo = listOf(UjingStoreCategory(1, "洗", 1, 1)),
        )
        assertEquals("洗衣房", listOf(s).toNearbyLaundries().first().name)
    }

    @Test
    fun `门店级汇总：多家空闲与总数相加`() {
        val list = listOf(
            store("a", 0.1, 2 to 2),
            store("b", 0.11, 1 to 2),
            store("c", 0.12, 0 to 3),
        ).toNearbyLaundries()
        assertEquals(3, list.sumOf { it.free })
        assertEquals(7, list.sumOf { it.total })
    }

    @Test
    fun `园区从门店名推出来：园区 + 可选栋号 + 楼层`() {
        assertEquals("静园", parkOf("静园-5楼"))
        assertEquals("清园", parkOf("清园A栋-5楼"))
        assertEquals("梓园", parkOf("梓园B栋-2栋"))
        assertEquals("新宿舍", parkOf("新宿舍-2楼"))
        assertEquals("融园", parkOf("融园-1楼"))
        assertEquals("其他", parkOf(""))
    }

    @Test
    fun `按园区筛选后只统计该园区的台数`() {
        val all = listOf(
            store("恒园A栋-1楼", 0.12, 1 to 2),
            store("恒园A栋-4楼", 0.11, 0 to 2),
            store("静园-5楼", 0.1, 2 to 2),
        ).toNearbyLaundries()

        val heng = WashUiState(nearby = all, nearbyPark = "恒园")
        assertEquals(listOf("恒园A栋-4楼", "恒园A栋-1楼"), heng.nearbyShown.map { it.name })
        assertEquals(1, heng.nearbyFreeTotal)
        assertEquals(4, heng.nearbyWasherTotal)

        val allParks = WashUiState(nearby = all)
        assertEquals(3, allParks.nearbyShown.size)
        assertEquals(3, allParks.nearbyFreeTotal)
        assertEquals(6, allParks.nearbyWasherTotal)
    }

    @Test
    fun `园区列表去重并排序`() {
        val all = listOf(
            store("静园-5楼", 0.1, 1 to 2),
            store("静园-3楼", 0.1, 1 to 2),
            store("恒园A栋-1楼", 0.12, 1 to 2),
        ).toNearbyLaundries()
        assertEquals(listOf("恒园", "静园"), WashUiState(nearby = all).nearbyParks)
    }
}
