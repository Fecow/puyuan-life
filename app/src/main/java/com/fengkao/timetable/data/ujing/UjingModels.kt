package com.fengkao.timetable.data.ujing

import com.google.gson.annotations.SerializedName

/**
 * u净（美的/小天鹅）洗衣接口模型。
 *
 * 所有字段名与线上 JSON 一致，解析时一律给默认值：不同机型/门店返回的字段不完全相同，
 * 缺一个字段不能让整页数据崩掉。字段来源为 2026-11-28 实测（真实 token + 真实设备）。
 */
data class UjingResponse<T>(
    val code: Int = -1,
    val message: String? = null,
    val data: T? = null,
)

/** 扫码结果。`data.result.deviceId` 为空通常意味着该码不绑定设备（例如下载码）。 */
data class UjingScanData(
    val service: String = "",
    val path: String = "",
    val result: UjingScanResult? = null,
)

data class UjingScanResult(
    val deviceId: String = "",
    val deviceTypeId: Int = 0,
    val orderId: Long = 0,
    val status: Int = 0,
    val reason: String = "",
)

data class UjingShop(
    val storeId: String = "",
    val storeName: String = "",
    val serviceSubjectId: Int = 0,
    val serviceSubjectName: String = "",
    val isForceDetergent: Boolean = false,
    val isForceDisinfectant: Boolean = false,
)

data class UjingDevice(
    val deviceId: String = "",
    val deviceTypeId: Int = 0,
    val deviceTypeName: String = "",
    val moduleType: Int = 0,
    val no: String = "",
    val tips: String = "",
)

/** 一种洗涤模式。basePrice 单位为元（0.1 / 4 / 5 / 6）。 */
data class UjingWashModel(
    val id: Int = 0,
    val workModel: String = "",
    val basePrice: Double = 0.0,
    val time: Int = 0,
    val description: String = "",
    val deviceTypeId: Int = 0,
    val isPromotion: Int = 0,
)

/**
 * `program/info` 里的机型条目。与 [UjingWashModel] 是同一批机型，但字段不同：
 * 主键是 `workModelId`（对应 devices/{id} 的 `id`），`basePrice` 单位是**分**，
 * 并且只有这里才带 `additionDevices`（加购项）。
 */
data class UjingProgramModel(
    val workModelId: Int = 0,
    val workModelName: String = "",
    val basePrice: Double = 0.0,
    val time: Int = 0,
    val description: String = "",
    val isPromotion: Int = 0,
    val promotionPrice: Double = 0.0,
    val additionDevices: UjingAdditionDevices? = null,
)

/** 加购项挂在机型上：洗衣液 `wp_detergentGearId`、除菌液 `wp_disinfectantGearId`。 */
data class UjingAdditionDevices(
    val washingPartnerFeature: List<UjingFeature>? = null,
)

data class UjingProgramInfo(
    val deviceWashModel: List<UjingProgramModel>? = null,
    val deviceId: String = "",
)

/** 加购选项。`price` 来自 `program/info`，单位是**分**（99 = 0.99 元）。 */
data class UjingFeatureOption(
    val id: Int = 0,
    val name: String = "",
    val price: Double = 0.0,
    val isDefaultChoose: Int = 0,
) {
    /** 选项价格，单位元。 */
    val priceYuan: Double get() = price / 100.0
}

/**
 * feature 里的 `washTemperatureId`（高温洗）与加购项（`wp_detergentGearId` /
 * `wp_disinfectantGearId`）共用这个结构。`status` 3、4 表示该门店停用。
 */
data class UjingFeature(
    val key: String = "",
    val name: String = "",
    val status: Int = 0,
    val options: List<UjingFeatureOption>? = null,
) {
    /** 3、4 是停用状态，其余视为可用（实测启用值是 1）。 */
    val enabled: Boolean get() = status != 3 && status != 4

    val chooseableOptions: List<UjingFeatureOption> get() = options.orEmpty()
}

data class UjingDeviceDetail(
    val device: UjingDevice? = null,
    val store: UjingShop? = null,
    val deviceWashModel: List<UjingWashModel>? = null,
    val deviceWashModelId: Int = 0,
    val feature: List<UjingFeature>? = null,
    val type: Int = 0,
    val warningMsg: String = "",
    val online: Int = 0,
)

data class UjingCreateOrderData(
    val deviceId: String = "",
    val orderId: Long = 0,
)

/** 订单详情。status：10 已预约 / 20 待洗衣 / 30 洗衣中 / 50 已完成 / 53 已取消。 */
data class UjingOrderDetail(
    val orderId: Long = 0,
    val orderNo: String = "",
    val status: String = "",
    val statusRemark: String = "",
    val payFlag: Int = 0,
    val payPrice: Double = 0.0,
    val countDown: Int = 0,
    val remainTime: Int = 0,
    val cycle: String = "",
    val deviceId: String = "",
    val deviceNo: String = "",
    val deviceTypeName: String = "",
    val storeName: String = "",
    val detergentPrice: Double = 0.0,
    val heatPrice: Double = 0.0,
    val uvDisinfectPrice: Double = 0.0,
    val remark: String = "",
    val createAt: String = "",
    val washStartTime: String = "",
    val washEndTime: String = "",
    /**
     * 加购子单。加购金额**不进** [payPrice]，服务端单独记在这里，
     * 官方收银台是自己相加的：总价 = payPrice×100 + wpOrder.totalPrice（分）。
     */
    @SerializedName("wp_order")
    val wpOrder: UjingWpOrder? = null,
) {
    val isUnpaid: Boolean get() = payFlag == 0 && status == "10"
    val isRunning: Boolean get() = status == "20" || status == "30"
    val isFinished: Boolean get() = status == "50" || status == "53"

    /** 加购金额，单位元。 */
    val liquidYuan: Double get() = (wpOrder?.totalPrice ?: 0.0) / 100.0

    /** 实付总额（洗涤 + 加购），单位元。 */
    val totalYuan: Double get() = payPrice + liquidYuan
}

/** 加购子单。`totalPrice` 单位是分。 */
data class UjingWpOrder(
    val id: Long = 0,
    val orderNo: String = "",
    val totalPrice: Double = 0.0,
    val payment: Int = 0,
    val serviceSubjectId: Int = 0,
    val programs: List<UjingWpProgram>? = null,
) {
    val selectedPrograms: List<UjingWpProgram>
        get() = programs.orEmpty().filter { it.isSelected }
}

/** 加购子单里的一项（洗衣液 / 除菌液）。 */
data class UjingWpProgram(
    val name: String = "",
    val modelName: String = "",
    val price: Double = 0.0,
    val isSelected: Boolean = false,
    /** 1 洗衣液，2 除菌液。 */
    val type: Int = 0,
)

data class UjingPayArgument(
    val url: String = "",
)

/** 接口返回码不是 0 时抛这个，UI 直接显示 message。 */
class UjingException(val code: Int, message: String) : java.io.IOException(message)

class UjingNotLoggedIn : java.io.IOException("请先粘贴 u净 token")
