package com.fengkao.timetable.data.ujing

import com.fengkao.timetable.ui.wash.WashUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 加购（洗衣液 / 除菌液）的纯逻辑。
 *
 * 字段与金额规则来自 2026-12-05 实测：
 * - 加购项只在 `program/info` 的机型里（`additionDevices.washingPartnerFeature`）
 * - 选项 `price` 单位是分（99 = 0.99 元）
 * - 加购金额不进 `payPrice`，单独记在 `wp_order.totalPrice`（分）
 */
class UjingLiquidTest {

    private val detergent = UjingFeature(
        key = "wp_detergentGearId",
        name = "洗衣液",
        status = 1,
        options = listOf(
            UjingFeatureOption(id = 1, name = "标准量", price = 99.0, isDefaultChoose = 1),
            UjingFeatureOption(id = 3, name = "大量", price = 159.0, isDefaultChoose = 0),
        ),
    )

    private val disinfectant = UjingFeature(
        key = "wp_disinfectantGearId",
        name = "除菌液",
        status = 1,
        options = listOf(
            UjingFeatureOption(id = 4, name = "标准量", price = 99.0, isDefaultChoose = 1),
            UjingFeatureOption(id = 6, name = "大量", price = 159.0, isDefaultChoose = 0),
        ),
    )

    private fun model(
        workModelId: Int,
        features: List<UjingFeature>?,
    ) = UjingProgramModel(
        workModelId = workModelId,
        additionDevices = features?.let { UjingAdditionDevices(it) },
    )

    private fun state(
        selected: Int = 1,
        liquids: Map<String, Int> = emptyMap(),
        models: List<UjingProgramModel> = listOf(model(1, listOf(detergent, disinfectant))),
    ) = WashUiState(
        models = listOf(UjingWashModel(id = 1, workModel = "普通洗", basePrice = 5.0)),
        selectedModelId = selected,
        programModels = models,
        selectedLiquids = liquids,
    )

    @Test
    fun `停用状态 3 和 4 视为不可选，1 视为可用`() {
        assertTrue(detergent.enabled)
        assertFalse(detergent.copy(status = 3).enabled)
        assertFalse(detergent.copy(status = 4).enabled)
    }

    @Test
    fun `选项价格是分，转成元要除 100`() {
        assertEquals(0.99, detergent.options!![0].priceYuan, 1e-9)
        assertEquals(1.59, detergent.options!![1].priceYuan, 1e-9)
    }

    @Test
    fun `未选任何加购时总价等于洗涤价`() {
        val s = state()
        assertEquals(0.0, s.liquidPrice, 1e-9)
        assertEquals(5.0, s.totalPrice, 1e-9)
    }

    @Test
    fun `选了洗衣液和除菌液各一份，加购 1_98 元`() {
        val s = state(liquids = mapOf("wp_detergentGearId" to 1, "wp_disinfectantGearId" to 4))
        assertEquals(1.98, s.liquidPrice, 1e-9)
        assertEquals(6.98, s.totalPrice, 1e-9)
    }

    @Test
    fun `洗衣液大量 1_59 加除菌液标准量 0_99`() {
        val s = state(liquids = mapOf("wp_detergentGearId" to 3, "wp_disinfectantGearId" to 4))
        assertEquals(2.58, s.liquidPrice, 1e-9)
    }

    @Test
    fun `勾了不属于当前机型的加购项不算钱`() {
        // 单脱水没有加购项，残留的勾选不能计费
        val s = WashUiState(
            models = listOf(
                UjingWashModel(id = 1, workModel = "普通洗", basePrice = 5.0),
                UjingWashModel(id = 4, workModel = "单脱水", basePrice = 0.1),
            ),
            selectedModelId = 4,
            programModels = listOf(
                model(1, listOf(detergent, disinfectant)),
                model(4, null),
            ),
            selectedLiquids = mapOf("wp_detergentGearId" to 1),
        )
        assertTrue(s.liquidFeatures.isEmpty())
        assertEquals(0.0, s.liquidPrice, 1e-9)
        assertEquals(0.1, s.totalPrice, 1e-9)
    }

    @Test
    fun `停用的加购项不出现在可选列表`() {
        val s = state(models = listOf(model(1, listOf(detergent.copy(status = 3), disinfectant))))
        assertEquals(1, s.liquidFeatures.size)
        assertEquals("wp_disinfectantGearId", s.liquidFeatures.first().key)
    }

    @Test
    fun `没有选项的加购项也不出现在列表`() {
        val s = state(models = listOf(model(1, listOf(detergent.copy(options = emptyList())))))
        assertTrue(s.liquidFeatures.isEmpty())
    }

    @Test
    fun `订单总价等于 payPrice 加 wp_order 的加购金额`() {
        val order = UjingOrderDetail(
            payPrice = 5.0,
            wpOrder = UjingWpOrder(totalPrice = 198.0),
        )
        assertEquals(1.98, order.liquidYuan, 1e-9)
        assertEquals(6.98, order.totalYuan, 1e-9)
    }

    @Test
    fun `没有 wp_order 时总价就是 payPrice`() {
        val order = UjingOrderDetail(payPrice = 5.0)
        assertEquals(0.0, order.liquidYuan, 1e-9)
        assertEquals(5.0, order.totalYuan, 1e-9)
    }

    @Test
    fun `只取被选中且已生效的加购子项`() {
        val wp = UjingWpOrder(
            totalPrice = 198.0,
            programs = listOf(
                UjingWpProgram(name = "洗衣过程-洗衣液", price = 99.0, isSelected = true, type = 1),
                UjingWpProgram(name = "洗衣过程-除菌液", price = 99.0, isSelected = false, type = 2),
            ),
        )
        assertEquals(listOf("洗衣过程-洗衣液"), wp.selectedPrograms.map { it.name })
    }
}
