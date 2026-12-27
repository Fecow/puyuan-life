package com.fengkao.timetable.data.shower

import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.math.BigDecimal
import com.fengkao.timetable.data.shower.ble.BleSignBuilder
import com.fengkao.timetable.data.shower.ble.DeviceQueryState

/** 官方 Android 客户端标识（对齐 youwu 2.0.2；登录、余额等普通接口使用）。 */
internal const val QZXY_CLIENT_VERSION = "6.5.31"

data class ShowerAuth(val loginCode: String, val userId: String, val accountId: String, val projectId: String, val phone: String,
    /**
     * 新版登录响应会下发 `v3LoginCode`。有它时蓝牙三接口走新版 `/order/bluetooth/app/...` 通道
     * （Android 6.5.31 正常标识）；没有它的旧会话继续走旧接口 + iOS 兼容覆写，保证覆盖升级后不用重登。
     */
    val newBleApi: Boolean = false) {
    fun json() = JSONObject().put("loginCode", loginCode).put("userId", userId).put("accountId", accountId).put("projectId", projectId).put("phone", phone).put("newBleApi", newBleApi)
    fun fields() = mapOf("loginCode" to loginCode, "userId" to userId, "accountId" to accountId,
        "projectId" to projectId, "telephone" to phone, "telPhone" to phone, "phoneSystem" to "android", "version" to QZXY_CLIENT_VERSION)
    companion object {
        fun from(json: JSONObject) = ShowerAuth(json.getString("loginCode"), json.getString("userId"), json.getString("accountId"), json.getString("projectId"), json.getString("phone"),
            json.optBoolean("newBleApi", false))
    }
}

data class ShowerDevice(val sn: String, val name: String, val mac: String, val bluetoothOnly: Boolean = false,
    val deviceId: Int = 0, val bigTypeId: Int = 0, val smallTypeId: Int = 0, val realMac: String = "") {
    val controlMac: String get() = realMac.ifBlank { mac }.replace(":", "").replace("-", "").uppercase()
    fun json() = JSONObject().put("snCode", sn).put("deviceName", name).put("macAddress", mac).put("isBle", bluetoothOnly)
        .put("deviceId", deviceId).put("bigTypeId", bigTypeId).put("smallTypeId", smallTypeId).put("realMac", realMac)
    companion object {
        fun from(json: JSONObject): ShowerDevice {
            val sn = json.optString("snCode").takeUnless { it == "null" }.orEmpty()
            require(sn.isNotBlank()) { "设备信息不完整，请重新扫码" }
            return ShowerDevice(sn, json.optString("deviceName", "浴室热水器").takeUnless { it == "null" }.orEmpty(),
                json.optString("macAddress").takeUnless { it == "null" }.orEmpty(), json.optBoolean("isBle", false),
                json.optInt("deviceId"), json.optInt("bigTypeId"), json.optInt("smallTypeId"),
                json.optString("realMac").takeUnless { it == "null" }.orEmpty())
        }
    }
}
data class ShowerOrder(val active: Boolean, val owner: Boolean, val number: String)
data class ShowerBalance(val amount: String, val source: String)
data class ShowerBleRate(val data: ByteArray, val consumeDate: String, val orderNo: String)
data class ShowerBleUpload(val clData: String)
class ShowerSessionExpired : IOException("洗澡账户登录已失效，请重新登录")

/**
 * 旧版蓝牙水表通道兼容参数（对齐上游 linyu v3.2.2，2026-12-15）。
 *
 * 服务端自 2026-12 起对旧蓝牙接口（`bluetooth/rateOrder`、`bluetooth/data`、`bluetooth/fail`）
 * 拦截 Android 旧客户端标识（报「系统版本错误，请更新到最新版本」），仅对 iOS 高版本放行。
 * `phoneSystem` / `version` 不参与业务签名（签名只用 loginCode、telephone、deviceId、
 * xfModel、randomNumber、xfData 等业务字段），因此仅对这三个接口覆写平台与版本字段，
 * 其他接口继续保持 Android 原值。
 */
internal const val BLE_COMPAT_PHONE_SYSTEM = "ios"
internal const val BLE_COMPAT_VERSION = "6.5.34"

internal fun bleCompatAuth(auth: Map<String, String>): Map<String, String> =
    auth + mapOf("phoneSystem" to BLE_COMPAT_PHONE_SYSTEM, "version" to BLE_COMPAT_VERSION)

/** 趣智校园协议，参考 MIT 许可的 yehu-imei/linyu。控制请求禁止自动重试。 */
class ShowerApi(private val baseUrl: String = "https://v3-api.china-qzxy.cn",
    private val client: OkHttpClient = OkHttpClient.Builder().retryOnConnectionFailure(false)
        .connectTimeout(15, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).callTimeout(25, TimeUnit.SECONDS).build()) {
    fun call(path: String, fields: Map<String, String>, post: Boolean, auth: ShowerAuth? = null,
        allowUsing: Boolean = false, acceptedCodes: Set<Int> = emptySet(),
        authFields: Map<String, String>? = null): JSONObject {
        val url = (baseUrl.trimEnd('/') + path).toHttpUrl().newBuilder()
        val all = ((authFields ?: auth?.fields()).orEmpty() + fields)
        val builder = Request.Builder().header("Accept", "application/json")
        if (auth != null) builder.header("Config-Project", auth.projectId).header("Config-Keys",
            "module_list,advertise_type,question_list,service_phone_list,banner_list_app,activity_list_app,aliCard_popup_config")
        if (post) builder.post(FormBody.Builder().apply { all.forEach { (k, v) -> add(k, v) } }.build())
        else all.forEach { (k, v) -> url.addQueryParameter(k, v) }
        return client.newCall(builder.url(url.build()).build()).execute().use { response ->
            if (auth != null && response.code in listOf(401, 403)) throw ShowerSessionExpired()
            if (!response.isSuccessful) throw IOException("洗澡服务连接失败（${response.code}）")
            val json = JSONObject(response.body?.string() ?: throw IOException("服务返回为空"))
            if (!json.optBoolean("success")) {
                if ((allowUsing && json.optInt("errorCode") == 307) || json.optInt("errorCode") in acceptedCodes) return@use json
                val message = json.optString("errorMessage").takeUnless { it.isBlank() || it == "null" }
                    ?: json.optString("msg", "操作失败").takeUnless { it == "null" } ?: "操作失败"
                if (auth != null && isSessionExpiredMessage(message)) throw ShowerSessionExpired()
                throw IOException(message)
            }
            json
        }
    }

    /**
     * 只读查询的连接重试，只包 [validate] / [device] / [query] / [opened] / [bills]。
     *
     * 熄灯后校园网会掐掉空闲连接，客户端拿到的就是
     * `Software caused connection abort`——它是连接层异常，重发一次就好，
     * 用户不该为此看到「设备更新失败」再手动点重试。
     *
     * **控制类请求（[start] / [stop] / [bleRate] / [bleUpload] / [bleFail]）绝不走这里**：
     * 开关水不是幂等的，重发可能重复开阀或重复结算。这个类的
     * `retryOnConnectionFailure(false)` 就是为此关掉的，别放开。
     *
     * 只重试连接层异常（断连 / 超时 / DNS），业务错误码原样抛给调用方。
     */
    private fun <T> queryRetrying(block: () -> T): T {
        var last: Exception? = null
        for (attempt in 1..2) {
            try {
                return block()
            } catch (e: ShowerSessionExpired) {
                throw e
            } catch (e: IOException) {
                last = e
                val retriable = e is java.net.SocketException ||
                    e is java.net.SocketTimeoutException ||
                    e is java.net.UnknownHostException
                if (!retriable || attempt == 2) throw e
                // 退一步再试，避开瞬时丢包；调用方都在 IO 线程上，阻塞几百毫秒无所谓。
                try { Thread.sleep(350) } catch (_: InterruptedException) { Thread.currentThread().interrupt(); throw e }
            }
        }
        throw last ?: IOException("洗澡服务连接失败")
    }
    fun sendSms(phone: String) { call("/user/verification/code/get", mapOf("telephone" to phone, "secret" to smsSecret(phone), "typeId" to "3", "platform" to "1",
        "phoneSystem" to "android", "version" to QZXY_CLIENT_VERSION), false) }
    fun login(phone: String, secret: String, sms: Boolean): ShowerAuth {
        val fields = mapOf("telephone" to phone, "phoneSystem" to "android", "version" to QZXY_CLIENT_VERSION, "type" to if (sms) "5" else "0") +
            if (sms) mapOf("smsCode" to secret) else mapOf("password" to passwordHash(secret))
        val data = call(if (sms) "/user/registerAndLogin" else "/user/login", fields, true).getJSONObject("data")
        val account = data.getJSONObject("userAccount")
        // 新版登录响应把会话密钥放在 v3LoginCode，旧字段仍保留以兼容部分学校。
        val v3Code = data.optString("v3LoginCode").takeUnless { it.isBlank() || it == "null" }.orEmpty()
        val sessionCode = v3Code.ifBlank { data.optString("loginCode") }
        val auth = ShowerAuth(sessionCode, data.optString("userId"), account.optString("accountId"), account.optString("projectId"), phone,
            newBleApi = v3Code.isNotBlank())
        require(listOf(auth.loginCode, auth.userId, auth.accountId, auth.projectId).all { it.isNotBlank() && it != "null" && it != "0" }) { "登录信息不完整，请先在趣智校园完成学校账户绑定" }
        return auth
    }
    fun validate(auth: ShowerAuth) { queryRetrying { call("/account/info", emptyMap(), false, auth) } }
    fun balance(auth: ShowerAuth): ShowerBalance {
        try {
            val data = call("/settlement/campus/userInfo", emptyMap(), false, auth).optJSONObject("data")
            money(data?.optString("amount"))?.let { return ShowerBalance(it, "一卡通余额") }
        } catch (e: ShowerSessionExpired) { throw e }
        catch (_: IOException) { /* 校园卡未签约或暂不可用时查询真实钱包余额。 */ }
        val data = call("/account/wallet", emptyMap(), false, auth).optJSONObject("data")
        val amount = money(data?.optString("money")) ?: throw IOException("服务未返回余额，请稍后重试")
        return ShowerBalance(amount, "趣智校园钱包余额")
    }
    fun device(auth: ShowerAuth, mac: String) = ShowerDevice.from(
        queryRetrying { call("/device/info/mac", mapOf("macAddress" to mac), false, auth) }.getJSONObject("data")
    )
    fun query(auth: ShowerAuth, sn: String): ShowerOrder {
        val json = queryRetrying {
            call("/order/tcpDevice/query/rateOrder/using", mapOf("xfModel" to "0", "snCode" to sn), true, auth, true)
        }
        val data = json.optJSONObject("data")
        val number = data?.optString("orderNo")?.takeUnless { it == "null" }.orEmpty()
        val active = json.optInt("errorCode") == 307 || number.isNotBlank()
        // 缺少归属时不能把他人的用水订单认作本人的。
        return ShowerOrder(active, data?.optBoolean("isOwner", false) == true, number)
    }
    fun start(auth: ShowerAuth, sn: String) { call("/order/tcpDevice/downRate/rateOrder", mapOf("xfModel" to "0", "snCode" to sn), true, auth) }
    fun opened(auth: ShowerAuth, sn: String): String? {
        val data = queryRetrying {
            call("/order/tcpDevice/query/downRateResult", mapOf("snCode" to sn), true, auth)
        }.optJSONObject("data") ?: return null
        val number = data.optString("orderNo").takeUnless { it == "null" }.orEmpty()
        return if (number.isNotBlank() || data.optInt("result", -1) == 0 || data.optInt("state", -1) == 0) number else null
    }
    fun stop(auth: ShowerAuth, sn: String, order: String) { call("/order/tcpDevice/closeOrder", mapOf("snCode" to sn, "orderNo" to order), true, auth) }
    fun bleRate(auth: ShowerAuth, device: ShowerDevice, state: DeviceQueryState): ShowerBleRate {
        require(device.deviceId > 0 && device.controlMac.matches(Regex("[0-9A-F]{12}"))) { "设备信息不完整，请重新绑定" }
        val signature = BleSignBuilder.signRateOrder(auth.loginCode, auth.phone, device.deviceId.toString(), "0", state.randomNumber)
            ?: throw IOException("蓝牙请求签名失败")
        // 新版正式接口（youwu 2.0.2）：Android 6.5.31 正常标识；旧会话仍走旧接口 + iOS 兼容覆写。
        val path = if (auth.newBleApi) "/order/bluetooth/app/downRate/rateOrder" else "/order/downRate/bluetooth/rateOrder"
        val data = call(path, mapOf(
            "deviceId" to device.deviceId.toString(), "macAddress" to device.controlMac,
            "macType" to BleSignBuilder.macType(state.devType, state.a1),
            "bigTypeId" to device.bigTypeId.toString(), "smallTypeId" to device.smallTypeId.toString(),
            "protocolType" to state.protocolType, "randomNumber" to state.randomNumber.lowercase(),
            "xfModel" to "0", "signature" to signature), true, auth,
            authFields = if (auth.newBleApi) auth.fields() else bleCompatAuth(auth.fields())).optJSONObject("data")
            ?: throw IOException("服务未返回蓝牙费率")
        val raw = com.fengkao.timetable.data.shower.ble.BleFrame.fromHex(data.optString("downData"))
            ?.takeIf { it.isNotEmpty() } ?: throw IOException("服务返回的蓝牙费率无效")
        return ShowerBleRate(raw, data.optString("consumeDate"),
            data.optString("orderNo").takeUnless { it == "null" }.orEmpty().ifBlank { data.optString("liquidOrderNo").takeUnless { it == "null" }.orEmpty() })
    }
    fun bleUpload(auth: ShowerAuth, state: DeviceQueryState, payload: ByteArray, rawFrameText: String? = null): ShowerBleUpload {
        // SDK consumption bodies are at least 42 bytes; device errors are not billing data.
        if (payload.size < 42 || payload[0].toInt() and 0xFF != 0x80)
            throw IOException("设备返回的消费数据无效，请靠近设备后重试")
        // 新版 /order/bluetooth/app/upload/data 要求 xfData 为带 `#` 前缀的完整线上帧文本（不含换行）；
        // 旧接口仍是纯载荷 hex。两种格式上传值与签名都统一小写。
        val xfData = if (auth.newBleApi) {
            (rawFrameText?.takeIf { it.startsWith("#") }
                ?: com.fengkao.timetable.data.shower.ble.BleFrame.frameTextForPayload(
                    com.fengkao.timetable.data.shower.ble.BleController.CMD_COLLECT, payload)).lowercase()
        } else {
            com.fengkao.timetable.data.shower.ble.BleFrame.toHex(payload).lowercase()
        }
        val signature = BleSignBuilder.signUpload(auth.loginCode, auth.phone, xfData) ?: throw IOException("结算签名失败")
        val path = if (auth.newBleApi) "/order/bluetooth/app/upload/data" else "/order/upload/bluetooth/data"
        val json = call(path, mapOf(
            "protocolType" to state.protocolType, "randomNumber" to state.randomNumber.lowercase(),
            "xfData" to xfData, "signature" to signature), true, auth, acceptedCodes = setOf(206, 209),
            authFields = if (auth.newBleApi) auth.fields() else bleCompatAuth(auth.fields()))
        val data = json.optJSONObject("data")
        // 206/209 是服务端历史遗留的「已结算」语义，可能不带 data；此时由控制器回读设备状态确认清理。
        if (data == null && json.optInt("errorCode") !in setOf(206, 209)) throw IOException("服务未返回结算数据")
        return ShowerBleUpload(data?.optString("clData")?.takeUnless { it == "null" }.orEmpty())
    }
    /**
     * 月度账单。
     *
     * `billRequestType`：默认项目传 `2`，其他已关联项目传 `0`。
     * 只能查最近三个月，更早的月份服务端不返回数据。
     */
    fun bills(auth: ShowerAuth, month: String, billRequestType: Int = 2): List<ShowerBill> =
        ShowerBillParser.from(queryRetrying {
            call("/order/query/account/bill/list",
                mapOf("month" to month, "billRequestType" to billRequestType.toString()), false, auth)
        })

    fun bleFail(auth: ShowerAuth, consumeDate: String) {
        if (consumeDate.isBlank()) return
        val signature = BleSignBuilder.signFail(auth.loginCode, auth.phone, consumeDate) ?: return
        val path = if (auth.newBleApi) "/order/bluetooth/muti/upload/fail" else "/order/upload/bluetooth/fail"
        call(path, mapOf("consumeDate" to consumeDate, "signature" to signature), true, auth,
            authFields = if (auth.newBleApi) auth.fields() else bleCompatAuth(auth.fields()))
    }
    companion object {
        /** 服务端有多种「登录失效」文案，统一识别为会话过期（对齐 youwu 2.0.2）。 */
        internal fun isSessionExpiredMessage(message: String): Boolean {
            if (message.contains("token", ignoreCase = true)) return true
            if (message.contains("未登录") || message.contains("请登录") || message.contains("重新登录") ||
                message.contains("登录失效") || message.contains("登录已失效") || message.contains("登录过期") ||
                message.contains("登录已过期") || message.contains("会话过期") || message.contains("身份认证") ||
                message.contains("认证") || message.contains("过期")) return true
            return message.contains("登录")
        }
        private fun money(value: String?): String? = runCatching {
            value?.takeIf { it.isNotBlank() && it != "null" }?.let { BigDecimal(it).setScale(2, java.math.RoundingMode.HALF_UP).toPlainString() }
        }.getOrNull()
        private fun md5(value: String) = MessageDigest.getInstance("MD5").digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
        fun passwordHash(password: String) = md5(password).takeLast(10).uppercase()
        fun smsSecret(phone: String): String {
            require(phone.matches(Regex("1\\d{10}"))) { "请输入正确的手机号" }
            return md5(phone.take(3) + phone.takeLast(4) + "klcx")
        }
        fun deviceCode(raw: String): String? {
            val code = raw.trim().substringAfterLast(',').replace(":", "").uppercase()
            return code.takeIf { it.matches(Regex("[0-9A-F]{12}")) }
        }
    }
}
