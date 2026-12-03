package com.fengkao.timetable.ui.wash

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.fengkao.timetable.data.ujing.UjingDeviceDetail
import com.fengkao.timetable.data.ujing.UjingOrderDetail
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
    /** 当前订单：下单后到洗完这段时间一直有值。 */
    val order: UjingOrderDetail? = null,
    /** 支付宝链接，界面消费一次后由 consumePayUrl 清掉。 */
    val payUrl: String? = null,
) {
    val validPhone: Boolean get() = phone.length == 11 && phone.all(Char::isDigit)

    val selectedModel: UjingWashModel? get() = models.firstOrNull { it.id == selectedModelId }

    val hasDevice: Boolean get() = device?.device?.deviceId?.isNotBlank() == true

    /** 已下单但没付钱，界面显示「去支付 / 取消」。 */
    val unpaid: Boolean get() = order?.let { it.payFlag == 0 && it.status == "10" } == true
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
                repository.device(deviceId)
            }.onSuccess { detail ->
                val models = detail.deviceWashModel.orEmpty()
                val defaultId = models.firstOrNull { it.id == detail.deviceWashModelId }?.id
                    ?: models.firstOrNull()?.id ?: 0
                _state.update {
                    it.copy(
                        busy = false,
                        device = detail,
                        models = models,
                        selectedModelId = defaultId,
                        message = null,
                        error = false,
                    )
                }
            }.onFailure {
                _state.update { s -> s.copy(busy = false, message = it.message ?: "识别洗衣机失败", error = true) }
            }
        }
    }

    fun selectModel(id: Int) {
        if (_state.value.busy) return
        _state.update { it.copy(selectedModelId = id) }
    }

    fun clearDevice() {
        if (_state.value.busy) return
        _state.update { it.copy(device = null, models = emptyList(), selectedModelId = 0) }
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
                val created = repository.createOrder(device, model)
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
