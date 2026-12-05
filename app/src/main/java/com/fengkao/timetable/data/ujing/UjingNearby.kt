package com.fengkao.timetable.data.ujing

import kotlin.math.roundToInt

/**
 * 「附近洗衣房」用的数据。
 *
 * 来源 `GET api/v1/stores/near?lat=&lont=&page=1&size=100&scope=2000&mode=BA`。
 * 该接口返回门店级的**汇总空闲数**（不是单台机器状态），普院实测 92 家洗衣房，
 * 每家的 `storeInfo` 里按类目给 `num`（总台数）/ `access`（可下单台数）。
 */
data class UjingStoreListData(
    val storeList: List<UjingNearbyStore>? = null,
)

/** 一家门店。`distance` 单位公里，服务端只给到小数点后两位。 */
data class UjingNearbyStore(
    val id: String = "",
    val name: String = "",
    val distance: Double = 0.0,
    val serviceSubjectId: Int = 0,
    val storeInfo: List<UjingStoreCategory>? = null,
)

/** storeInfo 里的一类设备：category 1=洗衣机 2=烘干机 3=洗鞋机。 */
data class UjingStoreCategory(
    val category: Int = 0,
    val name: String = "",
    val num: Int = 0,
    val access: Int = 0,
)

/** 列表里展示的一条洗衣房。 */
data class NearbyLaundry(
    val storeId: String,
    val name: String,
    /** 所属园区，如「静园」「清园」「新宿舍」。 */
    val park: String,
    val distanceMeters: Int,
    /** 当前可下单的洗衣机台数。 */
    val free: Int,
    /** 洗衣机总台数。 */
    val total: Int,
) {
    val full: Boolean get() = total > 0 && free <= 0

    val distanceText: String
        get() = when {
            distanceMeters < 100 -> "100m 内"
            distanceMeters < 1000 -> "${distanceMeters}m"
            else -> String.format("%.1fkm", distanceMeters / 1000.0)
        }
}

/**
 * 门店列表 → 洗衣房列表。
 *
 * - 只保留洗衣机（`category == 1`）总台数大于 0 的门店：纯烘干机、纯洗鞋机的店不进这个列表
 * - 空闲数与总台数都只统计洗衣机，不把洗鞋机算进去（否则「空闲 2/3」会对不上实际能洗的台数）
 * - 按距离从近到远，同距离按名称排，保证顺序稳定
 */
fun List<UjingNearbyStore>.toNearbyLaundries(): List<NearbyLaundry> =
    // 先按服务端给的原始距离排，再取整成米：接口只给到小数点后两位，
    // 若先取整再排，0.104 与 0.106 会并列，顺序就随名称乱飘了。
    sortedWith(compareBy({ it.distance }, { it.name }))
        .mapNotNull { store ->
            val washers = store.storeInfo.orEmpty().filter { it.category == 1 }
            val total = washers.sumOf { it.num }
            if (total <= 0) return@mapNotNull null
            NearbyLaundry(
                storeId = store.id,
                name = store.name.ifBlank { "洗衣房" },
                park = parkOf(store.name),
                distanceMeters = (store.distance * 1000).roundToInt(),
                free = washers.sumOf { it.access },
                total = total,
            )
        }

/**
 * 从门店名推园区名。命名规律是「园区 + 可选栋号 + - + 楼层」：
 *
 * - `静园-5楼` → 静园
 * - `清园A栋-5楼` → 清园
 * - `梓园B栋-2栋` → 梓园
 * - `新宿舍-2楼` → 新宿舍（不是「园」，照样按前缀归组）
 */
internal fun parkOf(storeName: String): String =
    storeName.substringBefore('-')
        .replace(Regex("[A-Za-z]?栋$"), "")
        .trim()
        .ifBlank { "其他" }
