package com.fengkao.timetable.ui.service

import androidx.compose.ui.graphics.Color
import com.fengkao.timetable.ui.theme.IsDark

/**
 * 校园服务的局部识别色；外框仍使用品牌色。
 *
 * 来源合并：
 * - Shower 取自 youwu 的「暖陶色」方案
 * - Laundry 取自 nishi 的洗衣蓝
 * - 按压态（actionPressed）沿用 nishi 的「同色加深约两成」规则，
 *   Shower 在原方案里没有按压色，这里按同一规则补算。
 */
enum class ServiceKind {
    Shower, Laundry;

    /** 主色：按钮底色、进度条、选中图标。 */
    val action: Color get() = when (this) {
        Shower -> Color(0xFF9B4D2F)
        Laundry -> Color(0xFF2F6F9F)
    }

    /** 按压态：主色加深约两成。灰色在本界面表示「不可用」，不用于按压反馈。 */
    val actionPressed: Color get() = when (this) {
        Shower -> Color(0xFF7A3A22)
        Laundry -> Color(0xFF26597F)
    }

    /** 文字/图标用色：浅色模式同主色，深色模式提亮保证对比度。 */
    val ink: Color get() = if (!IsDark) action else when (this) {
        Shower -> Color(0xFFF2B69B)
        Laundry -> Color(0xFF9CC9EA)
    }

    /** 浅底：图标底衬、选中行背景。 */
    val soft: Color get() = when (this) {
        Shower -> if (IsDark) Color(0xFF38261F) else Color(0xFFF7ECE6)
        Laundry -> if (IsDark) Color(0xFF1D2D3A) else Color(0xFFEAF3FA)
    }

    /** 设备通称。 */
    val deviceLabel: String get() = when (this) {
        Shower -> "浴室热水器"
        Laundry -> "自助洗衣机"
    }

    /** 未绑定设备时的占位文案。 */
    val emptyHint: String get() = when (this) {
        Shower -> "还未绑定热水器"
        Laundry -> "扫码选择洗衣机"
    }
}
