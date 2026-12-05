package com.fengkao.timetable.ui.wash

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.fengkao.timetable.data.ujing.NearbyLaundry
import com.fengkao.timetable.data.ujing.UjingDeviceDetail
import com.fengkao.timetable.data.ujing.UjingFeature
import com.fengkao.timetable.data.ujing.UjingOrderDetail
import com.fengkao.timetable.data.ujing.UjingProgramModel
import com.fengkao.timetable.data.ujing.UjingRepository
import com.fengkao.timetable.data.ujing.UjingWashModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 洗衣（u净）页面状态。
 *
 * 命名沿用旧版（phone / code / busy / message / error / loggedIn / smsSeconds），
 * 这样「我的」「欢迎页」等既有入口不用跟着改。
 */
data class WashUiState(
    val phone: String = "",
    val code: String = "",
    val busy: Boolean = false,
    val message: String? = null,
    val error: Boolean = false,
    val loggedIn: Boolean = false,
    val smsSeconds: Int = 0,
    /** 当前选中的洗衣机。 */
    val device: UjingDeviceDetail? = null,
    val models: List<UjingWashModel> = emptyList(),
    val selectedModelId: Int = 0,
    /** `program/info` 的机型列表。加购项只在这里有，`devices/{id}` 不返回。 */
    val programModels: List<UjingProgramModel> = emptyList(),
    /** 已选加购：`wp_detergentGearId` / `wp_disinfectantGearId` → 选项 id。 */
    val selectedLiquids: Map<String, Int> = emptyMap(),
    /** 当前订单：下单后到洗完这段时间一直有值。 */
    val order: UjingOrderDetail? = null,
    /** 支付宝链接，界面消费一次后由 consumePayUrl 清掉。 */
    val payUrl: String? = null,
    /** 附近洗衣房（门店级空闲数）。 */
    val nearby: List<NearbyLaundry> = emptyList(),
    val nearbyLoading: Boolean = false,
    val nearbyError: String? = null,
    /** 园区筛选，null 表示全部。 */
    val nearbyPark: String? = null,
) {
    val validPhone: Boolean get() = phone.length == 11 && phone.all(Char::isDigit)

    val selectedModel: UjingWashModel? get() = models.firstOrNull { it.id == selectedModelId }

    val hasDevice: Boolean get() = device?.device?.deviceId?.isNotBlank() == true

    /** 已下单但没付钱，界面显示「去支付 / 取消」。 */
    val unpaid: Boolean get() = order?.let { it.payFlag == 0 && it.status == "10" } == true

    /** 当前机型可选的加购项：停用的、没有选项的都滤掉。 */
    val liquidFeatures: List<UjingFeature>
        get() = programModels.firstOrNull { it.workModelId == selectedModelId }
            ?.additionDevices?.washingPartnerFeature.orEmpty()
            .filter { it.enabled && it.chooseableOptions.isNotEmpty() }

    /** 加购合计，单位元。 */
    val liquidPrice: Double
        get() = liquidFeatures.sumOf { feature ->
            feature.chooseableOptions.firstOrNull { it.id == selectedLiquids[feature.key] }?.priceYuan ?: 0.0
        }

    /** 下单按钮上的金额：洗涤 + 加购。 */
    val totalPrice: Double get() = (selectedModel?.basePrice ?: 0.0) + liquidPrice

    /** 门店要求必选的加购项，界面上不给「不加」这个选项。 */
    fun forced(key: String): Boolean = when (key) {
        "wp_detergentGearId" -> device?.store?.isForceDetergent == true
        "wp_disinfectantGearId" -> device?.store?.isForceDisinfectant == true
        else -> false
    }

    /** 有洗衣机的园区，去重后按名称排序。 */
    val nearbyParks: List<String> get() = nearby.map { it.park }.distinct().sorted()

    /** 按当前园区筛过的列表。 */
    val nearbyShown: List<NearbyLaundry>
        get() = nearbyPark?.let { park -> nearby.filter { it.park == park } } ?: nearby

    /** 当前筛选范围内的可用洗衣机台数。 */
    val nearbyFreeTotal: Int get() = nearbyShown.sumOf { it.free }

    /** 当前筛选范围内的洗衣机总台数。 */
    val nearbyWasherTotal: Int get() = nearbyShown.sumOf { it.total }
}

class WashViewModel(app: Application) : AndroidViewModel(app) {

    private val repository = UjingRepository(app)

    private val _state = MutableStateFlow(
        WashUiState(phone = repository.phone(), loggedIn = repository.isLoggedIn())
    )
    val state: StateFlow<WashUiState> = _state.asStateFlow()

    private var smsJob: Job? = null
    private var pollJob: Job? = null

    init {
        if (repository.isLoggedIn()) restoreRunningOrder()
    }

    // ── 登录 ───────────────────────────────────────────────────────────

    fun phone(value: String) {
        _state.update { it.copy(phone = value.filter(Char::isDigit).take(11), message = null, error = false) }
    }

    fun code(value: String) {
        _state.update { it.copy(code = value.filter(Char::isDigit).take(8), message = null, error = false) }
    }

    fun message(text: String) {
        _state.update { it.copy(message = text, error = true) }
    }

    fun sendSms() {
        val current = _state.value
        if (current.busy || current.smsSeconds > 0) return
        if (!current.validPhone) {
            message("请输入 11 位手机号")
            return
        }
        _state.update { it.copy(busy = true, message = null, error = false) }
        viewModelScope.launch {
            runCatching { repository.sendCaptcha(current.phone) }
                .onSuccess {
                    _state.update { it.copy(busy = false, message = "验证码已发送", error = false) }
                    startSmsCountdown()
                }
                .onFailure {
                    _state.update { s -> s.copy(busy = false, message = it.message ?: "发送验证码失败", error = true) }
                }
        }
    }

    private fun startSmsCountdown() {
        smsJob?.cancel()
        smsJob = viewModelScope.launch {
            for (second in 60 downTo 1) {
                _state.update { it.copy(smsSeconds = second) }
                delay(1_000)
            }
            _state.update { it.copy(smsSeconds = 0) }
        }
    }

    fun login() {
        val current = _state.value
        if (current.busy) return
        if (!current.validPhone) {
            message("请输入 11 位手机号")
            return
        }
        if (current.code.isBlank()) {
            message("请输入短信验证码")
            return
        }
        _state.update { it.copy(busy = true, message = null, error = false) }
        viewModelScope.launch {
            runCatching { repository.login(current.phone, current.code) }
                .onSuccess {
                    _state.update { s ->
                        s.copy(loggedIn = true, busy = false, code = "", message = null, error = false)
                    }
                    restoreRunningOrder()
                }
                .onFailure {
                    _state.update { s -> s.copy(busy = false, message = it.message ?: "登录失败", error = true) }
                }
        }
    }

    fun logout() {
        pollJob?.cancel()
        smsJob?.cancel()
        repository.logout()
        _state.value = WashUiState()
    }

    // ── 设备 ───────────────────────────────────────────────────────────

    /** 扫到的二维码原文 → deviceId → 设备详情。 */
    fun bindQr(qrCode: String) {
        if (_state.value.busy) return
        _state.update { it.copy(busy = true, message = null, error = false) }
        viewModelScope.launch {
            runCatching {
                val deviceId = repository.scanDeviceId(qrCode)
                val detail = repository.device(deviceId)
                // 加购项只有 program/info 给。它挂了不能连累洗衣主流程，退化成「这台机器不能加购」。
                val programs = runCatching { repository.programInfo(deviceId) }.getOrNull()
                    ?.deviceWashModel.orEmpty()
                detail to programs
            }.onSuccess { (detail, programs) ->
                val models = detail.deviceWashModel.orEmpty()
                val defaultId = models.firstOrNull { it.id == detail.deviceWashModelId }?.id
                    ?: models.firstOrNull()?.id ?: 0
                _state.update {
                    it.copy(
                        busy = false,
                        device = detail,
                        models = models,
                        selectedModelId = defaultId,
                        programModels = programs,
                        selectedLiquids = defaultLiquids(detail, programs, defaultId),
                        message = null,
                        error = false,
                    )
                }
            }.onFailure {
                _state.update { s -> s.copy(busy = false, message = it.message ?: "识别洗衣机失败", error = true) }
            }
        }
    }

    /**
     * 加购的默认勾选：**只勾门店强制要求的项**，其余一律不勾。
     * 加购是额外付费的，不替用户做决定（官方 App 会预选 isDefaultChoose 的项，这里刻意不那么做）。
     */
    private fun defaultLiquids(
        detail: UjingDeviceDetail,
        programs: List<UjingProgramModel>,
        modelId: Int,
    ): Map<String, Int> {
        val features = programs.firstOrNull { it.workModelId == modelId }
            ?.additionDevices?.washingPartnerFeature.orEmpty()
            .filter { it.enabled && it.chooseableOptions.isNotEmpty() }
        return features.mapNotNull { feature ->
            val forced = when (feature.key) {
                "wp_detergentGearId" -> detail.store?.isForceDetergent == true
                "wp_disinfectantGearId" -> detail.store?.isForceDisinfectant == true
                else -> false
            }
            if (!forced) return@mapNotNull null
            val option = feature.chooseableOptions.firstOrNull { it.isDefaultChoose == 1 }
                ?: feature.chooseableOptions.first()
            feature.key to option.id
        }.toMap()
    }

    fun selectModel(id: Int) {
        val current = _state.value
        if (current.busy) return
        if (id == current.selectedModelId) return
        val detail = current.device
        _state.update {
            it.copy(
                selectedModelId = id,
                // 每个机型能加购的项不一样（单脱水整条为空），换模式必须重算，不能沿用上一项的勾选
                selectedLiquids = detail?.let { d -> defaultLiquids(d, it.programModels, id) }.orEmpty(),
            )
        }
    }

    /**
     * 点已选中的选项 = 取消勾选；`optionId = 0` 表示「不加」。
     * 门店强制要求的项取消不掉。
     */
    fun toggleLiquid(key: String, optionId: Int) {
        val current = _state.value
        if (current.busy) return
        val already = current.selectedLiquids[key] == optionId
        if (already && current.forced(key)) return
        _state.update {
            val next = it.selectedLiquids.toMutableMap()
            if (already || optionId == 0) next.remove(key) else next[key] = optionId
            it.copy(selectedLiquids = next)
        }
    }

    fun clearDevice() {
        if (_state.value.busy) return
        _state.update {
            it.copy(
                device = null,
                models = emptyList(),
                selectedModelId = 0,
                programModels = emptyList(),
                selectedLiquids = emptyMap(),
            )
        }
    }

    // ── 附近洗衣房 ─────────────────────────────────────────────────────

    /** 拉一次附近洗衣房的空闲情况。失败不清掉上一次的数据，只是把错误挂出来。 */
    fun loadNearby() {
        val current = _state.value
        if (current.nearbyLoading || !current.loggedIn) return
        _state.update { it.copy(nearbyLoading = true, nearbyError = null) }
        viewModelScope.launch {
            runCatching { repository.nearbyStores() }
                .onSuccess { list ->
                    _state.update { it.copy(nearbyLoading = false, nearby = list, nearbyError = null) }
                }
                .onFailure { e ->
                    _state.update {
                        it.copy(nearbyLoading = false, nearbyError = e.message ?: "附近洗衣房查询失败")
                    }
                }
        }
    }

    /**
     * 切换园区筛选，`null` 表示全部。
     * 换园区时把上一轮的展开状态也交回界面（界面按园区长度自己决定是否折叠）。
     */
    fun selectPark(park: String?) {
        _state.update { it.copy(nearbyPark = park.takeIf { p -> p != null && p.isNotBlank() }) }
    }

    // ── 下单 / 支付 ────────────────────────────────────────────────────

    fun createOrder() {
        val current = _state.value
        if (current.busy) return
        val device = current.device ?: return
        val model = current.selectedModel ?: run {
            message("请选择洗涤模式")
            return
        }
        _state.update { it.copy(busy = true, message = null, error = false) }
        viewModelScope.launch {
            runCatching {
                val created = repository.createOrder(device, model, current.selectedLiquids)
                val detail = repository.orderDetail(created.orderId)
                val payUrl = repository.alipayUrl(created.orderId)
                detail to payUrl
            }.onSuccess { pair ->
                _state.update {
                    it.copy(busy = false, order = pair.first, payUrl = pair.second, message = null, error = false)
                }
                startPolling(pair.first.orderId)
            }.onFailure {
                _state.update { s -> s.copy(busy = false, message = it.message ?: "下单失败", error = true) }
            }
        }
    }

    fun consumePayUrl() {
        _state.update { it.copy(payUrl = null) }
    }

    /** 用户从支付宝返回但没付成，重新取一次支付链接。 */
    fun reopenPay() {
        val order = _state.value.order ?: return
        if (_state.value.busy) return
        _state.update { it.copy(busy = true, message = null, error = false) }
        viewModelScope.launch {
            runCatching { repository.alipayUrl(order.orderId) }
                .onSuccess { url ->
                    _state.update { it.copy(busy = false, payUrl = url, message = null, error = false) }
                }
                .onFailure {
                    _state.update { s ->
                        s.copy(
                            busy = false,
                            message = "订单已锁定支付渠道，请取消后重新下单（${it.message ?: "无法唤起支付"}）",
                            error = true,
                        )
                    }
                }
        }
    }

    fun cancelOrder() {
        val order = _state.value.order ?: return
        if (_state.value.busy) return
        _state.update { it.copy(busy = true, message = null, error = false) }
        viewModelScope.launch {
            runCatching { repository.cancelOrder(order.orderId) }
                .onSuccess {
                    pollJob?.cancel()
                    _state.update { it.copy(busy = false, order = null, message = "订单已取消", error = false) }
                }
                .onFailure {
                    _state.update { s -> s.copy(busy = false, message = it.message ?: "取消失败", error = true) }
                }
        }
    }

    fun refreshOrder() {
        val order = _state.value.order ?: return
        viewModelScope.launch {
            val detail = runCatching { repository.orderDetail(order.orderId) }.getOrNull() ?: return@launch
            _state.update { it.copy(order = detail) }
        }
    }

    // ── 内部 ───────────────────────────────────────────────────────────

    private fun restoreRunningOrder() {
        viewModelScope.launch {
            val running = runCatching { repository.lastRunningOrder() }.getOrNull() ?: return@launch
            _state.update { it.copy(order = running) }
            startPolling(running.orderId)
        }
    }

    private fun startPolling(orderId: Long) {
        pollJob?.cancel()
        pollJob = viewModelScope.launch {
            while (true) {
                delay(5_000)
                val detail = runCatching { repository.orderDetail(orderId) }.getOrNull() ?: continue
                _state.update { it.copy(order = detail) }
                if (detail.isFinished) break
            }
        }
    }
}
